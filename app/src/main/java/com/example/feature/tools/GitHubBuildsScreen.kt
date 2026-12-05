package com.example.feature.tools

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.data.remote.GitHubRepoDto
import com.example.core.designsystem.CodeveanFieldCard
import com.example.core.designsystem.CodeveanIcons
import com.example.core.designsystem.CodeveanSectionLabel
import com.example.core.designsystem.HairlineDivider
import com.example.core.designsystem.LocalCodeveanColors
import com.example.core.designsystem.PrimaryPillButton
import com.example.core.designsystem.RedDotIndicator
import com.example.core.designsystem.RobotoMonoFontFamily
import com.example.core.designsystem.SecondaryPillButton
import com.example.feature.projects.CodeveanSheetDragHandle
import java.io.File

/**
 * Screen 11 — GitHub & builds.
 * Live GitHub REST API, GitHub Actions workflow dispatch & APK artifact download/install,
 * GitHub Codespaces Cloud Shell launcher, encrypted PAT management, and atomic Git Data API commit & push.
 */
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
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val github = uiState.github
    val build = github.latestBuild
    val downloadedApkFile = github.downloadedApkPath?.let { File(it) }?.takeIf { it.exists() }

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
            // 55dp header: back + CONNECTED TOOLS / GITHUB + GitHub & builds + refresh icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.tools_github_eyebrow),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 10.5.sp,
                            letterSpacing = 1.1.sp
                        ),
                        color = colors.textMuted
                    )
                    Text(
                        text = stringResource(R.string.tools_github_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary
                    )
                }
                IconButton(
                    onClick = onSyncNow,
                    modifier = Modifier.testTag("github_history_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = stringResource(R.string.tools_github_history_cd),
                        tint = colors.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                    .testTag("github_builds_list")
            ) {
                // Repo slug subtitle + Link Repo action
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
                                        .clip(CircleShape)
                                        .background(colors.surface)
                                        .border(1.dp, colors.hairline, CircleShape)
                                        .clickable(role = Role.Button, onClick = onOpenCreateRepoSheet)
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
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
                                        .clip(CircleShape)
                                        .background(colors.surface)
                                        .border(1.dp, colors.hairline, CircleShape)
                                        .clickable(role = Role.Button, onClick = onOpenRepoPicker)
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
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

                // Honest auth / conflict / offline banner
                if (!github.errorBanner.isNullOrBlank()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surface)
                                .border(
                                    1.dp,
                                    if (github.isConflictBanner) colors.redDot else colors.error,
                                    RoundedCornerShape(10.dp)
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
                            if (github.isAuthExpired) {
                                Spacer(modifier = Modifier.height(10.dp))
                                PrimaryPillButton(
                                    text = if (github.isReconnectingAuth) {
                                        stringResource(R.string.tools_github_reconnecting)
                                    } else {
                                        stringResource(R.string.tools_github_reconnect_cta)
                                    },
                                    onClick = onReconnectGitHub,
                                    leadingIcon = CodeveanIcons.GitBranch,
                                    enabled = !github.isReconnectingAuth,
                                    minHeight = 40.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                    testTag = "github_reconnect_button"
                                )
                            } else if (github.isConflictBanner) {
                                Spacer(modifier = Modifier.height(10.dp))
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
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }

                // Encrypted GitHub PAT connection panel (never displays raw token)
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                            .padding(14.dp)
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
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = if (github.gitHubUserLogin != null) {
                                            "@${github.gitHubUserLogin}"
                                        } else {
                                            stringResource(R.string.tools_github_pat_title)
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = github.maskedGitHubToken
                                            ?: stringResource(R.string.tools_github_pat_not_set),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = RobotoMonoFontFamily
                                        ),
                                        color = colors.textMuted
                                    )
                                }
                            }
                            SecondaryPillButton(
                                text = if (github.hasGitHubToken) {
                                    stringResource(R.string.tools_byok_replace_key)
                                } else {
                                    stringResource(R.string.tools_github_add_pat)
                                },
                                onClick = if (github.isTokenEditorVisible) onCloseTokenEditor else onOpenTokenEditor,
                                minHeight = 36.dp,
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
                                leadingIcon = CodeveanIcons.GitBranch,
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
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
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
                                text = stringResource(R.string.tools_github_switch_branch),
                                onClick = onOpenBranchSelector,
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
                                enabled = !github.isSyncing,
                                minHeight = 42.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "github_sync_now_button"
                            )
                        }
                        if (github.isLinkedToGitHub && github.hasGitHubToken) {
                            Spacer(modifier = Modifier.height(10.dp))
                            SecondaryPillButton(
                                text = "Pull & preview remote changes",
                                onClick = onOpenPullPreviewSheet,
                                leadingIcon = Icons.Rounded.Download,
                                minHeight = 40.dp,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "github_pull_preview_button"
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(22.dp))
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
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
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

                        if (downloadedApkFile != null) {
                            PrimaryPillButton(
                                text = stringResource(R.string.run_sheet_install_apk_cta),
                                onClick = { onInstallDownloadedApk(downloadedApkFile) },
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
                            SecondaryPillButton(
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
                            PrimaryPillButton(
                                text = if (github.isDownloadingApk) {
                                    stringResource(R.string.tools_github_downloading_apk)
                                } else {
                                    stringResource(R.string.tools_github_download_apk)
                                },
                                onClick = onDownloadApk,
                                leadingIcon = Icons.Rounded.Download,
                                enabled = !github.isDownloadingApk && build.runId != null && github.hasGitHubToken,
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
                                leadingIcon = Icons.Outlined.CloudQueue,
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
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                            .padding(16.dp)
                            .testTag("github_commit_panel")
                    ) {
                        val fileCountLabel = if (github.modifiedFiles.size == 1) {
                            "1 file ready to commit"
                        } else {
                            "${github.modifiedFiles.size} files ready to commit"
                        }
                        Text(
                            text = fileCountLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        if (github.modifiedFiles.isEmpty()) {
                            Text(
                                text = stringResource(R.string.tools_github_clean_tree),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        } else {
                            github.modifiedFiles.forEach { fileItem ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(colors.canvas)
                                        .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                                        .clickable(role = Role.Button) {
                                            onOpenModifiedFileDiff(fileItem)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .testTag("github_modified_file_${fileItem.fileName}"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = fileItem.statusBadge,
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = colors.gitModified
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = fileItem.fileName,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = RobotoMonoFontFamily
                                        ),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = stringResource(R.string.tools_github_view_diff),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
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
                            enabled = !github.isPushing && github.commitMessage.isNotBlank(),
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

    if (github.isBranchSheetVisible) {
        BranchSelectorSheet(
            branches = github.availableBranches,
            currentBranch = github.currentBranch,
            onSelectBranch = onSelectBranch,
            onDismiss = onDismissBranchSelector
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
            onDismiss = onDismissPullPreviewSheet
        )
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("github_repo_picker_sheet")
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
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                ) {
                    items(repos, key = { it.id }) { repo ->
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
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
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
