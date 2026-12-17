package com.sidvean.codevean.feature.tools

import com.sidvean.codevean.core.data.local.IssueDao
import com.sidvean.codevean.core.data.local.IssueEntity
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubIssueDto
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Coordinates Screen 12 (Issues & milestones): Room-backed local checklist observation/mutations
 * and two-way GitHub Issues syncing/toggling when linked to a repository.
 */
internal class ToolsIssuesCoordinator(
    private val scope: CoroutineScope,
    private val uiState: MutableStateFlow<ToolsUiState>,
    private val issueDao: IssueDao,
    private val gitHubApiClient: GitHubApiClient,
    private val secretVault: SecretVault,
    private val parseActiveOwnerRepo: () -> Pair<String, String>?
) {
    private var gitHubIssuesJob: Job? = null
    private var issuesObserverJob: Job? = null
    private var issueSubmitJob: Job? = null
    private val issueActionJobs: MutableMap<String, Job> = mutableMapOf()
    private var latestLocalRoomIssues: List<ProjectIssueItem> = emptyList()

    fun cancelWorkspaceJobs() {
        gitHubIssuesJob?.cancel()
        gitHubIssuesJob = null
        issuesObserverJob?.cancel()
        issuesObserverJob = null
        issueSubmitJob?.cancel()
        issueSubmitJob = null
        issueActionJobs.values.forEach { it.cancel() }
        issueActionJobs.clear()
        latestLocalRoomIssues = emptyList()
    }

    fun currentLocalRoomIssues(): List<ProjectIssueItem> = latestLocalRoomIssues

    fun observeProjectIssues(projectId: String) {
        issuesObserverJob?.cancel()
        issuesObserverJob = scope.launch {
            issueDao.observeByProject(projectId).collect { entities ->
                if (uiState.value.activeProject?.id != projectId) return@collect
                val mapped = entities.map { entity ->
                    ProjectIssueItem(
                        id = entity.id,
                        projectId = entity.projectId,
                        title = entity.title,
                        filePath = entity.filePath,
                        lineNumber = entity.lineNumber,
                        milestone = entity.milestone?.takeIf { it.isNotBlank() }
                            ?: ToolsUiState.DEFAULT_MILESTONE_TITLE,
                        isDone = entity.isDone,
                        updatedAt = entity.updatedAt,
                        isRemoteGitHubIssue = false
                    )
                }
                latestLocalRoomIssues = mapped
                uiState.update { state ->
                    if (state.activeProject?.id != projectId) return@update state
                    if (state.isShowingGitHubIssues) state else state.copy(issues = mapped)
                }
            }
        }
    }

    fun selectIssueFilter(filter: IssueFilter) {
        uiState.update { it.copy(issueFilter = filter) }
    }

    fun openAddIssueSheet() {
        val defaultFile = uiState.value.workspaceFiles.firstOrNull().orEmpty()
        uiState.update {
            it.copy(
                isAddIssueSheetVisible = true,
                addIssueError = null,
                newIssueTitle = "",
                newIssueFilePath = defaultFile,
                newIssueLineNumber = "1",
                newIssueMilestone = ToolsUiState.DEFAULT_MILESTONE_TITLE
            )
        }
    }

    fun dismissAddIssueSheet() {
        if (uiState.value.isSubmittingIssue) return
        uiState.update { it.copy(isAddIssueSheetVisible = false, addIssueError = null) }
    }

    fun onNewIssueTitleChanged(title: String) {
        uiState.update { it.copy(newIssueTitle = title, addIssueError = null) }
    }

    fun onNewIssueFilePathChanged(path: String) {
        uiState.update { it.copy(newIssueFilePath = path) }
    }

    fun onNewIssueLineNumberChanged(line: String) {
        val digitsOnly = line.filter { it.isDigit() }.take(6)
        uiState.update { it.copy(newIssueLineNumber = digitsOnly) }
    }

    fun onNewIssueMilestoneChanged(milestone: String) {
        uiState.update { it.copy(newIssueMilestone = milestone) }
    }

    fun refreshGitHubIssues() {
        val project = uiState.value.activeProject ?: return
        val slugParts = parseActiveOwnerRepo()
        if (slugParts == null || !secretVault.hasGitHubToken()) {
            uiState.update {
                it.copy(
                    isSyncingIssues = false,
                    isShowingGitHubIssues = false,
                    issuesSyncError = null,
                    issues = latestLocalRoomIssues
                )
            }
            return
        }
        val (owner, repo) = slugParts
        gitHubIssuesJob?.cancel()
        gitHubIssuesJob = scope.launch {
            uiState.update {
                it.copy(
                    isSyncingIssues = true,
                    issuesSyncError = null
                )
            }
            gitHubApiClient.listIssues(owner = owner, repo = repo, state = "all", perPage = 100)
                .onSuccess { remoteIssues ->
                    val mapped = remoteIssues.map { dto -> dto.toProjectIssueItem(project.id) }
                    uiState.update { state ->
                        if (state.activeProject?.id != project.id) return@update state
                        state.copy(
                            issues = mapped,
                            isSyncingIssues = false,
                            isShowingGitHubIssues = true,
                            issuesSyncError = null
                        )
                    }
                }
                .onFailure { err ->
                    val msg = (err as? GitHubApiException)?.userMessage
                        ?: err.message
                        ?: "Could not sync GitHub Issues. Showing local checklist."
                    uiState.update { state ->
                        if (state.activeProject?.id != project.id) return@update state
                        state.copy(
                            isSyncingIssues = false,
                            isShowingGitHubIssues = false,
                            issues = latestLocalRoomIssues,
                            issuesSyncError = msg
                        )
                    }
                }
        }
    }

    private fun GitHubIssueDto.toProjectIssueItem(
        projectId: String,
        fallbackMilestone: String? = null
    ): ProjectIssueItem {
        val (parsedPath, parsedLine) = parseFileReferenceFromIssueBody(body)
        val parsedMilestone = parseMilestoneFromIssueBody(body)
        return ProjectIssueItem(
            id = "gh_issue_$number",
            projectId = projectId,
            title = title,
            filePath = parsedPath,
            lineNumber = parsedLine,
            milestone = milestone?.title?.takeIf { it.isNotBlank() }
                ?: parsedMilestone
                ?: fallbackMilestone?.takeIf { it.isNotBlank() }
                ?: ToolsUiState.DEFAULT_MILESTONE_TITLE,
            isDone = state.equals("closed", ignoreCase = true),
            updatedAt = System.currentTimeMillis(),
            remoteNumber = number,
            remoteHtmlUrl = htmlUrl,
            isRemoteGitHubIssue = true
        )
    }

    fun submitNewIssue() {
        val state = uiState.value
        if (state.isSubmittingIssue || issueSubmitJob?.isActive == true) return
        val projectId = state.activeProject?.id ?: return
        val title = state.newIssueTitle.trim()
        if (title.isEmpty()) {
            uiState.update {
                it.copy(
                    addIssueError = "Enter an issue title first.",
                    statusMessage = "Enter an issue title first."
                )
            }
            return
        }
        val filePath = state.newIssueFilePath.trim().ifEmpty { null }
        val lineNumber = state.newIssueLineNumber.trim().toIntOrNull()?.takeIf { it > 0 }
        val milestone = state.newIssueMilestone.trim().ifEmpty { ToolsUiState.DEFAULT_MILESTONE_TITLE }
        val now = System.currentTimeMillis()
        val slugParts = parseActiveOwnerRepo()

        if (slugParts != null && secretVault.hasGitHubToken()) {
            val (owner, repo) = slugParts
            val issueBody = buildString {
                if (filePath != null) {
                    append("File: ")
                    append(filePath)
                    if (lineNumber != null) {
                        append(":")
                        append(lineNumber)
                    }
                    append("\n")
                }
                if (milestone.isNotBlank()) {
                    append("Milestone: ")
                    append(milestone)
                }
            }.trim()

            issueSubmitJob = scope.launch {
                uiState.update { current ->
                    if (current.activeProject?.id != projectId) return@update current
                    current.copy(
                        isSubmittingIssue = true,
                        isSyncingIssues = true,
                        issuesSyncError = null,
                        addIssueError = null
                    )
                }
                try {
                    gitHubApiClient.createIssue(
                        owner = owner,
                        repo = repo,
                        title = title,
                        body = issueBody
                    ).onSuccess { created ->
                        val mapped = created.toProjectIssueItem(
                            projectId = projectId,
                            fallbackMilestone = milestone
                        )
                        uiState.update { current ->
                            if (current.activeProject?.id != projectId) return@update current
                            current.copy(
                                issues = listOf(mapped) + current.issues.filterNot { it.id == mapped.id },
                                isSubmittingIssue = false,
                                isSyncingIssues = false,
                                isShowingGitHubIssues = true,
                                isAddIssueSheetVisible = false,
                                addIssueError = null,
                                newIssueTitle = "",
                                statusMessage = "Created GitHub issue #${created.number} on $owner/$repo."
                            )
                        }
                    }.onFailure { err ->
                        val msg = (err as? GitHubApiException)?.userMessage
                            ?: err.message
                            ?: "Could not create GitHub issue."
                        uiState.update { current ->
                            if (current.activeProject?.id != projectId) return@update current
                            current.copy(
                                isSubmittingIssue = false,
                                isSyncingIssues = false,
                                issuesSyncError = msg,
                                addIssueError = msg,
                                statusMessage = msg
                            )
                        }
                    }
                } finally {
                    uiState.update { current ->
                        if (current.activeProject?.id != projectId) return@update current
                        current.copy(isSubmittingIssue = false)
                    }
                }
            }
            return
        }

        issueSubmitJob = scope.launch {
            uiState.update { current ->
                if (current.activeProject?.id != projectId) return@update current
                current.copy(isSubmittingIssue = true, addIssueError = null)
            }
            try {
                suspendRunCatching {
                    issueDao.insert(
                        IssueEntity(
                            id = "issue_${UUID.randomUUID()}",
                            projectId = projectId,
                            title = title,
                            filePath = filePath,
                            lineNumber = lineNumber,
                            milestone = milestone,
                            isDone = false,
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                }.onSuccess {
                    uiState.update { current ->
                        if (current.activeProject?.id != projectId) return@update current
                        current.copy(
                            isSubmittingIssue = false,
                            isAddIssueSheetVisible = false,
                            addIssueError = null,
                            newIssueTitle = "",
                            statusMessage = "Saved issue to local Room checklist."
                        )
                    }
                }.onFailure { err ->
                    val msg = err.message ?: "Could not save issue."
                    uiState.update { current ->
                        if (current.activeProject?.id != projectId) return@update current
                        current.copy(
                            isSubmittingIssue = false,
                            addIssueError = msg,
                            statusMessage = msg
                        )
                    }
                }
            } finally {
                uiState.update { current ->
                    if (current.activeProject?.id != projectId) return@update current
                    current.copy(isSubmittingIssue = false)
                }
            }
        }
    }

    fun toggleIssueDone(issue: ProjectIssueItem) {
        if (issue.id in uiState.value.inFlightIssueIds || issueActionJobs[issue.id]?.isActive == true) {
            return
        }
        val expectedProjectId = uiState.value.activeProject?.id ?: return
        val slugParts = parseActiveOwnerRepo()
        if (issue.isRemoteGitHubIssue && issue.remoteNumber != null && slugParts != null && secretVault.hasGitHubToken()) {
            val (owner, repo) = slugParts
            val nextState = if (issue.isDone) "open" else "closed"
            val job = scope.launch {
                uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(
                        isSyncingIssues = true,
                        inFlightIssueIds = current.inFlightIssueIds + issue.id
                    )
                }
                try {
                    gitHubApiClient.updateIssueState(
                        owner = owner,
                        repo = repo,
                        issueNumber = issue.remoteNumber,
                        state = nextState
                    ).onSuccess { updated ->
                        uiState.update { current ->
                            if (current.activeProject?.id != expectedProjectId) return@update current
                            val nextInFlight = current.inFlightIssueIds - issue.id
                            current.copy(
                                isSyncingIssues = nextInFlight.isNotEmpty(),
                                inFlightIssueIds = nextInFlight,
                                issues = current.issues.map { item ->
                                    if (item.id == issue.id) {
                                        item.copy(isDone = updated.state.equals("closed", ignoreCase = true))
                                    } else {
                                        item
                                    }
                                },
                                statusMessage = if (nextState == "closed") {
                                    "Closed GitHub issue #${issue.remoteNumber}."
                                } else {
                                    "Reopened GitHub issue #${issue.remoteNumber}."
                                }
                            )
                        }
                    }.onFailure { err ->
                        val msg = (err as? GitHubApiException)?.userMessage
                            ?: err.message
                            ?: "Could not update GitHub issue #${issue.remoteNumber}."
                        uiState.update { current ->
                            if (current.activeProject?.id != expectedProjectId) return@update current
                            val nextInFlight = current.inFlightIssueIds - issue.id
                            current.copy(
                                isSyncingIssues = nextInFlight.isNotEmpty(),
                                inFlightIssueIds = nextInFlight,
                                issuesSyncError = msg,
                                statusMessage = msg
                            )
                        }
                    }
                } finally {
                    issueActionJobs.remove(issue.id)
                    uiState.update { current ->
                        if (current.activeProject?.id != expectedProjectId) return@update current
                        val nextInFlight = current.inFlightIssueIds - issue.id
                        current.copy(
                            inFlightIssueIds = nextInFlight,
                            isSyncingIssues = if (nextInFlight.isEmpty()) false else current.isSyncingIssues
                        )
                    }
                }
            }
            issueActionJobs[issue.id] = job
            return
        }
        val job = scope.launch {
            uiState.update { current ->
                if (current.activeProject?.id != expectedProjectId) return@update current
                current.copy(inFlightIssueIds = current.inFlightIssueIds + issue.id)
            }
            try {
                issueDao.setDone(
                    issueId = issue.id,
                    isDone = !issue.isDone,
                    updatedAt = System.currentTimeMillis()
                )
            } finally {
                issueActionJobs.remove(issue.id)
                uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(inFlightIssueIds = current.inFlightIssueIds - issue.id)
                }
            }
        }
        issueActionJobs[issue.id] = job
    }

    fun deleteIssue(issueId: String) {
        if (issueId in uiState.value.inFlightIssueIds || issueActionJobs[issueId]?.isActive == true) {
            return
        }
        val expectedProjectId = uiState.value.activeProject?.id ?: return
        val target = uiState.value.issues.firstOrNull { it.id == issueId }
        if (target?.isRemoteGitHubIssue == true) {
            if (!target.isDone) {
                toggleIssueDone(target)
            } else {
                uiState.update {
                    it.copy(statusMessage = "GitHub issues cannot be deleted via REST API; issue #${target.remoteNumber} is closed.")
                }
            }
            return
        }
        val job = scope.launch {
            uiState.update { current ->
                if (current.activeProject?.id != expectedProjectId) return@update current
                current.copy(inFlightIssueIds = current.inFlightIssueIds + issueId)
            }
            try {
                issueDao.deleteById(issueId)
                uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(statusMessage = "Removed issue.")
                }
            } finally {
                issueActionJobs.remove(issueId)
                uiState.update { current ->
                    if (current.activeProject?.id != expectedProjectId) return@update current
                    current.copy(inFlightIssueIds = current.inFlightIssueIds - issueId)
                }
            }
        }
        issueActionJobs[issueId] = job
    }

    companion object {
        internal fun parseFileReferenceFromIssueBody(body: String?): Pair<String?, Int?> {
            if (body.isNullOrBlank()) return null to null
            val match = Regex("""(?im)^File:\s*`?([^\s:`]+)`?(?::(\d+))?`?""").find(body)
                ?: return null to null
            val path = match.groupValues.getOrNull(1)?.trim()?.trim('`')?.takeIf { it.isNotEmpty() }
            val line = match.groupValues.getOrNull(2)?.toIntOrNull()?.takeIf { it > 0 }
            return path to line
        }

        internal fun parseMilestoneFromIssueBody(body: String?): String? {
            if (body.isNullOrBlank()) return null
            val match = Regex("""(?im)^Milestone:\s*(.+)$""").find(body)
                ?: return null
            return match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        }
    }
}
