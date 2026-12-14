package com.sidvean.codevean.core.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import java.util.WeakHashMap

/**
 * Reference-counted guard for [WindowManager.LayoutParams.FLAG_SECURE].
 * Keeps sensitive screens (BYOK API keys & GitHub PAT editors) excluded from Android Recents
 * thumbnails and screenshots while active, and clears the flag cleanly on exit.
 */
object SecureWindowGuard {

    private val lock = Any()
    private val activeHolds = WeakHashMap<Window, Int>()

    fun acquire(window: Window) {
        synchronized(lock) {
            val nextCount = (activeHolds[window] ?: 0) + 1
            activeHolds[window] = nextCount
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    fun release(window: Window) {
        synchronized(lock) {
            val current = activeHolds[window] ?: 0
            val nextCount = (current - 1).coerceAtLeast(0)
            if (nextCount == 0) {
                activeHolds.remove(window)
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                activeHolds[window] = nextCount
            }
        }
    }

    internal fun activeHoldCount(window: Window): Int = synchronized(lock) {
        activeHolds[window] ?: 0
    }
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Applies [WindowManager.LayoutParams.FLAG_SECURE] to the host [Activity]'s [Window]
 * while [enabled] is true and clears it cleanly when disabled or disposed.
 */
@Composable
fun SecureWindowEffect(enabled: Boolean = true) {
    val context = LocalContext.current
    DisposableEffect(context, enabled) {
        val window = if (enabled) context.findActivity()?.window else null
        if (window != null) {
            SecureWindowGuard.acquire(window)
        }
        onDispose {
            if (window != null) {
                SecureWindowGuard.release(window)
            }
        }
    }
}
