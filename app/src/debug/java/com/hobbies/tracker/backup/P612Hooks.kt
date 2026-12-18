package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.ui.fx.PowerSave
import com.hobbies.tracker.ui.screens.HeroSceneChoice
import com.hobbies.tracker.ui.screens.WorldLive

/**
 * P6-12 (D701) battery mode of the living scenes, Hobbies Test only. KEY=value lines. Nothing is stored: the forced
 * value lives in memory and a restart follows Android's battery saver again.
 *   test_p612 get : UPTIME_MS (to turn ticks into a rate), SAVER (now on?), SYSTEM (Android's battery saver), FORCED (on|off|auto), WORLD_FPS, WORLD_PARTICLES,
 *                   WORLD_BOKEH, FRAMES, LOOP_TICKS, HERO_FPS, HERO_TICKS
 *   test_p612 set:saver=on|off|auto
 */
object P612Hooks {
    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            PowerSave.refresh(c)
            if (arg.startsWith("set:")) arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                if (k == "saver") PowerSave.forTest = when (v) { "on" -> true; "off" -> false; else -> null }
            }
        }
        // Let the scenes pick the change up (one recomposition and a few frames).
        kotlinx.coroutines.delay(600)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            line("UPTIME_MS", android.os.SystemClock.uptimeMillis())
            line("SAVER", PowerSave.on)
            line("SYSTEM", PowerSave.system)
            line("FORCED", when (PowerSave.forTest) { true -> "on"; false -> "off"; null -> "auto" })
            line("WORLD_FPS", WorldLive.fps)
            line("WORLD_PARTICLES", WorldLive.drawnParticles)
            line("WORLD_BOKEH", WorldLive.drawnBokeh)
            line("FRAMES", WorldLive.frames)
            line("LOOP_TICKS", WorldLive.loopTicks)
            line("HERO_FPS", HeroSceneChoice.fps)
            line("HERO_TICKS", HeroSceneChoice.ticks)
        }
    }
}
