package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.Crafting
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * P5-14 (D229/D230), Hobbies Test only: crafting on the real hero, store and backup, through the same store calls the
 * card book uses. KEY=value lines; never prints card names. Commands, comma-separated, in order:
 *   round    one reward round (rolls the card book out if needed)
 *   gold     test gold (+5000, booked as a visible fix entry like other test gold)
 *   find     the first missing card that can be crafted now (FOUND=yes|no, Q_GOLD, Q_NEED)
 *   craft    crafts it with the shown quote (CRAFT=ok|why; CRAFT_GOLD = gold spent, CRAFT_OWNED, LAST_KEPT, CRAFT_REF)
 *   again    the same quote a second time (double tap): AGAIN_REFUSED, nothing written (AGAIN_SAME)
 *   undo     undoes it (UNDO=ok; UNDO_BACK = gold and counts exactly as before the craft)
 *   undo2    a second Undo (UNDO2_REFUSED)
 *   undostale an Undo for a craft that isn't the last one (ChatGPT F02): UNDOSTALE_REFUSED, nothing written (UNDOSTALE_SAME)
 *   poor     with 0 gold the craft is refused and nothing is written (POOR_REFUSED, POOR_SAME)
 *   pityseed sets one pity counter (EPIC = 2) so the backup carries one
 *   pityclear removes that counter again (after the backup, so the restore must bring it back)
 *   backup   a real backup now: FILE_CRAFTS (the file's craft counter equals the hero's)
 *   restore  restores the newest backup: RESTORE, CRAFTS_BACK (the craft refs before it are remembered: a craft after it
 *            prints CRAFT_NEW_REF = its ref was never used before, ChatGPT F01)
 * Always printed last: CRAFTS, INV, PROBLEM, AUDIT, GOLD, COUNTS.
 */
