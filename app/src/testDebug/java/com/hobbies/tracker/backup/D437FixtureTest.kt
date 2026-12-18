package com.hobbies.tracker.backup

import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RpgState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** D437 (P5-15 full run): older-format fixtures model real older files; the leak check matches whole phrases only. */
class D437FixtureTest {
    private val t0 = 1_796_040_000_000L

    private fun newerHero(): RpgState {
        val st = Ledger.ensure(RpgState(heroClass = "MONK", name = "Test", gold = 10, stickers = mapOf("FF9:alpha" to 1)), t0 - 60_000, "update")
        val rolled = Cards.activate(st, t0)
        return rolled.copy(wardrobe = rolled.wardrobe.copy(key = "a".repeat(64)))
    }

    private fun inspect(d: com.hobbies.tracker.data.BackupData) = BackupCheck.inspect(BackupFormat.encode(d), true)

    @Test fun a_downgraded_file_holds_nothing_newer_than_its_format_and_is_accepted() {
        val h = newerHero()
        assertFalse("precondition: the hero has a card book", h.cards.empty)
        val now = BackupFormat.make(emptyList(), emptyList(), h, PortableSettings(), true, "test", t0)
        assertTrue("the current file is fine", inspect(now) is Inspection.Ok)
        // The old way (version number only) is refused, as a real app must refuse such a file.
        assertTrue(inspect(BackupFormat.seal(now.copy(version = 23, checksum = null))) is Inspection.Problem)
        for (v in listOf(13, 22, 23, 24)) {
            val old = OldFileFixture.asFormat(now, v)
            assertEquals(v, old.version)
            val ok = inspect(old)
            assertTrue("format $v: $ok", ok is Inspection.Ok)
            val back = BackupFormat.decodeHero(old.rpg!!)
            assertEquals(v >= 24, !back.cards.empty)
            assertEquals("", back.wardrobe.key)
            assertFalse(BackupFormat.EXTRA_PACKS in old.extras)
            if (v < BackupFormat.LIBRARY_SINCE) assertFalse(BackupFormat.EXTRA_LIBRARY in old.extras)
        }
        // Nothing to strip: the hero JSON is kept as it was.
        val plain = BackupFormat.make(emptyList(), emptyList(), RpgState(heroClass = "MONK"), PortableSettings(), true, "test", t0)
        assertEquals(plain.rpg, OldFileFixture.asFormat(plain, 20).rpg)
    }

    @Test fun the_leak_check_matches_whole_phrases_only() {
        assertFalse(P601aHooks.wholePhrase("Side tale 12: someone the hero meets there", "Side tale 1"))
        assertTrue(P601aHooks.wholePhrase("Side tale 1: someone the hero meets there", "Side tale 1"))
        assertTrue(P601aHooks.wholePhrase("Far ahead waited Side tale 1.", "Side tale 1"))
        assertFalse(P601aHooks.wholePhrase("Ilsebeth", "Ilse"))
        assertFalse(P601aHooks.wholePhrase("anything", ""))
    }
}
