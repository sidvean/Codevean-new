package com.sidvean.codevean.feature.weave

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.data.workspace.PracticalStarterTemplate
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.feature.tools.RunBuildSheet

/**
 * Screen 02 — Weave IDE entry screen powered by Sora Editor ([SoraEditorHost]),
 * with [FindReplaceBar], [KeyboardAccessoryBar], Files Explorer (Screen 03),
 * Terminal & logs sheet (Screen 04), Run & build / APK Ready sheet (Screens 21–22), and Commands overlay (Screen 06).
 */
@Composable
fun WeaveScreen(
    uiState: WeaveUiState,
    quickAccessResults: List<QuickAccessItem>,
    onNavigateToProjects: () -> Unit,
    onSetSurfaceMode: (WeaveSurfaceMode) -> Unit,
    onToggleFilesSearch: (Boolean) -> Unit,
    onFilesSearchQueryChanged: (String) -> Unit,
    onOpenFile: (String, Int?, Int) -> Unit,
    onConsumePendingJump: () -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onEditorTextChanged: (String, String) -> Unit,
    onTabDirty: (String) -> Unit = {},
    onCursorPositionChanged: (Int, Int) -> Unit,
    onSaveFile: () -> Unit,
    onToggleFindReplace: (Boolean?) -> Unit,
    onFindQueryChanged: (String) -> Unit,
    onReplaceTextChanged: (String) -> Unit,
    onToggleFindCaseSensitive: () -> Unit,
    onToggleFindShowReplace: () -> Unit,
    onToggleFolder: (String) -> Unit,
    onNewFileClick: () -> Unit,
    onNewFolderClick: () -> Unit,
    onRenameEntryClick: (String) -> Unit,
    onDeleteEntryClick: (String) -> Unit,
    onShowInFilesEntryClick: ((String) -> Unit)? = null,
    onFilesDialogInputChanged: (String) -> Unit,
    onDismissFilesDialog: () -> Unit,
    onSubmitFilesDialog: () -> Unit,
    onCreateFromTemplate: (PracticalStarterTemplate) -> Unit = {},
    onOpenTerminal: (WeaveTerminalTab) -> Unit,
    onDismissTerminal: () -> Unit,
    onSelectTerminalTab: (WeaveTerminalTab) -> Unit,
    onShellInputChanged: (String) -> Unit,
    onSubmitShellCommand: () -> Unit,
    onStartRunAndBuild: (RunExecutionScope) -> Unit,
    onStopRunAndBuild: () -> Unit,
    onSelectRunBuildTab: (RunBuildTab) -> Unit,
    onDismissRunBuild: () -> Unit,
    onSetTerminalFontSize: (Int) -> Unit = {},
    onRunStdinChanged: (String) -> Unit = {},
    onInteractiveInputChanged: (String) -> Unit = {},
    onSubmitInteractiveInput: () -> Unit = {},
    onInstallDebugApk: () -> Unit = {},
    onShareApk: () -> Unit = {},
    onOpenCommands: () -> Unit,
    onDismissCommands: () -> Unit,
    onCommandsQueryChanged: (String) -> Unit,
    onCommandsFilterSelected: (CommandFilter) -> Unit,
    onQuickAccessItemSelected: (QuickAccessItem) -> Unit,
    isGitHubConnected: Boolean = false,
    gitHubUserLogin: String? = null,
    linkedRepoSlug: String? = null,
    isTermuxReady: Boolean = false,
    isStartingCodespace: Boolean = false,
    onOpenCloudShell: () -> Unit = {},
    onFlushViewport: (String, Int, Int, Int, Int) -> Unit = { _, _, _, _, _ -> },
    onConfirmUnsavedSave: () -> Unit = {},
    onConfirmUnsavedDiscard: () -> Unit = {},
    onDismissUnsavedPrompt: () -> Unit = {},
    onKeepLocalBufferForExternalChange: (String) -> Unit = {},
    onReloadTabFromDisk: (String) -> Unit = {},
    onFormatActiveFile: () -> Unit = {},
    onOpenWorkspaceSearch: () -> Unit = {},
    onDismissWorkspaceSearch: () -> Unit = {},
    onWorkspaceSearchQueryChanged: (String) -> Unit = {},
    onWorkspaceReplaceTextChanged: (String) -> Unit = {},
    onToggleWorkspaceSearchCase: () -> Unit = {},
    onToggleWorkspaceSearchRegex: () -> Unit = {},
    onToggleWorkspaceSearchReplace: () -> Unit = {},
    onReplaceAllInWorkspace: () -> Unit = {},
    onRunQuickTerminalCommand: (String) -> Unit = {},
    onSaveTerminalPreset: () -> Unit = {},
    onFixProblemWithCore: (CodeDiagnostic) -> Unit = {},
    onAskCoreWithSelection: (String) -> Unit = {},
    onAskCoreToFixBuild: (String) -> Unit = {},
    onToggleAiAutocomplete: () -> Unit = {},
    onAcceptGhostSuggestion: () -> Unit = {},
    onDismissGhostSuggestion: () -> Unit = {},
    isDockHidden: Boolean = false,
    onToggleDockVisibility: () -> Unit = {},
    onShareToStory: (code: String, language: String, repoSlug: String?) -> Unit = { _, _, _ -> },
    onExportPracticalPdf: (fileName: String, sourceCode: String, consoleOutput: String?) -> Unit = { _, _, _ -> },
    onExportRawFile: (fileName: String, content: String) -> Unit = { _, _ -> },
    isTabActive: Boolean = true,
    onRunButtonBoundsChanged: (Rect) -> Unit = {},
    onOpenSignIn: (() -> Unit)? = null,
    onQuickOpenAskCore: (fileName: String, content: String, language: EditorLanguage) -> Unit = { _, _, _ -> },
    onQuickOpenImportClick: () -> Unit = {},
    onQuickOpenClose: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val project = uiState.activeProject

    if (project == null) {
        WeaveEmptyWorkspaceView(
            onOpenProjects = onNavigateToProjects,
            modifier = modifier
        )
        return
    }

    val editorController = rememberSoraEditorController()
    val syncLiveActiveTabText: () -> Unit = {
        editorController.flushPendingContentEmit()
        uiState.activeTab?.let { activeTab ->
            editorController.getLiveTextForTab(activeTab.relativePath)?.let { liveText ->
                onEditorTextChanged(activeTab.relativePath, liveText)
            }
        }
    }
    val flushAndSaveFile: () -> Unit = {
        syncLiveActiveTabText()
        onSaveFile()
    }
    val flushAndFormatActiveFile: () -> Unit = {
        syncLiveActiveTabText()
        onFormatActiveFile()
    }
    val flushAndStartRunAndBuild: (RunExecutionScope) -> Unit = { scope ->
        syncLiveActiveTabText()
        onStartRunAndBuild(scope)
    }
    val flushAndConfirmUnsavedSave: () -> Unit = {
        syncLiveActiveTabText()
        onConfirmUnsavedSave()
    }
    val openTabKeys = remember(uiState.openTabs) {
        uiState.openTabs.mapTo(LinkedHashSet()) { it.relativePath }
    }

    LaunchedEffect(openTabKeys, project.id) {
        editorController.pruneToOpenTabs(openTabKeys)
    }

    // Keep Sora's native EditorSearcher synchronized with FindReplaceBar state
    LaunchedEffect(
        uiState.findReplace.visible,
        uiState.findReplace.query,
        uiState.findReplace.caseSensitive,
        uiState.activeTab?.relativePath
    ) {
        if (uiState.findReplace.visible && uiState.findReplace.query.isNotEmpty()) {
            editorController.search(
                query = uiState.findReplace.query,
                caseSensitive = uiState.findReplace.caseSensitive
            )
        } else {
            editorController.stopSearch()
        }
    }

    BackHandler(enabled = isTabActive && uiState.surfaceMode == WeaveSurfaceMode.FILES) {
        onSetSurfaceMode(WeaveSurfaceMode.EDITOR)
    }

    Box(modifier = modifier.fillMaxSize()) {
        when (uiState.surfaceMode) {
            WeaveSurfaceMode.FILES -> {
                WeaveFilesView(
                    uiState = uiState,
                    onBackToEditor = { onSetSurfaceMode(WeaveSurfaceMode.EDITOR) },
                    onToggleSearch = onToggleFilesSearch,
                    onSearchQueryChanged = onFilesSearchQueryChanged,
                    onOpenFile = { path -> onOpenFile(path, null, 1) },
                    onToggleFolder = onToggleFolder,
                    onNewFileClick = onNewFileClick,
                    onNewFolderClick = onNewFolderClick,
                    onRenameClick = onRenameEntryClick,
                    onDeleteClick = onDeleteEntryClick,
                    onShowInFilesClick = onShowInFilesEntryClick,
                    onDialogInputChanged = onFilesDialogInputChanged,
                    onDismissDialog = onDismissFilesDialog,
                    onSubmitDialog = onSubmitFilesDialog,
                    onCreateFromTemplate = onCreateFromTemplate,
                    isBackEnabled = false
                )
            }

            WeaveSurfaceMode.EDITOR -> {
                WeaveEditorContent(
                    uiState = uiState,
                    editorController = editorController,
                    onNavigateToProjects = onNavigateToProjects,
                    onOpenFiles = { onSetSurfaceMode(WeaveSurfaceMode.FILES) },
                    onRunClick = flushAndStartRunAndBuild,
                    onOpenTerminal = onOpenTerminal,
                    onSelectTab = onSelectTab,
                    onCloseTab = onCloseTab,
                    onEditorTextChanged = onEditorTextChanged,
                    onTabDirty = onTabDirty,
                    onCursorPositionChanged = onCursorPositionChanged,
                    onFlushViewport = onFlushViewport,
                    onConsumePendingJump = onConsumePendingJump,
                    onSaveFile = flushAndSaveFile,
                    onToggleFindReplace = onToggleFindReplace,
                    onFindQueryChanged = onFindQueryChanged,
                    onReplaceTextChanged = onReplaceTextChanged,
                    onToggleFindCaseSensitive = onToggleFindCaseSensitive,
                    onToggleFindShowReplace = onToggleFindShowReplace,
                    onKeepLocalBufferForExternalChange = onKeepLocalBufferForExternalChange,
                    onReloadTabFromDisk = onReloadTabFromDisk,
                    onFormatActiveFile = flushAndFormatActiveFile,
                    onOpenWorkspaceSearch = onOpenWorkspaceSearch,
                    onOpenSymbols = {
                        onCommandsFilterSelected(CommandFilter.SYMBOLS)
                        onOpenCommands()
                    },
                    onAskCoreWithSelection = onAskCoreWithSelection,
                    onToggleAiAutocomplete = onToggleAiAutocomplete,
                    onAcceptGhostSuggestion = onAcceptGhostSuggestion,
                    onDismissGhostSuggestion = onDismissGhostSuggestion,
                    isDockHidden = isDockHidden,
                    onToggleDockVisibility = onToggleDockVisibility,
                    linkedRepoSlug = linkedRepoSlug,
                    onShareToStory = onShareToStory,
                    onExportPracticalPdf = onExportPracticalPdf,
                    onExportRawFile = onExportRawFile,
                    isTabActive = isTabActive,
                    onRunButtonBoundsChanged = onRunButtonBoundsChanged,
                    onQuickOpenAskCore = onQuickOpenAskCore,
                    onQuickOpenImportClick = onQuickOpenImportClick,
                    onQuickOpenClose = onQuickOpenClose
                )
            }
        }

        // Screen 06 — Full-screen Quick Access Commands overlay
        if (uiState.commandsVisible) {
            WeaveCommandsOverlay(
                projectName = project.name,
                query = uiState.commandsQuery,
                selectedFilter = uiState.commandsFilter,
                results = quickAccessResults,
                onQueryChanged = onCommandsQueryChanged,
                onFilterSelected = onCommandsFilterSelected,
                onItemSelected = onQuickAccessItemSelected,
                onDismiss = onDismissCommands,
                isBackEnabled = isTabActive
            )
        }

        // Full-screen Search & Replace in Project overlay
        if (uiState.workspaceSearch.visible) {
            WorkspaceSearchOverlay(
                projectName = project.name,
                state = uiState.workspaceSearch,
                onQueryChanged = onWorkspaceSearchQueryChanged,
                onReplaceTextChanged = onWorkspaceReplaceTextChanged,
                onToggleCaseSensitive = onToggleWorkspaceSearchCase,
                onToggleUseRegex = onToggleWorkspaceSearchRegex,
                onToggleShowReplace = onToggleWorkspaceSearchReplace,
                onReplaceAllInWorkspace = onReplaceAllInWorkspace,
                onMatchSelected = { filePath, line, col ->
                    onDismissWorkspaceSearch()
                    onOpenFile(filePath, line, col)
                },
                onDismiss = onDismissWorkspaceSearch,
                isBackEnabled = isTabActive
            )
        }
    }

    // Screen 04 — Terminal & logs modal bottom sheet
    if (uiState.terminalVisible) {
        WeaveTerminalSheet(
            activeTab = uiState.terminalTab,
            shellInput = uiState.shellInput,
            shellHistory = uiState.shellHistory,
            buildLogs = uiState.runBuild.logs,
            diagnostics = uiState.diagnostics,
            isGitHubConnected = isGitHubConnected,
            gitHubUserLogin = gitHubUserLogin,
            linkedRepoSlug = linkedRepoSlug,
            isTermuxReady = isTermuxReady,
            isStartingCodespace = isStartingCodespace,
            recentCommands = uiState.recentTerminalCommands,
            presetCommands = uiState.terminalPresets,
            terminalFontSizeSp = uiState.settings.terminalFontSizeSp,
            onTerminalFontSizeChange = onSetTerminalFontSize,
            onDismiss = onDismissTerminal,
            onSelectTab = onSelectTerminalTab,
            onShellInputChanged = onShellInputChanged,
            onSubmitShellCommand = onSubmitShellCommand,
            onRunQuickCommand = onRunQuickTerminalCommand,
            onSaveCurrentAsPreset = onSaveTerminalPreset,
            onFixProblemWithCore = { diag ->
                onDismissTerminal()
                onFixProblemWithCore(diag)
            },
            onOpenCloudShell = onOpenCloudShell,
            onRunCheckClick = { flushAndStartRunAndBuild(RunExecutionScope.WHOLE_PROJECT) },
            onJumpToFileLine = { filePath, line, col ->
                onOpenFile(filePath, line, col)
            }
        )
    }

    // Screens 21 & 22 — Honest Run & APK Ready / Live Preview modal bottom sheet
    if (uiState.runBuild.visible) {
        RunBuildSheet(
            project = project,
            state = uiState.runBuild,
            onDismiss = onDismissRunBuild,
            onSelectTab = onSelectRunBuildTab,
            onStopBuild = onStopRunAndBuild,
            onRerunCheck = { flushAndStartRunAndBuild(uiState.runBuild.executionScope) },
            onRunWithScope = { scope -> flushAndStartRunAndBuild(scope) },
            onInstallDebugApk = onInstallDebugApk,
            onShareApk = onShareApk,
            onJumpToFileLine = { filePath, line ->
                onDismissRunBuild()
                onOpenFile(filePath, line, 1)
            },
            onAskCoreToFixBuild = { errorLogSummary ->
                onDismissRunBuild()
                onAskCoreToFixBuild(errorLogSummary)
            },
            onStdinChanged = onRunStdinChanged,
            onInteractiveInputChanged = onInteractiveInputChanged,
            onSubmitInteractiveInput = onSubmitInteractiveInput,
            activeFilePath = uiState.activeTab?.relativePath,
            terminalFontSizeSp = uiState.settings.terminalFontSizeSp,
            onTerminalFontSizeChange = onSetTerminalFontSize,
            onOpenSignIn = onOpenSignIn,
            onExportPdf = {
                editorController.flushPendingContentEmit()
                val targetTab = uiState.runBuild.targetFilePath?.let { targetPath ->
                    uiState.openTabs.firstOrNull { it.relativePath == targetPath }
                } ?: uiState.activeTab
                val fileName = targetTab?.fileName
                    ?: uiState.runBuild.targetFilePath?.substringAfterLast('/')
                    ?: uiState.runBuild.previewDocumentPath?.substringAfterLast('/')
                    ?: "${project.name}.txt"
                val liveSource = targetTab?.let { tab ->
                    editorController.getLiveTextForTab(tab.relativePath) ?: tab.content
                } ?: uiState.runBuild.previewDocumentContent.orEmpty()
                val consoleOutput = extractExportableConsoleOutput(
                    runBuild = uiState.runBuild,
                    targetRelativePath = targetTab?.relativePath ?: uiState.runBuild.targetFilePath
                )
                onExportPracticalPdf(fileName, liveSource, consoleOutput)
            }
        )
    }

    if (uiState.unsavedChangesPrompt != UnsavedChangesPrompt.None) {
        WeaveUnsavedChangesDialog(
            prompt = uiState.unsavedChangesPrompt,
            onSave = flushAndConfirmUnsavedSave,
            onDiscard = onConfirmUnsavedDiscard,
            onCancel = onDismissUnsavedPrompt
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeaveEditorContent(
    uiState: WeaveUiState,
    editorController: SoraEditorController,
    onNavigateToProjects: () -> Unit,
    onOpenFiles: () -> Unit,
    onRunClick: (RunExecutionScope) -> Unit,
    onOpenTerminal: (WeaveTerminalTab) -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onEditorTextChanged: (String, String) -> Unit,
    onTabDirty: (String) -> Unit,
    onCursorPositionChanged: (Int, Int) -> Unit,
    onFlushViewport: (String, Int, Int, Int, Int) -> Unit,
    onConsumePendingJump: () -> Unit,
    onSaveFile: () -> Unit,
    onToggleFindReplace: (Boolean?) -> Unit,
    onFindQueryChanged: (String) -> Unit,
    onReplaceTextChanged: (String) -> Unit,
    onToggleFindCaseSensitive: () -> Unit,
    onToggleFindShowReplace: () -> Unit,
    onKeepLocalBufferForExternalChange: (String) -> Unit,
    onReloadTabFromDisk: (String) -> Unit,
    onFormatActiveFile: () -> Unit,
    onOpenWorkspaceSearch: () -> Unit,
    onOpenSymbols: () -> Unit,
    onAskCoreWithSelection: (String) -> Unit,
    onToggleAiAutocomplete: () -> Unit,
    onAcceptGhostSuggestion: () -> Unit,
    onDismissGhostSuggestion: () -> Unit,
    isDockHidden: Boolean = false,
    onToggleDockVisibility: () -> Unit = {},
    linkedRepoSlug: String? = null,
    onShareToStory: (code: String, language: String, repoSlug: String?) -> Unit = { _, _, _ -> },
    onExportPracticalPdf: (fileName: String, sourceCode: String, consoleOutput: String?) -> Unit = { _, _, _ -> },
    onExportRawFile: (fileName: String, content: String) -> Unit = { _, _ -> },
    isTabActive: Boolean = true,
    onRunButtonBoundsChanged: (Rect) -> Unit = {},
    onQuickOpenAskCore: (fileName: String, content: String, language: EditorLanguage) -> Unit = { _, _, _ -> },
    onQuickOpenImportClick: () -> Unit = {},
    onQuickOpenClose: () -> Unit = {}
) {
    val colors = LocalCodeveanColors.current
    val isImeVisible = WindowInsets.isImeVisible
    val activeTab = uiState.activeTab
    val activeDiagnostics = uiState.activeFileDiagnostics
    val (cursorLine, cursorCol) = uiState.cursorLineAndColumn
    var selectedEditorText by remember(activeTab?.relativePath) { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
        ) {
            // Top IDE toolbar (Screen 02)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateToProjects,
                    modifier = Modifier.testTag("weave_back_to_projects_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.workspace_back_to_projects_cd),
                        tint = colors.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                }

                IconButton(
                    onClick = onOpenFiles,
                    modifier = Modifier.testTag("weave_files_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Folder,
                        contentDescription = stringResource(R.string.weave_open_files_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(role = Role.Button, onClick = onOpenFiles),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = activeTab?.fileName ?: uiState.activeProject?.name.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }

                // Show unsaved dot only when the active buffer has unsaved edits
                if (activeTab?.isDirty == true) {
                    Box(
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(colors.accent)
                            .testTag("weave_dirty_dot")
                    )
                }

                var showRunOptionsMenu by remember { mutableStateOf(false) }
                Box {
                    PrimaryPillButton(
                        text = stringResource(R.string.weave_run_button),
                        onClick = { showRunOptionsMenu = true },
                        modifier = Modifier.onGloballyPositioned { coords ->
                            onRunButtonBoundsChanged(coords.boundsInRoot())
                        },
                        leadingIcon = Icons.Rounded.PlayArrow,
                        minHeight = 36.dp,
                        testTag = "weave_run_button"
                    )
                    DropdownMenu(
                        expanded = showRunOptionsMenu,
                        onDismissRequest = { showRunOptionsMenu = false },
                        containerColor = colors.surfaceElevated,
                        modifier = Modifier.testTag("weave_run_options_menu")
                    ) {
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = stringResource(R.string.weave_run_this_file),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (activeTab != null) colors.textPrimary else colors.textMuted
                                    )
                                    Text(
                                        text = activeTab?.fileName ?: stringResource(R.string.weave_run_no_file_open),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = RobotoMonoFontFamily
                                        ),
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Description,
                                    contentDescription = null,
                                    tint = if (activeTab != null) colors.textPrimary else colors.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            enabled = activeTab != null,
                            onClick = {
                                showRunOptionsMenu = false
                                onRunClick(RunExecutionScope.THIS_FILE)
                            },
                            modifier = Modifier.testTag("weave_run_this_file_option")
                        )
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        text = stringResource(R.string.weave_run_whole_project),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = uiState.activeProject?.name.orEmpty(),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = RobotoMonoFontFamily
                                        ),
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Folder,
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showRunOptionsMenu = false
                                onRunClick(RunExecutionScope.WHOLE_PROJECT)
                            },
                            modifier = Modifier.testTag("weave_run_whole_project_option")
                        )
                    }
                }

                IconButton(
                    onClick = { onOpenTerminal(WeaveTerminalTab.LOCAL_SHELL) },
                    modifier = Modifier.testTag("weave_panel_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = stringResource(R.string.weave_terminal_title),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onToggleDockVisibility,
                    modifier = Modifier.testTag("weave_fullscreen_button")
                ) {
                    Icon(
                        imageVector = if (isDockHidden) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                        contentDescription = stringResource(
                            if (isDockHidden) R.string.weave_exit_fullscreen_cd else R.string.weave_enter_fullscreen_cd
                        ),
                        tint = if (isDockHidden) colors.accent else colors.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            HairlineDivider()

            val quickOpenFile = uiState.quickOpenFile
            if (uiState.isQuickOpenMode && quickOpenFile != null) {
                QuickOpenTopBar(
                    quickOpenFile = quickOpenFile,
                    onRunClick = { onRunClick(RunExecutionScope.THIS_FILE) },
                    onAskCoreClick = {
                        val liveContent = activeTab?.let { tab ->
                            editorController.getLiveTextForTab(tab.relativePath) ?: tab.content
                        }.orEmpty()
                        onQuickOpenAskCore(quickOpenFile.fileName, liveContent, quickOpenFile.language)
                    },
                    onImportClick = {
                        editorController.flushPendingContentEmit()
                        activeTab?.let { tab ->
                            editorController.getLiveTextForTab(tab.relativePath)?.let { live ->
                                onEditorTextChanged(tab.relativePath, live)
                            }
                        }
                        onQuickOpenImportClick()
                    },
                    onCloseClick = onQuickOpenClose
                )
                HairlineDivider()
            }

            // Open file tabs strip (hidden when only 1 tab is open to avoid repeating filename)
            if (uiState.openTabs.size > 1) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = uiState.openTabs, key = { it.relativePath }) { tab ->
                        val isSelected = tab.relativePath == activeTab?.relativePath
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isSelected) colors.surfaceSubtle else colors.canvas)
                                .border(
                                    width = 1.dp,
                                    color = if (isSelected) colors.hairlineStrong else colors.hairline,
                                    shape = CircleShape
                                )
                                .clickable(role = Role.Tab) { onSelectTab(tab.relativePath) }
                                .padding(
                                    start = 12.dp,
                                    end = 4.dp,
                                    top = 4.dp,
                                    bottom = 4.dp
                                )
                                .testTag("editor_tab_${tab.relativePath}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (tab.isDirty) "${tab.fileName} •" else tab.fileName,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = if (isSelected) colors.textPrimary else colors.textMuted
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button) { onCloseTab(tab.relativePath) }
                                    .testTag("editor_tab_close_${tab.relativePath}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.weave_close_tab_cd),
                                    tint = colors.textSubtle,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(10.dp))
            }

            BackHandler(enabled = isTabActive && uiState.findReplace.visible) {
                editorController.stopSearch()
                onToggleFindReplace(false)
            }

            // Native Sora Find & Replace bar
            AnimatedVisibility(visible = uiState.findReplace.visible && activeTab != null) {
                FindReplaceBar(
                    state = uiState.findReplace,
                    onQueryChanged = onFindQueryChanged,
                    onReplaceTextChanged = onReplaceTextChanged,
                    onToggleCaseSensitive = onToggleFindCaseSensitive,
                    onToggleShowReplace = onToggleFindShowReplace,
                    onFindPrevious = { editorController.findPrevious() },
                    onFindNext = { editorController.findNext() },
                    onReplaceOne = { editorController.replaceCurrent(uiState.findReplace.replaceText) },
                    onReplaceAll = { editorController.replaceAll(uiState.findReplace.replaceText) },
                    onClose = {
                        editorController.stopSearch()
                        onToggleFindReplace(false)
                    }
                )
            }

            val dockBottomPadding = if (isImeVisible) 0.dp else LocalFloatingDockBottomPadding.current

            // Main Sora CodeEditor surface card cleanly bounded above the bottom status/accessory chrome
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (activeTab == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(R.string.weave_no_file_open),
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            PrimaryPillButton(
                                text = stringResource(R.string.weave_browse_files),
                                onClick = onOpenFiles,
                                testTag = "weave_empty_browse_files"
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
                    ) {
                        // Breadcrumb + Git diff badge + Format + Search-in-project + Find/Replace toggle bar
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.surface)
                                .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(role = Role.Button, onClick = onOpenSymbols)
                                    .padding(vertical = 4.dp)
                                    .testTag("weave_breadcrumb_symbols_button"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = stringResource(R.string.weave_filter_symbols),
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = uiState.activeBreadcrumb,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontSize = 12.sp
                                    ),
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            val gitDiff = uiState.activeFileGitDiff
                            if (gitDiff.totalChangedLines > 0) {
                                Box(
                                    modifier = Modifier
                                        .padding(end = 6.dp)
                                        .clip(CircleShape)
                                        .background(colors.canvas)
                                        .border(1.dp, colors.hairline, CircleShape)
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                        .testTag("weave_git_diff_badge")
                                ) {
                                    Text(
                                        text = "+${gitDiff.addedLines.size} ~${gitDiff.modifiedLines.size}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontSize = 10.5.sp
                                        ),
                                        color = colors.success
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .padding(end = 4.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (uiState.aiAutocompleteEnabled) colors.accentSoft else colors.canvas
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (uiState.aiAutocompleteEnabled) colors.accent.copy(alpha = 0.55f) else colors.hairline,
                                        shape = RoundedCornerShape(6.dp)
                                    )
                                    .clickable(role = Role.Switch, onClick = onToggleAiAutocomplete)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("weave_ai_autocomplete_toggle"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (uiState.aiAutocompleteEnabled) colors.accent else colors.textMuted.copy(alpha = 0.45f)
                                        )
                                )
                                Text(
                                    text = "AI",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontSize = 10.5.sp,
                                        fontWeight = if (uiState.aiAutocompleteEnabled) FontWeight.SemiBold else FontWeight.Medium
                                    ),
                                    color = if (uiState.aiAutocompleteEnabled) colors.accent else colors.textMuted
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .padding(end = 4.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.canvas)
                                    .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
                                    .clickable(role = Role.Button, onClick = onFormatActiveFile)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("weave_format_file_button")
                            ) {
                                Text(
                                    text = "Format",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                    color = colors.textSecondary
                                )
                            }
                            IconButton(
                                onClick = onOpenWorkspaceSearch,
                                modifier = Modifier.testTag("weave_search_in_project_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = stringResource(R.string.weave_search_project_cd),
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            IconButton(
                                onClick = { onToggleFindReplace(null) },
                                modifier = Modifier.testTag("weave_find_replace_toggle")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.FindReplace,
                                    contentDescription = stringResource(R.string.weave_find_replace_cd),
                                    tint = if (uiState.findReplace.visible) colors.textPrimary else colors.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            var overflowExpanded by remember { mutableStateOf(false) }
                            Box {
                                IconButton(
                                    onClick = { overflowExpanded = true },
                                    modifier = Modifier.testTag("weave_editor_overflow_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = stringResource(R.string.workspace_more_actions_cd),
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = overflowExpanded,
                                    onDismissRequest = { overflowExpanded = false },
                                    modifier = Modifier.background(colors.surface)
                                ) {
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.AutoStories,
                                                contentDescription = null,
                                                tint = colors.redDot,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        },
                                        text = {
                                            Text(
                                                text = stringResource(R.string.weave_share_to_story),
                                                color = colors.textPrimary
                                            )
                                        },
                                        onClick = {
                                            overflowExpanded = false
                                            editorController.flushPendingContentEmit()
                                            val liveContent = editorController.getLiveTextForTab(activeTab.relativePath)
                                                ?: activeTab.content
                                            val snippet = com.sidvean.codevean.feature.social.StoryCodeCardExporter
                                                .extractSnippetForStory(
                                                    selection = selectedEditorText,
                                                    fullFileContent = liveContent
                                                )
                                            val lang = com.sidvean.codevean.feature.social.StoryCodeCardExporter
                                                .detectStoryLanguageFromExtension(
                                                    activeTab.fileName.substringAfterLast('.', "")
                                                )
                                            onShareToStory(snippet, lang, linkedRepoSlug)
                                        },
                                        modifier = Modifier.testTag("weave_overflow_share_to_story")
                                    )
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.PictureAsPdf,
                                                contentDescription = null,
                                                tint = colors.textPrimary,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        },
                                        text = {
                                            Text(
                                                text = stringResource(R.string.weave_export_practical_pdf),
                                                color = colors.textPrimary
                                            )
                                        },
                                        onClick = {
                                            overflowExpanded = false
                                            editorController.flushPendingContentEmit()
                                            val liveContent = editorController.getLiveTextForTab(activeTab.relativePath)
                                                ?: activeTab.content
                                            val consoleOutput = extractExportableConsoleOutput(
                                                runBuild = uiState.runBuild,
                                                targetRelativePath = activeTab.relativePath
                                            )
                                            onExportPracticalPdf(activeTab.fileName, liveContent, consoleOutput)
                                        },
                                        modifier = Modifier.testTag("weave_overflow_export_pdf")
                                    )
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.Share,
                                                contentDescription = null,
                                                tint = colors.textPrimary,
                                                modifier = Modifier.size(17.dp)
                                            )
                                        },
                                        text = {
                                            Text(
                                                text = stringResource(R.string.weave_export_raw_file),
                                                color = colors.textPrimary
                                            )
                                        },
                                        onClick = {
                                            overflowExpanded = false
                                            editorController.flushPendingContentEmit()
                                            val liveContent = editorController.getLiveTextForTab(activeTab.relativePath)
                                                ?: activeTab.content
                                            onExportRawFile(activeTab.fileName, liveContent)
                                        },
                                        modifier = Modifier.testTag("weave_overflow_export_raw_file")
                                    )
                                }
                            }
                        }

                        // Dirty-tab external change banner (Phase 1.3)
                        if (activeTab.relativePath in uiState.pendingExternalReloadPaths) {
                            HairlineDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.surfaceElevated)
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .testTag("weave_external_change_banner"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RedDotIndicator(size = 6.dp)
                                Text(
                                    text = "${activeTab.fileName} changed on disk",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surface)
                                        .border(1.dp, colors.hairline, CircleShape)
                                        .clickable(role = Role.Button) {
                                            onKeepLocalBufferForExternalChange(activeTab.relativePath)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                        .testTag("weave_external_keep_local")
                                ) {
                                    Text(
                                        text = "Keep local",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.textPrimary)
                                        .clickable(role = Role.Button) {
                                            onReloadTabFromDisk(activeTab.relativePath)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                        .testTag("weave_external_reload_disk")
                                ) {
                                    Text(
                                        text = "Reload",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.canvas
                                    )
                                }
                            }
                        }

                        HairlineDivider()

                        // Native Sora Editor host extending down behind floating controls & island
                        SoraEditorHost(
                            controller = editorController,
                            tabKey = activeTab.relativePath,
                            content = activeTab.content,
                            externalRevision = activeTab.externalRevision,
                            language = activeTab.language,
                            settings = uiState.settings,
                            diagnostics = activeDiagnostics,
                            pendingJump = uiState.pendingJump,
                            onJumpConsumed = onConsumePendingJump,
                            onContentChanged = onEditorTextChanged,
                            onTabDirty = onTabDirty,
                            onCursorChanged = onCursorPositionChanged,
                            initialCursorLine = activeTab.cursorLine,
                            initialCursorColumn = activeTab.cursorColumn,
                            initialScrollX = activeTab.scrollX,
                            initialScrollY = activeTab.scrollY,
                            onFlushViewport = onFlushViewport,
                            onSelectedTextChanged = { selectedEditorText = it },
                            workspaceSymbols = uiState.symbols,
                            ghostSuggestion = uiState.ghostSuggestion,
                            bottomPaddingPx = 0,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("weave_sora_editor")
                        )
                    }
                }
            }

            // Bottom editor controls stacked cleanly below the editor card and above the floating dock
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = dockBottomPadding)
            ) {
                    // Floating Selection-to-Core action bar when text is highlighted
                    if (activeTab != null && selectedEditorText.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .clip(colors.innerCardShape)
                                .background(colors.surface.copy(alpha = 0.94f))
                                .border(1.dp, colors.hairline, colors.innerCardShape)
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .testTag("weave_selection_core_strip"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = CodeveanIcons.CoreHex,
                                contentDescription = null,
                                tint = colors.redDot,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Selection:",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted
                            )
                            listOf(
                                "Refactor" to "Refactor and improve this code in ${activeTab.relativePath}:\n```\n${selectedEditorText.take(1200)}\n```",
                                "Fix" to "Find and fix any issues in this code from ${activeTab.relativePath}:\n```\n${selectedEditorText.take(1200)}\n```"
                            ).forEach { (actionLabel, prompt) ->
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .clickable(role = Role.Button) {
                                            onAskCoreWithSelection(prompt)
                                        }
                                        .testTag("weave_selection_core_$actionLabel"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(colors.pillShape)
                                            .background(colors.canvas)
                                            .border(1.dp, colors.hairline, colors.pillShape)
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            text = actionLabel,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                            color = colors.textPrimary
                                        )
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clickable(role = Role.Button) {
                                        editorController.flushPendingContentEmit()
                                        val liveContent = editorController.getLiveTextForTab(activeTab.relativePath)
                                            ?: activeTab.content
                                        val lineRangeLabel = computeSelectionLineRangeLabel(
                                            fullContent = liveContent,
                                            selection = selectedEditorText
                                        )
                                        val headerSuffix = if (lineRangeLabel != null) " ($lineRangeLabel)" else ""
                                        val explainPrompt = buildString {
                                            append("Explain these selected lines from ${activeTab.relativePath}$headerSuffix step by step without editing my file:\n")
                                            append("```\n")
                                            append(selectedEditorText.take(1600))
                                            append("\n```")
                                        }
                                        onAskCoreWithSelection(explainPrompt)
                                    }
                                    .testTag("weave_selection_explain"),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clip(colors.pillShape)
                                        .background(colors.codeBlue.copy(alpha = 0.12f))
                                        .border(1.dp, colors.codeBlue.copy(alpha = 0.5f), colors.pillShape)
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.School,
                                        contentDescription = null,
                                        tint = colors.codeBlue,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.weave_selection_explain),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.codeBlue
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .clickable(role = Role.Button) {
                                        editorController.flushPendingContentEmit()
                                        val liveContent = editorController.getLiveTextForTab(activeTab.relativePath)
                                            ?: activeTab.content
                                        val snippet = com.sidvean.codevean.feature.social.StoryCodeCardExporter
                                            .extractSnippetForStory(
                                                selection = selectedEditorText,
                                                fullFileContent = liveContent
                                            )
                                        val lang = com.sidvean.codevean.feature.social.StoryCodeCardExporter
                                            .detectStoryLanguageFromExtension(
                                                activeTab.fileName.substringAfterLast('.', "")
                                            )
                                        onShareToStory(snippet, lang, linkedRepoSlug)
                                    }
                                    .testTag("weave_selection_share_story"),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(colors.pillShape)
                                        .background(colors.canvas)
                                        .border(1.dp, colors.redDot.copy(alpha = 0.5f), colors.pillShape)
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(
                                        text = "Story",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = colors.redDot
                                    )
                                }
                            }
                        }
                    }

                    // Inline diagnostic banner matching Screen 02
                    val firstDiag = activeDiagnostics.firstOrNull()
                    if (activeTab != null && firstDiag != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 3.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surface.copy(alpha = 0.94f))
                                .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) {
                                    onOpenTerminal(WeaveTerminalTab.PROBLEMS)
                                }
                                .padding(horizontal = 14.dp, vertical = 9.dp)
                                .testTag("weave_inline_diagnostic_banner"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RedDotIndicator(size = 7.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = "Ln ${firstDiag.line}: ${firstDiag.message}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 12.sp
                                ),
                                color = colors.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Compact AI ghost-text Accept / Dismiss bar above editor toolbar/keyboard
                    val activeGhost = uiState.ghostSuggestion?.takeIf { it.tabPath == activeTab?.relativePath }
                    AnimatedVisibility(visible = activeTab != null && activeGhost != null) {
                        val suggestion = activeGhost ?: return@AnimatedVisibility
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.surface.copy(alpha = 0.94f))
                                .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("weave_ghost_suggestion_bar"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = CodeveanIcons.CoreHex,
                                contentDescription = null,
                                tint = colors.redDot,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = suggestion.text.replace('\n', '↵').trim(),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 11.5.sp
                                ),
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 34.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.canvas)
                                    .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
                                    .clickable(role = Role.Button, onClick = onDismissGhostSuggestion)
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("weave_ghost_dismiss_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.weave_ghost_dismiss),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontSize = 11.sp
                                    ),
                                    color = colors.textSecondary
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 34.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.textPrimary)
                                    .clickable(role = Role.Button) {
                                        editorController.insertGhostText(suggestion.text)
                                        onAcceptGhostSuggestion()
                                    }
                                    .padding(horizontal = 11.dp, vertical = 6.dp)
                                    .testTag("weave_ghost_accept_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = stringResource(R.string.weave_ghost_accept),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = colors.canvas
                                )
                            }
                        }
                    }

                    // Show KeyboardAccessoryBar only when the software keyboard is actually visible
                    if (activeTab != null && isImeVisible) {
                        KeyboardAccessoryBar(
                            settings = uiState.settings,
                            language = activeTab.language,
                            isDirty = activeTab.isDirty,
                            onInsertToken = { token ->
                                editorController.insertAccessoryToken(token, uiState.settings.tabWidth)
                            },
                            onInsertSnippet = { snippetBody ->
                                editorController.insertSnippet(snippetBody, uiState.settings.tabWidth)
                            },
                            onMoveLeft = { editorController.moveCursorLeft() },
                            onMoveRight = { editorController.moveCursorRight() },
                            onUndo = { editorController.undo() },
                            onRedo = { editorController.redo() },
                            onSaveFile = onSaveFile
                        )
                    }

                    // Live diagnostic status footer pill positioned cleanly above the floating dock
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surface.copy(alpha = 0.96f))
                            .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                            .clickable(
                                role = Role.Button,
                                onClick = { onOpenTerminal(WeaveTerminalTab.PROBLEMS) }
                            )
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val errorCount = uiState.diagnostics.count { it.severity == DiagnosticSeverity.ERROR }
                        val warningCount = uiState.diagnostics.count { it.severity == DiagnosticSeverity.WARNING }
                        val diagLabel = when {
                            warningCount > 0 -> {
                                val errPart = if (errorCount == 1) "1 error" else "$errorCount errors"
                                val warnPart = if (warningCount == 1) "1 warning" else "$warningCount warnings"
                                "$errPart · $warnPart"
                            }
                            errorCount == 1 -> "1 error"
                            else -> "$errorCount errors"
                        }
                        Text(
                            text = "Ln $cursorLine, Col $cursorCol  ·  ${activeTab?.language?.displayName ?: "Text"}  ·  $diagLabel",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                letterSpacing = 0.3.sp
                            ),
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("weave_cursor_status_footer")
                        )
                    }
            }
        }
    }
}

