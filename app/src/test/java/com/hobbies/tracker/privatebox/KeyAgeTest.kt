package com.hobbies.tracker.privatebox

import com.hobbies.tracker.pictures.MemFolder
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong

/**
 * P4-17c (D168): the key's generation ("key age") in every private box copy header and in the phone's key list. The backup
 * run still picks the copy and the data; the generation only decides which code becomes the one in use, and only when both
 * ages are known. Unknown ages (copies and keys from before P4-17c) follow the earlier rules: those are covered by the
 * `keyAges=false` runs of PrivateBoxEngineTest, PrivateBoxCloseoutTest, P415BoxTest and P415CloseoutTest.
 */
class KeyAgeTest {
    private lateinit var tmp: File
    private val now = AtomicLong(1_000_000L)
    @Before fun setUp() { tmp = Files.createTempDirectory("p417c").toFile() }
    @After fun tearDown() { tmp.deleteRecursively() }

    inner class Phone(name: String, ages: Boolean = true) {
        val rows = MemRows()
        var crashAt: String? = null
        val engine = BoxEngine(rows, File(tmp, name).apply { mkdirs() }, FakeWrapper(), "test", clock = { now.incrementAndGet() },
            freeBytes = { 10L shl 30 }, checkpoint = { s -> if (s == crashAt) { crashAt = null; throw IllegalStateException("crash at $s") } },
            keyAges = ages)
        fun on(): BoxEngine.NewKey = runBlocking {
            val n = engine.beginSetup()
            assertTrue(engine.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
            n
        }
        fun rotate(folder: MemFolder): BoxEngine.NewKey = runBlocking {
            val n = engine.beginRotation(engine.status().boxId!!)
            assertTrue(engine.finishRotation(n, mapOf(4 to n.groups[4], 5 to n.groups[5]), folder, true).ok)
            n
        }
        fun gen() = runBlocking { engine.status().keyGen }
        fun maxGen() = runBlocking { engine.status().maxKeyGen }
        fun keyId() = runBlocking { engine.status().keyId }
        fun records() = runBlocking { rows.content().records.count { !it.deleted } }
        suspend fun restoreLatest(folder: MemFolder, code: String?, older: Boolean = false) =
            when (val p = engine.prepareBest(engine.candidates(emptyList(), folder, true), code, allowOlderKey = older)) {
                is BoxEngine.Prep.Ready -> engine.commit(p.prepared)
                is BoxEngine.Prep.Failed -> p.result
            }
        /** "Restore this file": one chosen copy, opened with [code] when this phone lacks its key. */
        suspend fun restoreFile(bytes: ByteArray, code: String?) =
            when (val p = engine.prepare(bytes, code)) {
                is BoxEngine.Prep.Ready -> engine.commit(p.prepared)
                is BoxEngine.Prep.Failed -> p.result
            }
    }

    private fun rec(m: String) = PrivateRecord(BoxContents.newRecordId(), "test.marker", 1, 1, false, "{\"m\":\"$m\"}")
    private fun header(b: ByteArray) = (BoxContainer.read(b) as BoxContainer.Read.Ok).parts.header
    private fun rawHeader(b: ByteArray): String { val hl = ByteBuffer.wrap(b, 4, 2).short.toInt() and 0xffff; return String(b, 6, hl) }
    private fun newest(folder: MemFolder) = folder.subs.values.single().docs.values.maxByOrNull { BoxContainer.parseName(it.first)!!.second }!!.second
    private fun copyOfRun(folder: MemFolder, run: Long) = folder.subs.values.single().docs.values.single { BoxContainer.parseName(it.first)!!.second == run }.second

    // AC1: new copies carry their key's generation: setup 1, every new recovery code one more.
    @Test fun newCopiesCarryTheirKeyGeneration() = runBlocking {
        val a = Phone("a"); a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        assertEquals(1L, header(newest(folder)).keyGen)
        assertEquals(1L, a.gen())
        a.rotate(folder)
        assertEquals(2L, header(newest(folder)).keyGen)
        a.rotate(folder)
        assertEquals(3L, header(newest(folder)).keyGen)
        assertEquals(3L, a.gen()); assertEquals(3L, a.maxGen())
        // The safety copies are written under the current key with its age too.
        assertTrue(a.engine.safetyCopy().ok)
        val safety = a.engine.safetyDir.listFiles()!!.maxByOrNull { it.name }!!.readBytes()
        assertEquals(3L, header(safety).keyGen)
    }

    // AC1/AC4: copies made before P4-17c (frozen fixtures, no age) still open and restore exactly as before.
    @Test fun oldCopiesWithoutAnAgeStillRestore() = runBlocking {
        val dir = File(javaClass.classLoader!!.getResource("p417c/codes.txt")!!.toURI()).parentFile
        val (code1, code2, key1, key2) = File(dir, "codes.txt").readLines()
        val run1 = dir.listFiles()!!.single { it.name.endsWith("00000001.hbox") }.readBytes()
        val run2 = dir.listFiles()!!.single { it.name.endsWith("00000002.hbox") }.readBytes()
        assertEquals(0L, header(run1).keyGen); assertFalse(rawHeader(run2).contains("keyGen"))
        val folder = MemFolder()
        val sub = folder.subfolder(BoxEngine.folderName(true), create = true)!!
        listOf(run1, run2).forEachIndexed { i, b -> val d = sub.create(BoxContainer.name(header(b).boxId, i + 1L)); sub.write(d.id, b) }
        // Old code only: refused with both runs named (as before), then "Restore the older copy".
        val b = Phone("b")
        assertEquals("BOX-E44", b.restoreLatest(folder, code1).code)
        assertTrue(b.restoreLatest(folder, code1, older = true).ok)
        assertEquals(key1, b.keyId()); assertEquals(0L, b.gen()); assertEquals(1, b.records())
        // The newest copy with the new code: its key becomes the one in use (the earlier pending-key rule, unchanged).
        assertTrue(b.restoreLatest(folder, code2).ok)
        assertEquals(key2, b.keyId()); assertEquals(0L, b.gen())
        // A new copy under that age-0 key keeps having no age (no old key is given an invented one).
        assertTrue(b.engine.writeCopies(folder, true).ok)
        assertFalse(rawHeader(newest(folder)).contains("keyGen"))
        // A new code made after this ships starts the ages: generation 1 (unknown keys count as nothing).
        val n3 = b.rotate(folder)
        assertEquals(1L, header(newest(folder)).keyGen)
        val c = Phone("c")
        assertTrue(c.restoreLatest(folder, n3.formatted).ok)
        assertEquals(n3.keyId, c.keyId()); assertEquals(1L, c.gen()); assertEquals(1, c.records())
    }

    // AC2: the reader of the build before P4-17c (frozen copy below) opens a new copy and ignores the age.
    @Serializable private data class OldHeader(val fmt: Int, val env: String, val boxId: String, val keyId: String, val run: Long, val padded: Int)
    @Test fun theOldHeaderReaderIgnoresTheAge() = runBlocking {
        val a = Phone("a"); a.on(); a.engine.putRecord(rec("A"))
        val n2 = a.rotate(MemFolder())
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val bytes = newest(folder)
        assertTrue(rawHeader(bytes).contains("\"keyGen\":2"))
        val old = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }.decodeFromString(OldHeader.serializer(), rawHeader(bytes))
        assertEquals(header(bytes).run, old.run); assertEquals(1, old.fmt)
        // A phone running the old rules (ages off) restores it like any copy and learns no age.
        val b = Phone("b", ages = false)
        val r = b.restoreLatest(folder, n2.formatted)
        assertTrue(r.message, r.ok)
        assertEquals(n2.keyId, b.keyId()); assertEquals(0L, b.gen()); assertEquals(1, b.records())
    }

