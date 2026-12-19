package com.sidvean.codevean.feature.core

import com.sidvean.codevean.core.data.remote.AiProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MilestoneRunnerTest {

    private fun sampleSpec(id: String = "spec_runner") = MilestoneSpec(
        id = id,
        title = "Build Notes App",
        scopeSummary = "Sequential notes build.",
        rawUserPrompt = "Build a notes app with create, search, and verification.",
        milestones = listOf(
            MilestoneItem(id = "m1", title = "Scaffold", targetFiles = listOf("index.html"), prompt = "Create markup."),
            MilestoneItem(id = "m2", title = "Core Logic", targetFiles = listOf("app.js"), prompt = "Add CRUD logic."),
            MilestoneItem(id = "m3", title = "Verify", targetFiles = listOf("app.js"), prompt = "Run diagnostics.")
        )
    )

    @Test
    fun runner_autoAdvancesSequentiallyCarryingContinuationState() = runTest {
        val runner = SequentialMilestoneRunner()
        val seenIndices = mutableListOf<Int>()
        val seenPrompts = mutableListOf<String>()
        val seenContinuations = mutableListOf<TurnContinuationState?>()

        val result = runner.run(
            initialSpec = sampleSpec(),
            provider = AiProvider.GITHUB_COPILOT,
            initialContinuation = null,
            onSpecUpdated = {},
            executeMilestone = { _, index, prompt, continuation ->
                seenIndices += index
                seenPrompts += prompt
                seenContinuations += continuation
                when (index) {
                    0 -> MilestoneTurnOutcome.Success(
                        verified = true,
                        continuationState = TurnContinuationState(
                            inspectedPaths = setOf("index.html"),
                            modifiedPaths = setOf("index.html")
                        )
                    )
                    1 -> MilestoneTurnOutcome.Success(
                        verified = true,
                        continuationState = TurnContinuationState(
                            inspectedPaths = setOf("app.js"),
                            modifiedPaths = setOf("app.js")
                        )
                    )
                    else -> MilestoneTurnOutcome.Success(
                        verified = true,
                        continuationState = TurnContinuationState(
                            inspectedPaths = setOf("app.js")
                        )
                    )
                }
            }
        )

        assertEquals(listOf(0, 1, 2), seenIndices)
        assertEquals(MilestoneRunState.COMPLETED, result.runState)
        assertEquals(3, result.completedCount)
        assertTrue(result.milestones.all { it.status == MilestoneItemStatus.COMPLETED })

        // Verify continuation carried inspected/modified paths from m1 into m2 and accumulated into m3.
        assertTrue(seenContinuations[1]!!.inspectedPaths.contains("index.html"))
        assertTrue(seenContinuations[1]!!.modifiedPaths.contains("index.html"))
        assertTrue(seenContinuations[2]!!.inspectedPaths.containsAll(setOf("index.html", "app.js")))
        assertTrue(seenPrompts[1].contains("Already inspected"))
        assertTrue(seenPrompts[1].contains("index.html"))
        assertTrue(seenPrompts[1].contains("M1 (Scaffold) — COMPLETED"))
    }

    @Test
    fun runner_stopsImmediatelyOnUserCancelAndMarksCurrentPaused() = runTest {
        val runner = SequentialMilestoneRunner()
        val seenIndices = mutableListOf<Int>()

        val result = runner.run(
            initialSpec = sampleSpec(),
            provider = AiProvider.GITHUB_COPILOT,
            onSpecUpdated = {},
            executeMilestone = { _, index, _, _ ->
                seenIndices += index
                if (index == 1) MilestoneTurnOutcome.Cancelled
                else MilestoneTurnOutcome.Success(verified = true, continuationState = TurnContinuationState())
            }
        )

        assertEquals(listOf(0, 1), seenIndices)
        assertEquals(MilestoneRunState.PAUSED_BY_USER, result.runState)
        assertEquals(1, result.currentMilestoneIndex)
        assertEquals(MilestoneItemStatus.COMPLETED, result.milestones[0].status)
        assertEquals(MilestoneItemStatus.PAUSED, result.milestones[1].status)
        assertEquals(MilestoneItemStatus.PENDING, result.milestones[2].status)
    }

    @Test
    fun runner_pausesOnRateLimitBridgeBusyCircuitBreakerAndUnverifiedWithoutSkipping() = runTest {
        val runner = SequentialMilestoneRunner()

        val rateLimited = runner.run(
            initialSpec = sampleSpec(),
            provider = AiProvider.GITHUB_COPILOT,
            onSpecUpdated = {},
            executeMilestone = { _, index, _, _ ->
                assertEquals(0, index)
                MilestoneTurnOutcome.Paused(
                    reason = TurnPauseReason.RATE_LIMITED,
                    message = "429 hit",
                    continuationState = TurnContinuationState(inspectedPaths = setOf("index.html"))
                )
            }
        )
        assertEquals(MilestoneRunState.PAUSED_ERROR, rateLimited.runState)
        assertTrue(rateLimited.isQuotaOrCapacityPause)
        assertEquals(0, rateLimited.currentMilestoneIndex)
        assertEquals(MilestoneItemStatus.PAUSED, rateLimited.milestones[0].status)
        assertEquals(MilestoneItemStatus.PENDING, rateLimited.milestones[1].status)

        val bridgeBusy = runner.run(
            initialSpec = sampleSpec(),
            provider = AiProvider.GITHUB_COPILOT,
            onSpecUpdated = {},
            executeMilestone = { _, _, _, _ ->
                MilestoneTurnOutcome.Paused(
                    reason = TurnPauseReason.BRIDGE_BUSY,
                    message = "503 busy",
                    continuationState = null
                )
            }
        )
        assertEquals(MilestoneRunState.PAUSED_ERROR, bridgeBusy.runState)
        assertTrue(bridgeBusy.isQuotaOrCapacityPause)
        assertEquals(0, bridgeBusy.currentMilestoneIndex)

        val breakerTripped = runner.run(
            initialSpec = sampleSpec(),
            provider = AiProvider.GITHUB_COPILOT,
            onSpecUpdated = {},
            executeMilestone = { _, _, _, _ ->
                MilestoneTurnOutcome.Paused(
                    reason = TurnPauseReason.TURN_BUDGET_REACHED,
                    message = "breaker tripped",
                    continuationState = null,
                    trippedCircuitBreaker = true
                )
            }
        )
        assertEquals(MilestoneRunState.PAUSED_ERROR, breakerTripped.runState)
        assertTrue(breakerTripped.isQuotaOrCapacityPause)
        assertEquals(0, breakerTripped.currentMilestoneIndex)

        val unverified = runner.run(
            initialSpec = sampleSpec(),
            provider = AiProvider.GITHUB_COPILOT,
            onSpecUpdated = {},
            executeMilestone = { _, _, _, _ ->
                MilestoneTurnOutcome.Success(
                    verified = false,
                    continuationState = TurnContinuationState(modifiedPaths = setOf("index.html"))
                )
            }
        )
        assertEquals(MilestoneRunState.PAUSED_ERROR, unverified.runState)
        assertEquals(1, unverified.failedVerificationCount)
        assertEquals(0, unverified.currentMilestoneIndex)
        assertEquals(MilestoneItemStatus.PAUSED, unverified.milestones[0].status)
    }

    @Test
    fun runner_pausesAfterEachMilestoneOnCodeveanCloudAndResumesCleanly() = runTest {
        val runner = SequentialMilestoneRunner()
        val firstPassIndices = mutableListOf<Int>()

        val afterFirstMilestone = runner.run(
            initialSpec = sampleSpec(),
            provider = AiProvider.CODEVEAN_CLOUD,
            onSpecUpdated = {},
            executeMilestone = { _, index, _, _ ->
                firstPassIndices += index
                MilestoneTurnOutcome.Success(
                    verified = true,
                    continuationState = TurnContinuationState(modifiedPaths = setOf("index.html"))
                )
            }
        )

        assertEquals(listOf(0), firstPassIndices)
        assertEquals(MilestoneRunState.PAUSED_NEXT_CLOUD, afterFirstMilestone.runState)
        assertEquals(1, afterFirstMilestone.currentMilestoneIndex)
        assertEquals(MilestoneItemStatus.COMPLETED, afterFirstMilestone.milestones[0].status)
        assertEquals(MilestoneItemStatus.PENDING, afterFirstMilestone.milestones[1].status)

        val secondPassIndices = mutableListOf<Int>()
        val afterSecondMilestone = runner.run(
            initialSpec = afterFirstMilestone,
            provider = AiProvider.CODEVEAN_CLOUD,
            onSpecUpdated = {},
            executeMilestone = { _, index, _, _ ->
                secondPassIndices += index
                MilestoneTurnOutcome.Success(
                    verified = true,
                    continuationState = TurnContinuationState(modifiedPaths = setOf("app.js"))
                )
            }
        )

        assertEquals(listOf(1), secondPassIndices)
        assertEquals(MilestoneRunState.PAUSED_NEXT_CLOUD, afterSecondMilestone.runState)
        assertEquals(2, afterSecondMilestone.currentMilestoneIndex)
    }
}
