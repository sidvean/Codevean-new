package com.sidvean.codevean.feature.weave

import android.util.Base64
import com.sidvean.codevean.core.data.runtime.AndroidBuildOutcome
import com.sidvean.codevean.core.data.runtime.CustomRunnerResult
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.InteractiveCloudRunnerSession
import com.sidvean.codevean.core.data.runtime.OfflineSqlRunner
import com.sidvean.codevean.core.data.runtime.TermuxExecutionResult
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal class WeaveRunCoordinator(
    private val workspaceFileManager: WorkspaceFileManager,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<WeaveUiState>,
    private val onPersistDirtyTabs: suspend (
        expectedProjectId: String,
        workspacePath: String,
        tabs: List<OpenEditorTab>
    ) -> Boolean
) {
    private var runBuildJob: Job? = null

    @Volatile
    private var activeInteractiveSession: InteractiveCloudRunnerSession? = null

    fun cancelJobs() {
        activeInteractiveSession?.stop()
        activeInteractiveSession = null
        runBuildJob?.cancel()
        runBuildJob = null
    }

    fun startRunAndBuild(runScope: RunExecutionScope = RunExecutionScope.WHOLE_PROJECT) {
        val snapshot = uiState.value
        val project = snapshot.activeProject ?: return
        if (runScope == RunExecutionScope.THIS_FILE && snapshot.activeTab == null) {
            val fallbackRuntime = executionRuntimeManager.resolveRuntimeFromTemplate(project.template.name)
            uiState.update { state ->
                state.copy(
                    runBuild = RunBuildState(
                        visible = true,
                        activeTab = RunBuildTab.CONSOLE_OUTPUT,
                        status = RunBuildStatus.FAILED,
                        executionScope = runScope,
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
        val dirtyTabsToConfirm = when (runScope) {
            RunExecutionScope.THIS_FILE -> listOfNotNull(snapshot.activeTab?.takeIf { it.hasUnsavedChanges })
            RunExecutionScope.WHOLE_PROJECT -> snapshot.openTabs.filter { it.hasUnsavedChanges }
        }
        if (dirtyTabsToConfirm.isNotEmpty() && !snapshot.settings.autoSave) {
            val unsavedNames = dirtyTabsToConfirm.map { it.fileName }
            uiState.update {
                it.copy(unsavedChangesPrompt = UnsavedChangesPrompt.RunBuild(unsavedNames, scope = runScope))
            }
            return
        }
        executeRunAndBuild(saveDirtyTabsFirst = snapshot.settings.autoSave, runScope = runScope)
    }

    fun executeRunAndBuild(
        saveDirtyTabsFirst: Boolean,
        runScope: RunExecutionScope = RunExecutionScope.WHOLE_PROJECT
    ) {
        val snapshot = uiState.value
        val project = snapshot.activeProject ?: return
        val expectedProjectId = project.id
        val activeFilePath = snapshot.activeTab?.relativePath
        activeInteractiveSession?.stop()
        activeInteractiveSession = null
        runBuildJob?.cancel()

        runBuildJob = scope.launch {
            if (saveDirtyTabsFirst && uiState.value.hasUnsavedChanges) {
                val tabsToSave = when (runScope) {
                    RunExecutionScope.THIS_FILE -> uiState.value.openTabs.filter {
                        it.relativePath == activeFilePath && it.hasUnsavedChanges
                    }
                    RunExecutionScope.WHOLE_PROJECT -> uiState.value.openTabs
                }
                val savedAll = if (tabsToSave.isEmpty()) {
                    true
                } else {
                    onPersistDirtyTabs(expectedProjectId, project.workspacePath, tabsToSave)
                }
                if (!savedAll) {
                    uiState.update { state ->
                        if (state.activeProject?.id != expectedProjectId) return@update state
                        state.copy(statusMessage = "Failed to save one or more files before running.")
                    }
                    return@launch
                }
            }

            val workspaceDir = File(project.workspacePath)
            val resolvedRuntime = withContext(Dispatchers.IO) {
                executionRuntimeManager.resolveRuntime(
                    activeFilePath = if (runScope == RunExecutionScope.THIS_FILE) activeFilePath else null,
                    workspaceDir = workspaceDir,
                    projectTemplate = project.template.name
                )
            }

            val startTargetLabel = if (runScope == RunExecutionScope.THIS_FILE) {
                activeFilePath ?: project.name
            } else {
                project.name
            }
            val scopeSlug = if (runScope == RunExecutionScope.THIS_FILE) "this-file" else "whole-project"
            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(
                    runBuild = RunBuildState(
                        visible = true,
                        activeTab = RunBuildTab.CONSOLE_OUTPUT,
                        status = RunBuildStatus.RUNNING,
                        executionScope = runScope,
                        resolvedRuntime = resolvedRuntime,
                        targetFilePath = if (runScope == RunExecutionScope.THIS_FILE) activeFilePath else null,
                        elapsedSeconds = 0,
                        progressFraction = 0.25f,
                        logs = listOf(
                            TerminalLine(
                                text = "$ codevean run --scope $scopeSlug --target $startTargetLabel (${resolvedRuntime.runnerLabel})",
                                isCommand = true
                            ),
                            TerminalLine(
                                text = if (runScope == RunExecutionScope.THIS_FILE) {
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
            val filesToAnalyze = if (runScope == RunExecutionScope.THIS_FILE && activeFilePath != null) {
                files.filter { it.relativePath == activeFilePath }.ifEmpty { files }
            } else {
                files
            }

            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                state.copy(
                    fileTree = tree,
                    runBuild = state.runBuild.copy(
                        progressFraction = 0.6f,
                        elapsedSeconds = ((System.currentTimeMillis() - startMs) / 1000L).toInt(),
                        logs = state.runBuild.logs + TerminalLine(
                            if (runScope == RunExecutionScope.THIS_FILE) {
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
                uiState.value.openTabs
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

            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                val mergedDiagnostics = if (runScope == RunExecutionScope.THIS_FILE && activeFilePath != null) {
                    state.diagnostics.filterNot { it.filePath == activeFilePath } + diagnostics
                } else {
                    diagnostics
                }
                val mergedSymbols = if (runScope == RunExecutionScope.THIS_FILE && activeFilePath != null) {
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
                        activeFilePath = if (runScope == RunExecutionScope.THIS_FILE) activeFilePath else null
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
                    uiState.update { state ->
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
                        runScope == RunExecutionScope.THIS_FILE && activeFilePath != null -> activeFilePath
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
                        uiState.update { state ->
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
                        uiState.update { state ->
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
                            uiState.update { state ->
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
                            uiState.update { state ->
                                if (state.activeProject?.id != expectedProjectId) return@update state
                                state.copy(runBuild = state.runBuild.copy(progressFraction = progress))
                            }
                        }
                    )

                    val elapsedSec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(1)
                    when (outcome) {
                        is AndroidBuildOutcome.ApkReady -> {
                            val meta = outcome.metadata
                            uiState.update { state ->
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
                            uiState.update { state ->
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
                            uiState.update { state ->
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
                            uiState.update { state ->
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
                    val targetFile = if (runScope == RunExecutionScope.THIS_FILE) {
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
                        uiState.value.openTabs.filterNot { it.isBufferEvicted }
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
                        uiState.update { state ->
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
                    uiState.update { state ->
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

                    uiState.update { state ->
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

                    val targetFile = if (runScope == RunExecutionScope.THIS_FILE) {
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
                    val isSingleFileRun = runScope == RunExecutionScope.THIS_FILE ||
                        files.count { it.relativePath.matchesRuntimeExt() } <= 1
                    val customRunnerUrl = uiState.value.settings.customRunnerUrl.trim()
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
                            uiState.value.openTabs.filterNot { it.isBufferEvicted }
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
                            uiState.update { state ->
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
                        val workspaceFiles = if (runScope == RunExecutionScope.THIS_FILE) {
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
                        val runnerEntryArg = if (runScope == RunExecutionScope.THIS_FILE) "" else activeEntryPath
                        val stdinPayload = uiState.value.runBuild.stdinInput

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
                                runScope == RunExecutionScope.THIS_FILE ->
                                    "$ $runnerCmdPrefix $languageKey \"$activeEntryPath\" (this file)"
                                workspaceFiles.size > 1 ->
                                    "$ $runnerCmdPrefix $languageKey \"$activeEntryPath\" (whole project · ${workspaceFiles.size} files)"
                                else ->
                                    "$ $runnerCmdPrefix $languageKey \"$activeEntryPath\" (whole project)"
                            },
                            isCommand = true
                        )
                        uiState.update { state ->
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

                        val elapsedTickerJob = scope.launch {
                            while (true) {
                                delay(1000L)
                                val secs = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                                uiState.update { state ->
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
                                    uiState.update { state ->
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
                                    uiState.update { state ->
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
                                    uiState.update { state ->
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
                                    uiState.update { state ->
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
                                    uiState.update { state ->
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
                        uiState.update { state ->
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
                        val stdinPayload = uiState.value.runBuild.stdinInput
                        val execCmd = if (stdinPayload.isNotEmpty()) {
                            val b64 = Base64.encodeToString(stdinPayload.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                            "printf '%s' '$b64' | base64 -d | { $baseExecCmd; }"
                        } else {
                            baseExecCmd
                        }

                        uiState.update { state ->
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
                            uiState.update { state ->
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
                            uiState.update { state ->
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
                            uiState.update { state ->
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
        uiState.update { state ->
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
        uiState.update { state ->
            state.copy(runBuild = state.runBuild.copy(interactiveInputDraft = value))
        }
    }

    fun submitInteractiveInput() {
        val session = activeInteractiveSession ?: return
        val draft = uiState.value.runBuild.interactiveInputDraft
        val sent = session.sendLine(draft)
        if (!sent) return
        uiState.update { state ->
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
        uiState.update { it.copy(runBuild = it.runBuild.copy(activeTab = tab)) }
    }

    fun onRunStdinChanged(value: String) {
        uiState.update { state ->
            state.copy(runBuild = state.runBuild.copy(stdinInput = value))
        }
    }

    fun dismissRunBuildSheet() {
        activeInteractiveSession?.stop()
        activeInteractiveSession = null
        runBuildJob?.cancel()
        runBuildJob = null
        uiState.update { state ->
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
}
