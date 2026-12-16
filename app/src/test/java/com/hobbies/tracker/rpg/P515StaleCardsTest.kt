package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * P5-15 ChatGPT phase audit F01 (D319 R7, stale calculations and concurrent actions): two reward rounds that read the
 * history at different times and save one after the other through the real [HeroBook] (its lock, its [HeroBook.readTick]
 * order and [HeroBook.cardRound], the code [RpgStore.process] runs), with [Cards.round] on a synthetic hero. A round that
 * read before another round's milestone decision never undoes it: no stale take-back, no stale regrant. A genuine Undo
 * and redo (read after the change) still work. Made-up titles only.
 */
class P515StaleCardsTest {
    private lateinit var dir: File
    private val t0 = 1_796_040_000_000L
    private val tm = Cards.MS_FROM
    private val min = 60_000L
    private val i = Item(id = 5, title = "Made-up 5", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 10, totalChapters = 100)
    private val e25 = Cards.entId("q25", 5, 1, 25)
    private val card = Cards.cardOf(e25)

    @Before fun setUp() { dir = kotlin.io.path.createTempDirectory("p515cards").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    private fun boss(pct: Int) = Boss(i, 1000, 1000 - pct * 10, pct / 100f, 2, pct / 10, false, 1)

    /** A rolled-out book with milestones started at 20 % (baseline), saved through [b]. */
    private suspend fun start(b: HeroBook): RpgState {
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000 * min, seed = 4242L, gold = 500)
        st = Ledger.ensure(st, t0 - 100 * min, "update")
        st = Cards.round(Cards.activate(st, t0), listOf(boss(20)), listOf(i), tm, null, calm = false, startOk = true, approved = true)
        assertTrue(st.cards.ents.isEmpty())
        return b.update { st }.state
    }

    /** One round's card step, saved: what [RpgStore.process] does for a round that read the titles at [tick]. */
    private suspend fun save(b: HeroBook, tick: Long, pct: Int, at: Long) = saveAll(b, tick, listOf(boss(pct)), listOf(i), at)

    private suspend fun saveAll(b: HeroBook, tick: Long, bosses: List<Boss>, items: List<Item>, at: Long) = b.update { s ->
        b.cardRound(tick, s) { Cards.round(s, bosses, items, at, null, calm = false, startOk = true, approved = true) }
    }.state

    private fun corrections(st: RpgState) = st.ledger.entries.count { it.cls == Ledger.CORRECTION && it.link == e25 }
    private fun line(st: RpgState) = st.vault.entries.singleOrNull { it.reward == e25 }

    private fun assertHeld(st: RpgState, why: String) {
        assertEquals(why, 1, st.stickers[card])
        assertTrue(why, e25 in st.claimed)
        assertFalse(why, st.cards.ents[e25]!!.revoked)
        assertTrue(why, line(st)!!.state != Vault.REVOKED)
        assertTrue(why, Cards.invariant(st))
        assertNull(why, Cards.problem(st, approved = true))
    }

    private fun assertTakenBack(st: RpgState, why: String) {
        assertNull(why, st.stickers[card])
        assertFalse(why, e25 in st.claimed)
        assertTrue(why, st.cards.ents[e25]!!.revoked)
        assertEquals(why, Vault.REVOKED, line(st)!!.state)
        assertTrue(why, Cards.invariant(st))
        assertNull(why, Cards.problem(st, approved = true))
    }

    @Test fun staleRevocation_anOlderReadNeverTakesBackACardALaterReadGranted() = runBlocking {
        val b = HeroBook(dir)
        start(b)
        val tA = b.readTick() // round A reads the titles at 20 %
        val tB = b.readTick() // the user logs progress; round B reads 30 %
        var st = save(b, tB, 30, tm + min)
        assertHeld(st, "B granted the 25 % card")
        val ledger = st.ledger.entries.size
        // A saves last with its stale 20 %: inside the Undo window, but B read after A, so nothing is taken back.
        st = save(b, tA, 20, tm + 2 * min)
        assertHeld(st, "A's stale read takes nothing back")
        assertEquals("no correction entry", 0, corrections(st))
        assertEquals("ledger untouched", ledger, st.ledger.entries.size)
        // A later round (read after both) changes nothing either: one grant, one card, one vault line.
        st = save(b, b.readTick(), 30, tm + 3 * min)
        assertHeld(st, "settled")
        assertEquals(1, st.vault.entries.count { it.reward == e25 })
    }

