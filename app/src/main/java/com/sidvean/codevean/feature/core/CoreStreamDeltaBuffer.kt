package com.sidvean.codevean.feature.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Accumulates incremental streaming text and thought chunks inside reusable [StringBuilder]s
 * and flushes immutable UI snapshots on a 50 ms frame-paced throttle (with immediate flush on
 * ToolCall, Done, or Error). Eliminates O(N^2) per-chunk string copying.
 */
internal class CoreStreamDeltaBuffer(
    private val scope: CoroutineScope,
    private val throttleMs: Long = DELTA_THROTTLE_MS,
    private val onApplyDelta: (messageId: String, text: String?, thought: String?) -> Unit
) {
    private val lock = Any()
    private val textBuilder = StringBuilder()
    private val thoughtBuilder = StringBuilder()
    private var hasTextUpdate = false
    private var hasThoughtUpdate = false
    private var flushJob: Job? = null
    private var pendingStreamToken: String? = null
    private var pendingMessageId: String? = null

    /**
     * Appends an incremental [textDelta] and/or [thoughtDelta] chunk to the reusable buffer
     * and schedules a throttled flush if one is not already active.
     */
    fun appendDelta(
        streamToken: String,
        messageId: String,
        textDelta: String? = null,
        thoughtDelta: String? = null
    ) {
        if (textDelta.isNullOrEmpty() && thoughtDelta.isNullOrEmpty()) return
        synchronized(lock) {
            if (pendingStreamToken != null && pendingStreamToken != streamToken) {
                textBuilder.setLength(0)
                thoughtBuilder.setLength(0)
                hasTextUpdate = false
                hasThoughtUpdate = false
            }
            pendingStreamToken = streamToken
            pendingMessageId = messageId
            if (!textDelta.isNullOrEmpty()) {
                textBuilder.append(textDelta)
                hasTextUpdate = true
            }
            if (!thoughtDelta.isNullOrEmpty()) {
                thoughtBuilder.append(thoughtDelta)
                hasThoughtUpdate = true
            }
            scheduleFlushLocked(streamToken)
        }
    }

    /**
     * Backwards-compatible replacement API for tests or full-snapshot callers.
     */
    fun scheduleDeltaFlush(
        streamToken: String,
        messageId: String,
        text: String? = null,
        thought: String? = null
    ) {
        synchronized(lock) {
            pendingStreamToken = streamToken
            pendingMessageId = messageId
            if (text != null) {
                textBuilder.setLength(0)
                textBuilder.append(text)
                hasTextUpdate = true
            }
            if (thought != null) {
                thoughtBuilder.setLength(0)
                thoughtBuilder.append(thought)
                hasThoughtUpdate = true
            }
            scheduleFlushLocked(streamToken)
        }
    }

    private fun scheduleFlushLocked(streamToken: String) {
        if (flushJob?.isActive != true) {
            flushJob = scope.launch {
                delay(throttleMs)
                flushPendingDeltas(streamToken)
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
            textToApply = if (hasTextUpdate) textBuilder.toString() else null
            thoughtToApply = if (hasThoughtUpdate) thoughtBuilder.toString() else null
            hasTextUpdate = false
            hasThoughtUpdate = false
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
            textBuilder.setLength(0)
            thoughtBuilder.setLength(0)
            hasTextUpdate = false
            hasThoughtUpdate = false
        }
    }

    companion object {
        const val DELTA_THROTTLE_MS = 50L
    }
}
