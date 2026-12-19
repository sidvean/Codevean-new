package com.sidvean.codevean.feature.tools

import android.app.Activity
import android.content.Context
import com.sidvean.codevean.core.data.auth.AuthMode
import com.sidvean.codevean.core.data.auth.AuthOutcome
import com.sidvean.codevean.core.data.auth.AuthProvider
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.core.data.auth.GitHubTokenSource
import com.sidvean.codevean.core.data.memory.UserMemoryStore
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubCommitResult
import com.sidvean.codevean.core.data.remote.GitHubPagesInfo
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.remote.GitHubWorkflowRunDto
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.data.workspace.WorkingTreeChangeKind
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.di.WorkspaceFileChangeEvent
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.core.UnifiedDiffEngine
import com.sidvean.codevean.feature.core.WriteApprovalData
import com.sidvean.codevean.feature.core.WriteGateStatus
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.projects.WorkspaceProject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

data class WebProjectPagesTarget(
    val isWebProject: Boolean,
    val detectedPagesPath: String = "/"
)

/**
 * Coordinates Screen 11 GitHub repository linking, OAuth/PAT management, branch checkout & creation,
 * Pull Request creation, new repository creation & push, working-tree selection, push, and two-way pull.
 */
internal class GitHubSyncCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ToolsUiState>,
    private val projectsRepository: ProjectsRepository,
    private val settingsRepository: SettingsRepository,
    private val secretVault: SecretVault,
    private val gitHubApiClient: GitHubApiClient,
    private val authRepository: AuthRepository,
    private val workspaceFileManager: WorkspaceFileManager,
    private val workspaceCheckpointManager: WorkspaceCheckpointManager,
    private val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent>,
    private val userMemoryStore: UserMemoryStore?,
    private val parseActiveOwnerRepo: () -> Pair<String, String>?,
    private val onLoadWorkspaceFiles: (project: WorkspaceProject, triggerRemoteRefresh: Boolean) -> Unit,
    private val onRefreshGitHubIssues: () -> Unit,
    private val onWatchWorkflowRun: (Long) -> Unit,
    private val onPrefetchFailedRunReport: (String, String, GitHubWorkflowRunDto) -> Unit,
    private val isWorkflowPollingActive: () -> Boolean,
    private val onOpenCloudShellForRepo: (String, String) -> Unit
) {
    private var gitHubRefreshJob: Job? = null
    private var branchSwitchJob: Job? = null
    private var pullPreviewJob: Job? = null
    private var applyPullJob: Job? = null
    private var commitPushJob: Job? = null
    private var createRepoJob: Job? = null
    private var createBranchJob: Job? = null
    private var createPrJob: Job? = null
    private var linkRepoJob: Job? = null
    private var publishPagesJob: Job? = null

    fun cancelWorkspaceJobs() {
        gitHubRefreshJob?.cancel()
        gitHubRefreshJob = null
        branchSwitchJob?.cancel()
        branchSwitchJob = null
        pullPreviewJob?.cancel()
        pullPreviewJob = null
        applyPullJob?.cancel()
        applyPullJob = null
        commitPushJob?.cancel()
        commitPushJob = null
        createRepoJob?.cancel()
        createRepoJob = null
        createBranchJob?.cancel()
        createBranchJob = null
        createPrJob?.cancel()
        createPrJob = null
        linkRepoJob?.cancel()
        linkRepoJob = null
        publishPagesJob?.cancel()
        publishPagesJob = null
    }

    fun toggleModifiedFileSelected(relativePath: String) {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    modifiedFiles = state.github.modifiedFiles.map { item ->
                        if (item.relativePath == relativePath) {
                            item.copy(isSelected = !item.isSelected)
                        } else {
                            item
                        }
                    }
                )
            )
        }
    }

    fun setAllModifiedFilesSelected(selected: Boolean) {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    modifiedFiles = state.github.modifiedFiles.map { it.copy(isSelected = selected) }
                )
            )
        }
    }

    fun refreshGitHubTokenState() {
        scope.launch {
            val hasToken = withContext(Dispatchers.IO) { secretVault.hasGitHubToken() }
            val masked = if (hasToken) {
                val raw = secretVault.getGitHubToken()?.trim().orEmpty()
                val prefix = when {
                    raw.startsWith("github_pat_") -> "github_pat_"
                    raw.startsWith("ghp_") -> "ghp_"
                    raw.startsWith("gho_") -> "gho_"
                    else -> "pat_"
                }
                if (raw.length <= 4) {
                    "$prefix••••••••"
                } else {
                    val suffix = raw.takeLast(4)
                    "$prefix••••$suffix"
                }
            } else {
                null
            }
            uiState.update { state ->
                state.copy(
                    github = state.github.copy(
                        hasGitHubToken = hasToken,
                        maskedGitHubToken = masked
                    )
                )
            }
        }
    }

    fun openGitHubTokenEditor() {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isTokenEditorVisible = true,
                    tokenDraftInput = "",
                    errorBanner = null,
                    isConflictBanner = false
                )
            )
        }
    }

    fun closeGitHubTokenEditor() {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isTokenEditorVisible = false,
                    tokenDraftInput = ""
                )
            )
        }
    }

    fun onGitHubTokenDraftChanged(input: String) {
        uiState.update { state ->
            state.copy(github = state.github.copy(tokenDraftInput = input))
        }
    }

    fun saveGitHubToken() {
        val raw = uiState.value.github.tokenDraftInput.trim()
        if (raw.length < 10) {
            uiState.update {
                it.copy(statusMessage = "Enter a valid GitHub Personal Access Token (Fine-Grained PAT).")
            }
            return
        }
        scope.launch {
            secretVault.saveGitHubToken(raw, GitHubTokenSource.PAT)
            uiState.update { state ->
                state.copy(
                    github = state.github.copy(
                        isTokenEditorVisible = false,
                        tokenDraftInput = "",
                        errorBanner = null,
                        isConflictBanner = false,
                        isAuthExpired = false
                    ),
                    statusMessage = "GitHub token encrypted in Android Keystore."
                )
            }
            authRepository.syncGitHubConnectionState()
            refreshGitHubTokenState()
            refreshGitHubData()
        }
    }

    fun removeGitHubToken() {
        scope.launch {
            secretVault.clearGitHubToken()
            authRepository.syncGitHubConnectionState()
            uiState.update { state ->
                state.copy(
                    github = state.github.copy(
                        hasGitHubToken = false,
                        maskedGitHubToken = null,
                        gitHubUserLogin = null,
                        userRepos = emptyList(),
                        isTokenEditorVisible = false,
                        tokenDraftInput = "",
                        errorBanner = null,
                        isConflictBanner = false,
                        isAuthExpired = false
                    ),
                    statusMessage = "Removed GitHub token from Android Keystore."
                )
            }
        }
    }

    /**
     * One-tap GitHub OAuth reconnect for Screen 11 when a token expires (HTTP 401) or is absent.
     * Routes to account linking if currently signed in with Google, otherwise runs GitHub OAuth sign-in.
     */
    fun reconnectGitHub(activity: Activity) {
        scope.launch {
            uiState.update { state ->
                state.copy(
                    github = state.github.copy(
                        isReconnectingAuth = true,
                        errorBanner = null,
                        isConflictBanner = false
                    )
                )
            }
            try {
                val currentMode = authRepository.authState.value.mode
                val outcome: AuthOutcome<Any?> = if (
                    currentMode is AuthMode.SignedIn &&
                    currentMode.primaryProvider == AuthProvider.GOOGLE
                ) {
                    authRepository.linkGitHubToCurrentAccount(activity)
                } else {
                    authRepository.signInWithGitHub(activity)
                }

                when (outcome) {
                    is AuthOutcome.Success -> {
                        uiState.update { state ->
                            state.copy(
                                github = state.github.copy(
                                    isReconnectingAuth = false,
                                    isAuthExpired = false,
                                    errorBanner = null
                                ),
                                statusMessage = "GitHub reconnected."
                            )
                        }
                        refreshGitHubTokenState()
                        refreshGitHubData()
                    }
                    is AuthOutcome.Canceled -> {
                        uiState.update { state ->
                            state.copy(
                                github = state.github.copy(
                                    isReconnectingAuth = false
                                )
                            )
                        }
                    }
                    is AuthOutcome.Failure -> {
                        val message = authRepository.authState.value.errorMessage
                            ?: outcome.message.takeIf { it.isNotBlank() }
                            ?: "Could not reconnect GitHub. You can also update your Fine-Grained PAT below."
                        uiState.update { state ->
                            state.copy(
                                github = state.github.copy(
                                    isReconnectingAuth = false,
                                    errorBanner = message
                                )
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                uiState.update { state ->
                    state.copy(github = state.github.copy(isReconnectingAuth = false))
                }
                throw e
            }
        }
    }

    fun openRepoPicker() {
        uiState.update { it.copy(github = it.github.copy(isRepoPickerVisible = true)) }
        if (uiState.value.github.userRepos.isEmpty() && secretVault.hasGitHubToken()) {
            refreshGitHubData()
        }
    }

    fun dismissRepoPicker() {
        uiState.update {
            it.copy(
                github = it.github.copy(
                    isRepoPickerVisible = false,
                    launchCloudShellAfterRepoLink = false
                )
            )
        }
    }

    fun linkWorkspaceToRepo(repoDto: GitHubRepoDto) {
        val project = uiState.value.activeProject ?: return
        val shouldLaunchCloudShell = uiState.value.github.launchCloudShellAfterRepoLink
        linkRepoJob?.cancel()
        linkRepoJob = scope.launch {
            suspendRunCatching {
                projectsRepository.linkProjectToGitHub(
                    projectId = project.id,
                    remoteSlug = repoDto.fullName,
                    branch = repoDto.defaultBranch
                )
            }.onSuccess {
                uiState.update { state ->
                    if (state.activeProject?.id != project.id) return@update state
                    state.copy(
                        github = state.github.copy(
                            repoSlug = repoDto.fullName,
                            isLinkedToGitHub = true,
                            currentBranch = repoDto.defaultBranch,
                            isRepoPickerVisible = false,
                            launchCloudShellAfterRepoLink = false,
                            errorBanner = null,
                            isConflictBanner = false
                        ),
                        statusMessage = if (shouldLaunchCloudShell) {
                            "Linked ${repoDto.fullName} · starting Cloud Shell…"
                        } else {
                            "Linked workspace to ${repoDto.fullName}"
                        }
                    )
                }
                if (uiState.value.activeProject?.id == project.id) {
                    refreshGitHubData()
                    if (shouldLaunchCloudShell) {
                        onOpenCloudShellForRepo(repoDto.fullName, repoDto.defaultBranch)
                    }
                }
            }.onFailure { err ->
                uiState.update { state ->
                    if (state.activeProject?.id != project.id) return@update state
                    state.copy(
                        github = state.github.copy(
                            isRepoPickerVisible = false,
                            launchCloudShellAfterRepoLink = false,
                            errorBanner = err.message ?: "Failed to link repository."
                        )
                    )
                }
            }
        }
    }

    fun refreshGitHubData() {
        val expectedProjectId = uiState.value.activeProject?.id
        gitHubRefreshJob?.cancel()
        gitHubRefreshJob = scope.launch {
            refreshGitHubTokenState()
            if (!secretVault.hasGitHubToken()) {
                uiState.update { state ->
                    state.copy(
                        github = state.github.copy(
                            isLoading = false,
                            isSyncing = false,
                            errorBanner = GitHubApiException.MissingToken.userMessage,
                            isConflictBanner = false
                        )
                    )
                }
                return@launch
            }

            uiState.update { state ->
                state.copy(
                    github = state.github.copy(
                        isLoading = true,
                        isSyncing = true,
                        errorBanner = null,
                        isConflictBanner = false
                    )
                )
            }

            val userResult = gitHubApiClient.getAuthenticatedUser()
            val user = userResult.getOrElse { err ->
                val apiErr = err as? GitHubApiException
                val isExpired = apiErr is GitHubApiException.Unauthorized && apiErr.httpCode == 401
                val isOffline = apiErr is GitHubApiException.NetworkFailure
                when {
                    isExpired -> authRepository.reportGitHubAuthExpired()
                    isOffline -> authRepository.syncGitHubConnectionState(health = GitHubConnectionHealth.OFFLINE)
                    else -> authRepository.syncGitHubConnectionState(health = GitHubConnectionHealth.UNKNOWN)
                }
                val msg = apiErr?.userMessage ?: err.message ?: "GitHub authentication failed."
                uiState.update { state ->
                    state.copy(
                        github = state.github.copy(
                            isLoading = false,
                            isSyncing = false,
                            errorBanner = msg,
                            isConflictBanner = false,
                            isAuthExpired = isExpired
                        )
                    )
                }
                return@launch
            }

            authRepository.syncGitHubConnectionState(
                usernameHint = user.login,
                health = GitHubConnectionHealth.VALID,
                scopes = user.scopes
            )
            userMemoryStore?.seedFromGitHub(name = user.name, login = user.login)
            val repos = gitHubApiClient.listUserRepos().getOrDefault(emptyList())
            val activeWorkspacePath = uiState.value.activeProject?.workspacePath
            val webTarget = withContext(Dispatchers.IO) {
                detectWebProjectPagesTarget(activeWorkspacePath)
            }
            val slugParts = parseActiveOwnerRepo()
            if (slugParts == null) {
                uiState.update { state ->
                    state.copy(
                        github = state.github.copy(
                            gitHubUserLogin = user.login,
                            userRepos = repos,
                            isLoading = false,
                            isSyncing = false,
                            isAuthExpired = false,
                            syncStatusLabel = "@${user.login} connected · link a repository to sync",
                            pages = state.github.pages.copy(
                                isWebProject = webTarget.isWebProject,
                                detectedPagesPath = webTarget.detectedPagesPath,
                                isLoading = false,
                                info = null,
                                errorMessage = null
                            )
                        )
                    )
                }
                return@launch
            }

            val (owner, repo) = slugParts
            val branchesResult = gitHubApiClient.listBranches(owner, repo)
            val branchErr = branchesResult.exceptionOrNull()
            if (branchErr is GitHubApiException.NotFound || (branchErr is GitHubApiException.HttpFailure && branchErr.httpCode == 404)) {
                uiState.update { state ->
                    state.copy(
                        github = state.github.copy(
                            isLoading = false,
                            isSyncing = false,
                            isLinkedToGitHub = true,
                            repoSlug = "$owner/$repo",
                            syncStatusLabel = "Repository not found or private (404) — check repo name or PAT",
                            availableBranches = listOf(state.github.currentBranch.ifBlank { "main" }),
                            workflowRuns = emptyList(),
                            pages = state.github.pages.copy(
                                isWebProject = webTarget.isWebProject,
                                detectedPagesPath = webTarget.detectedPagesPath,
                                isLoading = false
                            )
                        )
                    )
                }
                return@launch
            }
            val runsResult = gitHubApiClient.listWorkflowRuns(owner, repo, perPage = 6)

            val fetchedBranches = branchesResult.getOrNull()
            val rawError = branchesResult.exceptionOrNull() ?: runsResult.exceptionOrNull()
            val isRemoteEmpty = (fetchedBranches != null && fetchedBranches.isEmpty()) ||
                rawError is GitHubApiException.EmptyRepository

            val pagesResult = if (webTarget.isWebProject) {
                uiState.update { state ->
                    if (state.activeProject?.id != expectedProjectId) return@update state
                    state.copy(
                        github = state.github.copy(
                            pages = state.github.pages.copy(
                                isWebProject = true,
                                detectedPagesPath = webTarget.detectedPagesPath,
                                isLoading = true
                            )
                        )
                    )
                }
                gitHubApiClient.getGitHubPagesStatus(owner, repo)
            } else {
                null
            }

            val branchNames = fetchedBranches?.map { it.name }
                ?.takeIf { it.isNotEmpty() }
                ?: listOf(uiState.value.github.currentBranch.ifBlank { "main" })

            val runs = runsResult.getOrDefault(emptyList())
            val latestRun = runs.firstOrNull()
            val errorMsg = if (isRemoteEmpty) {
                null
            } else {
                rawError?.let {
                    (it as? GitHubApiException)?.userMessage ?: it.message
                }
            }
            val isAuthExpired = (rawError as? GitHubApiException.Unauthorized)?.httpCode == 401
            if (isAuthExpired) {
                authRepository.reportGitHubAuthExpired()
            }

            val resolvedBranch = if (uiState.value.github.currentBranch in branchNames) {
                uiState.value.github.currentBranch
            } else {
                branchNames.first()
            }

            if (!isRemoteEmpty) {
                val activeProjectId = uiState.value.activeProject?.id
                if (activeProjectId != null && GitSyncBaselineStore.loadHeadSha(appContext, activeProjectId).isNullOrBlank()) {
                    val headSha = gitHubApiClient.fetchBranchHeadSha(owner, repo, resolvedBranch).getOrNull()
                    if (!headSha.isNullOrBlank()) {
                        GitSyncBaselineStore.saveHeadSha(appContext, activeProjectId, headSha)
                    }
                }
            }

            uiState.update { state ->
                if (state.activeProject?.id != expectedProjectId) return@update state
                val cachedReport = latestRun?.id?.let { state.github.failureReportsByRunId[it] }
                val syncedLiveStatus = when {
                    isWorkflowPollingActive() && state.github.liveWorkflowStatus != null ->
                        state.github.liveWorkflowStatus
                    latestRun != null ->
                        latestRun.toLiveStatus(
                            existingElapsedSec = state.github.liveWorkflowStatus
                                ?.takeIf { it.runId == latestRun.id }
                                ?.elapsedSeconds ?: 0,
                            cachedReport = cachedReport
                        )
                    else -> null
                }
                val fetchedPagesInfo = pagesResult?.getOrNull()
                val normalizedPagesInfo = fetchedPagesInfo?.let { info ->
                    if (info.isEnabled) {
                        info.copy(
                            htmlUrl = info.htmlUrl?.takeIf { it.isNotBlank() }
                                ?: defaultPagesUrl(owner, repo),
                            branch = info.branch?.takeIf { it.isNotBlank() } ?: resolvedBranch,
                            path = info.path?.takeIf { it.isNotBlank() } ?: webTarget.detectedPagesPath
                        )
                    } else {
                        info
                    }
                }
                val pagesError = pagesResult?.exceptionOrNull()?.let { err ->
                    (err as? GitHubApiException)?.userMessage ?: err.message ?: "Unable to check GitHub Pages status."
                }
                val nextPagesState = if (webTarget.isWebProject) {
                    state.github.pages.copy(
                        isWebProject = true,
                        detectedPagesPath = webTarget.detectedPagesPath,
                        isLoading = false,
                        info = if (pagesResult?.isSuccess == true) normalizedPagesInfo else state.github.pages.info,
                        errorMessage = if (pagesResult?.isSuccess == true) null else pagesError,
                        statusMessage = when {
                            state.github.pages.isPublishing -> state.github.pages.statusMessage
                            normalizedPagesInfo?.isEnabled == true &&
                                normalizedPagesInfo.status.equals("built", ignoreCase = true) ->
                                "Live on GitHub Pages"
                            normalizedPagesInfo?.isEnabled == true ->
                                "Building live site…"
                            else -> null
                        }
                    )
                } else {
                    GitHubPagesUiState()
                }
                state.copy(
                    github = state.github.copy(
                        gitHubUserLogin = user.login,
                        userRepos = repos,
                        currentBranch = resolvedBranch,
                        availableBranches = branchNames,
                        workflowRuns = runs,
                        latestBuild = latestRun?.toSummary() ?: GitHubBuildRunSummary(
                            branch = resolvedBranch,
                            workflowTitle = "No GitHub Actions runs found",
                            statusLabel = "IDLE"
                        ),
                        liveWorkflowStatus = syncedLiveStatus,
                        syncStatusLabel = if (isRemoteEmpty) {
                            "Remote repository is empty — ready for initial push"
                        } else {
                            "Synced with origin/$resolvedBranch (@${user.login})"
                        },
                        isLoading = false,
                        isSyncing = false,
                        errorBanner = errorMsg,
                        isConflictBanner = false,
                        isAuthExpired = isAuthExpired,
                        pages = nextPagesState
                    )
                )
            }
            if (uiState.value.activeProject?.id != expectedProjectId) return@launch
            if (latestRun != null) {
                if (!latestRun.status.equals("completed", ignoreCase = true) &&
                    !isWorkflowPollingActive()
                ) {
                    onWatchWorkflowRun(latestRun.id)
                } else if (latestRun.status.equals("completed", ignoreCase = true) &&
                    !latestRun.conclusion.equals("success", ignoreCase = true) &&
                    uiState.value.github.failureReportsByRunId[latestRun.id] == null
                ) {
                    onPrefetchFailedRunReport(owner, repo, latestRun)
                }
            }
            onRefreshGitHubIssues()
        }
    }

    fun openBranchSelector() {
        uiState.update { it.copy(github = it.github.copy(isBranchSheetVisible = true)) }
    }

    fun dismissBranchSelector() {
        uiState.update { it.copy(github = it.github.copy(isBranchSheetVisible = false)) }
    }

    fun selectGitHubBranch(branch: String) {
        val targetBranch = branch.trim()
        if (targetBranch.isEmpty()) return
        val state = uiState.value
        val project = state.activeProject ?: return
        if (targetBranch == state.github.currentBranch) {
            dismissBranchSelector()
            return
        }

        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null || !secretVault.hasGitHubToken()) {
            scope.launch {
                projectsRepository.updateProjectBranch(project.id, targetBranch)
                uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            currentBranch = targetBranch,
                            isBranchSheetVisible = false,
                            syncStatusLabel = "Active branch · $targetBranch",
                            latestBuild = current.github.latestBuild.copy(branch = targetBranch)
                        ),
                        statusMessage = "Switched active branch to $targetBranch"
                    )
                }
            }
            return
        }

        if (state.github.modifiedFiles.isNotEmpty()) {
            uiState.update {
                it.copy(
                    github = it.github.copy(
                        isBranchSheetVisible = false,
                        pendingBranchSwitch = targetBranch
                    )
                )
            }
            return
        }

        val (owner, repo) = slugParts
        performBranchCheckout(project, owner, repo, targetBranch)
    }

    fun dismissPendingBranchSwitch() {
        uiState.update { it.copy(github = it.github.copy(pendingBranchSwitch = null)) }
    }

    fun confirmPendingBranchSwitch() {
        val state = uiState.value
        val project = state.activeProject ?: return
        val targetBranch = state.github.pendingBranchSwitch ?: return
        val slugParts = parseActiveOwnerRepo() ?: return
        uiState.update { it.copy(github = it.github.copy(pendingBranchSwitch = null)) }
        performBranchCheckout(project, slugParts.first, slugParts.second, targetBranch)
    }

    private fun performBranchCheckout(
        project: WorkspaceProject,
        owner: String,
        repo: String,
        targetBranch: String
    ) {
        branchSwitchJob?.cancel()
        branchSwitchJob = scope.launch {
            uiState.update {
                it.copy(
                    github = it.github.copy(
                        isBranchSheetVisible = false,
                        isSwitchingBranch = true,
                        errorBanner = null,
                        isConflictBanner = false,
                        syncStatusLabel = "Checking out $targetBranch…"
                    )
                )
            }

            val checkoutResult = withContext(Dispatchers.IO) {
                suspendRunCatching {
                    val existingPaths = workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        .filterNot { it.isDirectory }
                        .map { it.relativePath.replace('\\', '/').trimStart('/') }
                        .filterNot { it.startsWith(".git/") || it == ".git" }

                    if (existingPaths.isNotEmpty()) {
                        suspendRunCatching {
                            workspaceCheckpointManager.captureBeforeMutation(
                                projectId = project.id,
                                workspacePath = project.workspacePath,
                                label = "Before checkout ($targetBranch)",
                                targetPaths = existingPaths
                            )
                        }
                    }

                    val targetHeadSha = gitHubApiClient.fetchBranchHeadSha(
                        owner = owner,
                        repo = repo,
                        branch = targetBranch
                    ).getOrThrow()

                    val tempDir = File(appContext.cacheDir, "branch_checkout_${UUID.randomUUID()}")
                    try {
                        gitHubApiClient.downloadRepoZipball(
                            owner = owner,
                            repo = repo,
                            branch = targetBranch,
                            destDir = tempDir
                        ).getOrThrow()

                        val canonicalTemp = tempDir.canonicalFile
                        val prefix = canonicalTemp.path + File.separator
                        val incomingPaths = mutableSetOf<String>()

                        canonicalTemp.walkTopDown()
                            .filter { it.isFile }
                            .forEach { remoteFile ->
                                val relPath = remoteFile.canonicalFile.path
                                    .removePrefix(prefix)
                                    .replace('\\', '/')
                                    .trimStart('/')
                                if (relPath.isBlank() || relPath.startsWith(".git/") || relPath == ".git") {
                                    return@forEach
                                }
                                incomingPaths += relPath
                                val destFile = workspaceFileManager.resolveConfinedFile(
                                    projectPath = project.workspacePath,
                                    relativePath = relPath
                                )
                                destFile.parentFile?.mkdirs()
                                destFile.writeBytes(remoteFile.readBytes())
                            }

                        // Remove stale files from previous branch that do not exist on targetBranch
                        val stalePaths = existingPaths.filterNot { it in incomingPaths }
                        stalePaths.forEach { staleRel ->
                            suspendRunCatching {
                                workspaceFileManager.deleteWorkspaceEntry(project.workspacePath, staleRel)
                            }
                        }

                        projectsRepository.updateProjectBranch(project.id, targetBranch)
                        GitSyncBaselineStore.recordWorkspaceBaseline(
                            context = appContext,
                            projectId = project.id,
                            workspaceFileManager = workspaceFileManager,
                            workspacePath = project.workspacePath,
                            headSha = targetHeadSha
                        )
                        Pair(incomingPaths.size, (incomingPaths + stalePaths).toList())
                    } finally {
                        suspendRunCatching { tempDir.deleteRecursively() }
                    }
                }
            }

            checkoutResult.onSuccess { (fileCount, touchedPaths) ->
                touchedPaths.take(40).forEach { relPath ->
                    workspaceFileChanges.tryEmit(
                        WorkspaceFileChangeEvent(
                            workspacePath = project.workspacePath,
                            relativePath = relPath
                        )
                    )
                }
                uiState.update { state ->
                    if (state.activeProject?.id != project.id) return@update state
                    state.copy(
                        github = state.github.copy(
                            currentBranch = targetBranch,
                            isSwitchingBranch = false,
                            syncStatusLabel = "Checked out $targetBranch ($fileCount files)",
                            latestBuild = state.github.latestBuild.copy(branch = targetBranch),
                            errorBanner = null,
                            isConflictBanner = false
                        ),
                        statusMessage = "Checked out $targetBranch · $fileCount file(s) synced"
                    )
                }
                if (uiState.value.activeProject?.id == project.id) {
                    onLoadWorkspaceFiles(
                        project.copy(branch = targetBranch),
                        true
                    )
                }
            }.onFailure { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Failed to check out branch $targetBranch."
                uiState.update { state ->
                    if (state.activeProject?.id != project.id) return@update state
                    state.copy(
                        github = state.github.copy(
                            isSwitchingBranch = false,
                            errorBanner = msg
                        ),
                        statusMessage = msg
                    )
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Create Branch & Create Pull Request (Real GitHub Account Control)
    // -------------------------------------------------------------------------

    fun openCreateBranchSheet() {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isCreateBranchSheetVisible = true,
                    createBranchNameInput = "",
                    createBranchError = null
                )
            )
        }
    }

    fun dismissCreateBranchSheet() {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isCreateBranchSheetVisible = false,
                    createBranchError = null
                )
            )
        }
    }

    fun onCreateBranchNameChanged(input: String) {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createBranchNameInput = input,
                    createBranchError = null
                )
            )
        }
    }

    fun submitCreateBranch() {
        val state = uiState.value
        if (state.github.isCreatingBranch) return
        val project = state.activeProject ?: return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null || !secretVault.hasGitHubToken()) {
            uiState.update {
                it.copy(
                    github = it.github.copy(
                        createBranchError = "Link a GitHub repository and configure a GitHub token first."
                    )
                )
            }
            return
        }
        val rawName = state.github.createBranchNameInput.trim()
        val validatedName = runCatching { GitHubApiClient.validateGitBranchName(rawName) }
            .getOrElse { err ->
                uiState.update {
                    it.copy(github = it.github.copy(createBranchError = err.message ?: "Invalid branch name."))
                }
                return
            }

        val (owner, repo) = slugParts
        val sourceBranch = state.github.currentBranch.ifBlank { "main" }
        createBranchJob?.cancel()
        createBranchJob = scope.launch {
            uiState.update {
                if (it.activeProject?.id != project.id) return@update it
                it.copy(
                    github = it.github.copy(
                        isCreatingBranch = true,
                        createBranchError = null
                    )
                )
            }
            gitHubApiClient.createBranch(
                owner = owner,
                repo = repo,
                newBranchName = validatedName,
                fromBranch = sourceBranch
            ).onSuccess { created ->
                projectsRepository.updateProjectBranch(project.id, created.name)
                uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    val nextBranches = (current.github.availableBranches + created.name).distinct()
                    current.copy(
                        github = current.github.copy(
                            isCreatingBranch = false,
                            isCreateBranchSheetVisible = false,
                            createBranchNameInput = "",
                            createBranchError = null,
                            currentBranch = created.name,
                            availableBranches = nextBranches,
                            syncStatusLabel = "Created & switched to ${created.name}",
                            latestBuild = current.github.latestBuild.copy(branch = created.name)
                        ),
                        statusMessage = "Created branch ${created.name} from $sourceBranch"
                    )
                }
            }.onFailure { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not create branch."
                uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            isCreatingBranch = false,
                            createBranchError = msg
                        )
                    )
                }
            }
        }
    }

    fun openCreatePrSheet() {
        val state = uiState.value
        val currentBranch = state.github.currentBranch.ifBlank { "main" }
        val defaultBase = state.github.availableBranches
            .firstOrNull { it != currentBranch && (it == "main" || it == "master") }
            ?: state.github.availableBranches.firstOrNull { it != currentBranch }
            ?: "main"
        val suggestedTitle = currentBranch
            .substringAfterLast('/')
            .replace('-', ' ')
            .replace('_', ' ')
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
        uiState.update { current ->
            current.copy(
                github = current.github.copy(
                    isCreatePrSheetVisible = true,
                    createPrTitleInput = current.github.createPrTitleInput.ifBlank { suggestedTitle },
                    createPrBaseBranch = defaultBase,
                    createPrError = null
                )
            )
        }
    }

    fun dismissCreatePrSheet() {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isCreatePrSheetVisible = false,
                    createPrError = null
                )
            )
        }
    }

    fun onCreatePrTitleChanged(input: String) {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createPrTitleInput = input,
                    createPrError = null
                )
            )
        }
    }

    fun onCreatePrBodyChanged(input: String) {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createPrBodyInput = input
                )
            )
        }
    }

    fun onCreatePrBaseBranchChanged(branch: String) {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createPrBaseBranch = branch.trim(),
                    createPrError = null
                )
            )
        }
    }

    fun submitCreatePullRequest() {
        val state = uiState.value
        if (state.github.isCreatingPr) return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null || !secretVault.hasGitHubToken()) {
            uiState.update {
                it.copy(
                    github = it.github.copy(
                        createPrError = "Link a GitHub repository and configure a GitHub token first."
                    )
                )
            }
            return
        }
        val title = state.github.createPrTitleInput.trim()
        val head = state.github.currentBranch.trim()
        val base = state.github.createPrBaseBranch.trim()
        if (title.isEmpty()) {
            uiState.update { it.copy(github = it.github.copy(createPrError = "Enter a pull request title.")) }
            return
        }
        if (base.isEmpty() || base == head) {
            uiState.update {
                it.copy(
                    github = it.github.copy(
                        createPrError = "Choose a base branch different from '$head' (create a feature branch first)."
                    )
                )
            }
            return
        }

        val expectedProjectId = state.activeProject?.id
        val (owner, repo) = slugParts
        createPrJob?.cancel()
        createPrJob = scope.launch {
            uiState.update {
                if (it.activeProject?.id != expectedProjectId) return@update it
                it.copy(
                    github = it.github.copy(
                        isCreatingPr = true,
                        createPrError = null
                    )
                )
            }
            gitHubApiClient.createPullRequest(
                owner = owner,
                repo = repo,
                title = title,
                head = head,
                base = base,
                body = state.github.createPrBodyInput.trim()
            ).onSuccess { pr ->
                uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(
                        github = current.github.copy(
                            isCreatingPr = false,
                            isCreatePrSheetVisible = false,
                            createPrTitleInput = "",
                            createPrBodyInput = "",
                            createPrError = null,
                            lastCreatedPrUrl = pr.htmlUrl,
                            syncStatusLabel = "Opened PR #${pr.number}: $head -> $base"
                        ),
                        statusMessage = "Created Pull Request #${pr.number} ($head -> $base)"
                    )
                }
            }.onFailure { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not create pull request."
                uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(
                        github = current.github.copy(
                            isCreatingPr = false,
                            createPrError = msg
                        )
                    )
                }
            }
        }
    }

    fun onCommitMessageChanged(message: String) {
        uiState.update { it.copy(github = it.github.copy(commitMessage = message)) }
    }

    fun onCommitAndPush() {
        val state = uiState.value
        if (state.github.isPushing) return
        val project = state.activeProject ?: return
        val msg = state.github.commitMessage.trim()
        if (msg.isEmpty()) {
            uiState.update { it.copy(statusMessage = "Enter a commit message first.") }
            return
        }
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            uiState.update {
                it.copy(
                    github = it.github.copy(
                        errorBanner = "Link this workspace to a GitHub repository before pushing."
                    )
                )
            }
            return
        }

        val selectedChanges = state.github.modifiedFiles.filter { it.isSelected }
        if (selectedChanges.isEmpty()) {
            uiState.update { it.copy(statusMessage = "Select at least one changed file to commit.") }
            return
        }

        val (owner, repo) = slugParts
        val branch = state.github.currentBranch

        commitPushJob?.cancel()
        commitPushJob = scope.launch {
            uiState.update {
                if (it.activeProject?.id != project.id) return@update it
                it.copy(
                    github = it.github.copy(
                        isPushing = true,
                        errorBanner = null,
                        isConflictBanner = false
                    )
                )
            }

            pushWorkspaceChangesInternal(
                project = project,
                owner = owner,
                repo = repo,
                branch = branch,
                message = msg,
                selectedChanges = selectedChanges
            ).onSuccess { result ->
                val shortSha = result.commitSha.take(7)
                uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            isPushing = false,
                            commitMessage = "Update workspace files from Codevean",
                            syncStatusLabel = "Pushed $shortSha to $owner/$repo ($branch)",
                            errorBanner = null,
                            isConflictBanner = false
                        ),
                        statusMessage = "Pushed ${result.filesCommitted} change(s) · commit $shortSha"
                    )
                }
                if (uiState.value.activeProject?.id == project.id) {
                    onLoadWorkspaceFiles(project, false)
                }
            }.onFailure { err ->
                val apiErr = err as? GitHubApiException
                val isEmptyRepo = apiErr is GitHubApiException.EmptyRepository
                val bannerText = if (isEmptyRepo) null else (apiErr?.userMessage ?: err.message ?: "Push failed.")
                val isExpired = (apiErr as? GitHubApiException.Unauthorized)?.httpCode == 401
                if (isExpired) {
                    authRepository.reportGitHubAuthExpired()
                }
                uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            isPushing = false,
                            syncStatusLabel = if (isEmptyRepo) {
                                "Remote repository is empty — ready for initial push"
                            } else {
                                current.github.syncStatusLabel
                            },
                            errorBanner = bannerText,
                            isConflictBanner = apiErr?.isConflict == true && !isEmptyRepo,
                            isAuthExpired = isExpired
                        ),
                        statusMessage = if (isEmptyRepo) {
                            "Remote repository is empty — ready for initial push"
                        } else {
                            current.statusMessage
                        }
                    )
                }
            }
        }
    }

    private suspend fun pushWorkspaceChangesInternal(
        project: WorkspaceProject,
        owner: String,
        repo: String,
        branch: String,
        message: String,
        selectedChanges: List<GitModifiedFileItem>
    ): Result<GitHubCommitResult> {
        val deletedPaths = selectedChanges
            .filter { it.statusBadge == WorkingTreeChangeKind.DELETED.badge }
            .map { it.relativePath.replace('\\', '/').trimStart('/') }
            .toSet()

        val payloadMap = withContext(Dispatchers.IO) {
            buildMap<String, ByteArray> {
                selectedChanges
                    .filter { it.statusBadge != WorkingTreeChangeKind.DELETED.badge }
                    .forEach { item ->
                        val bytes = suspendRunCatching {
                            val file = workspaceFileManager.resolveConfinedFile(
                                projectPath = project.workspacePath,
                                relativePath = item.relativePath
                            )
                            if (file.isFile) {
                                file.readBytes()
                            } else {
                                workspaceFileManager.readFileText(project.workspacePath, item.relativePath)
                                    .toByteArray(Charsets.UTF_8)
                            }
                        }.getOrNull()
                        if (bytes != null) {
                            put(item.relativePath.replace('\\', '/').trimStart('/'), bytes)
                        }
                    }
            }
        }

        if (payloadMap.isEmpty() && deletedPaths.isEmpty()) {
            return Result.failure(IllegalStateException("Could not read local workspace files from disk."))
        }

        val savedSettings = suspendRunCatching { settingsRepository.settingsFlow.first() }.getOrNull()
        val currentAuth = authRepository.authState.value
        val signedIn = currentAuth.mode as? AuthMode.SignedIn
        val resolvedAuthorName = savedSettings?.gitAuthorName?.takeIf { it.isNotBlank() }
            ?: signedIn?.displayName
            ?: currentAuth.gitHubUsername
        val resolvedAuthorEmail = savedSettings?.gitAuthorEmail?.takeIf { it.isNotBlank() }
            ?: signedIn?.email

        val pushResult = gitHubApiClient.commitAndPushFiles(
            owner = owner,
            repo = repo,
            branch = branch,
            message = message,
            changedFiles = payloadMap,
            deletedFiles = deletedPaths,
            authorName = resolvedAuthorName,
            authorEmail = resolvedAuthorEmail
        )
        pushResult.onSuccess { result ->
            withContext(Dispatchers.IO) {
                val committedTextFiles = linkedMapOf<String, String>()
                payloadMap.keys.forEach { relPath ->
                    val load = workspaceFileManager.readEditorFileSafe(project.workspacePath, relPath)
                    if (load is EditorFileLoadResult.Success &&
                        load.text.length <= GitSyncBaselineStore.MAX_BASELINE_TEXT_CHARS
                    ) {
                        committedTextFiles[relPath] = load.text
                    }
                }
                GitSyncBaselineStore.applyCommittedDelta(
                    context = appContext,
                    projectId = project.id,
                    committedTextFiles = committedTextFiles,
                    deletedPaths = deletedPaths,
                    headSha = result.commitSha
                )
            }
        }
        return pushResult
    }

    fun publishWebAppToGitHubPages() {
        val state = uiState.value
        if (state.github.pages.isPublishing) return
        val project = state.activeProject ?: return

        if (!secretVault.hasGitHubToken()) {
            val prompt = "Connect your GitHub account or add a PAT first before publishing to GitHub Pages."
            uiState.update { cur ->
                cur.copy(
                    github = cur.github.copy(
                        pages = cur.github.pages.copy(
                            isPublishing = false,
                            errorMessage = prompt
                        )
                    ),
                    statusMessage = prompt
                )
            }
            return
        }

        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            val prompt = "Link or create a GitHub repository above first before publishing live."
            uiState.update { cur ->
                cur.copy(
                    github = cur.github.copy(
                        pages = cur.github.pages.copy(
                            isPublishing = false,
                            errorMessage = prompt
                        )
                    ),
                    statusMessage = prompt
                )
            }
            return
        }

        val (owner, repo) = slugParts
        val targetBranch = state.github.currentBranch.ifBlank { "main" }

        publishPagesJob?.cancel()
        publishPagesJob = scope.launch {
            val webTarget = withContext(Dispatchers.IO) {
                detectWebProjectPagesTarget(project.workspacePath)
            }
            if (!webTarget.isWebProject) {
                val msg = "Add an index.html file at your project root or docs/index.html to publish with GitHub Pages."
                uiState.update { cur ->
                    if (cur.activeProject?.id != project.id) return@update cur
                    cur.copy(
                        github = cur.github.copy(
                            pages = cur.github.pages.copy(
                                isWebProject = false,
                                detectedPagesPath = "/",
                                isPublishing = false,
                                errorMessage = msg,
                                statusMessage = null
                            )
                        ),
                        statusMessage = msg
                    )
                }
                return@launch
            }

            uiState.update { cur ->
                if (cur.activeProject?.id != project.id) return@update cur
                cur.copy(
                    github = cur.github.copy(
                        pages = cur.github.pages.copy(
                            isWebProject = true,
                            detectedPagesPath = webTarget.detectedPagesPath,
                            isPublishing = true,
                            errorMessage = null,
                            statusMessage = "Preparing website…"
                        )
                    )
                )
            }

            // Recompute working tree changes on Dispatchers.IO so recent edits are guaranteed to be pushed first.
            val changesToPush = withContext(Dispatchers.IO) {
                val allFiles = suspendRunCatching {
                    workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        .filterNot { it.isDirectory }
                        .map { it.relativePath }
                        .filterNot {
                            val norm = it.replace('\\', '/').trimStart('/')
                            norm.startsWith(".git/") || norm == ".git"
                        }
                }.getOrDefault(emptyList())
                val baselineMap = GitSyncBaselineStore.loadBaselineMap(appContext, project.id)
                val currentFilesMap = linkedMapOf<String, String>()
                allFiles.forEach { relPath ->
                    val normalizedKey = relPath.replace('\\', '/').trimStart('/')
                    val load = workspaceFileManager.readEditorFileSafe(project.workspacePath, relPath)
                    if (load is EditorFileLoadResult.Success &&
                        load.text.length <= GitSyncBaselineStore.MAX_BASELINE_TEXT_CHARS
                    ) {
                        currentFilesMap[normalizedKey] = load.text
                    }
                }
                GitSyncBaselineStore.computeWorkingTreeChanges(
                    baselineFiles = baselineMap,
                    currentFiles = currentFilesMap
                ).map { change ->
                    GitModifiedFileItem(
                        relativePath = change.relativePath,
                        fileName = change.relativePath.substringAfterLast('/'),
                        statusBadge = change.kind.badge,
                        isSelected = true
                    )
                }
            }.ifEmpty {
                uiState.value.github.modifiedFiles
            }

            if (changesToPush.isNotEmpty()) {
                val pushCommitMsg = uiState.value.github.commitMessage
                    .trim()
                    .ifBlank { "Publish web app to GitHub Pages from Codevean" }
                uiState.update { cur ->
                    if (cur.activeProject?.id != project.id) return@update cur
                    cur.copy(
                        github = cur.github.copy(
                            isPushing = true,
                            errorBanner = null,
                            isConflictBanner = false,
                            pages = cur.github.pages.copy(
                                statusMessage = "Pushing local edits to GitHub…"
                            )
                        )
                    )
                }
                val pushResult = pushWorkspaceChangesInternal(
                    project = project,
                    owner = owner,
                    repo = repo,
                    branch = targetBranch,
                    message = pushCommitMsg,
                    selectedChanges = changesToPush
                )
                val pushError = pushResult.exceptionOrNull()
                if (pushError != null) {
                    val apiErr = pushError as? GitHubApiException
                    val isExpired = (apiErr as? GitHubApiException.Unauthorized)?.httpCode == 401
                    if (isExpired) {
                        authRepository.reportGitHubAuthExpired()
                    }
                    val errMsg = "Push failed before publishing: " +
                        (apiErr?.userMessage ?: pushError.message ?: "Unable to push changes.")
                    uiState.update { cur ->
                        if (cur.activeProject?.id != project.id) return@update cur
                        cur.copy(
                            github = cur.github.copy(
                                isPushing = false,
                                errorBanner = apiErr?.userMessage ?: pushError.message,
                                isConflictBanner = apiErr?.isConflict == true,
                                isAuthExpired = isExpired,
                                pages = cur.github.pages.copy(
                                    isPublishing = false,
                                    errorMessage = errMsg,
                                    statusMessage = null
                                )
                            ),
                            statusMessage = errMsg
                        )
                    }
                    return@launch
                }

                val shortSha = pushResult.getOrNull()?.commitSha?.take(7).orEmpty()
                uiState.update { cur ->
                    if (cur.activeProject?.id != project.id) return@update cur
                    cur.copy(
                        github = cur.github.copy(
                            isPushing = false,
                            syncStatusLabel = if (shortSha.isNotEmpty()) {
                                "Pushed $shortSha to $owner/$repo ($targetBranch)"
                            } else {
                                cur.github.syncStatusLabel
                            }
                        )
                    )
                }
                if (uiState.value.activeProject?.id == project.id) {
                    onLoadWorkspaceFiles(project, false)
                }
            }

            uiState.update { cur ->
                if (cur.activeProject?.id != project.id) return@update cur
                cur.copy(
                    github = cur.github.copy(
                        pages = cur.github.pages.copy(
                            statusMessage = "Enabling GitHub Pages…"
                        )
                    )
                )
            }

            val enableResult = gitHubApiClient.enableGitHubPages(
                owner = owner,
                repo = repo,
                branch = targetBranch,
                path = webTarget.detectedPagesPath
            )
            val initialInfo = enableResult.getOrElse { err ->
                val apiErr = err as? GitHubApiException
                val isExpired = (apiErr as? GitHubApiException.Unauthorized)?.httpCode == 401
                if (isExpired) {
                    authRepository.reportGitHubAuthExpired()
                }
                val errMsg = apiErr?.userMessage ?: err.message ?: "Failed to publish GitHub Pages site."
                uiState.update { cur ->
                    if (cur.activeProject?.id != project.id) return@update cur
                    cur.copy(
                        github = cur.github.copy(
                            isAuthExpired = isExpired || cur.github.isAuthExpired,
                            pages = cur.github.pages.copy(
                                isPublishing = false,
                                errorMessage = errMsg,
                                statusMessage = null
                            )
                        ),
                        statusMessage = errMsg
                    )
                }
                return@launch
            }

            var currentInfo = initialInfo.copy(
                isEnabled = true,
                htmlUrl = initialInfo.htmlUrl?.takeIf { it.isNotBlank() } ?: defaultPagesUrl(owner, repo),
                branch = initialInfo.branch?.takeIf { it.isNotBlank() } ?: targetBranch,
                path = initialInfo.path?.takeIf { it.isNotBlank() } ?: webTarget.detectedPagesPath
            )
            val alreadyBuilt = currentInfo.status.equals("built", ignoreCase = true)
            uiState.update { cur ->
                if (cur.activeProject?.id != project.id) return@update cur
                cur.copy(
                    github = cur.github.copy(
                        pages = cur.github.pages.copy(
                            isPublishing = !alreadyBuilt,
                            info = currentInfo,
                            errorMessage = null,
                            statusMessage = if (alreadyBuilt) "Live on GitHub Pages" else "Building live site…"
                        )
                    ),
                    statusMessage = if (alreadyBuilt) "Live on GitHub Pages" else "Building live site…"
                )
            }
            if (alreadyBuilt) return@launch

            for (attempt in 1..4) {
                delay(PAGES_STATUS_POLL_INTERVAL_MS)
                if (uiState.value.activeProject?.id != project.id) return@launch
                val pollRes = gitHubApiClient.getGitHubPagesStatus(owner, repo)
                val polled = pollRes.getOrNull()
                if (polled != null) {
                    currentInfo = polled.copy(
                        isEnabled = polled.isEnabled || currentInfo.isEnabled,
                        htmlUrl = polled.htmlUrl?.takeIf { it.isNotBlank() }
                            ?: currentInfo.htmlUrl
                            ?: defaultPagesUrl(owner, repo),
                        status = polled.status?.takeIf { it.isNotBlank() } ?: currentInfo.status,
                        branch = polled.branch?.takeIf { it.isNotBlank() } ?: currentInfo.branch,
                        path = polled.path?.takeIf { it.isNotBlank() } ?: currentInfo.path
                    )
                    val isBuiltNow = currentInfo.status.equals("built", ignoreCase = true)
                    uiState.update { cur ->
                        if (cur.activeProject?.id != project.id) return@update cur
                        cur.copy(
                            github = cur.github.copy(
                                pages = cur.github.pages.copy(
                                    isPublishing = !isBuiltNow && attempt < 4,
                                    info = currentInfo,
                                    errorMessage = null,
                                    statusMessage = if (isBuiltNow) "Live on GitHub Pages" else "Building live site…"
                                )
                            ),
                            statusMessage = if (isBuiltNow) "Live on GitHub Pages" else cur.statusMessage
                        )
                    }
                    if (isBuiltNow) return@launch
                }
            }

            uiState.update { cur ->
                if (cur.activeProject?.id != project.id) return@update cur
                val finalBuilt = currentInfo.status.equals("built", ignoreCase = true)
                cur.copy(
                    github = cur.github.copy(
                        pages = cur.github.pages.copy(
                            isPublishing = false,
                            info = currentInfo,
                            statusMessage = if (finalBuilt) {
                                "Live on GitHub Pages"
                            } else {
                                "Building live site… (refresh shortly)"
                            }
                        )
                    )
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Phase 4: Create & Push New GitHub Repo + Two-Way Pull & Preview
    // -------------------------------------------------------------------------

    fun openCreateRepoSheet() {
        val project = uiState.value.activeProject
        val suggestedName = project?.name
            ?.lowercase(Locale.US)
            ?.replace(Regex("[^a-z0-9._-]"), "-")
            ?.trim('-')
            ?.ifBlank { "codevean-project" }
            ?: "codevean-project"
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isCreateRepoSheetVisible = true,
                    createRepoNameInput = state.github.createRepoNameInput.ifBlank { suggestedName },
                    createRepoDescriptionInput = state.github.createRepoDescriptionInput.ifBlank {
                        "Built on Android with Codevean"
                    },
                    createRepoError = null
                )
            )
        }
    }

    fun dismissCreateRepoSheet() {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    isCreateRepoSheetVisible = false,
                    createRepoError = null
                )
            )
        }
    }

    fun onCreateRepoNameChanged(input: String) {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createRepoNameInput = input,
                    createRepoError = null
                )
            )
        }
    }

    fun onCreateRepoDescriptionChanged(input: String) {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createRepoDescriptionInput = input
                )
            )
        }
    }

    fun onCreateRepoPrivateChanged(isPrivate: Boolean) {
        uiState.update { state ->
            state.copy(
                github = state.github.copy(
                    createRepoIsPrivate = isPrivate
                )
            )
        }
    }

    fun createAndPushGitHubRepo() {
        val state = uiState.value
        if (state.github.isCreatingRepo) return
        val project = state.activeProject ?: return
        val repoName = state.github.createRepoNameInput.trim()
        if (repoName.isEmpty()) {
            uiState.update {
                it.copy(github = it.github.copy(createRepoError = "Enter a repository name."))
            }
            return
        }
        if (!secretVault.hasGitHubToken()) {
            uiState.update {
                it.copy(github = it.github.copy(createRepoError = GitHubApiException.MissingToken.userMessage))
            }
            return
        }

        createRepoJob?.cancel()
        createRepoJob = scope.launch {
            uiState.update {
                if (it.activeProject?.id != project.id) return@update it
                it.copy(
                    github = it.github.copy(
                        isCreatingRepo = true,
                        createRepoError = null
                    )
                )
            }

            val createdRepo = gitHubApiClient.createRepository(
                name = repoName,
                description = state.github.createRepoDescriptionInput.trim(),
                isPrivate = state.github.createRepoIsPrivate
            ).getOrElse { err ->
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not create GitHub repository."
                uiState.update {
                    if (it.activeProject?.id != project.id) return@update it
                    it.copy(
                        github = it.github.copy(
                            isCreatingRepo = false,
                            createRepoError = msg
                        )
                    )
                }
                return@launch
            }

            val branch = createdRepo.defaultBranch.ifBlank { "main" }
            val linkResult = suspendRunCatching {
                projectsRepository.linkProjectToGitHub(
                    projectId = project.id,
                    remoteSlug = createdRepo.fullName,
                    branch = branch
                )
            }
            if (linkResult.isFailure) {
                uiState.update {
                    if (it.activeProject?.id != project.id) return@update it
                    it.copy(
                        github = it.github.copy(
                            isCreatingRepo = false,
                            createRepoError = linkResult.exceptionOrNull()?.message
                                ?: "Created repository on GitHub, but failed to update local project link."
                        )
                    )
                }
                return@launch
            }

            val slugParts = createdRepo.fullName.split('/').filter { it.isNotBlank() }
            val owner = slugParts.getOrNull(0).orEmpty()
            val repo = slugParts.getOrNull(1).orEmpty()

            // Poll briefly for the auto_init default branch HEAD SHA and save it as the workspace's
            // initial local sync baseline so immediate push succeeds without forcing a pull first.
            val initialHeadSha = if (owner.isNotBlank() && repo.isNotBlank()) {
                gitHubApiClient.fetchBranchHeadSha(
                    owner = owner,
                    repo = repo,
                    branch = branch,
                    maxAttempts = 4,
                    retryDelayMs = 350L
                ).getOrNull()
            } else {
                null
            }
            if (!initialHeadSha.isNullOrBlank()) {
                GitSyncBaselineStore.saveHeadSha(
                    context = appContext,
                    projectId = project.id,
                    headSha = initialHeadSha
                )
            }

            val ignoredPushDirs = setOf(
                ".git",
                ".gradle",
                "build",
                "node_modules",
                ".idea",
                "__pycache__",
                ".cxx",
                "dist",
                ".next"
            )
            val payloadMap = withContext(Dispatchers.IO) {
                val allPaths = suspendRunCatching {
                    workspaceFileManager.listWorkspaceTree(project.workspacePath)
                        .filterNot { it.isDirectory }
                        .map { it.relativePath.replace('\\', '/').trimStart('/') }
                        .filter { rel ->
                            rel.isNotEmpty() &&
                                rel.split('/').dropLast(1).none { seg ->
                                    seg.lowercase(Locale.US) in ignoredPushDirs
                                } &&
                                rel != ".git"
                        }
                }.getOrDefault(emptyList())
                buildMap<String, ByteArray> {
                    allPaths.forEach { relPath ->
                        val bytes = suspendRunCatching {
                            val confined = workspaceFileManager.resolveConfinedFile(
                                projectPath = project.workspacePath,
                                relativePath = relPath
                            )
                            if (confined.isFile) confined.readBytes() else null
                        }.getOrNull()
                        if (bytes != null) {
                            put(relPath, bytes)
                        }
                    }
                }
            }

            var pushedCount = 0
            var pushFailedMessage: String? = null
            if (owner.isNotBlank() && repo.isNotBlank() && payloadMap.isNotEmpty()) {
                gitHubApiClient.commitAndPushFiles(
                    owner = owner,
                    repo = repo,
                    branch = branch,
                    message = "Initial commit from Codevean",
                    changedFiles = payloadMap
                ).onSuccess { res ->
                    pushedCount = res.filesCommitted
                    withContext(Dispatchers.IO) {
                        GitSyncBaselineStore.recordWorkspaceBaseline(
                            context = appContext,
                            projectId = project.id,
                            workspaceFileManager = workspaceFileManager,
                            workspacePath = project.workspacePath,
                            headSha = res.commitSha
                        )
                    }
                }.onFailure { err ->
                    pushFailedMessage = (err as? GitHubApiException)?.userMessage
                        ?: err.message
                        ?: "Initial push failed."
                }
            } else if (!initialHeadSha.isNullOrBlank()) {
                withContext(Dispatchers.IO) {
                    GitSyncBaselineStore.recordWorkspaceBaseline(
                        context = appContext,
                        projectId = project.id,
                        workspaceFileManager = workspaceFileManager,
                        workspacePath = project.workspacePath,
                        headSha = initialHeadSha
                    )
                }
            }

            uiState.update { current ->
                if (current.activeProject?.id != project.id) return@update current
                current.copy(
                    github = current.github.copy(
                        repoSlug = createdRepo.fullName,
                        isLinkedToGitHub = true,
                        currentBranch = branch,
                        isCreatingRepo = false,
                        isCreateRepoSheetVisible = false,
                        createRepoError = null,
                        errorBanner = pushFailedMessage,
                        isConflictBanner = false,
                        modifiedFiles = if (pushedCount > 0) emptyList() else current.github.modifiedFiles,
                        syncStatusLabel = when {
                            pushedCount > 0 -> "Created & pushed ${createdRepo.fullName} ($branch)"
                            pushFailedMessage != null -> "Created ${createdRepo.fullName} · initial push failed"
                            else -> "Created & linked ${createdRepo.fullName} ($branch)"
                        }
                    ),
                    statusMessage = when {
                        pushedCount > 0 -> "Created ${createdRepo.fullName} & pushed $pushedCount file(s)"
                        pushFailedMessage != null -> "Created ${createdRepo.fullName}, but initial push failed: $pushFailedMessage"
                        else -> "Created & linked ${createdRepo.fullName}"
                    }
                )
            }
            if (uiState.value.activeProject?.id == project.id) {
                onLoadWorkspaceFiles(
                    project.copy(remoteSlug = createdRepo.fullName, branch = branch),
                    true
                )
            }
        }
    }

    fun openPullPreviewSheet() {
        val project = uiState.value.activeProject ?: return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null) {
            uiState.update {
                it.copy(
                    github = it.github.copy(
                        errorBanner = "Link this workspace to a GitHub repository before pulling."
                    )
                )
            }
            return
        }
        val (owner, repo) = slugParts
        val branch = uiState.value.github.currentBranch.ifBlank { "main" }

        pullPreviewJob?.cancel()
        pullPreviewJob = scope.launch {
            uiState.update {
                if (it.activeProject?.id != project.id) return@update it
                it.copy(
                    github = it.github.copy(
                        isPullPreviewSheetVisible = true,
                        isLoadingPullPreview = true,
                        pullPreviewItems = emptyList(),
                        pullPreviewHeadSha = null,
                        pullPreviewError = null
                    )
                )
            }

            val previewResult = withContext(Dispatchers.IO) {
                val headShaResult = gitHubApiClient.fetchBranchHeadSha(
                    owner = owner,
                    repo = repo,
                    branch = branch
                )
                val fetchedHeadSha = headShaResult.getOrNull()
                if (headShaResult.isSuccess && fetchedHeadSha == null) {
                    return@withContext Result.failure<Pair<String?, List<RemotePullPreviewItem>>>(
                        GitHubApiException.EmptyRepository()
                    )
                }

                val tempDir = File(appContext.cacheDir, "pull_preview_${UUID.randomUUID()}")
                try {
                    val cloneOutcome = gitHubApiClient.downloadRepoZipball(
                        owner = owner,
                        repo = repo,
                        branch = branch,
                        destDir = tempDir
                    )
                    if (cloneOutcome.isFailure) {
                        return@withContext Result.failure<Pair<String?, List<RemotePullPreviewItem>>>(
                            cloneOutcome.exceptionOrNull() ?: IllegalStateException("Failed to fetch remote branch.")
                        )
                    }

                    val canonicalTemp = tempDir.canonicalFile
                    val prefix = canonicalTemp.path + File.separator
                    val remoteItems = mutableListOf<RemotePullPreviewItem>()
                    val remoteRelativePaths = mutableSetOf<String>()

                    canonicalTemp.walkTopDown()
                        .filter { it.isFile }
                        .forEach { remoteFile ->
                            val relPath = remoteFile.canonicalFile.path
                                .removePrefix(prefix)
                                .replace('\\', '/')
                                .trimStart('/')
                            if (relPath.isBlank() || relPath.startsWith(".git/") || relPath == ".git") return@forEach
                            remoteRelativePaths += relPath

                            if (remoteFile.length() > 1_024 * 1_024L) return@forEach
                            val remoteBytes = suspendRunCatching { remoteFile.readBytes() }.getOrNull() ?: return@forEach
                            if (remoteBytes.take(4096).any { it == 0.toByte() }) return@forEach
                            val remoteText = remoteBytes.toString(Charsets.UTF_8)

                            val localText = suspendRunCatching {
                                workspaceFileManager.readFileText(project.workspacePath, relPath)
                            }.getOrNull()

                            val kind: RemotePullChangeKind
                            val added: Int
                            val removed: Int
                            if (localText == null) {
                                kind = RemotePullChangeKind.ADDED
                                added = remoteText.lines().size
                                removed = 0
                            } else if (localText == remoteText) {
                                kind = RemotePullChangeKind.UNCHANGED
                                added = 0
                                removed = 0
                            } else {
                                kind = RemotePullChangeKind.MODIFIED
                                val diff = UnifiedDiffEngine.generateDiff(localText, remoteText)
                                added = diff.addedCount
                                removed = diff.removedCount
                            }

                            remoteItems += RemotePullPreviewItem(
                                relativePath = relPath,
                                kind = kind,
                                remoteContent = remoteText,
                                localContent = localText,
                                addedLines = added,
                                removedLines = removed
                            )
                        }

                    val baselineMap = GitSyncBaselineStore.loadBaselineMap(appContext, project.id)
                    baselineMap.orEmpty().forEach { (rawBasePath, baseText) ->
                        val basePath = rawBasePath.replace('\\', '/').trimStart('/')
                        if (basePath.isBlank() || basePath.startsWith(".git/") || basePath == ".git") return@forEach
                        if (basePath !in remoteRelativePaths) {
                            val localFile = suspendRunCatching {
                                workspaceFileManager.resolveConfinedFile(project.workspacePath, basePath)
                            }.getOrNull()
                            if (localFile != null && localFile.exists() && localFile.isFile) {
                                val localText = suspendRunCatching {
                                    workspaceFileManager.readFileText(project.workspacePath, basePath)
                                }.getOrNull()
                                val removedLines = (localText ?: baseText).let { text ->
                                    if (text.isEmpty()) 0 else text.lines().size
                                }
                                remoteItems += RemotePullPreviewItem(
                                    relativePath = basePath,
                                    kind = RemotePullChangeKind.DELETED,
                                    remoteContent = "",
                                    localContent = localText,
                                    addedLines = 0,
                                    removedLines = removedLines
                                )
                            }
                        }
                    }

                    Result.success(
                        fetchedHeadSha to remoteItems.sortedWith(
                            compareBy<RemotePullPreviewItem> { it.kind == RemotePullChangeKind.UNCHANGED }
                                .thenBy { it.relativePath.lowercase(Locale.US) }
                        )
                    )
                } finally {
                    suspendRunCatching { tempDir.deleteRecursively() }
                }
            }

            previewResult.onSuccess { (fetchedHeadSha, items) ->
                uiState.update {
                    if (it.activeProject?.id != project.id) return@update it
                    it.copy(
                        github = it.github.copy(
                            isLoadingPullPreview = false,
                            pullPreviewItems = items,
                            pullPreviewHeadSha = fetchedHeadSha,
                            pullPreviewError = null
                        )
                    )
                }
            }.onFailure { err ->
                if (err is GitHubApiException.EmptyRepository) {
                    uiState.update {
                        if (it.activeProject?.id != project.id) return@update it
                        it.copy(
                            github = it.github.copy(
                                isPullPreviewSheetVisible = false,
                                isLoadingPullPreview = false,
                                pullPreviewItems = emptyList(),
                                pullPreviewHeadSha = null,
                                pullPreviewError = null,
                                errorBanner = null,
                                isConflictBanner = false,
                                syncStatusLabel = "Remote repository is empty — ready for initial push"
                            ),
                            statusMessage = "Remote repository is empty — ready for initial push"
                        )
                    }
                    return@onFailure
                }
                val msg = (err as? GitHubApiException)?.userMessage
                    ?: err.message
                    ?: "Could not compare remote branch."
                uiState.update {
                    if (it.activeProject?.id != project.id) return@update it
                    it.copy(
                        github = it.github.copy(
                            isLoadingPullPreview = false,
                            pullPreviewHeadSha = null,
                            pullPreviewError = msg
                        )
                    )
                }
            }
        }
    }

    fun dismissPullPreviewSheet() {
        uiState.update {
            it.copy(
                github = it.github.copy(
                    isPullPreviewSheetVisible = false,
                    isLoadingPullPreview = false,
                    isApplyingPull = false,
                    pullPreviewHeadSha = null,
                    pullPreviewError = null
                )
            )
        }
    }

    fun applyPulledChanges() {
        val state = uiState.value
        if (state.github.isApplyingPull) return
        val project = state.activeProject ?: return
        val changedItems = state.github.pullPreviewItems.filter {
            it.kind != RemotePullChangeKind.UNCHANGED
        }
        if (changedItems.isEmpty()) {
            dismissPullPreviewSheet()
            return
        }
        val fetchedHeadSha = state.github.pullPreviewHeadSha

        applyPullJob?.cancel()
        applyPullJob = scope.launch {
            uiState.update {
                if (it.activeProject?.id != project.id) return@update it
                it.copy(
                    github = it.github.copy(
                        isApplyingPull = true,
                        pullPreviewError = null
                    )
                )
            }

            suspendRunCatching {
                workspaceCheckpointManager.captureBeforeMutation(
                    projectId = project.id,
                    workspacePath = project.workspacePath,
                    label = "Before GitHub pull (${state.github.currentBranch})",
                    targetPaths = changedItems.map { it.relativePath }
                )
            }

            val (succeededItems, failedItems) = withContext(Dispatchers.IO) {
                val succeeded = mutableListOf<RemotePullPreviewItem>()
                val failed = mutableListOf<Pair<RemotePullPreviewItem, String>>()

                changedItems.forEach { item ->
                    val opResult = suspendRunCatching {
                        if (item.kind == RemotePullChangeKind.DELETED) {
                            val deleted = workspaceFileManager.deleteWorkspaceEntry(
                                projectPath = project.workspacePath,
                                relativePath = item.relativePath
                            )
                            val stillExists = suspendRunCatching {
                                workspaceFileManager.resolveConfinedFile(
                                    projectPath = project.workspacePath,
                                    relativePath = item.relativePath
                                ).exists()
                            }.getOrDefault(false)
                            if (!deleted || stillExists) {
                                error("Could not delete '${item.relativePath}'.")
                            }
                        } else {
                            workspaceFileManager.writeFileText(
                                projectPath = project.workspacePath,
                                relativePath = item.relativePath,
                                content = item.remoteContent
                            )
                        }
                    }
                    opResult.fold(
                        onSuccess = { succeeded += item },
                        onFailure = { err ->
                            failed += item to (err.message ?: "I/O error")
                        }
                    )
                }

                val syncedTextFiles = linkedMapOf<String, String>()
                val syncedDeletedPaths = linkedSetOf<String>()
                succeeded.forEach { item ->
                    if (item.kind == RemotePullChangeKind.DELETED) {
                        syncedDeletedPaths += item.relativePath
                    } else if (item.remoteContent.length <= GitSyncBaselineStore.MAX_BASELINE_TEXT_CHARS) {
                        syncedTextFiles[item.relativePath] = item.remoteContent
                    }
                }
                if (succeeded.isNotEmpty() || (failed.isEmpty() && !fetchedHeadSha.isNullOrBlank())) {
                    GitSyncBaselineStore.applyCommittedDelta(
                        context = appContext,
                        projectId = project.id,
                        committedTextFiles = syncedTextFiles,
                        deletedPaths = syncedDeletedPaths,
                        headSha = if (failed.isEmpty()) fetchedHeadSha else null
                    )
                }
                succeeded to failed
            }

            succeededItems.forEach { item ->
                workspaceFileChanges.tryEmit(
                    WorkspaceFileChangeEvent(
                        workspacePath = project.workspacePath,
                        relativePath = item.relativePath
                    )
                )
            }

            if (uiState.value.activeProject?.id == project.id) {
                onLoadWorkspaceFiles(project, false)
            }
            if (failedItems.isEmpty()) {
                uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            isApplyingPull = false,
                            isPullPreviewSheetVisible = false,
                            pullPreviewItems = emptyList(),
                            pullPreviewHeadSha = null,
                            pullPreviewError = null,
                            errorBanner = null,
                            isConflictBanner = false,
                            syncStatusLabel = "Pulled ${succeededItems.size} file(s) from ${current.github.currentBranch}"
                        ),
                        statusMessage = "Pulled ${succeededItems.size} file(s) · pre-pull checkpoint saved"
                    )
                }
            } else {
                val failedSummary = failedItems.take(3).joinToString(", ") { (item, _) -> item.relativePath }
                val moreSuffix = if (failedItems.size > 3) " (+${failedItems.size - 3} more)" else ""
                val errorMsg = "Failed to apply ${failedItems.size} file(s): $failedSummary$moreSuffix. Failed files were not marked as synced."
                uiState.update { current ->
                    if (current.activeProject?.id != project.id) return@update current
                    current.copy(
                        github = current.github.copy(
                            isApplyingPull = false,
                            pullPreviewItems = failedItems.map { it.first },
                            pullPreviewError = errorMsg,
                            errorBanner = errorMsg
                        ),
                        statusMessage = errorMsg
                    )
                }
            }
        }
    }

    /**
     * Builds a real [WriteApprovalData] diff payload comparing [GitSyncBaselineStore] vs local disk
     * for Added (`A`), Modified (`M`), and Deleted (`D`) working-tree entries.
     */
    suspend fun buildDiffReviewForFile(item: GitModifiedFileItem): WriteApprovalData? {
        val project = uiState.value.activeProject ?: return null
        val (beforeText, afterText) = withContext(Dispatchers.IO) {
            val baseline = GitSyncBaselineStore.loadBaselineFileContent(
                context = appContext,
                projectId = project.id,
                relativePath = item.relativePath
            )
            if (item.statusBadge == WorkingTreeChangeKind.DELETED.badge) {
                val baseText = baseline ?: return@withContext null
                baseText to ""
            } else {
                val current = suspendRunCatching {
                    workspaceFileManager.readFileText(project.workspacePath, item.relativePath)
                }.getOrNull() ?: return@withContext null
                (baseline ?: "") to current
            }
        } ?: return null

        val diff = UnifiedDiffEngine.generateDiff(beforeText, afterText)
        val summaryPrefix = when (item.statusBadge) {
            WorkingTreeChangeKind.ADDED.badge -> "Added in workspace"
            WorkingTreeChangeKind.DELETED.badge -> "Deleted from workspace"
            else -> "Working tree diff"
        }
        return WriteApprovalData(
            id = "git_diff_${item.relativePath}",
            filePath = item.relativePath,
            fileName = item.fileName,
            shortSummary = "$summaryPrefix · ${item.relativePath}",
            hunkLabel = diff.hunkCountLabel,
            beforeLines = diff.beforeLines,
            proposedLines = diff.proposedLines,
            unifiedLines = diff.unifiedLines,
            originalContent = beforeText,
            proposedContent = afterText,
            originalHash = diff.originalHash,
            explanation = "Real working tree diff against sync baseline on ${uiState.value.github.currentBranch}.",
            status = WriteGateStatus.ACCEPTED
        )
    }

    companion object {
        private const val PAGES_STATUS_POLL_INTERVAL_MS = 5_000L

        fun detectWebProjectPagesTarget(workspacePath: String?): WebProjectPagesTarget {
            val clean = workspacePath?.trim().orEmpty()
            if (clean.isEmpty()) return WebProjectPagesTarget(isWebProject = false, detectedPagesPath = "/")
            val rootDir = File(clean)
            if (!rootDir.isDirectory) return WebProjectPagesTarget(isWebProject = false, detectedPagesPath = "/")
            return when {
                File(rootDir, "index.html").isFile ->
                    WebProjectPagesTarget(isWebProject = true, detectedPagesPath = "/")
                File(rootDir, "docs/index.html").isFile ->
                    WebProjectPagesTarget(isWebProject = true, detectedPagesPath = "/docs")
                else ->
                    WebProjectPagesTarget(isWebProject = false, detectedPagesPath = "/")
            }
        }

        fun defaultPagesUrl(owner: String, repo: String): String {
            val cleanOwner = owner.trim().lowercase(Locale.US)
            val cleanRepo = repo.trim()
            return if (cleanRepo.equals("$cleanOwner.github.io", ignoreCase = true)) {
                "https://$cleanOwner.github.io/"
            } else {
                "https://$cleanOwner.github.io/$cleanRepo/"
            }
        }
    }
}
