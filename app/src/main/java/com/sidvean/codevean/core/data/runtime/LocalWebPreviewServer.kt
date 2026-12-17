package com.sidvean.codevean.core.data.runtime

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight, zero-dependency loopback-only HTTP/1.1 static file server (`127.0.0.1:<ephemeral-port>`)
 * for previewing workspace `.html` files in Android's real system browser (Chrome, Firefox, etc.)
 * and in-app WebView with full support for relative CSS, JS, ES modules, images, and `localStorage`,
 * plus live-reload polling via `/__codevean_reload`.
 *
 * Security invariants:
 * - Binds strictly to `127.0.0.1` (never exposed on Wi-Fi / LAN).
 * - Enforces canonical path containment under [rootDir] (blocks `../` traversal with 403).
 * - Serves `Cache-Control: no-store` so file edits in Weave appear immediately on refresh.
 */
class LocalWebPreviewServer {

    private val lock = Any()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workerPool: ExecutorService? = null
    private var servingRootCanonical: File? = null
    private val revisionCounter = AtomicLong(1L)

    val currentPort: Int?
        get() = synchronized(lock) {
            serverSocket?.takeIf { !it.isClosed }?.localPort
        }

    val currentRevision: Long
        get() = revisionCounter.get()

    /**
     * Bumps the live-reload revision counter whenever a file is saved in Weave so both the
     * in-app WebView and external Chrome tabs reload automatically.
     */
    fun notifyContentChanged(): Long = revisionCounter.incrementAndGet()

    fun ensureStarted(rootDir: File): Int = synchronized(lock) {
        val canonicalRoot = rootDir.canonicalFile
        require(canonicalRoot.exists() && canonicalRoot.isDirectory) {
            "Workspace directory does not exist: ${rootDir.absolutePath}"
        }

        val existingSocket = serverSocket
        if (existingSocket != null && !existingSocket.isClosed && servingRootCanonical == canonicalRoot) {
            return existingSocket.localPort
        }

        stopLocked()

        val socket = ServerSocket(0, 32, InetAddress.getByName(LOOPBACK_HOST))
        val poolCounter = AtomicInteger(1)
        val pool = Executors.newFixedThreadPool(MAX_WORKERS) { runnable ->
            Thread(runnable, "CodeveanWebPreviewWorker-${poolCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
        }

        serverSocket = socket
        workerPool = pool
        servingRootCanonical = canonicalRoot

        val thread = Thread({
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                try {
                    pool.execute { handleClient(client, canonicalRoot) }
                } catch (_: Exception) {
                    runCatching { client.close() }
                }
            }
        }, "CodeveanWebPreviewAccept").apply {
            isDaemon = true
            start()
        }
        acceptThread = thread
        socket.localPort
    }

    fun stop() = synchronized(lock) {
        stopLocked()
    }

