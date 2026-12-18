package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.SanctuaryFromSave
import com.hobbies.tracker.rpg.SanctuaryScene
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.screens.RegionsLive
import com.hobbies.tracker.ui.screens.SanctuaryProof
import com.hobbies.tracker.world.Regions

/**
 * P6-06+07 (D411/D412), Hobbies Test only: the village's Regions and Sanctuary views (route `world`; pick the view with
 * `test_p605 set:mode=REGIONS|SANCTUARY`). KEY=value lines. Made-up region facts stay in memory; the save is read only.
 *   test_p606 get | set:facts=save | set:on=CAR+QUICK,finished=CAR:1+DECK:2,chapters=N (made-up facts) | tap:<place id>
 *             (walks there at once) | home | view:SANCTUARY|GROUNDS|MEMORIAL
 *   Out: FACTS (save|test), OPEN, LOCKED, LOCKED_NAMED (must be 0), ROWS, AT, CARD, SAVE_ON, SAVE_FINISHED, SAVE_CHAPTERS,
 *        SANCT_LIVE, SANCT_VIEW, SANCT_ALL, SANCT_RES, MEMORIAL, TRIPS, SAVE_COMPANIONS, SAVE_TRIPS, SANCT_ERROR,
 *        GOLD, CLAIMED (the hero's numbers: viewing must never change them)
 */
object P606Hooks {
    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            val p = RegionsLive
            when {
                arg == "set:facts=save" -> p.testFacts = null
                arg.startsWith("set:") -> {
                    var f = p.testFacts ?: Regions.Facts(Moment.entries.toSet() - Moment.KOBO)
                    arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                        val (k, v) = kv.split('=', limit = 2)
                        when (k) {
                            "on" -> f = f.copy(on = v.split('+').mapNotNull { runCatching { Moment.valueOf(it) }.getOrNull() }.toSet())
                            "finished" -> f = f.copy(finished = v.split('+').mapNotNull { e ->
                                val (m, n) = e.split(':', limit = 2).let { it[0] to it.getOrNull(1) }
                                runCatching { Moment.valueOf(m) to (n?.toInt() ?: 1) }.getOrNull()
                            }.toMap())
                            "chapters" -> v.toIntOrNull()?.let { f = f.copy(chapters = it) } ?: line("ERR", "chapters must be a number")
                            else -> line("ERR", "unknown key $k")
                        }
                    }
                    p.testFacts = f
                }
                arg.startsWith("tap:") -> { p.card = null; p.tap(arg.removePrefix("tap:")); p.arrive() }
                arg == "home" -> p.home()
                arg.startsWith("view:") -> runCatching { SanctuaryScene.View.valueOf(arg.removePrefix("view:")) }.getOrNull()?.let { SanctuaryProof.open(it) } ?: line("ERR", "unknown view")
                arg == "get" -> Unit
                else -> line("ERR", "unknown command $arg")
            }
        }
        kotlinx.coroutines.delay(400)
        // The save, read only: what the screen should show when no made-up facts are set.
        val st = c.rpgStore.state.value
        val snap = c.repo.snapshotNow()
        val off = c.repo.prefs.get().ui.offMoments
        val saved = SanctuaryFromSave.snapshot(st, snap.items, snap.logs)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            val p = RegionsLive
            val v = p.views()
            line("FACTS", if (p.testFacts == null) "save" else "test")
            line("OPEN", v.filter { it.open }.joinToString("|") { it.id })
            line("LOCKED", v.count { !it.open })
            line("LOCKED_NAMED", v.count { !it.open && (it.name != null || it.blurb != null || it.npcs.isNotEmpty() || it.label != Regions.LOCKED_LABEL) })
            line("ROWS", v.size + 4) // the places + the live map's four shortcuts (Log, Library, Hero, Stats)
            line("AT", v.firstOrNull { Pair(it.x, it.y) == p.hero }?.id ?: "none")
            line("CARD", p.card ?: "")
            val sf = com.hobbies.tracker.ui.screens.WorldFacts.regions(snap.items, off, 0)
            line("SAVE_ON", sf.on.sortedBy { it.ordinal }.joinToString("+"))
            line("SAVE_FINISHED", sf.finished.values.sum())
            line("SAVE_MATCH", p.save?.on == sf.on && p.save?.finished == sf.finished)
            line("SAVE_CHAPTERS", p.save?.chapters ?: "none")
            val s = SanctuaryProof
            line("SANCT_LIVE", s.isLive)
            line("SANCT_VIEW", s.view)
            val now = s.snapshot()
            line("SANCT_ALL", now.all.size)
            line("SANCT_RES", now.residents.values.sumOf { it.size })
            line("MEMORIAL", now.memorial.size)
            line("TRIPS", now.trips.size)
            line("SANCT_ROWS", s.rows().size)
            line("SAVE_ROWS", s.rows(saved).size)
            line("SANCT_ERROR", s.lastError ?: "none")
            line("SAVE_COMPANIONS", saved.all.size)
            line("SAVE_TRIPS", saved.trips.size)
        }
        line("GOLD", st.gold)
        line("CLAIMED", st.claimed.size)
    }
}
