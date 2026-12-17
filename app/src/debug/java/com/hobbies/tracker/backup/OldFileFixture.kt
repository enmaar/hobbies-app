package com.hobbies.tracker.backup

import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.rpg.CardBook
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.RpgState
import kotlinx.serialization.json.Json

/**
 * D437 (P5-15 full run): made-up "older format" files for the restore checks must look like files an older Hobbies really
 * wrote. A real format-N file never holds a section that only format N+1 or later can carry, and the app rightly refuses
 * such a file (fail closed). In a sharded full run earlier sections leave newer data on the test hero (a wardrobe look
 * key, a card book, installed card packs), so every fixture strips what is newer than its target format here:
 * cards and their milestone vault moments (since 24), the wardrobe look key (since 25), card packs (since 26), the pictures list (since 14).
 * [heroEdit] applies the fixture's own changes (e.g. no companions for a format-22 file). Hobbies Test only.
 */
object OldFileFixture {
    private val canon = Json { encodeDefaults = true; explicitNulls = true }

    fun strippedHero(h: RpgState, version: Int): RpgState {
        var out = h
        // Milestone card moments (vault class "card") exist only with a card book (format 24+); they go with it.
        if (version < 24) out = out.copy(cards = CardBook(), vault = out.vault.copy(entries = out.vault.entries.filter { it.cls != Cards.CARD_MOMENT }))
        if (version < 25 && out.wardrobe.key.isNotEmpty()) out = out.copy(wardrobe = out.wardrobe.copy(key = ""))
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
