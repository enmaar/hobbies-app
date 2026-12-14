package com.hobbies.tracker.privatebox

import com.hobbies.tracker.pictures.MemFolder
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.File
import java.nio.file.Files

/** P4-15 activation preconditions on the P4-12b box (DEFERRED "P4-12b closeout"). */
@RunWith(Parameterized::class)
class P415BoxTest(private val ages: Boolean) {
    companion object {
        /** P4-17c (D168): every test runs as before (key ages off = a build before P4-17c, age-0 copies) and with key ages. */
        @JvmStatic @Parameterized.Parameters(name = "keyAges={0}") fun ages() = listOf(false, true)
    }
    private lateinit var tmp: File
    @Before fun setUp() { tmp = Files.createTempDirectory("p415-box").toFile() }
    @After fun tearDown() { tmp.deleteRecursively() }

    inner class Phone(name: String) {
        val rows = MemRows()
        val engine = BoxEngine(rows, File(tmp, name).apply { mkdirs() }, FakeWrapper(), "test", freeBytes = { 10L shl 30 }, keyAges = ages)
    }

    private fun on(p: Phone): BoxEngine.NewKey = runBlocking {
        val n = p.engine.beginSetup()
        assertTrue(p.engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
        n
    }

    private fun rec(m: String) = PrivateRecord(BoxContents.newRecordId(), "test.marker", 1, 1, false, "{\"m\":\"$m\"}")

    // Verifier A L4: an older copy restored with the old code, then the newest with the new code: the NEW code stays in use.
    @Test fun theNewestCopyRestoredLaterMakesItsKeyCurrent() = runBlocking {
        val a = Phone("a"); val n1 = on(a); a.engine.putRecord(rec("M"))
        val folder = MemFolder()
        a.engine.writeCopies(folder, true)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(4 to n2.groups[4], 5 to n2.groups[5]), folder, true).ok)
        val b = Phone("b")
        val old = b.engine.prepareBest(b.engine.candidates(emptyList(), folder, true), n1.formatted, allowOlderKey = true) as BoxEngine.Prep.Ready
        assertTrue(b.engine.commit(old.prepared).ok)
        assertEquals(n1.keyId, b.engine.status().keyId)
        val newest = b.engine.prepareBest(b.engine.candidates(emptyList(), folder, true), n2.formatted) as BoxEngine.Prep.Ready
        assertTrue(b.engine.commit(newest.prepared).ok)
        assertEquals(n2.keyId, b.engine.status().keyId)
        assertTrue(b.engine.checkCode(n2.formatted).ok)
        // Its next copies use the new code: a third phone with only the new code restores the newest without E44.
        assertTrue(b.engine.writeCopies(folder, true).ok)
        val c = Phone("c")
        assertTrue(c.engine.prepareBest(c.engine.candidates(emptyList(), folder, true), n2.formatted) is BoxEngine.Prep.Ready)
    }

    // A rotation made on this phone is never undone by restoring an older copy under the old key.
    @Test fun anOlderCopyNeverUndoesThisPhonesRotation() = runBlocking {
        val a = Phone("a"); val n1 = on(a); a.engine.putRecord(rec("M"))
        val folder = MemFolder()
        a.engine.writeCopies(folder, true)
        val n2 = a.engine.beginRotation(a.engine.status().boxId!!)
        assertTrue(a.engine.finishRotation(n2, mapOf(4 to n2.groups[4], 5 to n2.groups[5]), folder, true).ok)
        val older = a.engine.candidates(emptyList(), folder, true).map { it.load()!! }
            .first { (BoxContainer.read(it) as BoxContainer.Read.Ok).parts.header.keyId == n1.keyId }
        val r = a.engine.prepare(older, null) as BoxEngine.Prep.Ready
        assertTrue(a.engine.commit(r.prepared).ok)
        assertEquals(n2.keyId, a.engine.status().keyId)
    }

    // F05: candidates hold no bytes; each is read at most twice, one at a time; an oversized file is never used.
    @Test fun candidatesAreReadOneAtATimeWithALimit() = runBlocking {
        val a = Phone("a"); val n = on(a); a.engine.putRecord(rec("M"))
        val folder = MemFolder()
        repeat(3) { a.engine.writeCopies(folder, true) }
        val real = a.engine.candidates(emptyList(), folder, true)
        assertTrue(real.size >= 3)
        val reads = IntArray(real.size + 1)
        val counted = real.mapIndexed { i, c -> BoxEngine.Candidate(c.run) { reads[i]++; c.load() } } +
            BoxEngine.Candidate(Long.MAX_VALUE / 2) { reads[real.size]++; ByteArray((BoxContainer.MAX_BYTES + 1).toInt()) }
        val b = Phone("b")
        val r = b.engine.prepareBest(counted, n.formatted) as BoxEngine.Prep.Ready
        assertEquals(real.maxOf { it.run }, r.prepared.header.run)
        assertTrue(reads.all { it <= 2 })
        // A file that changed between the two reads counts as damaged and is not restored.
        var flip = 0
        val changing = listOf(BoxEngine.Candidate(real.first().run) { if (flip++ == 0) real.first().load() else real.last().load() })
        assertEquals("BOX-E30", (Phone("c").engine.prepareBest(changing, n.formatted) as BoxEngine.Prep.Failed).result.code)
    }
}
