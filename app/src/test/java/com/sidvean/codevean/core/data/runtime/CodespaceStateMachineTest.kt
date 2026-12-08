package com.sidvean.codevean.core.data.runtime

import com.sidvean.codevean.core.data.remote.GitHubCodespaceDto
import com.sidvean.codevean.core.data.remote.GitHubCodespaceRepoDto
import com.sidvean.codevean.feature.tools.sanitizeCodespaceUserAgent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CodespaceStateMachineTest {

    @Test
    fun reusesExistingAvailableCodespaceWithoutCreatingOrStarting() = runTest {
        var created = false
        var started = false
        val phases = mutableListOf<String>()

        val outcome = ExecutionRuntimeManager.runCodespaceStartupStateMachine(
            owner = "octocat",
            repo = "hello-world",
            listCodespaces = {
                listOf(
                    GitHubCodespaceDto(
                        name = "octocat-hello-1",
                        state = "Available",
                        webUrl = "https://octocat-hello-1.github.dev",
                        repository = GitHubCodespaceRepoDto(fullName = "octocat/hello-world")
                    )
                )
            },
            getCodespace = { error("Should not poll when already Available") },
            createCodespace = {
                created = true
                error("Should not create when reusable Codespace exists")
            },
            startCodespace = {
                started = true
                error("Should not start when already Available")
            },
            delayFn = {},
            onPhaseUpdate = { phases += it.phaseLabel }
        )

        assertFalse(created)
        assertFalse(started)
        assertTrue(outcome is CodespaceStartOutcome.Ready)
        val ready = outcome as CodespaceStartOutcome.Ready
        assertEquals("octocat-hello-1", ready.session.name)
        assertTrue(ready.session.isAvailable)
        assertEquals("https://octocat-hello-1.github.dev", ready.session.webUrl)
        assertEquals(
            listOf(
                ExecutionRuntimeManager.PHASE_CHECKING_CONTAINERS,
                ExecutionRuntimeManager.PHASE_CONTAINER_READY
            ),
            phases
        )
    }

    @Test
    fun shuttingDownPollsUntilShutdownThenCallsStartAndPollsUntilAvailable() = runTest {
        val events = mutableListOf<String>()
        val pollStates = ArrayDeque(listOf("ShuttingDown", "Shutdown", "Starting", "Available"))
        var now = 0L

        val outcome = ExecutionRuntimeManager.runCodespaceStartupStateMachine(
            owner = "octocat",
            repo = "hello-world",
            listCodespaces = {
                events += "list"
                listOf(
                    GitHubCodespaceDto(
                        name = "cs-shutting",
                        state = "ShuttingDown",
                        webUrl = "https://cs-shutting.github.dev",
                        repository = GitHubCodespaceRepoDto(fullName = "octocat/hello-world")
                    )
                )
            },
            getCodespace = { name ->
                val next = pollStates.removeFirst()
                events += "get:$name:$next"
                GitHubCodespaceDto(
                    name = name,
                    state = next,
                    webUrl = "https://cs-shutting.github.dev",
                    repository = GitHubCodespaceRepoDto(fullName = "octocat/hello-world")
                )
            },
            createCodespace = { error("Should reuse ShuttingDown Codespace") },
            startCodespace = { name ->
                events += "start:$name"
                GitHubCodespaceDto(
                    name = name,
                    state = "Starting",
                    webUrl = "https://cs-shutting.github.dev",
                    repository = GitHubCodespaceRepoDto(fullName = "octocat/hello-world")
                )
            },
            nowMs = { now },
            delayFn = { ms -> now += ms }
        )

        assertTrue(outcome is CodespaceStartOutcome.Ready)
        assertEquals(
            listOf(
                "list",
                "get:cs-shutting:ShuttingDown",
                "get:cs-shutting:Shutdown",
                "start:cs-shutting",
                "get:cs-shutting:Starting",
                "get:cs-shutting:Available"
            ),
            events
        )
    }

    @Test
    fun startupWatchdogTimesOutAt45SecondsWithoutMarkingAvailable() = runTest {
        var now = 0L
        val phases = mutableListOf<String>()

        val outcome = ExecutionRuntimeManager.runCodespaceStartupStateMachine(
            owner = "octocat",
            repo = "hello-world",
            listCodespaces = {
                listOf(
                    GitHubCodespaceDto(
                        name = "cs-stuck",
                        state = "Starting",
                        webUrl = "https://cs-stuck.github.dev",
                        repository = GitHubCodespaceRepoDto(fullName = "octocat/hello-world")
                    )
                )
            },
            getCodespace = { name ->
                GitHubCodespaceDto(
                    name = name,
                    state = "Starting",
                    webUrl = "https://cs-stuck.github.dev",
                    repository = GitHubCodespaceRepoDto(fullName = "octocat/hello-world")
                )
            },
            createCodespace = { error("Should not create") },
            startCodespace = { error("Should not call start while already Starting") },
            timeoutMs = ExecutionRuntimeManager.CODESPACE_STARTUP_TIMEOUT_MS,
            pollIntervalMs = ExecutionRuntimeManager.CODESPACE_POLL_INTERVAL_MS,
            nowMs = { now },
            delayFn = { ms -> now += ms },
            onPhaseUpdate = { phases += it.phaseLabel }
        )

        assertTrue(outcome is CodespaceStartOutcome.TimedOut)
        val timedOut = outcome as CodespaceStartOutcome.TimedOut
        assertEquals("cs-stuck", timedOut.session?.name)
        assertFalse(timedOut.session?.isAvailable == true)
        assertEquals(ExecutionRuntimeManager.PHASE_TIMED_OUT, phases.last())
        assertTrue(now >= ExecutionRuntimeManager.CODESPACE_STARTUP_TIMEOUT_MS)
    }

    @Test
    fun sanitizeCodespaceUserAgentRemovesWebViewToken() {
        val raw = "Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/126.0.0.0 Mobile Safari/537.36"
        val cleaned = sanitizeCodespaceUserAgent(raw)
        assertFalse(cleaned.contains("; wv"))
        assertTrue(cleaned.contains("Pixel 8)"))
        assertTrue(cleaned.contains("Chrome/126.0.0.0"))
    }
}
