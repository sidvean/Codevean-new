package com.example.core.data.workspace

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets

data class WorkspaceSearchMatch(
    val relativePath: String,
    val lineNumber: Int,
    val columnNumber: Int,
    val lineText: String
) {
    val columnStart: Int get() = columnNumber
    val linePreview: String get() = lineText
}

data class WorkspaceSearchResult(
    val query: String,
    val matches: List<WorkspaceSearchMatch>,
    val filesSearched: Int,
    val truncated: Boolean,
    val error: String? = null
) {
    val scannedFiles: Int get() = filesSearched
    val errorMessage: String? get() = error
}

data class WorkspaceBatchReplaceResult(
    val filesModified: List<String>,
    val totalReplacements: Int,
    val error: String? = null
) {
    val modifiedPaths: List<String> get() = filesModified
    val errorMessage: String? get() = error
}

/**
 * Reusable workspace-wide text and regex search/replace engine shared by Core's `search_files`
 * agent tool and Weave's Search-in-Project overlay.
 * Skips binary files, oversized files (>512 KB), and VCS/build caches (.git, build, .gradle, node_modules).
 */
object WorkspaceSearchEngine {

    private val IGNORED_DIRS = setOf(".git", ".gradle", "build", "node_modules", ".idea", "__pycache__", ".venv")
    private const val MAX_FILE_BYTES = 512L * 1024L
    private const val MAX_FILES_SCANNED = 600
    private const val DEFAULT_MAX_MATCHES = 120
    private const val MAX_SNIPPET_CHARS = 180

    suspend fun search(
        workspacePath: String,
        query: String,
        useRegex: Boolean = false,
        isRegex: Boolean = useRegex,
        caseSensitive: Boolean = false,
        subDirectory: String? = null,
        maxMatches: Int = DEFAULT_MAX_MATCHES,
        workspaceFileManager: WorkspaceFileManager? = null
    ): WorkspaceSearchResult = withContext(Dispatchers.IO) {
        val effectiveRegex = useRegex || isRegex
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return@withContext WorkspaceSearchResult(
                query = "",
                matches = emptyList(),
                filesSearched = 0,
                truncated = false
            )
        }

        val rootDir = File(workspacePath).canonicalFile
        if (!rootDir.exists() || !rootDir.isDirectory) {
            return@withContext WorkspaceSearchResult(
                query = trimmed,
                matches = emptyList(),
                filesSearched = 0,
                truncated = false,
                error = "Workspace directory not found."
            )
        }

        val startDir = if (!subDirectory.isNullOrBlank() && subDirectory.trim() != ".") {
            val candidate = File(rootDir, subDirectory.trim().trimStart('/')).canonicalFile
            val rootPrefix = rootDir.path.let { if (it.endsWith(File.separator)) it else "$it${File.separator}" }
            if (candidate.path != rootDir.path && !candidate.path.startsWith(rootPrefix)) {
                return@withContext WorkspaceSearchResult(
                    query = trimmed,
                    matches = emptyList(),
                    filesSearched = 0,
                    truncated = false,
                    error = "Subdirectory escapes active workspace."
                )
            }
            if (!candidate.exists()) {
                return@withContext WorkspaceSearchResult(
                    query = trimmed,
                    matches = emptyList(),
                    filesSearched = 0,
                    truncated = false,
                    error = "Directory '$subDirectory' does not exist."
                )
            }
            candidate
        } else {
            rootDir
        }

        val regex = if (effectiveRegex) {
            runCatching {
                val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                Regex(trimmed, options)
            }.getOrElse { err ->
                return@withContext WorkspaceSearchResult(
                    query = trimmed,
                    matches = emptyList(),
                    filesSearched = 0,
                    truncated = false,
                    error = "Invalid regex: ${err.message}"
                )
            }
        } else {
            null
        }

        val matches = mutableListOf<WorkspaceSearchMatch>()
        var filesSearched = 0
        var truncated = false

