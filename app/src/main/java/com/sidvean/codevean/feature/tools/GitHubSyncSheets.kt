package com.sidvean.codevean.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.inputShape
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.core.ui.ReportBugButton
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle

enum class RemotePullChangeKind(val badge: String) {
    ADDED("A"),
    MODIFIED("M"),
    DELETED("D"),
    UNCHANGED("=")
}

data class RemotePullPreviewItem(
    val relativePath: String,
    val kind: RemotePullChangeKind,
    val remoteContent: String,
    val localContent: String?,
    val addedLines: Int,
    val removedLines: Int
)

/**
 * Carbon + Red Dot modal bottom sheet for creating a new GitHub repository directly from a local workspace
 * and pushing all workspace files in one tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateGitHubRepoSheet(
    repoName: String,
    description: String,
    isPrivate: Boolean,
    isCreating: Boolean,
    errorMessage: String?,
    onRepoNameChanged: (String) -> Unit,
    onDescriptionChanged: (String) -> Unit,
    onPrivateChanged: (Boolean) -> Unit,
    onSubmitCreateAndPush: () -> Unit,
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
        modifier = Modifier.testTag("create_github_repo_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Create GitHub repository",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("create_repo_sheet_close")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            Text(
                text = "Push this workspace to a new GitHub repo.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CodeveanSectionLabel(text = "REPOSITORY NAME")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(colors.inputShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.inputShape)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = repoName,
                        onValueChange = onRepoNameChanged,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = RobotoMonoFontFamily,
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.redDot),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("create_repo_name_input"),
                        decorationBox = { inner ->
                            if (repoName.isEmpty()) {
                                Text(
                                    text = "my-codevean-app",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textDim
                                )
                            }
                            inner()
                        }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CodeveanSectionLabel(text = "DESCRIPTION (OPTIONAL)")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(colors.inputShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.inputShape)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = description,
                        onValueChange = onDescriptionChanged,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.redDot),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("create_repo_description_input"),
                        decorationBox = { inner ->
                            if (description.isEmpty()) {
                                Text(
                                    text = "Built on Android with Codevean",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textDim
                                )
                            }
                            inner()
                        }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(colors.innerCardShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.innerCardShape)
                    .toggleable(
                        value = isPrivate,
                        role = Role.Switch,
                        onValueChange = onPrivateChanged
                    )
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (isPrivate) Icons.Outlined.Lock else Icons.Outlined.Public,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = if (isPrivate) "Private repository" else "Public repository",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary
                        )
                        Text(
                            text = if (isPrivate) "Only you and collaborators can view" else "Anyone on GitHub can view",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                    }
                }
                Switch(
                    checked = isPrivate,
                    onCheckedChange = null,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.canvas,
                        checkedTrackColor = colors.textPrimary,
                        uncheckedThumbColor = colors.textMuted,
                        uncheckedTrackColor = colors.surface
                    )
                )
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error
                )
                ReportBugButton(
                    area = "GitHub Sync",
                    errorDetails = errorMessage,
                    summaryTitle = "Create repository failed",
                    minHeight = 38.dp,
                    testTag = "create_repo_report_bug_button"
                )
            }

            PrimaryPillButton(
                text = if (isCreating) "Creating & pushing…" else "Create repo & push files",
                onClick = onSubmitCreateAndPush,
                enabled = !isCreating && repoName.trim().isNotEmpty(),
                minHeight = 46.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "create_repo_submit_button"
            )
        }
    }
}

/**
 * Carbon + Red Dot modal sheet for Two-Way GitHub Pull & Conflict/Diff Preview.
 * Lists incoming remote file changes vs local workspace files before applying them to disk.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullPreviewSheet(
    repoSlug: String,
    branch: String,
    isLoading: Boolean,
    isApplying: Boolean,
    items: List<RemotePullPreviewItem>,
    errorMessage: String?,
    onApplyRemoteChanges: () -> Unit,
    onDismiss: () -> Unit,
    isDeveloperMode: Boolean = true
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val changedItems = items.filter { it.kind != RemotePullChangeKind.UNCHANGED }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("pull_preview_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isDeveloperMode) "Pull & preview remote changes" else "Get Latest",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = if (isDeveloperMode) "$repoSlug · $branch" else repoSlug,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily
                        ),
                        color = colors.textMuted
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("pull_preview_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            when {
                isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = colors.textPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = if (isDeveloperMode) {
                                    "Comparing remote branch with local workspace…"
                                } else {
                                    "Checking GitHub for updates…"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                    }
                }
                !errorMessage.isNullOrBlank() -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.error
                        )
                        ReportBugButton(
                            area = "GitHub Sync",
                            errorDetails = errorMessage,
                            summaryTitle = "Pull preview failed",
                            minHeight = 40.dp,
                            testTag = "pull_preview_report_bug_button"
                        )
                    }
                }
                changedItems.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(colors.innerCardShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.innerCardShape)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isDeveloperMode) {
                                "Local workspace is up to date with $repoSlug ($branch)."
                            } else {
                                "Your workspace is already up to date."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.success
                        )
                    }
                }
                else -> {
                    Text(
                        text = if (isDeveloperMode) {
                            "${changedItems.size} file${if (changedItems.size == 1) "" else "s"} differ on GitHub. Applying will snapshot a checkpoint first so you can roll back anytime."
                        } else {
                            "${changedItems.size} updated file${if (changedItems.size == 1) "" else "s"} ready to download. A backup is saved automatically first."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .clip(colors.innerCardShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.innerCardShape),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        items(changedItems, key = { it.relativePath }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = item.kind.badge,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = when (item.kind) {
                                        RemotePullChangeKind.ADDED -> colors.success
                                        RemotePullChangeKind.DELETED -> colors.error
                                        else -> colors.codeBlue
                                    }
                                )
                                Text(
                                    text = item.relativePath,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "+${item.addedLines} / -${item.removedLines}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = colors.textMuted
                                )
                            }
                            HairlineDivider()
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SecondaryPillButton(
                            text = "Cancel",
                            onClick = onDismiss,
                            modifier = Modifier.weight(0.9f),
                            testTag = "pull_preview_cancel_button"
                        )
                        PrimaryPillButton(
                            text = when {
                                isApplying && isDeveloperMode -> "Pulling…"
                                isApplying -> "Downloading…"
                                isDeveloperMode -> "Apply ${changedItems.size} file${if (changedItems.size == 1) "" else "s"}"
                                else -> "Download ${changedItems.size} file${if (changedItems.size == 1) "" else "s"}"
                            },
                            onClick = onApplyRemoteChanges,
                            enabled = !isApplying,
                            modifier = Modifier.weight(1.1f),
                            testTag = "pull_preview_apply_button"
                        )
                    }
                }
            }
        }
    }
}

/**
 * Carbon + Red Dot modal sheet to create a real remote Git branch from the active branch.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateBranchSheet(
    sourceBranch: String,
    branchName: String,
    isCreating: Boolean,
    errorMessage: String?,
    onBranchNameChanged: (String) -> Unit,
    onSubmitCreateBranch: () -> Unit,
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
        modifier = Modifier.testTag("create_branch_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Create branch",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("create_branch_sheet_close")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            Text(
                text = "Branch off '$sourceBranch' and switch immediately.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CodeveanSectionLabel(text = "NEW BRANCH NAME")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(colors.inputShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.inputShape)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = branchName,
                        onValueChange = onBranchNameChanged,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = RobotoMonoFontFamily,
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.redDot),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("create_branch_name_input"),
                        decorationBox = { inner ->
                            if (branchName.isEmpty()) {
                                Text(
                                    text = "feature/real-git-sync",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = colors.textDim
                                )
                            }
                            inner()
                        }
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error
                )
                ReportBugButton(
                    area = "GitHub Sync",
                    errorDetails = errorMessage,
                    summaryTitle = "Create branch failed",
                    minHeight = 38.dp,
                    testTag = "create_branch_report_bug_button"
                )
            }

            PrimaryPillButton(
                text = if (isCreating) "Creating branch…" else "Create & switch branch",
                onClick = onSubmitCreateBranch,
                enabled = !isCreating && branchName.trim().isNotEmpty(),
                minHeight = 46.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "create_branch_submit_button"
            )
        }
    }
}

/**
 * Carbon + Red Dot modal sheet to open a live GitHub Pull Request from the active branch.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreatePullRequestSheet(
    headBranch: String,
    baseBranch: String,
    availableBranches: List<String>,
    title: String,
    body: String,
    isCreating: Boolean,
    errorMessage: String?,
    onTitleChanged: (String) -> Unit,
    onBodyChanged: (String) -> Unit,
    onBaseBranchChanged: (String) -> Unit,
    onSubmitCreatePr: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val baseCandidates = availableBranches.filter { it != headBranch }.ifEmpty { listOf("main") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("create_pr_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Create pull request",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "$headBranch  ->  $baseBranch",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily
                        ),
                        color = colors.textMuted
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("create_pr_sheet_close")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = colors.textPrimary
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CodeveanSectionLabel(text = "TARGET BASE BRANCH")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    baseCandidates.forEach { candidate ->
                        val selected = candidate == baseBranch
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(colors.chipShape)
                                .background(if (selected) colors.textPrimary else colors.canvas)
                                .border(1.dp, if (selected) colors.textPrimary else colors.hairline, colors.chipShape)
                                .clickable(role = Role.RadioButton) { onBaseBranchChanged(candidate) }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("create_pr_base_$candidate"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = candidate,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                ),
                                color = if (selected) colors.canvas else colors.textSecondary
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CodeveanSectionLabel(text = "PULL REQUEST TITLE")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(colors.inputShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.inputShape)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = title,
                        onValueChange = onTitleChanged,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.redDot),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("create_pr_title_input"),
                        decorationBox = { inner ->
                            if (title.isEmpty()) {
                                Text(
                                    text = "Add live Git branch & PR support",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textDim
                                )
                            }
                            inner()
                        }
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CodeveanSectionLabel(text = "DESCRIPTION (OPTIONAL)")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 84.dp, max = 140.dp)
                        .clip(colors.inputShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.inputShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.TopStart
                ) {
                    BasicTextField(
                        value = body,
                        onValueChange = onBodyChanged,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = colors.textPrimary
                        ),
                        cursorBrush = SolidColor(colors.redDot),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("create_pr_body_input"),
                        decorationBox = { inner ->
                            if (body.isEmpty()) {
                                Text(
                                    text = "Summarize the changes in this pull request…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textDim
                                )
                            }
                            inner()
                        }
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error
                )
                ReportBugButton(
                    area = "GitHub Sync",
                    errorDetails = errorMessage,
                    summaryTitle = "Create pull request failed",
                    minHeight = 38.dp,
                    testTag = "create_pr_report_bug_button"
                )
            }

            PrimaryPillButton(
                text = if (isCreating) "Opening pull request…" else "Open pull request",
                onClick = onSubmitCreatePr,
                enabled = !isCreating && title.trim().isNotEmpty() && baseBranch.isNotBlank() && baseBranch != headBranch,
                minHeight = 46.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "create_pr_submit_button"
            )
        }
    }
}

/**
 * Confirmation dialog shown before checking out a remote branch when the workspace has
 * uncommitted local edits. Captures a workspace checkpoint automatically before switching.
 */
@Composable
fun ConfirmBranchSwitchDialog(
    targetBranch: String,
    modifiedCount: Int,
    onConfirmSwitch: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = {
            Text(
                text = "Switch to '$targetBranch'?",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary
            )
        },
        text = {
            Text(
                text = "You have $modifiedCount uncommitted change${if (modifiedCount == 1) "" else "s"} in this workspace. Codevean will save a recovery checkpoint first, then check out '$targetBranch' from GitHub.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirmSwitch,
                modifier = Modifier.testTag("confirm_branch_switch_button")
            ) {
                Text(
                    text = "Checkpoint & switch",
                    color = colors.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_branch_switch_button")
            ) {
                Text(
                    text = "Cancel",
                    color = colors.textMuted
                )
            }
        }
    )
}
