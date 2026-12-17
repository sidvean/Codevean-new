package com.sidvean.codevean.core.navigation

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.auth.findActivity
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.runtime.ApkInstallResult
import com.sidvean.codevean.core.data.runtime.ApkInstaller
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.openInSystemFiles
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.dockPillShape
import com.sidvean.codevean.core.designsystem.dockShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.core.di.AppContainer
import com.sidvean.codevean.core.notifications.CodeveanMessagingService
import com.sidvean.codevean.core.ui.AppUpdateSheet
import com.sidvean.codevean.core.ui.LastCrashRecoveryBanner
import com.sidvean.codevean.feature.core.CoreScreen
import com.sidvean.codevean.feature.core.CoreViewModel
import com.sidvean.codevean.feature.core.EditorCoreSplitScreen
import com.sidvean.codevean.feature.core.LearnModeScreen
import com.sidvean.codevean.feature.core.ReviewEditScreen
import com.sidvean.codevean.feature.onboarding.FeatureSpotlightOverlay
import com.sidvean.codevean.feature.onboarding.OnboardingScreen
import com.sidvean.codevean.feature.onboarding.OnboardingStarter
import com.sidvean.codevean.feature.onboarding.SpotlightStep
import com.sidvean.codevean.feature.onboarding.SpotlightStepIds
import com.sidvean.codevean.feature.profile.ProfileScreen
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.ProjectsLoadState
import com.sidvean.codevean.feature.projects.ProjectsScreen
import com.sidvean.codevean.feature.projects.ProjectsViewModel
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.feature.social.ActivityFeedSheet
import com.sidvean.codevean.feature.social.CreateStoryMode
import com.sidvean.codevean.feature.social.CreateStorySheet
import com.sidvean.codevean.feature.social.FindDeveloperSheet
import com.sidvean.codevean.feature.social.FollowListSheet
import com.sidvean.codevean.feature.social.ProfileQrSheet
import com.sidvean.codevean.feature.social.ProfileSyncOutcome
import com.sidvean.codevean.feature.social.PublicProfileScreen
import com.sidvean.codevean.feature.social.QrScannerOverlay
import com.sidvean.codevean.feature.social.SocialQrCodec
import com.sidvean.codevean.feature.social.SocialUiState
import com.sidvean.codevean.feature.social.SocialViewModel
import com.sidvean.codevean.feature.social.StoryViewerScreen
import com.sidvean.codevean.feature.tools.AiBrainKeysScreen
import com.sidvean.codevean.feature.tools.AppSettingsScreen
import com.sidvean.codevean.feature.tools.CoreMemoryScreen
import com.sidvean.codevean.feature.tools.GitHubBuildsScreen
import com.sidvean.codevean.feature.tools.IssuesMilestonesScreen
import com.sidvean.codevean.feature.tools.KeyboardAccessorySettingsScreen
import com.sidvean.codevean.feature.tools.RepoLinkPickerSheet
import com.sidvean.codevean.feature.tools.ToolsUiState
import com.sidvean.codevean.feature.tools.ToolsViewModel
import com.sidvean.codevean.feature.weave.WeaveScreen
import com.sidvean.codevean.feature.weave.WeaveViewModel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

private const val ROUTE_ONBOARDING = "onboarding"
private const val ROUTE_PROFILE = "profile"
private const val ROUTE_PUBLIC_PROFILE_PATTERN = "public_profile/{handle}"
internal const val ROUTE_PROJECTS_HOME = "projects_home"
internal const val ROUTE_WORKSPACE = "workspace"
private const val ROUTE_CORE_REVIEW = "core_review"
private const val ROUTE_CORE_SPLIT = "core_split"
private const val ROUTE_CORE_LEARN = "core_learn"
private const val ROUTE_TOOLS_AI_BRAIN = "tools_ai_brain"
private const val ROUTE_TOOLS_GITHUB = "tools_github"
private const val ROUTE_TOOLS_ISSUES = "tools_issues"
private const val ROUTE_TOOLS_APP_SETTINGS = "tools_app_settings"
private const val ROUTE_TOOLS_CORE_MEMORY = "tools_core_memory"
private const val ROUTE_TOOLS_KEYBOARD_ACCESSORY = "tools_keyboard_accessory"

private data class StoryComposerPrefill(
    val code: String? = null,
    val language: String? = null,
    val repoSlug: String? = null,
    val mode: CreateStoryMode? = null
)

/**
 * 3-tab destinations inside an active Codevean Workspace (`ROUTE_WORKSPACE`).
 */
enum class WorkspaceTab(
    val route: String,
    @StringRes val labelRes: Int,
    val testTag: String
) {
    CODE(route = "code", labelRes = R.string.nav_code, testTag = "nav_tab_code"),
    CORE(route = "core", labelRes = R.string.nav_core, testTag = "nav_tab_core"),
    GITHUB(route = "github", labelRes = R.string.nav_github, testTag = "nav_tab_github");

    fun icon(): ImageVector = when (this) {
        CODE -> CodeveanIcons.CodeSlash
        CORE -> CodeveanIcons.CoreHex
        GITHUB -> CodeveanIcons.GitBranch
    }
}

internal fun canShowSocialFeatureSpotlight(
    hasCompletedOnboarding: Boolean?,
    hasSeenSocialSpotlight: Boolean?,
    hasEvaluatedOnboardingGate: Boolean,
    isGitHubConnected: Boolean,
    isProjectsRoute: Boolean,
    isProjectsContentLoaded: Boolean,
    isSearchActive: Boolean,
    hasActiveSheet: Boolean,
    hasPendingDialog: Boolean,
    hasVisibleAnnouncement: Boolean,
    showUpdateSheet: Boolean,
    isAnySocialOverlayOpen: Boolean
): Boolean = hasCompletedOnboarding == true &&
    hasSeenSocialSpotlight == false &&
    hasEvaluatedOnboardingGate &&
    isGitHubConnected &&
    isProjectsRoute &&
    isProjectsContentLoaded &&
    !isSearchActive &&
    !hasActiveSheet &&
    !hasPendingDialog &&
    !hasVisibleAnnouncement &&
    !showUpdateSheet &&
    !isAnySocialOverlayOpen

internal enum class OnboardingGateDecision {
    WAIT,
    SHOW_ONBOARDING,
    SKIP_TO_HOME
}

internal fun isProjectsLoadReady(loadState: com.sidvean.codevean.feature.projects.ProjectsLoadState): Boolean =
    loadState is com.sidvean.codevean.feature.projects.ProjectsLoadState.Empty ||
        loadState is com.sidvean.codevean.feature.projects.ProjectsLoadState.Content

