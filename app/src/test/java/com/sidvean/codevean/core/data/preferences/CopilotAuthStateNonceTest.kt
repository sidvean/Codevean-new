package com.sidvean.codevean.core.data.preferences

import android.app.Application
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CopilotAuthStateNonceTest {

    @Test
    fun `issueCopilotAuthStateNonce generates 32-char hex and enforces single-use non-expired verification`() = runTest {
        val repo = SettingsRepository(RuntimeEnvironment.getApplication())
        val baseTimeMs = 1_750_000_000_000L

        val nonce = repo.issueCopilotAuthStateNonce(nowEpochMs = baseTimeMs)
        assertEquals(32, nonce.length)
        assertTrue(nonce.matches(Regex("^[0-9a-f]{32}$")))

        // Spoofed/mismatched state must be rejected WITHOUT destroying the legitimate active nonce
        assertFalse(
            repo.verifyAndConsumeCopilotAuthState(
                incomingState = "ffffffffffffffffffffffffffffffff",
                nowEpochMs = baseTimeMs + 1_000L
            )
        )
        assertFalse(
            repo.verifyAndConsumeCopilotAuthState(
                incomingState = null,
                nowEpochMs = baseTimeMs + 1_000L
            )
        )

        // Matching non-expired state succeeds once and consumes the nonce
        assertTrue(
            repo.verifyAndConsumeCopilotAuthState(
                incomingState = nonce,
                nowEpochMs = baseTimeMs + 30_000L
            )
        )

        // Replaying the same state must fail
        assertFalse(
            repo.verifyAndConsumeCopilotAuthState(
                incomingState = nonce,
                nowEpochMs = baseTimeMs + 31_000L
            )
        )
    }

    @Test
    fun `verifyAndConsumeCopilotAuthState rejects and clears expired nonces`() = runTest {
        val repo = SettingsRepository(RuntimeEnvironment.getApplication())
        val baseTimeMs = 1_750_000_000_000L

        val firstNonce = repo.issueCopilotAuthStateNonce(nowEpochMs = baseTimeMs)
        val secondNonce = repo.issueCopilotAuthStateNonce(nowEpochMs = baseTimeMs + 100L)
        assertNotEquals(firstNonce, secondNonce)

        // Exactly past the 10-minute TTL -> rejected
        assertFalse(
            repo.verifyAndConsumeCopilotAuthState(
                incomingState = secondNonce,
                nowEpochMs = baseTimeMs + 100L + SettingsRepository.COPILOT_AUTH_STATE_TTL_MS + 1L
            )
        )
    }
}
