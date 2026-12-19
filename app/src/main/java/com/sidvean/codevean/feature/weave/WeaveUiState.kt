package com.sidvean.codevean.feature.weave

import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.workspace.GitLineDiffSummary
import com.sidvean.codevean.core.data.workspace.WorkspaceFileNode
import com.sidvean.codevean.feature.projects.WorkspaceProject

enum class EditorLanguage(val displayName: String) {
    KOTLIN("Kotlin"),
    C("C"),
    CPP("C++"),
    JAVA("Java"),
    PYTHON("Python"),
    SQL("SQL"),
    HTML("HTML"),
    CSS("CSS"),
    JAVASCRIPT("JavaScript"),
    MARKDOWN("Markdown"),
    PLAIN("Text");

    companion object {
        fun fromPath(path: String): EditorLanguage =
            when (path.substringAfterLast('.', "").lowercase()) {
                "kt", "kts" -> KOTLIN
                "c", "h" -> C
                "cpp", "cc", "cxx", "hpp", "hh" -> CPP
                "java" -> JAVA
                "py" -> PYTHON
                "sql" -> SQL
                "html", "htm" -> HTML
                "css" -> CSS
                "js", "mjs", "cjs", "jsx", "ts", "tsx" -> JAVASCRIPT
                "md" -> MARKDOWN
                else -> PLAIN
            }
    }
}

enum class DiagnosticSeverity {
    ERROR,
    WARNING,
    INFO
}

data class CodeDiagnostic(
    val filePath: String,
    val line: Int,
    val column: Int,
    val message: String,
    val severity: DiagnosticSeverity = DiagnosticSeverity.ERROR
)

data class CodeSymbol(
    val name: String,
    val kind: String,
    val filePath: String,
    val line: Int,
    val column: Int = 1
)

data class JumpToLineRequest(
    val filePath: String,
    val line: Int,
    val column: Int = 1,
    val requestId: Long = System.nanoTime()
)

data class GhostTextSuggestion(
    val tabPath: String,
    val line: Int,
    val column: Int,
    val text: String
)

data class FindReplaceState(
    val visible: Boolean = false,
    val query: String = "",
    val replaceText: String = "",
    val caseSensitive: Boolean = false,
    val showReplace: Boolean = false
)

data class OpenEditorTab(
    val relativePath: String,
    val fileName: String,
    val content: String,
    val isDirty: Boolean = false,
    val cursorLine: Int = 1,
    val cursorColumn: Int = 1,
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    val savedContent: String = content,
    val externalRevision: Long = 0L,
    val isBufferEvicted: Boolean = false
) {
    val language: EditorLanguage get() = EditorLanguage.fromPath(relativePath)
    val hasUnsavedChanges: Boolean get() = isDirty
}

enum class WeaveSurfaceMode {
    EDITOR,
    FILES
}

enum class WeaveTerminalTab {
    LOCAL_SHELL,
    BUILD_LOGS,
    PROBLEMS
}

enum class RunBuildTab {
    CONSOLE_OUTPUT,
    LIVE_PREVIEW
}

enum class RunBuildStatus {
    IDLE,
    RUNNING,
    PASSED,
    FAILED
}

enum class RunExecutionScope(val label: String) {
    THIS_FILE("This file"),
    WHOLE_PROJECT("Whole project")
}

data class TerminalLine(
    val text: String,
    val isCommand: Boolean = false,
    val isError: Boolean = false,
    val isSuccess: Boolean = false,
    val jumpFilePath: String? = null,
    val jumpLine: Int? = null,
    val jumpColumn: Int = 1
)

data class RunBuildState(
    val visible: Boolean = false,
    val activeTab: RunBuildTab = RunBuildTab.CONSOLE_OUTPUT,
    val status: RunBuildStatus = RunBuildStatus.IDLE,
    val executionScope: RunExecutionScope = RunExecutionScope.THIS_FILE,
    val resolvedRuntime: ExecutionRuntime? = null,
    val targetFilePath: String? = null,
    val elapsedSeconds: Int = 0,
    val progressFraction: Float = 0f,
    val logs: List<TerminalLine> = emptyList(),
    val webPreviewHtml: String? = null,
    val webPreviewBaseUrl: String? = null,
    val webPreviewUrl: String? = null,
    val previewDocumentContent: String? = null,
    val previewDocumentPath: String? = null,
    val filesCheckedCount: Int = 0,
    val downloadedApkPath: String? = null,
    val apkPackageName: String? = null,
    val apkVersionLabel: String? = null,
    val apkFileSizeLabel: String? = null,
    val cloudRunNumber: Int? = null,
    val activeWorkflowPath: String? = null,
    val runtimeNotice: String? = null,
    val runnerEngineLabel: String? = null,
    val isVeanterLocalPty: Boolean = false,
    val isBuiltInOfflineRuntime: Boolean = false,
    val previewRevision: Long = 0L,
    val stdinInput: String = "",
    val isInteractiveSessionActive: Boolean = false,
    val interactiveInputDraft: String = "",
    val hasOpenPartialOutputLine: Boolean = false,
    val requiresCloudRunnerSignIn: Boolean = false
)

