package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.WorkflowFailureLogReport
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.workspace.EditorFileLoadResult
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.weave.CodeDiagnosticsEngine
import java.net.ConnectException
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class ContextInjectionPayload(
    val prompt: String,
    val badges: List<String>,
    val truncationSummary: String?
)

/**
 * Pure prompt-enrichment, Markdown stream finalization, workflow-log diagnosis formatting,
 * and error/timestamp helpers extracted from `CoreViewModel`.
 */
internal object CoreContextPromptBuilder {

    private const val MAX_DIAGNOSTIC_SCAN_FILES = 15

    const val CONTINUE_AGENT_TURN_PROMPT =
        "Continue from where you stopped and finish the remaining edits without re-reading already inspected files."
    const val GITHUB_SESSION_EXPIRED_TITLE = "GitHub session expired"
    const val GITHUB_SESSION_EXPIRED_MESSAGE =
        "Your GitHub session expired — tap below to reconnect."
    const val STOPPED_BY_USER_MARKER = "> [!ALERT] Stopped by user before completion."
    const val STREAM_INTERRUPTED_MARKER = "> [!ALERT] Connection interrupted. Partial response preserved."
    private const val MAX_CONTINUATION_CONTEXT_CHARS = 1_100

    fun buildContinuationContextBlock(state: TurnContinuationState): String {
        val inspected = state.inspectedPaths
            .filter { !it.contains(':') }
            .take(20)
        val modified = state.modifiedPaths.take(15)
        val plan = state.activePlanSteps.take(8)
        val summaries = state.recentToolSummaries.takeLast(5)
        val nextMilestone = state.nextMilestoneLabel?.trim()?.takeIf { it.isNotEmpty() }
            ?: plan.firstOrNull {
                it.status == PlanStepStatus.IN_PROGRESS || it.status == PlanStepStatus.PENDING
            }?.label
        if (nextMilestone == null && inspected.isEmpty() && modified.isEmpty() &&
            plan.isEmpty() && summaries.isEmpty()
        ) {
            return ""
        }
        val raw = buildString {
            appendLine("<continuation_context>")
            if (nextMilestone != null) {
                appendLine("Resume immediately at unfinished milestone: $nextMilestone")
            }
            if (inspected.isNotEmpty()) {
                appendLine("Already inspected (safe to edit without re-reading): ${inspected.joinToString(", ")}")
            }
            if (modified.isNotEmpty()) {
                appendLine("Created / modified so far: ${modified.joinToString(", ")}")
            }
            if (plan.isNotEmpty()) {
                appendLine("Active plan:")
                plan.forEach { step ->
                    appendLine("- [${step.status.name.lowercase()}] ${step.label}")
                }
            }
            if (summaries.isNotEmpty()) {
                appendLine("Recent tool outcomes:")
                summaries.forEach { s -> appendLine("- ${s.take(120)}") }
            }
            append("</continuation_context>")
        }
        return if (raw.length <= MAX_CONTINUATION_CONTEXT_CHARS) {
            raw
        } else {
            raw.take(MAX_CONTINUATION_CONTEXT_CHARS - 26) + "\n</continuation_context>"
        }
    }

    val TIME_SHORT_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
    private val WEEKDAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE")
    private val MONTH_DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")

    private val UNBOUND_FILE_TOKEN_REGEX = Regex("(^|\\s)@file(?=\\s|$|[.,!?;:])", RegexOption.IGNORE_CASE)
    private val UNBOUND_FOLDER_TOKEN_REGEX = Regex("(^|\\s)@folder(?=\\s|$|[.,!?;:])", RegexOption.IGNORE_CASE)
    private val UNBOUND_TERMINAL_TOKEN_REGEX = Regex("(^|\\s)@terminal(?=\\s|$|[.,!?;:])", RegexOption.IGNORE_CASE)

