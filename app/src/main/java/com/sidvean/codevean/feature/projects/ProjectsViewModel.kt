package com.sidvean.codevean.feature.projects

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sidvean.codevean.core.data.auth.AuthMode
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

                        val updatedAccount = current.account.copy(
                            firebaseSyncEnabled = settings.firebaseSyncEnabled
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
            val hasToken = secretVault.hasGitHubToken()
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
            authRepository.signInWithGitHub(activity)
                .onSuccess {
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
                .onFailure { err ->
                    val msg = authRepository.authState.value.errorMessage
                        ?: err.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "GitHub sign-in failed."
                    _uiState.update { state ->
                        state.copy(
                            account = state.account.copy(authErrorMessage = msg),
                            snackbarMessage = msg
                        )
                    }
                }
        }
    }

    fun signInWithGoogle(activity: Activity) {
        viewModelScope.launch {
            authRepository.signInWithGoogle(activity)
                .onSuccess { signedIn ->
                    val label = signedIn.email ?: signedIn.displayName ?: "Google account"
                    _uiState.update { state ->
                        state.copy(snackbarMessage = "Signed in as $label.")
                    }
                }
                .onFailure { err ->
                    val msg = authRepository.authState.value.errorMessage
                        ?: err.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Google sign-in failed."
                    _uiState.update { state ->
                        state.copy(
                            account = state.account.copy(authErrorMessage = msg),
                            snackbarMessage = msg
                        )
                    }
                }
        }
    }

    fun linkGitHubAccount(activity: Activity) {
        viewModelScope.launch {
            authRepository.linkGitHubToCurrentAccount(activity)
                .onSuccess { handle ->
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
                .onFailure { err ->
                    val msg = authRepository.authState.value.errorMessage
                        ?: err.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Could not link GitHub account."
                    _uiState.update { state ->
                        state.copy(
                            account = state.account.copy(authErrorMessage = msg),
                            snackbarMessage = msg
                        )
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

    fun setFirebaseSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setFirebaseSyncEnabled(false)
        }
        _uiState.update { state ->
            state.copy(
                account = state.account.copy(firebaseSyncEnabled = false),
                snackbarMessage = "Cloud sync is coming soon — projects and settings stay on device."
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
                                activeWorkspaceId = project.id,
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
