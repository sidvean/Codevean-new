package com.sidvean.codevean.core.navigation

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.auth.findActivity
import com.sidvean.codevean.core.data.runtime.ApkInstallResult
import com.sidvean.codevean.core.data.runtime.ApkInstaller
import com.sidvean.codevean.core.data.workspace.PracticalPdfExporter
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.openInSystemFiles
import com.sidvean.codevean.feature.core.CoreScreen
import com.sidvean.codevean.feature.core.CoreUiState
import com.sidvean.codevean.feature.core.CoreViewModel
import com.sidvean.codevean.feature.core.EditorCoreSplitScreen
import com.sidvean.codevean.feature.core.LearnModeScreen
import com.sidvean.codevean.feature.core.ReviewEditScreen
import com.sidvean.codevean.feature.projects.ProjectsLoadState
import com.sidvean.codevean.feature.projects.ProjectsUiState
import com.sidvean.codevean.feature.projects.ProjectsViewModel
import com.sidvean.codevean.feature.social.CreateStoryMode
import com.sidvean.codevean.feature.social.SocialViewModel
import com.sidvean.codevean.feature.tools.GitHubBuildsScreen
import com.sidvean.codevean.feature.tools.ToolsUiState
import com.sidvean.codevean.feature.tools.ToolsViewModel
import com.sidvean.codevean.feature.weave.QuickOpenImportSheet
import com.sidvean.codevean.feature.weave.WeaveScreen
import com.sidvean.codevean.feature.weave.WeaveUiState
import com.sidvean.codevean.feature.weave.WeaveViewModel
import kotlinx.coroutines.launch
import java.io.File

