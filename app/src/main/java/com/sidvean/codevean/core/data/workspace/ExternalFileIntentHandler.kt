package com.sidvean.codevean.core.data.workspace

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.ProjectSource
import com.sidvean.codevean.feature.projects.WorkspaceProject
import com.sidvean.codevean.feature.weave.EditorLanguage
import com.sidvean.codevean.feature.weave.QUICK_OPEN_WORKSPACE_ID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Structured rejection reasons for external file intents.
 */
enum class ExternalFileRejectReason {
    EMPTY_URI,
    UNSUPPORTED_EXTENSION,
    TOO_LARGE,
    BINARY_CONTENT,
    INVALID_UTF8,
    IO_ERROR
}

/**
 * Result of safely ingesting an external `content://` or `file://` code/text file
 * into Codevean's isolated Quick-Open cache (`filesDir/quick_open/`).
 */
sealed interface ExternalFileIngestResult {
    data class Success(
        val file: File,
        val quickOpenDir: File,
        val fileName: String,
        val extension: String,
        val content: String,
        val language: EditorLanguage,
        val inferredTemplate: LanguageTemplate,
        val isRunnable: Boolean,
        val byteSize: Long
    ) : ExternalFileIngestResult

    data class Error(
        val reason: ExternalFileRejectReason,
        val message: String
    ) : ExternalFileIngestResult
}

/**
 * Safe ingestion handler for "Open with Codevean" (`ACTION_VIEW` / `ACTION_SEND`) intents.
 *
 * Guarantees:
 * - Zero main-thread disk/stream I/O (`Dispatchers.IO`).
 * - Filename sanitization against path traversal, separators, and control characters.
 * - Strict allowlist of code/markup/text extensions and explicit blocklist of binary/media/office formats.
 * - Hard 3 MB cap enforced while streaming to avoid OOM.
 * - First 8 KB binary sniff (NUL bytes or >30% non-printable control bytes).
 * - Strict UTF-8 decoding.
 * - Canonical confinement inside `context.filesDir/quick_open/`.
 */
object ExternalFileIntentHandler {

    const val QUICK_OPEN_PROJECT_ID = QUICK_OPEN_WORKSPACE_ID
    const val QUICK_OPEN_DIR_NAME = "quick_open"
    const val MAX_FILE_BYTES = 3 * 1024 * 1024 // 3 MB
    const val BINARY_SNIFF_BYTES = 8 * 1024 // 8 KB
    private const val MAX_CONTROL_BYTE_RATIO = 0.30
    private const val MAX_FILENAME_LENGTH = 120
    private const val READ_BUFFER_SIZE = 8 * 1024

    const val MSG_GENERIC_UNSUPPORTED =
        "Codevean opens code and text files up to 3 MB."

    val ALLOWED_EXTENSIONS: Set<String> = setOf(
        "c", "cpp", "cc", "h", "hpp",
        "py", "java", "kt", "kts",
        "js", "jsx", "ts", "tsx",
        "html", "htm", "css",
        "json", "xml", "md", "sql",
        "sh", "yaml", "yml", "toml",
        "csv", "txt"
    )

    val BLOCKED_BINARY_EXTENSIONS: Set<String> = setOf(
        "pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx",
        "odt", "ods", "odp", "rtf",
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "heic", "svgz",
        "mp3", "wav", "ogg", "m4a", "flac", "aac",
        "mp4", "mkv", "mov", "avi", "webm", "3gp",
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz",
        "apk", "aab", "dex", "so", "jar", "class", "exe", "dll", "bin", "iso", "dmg",
        "sqlite", "db", "woff", "woff2", "ttf", "otf"
    )

    val RUNNABLE_EXTENSIONS: Set<String> = setOf(
        "c", "cpp", "py", "java", "js", "html", "sql"
    )