    @Test fun staleRegrant_anOlderReadNeverGivesBackACardALaterReadTookBackAfterUndo() = runBlocking {
        val b = HeroBook(dir)
        start(b)
        var st = save(b, b.readTick(), 30, tm + min)
        assertHeld(st, "granted at 30 %")
        val tA = b.readTick() // round A reads 30 % (before the Undo)
        val tB = b.readTick() // the user taps Undo; round B reads 20 %
        st = save(b, tB, 20, tm + 2 * min)
        assertTakenBack(st, "B took it back after the Undo")
        assertEquals(1, corrections(st))
        val ledger = st.ledger.entries.size
        // A saves last with its stale 30 %: it must not grant the card again.
        st = save(b, tA, 30, tm + 3 * min)
        assertTakenBack(st, "A's stale read gives nothing back")
        assertEquals("ledger untouched", ledger, st.ledger.entries.size)
    }

    @Test fun staleRevocation_afterARedoALaterReadConfirmedWithoutChange() = runBlocking {
        // Review F-1 (both reviewers): grant; Undo, A reads 20 %; redo, B reads 30 % and finds the card held (no change);
        // B saves, then A saves its stale 20 %: the card stays.
        val b = HeroBook(dir)
        start(b)
        var st = save(b, b.readTick(), 30, tm + min)
        assertHeld(st, "granted")
        val tA = b.readTick(); val tB = b.readTick()
        st = save(b, tB, 30, tm + 2 * min)
        assertHeld(st, "B confirms, nothing changes")
        val ledger = st.ledger.entries.size
        st = save(b, tA, 20, tm + 3 * min)
        assertHeld(st, "A's stale read takes nothing back")
        assertEquals("no correction", 0, corrections(st))
        assertEquals("ledger untouched", ledger, st.ledger.entries.size)
    }

    @Test fun staleRegrant_afterASecondUndoALaterReadConfirmedWithoutChange() = runBlocking {
        // Review F-1: grant; Undo (taken back); redo, A reads 30 %; Undo again, B reads 20 % and finds it taken back (no
        // change); B saves, then A saves its stale 30 %: the card is not given back (it would outlive the Undo window).
        val b = HeroBook(dir)
        start(b)
        var st = save(b, b.readTick(), 30, tm + min)
        st = save(b, b.readTick(), 20, tm + 2 * min)
        assertTakenBack(st, "Undo")
        val tA = b.readTick(); val tB = b.readTick()
        st = save(b, tB, 20, tm + 3 * min)
        assertTakenBack(st, "B confirms, nothing changes")
        val ledger = st.ledger.entries.size
        st = save(b, tA, 30, tm + 4 * min)
        assertTakenBack(st, "A's stale read gives nothing back")
        assertEquals("ledger untouched", ledger, st.ledger.entries.size)
        // A round read after all of this still judges freely: the next real redo grants it again.
        st = save(b, b.readTick(), 30, tm + 5 * min)
        assertHeld(st, "a genuine redo still works")
    }

    @Test fun bothOrders_theOlderReadSavingFirst_isCorrectedByTheLaterRead() = runBlocking {
        // A read 30 % before the Undo and saves FIRST (granting); B read 20 % after the Undo and saves next: B wins.
        val b = HeroBook(dir)
        start(b)
        val tA = b.readTick(); val tB = b.readTick()
        var st = save(b, tA, 30, tm + min)
        assertHeld(st, "A granted (its read was right when it read)")
        st = save(b, tB, 20, tm + 2 * min)
        assertTakenBack(st, "B read after A: the Undo wins")
        // And the mirror: B read 30 % after A read 20 %; A saves first (nothing due), B grants.
        val b2 = HeroBook(File(dir, "two").also { it.mkdirs() })
        start(b2)
        val uA = b2.readTick(); val uB = b2.readTick()
        var s2 = save(b2, uA, 20, tm + min)
        assertTrue(s2.cards.ents.isEmpty())
        s2 = save(b2, uB, 30, tm + 2 * min)
        assertHeld(s2, "B read the progress: granted")
    }

    @Test fun genuineUndoAndRedo_stillWork_sameCardSameLine() = runBlocking {
        val b = HeroBook(dir)
        start(b)
        var st = save(b, b.readTick(), 30, tm + min)
        assertHeld(st, "grant")
        st = save(b, b.readTick(), 20, tm + 2 * min)
        assertTakenBack(st, "Undo (read after the grant)")
        st = save(b, b.readTick(), 30, tm + 3 * min)
        assertHeld(st, "redo (read after the take-back)")
        assertEquals("the same frozen card and rarity", "COMMON", st.cards.ents[e25]!!.rarity)
        assertEquals("one line, back to ready", Vault.READY, line(st)!!.state)
        assertEquals("one correction for the one take-back", 1, corrections(st))
        assertEquals("grant + redo: two payments of the same id", 2, st.ledger.entries.count { it.cls == Ledger.MILESTONE_CARD && it.ref == e25 })
    }


