package com.sidvean.codevean.feature.weave

import android.content.Context
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sidvean.codevean.core.data.local.TerminalCommandDao
import com.sidvean.codevean.core.data.local.TerminalCommandEntity
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiGenerateRequest
import com.sidvean.codevean.core.data.remote.GeminiGenerationConfig
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GeminiStreamEvent
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.AndroidBuildOutcome
import com.sidvean.codevean.core.data.runtime.CustomRunnerResult
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.InteractiveCloudRunnerSession
import com.sidvean.codevean.core.data.runtime.OfflineSqlRunner
import com.sidvean.codevean.core.data.runtime.TermuxExecutionResult
import com.sidvean.codevean.core.data.security.SecretVault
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
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.projects.WorkspaceProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class WeaveViewModel(
    private val appContext: Context,
    private val projectsRepository: ProjectsRepository,
    private val workspaceFileManager: WorkspaceFileManager,
    private val settingsRepository: SettingsRepository,
    private val workspaceFileChanges: SharedFlow<WorkspaceFileChangeEvent>,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val terminalCommandDao: TerminalCommandDao,
    private val secretVault: SecretVault? = null,
    private val multiProviderAiClient: MultiProviderAiClient? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(WeaveUiState())
    val uiState: StateFlow<WeaveUiState> = _uiState.asStateFlow()

    private val autoSaveJobs = ConcurrentHashMap<String, Job>()
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var diagnosticsJob: Job? = null
    private var workspaceAnalysisJob: Job? = null
    private var gitDiffJob: Job? = null
    private var runBuildJob: Job? = null
    @Volatile
    private var activeInteractiveSession: InteractiveCloudRunnerSession? = null
    private var workspaceSearchJob: Job? = null
    private var terminalCommandsJob: Job? = null
    private var aiGhostJob: Job? = null
    private var userOverrodeAiAutocomplete: Boolean = false
    private var lastTextEditTimestampMs: Long = 0L
    private var loadedProjectId: String? = null
    @Volatile
    private var pendingOpenRelativePath: String? = null

    init {
        observeActiveWorkspace()
        observeExternalWorkspaceChanges()
        observeSecretVaultForAiAutocomplete()
    }

    private fun observeSecretVaultForAiAutocomplete() {
        val vault = secretVault ?: return
        viewModelScope.launch {
            refreshAiAutocompleteAvailability(_uiState.value.settings.selectedAiProvider)
            vault.vaultChanges.collect {
                refreshAiAutocompleteAvailability(_uiState.value.settings.selectedAiProvider)
            }
        }
    }

    private suspend fun refreshAiAutocompleteAvailability(provider: AiProvider) {
        val vault = secretVault
        val client = multiProviderAiClient
        val configured = if (vault == null || client == null) {
            false
        } else if (provider == AiProvider.CUSTOM_OPENAI) {
            true
        } else {
            withContext(Dispatchers.IO) {
                suspendRunCatching { vault.hasCredentialFor(provider) }.getOrDefault(false)
            }
        }
        _uiState.update { state ->
            val nextEnabled = when {
                !configured -> false
                userOverrodeAiAutocomplete -> state.aiAutocompleteEnabled
                else -> true
            }
            if (state.isAiProviderConfigured == configured && state.aiAutocompleteEnabled == nextEnabled) {
                state
            } else {
                state.copy(
                    isAiProviderConfigured = configured,
                    aiAutocompleteEnabled = nextEnabled,
                    ghostSuggestion = if (nextEnabled) state.ghostSuggestion else null,
                    isFetchingGhostSuggestion = if (nextEnabled) state.isFetchingGhostSuggestion else false
                )
            }
        }
        if (!configured) {
            aiGhostJob?.cancel()
            aiGhostJob = null
        }
    }

    private fun observeExternalWorkspaceChanges() {
        viewModelScope.launch {
            workspaceFileChanges.collect { event ->
                val project = _uiState.value.activeProject ?: return@collect
                if (project.workspacePath != event.workspacePath) return@collect

                val expectedProjectId = project.id
                val updatedNodes = suspendRunCatching {
                    workspaceFileManager.listWorkspaceTree(project.workspacePath)
                }.getOrDefault(_uiState.value.fileTree)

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

                if (_uiState.value.activeProject?.id != expectedProjectId ||
                    _uiState.value.activeProject?.workspacePath != event.workspacePath
                ) return@collect

                val shortName = event.relativePath.substringAfterLast('/')
                _uiState.update { state ->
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
                refreshWorkspaceAnalysis(expectedProjectId, project.workspacePath, updatedNodes, _uiState.value.openTabs)
            }
        }
    }

    fun keepLocalBufferForExternalChange(relativePath: String) {
        _uiState.update { state ->
            state.copy(
                pendingExternalReloadPaths = state.pendingExternalReloadPaths - relativePath,
                statusMessage = "Kept local edits for ${relativePath.substringAfterLast('/')}"
            )
        }
    }

    fun reloadTabFromDisk(relativePath: String) {
        val project = _uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        autoSaveJobs.remove(relativePath)?.cancel()
        viewModelScope.launch {
            when (val res = workspaceFileManager.readEditorFileSafe(project.workspacePath, relativePath)) {
                is EditorFileLoadResult.Success -> {
                    _uiState.update { state ->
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
                    scheduleLiveAnalysis(expectedProjectId, relativePath, res.text)
                    refreshActiveFileGitDiff()
                }
                else -> {
                    _uiState.update { state ->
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

    private fun observeActiveWorkspace() {
        viewModelScope.launch {
            combine(
                projectsRepository.observeAllProjects(),
                settingsRepository.settingsFlow
            ) { projects, settings ->
                val active = settings.activeWorkspaceId
                    ?.let { id -> projects.firstOrNull { it.id == id } }
                    ?: projects.firstOrNull()
                active to settings
            }.collect { (project, settings) ->
                _uiState.update { it.copy(settings = settings) }
                refreshAiAutocompleteAvailability(settings.selectedAiProvider)

                val currentState = _uiState.value
                val previousProject = currentState.activeProject

                if (project == null) {
                    if (previousProject != null && currentState.hasUnsavedChanges && settings.autoSave) {
                        persistDirtyTabs(previousProject.id, previousProject.workspacePath, currentState.openTabs)
                    }
                    cancelAllWorkspaceJobs()
                    loadedProjectId = null
                    _uiState.update {
                        it.copy(
                            activeProject = null,
                            fileTree = emptyList(),
                            openTabs = emptyList(),
                            activeTabPath = null,
                            activeCursorLine = 1,
                            activeCursorColumn = 1,
                            pendingJump = null,
                            diagnostics = emptyList(),
                            symbols = emptyList(),
                            findReplace = FindReplaceState(),
                            workspaceSearch = WorkspaceSearchUiState(),
                            runBuild = RunBuildState(),
                            activeFileGitDiff = GitLineDiffSummary(),
                            pendingExternalReloadPaths = emptySet(),
                            ghostSuggestion = null,
                            isFetchingGhostSuggestion = false,
                            unsavedChangesPrompt = UnsavedChangesPrompt.None
                        )
                    }
                } else if (project.id != loadedProjectId ||
                    previousProject?.workspacePath != project.workspacePath
                ) {
                    if (previousProject != null && currentState.hasUnsavedChanges) {
                        if (settings.autoSave) {
                            persistDirtyTabs(previousProject.id, previousProject.workspacePath, currentState.openTabs)
                            cancelAllWorkspaceJobs()
                            loadedProjectId = project.id
                            loadWorkspaceFromDisk(project)
                        } else {
                            val unsavedNames = currentState.openTabs
                                .filter { it.hasUnsavedChanges }
                                .map { it.fileName }
                            _uiState.update {
                                it.copy(
                                    unsavedChangesPrompt = UnsavedChangesPrompt.SwitchWorkspace(
                                        previousProject = previousProject,
                                        targetProject = project,
                                        unsavedFileNames = unsavedNames
                                    )
                                )
                            }
                        }
                    } else {
                        cancelAllWorkspaceJobs()
                        loadedProjectId = project.id
                        loadWorkspaceFromDisk(project)
                    }
                } else {
                    _uiState.update { it.copy(activeProject = project) }
                }
            }
        }
    }

    private suspend fun loadWorkspaceFromDisk(project: WorkspaceProject) {
        val expectedProjectId = project.id
        cancelAllWorkspaceJobs()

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

        if (loadedProjectId != expectedProjectId) return

        val initialShell = listOf(
            TerminalLine(text = "Workspace: ${project.name} (${project.template.label})"),
            TerminalLine(text = "Type 'help' for local commands (ls, cat, check, touch, mkdir).")
        )

        _uiState.update {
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

        observeProjectTerminalCommands(project.id)
        refreshActiveFileGitDiff()
        refreshWorkspaceAnalysis(project.id, project.workspacePath, nodes, initialTabs)
    }

    private fun observeProjectTerminalCommands(projectId: String) {
        terminalCommandsJob?.cancel()
        terminalCommandsJob = viewModelScope.launch {
            terminalCommandDao.observeByProject(projectId).collect { entities ->
                val pinned = entities.filter { it.isPinned }.map { it.command }
                val recents = entities.filterNot { it.isPinned }.map { it.command }.distinct().take(8)
                val defaultPresets = listOf(
                    "ls",
                    "check",
                    "clang main.c -o /tmp/a.out && /tmp/a.out",
                    "python3 main.py"
                )
                _uiState.update { state ->
                    if (state.activeProject?.id != projectId) return@update state
                    state.copy(
                        terminalPresets = (pinned + defaultPresets).distinct(),
                        recentTerminalCommands = recents
                    )
                }
            }
        }
    }

    private fun refreshActiveFileGitDiff() {
        gitDiffJob?.cancel()
        val project = _uiState.value.activeProject ?: run {
            _uiState.update { it.copy(activeFileGitDiff = GitLineDiffSummary()) }
            return
        }
        val tab = _uiState.value.activeTab ?: run {
            _uiState.update { it.copy(activeFileGitDiff = GitLineDiffSummary()) }
            return
        }
        val projectId = project.id
        val tabPath = tab.relativePath
        val snapshotContent = tab.content
        gitDiffJob = viewModelScope.launch {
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
            _uiState.update { state ->
                if (state.activeProject?.id != projectId || state.activeTabPath != tabPath) {
                    state
                } else {
                    state.copy(activeFileGitDiff = diff)
                }
            }
        }
    }

    private fun notifyWebPreviewIfRelevant(relativePath: String) {
        val lower = relativePath.lowercase()
        if (lower.endsWith(".html") || lower.endsWith(".htm") ||
            lower.endsWith(".css") || lower.endsWith(".js") || lower.endsWith(".mjs")
        ) {
            val rev = executionRuntimeManager.notifyWebPreviewContentSaved()
            _uiState.update { state ->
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

    // --- Editor, Tabs, Cursor & Jumps ---

    fun openFreshWorkspaceFile(targetProjectId: String, relativePath: String) {
        pendingOpenRelativePath = relativePath
        val active = _uiState.value.activeProject
        if (active == null || active.id != targetProjectId) {
            return
        }
        pendingOpenRelativePath = null
        viewModelScope.launch {
            val updatedNodes = suspendRunCatching {
                workspaceFileManager.listWorkspaceTree(active.workspacePath)
            }.getOrDefault(_uiState.value.fileTree)
            val res = workspaceFileManager.readEditorFileSafe(active.workspacePath, relativePath)
            val freshText = (res as? EditorFileLoadResult.Success)?.text
            if (freshText == null) {
                openFile(relativePath)
                return@launch
            }
            _uiState.update { state ->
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
            refreshWorkspaceAnalysis(targetProjectId, active.workspacePath, updatedNodes, _uiState.value.openTabs)
        }
    }

    fun openFile(relativePath: String, targetLine: Int? = null, targetColumn: Int = 1) {
        val project = _uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        cancelAndClearGhostText()
        viewModelScope.launch {
            val existing = _uiState.value.openTabs.firstOrNull { it.relativePath == relativePath }
            val jump = targetLine?.let {
                JumpToLineRequest(filePath = relativePath, line = it, column = targetColumn.coerceAtLeast(1))
            }
            if (existing != null) {
                if (existing.isBufferEvicted) {
                    val reloaded = workspaceFileManager.readEditorFileSafe(project.workspacePath, relativePath)
                    val hydratedText = (reloaded as? EditorFileLoadResult.Success)?.text
                    if (hydratedText == null) {
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(statusMessage = "Could not reload ${existing.fileName} from disk.")
                        }
                        return@launch
                    }
                    _uiState.update { state ->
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
                    _uiState.update { state ->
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
                    _uiState.update { state ->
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
                    _uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            statusMessage = "Cannot open $name ($actualSize): files over $limitSize are blocked to protect editor performance."
                        )
                    }
                }
                is EditorFileLoadResult.BinaryOrInvalidUtf8 -> {
                    val name = relativePath.substringAfterLast('/')
                    _uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            statusMessage = "Cannot open $name: ${loadResult.reason}"
                        )
                    }
                }
                is EditorFileLoadResult.Error -> {
                    _uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(statusMessage = loadResult.message)
                    }
                }
            }
        }
    }

    fun consumePendingJump() {
        _uiState.update { it.copy(pendingJump = null) }
    }

    fun selectTab(relativePath: String) {
        cancelAndClearGhostText()
        val snapshot = _uiState.value
        val target = snapshot.openTabs.firstOrNull { it.relativePath == relativePath } ?: return
        val project = snapshot.activeProject
        if (target.isBufferEvicted && project != null) {
            val expectedProjectId = project.id
            viewModelScope.launch {
                when (val res = workspaceFileManager.readEditorFileSafe(project.workspacePath, relativePath)) {
                    is EditorFileLoadResult.Success -> {
                        _uiState.update { state ->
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
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(statusMessage = "Could not reload ${target.fileName} from disk.")
                        }
                    }
                }
            }
            return
        }
        _uiState.update { state ->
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
        val state = _uiState.value
        val targetTab = state.openTabs.firstOrNull { it.relativePath == relativePath } ?: return
        if (!targetTab.hasUnsavedChanges) {
            removeTabImmediate(relativePath)
            return
        }

        if (state.settings.autoSave) {
            val project = state.activeProject
            autoSaveJobs.remove(relativePath)?.cancel()
            viewModelScope.launch {
                if (project != null) {
                    val saved = suspendRunCatching {
                        workspaceFileManager.writeFileText(
                            projectPath = project.workspacePath,
                            relativePath = targetTab.relativePath,
                            content = targetTab.content
                        )
                    }
                    if (saved.isFailure) {
                        _uiState.update {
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
            _uiState.update {
                it.copy(
                    unsavedChangesPrompt = UnsavedChangesPrompt.CloseTab(
                        relativePath = targetTab.relativePath,
                        fileName = targetTab.fileName
                    )
                )
            }
        }
    }

    fun confirmUnsavedPromptSave() {
        val snapshot = _uiState.value
        val project = snapshot.activeProject
        when (val prompt = snapshot.unsavedChangesPrompt) {
            UnsavedChangesPrompt.None -> return
            is UnsavedChangesPrompt.CloseTab -> {
                val tab = snapshot.openTabs.firstOrNull { it.relativePath == prompt.relativePath }
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                viewModelScope.launch {
                    if (project != null && tab != null) {
                        val saved = suspendRunCatching {
                            workspaceFileManager.writeFileText(project.workspacePath, tab.relativePath, tab.content)
                        }
                        if (saved.isFailure) {
                            _uiState.update {
                                it.copy(
                                    statusMessage = saved.exceptionOrNull()?.message
                                        ?: "Failed to save ${tab.fileName}"
                                )
                            }
                            return@launch
                        }
                    }
                    removeTabImmediate(prompt.relativePath)
                }
            }
            is UnsavedChangesPrompt.RunBuild -> {
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                executeRunAndBuild(saveDirtyTabsFirst = true, scope = prompt.scope)
            }
            is UnsavedChangesPrompt.SwitchWorkspace -> {
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                viewModelScope.launch {
                    val savedAll = persistDirtyTabs(
                        prompt.previousProject.id,
                        prompt.previousProject.workspacePath,
                        snapshot.openTabs
                    )
                    if (!savedAll) {
                        _uiState.update {
                            it.copy(statusMessage = "Failed to save one or more files before switching workspace.")
                        }
                        return@launch
                    }
                    cancelAllWorkspaceJobs()
                    loadedProjectId = prompt.targetProject.id
                    loadWorkspaceFromDisk(prompt.targetProject)
                }
            }
        }
    }

    fun confirmUnsavedPromptDiscard() {
        when (val prompt = _uiState.value.unsavedChangesPrompt) {
            UnsavedChangesPrompt.None -> return
            is UnsavedChangesPrompt.CloseTab -> {
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                removeTabImmediate(prompt.relativePath)
            }
            is UnsavedChangesPrompt.RunBuild -> {
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                executeRunAndBuild(saveDirtyTabsFirst = false, scope = prompt.scope)
            }
            is UnsavedChangesPrompt.SwitchWorkspace -> {
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                cancelAllWorkspaceJobs()
                viewModelScope.launch {
                    loadedProjectId = prompt.targetProject.id
                    loadWorkspaceFromDisk(prompt.targetProject)
                }
            }
        }
    }

    fun dismissUnsavedPrompt() {
        val prompt = _uiState.value.unsavedChangesPrompt
        _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
        if (prompt is UnsavedChangesPrompt.SwitchWorkspace) {
            viewModelScope.launch {
                settingsRepository.setActiveWorkspaceId(prompt.previousProject.id)
            }
        }
    }

    private fun removeTabImmediate(relativePath: String) {
        autoSaveJobs.remove(relativePath)?.cancel()
        cancelAndClearGhostText()
        _uiState.update { state ->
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
        val nextActive = _uiState.value.activeTab
        if (nextActive != null && nextActive.isBufferEvicted) {
            selectTab(nextActive.relativePath)
        } else {
            refreshActiveFileGitDiff()
        }
    }

    fun markTabDirty(tabKey: String) {
        lastTextEditTimestampMs = System.currentTimeMillis()
        cancelAndClearGhostText()
        val existing = _uiState.value.openTabs.firstOrNull { it.relativePath == tabKey } ?: return
        if (existing.isDirty) return
        _uiState.update { state ->
            state.copy(
                openTabs = state.openTabs.map { tab ->
                    if (tab.relativePath == tabKey) tab.copy(isDirty = true) else tab
                }
            )
        }
    }

    fun onEditorTextChanged(tabKey: String, newText: String) {
        val snapshot = _uiState.value
        val projectId = snapshot.activeProject?.id ?: return
        val targetTab = snapshot.openTabs.firstOrNull { it.relativePath == tabKey } ?: return
        if (newText == targetTab.content && !targetTab.isBufferEvicted && targetTab.isDirty == (newText != targetTab.savedContent)) {
            return
        }

        lastTextEditTimestampMs = System.currentTimeMillis()
        cancelAndClearGhostText()

        var becameClean = false
        _uiState.update { state ->
            if (state.activeProject?.id != projectId) return@update state
            val updatedTabs = state.openTabs.map { tab ->
                if (tab.relativePath == tabKey) {
                    val dirty = newText != tab.savedContent
                    if (!dirty) becameClean = true
                    tab.copy(content = newText, isDirty = dirty, isBufferEvicted = false)
                } else {
                    tab
                }
            }
            state.copy(openTabs = updatedTabs)
        }

        if (becameClean) {
            autoSaveJobs.remove(tabKey)?.cancel()
        }

        scheduleLiveAnalysis(projectId, tabKey, newText)
        if (_uiState.value.activeTabPath == tabKey) {
            refreshActiveFileGitDiff()
            scheduleAiGhostCompletion(projectId, tabKey, newText)
        }
        if (_uiState.value.settings.autoSave && !becameClean) {
            scheduleAutoSave(projectId, tabKey, newText)
        }
    }

    fun formatActiveFile() {
        val snapshot = _uiState.value
        val projectId = snapshot.activeProject?.id ?: return
        val tab = snapshot.activeTab ?: return
        if (tab.isBufferEvicted) return
        val formatted = CodeFormatter.format(
            language = tab.language,
            content = tab.content,
            tabWidth = snapshot.settings.tabWidth
        )
        if (formatted == tab.content) {
            _uiState.update { it.copy(statusMessage = "${tab.fileName} is already formatted") }
            return
        }
        lastTextEditTimestampMs = System.currentTimeMillis()
        cancelAndClearGhostText()
        val tabKey = tab.relativePath
        val dirty = formatted != tab.savedContent
        _uiState.update { state ->
            if (state.activeProject?.id != projectId) return@update state
            state.copy(
                openTabs = state.openTabs.map { current ->
                    if (current.relativePath == tabKey) {
                        current.copy(
                            content = formatted,
                            isDirty = dirty,
                            isBufferEvicted = false,
                            externalRevision = current.externalRevision + 1L
                        )
                    } else {
                        current
                    }
                },
                statusMessage = "Formatted ${tab.fileName}"
            )
        }
        if (!dirty) {
            autoSaveJobs.remove(tabKey)?.cancel()
        } else if (_uiState.value.settings.autoSave) {
            scheduleAutoSave(projectId, tabKey, formatted)
        }
        scheduleLiveAnalysis(projectId, tabKey, formatted)
        refreshActiveFileGitDiff()
    }

    fun onCursorPositionChanged(line: Int, column: Int) {
        val snapshot = _uiState.value
        val activePath = snapshot.activeTab?.relativePath ?: return
        val existingGhost = snapshot.ghostSuggestion
        if (existingGhost != null &&
            (existingGhost.tabPath != activePath || existingGhost.line != line || existingGhost.column != column)
        ) {
            cancelAndClearGhostText()
        } else if (aiGhostJob?.isActive == true &&
            (System.currentTimeMillis() - lastTextEditTimestampMs) > 120L
        ) {
            cancelAndClearGhostText()
        }

        if (snapshot.activeCursorLine == line && snapshot.activeCursorColumn == column) return
        _uiState.update { state ->
            if (state.activeCursorLine == line && state.activeCursorColumn == column) return@update state
            state.copy(
                activeCursorLine = line,
                activeCursorColumn = column
            )
        }
    }

    fun onFlushTabViewport(relativePath: String, line: Int, column: Int, scrollX: Int, scrollY: Int) {
        val safeLine = line.coerceAtLeast(1)
        val safeCol = column.coerceAtLeast(1)
        val safeX = scrollX.coerceAtLeast(0)
        val safeY = scrollY.coerceAtLeast(0)
        _uiState.update { state ->
            val current = state.openTabs.firstOrNull { it.relativePath == relativePath } ?: return@update state
            if (current.cursorLine == safeLine &&
                current.cursorColumn == safeCol &&
                current.scrollX == safeX &&
                current.scrollY == safeY
            ) {
                return@update state
            }
            state.copy(
                openTabs = state.openTabs.map { tab ->
                    if (tab.relativePath == relativePath) {
                        tab.copy(
                            cursorLine = safeLine,
                            cursorColumn = safeCol,
                            scrollX = safeX,
                            scrollY = safeY
                        )
                    } else {
                        tab
                    }
                }
            )
        }
    }

    fun toggleAiAutocomplete() {
        cancelAndClearGhostText()
        val state = _uiState.value
        if (!state.isAiProviderConfigured) {
            _uiState.update {
                it.copy(
                    aiAutocompleteEnabled = false,
                    statusMessage = "Configure an AI provider key or custom endpoint in Core/Tools to enable AI suggestions."
                )
            }
            return
        }
        userOverrodeAiAutocomplete = true
        val next = !state.aiAutocompleteEnabled
        _uiState.update {
            it.copy(
                aiAutocompleteEnabled = next,
                statusMessage = if (next) "AI inline suggestions enabled" else "AI inline suggestions paused"
            )
        }
    }

    fun dismissGhostSuggestion() {
        cancelAndClearGhostText()
    }

    fun onGhostSuggestionAccepted() {
        cancelAndClearGhostText()
    }

    private fun cancelAndClearGhostText() {
        aiGhostJob?.cancel()
        aiGhostJob = null
        if (_uiState.value.ghostSuggestion != null || _uiState.value.isFetchingGhostSuggestion) {
            _uiState.update {
                it.copy(
                    ghostSuggestion = null,
                    isFetchingGhostSuggestion = false
                )
            }
        }
    }

    private fun scheduleAiGhostCompletion(expectedProjectId: String, tabPath: String, contentSnapshot: String) {
        val state = _uiState.value
        val client = multiProviderAiClient ?: return
        if (!state.aiAutocompleteEnabled || !state.isAiProviderConfigured) return

        aiGhostJob?.cancel()
        aiGhostJob = viewModelScope.launch(Dispatchers.IO) {
            delay(AI_GHOST_DEBOUNCE_MS)

            val latestState = _uiState.value
            if (latestState.activeProject?.id != expectedProjectId) return@launch
            val activeTab = latestState.activeTab ?: return@launch
            if (!latestState.aiAutocompleteEnabled || !latestState.isAiProviderConfigured) return@launch
            if (activeTab.relativePath != tabPath || activeTab.content != contentSnapshot) return@launch
            if (activeTab.language == EditorLanguage.PLAIN || activeTab.language == EditorLanguage.MARKDOWN) {
                return@launch
            }

            val reqLine = latestState.activeCursorLine
            val reqColumn = latestState.activeCursorColumn
            if (!WeaveCompletionProvider.shouldTriggerAiGhostCompletion(contentSnapshot, reqLine, reqColumn)) {
                return@launch
            }

            val promptPair = WeaveCompletionProvider.buildAiCompletionPrompt(
                relativePath = tabPath,
                language = activeTab.language,
                content = contentSnapshot,
                line1Based = reqLine,
                column1Based = reqColumn
            ) ?: return@launch

            val cursorOffset = WeaveCompletionProvider.lineColumnToOffset(contentSnapshot, reqLine, reqColumn)
                ?: return@launch
            val prefixTail = contentSnapshot.substring((cursorOffset - 240).coerceAtLeast(0), cursorOffset)
            val suffixHead = contentSnapshot.substring(cursorOffset, (cursorOffset + 120).coerceAtMost(contentSnapshot.length))

            val settings = latestState.settings
            val request = GeminiGenerateRequest(
                systemInstruction = GeminiContent(parts = listOf(GeminiPart(text = promptPair.first))),
                contents = listOf(
                    GeminiContent(
                        role = "user",
                        parts = listOf(GeminiPart(text = promptPair.second))
                    )
                ),
                generationConfig = GeminiGenerationConfig(
                    temperature = 0.1,
                    maxOutputTokens = AI_GHOST_MAX_TOKENS
                )
            )

            _uiState.update { current ->
                if (current.activeProject?.id != expectedProjectId) current
                else current.copy(isFetchingGhostSuggestion = true)
            }
            try {
                val rawBuffer = StringBuilder()
                withTimeoutOrNull(AI_GHOST_TIMEOUT_MS) {
                    client.streamGenerateContent(
                        provider = settings.selectedAiProvider,
                        modelId = settings.selectedModelId,
                        requestPayload = request,
                        customBaseUrl = settings.customProviderBaseUrl,
                        enableThinking = false
                    ).collect { event ->
                        when (event) {
                            is GeminiStreamEvent.TextChunk -> {
                                rawBuffer.append(event.text)
                            }
                            else -> Unit
                        }
                    }
                }

                val sanitized = WeaveCompletionProvider.sanitizeAiGhostText(
                    rawResponse = rawBuffer.toString(),
                    prefix = prefixTail,
                    suffix = suffixHead
                ) ?: return@launch

                _uiState.update { current ->
                    val currentTabNow = current.activeTab
                    if (current.activeProject?.id != expectedProjectId ||
                        !current.aiAutocompleteEnabled ||
                        currentTabNow == null ||
                        currentTabNow.relativePath != tabPath ||
                        currentTabNow.content != contentSnapshot ||
                        current.activeCursorLine != reqLine ||
                        current.activeCursorColumn != reqColumn
                    ) {
                        current.copy(isFetchingGhostSuggestion = false)
                    } else {
                        current.copy(
                            isFetchingGhostSuggestion = false,
                            ghostSuggestion = GhostTextSuggestion(
                                tabPath = tabPath,
                                line = reqLine,
                                column = reqColumn,
                                text = sanitized
                            )
                        )
                    }
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                // Inline autocomplete fails silently to keep typing distraction-free.
            } finally {
                _uiState.update { current ->
                    if (current.isFetchingGhostSuggestion) {
                        current.copy(isFetchingGhostSuggestion = false)
                    } else {
                        current
                    }
                }
            }
        }
    }

    fun saveActiveFile() {
        val project = _uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        val tab = _uiState.value.activeTab ?: return
        if (tab.isBufferEvicted) return
        autoSaveJobs.remove(tab.relativePath)?.cancel()
        viewModelScope.launch {
            suspendRunCatching {
                workspaceFileManager.writeFileText(
                    projectPath = project.workspacePath,
                    relativePath = tab.relativePath,
                    content = tab.content
                )
            }.onSuccess {
                _uiState.update { state ->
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
                _uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(statusMessage = error.message ?: "Failed to save ${tab.fileName}")
                }
            }
        }
    }

    fun flushDirtyEditsSilently() {
        val project = _uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        val dirtyTabs = _uiState.value.openTabs.filter { it.isDirty && !it.isBufferEvicted }
        if (dirtyTabs.isEmpty()) return
        dirtyTabs.forEach { tab -> autoSaveJobs.remove(tab.relativePath)?.cancel() }
        viewModelScope.launch {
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
                _uiState.update { state ->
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
        _uiState.update { state ->
            state.copy(
                workspaceSearch = state.workspaceSearch.copy(visible = true),
                commandsVisible = false
            )
        }
        val query = _uiState.value.workspaceSearch.query
        if (query.isNotEmpty()) {
            triggerWorkspaceSearch()
        }
    }

    fun dismissWorkspaceSearch() {
        workspaceSearchJob?.cancel()
        _uiState.update { state ->
            state.copy(workspaceSearch = state.workspaceSearch.copy(visible = false))
        }
    }

    fun onWorkspaceSearchQueryChanged(query: String) {
        _uiState.update { state ->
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
        _uiState.update { state ->
            state.copy(workspaceSearch = state.workspaceSearch.copy(replaceText = replacement))
        }
    }

    fun toggleWorkspaceSearchCase() {
        _uiState.update { state ->
            state.copy(
                workspaceSearch = state.workspaceSearch.copy(
                    caseSensitive = !state.workspaceSearch.caseSensitive
                )
            )
        }
        triggerWorkspaceSearch()
    }

    fun toggleWorkspaceSearchRegex() {
        _uiState.update { state ->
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
        _uiState.update { state ->
            state.copy(
                workspaceSearch = state.workspaceSearch.copy(
                    showReplace = !state.workspaceSearch.showReplace
                )
            )
        }
    }

    private fun triggerWorkspaceSearch(preservedErrorMessage: String? = null) {
        val project = _uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        val searchState = _uiState.value.workspaceSearch
        val query = searchState.query
        workspaceSearchJob?.cancel()
        if (query.isEmpty()) {
            _uiState.update { state ->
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
        workspaceSearchJob = viewModelScope.launch {
            _uiState.update { state ->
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
            _uiState.update { state ->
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
        val project = _uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        val searchState = _uiState.value.workspaceSearch
        val query = searchState.query
        if (query.isEmpty()) return

        viewModelScope.launch {
            if (_uiState.value.hasUnsavedChanges) {
                persistDirtyTabs(expectedProjectId, project.workspacePath, _uiState.value.openTabs)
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
                _uiState.update { state ->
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
            }.getOrDefault(_uiState.value.fileTree)

            _uiState.update { state ->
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
            refreshWorkspaceAnalysis(expectedProjectId, project.workspacePath, nodes, _uiState.value.openTabs)
            triggerWorkspaceSearch(preservedErrorMessage = outcome.errorMessage)
        }
    }

    // --- Find & Replace Bar ---

    fun toggleFindReplace(visible: Boolean? = null) {
        _uiState.update { state ->
            val nextVisible = visible ?: !state.findReplace.visible
            state.copy(
                findReplace = if (nextVisible) {
                    state.findReplace.copy(visible = true)
                } else {
                    state.findReplace.copy(visible = false, query = "")
                }
            )
        }
    }

    fun onFindQueryChanged(query: String) {
        _uiState.update { state ->
            state.copy(findReplace = state.findReplace.copy(query = query))
        }
    }

    fun onReplaceTextChanged(replacement: String) {
        _uiState.update { state ->
            state.copy(findReplace = state.findReplace.copy(replaceText = replacement))
        }
    }

    fun toggleFindCaseSensitive() {
        _uiState.update { state ->
            state.copy(
                findReplace = state.findReplace.copy(
                    caseSensitive = !state.findReplace.caseSensitive
                )
            )
        }
    }

    fun toggleFindShowReplace() {
        _uiState.update { state ->
            state.copy(
                findReplace = state.findReplace.copy(
                    showReplace = !state.findReplace.showReplace
                )
            )
        }
    }

    private fun scheduleAutoSave(expectedProjectId: String, relativePath: String, content: String) {
        val project = _uiState.value.activeProject ?: return
        if (project.id != expectedProjectId) return
        autoSaveJobs.remove(relativePath)?.cancel()
        val job = viewModelScope.launch {
            delay(650L)
            if (_uiState.value.activeProject?.id != expectedProjectId) return@launch
            val thisJob = currentCoroutineContext()[Job]
            suspendRunCatching {
                workspaceFileManager.writeFileText(project.workspacePath, relativePath, content)
            }.onSuccess {
                _uiState.update { state ->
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

    private suspend fun persistDirtyTabs(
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
                _uiState.update { state ->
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

    private fun cancelAllAutoSaves() {
        autoSaveJobs.values.forEach { it.cancel() }
        autoSaveJobs.clear()
    }

    private fun cancelAllWorkspaceJobs() {
        diagnosticsJob?.cancel()
        diagnosticsJob = null
        workspaceAnalysisJob?.cancel()
        workspaceAnalysisJob = null
        gitDiffJob?.cancel()
        gitDiffJob = null
        activeInteractiveSession?.stop()
        activeInteractiveSession = null
        runBuildJob?.cancel()
        runBuildJob = null
        workspaceSearchJob?.cancel()
        workspaceSearchJob = null
        terminalCommandsJob?.cancel()
        terminalCommandsJob = null
        aiGhostJob?.cancel()
        aiGhostJob = null
        cancelAllAutoSaves()
    }

    private fun cancelAutoSavesForPrefix(relativePath: String) {
        autoSaveJobs.remove(relativePath)?.cancel()
        val prefix = "$relativePath/"
        val matchingKeys = autoSaveJobs.keys.filter { it.startsWith(prefix) }
        matchingKeys.forEach { key ->
            autoSaveJobs.remove(key)?.cancel()
        }
    }

    override fun onCleared() {
        val snapshot = _uiState.value
        val project = snapshot.activeProject
        val dirtyTabs = snapshot.openTabs.filter { it.hasUnsavedChanges && !it.isBufferEvicted }
        cancelAllWorkspaceJobs()
        if (project != null && snapshot.settings.autoSave && dirtyTabs.isNotEmpty()) {
            persistenceScope.launch {
                dirtyTabs.forEach { tab ->
                    suspendRunCatching {
                        workspaceFileManager.writeFileText(
                            projectPath = project.workspacePath,
                            relativePath = tab.relativePath,
                            content = tab.content
                        )
                    }
                }
            }.invokeOnCompletion {
                persistenceScope.cancel()
            }
        } else {
            persistenceScope.cancel()
        }
        super.onCleared()
    }

    private fun scheduleLiveAnalysis(expectedProjectId: String, relativePath: String, content: String) {
        diagnosticsJob?.cancel()
        diagnosticsJob = viewModelScope.launch {
            delay(200L)
            val (fileDiagnostics, fileSymbols) = withContext(Dispatchers.Default) {
                CodeDiagnosticsEngine.analyze(relativePath, content) to
                    CodeDiagnosticsEngine.extractSymbols(relativePath, content)
            }
            _uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                val otherDiagnostics = state.diagnostics.filterNot { it.filePath == relativePath }
                val otherSymbols = state.symbols.filterNot { it.filePath == relativePath }
                state.copy(
                    diagnostics = otherDiagnostics + fileDiagnostics,
                    symbols = otherSymbols + fileSymbols
                )
            }
        }
    }

    private fun refreshWorkspaceAnalysis(
        expectedProjectId: String,
        projectPath: String,
        nodes: List<WorkspaceFileNode>,
        openTabs: List<OpenEditorTab>
    ): Job {
        workspaceAnalysisJob?.cancel()
        val job = viewModelScope.launch {
            val openMap = openTabs.filterNot { it.isBufferEvicted }.associateBy { it.relativePath }
            val (allDiagnostics, allSymbols) = withContext(Dispatchers.Default) {
                val diagList = mutableListOf<CodeDiagnostic>()
                val symbolList = mutableListOf<CodeSymbol>()
                nodes.filterNot { it.isDirectory }.forEach { node ->
                    val content = openMap[node.relativePath]?.content
                        ?: when (val res = workspaceFileManager.readEditorFileSafe(projectPath, node.relativePath)) {
                            is EditorFileLoadResult.Success -> res.text
                            else -> null
                        }
                        ?: return@forEach
                    diagList += CodeDiagnosticsEngine.analyze(node.relativePath, content)
                    symbolList += CodeDiagnosticsEngine.extractSymbols(node.relativePath, content)
                }
                diagList to symbolList
            }
            _uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId ||
                    state.activeProject.workspacePath != projectPath
                ) {
                    state
                } else {
                    state.copy(
                        diagnostics = allDiagnostics,
                        symbols = allSymbols
                    )
                }
            }
        }
        workspaceAnalysisJob = job
        return job
    }

    // --- Files Explorer ---

    fun setSurfaceMode(mode: WeaveSurfaceMode) {
        _uiState.update {
            it.copy(
                surfaceMode = mode,
                isFilesSearchActive = false,
                filesSearchQuery = ""
            )
        }
    }

    fun toggleFilesSearch(active: Boolean) {
        _uiState.update {
            it.copy(
                isFilesSearchActive = active,
                filesSearchQuery = if (active) it.filesSearchQuery else ""
            )
        }
    }

    fun onFilesSearchQueryChanged(query: String) {
        _uiState.update { it.copy(filesSearchQuery = query) }
    }

    fun toggleFolderCollapsed(relativePath: String) {
        _uiState.update { state ->
            val updated = if (relativePath in state.collapsedFolders) {
                state.collapsedFolders - relativePath
            } else {
                state.collapsedFolders + relativePath
            }
            state.copy(collapsedFolders = updated)
        }
    }

    fun openNewFileDialog() {
        _uiState.update { it.copy(filesDialog = FilesDialogState.NewFile()) }
    }

    fun openNewFolderDialog() {
        _uiState.update { it.copy(filesDialog = FilesDialogState.NewFolder()) }
    }

    fun openRenameDialog(relativePath: String) {
        val currentName = relativePath.substringAfterLast('/')
        _uiState.update {
            it.copy(filesDialog = FilesDialogState.RenameEntry(relativePath, currentName))
        }
    }

    fun openDeleteEntryDialog(relativePath: String) {
        val name = relativePath.substringAfterLast('/')
        _uiState.update {
            it.copy(filesDialog = FilesDialogState.ConfirmDelete(relativePath, name))
        }
    }

    fun updateFilesDialogInput(input: String) {
        _uiState.update { state ->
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
        _uiState.update { it.copy(filesDialog = FilesDialogState.None) }
    }

    fun createFileFromStarterTemplate(starter: PracticalStarterTemplate) {
        val project = _uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        viewModelScope.launch {
            suspendRunCatching {
                val created = workspaceFileManager.createFilesFromStarterTemplate(
                    projectPath = project.workspacePath,
                    starter = starter,
                    projectTitle = project.name
                )
                val refreshedTree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                created to refreshedTree
            }.onSuccess { (created, tree) ->
                _uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        fileTree = tree,
                        filesDialog = FilesDialogState.None,
                        statusMessage = "Created ${created.name} (${starter.label})"
                    )
                }
                if (_uiState.value.activeProject?.id == expectedProjectId) {
                    openFile(created.relativePath)
                }
            }.onFailure { error ->
                _uiState.update { state ->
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
        val project = _uiState.value.activeProject ?: return
        val expectedProjectId = project.id
        when (val dialog = _uiState.value.filesDialog) {
            is FilesDialogState.NewFile -> {
                val input = dialog.input.trim()
                if (input.isEmpty()) {
                    _uiState.update {
                        it.copy(filesDialog = dialog.copy(error = "Enter a file name (e.g. Notes.kt)."))
                    }
                    return
                }
                viewModelScope.launch {
                    suspendRunCatching {
                        val created = workspaceFileManager.createWorkspaceFile(project.workspacePath, input)
                        val refreshedTree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        created to refreshedTree
                    }.onSuccess { (created, tree) ->
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                fileTree = tree,
                                filesDialog = FilesDialogState.None,
                                statusMessage = "Created ${created.name}"
                            )
                        }
                        if (_uiState.value.activeProject?.id == expectedProjectId) {
                            openFile(created.relativePath)
                        }
                    }.onFailure { error ->
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(filesDialog = dialog.copy(error = error.message ?: "Unable to create file."))
                        }
                    }
                }
            }

            is FilesDialogState.NewFolder -> {
                val input = dialog.input.trim()
                if (input.isEmpty()) {
                    _uiState.update {
                        it.copy(filesDialog = dialog.copy(error = "Enter a folder name (e.g. components)."))
                    }
                    return
                }
                viewModelScope.launch {
                    suspendRunCatching {
                        val created = workspaceFileManager.createWorkspaceFolder(project.workspacePath, input)
                        val refreshedTree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        created to refreshedTree
                    }.onSuccess { (created, tree) ->
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                fileTree = tree,
                                filesDialog = FilesDialogState.None,
                                statusMessage = "Created folder ${created.name}"
                            )
                        }
                    }.onFailure { error ->
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(filesDialog = dialog.copy(error = error.message ?: "Unable to create folder."))
                        }
                    }
                }
            }

            is FilesDialogState.RenameEntry -> {
                val newName = dialog.input.trim()
                if (newName.isEmpty()) {
                    _uiState.update {
                        it.copy(filesDialog = dialog.copy(error = "Enter a new name."))
                    }
                    return
                }
                cancelAutoSavesForPrefix(dialog.relativePath)
                viewModelScope.launch {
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
                        _uiState.update { state ->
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
                        if (_uiState.value.activeProject?.id == expectedProjectId) {
                            refreshActiveFileGitDiff()
                            refreshWorkspaceAnalysis(expectedProjectId, project.workspacePath, tree, _uiState.value.openTabs)
                        }
                    }.onFailure { error ->
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(filesDialog = dialog.copy(error = error.message ?: "Rename failed."))
                        }
                    }
                }
            }

            is FilesDialogState.ConfirmDelete -> {
                cancelAutoSavesForPrefix(dialog.relativePath)
                viewModelScope.launch {
                    suspendRunCatching {
                        workspaceFileManager.deleteWorkspaceEntry(project.workspacePath, dialog.relativePath)
                        workspaceFileManager.listWorkspaceTree(project.workspacePath)
                    }.onSuccess { tree ->
                        _uiState.update { state ->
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
                        if (_uiState.value.activeProject?.id == expectedProjectId) {
                            refreshActiveFileGitDiff()
                            refreshWorkspaceAnalysis(expectedProjectId, project.workspacePath, tree, _uiState.value.openTabs)
                        }
                    }.onFailure { error ->
                        _uiState.update { state ->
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

    // --- Terminal & Logs Sheet ---

    fun openTerminal(tab: WeaveTerminalTab = WeaveTerminalTab.LOCAL_SHELL) {
        _uiState.update {
            it.copy(
                terminalVisible = true,
                terminalTab = tab
            )
        }
    }

    fun dismissTerminal() {
        _uiState.update { it.copy(terminalVisible = false) }
    }

    fun selectTerminalTab(tab: WeaveTerminalTab) {
        _uiState.update { it.copy(terminalTab = tab) }
    }

    fun onShellInputChanged(input: String) {
        _uiState.update { it.copy(shellInput = input) }
    }

    fun submitShellCommand() {
        val raw = _uiState.value.shellInput.trim()
        if (raw.isEmpty()) return
        val project = _uiState.value.activeProject ?: return
        val expectedProjectId = project.id

        _uiState.update { state ->
            state.copy(
                shellInput = "",
                shellHistory = state.shellHistory + TerminalLine(text = "$ $raw", isCommand = true)
            )
        }

        val parts = raw.split(Regex("\\s+"))
        val cmd = parts.first().lowercase()
        val arg = raw.substringAfter(' ', "").trim()

        viewModelScope.launch {
            suspendRunCatching {
                terminalCommandDao.insert(
                    TerminalCommandEntity(
                        id = "cmd_${UUID.randomUUID()}",
                        projectId = project.id,
                        command = raw,
                        isPreset = false,
                        executedAt = System.currentTimeMillis()
                    )
                )
                terminalCommandDao.pruneOldNonPinned(project.id)
            }
            val outputLines: List<TerminalLine> = when (cmd) {
                "clear" -> {
                    _uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) state
                        else state.copy(shellHistory = emptyList())
                    }
                    return@launch
                }

                "help" -> listOf(
                    TerminalLine("Available workspace & cloud commands:"),
                    TerminalLine("  cloud         Open GitHub Codespaces Cloud Shell"),
                    TerminalLine("  ls            List workspace files"),
                    TerminalLine("  pwd           Print active workspace directory"),
                    TerminalLine("  cat <file>    Display file contents"),
                    TerminalLine("  touch <file>  Create a new file"),
                    TerminalLine("  mkdir <dir>   Create a new folder"),
                    TerminalLine("  wc <file>     Count lines, words, and chars"),
                    TerminalLine("  find <text>   Search file names"),
                    TerminalLine("  check         Run static workspace diagnostics"),
                    TerminalLine("  clang / python3  Run via active runtime or Termux bridge"),
                    TerminalLine("  termux <cmd>  Forward command to Termux RUN_COMMAND bridge"),
                    TerminalLine("  clear         Clear terminal output")
                )

                "cloud", "codespace", "codespaces" -> {
                    _uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) state
                        else state.copy(pendingOpenCloudShell = true)
                    }
                    listOf(
                        TerminalLine(
                            text = "Opening GitHub Codespaces Cloud Shell…",
                            isSuccess = true
                        )
                    )
                }

                "pwd" -> listOf(TerminalLine(project.workspacePath))

                "ls" -> {
                    val tree = suspendRunCatching {
                        workspaceFileManager.listWorkspaceTree(project.workspacePath)
                    }.getOrDefault(emptyList())
                    if (tree.isEmpty()) {
                        listOf(TerminalLine("(empty workspace)"))
                    } else {
                        tree.map { node ->
                            val suffix = if (node.isDirectory) "/" else "  (${node.sizeBytes} B)"
                            TerminalLine("${"  ".repeat(node.depth)}${node.name}$suffix")
                        }
                    }
                }

                "cat" -> {
                    if (arg.isEmpty()) {
                        listOf(TerminalLine("Usage: cat <relative-file-path>", isError = true))
                    } else {
                        suspendRunCatching {
                            workspaceFileManager.readFileText(project.workspacePath, arg)
                        }.fold(
                            onSuccess = { text -> text.lines().take(60).map { TerminalLine(it) } },
                            onFailure = { err -> listOf(TerminalLine("cat: ${err.message}", isError = true)) }
                        )
                    }
                }

                "touch" -> {
                    if (arg.isEmpty()) {
                        listOf(TerminalLine("Usage: touch <relative-file-path>", isError = true))
                    } else {
                        suspendRunCatching {
                            val created = workspaceFileManager.createWorkspaceFile(project.workspacePath, arg)
                            val tree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) state
                                else state.copy(fileTree = tree)
                            }
                            created
                        }.fold(
                            onSuccess = { created ->
                                listOf(TerminalLine("Created ${created.relativePath}", isSuccess = true))
                            },
                            onFailure = { err ->
                                listOf(TerminalLine("touch: ${err.message}", isError = true))
                            }
                        )
                    }
                }

                "mkdir" -> {
                    if (arg.isEmpty()) {
                        listOf(TerminalLine("Usage: mkdir <folder-path>", isError = true))
                    } else {
                        suspendRunCatching {
                            val created = workspaceFileManager.createWorkspaceFolder(project.workspacePath, arg)
                            val tree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) state
                                else state.copy(fileTree = tree)
                            }
                            created
                        }.fold(
                            onSuccess = { created ->
                                listOf(TerminalLine("Created directory ${created.relativePath}/", isSuccess = true))
                            },
                            onFailure = { err ->
                                listOf(TerminalLine("mkdir: ${err.message}", isError = true))
                            }
                        )
                    }
                }

                "wc" -> {
                    if (arg.isEmpty()) {
                        listOf(TerminalLine("Usage: wc <relative-file-path>", isError = true))
                    } else {
                        suspendRunCatching {
                            val text = workspaceFileManager.readFileText(project.workspacePath, arg)
                            val lineCount = text.lines().size
                            val wordCount = text.split(Regex("\\s+")).count { it.isNotEmpty() }
                            val charCount = text.length
                            "$lineCount lines  $wordCount words  $charCount chars  $arg"
                        }.fold(
                            onSuccess = { summary -> listOf(TerminalLine(summary)) },
                            onFailure = { err -> listOf(TerminalLine("wc: ${err.message}", isError = true)) }
                        )
                    }
                }

                "find" -> {
                    val matches = _uiState.value.fileTree.filter {
                        arg.isEmpty() || it.relativePath.contains(arg, ignoreCase = true)
                    }
                    if (matches.isEmpty()) {
                        listOf(TerminalLine("No files matching '$arg'"))
                    } else {
                        matches.map { node ->
                            TerminalLine(
                                text = node.relativePath,
                                jumpFilePath = if (!node.isDirectory) node.relativePath else null,
                                jumpLine = if (!node.isDirectory) 1 else null
                            )
                        }
                    }
                }

                "check" -> {
                    val tree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                    refreshWorkspaceAnalysis(expectedProjectId, project.workspacePath, tree, _uiState.value.openTabs).join()
                    val issues = _uiState.value.diagnostics
                    if (issues.isEmpty()) {
                        listOf(TerminalLine("Static check passed: 0 issues across ${tree.count { !it.isDirectory }} files.", isSuccess = true))
                    } else {
                        listOf(TerminalLine("Found ${issues.size} issue(s):", isError = true)) +
                            issues.map { d ->
                                TerminalLine(
                                    text = "${d.filePath}:${d.line}:${d.column} — ${d.message}",
                                    isError = true,
                                    jumpFilePath = d.filePath,
                                    jumpLine = d.line,
                                    jumpColumn = d.column
                                )
                            }
                    }
                }

                "termux" -> {
                    if (arg.isEmpty()) {
                        listOf(TerminalLine("Usage: termux <shell-command>", isError = true))
                    } else {
                        formatTermuxOutputLines(
                            executionRuntimeManager.executeViaTermux(
                                arg.replace("/tmp/", "\$TMPDIR/"),
                                project.workspacePath
                            )
                        )
                    }
                }

                "clang", "gcc", "g++", "cc", "python3", "python", "java", "node" -> {
                    executeTerminalToolchainCommand(raw = raw, cmd = cmd, parts = parts, project = project)
                }

                else -> listOf(
                    TerminalLine("Unknown command '$cmd'. Type 'help', 'cloud' for Codespaces, or 'termux <cmd>'.", isError = true)
                )
            }

            _uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(shellHistory = (state.shellHistory + outputLines).takeLast(160))
            }
        }
    }

    private fun formatTermuxOutputLines(exec: TermuxExecutionResult): List<TerminalLine> = when (exec) {
        is TermuxExecutionResult.Completed -> buildList {
            if (exec.stdout.isNotBlank()) {
                exec.stdout.lines().take(60).forEach { add(TerminalLine(it)) }
            }
            if (exec.stderr.isNotBlank()) {
                exec.stderr.lines().take(30).forEach { add(TerminalLine(it, isError = true)) }
            }
            add(
                TerminalLine(
                    text = "Process exited with code ${exec.exitCode}.",
                    isSuccess = exec.exitCode == 0,
                    isError = exec.exitCode != 0
                )
            )
        }
        is TermuxExecutionResult.NotInstalled -> listOf(TerminalLine(exec.message, isError = true))
        is TermuxExecutionResult.PermissionMissing -> listOf(TerminalLine(exec.message, isError = true))
        is TermuxExecutionResult.Failure -> listOf(TerminalLine(exec.message, isError = true))
    }

    private suspend fun executeTerminalToolchainCommand(
        raw: String,
        cmd: String,
        parts: List<String>,
        project: WorkspaceProject
    ): List<TerminalLine> {
        val termuxNormalizedCmd = raw.replace("/tmp/", "\$TMPDIR/")
        if (executionRuntimeManager.isTermuxInstalled() &&
            executionRuntimeManager.hasTermuxRunCommandPermission()
        ) {
            return formatTermuxOutputLines(
                executionRuntimeManager.executeViaTermux(termuxNormalizedCmd, project.workspacePath)
            )
        }

        val (languageKey, extensions, runtime, defaultFileName) = when (cmd) {
            "clang", "gcc", "cc" -> TerminalToolchainSpec(
                languageKey = "c",
                extensions = listOf(".c"),
                runtime = ExecutionRuntime.C_RUNNER,
                defaultFileName = "main.c"
            )
            "g++" -> TerminalToolchainSpec(
                languageKey = "cpp",
                extensions = listOf(".cpp", ".cc", ".cxx"),
                runtime = ExecutionRuntime.CPP_RUNNER,
                defaultFileName = "main.cpp"
            )
            "java" -> TerminalToolchainSpec(
                languageKey = "java",
                extensions = listOf(".java"),
                runtime = ExecutionRuntime.JAVA_RUNNER,
                defaultFileName = "Main.java"
            )
            "node" -> TerminalToolchainSpec(
                languageKey = "javascript",
                extensions = listOf(".js", ".mjs"),
                runtime = ExecutionRuntime.JS_RUNNER,
                defaultFileName = "index.js"
            )
            else -> TerminalToolchainSpec(
                languageKey = "python",
                extensions = listOf(".py"),
                runtime = ExecutionRuntime.PYTHON_RUNNER,
                defaultFileName = "main.py"
            )
        }
        val customRunnerUrl = _uiState.value.settings.customRunnerUrl.trim()
            .ifEmpty { executionRuntimeManager.getConfiguredCustomRunnerUrl() }
        if (customRunnerUrl.isNotBlank() || executionRuntimeManager.isBuiltInOfflineAvailable(languageKey)) {
            fun String.matchesExt(): Boolean = extensions.any { ext -> endsWith(ext, ignoreCase = true) }
            val requestedFile = parts.drop(1)
                .map { it.trim('"', '\'') }
                .firstOrNull { !it.startsWith("-") && it.matchesExt() }
                ?: _uiState.value.activeTab?.relativePath?.takeIf { it.matchesExt() }
                ?: defaultFileName

            val tabsSnapshot = _uiState.value.openTabs.filterNot { it.isBufferEvicted }
            val fileContent = tabsSnapshot.firstOrNull { it.relativePath == requestedFile }?.content
                ?: withContext(Dispatchers.IO) {
                    suspendRunCatching {
                        workspaceFileManager.readFileText(project.workspacePath, requestedFile)
                    }.getOrNull()
                }
                ?: return listOf(TerminalLine("Could not read $requestedFile from workspace.", isError = true))

            val activeEntryPath = ExecutionRuntimeManager.normalizeRunnerRelativePath(requestedFile) ?: requestedFile
            val openTabBuffers = tabsSnapshot.associate { it.relativePath to it.content }
            val workspaceFiles = withContext(Dispatchers.IO) {
                ExecutionRuntimeManager.collectCustomRunnerWorkspaceFiles(
                    workspaceDir = File(project.workspacePath),
                    runtime = runtime,
                    activeEntryPath = activeEntryPath,
                    activeEntryContent = fileContent,
                    openTabBuffers = openTabBuffers
                )
            }

            return when (
                val exec = executionRuntimeManager.executeViaCustomRunner(
                    language = languageKey,
                    code = fileContent,
                    stdin = _uiState.value.runBuild.stdinInput,
                    files = workspaceFiles,
                    entry = activeEntryPath,
                    customRunnerUrlOverride = customRunnerUrl,
                    workspaceDir = File(project.workspacePath),
                    isSingleFile = workspaceFiles.size <= 1
                )
            ) {
                is CustomRunnerResult.Completed -> buildList {
                    if (exec.stdout.isNotBlank()) {
                        exec.stdout.trimEnd('\r', '\n').lines().take(60).forEach { add(TerminalLine(it)) }
                    }
                    if (exec.stderr.isNotBlank()) {
                        exec.stderr.trimEnd('\r', '\n').lines().take(30).forEach { add(TerminalLine(it, isError = true)) }
                    }
                    val label = if (executionRuntimeManager.isBuiltInOfflineAvailable(languageKey) &&
                        (!executionRuntimeManager.isDeviceOnline() ||
                            ((_uiState.value.settings.preferOfflineRunner ||
                                !executionRuntimeManager.isUserSignedInForCloudRunner()) && workspaceFiles.size <= 1))
                    ) {
                        ExecutionRuntimeManager.RUNNER_LABEL_BUILTIN_OFFLINE
                    } else {
                        ExecutionRuntimeManager.RUNNER_LABEL_CLOUD_CODE_RUNNER
                    }
                    add(
                        TerminalLine(
                            text = "Process exited with code ${exec.exitCode} ($label).",
                            isSuccess = exec.exitCode == 0,
                            isError = exec.exitCode != 0
                        )
                    )
                }
                is CustomRunnerResult.Failure -> listOf(TerminalLine(exec.message, isError = true))
            }
        }

        return formatTermuxOutputLines(
            executionRuntimeManager.executeViaTermux(termuxNormalizedCmd, project.workspacePath)
        )
    }

    fun runTerminalQuickCommand(command: String) {
        _uiState.update { it.copy(shellInput = command) }
        submitShellCommand()
    }

    fun saveCurrentInputAsPreset() {
        val raw = _uiState.value.shellInput.trim()
        val project = _uiState.value.activeProject ?: return
        if (raw.isEmpty()) return
        viewModelScope.launch {
            suspendRunCatching {
                terminalCommandDao.insert(
                    TerminalCommandEntity(
                        id = "preset_${project.id}_${raw.hashCode()}",
                        projectId = project.id,
                        command = raw,
                        isPreset = true,
                        executedAt = System.currentTimeMillis()
                    )
                )
            }
            _uiState.update { it.copy(statusMessage = "Saved preset '$raw'") }
        }
    }

    // --- Run & Build Sheet ---

    fun setTerminalFontSize(sizeSp: Int) {
        val clamped = sizeSp.coerceIn(12, 24)
        viewModelScope.launch {
            settingsRepository.setTerminalFontSize(clamped)
        }
    }

    fun startRunAndBuild(scope: RunExecutionScope = RunExecutionScope.WHOLE_PROJECT) {
        val snapshot = _uiState.value
        val project = snapshot.activeProject ?: return
        if (scope == RunExecutionScope.THIS_FILE && snapshot.activeTab == null) {
            val fallbackRuntime = executionRuntimeManager.resolveRuntimeFromTemplate(project.template.name)
            _uiState.update { state ->
                state.copy(
                    runBuild = RunBuildState(
                        visible = true,
                        activeTab = RunBuildTab.CONSOLE_OUTPUT,
                        status = RunBuildStatus.FAILED,
                        executionScope = scope,
                        resolvedRuntime = fallbackRuntime,
                        runtimeNotice = "Open a file in the editor first to run just that file.",
                        logs = listOf(
                            TerminalLine(
                                text = "No active file open in ${project.name}. Open a file or choose 'Run whole project'.",
                                isError = true
                            )
                        ),
                        stdinInput = state.runBuild.stdinInput
                    )
                )
            }
            return
        }
        val dirtyTabsToConfirm = when (scope) {
            RunExecutionScope.THIS_FILE -> listOfNotNull(snapshot.activeTab?.takeIf { it.hasUnsavedChanges })
            RunExecutionScope.WHOLE_PROJECT -> snapshot.openTabs.filter { it.hasUnsavedChanges }
        }
        if (dirtyTabsToConfirm.isNotEmpty() && !snapshot.settings.autoSave) {
            val unsavedNames = dirtyTabsToConfirm.map { it.fileName }
            _uiState.update {
                it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.RunBuild(unsavedNames, scope = scope))
            }
            return
        }
        executeRunAndBuild(saveDirtyTabsFirst = snapshot.settings.autoSave, scope = scope)
    }

    private fun executeRunAndBuild(
        saveDirtyTabsFirst: Boolean,
        scope: RunExecutionScope = RunExecutionScope.WHOLE_PROJECT
    ) {
        val snapshot = _uiState.value
        val project = snapshot.activeProject ?: return
        val expectedProjectId = project.id
        val activeFilePath = snapshot.activeTab?.relativePath
        activeInteractiveSession?.stop()
        activeInteractiveSession = null
        runBuildJob?.cancel()

        runBuildJob = viewModelScope.launch {
            if (saveDirtyTabsFirst && _uiState.value.hasUnsavedChanges) {
                val tabsToSave = when (scope) {
                    RunExecutionScope.THIS_FILE -> _uiState.value.openTabs.filter {
                        it.relativePath == activeFilePath && it.hasUnsavedChanges
                    }
                    RunExecutionScope.WHOLE_PROJECT -> _uiState.value.openTabs
                }
                val savedAll = if (tabsToSave.isEmpty()) {
                    true
                } else {
                    persistDirtyTabs(expectedProjectId, project.workspacePath, tabsToSave)
                }
                if (!savedAll) {
                    _uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(statusMessage = "Failed to save one or more files before running.")
                    }
                    return@launch
                }
            }

            val workspaceDir = File(project.workspacePath)
            val resolvedRuntime = withContext(Dispatchers.IO) {
                executionRuntimeManager.resolveRuntime(
                    activeFilePath = if (scope == RunExecutionScope.THIS_FILE) activeFilePath else null,
                    workspaceDir = workspaceDir,
                    projectTemplate = project.template.name
                )
            }

            val startTargetLabel = if (scope == RunExecutionScope.THIS_FILE) {
                activeFilePath ?: project.name
            } else {
                project.name
            }
            val scopeSlug = if (scope == RunExecutionScope.THIS_FILE) "this-file" else "whole-project"
            _uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(
                    runBuild = RunBuildState(
                        visible = true,
                        activeTab = RunBuildTab.CONSOLE_OUTPUT,
                        status = RunBuildStatus.RUNNING,
                        executionScope = scope,
                        resolvedRuntime = resolvedRuntime,
                        targetFilePath = if (scope == RunExecutionScope.THIS_FILE) activeFilePath else null,
                        elapsedSeconds = 0,
                        progressFraction = 0.25f,
                        logs = listOf(
                            TerminalLine(
                                text = "$ codevean run --scope $scopeSlug --target $startTargetLabel (${resolvedRuntime.runnerLabel})",
                                isCommand = true
                            ),
                            TerminalLine(
                                text = if (scope == RunExecutionScope.THIS_FILE) {
                                    "> Preparing active file ${activeFilePath.orEmpty()}..."
                                } else {
                                    "> Scanning workspace directory on disk..."
                                }
                            )
                        ),
                        stdinInput = state.runBuild.stdinInput
                    )
                )
            }

            val startMs = System.currentTimeMillis()
            val tree = suspendRunCatching {
                workspaceFileManager.listWorkspaceTree(project.workspacePath)
            }.getOrDefault(emptyList())
            val files = tree.filterNot { it.isDirectory }
            val filesToAnalyze = if (scope == RunExecutionScope.THIS_FILE && activeFilePath != null) {
                files.filter { it.relativePath == activeFilePath }.ifEmpty { files }
            } else {
                files
            }

            _uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(
                    fileTree = tree,
                    runBuild = state.runBuild.copy(
                        progressFraction = 0.6f,
                        elapsedSeconds = ((System.currentTimeMillis() - startMs) / 1000L).toInt(),
                        logs = state.runBuild.logs + TerminalLine(
                            if (scope == RunExecutionScope.THIS_FILE) {
                                "> Running static check on ${filesToAnalyze.firstOrNull()?.relativePath ?: startTargetLabel}..."
                            } else {
                                "> Found ${files.size} workspace file(s); running static analyzer..."
                            }
                        )
                    )
                )
            }

            // Prefer live non-evicted open tab buffers only when saving/running current buffers;
            // when running saved copy ("Run Saved Copy"), always read from disk.
            val openTabsByPath = if (saveDirtyTabsFirst) {
                _uiState.value.openTabs
                    .filterNot { it.isBufferEvicted }
                    .associateBy { it.relativePath }
            } else {
                emptyMap()
            }
            val isDocumentPreviewRuntime =
                resolvedRuntime == ExecutionRuntime.TEXT_PREVIEW ||
                    resolvedRuntime == ExecutionRuntime.MARKDOWN_PREVIEW
            val (diagnostics, symbols) = withContext(Dispatchers.Default) {
                val diagList = mutableListOf<CodeDiagnostic>()
                val symList = mutableListOf<CodeSymbol>()
                if (!isDocumentPreviewRuntime) {
                    filesToAnalyze.forEach { node ->
                        val content = openTabsByPath[node.relativePath]?.content
                            ?: when (
                                val res = workspaceFileManager.readEditorFileSafe(project.workspacePath, node.relativePath)
                            ) {
                                is EditorFileLoadResult.Success -> res.text
                                else -> null
                            } ?: return@forEach
                        diagList += CodeDiagnosticsEngine.analyze(node.relativePath, content)
                        symList += CodeDiagnosticsEngine.extractSymbols(node.relativePath, content)
                    }
                }
                diagList to symList
            }

            val staticLogs = if (isDocumentPreviewRuntime) {
                listOf(
                    TerminalLine(
                        text = "✓ Loaded document for offline preview.",
                        isSuccess = true
                    )
                )
            } else if (diagnostics.isNotEmpty()) {
                buildList {
                    add(
                        TerminalLine(
                            text = "⚠ Static analyzer noticed ${diagnostics.size} potential issue(s) (continuing run):",
                            isError = false
                        )
                    )
                    diagnostics.take(20).forEach { d ->
                        add(
                            TerminalLine(
                                text = "  ${d.filePath}:${d.line}:${d.column}  ${d.message}",
                                isError = false,
                                jumpFilePath = d.filePath,
                                jumpLine = d.line,
                                jumpColumn = d.column
                            )
                        )
                    }
                }
            } else {
                listOf(
                    TerminalLine(
                        text = "✓ Static syntax check passed (${filesToAnalyze.size} ${if (filesToAnalyze.size == 1) "file" else "files"}, 0 errors).",
                        isSuccess = true
                    )
                )
            }

            _uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                val mergedDiagnostics = if (scope == RunExecutionScope.THIS_FILE && activeFilePath != null) {
                    state.diagnostics.filterNot { it.filePath == activeFilePath } + diagnostics
                } else {
                    diagnostics
                }
                val mergedSymbols = if (scope == RunExecutionScope.THIS_FILE && activeFilePath != null) {
                    state.symbols.filterNot { it.filePath == activeFilePath } + symbols
                } else {
                    symbols
                }
                state.copy(
                    diagnostics = mergedDiagnostics,
                    symbols = mergedSymbols,
                    runBuild = state.runBuild.copy(
                        progressFraction = 0.72f,
                        filesCheckedCount = filesToAnalyze.size,
                        logs = state.runBuild.logs + staticLogs
                    )
                )
            }

            when (resolvedRuntime) {
                ExecutionRuntime.WEB_PREVIEW -> {
                    val webHandle = executionRuntimeManager.resolveWebPreview(
                        project = project,
                        activeFilePath = if (scope == RunExecutionScope.THIS_FILE) activeFilePath else null
                    )
                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                    val previewLogs = if (webHandle != null) {
                        buildList {
                            add(
                                TerminalLine(
                                    text = if (!webHandle.serverUrl.isNullOrBlank()) {
                                        "✓ Local HTTP server ready: ${webHandle.serverUrl}"
                                    } else {
                                        "✓ Live Web preview ready (${webHandle.entryPath}) — open the Live Preview tab."
                                    },
                                    isSuccess = true
                                )
                            )
                            if (!webHandle.serverUrl.isNullOrBlank()) {
                                add(
                                    TerminalLine(
                                        text = "> Tap 'Open in Browser' in Live Preview to open ${webHandle.entryPath} in Chrome/system browser."
                                    )
                                )
                            }
                        }
                    } else {
                        listOf(TerminalLine(text = "No HTML entry file found in workspace.", isError = true))
                    }
                    _uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            runBuild = state.runBuild.copy(
                                status = if (webHandle != null) RunBuildStatus.PASSED else RunBuildStatus.FAILED,
                                targetFilePath = webHandle?.entryPath ?: activeFilePath,
                                elapsedSeconds = elapsedSec,
                                progressFraction = 1f,
                                webPreviewHtml = webHandle?.htmlContent,
                                webPreviewBaseUrl = webHandle?.baseUrl,
                                webPreviewUrl = webHandle?.serverUrl,
                                logs = state.runBuild.logs + previewLogs,
                                activeTab = if (webHandle != null) RunBuildTab.LIVE_PREVIEW else RunBuildTab.CONSOLE_OUTPUT
                            )
                        )
                    }
                }

                ExecutionRuntime.TEXT_PREVIEW,
                ExecutionRuntime.MARKDOWN_PREVIEW -> {
                    val isMarkdown = resolvedRuntime == ExecutionRuntime.MARKDOWN_PREVIEW
                    val matchingExtensions = if (isMarkdown) listOf(".md", ".markdown") else listOf(".txt")
                    val candidatePath = when {
                        scope == RunExecutionScope.THIS_FILE && activeFilePath != null -> activeFilePath
                        activeFilePath != null && matchingExtensions.any { activeFilePath.endsWith(it, ignoreCase = true) } ->
                            activeFilePath
                        else -> files.firstOrNull { node ->
                            matchingExtensions.any { ext -> node.relativePath.endsWith(ext, ignoreCase = true) }
                        }?.relativePath ?: activeFilePath
                    }
                    val loadedDoc = candidatePath?.let { docPath ->
                        val fromTab = openTabsByPath[docPath]?.content
                        if (fromTab != null) {
                            docPath to fromTab
                        } else {
                            withContext(Dispatchers.IO) {
                                when (val res = workspaceFileManager.readEditorFileSafe(project.workspacePath, docPath)) {
                                    is EditorFileLoadResult.Success -> docPath to res.text
                                    else -> null
                                }
                            }
                        }
                    }
                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                    if (loadedDoc != null) {
                        val (docPath, docContent) = loadedDoc
                        val lineCount = if (docContent.isEmpty()) 0 else docContent.replace("\r\n", "\n").split('\n').size
                        val wordCount = docContent.trim().takeIf { it.isNotEmpty() }?.split(Regex("\\s+"))?.size ?: 0
                        val charCount = docContent.length
                        val previewSummary = if (isMarkdown) {
                            "✓ Markdown preview ready ($docPath) — $lineCount lines · $wordCount words · $charCount chars."
                        } else {
                            "✓ Text preview ready ($docPath) — $lineCount lines · $wordCount words · $charCount chars."
                        }
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                runBuild = state.runBuild.copy(
                                    status = RunBuildStatus.PASSED,
                                    targetFilePath = docPath,
                                    elapsedSeconds = elapsedSec,
                                    progressFraction = 1f,
                                    isBuiltInOfflineRuntime = true,
                                    runnerEngineLabel = ExecutionRuntimeManager.RUNNER_LABEL_BUILTIN_OFFLINE,
                                    runtimeNotice = null,
                                    previewDocumentPath = docPath,
                                    previewDocumentContent = docContent,
                                    logs = state.runBuild.logs + TerminalLine(text = previewSummary, isSuccess = true),
                                    activeTab = RunBuildTab.LIVE_PREVIEW
                                )
                            )
                        }
                    } else {
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                runBuild = state.runBuild.copy(
                                    status = RunBuildStatus.FAILED,
                                    elapsedSeconds = elapsedSec,
                                    progressFraction = 1f,
                                    logs = state.runBuild.logs + TerminalLine(
                                        text = "Could not read preview file from workspace.",
                                        isError = true
                                    ),
                                    activeTab = RunBuildTab.CONSOLE_OUTPUT
                                )
                            )
                        }
                    }
                }

                ExecutionRuntime.ANDROID_APK -> {
                    val outcome = executionRuntimeManager.runAndroidCloudBuild(
                        project = project,
                        onLog = { text, isError, isSuccess ->
                            val sec = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(
                                    runBuild = state.runBuild.copy(
                                        elapsedSeconds = sec,
                                        logs = state.runBuild.logs + TerminalLine(
                                            text = text,
                                            isError = isError,
                                            isSuccess = isSuccess
                                        )
                                    )
                                )
                            }
                        },
                        onProgress = { progress ->
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(runBuild = state.runBuild.copy(progressFraction = progress))
                            }
                        }
                    )

                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                    when (outcome) {
                        is AndroidBuildOutcome.ApkReady -> {
                            val meta = outcome.metadata
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(
                                    runBuild = state.runBuild.copy(
                                        status = RunBuildStatus.PASSED,
                                        elapsedSeconds = elapsedSec,
                                        progressFraction = 1f,
                                        downloadedApkPath = outcome.apkFile.absolutePath,
                                        apkPackageName = meta?.packageName,
                                        apkVersionLabel = meta?.let { "${it.versionName} (${it.versionCode})" },
                                        apkFileSizeLabel = meta?.fileSizeLabel,
                                        cloudRunNumber = outcome.runNumber,
                                        runtimeNotice = null,
                                        activeTab = RunBuildTab.LIVE_PREVIEW
                                    )
                                )
                            }
                        }

                        is AndroidBuildOutcome.NeedsSetup -> {
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(
                                    runBuild = state.runBuild.copy(
                                        status = RunBuildStatus.PASSED,
                                        elapsedSeconds = elapsedSec,
                                        progressFraction = 1f,
                                        runtimeNotice = outcome.message,
                                        logs = state.runBuild.logs + TerminalLine(text = "Note: ${outcome.message}")
                                    )
                                )
                            }
                        }

                        is AndroidBuildOutcome.StillRunning -> {
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(
                                    runBuild = state.runBuild.copy(
                                        status = RunBuildStatus.PASSED,
                                        elapsedSeconds = elapsedSec,
                                        progressFraction = 0.85f,
                                        cloudRunNumber = outcome.runNumber,
                                        runtimeNotice = outcome.message,
                                        logs = state.runBuild.logs + TerminalLine(
                                            text = "… ${outcome.message}"
                                        )
                                    )
                                )
                            }
                        }

                        is AndroidBuildOutcome.BuildFailed -> {
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(
                                    runBuild = state.runBuild.copy(
                                        status = RunBuildStatus.FAILED,
                                        elapsedSeconds = elapsedSec,
                                        progressFraction = 1f,
                                        activeWorkflowPath = outcome.workflowPath,
                                        runtimeNotice = outcome.message,
                                        logs = state.runBuild.logs + TerminalLine(
                                            text = "✗ ${outcome.message}",
                                            isError = true
                                        )
                                    )
                                )
                            }
                        }
                    }
                }

                ExecutionRuntime.SQL_RUNNER -> {
                    val targetFile = if (scope == RunExecutionScope.THIS_FILE) {
                        activeFilePath?.takeIf { it.endsWith(".sql", ignoreCase = true) }
                            ?: files.firstOrNull { it.relativePath.endsWith(".sql", ignoreCase = true) }?.relativePath
                            ?: "lab.sql"
                    } else {
                        files.firstOrNull {
                            it.relativePath.equals("lab.sql", ignoreCase = true) ||
                                it.relativePath.equals("main.sql", ignoreCase = true)
                        }?.relativePath
                            ?: activeFilePath?.takeIf { it.endsWith(".sql", ignoreCase = true) }
                            ?: files.firstOrNull { it.relativePath.endsWith(".sql", ignoreCase = true) }?.relativePath
                            ?: "lab.sql"
                    }

                    val currentTabsSnapshot = if (saveDirtyTabsFirst) {
                        _uiState.value.openTabs.filterNot { it.isBufferEvicted }
                    } else {
                        emptyList()
                    }
                    val sqlContent = currentTabsSnapshot
                        .firstOrNull { it.relativePath == targetFile }
                        ?.content
                        ?: withContext(Dispatchers.IO) {
                            suspendRunCatching {
                                workspaceFileManager.readFileText(project.workspacePath, targetFile)
                            }.getOrNull()
                        }

                    if (sqlContent == null) {
                        val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                        val missingMsg = "Could not read $targetFile from workspace."
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                runBuild = state.runBuild.copy(
                                    targetFilePath = targetFile,
                                    runnerEngineLabel = ExecutionRuntimeManager.RUNNER_LABEL_BUILTIN_OFFLINE,
                                    isBuiltInOfflineRuntime = true,
                                    isVeanterLocalPty = false,
                                    status = RunBuildStatus.FAILED,
                                    elapsedSeconds = elapsedSec,
                                    progressFraction = 1f,
                                    runtimeNotice = missingMsg,
                                    logs = state.runBuild.logs + TerminalLine(missingMsg, isError = true)
                                )
                            )
                        }
                        return@launch
                    }

                    val headerLine = TerminalLine(
                        text = "$ sqlite3 \"$targetFile\" (offline)",
                        isCommand = true
                    )
                    _uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            runBuild = state.runBuild.copy(
                                targetFilePath = targetFile,
                                runnerEngineLabel = ExecutionRuntimeManager.RUNNER_LABEL_BUILTIN_OFFLINE,
                                isBuiltInOfflineRuntime = true,
                                isVeanterLocalPty = false,
                                runtimeNotice = null,
                                logs = state.runBuild.logs + headerLine
                            ),
                            shellHistory = (state.shellHistory + headerLine).takeLast(160)
                        )
                    }

                    val sqlResult = withContext(Dispatchers.IO) {
                        OfflineSqlRunner.execute(
                            sqlText = sqlContent,
                            workspaceDir = workspaceDir
                        )
                    }
                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                    val resultLines = buildList {
                        sqlResult.outputLines.forEach { line ->
                            add(
                                TerminalLine(
                                    text = line,
                                    isError = !sqlResult.success &&
                                        (line.startsWith("SQL Error") || line.startsWith("  > ") || line.startsWith("Failed to initialize"))
                                )
                            )
                        }
                        if (sqlResult.success) {
                            add(
                                TerminalLine(
                                    text = "✓ SQL Runner finished (${sqlResult.statementCount} statement(s)).",
                                    isSuccess = true
                                )
                            )
                        }
                    }

                    _uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(
                            runBuild = state.runBuild.copy(
                                status = if (sqlResult.success) RunBuildStatus.PASSED else RunBuildStatus.FAILED,
                                elapsedSeconds = elapsedSec,
                                progressFraction = 1f,
                                runtimeNotice = if (sqlResult.success) null else sqlResult.errorMessage,
                                logs = state.runBuild.logs + resultLines
                            ),
                            shellHistory = (state.shellHistory + resultLines).takeLast(160)
                        )
                    }
                }

                ExecutionRuntime.C_RUNNER,
                ExecutionRuntime.CPP_RUNNER,
                ExecutionRuntime.PYTHON_RUNNER,
                ExecutionRuntime.JAVA_RUNNER,
                ExecutionRuntime.JS_RUNNER -> {
                    val isC = resolvedRuntime == ExecutionRuntime.C_RUNNER
                    val isCpp = resolvedRuntime == ExecutionRuntime.CPP_RUNNER
                    val isPython = resolvedRuntime == ExecutionRuntime.PYTHON_RUNNER
                    val isJava = resolvedRuntime == ExecutionRuntime.JAVA_RUNNER
                    val extensions = when (resolvedRuntime) {
                        ExecutionRuntime.C_RUNNER -> listOf(".c")
                        ExecutionRuntime.CPP_RUNNER -> listOf(".cpp", ".cc", ".cxx")
                        ExecutionRuntime.PYTHON_RUNNER -> listOf(".py")
                        ExecutionRuntime.JAVA_RUNNER -> listOf(".java")
                        ExecutionRuntime.JS_RUNNER -> listOf(".js", ".mjs")
                        else -> listOf(".txt")
                    }
                    val preferredEntryNames = when (resolvedRuntime) {
                        ExecutionRuntime.C_RUNNER -> listOf("main.c")
                        ExecutionRuntime.CPP_RUNNER -> listOf("main.cpp")
                        ExecutionRuntime.PYTHON_RUNNER -> listOf("main.py")
                        ExecutionRuntime.JAVA_RUNNER -> listOf("Main.java")
                        ExecutionRuntime.JS_RUNNER -> listOf("index.js", "main.js", "app.js")
                        else -> listOf("main")
                    }
                    val defaultEntryName = preferredEntryNames.first()
                    fun String.matchesRuntimeExt(): Boolean =
                        extensions.any { ext -> endsWith(ext, ignoreCase = true) }

                    val targetFile = if (scope == RunExecutionScope.THIS_FILE) {
                        activeFilePath?.takeIf { it.matchesRuntimeExt() }
                            ?: files.firstOrNull { it.relativePath.matchesRuntimeExt() }?.relativePath
                            ?: defaultEntryName
                    } else {
                        files.firstOrNull { f ->
                            preferredEntryNames.any { entry -> f.relativePath.equals(entry, ignoreCase = true) }
                        }?.relativePath
                            ?: files.filter { f ->
                                val baseName = f.relativePath.substringAfterLast('/')
                                preferredEntryNames.any { entry -> baseName.equals(entry, ignoreCase = true) }
                            }.minByOrNull { it.depth }?.relativePath
                            ?: activeFilePath?.takeIf { it.matchesRuntimeExt() }
                            ?: files.firstOrNull { it.relativePath.matchesRuntimeExt() }?.relativePath
                            ?: defaultEntryName
                    }

                    val languageKey = when (resolvedRuntime) {
                        ExecutionRuntime.C_RUNNER -> "c"
                        ExecutionRuntime.CPP_RUNNER -> "cpp"
                        ExecutionRuntime.PYTHON_RUNNER -> "python"
                        ExecutionRuntime.JAVA_RUNNER -> "java"
                        ExecutionRuntime.JS_RUNNER -> "javascript"
                        else -> "c"
                    }
                    val isSingleFileRun = scope == RunExecutionScope.THIS_FILE ||
                        files.count { it.relativePath.matchesRuntimeExt() } <= 1
                    val customRunnerUrl = _uiState.value.settings.customRunnerUrl.trim()
                        .ifEmpty { executionRuntimeManager.getConfiguredCustomRunnerUrl() }
                    val resolvedTarget = executionRuntimeManager.resolveInteractiveRunnerTarget(
                        configuredRunnerUrl = customRunnerUrl,
                        language = languageKey,
                        isSingleFile = isSingleFileRun
                    )

                    if (resolvedTarget != null) {
                        val isVeanterLocal = resolvedTarget.isVeanterLocal
                        val isBuiltInOffline = resolvedTarget.isBuiltInOffline
                        val engineLabel = when {
                            isVeanterLocal -> ExecutionRuntimeManager.RUNNER_LABEL_VEANTER_LOCAL_PTY
                            isBuiltInOffline -> ExecutionRuntimeManager.RUNNER_LABEL_BUILTIN_OFFLINE
                            else -> ExecutionRuntimeManager.RUNNER_LABEL_CLOUD_CODE_RUNNER
                        }
                        val currentTabsSnapshot = if (saveDirtyTabsFirst) {
                            _uiState.value.openTabs.filterNot { it.isBufferEvicted }
                        } else {
                            emptyList()
                        }
                        val fileContent = currentTabsSnapshot
                            .firstOrNull { it.relativePath == targetFile }
                            ?.content
                            ?: withContext(Dispatchers.IO) {
                                suspendRunCatching {
                                    workspaceFileManager.readFileText(project.workspacePath, targetFile)
                                }.getOrNull()
                            }

                        if (fileContent == null) {
                            val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                            val missingMsg = "Could not read $targetFile from workspace."
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(
                                    runBuild = state.runBuild.copy(
                                        targetFilePath = targetFile,
                                        runnerEngineLabel = engineLabel,
                                        isVeanterLocalPty = isVeanterLocal,
                                        isBuiltInOfflineRuntime = isBuiltInOffline,
                                        status = RunBuildStatus.FAILED,
                                        elapsedSeconds = elapsedSec,
                                        progressFraction = 1f,
                                        runtimeNotice = missingMsg,
                                        logs = state.runBuild.logs + TerminalLine(missingMsg, isError = true)
                                    )
                                )
                            }
                            return@launch
                        }

                        val activeEntryPath = ExecutionRuntimeManager.normalizeRunnerRelativePath(targetFile)
                            ?: targetFile
                        val workspaceFiles = if (scope == RunExecutionScope.THIS_FILE) {
                            emptyMap()
                        } else {
                            val openTabBuffers = currentTabsSnapshot.associate { it.relativePath to it.content }
                            withContext(Dispatchers.IO) {
                                ExecutionRuntimeManager.collectCustomRunnerWorkspaceFiles(
                                    workspaceDir = workspaceDir,
                                    runtime = resolvedRuntime,
                                    activeEntryPath = activeEntryPath,
                                    activeEntryContent = fileContent,
                                    openTabBuffers = openTabBuffers
                                )
                            }
                        }
                        val runnerEntryArg = if (scope == RunExecutionScope.THIS_FILE) "" else activeEntryPath
                        val stdinPayload = _uiState.value.runBuild.stdinInput

                        val offlineCmdName = when {
                            isC -> "tcc"
                            isCpp -> "g++"
                            isPython -> "python3"
                            isJava -> "java"
                            else -> "node"
                        }
                        val runnerCmdPrefix = when {
                            isVeanterLocal -> "veanter-pty"
                            isBuiltInOffline -> offlineCmdName
                            else -> "cloud-runner"
                        }
                        val runHeaderLine = TerminalLine(
                            text = when {
                                scope == RunExecutionScope.THIS_FILE ->
                                    "$ $runnerCmdPrefix $languageKey \"$activeEntryPath\" (this file)"
                                workspaceFiles.size > 1 ->
                                    "$ $runnerCmdPrefix $languageKey \"$activeEntryPath\" (whole project · ${workspaceFiles.size} files)"
                                else ->
                                    "$ $runnerCmdPrefix $languageKey \"$activeEntryPath\" (whole project)"
                            },
                            isCommand = true
                        )
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                runBuild = state.runBuild.copy(
                                    targetFilePath = targetFile,
                                    runnerEngineLabel = engineLabel,
                                    isVeanterLocalPty = isVeanterLocal,
                                    isBuiltInOfflineRuntime = isBuiltInOffline,
                                    runtimeNotice = if (isVeanterLocal || isBuiltInOffline) {
                                        null
                                    } else {
                                        ExecutionRuntimeManager.STATUS_WAKING_CLOUD_RUNNER
                                    },
                                    logs = state.runBuild.logs + runHeaderLine
                                ),
                                shellHistory = (state.shellHistory + runHeaderLine).takeLast(160)
                            )
                        }

                        val elapsedTickerJob = viewModelScope.launch {
                            while (true) {
                                delay(1000L)
                                val secs = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                                _uiState.update { state ->
                                    if (state.activeProject?.id != expectedProjectId ||
                                        state.runBuild.status != RunBuildStatus.RUNNING
                                    ) {
                                        return@update state
                                    }
                                    state.copy(
                                        runBuild = state.runBuild.copy(elapsedSeconds = secs)
                                    )
                                }
                            }
                        }

                        val exec = try {
                            executionRuntimeManager.executeInteractiveViaCustomRunner(
                                language = languageKey,
                                code = fileContent,
                                initialStdin = stdinPayload,
                                files = workspaceFiles,
                                entry = runnerEntryArg,
                                customRunnerUrlOverride = customRunnerUrl,
                                workspaceDir = workspaceDir,
                                isSingleFile = isSingleFileRun,
                                resolvedTargetOverride = resolvedTarget,
                                onRunnerBackendResolved = { resolvedLocal ->
                                    _uiState.update { state ->
                                        if (state.activeProject?.id != expectedProjectId) return@update state
                                        val isOffline = state.runBuild.isBuiltInOfflineRuntime
                                        state.copy(
                                            runBuild = state.runBuild.copy(
                                                runnerEngineLabel = when {
                                                    resolvedLocal -> ExecutionRuntimeManager.RUNNER_LABEL_VEANTER_LOCAL_PTY
                                                    isOffline -> ExecutionRuntimeManager.RUNNER_LABEL_BUILTIN_OFFLINE
                                                    else -> ExecutionRuntimeManager.RUNNER_LABEL_CLOUD_CODE_RUNNER
                                                },
                                                isVeanterLocalPty = resolvedLocal
                                            )
                                        )
                                    }
                                },
                                onBuiltInOfflineResolved = { resolvedOffline ->
                                    _uiState.update { state ->
                                        if (state.activeProject?.id != expectedProjectId) return@update state
                                        state.copy(
                                            runBuild = state.runBuild.copy(
                                                isBuiltInOfflineRuntime = resolvedOffline,
                                                runnerEngineLabel = if (resolvedOffline) {
                                                    ExecutionRuntimeManager.RUNNER_LABEL_BUILTIN_OFFLINE
                                                } else {
                                                    state.runBuild.runnerEngineLabel
                                                }
                                            )
                                        )
                                    }
                                },
                                onStatus = { statusText ->
                                    _uiState.update { state ->
                                        if (state.activeProject?.id != expectedProjectId) return@update state
                                        val shouldLogStatus = statusText != state.runBuild.logs.lastOrNull()?.text
                                        state.copy(
                                            runBuild = state.runBuild.copy(
                                                runtimeNotice = statusText,
                                                logs = if (shouldLogStatus) {
                                                    state.runBuild.logs + TerminalLine(statusText)
                                                } else {
                                                    state.runBuild.logs
                                                },
                                                hasOpenPartialOutputLine = if (shouldLogStatus) {
                                                    false
                                                } else {
                                                    state.runBuild.hasOpenPartialOutputLine
                                                }
                                            )
                                        )
                                    }
                                },
                                onSessionReady = { session ->
                                    activeInteractiveSession = session
                                    _uiState.update { state ->
                                        if (state.activeProject?.id != expectedProjectId) return@update state
                                        state.copy(
                                            runBuild = state.runBuild.copy(
                                                isInteractiveSessionActive = true,
                                                interactiveInputDraft = "",
                                                runtimeNotice = "Interactive session live — type input below when prompted"
                                            )
                                        )
                                    }
                                },
                                onOutput = { chunk, isError ->
                                    _uiState.update { state ->
                                        if (state.activeProject?.id != expectedProjectId) return@update state
                                        val appended = appendStreamingConsoleChunk(
                                            currentLogs = state.runBuild.logs,
                                            chunk = chunk,
                                            isError = isError,
                                            hasOpenPartialLine = state.runBuild.hasOpenPartialOutputLine
                                        )
                                        state.copy(
                                            runBuild = state.runBuild.copy(
                                                logs = appended.logs,
                                                hasOpenPartialOutputLine = appended.hasOpenPartialLine
                                            )
                                        )
                                    }
                                }
                            )
                        } finally {
                            elapsedTickerJob.cancel()
                            activeInteractiveSession = null
                        }

                        val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                        val extraLogs = when (exec) {
                            is CustomRunnerResult.Completed -> buildList {
                                if (!exec.streamedLive) {
                                    if (exec.stdout.isNotBlank()) {
                                        exec.stdout.trimEnd('\r', '\n').lines().take(120)
                                            .forEach { add(TerminalLine(it)) }
                                    }
                                    if (exec.stderr.isNotBlank()) {
                                        exec.stderr.trimEnd('\r', '\n').lines().take(60)
                                            .forEach { add(TerminalLine(it, isError = true)) }
                                    }
                                }
                                add(
                                    TerminalLine(
                                        text = ExecutionRuntimeManager.formatRunnerExitMessage(
                                            runnerLabel = resolvedRuntime.runnerLabel,
                                            exitCode = exec.exitCode,
                                            timedOut = exec.timedOut
                                        ),
                                        isSuccess = exec.exitCode == 0 && !exec.timedOut,
                                        isError = exec.exitCode != 0 || exec.timedOut
                                    )
                                )
                            }
                            is CustomRunnerResult.Failure -> listOf(
                                TerminalLine(exec.message, isError = true)
                            )
                        }

                        val failed = exec !is CustomRunnerResult.Completed || exec.exitCode != 0 || exec.timedOut
                        val notice = (exec as? CustomRunnerResult.Failure)?.message
                        val needsCloudSignIn = exec is CustomRunnerResult.Failure &&
                            !executionRuntimeManager.isUserSignedInForCloudRunner() &&
                            ExecutionRuntimeManager.isCodeveanCloudRunnerTarget(customRunnerUrl) &&
                            (exec.message.contains(
                                ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE,
                                ignoreCase = true
                            ) || resolvedTarget.isBuiltInOffline)
                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                runBuild = state.runBuild.copy(
                                    status = if (failed) RunBuildStatus.FAILED else RunBuildStatus.PASSED,
                                    elapsedSeconds = elapsedSec,
                                    progressFraction = 1f,
                                    runtimeNotice = notice,
                                    requiresCloudRunnerSignIn = needsCloudSignIn,
                                    isInteractiveSessionActive = false,
                                    interactiveInputDraft = "",
                                    hasOpenPartialOutputLine = false,
                                    logs = state.runBuild.logs + extraLogs
                                ),
                                shellHistory = (state.shellHistory + extraLogs).takeLast(160)
                            )
                        }
                    } else {
                        val displayCmd = when {
                            isC -> """clang "$targetFile" -o ${'$'}TMPDIR/a.out && ${'$'}TMPDIR/a.out"""
                            isCpp -> """clang++ "$targetFile" -o ${'$'}TMPDIR/a.out && ${'$'}TMPDIR/a.out"""
                            isPython -> """python3 "$targetFile""""
                            isJava -> """java "$targetFile""""
                            else -> """node "$targetFile""""
                        }
                        val baseExecCmd = if (isC) {
                            ExecutionRuntimeManager.buildTermuxCRunCommand(targetFile)
                        } else {
                            ExecutionRuntimeManager.buildTermuxPythonRunCommand(targetFile)
                        }
                        val stdinPayload = _uiState.value.runBuild.stdinInput
                        val execCmd = if (stdinPayload.isNotEmpty()) {
                            val b64 = Base64.encodeToString(stdinPayload.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                            "printf '%s' '$b64' | base64 -d | { $baseExecCmd; }"
                        } else {
                            baseExecCmd
                        }

                        _uiState.update { state ->
                            if (state.activeProject?.id != expectedProjectId) return@update state
                            state.copy(
                                runBuild = state.runBuild.copy(
                                    targetFilePath = targetFile,
                                    runnerEngineLabel = "Termux Bridge"
                                )
                            )
                        }

                        if (executionRuntimeManager.isTermuxInstalled() &&
                            executionRuntimeManager.hasTermuxRunCommandPermission()
                        ) {
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(
                                    runBuild = state.runBuild.copy(
                                        logs = state.runBuild.logs + TerminalLine("$ $displayCmd (via Termux)", isCommand = true)
                                    )
                                )
                            }
                            val exec = executionRuntimeManager.executeViaTermux(execCmd, project.workspacePath)
                            val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                            val extraLogs = when (exec) {
                                is TermuxExecutionResult.Completed -> buildList {
                                    if (exec.stdout.isNotBlank()) exec.stdout.lines().take(50).forEach { add(TerminalLine(it)) }
                                    if (exec.stderr.isNotBlank()) exec.stderr.lines().take(25).forEach { add(TerminalLine(it, isError = true)) }
                                    add(
                                        TerminalLine(
                                            text = if (exec.exitCode == 0) "✓ ${resolvedRuntime.runnerLabel} finished (exit 0)." else "✗ ${resolvedRuntime.runnerLabel} exited with code ${exec.exitCode}.",
                                            isSuccess = exec.exitCode == 0,
                                            isError = exec.exitCode != 0
                                        )
                                    )
                                }
                                is TermuxExecutionResult.NotInstalled -> listOf(TerminalLine(exec.message, isError = true))
                                is TermuxExecutionResult.PermissionMissing -> listOf(TerminalLine(exec.message, isError = true))
                                is TermuxExecutionResult.Failure -> listOf(TerminalLine(exec.message, isError = true))
                            }
                            val missingToolNotice = when {
                                exec is TermuxExecutionResult.Completed && exec.exitCode == 127 -> {
                                    when {
                                        isC || isCpp -> "clang is not installed in Termux. Open Termux and run: pkg install clang"
                                        isPython -> "python3 is not installed in Termux. Open Termux and run: pkg install python"
                                        isJava -> "java is not installed in Termux. Open Termux and run: pkg install openjdk-17"
                                        else -> "node is not installed in Termux. Open Termux and run: pkg install nodejs"
                                    }
                                }
                                exec is TermuxExecutionResult.NotInstalled -> exec.message
                                exec is TermuxExecutionResult.PermissionMissing -> exec.message
                                else -> null
                            }
                            val failed = exec !is TermuxExecutionResult.Completed || exec.exitCode != 0
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(
                                    runBuild = state.runBuild.copy(
                                        status = if (failed) RunBuildStatus.FAILED else RunBuildStatus.PASSED,
                                        elapsedSeconds = elapsedSec,
                                        progressFraction = 1f,
                                        runtimeNotice = missingToolNotice,
                                        logs = state.runBuild.logs + extraLogs
                                    )
                                )
                            }
                        } else {
                            val needsCloudSignIn = !executionRuntimeManager.isUserSignedInForCloudRunner() &&
                                ExecutionRuntimeManager.isCodeveanCloudRunnerTarget(customRunnerUrl)
                            val toolPkg = when {
                                isC || isCpp -> "clang"
                                isPython -> "python"
                                isJava -> "openjdk-17"
                                else -> "nodejs"
                            }
                            val tip = when {
                                needsCloudSignIn -> {
                                    val extra = if (!executionRuntimeManager.isTermuxInstalled()) {
                                        " Or configure a custom runner URL or install Termux (pkg install $toolPkg)."
                                    } else {
                                        " Or grant Termux RUN_COMMAND permission."
                                    }
                                    "${ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE}$extra"
                                }
                                !executionRuntimeManager.isTermuxInstalled() ->
                                    "Termux is not installed. Configure a Cloud Code Runner in Tools -> App settings, or install Termux (F-Droid/GitHub) and run `pkg install $toolPkg` to execute $targetFile."
                                else ->
                                    ExecutionRuntimeManager.TERMUX_SETUP_TIP
                            }
                            val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                            _uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(
                                    runBuild = state.runBuild.copy(
                                        status = RunBuildStatus.FAILED,
                                        elapsedSeconds = elapsedSec,
                                        progressFraction = 1f,
                                        runtimeNotice = tip,
                                        requiresCloudRunnerSignIn = needsCloudSignIn,
                                        logs = state.runBuild.logs + TerminalLine(text = "Setup required: $tip", isError = true)
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun stopRunAndBuild() {
        val wasInteractive = activeInteractiveSession != null
        activeInteractiveSession?.stop()
        activeInteractiveSession = null
        runBuildJob?.cancel()
        _uiState.update { state ->
            state.copy(
                runBuild = state.runBuild.copy(
                    status = RunBuildStatus.IDLE,
                    isInteractiveSessionActive = false,
                    interactiveInputDraft = "",
                    hasOpenPartialOutputLine = false,
                    runtimeNotice = null,
                    logs = state.runBuild.logs + TerminalLine(
                        text = if (wasInteractive) "Program stopped by user." else "Check cancelled by user.",
                        isError = true
                    )
                )
            )
        }
    }

    fun onInteractiveInputChanged(value: String) {
        _uiState.update { state ->
            state.copy(runBuild = state.runBuild.copy(interactiveInputDraft = value))
        }
    }

    fun submitInteractiveInput() {
        val session = activeInteractiveSession ?: return
        val draft = _uiState.value.runBuild.interactiveInputDraft
        val sent = session.sendLine(draft)
        if (!sent) return
        _uiState.update { state ->
            val echoed = appendInteractiveInputEcho(
                currentLogs = state.runBuild.logs,
                input = draft,
                hasOpenPartialLine = state.runBuild.hasOpenPartialOutputLine
            )
            state.copy(
                runBuild = state.runBuild.copy(
                    interactiveInputDraft = "",
                    logs = echoed.logs,
                    hasOpenPartialOutputLine = echoed.hasOpenPartialLine
                )
            )
        }
    }

    fun selectRunBuildTab(tab: RunBuildTab) {
        _uiState.update { it.copy(runBuild = it.runBuild.copy(activeTab = tab)) }
    }

    fun onRunStdinChanged(value: String) {
        _uiState.update { state ->
            state.copy(runBuild = state.runBuild.copy(stdinInput = value))
        }
    }

    fun dismissRunBuildSheet() {
        activeInteractiveSession?.stop()
        activeInteractiveSession = null
        runBuildJob?.cancel()
        runBuildJob = null
        _uiState.update { state ->
            state.copy(
                runBuild = state.runBuild.copy(
                    visible = false,
                    status = if (state.runBuild.status == RunBuildStatus.RUNNING) {
                        RunBuildStatus.IDLE
                    } else {
                        state.runBuild.status
                    },
                    isInteractiveSessionActive = false,
                    interactiveInputDraft = "",
                    hasOpenPartialOutputLine = false
                )
            )
        }
    }

    // --- Quick Access Commands Palette ---

    fun openCommandsPalette() {
        _uiState.update {
            it.copy(
                commandsVisible = true,
                commandsQuery = "",
                commandsFilter = CommandFilter.ALL
            )
        }
    }

    fun dismissCommandsPalette() {
        _uiState.update { it.copy(commandsVisible = false) }
    }

    fun onCommandsQueryChanged(query: String) {
        _uiState.update { it.copy(commandsQuery = query) }
    }

    fun onCommandsFilterSelected(filter: CommandFilter) {
        _uiState.update { it.copy(commandsFilter = filter) }
    }

    fun executeQuickAccessItem(item: QuickAccessItem) {
        dismissCommandsPalette()
        when (item) {
            is QuickAccessItem.FileItem -> openFile(item.relativePath)
            is QuickAccessItem.SymbolItem -> openFile(item.filePath, item.line, item.column)
            is QuickAccessItem.ActionItem -> {
                when (item.actionId) {
                    WeaveCommandAction.SAVE_FILE -> saveActiveFile()
                    WeaveCommandAction.FIND_IN_FILE -> {
                        setSurfaceMode(WeaveSurfaceMode.EDITOR)
                        toggleFindReplace(true)
                    }
                    WeaveCommandAction.SEARCH_IN_PROJECT -> openWorkspaceSearch()
                    WeaveCommandAction.FORMAT_FILE -> {
                        setSurfaceMode(WeaveSurfaceMode.EDITOR)
                        formatActiveFile()
                    }
                    WeaveCommandAction.OPEN_FILES -> setSurfaceMode(WeaveSurfaceMode.FILES)
                    WeaveCommandAction.OPEN_TERMINAL -> openTerminal(WeaveTerminalTab.LOCAL_SHELL)
                    WeaveCommandAction.RUN_CURRENT_FILE -> startRunAndBuild(RunExecutionScope.THIS_FILE)
                    WeaveCommandAction.RUN_WORKSPACE_CHECK -> startRunAndBuild(RunExecutionScope.WHOLE_PROJECT)
                    WeaveCommandAction.NEW_FILE -> {
                        setSurfaceMode(WeaveSurfaceMode.FILES)
                        openNewFileDialog()
                    }
                    WeaveCommandAction.TOGGLE_WORD_WRAP -> {
                        val next = !_uiState.value.settings.wordWrap
                        viewModelScope.launch {
                            settingsRepository.setWordWrap(next)
                            _uiState.update {
                                it.copy(statusMessage = if (next) "Word wrap enabled" else "Word wrap disabled")
                            }
                        }
                    }
                    WeaveCommandAction.TOGGLE_AI_AUTOCOMPLETE -> toggleAiAutocomplete()
                }
            }
        }
    }

    fun buildQuickAccessResults(state: WeaveUiState): List<QuickAccessItem> {
        val query = state.commandsQuery.trim()
        val items = mutableListOf<QuickAccessItem>()

        if (state.commandsFilter == CommandFilter.ALL || state.commandsFilter == CommandFilter.FILES) {
            state.fileTree.filterNot { it.isDirectory }.forEach { node ->
                items += QuickAccessItem.FileItem(
                    id = "file:${node.relativePath}",
                    title = node.name,
                    subtitle = "${node.relativePath} · File",
                    relativePath = node.relativePath
                )
            }
        }

        if (state.commandsFilter == CommandFilter.ALL || state.commandsFilter == CommandFilter.SYMBOLS) {
            state.symbols.forEach { sym ->
                items += QuickAccessItem.SymbolItem(
                    id = "sym:${sym.filePath}:${sym.line}:${sym.column}:${sym.name}",
                    title = sym.name,
                    subtitle = "${sym.filePath}:${sym.line} · Symbol",
                    filePath = sym.filePath,
                    line = sym.line,
                    column = sym.column
                )
            }
        }

        if (state.commandsFilter == CommandFilter.ALL || state.commandsFilter == CommandFilter.COMMANDS) {
            items += listOf(
                QuickAccessItem.ActionItem(
                    id = "cmd:search_project",
                    title = "Search & replace in project",
                    subtitle = "Weave · Cross-file regex/text search",
                    actionId = WeaveCommandAction.SEARCH_IN_PROJECT
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:format_file",
                    title = "Format active file",
                    subtitle = "Editor · Language-aware indentation",
                    actionId = WeaveCommandAction.FORMAT_FILE
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:find",
                    title = "Find & replace in file",
                    subtitle = "Editor · Search active buffer",
                    actionId = WeaveCommandAction.FIND_IN_FILE
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:run_file",
                    title = "Run this file",
                    subtitle = "Weave · Execute active file only",
                    actionId = WeaveCommandAction.RUN_CURRENT_FILE
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:run",
                    title = "Run whole project",
                    subtitle = "Weave · Build or run entire workspace",
                    actionId = WeaveCommandAction.RUN_WORKSPACE_CHECK
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:save",
                    title = "Save active file",
                    subtitle = "Editor · Write changes to disk",
                    actionId = WeaveCommandAction.SAVE_FILE
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:new_file",
                    title = "Create new file",
                    subtitle = "Files · Add file to workspace",
                    actionId = WeaveCommandAction.NEW_FILE
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:files",
                    title = "Open Files explorer",
                    subtitle = "Weave · Browse project tree",
                    actionId = WeaveCommandAction.OPEN_FILES
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:terminal",
                    title = "Open Terminal & logs",
                    subtitle = "Weave · Local shell & problems",
                    actionId = WeaveCommandAction.OPEN_TERMINAL
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:wrap",
                    title = if (state.settings.wordWrap) "Disable word wrap" else "Enable word wrap",
                    subtitle = "Editor · DataStore preference",
                    actionId = WeaveCommandAction.TOGGLE_WORD_WRAP
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:ai_autocomplete",
                    title = if (state.aiAutocompleteEnabled) "Disable AI inline suggestions" else "Enable AI inline suggestions",
                    subtitle = if (state.isAiProviderConfigured) {
                        "Editor · Debounced ghost-text completion"
                    } else {
                        "Editor · Configure an AI key in Core/Tools first"
                    },
                    actionId = WeaveCommandAction.TOGGLE_AI_AUTOCOMPLETE
                )
            )
        }

        return if (query.isEmpty()) {
            items
        } else {
            items.filter {
                it.title.contains(query, ignoreCase = true) ||
                    it.subtitle.contains(query, ignoreCase = true)
            }
        }
    }

    fun consumePendingOpenCloudShell() {
        _uiState.update { it.copy(pendingOpenCloudShell = false) }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private data class TerminalToolchainSpec(
        val languageKey: String,
        val extensions: List<String>,
        val runtime: ExecutionRuntime,
        val defaultFileName: String
    )

    class Factory(
        private val appContext: Context,
        private val projectsRepository: ProjectsRepository,
        private val workspaceFileManager: WorkspaceFileManager,
        private val settingsRepository: SettingsRepository,
        private val workspaceFileChanges: SharedFlow<WorkspaceFileChangeEvent>,
        private val executionRuntimeManager: ExecutionRuntimeManager,
        private val terminalCommandDao: TerminalCommandDao,
        private val secretVault: SecretVault? = null,
        private val multiProviderAiClient: MultiProviderAiClient? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(WeaveViewModel::class.java)) {
                return WeaveViewModel(
                    appContext = appContext,
                    projectsRepository = projectsRepository,
                    workspaceFileManager = workspaceFileManager,
                    settingsRepository = settingsRepository,
                    workspaceFileChanges = workspaceFileChanges,
                    executionRuntimeManager = executionRuntimeManager,
                    terminalCommandDao = terminalCommandDao,
                    secretVault = secretVault,
                    multiProviderAiClient = multiProviderAiClient
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    companion object {
        private const val AI_GHOST_DEBOUNCE_MS = 700L
        private const val AI_GHOST_TIMEOUT_MS = 8_000L
        private const val AI_GHOST_MAX_TOKENS = 96
        private const val MAX_OPEN_TABS = 8
        private const val MAX_RESIDENT_TAB_BUFFERS = 6
    }
}
