package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.rpg.CompanionArt
import com.hobbies.tracker.rpg.SanctuaryLayout
import com.hobbies.tracker.rpg.SanctuaryLayout.Where as W
import com.hobbies.tracker.rpg.SanctuaryScene
import com.hobbies.tracker.rpg.SceneStyle
import com.hobbies.tracker.ui.screens.SanctuaryProof
import java.io.File
import java.security.MessageDigest

/**
 * P6-07p sanctuary proof, Hobbies Test only. KEY=value lines; everything is in memory (nothing saved).
 *   test_p607p get    : ALLOWED, VIEW, SHOWN, SHOWN_VIEW (= last built view), BUILT_SKY, BUILT_SIZE, ERROR, BUILDS, FRAMES, SKY, SIZE, IN_SANCTUARY, WITH_HERO, REMEMBERED,
 *                       FALLEN, REVIVED, TRIPS, ROWS, ALL_LISTED, STATES_OK, DRAWN, CULLED, HERO_X, TARGET, CAM, WALKING,
 *                       STILL, AVG_MS, P95_MS, MAX_MS, STAT_FRAMES, PAINTED, PAINTED_READY, SELECTED, PANEL, SAVE_SHA
 *   test_p607p set:view=SANCTUARY|GROUNDS|MEMORIAL,sky=dusk|default,size=24|120|300|600,painted=1|0,tour=1|0,
 *                  style=CINEMATIC|LIVELY|GENTLE,query=<text, _ = space>,family=MANGA|all,state=FALLEN|all,stats=reset
 *   test_p607p walk:<x> : walk to world x (0..2160); tap:<x> : the same as a tap on the picture (memorial: opens a stone)
 *   test_p607p probe    : reads HERO_X, waits 1.5 s inside the app, reads it again (MOVED_BY)
 * SAVE_SHA = SHA-256 of the hero file (`rpg_state.json`) or "absent": the smoke run compares it before and after
 * visiting every place, so viewing provably changes nothing that is saved (no grant, no regrant).
 */
