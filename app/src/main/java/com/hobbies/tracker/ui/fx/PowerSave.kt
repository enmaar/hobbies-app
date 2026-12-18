package com.hobbies.tracker.ui.fx

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.hobbies.tracker.rpg.SceneMotion
import com.hobbies.tracker.rpg.SceneTuning

/**
 * P6-12 (D711): the living scenes (village, sanctuary, hero, companions) get calmer while Android's battery saver is on:
 * half the frames and fewer particles ([SceneMotion.saver]). It follows the system switch only, so there is **no new
 * stored setting** (nothing saved, backed up or synced); the Motion setting still decides first (Off and Reduced stay a
 * still frame or the calm scene). Compose state, so a scene recomposes when the switch flips.
 */
object PowerSave {
    /** Android's battery saver as last seen ([Observe] keeps it fresh while the app shows). */
    var system by mutableStateOf(false)
        private set
    /** Hobbies Test hook only: forces the battery mode on or off (null = follow the system). Never stored. */
    var forTest by mutableStateOf<Boolean?>(null)

    /** Whether the scenes run in battery mode now. */
    val on: Boolean get() = forTest ?: system

    /** The frame cap for the living scenes now. */
    val fps: Int get() = if (on) SceneMotion.SAVER_FPS else SceneMotion.FPS

    /** [t] as drawn now: the battery version while the saver is on. */
    fun apply(t: SceneTuning): SceneTuning = if (on) SceneMotion.saver(t) else t

    fun refresh(ctx: Context) {
        system = runCatching { (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode }.getOrDefault(false)
    }

    /** Reads the battery saver now and follows its changes while the app's screens are composed. */
    @Composable
    fun Observe() {
        val ctx = LocalContext.current.applicationContext
        DisposableEffect(ctx) {
            refresh(ctx)
            val rx = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) = refresh(ctx)
            }
            // A protected system broadcast still reaches a not-exported receiver; no other app can send to it.
            androidx.core.content.ContextCompat.registerReceiver(ctx, rx, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            onDispose { runCatching { ctx.unregisterReceiver(rx) } }
        }
    }
}
