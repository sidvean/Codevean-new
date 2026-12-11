package com.sidvean.codevean.feature.weave

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.core.data.workspace.WorkspaceSearchMatch
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily

data class WorkspaceSearchUiState(
    val visible: Boolean = false,
    val query: String = "",
    val replaceText: String = "",
    val showReplace: Boolean = false,
    val caseSensitive: Boolean = false,
    val isRegex: Boolean = false,
    val isSearching: Boolean = false,
    val matches: List<WorkspaceSearchMatch> = emptyList(),
    val scannedFiles: Int = 0,
    val truncated: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Full-screen Carbon + Red Dot Search & Replace in Project overlay for Weave IDE.
 * Groups matches by file with line/column numbers, regex & case toggles, tap-to-jump,
 * and one-tap Replace All across the workspace.
 */
@Composable
fun WorkspaceSearchOverlay(
    projectName: String,
    state: WorkspaceSearchUiState,
    onQueryChanged: (String) -> Unit,
    onReplaceTextChanged: (String) -> Unit,
    onToggleCaseSensitive: () -> Unit,
    onToggleUseRegex: () -> Unit,
    onToggleShowReplace: () -> Unit,
    onReplaceAllInWorkspace: () -> Unit,
    onMatchSelected: (filePath: String, line: Int, col: Int) -> Unit,
    onDismiss: () -> Unit,
    isBackEnabled: Boolean = true
) {
    BackHandler(enabled = isBackEnabled, onBack = onDismiss)
    val colors = LocalCodeveanColors.current
    val groupedMatches = remember(state.matches) {
        state.matches.groupBy { it.relativePath }
    }
    var showReplaceAllConfirm by remember { mutableStateOf(false) }

    if (showReplaceAllConfirm && state.matches.isNotEmpty()) {
        val matchCount = state.matches.size
        val fileCount = groupedMatches.size
        AlertDialog(
            onDismissRequest = { showReplaceAllConfirm = false },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    text = "Replace all matches?",
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = "Replace $matchCount match${if (matchCount == 1) "" else "es"} across $fileCount file${if (fileCount == 1) "" else "s"}? This updates files on disk and open tabs.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showReplaceAllConfirm = false
                        onReplaceAllInWorkspace()
                    },
                    modifier = Modifier.testTag("workspace_search_replace_all_confirm")
                ) {
                    Text(
                        text = "Replace All",
                        color = colors.redDot
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showReplaceAllConfirm = false },
                    modifier = Modifier.testTag("workspace_search_replace_all_cancel")
                ) {
                    Text(
                        text = "Cancel",
                        color = colors.textMuted
                    )
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas.copy(alpha = 0.98f))
            .imePadding()
            .testTag("weave_workspace_search_overlay"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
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
                            text = "Search in project",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "$projectName · ${state.matches.size} matches across ${groupedMatches.size} files",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = RobotoMonoFontFamily
                            ),
                            color = colors.textMuted
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onToggleShowReplace,
                        modifier = Modifier.testTag("workspace_search_toggle_replace")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FindReplace,
                            contentDescription = "Toggle project replace",
                            tint = if (state.showReplace) colors.textPrimary else colors.textMuted
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("workspace_search_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close project search",
                            tint = colors.textPrimary
                        )
                    }
                }
            }

            HairlineDivider()

            // Search & Replace Inputs
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        BasicTextField(
                            value = state.query,
                            onValueChange = onQueryChanged,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = RobotoMonoFontFamily,
                                color = colors.textPrimary
                            ),
                            cursorBrush = SolidColor(colors.redDot),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("workspace_search_query_input"),
                            decorationBox = { inner ->
                                if (state.query.isEmpty()) {
                                    Text(
                                        text = "Search text or regex across all files…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textDim
                                    )
                                }
                                inner()
                            }
                        )
                    }

                    SearchOptionToggleChip(
                        label = "Aa",
                        selected = state.caseSensitive,
                        onClick = onToggleCaseSensitive,
                        testTag = "workspace_search_case_toggle"
                    )
                    SearchOptionToggleChip(
                        label = ".*",
                        selected = state.isRegex,
                        onClick = onToggleUseRegex,
                        testTag = "workspace_search_regex_toggle"
                    )
                }

                if (state.showReplace) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            BasicTextField(
                                value = state.replaceText,
                                onValueChange = onReplaceTextChanged,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    color = colors.textPrimary
                                ),
                                cursorBrush = SolidColor(colors.redDot),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("workspace_search_replace_input"),
                                decorationBox = { inner ->
                                    if (state.replaceText.isEmpty()) {
                                        Text(
                                            text = "Replace across matching files…",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textDim
                                        )
                                    }
                                    inner()
                                }
                            )
                        }

                        PrimaryPillButton(
                            text = "Replace All",
                            onClick = { showReplaceAllConfirm = true },
                            enabled = state.query.isNotEmpty() && state.matches.isNotEmpty(),
                            minHeight = 40.dp,
                            testTag = "workspace_search_replace_all_button"
                        )
                    }
                }

                val activeError = state.errorMessage
                if (!activeError.isNullOrBlank()) {
                    Text(
                        text = activeError,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error
                    )
                } else if (state.truncated) {
                    Text(
                        text = "Showing first ${state.matches.size} matches (refine query for narrower results).",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted
                    )
                }
            }

            HairlineDivider()

            // Results list
            when {
                state.isSearching -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = colors.textPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                state.query.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Type a symbol, string, or regex pattern to search every file in $projectName.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted
                        )
                    }
                }
                state.matches.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No matches found for \"${state.query}\" across ${state.scannedFiles} files.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(groupedMatches.entries.toList(), key = { it.key }) { (filePath, fileMatches) ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.surface)
                                    .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Description,
                                            contentDescription = null,
                                            tint = colors.textMuted,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = filePath,
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontFamily = RobotoMonoFontFamily
                                            ),
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = "${fileMatches.size}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = RobotoMonoFontFamily
                                        ),
                                        color = colors.textMuted,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(colors.canvas)
                                            .border(1.dp, colors.hairline, CircleShape)
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }

                                HairlineDivider()

                                fileMatches.forEachIndexed { idx, match ->
                                    if (idx > 0) HairlineDivider()
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(role = Role.Button) {
                                                onMatchSelected(match.relativePath, match.lineNumber, match.columnNumber)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 9.dp)
                                            .testTag("workspace_search_match_${match.relativePath}_${match.lineNumber}"),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${match.lineNumber}:${match.columnNumber}",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = RobotoMonoFontFamily,
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            color = colors.codeBlue,
                                            modifier = Modifier.width(56.dp)
                                        )
                                        Text(
                                            text = match.lineText,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = RobotoMonoFontFamily,
                                                fontSize = 12.sp
                                            ),
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchOptionToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 38.dp, minHeight = 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.surfaceElevated else colors.canvas)
            .border(
                width = 1.dp,
                color = if (selected) colors.textPrimary else colors.hairline,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 10.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = RobotoMonoFontFamily,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (selected) colors.textPrimary else colors.textMuted
        )
    }
}