@Composable
private fun WeaveUnsavedChangesDialog(
    prompt: UnsavedChangesPrompt,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onCancel: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val (title, body, saveLabel, discardLabel) = when (prompt) {
        UnsavedChangesPrompt.None -> return
        is UnsavedChangesPrompt.CloseTab -> arrayOf(
            "Unsaved changes",
            "Save changes to ${prompt.fileName} before closing this tab?",
            "Save & Close",
            "Discard"
        )
        is UnsavedChangesPrompt.RunBuild -> {
            val fileList = prompt.unsavedFileNames.joinToString(", ")
            arrayOf(
                "Save before running?",
                "You have unsaved edits in $fileList. Save them to disk so Run executes your latest code?",
                "Save & Run",
                "Run Saved Copy"
            )
        }
        is UnsavedChangesPrompt.SwitchWorkspace -> {
            val fileList = prompt.unsavedFileNames.joinToString(", ")
            arrayOf(
                "Unsaved workspace edits",
                "Save edits in ${prompt.previousProject.name} ($fileList) before opening ${prompt.targetProject.name}?",
                "Save & Switch",
                "Discard"
            )
        }
    }

    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = colors.surface,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        modifier = Modifier.testTag("weave_unsaved_changes_dialog"),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RedDotIndicator(size = 7.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary
                )
            }
        },
        text = {
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = onDiscard,
                    modifier = Modifier.testTag("unsaved_dialog_discard_button")
                ) {
                    Text(
                        text = discardLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textMuted
                    )
                }
                PrimaryPillButton(
                    text = saveLabel,
                    onClick = onSave,
                    minHeight = 40.dp,
                    testTag = "unsaved_dialog_save_button"
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("unsaved_dialog_cancel_button")
            ) {
                Text(
                    text = "Cancel",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textSecondary
                )
            }
        }
    )
}