    private fun stopLocked() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        servingRootCanonical = null
        val threadToJoin = acceptThread
        acceptThread = null
        runCatching { threadToJoin?.interrupt() }
        if (threadToJoin != null && threadToJoin !== Thread.currentThread()) {
            runCatching { threadToJoin.join(500L) }
        }
        val poolToStop = workerPool
        workerPool = null
        runCatching {
            poolToStop?.shutdownNow()
            poolToStop?.awaitTermination(500L, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    private fun handleClient(socket: Socket, rootCanonical: File) {
        socket.use { client ->
            runCatching {
                client.soTimeout = SOCKET_TIMEOUT_MS
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII))
                val output = client.getOutputStream()

                val requestLine = reader.readLine()?.trim().orEmpty()
                if (requestLine.isEmpty()) return

                // Parse headers (up to MAX_HEADERS) and enforce loopback Host header against DNS rebinding
                var headerCount = 0
                var hostHeaderCount = 0
                var hostHeaderValue: String? = null
                while (headerCount < MAX_HEADERS) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val colonIdx = line.indexOf(':')
                    if (colonIdx > 0) {
                        val headerName = line.substring(0, colonIdx).trim()
                        if (headerName.equals("Host", ignoreCase = true)) {
                            hostHeaderCount++
                            if (hostHeaderValue == null) {
                                hostHeaderValue = line.substring(colonIdx + 1).trim()
                            }
                        }
                    }
                    headerCount++
                }

                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    writeSimpleResponse(output, 400, "Bad Request", "Malformed HTTP request.")
                    return
                }

                val method = parts[0].uppercase(Locale.US)
                val includeBody = method != "HEAD"
                if (hostHeaderCount != 1 || !isAllowedHostHeader(hostHeaderValue, client.localPort)) {
                    writeSimpleResponse(output, 403, "Forbidden", "Forbidden Host header.", includeBody = includeBody)
                    return
                }
                if (method != "GET" && method != "HEAD") {
                    writeSimpleResponse(output, 405, "Method Not Allowed", "Only GET and HEAD are supported.", includeBody = true)
                    return
                }

                val rawTargetWithQuery = parts[1].substringBefore('#')
                val queryPart = if ('?' in rawTargetWithQuery) {
                    "?" + rawTargetWithQuery.substringAfter('?')
                } else {
                    ""
                }
                val rawTarget = rawTargetWithQuery.substringBefore('?')
                val decodedPath = runCatching {
                    decodeUrlPath(rawTarget)
                }.getOrElse {
                    writeSimpleResponse(output, 400, "Bad Request", "Invalid URL encoding.", includeBody = includeBody)
                    return
                }

                val relativePath = decodedPath.trimStart('/')
                if (relativePath == LIVE_RELOAD_ENDPOINT) {
                    writeSimpleResponse(output, 200, "OK", revisionCounter.get().toString(), includeBody = includeBody)
                    return
                }

                val rootPrefix = rootCanonical.path.let { path ->
                    if (path.endsWith(File.separator)) path else "$path${File.separator}"
                }

                val candidate = if (relativePath.isEmpty()) {
                    File(rootCanonical, "index.html")
                } else {
                    val direct = File(rootCanonical, relativePath)
                    val canonicalDirect = direct.canonicalFile
                    if (canonicalDirect.path != rootCanonical.path && !canonicalDirect.path.startsWith(rootPrefix)) {
                        writeSimpleResponse(output, 403, "Forbidden", "Access denied.", includeBody = includeBody)
                        return
                    }
                    if (canonicalDirect.exists() && canonicalDirect.isDirectory) {
                        if (!rawTarget.endsWith("/")) {
                            val redirectLocation = "/" + encodeUrlPath(relativePath) + "/" + queryPart
                            writeRedirectResponse(output, redirectLocation)
                            return
                        }
                        File(canonicalDirect, "index.html")
                    } else {
                        canonicalDirect
                    }
                }

                val canonicalTarget = candidate.canonicalFile
                if (canonicalTarget.path != rootCanonical.path && !canonicalTarget.path.startsWith(rootPrefix)) {
                    writeSimpleResponse(output, 403, "Forbidden", "Access denied.", includeBody = includeBody)
                    return
                }

                if (!canonicalTarget.exists() || !canonicalTarget.isFile) {
                    writeSimpleResponse(output, 404, "Not Found", "File not found: /$relativePath", includeBody = includeBody)
                    return
                }

                val mimeType = mimeTypeFor(canonicalTarget.name)
                val isHtml = canonicalTarget.name.endsWith(".html", ignoreCase = true) ||
                    canonicalTarget.name.endsWith(".htm", ignoreCase = true)

                if (isHtml && canonicalTarget.length() <= MAX_INJECTABLE_HTML_BYTES) {
                    val originalHtml = canonicalTarget.readText(StandardCharsets.UTF_8)
                    val injectedHtml = injectLiveReloadScript(originalHtml, revisionCounter.get())
                    val bodyBytes = injectedHtml.toByteArray(StandardCharsets.UTF_8)
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: ").append(mimeType).append("\r\n")
                        append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                        append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
                        append("X-Content-Type-Options: nosniff\r\n")
                        append("Connection: close\r\n")
                        append("\r\n")
                    }
                    output.write(headers.toByteArray(StandardCharsets.US_ASCII))
                    if (method == "GET") {
                        output.write(bodyBytes)
                    }
                    output.flush()
                    return
                }

                FileInputStream(canonicalTarget).use { fis ->
                    val length = fis.channel.size()
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: ").append(mimeType).append("\r\n")
                        append("Content-Length: ").append(length).append("\r\n")
                        append("Cache-Control: no-store, no-cache, must-revalidate\r\n")
                        append("X-Content-Type-Options: nosniff\r\n")
                        append("Connection: close\r\n")
                        append("\r\n")
                    }
                    output.write(headers.toByteArray(StandardCharsets.US_ASCII))