    @Test fun staleRegrant_aRedoAfterTheUndoWindow_thenUndoAgain() = runBlocking {
        // Verification review B F-1: the take-back is older than the Undo window when the user redoes and undoes again.
        val b = HeroBook(dir)
        start(b)
        var st = save(b, b.readTick(), 30, tm + min)
        st = save(b, b.readTick(), 20, tm + 2 * min)
        assertTakenBack(st, "Undo")
        val tA = b.readTick(); val tB = b.readTick() // 20 min later: redo (A reads 30 %), Undo again (B reads 20 %)
        st = save(b, tB, 20, tm + 21 * min)
        assertTakenBack(st, "B: nothing changes")
        val ledger = st.ledger.entries.size
        st = save(b, tA, 30, tm + 22 * min)
        assertTakenBack(st, "A's stale read gives nothing back, also after the window")
        assertEquals(ledger, st.ledger.entries.size)
    }

    @Test fun manyTitlesAndCardKinds_staleRoundTouchesNone_andTheBookStaysWhole() = runBlocking {
        // Verification review A M-1 / B F-2: no per-card bound; 600 finished titles, two cards crossing in one round, a
        // season card; the older read changes nothing at all, whatever the number of cards.
        val b = HeroBook(dir)
        start(b)
        val many = (1000L until 1600L).map { Item(id = it, title = "Made-up $it", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.FINISHED, chapter = 100, totalChapters = 100) }
        fun bossOf(it: Item, pct: Int) = Boss(it, 1000, 1000 - pct * 10, pct / 100f, 2, pct / 10, pct >= 100, 1)
        val sea = Item(id = 77, title = "Made-up season show", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 1)
        // First sight of all titles at 0 % (baselines), then a newer read finds them all done and two quarters on item 5.
        saveAll(b, b.readTick(), many.map { bossOf(it, 0) } + boss(20), many + i + sea, tm + min)
        val tA = b.readTick(); val tB = b.readTick()
        var st = saveAll(b, tB, many.map { bossOf(it, 100) } + boss(55), many + i + sea.copy(season = 2), tm + 2 * min)
        val held = st.cards.ents.values.count { !it.revoked }
        assertTrue("hundreds of cards granted (${'$'}held)", held > 600)
        assertTrue(st.cards.ents.containsKey(e25) && st.cards.ents.containsKey(Cards.entId("q50", 5, 1, 50)))
        val before = st
        st = saveAll(b, tA, many.map { bossOf(it, 0) } + boss(20), many + i + sea, tm + 3 * min)
        assertEquals("the stale read leaves the whole book, claims, stickers, vault and ledger as they were", before, st)
        assertTrue(Cards.invariant(st))
        assertNull(Cards.problem(st, approved = true))
    }


    // ------------------------------------------------------------------ F01-R: tick order = snapshot order

    /**
     * The database as [com.hobbies.tracker.data.Repository] uses it: every write and the snapshot read are serialised
     * transactions (one write connection, BEGIN IMMEDIATE); [snapshot] runs [inTx] first inside its transaction, as
     * `Repository.snapshotNow(inTransaction)` does.
     */
    private class Db(var pct: Int) {
        val tx = kotlinx.coroutines.sync.Mutex()
        suspend fun write(p: Int) = tx.withLock { pct = p }
        suspend fun snapshot(inTx: () -> Unit, pause: suspend () -> Unit = {}) = tx.withLock { inTx(); pause(); pct }
    }

    /** ChatGPT F01-R's interleaving with the OLD order (tick before the read): the inversion is real. */
    @Test fun f01r_oldOrder_tickBeforeTheRead_couldInvert() = runBlocking {
        val b = HeroBook(dir)
        start(b)
        val db = Db(20)
        val tA = b.readTick()            // A gets tick 1 and pauses before reading
        val tB = b.readTick(); val pB = db.snapshot({})   // B gets tick 2 and reads 20 %
        db.write(30)                      // progress reaches 30 %
        val pA = db.snapshot({})          // A reads 30 %
        var st = save(b, tA, pA, tm + min)
        assertHeld(st, "A grants")
        st = save(b, tB, pB, tm + 2 * min)
        assertTakenBack(st, "the old order let B's stale 20 % (higher tick) take it back: the F01-R inversion")
    }

