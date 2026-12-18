package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.VillageMotion
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.screens.WorldFacts
import com.hobbies.tracker.ui.screens.WorldLive
import com.hobbies.tracker.ui.screens.WorldPrefs
import com.hobbies.tracker.world.World

/**
 * P6-05 living world (route `world`), Hobbies Test only. KEY=value lines. The hook drives the same controller as taps
 * and list rows; made-up facts stay in memory (never written). Reading the save is read only.
 *   test_p605 get   : LIVE, MODE, SHOWN, ERROR, CATALOG_ERROR, BUILDS, PREVIEW_BUILDS, PREVIEW_FLAT, PREVIEW, FRAMES, LOOP_TICKS, STILL,
 *                     FACTS (save|test), HOME_TIER, SAVE_HOME, KILLS, CHAPTERS_OK, OPEN, LOCKED, LOCKED_NAMED, LOCKED_ENTRY,
 *                     WORLD_IDS, MANIFEST, CREW, ENTITIES, LISTED, DRAWN_IDS, ALL_REACHABLE, DRAWN, CULLED, SELECTED, SELECTED_ROW,
 *                     MAP_ZOOM, HERO_X, TARGET, CAM, WALKING, AVG_MS, P95_MS, MAX_MS, STAT_FRAMES, FILTERED
 *   test_p605 set:mode=MAP|STRIP,crowd=0..500,motion=FULL|REDUCED|OFF|auto,sky=dusk|now,query=Text_with_underscores,
 *                 stats=reset,preview=1|0,facts=save,ach=finish1+hours10,kills=N,story=N,tier=0..9
 *                 (any of ach/kills/story/tier switches to made-up facts, starting from none; facts=save goes back)
 *   test_p605 walk:<x> | select:<id>|none | tap:<fx>,<fy> | probe
 */