                    if (method == "GET") {
                        val input = BufferedInputStream(fis)
                        val buffer = ByteArray(16 * 1024)
                        var remaining = length
                        while (remaining > 0L) {
                            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                            val read = input.read(buffer, 0, toRead)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            remaining -= read.toLong()
                        }
                    }
                    output.flush()
                }
            }
        }
    }

    private fun writeRedirectResponse(
        output: OutputStream,
        location: String
    ) {
        val headers = buildString {
            append("HTTP/1.1 302 Found\r\n")
            append("Location: ").append(location).append("\r\n")
            append("Content-Length: 0\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))
        output.flush()
    }

    private fun writeSimpleResponse(
        output: OutputStream,
        statusCode: Int,
        reason: String,
        body: String,
        includeBody: Boolean = true
    ) {
        val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(reason).append("\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))
        if (includeBody) {
            output.write(bodyBytes)
        }
        output.flush()
    }

    companion object {
        const val LOOPBACK_HOST = "127.0.0.1"
        const val LIVE_RELOAD_ENDPOINT = "__codevean_reload"
        private const val SOCKET_TIMEOUT_MS = 15_000
        private const val MAX_HEADERS = 64
        private const val MAX_WORKERS = 6
        private const val MAX_INJECTABLE_HTML_BYTES = 512L * 1024L

        internal fun isAllowedHostHeader(hostHeader: String?, port: Int): Boolean {
            val normalized = hostHeader?.trim()?.lowercase(Locale.US).orEmpty()
            if (normalized.isEmpty()) return false
            return normalized == LOOPBACK_HOST ||
                normalized == "localhost" ||
                normalized == "$LOOPBACK_HOST:$port" ||
                normalized == "localhost:$port"
        }

        /**
         * Decodes RFC 3986 percent-encoded URI paths in UTF-8 without converting literal `+` into spaces.
         * Throws [IllegalArgumentException] on malformed `%` escape sequences.
         */
        fun decodeUrlPath(rawPath: String): String {
            if (!rawPath.contains('%')) return rawPath
            val out = java.io.ByteArrayOutputStream(rawPath.length)
            var i = 0
            while (i < rawPath.length) {
                val ch = rawPath[i]
                if (ch == '%') {
                    if (i + 2 >= rawPath.length) {
                        throw IllegalArgumentException("Incomplete percent escape in path: $rawPath")
                    }
                    val hi = Character.digit(rawPath[i + 1], 16)
                    val lo = Character.digit(rawPath[i + 2], 16)
                    if (hi < 0 || lo < 0) {
                        throw IllegalArgumentException("Invalid hex in percent escape in path: $rawPath")
                    }
                    out.write((hi shl 4) or lo)
                    i += 3
                } else {
                    val bytes = ch.toString().toByteArray(StandardCharsets.UTF_8)
                    out.write(bytes, 0, bytes.size)
                    i++
                }
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }

        fun injectLiveReloadScript(html: String, initialRevision: Long): String {
            if (html.contains(LIVE_RELOAD_ENDPOINT)) return html
            val script = """
                <script data-codevean-live-reload="true">
                (function(){
                  var rev = "$initialRevision";
                  setInterval(function(){
                    fetch("/$LIVE_RELOAD_ENDPOINT", {cache: "no-store"})
                      .then(function(r){ return r.ok ? r.text() : rev; })
                      .then(function(next){ if (next && next.trim() !== rev) { location.reload(); } })
                      .catch(function(){});
                  }, 1200);
                })();
                </script>
            """.trimIndent()
            val bodyCloseIdx = html.lastIndexOf("</body>", ignoreCase = true)
            return if (bodyCloseIdx >= 0) {
                html.substring(0, bodyCloseIdx) + script + "\n" + html.substring(bodyCloseIdx)
            } else {
                "$html\n$script"
            }
        }

        fun buildUrl(port: Int, relativePath: String): String {
            val encoded = encodeUrlPath(relativePath)
            return "http://$LOOPBACK_HOST:$port/$encoded"
        }

        fun encodeUrlPath(relativePath: String): String {
            val cleaned = relativePath.replace('\\', '/').trimStart('/')
            if (cleaned.isEmpty()) return ""
            return cleaned.split('/')
                .filter { it.isNotEmpty() }
                .joinToString("/") { segment ->
                    URLEncoder.encode(segment, StandardCharsets.UTF_8.name())
                        .replace("+", "%20")
                }
        }

        fun mimeTypeFor(fileName: String): String {
            val ext = if (fileName.contains('.')) {
                fileName.substringAfterLast('.').lowercase(Locale.US)
            } else {
                ""
            }
            return when (ext) {
                "html", "htm" -> "text/html; charset=utf-8"
                "css" -> "text/css; charset=utf-8"
                "js", "mjs" -> "application/javascript; charset=utf-8"
                "json", "map" -> "application/json; charset=utf-8"
                "svg" -> "image/svg+xml"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "ico" -> "image/x-icon"
                "woff" -> "font/woff"
                "woff2" -> "font/woff2"
                "ttf" -> "font/ttf"
                "otf" -> "font/otf"
                "wasm" -> "application/wasm"
                "xml" -> "application/xml; charset=utf-8"
                "txt", "md" -> "text/plain; charset=utf-8"
                "mp3" -> "audio/mpeg"
                "wav" -> "audio/wav"
                "mp4" -> "video/mp4"
                "webm" -> "video/webm"
                else -> "application/octet-stream"
            }
        }
    }
}
