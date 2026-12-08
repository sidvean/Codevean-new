package com.sidvean.codevean.core.data.workspace

import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ZipImportResult(
    val extractedFileCount: Int,
    val totalBytesExtracted: Long
)

/**
 * Zero-permission Storage Access Framework (SAF) `.zip` export & import manager for Codevean workspaces.
 * - Exports workspace directories cleanly while skipping `.git`, `.gradle`, `build`, and `node_modules`
 *   and guarding against symlink cycles or workspace escapes.
 * - Imports `.zip` archives with strict canonical Zip-Slip containment, NUL/dot segment rejection,
 *   pre-limit excluded directory skipping, disk-backed staging (zero 50 MB heap spike), automatic
 *   top-level wrapper folder stripping, and hard file/byte caps to protect device storage.
 */
object ZipArchiveManager {

    private val EXCLUDED_EXPORT_DIRS = setOf(".git", ".gradle", "build", "node_modules", ".idea", "__pycache__")
    const val MAX_IMPORT_FILES = 1_500
    const val MAX_IMPORT_TOTAL_BYTES = 50L * 1024L * 1024L // 50 MB cap

    suspend fun exportWorkspaceToStream(
        workspaceDir: File,
        outputStream: OutputStream
    ): Result<Int> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val rootCanonical = workspaceDir.canonicalFile
            require(rootCanonical.exists() && rootCanonical.isDirectory) {
                "Workspace directory does not exist."
            }

