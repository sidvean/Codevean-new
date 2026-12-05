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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.designsystem.CodeveanSectionLabel
import com.example.core.designsystem.HairlineDivider
import com.example.core.designsystem.LocalCodeveanColors
import com.example.core.designsystem.PrimaryPillButton
import com.example.core.designsystem.RedDotIndicator
import com.example.core.designsystem.RobotoMonoFontFamily
import com.example.core.designsystem.SecondaryPillButton
import com.example.feature.projects.CodeveanSheetDragHandle

enum class RemotePullChangeKind(val badge: String) {
    ADDED("A"),
    MODIFIED("M"),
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
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RedDotIndicator(size = 7.dp)
                    Text(
                        text = "Create GitHub repository",
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary
                    )
                }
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
                text = "Create a remote repository on your GitHub account, link this workspace, and push your local files.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CodeveanSectionLabel(text = "REPOSITORY NAME")
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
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
                        .height(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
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
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                    .clickable(role = Role.Switch) { onPrivateChanged(!isPrivate) }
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
                    onCheckedChange = onPrivateChanged,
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
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val changedItems = items.filter { it.kind != RemotePullChangeKind.UNCHANGED }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RedDotIndicator(size = 7.dp)
                    Column {
                        Text(
                            text = "Pull & preview remote changes",
                            style = MaterialTheme.typography.headlineSmall,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "$repoSlug · $branch",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = RobotoMonoFontFamily
                            ),
                            color = colors.textMuted
                        )
                    }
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
                                text = "Comparing remote branch with local workspace…",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                    }
                }
                !errorMessage.isNullOrBlank() -> {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error
                    )
                }
                changedItems.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Local workspace is up to date with $repoSlug ($branch).",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.success
                        )
                    }
                }
                else -> {
                    Text(
                        text = "${changedItems.size} file${if (changedItems.size == 1) "" else "s"} differ on GitHub. Applying will snapshot a checkpoint first so you can roll back anytime.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp)),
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
                                    color = if (item.kind == RemotePullChangeKind.ADDED) colors.success else colors.codeBlue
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
                            text = if (isApplying) "Pulling…" else "Apply ${changedItems.size} file${if (changedItems.size == 1) "" else "s"}",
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
