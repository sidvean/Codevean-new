package com.sidvean.codevean.feature.projects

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.CodeveanIndexHeader
import com.sidvean.codevean.core.designsystem.CodeveanStatusBadge
import com.sidvean.codevean.core.designsystem.CodeveanStatusGlyph
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.innerCardShape

private val HOME_GITHUB_LANGUAGE_FILTERS: List<Pair<String, String?>> = listOf(
    "All" to null,
    "Kotlin" to "Kotlin",
    "Python" to "Python",
    "TypeScript" to "TypeScript",
    "JavaScript" to "JavaScript",
    "C" to "C",
    "Rust" to "Rust",
    "Go" to "Go",
    "Java" to "Java"
)

/**
 * Compact 2-scope switcher rendered below [ProjectsTopBar] when Projects Home search is active,
 * allowing instant switching between Local Workspaces and GitHub repository search.
 */
@Composable
internal fun ProjectsSearchScopeStrip(
    selectedScope: ProjectsSearchScope,
    localMatchCount: Int,
    onScopeSelected: (ProjectsSearchScope) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(colors.innerCardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, colors.innerCardShape)
            .padding(4.dp)
            .testTag("projects_search_scope_strip"),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SearchScopePill(
            label = if (localMatchCount > 0) {
                "${stringResource(R.string.projects_search_scope_local)} ($localMatchCount)"
            } else {
                stringResource(R.string.projects_search_scope_local)
            },
            selected = selectedScope == ProjectsSearchScope.LOCAL,
            showGitIcon = false,
            onClick = { onScopeSelected(ProjectsSearchScope.LOCAL) },
            testTag = "projects_search_scope_local",
            modifier = Modifier.weight(1f)
        )
        SearchScopePill(
            label = stringResource(R.string.projects_search_scope_github),
            selected = selectedScope == ProjectsSearchScope.GITHUB,
            showGitIcon = true,
            onClick = { onScopeSelected(ProjectsSearchScope.GITHUB) },
            testTag = "projects_search_scope_github",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SearchScopePill(
    label: String,
    selected: Boolean,
    showGitIcon: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) colors.surfaceElevated else colors.surface)
            .border(
                width = 1.dp,
                color = if (selected) colors.hairlineStrong else colors.surface,
                shape = RoundedCornerShape(9.dp)
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            RedDotIndicator(size = 6.dp)
            Spacer(modifier = Modifier.width(6.dp))
        } else if (showGitIcon) {
            Icon(
                imageVector = CodeveanIcons.GitBranch,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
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

/**
 * 1-tap bridge shown inside Local workspace search results so users who type a GitHub repo query
 * while in Local mode can pivot directly to GitHub search.
 */
@Composable
internal fun SwitchToGitHubSearchCard(
    query: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clip(colors.cardShape)
            .background(colors.surface)
            .border(1.dp, colors.redDot.copy(alpha = 0.42f), colors.cardShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("projects_search_switch_to_github_cta"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = CodeveanIcons.GitBranch,
            contentDescription = null,
            tint = colors.redDot,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = stringResource(R.string.projects_search_switch_to_github, query.trim()),
            style = MaterialTheme.typography.labelLarge,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.redDot,
            modifier = Modifier.size(18.dp)
        )
    }
}

/**
 * Full-screen Projects Home GitHub search results view showing matching connected GitHub repos
 * plus live global public GitHub search results with sort/language filters and 1-tap clone.
 */
@Composable
internal fun ProjectsHomeGitHubSearchContent(
    uiState: ProjectsUiState,
    bottomPadding: Dp,
    onLanguageFilterChanged: (String?) -> Unit,
    onSortChanged: (GitHubSearchSort) -> Unit,
    onRetry: () -> Unit,
    onSelectAuthorizedRepo: (AuthorizedGitHubRepo) -> Unit,
    onQuickCloneAuthorizedRepo: (AuthorizedGitHubRepo) -> Unit,
    onTogglePinAuthorizedRepo: (AuthorizedGitHubRepo) -> Unit = {},
    onSelectPublicRepo: (GitHubRepoDto) -> Unit,
    onQuickClonePublicRepo: (GitHubRepoDto) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val trimmedQuery = uiState.searchQuery.trim()
    val authorizedMatches = uiState.filteredAuthorizedReposForHomeSearch
    val authorizedSlugs = remember(authorizedMatches) {
        authorizedMatches.map { it.slug.lowercase() }.toSet()
    }
    val publicResults = remember(uiState.homeGitHubResults, authorizedSlugs) {
        uiState.homeGitHubResults.filterNot { it.fullName.lowercase() in authorizedSlugs }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("projects_home_github_search_list"),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 8.dp,
            bottom = bottomPadding + 20.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "home_github_filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GitHubSearchSort.entries.forEach { sortOption ->
                        val selected = uiState.homeGitHubSort == sortOption
                        HomeFilterChip(
                            label = sortOption.label,
                            selected = selected,
                            onClick = { onSortChanged(sortOption) },
                            testTag = "projects_home_github_sort_${sortOption.name.lowercase()}"
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HOME_GITHUB_LANGUAGE_FILTERS.forEach { (label, filterValue) ->
                        val selected = uiState.homeGitHubLanguageFilter == filterValue
                        HomeFilterChip(
                            label = label,
                            selected = selected,
                            onClick = { onLanguageFilterChanged(filterValue) },
                            testTag = "projects_home_github_lang_${label.lowercase()}"
                        )
                    }
                }
            }
        }

        if (authorizedMatches.isNotEmpty()) {
            item(key = "home_github_your_repos_header") {
                CodeveanIndexHeader(
                    index = "01",
                    title = stringResource(R.string.projects_search_github_your_repos_section),
                    trailing = {
                        CodeveanStatusBadge(
                            label = "${authorizedMatches.size} CONNECTED",
                            state = CodeveanStatusGlyph.ACTIVE,
                            accentColor = colors.success
                        )
                    },
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            items(
                items = authorizedMatches,
                key = { "auth_${it.slug}" }
            ) { repo ->
                val isPinned = uiState.account.profilePinnedRepos.any {
                    it.equals(repo.slug, ignoreCase = true)
                }
                HomeAuthorizedRepoCard(
                    repo = repo,
                    isPinnedToProfile = isPinned,
                    onTogglePin = { onTogglePinAuthorizedRepo(repo) },
                    onOpenInCloneSheet = { onSelectAuthorizedRepo(repo) },
                    onQuickClone = { onQuickCloneAuthorizedRepo(repo) }
                )
            }
        }

        val hideRedundantPublicEmpty = trimmedQuery.length >= 2 &&
            !uiState.isSearchingHomeGitHub &&
            uiState.homeGitHubSearchError == null &&
            publicResults.isEmpty() &&
            authorizedMatches.isNotEmpty()

        if (!hideRedundantPublicEmpty) {
            item(key = "home_github_all_repos_header") {
                val sectionIndex = if (authorizedMatches.isNotEmpty()) "02" else "01"
                CodeveanIndexHeader(
                    index = sectionIndex,
                    title = stringResource(R.string.projects_search_github_all_repos_section),
                    trailing = {
                        if (uiState.isSearchingHomeGitHub) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = colors.redDot
                            )
                        } else if (publicResults.isNotEmpty()) {
                            CodeveanStatusBadge(
                                label = "${publicResults.size} REPOS",
                                state = CodeveanStatusGlyph.ACTIVE,
                                accentColor = colors.ink
                            )
                        }
                    },
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }

        when {
            trimmedQuery.length < 2 -> {
                item(key = "home_github_prompt_hint") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(colors.cardShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, colors.cardShape)
                            .padding(18.dp)
                            .testTag("projects_home_github_hint_card"),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = colors.redDot,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.projects_search_github_hint_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            }

            uiState.homeGitHubSearchError != null -> {
                item(key = "home_github_error") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(colors.cardShape)
                            .background(colors.surface)
                            .border(1.dp, colors.error.copy(alpha = 0.45f), colors.cardShape)
                            .padding(16.dp)
                            .testTag("projects_home_github_error_card"),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = uiState.homeGitHubSearchError,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary
                        )
                        SecondaryPillButton(
                            text = stringResource(R.string.projects_error_retry),
                            onClick = onRetry,
                            testTag = "projects_home_github_retry_button"
                        )
                    }
                }
            }

            uiState.isSearchingHomeGitHub && publicResults.isEmpty() -> {
                item(key = "home_github_loading") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(colors.cardShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, colors.cardShape)
                            .padding(18.dp)
                            .testTag("projects_home_github_loading"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.redDot
                        )
                        Text(
                            text = stringResource(R.string.projects_search_github_searching),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted
                        )
                    }
                }
            }

            publicResults.isEmpty() && authorizedMatches.isEmpty() -> {
                item(key = "home_github_empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(colors.cardShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, colors.cardShape)
                            .padding(18.dp)
                            .testTag("projects_home_github_empty"),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.projects_search_github_empty_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary
                        )
                    }
                }
            }

            else -> {
                items(
                    items = publicResults,
                    key = { "gh_${it.fullName}" }
                ) { repo ->
                    HomePublicGitHubRepoCard(
                        repo = repo,
                        onOpenInCloneSheet = { onSelectPublicRepo(repo) },
                        onQuickClone = { onQuickClonePublicRepo(repo) }
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 36.dp)
            .clip(CircleShape)
            .background(if (selected) colors.surfaceElevated else colors.surface)
            .border(
                width = 1.dp,
                color = if (selected) colors.redDot.copy(alpha = 0.65f) else colors.hairline,
                shape = CircleShape
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (selected) colors.textPrimary else colors.textMuted,
            maxLines = 1
        )
    }
}