object P607pHooks {
    suspend fun step(ctx: Context, arg: String, out: StringBuilder) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        fun f1(v: Float) = String.format(java.util.Locale.ROOT, "%.1f", v)
        if (arg.startsWith("set:")) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    "view" -> SanctuaryProof.open(SanctuaryScene.View.valueOf(v))
                    "sky" -> SanctuaryProof.sky = if (v == "default") null else v
                    "size" -> { SanctuaryProof.size = v.toInt().coerceIn(0, 600); SanctuaryProof.selected = null }
                    "painted" -> SanctuaryProof.painted = v == "1"
                    "tour" -> SanctuaryProof.tour = v == "1"
                    "style" -> SanctuaryProof.style = SceneStyle.valueOf(v)
                    "query" -> SanctuaryProof.query = v.replace('_', ' ') // adb splits on spaces: "_" stands for one
                    "family" -> SanctuaryProof.family = if (v == "all") null else SanctuaryLayout.Family.valueOf(v)
                    "state" -> SanctuaryProof.state = if (v == "all") null else SanctuaryLayout.State.valueOf(v)
                    "stats" -> if (v == "reset") SanctuaryProof.stats.reset()
                }
            }
        }
        if (arg.startsWith("walk:")) SanctuaryProof.walkTo(arg.removePrefix("walk:").toFloat())
        if (arg.startsWith("tap:")) SanctuaryProof.tap(arg.removePrefix("tap:").toFloat())
        if (arg == "probe") {
            val a = SanctuaryProof.hero.x
            kotlinx.coroutines.delay(1500)
            line("MOVED_BY", f1(SanctuaryProof.hero.x - a))
        }
        val all = SanctuaryProof.all()
        val rows = SanctuaryProof.rows()
        val L = SanctuaryProof.shown
        line("ALLOWED", SanctuaryProof.allowed)
        line("VIEW", SanctuaryProof.view)
        line("SHOWN", if (L == null) "none" else "${L.wPx}x${L.hPx}")
        line("SHOWN_VIEW", SanctuaryProof.builtView ?: "none")
        line("BUILT_SKY", SanctuaryProof.builtSky ?: "none")
        line("BUILT_SIZE", SanctuaryProof.builtSize)
        line("ERROR", SanctuaryProof.lastError ?: "none")
        line("BUILDS", SanctuaryProof.builds)
        line("FRAMES", SanctuaryProof.frames)
        line("SKY", SanctuaryProof.skyNow())
        line("SIZE", all.size)
        line("IN_SANCTUARY", all.count { it.where == W.SANCTUARY })
        line("WITH_HERO", all.count { it.where == W.HERO })
        line("REMEMBERED", SanctuaryLayout.memorial(all).size)
        line("FALLEN", all.count { it.state == SanctuaryLayout.State.FALLEN })
        line("REVIVED", all.count { it.state == SanctuaryLayout.State.REVIVED })
        line("TRIPS", SanctuaryProof.trips().size)
        line("ROWS", rows.size)
        // With no search or filter, the list holds every companion / remembered fall / expedition exactly once (C06).
        val expected = when (SanctuaryProof.view) {
            SanctuaryScene.View.SANCTUARY -> all.size
            SanctuaryScene.View.MEMORIAL -> SanctuaryLayout.memorial(all).size
            SanctuaryScene.View.GROUNDS -> SanctuaryProof.trips().size
        }
        val unfiltered = SanctuaryProof.query.isBlank() && SanctuaryProof.family == null && SanctuaryProof.state == null
        line("ALL_LISTED", if (!unfiltered) "filtered" else rows.size == expected && rows.map { it.id }.toSet().size == rows.size)
        // Lifecycle placement (I05): finished in the sanctuary only, fallen in the memorial only, revived with the hero AND
        // still remembered (the stone stays), every other state with the hero.
        line("STATES_OK", all.all { d ->
            when (d.state) {
                SanctuaryLayout.State.FINISHED -> d.where == W.SANCTUARY && d.form == 3 && (!d.remembered || d.cameBack)
                SanctuaryLayout.State.FALLEN -> d.where == W.MEMORIAL && d.remembered && !d.cameBack
                SanctuaryLayout.State.REVIVED -> d.where == W.HERO && d.cameBack && d.backAt!! > d.fellAt!!
                else -> d.where == W.HERO && d.form < 3 && (!d.remembered || d.cameBack)
            }
        })
        line("DRAWN", SanctuaryScene.lastDrawn)
        line("CULLED", SanctuaryScene.lastCulled)
        line("HERO_X", f1(SanctuaryProof.hero.x))
        line("TARGET", f1(SanctuaryProof.hero.target))
        line("CAM", f1(SanctuaryProof.cam))
        line("WALKING", SanctuaryProof.hero.walking)
        line("STILL", SanctuaryProof.still)
        val st = SanctuaryProof.stats
        line("AVG_MS", String.format(java.util.Locale.ROOT, "%.2f", st.avg()))
        line("P95_MS", String.format(java.util.Locale.ROOT, "%.2f", st.p95()))
        line("MAX_MS", String.format(java.util.Locale.ROOT, "%.2f", st.max()))
        line("STAT_FRAMES", st.count())
        line("PAINTED", SanctuaryProof.painted)
        line("PAINTED_READY", CompanionArt.ready)
        line("SELECTED", SanctuaryProof.selected ?: "none")
        val sel = SanctuaryProof.selected?.let { id -> all.firstOrNull { it.id == id } }
        line("PANEL", sel?.let { SanctuaryLayout.panel(it).size } ?: 0)
        line("SAVE_SHA", sha(File(ctx.filesDir, "rpg_state.json")))
    }

    private fun sha(f: File): String = if (!f.exists()) "absent" else
        MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }.take(16)
}
