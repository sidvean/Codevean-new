package com.sidvean.codevean.feature.projects

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.designsystem.CodeveanFieldCard
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SheetTwoTabSwitcher
import kotlinx.coroutines.launch

private val GLOBAL_SEARCH_LANGUAGE_FILTERS: List<Pair<String, String?>> = listOf(
    "All" to null,
    "Kotlin" to "Kotlin",
    "Python" to "Python",
    "C" to "C",
    "C++" to "C++",
    "Web" to "JavaScript",
    "TypeScript" to "TypeScript"
)

/**
 * Screen 18 — Clone from GitHub modal bottom sheet.
 * Supports browsing authorized repositories ("My repos"), searching public repositories
 * across all of GitHub ("All GitHub" via `GET /search/repositories`), or pasting any URL/slug.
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
    onSubmitClone: () -> Unit,
    onSearchModeChanged: (GitHubSearchMode) -> Unit = {},
    onGlobalSearchQueryChanged: (String) -> Unit = {},
    onGlobalLanguageFilterChanged: (String?) -> Unit = {},
    onGlobalSortChanged: (GitHubSearchSort) -> Unit = {},
    onRetryGlobalSearch: () -> Unit = {},
    onSelectGlobalSearchRepo: (GitHubRepoDto) -> Unit = {},
    onQuickCloneGlobalSearchRepo: (GitHubRepoDto) -> Unit = {}
) {
    val colors = LocalCodeveanColors.current
    val currentIsCloning by rememberUpdatedState(state.isCloning)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { nextValue ->
            !currentIsCloning || nextValue != SheetValue.Hidden
        }
    )
    val sheetListState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    var branchMenuExpanded by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var repoFilterQuery by rememberSaveable { mutableStateOf("") }
    val filteredRepos = remember(accountState.authorizedRepos, repoFilterQuery) {
        filterAuthorizedRepos(accountState.authorizedRepos, repoFilterQuery)
    }

    ModalBottomSheet(
        onDismissRequest = { if (!state.isCloning) onDismiss() },
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !state.isCloning),
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("clone_repo_sheet")
    ) {
        LazyColumn(
            state = sheetListState,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
        ) {
            item(key = "clone_sheet_header") {
                Column(modifier = Modifier.fillMaxWidth()) {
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
                            onClick = { if (!state.isCloning) onDismiss() },
                            enabled = !state.isCloning,
                            modifier = Modifier.testTag("clone_sheet_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.sheet_close_cd),
                                tint = if (state.isCloning) colors.textDim else colors.textPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    SheetTwoTabSwitcher(
                        firstLabel = stringResource(R.string.sheet_tab_new_local),
                        secondLabel = stringResource(R.string.sheet_tab_clone_github),
                        selectedIndex = 1,
                        onSelect = { index ->
                            if (index == 0 && !state.isCloning) onSwitchToCreateLocal()
                        }
                    )

                    Spacer(modifier = Modifier.height(16.dp))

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

                    Spacer(modifier = Modifier.height(14.dp))

                    // Compact 2-pill switcher: My repos | All GitHub
                    CloneSearchModeSwitcher(
                        selectedMode = state.searchMode,
                        onModeSelected = onSearchModeChanged
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                }
            }

            when (state.searchMode) {
                GitHubSearchMode.MY_REPOS -> {
                    if (accountState.authorizedRepos.isNotEmpty()) {
                        item(key = "clone_my_repos_filter") {
                            Column(modifier = Modifier.fillMaxWidth()) {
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
                            }
                        }

                        if (filteredRepos.isEmpty()) {
                            item(key = "clone_my_repos_no_match") {
                                Text(
                                    text = "No repositories matching \"$repoFilterQuery\".",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted,
                                    modifier = Modifier.padding(vertical = 4.dp)
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = filteredRepos,
                                key = { _, repo -> "my_repo_${repo.slug}" }
                            ) { index, repo ->
                                val isFirst = index == 0
                                val isLast = index == filteredRepos.lastIndex
                                val itemShape = RoundedCornerShape(
                                    topStart = if (isFirst) 10.dp else 0.dp,
                                    topEnd = if (isFirst) 10.dp else 0.dp,
                                    bottomStart = if (isLast) 10.dp else 0.dp,
                                    bottomEnd = if (isLast) 10.dp else 0.dp
                                )
                                val selected = state.repositoryInput.equals(repo.slug, ignoreCase = true)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(itemShape)
                                        .background(if (selected) colors.surfaceElevated else colors.canvas)
                                        .border(0.5.dp, colors.hairline, itemShape)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(enabled = !state.isCloning) {
                                                onRepositoryInputChanged(repo.slug)
                                            }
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
                                    if (!isLast) {
                                        HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)
                                    }
                                }
                            }
                        }
                    } else {
                        item(key = "clone_my_repos_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.canvas)
                                    .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 12.dp)
                                    .testTag("clone_my_repos_empty_hint")
                            ) {
                                Text(
                                    text = stringResource(R.string.clone_my_repos_empty_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted
                                )
                            }
                        }
                    }
                }

                GitHubSearchMode.ALL_GITHUB -> {
                    item(key = "clone_global_search_controls") {
                        GlobalGitHubSearchControls(
                            state = state,
                            sortMenuExpanded = sortMenuExpanded,
                            onSortMenuExpandedChange = { sortMenuExpanded = it },
                            onGlobalSearchQueryChanged = onGlobalSearchQueryChanged,
                            onGlobalLanguageFilterChanged = onGlobalLanguageFilterChanged,
                            onGlobalSortChanged = onGlobalSortChanged
                        )
                    }

                    when {
                        state.globalSearchError != null -> {
                            item(key = "clone_global_search_error") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.canvas)
                                        .border(1.dp, colors.error.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                        .padding(12.dp)
                                        .testTag("clone_global_search_error"),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = state.globalSearchError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textPrimary
                                    )
                                    OutlinedButton(
                                        onClick = onRetryGlobalSearch,
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, colors.hairlineStrong),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 36.dp)
                                            .testTag("clone_global_search_retry_button")
                                    ) {
                                        Text(
                                            text = stringResource(R.string.clone_global_search_retry),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.textPrimary
                                        )
                                    }
                                }
                            }
                        }

                        state.globalQuery.trim().length < 2 -> {
                            item(key = "clone_global_search_min_chars") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.canvas)
                                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 14.dp)
                                        .testTag("clone_global_search_min_chars")
                                ) {
                                    Text(
                                        text = stringResource(R.string.clone_global_search_min_chars),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted
                                    )
                                }
                            }
                        }

                        state.isSearchingGlobal && state.globalResults.isEmpty() -> {
                            item(key = "clone_global_search_loading") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.canvas)
                                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = colors.textPrimary,
                                        trackColor = colors.surfaceElevated,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.clone_global_search_loading),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted
                                    )
                                }
                            }
                        }

                        state.globalResults.isEmpty() -> {
                            item(key = "clone_global_search_empty") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.canvas)
                                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 12.dp, vertical = 14.dp)
                                        .testTag("clone_global_search_empty")
                                ) {
                                    Text(
                                        text = stringResource(R.string.clone_global_search_empty),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted
                                    )
                                }
                            }
                        }

                        else -> {
                            itemsIndexed(
                                items = state.globalResults,
                                key = { _, repo ->
                                    "global_${if (repo.id != 0L) repo.id else repo.fullName.hashCode().toLong()}"
                                }
                            ) { index, repo ->
                                val isFirst = index == 0
                                val isLast = index == state.globalResults.lastIndex
                                val itemShape = RoundedCornerShape(
                                    topStart = if (isFirst) 10.dp else 0.dp,
                                    topEnd = if (isFirst) 10.dp else 0.dp,
                                    bottomStart = if (isLast) 10.dp else 0.dp,
                                    bottomEnd = if (isLast) 10.dp else 0.dp
                                )
                                val isSelected = state.repositoryInput.equals(repo.fullName, ignoreCase = true)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(itemShape)
                                        .background(colors.canvas)
                                        .border(0.5.dp, colors.hairline, itemShape)
                                ) {
                                    GlobalSearchRepoRow(
                                        repo = repo,
                                        selected = isSelected,
                                        isCloning = state.isCloning,
                                        onSelect = {
                                            onSelectGlobalSearchRepo(repo)
                                            coroutineScope.launch {
                                                val lastIndex = (sheetListState.layoutInfo.totalItemsCount - 1)
                                                    .coerceAtLeast(0)
                                                sheetListState.animateScrollToItem(lastIndex)
                                            }
                                        },
                                        onQuickClone = { onQuickCloneGlobalSearchRepo(repo) }
                                    )
                                    if (!isLast) {
                                        HorizontalDivider(color = colors.hairline, thickness = 0.5.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "clone_form_footer") {
                Column(modifier = Modifier.fillMaxWidth()) {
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
                            onClick = { if (!state.isCloning) branchMenuExpanded = true },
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
                        val isLargeRepoWarning = state.infoMessage.startsWith("Large repository", ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.canvas)
                                .border(
                                    width = 1.dp,
                                    color = if (isLargeRepoWarning) colors.warning.copy(alpha = 0.65f) else colors.surfaceElevated,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("clone_m4_info_banner")
                        ) {
                            Text(
                                text = state.infoMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isLargeRepoWarning) colors.warning else colors.textSecondary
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
    }
}

@Composable
private fun CloneSearchModeSwitcher(
    selectedMode: GitHubSearchMode,
    onModeSelected: (GitHubSearchMode) -> Unit
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, CircleShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        CloneModePill(
            label = stringResource(R.string.clone_mode_my_repos),
            selected = selectedMode == GitHubSearchMode.MY_REPOS,
            onClick = { onModeSelected(GitHubSearchMode.MY_REPOS) },
            testTag = "clone_mode_my_repos",
            modifier = Modifier.weight(1f)
        )
        CloneModePill(
            label = stringResource(R.string.clone_mode_all_github),
            selected = selectedMode == GitHubSearchMode.ALL_GITHUB,
            onClick = { onModeSelected(GitHubSearchMode.ALL_GITHUB) },
            testTag = "clone_mode_all_github",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun CloneModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 36.dp)
            .clip(CircleShape)
            .background(if (selected) colors.surfaceElevated else Color.Transparent)
            .border(
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) colors.hairlineStrong else Color.Transparent,
                shape = CircleShape
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) colors.textPrimary else colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun GlobalGitHubSearchControls(
    state: ProjectsSheetState.CloneGitHubRepo,
    sortMenuExpanded: Boolean,
    onSortMenuExpandedChange: (Boolean) -> Unit,
    onGlobalSearchQueryChanged: (String) -> Unit,
    onGlobalLanguageFilterChanged: (String?) -> Unit,
    onGlobalSortChanged: (GitHubSearchSort) -> Unit
) {
    val colors = LocalCodeveanColors.current

    Column(modifier = Modifier.fillMaxWidth()) {
        // Search input box with inline loading indicator and clear button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.canvas)
                .border(1.dp, colors.hairlineStrong, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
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
                value = state.globalQuery,
                onValueChange = onGlobalSearchQueryChanged,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = colors.textPrimary,
                    fontFamily = RobotoMonoFontFamily
                ),
                cursorBrush = SolidColor(colors.textPrimary),
                modifier = Modifier
                    .weight(1f)
                    .testTag("clone_global_search_input"),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (state.globalQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.clone_global_search_placeholder),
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
            if (state.isSearchingGlobal) {
                Spacer(modifier = Modifier.width(8.dp))
                CircularProgressIndicator(
                    color = colors.textPrimary,
                    trackColor = colors.surfaceElevated,
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .size(16.dp)
                        .testTag("clone_global_search_spinner")
                )
            }
            if (state.globalQuery.isNotEmpty()) {
                Spacer(modifier = Modifier.width(4.dp))
                IconButton(
                    onClick = { onGlobalSearchQueryChanged("") },
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("clone_global_search_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.clone_global_search_clear_cd),
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Language chips + Sort pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Sort pill selector
            Box {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairlineStrong, CircleShape)
                        .clickable(role = Role.Button) { onSortMenuExpandedChange(true) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("clone_global_sort_pill"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = state.selectedSort.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.textPrimary,
                        maxLines = 1
                    )
                }
                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { onSortMenuExpandedChange(false) },
                    modifier = Modifier.background(colors.surfaceElevated)
                ) {
                    GitHubSearchSort.entries.forEach { sortOption ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = sortOption.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (sortOption == state.selectedSort) {
                                        colors.textPrimary
                                    } else {
                                        colors.textMuted
                                    }
                                )
                            },
                            onClick = {
                                onSortMenuExpandedChange(false)
                                onGlobalSortChanged(sortOption)
                            }
                        )
                    }
                }
            }

            GLOBAL_SEARCH_LANGUAGE_FILTERS.forEach { (label, filterValue) ->
                val isSelected = state.selectedLanguageFilter == filterValue
                val chipTag = "clone_lang_chip_${label.lowercase()}"
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (isSelected) colors.primaryButtonBg else colors.canvas)
                        .border(
                            width = 1.dp,
                            color = if (isSelected) colors.primaryButtonBg else colors.hairline,
                            shape = CircleShape
                        )
                        .clickable(role = Role.Button) {
                            onGlobalLanguageFilterChanged(filterValue)
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag(chipTag),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (filterValue == null) {
                            stringResource(R.string.clone_global_filter_all)
                        } else {
                            label
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (isSelected) colors.primaryButtonContent else colors.textSecondary,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
    }
}

@Composable
private fun GlobalSearchRepoRow(
    repo: GitHubRepoDto,
    selected: Boolean,
    isCloning: Boolean,
    onSelect: () -> Unit,
    onQuickClone: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val isLargeRepo = repo.size > ProjectsViewModel.LARGE_REPO_WARNING_KB

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) colors.surfaceElevated else Color.Transparent)
            .clickable(enabled = !isCloning, role = Role.Button, onClick = onSelect)
            .padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
            .testTag("clone_global_result_${repo.name}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = repo.fullName,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!repo.description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = repo.description.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!repo.language.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, CircleShape)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = repo.language,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = colors.textSecondary,
                            maxLines = 1
                        )
                    }
                }
                Text(
                    text = "★ ${formatGitHubStars(repo.stargazersCount)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = colors.textSecondary,
                    maxLines = 1
                )
                Text(
                    text = formatGitHubRepoSize(repo.size),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = RobotoMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = if (isLargeRepo) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = if (isLargeRepo) colors.warning else colors.textDim,
                    maxLines = 1
                )
            }
        }
        IconButton(
            onClick = onQuickClone,
            enabled = !isCloning,
            modifier = Modifier
                .size(48.dp)
                .testTag("clone_global_quick_clone_${repo.name}")
        ) {
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = stringResource(R.string.clone_global_quick_clone_cd, repo.fullName),
                tint = colors.textPrimary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
