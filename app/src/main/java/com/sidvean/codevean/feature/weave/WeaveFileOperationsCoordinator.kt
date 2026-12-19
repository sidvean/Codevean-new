package com.sidvean.codevean.feature.weave

import android.content.Context
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.GitLineDiffSummary
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.data.workspace.PracticalStarterTemplate
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileNode
import com.sidvean.codevean.core.data.workspace.WorkspaceSearchEngine
import com.sidvean.codevean.core.di.WorkspaceFileChangeEvent
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.WorkspaceProject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

internal class WeaveFileOperationsCoordinator(
    private val appContext: Context,
    private val workspaceFileManager: WorkspaceFileManager,
    private val workspaceFileChanges: SharedFlow<WorkspaceFileChangeEvent>,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<WeaveUiState>,
    private val onCancelAndClearGhostText: () -> Unit,
    private val onScheduleLiveAnalysis: (expectedProjectId: String, relativePath: String, content: String) -> Unit,
    private val onRefreshWorkspaceAnalysis: (
        expectedProjectId: String,
        projectPath: String,
        nodes: List<WorkspaceFileNode>,
        openTabs: List<OpenEditorTab>
    ) -> Job,
    private val onObserveProjectTerminalCommands: (projectId: String) -> Unit,
    private val onCancelAllWorkspaceJobs: () -> Unit,
    private val getLoadedProjectId: () -> String?,
    private val setLoadedProjectId: (String?) -> Unit
) {
    private val autoSaveJobs = ConcurrentHashMap<String, Job>()
    private var gitDiffJob: Job? = null
    private var workspaceSearchJob: Job? = null

    @Volatile
    private var pendingOpenRelativePath: String? = null

    fun observeExternalWorkspaceChanges() {
        scope.launch {
            workspaceFileChanges.collect { event ->
                val project = uiState.value.activeProject ?: return@collect
                if (project.workspacePath != event.workspacePath) return@collect

                val expectedProjectId = project.id
                val updatedNodes = suspendRunCatching {
                    workspaceFileManager.listWorkspaceTree(project.workspacePath)
                }.getOrDefault(uiState.value.fileTree)

                val fileExistsOnDisk = withContext(Dispatchers.IO) {
                    suspendRunCatching {
                        workspaceFileManager.resolveConfinedFile(project.workspacePath, event.relativePath).exists()
                    }.getOrDefault(false)
                }

                val reloadedContent = if (fileExistsOnDisk) {
                    when (
                        val res = workspaceFileManager.readEditorFileSafe(project.workspacePath, event.relativePath)
                    ) {
                        is EditorFileLoadResult.Success -> res.text
                        else -> null
                    }
                } else {
                    null
                }

                if (uiState.value.activeProject?.id != expectedProjectId ||
                    uiState.value.activeProject?.workspacePath != event.workspacePath
                ) return@collect

                val shortName = event.relativePath.substringAfterLast('/')
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId ||
                        state.activeProject.workspacePath != event.workspacePath
                    ) return@update state
                    var skippedDirtyReload = false
                    var closedDeletedTab = false
                    val updatedTabs = if (!fileExistsOnDisk) {
                        state.openTabs.mapNotNull { tab ->
                            if (tab.relativePath == event.relativePath) {
                                if (tab.hasUnsavedChanges) {
                                    skippedDirtyReload = true
                                    tab
                                } else {
                                    closedDeletedTab = true
                                    null
                                }
                            } else {
                                tab
                            }
                        }
                    } else if (reloadedContent != null) {
                        state.openTabs.map { tab ->
                            if (tab.relativePath == event.relativePath) {
                                if (tab.hasUnsavedChanges) {
                                    skippedDirtyReload = true
                                    tab
                                } else {
                                    tab.copy(
                                        content = reloadedContent,
                                        savedContent = reloadedContent,
                                        isDirty = false,
                                        isBufferEvicted = false,
                                        externalRevision = tab.externalRevision + 1L
                                    )
                                }
                            } else {
                                tab
                            }
                        }
                    } else {
                        state.openTabs
                    }
                    val updatedActiveTabPath = if (closedDeletedTab && state.activeTabPath == event.relativePath) {
                        updatedTabs.firstOrNull()?.relativePath
                    } else {
                        state.activeTabPath
                    }
                    val boundedTabs = boundOpenTabBuffers(updatedTabs, updatedActiveTabPath)
                    val updatedPendingReloads = if (skippedDirtyReload) {
                        state.pendingExternalReloadPaths + event.relativePath
                    } else {
                        state.pendingExternalReloadPaths - event.relativePath
                    }
                    val nextStatus = when {
                        !fileExistsOnDisk && closedDeletedTab -> "Closed deleted file $shortName"
                        !fileExistsOnDisk && skippedDirtyReload -> "$shortName deleted on disk; kept local unsaved edits"
                        !fileExistsOnDisk -> state.statusMessage
                        skippedDirtyReload -> "$shortName changed on disk; kept local unsaved edits"
                        reloadedContent != null -> "Reloaded $shortName from Core patch"
                        else -> state.statusMessage
                    }
                    state.copy(
                        fileTree = updatedNodes,
                        openTabs = boundedTabs,
                        activeTabPath = updatedActiveTabPath,
                        pendingExternalReloadPaths = updatedPendingReloads,
                        statusMessage = nextStatus
                    )
                }

                notifyWebPreviewIfRelevant(event.relativePath)
                refreshActiveFileGitDiff()
                onRefreshWorkspaceAnalysis(expectedProjectId, project.workspacePath, updatedNodes, uiState.value.openTabs)
            }
        }
    }

    fun keepLocalBufferForExternalChange(relativePath: String) {
        uiState.update { state ->
            state.copy(
                pendingExternalReloadPaths = state.pendingExternalReloadPaths - relativePath,
                statusMessage = "Kept local edits for ${relativePath.substringAfterLast('/')}"
            )
        }
    }

    fun reloadTabFromDisk(relativePath: String) {
        val project = uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        autoSaveJobs.remove(relativePath)?.cancel()
        scope.launch {
            when (val res = workspaceFileManager.readEditorFileSafe(project.workspacePath, relativePath)) {
                is EditorFileLoadResult.Success -> {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        val updatedTabs = state.openTabs.map { tab ->
                            if (tab.relativePath == relativePath) {
                                tab.copy(
                                    content = res.text,
                                    savedContent = res.text,
                                    isDirty = false,
                                    isBufferEvicted = false,
                                    externalRevision = tab.externalRevision + 1L
                                )
                            } else {
                                tab
                            }
                        }
                        state.copy(
                            openTabs = updatedTabs,
                            pendingExternalReloadPaths = state.pendingExternalReloadPaths - relativePath,
                            statusMessage = "Reloaded ${relativePath.substringAfterLast('/')} from disk"
                        )
                    }
                    onScheduleLiveAnalysis(expectedProjectId, relativePath, res.text)
                    refreshActiveFileGitDiff()
                }
                else -> {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            pendingExternalReloadPaths = state.pendingExternalReloadPaths - relativePath,
                            statusMessage = "Could not reload ${relativePath.substringAfterLast('/')} from disk"
                        )
                    }
                }
            }
        }
    }

    suspend fun loadWorkspaceFromDisk(project: WorkspaceProject) {
        val expectedProjectId = project.id
        onCancelAllWorkspaceJobs()

        val nodes = suspendRunCatching {
            workspaceFileManager.listWorkspaceTree(project.workspacePath)
        }.getOrDefault(emptyList())

        val requestedPath = pendingOpenRelativePath?.also { pendingOpenRelativePath = null }
        val primaryFile = requestedPath?.let { target ->
            nodes.firstOrNull { !it.isDirectory && it.relativePath == target }
        } ?: pickPrimaryFile(nodes, project.template)
        val initialTabs = if (primaryFile != null) {
            when (val res = workspaceFileManager.readEditorFileSafe(project.workspacePath, primaryFile.relativePath)) {
                is EditorFileLoadResult.Success -> listOf(
                    OpenEditorTab(
                        relativePath = primaryFile.relativePath,
                        fileName = primaryFile.name,
                        content = res.text,
                        savedContent = res.text,
                        isDirty = false,
                        externalRevision = 1L
                    )
                )
                else -> emptyList()
            }
        } else {
            emptyList()
        }

        if (getLoadedProjectId() != expectedProjectId) return

        val initialShell = listOf(
            TerminalLine(text = "Workspace: ${project.name} (${project.template.label})"),
            TerminalLine(text = "Type 'help' for local commands (ls, cat, check, touch, mkdir).")
        )

        uiState.update {
            it.copy(
                activeProject = project,
                fileTree = nodes,
                collapsedFolders = emptySet(),
                openTabs = initialTabs,
                activeTabPath = initialTabs.firstOrNull()?.relativePath,
                activeCursorLine = 1,
                activeCursorColumn = 1,
                pendingJump = null,
                diagnostics = emptyList(),
                symbols = emptyList(),
                activeFileGitDiff = GitLineDiffSummary(),
                ghostSuggestion = null,
                isFetchingGhostSuggestion = false,
                findReplace = FindReplaceState(),
                unsavedChangesPrompt = UnsavedChangesPrompt.None,
                pendingExternalReloadPaths = emptySet(),
                workspaceSearch = WorkspaceSearchUiState(),
                shellHistory = initialShell,
                runBuild = RunBuildState()
            )
        }

        onObserveProjectTerminalCommands(project.id)
        refreshActiveFileGitDiff()
        onRefreshWorkspaceAnalysis(project.id, project.workspacePath, nodes, initialTabs)
    }

    fun refreshActiveFileGitDiff() {
        gitDiffJob?.cancel()
        val project = uiState.value.activeProject ?: run {
            uiState.update { it.copy(activeFileGitDiff = GitLineDiffSummary()) }
            return
        }
        val tab = uiState.value.activeTab ?: run {
            uiState.update { it.copy(activeFileGitDiff = GitLineDiffSummary()) }
            return
        }
        val projectId = project.id
        val tabPath = tab.relativePath
        val snapshotContent = tab.content
        gitDiffJob = scope.launch {
            val baseline = GitSyncBaselineStore.loadBaselineFileContent(
                context = appContext,
                projectId = projectId,
                relativePath = tabPath
            )
            val diff = if (baseline != null) {
                GitSyncBaselineStore.computeLineDiff(baseline, snapshotContent)
            } else {
                GitLineDiffSummary()
            }
            uiState.update { state ->
                if (state.activeProject?.id != projectId || state.activeTabPath != tabPath) {
                    state
                } else {
                    state.copy(activeFileGitDiff = diff)
                }
            }
        }
    }

    fun notifyWebPreviewIfRelevant(relativePath: String) {
        val lower = relativePath.lowercase()
        if (lower.endsWith(".html") || lower.endsWith(".htm") ||
            lower.endsWith(".css") || lower.endsWith(".js") || lower.endsWith(".mjs")
        ) {
            val rev = executionRuntimeManager.notifyWebPreviewContentSaved()
            uiState.update { state ->
                state.copy(runBuild = state.runBuild.copy(previewRevision = rev))
            }
        }
    }

    private fun pickPrimaryFile(
        nodes: List<WorkspaceFileNode>,
        template: LanguageTemplate
    ): WorkspaceFileNode? {
        val files = nodes.filterNot { it.isDirectory }
        if (files.isEmpty()) return null
        val preferredName = when (template) {
            LanguageTemplate.KOTLIN_ANDROID -> "MainScreen.kt"
            LanguageTemplate.C -> "main.c"
            LanguageTemplate.CPP -> "main.cpp"
            LanguageTemplate.PYTHON -> "main.py"
            LanguageTemplate.JAVA -> "Main.java"
            LanguageTemplate.SQL -> "lab.sql"
            LanguageTemplate.WEB -> "index.html"
        }
        return files.firstOrNull { it.name.equals(preferredName, ignoreCase = true) }
            ?: files.firstOrNull { !it.name.equals("README.md", ignoreCase = true) }
            ?: files.first()
    }

    fun openFreshWorkspaceFile(targetProjectId: String, relativePath: String) {
        pendingOpenRelativePath = relativePath
        val active = uiState.value.activeProject
        if (active == null || active.id != targetProjectId) {
            return
        }
        pendingOpenRelativePath = null
        scope.launch {
            val updatedNodes = suspendRunCatching {
                workspaceFileManager.listWorkspaceTree(active.workspacePath)
            }.getOrDefault(uiState.value.fileTree)
            val res = workspaceFileManager.readEditorFileSafe(active.workspacePath, relativePath)
            val freshText = (res as? EditorFileLoadResult.Success)?.text
            if (freshText == null) {
                openFile(relativePath)
                return@launch
            }
            uiState.update { state ->
                if (state.activeProject?.id != targetProjectId) return@update state
                val existingIdx = state.openTabs.indexOfFirst { it.relativePath == relativePath }
                val updatedTab = if (existingIdx >= 0) {
                    state.openTabs[existingIdx].copy(
                        content = freshText,
                        savedContent = freshText,
                        isDirty = false,
                        isBufferEvicted = false,
                        externalRevision = state.openTabs[existingIdx].externalRevision + 1L
                    )
                } else {
                    OpenEditorTab(
                        relativePath = relativePath,
                        fileName = relativePath.substringAfterLast('/'),
                        content = freshText,
                        savedContent = freshText,
                        isDirty = false,
                        cursorLine = 1,
                        cursorColumn = 1,
                        externalRevision = 1L
                    )
                }
                val nextTabs = if (existingIdx >= 0) {
                    state.openTabs.toMutableList().apply { set(existingIdx, updatedTab) }
                } else {
                    state.openTabs + updatedTab
                }
                state.copy(
                    surfaceMode = WeaveSurfaceMode.EDITOR,
                    fileTree = updatedNodes,
                    openTabs = boundOpenTabBuffers(nextTabs, relativePath),
                    activeTabPath = relativePath,
                    activeCursorLine = 1,
                    activeCursorColumn = 1,
                    pendingJump = null,
                    terminalVisible = false,
                    commandsVisible = false,
                    workspaceSearch = state.workspaceSearch.copy(visible = false)
                )
            }
            refreshActiveFileGitDiff()
            onRefreshWorkspaceAnalysis(targetProjectId, active.workspacePath, updatedNodes, uiState.value.openTabs)
        }
    }

    fun openFile(relativePath: String, targetLine: Int? = null, targetColumn: Int = 1) {
        val project = uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        onCancelAndClearGhostText()
        scope.launch {
            val existing = uiState.value.openTabs.firstOrNull { it.relativePath == relativePath }
            val jump = targetLine?.let {
                JumpToLineRequest(filePath = relativePath, line = it, column = targetColumn.coerceAtLeast(1))
            }
            if (existing != null) {
                if (existing.isBufferEvicted) {
                    val reloaded = workspaceFileManager.readEditorFileSafe(project.workspacePath, relativePath)
                    val hydratedText = (reloaded as? EditorFileLoadResult.Success)?.text
                    if (hydratedText == null) {
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(statusMessage = "Could not reload ${existing.fileName} from disk.")
                        }
                        return@launch
                    }
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        val hydratedTabs = state.openTabs.map { tab ->
                            if (tab.relativePath == relativePath) {
                                tab.copy(
                                    content = hydratedText,
                                    savedContent = hydratedText,
                                    isDirty = false,
                                    isBufferEvicted = false,
                                    externalRevision = tab.externalRevision + 1L
                                )
                            } else {
                                tab
                            }
                        }
                        val nextCursorLine = targetLine ?: existing.cursorLine
                        val nextCursorCol = if (targetLine != null) targetColumn.coerceAtLeast(1) else existing.cursorColumn
                        state.copy(
                            surfaceMode = WeaveSurfaceMode.EDITOR,
                            openTabs = boundOpenTabBuffers(hydratedTabs, relativePath),
                            activeTabPath = relativePath,
                            activeCursorLine = nextCursorLine,
                            activeCursorColumn = nextCursorCol,
                            pendingJump = jump,
                            terminalVisible = false,
                            commandsVisible = false,
                            workspaceSearch = state.workspaceSearch.copy(visible = false)
                        )
                    }
                } else {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        val nextCursorLine = targetLine ?: existing.cursorLine
                        val nextCursorCol = if (targetLine != null) targetColumn.coerceAtLeast(1) else existing.cursorColumn
                        state.copy(
                            surfaceMode = WeaveSurfaceMode.EDITOR,
                            openTabs = boundOpenTabBuffers(state.openTabs, relativePath),
                            activeTabPath = relativePath,
                            activeCursorLine = nextCursorLine,
                            activeCursorColumn = nextCursorCol,
                            pendingJump = jump,
                            terminalVisible = false,
                            commandsVisible = false,
                            workspaceSearch = state.workspaceSearch.copy(visible = false)
                        )
                    }
                }
                refreshActiveFileGitDiff()
                return@launch
            }

            when (val loadResult = workspaceFileManager.readEditorFileSafe(project.workspacePath, relativePath)) {
                is EditorFileLoadResult.Success -> {
                    val fileName = relativePath.substringAfterLast('/')
                    val newTab = OpenEditorTab(
                        relativePath = relativePath,
                        fileName = fileName,
                        content = loadResult.text,
                        savedContent = loadResult.text,
                        isDirty = false,
                        cursorLine = targetLine ?: 1,
                        cursorColumn = targetColumn.coerceAtLeast(1),
                        externalRevision = 1L
                    )
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        val nextTabs = if (state.openTabs.any { it.relativePath == relativePath }) {
                            state.openTabs
                        } else {
                            state.openTabs + newTab
                        }
                        val boundedTabs = boundOpenTabBuffers(nextTabs, relativePath)
                        state.copy(
                            surfaceMode = WeaveSurfaceMode.EDITOR,
                            openTabs = boundedTabs,
                            activeTabPath = relativePath,
                            activeCursorLine = targetLine ?: 1,
                            activeCursorColumn = targetColumn.coerceAtLeast(1),
                            pendingJump = jump,
                            terminalVisible = false,
                            commandsVisible = false,
                            workspaceSearch = state.workspaceSearch.copy(visible = false)
                        )
                    }
                    refreshActiveFileGitDiff()
                }
                is EditorFileLoadResult.TooLarge -> {
                    val name = relativePath.substringAfterLast('/')
                    val actualSize = WorkspaceFileManager.formatByteSize(loadResult.sizeBytes)
                    val limitSize = WorkspaceFileManager.formatByteSize(loadResult.limitBytes)
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            statusMessage = "Cannot open $name ($actualSize): files over $limitSize are blocked to protect editor performance."
                        )
                    }
                }
                is EditorFileLoadResult.BinaryOrInvalidUtf8 -> {
                    val name = relativePath.substringAfterLast('/')
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            statusMessage = "Cannot open $name: ${loadResult.reason}"
                        )
                    }
                }
                is EditorFileLoadResult.Error -> {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(statusMessage = loadResult.message)
                    }
                }
            }
        }
    }

    fun selectTab(relativePath: String) {
        onCancelAndClearGhostText()
        val snapshot = uiState.value
        val target = snapshot.openTabs.firstOrNull { it.relativePath == relativePath } ?: return
        val project = snapshot.activeProject
        if (target.isBufferEvicted && project != null) {
            val expectedProjectId = project.id
            scope.launch {
                when (val res = workspaceFileManager.readEditorFileSafe(project.workspacePath, relativePath)) {
                    is EditorFileLoadResult.Success -> {
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            val hydrated = state.openTabs.map { tab ->
                                if (tab.relativePath == relativePath) {
                                    tab.copy(
                                        content = res.text,
                                        savedContent = res.text,
                                        isDirty = false,
                                        isBufferEvicted = false,
                                        externalRevision = tab.externalRevision + 1L
                                    )
                                } else {
                                    tab
                                }
                            }
                            state.copy(
                                openTabs = boundOpenTabBuffers(hydrated, relativePath),
                                activeTabPath = relativePath,
                                activeCursorLine = target.cursorLine,
                                activeCursorColumn = target.cursorColumn,
                                surfaceMode = WeaveSurfaceMode.EDITOR
                            )
                        }
                        refreshActiveFileGitDiff()
                    }
                    else -> {
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(statusMessage = "Could not reload ${target.fileName} from disk.")
                        }
                    }
                }
            }
            return
        }
        uiState.update { state ->
            state.copy(
                openTabs = boundOpenTabBuffers(state.openTabs, relativePath),
                activeTabPath = relativePath,
                activeCursorLine = target.cursorLine,
                activeCursorColumn = target.cursorColumn,
                surfaceMode = WeaveSurfaceMode.EDITOR
            )
        }
        refreshActiveFileGitDiff()
    }

    private fun boundOpenTabBuffers(
        tabs: List<OpenEditorTab>,
        activePath: String?
    ): List<OpenEditorTab> {
        var result = tabs
        if (result.size > MAX_OPEN_TABS) {
            val toDrop = mutableSetOf<String>()
            var excess = result.size - MAX_OPEN_TABS
            for (tab in result) {
                if (excess <= 0) break
                if (tab.relativePath != activePath && !tab.hasUnsavedChanges) {
                    toDrop.add(tab.relativePath)
                    excess--
                }
            }
            if (toDrop.isNotEmpty()) {
                result = result.filterNot { it.relativePath in toDrop }
            }
        }
        val residentCount = result.count { !it.isBufferEvicted }
        if (residentCount > MAX_RESIDENT_TAB_BUFFERS) {
            var toEvict = residentCount - MAX_RESIDENT_TAB_BUFFERS
            result = result.map { tab ->
                if (toEvict > 0 &&
                    tab.relativePath != activePath &&
                    !tab.hasUnsavedChanges &&
                    !tab.isBufferEvicted
                ) {
                    toEvict--
                    tab.copy(
                        content = "",
                        savedContent = "",
                        isBufferEvicted = true
                    )
                } else {
                    tab
                }
            }
        }
        return result
    }

    fun closeTab(relativePath: String) {
        val state = uiState.value
        val targetTab = state.openTabs.firstOrNull { it.relativePath == relativePath } ?: return
        if (!targetTab.hasUnsavedChanges) {
            removeTabImmediate(relativePath)
            return
        }

        if (state.settings.autoSave) {
            val project = state.activeProject
            autoSaveJobs.remove(relativePath)?.cancel()
            scope.launch {
                if (project != null) {
                    val saved = suspendRunCatching {
                        workspaceFileManager.writeFileText(
                            projectPath = project.workspacePath,
                            relativePath = targetTab.relativePath,
                            content = targetTab.content
                        )
                    }
                    if (saved.isFailure) {
                        uiState.update {
                            it.copy(
                                statusMessage = saved.exceptionOrNull()?.message
                                    ?: "Failed to save ${targetTab.fileName}"
                            )
                        }
                        return@launch
                    }
                }
                removeTabImmediate(relativePath)
            }
        } else {
            uiState.update {
                it.copy(
                    unsavedChangesPrompt = UnsavedChangesPrompt.CloseTab(
                        relativePath = targetTab.relativePath,
                        fileName = targetTab.fileName
                    )
                )
            }
        }
    }

    fun removeTabImmediate(relativePath: String) {
        autoSaveJobs.remove(relativePath)?.cancel()
        onCancelAndClearGhostText()
        uiState.update { state ->
            val remaining = state.openTabs.filterNot { it.relativePath == relativePath }
            val nextActiveTab = if (state.activeTabPath == relativePath) {
                remaining.lastOrNull()
            } else {
                remaining.firstOrNull { it.relativePath == state.activeTabPath } ?: remaining.lastOrNull()
            }
            state.copy(
                openTabs = remaining,
                activeTabPath = nextActiveTab?.relativePath,
                activeCursorLine = nextActiveTab?.cursorLine ?: 1,
                activeCursorColumn = nextActiveTab?.cursorColumn ?: 1
            )
        }
        val nextActive = uiState.value.activeTab
        if (nextActive != null && nextActive.isBufferEvicted) {
            selectTab(nextActive.relativePath)
        } else {
            refreshActiveFileGitDiff()
        }
    }

    fun saveActiveFile() {
        val project = uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        val tab = uiState.value.activeTab ?: return
        if (tab.isBufferEvicted) return
        autoSaveJobs.remove(tab.relativePath)?.cancel()
        scope.launch {
            suspendRunCatching {
                workspaceFileManager.writeFileText(
                    projectPath = project.workspacePath,
                    relativePath = tab.relativePath,
                    content = tab.content
                )
            }.onSuccess {
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        openTabs = state.openTabs.map {
                            if (it.relativePath == tab.relativePath) {
                                it.copy(
                                    savedContent = tab.content,
                                    isDirty = it.content != tab.content
                                )
                            } else {
                                it
                            }
                        },
                        pendingExternalReloadPaths = state.pendingExternalReloadPaths - tab.relativePath,
                        statusMessage = "Saved ${tab.fileName}"
                    )
                }
                notifyWebPreviewIfRelevant(tab.relativePath)
                refreshActiveFileGitDiff()
            }.onFailure { error ->
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(statusMessage = error.message ?: "Failed to save ${tab.fileName}")
                }
            }
        }
    }

    fun flushDirtyEditsSilently() {
        val project = uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        val dirtyTabs = uiState.value.openTabs.filter { it.isDirty && !it.isBufferEvicted }
        if (dirtyTabs.isEmpty()) return
        dirtyTabs.forEach { tab -> autoSaveJobs.remove(tab.relativePath)?.cancel() }
        scope.launch {
            val savedMap = mutableMapOf<String, String>()
            dirtyTabs.forEach { tab ->
                suspendRunCatching {
                    workspaceFileManager.writeFileText(
                        projectPath = project.workspacePath,
                        relativePath = tab.relativePath,
                        content = tab.content
                    )
                }.onSuccess {
                    savedMap[tab.relativePath] = tab.content
                    notifyWebPreviewIfRelevant(tab.relativePath)
                }
            }
            if (savedMap.isNotEmpty()) {
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        openTabs = state.openTabs.map { tab ->
                            val savedText = savedMap[tab.relativePath]
                            if (savedText != null) {
                                tab.copy(
                                    savedContent = savedText,
                                    isDirty = tab.content != savedText
                                )
                            } else {
                                tab
                            }
                        },
                        pendingExternalReloadPaths = state.pendingExternalReloadPaths - savedMap.keys
                    )
                }
                refreshActiveFileGitDiff()
            }
        }
    }

    // --- Search & Replace in Project ---

    fun openWorkspaceSearch() {
        uiState.update { state ->
            state.copy(
                workspaceSearch = state.workspaceSearch.copy(visible = true),
                commandsVisible = false
            )
        }
        val query = uiState.value.workspaceSearch.query
        if (query.isNotEmpty()) {
            triggerWorkspaceSearch()
        }
    }

    fun dismissWorkspaceSearch() {
        workspaceSearchJob?.cancel()
        uiState.update { state ->
            state.copy(workspaceSearch = state.workspaceSearch.copy(visible = false))
        }
    }

    fun onWorkspaceSearchQueryChanged(query: String) {
        uiState.update { state ->
            state.copy(
                workspaceSearch = state.workspaceSearch.copy(
                    query = query,
                    errorMessage = null
                )
            )
        }
        triggerWorkspaceSearch()
    }

    fun onWorkspaceReplaceTextChanged(replacement: String) {
        uiState.update { state ->
            state.copy(workspaceSearch = state.workspaceSearch.copy(replaceText = replacement))
        }
    }

    fun toggleWorkspaceSearchCase() {
        uiState.update { state ->
            state.copy(
                workspaceSearch = state.workspaceSearch.copy(
                    caseSensitive = !state.workspaceSearch.caseSensitive
                )
            )
        }
        triggerWorkspaceSearch()
    }

    fun toggleWorkspaceSearchRegex() {
        uiState.update { state ->
            state.copy(
                workspaceSearch = state.workspaceSearch.copy(
                    isRegex = !state.workspaceSearch.isRegex,
                    errorMessage = null
                )
            )
        }
        triggerWorkspaceSearch()
    }

    fun toggleWorkspaceSearchReplace() {
        uiState.update { state ->
            state.copy(
                workspaceSearch = state.workspaceSearch.copy(
                    showReplace = !state.workspaceSearch.showReplace
                )
            )
        }
    }

    private fun triggerWorkspaceSearch(preservedErrorMessage: String? = null) {
        val project = uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        val searchState = uiState.value.workspaceSearch
        val query = searchState.query
        workspaceSearchJob?.cancel()
        if (query.isEmpty()) {
            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(
                    workspaceSearch = state.workspaceSearch.copy(
                        isSearching = false,
                        matches = emptyList(),
                        scannedFiles = 0,
                        truncated = false,
                        errorMessage = preservedErrorMessage
                    )
                )
            }
            return
        }
        workspaceSearchJob = scope.launch {
            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(workspaceSearch = state.workspaceSearch.copy(isSearching = true))
            }
            delay(180L)
            val result = WorkspaceSearchEngine.search(
                workspaceFileManager = workspaceFileManager,
                workspacePath = project.workspacePath,
                query = query,
                caseSensitive = searchState.caseSensitive,
                isRegex = searchState.isRegex
            )
            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(
                    workspaceSearch = state.workspaceSearch.copy(
                        isSearching = false,
                        matches = result.matches,
                        scannedFiles = result.scannedFiles,
                        truncated = result.truncated,
                        errorMessage = result.errorMessage ?: preservedErrorMessage
                    )
                )
            }
        }
    }

    fun replaceAllInWorkspace() {
        val project = uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        val searchState = uiState.value.workspaceSearch
        val query = searchState.query
        if (query.isEmpty()) return

        scope.launch {
            if (uiState.value.hasUnsavedChanges) {
                persistDirtyTabs(expectedProjectId, project.workspacePath, uiState.value.openTabs)
            }
            val outcome = WorkspaceSearchEngine.replaceAllInWorkspace(
                workspaceFileManager = workspaceFileManager,
                workspacePath = project.workspacePath,
                query = query,
                replacement = searchState.replaceText,
                caseSensitive = searchState.caseSensitive,
                isRegex = searchState.isRegex
            )
            if (outcome.errorMessage != null && outcome.filesModified.isEmpty()) {
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        workspaceSearch = state.workspaceSearch.copy(errorMessage = outcome.errorMessage),
                        statusMessage = outcome.errorMessage
                    )
                }
                return@launch
            }

            // Reload any modified open tabs from disk without clobbering concurrent edits
            val reloadedByPath = buildMap<String, String> {
                outcome.modifiedPaths.forEach { relPath ->
                    when (val res = workspaceFileManager.readEditorFileSafe(project.workspacePath, relPath)) {
                        is EditorFileLoadResult.Success -> put(relPath, res.text)
                        else -> Unit
                    }
                }
            }
            val nodes = suspendRunCatching {
                workspaceFileManager.listWorkspaceTree(project.workspacePath)
            }.getOrDefault(uiState.value.fileTree)

            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                val reloadedTabs = state.openTabs.map { tab ->
                    val newText = reloadedByPath[tab.relativePath]
                    if (newText != null) {
                        tab.copy(
                            content = newText,
                            savedContent = newText,
                            isDirty = false,
                            isBufferEvicted = false,
                            externalRevision = tab.externalRevision + 1L
                        )
                    } else {
                        tab
                    }
                }
                state.copy(
                    fileTree = nodes,
                    openTabs = reloadedTabs,
                    workspaceSearch = state.workspaceSearch.copy(errorMessage = outcome.errorMessage),
                    statusMessage = outcome.errorMessage
                        ?: "Replaced ${outcome.totalReplacements} occurrence(s) across ${outcome.filesModified.size} file(s)."
                )
            }
            outcome.modifiedPaths.forEach { notifyWebPreviewIfRelevant(it) }
            refreshActiveFileGitDiff()
            onRefreshWorkspaceAnalysis(expectedProjectId, project.workspacePath, nodes, uiState.value.openTabs)
            triggerWorkspaceSearch(preservedErrorMessage = outcome.errorMessage)
        }
    }

    fun scheduleAutoSave(expectedProjectId: String, relativePath: String, content: String) {
        val project = uiState.value.activeProject ?: return
        if (project.id != expectedProjectId) return
        autoSaveJobs.remove(relativePath)?.cancel()
        val job = scope.launch {
            delay(650L)
            if (uiState.value.activeProject?.id != expectedProjectId) return@launch
            val thisJob = currentCoroutineContext()[Job]
            suspendRunCatching {
                workspaceFileManager.writeFileText(project.workspacePath, relativePath, content)
            }.onSuccess {
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        openTabs = state.openTabs.map {
                            if (it.relativePath == relativePath) {
                                it.copy(
                                    savedContent = content,
                                    isDirty = it.content != content
                                )
                            } else {
                                it
                            }
                        },
                        pendingExternalReloadPaths = state.pendingExternalReloadPaths - relativePath
                    )
                }
                notifyWebPreviewIfRelevant(relativePath)
            }
            if (thisJob != null) {
                autoSaveJobs.remove(relativePath, thisJob)
            }
        }
        autoSaveJobs[relativePath] = job
    }

    suspend fun persistDirtyTabs(
        expectedProjectId: String,
        workspacePath: String,
        tabs: List<OpenEditorTab>
    ): Boolean {
        val dirtyTabs = tabs.filter { it.hasUnsavedChanges && !it.isBufferEvicted }
        if (dirtyTabs.isEmpty()) return true
        var allSucceeded = true
        dirtyTabs.forEach { tab ->
            autoSaveJobs.remove(tab.relativePath)?.cancel()
            val result = suspendRunCatching {
                workspaceFileManager.writeFileText(workspacePath, tab.relativePath, tab.content)
            }
            if (result.isSuccess) {
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        openTabs = state.openTabs.map {
                            if (it.relativePath == tab.relativePath) {
                                it.copy(
                                    savedContent = tab.content,
                                    isDirty = it.content != tab.content
                                )
                            } else {
                                it
                            }
                        }
                    )
                }
            } else {
                allSucceeded = false
            }
        }
        return allSucceeded
    }

    fun cancelAutoSave(relativePath: String) {
        autoSaveJobs.remove(relativePath)?.cancel()
    }

    fun cancelJobs() {
        gitDiffJob?.cancel()
        gitDiffJob = null
        workspaceSearchJob?.cancel()
        workspaceSearchJob = null
        autoSaveJobs.values.forEach { it.cancel() }
        autoSaveJobs.clear()
    }

    private fun cancelAutoSavesForPrefix(relativePath: String) {
        autoSaveJobs.remove(relativePath)?.cancel()
        val prefix = "$relativePath/"
        val matchingKeys = autoSaveJobs.keys.filter { it.startsWith(prefix) }
        matchingKeys.forEach { key ->
            autoSaveJobs.remove(key)?.cancel()
        }
    }

    // --- Files Explorer ---

    fun setSurfaceMode(mode: WeaveSurfaceMode) {
        uiState.update {
            it.copy(
                surfaceMode = mode,
                isFilesSearchActive = false,
                filesSearchQuery = ""
            )
        }
    }

    fun toggleFilesSearch(active: Boolean) {
        uiState.update {
            it.copy(
                isFilesSearchActive = active,
                filesSearchQuery = if (active) it.filesSearchQuery else ""
            )
        }
    }

    fun onFilesSearchQueryChanged(query: String) {
        uiState.update { it.copy(filesSearchQuery = query) }
    }

    fun toggleFolderCollapsed(relativePath: String) {
        uiState.update { state ->
            val updated = if (relativePath in state.collapsedFolders) {
                state.collapsedFolders - relativePath
            } else {
                state.collapsedFolders + relativePath
            }
            state.copy(collapsedFolders = updated)
        }
    }

    fun openNewFileDialog() {
        uiState.update { it.copy(filesDialog = FilesDialogState.NewFile()) }
    }

    fun openNewFolderDialog() {
        uiState.update { it.copy(filesDialog = FilesDialogState.NewFolder()) }
    }

    fun openRenameDialog(relativePath: String) {
        val currentName = relativePath.substringAfterLast('/')
        uiState.update {
            it.copy(filesDialog = FilesDialogState.RenameEntry(relativePath, currentName))
        }
    }

    fun openDeleteEntryDialog(relativePath: String) {
        val name = relativePath.substringAfterLast('/')
        uiState.update {
            it.copy(filesDialog = FilesDialogState.ConfirmDelete(relativePath, name))
        }
    }

    fun updateFilesDialogInput(input: String) {
        uiState.update { state ->
            val updated = when (val dialog = state.filesDialog) {
                is FilesDialogState.NewFile -> dialog.copy(input = input, error = null)
                is FilesDialogState.NewFolder -> dialog.copy(input = input, error = null)
                is FilesDialogState.RenameEntry -> dialog.copy(input = input, error = null)
                else -> dialog
            }
            state.copy(filesDialog = updated)
        }
    }

    fun dismissFilesDialog() {
        uiState.update { it.copy(filesDialog = FilesDialogState.None) }
    }

    fun createFileFromStarterTemplate(starter: PracticalStarterTemplate) {
        val project = uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        scope.launch {
            suspendRunCatching {
                val created = workspaceFileManager.createFilesFromStarterTemplate(
                    projectPath = project.workspacePath,
                    starter = starter,
                    projectTitle = project.name
                )
                val refreshedTree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                created to refreshedTree
            }.onSuccess { (created, tree) ->
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        fileTree = tree,
                        filesDialog = FilesDialogState.None,
                        statusMessage = "Created ${created.name} (${starter.label})"
                    )
                }
                if (uiState.value.activeProject?.id == expectedProjectId) {
                    openFile(created.relativePath)
                }
            }.onFailure { error ->
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    val currentDialog = state.filesDialog
                    val updatedDialog = if (currentDialog is FilesDialogState.NewFile) {
                        currentDialog.copy(error = error.message ?: "Unable to create starter template.")
                    } else {
                        currentDialog
                    }
                    state.copy(
                        filesDialog = updatedDialog,
                        statusMessage = error.message ?: "Unable to create starter template."
                    )
                }
            }
        }
    }

    fun submitFilesDialog() {
        val project = uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        when (val dialog = uiState.value.filesDialog) {
            is FilesDialogState.NewFile -> {
                val input = dialog.input.trim()
                if (input.isEmpty()) {
                    uiState.update {
                        it.copy(filesDialog = dialog.copy(error = "Enter a file name (e.g. Notes.kt)."))
                    }
                    return
                }
                scope.launch {
                    suspendRunCatching {
                        val created = workspaceFileManager.createWorkspaceFile(project.workspacePath, input)
                        val refreshedTree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        created to refreshedTree
                    }.onSuccess { (created, tree) ->
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                fileTree = tree,
                                filesDialog = FilesDialogState.None,
                                statusMessage = "Created ${created.name}"
                            )
                        }
                        if (uiState.value.activeProject?.id == expectedProjectId) {
                            openFile(created.relativePath)
                        }
                    }.onFailure { error ->
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(filesDialog = dialog.copy(error = error.message ?: "Unable to create file."))
                        }
                    }
                }
            }

            is FilesDialogState.NewFolder -> {
                val input = dialog.input.trim()
                if (input.isEmpty()) {
                    uiState.update {
                        it.copy(filesDialog = dialog.copy(error = "Enter a folder name (e.g. components)."))
                    }
                    return
                }
                scope.launch {
                    suspendRunCatching {
                        val created = workspaceFileManager.createWorkspaceFolder(project.workspacePath, input)
                        val refreshedTree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        created to refreshedTree
                    }.onSuccess { (created, tree) ->
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                fileTree = tree,
                                filesDialog = FilesDialogState.None,
                                statusMessage = "Created folder ${created.name}"
                            )
                        }
                    }.onFailure { error ->
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(filesDialog = dialog.copy(error = error.message ?: "Unable to create folder."))
                        }
                    }
                }
            }

            is FilesDialogState.RenameEntry -> {
                val newName = dialog.input.trim()
                if (newName.isEmpty()) {
                    uiState.update {
                        it.copy(filesDialog = dialog.copy(error = "Enter a new name."))
                    }
                    return
                }
                cancelAutoSavesForPrefix(dialog.relativePath)
                scope.launch {
                    suspendRunCatching {
                        val newRelPath = workspaceFileManager.renameWorkspaceEntry(
                            project.workspacePath,
                            dialog.relativePath,
                            newName
                        )
                        val refreshedTree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        newRelPath to refreshedTree
                    }.onSuccess { (newRelPath, tree) ->
                        val oldPrefix = "${dialog.relativePath}/"
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            val updatedTabs = state.openTabs.map { tab ->
                                when {
                                    tab.relativePath == dialog.relativePath -> {
                                        tab.copy(
                                            relativePath = newRelPath,
                                            fileName = newRelPath.substringAfterLast('/')
                                        )
                                    }
                                    tab.relativePath.startsWith(oldPrefix) -> {
                                        val remapped = "$newRelPath/${tab.relativePath.removePrefix(oldPrefix)}"
                                        tab.copy(
                                            relativePath = remapped,
                                            fileName = remapped.substringAfterLast('/')
                                        )
                                    }
                                    else -> tab
                                }
                            }
                            val updatedActivePath = when {
                                state.activeTabPath == dialog.relativePath -> newRelPath
                                state.activeTabPath?.startsWith(oldPrefix) == true -> {
                                    "$newRelPath/${state.activeTabPath.removePrefix(oldPrefix)}"
                                }
                                else -> state.activeTabPath
                            }
                            state.copy(
                                fileTree = tree,
                                openTabs = updatedTabs,
                                activeTabPath = updatedActivePath,
                                filesDialog = FilesDialogState.None,
                                statusMessage = "Renamed to $newName"
                            )
                        }
                        if (uiState.value.activeProject?.id == expectedProjectId) {
                            refreshActiveFileGitDiff()
                            onRefreshWorkspaceAnalysis(expectedProjectId, project.workspacePath, tree, uiState.value.openTabs)
                        }
                    }.onFailure { error ->
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(filesDialog = dialog.copy(error = error.message ?: "Rename failed."))
                        }
                    }
                }
            }

            is FilesDialogState.ConfirmDelete -> {
                cancelAutoSavesForPrefix(dialog.relativePath)
                scope.launch {
                    suspendRunCatching {
                        workspaceFileManager.deleteWorkspaceEntry(project.workspacePath, dialog.relativePath)
                        workspaceFileManager.listWorkspaceTree(project.workspacePath)
                    }.onSuccess { tree ->
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            val remainingTabs = state.openTabs.filterNot { tab ->
                                tab.relativePath == dialog.relativePath ||
                                    tab.relativePath.startsWith("${dialog.relativePath}/")
                            }
                            val nextActive = state.activeTabPath
                                ?.takeIf { p -> remainingTabs.any { it.relativePath == p } }
                                ?: remainingTabs.firstOrNull()?.relativePath
                            state.copy(
                                fileTree = tree,
                                openTabs = remainingTabs,
                                activeTabPath = nextActive,
                                filesDialog = FilesDialogState.None,
                                statusMessage = "Deleted ${dialog.displayName}"
                            )
                        }
                        if (uiState.value.activeProject?.id == expectedProjectId) {
                            refreshActiveFileGitDiff()
                            onRefreshWorkspaceAnalysis(expectedProjectId, project.workspacePath, tree, uiState.value.openTabs)
                        }
                    }.onFailure { error ->
                        uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                filesDialog = FilesDialogState.None,
                                statusMessage = error.message ?: "Delete failed."
                            )
                        }
                    }
                }
            }

            FilesDialogState.None -> Unit
        }
    }

    companion object {
        private const val MAX_OPEN_TABS = 8
        private const val MAX_RESIDENT_TAB_BUFFERS = 6
    }
}