        val files = collectSearchableFiles(startDir, rootDir)
        for (file in files) {
            if (filesSearched >= MAX_FILES_SCANNED) {
                truncated = true
                break
            }
            if (matches.size >= maxMatches) {
                truncated = true
                break
            }
            filesSearched++

            val relPath = file.relativeTo(rootDir).path.replace('\\', '/')
            val text = readSmallUtf8FileOrNull(file) ?: continue
            val lines = text.split('\n')

            for (idx in lines.indices) {
                val line = lines[idx].trimEnd('\r')
                val matchCol = if (regex != null) {
                    regex.find(line)?.range?.first
                } else {
                    line.indexOf(trimmed, ignoreCase = !caseSensitive).takeIf { it >= 0 }
                }
                if (matchCol != null) {
                    val snippet = if (line.length > MAX_SNIPPET_CHARS) {
                        line.take(MAX_SNIPPET_CHARS) + "…"
                    } else {
                        line
                    }
                    matches.add(
                        WorkspaceSearchMatch(
                            relativePath = relPath,
                            lineNumber = idx + 1,
                            columnNumber = matchCol + 1,
                            lineText = snippet.trim()
                        )
                    )
                    if (matches.size >= maxMatches) {
                        truncated = true
                        break
                    }
                }
            }
        }

        WorkspaceSearchResult(
            query = trimmed,
            matches = matches,
            filesSearched = filesSearched,
            truncated = truncated
        )
    }

    suspend fun replaceAllInWorkspace(
        workspacePath: String,
        query: String,
        replacement: String,
        useRegex: Boolean = false,
        isRegex: Boolean = useRegex,
        caseSensitive: Boolean = false,
        subDirectory: String? = null,
        workspaceFileManager: WorkspaceFileManager? = null
    ): WorkspaceBatchReplaceResult = withContext(Dispatchers.IO) {
        val effectiveRegex = useRegex || isRegex
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return@withContext WorkspaceBatchReplaceResult(emptyList(), 0, "Search query is empty.")
        }

        val rootDir = File(workspacePath).canonicalFile
        if (!rootDir.exists() || !rootDir.isDirectory) {
            return@withContext WorkspaceBatchReplaceResult(emptyList(), 0, "Workspace directory not found.")
        }

        val regex = runCatching {
            val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            if (effectiveRegex) Regex(trimmed, options) else Regex(Regex.escape(trimmed), options)
        }.getOrElse { err ->
            return@withContext WorkspaceBatchReplaceResult(emptyList(), 0, "Invalid pattern: ${err.message}")
        }

        val startDir = if (!subDirectory.isNullOrBlank() && subDirectory.trim() != ".") {
            File(rootDir, subDirectory.trim().trimStart('/')).canonicalFile
        } else {
            rootDir
        }

        val modifiedFiles = mutableListOf<String>()
        var totalReplacements = 0

        for (file in collectSearchableFiles(startDir, rootDir).take(MAX_FILES_SCANNED)) {
            val original = readSmallUtf8FileOrNull(file) ?: continue
            var fileCount = 0
            val updated = regex.replace(original) {
                fileCount++
                if (effectiveRegex) replacement else Regex.escapeReplacement(replacement)
            }
            if (fileCount > 0 && updated != original) {
                runCatching {
                    file.writeText(updated, StandardCharsets.UTF_8)
                    modifiedFiles.add(file.relativeTo(rootDir).path.replace('\\', '/'))
                    totalReplacements += fileCount
                }
            }
        }

        WorkspaceBatchReplaceResult(
            filesModified = modifiedFiles,
            totalReplacements = totalReplacements
        )
    }

    private fun collectSearchableFiles(startDir: File, rootDir: File): List<File> {
        if (startDir.isFile) return listOf(startDir)
        return startDir.walkTopDown()
            .onEnter { dir -> dir == rootDir || dir == startDir || dir.name !in IGNORED_DIRS }
            .filter { it.isFile && it.length() <= MAX_FILE_BYTES }
            .sortedBy { it.path }
            .toList()
    }

    private fun readSmallUtf8FileOrNull(file: File): String? {
        return runCatching {
            val bytes = file.readBytes()
            val sampleLen = minOf(bytes.size, 4096)
            for (i in 0 until sampleLen) {
                if (bytes[i] == 0.toByte()) return null
            }
            String(bytes, StandardCharsets.UTF_8)
        }.getOrNull()
    }
}