object P514Hooks {
    private var target: String? = null
    private var shown: Crafting.Quote? = null
    private var before: Pair<Int, Map<String, Int>>? = null
    private var craftsAtBackup: Int? = null
    private val seenRefs = HashSet<String>()

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        fun st() = store.state.value
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        fun word(r: RpgStore.Buy) = if (r is RpgStore.Buy.Ok) "ok" else (r as RpgStore.Buy.No).why
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "round" -> line("ROUND", store.process())
            "gold" -> {
                val now = System.currentTimeMillis()
                store.updateForTest { s -> Ledger.record(s, s.copy(gold = s.gold + 5000), "fix:test-gold:$now", Ledger.COMP, now, note = "Hobbies Test gold") }
                line("GOLD_ADDED", 5000)
            }
            "find" -> {
                val q = Stickers.all.asSequence().filter { (st().stickers[it.id] ?: 0) <= 0 }
                    .mapNotNull { Crafting.quote(st(), it.id, System.currentTimeMillis()) }.firstOrNull { it.why == null }
                target = q?.card; shown = q
                line("FOUND", if (q == null) "no" else "yes")
                line("Q_GOLD", q?.gold); line("Q_NEED", q?.need)
            }
            "craft" -> {
                val q = shown
                if (q == null) line("CRAFT", "no-quote") else {
                    val s0 = st()
                    before = s0.gold to s0.stickers
                    line("CRAFT", word(store.craftCard(store.identityToken(), q)))
                    val s1 = st()
                    line("CRAFT_GOLD", s0.gold - s1.gold)
                    line("CRAFT_OWNED", (s1.stickers[q.card] ?: 0) == 1)
                    line("LAST_KEPT", s0.stickers.filterValues { it > 0 }.keys.all { (s1.stickers[it] ?: 0) >= 1 })
                    val last = s1.ledger.entries.lastOrNull()
                    line("CRAFT_REF", last?.let { "${it.ref}/${it.cls}" })
                    line("CRAFT_NEW_REF", last != null && last.cls == Ledger.CRAFT && last.ref !in seenRefs)
                    s0.ledger.entries.filter { it.cls == Ledger.CRAFT }.forEach { seenRefs += it.ref }
                    last?.let { seenRefs += it.ref }
                }
            }
            "again" -> {
                val q = shown
                val s0 = st()
                val r = if (q == null) RpgStore.Buy.No("no-quote") else store.craftCard(store.identityToken(), q)
                line("AGAIN_REFUSED", r is RpgStore.Buy.No)
                line("AGAIN_SAME", st().ledger.seq == s0.ledger.seq && st().gold == s0.gold)
            }
            "undo" -> {
                val ref = st().ledger.entries.lastOrNull { it.cls == Ledger.CRAFT }?.ref ?: "none"
                line("UNDO", word(store.undoCraft(store.identityToken(), ref)))
                line("UNDO_BACK", before?.let { (g, m) -> st().gold == g && st().stickers.filterValues { it != 0 } == m.filterValues { it != 0 } })
            }
            "undo2" -> line("UNDO2_REFUSED", store.undoCraft(store.identityToken(), st().ledger.entries.lastOrNull { it.cls == Ledger.CRAFT }?.ref ?: "none") is RpgStore.Buy.No)
            "undostale" -> {
                val s0 = st()
                val r = store.undoCraft(store.identityToken(), Crafting.ref(1, "0000000000000000"))
                line("UNDOSTALE_REFUSED", r is RpgStore.Buy.No)
                line("UNDOSTALE_SAME", st().ledger.seq == s0.ledger.seq && st().stickers == s0.stickers && st().gold == s0.gold)
            }
            "poor" -> {
                val now = System.currentTimeMillis()
                val keep = st().gold
                store.updateForTest { s -> Ledger.record(s, s.copy(gold = 0), "fix:test-gold:$now", Ledger.COMP, now, note = "Hobbies Test gold") }
                val id = target
                val q = id?.let { Crafting.quote(st(), it, System.currentTimeMillis()) }
                val s0 = st()
                val r = if (q == null) RpgStore.Buy.No("none") else store.craftCard(store.identityToken(), q.copy(why = null))
                line("POOR_REFUSED", r is RpgStore.Buy.No)
                line("POOR_SAME", st().ledger.seq == s0.ledger.seq && st().stickers == s0.stickers)
                val later = System.currentTimeMillis() + 1
                store.updateForTest { s -> Ledger.record(s, s.copy(gold = keep), "fix:test-gold:$later", Ledger.COMP, later, note = "Hobbies Test gold") }
            }
            "pityseed" -> {
                // A pity counter to carry through the backup (test only; a valid value the app could have written).
                store.updateForTest { s -> s.copy(cards = s.cards.copy(pity = s.cards.pity + ("EPIC" to 2))) }
                line("PITY_SEEDED", st().cards.pity["EPIC"] == 2)
            }
            "pityclear" -> {
                store.updateForTest { s -> s.copy(cards = s.cards.copy(pity = s.cards.pity - "EPIC")) }
                line("PITY_CLEARED", st().cards.pity["EPIC"] == null)
            }
            "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val i = newest()?.let { Backups.inspectFile(it) } as? Inspection.Ok
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                craftsAtBackup = st().cards.crafts
                line("FILE_CRAFTS", h != null && h.cards.crafts == st().cards.crafts && h.cards.pity == st().cards.pity)
            }
            "restore" -> {
                st().ledger.entries.filter { it.cls == Ledger.CRAFT }.forEach { seenRefs += it.ref }
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("CRAFTS_BACK", st().cards.crafts == craftsAtBackup && st().cards.pity["EPIC"] == 2)
            }
        }
        val s = st()
        line("CRAFTS", s.cards.crafts)
        line("INV", Cards.invariant(s))
        line("PROBLEM", Cards.problem(s) ?: "none")
        line("AUDIT", Ledger.audit(s).ok)
        line("GOLD", s.gold)
        line("COUNTS", s.stickers.values.sum())
    }
}
