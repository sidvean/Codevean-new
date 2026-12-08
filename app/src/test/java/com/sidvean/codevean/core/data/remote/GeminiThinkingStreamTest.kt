package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.feature.core.formatThinkingSeconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiThinkingStreamTest {

    @Test
    fun encodeEffectiveRequestJson_includesThinkingConfigOnlyWhenEnabled() {
        val baseRequest = GeminiGenerateRequest(
            contents = listOf(
                GeminiContent(
                    role = "user",
                    parts = listOf(GeminiPart(text = "Explain quick sort"))
                )
            ),
            generationConfig = GeminiGenerationConfig(temperature = 0.25, maxOutputTokens = 4096)
        )

        val withThinking = GeminiApiClient.encodeEffectiveRequestJson(baseRequest, enableThinking = true)
        assertTrue(withThinking.contains("\"thinkingConfig\""))
        assertTrue(withThinking.contains("\"includeThoughts\":true"))

        val withoutThinking = GeminiApiClient.encodeEffectiveRequestJson(baseRequest, enableThinking = false)
        assertFalse(withoutThinking.contains("\"thinkingConfig\""))
    }

    @Test
    fun parseSsePayload_splitsRealThoughtPartsFromAnswerTextChunks() {
        val sseJson = """
            {
              "candidates": [
                {
                  "content": {
                    "role": "model",
                    "parts": [
                      { "text": "Checking MainScreen.kt imports first.", "thought": true },
                      { "text": "Here is the fix:", "thought": false },
                      { "text": " Done." }
                    ]
                  }
                }
              ],
              "usageMetadata": {
                "promptTokenCount": 40,
                "candidatesTokenCount": 18,
                "totalTokenCount": 58
              }
            }
        """.trimIndent()

        val events = GeminiApiClient.parseSsePayload(sseJson)

        val thoughts = events.filterIsInstance<GeminiStreamEvent.ThoughtChunk>()
        val answers = events.filterIsInstance<GeminiStreamEvent.TextChunk>()
        val usage = events.filterIsInstance<GeminiStreamEvent.UsageUpdated>()

        assertEquals(listOf("Checking MainScreen.kt imports first."), thoughts.map { it.text })
        assertEquals(listOf("Here is the fix:", " Done."), answers.map { it.text })
        assertEquals(1, usage.size)
        assertEquals(58, usage.first().totalTokens)
    }

    @Test
    fun parseSsePayload_neverFakesThoughtsWhenThoughtFlagAbsent() {
        val sseJson = """
            {
              "candidates": [
                {
                  "content": {
                    "role": "model",
                    "parts": [
                      { "text": "Plain answer only." }
                    ]
                  },
                  "finishReason": "STOP"
                }
              ]
            }
        """.trimIndent()

        val events = GeminiApiClient.parseSsePayload(sseJson)

        assertTrue(events.filterIsInstance<GeminiStreamEvent.ThoughtChunk>().isEmpty())
        assertEquals(
            listOf("Plain answer only."),
            events.filterIsInstance<GeminiStreamEvent.TextChunk>().map { it.text }
        )
        assertEquals(
            "STOP",
            events.filterIsInstance<GeminiStreamEvent.Completed>().first().finishReason
        )
    }

    @Test
    fun formatThinkingSeconds_formatsCleanly() {
        assertEquals("1s", formatThinkingSeconds(0L))
        assertEquals("1s", formatThinkingSeconds(400L))
        assertEquals("3s", formatThinkingSeconds(2_700L))
        assertEquals("12s", formatThinkingSeconds(12_100L))
    }
}
