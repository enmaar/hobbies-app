package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * Phase 5 audit, closeout review (D319 R7; D586): the surprise twin of the milestone-card gap fixed in P5-15 F01.
 * [HeroBook.notePaid] records only payments, not a newer round that found a surprise already taken back. This drives the
 * two stale orders through the same pure code the phone runs ([RewardRound], [Surprises], [Ledger]) with the read order
 * kept by a real [HeroBook]:
 * - a round that read the history BEFORE an Undo saves AFTER the round that took the surprise back (no regrant: the log
 *   is already in its day's `seen` set, so it is never rolled again);
 * - the same round saves FIRST (it keeps the surprise; the round after the Undo takes it back once);
 * - a redo (which replays the undone log's frozen roll, the same surprise id) and a round that read before the redo
 *   saving after it (the redo's payment is shielded by [HeroBook.paidAfter]).
 * Result (D586): the R7 shape does not reproduce for log-based surprises; these tests guard it. First wins, combos and
 * expedition gifts are not driven here (DEFERRED).
 * Rule 5: whatever the order, a surprise is held at most once, the books balance, and once every round has read the
 * final history the hero is what it would be without the race.
 */
class SurpriseStaleRoundTest {
    private var oldZone: TimeZone? = null
    private lateinit var dir: File
    @Before fun setUp() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")); dir = kotlin.io.path.createTempDirectory("r7").toFile() }
    @After fun tearDown() { oldZone?.let { TimeZone.setDefault(it) }; dir.deleteRecursively() }

    private val min = 60_000L
    private val day = 24 * 60 * min
    /** Monday 2026-11-30 12:00 UTC. */
    private val t0 = 1_796_040_000_000L

    private fun manga() = Item(1, "Test Manga 1", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 0, totalChapters = 200, addedAt = t0 - 30 * day)
    private fun hero(seed: Long) = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = seed, gold = 2000)

    /** A phone in memory: every change goes through [Ledger.guard] like RpgStore.update (as in LedgerTest.Sim). */
    private inner class Phone(var st: RpgState, var now: Long = t0) {
        val items = mutableListOf(manga())
        val logs = mutableListOf<LogEntry>()
        var nextLog = 1L
        fun date(): LocalDate = java.time.Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        fun snap(): Snapshot = Snapshot(items.toList(), logs.toList(), true, 0, emptySet(), asOf = date()).let { it.copy(savedDays = Rpg.savedDays(it, st, true, now)) }

        fun process(history: Snapshot = snap(), protect: Set<String> = emptySet(), firstTime: Boolean = false): RewardRound.Payout? {
            var out: RewardRound.Payout? = null
            val b = st
            val (h, ev) = RewardRound.prepare(b, history, emptySet(), true, now, protect = protect)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) {
                val p = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }
                out = p
                s = p.state.copy(lastLevel = h.level)
            }
            st = Ledger.guard(b, s, now)
            return out
        }

        /** A +1 on the manga (log written, title moved); the round is run by the caller. */
        fun plus(): Pair<Item, Long> {
            val before = items[0]
            items[0] = before.copy(chapter = before.chapter + 1)
            val lid = nextLog++
            logs += LogEntry(lid, 1, Moment.QUICK, MediaType.MANGA, now, 6, 1.0, "PLUS")
            return before to lid
        }

        fun undo(before: Item, lid: Long) { items[0] = before; logs.removeAll { it.id == lid } }

        fun assertBooks(msg: String) {
            val a = Ledger.audit(st)
            assertTrue("$msg books balance: ${a.diff}", a.ok)
            assertTrue("$msg no reward paid twice: ${a.overPaid}", a.overPaid.isEmpty())
            assertTrue("$msg every paid reward is claimed: ${a.unclaimed}", a.unclaimed.isEmpty())
            assertEquals("$msg no drift", 0, st.ledger.entries.count { it.cls == Ledger.DRIFT })
            assertTrue("$msg every surprise held at most once: ${Ledger.net(st)}", Ledger.net(st).filterKeys { Surprises.isSurprise(it) }.values.all { it in 0..1 })
        }
    }

    /** A phone, past its set-up round, whose next +1 pays a surprise (seed searched, like LedgerTest.surpriseSim). */
    private fun phoneWithSurprise(): Phone {
        for (seed in 1L..400L) {
            val probe = Phone(hero(seed)).also { it.process(firstTime = true); it.now += 5 * min }
            val start = probe.st
            probe.plus(); probe.process()
            if (probe.st.claimed.any { Surprises.isSurprise(it) && Surprises.logIdOf(it) == 1L }) return Phone(start, t0 + 5 * min)
        }
        fail("no seed gave a surprise"); throw IllegalStateException()
    }

    private fun surpriseOf(p: Phone, lid: Long) = p.st.claimed.single { Surprises.isSurprise(it) && Surprises.logIdOf(it) == lid }

    @Test fun r7_aRoundThatReadBeforeAnUndoAndSavesAfterTheTakeBack_neverPaysTheUndoneSurpriseAgain() {
        val p = phoneWithSurprise()
        val book = HeroBook(dir, clock = { p.now })
        // Round P: the +1 and its surprise.
        val (before, lid) = p.plus()
        val tP = book.readTick()
        val paid = p.process()!!
        book.notePaid(paid.got.map { it.first.id }.filter { Surprises.isSurprise(it) }, tP)
        val sid = surpriseOf(p, lid)
        val goldPaid = p.st.gold
        // Round A starts reading the history (the log is there)...
        p.now += 1_000
        val tA = book.readTick()
        val historyA = p.snap()
        // ...the user taps Undo; round B reads after A (log gone) and takes the surprise back.
        p.undo(before, lid)
        p.now += 1_000
        val tB = book.readTick()
        p.process(protect = book.paidAfter(tB))
        assertFalse("B took the surprise back", sid in p.st.claimed)
        val afterB = p.st
        p.assertBooks("after the take-back")
        // ...then round A saves with its older copy (the log still live there), inside the Undo window.
        p.now += 1_000
        val a = p.process(history = historyA, protect = book.paidAfter(tA))
        a?.let { book.notePaid(it.got.map { g -> g.first.id }.filter { Surprises.isSurprise(it) }, tA) }
        val regranted = sid in p.st.claimed
        p.assertBooks("after the stale round")
        // Whatever A did, the next round that reads the real history (as the next +1, sync or start would) ends where B was:
        // no surprise for an undone log, the gold back where B left it.
        p.now += 1_000
        p.process(protect = book.paidAfter(book.readTick()))
        assertFalse("no surprise held for an undone log", sid in p.st.claimed)
        assertEquals("the gold is where the take-back left it", afterB.gold, p.st.gold)
        assertEquals("stickers as after the take-back", afterB.stickers, p.st.stickers)
        p.assertBooks("after the next round")
        // Record what the stale round itself did (the report quotes it): a stale regrant is visible here.
        println("R7 stale-after-undo: regranted=$regranted goldPaid=$goldPaid goldAfterB=${afterB.gold}")
        assertFalse("R7: a round that read before the Undo must not pay the undone surprise again", regranted)
    }

    @Test fun r7_aRoundThatReadBeforeAnUndoAndSavesFirst_leavesTheTakeBackToTheRoundAfterTheUndo() {
        val p = phoneWithSurprise()
        val book = HeroBook(dir, clock = { p.now })
        val (before, lid) = p.plus()
        val tP = book.readTick()
        book.notePaid(p.process()!!.got.map { it.first.id }.filter { Surprises.isSurprise(it) }, tP)
        val sid = surpriseOf(p, lid)
        p.now += 1_000
        val tA = book.readTick()
        val historyA = p.snap()
        p.undo(before, lid)
        p.now += 1_000
        val tB = book.readTick()
        // A saves first with the log still live: it keeps the surprise (nothing to take back in its history).
        p.process(history = historyA, protect = book.paidAfter(tA))
        assertTrue(sid in p.st.claimed)
        p.assertBooks("after the stale round")
        // B saves after: the take-back happens once.
        p.now += 1_000
        p.process(protect = book.paidAfter(tB))
        assertFalse(sid in p.st.claimed)
        assertEquals(1, p.st.ledger.entries.count { it.cls == Ledger.CORRECTION && it.link == sid })
        p.assertBooks("after the take-back")
    }

    @Test fun r7_aRedoReplaysTheSameSurpriseOnce_andARoundThatReadBeforeTheRedoNeverTakesItBack() {
        val p = phoneWithSurprise()
        val book = HeroBook(dir, clock = { p.now })
        val (before, lid) = p.plus()
        val tP = book.readTick()
        book.notePaid(p.process()!!.got.map { it.first.id }.filter { Surprises.isSurprise(it) }, tP)
        val sid = surpriseOf(p, lid)
        val gift = p.st.recentSurprises.getValue(sid)
        // The stale order of the first test: A read before the Undo, B took it back, A saved last.
        p.now += 1_000
        val tA = book.readTick()
        val historyA = p.snap()
        p.undo(before, lid)
        p.now += 1_000
        p.process(protect = book.paidAfter(book.readTick()))
        p.now += 1_000
        p.process(history = historyA, protect = book.paidAfter(tA))
        assertFalse(sid in p.st.claimed)
        // Round C starts reading (no log at all)...
        p.now += 1_000
        val tC = book.readTick()
        val historyC = p.snap()
        // ...the user adds the +1 again: the redo replays the undone log's frozen roll (StableRewards.replayOf), so it pays
        // the very same surprise id again (D140: a new payment of the same id), never a fresh roll.
        p.now += 1_000
        val (_, lid2) = p.plus()
        assertTrue(lid2 != lid)
        val tR = book.readTick()
        book.notePaid(p.process()!!.got.map { it.first.id }.filter { Surprises.isSurprise(it) }, tR)
        assertTrue("the redo pays the same surprise again", sid in p.st.claimed)
        assertEquals("the same frozen gift", gift.gold, p.st.recentSurprises.getValue(sid).gold)
        assertEquals("held exactly once", 1, Ledger.net(p.st)[sid])
        val afterRedo = p.st
        p.assertBooks("after the redo")
        // ...then C saves with its history from before the redo: B's payment is shielded (C read before it), nothing moves.
        p.now += 1_000
        p.process(history = historyC, protect = book.paidAfter(tC))
        assertTrue("a round that read before the redo never takes it back", sid in p.st.claimed)
        assertEquals(afterRedo.gold, p.st.gold)
        assertEquals(afterRedo.stickers, p.st.stickers)
        assertEquals("one take-back booked, from the real Undo", 1, p.st.ledger.entries.count { it.cls == Ledger.CORRECTION && it.link == sid })
        p.assertBooks("after the stale round")
        // And a round reading the real history afterwards leaves it as it is.
        p.now += 1_000
        p.process(protect = book.paidAfter(book.readTick()))
        assertEquals(1, Ledger.net(p.st)[sid])
        p.assertBooks("at the end")
    }
}