    val ALLOWED_MIME_TYPES: Set<String> = setOf(
        "text/plain", "text/markdown", "text/html", "text/css", "text/javascript",
        "text/x-c", "text/x-c++src", "text/x-chdr", "text/x-java-source",
        "text/x-python", "text/x-kotlin", "text/x-sql", "text/x-shellscript",
        "text/csv", "text/xml",
        "application/json", "application/xml", "application/javascript",
        "application/x-javascript", "application/x-python-code", "application/x-sh",
        "application/sql"
    )

    private val MIME_TO_DEFAULT_EXTENSION: Map<String, String> = mapOf(
        "text/plain" to "txt",
        "text/markdown" to "md",
        "text/html" to "html",
        "text/css" to "css",
        "text/javascript" to "js",
        "text/x-c" to "c",
        "text/x-c++src" to "cpp",
        "text/x-chdr" to "h",
        "text/x-java-source" to "java",
        "text/x-python" to "py",
        "text/x-kotlin" to "kt",
        "text/x-sql" to "sql",
        "text/x-shellscript" to "sh",
        "text/csv" to "csv",
        "text/xml" to "xml",
        "application/json" to "json",
        "application/xml" to "xml",
        "application/javascript" to "js",
        "application/x-javascript" to "js",
        "application/x-python-code" to "py",
        "application/x-sh" to "sh",
        "application/sql" to "sql"
    )

    /**
     * Extracts an incoming external file URI from `ACTION_VIEW` or `ACTION_SEND`.
     * Returns `null` for deep links (`codevean://`) or intents without a `content://`/`file://` URI.
     */
    fun extractIncomingUri(intent: Intent?): Uri? {
        if (intent == null) return null
        val action = intent.action ?: return null
        val candidate: Uri = when (action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                }
                streamUri ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            else -> null
        } ?: return null

