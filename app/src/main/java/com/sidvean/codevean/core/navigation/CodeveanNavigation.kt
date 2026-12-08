package com.sidvean.codevean.core.navigation

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.auth.findActivity
import com.sidvean.codevean.core.data.runtime.ApkInstallResult
import com.sidvean.codevean.core.data.runtime.ApkInstaller
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.core.di.AppContainer
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import com.sidvean.codevean.core.ui.AppUpdateSheet
import com.sidvean.codevean.feature.core.CoreScreen
import com.sidvean.codevean.feature.core.CoreViewModel
import com.sidvean.codevean.feature.core.EditorCoreSplitScreen
import com.sidvean.codevean.feature.core.LearnModeScreen
import com.sidvean.codevean.feature.core.ReviewEditScreen
import com.sidvean.codevean.feature.projects.ProjectsScreen
import com.sidvean.codevean.feature.projects.ProjectsViewModel
import com.sidvean.codevean.feature.tools.AiBrainKeysScreen
import com.sidvean.codevean.feature.tools.AppSettingsScreen
import com.sidvean.codevean.feature.tools.GitHubBuildsScreen
import com.sidvean.codevean.feature.tools.IssuesMilestonesScreen
import com.sidvean.codevean.feature.tools.KeyboardAccessorySettingsScreen
import com.sidvean.codevean.feature.tools.RepoLinkPickerSheet
import com.sidvean.codevean.feature.tools.ToolsScreen
import com.sidvean.codevean.feature.tools.ToolsViewModel
import com.sidvean.codevean.feature.tools.launchChromeCustomTabOrFallback
import com.sidvean.codevean.feature.weave.WeaveScreen
import com.sidvean.codevean.feature.weave.WeaveViewModel
import kotlinx.coroutines.launch
import java.io.File

private const val ROUTE_CORE_REVIEW = "core_review"
private const val ROUTE_CORE_SPLIT = "core_split"
private const val ROUTE_CORE_LEARN = "core_learn"
private const val ROUTE_TOOLS_AI_BRAIN = "tools_ai_brain"
private const val ROUTE_TOOLS_GITHUB = "tools_github"
private const val ROUTE_TOOLS_ISSUES = "tools_issues"
private const val ROUTE_TOOLS_APP_SETTINGS = "tools_app_settings"
private const val ROUTE_TOOLS_KEYBOARD_ACCESSORY = "tools_keyboard_accessory"

/**
 * Top-level destinations in the 4-tab Codevean shell.
 */
enum class CodeveanTab(
    val route: String,
    @StringRes val labelRes: Int,
    val testTag: String
) {
    PROJECTS(route = "projects", labelRes = R.string.nav_projects, testTag = "nav_tab_projects"),
    WEAVE(route = "weave", labelRes = R.string.nav_weave, testTag = "nav_tab_weave"),
    CORE(route = "core", labelRes = R.string.nav_core, testTag = "nav_tab_core"),
    TOOLS(route = "tools", labelRes = R.string.nav_tools, testTag = "nav_tab_tools");

    fun icon(): ImageVector = when (this) {
        PROJECTS -> Icons.Outlined.Folder
        WEAVE -> CodeveanIcons.CodeSlash
        CORE -> CodeveanIcons.CoreSparkle
        TOOLS -> Icons.Outlined.GridView
    }
}

