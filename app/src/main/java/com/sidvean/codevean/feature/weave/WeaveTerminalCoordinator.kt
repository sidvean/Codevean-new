package com.sidvean.codevean.feature.weave

import com.sidvean.codevean.core.data.local.TerminalCommandDao
import com.sidvean.codevean.core.data.local.TerminalCommandEntity
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.runtime.CustomRunnerResult
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.TermuxExecutionResult
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileNode
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.projects.WorkspaceProject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal class WeaveTerminalCoordinator(
    private val workspaceFileManager: WorkspaceFileManager,
    private val settingsRepository: SettingsRepository,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val terminalCommandDao: TerminalCommandDao,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<WeaveUiState>,
    private val onRefreshWorkspaceAnalysis: (
        expectedProjectId: String,
        projectPath: String,
        nodes: List<WorkspaceFileNode>,
        openTabs: List<OpenEditorTab>
    ) -> Job
) {
    private var terminalCommandsJob: Job? = null

    fun observeProjectTerminalCommands(projectId: String) {
        terminalCommandsJob?.cancel()
        terminalCommandsJob = scope.launch {
            terminalCommandDao.observeByProject(projectId).collect { entities ->
                val pinned = entities.filter { it.isPinned }.map { it.command }
                val recents = entities.filterNot { it.isPinned }.map { it.command }.distinct().take(8)
                val defaultPresets = listOf(
                    "ls",
                    "check",
                    "clang main.c -o /tmp/a.out && /tmp/a.out",
                    "python3 main.py"
                )
                uiState.update { state ->
                    if (state.activeProject?.id != projectId) return@update state
                    state.copy(
                        terminalPresets = (pinned + defaultPresets).distinct(),
                        recentTerminalCommands = recents
                    )
                }
            }
        }
    }

    fun cancelJobs() {
        terminalCommandsJob?.cancel()
        terminalCommandsJob = null
    }

    fun openTerminal(tab: WeaveTerminalTab = WeaveTerminalTab.LOCAL_SHELL) {
        uiState.update {
            it.copy(
                terminalVisible = true,
                terminalTab = tab
            )
        }
    }

    fun dismissTerminal() {
        uiState.update { it.copy(terminalVisible = false) }
    }

    fun selectTerminalTab(tab: WeaveTerminalTab) {
        uiState.update { it.copy(terminalTab = tab) }
    }

    fun onShellInputChanged(input: String) {
        uiState.update { it.copy(shellInput = input) }
    }

    fun submitShellCommand() {
        val raw = uiState.value.shellInput.trim()
        if (raw.isEmpty()) return
        val project = uiState.value.activeProject ?: return
        val expectedProjectId = project.id

        uiState.update { state ->
            state.copy(
                shellInput = "",
                shellHistory = state.shellHistory + TerminalLine(text = "$ $raw", isCommand = true)
            )
        }

        val parts = raw.split(Regex("\\s+"))
        val cmd = parts.first().lowercase()
        val arg = raw.substringAfter(' ', "").trim()

        scope.launch {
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
                    uiState.update { state ->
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
                    TerminalLine("  clang / g++ / java / python3 / node  Run via active runtime or Termux bridge"),
                    TerminalLine("  termux <cmd>  Forward command to Termux RUN_COMMAND bridge"),
                    TerminalLine("  clear         Clear terminal output")
                )

                "cloud", "codespace", "codespaces" -> {
                    uiState.update { state ->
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
                            uiState.update { state ->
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
                            uiState.update { state ->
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
                    val matches = uiState.value.fileTree.filter {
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
                    onRefreshWorkspaceAnalysis(expectedProjectId, project.workspacePath, tree, uiState.value.openTabs).join()
                    val issues = uiState.value.diagnostics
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

            uiState.update { state ->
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
        val customRunnerUrl = uiState.value.settings.customRunnerUrl.trim()
            .ifEmpty { executionRuntimeManager.getConfiguredCustomRunnerUrl() }
        if (customRunnerUrl.isNotBlank() || executionRuntimeManager.isBuiltInOfflineAvailable(languageKey)) {
            fun String.matchesExt(): Boolean = extensions.any { ext -> endsWith(ext, ignoreCase = true) }
            val requestedFile = parts.drop(1)
                .map { it.trim('"', '\'') }
                .firstOrNull { !it.startsWith("-") && it.matchesExt() }
                ?: uiState.value.activeTab?.relativePath?.takeIf { it.matchesExt() }
                ?: defaultFileName

            val tabsSnapshot = uiState.value.openTabs.filterNot { it.isBufferEvicted }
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
                    stdin = uiState.value.runBuild.stdinInput,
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
                            ((uiState.value.settings.preferOfflineRunner ||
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
        uiState.update { it.copy(shellInput = command) }
        submitShellCommand()
    }

    fun saveCurrentInputAsPreset() {
        val raw = uiState.value.shellInput.trim()
        val project = uiState.value.activeProject ?: return
        if (raw.isEmpty()) return
        scope.launch {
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
            uiState.update { it.copy(statusMessage = "Saved preset '$raw'") }
        }
    }

    fun setTerminalFontSize(sizeSp: Int) {
        val clamped = sizeSp.coerceIn(12, 24)
        scope.launch {
            settingsRepository.setTerminalFontSize(clamped)
        }
    }

    private data class TerminalToolchainSpec(
        val languageKey: String,
        val extensions: List<String>,
        val runtime: ExecutionRuntime,
        val defaultFileName: String
    )
}
