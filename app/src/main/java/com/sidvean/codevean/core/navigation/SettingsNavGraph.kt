package com.sidvean.codevean.core.navigation

import android.content.Context
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.auth.findActivity
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.feature.core.CoreViewModel
import com.sidvean.codevean.feature.projects.ProjectsLoadState
import com.sidvean.codevean.feature.projects.ProjectsUiState
import com.sidvean.codevean.feature.projects.ProjectsViewModel
import com.sidvean.codevean.feature.social.SocialUiState
import com.sidvean.codevean.feature.social.SocialViewModel
import com.sidvean.codevean.feature.tools.AiBrainKeysScreen
import com.sidvean.codevean.feature.tools.AppSettingsScreen
import com.sidvean.codevean.feature.tools.CoreMemoryScreen
import com.sidvean.codevean.feature.tools.IssuesMilestonesScreen
import com.sidvean.codevean.feature.tools.KeyboardAccessorySettingsScreen
import com.sidvean.codevean.feature.tools.ToolsUiState
import com.sidvean.codevean.feature.tools.ToolsViewModel
import com.sidvean.codevean.feature.weave.WeaveViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal fun NavGraphBuilder.settingsNavGraph(
    context: Context,
    coroutineScope: CoroutineScope,
    navController: NavHostController,
    projectsViewModel: ProjectsViewModel,
    weaveViewModel: WeaveViewModel,
    coreViewModel: CoreViewModel,
    toolsViewModel: ToolsViewModel,
    socialViewModel: SocialViewModel,
    projectsUiState: ProjectsUiState,
    toolsUiState: ToolsUiState,
    socialUiState: SocialUiState,
    updateUiState: UpdateUiState,
    appUpdateManager: AppUpdateManager,
    onNavigateToTab: (WorkspaceTab) -> Unit,
    onShowSnackbar: (String) -> Unit,
    onResetOnboarding: () -> Unit,
    onRequestForceOpenUpdatePopup: () -> Unit,
    onLaunchCopilotAuth: () -> Unit,
    popRouteSafely: (String) -> Unit
) {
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