        val scheme = candidate.scheme?.lowercase() ?: return null
        if (scheme != "content" && scheme != "file") {
            return null
        }
        return candidate
    }

    /**
     * Clears the consumed URI/action extras so configuration changes do not re-ingest.
     */
    fun clearIncomingUri(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val scheme = intent.data?.scheme?.lowercase()
                if (scheme == "content" || scheme == "file") {
                    intent.data = null
                    intent.action = null
                }
            }
            Intent.ACTION_SEND -> {
                intent.removeExtra(Intent.EXTRA_STREAM)
                intent.clipData = null
                intent.action = null
            }
        }
    }

    /**
     * Sanitizes an untrusted display filename by removing path traversal segments,
     * directory separators, control characters, and leading dots.
     */
    fun sanitizeFileName(rawName: String?, fallbackMimeType: String? = null): String {
        val normalizedSeparators = rawName.orEmpty()
            .replace('\\', '/')
            .substringAfterLast('/')
            .filter { ch -> ch >= ' ' && ch != '\u007F' }
            .replace(Regex("[\u0000/:*?\"<>|]"), "_")
            .trim()

        // Collapse leading dots and traversal artifacts
        val withoutTraversal = normalizedSeparators
            .trimStart('.', ' ')
            .replace("..", "_")
            .trimStart('.', ' ')
            .trim()

        val defaultExt = fallbackMimeType
            ?.substringBefore(';')
            ?.trim()
            ?.lowercase()
            ?.let { MIME_TO_DEFAULT_EXTENSION[it] }
            ?: "txt"

        if (withoutTraversal.isEmpty()) {
            return "snippet.$defaultExt"
        }

        val capped = if (withoutTraversal.length > MAX_FILENAME_LENGTH) {
            val dotIdx = withoutTraversal.lastIndexOf('.')
            if (dotIdx > 0 && dotIdx > withoutTraversal.length - 12) {
                val ext = withoutTraversal.substring(dotIdx)
                val baseMax = (MAX_FILENAME_LENGTH - ext.length).coerceAtLeast(1)
                withoutTraversal.substring(0, baseMax) + ext
            } else {
                withoutTraversal.take(MAX_FILENAME_LENGTH)
            }
        } else {
            withoutTraversal
        }

        return if (!capped.contains('.') && fallbackMimeType != null) {
            "$capped.$defaultExt"
        } else {
            capped
        }
    }

    /**
     * Returns true iff [fileName]'s extension is explicitly allowed and not blocked.
     */
    fun isSupportedExtension(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isEmpty()) return false
        if (ext in BLOCKED_BINARY_EXTENSIONS) return false
        return ext in ALLOWED_EXTENSIONS
    }

    /**
     * Inspects up to the first 8 KB of [bytes] for NUL bytes or excessive non-printable
     * control characters (excluding `\t`, `\n`, `\r`).
     */
    fun looksLikeBinary(bytes: ByteArray, length: Int = minOf(bytes.size, BINARY_SNIFF_BYTES)): Boolean {
        val inspectLen = minOf(length, bytes.size, BINARY_SNIFF_BYTES)
        if (inspectLen <= 0) return false
        var controlCount = 0
        for (i in 0 until inspectLen) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0x00) {
                return true
            }
            val isControl = (b in 0x01..0x08) || (b in 0x0E..0x1F) || b == 0x7F
            if (isControl) {
                controlCount++
            }
        }
        return (controlCount.toDouble() / inspectLen.toDouble()) > MAX_CONTROL_BYTE_RATIO
    }

    fun inferTemplateForExtension(extension: String): LanguageTemplate =
        when (extension.lowercase()) {
            "c", "h" -> LanguageTemplate.C
            "cpp", "cc", "hpp" -> LanguageTemplate.CPP
            "py" -> LanguageTemplate.PYTHON
            "java" -> LanguageTemplate.JAVA
            "sql" -> LanguageTemplate.SQL
            "html", "htm", "css", "js", "jsx", "ts", "tsx" -> LanguageTemplate.WEB
            else -> LanguageTemplate.KOTLIN_ANDROID
        }

    fun isRunnableExtension(extension: String): Boolean =
        extension.lowercase() in RUNNABLE_EXTENSIONS

    /**
     * Builds the synthetic, non-persisted [WorkspaceProject] backing Quick-Open mode
     * so Sora Editor, syntax highlighting, save, and Instant Run work natively.
     */
    fun buildQuickOpenProject(result: ExternalFileIngestResult.Success): WorkspaceProject =
        WorkspaceProject(
            id = QUICK_OPEN_PROJECT_ID,
            name = "Quick Open",
            template = result.inferredTemplate,
            source = ProjectSource.LOCAL,
            branch = "main",
            remoteSlug = null,
            workspacePath = result.quickOpenDir.absolutePath,
            lastOpenedAt = System.currentTimeMillis(),
            lastOpenedLabel = "Just now"
        )

    /**
     * Safely ingests an external file URI via [ContentResolver.openInputStream] on [Dispatchers.IO].
     */
    suspend fun ingestFromUri(
        context: Context,
        uri: Uri,
        declaredMimeType: String? = null
    ): ExternalFileIngestResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val resolvedMime = declaredMimeType
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("application/octet-stream", ignoreCase = true) }
            ?: runCatching { resolver.getType(uri) }.getOrNull()

        val rawDisplayName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull() ?: uri.lastPathSegment

        try {
            val stream = resolver.openInputStream(uri)
                ?: return@withContext ExternalFileIngestResult.Error(
                    reason = ExternalFileRejectReason.IO_ERROR,
                    message = "Could not open this file. $MSG_GENERIC_UNSUPPORTED"
                )
            stream.use { input ->
                ingestFromStream(
                    filesDir = context.filesDir,
                    inputStream = input,
                    rawDisplayName = rawDisplayName,
                    mimeType = resolvedMime
                )
            }
        } catch (se: SecurityException) {
            ExternalFileIngestResult.Error(
                reason = ExternalFileRejectReason.IO_ERROR,
                message = "Permission to read this file expired. Try opening it again."
            )
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            ExternalFileIngestResult.Error(
                reason = ExternalFileRejectReason.IO_ERROR,
                message = "Could not read this file. $MSG_GENERIC_UNSUPPORTED"
            )
        }
    }

    /**
     * Pure, testable ingestion helper accepting a root `filesDir` and [InputStream].
     * Enforces extension validation, 3 MB cap, 8 KB binary sniff, strict UTF-8 decoding,
     * and isolated atomic storage under `<filesDir>/quick_open/<sanitized_name>`.
     */
    fun ingestFromStream(
        filesDir: File,
        inputStream: InputStream,
        rawDisplayName: String?,
        mimeType: String? = null
    ): ExternalFileIngestResult {
        val sanitizedName = sanitizeFileName(rawDisplayName, fallbackMimeType = mimeType)
        val rawExtension = sanitizedName.substringAfterLast('.', "").lowercase()

        if (rawExtension in BLOCKED_BINARY_EXTENSIONS) {
            return ExternalFileIngestResult.Error(
                reason = ExternalFileRejectReason.UNSUPPORTED_EXTENSION,
                message = "Unsupported file type (.$rawExtension). $MSG_GENERIC_UNSUPPORTED"
            )
        }
        if (rawExtension.isEmpty() || rawExtension !in ALLOWED_EXTENSIONS) {
            return ExternalFileIngestResult.Error(
                reason = ExternalFileRejectReason.UNSUPPORTED_EXTENSION,
                message = if (rawExtension.isEmpty()) {
                    MSG_GENERIC_UNSUPPORTED
                } else {
                    "Unsupported file type (.$rawExtension). $MSG_GENERIC_UNSUPPORTED"
                }
            )
        }

        val bytes = try {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(READ_BUFFER_SIZE)
            var total = 0
            while (true) {
                val read = inputStream.read(buffer)
                if (read == -1) break
                total += read
                if (total > MAX_FILE_BYTES) {
                    return ExternalFileIngestResult.Error(
                        reason = ExternalFileRejectReason.TOO_LARGE,
                        message = "This file is larger than 3 MB. $MSG_GENERIC_UNSUPPORTED"
                    )
                }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            return ExternalFileIngestResult.Error(
                reason = ExternalFileRejectReason.IO_ERROR,
                message = "Could not read this file. $MSG_GENERIC_UNSUPPORTED"
            )
        }

        if (looksLikeBinary(bytes, minOf(bytes.size, BINARY_SNIFF_BYTES))) {
            return ExternalFileIngestResult.Error(
                reason = ExternalFileRejectReason.BINARY_CONTENT,
                message = "Binary files are not supported. $MSG_GENERIC_UNSUPPORTED"
            )
        }

        val decodedText = try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            return ExternalFileIngestResult.Error(
                reason = ExternalFileRejectReason.INVALID_UTF8,
                message = "Only UTF-8 text and code files are supported. $MSG_GENERIC_UNSUPPORTED"
            )
        }

        return try {
            val quickOpenDir = File(filesDir, QUICK_OPEN_DIR_NAME).apply { mkdirs() }
            val canonicalDir = quickOpenDir.canonicalFile
            val targetFile = File(canonicalDir, sanitizedName).canonicalFile
            if (targetFile.parentFile?.path != canonicalDir.path) {
                return ExternalFileIngestResult.Error(
                    reason = ExternalFileRejectReason.IO_ERROR,
                    message = "Invalid file path. $MSG_GENERIC_UNSUPPORTED"
                )
            }

            // Write atomically via temp file in the same directory
            val tempFile = File(canonicalDir, ".tmp_${System.nanoTime()}_$sanitizedName")
            tempFile.writeText(decodedText, StandardCharsets.UTF_8)
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            ExternalFileIngestResult.Success(
                file = targetFile,
                quickOpenDir = canonicalDir,
                fileName = sanitizedName,
                extension = rawExtension,
                content = decodedText,
                language = EditorLanguage.fromPath(sanitizedName),
                inferredTemplate = inferTemplateForExtension(rawExtension),
                isRunnable = isRunnableExtension(rawExtension),
                byteSize = bytes.size.toLong()
            )
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            ExternalFileIngestResult.Error(
                reason = ExternalFileRejectReason.IO_ERROR,
                message = "Could not save Quick-Open file cache."
            )
        }
    }
}
