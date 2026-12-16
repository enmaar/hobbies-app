package com.hobbies.tracker.backup

import com.hobbies.tracker.museum.HistoryIndex
import com.hobbies.tracker.museum.MuseumDemo
import com.hobbies.tracker.ui.screens.MuseumProof

/**
 * P6-08p museum proof, Hobbies Test only. KEY=value lines. Nothing is saved: the choices are the proof's in-memory state.
 *   test_p608p get                                   : ALLOWED, SHOWN, TAB, DEMO, DEMO_SHOWN, FRAMES, ROWS, LOADED, TROPHIES, CARDS, MONUMENTS,
 *                                                      NOT_RECORDED, REAL, RPG
 *   test_p608p set:tab=TROPHIES|JOURNAL|HALLS|COLLECTIONS,demo=1|0,rows=N,filter=all|real|rpg,top=1 (scroll to the hall),scroll=N (jump to list row N),force=1|0 (motion at night too, never over Off),still=1|0 (hold the hall still for screenshots),off=hall+baked+frame+aura+cover+plate+name+caption+live (leave parts out, emulator diagnosis)
 *   test_p608p page:N                                : keyset-pages an in-memory N-row demo history by 100 on the device:
 *                                                      PAGED_TOTAL, PAGED_UNIQUE, PAGED_IN_ORDER, PAGED_MS
 */
object P608pHooks {
    suspend fun step(arg: String, out: StringBuilder) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.startsWith("set:")) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    "tab" -> MuseumProof.tab = MuseumProof.Tab.valueOf(v)
                    "demo" -> MuseumProof.demo = v == "1"
                    "rows" -> MuseumProof.demoRows = v.toInt().coerceIn(0, 20_000)
                    "top" -> if (v == "1") MuseumProof.toTop++
                    "scroll" -> MuseumProof.scrollTo = v.toInt()
                    "force" -> MuseumProof.forceMotion = v == "1"
                    "still" -> MuseumProof.forceStill = v == "1"
                    "off" -> MuseumProof.off = v.split('+').filter { it.isNotBlank() }.toSet()
                    "filter" -> MuseumProof.journalFilter = when (v) { "real" -> true; "rpg" -> false; else -> null }
                }
            }
        }
        if (arg.startsWith("page:")) {
            val n = arg.removePrefix("page:").toIntOrNull()?.coerceIn(1, 20_000) ?: 5000
            val t0 = System.nanoTime()
            val w = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { MuseumDemo.world(n) }
            val all = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { HistoryIndex.build(w.items, w.logs, w.hero) }
            val seen = ArrayList<HistoryIndex.Row>(all.size)
            var page = HistoryIndex.page(all, null, 100)
            while (page.isNotEmpty()) { seen += page; page = HistoryIndex.page(all, HistoryIndex.keyOf(page.last()), 100) }
            line("PAGED_TOTAL", "${seen.size}/${all.size}")
            line("PAGED_UNIQUE", seen.map { it.sourceId }.toSet().size == seen.size)
            line("PAGED_IN_ORDER", seen == all)
            line("PAGED_MS", (System.nanoTime() - t0) / 1_000_000)
        }
        line("ALLOWED", MuseumProof.allowed)
        line("SHOWN", MuseumProof.shown)
        line("TAB", MuseumProof.tab)
        line("DEMO", MuseumProof.demo)
        line("DEMO_SHOWN", MuseumProof.demoShown)
        line("FRAMES", MuseumProof.frames)
        line("ROWS", MuseumProof.rows)
        line("LOADED", MuseumProof.loadedRows)
        line("TROPHIES", MuseumProof.trophies)
        line("CARDS", MuseumProof.cardsShown)
        line("MONUMENTS", MuseumProof.monuments)
        line("NOT_RECORDED", MuseumProof.notRecorded)
        line("REAL", MuseumProof.realRows)
        line("RPG", MuseumProof.rpgRows)
    }
}
