package com.sidvean.codevean.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanFieldCard
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle

/**
 * Screen 12 — Issues & milestones.
 * Backed by Room [IssueDao] with All / Open / Closed filter chips, a 117dp milestone progress card,
 * checkable rows with clickable `file:line` monospace links that jump straight into Weave,
 * and a modal sheet to add new workspace issues.
 */
@Composable
fun IssuesMilestonesScreen(
    uiState: ToolsUiState,
    onNavigateBack: () -> Unit,
    onSelectFilter: (IssueFilter) -> Unit,
    onToggleIssueDone: (ProjectIssueItem) -> Unit,
    onDeleteIssue: (String) -> Unit,
    onJumpToFileLine: (String, Int?) -> Unit,
    onOpenAddIssueSheet: () -> Unit,
    onDismissAddIssueSheet: () -> Unit,
    onNewIssueTitleChanged: (String) -> Unit,
    onNewIssueFilePathChanged: (String) -> Unit,
    onNewIssueLineNumberChanged: (String) -> Unit,
    onNewIssueMilestoneChanged: (String) -> Unit,
    onSubmitNewIssue: () -> Unit,
    onRefreshIssues: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val workspaceName = uiState.activeProject?.name ?: "Workspace"
    val activeMilestone = uiState.issues.firstOrNull { it.milestone.isNotBlank() }?.milestone
        ?: ToolsUiState.DEFAULT_MILESTONE_TITLE
    val milestoneIssues = uiState.issues.filter {
        it.milestone.ifBlank { ToolsUiState.DEFAULT_MILESTONE_TITLE } == activeMilestone
    }
    val milestoneDoneCount = milestoneIssues.count { it.isDone }
    val milestoneTotalCount = milestoneIssues.size
    val milestoneFraction = if (milestoneTotalCount == 0) {
        0f
    } else {
        milestoneDoneCount.toFloat() / milestoneTotalCount.toFloat()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            // Header (81dp proportion): back + eyebrow + title + top-right '+'
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("issues_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.core_back_cd),
                        tint = colors.textPrimary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (uiState.isShowingGitHubIssues) {
                            "GITHUB ISSUES / ${uiState.github.repoSlug.uppercase()}"
                        } else {
                            stringResource(R.string.tools_issues_eyebrow, workspaceName.uppercase())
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
                        text = stringResource(R.string.tools_row_issues_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (uiState.github.isLinkedToGitHub && uiState.github.hasGitHubToken) {
                    IconButton(
                        onClick = onRefreshIssues,
                        enabled = !uiState.isSyncingIssues,
                        modifier = Modifier.testTag("issues_refresh_button")
                    ) {
                        if (uiState.isSyncingIssues) {
                            CircularProgressIndicator(
                                color = colors.textPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = stringResource(R.string.tools_issues_sync_cd),
                                tint = colors.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onOpenAddIssueSheet,
                    modifier = Modifier.testTag("issues_header_add_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.tools_issues_add_cta),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("issues_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = LocalFloatingDockBottomPadding.current + 16.dp
                )
            ) {
                // Filter pills: Open (N) | Closed (N) | All
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IssueFilterPill(
                            label = "Open ${uiState.openIssuesCount}",
                            selected = uiState.issueFilter == IssueFilter.OPEN,
                            onClick = { onSelectFilter(IssueFilter.OPEN) },
                            testTag = "issues_filter_open"
                        )
                        IssueFilterPill(
                            label = "Closed ${uiState.doneIssuesCount}",
                            selected = uiState.issueFilter == IssueFilter.CLOSED,
                            onClick = { onSelectFilter(IssueFilter.CLOSED) },
                            testTag = "issues_filter_closed"
                        )
                        IssueFilterPill(
                            label = "All ${uiState.issues.size}",
                            selected = uiState.issueFilter == IssueFilter.ALL,
                            onClick = { onSelectFilter(IssueFilter.ALL) },
                            testTag = "issues_filter_all"
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                // 117dp Milestone progress card
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 117.dp)
                            .clip(colors.innerCardShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, colors.innerCardShape)
                            .padding(16.dp)
                            .testTag("issues_milestone_card"),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            CodeveanSectionLabel(text = stringResource(R.string.tools_issues_milestone_eyebrow))
                            Text(
                                text = "${(milestoneFraction * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = RobotoMonoFontFamily
                                ),
                                color = colors.textPrimary
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = activeMilestone,
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(
                                R.string.tools_issues_milestone_progress_format,
                                milestoneDoneCount,
                                milestoneTotalCount
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        LinearProgressIndicator(
                            progress = { milestoneFraction },
                            color = colors.textPrimary,
                            trackColor = colors.surfaceElevated,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(colors.chipShape)
                        )
                    }
                    Spacer(modifier = Modifier.height(22.dp))
                }

                // Optional GitHub Issues sync fallback notice
                if (!uiState.issuesSyncError.isNullOrBlank()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.innerCardShape)
                                .background(colors.surface)
                                .border(1.dp, colors.hairline, colors.innerCardShape)
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = uiState.issuesSyncError,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }

                // PROJECT CHECKLIST / GITHUB ISSUES section header
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        CodeveanSectionLabel(
                            text = if (uiState.isShowingGitHubIssues) {
                                stringResource(R.string.tools_issues_github_section_label)
                            } else {
                                stringResource(R.string.tools_issues_checklist_label)
                            }
                        )
                        Text(
                            text = "${uiState.filteredIssues.size} shown",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = RobotoMonoFontFamily
                            ),
                            color = colors.textMuted
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                if (uiState.filteredIssues.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.innerCardShape)
                                .background(colors.surface)
                                .border(1.dp, colors.hairline, colors.innerCardShape)
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = if (uiState.issues.isEmpty()) {
                                    stringResource(R.string.tools_issues_empty_title)
                                } else {
                                    stringResource(R.string.tools_issues_filter_empty_title)
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary
                            )
                        }
                        Spacer(modifier = Modifier.height(20.dp))
                    }
                } else {
                    items(
                        items = uiState.filteredIssues,
                        key = { it.id }
                    ) { issue ->
                        val isBusy = issue.id in uiState.inFlightIssueIds
                        IssueChecklistRow(
                            issue = issue,
                            isBusy = isBusy,
                            onToggleDone = { onToggleIssueDone(issue) },
                            onDelete = { onDeleteIssue(issue.id) },
                            onJumpToFileLine = {
                                val path = issue.filePath
                                if (path != null) {
                                    onJumpToFileLine(path, issue.lineNumber)
                                }
                            }
                        )
                        HairlineDivider()
                    }
                    item {
                        Spacer(modifier = Modifier.height(20.dp))
                    }
                }
            }
        }
    }

    if (uiState.isAddIssueSheetVisible) {
        AddIssueModalSheet(
            title = uiState.newIssueTitle,
            filePath = uiState.newIssueFilePath,
            lineNumber = uiState.newIssueLineNumber,
            milestone = uiState.newIssueMilestone,
            workspaceFiles = uiState.workspaceFiles,
            isSubmitting = uiState.isSubmittingIssue,
            errorMessage = uiState.addIssueError,
            onTitleChanged = onNewIssueTitleChanged,
            onFilePathChanged = onNewIssueFilePathChanged,
            onLineNumberChanged = onNewIssueLineNumberChanged,
            onMilestoneChanged = onNewIssueMilestoneChanged,
            onDismiss = onDismissAddIssueSheet,
            onSubmit = onSubmitNewIssue
        )
    }
}

