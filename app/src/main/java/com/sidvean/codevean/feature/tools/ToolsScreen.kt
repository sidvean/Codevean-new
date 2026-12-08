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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.ScreenSearchDesktop
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.Visibility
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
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
                    RedDotIndicator(size = 8.dp)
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
                    PrimaryPillButton(
                        text = stringResource(R.string.projects_error_retry),
                        onClick = onRetryLoad,
                        testTag = "tools_error_retry_button"
                    )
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
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, RoundedCornerShape(14.dp)),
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
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.tools_empty_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted,
                        textAlign = TextAlign.Center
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
                val projectName = uiState.activeProject?.name ?: "Workspace"
                val aiSubtitle = if (uiState.hasGeminiApiKey) {
                    "${uiState.selectedAiProvider.shortLabel} · ${uiState.selectedModelDisplayName}"
                } else {
                    "${uiState.selectedAiProvider.shortLabel} · Add API key"
                }
                val issuesSubtitle = "${uiState.openIssuesCount} open · linked to files"
                val githubLogin = uiState.github.gitHubUserLogin
                val githubSubtitle = when {
                    uiState.github.isLinkedToGitHub && uiState.github.hasGitHubToken ->
                        "${uiState.github.repoSlug} · ${uiState.github.currentBranch}"
                    uiState.github.hasGitHubToken && !githubLogin.isNullOrBlank() ->
                        "@$githubLogin connected · link a repository"
                    uiState.github.hasGitHubToken ->
                        "GitHub connected · link workspace to a repo"
                    else ->
                        "${uiState.github.currentBranch} · connect GitHub"
                }
                val runtimeSubtitle = when {
                    uiState.github.hasGitHubToken && uiState.github.isLinkedToGitHub ->
                        "Cloud Shell ready · ${uiState.github.repoSlug}"
                    uiState.github.hasGitHubToken && !githubLogin.isNullOrBlank() ->
                        "GitHub @$githubLogin · Select repo for Cloud Shell"
                    uiState.github.hasGitHubToken ->
                        "GitHub connected · Select repo for Cloud Shell"
                    uiState.isTermuxInstalled && uiState.hasTermuxPermission ->
                        "Termux ready · Local workspace"
                    uiState.isTermuxInstalled ->
                        "Termux installed (grant RUN_COMMAND) · Local"
                    else ->
                        "Offline local · Connect GitHub for Cloud Shell"
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 640.dp)
                        .padding(horizontal = 16.dp)
                        .testTag("tools_hub_list")
                ) {
                    // Header (44dp proportion)
                    item {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.tools_title),
                                style = MaterialTheme.typography.displayLarge.copy(fontSize = 30.sp),
                                color = colors.textPrimary
                            )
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
                        Text(
                            text = stringResource(R.string.tools_subtitle_format, projectName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted
                        )
                        Spacer(modifier = Modifier.height(22.dp))
                    }

                    // WORKSPACE section
                    item {
                        CodeveanSectionLabel(text = stringResource(R.string.tools_section_workspace))
                        Spacer(modifier = Modifier.height(10.dp))

                        ToolsNavigationRow(
                            icon = CodeveanIcons.CoreSparkle,
                            iconTint = colors.redDot,
                            title = stringResource(R.string.tools_row_ai_brain_title),
                            subtitle = aiSubtitle,
                            onClick = onOpenAiBrain,
                            testTag = "tools_row_ai_brain"
                        )
                        HairlineDivider()

                        ToolsNavigationRow(
                            icon = CodeveanIcons.GitBranch,
                            iconTint = colors.textPrimary,
                            title = stringResource(R.string.tools_row_github_title),
                            subtitle = githubSubtitle,
                            onClick = onOpenGitHubBuilds,
                            testTag = "tools_row_github"
                        )
                        HairlineDivider()

                        ToolsNavigationRow(
                            icon = Icons.Outlined.CloudQueue,
                            iconTint = colors.textPrimary,
                            title = stringResource(R.string.tools_row_runtime_title),
                            subtitle = runtimeSubtitle,
                            trailingStatusDot = colors.redDot,
                            onClick = onOpenExecutionRuntime,
                            testTag = "tools_row_runtime"
                        )
                        HairlineDivider()

                        ToolsNavigationRow(
                            icon = Icons.Outlined.CheckCircle,
                            iconTint = colors.textPrimary,
                            title = stringResource(R.string.tools_row_issues_title),
                            subtitle = issuesSubtitle,
                            onClick = onOpenIssuesMilestones,
                            testTag = "tools_row_issues"
                        )
                        HairlineDivider()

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

                    // EXPERIMENTAL section — strictly quarantined disabled "Coming in v2" rows
                    item {
                        Spacer(modifier = Modifier.height(26.dp))
                        CodeveanSectionLabel(text = stringResource(R.string.tools_section_experimental))
                        Spacer(modifier = Modifier.height(10.dp))

                        QuarantinedExperimentalRow(
                            icon = Icons.Outlined.Videocam,
                            title = stringResource(R.string.tools_exp_lens_title),
                            subtitle = stringResource(R.string.tools_exp_lens_subtitle),
                            showDisabledSwitch = false,
                            testTag = "tools_exp_lens_row"
                        )
                        HairlineDivider()

                        QuarantinedExperimentalRow(
                            icon = Icons.Outlined.ScreenSearchDesktop,
                            title = stringResource(R.string.tools_exp_live_screen_title),
                            subtitle = stringResource(R.string.tools_exp_live_screen_subtitle),
                            showDisabledSwitch = true,
                            testTag = "tools_exp_live_screen_row"
                        )
                        HairlineDivider()

                        QuarantinedExperimentalRow(
                            icon = Icons.Outlined.Visibility,
                            title = stringResource(R.string.tools_exp_guided_vision_title),
                            subtitle = stringResource(R.string.tools_exp_guided_vision_subtitle),
                            showDisabledSwitch = true,
                            testTag = "tools_exp_guided_vision_row"
                        )
                        HairlineDivider()
                    }

                    // APP section
                    item {
                        Spacer(modifier = Modifier.height(26.dp))
                        CodeveanSectionLabel(text = stringResource(R.string.tools_section_app))
                        Spacer(modifier = Modifier.height(10.dp))

                        ToolsNavigationRow(
                            icon = Icons.Outlined.Settings,
                            iconTint = colors.textPrimary,
                            title = stringResource(R.string.account_app_settings),
                            subtitle = stringResource(R.string.tools_row_app_settings_subtitle),
                            onClick = onOpenAppSettings,
                            testTag = "tools_row_app_settings"
                        )
                        HairlineDivider()

                        ToolsNavigationRow(
                            icon = Icons.Outlined.Keyboard,
                            iconTint = colors.textPrimary,
                            title = stringResource(R.string.tools_row_keyboard_bar_title),
                            subtitle = stringResource(R.string.tools_row_keyboard_bar_subtitle),
                            onClick = onOpenKeyboardAccessory,
                            testTag = "tools_row_keyboard_bar"
                        )
                        HairlineDivider()

                        Spacer(modifier = Modifier.height(28.dp))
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
    subtitle: String,
    onClick: () -> Unit,
    testTag: String,
    trailingStatusDot: Color? = null
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp)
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
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (trailingStatusDot != null) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(trailingStatusDot)
            )
            Spacer(modifier = Modifier.width(8.dp))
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
 * Strictly quarantined v2 experimental row: disabled, non-clickable, labeled "Coming in v2".
 */
