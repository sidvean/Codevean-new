package com.example.core.data.workspace

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets

enum class LineGitDiffKind {
    ADDED,
    MODIFIED
}

data class GitLineDiffSummary(
    val addedLines: Set<Int> = emptySet(),
    val modifiedLines: Set<Int> = emptySet()
) {
    val totalChangedLines: Int
        get() = addedLines.size + modifiedLines.size

    val hasChanges: Boolean
        get() = totalChangedLines > 0
}

@Serializable
private data class BaselineSnapshotDto(
    val files: Map<String, String> = emptyMap()
)

/**
 * Local Git sync baseline store for Codevean workspaces.
 * Stores the last-synced (clone / pull / push) text snapshot per project under `filesDir/codevean_git_baselines/`
 * so Weave can compute line-level added/modified gutter markers offline and Tools can preview Pull diffs.
 */
object GitSyncBaselineStore {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun recordWorkspaceBaseline(
        context: Context,
        projectId: String,
        workspaceFileManager: WorkspaceFileManager,
        workspacePath: String
    ) = recordWorkspaceBaseline(
        filesDir = context.applicationContext.filesDir,
        projectId = projectId,
        workspacePath = workspacePath,
        workspaceFileManager = workspaceFileManager
    )

    suspend fun recordWorkspaceBaseline(
        filesDir: File,
        projectId: String,
        workspacePath: String,
        workspaceFileManager: WorkspaceFileManager
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val tree = workspaceFileManager.listWorkspaceTree(workspacePath)
            val map = mutableMapOf<String, String>()
            tree.filterNot { it.isDirectory }.take(400).forEach { node ->
                val load = workspaceFileManager.readEditorFileSafe(workspacePath, node.relativePath)
                if (load is EditorFileLoadResult.Success && load.text.length <= 250_000) {
                    map[node.relativePath] = load.text
                }
            }
            saveBaselineMap(filesDir, projectId, map)
        }
    }

    suspend fun saveBaselineMap(
        filesDir: File,
        projectId: String,
        files: Map<String, String>
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(filesDir, "codevean_git_baselines").apply { mkdirs() }
            val file = File(dir, "$projectId.json")
            file.writeText(
                json.encodeToString(BaselineSnapshotDto(files = files)),
                StandardCharsets.UTF_8
            )
        }
    }

    suspend fun loadBaselineFileContent(
        context: Context,
        projectId: String,
        relativePath: String
    ): String? = loadBaselineFileContent(
        filesDir = context.applicationContext.filesDir,
        projectId = projectId,
        relativePath = relativePath
    )

    suspend fun loadBaselineFileContent(
        filesDir: File,
        projectId: String,
        relativePath: String
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(File(filesDir, "codevean_git_baselines"), "$projectId.json")
            if (!file.exists()) return@withContext null
            val dto = json.decodeFromString<BaselineSnapshotDto>(file.readText(StandardCharsets.UTF_8))
            dto.files[relativePath.replace('\\', '/').trimStart('/')]
        }.getOrNull()
    }

    /**
     * Pure line-level diff comparator computing 1-based [addedLines] and [modifiedLines]
     * between [baselineContent] and [currentContent].
     */
    fun computeLineDiff(
        baselineContent: String? = null,
        currentContent: String = "",
        baselineText: String? = baselineContent,
        currentText: String = currentContent
    ): GitLineDiffSummary {
        val effectiveBaseline = baselineText ?: baselineContent
        val effectiveCurrent = if (currentText.isNotEmpty() || currentContent.isEmpty()) currentText else currentContent
        if (effectiveBaseline == null || effectiveBaseline == effectiveCurrent) {
            return GitLineDiffSummary()
        }

        val oldLines = effectiveBaseline.replace("\r\n", "\n").split('\n')
        val newLines = effectiveCurrent.replace("\r\n", "\n").split('\n')

        // Fast LCS table on bounded line counts; fallback to positional line comparison on huge files
        if (oldLines.size * newLines.size > 250_000) {
            val added = mutableSetOf<Int>()
            val modified = mutableSetOf<Int>()
            for (i in newLines.indices) {
                if (i >= oldLines.size) {
                    added += (i + 1)
                } else if (newLines[i] != oldLines[i]) {
                    modified += (i + 1)
                }
            }
            return GitLineDiffSummary(addedLines = added, modifiedLines = modified)
        }

        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    1 + dp[i + 1][j + 1]
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val added = mutableSetOf<Int>()
        val modified = mutableSetOf<Int>()
        var i = 0
        var j = 0
        var pendingRemoved = 0

        while (i < m && j < n) {
            if (oldLines[i] == newLines[j]) {
                pendingRemoved = 0
                i++
                j++
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                pendingRemoved++
                i++
            } else {
                if (pendingRemoved > 0) {
                    modified += (j + 1)
                    pendingRemoved--
                } else {
                    added += (j + 1)
                }
                j++
            }
        }
        while (i < m) {
            pendingRemoved++
            i++
        }
        while (j < n) {
            if (pendingRemoved > 0) {
                modified += (j + 1)
                pendingRemoved--
            } else {
                added += (j + 1)
            }
            j++
        }

        return GitLineDiffSummary(addedLines = added, modifiedLines = modified)
    }
}
