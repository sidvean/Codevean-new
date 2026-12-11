package com.sidvean.codevean.core.data.workspace

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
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
        if (query.isEmpty()) {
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
                query = query,
                matches = emptyList(),
                filesSearched = 0,
                truncated = false,
                error = "Workspace directory not found."
            )
        }

        val startDir = if (!subDirectory.isNullOrBlank() && subDirectory.trim() != ".") {
            val candidate = File(rootDir, subDirectory.trim().replace('\\', '/').trimStart('/')).canonicalFile
            if (candidate != rootDir && !isStrictlyInside(rootDir, candidate)) {
                return@withContext WorkspaceSearchResult(
                    query = query,
                    matches = emptyList(),
                    filesSearched = 0,
                    truncated = false,
                    error = "Subdirectory escapes active workspace."
                )
            }
            if (!candidate.exists()) {
                return@withContext WorkspaceSearchResult(
                    query = query,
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
                Regex(query, options)
            }.getOrElse { err ->
                return@withContext WorkspaceSearchResult(
                    query = query,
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
            currentCoroutineContext().ensureActive()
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
                    line.indexOf(query, ignoreCase = !caseSensitive).takeIf { it >= 0 }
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
            query = query,
            matches = matches,
            filesSearched = filesSearched,
            truncated = truncated
        )
    }

    /**
     * Collects the complete list of relative file paths matching [query] within the workspace
     * (without preview match-count truncation) so pre-replace checkpoints cover every modified file.
     */
    suspend fun findMatchingFiles(
        workspacePath: String,
        query: String,
        useRegex: Boolean = false,
        isRegex: Boolean = useRegex,
        caseSensitive: Boolean = false,
        subDirectory: String? = null,
        workspaceFileManager: WorkspaceFileManager? = null
    ): List<String> = withContext(Dispatchers.IO) {
        val effectiveRegex = useRegex || isRegex
        if (query.isEmpty()) return@withContext emptyList()

        val rootDir = File(workspacePath).canonicalFile
        if (!rootDir.exists() || !rootDir.isDirectory) return@withContext emptyList()

        val startDir = if (!subDirectory.isNullOrBlank() && subDirectory.trim() != ".") {
            val candidate = File(rootDir, subDirectory.trim().replace('\\', '/').trimStart('/')).canonicalFile
            if ((candidate != rootDir && !isStrictlyInside(rootDir, candidate)) || !candidate.exists()) {
                return@withContext emptyList()
            }
            candidate
        } else {
            rootDir
        }

        val regex = runCatching {
            val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            if (effectiveRegex) Regex(query, options) else Regex(Regex.escape(query), options)
        }.getOrNull() ?: return@withContext emptyList()

        val matchingPaths = mutableListOf<String>()
        for (file in collectSearchableFiles(startDir, rootDir).take(MAX_FILES_SCANNED)) {
            currentCoroutineContext().ensureActive()
            val original = readSmallUtf8FileOrNull(file) ?: continue
            if (regex.containsMatchIn(original)) {
                matchingPaths.add(file.relativeTo(rootDir).path.replace('\\', '/'))
            }
        }
        matchingPaths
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
        if (query.isEmpty()) {
            return@withContext WorkspaceBatchReplaceResult(emptyList(), 0, "Search query is empty.")
        }

        val rootDir = File(workspacePath).canonicalFile
        if (!rootDir.exists() || !rootDir.isDirectory) {
            return@withContext WorkspaceBatchReplaceResult(emptyList(), 0, "Workspace directory not found.")
        }

        val startDir = if (!subDirectory.isNullOrBlank() && subDirectory.trim() != ".") {
            val candidate = File(rootDir, subDirectory.trim().replace('\\', '/').trimStart('/')).canonicalFile
            if (candidate != rootDir && !isStrictlyInside(rootDir, candidate)) {
                return@withContext WorkspaceBatchReplaceResult(
                    emptyList(),
                    0,
                    "Subdirectory escapes active workspace."
                )
            }
            if (!candidate.exists()) {
                return@withContext WorkspaceBatchReplaceResult(
                    emptyList(),
                    0,
                    "Directory '$subDirectory' does not exist."
                )
            }
            candidate
        } else {
            rootDir
        }

        val regex = runCatching {
            val options = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
            if (effectiveRegex) Regex(query, options) else Regex(Regex.escape(query), options)
        }.getOrElse { err ->
            return@withContext WorkspaceBatchReplaceResult(emptyList(), 0, "Invalid pattern: ${err.message}")
        }

        val effectiveReplacement = if (effectiveRegex) {
            replacement
        } else {
            Regex.escapeReplacement(replacement)
        }

        val modifiedFiles = mutableListOf<String>()
        val failedFiles = mutableListOf<String>()
        var totalReplacements = 0

        for (file in collectSearchableFiles(startDir, rootDir).take(MAX_FILES_SCANNED)) {
            currentCoroutineContext().ensureActive()
            val original = readSmallUtf8FileOrNull(file) ?: continue
            val fileCount = regex.findAll(original).count()
            if (fileCount <= 0) continue

            val updated = try {
                regex.replace(original, effectiveReplacement)
            } catch (err: Exception) {
                return@withContext WorkspaceBatchReplaceResult(
                    modifiedFiles,
                    totalReplacements,
                    "Invalid replacement pattern: ${err.message}"
                )
            }
            if (updated != original) {
                val relPath = file.relativeTo(rootDir).path.replace('\\', '/')
                runCatching {
                    file.writeText(updated, StandardCharsets.UTF_8)
                    modifiedFiles.add(relPath)
                    totalReplacements += fileCount
                }.onFailure { err ->
                    failedFiles.add("$relPath (${err.message ?: "write failed"})")
                }
            }
        }

        val writeError = if (failedFiles.isNotEmpty()) {
            "Failed to write ${failedFiles.size} file(s): ${failedFiles.take(3).joinToString(", ")}"
        } else {
            null
        }

        WorkspaceBatchReplaceResult(
            filesModified = modifiedFiles,
            totalReplacements = totalReplacements,
            error = writeError
        )
    }

    private fun collectSearchableFiles(startDir: File, rootDir: File): List<File> {
        val canonicalStart = startDir.canonicalFile
        if (canonicalStart != rootDir && !isStrictlyInside(rootDir, canonicalStart)) {
            return emptyList()
        }
        if (canonicalStart.isFile) {
            return if (canonicalStart.length() <= MAX_FILE_BYTES) listOf(canonicalStart) else emptyList()
        }
        val visitedDirs = mutableSetOf<String>()
        val collected = mutableListOf<File>()

        fun walkSafe(currentDir: File) {
            val canonicalDir = runCatching { currentDir.canonicalFile }.getOrNull() ?: return
            if (canonicalDir != rootDir && !isStrictlyInside(rootDir, canonicalDir)) return
            if (!visitedDirs.add(canonicalDir.path)) return

            val children = currentDir.listFiles() ?: return
            for (child in children) {
                val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
                if (!isStrictlyInside(rootDir, canonicalChild)) continue
                if (canonicalChild.isDirectory) {
                    if (child.name !in IGNORED_DIRS && canonicalChild.name !in IGNORED_DIRS) {
                        walkSafe(canonicalChild)
                    }
                } else if (canonicalChild.isFile && canonicalChild.length() <= MAX_FILE_BYTES) {
                    collected.add(canonicalChild)
                }
            }
        }

        walkSafe(canonicalStart)
        return collected.distinctBy { it.path }.sortedBy { it.path }
    }

    private fun isStrictlyInside(baseDir: File, target: File): Boolean {
        val basePath = baseDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
        val targetPath = target.canonicalPath
        return targetPath.startsWith(basePath)
    }

    private fun readSmallUtf8FileOrNull(file: File): String? {
        return runCatching {
            val bytes = file.readBytes()
            val sampleLen = minOf(bytes.size, 4096)
            for (i in 0 until sampleLen) {
                if (bytes[i] == 0.toByte()) return null
            }
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
    }
}
