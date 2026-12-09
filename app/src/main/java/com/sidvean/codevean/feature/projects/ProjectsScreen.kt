package com.sidvean.codevean.feature.projects

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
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

/**
 * Screen 01 — Projects Hub (stateless UDF composable).
 * Preserves Carbon + Red Dot proportions and all 4 UI states (Loading, Empty, Content, Error),
 * backed by Room + WorkspaceFileManager with ZIP export and delete confirmation.
 */
@Composable
fun ProjectsScreen(
    uiState: ProjectsUiState,
    onRetryLoad: () -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onWorkspaceClick: (WorkspaceProject) -> Unit,
    onExportWorkspaceZip: (WorkspaceProject) -> Unit,
    onRequestDeleteWorkspace: (WorkspaceProject) -> Unit,
    onCancelDeleteWorkspace: () -> Unit,
    onConfirmDeleteWorkspace: () -> Unit,
    onOpenAccountSheet: () -> Unit,
    onOpenCreateSheet: () -> Unit,
    onOpenCloneSheet: () -> Unit,
    onDismissSheet: () -> Unit,
    onContinueWithGitHub: () -> Unit,
    onContinueWithGoogle: () -> Unit,
    onLinkGitHubAccount: () -> Unit,
    onOpenGitHubPatFallback: () -> Unit,
    onSignOut: () -> Unit,
    onToggleFirebaseSync: (Boolean) -> Unit,
    onOpenAppSettings: () -> Unit,
    onTemplateSelected: (LanguageTemplate) -> Unit,
    onCreateNameChanged: (String) -> Unit,
    onSubmitCreateProject: () -> Unit,
    onCloneRepoInputChanged: (String) -> Unit,
    onCloneBranchSelected: (String) -> Unit,
    onSubmitCloneRepo: () -> Unit,
    onImportWorkspaceZipClick: () -> Unit = {},
    onRenameWorkspace: (WorkspaceProject, String) -> Unit = { _, _ -> },
    onDuplicateWorkspace: (WorkspaceProject) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    var renameCandidate by remember { mutableStateOf<WorkspaceProject?>(null) }
    var renameInput by remember { mutableStateOf("") }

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
            // Top bar (h >= 44dp)
            ProjectsTopBar(
                isSearchActive = uiState.isSearchActive,
                searchQuery = uiState.searchQuery,
                onToggleSearch = onToggleSearch,
                onSearchQueryChanged = onSearchQueryChanged,
                onAccountClick = onOpenAccountSheet
            )

            // Quick project actions bar (kept at top so workspace list flows full-bleed behind the floating island)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PrimaryPillButton(
                    text = stringResource(R.string.projects_action_new),
                    onClick = onOpenCreateSheet,
                    leadingIcon = Icons.Rounded.Add,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "projects_new_button"
                )
                SecondaryPillButton(
                    text = stringResource(R.string.projects_action_clone),
                    onClick = onOpenCloneSheet,
                    leadingIcon = CodeveanIcons.GitBranch,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "projects_clone_button"
                )
                SecondaryPillButton(
                    text = "Import .zip",
                    onClick = onImportWorkspaceZipClick,
                    leadingIcon = Icons.Outlined.Archive,
                    minHeight = 44.dp,
                    testTag = "projects_import_zip_button"
                )
            }
            HairlineDivider()

            val dockBottomPadding = LocalFloatingDockBottomPadding.current

            // Main scrollable body across Loading / Empty / Content / Error
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (val loadState = uiState.loadState) {
                    ProjectsLoadState.Loading -> {
                        ProjectsLoadingView()
                    }

                    is ProjectsLoadState.Error -> {
                        ProjectsErrorView(
                            message = loadState.message,
                            onRetry = onRetryLoad
                        )
                    }

                    ProjectsLoadState.Empty -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp)
                                .padding(bottom = dockBottomPadding)
                        ) {
                            ProjectsOverviewBlock(workspaceCount = 0)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                ProjectsEmptyView(
                                    title = stringResource(R.string.projects_empty_title),
                                    subtitle = stringResource(R.string.projects_empty_subtitle)
                                )
                            }
                        }
                    }

                    is ProjectsLoadState.Content -> {
                        val workspaces = uiState.filteredWorkspaces
                        val recentProject = loadState.recentProject
                        val showRecent = uiState.searchQuery.isBlank() && recentProject != null

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("projects_workspace_list"),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                bottom = dockBottomPadding + 16.dp
                            )
                        ) {
                            item(key = "overview") {
                                ProjectsOverviewBlock(workspaceCount = workspaces.size)
                            }

                            if (showRecent) {
                                item(key = "recent_header") {
                                    CodeveanIndexHeader(
                                        index = "01",
                                        title = stringResource(R.string.projects_section_recent),
                                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                                    )
                                }
                                item(key = "recent_row") {
                                    RecentWorkspaceRow(
                                        project = recentProject,
                                        onClick = { onWorkspaceClick(recentProject) }
                                    )
                                    HairlineDivider()
                                }
                            }

                            item(key = "all_workspaces_header") {
                                CodeveanIndexHeader(
                                    index = if (showRecent) "02" else "01",
                                    title = stringResource(R.string.projects_section_all_workspaces),
                                    trailing = {
                                        Text(
                                            text = "${workspaces.size}",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = RobotoMonoFontFamily,
                                                fontSize = 11.sp
                                            ),
                                            color = colors.inkMuted
                                        )
                                    },
                                    modifier = Modifier.padding(
                                        top = if (showRecent) 20.dp else 8.dp,
                                        bottom = 4.dp
                                    )
                                )
                            }

                            if (workspaces.isEmpty()) {
                                item(key = "search_empty") {
                                    ProjectsEmptyView(
                                        title = stringResource(R.string.projects_search_empty_title),
                                        subtitle = stringResource(R.string.projects_search_empty_subtitle),
                                        modifier = Modifier.padding(top = 32.dp)
                                    )
                                }
                            } else {
                                itemsIndexed(
                                    items = workspaces,
                                    key = { _, item -> item.id }
                                ) { _, project ->
                                    WorkspaceListRow(
                                        project = project,
                                        onClick = { onWorkspaceClick(project) },
                                        onRename = {
                                            renameCandidate = project
                                            renameInput = project.name
                                        },
                                        onDuplicate = { onDuplicateWorkspace(project) },
                                        onExportZip = { onExportWorkspaceZip(project) },
                                        onDelete = { onRequestDeleteWorkspace(project) }
                                    )
                                    HairlineDivider()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val currentRenameCandidate = renameCandidate
    if (currentRenameCandidate != null) {
        AlertDialog(
            onDismissRequest = { renameCandidate = null },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textMuted,
            shape = RoundedCornerShape(14.dp),
            title = {
                Text(
                    text = "Rename project",
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Enter a new display name for ${currentRenameCandidate.name}:",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.canvas)
                            .border(1.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        BasicTextField(
                            value = renameInput,
                            onValueChange = { renameInput = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                            cursorBrush = SolidColor(colors.redDot),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("rename_workspace_input")
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameCandidate = null },
                    modifier = Modifier.testTag("rename_workspace_cancel_button")
                ) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = renameInput.trim()
                        if (trimmed.isNotEmpty()) {
                            onRenameWorkspace(currentRenameCandidate, trimmed)
                            renameCandidate = null
                        }
                    },
                    modifier = Modifier.testTag("rename_workspace_confirm_button")
                ) {
                    Text(
                        text = "Save",
                        color = colors.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }

    // Delete workspace confirmation dialog
    val deleteCandidate = uiState.pendingDeleteProject
    if (deleteCandidate != null) {
        AlertDialog(
            onDismissRequest = onCancelDeleteWorkspace,
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textMuted,
            shape = RoundedCornerShape(14.dp),
            title = {
                Text(
                    text = stringResource(R.string.workspace_delete_dialog_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.workspace_delete_dialog_body, deleteCandidate.name),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            dismissButton = {
                TextButton(
                    onClick = onCancelDeleteWorkspace,
                    modifier = Modifier.testTag("delete_workspace_cancel_button")
                ) {
                    Text(
                        text = stringResource(R.string.workspace_delete_cancel),
                        color = colors.textSecondary
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirmDeleteWorkspace,
                    modifier = Modifier.testTag("delete_workspace_confirm_button")
                ) {
                    Text(
                        text = stringResource(R.string.workspace_delete_confirm),
                        color = colors.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }

    // Active ModalBottomSheet (Screens 16–18 — full-width, no bottom nav inside sheets)
    when (val sheet = uiState.activeSheet) {
        ProjectsSheetState.None -> Unit

        ProjectsSheetState.AccountConnections -> {
            AccountConnectionsSheet(
                accountState = uiState.account,
                onDismiss = onDismissSheet,
                onContinueWithGitHub = onContinueWithGitHub,
                onContinueWithGoogle = onContinueWithGoogle,
                onLinkGitHubAccount = onLinkGitHubAccount,
                onOpenGitHubPatFallback = {
                    onDismissSheet()
                    onOpenGitHubPatFallback()
                },
                onSignOut = onSignOut,
                onToggleFirebaseSync = onToggleFirebaseSync,
                onOpenAppSettings = {
                    onDismissSheet()
                    onOpenAppSettings()
                }
            )
        }

        is ProjectsSheetState.CreateLocalProject -> {
            CreateProjectSheet(
                state = sheet,
                onDismiss = onDismissSheet,
                onSwitchToCloneGitHub = onOpenCloneSheet,
                onTemplateSelected = onTemplateSelected,
                onProjectNameChanged = onCreateNameChanged,
                onSubmitCreate = onSubmitCreateProject
            )
        }

        is ProjectsSheetState.CloneGitHubRepo -> {
            CloneRepoSheet(
                state = sheet,
                accountState = uiState.account,
                onDismiss = onDismissSheet,
                onSwitchToCreateLocal = onOpenCreateSheet,
                onRepositoryInputChanged = onCloneRepoInputChanged,
                onBranchSelected = onCloneBranchSelected,
                onSubmitClone = onSubmitCloneRepo
            )
        }
    }
}

@Composable
private fun ProjectsTopBar(
    isSearchActive: Boolean,
    searchQuery: String,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onAccountClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isSearchActive) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChanged,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.textPrimary),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("projects_search_input"),
                    decorationBox = { inner ->
                        Box {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.projects_search_placeholder),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            inner()
                        }
                    }
                )
                IconButton(
                    onClick = { onToggleSearch(false) },
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("projects_search_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.projects_clear_search_cd),
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
        } else {
            Text(
                text = stringResource(R.string.projects_brand),
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f)
            )

            IconButton(
                onClick = { onToggleSearch(true) },
                modifier = Modifier.testTag("projects_search_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.projects_search_cd),
                    tint = colors.textPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClick = onAccountClick
                )
                .testTag("projects_account_button"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairlineStrong, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Person,
                    contentDescription = stringResource(R.string.projects_account_cd),
                    tint = colors.textPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun ProjectsOverviewBlock(
    workspaceCount: Int = 0
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.Center
    ) {
        CodeveanIndexHeader(
            index = "00",
            title = stringResource(R.string.projects_title),
            isDisplay = true,
            trailing = {
                CodeveanStatusBadge(
                    label = if (workspaceCount == 1) "1 LOCAL" else "$workspaceCount LOCAL",
                    state = if (workspaceCount > 0) CodeveanStatusGlyph.ACTIVE else CodeveanStatusGlyph.IDLE,
                    accentColor = if (workspaceCount > 0) colors.ink else colors.inkMuted
                )
            }
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.projects_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textMuted
        )
    }
}

@Composable
private fun RecentWorkspaceRow(
    project: WorkspaceProject,
    onClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 62.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp)
            .testTag("recent_project_row_${project.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = CodeveanIcons.CodeSlash,
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = project.name,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = project.recentSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (project.isOfflineReady) {
            CodeveanStatusBadge(
                label = stringResource(R.string.projects_badge_offline),
                state = CodeveanStatusGlyph.ACTIVE,
                accentColor = colors.ink
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.size(18.dp)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WorkspaceListRow(
    project: WorkspaceProject,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onExportZip: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 62.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = { menuExpanded = true }
            )
            .padding(vertical = 11.dp)
            .testTag("workspace_row_${project.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (project.source == ProjectSource.GITHUB) {
                CodeveanIcons.GitBranch
            } else {
                Icons.Outlined.Folder
            },
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = project.name,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = project.workspaceSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        val gitBadge = project.gitBadge
        if (gitBadge != null) {
            Spacer(modifier = Modifier.width(8.dp))
            CodeveanStatusBadge(
                label = gitBadge.symbol,
                state = CodeveanStatusGlyph.ATTENTION,
                accentColor = colors.gitModified
            )
        }
        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier
                    .size(48.dp)
                    .testTag("workspace_more_button_${project.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.workspace_more_actions_cd),
                    tint = colors.textMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                modifier = Modifier.background(colors.surfaceElevated)
            ) {
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = {
                        Text(
                            text = "Rename workspace",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    },
                    modifier = Modifier.testTag("workspace_rename_${project.id}")
                )
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = {
                        Text(
                            text = "Duplicate workspace",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onDuplicate()
                    },
                    modifier = Modifier.testTag("workspace_duplicate_${project.id}")
                )
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Archive,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = {
                        Text(
                            text = stringResource(R.string.workspace_action_export_zip),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onExportZip()
                    },
                    modifier = Modifier.testTag("workspace_export_zip_${project.id}")
                )
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = {
                        Text(
                            text = stringResource(R.string.workspace_action_delete),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.error
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                    modifier = Modifier.testTag("workspace_delete_${project.id}")
                )
            }
        }
    }
}

@Composable
private fun ProjectsLoadingView() {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(
            color = colors.textPrimary,
            trackColor = colors.surfaceElevated,
            strokeWidth = 2.dp,
            modifier = Modifier.size(24.dp)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.projects_loading_label),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted
        )
    }
}

@Composable
private fun ProjectsEmptyView(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surface)
                .border(1.dp, colors.hairlineStrong, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted
        )
    }
}

@Composable
private fun ProjectsErrorView(
    message: String,
    onRetry: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
                .border(1.dp, colors.hairlineStrong, RoundedCornerShape(10.dp))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CodeveanStatusBadge(
                label = "ERROR",
                state = CodeveanStatusGlyph.ATTENTION
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.projects_error_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )
            Spacer(modifier = Modifier.height(16.dp))
            PrimaryPillButton(
                text = stringResource(R.string.projects_error_retry),
                onClick = onRetry,
                testTag = "projects_retry_button"
            )
        }
    }
}