internal fun NavGraphBuilder.workspaceNavGraph(
    context: Context,
    navController: NavHostController,
    pagerState: PagerState,
    projectsViewModel: ProjectsViewModel,
    weaveViewModel: WeaveViewModel,
    coreViewModel: CoreViewModel,
    toolsViewModel: ToolsViewModel,
    socialViewModel: SocialViewModel,
    projectsUiState: ProjectsUiState,
    weaveUiState: WeaveUiState,
    coreUiState: CoreUiState,
    toolsUiState: ToolsUiState,
    isDockHidden: Boolean,
    isCoreDrawerOpen: Boolean,
    onCoreDrawerOpenChanged: (Boolean) -> Unit,
    onExitWorkspace: () -> Unit,
    onNavigateToTab: (WorkspaceTab) -> Unit,
    onShowSnackbar: (String) -> Unit,
    onToggleDockVisibility: () -> Unit,
    onSetDockHidden: (Boolean) -> Unit,
    onLaunchCopilotAuth: () -> Unit,
    onWorkspaceRunButtonBoundsChanged: (Rect) -> Unit,
    requestCoreNotificationsForBackgroundJob: (String) -> Unit,
    popRouteSafely: (String) -> Unit,
    onOpenShareToStory: (StoryComposerPrefill) -> Unit
) {
    composable(route = ROUTE_WORKSPACE) {
        val coroutineScope = rememberCoroutineScope()
        BackHandler(enabled = true) {
            if (isDockHidden) {
                onSetDockHidden(false)
            } else if (pagerState.currentPage != WorkspaceTab.CODE.ordinal) {
                coroutineScope.launch {
                    pagerState.animateScrollToPage(
                        page = WorkspaceTab.CODE.ordinal,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMedium)
                    )
                }
            } else {
                onExitWorkspace()
            }
        }

        HorizontalPager(
            state = pagerState,
            userScrollEnabled = false,
            beyondViewportPageCount = 0,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
                when (WorkspaceTab.entries[page]) {
                    WorkspaceTab.CODE -> {
                        val quickAccessResults = remember(
                            weaveUiState.commandsQuery,
                            weaveUiState.commandsFilter,
                            weaveUiState.fileTree,
                            weaveUiState.symbols,
                            weaveUiState.settings.wordWrap,
                            weaveUiState.aiAutocompleteEnabled,
                            weaveUiState.isAiProviderConfigured
                        ) {
                            weaveViewModel.buildQuickAccessResults(weaveUiState)
                        }
                        var showQuickOpenImportSheet by remember { mutableStateOf(false) }
                        val availableWorkspaces = (projectsUiState.loadState as? ProjectsLoadState.Content)
                            ?.workspaces
                            .orEmpty()
                        WeaveScreen(
                            uiState = weaveUiState,
                            quickAccessResults = quickAccessResults,
                            onNavigateToProjects = onExitWorkspace,
                            onSetSurfaceMode = weaveViewModel::setSurfaceMode,
                            onToggleFilesSearch = weaveViewModel::toggleFilesSearch,
                            onFilesSearchQueryChanged = weaveViewModel::onFilesSearchQueryChanged,
                            onOpenFile = { path, line, col -> weaveViewModel.openFile(path, line, col) },
                            onConsumePendingJump = weaveViewModel::consumePendingJump,
                            onSelectTab = weaveViewModel::selectTab,
                            onCloseTab = weaveViewModel::closeTab,
                            onEditorTextChanged = weaveViewModel::onEditorTextChanged,
                            onTabDirty = weaveViewModel::markTabDirty,
                            onCursorPositionChanged = weaveViewModel::onCursorPositionChanged,
                            onSaveFile = weaveViewModel::saveActiveFile,
                            onToggleFindReplace = weaveViewModel::toggleFindReplace,
                            onFindQueryChanged = weaveViewModel::onFindQueryChanged,
                            onReplaceTextChanged = weaveViewModel::onReplaceTextChanged,
                            onToggleFindCaseSensitive = weaveViewModel::toggleFindCaseSensitive,
                            onToggleFindShowReplace = weaveViewModel::toggleFindShowReplace,
                            onToggleFolder = weaveViewModel::toggleFolderCollapsed,
                            onNewFileClick = weaveViewModel::openNewFileDialog,
                            onNewFolderClick = weaveViewModel::openNewFolderDialog,
                            onRenameEntryClick = weaveViewModel::openRenameDialog,
                            onDeleteEntryClick = weaveViewModel::openDeleteEntryDialog,
                            onShowInFilesEntryClick = { relativePath ->
                                val projectPath = weaveUiState.activeProject?.workspacePath
                                if (!projectPath.isNullOrBlank()) {
                                    openInSystemFiles(
                                        context = context,
                                        targetFile = File(projectPath, relativePath),
                                        workspacesRoot = WorkspaceFileManager(context).workspacesRoot,
                                        onShowMessage = onShowSnackbar
                                    )
                                }
                            },
                            onFilesDialogInputChanged = weaveViewModel::updateFilesDialogInput,
                            onDismissFilesDialog = weaveViewModel::dismissFilesDialog,
                            onSubmitFilesDialog = weaveViewModel::submitFilesDialog,
                            onCreateFromTemplate = weaveViewModel::createFileFromStarterTemplate,
                            onOpenTerminal = weaveViewModel::openTerminal,
                            onDismissTerminal = weaveViewModel::dismissTerminal,
                            onSelectTerminalTab = weaveViewModel::selectTerminalTab,
                            onShellInputChanged = weaveViewModel::onShellInputChanged,
                            onSubmitShellCommand = weaveViewModel::submitShellCommand,
                            onStartRunAndBuild = weaveViewModel::startRunAndBuild,
                            onStopRunAndBuild = weaveViewModel::stopRunAndBuild,
                            onSelectRunBuildTab = weaveViewModel::selectRunBuildTab,
                            onDismissRunBuild = weaveViewModel::dismissRunBuildSheet,
                            onSetTerminalFontSize = weaveViewModel::setTerminalFontSize,
                            onRunStdinChanged = weaveViewModel::onRunStdinChanged,
                            onInteractiveInputChanged = weaveViewModel::onInteractiveInputChanged,
                            onSubmitInteractiveInput = weaveViewModel::submitInteractiveInput,
                            onInstallDebugApk = {
                                val apkPath = weaveUiState.runBuild.downloadedApkPath
                                if (apkPath.isNullOrBlank()) {
                                    onShowSnackbar("No downloaded APK yet. Link a GitHub repo and run Actions first.")
                                } else {
                                    when (val res = ApkInstaller.installDebugApk(context, File(apkPath))) {
                                        ApkInstallResult.LaunchedInstaller ->
                                            onShowSnackbar("Launched Android Package Installer.")
                                        ApkInstallResult.PermissionSettingsOpened ->
                                            onShowSnackbar("Allow 'Install unknown apps' for Codevean, then tap Install APK again.")
                                        is ApkInstallResult.Error ->
                                            onShowSnackbar(res.message)
                                    }
                                }
                            },
                            onShareApk = {
                                val apkPath = weaveUiState.runBuild.downloadedApkPath
                                if (apkPath.isNullOrBlank()) {
                                    onShowSnackbar("No downloaded APK available to share yet.")
                                } else {
                                    ApkInstaller.shareApk(context, File(apkPath)).onFailure { err ->
                                        onShowSnackbar(err.message ?: "Unable to share APK.")
                                    }
                                }
                            },
                            onOpenCommands = weaveViewModel::openCommandsPalette,
                            onDismissCommands = weaveViewModel::dismissCommandsPalette,
                            onCommandsQueryChanged = weaveViewModel::onCommandsQueryChanged,
                            onCommandsFilterSelected = weaveViewModel::onCommandsFilterSelected,
                            onQuickAccessItemSelected = weaveViewModel::executeQuickAccessItem,
                            isGitHubConnected = toolsUiState.github.hasGitHubToken,
                            gitHubUserLogin = toolsUiState.github.gitHubUserLogin,
                            linkedRepoSlug = toolsUiState.github.repoSlug.takeIf { toolsUiState.github.isLinkedToGitHub },
                            isTermuxReady = toolsUiState.isTermuxInstalled && toolsUiState.hasTermuxPermission,
                            isStartingCodespace = toolsUiState.github.isStartingCodespace,
                            onOpenCloudShell = {
                                if (toolsUiState.github.hasGitHubToken) {
                                    toolsViewModel.openCloudShell()
                                } else {
                                    onNavigateToTab(WorkspaceTab.GITHUB)
                                    onShowSnackbar("Sign in with GitHub or add a PAT to launch Codespaces Cloud Shell.")
                                }
                            },
                            onFlushViewport = weaveViewModel::onFlushTabViewport,
                            onConfirmUnsavedSave = weaveViewModel::confirmUnsavedPromptSave,
                            onConfirmUnsavedDiscard = weaveViewModel::confirmUnsavedPromptDiscard,
                            onDismissUnsavedPrompt = weaveViewModel::dismissUnsavedPrompt,
                            onKeepLocalBufferForExternalChange = weaveViewModel::keepLocalBufferForExternalChange,
                            onReloadTabFromDisk = weaveViewModel::reloadTabFromDisk,
                            onFormatActiveFile = weaveViewModel::formatActiveFile,
                            onOpenWorkspaceSearch = weaveViewModel::openWorkspaceSearch,
                            onDismissWorkspaceSearch = weaveViewModel::dismissWorkspaceSearch,
                            onWorkspaceSearchQueryChanged = weaveViewModel::onWorkspaceSearchQueryChanged,
                            onWorkspaceReplaceTextChanged = weaveViewModel::onWorkspaceReplaceTextChanged,
                            onToggleWorkspaceSearchCase = weaveViewModel::toggleWorkspaceSearchCase,
                            onToggleWorkspaceSearchRegex = weaveViewModel::toggleWorkspaceSearchRegex,
                            onToggleWorkspaceSearchReplace = weaveViewModel::toggleWorkspaceSearchReplace,
                            onReplaceAllInWorkspace = weaveViewModel::replaceAllInWorkspace,
                            onRunQuickTerminalCommand = weaveViewModel::runTerminalQuickCommand,
                            onSaveTerminalPreset = weaveViewModel::saveCurrentInputAsPreset,
                            onFixProblemWithCore = { diag ->
                                coreViewModel.launchContextualPrompt(
                                    "Please inspect and fix the diagnostic in `${diag.filePath}` at line ${diag.line}, col ${diag.column}: ${diag.message}"
                                )
                                onNavigateToTab(WorkspaceTab.CORE)
                            },
                            onAskCoreWithSelection = { prompt ->
                                coreViewModel.launchContextualPrompt(prompt)
                                onNavigateToTab(WorkspaceTab.CORE)
                            },
                            onAskCoreToFixBuild = { prompt ->
                                coreViewModel.launchContextualPrompt(prompt)
                                onNavigateToTab(WorkspaceTab.CORE)
                            },
                            onToggleAiAutocomplete = weaveViewModel::toggleAiAutocomplete,
                            onAcceptGhostSuggestion = weaveViewModel::onGhostSuggestionAccepted,
                            onDismissGhostSuggestion = weaveViewModel::dismissGhostSuggestion,
                            isDockHidden = isDockHidden,
                            onToggleDockVisibility = onToggleDockVisibility,
                            onShareToStory = { code, language, repoSlug ->
                                if (!projectsUiState.account.isGitHubConnected) {
                                    onShowSnackbar("Connect GitHub in Profile to post a 24h Story.")
                                } else {
                                    val workspaces = (projectsUiState.loadState as? ProjectsLoadState.Content)
                                        ?.workspaces
                                        .orEmpty()
                                    socialViewModel.loadLocalWorkspaceSnippets(workspaces)
                                    socialViewModel.clearStoryCreateError()
                                    onOpenShareToStory(
                                        StoryComposerPrefill(
                                            code = code,
                                            language = language,
                                            repoSlug = repoSlug,
                                            mode = CreateStoryMode.CODE_CARD
                                        )
                                    )
                                }
                            },
                            onExportPracticalPdf = { fileName, sourceCode, consoleOutput ->
                                val activeProjectName = weaveUiState.activeProject?.name ?: "Codevean"
                                val handle = projectsUiState.account.resolvedHandle
                                coroutineScope.launch {
                                    PracticalPdfExporter
                                        .exportAndSharePracticalPdf(
                                            context = context,
                                            fileName = fileName,
                                            projectName = activeProjectName,
                                            sourceCode = sourceCode,
                                            consoleOutput = consoleOutput,
                                            authorHandle = handle
                                        )
                                        .onFailure { err ->
                                            onShowSnackbar(
                                                err.message ?: context.getString(R.string.weave_export_pdf_failed)
                                            )
                                        }
                                }
                            },
                            onExportRawFile = { fileName, content ->
                                coroutineScope.launch {
                                    PracticalPdfExporter
                                        .exportAndShareRawFile(
                                            context = context,
                                            fileName = fileName,
                                            content = content
                                        )
                                        .onFailure { err ->
                                            onShowSnackbar(
                                                err.message ?: context.getString(R.string.weave_export_file_failed)
                                            )
                                        }
                                }
                            },
                            isTabActive = pagerState.currentPage == WorkspaceTab.CODE.ordinal,
                            onRunButtonBoundsChanged = onWorkspaceRunButtonBoundsChanged,
                            onOpenSignIn = {
                                projectsViewModel.refreshAccountStatus()
                                navController.navigate(ROUTE_PROFILE) { launchSingleTop = true }
                            },
                            onQuickOpenAskCore = { fileName, content, language ->
                                val langTag = language.name.lowercase()
                                val snippet = if (content.length > 12_000) {
                                    content.take(12_000) + "\n// ... (truncated for prompt)"
                                } else {
                                    content
                                }
                                coreViewModel.launchContextualPrompt(
                                    "Explain `$fileName`:\n\n```$langTag\n$snippet\n```"
                                )
                                onNavigateToTab(WorkspaceTab.CORE)
                            },
                            onQuickOpenImportClick = {
                                showQuickOpenImportSheet = true
                            },
                            onQuickOpenClose = {
                                weaveViewModel.clearQuickOpenMode()
                                if (availableWorkspaces.isEmpty()) {
                                    onExitWorkspace()
                                }
                            }
                        )
                        val activeQuickOpenFile = weaveUiState.quickOpenFile
                        if (showQuickOpenImportSheet && activeQuickOpenFile != null) {
                            QuickOpenImportSheet(
                                quickOpenFile = activeQuickOpenFile,
                                existingWorkspaces = availableWorkspaces,
                                onCreateNewProject = {
                                    showQuickOpenImportSheet = false
                                    weaveViewModel.importQuickOpenFileToNewProject { projectId, relPath ->
                                        projectsViewModel.openWorkspace(projectId)
                                        weaveViewModel.openFreshWorkspaceFile(projectId, relPath)
                                    }
                                },
                                onImportToExisting = { workspace ->
                                    showQuickOpenImportSheet = false
                                    weaveViewModel.importQuickOpenFileToExistingProject(workspace) { projectId, relPath ->
                                        projectsViewModel.openWorkspace(projectId)
                                        weaveViewModel.openFreshWorkspaceFile(projectId, relPath)
                                    }
                                },
                                onDismiss = { showQuickOpenImportSheet = false }
                            )
                        }
                    }

                    WorkspaceTab.CORE -> {
                        CoreScreen(
                            uiState = coreUiState,
                            composerInputFlow = coreViewModel.composerInput,
                            onComposerInputChanged = coreViewModel::onComposerInputChanged,
                            onToggleAttachmentChips = coreViewModel::toggleAttachmentChipsRow,
                            onToggleContextChip = coreViewModel::toggleContextChip,
                            onSendMessage = coreViewModel::sendMessage,
                            onStopStreaming = coreViewModel::stopStreaming,
                            onQuickPromptClick = coreViewModel::sendQuickPrompt,
                            onNewChatClick = coreViewModel::startNewChat,
                            onOpenSplitView = { navController.navigate(ROUTE_CORE_SPLIT) { launchSingleTop = true } },
                            onSelectThread = coreViewModel::selectThread,
                            onDrawerSearchChanged = coreViewModel::onDrawerSearchQueryChanged,
                            onOpenModelSheet = coreViewModel::openModelPermissionsSheet,
                            onDismissModelSheet = coreViewModel::dismissModelPermissionsSheet,
                            onSelectProvider = coreViewModel::selectProvider,
                            onSelectModel = coreViewModel::selectModel,
                            onSelectPermissionMode = coreViewModel::selectPermissionMode,
                            onToggleWriteInlineExpand = coreViewModel::toggleInlineDiffExpanded,
                            onOpenFullReviewEdit = { writeId ->
                                coreViewModel.openReviewForWriteGate(writeId)
                                navController.navigate(ROUTE_CORE_REVIEW) { launchSingleTop = true }
                            },
                            onAcceptWriteGate = { writeId -> coreViewModel.acceptWriteApproval(writeId) },
                            onRejectWriteGate = coreViewModel::rejectWriteApproval,
                            onExplainInLearnMode = { writeId ->
                                coreViewModel.openLearnModeForWriteGate(writeId)
                                navController.navigate(ROUTE_CORE_LEARN) { launchSingleTop = true }
                            },
                            onDenyExecuteGate = coreViewModel::denyExecuteCommand,
                            onAllowSessionExecuteGate = { execId ->
                                requestCoreNotificationsForBackgroundJob(execId)
                                coreViewModel.approveExecuteCommand(execId, allowForSession = true)
                            },
                            onRunOnceExecuteGate = { execId ->
                                requestCoreNotificationsForBackgroundJob(execId)
                                coreViewModel.approveExecuteCommand(execId, allowForSession = false)
                            },
                            onRetryAfterError = coreViewModel::retryAfterError,
                            onDismissInlineError = coreViewModel::dismissInlineError,
                            onDismissAttachmentSheet = coreViewModel::dismissAttachmentSheet,
                            onAttachCameraPhoto = { uri -> coreViewModel.attachImageUri(uri, fromCamera = true) },
                            onAttachGalleryPhoto = { uri -> coreViewModel.attachImageUri(uri, fromCamera = false) },
                            onAttachDocumentFile = coreViewModel::attachDocumentUri,
                            onLoadGitHubRepos = coreViewModel::loadGitHubReposForAttachment,
                            onSelectGitHubRepo = coreViewModel::attachGitHubRepo,
                            onConnectGitHub = {
                                toolsViewModel.refreshGitHubTokenState()
                                onNavigateToTab(WorkspaceTab.GITHUB)
                            },
                            onOpenAiSettings = {
                                navController.navigate(ROUTE_TOOLS_AI_BRAIN) { launchSingleTop = true }
                            },
                            onReconnectGitHub = {
                                val activity = context.findActivity()
                                if (activity != null) {
                                    coreViewModel.reconnectGitHubAndRetry(activity)
                                } else {
                                    toolsViewModel.refreshGitHubTokenState()
                                    onNavigateToTab(WorkspaceTab.GITHUB)
                                }
                            },
                            onSignInWithCopilot = onLaunchCopilotAuth,
                            onRemoveAttachment = coreViewModel::removePendingAttachment,
                            onAttachmentStatus = coreViewModel::reportAttachmentStatus,
                            onOpenCheckpointsSheet = coreViewModel::openCheckpointsSheet,
                            onDismissCheckpointsSheet = coreViewModel::dismissCheckpointsSheet,
                            onRestoreCheckpoint = coreViewModel::restoreCheckpoint,
                            onDeleteCheckpoint = coreViewModel::deleteCheckpoint,
                            onRegenerateMessage = coreViewModel::regenerateAssistantMessage,
                            onContinueTurn = coreViewModel::continueAgentTurn,
                            onToggleAutoContinue = coreViewModel::toggleAutoContinueEnabled,
                            onSwitchModelAndResume = coreViewModel::openModelPickerForResume,
                            onMakePrompt = coreViewModel::generateMilestoneSpec,
                            onEditMilestonePlan = coreViewModel::openMilestoneEditor,
                            onDismissMilestoneEditor = coreViewModel::dismissMilestoneEditor,
                            onSaveMilestoneEdits = coreViewModel::saveMilestoneEdits,
                            onDismissMilestoneSpec = coreViewModel::dismissMilestoneSpec,
                            onStartMilestoneBuild = coreViewModel::startMilestoneBuild,
                            onRunNextMilestone = coreViewModel::runNextMilestone,
                            onRetryMilestone = coreViewModel::retryCurrentMilestone,
                            onSwitchModelForMilestone = coreViewModel::switchModelAndResumeMilestone,
                            onEditUserMessage = coreViewModel::startEditingUserMessage,
                            onCancelEditingMessage = coreViewModel::cancelEditingUserMessage,
                            onNavigateToProjects = onExitWorkspace,
                            onOpenFileInWeave = { relativePath ->
                                weaveViewModel.openFile(relativePath)
                                onNavigateToTab(WorkspaceTab.CODE)
                            },
                            onRefreshQuota = { coreViewModel.refreshCopilotUsage(force = true) },
                            isDockHidden = isDockHidden,
                            onToggleDockVisibility = onToggleDockVisibility,
                            onSetDockHidden = onSetDockHidden,
                            onDrawerOpenChanged = onCoreDrawerOpenChanged,
                            isTabActive = pagerState.currentPage == WorkspaceTab.CORE.ordinal
                        )
                    }

                    WorkspaceTab.GITHUB -> {
                        GitHubBuildsContent(
                            toolsUiState = toolsUiState,
                            toolsViewModel = toolsViewModel,
                            coreViewModel = coreViewModel,
                            navController = navController,
                            isWorkspaceTab = true,
                            onNavigateBack = onExitWorkspace,
                            onNavigateToTab = onNavigateToTab,
                            onShowSnackbar = onShowSnackbar
                        )
                    }
                }
            }
        }
    }

    composable(route = ROUTE_CORE_REVIEW) {
        val activeWriteGate = coreUiState.activeReviewWriteApproval
        val popReviewSafely: () -> Unit = {
            popRouteSafely(ROUTE_CORE_REVIEW)
        }
        ReviewEditScreen(
            writeApproval = activeWriteGate,
            sideBySideOverride = coreUiState.isReviewSideBySideOverride,
            onToggleDiffLayout = coreViewModel::toggleReviewDiffLayout,
            onNavigateBack = popReviewSafely,
            onAccept = { editedLines ->
                val targetId = activeWriteGate?.id
                if (targetId != null) {
                    coreViewModel.acceptWriteApproval(targetId, editedLines)
                }
                popReviewSafely()
            },
            onReject = {
                val targetId = activeWriteGate?.id
                if (targetId != null) {
                    coreViewModel.rejectWriteApproval(targetId)
                }
                popReviewSafely()
            },
            onExplainInLearnMode = {
                coreViewModel.openLearnModeForWriteGate(activeWriteGate?.id)
                navController.navigate(ROUTE_CORE_LEARN) { launchSingleTop = true }
            }
        )
    }

    composable(route = ROUTE_CORE_SPLIT) {
        EditorCoreSplitScreen(
            coreUiState = coreUiState,
            composerInputFlow = coreViewModel.composerInput,
            weaveUiState = weaveUiState,
            onSplitRatioDelta = coreViewModel::updateSplitRatio,
            onEditorTextChanged = weaveViewModel::onEditorTextChanged,
            onTabDirty = weaveViewModel::markTabDirty,
            onCursorPositionChanged = weaveViewModel::onCursorPositionChanged,
            onFlushViewport = weaveViewModel::onFlushTabViewport,
            onConsumePendingJump = weaveViewModel::consumePendingJump,
            onComposerInputChanged = coreViewModel::onComposerInputChanged,
            onToggleAttachmentChips = coreViewModel::toggleAttachmentChipsRow,
            onToggleContextChip = coreViewModel::toggleContextChip,
            onSendMessage = coreViewModel::sendMessage,
            onStopStreaming = coreViewModel::stopStreaming,
            onExpandCore = {
                popRouteSafely(ROUTE_CORE_SPLIT)
            },
            onReviewEdit = {
                coreViewModel.openReviewForWriteGate(coreUiState.latestWriteApproval?.id)
                navController.navigate(ROUTE_CORE_REVIEW) { launchSingleTop = true }
            },
            onToggleWriteInlineExpand = coreViewModel::toggleInlineDiffExpanded,
            onOpenFullReviewEdit = { writeId ->
                coreViewModel.openReviewForWriteGate(writeId)
                navController.navigate(ROUTE_CORE_REVIEW) { launchSingleTop = true }
            },
            onAcceptWriteGate = { writeId -> coreViewModel.acceptWriteApproval(writeId) },
            onRejectWriteGate = coreViewModel::rejectWriteApproval,
            onExplainInLearnMode = { writeId ->
                coreViewModel.openLearnModeForWriteGate(writeId)
                navController.navigate(ROUTE_CORE_LEARN) { launchSingleTop = true }
            },
            onDenyExecuteGate = coreViewModel::denyExecuteCommand,
            onAllowSessionExecuteGate = { execId ->
                requestCoreNotificationsForBackgroundJob(execId)
                coreViewModel.approveExecuteCommand(execId, allowForSession = true)
            },
            onRunOnceExecuteGate = { execId ->
                requestCoreNotificationsForBackgroundJob(execId)
                coreViewModel.approveExecuteCommand(execId, allowForSession = false)
            },
            onDismissAttachmentSheet = coreViewModel::dismissAttachmentSheet,
            onAttachCameraPhoto = { uri -> coreViewModel.attachImageUri(uri, fromCamera = true) },
            onAttachGalleryPhoto = { uri -> coreViewModel.attachImageUri(uri, fromCamera = false) },
            onAttachDocumentFile = coreViewModel::attachDocumentUri,
            onLoadGitHubRepos = coreViewModel::loadGitHubReposForAttachment,
            onSelectGitHubRepo = coreViewModel::attachGitHubRepo,
            onConnectGitHub = {
                toolsViewModel.refreshGitHubTokenState()
                onNavigateToTab(WorkspaceTab.GITHUB)
            },
            onRemoveAttachment = coreViewModel::removePendingAttachment,
            onAttachmentStatus = coreViewModel::reportAttachmentStatus,
            onRefreshQuota = { coreViewModel.refreshCopilotUsage(force = true) }
        )
    }

    composable(route = ROUTE_CORE_LEARN) {
        LearnModeScreen(
            learnState = coreUiState.learnState,
            onTogglePause = coreViewModel::toggleLearnPause,
            onSelectStep = coreViewModel::selectLearnStep,
            onPreviousStep = coreViewModel::previousLearnStep,
            onNextStep = coreViewModel::nextLearnStep,
            onApplyAndFinish = {
                val targetId = coreUiState.learnState.sourceWriteGateId
                    ?: coreUiState.latestWriteApproval?.id
                if (targetId != null) {
                    coreViewModel.acceptWriteApproval(targetId)
                }
                onNavigateToTab(WorkspaceTab.CORE)
            },
            onClose = {
                popRouteSafely(ROUTE_CORE_LEARN)
            }
        )
    }
}

