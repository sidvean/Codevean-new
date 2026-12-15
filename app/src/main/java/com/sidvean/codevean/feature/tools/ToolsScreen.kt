package com.sidvean.codevean.feature.tools

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.runtime.BackgroundJobRecord
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import java.util.Locale
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.CodeveanIndexHeader
import com.sidvean.codevean.core.designsystem.CodeveanStatusBadge
import com.sidvean.codevean.core.designsystem.CodeveanStatusGlyph
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.core.ui.ReportBugButton
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle

/**
 * Screen 10 — Connected Tools Hub.
 * Supports all 4 UI states (Loading, Empty, Content, Error), routes into AI Brain & API keys,
 * GitHub & CI/CD, Execution runtime info, Issues & milestones, App settings, and Keyboard accessory bar,
 * and strictly quarantines v2 experimental items as clean disabled rows.
 */
@Composable
fun ToolsScreen(
    uiState: ToolsUiState,
    onRetryLoad: () -> Unit,
    onOpenProjects: () -> Unit,
    onOpenAiBrain: () -> Unit,
    onOpenGitHubBuilds: () -> Unit,
    onOpenExecutionRuntime: () -> Unit,
    onDismissExecutionRuntime: () -> Unit,
    onOpenCloudShell: () -> Unit,
    onDismissCloudShell: () -> Unit,
    onStopCodespace: (String) -> Unit,
    onOpenIssuesMilestones: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenKeyboardAccessory: () -> Unit,
    onRefreshBackgroundJobs: () -> Unit = {},
    onApproveBackgroundJob: (String) -> Unit = {},
    onRejectBackgroundJob: (String) -> Unit = {},
    onNotificationPermissionChanged: () -> Unit = {},
    onViewWorkflowFailureLogs: (Long?) -> Unit = {},
    onFixWorkflowWithCore: (Long?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onNotificationPermissionChanged()
    }
    val requestNotificationPermissionIfNeeded: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !uiState.hasNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
        contentAlignment = Alignment.TopCenter
    ) {
        when (val state = uiState.screenState) {
            ToolsScreenState.Loading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator(
                        color = colors.textPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.tools_loading_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted
                    )
                }
            }

            is ToolsScreenState.Error -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .widthIn(max = 420.dp)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CodeveanStatusBadge(
                        label = "ERROR",
                        state = CodeveanStatusGlyph.ATTENTION
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PrimaryPillButton(
                            text = stringResource(R.string.projects_error_retry),
                            onClick = onRetryLoad,
                            testTag = "tools_error_retry_button"
                        )
                        ReportBugButton(
                            area = "Tools",
                            errorDetails = "${state.title}\n${state.message}",
                            summaryTitle = state.title,
                            minHeight = 48.dp,
                            testTag = "tools_error_report_bug_button"
                        )
                    }
                }
            }

            ToolsScreenState.Empty -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .widthIn(max = 420.dp)
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(colors.innerCardShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairlineStrong, colors.innerCardShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.GridView,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.tools_empty_title),
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontStyle = FontStyle.Italic
                        ),
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(22.dp))
                    PrimaryPillButton(
                        text = stringResource(R.string.weave_open_projects_cta),
                        onClick = onOpenProjects,
                        testTag = "tools_empty_open_projects_button"
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    SecondaryPillButton(
                        text = stringResource(R.string.account_app_settings),
                        onClick = onOpenAppSettings,
                        testTag = "tools_empty_app_settings_button"
                    )
                }
            }

            ToolsScreenState.Content -> {
                val isDeveloperMode = uiState.settings.developerModeEnabled
                val githubLogin = uiState.github.gitHubUserLogin
                val aiStatusLabel = if (uiState.hasGeminiApiKey) {
                    "${uiState.selectedAiProvider.shortLabel} · ${uiState.selectedModelDisplayName}"
                } else {
                    stringResource(R.string.tools_ai_brain_set_key)
                }
                val aiStatusGlyph = if (uiState.hasGeminiApiKey) CodeveanStatusGlyph.ACTIVE else CodeveanStatusGlyph.ATTENTION
                val githubStatusLabel = when {
                    uiState.github.isLinkedToGitHub && uiState.github.hasGitHubToken ->
                        uiState.github.repoSlug.substringAfterLast('/').ifBlank { "Synced" }
                    uiState.github.hasGitHubToken && !githubLogin.isNullOrBlank() ->
                        "@$githubLogin"
                    uiState.github.hasGitHubToken -> "Connected"
                    else -> "Local"
                }
                val githubStatusGlyph = when {
                    uiState.github.isLinkedToGitHub && uiState.github.hasGitHubToken -> CodeveanStatusGlyph.ACTIVE
                    uiState.github.hasGitHubToken -> CodeveanStatusGlyph.ATTENTION
                    else -> CodeveanStatusGlyph.IDLE
                }
                val runtimeStatusLabel = when {
                    uiState.github.hasGitHubToken && uiState.github.isLinkedToGitHub ->
                        "Cloud · ${uiState.github.repoSlug.substringAfterLast('/').ifBlank { "Ready" }}"
                    isDeveloperMode && uiState.isTermuxInstalled && uiState.hasTermuxPermission -> "Termux · Ready"
                    isDeveloperMode && uiState.isTermuxInstalled -> "Termux · Setup"
                    else -> "Local"
                }
                val runtimeStatusGlyph = when {
                    (uiState.github.hasGitHubToken && uiState.github.isLinkedToGitHub) ||
                        (isDeveloperMode && uiState.isTermuxInstalled && uiState.hasTermuxPermission) -> CodeveanStatusGlyph.ACTIVE
                    isDeveloperMode && uiState.isTermuxInstalled -> CodeveanStatusGlyph.ATTENTION
                    else -> CodeveanStatusGlyph.IDLE
                }
                val issuesStatusLabel = if (uiState.openIssuesCount > 0) "${uiState.openIssuesCount} Open" else "Clear"
                val issuesStatusGlyph = if (uiState.openIssuesCount > 0) CodeveanStatusGlyph.ATTENTION else CodeveanStatusGlyph.IDLE

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 640.dp)
                        .testTag("tools_hub_list"),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        bottom = LocalFloatingDockBottomPadding.current + 16.dp
                    )
                ) {
                    // 00 // Tools Hub Header
                    item {
                        Spacer(modifier = Modifier.height(10.dp))
                        CodeveanIndexHeader(
                            index = "00",
                            title = stringResource(R.string.tools_title),
                            isDisplay = true,
                            trailing = {
                                IconButton(
                                    onClick = onOpenAppSettings,
                                    modifier = Modifier.testTag("tools_header_settings_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Tune,
                                        contentDescription = stringResource(R.string.account_app_settings),
                                        tint = colors.textPrimary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    // 01 // WORKSPACE section
                    item {
                        CodeveanIndexHeader(
                            index = "01",
                            title = stringResource(R.string.tools_section_workspace)
                        )
                        Spacer(modifier = Modifier.height(4.dp))

                        ToolsNavigationRow(
                            icon = CodeveanIcons.CoreHex,
                            iconTint = colors.accent,
                            title = stringResource(R.string.tools_row_ai_brain_title),
                            statusLabel = aiStatusLabel,
                            statusGlyph = aiStatusGlyph,
                            onClick = onOpenAiBrain,
                            testTag = "tools_row_ai_brain"
                        )
                        HairlineDivider()

                        ToolsNavigationRow(
                            icon = CodeveanIcons.GitBranch,
                            iconTint = colors.textPrimary,
                            title = if (isDeveloperMode) {
                                stringResource(R.string.tools_row_github_title)
                            } else {
                                stringResource(R.string.github_simple_title)
                            },
                            statusLabel = githubStatusLabel,
                            statusGlyph = githubStatusGlyph,
                            onClick = onOpenGitHubBuilds,
                            testTag = "tools_row_github"
                        )
                        val liveWorkflow = uiState.github.liveWorkflowStatus
                        val latestBuild = uiState.github.latestBuild
                        val showWorkflowCard = isDeveloperMode && (
                            liveWorkflow != null ||
                                (latestBuild.runId != null && (!latestBuild.isPassed || latestBuild.isRunning))
                            )
                        if (showWorkflowCard) {
                            Spacer(modifier = Modifier.height(8.dp))
                            LiveWorkflowStatusCard(
                                liveStatus = liveWorkflow,
                                latestBuild = latestBuild,
                                isLoadingLogs = uiState.github.isLoadingFailureLogsRunId != null,
                                onOpenGitHubBuilds = onOpenGitHubBuilds,
                                onViewLogs = {
                                    onViewWorkflowFailureLogs(liveWorkflow?.runId ?: latestBuild.runId)
                                },
                                onFixWithCore = {
                                    onFixWorkflowWithCore(liveWorkflow?.runId ?: latestBuild.runId)
                                }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        HairlineDivider()

                        ToolsNavigationRow(
                            icon = Icons.Outlined.CloudQueue,
                            iconTint = colors.textPrimary,
                            title = stringResource(R.string.tools_row_runtime_title),
                            statusLabel = runtimeStatusLabel,
                            statusGlyph = runtimeStatusGlyph,
                            onClick = onOpenExecutionRuntime,
                            testTag = "tools_row_runtime"
                        )
                        HairlineDivider()

                        if (isDeveloperMode) {
                            ToolsNavigationRow(
                                icon = Icons.Outlined.CheckCircle,
                                iconTint = colors.textPrimary,
                                title = stringResource(R.string.tools_row_issues_title),
                                statusLabel = issuesStatusLabel,
                                statusGlyph = issuesStatusGlyph,
                                onClick = onOpenIssuesMilestones,
                                testTag = "tools_row_issues"
                            )
                            HairlineDivider()

                            if (uiState.settings.customRunnerUrl.isNotBlank() || uiState.backgroundJobs.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(16.dp))
                                BackgroundAgentJobsCard(
                                    isRunnerConfigured = uiState.settings.customRunnerUrl.isNotBlank(),
                                    jobs = uiState.backgroundJobs,
                                    isLoading = uiState.isLoadingBackgroundJobs,
                                    errorMessage = uiState.backgroundJobsError,
                                    activeApprovalJobId = uiState.activeApprovalJobId,
                                    showNotificationPrompt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        !uiState.hasNotificationPermission,
                                    onEnableNotifications = requestNotificationPermissionIfNeeded,
                                    onConfigureRunner = onOpenAppSettings,
                                    onRefresh = onRefreshBackgroundJobs,
                                    onApprove = { jobId ->
                                        requestNotificationPermissionIfNeeded()
                                        onApproveBackgroundJob(jobId)
                                    },
                                    onReject = onRejectBackgroundJob
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                    }
                }
            }
        }
    }

    if (uiState.isRuntimeInfoSheetVisible) {
        ExecutionRuntimeInfoSheet(
            workspaceName = uiState.activeProject?.name ?: "Workspace",
            isTermuxInstalled = uiState.isTermuxInstalled,
            hasTermuxPermission = uiState.hasTermuxPermission,
            isLinkedToGitHub = uiState.github.isLinkedToGitHub,
            hasGitHubToken = uiState.github.hasGitHubToken,
            gitHubUserLogin = uiState.github.gitHubUserLogin,
            linkedRepoSlug = uiState.github.repoSlug.takeIf { uiState.github.isLinkedToGitHub },
            isStartingCodespace = uiState.github.isStartingCodespace,
            codespacePhaseLabel = uiState.github.codespacePhaseLabel,
            activeCodespaceName = uiState.github.codespaceSession?.name,
            isStoppingCodespace = uiState.github.isStoppingCodespace,
            errorBanner = uiState.github.errorBanner,
            isDeveloperMode = uiState.settings.developerModeEnabled,
            onOpenCloudShell = onOpenCloudShell,
            onStopCodespace = onStopCodespace,
            onOpenGitHubBuilds = onOpenGitHubBuilds,
            onDismiss = onDismissExecutionRuntime
        )
    }
}

@Composable
private fun ToolsNavigationRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    onClick: () -> Unit,
    testTag: String,
    statusLabel: String? = null,
    statusGlyph: CodeveanStatusGlyph? = null
) {
    val colors = LocalCodeveanColors.current
    val statusDotColor = when (statusGlyph) {
        CodeveanStatusGlyph.ACTIVE -> colors.success
        CodeveanStatusGlyph.ATTENTION -> colors.error
        else -> null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (statusLabel != null && statusGlyph != null) {
            Spacer(modifier = Modifier.width(10.dp))
            Row(
                modifier = Modifier
                    .widthIn(max = 180.dp)
                    .clip(colors.chipShape)
                    .background(colors.surface)
                    .border(0.5.dp, colors.hairline, colors.chipShape)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (statusDotColor != null) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(statusDotColor)
                    )
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = if (statusGlyph == CodeveanStatusGlyph.IDLE) {
                        colors.textMuted
                    } else {
                        colors.textSecondary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textSubtle,
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * Standard preference toggle tuned for all 6 themes (True Dark, Dark, and White).
 */
@Composable
fun CarbonWhiteSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalCodeveanColors.current
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier = modifier,
        colors = SwitchDefaults.colors(
            checkedThumbColor = colors.canvas,
            checkedTrackColor = colors.textPrimary,
            checkedBorderColor = colors.textPrimary,
            uncheckedThumbColor = colors.textMuted,
            uncheckedTrackColor = colors.surfaceElevated,
            uncheckedBorderColor = colors.hairlineStrong,
            disabledCheckedThumbColor = colors.canvas,
            disabledCheckedTrackColor = colors.textSubtle,
            disabledUncheckedThumbColor = colors.textMuted,
            disabledUncheckedTrackColor = colors.surface,
            disabledUncheckedBorderColor = colors.hairline
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExecutionRuntimeInfoSheet(
    workspaceName: String,
    isTermuxInstalled: Boolean,
    hasTermuxPermission: Boolean,
    isLinkedToGitHub: Boolean,
    hasGitHubToken: Boolean,
    gitHubUserLogin: String?,
    linkedRepoSlug: String?,
    isStartingCodespace: Boolean,
    codespacePhaseLabel: String?,
    activeCodespaceName: String?,
    isStoppingCodespace: Boolean,
    errorBanner: String?,
    isDeveloperMode: Boolean = false,
    onOpenCloudShell: () -> Unit,
    onStopCodespace: (String) -> Unit,
    onOpenGitHubBuilds: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val termuxBadge = when {
        isTermuxInstalled && hasTermuxPermission -> "READY"
        isTermuxInstalled -> "SETUP NEEDED"
        else -> "NOT INSTALLED"
    }
    val termuxDesc = when {
        isTermuxInstalled && hasTermuxPermission ->
            "Termux RUN_COMMAND bridge is connected for C, Python, and Core Execute Gate commands."
        isTermuxInstalled ->
            ExecutionRuntimeManager.TERMUX_SETUP_TIP
        else ->
            "Optional: install Termux from F-Droid/GitHub to run native C, Python, and shell commands on device."
    }
    val cloudBadge = when {
        !activeCodespaceName.isNullOrBlank() -> "RUNNING"
        hasGitHubToken && isLinkedToGitHub -> "READY"
        hasGitHubToken -> "SELECT REPO"
        else -> "SIGN IN"
    }
    val cloudDesc = when {
        hasGitHubToken && !linkedRepoSlug.isNullOrBlank() ->
            "Connected to $linkedRepoSlug. Tap Open Cloud Shell to start or resume a GitHub Codespaces terminal."
        hasGitHubToken -> {
            val handle = gitHubUserLogin?.let { "@$it" } ?: "GitHub"
            "Signed in as $handle. Select a GitHub repository below to start an interactive Codespaces Cloud Shell."
        }
        else ->
            stringResource(R.string.tools_runtime_cloud_desc)
    }
    val cloudButtonLabel = when {
        isStartingCodespace -> codespacePhaseLabel ?: stringResource(R.string.tools_github_starting_cloud_shell)
        hasGitHubToken && isLinkedToGitHub -> stringResource(R.string.tools_github_open_cloud_shell)
        hasGitHubToken -> stringResource(R.string.tools_runtime_select_repo_cloud_shell)
        else -> stringResource(R.string.tools_runtime_connect_github_cloud_shell)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("tools_runtime_info_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.tools_row_runtime_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))

            if (!errorBanner.isNullOrBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.innerCardShape)
                        .background(colors.canvas)
                        .border(0.5.dp, colors.hairline, colors.innerCardShape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = errorBanner,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error
                    )
                    ReportBugButton(
                        area = "Cloud Runner",
                        errorDetails = errorBanner,
                        summaryTitle = "Execution runtime error",
                        minHeight = 40.dp,
                        testTag = "runtime_info_report_bug_button"
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            HairlineDivider()
            if (isDeveloperMode) {
                RuntimeModeInfoCard(
                    title = stringResource(R.string.tools_runtime_cloud_title),
                    badge = cloudBadge,
                    isActive = hasGitHubToken,
                    description = cloudDesc
                )
                HairlineDivider()
            }
            RuntimeModeInfoCard(
                title = stringResource(R.string.tools_runtime_local_title),
                badge = if (isDeveloperMode && hasGitHubToken && isLinkedToGitHub) "Available" else "Active",
                isActive = !(isDeveloperMode && hasGitHubToken && isLinkedToGitHub),
                description = stringResource(R.string.tools_runtime_local_desc)
            )
            HairlineDivider()
            if (isDeveloperMode) {
                RuntimeModeInfoCard(
                    title = stringResource(R.string.tools_runtime_termux_title),
                    badge = termuxBadge,
                    isActive = isTermuxInstalled && hasTermuxPermission,
                    description = termuxDesc
                )
                HairlineDivider()
                Spacer(modifier = Modifier.height(18.dp))
                PrimaryPillButton(
                    text = cloudButtonLabel,
                    onClick = {
                        if (hasGitHubToken) {
                            onOpenCloudShell()
                        } else {
                            onDismiss()
                            onOpenGitHubBuilds()
                        }
                    },
                    enabled = !isStartingCodespace,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "tools_runtime_open_cloud_shell"
                )
                if (!activeCodespaceName.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    SecondaryPillButton(
                        text = if (isStoppingCodespace) {
                            stringResource(R.string.cloud_shell_stopping_container)
                        } else {
                            stringResource(R.string.cloud_shell_stop_container)
                        },
                        onClick = { onStopCodespace(activeCodespaceName) },
                        enabled = !isStoppingCodespace,
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "tools_runtime_stop_codespace"
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            } else {
                Spacer(modifier = Modifier.height(18.dp))
            }
            SecondaryPillButton(
                text = stringResource(R.string.core_done_cta),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                testTag = "tools_runtime_sheet_done"
            )
        }
    }
}

@Composable
private fun RuntimeModeInfoCard(
    title: String,
    badge: String,
    isActive: Boolean,
    description: String
) {
    val colors = LocalCodeveanColors.current
    val isAttention = !isActive &&
        (badge.contains("SETUP", ignoreCase = true) || badge.contains("SIGN", ignoreCase = true))
    val dotColor = when {
        isActive -> colors.success
        isAttention -> colors.error
        else -> null
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (dotColor != null) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }
                Text(
                    text = badge,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = if (isActive || isAttention) colors.textSecondary else colors.textMuted
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted
        )
    }
}

@Composable
private fun BackgroundAgentJobsCard(
    isRunnerConfigured: Boolean,
    jobs: List<BackgroundJobRecord>,
    isLoading: Boolean,
    errorMessage: String?,
    activeApprovalJobId: String?,
    showNotificationPrompt: Boolean,
    onEnableNotifications: () -> Unit,
    onConfigureRunner: () -> Unit,
    onRefresh: () -> Unit,
    onApprove: (String) -> Unit,
    onReject: (String) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val hasNeedsApproval = jobs.any { it.status.trim().equals("needs_approval", ignoreCase = true) }
    val hasRunning = jobs.any { it.status.trim().equals("running", ignoreCase = true) }
    val headerBadgeLabel = when {
        hasNeedsApproval -> "APPROVAL"
        hasRunning -> "LIVE"
        isRunnerConfigured -> "IDLE"
        else -> "OFF"
    }
    val headerBadgeState = when {
        hasNeedsApproval -> CodeveanStatusGlyph.ATTENTION
        hasRunning -> CodeveanStatusGlyph.ACTIVE
        else -> CodeveanStatusGlyph.IDLE
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(colors.cardShape)
            .background(colors.surface)
            .border(0.5.dp, colors.hairline, colors.cardShape)
            .padding(14.dp)
            .testTag("tools_bg_jobs_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.tools_bg_jobs_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    CodeveanStatusBadge(
                        label = headerBadgeLabel,
                        state = headerBadgeState
                    )
                }
            }
            IconButton(
                onClick = onRefresh,
                enabled = isRunnerConfigured && !isLoading,
                modifier = Modifier.testTag("tools_bg_jobs_refresh_button")
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = colors.textPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.tools_bg_jobs_refresh_cd),
                        tint = if (isRunnerConfigured) colors.textPrimary else colors.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        if (showNotificationPrompt) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.innerCardShape)
                    .background(colors.canvas)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.NotificationsActive,
                    contentDescription = null,
                    tint = colors.redDot,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.tools_bg_jobs_enable_alerts_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f)
                )
                SecondaryPillButton(
                    text = stringResource(R.string.tools_bg_jobs_enable_alerts_cta),
                    onClick = onEnableNotifications,
                    testTag = "tools_bg_jobs_enable_notifications_button"
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        HairlineDivider()
        Spacer(modifier = Modifier.height(12.dp))

        when {
            !isRunnerConfigured -> {
                Text(
                    text = stringResource(R.string.tools_bg_jobs_unconfigured),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
                Spacer(modifier = Modifier.height(12.dp))
                SecondaryPillButton(
                    text = stringResource(R.string.tools_bg_jobs_configure_cta),
                    onClick = onConfigureRunner,
                    testTag = "tools_bg_jobs_configure_button"
                )
            }

            !errorMessage.isNullOrBlank() -> {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CodeveanStatusBadge(
                            label = "ERR",
                            state = CodeveanStatusGlyph.ATTENTION
                        )
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error
                        )
                    }
                    ReportBugButton(
                        area = "Cloud Runner",
                        errorDetails = errorMessage,
                        summaryTitle = "Background runner error",
                        minHeight = 40.dp,
                        testTag = "tools_bg_jobs_report_bug_button"
                    )
                }
            }

            jobs.isEmpty() -> {
                Text(
                    text = stringResource(R.string.tools_bg_jobs_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            }

            else -> {
                val visibleJobs = jobs.take(5)
                visibleJobs.forEachIndexed { index, job ->
                    BackgroundJobItemRow(
                        job = job,
                        isSubmittingApproval = activeApprovalJobId == job.jobId,
                        onApprove = { onApprove(job.jobId) },
                        onReject = { onReject(job.jobId) }
                    )
                    if (index < visibleJobs.lastIndex) {
                        Spacer(modifier = Modifier.height(10.dp))
                        HairlineDivider()
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun BackgroundJobItemRow(
    job: BackgroundJobRecord,
    isSubmittingApproval: Boolean,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val normalizedStatus = job.status.trim().lowercase(Locale.US)
    val needsApproval = normalizedStatus == "needs_approval"
    val statusGlyph = when (normalizedStatus) {
        "done", "completed", "running" -> CodeveanStatusGlyph.ACTIVE
        "failed", "error", "needs_approval" -> CodeveanStatusGlyph.ATTENTION
        else -> CodeveanStatusGlyph.IDLE
    }
    val statusAccent = when (normalizedStatus) {
        "done", "completed" -> colors.success
        "failed", "error" -> colors.alert
        "needs_approval" -> colors.alert
        "running" -> colors.sun
        else -> null
    }
    val statusLabel = when (normalizedStatus) {
        "needs_approval" -> "APPROVAL"
        "" -> "QUEUED"
        else -> normalizedStatus.uppercase(Locale.US)
    }
    val detailText = job.error?.takeIf { it.isNotBlank() }
        ?: job.resultSummary?.takeIf { it.isNotBlank() }
        ?: job.logs.lastOrNull { it.isNotBlank() }
        ?: job.type.takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tools_bg_job_row_${job.jobId}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = job.title.ifBlank { job.jobId },
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            CodeveanStatusBadge(
                label = statusLabel,
                state = statusGlyph,
                accentColor = statusAccent
            )
        }

        if (!detailText.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = detailText,
                style = MaterialTheme.typography.bodySmall,
                color = if (!job.error.isNullOrBlank()) colors.error else colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (needsApproval) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PrimaryPillButton(
                    text = stringResource(R.string.tools_bg_jobs_approve_cta),
                    onClick = onApprove,
                    enabled = !isSubmittingApproval,
                    modifier = Modifier.weight(1f),
                    testTag = "tools_bg_job_approve_${job.jobId}"
                )
                SecondaryPillButton(
                    text = stringResource(R.string.tools_bg_jobs_reject_cta),
                    onClick = onReject,
                    enabled = !isSubmittingApproval,
                    modifier = Modifier.weight(1f),
                    testTag = "tools_bg_job_reject_${job.jobId}"
                )
            }
        }
    }
}

@Composable
private fun LiveWorkflowStatusCard(
    liveStatus: WorkflowLiveStatus?,
    latestBuild: GitHubBuildRunSummary,
    isLoadingLogs: Boolean,
    onOpenGitHubBuilds: () -> Unit,
    onViewLogs: () -> Unit,
    onFixWithCore: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val runNumber = liveStatus?.runNumber?.takeIf { it > 0 } ?: latestBuild.runNumber
    val workflowName = liveStatus?.name?.takeIf { it.isNotBlank() } ?: latestBuild.workflowTitle
    val branch = liveStatus?.branch?.takeIf { it.isNotBlank() } ?: latestBuild.branch
    val isFailed = liveStatus?.isFailed == true ||
        (liveStatus == null && latestBuild.runId != null && !latestBuild.isPassed && !latestBuild.isRunning)
    val isRunning = (liveStatus != null && !liveStatus.isCompleted) || (liveStatus == null && latestBuild.isRunning)
    val isPassed = liveStatus?.isPassed == true || (liveStatus == null && latestBuild.isPassed)
    val statusBadgeText = when {
        liveStatus != null -> when {
            liveStatus.status.equals("queued", ignoreCase = true) -> "QUEUED"
            liveStatus.status.equals("in_progress", ignoreCase = true) -> "IN PROGRESS"
            liveStatus.isPassed -> "PASSED"
            liveStatus.isFailed -> "FAILED"
            else -> liveStatus.status.uppercase(Locale.US)
        }
        latestBuild.isRunning -> "IN PROGRESS"
        latestBuild.isPassed -> "PASSED"
        else -> "FAILED"
    }
    val statusAccent = when {
        isPassed -> colors.success
        isRunning -> colors.redDot
        isFailed -> colors.error
        else -> colors.textMuted
    }
    val statusGlyph = when {
        isPassed -> CodeveanStatusGlyph.ACTIVE
        isRunning || isFailed -> CodeveanStatusGlyph.ATTENTION
        else -> CodeveanStatusGlyph.IDLE
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(colors.cardShape)
            .background(colors.surface)
            .border(0.5.dp, colors.hairline, colors.cardShape)
            .clickable(role = Role.Button, onClick = onOpenGitHubBuilds)
            .padding(14.dp)
            .testTag("tools_live_workflow_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (runNumber > 0) "$workflowName · #$runNumber" else workflowName,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            CodeveanStatusBadge(
                label = statusBadgeText,
                state = statusGlyph,
                accentColor = statusAccent
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        val detailParts = buildList {
            add(branch)
            if (liveStatus != null && liveStatus.elapsedSeconds > 0) {
                add("${liveStatus.elapsedSeconds}s")
            }
            if (!liveStatus?.failedJobName.isNullOrBlank()) {
                val stepSuffix = liveStatus.failedStepName?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                add("${liveStatus.failedJobName}$stepSuffix")
            }
        }
        Text(
            text = detailParts.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = RobotoMonoFontFamily),
            color = if (isFailed) colors.error else colors.textMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (isFailed) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SecondaryPillButton(
                    text = if (isLoadingLogs) "Loading Logs…" else "View Logs",
                    onClick = onViewLogs,
                    enabled = !isLoadingLogs,
                    minHeight = 38.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "tools_workflow_view_logs_button"
                )
                PrimaryPillButton(
                    text = "Fix with Core",
                    onClick = onFixWithCore,
                    leadingIcon = CodeveanIcons.CoreHex,
                    enabled = !isLoadingLogs,
                    minHeight = 38.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "tools_workflow_fix_with_core_button"
                )
            }
        }
    }
}