@Composable
private fun IssueFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(colors.pillShape)
            .background(if (selected) colors.textPrimary else colors.surface)
            .border(
                width = 1.dp,
                color = if (selected) colors.textPrimary else colors.hairline,
                shape = colors.pillShape
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) colors.canvas else colors.textMuted
        )
    }
}

@Composable
private fun IssueChecklistRow(
    issue: ProjectIssueItem,
    isBusy: Boolean = false,
    onToggleDone: () -> Unit,
    onDelete: () -> Unit,
    onJumpToFileLine: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 60.dp)
            .padding(vertical = 10.dp)
            .testTag("issue_row_${issue.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Checkbox touch target
        Box(
            modifier = Modifier
                .size(48.dp)
                .clickable(enabled = !isBusy, role = Role.Checkbox, onClick = onToggleDone)
                .testTag("issue_checkbox_${issue.id}"),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(colors.chipShape)
                    .background(if (issue.isDone) colors.textPrimary else colors.surface)
                    .border(
                        width = 1.dp,
                        color = if (issue.isDone) colors.textPrimary else colors.textSubtle,
                        shape = colors.chipShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (issue.isDone) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = colors.canvas,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val issueNum = issue.remoteNumber
                if (issueNum != null) {
                    Text(
                        text = "#$issueNum",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.textMuted
                    )
                }
                Text(
                    text = issue.title,
                    style = MaterialTheme.typography.titleSmall.copy(
                        textDecoration = if (issue.isDone) TextDecoration.LineThrough else TextDecoration.None
                    ),
                    color = if (issue.isDone) colors.textMuted else colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }

            val fileLoc = issue.fileLocationLabel
            if (fileLoc != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(colors.chipShape)
                        .clickable(role = Role.Button, onClick = onJumpToFileLine)
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                        .testTag("issue_file_link_${issue.id}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = fileLoc,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 11.5.sp,
                            letterSpacing = 0.2.sp
                        ),
                        color = colors.codeBlue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.tools_issues_jump_cd),
                        tint = colors.codeBlue,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        if (!issue.isRemoteGitHubIssue) {
            IconButton(
                onClick = onDelete,
                enabled = !isBusy,
                modifier = Modifier.testTag("issue_delete_${issue.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(R.string.workspace_action_delete),
                    tint = colors.textSubtle,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddIssueModalSheet(
    title: String,
    filePath: String,
    lineNumber: String,
    milestone: String,
    workspaceFiles: List<String>,
    isSubmitting: Boolean,
    errorMessage: String?,
    onTitleChanged: (String) -> Unit,
    onFilePathChanged: (String) -> Unit,
    onLineNumberChanged: (String) -> Unit,
    onMilestoneChanged: (String) -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val latestIsSubmitting by rememberUpdatedState(isSubmitting)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            !latestIsSubmitting || targetValue != SheetValue.Hidden
        }
    )

    ModalBottomSheet(
        onDismissRequest = {
            if (!isSubmitting) onDismiss()
        },
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !isSubmitting
        ),
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("add_issue_modal_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.tools_issues_add_sheet_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary
                )
                IconButton(
                    onClick = onDismiss,
                    enabled = !isSubmitting
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))

            if (!errorMessage.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.innerCardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.error.copy(alpha = 0.45f), colors.innerCardShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("add_issue_error_banner")
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            CodeveanFieldCard(
                label = stringResource(R.string.tools_issues_field_title),
                value = title,
                onValueChange = onTitleChanged,
                placeholder = stringResource(R.string.tools_issues_field_title_placeholder),
                testTag = "add_issue_title_input"
            )
            Spacer(modifier = Modifier.height(10.dp))

            if (workspaceFiles.isNotEmpty()) {
                CodeveanSectionLabel(text = stringResource(R.string.tools_issues_quick_pick_file))
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    workspaceFiles.take(6).forEach { candidate ->
                        val selected = candidate == filePath
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(colors.chipShape)
                                .background(if (selected) colors.textPrimary else colors.canvas)
                                .border(1.dp, colors.hairline, colors.chipShape)
                                .clickable(enabled = !isSubmitting, role = Role.Button) {
                                    onFilePathChanged(candidate)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = candidate.substringAfterLast('/'),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = RobotoMonoFontFamily
                                ),
                                color = if (selected) colors.canvas else colors.textSecondary
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CodeveanFieldCard(
                    label = stringResource(R.string.tools_issues_field_file),
                    value = filePath,
                    onValueChange = onFilePathChanged,
                    placeholder = "MainScreen.kt",
                    monospaceValue = true,
                    modifier = Modifier.weight(1.7f),
                    testTag = "add_issue_file_input"
                )
                CodeveanFieldCard(
                    label = stringResource(R.string.tools_issues_field_line),
                    value = lineNumber,
                    onValueChange = onLineNumberChanged,
                    placeholder = "1",
                    monospaceValue = true,
                    modifier = Modifier.weight(0.8f),
                    testTag = "add_issue_line_input"
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            CodeveanFieldCard(
                label = stringResource(R.string.tools_issues_field_milestone),
                value = milestone,
                onValueChange = onMilestoneChanged,
                placeholder = ToolsUiState.DEFAULT_MILESTONE_TITLE,
                testTag = "add_issue_milestone_input"
            )

            Spacer(modifier = Modifier.height(18.dp))
            PrimaryPillButton(
                text = if (isSubmitting) "Saving…" else stringResource(R.string.tools_issues_save_cta),
                onClick = onSubmit,
                enabled = title.isNotBlank() && !isSubmitting,
                modifier = Modifier.fillMaxWidth(),
                testTag = "add_issue_submit_button"
            )
        }
    }
}