    suspend fun buildContextEnrichedPrompt(
        workspaceFileManager: WorkspaceFileManager,
        rawPrompt: String,
        chips: Set<ComposerContextChip>,
        attachments: List<ComposerAttachment>,
        workspacePath: String?,
        activeFilePath: String?
    ): ContextInjectionPayload {
        val blocks = mutableListOf<String>()
        val badges = mutableListOf<String>()
        val truncatedSources = mutableListOf<String>()

        val effectiveChips = resolveEffectiveContextChips(
            rawPrompt = rawPrompt,
            selectedChips = chips
        )

        if (effectiveChips.isNotEmpty() && !workspacePath.isNullOrBlank()) {
            if (ComposerContextChip.FILE in effectiveChips) {
                val targetPath = activeFilePath?.takeIf { it.isNotBlank() } ?: suspendRunCatching {
                    workspaceFileManager.listWorkspaceTree(workspacePath)
                        .firstOrNull { !it.isDirectory }
                        ?.relativePath
                }.getOrNull()

                var fileTruncated = false
                if (!targetPath.isNullOrBlank()) {
                    when (val load = workspaceFileManager.readEditorFileSafe(workspacePath, targetPath)) {
                        is EditorFileLoadResult.Success -> {
                            val bounded = CoreContextBudget.truncate(
                                rawText = load.text,
                                maxLines = CoreContextBudget.MAX_FILE_CONTEXT_LINES,
                                maxChars = CoreContextBudget.MAX_FILE_CONTEXT_CHARS,
                                unitLabel = "lines"
                            )
                            fileTruncated = bounded.wasTruncated
                            if (fileTruncated) {
                                truncatedSources += "@file (${bounded.includedLines}/${bounded.totalLines} lines)"
                            }
                            blocks += "<attached_file path=\"$targetPath\" truncated=\"${bounded.wasTruncated}\">\n${bounded.content}\n</attached_file>"
                        }
                        is EditorFileLoadResult.TooLarge -> {
                            fileTruncated = true
                            val kb = (load.sizeBytes / 1024L).coerceAtLeast(1L)
                            truncatedSources += "@file (skipped >1 MB)"
                            blocks += "<attached_file path=\"$targetPath\" skipped=\"too_large\">\n[File skipped: $kb KB exceeds 1 MB context cap]\n</attached_file>"
                        }
                        is EditorFileLoadResult.BinaryOrInvalidUtf8 -> {
                            truncatedSources += "@file (binary skipped)"
                            blocks += "<attached_file path=\"$targetPath\" skipped=\"binary\">\n[File skipped: binary or non-UTF-8 content]\n</attached_file>"
                        }
                        is EditorFileLoadResult.Error -> Unit
                    }
                }
                val fileBadge = if (!targetPath.isNullOrBlank()) {
                    "${ComposerContextChip.FILE.tag}:$targetPath"
                } else {
                    ComposerContextChip.FILE.tag
                }
                badges += if (fileTruncated) "$fileBadge (truncated)" else fileBadge
            }

            if (ComposerContextChip.FOLDER in effectiveChips) {
                var folderTruncated = false
                suspendRunCatching {
                    val allEntries = workspaceFileManager.listWorkspaceTree(workspacePath)
                        .map { node ->
                            if (node.isDirectory) "${node.relativePath}/" else node.relativePath
                        }
                    if (allEntries.isNotEmpty()) {
                        val bounded = CoreContextBudget.truncate(
                            rawText = allEntries.joinToString("\n"),
                            maxLines = CoreContextBudget.MAX_FOLDER_ENTRIES,
                            maxChars = CoreContextBudget.MAX_FOLDER_CHARS,
                            unitLabel = "entries"
                        )
                        folderTruncated = bounded.wasTruncated
                        if (folderTruncated) {
                            truncatedSources += "@folder (${bounded.includedLines}/${bounded.totalLines} entries)"
                        }
                        blocks += "<attached_workspace_tree truncated=\"${bounded.wasTruncated}\">\n${bounded.content}\n</attached_workspace_tree>"
                    }
                }
                badges += if (folderTruncated) "${ComposerContextChip.FOLDER.tag} (truncated)" else ComposerContextChip.FOLDER.tag
            }

            if (ComposerContextChip.TERMINAL in effectiveChips) {
                var terminalTruncated = false
                suspendRunCatching {
                    val nodes = workspaceFileManager.listWorkspaceTree(workspacePath)
                    val fileContents = mutableMapOf<String, String>()
                    nodes.filterNot { it.isDirectory }.take(MAX_DIAGNOSTIC_SCAN_FILES).forEach { node ->
                        val load = workspaceFileManager.readEditorFileSafe(workspacePath, node.relativePath)
                        if (load is EditorFileLoadResult.Success) {
                            fileContents[node.relativePath] = load.text
                        }
                    }
                    val diagnostics = fileContents.flatMap { (path, content) ->
                        CodeDiagnosticsEngine.analyze(path, content)
                    }
                    val rawDiag = if (diagnostics.isEmpty()) {
                        "0 static diagnostics across ${fileContents.size} workspace files."
                    } else {
                        diagnostics.joinToString("\n") { d ->
                            "${d.filePath}:${d.line}:${d.column} — ${d.message}"
                        }
                    }
                    val bounded = CoreContextBudget.truncate(
                        rawText = rawDiag,
                        maxLines = CoreContextBudget.MAX_TERMINAL_DIAGNOSTIC_LINES,
                        maxChars = CoreContextBudget.MAX_TERMINAL_CHARS,
                        unitLabel = "diagnostics"
                    )
                    terminalTruncated = bounded.wasTruncated
                    if (terminalTruncated) {
                        truncatedSources += "@terminal (${bounded.includedLines}/${bounded.totalLines} lines)"
                    }
                    blocks += "<attached_terminal_diagnostics truncated=\"${bounded.wasTruncated}\">\n${bounded.content}\n</attached_terminal_diagnostics>"
                }
                badges += if (terminalTruncated) "${ComposerContextChip.TERMINAL.tag} (truncated)" else ComposerContextChip.TERMINAL.tag
            }
        } else if (effectiveChips.isNotEmpty()) {
            badges += effectiveChips.map { it.tag }
        }

        attachments.forEach { attachment ->
            when (attachment.kind) {
                CoreAttachmentKind.FILE -> {
                    val text = attachment.textContent
                    if (!text.isNullOrBlank()) {
                        val bounded = CoreContextBudget.truncate(
                            rawText = text,
                            maxLines = CoreContextBudget.MAX_FILE_CONTEXT_LINES,
                            maxChars = CoreContextBudget.MAX_FILE_CONTEXT_CHARS,
                            unitLabel = "lines"
                        )
                        if (bounded.wasTruncated) {
                            truncatedSources += "${attachment.displayName} (truncated)"
                        }
                        badges += if (bounded.wasTruncated) "${attachment.badgeTag} (truncated)" else attachment.badgeTag
                        blocks += "<attached_device_file name=\"${attachment.displayName}\" truncated=\"${bounded.wasTruncated}\">\n${bounded.content}\n</attached_device_file>"
                    } else if (!attachment.inlineDataBase64.isNullOrBlank()) {
                        badges += attachment.badgeTag
                        blocks += "<attached_binary_file name=\"${attachment.displayName}\" mime=\"${attachment.inlineDataMimeType}\" />"
                    }
                }
                CoreAttachmentKind.GITHUB_REPO -> {
                    val summary = attachment.textContent
                    if (!summary.isNullOrBlank()) {
                        val bounded = CoreContextBudget.truncate(
                            rawText = summary,
                            maxLines = CoreContextBudget.MAX_FILE_CONTEXT_LINES,
                            maxChars = CoreContextBudget.MAX_FILE_CONTEXT_CHARS,
                            unitLabel = "lines"
                        )
                        if (bounded.wasTruncated) {
                            truncatedSources += "${attachment.displayName} (truncated)"
                        }
                        badges += if (bounded.wasTruncated) "${attachment.badgeTag} (truncated)" else attachment.badgeTag
                        blocks += "<attached_github_repo name=\"${attachment.displayName}\" truncated=\"${bounded.wasTruncated}\">\n${bounded.content}\n</attached_github_repo>"
                    }
                }
                CoreAttachmentKind.CAMERA,
                CoreAttachmentKind.PHOTO -> {
                    badges += attachment.badgeTag
                    blocks += "<attached_image name=\"${attachment.displayName}\" source=\"${attachment.kind.name.lowercase()}\" />"
                }
            }
        }

        val prompt = if (blocks.isEmpty()) {
            rawPrompt
        } else {
            buildString {
                blocks.forEach { block ->
                    appendLine(block)
                    appendLine()
                }
                append(rawPrompt)
            }
        }
        val summary = if (truncatedSources.isNotEmpty()) {
            "Context capped to protect quota: ${truncatedSources.joinToString(", ")}"
        } else {
            null
        }
        return ContextInjectionPayload(
            prompt = prompt,
            badges = badges,
            truncationSummary = summary
        )
    }