@Composable
private fun FindReplaceBar(
    state: FindReplaceState,
    onQueryChanged: (String) -> Unit,
    onReplaceTextChanged: (String) -> Unit,
    onToggleCaseSensitive: () -> Unit,
    onToggleShowReplace: () -> Unit,
    onFindPrevious: () -> Unit,
    onFindNext: () -> Unit,
    onReplaceOne: () -> Unit,
    onReplaceAll: () -> Unit,
    onClose: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surface)
            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
            .animateContentSize(animationSpec = codeveanQuickSpring())
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("weave_find_replace_bar"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Find row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            IconButton(
                onClick = onToggleShowReplace,
                modifier = Modifier
                    .defaultMinSize(minWidth = 40.dp, minHeight = 48.dp)
                    .testTag("find_toggle_replace_row")
            ) {
                Icon(
                    imageVector = Icons.Rounded.UnfoldMore,
                    contentDescription = stringResource(R.string.weave_toggle_replace_cd),
                    tint = if (state.showReplace) colors.textPrimary else colors.textMuted,
                    modifier = Modifier.size(18.dp)
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                BasicTextField(
                    value = state.query,
                    onValueChange = onQueryChanged,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = RobotoMonoFontFamily,
                        color = colors.textPrimary
                    ),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("find_query_input"),
                    decorationBox = { inner ->
                        if (state.query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.weave_find_placeholder),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                        inner()
                    }
                )
            }

            // Case-sensitive Aa toggle
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 32.dp, minHeight = 32.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (state.caseSensitive) colors.surfaceElevated else colors.canvas)
                    .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
                    .clickable(role = Role.Checkbox, onClick = onToggleCaseSensitive)
                    .padding(horizontal = 6.dp)
                    .testTag("find_case_sensitive_toggle"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Aa",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = if (state.caseSensitive) colors.textPrimary else colors.textMuted
                )
            }

            IconButton(
                onClick = onFindPrevious,
                modifier = Modifier
                    .defaultMinSize(minWidth = 40.dp, minHeight = 48.dp)
                    .testTag("find_prev_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.weave_find_prev_cd),
                    tint = colors.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(
                onClick = onFindNext,
                modifier = Modifier
                    .defaultMinSize(minWidth = 40.dp, minHeight = 48.dp)
                    .testTag("find_next_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.weave_find_next_cd),
                    tint = colors.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .defaultMinSize(minWidth = 40.dp, minHeight = 48.dp)
                    .testTag("find_close_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.sheet_close_cd),
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        // Replace row
        if (state.showReplace) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = state.replaceText,
                        onValueChange = onReplaceTextChanged,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("replace_query_input"),
                        decorationBox = { inner ->
                            if (state.replaceText.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.weave_replace_placeholder),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted
                                )
                            }
                            inner()
                        }
                    )
                }

                FindActionChip(
                    label = stringResource(R.string.weave_replace_one),
                    onClick = onReplaceOne,
                    testTag = "replace_one_button"
                )
                FindActionChip(
                    label = stringResource(R.string.weave_replace_all),
                    onClick = onReplaceAll,
                    testTag = "replace_all_button"
                )
            }
        }
    }
}

