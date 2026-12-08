package com.sidvean.codevean.core.di

import android.content.Context
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.local.CodeveanDatabase
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GeminiApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.runtime.BackgroundJobClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.feature.core.AgentEngine
import com.sidvean.codevean.feature.core.CoreViewModel
import com.sidvean.codevean.feature.projects.LocalProjectsRepository
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.projects.ProjectsViewModel
import com.sidvean.codevean.feature.tools.ToolsViewModel
import com.sidvean.codevean.feature.weave.WeaveViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import okhttp3.OkHttpClient

/**
 * Shared event broadcast whenever Core accepts and patches a workspace file on disk,
 * allowing Weave / SoraEditorHost to reload the open buffer cleanly.
 */
data class WorkspaceFileChangeEvent(
    val workspacePath: String,
    val relativePath: String
)

/**
 * Manual dependency injection container for Codevean.
 * Provides Room database, DataStore settings, AndroidKeyStore SecretVault,
 * WorkspaceFileManager, GeminiApiClient, GitHubApiClient, ExecutionRuntimeManager,
 * AgentEngine, shared file-change events, and feature repositories/ViewModel factories.
 */
class AppContainer(context: Context) {

    private val appContext: Context = context.applicationContext

    val database: CodeveanDatabase by lazy {
        CodeveanDatabase.create(appContext)
    }

    val workspaceFileManager: WorkspaceFileManager by lazy {
        WorkspaceFileManager(appContext)
    }

    val workspaceCheckpointManager: WorkspaceCheckpointManager by lazy {
        WorkspaceCheckpointManager(
            context = appContext,
            checkpointDao = database.workspaceCheckpointDao(),
            workspaceFileManager = workspaceFileManager
        )
    }

    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(appContext)
    }

    val secretVault: SecretVault by lazy {
        SecretVault(appContext)
    }

    val geminiApiClient: GeminiApiClient by lazy {
        GeminiApiClient(secretVault = secretVault)
    }

    val multiProviderAiClient: MultiProviderAiClient by lazy {
        MultiProviderAiClient(
            secretVault = secretVault,
            geminiApiClient = geminiApiClient
        )
    }

    val gitHubApiClient: GitHubApiClient by lazy {
        GitHubApiClient(secretVault = secretVault)
    }

    val authRepository: AuthRepository by lazy {
        AuthRepository(
            context = appContext,
            secretVault = secretVault,
            gitHubApiClient = gitHubApiClient
        )
    }

    val sharedHttpClient: OkHttpClient by lazy {
        ExecutionRuntimeManager.defaultCustomRunnerHttpClient()
    }

    val executionRuntimeManager: ExecutionRuntimeManager by lazy {
        ExecutionRuntimeManager(
            context = appContext,
            gitHubApiClient = gitHubApiClient,
            workspaceFileManager = workspaceFileManager,
            secretVault = secretVault,
            settingsRepository = settingsRepository,
            okHttpClient = sharedHttpClient
        )
    }

    val backgroundJobClient: BackgroundJobClient by lazy {
        BackgroundJobClient(
            settingsRepository = settingsRepository,
            secretVault = secretVault,
            okHttpClient = sharedHttpClient
        )
    }

    val appUpdateManager: AppUpdateManager by lazy {
        AppUpdateManager(
            context = appContext,
            okHttpClient = sharedHttpClient,
            secretVault = secretVault
        )
    }

    val agentEngine: AgentEngine by lazy {
        AgentEngine(
            multiProviderAiClient = multiProviderAiClient,
            workspaceFileManager = workspaceFileManager,
            executionRuntimeManager = executionRuntimeManager,
            backgroundJobClient = backgroundJobClient,
            projectsRepository = projectsRepository,
            workspaceCheckpointManager = workspaceCheckpointManager,
            gitHubApiClient = gitHubApiClient,
            baselineFilesDir = appContext.filesDir,
            issueDao = database.issueDao()
        )
    }

    val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent> =
        MutableSharedFlow(extraBufferCapacity = 16)

    val projectsRepository: ProjectsRepository by lazy {
        LocalProjectsRepository(
            projectDao = database.projectDao(),
            workspaceFileManager = workspaceFileManager,
            workspaceCheckpointManager = workspaceCheckpointManager,
            terminalCommandDao = database.terminalCommandDao()
        )
    }

    fun provideProjectsViewModelFactory(): ProjectsViewModel.Factory =
        ProjectsViewModel.Factory(
            projectsRepository = projectsRepository,
            workspaceFileManager = workspaceFileManager,
            settingsRepository = settingsRepository,
            secretVault = secretVault,
            gitHubApiClient = gitHubApiClient,
            authRepository = authRepository
        )

    fun provideWeaveViewModelFactory(): WeaveViewModel.Factory =
        WeaveViewModel.Factory(
            appContext = appContext,
            projectsRepository = projectsRepository,
            workspaceFileManager = workspaceFileManager,
            settingsRepository = settingsRepository,
            workspaceFileChanges = workspaceFileChanges,
            executionRuntimeManager = executionRuntimeManager,
            terminalCommandDao = database.terminalCommandDao(),
            secretVault = secretVault,
            multiProviderAiClient = multiProviderAiClient
        )

    fun provideCoreViewModelFactory(): CoreViewModel.Factory =
        CoreViewModel.Factory(
            appContext = appContext,
            projectsRepository = projectsRepository,
            chatSessionDao = database.chatSessionDao(),
            chatMessageDao = database.chatMessageDao(),
            workspaceFileManager = workspaceFileManager,
            workspaceCheckpointManager = workspaceCheckpointManager,
            settingsRepository = settingsRepository,
            secretVault = secretVault,
            multiProviderAiClient = multiProviderAiClient,
            gitHubApiClient = gitHubApiClient,
            agentEngine = agentEngine,
            workspaceFileChanges = workspaceFileChanges
        )

    fun provideToolsViewModelFactory(): ToolsViewModel.Factory =
        ToolsViewModel.Factory(
            appContext = appContext,
            projectsRepository = projectsRepository,
            settingsRepository = settingsRepository,
            secretVault = secretVault,
            multiProviderAiClient = multiProviderAiClient,
            gitHubApiClient = gitHubApiClient,
            authRepository = authRepository,
            executionRuntimeManager = executionRuntimeManager,
            backgroundJobClient = backgroundJobClient,
            issueDao = database.issueDao(),
            workspaceFileManager = workspaceFileManager,
            workspaceCheckpointManager = workspaceCheckpointManager,
            workspaceFileChanges = workspaceFileChanges,
            appUpdateManager = appUpdateManager
        )
}