            val exportableFiles = collectExportableFiles(rootCanonical)
            var exportedCount = 0
            ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
                for (file in exportableFiles) {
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
     * (rejecting any `../`, `.`, or `\u0000` Zip-Slip entry immediately) using a disk staging folder.
     */
    suspend fun importZipFromStream(
        inputStream: InputStream,
        targetWorkspaceDir: File
    ): Result<ZipImportResult> = withContext(Dispatchers.IO) {
        suspendRunCatching {
            val rootCanonical = targetWorkspaceDir.canonicalFile
            rootCanonical.mkdirs()
            val rootPrefix = rootCanonical.path.let {
                if (it.endsWith(File.separator)) it else "$it${File.separator}"
            }

            val stagingDir = File(
                rootCanonical.parentFile ?: rootCanonical,
                ".zip_stage_${UUID.randomUUID()}"
            ).apply { mkdirs() }.canonicalFile
            val stagingPrefix = stagingDir.path.let {
                if (it.endsWith(File.separator)) it else "$it${File.separator}"
            }

            try {
                val stagedRelativePaths = mutableListOf<String>()
                var totalBytes = 0L
                var fileCount = 0

                ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val rawEntryName = entry.name
                        if ('\u0000' in rawEntryName) {
                            error("Blocked unsafe ZIP entry containing NUL character.")
                        }
                        val rawName = rawEntryName.replace('\\', '/').trimStart('/')
                        if (rawName.isEmpty() || rawName.startsWith("__MACOSX/")) {
                            zis.closeEntry()
                            continue
                        }

                        // Strict Zip-Slip guard BEFORE resolving or stripping prefix
                        val segments = rawName.split('/').filter { it.isNotEmpty() }
                        if (segments.isEmpty() || segments.any { it == "." || it == ".." }) {
                            error("Blocked unsafe ZIP path traversal entry: ${entry.name}")
                        }

                        if (!entry.isDirectory) {
                            // Skip excluded directory segments BEFORE counting against file/byte limits,
                            // while allowing regular files named "build" or ".gitignore".
                            val dirSegments = segments.dropLast(1)
                            if (dirSegments.any { it in EXCLUDED_EXPORT_DIRS }) {
                                zis.closeEntry()
                                continue
                            }

                            val normalizedRel = segments.joinToString("/")
                            val stagedFile = File(stagingDir, normalizedRel).canonicalFile
                            if (!stagedFile.path.startsWith(stagingPrefix)) {
                                error("Blocked unsafe ZIP entry escaping staging area: ${entry.name}")
                            }

                            fileCount++
                            if (fileCount > MAX_IMPORT_FILES) {
                                error("ZIP archive exceeds maximum of $MAX_IMPORT_FILES files.")
                            }

                            stagedFile.parentFile?.mkdirs()
                            BufferedOutputStream(FileOutputStream(stagedFile)).use { out ->
                                while (true) {
                                    val read = zis.read(buffer)
                                    if (read <= 0) break
                                    totalBytes += read
                                    if (totalBytes > MAX_IMPORT_TOTAL_BYTES) {
                                        error("ZIP archive exceeds 50 MB unpacked safety limit.")
                                    }
                                    out.write(buffer, 0, read)
                                }
                            }
                            stagedRelativePaths += normalizedRel
                        }
                        zis.closeEntry()
                    }
                }

                require(stagedRelativePaths.isNotEmpty()) { "Selected ZIP archive contains no files." }

                // Strip a single shared top-level wrapper folder if all entries share one (e.g. repo-main/...)
                val firstSegments = stagedRelativePaths.map { it.substringBefore('/', "") }.distinct()
                val stripPrefix = if (firstSegments.size == 1 &&
                    firstSegments.first().isNotEmpty() &&
                    stagedRelativePaths.all { '/' in it }
                ) {
                    "${firstSegments.first()}/"
                } else {
                    ""
                }

                var writtenCount = 0
                for (stagedPath in stagedRelativePaths) {
                    val relPath = stagedPath.removePrefix(stripPrefix).trimStart('/')
                    if (relPath.isEmpty()) continue
                    val relSegments = relPath.split('/').filter { it.isNotEmpty() }
                    if (relSegments.any { it == "." || it == ".." }) {
                        error("Blocked unsafe ZIP relative path: $stagedPath")
                    }
                    // Check if stripping top-level wrapper exposed an excluded directory segment
                    if (relSegments.dropLast(1).any { it in EXCLUDED_EXPORT_DIRS }) {
                        continue
                    }

                    val sourceStaged = File(stagingDir, stagedPath).canonicalFile
                    val destFile = File(rootCanonical, relSegments.joinToString("/")).canonicalFile
                    if (destFile.path != rootCanonical.path && !destFile.path.startsWith(rootPrefix)) {
                        error("Blocked unsafe ZIP entry outside workspace: $stagedPath")
                    }
                    destFile.parentFile?.mkdirs()
                    if (!sourceStaged.renameTo(destFile)) {
                        sourceStaged.copyTo(destFile, overwrite = true)
                    }
                    writtenCount++
                }

                ZipImportResult(
                    extractedFileCount = writtenCount,
                    totalBytesExtracted = totalBytes
                )
            } finally {
                runCatching { stagingDir.deleteRecursively() }
            }
        }
    }

    private fun collectExportableFiles(rootCanonical: File): List<File> {
        val visitedDirs = mutableSetOf<String>()
        val collected = mutableListOf<File>()

        fun walkSafe(dir: File) {
            val canonicalDir = runCatching { dir.canonicalFile }.getOrNull() ?: return
            if (canonicalDir != rootCanonical && !isStrictlyInside(rootCanonical, canonicalDir)) return
            if (!visitedDirs.add(canonicalDir.path)) return

            val children = dir.listFiles()
                ?.sortedBy { it.name.lowercase(Locale.ROOT) }
                ?: return
            for (child in children) {
                val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
                if (!isStrictlyInside(rootCanonical, canonicalChild)) continue
                if (canonicalChild.isDirectory) {
                    if (child.name !in EXCLUDED_EXPORT_DIRS && canonicalChild.name !in EXCLUDED_EXPORT_DIRS) {
                        walkSafe(canonicalChild)
                    }
                } else if (canonicalChild.isFile) {
                    collected.add(canonicalChild)
                }
            }
        }

        walkSafe(rootCanonical)
        return collected.distinctBy { it.path }.sortedBy { it.path }
    }

    private fun isStrictlyInside(baseDir: File, target: File): Boolean {
        val basePath = baseDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
        val targetPath = target.canonicalPath
        return targetPath.startsWith(basePath)
    }
}
