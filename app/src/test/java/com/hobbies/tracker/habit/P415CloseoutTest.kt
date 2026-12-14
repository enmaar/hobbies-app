package com.hobbies.tracker.habit

import com.hobbies.tracker.pictures.MemFolder
import com.hobbies.tracker.privatebox.BoxChange
import com.hobbies.tracker.privatebox.BoxContents
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.FakeWrapper
import com.hobbies.tracker.privatebox.MemRows
import com.hobbies.tracker.privatebox.PrivateClaim
import com.hobbies.tracker.privatebox.PrivateRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicLong

/** P4-15a ChatGPT closeout (8.6): F01 captured generation, F02 delete under one lock, F03 key authority, F04 size invariant. */
@RunWith(Parameterized::class)
class P415CloseoutTest(private val ages: Boolean) {
    companion object {
        /** P4-17c (D168): every test runs as before (key ages off = a build before P4-17c, age-0 copies) and with key ages. */
        @JvmStatic @Parameterized.Parameters(name = "keyAges={0}") fun ages() = listOf(false, true)
    }
    private lateinit var tmp: File
    private val now = AtomicLong(1_000_000L)
    private val d = LocalDate.of(2026, 3, 10)

    @Before fun setUp() { tmp = Files.createTempDirectory("p415c").toFile() }
    @After fun tearDown() { tmp.deleteRecursively() }

    inner class Phone(name: String) {
        val rows = MemRows()
        val engine = BoxEngine(rows, File(tmp, name).apply { mkdirs() }, FakeWrapper(), "test", clock = { now.incrementAndGet() }, freeBytes = { 10L shl 30 }, keyAges = ages)
        val store = BoxHabitStore(engine) { now.incrementAndGet() }
        fun on(): BoxEngine.NewKey = runBlocking {
            val n = engine.beginSetup()
            assertTrue(engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
            n
        }
        fun gen() = runBlocking { store.view()!!.gen }
        suspend fun restoreLatest(folder: MemFolder, code: String?, older: Boolean = false) =
            when (val p = engine.prepareBest(engine.candidates(emptyList(), folder, true), code, allowOlderKey = older)) {
                is BoxEngine.Prep.Ready -> engine.commit(p.prepared)
                is BoxEngine.Prep.Failed -> p.result
            }
    }

    // F01: an action captured with the generation the screen showed, delayed past a restore, is refused for every kind.
    @Test fun delayedActionsAcrossARestoreAreRefused() = runBlocking {
        val p = Phone("a"); p.on()
        assertTrue(p.store.mark("prayer", d, "asr", "UTC", 8, p.gen()).ok)
        assertTrue(p.engine.writeCopies(null, true).ok)
        val bytes = File(p.engine.copiesDir, p.engine.pointerForSnapshot()!!.name).readBytes()
        val captured = p.gen() // the tap / save / delete is decided here ...
        assertTrue(p.engine.commit((p.engine.prepare(bytes, null) as BoxEngine.Prep.Ready).prepared).ok) // ... a restore lands ...
        val before = BoxContents.hash(p.rows.content())
        // ... and only then does the work run: refused, nothing changes.
        assertEquals("BOX-E46", p.store.mark("prayer", d, "isha", "UTC", 8, captured).code)
        assertEquals("BOX-E46", p.store.unmark("prayer", d, "asr", captured).code)
        assertEquals("BOX-E46", p.store.saveSettings("prayer", "{\"habit\":\"prayer\",\"on\":false}", captured).code)
        assertEquals("BOX-E46", p.store.deleteHabit("prayer", captured).code)
        assertEquals(before, BoxContents.hash(p.rows.content()))
    }

    // F02: the safety copy is the box exactly as the delete saw it, and the delete moves the generation on.
    @Test fun deleteKeepsTheExactPreDeleteSnapshotAndInvalidatesStaleActions() = runBlocking {
        val p = Phone("a"); p.on()
        assertTrue(p.store.mark("prayer", d, "asr", "UTC", 8, null).ok)
        val stale = p.gen()
        val pre = p.rows.content()
        assertTrue(p.store.deleteHabit("prayer", stale).ok)
        assertEquals(BoxContents.hash(pre), BoxContents.hash(p.engine.newestSafety()!!))
        assertTrue(p.gen() > stale)
        assertEquals("BOX-E46", p.store.mark("prayer", d, "isha", "UTC", 8, stale).code)
    }

    // F02: marks racing a delete are either in the safety copy (deleted after it) or survive the delete: never lost.
    @Test fun aMarkRacingADeleteIsNeverLostFromTheSafetyCopy() = runBlocking {
        repeat(20) { round ->
            val p = Phone("r$round"); p.on()
            val slots = (1..40).map { LocalDate.of(2026, 1, 1).plusDays(it.toLong()) }
            val jobs = slots.map { day -> async(Dispatchers.Default) { p.store.mark("prayer", day, "asr", "UTC", 8, null) } } +
                listOf(async(Dispatchers.Default) { p.store.deleteHabit("prayer", null) })
            jobs.awaitAll()
            val safety = p.engine.newestSafety()?.let { HabitView.of(it, 0) }
            val after = HabitView.of(p.rows.content(), 0)
            for (day in slots) {
                val id = HabitIds.eventId("prayer", day, "asr")
                val alive = after.marks[id]?.live == true
                val saved = safety?.marks?.get(id)?.live == true
                assertTrue("round $round $day lost", alive || saved)
            }
        }
    }

    // F03: older copy (old code) -> a backup -> restore with the NEW code: the new code becomes the one in use, and a new
    // phone with only the new code restores the newest copy without E44.
    @Test fun aBackupBetweenRestoresNeverKeepsTheOldKey() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(PrivateRecord(BoxContents.newRecordId(), "test.marker", 1, 1, false, "{\"m\":1}"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(4 to n2.groups[4], 5 to n2.groups[5]), folder, true).ok)
        val b = Phone("b")
        assertEquals("BOX-E44", b.restoreLatest(folder, n1.formatted).code)
        assertTrue(b.restoreLatest(folder, n1.formatted, older = true).ok)
        assertEquals(n1.keyId, b.engine.status().keyId)
        assertTrue(b.engine.writeCopies(folder, true).ok) // the intervening backup: its run is now past the newest copy
        assertTrue(b.restoreLatest(folder, n2.formatted).ok)
        assertEquals(n2.keyId, b.engine.status().keyId)
        assertTrue(b.engine.checkCode(n2.formatted).ok)
        assertTrue(b.engine.writeCopies(folder, true).ok)
        val c = Phone("c")
        val r = c.restoreLatest(folder, n2.formatted)
        assertTrue(r.message, r.ok)
        assertFalse(r.message.contains("different recovery code"))
    }

