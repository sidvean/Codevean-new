package com.sidvean.codevean.feature.core.engine

import android.util.Base64
import com.sidvean.codevean.core.data.local.IssueDao
import com.sidvean.codevean.core.data.local.IssueEntity
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.runtime.BackgroundJobClient
import com.sidvean.codevean.core.data.runtime.CustomRunnerResult
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.TermuxExecutionResult
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.data.workspace.WorkingTreeChangeKind
import com.sidvean.codevean.core.data.workspace.WorkingTreeFileChange
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.core.AgentGateCallbacks
import com.sidvean.codevean.feature.core.AgentTraceStep
import com.sidvean.codevean.feature.core.DiffLine
import com.sidvean.codevean.feature.core.DiffLineKind
import com.sidvean.codevean.feature.core.ExecuteApprovalData
import com.sidvean.codevean.feature.core.ExecuteGateDecision
import com.sidvean.codevean.feature.core.ExecuteGateStatus
import com.sidvean.codevean.feature.core.UnifiedDiffResult
import com.sidvean.codevean.feature.core.UnifiedDiffEngine
import com.sidvean.codevean.feature.core.WriteApprovalData
import com.sidvean.codevean.feature.core.WriteGateDecision
import com.sidvean.codevean.feature.core.WriteGateStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Handles Git status/diff/commit-push, CI build logs/APK triggers, local web preview,
 * code/shell/background execution, and issue tools for [AgentEngine].
 */
