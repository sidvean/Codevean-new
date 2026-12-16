package com.sidvean.codevean.feature.projects

import com.sidvean.codevean.core.data.auth.AuthMode
import com.sidvean.codevean.core.data.auth.AuthProvider
import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.core.data.auth.GitHubTokenSource
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import java.io.File
import java.net.URI
import java.util.Locale

/**
 * Source of a Codevean workspace.
 */
enum class ProjectSource {
    LOCAL,
    GITHUB
}

/**
 * Available language templates for creating a new local project.
 */
enum class LanguageTemplate(
    val label: String,
    val creationHelperText: String,
    val defaultBranch: String = "main"
) {
    KOTLIN_ANDROID(
        label = "Kotlin Android",
        creationHelperText = "MainScreen.kt, build.gradle.kts, README.md"
    ),
    C(
        label = "C",
        creationHelperText = "main.c, README.md"
    ),
    CPP(
        label = "C++",
        creationHelperText = "main.cpp, README.md"
    ),
    PYTHON(
        label = "Python",
        creationHelperText = "main.py, README.md"
    ),
    JAVA(
        label = "Java",
        creationHelperText = "Main.java, README.md"
    ),
    SQL(
        label = "SQL",
        creationHelperText = "lab.sql"
    ),
    WEB(
        label = "Web",
        creationHelperText = "index.html, style.css, app.js"
    );

    companion object {
        fun fromId(id: String): LanguageTemplate =
            entries.firstOrNull { it.name.equals(id, ignoreCase = true) } ?: KOTLIN_ANDROID
    }
}

/**
 * Minimal Git status badge indicator shown on workspace rows.
 */
enum class GitStatusBadge(val symbol: String) {
    MODIFIED("M"),
    UNTRACKED("U"),
    ADDED("A");

    companion object {
        fun fromSymbol(symbol: String?): GitStatusBadge? =
            symbol?.let { raw -> entries.firstOrNull { it.symbol.equals(raw, ignoreCase = true) } }
    }
}

/**
 * Domain model representing a local or cloned Codevean workspace stored in Room and on disk.
 */
data class WorkspaceProject(
    val id: String,
    val name: String,
    val template: LanguageTemplate,
    val source: ProjectSource,
    val branch: String,
    val remoteSlug: String? = null,
    val workspacePath: String,
    val createdAt: Long = 0L,
    val lastOpenedAt: Long = 0L,
    val lastOpenedLabel: String,
    val isOfflineReady: Boolean = true,
    val gitBadge: GitStatusBadge? = null
) {
    val recentSubtitle: String
        get() = "${template.label} · $branch · $lastOpenedLabel"

    val workspaceSubtitle: String
        get() = when (source) {
            ProjectSource.GITHUB -> {
                if (!remoteSlug.isNullOrBlank()) {
                    "GitHub · $remoteSlug"
                } else {
                    "GitHub · $lastOpenedLabel"
                }
            }
            ProjectSource.LOCAL -> "Local · ${template.label} · $lastOpenedLabel"
        }
}

/**
 * Authorized GitHub repository preview descriptor for CloneRepoSheet.
 */
data class AuthorizedGitHubRepo(
    val displaySlug: String,
    val slug: String,
    val defaultBranch: String,
    val branches: List<String>,
    val defaultDirectoryName: String,
    val template: LanguageTemplate,
    val language: String? = null
)

/**
 * Account and connected services state displayed in Screen 16 (Account & connections).
 */
