package com.sidvean.codevean.feature.tools

import android.content.Context
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.auth.AuthRepository
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.social.SocialApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates Founder-only admin tools inside Tools -> App settings:
 * Azure health pings, Founder OTA draft/publish, live logins, moderation reports,
 * Main Page announcements, server health checks, and background server alerts.
 */
internal class FounderAdminCoordinator(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ToolsUiState>,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
    private val gitHubApiClient: GitHubApiClient,
    private val multiProviderAiClient: MultiProviderAiClient,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val socialApiClient: SocialApiClient?
) {
    private var adminAzurePingJob: Job? = null
    private var draftFounderOtaJob: Job? = null
    private var publishFounderOtaJob: Job? = null
    private var adminLiveLoginsJob: Job? = null
    private var adminReportsJob: Job? = null
    private var adminAnnouncementJob: Job? = null
    private var founderServerHealthJob: Job? = null

    fun cancelFounderServerHealthJob() {
        founderServerHealthJob?.cancel()
    }

    fun pingAzureServices() {
        val copilotHealthUrl = AdminDiagnosticsHelper.resolveCopilotBridgeHealthUrl()
        val configuredRunnerUrl = uiState.value.settings.customRunnerUrl
        val runnerHealthUrl = AdminDiagnosticsHelper.resolveCloudRunnerHealthUrl(
            configuredRunnerUrl = configuredRunnerUrl
        )
        adminAzurePingJob?.cancel()
        adminAzurePingJob = scope.launch {
            uiState.update {
                it.copy(
                    adminAzurePing = AdminAzurePingState(
                        isPinging = true,
                        copilotStatus = AdminEndpointPingStatus.Pinging,
                        runnerStatus = AdminEndpointPingStatus.Pinging
                    )
                )
            }
            val copilotDeferred = async {
                executionRuntimeManager.pingServiceHealth(copilotHealthUrl)
            }
            val runnerDeferred = async {
                executionRuntimeManager.pingServiceHealth(runnerHealthUrl)
            }
            val copilotStatus = copilotDeferred.await()
            val runnerStatus = runnerDeferred.await()
            uiState.update {
                it.copy(
                    adminAzurePing = AdminAzurePingState(
                        isPinging = false,
                        copilotStatus = copilotStatus,
                        runnerStatus = runnerStatus
                    )
                )
            }
        }
    }

    fun onFounderOtaVersionTagChanged(tag: String) {
        uiState.update { state ->
            state.copy(
                founderOta = state.founderOta.copy(
                    versionTag = tag.take(32),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun onFounderOtaWhatsNewChanged(text: String) {
        uiState.update { state ->
            state.copy(
                founderOta = state.founderOta.copy(
                    whatsNewText = text.take(1_500),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun onFounderOtaWhatsFixedChanged(text: String) {
        uiState.update { state ->
            state.copy(
                founderOta = state.founderOta.copy(
                    whatsFixedText = text.take(1_500),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun requestConfirmPublishFounderOta() {
        val auth = authRepository.authState.value
        if (!auth.isGitHubConnected ||
            !com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        ) {
            return
        }
        val state = uiState.value.founderOta
        if (state.isPublishing || state.isDraftingWithCopilot) return
        uiState.update {
            it.copy(
                founderOta = it.founderOta.copy(
                    isPublishConfirmVisible = true,
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun dismissConfirmPublishFounderOta() {
        uiState.update {
            it.copy(founderOta = it.founderOta.copy(isPublishConfirmVisible = false))
        }
    }

    fun draftFounderOtaWithCopilot() {
        val auth = authRepository.authState.value
        if (!auth.isGitHubConnected ||
            !com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        ) {
            return
        }
        val slug = BuildConfig.UPDATE_REPO.trim().trim('/')
        val owner = slug.substringBefore('/', "").trim()
        val repo = slug.substringAfter('/', "").trim()
        if (owner.isEmpty() || repo.isEmpty()) {
            uiState.update {
                it.copy(
                    founderOta = it.founderOta.copy(
                        statusMessage = "Update repository is not configured.",
                        isError = true
                    )
                )
            }
            return
        }
        val normalizedTag = FounderOtaPublisherState.normalizeVersionTag(
            rawTag = uiState.value.founderOta.versionTag,
            fallbackVersionName = BuildConfig.VERSION_NAME
        )

        draftFounderOtaJob?.cancel()
        draftFounderOtaJob = scope.launch {
            uiState.update {
                it.copy(
                    founderOta = it.founderOta.copy(
                        versionTag = normalizedTag,
                        isDraftingWithCopilot = true,
                        statusMessage = null,
                        isError = false
                    )
                )
            }

            val commitsResult = gitHubApiClient.listRecentCommits(
                owner = owner,
                repo = repo,
                perPage = 10
            )
            val commits = commitsResult.getOrElse { err ->
                uiState.update {
                    it.copy(
                        founderOta = it.founderOta.copy(
                            isDraftingWithCopilot = false,
                            statusMessage = err.message ?: "Unable to fetch recent commits.",
                            isError = true
                        )
                    )
                }
                return@launch
            }

            val filteredMessages = GitHubApiClient.filterUserFacingCommitMessages(
                commits.map { it.message }
            )
            if (filteredMessages.isEmpty()) {
                uiState.update {
                    it.copy(
                        founderOta = it.founderOta.copy(
                            isDraftingWithCopilot = false,
                            whatsFixedText = it.founderOta.whatsFixedText.ifBlank {
                                "General performance and stability improvements."
                            },
                            statusMessage = "No feature commits found — added default stability summary.",
                            isError = false
                        )
                    )
                }
                return@launch
            }

            val copilotResult = multiProviderAiClient.draftReleaseNotesWithCopilot(
                commitMessages = filteredMessages,
                versionTag = normalizedTag,
                bridgeBaseUrl = BuildConfig.DEFAULT_COPILOT_BRIDGE_URL
            )
            copilotResult.fold(
                onSuccess = { drafted ->
                    uiState.update {
                        it.copy(
                            founderOta = it.founderOta.copy(
                                isDraftingWithCopilot = false,
                                whatsNewText = drafted.whatsNew.joinToString("\n"),
                                whatsFixedText = drafted.whatsFixed.joinToString("\n"),
                                statusMessage = "Copilot drafted release notes — review & edit before publishing.",
                                isError = false
                            )
                        )
                    }
                },
                onFailure = { err ->
                    uiState.update {
                        it.copy(
                            founderOta = it.founderOta.copy(
                                isDraftingWithCopilot = false,
                                statusMessage = err.message ?: "Unable to draft release notes with Copilot.",
                                isError = true
                            )
                        )
                    }
                }
            )
        }
    }

    fun publishFounderOtaUpdate() {
        val auth = authRepository.authState.value
        if (!auth.isGitHubConnected ||
            !com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        ) {
            return
        }
        val slug = BuildConfig.UPDATE_REPO.trim().trim('/')
        val owner = slug.substringBefore('/', "").trim()
        val repo = slug.substringAfter('/', "").trim()
        if (owner.isEmpty() || repo.isEmpty()) {
            uiState.update {
                it.copy(
                    founderOta = it.founderOta.copy(
                        isPublishConfirmVisible = false,
                        statusMessage = "Update repository is not configured.",
                        isError = true
                    )
                )
            }
            return
        }

        val currentOta = uiState.value.founderOta
        val normalizedTag = FounderOtaPublisherState.normalizeVersionTag(
            rawTag = currentOta.versionTag,
            fallbackVersionName = BuildConfig.VERSION_NAME
        )
        val whatsNewItems = currentOta.parsedWhatsNewItems
        val whatsFixedItems = currentOta.parsedWhatsFixedItems.ifEmpty {
            if (whatsNewItems.isEmpty()) listOf("General performance and stability improvements.") else emptyList()
        }

        publishFounderOtaJob?.cancel()
        publishFounderOtaJob = scope.launch {
            uiState.update {
                it.copy(
                    founderOta = it.founderOta.copy(
                        versionTag = normalizedTag,
                        isPublishConfirmVisible = false,
                        isPublishing = true,
                        statusMessage = null,
                        isError = false
                    )
                )
            }

            val dispatchInputs = buildMap {
                put("publish_ota", "true")
                put("release_tag", normalizedTag)
                put("whats_new", whatsNewItems.joinToString("\n"))
                put("whats_fixed", whatsFixedItems.joinToString("\n"))
            }

            val result = gitHubApiClient.triggerWorkflowDispatch(
                owner = owner,
                repo = repo,
                workflowId = FOUNDER_OTA_WORKFLOW_FILE,
                ref = "main",
                inputs = dispatchInputs
            )
            result.fold(
                onSuccess = {
                    uiState.update {
                        it.copy(
                            founderOta = it.founderOta.copy(
                                isPublishing = false,
                                statusMessage = "Update $normalizedTag queued — will go live in ~3 min",
                                isError = false
                            )
                        )
                    }
                },
                onFailure = { err ->
                    uiState.update {
                        it.copy(
                            founderOta = it.founderOta.copy(
                                isPublishing = false,
                                statusMessage = err.message ?: "Unable to queue OTA release.",
                                isError = true
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Founder-only loader for `GET /admin/logins?limit=50`.
     * Strictly checks [ProfileIdentityPolicy.isFounderAccount] before dispatching any request.
     */
    fun refreshAdminLiveLogins(limit: Int = 50) {
        val auth = authRepository.authState.value
        val isFounder = auth.isGitHubConnected &&
            com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        if (!isFounder) {
            uiState.update {
                it.copy(
                    adminLiveLogins = AdminLiveLoginsUiState(
                        isLoading = false,
                        hasLoadedOnce = true,
                        events = emptyList(),
                        errorMessage = "Users list is restricted to the Founder account."
                    )
                )
            }
            return
        }

        val client = socialApiClient
        if (client == null) {
            uiState.update {
                it.copy(
                    adminLiveLogins = it.adminLiveLogins.copy(
                        isLoading = false,
                        hasLoadedOnce = true,
                        errorMessage = "Social API client is unavailable."
                    )
                )
            }
            return
        }

        adminLiveLoginsJob?.cancel()
        adminLiveLoginsJob = scope.launch {
            uiState.update {
                it.copy(
                    adminLiveLogins = it.adminLiveLogins.copy(
                        isLoading = true,
                        errorMessage = null
                    )
                )
            }
            val result = client.getAdminLoginEvents(limit = limit)
            result.fold(
                onSuccess = { events ->
                    val dedupedSorted = com.sidvean.codevean.core.data.social.deduplicateAdminLoginUsers(events)
                    uiState.update {
                        it.copy(
                            adminLiveLogins = AdminLiveLoginsUiState(
                                isLoading = false,
                                hasLoadedOnce = true,
                                events = dedupedSorted,
                                errorMessage = null,
                                lastRefreshedEpochMs = System.currentTimeMillis()
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val safeMessage = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to load users."
                    )
                    uiState.update {
                        it.copy(
                            adminLiveLogins = it.adminLiveLogins.copy(
                                isLoading = false,
                                hasLoadedOnce = true,
                                errorMessage = safeMessage
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Founder-only loader for `GET /admin/reports?limit=50`.
     */
    fun refreshAdminReports(limit: Int = 50) {
        val signedIn = authRepository.authState.value.gitHubUsername
        val isFounder = com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)
        if (!isFounder) {
            uiState.update {
                it.copy(
                    adminReports = AdminReportsUiState(
                        isLoading = false,
                        hasLoadedOnce = true,
                        reports = emptyList(),
                        errorMessage = "Reports inbox is restricted to the Founder account."
                    )
                )
            }
            return
        }
        val client = socialApiClient
        if (client == null) {
            uiState.update {
                it.copy(
                    adminReports = it.adminReports.copy(
                        isLoading = false,
                        hasLoadedOnce = true,
                        errorMessage = "Social API client is unavailable."
                    )
                )
            }
            return
        }

        adminReportsJob?.cancel()
        adminReportsJob = scope.launch {
            uiState.update {
                it.copy(
                    adminReports = it.adminReports.copy(
                        isLoading = true,
                        errorMessage = null,
                        statusMessage = null
                    )
                )
            }
            client.getAdminReports(limit = limit).fold(
                onSuccess = { reports ->
                    val sorted = reports.sortedWith(
                        compareBy<com.sidvean.codevean.core.data.social.AdminReportItem> { it.isResolved }
                            .thenByDescending { it.createdAtEpochMs }
                    )
                    uiState.update {
                        it.copy(
                            adminReports = AdminReportsUiState(
                                isLoading = false,
                                hasLoadedOnce = true,
                                reports = sorted,
                                errorMessage = null,
                                lastRefreshedEpochMs = System.currentTimeMillis()
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val safeMessage = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to load moderation reports."
                    )
                    uiState.update {
                        it.copy(
                            adminReports = it.adminReports.copy(
                                isLoading = false,
                                hasLoadedOnce = true,
                                errorMessage = safeMessage
                            )
                        )
                    }
                }
            )
        }
    }

    fun dismissAdminReport(reportId: String) {
        val auth = authRepository.authState.value
        val isFounder = auth.isGitHubConnected &&
            com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        if (!isFounder) return
        val client = socialApiClient ?: return
        val cleanId = reportId.trim()
        if (cleanId.isEmpty() || cleanId in uiState.value.adminReports.busyReportIds) return

        scope.launch {
            uiState.update {
                it.copy(
                    adminReports = it.adminReports.copy(
                        busyReportIds = it.adminReports.busyReportIds + cleanId,
                        errorMessage = null,
                        statusMessage = null
                    )
                )
            }
            client.resolveAdminReport(cleanId).fold(
                onSuccess = {
                    uiState.update { state ->
                        val updated = state.adminReports.reports.map { report ->
                            if (report.id == cleanId) report.copy(status = "resolved") else report
                        }
                        state.copy(
                            adminReports = state.adminReports.copy(
                                reports = updated,
                                busyReportIds = state.adminReports.busyReportIds - cleanId,
                                statusMessage = "Report dismissed."
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val safeMessage = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to resolve report."
                    )
                    uiState.update { state ->
                        state.copy(
                            adminReports = state.adminReports.copy(
                                busyReportIds = state.adminReports.busyReportIds - cleanId,
                                errorMessage = safeMessage
                            )
                        )
                    }
                }
            )
        }
    }

    fun deleteStoryAndResolveAdminReport(reportId: String, storyId: String) {
        val signedIn = authRepository.authState.value.gitHubUsername
        if (!com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(signedIn)) return
        val client = socialApiClient ?: return
        val cleanReportId = reportId.trim()
        val cleanStoryId = storyId.trim()
        if (cleanReportId.isEmpty() || cleanStoryId.isEmpty()) return
        if (cleanReportId in uiState.value.adminReports.busyReportIds) return

        scope.launch {
            uiState.update {
                it.copy(
                    adminReports = it.adminReports.copy(
                        busyReportIds = it.adminReports.busyReportIds + cleanReportId,
                        errorMessage = null,
                        statusMessage = null
                    )
                )
            }
            val deleteResult = client.adminDeleteStory(cleanStoryId)
            val deleteErr = deleteResult.exceptionOrNull()
            // Proceed to resolve if story deleted OR already gone (404).
            val isDeletedOrGone = deleteResult.isSuccess ||
                (deleteErr as? com.sidvean.codevean.core.data.social.SocialApiException)?.isNotFound404 == true
            if (!isDeletedOrGone) {
                val safeMessage = AdminDiagnosticsHelper.redactSensitiveTokens(
                    deleteErr?.message?.takeIf { it.isNotBlank() } ?: "Unable to delete reported story."
                )
                uiState.update { state ->
                    state.copy(
                        adminReports = state.adminReports.copy(
                            busyReportIds = state.adminReports.busyReportIds - cleanReportId,
                            errorMessage = safeMessage
                        )
                    )
                }
                return@launch
            }
            client.resolveAdminReport(cleanReportId).fold(
                onSuccess = {
                    uiState.update { state ->
                        val updated = state.adminReports.reports.map { report ->
                            if (report.id == cleanReportId) report.copy(status = "resolved") else report
                        }
                        state.copy(
                            adminReports = state.adminReports.copy(
                                reports = updated,
                                busyReportIds = state.adminReports.busyReportIds - cleanReportId,
                                statusMessage = "Story deleted and report resolved."
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val safeMessage = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Story deleted, but resolving report failed."
                    )
                    uiState.update { state ->
                        state.copy(
                            adminReports = state.adminReports.copy(
                                busyReportIds = state.adminReports.busyReportIds - cleanReportId,
                                errorMessage = safeMessage
                            )
                        )
                    }
                }
            )
        }
    }

    fun onAdminAnnouncementTitleChanged(value: String) {
        uiState.update {
            it.copy(
                adminAnnouncement = it.adminAnnouncement.copy(
                    title = value.take(80),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun onAdminAnnouncementMessageChanged(value: String) {
        uiState.update {
            it.copy(
                adminAnnouncement = it.adminAnnouncement.copy(
                    message = value.take(280),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun onAdminAnnouncementCtaLabelChanged(value: String) {
        uiState.update {
            it.copy(
                adminAnnouncement = it.adminAnnouncement.copy(
                    ctaLabel = value.take(36),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    fun onAdminAnnouncementCtaUrlChanged(value: String) {
        uiState.update {
            it.copy(
                adminAnnouncement = it.adminAnnouncement.copy(
                    ctaUrl = value.take(256),
                    statusMessage = null,
                    isError = false
                )
            )
        }
    }

    /**
     * Founder-only broadcast of a new Main Page announcement (`POST /admin/announcements`).
     * Strictly checks [ProfileIdentityPolicy.isFounderAccount] and validates optional `https://` CTA URL.
     */
    fun publishFounderAnnouncement(onPublished: () -> Unit = {}) {
        val auth = authRepository.authState.value
        val isFounder = auth.isGitHubConnected &&
            com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        if (!isFounder) {
            uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        isPublishing = false,
                        statusMessage = "Announcements are restricted to the Founder account.",
                        isError = true
                    )
                )
            }
            return
        }

        val draft = uiState.value.adminAnnouncement
        if (draft.isBusy) return
        val cleanTitle = draft.title.trim()
        val cleanMessage = draft.message.trim()
        val cleanCtaLabel = draft.ctaLabel.trim()
        val rawCtaUrl = draft.ctaUrl.trim()

        if (cleanTitle.isEmpty()) {
            uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        statusMessage = "Enter a headline before broadcasting.",
                        isError = true
                    )
                )
            }
            return
        }
        if (cleanMessage.isEmpty()) {
            uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        statusMessage = "Enter a message before broadcasting.",
                        isError = true
                    )
                )
            }
            return
        }
        val safeCtaUrl = if (rawCtaUrl.isEmpty()) {
            ""
        } else {
            com.sidvean.codevean.core.data.social.SocialAnnouncement.sanitizeSafeHttpsUrl(rawCtaUrl)
                ?: run {
                    uiState.update {
                        it.copy(
                            adminAnnouncement = it.adminAnnouncement.copy(
                                statusMessage = "Action link must start with https://",
                                isError = true
                            )
                        )
                    }
                    return
                }
        }
        if (cleanCtaLabel.isNotEmpty() && safeCtaUrl.isEmpty()) {
            uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        statusMessage = "Add an https:// link for the action button or clear the label.",
                        isError = true
                    )
                )
            }
            return
        }
        val effectiveCtaLabel = if (safeCtaUrl.isNotEmpty() && cleanCtaLabel.isEmpty()) {
            "Open"
        } else {
            cleanCtaLabel
        }

        val client = socialApiClient
        if (client == null) {
            uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        statusMessage = "Social API client is unavailable.",
                        isError = true
                    )
                )
            }
            return
        }

        adminAnnouncementJob?.cancel()
        adminAnnouncementJob = scope.launch {
            uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        isPublishing = true,
                        statusMessage = null,
                        isError = false
                    )
                )
            }
            val result = client.publishAnnouncement(
                title = cleanTitle,
                message = cleanMessage,
                ctaLabel = effectiveCtaLabel,
                ctaUrl = safeCtaUrl
            )
            result.fold(
                onSuccess = {
                    uiState.update {
                        it.copy(
                            adminAnnouncement = AdminAnnouncementUiState(
                                statusMessage = "Announcement live on Main Page.",
                                isError = false
                            )
                        )
                    }
                    onPublished()
                },
                onFailure = { err ->
                    val safeMsg = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to broadcast announcement."
                    )
                    uiState.update {
                        it.copy(
                            adminAnnouncement = it.adminAnnouncement.copy(
                                isPublishing = false,
                                statusMessage = safeMsg,
                                isError = true
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Founder-only clear of the currently active announcement (`DELETE /admin/announcements/latest`).
     */
    fun clearFounderAnnouncement(onCleared: () -> Unit = {}) {
        val auth = authRepository.authState.value
        val isFounder = auth.isGitHubConnected &&
            com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        if (!isFounder) {
            uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        isClearing = false,
                        statusMessage = "Announcements are restricted to the Founder account.",
                        isError = true
                    )
                )
            }
            return
        }
        if (uiState.value.adminAnnouncement.isBusy) return

        val client = socialApiClient
        if (client == null) {
            uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        statusMessage = "Social API client is unavailable.",
                        isError = true
                    )
                )
            }
            return
        }

        adminAnnouncementJob?.cancel()
        adminAnnouncementJob = scope.launch {
            uiState.update {
                it.copy(
                    adminAnnouncement = it.adminAnnouncement.copy(
                        isClearing = true,
                        statusMessage = null,
                        isError = false
                    )
                )
            }
            val result = client.clearAnnouncement()
            result.fold(
                onSuccess = {
                    uiState.update {
                        it.copy(
                            adminAnnouncement = it.adminAnnouncement.copy(
                                isClearing = false,
                                statusMessage = "Active announcement cleared.",
                                isError = false
                            )
                        )
                    }
                    onCleared()
                },
                onFailure = { err ->
                    val safeMsg = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to clear active announcement."
                    )
                    uiState.update {
                        it.copy(
                            adminAnnouncement = it.adminAnnouncement.copy(
                                isClearing = false,
                                statusMessage = safeMsg,
                                isError = true
                            )
                        )
                    }
                }
            )
        }
    }

    /**
     * Founder-only loader for `GET /admin/system-health` + Bridge/Social/Runner `/health` probes.
     * Strictly gated to connected `@sidvean` so normal or signed-out users never trigger checks.
     */
    fun refreshFounderServerHealth() {
        val auth = authRepository.authState.value
        val isFounder = auth.isGitHubConnected &&
            com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        if (!isFounder) {
            founderServerHealthJob?.cancel()
            uiState.update { it.copy(founderServerHealth = FounderServerHealthUiState()) }
            return
        }
        val client = socialApiClient
        if (client == null) {
            uiState.update {
                it.copy(
                    founderServerHealth = it.founderServerHealth.copy(
                        isLoading = false,
                        hasLoadedOnce = true,
                        errorMessage = "Social API client is unavailable."
                    )
                )
            }
            return
        }

        founderServerHealthJob?.cancel()
        founderServerHealthJob = scope.launch {
            uiState.update {
                it.copy(
                    founderServerHealth = it.founderServerHealth.copy(
                        isLoading = true,
                        errorMessage = null
                    )
                )
            }
            runCatching { client.fetchFounderServerHealthReport() }.fold(
                onSuccess = { report ->
                    uiState.update {
                        it.copy(
                            founderServerHealth = FounderServerHealthUiState(
                                isLoading = false,
                                hasLoadedOnce = true,
                                report = report,
                                errorMessage = report.systemHealthError
                            )
                        )
                    }
                },
                onFailure = { err ->
                    val safeMsg = AdminDiagnosticsHelper.redactSensitiveTokens(
                        err.message?.takeIf { it.isNotBlank() } ?: "Unable to probe server health."
                    )
                    uiState.update {
                        it.copy(
                            founderServerHealth = it.founderServerHealth.copy(
                                isLoading = false,
                                hasLoadedOnce = true,
                                errorMessage = safeMsg
                            )
                        )
                    }
                }
            )
        }
    }

    fun setFounderServerAlertsEnabled(enabled: Boolean) {
        val auth = authRepository.authState.value
        val isFounder = auth.isGitHubConnected &&
            com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(auth.gitHubUsername)
        if (!isFounder) {
            com.sidvean.codevean.core.data.runtime.ServerHealthScheduler.cancel(appContext)
            return
        }
        scope.launch {
            settingsRepository.setFounderServerAlertsEnabled(enabled)
            com.sidvean.codevean.core.data.runtime.ServerHealthScheduler.sync(
                context = appContext,
                isFounderAccount = true,
                alertsEnabled = enabled
            )
        }
    }

    private companion object {
        const val FOUNDER_OTA_WORKFLOW_FILE = "release-apk.yml"
    }
}
