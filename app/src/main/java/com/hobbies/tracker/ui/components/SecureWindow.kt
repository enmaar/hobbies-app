package com.hobbies.tracker.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import java.util.WeakHashMap

/**
 * P7-09 PRIV-4: while a private screen is up (prayer, reminders, gym, the private box, the recovery code), the window gets
 * FLAG_SECURE: no screenshot, no screen recording and a blank Recents preview. Several private layers can be up at once
 * (the recovery code over the Habits settings page), so the flag is counted per window and cleared only when the last one
 * leaves; before this, closing one layer cleared the flag under another.
 */
@Composable
fun SecureWindow() {
    val ctx = LocalContext.current
    DisposableEffect(ctx) {
        val w = ctx.activity()?.window
        if (w != null && SecureCount.acquire(w)) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (w != null && SecureCount.release(w)) w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/** How many private layers each window has up. Main thread only (composition effects). Pure, unit tested. */
internal object SecureCount {
    private val held = WeakHashMap<Any, Int>()

    /** True when this is the first holder: set the flag. */
    fun acquire(owner: Any): Boolean {
        val n = (held[owner] ?: 0) + 1
        held[owner] = n
        return n == 1
    }

    /** True when this was the last holder: clear the flag. A release without a hold changes nothing. */
    fun release(owner: Any): Boolean {
        val n = held[owner] ?: return false
        return if (n <= 1) { held.remove(owner); true } else { held[owner] = n - 1; false }
    }

    internal fun count(owner: Any): Int = held[owner] ?: 0
}

private fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