data class AccountConnectionsState(
    val authMode: AuthMode = AuthMode.Offline,
    val isSignedIn: Boolean = false,
    val primaryProvider: AuthProvider? = null,
    val linkedProviders: Set<AuthProvider> = emptySet(),
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val accountEmail: String = "Offline local workspace",
    val isGitHubConnected: Boolean = false,
    val gitHubHandle: String = "Not connected",
    val gitHubTokenSource: GitHubTokenSource = GitHubTokenSource.NONE,
    val gitHubHealth: GitHubConnectionHealth = GitHubConnectionHealth.DISCONNECTED,
    val gitHubScopes: Set<String> = emptySet(),
    val pendingCollisionEmail: String? = null,
    val authorizedRepos: List<AuthorizedGitHubRepo> = emptyList(),
    val byokKeystoreActive: Boolean = true,
    val hasStoredApiKey: Boolean = false,
    val byokProviderSummary: String = "No API key set",
    val gitAuthorName: String = "",
    val gitAuthorEmail: String = "",
    val isAuthBusy: Boolean = false,
    val isFirebaseAvailable: Boolean = false,
    val authErrorMessage: String? = null,
    val gitHubDisplayName: String? = null,
    val gitHubAvatarUrl: String? = null,
    val signedInGitHubUsername: String? = null,
    val customAvatarPath: String = "",
    val customAvatarUpdatedAtMs: Long = 0L,
    val customDisplayName: String = "",
    val customHandle: String = "",
    val profileBio: String = "",
    val profileLanguages: Set<String> = emptySet(),
    val profilePinnedRepos: Set<String> = emptySet()
) {
    /** Local custom avatar path if the file currently exists on disk, else null. */
    val resolvedCustomAvatarPath: String?
        get() = customAvatarPath.trim()
            .takeIf { it.isNotEmpty() && File(it).isFile }

    val hasCustomAvatar: Boolean
        get() = resolvedCustomAvatarPath != null

    /** Remote GitHub avatar URL fallback (prefers live GitHub API avatar, then Firebase Auth avatar). */
    val resolvedRemoteAvatarUrl: String?
        get() = gitHubAvatarUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: avatarUrl?.trim()?.takeIf { it.isNotEmpty() }

    /** Best GitHub-provided display name before applying local overrides. */
    val fallbackGitHubDisplayName: String?
        get() = gitHubDisplayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: displayName?.trim()?.takeIf { it.isNotEmpty() }

    /** Normalized GitHub @handle when connected, else null. */
    val fallbackGitHubHandle: String?
        get() = gitHubHandle.trim().takeIf { it.startsWith("@") && it.length > 1 }

    /** Authenticated GitHub username (without @) when connected, else null. */
    val effectiveGitHubUsername: String?
        get() = if (isGitHubConnected || isSignedIn) {
            signedInGitHubUsername?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }
                ?: fallbackGitHubHandle?.removePrefix("@")
        } else {
            null
        }

    /** True only when the currently connected GitHub account belongs to @sidvean. */
    val isFounderAccount: Boolean
        get() = com.sidvean.codevean.feature.profile.ProfileIdentityPolicy.isFounderAccount(
            effectiveGitHubUsername
        )

    /** Effective display name: custom local name -> GitHub name -> GitHub username -> fallback. */
    val resolvedDisplayName: String
        get() = customDisplayName.trim().takeIf { it.isNotEmpty() }
            ?: fallbackGitHubDisplayName
            ?: fallbackGitHubHandle?.removePrefix("@")
            ?: "Local Builder"

    /** Effective @handle: custom local handle -> GitHub @username -> @local. */
    val resolvedHandle: String
        get() = customHandle.trim()
            .removePrefix("@")
            .takeIf { it.isNotEmpty() }
            ?.let { "@$it" }
            ?: fallbackGitHubHandle
            ?: "@local"

    /** Whether top-bar avatar should render photo/monogram instead of the generic person outline icon. */
    val shouldShowPersonalizedAvatar: Boolean
        get() = hasCustomAvatar ||
            resolvedRemoteAvatarUrl != null ||
            isSignedIn ||
            isGitHubConnected ||
            customDisplayName.isNotBlank() ||
            customHandle.isNotBlank()

    /** Primary stack label for the Activity Snapshot pill. */
    val primaryStackLabel: String
        get() = PROFILE_STACK_OPTIONS.firstOrNull { it in profileLanguages }
            ?: profileLanguages.firstOrNull()
            ?: "Not set"

    companion object {
        val PROFILE_STACK_OPTIONS: List<String> = listOf("C", "Python", "Kotlin", "JS/Web", "Git")
    }
}

enum class GitHubSearchMode {
    MY_REPOS,
    ALL_GITHUB
}

enum class ProjectsSearchScope {
    LOCAL,
    GITHUB
}

enum class GitHubSearchSort(val apiValue: String, val label: String) {
    STARS(apiValue = "stars", label = "★ Stars"),
    UPDATED(apiValue = "updated", label = "Updated"),
    BEST_MATCH(apiValue = "", label = "Best match")
}

/**
 * Active modal bottom sheet for Screens 16–18.
 */
sealed interface ProjectsSheetState {
    data object None : ProjectsSheetState

    data object AccountConnections : ProjectsSheetState

    data class CreateLocalProject(
        val selectedTemplate: LanguageTemplate = LanguageTemplate.KOTLIN_ANDROID,
        val projectName: String = "",
        val workspacePath: String = "",
        val validationError: String? = null,
        val isCreating: Boolean = false
    ) : ProjectsSheetState

    data class CloneGitHubRepo(
        val repositoryInput: String = "",
        val selectedBranch: String = "main",
        val availableBranches: List<String> = listOf("main", "develop"),
        val workspacePath: String = "",
        val validationError: String? = null,
        val infoMessage: String? = null,
        val isCloning: Boolean = false,
        val searchMode: GitHubSearchMode = GitHubSearchMode.ALL_GITHUB,
        val globalQuery: String = "",
        val selectedLanguageFilter: String? = null,
        val selectedSort: GitHubSearchSort = GitHubSearchSort.STARS,
        val isSearchingGlobal: Boolean = false,
        val globalResults: List<GitHubRepoDto> = emptyList(),
        val globalSearchError: String? = null
    ) : ProjectsSheetState
}