internal class AgentExecutionAndGitTools(
    private val workspaceFileManager: WorkspaceFileManager,
    private val executionRuntimeManager: ExecutionRuntimeManager,
    private val backgroundJobClient: BackgroundJobClient? = null,
    private val gitHubApiClient: GitHubApiClient? = null,
    private val baselineFilesDir: File? = null,
    private val issueDao: IssueDao? = null,
    private val isIgnoredWorkspacePath: (String) -> Boolean
) {

    suspend fun handleGitStatus(
        projectId: String?,
        workspacePath: String,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        return suspendRunCatching {
            val filesDir = resolveBaselineFilesDir()
            val baselineMap = if (!projectId.isNullOrBlank() && filesDir != null) {
                GitSyncBaselineStore.loadBaselineMap(filesDir, projectId)
            } else {
                null
            }
            val headSha = if (!projectId.isNullOrBlank() && filesDir != null) {
                GitSyncBaselineStore.loadHeadSha(filesDir, projectId)
            } else {
                null
            }
            val currentFiles = collectCurrentWorkspaceTextMap(workspacePath)
            val changes = GitSyncBaselineStore.computeWorkingTreeChanges(
                baselineFiles = baselineMap,
                currentFiles = currentFiles
            )

            val added = changes.filter { it.kind == WorkingTreeChangeKind.ADDED }.map { it.relativePath }
            val modified = changes.filter { it.kind == WorkingTreeChangeKind.MODIFIED }.map { it.relativePath }
            val deleted = changes.filter { it.kind == WorkingTreeChangeKind.DELETED }.map { it.relativePath }

            inspectedPaths += "git:status"
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Checked Git status",
                    path = "${changes.size} change(s)",
                    success = true
                )
            )

            buildJsonObject {
                put("status", "ok")
                put("hasBaseline", baselineMap != null)
                if (!headSha.isNullOrBlank()) {
                    put("headSha", headSha.take(12))
                }
                put("isClean", changes.isEmpty())
                put("totalChanges", changes.size)
                put("added", JsonArray(added.take(MAX_GIT_STATUS_ENTRIES).map { JsonPrimitive(it) }))
                put("modified", JsonArray(modified.take(MAX_GIT_STATUS_ENTRIES).map { JsonPrimitive(it) }))
                put("deleted", JsonArray(deleted.take(MAX_GIT_STATUS_ENTRIES).map { JsonPrimitive(it) }))
                put(
                    "truncated",
                    added.size > MAX_GIT_STATUS_ENTRIES ||
                        modified.size > MAX_GIT_STATUS_ENTRIES ||
                        deleted.size > MAX_GIT_STATUS_ENTRIES
                )
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to compute Git working-tree status.")
            }
        }
    }

    suspend fun handleGitDiff(
        args: JsonObject,
        projectId: String?,
        workspacePath: String,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val rawPath = args["path"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: args["relativePath"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }

        return suspendRunCatching {
            val filesDir = resolveBaselineFilesDir()
            val baselineMap = if (!projectId.isNullOrBlank() && filesDir != null) {
                GitSyncBaselineStore.loadBaselineMap(filesDir, projectId)
            } else {
                null
            }

            val changes: List<WorkingTreeFileChange> = if (rawPath != null) {
                val normalizedPath = rawPath.replace('\\', '/').trimStart('/')
                workspaceFileManager.resolveConfinedFile(workspacePath, normalizedPath)
                val baseText = baselineMap?.get(normalizedPath)
                val currentText = when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, normalizedPath)) {
                    is EditorFileLoadResult.Success -> load.text
                    else -> null
                }
                when {
                    baseText == null && currentText == null -> {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "error")
                            put("error", "File '$normalizedPath' was not found in the workspace or Git baseline.")
                        }
                    }
                    baseText == null && currentText != null -> listOf(
                        WorkingTreeFileChange(normalizedPath, WorkingTreeChangeKind.ADDED, "", currentText)
                    )
                    baseText != null && currentText == null -> listOf(
                        WorkingTreeFileChange(normalizedPath, WorkingTreeChangeKind.DELETED, baseText, "")
                    )
                    baseText != null && currentText != null && baseText != currentText -> listOf(
                        WorkingTreeFileChange(normalizedPath, WorkingTreeChangeKind.MODIFIED, baseText, currentText)
                    )
                    else -> emptyList()
                }
            } else {
                val currentFiles = collectCurrentWorkspaceTextMap(workspacePath)
                GitSyncBaselineStore.computeWorkingTreeChanges(
                    baselineFiles = baselineMap,
                    currentFiles = currentFiles
                )
            }

            val targetLabel = rawPath ?: "workspace"
            inspectedPaths += "git:diff:$targetLabel"
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Inspected Git diff",
                    path = "$targetLabel (${changes.size} file(s))",
                    success = true
                )
            )

            if (changes.isEmpty()) {
                return@suspendRunCatching buildJsonObject {
                    put("status", "ok")
                    put("hasBaseline", baselineMap != null)
                    put("filesChanged", 0)
                    put("addedLines", 0)
                    put("removedLines", 0)
                    put("truncated", false)
                    put("files", JsonArray(emptyList()))
                    put("diff", "")
                }
            }

            var totalAdded = 0
            var totalRemoved = 0
            val diffBuilder = StringBuilder()
            val fileSummaries = mutableListOf<JsonObject>()

            for (change in changes.take(MAX_GIT_DIFF_FILES)) {
                val diffResult = UnifiedDiffEngine.generateDiff(
                    beforeContent = change.beforeText,
                    proposedContent = change.afterText,
                    contextLines = 3
                )
                totalAdded += diffResult.addedCount
                totalRemoved += diffResult.removedCount
                fileSummaries += buildJsonObject {
                    put("path", change.relativePath)
                    put("change", change.kind.name)
                    put("addedLines", diffResult.addedCount)
                    put("removedLines", diffResult.removedCount)
                }
                if (diffBuilder.isNotEmpty()) diffBuilder.append('\n')
                diffBuilder.append(formatUnifiedDiffForFile(change, diffResult))
            }

            val truncatedDiff = CoreContextBudget.truncate(
                rawText = diffBuilder.toString(),
                maxLines = MAX_GIT_DIFF_LINES,
                maxChars = MAX_GIT_DIFF_CHARS,
                unitLabel = "diff lines"
            )
            val wasTruncated = truncatedDiff.wasTruncated || changes.size > MAX_GIT_DIFF_FILES

            buildJsonObject {
                put("status", "ok")
                put("hasBaseline", baselineMap != null)
                put("filesChanged", changes.size)
                put("addedLines", totalAdded)
                put("removedLines", totalRemoved)
                put("truncated", wasTruncated)
                put("files", JsonArray(fileSummaries))
                put("diff", truncatedDiff.content)
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to compute Git diff.")
            }
        }
    }

    suspend fun handleGetBuildLogs(
        args: JsonObject,
        remoteSlug: String?,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val client = gitHubApiClient
        if (client == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "GitHub API client is not configured for this session.")
            }
        }
        val parsedSlug = parseGitHubSlug(remoteSlug)
        if (parsedSlug == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "No GitHub repository is linked to this workspace. Link a GitHub repo in Projects or Tools to inspect GitHub Actions build logs.")
            }
        }
        val (owner, repo) = parsedSlug
        val requestedRunId = args["run_id"]?.jsonPrimitive?.longOrNull
            ?: args["runId"]?.jsonPrimitive?.longOrNull

        return suspendRunCatching {
            val targetRun = if (requestedRunId != null) {
                client.getWorkflowRun(owner, repo, requestedRunId).getOrElse { err ->
                    return@suspendRunCatching buildJsonObject {
                        put("status", "error")
                        put("error", scrubSensitiveTokens(err.message ?: "Unable to fetch workflow run #$requestedRunId."))
                    }
                }
            } else {
                val runs = client.listWorkflowRuns(owner, repo, perPage = 5).getOrElse { err ->
                    return@suspendRunCatching buildJsonObject {
                        put("status", "error")
                        put("error", scrubSensitiveTokens(err.message ?: "Unable to list GitHub Actions workflow runs."))
                    }
                }
                runs.firstOrNull() ?: return@suspendRunCatching buildJsonObject {
                    put("status", "no_runs")
                    put("repository", "$owner/$repo")
                    put("message", "No GitHub Actions workflow runs found for $owner/$repo.")
                }
            }

            val failureReport = client.fetchFailedWorkflowLogs(
                owner = owner,
                repo = repo,
                runId = targetRun.id,
                maxLines = MAX_BUILD_LOG_LINES,
                runHint = targetRun
            ).getOrNull()

            val combinedLogs = if (failureReport != null && failureReport.logExcerpt.isNotBlank()) {
                scrubSensitiveTokens(failureReport.logExcerpt)
            } else {
                val jobs = client.listRunJobs(owner, repo, targetRun.id).getOrDefault(emptyList())
                val failedJobs = jobs.filter { job ->
                    val conclusion = job.conclusion?.lowercase(Locale.US)
                    conclusion == "failure" || conclusion == "timed_out" || conclusion == "cancelled" ||
                        job.steps.any { it.conclusion.equals("failure", ignoreCase = true) }
                }
                val jobsToInspect = when {
                    failedJobs.isNotEmpty() -> failedJobs.take(2)
                    else -> jobs.take(1)
                }
                val logSections = mutableListOf<String>()
                for (job in jobsToInspect) {
                    val rawLog = client.fetchJobLogs(owner, repo, job.id).getOrNull()
                    if (!rawLog.isNullOrBlank()) {
                        val excerpt = extractBuildLogExcerpt(rawLog)
                        if (excerpt.isNotBlank()) {
                            logSections += "=== Job: ${job.name} (${job.conclusion ?: job.status}) ===\n$excerpt"
                        }
                    }
                }
                scrubSensitiveTokens(logSections.joinToString("\n\n"))
            }

            val truncatedLogs = CoreContextBudget.truncate(
                rawText = combinedLogs,
                maxLines = MAX_BUILD_LOG_LINES,
                maxChars = MAX_BUILD_LOG_CHARS,
                unitLabel = "log lines"
            )

            inspectedPaths += "ci:run#${targetRun.runNumber}"
            callbacks.onReadActivity(inspectedPaths.toList())
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Fetched build logs",
                    path = "${targetRun.name} #${targetRun.runNumber} (${targetRun.conclusion ?: targetRun.status})",
                    success = true
                )
            )

            val totalJobCount = failureReport?.totalJobs ?: 0
            val failedJobSummaries = failureReport?.failedJobs.orEmpty()

            buildJsonObject {
                put("status", "ok")
                put("repository", "$owner/$repo")
                put("runId", targetRun.id)
                put("runNumber", targetRun.runNumber)
                put("workflowName", targetRun.name)
                put("branch", targetRun.headBranch)
                if (targetRun.headSha.isNotBlank()) {
                    put("headSha", targetRun.headSha)
                }
                put("runStatus", targetRun.status)
                put("conclusion", targetRun.conclusion ?: "pending")
                put("htmlUrl", targetRun.htmlUrl)
                put("totalJobs", totalJobCount)
                put(
                    "failedJobs",
                    JsonArray(
                        failedJobSummaries.map { job ->
                            buildJsonObject {
                                put("jobId", job.jobId)
                                put("name", job.jobName)
                                put("status", "completed")
                                put("conclusion", job.conclusion ?: "failure")
                                put(
                                    "failedSteps",
                                    JsonArray(job.failedStepNames.map { JsonPrimitive(it) })
                                )
                            }
                        }
                    )
                )
                put("logExcerpt", truncatedLogs.content)
                put("logTruncated", truncatedLogs.wasTruncated || (failureReport?.wasTruncated == true))
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", scrubSensitiveTokens(err.message ?: "Unable to fetch GitHub Actions build logs."))
            }
        }
    }

    suspend fun handleGitCommitAndPush(
        args: JsonObject,
        projectId: String?,
        workspaceName: String,
        workspacePath: String,
        remoteSlug: String?,
        defaultBranch: String?,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val message = args["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (message.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "Commit message is required.")
            }
        }
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("reason", "Plan / Read-Only mode prohibits committing and pushing changes to GitHub.")
            }
        }
        val client = gitHubApiClient
        if (client == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "GitHub client is unavailable in this session.")
            }
        }
        val slugParts = parseGitHubSlug(remoteSlug)
        if (slugParts == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "This workspace is not linked to a GitHub repository (owner/repo).")
            }
        }
        val (owner, repo) = slugParts
        val targetBranch = defaultBranch?.trim()?.takeIf { it.isNotEmpty() } ?: "main"

        val requestedFiles: List<String>? = suspendRunCatching {
            args["files"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.replace('\\', '/')?.trimStart('/') }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                ?.takeIf { it.isNotEmpty() }
        }.getOrNull()

        var displayedGateId: String? = null
        return suspendRunCatching {
            val filesDir = resolveBaselineFilesDir()
            val baselineMap = if (!projectId.isNullOrBlank() && filesDir != null) {
                GitSyncBaselineStore.loadBaselineMap(filesDir, projectId)
            } else {
                null
            }
            val baselineBinaryHashes = if (!projectId.isNullOrBlank() && filesDir != null) {
                GitSyncBaselineStore.loadBinaryBaselineHashes(filesDir, projectId)
            } else {
                null
            }

            val changedBytes = linkedMapOf<String, ByteArray>()
            val deletedPaths = linkedSetOf<String>()
            val skippedFiles = mutableListOf<String>()
            val capWarnings = mutableListOf<String>()

            if (requestedFiles != null) {
                var totalBytes = 0L
                for (path in requestedFiles) {
                    val confined = workspaceFileManager.resolveConfinedFile(workspacePath, path)
                    if (confined.exists() && confined.isFile) {
                        val size = confined.length()
                        require(size <= MAX_GIT_PUSH_FILE_BYTES) {
                            "File '$path' exceeds the ${MAX_GIT_PUSH_FILE_BYTES / (1024 * 1024)} MB per-file push limit."
                        }
                        totalBytes += size
                        require(totalBytes <= MAX_GIT_PUSH_TOTAL_BYTES) {
                            "Total push payload exceeds the ${MAX_GIT_PUSH_TOTAL_BYTES / (1024 * 1024)} MB limit."
                        }
                        changedBytes[path] = withContext(Dispatchers.IO) { confined.readBytes() }
                    } else if ((baselineMap != null && path in baselineMap) ||
                        (baselineBinaryHashes != null && path in baselineBinaryHashes)
                    ) {
                        deletedPaths += path
                    } else {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "error")
                            put("error", "Requested file '$path' does not exist in the workspace or Git baseline.")
                        }
                    }
                }
            } else {
                val currentTextMap = collectCurrentWorkspaceTextMap(workspacePath)
                val textChanges = GitSyncBaselineStore.computeWorkingTreeChanges(
                    baselineFiles = baselineMap,
                    currentFiles = currentTextMap
                )
                val changedCandidatePaths = linkedSetOf<String>()
                for (change in textChanges) {
                    when (change.kind) {
                        WorkingTreeChangeKind.ADDED, WorkingTreeChangeKind.MODIFIED -> {
                            changedCandidatePaths += change.relativePath
                        }
                        WorkingTreeChangeKind.DELETED -> {
                            deletedPaths += change.relativePath
                        }
                    }
                }

                // Track non-text/binary files using persisted SHA-256 baseline hashes
                val tree = workspaceFileManager.listWorkspaceTree(workspacePath)
                val currentBinaryPaths = hashSetOf<String>()
                val preloadedBinaryBytes = hashMapOf<String, ByteArray>()
                for (node in tree) {
                    if (node.isDirectory) continue
                    val normalizedKey = node.relativePath.replace('\\', '/').trimStart('/')
                    if (isIgnoredWorkspacePath(normalizedKey)) continue
                    if (normalizedKey !in currentTextMap) {
                        currentBinaryPaths += normalizedKey
                        val baselineHash = baselineBinaryHashes?.get(normalizedKey)
                        val confined = workspaceFileManager.resolveConfinedFile(workspacePath, normalizedKey)
                        if (baselineHash != null && confined.exists() && confined.isFile &&
                            confined.length() <= MAX_GIT_PUSH_FILE_BYTES
                        ) {
                            val bytes = withContext(Dispatchers.IO) { confined.readBytes() }
                            val currentHash = GitSyncBaselineStore.computeBinarySha256(bytes)
                            if (currentHash != baselineHash) {
                                preloadedBinaryBytes[normalizedKey] = bytes
                                changedCandidatePaths += normalizedKey
                            }
                        } else if (baselineMap == null || normalizedKey !in baselineMap) {
                            changedCandidatePaths += normalizedKey
                        }
                    }
                }
                baselineBinaryHashes?.keys?.forEach { relPath ->
                    if (relPath !in currentBinaryPaths && relPath !in currentTextMap) {
                        deletedPaths += relPath
                    }
                }

                val candidateList = changedCandidatePaths.toList()
                if (candidateList.size > MAX_GIT_PUSH_FILES) {
                    val overflow = candidateList.drop(MAX_GIT_PUSH_FILES)
                    skippedFiles += overflow
                    capWarnings += "Skipped ${overflow.size} file(s) exceeding the $MAX_GIT_PUSH_FILES-file per-push limit."
                }

                var totalBytes = 0L
                var totalCapWarningRecorded = false
                for (path in candidateList.take(MAX_GIT_PUSH_FILES)) {
                    val confined = workspaceFileManager.resolveConfinedFile(workspacePath, path)
                    if (!confined.exists() || !confined.isFile) continue
                    val size = confined.length()
                    if (size > MAX_GIT_PUSH_FILE_BYTES) {
                        skippedFiles += path
                        capWarnings += "Skipped '$path' (exceeds ${MAX_GIT_PUSH_FILE_BYTES / (1024 * 1024)} MB per-file limit)."
                        continue
                    }
                    if (totalBytes + size > MAX_GIT_PUSH_TOTAL_BYTES) {
                        skippedFiles += path
                        if (!totalCapWarningRecorded) {
                            totalCapWarningRecorded = true
                            capWarnings += "Skipped remaining file(s) after hitting the ${MAX_GIT_PUSH_TOTAL_BYTES / (1024 * 1024)} MB total push limit."
                        }
                        continue
                    }
                    changedBytes[path] = preloadedBinaryBytes[path]
                        ?: withContext(Dispatchers.IO) { confined.readBytes() }
                    totalBytes += size
                }
            }

            if (changedBytes.isEmpty() && deletedPaths.isEmpty()) {
                if (skippedFiles.isNotEmpty()) {
                    return@suspendRunCatching buildJsonObject {
                        put("status", "skipped_by_limits")
                        put("repository", "$owner/$repo")
                        put("branch", targetBranch)
                        put("filesCommitted", 0)
                        put("skippedCount", skippedFiles.size)
                        put("skippedFiles", buildJsonArray { skippedFiles.forEach { add(JsonPrimitive(it)) } })
                        put("warnings", buildJsonArray { capWarnings.forEach { add(JsonPrimitive(it)) } })
                        put(
                            "message",
                            "All ${skippedFiles.size} changed file(s) were skipped due to Git push size/count limits. ${capWarnings.joinToString(" ")}"
                        )
                    }
                }
                return@suspendRunCatching buildJsonObject {
                    put("status", "clean")
                    put("repository", "$owner/$repo")
                    put("branch", targetBranch)
                    put("filesCommitted", 0)
                    put("message", "No workspace changes detected against Git sync baseline.")
                }
            }

            val totalChanges = changedBytes.size + deletedPaths.size
            val commandLabel = "git_commit_and_push($owner/$repo@$targetBranch, $totalChanges file(s))"
            val gateId = "exec_git_push_${System.nanoTime()}"
            val sessionKey = "${AgentEngineDefaults.TOOL_GIT_COMMIT_AND_PUSH}:$owner/$repo:$targetBranch"
            val warningSuffix = if (capWarnings.isNotEmpty()) {
                "\nNote: ${capWarnings.joinToString(" ")}"
            } else {
                ""
            }
            val executeCard = ExecuteApprovalData(
                id = gateId,
                command = commandLabel,
                workingDirectoryLabel = "~/${workspaceName.replace(" ", "")}",
                safetyNote = "Commits and pushes ${changedBytes.size} modified/added and ${deletedPaths.size} deleted file(s) to $owner/$repo ($targetBranch): \"$message\"$warningSuffix",
                status = ExecuteGateStatus.PENDING
            )

            val decision = if (sessionKey in sessionAllowedCommands) {
                ExecuteGateDecision.ALLOW_FOR_SESSION
            } else {
                displayedGateId = gateId
                callbacks.awaitExecuteApproval(executeCard)
            }

            if (decision == ExecuteGateDecision.DENY) {
                callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                callbacks.onExecuteResolved(
                    executeGateId = gateId,
                    status = ExecuteGateStatus.DENIED,
                    outputMessage = "GitHub commit and push denied by user."
                )
                displayedGateId = null
                return@suspendRunCatching buildJsonObject {
                    put("status", "denied")
                    put("executed", false)
                    put("message", "User denied committing and pushing changes to GitHub.")
                }
            }

            val commitResult = client.commitAndPushFiles(
                owner = owner,
                repo = repo,
                branch = targetBranch,
                message = message,
                changedFiles = changedBytes,
                deletedFiles = deletedPaths
            ).getOrThrow()

            if (!projectId.isNullOrBlank() && filesDir != null) {
                val committedTextFiles = linkedMapOf<String, String>()
                val committedBinaryHashes = linkedMapOf<String, String>()
                changedBytes.forEach { (relPath, bytes) ->
                    val load = workspaceFileManager.readEditorFileSafe(workspacePath, relPath)
                    if (load is EditorFileLoadResult.Success &&
                        load.text.length <= GitSyncBaselineStore.MAX_BASELINE_TEXT_CHARS
                    ) {
                        committedTextFiles[relPath] = load.text
                    } else if (bytes.size <= GitSyncBaselineStore.MAX_BASELINE_BINARY_BYTES) {
                        committedBinaryHashes[relPath] = GitSyncBaselineStore.computeBinarySha256(bytes)
                    }
                }
                GitSyncBaselineStore.applyCommittedDelta(
                    filesDir = filesDir,
                    projectId = projectId,
                    committedTextFiles = committedTextFiles,
                    deletedPaths = deletedPaths,
                    headSha = commitResult.commitSha,
                    committedBinaryHashes = committedBinaryHashes
                )
            }

            if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                sessionAllowedCommands += sessionKey
            }
            val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                ExecuteGateStatus.ALLOWED_FOR_SESSION
            } else {
                ExecuteGateStatus.RAN_ONCE
            }
            val shortSha = commitResult.commitSha.take(12)
            val summary = buildString {
                append("Pushed ${commitResult.filesCommitted} file(s) to $owner/$repo@$targetBranch ($shortSha).")
                if (capWarnings.isNotEmpty()) {
                    append(" ")
                    append(capWarnings.joinToString(" "))
                }
            }
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = true))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = successStatus,
                outputMessage = summary
            )
            displayedGateId = null

            buildJsonObject {
                put("status", "pushed")
                put("executed", true)
                put("repository", "$owner/$repo")
                put("branch", targetBranch)
                put("commitSha", commitResult.commitSha)
                put("shortSha", shortSha)
                put("filesCommitted", commitResult.filesCommitted)
                put("changedCount", changedBytes.size)
                put("deletedCount", deletedPaths.size)
                if (skippedFiles.isNotEmpty()) {
                    put("skippedCount", skippedFiles.size)
                    put("skippedFiles", buildJsonArray { skippedFiles.forEach { add(JsonPrimitive(it)) } })
                    put("warnings", buildJsonArray { capWarnings.forEach { add(JsonPrimitive(it)) } })
                }
                put("message", message)
            }
        }.getOrElse { err ->
            val sanitized = scrubSensitiveTokens(err.message ?: "Failed to commit and push changes to GitHub.")
            displayedGateId?.let { failedGateId ->
                callbacks.onExecuteResolved(
                    executeGateId = failedGateId,
                    status = ExecuteGateStatus.FAILED,
                    outputMessage = sanitized
                )
            }
            callbacks.onTraceStepAdded(
                AgentTraceStep.ExecutedCommand(cmd = "git_commit_and_push($owner/$repo@$targetBranch)", success = false)
            )
            buildJsonObject {
                put("status", "error")
                put("error", sanitized)
            }
        }
    }

    suspend fun handleManageIssues(
        args: JsonObject,
        projectId: String?,
        permissionMode: CorePermissionMode,
        inspectedPaths: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val dao = issueDao
        if (dao == null || projectId.isNullOrBlank()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "Project issue tracker is unavailable in this session.")
            }
        }

        val action = args["action"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (action.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "action is required (list, create, update_status, or delete).")
            }
        }

        return suspendRunCatching {
            val currentIssues = dao.observeByProject(projectId).first()
            when (action) {
                "list" -> {
                    inspectedPaths += "issues:list (${currentIssues.size})"
                    callbacks.onReadActivity(inspectedPaths.toList())
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.FileOperation(
                            actionLabel = "Listed project issues",
                            path = "${currentIssues.size} issue(s)",
                            success = true
                        )
                    )
                    val openCount = currentIssues.count { !it.isDone }
                    val closedCount = currentIssues.size - openCount
                    buildJsonObject {
                        put("status", "ok")
                        put("action", "list")
                        put("projectId", projectId)
                        put("total", currentIssues.size)
                        put("openCount", openCount)
                        put("closedCount", closedCount)
                        put(
                            "issues",
                            JsonArray(
                                currentIssues.mapIndexed { idx, issue ->
                                    val numericId = issue.id.toLongOrNull() ?: (idx + 1).toLong()
                                    buildJsonObject {
                                        put("id", numericId)
                                        put("entityId", issue.id)
                                        put("index", idx + 1)
                                        put("title", issue.title)
                                        put("status", if (issue.isDone) "closed" else "open")
                                        put("isDone", issue.isDone)
                                        if (!issue.filePath.isNullOrBlank()) {
                                            put("filePath", issue.filePath)
                                        }
                                        if (issue.lineNumber != null) {
                                            put("lineNumber", issue.lineNumber)
                                        }
                                        put("updatedAt", issue.updatedAt)
                                    }
                                }
                            )
                        )
                    }
                }

                "create" -> {
                    if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "blocked")
                            put("action", "create")
                            put("reason", "Plan / Read-Only mode prohibits creating project issues.")
                        }
                    }
                    val title = args["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (title.isEmpty()) {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "error")
                            put("error", "title is required when action is 'create'.")
                        }
                    }
                    val statusArg = args["status"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
                    val isDone = statusArg != null && statusArg in CLOSED_ISSUE_STATUSES
                    val filePath = args["file_path"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    val lineNumber = args["line_number"]?.jsonPrimitive?.intOrNull
                    val milestone = args["milestone"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

                    val gateId = "write_issue_create_${System.nanoTime()}"
                    val statusLabel = if (isDone) "closed" else "open"
                    val writeApproval = WriteApprovalData(
                        id = gateId,
                        filePath = "issues/new",
                        fileName = "Issues",
                        shortSummary = "Create issue: $title",
                        hunkLabel = "Create issue ($statusLabel)",
                        beforeLines = emptyList(),
                        proposedLines = listOf("[$statusLabel] $title"),
                        unifiedLines = listOf(
                            DiffLine(kind = DiffLineKind.ADDED, text = "[$statusLabel] $title", oldLineNumber = null, newLineNumber = 1)
                        ),
                        originalContent = "",
                        proposedContent = title,
                        explanation = "Log a new project issue in Codevean's local issue tracker.",
                        status = WriteGateStatus.PENDING
                    )

                    val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        true
                    } else {
                        callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
                    }
                    if (!approved) {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.FileOperation(actionLabel = "Create issue", path = title, success = false)
                        )
                        callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected issue creation.")
                        return@suspendRunCatching buildJsonObject {
                            put("status", "rejected")
                            put("action", "create")
                        }
                    }

                    val now = System.currentTimeMillis()
                    val numericId = issueIdSequence.incrementAndGet()
                    val entity = IssueEntity(
                        id = numericId.toString(),
                        projectId = projectId,
                        title = title,
                        filePath = filePath,
                        lineNumber = lineNumber,
                        milestone = milestone,
                        isDone = isDone,
                        createdAt = now,
                        updatedAt = now
                    )
                    dao.insert(entity)

                    callbacks.onTraceStepAdded(
                        AgentTraceStep.FileOperation(actionLabel = "Created issue #$numericId", path = title, success = true)
                    )
                    if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        callbacks.onWriteAutoApplied(
                            writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                            "Created issue #$numericId."
                        )
                    } else {
                        callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, title, "Created issue #$numericId.")
                    }

                    buildJsonObject {
                        put("status", "created")
                        put("action", "create")
                        put("id", numericId)
                        put("entityId", entity.id)
                        put("title", entity.title)
                        put("issueStatus", statusLabel)
                        put("isDone", entity.isDone)
                    }
                }

                "update_status" -> {
                    if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "blocked")
                            put("action", "update_status")
                            put("reason", "Plan / Read-Only mode prohibits updating project issues.")
                        }
                    }
                    val targetIssue = resolveIssueByArg(args, currentIssues)
                        ?: return@suspendRunCatching buildJsonObject {
                            put("status", "error")
                            put("error", "Issue not found. Provide a valid id from manage_issues(action=\"list\").")
                        }
                    val statusArg = args["status"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    val targetDone = when (statusArg) {
                        in CLOSED_ISSUE_STATUSES -> true
                        in OPEN_ISSUE_STATUSES -> false
                        else -> {
                            return@suspendRunCatching buildJsonObject {
                                put("status", "error")
                                put("error", "status must be 'open' or 'closed' (also accepts 'done'/'resolved').")
                            }
                        }
                    }
                    val oldStatus = if (targetIssue.isDone) "closed" else "open"
                    val newStatus = if (targetDone) "closed" else "open"
                    val displayId = targetIssue.id.toLongOrNull() ?: (currentIssues.indexOf(targetIssue) + 1).toLong()

                    val gateId = "write_issue_status_${System.nanoTime()}"
                    val writeApproval = WriteApprovalData(
                        id = gateId,
                        filePath = "issues/#$displayId",
                        fileName = "Issues",
                        shortSummary = "Set issue #$displayId to $newStatus",
                        hunkLabel = "Update issue status",
                        beforeLines = listOf("[$oldStatus] ${targetIssue.title}"),
                        proposedLines = listOf("[$newStatus] ${targetIssue.title}"),
                        unifiedLines = listOf(
                            DiffLine(kind = DiffLineKind.REMOVED, text = "[$oldStatus] ${targetIssue.title}", oldLineNumber = 1, newLineNumber = null),
                            DiffLine(kind = DiffLineKind.ADDED, text = "[$newStatus] ${targetIssue.title}", oldLineNumber = null, newLineNumber = 1)
                        ),
                        originalContent = oldStatus,
                        proposedContent = newStatus,
                        explanation = "Update issue #$displayId ('${targetIssue.title}') from $oldStatus to $newStatus.",
                        status = WriteGateStatus.PENDING
                    )

                    val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        true
                    } else {
                        callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
                    }
                    if (!approved) {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.FileOperation(actionLabel = "Update issue #$displayId", path = "$oldStatus -> $newStatus", success = false)
                        )
                        callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected issue status update.")
                        return@suspendRunCatching buildJsonObject {
                            put("status", "rejected")
                            put("action", "update_status")
                            put("id", displayId)
                        }
                    }

                    val now = System.currentTimeMillis()
                    dao.setDone(issueId = targetIssue.id, isDone = targetDone, updatedAt = now)

                    callbacks.onTraceStepAdded(
                        AgentTraceStep.FileOperation(actionLabel = "Updated issue #$displayId", path = "$oldStatus -> $newStatus", success = true)
                    )
                    if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        callbacks.onWriteAutoApplied(
                            writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                            "Issue #$displayId marked $newStatus."
                        )
                    } else {
                        callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, newStatus, "Issue #$displayId marked $newStatus.")
                    }

                    buildJsonObject {
                        put("status", "updated")
                        put("action", "update_status")
                        put("id", displayId)
                        put("entityId", targetIssue.id)
                        put("title", targetIssue.title)
                        put("issueStatus", newStatus)
                        put("isDone", targetDone)
                    }
                }

                "delete" -> {
                    if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
                        return@suspendRunCatching buildJsonObject {
                            put("status", "blocked")
                            put("action", "delete")
                            put("reason", "Plan / Read-Only mode prohibits deleting project issues.")
                        }
                    }
                    val targetIssue = resolveIssueByArg(args, currentIssues)
                        ?: return@suspendRunCatching buildJsonObject {
                            put("status", "error")
                            put("error", "Issue not found. Provide a valid id from manage_issues(action=\"list\").")
                        }
                    val displayId = targetIssue.id.toLongOrNull() ?: (currentIssues.indexOf(targetIssue) + 1).toLong()

                    val gateId = "write_issue_delete_${System.nanoTime()}"
                    val writeApproval = WriteApprovalData(
                        id = gateId,
                        filePath = "issues/#$displayId",
                        fileName = "Issues",
                        shortSummary = "Delete issue #$displayId: ${targetIssue.title}",
                        hunkLabel = "Delete issue",
                        beforeLines = listOf(targetIssue.title),
                        proposedLines = emptyList(),
                        unifiedLines = listOf(
                            DiffLine(kind = DiffLineKind.REMOVED, text = targetIssue.title, oldLineNumber = 1, newLineNumber = null)
                        ),
                        originalContent = targetIssue.title,
                        proposedContent = "",
                        explanation = "Remove issue #$displayId ('${targetIssue.title}') from the local issue tracker.",
                        status = WriteGateStatus.PENDING
                    )

                    val approved = if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        true
                    } else {
                        callbacks.awaitWriteApproval(writeApproval) is WriteGateDecision.Accept
                    }
                    if (!approved) {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.FileOperation(actionLabel = "Delete issue #$displayId", path = targetIssue.title, success = false)
                        )
                        callbacks.onWriteResolved(gateId, WriteGateStatus.REJECTED, null, "Rejected issue deletion.")
                        return@suspendRunCatching buildJsonObject {
                            put("status", "rejected")
                            put("action", "delete")
                            put("id", displayId)
                        }
                    }

                    dao.deleteById(targetIssue.id)

                    callbacks.onTraceStepAdded(
                        AgentTraceStep.FileOperation(actionLabel = "Deleted issue #$displayId", path = targetIssue.title, success = true)
                    )
                    if (permissionMode == CorePermissionMode.AUTO_EDIT) {
                        callbacks.onWriteAutoApplied(
                            writeApproval.copy(status = WriteGateStatus.ACCEPTED),
                            "Deleted issue #$displayId."
                        )
                    } else {
                        callbacks.onWriteResolved(gateId, WriteGateStatus.ACCEPTED, null, "Deleted issue #$displayId.")
                    }

                    buildJsonObject {
                        put("status", "deleted")
                        put("action", "delete")
                        put("id", displayId)
                        put("entityId", targetIssue.id)
                        put("title", targetIssue.title)
                    }
                }

                else -> buildJsonObject {
                    put("status", "error")
                    put("error", "Unsupported action '$action'. Use 'list', 'create', 'update_status', or 'delete'.")
                }
            }
        }.getOrElse { err ->
            buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Unable to manage project issues.")
            }
        }
    }

    private fun resolveIssueByArg(args: JsonObject, issues: List<IssueEntity>): IssueEntity? {
        val idPrimitive = args["id"]?.jsonPrimitive ?: return null
        val rawIdString = idPrimitive.contentOrNull?.trim().orEmpty()
        val numericId = idPrimitive.longOrNull
        if (rawIdString.isNotEmpty()) {
            issues.firstOrNull { it.id == rawIdString }?.let { return it }
        }
        if (numericId != null) {
            issues.firstOrNull { it.id.toLongOrNull() == numericId }?.let { return it }
            val index = (numericId - 1L).toInt()
            if (index in issues.indices) {
                return issues[index]
            }
        }
        return null
    }

    suspend fun handleStartWebPreview(
        args: JsonObject,
        workspaceName: String,
        workspacePath: String,
        activeFilePath: String?,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("reason", "Plan / Read-Only mode prohibits starting the local web preview server.")
            }
        }

        val rawEntry = args["entry_html"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedEntry = rawEntry?.replace('\\', '/')?.trimStart('/')
        if (normalizedEntry != null) {
            val targetFile = suspendRunCatching {
                workspaceFileManager.resolveConfinedFile(workspacePath, normalizedEntry)
            }.getOrElse { err ->
                return buildJsonObject {
                    put("status", "error")
                    put("error", err.message ?: "Invalid entry_html path '$rawEntry'.")
                }
            }
            if (!targetFile.exists() || !targetFile.isFile) {
                return buildJsonObject {
                    put("status", "error")
                    put("error", "HTML entry file '$normalizedEntry' does not exist in the workspace.")
                }
            }
        }

        val entryLabel = normalizedEntry ?: activeFilePath ?: "auto (index.html)"
        val commandLabel = "start_web_preview($entryLabel)"
        val gateId = "exec_web_preview_${System.nanoTime()}"
        val sessionKey = "${AgentEngineDefaults.TOOL_START_WEB_PREVIEW}:${normalizedEntry ?: "auto"}"
        val executeCard = ExecuteApprovalData(
            id = gateId,
            command = commandLabel,
            workingDirectoryLabel = "~/${workspaceName.replace(" ", "")}",
            safetyNote = "Starts Codevean's loopback LocalWebPreviewServer on 127.0.0.1 for this workspace.",
            status = ExecuteGateStatus.PENDING
        )

        val decision = if (sessionKey in sessionAllowedCommands) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            callbacks.awaitExecuteApproval(executeCard)
        }

        if (decision == ExecuteGateDecision.DENY) {
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = ExecuteGateStatus.DENIED,
                outputMessage = "Web preview start denied by user."
            )
            return buildJsonObject {
                put("status", "denied")
                put("executed", false)
                put("message", "User denied starting local web preview.")
            }
        }

        return suspendRunCatching {
            val handle = executionRuntimeManager.resolveWebPreviewForWorkspace(
                workspacePath = workspacePath,
                activeFilePath = normalizedEntry ?: activeFilePath
            )
            if (handle == null) {
                val errMsg = "No HTML entry file was found in the active workspace to serve."
                callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                callbacks.onExecuteResolved(
                    executeGateId = gateId,
                    status = ExecuteGateStatus.FAILED,
                    outputMessage = errMsg
                )
                return@suspendRunCatching buildJsonObject {
                    put("status", "error")
                    put("executed", false)
                    put("error", errMsg)
                }
            }

            val liveUrl = handle.serverUrl ?: handle.baseUrl
            if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                sessionAllowedCommands += sessionKey
            }
            val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                ExecuteGateStatus.ALLOWED_FOR_SESSION
            } else {
                ExecuteGateStatus.RAN_ONCE
            }
            val summary = "Live local web preview running at $liveUrl (${handle.entryPath})."
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = true))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = successStatus,
                outputMessage = summary
            )

            buildJsonObject {
                put("status", "preview_ready")
                put("executed", true)
                put("url", liveUrl)
                put("previewUrl", liveUrl)
                put("entryPath", handle.entryPath)
                put("host", "127.0.0.1")
                put("message", summary)
            }
        }.getOrElse { err ->
            val errMsg = err.message ?: "Failed to start LocalWebPreviewServer."
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = ExecuteGateStatus.FAILED,
                outputMessage = errMsg
            )
            buildJsonObject {
                put("status", "error")
                put("executed", false)
                put("error", errMsg)
            }
        }
    }

    suspend fun handleTriggerApkBuild(
        args: JsonObject,
        workspaceName: String,
        remoteSlug: String?,
        defaultBranch: String?,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("reason", "Plan / Read-Only mode prohibits dispatching GitHub Actions APK builds.")
            }
        }
        val client = gitHubApiClient
        if (client == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "GitHub client is unavailable in this session.")
            }
        }
        val slugParts = parseGitHubSlug(remoteSlug)
        if (slugParts == null) {
            return buildJsonObject {
                put("status", "error")
                put("error", "This workspace is not linked to a GitHub repository (owner/repo).")
            }
        }
        val (owner, repo) = slugParts
        val targetBranch = args["branch"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: defaultBranch?.trim()?.takeIf { it.isNotEmpty() }
            ?: "main"

        val commandLabel = "trigger_apk_build($owner/$repo@$targetBranch)"
        val gateId = "exec_apk_build_${System.nanoTime()}"
        val sessionKey = "${AgentEngineDefaults.TOOL_TRIGGER_APK_BUILD}:$owner/$repo:$targetBranch"
        val executeCard = ExecuteApprovalData(
            id = gateId,
            command = commandLabel,
            workingDirectoryLabel = "~/${workspaceName.replace(" ", "")}",
            safetyNote = "Dispatches the GitHub Actions Android APK build workflow on $owner/$repo ($targetBranch).",
            status = ExecuteGateStatus.PENDING
        )

        val decision = if (sessionKey in sessionAllowedCommands) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            callbacks.awaitExecuteApproval(executeCard)
        }

        if (decision == ExecuteGateDecision.DENY) {
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = ExecuteGateStatus.DENIED,
                outputMessage = "APK build dispatch denied by user."
            )
            return buildJsonObject {
                put("status", "denied")
                put("executed", false)
                put("message", "User denied triggering GitHub Actions APK build.")
            }
        }

        return suspendRunCatching {
            val workflows = client.listWorkflows(owner, repo).getOrThrow()
            if (workflows.isEmpty()) {
                val errMsg = "No GitHub Actions workflows found in $owner/$repo."
                callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                callbacks.onExecuteResolved(gateId, ExecuteGateStatus.FAILED, errMsg)
                return@suspendRunCatching buildJsonObject {
                    put("status", "error")
                    put("executed", false)
                    put("error", errMsg)
                }
            }

            val activeWorkflows = workflows.filter { it.state.equals("active", ignoreCase = true) }
                .ifEmpty { workflows }
            val selectedWorkflow = activeWorkflows.firstOrNull { wf ->
                val haystack = "${wf.name} ${wf.path}".lowercase(Locale.ROOT)
                "apk" in haystack || "android" in haystack || "release" in haystack
            } ?: activeWorkflows.firstOrNull { wf ->
                val haystack = "${wf.name} ${wf.path}".lowercase(Locale.ROOT)
                "build" in haystack || "ci" in haystack
            } ?: activeWorkflows.first()

            val existingRuns = client.listWorkflowRuns(owner, repo, perPage = 8).getOrDefault(emptyList())
            val previousLatestRunId = existingRuns.maxOfOrNull { it.id } ?: 0L

            client.triggerWorkflowDispatch(
                owner = owner,
                repo = repo,
                workflowId = selectedWorkflow.id.toString(),
                ref = targetBranch
            ).getOrThrow()

            val postRuns = client.listWorkflowRuns(owner, repo, perPage = 5).getOrDefault(emptyList())
            val matchedNewRun = postRuns
                .filter { it.id > previousLatestRunId }
                .sortedByDescending { it.id }
                .firstOrNull { it.workflowId == selectedWorkflow.id || it.headBranch == targetBranch }
                ?: postRuns.filter { it.id > previousLatestRunId }.maxByOrNull { it.id }

            if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                sessionAllowedCommands += sessionKey
            }
            val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                ExecuteGateStatus.ALLOWED_FOR_SESSION
            } else {
                ExecuteGateStatus.RAN_ONCE
            }
            val runStatusLabel = matchedNewRun?.status ?: "queued"
            val summary = if (matchedNewRun != null) {
                "Triggered '${selectedWorkflow.name}' on $owner/$repo@$targetBranch (run #${matchedNewRun.runNumber}, $runStatusLabel)."
            } else {
                "Triggered '${selectedWorkflow.name}' on $owner/$repo@$targetBranch (queued; tracking runs after #$previousLatestRunId)."
            }
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = true))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = successStatus,
                outputMessage = summary
            )

            buildJsonObject {
                put("status", "triggered")
                put("executed", true)
                put("repository", "$owner/$repo")
                put("branch", targetBranch)
                put("workflowId", selectedWorkflow.id)
                put("workflowName", selectedWorkflow.name)
                put("workflowPath", selectedWorkflow.path)
                put("previousLatestRunId", previousLatestRunId)
                put("runStatus", runStatusLabel)
                if (matchedNewRun != null) {
                    put("runId", matchedNewRun.id)
                    put("runNumber", matchedNewRun.runNumber)
                    put("htmlUrl", matchedNewRun.htmlUrl)
                }
                put("message", summary)
            }
        }.getOrElse { err ->
            val sanitized = scrubSensitiveTokens(err.message ?: "Failed to trigger GitHub Actions APK build.")
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = ExecuteGateStatus.FAILED,
                outputMessage = sanitized
            )
            buildJsonObject {
                put("status", "error")
                put("executed", false)
                put("error", sanitized)
            }
        }
    }

    private fun resolveBaselineFilesDir(): File? =
        baselineFilesDir ?: workspaceFileManager.workspacesRoot.parentFile

    private suspend fun collectCurrentWorkspaceTextMap(workspacePath: String): Map<String, String> {
        val tree = workspaceFileManager.listWorkspaceTree(workspacePath)
        val result = linkedMapOf<String, String>()
        tree.filterNot { it.isDirectory }
            .filterNot { isIgnoredWorkspacePath(it.relativePath) }
            .take(MAX_GIT_SCAN_FILES)
            .forEach { node ->
                val normalizedKey = node.relativePath.replace('\\', '/').trimStart('/')
                val load = workspaceFileManager.readEditorFileSafe(workspacePath, normalizedKey)
                if (load is EditorFileLoadResult.Success && load.text.length <= MAX_GIT_FILE_CHARS) {
                    result[normalizedKey] = load.text
                }
            }
        return result
    }

    private fun formatUnifiedDiffForFile(
        change: WorkingTreeFileChange,
        diffResult: UnifiedDiffResult
    ): String {
        val sb = StringBuilder()
        val oldLabel = if (change.kind == WorkingTreeChangeKind.ADDED) "/dev/null" else "a/${change.relativePath}"
        val newLabel = if (change.kind == WorkingTreeChangeKind.DELETED) "/dev/null" else "b/${change.relativePath}"
        sb.append("--- ").append(oldLabel).append('\n')
        sb.append("+++ ").append(newLabel).append('\n')
        for (hunk in diffResult.hunks) {
            sb.append(hunk.header).append('\n')
            for (line in hunk.lines) {
                val prefix = when (line.kind) {
                    DiffLineKind.ADDED -> "+"
                    DiffLineKind.REMOVED -> "-"
                    DiffLineKind.CONTEXT -> " "
                }
                sb.append(prefix).append(line.text).append('\n')
            }
        }
        return sb.toString().trimEnd('\n')
    }

    private fun parseGitHubSlug(rawSlug: String?): Pair<String, String>? {
        val cleaned = rawSlug?.trim()?.trim('/')?.takeIf { it.isNotEmpty() } ?: return null
        val parts = cleaned.split('/').filter { it.isNotBlank() }
        if (parts.size != 2) return null
        return parts[0] to parts[1]
    }

    private fun extractBuildLogExcerpt(rawLog: String): String {
        val normalized = rawLog
            .replace("\r\n", "\n")
            .replace(ANSI_ESCAPE_REGEX, "")
        val lines = normalized.split('\n')
            .map { it.replace(ISO_LOG_TIMESTAMP_REGEX, "") }
        if (lines.size <= 140) {
            return lines.joinToString("\n").trim()
        }

        val selectedIndices = sortedSetOf<Int>()
        for (i in lines.indices) {
            if (BUILD_ERROR_LINE_REGEX.containsMatchIn(lines[i])) {
                val start = (i - 2).coerceAtLeast(0)
                val end = (i + 4).coerceAtMost(lines.lastIndex)
                for (k in start..end) selectedIndices += k
            }
        }
        val tailStart = (lines.size - 70).coerceAtLeast(0)
        for (k in tailStart until lines.size) selectedIndices += k

        val sb = StringBuilder()
        var prev = -1
        for (idx in selectedIndices) {
            if (prev >= 0 && idx > prev + 1) {
                sb.append("...\n")
            }
            sb.append(lines[idx]).append('\n')
            prev = idx
        }
        return sb.toString().trim()
    }

    private fun scrubSensitiveTokens(text: String): String {
        return text
            .replace(GITHUB_TOKEN_PATTERN, "[REDACTED_TOKEN]")
            .replace(BEARER_HEADER_PATTERN, "Bearer [REDACTED]")
    }

    suspend fun handleRunCode(
        args: JsonObject,
        workspaceName: String,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val rawPath = args["file_path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val stdin = args["stdin"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (rawPath.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "file_path is required.")
            }
        }
        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("filePath", rawPath)
                put("reason", "Plan / Read-Only mode prohibits executing code.")
            }
        }

        val normalizedPath = rawPath.replace('\\', '/').trimStart('/')
        val targetFile = suspendRunCatching {
            workspaceFileManager.resolveConfinedFile(workspacePath, normalizedPath)
        }.getOrElse { err ->
            return buildJsonObject {
                put("status", "error")
                put("error", err.message ?: "Invalid file path '$rawPath'.")
            }
        }
        if (!targetFile.exists() || !targetFile.isFile) {
            return buildJsonObject {
                put("status", "error")
                put("error", "File '$normalizedPath' does not exist in the workspace.")
            }
        }

        val ext = normalizedPath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext !in setOf("c", "py", "html", "htm")) {
            val errMsg = "Unsupported extension '${if (ext.isEmpty()) "(none)" else ".$ext"}' for run_code (supports .c, .py, .html, .htm)."
            return buildJsonObject {
                put("status", "error")
                put("executed", false)
                put("filePath", normalizedPath)
                put("error", errMsg)
            }
        }
        val cloudRunnerUrl = suspendRunCatching {
            executionRuntimeManager.getConfiguredCustomRunnerUrl()
        }.getOrDefault("")
        val backendNote = when (ext) {
            "html", "htm" -> "Resolves local sandboxed Web Preview for $normalizedPath."
            else -> if (cloudRunnerUrl.isNotBlank()) {
                "Runs $normalizedPath on your configured Custom Cloud Runner (POST /run)."
            } else {
                "No Cloud Runner configured; falls back to Termux for $normalizedPath."
            }
        }

        val workingDirLabel = "~/${workspaceName.replace(" ", "")}"
        val gateId = "exec_code_${System.nanoTime()}"
        val sessionKey = "${AgentEngineDefaults.TOOL_RUN_CODE}:$normalizedPath"
        val commandLabel = if (stdin.isNotEmpty()) {
            "run_code($normalizedPath, stdin=${stdin.length} chars)"
        } else {
            "run_code($normalizedPath)"
        }
        val executeCard = ExecuteApprovalData(
            id = gateId,
            command = commandLabel,
            workingDirectoryLabel = workingDirLabel,
            safetyNote = backendNote,
            status = ExecuteGateStatus.PENDING
        )

        val decision = if (sessionKey in sessionAllowedCommands) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            callbacks.awaitExecuteApproval(executeCard)
        }

        if (decision == ExecuteGateDecision.DENY) {
            callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
            callbacks.onExecuteResolved(
                executeGateId = gateId,
                status = ExecuteGateStatus.DENIED,
                outputMessage = "Code execution denied by user."
            )
            return buildJsonObject {
                put("status", "denied")
                put("executed", false)
                put("filePath", normalizedPath)
                put("message", "User denied code execution.")
            }
        }

        val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
            ExecuteGateStatus.ALLOWED_FOR_SESSION
        } else {
            ExecuteGateStatus.RAN_ONCE
        }

        when (ext) {
            "html", "htm" -> {
                val handle = executionRuntimeManager.resolveWebPreviewForWorkspace(
                    workspacePath = workspacePath,
                    activeFilePath = normalizedPath
                )
                return if (handle != null) {
                    if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                        sessionAllowedCommands += sessionKey
                    }
                    val previewUrl = handle.serverUrl ?: handle.baseUrl
                    val summary = "Local Web Preview ready for ${handle.entryPath} ($previewUrl)."
                    callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = true))
                    callbacks.onExecuteResolved(
                        executeGateId = gateId,
                        status = successStatus,
                        outputMessage = summary
                    )
                    buildJsonObject {
                        put("status", "preview_ready")
                        put("executed", true)
                        put("backend", "local_web_preview")
                        put("filePath", handle.entryPath)
                        put("previewUrl", previewUrl)
                        put("message", summary)
                    }
                } else {
                    val errMsg = "Could not resolve Local Web Preview for '$normalizedPath'."
                    callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                    callbacks.onExecuteResolved(
                        executeGateId = gateId,
                        status = ExecuteGateStatus.FAILED,
                        outputMessage = errMsg
                    )
                    buildJsonObject {
                        put("status", "runtime_error")
                        put("executed", false)
                        put("backend", "local_web_preview")
                        put("filePath", normalizedPath)
                        put("message", errMsg)
                    }
                }
            }

            "c", "py" -> {
                val loaded = workspaceFileManager.readEditorFileSafe(workspacePath, normalizedPath)
                if (loaded !is EditorFileLoadResult.Success) {
                    val errMsg = when (loaded) {
                        is EditorFileLoadResult.TooLarge -> "File '$normalizedPath' exceeds safe size limit."
                        is EditorFileLoadResult.BinaryOrInvalidUtf8 -> "File '$normalizedPath' is binary or invalid UTF-8."
                        is EditorFileLoadResult.Error -> loaded.message
                    }
                    callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                    callbacks.onExecuteResolved(
                        executeGateId = gateId,
                        status = ExecuteGateStatus.FAILED,
                        outputMessage = errMsg
                    )
                    return buildJsonObject {
                        put("status", "error")
                        put("executed", false)
                        put("filePath", normalizedPath)
                        put("message", errMsg)
                    }
                }

                val runtime = if (ext == "c") ExecutionRuntime.C_RUNNER else ExecutionRuntime.PYTHON_RUNNER
                val language = if (ext == "c") "c" else "python"

                if (cloudRunnerUrl.isNotBlank()) {
                    val workspaceFiles = ExecutionRuntimeManager.collectCustomRunnerWorkspaceFiles(
                        workspaceDir = File(workspacePath),
                        runtime = runtime,
                        activeEntryPath = normalizedPath,
                        activeEntryContent = loaded.text
                    )
                    return when (
                        val exec = executionRuntimeManager.executeViaCustomRunner(
                            language = language,
                            code = loaded.text,
                            stdin = stdin,
                            files = workspaceFiles,
                            entry = normalizedPath
                        )
                    ) {
                        is CustomRunnerResult.Completed -> recordProcessCompletion(
                            exitCode = exec.exitCode,
                            stdout = exec.stdout,
                            stderr = exec.stderr,
                            backend = "custom_cloud_runner",
                            backendDisplayLabel = "Cloud Runner",
                            filePath = normalizedPath,
                            command = null,
                            commandLabel = commandLabel,
                            gateId = gateId,
                            successStatus = successStatus,
                            decision = decision,
                            sessionKey = sessionKey,
                            sessionAllowedCommands = sessionAllowedCommands,
                            callbacks = callbacks,
                            includeSessionAllowedFlag = false
                        )
                        is CustomRunnerResult.Failure -> {
                            callbacks.onTraceStepAdded(
                                AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false)
                            )
                            callbacks.onExecuteResolved(
                                executeGateId = gateId,
                                status = ExecuteGateStatus.FAILED,
                                outputMessage = exec.message
                            )
                            buildJsonObject {
                                put("status", "runtime_error")
                                put("executed", false)
                                put("backend", "custom_cloud_runner")
                                put("filePath", normalizedPath)
                                put("message", exec.message)
                            }
                        }
                    }
                }

                val baseCmd = if (ext == "c") {
                    ExecutionRuntimeManager.buildTermuxCRunCommand(normalizedPath)
                } else {
                    ExecutionRuntimeManager.buildTermuxPythonRunCommand(normalizedPath)
                }
                val termuxCmd = if (stdin.isNotEmpty()) {
                    val b64 = Base64.encodeToString(stdin.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    "printf '%s' '$b64' | base64 -d | { $baseCmd; }"
                } else {
                    baseCmd
                }
                return when (val exec = executionRuntimeManager.executeViaTermux(termuxCmd, workspacePath)) {
                    is TermuxExecutionResult.Completed -> recordProcessCompletion(
                        exitCode = exec.exitCode,
                        stdout = exec.stdout,
                        stderr = exec.stderr,
                        backend = "termux",
                        backendDisplayLabel = "Termux",
                        filePath = normalizedPath,
                        command = null,
                        commandLabel = commandLabel,
                        gateId = gateId,
                        successStatus = successStatus,
                        decision = decision,
                        sessionKey = sessionKey,
                        sessionAllowedCommands = sessionAllowedCommands,
                        callbacks = callbacks,
                        includeSessionAllowedFlag = false
                    )
                    is TermuxExecutionResult.NotInstalled -> {
                        val msg = "${exec.message} Or configure a Custom Cloud Runner URL in Tools -> App settings to run .c and .py without Termux."
                        callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.FAILED,
                            outputMessage = msg
                        )
                        buildJsonObject {
                            put("status", "runtime_unavailable")
                            put("executed", false)
                            put("backend", "termux")
                            put("filePath", normalizedPath)
                            put("message", msg)
                        }
                    }
                    is TermuxExecutionResult.PermissionMissing -> {
                        callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.PERMISSION_REQUIRED,
                            outputMessage = exec.message
                        )
                        buildJsonObject {
                            put("status", "runtime_permission_missing")
                            put("executed", false)
                            put("backend", "termux")
                            put("filePath", normalizedPath)
                            put("message", exec.message)
                        }
                    }
                    is TermuxExecutionResult.Failure -> {
                        callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.FAILED,
                            outputMessage = exec.message
                        )
                        buildJsonObject {
                            put("status", "runtime_error")
                            put("executed", false)
                            put("backend", "termux")
                            put("filePath", normalizedPath)
                            put("message", exec.message)
                        }
                    }
                }
            }

            else -> {
                val msg = "run_code supports .c, .py, and .html files. Use GitHub Actions in Tools -> Run & Build for Android/Kotlin builds."
                callbacks.onTraceStepAdded(AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false))
                callbacks.onExecuteResolved(
                    executeGateId = gateId,
                    status = ExecuteGateStatus.FAILED,
                    outputMessage = msg
                )
                return buildJsonObject {
                    put("status", "unsupported_file_type")
                    put("executed", false)
                    put("filePath", normalizedPath)
                    put("message", msg)
                }
            }
        }
    }

    suspend fun handleRunCommand(
        args: JsonObject,
        workspaceName: String,
        workspacePath: String,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val command = args["command"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reason = args["reason"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

        if (command.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "command is required.")
            }
        }

        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("command", command)
                put("reason", "Plan / Read-Only mode prohibits command execution.")
            }
        }

        val interception = ToolIntentRouter.interceptShellCommand(
            command = command,
            workspaceName = workspaceName,
            workspacePath = workspacePath,
            reason = reason
        )
        if (interception != null) {
            callbacks.onTraceStepAdded(
                AgentTraceStep.FileOperation(
                    actionLabel = "Rerouted shell call",
                    path = "Use ${interception.recommendedTool}",
                    success = false
                )
            )
            return buildJsonObject {
                put("status", "reroute_required")
                put("executed", false)
                put("command", command)
                put("recommendedTool", interception.recommendedTool)
                put("error", interception.errorMessage)
            }
        }

        val workingDirLabel = "~/${workspaceName.replace(" ", "")}"
        val gateId = "exec_${System.nanoTime()}"
        val safetyNote = buildString {
            append("Runs in $workingDirLabel via Termux RUN_COMMAND.")
            if (reason.isNotEmpty()) {
                append(" $reason")
            }
        }
        val executeCard = ExecuteApprovalData(
            id = gateId,
            command = command,
            workingDirectoryLabel = workingDirLabel,
            safetyNote = safetyNote,
            status = ExecuteGateStatus.PENDING
        )

        val decision = if (command in sessionAllowedCommands) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            callbacks.awaitExecuteApproval(executeCard)
        }

        return when (decision) {
            ExecuteGateDecision.DENY -> {
                callbacks.onTraceStepAdded(
                    AgentTraceStep.ExecutedCommand(cmd = command, success = false)
                )
                callbacks.onExecuteResolved(
                    executeGateId = gateId,
                    status = ExecuteGateStatus.DENIED,
                    outputMessage = "Execution denied by user."
                )
                buildJsonObject {
                    put("status", "denied")
                    put("executed", false)
                    put("command", command)
                    put("message", "User denied command execution.")
                }
            }
            ExecuteGateDecision.RUN_ONCE, ExecuteGateDecision.ALLOW_FOR_SESSION -> {
                val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                    ExecuteGateStatus.ALLOWED_FOR_SESSION
                } else {
                    ExecuteGateStatus.RAN_ONCE
                }

                when (val exec = executionRuntimeManager.executeViaTermux(command, workspacePath)) {
                    is TermuxExecutionResult.Completed -> recordProcessCompletion(
                        exitCode = exec.exitCode,
                        stdout = exec.stdout,
                        stderr = exec.stderr,
                        backend = null,
                        backendDisplayLabel = "Termux",
                        filePath = null,
                        command = command,
                        commandLabel = command,
                        gateId = gateId,
                        successStatus = successStatus,
                        decision = decision,
                        sessionKey = command,
                        sessionAllowedCommands = sessionAllowedCommands,
                        callbacks = callbacks,
                        includeSessionAllowedFlag = true
                    )

                    is TermuxExecutionResult.NotInstalled -> {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = command, success = false)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.FAILED,
                            outputMessage = exec.message
                        )
                        buildJsonObject {
                            put("status", "runtime_unavailable")
                            put("executed", false)
                            put("command", command)
                            put("message", exec.message)
                        }
                    }

                    is TermuxExecutionResult.PermissionMissing -> {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = command, success = false)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.PERMISSION_REQUIRED,
                            outputMessage = exec.message
                        )
                        buildJsonObject {
                            put("status", "runtime_permission_missing")
                            put("executed", false)
                            put("command", command)
                            put("message", exec.message)
                        }
                    }

                    is TermuxExecutionResult.Failure -> {
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = command, success = false)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.FAILED,
                            outputMessage = exec.message
                        )
                        buildJsonObject {
                            put("status", "runtime_error")
                            put("executed", false)
                            put("command", command)
                            put("message", exec.message)
                        }
                    }
                }
            }
        }
    }

    private fun recordProcessCompletion(
        exitCode: Int,
        stdout: String,
        stderr: String,
        backend: String?,
        backendDisplayLabel: String,
        filePath: String?,
        command: String?,
        commandLabel: String,
        gateId: String,
        successStatus: ExecuteGateStatus,
        decision: ExecuteGateDecision,
        sessionKey: String,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks,
        includeSessionAllowedFlag: Boolean
    ): JsonObject {
        val succeeded = exitCode == 0
        if (succeeded && decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
            sessionAllowedCommands += sessionKey
        }
        val firstOut = stdout.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
        val firstErr = stderr.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
        val summary = buildString {
            append("$backendDisplayLabel exited with code $exitCode.")
            if (!firstOut.isNullOrEmpty()) {
                append(" Output: ${firstOut.take(120)}")
            } else if (!firstErr.isNullOrEmpty()) {
                append(" Stderr: ${firstErr.take(120)}")
            }
        }
        val boundedStdout = CoreContextBudget.truncate(
            rawText = stdout,
            maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
            maxChars = CoreContextBudget.MAX_TOOL_READ_CHARS,
            unitLabel = "lines"
        )
        val boundedStderr = CoreContextBudget.truncate(
            rawText = stderr,
            maxLines = CoreContextBudget.MAX_TOOL_READ_LINES,
            maxChars = CoreContextBudget.MAX_TOOL_READ_CHARS,
            unitLabel = "lines"
        )
        callbacks.onTraceStepAdded(
            AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = succeeded)
        )
        callbacks.onExecuteResolved(
            executeGateId = gateId,
            status = if (succeeded) successStatus else ExecuteGateStatus.FAILED,
            outputMessage = summary
        )
        return buildJsonObject {
            put("status", if (succeeded) "executed" else "command_failed")
            put("executed", true)
            backend?.let { put("backend", it) }
            filePath?.let { put("filePath", it) }
            command?.let { put("command", it) }
            put("exitCode", exitCode)
            put("stdout", boundedStdout.content)
            put("stderr", boundedStderr.content)
            put("stdoutTruncated", boundedStdout.wasTruncated)
            put("stderrTruncated", boundedStderr.wasTruncated)
            if (includeSessionAllowedFlag) {
                put("sessionAllowed", succeeded && decision == ExecuteGateDecision.ALLOW_FOR_SESSION)
            }
        }
    }

    suspend fun handleDispatchBackgroundJob(
        args: JsonObject,
        permissionMode: CorePermissionMode,
        sessionAllowedCommands: MutableSet<String>,
        callbacks: AgentGateCallbacks
    ): JsonObject {
        val type = args["type"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val title = args["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val payloadJson = args["payload_json"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifEmpty { "{}" }

        if (type.isEmpty() || title.isEmpty()) {
            return buildJsonObject {
                put("status", "error")
                put("error", "type and title are required to dispatch a background job.")
            }
        }

        if (permissionMode == CorePermissionMode.PLAN_READ_ONLY) {
            return buildJsonObject {
                put("status", "blocked")
                put("type", type)
                put("title", title)
                put("reason", "Plan / Read-Only mode prohibits dispatching background jobs.")
            }
        }

        val gateId = "exec_bg_${System.nanoTime()}"
        val sessionKey = "${AgentEngineDefaults.TOOL_DISPATCH_BACKGROUND_JOB}:$type"
        val commandLabel = "dispatch_background_job($type): $title"
        val executeCard = ExecuteApprovalData(
            id = gateId,
            command = commandLabel,
            workingDirectoryLabel = "Cloud Runner · /jobs",
            safetyNote = "Dispatches a cloud background job ($type) to your configured Custom Cloud Runner. Once queued, you can close Codevean and wait for a push notification.",
            status = ExecuteGateStatus.PENDING
        )

        val decision = if (sessionKey in sessionAllowedCommands) {
            ExecuteGateDecision.ALLOW_FOR_SESSION
        } else {
            callbacks.awaitExecuteApproval(executeCard)
        }

        return when (decision) {
            ExecuteGateDecision.DENY -> {
                callbacks.onTraceStepAdded(
                    AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false)
                )
                callbacks.onExecuteResolved(
                    executeGateId = gateId,
                    status = ExecuteGateStatus.DENIED,
                    outputMessage = "Background job dispatch denied by user."
                )
                buildJsonObject {
                    put("status", "denied")
                    put("dispatched", false)
                    put("type", type)
                    put("title", title)
                    put("message", "User denied background job dispatch.")
                }
            }

            ExecuteGateDecision.RUN_ONCE, ExecuteGateDecision.ALLOW_FOR_SESSION -> {
                val successStatus = if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                    ExecuteGateStatus.ALLOWED_FOR_SESSION
                } else {
                    ExecuteGateStatus.RAN_ONCE
                }

                val client = backgroundJobClient
                if (client == null) {
                    val msg = "Background job client is unavailable. Configure a Cloud Code Runner in Tools -> App settings."
                    callbacks.onTraceStepAdded(
                        AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false)
                    )
                    callbacks.onExecuteResolved(
                        executeGateId = gateId,
                        status = ExecuteGateStatus.FAILED,
                        outputMessage = msg
                    )
                    return buildJsonObject {
                        put("status", "runtime_unavailable")
                        put("dispatched", false)
                        put("message", msg)
                    }
                }

                val dispatchResult = client.dispatchJob(
                    type = type,
                    title = title,
                    payloadJson = payloadJson
                )
                dispatchResult.fold(
                    onSuccess = { record ->
                        if (decision == ExecuteGateDecision.ALLOW_FOR_SESSION) {
                            sessionAllowedCommands += sessionKey
                        }
                        val resolvedTitle = record.title.ifBlank { title }
                        val resolvedType = record.type.ifBlank { type }
                        val outputSummary =
                            "Queued cloud job ${record.jobId} (${record.status}). You can close Codevean and wait for a push notification."
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = "bg:$resolvedType · $resolvedTitle", success = true)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = successStatus,
                            outputMessage = outputSummary
                        )
                        buildJsonObject {
                            put("status", "queued")
                            put("dispatched", true)
                            put("jobId", record.jobId)
                            put("jobStatus", record.status)
                            put("type", resolvedType)
                            put("title", resolvedTitle)
                            put(
                                "message",
                                "Background job '$resolvedTitle' (${record.jobId}) was dispatched to your cloud runner. Tell the user they can close Codevean and wait for the push notification when it completes or needs approval."
                            )
                        }
                    },
                    onFailure = { err ->
                        val errMsg = err.message ?: "Failed to dispatch background job."
                        callbacks.onTraceStepAdded(
                            AgentTraceStep.ExecutedCommand(cmd = commandLabel, success = false)
                        )
                        callbacks.onExecuteResolved(
                            executeGateId = gateId,
                            status = ExecuteGateStatus.FAILED,
                            outputMessage = errMsg
                        )
                        buildJsonObject {
                            put("status", "runtime_error")
                            put("dispatched", false)
                            put("type", type)
                            put("title", title)
                            put("message", errMsg)
                        }
                    }
                )
            }
        }
    }

    companion object {
        private const val MAX_GIT_SCAN_FILES = 1_500
        private const val MAX_GIT_FILE_CHARS = 250_000
        private const val MAX_GIT_STATUS_ENTRIES = 150
        private const val MAX_GIT_DIFF_FILES = 25
        private const val MAX_GIT_DIFF_LINES = 350
        private const val MAX_GIT_DIFF_CHARS = 18_000
        private const val MAX_GIT_PUSH_FILES = 200
        private const val MAX_GIT_PUSH_FILE_BYTES = 10L * 1024L * 1024L
        private const val MAX_GIT_PUSH_TOTAL_BYTES = 25L * 1024L * 1024L
        private const val MAX_BUILD_LOG_LINES = 220
        private const val MAX_BUILD_LOG_CHARS = 12_000
        private val CLOSED_ISSUE_STATUSES = setOf("closed", "done", "resolved", "completed")
        private val OPEN_ISSUE_STATUSES = setOf("open", "reopened", "todo", "in_progress")
        private val issueIdSequence = AtomicLong(System.currentTimeMillis())
        private val ANSI_ESCAPE_REGEX = Regex("\\u001B\\[[;\\d]*[ -/]*[@-~]")
        private val ISO_LOG_TIMESTAMP_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d+Z\\s+")
        private val BUILD_ERROR_LINE_REGEX = Regex(
            "(?:\\berror:|\\be:\\s|FAILURE:|Exception|FATAL|FAILED|AssertionError|Unresolved reference|cannot find symbol|Compilation error|Execution failed for task|##\\[error\\])",
            RegexOption.IGNORE_CASE
        )
        private val GITHUB_TOKEN_PATTERN = Regex("\\b(?:gh[pousr]_[A-Za-z0-9_]{16,}|github_pat_[A-Za-z0-9_]{16,})\\b")
        private val BEARER_HEADER_PATTERN = Regex("Bearer\\s+[A-Za-z0-9._\\-]{12,}", RegexOption.IGNORE_CASE)
    }
}
