package com.sidvean.codevean.core.di

import android.content.Context
import com.sidvean.codevean.core.data.auth.AuthMode
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.local.CodeveanDatabase
import com.sidvean.codevean.core.data.memory.UserMemoryStore
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GeminiApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.runtime.AppUpdateNotificationHelper
import com.sidvean.codevean.core.data.runtime.BackgroundJobClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.ServerHealthScheduler
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.social.SocialApiClient
import com.sidvean.codevean.core.data.social.SocialRepository
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.feature.core.AgentEngine
import com.sidvean.codevean.feature.core.CoreViewModel
import com.sidvean.codevean.feature.profile.ProfileIdentityPolicy
import com.sidvean.codevean.feature.projects.LocalProjectsRepository
import com.sidvean.codevean.feature.projects.ProjectsRepository
import com.sidvean.codevean.feature.projects.ProjectsViewModel
import com.sidvean.codevean.feature.social.SocialViewModel
import com.sidvean.codevean.feature.tools.ToolsViewModel
import com.sidvean.codevean.feature.weave.WeaveViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean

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
    private val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cloudRunnerAutoSyncStarted = AtomicBoolean(false)

    fun startAutoCloudRunnerSync() {
        if (!cloudRunnerAutoSyncStarted.compareAndSet(false, true)) return
        appScope.launch {
            authRepository.authState
                .map { state ->
                    val signedIn = state.mode as? AuthMode.SignedIn
                    Triple(
                        signedIn != null,
                        state.isGitHubConnected,
                        Pair(signedIn?.displayName, state.gitHubUsername)
                    )
                }
                .distinctUntilChanged()
                .collect { (isSignedIn, isGitHubConnected, identity) ->
                    val (displayName, gitHubLogin) = identity
                    settingsRepository.syncDefaultCloudRunnerForGitHubAuth(
                        isGitHubConnected = isSignedIn,
                        defaultRunnerUrl = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
                    )
                    if (isGitHubConnected || !gitHubLogin.isNullOrBlank()) {
                        userMemoryStore.seedFromGitHub(
                            name = displayName,
                            login = gitHubLogin
                        )
                    }
                }
        }
        appScope.launch {
            combine(
                authRepository.authState.map { state ->
                    state.isGitHubConnected &&
                        ProfileIdentityPolicy.isFounderAccount(state.gitHubUsername)
                }.distinctUntilChanged(),
                settingsRepository.settingsFlow.map { it.founderServerAlertsEnabled }.distinctUntilChanged()
            ) { isFounderAccount, alertsEnabled ->
                isFounderAccount to alertsEnabled
            }
                .distinctUntilChanged()
                .collect { (isFounderAccount, alertsEnabled) ->
                    ServerHealthScheduler.sync(
                        context = appContext,
                        isFounderAccount = isFounderAccount,
                        alertsEnabled = alertsEnabled
                    )
                }
        }
    }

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

    val userMemoryStore: UserMemoryStore by lazy {
        UserMemoryStore(appContext)
    }

    val secretVault: SecretVault by lazy {
        SecretVault(appContext)
    }

    val baseHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    val streamingHttpClient: OkHttpClient by lazy {
        baseHttpClient.newBuilder()
            .readTimeout(0, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    val gitHubHttpClient: OkHttpClient by lazy {
        baseHttpClient.newBuilder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    val sharedHttpClient: OkHttpClient by lazy {
        baseHttpClient.newBuilder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    val otaHttpClient: OkHttpClient by lazy {
        baseHttpClient.newBuilder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    val geminiApiClient: GeminiApiClient by lazy {
        GeminiApiClient(
            secretVault = secretVault,
            okHttpClient = streamingHttpClient
        )
    }

    val multiProviderAiClient: MultiProviderAiClient by lazy {
        MultiProviderAiClient(
            secretVault = secretVault,
            geminiApiClient = geminiApiClient,
            okHttpClient = streamingHttpClient,
            onUnauthorizedSilentRefresh = { provider ->
                authRepository.silentlyRefreshCloudOrCopilotSession(
                    provider = provider,
                    httpClient = baseHttpClient
                )
            }
        )
    }

    val gitHubApiClient: GitHubApiClient by lazy {
        GitHubApiClient(
            secretVault = secretVault,
            okHttpClient = gitHubHttpClient
        )
    }

    val socialApiClient: SocialApiClient by lazy {
        SocialApiClient(
            secretVault = secretVault,
            okHttpClient = baseHttpClient
        )
    }

    val socialRepository: SocialRepository by lazy {
        SocialRepository(
            apiClient = socialApiClient,
            cacheDao = database.socialCacheDao()
        )
    }

    val authRepository: AuthRepository by lazy {
        AuthRepository(
            context = appContext,
            secretVault = secretVault,
            gitHubApiClient = gitHubApiClient,
            userMemoryStore = userMemoryStore
        )
    }

    val executionRuntimeManager: ExecutionRuntimeManager by lazy {
        ExecutionRuntimeManager(
            context = appContext,
            gitHubApiClient = gitHubApiClient,
            workspaceFileManager = workspaceFileManager,
            secretVault = secretVault,
            settingsRepository = settingsRepository,
            okHttpClient = sharedHttpClient,
            isSignedInProvider = { authRepository.authState.value.mode is AuthMode.SignedIn }
        )
    }

    val backgroundJobClient: BackgroundJobClient by lazy {
        BackgroundJobClient(
            settingsRepository = settingsRepository,
            secretVault = secretVault,
            okHttpClient = sharedHttpClient,
            isSignedInProvider = { authRepository.authState.value.mode is AuthMode.SignedIn }
        )
    }

    val appUpdateManager: AppUpdateManager by lazy {
        AppUpdateManager(
            context = appContext,
            okHttpClient = otaHttpClient,
            secretVault = secretVault,
            includeNightlyBuildsProvider = { settingsRepository.settingsFlow.first().receiveNightlyCiBuilds },
            lastNotifiedVersionCodeProvider = { settingsRepository.settingsFlow.first().lastNotifiedVersionCode },
            onNotifyNewRelease = { info ->
                val posted = AppUpdateNotificationHelper.showUpdateReadyNotification(appContext, info)
                if (posted) {
                    settingsRepository.setLastNotifiedVersionCode(info.remoteVersionCode)
                }
                posted
            }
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
            issueDao = database.issueDao(),
            userMemoryStore = userMemoryStore
        )
    }

    val workspaceFileChanges: MutableSharedFlow<WorkspaceFileChangeEvent> =
        MutableSharedFlow(
            extraBufferCapacity = 32,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )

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
            appContext = appContext,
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
            workspaceFileChanges = workspaceFileChanges,
            authRepository = authRepository,
            messageDiffDao = database.messageDiffDao()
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
            appUpdateManager = appUpdateManager,
            userMemoryStore = userMemoryStore,
            socialApiClient = socialApiClient
        )

    fun provideSocialViewModelFactory(): SocialViewModel.Factory =
        SocialViewModel.Factory(
            socialRepository = socialRepository,
            gitHubApiClient = gitHubApiClient
        )
}
