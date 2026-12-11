package com.sidvean.codevean.core.designsystem

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize

/**
 * Differentiated tactile feedback helper backed by Android [View.performHapticFeedback]
 * (with Compose [HapticFeedback] fallback), providing distinct tactile signatures for
 * navigation ticks, confirmations, rejections, and build outcomes.
 */
@Immutable
class CodeveanHaptics(
    private val haptic: HapticFeedback,
    private val view: View? = null
) {
    /** Crisp subtle clock tick on navigation tab switching and lightweight toggles. */
    fun navTick() {
        val performed = view?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) == true
        if (!performed) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    /** Decisive confirmation pulse when approving a Core Write or Execute gate. */
    fun gateApproved() {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        val performed = view?.performHapticFeedback(constant) == true
        if (!performed) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    /** Distinct rejection buzz when denying a Core gate or cancelling a destructive action. */
    fun gateRejected() {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        val performed = view?.performHapticFeedback(constant) == true
        if (!performed) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    /** Completion feedback differentiating passed vs failed workspace Run/Build outcomes. */
    fun buildCompleted(passed: Boolean) {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (passed) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT
        } else {
            if (passed) HapticFeedbackConstants.VIRTUAL_KEY else HapticFeedbackConstants.LONG_PRESS
        }
        val performed = view?.performHapticFeedback(constant) == true
        if (!performed) {
            haptic.performHapticFeedback(
                if (passed) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove
            )
        }
    }
}

@Composable
fun rememberCodeveanHaptics(): CodeveanHaptics {
    val feedback = LocalHapticFeedback.current
    val view = LocalView.current
    return remember(feedback, view) { CodeveanHaptics(feedback, view) }
}

/**
 * Snappy, critically damped spring (<300ms settle time) for expanding approval cards,
 * Find/Replace rows, and modal sheet state transitions.
 */
fun codeveanQuickSpring(): FiniteAnimationSpec<IntSize> = spring(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMedium
)