internal fun evaluateOnboardingGate(
    hasEvaluated: Boolean,
    hasCompletedOnboarding: Boolean?,
    loadState: com.sidvean.codevean.feature.projects.ProjectsLoadState,
    currentRoute: String?
): OnboardingGateDecision {
    if (hasEvaluated || hasCompletedOnboarding == null || currentRoute == null) {
        return OnboardingGateDecision.WAIT
    }
    val hasZeroProjects = when (loadState) {
        is com.sidvean.codevean.feature.projects.ProjectsLoadState.Empty -> true
        is com.sidvean.codevean.feature.projects.ProjectsLoadState.Content -> loadState.workspaces.isEmpty()
        is com.sidvean.codevean.feature.projects.ProjectsLoadState.Loading,
        is com.sidvean.codevean.feature.projects.ProjectsLoadState.Error -> return OnboardingGateDecision.WAIT
    }
    return if (!hasCompletedOnboarding && hasZeroProjects && currentRoute == ROUTE_PROJECTS_HOME) {
        OnboardingGateDecision.SHOW_ONBOARDING
    } else {
        OnboardingGateDecision.SKIP_TO_HOME
    }
}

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
    val shellContext = androidx.compose.ui.platform.LocalContext.current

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

    // Quiet offline-first Social + public Founder announcement refresh & once-per-session login ping
    LaunchedEffect(projectsUiState.account.isGitHubConnected) {
        val connected = projectsUiState.account.isGitHubConnected
        socialViewModel.pingSessionLoginEventSilently(isGitHubConnected = connected)
        socialViewModel.refreshQuietly(isGitHubConnected = connected)
    }

    // Handle codevean://u/{handle} deep links directly into PublicProfileScreen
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
            if (isWorkspaceRoute && (activeTab == WorkspaceTab.CODE || activeTab == WorkspaceTab.CORE)) {
                isImmersiveDockHidden = !isImmersiveDockHidden
            } else {
                isImmersiveDockHidden = false
            }
        }
    }

    val setDockHidden: (Boolean) -> Unit = remember(activeTab, isWorkspaceRoute) {
        { hidden ->
            if (isWorkspaceRoute && (activeTab == WorkspaceTab.CODE || activeTab == WorkspaceTab.CORE)) {
                isImmersiveDockHidden = hidden
            } else {
                isImmersiveDockHidden = false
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
            kotlinx.coroutines.delay(900L)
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

    // Auto-open workspace after Create / Clone / Import ZIP / Onboarding starter completes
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

    // Notification deep links -> focus target background job; guard empty workspace state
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
        val density = androidx.compose.ui.platform.LocalDensity.current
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
            weaveUiState.filesDialog != com.sidvean.codevean.feature.weave.FilesDialogState.None ||
            weaveUiState.unsavedChangesPrompt != com.sidvean.codevean.feature.weave.UnsavedChangesPrompt.None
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
            weaveUiState.surfaceMode == com.sidvean.codevean.feature.weave.WeaveSurfaceMode.EDITOR &&
            !isWorkspaceOverlayOpen &&
            !isAnySocialOverlayOpen &&
            !isImeVisible &&
            (!canUseFloatingDock || isDockVisible)

        LaunchedEffect(canShowWorkspaceSpotlight) {
            if (!canShowWorkspaceSpotlight) {
                isWorkspaceSpotlightReady = false
            } else {
                kotlinx.coroutines.delay(450L)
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
            hasActiveSheet = projectsUiState.activeSheet != com.sidvean.codevean.feature.projects.ProjectsSheetState.None,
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
                kotlinx.coroutines.delay(450L)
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
                                    val authUrl = com.sidvean.codevean.MainActivity.buildCopilotAuthLaunchUrl(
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
    projectsUiState: com.sidvean.codevean.feature.projects.ProjectsUiState,
    weaveUiState: com.sidvean.codevean.feature.weave.WeaveUiState,
    coreUiState: com.sidvean.codevean.feature.core.CoreUiState,
    toolsUiState: ToolsUiState,
    socialUiState: SocialUiState,
    visibleAnnouncement: com.sidvean.codevean.core.data.social.SocialAnnouncement? = null,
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
    val context = androidx.compose.ui.platform.LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var launchedExportProjectId by rememberSaveable { mutableStateOf<String?>(null) }

    // Social sheets & full-screen overlays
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

    // Auto-sync own profile once on GitHub sign-in / app launch so GET /users/{handle} & QR work immediately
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

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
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

    // Hoisted above HorizontalPager so it is never disposed when swiping between tabs (beyondViewportPageCount = 0)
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
        composable(route = ROUTE_ONBOARDING) {
            val isReplayingFromSettings = navController.previousBackStackEntry?.destination?.route == ROUTE_TOOLS_APP_SETTINGS
            OnboardingScreen(
                selectedThemeFamily = toolsUiState.settings.themeFamily,
                selectedThemeSurfaceMode = toolsUiState.settings.themeSurfaceMode,
                projectsUiState = projectsUiState,
                gitHubTokenDraft = toolsUiState.github.tokenDraftInput,
                gitHubTokenError = toolsUiState.github.errorBanner,
                isSavingGitHubToken = toolsUiState.github.isLoading,
                onSelectTheme = { family, mode ->
                    toolsViewModel.setThemeFamily(family)
                    toolsViewModel.setThemeSurfaceMode(mode)
                },
                onContinueWithGitHub = {
                    val activity = context.findActivity()
                    if (activity != null) {
                        projectsViewModel.signInWithGitHub(activity)
                    } else {
                        projectsViewModel.reportAuthError("Unable to launch GitHub sign-in from this window.")
                    }
                },
                onGitHubTokenDraftChanged = toolsViewModel::onGitHubTokenDraftChanged,
                onSaveGitHubPat = toolsViewModel::saveGitHubToken,
                onStarterSelected = { starter ->
                    when (starter) {
                        OnboardingStarter.C -> {
                            onMarkOnboardingCompleted()
                            projectsViewModel.createOnboardingStarterProject(
                                name = "Hello C",
                                template = LanguageTemplate.C,
                                files = mapOf(
                                    "hello.c" to """
                                        #include <stdio.h>

                                        int main(void) {
                                            printf("Hello, Codevean!\n");
                                            return 0;
                                        }
                                    """.trimIndent() + "\n"
                                )
                            )
                        }
                        OnboardingStarter.PYTHON -> {
                            onMarkOnboardingCompleted()
                            projectsViewModel.createOnboardingStarterProject(
                                name = "Hello Python",
                                template = LanguageTemplate.PYTHON,
                                files = mapOf(
                                    "main.py" to """
                                        def main() -> None:
                                            print("Hello, Codevean!")


                                        if __name__ == "__main__":
                                            main()
                                    """.trimIndent() + "\n"
                                )
                            )
                        }
                        OnboardingStarter.BLANK -> {
                            onMarkOnboardingCompleted()
                            projectsViewModel.createOnboardingStarterProject(
                                name = "Untitled",
                                template = LanguageTemplate.C,
                                files = emptyMap()
                            )
                        }
                        OnboardingStarter.CLONE_REPO -> {
                            projectsViewModel.openCloneRepoSheet()
                        }
                    }
                },
                onCompleteToProjects = {
                    onMarkOnboardingCompleted()
                    if (isReplayingFromSettings) {
                        popRouteSafely(ROUTE_ONBOARDING)
                    } else {
                        val popped = navController.popBackStack(ROUTE_PROJECTS_HOME, inclusive = false)
                        if (!popped) {
                            navController.navigate(ROUTE_PROJECTS_HOME) { launchSingleTop = true }
                        }
                    }
                },
                onSkip = {
                    onMarkOnboardingCompleted()
                    if (isReplayingFromSettings) {
                        popRouteSafely(ROUTE_ONBOARDING)
                    } else {
                        val popped = navController.popBackStack(ROUTE_PROJECTS_HOME, inclusive = false)
                        if (!popped) {
                            navController.navigate(ROUTE_PROJECTS_HOME) { launchSingleTop = true }
                        }
                    }
                },
                onDismissSheet = projectsViewModel::dismissSheet,
                onCloneRepoInputChanged = projectsViewModel::onCloneRepositoryInputChanged,
                onCloneBranchSelected = projectsViewModel::onCloneBranchSelected,
                onSubmitCloneRepo = projectsViewModel::submitCloneRepository,
                onCloneSearchModeChanged = projectsViewModel::onCloneSearchModeChanged,
                onGlobalSearchQueryChanged = projectsViewModel::onGlobalSearchQueryChanged,
                onGlobalLanguageFilterChanged = projectsViewModel::onGlobalLanguageFilterChanged,
                onGlobalSortChanged = projectsViewModel::onGlobalSortChanged,
                onRetryGlobalSearch = projectsViewModel::onRetryGlobalSearch,
                onSelectGlobalSearchRepo = projectsViewModel::onSelectGlobalSearchRepo,
                onQuickCloneGlobalSearchRepo = projectsViewModel::onQuickCloneGlobalSearchRepo
            )
        }

        composable(route = ROUTE_PROJECTS_HOME) {
            ProjectsScreen(
                uiState = projectsUiState,
                onRetryLoad = projectsViewModel::observeProjects,
                onToggleSearch = projectsViewModel::toggleSearch,
                onSearchQueryChanged = projectsViewModel::onSearchQueryChanged,
                onSearchScopeChanged = projectsViewModel::onSearchScopeChanged,
                onHomeGitHubLanguageFilterChanged = projectsViewModel::onHomeGitHubLanguageFilterChanged,
                onHomeGitHubSortChanged = projectsViewModel::onHomeGitHubSortChanged,
                onRetryHomeGitHubSearch = projectsViewModel::onRetryHomeGitHubSearch,
                onSelectHomeAuthorizedRepo = projectsViewModel::onSelectHomeAuthorizedRepo,
                onQuickCloneHomeAuthorizedRepo = projectsViewModel::onQuickCloneHomeAuthorizedRepo,
                onTogglePinHomeAuthorizedRepo = { repo ->
                    projectsViewModel.togglePinRepoToProfile(repo.slug) { updatedPinned ->
                        val acct = projectsUiState.account
                        syncOwnProfileToSocial(
                            acct.resolvedHandle,
                            acct.resolvedDisplayName,
                            acct.profileBio,
                            acct.profileLanguages,
                            updatedPinned
                        ) {}
                    }
                },
                onSelectHomeGitHubRepo = projectsViewModel::onSelectHomeGitHubRepo,
                onQuickCloneHomeGitHubRepo = projectsViewModel::onQuickCloneHomeGitHubRepo,
                onWorkspaceClick = { project ->
                    onOpenWorkspace(project.id, WorkspaceTab.CODE)
                },
                onOpenWorkspaceInCore = { project ->
                    onOpenWorkspace(project.id, WorkspaceTab.CORE)
                },
                onExportWorkspaceZip = projectsViewModel::requestExportWorkspaceZip,
                onRequestDeleteWorkspace = projectsViewModel::requestDeleteWorkspace,
                onCancelDeleteWorkspace = projectsViewModel::cancelDeleteWorkspace,
                onConfirmDeleteWorkspace = projectsViewModel::confirmDeleteWorkspace,
                onOpenAccountSheet = {
                    projectsViewModel.refreshAccountStatus()
                    navController.navigate(ROUTE_PROFILE) { launchSingleTop = true }
                },
                onOpenCreateSheet = { projectsViewModel.openCreateProjectSheet() },
                onOpenCreateSheetWithTemplate = projectsViewModel::openCreateProjectSheet,
                onOpenCloneSheet = projectsViewModel::openCloneRepoSheet,
                onDismissSheet = projectsViewModel::dismissSheet,
                onTemplateSelected = projectsViewModel::onTemplateSelected,
                onCreateNameChanged = projectsViewModel::onCreateProjectNameChanged,
                onSubmitCreateProject = projectsViewModel::submitCreateLocalProject,
                onCloneRepoInputChanged = projectsViewModel::onCloneRepositoryInputChanged,
                onCloneBranchSelected = projectsViewModel::onCloneBranchSelected,
                onSubmitCloneRepo = projectsViewModel::submitCloneRepository,
                onCloneSearchModeChanged = projectsViewModel::onCloneSearchModeChanged,
                onGlobalSearchQueryChanged = projectsViewModel::onGlobalSearchQueryChanged,
                onGlobalLanguageFilterChanged = projectsViewModel::onGlobalLanguageFilterChanged,
                onGlobalSortChanged = projectsViewModel::onGlobalSortChanged,
                onRetryGlobalSearch = projectsViewModel::onRetryGlobalSearch,
                onSelectGlobalSearchRepo = projectsViewModel::onSelectGlobalSearchRepo,
                onQuickCloneGlobalSearchRepo = projectsViewModel::onQuickCloneGlobalSearchRepo,
                onImportWorkspaceZipClick = {
                    importZipLauncher.launch(
                        arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                    )
                },
                onRenameWorkspace = projectsViewModel::renameWorkspace,
                onDuplicateWorkspace = projectsViewModel::duplicateWorkspace,
                onShowInFiles = { project ->
                    openInSystemFiles(
                        context = context,
                        targetFile = File(project.workspacePath),
                        workspacesRoot = WorkspaceFileManager(context).workspacesRoot,
                        onShowMessage = onShowSnackbar
                    )
                },
                storyRings = ownStoryRings,
                onCreateStoryClick = {
                    val workspaces = (projectsUiState.loadState as? ProjectsLoadState.Content)
                        ?.workspaces
                        .orEmpty()
                    socialViewModel.loadLocalWorkspaceSnippets(workspaces)
                    socialViewModel.clearStoryCreateError()
                    storyComposerPrefill = null
                    isCreateStorySheetVisible = true
                },
                onOpenStoryRing = { ring ->
                    val idx = ownStoryRings.indexOfFirst {
                        it.authorHandle.equals(ring.authorHandle, ignoreCase = true)
                    }
                    if (idx >= 0) {
                        activeStoryRingIndex = idx
                    }
                },
                onOpenFindOrScan = {
                    socialViewModel.clearFindSearch()
                    isFindDeveloperSheetVisible = true
                },
                onRequestPublishToProfile = projectsViewModel::requestPublishProjectToProfile,
                onCancelPublishToProfile = projectsViewModel::cancelPublishProjectToProfile,
                onConfirmPublishToProfile = { project, asGist ->
                    projectsViewModel.publishProjectToProfile(
                        project = project,
                        asGist = asGist,
                        onPublishedSlug = { newSlug ->
                            val acct = projectsUiState.account
                            syncOwnProfileToSocial(
                                acct.resolvedHandle,
                                acct.resolvedDisplayName,
                                acct.profileBio,
                                acct.profileLanguages,
                                acct.profilePinnedRepos + newSlug
                            ) {}
                        }
                    )
                },
                announcement = visibleAnnouncement,
                onDismissAnnouncement = onDismissAnnouncement,
                onOpenAnnouncementUrl = { rawUrl ->
                    val safeUrl = com.sidvean.codevean.core.data.social.SocialAnnouncement.sanitizeSafeHttpsUrl(rawUrl)
                    if (safeUrl != null) {
                        val intent = android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(safeUrl)
                        )
                        try {
                            context.startActivity(intent)
                        } catch (_: android.content.ActivityNotFoundException) {
                            onShowSnackbar(context.getString(R.string.announcement_open_link_failed))
                        }
                    }
                },
                activityUnreadCount = socialUiState.activityFeed.unreadCount,
                onOpenActivityFeed = socialViewModel::openActivityFeed,
                onStoryStripBoundsChanged = onSocialStoryStripBoundsChanged,
                onProfileButtonBoundsChanged = onSocialProfileButtonBoundsChanged
            )
        }

        composable(route = ROUTE_WORKSPACE) {
            // Priority #2 & #3 back handling (inner overlays inside HorizontalPager run first!)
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
                                        storyComposerPrefill = StoryComposerPrefill(
                                            code = code,
                                            language = language,
                                            repoSlug = repoSlug,
                                            mode = CreateStoryMode.CODE_CARD
                                        )
                                        isCreateStorySheetVisible = true
                                    }
                                },
                                onExportPracticalPdf = { fileName, sourceCode, consoleOutput ->
                                    val activeProjectName = weaveUiState.activeProject?.name ?: "Codevean"
                                    val handle = projectsUiState.account.resolvedHandle
                                    coroutineScope.launch {
                                        com.sidvean.codevean.core.data.workspace.PracticalPdfExporter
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
                                        com.sidvean.codevean.core.data.workspace.PracticalPdfExporter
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
                                }
                            )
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

        composable(route = ROUTE_TOOLS_AI_BRAIN) {
            AiBrainKeysScreen(
                uiState = toolsUiState,
                onNavigateBack = { popRouteSafely(ROUTE_TOOLS_AI_BRAIN) },
                onSelectProvider = toolsViewModel::selectAiProvider,
                onSelectEffortLevel = toolsViewModel::setAiEffortLevel,
                onToggleShowThinking = toolsViewModel::setShowThinking,
                onToggleProviderInCore = toolsViewModel::setCoreExtraProviderEnabled,
                onCustomBaseUrlChanged = toolsViewModel::onCustomBaseUrlChanged,
                onSaveCustomBaseUrl = toolsViewModel::saveCustomBaseUrl,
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
                onTestConnection = toolsViewModel::testApiKeyConnection,
                onSignInWithGitHub = {
                    val activity = context.findActivity()
                    if (activity != null) {
                        projectsViewModel.signInWithGitHub(activity)
                    } else {
                        projectsViewModel.reportAuthError("Unable to launch GitHub sign-in from this window.")
                    }
                },
                onSignInWithCopilot = onLaunchCopilotAuth,
                onDisconnectCopilot = toolsViewModel::disconnectCopilotBridge,
                onRefreshCopilotUsage = toolsViewModel::fetchCopilotUsage,
                onOpenCoreMemory = {
                    navController.navigate(ROUTE_TOOLS_CORE_MEMORY) { launchSingleTop = true }
                }
            )
        }

        composable(route = ROUTE_TOOLS_GITHUB) {
            GitHubBuildsContent(
                toolsUiState = toolsUiState,
                toolsViewModel = toolsViewModel,
                coreViewModel = coreViewModel,
                navController = navController,
                isWorkspaceTab = false,
                onNavigateBack = { popRouteSafely(ROUTE_TOOLS_GITHUB) },
                onNavigateToTab = onNavigateToTab,
                onShowSnackbar = onShowSnackbar
            )
        }

        composable(route = ROUTE_TOOLS_ISSUES) {
            IssuesMilestonesScreen(
                uiState = toolsUiState,
                onNavigateBack = { popRouteSafely(ROUTE_TOOLS_ISSUES) },
                onSelectFilter = toolsViewModel::selectIssueFilter,
                onToggleIssueDone = toolsViewModel::toggleIssueDone,
                onDeleteIssue = toolsViewModel::deleteIssue,
                onJumpToFileLine = { filePath, line ->
                    weaveViewModel.openFile(filePath, line)
                    onNavigateToTab(WorkspaceTab.CODE)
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
            val workspacesCount = (projectsUiState.loadState as? ProjectsLoadState.Content)
                ?.workspaces
                ?.size
                ?: 0
            AppSettingsScreen(
                uiState = toolsUiState,
                onNavigateBack = { popRouteSafely(ROUTE_TOOLS_APP_SETTINGS) },
                onFontSizeChanged = toolsViewModel::setEditorFontSize,
                onTabWidthChanged = toolsViewModel::setTabWidth,
                onWordWrapChanged = toolsViewModel::setWordWrap,
                onAutoSaveChanged = toolsViewModel::setAutoSave,
                onThemeFamilyChanged = toolsViewModel::setThemeFamily,
                onThemeSurfaceModeChanged = toolsViewModel::setThemeSurfaceMode,
                onOpenKeyboardAccessory = {
                    navController.navigate(ROUTE_TOOLS_KEYBOARD_ACCESSORY) { launchSingleTop = true }
                },
                onOpenAiBrainKeys = {
                    navController.navigate(ROUTE_TOOLS_AI_BRAIN) { launchSingleTop = true }
                },
                onShowThinkingChanged = toolsViewModel::setShowThinking,
                onAiEffortLevelChanged = toolsViewModel::setAiEffortLevel,
                onOpenCoreMemory = {
                    navController.navigate(ROUTE_TOOLS_CORE_MEMORY) { launchSingleTop = true }
                },
                onClearOfflineCache = toolsViewModel::clearOfflineEngineCache,
                onCustomRunnerUrlChanged = toolsViewModel::onCustomRunnerUrlChanged,
                onCustomRunnerTokenChanged = toolsViewModel::onCustomRunnerTokenChanged,
                onSaveCustomRunner = toolsViewModel::saveCustomRunnerConfig,
                onClearCustomRunner = toolsViewModel::clearCustomRunnerConfig,
                onResetCustomRunnerDraft = toolsViewModel::resetCustomRunnerDraft,
                onClearCustomRunnerToken = toolsViewModel::clearCustomRunnerToken,
                onTestCustomRunnerHealth = toolsViewModel::testCustomRunnerHealth,
                updateUiState = updateUiState,
                onCheckForUpdates = {
                    coroutineScope.launch {
                        appUpdateManager.checkForUpdate(force = true)
                    }
                },
                onOpenUpdatePrompt = {
                    onRequestForceOpenUpdatePopup()
                    if (updateUiState is UpdateUiState.ReadyToInstall) {
                        appUpdateManager.installDownloadedUpdate(context.findActivity() ?: context)
                    } else {
                        appUpdateManager.reopenUpdatePrompt()
                    }
                },
                onReplayIntro = {
                    navController.navigate(ROUTE_ONBOARDING) { launchSingleTop = true }
                },
                onReplayFeatureTour = {
                    toolsViewModel.resetFeatureSpotlights()
                    onShowSnackbar(context.getString(R.string.settings_replay_feature_tour_snackbar))
                },
                projectsCount = workspacesCount,
                onPingAzureServices = toolsViewModel::pingAzureServices,
                onReceiveNightlyCiBuildsChanged = toolsViewModel::setReceiveNightlyCiBuilds,
                onFounderOtaVersionTagChanged = toolsViewModel::onFounderOtaVersionTagChanged,
                onFounderOtaWhatsNewChanged = toolsViewModel::onFounderOtaWhatsNewChanged,
                onFounderOtaWhatsFixedChanged = toolsViewModel::onFounderOtaWhatsFixedChanged,
                onDraftFounderOtaWithCopilot = toolsViewModel::draftFounderOtaWithCopilot,
                onRequestPublishFounderOta = toolsViewModel::requestConfirmPublishFounderOta,
                onConfirmPublishFounderOta = toolsViewModel::publishFounderOtaUpdate,
                onDismissConfirmPublishFounderOta = toolsViewModel::dismissConfirmPublishFounderOta,
                onRefreshAdminLiveLogins = toolsViewModel::refreshAdminLiveLogins,
                onRefreshAdminReports = toolsViewModel::refreshAdminReports,
                onDismissAdminReport = toolsViewModel::dismissAdminReport,
                onDeleteStoryAndResolveReport = toolsViewModel::deleteStoryAndResolveAdminReport,
                onAdminAnnouncementTitleChanged = toolsViewModel::onAdminAnnouncementTitleChanged,
                onAdminAnnouncementMessageChanged = toolsViewModel::onAdminAnnouncementMessageChanged,
                onAdminAnnouncementCtaLabelChanged = toolsViewModel::onAdminAnnouncementCtaLabelChanged,
                onAdminAnnouncementCtaUrlChanged = toolsViewModel::onAdminAnnouncementCtaUrlChanged,
                onSendAdminAnnouncement = {
                    toolsViewModel.publishFounderAnnouncement(
                        onPublished = { socialViewModel.refreshAnnouncementQuietly(force = true) }
                    )
                },
                onClearAdminAnnouncement = {
                    toolsViewModel.clearFounderAnnouncement(
                        onCleared = { socialViewModel.refreshAnnouncementQuietly(force = true) }
                    )
                },
                onRefreshFounderServerHealth = toolsViewModel::refreshFounderServerHealth,
                onFounderServerAlertsEnabledChanged = toolsViewModel::setFounderServerAlertsEnabled,
                onPreferOfflineRunnerChanged = toolsViewModel::setPreferOfflineRunner,
                onDeveloperModeChanged = toolsViewModel::setDeveloperModeEnabled,
                privacySettings = socialUiState.privacySettings,
                onLoadPrivacySettings = {
                    socialViewModel.loadPrivacySettings(projectsUiState.account.isGitHubConnected)
                },
                onToggleHideFollowLists = socialViewModel::setHideFollowLists,
                onUnhideStoryUser = socialViewModel::unhideStoriesFromUser,
                onAdminReplayOnboarding = {
                    onResetOnboarding()
                    navController.navigate(ROUTE_ONBOARDING) { launchSingleTop = true }
                },
                accountState = projectsUiState.account,
                onOpenAccountProfile = {
                    projectsViewModel.refreshAccountStatus()
                    navController.navigate(ROUTE_PROFILE) { launchSingleTop = true }
                }
            )
        }

        composable(route = ROUTE_PROFILE) {
            val workspacesCount = (projectsUiState.loadState as? ProjectsLoadState.Content)
                ?.workspaces
                ?.size
                ?: 0
            val cameFromSettings = navController.previousBackStackEntry?.destination?.route == ROUTE_TOOLS_APP_SETTINGS
            LaunchedEffect(
                projectsUiState.account.isGitHubConnected,
                projectsUiState.account.resolvedHandle
            ) {
                socialViewModel.loadOwnSocialProfile(
                    rawHandle = projectsUiState.account.resolvedHandle,
                    isGitHubConnected = projectsUiState.account.isGitHubConnected
                )
            }
            ProfileScreen(
                accountState = projectsUiState.account,
                projectsCount = workspacesCount,
                onNavigateBack = { popRouteSafely(ROUTE_PROFILE) },
                onSaveCustomAvatarPath = projectsViewModel::saveCustomAvatarPath,
                onResetCustomAvatarToGitHub = projectsViewModel::resetCustomAvatarToGitHub,
                onSaveProfileIdentity = { displayName, handle, bio ->
                    val validationError = projectsViewModel.validateProfileHandleForSave(handle)
                    if (validationError != null) {
                        projectsViewModel.reportProfileError(validationError)
                    } else {
                        val acct = projectsUiState.account
                        if (acct.isGitHubConnected) {
                            val targetHandle = if (handle.isBlank()) {
                                acct.effectiveGitHubUsername.orEmpty()
                            } else {
                                SocialQrCodec.normalizeHandle(handle).orEmpty()
                            }
                            syncOwnProfileToSocial(
                                targetHandle,
                                displayName.ifBlank { acct.resolvedDisplayName },
                                bio,
                                acct.profileLanguages,
                                acct.profilePinnedRepos
                            ) { outcome ->
                                when (outcome) {
                                    ProfileSyncOutcome.Synced,
                                    ProfileSyncOutcome.OfflineOrTransient -> {
                                        projectsViewModel.saveProfileIdentity(displayName, handle, bio)
                                    }
                                    is ProfileSyncOutcome.Rejected -> {
                                        // Keep the previous valid local handle intact so QR & Story Ring stay synced with server.
                                    }
                                }
                            }
                        } else {
                            projectsViewModel.saveProfileIdentity(displayName, handle, bio)
                        }
                    }
                },
                onToggleProfileLanguage = { lang ->
                    val current = projectsUiState.account.profileLanguages
                    val updated = if (lang in current) current - lang else current + lang
                    projectsViewModel.toggleProfileLanguage(lang)
                    val acct = projectsUiState.account
                    syncOwnProfileToSocial(
                        acct.resolvedHandle,
                        acct.resolvedDisplayName,
                        acct.profileBio,
                        updated,
                        acct.profilePinnedRepos
                    ) {}
                },
                onReportProfileError = projectsViewModel::reportProfileError,
                onContinueWithGitHub = {
                    val activity = context.findActivity()
                    if (activity != null) {
                        projectsViewModel.signInWithGitHub(activity)
                    } else {
                        projectsViewModel.reportAuthError("Unable to launch GitHub sign-in from this window.")
                    }
                },
                onOpenGitHubPatFallback = {
                    toolsViewModel.refreshGitHubTokenState()
                    toolsViewModel.openGitHubTokenEditor()
                    navController.navigate(ROUTE_TOOLS_GITHUB) { launchSingleTop = true }
                },
                onSignOut = projectsViewModel::signOut,
                onSaveGitAuthorIdentity = projectsViewModel::saveGitAuthorIdentity,
                onOpenByokKeys = {
                    toolsViewModel.refreshApiKeyState(fetchModelsIfKeyPresent = false)
                    navController.navigate(ROUTE_TOOLS_AI_BRAIN) { launchSingleTop = true }
                },
                onOpenAppSettings = {
                    toolsViewModel.refreshOfflineCacheSize()
                    navController.navigate(ROUTE_TOOLS_APP_SETTINGS) { launchSingleTop = true }
                },
                onOpenQrSheet = {
                    val acct = projectsUiState.account
                    val handle = acct.resolvedHandle.removePrefix("@")
                    qrSheetProfile = SocialProfile(
                        githubId = 0L,
                        githubLogin = acct.effectiveGitHubUsername.orEmpty(),
                        handle = handle,
                        displayName = acct.resolvedDisplayName,
                        bio = acct.profileBio,
                        avatarUrl = acct.resolvedRemoteAvatarUrl.orEmpty(),
                        languages = acct.profileLanguages.toList(),
                        pinnedRepos = acct.profilePinnedRepos.toList(),
                        isFounder = acct.isFounderAccount,
                        followersCount = socialUiState.ownSocialProfile?.followersCount ?: 0,
                        followingCount = socialUiState.ownSocialProfile?.followingCount ?: 0,
                        isFollowing = false
                    )
                },
                ownSocialProfile = socialUiState.ownSocialProfile,
                onFollowersClick = {
                    val handle = projectsUiState.account.resolvedHandle.removePrefix("@")
                    socialViewModel.loadFollowList(handle, isFollowers = true)
                },
                onFollowingClick = {
                    val handle = projectsUiState.account.resolvedHandle.removePrefix("@")
                    socialViewModel.loadFollowList(handle, isFollowers = false)
                },
                serverHandleError = socialUiState.profileSyncError,
                onClearServerHandleError = socialViewModel::clearProfileSyncError,
                showSettingsShortcut = !cameFromSettings
            )
        }

        composable(route = ROUTE_PUBLIC_PROFILE_PATTERN) { backStackEntry ->
            val routeHandle = backStackEntry.arguments?.getString("handle").orEmpty()
            LaunchedEffect(routeHandle) {
                if (routeHandle.isNotBlank() &&
                    !socialUiState.publicProfile.requestedHandle.equals(routeHandle, ignoreCase = true)
                ) {
                    socialViewModel.loadPublicProfile(routeHandle)
                }
            }
            val activeProfile = socialUiState.publicProfile.profile
            PublicProfileScreen(
                uiState = socialUiState.publicProfile,
                ownGitHubLogin = projectsUiState.account.effectiveGitHubUsername,
                isGitHubConnected = projectsUiState.account.isGitHubConnected,
                onNavigateBack = { popRouteSafely(ROUTE_PUBLIC_PROFILE_PATTERN) },
                onRetry = { socialViewModel.loadPublicProfile(routeHandle) },
                onToggleFollow = socialViewModel::toggleFollowActiveProfile,
                onShareQr = { targetProfile -> qrSheetProfile = targetProfile },
                onBlockUser = {
                    socialViewModel.blockActiveProfile(
                        onBlocked = { popRouteSafely(ROUTE_PUBLIC_PROFILE_PATTERN) }
                    )
                },
                onUnblockUser = socialViewModel::unblockActiveProfile,
                onReportUser = { reason ->
                    socialViewModel.reportProfile(
                        handle = activeProfile?.normalizedHandle ?: routeHandle,
                        reason = reason
                    )
                },
                onCloneRepo = { repo ->
                    projectsViewModel.clonePublicRepoBySlug(
                        repoSlug = repo.fullName,
                        defaultBranch = repo.defaultBranch
                    )
                },
                onFollowersClick = { handle ->
                    socialViewModel.loadFollowList(handle, isFollowers = true)
                },
                onFollowingClick = { handle ->
                    socialViewModel.loadFollowList(handle, isFollowers = false)
                },
                isStoriesHiddenFromUser = activeProfile != null &&
                    socialUiState.isStoriesHiddenFrom(activeProfile.githubId),
                isStoryHideBusy = activeProfile != null &&
                    activeProfile.githubId in socialUiState.privacySettings.busyHiddenUserIds,
                onToggleHideStories = {
                    activeProfile?.let(socialViewModel::toggleHideStoriesFromProfile)
                },
                onConnectGitHub = {
                    val activity = context.findActivity()
                    if (activity != null) {
                        projectsViewModel.signInWithGitHub(activity)
                    } else {
                        projectsViewModel.reportAuthError("Unable to launch GitHub sign-in from this window.")
                    }
                }
            )
        }

        composable(route = ROUTE_TOOLS_CORE_MEMORY) {
            CoreMemoryScreen(
                memoryProfile = toolsUiState.userMemory,
                onNavigateBack = { popRouteSafely(ROUTE_TOOLS_CORE_MEMORY) },
                onToggleEnabled = toolsViewModel::setUserMemoryEnabled,
                onSavePreferredName = toolsViewModel::saveUserPreferredName,
                onDeleteMemory = toolsViewModel::deleteUserMemoryItem,
                onClearAll = toolsViewModel::clearAllUserMemory
            )
        }

        composable(route = ROUTE_TOOLS_KEYBOARD_ACCESSORY) {
            KeyboardAccessorySettingsScreen(
                settings = toolsUiState.settings,
                onNavigateBack = { popRouteSafely(ROUTE_TOOLS_KEYBOARD_ACCESSORY) },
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

    // Shared global Repo Picker overlay so repository linking works across Code, GitHub tab & standalone routes
    if (toolsUiState.github.isRepoPickerVisible) {
        RepoLinkPickerSheet(
            repos = toolsUiState.github.userRepos,
            currentSlug = toolsUiState.github.repoSlug,
            isLoading = toolsUiState.github.isLoading,
            onSelectRepo = toolsViewModel::linkWorkspaceToRepo,
            onDismiss = toolsViewModel::dismissRepoPicker
        )
    }

    // Social overlays (never shown while inside ROUTE_WORKSPACE, except explicit Share-to-Story modal)
    val activeNavRoute = navController.currentBackStackEntryAsState().value?.destination?.route
    val isInWorkspace = activeNavRoute == ROUTE_WORKSPACE

    if (isCreateStorySheetVisible) {
        val linkedRepoSlugs = remember(
            projectsUiState.account.profilePinnedRepos,
            projectsUiState.account.authorizedRepos
        ) {
            (projectsUiState.account.profilePinnedRepos.filterNot { it.startsWith("gist:") } +
                projectsUiState.account.authorizedRepos.map { it.slug }).distinct()
        }
        val prefill = storyComposerPrefill
        CreateStorySheet(
            localSnippets = socialUiState.localSnippets,
            availableRepoSlugs = linkedRepoSlugs,
            isSubmitting = socialUiState.isCreatingStory,
            serverError = socialUiState.storyCreateError,
            onClearError = socialViewModel::clearStoryCreateError,
            onSubmitStory = { code, language, caption, repoSlug, allowClone, audience ->
                socialViewModel.createStory(
                    code = code,
                    language = language,
                    caption = caption,
                    repoSlug = repoSlug,
                    allowClone = allowClone,
                    audience = audience,
                    onCreated = {
                        isCreateStorySheetVisible = false
                        storyComposerPrefill = null
                    }
                )
            },
            onSubmitPhotoStory = { imageFile, caption, repoSlug, allowClone, audience ->
                socialViewModel.createPhotoStory(
                    imageFile = imageFile,
                    caption = caption,
                    repoSlug = repoSlug,
                    allowClone = allowClone,
                    audience = audience,
                    onCreated = {
                        isCreateStorySheetVisible = false
                        storyComposerPrefill = null
                    }
                )
            },
            onDismiss = {
                isCreateStorySheetVisible = false
                storyComposerPrefill = null
            },
            initialCode = prefill?.code,
            initialLanguage = prefill?.language,
            initialRepoSlug = prefill?.repoSlug,
            initialMode = prefill?.mode
        )
    }

    if (!isInWorkspace) {
        val currentQrProfile = qrSheetProfile
        if (currentQrProfile != null) {
            val isOwnQr = currentQrProfile.handle.equals(
                projectsUiState.account.resolvedHandle.removePrefix("@"),
                ignoreCase = true
            )
            val isQrConnected = if (isOwnQr) {
                projectsUiState.account.isGitHubConnected
            } else {
                currentQrProfile.githubLogin.isNotBlank()
            }
            ProfileQrSheet(
                handle = currentQrProfile.normalizedHandle,
                displayName = currentQrProfile.displayName,
                verifiedGitHubLogin = currentQrProfile.githubLogin.takeIf { it.isNotBlank() },
                isFounder = currentQrProfile.isFounder,
                avatarUrl = currentQrProfile.avatarUrl.takeIf { it.isNotBlank() },
                localAvatarPath = if (isOwnQr) projectsUiState.account.resolvedCustomAvatarPath else null,
                isGitHubConnected = isQrConnected,
                onConnectGitHub = if (isOwnQr && !projectsUiState.account.isGitHubConnected) {
                    {
                        val activity = context.findActivity()
                        if (activity != null) {
                            projectsViewModel.signInWithGitHub(activity)
                        } else {
                            projectsViewModel.reportAuthError("Unable to launch GitHub sign-in from this window.")
                        }
                    }
                } else {
                    null
                },
                onOpenScanner = {
                    qrSheetProfile = null
                    isQrScannerVisible = true
                },
                onShowMessage = onShowSnackbar,
                onDismiss = { qrSheetProfile = null }
            )
        }

        if (isFindDeveloperSheetVisible) {
            FindDeveloperSheet(
                query = socialUiState.findQuery,
                results = socialUiState.findResults,
                following = socialUiState.following,
                isSearching = socialUiState.isSearchingUsers,
                errorMessage = socialUiState.findError,
                onQueryChanged = socialViewModel::onFindQueryChanged,
                onSelectHandle = { handle ->
                    isFindDeveloperSheetVisible = false
                    openPublicProfile(handle)
                },
                onScanQrClick = {
                    isFindDeveloperSheetVisible = false
                    isQrScannerVisible = true
                },
                onDismiss = { isFindDeveloperSheetVisible = false }
            )
        }

        if (socialUiState.followListState.isVisible) {
            FollowListSheet(
                state = socialUiState.followListState,
                onSelectUser = { user ->
                    socialViewModel.dismissFollowList()
                    openPublicProfile(user.normalizedHandle)
                },
                onRetry = socialViewModel::retryFollowList,
                onDismiss = socialViewModel::dismissFollowList
            )
        }

        if (socialUiState.activityFeed.isVisible) {
            ActivityFeedSheet(
                state = socialUiState.activityFeed,
                onSelectActor = { handle ->
                    socialViewModel.dismissActivityFeed()
                    openPublicProfile(handle)
                },
                onFollowBack = socialViewModel::followBackFromActivity,
                onRetry = socialViewModel::retryActivityFeed,
                onDismiss = socialViewModel::dismissActivityFeed
            )
        }

        val viewerIndex = activeStoryRingIndex
        if (viewerIndex != null && ownStoryRings.isNotEmpty()) {
            StoryViewerScreen(
                rings = ownStoryRings,
                initialRingIndex = viewerIndex,
                ownGithubLogin = projectsUiState.account.effectiveGitHubUsername,
                isFounderAccount = projectsUiState.account.isFounderAccount,
                okHttpClient = storyMediaHttpClient,
                onMarkStoryViewed = socialViewModel::markStoryViewed,
                onOpenAuthorProfile = { handle ->
                    socialViewModel.dismissStoryViewers()
                    activeStoryRingIndex = null
                    openPublicProfile(handle)
                },
                onCloneLinkedRepo = { slug ->
                    socialViewModel.dismissStoryViewers()
                    activeStoryRingIndex = null
                    projectsViewModel.clonePublicRepoBySlug(slug)
                },
                onTryCodeSnippet = { code, language ->
                    socialViewModel.dismissStoryViewers()
                    activeStoryRingIndex = null
                    projectsViewModel.openOrCreateScratchpadForStory(
                        code = code,
                        language = language,
                        onWorkspaceReady = { projectId, relativePath ->
                            weaveViewModel.openFreshWorkspaceFile(projectId, relativePath)
                            onOpenWorkspace(projectId, WorkspaceTab.CODE)
                        }
                    )
                },
                onDeleteStory = { storyId, isFounderAdminDelete ->
                    socialViewModel.deleteStory(
                        storyId = storyId,
                        isFounderAdminDelete = isFounderAdminDelete,
                        onDeleted = {
                            socialViewModel.dismissStoryViewers()
                            activeStoryRingIndex = null
                        }
                    )
                },
                onReportStory = socialViewModel::reportStory,
                onClose = {
                    socialViewModel.dismissStoryViewers()
                    activeStoryRingIndex = null
                },
                isGitHubConnected = projectsUiState.account.isGitHubConnected,
                busyStarStoryIds = socialUiState.busyStarStoryIds,
                storyViewersState = socialUiState.storyViewers,
                hasSeenStarHint = toolsUiState.settings.hasSeenStarHint,
                onOpenStoryViewers = socialViewModel::openStoryViewers,
                onRetryStoryViewers = socialViewModel::retryStoryViewers,
                onDismissStoryViewers = socialViewModel::dismissStoryViewers,
                onToggleStarStory = { story, onStarredSuccess ->
                    socialViewModel.toggleStarStory(
                        story = story,
                        onStarredSuccess = onStarredSuccess
                    )
                },
                onStarHintShown = { toolsViewModel.setHasSeenStarHint(true) }
            )
        }

        if (isQrScannerVisible) {
            QrScannerOverlay(
                onHandleScanned = { handle ->
                    isQrScannerVisible = false
                    openPublicProfile(handle)
                },
                onDismiss = { isQrScannerVisible = false }
            )
        }
    }
}

@Composable
private fun GitHubBuildsContent(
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
        onEnableDeveloperMode = { toolsViewModel.setDeveloperModeEnabled(true) }
    )
}

/**
 * Icon-only slidable floating bottom pill dock ("island") shown inside `ROUTE_WORKSPACE`:
 * - Spans cleanly across compact screens (`padding(horizontal = 24.dp)`, `widthIn(max = 360.dp)`).
 * - Renders the 3 workspace tab icons (`Code · Core · GitHub`) with elastic spring-physics red pill
 *   (`travelStretch`, `swipeMidStretch`, `tapPulse`, `dragFactor`), drag-to-scrub tab switching, and haptics.
 * - Slides down (`translationY`) and fades out (`alpha`) in immersive hidden mode on Code & Core,
 *   showing the `32.dp × 4.dp` reveal grabber when `isImmersiveHidden && !isImeVisible`.
 */
@Composable
private fun CodeveanBottomNavigationBar(
    activeTab: WorkspaceTab,
    pageProgress: Float,
    isVisible: Boolean,
    isImmersiveHidden: Boolean = false,
    isImeVisible: Boolean = false,
    onTabSelected: (WorkspaceTab) -> Unit,
    onRevealDock: () -> Unit = {},
    onCoreTabBoundsChanged: (Rect) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val tabs = WorkspaceTab.entries
    val activeIndex = tabs.indexOf(activeTab).coerceAtLeast(0)

    val hiddenOffsetPx = with(density) { 96.dp.toPx() }
    val translationY by animateFloatAsState(
        targetValue = if (isVisible) 0f else hiddenOffsetPx,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "floating_dock_translation_y"
    )
    val dockAlpha by animateFloatAsState(
        targetValue = if (isVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "floating_dock_alpha"
    )

    var trackWidthPx by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var dragCenterX by remember { mutableFloatStateOf(0f) }
    var dragHoveredIndex by remember { mutableIntStateOf(activeIndex) }
    var totalDragX by remember { mutableFloatStateOf(0f) }
    val flickThresholdPx = with(density) { 24.dp.toPx() }
    var tapPulseCounter by remember { mutableIntStateOf(0) }
    val tapPulseAnim = remember { Animatable(0f) }

    LaunchedEffect(tapPulseCounter) {
        if (tapPulseCounter > 0) {
            tapPulseAnim.snapTo(1f)
            tapPulseAnim.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = 0.50f,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }
    }

    val latestIsVisible = rememberUpdatedState(isVisible)
    val latestActiveTab = rememberUpdatedState(activeTab)
    val latestOnTabSelected = rememberUpdatedState(onTabSelected)

    val slotWidthPx = if (trackWidthPx > 0f) trackWidthPx / tabs.size else 0f
    val targetIndicatorCenterX = when {
        trackWidthPx <= 0f -> 0f
        isDragging -> dragCenterX.coerceIn(slotWidthPx * 0.5f, trackWidthPx - slotWidthPx * 0.5f)
        else -> slotWidthPx * (pageProgress.coerceIn(0f, tabs.lastIndex.toFloat()) + 0.5f)
    }

    val animatedIndicatorCenterX by animateFloatAsState(
        targetValue = targetIndicatorCenterX,
        animationSpec = spring(
            dampingRatio = if (isDragging) Spring.DampingRatioNoBouncy else 0.80f,
            stiffness = if (isDragging) Spring.StiffnessHigh else Spring.StiffnessMedium
        ),
        label = "floating_dock_indicator_x"
    )
    val dragFactor by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "floating_dock_drag_factor"
    )

    val pageFrac = pageProgress - floor(pageProgress)
    val swipeMidStretch = if (isDragging) 0f else sin(pageFrac * PI.toFloat()).coerceIn(0f, 1f)
    val travelStretch = if (slotWidthPx > 0f) {
        (abs(targetIndicatorCenterX - animatedIndicatorCenterX) / slotWidthPx).coerceIn(0f, 1.4f)
    } else {
        0f
    }
    val tapPulse = tapPulseAnim.value

    val basePillWidthPx = if (slotWidthPx > 0f) {
        (slotWidthPx * 0.72f).coerceIn(
            with(density) { 58.dp.toPx() },
            with(density) { 82.dp.toPx() }
        )
    } else {
        with(density) { 68.dp.toPx() }
    }
    val basePillHeightPx = with(density) { 40.dp.toPx() }

    val pillWidthPx = basePillWidthPx * (
        1f + travelStretch * 0.28f + swipeMidStretch * 0.22f + tapPulse * 0.16f + dragFactor * 0.10f
    )
    val pillHeightPx = basePillHeightPx * (
        1f - travelStretch * 0.08f - swipeMidStretch * 0.07f - tapPulse * 0.08f - dragFactor * 0.03f
    )
    val pillWidthDp = with(density) { pillWidthPx.toDp() }
    val pillHeightDp = with(density) { pillHeightPx.toDp() }
    val dockContainerShape = colors.dockShape
    val pillShape = colors.dockPillShape

    val highlightedIndex = if (isDragging) {
        dragHoveredIndex
    } else {
        pageProgress.roundToInt().coerceIn(0, tabs.lastIndex)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        if (isImmersiveHidden && !isImeVisible) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .height(28.dp)
                    .align(Alignment.BottomCenter)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onRevealDock
                    )
                    .testTag("floating_dock_reveal_grabber"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 32.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(colors.textMuted.copy(alpha = 0.45f))
                )
            }
        }

        if (isVisible || dockAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        this.translationY = translationY
                        this.alpha = dockAlpha
                    }
                    .shadow(
                        elevation = if (colors.isLightSurface) 10.dp else 20.dp,
                        shape = dockContainerShape,
                        clip = false,
                        ambientColor = colors.ink.copy(alpha = if (colors.isLightSurface) 0.10f else 0.14f),
                        spotColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.18f else 0.78f)
                    )
                    .clip(dockContainerShape)
                    .background(colors.surfaceElevated.copy(alpha = if (colors.isLightSurface) 0.96f else 0.88f))
                    .border(1.dp, colors.hairlineStrong, dockContainerShape)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .onSizeChanged { trackWidthPx = it.width.toFloat() }
                        .pointerInput(isVisible) {
                            if (!isVisible) return@pointerInput
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    if (!latestIsVisible.value || trackWidthPx <= 0f) return@detectHorizontalDragGestures
                                    val n = tabs.size
                                    val slotW = trackWidthPx / n
                                    val clampedX = offset.x.coerceIn(slotW * 0.5f, trackWidthPx - slotW * 0.5f)
                                    val idx = (offset.x / slotW).toInt().coerceIn(0, n - 1)
                                    totalDragX = 0f
                                    isDragging = true
                                    dragCenterX = clampedX
                                    dragHoveredIndex = idx
                                    haptics.navTick()
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    if (!isDragging || trackWidthPx <= 0f) return@detectHorizontalDragGestures
                                    change.consume()
                                    totalDragX += dragAmount
                                    val n = tabs.size
                                    val slotW = trackWidthPx / n
                                    val nextX = (dragCenterX + dragAmount).coerceIn(slotW * 0.5f, trackWidthPx - slotW * 0.5f)
                                    dragCenterX = nextX
                                    val idx = (nextX / slotW).toInt().coerceIn(0, n - 1)
                                    if (idx != dragHoveredIndex) {
                                        dragHoveredIndex = idx
                                        haptics.navTick()
                                    }
                                },
                                onDragEnd = {
                                    if (!isDragging) return@detectHorizontalDragGestures
                                    val currentActiveIndex = tabs.indexOf(latestActiveTab.value).coerceAtLeast(0)
                                    val hoveredIdx = dragHoveredIndex.coerceIn(0, tabs.lastIndex)
                                    val draggedDelta = totalDragX
                                    isDragging = false
                                    totalDragX = 0f
                                    tapPulseCounter++
                                    if (hoveredIdx != currentActiveIndex) {
                                        val targetTab = tabs[hoveredIdx]
                                        latestOnTabSelected.value(targetTab)
                                    } else if (abs(draggedDelta) >= flickThresholdPx) {
                                        val step = if (draggedDelta > 0f) 1 else -1
                                        val targetIdx = (currentActiveIndex + step).coerceIn(0, tabs.lastIndex)
                                        if (targetIdx != currentActiveIndex) {
                                            val targetTab = tabs[targetIdx]
                                            haptics.navTick()
                                            latestOnTabSelected.value(targetTab)
                                        }
                                    }
                                },
                                onDragCancel = {
                                    isDragging = false
                                    totalDragX = 0f
                                }
                            )
                        },
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (trackWidthPx > 0f) {
                        Box(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        x = (animatedIndicatorCenterX - pillWidthPx / 2f).roundToInt(),
                                        y = 0
                                    )
                                }
                                .size(width = pillWidthDp, height = pillHeightDp)
                                .clip(pillShape)
                                .background(colors.accentSoft)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        tabs.forEachIndexed { index, tab ->
                            val selected = index == highlightedIndex
                            val iconTint = if (selected) colors.accent else colors.textMuted
                            val iconScale = if (selected) 1.04f + tapPulse * 0.12f else 1f
                            val interactionSource = remember { MutableInteractionSource() }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .then(
                                        if (tab == WorkspaceTab.CORE) {
                                            Modifier.onGloballyPositioned { coords ->
                                                onCoreTabBoundsChanged(coords.boundsInRoot())
                                            }
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clip(pillShape)
                                    .clickable(
                                        enabled = isVisible && !isDragging,
                                        interactionSource = interactionSource,
                                        indication = ripple(bounded = true, color = colors.textPrimary),
                                        role = Role.Tab,
                                        onClick = {
                                            if (tab != activeTab) haptics.navTick()
                                            tapPulseCounter++
                                            onTabSelected(tab)
                                        }
                                    )
                                    .testTag(tab.testTag),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = if (trackWidthPx <= 0f && selected) {
                                        Modifier
                                            .size(width = pillWidthDp, height = pillHeightDp)
                                            .clip(pillShape)
                                            .background(colors.accentSoft)
                                    } else {
                                        Modifier.size(width = pillWidthDp, height = pillHeightDp)
                                    },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (tab == WorkspaceTab.CORE) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_core_hex),
                                            contentDescription = stringResource(tab.labelRes),
                                            tint = iconTint,
                                            modifier = Modifier
                                                .size(22.dp)
                                                .graphicsLayer {
                                                    scaleX = iconScale
                                                    scaleY = iconScale
                                                }
                                        )
                                    } else {
                                        Icon(
                                            imageVector = tab.icon(),
                                            contentDescription = stringResource(tab.labelRes),
                                            tint = iconTint,
                                            modifier = Modifier
                                                .size(22.dp)
                                                .graphicsLayer {
                                                    scaleX = iconScale
                                                    scaleY = iconScale
                                                }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Adaptive vertical navigation rail for expanded tablet/foldable screens inside `ROUTE_WORKSPACE`:
 * Top `< Projects` back button above the 3 vertical tabs (`Code`, `Core`, `GitHub`).
 */
@Composable
private fun CodeveanNavigationRail(
    activeTab: WorkspaceTab,
    onBackToProjects: () -> Unit,
    onTabSelected: (WorkspaceTab) -> Unit,
    onCoreTabBoundsChanged: (Rect) -> Unit = {}
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(72.dp)
            .background(colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(colors.dockPillShape)
                .background(colors.surface)
                .border(1.dp, colors.hairline, colors.dockPillShape)
                .clickable(
                    role = Role.Button,
                    onClick = {
                        haptics.navTick()
                        onBackToProjects()
                    }
                )
                .testTag("rail_back_to_projects_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.workspace_back_to_projects_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(22.dp)
            )
        }

        Box(
            modifier = Modifier
                .width(28.dp)
                .height(1.dp)
                .background(colors.hairline)
        )

        WorkspaceTab.entries.forEach { tab ->
            val selected = tab == activeTab
            val iconTint = if (selected) colors.accent else colors.textMuted
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .then(
                        if (tab == WorkspaceTab.CORE) {
                            Modifier.onGloballyPositioned { coords ->
                                onCoreTabBoundsChanged(coords.boundsInRoot())
                            }
                        } else {
                            Modifier
                        }
                    )
                    .clip(colors.dockPillShape)
                    .clickable(
                        role = Role.Tab,
                        onClick = {
                            if (!selected) haptics.navTick()
                            onTabSelected(tab)
                        }
                    )
                    .testTag(tab.testTag),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = if (selected) {
                        Modifier
                            .size(44.dp)
                            .clip(colors.dockPillShape)
                            .background(colors.accentSoft)
                    } else {
                        Modifier.size(44.dp)
                    },
                    contentAlignment = Alignment.Center
                ) {
                    if (tab == WorkspaceTab.CORE) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_core_hex),
                            contentDescription = stringResource(tab.labelRes),
                            tint = iconTint,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        Icon(
                            imageVector = tab.icon(),
                            contentDescription = stringResource(tab.labelRes),
                            tint = iconTint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeveanSnackbarHost(
    hostState: SnackbarHostState,
    bottomPadding: Dp = 0.dp
) {
    val colors = LocalCodeveanColors.current
    SnackbarHost(
        hostState = hostState,
        modifier = Modifier
            .imePadding()
            .padding(bottom = bottomPadding)
    ) { data ->
        Snackbar(
            snackbarData = data,
            containerColor = colors.surfaceElevated,
            contentColor = colors.textPrimary,
            shape = colors.innerCardShape
        )
    }
}

private fun launchChromeCustomTabOrFallback(context: Context, url: String) {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
    if (!uri.scheme.equals("https", ignoreCase = true)) return
    val launchedCustomTab = runCatching {
        val customTabsIntent = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
        if (context !is android.app.Activity) {
            customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        customTabsIntent.launchUrl(context, uri)
        true
    }.getOrDefault(false)
    if (!launchedCustomTab) {
        runCatching {
            val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(fallbackIntent)
        }
    }
}