    fun classifyThreadGroup(
        timestampMs: Long,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): ThreadGroup {
        val date = Instant.ofEpochMilli(timestampMs).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when {
            date == today -> ThreadGroup.TODAY
            !date.isBefore(today.minusDays(7)) -> ThreadGroup.PAST_7_DAYS
            else -> ThreadGroup.OLDER
        }
    }

    fun formatThreadTimestamp(
        timestampMs: Long,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        val diffMin = ((nowMs - timestampMs) / 60_000L).coerceAtLeast(0L)
        val zoned = Instant.ofEpochMilli(timestampMs).atZone(zone)
        val date = zoned.toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when {
            diffMin < 1L -> "Just now"
            date == today -> TIME_SHORT_FORMATTER.format(zoned)
            date == today.minusDays(1) -> "Yesterday"
            !date.isBefore(today.minusDays(7)) -> WEEKDAY_FORMATTER.format(zoned)
            else -> MONTH_DAY_FORMATTER.format(zoned)
        }
    }

    fun resolveEffectiveContextChips(
        rawPrompt: String,
        selectedChips: Set<ComposerContextChip>
    ): Set<ComposerContextChip> {
        val resolved = selectedChips.toMutableSet()
        if (UNBOUND_FILE_TOKEN_REGEX.containsMatchIn(rawPrompt)) {
            resolved += ComposerContextChip.FILE
        }
        if (UNBOUND_FOLDER_TOKEN_REGEX.containsMatchIn(rawPrompt)) {
            resolved += ComposerContextChip.FOLDER
        }
        if (UNBOUND_TERMINAL_TOKEN_REGEX.containsMatchIn(rawPrompt)) {
            resolved += ComposerContextChip.TERMINAL
        }
        return resolved
    }

