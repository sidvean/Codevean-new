package com.sidvean.codevean.core.designsystem

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize

/**
 * Lightweight tactile feedback helper backed by Compose's [LocalHapticFeedback].
 * Provides crisp, subtle ticks on navigation tab switches, Core Write/Execute gate
 * approvals/rejections, and Run/Build completion without requiring extra permissions.
 */
@Immutable
class CodeveanHaptics(
    private val haptic: HapticFeedback
) {
    /** Subtle tick on 4-tab navigation switching. */
    fun navTick() {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    /** Decisive confirmation tick when approving a Core Write or Execute gate. */
    fun gateApproved() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    /** Light tick when rejecting or denying a Core gate. */
    fun gateRejected() {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    /** Completion feedback when a workspace Run/Build transitions out of RUNNING. */
    fun buildCompleted(passed: Boolean) {
        haptic.performHapticFeedback(
            if (passed) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove
        )
    }
}

@Composable
fun rememberCodeveanHaptics(): CodeveanHaptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { CodeveanHaptics(feedback) }
}

/**
 * Snappy, critically damped spring (<300ms settle time) for expanding approval cards,
 * Find/Replace rows, and modal sheet state transitions.
 */
fun codeveanQuickSpring(): FiniteAnimationSpec<IntSize> = spring(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMedium
)
