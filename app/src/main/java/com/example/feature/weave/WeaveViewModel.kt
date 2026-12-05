package com.example.feature.weave

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.data.preferences.SettingsRepository
import com.example.core.data.runtime.AndroidBuildOutcome
import com.example.core.data.runtime.ExecutionRuntimeManager
import com.example.core.data.runtime.TermuxExecutionResult
import com.example.core.data.workspace.WorkspaceFileManager
import com.example.core.data.workspace.WorkspaceFileNode
import com.example.core.di.WorkspaceFileChangeEvent
import com.example.feature.projects.LanguageTemplate
import com.example.feature.projects.ProjectsRepository
import com.example.feature.projects.WorkspaceProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WeaveViewModel(
    private val projectsRepository: ProjectsRepository,
    private val workspaceFileManager: WorkspaceFileManager,
    private val settingsRepository: SettingsRepository,
    private val workspaceFileChanges: SharedFlow<WorkspaceFileChangeEvent>,
    private val executionRuntimeManager: ExecutionRuntimeManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(WeaveUiState())
    val uiState: StateFlow<WeaveUiState> = _uiState.asStateFlow()

    private var autoSaveJob: Job? = null
    private var diagnosticsJob: Job? = null
    private var runBuildJob: Job? = null
    private var loadedProjectId: String? = null

    init {
        observeActiveWorkspace()
        observeExternalWorkspaceChanges()
    }

    private fun observeExternalWorkspaceChanges() {
        viewModelScope.launch {
            workspaceFileChanges.collect { event ->
                val project = _uiState.value.activeProject ?: return@collect
                if (project.workspacePath != event.workspacePath) return@collect

                val updatedNodes = runCatching {
                    workspaceFileManager.listWorkspaceTree(project.workspacePath)
                }.getOrDefault(_uiState.value.fileTree)

                val reloadedContent = runCatching {
                    workspaceFileManager.readFileText(project.workspacePath, event.relativePath)
                }.getOrNull()

                var updatedTabs = _uiState.value.openTabs
                if (reloadedContent != null) {
                    val hasTab = updatedTabs.any { it.relativePath == event.relativePath }
                    updatedTabs = if (hasTab) {
                        updatedTabs.map { tab ->
                            if (tab.relativePath == event.relativePath) {
                                tab.copy(content = reloadedContent, isDirty = false)
                            } else {
                                tab
                            }
                        }
                    } else {
                        updatedTabs
                    }
                }

                _uiState.update { state ->
                    state.copy(
                        fileTree = updatedNodes,
                        openTabs = updatedTabs,
                        statusMessage = "Reloaded ${event.relativePath.substringAfterLast('/')} from Core patch"
                    )
                }

                refreshWorkspaceAnalysis(project.workspacePath, updatedNodes, updatedTabs)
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

                if (project == null) {
                    loadedProjectId = null
                    _uiState.update {
                        it.copy(
                            activeProject = null,
                            fileTree = emptyList(),
                            openTabs = emptyList(),
                            activeTabPath = null,
                            diagnostics = emptyList(),
                            symbols = emptyList(),
                            findReplace = FindReplaceState()
                        )
                    }
                } else if (project.id != loadedProjectId ||
                    _uiState.value.activeProject?.workspacePath != project.workspacePath
                ) {
                    loadedProjectId = project.id
                    loadWorkspaceFromDisk(project)
                } else {
                    _uiState.update { it.copy(activeProject = project) }
                }
            }
        }
    }

    private suspend fun loadWorkspaceFromDisk(project: WorkspaceProject) {
        val nodes = runCatching {
            workspaceFileManager.listWorkspaceTree(project.workspacePath)
        }.getOrDefault(emptyList())

        val primaryFile = pickPrimaryFile(nodes, project.template)
        val initialTabs = if (primaryFile != null) {
            val content = runCatching {
                workspaceFileManager.readFileText(project.workspacePath, primaryFile.relativePath)
            }.getOrDefault("")
            listOf(
                OpenEditorTab(
                    relativePath = primaryFile.relativePath,
                    fileName = primaryFile.name,
                    content = content,
                    isDirty = false
                )
            )
        } else {
            emptyList()
        }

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
                activeTabPath = primaryFile?.relativePath,
                pendingJump = null,
                findReplace = FindReplaceState(),
                shellHistory = initialShell,
                runBuild = RunBuildState()
            )
        }

        refreshWorkspaceAnalysis(project.workspacePath, nodes, initialTabs)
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
            LanguageTemplate.PYTHON -> "main.py"
            LanguageTemplate.WEB -> "index.html"
        }
        return files.firstOrNull { it.name.equals(preferredName, ignoreCase = true) }
            ?: files.firstOrNull { !it.name.equals("README.md", ignoreCase = true) }
            ?: files.first()
    }

    // --- Editor, Tabs, Cursor & Jumps ---

    fun openFile(relativePath: String, targetLine: Int? = null, targetColumn: Int = 1) {
        val project = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            val existing = _uiState.value.openTabs.firstOrNull { it.relativePath == relativePath }
            val jump = targetLine?.let {
                JumpToLineRequest(filePath = relativePath, line = it, column = targetColumn)
            }
            if (existing != null) {
                _uiState.update { state ->
                    state.copy(
                        surfaceMode = WeaveSurfaceMode.EDITOR,
                        activeTabPath = relativePath,
                        pendingJump = jump,
                        terminalVisible = false,
                        commandsVisible = false
                    )
                }
                return@launch
            }

            runCatching {
                workspaceFileManager.readFileText(project.workspacePath, relativePath)
            }.onSuccess { text ->
                val fileName = relativePath.substringAfterLast('/')
                val newTab = OpenEditorTab(
                    relativePath = relativePath,
                    fileName = fileName,
                    content = text,
                    isDirty = false,
                    cursorLine = targetLine ?: 1,
                    cursorColumn = targetColumn
                )
                _uiState.update { state ->
                    state.copy(
                        surfaceMode = WeaveSurfaceMode.EDITOR,
                        openTabs = state.openTabs + newTab,
                        activeTabPath = relativePath,
                        pendingJump = jump,
                        terminalVisible = false,
                        commandsVisible = false
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(statusMessage = error.message ?: "Unable to open $relativePath")
                }
            }
        }
    }

    fun consumePendingJump() {
        _uiState.update { it.copy(pendingJump = null) }
    }

    fun selectTab(relativePath: String) {
        _uiState.update {
            it.copy(
                activeTabPath = relativePath,
                surfaceMode = WeaveSurfaceMode.EDITOR
            )
        }
    }

    fun closeTab(relativePath: String) {
        _uiState.update { state ->
            val remaining = state.openTabs.filterNot { it.relativePath == relativePath }
            val nextActive = if (state.activeTabPath == relativePath) {
                remaining.lastOrNull()?.relativePath
            } else {
                state.activeTabPath
            }
            state.copy(
                openTabs = remaining,
                activeTabPath = nextActive
            )
        }
    }

    fun onEditorTextChanged(newText: String) {
        val currentTab = _uiState.value.activeTab ?: return
        if (newText == currentTab.content) return

        val updatedTabs = _uiState.value.openTabs.map { tab ->
            if (tab.relativePath == currentTab.relativePath) {
                tab.copy(content = newText, isDirty = true)
            } else {
                tab
            }
        }
        _uiState.update { it.copy(openTabs = updatedTabs) }

        scheduleLiveAnalysis(currentTab.relativePath, newText)
        if (_uiState.value.settings.autoSave) {
            scheduleAutoSave(currentTab.relativePath, newText)
        }
    }

    fun onCursorPositionChanged(line: Int, column: Int) {
        val activePath = _uiState.value.activeTab?.relativePath ?: return
        _uiState.update { state ->
            val current = state.openTabs.firstOrNull { it.relativePath == activePath } ?: return@update state
            if (current.cursorLine == line && current.cursorColumn == column) return@update state
            state.copy(
                openTabs = state.openTabs.map { tab ->
                    if (tab.relativePath == activePath) {
                        tab.copy(cursorLine = line, cursorColumn = column)
                    } else {
                        tab
                    }
                }
            )
        }
    }

    fun saveActiveFile() {
        val project = _uiState.value.activeProject ?: return
        val tab = _uiState.value.activeTab ?: return
        autoSaveJob?.cancel()
        viewModelScope.launch {
            runCatching {
                workspaceFileManager.writeFileText(
                    projectPath = project.workspacePath,
                    relativePath = tab.relativePath,
                    content = tab.content
                )
            }.onSuccess {
                _uiState.update { state ->
                    state.copy(
                        openTabs = state.openTabs.map {
                            if (it.relativePath == tab.relativePath) it.copy(isDirty = false) else it
                        },
                        statusMessage = "Saved ${tab.fileName}"
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(statusMessage = error.message ?: "Failed to save ${tab.fileName}")
                }
            }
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

    private fun scheduleAutoSave(relativePath: String, content: String) {
        val project = _uiState.value.activeProject ?: return
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(650L)
            runCatching {
                workspaceFileManager.writeFileText(project.workspacePath, relativePath, content)
            }.onSuccess {
                _uiState.update { state ->
                    state.copy(
                        openTabs = state.openTabs.map {
                            if (it.relativePath == relativePath && it.content == content) {
                                it.copy(isDirty = false)
                            } else {
                                it
                            }
                        }
                    )
                }
            }
        }
    }

    private fun scheduleLiveAnalysis(relativePath: String, content: String) {
        diagnosticsJob?.cancel()
        diagnosticsJob = viewModelScope.launch {
            delay(200L)
            val (fileDiagnostics, fileSymbols) = withContext(Dispatchers.Default) {
                CodeDiagnosticsEngine.analyze(relativePath, content) to
                    CodeDiagnosticsEngine.extractSymbols(relativePath, content)
            }
            _uiState.update { state ->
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
        projectPath: String,
        nodes: List<WorkspaceFileNode>,
        openTabs: List<OpenEditorTab>
    ) {
        viewModelScope.launch {
            val openMap = openTabs.associateBy { it.relativePath }
            val (allDiagnostics, allSymbols) = withContext(Dispatchers.Default) {
                val diagList = mutableListOf<CodeDiagnostic>()
                val symbolList = mutableListOf<CodeSymbol>()
                nodes.filterNot { it.isDirectory }.forEach { node ->
                    val content = openMap[node.relativePath]?.content
                        ?: runCatching {
                            workspaceFileManager.readFileText(projectPath, node.relativePath)
                        }.getOrNull()
                        ?: return@forEach
                    diagList += CodeDiagnosticsEngine.analyze(node.relativePath, content)
                    symbolList += CodeDiagnosticsEngine.extractSymbols(node.relativePath, content)
                }
                diagList to symbolList
            }
            _uiState.update {
                it.copy(
                    diagnostics = allDiagnostics,
                    symbols = allSymbols
                )
            }
        }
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

    fun submitFilesDialog() {
        val project = _uiState.value.activeProject ?: return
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
                    runCatching {
                        val created = workspaceFileManager.createWorkspaceFile(project.workspacePath, input)
                        val refreshedTree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        created to refreshedTree
                    }.onSuccess { (created, tree) ->
                        _uiState.update {
                            it.copy(
                                fileTree = tree,
                                filesDialog = FilesDialogState.None,
                                statusMessage = "Created ${created.name}"
                            )
                        }
                        openFile(created.relativePath)
                    }.onFailure { error ->
                        _uiState.update {
                            it.copy(filesDialog = dialog.copy(error = error.message ?: "Unable to create file."))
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
                    runCatching {
                        val created = workspaceFileManager.createWorkspaceFolder(project.workspacePath, input)
                        val refreshedTree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        created to refreshedTree
                    }.onSuccess { (created, tree) ->
                        _uiState.update {
                            it.copy(
                                fileTree = tree,
                                filesDialog = FilesDialogState.None,
                                statusMessage = "Created folder ${created.name}"
                            )
                        }
                    }.onFailure { error ->
                        _uiState.update {
                            it.copy(filesDialog = dialog.copy(error = error.message ?: "Unable to create folder."))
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
                viewModelScope.launch {
                    runCatching {
                        val newRelPath = workspaceFileManager.renameWorkspaceEntry(
                            project.workspacePath,
                            dialog.relativePath,
                            newName
                        )
                        val refreshedTree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        newRelPath to refreshedTree
                    }.onSuccess { (newRelPath, tree) ->
                        _uiState.update { state ->
                            val updatedTabs = state.openTabs.map { tab ->
                                if (tab.relativePath == dialog.relativePath) {
                                    tab.copy(
                                        relativePath = newRelPath,
                                        fileName = newRelPath.substringAfterLast('/')
                                    )
                                } else {
                                    tab
                                }
                            }
                            state.copy(
                                fileTree = tree,
                                openTabs = updatedTabs,
                                activeTabPath = if (state.activeTabPath == dialog.relativePath) newRelPath else state.activeTabPath,
                                filesDialog = FilesDialogState.None,
                                statusMessage = "Renamed to $newName"
                            )
                        }
                        refreshWorkspaceAnalysis(project.workspacePath, tree, _uiState.value.openTabs)
                    }.onFailure { error ->
                        _uiState.update {
                            it.copy(filesDialog = dialog.copy(error = error.message ?: "Rename failed."))
                        }
                    }
                }
            }

            is FilesDialogState.ConfirmDelete -> {
                viewModelScope.launch {
                    runCatching {
                        workspaceFileManager.deleteWorkspaceEntry(project.workspacePath, dialog.relativePath)
                        workspaceFileManager.listWorkspaceTree(project.workspacePath)
                    }.onSuccess { tree ->
                        _uiState.update { state ->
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
                        refreshWorkspaceAnalysis(project.workspacePath, tree, _uiState.value.openTabs)
                    }.onFailure { error ->
                        _uiState.update {
                            it.copy(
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
            val outputLines: List<TerminalLine> = when (cmd) {
                "clear" -> {
                    _uiState.update { it.copy(shellHistory = emptyList()) }
                    return@launch
                }

                "help" -> listOf(
                    TerminalLine("Available sandboxed workspace commands:"),
                    TerminalLine("  ls            List workspace files"),
                    TerminalLine("  pwd           Print active workspace directory"),
                    TerminalLine("  cat <file>    Display file contents"),
                    TerminalLine("  touch <file>  Create a new file"),
                    TerminalLine("  mkdir <dir>   Create a new folder"),
                    TerminalLine("  wc <file>     Count lines, words, and chars"),
                    TerminalLine("  find <text>   Search file names"),
                    TerminalLine("  check         Run static workspace diagnostics"),
                    TerminalLine("  termux <cmd>  Forward command to Termux RUN_COMMAND bridge"),
                    TerminalLine("  clear         Clear terminal output")
                )

                "pwd" -> listOf(TerminalLine(project.workspacePath))

                "ls" -> {
                    val tree = runCatching {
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
                        runCatching {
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
                        runCatching {
                            val created = workspaceFileManager.createWorkspaceFile(project.workspacePath, arg)
                            val tree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                            _uiState.update { it.copy(fileTree = tree) }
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
                        runCatching {
                            val created = workspaceFileManager.createWorkspaceFolder(project.workspacePath, arg)
                            val tree = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                            _uiState.update { it.copy(fileTree = tree) }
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
                        runCatching {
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
                    refreshWorkspaceAnalysis(project.workspacePath, tree, _uiState.value.openTabs)
                    delay(120L)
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
                                    jumpLine = d.line
                                )
                            }
                    }
                }

                "termux" -> {
                    if (arg.isEmpty()) {
                        listOf(TerminalLine("Usage: termux <shell-command>", isError = true))
                    } else {
                        when (val exec = executionRuntimeManager.executeViaTermux(arg, project.workspacePath)) {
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
                    }
                }

                else -> listOf(
                    TerminalLine("Unknown command '$cmd'. Type 'help' or prefix with 'termux <cmd>'.", isError = true)
                )
            }

            _uiState.update { state ->
                state.copy(shellHistory = (state.shellHistory + outputLines).takeLast(160))
            }
        }
    }

    // --- Run & Build Sheet ---

    fun startRunAndBuild() {
        val project = _uiState.value.activeProject ?: return
        runBuildJob?.cancel()

        runBuildJob = viewModelScope.launch {
            _uiState.value.openTabs.filter { it.isDirty }.forEach { tab ->
                runCatching {
                    workspaceFileManager.writeFileText(
                        project.workspacePath,
                        tab.relativePath,
                        tab.content
                    )
                }
            }
            _uiState.update { state ->
                state.copy(
                    openTabs = state.openTabs.map { it.copy(isDirty = false) },
                    runBuild = RunBuildState(
                        visible = true,
                        activeTab = RunBuildTab.CONSOLE_OUTPUT,
                        status = RunBuildStatus.RUNNING,
                        elapsedSeconds = 0,
                        progressFraction = 0.25f,
                        logs = listOf(
                            TerminalLine(text = "$ codevean check --workspace ${project.name}", isCommand = true),
                            TerminalLine(text = "> Scanning workspace directory on disk...")
                        )
                    )
                )
            }

            val startMs = System.currentTimeMillis()
            val tree = runCatching {
                workspaceFileManager.listWorkspaceTree(project.workspacePath)
            }.getOrDefault(emptyList())
            val files = tree.filterNot { it.isDirectory }

            _uiState.update { state ->
                state.copy(
                    fileTree = tree,
                    runBuild = state.runBuild.copy(
                        progressFraction = 0.6f,
                        elapsedSeconds = ((System.currentTimeMillis() - startMs) / 1000L).toInt(),
                        logs = state.runBuild.logs + TerminalLine("> Found ${files.size} workspace file(s); running static analyzer...")
                    )
                )
            }

            val (diagnostics, symbols) = withContext(Dispatchers.Default) {
                val diagList = mutableListOf<CodeDiagnostic>()
                val symList = mutableListOf<CodeSymbol>()
                files.forEach { node ->
                    val content = runCatching {
                        workspaceFileManager.readFileText(project.workspacePath, node.relativePath)
                    }.getOrNull() ?: return@forEach
                    diagList += CodeDiagnosticsEngine.analyze(node.relativePath, content)
                    symList += CodeDiagnosticsEngine.extractSymbols(node.relativePath, content)
                }
                diagList to symList
            }

            val elapsedStaticSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)

            if (diagnostics.isNotEmpty()) {
                val errorLogs = buildList {
                    add(TerminalLine("✗ Static check found ${diagnostics.size} error(s):", isError = true))
                    diagnostics.forEach { d ->
                        add(
                            TerminalLine(
                                text = "  ${d.filePath}:${d.line}:${d.column}  ${d.message}",
                                isError = true,
                                jumpFilePath = d.filePath,
                                jumpLine = d.line
                            )
                        )
                    }
                }
                _uiState.update { state ->
                    state.copy(
                        diagnostics = diagnostics,
                        symbols = symbols,
                        runBuild = state.runBuild.copy(
                            status = RunBuildStatus.FAILED,
                            elapsedSeconds = elapsedStaticSec,
                            progressFraction = 1f,
                            logs = state.runBuild.logs + errorLogs,
                            filesCheckedCount = files.size,
                            activeTab = RunBuildTab.CONSOLE_OUTPUT
                        )
                    )
                }
                return@launch
            }

            _uiState.update { state ->
                state.copy(
                    diagnostics = diagnostics,
                    symbols = symbols,
                    runBuild = state.runBuild.copy(
                        progressFraction = 0.72f,
                        filesCheckedCount = files.size,
                        logs = state.runBuild.logs + TerminalLine(
                            text = "✓ Static syntax check passed (${files.size} files, 0 errors).",
                            isSuccess = true
                        )
                    )
                )
            }

            when (project.template) {
                LanguageTemplate.WEB -> {
                    val webHandle = executionRuntimeManager.resolveWebPreview(project)
                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                    _uiState.update { state ->
                        state.copy(
                            runBuild = state.runBuild.copy(
                                status = RunBuildStatus.PASSED,
                                elapsedSeconds = elapsedSec,
                                progressFraction = 1f,
                                webPreviewHtml = webHandle?.htmlContent,
                                webPreviewBaseUrl = webHandle?.baseUrl,
                                logs = state.runBuild.logs + TerminalLine(
                                    text = if (webHandle != null) {
                                        "✓ Live Web preview ready — open the Live Preview tab."
                                    } else {
                                        "No index.html found in workspace root."
                                    },
                                    isSuccess = webHandle != null
                                ),
                                activeTab = if (webHandle != null) RunBuildTab.LIVE_PREVIEW else RunBuildTab.CONSOLE_OUTPUT
                            )
                        )
                    }
                }

                LanguageTemplate.KOTLIN_ANDROID -> {
                    val outcome = executionRuntimeManager.runAndroidCloudBuild(
                        project = project,
                        onLog = { text, isError, isSuccess ->
                            val sec = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                            _uiState.update { state ->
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
                                state.copy(runBuild = state.runBuild.copy(progressFraction = progress))
                            }
                        }
                    )

                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                    when (outcome) {
                        is AndroidBuildOutcome.ApkReady -> {
                            val meta = outcome.metadata
                            _uiState.update { state ->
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

                        is AndroidBuildOutcome.BuildFailed -> {
                            _uiState.update { state ->
                                state.copy(
                                    runBuild = state.runBuild.copy(
                                        status = RunBuildStatus.FAILED,
                                        elapsedSeconds = elapsedSec,
                                        progressFraction = 1f,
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

                LanguageTemplate.PYTHON, LanguageTemplate.C -> {
                    val runCmd = if (project.template == LanguageTemplate.PYTHON) {
                        "python3 main.py"
                    } else {
                        "clang main.c -o main && ./main"
                    }
                    if (executionRuntimeManager.isTermuxInstalled() &&
                        executionRuntimeManager.hasTermuxRunCommandPermission()
                    ) {
                        _uiState.update { state ->
                            state.copy(
                                runBuild = state.runBuild.copy(
                                    logs = state.runBuild.logs + TerminalLine("$ $runCmd (via Termux)", isCommand = true)
                                )
                            )
                        }
                        val exec = executionRuntimeManager.executeViaTermux(runCmd, project.workspacePath)
                        val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                        val extraLogs = when (exec) {
                            is TermuxExecutionResult.Completed -> buildList {
                                if (exec.stdout.isNotBlank()) exec.stdout.lines().take(50).forEach { add(TerminalLine(it)) }
                                if (exec.stderr.isNotBlank()) exec.stderr.lines().take(25).forEach { add(TerminalLine(it, isError = true)) }
                                add(
                                    TerminalLine(
                                        text = if (exec.exitCode == 0) "✓ Termux execution finished (exit 0)." else "✗ Termux exited with code ${exec.exitCode}.",
                                        isSuccess = exec.exitCode == 0,
                                        isError = exec.exitCode != 0
                                    )
                                )
                            }
                            is TermuxExecutionResult.NotInstalled -> listOf(TerminalLine(exec.message, isError = true))
                            is TermuxExecutionResult.PermissionMissing -> listOf(TerminalLine(exec.message, isError = true))
                            is TermuxExecutionResult.Failure -> listOf(TerminalLine(exec.message, isError = true))
                        }
                        val failed = exec !is TermuxExecutionResult.Completed || exec.exitCode != 0
                        _uiState.update { state ->
                            state.copy(
                                runBuild = state.runBuild.copy(
                                    status = if (failed) RunBuildStatus.FAILED else RunBuildStatus.PASSED,
                                    elapsedSeconds = elapsedSec,
                                    progressFraction = 1f,
                                    logs = state.runBuild.logs + extraLogs
                                )
                            )
                        }
                    } else {
                        val tip = if (!executionRuntimeManager.isTermuxInstalled()) {
                            "Local static check passed. Install Termux or use GitHub Codespaces Cloud Shell in Tools to execute ${project.template.label} natively."
                        } else {
                            ExecutionRuntimeManager.TERMUX_SETUP_TIP
                        }
                        val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                        _uiState.update { state ->
                            state.copy(
                                runBuild = state.runBuild.copy(
                                    status = RunBuildStatus.PASSED,
                                    elapsedSeconds = elapsedSec,
                                    progressFraction = 1f,
                                    runtimeNotice = tip,
                                    logs = state.runBuild.logs + TerminalLine(text = "Note: $tip")
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    fun stopRunAndBuild() {
        runBuildJob?.cancel()
        _uiState.update { state ->
            state.copy(
                runBuild = state.runBuild.copy(
                    status = RunBuildStatus.IDLE,
                    logs = state.runBuild.logs + TerminalLine("Check cancelled by user.", isError = true)
                )
            )
        }
    }

    fun selectRunBuildTab(tab: RunBuildTab) {
        _uiState.update { it.copy(runBuild = it.runBuild.copy(activeTab = tab)) }
    }

    fun dismissRunBuildSheet() {
        _uiState.update { it.copy(runBuild = it.runBuild.copy(visible = false)) }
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
        when (item) {
            is QuickAccessItem.FileItem -> openFile(item.relativePath)
            is QuickAccessItem.SymbolItem -> openFile(item.filePath, item.line)
            is QuickAccessItem.ActionItem -> {
                dismissCommandsPalette()
                when (item.actionId) {
                    WeaveCommandAction.SAVE_FILE -> saveActiveFile()
                    WeaveCommandAction.FIND_IN_FILE -> {
                        setSurfaceMode(WeaveSurfaceMode.EDITOR)
                        toggleFindReplace(true)
                    }
                    WeaveCommandAction.OPEN_FILES -> setSurfaceMode(WeaveSurfaceMode.FILES)
                    WeaveCommandAction.OPEN_TERMINAL -> openTerminal(WeaveTerminalTab.LOCAL_SHELL)
                    WeaveCommandAction.RUN_WORKSPACE_CHECK -> startRunAndBuild()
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
                    id = "sym:${sym.filePath}:${sym.line}:${sym.name}",
                    title = sym.name,
                    subtitle = "${sym.filePath}:${sym.line} · Symbol",
                    filePath = sym.filePath,
                    line = sym.line
                )
            }
        }

        if (state.commandsFilter == CommandFilter.ALL || state.commandsFilter == CommandFilter.COMMANDS) {
            items += listOf(
                QuickAccessItem.ActionItem(
                    id = "cmd:find",
                    title = "Find & replace in file",
                    subtitle = "Editor · Search active buffer",
                    actionId = WeaveCommandAction.FIND_IN_FILE
                ),
                QuickAccessItem.ActionItem(
                    id = "cmd:run",
                    title = "Run workspace check",
                    subtitle = "Weave · Static check & preview",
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

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    class Factory(
        private val projectsRepository: ProjectsRepository,
        private val workspaceFileManager: WorkspaceFileManager,
        private val settingsRepository: SettingsRepository,
        private val workspaceFileChanges: SharedFlow<WorkspaceFileChangeEvent>,
        private val executionRuntimeManager: ExecutionRuntimeManager
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(WeaveViewModel::class.java)) {
                return WeaveViewModel(
                    projectsRepository = projectsRepository,
                    workspaceFileManager = workspaceFileManager,
                    settingsRepository = settingsRepository,
                    workspaceFileChanges = workspaceFileChanges,
                    executionRuntimeManager = executionRuntimeManager
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