    fun resolveStreamFailureText(currentText: String): String {
        if (currentText.isBlank()) return ""
        return finalizePartialMarkdown(
            rawText = currentText,
            appendMarker = STREAM_INTERRUPTED_MARKER
        )
    }

    fun finalizePartialMarkdown(
        rawText: String,
        appendMarker: String? = null
    ): String {
        var cleaned = rawText.trimEnd()
        if (cleaned.isEmpty()) {
            return appendMarker.orEmpty()
        }

        val lines = cleaned.replace("\r\n", "\n").split("\n")
        var inCodeFence = false
        var inMathFence = false
        for (line in lines) {
            val trimmed = line.trim()
            if (!inMathFence && trimmed.startsWith("```")) {
                inCodeFence = !inCodeFence
            } else if (!inCodeFence && trimmed == "$$") {
                inMathFence = !inMathFence
            } else if (!inCodeFence && trimmed.startsWith("$$") && trimmed.endsWith("$$") && trimmed.length > 4) {
                // Single-line display math $$...$$ is self-closing
            } else if (!inCodeFence && (trimmed.startsWith("$$") || trimmed.endsWith("$$"))) {
                inMathFence = !inMathFence
            }
        }

        if (inCodeFence) {
            cleaned = "$cleaned\n```"
        }
        if (inMathFence) {
            cleaned = "$cleaned\n$$"
        }

        if (!appendMarker.isNullOrBlank() && !cleaned.endsWith(appendMarker)) {
            cleaned = "$cleaned\n\n$appendMarker"
        }
        return cleaned
    }

