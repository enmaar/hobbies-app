package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.museum.Collections
import com.hobbies.tracker.museum.HistoryIndex
import com.hobbies.tracker.museum.Museum
import com.hobbies.tracker.ui.screens.MuseumUi
import java.io.File
import java.security.MessageDigest

/**
 * P6-08 museum (save-free part of P6-08+09), Hobbies Test only. KEY=value lines. The settings are the screen's in-memory
 * state; nothing is saved.
 *   test_p608 get : ENABLED, SHOWN, TAB, TAB_SHOWN (the tab the screen last composed), ROOM, ROOM_SHOWN, ROWS, LOADED, REAL, GAME, NOT_RECORDED, TROPHIES, FAVOURITES,
 *                   SETS, COMPLETE, MONUMENTS, CODEX, GALLERY, ART_PENDING, GOLD, BALANCED, CATALOG, CATALOG_PROBLEMS,
 *                   EXPORT_LEN, EXPORT_IDS (source ids found in the last export preview: must be 0), SAVE_SHA
 *   test_p608 set:reset=1,tab=TROPHIES|JOURNAL|GALLERIES|CODEX|COLLECTIONS,kinds=ALL|FINISHES|ACTIVITY|BOSSES|REWARDS,period=ALL|MONTH|QUARTER|YEAR,room=1|0,real=all|real|game,sort=NEWEST|OLDEST|RATING|TITLE,
 *                 family=all|MANGA|…,stars=0..5,spoiler=1|0,query=<text, _ = space>,export=1|0,scroll=N,still=1|0
 * SAVE_SHA = SHA-256 of the hero file (`rpg_state.json`) or "absent": the smoke run compares it before and after
 * browsing every tab, so looking provably changes nothing that is saved.
 */
object P608Hooks {
    suspend fun step(ctx: Context, arg: String, out: StringBuilder) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.startsWith("set:")) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    // Forget what an earlier visit showed, so the next answers prove a fresh build on screen.
                    "reset" -> if (v == "1") { MuseumUi.shown = false; MuseumUi.tabShown = ""; MuseumUi.roomShown = false; MuseumUi.exportText = "" }
                    "tab" -> MuseumUi.tab = MuseumUi.Tab.valueOf(v)
                    "kinds" -> MuseumUi.kinds = MuseumUi.Kinds.valueOf(v)
                    "period" -> MuseumUi.period = MuseumUi.Period.valueOf(v)
                    "room" -> MuseumUi.room = v == "1"
                    "real" -> MuseumUi.real = when (v) { "real" -> true; "game" -> false; else -> null }
                    "sort" -> MuseumUi.sort = Museum.Sort.valueOf(v)
                    "family" -> MuseumUi.family = MediaType.entries.firstOrNull { it.name == v }
                    "stars" -> MuseumUi.minRating = v.toInt().takeIf { it in 1..5 }
                    "spoiler" -> MuseumUi.spoilerMode = v == "1"
                    "query" -> MuseumUi.codexQuery = v.replace('_', ' ')
                    "export" -> MuseumUi.exporting = v == "1"
                    "scroll" -> MuseumUi.scrollTo = v.toInt()
                    // The walk-in room draws the P6-08p hall: hold it still for the emulator's software GPU.
                    "still" -> com.hobbies.tracker.ui.screens.MuseumProof.forceStill = v == "1"
                }
            }
        }
        val catalog = runCatching { Collections.parse(ctx.assets.open(Collections.ASSET).bufferedReader().use { it.readText() }) }.getOrNull()
        line("ENABLED", Museum.enabled)
        line("SHOWN", MuseumUi.shown)
        line("TAB", MuseumUi.tab)
        line("TAB_SHOWN", MuseumUi.tabShown)
        line("ROOM", MuseumUi.room)
        line("ROOM_SHOWN", MuseumUi.roomShown)
        line("ROWS", MuseumUi.rows)
        line("LOADED", MuseumUi.loaded)
        line("REAL", MuseumUi.realRows)
        line("GAME", MuseumUi.gameRows)
        line("NOT_RECORDED", MuseumUi.notRecorded)
        line("TROPHIES", MuseumUi.trophies)
        line("FAVOURITES", MuseumUi.favourites)
        line("SETS", MuseumUi.sets)
        line("COMPLETE", MuseumUi.complete)
        line("MONUMENTS", MuseumUi.monuments)
        line("CODEX", MuseumUi.codexFacts)
        line("GALLERY", MuseumUi.galleryTiles)
        line("ART_PENDING", MuseumUi.artPending)
        line("GOLD", MuseumUi.goldEarned)
        line("BALANCED", MuseumUi.balanced)
        line("CATALOG", catalog?.sets?.size ?: -1)
        line("CATALOG_PROBLEMS", catalog?.let { Collections.problems(it).size } ?: -1)
        val ex = MuseumUi.exportText
        line("EXPORT_LEN", ex.length)
        line("EXPORT_IDS", Regex("\\b(item|log|run|enc|ledger):[0-9A-Za-z_-]+").findAll(ex).count())
        line("SAVE_SHA", sha(File(ctx.filesDir, "rpg_state.json")))
    }

    private fun sha(f: File): String = if (!f.exists()) "absent" else
        MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }.take(16)
}
