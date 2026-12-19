package com.sidvean.codevean.feature.social

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.social.ActivityEventItem
import com.sidvean.codevean.core.data.social.STORY_AUDIENCE_FOLLOWERS
import com.sidvean.codevean.core.data.social.SecretGuardResult
import com.sidvean.codevean.core.data.social.SocialAnnouncement
import com.sidvean.codevean.core.data.social.SocialApiException
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.core.data.social.SocialRepository
import com.sidvean.codevean.core.data.social.SocialStory
import com.sidvean.codevean.core.data.social.SocialUserSummary
import com.sidvean.codevean.core.data.social.StoryAuthorRing
import com.sidvean.codevean.core.data.social.StoryCaptionGuard
import com.sidvean.codevean.core.data.social.StorySecretGuard
import com.sidvean.codevean.core.data.social.StoryViewerItem
import com.sidvean.codevean.core.data.social.UpdateMyProfileRequest
import com.sidvean.codevean.core.data.social.normalizeStoryAudience
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.projects.WorkspaceProject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class LocalSnippetCandidate(
    val workspaceName: String,
    val relativePath: String,
    val language: String,
    val content: String
)

sealed interface ProfileSyncOutcome {
    data object Synced : ProfileSyncOutcome
    data object OfflineOrTransient : ProfileSyncOutcome
    data class Rejected(val statusCode: Int, val message: String) : ProfileSyncOutcome
}

data class PublicProfileUiState(
    val requestedHandle: String = "",
    val isLoading: Boolean = false,
    val profile: SocialProfile? = null,
    val isFromCache: Boolean = false,
    val errorMessage: String? = null,
    val repos: List<GitHubRepoDto> = emptyList(),
    val isLoadingRepos: Boolean = false,
    val isFollowBusy: Boolean = false,
    val isBlocked: Boolean = false
)