object P605Hooks {
    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        // The save, read only (what the screen derives from when no made-up facts are set).
        val st = c.rpgStore.state.value
        val items = c.repo.allItemsOnce()
        val unlocked = c.repo.prefs.get().unlocked
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            WorldPrefs.load(c)
            if (arg.startsWith("set:")) {
                var f = WorldLive.testFacts
                arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                    val (k, v) = kv.split('=', limit = 2)
                    fun made() = f ?: World.Facts(0, emptySet(), 0, 0, WorldFacts.crew(st, items))
                    when (k) {
                        "mode" -> WorldPrefs.setMode(c, WorldLive.Mode.valueOf(v))
                        "crowd" -> WorldLive.crowd = v.toInt().coerceIn(0, 500)
                        "motion" -> WorldLive.forceMotion = if (v == "auto") null else com.hobbies.tracker.ui.fx.MotionLevel.valueOf(v)
                        "sky" -> WorldLive.forceSky = if (v == "now") null else v
                        "query" -> WorldLive.query = v.replace('_', ' ')
                        "stats" -> if (v == "reset") WorldLive.stats.reset()
                        "preview" -> WorldPrefs.setPreview(c, v == "1")
                        "facts" -> if (v == "save") f = null
                        "ach" -> f = made().copy(achievements = v.split('+').filter { it.isNotBlank() }.toSet())
                        "kills" -> f = made().copy(kills = v.toInt())
                        "story" -> f = made().copy(storyUnlocks = v.toInt())
                        "tier" -> f = made().copy(homeTier = v.toInt())
                    }
                }
                WorldLive.testFacts = f
            }
            if (arg.startsWith("walk:")) arg.removePrefix("walk:").toFloatOrNull()?.let { WorldLive.walkTo(it) }
            if (arg.startsWith("select:")) WorldLive.select(arg.removePrefix("select:").takeIf { it != "none" })
            if (arg.startsWith("tap:")) {
                val xy = arg.removePrefix("tap:").split(',').mapNotNull { it.toFloatOrNull() }
                if (xy.size == 2) line("TAP_HIT", WorldLive.tapMap(xy[0] * 1000f, xy[1] * 1000f * VillageMotion.VIEW_H / VillageMotion.VIEW_W, 1000f)?.id ?: "none")
            }
            if (arg == "probe") {
                val a = WorldLive.hero.x
                kotlinx.coroutines.delay(1500)
                line("MOVED_BY", String.format(java.util.Locale.ROOT, "%.1f", WorldLive.hero.x - a))
            }
        }
        // Let the screen derive again after a change (one or two frames).
        kotlinx.coroutines.delay(400)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            val v = WorldLive.view
            val rows = WorldLive.rows()
            val f = java.util.Locale.ROOT
            line("LIVE", WorldLive.live)
            line("MODE", WorldLive.mode)
            val shown = if (WorldLive.mode == WorldLive.Mode.MAP) WorldLive.shownMap?.let { "${it.wPx}x${it.hPx}" } else WorldLive.shown?.let { "${it.wPx}x${it.hPx}" }
            line("SHOWN", shown ?: "none")
            line("ERROR", WorldLive.lastError ?: "none")
            line("CATALOG_ERROR", WorldLive.catalogError ?: "none")
            line("BUILDS", WorldLive.builds)
            line("PREVIEW_BUILDS", WorldLive.previewBuilds)
            line("PREVIEW_FLAT", WorldLive.previewFlat) // D671: each Home preview is kept as one flat bitmap
            line("PREVIEW", WorldPrefs.preview)
            line("FRAMES", WorldLive.frames)
            line("LOOP_TICKS", WorldLive.loopTicks)
            line("STILL", WorldLive.still)
            line("FACTS", if (WorldLive.testFacts == null) "save" else "test")
            line("HOME_TIER", v?.homeTier ?: "none")
            line("SAVE_HOME", WorldFacts.homeTier(st))
            line("KILLS", WorldFacts.kills(st))
            line("OPEN", v?.places?.filter { it.open }?.joinToString("|") { it.id } ?: "none")
            line("LOCKED", v?.places?.count { !it.open && it.present } ?: 0)
            // The spoiler wall: a locked place's row never carries its name, and it opens nothing.
            line("LOCKED_NAMED", v?.places?.count { p -> !p.open && rows.any { it.id == p.id && it.label != World.LOCKED } } ?: 0)
            line("LOCKED_ENTRY", v?.places?.count { p -> !p.open && (p.opens != null || rows.any { it.id == p.id && it.opens != null }) } ?: 0)
            line("WORLD_IDS", v?.places?.joinToString("|") { (if (it.open) "+" else "-") + it.id } ?: "none")
            line("MANIFEST", v?.let { World.manifest(it, WorldLive.skyNow(), WorldLive.still).assets.joinToString("|") } ?: "none")
            line("CREW", v?.crew?.joinToString("|") { it.id }?.ifEmpty { "none" } ?: "none")
            line("ENTITIES", WorldLive.entityCount())
            line("LISTED", rows.size)
            // C06: everything the renderer actually drew (places, companions) and every entity of the view has its own row.
            val rowIds = rows.map { it.id }.toSet()
            val drawnPlaces = WorldLive.shownMap?.mapPlaces?.map { it.id } ?: WorldLive.shown?.places?.map { it.id } ?: emptyList()
            val drawnCrew = v?.let { WorldLive.crew(it).map { c -> c.id } }.orEmpty()
            val viewIds = v?.let { it.shown.map { p -> p.id } + it.crew.map { c -> c.id } }.orEmpty()
            line("DRAWN_IDS", (drawnPlaces + drawnCrew).size)
            line("ALL_REACHABLE", v != null && (WorldLive.shown != null || WorldLive.shownMap != null) && rowIds.size == rows.size &&
                rowIds.containsAll(drawnPlaces) && rowIds.containsAll(drawnCrew) && rowIds.containsAll(viewIds) && rows.size == WorldLive.entityCount())
            line("DRAWN", if (WorldLive.mode == WorldLive.Mode.MAP) com.hobbies.tracker.rpg.VillageMapScene.lastDrawn else com.hobbies.tracker.rpg.VillageScene.lastDrawn)
            line("CULLED", if (WorldLive.mode == WorldLive.Mode.MAP) com.hobbies.tracker.rpg.VillageMapScene.lastCulled else com.hobbies.tracker.rpg.VillageScene.lastCulled)
            line("SELECTED", WorldLive.selected ?: "none")
            line("SELECTED_ROW", WorldLive.selected?.let { id -> rows.firstOrNull { it.id == id }?.label } ?: "none")
            line("MAP_ZOOM", String.format(f, "%.2f", WorldLive.mapCam.zoom))
            line("HERO_X", String.format(f, "%.1f", WorldLive.hero.x))
            line("TARGET", String.format(f, "%.1f", WorldLive.hero.target))
            line("CAM", String.format(f, "%.1f", WorldLive.cam))
            line("WALKING", WorldLive.hero.walking)
            val s = WorldLive.stats
            line("AVG_MS", String.format(f, "%.2f", s.avg()))
            line("P95_MS", String.format(f, "%.2f", s.p95()))
            line("MAX_MS", String.format(f, "%.2f", s.max()))
            line("STAT_FRAMES", s.count())
            val hits = World.search(rows, WorldLive.query)
            // Ids only (never a companion's name in the public CI log).
            line("FILTERED", if (hits.size > 6) "${hits.size} rows" else hits.joinToString("|") { it.id }.ifEmpty { "none" })
        }
    }
}
