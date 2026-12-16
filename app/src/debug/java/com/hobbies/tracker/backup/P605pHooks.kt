package com.hobbies.tracker.backup

import com.hobbies.tracker.rpg.SceneStyle
import com.hobbies.tracker.rpg.VillageMotion
import com.hobbies.tracker.ui.screens.VillageProof

/**
 * P6-05p village proof (D255/D256), Hobbies Test only. KEY=value lines; everything is in memory (nothing saved).
 *   test_p605p get        : ALLOWED, SHOWN, ERROR, BUILDS, FRAMES, SKY, WEATHER, CROWD, ENTITIES, LISTED, ALL_REACHABLE,
 *                           DRAWN, CULLED, HERO_X, TARGET, CAM, WALKING, STILL, AVG_MS, P95_MS, MAX_MS, STAT_FRAMES,
 *                           GATE_LOCKED, GATE_ROW, GATE_PAINTED, HERO_PAINTED, COMPANIONS
 *                           MODE, SELECTED, SELECTED_ROW, MAP_ZOOM, LOOP_TICKS
 *   test_p605p set:mode=MAP|STRIP,sky=dusk|now,weather=PETALS|today,crowd=0|100|300|500,tour=1|0,companions=1|0,gate=1|0,tier=0..9,style=CINEMATIC|LIVELY|GENTLE,motion=FULL|CALM|OFF|auto,stats=reset,query=Lantern_spirit_500 (underscores = spaces)
 *   test_p605p walk:<x>   : strip: the same as a tap at world x (0..2160)
 *   test_p605p tap:<fx>,<fy> : map: the same as a tap at that fraction of the picture (uses the last frame's camera)
 *   test_p605p select:<id>|none : map: the same as a list row's Show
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
                    "mode" -> VillageProof.mode = VillageProof.Mode.valueOf(v)
                    // STILL has no living layers (the page would show nothing): refused (review).
                    "style" -> SceneStyle.valueOf(v).takeIf { it != SceneStyle.STILL }?.let { VillageProof.style = it }
                    "stats" -> if (v == "reset") VillageProof.stats.reset()
                    "query" -> VillageProof.query = v.replace('_', ' ')
                    // The emulator runs at any hour: FULL tests the moving picture in quiet hours too; auto = the app's level.
                    "motion" -> VillageProof.forceMotion = if (v == "auto") null else com.hobbies.tracker.ui.fx.MotionLevel.valueOf(v)
                }
            }
        }
        if (arg.startsWith("walk:")) arg.removePrefix("walk:").toFloatOrNull()?.let { VillageProof.walkTo(it) }
        if (arg.startsWith("select:")) VillageProof.select(arg.removePrefix("select:").takeIf { it != "none" })
        if (arg.startsWith("tap:")) {
            val xy = arg.removePrefix("tap:").split(',').mapNotNull { it.toFloatOrNull() }
            if (xy.size == 2) line("TAP_HIT", VillageProof.tapMap(xy[0] * 1000f, xy[1] * 1000f * VillageMotion.VIEW_H / VillageMotion.VIEW_W, 1000f)?.id ?: "none")
        }
        if (arg == "probe") {
            val a = VillageProof.hero.x
            kotlinx.coroutines.delay(1500)
            line("MOVED_BY", String.format(java.util.Locale.ROOT, "%.1f", VillageProof.hero.x - a))
        }
        val L = VillageProof.shown
        val M = VillageProof.shownMap
        val rows = VillageProof.entries(VillageProof.motionT)
        line("ALLOWED", VillageProof.allowed)
        line("MODE", VillageProof.mode)
        line("SHOWN", if (VillageProof.mode == VillageProof.Mode.MAP) (if (M == null) "none" else "${M.wPx}x${M.hPx}") else (if (L == null) "none" else "${L.wPx}x${L.hPx}"))
        line("ERROR", VillageProof.lastError ?: "none")
        line("BUILDS", VillageProof.builds)
        line("FRAMES", VillageProof.frames)
        line("SKY", VillageProof.skyNow())
        line("WEATHER", VillageProof.weatherNow())
        line("CROWD", VillageProof.crowd)
        line("ENTITIES", VillageProof.entityCount())
        line("LISTED", rows.size)
        line("ALL_REACHABLE", rows.size == VillageProof.entityCount() && rows.map { it.id }.toSet().size == rows.size)
        line("DRAWN", VillageProof.lastDrawn)
        line("CULLED", VillageProof.lastCulled)
        line("LOOP_TICKS", VillageProof.loopTicks)
        line("SELECTED", VillageProof.selected ?: "none")
        line("SELECTED_ROW", VillageProof.selected?.let { id -> rows.firstOrNull { it.id == id }?.name } ?: "none")
        line("MAP_ZOOM", String.format(java.util.Locale.ROOT, "%.2f", VillageProof.mapCam.zoom))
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
        line("GATE_PAINTED", if (VillageProof.mode == VillageProof.Mode.MAP) M?.gatePainted else L?.gatePainted)
        line("HERO_PAINTED", if (VillageProof.mode == VillageProof.Mode.MAP) M?.heroPainted else L?.heroPainted)
        line("COMPANIONS", VillageProof.companions)
        line("FORCE_MOTION", VillageProof.forceMotion ?: "auto")
        line("QUERY", VillageProof.query)
        line("FILTERED", VillageProof.rows(VillageProof.query).joinToString("|") { it.name }.let { if (it.length > 200) VillageProof.rows(VillageProof.query).size.toString() + " rows" else it.ifEmpty { "none" } })
    }
}
