package com.hobbies.tracker.backup

import com.hobbies.tracker.rpg.SceneStyle
import com.hobbies.tracker.rpg.VillageMotion
import com.hobbies.tracker.rpg.VillageScene
import com.hobbies.tracker.ui.screens.VillageProof

/**
 * P6-05p village proof (D255/D256), Hobbies Test only. KEY=value lines; everything is in memory (nothing saved).
 *   test_p605p get        : ALLOWED, SHOWN, ERROR, BUILDS, FRAMES, SKY, WEATHER, CROWD, ENTITIES, LISTED, ALL_REACHABLE,
 *                           DRAWN, CULLED, HERO_X, TARGET, CAM, WALKING, STILL, AVG_MS, P95_MS, MAX_MS, STAT_FRAMES,
 *                           GATE_LOCKED, GATE_ROW, GATE_PAINTED, HERO_PAINTED, COMPANIONS
 *   test_p605p set:sky=dusk|now,weather=PETALS|today,crowd=0|100|300|500,tour=1|0,companions=1|0,gate=1|0,tier=0..9,style=CINEMATIC|LIVELY|GENTLE,stats=reset
 *   test_p605p walk:<x>   : the same as a tap at world x (0..2160)
 *   test_p605p probe      : reads HERO_X, waits 1.5 s inside the app, reads it again (MOVED_BY)
 */
object P605pHooks {
    suspend fun step(arg: String, out: StringBuilder) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.startsWith("set:")) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    "sky" -> VillageProof.sky = if (v == "now") null else v
                    "weather" -> VillageProof.weather = if (v == "today") null else VillageMotion.Weather.valueOf(v)
                    "crowd" -> VillageProof.crowd = v.toInt().coerceIn(0, 500)
                    "tour" -> VillageProof.tour = v == "1"
                    "companions" -> VillageProof.companions = v == "1"
                    "gate" -> VillageProof.gateLocked = v == "1"
                    "tier" -> VillageProof.homeTier = v.toInt().coerceIn(0, 9)
                    "style" -> VillageProof.style = SceneStyle.valueOf(v)
                    "stats" -> if (v == "reset") VillageProof.stats.reset()
                }
            }
        }
        if (arg.startsWith("walk:")) VillageProof.walkTo(arg.removePrefix("walk:").toFloat())
        if (arg == "probe") {
            val a = VillageProof.hero.x
            kotlinx.coroutines.delay(1500)
            line("MOVED_BY", String.format(java.util.Locale.ROOT, "%.1f", VillageProof.hero.x - a))
        }
        val L = VillageProof.shown
        val rows = VillageProof.entries(VillageProof.motionT)
        line("ALLOWED", VillageProof.allowed)
        line("SHOWN", if (L == null) "none" else "${L.wPx}x${L.hPx}")
        line("ERROR", VillageProof.lastError ?: "none")
        line("BUILDS", VillageProof.builds)
        line("FRAMES", VillageProof.frames)
        line("SKY", VillageProof.skyNow())
        line("WEATHER", VillageProof.weatherNow())
        line("CROWD", VillageProof.crowd)
        line("ENTITIES", VillageProof.entityCount())
        line("LISTED", rows.size)
        line("ALL_REACHABLE", rows.size == VillageProof.entityCount() && rows.map { it.id }.toSet().size == rows.size)
        line("DRAWN", VillageScene.lastDrawn)
        line("CULLED", VillageScene.lastCulled)
        line("HERO_X", String.format(java.util.Locale.ROOT, "%.1f", VillageProof.hero.x))
        line("TARGET", String.format(java.util.Locale.ROOT, "%.1f", VillageProof.hero.target))
        line("CAM", String.format(java.util.Locale.ROOT, "%.1f", VillageProof.cam))
        line("WALKING", VillageProof.hero.walking)
        line("STILL", VillageProof.still)
        val st = VillageProof.stats
        line("AVG_MS", String.format(java.util.Locale.ROOT, "%.2f", st.avg()))
        line("P95_MS", String.format(java.util.Locale.ROOT, "%.2f", st.p95()))
        line("MAX_MS", String.format(java.util.Locale.ROOT, "%.2f", st.max()))
        line("STAT_FRAMES", st.count())
        line("GATE_LOCKED", VillageProof.gateLocked)
        line("GATE_ROW", rows.firstOrNull { it.id == "rgn:east-gate" }?.name ?: "missing")
        line("GATE_PAINTED", L?.gatePainted)
        line("HERO_PAINTED", L?.heroPainted)
        line("COMPANIONS", VillageProof.companions)
    }
}
