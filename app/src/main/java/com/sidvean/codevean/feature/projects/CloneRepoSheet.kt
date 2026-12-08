package com.sidvean.codevean.feature.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanFieldCard
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SheetTwoTabSwitcher

/**
 * Screen 18 — Clone from GitHub modal bottom sheet.
 * Strictly validates the GitHub URL / slug and displays an honest inline message that
 * live GitHub OAuth & cloning wires in M4 (never fakes cloning).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloneRepoSheet(
    state: ProjectsSheetState.CloneGitHubRepo,
    accountState: AccountConnectionsState,
    onDismiss: () -> Unit,
    onSwitchToCreateLocal: () -> Unit,
    onRepositoryInputChanged: (String) -> Unit,
    onBranchSelected: (String) -> Unit,
    onSubmitClone: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var branchMenuExpanded by remember { mutableStateOf(false) }
    var repoFilterQuery by rememberSaveable { mutableStateOf("") }
    val filteredRepos = remember(accountState.authorizedRepos, repoFilterQuery) {
        filterAuthorizedRepos(accountState.authorizedRepos, repoFilterQuery)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("clone_repo_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.clone_sheet_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("clone_sheet_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stringResource(R.string.clone_sheet_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted
            )

            Spacer(modifier = Modifier.height(14.dp))

            SheetTwoTabSwitcher(
                firstLabel = stringResource(R.string.sheet_tab_new_local),
                secondLabel = stringResource(R.string.sheet_tab_clone_github),
                selectedIndex = 1,
                onSelect = { index ->
                    if (index == 0) onSwitchToCreateLocal()
                }
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Honest GitHub connection status row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = CodeveanIcons.GitBranch,
                    contentDescription = null,
                    tint = if (accountState.isGitHubConnected) colors.success else colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = accountState.gitHubHandle,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (accountState.isGitHubConnected) {
                            "${accountState.authorizedRepos.size} repositories available"
                        } else {
                            stringResource(R.string.clone_public_or_pat_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
            }

            if (accountState.authorizedRepos.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                CodeveanFieldCard(
                    label = "Filter repositories",
                    value = repoFilterQuery,
                    onValueChange = { repoFilterQuery = it },
                    placeholder = "Search ${accountState.authorizedRepos.size} repositories…",
                    monospaceValue = true,
                    trailingIcon = Icons.Rounded.Search,
                    trailingContentDescription = null,
                    testTag = "clone_repo_search_input"
                )
                Spacer(modifier = Modifier.height(10.dp))
                if (filteredRepos.isEmpty()) {
                    Text(
                        text = "No repositories matching \"$repoFilterQuery\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                            .testTag("clone_authorized_repos_list")
                    ) {
                        items(filteredRepos, key = { it.slug }) { repo ->
                            val selected = state.repositoryInput.equals(repo.slug, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (selected) colors.surfaceElevated else Color.Transparent)
                                    .clickable { onRepositoryInputChanged(repo.slug) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("clone_quick_repo_${repo.defaultDirectoryName}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = repo.displaySlug,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = if (selected) colors.textPrimary else colors.textSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = repo.defaultBranch,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = colors.textDim
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Repository URL / slug input
            CodeveanFieldCard(
                label = stringResource(R.string.clone_label_repository),
                value = state.repositoryInput,
                onValueChange = onRepositoryInputChanged,
                placeholder = stringResource(R.string.clone_placeholder_url),
                monospaceValue = true,
                trailingIcon = CodeveanIcons.GitBranch,
                trailingContentDescription = null,
                testTag = "clone_repository_input"
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Branch selector
            Box(modifier = Modifier.fillMaxWidth()) {
                CodeveanFieldCard(
                    label = stringResource(R.string.clone_label_branch),
                    value = state.selectedBranch,
                    onValueChange = {},
                    readOnly = true,
                    onClick = { branchMenuExpanded = true },
                    trailingIcon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    trailingContentDescription = null,
                    testTag = "clone_branch_selector"
                )
                DropdownMenu(
                    expanded = branchMenuExpanded,
                    onDismissRequest = { branchMenuExpanded = false },
                    modifier = Modifier.background(colors.surfaceElevated)
                ) {
                    state.availableBranches.forEach { branch ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = branch,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = if (branch == state.selectedBranch) {
                                        colors.textPrimary
                                    } else {
                                        colors.textMuted
                                    }
                                )
                            },
                            onClick = {
                                branchMenuExpanded = false
                                onBranchSelected(branch)
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Confined app-scoped destination preview
            CodeveanFieldCard(
                label = stringResource(R.string.clone_label_workspace_path),
                value = state.workspacePath,
                onValueChange = {},
                readOnly = true,
                monospaceValue = true,
                trailingIcon = Icons.Outlined.Folder,
                trailingContentDescription = null,
                testTag = "clone_workspace_path_input"
            )

            if (state.validationError != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = state.validationError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                    modifier = Modifier.testTag("clone_validation_error")
                )
            }

            if (state.infoMessage != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.surfaceElevated, RoundedCornerShape(10.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("clone_m4_info_banner")
                ) {
                    Text(
                        text = state.infoMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            PrimaryPillButton(
                text = if (state.isCloning) {
                    stringResource(R.string.clone_cta_cloning)
                } else {
                    stringResource(R.string.clone_cta)
                },
                onClick = onSubmitClone,
                leadingIcon = Icons.Rounded.Download,
                enabled = state.repositoryInput.isNotBlank() && !state.isCloning,
                modifier = Modifier.fillMaxWidth(),
                testTag = "clone_repo_submit_button"
            )
        }
    }
}