@Composable
private fun QuarantinedExperimentalRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    showDisabledSwitch: Boolean,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 62.dp)
            .alpha(0.55f)
            .padding(vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.surface)
                .border(1.dp, colors.hairline, CircleShape)
                .padding(horizontal = 9.dp, vertical = 3.dp)
        ) {
            Text(
                text = stringResource(R.string.tools_coming_in_v2_badge),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 10.sp,
                    letterSpacing = 0.3.sp
                ),
                color = colors.textMuted
            )
        }
        if (showDisabledSwitch) {
            Spacer(modifier = Modifier.width(8.dp))
            CarbonWhiteSwitch(
                checked = false,
                onCheckedChange = null,
                enabled = false
            )
        }
    }
}

/**
 * Standard preference toggle following Codevean's toggle color hierarchy:
 * Crisp White (#FFFFFF) thumb on active state — Red Dot (#FF2A3C) is NEVER used on standard toggles.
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
            checkedThumbColor = colors.textPrimary,
            checkedTrackColor = colors.surfaceElevated,
            checkedBorderColor = colors.textPrimary.copy(alpha = 0.65f),
            uncheckedThumbColor = colors.textMuted,
            uncheckedTrackColor = colors.surface,
            uncheckedBorderColor = colors.hairline,
            disabledCheckedThumbColor = colors.textSubtle,
            disabledCheckedTrackColor = colors.surface,
            disabledUncheckedThumbColor = colors.textDim,
            disabledUncheckedTrackColor = colors.surface,
            disabledUncheckedBorderColor = colors.hairline
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExecutionRuntimeInfoSheet(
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
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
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
            Text(
                text = stringResource(R.string.tools_runtime_sheet_subtitle, workspaceName),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted
            )
            Spacer(modifier = Modifier.height(16.dp))

            if (!errorBanner.isNullOrBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.error.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = errorBanner,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            RuntimeModeInfoCard(
                title = stringResource(R.string.tools_runtime_cloud_title),
                badge = cloudBadge,
                isActive = hasGitHubToken,
                description = cloudDesc
            )
            Spacer(modifier = Modifier.height(10.dp))
            RuntimeModeInfoCard(
                title = stringResource(R.string.tools_runtime_local_title),
                badge = if (hasGitHubToken && isLinkedToGitHub) "AVAILABLE" else "ACTIVE",
                isActive = !(hasGitHubToken && isLinkedToGitHub),
                description = stringResource(R.string.tools_runtime_local_desc)
            )
            Spacer(modifier = Modifier.height(10.dp))
            RuntimeModeInfoCard(
                title = stringResource(R.string.tools_runtime_termux_title),
                badge = termuxBadge,
                isActive = isTermuxInstalled && hasTermuxPermission,
                description = termuxDesc
            )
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.canvas)
            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isActive) {
                    RedDotIndicator(size = 6.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary
                )
            }
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 10.sp
                ),
                color = if (isActive) colors.textPrimary else colors.textMuted
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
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
    val hasActiveOrPendingJob = jobs.any { job ->
        val normalized = job.status.trim().lowercase(Locale.US)
        normalized == "running" || normalized == "needs_approval"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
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
                    if (hasActiveOrPendingJob) {
                        RedDotIndicator(size = 6.dp)
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.tools_bg_jobs_subtitle),
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 11.5.sp
                    ),
                    color = colors.textMuted
                )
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
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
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
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RedDotIndicator(
                        size = 6.dp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error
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
    val isLive = normalizedStatus == "running" || needsApproval
    val statusColor = when (normalizedStatus) {
        "done", "completed" -> colors.success
        "failed", "error" -> colors.error
        "needs_approval", "running" -> colors.textPrimary
        else -> colors.textMuted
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                if (isLive) {
                    RedDotIndicator(size = 5.dp)
                }
                Text(
                    text = normalizedStatus.ifEmpty { "queued" },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 10.5.sp
                    ),
                    color = statusColor
                )
            }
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

