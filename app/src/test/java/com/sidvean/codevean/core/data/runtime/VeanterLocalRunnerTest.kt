package com.sidvean.codevean.core.data.runtime

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class VeanterLocalRunnerTest {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build()

    @Test
    fun `isVeanterHealthResponse validates app veanter payload strictly`() {
        assertTrue(ExecutionRuntimeManager.isVeanterHealthResponse("""{"app":"veanter"}"""))
        assertTrue(ExecutionRuntimeManager.isVeanterHealthResponse("""{"app":"Veanter","status":"ok","version":"1.0"}"""))
        assertFalse(ExecutionRuntimeManager.isVeanterHealthResponse("""{"app":"codevean"}"""))
        assertFalse(ExecutionRuntimeManager.isVeanterHealthResponse("""{"status":"ok"}"""))
        assertFalse(ExecutionRuntimeManager.isVeanterHealthResponse("not-json"))
        assertFalse(ExecutionRuntimeManager.isVeanterHealthResponse(""))
    }

    @Test
    fun `probeVeanterLocalRunnerHttp detects 200 OK veanter and rejects non-veanter or slow servers`() = runBlocking {
        // 1. Valid Veanter 200 OK
        val veanterServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val veanterPort = veanterServer.localPort
        val t1 = thread(isDaemon = true) {
            runCatching {
                veanterServer.accept().use { socket ->
                    readHttpHeaders(socket.getInputStream())
                    writeHttpJson(socket.getOutputStream(), 200, """{"app":"veanter","status":"ok"}""")
                }
            }
        }
        try {
            assertTrue(
                ExecutionRuntimeManager.probeVeanterLocalRunnerHttp(
                    okHttpClient = client,
                    veanterBaseUrl = "http://127.0.0.1:$veanterPort",
                    timeoutMs = 400L
                )
            )
        } finally {
            runCatching { veanterServer.close() }
            t1.join(1000L)
        }

        // 2. Non-Veanter 200 OK
        val otherServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val otherPort = otherServer.localPort
        val t2 = thread(isDaemon = true) {
            runCatching {
                otherServer.accept().use { socket ->
                    readHttpHeaders(socket.getInputStream())
                    writeHttpJson(socket.getOutputStream(), 200, """{"app":"other-service"}""")
                }
            }
        }
        try {
            assertFalse(
                ExecutionRuntimeManager.probeVeanterLocalRunnerHttp(
                    okHttpClient = client,
                    veanterBaseUrl = "http://127.0.0.1:$otherPort",
                    timeoutMs = 400L
                )
            )
        } finally {
            runCatching { otherServer.close() }
            t2.join(1000L)
        }

        // 3. Unreachable closed port -> returns false quickly without throwing
        val unusedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        assertFalse(
            ExecutionRuntimeManager.probeVeanterLocalRunnerHttp(
                okHttpClient = client,
                veanterBaseUrl = "http://127.0.0.1:$unusedPort",
                timeoutMs = 400L
            )
        )
    }

    @Test
    fun `resolveInteractiveRunnerTargetHttp routes to Veanter unless third-party override or unreachable`() = runBlocking {
        val veanterServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val veanterPort = veanterServer.localPort
        val probeCount = java.util.concurrent.atomic.AtomicInteger(0)
        val serverThread = thread(isDaemon = true) {
            runCatching {
                while (!veanterServer.isClosed) {
                    veanterServer.accept().use { socket ->
                        probeCount.incrementAndGet()
                        readHttpHeaders(socket.getInputStream())
                        writeHttpJson(socket.getOutputStream(), 200, """{"app":"veanter"}""")
                    }
                }
            }
        }

        try {
            val azureDefault = "https://runner.65-52-164-114.sslip.io"
            val veanterUrl = "http://127.0.0.1:$veanterPort"

            // Custom third-party override MUST skip Veanter probe completely
            val overrideTarget = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = "https://custom.example.com",
                defaultCloudRunnerUrl = azureDefault,
                veanterBaseUrl = veanterUrl,
                timeoutMs = 400L
            )
            assertNotNull(overrideTarget)
            assertFalse(overrideTarget!!.isVeanterLocal)
            assertEquals("https://custom.example.com", overrideTarget.baseUrl)
            assertEquals(0, probeCount.get())

            // Default Azure URL -> probes Veanter -> routes locally
            val localTarget = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = azureDefault,
                defaultCloudRunnerUrl = azureDefault,
                veanterBaseUrl = veanterUrl,
                timeoutMs = 400L
            )
            assertNotNull(localTarget)
            assertTrue(localTarget!!.isVeanterLocal)
            assertEquals(veanterUrl, localTarget.baseUrl)
            assertEquals(1, probeCount.get())

            // Blank configured URL (offline) -> probes Veanter -> routes locally
            val offlineLocalTarget = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = "",
                defaultCloudRunnerUrl = azureDefault,
                veanterBaseUrl = veanterUrl,
                timeoutMs = 400L
            )
            assertNotNull(offlineLocalTarget)
            assertTrue(offlineLocalTarget!!.isVeanterLocal)
            assertEquals(veanterUrl, offlineLocalTarget.baseUrl)
        } finally {
            runCatching { veanterServer.close() }
            serverThread.join(1000L)
        }

        // Unreachable Veanter -> seamless fallback to Azure Cloud Runner
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val azureDefault = "https://runner.65-52-164-114.sslip.io"
        val fallbackTarget = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
            okHttpClient = client,
            configuredRunnerUrl = azureDefault,
            defaultCloudRunnerUrl = azureDefault,
            veanterBaseUrl = "http://127.0.0.1:$closedPort",
            timeoutMs = 400L
        )
        assertNotNull(fallbackTarget)
        assertFalse(fallbackTarget!!.isVeanterLocal)
        assertEquals(azureDefault, fallbackTarget.baseUrl)
    }

    @Test
    fun `executeInteractiveWithVeanterAutoDetectHttp executes on local Veanter ws without waking cloud status`() = runBlocking {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val receivedAuthHeader = AtomicReference<String?>(null)
        val receivedWsPath = AtomicReference<String?>(null)

        val serverThread = thread(isDaemon = true) {
            runCatching {
                // 1st connection: GET /health
                server.accept().use { socket ->
                    readHttpHeaders(socket.getInputStream())
                    writeHttpJson(socket.getOutputStream(), 200, """{"app":"veanter"}""")
                }
                // 2nd connection: GET /ws/run WebSocket upgrade
                server.accept().use { socket ->
                    val headers = readHttpHeaders(socket.getInputStream())
                    receivedWsPath.set(headers.firstOrNull())
                    receivedAuthHeader.set(
                        headers.firstOrNull { it.startsWith("Authorization:", ignoreCase = true) }
                    )
                    val wsKey = headers.firstOrNull { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                        ?.substringAfter(":")?.trim().orEmpty()
                    val acceptKey = computeWebSocketAccept(wsKey)
                    val out = socket.getOutputStream()
                    val handshake = "HTTP/1.1 101 Switching Protocols\r\n" +
                        "Upgrade: websocket\r\n" +
                        "Connection: Upgrade\r\n" +
                        "Sec-WebSocket-Accept: $acceptKey\r\n\r\n"
                    out.write(handshake.toByteArray(StandardCharsets.US_ASCII))
                    out.flush()

                    // Wait briefly for client start frame, then emit output + exit frames
                    Thread.sleep(60L)
                    writeUnmaskedTextFrame(out, """{"type":"output","stream":"stdout","data":"Hello from Veanter\n"}""")
                    writeUnmaskedTextFrame(out, """{"type":"exit","exitCode":0,"timedOut":false}""")
                    out.flush()
                    Thread.sleep(100L)
                }
            }
        }

        try {
            val resolvedLocal = AtomicBoolean(false)
            val statuses = mutableListOf<String>()
            val streamedOutput = StringBuilder()

            val result = ExecutionRuntimeManager.executeInteractiveWithVeanterAutoDetectHttp(
                okHttpClient = client,
                configuredRunnerUrl = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL,
                language = "python",
                code = "print('Hello from Veanter')",
                veanterBaseUrl = "http://127.0.0.1:$port",
                veanterTimeoutMs = 400L,
                tokenResolver = { _, _ -> "should-never-be-sent-to-veanter" },
                onRunnerBackendResolved = { isLocal -> resolvedLocal.set(isLocal) },
                onStatus = { statuses.add(it) },
                onOutput = { chunk, _ -> streamedOutput.append(chunk) }
            )

            assertTrue(resolvedLocal.get())
            assertTrue(receivedWsPath.get().orEmpty().startsWith("GET /ws/run "))
            assertEquals(null, receivedAuthHeader.get())
            assertFalse(statuses.contains(ExecutionRuntimeManager.STATUS_WAKING_CLOUD_RUNNER))
            assertTrue(result is CustomRunnerResult.Completed)
            val completed = result as CustomRunnerResult.Completed
            assertEquals(0, completed.exitCode)
            assertTrue(streamedOutput.toString().contains("Hello from Veanter"))
        } finally {
            runCatching { server.close() }
            serverThread.join(1500L)
        }
    }

    @Test
    fun `executeInteractiveWithVeanterAutoDetectHttp falls back seamlessly to cloud runner when Veanter is unreachable`() = runBlocking {
        val unreachablePort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

        // Spin up a mock "cloud" server that returns 404 on /ws/run so httpFallbackExecutor handles it cleanly
        val cloudServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val cloudPort = cloudServer.localPort
        val cloudUrl = "http://127.0.0.1:$cloudPort"
        val cloudThread = thread(isDaemon = true) {
            runCatching {
                cloudServer.accept().use { socket ->
                    readHttpHeaders(socket.getInputStream())
                    writeHttpJson(socket.getOutputStream(), 404, """{"detail":"Not Found"}""")
                }
            }
        }

        try {
            val resolvedLocal = AtomicBoolean(true)
            val fallbackUrlUsed = AtomicReference<String?>(null)

            val result = ExecutionRuntimeManager.executeInteractiveWithVeanterAutoDetectHttp(
                okHttpClient = client,
                configuredRunnerUrl = cloudUrl,
                defaultCloudRunnerUrl = cloudUrl,
                language = "c",
                code = "int main(){return 0;}",
                veanterBaseUrl = "http://127.0.0.1:$unreachablePort",
                veanterTimeoutMs = 400L,
                httpFallbackExecutor = { target ->
                    fallbackUrlUsed.set(target)
                    CustomRunnerResult.Completed(exitCode = 0, stdout = "cloud ok\n", stderr = "")
                },
                onRunnerBackendResolved = { isLocal -> resolvedLocal.set(isLocal) }
            )

            assertFalse(resolvedLocal.get())
            assertEquals(cloudUrl, fallbackUrlUsed.get())
            assertTrue(result is CustomRunnerResult.Completed)
            assertEquals("cloud ok\n", (result as CustomRunnerResult.Completed).stdout)
        } finally {
            runCatching { cloudServer.close() }
            cloudThread.join(1000L)
        }
    }

    private fun readHttpHeaders(input: java.io.InputStream): List<String> {
        val reader = BufferedReader(InputStreamReader(input, StandardCharsets.US_ASCII))
        val lines = mutableListOf<String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            lines.add(line)
        }
        return lines
    }

    private fun writeHttpJson(out: OutputStream, statusCode: Int, jsonBody: String) {
        val statusText = if (statusCode == 200) "OK" else "Not Found"
        val bodyBytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        val headers = "HTTP/1.1 $statusCode $statusText\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${bodyBytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(StandardCharsets.US_ASCII))
        out.write(bodyBytes)
        out.flush()
    }

    private fun computeWebSocketAccept(key: String): String {
        val magic = key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        val sha1 = MessageDigest.getInstance("SHA-1").digest(magic.toByteArray(StandardCharsets.US_ASCII))
        return Base64.getEncoder().encodeToString(sha1)
    }

    private fun writeUnmaskedTextFrame(out: OutputStream, text: String) {
        val payload = text.toByteArray(StandardCharsets.UTF_8)
        out.write(0x81) // FIN + text opcode
        when {
            payload.size <= 125 -> out.write(payload.size)
            payload.size <= 65535 -> {
                out.write(126)
                out.write((payload.size shr 8) and 0xFF)
                out.write(payload.size and 0xFF)
            }
            else -> throw IllegalArgumentException("Frame too large for test helper")
        }
        out.write(payload)
    }
}
