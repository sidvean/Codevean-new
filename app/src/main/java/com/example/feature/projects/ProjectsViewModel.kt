package com.example.feature.projects

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.data.auth.AuthMode
import com.example.core.data.auth.AuthRepository
import com.example.core.data.preferences.SettingsRepository
import com.example.core.data.remote.GitHubApiClient
import com.example.core.data.remote.GitHubApiException
import com.example.core.data.security.SecretVault
import com.example.core.data.workspace.WorkspaceFileManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
                isGitHubConnected = secretVault.hasGitHubToken()
            )
        )
    )
    val uiState: StateFlow<ProjectsUiState> = _uiState.asStateFlow()

    private var observationJob: Job? = null

    init {
        observeProjects()
        observeAuthState()
        if (secretVault.hasGitHubToken()) {
            refreshGitHubAccountStatus()
        }
    }

    private fun observeAuthState() {
        viewModelScope.launch {
            authRepository.authState.collect { auth ->
                val signedIn = auth.mode as? AuthMode.SignedIn
                _uiState.update { state ->
                    val handleLabel = when {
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
                            displayName = signedIn?.displayName,
                            accountEmail = signedIn?.email
                                ?: signedIn?.displayName
                                ?: "Offline local workspace",
                            isGitHubConnected = auth.isGitHubConnected,
                            gitHubHandle = handleLabel,
                            authorizedRepos = if (auth.isGitHubConnected) state.account.authorizedRepos else emptyList(),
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
                Triple(allProjects, recentProject, settings.activeWorkspaceId)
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
                .collect { (allProjects, recentProject, savedActiveId) ->
                    _uiState.update { current ->
                        val resolvedActiveId = savedActiveId
                            ?.takeIf { id -> allProjects.any { it.id == id } }
                            ?: recentProject?.id
                            ?: allProjects.firstOrNull()?.id

                        if (allProjects.isEmpty()) {
                            current.copy(
                                loadState = ProjectsLoadState.Empty,
                                activeWorkspaceId = null
                            )
                        } else {
                            current.copy(
                                loadState = ProjectsLoadState.Content(
                                    recentProject = recentProject ?: allProjects.first(),
                                    workspaces = allProjects
                                ),
                                activeWorkspaceId = resolvedActiveId
                            )
                        }
                    }
                }
        }
    }

    fun toggleSearch(active: Boolean) {
        _uiState.update {
            it.copy(
                isSearchActive = active,
                searchQuery = if (active) it.searchQuery else ""
            )
        }
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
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

    // --- Modal sheet triggers ---

    fun openAccountConnectionsSheet() {
        authRepository.clearError()
        _uiState.update { state ->
            state.copy(
                account = state.account.copy(
                    hasStoredApiKey = secretVault.hasAnyAiApiKey(),
                    isGitHubConnected = secretVault.hasGitHubToken()
                ),
                activeSheet = ProjectsSheetState.AccountConnections
            )
        }
        refreshGitHubAccountStatus()
    }

    fun openCreateProjectSheet() {
        val defaultName = "Nimbus Notes"
        _uiState.update {
            it.copy(
                activeSheet = ProjectsSheetState.CreateLocalProject(
                    selectedTemplate = LanguageTemplate.KOTLIN_ANDROID,
                    projectName = defaultName,
                    workspacePath = workspaceFileManager.previewWorkspacePath(defaultName)
                )
            )
        }
    }

    fun openCloneRepoSheet() {
        _uiState.update {
            it.copy(
                activeSheet = ProjectsSheetState.CloneGitHubRepo(
                    repositoryInput = "",
                    selectedBranch = "main",
                    availableBranches = listOf("main", "develop"),
                    workspacePath = workspaceFileManager.previewWorkspacePath("cloned-repo")
                )
            )
        }
        refreshGitHubAccountStatus()
    }

    private fun refreshGitHubAccountStatus() {
        viewModelScope.launch {
            val hasToken = secretVault.hasSecret(SecretVault.KEY_GITHUB_OAUTH_TOKEN)
            if (!hasToken) {
                _uiState.update { state ->
                    state.copy(
                        account = state.account.copy(
                            isGitHubConnected = false,
                            gitHubHandle = "GitHub PAT not configured",
                            authorizedRepos = emptyList()
                        )
                    )
                }
                return@launch
            }
            val userResult = gitHubApiClient.getAuthenticatedUser()
            val user = userResult.getOrNull()
            val isUnauthorized = (userResult.exceptionOrNull() as? GitHubApiException)?.isAuthIssue == true
            if (user != null) {
                authRepository.syncGitHubConnectionState(user.login)
            }
            val repos = if (isUnauthorized) {
                emptyList()
            } else {
                gitHubApiClient.listUserRepos().getOrDefault(emptyList())
            }
            val mappedRepos = repos.take(8).map { dto ->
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
                        isGitHubConnected = hasToken && !isUnauthorized,
                        gitHubHandle = when {
                            user != null -> "@${user.login}"
                            isUnauthorized -> "GitHub session expired"
                            state.account.gitHubHandle.startsWith("@") -> state.account.gitHubHandle
                            else -> "GitHub token saved"
                        },
                        authorizedRepos = mappedRepos
                    )
                )
            }
        }
    }

    fun dismissSheet() {
        _uiState.update { it.copy(activeSheet = ProjectsSheetState.None) }
    }

    // --- Account & connections sheet events ---

    fun signInWithGitHub(activity: Activity) {
        viewModelScope.launch {
            authRepository.signInWithGitHub(activity).onSuccess {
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
        }
    }

    fun signInWithGoogle(activity: Activity) {
        viewModelScope.launch {
            authRepository.signInWithGoogle(activity).onSuccess { signedIn ->
                val label = signedIn.email ?: signedIn.displayName ?: "Google account"
                _uiState.update { state ->
                    state.copy(snackbarMessage = "Signed in as $label.")
                }
            }
        }
    }

    fun linkGitHubAccount(activity: Activity) {
        viewModelScope.launch {
            authRepository.linkGitHubToCurrentAccount(activity).onSuccess { handle ->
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
        }
    }

    fun signOut() {
        viewModelScope.launch {
            authRepository.signOut()
            _uiState.update { state ->
                state.copy(
                    snackbarMessage = "Signed out. Local workspaces and BYOK keys remain on device."
                )
            }
        }
    }

    fun toggleGitHubConnection() {
        val hasToken = secretVault.hasGitHubToken()
        _uiState.update { state ->
            state.copy(
                snackbarMessage = if (hasToken) {
                    "Manage or revoke your GitHub credentials in Tools -> GitHub & builds."
                } else {
                    "Sign in with GitHub or add a Fine-Grained PAT in Tools -> GitHub & builds."
                }
            )
        }
    }

    fun setFirebaseSyncEnabled(enabled: Boolean) {
        _uiState.update { state ->
            state.copy(
                account = state.account.copy(firebaseSyncEnabled = enabled),
                snackbarMessage = if (enabled) {
                    "Cloud sync preference saved."
                } else {
                    "Local-only mode active."
                }
            )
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
        val sheet = _uiState.value.activeSheet as? ProjectsSheetState.CreateLocalProject ?: return
        if (sheet.isCreating) return
        val name = sheet.projectName.trim()
        if (name.isEmpty()) {
            _uiState.update {
                it.copy(activeSheet = sheet.copy(validationError = "Enter a project name."))
            }
            return
        }

        _uiState.update { it.copy(activeSheet = sheet.copy(isCreating = true, validationError = null)) }

        viewModelScope.launch {
            runCatching {
                val created = projectsRepository.createLocalProject(
                    name = name,
                    template = sheet.selectedTemplate
                )
                settingsRepository.setActiveWorkspaceId(created.id)
                created
            }.onSuccess { created ->
                _uiState.update { state ->
                    state.copy(
                        activeWorkspaceId = created.id,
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

    fun submitCloneRepository() {
        val sheet = _uiState.value.activeSheet as? ProjectsSheetState.CloneGitHubRepo ?: return
        if (sheet.isCloning) return

        when (val validation = validateGitHubRepoInput(sheet.repositoryInput)) {
            is GitHubUrlValidationResult.Invalid -> {
                _uiState.update {
                    it.copy(
                        activeSheet = sheet.copy(
                            validationError = validation.reason,
                            infoMessage = null
                        )
                    )
                }
            }

            is GitHubUrlValidationResult.Valid -> {
                _uiState.update {
                    it.copy(
                        activeSheet = sheet.copy(
                            isCloning = true,
                            validationError = null,
                            infoMessage = "Downloading ${validation.slug} (${sheet.selectedBranch}) from GitHub…"
                        )
                    )
                }

                viewModelScope.launch {
                    val destDir = workspaceFileManager.allocateWorkspaceDirectory(validation.repo)
                    val cloneResult = gitHubApiClient.downloadRepoZipball(
                        owner = validation.owner,
                        repo = validation.repo,
                        branch = sheet.selectedBranch,
                        destDir = destDir
                    )

                    cloneResult.fold(
                        onSuccess = { extracted ->
                            val template = LanguageTemplate.fromId(extracted.detectedTemplateHint)
                            val project = projectsRepository.registerClonedGitHubProject(
                                name = validation.repo,
                                owner = validation.owner,
                                repo = validation.repo,
                                branch = sheet.selectedBranch,
                                template = template,
                                workspaceDir = destDir
                            )
                            settingsRepository.setActiveWorkspaceId(project.id)
                            _uiState.update { state ->
                                state.copy(
                                    activeWorkspaceId = project.id,
                                    activeSheet = ProjectsSheetState.None,
                                    snackbarMessage = "Cloned ${validation.slug} (${extracted.filesExtracted} files)"
                                )
                            }
                        },
                        onFailure = { err ->
                            runCatching { destDir.deleteRecursively() }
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
                projectsRepository.exportProjectToZip(project, outputStream)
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
