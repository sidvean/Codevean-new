package com.sidvean.codevean.feature.social

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.social.SecretGuardResult
import com.sidvean.codevean.core.data.social.SocialApiException
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.core.data.social.SocialRepository
import com.sidvean.codevean.core.data.social.SocialStory
import com.sidvean.codevean.core.data.social.StoryAuthorRing
import com.sidvean.codevean.core.data.social.StoryCaptionGuard
import com.sidvean.codevean.core.data.social.StorySecretGuard
import com.sidvean.codevean.core.data.social.UpdateMyProfileRequest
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

data class SocialUiState(
    val stories: List<SocialStory> = emptyList(),
    val following: List<SocialProfile> = emptyList(),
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
    val statusMessage: String? = null
) {
    fun buildStoryRings(ownHandle: String?, ownGithubLogin: String?): List<StoryAuthorRing> =
        SocialRepository.groupStoriesIntoRings(
            stories = stories,
            ownHandle = ownHandle,
            ownGithubLogin = ownGithubLogin
        )
}

class SocialViewModel(
    private val socialRepository: SocialRepository,
    private val gitHubApiClient: GitHubApiClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(SocialUiState())
    val uiState: StateFlow<SocialUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var profileLoadJob: Job? = null
    private var lastQuietRefreshMs: Long = 0L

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
     * Quietly refreshes active 24h stories and following list into Room without blocking or
     * showing noisy error banners when offline or when the social server is unreachable.
     */
    fun refreshQuietly(isGitHubConnected: Boolean, force: Boolean = false) {
        if (!isGitHubConnected) return
        val now = System.currentTimeMillis()
        if (!force && now - lastQuietRefreshMs < QUIET_REFRESH_THROTTLE_MS) return
        lastQuietRefreshMs = now
        viewModelScope.launch {
            suspendRunCatching { socialRepository.refreshStoriesFeedSilently() }
            suspendRunCatching { socialRepository.refreshFollowingSilently() }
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
            result.onSuccess {
                _uiState.update { it.copy(profileSyncError = null) }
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
            _uiState.update {
                it.copy(
                    publicProfile = PublicProfileUiState(
                        requestedHandle = cleanHandle,
                        isLoading = true
                    )
                )
            }
            val fetch = socialRepository.loadPublicProfile(cleanHandle)
            _uiState.update { state ->
                state.copy(
                    publicProfile = state.publicProfile.copy(
                        isLoading = false,
                        profile = fetch.profile,
                        isFromCache = fetch.isFromCache,
                        errorMessage = fetch.errorMessage,
                        isLoadingRepos = fetch.profile != null
                    )
                )
            }
            val profile = fetch.profile ?: return@launch
            val login = profile.githubLogin.trim().ifEmpty { profile.normalizedHandle }
            val repos = gitHubApiClient.listPublicReposForUsername(login, perPage = 30)
                .getOrDefault(emptyList())
            val orderedRepos = orderPinnedFirst(repos, profile.pinnedRepos)
            _uiState.update { state ->
                if (!state.publicProfile.requestedHandle.equals(cleanHandle, ignoreCase = true)) {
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
                val updated = active.copy(
                    isFollowing = !active.isFollowing,
                    followersCount = if (active.isFollowing) {
                        (active.followersCount - 1).coerceAtLeast(0)
                    } else {
                        active.followersCount + 1
                    }
                )
                _uiState.update {
                    it.copy(
                        publicProfile = it.publicProfile.copy(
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

    fun blockActiveProfile() {
        val active = _uiState.value.publicProfile.profile ?: return
        viewModelScope.launch {
            socialRepository.blockUser(active.githubId)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            publicProfile = it.publicProfile.copy(isBlocked = true),
                            statusMessage = "Blocked @${active.normalizedHandle}"
                        )
                    }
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
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusMessage = err.message ?: "Unable to unblock user right now.")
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
                allowClone = allowClone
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
                allowClone = allowClone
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
