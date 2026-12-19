package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.OldFileFixture
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6 end full run (2026-12-18): since media cards C2 the Hobbies Test hero earns media cards on ordinary titles, and
 * the made-up "older format" files of the restore checks (P4-12 format 13, P5-08a format 22, P5-11 format 23) kept the
 * media card claims while dropping the card book, a file no older Hobbies ever wrote, so the restore check rightly refused
 * it ("a media card claim without its card"). An older-format fixture must carry no media card at all (format 30+ only).
 * Made-up titles and cards only ("Mof ...").
 */
class OldFileFixtureMediaTest {
    private val t0 = 1_797_480_000_000L
    private val min = 60_000L

    private fun item(id: Long, ch: Int) = Item(id = id, title = "Mof $id", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE,
        chapter = ch, totalChapters = 100, startedAt = t0 - 10 * min)

    private fun list(): List<MediaCard> = MediaCards.STEPS.flatMapIndexed { si, step ->
        (0 until 5).map { k -> MediaCard(si * 5 + k + 1, "Mof card ${si * 5 + k + 1}", if (k == 4 && step == 100) "DEITY" else "COMMON", step, "EARNED") }
    }

    /** A hero with a card book and earned media cards (what an earlier smoke section leaves since C2). */
    private fun heroWithMediaCards(): RpgState {
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000 * min, seed = 4242L, gold = 10_000)
        st = Ledger.ensure(st, t0 - 100 * min, "update")
        st = Cards.activate(st, t0 - 50 * min)
        st = MediaCards.install(st, 1, list(), t0)!!
        st = MediaCards.round(st, listOf(item(1, 30)), t0 + min, null, false)
        st = Cards.note(st, t0 + min)
        assertTrue("the hero has media card claims", st.claimed.any { MediaCards.isAnyRef(it) })
        return st
    }

    private fun data(st: RpgState) = BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0)

    @Test fun olderFormatFixtures_carryNoMediaCards_andAreAccepted() {
        val st = heroWithMediaCards()
        for (v in listOf(13, 22, 23, 24, 29)) {
            val old = OldFileFixture.asFormat(data(st), v)
            val ok = BackupCheck.inspect(BackupFormat.encode(old), true)
            assertTrue("format $v fixture accepted: $ok", ok is Inspection.Ok)
            val h = BackupFormat.decodeHero((ok as Inspection.Ok).data.rpg!!)
            assertTrue("format $v: no media book", h.cards.media.empty)
            assertTrue("format $v: no media card claim", h.claimed.none { MediaCards.isAnyRef(it) })
            val a = Ledger.audit(h)
            assertTrue("format $v: books balance, nothing left unclaimed (${a.diff} ${a.unclaimed})", a.ok && a.unclaimed.isEmpty() && a.overPaid.isEmpty())
        }
    }

    @Test fun formatThirtyAndNewerFixtures_keepTheMediaCards() {
        val st = heroWithMediaCards()
        val old = OldFileFixture.asFormat(data(st), 31)
        val ok = BackupCheck.inspect(BackupFormat.encode(old), true)
        assertTrue("format 31 fixture accepted: $ok", ok is Inspection.Ok)
        assertEquals(st, BackupFormat.decodeHero((ok as Inspection.Ok).data.rpg!!))
    }

    /** Collection marks (format 29, switched on by itself) in a format-22/23 fixture were refused the same way. */
    @Test fun olderFormatFixtures_carryNoCollectionMarks() {
        val st0 = heroWithMediaCards()
        val st = st0.copy(stable = st0.stable.copy(collectionsFrom = t0 + 2 * min))
        assertTrue(com.hobbies.tracker.rpg.CollectionBook.present(st.stable))
        assertTrue("a format-22 file with collection marks is refused", BackupCheck.inspect(BackupFormat.encode(BackupFormat.seal(data(st).copy(version = 22, checksum = null))), true) is Inspection.Problem)
        for (v in listOf(13, 22, 23, 28)) {
            val ok = BackupCheck.inspect(BackupFormat.encode(OldFileFixture.asFormat(data(st), v)), true)
            assertTrue("format $v fixture accepted: $ok", ok is Inspection.Ok)
            assertTrue(!com.hobbies.tracker.rpg.CollectionBook.present(BackupFormat.decodeHero((ok as Inspection.Ok).data.rpg!!).stable))
        }
        val keep = BackupCheck.inspect(BackupFormat.encode(OldFileFixture.asFormat(data(st), 29)), true)
        assertTrue("format 29 keeps the marks: $keep", keep is Inspection.Ok && BackupFormat.decodeHero(keep.data.rpg!!).stable.collectionsFrom == t0 + 2 * min)
    }
}
