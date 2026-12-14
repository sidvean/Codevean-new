package com.sidvean.codevean.feature.profile

import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.feature.projects.AccountConnectionsState
import com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
import com.sidvean.codevean.feature.tools.AdminEndpointPingStatus
import com.sidvean.codevean.feature.tools.advanceAdminToolsVersionTap
import com.sidvean.codevean.feature.tools.canShowAdminToolsModal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileAndAdminToolsTest {

    @Test
    fun reservedHandles_areBlockedForNonFounderAccounts() {
        val reserved = listOf(
            "sidvean",
            "codevean",
            "veanter",
            "tervean",
            "core",
            "admin",
            "founder",
            "official",
            "support",
            "mod",
            "staff"
        )
        assertEquals(reserved.toSet(), ProfileIdentityPolicy.RESERVED_HANDLES)

        for (handle in reserved) {
            assertTrue(
                "Expected $handle to be blocked when signed out",
                ProfileIdentityPolicy.isReservedHandleBlocked(handle, signedInGitHubUsername = null)
            )
            assertTrue(
                "Expected @$handle to be blocked for non-founder user",
                ProfileIdentityPolicy.isReservedHandleBlocked("@${handle.uppercase()}", signedInGitHubUsername = "octocat")
            )
        }

        assertFalse(ProfileIdentityPolicy.isReservedHandleBlocked("octocat_dev", signedInGitHubUsername = "octocat"))
        assertFalse(ProfileIdentityPolicy.isReservedHandleBlocked("", signedInGitHubUsername = "octocat"))
    }

    @Test
    fun founderAccount_isRecognizedCaseInsensitivelyAndBypassReservedBlock() {
        assertTrue(ProfileIdentityPolicy.isFounderAccount("sidvean"))
        assertTrue(ProfileIdentityPolicy.isFounderAccount("Sidvean"))
        assertTrue(ProfileIdentityPolicy.isFounderAccount("@SIDVEAN"))
        assertFalse(ProfileIdentityPolicy.isFounderAccount("sidvean_clone"))
        assertFalse(ProfileIdentityPolicy.isFounderAccount(null))

        assertFalse(
            ProfileIdentityPolicy.isReservedHandleBlocked("sidvean", signedInGitHubUsername = "Sidvean")
        )
        assertFalse(
            ProfileIdentityPolicy.isReservedHandleBlocked("@founder", signedInGitHubUsername = "sidvean")
        )
    }

    @Test
    fun accountConnectionsState_founderBadgeRequiresConnectedGitHubSidvean() {
        val spoofedOffline = AccountConnectionsState(
            isGitHubConnected = false,
            isSignedIn = false,
            customHandle = "sidvean",
            gitHubHandle = "Not connected"
        )
        assertFalse(spoofedOffline.isFounderAccount)

        val otherUser = AccountConnectionsState(
            isGitHubConnected = true,
            signedInGitHubUsername = "alice",
            gitHubHandle = "@alice",
            customHandle = "sidvean",
            gitHubHealth = GitHubConnectionHealth.VALID
        )
        assertFalse(otherUser.isFounderAccount)

        val founder = AccountConnectionsState(
            isGitHubConnected = true,
            signedInGitHubUsername = "Sidvean",
            gitHubHandle = "@Sidvean",
            gitHubHealth = GitHubConnectionHealth.VALID
        )
        assertTrue(founder.isFounderAccount)
    }

    @Test
    fun azurePingUrls_andStatusLabels_formatCleanly() {
        assertEquals(
            "https://65-52-164-114.sslip.io/health",
            AdminDiagnosticsHelper.resolveCopilotBridgeHealthUrl()
        )
        assertEquals(
            "https://runner.65-52-164-114.sslip.io/health",
            AdminDiagnosticsHelper.resolveCloudRunnerHealthUrl("")
        )
        assertEquals(
            "https://custom.example.com/health",
            AdminDiagnosticsHelper.resolveCloudRunnerHealthUrl("https://custom.example.com/run")
        )
        assertEquals(
            "200 OK · 84ms",
            AdminEndpointPingStatus.Reachable(httpCode = 200, latencyMs = 84L).pillLabel
        )
        assertEquals(
            "HTTP 502 · 110ms",
            AdminEndpointPingStatus.HttpError(httpCode = 502, latencyMs = 110L).pillLabel
        )
    }

    @Test
    fun diagnosticsSummary_includesMetadataAndRedactsSecrets() {
        val summary = AdminDiagnosticsHelper.buildSanitizedDiagnosticsSummary(
            versionName = "1.1.0",
            versionCode = 2,
            androidRelease = "15",
            sdkInt = 35,
            deviceModel = "Google Pixel 9",
            activeRunnerUrl = "https://user:secretpass@runner.65-52-164-114.sslip.io/run?token=ghp_1234567890abcdef",
            themeLabel = "Carbon OLED",
            projectsCount = 4
        )
        assertTrue(summary.contains("Version: 1.1.0 (2)"))
        assertTrue(summary.contains("Android: 15 (API 35)"))
        assertTrue(summary.contains("Device: Google Pixel 9"))
        assertTrue(summary.contains("Theme: Carbon OLED"))
        assertTrue(summary.contains("Projects: 4"))
        assertTrue(summary.contains("Active Runner: https://runner.65-52-164-114.sslip.io/run"))
        assertFalse(summary.contains("secretpass"))
        assertFalse(summary.contains("ghp_1234567890abcdef"))

        val redacted = AdminDiagnosticsHelper.redactSensitiveTokens(
            "Bearer cvb1abc123456789 sk-proj-abcdef123456 AIzaSyD1234567890123 github_pat_1234567890"
        )
        assertFalse(redacted.contains("cvb1abc123456789"))
        assertFalse(redacted.contains("sk-proj-abcdef123456"))
        assertFalse(redacted.contains("AIzaSyD1234567890123"))
        assertFalse(redacted.contains("github_pat_1234567890"))
    }

    @Test
    fun pingServiceHealth_withMalformedUrl_returnsFailedWithoutThrowing() = kotlinx.coroutines.runBlocking {
        val status = com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager.pingServiceHealthHttp(
            okHttpClient = okhttp3.OkHttpClient(),
            healthUrl = "not a valid url"
        )
        assertTrue(
            "Expected AdminEndpointPingStatus.Failed for malformed URL, got $status",
            status is AdminEndpointPingStatus.Failed
        )
    }

    @Test
    fun fetchRunnerAdminStatus_enforcesFounderAndDefaultHost_parsesTelemetry_andRedactsTokens() =
        kotlinx.coroutines.runBlocking {
            val secretToken = "gho_SuperSecretFounderToken987654"
            val server = java.net.ServerSocket(0)
            val baseUrl = "http://127.0.0.1:${server.localPort}"
            var receivedAuthHeader: String? = null
            var requestCount = 0
            var failWithTokenLeak = false

            val serverThread = kotlin.concurrent.thread(isDaemon = true) {
                try {
                    while (!server.isClosed) {
                        val socket = server.accept()
                        socket.use { s ->
                            requestCount++
                            val reader = java.io.BufferedReader(java.io.InputStreamReader(s.getInputStream()))
                            val requestLine = reader.readLine().orEmpty()
                            while (true) {
                                val header = reader.readLine()
                                if (header.isNullOrEmpty()) break
                                if (header.startsWith("Authorization:", ignoreCase = true)) {
                                    receivedAuthHeader = header.substringAfter(":").trim()
                                }
                            }
                            val out = s.getOutputStream()
                            if (requestLine.startsWith("GET /admin/status")) {
                                if (failWithTokenLeak) {
                                    val errBody = """{"error":"Unauthorized token $secretToken"}"""
                                        .toByteArray(java.nio.charset.StandardCharsets.UTF_8)
                                    out.write(
                                        "HTTP/1.1 403 Forbidden\r\nContent-Type: application/json\r\nContent-Length: ${errBody.size}\r\nConnection: close\r\n\r\n"
                                            .toByteArray(java.nio.charset.StandardCharsets.UTF_8)
                                    )
                                    out.write(errBody)
                                } else {
                                    val body = """
                                        {
                                          "status": "healthy",
                                          "uptimeSeconds": 7500,
                                          "activeRuns": 2,
                                          "maxConcurrentRuns": 8,
                                          "memoryMb": 142.4,
                                          "unknownFutureField": {"nested": true}
                                        }
                                    """.trimIndent().toByteArray(java.nio.charset.StandardCharsets.UTF_8)
                                    out.write(
                                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                                            .toByteArray(java.nio.charset.StandardCharsets.UTF_8)
                                    )
                                    out.write(body)
                                }
                            } else {
                                out.write(
                                    "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                        .toByteArray(java.nio.charset.StandardCharsets.UTF_8)
                                )
                            }
                            out.flush()
                        }
                    }
                } catch (_: Exception) {
                    // Server closed
                }
            }

            try {
                // 1. Non-founder is blocked without hitting network
                val nonFounder = com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
                    .fetchRunnerAdminStatusHttp(
                        okHttpClient = okhttp3.OkHttpClient(),
                        runnerBaseUrl = baseUrl,
                        githubToken = secretToken,
                        isFounderAccount = false,
                        defaultRunnerUrl = baseUrl
                    )
                assertTrue(nonFounder is com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Unavailable)
                assertEquals(0, requestCount)

                // 2. Third-party custom runner host NEVER receives GitHub token
                val thirdParty = com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
                    .fetchRunnerAdminStatusHttp(
                        okHttpClient = okhttp3.OkHttpClient(),
                        runnerBaseUrl = "https://third-party-runner.example.com",
                        githubToken = secretToken,
                        isFounderAccount = true,
                        defaultRunnerUrl = baseUrl
                    )
                assertTrue(thirdParty is com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Unavailable)
                assertEquals(0, requestCount)

                // 3. Founder + matching default host fetches and parses telemetry cleanly
                val loaded = com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
                    .fetchRunnerAdminStatusHttp(
                        okHttpClient = okhttp3.OkHttpClient(),
                        runnerBaseUrl = baseUrl,
                        githubToken = secretToken,
                        isFounderAccount = true,
                        defaultRunnerUrl = baseUrl
                    ) as com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Loaded
                assertEquals("Bearer $secretToken", receivedAuthHeader)
                assertEquals("Healthy", loaded.snapshot.status)
                assertEquals("2h 5m", loaded.snapshot.uptimeLabel)
                assertEquals("2/8", loaded.snapshot.runsLabel)
                assertEquals("142 MB", loaded.snapshot.memoryLabel)

                // 4. Error responses strictly redact GitHub token
                failWithTokenLeak = true
                val failed = com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
                    .fetchRunnerAdminStatusHttp(
                        okHttpClient = okhttp3.OkHttpClient(),
                        runnerBaseUrl = baseUrl,
                        githubToken = secretToken,
                        isFounderAccount = true,
                        defaultRunnerUrl = baseUrl
                    ) as com.sidvean.codevean.feature.tools.AdminRunnerTelemetryState.Failed
                assertFalse(failed.reason.contains(secretToken))
                assertTrue(failed.reason.contains("[REDACTED]"))
            } finally {
                runCatching { server.close() }
                serverThread.join(1000)
            }
        }

    @Test
    fun adminToolsSheet_isStrictlyLockedToSignedInFounderAccount() {
        val signedOutSpoofed = AccountConnectionsState(
            isGitHubConnected = false,
            isSignedIn = false,
            customHandle = "sidvean",
            gitHubHandle = "Not connected"
        )
        val signedInNonFounder = AccountConnectionsState(
            isGitHubConnected = true,
            isSignedIn = true,
            signedInGitHubUsername = "octocat",
            gitHubHandle = "@octocat",
            customHandle = "sidvean",
            gitHubHealth = GitHubConnectionHealth.VALID
        )
        val signedInFounder = AccountConnectionsState(
            isGitHubConnected = true,
            isSignedIn = true,
            signedInGitHubUsername = "Sidvean",
            gitHubHandle = "@Sidvean",
            gitHubHealth = GitHubConnectionHealth.VALID
        )

        // Null, signed-out, and non-founder states must never advance tap count or open AdminToolsModalSheet
        for (blockedAccount in listOf(null, signedOutSpoofed, signedInNonFounder)) {
            var tapCount = 0
            repeat(10) {
                val step = advanceAdminToolsVersionTap(tapCount, blockedAccount)
                tapCount = step.nextTapCount
                assertEquals(0, tapCount)
                assertFalse(step.shouldOpenAdminTools)
            }
            assertFalse(canShowAdminToolsModal(showAdminToolsSheet = true, accountState = blockedAccount))
            assertFalse(canShowAdminToolsModal(showAdminToolsSheet = false, accountState = blockedAccount))
        }

        // Signed-in Founder opens strictly on the 7th tap and resets tap count to 0
        var founderTaps = 0
        repeat(6) { index ->
            val step = advanceAdminToolsVersionTap(founderTaps, signedInFounder)
            founderTaps = step.nextTapCount
            assertEquals(index + 1, founderTaps)
            assertFalse(step.shouldOpenAdminTools)
        }
        val seventhStep = advanceAdminToolsVersionTap(founderTaps, signedInFounder)
        assertEquals(0, seventhStep.nextTapCount)
        assertTrue(seventhStep.shouldOpenAdminTools)
        assertTrue(canShowAdminToolsModal(showAdminToolsSheet = true, accountState = signedInFounder))
        assertFalse(canShowAdminToolsModal(showAdminToolsSheet = false, accountState = signedInFounder))
    }
}