    // AC3 gap 1: A on generation 2 is given the generation-1 code while B keeps backing up under it: the newest data (B's
    // higher run) is restored, and A keeps generation 2, every time.
    @Test fun gap1AnOldCodeWithNewerRunsRestoresDataButNeverTakesTheCodeBack() = runBlocking {
        val a0 = Phone("a0"); val n1 = a0.on(); a0.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a0.engine.writeCopies(folder, true).ok)
        val n2 = a0.rotate(folder)
        val b = Phone("b")
        assertTrue(b.restoreLatest(folder, n1.formatted, older = true).ok)
        assertEquals(1L, b.gen())
        val a = Phone("a")
        assertTrue(b.engine.writeCopies(folder, true).ok)
        assertTrue(a.restoreLatest(folder, n2.formatted, older = true).ok)
        assertEquals(n2.keyId, a.keyId()); assertEquals(2L, a.gen())
        repeat(3) { i ->
            b.engine.putRecord(rec("B$i"))
            assertTrue(b.engine.writeCopies(folder, true).ok)
            assertTrue(a.engine.writeCopies(folder, true).ok)
            b.engine.putRecord(rec("B$i-late"))
            assertTrue(b.engine.writeCopies(folder, true).ok) // B's copy is the newest run
            val r = a.restoreLatest(folder, n1.formatted)
            assertTrue(r.message, r.ok)
            assertEquals(b.engine.contentHash(), a.engine.contentHash()) // the newest data
            assertEquals(n2.keyId, a.keyId()); assertEquals(2L, a.gen())
            assertTrue(r.message, r.message.contains("keeps using its current recovery code"))
        }
        assertTrue(a.engine.writeCopies(folder, true).ok)
        assertTrue(Phone("d").restoreLatest(folder, n2.formatted).ok)
        // Control (review A F4): the same last step on a phone with the earlier rules (ages off) takes the old code back.
        val a0ff = Phone("aoff", ages = false)
        assertTrue(a0ff.restoreLatest(folder, n2.formatted, older = true).ok)
        assertEquals(n2.keyId, a0ff.keyId())
        b.engine.putRecord(rec("late")); assertTrue(b.engine.writeCopies(folder, true).ok)
        assertTrue(a0ff.restoreLatest(folder, n1.formatted).ok)
        assertEquals(n1.keyId, a0ff.keyId())
    }

    // Review A F1: a planted label with an absurd age (it is read before anything is decrypted) never makes the counter
    // overflow or go down; new codes keep getting real, rising generations.
    @Test fun absurdAgesInLabelsAreIgnored() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val sub = folder.subfolder(BoxEngine.folderName(true), create = true)!!
        listOf(Long.MAX_VALUE to 90L, -5L to 91L).forEach { (g, run) ->
            val fake = BoxContainer.build(BoxContent(listOf(rec("X"))), BoxCrypto.random(32), BoxCrypto.random(60), "test", n1.boxId,
                BoxCrypto.newId(16), run, keyGen = g)
            sub.write(sub.create(BoxContainer.name(n1.boxId, run)).id, fake)
        }
        a.engine.prepareBest(a.engine.candidates(emptyList(), folder, true), n1.formatted, allowOlderKey = true)
        assertEquals(1L, a.maxGen())
        val g2 = a.rotate(folder).keyGen; val g3 = a.rotate(folder).keyGen
        assertEquals(2L, g2); assertEquals(3L, g3); assertEquals(3L, a.maxGen())
        assertEquals(3L, header(newest(folder)).keyGen)
    }

    // AC3 gap 2: a phone on generation 1 whose own runs are higher restores a generation-2 copy with the new code: the new
    // code becomes the one in use (before P4-17c it stayed on the old one).
    @Test fun gap2ATypedNewerCodeBecomesCurrentWhateverTheRuns() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val key1Copy = newest(folder)
        val c = Phone("c")
        assertTrue(c.restoreLatest(folder, n1.formatted).ok)
        val n2 = a.rotate(folder)
        val key2Copy = newest(folder)
        repeat(3) { assertTrue(c.engine.writeCopies(folder, true).ok) } // C's runs are now far past the copy under the new code
        a.engine.prune(folder, emptySet(), true, emptySet())
        val r = c.restoreFile(key2Copy, n2.formatted)
        assertTrue(r.message, r.ok)
        assertEquals(n2.keyId, c.keyId()); assertEquals(2L, c.gen())
        assertTrue(r.message, r.message.contains("Another phone made a newer recovery code"))
        // The same steps with ages off (the earlier rules): the old code stays in use. That was the gap.
        val c0 = Phone("c0", ages = false)
        assertTrue(c0.restoreFile(key1Copy, n1.formatted).ok)
        repeat(3) { assertTrue(c0.engine.writeCopies(folder, true).ok) }
        assertTrue(c0.restoreFile(key2Copy, n2.formatted).ok)
        assertEquals(n1.keyId, c0.keyId())
    }

    // AC3 gap 3: three codes over time: a phone on the second code that is given the third restores it and the third code
    // is in use, without "Make a new recovery code"; a copy under the second code never takes it back.
    @Test fun gap3TheHighestGenerationWinsOverThreeCodes() = runBlocking {
        val a = Phone("a"); a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val n2 = a.rotate(folder)
        val key2Copy = newest(folder)
        val b = Phone("b")
        assertTrue(b.restoreFile(key2Copy, n2.formatted).ok)
        assertEquals(2L, b.gen())
        val n3 = a.rotate(folder)
        val key3Copy = newest(folder)
        repeat(2) { assertTrue(b.engine.writeCopies(folder, true).ok) } // B's runs under code 2 pass the code-3 copy
        val r = b.restoreFile(key3Copy, n3.formatted)
        assertTrue(r.message, r.ok)
        assertEquals(n3.keyId, b.keyId()); assertEquals(3L, b.gen()); assertEquals(3L, b.maxGen())
        // A phone on code 3 restoring B's newer-run copy under code 2: data restored, code 3 stays.
        val a2 = Phone("a2")
        assertTrue(a2.restoreFile(key3Copy, n3.formatted).ok)
        val r2 = a2.restoreLatest(folder, n2.formatted)
        assertTrue(r2.message, r2.ok)
        assertEquals(n3.keyId, a2.keyId())
    }

    // AC5: a rolled-back rotation used its generation up: the next new code never repeats it.
    @Test fun aRolledBackRotationNeverRepeatsItsGeneration() = runBlocking {
        val a = Phone("a"); a.on()
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val lost = a.engine.beginRotation(a.engine.status().boxId!!)
        a.crashAt = "rotate-copy-written"
        runCatching { a.engine.finishRotation(lost, mapOf(4 to lost.groups[4], 5 to lost.groups[5]), folder, true) }
        assertNotNull(a.engine.recoverOnStart())
        assertEquals(1L, a.gen()); assertEquals(2L, a.maxGen())
        a.rotate(folder)
        assertEquals(3L, a.gen())
        assertEquals(3L, header(newest(folder)).keyGen)
    }

    // AC5: two phones that each made a new code from the same generation (a tie) never switch; a lagging phone that made a
    // code is told when another phone's newer code replaces it.
    @Test fun tiesNeverSwitchAndALaggingPhoneIsTold() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val b = Phone("b")
        assertTrue(b.restoreLatest(folder, n1.formatted).ok)
        val nb = b.rotate(folder) // B: generation 2
        val na = a.rotate(folder) // A: also generation 2 (a tie)
        assertEquals(2L, nb.keyGen); assertEquals(2L, na.keyGen)
        val bCopy = copyOfRun(folder, 2).also { assertEquals(nb.keyId, header(it).keyId) }
        val r = a.restoreFile(bCopy, nb.formatted)
        assertTrue(r.message, r.ok && r.message.contains("keeps using its current recovery code"))
        assertEquals(na.keyId, a.keyId())
        // A makes another code (generation 3); B, lagging on its own generation-2 code, restores A's newest with it.
        val na3 = a.rotate(folder)
        assertEquals(3L, na3.keyGen)
        val r2 = b.restoreFile(newest(folder), na3.formatted)
        assertTrue(r2.message, r2.ok && r2.message.contains("Another phone made a newer recovery code"))
        assertEquals(na3.keyId, b.keyId()); assertEquals(3L, b.gen())
    }

    // AC5: a key's generation never changes once learnt: a copy whose header claims another age for a known key never moves
    // the key (the data still restores), and the learnt age stays.
    @Test fun aKnownKeysGenerationIsFixed() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val n2 = a.rotate(folder)
        // B is on code 2 and also knows code 1 as generation 1 (it restored an older copy under it; 1 < 2, no switch).
        val b = Phone("b")
        assertTrue(b.restoreFile(newest(folder), n2.formatted).ok)
        assertTrue(b.restoreFile(copyOfRun(folder, 1), n1.formatted).ok)
        assertEquals(n2.keyId, b.keyId())
        assertEquals(1L, b.engine.keys.read().entry(n1.keyId)!!.keyGen)
        // A copy under code 1 whose header claims generation 9 (only a phone holding that key could make it).
        val odd = BoxContainer.build(BoxContent(listOf(rec("F"))), n1.k, n1.wrapR, "test", n1.boxId, n1.keyId, 50, keyGen = 9)
        val r = b.restoreFile(odd, null)
        assertTrue(r.message, r.ok)
        assertEquals(1, b.records()) // the data restored
        assertEquals(n2.keyId, b.keyId()) // the code in use did not move
        assertEquals(1L, b.engine.keys.read().entry(n1.keyId)!!.keyGen) // the learnt age stayed
    }

    // AC5 + design: every generation in the folder's headers is remembered when a restore reads them, so a new code made
    // here later is newer than all of them.
    @Test fun verifiedHeadersRaiseTheNextGeneration() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val b = Phone("b")
        assertTrue(b.restoreLatest(folder, n1.formatted).ok)
        a.rotate(folder); a.rotate(folder); val n4 = a.rotate(folder) // generation 4 in the folder
        assertEquals("BOX-E44", b.restoreLatest(folder, n1.formatted).code) // nothing changes, and labels that weren't
        assertEquals(1L, b.maxGen()) // opened don't move the counter (ChatGPT closeout F01)
        assertTrue(b.restoreLatest(folder, n4.formatted).ok) // a verified copy does
        assertEquals(4L, b.maxGen()); assertEquals(4L, b.gen())
        val nb = b.rotate(folder)
        assertEquals(5L, nb.keyGen)
    }

    // A new phone learns the copy's generation; a retired code never comes back with ages either.
    @Test fun aNewPhoneLearnsTheAgeAndARetiredCodeNeverReturns() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val n2 = a.rotate(folder)
        val d = Phone("d")
        assertTrue(d.restoreLatest(folder, n2.formatted).ok)
        assertEquals(2L, d.gen()); assertEquals(2L, d.maxGen())
        val r = a.restoreLatest(folder, n1.formatted, older = true)
        assertTrue(r.message, r.ok)
        assertEquals(n2.keyId, a.keyId())
    }

    // ChatGPT closeout F01: an unverified label at the highest accepted age must not use the counter up: the next codes get
    // distinct, rising generations, and the counter never moves on a label nothing decrypted.
    @Test fun f01AnUnverifiedLabelAtTheMaximumNeverExhaustsTheCounter() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val sub = folder.subfolder(BoxEngine.folderName(true), create = true)!!
        val fake = BoxContainer.build(BoxContent(listOf(rec("X"))), BoxCrypto.random(32), BoxCrypto.random(60), "test", n1.boxId,
            BoxCrypto.newId(16), 90, keyGen = BoxEngine.MAX_SANE_KEY_GEN)
        sub.write(sub.create(BoxContainer.name(n1.boxId, 90)).id, fake)
        a.engine.prepareBest(a.engine.candidates(emptyList(), folder, true), n1.formatted, allowOlderKey = true)
        assertEquals(1L, a.maxGen())
        val g2 = a.rotate(folder).keyGen; val g3 = a.rotate(folder).keyGen
        assertEquals(2L, g2); assertEquals(3L, g3)
    }

    // F01 boundary: even a verified copy (made with the key) at the highest accepted age never makes two codes share an age:
    // once the ages are used up, new codes get no age (the earlier rules), never a repeated one.
    @Test fun f01AtTheExactUpperBoundNoAgeIsEverReused() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        val top = BoxContainer.build(BoxContent(listOf(rec("T"))), n1.k, n1.wrapR, "test", n1.boxId, n1.keyId, 40, keyGen = BoxEngine.MAX_SANE_KEY_GEN)
        // The phone's own key restores it: its learnt age stays 1 (fixed), but the counter sees the verified maximum.
        assertTrue(a.restoreFile(top, null).ok)
        assertEquals(BoxEngine.MAX_SANE_KEY_GEN, a.maxGen())
        val ages = listOf(a.rotate(folder).keyGen, a.rotate(folder).keyGen, a.rotate(folder).keyGen)
        assertEquals(listOf(0L, 0L, 0L), ages)
        assertEquals(BoxEngine.MAX_SANE_KEY_GEN, a.maxGen())
    }

    // ChatGPT closeout F02: a phone whose current key was saved without an age (an older build) learns that key's age from the
    // copy it restores; the pending older code must then NOT be adopted over it.
    @Test fun f02APendingOlderCodeIsNeverAdoptedOverACurrentKeyWhoseAgeIsLearntNow() = runBlocking {
        val a = Phone("a"); val n1 = a.on(); a.engine.putRecord(rec("A"))
        val folder = MemFolder()
        assertTrue(a.engine.writeCopies(folder, true).ok)
        val key1Copy = newest(folder)
        val n2 = a.rotate(folder)
        val key2Copy = newest(folder)
        // Phone B, first on an older build (no ages): restores the code-2 copy, so its key list has code 2 with age 0.
        val rows = MemRows(); val root = File(tmp, "b").apply { mkdirs() }; val w = FakeWrapper()
        fun engine(ages: Boolean) = BoxEngine(rows, root, w, "test", clock = { now.incrementAndGet() }, freeBytes = { 10L shl 30 }, keyAges = ages)
        val old = engine(false)
        assertTrue((old.prepare(key2Copy, n2.formatted) as BoxEngine.Prep.Ready).let { old.commit(it.prepared) }.ok)
        assertEquals(0L, old.keys.read().entry(n2.keyId)!!.keyGen)
        rows.meta[BoxEngine.PENDING_KEY] = n1.keyId // an older code recorded as pending by the older build
        // Updated: restoring with the OLD code typed. The newest copy (code 2) opens with the phone's key; code 1 is offered
        // for adoption. Code 2's age (2) is learnt from that verified copy, so code 1 (age 1) must not become current.
        val b = engine(true)
        val r = when (val p = b.prepareBest(b.candidates(emptyList(), folder, true), n1.formatted)) {
            is BoxEngine.Prep.Ready -> b.commit(p.prepared); is BoxEngine.Prep.Failed -> p.result }
        assertTrue(r.message, r.ok)
        assertEquals(n2.keyId, b.status().keyId)
        assertEquals(2L, b.status().keyGen)
        assertFalse(r.message, r.message.contains("now the one in use"))
        assertNotNull(key1Copy)
    }
}