@Composable
private fun HomeAuthorizedRepoCard(
    repo: AuthorizedGitHubRepo,
    isPinnedToProfile: Boolean,
    onTogglePin: () -> Unit,
    onOpenInCloneSheet: () -> Unit,
    onQuickClone: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(colors.cardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, colors.cardShape)
            .clickable(role = Role.Button, onClick = onOpenInCloneSheet)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("projects_home_auth_repo_${repo.slug}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = repo.slug,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${repo.template.label} · ${repo.defaultBranch}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onTogglePin,
            modifier = Modifier
                .size(44.dp)
                .testTag("projects_home_auth_repo_pin_${repo.slug}")
        ) {
            Icon(
                imageVector = if (isPinnedToProfile) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                contentDescription = stringResource(
                    if (isPinnedToProfile) R.string.projects_unpin_from_profile else R.string.projects_pin_to_profile
                ),
                tint = if (isPinnedToProfile) colors.redDot else colors.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
        HomeRepoClonePill(
            onClick = onQuickClone,
            testTag = "projects_home_auth_repo_clone_${repo.slug}"
        )
    }
}

@Composable
private fun HomePublicGitHubRepoCard(
    repo: GitHubRepoDto,
    onOpenInCloneSheet: () -> Unit,
    onQuickClone: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(colors.cardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, colors.cardShape)
            .clickable(role = Role.Button, onClick = onOpenInCloneSheet)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("projects_home_github_repo_${repo.fullName}"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = repo.fullName,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            HomeRepoClonePill(
                onClick = onQuickClone,
                testTag = "projects_home_github_clone_${repo.fullName}"
            )
        }

        val metadata = buildList {
            repo.language?.takeIf { it.isNotBlank() }?.let { add(it) }
            add("★ ${formatGitHubStars(repo.stargazersCount)}")
            if (repo.size > 0) add(formatGitHubRepoSize(repo.size))
            repo.defaultBranch.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString(" · ")

        Text(
            text = metadata,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = RobotoMonoFontFamily),
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HomeRepoClonePill(
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairlineStrong, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(R.string.projects_search_github_clone_cta),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary
        )
    }
}