internal data class StreamingConsoleAppendResult(
    val logs: List<TerminalLine>,
    val hasOpenPartialLine: Boolean
)

internal fun appendStreamingConsoleChunk(
    currentLogs: List<TerminalLine>,
    chunk: String,
    isError: Boolean,
    hasOpenPartialLine: Boolean,
    maxLines: Int = 240
): StreamingConsoleAppendResult {
    if (chunk.isEmpty()) {
        return StreamingConsoleAppendResult(currentLogs, hasOpenPartialLine)
    }
    val normalized = chunk.replace("\r\n", "\n").replace("\r", "\n")
    val endsWithNewline = normalized.endsWith('\n')
    val rawParts = normalized.split('\n')
    val parts = if (endsWithNewline) rawParts.dropLast(1) else rawParts
    if (parts.isEmpty()) {
        return StreamingConsoleAppendResult(currentLogs, false)
    }

    val updated = currentLogs.toMutableList()
    var openPartial = hasOpenPartialLine

    parts.forEachIndexed { index, part ->
        if (index == 0 && openPartial && updated.isNotEmpty() && updated.last().isError == isError) {
            val prev = updated.last()
            updated[updated.lastIndex] = prev.copy(text = prev.text + part)
        } else {
            updated.add(TerminalLine(text = part, isError = isError))
        }
        openPartial = (index == parts.lastIndex) && !endsWithNewline
    }

    val capped = if (updated.size > maxLines) updated.takeLast(maxLines) else updated
    return StreamingConsoleAppendResult(
        logs = capped,
        hasOpenPartialLine = openPartial
    )
}

internal fun appendInteractiveInputEcho(
    currentLogs: List<TerminalLine>,
    input: String,
    hasOpenPartialLine: Boolean,
    maxLines: Int = 240
): StreamingConsoleAppendResult {
    val updated = currentLogs.toMutableList()
    if (hasOpenPartialLine && updated.isNotEmpty() && !updated.last().isError) {
        val prev = updated.last()
        val sep = if (input.isEmpty() || prev.text.isEmpty() || prev.text.last().isWhitespace()) "" else " "
        updated[updated.lastIndex] = prev.copy(text = prev.text + sep + input)
    } else {
        updated.add(
            TerminalLine(
                text = if (input.isEmpty()) "↵" else "› $input",
                isCommand = true
            )
        )
    }
    val capped = if (updated.size > maxLines) updated.takeLast(maxLines) else updated
    return StreamingConsoleAppendResult(
        logs = capped,
        hasOpenPartialLine = false
    )
}

enum class CommandFilter(val label: String) {
    ALL("All"),
    FILES("Files"),
    SYMBOLS("Symbols"),
    COMMANDS("Commands")
}

sealed interface QuickAccessItem {
    val id: String
    val title: String
    val subtitle: String

    data class FileItem(
        override val id: String,
        override val title: String,
        override val subtitle: String,
        val relativePath: String
    ) : QuickAccessItem

    data class SymbolItem(
        override val id: String,
        override val title: String,
        override val subtitle: String,
        val filePath: String,
        val line: Int,
        val column: Int = 1
    ) : QuickAccessItem

    data class ActionItem(
        override val id: String,
        override val title: String,
        override val subtitle: String,
        val actionId: WeaveCommandAction
    ) : QuickAccessItem
}

enum class WeaveCommandAction {
    SAVE_FILE,
    FIND_IN_FILE,
    SEARCH_IN_PROJECT,
    FORMAT_FILE,
    OPEN_FILES,
    OPEN_TERMINAL,
    RUN_CURRENT_FILE,
    RUN_WORKSPACE_CHECK,
    NEW_FILE,
    TOGGLE_WORD_WRAP,
    TOGGLE_AI_AUTOCOMPLETE
}

sealed interface FilesDialogState {
    data object None : FilesDialogState
    data class NewFile(val input: String = "", val error: String? = null) : FilesDialogState
    data class NewFolder(val input: String = "", val error: String? = null) : FilesDialogState
    data class RenameEntry(val relativePath: String, val input: String, val error: String? = null) : FilesDialogState
    data class ConfirmDelete(val relativePath: String, val displayName: String) : FilesDialogState
}

sealed interface UnsavedChangesPrompt {
    data object None : UnsavedChangesPrompt
    data class CloseTab(
        val relativePath: String,
        val fileName: String
    ) : UnsavedChangesPrompt