/**
 * Explicit Loading / Empty / Content / Error states for the Projects Hub.
 */
sealed interface ProjectsLoadState {
    data object Loading : ProjectsLoadState
    data object Empty : ProjectsLoadState
    data class Error(val message: String) : ProjectsLoadState
    data class Content(
        val recentProject: WorkspaceProject?,
        val workspaces: List<WorkspaceProject>
    ) : ProjectsLoadState
}

/**
 * Single immutable UI state for the Projects feature (UDF).
 */
data class ProjectsUiState(
    val loadState: ProjectsLoadState = ProjectsLoadState.Loading,
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val searchScope: ProjectsSearchScope = ProjectsSearchScope.LOCAL,
    val homeGitHubLanguageFilter: String? = null,
    val homeGitHubSort: GitHubSearchSort = GitHubSearchSort.STARS,
    val isSearchingHomeGitHub: Boolean = false,
    val homeGitHubResults: List<GitHubRepoDto> = emptyList(),
    val homeGitHubSearchError: String? = null,
    val activeWorkspaceId: String? = null,
    val account: AccountConnectionsState = AccountConnectionsState(),
    val activeSheet: ProjectsSheetState = ProjectsSheetState.None,
    val pendingDeleteProject: WorkspaceProject? = null,
    val pendingExportProject: WorkspaceProject? = null,
    val pendingPublishProject: WorkspaceProject? = null,
    val isPublishingProject: Boolean = false,
    val pendingOpenWorkspaceId: String? = null,
    val isCreatingOnboardingStarter: Boolean = false,
    val snackbarMessage: String? = null
) {
    val activeWorkspaceName: String
        get() {
            val content = loadState as? ProjectsLoadState.Content ?: return "No workspace selected"
            return content.workspaces.firstOrNull { it.id == activeWorkspaceId }?.name
                ?: content.recentProject?.name
                ?: "No workspace selected"
        }

    val filteredWorkspaces: List<WorkspaceProject>
        get() {
            val content = loadState as? ProjectsLoadState.Content ?: return emptyList()
            val query = searchQuery.trim()
            if (query.isEmpty()) return content.workspaces
            return content.workspaces.filter { project ->
                project.name.contains(query, ignoreCase = true) ||
                    project.template.label.contains(query, ignoreCase = true) ||
                    project.branch.contains(query, ignoreCase = true) ||
                    (project.remoteSlug?.contains(query, ignoreCase = true) == true)
            }
        }

    val filteredAuthorizedReposForHomeSearch: List<AuthorizedGitHubRepo>
        get() {
            if (!account.isGitHubConnected || account.authorizedRepos.isEmpty()) return emptyList()
            val query = searchQuery.trim()
            val filtered = filterAuthorizedRepos(
                repos = account.authorizedRepos,
                query = query,
                languageFilter = homeGitHubLanguageFilter
            )
            return if (query.isEmpty() && homeGitHubLanguageFilter.isNullOrBlank()) {
                filtered.take(6)
            } else {
                filtered
            }
        }
}

sealed interface GitHubUrlValidationResult {
    data class Valid(val owner: String, val repo: String) : GitHubUrlValidationResult {
        val slug: String get() = "$owner/$repo"
    }

    data class Invalid(val reason: String) : GitHubUrlValidationResult
}

fun filterAuthorizedRepos(
    repos: List<AuthorizedGitHubRepo>,
    query: String,
    languageFilter: String? = null
): List<AuthorizedGitHubRepo> {
    val cleaned = query.trim()
    val cleanedLang = languageFilter?.trim()?.takeIf { it.isNotEmpty() }
    return repos.filter { repo ->
        val matchesQuery = cleaned.isEmpty() ||
            repo.slug.contains(cleaned, ignoreCase = true) ||
            repo.defaultDirectoryName.contains(cleaned, ignoreCase = true) ||
            repo.defaultBranch.contains(cleaned, ignoreCase = true)
        val matchesLanguage = cleanedLang == null || matchesAuthorizedRepoLanguage(repo, cleanedLang)
        matchesQuery && matchesLanguage
    }
}

