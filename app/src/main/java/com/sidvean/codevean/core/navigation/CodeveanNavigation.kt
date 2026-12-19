package com.sidvean.codevean.core.navigation

import android.Manifest
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.MainActivity
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.auth.findActivity
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.core.data.social.SocialAnnouncement
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.core.data.workspace.ExternalFileIngestResult
import com.sidvean.codevean.core.data.workspace.ExternalFileIntentHandler
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.di.AppContainer
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import com.sidvean.codevean.core.ui.AppUpdateSheet
import com.sidvean.codevean.core.ui.LastCrashRecoveryBanner
import com.sidvean.codevean.feature.core.CoreUiState
import com.sidvean.codevean.feature.core.CoreViewModel
import com.sidvean.codevean.feature.onboarding.FeatureSpotlightOverlay
import com.sidvean.codevean.feature.onboarding.SpotlightStep
import com.sidvean.codevean.feature.onboarding.SpotlightStepIds
import com.sidvean.codevean.feature.projects.ProjectsLoadState
import com.sidvean.codevean.feature.projects.ProjectsSheetState
import com.sidvean.codevean.feature.projects.ProjectsUiState
import com.sidvean.codevean.feature.projects.ProjectsViewModel
import com.sidvean.codevean.feature.social.ProfileSyncOutcome
import com.sidvean.codevean.feature.social.SocialQrCodec
import com.sidvean.codevean.feature.social.SocialUiState
import com.sidvean.codevean.feature.social.SocialViewModel
import com.sidvean.codevean.feature.tools.RepoLinkPickerSheet
import com.sidvean.codevean.feature.tools.ToolsUiState
import com.sidvean.codevean.feature.tools.ToolsViewModel
import com.sidvean.codevean.feature.weave.FilesDialogState
import com.sidvean.codevean.feature.weave.UnsavedChangesPrompt
import com.sidvean.codevean.feature.weave.WeaveSurfaceMode
import com.sidvean.codevean.feature.weave.WeaveUiState
import com.sidvean.codevean.feature.weave.WeaveViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

