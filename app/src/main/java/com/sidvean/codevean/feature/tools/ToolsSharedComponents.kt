package com.sidvean.codevean.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.core.ui.ReportBugButton
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle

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
