package com.hobbies.tracker.backup

import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.rpg.Ascension
import com.hobbies.tracker.rpg.CardBook
import com.hobbies.tracker.rpg.CollectionBook
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.MediaCards
import com.hobbies.tracker.rpg.RpgState
import kotlinx.serialization.json.Json

/**
 * D437 (P5-15 full run): made-up "older format" files for the restore checks must look like files an older Hobbies really
 * wrote. A real format-N file never holds a section that only format N+1 or later can carry, and the app rightly refuses
 * such a file (fail closed). In a sharded full run earlier sections leave newer data on the test hero (a wardrobe look
 * key, a card book, installed card packs), so every fixture strips what is newer than its target format here:
 * cards and their milestone vault moments (since 24), the wardrobe look key (since 25), card packs (since 26), the pictures list (since 14),
 * collection marks (since 29), ascension marks (since 32),
 * media cards with their claims, copies and vault lines (since 30; Phase 6 end full run 2026-12-18: the Hobbies Test hero earns
 * media cards on ordinary titles since C2, and a fixture that kept their claims without the media book was rightly refused).
 * [heroEdit] applies the fixture's own changes (e.g. no companions for a format-22 file). Hobbies Test only.
 */
object OldFileFixture {
    private val canon = Json { encodeDefaults = true; explicitNulls = true }

    fun strippedHero(h: RpgState, version: Int): RpgState {
        var out = h
        // Media cards exist only from format 30: taken back the app's own way (claims, copies, vault lines, ledger corrections),
        // so the older file has no media claim, no orphan copy and balanced books. Before the card book goes (format < 24).
        // Cards.note writes the card records for the copies taken back (as every app write does), so the counts match.
        if (version < 30) System.currentTimeMillis().let { now -> out = MediaCards.wipe(out, now).let { if (it == out) it else Cards.note(it, now) } }
        // Milestone card moments (vault class "card") exist only with a card book (format 24+); they go with it.
        if (version < 24) out = out.copy(cards = CardBook(), vault = out.vault.copy(entries = out.vault.entries.filter { it.cls != Cards.CARD_MOMENT }))
        if (version < 25 && out.wardrobe.key.isNotEmpty()) out = out.copy(wardrobe = out.wardrobe.copy(key = ""))
        // Collection marks exist only from format 29 (P6-08+09, switched on by itself on every hero with a class) and ascension
        // marks (looks only) from format 32; the reward claims of completed sets may stay (a claim without its mark is valid).
        if (version < 29 && CollectionBook.present(out.stable))
            out = out.copy(stable = out.stable.copy(collectionsFrom = 0, colDone = emptyList(), collectionsOff = false))
        if (version < 32 && Ascension.present(out.stable)) out = out.copy(stable = out.stable.copy(ascend = emptyList()))
        return out
    }

    /** [d] as a sealed format-[version] file. The hero JSON is re-encoded only when something in it changed. */
    fun asFormat(d: BackupData, version: Int, heroEdit: (RpgState) -> RpgState = { it }): BackupData {
        var extras = d.extras
        if (version < BackupFormat.PACKS_SINCE) extras = extras - BackupFormat.EXTRA_PACKS
        if (version < BackupFormat.LIBRARY_SINCE) extras = extras - BackupFormat.EXTRA_LIBRARY
        val rpg = d.rpg?.let { e ->
            val h = BackupFormat.decodeHero(e)
            val old = strippedHero(heroEdit(h), version)
            if (old == h) e else canon.encodeToJsonElement(RpgState.serializer(), old)
        }
        return BackupFormat.seal(d.copy(version = version, rpg = rpg, extras = extras, checksum = null))
    }
}