    // F03: no accidental rollback: an old code never takes over from the newer key, even after backups.
    @Test fun anOldCodeNeverBecomesTheKeyAgain() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(PrivateRecord(BoxContents.newRecordId(), "test.marker", 1, 1, false, "{\"m\":1}"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(4 to n2.groups[4], 5 to n2.groups[5]), folder, true).ok)
        assertTrue(a.engine.writeCopies(folder, true).ok)
        assertTrue(a.restoreLatest(folder, n1.formatted, older = true).ok)
        assertEquals(n2.keyId, a.engine.status().keyId)
        val b = Phone("b")
        assertTrue(b.restoreLatest(folder, n2.formatted).ok)
        assertTrue(b.engine.writeCopies(folder, true).ok)
        assertTrue(b.restoreLatest(folder, n1.formatted, older = true).ok)
        assertEquals(n2.keyId, b.engine.status().keyId)
    }

    // F04: a restore whose claim union would pass the total limit is refused before anything changes; claims never dropped.
    @Test fun aRestorePastTheTotalLimitIsRefusedUnchanged() = runBlocking {
        val a = Phone("a"); val n1 = a.on()
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val b = Phone("b")
        assertTrue(b.restoreLatest(folder, n1.formatted).ok)
        // The second phone earns many claims of its own.
        val claims = (0 until 6000).map { PrivateClaim("habit:prayer:2026-01-01:x$it-" + "c".repeat(120), 1, 1) }
        assertTrue(b.engine.change(null) { BoxChange(claims = claims) }.ok)
        // The first phone fills its records up to the limit and makes a newer copy.
        fill(a)
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val before = BoxContents.hash(b.rows.content())
        val r = b.restoreLatest(folder, null)
        assertEquals("BOX-E45", r.code)
        assertEquals(before, BoxContents.hash(b.rows.content()))
        assertTrue(BoxContents.encode(b.rows.content()).size <= BoxContents.MAX_TOTAL)
    }

    // F04: addClaim keeps the total limit too.
    @Test fun addClaimKeepsTheTotalLimit() = runBlocking {
        val p = Phone("a"); p.on()
        fill(p)
        var batch = 4096
        while (batch >= 1) {
            val c = (0 until batch).map { PrivateClaim("habit:prayer:fill:${now.incrementAndGet()}-$it", 1, 0) }
            if (!p.engine.change(null) { BoxChange(claims = c) }.ok) batch /= 2
        }
        repeat(5) { p.engine.addClaim(PrivateClaim("habit:prayer:extra:$it-" + "e".repeat(150), 1, 0)) }
        assertTrue(BoxContents.encode(p.rows.content()).size <= BoxContents.MAX_TOTAL)
    }

    private suspend fun fill(p: Phone) {
        val big = "x".repeat(60 * 1024)
        var i = 0
        while (p.engine.putRecord(PrivateRecord(BoxContents.newRecordId(), "test.big", 1, 1, false, "{\"b\":\"${i++}$big\"}")).ok) { }
        assertNotNull(p.engine.status())
    }

    private fun rotated(): Triple<MemFolder, BoxEngine.NewKey, BoxEngine.NewKey> = runBlocking {
        val a = Phone("a0"); val n1 = a.on(); a.engine.putRecord(PrivateRecord(BoxContents.newRecordId(), "test.marker", 1, 1, false, "{\"m\":1}"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(4 to n2.groups[4], 5 to n2.groups[5]), folder, true).ok)
        Triple(folder, n1, n2)
    }

    // Verification N1: another phone keeps backing up under the OLD code; a phone with the new code that restores an older
    // copy never records the old key as pending, and typing the old code never makes it current.
    @Test fun anOldKeyWithNewerRunsIsNeverAdopted() = runBlocking {
        val (folder, n1, n2) = rotated()
        val b = Phone("b")
        assertTrue(b.restoreLatest(folder, n1.formatted, older = true).ok)
        assertTrue(b.engine.writeCopies(folder, true).ok) // the highest run is now under the old key
        val c = Phone("c")
        assertTrue(c.restoreLatest(folder, n2.formatted, older = true).ok)
        assertEquals(n2.keyId, c.engine.status().keyId)
        assertTrue(c.rows.meta()[BoxEngine.PENDING_KEY].isNullOrBlank())
        assertTrue(c.engine.writeCopies(folder, true).ok)
        val r = c.restoreLatest(folder, n1.formatted)
        assertEquals(n2.keyId, c.engine.status().keyId)
        assertFalse(r.message.contains("now the one in use"))
    }

    // Verification N2: the phone that made the rotation never gets its old key back, even after pruning dropped the old key
    // there and another phone keeps backing up under the old code.
    @Test fun theRotatingPhoneNeverGetsItsOldKeyBack() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(PrivateRecord(BoxContents.newRecordId(), "test.marker", 1, 1, false, "{\"m\":1}"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(4 to n2.groups[4], 5 to n2.groups[5]), folder, true).ok)
        val b = Phone("b")
        assertTrue(b.restoreLatest(folder, n1.formatted, older = true).ok)
        assertTrue(b.engine.writeCopies(folder, true).ok)
        repeat(3) { assertTrue(a.engine.writeCopies(folder, true).ok) }
        a.engine.prune(folder, emptySet(), true, emptySet())
        assertTrue(b.engine.writeCopies(folder, true).ok)
        a.restoreLatest(folder, n2.formatted)
        a.restoreLatest(folder, n2.formatted, older = true)
        val r = a.restoreLatest(folder, n1.formatted)
        assertEquals(n2.keyId, a.engine.status().keyId)
        // P4-16 (DEFERRED S11): when a copy under another code is restored but its code is NOT made the one in use, the
        // owner is told so (and how to settle it).
        assertTrue(r.message, r.ok && r.message.contains("keeps using its current recovery code"))
    }

    // P4-16 (S11 message): restoring a copy under the code in use adds no "keeps using" note.
    @Test fun aRestoreUnderTheCodeInUseSaysNothingExtra() = runBlocking {
        val a = Phone("s11"); val n1 = a.on(); a.engine.putRecord(PrivateRecord(BoxContents.newRecordId(), "test.marker", 1, 1, false, "{\"m\":1}"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val r = a.restoreLatest(folder, n1.formatted)
        assertTrue(r.message, r.ok && !r.message.contains("keeps using"))
    }

    // Final verification A R1: the required path still works after phone B's normal pruning removed the old key's first copy.
    @Test fun theNewCodeIsStillAdoptedAfterPruning() = runBlocking {
        val (folder, n1, n2) = rotated()
        val b = Phone("b")
        assertTrue(b.restoreLatest(folder, n1.formatted, older = true).ok)
        assertEquals(n2.keyId, b.rows.meta()[BoxEngine.PENDING_KEY])
        assertTrue(b.engine.writeCopies(folder, true).ok)
        b.engine.prune(folder, emptySet(), true, emptySet())
        val r = b.restoreLatest(folder, n2.formatted)
        assertTrue(r.message, r.ok)
        assertEquals(n2.keyId, b.engine.status().keyId)
        assertTrue(b.engine.writeCopies(folder, true).ok)
        val d = Phone("d")
        assertTrue(d.restoreLatest(folder, n2.formatted).ok)
    }

    // Final verification A S1 (regression): the L4 path after normal pruning. Phone C stays on the old code and keeps making
    // backups; A moves to the new code and its normal pruning removes the copy from before the new code. When C then restores
    // the newest copy with the new code, the new code is the one in use, and another new phone opens later backups with it.
    @Test fun theNewestCopyWithTheNewCodeWinsAfterPruning() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(PrivateRecord(BoxContents.newRecordId(), "test.marker", 1, 1, false, "{\"m\":1}"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok) // run 1, old code
        val c = Phone("c")
        assertTrue(c.restoreLatest(folder, n1.formatted).ok)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(4 to n2.groups[4], 5 to n2.groups[5]), folder, true).ok) // run 2, new code
        assertTrue(c.engine.writeCopies(folder, true).ok) // run 3, C still on the old code
        a.engine.prune(folder, emptySet(), true, emptySet())
        assertTrue(a.engine.writeCopies(folder, true).ok) // run 4, new code
        val r = c.restoreLatest(folder, n2.formatted)
        assertTrue(r.message, r.ok)
        assertEquals(n2.keyId, c.engine.status().keyId)
        assertTrue(c.engine.writeCopies(folder, true).ok)
        assertTrue(Phone("d").restoreLatest(folder, n2.formatted).ok)
    }

    // Final verification B M1 = KNOWN LIMIT (owner decision 2026-12-13, DEFERRED "P4-15a closeout", fix with key age in the
    // container header in P4-16). A phone on the new code that is given the OLD code, while another phone keeps making newer
    // backups under that old code, can take the old code back. What must still hold: the first restore of an older copy
    // never switches the key, nothing is ever lost, and a new phone with the code now in use opens the next backup.
    @Test fun knownLimitAnOldCodeWithNewerRunsLosesNothing() = runBlocking {
        val (folder, n1, n2) = rotated()
        val b = Phone("b")
        assertTrue(b.restoreLatest(folder, n1.formatted, older = true).ok)
        assertTrue(b.engine.writeCopies(folder, true).ok)
        val c2 = Phone("c2")
        assertTrue(c2.restoreLatest(folder, n2.formatted, older = true).ok)
        assertEquals(n2.keyId, c2.engine.status().keyId)
        val before = c2.rows.content().records.count { !it.deleted }
        assertTrue(c2.engine.writeCopies(folder, true).ok)
        assertTrue(b.engine.writeCopies(folder, true).ok)
        val r = c2.restoreLatest(folder, n1.formatted)
        assertTrue(r.message, r.ok)
        assertEquals(before, c2.rows.content().records.count { !it.deleted })
        val inUse = c2.engine.status().keyId
        assertTrue(c2.engine.writeCopies(folder, true).ok)
        assertTrue(Phone("d").restoreLatest(folder, if (inUse == n1.keyId) n1.formatted else n2.formatted).ok)
    }
}
