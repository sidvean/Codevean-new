package com.sidvean.codevean.feature.core

import androidx.compose.runtime.Immutable
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.AiProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

const val MAKE_PROMPT_MIN_CHARS = 50
const val MILESTONE_SPEC_MIN_COUNT = 2
const val MILESTONE_SPEC_MAX_COUNT = 4
const val MILESTONE_MAX_VERIFY_RETRIES = 2

/**
 * Pure visibility predicate for the compact "Make Prompt" sparkle pill in Core's composer.
 * Shown only when trimmed input >= 50 chars, idle (not streaming/generating), and NOT in
 * read-only PLAN_READ_ONLY or LEARN modes.
 */
fun shouldShowMakePromptPill(
    input: String,
    isStreaming: Boolean,
    isGeneratingSpec: Boolean,
    permissionMode: CorePermissionMode
): Boolean {
    if (isStreaming || isGeneratingSpec) return false
    if (permissionMode == CorePermissionMode.PLAN_READ_ONLY ||
        permissionMode == CorePermissionMode.LEARN
    ) {
        return false
    }
    return input.trim().length >= MAKE_PROMPT_MIN_CHARS
}

enum class MilestoneItemStatus {
    PENDING,
    IN_PROGRESS,
    COMPLETED,
    PAUSED,
    FAILED
}

enum class MilestoneRunState {
    DRAFT,
    RUNNING,
    PAUSED_NEXT_CLOUD,
    PAUSED_BY_USER,
    PAUSED_ERROR,
    COMPLETED
}

@Immutable
data class MilestoneItem(
    val id: String,
    val title: String,
    val targetFiles: List<String> = emptyList(),
    val prompt: String,
    val status: MilestoneItemStatus = MilestoneItemStatus.PENDING
)

@Immutable
data class MilestoneSpec(
    val id: String = "spec_${UUID.randomUUID()}",
    val title: String,
    val scopeSummary: String,
    val rawUserPrompt: String = "",
    val milestones: List<MilestoneItem>,
    val runState: MilestoneRunState = MilestoneRunState.DRAFT,
    val currentMilestoneIndex: Int = 0,
    val pauseMessage: String? = null,
    val failedVerificationCount: Int = 0,
    val isQuotaOrCapacityPause: Boolean = false
) {
    val completedCount: Int
        get() = milestones.count { it.status == MilestoneItemStatus.COMPLETED }

    val currentMilestone: MilestoneItem?
        get() = milestones.getOrNull(currentMilestoneIndex)

    fun toCorePlanSteps(): List<CorePlanStep> = milestones.mapIndexed { idx, item ->
        val mappedStatus = when (item.status) {
            MilestoneItemStatus.PENDING -> PlanStepStatus.PENDING
            MilestoneItemStatus.IN_PROGRESS -> PlanStepStatus.IN_PROGRESS
            MilestoneItemStatus.COMPLETED -> PlanStepStatus.COMPLETED
            MilestoneItemStatus.PAUSED -> PlanStepStatus.PAUSED
            MilestoneItemStatus.FAILED -> PlanStepStatus.FAILED
        }
        CorePlanStep(
            id = item.id.ifBlank { "m${idx + 1}" },
            label = "M${idx + 1}: ${item.title}",
            status = mappedStatus
        )
    }
}

/**
 * Defensive JSON parser for "Make Prompt" auto-milestone specs.
 * - Handles raw JSON, markdown code fences (```json ... ```), and surrounding prose.
 * - Enforces 2 to 4 milestones max (caps >4 cleanly, expands 1 to 2 with a verify milestone).
 * - Never throws; malformed JSON falls back to a clean 2-milestone spec grounded in the prompt.
 */
object MilestoneSpecParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val fencedJsonRegex = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)

    fun parse(
        rawText: String,
        rawUserPrompt: String,
        topWorkspaceFiles: List<String> = emptyList(),
        specId: String = "spec_${UUID.randomUUID()}"
    ): MilestoneSpec {
        val candidateJson = extractJsonCandidate(rawText)
        val parsedObj = candidateJson?.let { raw ->
            runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
        }
        if (parsedObj == null) {
            return buildFallbackSpec(rawUserPrompt, topWorkspaceFiles, specId)
        }

        val title = parsedObj.stringField("title")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(80)
            ?: deriveTitleFromPrompt(rawUserPrompt)

        val scopeSummary = parsedObj.stringField("scopeSummary")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(220)
            ?: "Scoped sequentially to the current workspace stack in clean verified milestones."

        val rawMilestonesArray: JsonArray? = runCatching {
            parsedObj["milestones"]?.jsonArray
        }.getOrNull()

        val parsedItems = rawMilestonesArray
            ?.mapIndexedNotNull { idx, elem ->
                val obj = runCatching { elem.jsonObject }.getOrNull() ?: return@mapIndexedNotNull null
                val mTitle = obj.stringField("title")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.take(72)
                    ?: return@mapIndexedNotNull null
                val mPrompt = obj.stringField("prompt")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: "Implement $mTitle for: ${rawUserPrompt.trim()}. Verify changes with diagnostics or run_code."
                val mId = obj.stringField("id")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: "m${idx + 1}"
                val targetFiles = runCatching {
                    obj["targetFiles"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                        ?.distinct()
                        ?.take(6)
                        .orEmpty()
                }.getOrDefault(emptyList())

                MilestoneItem(
                    id = mId,
                    title = mTitle,
                    targetFiles = targetFiles,
                    prompt = mPrompt,
                    status = MilestoneItemStatus.PENDING
                )
            }
            .orEmpty()

        val normalizedItems = when {
            parsedItems.isEmpty() -> return buildFallbackSpec(rawUserPrompt, topWorkspaceFiles, specId)
            parsedItems.size == 1 -> {
                val first = parsedItems.first()
                val verifyTarget = first.targetFiles.take(4)
                listOf(
                    first,
                    MilestoneItem(
                        id = "m2",
                        title = "Verify & Polish",
                        targetFiles = verifyTarget,
                        prompt = "Verify all changes made for \"${first.title}\" with get_diagnostics or run_code, fix any remaining issues, and summarize the final result.",
                        status = MilestoneItemStatus.PENDING
                    )
                )
            }
            parsedItems.size > MILESTONE_SPEC_MAX_COUNT -> parsedItems.take(MILESTONE_SPEC_MAX_COUNT)
            else -> parsedItems
        }.mapIndexed { idx, item ->
            item.copy(id = item.id.ifBlank { "m${idx + 1}" })
        }

        return MilestoneSpec(
            id = specId,
            title = title,
            scopeSummary = scopeSummary,
            rawUserPrompt = rawUserPrompt.trim(),
            milestones = normalizedItems,
            runState = MilestoneRunState.DRAFT,
            currentMilestoneIndex = 0
        )
    }

    private fun extractJsonCandidate(rawText: String): String? {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return null

        val fencedMatch = fencedJsonRegex.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
        val source = fencedMatch?.takeIf { it.startsWith("{") } ?: trimmed

        val firstBrace = source.indexOf('{')
        val lastBrace = source.lastIndexOf('}')
        if (firstBrace < 0 || lastBrace <= firstBrace) return null
        return source.substring(firstBrace, lastBrace + 1)
    }

    private fun JsonObject.stringField(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    private fun deriveTitleFromPrompt(rawPrompt: String): String {
        val firstLine = rawPrompt.trim().lineSequence().firstOrNull().orEmpty().trim()
        val cleaned = firstLine.replace(Regex("\\s+"), " ")
        return if (cleaned.length <= 54) {
            cleaned.ifEmpty { "Planned Build" }
        } else {
            cleaned.take(51).trimEnd() + "…"
        }
    }

    fun buildFallbackSpec(
        rawUserPrompt: String,
        topWorkspaceFiles: List<String> = emptyList(),
        specId: String = "spec_${UUID.randomUUID()}"
    ): MilestoneSpec {
        val prompt = rawUserPrompt.trim()
        val starterTargets = topWorkspaceFiles.take(3)
        return MilestoneSpec(
            id = specId,
            title = deriveTitleFromPrompt(prompt),
            scopeSummary = "Split into 2 safe sequential milestones grounded in your current workspace.",
            rawUserPrompt = prompt,
            milestones = listOf(
                MilestoneItem(
                    id = "m1",
                    title = "Core Implementation",
                    targetFiles = starterTargets,
                    prompt = "Inspect only the relevant files in this workspace and implement the core changes requested below:\n\n$prompt\n\nBatch independent edits cleanly with write_files or patch_file, then run get_diagnostics to verify.",
                    status = MilestoneItemStatus.PENDING
                ),
                MilestoneItem(
                    id = "m2",
                    title = "Integrate & Verify",
                    targetFiles = starterTargets,
                    prompt = "Finish wiring, polish edge cases, and run final verification (get_diagnostics and run_code if applicable) for:\n\n$prompt\n\nReport exactly what changed and confirm verification passed.",
                    status = MilestoneItemStatus.PENDING
                )
            ),
            runState = MilestoneRunState.DRAFT,
            currentMilestoneIndex = 0
        )
    }
}

/**
 * Outcome of executing a single milestone turn on the Single-Lead AgentEngine.
 */
sealed interface MilestoneTurnOutcome {
    data class Success(
        val verified: Boolean,
        val continuationState: TurnContinuationState
    ) : MilestoneTurnOutcome

    data class Paused(
        val reason: TurnPauseReason,
        val message: String,
        val continuationState: TurnContinuationState?,
        val trippedCircuitBreaker: Boolean = false
    ) : MilestoneTurnOutcome

    data object Cancelled : MilestoneTurnOutcome

    data class Error(
        val message: String,
        val isQuotaOrCapacity: Boolean = false,
        val continuationState: TurnContinuationState? = null
    ) : MilestoneTurnOutcome
}

/**
 * Builds the focused execution prompt for milestone [index] including completed milestones
 * and already-inspected paths so the Single-Lead AgentEngine never re-reads files needlessly.
 */
fun buildMilestoneExecutionPrompt(
    spec: MilestoneSpec,
    index: Int,
    continuation: TurnContinuationState?
): String {
    val current = spec.milestones[index]
    val completedLines = spec.milestones
        .take(index)
        .filter { it.status == MilestoneItemStatus.COMPLETED }
        .mapIndexed { i, m -> "- M${i + 1} (${m.title}) — COMPLETED" }
        .joinToString("\n")

    val alreadyInspected = continuation?.inspectedPaths.orEmpty()
        .sorted()
        .take(24)
        .joinToString(", ")
    val alreadyModified = continuation?.modifiedPaths.orEmpty()
        .sorted()
        .take(24)
        .joinToString(", ")

    return buildString {
        appendLine("## Milestone ${index + 1} of ${spec.milestones.size}: ${current.title}")
        if (completedLines.isNotEmpty()) {
            appendLine()
            appendLine("Completed milestones:")
            appendLine(completedLines)
        }
        if (alreadyInspected.isNotEmpty()) {
            appendLine("Already inspected (do NOT re-read unnecessarily): $alreadyInspected")
        }
        if (alreadyModified.isNotEmpty()) {
            appendLine("Already modified in this build: $alreadyModified")
        }
        if (current.targetFiles.isNotEmpty()) {
            appendLine("Target files: ${current.targetFiles.joinToString(", ")}")
        }
        appendLine()
        appendLine(current.prompt)
        appendLine()
        appendLine("Focus ONLY on this milestone. Verify edits with get_diagnostics or run_code before completing.")
    }.trim()
}

/**
 * Merges [TurnContinuationState] snapshots across sequential milestones so inspected and
 * modified paths accumulate cleanly without losing prior milestone state.
 */
fun mergeMilestoneContinuation(
    previous: TurnContinuationState?,
    latest: TurnContinuationState?,
    updatedPlanSteps: List<CorePlanStep>,
    nextMilestoneLabel: String?
): TurnContinuationState = TurnContinuationState(
    inspectedPaths = (previous?.inspectedPaths.orEmpty() + latest?.inspectedPaths.orEmpty()),
    modifiedPaths = (previous?.modifiedPaths.orEmpty() + latest?.modifiedPaths.orEmpty()),
    activePlanSteps = updatedPlanSteps,
    recentToolSummaries = latest?.recentToolSummaries ?: previous?.recentToolSummaries.orEmpty(),
    nextMilestoneLabel = nextMilestoneLabel
)

/**
 * Pure sequential milestone runner used by both [CoreViewModel] and unit tests.
 * Zero parallel LLM calls — executes strictly one milestone at a time on Single-Lead AgentEngine.
 */
class SequentialMilestoneRunner {

    suspend fun run(
        initialSpec: MilestoneSpec,
        provider: AiProvider,
        initialContinuation: TurnContinuationState? = null,
        onSpecUpdated: (MilestoneSpec) -> Unit,
        executeMilestone: suspend (
            spec: MilestoneSpec,
            index: Int,
            prompt: String,
            continuation: TurnContinuationState?
        ) -> MilestoneTurnOutcome
    ): MilestoneSpec {
        var spec = initialSpec.copy(
            pauseMessage = null,
            isQuotaOrCapacityPause = false,
            runState = MilestoneRunState.RUNNING
        )
        var continuation = initialContinuation
        val startIdx = spec.currentMilestoneIndex.coerceIn(0, (spec.milestones.size - 1).coerceAtLeast(0))

        for (index in startIdx until spec.milestones.size) {
            val runningItems = spec.milestones.mapIndexed { i, item ->
                if (i == index) item.copy(status = MilestoneItemStatus.IN_PROGRESS) else item
            }
            spec = spec.copy(
                milestones = runningItems,
                currentMilestoneIndex = index,
                runState = MilestoneRunState.RUNNING,
                pauseMessage = null
            )
            onSpecUpdated(spec)

            val prompt = buildMilestoneExecutionPrompt(spec, index, continuation)
            val outcome = executeMilestone(spec, index, prompt, continuation)

            when (outcome) {
                is MilestoneTurnOutcome.Cancelled -> {
                    val pausedItems = spec.milestones.mapIndexed { i, item ->
                        if (i == index) item.copy(status = MilestoneItemStatus.PAUSED) else item
                    }
                    spec = spec.copy(
                        milestones = pausedItems,
                        currentMilestoneIndex = index,
                        runState = MilestoneRunState.PAUSED_BY_USER,
                        pauseMessage = "Paused at Milestone ${index + 1} (${spec.milestones[index].title}).",
                        isQuotaOrCapacityPause = false
                    )
                    onSpecUpdated(spec)
                    return spec
                }

                is MilestoneTurnOutcome.Error -> {
                    val pausedItems = spec.milestones.mapIndexed { i, item ->
                        if (i == index) item.copy(status = MilestoneItemStatus.PAUSED) else item
                    }
                    continuation = mergeMilestoneContinuation(
                        previous = continuation,
                        latest = outcome.continuationState,
                        updatedPlanSteps = spec.copy(milestones = pausedItems).toCorePlanSteps(),
                        nextMilestoneLabel = "M${index + 1}: ${spec.milestones[index].title}"
                    )
                    spec = spec.copy(
                        milestones = pausedItems,
                        currentMilestoneIndex = index,
                        runState = MilestoneRunState.PAUSED_ERROR,
                        pauseMessage = outcome.message,
                        isQuotaOrCapacityPause = outcome.isQuotaOrCapacity
                    )
                    onSpecUpdated(spec)
                    return spec
                }

                is MilestoneTurnOutcome.Paused -> {
                    val pausedItems = spec.milestones.mapIndexed { i, item ->
                        if (i == index) item.copy(status = MilestoneItemStatus.PAUSED) else item
                    }
                    val isQuota = outcome.reason == TurnPauseReason.RATE_LIMITED ||
                        outcome.reason == TurnPauseReason.BRIDGE_BUSY
                    continuation = mergeMilestoneContinuation(
                        previous = continuation,
                        latest = outcome.continuationState,
                        updatedPlanSteps = spec.copy(milestones = pausedItems).toCorePlanSteps(),
                        nextMilestoneLabel = "M${index + 1}: ${spec.milestones[index].title}"
                    )
                    spec = spec.copy(
                        milestones = pausedItems,
                        currentMilestoneIndex = index,
                        runState = MilestoneRunState.PAUSED_ERROR,
                        pauseMessage = outcome.message,
                        isQuotaOrCapacityPause = isQuota || outcome.trippedCircuitBreaker
                    )
                    onSpecUpdated(spec)
                    return spec
                }

                is MilestoneTurnOutcome.Success -> {
                    if (!outcome.verified) {
                        val nextFailCount = spec.failedVerificationCount + 1
                        val pausedItems = spec.milestones.mapIndexed { i, item ->
                            if (i == index) item.copy(status = MilestoneItemStatus.PAUSED) else item
                        }
                        continuation = mergeMilestoneContinuation(
                            previous = continuation,
                            latest = outcome.continuationState,
                            updatedPlanSteps = spec.copy(milestones = pausedItems).toCorePlanSteps(),
                            nextMilestoneLabel = "M${index + 1}: ${spec.milestones[index].title}"
                        )
                        spec = spec.copy(
                            milestones = pausedItems,
                            currentMilestoneIndex = index,
                            runState = MilestoneRunState.PAUSED_ERROR,
                            failedVerificationCount = nextFailCount,
                            pauseMessage = "Milestone ${index + 1} edits could not be verified after $nextFailCount check(s). Retry or switch model.",
                            isQuotaOrCapacityPause = false
                        )
                        onSpecUpdated(spec)
                        return spec
                    }

                    val completedItems = spec.milestones.mapIndexed { i, item ->
                        if (i == index) item.copy(status = MilestoneItemStatus.COMPLETED) else item
                    }
                    val nextIndex = index + 1
                    val hasMore = nextIndex < completedItems.size
                    val nextLabel = if (hasMore) {
                        "M${nextIndex + 1}: ${completedItems[nextIndex].title}"
                    } else {
                        null
                    }
                    continuation = mergeMilestoneContinuation(
                        previous = continuation,
                        latest = outcome.continuationState,
                        updatedPlanSteps = spec.copy(milestones = completedItems).toCorePlanSteps(),
                        nextMilestoneLabel = nextLabel
                    )

                    if (!hasMore) {
                        spec = spec.copy(
                            milestones = completedItems,
                            currentMilestoneIndex = completedItems.lastIndex,
                            runState = MilestoneRunState.COMPLETED,
                            pauseMessage = null,
                            failedVerificationCount = 0,
                            isQuotaOrCapacityPause = false
                        )
                        onSpecUpdated(spec)
                        return spec
                    }

                    // Protect free-tier quota on CODEVEAN_CLOUD by pausing after each milestone.
                    if (provider == AiProvider.CODEVEAN_CLOUD) {
                        spec = spec.copy(
                            milestones = completedItems,
                            currentMilestoneIndex = nextIndex,
                            runState = MilestoneRunState.PAUSED_NEXT_CLOUD,
                            pauseMessage = "Milestone ${index + 1} complete. Tap Run Next Milestone to continue.",
                            failedVerificationCount = 0,
                            isQuotaOrCapacityPause = false
                        )
                        onSpecUpdated(spec)
                        return spec
                    }

                    spec = spec.copy(
                        milestones = completedItems,
                        currentMilestoneIndex = nextIndex,
                        runState = MilestoneRunState.RUNNING,
                        pauseMessage = null,
                        failedVerificationCount = 0,
                        isQuotaOrCapacityPause = false
                    )
                    onSpecUpdated(spec)
                }
            }
        }

        return spec
    }
}
