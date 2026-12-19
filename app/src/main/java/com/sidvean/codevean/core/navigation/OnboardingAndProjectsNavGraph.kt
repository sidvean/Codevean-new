package com.sidvean.codevean.core.navigation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.ui.geometry.Rect
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.auth.findActivity
import com.sidvean.codevean.core.data.social.SocialAnnouncement
import com.sidvean.codevean.core.data.social.StoryAuthorRing
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.openInSystemFiles
import com.sidvean.codevean.feature.onboarding.OnboardingScreen
import com.sidvean.codevean.feature.onboarding.OnboardingStarter
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.ProjectsLoadState
import com.sidvean.codevean.feature.projects.ProjectsScreen
import com.sidvean.codevean.feature.projects.ProjectsUiState
import com.sidvean.codevean.feature.projects.ProjectsViewModel
import com.sidvean.codevean.feature.social.ProfileSyncOutcome
import com.sidvean.codevean.feature.social.SocialUiState
import com.sidvean.codevean.feature.social.SocialViewModel
import com.sidvean.codevean.feature.tools.ToolsUiState
import com.sidvean.codevean.feature.tools.ToolsViewModel
import java.io.File

internal fun NavGraphBuilder.onboardingAndProjectsNavGraph(
    context: Context,
    navController: NavHostController,
    projectsViewModel: ProjectsViewModel,
    toolsViewModel: ToolsViewModel,
    socialViewModel: SocialViewModel,
    projectsUiState: ProjectsUiState,
    toolsUiState: ToolsUiState,
    socialUiState: SocialUiState,
    ownStoryRings: List<StoryAuthorRing>,
    visibleAnnouncement: SocialAnnouncement?,
    onDismissAnnouncement: (String) -> Unit,
    importZipLauncher: ActivityResultLauncher<Array<String>>,
    popRouteSafely: (String) -> Unit,
    onOpenWorkspace: (projectId: String, initialTab: WorkspaceTab) -> Unit,
    onShowSnackbar: (String) -> Unit,
    onMarkOnboardingCompleted: () -> Unit,
    syncOwnProfileToSocial: (
        handle: String,
        displayName: String,
        bio: String,
        languages: Set<String>,
        pinnedRepos: Set<String>,
        onResult: (ProfileSyncOutcome) -> Unit
    ) -> Unit,
    onOpenCreateStoryModal: () -> Unit,
    onOpenStoryRing: (Int) -> Unit,
    onOpenFindDeveloperModal: () -> Unit,
    onSocialStoryStripBoundsChanged: (Rect?) -> Unit,
    onSocialProfileButtonBoundsChanged: (Rect) -> Unit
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
                onOpenCreateStoryModal()
            },
            onOpenStoryRing = { ring ->
                val idx = ownStoryRings.indexOfFirst {
                    it.authorHandle.equals(ring.authorHandle, ignoreCase = true)
                }
                if (idx >= 0) {
                    onOpenStoryRing(idx)
                }
            },
            onOpenFindOrScan = {
                socialViewModel.clearFindSearch()
                onOpenFindDeveloperModal()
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
                val safeUrl = SocialAnnouncement.sanitizeSafeHttpsUrl(rawUrl)
                if (safeUrl != null) {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
                    try {
                        context.startActivity(intent)
                    } catch (_: ActivityNotFoundException) {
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
}