private fun matchesAuthorizedRepoLanguage(
    repo: AuthorizedGitHubRepo,
    languageFilter: String
): Boolean {
    val repoLang = repo.language?.trim()
    if (!repoLang.isNullOrEmpty()) {
        return repoLang.equals(languageFilter, ignoreCase = true)
    }
    return when (languageFilter.lowercase(Locale.US)) {
        "kotlin" -> repo.template == LanguageTemplate.KOTLIN_ANDROID
        "python" -> repo.template == LanguageTemplate.PYTHON
        "c" -> repo.template == LanguageTemplate.C
        "c++", "cpp" -> repo.template == LanguageTemplate.CPP
        "java" -> repo.template == LanguageTemplate.JAVA
        "sql" -> repo.template == LanguageTemplate.SQL
        "javascript", "typescript", "html", "css", "web" -> repo.template == LanguageTemplate.WEB
        else -> false
    }
}

fun formatGitHubStars(count: Int): String = when {
    count >= 999_500 -> {
        val formatted = String.format(Locale.US, "%.1f", count / 1_000_000.0)
        if (formatted.endsWith(".0")) "${formatted.dropLast(2)}m" else "${formatted}m"
    }
    count >= 100_000 -> "${count / 1_000}k"
    count >= 1_000 -> {
        val formatted = String.format(Locale.US, "%.1f", count / 1_000.0)
        if (formatted.endsWith(".0")) "${formatted.dropLast(2)}k" else "${formatted}k"
    }
    else -> count.coerceAtLeast(0).toString()
}

fun formatGitHubRepoSize(sizeKb: Int): String = when {
    sizeKb <= 0 -> "—"
    sizeKb >= 1_024 * 1_024 -> String.format(Locale.US, "%.1f GB", sizeKb / (1024.0 * 1024.0))
    sizeKb >= 100 * 1_024 -> "${sizeKb / 1024} MB"
    sizeKb >= 1_024 -> String.format(Locale.US, "%.1f MB", sizeKb / 1024.0)
    else -> "$sizeKb KB"
}

/**
 * Validates a GitHub repository URL (`https://github.com/owner/repo[.git]`, `github.com/owner/repo`)
 * or `owner/repo` slug, stripping trailing `/` before case-insensitive `.git` and rejecting `.` / `..`.
 */
fun validateGitHubRepoInput(rawInput: String): GitHubUrlValidationResult {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) {
        return GitHubUrlValidationResult.Invalid("Enter a GitHub repository URL or owner/repo.")
    }

    val ownerPattern = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})$")
    val repoPattern = Regex("^[A-Za-z0-9._-]{1,100}$")
    val gitSuffixRegex = Regex("(?i)\\.git$")

    fun validateOwnerAndRepo(owner: String, rawRepo: String): GitHubUrlValidationResult {
        val repo = rawRepo.trim().replace(gitSuffixRegex, "")
        if (owner == "." || owner == ".." || repo == "." || repo == ".." || repo.isEmpty()) {
            return GitHubUrlValidationResult.Invalid("Repository owner or name cannot be '.' or '..'.")
        }
        if (!ownerPattern.matches(owner) || !repoPattern.matches(repo)) {
            return GitHubUrlValidationResult.Invalid("Repository owner or name contains unsupported characters.")
        }
        return GitHubUrlValidationResult.Valid(owner = owner, repo = repo)
    }

    val normalizedForUrl = if (
        trimmed.startsWith("github.com/", ignoreCase = true) ||
        trimmed.startsWith("www.github.com/", ignoreCase = true)
    ) {
        "https://$trimmed"
    } else {
        trimmed
    }

    if (normalizedForUrl.startsWith("http://", ignoreCase = true) ||
        normalizedForUrl.startsWith("https://", ignoreCase = true)
    ) {
        val uri = runCatching { URI(normalizedForUrl) }.getOrNull()
            ?: return GitHubUrlValidationResult.Invalid("Enter a valid https://github.com/owner/repo URL.")
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return GitHubUrlValidationResult.Invalid("Use an HTTPS GitHub URL (https://github.com/owner/repo).")
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host != "github.com" && host != "www.github.com") {
            return GitHubUrlValidationResult.Invalid("Only github.com repository URLs are supported.")
        }
        val cleanPath = (uri.rawPath ?: uri.path ?: "")
            .trim('/')
            .replace(gitSuffixRegex, "")
            .trim('/')
        val segments = cleanPath.split('/').filter { it.isNotEmpty() }
        if (segments.size != 2) {
            return GitHubUrlValidationResult.Invalid("URL must point to a repository: https://github.com/owner/repo.")
        }
        return validateOwnerAndRepo(segments[0], segments[1])
    }

    val normalizedSlug = trimmed
        .replace(Regex("\\s*/\\s*"), "/")
        .trim('/')
        .replace(gitSuffixRegex, "")
        .trim('/')

    val parts = normalizedSlug.split('/').filter { it.isNotEmpty() }
    if (parts.size != 2) {
        return GitHubUrlValidationResult.Invalid("Use owner/repo or https://github.com/owner/repo.")
    }
    return validateOwnerAndRepo(parts[0], parts[1])
}
