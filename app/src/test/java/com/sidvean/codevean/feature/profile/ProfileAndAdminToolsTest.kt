package com.sidvean.codevean.feature.profile

import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.feature.projects.AccountConnectionsState
import com.sidvean.codevean.feature.tools.AdminDiagnosticsHelper
import com.sidvean.codevean.feature.tools.AdminEndpointPingStatus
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
}