    data class RunBuild(
        val unsavedFileNames: List<String>,
        val scope: RunExecutionScope = RunExecutionScope.WHOLE_PROJECT
    ) : UnsavedChangesPrompt

    data class SwitchWorkspace(
        val previousProject: WorkspaceProject,
        val targetProject: WorkspaceProject,
        val unsavedFileNames: List<String>
    ) : UnsavedChangesPrompt
}

/**
 * Complete immutable UDF state for Weave IDE powered by Sora Editor.
 */
data class WeaveUiState(
    val activeProject: WorkspaceProject? = null,
    val surfaceMode: WeaveSurfaceMode = WeaveSurfaceMode.EDITOR,
    val fileTree: List<WorkspaceFileNode> = emptyList(),
    val collapsedFolders: Set<String> = emptySet(),
    val filesSearchQuery: String = "",
    val isFilesSearchActive: Boolean = false,
    val openTabs: List<OpenEditorTab> = emptyList(),
    val activeTabPath: String? = null,
    val activeCursorLine: Int = 1,
    val activeCursorColumn: Int = 1,
    val pendingJump: JumpToLineRequest? = null,
    val findReplace: FindReplaceState = FindReplaceState(),
    val diagnostics: List<CodeDiagnostic> = emptyList(),
    val symbols: List<CodeSymbol> = emptyList(),
    val settings: CodeveanSettings = CodeveanSettings(),
    val terminalVisible: Boolean = false,
    val terminalTab: WeaveTerminalTab = WeaveTerminalTab.LOCAL_SHELL,
    val shellInput: String = "",
    val shellHistory: List<TerminalLine> = defaultShellWelcome(),
    val runBuild: RunBuildState = RunBuildState(),
    val commandsVisible: Boolean = false,
    val commandsQuery: String = "",
    val commandsFilter: CommandFilter = CommandFilter.ALL,
    val filesDialog: FilesDialogState = FilesDialogState.None,
    val unsavedChangesPrompt: UnsavedChangesPrompt = UnsavedChangesPrompt.None,
    val pendingExternalReloadPaths: Set<String> = emptySet(),
    val workspaceSearch: WorkspaceSearchUiState = WorkspaceSearchUiState(),
    val recentTerminalCommands: List<String> = emptyList(),
    val terminalPresets: List<String> = listOf(
        "ls",
        "check",
        "clang main.c -o /tmp/a.out && /tmp/a.out",
        "python3 main.py"
    ),
    val activeFileGitDiff: GitLineDiffSummary = GitLineDiffSummary(),
    val aiAutocompleteEnabled: Boolean = false,
    val isAiProviderConfigured: Boolean = false,
    val ghostSuggestion: GhostTextSuggestion? = null,
    val isFetchingGhostSuggestion: Boolean = false,
    val pendingOpenCloudShell: Boolean = false,
    val quickOpenFile: QuickOpenFileState? = null,
    val statusMessage: String? = null
) {
    val isQuickOpenMode: Boolean
        get() = quickOpenFile != null && activeProject?.id == QUICK_OPEN_WORKSPACE_ID

    val activeTab: OpenEditorTab?
        get() = openTabs.firstOrNull { it.relativePath == activeTabPath } ?: openTabs.firstOrNull()

    val hasUnsavedChanges: Boolean
        get() = openTabs.any { it.hasUnsavedChanges }

    val unsavedTabCount: Int
        get() = openTabs.count { it.hasUnsavedChanges }

    val activeFileDiagnostics: List<CodeDiagnostic>
        get() {
            val path = activeTab?.relativePath ?: return emptyList()
            return diagnostics.filter { it.filePath == path }
        }

    val cursorLineAndColumn: Pair<Int, Int>
        get() {
            if (activeTab == null) return 1 to 1
            return activeCursorLine to activeCursorColumn
        }

    val activeBreadcrumb: String
        get() {
            val tab = activeTab ?: return ""
            val nearest = symbols
                .filter { it.filePath == tab.relativePath && it.line <= activeCursorLine }
                .maxByOrNull { it.line }
            return if (nearest != null) {
                "${nearest.kind} · ${nearest.name}"
            } else {
                tab.relativePath
            }
        }
}

fun defaultShellWelcome(): List<TerminalLine> = listOf(
    TerminalLine(text = "Codevean local workspace shell (type 'help' for commands)"),
    TerminalLine(text = "$ ls", isCommand = true)
)

const val QUICK_OPEN_WORKSPACE_ID = "__quick_open__"

data class QuickOpenFileState(
    val fileName: String,
    val extension: String,
    val absolutePath: String,
    val language: EditorLanguage,
    val isRunnable: Boolean,
    val byteSize: Long
)
