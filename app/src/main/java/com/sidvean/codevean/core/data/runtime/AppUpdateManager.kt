package com.sidvean.codevean.core.data.runtime

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.util.Log
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

@Serializable
data class UpdateManifestDto(
    val versionCode: Int = 0,
    val versionName: String = "",
    val whatsNew: List<String> = emptyList(),
    val whatsFixed: List<String> = emptyList(),
    val changelog: String = "",
    val releaseNotes: String = "",
    val apkFileName: String = "",
    val apkUrl: String = "",
    val apkSha256: String = "",
    val requireApkSha256: Boolean = false,
    val tagName: String = "",
    val publishedAt: String = "",
    val runId: Long = 0L,
    val commitSha: String = ""
)

@Serializable
data class GitHubReleaseDto(
    val tag_name: String = "",
    val name: String = "",
    val body: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val created_at: String = "",
    val published_at: String = "",
    val assets: List<GitHubReleaseAssetDto> = emptyList()
)

@Serializable
data class GitHubReleaseAssetDto(
    val id: Long = 0L,
    val name: String = "",
    val url: String = "",
    val browser_download_url: String = "",
    val size: Long = 0L,
    val content_type: String = ""
)

@Serializable
internal data class GitHubActionsRunsResponseDto(
    val workflow_runs: List<GitHubActionsRunDto> = emptyList()
)

@Serializable
internal data class GitHubActionsRunDto(
    val id: Long = 0L,
    val name: String = "",
    val run_number: Int = 0,
    val status: String = "",
    val conclusion: String? = null,
    val head_branch: String = "",
    val head_sha: String = "",
    val created_at: String = "",
    val updated_at: String = "",
    val html_url: String = ""
)

@Serializable
internal data class GitHubActionsArtifactsResponseDto(
    val artifacts: List<GitHubActionsArtifactDto> = emptyList()
)

@Serializable
internal data class GitHubActionsArtifactDto(
    val id: Long = 0L,
    val name: String = "",
    val size_in_bytes: Long = 0L,
    val archive_download_url: String = "",
    val expired: Boolean = false,
    val created_at: String = "",
    val updated_at: String = ""
)

@Serializable
internal data class GitHubCommitListItemDto(
    val sha: String = "",
    val commit: GitHubCommitDetailDto = GitHubCommitDetailDto()
)

@Serializable
internal data class GitHubCommitDetailDto(
    val message: String = ""
)

data class AppUpdateInfo(
    val currentVersionCode: Int,
    val currentVersionName: String,
    val remoteVersionCode: Int,
    val remoteVersionName: String,
    val changelog: String,
    val apkFileName: String,
    val apkBrowserDownloadUrl: String,
    val apkApiAssetUrl: String,
    val apkSizeBytes: Long,
    val remoteRunId: Long = 0L,
    val remoteCommitSha: String = "",
    val publishedAtEpochMs: Long = 0L,
    val expectedSha256: String? = null,
    val requireExpectedSha256: Boolean = false,
    val remoteBuildNumber: Int = 0,
    val whatsNew: List<String> = emptyList(),
    val whatsFixed: List<String> = emptyList(),
    val isOfficialRelease: Boolean = true
)

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val checkedAtMs: Long) : UpdateUiState
    data class UpdateAvailable(
        val info: AppUpdateInfo,
        val isDismissed: Boolean = false
    ) : UpdateUiState
    data class Downloading(
        val info: AppUpdateInfo,
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : UpdateUiState
    data class ReadyToInstall(
        val info: AppUpdateInfo,
        val apkFile: File,
        val needsUnknownSourcesPermission: Boolean = false
    ) : UpdateUiState
    data class Error(
        val message: String,
        val info: AppUpdateInfo? = null
    ) : UpdateUiState
}

/**
 * Native OTA self-update manager backed by GitHub Releases (`GET /repos/<owner>/<repo>/releases/latest`)
 * AND GitHub Actions workflow artifacts (`GET /repos/<owner>/<repo>/actions/runs`),
 * Codevean's shared [OkHttpClient], [SecretVault], and [ApkInstaller].
 *
 * - Throttles silent launch checks to once every 30 minutes (`force = false`).
 * - Supports both public and private GitHub repositories via optional Bearer auth from [SecretVault].
 * - Automatically falls back to the latest completed GitHub Actions workflow artifact when a workflow
 *   run is newer than the latest published GitHub Release (or when no GitHub Release exists yet),
 *   extracting the inner `.apk` from the workflow artifact `.zip` automatically.
 */