    fun buildWorkflowFailureDiagnosisPrompt(report: WorkflowFailureLogReport): String {
        val safeExcerpt = GitHubApiClient.redactSensitiveTokens(report.logExcerpt)
            .take(6_000)
            .ifBlank { "No log excerpt available. Call get_build_logs(run_id=${report.runId}) to inspect." }
        val runLabel = if (report.runNumber > 0) {
            "Run #${report.runNumber} (ID ${report.runId})"
        } else {
            "Run ID ${report.runId}"
        }
        val shaSuffix = report.headSha.takeIf { it.isNotBlank() }?.let { " · commit `${it.take(10)}`" }.orEmpty()
        val failedStepsSummary = if (report.failedJobs.isNotEmpty()) {
            report.failedJobs.joinToString("; ") { job ->
                val steps = job.failedStepNames.joinToString(", ").ifBlank { job.conclusion ?: "failure" }
                "${job.jobName} -> [$steps]"
            }
        } else {
            listOfNotNull(report.primaryFailedJobName, report.primaryFailedStepName)
                .joinToString(" -> ")
                .ifBlank { "conclusion=${report.conclusion ?: "failure"}" }
        }

        val extractedFiles = ExecutionRuntimeManager
            .extractErrorFileReferences(errorText = safeExcerpt)

        return buildString {
            appendLine("GitHub Actions workflow **${report.workflowName}** failed on `${report.owner}/${report.repo}` ($runLabel, branch `${report.branch}`$shaSuffix).")
            appendLine("Failed job / step: **$failedStepsSummary**")
            if (extractedFiles.isNotEmpty()) {
                appendLine()
                appendLine("Referenced file(s) from failure logs:")
                extractedFiles.forEach { hint ->
                    val lineSuffix = hint.line?.let { " (line $it)" }.orEmpty()
                    appendLine("- `${hint.path}`$lineSuffix")
                }
            }
            appendLine()
            appendLine("Extracted failure logs:")
            appendLine("```text")
            appendLine(safeExcerpt)
            appendLine("```")
            appendLine()
            if (extractedFiles.size == 1) {
                val only = extractedFiles.first()
                append("Open `${only.path}` immediately on Turn 1 with `read_file` (do not scan the entire workspace), identify the root cause, and apply targeted edits (`patch_file`) to fix it.")
            } else if (extractedFiles.size > 1) {
                val paths = extractedFiles.joinToString(", ") { "`${it.path}`" }
                append("Open $paths immediately on Turn 1 with `read_files` (do not scan the entire workspace), identify the root cause, and apply targeted edits (`patch_file`) to fix it.")
            } else {
                append("Please inspect the referenced files in this workspace (`read_file` / `read_files` / `search_files`), identify the root cause of the build failure, and propose targeted edits (`patch_file` / `propose_edit`) to fix it.")
            }
        }
    }

    fun isGitHubBackedProvider(provider: AiProvider): Boolean =
        provider == AiProvider.CODEVEAN_CLOUD || provider == AiProvider.GITHUB_COPILOT

    fun classifyStreamExceptionTitleAndMessage(err: Throwable): Pair<String, String> {
        val causes = generateSequence(err) { it.cause }.take(8).toList()
        return when {
            causes.any { it is UnknownHostException } ->
                "Offline — no internet connection" to
                    "Cannot reach the AI service while offline. Connect to the internet and try again."
            causes.any { it is ConnectException } ->
                "Connection failed" to
                    "Could not connect to the AI server. Check your network or endpoint settings and retry."
            else ->
                "Core request interrupted" to
                    (err.message?.takeIf { it.isNotBlank() } ?: "Connection dropped while streaming response.")
        }
    }

    fun isCloudOrCopilot401(
        provider: AiProvider,
        error: GeminiApiException
    ): Boolean = isGitHubBackedProvider(provider) &&
        error is GeminiApiException.InvalidApiKey &&
        (error.httpCode == 401 || error.httpCode == 403)
}
