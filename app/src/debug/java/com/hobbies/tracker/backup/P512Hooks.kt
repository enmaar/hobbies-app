package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.rpg.CardShelf
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * P5-12 + P5-13 (D346), Hobbies Test only: the card book's display writes on the real hero, store and backup, through the
 * same store call the screen uses. KEY=value lines; never prints card names. Commands, comma-separated, in order:
 *   round     one reward round (rolls the card book out if needed)
 *   fill      adds owned cards to the cabinet one by one until the store refuses (FAV_ADDED, FAV_REFUSED_AT_MAX)
 *   move      moves the last cabinet card to the front (MOVED = the order changed exactly so)
 *   missing   tries to add a card the hero doesn't own (MISSING_REFUSED)
 *   sticker   tries to "reveal" a sticker card (it has no spoiler; REVEAL_STICKER_REFUSED)
 *   spoil     milestone spoilers shown, then hidden again (SPOIL = the final mode)
 *   backup    a real backup now: FILE_FAV_SAME (cabinet, revealed and spoiler mode in the file equal the hero's)
 *   touch     clears the cabinet locally (the restore must bring it back)
 *   restore   restores the newest backup: RESTORE, FAV_BACK
 * Always printed last: FAV (cabinet size), SPOIL_MS, INV, PROBLEM, GOLD, CLAIMS, COUNTS (sum of copies), AUDIT.
 */
object P512Hooks {
    private var favAtBackup: List<String>? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        suspend fun change(f: (com.hobbies.tracker.rpg.RpgState) -> com.hobbies.tracker.rpg.CardBook?) = store.changeCards(store.identityToken(), f)
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "round" -> line("ROUND", store.process())
            "fill" -> {
                var added = 0
                var refusedAtMax = false
                val owned = store.state.value.stickers.filterValues { it > 0 }.keys.sorted()
                for (id in owned) {
                    if (id in store.state.value.cards.fav) continue
                    val r = change { CardShelf.toggleFav(it, id) }
                    if (r.name == "SAVED") added++ else { refusedAtMax = store.state.value.cards.fav.size == Cards.FAV_MAX && r.name == "REFUSED"; break }
                }
                line("FAV_ADDED", added)
                line("FAV_REFUSED_AT_MAX", refusedAtMax)
            }
            "move" -> {
                val before = store.state.value.cards.fav
                val last = before.lastOrNull()
                if (last == null) line("MOVED", "empty") else {
                    change { CardShelf.moveFav(it.cards, last, -before.size) }
                    line("MOVED", store.state.value.cards.fav == listOf(last) + before.dropLast(1))
                }
            }
            "missing" -> {
                val id = com.hobbies.tracker.rpg.Stickers.all.map { it.id }.firstOrNull { (store.state.value.stickers[it] ?: 0) <= 0 }
                line("MISSING_REFUSED", id == null || change { CardShelf.toggleFav(it, id) }.name == "REFUSED")
            }
            "sticker" -> {
                val id = store.state.value.stickers.keys.firstOrNull()
                line("REVEAL_STICKER_REFUSED", id == null || change { CardShelf.reveal(it.cards, id) }.name == "REFUSED")
            }
            "spoil" -> {
                change { CardShelf.setMode(it.cards, CardShelf.MS, CardShelf.SHOW) }
                val shown = CardShelf.spoilMode(store.state.value.cards, CardShelf.MS)
                change { CardShelf.setMode(it.cards, CardShelf.MS, CardShelf.HIDE) }
                line("SPOIL", "$shown>${CardShelf.spoilMode(store.state.value.cards, CardShelf.MS)}")
            }
            "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val i = newest()?.let { Backups.inspectFile(it) } as? Inspection.Ok
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                val now = store.state.value.cards
                favAtBackup = now.fav
                line("FILE_FAV_SAME", h != null && h.cards.fav == now.fav && h.cards.seen == now.seen && h.cards.spoil == now.spoil)
            }
            "touch" -> change { it.cards.copy(fav = emptyList()) }
            "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("FAV_BACK", store.state.value.cards.fav == favAtBackup)
            }
        }
        val st = store.state.value
        line("FAV", st.cards.fav.size)
        line("SPOIL_MS", CardShelf.spoilMode(st.cards, CardShelf.MS))
        line("INV", Cards.invariant(st))
        line("PROBLEM", Cards.problem(st) ?: "none")
        line("GOLD", st.gold)
        line("CLAIMS", st.claimed.size)
        line("COUNTS", st.stickers.values.sum())
        line("AUDIT", Ledger.audit(st).ok)
    }
}