class AppUpdateManager(
    context: Context,
    private val okHttpClient: OkHttpClient,
    private val secretVault: SecretVault,
    private val currentVersionCode: Int = BuildConfig.VERSION_CODE,
    private val currentVersionName: String = BuildConfig.VERSION_NAME,
    private val updateRepo: String = BuildConfig.UPDATE_REPO,
    private val apiBaseUrl: String = GITHUB_API_BASE_URL,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val apkInstaller: (Context, File) -> ApkInstallResult = { ctx, file ->
        ApkInstaller.installApk(ctx, file)
    },
    private val tokenProvider: suspend () -> String? = { secretVault.getGitHubToken() },
    private val nightlyBaseUrl: String = "https://nightly.link",
    private val installedPackageUpdateTimeMsProvider: (() -> Long)? = null,
    private val apkValidator: ((Context, File) -> String?)? = null,
    private val preferRelease: Boolean = !BuildConfig.DEBUG,
    private val includeNightlyBuildsProvider: suspend () -> Boolean = { false },
    private val lastNotifiedVersionCodeProvider: suspend () -> Int = { 0 },
    private val onNotifyNewRelease: suspend (AppUpdateInfo) -> Boolean = { false }
) {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        )
    }
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val operationMutex = Mutex()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _uiState = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()

    /**
     * Polls GitHub Releases and GitHub Actions workflow runs for a newer Codevean debug APK.
     * Automatic launch checks (`force = false`) are throttled to once every 30 minutes and stay silent
     * on network errors; manual checks (`force = true`) bypass throttling and report status directly.
     */
    suspend fun checkForUpdate(force: Boolean = false) {
        if (!operationMutex.tryLock()) return
        try {
            val currentState = _uiState.value
            if (currentState is UpdateUiState.Downloading) return
            val existingReady = (currentState as? UpdateUiState.ReadyToInstall)
                ?.takeIf { it.apkFile.exists() && it.apkFile.length() > 0L }

            val shouldSkipThrottledCheck = withContext(Dispatchers.IO) {
                reconcilePendingInstallMarker()
                val now = clockMs()
                val lastChecked = prefs.getLong(KEY_LAST_CHECKED_MS, 0L)
                !force && lastChecked > 0L && (now - lastChecked) in 0L until CHECK_THROTTLE_MS
            }
            if (shouldSkipThrottledCheck) {
                return
            }

            if (force && existingReady == null) {
                _uiState.value = UpdateUiState.Checking
            }

            val result = withContext(Dispatchers.IO) {
                suspendRunCatching {
                    fetchLatestUpdateInfo()
                }
            }

            result.fold(
                onSuccess = { remoteInfo ->
                    val isNewer = withContext(Dispatchers.IO) {
                        prefs.edit().putLong(KEY_LAST_CHECKED_MS, clockMs()).apply()
                        remoteInfo != null && isRemoteUpdateNewer(remoteInfo)
                    }
                    if (remoteInfo != null && isNewer) {
                        if (existingReady != null && isSameUpdateVersion(existingReady.info, remoteInfo)) {
                            _uiState.value = existingReady.copy(info = remoteInfo)
                        } else {
                            _uiState.value = UpdateUiState.UpdateAvailable(
                                info = remoteInfo,
                                isDismissed = false
                            )
                        }
                        val lastNotified = suspendRunCatching {
                            lastNotifiedVersionCodeProvider()
                        }.getOrDefault(0)
                        if (shouldPostUpdateNotification(
                                info = remoteInfo,
                                currentVersionCode = currentVersionCode,
                                lastNotifiedVersionCode = lastNotified
                            )
                        ) {
                            suspendRunCatching {
                                onNotifyNewRelease(remoteInfo)
                            }
                        }
                    } else {
                        _uiState.value = UpdateUiState.UpToDate(checkedAtMs = clockMs())
                    }
                },
                onFailure = { err ->
                    if (err is CancellationException) throw err
                    if (force && existingReady == null) {
                        _uiState.value = UpdateUiState.Error(
                            message = formatFriendlyError(err),
                            info = null
                        )
                    }
                }
            )
        } finally {
            operationMutex.unlock()
        }
    }

    private fun isRemoteUpdateNewer(remoteInfo: AppUpdateInfo): Boolean {
        reconcilePendingInstallMarker()

        val lastInstalledRunId = prefs.getLong(KEY_LAST_INSTALLED_RUN_ID, 0L)
        val lastInstalledVersionName = prefs.getString(KEY_LAST_INSTALLED_VERSION_NAME, null)

        if (remoteInfo.remoteRunId > 0L && remoteInfo.remoteRunId == lastInstalledRunId) {
            return false
        }
        if (remoteInfo.remoteVersionCode > currentVersionCode) {
            return true
        }
        if (compareVersionNames(remoteInfo.remoteVersionName, currentVersionName) > 0 &&
            remoteInfo.remoteVersionName != lastInstalledVersionName
        ) {
            return true
        }
        val installedUpdateMs = getInstalledPackageLastUpdateTimeMs()
        if (remoteInfo.publishedAtEpochMs > 0L &&
            installedUpdateMs > 0L &&
            remoteInfo.publishedAtEpochMs > installedUpdateMs + 30_000L
        ) {
            if (remoteInfo.remoteRunId > 0L && remoteInfo.remoteRunId != lastInstalledRunId) {
                return true
            }
            if (remoteInfo.remoteVersionName.isNotBlank() &&
                remoteInfo.remoteVersionName != lastInstalledVersionName
            ) {
                return true
            }
        }
        return false
    }

    internal fun reconcilePendingInstallMarker(): Boolean {
        val pendingRunId = prefs.getLong(KEY_PENDING_RUN_ID, 0L)
        val pendingVersionName = prefs.getString(KEY_PENDING_VERSION_NAME, null)
        if (pendingRunId <= 0L && pendingVersionName.isNullOrBlank()) {
            return false
        }
        val preInstallUpdateMs = prefs.getLong(KEY_PENDING_PRE_INSTALL_UPDATE_TIME_MS, 0L)
        val currentUpdateMs = getInstalledPackageLastUpdateTimeMs()
        if (currentUpdateMs > preInstallUpdateMs && currentUpdateMs > 0L) {
            prefs.edit().apply {
                if (pendingRunId > 0L) {
                    putLong(KEY_LAST_INSTALLED_RUN_ID, pendingRunId)
                }
                if (!pendingVersionName.isNullOrBlank()) {
                    putString(KEY_LAST_INSTALLED_VERSION_NAME, pendingVersionName)
                }
                remove(KEY_PENDING_RUN_ID)
                remove(KEY_PENDING_VERSION_NAME)
                remove(KEY_PENDING_PRE_INSTALL_UPDATE_TIME_MS)
            }.apply()
            return true
        }
        return false
    }

    private fun getInstalledPackageLastUpdateTimeMs(): Long =
        installedPackageUpdateTimeMsProvider?.invoke() ?: runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0).lastUpdateTime
        }.getOrDefault(0L)

    /**
     * Dismisses the update prompt when the user taps "Later" while preserving availability in Settings.
     */
    fun dismissUpdatePrompt() {
        val current = _uiState.value
        when (current) {
            is UpdateUiState.UpdateAvailable -> {
                _uiState.value = current.copy(isDismissed = true)
            }
            is UpdateUiState.ReadyToInstall -> {
                _uiState.value = UpdateUiState.UpdateAvailable(
                    info = current.info,
                    isDismissed = true
                )
            }
            is UpdateUiState.Error -> {
                if (current.info != null) {
                    _uiState.value = UpdateUiState.UpdateAvailable(
                        info = current.info,
                        isDismissed = true
                    )
                } else {
                    _uiState.value = UpdateUiState.Idle
                }
            }
            else -> Unit
        }
    }

    /**
     * Re-opens a previously dismissed update prompt (e.g. from App Settings).
     */
    fun reopenUpdatePrompt() {
        val current = _uiState.value
        if (current is UpdateUiState.UpdateAvailable && current.isDismissed) {
            _uiState.value = current.copy(isDismissed = false)
        }
    }

    /**
     * Resets [UpdateUiState.ReadyToInstall] back to [UpdateUiState.Idle] when cached APK files
     * have been cleared from `cacheDir`.
     */
    fun clearCachedUpdateState() {
        if (_uiState.value is UpdateUiState.ReadyToInstall) {
            _uiState.value = UpdateUiState.Idle
        }
    }

    /**
     * Starts downloading the pending release APK on the manager's application-owned scope so
     * Activity recreation or sheet dismissal does not cancel the download or strand [uiState].
     */
    fun startDownloadAndInstallUpdate(activityContext: Context? = null): Job {
        val activityRef = WeakReference(activityContext)
        return appScope.launch {
            val targetInfo = when (val state = _uiState.value) {
                is UpdateUiState.UpdateAvailable -> state.info
                is UpdateUiState.ReadyToInstall -> state.info
                is UpdateUiState.Error -> state.info
                else -> null
            } ?: return@launch

            if (!operationMutex.tryLock()) return@launch
            try {
                val expectedTotal = targetInfo.apkSizeBytes.coerceAtLeast(0L)
                _uiState.value = UpdateUiState.Downloading(
                    info = targetInfo,
                    progress = if (expectedTotal > 0L) 0f else -1f,
                    downloadedBytes = 0L,
                    totalBytes = expectedTotal
                )

                val downloadResult = suspendRunCatching {
                    streamApkToCache(targetInfo)
                }

                downloadResult.fold(
                    onSuccess = { apkFile ->
                        val liveContext = activityRef.get()?.takeUnless { ctx ->
                            ctx is Activity && (ctx.isFinishing || ctx.isDestroyed)
                        }
                        triggerInstall(
                            installContext = liveContext ?: appContext,
                            info = targetInfo,
                            apkFile = apkFile
                        )
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        _uiState.value = UpdateUiState.Error(
                            message = formatFriendlyError(err),
                            info = targetInfo
                        )
                    }
                )
            } catch (ce: CancellationException) {
                _uiState.value = UpdateUiState.UpdateAvailable(
                    info = targetInfo,
                    isDismissed = false
                )
                throw ce
            } finally {
                operationMutex.unlock()
            }
        }
    }

    /**
     * Downloads the pending release APK into `cacheDir/updates/codevean-update.apk` with live
     * progress updates and invokes [ApkInstaller.installApk].
     */
    suspend fun downloadAndInstallUpdate(activityContext: Context? = null) {
        startDownloadAndInstallUpdate(activityContext).join()
    }

    /**
     * Launches the Android Package Installer for an already-downloaded OTA APK.
     */
    fun installDownloadedUpdate(activityContext: Context? = null) {
        val state = _uiState.value as? UpdateUiState.ReadyToInstall ?: return
        triggerInstall(
            installContext = activityContext ?: appContext,
            info = state.info,
            apkFile = state.apkFile
        )
    }

    private fun triggerInstall(
        installContext: Context,
        info: AppUpdateInfo,
        apkFile: File
    ) {
        if (apkValidator == null) {
            val preInstallError = verifyApkSha256(
                apkFile = apkFile,
                expectedSha256 = info.expectedSha256,
                requireExpectedSha256 = info.isOfficialRelease && info.requireExpectedSha256
            ) ?: verifyApkSigningCertificate(appContext, apkFile)
            if (!preInstallError.isNullOrBlank()) {
                runCatching { apkFile.delete() }
                _uiState.value = UpdateUiState.Error(
                    message = preInstallError,
                    info = info
                )
                return
            }
        }
        when (val installResult = apkInstaller(installContext, apkFile)) {
            ApkInstallResult.LaunchedInstaller -> {
                recordPendingInstallMarker(info)
                _uiState.value = UpdateUiState.ReadyToInstall(
                    info = info,
                    apkFile = apkFile,
                    needsUnknownSourcesPermission = false
                )
            }
            ApkInstallResult.PermissionSettingsOpened -> {
                _uiState.value = UpdateUiState.ReadyToInstall(
                    info = info,
                    apkFile = apkFile,
                    needsUnknownSourcesPermission = true
                )
            }
            is ApkInstallResult.Error -> {
                _uiState.value = UpdateUiState.Error(
                    message = installResult.message,
                    info = info
                )
            }
        }
    }

    private fun recordPendingInstallMarker(info: AppUpdateInfo) {
        val preInstallUpdateMs = getInstalledPackageLastUpdateTimeMs()
        prefs.edit().apply {
            if (info.remoteRunId > 0L) {
                putLong(KEY_PENDING_RUN_ID, info.remoteRunId)
            } else {
                remove(KEY_PENDING_RUN_ID)
            }
            if (info.remoteVersionName.isNotBlank()) {
                putString(KEY_PENDING_VERSION_NAME, info.remoteVersionName)
            } else {
                remove(KEY_PENDING_VERSION_NAME)
            }
            putLong(KEY_PENDING_PRE_INSTALL_UPDATE_TIME_MS, preInstallUpdateMs)
        }.apply()
    }

    private suspend fun fetchLatestUpdateInfo(): AppUpdateInfo? {
        val repoSlug = updateRepo.trim().trim('/')
        if (repoSlug.isEmpty() || !repoSlug.contains('/')) {
            throw IOException("Update repository is not configured.")
        }

        val token = suspendRunCatching { tokenProvider() }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val releaseCandidate = fetchLatestReleaseUpdateInfo(repoSlug, token)
        val includeNightlyBuilds = suspendRunCatching { includeNightlyBuildsProvider() }
            .getOrDefault(false)
        val workflowCandidate = if (includeNightlyBuilds) {
            suspendRunCatching {
                fetchLatestWorkflowArtifactUpdateInfo(repoSlug, token)
            }.getOrNull()
        } else {
            null
        }

        return selectBestUpdateCandidate(
            releaseCandidate = releaseCandidate,
            workflowCandidate = workflowCandidate
        )
    }

    private suspend fun fetchLatestReleaseUpdateInfo(
        repoSlug: String,
        token: String?
    ): AppUpdateInfo? {
        val baseUrl = apiBaseUrl.trimEnd('/')
        val latestUrl = "$baseUrl/repos/$repoSlug/releases/latest"

        val release: GitHubReleaseDto = run {
            val latestBody = fetchTextWithAuthFallback(
                url = latestUrl,
                acceptHeader = "application/vnd.github+json",
                token = token
            )
            val parsedLatest = if (!latestBody.isNullOrBlank()) {
                suspendRunCatching {
                    json.decodeFromString(GitHubReleaseDto.serializer(), latestBody)
                }.getOrNull()?.takeIf { !it.draft && !it.prerelease && it.assets.isNotEmpty() }
            } else {
                null
            }
            if (parsedLatest != null) {
                parsedLatest
            } else {
                val listUrl = "$baseUrl/repos/$repoSlug/releases?per_page=5"
                val listBody = suspendRunCatching {
                    fetchTextWithAuthFallback(
                        url = listUrl,
                        acceptHeader = "application/vnd.github+json",
                        token = token
                    )
                }.getOrNull()
                if (!listBody.isNullOrBlank()) {
                    suspendRunCatching {
                        json.decodeFromString(ListSerializer(GitHubReleaseDto.serializer()), listBody)
                            .firstOrNull { !it.draft && !it.prerelease && it.assets.isNotEmpty() }
                    }.getOrNull()
                } else {
                    null
                }
            }
        } ?: return null

        val manifestAsset = release.assets.firstOrNull {
            it.name.equals(UPDATE_MANIFEST_FILE, ignoreCase = true)
        }

        val manifest = if (manifestAsset != null) {
            suspendRunCatching {
                val manifestJson = fetchAssetText(manifestAsset, token)
                if (!manifestJson.isNullOrBlank()) {
                    json.decodeFromString(UpdateManifestDto.serializer(), manifestJson)
                } else {
                    null
                }
            }.getOrNull()
        } else {
            null
        }

        val preferredApkName = manifest?.apkFileName?.takeIf { it.isNotBlank() }
            ?: manifest?.apkUrl?.substringAfterLast('/')?.takeIf { it.endsWith(".apk", ignoreCase = true) }

        val apkAsset = selectApkAsset(
            assets = release.assets,
            preferredFileName = preferredApkName,
            preferRelease = preferRelease
        ) ?: return null

        val resolvedVersionName = manifest?.versionName
            ?.trim()
            ?.removePrefix("v")
            ?.removePrefix("V")
            ?.takeIf { it.isNotEmpty() }
            ?: release.tag_name.trim().removePrefix("v").removePrefix("V").ifEmpty { release.name.trim() }

        val resolvedVersionCode = manifest?.versionCode
            ?.takeIf { it > 0 }
            ?: inferVersionCodeFromTag(release.tag_name.ifBlank { resolvedVersionName })

        if (resolvedVersionCode <= 0) return null

        val structuredNotes = resolveStructuredOtaNotes(
            manifestWhatsNew = manifest?.whatsNew.orEmpty(),
            manifestWhatsFixed = manifest?.whatsFixed.orEmpty(),
            manifestChangelog = manifest?.changelog,
            manifestReleaseNotes = manifest?.releaseNotes,
            releaseBody = release.body,
            fallbackSummary = "Latest Codevean release ($resolvedVersionName)."
        )

        val publishedIso = manifest?.publishedAt?.takeIf { it.isNotBlank() }
            ?: release.published_at.ifBlank { release.created_at }
        val publishedMs = parseIso8601EpochMs(publishedIso)
        val requireExpectedSha256 = manifest?.requireApkSha256 == true ||
            !manifest?.apkSha256.isNullOrBlank()
        val resolvedExpectedSha256 = if (manifest != null && !manifest.apkSha256.isBlank()) {
            normalizeSha256Hex(manifest.apkSha256)
        } else {
            normalizeSha256Hex(manifest?.apkSha256)
                ?: if (requireExpectedSha256) null else parseSha256FromReleaseBody(release.body)
        }

        return AppUpdateInfo(
            currentVersionCode = currentVersionCode,
            currentVersionName = currentVersionName,
            remoteVersionCode = resolvedVersionCode,
            remoteVersionName = resolvedVersionName,
            changelog = structuredNotes.combinedChangelog,
            apkFileName = apkAsset.name,
            apkBrowserDownloadUrl = apkAsset.browser_download_url,
            apkApiAssetUrl = apkAsset.url,
            apkSizeBytes = apkAsset.size.coerceAtLeast(0L),
            remoteRunId = manifest?.runId ?: 0L,
            remoteCommitSha = manifest?.commitSha.orEmpty(),
            publishedAtEpochMs = publishedMs,
            expectedSha256 = resolvedExpectedSha256,
            requireExpectedSha256 = requireExpectedSha256,
            whatsNew = structuredNotes.whatsNew,
            whatsFixed = structuredNotes.whatsFixed,
            isOfficialRelease = true
        )
    }

    private suspend fun fetchLatestWorkflowArtifactUpdateInfo(
        repoSlug: String,
        token: String?
    ): AppUpdateInfo? {
        val baseUrl = apiBaseUrl.trimEnd('/')
        val runsUrl = "$baseUrl/repos/$repoSlug/actions/runs?per_page=20"
        val runsBody = fetchTextWithAuthFallback(
            url = runsUrl,
            acceptHeader = "application/vnd.github+json",
            token = token
        ) ?: return null

        val runsResponse = suspendRunCatching {
            json.decodeFromString(GitHubActionsRunsResponseDto.serializer(), runsBody)
        }.getOrNull() ?: return null

        val successfulRuns = runsResponse.workflow_runs.filter { run ->
            run.status.equals("completed", ignoreCase = true) &&
                run.conclusion.equals("success", ignoreCase = true) &&
                run.id > 0L &&
                isWorkflowRunEligibleForVariant(run, preferRelease = preferRelease)
        }
        if (successfulRuns.isEmpty()) return null

        for (run in successfulRuns.take(8)) {
            val artifactsUrl = "$baseUrl/repos/$repoSlug/actions/runs/${run.id}/artifacts"
            val artifactsBody = suspendRunCatching {
                fetchTextWithAuthFallback(
                    url = artifactsUrl,
                    acceptHeader = "application/vnd.github+json",
                    token = token
                )
            }.getOrNull() ?: continue

            val artifactsResponse = suspendRunCatching {
                json.decodeFromString(GitHubActionsArtifactsResponseDto.serializer(), artifactsBody)
            }.getOrNull() ?: continue

            val apkArtifact = selectWorkflowApkArtifact(
                artifacts = artifactsResponse.artifacts,
                preferRelease = preferRelease
            ) ?: continue

            val runNum = run.run_number.coerceAtLeast(1)
            val inferredFromArtifact = inferVersionNameFromArtifactName(apkArtifact.name)
            val resolvedVersionName = inferredFromArtifact ?: "1.1.$runNum"
            val resolvedVersionCode = maxOf(
                100 + runNum,
                inferVersionCodeFromTag(resolvedVersionName)
            )
            val updatedMs = parseIso8601EpochMs(
                apkArtifact.updated_at.ifBlank { run.updated_at.ifBlank { run.created_at } }
            )
            val commitChangelog = if (run.head_sha.isNotBlank()) {
                fetchRecentCommitChangelog(
                    baseUrl = baseUrl,
                    repoSlug = repoSlug,
                    headSha = run.head_sha,
                    token = token
                )
            } else {
                null
            }
            val changelog = commitChangelog ?: "Latest fixes and improvements."

            val apiZipUrl = apkArtifact.archive_download_url.ifBlank {
                "$baseUrl/repos/$repoSlug/actions/artifacts/${apkArtifact.id}/zip"
            }
            val publicNightlyZipUrl = "${nightlyBaseUrl.trimEnd('/')}/$repoSlug/actions/runs/${run.id}/${apkArtifact.name}.zip"

            return AppUpdateInfo(
                currentVersionCode = currentVersionCode,
                currentVersionName = currentVersionName,
                remoteVersionCode = resolvedVersionCode,
                remoteVersionName = resolvedVersionName,
                changelog = changelog,
                apkFileName = "${apkArtifact.name}.apk",
                apkBrowserDownloadUrl = publicNightlyZipUrl,
                apkApiAssetUrl = apiZipUrl,
                apkSizeBytes = apkArtifact.size_in_bytes.coerceAtLeast(0L),
                remoteRunId = run.id,
                remoteCommitSha = run.head_sha,
                publishedAtEpochMs = updatedMs,
                remoteBuildNumber = runNum,
                whatsNew = listOfNotNull(sanitizeOtaNoteLine(changelog)),
                whatsFixed = emptyList(),
                isOfficialRelease = false
            )
        }
        return null
    }

    private suspend fun fetchRecentCommitChangelog(
        baseUrl: String,
        repoSlug: String,
        headSha: String,
        token: String?
    ): String? {
        val commitsUrl = "$baseUrl/repos/$repoSlug/commits?sha=${Uri.encode(headSha)}&per_page=5"
        val commitsBody = suspendRunCatching {
            fetchTextWithAuthFallback(
                url = commitsUrl,
                acceptHeader = "application/vnd.github+json",
                token = token
            )
        }.getOrNull() ?: return null

        val commits = suspendRunCatching {
            json.decodeFromString(ListSerializer(GitHubCommitListItemDto.serializer()), commitsBody)
        }.getOrNull().orEmpty()

        return formatCommitChangelogBullets(commits)
    }

    private fun selectBestUpdateCandidate(
        releaseCandidate: AppUpdateInfo?,
        workflowCandidate: AppUpdateInfo?
    ): AppUpdateInfo? {
        if (releaseCandidate == null) return workflowCandidate
        if (workflowCandidate == null) return releaseCandidate

        if (isSameUpdateVersion(releaseCandidate, workflowCandidate)) {
            return releaseCandidate
        }

        if (isRemoteUpdateNewer(releaseCandidate)) {
            return releaseCandidate
        }

        if (isRemoteUpdateNewer(workflowCandidate)) {
            return workflowCandidate
        }

        if (workflowCandidate.publishedAtEpochMs > 0L && releaseCandidate.publishedAtEpochMs > 0L) {
            if (workflowCandidate.publishedAtEpochMs > releaseCandidate.publishedAtEpochMs + 60_000L) {
                return workflowCandidate
            }
            return releaseCandidate
        }

        return if (workflowCandidate.remoteVersionCode > releaseCandidate.remoteVersionCode) {
            workflowCandidate
        } else {
            releaseCandidate
        }
    }

    private suspend fun fetchAssetText(
        asset: GitHubReleaseAssetDto,
        token: String?
    ): String? {
        if (!token.isNullOrBlank() && asset.url.isNotBlank()) {
            val apiText = fetchTextWithAuthFallback(
                url = asset.url,
                acceptHeader = "application/octet-stream",
                token = token
            )
            if (apiText != null) return apiText
        }
        if (asset.browser_download_url.isNotBlank()) {
            return fetchTextWithAuthFallback(
                url = asset.browser_download_url,
                acceptHeader = "application/json, text/plain, */*",
                token = null
            )
        }
        return null
    }

    private suspend fun fetchTextWithAuthFallback(
        url: String,
        acceptHeader: String,
        token: String?
    ): String? {
        val requestClient = okHttpClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        suspend fun execute(useToken: Boolean): Pair<Int, String> {
            val allowBearer = useToken &&
                !token.isNullOrBlank() &&
                isTrustedGitHubApiOrigin(url, apiBaseUrl)
            val req = Request.Builder()
                .url(url)
                .header("Accept", acceptHeader)
                .header("User-Agent", USER_AGENT)
                .apply {
                    if (allowBearer) {
                        header("Authorization", "Bearer $token")
                        header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                    }
                }
                .get()
                .build()
            requestClient.awaitResponse(req).use { response ->
                val body = response.body?.string().orEmpty()
                return response.code to body
            }
        }

        val (code, body) = execute(useToken = !token.isNullOrBlank())
        if (!token.isNullOrBlank() && code in setOf(401, 403, 404)) {
            val (retryCode, retryBody) = execute(useToken = false)
            return handleTextStatus(retryCode, retryBody)
        }
        return handleTextStatus(code, body)
    }

    private fun handleTextStatus(code: Int, body: String): String? = when (code) {
        in 200..299 -> body
        404 -> null
        403 -> throw IOException("GitHub API rate limit or access denied (HTTP 403). Sign in with GitHub or try again shortly.")
        else -> throw IOException("Update server returned HTTP $code.")
    }

    private suspend fun streamApkToCache(info: AppUpdateInfo): File {
        val token = suspendRunCatching { tokenProvider() }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        val useApiAsset = !token.isNullOrBlank() && info.apkApiAssetUrl.isNotBlank()
        val downloadUrl = if (useApiAsset) info.apkApiAssetUrl else info.apkBrowserDownloadUrl
        if (downloadUrl.isBlank()) {
            throw IOException("Release is missing a downloadable APK URL.")
        }

        val downloadClient = okHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val updatesDir = File(appContext.cacheDir, UPDATES_CACHE_DIR).apply {
            if (!exists()) mkdirs()
        }
        val partFile = File(updatesDir, "$UPDATE_APK_FILE_NAME.part")
        val targetFile = File(updatesDir, UPDATE_APK_FILE_NAME)
        if (partFile.exists()) partFile.delete()

        fun buildRequest(url: String, withAuth: Boolean): Request {
            val allowBearer = withAuth &&
                !token.isNullOrBlank() &&
                isTrustedGitHubApiOrigin(url, apiBaseUrl)
            return Request.Builder()
                .url(url)
                .header("Accept", resolveApkDownloadAcceptHeader(url = url, isApiAsset = allowBearer))
                .header("User-Agent", USER_AGENT)
                .apply {
                    if (allowBearer) {
                        header("Authorization", "Bearer $token")
                        header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                    }
                }
                .get()
                .build()
        }

        val primaryResponse = downloadClient.awaitResponse(buildRequest(downloadUrl, withAuth = useApiAsset))
        val primaryContentType = primaryResponse.header("Content-Type")
        val shouldFallbackToBrowserUrl = useApiAsset &&
            info.apkBrowserDownloadUrl.isNotBlank() &&
            (!primaryResponse.isSuccessful || isNonBinaryContentType(primaryContentType))
        val activeResponse = if (shouldFallbackToBrowserUrl) {
            primaryResponse.close()
            downloadClient.awaitResponse(buildRequest(info.apkBrowserDownloadUrl, withAuth = false))
        } else {
            primaryResponse
        }

        activeResponse.use { response ->
            if (!response.isSuccessful) {
                throw IOException("APK download failed (HTTP ${response.code}).")
            }
            val activeContentType = response.header("Content-Type")
            if (isNonBinaryContentType(activeContentType)) {
                throw IOException(
                    "Update server returned non-APK content (${activeContentType ?: "unknown"}). Please try again."
                )
            }
            val body = response.body ?: throw IOException("Empty APK download response.")
            val totalBytes = body.contentLength().takeIf { it > 0L } ?: info.apkSizeBytes.coerceAtLeast(0L)

            try {
                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var lastReportedBytes = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            if (read == 0) continue
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (downloaded - lastReportedBytes >= PROGRESS_REPORT_STEP_BYTES ||
                                (totalBytes > 0L && downloaded >= totalBytes)
                            ) {
                                lastReportedBytes = downloaded
                                val progress = if (totalBytes > 0L) {
                                    (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    -1f
                                }
                                _uiState.value = UpdateUiState.Downloading(
                                    info = info,
                                    progress = progress,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes
                                )
                            }
                        }
                        output.flush()
                    }
                }
            } catch (t: Throwable) {
                suspendRunCatching { partFile.delete() }
                if (t is CancellationException) throw t
                throw t
            }
        }

        if (!partFile.exists() || partFile.length() <= 0L) {
            suspendRunCatching { partFile.delete() }
            throw IOException("Downloaded APK file was empty.")
        }

        val stagedApkFile = File(updatesDir, STAGED_UPDATE_APK_FILE_NAME)
        if (stagedApkFile.exists()) stagedApkFile.delete()
        val callContext = currentCoroutineContext()
        val extractedInnerApk = extractInnerApkIfWrapperZip(
            downloadedFile = partFile,
            destApkFile = stagedApkFile,
            checkCancelled = { callContext.ensureActive() },
            preferRelease = preferRelease
        )
        val finalSourceFile = if (extractedInnerApk && stagedApkFile.exists() && stagedApkFile.length() > 0L) {
            suspendRunCatching { partFile.delete() }
            stagedApkFile
        } else {
            suspendRunCatching { stagedApkFile.delete() }
            if (!partFile.renameTo(stagedApkFile)) {
                partFile.copyTo(stagedApkFile, overwrite = true)
                suspendRunCatching { partFile.delete() }
            }
            stagedApkFile
        }

        if (!isValidApkArchive(finalSourceFile)) {
            val badSize = ApkInstaller.formatSize(finalSourceFile.length())
            suspendRunCatching { finalSourceFile.delete() }
            suspendRunCatching { targetFile.delete() }
            throw IOException(
                "Downloaded update file is not a valid Android APK ($badSize). Please retry the download."
            )
        }

        val requireExpectedSha256 = info.isOfficialRelease && info.requireExpectedSha256
        val validationError = if (apkValidator != null) {
            verifyApkSha256(
                apkFile = finalSourceFile,
                expectedSha256 = info.expectedSha256,
                requireExpectedSha256 = requireExpectedSha256
            ) ?: apkValidator.invoke(appContext, finalSourceFile)
        } else {
            validateApkForInstall(
                context = appContext,
                apkFile = finalSourceFile,
                currentVersionCode = currentVersionCode,
                expectedSha256 = info.expectedSha256,
                requireExpectedSha256 = requireExpectedSha256
            )
        }
        if (!validationError.isNullOrBlank()) {
            suspendRunCatching { finalSourceFile.delete() }
            suspendRunCatching { targetFile.delete() }
            throw IOException(validationError)
        }

        if (targetFile.exists() && !targetFile.delete()) {
            suspendRunCatching { finalSourceFile.delete() }
            throw IOException("Unable to replace previous cached update APK.")
        }
        if (!finalSourceFile.renameTo(targetFile)) {
            finalSourceFile.copyTo(targetFile, overwrite = true)
            suspendRunCatching { finalSourceFile.delete() }
        }
        return targetFile
    }

    private fun formatFriendlyError(err: Throwable): String = when (err) {
        is UnknownHostException -> "Offline — connect to the internet to check for updates."
        is SocketTimeoutException -> "Update request timed out. Please try again."
        else -> AdminDiagnosticsHelper.redactSensitiveTokens(
            err.message?.takeIf { it.isNotBlank() } ?: "Unable to check for updates right now."
        )
    }

    companion object {
        private const val TAG = "AppUpdateManager"
        private const val GITHUB_API_BASE_URL = "https://api.github.com"
        private const val GITHUB_API_VERSION = "2022-11-28"
        private const val USER_AGENT = "Codevean-Android"
        private const val PREFS_NAME = "codevean_app_updates"
        private const val KEY_LAST_CHECKED_MS = "last_update_check_ms"
        private const val KEY_LAST_INSTALLED_RUN_ID = "last_installed_workflow_run_id"
        private const val KEY_LAST_INSTALLED_VERSION_NAME = "last_installed_version_name"
        private const val KEY_PENDING_RUN_ID = "pending_install_workflow_run_id"
        private const val KEY_PENDING_VERSION_NAME = "pending_install_version_name"
        private const val KEY_PENDING_PRE_INSTALL_UPDATE_TIME_MS = "pending_install_pre_update_time_ms"
        private const val UPDATES_CACHE_DIR = "updates"
        private const val UPDATE_APK_FILE_NAME = "codevean-update.apk"
        private const val STAGED_UPDATE_APK_FILE_NAME = "codevean-update-staged.apk"
        private const val UPDATE_MANIFEST_FILE = "update.json"
        private const val PROGRESS_REPORT_STEP_BYTES = 64 * 1024L
        internal const val MAX_EXTRACTED_APK_BYTES = 150L * 1024L * 1024L
        internal const val CHECK_THROTTLE_MS = 30L * 60L * 1000L

        internal data class ResolvedOtaNotes(
            val whatsNew: List<String>,
            val whatsFixed: List<String>,
            val combinedChangelog: String
        )

        private val OTA_TRAILING_HASH_REGEX = Regex("""\s*\(([0-9a-f]{7,40})\)\s*""", RegexOption.IGNORE_CASE)
        private val OTA_COMMIT_HASH_REGEX = Regex("""\b[0-9a-f]{7,40}\b""", RegexOption.IGNORE_CASE)
        private val OTA_WORKFLOW_REGEX = Regex("""(?i)\b[\w.-]*\.ya?ml\b|\.github/workflows/?[\w./-]*""")

        internal fun sanitizeOtaNoteLine(raw: String): String? {
            var line = raw.trim()
                .removePrefix("-")
                .removePrefix("*")
                .removePrefix("•")
                .trim()
            if (line.isEmpty()) return null
            val lower = line.lowercase(Locale.US)
            if (lower.startsWith("sha-256:") ||
                lower.startsWith("sha256:") ||
                lower.startsWith("### codevean") ||
                lower.startsWith("## what's new") ||
                lower.startsWith("## what's fixed") ||
                lower.startsWith("what's new") ||
                lower.startsWith("what's fixed") ||
                lower.startsWith("what’s new") ||
                lower.startsWith("what’s fixed") ||
                lower.startsWith("install `") ||
                lower.startsWith("direct apk")
            ) {
                return null
            }
            line = line
                .replace(OTA_TRAILING_HASH_REGEX, " ")
                .replace(OTA_COMMIT_HASH_REGEX, "")
                .replace(OTA_WORKFLOW_REGEX, "")
                .replace(Regex("""\s{2,}"""), " ")
                .trim()
                .trimEnd(':', ';')
                .trim()
            if (line.length < 3) return null
            return line
        }

        internal fun resolveStructuredOtaNotes(
            manifestWhatsNew: List<String>,
            manifestWhatsFixed: List<String>,
            manifestChangelog: String?,
            manifestReleaseNotes: String?,
            releaseBody: String?,
            fallbackSummary: String
        ): ResolvedOtaNotes {
            val cleanNew = manifestWhatsNew.mapNotNull(::sanitizeOtaNoteLine).distinct()
            val cleanFixed = manifestWhatsFixed.mapNotNull(::sanitizeOtaNoteLine).distinct()

            val rawFallbackText = manifestChangelog?.trim()?.takeIf { it.isNotEmpty() }
                ?: manifestReleaseNotes?.trim()?.takeIf { it.isNotEmpty() }
                ?: releaseBody?.trim()?.takeIf { it.isNotEmpty() }
                ?: fallbackSummary

            val sanitizedRawLines = rawFallbackText.lineSequence()
                .mapNotNull { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) return@mapNotNull null
                    val lower = trimmed.lowercase(Locale.US)
                    if (lower.startsWith("sha-256:") || lower.startsWith("sha256:")) return@mapNotNull null
                    trimmed
                        .replace(OTA_TRAILING_HASH_REGEX, "")
                        .replace(OTA_COMMIT_HASH_REGEX, "")
                        .replace(OTA_WORKFLOW_REGEX, "")
                        .replace(Regex("""\s{2,}"""), " ")
                        .trim()
                        .takeIf { it.isNotEmpty() }
                }
                .toList()

            val combined = if (cleanNew.isNotEmpty() || cleanFixed.isNotEmpty()) {
                val explicitClean = manifestChangelog?.trim()?.takeIf { it.isNotEmpty() }
                if (explicitClean != null && sanitizedRawLines.isNotEmpty()) {
                    sanitizedRawLines.joinToString("\n")
                } else {
                    buildList {
                        cleanNew.forEach { add("- $it") }
                        cleanFixed.forEach { add("- $it") }
                    }.joinToString("\n")
                }
            } else {
                sanitizedRawLines.joinToString("\n").ifBlank { fallbackSummary }
            }

            if (cleanNew.isNotEmpty() || cleanFixed.isNotEmpty()) {
                return ResolvedOtaNotes(
                    whatsNew = cleanNew,
                    whatsFixed = cleanFixed,
                    combinedChangelog = combined
                )
            }

            val parsedFromBody = parseSectionsFromText(rawFallbackText)
            return ResolvedOtaNotes(
                whatsNew = parsedFromBody.first,
                whatsFixed = parsedFromBody.second,
                combinedChangelog = combined
            )
        }

        private fun parseSectionsFromText(raw: String): Pair<List<String>, List<String>> {
            val whatsNew = mutableListOf<String>()
            val whatsFixed = mutableListOf<String>()
            var mode = 0 // 0 = neutral/whatsNew, 1 = whatsNew, 2 = whatsFixed
            raw.lineSequence().forEach { rawLine ->
                val lower = rawLine.trim().lowercase(Locale.US)
                when {
                    lower.contains("what's new") || lower.contains("what’s new") -> mode = 1
                    lower.contains("what's fixed") || lower.contains("what’s fixed") -> mode = 2
                    else -> {
                        val clean = sanitizeOtaNoteLine(rawLine) ?: return@forEach
                        val looksLikeFix = mode == 2 || (
                            mode == 0 && (
                                clean.lowercase(Locale.US).startsWith("fix") ||
                                    clean.lowercase(Locale.US).startsWith("fixed ")
                                )
                            )
                        if (looksLikeFix) {
                            whatsFixed.add(clean)
                        } else {
                            whatsNew.add(clean)
                        }
                    }
                }
            }
            return whatsNew.distinct() to whatsFixed.distinct()
        }

        internal fun shouldAutoShowMainPagePopup(
            info: AppUpdateInfo,
            currentVersionCode: Int,
            dismissedUpdateVersionCode: Int
        ): Boolean =
            info.isOfficialRelease &&
                info.remoteVersionCode > currentVersionCode &&
                info.remoteVersionCode != dismissedUpdateVersionCode

        internal fun shouldPostUpdateNotification(
            info: AppUpdateInfo,
            currentVersionCode: Int,
            lastNotifiedVersionCode: Int
        ): Boolean =
            info.isOfficialRelease &&
                info.remoteVersionCode > currentVersionCode &&
                info.remoteVersionCode > lastNotifiedVersionCode

        internal fun formatCommitChangelogBullets(commits: List<GitHubCommitListItemDto>): String? {
            val bullets = commits
                .mapNotNull { item ->
                    val firstLine = item.commit.message
                        .lineSequence()
                        .firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (firstLine.isBlank() || firstLine.startsWith("Merge ", ignoreCase = true)) {
                        null
                    } else {
                        "- $firstLine"
                    }
                }
                .distinct()
                .take(5)
            return bullets.takeIf { it.isNotEmpty() }?.joinToString("\n")
        }

        internal fun isSameUpdateVersion(existing: AppUpdateInfo, incoming: AppUpdateInfo): Boolean {
            if (existing.remoteRunId > 0L && incoming.remoteRunId > 0L) {
                return existing.remoteRunId == incoming.remoteRunId
            }
            return existing.remoteVersionCode == incoming.remoteVersionCode &&
                existing.remoteVersionName == incoming.remoteVersionName
        }

        internal fun isWorkflowRunEligibleForVariant(
            run: GitHubActionsRunDto,
            preferRelease: Boolean = !BuildConfig.DEBUG
        ): Boolean {
            val name = run.name.trim()
            if (name.isEmpty()) return true
            val mentionsDebug = name.contains("debug", ignoreCase = true)
            val mentionsRelease = name.contains("release", ignoreCase = true)
            return if (preferRelease) {
                !(mentionsDebug && !mentionsRelease)
            } else {
                !(mentionsRelease && !mentionsDebug)
            }
        }

        internal fun selectApkAsset(
            assets: List<GitHubReleaseAssetDto>,
            preferredFileName: String? = null,
            preferRelease: Boolean = !BuildConfig.DEBUG
        ): GitHubReleaseAssetDto? {
            if (!preferredFileName.isNullOrBlank()) {
                val trimmed = preferredFileName.trim()
                val isMismatchedDebugForRelease = preferRelease &&
                    trimmed.contains("debug", ignoreCase = true) &&
                    !trimmed.contains("release", ignoreCase = true)
                if (!isMismatchedDebugForRelease) {
                    assets.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
                        ?.let { return it }
                }
            }
            val apkAssets = assets.filter { asset ->
                asset.name.endsWith(".apk", ignoreCase = true) &&
                    !asset.name.contains("unsigned", ignoreCase = true) &&
                    !asset.name.contains("androidTest", ignoreCase = true) &&
                    (!preferRelease || !asset.name.contains("debug", ignoreCase = true))
            }
            val primaryVariant = if (preferRelease) "release" else "debug"
            val fallbackVariant = if (preferRelease) "release" else "release"
            return apkAssets.firstOrNull {
                it.name.contains(primaryVariant, ignoreCase = true) &&
                    it.name.contains("arm64-v8a", ignoreCase = true)
            } ?: apkAssets.firstOrNull {
                it.name.contains(primaryVariant, ignoreCase = true)
            } ?: apkAssets.firstOrNull {
                it.name.contains("arm64-v8a", ignoreCase = true)
            } ?: apkAssets.firstOrNull {
                it.name.contains(fallbackVariant, ignoreCase = true)
            } ?: apkAssets.firstOrNull()
        }

        internal fun selectWorkflowApkArtifact(
            artifacts: List<GitHubActionsArtifactDto>,
            preferRelease: Boolean = !BuildConfig.DEBUG
        ): GitHubActionsArtifactDto? {
            val valid = artifacts.filter { artifact ->
                !artifact.expired &&
                    !artifact.name.contains("androidTest", ignoreCase = true) &&
                    if (preferRelease) {
                        !artifact.name.contains("debug", ignoreCase = true)
                    } else {
                        !artifact.name.contains("release", ignoreCase = true)
                    }
            }
            if (valid.isEmpty()) return null
            val primaryVariant = if (preferRelease) "release" else "debug"
            return valid.firstOrNull {
                it.name.contains(primaryVariant, ignoreCase = true)
            } ?: valid.firstOrNull {
                it.name.contains("apk", ignoreCase = true)
            } ?: valid.firstOrNull()
        }

        internal fun inferVersionNameFromArtifactName(artifactName: String): String? {
            val match = Regex("""v?(\d+\.\d+\.\d+)""").find(artifactName)
            return match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
        }

        /**
         * Returns the exact `Accept` header required by GitHub's download endpoints.
         * GitHub Release API assets (`GET /repos/{owner}/{repo}/releases/assets/{id}`) strictly
         * require exact `application/octet-stream` — compound Accept headers cause GitHub to
         * return HTTP 200 JSON asset metadata instead of redirecting to the APK binary.
         */
        internal fun resolveApkDownloadAcceptHeader(url: String, isApiAsset: Boolean): String =
            if (url.endsWith("/zip", ignoreCase = true)) {
                "application/vnd.github+json"
            } else if (isApiAsset) {
                "application/octet-stream"
            } else {
                "application/octet-stream"
            }

        internal fun isNonBinaryContentType(contentType: String?): Boolean {
            val normalized = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.US)
                ?: return false
            return normalized == "application/json" ||
                normalized == "application/problem+json" ||
                normalized == "text/html" ||
                normalized == "text/plain" ||
                normalized == "application/xml" ||
                normalized == "text/xml"
        }

        internal fun isValidApkArchive(apkFile: File): Boolean = runCatching {
            if (!apkFile.exists() || !apkFile.isFile || apkFile.length() < 32L) return false
            val magic = ByteArray(4)
            FileInputStream(apkFile).use { fis ->
                if (fis.read(magic) < 4) return false
            }
            val isPkZip = magic[0] == 0x50.toByte() &&
                magic[1] == 0x4B.toByte() &&
                magic[2] == 0x03.toByte() &&
                magic[3] == 0x04.toByte()
            if (!isPkZip) return false

            ZipFile(apkFile).use { zip ->
                zip.getEntry("AndroidManifest.xml") != null
            }
        }.getOrDefault(false)

        private val SHA256_EXACT_REGEX = Regex("""^[0-9a-fA-F]{64}$""")
        private val RELEASE_BODY_SHA256_REGEX = Regex(
            """(?i)\bSHA-?256\s*[:=]\s*`?([0-9a-f]{64})`?\b"""
        )

        internal fun normalizeSha256Hex(raw: String?): String? {
            val trimmed = raw?.trim()?.removePrefix("`")?.removeSuffix("`")?.trim() ?: return null
            if (!SHA256_EXACT_REGEX.matches(trimmed)) return null
            return trimmed.lowercase(Locale.US)
        }

        internal fun parseSha256FromReleaseBody(body: String?): String? {
            if (body.isNullOrBlank()) return null
            val match = RELEASE_BODY_SHA256_REGEX.find(body) ?: return null
            return match.groupValues.getOrNull(1)?.lowercase(Locale.US)
        }

        internal fun computeFileSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = fis.read(buffer)
                    if (read < 0) break
                    if (read > 0) digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { byte -> "%02x".format(Locale.US, byte) }
        }

        internal fun verifyApkSha256(
            apkFile: File,
            expectedSha256: String?,
            requireExpectedSha256: Boolean = false
        ): String? {
            if (expectedSha256.isNullOrBlank()) {
                Log.w(
                    TAG,
                    "event=ota_sha256_missing require_expected_sha256=$requireExpectedSha256 file=${apkFile.name}"
                )
                if (requireExpectedSha256) {
                    runCatching { apkFile.delete() }
                    return "Official release update metadata requires an APK SHA-256 checksum; update aborted."
                }
                return null
            }
            val expectedNormalized = normalizeSha256Hex(expectedSha256)
            if (expectedNormalized == null) {
                runCatching { apkFile.delete() }
                return "Release SHA-256 checksum metadata is malformed; update aborted."
            }
            val actualSha256 = runCatching { computeFileSha256(apkFile) }.getOrNull()
            if (actualSha256 == null || !actualSha256.equals(expectedNormalized, ignoreCase = true)) {
                runCatching { apkFile.delete() }
                return "Downloaded APK SHA-256 checksum mismatch (expected ${expectedNormalized.take(12)}…, got ${actualSha256?.take(12) ?: "unavailable"}…). The file was removed; please retry."
            }
            return null
        }

        internal fun isTrustedGitHubApiOrigin(
            requestUrl: String,
            trustedApiBaseUrl: String = GITHUB_API_BASE_URL
        ): Boolean {
            val parsedTarget = requestUrl.trim().toHttpUrlOrNull() ?: return false
            val parsedTrusted = trustedApiBaseUrl.trim().toHttpUrlOrNull() ?: return false
            return parsedTarget.scheme.equals(parsedTrusted.scheme, ignoreCase = true) &&
                parsedTarget.host.equals(parsedTrusted.host, ignoreCase = true) &&
                parsedTarget.port == parsedTrusted.port
        }

        internal fun extractSigningCertSha256s(packageInfo: PackageInfo?): Set<String> {
            if (packageInfo == null) return emptySet()
            val signatures: Array<out Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val signingInfo = packageInfo.signingInfo
                when {
                    signingInfo == null -> {
                        @Suppress("DEPRECATION")
                        packageInfo.signatures
                    }
                    signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
                    else -> signingInfo.signingCertificateHistory
                        ?.takeIf { it.isNotEmpty() }
                        ?: signingInfo.apkContentsSigners
                }
            } else {
                @Suppress("DEPRECATION")
                packageInfo.signatures
            }
            if (signatures.isNullOrEmpty()) return emptySet()
            return signatures.mapNotNull { sig ->
                runCatching {
                    val digest = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
                    digest.joinToString("") { byte -> "%02x".format(Locale.US, byte) }
                }.getOrNull()
            }.toSet()
        }

        internal fun getInstalledSigningCertSha256s(context: Context): Set<String> {
            val pm = context.packageManager
            val info = runCatching {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                        pm.getPackageInfo(
                            context.packageName,
                            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                        )
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    else ->
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                }
            }.getOrNull()
            return extractSigningCertSha256s(info)
        }

        internal fun getArchiveSigningCertSha256s(context: Context, apkFile: File): Set<String> {
            if (!apkFile.isFile || apkFile.length() <= 0L) return emptySet()
            val pm = context.packageManager
            val info = runCatching {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                        pm.getPackageArchiveInfo(
                            apkFile.absolutePath,
                            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                        )
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ->
                        @Suppress("DEPRECATION")
                        pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
                    else ->
                        @Suppress("DEPRECATION")
                        pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
                }
            }.getOrNull()
            return extractSigningCertSha256s(info)
        }

        internal fun verifyApkSigningCertificate(
            context: Context,
            apkFile: File,
            installedCertsProvider: (Context) -> Set<String> = ::getInstalledSigningCertSha256s,
            archiveCertsProvider: (Context, File) -> Set<String> = ::getArchiveSigningCertSha256s
        ): String? {
            val installedCerts = runCatching { installedCertsProvider(context) }.getOrDefault(emptySet())
            val archiveCerts = runCatching { archiveCertsProvider(context, apkFile) }.getOrDefault(emptySet())
            if (installedCerts.isEmpty() || archiveCerts.isEmpty()) {
                runCatching { apkFile.delete() }
                return "Unable to verify downloaded APK signing certificate. The file was removed; update aborted."
            }
            val matches = archiveCerts.any { it in installedCerts }
            if (!matches) {
                runCatching { apkFile.delete() }
                return "Downloaded APK signing certificate does not match the installed Codevean app. The file was removed; update aborted."
            }
            return null
        }

        internal fun validateApkForInstall(
            context: Context,
            apkFile: File,
            currentVersionCode: Int = BuildConfig.VERSION_CODE,
            expectedSha256: String? = null,
            requireExpectedSha256: Boolean = false,
            installedCertsProvider: (Context) -> Set<String> = ::getInstalledSigningCertSha256s,
            archiveCertsProvider: (Context, File) -> Set<String> = ::getArchiveSigningCertSha256s
        ): String? {
            verifyApkSha256(
                apkFile = apkFile,
                expectedSha256 = expectedSha256,
                requireExpectedSha256 = requireExpectedSha256
            )?.let { return it }
            if (!isValidApkArchive(apkFile)) {
                runCatching { apkFile.delete() }
                return "Downloaded update file is not a valid Android APK (${ApkInstaller.formatSize(apkFile.length())})."
            }
            val meta = ApkInstaller.inspectApkMetadata(context, apkFile)
                ?: run {
                    runCatching { apkFile.delete() }
                    return "Downloaded APK could not be parsed by Android (${ApkInstaller.formatSize(apkFile.length())}). Please retry."
                }
            if (meta.packageName != context.packageName) {
                runCatching { apkFile.delete() }
                return "Downloaded APK package (${meta.packageName}) does not match ${context.packageName}."
            }
            if (meta.versionCode < currentVersionCode.toLong()) {
                runCatching { apkFile.delete() }
                return "Downloaded APK (build ${meta.versionCode}) is older than the installed version (build $currentVersionCode) and cannot downgrade."
            }
            verifyApkSigningCertificate(
                context = context,
                apkFile = apkFile,
                installedCertsProvider = installedCertsProvider,
                archiveCertsProvider = archiveCertsProvider
            )?.let { return it }
            return null
        }

        /**
         * Inspects [downloadedFile] to determine if it is a GitHub Actions artifact wrapper `.zip`
         * containing an inner `.apk` entry (rather than a direct `.apk` containing `AndroidManifest.xml`).
         * If an inner `.apk` entry is found, extracts it to [destApkFile] enforcing [maxExtractedBytes]
         * and returns `true`.
         */
        internal fun extractInnerApkIfWrapperZip(
            downloadedFile: File,
            destApkFile: File,
            maxExtractedBytes: Long = MAX_EXTRACTED_APK_BYTES,
            checkCancelled: () -> Unit = {},
            preferRelease: Boolean = !BuildConfig.DEBUG
        ): Boolean {
            if (!downloadedFile.exists() || downloadedFile.length() < 4L) return false
            val magic = ByteArray(4)
            try {
                FileInputStream(downloadedFile).use { fis ->
                    if (fis.read(magic) < 4) return false
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                return false
            }
            val isPkZip = magic[0] == 0x50.toByte() &&
                magic[1] == 0x4B.toByte() &&
                magic[2] == 0x03.toByte() &&
                magic[3] == 0x04.toByte()
            if (!isPkZip) return false

            return try {
                ZipFile(downloadedFile).use { zip ->
                    if (zip.getEntry("AndroidManifest.xml") != null || zip.getEntry("classes.dex") != null) {
                        // Top-level APK structure — downloadedFile is already an APK
                        return false
                    }
                    val apkEntries = zip.entries().asSequence()
                        .filter { entry ->
                            val name = entry.name.replace('\\', '/')
                            !entry.isDirectory &&
                                name.endsWith(".apk", ignoreCase = true) &&
                                !name.contains("unsigned", ignoreCase = true) &&
                                !name.contains("androidTest", ignoreCase = true) &&
                                (!preferRelease || !name.contains("debug", ignoreCase = true))
                        }
                        .toList()
                    val primaryVariant = if (preferRelease) "release" else "debug"
                    val chosenEntry = apkEntries.firstOrNull {
                        it.name.contains(primaryVariant, ignoreCase = true) &&
                            it.name.contains("arm64-v8a", ignoreCase = true)
                    } ?: apkEntries.firstOrNull {
                        it.name.contains(primaryVariant, ignoreCase = true)
                    } ?: apkEntries.firstOrNull {
                        it.name.contains("arm64-v8a", ignoreCase = true)
                    } ?: apkEntries.firstOrNull()
                        ?: return false

                    zip.getInputStream(chosenEntry).use { input ->
                        FileOutputStream(destApkFile).use { fos ->
                            val buffer = ByteArray(16 * 1024)
                            var extractedBytes = 0L
                            while (true) {
                                checkCancelled()
                                val read = input.read(buffer)
                                if (read < 0) break
                                if (read > 0) {
                                    extractedBytes += read
                                    if (extractedBytes > maxExtractedBytes) {
                                        throw IOException(
                                            "Extracted update APK exceeds ${ApkInstaller.formatSize(maxExtractedBytes)} safety limit."
                                        )
                                    }
                                    fos.write(buffer, 0, read)
                                }
                            }
                            fos.flush()
                        }
                    }
                    destApkFile.exists() && destApkFile.length() > 0L
                }
            } catch (ce: CancellationException) {
                runCatching { destApkFile.delete() }
                throw ce
            } catch (ioe: IOException) {
                runCatching { destApkFile.delete() }
                if (ioe.message?.contains("safety limit", ignoreCase = true) == true) {
                    throw ioe
                }
                false
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                runCatching { destApkFile.delete() }
                false
            }
        }

        internal fun inferVersionCodeFromTag(rawTag: String): Int {
            val cleaned = rawTag.trim().removePrefix("v").removePrefix("V")
            if (cleaned.isEmpty()) return 0
            val parts = cleaned.split('.', '-', '_').mapNotNull { it.toIntOrNull() }
            if (parts.size >= 3 && parts[0] == 1 && (parts[1] == 0 || parts[1] == 1)) {
                return 100 + parts[2]
            }
            return when (parts.size) {
                0 -> 0
                1 -> parts[0]
                2 -> parts[0] * 1000 + parts[1]
                else -> parts[0] * 10000 + parts[1] * 100 + parts[2]
            }
        }

        internal fun compareVersionNames(v1: String, v2: String): Int {
            val p1 = v1.trim().removePrefix("v").removePrefix("V")
                .split('.', '-', '_').mapNotNull { it.toIntOrNull() }
            val p2 = v2.trim().removePrefix("v").removePrefix("V")
                .split('.', '-', '_').mapNotNull { it.toIntOrNull() }
            val maxLen = maxOf(p1.size, p2.size)
            for (i in 0 until maxLen) {
                val a = p1.getOrElse(i) { 0 }
                val b = p2.getOrElse(i) { 0 }
                if (a != b) return a.compareTo(b)
            }
            return 0
        }

        internal fun parseIso8601EpochMs(rawIso: String?): Long {
            val cleaned = rawIso?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
            return runCatching { Instant.parse(cleaned).toEpochMilli() }
                .recoverCatching { OffsetDateTime.parse(cleaned).toInstant().toEpochMilli() }
                .getOrDefault(0L)
                .coerceAtLeast(0L)
        }

        private suspend fun OkHttpClient.awaitResponse(request: Request): Response =
            suspendCancellableCoroutine { cont ->
                val call = newCall(request)
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (cont.isActive) cont.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (cont.isActive) {
                            cont.resume(response)
                        } else {
                            response.close()
                        }
                    }
                })
            }
    }
}