@Composable
fun CodeveanAppShell(
    appContainer: AppContainer,
    modifier: Modifier = Modifier,
    pendingBackgroundJobId: String? = null,
    onConsumePendingBackgroundJobId: () -> Unit = {},
    pendingWorkflowRunId: Long? = null,
    onConsumePendingWorkflowRunId: () -> Unit = {}
) {
    val navController = rememberNavController()
    val projectsViewModel: ProjectsViewModel = viewModel(
        factory = appContainer.provideProjectsViewModelFactory()
    )
    val weaveViewModel: WeaveViewModel = viewModel(
        factory = appContainer.provideWeaveViewModelFactory()
    )
    val coreViewModel: CoreViewModel = viewModel(
        factory = appContainer.provideCoreViewModelFactory()
    )
    val toolsViewModel: ToolsViewModel = viewModel(
        factory = appContainer.provideToolsViewModelFactory()
    )
    val projectsUiState by projectsViewModel.uiState.collectAsStateWithLifecycle()
    val weaveUiState by weaveViewModel.uiState.collectAsStateWithLifecycle()
    val coreUiState by coreViewModel.uiState.collectAsStateWithLifecycle()
    val toolsUiState by toolsViewModel.uiState.collectAsStateWithLifecycle()
    val appUpdateManager = appContainer.appUpdateManager
    val updateUiState by appUpdateManager.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val colors = LocalCodeveanColors.current
    val shellContext = androidx.compose.ui.platform.LocalContext.current

    // Trigger silent background OTA update check once when the app opens (30-minute throttle)
    LaunchedEffect(appUpdateManager) {
        appUpdateManager.checkForUpdate(force = false)
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val currentRoute = currentDestination?.route
    val isFullScreenDiffRoute = currentRoute == ROUTE_CORE_REVIEW
    val activeTab = when (currentRoute) {
        ROUTE_CORE_REVIEW, ROUTE_CORE_SPLIT, ROUTE_CORE_LEARN -> CodeveanTab.CORE
        ROUTE_TOOLS_AI_BRAIN,
        ROUTE_TOOLS_GITHUB,
        ROUTE_TOOLS_ISSUES,
        ROUTE_TOOLS_APP_SETTINGS,
        ROUTE_TOOLS_KEYBOARD_ACCESSORY -> CodeveanTab.TOOLS
        else -> CodeveanTab.entries.firstOrNull { tab ->
            currentDestination?.hierarchy?.any { it.route == tab.route } == true
        } ?: CodeveanTab.PROJECTS
    }

    LaunchedEffect(projectsUiState.snackbarMessage) {
        val message = projectsUiState.snackbarMessage ?: return@LaunchedEffect
        projectsViewModel.consumeSnackbar()
        snackbarHostState.showSnackbar(message)
    }

    LaunchedEffect(weaveUiState.statusMessage) {
        val message = weaveUiState.statusMessage ?: return@LaunchedEffect
        weaveViewModel.consumeStatusMessage()
        snackbarHostState.showSnackbar(message)
    }

    LaunchedEffect(coreUiState.statusMessage) {
        val message = coreUiState.statusMessage ?: return@LaunchedEffect
        coreViewModel.consumeStatusMessage()
        snackbarHostState.showSnackbar(message)
    }

    LaunchedEffect(toolsUiState.statusMessage) {
        val message = toolsUiState.statusMessage ?: return@LaunchedEffect
        toolsViewModel.consumeStatusMessage()
        snackbarHostState.showSnackbar(message)
    }

    LaunchedEffect(weaveUiState.activeTab?.relativePath, weaveUiState.activeFileDiagnostics) {
        coreViewModel.syncActiveEditorContext(
            relativePath = weaveUiState.activeTab?.relativePath,
            diagnosticMessage = weaveUiState.activeFileDiagnostics.firstOrNull()?.message
        )
    }

    val navigateToTab: (CodeveanTab) -> Unit = remember(navController) {
        { tab ->
            navController.navigate(tab.route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    LaunchedEffect(pendingBackgroundJobId) {
        if (pendingBackgroundJobId.isNullOrBlank()) return@LaunchedEffect
        navigateToTab(CodeveanTab.TOOLS)
        toolsViewModel.refreshBackgroundJobs()
        onConsumePendingBackgroundJobId()
    }

    LaunchedEffect(pendingWorkflowRunId) {
        val targetRunId = pendingWorkflowRunId ?: return@LaunchedEffect
        navigateToTab(CodeveanTab.TOOLS)
        navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
        toolsViewModel.watchWorkflowRun(targetRunId)
        onConsumePendingWorkflowRunId()
    }

    val showSnackbar: (String) -> Unit = remember(coroutineScope, snackbarHostState) {
        { message ->
            coroutineScope.launch { snackbarHostState.showSnackbar(message) }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
    ) {
        val useNavigationRail = maxWidth >= 720.dp && !isFullScreenDiffRoute
        val density = androidx.compose.ui.platform.LocalDensity.current
        val isImeVisible = WindowInsets.ime.getBottom(density) > 0
        val showBottomBar = !useNavigationRail && !isImeVisible && !isFullScreenDiffRoute

        Row(modifier = Modifier.fillMaxSize()) {
            if (useNavigationRail) {
                CodeveanSideRail(
                    activeTab = activeTab,
                    onTabSelected = navigateToTab
                )
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(1.dp)
                        .background(colors.hairline)
                )
            }
            Scaffold(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                containerColor = colors.canvas,
                contentWindowInsets = WindowInsets.statusBars,
                snackbarHost = { CodeveanSnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (showBottomBar) {
                        CodeveanBottomNavigationBar(
                            activeTab = activeTab,
                            onTabSelected = navigateToTab
                        )
                    }
                }
            ) { innerPadding ->
                val baseModifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                CodeveanNavHost(
                    navController = navController,
                    projectsViewModel = projectsViewModel,
                    weaveViewModel = weaveViewModel,
                    coreViewModel = coreViewModel,
                    toolsViewModel = toolsViewModel,
                    projectsUiState = projectsUiState,
                    weaveUiState = weaveUiState,
                    coreUiState = coreUiState,
                    toolsUiState = toolsUiState,
                    updateUiState = updateUiState,
                    appUpdateManager = appUpdateManager,
                    onNavigateToTab = navigateToTab,
                    onShowSnackbar = showSnackbar,
                    modifier = if (showBottomBar) baseModifier else baseModifier.navigationBarsPadding()
                )
            }
        }

        val showUpdateSheet = when (val state = updateUiState) {
            is UpdateUiState.UpdateAvailable -> !state.isDismissed
            is UpdateUiState.Downloading -> true
            is UpdateUiState.ReadyToInstall -> true
            is UpdateUiState.Error -> state.info != null
            else -> false
        }
        if (showUpdateSheet) {
            AppUpdateSheet(
                state = updateUiState,
                onDismiss = appUpdateManager::dismissUpdatePrompt,
                onStartUpdate = {
                    appUpdateManager.startDownloadAndInstallUpdate(shellContext.findActivity() ?: shellContext)
                },
                onInstallDownloaded = {
                    appUpdateManager.installDownloadedUpdate(shellContext.findActivity() ?: shellContext)
                }
            )
        }
    }
}

@Composable
private fun CodeveanNavHost(
    navController: NavHostController,
    projectsViewModel: ProjectsViewModel,
    weaveViewModel: WeaveViewModel,
    coreViewModel: CoreViewModel,
    toolsViewModel: ToolsViewModel,
    projectsUiState: com.sidvean.codevean.feature.projects.ProjectsUiState,
    weaveUiState: com.sidvean.codevean.feature.weave.WeaveUiState,
    coreUiState: com.sidvean.codevean.feature.core.CoreUiState,
    toolsUiState: com.sidvean.codevean.feature.tools.ToolsUiState,
    updateUiState: UpdateUiState,
    appUpdateManager: AppUpdateManager,
    onNavigateToTab: (CodeveanTab) -> Unit,
    onShowSnackbar: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val exportZipLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        val project = projectsUiState.pendingExportProject
        if (uri != null && project != null) {
            coroutineScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val stream = runCatching { context.contentResolver.openOutputStream(uri) }.getOrNull()
                if (stream != null) {
                    projectsViewModel.exportWorkspaceToStream(project, stream)
                } else {
                    projectsViewModel.clearPendingExport()
                }
            }
        } else {
            projectsViewModel.clearPendingExport()
        }
    }

    val importZipLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val suggestedName = runCatching {
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && cursor.moveToFirst()) cursor.getString(nameIdx) else null
                    }
                }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Imported Project"
                val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
                if (stream != null) {
                    projectsViewModel.importWorkspaceFromZipStream(suggestedName, stream)
                } else {
                    onShowSnackbar("Could not open selected ZIP file.")
                }
            }
        }
    }

    LaunchedEffect(projectsUiState.pendingExportProject) {
        val projectToExport = projectsUiState.pendingExportProject ?: return@LaunchedEffect
        exportZipLauncher.launch(projectsViewModel.suggestedZipFileName(projectToExport))
    }

    LaunchedEffect(weaveUiState.pendingOpenCloudShell) {
        if (weaveUiState.pendingOpenCloudShell) {
            weaveViewModel.consumePendingOpenCloudShell()
            weaveViewModel.dismissTerminal()
            toolsViewModel.openCloudShell()
        }
    }

    NavHost(
        navController = navController,
        startDestination = CodeveanTab.PROJECTS.route,
        modifier = modifier
    ) {
        composable(route = CodeveanTab.PROJECTS.route) {
            ProjectsScreen(
                uiState = projectsUiState,
                onRetryLoad = projectsViewModel::observeProjects,
                onToggleSearch = projectsViewModel::toggleSearch,
                onSearchQueryChanged = projectsViewModel::onSearchQueryChanged,
                onWorkspaceClick = { project ->
                    projectsViewModel.selectWorkspace(project.id)
                    onNavigateToTab(CodeveanTab.WEAVE)
                },
                onExportWorkspaceZip = projectsViewModel::requestExportWorkspaceZip,
                onRequestDeleteWorkspace = projectsViewModel::requestDeleteWorkspace,
                onCancelDeleteWorkspace = projectsViewModel::cancelDeleteWorkspace,
                onConfirmDeleteWorkspace = projectsViewModel::confirmDeleteWorkspace,
                onOpenAccountSheet = projectsViewModel::openAccountConnectionsSheet,
                onOpenCreateSheet = projectsViewModel::openCreateProjectSheet,
                onOpenCloneSheet = projectsViewModel::openCloneRepoSheet,
                onDismissSheet = projectsViewModel::dismissSheet,
                onContinueWithGitHub = {
                    val activity = context.findActivity()
                    if (activity != null) {
                        projectsViewModel.signInWithGitHub(activity)
                    } else {
                        projectsViewModel.reportAuthError("Unable to launch GitHub sign-in from this window.")
                    }
                },
                onContinueWithGoogle = {
                    val activity = context.findActivity()
                    if (activity != null) {
                        projectsViewModel.signInWithGoogle(activity)
                    } else {
                        projectsViewModel.reportAuthError("Unable to launch Google Sign-In from this window.")
                    }
                },
                onLinkGitHubAccount = {
                    val activity = context.findActivity()
                    if (activity != null) {
                        projectsViewModel.linkGitHubAccount(activity)
                    } else {
                        projectsViewModel.reportAuthError("Unable to launch GitHub account linking from this window.")
                    }
                },
                onOpenGitHubPatFallback = {
                    projectsViewModel.dismissSheet()
                    toolsViewModel.refreshGitHubTokenState()
                    toolsViewModel.openGitHubTokenEditor()
                    navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
                },
                onSignOut = projectsViewModel::signOut,
                onToggleFirebaseSync = projectsViewModel::setFirebaseSyncEnabled,
                onOpenAppSettings = {
                    projectsViewModel.dismissSheet()
                    navController.navigate(ROUTE_TOOLS_APP_SETTINGS) { launchSingleTop = true }
                },
                onTemplateSelected = projectsViewModel::onTemplateSelected,
                onCreateNameChanged = projectsViewModel::onCreateProjectNameChanged,
                onSubmitCreateProject = projectsViewModel::submitCreateLocalProject,
                onCloneRepoInputChanged = projectsViewModel::onCloneRepositoryInputChanged,
                onCloneBranchSelected = projectsViewModel::onCloneBranchSelected,
                onSubmitCloneRepo = projectsViewModel::submitCloneRepository,
                onImportWorkspaceZipClick = {
                    importZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                },
                onRenameWorkspace = projectsViewModel::renameWorkspace,
                onDuplicateWorkspace = projectsViewModel::duplicateWorkspace
            )
        }

        composable(route = CodeveanTab.WEAVE.route) {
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
            WeaveScreen(
                uiState = weaveUiState,
                quickAccessResults = quickAccessResults,
                onNavigateToProjects = { onNavigateToTab(CodeveanTab.PROJECTS) },
                onSetSurfaceMode = weaveViewModel::setSurfaceMode,
                onToggleFilesSearch = weaveViewModel::toggleFilesSearch,
                onFilesSearchQueryChanged = weaveViewModel::onFilesSearchQueryChanged,
                onOpenFile = { path, line -> weaveViewModel.openFile(path, line) },
                onConsumePendingJump = weaveViewModel::consumePendingJump,
                onSelectTab = weaveViewModel::selectTab,
                onCloseTab = weaveViewModel::closeTab,
                onEditorTextChanged = weaveViewModel::onEditorTextChanged,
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
                onFilesDialogInputChanged = weaveViewModel::updateFilesDialogInput,
                onDismissFilesDialog = weaveViewModel::dismissFilesDialog,
                onSubmitFilesDialog = weaveViewModel::submitFilesDialog,
                onOpenTerminal = weaveViewModel::openTerminal,
                onDismissTerminal = weaveViewModel::dismissTerminal,
                onSelectTerminalTab = weaveViewModel::selectTerminalTab,
                onShellInputChanged = weaveViewModel::onShellInputChanged,
                onSubmitShellCommand = weaveViewModel::submitShellCommand,
                onStartRunAndBuild = weaveViewModel::startRunAndBuild,
                onStopRunAndBuild = weaveViewModel::stopRunAndBuild,
                onSelectRunBuildTab = weaveViewModel::selectRunBuildTab,
                onDismissRunBuild = weaveViewModel::dismissRunBuildSheet,
                onRunStdinChanged = weaveViewModel::onRunStdinChanged,
                onInstallDebugApk = {
                    val apkPath = weaveUiState.runBuild.downloadedApkPath
                    if (apkPath.isNullOrBlank()) {
                        onShowSnackbar("No downloaded debug APK yet. Link a GitHub repo and run Actions first.")
                    } else {
                        when (val res = ApkInstaller.installDebugApk(context, File(apkPath))) {
                            ApkInstallResult.LaunchedInstaller ->
                                onShowSnackbar("Launched Android Package Installer.")
                            ApkInstallResult.PermissionSettingsOpened ->
                                onShowSnackbar("Allow 'Install unknown apps' for Codevean, then tap Install Debug APK again.")
                            is ApkInstallResult.Error ->
                                onShowSnackbar(res.message)
                        }
                    }
                },
                onShareApk = {
                    val apkPath = weaveUiState.runBuild.downloadedApkPath
                    if (apkPath.isNullOrBlank()) {
                        onShowSnackbar("No downloaded debug APK available to share yet.")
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
                        navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
                        onShowSnackbar("Sign in with GitHub or add a PAT to launch Codespaces Cloud Shell.")
                    }
                },
                onScrollPositionChanged = weaveViewModel::onScrollPositionChanged,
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
                    onNavigateToTab(CodeveanTab.CORE)
                },
                onAskCoreWithSelection = { prompt ->
                    coreViewModel.launchContextualPrompt(prompt)
                    onNavigateToTab(CodeveanTab.CORE)
                },
                onAskCoreToFixBuild = { prompt ->
                    coreViewModel.launchContextualPrompt(prompt)
                    onNavigateToTab(CodeveanTab.CORE)
                },
                onToggleAiAutocomplete = weaveViewModel::toggleAiAutocomplete,
                onAcceptGhostSuggestion = weaveViewModel::onGhostSuggestionAccepted,
                onDismissGhostSuggestion = weaveViewModel::dismissGhostSuggestion
            )
        }

        composable(route = CodeveanTab.CORE.route) {
            val coreNotificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) {
                toolsViewModel.refreshNotificationPermissionState()
            }
            val requestCoreNotificationsForBackgroundJob: (String) -> Unit = { execId ->
                if (execId.startsWith("exec_bg_") &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !CodeveanMessagingService.hasPostNotificationsPermission(context)
                ) {
                    coreNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            CoreScreen(
                uiState = coreUiState,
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
                onSaveCustomBaseUrl = coreViewModel::saveCustomBaseUrl,
                onSelectModel = coreViewModel::selectModel,
                onRefreshModels = coreViewModel::refreshAvailableModels,
                onSelectPermissionMode = coreViewModel::selectPermissionMode,
                onToggleShowThinking = coreViewModel::setShowThinking,
                onSaveLocalApiKey = coreViewModel::saveLocalApiKey,
                onClearLocalApiKey = coreViewModel::clearLocalApiKey,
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
                    navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
                },
                onRemoveAttachment = coreViewModel::removePendingAttachment,
                onAttachmentStatus = coreViewModel::reportAttachmentStatus,
                onOpenCheckpointsSheet = coreViewModel::openCheckpointsSheet,
                onDismissCheckpointsSheet = coreViewModel::dismissCheckpointsSheet,
                onRestoreCheckpoint = coreViewModel::restoreCheckpoint,
                onDeleteCheckpoint = coreViewModel::deleteCheckpoint
            )
        }

        composable(route = ROUTE_CORE_REVIEW) {
            val activeWriteGate = coreUiState.activeReviewWriteApproval
            val popReviewSafely: () -> Unit = {
                if (navController.currentDestination?.route == ROUTE_CORE_REVIEW) {
                    navController.popBackStack()
                }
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
                weaveUiState = weaveUiState,
                onSplitRatioDelta = coreViewModel::updateSplitRatio,
                onEditorTextChanged = weaveViewModel::onEditorTextChanged,
                onCursorPositionChanged = weaveViewModel::onCursorPositionChanged,
                onConsumePendingJump = weaveViewModel::consumePendingJump,
                onComposerInputChanged = coreViewModel::onComposerInputChanged,
                onToggleAttachmentChips = coreViewModel::toggleAttachmentChipsRow,
                onToggleContextChip = coreViewModel::toggleContextChip,
                onSendMessage = coreViewModel::sendMessage,
                onStopStreaming = coreViewModel::stopStreaming,
                onExpandCore = {
                    if (navController.currentDestination?.route == ROUTE_CORE_SPLIT) {
                        navController.popBackStack()
                    }
                },
                onReviewEdit = {
                    coreViewModel.openReviewForWriteGate(coreUiState.latestWriteApproval?.id)
                    navController.navigate(ROUTE_CORE_REVIEW) { launchSingleTop = true }
                },
                onDismissAttachmentSheet = coreViewModel::dismissAttachmentSheet,
                onAttachCameraPhoto = { uri -> coreViewModel.attachImageUri(uri, fromCamera = true) },
                onAttachGalleryPhoto = { uri -> coreViewModel.attachImageUri(uri, fromCamera = false) },
                onAttachDocumentFile = coreViewModel::attachDocumentUri,
                onLoadGitHubRepos = coreViewModel::loadGitHubReposForAttachment,
                onSelectGitHubRepo = coreViewModel::attachGitHubRepo,
                onConnectGitHub = {
                    toolsViewModel.refreshGitHubTokenState()
                    navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
                },
                onRemoveAttachment = coreViewModel::removePendingAttachment,
                onAttachmentStatus = coreViewModel::reportAttachmentStatus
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
                    navController.popBackStack(CodeveanTab.CORE.route, inclusive = false)
                },
                onClose = {
                    if (navController.currentDestination?.route == ROUTE_CORE_LEARN) {
                        navController.popBackStack()
                    }
                }
            )
        }

        composable(route = CodeveanTab.TOOLS.route) {
            ToolsScreen(
                uiState = toolsUiState,
                onRetryLoad = toolsViewModel::observeWorkspaceAndSettings,
                onOpenProjects = { onNavigateToTab(CodeveanTab.PROJECTS) },
                onOpenAiBrain = {
                    toolsViewModel.refreshApiKeyState(fetchModelsIfKeyPresent = false)
                    navController.navigate(ROUTE_TOOLS_AI_BRAIN) { launchSingleTop = true }
                },
                onOpenGitHubBuilds = {
                    toolsViewModel.refreshGitHubTokenState()
                    if (toolsUiState.github.hasGitHubToken) {
                        toolsViewModel.refreshGitHubData()
                    }
                    navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
                },
                onOpenExecutionRuntime = toolsViewModel::showRuntimeInfoSheet,
                onDismissExecutionRuntime = toolsViewModel::dismissRuntimeInfoSheet,
                onOpenCloudShell = toolsViewModel::openCloudShell,
                onDismissCloudShell = toolsViewModel::dismissCloudShellSheet,
                onStopCodespace = toolsViewModel::stopCodespace,
                onOpenIssuesMilestones = { navController.navigate(ROUTE_TOOLS_ISSUES) { launchSingleTop = true } },
                onOpenAppSettings = {
                    toolsViewModel.refreshOfflineCacheSize()
                    navController.navigate(ROUTE_TOOLS_APP_SETTINGS) { launchSingleTop = true }
                },
                onOpenKeyboardAccessory = {
                    navController.navigate(ROUTE_TOOLS_KEYBOARD_ACCESSORY) { launchSingleTop = true }
                },
                onRefreshBackgroundJobs = toolsViewModel::refreshBackgroundJobs,
                onApproveBackgroundJob = { jobId ->
                    toolsViewModel.respondToBackgroundJobApproval(jobId = jobId, approved = true)
                },
                onRejectBackgroundJob = { jobId ->
                    toolsViewModel.respondToBackgroundJobApproval(jobId = jobId, approved = false)
                },
                onNotificationPermissionChanged = toolsViewModel::refreshNotificationPermissionState,
                onViewWorkflowFailureLogs = { runId ->
                    navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
                    toolsViewModel.viewWorkflowFailureLogs(runId)
                },
                onFixWorkflowWithCore = { runId ->
                    toolsViewModel.fixWorkflowFailureWithCore(runId) { report ->
                        coreViewModel.diagnoseWorkflowFailure(report)
                        onNavigateToTab(CodeveanTab.CORE)
                    }
                }
            )
        }

        composable(route = ROUTE_TOOLS_AI_BRAIN) {
            AiBrainKeysScreen(
                uiState = toolsUiState,
                onNavigateBack = { navController.popBackStack() },
                onSelectProvider = toolsViewModel::selectAiProvider,
                onCustomBaseUrlChanged = toolsViewModel::onCustomBaseUrlChanged,
                onModelSearchQueryChanged = toolsViewModel::onModelSearchQueryChanged,
                onRefreshModels = toolsViewModel::fetchAvailableModels,
                onSelectModelId = toolsViewModel::selectDraftModel,
                onCustomModelIdChanged = toolsViewModel::onCustomModelIdChanged,
                onSaveModelSelection = toolsViewModel::saveSelectedModel,
                onOpenApiKeyEditor = toolsViewModel::openApiKeyEditor,
                onCloseApiKeyEditor = toolsViewModel::closeApiKeyEditor,
                onApiKeyDraftChanged = toolsViewModel::onApiKeyDraftChanged,
                onSaveApiKey = toolsViewModel::saveGeminiApiKey,
                onRemoveApiKey = toolsViewModel::removeGeminiApiKey,
                onTestConnection = toolsViewModel::testApiKeyConnection
            )
        }

        composable(route = ROUTE_TOOLS_GITHUB) {
            GitHubBuildsScreen(
                uiState = toolsUiState,
                onNavigateBack = { navController.popBackStack() },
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
                        onNavigateToTab(CodeveanTab.CORE)
                    }
                }
            )
        }

        composable(route = ROUTE_TOOLS_ISSUES) {
            IssuesMilestonesScreen(
                uiState = toolsUiState,
                onNavigateBack = { navController.popBackStack() },
                onSelectFilter = toolsViewModel::selectIssueFilter,
                onToggleIssueDone = toolsViewModel::toggleIssueDone,
                onDeleteIssue = toolsViewModel::deleteIssue,
                onJumpToFileLine = { filePath, line ->
                    weaveViewModel.openFile(filePath, line)
                    onNavigateToTab(CodeveanTab.WEAVE)
                },
                onOpenAddIssueSheet = toolsViewModel::openAddIssueSheet,
                onDismissAddIssueSheet = toolsViewModel::dismissAddIssueSheet,
                onNewIssueTitleChanged = toolsViewModel::onNewIssueTitleChanged,
                onNewIssueFilePathChanged = toolsViewModel::onNewIssueFilePathChanged,
                onNewIssueLineNumberChanged = toolsViewModel::onNewIssueLineNumberChanged,
                onNewIssueMilestoneChanged = toolsViewModel::onNewIssueMilestoneChanged,
                onSubmitNewIssue = toolsViewModel::submitNewIssue,
                onRefreshIssues = toolsViewModel::refreshGitHubIssues
            )
        }

        composable(route = ROUTE_TOOLS_APP_SETTINGS) {
            AppSettingsScreen(
                uiState = toolsUiState,
                onNavigateBack = { navController.popBackStack() },
                onFontSizeChanged = toolsViewModel::setEditorFontSize,
                onTabWidthChanged = toolsViewModel::setTabWidth,
                onWordWrapChanged = toolsViewModel::setWordWrap,
                onAutoSaveChanged = toolsViewModel::setAutoSave,
                onThemeModeChanged = toolsViewModel::setThemeMode,
                onOpenKeyboardAccessory = {
                    navController.navigate(ROUTE_TOOLS_KEYBOARD_ACCESSORY) { launchSingleTop = true }
                },
                onClearOfflineCache = toolsViewModel::clearOfflineEngineCache,
                onCustomRunnerUrlChanged = toolsViewModel::onCustomRunnerUrlChanged,
                onCustomRunnerTokenChanged = toolsViewModel::onCustomRunnerTokenChanged,
                onSaveCustomRunner = toolsViewModel::saveCustomRunnerConfig,
                onClearCustomRunnerToken = toolsViewModel::clearCustomRunnerToken,
                onTestCustomRunnerHealth = toolsViewModel::testCustomRunnerHealth,
                updateUiState = updateUiState,
                onCheckForUpdates = {
                    coroutineScope.launch {
                        appUpdateManager.checkForUpdate(force = true)
                    }
                },
                onOpenUpdatePrompt = {
                    if (updateUiState is UpdateUiState.ReadyToInstall) {
                        appUpdateManager.installDownloadedUpdate(context.findActivity() ?: context)
                    } else {
                        appUpdateManager.reopenUpdatePrompt()
                    }
                }
            )
        }

        composable(route = ROUTE_TOOLS_KEYBOARD_ACCESSORY) {
            KeyboardAccessorySettingsScreen(
                settings = toolsUiState.settings,
                onNavigateBack = { navController.popBackStack() },
                onTogglePairedSymbols = toolsViewModel::setAccessoryPairedSymbols,
                onToggleQuickOperators = toolsViewModel::setAccessoryQuickOperators,
                onToggleTabKey = toolsViewModel::setAccessoryTabKey,
                onToggleUndoRedo = toolsViewModel::setAccessoryUndoRedo,
                onToggleCursorControls = toolsViewModel::setAccessoryCursorControls,
                onToggleExtraSymbols = toolsViewModel::setAccessoryExtraSymbols
            )
        }
    }

    // Open GitHub Codespaces externally in Chrome instead of a blank in-app WebView sheet
    val externalCodespaceUrl = toolsUiState.github.externalCodespaceUrlToOpen
    LaunchedEffect(externalCodespaceUrl) {
        if (!externalCodespaceUrl.isNullOrBlank()) {
            launchChromeCustomTabOrFallback(context, externalCodespaceUrl)
            toolsViewModel.consumeExternalCodespaceUrl()
        }
    }

    // Shared global Repo Picker overlay so repository linking works from Weave, Tools, and GitHub & builds
    if (toolsUiState.github.isRepoPickerVisible) {
        RepoLinkPickerSheet(
            repos = toolsUiState.github.userRepos,
            currentSlug = toolsUiState.github.repoSlug,
            isLoading = toolsUiState.github.isLoading,
            onSelectRepo = toolsViewModel::linkWorkspaceToRepo,
            onDismiss = toolsViewModel::dismissRepoPicker
        )
    }
}

