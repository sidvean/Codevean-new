package com.example.core.data.workspace

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ZipImportResult(
    val extractedFileCount: Int,
    val totalBytesExtracted: Long
)

/**
 * Zero-permission Storage Access Framework (SAF) `.zip` export & import manager for Codevean workspaces.
 * - Exports workspace directories cleanly while skipping `.git`, `.gradle`, `build`, and `node_modules`.
 * - Imports `.zip` archives with strict canonical Zip-Slip containment, automatic top-level wrapper
 *   folder stripping, and hard file/byte caps to protect device storage.
 */
object ZipArchiveManager {

    private val EXCLUDED_EXPORT_DIRS = setOf(".git", ".gradle", "build", "node_modules", ".idea", "__pycache__")
    const val MAX_IMPORT_FILES = 1_500
    const val MAX_IMPORT_TOTAL_BYTES = 50L * 1024L * 1024L // 50 MB cap

    suspend fun exportWorkspaceToStream(
        workspaceDir: File,
        outputStream: OutputStream
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val rootCanonical = workspaceDir.canonicalFile
            require(rootCanonical.exists() && rootCanonical.isDirectory) {
                "Workspace directory does not exist."
            }

            var exportedCount = 0
            ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
                val files = rootCanonical.walkTopDown()
                    .onEnter { dir -> dir == rootCanonical || dir.name !in EXCLUDED_EXPORT_DIRS }
                    .filter { it.isFile }
                    .sortedBy { it.path }
                    .toList()

                for (file in files) {
                    val relPath = file.relativeTo(rootCanonical).path.replace('\\', '/').trimStart('/')
                    if (relPath.isEmpty()) continue
                    val entry = ZipEntry(relPath).apply {
                        time = file.lastModified()
                    }
                    zos.putNextEntry(entry)
                    BufferedInputStream(FileInputStream(file)).use { fis ->
                        fis.copyTo(zos, bufferSize = 16 * 1024)
                    }
                    zos.closeEntry()
                    exportedCount++
                }
            }
            exportedCount
        }
    }

    /**
     * Extracts a `.zip` stream into [targetWorkspaceDir] with strict canonical path containment
     * (rejecting any `../` Zip-Slip entry immediately).
     */
    suspend fun importZipFromStream(
        inputStream: InputStream,
        targetWorkspaceDir: File
    ): Result<ZipImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val rootCanonical = targetWorkspaceDir.canonicalFile
            rootCanonical.mkdirs()
            val rootPrefix = rootCanonical.path.let {
                if (it.endsWith(File.separator)) it else "$it${File.separator}"
            }

            // Stage entries in memory-bounded pass or directly extract with optional common-prefix flattening
            val rawEntries = mutableListOf<Pair<String, ByteArray>>()
            var totalBytes = 0L
            var fileCount = 0

            ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val rawName = entry.name.replace('\\', '/').trimStart('/')
                    if (rawName.isEmpty() || rawName.startsWith("__MACOSX/")) {
                        zis.closeEntry()
                        continue
                    }

                    // Strict Zip-Slip guard BEFORE resolving or stripping prefix
                    val segments = rawName.split('/')
                    if (segments.any { it == ".." }) {
                        error("Blocked unsafe ZIP path traversal entry: ${entry.name}")
                    }

                    if (!entry.isDirectory) {
                        fileCount++
                        if (fileCount > MAX_IMPORT_FILES) {
                            error("ZIP archive exceeds maximum of $MAX_IMPORT_FILES files.")
                        }

                        val buffer = ByteArray(16 * 1024)
                        val baos = java.io.ByteArrayOutputStream()
                        while (true) {
                            val read = zis.read(buffer)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes > MAX_IMPORT_TOTAL_BYTES) {
                                error("ZIP archive exceeds 50 MB unpacked safety limit.")
                            }
                            baos.write(buffer, 0, read)
                        }
                        rawEntries += rawName to baos.toByteArray()
                    }
                    zis.closeEntry()
                }
            }

            require(rawEntries.isNotEmpty()) { "Selected ZIP archive contains no files." }

            // Strip a single shared top-level wrapper folder if all entries share one (e.g. repo-main/...)
            val firstSegments = rawEntries.map { it.first.substringBefore('/', "") }.distinct()
            val stripPrefix = if (firstSegments.size == 1 &&
                firstSegments.first().isNotEmpty() &&
                rawEntries.all { '/' in it.first }
            ) {
                "${firstSegments.first()}/"
            } else {
                ""
            }

            var writtenCount = 0
            for ((entryPath, bytes) in rawEntries) {
                val relPath = entryPath.removePrefix(stripPrefix).trimStart('/')
                if (relPath.isEmpty()) continue
                val topDir = relPath.substringBefore('/')
                if (topDir in EXCLUDED_EXPORT_DIRS) continue

                val destFile = File(rootCanonical, relPath).canonicalFile
                if (destFile.path != rootCanonical.path && !destFile.path.startsWith(rootPrefix)) {
                    error("Blocked unsafe ZIP entry outside workspace: $entryPath")
                }
                destFile.parentFile?.mkdirs()
                FileOutputStream(destFile).use { fos ->
                    fos.write(bytes)
                }
                writtenCount++
            }

            ZipImportResult(
                extractedFileCount = writtenCount,
                totalBytesExtracted = totalBytes
            )
        }
    }
}