    /** The same interleaving with the tick bound to the snapshot ([HeroBook.readOrdered]): impossible by construction. */
    @Test fun f01r_tickInsideTheTransaction_grantDirection_noInversion() = runBlocking {
        val b = HeroBook(dir)
        start(b)
        val db = Db(20)
        val aIn = kotlinx.coroutines.CompletableDeferred<Unit>()
        val aGo = kotlinx.coroutines.CompletableDeferred<Unit>()
        // A starts its read, takes its tick inside the transaction and pauses there.
        val a = async(kotlinx.coroutines.Dispatchers.Default) { b.readOrdered { inTx -> db.snapshot(inTx) { aIn.complete(Unit); aGo.await() } } }
        aIn.await()
        // B and the progress write must wait for A's transaction: neither can slip between A's tick and A's read.
        val bRead = async(kotlinx.coroutines.Dispatchers.Default) { b.readOrdered { inTx -> db.snapshot(inTx) } }
        val w = async(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(50); db.write(30) }
        kotlinx.coroutines.delay(100)
        assertFalse("B is held behind A's transaction", bRead.isCompleted)
        aGo.complete(Unit)
        val (tA, pA) = a.await(); w.await(); val (tB, pB) = bRead.await()
        assertEquals("A read before the write", 20, pA)
        // Whatever order B and the write took the lock in, B's tick is higher and its snapshot is not older than A's.
        assertTrue(tB > tA && pB >= pA)
        // Saved in the adversarial order (newest tick first, then the older): the older is skipped; the state is the newest read's.
        var st = save(b, tB, pB, tm + min)
        val after = st
        st = save(b, tA, pA, tm + 2 * min)
        assertEquals("the older read changes nothing", after, st)
        if (pB >= 25) assertHeld(st, "the newest snapshot (30 %) wins") else assertTrue(st.cards.ents.isEmpty())
        // And the next round (any later read) settles on today's 30 %.
        val (tC, pC) = b.readOrdered { inTx -> db.snapshot(inTx) }
        st = save(b, tC, pC, tm + 3 * min)
        assertHeld(st, "settled at 30 %")
    }

    @Test fun f01r_tickInsideTheTransaction_revokeDirection_noInversion() = runBlocking {
        val b = HeroBook(dir)
        start(b)
        var st = save(b, b.readTick(), 30, tm + min)
        assertHeld(st, "granted at 30 %")
        val db = Db(30)
        // A reads 30 % (pausing inside its transaction); the user taps Undo (20 %) and B reads after it.
        val aIn = kotlinx.coroutines.CompletableDeferred<Unit>()
        val aGo = kotlinx.coroutines.CompletableDeferred<Unit>()
        val a = async(kotlinx.coroutines.Dispatchers.Default) { b.readOrdered { inTx -> db.snapshot(inTx) { aIn.complete(Unit); aGo.await() } } }
        aIn.await()
        val w = async(kotlinx.coroutines.Dispatchers.Default) { db.write(20) }
        kotlinx.coroutines.delay(50)
        assertFalse("the Undo's write waits for A's read", w.isCompleted)
        aGo.complete(Unit)
        val (tA, pA) = a.await(); w.await()
        val (tB, pB) = b.readOrdered { inTx -> db.snapshot(inTx) }
        assertEquals(30, pA); assertEquals(20, pB); assertTrue(tB > tA)
        st = save(b, tB, pB, tm + 2 * min)
        assertTakenBack(st, "B (after the Undo) takes it back")
        st = save(b, tA, pA, tm + 3 * min)
        assertTakenBack(st, "A's older snapshot gives nothing back")
    }

    @Test fun f01r_readRetries_theLastReadsTickCounts() = runBlocking {
        // MomentSwitch.readSettled re-reads when the Kobo switch moved during the read: the kept snapshot is the last
        // read, and its tick is the one taken inside THAT read's transaction (the first read's tick is dropped).
        val b = HeroBook(dir)
        start(b)
        val db = Db(20)
        var off = setOf<Moment>()
        var reads = 0
        val ticks = mutableListOf<Long>()
        val got = com.hobbies.tracker.data.MomentSwitch.readSettled({ off }, {
            b.readOrdered { inTx -> db.snapshot({ inTx(); ticks += -1 }) }.also { (t, _) ->
                ticks[ticks.size - 1] = t
                if (reads++ == 0) { off = setOf(Moment.KOBO); db.write(30) } // a toggle and progress land after the first read
            }
        })!!
        val (tick, pct) = got.second
        assertEquals("read twice", 2, reads)
        assertEquals("the kept snapshot is the second read", 30, pct)
        assertEquals("its tick is the second read's", ticks.last(), tick)
        assertTrue(ticks.first() < tick)
        // A round that read between the two reads (tick in between) is older than the kept read and is skipped.
        var st = save(b, tick, pct, tm + min)
        assertHeld(st, "the kept read grants")
        st = save(b, ticks.first(), 20, tm + 2 * min)
        assertHeld(st, "the dropped first read's tick is older: nothing taken back")
    }

    @Test fun f01r_aReadThatNeverRanItsTransactionStep_isRefused() = runBlocking {
        val b = HeroBook(dir)
        val e = runCatching { b.readOrdered { _ -> 20 } }.exceptionOrNull()
        assertTrue("a read must take its tick inside its transaction", e is IllegalStateException)
    }

}
