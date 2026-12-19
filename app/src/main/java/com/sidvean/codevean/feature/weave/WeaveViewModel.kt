package com.sidvean.codevean.feature.weave

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sidvean.codevean.core.data.local.TerminalCommandDao
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiContent
import com.sidvean.codevean.core.data.remote.GeminiGenerateRequest
import com.sidvean.codevean.core.data.remote.GeminiGenerationConfig
import com.sidvean.codevean.core.data.remote.GeminiPart
import com.sidvean.codevean.core.data.remote.GeminiStreamEvent
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.ExternalFileIngestResult
import com.sidvean.codevean.core.data.workspace.ExternalFileIntentHandler
import com.sidvean.codevean.core.data.workspace.GitLineDiffSummary
import com.sidvean.codevean.core.data.workspace.PracticalStarterTemplate
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileNode
import com.sidvean.codevean.core.di.WorkspaceFileChangeEvent
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.projects.WorkspaceProject
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var diagnosticsJob: Job? = null
    private var workspaceAnalysisJob: Job? = null
    private var aiGhostJob: Job? = null
    private var userOverrodeAiAutocomplete: Boolean = false
    private var lastTextEditTimestampMs: Long = 0L
    private var loadedProjectId: String? = null
    private var lastObservedSettingsWorkspaceId: String? = null
    private var lastObservedRealProject: WorkspaceProject? = null

    private val terminalCoordinator: WeaveTerminalCoordinator by lazy {
        WeaveTerminalCoordinator(
            workspaceFileManager = workspaceFileManager,
            settingsRepository = settingsRepository,
            executionRuntimeManager = executionRuntimeManager,
            terminalCommandDao = terminalCommandDao,
            scope = viewModelScope,
            uiState = _uiState,
            onRefreshWorkspaceAnalysis = ::refreshWorkspaceAnalysis
        )
    }

    private val fileOperationsCoordinator: WeaveFileOperationsCoordinator by lazy {
        WeaveFileOperationsCoordinator(
            appContext = appContext,
            workspaceFileManager = workspaceFileManager,
            workspaceFileChanges = workspaceFileChanges,
            executionRuntimeManager = executionRuntimeManager,
            scope = viewModelScope,
            uiState = _uiState,
            onCancelAndClearGhostText = ::cancelAndClearGhostText,
            onScheduleLiveAnalysis = ::scheduleLiveAnalysis,
            onRefreshWorkspaceAnalysis = ::refreshWorkspaceAnalysis,
            onObserveProjectTerminalCommands = { projectId ->
                terminalCoordinator.observeProjectTerminalCommands(projectId)
            },
            onCancelAllWorkspaceJobs = ::cancelAllWorkspaceJobs,
            getLoadedProjectId = { loadedProjectId },
            setLoadedProjectId = { loadedProjectId = it }
        )
    }

    private val runCoordinator: WeaveRunCoordinator by lazy {
        WeaveRunCoordinator(
            workspaceFileManager = workspaceFileManager,
            executionRuntimeManager = executionRuntimeManager,
            scope = viewModelScope,
            uiState = _uiState,
            onPersistDirtyTabs = { projectId, path, tabs ->
                fileOperationsCoordinator.persistDirtyTabs(projectId, path, tabs)
            }
        )
    }

    init {
        observeActiveWorkspace()
        fileOperationsCoordinator.observeExternalWorkspaceChanges()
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

    fun keepLocalBufferForExternalChange(relativePath: String) =
        fileOperationsCoordinator.keepLocalBufferForExternalChange(relativePath)

    fun reloadTabFromDisk(relativePath: String) =
        fileOperationsCoordinator.reloadTabFromDisk(relativePath)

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

                val workspaceSettingChanged = settings.activeWorkspaceId != lastObservedSettingsWorkspaceId
                lastObservedSettingsWorkspaceId = settings.activeWorkspaceId
                lastObservedRealProject = project

                val currentState = _uiState.value
                val previousProject = currentState.activeProject

                // Stay in Quick-Open mode across settings/Room emissions until the user
                // explicitly exits Quick-Open or selects a different workspace.
                if (currentState.isQuickOpenMode && loadedProjectId == QUICK_OPEN_WORKSPACE_ID) {
                    if (!workspaceSettingChanged || settings.activeWorkspaceId.isNullOrBlank()) {
                        return@collect
                    } else {
                        _uiState.update { it.copy(quickOpenFile = null) }
                    }
                }

                if (project == null) {
                    if (previousProject != null && currentState.hasUnsavedChanges && settings.autoSave) {
                        fileOperationsCoordinator.persistDirtyTabs(
                            previousProject.id,
                            previousProject.workspacePath,
                            currentState.openTabs
                        )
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
                            fileOperationsCoordinator.persistDirtyTabs(
                                previousProject.id,
                                previousProject.workspacePath,
                                currentState.openTabs
                            )
                            cancelAllWorkspaceJobs()
                            loadedProjectId = project.id
                            fileOperationsCoordinator.loadWorkspaceFromDisk(project)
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
                        fileOperationsCoordinator.loadWorkspaceFromDisk(project)
                    }
                } else {
                    _uiState.update { it.copy(activeProject = project) }
                }
            }
        }
    }

    // --- Editor, Tabs, Cursor & Jumps ---

    fun openFreshWorkspaceFile(targetProjectId: String, relativePath: String) =
        fileOperationsCoordinator.openFreshWorkspaceFile(targetProjectId, relativePath)

    fun openFile(relativePath: String, targetLine: Int? = null, targetColumn: Int = 1) =
        fileOperationsCoordinator.openFile(relativePath, targetLine, targetColumn)

    fun openQuickOpenFile(result: ExternalFileIngestResult.Success) {
        val quickProject = ExternalFileIntentHandler.buildQuickOpenProject(result)
        cancelAllWorkspaceJobs()
        loadedProjectId = QUICK_OPEN_WORKSPACE_ID
        val tab = OpenEditorTab(
            relativePath = result.fileName,
            fileName = result.fileName,
            content = result.content,
            savedContent = result.content,
            isDirty = false
        )
        val fileNode = WorkspaceFileNode(
            relativePath = result.fileName,
            name = result.fileName,
            isDirectory = false,
            depth = 0,
            sizeBytes = result.byteSize
        )
        _uiState.update { state ->
            state.copy(
                activeProject = quickProject,
                quickOpenFile = QuickOpenFileState(
                    fileName = result.fileName,
                    extension = result.extension,
                    absolutePath = result.file.absolutePath,
                    language = result.language,
                    isRunnable = result.isRunnable,
                    byteSize = result.byteSize
                ),
                surfaceMode = WeaveSurfaceMode.EDITOR,
                fileTree = listOf(fileNode),
                openTabs = listOf(tab),
                activeTabPath = result.fileName,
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
                unsavedChangesPrompt = UnsavedChangesPrompt.None,
                statusMessage = "Opened ${result.fileName} in Quick Open"
            )
        }
        refreshWorkspaceAnalysis(
            expectedProjectId = QUICK_OPEN_WORKSPACE_ID,
            projectPath = quickProject.workspacePath,
            nodes = listOf(fileNode),
            openTabs = listOf(tab)
        )
    }

    fun clearQuickOpenMode() {
        if (!_uiState.value.isQuickOpenMode && _uiState.value.quickOpenFile == null) return
        val fallbackProject = lastObservedRealProject
        cancelAllWorkspaceJobs()
        _uiState.update { it.copy(quickOpenFile = null) }
        if (fallbackProject != null) {
            loadedProjectId = fallbackProject.id
            viewModelScope.launch {
                fileOperationsCoordinator.loadWorkspaceFromDisk(fallbackProject)
            }
        } else {
            loadedProjectId = null
            _uiState.update {
                it.copy(
                    activeProject = null,
                    fileTree = emptyList(),
                    openTabs = emptyList(),
                    activeTabPath = null,
                    diagnostics = emptyList(),
                    symbols = emptyList(),
                    runBuild = RunBuildState()
                )
            }
        }
    }

    fun importQuickOpenFileToExistingProject(
        targetProject: WorkspaceProject,
        onImported: (projectId: String, relativePath: String) -> Unit
    ) {
        val quickFile = _uiState.value.quickOpenFile ?: return
        val liveContent = _uiState.value.openTabs
            .firstOrNull { it.relativePath == quickFile.fileName }
            ?.content
            ?: return
        viewModelScope.launch {
            val savedRelativePath = withContext(Dispatchers.IO) {
                runCatching {
                    val destName = resolveNonCollidingFileName(
                        projectDir = File(targetProject.workspacePath),
                        desiredName = quickFile.fileName
                    )
                    workspaceFileManager.writeFileText(
                        projectPath = targetProject.workspacePath,
                        relativePath = destName,
                        content = liveContent
                    )
                    destName
                }
            }
            savedRelativePath.onSuccess { destName ->
                _uiState.update {
                    it.copy(
                        quickOpenFile = null,
                        statusMessage = "Imported $destName into ${targetProject.name}"
                    )
                }
                onImported(targetProject.id, destName)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusMessage = err.message ?: "Could not import file into ${targetProject.name}.")
                }
            }
        }
    }

    fun importQuickOpenFileToNewProject(
        onImported: (projectId: String, relativePath: String) -> Unit
    ) {
        val quickFile = _uiState.value.quickOpenFile ?: return
        val liveContent = _uiState.value.openTabs
            .firstOrNull { it.relativePath == quickFile.fileName }
            ?.content
            ?: return
        viewModelScope.launch {
            val created = withContext(Dispatchers.IO) {
                runCatching {
                    val baseName = quickFile.fileName.substringBeforeLast('.')
                        .ifBlank { "Quick Open Project" }
                    val template = ExternalFileIntentHandler.inferTemplateForExtension(quickFile.extension)
                    projectsRepository.createLocalProjectWithFiles(
                        name = baseName,
                        template = template,
                        files = mapOf(quickFile.fileName to liveContent)
                    )
                }
            }
            created.onSuccess { project ->
                _uiState.update {
                    it.copy(
                        quickOpenFile = null,
                        statusMessage = "Created project ${project.name} from ${quickFile.fileName}"
                    )
                }
                onImported(project.id, quickFile.fileName)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusMessage = err.message ?: "Could not create project from ${quickFile.fileName}.")
                }
            }
        }
    }

    private fun resolveNonCollidingFileName(projectDir: File, desiredName: String): String {
        val base = desiredName.substringBeforeLast('.', desiredName)
        val ext = desiredName.substringAfterLast('.', "")
        var candidate = desiredName
        var counter = 2
        while (File(projectDir, candidate).exists() && counter <= 99) {
            candidate = if (ext.isNotEmpty()) "${base}_${counter}.$ext" else "${base}_${counter}"
            counter++
        }
        return candidate
    }

    fun consumePendingJump() {
        _uiState.update { it.copy(pendingJump = null) }
    }

    fun selectTab(relativePath: String) = fileOperationsCoordinator.selectTab(relativePath)

    fun closeTab(relativePath: String) = fileOperationsCoordinator.closeTab(relativePath)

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
                    fileOperationsCoordinator.removeTabImmediate(prompt.relativePath)
                }
            }
            is UnsavedChangesPrompt.RunBuild -> {
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                runCoordinator.executeRunAndBuild(saveDirtyTabsFirst = true, runScope = prompt.scope)
            }
            is UnsavedChangesPrompt.SwitchWorkspace -> {
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                viewModelScope.launch {
                    val savedAll = fileOperationsCoordinator.persistDirtyTabs(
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
                    fileOperationsCoordinator.loadWorkspaceFromDisk(prompt.targetProject)
                }
            }
        }
    }

    fun confirmUnsavedPromptDiscard() {
        when (val prompt = _uiState.value.unsavedChangesPrompt) {
            UnsavedChangesPrompt.None -> return
            is UnsavedChangesPrompt.CloseTab -> {
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                fileOperationsCoordinator.removeTabImmediate(prompt.relativePath)
            }
            is UnsavedChangesPrompt.RunBuild -> {
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                runCoordinator.executeRunAndBuild(saveDirtyTabsFirst = false, runScope = prompt.scope)
            }
            is UnsavedChangesPrompt.SwitchWorkspace -> {
                _uiState.update { it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.None) }
                cancelAllWorkspaceJobs()
                viewModelScope.launch {
                    loadedProjectId = prompt.targetProject.id
                    fileOperationsCoordinator.loadWorkspaceFromDisk(prompt.targetProject)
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
            fileOperationsCoordinator.cancelAutoSave(tabKey)
        }

        scheduleLiveAnalysis(projectId, tabKey, newText)
        if (_uiState.value.activeTabPath == tabKey) {
            fileOperationsCoordinator.refreshActiveFileGitDiff()
            scheduleAiGhostCompletion(projectId, tabKey, newText)
        }
        if (_uiState.value.settings.autoSave && !becameClean) {
            fileOperationsCoordinator.scheduleAutoSave(projectId, tabKey, newText)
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
            fileOperationsCoordinator.cancelAutoSave(tabKey)
        } else if (_uiState.value.settings.autoSave) {
            fileOperationsCoordinator.scheduleAutoSave(projectId, tabKey, formatted)
        }
        scheduleLiveAnalysis(projectId, tabKey, formatted)
        fileOperationsCoordinator.refreshActiveFileGitDiff()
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

    fun saveActiveFile() = fileOperationsCoordinator.saveActiveFile()

    fun flushDirtyEditsSilently() = fileOperationsCoordinator.flushDirtyEditsSilently()

    // --- Search & Replace in Project ---

    fun openWorkspaceSearch() = fileOperationsCoordinator.openWorkspaceSearch()

    fun dismissWorkspaceSearch() = fileOperationsCoordinator.dismissWorkspaceSearch()

    fun onWorkspaceSearchQueryChanged(query: String) = fileOperationsCoordinator.onWorkspaceSearchQueryChanged(query)

    fun onWorkspaceReplaceTextChanged(replacement: String) =
        fileOperationsCoordinator.onWorkspaceReplaceTextChanged(replacement)

    fun toggleWorkspaceSearchCase() = fileOperationsCoordinator.toggleWorkspaceSearchCase()

    fun toggleWorkspaceSearchRegex() = fileOperationsCoordinator.toggleWorkspaceSearchRegex()

    fun toggleWorkspaceSearchReplace() = fileOperationsCoordinator.toggleWorkspaceSearchReplace()

    fun replaceAllInWorkspace() = fileOperationsCoordinator.replaceAllInWorkspace()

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

    private fun cancelAllWorkspaceJobs() {
        diagnosticsJob?.cancel()
        diagnosticsJob = null
        workspaceAnalysisJob?.cancel()
        workspaceAnalysisJob = null
        aiGhostJob?.cancel()
        aiGhostJob = null
        fileOperationsCoordinator.cancelJobs()
        terminalCoordinator.cancelJobs()
        runCoordinator.cancelJobs()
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

    fun setSurfaceMode(mode: WeaveSurfaceMode) = fileOperationsCoordinator.setSurfaceMode(mode)

    fun toggleFilesSearch(active: Boolean) = fileOperationsCoordinator.toggleFilesSearch(active)

    fun onFilesSearchQueryChanged(query: String) = fileOperationsCoordinator.onFilesSearchQueryChanged(query)

    fun toggleFolderCollapsed(relativePath: String) = fileOperationsCoordinator.toggleFolderCollapsed(relativePath)

    fun openNewFileDialog() = fileOperationsCoordinator.openNewFileDialog()

    fun openNewFolderDialog() = fileOperationsCoordinator.openNewFolderDialog()

    fun openRenameDialog(relativePath: String) = fileOperationsCoordinator.openRenameDialog(relativePath)

    fun openDeleteEntryDialog(relativePath: String) = fileOperationsCoordinator.openDeleteEntryDialog(relativePath)

    fun updateFilesDialogInput(input: String) = fileOperationsCoordinator.updateFilesDialogInput(input)

    fun dismissFilesDialog() = fileOperationsCoordinator.dismissFilesDialog()

    fun createFileFromStarterTemplate(starter: PracticalStarterTemplate) =
        fileOperationsCoordinator.createFileFromStarterTemplate(starter)

    fun submitFilesDialog() = fileOperationsCoordinator.submitFilesDialog()

    // --- Terminal & Logs Sheet ---

    fun openTerminal(tab: WeaveTerminalTab = WeaveTerminalTab.LOCAL_SHELL) =
        terminalCoordinator.openTerminal(tab)

    fun dismissTerminal() = terminalCoordinator.dismissTerminal()

    fun selectTerminalTab(tab: WeaveTerminalTab) = terminalCoordinator.selectTerminalTab(tab)

    fun onShellInputChanged(input: String) = terminalCoordinator.onShellInputChanged(input)

    fun submitShellCommand() = terminalCoordinator.submitShellCommand()

    fun runTerminalQuickCommand(command: String) = terminalCoordinator.runTerminalQuickCommand(command)

    fun saveCurrentInputAsPreset() = terminalCoordinator.saveCurrentInputAsPreset()

    fun setTerminalFontSize(sizeSp: Int) = terminalCoordinator.setTerminalFontSize(sizeSp)

    // --- Run & Build Sheet ---

    fun startRunAndBuild(scope: RunExecutionScope = RunExecutionScope.WHOLE_PROJECT) =
        runCoordinator.startRunAndBuild(scope)

    fun stopRunAndBuild() = runCoordinator.stopRunAndBuild()

    fun onInteractiveInputChanged(value: String) = runCoordinator.onInteractiveInputChanged(value)

    fun submitInteractiveInput() = runCoordinator.submitInteractiveInput()

    fun selectRunBuildTab(tab: RunBuildTab) = runCoordinator.selectRunBuildTab(tab)

    fun onRunStdinChanged(value: String) = runCoordinator.onRunStdinChanged(value)

    fun dismissRunBuildSheet() = runCoordinator.dismissRunBuildSheet()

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
    }
}