/**
 * 4-tab bottom navigation bar:
 * 1dp #1E1E1E top hairline divider + 60dp navigation bar + real WindowInsets.navigationBars padding.
 * Active tab displays #FFFFFF icon/label with a surgical 4dp #FF2A3C dot beside the label.
 */
@Composable
private fun CodeveanBottomNavigationBar(
    activeTab: CodeveanTab,
    onTabSelected: (CodeveanTab) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.canvas)
            .navigationBarsPadding()
    ) {
        HairlineDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 60.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CodeveanTab.entries.forEach { tab ->
                val selected = tab == activeTab
                val contentColor = if (selected) colors.textPrimary else colors.textMuted
                val interactionSource = remember { MutableInteractionSource() }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 60.dp)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = ripple(bounded = true, color = colors.textPrimary),
                            role = Role.Tab,
                            onClick = {
                                if (!selected) haptics.navTick()
                                onTabSelected(tab)
                            }
                        )
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                        .testTag(tab.testTag),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = tab.icon(),
                        contentDescription = stringResource(tab.labelRes),
                        tint = contentColor,
                        modifier = Modifier.size(21.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = stringResource(tab.labelRes),
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = contentColor,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        if (selected) {
                            Spacer(modifier = Modifier.width(4.dp))
                            RedDotIndicator(size = 4.dp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Adaptive vertical navigation rail for expanded tablet/foldable screens.
 */
@Composable
private fun CodeveanSideRail(
    activeTab: CodeveanTab,
    onTabSelected: (CodeveanTab) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(88.dp)
            .background(colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        CodeveanTab.entries.forEach { tab ->
            val selected = tab == activeTab
            val contentColor = if (selected) colors.textPrimary else colors.textMuted
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 60.dp)
                    .clickable(
                        role = Role.Tab,
                        onClick = {
                            if (!selected) haptics.navTick()
                            onTabSelected(tab)
                        }
                    )
                    .padding(vertical = 8.dp, horizontal = 4.dp)
                    .testTag(tab.testTag),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = tab.icon(),
                    contentDescription = stringResource(tab.labelRes),
                    tint = contentColor,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(tab.labelRes),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                        ),
                        color = contentColor,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                    if (selected) {
                        Spacer(modifier = Modifier.width(4.dp))
                        RedDotIndicator(size = 4.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeveanSnackbarHost(hostState: SnackbarHostState) {
    val colors = LocalCodeveanColors.current
    SnackbarHost(hostState = hostState) { data ->
        Snackbar(
            snackbarData = data,
            containerColor = colors.surfaceElevated,
            contentColor = colors.textPrimary,
            shape = RoundedCornerShape(10.dp)
        )
    }
}
