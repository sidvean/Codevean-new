package com.sidvean.codevean.feature.projects

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sidvean.codevean.core.data.auth.AuthMode
import com.sidvean.codevean.core.data.auth.AuthOutcome
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.core.data.auth.GitHubTokenSource
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

class ProjectsViewModel(
    private val projectsRepository: ProjectsRepository,
    private val workspaceFileManager: WorkspaceFileManager,
    private val settingsRepository: SettingsRepository,
    private val secretVault: SecretVault,
    private val gitHubApiClient: GitHubApiClient,
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ProjectsUiState(
            account = AccountConnectionsState(
                byokKeystoreActive = true,
                hasStoredApiKey = secretVault.hasAnyAiApiKey(),
                byokProviderSummary = buildByokProviderSummary(AiProvider.GEMINI),
                isGitHubConnected = secretVault.hasGitHubToken(),
                gitHubTokenSource = secretVault.getGitHubTokenSource(),
                gitHubHealth = if (secretVault.hasGitHubToken()) {
                    GitHubConnectionHealth.UNKNOWN
                } else {
                    GitHubConnectionHealth.DISCONNECTED
                }
            )
        )
    )
    val uiState: StateFlow<ProjectsUiState> = _uiState.asStateFlow()

    private var observationJob: Job? = null
    private var lastSelectedAiProvider: AiProvider = AiProvider.GEMINI
    private val globalRepoSearchCoordinator = GlobalRepoSearchCoordinator(
        scope = viewModelScope,
        searchFn = { query, language, sortApiValue ->
            gitHubApiClient.searchPublicRepositories(
                query = query,
                language = language,
                sort = sortApiValue,
                perPage = 20,
                page = 1,
                onUnauthorized = { authRepository.reportGitHubAuthExpired() }
            )
        }
    )
    private val homeGitHubSearchCoordinator = GlobalRepoSearchCoordinator(
        scope = viewModelScope,
        searchFn = { query, language, sortApiValue ->
            gitHubApiClient.searchPublicRepositories(
                query = query,
                language = language,
                sort = sortApiValue,
                perPage = 20,
                page = 1,
                onUnauthorized = { authRepository.reportGitHubAuthExpired() }
            )
        }
    )

    init {
        observeProjects()
        observeAuthState()
        observeSecretVaultChanges()
        viewModelScope.launch {
            val hasToken = withContext(Dispatchers.IO) { secretVault.hasGitHubToken() }
            if (hasToken) {
                refreshGitHubAccountStatus()
            }
        }
    }

    private fun observeSecretVaultChanges() {
        viewModelScope.launch {
            secretVault.vaultChanges.collect {
                _uiState.update { state ->
                    state.copy(
                        account = state.account.copy(
                            hasStoredApiKey = secretVault.hasAnyAiApiKey(),
                            byokProviderSummary = buildByokProviderSummary(lastSelectedAiProvider)
                        )
                    )
                }
            }
        }
    }

    private fun buildByokProviderSummary(selectedProvider: AiProvider): String {
        fun hasCredential(provider: AiProvider): Boolean = when (provider) {
            AiProvider.GITHUB_MODELS -> secretVault.hasGitHubModelsCredential()
            else -> secretVault.hasSecret(provider.vaultKey)
        }
        if (hasCredential(selectedProvider)) {
            return if (selectedProvider == AiProvider.GITHUB_MODELS &&
                !secretVault.hasSecret(SecretVault.KEY_GITHUB_MODELS_TOKEN)
            ) {
                "${selectedProvider.shortLabel} · Connected"
            } else {
                "${selectedProvider.shortLabel} · Key saved"
            }
        }
        val otherConfigured = AiProvider.entries.firstOrNull { hasCredential(it) }
        return if (otherConfigured != null) {
            "${otherConfigured.shortLabel} · Key saved"
        } else {
            "No API key set"
        }
    }

    private fun observeAuthState() {
        viewModelScope.launch {
            authRepository.authState.collect { auth ->
                val signedIn = auth.mode as? AuthMode.SignedIn
                _uiState.update { state ->
                    val handleLabel = when {
                        auth.gitHubHealth == GitHubConnectionHealth.EXPIRED && !auth.gitHubUsername.isNullOrBlank() ->
                            "@${auth.gitHubUsername}"
                        auth.gitHubHealth == GitHubConnectionHealth.EXPIRED ->
                            "GitHub session expired"
                        !auth.gitHubUsername.isNullOrBlank() -> "@${auth.gitHubUsername}"
                        auth.isGitHubConnected -> state.account.gitHubHandle.takeIf { it.startsWith("@") }
                            ?: "GitHub connected"
                        else -> "Not connected"
                    }
                    state.copy(
                        account = state.account.copy(
                            authMode = auth.mode,
                            isSignedIn = signedIn != null,
                            primaryProvider = signedIn?.primaryProvider,
                            linkedProviders = signedIn?.linkedProviders ?: emptySet(),
                            displayName = signedIn?.displayName,
                            avatarUrl = signedIn?.avatarUrl,
                            accountEmail = signedIn?.email
                                ?: signedIn?.displayName
                                ?: "Offline local workspace",
                            isGitHubConnected = auth.isGitHubConnected,
                            gitHubHandle = handleLabel,
                            gitHubTokenSource = auth.gitHubTokenSource,
                            gitHubHealth = auth.gitHubHealth,
                            gitHubScopes = auth.gitHubScopes,
                            pendingCollisionEmail = auth.pendingCollisionEmail,
                            authorizedRepos = if (auth.isGitHubConnected && auth.gitHubHealth != GitHubConnectionHealth.EXPIRED) {
                                state.account.authorizedRepos
                            } else {
                                emptyList()
                            },
                            isAuthBusy = auth.isBusy,
                            isFirebaseAvailable = auth.isFirebaseAvailable,
                            authErrorMessage = auth.errorMessage
                        )
                    )
                }
            }
        }
    }

    fun observeProjects() {
        observationJob?.cancel()
        _uiState.update { it.copy(loadState = ProjectsLoadState.Loading) }

        observationJob = viewModelScope.launch {
            combine(
                projectsRepository.observeAllProjects(),
                projectsRepository.observeRecentProject(),
                settingsRepository.settingsFlow
            ) { allProjects, recentProject, settings ->
                Triple(allProjects, recentProject, settings)
            }
                .catch { throwable ->
                    _uiState.update {
                        it.copy(
                            loadState = ProjectsLoadState.Error(
                                message = throwable.message
                                    ?: "Unable to read local workspace database."
                            )
                        )
                    }
                }
                .collect { (allProjects, recentProject, settings) ->
                    val savedActiveId = settings.activeWorkspaceId
                    _uiState.update { current ->
                        val resolvedActiveId = savedActiveId
                            ?.takeIf { id -> allProjects.any { it.id == id } }
                            ?: recentProject?.id
                            ?: allProjects.firstOrNull()?.id

                        lastSelectedAiProvider = settings.selectedAiProvider
                        val updatedAccount = current.account.copy(
                            hasStoredApiKey = secretVault.hasAnyAiApiKey(),
                            byokProviderSummary = buildByokProviderSummary(settings.selectedAiProvider),
                            gitAuthorName = settings.gitAuthorName,
                            gitAuthorEmail = settings.gitAuthorEmail
                        )

                        if (allProjects.isEmpty()) {
                            current.copy(
                                loadState = ProjectsLoadState.Empty,
                                activeWorkspaceId = null,
                                account = updatedAccount
                            )
                        } else {
                            current.copy(
                                loadState = ProjectsLoadState.Content(
                                    recentProject = recentProject ?: allProjects.first(),
                                    workspaces = allProjects
                                ),
                                activeWorkspaceId = resolvedActiveId,
                                account = updatedAccount
                            )
                        }
                    }
                }
        }
    }

    fun toggleSearch(active: Boolean) {
        if (!active) {
            homeGitHubSearchCoordinator.cancel()
        }
        _uiState.update { state ->
            if (active) {
                state.copy(isSearchActive = true)
            } else {
                state.copy(
                    isSearchActive = false,
                    searchQuery = "",
                    searchScope = ProjectsSearchScope.LOCAL,
                    isSearchingHomeGitHub = false,
                    homeGitHubResults = emptyList(),
                    homeGitHubSearchError = null
                )
            }
        }
        if (active && secretVault.hasGitHubToken() && _uiState.value.account.authorizedRepos.isEmpty()) {
            refreshGitHubAccountStatus()
        }
    }

    fun onSearchScopeChanged(scope: ProjectsSearchScope) {
        var shouldSearch = false
        var queryToRun = ""
        var langToRun: String? = null
        var sortToRun = GitHubSearchSort.STARS
        _uiState.update { state ->
            if (state.searchScope == scope) return@update state
            if (scope == ProjectsSearchScope.GITHUB) {
                val trimmed = state.searchQuery.trim()
                if (trimmed.length >= 2) {
                    shouldSearch = true
                    queryToRun = trimmed
                    langToRun = state.homeGitHubLanguageFilter
                    sortToRun = state.homeGitHubSort
                }
                state.copy(
                    searchScope = scope,
                    homeGitHubSearchError = null
                )
            } else {
                state.copy(
                    searchScope = scope,
                    isSearchingHomeGitHub = false
                )
            }
        }
        if (scope == ProjectsSearchScope.LOCAL) {
            homeGitHubSearchCoordinator.cancel()
        } else {
            if (secretVault.hasGitHubToken() && _uiState.value.account.authorizedRepos.isEmpty()) {
                refreshGitHubAccountStatus()
            }
            if (shouldSearch) {
                triggerHomeGitHubSearch(
                    query = queryToRun,
                    language = langToRun,
                    sort = sortToRun,
                    immediate = true
                )
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        val trimmed = query.trim()
        var shouldSearchGitHub = false
        var langToRun: String? = null
        var sortToRun = GitHubSearchSort.STARS
        var cancelGitHub = false
        _uiState.update { state ->
            if (state.searchScope == ProjectsSearchScope.GITHUB) {
                langToRun = state.homeGitHubLanguageFilter
                sortToRun = state.homeGitHubSort
                if (trimmed.length < 2) {
                    cancelGitHub = true
                    state.copy(
                        searchQuery = query,
                        isSearchingHomeGitHub = false,
                        homeGitHubResults = emptyList(),
                        homeGitHubSearchError = null
                    )
                } else {
                    shouldSearchGitHub = true
                    state.copy(
                        searchQuery = query,
                        homeGitHubSearchError = null
                    )
                }
            } else {
                state.copy(searchQuery = query)
            }
        }
        if (cancelGitHub) {
            homeGitHubSearchCoordinator.cancel()
        } else if (shouldSearchGitHub) {
            triggerHomeGitHubSearch(
                query = trimmed,
                language = langToRun,
                sort = sortToRun,
                immediate = false
            )
        }
    }

    fun onHomeGitHubLanguageFilterChanged(language: String?) {
        var queryToRun = ""
        var sortToRun = GitHubSearchSort.STARS
        _uiState.update { state ->
            queryToRun = state.searchQuery.trim()
            sortToRun = state.homeGitHubSort
            state.copy(
                homeGitHubLanguageFilter = language,
                homeGitHubSearchError = null
            )
        }
        if (_uiState.value.searchScope == ProjectsSearchScope.GITHUB && queryToRun.length >= 2) {
            triggerHomeGitHubSearch(
                query = queryToRun,
                language = language,
                sort = sortToRun,
                immediate = true
            )
        }
    }

    fun onHomeGitHubSortChanged(sort: GitHubSearchSort) {
        var queryToRun = ""
        var langToRun: String? = null
        _uiState.update { state ->
            queryToRun = state.searchQuery.trim()
            langToRun = state.homeGitHubLanguageFilter
            state.copy(
                homeGitHubSort = sort,
                homeGitHubSearchError = null
            )
        }
        if (_uiState.value.searchScope == ProjectsSearchScope.GITHUB && queryToRun.length >= 2) {
            triggerHomeGitHubSearch(
                query = queryToRun,
                language = langToRun,
                sort = sort,
                immediate = true
            )
        }
    }

    fun onRetryHomeGitHubSearch() {
        val state = _uiState.value
        val trimmed = state.searchQuery.trim()
        if (trimmed.length < 2) return
        triggerHomeGitHubSearch(
            query = trimmed,
            language = state.homeGitHubLanguageFilter,
            sort = state.homeGitHubSort,
            immediate = true
        )
    }

    fun onSelectHomeGitHubRepo(repo: GitHubRepoDto) {
        val resolvedBranch = repo.defaultBranch.trim().ifEmpty { "main" }
        val warningMessage = if (repo.size > LARGE_REPO_WARNING_KB) {
            "Large repository (~${repo.size / 1024} MB) — cloning may take extra time and storage on mobile."
        } else {
            null
        }
        globalRepoSearchCoordinator.cancel()
        _uiState.update { state ->
            state.copy(
                activeSheet = ProjectsSheetState.CloneGitHubRepo(
                    repositoryInput = repo.fullName,
                    selectedBranch = resolvedBranch,
                    availableBranches = listOf(resolvedBranch, "main", "develop").distinct(),
                    workspacePath = workspaceFileManager.previewWorkspacePath(repo.name),
                    validationError = null,
                    infoMessage = warningMessage,
                    searchMode = GitHubSearchMode.ALL_GITHUB,
                    globalQuery = state.searchQuery.trim(),
                    selectedLanguageFilter = state.homeGitHubLanguageFilter,
                    selectedSort = state.homeGitHubSort,
                    globalResults = state.homeGitHubResults
                )
            )
        }
    }

    fun onQuickCloneHomeGitHubRepo(repo: GitHubRepoDto) {
        onSelectHomeGitHubRepo(repo)
        submitCloneRepository()
    }

    fun onSelectHomeAuthorizedRepo(repo: AuthorizedGitHubRepo) {
        val resolvedBranch = repo.defaultBranch.trim().ifEmpty { "main" }
        globalRepoSearchCoordinator.cancel()
        _uiState.update { state ->
            state.copy(
                activeSheet = ProjectsSheetState.CloneGitHubRepo(
                    repositoryInput = repo.slug,
                    selectedBranch = resolvedBranch,
                    availableBranches = repo.branches.ifEmpty { listOf(resolvedBranch, "main") },
                    workspacePath = workspaceFileManager.previewWorkspacePath(repo.defaultDirectoryName),
                    validationError = null,
                    infoMessage = null,
                    searchMode = GitHubSearchMode.MY_REPOS
                )
            )
        }
    }

    fun onQuickCloneHomeAuthorizedRepo(repo: AuthorizedGitHubRepo) {
        onSelectHomeAuthorizedRepo(repo)
        submitCloneRepository()
    }

    private fun triggerHomeGitHubSearch(
        query: String,
        language: String?,
        sort: GitHubSearchSort,
        immediate: Boolean
    ) {
        homeGitHubSearchCoordinator.schedule(
            query = query,
            language = language,
            sortApiValue = sort.apiValue,
            immediate = immediate,
            onStart = {
                _uiState.update { state ->
                    if (!state.isSearchActive || state.searchScope != ProjectsSearchScope.GITHUB) {
                        return@update state
                    }
                    state.copy(
                        isSearchingHomeGitHub = true,
                        homeGitHubSearchError = null
                    )
                }
            },
            onResult = { result ->
                _uiState.update { state ->
                    if (!state.isSearchActive || state.searchScope != ProjectsSearchScope.GITHUB) {
                        return@update state.copy(isSearchingHomeGitHub = false)
                    }
                    result.fold(
                        onSuccess = { repos ->
                            state.copy(
                                isSearchingHomeGitHub = false,
                                homeGitHubResults = repos,
                                homeGitHubSearchError = null
                            )
                        },
                        onFailure = { err ->
                            val friendlyMessage = (err as? GitHubApiException)?.userMessage
                                ?: err.message?.takeIf { it.isNotBlank() }
                                ?: "Unable to search GitHub right now."
                            state.copy(
                                isSearchingHomeGitHub = false,
                                homeGitHubSearchError = friendlyMessage
                            )
                        }
                    )
                }
            }
        )
    }

    fun openWorkspace(projectId: String) {
        selectWorkspace(projectId)
    }

    fun selectWorkspace(projectId: String) {
        viewModelScope.launch {
            runCatching {
                projectsRepository.markProjectOpened(projectId)
                settingsRepository.setActiveWorkspaceId(projectId)
            }.onFailure { error ->
                _uiState.update {
                    it.copy(snackbarMessage = error.message ?: "Could not open workspace.")
                }
            }
        }
    }

    fun consumePendingOpenWorkspace() {
        _uiState.update { it.copy(pendingOpenWorkspaceId = null) }
    }

    // --- Modal sheet triggers ---

    fun openAccountConnectionsSheet() {
        authRepository.clearError()
        _uiState.update { state ->
            state.copy(
                account = state.account.copy(
                    hasStoredApiKey = secretVault.hasAnyAiApiKey(),
                    byokProviderSummary = buildByokProviderSummary(lastSelectedAiProvider),
                    isGitHubConnected = secretVault.hasGitHubToken(),
                    gitHubTokenSource = secretVault.getGitHubTokenSource()
                ),
                activeSheet = ProjectsSheetState.AccountConnections
            )
        }
        refreshGitHubAccountStatus()
    }

    fun openCreateProjectSheet(initialTemplate: LanguageTemplate = LanguageTemplate.KOTLIN_ANDROID) {
        val defaultName = when (initialTemplate) {
            LanguageTemplate.KOTLIN_ANDROID -> "Nimbus Notes"
            LanguageTemplate.PYTHON -> "Pulse Script"
            LanguageTemplate.C -> "Kernel Lab"
            LanguageTemplate.WEB -> "Studio Web"
        }
        _uiState.update {
            it.copy(
                activeSheet = ProjectsSheetState.CreateLocalProject(
                    selectedTemplate = initialTemplate,
                    projectName = defaultName,
                    workspacePath = workspaceFileManager.previewWorkspacePath(defaultName)
                )
            )
        }
    }

    fun openCloneRepoSheet() {
        globalRepoSearchCoordinator.cancel()
        val defaultSearchMode = if (secretVault.hasGitHubToken() || _uiState.value.account.isGitHubConnected) {
            GitHubSearchMode.MY_REPOS
        } else {
            GitHubSearchMode.ALL_GITHUB
        }
        _uiState.update {
            it.copy(
                activeSheet = ProjectsSheetState.CloneGitHubRepo(
                    repositoryInput = "",
                    selectedBranch = "main",
                    availableBranches = listOf("main", "develop"),
                    workspacePath = workspaceFileManager.previewWorkspacePath("cloned-repo"),
                    searchMode = defaultSearchMode
                )
            )
        }
        refreshGitHubAccountStatus()
    }

    private fun refreshGitHubAccountStatus() {
        viewModelScope.launch {
            val hasToken = secretVault.hasGitHubToken()
            if (!hasToken) {
                authRepository.syncGitHubConnectionState(
                    health = GitHubConnectionHealth.DISCONNECTED,
                    scopes = emptySet()
                )
                _uiState.update { state ->
                    state.copy(
                        account = state.account.copy(
                            isGitHubConnected = false,
                            gitHubHandle = "Not connected",
                            gitHubTokenSource = GitHubTokenSource.NONE,
                            gitHubHealth = GitHubConnectionHealth.DISCONNECTED,
                            gitHubScopes = emptySet(),
                            authorizedRepos = emptyList()
                        )
                    )
                }
                return@launch
            }
            val userResult = gitHubApiClient.getAuthenticatedUser()
            val user = userResult.getOrNull()
            val failure = userResult.exceptionOrNull()
            val apiError = failure as? GitHubApiException
            val isUnauthorized401 = apiError is GitHubApiException.Unauthorized && apiError.httpCode == 401
            val isOffline = apiError is GitHubApiException.NetworkFailure

            when {
                user != null -> {
                    authRepository.syncGitHubConnectionState(
                        usernameHint = user.login,
                        health = GitHubConnectionHealth.VALID,
                        scopes = user.scopes
                    )
                }
                isUnauthorized401 -> {
                    authRepository.reportGitHubAuthExpired()
                }
                isOffline -> {
                    authRepository.syncGitHubConnectionState(
                        health = GitHubConnectionHealth.OFFLINE
                    )
                }
                else -> {
                    authRepository.syncGitHubConnectionState(
                        health = GitHubConnectionHealth.UNKNOWN
                    )
                }
            }

            val repos = if (isUnauthorized401 || isOffline) {
                emptyList()
            } else {
                gitHubApiClient.listUserRepos().getOrDefault(emptyList())
            }
            val mappedRepos = repos.map { dto ->
                val template = when (dto.language?.lowercase()) {
                    "python" -> LanguageTemplate.PYTHON
                    "c", "c++" -> LanguageTemplate.C
                    "html", "javascript", "typescript", "css" -> LanguageTemplate.WEB
                    else -> LanguageTemplate.KOTLIN_ANDROID
                }
                AuthorizedGitHubRepo(
                    displaySlug = dto.fullName,
                    slug = dto.fullName,
                    defaultBranch = dto.defaultBranch,
                    branches = listOf(dto.defaultBranch, "main", "develop").distinct(),
                    defaultDirectoryName = dto.name,
                    template = template
                )
            }
            _uiState.update { state ->
                state.copy(
                    account = state.account.copy(
                        authorizedRepos = mappedRepos
                    )
                )
            }
        }
    }

    fun dismissSheet() {
        globalRepoSearchCoordinator.cancel()
        _uiState.update { it.copy(activeSheet = ProjectsSheetState.None) }
    }

    // --- Account & connections sheet events ---

    fun signInWithGitHub(activity: Activity) {
        viewModelScope.launch {
            when (val outcome = authRepository.signInWithGitHub(activity)) {
                is AuthOutcome.Success -> {
                    refreshGitHubAccountStatus()
                    val handle = authRepository.authState.value.gitHubUsername
                    _uiState.update { state ->
                        state.copy(
                            snackbarMessage = if (!handle.isNullOrBlank()) {
                                "Signed in as @$handle · Repos, Actions & Codespaces ready."
                            } else {
                                "Signed in with GitHub."
                            }
                        )
                    }
                }
                is AuthOutcome.Canceled -> {
                    _uiState.update { state ->
                        state.copy(account = state.account.copy(isAuthBusy = false, authErrorMessage = null))
                    }
                }
                is AuthOutcome.Failure -> {
                    val msg = authRepository.authState.value.errorMessage ?: outcome.message
                    _uiState.update { state ->
                        state.copy(
                            account = state.account.copy(authErrorMessage = msg),
                            snackbarMessage = msg
                        )
                    }
                }
            }
        }
    }

    fun signInWithGoogle(activity: Activity) {
        viewModelScope.launch {
            when (val outcome = authRepository.signInWithGoogle(activity)) {
                is AuthOutcome.Success -> {
                    val signedIn = outcome.value
                    val label = signedIn.email ?: signedIn.displayName ?: "Google account"
                    _uiState.update { state ->
                        state.copy(snackbarMessage = "Signed in as $label.")
                    }
                }
                is AuthOutcome.Canceled -> {
                    _uiState.update { state ->
                        state.copy(account = state.account.copy(isAuthBusy = false, authErrorMessage = null))
                    }
                }
                is AuthOutcome.Failure -> {
                    val msg = authRepository.authState.value.errorMessage ?: outcome.message
                    _uiState.update { state ->
                        state.copy(
                            account = state.account.copy(authErrorMessage = msg),
                            snackbarMessage = msg
                        )
                    }
                }
            }
        }
    }

    fun linkGitHubAccount(activity: Activity) {
        viewModelScope.launch {
            when (val outcome = authRepository.linkGitHubToCurrentAccount(activity)) {
                is AuthOutcome.Success -> {
                    val handle = outcome.value
                    refreshGitHubAccountStatus()
                    _uiState.update { state ->
                        state.copy(
                            snackbarMessage = if (!handle.isNullOrBlank()) {
                                "Connected GitHub (@$handle) · Repos, Actions & Codespaces ready."
                            } else {
                                "GitHub account connected."
                            }
                        )
                    }
                }
                is AuthOutcome.Canceled -> {
                    _uiState.update { state ->
                        state.copy(account = state.account.copy(isAuthBusy = false, authErrorMessage = null))
                    }
                }
                is AuthOutcome.Failure -> {
                    val msg = authRepository.authState.value.errorMessage ?: outcome.message
                    _uiState.update { state ->
                        state.copy(
                            account = state.account.copy(authErrorMessage = msg),
                            snackbarMessage = msg
                        )
                    }
                }
            }
        }
    }

    fun reportAuthError(message: String) {
        authRepository.reportError(message)
        _uiState.update { state ->
            state.copy(
                account = state.account.copy(authErrorMessage = message),
                snackbarMessage = message
            )
        }
    }

    fun signOut(clearManualPat: Boolean = false) {
        viewModelScope.launch {
            val hadPat = secretVault.getGitHubTokenSource() == GitHubTokenSource.PAT
            authRepository.signOut(clearManualPat = clearManualPat)
            val message = when {
                hadPat && !clearManualPat ->
                    "Signed out. Local workspaces, BYOK keys, and your GitHub PAT remain on device."
                else ->
                    "Signed out. Local workspaces and BYOK keys remain on device."
            }
            _uiState.update { state ->
                state.copy(snackbarMessage = message)
            }
        }
    }

    fun toggleGitHubConnection() {
        val hasToken = secretVault.hasGitHubToken()
        if (hasToken) {
            viewModelScope.launch {
                secretVault.clearGitHubToken()
                authRepository.syncGitHubConnectionState()
                refreshGitHubAccountStatus()
                _uiState.update { state ->
                    state.copy(snackbarMessage = "Disconnected GitHub token from Android Keystore.")
                }
            }
        } else {
            _uiState.update { state ->
                state.copy(
                    snackbarMessage = "Sign in with GitHub or add a Fine-Grained PAT in Tools -> GitHub & builds."
                )
            }
        }
    }

    fun saveGitAuthorIdentity(name: String, email: String) {
        viewModelScope.launch {
            settingsRepository.setGitAuthorIdentity(name = name, email = email)
            _uiState.update { state ->
                state.copy(snackbarMessage = "Saved Git commit identity on device.")
            }
        }
    }

    // --- Create local project sheet events ---

    fun onTemplateSelected(template: LanguageTemplate) {
        _uiState.update { state ->
            val sheet = state.activeSheet as? ProjectsSheetState.CreateLocalProject
                ?: return@update state
            state.copy(activeSheet = sheet.copy(selectedTemplate = template))
        }
    }

    fun onCreateProjectNameChanged(name: String) {
        _uiState.update { state ->
            val sheet = state.activeSheet as? ProjectsSheetState.CreateLocalProject
                ?: return@update state
            state.copy(
                activeSheet = sheet.copy(
                    projectName = name,
                    workspacePath = workspaceFileManager.previewWorkspacePath(name),
                    validationError = null
                )
            )
        }
    }

    fun submitCreateLocalProject() {
        var nameToCreate: String? = null
        var templateToCreate: LanguageTemplate? = null
        _uiState.update { state ->
            val currentSheet = state.activeSheet as? ProjectsSheetState.CreateLocalProject
                ?: return@update state
            if (currentSheet.isCreating) return@update state
            val trimmed = currentSheet.projectName.trim()
            if (trimmed.isEmpty()) {
                return@update state.copy(
                    activeSheet = currentSheet.copy(validationError = "Enter a project name.")
                )
            }
            nameToCreate = trimmed
            templateToCreate = currentSheet.selectedTemplate
            state.copy(
                activeSheet = currentSheet.copy(
                    isCreating = true,
                    validationError = null
                )
            )
        }
        val name = nameToCreate ?: return
        val selectedTemplate = templateToCreate ?: return

        viewModelScope.launch {
            runCatching {
                val created = projectsRepository.createLocalProject(
                    name = name,
                    template = selectedTemplate
                )
                settingsRepository.setActiveWorkspaceId(created.id)
                created
            }.onSuccess { created ->
                _uiState.update { state ->
                    state.copy(
                        activeWorkspaceId = created.id,
                        pendingOpenWorkspaceId = created.id,
                        activeSheet = ProjectsSheetState.None,
                        snackbarMessage = "Created ${created.name} on disk"
                    )
                }
            }.onFailure { throwable ->
                _uiState.update { state ->
                    val currentSheet = state.activeSheet as? ProjectsSheetState.CreateLocalProject
                    state.copy(
                        activeSheet = currentSheet?.copy(
                            isCreating = false,
                            validationError = throwable.message
                                ?: "Failed to create workspace files."
                        ) ?: ProjectsSheetState.None
                    )
                }
            }
        }
    }

    // --- Clone GitHub repo sheet events (live GitHub zipball download) ---

    fun onCloneRepositoryInputChanged(input: String) {
        _uiState.update { state ->
            val sheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                ?: return@update state
            val folderSeed = when (val parsed = validateGitHubRepoInput(input)) {
                is GitHubUrlValidationResult.Valid -> parsed.repo
                is GitHubUrlValidationResult.Invalid -> input.substringAfterLast('/', input)
            }
            val matchedRepo = state.account.authorizedRepos.firstOrNull {
                it.slug.equals(input.trim(), ignoreCase = true)
            }
            state.copy(
                activeSheet = sheet.copy(
                    repositoryInput = input,
                    selectedBranch = matchedRepo?.defaultBranch ?: sheet.selectedBranch,
                    availableBranches = matchedRepo?.branches ?: sheet.availableBranches,
                    workspacePath = workspaceFileManager.previewWorkspacePath(folderSeed),
                    validationError = null,
                    infoMessage = null
                )
            )
        }
    }

    fun onCloneBranchSelected(branch: String) {
        _uiState.update { state ->
            val sheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                ?: return@update state
            state.copy(activeSheet = sheet.copy(selectedBranch = branch))
        }
    }

    fun onCloneSearchModeChanged(mode: GitHubSearchMode) {
        var shouldSearchImmediately = false
        var queryToRun = ""
        var langToRun: String? = null
        var sortToRun = GitHubSearchSort.STARS
        _uiState.update { state ->
            val sheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                ?: return@update state
            if (sheet.searchMode == mode) return@update state
            if (mode == GitHubSearchMode.ALL_GITHUB &&
                sheet.globalQuery.trim().length >= 2 &&
                sheet.globalResults.isEmpty() &&
                !sheet.isSearchingGlobal
            ) {
                shouldSearchImmediately = true
                queryToRun = sheet.globalQuery
                langToRun = sheet.selectedLanguageFilter
                sortToRun = sheet.selectedSort
            }
            state.copy(activeSheet = sheet.copy(searchMode = mode))
        }
        if (shouldSearchImmediately) {
            triggerGlobalRepoSearch(
                query = queryToRun,
                language = langToRun,
                sort = sortToRun,
                immediate = true
            )
        }
    }

    fun onGlobalSearchQueryChanged(query: String) {
        var langToRun: String? = null
        var sortToRun = GitHubSearchSort.STARS
        var hasSheet = false
        val trimmed = query.trim()
        _uiState.update { state ->
            val sheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                ?: return@update state
            hasSheet = true
            langToRun = sheet.selectedLanguageFilter
            sortToRun = sheet.selectedSort
            if (trimmed.length < 2) {
                state.copy(
                    activeSheet = sheet.copy(
                        globalQuery = query,
                        isSearchingGlobal = false,
                        globalResults = emptyList(),
                        globalSearchError = null
                    )
                )
            } else {
                state.copy(
                    activeSheet = sheet.copy(
                        globalQuery = query,
                        globalSearchError = null
                    )
                )
            }
        }
        if (!hasSheet) return
        if (trimmed.length < 2) {
            globalRepoSearchCoordinator.cancel()
        } else {
            triggerGlobalRepoSearch(
                query = trimmed,
                language = langToRun,
                sort = sortToRun,
                immediate = false
            )
        }
    }

    fun onGlobalLanguageFilterChanged(language: String?) {
        var queryToRun = ""
        var sortToRun = GitHubSearchSort.STARS
        var hasSheet = false
        _uiState.update { state ->
            val sheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                ?: return@update state
            hasSheet = true
            queryToRun = sheet.globalQuery.trim()
            sortToRun = sheet.selectedSort
            state.copy(
                activeSheet = sheet.copy(
                    selectedLanguageFilter = language,
                    globalSearchError = null
                )
            )
        }
        if (hasSheet && queryToRun.length >= 2) {
            triggerGlobalRepoSearch(
                query = queryToRun,
                language = language,
                sort = sortToRun,
                immediate = true
            )
        }
    }

    fun onGlobalSortChanged(sort: GitHubSearchSort) {
        var queryToRun = ""
        var langToRun: String? = null
        var hasSheet = false
        _uiState.update { state ->
            val sheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                ?: return@update state
            hasSheet = true
            queryToRun = sheet.globalQuery.trim()
            langToRun = sheet.selectedLanguageFilter
            state.copy(
                activeSheet = sheet.copy(
                    selectedSort = sort,
                    globalSearchError = null
                )
            )
        }
        if (hasSheet && queryToRun.length >= 2) {
            triggerGlobalRepoSearch(
                query = queryToRun,
                language = langToRun,
                sort = sort,
                immediate = true
            )
        }
    }

    fun onRetryGlobalSearch() {
        val sheet = _uiState.value.activeSheet as? ProjectsSheetState.CloneGitHubRepo ?: return
        val trimmed = sheet.globalQuery.trim()
        if (trimmed.length < 2) return
        triggerGlobalRepoSearch(
            query = trimmed,
            language = sheet.selectedLanguageFilter,
            sort = sheet.selectedSort,
            immediate = true
        )
    }

    fun onSelectGlobalSearchRepo(repo: GitHubRepoDto) {
        val resolvedBranch = repo.defaultBranch.trim().ifEmpty { "main" }
        val warningMessage = if (repo.size > LARGE_REPO_WARNING_KB) {
            "Large repository (~${repo.size / 1024} MB) — cloning may take extra time and storage on mobile."
        } else {
            null
        }
        _uiState.update { state ->
            val sheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                ?: return@update state
            state.copy(
                activeSheet = sheet.copy(
                    repositoryInput = repo.fullName,
                    selectedBranch = resolvedBranch,
                    availableBranches = listOf(resolvedBranch, "main", "develop").distinct(),
                    workspacePath = workspaceFileManager.previewWorkspacePath(repo.name),
                    validationError = null,
                    infoMessage = warningMessage
                )
            )
        }
    }

    fun onQuickCloneGlobalSearchRepo(repo: GitHubRepoDto) {
        onSelectGlobalSearchRepo(repo)
        submitCloneRepository()
    }

    private fun triggerGlobalRepoSearch(
        query: String,
        language: String?,
        sort: GitHubSearchSort,
        immediate: Boolean
    ) {
        globalRepoSearchCoordinator.schedule(
            query = query,
            language = language,
            sortApiValue = sort.apiValue,
            immediate = immediate,
            onStart = {
                _uiState.update { state ->
                    val sheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                        ?: return@update state
                    state.copy(
                        activeSheet = sheet.copy(
                            isSearchingGlobal = true,
                            globalSearchError = null
                        )
                    )
                }
            },
            onResult = { result ->
                _uiState.update { state ->
                    val sheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                        ?: return@update state
                    result.fold(
                        onSuccess = { repos ->
                            state.copy(
                                activeSheet = sheet.copy(
                                    isSearchingGlobal = false,
                                    globalResults = repos,
                                    globalSearchError = null
                                )
                            )
                        },
                        onFailure = { err ->
                            val friendlyMessage = (err as? GitHubApiException)?.userMessage
                                ?: err.message?.takeIf { it.isNotBlank() }
                                ?: "Unable to search GitHub right now."
                            state.copy(
                                activeSheet = sheet.copy(
                                    isSearchingGlobal = false,
                                    globalSearchError = friendlyMessage
                                )
                            )
                        }
                    )
                }
            }
        )
    }

    companion object {
        internal const val LARGE_REPO_WARNING_KB = 100_000
    }

    fun submitCloneRepository() {
        var validatedTarget: GitHubUrlValidationResult.Valid? = null
        var branchToClone: String? = null
        _uiState.update { state ->
            val currentSheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                ?: return@update state
            if (currentSheet.isCloning) return@update state
            when (val validation = validateGitHubRepoInput(currentSheet.repositoryInput)) {
                is GitHubUrlValidationResult.Invalid -> {
                    state.copy(
                        activeSheet = currentSheet.copy(
                            validationError = validation.reason,
                            infoMessage = null
                        )
                    )
                }
                is GitHubUrlValidationResult.Valid -> {
                    validatedTarget = validation
                    branchToClone = currentSheet.selectedBranch
                    state.copy(
                        activeSheet = currentSheet.copy(
                            isCloning = true,
                            validationError = null,
                            infoMessage = "Downloading ${validation.slug} (${currentSheet.selectedBranch}) from GitHub…"
                        )
                    )
                }
            }
        }
        val validation = validatedTarget ?: return
        val selectedBranch = branchToClone ?: return

        viewModelScope.launch {
            val destDir = withContext(Dispatchers.IO) {
                workspaceFileManager.allocateWorkspaceDirectory(validation.repo)
            }
            val cloneResult = gitHubApiClient.downloadRepoZipball(
                owner = validation.owner,
                repo = validation.repo,
                branch = selectedBranch,
                destDir = destDir
            )

            cloneResult.fold(
                onSuccess = { extracted ->
                    runCatching {
                        val template = LanguageTemplate.fromId(extracted.detectedTemplateHint)
                        val project = projectsRepository.registerClonedGitHubProject(
                            name = validation.repo,
                            owner = validation.owner,
                            repo = validation.repo,
                            branch = selectedBranch,
                            template = template,
                            workspaceDir = destDir
                        )
                        val headSha = runCatching {
                            gitHubApiClient.fetchBranchHeadSha(
                                owner = validation.owner,
                                repo = validation.repo,
                                branch = selectedBranch
                            ).getOrNull()
                        }.getOrNull()
                        GitSyncBaselineStore.recordWorkspaceBaseline(
                            filesDir = workspaceFileManager.appFilesDir,
                            projectId = project.id,
                            workspacePath = project.workspacePath,
                            workspaceFileManager = workspaceFileManager,
                            headSha = headSha
                        )
                        settingsRepository.setActiveWorkspaceId(project.id)
                        project
                    }.onSuccess { project ->
                        _uiState.update { state ->
                            state.copy(
                                isSearchActive = false,
                                searchQuery = "",
                                searchScope = ProjectsSearchScope.LOCAL,
                                isSearchingHomeGitHub = false,
                                homeGitHubResults = emptyList(),
                                homeGitHubSearchError = null,
                                activeWorkspaceId = project.id,
                                pendingOpenWorkspaceId = project.id,
                                activeSheet = ProjectsSheetState.None,
                                snackbarMessage = "Cloned ${validation.slug} (${extracted.filesExtracted} files)"
                            )
                        }
                    }.onFailure { err ->
                        withContext(Dispatchers.IO) {
                            runCatching { destDir.deleteRecursively() }
                        }
                        val msg = err.message ?: "Failed to register cloned workspace."
                        _uiState.update { state ->
                            val currentSheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                            state.copy(
                                activeSheet = currentSheet?.copy(
                                    isCloning = false,
                                    validationError = msg,
                                    infoMessage = null
                                ) ?: ProjectsSheetState.None
                            )
                        }
                    }
                },
                onFailure = { err ->
                    withContext(Dispatchers.IO) {
                        runCatching { destDir.deleteRecursively() }
                    }
                    val msg = (err as? GitHubApiException)?.userMessage
                        ?: err.message
                        ?: "Unable to clone repository from GitHub."
                    _uiState.update { state ->
                        val currentSheet = state.activeSheet as? ProjectsSheetState.CloneGitHubRepo
                        state.copy(
                            activeSheet = currentSheet?.copy(
                                isCloning = false,
                                validationError = msg,
                                infoMessage = null
                            ) ?: ProjectsSheetState.None
                        )
                    }
                }
            )
        }
    }

    // --- Delete & ZIP Export actions ---

    fun requestDeleteWorkspace(project: WorkspaceProject) {
        _uiState.update { it.copy(pendingDeleteProject = project) }
    }

    fun cancelDeleteWorkspace() {
        _uiState.update { it.copy(pendingDeleteProject = null) }
    }

    fun confirmDeleteWorkspace() {
        val target = _uiState.value.pendingDeleteProject ?: return
        _uiState.update { it.copy(pendingDeleteProject = null) }

        viewModelScope.launch {
            runCatching {
                projectsRepository.deleteProject(target)
                if (_uiState.value.activeWorkspaceId == target.id) {
                    settingsRepository.setActiveWorkspaceId(null)
                }
            }.onSuccess {
                _uiState.update {
                    it.copy(snackbarMessage = "Deleted ${target.name}")
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(snackbarMessage = error.message ?: "Failed to delete workspace.")
                }
            }
        }
    }

    fun requestExportWorkspaceZip(project: WorkspaceProject) {
        _uiState.update { it.copy(pendingExportProject = project) }
    }

    fun clearPendingExport() {
        _uiState.update { it.copy(pendingExportProject = null) }
    }

    fun suggestedZipFileName(project: WorkspaceProject): String =
        "${workspaceFileManager.sanitizeProjectFolderName(project.name)}.zip"

    fun exportWorkspaceToStream(
        project: WorkspaceProject,
        outputStream: OutputStream
    ) {
        _uiState.update { it.copy(pendingExportProject = null) }
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    outputStream.use { stream ->
                        projectsRepository.exportProjectToZip(project, stream)
                    }
                }
            }.onSuccess { fileCount ->
                _uiState.update {
                    it.copy(
                        snackbarMessage = "Exported ${project.name}.zip ($fileCount files)"
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        snackbarMessage = error.message ?: "Failed to export workspace ZIP."
                    )
                }
            }
        }
    }

    fun renameWorkspace(project: WorkspaceProject, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(snackbarMessage = "Project name cannot be empty.") }
            return
        }
        viewModelScope.launch {
            runCatching {
                projectsRepository.renameProject(project.id, trimmed)
            }.onSuccess {
                _uiState.update {
                    it.copy(snackbarMessage = "Renamed to $trimmed")
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(snackbarMessage = error.message ?: "Failed to rename workspace.")
                }
            }
        }
    }

    fun duplicateWorkspace(project: WorkspaceProject) {
        viewModelScope.launch {
            runCatching {
                val copy = projectsRepository.duplicateProject(project)
                settingsRepository.setActiveWorkspaceId(copy.id)
                copy
            }.onSuccess { copy ->
                _uiState.update {
                    it.copy(
                        activeWorkspaceId = copy.id,
                        snackbarMessage = "Duplicated as ${copy.name}"
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(snackbarMessage = error.message ?: "Failed to duplicate workspace.")
                }
            }
        }
    }

    fun importWorkspaceFromZipStream(
        displayName: String,
        inputStream: InputStream
    ) {
        viewModelScope.launch {
            runCatching {
                inputStream.use { stream ->
                    projectsRepository.importProjectFromZip(displayName, stream)
                }
            }.onSuccess { imported ->
                settingsRepository.setActiveWorkspaceId(imported.id)
                _uiState.update {
                    it.copy(
                        activeWorkspaceId = imported.id,
                        pendingOpenWorkspaceId = imported.id,
                        snackbarMessage = "Imported ${imported.name} from ZIP archive"
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        snackbarMessage = error.message ?: "Failed to import workspace ZIP."
                    )
                }
            }
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    class Factory(
        private val projectsRepository: ProjectsRepository,
        private val workspaceFileManager: WorkspaceFileManager,
        private val settingsRepository: SettingsRepository,
        private val secretVault: SecretVault,
        private val gitHubApiClient: GitHubApiClient,
        private val authRepository: AuthRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(ProjectsViewModel::class.java)) {
                return ProjectsViewModel(
                    projectsRepository = projectsRepository,
                    workspaceFileManager = workspaceFileManager,
                    settingsRepository = settingsRepository,
                    secretVault = secretVault,
                    gitHubApiClient = gitHubApiClient,
                    authRepository = authRepository
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}

internal class GlobalRepoSearchCoordinator(
    private val scope: CoroutineScope,
    private val searchFn: suspend (query: String, language: String?, sortApiValue: String) -> Result<List<GitHubRepoDto>>,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS
) {
    private var searchJob: Job? = null

    fun schedule(
        query: String,
        language: String?,
        sortApiValue: String,
        immediate: Boolean,
        onStart: () -> Unit,
        onResult: (Result<List<GitHubRepoDto>>) -> Unit
    ) {
        searchJob?.cancel()
        searchJob = scope.launch {
            if (!immediate && debounceMs > 0L) {
                delay(debounceMs)
            }
            onStart()
            val result = searchFn(query, language, sortApiValue)
            onResult(result)
        }
    }

    fun cancel() {
        searchJob?.cancel()
        searchJob = null
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 450L
    }
}
