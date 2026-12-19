package com.sidvean.codevean.feature.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.runtime.BackgroundJobRecord
import com.sidvean.codevean.core.ui.ReportBugButton
import com.sidvean.codevean.core.ui.SecureWindowEffect
import com.sidvean.codevean.core.designsystem.CodeveanFieldCard
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.CodeveanStatusBadge
import com.sidvean.codevean.core.designsystem.CodeveanStatusGlyph
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.LocalReducedMotion
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.inputShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.Locale

/**
 * Screen 11 — GitHub & builds.
 * Live GitHub REST API, GitHub Actions workflow dispatch & APK artifact download/install,
 * GitHub Codespaces Cloud Shell launcher, encrypted PAT management, and atomic Git Data API commit & push.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubBuildsScreen(
    uiState: ToolsUiState,
    onNavigateBack: () -> Unit,
    onOpenTokenEditor: () -> Unit,
    onCloseTokenEditor: () -> Unit,
    onTokenDraftChanged: (String) -> Unit,
    onSaveToken: () -> Unit,
    onRemoveToken: () -> Unit,
    onOpenRepoPicker: () -> Unit,
    onDismissRepoPicker: () -> Unit,
    onLinkRepository: (GitHubRepoDto) -> Unit,
    onOpenBranchSelector: () -> Unit,
    onDismissBranchSelector: () -> Unit,
    onSelectBranch: (String) -> Unit,
    onSyncNow: () -> Unit,
    onTriggerActionsBuild: () -> Unit,
    onDownloadApk: () -> Unit,
    onDownloadApkForRun: (Long, Int) -> Unit = { _, _ -> },
    onInstallDownloadedApk: (File) -> Unit,
    onOpenCloudShell: () -> Unit,
    onDismissCloudShell: () -> Unit,
    onStopCodespace: (String) -> Unit,
    onOpenModifiedFileDiff: (GitModifiedFileItem) -> Unit,
    onCommitMessageChanged: (String) -> Unit,
    onCommitAndPush: () -> Unit,
    onReconnectGitHub: () -> Unit,
    onOpenCreateRepoSheet: () -> Unit = {},
    onDismissCreateRepoSheet: () -> Unit = {},
    onCreateRepoNameChanged: (String) -> Unit = {},
    onCreateRepoDescriptionChanged: (String) -> Unit = {},
    onCreateRepoPrivateChanged: (Boolean) -> Unit = {},
    onSubmitCreateAndPushRepo: () -> Unit = {},
    onOpenPullPreviewSheet: () -> Unit = {},
    onDismissPullPreviewSheet: () -> Unit = {},
    onApplyPulledChanges: () -> Unit = {},
    onToggleModifiedFileSelected: (String) -> Unit = {},
    onSetAllModifiedFilesSelected: (Boolean) -> Unit = {},
    onConfirmBranchSwitch: () -> Unit = {},
    onDismissPendingBranchSwitch: () -> Unit = {},
    onOpenCreateBranchSheet: () -> Unit = {},
    onDismissCreateBranchSheet: () -> Unit = {},
    onCreateBranchNameChanged: (String) -> Unit = {},
    onSubmitCreateBranch: () -> Unit = {},
    onOpenCreatePrSheet: () -> Unit = {},
    onDismissCreatePrSheet: () -> Unit = {},
    onCreatePrTitleChanged: (String) -> Unit = {},
    onCreatePrBodyChanged: (String) -> Unit = {},
    onCreatePrBaseBranchChanged: (String) -> Unit = {},
    onSubmitCreatePullRequest: () -> Unit = {},
    onWatchWorkflowRun: (Long) -> Unit = {},
    onViewWorkflowFailureLogs: (Long?) -> Unit = {},
    onDismissWorkflowFailureLogs: () -> Unit = {},
    onFixWorkflowWithCore: (Long?) -> Unit = {},
    isWorkspaceTab: Boolean = false,
    onOpenIssues: () -> Unit = {},
    onOpenExecutionRuntime: () -> Unit = {},
    onDismissExecutionRuntime: () -> Unit = {},
    onRefreshBackgroundJobs: () -> Unit = {},
    onApproveBackgroundJob: (String) -> Unit = {},
    onRejectBackgroundJob: (String) -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onEnableDeveloperMode: () -> Unit = {},
    onPublishWebAppToPages: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val github = uiState.github
    val isDeveloperMode = uiState.settings.developerModeEnabled
    var isAdvancedExpanded by rememberSaveable { mutableStateOf(false) }
    SecureWindowEffect(enabled = isDeveloperMode && github.isTokenEditorVisible)
    val build = github.latestBuild
    val downloadedApkFile by produceState<File?>(
        initialValue = null,
        key1 = github.downloadedApkPath
    ) {
        value = withContext(Dispatchers.IO) {
            github.downloadedApkPath?.let { File(it) }?.takeIf { it.exists() }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            // Header: compact < Projects pill (workspace tab) or back arrow (standalone route)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isWorkspaceTab) {
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(colors.pillShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, colors.pillShape)
                            .clickable(role = Role.Button, onClick = onNavigateBack)
                            .padding(start = 8.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)
                            .testTag("github_back_button"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = stringResource(R.string.workspace_back_to_projects_cd),
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(
                            text = stringResource(R.string.workspace_back_to_projects),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textPrimary
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                } else {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("github_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.core_back_cd),
                            tint = colors.textPrimary
                        )
                    }
                }
                if (!isDeveloperMode) {
                    val isSynced = github.hasGitHubToken &&
                        github.isLinkedToGitHub &&
                        github.modifiedFiles.isEmpty() &&
                        github.errorBanner.isNullOrBlank()
                    val statusLabel = when {
                        isSynced -> stringResource(R.string.github_status_synced)
                        github.hasGitHubToken -> stringResource(R.string.github_status_connected)
                        else -> stringResource(R.string.github_status_local)
                    }
                    val showGreenDot = github.hasGitHubToken
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.github_simple_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.surface)
                                .border(
                                    1.dp,
                                    if (showGreenDot) colors.success.copy(alpha = 0.35f) else colors.hairline,
                                    CircleShape
                                )
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                                .testTag("github_simple_status_pill"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (showGreenDot) colors.success else colors.textMuted)
                            )
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 11.sp
                                ),
                                color = if (showGreenDot) colors.success else colors.textMuted,
                                maxLines = 1
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isWorkspaceTab) {
                                (uiState.activeProject?.name ?: stringResource(R.string.nav_github)).uppercase()
                            } else {
                                stringResource(R.string.tools_github_eyebrow)
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 10.5.sp,
                                letterSpacing = 1.1.sp
                            ),
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.tools_github_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onSyncNow,
                    modifier = Modifier.testTag("github_sync_top_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = stringResource(R.string.tools_github_sync_now),
                        tint = colors.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (isWorkspaceTab && isDeveloperMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GitHubQuickActionPill(
                        icon = Icons.Outlined.CheckCircle,
                        label = if (uiState.openIssuesCount > 0) {
                            "${stringResource(R.string.github_tab_action_issues)} · ${uiState.openIssuesCount}"
                        } else {
                            stringResource(R.string.github_tab_action_issues)
                        },
                        onClick = onOpenIssues,
                        highlightDot = uiState.openIssuesCount > 0,
                        testTag = "github_tab_issues_pill"
                    )
                    GitHubQuickActionPill(
                        icon = Icons.Outlined.CloudQueue,
                        label = stringResource(R.string.github_tab_action_run_build),
                        onClick = onOpenExecutionRuntime,
                        testTag = "github_tab_run_build_pill"
                    )
                    GitHubQuickActionPill(
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        label = if (github.isStartingCodespace) {
                            github.codespacePhaseLabel ?: stringResource(R.string.tools_github_starting_cloud_shell)
                        } else {
                            stringResource(R.string.github_tab_action_codespaces)
                        },
                        onClick = onOpenCloudShell,
                        enabled = !github.isStartingCodespace,
                        testTag = "github_tab_codespaces_pill"
                    )
                }
                HairlineDivider()
            } else if (!isDeveloperMode) {
                HairlineDivider()
            }

            val pullToRefreshState = rememberPullToRefreshState()
            val isPullRefreshing = github.isSyncing || (isDeveloperMode && uiState.isLoadingBackgroundJobs)
            PullToRefreshBox(
                isRefreshing = isPullRefreshing,
                onRefresh = {
                    if (github.linkedRepo != null) onSyncNow()
                    if (isDeveloperMode) onRefreshBackgroundJobs()
                },
                state = pullToRefreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        modifier = Modifier.align(Alignment.TopCenter),
                        isRefreshing = isPullRefreshing,
                        state = pullToRefreshState,
                        containerColor = colors.surfaceElevated,
                        color = colors.accent
                    )
                },
                modifier = Modifier.fillMaxSize()
            ) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("github_builds_list"),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 12.dp,
                        bottom = LocalFloatingDockBottomPadding.current + 16.dp
                    )
                ) {
                if (!isDeveloperMode) {
                    // Beginner-friendly GitHub view: Save to Cloud, Get Latest, Repository, and collapsed Advanced gate
                    if (!github.errorBanner.isNullOrBlank()) {
                        val reportArea = if (github.isAuthExpired) "GitHub OAuth" else "GitHub Sync"
                        item(key = "simple_github_error_banner") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(colors.cardShape)
                                    .background(colors.surface)
                                    .border(
                                        1.dp,
                                        if (github.isConflictBanner) colors.redDot else colors.hairlineStrong,
                                        colors.cardShape
                                    )
                                    .padding(14.dp)
                                    .testTag("github_error_banner")
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RedDotIndicator(size = 7.dp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = when {
                                            github.isAuthExpired ->
                                                stringResource(R.string.tools_github_auth_expired_title)
                                            github.isConflictBanner ->
                                                stringResource(R.string.tools_github_conflict_title)
                                            else ->
                                                stringResource(R.string.tools_github_notice_title)
                                        },
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = colors.textPrimary
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = github.errorBanner,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (github.isAuthExpired) {
                                        PrimaryPillButton(
                                            text = if (github.isReconnectingAuth) {
                                                stringResource(R.string.tools_github_reconnecting)
                                            } else {
                                                stringResource(R.string.tools_github_reconnect_cta)
                                            },
                                            onClick = onReconnectGitHub,
                                            leadingIcon = CodeveanIcons.GitHubMark,
                                            enabled = !github.isReconnectingAuth,
                                            minHeight = 40.dp,
                                            modifier = Modifier.weight(1f),
                                            testTag = "github_reconnect_button"
                                        )
                                    } else if (github.isConflictBanner) {
                                        SecondaryPillButton(
                                            text = stringResource(R.string.github_get_latest_title),
                                            onClick = onOpenPullPreviewSheet,
                                            leadingIcon = Icons.Rounded.Download,
                                            minHeight = 40.dp,
                                            modifier = Modifier.weight(1f),
                                            testTag = "github_conflict_pull_button"
                                        )
                                    }
                                    ReportBugButton(
                                        area = reportArea,
                                        errorDetails = github.errorBanner,
                                        summaryTitle = if (github.isAuthExpired) "GitHub OAuth error" else "GitHub sync error",
                                        minHeight = 40.dp,
                                        testTag = "github_error_report_bug_button"
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                        }
                    }

                    // 1. Primary Card: Save to Cloud
                    item(key = "simple_save_to_cloud_card") {
                        val totalChanged = github.modifiedFiles.size
                        val selectedCount = github.modifiedFiles.count { it.isSelected }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(1.dp, colors.hairlineStrong, colors.cardShape)
                                .padding(16.dp)
                                .testTag("github_save_to_cloud_card")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.github_save_to_cloud_title),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.textPrimary
                                )
                                if (github.hasGitHubToken && github.isLinkedToGitHub) {
                                    Text(
                                        text = if (totalChanged == 0) {
                                            stringResource(R.string.github_all_saved_label)
                                        } else {
                                            "$totalChanged ${if (totalChanged == 1) "change" else "changes"}"
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = RobotoMonoFontFamily
                                        ),
                                        color = if (totalChanged == 0) colors.success else colors.textMuted
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            when {
                                !github.hasGitHubToken -> {
                                    PrimaryPillButton(
                                        text = if (github.isReconnectingAuth) {
                                            stringResource(R.string.account_connecting)
                                        } else {
                                            stringResource(R.string.account_continue_with_github)
                                        },
                                        onClick = onReconnectGitHub,
                                        leadingIcon = CodeveanIcons.GitHubMark,
                                        enabled = !github.isReconnectingAuth,
                                        minHeight = 46.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                        testTag = "github_sign_in_oauth_button"
                                    )
                                }

                                !github.isLinkedToGitHub -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        PrimaryPillButton(
                                            text = stringResource(R.string.github_create_repository_cta),
                                            onClick = onOpenCreateRepoSheet,
                                            minHeight = 44.dp,
                                            modifier = Modifier.weight(1f),
                                            testTag = "github_local_create_repo_button"
                                        )
                                        SecondaryPillButton(
                                            text = stringResource(R.string.github_link_repository_cta),
                                            onClick = onOpenRepoPicker,
                                            leadingIcon = Icons.Outlined.Link,
                                            minHeight = 44.dp,
                                            modifier = Modifier.weight(1f),
                                            testTag = "github_local_link_repo_button"
                                        )
                                    }
                                }

                                else -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clip(colors.inputShape)
                                            .background(colors.canvas)
                                            .border(1.dp, colors.hairline, colors.inputShape)
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        BasicTextField(
                                            value = github.commitMessage,
                                            onValueChange = onCommitMessageChanged,
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                                color = colors.textPrimary
                                            ),
                                            cursorBrush = SolidColor(colors.redDot),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("github_commit_message_input"),
                                            decorationBox = { inner ->
                                                if (github.commitMessage.isEmpty()) {
                                                    Text(
                                                        text = stringResource(R.string.github_save_to_cloud_placeholder),
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = colors.textMuted
                                                    )
                                                }
                                                inner()
                                            }
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(14.dp))
                                    PrimaryPillButton(
                                        text = if (github.isPushing) {
                                            stringResource(R.string.github_uploading_cta)
                                        } else {
                                            stringResource(R.string.github_save_and_upload_cta)
                                        },
                                        onClick = {
                                            if (selectedCount == 0 && totalChanged > 0) {
                                                onSetAllModifiedFilesSelected(true)
                                            }
                                            onCommitAndPush()
                                        },
                                        leadingIcon = Icons.Outlined.CloudUpload,
                                        enabled = !github.isPushing &&
                                            github.commitMessage.isNotBlank() &&
                                            totalChanged > 0,
                                        minHeight = 46.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                        testTag = "github_commit_push_button"
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    if (github.pages.isWebProject) {
                        item(key = "github_publish_web_app_card") {
                            PublishWebAppPagesCard(
                                github = github,
                                onPublishLive = onPublishWebAppToPages
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                    }

                    // 2. Secondary Row: Get Latest (Download updates -> pull)
                    item(key = "simple_get_latest_row") {
                        val canPull = github.hasGitHubToken && github.isLinkedToGitHub && !github.isApplyingPull
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 60.dp)
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(1.dp, colors.hairline, colors.cardShape)
                                .clickable(
                                    enabled = canPull,
                                    role = Role.Button,
                                    onClick = onOpenPullPreviewSheet
                                )
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("github_get_latest_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    tint = if (canPull) colors.textPrimary else colors.textMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = stringResource(R.string.github_get_latest_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (canPull) colors.textPrimary else colors.textMuted
                                    )
                                    Text(
                                        text = stringResource(R.string.github_get_latest_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted
                                    )
                                }
                            }
                            if (github.isLoadingPullPreview || github.isApplyingPull) {
                                CircularProgressIndicator(
                                    color = colors.textPrimary,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.textSubtle,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    // 3. Status Row: Repository (linked slug or Link Repository)
                    item(key = "simple_repository_row") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 60.dp)
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(1.dp, colors.hairline, colors.cardShape)
                                .clickable(
                                    role = Role.Button,
                                    onClick = {
                                        if (github.hasGitHubToken) {
                                            onOpenRepoPicker()
                                        } else {
                                            onReconnectGitHub()
                                        }
                                    }
                                )
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("github_repository_status_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Link,
                                    contentDescription = null,
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = stringResource(R.string.github_repository_row_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f, fill = false)
                            ) {
                                Text(
                                    text = if (github.isLinkedToGitHub) {
                                        github.repoSlug
                                    } else {
                                        stringResource(R.string.github_link_repository_cta)
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = if (github.isLinkedToGitHub) RobotoMonoFontFamily else MaterialTheme.typography.labelMedium.fontFamily
                                    ),
                                    color = if (github.isLinkedToGitHub) colors.textSecondary else colors.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.textSubtle,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }

                    // 4. Collapsed Advanced section -> links to enabling Developer Mode
                    item(key = "simple_advanced_collapsed_card") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(1.dp, colors.hairline, colors.cardShape)
                                .testTag("github_advanced_section_card")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .clickable(role = Role.Button) {
                                        isAdvancedExpanded = !isAdvancedExpanded
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp)
                                    .testTag("github_advanced_toggle_row"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.github_advanced_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = stringResource(R.string.github_advanced_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = if (isAdvancedExpanded) {
                                        Icons.Rounded.KeyboardArrowUp
                                    } else {
                                        Icons.Rounded.KeyboardArrowDown
                                    },
                                    contentDescription = stringResource(R.string.github_advanced_title),
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            AnimatedVisibility(visible = isAdvancedExpanded) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    HairlineDivider()
                                    Text(
                                        text = stringResource(R.string.github_advanced_description),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        SecondaryPillButton(
                                            text = stringResource(R.string.github_advanced_open_settings),
                                            onClick = onOpenAppSettings,
                                            minHeight = 40.dp,
                                            modifier = Modifier.weight(1f),
                                            testTag = "github_advanced_open_settings_button"
                                        )
                                        PrimaryPillButton(
                                            text = stringResource(R.string.github_advanced_enable_dev_mode),
                                            onClick = onEnableDeveloperMode,
                                            minHeight = 40.dp,
                                            modifier = Modifier.weight(1f),
                                            testTag = "github_advanced_enable_dev_mode_button"
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                } else {
                // Full Developer Mode GitHub & CI/CD view
                // Local-only workspace publish/link hero card
                if (isWorkspaceTab && !github.isLinkedToGitHub) {
                    item(key = "local_only_publish_card") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.cardShape)
                                .background(colors.surface)
                                .border(0.5.dp, colors.hairlineStrong, colors.cardShape)
                                .padding(16.dp)
                                .testTag("github_local_publish_card")
                        ) {
                            Text(
                                text = stringResource(R.string.github_tab_local_card_eyebrow),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 10.5.sp,
                                    letterSpacing = 1.2.sp
                                ),
                                color = colors.textMuted
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.github_tab_local_card_title),
                                style = MaterialTheme.typography.headlineSmall,
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                PrimaryPillButton(
                                    text = stringResource(R.string.github_tab_local_create_repo),
                                    onClick = if (github.hasGitHubToken) onOpenCreateRepoSheet else onReconnectGitHub,
                                    minHeight = 42.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "github_local_create_repo_button"
                                )
                                SecondaryPillButton(
                                    text = stringResource(R.string.github_tab_local_link_repo),
                                    onClick = if (github.hasGitHubToken) onOpenRepoPicker else onOpenTokenEditor,
                                    leadingIcon = Icons.Outlined.Link,
                                    minHeight = 42.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "github_local_link_repo_button"
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            SecondaryPillButton(
                                text = stringResource(R.string.github_tab_local_run_build),
                                onClick = onOpenExecutionRuntime,
                                leadingIcon = Icons.Rounded.PlayArrow,
                                minHeight = 40.dp,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "github_local_run_build_button"
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }

                // Repo slug bar (hide duplicate Create/Link repo pills when the local publish card above already displays them)
                val showLocalPublishCard = isWorkspaceTab && !github.isLinkedToGitHub
                if (!showLocalPublishCard) {
                    item {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = github.repoSlug,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 13.sp
                                ),
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (github.hasGitHubToken) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .clip(colors.pillShape)
                                            .background(colors.surface)
                                            .border(1.dp, colors.hairline, colors.pillShape)
                                            .clickable(role = Role.Button, onClick = onOpenCreateRepoSheet)
                                            .padding(horizontal = 12.dp, vertical = 10.dp)
                                            .testTag("github_create_repo_button"),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "+ Create Repo",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textPrimary
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .clip(colors.pillShape)
                                            .background(colors.surface)
                                            .border(1.dp, colors.hairline, colors.pillShape)
                                            .clickable(role = Role.Button, onClick = onOpenRepoPicker)
                                            .padding(horizontal = 12.dp, vertical = 10.dp)
                                            .testTag("github_link_repo_button"),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Link,
                                            contentDescription = null,
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text(
                                            text = if (github.isLinkedToGitHub) {
                                                stringResource(R.string.tools_github_change_repo)
                                            } else {
                                                stringResource(R.string.tools_github_link_repo)
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }

                // Honest auth / conflict / offline banner
                if (!github.errorBanner.isNullOrBlank()) {
                    val reportArea = if (github.isAuthExpired) "GitHub OAuth" else "GitHub Sync"
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.innerCardShape)
                                .background(colors.surface)
                                .border(
                                    1.dp,
                                    if (github.isConflictBanner) colors.redDot else colors.hairlineStrong,
                                    colors.innerCardShape
                                )
                                .padding(14.dp)
                                .testTag("github_error_banner")
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RedDotIndicator(size = 7.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = when {
                                        github.isAuthExpired ->
                                            stringResource(R.string.tools_github_auth_expired_title)
                                        github.isConflictBanner ->
                                            stringResource(R.string.tools_github_conflict_title)
                                        else ->
                                            stringResource(R.string.tools_github_notice_title)
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = colors.textPrimary
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = github.errorBanner,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            if (github.isAuthExpired) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    PrimaryPillButton(
                                        text = if (github.isReconnectingAuth) {
                                            stringResource(R.string.tools_github_reconnecting)
                                        } else {
                                            stringResource(R.string.tools_github_reconnect_cta)
                                        },
                                        onClick = onReconnectGitHub,
                                        leadingIcon = CodeveanIcons.GitHubMark,
                                        enabled = !github.isReconnectingAuth,
                                        minHeight = 40.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                        testTag = "github_reconnect_button"
                                    )
                                    ReportBugButton(
                                        area = reportArea,
                                        errorDetails = github.errorBanner,
                                        summaryTitle = "GitHub OAuth error",
                                        minHeight = 40.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                        testTag = "github_error_report_bug_button"
                                    )
                                }
                            } else if (github.isConflictBanner) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SecondaryPillButton(
                                            text = "Pull & preview",
                                            onClick = onOpenPullPreviewSheet,
                                            leadingIcon = Icons.Rounded.Download,
                                            minHeight = 38.dp,
                                            testTag = "github_conflict_pull_button"
                                        )
                                        SecondaryPillButton(
                                            text = stringResource(R.string.tools_github_sync_now),
                                            onClick = onSyncNow,
                                            leadingIcon = Icons.Rounded.Sync,
                                            minHeight = 38.dp,
                                            testTag = "github_conflict_sync_button"
                                        )
                                    }
                                    ReportBugButton(
                                        area = reportArea,
                                        errorDetails = github.errorBanner,
                                        summaryTitle = "GitHub sync conflict",
                                        minHeight = 38.dp,
                                        testTag = "github_error_report_bug_button"
                                    )
                                }
                            } else {
                                ReportBugButton(
                                    area = reportArea,
                                    errorDetails = github.errorBanner,
                                    summaryTitle = "GitHub sync error",
                                    minHeight = 38.dp,
                                    testTag = "github_error_report_bug_button"
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }

                // Compact Background Jobs section (restored from retired Tools hub for Workspace GitHub tab)
                if (isWorkspaceTab && uiState.shouldShowBackgroundJobsCard) {
                    item(key = "workspace_background_jobs_section") {
                        CompactBackgroundJobsSection(
                            jobs = uiState.backgroundJobs,
                            isLoading = uiState.isLoadingBackgroundJobs,
                            errorMessage = uiState.backgroundJobsError,
                            activeApprovalJobId = uiState.activeApprovalJobId,
                            onRefresh = onRefreshBackgroundJobs,
                            onApprove = onApproveBackgroundJob,
                            onReject = onRejectBackgroundJob
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }

                // Compact 1-line signed-in GitHub account bar (expands cleanly when editing PAT)
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(colors.innerCardShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, colors.innerCardShape)
                            .padding(
                                horizontal = 14.dp,
                                vertical = if (github.hasGitHubToken && !github.isTokenEditorVisible) 10.dp else 14.dp
                            )
                            .testTag("github_pat_panel")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Key,
                                    contentDescription = null,
                                    tint = if (github.hasGitHubToken) colors.success else colors.textMuted,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(9.dp))
                                Text(
                                    text = if (github.gitHubUserLogin != null) {
                                        "@${github.gitHubUserLogin}"
                                    } else {
                                        stringResource(R.string.tools_github_pat_title)
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (github.hasGitHubToken) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = github.maskedGitHubToken ?: "Connected",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = RobotoMonoFontFamily
                                        ),
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            SecondaryPillButton(
                                text = if (github.hasGitHubToken) {
                                    stringResource(R.string.tools_byok_replace_key)
                                } else {
                                    stringResource(R.string.tools_github_add_pat)
                                },
                                onClick = if (github.isTokenEditorVisible) onCloseTokenEditor else onOpenTokenEditor,
                                minHeight = 34.dp,
                                testTag = "github_toggle_pat_editor_button"
                            )
                        }

                        if (!github.hasGitHubToken && !github.isTokenEditorVisible) {
                            Spacer(modifier = Modifier.height(12.dp))
                            PrimaryPillButton(
                                text = if (github.isReconnectingAuth) {
                                    stringResource(R.string.account_connecting)
                                } else {
                                    stringResource(R.string.account_continue_with_github)
                                },
                                onClick = onReconnectGitHub,
                                leadingIcon = CodeveanIcons.GitHubMark,
                                enabled = !github.isReconnectingAuth,
                                minHeight = 42.dp,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "github_sign_in_oauth_button"
                            )
                        }

                        if (github.isTokenEditorVisible) {
                            Spacer(modifier = Modifier.height(12.dp))
                            CodeveanFieldCard(
                                label = stringResource(R.string.tools_github_pat_input_label),
                                value = github.tokenDraftInput,
                                onValueChange = onTokenDraftChanged,
                                placeholder = stringResource(R.string.tools_github_pat_placeholder),
                                monospaceValue = true,
                                testTag = "github_pat_input"
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.tools_github_pat_scopes_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                PrimaryPillButton(
                                    text = stringResource(R.string.core_byok_save),
                                    onClick = onSaveToken,
                                    enabled = github.tokenDraftInput.trim().length >= 10,
                                    minHeight = 40.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "github_pat_save_button"
                                )
                                if (github.hasGitHubToken) {
                                    SecondaryPillButton(
                                        text = stringResource(R.string.core_byok_clear),
                                        onClick = onRemoveToken,
                                        minHeight = 40.dp,
                                        modifier = Modifier.weight(1f),
                                        testTag = "github_pat_remove_button"
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                // 115dp Branch sync panel
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 115.dp)
                            .clip(colors.innerCardShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, colors.innerCardShape)
                            .padding(16.dp)
                            .testTag("github_branch_panel")
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = CodeveanIcons.GitBranch,
                                contentDescription = null,
                                tint = colors.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = github.currentBranch,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = RobotoMonoFontFamily
                                ),
                                color = colors.textPrimary
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = github.syncStatusLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SecondaryPillButton(
                                text = if (github.isSwitchingBranch) {
                                    stringResource(R.string.tools_github_switching_branch)
                                } else {
                                    stringResource(R.string.tools_github_switch_branch)
                                },
                                onClick = onOpenBranchSelector,
                                enabled = !github.isSwitchingBranch,
                                minHeight = 42.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "github_switch_branch_button"
                            )
                            PrimaryPillButton(
                                text = if (github.isSyncing) {
                                    stringResource(R.string.tools_github_syncing)
                                } else {
                                    stringResource(R.string.tools_github_sync_now)
                                },
                                onClick = onSyncNow,
                                leadingIcon = Icons.Rounded.Sync,
                                enabled = !github.isSyncing && !github.isSwitchingBranch,
                                minHeight = 42.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "github_sync_now_button"
                            )
                        }
                        if (github.isLinkedToGitHub && github.hasGitHubToken) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SecondaryPillButton(
                                    text = stringResource(R.string.tools_github_new_branch),
                                    onClick = onOpenCreateBranchSheet,
                                    leadingIcon = Icons.Rounded.Add,
                                    enabled = !github.isSwitchingBranch,
                                    minHeight = 40.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "github_new_branch_button"
                                )
                                SecondaryPillButton(
                                    text = stringResource(R.string.tools_github_create_pr),
                                    onClick = onOpenCreatePrSheet,
                                    leadingIcon = CodeveanIcons.GitBranch,
                                    enabled = !github.isSwitchingBranch,
                                    minHeight = 40.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "github_create_pr_button"
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            SecondaryPillButton(
                                text = "Pull & preview remote changes",
                                onClick = onOpenPullPreviewSheet,
                                leadingIcon = Icons.Rounded.Download,
                                enabled = !github.isSwitchingBranch,
                                minHeight = 40.dp,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "github_pull_preview_button"
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(22.dp))
                }

                if (github.pages.isWebProject) {
                    item(key = "github_publish_web_app_card") {
                        PublishWebAppPagesCard(
                            github = github,
                            onPublishLive = onPublishWebAppToPages
                        )
                        Spacer(modifier = Modifier.height(22.dp))
                    }
                }

                // GITHUB ACTIONS section + 155dp latest build card
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        CodeveanSectionLabel(text = stringResource(R.string.tools_github_actions_label))
                        Text(
                            text = if (github.isLinkedToGitHub && github.hasGitHubToken) {
                                stringResource(R.string.tools_github_actions_live_tag)
                            } else {
                                stringResource(R.string.tools_github_actions_connect_tag)
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = RobotoMonoFontFamily
                            ),
                            color = colors.textMuted
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 155.dp)
                            .clip(colors.innerCardShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, colors.innerCardShape)
                            .padding(16.dp)
                            .testTag("github_latest_build_card")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val dotColor = when {
                                    build.isPassed -> colors.success
                                    build.isRunning -> colors.redDot
                                    build.runId == null -> colors.textMuted
                                    else -> colors.error
                                }
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (build.runNumber > 0) {
                                        "${build.statusLabel}  ·  RUN #${build.runNumber}"
                                    } else {
                                        build.statusLabel
                                    },
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = dotColor
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = build.workflowTitle,
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${build.taskLabel} · ${build.branch} · ${build.durationLabel}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = RobotoMonoFontFamily
                            ),
                            color = colors.textMuted
                        )

                        val liveStatus = github.liveWorkflowStatus
                        val isLatestFailed = liveStatus?.isFailed == true ||
                            (build.runId != null && !build.isPassed && !build.isRunning)
                        val isLoadingLogsForLatest = github.isLoadingFailureLogsRunId != null &&
                            github.isLoadingFailureLogsRunId == (liveStatus?.runId ?: build.runId)

                        if (liveStatus != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            val liveSummary = buildList {
                                add("Status: ${liveStatus.status.uppercase()}")
                                liveStatus.conclusion?.takeIf { it.isNotBlank() }?.let {
                                    add("Conclusion: ${it.uppercase()}")
                                }
                                if (liveStatus.elapsedSeconds > 0) {
                                    add("${liveStatus.elapsedSeconds}s")
                                }
                            }.joinToString(" · ")
                            Text(
                                text = liveSummary,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = RobotoMonoFontFamily
                                ),
                                color = when {
                                    liveStatus.isPassed -> colors.success
                                    liveStatus.isFailed -> colors.error
                                    else -> colors.redDot
                                },
                                modifier = Modifier.testTag("github_live_workflow_status_line")
                            )
                            if (!liveStatus.failedJobName.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                val stepText = liveStatus.failedStepName?.takeIf { it.isNotBlank() }
                                    ?.let { " · Step: $it" }
                                    .orEmpty()
                                Text(
                                    text = "Failed job: ${liveStatus.failedJobName}$stepText",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = colors.error
                                )
                            }
                            if (!liveStatus.failureLogsPreview.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(colors.innerCardShape)
                                        .background(colors.canvas)
                                        .border(1.dp, colors.hairline, colors.innerCardShape)
                                        .padding(10.dp)
                                        .testTag("github_failure_logs_preview_box")
                                ) {
                                    Text(
                                        text = liveStatus.failureLogsPreview,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp
                                        ),
                                        color = colors.textPrimary,
                                        maxLines = 6,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (github.downloadedApkMeta != null && downloadedApkFile != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "APK ready: ${github.downloadedApkMeta.packageName} · ${github.downloadedApkMeta.fileSizeLabel}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = RobotoMonoFontFamily
                                ),
                                color = colors.success
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        if (isLatestFailed) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                SecondaryPillButton(
                                    text = if (isLoadingLogsForLatest) "Loading Logs…" else "View Logs",
                                    onClick = {
                                        onViewWorkflowFailureLogs(liveStatus?.runId ?: build.runId)
                                    },
                                    enabled = !isLoadingLogsForLatest,
                                    minHeight = 42.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "github_view_failure_logs_button"
                                )
                                SecondaryPillButton(
                                    text = "Fix with Core",
                                    onClick = {
                                        onFixWorkflowWithCore(liveStatus?.runId ?: build.runId)
                                    },
                                    leadingIcon = CodeveanIcons.CoreHex,
                                    enabled = !isLoadingLogsForLatest,
                                    minHeight = 42.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "github_fix_with_core_button"
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        val readyApkFile = downloadedApkFile
                        if (readyApkFile != null) {
                            SecondaryPillButton(
                                text = stringResource(R.string.run_sheet_install_apk_cta),
                                onClick = { onInstallDownloadedApk(readyApkFile) },
                                leadingIcon = Icons.Rounded.DownloadDone,
                                minHeight = 44.dp,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "github_install_apk_button"
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PrimaryPillButton(
                                text = if (github.isTriggeringBuild) {
                                    stringResource(R.string.tools_github_triggering_build)
                                } else {
                                    stringResource(R.string.tools_github_run_actions)
                                },
                                onClick = onTriggerActionsBuild,
                                leadingIcon = Icons.Rounded.PlayArrow,
                                enabled = !github.isTriggeringBuild && github.isLinkedToGitHub && github.hasGitHubToken,
                                minHeight = 42.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "github_run_actions_button"
                            )
                            val hasPassedWorkflowRun = github.workflowRuns.any {
                                it.status.equals("completed", ignoreCase = true) &&
                                    it.conclusion.equals("success", ignoreCase = true)
                            }
                            val canDownloadApk = if (github.workflowRuns.isNotEmpty()) {
                                hasPassedWorkflowRun
                            } else {
                                build.runId != null && build.isPassed
                            }
                            SecondaryPillButton(
                                text = if (github.isDownloadingApk && github.downloadingApkRunId == null) {
                                    stringResource(R.string.tools_github_downloading_apk)
                                } else {
                                    stringResource(R.string.tools_github_download_apk)
                                },
                                onClick = onDownloadApk,
                                leadingIcon = Icons.Rounded.Download,
                                enabled = !github.isDownloadingApk && canDownloadApk && github.hasGitHubToken,
                                minHeight = 42.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "github_download_apk_button"
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SecondaryPillButton(
                                text = when {
                                    github.isStartingCodespace ->
                                        github.codespacePhaseLabel
                                            ?: stringResource(R.string.tools_github_starting_cloud_shell)
                                    github.hasGitHubToken && !github.isLinkedToGitHub ->
                                        stringResource(R.string.tools_runtime_select_repo_cloud_shell)
                                    else ->
                                        stringResource(R.string.tools_github_open_cloud_shell)
                                },
                                onClick = onOpenCloudShell,
                                leadingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                                enabled = !github.isStartingCodespace && github.hasGitHubToken,
                                minHeight = 42.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "github_open_cloud_shell_button"
                            )
                            val runningCodespace = github.codespaceSession
                            if (runningCodespace != null) {
                                SecondaryPillButton(
                                    text = if (github.isStoppingCodespace) {
                                        stringResource(R.string.cloud_shell_stopping_short)
                                    } else {
                                        stringResource(R.string.cloud_shell_stop_short)
                                    },
                                    onClick = { onStopCodespace(runningCodespace.name) },
                                    enabled = !github.isStoppingCodespace,
                                    minHeight = 42.dp,
                                    testTag = "github_stop_codespace_button"
                                )
                            }
                        }

                        if (github.workflowRuns.size > 1) {
                            Spacer(modifier = Modifier.height(14.dp))
                            HairlineDivider()
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "RECENT WORKFLOW RUNS",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = RobotoMonoFontFamily
                                ),
                                color = colors.textMuted
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            github.workflowRuns.take(5).forEach { runItem ->
                                val runCompleted = runItem.status.equals("completed", ignoreCase = true)
                                val runPassed = runCompleted && runItem.conclusion.equals("success", ignoreCase = true)
                                val runRunning = !runCompleted
                                val runFailed = runCompleted && !runPassed
                                val runStatusLabel = when {
                                    runPassed -> "PASSED"
                                    runItem.status.equals("queued", ignoreCase = true) -> "QUEUED"
                                    runRunning -> "IN PROGRESS"
                                    else -> (runItem.conclusion ?: "FAILED").uppercase()
                                }
                                val runDotColor = when {
                                    runPassed -> colors.success
                                    runRunning -> colors.redDot
                                    else -> colors.error
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp)
                                        .testTag("github_workflow_run_row_${runItem.id}")
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(runDotColor)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "${runItem.name} #${runItem.runNumber} · ${runItem.headBranch}",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = RobotoMonoFontFamily
                                                ),
                                                color = colors.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = runStatusLabel,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = RobotoMonoFontFamily
                                            ),
                                            color = runDotColor
                                        )
                                    }
                                    if (runFailed) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            SecondaryPillButton(
                                                text = "View Logs",
                                                onClick = { onViewWorkflowFailureLogs(runItem.id) },
                                                minHeight = 34.dp,
                                                modifier = Modifier.weight(1f),
                                                testTag = "github_run_view_logs_${runItem.id}"
                                            )
                                            SecondaryPillButton(
                                                text = "Fix with Core",
                                                onClick = { onFixWorkflowWithCore(runItem.id) },
                                                leadingIcon = CodeveanIcons.CoreHex,
                                                minHeight = 34.dp,
                                                modifier = Modifier.weight(1f),
                                                testTag = "github_run_fix_with_core_${runItem.id}"
                                            )
                                        }
                                    } else if (runRunning) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        SecondaryPillButton(
                                            text = "Watch Live Status",
                                            onClick = { onWatchWorkflowRun(runItem.id) },
                                            minHeight = 34.dp,
                                            testTag = "github_run_watch_${runItem.id}"
                                        )
                                    } else if (runPassed) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        val isDownloadingThisRun =
                                            github.isDownloadingApk && github.downloadingApkRunId == runItem.id
                                        SecondaryPillButton(
                                            text = if (isDownloadingThisRun) {
                                                stringResource(R.string.tools_github_downloading_apk)
                                            } else {
                                                stringResource(R.string.tools_github_download_run_apk, runItem.runNumber)
                                            },
                                            onClick = { onDownloadApkForRun(runItem.id, runItem.runNumber) },
                                            leadingIcon = Icons.Rounded.Download,
                                            enabled = !github.isDownloadingApk && github.hasGitHubToken,
                                            minHeight = 48.dp,
                                            modifier = Modifier.fillMaxWidth(),
                                            testTag = "github_run_download_apk_${runItem.id}"
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(22.dp))
                }

                // COMMIT & PUSH panel (211dp proportion)
                item {
                    CodeveanSectionLabel(text = stringResource(R.string.tools_github_commit_section))
                    Spacer(modifier = Modifier.height(10.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(colors.innerCardShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, colors.innerCardShape)
                            .padding(16.dp)
                            .testTag("github_commit_panel")
                    ) {
                        val selectedCount = github.modifiedFiles.count { it.isSelected }
                        val allSelected = github.modifiedFiles.isNotEmpty() && selectedCount == github.modifiedFiles.size
                        val fileCountLabel = when {
                            github.modifiedFiles.isEmpty() -> "0 changes"
                            else -> "$selectedCount / ${github.modifiedFiles.size} selected to commit"
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = fileCountLabel,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary
                            )
                            if (github.modifiedFiles.isNotEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .clip(colors.chipShape)
                                        .clickable(role = Role.Button) {
                                            onSetAllModifiedFilesSelected(!allSelected)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 10.dp)
                                        .testTag("github_toggle_select_all_files"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (allSelected) "Deselect all" else "Select all",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = RobotoMonoFontFamily
                                        ),
                                        color = colors.textMuted
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))

                        if (github.modifiedFiles.isEmpty()) {
                            Text(
                                text = stringResource(R.string.tools_github_clean_tree),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        } else {
                            github.modifiedFiles.forEach { fileItem ->
                                val badgeColor = when (fileItem.statusBadge) {
                                    "A" -> colors.success
                                    "D" -> colors.redDot
                                    else -> colors.gitModified
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(colors.innerCardShape)
                                        .background(colors.canvas)
                                        .border(1.dp, colors.hairline, colors.innerCardShape)
                                        .clickable(role = Role.Button) {
                                            onOpenModifiedFileDiff(fileItem)
                                        }
                                        .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)
                                        .testTag("github_modified_file_${fileItem.fileName}"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clickable(role = Role.Checkbox) {
                                                onToggleModifiedFileSelected(fileItem.relativePath)
                                            }
                                            .testTag("github_modified_checkbox_${fileItem.fileName}"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(18.dp)
                                                .clip(colors.chipShape)
                                                .background(if (fileItem.isSelected) colors.textPrimary else colors.surface)
                                                .border(
                                                    width = 1.dp,
                                                    color = if (fileItem.isSelected) colors.textPrimary else colors.textSubtle,
                                                    shape = colors.chipShape
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (fileItem.isSelected) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = colors.canvas,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = fileItem.statusBadge,
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = badgeColor
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = fileItem.relativePath,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = RobotoMonoFontFamily
                                            ),
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = fileItem.summary,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = stringResource(R.string.tools_github_view_diff),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = colors.textSubtle,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        CodeveanFieldCard(
                            label = stringResource(R.string.tools_github_commit_message_label),
                            value = github.commitMessage,
                            onValueChange = onCommitMessageChanged,
                            placeholder = stringResource(R.string.tools_github_commit_placeholder),
                            testTag = "github_commit_message_input"
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        PrimaryPillButton(
                            text = if (github.isPushing) {
                                stringResource(R.string.tools_github_pushing)
                            } else {
                                stringResource(R.string.tools_github_commit_push_cta)
                            },
                            onClick = onCommitAndPush,
                            enabled = !github.isPushing &&
                                github.commitMessage.isNotBlank() &&
                                selectedCount > 0,
                            minHeight = 44.dp,
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "github_commit_push_button"
                        )
                    }

                    Spacer(modifier = Modifier.height(28.dp))
                }
                }
                }
            }
        }
    }

    if (isDeveloperMode && github.isBranchSheetVisible) {
        BranchSelectorSheet(
            branches = github.availableBranches,
            currentBranch = github.currentBranch,
            onSelectBranch = onSelectBranch,
            onDismiss = onDismissBranchSelector
        )
    }

    val pendingBranch = github.pendingBranchSwitch
    if (isDeveloperMode && pendingBranch != null) {
        ConfirmBranchSwitchDialog(
            targetBranch = pendingBranch,
            modifiedCount = github.modifiedFiles.size,
            onConfirmSwitch = onConfirmBranchSwitch,
            onDismiss = onDismissPendingBranchSwitch
        )
    }

    if (isDeveloperMode && github.isCreateBranchSheetVisible) {
        CreateBranchSheet(
            sourceBranch = github.currentBranch,
            branchName = github.createBranchNameInput,
            isCreating = github.isCreatingBranch,
            errorMessage = github.createBranchError,
            onBranchNameChanged = onCreateBranchNameChanged,
            onSubmitCreateBranch = onSubmitCreateBranch,
            onDismiss = onDismissCreateBranchSheet
        )
    }

    if (isDeveloperMode && github.isCreatePrSheetVisible) {
        CreatePullRequestSheet(
            headBranch = github.currentBranch,
            baseBranch = github.createPrBaseBranch,
            availableBranches = github.availableBranches,
            title = github.createPrTitleInput,
            body = github.createPrBodyInput,
            isCreating = github.isCreatingPr,
            errorMessage = github.createPrError,
            onTitleChanged = onCreatePrTitleChanged,
            onBodyChanged = onCreatePrBodyChanged,
            onBaseBranchChanged = onCreatePrBaseBranchChanged,
            onSubmitCreatePr = onSubmitCreatePullRequest,
            onDismiss = onDismissCreatePrSheet
        )
    }

    if (github.isCreateRepoSheetVisible) {
        CreateGitHubRepoSheet(
            repoName = github.createRepoNameInput,
            description = github.createRepoDescriptionInput,
            isPrivate = github.createRepoIsPrivate,
            isCreating = github.isCreatingRepo,
            errorMessage = github.createRepoError,
            onRepoNameChanged = onCreateRepoNameChanged,
            onDescriptionChanged = onCreateRepoDescriptionChanged,
            onPrivateChanged = onCreateRepoPrivateChanged,
            onSubmitCreateAndPush = onSubmitCreateAndPushRepo,
            onDismiss = onDismissCreateRepoSheet
        )
    }

    if (github.isPullPreviewSheetVisible) {
        PullPreviewSheet(
            repoSlug = github.repoSlug,
            branch = github.currentBranch,
            isLoading = github.isLoadingPullPreview,
            isApplying = github.isApplyingPull,
            items = github.pullPreviewItems,
            errorMessage = github.pullPreviewError,
            onApplyRemoteChanges = onApplyPulledChanges,
            onDismiss = onDismissPullPreviewSheet,
            isDeveloperMode = isDeveloperMode
        )
    }

    val activeFailureReport = github.activeFailureLogSheetReport
    if (isDeveloperMode && activeFailureReport != null) {
        WorkflowFailureLogSheet(
            report = activeFailureReport,
            onFixWithCore = {
                onDismissWorkflowFailureLogs()
                onFixWorkflowWithCore(activeFailureReport.runId)
            },
            onDismiss = onDismissWorkflowFailureLogs
        )
    }

    if (uiState.isRuntimeInfoSheetVisible) {
        ExecutionRuntimeInfoSheet(
            workspaceName = uiState.activeProject?.name ?: "Workspace",
            isTermuxInstalled = uiState.isTermuxInstalled,
            hasTermuxPermission = uiState.hasTermuxPermission,
            isLinkedToGitHub = github.isLinkedToGitHub,
            hasGitHubToken = github.hasGitHubToken,
            gitHubUserLogin = github.gitHubUserLogin,
            linkedRepoSlug = github.repoSlug.takeIf { github.isLinkedToGitHub },
            isStartingCodespace = github.isStartingCodespace,
            codespacePhaseLabel = github.codespacePhaseLabel,
            activeCodespaceName = github.codespaceSession?.name,
            isStoppingCodespace = github.isStoppingCodespace,
            errorBanner = github.errorBanner,
            isDeveloperMode = isDeveloperMode,
            onOpenCloudShell = onOpenCloudShell,
            onStopCodespace = onStopCodespace,
            onOpenGitHubBuilds = onDismissExecutionRuntime,
            onDismiss = onDismissExecutionRuntime
        )
    }
}

@Composable
private fun GitHubQuickActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    highlightDot: Boolean = false,
    enabled: Boolean = true,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(colors.pillShape)
            .background(colors.surface)
            .border(1.dp, colors.hairlineStrong, colors.pillShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) colors.textPrimary else colors.textMuted,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) colors.textPrimary else colors.textMuted,
            maxLines = 1
        )
        if (highlightDot) {
            RedDotIndicator(size = 5.dp)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkflowFailureLogSheet(
    report: com.sidvean.codevean.core.data.remote.WorkflowFailureLogReport,
    onFixWithCore: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("github_failure_logs_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${report.workflowName} · #${report.runNumber}",
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${report.owner}/${report.repo} · ${report.branch}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = RobotoMonoFontFamily
                        ),
                        color = colors.textMuted
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary
                    )
                }
            }
            if (report.failedJobs.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                val failedSummary = report.failedJobs.joinToString(" · ") { job ->
                    if (job.failedStepNames.isNotEmpty()) {
                        "${job.jobName} (${job.failedStepNames.joinToString(", ")})"
                    } else {
                        job.jobName
                    }
                }
                Text(
                    text = "Failed: $failedSummary",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = RobotoMonoFontFamily
                    ),
                    color = colors.error
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            val logLines = remember(report.logExcerpt) {
                report.logExcerpt.lines()
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .clip(colors.innerCardShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.innerCardShape)
                    .padding(12.dp)
                    .testTag("github_failure_logs_sheet_content")
            ) {
                itemsIndexed(logLines, key = { index, _ -> index }) { _, line ->
                    val isErrorHighlight = line.contains("error:", ignoreCase = true) ||
                        line.contains("FAILURE:", ignoreCase = true) ||
                        line.contains("Execution failed", ignoreCase = true) ||
                        line.contains("Exception", ignoreCase = true)
                    Text(
                        text = line.ifEmpty { " " },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        ),
                        color = if (isErrorHighlight) colors.error else colors.textPrimary
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SecondaryPillButton(
                    text = "Close",
                    onClick = onDismiss,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "github_failure_logs_close_button"
                )
                PrimaryPillButton(
                    text = "Fix with Core",
                    onClick = onFixWithCore,
                    leadingIcon = CodeveanIcons.CoreHex,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "github_failure_logs_fix_with_core_button"
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoLinkPickerSheet(
    repos: List<GitHubRepoDto>,
    currentSlug: String,
    isLoading: Boolean = false,
    onSelectRepo: (GitHubRepoDto) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }
    val filteredRepos = remember(repos, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            repos
        } else {
            repos.filter { repo ->
                repo.fullName.contains(q, ignoreCase = true) ||
                    repo.name.contains(q, ignoreCase = true) ||
                    repo.defaultBranch.contains(q, ignoreCase = true)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("github_repo_picker_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.tools_github_link_repo),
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
            Spacer(modifier = Modifier.height(10.dp))
            if (repos.isNotEmpty()) {
                CodeveanFieldCard(
                    label = "FILTER REPOSITORIES (${filteredRepos.size}/${repos.size})",
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "Search owner/repo…",
                    monospaceValue = true,
                    testTag = "github_repo_picker_search_input"
                )
                Spacer(modifier = Modifier.height(10.dp))
            }
            if (isLoading && repos.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        color = colors.textPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Loading GitHub repositories…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted
                    )
                }
            } else if (repos.isEmpty()) {
                Text(
                    text = stringResource(R.string.tools_github_no_repos_found),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            } else if (filteredRepos.isEmpty()) {
                Text(
                    text = "No repositories match \"$searchQuery\".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                    modifier = Modifier.padding(vertical = 16.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                ) {
                    items(filteredRepos, key = { it.id }) { repo ->
                        val isSelected = repo.fullName.equals(currentSlug, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 54.dp)
                                .clickable(role = Role.RadioButton) { onSelectRepo(repo) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = repo.fullName,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                    ),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${repo.defaultBranch} · ${if (repo.private) "Private" else "Public"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        HairlineDivider()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BranchSelectorSheet(
    branches: List<String>,
    currentBranch: String,
    onSelectBranch: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("github_branch_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.tools_github_switch_branch),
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
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                branches.forEach { branch ->
                    val isCurrent = branch == currentBranch
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .clickable(role = Role.RadioButton) { onSelectBranch(branch) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = CodeveanIcons.GitBranch,
                                contentDescription = null,
                                tint = if (isCurrent) colors.textPrimary else colors.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = branch,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = colors.textPrimary
                            )
                        }
                        if (isCurrent) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = colors.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    HairlineDivider()
                }
            }
        }
    }
}

@Composable
private fun CompactBackgroundJobsSection(
    jobs: List<BackgroundJobRecord>,
    isLoading: Boolean,
    errorMessage: String?,
    activeApprovalJobId: String?,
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
        jobs.isNotEmpty() -> "${jobs.size}"
        else -> "IDLE"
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
            .border(1.dp, colors.hairlineStrong, colors.cardShape)
            .padding(14.dp)
            .testTag("github_bg_jobs_section")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                CodeveanSectionLabel(text = stringResource(R.string.tools_bg_jobs_title))
                CodeveanStatusBadge(
                    label = headerBadgeLabel,
                    state = headerBadgeState
                )
            }
            IconButton(
                onClick = onRefresh,
                enabled = !isLoading,
                modifier = Modifier.testTag("github_bg_jobs_refresh_button")
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = colors.textPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.tools_bg_jobs_refresh_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        HairlineDivider()
        Spacer(modifier = Modifier.height(10.dp))

        when {
            !errorMessage.isNullOrBlank() -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error
                    )
                    ReportBugButton(
                        area = "Cloud Runner",
                        errorDetails = errorMessage,
                        summaryTitle = "Background runner error",
                        minHeight = 38.dp,
                        testTag = "github_bg_jobs_report_bug_button"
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
                    val normalizedStatus = job.status.trim().lowercase(Locale.US)
                    val needsApproval = normalizedStatus == "needs_approval"
                    val statusGlyph = when (normalizedStatus) {
                        "done", "completed", "running" -> CodeveanStatusGlyph.ACTIVE
                        "failed", "error", "needs_approval" -> CodeveanStatusGlyph.ATTENTION
                        else -> CodeveanStatusGlyph.IDLE
                    }
                    val statusAccent = when (normalizedStatus) {
                        "done", "completed" -> colors.success
                        "failed", "error", "needs_approval" -> colors.redDot
                        "running" -> colors.sun
                        else -> null
                    }
                    val statusLabel = when (normalizedStatus) {
                        "needs_approval" -> "APPROVAL"
                        "" -> "QUEUED"
                        else -> normalizedStatus.uppercase(Locale.US)
                    }
                    val commandOrDetail = job.error?.takeIf { it.isNotBlank() }
                        ?: job.resultSummary?.takeIf { it.isNotBlank() }
                        ?: job.logs.lastOrNull { it.isNotBlank() }
                        ?: job.type.takeIf { it.isNotBlank() }
                    val timeLabel = formatBackgroundJobTimeLabel(
                        updatedAt = job.updatedAt,
                        createdAt = job.createdAt
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("github_bg_job_row_${job.jobId}")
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

                        if (!commandOrDetail.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = commandOrDetail,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 11.5.sp
                                ),
                                color = if (!job.error.isNullOrBlank()) colors.error else colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (timeLabel != null) {
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = timeLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 10.5.sp
                                ),
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (needsApproval) {
                            Spacer(modifier = Modifier.height(8.dp))
                            val isSubmitting = activeApprovalJobId == job.jobId
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                PrimaryPillButton(
                                    text = stringResource(R.string.tools_bg_jobs_approve_cta),
                                    onClick = { onApprove(job.jobId) },
                                    enabled = !isSubmitting,
                                    minHeight = 36.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "github_bg_job_approve_${job.jobId}"
                                )
                                SecondaryPillButton(
                                    text = stringResource(R.string.tools_bg_jobs_reject_cta),
                                    onClick = { onReject(job.jobId) },
                                    enabled = !isSubmitting,
                                    minHeight = 36.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "github_bg_job_reject_${job.jobId}"
                                )
                            }
                        }
                    }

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

private fun formatBackgroundJobTimeLabel(
    updatedAt: String?,
    createdAt: String?
): String? {
    val raw = updatedAt?.trim()?.takeIf { it.isNotEmpty() }
        ?: createdAt?.trim()?.takeIf { it.isNotEmpty() }
        ?: return null
    val parsedInstant = runCatching {
        val numeric = raw.toLongOrNull()
        when {
            numeric != null && numeric > 10_000_000_000L -> Instant.ofEpochMilli(numeric)
            numeric != null -> Instant.ofEpochSecond(numeric)
            else -> Instant.parse(raw)
        }
    }.getOrNull() ?: return "Updated $raw"

    val elapsedSeconds = Duration.between(parsedInstant, Instant.now()).seconds.coerceAtLeast(0L)
    val relative = when {
        elapsedSeconds < 60L -> "${elapsedSeconds}s ago"
        elapsedSeconds < 3600L -> "${elapsedSeconds / 60L}m ago"
        elapsedSeconds < 86400L -> "${elapsedSeconds / 3600L}h ago"
        else -> "${elapsedSeconds / 86400L}d ago"
    }
    return "Updated $relative"
}

@Composable
internal fun PublishWebAppPagesCard(
    github: GitHubWorkspaceUiState,
    onPublishLive: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val reducedMotion = LocalReducedMotion.current
    val context = LocalContext.current
    val pages = github.pages
    val targetBranch = github.currentBranch.ifBlank { "main" }
    val activeBranch = pages.info?.branch?.takeIf { it.isNotBlank() } ?: targetBranch
    val activePath = pages.info?.path?.takeIf { it.isNotBlank() } ?: pages.detectedPagesPath
    val fallbackSiteUrl = remember(github.repoSlug, github.isLinkedToGitHub) {
        if (!github.isLinkedToGitHub) {
            null
        } else {
            val parts = github.repoSlug.split('/').filter { it.isNotBlank() }
            if (parts.size == 2) {
                GitHubSyncCoordinator.defaultPagesUrl(parts[0], parts[1])
            } else {
                null
            }
        }
    }
    val siteUrl = pages.info?.htmlUrl?.takeIf { it.isNotBlank() } ?: fallbackSiteUrl
    var copiedRecently by remember { mutableStateOf(false) }

    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(2_200L)
            copiedRecently = false
        }
    }

    val pagesInfo = pages.info
    val isEnabled = pagesInfo?.isEnabled == true
    val isLive = pagesInfo != null && isEnabled && pagesInfo.status.equals("built", ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(colors.cardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairlineStrong, colors.cardShape)
            .padding(16.dp)
            .testTag("github_publish_web_app_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Public,
                    contentDescription = null,
                    tint = if (isLive) colors.success else colors.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = stringResource(R.string.github_pages_card_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.github_pages_eyebrow),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 10.sp,
                            letterSpacing = 1.sp
                        ),
                        color = colors.textMuted
                    )
                }
            }

            if (isEnabled) {
                Row(
                    modifier = Modifier
                        .clip(colors.pillShape)
                        .background(colors.canvas)
                        .border(
                            1.dp,
                            if (isLive) colors.success.copy(alpha = 0.45f) else colors.hairlineStrong,
                            colors.pillShape
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                        .testTag("github_pages_status_badge"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!isLive && !reducedMotion) {
                        CircularProgressIndicator(
                            color = colors.textPrimary,
                            strokeWidth = 1.75.dp,
                            modifier = Modifier.size(10.dp)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isLive) colors.success else colors.redDot)
                        )
                    }
                    Text(
                        text = if (isLive) {
                            stringResource(R.string.github_pages_status_live)
                        } else {
                            stringResource(R.string.github_pages_status_building)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = if (isLive) colors.success else colors.textPrimary
                    )
                }
            } else {
                Text(
                    text = "$activeBranch · $activePath",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = RobotoMonoFontFamily
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when {
            !github.hasGitHubToken || !github.isLinkedToGitHub -> {
                Text(
                    text = if (!github.hasGitHubToken) {
                        stringResource(R.string.github_pages_connect_first_subtitle)
                    } else {
                        stringResource(R.string.github_pages_link_repo_first_subtitle)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.testTag("github_pages_unlinked_subtitle")
                )
            }

            isEnabled -> {
                Text(
                    text = pages.statusMessage?.takeIf { it.isNotBlank() }
                        ?: "$activeBranch · $activePath",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
                if (pages.statusMessage?.isNotBlank() == true) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "$activeBranch · $activePath",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily
                        ),
                        color = colors.textMuted
                    )
                }
                if (!siteUrl.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(colors.innerCardShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.innerCardShape)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("github_pages_live_url_box")
                    ) {
                        Text(
                            text = siteUrl,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = RobotoMonoFontFamily
                            ),
                            color = colors.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PublishPagesActionButton(
                            text = stringResource(R.string.github_pages_action_open),
                            icon = Icons.AutoMirrored.Rounded.OpenInNew,
                            onClick = {
                                val trimmed = siteUrl.trim()
                                val isSafeHttpUrl = trimmed.startsWith("https://", ignoreCase = true) ||
                                    trimmed.startsWith("http://", ignoreCase = true)
                                if (isSafeHttpUrl) {
                                    val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    runCatching { context.startActivity(openIntent) }.onFailure {
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.github_pages_open_failed),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            testTag = "github_pages_open_button"
                        )
                        PublishPagesActionButton(
                            text = if (copiedRecently) {
                                stringResource(R.string.github_pages_action_copied)
                            } else {
                                stringResource(R.string.github_pages_action_copy)
                            },
                            icon = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("GitHub Pages URL", siteUrl))
                                copiedRecently = true
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.github_pages_copied_toast),
                                    Toast.LENGTH_SHORT
                                ).show()
                            },
                            modifier = Modifier.weight(1f),
                            testTag = "github_pages_copy_button"
                        )
                        PublishPagesActionButton(
                            text = stringResource(R.string.github_pages_action_share),
                            icon = Icons.Rounded.Share,
                            onClick = {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, siteUrl)
                                }
                                val chooser = Intent.createChooser(sendIntent, siteUrl).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                runCatching { context.startActivity(chooser) }
                            },
                            modifier = Modifier.weight(1f),
                            testTag = "github_pages_share_button"
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                } else {
                    Spacer(modifier = Modifier.height(12.dp))
                }

                SecondaryPillButton(
                    text = if (pages.isPublishing) {
                        pages.statusMessage?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.github_pages_updating_cta)
                    } else {
                        stringResource(R.string.github_pages_action_republish)
                    },
                    onClick = onPublishLive,
                    leadingIcon = Icons.Rounded.Refresh,
                    enabled = !pages.isPublishing,
                    minHeight = 48.dp,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "github_pages_republish_button"
                )
            }

            else -> {
                Text(
                    text = if (pages.isPublishing && !pages.statusMessage.isNullOrBlank()) {
                        pages.statusMessage
                    } else {
                        "Publish from branch $activeBranch ($activePath)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
                Spacer(modifier = Modifier.height(12.dp))
                PrimaryPillButton(
                    text = if (pages.isPublishing) {
                        stringResource(R.string.github_pages_publishing_cta)
                    } else {
                        stringResource(R.string.github_pages_publish_live_cta)
                    },
                    onClick = onPublishLive,
                    leadingIcon = if (pages.isPublishing) null else Icons.Outlined.CloudUpload,
                    enabled = !pages.isPublishing,
                    minHeight = 48.dp,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "github_pages_publish_live_button"
                )
                if (pages.isPublishing && !reducedMotion) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            color = colors.textPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = pages.statusMessage ?: stringResource(R.string.github_pages_publishing_cta),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted
                        )
                    }
                }
            }
        }

        if (!pages.errorMessage.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.innerCardShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.error.copy(alpha = 0.55f), colors.innerCardShape)
                    .padding(12.dp)
                    .testTag("github_pages_error_banner")
            ) {
                Text(
                    text = pages.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(10.dp))
                SecondaryPillButton(
                    text = stringResource(R.string.github_pages_action_retry),
                    onClick = onPublishLive,
                    leadingIcon = Icons.Rounded.Refresh,
                    enabled = !pages.isPublishing,
                    minHeight = 48.dp,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "github_pages_retry_button"
                )
            }
        }
    }
}

@Composable
private fun PublishPagesActionButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(colors.pillShape)
            .background(colors.secondaryButtonBg)
            .border(1.dp, colors.secondaryButtonBorder, colors.pillShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.secondaryButtonContent,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = colors.secondaryButtonContent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}


