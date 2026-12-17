package com.sidvean.codevean.feature.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Throttles streaming text and thought delta updates into 70 ms batches so rapid SSE
 * chunks do not saturate Jetpack Compose recompositions while preserving exact token
 * isolation across overlapping/cancelled turns.
 */
internal class CoreStreamDeltaBuffer(
    private val scope: CoroutineScope,
    private val onApplyDelta: (messageId: String, text: String?, thought: String?) -> Unit
) {
    private val lock = Any()
    private var flushJob: Job? = null
    private var pendingStreamToken: String? = null
    private var pendingMessageId: String? = null
    private var pendingText: String? = null
    private var pendingThought: String? = null

    fun scheduleDeltaFlush(
        streamToken: String,
        messageId: String,
        text: String? = null,
        thought: String? = null
    ) {
        synchronized(lock) {
            pendingStreamToken = streamToken
            pendingMessageId = messageId
            if (text != null) pendingText = text
            if (thought != null) pendingThought = thought
            if (flushJob?.isActive != true) {
                flushJob = scope.launch {
                    delay(DELTA_THROTTLE_MS)
                    flushPendingDeltas(streamToken)
                }
            }
        }
    }

    fun flushPendingDeltas(expectedStreamToken: String? = null) {
        val messageId: String?
        val textToApply: String?
        val thoughtToApply: String?
        synchronized(lock) {
            if (expectedStreamToken != null &&
                pendingStreamToken != null &&
                pendingStreamToken != expectedStreamToken
            ) {
                return
            }
            flushJob?.cancel()
            flushJob = null
            messageId = pendingMessageId
            textToApply = pendingText
            thoughtToApply = pendingThought
            pendingStreamToken = null
            pendingMessageId = null
            pendingText = null
            pendingThought = null
        }
        if (messageId != null && (textToApply != null || thoughtToApply != null)) {
            onApplyDelta(messageId, textToApply, thoughtToApply)
        }
    }

    fun clear() {
        synchronized(lock) {
            flushJob?.cancel()
            flushJob = null
            pendingStreamToken = null
            pendingMessageId = null
            pendingText = null
            pendingThought = null
        }
    }

    private companion object {
        const val DELTA_THROTTLE_MS = 70L
    }
}
