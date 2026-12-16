package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.CardBook
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * P5-11 (D225–D228, D335, D336), Hobbies Test only: the card migration on the real hero, store and backup. KEY=value lines;
 * never prints titles or card names. Commands, comma-separated, in order:
 *   reset     clears the card book (TEST ONLY: the rollout runs again) and remembers the sticker counts
 *   failcopy  the next card safety copy fails (fail closed: no rollout)
 *   round     one reward round
 *   again     two more rounds; SAME = the card book and counts didn't change (idempotent)
 *   pack      gives 120 gold (a booked test change) and buys one sticker pack through the store (the Shop button's path)
 *   backup    a real backup now: FILE_VERSION, FILE_SAME (cards + counts), OLDER_APP_REFUSES (format 23)
 *   touch     clears the card book locally (the restore must bring it back)
 *   restore   restores the newest backup through the real restore engine: RESTORE, RESTORED_SAME
 *   oldrestore  the newest backup as a format-23 save from before the rollout (no cards), restored: OLD_RESTORE
 * Always printed last: ON, COPY_TAG_FILES (safety copies with the p511 tag), COUNTS_SAME (sticker counts equal the ones at
 * reset), INV (legacy + records - used = counts), LEGACY (copies), ACQ (records), USED, MS_OFF (milestones off, no
 * entitlement), PROBLEM, CLAIMS, GOLD, AUDIT (ledger clean).
 */
object P511Hooks {
    private var counts: Map<String, Int>? = null
    private var mark: Pair<CardBook, Map<String, Int>>? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        fun fp(st: com.hobbies.tracker.rpg.RpgState) = st.cards to st.stickers
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "reset" -> {
                store.updateForTest { st -> st.copy(cards = CardBook()) }
                store.cardsCopyFor = null
                counts = store.state.value.stickers
            }
            "failcopy" -> { store.cardsCopyFor = null; store.failNextCardsCopyForTest = true }
            "round" -> line("ROUND", store.process())
            "again" -> {
                val before = fp(store.state.value)
                store.process(); store.process()
                line("SAME", fp(store.state.value) == before)
            }
            "pack" -> {
                store.updateForTest { st -> st.copy(gold = st.gold + 120) }
                line("PACK", store.buyPack().javaClass.simpleName)
                counts = store.state.value.stickers
            }
            "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val f = newest()
                val i = f?.let { Backups.inspectFile(it) } as? Inspection.Ok
                line("FILE_VERSION", i?.data?.version)
                val h = i?.data?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
                mark = h?.let { fp(it) }
                line("FILE_SAME", h != null && mark == fp(store.state.value))
                line("OLDER_APP_REFUSES", f != null && runCatching { BackupCheck.inspect(f.readText(), true, current = 23) !is Inspection.Ok }.getOrDefault(false))
            }
            "touch" -> store.updateForTest { st -> st.copy(cards = CardBook()) }
            "oldrestore" -> {
                val i = newest()?.let { Backups.inspectFile(it) } as? Inspection.Ok
                val data = i?.data
                val hero = data?.rpg?.let { BackupFormat.decodeHero(it) }
                if (data == null || hero == null) line("OLD_RESTORE", "no-file") else {
                    val canon = kotlinx.serialization.json.Json { encodeDefaults = true; explicitNulls = true }
                    val old = BackupFormat.seal(data.copy(version = 23, rpg = canon.encodeToJsonElement(com.hobbies.tracker.rpg.RpgState.serializer(), hero.copy(cards = CardBook())), checksum = null))
                    val ok = BackupCheck.inspect(BackupFormat.encode(old), true) as? Inspection.Ok
                    line("OLD_RESTORE", if (ok != null) P402Hooks.restoreExact(app, ok.data, StringBuilder()).javaClass.simpleName else "refused")
                }
            }
            "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_SAME", mark != null && fp(store.state.value) == mark)
            }
            "get" -> Unit
        }
        val st = store.state.value
        val cb = st.cards
        line("ON", Cards.active(cb))
        line("COPY_TAG_FILES", File(app.filesDir, "backups").listFiles()?.count { it.name.contains(com.hobbies.tracker.rpg.RpgStore.CARDS_TAG) } ?: 0)
        line("COUNTS_SAME", counts?.let { it.filterValues { n -> n != 0 } == st.stickers.filterValues { n -> n != 0 } })
        line("INV", Cards.invariant(st))
        line("LEGACY", cb.legacy.values.sum())
        line("ACQ", cb.acq.size)
        line("USED", cb.used.size)
        line("MS_OFF", cb.msFrom == 0L && cb.ents.isEmpty())
        line("PROBLEM", Cards.problem(st) ?: "none")
        line("CLAIMS", st.claimed.size)
        line("GOLD", st.gold)
        line("AUDIT", Ledger.audit(st).let { it.ok && it.overPaid.isEmpty() })
    }
}
