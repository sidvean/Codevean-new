package com.sidvean.codevean.feature.projects

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Notifications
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.openInSystemFiles
import java.io.File
import com.sidvean.codevean.core.data.social.SocialAnnouncement
import com.sidvean.codevean.core.data.social.StoryAuthorRing
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.CodeveanIndexHeader
import com.sidvean.codevean.core.designsystem.CodeveanStatusBadge
import com.sidvean.codevean.core.designsystem.CodeveanStatusGlyph
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.inputShape
import com.sidvean.codevean.core.ui.ReportBugButton
import com.sidvean.codevean.feature.social.ProjectsStoryRingRow

/**
 * Projects Home Hub (stateless UDF composable).
 * Full-screen Carbon + Red Dot hub with Hero "Continue Coding" card, substantial workspace cards
 * (2-column grid on tablets >= 600dp), Quick-Start action & template cards, and Profile/Settings entry.
 */
@Composable
fun ProjectsScreen(
    uiState: ProjectsUiState,
    onRetryLoad: () -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onSearchScopeChanged: (ProjectsSearchScope) -> Unit = {},
    onHomeGitHubLanguageFilterChanged: (String?) -> Unit = {},
    onHomeGitHubSortChanged: (GitHubSearchSort) -> Unit = {},
    onRetryHomeGitHubSearch: () -> Unit = {},
    onSelectHomeAuthorizedRepo: (AuthorizedGitHubRepo) -> Unit = {},
    onQuickCloneHomeAuthorizedRepo: (AuthorizedGitHubRepo) -> Unit = {},
    onTogglePinHomeAuthorizedRepo: (AuthorizedGitHubRepo) -> Unit = {},
    onSelectHomeGitHubRepo: (com.sidvean.codevean.core.data.remote.GitHubRepoDto) -> Unit = {},
    onQuickCloneHomeGitHubRepo: (com.sidvean.codevean.core.data.remote.GitHubRepoDto) -> Unit = {},
    onWorkspaceClick: (WorkspaceProject) -> Unit,
    onOpenWorkspaceInCore: (WorkspaceProject) -> Unit = onWorkspaceClick,
    onExportWorkspaceZip: (WorkspaceProject) -> Unit,
    onRequestDeleteWorkspace: (WorkspaceProject) -> Unit,
    onCancelDeleteWorkspace: () -> Unit,
    onConfirmDeleteWorkspace: () -> Unit,
    onOpenAccountSheet: () -> Unit,
    onOpenCreateSheet: () -> Unit,
    onOpenCreateSheetWithTemplate: (LanguageTemplate) -> Unit = { onOpenCreateSheet() },
    onOpenCloneSheet: () -> Unit,
    onDismissSheet: () -> Unit,
    onContinueWithGitHub: () -> Unit,
    onContinueWithGoogle: () -> Unit,
    onLinkGitHubAccount: () -> Unit,
    onOpenGitHubPatFallback: () -> Unit,
    onSignOut: (Boolean) -> Unit,
    onOpenByokKeys: () -> Unit,
    onSaveGitAuthorIdentity: (String, String) -> Unit,
    onOpenAppSettings: () -> Unit,
    onTemplateSelected: (LanguageTemplate) -> Unit,
    onCreateNameChanged: (String) -> Unit,
    onSubmitCreateProject: () -> Unit,
    onCloneRepoInputChanged: (String) -> Unit,
    onCloneBranchSelected: (String) -> Unit,
    onSubmitCloneRepo: () -> Unit,
    onCloneSearchModeChanged: (GitHubSearchMode) -> Unit = {},
    onGlobalSearchQueryChanged: (String) -> Unit = {},
    onGlobalLanguageFilterChanged: (String?) -> Unit = {},
    onGlobalSortChanged: (GitHubSearchSort) -> Unit = {},
    onRetryGlobalSearch: () -> Unit = {},
    onSelectGlobalSearchRepo: (com.sidvean.codevean.core.data.remote.GitHubRepoDto) -> Unit = {},
    onQuickCloneGlobalSearchRepo: (com.sidvean.codevean.core.data.remote.GitHubRepoDto) -> Unit = {},
    onImportWorkspaceZipClick: () -> Unit = {},
    onRenameWorkspace: (WorkspaceProject, String) -> Unit = { _, _ -> },
    onDuplicateWorkspace: (WorkspaceProject) -> Unit = {},
    onShowInFiles: ((WorkspaceProject) -> Unit)? = null,
    storyRings: List<StoryAuthorRing> = emptyList(),
    onCreateStoryClick: () -> Unit = {},
    onOpenStoryRing: (StoryAuthorRing) -> Unit = {},
    onOpenFindOrScan: () -> Unit = {},
    onRequestPublishToProfile: (WorkspaceProject) -> Unit = {},
    onCancelPublishToProfile: () -> Unit = {},
    onConfirmPublishToProfile: (WorkspaceProject, Boolean) -> Unit = { _, _ -> },
    announcement: SocialAnnouncement? = null,
    onDismissAnnouncement: (String) -> Unit = {},
    onOpenAnnouncementUrl: (String) -> Unit = {},
    activityUnreadCount: Int = 0,
    onOpenActivityFeed: () -> Unit = {},
    onStoryStripBoundsChanged: (Rect?) -> Unit = {},
    onProfileButtonBoundsChanged: (Rect) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val context = LocalContext.current
    val showProjectInFiles: (WorkspaceProject) -> Unit = { project ->
        if (onShowInFiles != null) {
            onShowInFiles(project)
        } else {
            openInSystemFiles(
                context = context,
                targetFile = File(project.workspacePath),
                workspacesRoot = WorkspaceFileManager(context).workspacesRoot
            )
        }
    }
    var renameCandidateId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameInput by rememberSaveable { mutableStateOf("") }
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LaunchedEffect(uiState.account.isGitHubConnected, uiState.isSearchActive) {
        if (!uiState.account.isGitHubConnected || uiState.isSearchActive) {
            onStoryStripBoundsChanged(null)
        }
    }

    BackHandler(enabled = uiState.isSearchActive) {
        onToggleSearch(false)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
        contentAlignment = Alignment.TopCenter
    ) {
        val isTwoColumnGrid = maxWidth >= 600.dp
        val maxContentWidth = if (isTwoColumnGrid) 840.dp else 640.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = maxContentWidth)
        ) {
            ProjectsTopBar(
                isSearchActive = uiState.isSearchActive,
                searchQuery = uiState.searchQuery,
                searchScope = uiState.searchScope,
                isSearchingGitHub = uiState.isSearchingHomeGitHub,
                accountState = uiState.account,
                activityUnreadCount = activityUnreadCount,
                onToggleSearch = onToggleSearch,
                onSearchQueryChanged = onSearchQueryChanged,
                onOpenActivityFeed = onOpenActivityFeed,
                onAccountClick = onOpenAccountSheet,
                onProfileButtonBoundsChanged = onProfileButtonBoundsChanged
            )
            if (uiState.isSearchActive) {
                ProjectsSearchScopeStrip(
                    selectedScope = uiState.searchScope,
                    localMatchCount = uiState.filteredWorkspaces.size,
                    onScopeSelected = onSearchScopeChanged
                )
            }
            HairlineDivider()

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (uiState.isSearchActive && uiState.searchScope == ProjectsSearchScope.GITHUB) {
                    ProjectsHomeGitHubSearchContent(
                        uiState = uiState,
                        bottomPadding = navBarBottomPadding,
                        onLanguageFilterChanged = onHomeGitHubLanguageFilterChanged,
                        onSortChanged = onHomeGitHubSortChanged,
                        onRetry = onRetryHomeGitHubSearch,
                        onSelectAuthorizedRepo = onSelectHomeAuthorizedRepo,
                        onQuickCloneAuthorizedRepo = onQuickCloneHomeAuthorizedRepo,
                        onTogglePinAuthorizedRepo = onTogglePinHomeAuthorizedRepo,
                        onSelectPublicRepo = onSelectHomeGitHubRepo,
                        onQuickClonePublicRepo = onQuickCloneHomeGitHubRepo
                    )
                } else when (val loadState = uiState.loadState) {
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
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("projects_empty_hub"),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 14.dp,
                                bottom = navBarBottomPadding + 20.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            if (announcement != null) {
                                item(key = "empty_founder_announcement_${announcement.id}") {
                                    FounderAnnouncementBanner(
                                        announcement = announcement,
                                        onDismiss = { onDismissAnnouncement(announcement.id) },
                                        onOpenActionUrl = onOpenAnnouncementUrl
                                    )
                                }
                            }
                            if (uiState.account.isGitHubConnected) {
                                item(key = "empty_story_ring") {
                                    ProjectsStoryRingRow(
                                        account = uiState.account,
                                        storyRings = storyRings,
                                        onCreateStoryClick = onCreateStoryClick,
                                        onOpenRingClick = onOpenStoryRing,
                                        onOpenFindOrScanClick = onOpenFindOrScan,
                                        modifier = Modifier.onGloballyPositioned { coords ->
                                            onStoryStripBoundsChanged(coords.boundsInRoot())
                                        }
                                    )
                                }
                            }
                            item(key = "empty_start_hero") {
                                StartProjectHeroCard(
                                    onTemplateSelected = onOpenCreateSheetWithTemplate
                                )
                            }
                            item(key = "empty_secondary_actions") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    QuickStartActionCard(
                                        icon = CodeveanIcons.GitBranch,
                                        title = stringResource(R.string.projects_action_clone_github),
                                        onClick = onOpenCloneSheet,
                                        modifier = Modifier.weight(1f),
                                        testTag = "projects_clone_button"
                                    )
                                    QuickStartActionCard(
                                        icon = Icons.Outlined.Archive,
                                        title = stringResource(R.string.projects_action_import_zip),
                                        onClick = onImportWorkspaceZipClick,
                                        modifier = Modifier.weight(1f),
                                        testTag = "projects_import_zip_button"
                                    )
                                }
                            }
                        }
                    }

                    is ProjectsLoadState.Content -> {
                        val workspaces = uiState.filteredWorkspaces
                        val recentProject = loadState.recentProject
                        val isFiltering = uiState.searchQuery.isNotBlank()
                        val showHero = !isFiltering && recentProject != null
                        val listWorkspaces = if (showHero && recentProject != null) {
                            workspaces.filterNot { it.id == recentProject.id }
                        } else {
                            workspaces
                        }
                        val countBadgeLabel = remember(listWorkspaces) {
                            val total = listWorkspaces.size
                            val ghCount = listWorkspaces.count { it.source == ProjectSource.GITHUB }
                            val localCount = total - ghCount
                            when {
                                total == 0 -> "0 WORKSPACES"
                                ghCount == total -> if (total == 1) "1 GITHUB" else "$total GITHUB"
                                localCount == total -> if (total == 1) "1 LOCAL" else "$total LOCAL"
                                else -> "$total SAVED"
                            }
                        }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("projects_workspace_list"),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 14.dp,
                                bottom = navBarBottomPadding + 20.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (!isFiltering && announcement != null) {
                                item(key = "projects_founder_announcement_${announcement.id}") {
                                    FounderAnnouncementBanner(
                                        announcement = announcement,
                                        onDismiss = { onDismissAnnouncement(announcement.id) },
                                        onOpenActionUrl = onOpenAnnouncementUrl
                                    )
                                }
                            }
                            if (!isFiltering && uiState.account.isGitHubConnected) {
                                item(key = "projects_story_ring") {
                                    ProjectsStoryRingRow(
                                        account = uiState.account,
                                        storyRings = storyRings,
                                        onCreateStoryClick = onCreateStoryClick,
                                        onOpenRingClick = onOpenStoryRing,
                                        onOpenFindOrScanClick = onOpenFindOrScan,
                                        modifier = Modifier.onGloballyPositioned { coords ->
                                            onStoryStripBoundsChanged(coords.boundsInRoot())
                                        }
                                    )
                                }
                            }
                            if (showHero && recentProject != null) {
                                item(key = "hero_continue_coding") {
                                    ContinueCodingHeroCard(
                                        project = recentProject,
                                        onOpenInCode = { onWorkspaceClick(recentProject) },
                                        onAskCore = { onOpenWorkspaceInCore(recentProject) },
                                        onPublishToProfile = if (recentProject.source == ProjectSource.LOCAL) {
                                            { onRequestPublishToProfile(recentProject) }
                                        } else {
                                            null
                                        },
                                        onRename = {
                                            renameCandidateId = recentProject.id
                                            renameInput = recentProject.name
                                        },
                                        onDuplicate = { onDuplicateWorkspace(recentProject) },
                                        onShowInFiles = { showProjectInFiles(recentProject) },
                                        onExportZip = { onExportWorkspaceZip(recentProject) },
                                        onDelete = { onRequestDeleteWorkspace(recentProject) }
                                    )
                                }
                            }

                            if (!isFiltering) {
                                item(key = "quick_actions_row") {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            QuickStartActionCard(
                                                icon = Icons.Rounded.Add,
                                                title = stringResource(R.string.projects_action_new),
                                                onClick = onOpenCreateSheet,
                                                emphasizeIcon = true,
                                                modifier = Modifier.weight(1f),
                                                testTag = "projects_new_button"
                                            )
                                            QuickStartActionCard(
                                                icon = CodeveanIcons.GitBranch,
                                                title = stringResource(R.string.projects_action_clone_github),
                                                onClick = onOpenCloneSheet,
                                                modifier = Modifier.weight(1f),
                                                testTag = "projects_clone_button"
                                            )
                                        }
                                        ImportZipCompactRow(
                                            onClick = onImportWorkspaceZipClick
                                        )
                                    }
                                }
                            }

                            if (isFiltering || listWorkspaces.isNotEmpty()) {
                                item(key = "all_workspaces_header") {
                                    CodeveanIndexHeader(
                                        index = "01",
                                        title = stringResource(R.string.projects_section_all_workspaces),
                                        trailing = {
                                            CodeveanStatusBadge(
                                                label = countBadgeLabel,
                                                state = if (listWorkspaces.isNotEmpty()) CodeveanStatusGlyph.ACTIVE else CodeveanStatusGlyph.IDLE,
                                                accentColor = if (listWorkspaces.isNotEmpty()) colors.ink else colors.inkMuted
                                            )
                                        },
                                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                                    )
                                }
                            }

                            if (isFiltering && listWorkspaces.isEmpty()) {
                                item(key = "search_empty") {
                                    Column(
                                        modifier = Modifier.padding(top = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        SwitchToGitHubSearchCard(
                                            query = uiState.searchQuery,
                                            onClick = { onSearchScopeChanged(ProjectsSearchScope.GITHUB) }
                                        )
                                        ProjectsEmptyView(
                                            title = stringResource(R.string.projects_search_empty_title),
                                            modifier = Modifier.padding(top = 8.dp)
                                        )
                                    }
                                }
                            } else if (listWorkspaces.isNotEmpty() && isTwoColumnGrid) {
                                val rows = listWorkspaces.chunked(2)
                                items(
                                    items = rows,
                                    key = { pair -> pair.joinToString("_") { it.id } }
                                ) { rowItems ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        rowItems.forEach { project ->
                                            WorkspaceCard(
                                                project = project,
                                                onClick = { onWorkspaceClick(project) },
                                                onPublishToProfile = if (project.source == ProjectSource.LOCAL) {
                                                    { onRequestPublishToProfile(project) }
                                                } else {
                                                    null
                                                },
                                                onRename = {
                                                    renameCandidateId = project.id
                                                    renameInput = project.name
                                                },
                                                onDuplicate = { onDuplicateWorkspace(project) },
                                                onShowInFiles = { showProjectInFiles(project) },
                                                onExportZip = { onExportWorkspaceZip(project) },
                                                onDelete = { onRequestDeleteWorkspace(project) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        if (rowItems.size == 1) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            } else if (listWorkspaces.isNotEmpty()) {
                                items(
                                    items = listWorkspaces,
                                    key = { it.id }
                                ) { project ->
                                    WorkspaceCard(
                                        project = project,
                                        onClick = { onWorkspaceClick(project) },
                                        onPublishToProfile = if (project.source == ProjectSource.LOCAL) {
                                            { onRequestPublishToProfile(project) }
                                        } else {
                                            null
                                        },
                                        onRename = {
                                            renameCandidateId = project.id
                                            renameInput = project.name
                                        },
                                        onDuplicate = { onDuplicateWorkspace(project) },
                                        onShowInFiles = { showProjectInFiles(project) },
                                        onExportZip = { onExportWorkspaceZip(project) },
                                        onDelete = { onRequestDeleteWorkspace(project) }
                                    )
                                }
                            }

                            if (isFiltering && listWorkspaces.isNotEmpty()) {
                                item(key = "local_search_switch_to_github") {
                                    SwitchToGitHubSearchCard(
                                        query = uiState.searchQuery,
                                        onClick = { onSearchScopeChanged(ProjectsSearchScope.GITHUB) },
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val currentRenameCandidate = (uiState.loadState as? ProjectsLoadState.Content)
        ?.workspaces
        ?.firstOrNull { it.id == renameCandidateId }
    if (currentRenameCandidate != null) {
        val canSaveRename = renameInput.trim().isNotEmpty()
        AlertDialog(
            onDismissRequest = { renameCandidateId = null },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textMuted,
            shape = colors.cardShape,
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
                            .clip(colors.inputShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairlineStrong, colors.inputShape)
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
                    onClick = { renameCandidateId = null },
                    modifier = Modifier.testTag("rename_workspace_cancel_button")
                ) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = canSaveRename,
                    onClick = {
                        val trimmed = renameInput.trim()
                        if (trimmed.isNotEmpty()) {
                            onRenameWorkspace(currentRenameCandidate, trimmed)
                            renameCandidateId = null
                        }
                    },
                    modifier = Modifier.testTag("rename_workspace_confirm_button")
                ) {
                    Text(
                        text = "Save",
                        color = if (canSaveRename) colors.textPrimary else colors.textDim,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }

    val deleteCandidate = uiState.pendingDeleteProject
    if (deleteCandidate != null) {
        AlertDialog(
            onDismissRequest = onCancelDeleteWorkspace,
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textMuted,
            shape = colors.cardShape,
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

    val publishCandidate = uiState.pendingPublishProject
    if (publishCandidate != null) {
        val fileCount = remember(publishCandidate.workspacePath) {
            runCatching {
                java.io.File(publishCandidate.workspacePath)
                    .walkTopDown()
                    .onEnter { d -> d.name != ".git" && d.name != "build" && d.name != ".gradle" }
                    .count { it.isFile }
            }.getOrDefault(0)
        }
        val canPublishGist = fileCount in 1..3
        AlertDialog(
            onDismissRequest = { if (!uiState.isPublishingProject) onCancelPublishToProfile() },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textMuted,
            shape = colors.cardShape,
            modifier = Modifier.testTag("publish_to_profile_dialog"),
            title = {
                Text(
                    text = stringResource(R.string.social_publish_dialog_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.social_publish_dialog_body, publishCandidate.name),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary
                    )
                    if (uiState.isPublishingProject) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = colors.redDot,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.social_publish_in_progress),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        enabled = !uiState.isPublishingProject,
                        onClick = onCancelPublishToProfile
                    ) {
                        Text(stringResource(R.string.workspace_delete_cancel), color = colors.textMuted)
                    }
                    if (canPublishGist) {
                        TextButton(
                            enabled = !uiState.isPublishingProject,
                            onClick = { onConfirmPublishToProfile(publishCandidate, true) },
                            modifier = Modifier.testTag("publish_as_gist_button")
                        ) {
                            Text(
                                text = stringResource(R.string.social_publish_as_gist),
                                color = colors.textPrimary,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !uiState.isPublishingProject,
                    onClick = { onConfirmPublishToProfile(publishCandidate, false) },
                    modifier = Modifier.testTag("publish_as_repo_button")
                ) {
                    Text(
                        text = stringResource(R.string.social_publish_as_repo),
                        color = colors.redDot,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }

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
                onOpenByokKeys = {
                    onDismissSheet()
                    onOpenByokKeys()
                },
                onSaveGitAuthorIdentity = onSaveGitAuthorIdentity,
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
                onSubmitClone = onSubmitCloneRepo,
                onSearchModeChanged = onCloneSearchModeChanged,
                onGlobalSearchQueryChanged = onGlobalSearchQueryChanged,
                onGlobalLanguageFilterChanged = onGlobalLanguageFilterChanged,
                onGlobalSortChanged = onGlobalSortChanged,
                onRetryGlobalSearch = onRetryGlobalSearch,
                onSelectGlobalSearchRepo = onSelectGlobalSearchRepo,
                onQuickCloneGlobalSearchRepo = onQuickCloneGlobalSearchRepo
            )
        }
    }
}

@Composable
private fun ProjectsTopBar(
    isSearchActive: Boolean,
    searchQuery: String,
    searchScope: ProjectsSearchScope,
    isSearchingGitHub: Boolean,
    accountState: AccountConnectionsState,
    activityUnreadCount: Int,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onOpenActivityFeed: () -> Unit,
    onAccountClick: () -> Unit,
    onProfileButtonBoundsChanged: (Rect) -> Unit = {}
) {
    val colors = LocalCodeveanColors.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isSearchActive) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(colors.inputShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairlineStrong, colors.inputShape)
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
                    cursorBrush = SolidColor(colors.redDot),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("projects_search_input"),
                    decorationBox = { inner ->
                        Box {
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = stringResource(
                                        if (searchScope == ProjectsSearchScope.GITHUB) {
                                            R.string.projects_search_github_placeholder
                                        } else {
                                            R.string.projects_search_placeholder
                                        }
                                    ),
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
                if (isSearchingGitHub && searchScope == ProjectsSearchScope.GITHUB) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(14.dp),
                        strokeWidth = 2.dp,
                        color = colors.redDot
                    )
                }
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
                text = stringResource(R.string.projects_brand).uppercase(),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.6.sp,
                    fontSize = 18.sp
                ),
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

            if (accountState.isGitHubConnected) {
                IconButton(
                    onClick = onOpenActivityFeed,
                    modifier = Modifier.testTag("projects_activity_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Notifications,
                            contentDescription = stringResource(R.string.social_activity_button_cd),
                            tint = colors.textPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                        if (activityUnreadCount > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(colors.redDot)
                                    .border(1.dp, colors.canvas, CircleShape)
                                    .testTag("projects_activity_unread_dot")
                            )
                        }
                    }
                }
            }
        }

        val statusDotColor = when {
            accountState.gitHubHealth == com.sidvean.codevean.core.data.auth.GitHubConnectionHealth.EXPIRED ->
                colors.error
            accountState.isSignedIn ||
                accountState.gitHubHealth == com.sidvean.codevean.core.data.auth.GitHubConnectionHealth.VALID ->
                colors.success
            else -> null
        }

        Box(
            modifier = Modifier
                .size(48.dp)
                .onGloballyPositioned { coords ->
                    onProfileButtonBoundsChanged(coords.boundsInRoot())
                }
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClick = onAccountClick
                )
                .testTag("projects_account_button"),
            contentAlignment = Alignment.Center
        ) {
            Box(modifier = Modifier.size(40.dp)) {
                if (accountState.shouldShowPersonalizedAvatar) {
                    RemoteAvatarImage(
                        avatarUrl = accountState.resolvedRemoteAvatarUrl,
                        customAvatarPath = accountState.resolvedCustomAvatarPath,
                        avatarCacheVersion = accountState.customAvatarUpdatedAtMs,
                        fallbackLabel = accountState.resolvedDisplayName,
                        contentDescription = stringResource(R.string.projects_account_cd),
                        modifier = Modifier.size(40.dp)
                    )
                } else {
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
                if (statusDotColor != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusDotColor)
                            .border(1.5.dp, colors.canvas, CircleShape)
                            .testTag("projects_account_status_dot")
                    )
                }
            }
        }
    }
}

@Composable
private fun ContinueCodingHeroCard(
    project: WorkspaceProject,
    onOpenInCode: () -> Unit,
    onAskCore: () -> Unit,
    onPublishToProfile: (() -> Unit)? = null,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onShowInFiles: () -> Unit,
    onExportZip: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.cardShape
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 148.dp)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(colors.surfaceElevated, colors.surface)
                )
            )
            .border(0.5.dp, colors.hairlineStrong, shape)
            .clickable(role = Role.Button, onClick = onOpenInCode)
            .padding(16.dp)
            .testTag("recent_project_row_${project.id}"),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.projects_hero_continue_eyebrow),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.5.sp,
                    letterSpacing = 1.2.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textMuted
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LanguagePillBadge(template = project.template)
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .size(36.dp)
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
                        if (onPublishToProfile != null) {
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.CloudUpload,
                                        contentDescription = null,
                                        tint = colors.redDot,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = stringResource(R.string.social_publish_to_profile),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textPrimary
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onPublishToProfile()
                                },
                                modifier = Modifier.testTag("workspace_publish_profile_${project.id}")
                            )
                        }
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
                                    text = stringResource(R.string.workspace_rename_dialog_title),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textPrimary
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onRename()
                            }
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
                                    text = stringResource(R.string.workspace_action_duplicate),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textPrimary
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDuplicate()
                            }
                        )
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.FolderOpen,
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            text = {
                                Text(
                                    text = stringResource(R.string.workspace_action_show_in_files),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textPrimary
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onShowInFiles()
                            },
                            modifier = Modifier.testTag("workspace_show_in_files_${project.id}")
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
                            }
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
                            }
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = project.name,
            style = MaterialTheme.typography.headlineMedium,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(6.dp))
        val branchLabel = project.remoteSlug?.takeIf { it.isNotBlank() }?.let {
            "${it.substringAfterLast('/')} · ${project.branch}"
        } ?: project.branch
        Text(
            text = "$branchLabel · ${project.lastOpenedLabel}",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp
            ),
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PrimaryPillButton(
                text = stringResource(R.string.projects_hero_open_code),
                onClick = onOpenInCode,
                leadingIcon = CodeveanIcons.CodeSlash,
                minHeight = 44.dp,
                modifier = Modifier.weight(1f),
                testTag = "hero_open_in_code_button"
            )
            SecondaryPillButton(
                text = stringResource(R.string.projects_hero_ask_core),
                onClick = onAskCore,
                leadingIcon = CodeveanIcons.CoreHex,
                minHeight = 44.dp,
                modifier = Modifier.weight(1f),
                testTag = "hero_ask_core_button"
            )
        }
    }
}