@Composable
fun CodeveanAppShell(
    appContainer: AppContainer,
    modifier: Modifier = Modifier,
    pendingBackgroundJobId: String? = null,
    onConsumePendingBackgroundJobId: () -> Unit = {},
    pendingWorkflowRunId: Long? = null,
    onConsumePendingWorkflowRunId: () -> Unit = {},
    pendingCopilotAuthMessage: String? = null,
    onConsumePendingCopilotAuthMessage: () -> Unit = {},
    pendingPublicProfileHandle: String? = null,
    onConsumePendingPublicProfileHandle: () -> Unit = {},
    pendingOpenUpdatePopup: Boolean = false,
    onConsumePendingOpenUpdatePopup: () -> Unit = {},
    pendingExternalFileUri: Uri? = null,
    pendingExternalFileMimeType: String? = null,
    onConsumePendingExternalFile: () -> Unit = {},
    pendingCrashReport: String? = null,
    onReportCrashReport: (String) -> Unit = {},
    onDismissCrashReport: () -> Unit = {}
) {
    val navController = rememberNavController()
    val projectsFactory = remember(appContainer) { appContainer.provideProjectsViewModelFactory() }
    val weaveFactory = remember(appContainer) { appContainer.provideWeaveViewModelFactory() }
    val coreFactory = remember(appContainer) { appContainer.provideCoreViewModelFactory() }
    val toolsFactory = remember(appContainer) { appContainer.provideToolsViewModelFactory() }
    val socialFactory = remember(appContainer) { appContainer.provideSocialViewModelFactory() }
    val projectsViewModel: ProjectsViewModel = viewModel(factory = projectsFactory)
    val weaveViewModel: WeaveViewModel = viewModel(factory = weaveFactory)
    val coreViewModel: CoreViewModel = viewModel(factory = coreFactory)
    val toolsViewModel: ToolsViewModel = viewModel(factory = toolsFactory)
    val socialViewModel: SocialViewModel = viewModel(factory = socialFactory)
    val projectsUiState by projectsViewModel.uiState.collectAsStateWithLifecycle()
    val weaveUiState by weaveViewModel.uiState.collectAsStateWithLifecycle()
    val coreUiState by coreViewModel.uiState.collectAsStateWithLifecycle()
    val toolsUiState by toolsViewModel.uiState.collectAsStateWithLifecycle()
    val socialUiState by socialViewModel.uiState.collectAsStateWithLifecycle()
    val appUpdateManager = appContainer.appUpdateManager
    val updateUiState by appUpdateManager.uiState.collectAsStateWithLifecycle()
    val persistedSettings by appContainer.settingsRepository.settingsFlow
        .collectAsStateWithLifecycle(initialValue = null)
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val colors = LocalCodeveanColors.current
    val shellContext = LocalContext.current

    var forceOpenUpdatePopup by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(pendingOpenUpdatePopup) {
        if (!pendingOpenUpdatePopup) return@LaunchedEffect
        onConsumePendingOpenUpdatePopup()
        forceOpenUpdatePopup = true
        appUpdateManager.reopenUpdatePrompt()
        if (updateUiState !is UpdateUiState.UpdateAvailable &&
            updateUiState !is UpdateUiState.ReadyToInstall &&
            updateUiState !is UpdateUiState.Downloading
        ) {
            appUpdateManager.checkForUpdate(force = true)
        }
    }

    val pagerState = rememberPagerState(initialPage = WorkspaceTab.CODE.ordinal) {
        WorkspaceTab.entries.size
    }
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val isWorkspaceRoute = currentRoute == ROUTE_WORKSPACE
    val isFullScreenDiffRoute = currentRoute == ROUTE_CORE_REVIEW
    val isOnboardingRoute = currentRoute == ROUTE_ONBOARDING

    val activeTab = when (currentRoute) {
        ROUTE_CORE_REVIEW, ROUTE_CORE_SPLIT, ROUTE_CORE_LEARN -> WorkspaceTab.CORE
        ROUTE_TOOLS_GITHUB, ROUTE_TOOLS_ISSUES -> WorkspaceTab.GITHUB
        else -> WorkspaceTab.entries[pagerState.currentPage.coerceIn(0, WorkspaceTab.entries.lastIndex)]
    }
    val pageProgress = if (isWorkspaceRoute) {
        (pagerState.currentPage + pagerState.currentPageOffsetFraction)
            .coerceIn(0f, WorkspaceTab.entries.lastIndex.toFloat())
    } else {
        activeTab.ordinal.toFloat()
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

    LaunchedEffect(socialUiState.statusMessage) {
        val message = socialUiState.statusMessage ?: return@LaunchedEffect
        socialViewModel.consumeStatusMessage()
        snackbarHostState.showSnackbar(message)
    }

    LaunchedEffect(projectsUiState.account.isGitHubConnected) {
        val connected = projectsUiState.account.isGitHubConnected
        socialViewModel.pingSessionLoginEventSilently(isGitHubConnected = connected)
        socialViewModel.refreshQuietly(isGitHubConnected = connected)
    }

    LaunchedEffect(pendingPublicProfileHandle) {
        val rawHandle = pendingPublicProfileHandle ?: return@LaunchedEffect
        val cleanHandle = SocialQrCodec.parseProfileHandle(rawHandle)
        onConsumePendingPublicProfileHandle()
        if (!cleanHandle.isNullOrBlank()) {
            socialViewModel.loadPublicProfile(cleanHandle)
            navController.navigate("public_profile/$cleanHandle") { launchSingleTop = true }
        }
    }

    LaunchedEffect(pendingCopilotAuthMessage) {
        val message = pendingCopilotAuthMessage ?: return@LaunchedEffect
        onConsumePendingCopilotAuthMessage()
        toolsViewModel.refreshApiKeyState(fetchModelsIfKeyPresent = true)
        toolsViewModel.fetchCopilotUsage()
        coreViewModel.refreshLocalApiKeyStatus(fetchModelsIfKeyPresent = true)
        snackbarHostState.showSnackbar(message)
    }

    LaunchedEffect(weaveUiState.activeTab?.relativePath, weaveUiState.activeFileDiagnostics) {
        coreViewModel.syncActiveEditorContext(
            relativePath = weaveUiState.activeTab?.relativePath,
            diagnosticMessage = weaveUiState.activeFileDiagnostics.firstOrNull()?.message
        )
    }

    var isImmersiveDockHidden by remember { mutableStateOf(false) }

    // Hold incoming external file URI in memory until auth completes on cold start,
    // then ingest safely on Dispatchers.IO and open directly in Quick-Open mode.
    var notifiedDeferredExternalFileUri by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(
        pendingExternalFileUri,
        pendingExternalFileMimeType,
        projectsUiState.account.isGitHubConnected,
        projectsUiState.account.isSignedIn,
        currentRoute
    ) {
        val targetUri = pendingExternalFileUri ?: return@LaunchedEffect
        val isAuthenticated = projectsUiState.account.isGitHubConnected ||
            projectsUiState.account.isSignedIn
        if (!isAuthenticated) {
            val uriKey = targetUri.toString()
            if (notifiedDeferredExternalFileUri != uriKey) {
                notifiedDeferredExternalFileUri = uriKey
                snackbarHostState.showSnackbar(
                    shellContext.getString(R.string.quick_open_auth_pending_snackbar)
                )
            }
            return@LaunchedEffect
        }

        notifiedDeferredExternalFileUri = null
        val declaredMime = pendingExternalFileMimeType
        onConsumePendingExternalFile()
        val result = ExternalFileIntentHandler.ingestFromUri(
            context = shellContext,
            uri = targetUri,
            declaredMimeType = declaredMime
        )
        when (result) {
            is ExternalFileIngestResult.Error -> {
                snackbarHostState.showSnackbar(result.message)
            }
            is ExternalFileIngestResult.Success -> {
                weaveViewModel.openQuickOpenFile(result)
                isImmersiveDockHidden = false
                if (navController.currentBackStackEntry?.destination?.route != ROUTE_WORKSPACE) {
                    navController.navigate(ROUTE_WORKSPACE) { launchSingleTop = true }
                }
                pagerState.scrollToPage(WorkspaceTab.CODE.ordinal)
            }
        }
    }
    var isCoreDrawerOpen by remember { mutableStateOf(false) }

    LaunchedEffect(isWorkspaceRoute, activeTab) {
        isImmersiveDockHidden = false
        if (!isWorkspaceRoute || activeTab != WorkspaceTab.CORE) {
            isCoreDrawerOpen = false
        }
        if (isWorkspaceRoute && activeTab == WorkspaceTab.GITHUB) {
            toolsViewModel.refreshGitHubTokenState()
        }
    }

    val toggleDockVisibility: () -> Unit = remember(activeTab, isWorkspaceRoute) {
        {
            isImmersiveDockHidden = if (isWorkspaceRoute && (activeTab == WorkspaceTab.CODE || activeTab == WorkspaceTab.CORE)) {
                !isImmersiveDockHidden
            } else {
                false
            }
        }
    }

    val setDockHidden: (Boolean) -> Unit = remember(activeTab, isWorkspaceRoute) {
        { hidden ->
            isImmersiveDockHidden = if (isWorkspaceRoute && (activeTab == WorkspaceTab.CODE || activeTab == WorkspaceTab.CORE)) {
                hidden
            } else {
                false
            }
        }
    }

    var pendingWorkspaceTab by remember { mutableStateOf<WorkspaceTab?>(null) }
    var pendingWorkspaceTabAnimate by remember { mutableStateOf(false) }

    LaunchedEffect(isWorkspaceRoute, pendingWorkspaceTab) {
        val targetTab = pendingWorkspaceTab ?: return@LaunchedEffect
        if (!isWorkspaceRoute) return@LaunchedEffect
        val animate = pendingWorkspaceTabAnimate
        pendingWorkspaceTab = null
        pendingWorkspaceTabAnimate = false
        if (animate) {
            pagerState.animateScrollToPage(
                page = targetTab.ordinal,
                animationSpec = spring(
                    dampingRatio = 0.86f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        } else {
            pagerState.scrollToPage(targetTab.ordinal)
        }
    }

    val availableWorkspaces = (projectsUiState.loadState as? ProjectsLoadState.Content)
        ?.workspaces
        .orEmpty()

    val hasCompletedOnboarding by appContainer.settingsRepository.hasCompletedOnboarding
        .collectAsStateWithLifecycle(initialValue = null)
    val hasSeenWorkspaceSpotlight by appContainer.settingsRepository.hasSeenWorkspaceSpotlight
        .collectAsStateWithLifecycle(initialValue = null)
    val hasSeenSocialSpotlight by appContainer.settingsRepository.hasSeenSocialSpotlight
        .collectAsStateWithLifecycle(initialValue = null)
    var hasEvaluatedOnboardingGate by rememberSaveable { mutableStateOf(false) }

    var workspaceRunButtonBounds by remember { mutableStateOf<Rect?>(null) }
    var workspaceCoreTabBounds by remember { mutableStateOf<Rect?>(null) }
    var socialStoryStripBounds by remember { mutableStateOf<Rect?>(null) }
    var socialProfileButtonBounds by remember { mutableStateOf<Rect?>(null) }
    var isAnySocialOverlayOpen by remember { mutableStateOf(false) }
    var isWorkspaceSpotlightReady by remember { mutableStateOf(false) }
    var isSocialSpotlightReady by remember { mutableStateOf(false) }

    LaunchedEffect(hasCompletedOnboarding, projectsUiState.loadState, currentRoute) {
        when (
            evaluateOnboardingGate(
                hasEvaluated = hasEvaluatedOnboardingGate,
                hasCompletedOnboarding = hasCompletedOnboarding,
                loadState = projectsUiState.loadState,
                currentRoute = currentRoute
            )
        ) {
            OnboardingGateDecision.WAIT -> return@LaunchedEffect
            OnboardingGateDecision.SHOW_ONBOARDING -> {
                navController.navigate(ROUTE_ONBOARDING) { launchSingleTop = true }
                hasEvaluatedOnboardingGate = true
            }
            OnboardingGateDecision.SKIP_TO_HOME -> {
                hasEvaluatedOnboardingGate = true
            }
        }
    }

    LaunchedEffect(hasEvaluatedOnboardingGate, currentRoute) {
        if (hasEvaluatedOnboardingGate && currentRoute == ROUTE_PROJECTS_HOME) {
            delay(900L)
            appUpdateManager.checkForUpdate(force = false)
        }
    }

    val navigateToWorkspaceTab: (WorkspaceTab) -> Unit = remember(
        navController,
        pagerState,
        coroutineScope,
        coreUiState.activeWorkspaceId,
        availableWorkspaces
    ) {
        { tab ->
            isImmersiveDockHidden = false
            val activeRoute = navController.currentBackStackEntry?.destination?.route
            if (activeRoute == ROUTE_WORKSPACE) {
                coroutineScope.launch {
                    pagerState.animateScrollToPage(
                        page = tab.ordinal,
                        animationSpec = spring(
                            dampingRatio = 0.86f,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            } else {
                val hasWorkspace = !coreUiState.activeWorkspaceId.isNullOrBlank() ||
                    availableWorkspaces.isNotEmpty()
                if (!hasWorkspace) {
                    if (tab == WorkspaceTab.GITHUB) {
                        navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
                    } else {
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar("Create or open a workspace first.")
                        }
                    }
                } else {
                    if (coreUiState.activeWorkspaceId.isNullOrBlank()) {
                        availableWorkspaces.firstOrNull()?.id?.let { projectsViewModel.openWorkspace(it) }
                    }
                    pendingWorkspaceTab = tab
                    pendingWorkspaceTabAnimate = true
                    val popped = navController.popBackStack(ROUTE_WORKSPACE, inclusive = false)
                    if (!popped) {
                        navController.navigate(ROUTE_WORKSPACE) { launchSingleTop = true }
                    }
                }
            }
        }
    }

    val openWorkspaceAndNavigate: (String, WorkspaceTab) -> Unit = remember(
        projectsViewModel,
        navController,
        pagerState,
        coroutineScope
    ) {
        { projectId, initialTab ->
            projectsViewModel.openWorkspace(projectId)
            isImmersiveDockHidden = false
            if (navController.currentBackStackEntry?.destination?.route != ROUTE_WORKSPACE) {
                pendingWorkspaceTab = initialTab
                pendingWorkspaceTabAnimate = false
                navController.navigate(ROUTE_WORKSPACE) { launchSingleTop = true }
            } else {
                coroutineScope.launch {
                    pagerState.scrollToPage(initialTab.ordinal)
                }
            }
        }
    }

    val exitWorkspaceToProjectsHome: () -> Unit = remember(weaveViewModel, navController) {
        {
            weaveViewModel.flushDirtyEditsSilently()
            isImmersiveDockHidden = false
            if (navController.currentDestination?.route != ROUTE_PROJECTS_HOME) {
                navController.popBackStack(ROUTE_PROJECTS_HOME, inclusive = false)
            }
        }
    }

    LaunchedEffect(projectsUiState.pendingOpenWorkspaceId) {
        val projectId = projectsUiState.pendingOpenWorkspaceId ?: return@LaunchedEffect
        projectsViewModel.consumePendingOpenWorkspace()
        isImmersiveDockHidden = false
        val activeRoute = navController.currentBackStackEntry?.destination?.route
        if (activeRoute == ROUTE_ONBOARDING) {
            appContainer.settingsRepository.setOnboardingCompleted(true)
            pendingWorkspaceTab = WorkspaceTab.CODE
            pendingWorkspaceTabAnimate = false
            navController.navigate(ROUTE_WORKSPACE) {
                popUpTo(ROUTE_PROJECTS_HOME) { inclusive = false }
                launchSingleTop = true
            }
        } else if (activeRoute != ROUTE_WORKSPACE) {
            pendingWorkspaceTab = WorkspaceTab.CODE
            pendingWorkspaceTabAnimate = false
            navController.navigate(ROUTE_WORKSPACE) { launchSingleTop = true }
        } else {
            pagerState.scrollToPage(WorkspaceTab.CODE.ordinal)
        }
    }

    LaunchedEffect(pendingBackgroundJobId, projectsUiState.loadState) {
        val targetJobId = pendingBackgroundJobId?.trim().takeIf { !it.isNullOrEmpty() } ?: return@LaunchedEffect
        if (!isProjectsLoadReady(projectsUiState.loadState)) return@LaunchedEffect
        isImmersiveDockHidden = false
        toolsViewModel.focusBackgroundJob(targetJobId)
        val hasActiveWorkspace = !coreUiState.activeWorkspaceId.isNullOrBlank()
        val fallbackProjectId = availableWorkspaces.firstOrNull()?.id
        if (hasActiveWorkspace || fallbackProjectId != null) {
            if (!hasActiveWorkspace && fallbackProjectId != null) {
                projectsViewModel.openWorkspace(fallbackProjectId)
            }
            val activeRoute = navController.currentBackStackEntry?.destination?.route
            if (activeRoute != ROUTE_WORKSPACE) {
                pendingWorkspaceTab = WorkspaceTab.GITHUB
                pendingWorkspaceTabAnimate = false
                val popped = navController.popBackStack(ROUTE_WORKSPACE, inclusive = false)
                if (!popped) {
                    navController.navigate(ROUTE_WORKSPACE) { launchSingleTop = true }
                }
            } else {
                pagerState.scrollToPage(WorkspaceTab.GITHUB.ordinal)
            }
        } else {
            navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
        }
        onConsumePendingBackgroundJobId()
    }

    LaunchedEffect(pendingWorkflowRunId, projectsUiState.loadState) {
        val targetRunId = pendingWorkflowRunId ?: return@LaunchedEffect
        if (!isProjectsLoadReady(projectsUiState.loadState)) return@LaunchedEffect
        isImmersiveDockHidden = false
        toolsViewModel.watchWorkflowRun(targetRunId)
        val hasActiveWorkspace = !coreUiState.activeWorkspaceId.isNullOrBlank()
        val fallbackProjectId = availableWorkspaces.firstOrNull()?.id
        if (hasActiveWorkspace || fallbackProjectId != null) {
            if (!hasActiveWorkspace && fallbackProjectId != null) {
                projectsViewModel.openWorkspace(fallbackProjectId)
            }
            val activeRoute = navController.currentBackStackEntry?.destination?.route
            if (activeRoute != ROUTE_WORKSPACE) {
                pendingWorkspaceTab = WorkspaceTab.GITHUB
                pendingWorkspaceTabAnimate = false
                val popped = navController.popBackStack(ROUTE_WORKSPACE, inclusive = false)
                if (!popped) {
                    navController.navigate(ROUTE_WORKSPACE) { launchSingleTop = true }
                }
            } else {
                pagerState.scrollToPage(WorkspaceTab.GITHUB.ordinal)
            }
        } else {
            navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
        }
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
        val useNavigationRail = maxWidth >= 720.dp && isWorkspaceRoute && !isFullScreenDiffRoute
        val density = LocalDensity.current
        val isImeVisible = WindowInsets.ime.getBottom(density) > 0
        val canUseFloatingDock = isWorkspaceRoute && !useNavigationRail && !isFullScreenDiffRoute
        val showUpdateSheet = !isOnboardingRoute && when (val state = updateUiState) {
            is UpdateUiState.UpdateAvailable -> {
                val settingsSnapshot = persistedSettings
                if (settingsSnapshot == null || state.isDismissed) {
                    false
                } else if (forceOpenUpdatePopup) {
                    true
                } else {
                    currentRoute == ROUTE_PROJECTS_HOME &&
                        AppUpdateManager.shouldAutoShowMainPagePopup(
                            info = state.info,
                            currentVersionCode = BuildConfig.VERSION_CODE,
                            dismissedUpdateVersionCode = settingsSnapshot.dismissedUpdateVersionCode
                        )
                }
            }
            is UpdateUiState.Downloading -> true
            is UpdateUiState.ReadyToInstall -> true
            is UpdateUiState.Error -> state.info != null && (forceOpenUpdatePopup || currentRoute == ROUTE_PROJECTS_HOME)
            else -> false
        }
        val isWeaveOverlayOpen = weaveUiState.commandsVisible ||
            weaveUiState.workspaceSearch.visible ||
            weaveUiState.terminalVisible ||
            weaveUiState.runBuild.visible ||
            weaveUiState.filesDialog != FilesDialogState.None ||
            weaveUiState.unsavedChangesPrompt != UnsavedChangesPrompt.None
        val isCoreOverlayOpen = isCoreDrawerOpen ||
            coreUiState.isAttachmentSheetVisible ||
            coreUiState.isModelSheetVisible ||
            coreUiState.isCheckpointsSheetVisible
        val isGitHubOverlayOpen = toolsUiState.github.isRepoPickerVisible ||
            toolsUiState.github.isBranchSheetVisible ||
            toolsUiState.github.pendingBranchSwitch != null ||
            toolsUiState.github.isCreateBranchSheetVisible ||
            toolsUiState.github.isCreatePrSheetVisible ||
            toolsUiState.github.isCreateRepoSheetVisible ||
            toolsUiState.github.isPullPreviewSheetVisible ||
            toolsUiState.github.activeFailureLogSheetReport != null ||
            toolsUiState.isRuntimeInfoSheetVisible ||
            toolsUiState.isAddIssueSheetVisible
        val isWorkspaceOverlayOpen = showUpdateSheet ||
            isWeaveOverlayOpen ||
            isCoreOverlayOpen ||
            isGitHubOverlayOpen
        val hasDockClearance = canUseFloatingDock && !isImeVisible && !isImmersiveDockHidden
        val isDockVisible = hasDockClearance && !isWorkspaceOverlayOpen
        val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val dockBottomClearance by animateDpAsState(
            targetValue = if (hasDockClearance) 76.dp else 0.dp,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "floating_dock_clearance"
        )
        val totalFloatingBottomPadding = if (!canUseFloatingDock) {
            navBarBottom
        } else {
            navBarBottom + dockBottomClearance
        }

        val visibleAnnouncement = persistedSettings?.let { settings ->
            socialUiState.latestAnnouncement?.takeIf { item ->
                item.isDisplayable && item.id != settings.dismissedAnnouncementId
            }
        }

        val hasPendingCrashBanner = !pendingCrashReport.isNullOrBlank()
        val canShowWorkspaceSpotlight = hasCompletedOnboarding == true &&
            hasSeenWorkspaceSpotlight == false &&
            !hasPendingCrashBanner &&
            currentRoute == ROUTE_WORKSPACE &&
            pagerState.currentPage == WorkspaceTab.CODE.ordinal &&
            weaveUiState.activeProject != null &&
            weaveUiState.surfaceMode == WeaveSurfaceMode.EDITOR &&
            !isWorkspaceOverlayOpen &&
            !isAnySocialOverlayOpen &&
            !isImeVisible &&
            (!canUseFloatingDock || isDockVisible)

        LaunchedEffect(canShowWorkspaceSpotlight) {
            if (!canShowWorkspaceSpotlight) {
                isWorkspaceSpotlightReady = false
            } else {
                delay(450L)
                isWorkspaceSpotlightReady = true
            }
        }

        val isProjectsContentLoaded = projectsUiState.loadState is ProjectsLoadState.Empty ||
            projectsUiState.loadState is ProjectsLoadState.Content
        val canShowSocialSpotlight = canShowSocialFeatureSpotlight(
            hasCompletedOnboarding = hasCompletedOnboarding,
            hasSeenSocialSpotlight = hasSeenSocialSpotlight,
            hasEvaluatedOnboardingGate = hasEvaluatedOnboardingGate,
            isGitHubConnected = projectsUiState.account.isGitHubConnected,
            isProjectsRoute = currentRoute == ROUTE_PROJECTS_HOME,
            isProjectsContentLoaded = isProjectsContentLoaded,
            isSearchActive = projectsUiState.isSearchActive,
            hasActiveSheet = projectsUiState.activeSheet != ProjectsSheetState.None,
            hasPendingDialog = projectsUiState.pendingDeleteProject != null ||
                projectsUiState.pendingPublishProject != null,
            hasVisibleAnnouncement = visibleAnnouncement != null || hasPendingCrashBanner,
            showUpdateSheet = showUpdateSheet,
            isAnySocialOverlayOpen = isAnySocialOverlayOpen
        )

        LaunchedEffect(canShowSocialSpotlight) {
            if (!canShowSocialSpotlight) {
                isSocialSpotlightReady = false
            } else {
                delay(450L)
                isSocialSpotlightReady = true
            }
        }

        CompositionLocalProvider(
            LocalFloatingDockBottomPadding provides totalFloatingBottomPadding
        ) {
            Row(modifier = Modifier.fillMaxSize()) {
                if (useNavigationRail) {
                    CodeveanNavigationRail(
                        activeTab = activeTab,
                        onBackToProjects = exitWorkspaceToProjectsHome,
                        onTabSelected = navigateToWorkspaceTab,
                        onCoreTabBoundsChanged = { workspaceCoreTabBounds = it }
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(1.dp)
                            .background(colors.hairline)
                    )
                }
                val snackbarBottomPadding = if (isDockVisible) {
                    totalFloatingBottomPadding + 8.dp
                } else {
                    navBarBottom + 8.dp
                }
                Scaffold(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    containerColor = colors.canvas,
                    contentWindowInsets = if (isOnboardingRoute) WindowInsets(0, 0, 0, 0) else WindowInsets.statusBars,
                    snackbarHost = {
                        CodeveanSnackbarHost(
                            hostState = snackbarHostState,
                            bottomPadding = snackbarBottomPadding
                        )
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                    ) {
                        CodeveanNavHost(
                            navController = navController,
                            pagerState = pagerState,
                            projectsViewModel = projectsViewModel,
                            weaveViewModel = weaveViewModel,
                            coreViewModel = coreViewModel,
                            toolsViewModel = toolsViewModel,
                            socialViewModel = socialViewModel,
                            projectsUiState = projectsUiState,
                            weaveUiState = weaveUiState,
                            coreUiState = coreUiState,
                            toolsUiState = toolsUiState,
                            socialUiState = socialUiState,
                            visibleAnnouncement = visibleAnnouncement,
                            onDismissAnnouncement = { announcementId ->
                                coroutineScope.launch {
                                    appContainer.settingsRepository.setDismissedAnnouncementId(announcementId)
                                }
                            },
                            updateUiState = updateUiState,
                            appUpdateManager = appUpdateManager,
                            storyMediaHttpClient = appContainer.baseHttpClient,
                            isDockHidden = isImmersiveDockHidden,
                            isCoreDrawerOpen = isCoreDrawerOpen,
                            onCoreDrawerOpenChanged = { isCoreDrawerOpen = it },
                            onOpenWorkspace = openWorkspaceAndNavigate,
                            onExitWorkspace = exitWorkspaceToProjectsHome,
                            onNavigateToTab = navigateToWorkspaceTab,
                            onShowSnackbar = showSnackbar,
                            onToggleDockVisibility = toggleDockVisibility,
                            onSetDockHidden = setDockHidden,
                            onMarkOnboardingCompleted = {
                                coroutineScope.launch {
                                    appContainer.settingsRepository.setOnboardingCompleted(true)
                                }
                            },
                            onResetOnboarding = {
                                coroutineScope.launch {
                                    appContainer.settingsRepository.setOnboardingCompleted(false)
                                }
                            },
                            onRequestForceOpenUpdatePopup = {
                                forceOpenUpdatePopup = true
                            },
                            onLaunchCopilotAuth = {
                                coroutineScope.launch {
                                    val stateNonce = appContainer.settingsRepository.issueCopilotAuthStateNonce()
                                    val authUrl = MainActivity.buildCopilotAuthLaunchUrl(
                                        baseUrl = AiProvider.COPILOT_BRIDGE_AUTH_URL,
                                        stateNonce = stateNonce
                                    )
                                    launchChromeCustomTabOrFallback(
                                        context = shellContext,
                                        url = authUrl
                                    )
                                }
                            },
                            onWorkspaceRunButtonBoundsChanged = { workspaceRunButtonBounds = it },
                            onSocialStoryStripBoundsChanged = { socialStoryStripBounds = it },
                            onSocialProfileButtonBoundsChanged = { socialProfileButtonBounds = it },
                            onSocialOverlayOpenChanged = { isAnySocialOverlayOpen = it },
                            modifier = Modifier.fillMaxSize()
                        )

                        if (canUseFloatingDock) {
                            CodeveanBottomNavigationBar(
                                activeTab = activeTab,
                                pageProgress = pageProgress,
                                isVisible = isDockVisible,
                                isImmersiveHidden = isImmersiveDockHidden && !isWorkspaceOverlayOpen,
                                isImeVisible = isImeVisible,
                                onTabSelected = navigateToWorkspaceTab,
                                onRevealDock = { isImmersiveDockHidden = false },
                                onCoreTabBoundsChanged = { workspaceCoreTabBounds = it },
                                modifier = Modifier.align(Alignment.BottomCenter)
                            )
                        }

                        if (!isOnboardingRoute && hasCompletedOnboarding == true && !pendingCrashReport.isNullOrBlank()) {
                            LastCrashRecoveryBanner(
                                onReportBug = { onReportCrashReport(pendingCrashReport) },
                                onDismiss = onDismissCrashReport,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .widthIn(max = 560.dp)
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            )
                        }
                    }
                }
            }
        }

        if (showUpdateSheet) {
            AppUpdateSheet(
                state = updateUiState,
                onDismiss = {
                    val dismissedVersionCode = when (val st = updateUiState) {
                        is UpdateUiState.UpdateAvailable -> st.info.remoteVersionCode
                        is UpdateUiState.ReadyToInstall -> st.info.remoteVersionCode
                        is UpdateUiState.Error -> st.info?.remoteVersionCode ?: 0
                        else -> 0
                    }
                    forceOpenUpdatePopup = false
                    appUpdateManager.dismissUpdatePrompt()
                    if (dismissedVersionCode > 0) {
                        coroutineScope.launch {
                            appContainer.settingsRepository.setDismissedUpdateVersionCode(dismissedVersionCode)
                        }
                    }
                },
                onStartUpdate = {
                    appUpdateManager.startDownloadAndInstallUpdate(shellContext.findActivity() ?: shellContext)
                },
                onInstallDownloaded = {
                    appUpdateManager.installDownloadedUpdate(shellContext.findActivity() ?: shellContext)
                }
            )
        }

        val isEvaluatingInitialRoute = hasCompletedOnboarding == null ||
            projectsUiState.loadState is ProjectsLoadState.Loading ||
            !hasEvaluatedOnboardingGate
        if (isEvaluatingInitialRoute) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.canvas)
                    .testTag("onboarding_gate_overlay")
            )
        } else if (isWorkspaceSpotlightReady && canShowWorkspaceSpotlight) {
            val runTitle = stringResource(R.string.spotlight_workspace_run_title)
            val runBody = stringResource(R.string.spotlight_workspace_run_body)
            val aiTitle = stringResource(R.string.spotlight_workspace_ai_title)
            val aiBody = stringResource(R.string.spotlight_workspace_ai_body)
            val workspaceSteps = remember(
                workspaceRunButtonBounds,
                workspaceCoreTabBounds,
                runTitle,
                runBody,
                aiTitle,
                aiBody
            ) {
                listOf(
                    SpotlightStep(
                        id = SpotlightStepIds.RUN,
                        title = runTitle,
                        body = runBody,
                        targetBounds = workspaceRunButtonBounds
                    ),
                    SpotlightStep(
                        id = SpotlightStepIds.AI,
                        title = aiTitle,
                        body = aiBody,
                        targetBounds = workspaceCoreTabBounds
                    )
                )
            }
            val markWorkspaceSeen: () -> Unit = {
                isWorkspaceSpotlightReady = false
                coroutineScope.launch {
                    appContainer.settingsRepository.setWorkspaceSpotlightSeen(true)
                }
            }
            FeatureSpotlightOverlay(
                steps = workspaceSteps,
                onComplete = markWorkspaceSeen,
                onSkip = markWorkspaceSeen
            )
        } else if (isSocialSpotlightReady && canShowSocialSpotlight) {
            val storiesTitle = stringResource(R.string.spotlight_social_stories_title)
            val storiesBody = stringResource(R.string.spotlight_social_stories_body)
            val profileTitle = stringResource(R.string.spotlight_social_profile_title)
            val profileBody = stringResource(R.string.spotlight_social_profile_body)
            val socialSteps = remember(
                socialStoryStripBounds,
                socialProfileButtonBounds,
                storiesTitle,
                storiesBody,
                profileTitle,
                profileBody
            ) {
                listOf(
                    SpotlightStep(
                        id = SpotlightStepIds.STORIES,
                        title = storiesTitle,
                        body = storiesBody,
                        targetBounds = socialStoryStripBounds
                    ),
                    SpotlightStep(
                        id = SpotlightStepIds.PROFILE_QR,
                        title = profileTitle,
                        body = profileBody,
                        targetBounds = socialProfileButtonBounds
                    )
                )
            }
            val markSocialSeen: () -> Unit = {
                isSocialSpotlightReady = false
                coroutineScope.launch {
                    appContainer.settingsRepository.setSocialSpotlightSeen(true)
                }
            }
            FeatureSpotlightOverlay(
                steps = socialSteps,
                onComplete = markSocialSeen,
                onSkip = markSocialSeen
            )
        }
    }
}

@Composable
private fun CodeveanNavHost(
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
    socialUiState: SocialUiState,
    visibleAnnouncement: SocialAnnouncement? = null,
    onDismissAnnouncement: (String) -> Unit = {},
    updateUiState: UpdateUiState,
    appUpdateManager: AppUpdateManager,
    storyMediaHttpClient: OkHttpClient,
    isDockHidden: Boolean,
    isCoreDrawerOpen: Boolean = false,
    onCoreDrawerOpenChanged: (Boolean) -> Unit = {},
    onOpenWorkspace: (projectId: String, initialTab: WorkspaceTab) -> Unit,
    onExitWorkspace: () -> Unit,
    onNavigateToTab: (WorkspaceTab) -> Unit,
    onShowSnackbar: (String) -> Unit,
    onToggleDockVisibility: () -> Unit = {},
    onSetDockHidden: (Boolean) -> Unit = {},
    onMarkOnboardingCompleted: () -> Unit = {},
    onResetOnboarding: () -> Unit = {},
    onRequestForceOpenUpdatePopup: () -> Unit = {},
    onLaunchCopilotAuth: () -> Unit = {},
    onWorkspaceRunButtonBoundsChanged: (Rect) -> Unit = {},
    onSocialStoryStripBoundsChanged: (Rect?) -> Unit = {},
    onSocialProfileButtonBoundsChanged: (Rect) -> Unit = {},
    onSocialOverlayOpenChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var launchedExportProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var qrSheetProfile by remember { mutableStateOf<SocialProfile?>(null) }
    var isQrScannerVisible by remember { mutableStateOf(false) }
    var isFindDeveloperSheetVisible by remember { mutableStateOf(false) }
    var isCreateStorySheetVisible by remember { mutableStateOf(false) }
    var storyComposerPrefill by remember { mutableStateOf<StoryComposerPrefill?>(null) }
    var activeStoryRingIndex by remember { mutableStateOf<Int?>(null) }
    var lastAutoSyncedGitHubUser by rememberSaveable { mutableStateOf<String?>(null) }

    val anySocialOverlayOpen = qrSheetProfile != null ||
        isQrScannerVisible ||
        isFindDeveloperSheetVisible ||
        isCreateStorySheetVisible ||
        activeStoryRingIndex != null ||
        socialUiState.followListState.isVisible ||
        socialUiState.activityFeed.isVisible ||
        toolsUiState.github.isRepoPickerVisible
    LaunchedEffect(anySocialOverlayOpen) {
        onSocialOverlayOpenChanged(anySocialOverlayOpen)
    }

    val ownStoryRings = remember(
        socialUiState.stories,
        projectsUiState.account.resolvedHandle,
        projectsUiState.account.effectiveGitHubUsername
    ) {
        socialUiState.buildStoryRings(
            ownHandle = projectsUiState.account.resolvedHandle,
            ownGithubLogin = projectsUiState.account.effectiveGitHubUsername
        )
    }

    val openPublicProfile: (String) -> Unit = remember(navController, socialViewModel) {
        { rawHandle ->
            val clean = SocialQrCodec.parseProfileHandle(rawHandle)
                ?: rawHandle.trim().removePrefix("@").lowercase()
            if (clean.isNotEmpty()) {
                socialViewModel.loadPublicProfile(clean)
                navController.navigate("public_profile/$clean") { launchSingleTop = true }
            }
        }
    }

    val syncOwnProfileToSocial: (
        handle: String,
        displayName: String,
        bio: String,
        languages: Set<String>,
        pinnedRepos: Set<String>,
        onResult: (ProfileSyncOutcome) -> Unit
    ) -> Unit = remember(socialViewModel, projectsUiState.account) {
        { handle, displayName, bio, languages, pinnedRepos, onResult ->
            socialViewModel.syncOwnProfile(
                isGitHubConnected = projectsUiState.account.isGitHubConnected,
                handle = handle.ifBlank {
                    projectsUiState.account.effectiveGitHubUsername
                        ?.takeIf { it.isNotBlank() }
                        ?: projectsUiState.account.resolvedHandle
                },
                displayName = displayName.ifBlank { projectsUiState.account.resolvedDisplayName },
                bio = bio,
                languages = languages,
                pinnedRepos = pinnedRepos,
                avatarUrl = projectsUiState.account.resolvedRemoteAvatarUrl,
                onResult = onResult
            )
        }
    }

    LaunchedEffect(
        projectsUiState.account.isGitHubConnected,
        projectsUiState.account.effectiveGitHubUsername
    ) {
        val acct = projectsUiState.account
        val ghLogin = acct.effectiveGitHubUsername?.trim().orEmpty()
        if (acct.isGitHubConnected && ghLogin.isNotEmpty() && lastAutoSyncedGitHubUser != ghLogin) {
            lastAutoSyncedGitHubUser = ghLogin
            val initialHandle = acct.resolvedHandle.removePrefix("@")
                .takeIf { it.isNotBlank() && !it.equals("local", ignoreCase = true) }
                ?: ghLogin
            syncOwnProfileToSocial(
                initialHandle,
                acct.resolvedDisplayName,
                acct.profileBio,
                acct.profileLanguages,
                acct.profilePinnedRepos
            ) {}
        } else if (!acct.isGitHubConnected) {
            lastAutoSyncedGitHubUser = null
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        launchedExportProjectId = null
        val project = projectsUiState.pendingExportProject
        if (uri != null && project != null) {
            coroutineScope.launch(Dispatchers.IO) {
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

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch(Dispatchers.IO) {
                val suggestedName = runCatching {
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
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

    val coreNotificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        toolsViewModel.refreshNotificationPermissionState()
    }
    val requestCoreNotificationsForBackgroundJob: (String) -> Unit = remember(
        coreNotificationPermissionLauncher,
        context
    ) {
        { execId ->
            if (execId.startsWith("exec_bg_") &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !CodeveanMessagingService.hasPostNotificationsPermission(context)
            ) {
                coreNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(projectsUiState.pendingExportProject?.id) {
        val projectToExport = projectsUiState.pendingExportProject
        if (projectToExport == null) {
            launchedExportProjectId = null
            return@LaunchedEffect
        }
        if (launchedExportProjectId == projectToExport.id) {
            return@LaunchedEffect
        }
        launchedExportProjectId = projectToExport.id
        exportZipLauncher.launch(projectsViewModel.suggestedZipFileName(projectToExport))
    }

    LaunchedEffect(weaveUiState.pendingOpenCloudShell) {
        if (weaveUiState.pendingOpenCloudShell) {
            weaveViewModel.consumePendingOpenCloudShell()
            weaveViewModel.dismissTerminal()
            toolsViewModel.openCloudShell()
        }
    }

    val popRouteSafely: (String) -> Unit = { expectedRoute ->
        if (navController.currentDestination?.route == expectedRoute &&
            navController.previousBackStackEntry != null
        ) {
            navController.popBackStack()
        }
    }

    NavHost(
        navController = navController,
        startDestination = ROUTE_PROJECTS_HOME,
        modifier = modifier
    ) {
        onboardingAndProjectsNavGraph(
            context = context,
            navController = navController,
            projectsViewModel = projectsViewModel,
            toolsViewModel = toolsViewModel,
            socialViewModel = socialViewModel,
            projectsUiState = projectsUiState,
            toolsUiState = toolsUiState,
            socialUiState = socialUiState,
            ownStoryRings = ownStoryRings,
            visibleAnnouncement = visibleAnnouncement,
            onDismissAnnouncement = onDismissAnnouncement,
            importZipLauncher = importZipLauncher,
            popRouteSafely = popRouteSafely,
            onOpenWorkspace = onOpenWorkspace,
            onShowSnackbar = onShowSnackbar,
            onMarkOnboardingCompleted = onMarkOnboardingCompleted,
            syncOwnProfileToSocial = syncOwnProfileToSocial,
            onOpenCreateStoryModal = {
                storyComposerPrefill = null
                isCreateStorySheetVisible = true
            },
            onOpenStoryRing = { idx -> activeStoryRingIndex = idx },
            onOpenFindDeveloperModal = { isFindDeveloperSheetVisible = true },
            onSocialStoryStripBoundsChanged = onSocialStoryStripBoundsChanged,
            onSocialProfileButtonBoundsChanged = onSocialProfileButtonBoundsChanged
        )

        workspaceNavGraph(
            context = context,
            navController = navController,
            pagerState = pagerState,
            projectsViewModel = projectsViewModel,
            weaveViewModel = weaveViewModel,
            coreViewModel = coreViewModel,
            toolsViewModel = toolsViewModel,
            socialViewModel = socialViewModel,
            projectsUiState = projectsUiState,
            weaveUiState = weaveUiState,
            coreUiState = coreUiState,
            toolsUiState = toolsUiState,
            isDockHidden = isDockHidden,
            isCoreDrawerOpen = isCoreDrawerOpen,
            onCoreDrawerOpenChanged = onCoreDrawerOpenChanged,
            onExitWorkspace = onExitWorkspace,
            onNavigateToTab = onNavigateToTab,
            onShowSnackbar = onShowSnackbar,
            onToggleDockVisibility = onToggleDockVisibility,
            onSetDockHidden = onSetDockHidden,
            onLaunchCopilotAuth = onLaunchCopilotAuth,
            onWorkspaceRunButtonBoundsChanged = onWorkspaceRunButtonBoundsChanged,
            requestCoreNotificationsForBackgroundJob = requestCoreNotificationsForBackgroundJob,
            popRouteSafely = popRouteSafely,
            onOpenShareToStory = { prefill ->
                storyComposerPrefill = prefill
                isCreateStorySheetVisible = true
            }
        )

        settingsNavGraph(
            context = context,
            coroutineScope = coroutineScope,
            navController = navController,
            projectsViewModel = projectsViewModel,
            weaveViewModel = weaveViewModel,
            coreViewModel = coreViewModel,
            toolsViewModel = toolsViewModel,
            socialViewModel = socialViewModel,
            projectsUiState = projectsUiState,
            toolsUiState = toolsUiState,
            socialUiState = socialUiState,
            updateUiState = updateUiState,
            appUpdateManager = appUpdateManager,
            onNavigateToTab = onNavigateToTab,
            onShowSnackbar = onShowSnackbar,
            onResetOnboarding = onResetOnboarding,
            onRequestForceOpenUpdatePopup = onRequestForceOpenUpdatePopup,
            onLaunchCopilotAuth = onLaunchCopilotAuth,
            popRouteSafely = popRouteSafely
        )

        socialNavGraph(
            context = context,
            navController = navController,
            projectsViewModel = projectsViewModel,
            toolsViewModel = toolsViewModel,
            socialViewModel = socialViewModel,
            projectsUiState = projectsUiState,
            socialUiState = socialUiState,
            popRouteSafely = popRouteSafely,
            syncOwnProfileToSocial = syncOwnProfileToSocial,
            onOpenQrSheetProfile = { profile -> qrSheetProfile = profile }
        )
    }

    val externalCodespaceUrl = toolsUiState.github.externalCodespaceUrlToOpen
    LaunchedEffect(externalCodespaceUrl) {
        if (!externalCodespaceUrl.isNullOrBlank()) {
            launchChromeCustomTabOrFallback(context, externalCodespaceUrl)
            toolsViewModel.consumeExternalCodespaceUrl()
        }
    }

    if (toolsUiState.github.isRepoPickerVisible) {
        RepoLinkPickerSheet(
            repos = toolsUiState.github.userRepos,
            currentSlug = toolsUiState.github.repoSlug,
            isLoading = toolsUiState.github.isLoading,
            onSelectRepo = toolsViewModel::linkWorkspaceToRepo,
            onDismiss = toolsViewModel::dismissRepoPicker
        )
    }

    val activeNavRoute = navController.currentBackStackEntryAsState().value?.destination?.route
    SocialOverlaysHost(
        context = context,
        isInWorkspace = activeNavRoute == ROUTE_WORKSPACE,
        projectsViewModel = projectsViewModel,
        weaveViewModel = weaveViewModel,
        toolsViewModel = toolsViewModel,
        socialViewModel = socialViewModel,
        projectsUiState = projectsUiState,
        toolsUiState = toolsUiState,
        socialUiState = socialUiState,
        ownStoryRings = ownStoryRings,
        storyMediaHttpClient = storyMediaHttpClient,
        qrSheetProfile = qrSheetProfile,
        onQrSheetProfileChanged = { qrSheetProfile = it },
        isQrScannerVisible = isQrScannerVisible,
        onQrScannerVisibleChanged = { isQrScannerVisible = it },
        isFindDeveloperSheetVisible = isFindDeveloperSheetVisible,
        onFindDeveloperSheetVisibleChanged = { isFindDeveloperSheetVisible = it },
        isCreateStorySheetVisible = isCreateStorySheetVisible,
        onCreateStorySheetVisibleChanged = { isCreateStorySheetVisible = it },
        storyComposerPrefill = storyComposerPrefill,
        onStoryComposerPrefillChanged = { storyComposerPrefill = it },
        activeStoryRingIndex = activeStoryRingIndex,
        onActiveStoryRingIndexChanged = { activeStoryRingIndex = it },
        openPublicProfile = openPublicProfile,
        onOpenWorkspace = onOpenWorkspace,
        onShowSnackbar = onShowSnackbar
    )
}