@Composable
private fun FindActionChip(
    label: String,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 32.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surfaceElevated)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary
        )
    }
}

@Composable
private fun KeyboardAccessoryBar(
    settings: CodeveanSettings,
    language: EditorLanguage,
    isDirty: Boolean = false,
    onInsertToken: (String) -> Unit,
    onInsertSnippet: (String) -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onSaveFile: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val languageSnippets = remember(language) { SnippetCatalog.snippetsFor(language) }
    val visibleTokens = buildList {
        if (settings.accessoryTabKey) add("TAB")
        if (settings.accessoryPairedSymbols) {
            add("{}")
            add("()")
            add("[]")
        }
        if (settings.accessoryQuickOperators) {
            add(";")
            add("->")
            add("=")
        }
        if (settings.accessoryExtraSymbols) {
            add("|")
            add("\\")
            add(":")
            add("\"\"")
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("weave_keyboard_accessory_bar"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Save placed near the front; highlighted with soft accent only when buffer is dirty
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (isDirty) colors.accentSoft else colors.surfaceElevated)
                .border(
                    width = 1.dp,
                    color = if (isDirty) colors.accent.copy(alpha = 0.55f) else colors.hairline,
                    shape = RoundedCornerShape(8.dp)
                )
                .clickable(role = Role.Button, onClick = onSaveFile)
                .padding(horizontal = 11.dp, vertical = 8.dp)
                .testTag("weave_accessory_save"),
            contentAlignment = Alignment.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Save,
                    contentDescription = stringResource(R.string.weave_save_cd),
                    tint = if (isDirty) colors.accent else colors.textPrimary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "Save",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (isDirty) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = if (isDirty) colors.accent else colors.textPrimary
                )
            }
        }

        if (settings.accessoryUndoRedo) {
            AccessoryIconKey(
                icon = Icons.AutoMirrored.Rounded.Undo,
                contentDescription = stringResource(R.string.weave_undo_cd),
                onClick = onUndo,
                testTag = "accessory_undo"
            )
            AccessoryIconKey(
                icon = Icons.AutoMirrored.Rounded.Redo,
                contentDescription = stringResource(R.string.weave_redo_cd),
                onClick = onRedo,
                testTag = "accessory_redo"
            )
        }
        if (settings.accessoryCursorControls) {
            AccessoryIconKey(
                icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.weave_cursor_left_cd),
                onClick = onMoveLeft,
                testTag = "accessory_cursor_left"
            )
            AccessoryIconKey(
                icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.weave_cursor_right_cd),
                onClick = onMoveRight,
                testTag = "accessory_cursor_right"
            )
        }

        visibleTokens.forEach { token ->
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { onInsertToken(token) }
                    .padding(horizontal = 11.dp, vertical = 8.dp)
                    .testTag("accessory_token_$token"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (token == "TAB") "Tab" else token,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 12.5.sp
                    ),
                    color = colors.textPrimary
                )
            }
        }

        languageSnippets.forEach { snippet ->
            Box(
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { onInsertSnippet(snippet.body) }
                    .padding(horizontal = 11.dp, vertical = 8.dp)
                    .testTag("accessory_snippet_${snippet.label}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = snippet.label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 12.sp
                    ),
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun AccessoryIconKey(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 8.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = colors.textPrimary,
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
private fun WeaveEmptyWorkspaceView(
    onOpenProjects: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = CodeveanIcons.CodeSlash,
                    contentDescription = null,
                    tint = colors.textPrimary,
                    modifier = Modifier.size(26.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.weave_empty_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary
            )
            Spacer(modifier = Modifier.height(22.dp))
            PrimaryPillButton(
                text = stringResource(R.string.weave_open_projects_cta),
                onClick = onOpenProjects,
                testTag = "weave_empty_open_projects_button"
            )
        }
    }
}

internal fun extractExportableConsoleOutput(
    runBuild: RunBuildState,
    targetRelativePath: String?
): String? {
    if (runBuild.logs.isEmpty()) return null
    val belongsToFile = targetRelativePath == null ||
        runBuild.targetFilePath == null ||
        runBuild.targetFilePath == targetRelativePath ||
        runBuild.executionScope == RunExecutionScope.WHOLE_PROJECT
    if (!belongsToFile) return null
    val outputLines = runBuild.logs
        .map { it.text.trimEnd() }
        .filter { text ->
            text.isNotBlank() &&
                !text.startsWith("$ codevean run ") &&
                !text.startsWith("> Preparing ") &&
                !text.startsWith("> Scanning workspace ") &&
                !text.startsWith("> Running static check") &&
                !text.startsWith("> Found ") &&
                !text.startsWith("✓ Static syntax check passed") &&
                !text.startsWith("✓ Loaded document for offline preview")
        }
    return outputLines.takeIf { it.isNotEmpty() }?.joinToString("\n")
}

internal fun computeSelectionLineRangeLabel(
    fullContent: String,
    selection: String
): String? {
    val normalizedSelection = selection.replace("\r\n", "\n").trimEnd('\n')
    if (normalizedSelection.isBlank()) return null
    val normalizedContent = fullContent.replace("\r\n", "\n")
    val idx = normalizedContent.indexOf(normalizedSelection)
    if (idx < 0) return null
    val startLine = normalizedContent.substring(0, idx).count { it == '\n' } + 1
    val endLine = startLine + normalizedSelection.count { it == '\n' }
    return if (startLine == endLine) "line $startLine" else "lines $startLine-$endLine"
}

@Composable
private fun QuickOpenTopBar(
    quickOpenFile: QuickOpenFileState,
    onRunClick: () -> Unit,
    onAskCoreClick: () -> Unit,
    onImportClick: () -> Unit,
    onCloseClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val scrollState = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceSubtle)
            .horizontalScroll(scrollState)
            .padding(start = 12.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)
            .testTag("quick_open_top_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Filename badge
        Row(
            modifier = Modifier
                .clip(colors.pillShape)
                .background(colors.canvas)
                .border(1.dp, colors.hairlineStrong, colors.pillShape)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("quick_open_filename_badge"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(colors.accent)
            )
            Text(
                text = quickOpenFile.fileName,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (quickOpenFile.isRunnable) {
            QuickOpenActionChip(
                label = stringResource(R.string.quick_open_run),
                icon = Icons.Rounded.PlayArrow,
                highlighted = true,
                onClick = onRunClick,
                testTag = "quick_open_run_button"
            )
        }

        QuickOpenActionChip(
            label = stringResource(R.string.quick_open_ask_core),
            icon = Icons.Outlined.School,
            highlighted = false,
            onClick = onAskCoreClick,
            testTag = "quick_open_ask_core_button"
        )

        QuickOpenActionChip(
            label = stringResource(R.string.quick_open_import),
            icon = Icons.Outlined.Folder,
            highlighted = false,
            onClick = onImportClick,
            testTag = "quick_open_import_button"
        )

        IconButton(
            onClick = onCloseClick,
            modifier = Modifier.testTag("quick_open_close_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.quick_open_close_cd),
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun QuickOpenActionChip(
    label: String,
    icon: ImageVector,
    highlighted: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(colors.pillShape)
            .background(if (highlighted) colors.accent else colors.canvas)
            .border(
                width = 1.dp,
                color = if (highlighted) colors.accent else colors.hairlineStrong,
                shape = colors.pillShape
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlighted) colors.canvas else colors.textPrimary,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = if (highlighted) colors.canvas else colors.textPrimary,
                maxLines = 1
            )
        }
    }
}