data class FollowListUiState(
    val isVisible: Boolean = false,
    val handle: String = "",
    val isFollowers: Boolean = true,
    val title: String = "Followers",
    val users: List<SocialProfile> = emptyList(),
    val isHidden: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

data class StoryViewersUiState(
    val isVisible: Boolean = false,
    val storyId: String = "",
    val viewers: List<StoryViewerItem> = emptyList(),
    val viewCount: Int = 0,
    val starCount: Int = 0,
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

data class PrivacySettingsUiState(
    val hideFollowLists: Boolean = false,
    val hiddenStoryUsers: List<SocialUserSummary> = emptyList(),
    val isLoading: Boolean = false,
    val isUpdatingToggle: Boolean = false,
    val busyHiddenUserIds: Set<Long> = emptySet(),
    val hasLoadedOnce: Boolean = false,
    val errorMessage: String? = null
)

data class ActivityFeedUiState(
    val isVisible: Boolean = false,
    val items: List<ActivityEventItem> = emptyList(),
    val unreadCount: Int = 0,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val busyFollowBackUserIds: Set<Long> = emptySet()
)

data class SocialUiState(
    val stories: List<SocialStory> = emptyList(),
    val following: List<SocialProfile> = emptyList(),
    val ownSocialProfile: SocialProfile? = null,
    val followListState: FollowListUiState = FollowListUiState(),
    val storyViewers: StoryViewersUiState = StoryViewersUiState(),
    val privacySettings: PrivacySettingsUiState = PrivacySettingsUiState(),
    val activityFeed: ActivityFeedUiState = ActivityFeedUiState(),
    val latestAnnouncement: SocialAnnouncement? = null,
    val publicProfile: PublicProfileUiState = PublicProfileUiState(),
    val findQuery: String = "",
    val findResults: List<SocialProfile> = emptyList(),
    val isSearchingUsers: Boolean = false,
    val findError: String? = null,
    val profileSyncError: String? = null,
    val isCreatingStory: Boolean = false,
    val storyCreateError: String? = null,
    val localSnippets: List<LocalSnippetCandidate> = emptyList(),
    val isLoadingLocalSnippets: Boolean = false,
    val busyStarStoryIds: Set<String> = emptySet(),
    val statusMessage: String? = null
) {
    fun buildStoryRings(ownHandle: String?, ownGithubLogin: String?): List<StoryAuthorRing> =
        SocialRepository.groupStoriesIntoRings(
            stories = stories,
            ownHandle = ownHandle,
            ownGithubLogin = ownGithubLogin
        )

    fun isStoriesHiddenFrom(githubId: Long): Boolean =
        githubId > 0L && privacySettings.hiddenStoryUsers.any { it.githubId == githubId }
}

class SocialViewModel(
    private val socialRepository: SocialRepository,
    private val gitHubApiClient: GitHubApiClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(SocialUiState())
    val uiState: StateFlow<SocialUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var profileLoadJob: Job? = null
    private var ownProfileLoadJob: Job? = null
    private var followListJob: Job? = null
    private var storyViewersJob: Job? = null
    private var privacyLoadJob: Job? = null
    private var activityFeedJob: Job? = null
    private var lastQuietRefreshMs: Long = 0L
    private var lastAnnouncementRefreshMs: Long = 0L
    private var hasPingedLoginEventForSession: Boolean = false

    init {
        viewModelScope.launch {
            socialRepository.observeActiveStories().collect { stories ->
                _uiState.update { it.copy(stories = stories) }
            }
        }
        viewModelScope.launch {
            socialRepository.followingFlow.collect { following ->
                _uiState.update { it.copy(following = following) }
            }
        }
    }

    /**
     * Quietly refreshes the public Founder announcement (no auth required) and, when GitHub is
     * connected, active 24h stories and following list into Room without blocking or showing noisy
     * error banners when offline or when the social server is unreachable.
     */
    fun refreshQuietly(isGitHubConnected: Boolean, force: Boolean = false) {
        val now = System.currentTimeMillis()
        val shouldRefreshAnnouncement = force || now - lastAnnouncementRefreshMs >= QUIET_REFRESH_THROTTLE_MS
        if (shouldRefreshAnnouncement) {
            lastAnnouncementRefreshMs = now
            viewModelScope.launch {
                suspendRunCatching { socialRepository.getLatestAnnouncement() }
                    .getOrNull()
                    ?.onSuccess { announcement ->
                        _uiState.update {
                            it.copy(
                                latestAnnouncement = announcement?.takeIf { item -> item.isDisplayable }
                            )
                        }
                    }
            }
        }
        if (!isGitHubConnected) {
            _uiState.update {
                it.copy(
                    activityFeed = ActivityFeedUiState(),
                    privacySettings = PrivacySettingsUiState()
                )
            }
            return
        }
        if (!force && now - lastQuietRefreshMs < QUIET_REFRESH_THROTTLE_MS) return
        lastQuietRefreshMs = now
        viewModelScope.launch {
            suspendRunCatching { socialRepository.refreshStoriesFeedSilently() }
            suspendRunCatching { socialRepository.refreshFollowingSilently() }
            suspendRunCatching { socialRepository.getActivityFeed(limit = 50) }
                .getOrNull()
                ?.onSuccess { feed ->
                    _uiState.update { state ->
                        state.copy(
                            activityFeed = state.activityFeed.copy(
                                items = feed.items,
                                unreadCount = feed.unreadCount
                            )
                        )
                    }
                }
            if (!_uiState.value.privacySettings.hasLoadedOnce) {
                suspendRunCatching { socialRepository.getPrivacySettings() }
                    .getOrNull()
                    ?.onSuccess { privacy ->
                        _uiState.update { state ->
                            state.copy(
                                privacySettings = state.privacySettings.copy(
                                    hideFollowLists = privacy.hideFollowLists,
                                    hiddenStoryUsers = privacy.hiddenStoryUsers,
                                    hasLoadedOnce = true,
                                    errorMessage = null
                                )
                            )
                        }
                    }
            }
        }
    }

    /**
     * Quietly refreshes only the latest Founder announcement (`GET /announcements/latest`).
     * Used after Founder publish/clear actions so the Main Page banner updates immediately.
     */
    fun refreshAnnouncementQuietly(force: Boolean = true) {
        val now = System.currentTimeMillis()
        if (!force && now - lastAnnouncementRefreshMs < QUIET_REFRESH_THROTTLE_MS) return
        lastAnnouncementRefreshMs = now
        viewModelScope.launch {
            suspendRunCatching { socialRepository.getLatestAnnouncement() }
                .getOrNull()
                ?.onSuccess { announcement ->
                    _uiState.update {
                        it.copy(
                            latestAnnouncement = announcement?.takeIf { item -> item.isDisplayable }
                        )
                    }
                }
        }
    }

    /**
     * Fires `POST /me/login-event` silently at most once per app session when GitHub is connected.
     * Fails silently on offline / 404 / 5xx so startup and sign-in are never blocked.
     */
    fun pingSessionLoginEventSilently(isGitHubConnected: Boolean) {
        if (!isGitHubConnected) {
            hasPingedLoginEventForSession = false
            return
        }
        if (hasPingedLoginEventForSession) return
        hasPingedLoginEventForSession = true
        viewModelScope.launch {
            suspendRunCatching { socialRepository.recordLoginEventSilently() }
        }
    }

    /**
     * Syncs the user's editable profile fields to `PUT /me/profile` when GitHub is connected.
     * Surfaces server 400/403/409/422 validation errors inline and notifies [onResult] so callers
     * can commit locally on success/offline or keep the previous valid handle on server rejection.
     */
    fun syncOwnProfile(
        isGitHubConnected: Boolean,
        handle: String,
        displayName: String,
        bio: String,
        languages: Set<String>,
        pinnedRepos: Set<String>,
        avatarUrl: String?,
        onResult: (ProfileSyncOutcome) -> Unit = {}
    ) {
        if (!isGitHubConnected) {
            onResult(ProfileSyncOutcome.OfflineOrTransient)
            return
        }
        val cleanHandle = handle.trim().removePrefix("@")
        if (cleanHandle.isEmpty()) {
            val msg = "Handle must be 1–32 chars (letters, numbers, ., _, -)"
            _uiState.update { it.copy(profileSyncError = msg) }
            onResult(ProfileSyncOutcome.Rejected(statusCode = 400, message = msg))
            return
        }

        viewModelScope.launch {
            val result = socialRepository.syncMyProfile(
                UpdateMyProfileRequest(
                    handle = cleanHandle,
                    displayName = displayName.trim().ifEmpty { cleanHandle },
                    bio = bio.trim(),
                    languages = languages.toList(),
                    pinnedRepos = pinnedRepos.toList(),
                    avatarUrl = avatarUrl?.trim().orEmpty()
                )
            )
            result.onSuccess { synced ->
                _uiState.update {
                    it.copy(
                        ownSocialProfile = synced,
                        profileSyncError = null
                    )
                }
                onResult(ProfileSyncOutcome.Synced)
            }.onFailure { err ->
                val apiErr = err as? SocialApiException
                val status = apiErr?.statusCode ?: 0
                when (status) {
                    409 -> {
                        val msg = apiErr?.message?.takeIf { it.isNotBlank() } ?: "Handle already taken"
                        _uiState.update { it.copy(profileSyncError = msg) }
                        onResult(ProfileSyncOutcome.Rejected(statusCode = 409, message = msg))
                    }
                    403 -> {
                        val msg = apiErr?.message?.takeIf { it.isNotBlank() } ?: "That handle is reserved."
                        _uiState.update { it.copy(profileSyncError = msg) }
                        onResult(ProfileSyncOutcome.Rejected(statusCode = 403, message = msg))
                    }
                    400, 422 -> {
                        val msg = apiErr?.message?.takeIf { it.isNotBlank() }
                            ?: "Handle must be 1–32 chars (letters, numbers, ., _, -)"
                        _uiState.update { it.copy(profileSyncError = msg) }
                        onResult(ProfileSyncOutcome.Rejected(statusCode = status, message = msg))
                    }
                    else -> {
                        // Offline or unreachable server: keep local DataStore edits silently without noise.
                        onResult(ProfileSyncOutcome.OfflineOrTransient)
                    }
                }
            }
        }
    }

    fun clearProfileSyncError() {
        _uiState.update { it.copy(profileSyncError = null) }
    }

    /**
     * Quietly loads the signed-in user's own public social profile so ProfileScreen can display
     * up-to-date followers / following counts without blocking or showing noisy offline errors.
     */
    fun loadOwnSocialProfile(rawHandle: String?, isGitHubConnected: Boolean) {
        ownProfileLoadJob?.cancel()
        if (!isGitHubConnected) {
            _uiState.update { it.copy(ownSocialProfile = null) }
            return
        }
        val cleanHandle = rawHandle?.let {
            SocialQrCodec.parseProfileHandle(it) ?: it.trim().removePrefix("@").lowercase(Locale.US)
        }.orEmpty()
        if (cleanHandle.isEmpty()) return

        ownProfileLoadJob = viewModelScope.launch {
            val fetch = suspendRunCatching { socialRepository.loadPublicProfile(cleanHandle) }
                .getOrNull()
                ?: return@launch
            val fetchedProfile = fetch.profile ?: return@launch
            _uiState.update { it.copy(ownSocialProfile = fetchedProfile) }
        }
    }

    /**
     * Opens the Followers or Following sheet for [rawHandle] and fetches the list from the social API.
     */
    fun loadFollowList(rawHandle: String, isFollowers: Boolean) {
        val cleanHandle = SocialQrCodec.parseProfileHandle(rawHandle)
            ?: rawHandle.trim().removePrefix("@").lowercase(Locale.US)
        val title = if (isFollowers) "Followers" else "Following"
        followListJob?.cancel()

        if (cleanHandle.isEmpty()) {
            _uiState.update {
                it.copy(
                    followListState = FollowListUiState(
                        isVisible = true,
                        handle = rawHandle,
                        isFollowers = isFollowers,
                        title = title,
                        isLoading = false,
                        errorMessage = "Invalid developer handle."
                    )
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                followListState = FollowListUiState(
                    isVisible = true,
                    handle = cleanHandle,
                    isFollowers = isFollowers,
                    title = title,
                    users = emptyList(),
                    isHidden = false,
                    isLoading = true,
                    errorMessage = null
                )
            )
        }

        followListJob = viewModelScope.launch {
            val result = if (isFollowers) {
                socialRepository.getFollowers(cleanHandle)
            } else {
                socialRepository.getFollowingForUser(cleanHandle)
            }
            result.onSuccess { listResult ->
                _uiState.update { state ->
                    if (!state.followListState.isVisible ||
                        !state.followListState.handle.equals(cleanHandle, ignoreCase = true) ||
                        state.followListState.isFollowers != isFollowers
                    ) {
                        state
                    } else {
                        state.copy(
                            followListState = state.followListState.copy(
                                users = listResult.users,
                                isHidden = listResult.hidden,
                                isLoading = false,
                                errorMessage = null
                            )
                        )
                    }
                }
            }.onFailure { err ->
                _uiState.update { state ->
                    if (!state.followListState.isVisible ||
                        !state.followListState.handle.equals(cleanHandle, ignoreCase = true) ||
                        state.followListState.isFollowers != isFollowers
                    ) {
                        state
                    } else {
                        state.copy(
                            followListState = state.followListState.copy(
                                isLoading = false,
                                errorMessage = err.message ?: "Unable to load ${title.lowercase(Locale.US)}."
                            )
                        )
                    }
                }
            }
        }
    }

    fun retryFollowList() {
        val current = _uiState.value.followListState
        if (current.handle.isNotBlank()) {
            loadFollowList(current.handle, current.isFollowers)
        }
    }

    fun dismissFollowList() {
        followListJob?.cancel()
        _uiState.update {
            it.copy(
                followListState = it.followListState.copy(
                    isVisible = false,
                    isLoading = false
                )
            )
        }
    }

    fun loadPublicProfile(rawHandle: String) {
        val cleanHandle = SocialQrCodec.parseProfileHandle(rawHandle)
            ?: rawHandle.trim().removePrefix("@").lowercase(Locale.US)
        if (cleanHandle.isEmpty()) {
            _uiState.update {
                it.copy(
                    publicProfile = PublicProfileUiState(
                        requestedHandle = rawHandle,
                        isLoading = false,
                        errorMessage = "Invalid developer handle."
                    )
                )
            }
            return
        }

        profileLoadJob?.cancel()
        profileLoadJob = viewModelScope.launch {
            val cachedBlocked = socialRepository.isHandleBlocked(cleanHandle)
            _uiState.update {
                it.copy(
                    publicProfile = PublicProfileUiState(
                        requestedHandle = cleanHandle,
                        isLoading = true,
                        isBlocked = cachedBlocked
                    )
                )
            }
            val fetch = socialRepository.loadPublicProfile(cleanHandle)
            val resolvedBlocked = cachedBlocked || fetch.isBlocked
            val resolvedProfile = if (resolvedBlocked) {
                fetch.profile?.copy(
                    isFollowing = false,
                    followsYou = false,
                    isMutual = false
                )
            } else {
                fetch.profile
            }
            _uiState.update { state ->
                state.copy(
                    publicProfile = state.publicProfile.copy(
                        isLoading = false,
                        profile = resolvedProfile,
                        isFromCache = fetch.isFromCache,
                        errorMessage = fetch.errorMessage,
                        repos = if (resolvedBlocked) emptyList() else state.publicProfile.repos,
                        isLoadingRepos = resolvedProfile != null && !resolvedBlocked,
                        isBlocked = resolvedBlocked
                    )
                )
            }
            val profile = resolvedProfile ?: return@launch
            if (resolvedBlocked) return@launch
            val login = profile.githubLogin.trim().ifEmpty { profile.normalizedHandle }
            val repos = gitHubApiClient.listPublicReposForUsername(login, perPage = 30)
                .getOrDefault(emptyList())
            val orderedRepos = orderPinnedFirst(repos, profile.pinnedRepos)
            _uiState.update { state ->
                if (!state.publicProfile.requestedHandle.equals(cleanHandle, ignoreCase = true) ||
                    state.publicProfile.isBlocked
                ) {
                    state
                } else {
                    state.copy(
                        publicProfile = state.publicProfile.copy(
                            repos = orderedRepos,
                            isLoadingRepos = false
                        )
                    )
                }
            }
        }
    }

    fun toggleFollowActiveProfile() {
        val active = _uiState.value.publicProfile.profile ?: return
        if (_uiState.value.publicProfile.isFollowBusy) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(publicProfile = it.publicProfile.copy(isFollowBusy = true))
            }
            val result = if (active.isFollowing) {
                socialRepository.unfollowUser(active)
            } else {
                socialRepository.followUser(active)
            }
            result.onSuccess {
                val nowFollowing = !active.isFollowing
                val updated = active.copy(
                    isFollowing = nowFollowing,
                    isMutual = if (nowFollowing) active.followsYou else false,
                    followersCount = if (active.isFollowing) {
                        (active.followersCount - 1).coerceAtLeast(0)
                    } else {
                        active.followersCount + 1
                    }
                )
                _uiState.update { state ->
                    val updatedOwn = state.ownSocialProfile?.let { own ->
                        own.copy(
                            followingCount = if (nowFollowing) {
                                own.followingCount + 1
                            } else {
                                (own.followingCount - 1).coerceAtLeast(0)
                            }
                        )
                    }
                    val updatedFollowListUsers = if (state.followListState.users.isNotEmpty()) {
                        state.followListState.users.map { item ->
                            if (item.normalizedHandle.equals(updated.normalizedHandle, ignoreCase = true)) {
                                item.copy(
                                    isFollowing = nowFollowing,
                                    isMutual = if (nowFollowing) item.followsYou else false
                                )
                            } else {
                                item
                            }
                        }
                    } else {
                        state.followListState.users
                    }
                    state.copy(
                        ownSocialProfile = updatedOwn,
                        followListState = state.followListState.copy(users = updatedFollowListUsers),
                        publicProfile = state.publicProfile.copy(
                            profile = updated,
                            isFollowBusy = false
                        ),
                        statusMessage = if (updated.isFollowing) {
                            "Following @${updated.normalizedHandle}"
                        } else {
                            "Unfollowed @${updated.normalizedHandle}"
                        }
                    )
                }
                // Silently refresh stories feed so newly followed dev's stories appear.
                suspendRunCatching { socialRepository.refreshStoriesFeedSilently() }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        publicProfile = it.publicProfile.copy(isFollowBusy = false),
                        statusMessage = err.message ?: "Unable to update follow status."
                    )
                }
            }
        }
    }

    fun blockActiveProfile(onBlocked: () -> Unit = {}) {
        val active = _uiState.value.publicProfile.profile ?: return
        viewModelScope.launch {
            socialRepository.blockUser(active.githubId)
                .onSuccess {
                    val blockedId = active.githubId
                    val blockedHandle = active.normalizedHandle
                    _uiState.update { state ->
                        val clearedProfile = state.publicProfile.profile?.let { current ->
                            if (current.githubId == blockedId ||
                                current.normalizedHandle.equals(blockedHandle, ignoreCase = true)
                            ) {
                                current.copy(
                                    isFollowing = false,
                                    followsYou = false,
                                    isMutual = false
                                )
                            } else {
                                current
                            }
                        }
                        state.copy(
                            following = state.following.filterNot {
                                it.githubId == blockedId || it.normalizedHandle.equals(blockedHandle, ignoreCase = true)
                            },
                            stories = state.stories.filterNot {
                                it.authorGithubId == blockedId || it.normalizedAuthorHandle.equals(blockedHandle, ignoreCase = true)
                            },
                            publicProfile = state.publicProfile.copy(
                                profile = clearedProfile,
                                repos = emptyList(),
                                isLoadingRepos = false,
                                isBlocked = true
                            ),
                            followListState = state.followListState.copy(
                                users = state.followListState.users.filterNot {
                                    it.githubId == blockedId || it.normalizedHandle.equals(blockedHandle, ignoreCase = true)
                                }
                            ),
                            activityFeed = state.activityFeed.copy(
                                items = state.activityFeed.items.filterNot {
                                    it.actorGithubId == blockedId || it.normalizedActorHandle.equals(blockedHandle, ignoreCase = true)
                                }
                            ),
                            findResults = state.findResults.filterNot {
                                it.githubId == blockedId || it.normalizedHandle.equals(blockedHandle, ignoreCase = true)
                            },
                            privacySettings = state.privacySettings.copy(
                                hiddenStoryUsers = state.privacySettings.hiddenStoryUsers.filterNot { it.githubId == blockedId }
                            ),
                            statusMessage = "Blocked @$blockedHandle"
                        )
                    }
                    onBlocked()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusMessage = err.message ?: "Unable to block user right now.")
                    }
                }
        }
    }

    fun unblockActiveProfile() {
        val active = _uiState.value.publicProfile.profile ?: return
        viewModelScope.launch {
            socialRepository.unblockUser(active.githubId)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            publicProfile = it.publicProfile.copy(isBlocked = false),
                            statusMessage = "Unblocked @${active.normalizedHandle}"
                        )
                    }
                    loadPublicProfile(active.normalizedHandle)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusMessage = err.message ?: "Unable to unblock user right now.")
                    }
                }
        }
    }

    // --- Story Viewers & Private Star ---

    fun openStoryViewers(storyId: String) {
        val cleanId = storyId.trim()
        if (cleanId.isEmpty()) return
        storyViewersJob?.cancel()
        _uiState.update {
            it.copy(
                storyViewers = StoryViewersUiState(
                    isVisible = true,
                    storyId = cleanId,
                    isLoading = true
                )
            )
        }
        storyViewersJob = viewModelScope.launch {
            socialRepository.getStoryViewers(cleanId)
                .onSuccess { response ->
                    _uiState.update { state ->
                        if (!state.storyViewers.isVisible || state.storyViewers.storyId != cleanId) {
                            state
                        } else {
                            state.copy(
                                storyViewers = state.storyViewers.copy(
                                    viewers = response.sortedViewers,
                                    viewCount = response.viewCount,
                                    starCount = response.starCount,
                                    isLoading = false,
                                    errorMessage = null
                                )
                            )
                        }
                    }
                }
                .onFailure { err ->
                    _uiState.update { state ->
                        if (!state.storyViewers.isVisible || state.storyViewers.storyId != cleanId) {
                            state
                        } else {
                            state.copy(
                                storyViewers = state.storyViewers.copy(
                                    isLoading = false,
                                    errorMessage = err.message ?: "Unable to load story viewers."
                                )
                            )
                        }
                    }
                }
        }
    }

    fun retryStoryViewers() {
        val storyId = _uiState.value.storyViewers.storyId
        if (storyId.isNotBlank()) {
            openStoryViewers(storyId)
        }
    }

    fun dismissStoryViewers() {
        storyViewersJob?.cancel()
        _uiState.update {
            it.copy(
                storyViewers = it.storyViewers.copy(
                    isVisible = false,
                    isLoading = false
                )
            )
        }
    }

    fun toggleStarStory(
        story: SocialStory,
        onStarredSuccess: () -> Unit = {}
    ) {
        val storyId = story.id.trim()
        if (storyId.isEmpty() || storyId in _uiState.value.busyStarStoryIds) return
        val nextStarred = !story.isStarred
        _uiState.update { it.copy(busyStarStoryIds = it.busyStarStoryIds + storyId) }
        viewModelScope.launch {
            try {
                socialRepository.setStoryStarred(storyId, nextStarred)
                    .onSuccess {
                        if (nextStarred) {
                            onStarredSuccess()
                        }
                    }
                    .onFailure { err ->
                        _uiState.update {
                            it.copy(statusMessage = err.message ?: "Unable to update star.")
                        }
                    }
            } finally {
                _uiState.update { it.copy(busyStarStoryIds = it.busyStarStoryIds - storyId) }
            }
        }
    }

    // --- Social Privacy Controls ---

    fun loadPrivacySettings(isGitHubConnected: Boolean, force: Boolean = false) {
        if (!isGitHubConnected) {
            privacyLoadJob?.cancel()
            _uiState.update { it.copy(privacySettings = PrivacySettingsUiState()) }
            return
        }
        val current = _uiState.value.privacySettings
        if (!force && (current.isLoading || current.hasLoadedOnce)) return

        privacyLoadJob?.cancel()
        privacyLoadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(privacySettings = it.privacySettings.copy(isLoading = true, errorMessage = null))
            }
            socialRepository.getPrivacySettings()
                .onSuccess { dto ->
                    _uiState.update {
                        it.copy(
                            privacySettings = it.privacySettings.copy(
                                hideFollowLists = dto.hideFollowLists,
                                hiddenStoryUsers = dto.hiddenStoryUsers,
                                isLoading = false,
                                hasLoadedOnce = true,
                                errorMessage = null
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            privacySettings = it.privacySettings.copy(
                                isLoading = false,
                                hasLoadedOnce = true,
                                errorMessage = err.message ?: "Unable to load privacy settings."
                            )
                        )
                    }
                }
        }
    }

    fun setHideFollowLists(hide: Boolean) {
        val previous = _uiState.value.privacySettings.hideFollowLists
        if (_uiState.value.privacySettings.isUpdatingToggle) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    privacySettings = it.privacySettings.copy(
                        hideFollowLists = hide,
                        isUpdatingToggle = true,
                        errorMessage = null
                    )
                )
            }
            socialRepository.updatePrivacySettings(hide)
                .onSuccess { updated ->
                    _uiState.update {
                        it.copy(
                            privacySettings = it.privacySettings.copy(
                                hideFollowLists = updated.hideFollowLists,
                                hiddenStoryUsers = if (updated.hiddenStoryUsers.isNotEmpty() || it.privacySettings.hiddenStoryUsers.isEmpty()) {
                                    updated.hiddenStoryUsers
                                } else {
                                    it.privacySettings.hiddenStoryUsers
                                },
                                isUpdatingToggle = false,
                                hasLoadedOnce = true
                            ),
                            statusMessage = if (updated.hideFollowLists) {
                                "Followers & Following lists are now private"
                            } else {
                                "Followers & Following lists are visible"
                            }
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            privacySettings = it.privacySettings.copy(
                                hideFollowLists = previous,
                                isUpdatingToggle = false,
                                errorMessage = err.message ?: "Unable to update privacy setting."
                            ),
                            statusMessage = err.message ?: "Unable to update privacy setting."
                        )
                    }
                }
        }
    }

    fun toggleHideStoriesFromProfile(profile: SocialProfile) {
        if (profile.githubId <= 0L) return
        val currentlyHidden = _uiState.value.isStoriesHiddenFrom(profile.githubId)
        if (currentlyHidden) {
            unhideStoriesFromUser(profile.githubId, profile.normalizedHandle)
        } else {
            hideStoriesFromUser(profile)
        }
    }

    fun hideStoriesFromUser(profile: SocialProfile) {
        if (profile.githubId <= 0L) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    privacySettings = it.privacySettings.copy(
                        busyHiddenUserIds = it.privacySettings.busyHiddenUserIds + profile.githubId
                    )
                )
            }
            socialRepository.hideStoriesFromUser(profile.githubId)
                .onSuccess {
                    val summary = SocialUserSummary(
                        githubId = profile.githubId,
                        handle = profile.normalizedHandle,
                        displayName = profile.resolvedDisplayName,
                        avatarUrl = profile.avatarUrl,
                        githubLogin = profile.githubLogin
                    )
                    _uiState.update { state ->
                        val updatedList = (state.privacySettings.hiddenStoryUsers
                            .filterNot { it.githubId == profile.githubId } + summary)
                            .sortedBy { it.normalizedHandle.lowercase(Locale.US) }
                        state.copy(
                            privacySettings = state.privacySettings.copy(
                                hiddenStoryUsers = updatedList,
                                busyHiddenUserIds = state.privacySettings.busyHiddenUserIds - profile.githubId,
                                hasLoadedOnce = true
                            ),
                            statusMessage = "Hidden your stories from @${profile.normalizedHandle}"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { state ->
                        state.copy(
                            privacySettings = state.privacySettings.copy(
                                busyHiddenUserIds = state.privacySettings.busyHiddenUserIds - profile.githubId
                            ),
                            statusMessage = err.message ?: "Unable to hide stories from @${profile.normalizedHandle}."
                        )
                    }
                }
        }
    }

    fun unhideStoriesFromUser(githubId: Long, handle: String) {
        if (githubId <= 0L) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    privacySettings = it.privacySettings.copy(
                        busyHiddenUserIds = it.privacySettings.busyHiddenUserIds + githubId
                    )
                )
            }
            socialRepository.unhideStoriesFromUser(githubId)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            privacySettings = state.privacySettings.copy(
                                hiddenStoryUsers = state.privacySettings.hiddenStoryUsers.filterNot {
                                    it.githubId == githubId
                                },
                                busyHiddenUserIds = state.privacySettings.busyHiddenUserIds - githubId
                            ),
                            statusMessage = "Unhid your stories for @${handle.removePrefix("@")}"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { state ->
                        state.copy(
                            privacySettings = state.privacySettings.copy(
                                busyHiddenUserIds = state.privacySettings.busyHiddenUserIds - githubId
                            ),
                            statusMessage = err.message ?: "Unable to unhide stories right now."
                        )
                    }
                }
        }
    }

    // --- Pull-Only In-App Activity Feed ---

    fun openActivityFeed() {
        activityFeedJob?.cancel()
        _uiState.update {
            it.copy(
                activityFeed = it.activityFeed.copy(
                    isVisible = true,
                    isLoading = true,
                    errorMessage = null
                )
            )
        }
        activityFeedJob = viewModelScope.launch {
            socialRepository.getActivityFeed(limit = 50)
                .onSuccess { feed ->
                    _uiState.update { state ->
                        state.copy(
                            activityFeed = state.activityFeed.copy(
                                items = feed.items,
                                unreadCount = 0,
                                isLoading = false,
                                errorMessage = null
                            )
                        )
                    }
                    // Mark read once opened so unread dot clears cleanly.
                    suspendRunCatching { socialRepository.markActivityRead() }
                }
                .onFailure { err ->
                    _uiState.update { state ->
                        state.copy(
                            activityFeed = state.activityFeed.copy(
                                isLoading = false,
                                errorMessage = err.message ?: "Unable to load recent activity."
                            )
                        )
                    }
                }
        }
    }

    fun retryActivityFeed() {
        openActivityFeed()
    }

    fun dismissActivityFeed() {
        activityFeedJob?.cancel()
        _uiState.update {
            it.copy(
                activityFeed = it.activityFeed.copy(
                    isVisible = false,
                    isLoading = false
                )
            )
        }
    }

    fun followBackFromActivity(event: ActivityEventItem) {
        if (event.actorGithubId <= 0L) return
        if (event.actorGithubId in _uiState.value.activityFeed.busyFollowBackUserIds) return
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    activityFeed = state.activityFeed.copy(
                        busyFollowBackUserIds = state.activityFeed.busyFollowBackUserIds + event.actorGithubId
                    )
                )
            }
            val syntheticProfile = SocialProfile(
                githubId = event.actorGithubId,
                githubLogin = event.normalizedActorHandle,
                handle = event.normalizedActorHandle,
                displayName = event.resolvedActorDisplayName,
                bio = "",
                avatarUrl = event.actorAvatarUrl,
                languages = emptyList(),
                pinnedRepos = emptyList(),
                isFounder = false,
                followersCount = 0,
                followingCount = 0,
                isFollowing = false,
                followsYou = true,
                isMutual = false
            )
            socialRepository.followUser(syntheticProfile)
                .onSuccess {
                    _uiState.update { state ->
                        val updatedItems = state.activityFeed.items.map { item ->
                            if (item.actorGithubId == event.actorGithubId &&
                                item.type.equals("follow", ignoreCase = true)
                            ) {
                                item.copy(isMutual = true)
                            } else {
                                item
                            }
                        }
                        val updatedOwn = state.ownSocialProfile?.let { own ->
                            own.copy(followingCount = own.followingCount + 1)
                        }
                        state.copy(
                            ownSocialProfile = updatedOwn,
                            activityFeed = state.activityFeed.copy(
                                items = updatedItems,
                                busyFollowBackUserIds = state.activityFeed.busyFollowBackUserIds - event.actorGithubId
                            ),
                            statusMessage = "Following @${event.normalizedActorHandle}"
                        )
                    }
                    suspendRunCatching { socialRepository.refreshStoriesFeedSilently() }
                }
                .onFailure { err ->
                    _uiState.update { state ->
                        state.copy(
                            activityFeed = state.activityFeed.copy(
                                busyFollowBackUserIds = state.activityFeed.busyFollowBackUserIds - event.actorGithubId
                            ),
                            statusMessage = err.message ?: "Unable to follow back right now."
                        )
                    }
                }
        }
    }

    fun reportProfile(handle: String, reason: String) {
        viewModelScope.launch {
            socialRepository.submitReport(
                targetType = "user",
                targetId = handle.trim().removePrefix("@"),
                reason = reason
            ).onSuccess {
                _uiState.update { it.copy(statusMessage = "Report submitted") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "Unable to submit report.") }
            }
        }
    }

    fun onFindQueryChanged(query: String) {
        _uiState.update { it.copy(findQuery = query, findError = null) }
        val trimmed = query.trim().removePrefix("@")
        searchJob?.cancel()
        if (trimmed.length < 2) {
            _uiState.update {
                it.copy(findResults = emptyList(), isSearchingUsers = false, findError = null)
            }
            return
        }
        searchJob = viewModelScope.launch {
            delay(280L)
            _uiState.update { it.copy(isSearchingUsers = true, findError = null) }
            socialRepository.searchUsers(trimmed)
                .onSuccess { results ->
                    _uiState.update {
                        it.copy(
                            findResults = results,
                            isSearchingUsers = false,
                            findError = null
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isSearchingUsers = false,
                            findError = err.message ?: "Search unavailable offline."
                        )
                    }
                }
        }
    }

    fun clearFindSearch() {
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                findQuery = "",
                findResults = emptyList(),
                isSearchingUsers = false,
                findError = null
            )
        }
    }

    fun createStory(
        code: String,
        language: String,
        caption: String,
        repoSlug: String?,
        allowClone: Boolean,
        audience: String = STORY_AUDIENCE_FOLLOWERS,
        onCreated: () -> Unit
    ) {
        if (_uiState.value.isCreatingStory) return
        val trimmedCode = code.trim()
        if (trimmedCode.isEmpty()) {
            _uiState.update { it.copy(storyCreateError = "Add a code snippet before posting.") }
            return
        }
        when (val guard = StorySecretGuard.inspect(trimmedCode, caption)) {
            is SecretGuardResult.Blocked -> {
                _uiState.update { it.copy(storyCreateError = guard.warningMessage) }
                return
            }
            SecretGuardResult.Safe -> Unit
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isCreatingStory = true, storyCreateError = null) }
            socialRepository.createStory(
                code = trimmedCode,
                language = language,
                caption = caption.trim(),
                repoSlug = repoSlug?.trim()?.takeIf { it.isNotEmpty() },
                allowClone = allowClone,
                audience = normalizeStoryAudience(audience)
            ).onSuccess {
                _uiState.update {
                    it.copy(
                        isCreatingStory = false,
                        storyCreateError = null,
                        statusMessage = "Story live for 24h"
                    )
                }
                onCreated()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCreatingStory = false,
                        storyCreateError = err.message ?: "Unable to publish story."
                    )
                }
            }
        }
    }

    fun createPhotoStory(
        imageFile: File,
        caption: String,
        repoSlug: String?,
        allowClone: Boolean,
        audience: String = STORY_AUDIENCE_FOLLOWERS,
        onCreated: () -> Unit
    ) {
        if (_uiState.value.isCreatingStory) return
        val trimmedCaption = caption.trim()
        when (val guard = StoryCaptionGuard.inspect(trimmedCaption)) {
            is SecretGuardResult.Blocked -> {
                _uiState.update { it.copy(storyCreateError = guard.warningMessage) }
                return
            }
            SecretGuardResult.Safe -> Unit
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isCreatingStory = true, storyCreateError = null) }
            socialRepository.createPhotoStory(
                imageFile = imageFile,
                caption = trimmedCaption,
                repoSlug = repoSlug?.trim()?.takeIf { it.isNotEmpty() },
                allowClone = allowClone,
                audience = normalizeStoryAudience(audience)
            ).onSuccess {
                _uiState.update {
                    it.copy(
                        isCreatingStory = false,
                        storyCreateError = null,
                        statusMessage = "Photo story live for 24h"
                    )
                }
                onCreated()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCreatingStory = false,
                        storyCreateError = err.message ?: "Unable to publish photo story."
                    )
                }
            }
        }
    }

    fun clearStoryCreateError() {
        _uiState.update { it.copy(storyCreateError = null) }
    }

    fun markStoryViewed(storyId: String) {
        viewModelScope.launch {
            suspendRunCatching { socialRepository.markStoryViewed(storyId) }
        }
    }

    fun deleteStory(storyId: String, isFounderAdminDelete: Boolean, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            val result = if (isFounderAdminDelete) {
                socialRepository.adminDeleteStory(storyId)
            } else {
                socialRepository.deleteStory(storyId)
            }
            result.onSuccess {
                _uiState.update {
                    it.copy(
                        statusMessage = if (isFounderAdminDelete) {
                            "Story removed (Founder)"
                        } else {
                            "Story deleted"
                        }
                    )
                }
                onDeleted()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(statusMessage = err.message ?: "Unable to delete story.")
                }
            }
        }
    }

    fun reportStory(storyId: String, reason: String) {
        viewModelScope.launch {
            socialRepository.submitReport(
                targetType = "story",
                targetId = storyId,
                reason = reason
            ).onSuccess {
                _uiState.update { it.copy(statusMessage = "Story reported") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "Unable to report story.") }
            }
        }
    }

    /**
     * Scans local Codevean workspaces on [Dispatchers.IO] to populate quick snippet picks
     * in [CreateStorySheet]. Caps file count and snippet length so memory stays tiny.
     */
    fun loadLocalWorkspaceSnippets(workspaces: List<WorkspaceProject>) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingLocalSnippets = true) }
            val candidates = withContext(Dispatchers.IO) {
                val collected = mutableListOf<LocalSnippetCandidate>()
                for (project in workspaces.take(6)) {
                    val root = File(project.workspacePath)
                    if (!root.isDirectory) continue
                    val files = root.walkTopDown()
                        .onEnter { dir ->
                            val n = dir.name
                            n != ".git" && n != "build" && n != ".gradle" && n != "node_modules" && n != "__pycache__"
                        }
                        .filter { it.isFile && it.length() in 1L..24_000L && isCodeExtension(it.extension) }
                        .take(4)
                        .toList()
                    for (file in files) {
                        val raw = runCatching { file.readText() }.getOrNull()?.trim() ?: continue
                        if (raw.isEmpty()) continue
                        val rel = file.relativeTo(root).path
                        collected += LocalSnippetCandidate(
                            workspaceName = project.name,
                            relativePath = rel,
                            language = detectLanguageLabel(file.extension),
                            content = raw.lines().take(36).joinToString("\n").take(1_600)
                        )
                        if (collected.size >= 14) break
                    }
                    if (collected.size >= 14) break
                }
                collected
            }
            _uiState.update {
                it.copy(
                    localSnippets = candidates,
                    isLoadingLocalSnippets = false
                )
            }
        }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun orderPinnedFirst(
        repos: List<GitHubRepoDto>,
        pinnedRepos: List<String>
    ): List<GitHubRepoDto> {
        if (pinnedRepos.isEmpty()) return repos
        val pinnedSet = pinnedRepos.map { it.trim().lowercase(Locale.US) }.toSet()
        return repos.sortedWith(
            compareByDescending<GitHubRepoDto> { repo ->
                repo.fullName.lowercase(Locale.US) in pinnedSet ||
                    repo.name.lowercase(Locale.US) in pinnedSet
            }.thenByDescending { it.stargazersCount }
        )
    }

    private fun isCodeExtension(ext: String): Boolean =
        ext.lowercase(Locale.US) in setOf(
            "c", "h", "cpp", "hpp", "py", "kt", "kts", "java",
            "js", "ts", "jsx", "tsx", "html", "css", "sh", "rs", "go"
        )

    private fun detectLanguageLabel(ext: String): String = when (ext.lowercase(Locale.US)) {
        "c", "h", "cpp", "hpp" -> "C"
        "py" -> "Python"
        "kt", "kts", "java" -> "Kotlin"
        "js", "ts", "jsx", "tsx", "html", "css" -> "JS/Web"
        else -> "Git"
    }

    class Factory(
        private val socialRepository: SocialRepository,
        private val gitHubApiClient: GitHubApiClient
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(SocialViewModel::class.java)) {
                return SocialViewModel(
                    socialRepository = socialRepository,
                    gitHubApiClient = gitHubApiClient
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    companion object {
        private const val QUIET_REFRESH_THROTTLE_MS = 45_000L
    }
}
