package com.sidvean.codevean.core.navigation

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.sidvean.codevean.core.data.auth.findActivity
import com.sidvean.codevean.core.data.social.StoryAuthorRing
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.feature.profile.ProfileScreen
import com.sidvean.codevean.feature.projects.ProjectsLoadState
import com.sidvean.codevean.feature.projects.ProjectsUiState
import com.sidvean.codevean.feature.projects.ProjectsViewModel
import com.sidvean.codevean.feature.social.ActivityFeedSheet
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
import com.sidvean.codevean.feature.tools.ToolsUiState
import com.sidvean.codevean.feature.tools.ToolsViewModel
import com.sidvean.codevean.feature.weave.WeaveViewModel
import okhttp3.OkHttpClient

internal fun NavGraphBuilder.socialNavGraph(
    context: Context,
    navController: NavHostController,
    projectsViewModel: ProjectsViewModel,
    toolsViewModel: ToolsViewModel,
    socialViewModel: SocialViewModel,
    projectsUiState: ProjectsUiState,
    socialUiState: SocialUiState,
    popRouteSafely: (String) -> Unit,
    syncOwnProfileToSocial: (
        handle: String,
        displayName: String,
        bio: String,
        languages: Set<String>,
        pinnedRepos: Set<String>,
        onResult: (ProfileSyncOutcome) -> Unit
    ) -> Unit,
    onOpenQrSheetProfile: (SocialProfile) -> Unit
) {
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
                                is ProfileSyncOutcome.Rejected -> Unit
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
                onOpenQrSheetProfile(
                    SocialProfile(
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
            onShareQr = onOpenQrSheetProfile,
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
}

@Composable
internal fun SocialOverlaysHost(
    context: Context,
    isInWorkspace: Boolean,
    projectsViewModel: ProjectsViewModel,
    weaveViewModel: WeaveViewModel,
    toolsViewModel: ToolsViewModel,
    socialViewModel: SocialViewModel,
    projectsUiState: ProjectsUiState,
    toolsUiState: ToolsUiState,
    socialUiState: SocialUiState,
    ownStoryRings: List<StoryAuthorRing>,
    storyMediaHttpClient: OkHttpClient,
    qrSheetProfile: SocialProfile?,
    onQrSheetProfileChanged: (SocialProfile?) -> Unit,
    isQrScannerVisible: Boolean,
    onQrScannerVisibleChanged: (Boolean) -> Unit,
    isFindDeveloperSheetVisible: Boolean,
    onFindDeveloperSheetVisibleChanged: (Boolean) -> Unit,
    isCreateStorySheetVisible: Boolean,
    onCreateStorySheetVisibleChanged: (Boolean) -> Unit,
    storyComposerPrefill: StoryComposerPrefill?,
    onStoryComposerPrefillChanged: (StoryComposerPrefill?) -> Unit,
    activeStoryRingIndex: Int?,
    onActiveStoryRingIndexChanged: (Int?) -> Unit,
    openPublicProfile: (String) -> Unit,
    onOpenWorkspace: (projectId: String, initialTab: WorkspaceTab) -> Unit,
    onShowSnackbar: (String) -> Unit
) {
    if (isCreateStorySheetVisible) {
        val linkedRepoSlugs = remember(
            projectsUiState.account.profilePinnedRepos,
            projectsUiState.account.authorizedRepos
        ) {
            (projectsUiState.account.profilePinnedRepos.filterNot { it.startsWith("gist:") } +
                projectsUiState.account.authorizedRepos.map { it.slug }).distinct()
        }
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
                        onCreateStorySheetVisibleChanged(false)
                        onStoryComposerPrefillChanged(null)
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
                        onCreateStorySheetVisibleChanged(false)
                        onStoryComposerPrefillChanged(null)
                    }
                )
            },
            onDismiss = {
                onCreateStorySheetVisibleChanged(false)
                onStoryComposerPrefillChanged(null)
            },
            initialCode = storyComposerPrefill?.code,
            initialLanguage = storyComposerPrefill?.language,
            initialRepoSlug = storyComposerPrefill?.repoSlug,
            initialMode = storyComposerPrefill?.mode
        )
    }

    if (!isInWorkspace) {
        if (qrSheetProfile != null) {
            val isOwnQr = qrSheetProfile.handle.equals(
                projectsUiState.account.resolvedHandle.removePrefix("@"),
                ignoreCase = true
            )
            val isQrConnected = if (isOwnQr) {
                projectsUiState.account.isGitHubConnected
            } else {
                qrSheetProfile.githubLogin.isNotBlank()
            }
            ProfileQrSheet(
                handle = qrSheetProfile.normalizedHandle,
                displayName = qrSheetProfile.displayName,
                verifiedGitHubLogin = qrSheetProfile.githubLogin.takeIf { it.isNotBlank() },
                isFounder = qrSheetProfile.isFounder,
                avatarUrl = qrSheetProfile.avatarUrl.takeIf { it.isNotBlank() },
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
                    onQrSheetProfileChanged(null)
                    onQrScannerVisibleChanged(true)
                },
                onShowMessage = onShowSnackbar,
                onDismiss = { onQrSheetProfileChanged(null) }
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
                    onFindDeveloperSheetVisibleChanged(false)
                    openPublicProfile(handle)
                },
                onScanQrClick = {
                    onFindDeveloperSheetVisibleChanged(false)
                    onQrScannerVisibleChanged(true)
                },
                onDismiss = { onFindDeveloperSheetVisibleChanged(false) }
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
                    onActiveStoryRingIndexChanged(null)
                    openPublicProfile(handle)
                },
                onCloneLinkedRepo = { slug ->
                    socialViewModel.dismissStoryViewers()
                    onActiveStoryRingIndexChanged(null)
                    projectsViewModel.clonePublicRepoBySlug(slug)
                },
                onTryCodeSnippet = { code, language ->
                    socialViewModel.dismissStoryViewers()
                    onActiveStoryRingIndexChanged(null)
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
                            onActiveStoryRingIndexChanged(null)
                        }
                    )
                },
                onReportStory = socialViewModel::reportStory,
                onClose = {
                    socialViewModel.dismissStoryViewers()
                    onActiveStoryRingIndexChanged(null)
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
                    onQrScannerVisibleChanged(false)
                    openPublicProfile(handle)
                },
                onDismiss = { onQrScannerVisibleChanged(false) }
            )
        }
    }
}
