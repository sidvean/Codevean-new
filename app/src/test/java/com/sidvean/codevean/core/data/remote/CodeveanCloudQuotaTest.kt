package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.core.data.preferences.CloudQuotaServerSnapshot
import com.sidvean.codevean.core.data.preferences.CodeveanCloudQuota
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.feature.core.CoreModelOption
import com.sidvean.codevean.feature.core.CoreUiState
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Headers
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeveanCloudQuotaTest {

    @Test
    fun `codevean cloud fallback models use 32k context window instead of 200k`() {
        val models = AiProvider.CODEVEAN_CLOUD.fallbackModels()
        assertEquals(3, models.size)
        models.forEach { model ->
            assertEquals(
                "Expected 32k context window for ${model.id}",
                AiProvider.CODEVEAN_CLOUD_CONTEXT_WINDOW_TOKENS,
                model.contextWindowTokens
            )
        }
    }

    @Test
    fun `daily cloud quota accumulates across projects resets on new utc day and isolates accounts`() {
        val day1 = "2026-12-11"
        val day2 = "2026-12-12"
        val reset1 = 1_797_033_600_000L
        val reset2 = 1_797_120_000_000L

        val initial = CodeveanCloudQuota(
            utcDay = day1,
            accountKey = "uid_userA",
            usedTokens = 0,
            tokenLimit = 40_000,
            usedRequests = 0,
            requestLimit = 25,
            resetAtEpochMs = reset1
        )

        // Turn 1 in Project A
        val afterProjectA = SettingsRepository.applyCloudQuotaUsage(
            current = initial,
            currentUtcDay = day1,
            accountKey = "uid_userA",
            tokensDelta = 12_500,
            requestsDelta = 2,
            nextResetAtEpochMs = reset1
        )
        assertEquals(12_500, afterProjectA.usedTokens)
        assertEquals(2, afterProjectA.usedRequests)
        assertFalse(afterProjectA.isExhausted)

        // Turn 2 in Project B (same account) -> accumulates onto same account-wide quota
        val afterProjectB = SettingsRepository.applyCloudQuotaUsage(
            current = afterProjectA,
            currentUtcDay = day1,
            accountKey = "uid_userA",
            tokensDelta = 27_500,
            requestsDelta = 1,
            nextResetAtEpochMs = reset1
        )
        assertEquals(40_000, afterProjectB.usedTokens)
        assertEquals(3, afterProjectB.usedRequests)
        assertTrue("40k token limit must trigger exhaustion", afterProjectB.isExhausted)
        assertEquals(100, afterProjectB.effectiveUsagePercent)

        // Switching to another account on same device starts fresh for that account
        val userB = SettingsRepository.normalizeCloudQuotaForDayAndAccount(
            stored = afterProjectB,
            currentUtcDay = day1,
            accountKey = "uid_userB",
            nextResetAtEpochMs = reset1
        )
        assertEquals("uid_userB", userB.accountKey)
        assertEquals(0, userB.usedTokens)
        assertEquals(0, userB.usedRequests)
        assertFalse(userB.isExhausted)

        // Next UTC day resets usage for userA
        val nextDay = SettingsRepository.normalizeCloudQuotaForDayAndAccount(
            stored = afterProjectB,
            currentUtcDay = day2,
            accountKey = "uid_userA",
            nextResetAtEpochMs = reset2
        )
        assertEquals(day2, nextDay.utcDay)
        assertEquals(0, nextDay.usedTokens)
        assertEquals(0, nextDay.usedRequests)
        assertFalse(nextDay.isExhausted)
    }

    @Test
    fun `server quota headers sync exact limits and 429 marks quota exhausted`() {
        val headers = Headers.Builder()
            .add("X-Codevean-Tokens-Used", "18400")
            .add("X-Codevean-Tokens-Limit", "50000")
            .add("X-Codevean-Requests-Used", "9")
            .add("X-Codevean-Requests-Limit", "30")
            .add("X-Codevean-Reset-At", "1797033600")
            .build()

        val parsed = MultiProviderAiClient.parseCloudQuotaHeaders(headers)
        assertNotNull(parsed)
        assertEquals(18_400, parsed!!.usedTokens)
        assertEquals(50_000, parsed.tokenLimit)
        assertEquals(9, parsed.usedRequests)
        assertEquals(30, parsed.requestLimit)
        assertEquals(1_797_033_600_000L, parsed.resetAtEpochMs)

        val synced = SettingsRepository.applyCloudQuotaUsage(
            current = CodeveanCloudQuota(utcDay = "2026-12-11", accountKey = "uid_1"),
            currentUtcDay = "2026-12-11",
            accountKey = "uid_1",
            tokensDelta = 0,
            requestsDelta = 0,
            serverSnapshot = parsed,
            nextResetAtEpochMs = 1_797_033_600_000L
        )
        assertEquals(18_400, synced.usedTokens)
        assertEquals(50_000, synced.tokenLimit)
        assertEquals(9, synced.usedRequests)
        assertEquals(30, synced.requestLimit)
        assertTrue(synced.isServerSynced)

        val exhausted = SettingsRepository.applyCloudQuotaExhausted(
            current = synced,
            currentUtcDay = "2026-12-11",
            accountKey = "uid_1",
            serverSnapshot = null,
            nextResetAtEpochMs = 1_797_033_600_000L
        )
        assertTrue(exhausted.isExhausted)
        assertEquals(30, exhausted.usedRequests)
        assertNull(MultiProviderAiClient.parseCloudQuotaHeaders(Headers.Builder().build()))
    }

    @Test
    fun `codevean cloud chat payload enables stream usage and enforces output token caps`() {
        val client = MultiProviderAiClient.forTesting(
            secrets = mapOf(AiProvider.CODEVEAN_CLOUD.vaultKey to "gho_test_token"),
            okHttpClient = OkHttpClient()
        )
        val req = GeminiGenerateRequest(
            contents = listOf(GeminiContent(role = "user", parts = listOf(GeminiPart(text = "Hello")))),
            generationConfig = GeminiGenerationConfig(temperature = 0.25, maxOutputTokens = 8192)
        )

        val autoPayload = client.buildOpenAiChatPayload(AiProvider.CODEVEAN_CLOUD, "auto", req)
        assertEquals(
            "true",
            autoPayload["stream_options"]?.jsonObject?.get("include_usage")?.jsonPrimitive?.content
        )
        assertEquals(
            MultiProviderAiClient.CODEVEAN_CLOUD_MAX_OUTPUT_AUTO,
            autoPayload["max_tokens"]?.jsonPrimitive?.intOrNull
        )

        val fastPayload = client.buildOpenAiChatPayload(AiProvider.CODEVEAN_CLOUD, "fast", req)
        assertEquals(
            MultiProviderAiClient.CODEVEAN_CLOUD_MAX_OUTPUT_FAST,
            fastPayload["max_tokens"]?.jsonPrimitive?.intOrNull
        )

        val deepPayload = client.buildOpenAiChatPayload(AiProvider.CODEVEAN_CLOUD, "deep", req)
        assertEquals(
            MultiProviderAiClient.CODEVEAN_CLOUD_MAX_OUTPUT_DEEP,
            deepPayload["max_tokens"]?.jsonPrimitive?.intOrNull
        )
    }

    @Test
    fun `core ui state shows account-wide cloud quota identically across projects and keeps per-thread context for byok`() {
        val sharedQuota = CodeveanCloudQuota(
            utcDay = "2026-12-11",
            accountKey = "uid_same",
            usedTokens = 10_000,
            tokenLimit = 40_000,
            usedRequests = 5,
            requestLimit = 25
        )
        val projectAState = CoreUiState(
            selectedProvider = AiProvider.CODEVEAN_CLOUD,
            activeThreadTokenCount = 0,
            cloudQuota = sharedQuota
        )
        val projectBState = CoreUiState(
            selectedProvider = AiProvider.CODEVEAN_CLOUD,
            activeThreadTokenCount = 14_000,
            cloudQuota = sharedQuota
        )
        assertEquals(10_000, projectAState.usedTokens)
        assertEquals(40_000, projectAState.maxTokens)
        assertEquals(projectAState.usedTokens, projectBState.usedTokens)
        assertEquals(projectAState.maxTokens, projectBState.maxTokens)
        assertEquals(25, projectAState.contextUsagePercent)

        val byokState = CoreUiState(
            selectedProvider = AiProvider.GEMINI,
            selectedModel = CoreModelOption(
                id = "gemini-2.5-flash",
                displayName = "Gemini 2.5 Flash",
                contextWindowTokens = 1_048_576
            ),
            activeThreadTokenCount = 4_200,
            cloudQuota = sharedQuota
        )
        assertEquals(4_200, byokState.usedTokens)
        assertEquals(1_048_576, byokState.maxTokens)
    }

    @Test
    fun `formatQuotaResetCountdown renders clean relative reset label`() {
        val now = 1_700_000_000_000L
        assertEquals(
            "resets in 5h 30m",
            SettingsRepository.formatQuotaResetCountdown(
                resetAtEpochMs = now + (5 * 60 + 30) * 60_000L,
                nowEpochMs = now
            )
        )
        assertEquals(
            "resets in 45m",
            SettingsRepository.formatQuotaResetCountdown(
                resetAtEpochMs = now + 45 * 60_000L,
                nowEpochMs = now
            )
        )
        assertEquals(
            "resets 00:00 UTC",
            SettingsRepository.formatQuotaResetCountdown(
                resetAtEpochMs = now + 10_000L,
                nowEpochMs = now
            )
        )
    }
}