@Composable
private fun StartProjectHeroCard(
    onTemplateSelected: (LanguageTemplate) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.cardShape
    val templateItems = remember {
        listOf(
            LanguageTemplate.C to "C",
            LanguageTemplate.CPP to "C++",
            LanguageTemplate.PYTHON to "Python",
            LanguageTemplate.JAVA to "Java",
            LanguageTemplate.SQL to "SQL",
            LanguageTemplate.WEB to "Web",
            LanguageTemplate.KOTLIN_ANDROID to "Kotlin"
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(colors.surfaceElevated, colors.surface)
                )
            )
            .border(0.5.dp, colors.hairlineStrong, shape)
            .padding(18.dp)
            .testTag("projects_start_hero_card")
    ) {
        Text(
            text = stringResource(R.string.projects_start_hero_eyebrow),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.5.sp,
                letterSpacing = 1.2.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = colors.textMuted
        )

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = stringResource(R.string.projects_start_hero_title),
            style = MaterialTheme.typography.headlineMedium.copy(
                fontStyle = FontStyle.Italic
            ),
            color = colors.textPrimary
        )

        Spacer(modifier = Modifier.height(16.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            templateItems.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pair.forEach { (template, label) ->
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(colors.innerCardShape)
                                .background(colors.canvas)
                                .border(0.5.dp, colors.hairline, colors.innerCardShape)
                                .clickable(role = Role.Button) { onTemplateSelected(template) }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("quick_template_${template.name.lowercase()}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    tint = colors.redDot,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickStartActionCard(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasizeIcon: Boolean = false,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.cardShape

    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 82.dp)
            .clip(shape)
            .background(colors.surface)
            .border(0.5.dp, colors.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp)
            .testTag(testTag),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        val iconShape = if (colors.isPaperTheme) RoundedCornerShape(3.dp) else RoundedCornerShape(9.dp)
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(iconShape)
                .background(if (emphasizeIcon) colors.redDot.copy(alpha = 0.14f) else colors.surfaceElevated)
                .border(
                    0.5.dp,
                    if (emphasizeIcon) colors.redDot.copy(alpha = 0.35f) else colors.hairline,
                    iconShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (emphasizeIcon) colors.redDot else colors.textPrimary,
                modifier = Modifier.size(18.dp)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ImportZipCompactRow(
    onClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.innerCardShape
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .background(colors.surface)
            .border(0.5.dp, colors.hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("projects_import_zip_button"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = Icons.Outlined.Archive,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.projects_action_import_zip),
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary
            )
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
private fun WorkspaceCard(
    project: WorkspaceProject,
    onClick: () -> Unit,
    onPublishToProfile: (() -> Unit)? = null,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onShowInFiles: () -> Unit,
    onExportZip: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    var menuExpanded by remember { mutableStateOf(false) }
    val shape = colors.cardShape

    val remoteSlugText = remember(project) {
        if (project.source == ProjectSource.GITHUB) {
            project.remoteSlug?.takeIf { it.isNotBlank() }
        } else {
            null
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 92.dp)
            .clip(shape)
            .background(colors.surface)
            .border(0.5.dp, colors.hairline, shape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = { menuExpanded = true }
            )
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 14.dp)
            .testTag("workspace_row_${project.id}"),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Header row: language badge + project name + overflow menu
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LanguagePillBadge(template = project.template)
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = project.name,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .size(44.dp)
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
                    if (onPublishToProfile != null) {
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.CloudUpload,
                                    contentDescription = null,
                                    tint = colors.redDot,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            text = {
                                Text(
                                    text = stringResource(R.string.social_publish_to_profile),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textPrimary
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onPublishToProfile()
                            },
                            modifier = Modifier.testTag("workspace_publish_profile_${project.id}")
                        )
                    }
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
                                imageVector = Icons.Outlined.FolderOpen,
                                contentDescription = null,
                                tint = colors.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        text = {
                            Text(
                                text = stringResource(R.string.workspace_action_show_in_files),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onShowInFiles()
                        },
                        modifier = Modifier.testTag("workspace_show_in_files_${project.id}")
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

        if (remoteSlugText != null) {
            Text(
                text = remoteSlugText,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = JetBrainsMonoFontFamily
                ),
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 8.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else {
            Spacer(modifier = Modifier.height(6.dp))
        }

        // Footer row: LOCAL / GITHUB pill + git badge + relative time
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val isGitHub = project.source == ProjectSource.GITHUB
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isGitHub) CodeveanIcons.GitBranch else Icons.Outlined.Folder,
                        contentDescription = null,
                        tint = if (isGitHub) colors.textPrimary else colors.textMuted,
                        modifier = Modifier.size(12.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (isGitHub) {
                            "${stringResource(R.string.projects_badge_github)} · ${project.branch}"
                        } else {
                            stringResource(R.string.projects_badge_local)
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp
                        ),
                        color = if (isGitHub) colors.textSecondary else colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val gitBadge = project.gitBadge
                if (gitBadge != null) {
                    CodeveanStatusBadge(
                        label = gitBadge.symbol,
                        state = CodeveanStatusGlyph.ATTENTION,
                        accentColor = colors.gitModified
                    )
                }
            }
            Text(
                text = project.lastOpenedLabel,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.5.sp
                ),
                color = colors.textSubtle,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun LanguagePillBadge(template: LanguageTemplate) {
    val colors = LocalCodeveanColors.current
    val shortLabel = when (template) {
        LanguageTemplate.KOTLIN_ANDROID -> "Kotlin"
        LanguageTemplate.PYTHON -> "Python"
        LanguageTemplate.C -> "C"
        LanguageTemplate.CPP -> "C++"
        LanguageTemplate.JAVA -> "Java"
        LanguageTemplate.SQL -> "SQL"
        LanguageTemplate.WEB -> "Web"
    }
    val badgeShape = if (colors.isPaperTheme) RoundedCornerShape(3.dp) else RoundedCornerShape(7.dp)
    Box(
        modifier = Modifier
            .clip(badgeShape)
            .background(colors.canvas)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = shortLabel,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = colors.textSecondary,
            maxLines = 1
        )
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
    subtitle: String? = null,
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
                .clip(colors.innerCardShape)
                .background(colors.surface)
                .border(1.dp, colors.hairlineStrong, colors.innerCardShape),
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
            style = MaterialTheme.typography.headlineSmall.copy(
                fontStyle = FontStyle.Italic
            ),
            color = colors.textPrimary
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )
        }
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
                .clip(colors.cardShape)
                .background(colors.surface)
                .border(1.dp, colors.hairlineStrong, colors.cardShape)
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
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PrimaryPillButton(
                    text = stringResource(R.string.projects_error_retry),
                    onClick = onRetry,
                    testTag = "projects_retry_button"
                )
                ReportBugButton(
                    area = "Projects",
                    errorDetails = message,
                    summaryTitle = "Unable to load projects",
                    minHeight = 48.dp,
                    testTag = "projects_error_report_bug_button"
                )
            }
        }
    }
}