@Composable
internal fun GitHubBuildsContent(
    toolsUiState: ToolsUiState,
    toolsViewModel: ToolsViewModel,
    coreViewModel: CoreViewModel,
    navController: NavHostController,
    isWorkspaceTab: Boolean,
    onNavigateBack: () -> Unit,
    onNavigateToTab: (WorkspaceTab) -> Unit,
    onShowSnackbar: (String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    GitHubBuildsScreen(
        uiState = toolsUiState,
        onNavigateBack = onNavigateBack,
        onOpenTokenEditor = toolsViewModel::openGitHubTokenEditor,
        onCloseTokenEditor = toolsViewModel::closeGitHubTokenEditor,
        onTokenDraftChanged = toolsViewModel::onGitHubTokenDraftChanged,
        onSaveToken = toolsViewModel::saveGitHubToken,
        onRemoveToken = toolsViewModel::removeGitHubToken,
        onOpenRepoPicker = toolsViewModel::openRepoPicker,
        onDismissRepoPicker = toolsViewModel::dismissRepoPicker,
        onLinkRepository = toolsViewModel::linkWorkspaceToRepo,
        onOpenBranchSelector = toolsViewModel::openBranchSelector,
        onDismissBranchSelector = toolsViewModel::dismissBranchSelector,
        onSelectBranch = toolsViewModel::selectGitHubBranch,
        onSyncNow = toolsViewModel::onSyncGitHubNow,
        onTriggerActionsBuild = toolsViewModel::triggerGitHubActionsBuild,
        onDownloadApk = {
            toolsViewModel.onDownloadBuildApk { apkFile ->
                when (val res = ApkInstaller.installDebugApk(context, apkFile)) {
                    ApkInstallResult.LaunchedInstaller ->
                        onShowSnackbar("Launched Android Package Installer for ${apkFile.name}.")
                    ApkInstallResult.PermissionSettingsOpened ->
                        onShowSnackbar("Enable 'Install unknown apps' for Codevean, then tap Install Debug APK.")
                    is ApkInstallResult.Error ->
                        onShowSnackbar(res.message)
                }
            }
        },
        onDownloadApkForRun = { runId, runNumber ->
            toolsViewModel.onDownloadBuildApkForRun(runId, runNumber) { apkFile ->
                when (val res = ApkInstaller.installDebugApk(context, apkFile)) {
                    ApkInstallResult.LaunchedInstaller ->
                        onShowSnackbar("Launched Android Package Installer for ${apkFile.name} (Run #$runNumber).")
                    ApkInstallResult.PermissionSettingsOpened ->
                        onShowSnackbar("Enable 'Install unknown apps' for Codevean, then tap Install Debug APK.")
                    is ApkInstallResult.Error ->
                        onShowSnackbar(res.message)
                }
            }
        },
        onInstallDownloadedApk = { apkFile ->
            when (val res = ApkInstaller.installDebugApk(context, apkFile)) {
                ApkInstallResult.LaunchedInstaller ->
                    onShowSnackbar("Launched Android Package Installer for ${apkFile.name}.")
                ApkInstallResult.PermissionSettingsOpened ->
                    onShowSnackbar("Enable 'Install unknown apps' for Codevean, then tap Install Debug APK again.")
                is ApkInstallResult.Error ->
                    onShowSnackbar(res.message)
            }
        },
        onOpenCloudShell = toolsViewModel::openCloudShell,
        onDismissCloudShell = toolsViewModel::dismissCloudShellSheet,
        onStopCodespace = toolsViewModel::stopCodespace,
        onOpenModifiedFileDiff = { modifiedItem ->
            coroutineScope.launch {
                val diff = toolsViewModel.buildDiffReviewForFile(modifiedItem)
                if (diff != null) {
                    coreViewModel.openReviewForCustomDiff(diff)
                    navController.navigate(ROUTE_CORE_REVIEW) { launchSingleTop = true }
                } else {
                    onShowSnackbar("Could not read ${modifiedItem.fileName} for diff view.")
                }
            }
        },
        onCommitMessageChanged = toolsViewModel::onCommitMessageChanged,
        onCommitAndPush = toolsViewModel::onCommitAndPush,
        onReconnectGitHub = {
            val activity = context.findActivity()
            if (activity != null) {
                toolsViewModel.reconnectGitHub(activity)
            } else {
                onShowSnackbar("Unable to launch GitHub reconnect from this window.")
            }
        },
        onOpenCreateRepoSheet = toolsViewModel::openCreateRepoSheet,
        onDismissCreateRepoSheet = toolsViewModel::dismissCreateRepoSheet,
        onCreateRepoNameChanged = toolsViewModel::onCreateRepoNameChanged,
        onCreateRepoDescriptionChanged = toolsViewModel::onCreateRepoDescriptionChanged,
        onCreateRepoPrivateChanged = toolsViewModel::onCreateRepoPrivateChanged,
        onSubmitCreateAndPushRepo = toolsViewModel::createAndPushGitHubRepo,
        onOpenPullPreviewSheet = toolsViewModel::openPullPreviewSheet,
        onDismissPullPreviewSheet = toolsViewModel::dismissPullPreviewSheet,
        onApplyPulledChanges = toolsViewModel::applyPulledChanges,
        onToggleModifiedFileSelected = toolsViewModel::toggleModifiedFileSelected,
        onSetAllModifiedFilesSelected = toolsViewModel::setAllModifiedFilesSelected,
        onConfirmBranchSwitch = toolsViewModel::confirmPendingBranchSwitch,
        onDismissPendingBranchSwitch = toolsViewModel::dismissPendingBranchSwitch,
        onOpenCreateBranchSheet = toolsViewModel::openCreateBranchSheet,
        onDismissCreateBranchSheet = toolsViewModel::dismissCreateBranchSheet,
        onCreateBranchNameChanged = toolsViewModel::onCreateBranchNameChanged,
        onSubmitCreateBranch = toolsViewModel::submitCreateBranch,
        onOpenCreatePrSheet = toolsViewModel::openCreatePrSheet,
        onDismissCreatePrSheet = toolsViewModel::dismissCreatePrSheet,
        onCreatePrTitleChanged = toolsViewModel::onCreatePrTitleChanged,
        onCreatePrBodyChanged = toolsViewModel::onCreatePrBodyChanged,
        onCreatePrBaseBranchChanged = toolsViewModel::onCreatePrBaseBranchChanged,
        onSubmitCreatePullRequest = toolsViewModel::submitCreatePullRequest,
        onWatchWorkflowRun = toolsViewModel::watchWorkflowRun,
        onViewWorkflowFailureLogs = toolsViewModel::viewWorkflowFailureLogs,
        onDismissWorkflowFailureLogs = toolsViewModel::dismissWorkflowFailureLogSheet,
        onFixWorkflowWithCore = { runId ->
            toolsViewModel.fixWorkflowFailureWithCore(runId) { report ->
                coreViewModel.diagnoseWorkflowFailure(report)
                onNavigateToTab(WorkspaceTab.CORE)
            }
        },
        isWorkspaceTab = isWorkspaceTab,
        onOpenIssues = { navController.navigate(ROUTE_TOOLS_ISSUES) { launchSingleTop = true } },
        onOpenExecutionRuntime = toolsViewModel::showRuntimeInfoSheet,
        onDismissExecutionRuntime = toolsViewModel::dismissRuntimeInfoSheet,
        onRefreshBackgroundJobs = { toolsViewModel.refreshBackgroundJobs(force = false) },
        onApproveBackgroundJob = { jobId -> toolsViewModel.respondToBackgroundJobApproval(jobId, approved = true) },
        onRejectBackgroundJob = { jobId -> toolsViewModel.respondToBackgroundJobApproval(jobId, approved = false) },
        onOpenAppSettings = { navController.navigate(ROUTE_TOOLS_APP_SETTINGS) { launchSingleTop = true } },
        onEnableDeveloperMode = { toolsViewModel.setDeveloperModeEnabled(true) },
        onPublishWebAppToPages = toolsViewModel::publishWebAppToGitHubPages
    )
}
