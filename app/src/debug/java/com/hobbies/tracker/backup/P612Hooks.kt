package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.fx.PowerSave
import com.hobbies.tracker.ui.screens.HeroSceneChoice
import com.hobbies.tracker.ui.screens.WorldLive

/**
 * P6-12 (D711) battery mode of the living scenes, Hobbies Test only. KEY=value lines. Nothing is stored: the forced
 * value lives in memory and a restart follows Android's battery saver again.
 *   test_p612 get : UPTIME_MS (to turn ticks into a rate), SAVER (now on?), SYSTEM (Android's battery saver), FORCED (on|off|auto), WORLD_FPS, WORLD_PARTICLES,
 *                   WORLD_BOKEH, FRAMES, LOOP_TICKS, HERO_FPS, HERO_TICKS
 *   test_p612 set:saver=on|off|auto
 *   test_p612 plus : P6-12b speed info (AC 2): PLUS_MS (one +1 through the +1 button's path on the first active title,
 *                    like the core +1 hook) and ROUND_MS (the reward round after it); PLUS=ok|none. Writes one test log.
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
        if (arg == "plus") {
            val repo = c.repo
            val item = repo.activeNow().minByOrNull { it.id }
            val t0 = android.os.SystemClock.elapsedRealtimeNanos()
            val r = item?.let { repo.plusOne(it.id) }
            val t1 = android.os.SystemClock.elapsedRealtimeNanos()
            runCatching { c.rpgStore.process() }
            val t2 = android.os.SystemClock.elapsedRealtimeNanos()
            line("PLUS", if (r != null) "ok" else "none")
            line("PLUS_MS", (t1 - t0) / 1_000_000)
            line("ROUND_MS", (t2 - t1) / 1_000_000)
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
