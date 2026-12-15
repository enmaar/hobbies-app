package com.hobbies.tracker.generation

import com.hobbies.tracker.pictures.AssetSource
import com.hobbies.tracker.pictures.AssetVersion
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.ImageHeader
import com.hobbies.tracker.pictures.MemoryLibraryStore
import com.hobbies.tracker.pictures.PictureLibrary
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.Inflater

/** P4-13a (D154): the phone's generation queue against the in-app mock gateway and the real picture library code. */
class GenQueueTest {
    private lateinit var dir: File
    private lateinit var libStore: MemoryLibraryStore
    private lateinit var lib: PictureLibrary
    private lateinit var jobs: MemoryJobStore
    private lateinit var persist: MockGenGateway.Persist.Memory
    private lateinit var gw: MockGenGateway
    private lateinit var q: GenQueue
    private var history: String? = GenKeys.historyId(1_700_000_000_000L, -42L)
    private var clock = 1_000L
    /** The restore generation the library and the queue see (null while a restore runs). */
    private var gen: Long? = 0L
    private val extra = HashMap<String, ByteArray>()
    private var crashOnAsk = false

    /** A gateway wrapper that can "crash" the phone right after the request went out (the answer is lost). */
    private inner class Lossy(val inner: GenGateway) : GenGateway by inner {
        override suspend fun ask(jobBatch: String): String { val r = inner.ask(jobBatch); if (crashOnAsk) { crashOnAsk = false; throw IOException("app killed (test)") }; return r }
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Before fun setUp() {
        dir = Files.createTempDirectory("genq").toFile()
        libStore = MemoryLibraryStore()
        persist = MockGenGateway.Persist.Memory()
        gw = MockGenGateway(persist)
        lib = PictureLibrary(dir, libStore, source = { ref ->
            when {
                ref.startsWith("gen:") -> AssetSource { gw.open(it.removePrefix("gen:")) }
                ref.startsWith("xx:") -> AssetSource { ByteArrayInputStream(extra.getValue(it.removePrefix("xx:"))) }
                else -> null
            }
        }, freeBytes = { 10L shl 30 }, generation = { gen }, now = { clock })
        jobs = MemoryJobStore()
        q = queue()
    }
    @After fun tearDown() { dir.deleteRecursively() }

    private var n = 0
    private fun queue(g: GenGateway = Lossy(gw)) = GenQueue(jobs, g, lib, "com.hobbies.tracker.test", { history }, now = { ++clock },
        newJobId = { "job_" + "%032x".format(++n) })

    private fun req(cat: String = "hero", target: String = "lab.$cat", route: String = "mock-$cat", ordinal: Int = 1, privacy: GenPrivacy = GenPrivacy.ORDINARY) =
        GenRequest(cat, target, "ent_test:$target", route = route, ordinal = ordinal, privacy = privacy)

    private fun job(target: String) = runBlocking { jobs.all().filter { it.targetAsset == target }.maxBy { it.ordinal * 10 + it.attempt } }

    @Test fun `a planned hero picture ends READY in the library, owned by its entitlement and its job, with a receipt`() = runBlocking {
        assertTrue(q.plan(req()) is GenQueue.Planned.Added)
        val r = q.runOnce()
        assertEquals(1, r.asked); assertEquals(1, r.ready)
        val j = job("lab.hero")
        assertEquals(GenState.READY, j.state)
        assertEquals(1, j.storedVersion)
        assertNotNull(j.receipt); assertTrue(j.charged)
        val v = libStore.rows.getValue("lab.hero@1")
        assertEquals(DownloadState.READY, v.state)
        assertEquals(setOf("ent_test:lab.hero", j.jobId), v.refs)
        assertEquals("gen:" + v.sha256, v.source)
        assertEquals(j.intent, v.jobRef)
        assertEquals(v.sha256, sha(lib.blobFile(v.sha256).readBytes()))
        // Asking again: nothing new is sent, nothing changes.
        q.runOnce()
        assertEquals(1, gw.state.sends)
    }

    @Test fun `planning is idempotent and a PRIVATE request never becomes a job`() = runBlocking {
        val a = q.plan(req()) as GenQueue.Planned.Added
        val b = q.plan(req()) as GenQueue.Planned.Existing
        assertEquals(a.job.jobId, b.job.jobId)
        assertEquals(1, jobs.rows.size)
        assertTrue(q.plan(req(target = "lab.secret", privacy = GenPrivacy.PRIVATE)) is GenQueue.Planned.Refused)
        assertEquals(1, jobs.rows.size)
        history = null
        assertTrue(q.plan(req(target = "lab.other")) is GenQueue.Planned.Refused)
    }

    @Test fun `priority hero, then boss victories, then companion evolutions, a full month defers the rest, nothing dropped`() = runBlocking {
        gw.setCeiling(110)   // usable 10 cents: two mock pictures (5 cents worst case each)
        q.plan(req("companion")); q.plan(req("boss")); q.plan(req("hero")); q.plan(req("card"))
        val r = q.runOnce()
        assertEquals(4, r.asked); assertEquals(2, r.ready); assertEquals(2, r.deferred)
        val order = gw.state.records.entries.sortedBy { it.value.seq }.map { it.key.split(':')[1] }
        assertEquals(listOf("hero", "boss"), order)
        assertEquals(GenState.DEFERRED_BUDGET, job("lab.companion").state)
        assertEquals(GenState.DEFERRED_BUDGET, job("lab.card").state)
        gw.setCeiling(1000)
        val r2 = q.runOnce()
        assertEquals(2, r2.ready)
        assertEquals(listOf("hero", "boss", "companion", "card"), gw.state.records.entries.sortedBy { it.value.seq }.map { it.key.split(':')[1] })
    }

    @Test fun `record before send - a crash after the request went out asks again and never sends twice`() = runBlocking {
        q.plan(req())
        crashOnAsk = true
        val r = q.runOnce()
        assertTrue(r.unreachable)
        assertEquals(GenState.DISPATCHED, job("lab.hero").state)
        assertEquals(1, gw.state.sends)
        // The app restarts: a new queue over the same stores.
        val again = queue().runOnce()
        assertEquals(1, again.ready)
        assertEquals(1, gw.state.sends)
    }

    @Test fun `an unreachable gateway keeps the jobs DISPATCHED (asked again later), nothing booked`() = runBlocking {
        q.plan(req())
        gw.setUnreachable(true)
        assertTrue(q.runOnce().unreachable)
        assertEquals(GenState.DISPATCHED, job("lab.hero").state)
        assertEquals(0, gw.state.sends)
        gw.setUnreachable(false)
        assertEquals(1, q.runOnce().ready)
    }

    @Test fun `a damaged try is retried once under its own key, a second failure needs the owner's re-queue`() = runBlocking {
        gw.script("bad_output", "charged_failure")
        q.plan(req())
        assertEquals(1, q.runOnce().retry)
        val t2 = job("lab.hero")
        assertEquals(GenState.RETRYABLE_FAILURE, t2.state); assertEquals(2, t2.attempt)
        assertTrue(t2.logicalKey.endsWith(":t2#1"))
        assertEquals(1, q.runOnce().failed)
        assertEquals(GenState.PERMANENT_FAILURE, job("lab.hero").state)
        assertEquals(2, gw.state.sends)
        assertEquals(0, q.runOnce().asked)   // nothing more is asked by itself
        val rq = q.requeue(job("lab.hero").jobId) as GenQueue.Planned.Added
        assertEquals(2, rq.job.ordinal); assertEquals(1, rq.job.attempt)
        assertEquals(1, q.runOnce().ready)
        assertEquals(3, gw.state.sends)
    }

    @Test fun `no answer - held (NEEDS_REVIEW), asked again without resending, a cancel keeps the booked money`() = runBlocking {
        gw.script("timeout")
        q.plan(req())
        assertEquals(1, q.runOnce().uncertain)
        repeat(2) { q.runOnce() }
        assertEquals(1, gw.state.sends)
        assertEquals(GenState.NEEDS_REVIEW, job("lab.hero").state)
        val held = gw.state.committed
        assertTrue(held > 0)
        val c = q.cancel(job("lab.hero").jobId) as GenQueue.CancelResult.Done
        assertTrue(c.sent)
        assertEquals(GenState.CANCELLED_UNRELEASED, job("lab.hero").state)
        assertEquals(held, gw.state.committed)
        // A planned job that was never asked is cancelled with nothing sent.
        q.plan(req("boss"))
        val c2 = q.cancel(job("lab.boss").jobId) as GenQueue.CancelResult.Done
        assertFalse(c2.sent)
        // A delivered job can't be cancelled.
        q.plan(req("companion")); q.runOnce()
        assertTrue(q.cancel(job("lab.companion").jobId) is GenQueue.CancelResult.Refused)
    }

    @Test fun `outage - an approved fallback serves a new job, the queue never names a provider`() = runBlocking {
        gw.setDown("mock-provider", true)
        q.plan(req()); q.plan(req("boss"))
        val r = q.runOnce()
        assertEquals(1, r.ready); assertEquals(1, r.offline)
        assertEquals("mock-provider-b", job("lab.hero").asset!!.provider)
        assertEquals(GenState.OFFLINE_WAIT, job("lab.boss").state)
        gw.setDown("mock-provider", false)
        assertEquals(1, q.runOnce().ready)
    }

    @Test fun `A-L6 - a target version that already holds other bytes is stored as the next version, with its owners`() = runBlocking {
        val other = MockPng.of("someone else's picture")
        extra[sha(other)] = other
        lib.register(AssetVersion("lab.hero", 1, "hero", sha(other), other.size.toLong(), "image/png", 64, 64, "xx:" + sha(other), createdAt = 1, refs = setOf("ent_other")))
        q.plan(req())
        assertEquals(1, q.runOnce().ready)
        val j = job("lab.hero")
        assertEquals(2, j.storedVersion)
        assertEquals(setOf("ent_other"), libStore.rows.getValue("lab.hero@1").refs)   // the old one untouched
        assertEquals(setOf("ent_test:lab.hero", j.jobId), libStore.rows.getValue("lab.hero@2").refs)
    }

    @Test fun `delivered but damaged bytes - the library refuses them, after its last try the job moves to try 2, which delivers`() = runBlocking {
        gw.script("corrupt_bytes")
        q.plan(req())
        val r = q.runOnce()
        assertEquals(1, r.stored)
        assertEquals(GenState.STORED, job("lab.hero").state)
        assertTrue(libStore.rows.getValue("lab.hero@1").state != DownloadState.READY)
        assertTrue(lib.blobs.listFiles().isNullOrEmpty())
        // Review B-F2: the library gives up on those bytes (FAILED) -> a failed try, never a job stuck in STORED.
        var guard = 0
        while (job("lab.hero").state == GenState.STORED && guard++ < 5) q.runOnce()
        // The pass that sees the library give up moves the job to try 2 and asks for it in the same pass.
        assertEquals(DownloadState.FAILED, libStore.rows.getValue("lab.hero@1").state)
        assertEquals(2, job("lab.hero").attempt)
        assertEquals(GenState.READY, job("lab.hero").state)
        assertTrue(job("lab.hero").logicalKey.endsWith(":t2#1"))
        assertEquals(2, job("lab.hero").storedVersion)   // v1 keeps the refused bytes (never replaced): A-L6 next version
        assertEquals(2, gw.state.sends)
    }

    @Test fun `review B-F1 - an exact restore that removed the picture rows - the queue stores them again, nothing sent`() = runBlocking {
        q.plan(req()); q.plan(req("boss"))
        assertEquals(2, q.runOnce().ready)
        libStore.replaceAllForRestore(emptyList())   // the restored save's library had none of them
        val r = q.runOnce()
        assertEquals(2, r.reattached); assertEquals(2, r.ready)
        for (t in listOf("lab.hero", "lab.boss")) {
            val j = job(t)
            assertEquals(GenState.READY, j.state)
            val v = libStore.rows.getValue("$t@1")
            assertEquals(DownloadState.READY, v.state)
            assertEquals(setOf("ent_test:$t", j.jobId), v.refs)
        }
        assertEquals(2, gw.state.sends)
        assertEquals(0, q.runOnce().reattached)   // attached: nothing more to do
    }

    @Test fun `review B-F1 - a restored older library holds other bytes at that version - the next version, owned, nothing sent`() = runBlocking {
        q.plan(req()); q.runOnce()
        val other = MockPng.of("an older restored picture")
        extra[sha(other)] = other
        libStore.replaceAllForRestore(listOf(AssetVersion("lab.hero", 1, "hero", sha(other), other.size.toLong(), "image/png", 64, 64,
            "xx:" + sha(other), createdAt = 1, refs = setOf("ent_other"))))
        assertEquals(1, q.runOnce().reattached)
        val j = job("lab.hero")
        assertEquals(GenState.READY, j.state); assertEquals(2, j.storedVersion)
        assertEquals(setOf("ent_other"), libStore.rows.getValue("lab.hero@1").refs)
        assertEquals(setOf("ent_test:lab.hero", j.jobId), libStore.rows.getValue("lab.hero@2").refs)
        assertEquals(1, gw.state.sends)
    }

    @Test fun `review B-F3 - no hero (no save history) changes nothing and asks nothing`() = runBlocking {
        q.plan(req()); gw.script("corrupt_bytes"); q.plan(req("boss"))
        q.runOnce()
        val before = jobs.all().associate { it.jobId to it.state }
        history = null
        assertEquals(GenQueue.Run(), q.runOnce())
        assertEquals(before, jobs.all().associate { it.jobId to it.state })
        assertTrue(q.plan(req("companion")) is GenQueue.Planned.Refused)
    }

    @Test fun `review A-F2 and A-F1 - the gateway never pays try 2 while try 1 is held, and a late picture is try 1's result`() = runBlocking {
        gw.script("timeout")
        q.plan(req())
        assertEquals(1, q.runOnce().uncertain)
        val t1 = job("lab.hero")
        val t2 = t1.copy(attempt = 2)
        val asked = GenWire.parseResults(gw.ask(GenWire.jobBatch("com.hobbies.tracker.test", history!!, listOf(t2))), mapOf(t2.jobId to t2.logicalKey))
        assertEquals(GenAnswer.UNCERTAIN, with(GenWire) { asked.okOrNull()!! }.single().answer)
        assertEquals(1, gw.state.sends)
        // The picture arrived late; the reconciler settles the try with it: delivered, never sent again.
        assertTrue(gw.settleHeld(t1.logicalKey, withPicture = true))
        assertEquals(1, q.runOnce().ready)
        assertEquals(GenState.READY, job("lab.hero").state)
        val again = GenWire.parseResults(gw.ask(GenWire.jobBatch("com.hobbies.tracker.test", history!!, listOf(t2))), mapOf(t2.jobId to t2.logicalKey))
        assertEquals(GenAnswer.DELIVERED, with(GenWire) { again.okOrNull()!! }.single().answer)
        assertEquals(1, gw.state.sends)
    }

    @Test fun `review B-F7 - cancelling a job on its second try says the first try stays in the journal`() = runBlocking {
        gw.script("bad_output")
        q.plan(req())
        q.runOnce()
        gw.setDown("mock-provider", true); gw.setDown("mock-provider-b", true)
        q.runOnce()   // try 2 waits for the provider
        val c = q.cancel(job("lab.hero").jobId) as GenQueue.CancelResult.Done
        assertTrue(c.sent)
        assertEquals("cancelled; the earlier try stays in the journal", job("lab.hero").reason)
    }

    @Test fun `another save history - its jobs are never sent (STALE), and come back when planned in their own history`() = runBlocking {
        q.plan(req())
        val h0 = history
        history = GenKeys.historyId(1_800_000_000_000L, 7L)
        assertEquals(1, q.runOnce().stale)
        assertEquals(GenState.STALE_DEPENDENCY, job("lab.hero").state)
        assertEquals(0, gw.state.sends)
        history = h0
        assertTrue(q.plan(req()) is GenQueue.Planned.Existing)
        assertEquals(GenState.PLANNED, job("lab.hero").state)
        assertEquals(1, q.runOnce().ready)
    }

    @Test fun `a restored save re-plans the same request on a new phone - same key, the gateway's answer, nothing paid twice`() = runBlocking {
        q.plan(req()); q.runOnce()
        val key = job("lab.hero").logicalKey
        // New phone: empty queue and library, same save history, same gateway (journal).
        val dir2 = Files.createTempDirectory("genq2").toFile()
        try {
            val lib2 = PictureLibrary(dir2, MemoryLibraryStore(), source = { AssetSource { gw.open(it.removePrefix("gen:")) } }, freeBytes = { 10L shl 30 })
            val q2 = GenQueue(MemoryJobStore(), gw, lib2, "com.hobbies.tracker.test", { history }, newJobId = { "job_" + "f".repeat(32) })
            q2.plan(req())
            assertEquals(key, q2.jobs().single().logicalKey)
            assertEquals(1, q2.runOnce().ready)
            assertEquals(1, gw.state.sends)
        } finally { dir2.deleteRecursively() }
    }

    @Test fun `the mock gateway keeps its promises after a restart (state persisted)`() = runBlocking {
        q.plan(req()); q.runOnce()
        val gw2 = MockGenGateway(persist)
        assertEquals(1, gw2.state.sends)
        val again = GenWire.parseResults(gw2.ask(GenWire.jobBatch("com.hobbies.tracker.test", history!!, listOf(job("lab.hero")))),
            mapOf(job("lab.hero").jobId to job("lab.hero").logicalKey)).let { with(GenWire) { it.okOrNull()!! } }
        assertEquals(GenAnswer.DELIVERED, again.single().answer)
        assertEquals(1, gw2.state.sends)
    }

    @Test fun `the mock picture is the gateway's picture - a 64 x 64 PNG of the seed's colour`() {
        val b = MockPng.of("seed-1")
        assertEquals(ImageHeader.Info("image/png", 64, 64), ImageHeader.read(b.copyOf(64)))
        // IDAT starts after the 8-byte signature and the 25-byte IHDR chunk.
        val len = ((b[33].toInt() and 0xff) shl 24) or ((b[34].toInt() and 0xff) shl 16) or ((b[35].toInt() and 0xff) shl 8) or (b[36].toInt() and 0xff)
        val raw = ByteArray(64 * (1 + 64 * 3))
        Inflater().run { setInput(b, 41, len); assertEquals(raw.size, inflate(raw)); end() }
        val col = MessageDigest.getInstance("SHA-256").digest("seed-1".toByteArray())
        for (y in 0 until 64) { assertEquals(0, raw[y * 193].toInt()); for (x in 0 until 64) for (k in 0 until 3) assertEquals(col[k], raw[y * 193 + 1 + x * 3 + k]) }
    }

    @Test fun `safe metadata - no status text or event names a target, an entitlement or a key`() = runBlocking {
        gw.script("bad_output", "timeout")
        q.plan(req(target = "lab.secret-boss-name", cat = "boss", route = "mock-boss"))
        q.plan(req(target = "lab.hero-name"))
        q.plan(req(target = "lab.private-thing", privacy = GenPrivacy.PRIVATE))
        gw.setCeiling(105)
        repeat(3) { q.runOnce() }
        gw.setCeiling(1000); gw.setDown("mock-provider", true); q.plan(req("companion", target = "lab.pet-name")); q.runOnce()
        val texts = jobs.rows.values.mapNotNull { it.reason } + jobs.events.map { it.third }
        assertTrue(texts.isNotEmpty())
        for (t in texts) for (bad in listOf("secret-boss-name", "hero-name", "private-thing", "pet-name", "ent_test", "gen:")) {
            assertFalse("'$t' leaks '$bad'", t.contains(bad))
        }
    }

    @Test fun `history ids are derived on the phone and pinned against the gateway side's hash`() {
        assertEquals("h56a8b3acd828409b015698e8", GenKeys.historyId(1_700_000_000_000L, -42L))
        assertNull(GenRules.safeText(null))
        assertEquals("a b", GenRules.safeText("a\nb"))
        assertFalse(GenRules.safeText("key sk-abcdefghijklmnop here")!!.contains("sk-abc"))
    }

    // ------------------------------------------------------------------------------------------ external review closeout (7.6)

    private val historyA = GenKeys.historyId(1_700_000_000_000L, -42L)
    private val historyB = GenKeys.historyId(1_700_000_999_000L, 7L)

    /** An exact restore of another save: the guard's generation goes up, the hero (history) and the library rows change. */
    private suspend fun restoreTo(h: String?, rows: List<AssetVersion>) { gen = (gen ?: 0L) + 1; history = h; libStore.replaceAllForRestore(rows) }

    @Test fun `closeout F04 - a restore of another save during the gateway wait - save A's picture never becomes READY in save B`() = runBlocking {
        val restoring = object : GenGateway by gw {
            override suspend fun ask(jobBatch: String): String { val r = gw.ask(jobBatch); restoreTo(historyB, emptyList()); return r }
        }
        val qa = queue(restoring)
        qa.plan(req())
        qa.runOnce()
        val j = job("lab.hero")
        assertTrue("not READY in save B: ${j.state}", j.state != GenState.READY && j.state != GenState.STORED)
        assertTrue("save B's library holds none of A's refs", libStore.rows.values.none { j.jobId in it.refs || "ent_test:lab.hero" in it.refs })
        assertNotNull("its result is kept (quarantined), not lost", j.asset)
        assertTrue("its charge is kept", j.charged)
        // Save A comes back (same history): the kept result is stored again without another paid request.
        restoreTo(historyA, emptyList())
        q.plan(req())
        q.runOnce()
        assertEquals(GenState.READY, job("lab.hero").state)
        assertEquals(DownloadState.READY, libStore.rows.getValue("lab.hero@1").state)
        assertEquals(1, gw.state.sends)
    }

    @Test fun `closeout F04 - a restore between registration and download - the picture is quarantined, not attached to save B`() = runBlocking {
        var armed = true
        val racing = object : com.hobbies.tracker.pictures.LibraryStore by libStore {
            override suspend fun insert(v: AssetVersion) {
                libStore.insert(v)
                if (armed) { armed = false; gen = (gen ?: 0L) + 1; history = historyB; libStore.replaceAllForRestore(emptyList()) }
            }
        }
        val lib2 = PictureLibrary(dir, racing, source = { ref -> if (ref.startsWith("gen:")) AssetSource { gw.open(it.removePrefix("gen:")) } else null },
            freeBytes = { 10L shl 30 }, generation = { gen }, now = { clock })
        val q2 = GenQueue(jobs, Lossy(gw), lib2, "com.hobbies.tracker.test", { history }, now = { ++clock }, newJobId = { "job_" + "%032x".format(++n) })
        q2.plan(req())
        q2.runOnce()
        val j = job("lab.hero")
        assertTrue("not READY: ${j.state}", j.state != GenState.READY)
        assertTrue("save B's library holds none of A's refs", libStore.rows.values.none { j.jobId in it.refs || "ent_test:lab.hero" in it.refs })
        q2.runOnce()
        assertTrue("still not attached to save B", libStore.rows.values.none { j.jobId in it.refs })
        assertEquals(1, gw.state.sends)
    }

    @Test fun `closeout F05 - a restored PENDING row with the same picture - repaired to READY with both owners, nothing sent`() = runBlocking {
        q.plan(req())
        assertEquals(1, q.runOnce().ready)
        val row = libStore.rows.getValue("lab.hero@1")
        libStore.replaceAllForRestore(listOf(row.copy(state = DownloadState.QUEUED, verifiedAt = null, refs = setOf("ent_test:lab.hero"))))
        q.runOnce()
        val j = job("lab.hero")
        assertEquals(GenState.READY, j.state)
        val v = libStore.rows.getValue("lab.hero@1")
        assertEquals(DownloadState.READY, v.state)
        assertEquals(setOf("ent_test:lab.hero", j.jobId), v.refs)
        assertNotNull(lib.openReady("lab.hero", 1))
        assertEquals(1, gw.state.sends)
    }

    @Test fun `closeout F05 - versions 1 to 50 hold other pictures - repeated runs reach free version 51, nothing replaced`() = runBlocking {
        for (v in 1..50) {
            val other = MockPng.of("other $v"); extra[sha(other)] = other
            lib.register(AssetVersion("lab.hero", v, "hero", sha(other), other.size.toLong(), "image/png", 64, 64, "xx:" + sha(other), createdAt = 1, refs = setOf("ent_other")))
        }
        q.plan(req())
        repeat(3) { q.runOnce() }
        val j = job("lab.hero")
        assertEquals(GenState.READY, j.state)
        assertEquals(51, j.storedVersion)
        for (v in 1..50) assertEquals(setOf("ent_other"), libStore.rows.getValue("lab.hero@$v").refs)
        assertEquals(1, gw.state.sends)
    }

    @Test fun `closeout F06 - 501 due jobs go out in bounded batches, by priority, and none stays DISPATCHED`() = runBlocking {
        gw.setCeiling(2000)
        for (k in 1..500) q.plan(req("card", target = "lab.card$k", route = "mock-card"))
        q.plan(req("hero"))
        val r = q.runOnce()
        assertEquals(501, r.asked)
        assertTrue(jobs.all().none { it.state == GenState.DISPATCHED || it.state == GenState.PLANNED })
        assertEquals(GenState.READY, job("lab.hero").state)
        assertEquals("hero", gw.state.records.entries.minBy { it.value.seq }.key.split(':')[1])
    }

    @Test fun `verification B-3 - a restore between registration and download, save B has its own row there - not READY on B's row`() = runBlocking {
        val other = MockPng.of("save B's own picture"); extra[sha(other)] = other
        val bRow = AssetVersion("lab.hero", 1, "hero", sha(other), other.size.toLong(), "image/png", 64, 64, "xx:" + sha(other), createdAt = 1, refs = setOf("ent_b"))
        var armed = true
        val racing = object : com.hobbies.tracker.pictures.LibraryStore by libStore {
            override suspend fun insert(v: AssetVersion) {
                libStore.insert(v)
                if (armed) { armed = false; gen = (gen ?: 0L) + 1; history = historyB; libStore.replaceAllForRestore(listOf(bRow)) }
            }
        }
        val lib2 = PictureLibrary(dir, racing, source = { ref ->
            when {
                ref.startsWith("gen:") -> AssetSource { gw.open(it.removePrefix("gen:")) }
                ref.startsWith("xx:") -> AssetSource { ByteArrayInputStream(extra.getValue(it.removePrefix("xx:"))) }
                else -> null
            }
        }, freeBytes = { 10L shl 30 }, generation = { gen }, now = { clock })
        val q2 = GenQueue(jobs, Lossy(gw), lib2, "com.hobbies.tracker.test", { history }, now = { ++clock }, newJobId = { "job_" + "%032x".format(++n) })
        q2.plan(req())
        q2.runOnce()
        val j = job("lab.hero")
        assertTrue("save A's job is not READY on save B's row: ${j.state}", j.state != GenState.READY)
        assertEquals(setOf("ent_b"), libStore.rows.getValue("lab.hero@1").refs)
        assertEquals(DownloadState.QUEUED, libStore.rows.getValue("lab.hero@1").state)
    }

    @Test fun `verification B-4 - a quarantined result that went STALE in save B comes back in save A without a new paid request`() = runBlocking {
        val restoring = object : GenGateway by gw {
            override suspend fun ask(jobBatch: String): String { val r = gw.ask(jobBatch); restoreTo(historyB, emptyList()); return r }
        }
        queue(restoring).let { it.plan(req()); it.runOnce() }
        q.runOnce()                                                     // a pass in save B: the job is another save's
        assertEquals(GenState.STALE_DEPENDENCY, job("lab.hero").state)
        assertTrue(job("lab.hero").charged)
        restoreTo(historyA, emptyList())
        assertTrue(q.plan(req()) is GenQueue.Planned.Existing)         // planned again in its own save: revived
        q.runOnce()
        assertEquals(GenState.READY, job("lab.hero").state)
        assertEquals(1, gw.state.sends)
    }

    // ---- P5-PICa: ack after a backup copy, repair from the backup, never a paid try from missing bytes, in-app raise ----

    private val backed = HashSet<String>()
    private val acks = AckStore.Memory()
    private var repairs = 0
    /** Closeout F02: whether the (test) backup folder holds an exact copy right now. */
    private var copyEvidence = true
    private var repairWith: (suspend (String, Int) -> Boolean?) = { _, _ -> false }
    private fun picQueue() = GenQueue(jobs, Lossy(gw), lib, "com.hobbies.tracker.test", { history }, now = { ++clock },
        newJobId = { "job_" + "%032x".format(++n) }, backedUp = { it in backed }, acks = acks,
        repair = { a, v, _ -> repairs++; repairWith(a, v) }, backupCopy = { sha, _ -> sha in backed && copyEvidence })

    @Test fun `P5-PIC ack goes only after READY and a backup copy, the server copy then goes, asking again never re-sends`() = runBlocking {
        val q = picQueue()
        q.plan(req()); q.runOnce()
        val j = job("lab.hero"); assertEquals(GenState.READY, j.state)
        val sha = j.asset!!.sha256
        assertEquals(0, q.runOnce().acked)                     // READY, but not yet in any backup: the server copy stays
        assertTrue(persist.blobs.containsKey(sha))
        backed += sha
        assertEquals(1, q.runOnce().acked)
        assertFalse(persist.blobs.containsKey(sha))             // gone from the server
        assertTrue(acks.has(j.logicalKey))
        assertEquals(0, q.runOnce().acked)                     // once
        assertEquals(1, gw.state.sends)
    }

    @Test fun `P5-PIC a picture lost on the phone after the ack comes back from the backup copy, with no paid try`() = runBlocking {
        val q = picQueue()
        q.plan(req()); q.runOnce()
        val j = job("lab.hero"); val sha = j.asset!!.sha256
        val bytes = persist.blobs.getValue(sha).copyOf()
        backed += sha; q.runOnce()
        // The phone loses the file (the row turns BROKEN at the next check).
        File(dir, "blobs/$sha").delete(); lib.recover()
        repairWith = { a, v -> lib.adopt(com.hobbies.tracker.pictures.PictureEntry.of(lib.row(a, v)!!)) { ByteArrayInputStream(bytes) }; lib.fetch(a, v) is com.hobbies.tracker.pictures.Fetched.Ready }
        q.runOnce()
        assertEquals(1, repairs)
        assertEquals(GenState.READY, job("lab.hero").state)
        assertEquals(DownloadState.READY, lib.row(j.targetAsset, j.storedVersion!!)!!.state)
        assertEquals(1, gw.state.sends)                         // nothing bought again
    }

    @Test fun `P5-PIC with no copy anywhere the picture is reported lost, never bought again by itself`() = runBlocking {
        val q = picQueue()
        q.plan(req()); q.runOnce()
        val j = job("lab.hero"); val sha = j.asset!!.sha256
        backed += sha; q.runOnce()
        File(dir, "blobs/$sha").delete(); lib.recover()
        repeat(3) { q.runOnce() }
        val lost = job("lab.hero")
        assertEquals(GenState.PERMANENT_FAILURE, lost.state); assertEquals(GenQueue.LOST, lost.reason)
        assertEquals(1, lost.attempt)                           // no second try was started
        assertEquals(1, gw.state.sends)
        val line = Workshop.view(jobs.all(), history).lines.single()
        assertEquals(Workshop.LOST_TEXT, line.status); assertTrue(line.canTryAgain)   // only the owner's Try again buys it again
    }

    @Test fun `review B-2 a backup folder that can't be read now keeps the job waiting, never lost, and it is repaired later`() = runBlocking {
        val q = picQueue()
        q.plan(req()); q.runOnce()
        val j = job("lab.hero"); val sha = j.asset!!.sha256
        val bytes = persist.blobs.getValue(sha).copyOf()
        backed += sha; q.runOnce()
        File(dir, "blobs/$sha").delete(); lib.recover()
        repairWith = { _, _ -> null }                           // Drive offline
        repeat(2) { q.runOnce() }
        assertEquals(GenState.STORED, job("lab.hero").state)
        assertTrue(repairs >= 2)                                // tried again on each pass
        repairWith = { a, v -> lib.adopt(com.hobbies.tracker.pictures.PictureEntry.of(lib.row(a, v)!!)) { ByteArrayInputStream(bytes) }; lib.fetch(a, v) is com.hobbies.tracker.pictures.Fetched.Ready }
        q.runOnce()
        assertEquals(GenState.READY, job("lab.hero").state)
        assertEquals(1, gw.state.sends)
    }

    @Test fun `P5-PIC a full month waits, the raise question appears, stale, other-month and too big taps are refused, a tap lets it go`() = runBlocking {
        var t = java.time.ZonedDateTime.of(2026, 12, 15, 20, 0, 0, 0, java.time.ZoneId.of("Europe/Brussels")).toInstant().toEpochMilli()
        val g = MockGenGateway(persist, now = { t })
        val q = GenQueue(jobs, g, lib, "com.hobbies.tracker.test", { history }, now = { t }, newJobId = { "job_" + "%032x".format(++n) })
        g.setCeiling(150)   // a small month, so a few 4-cent mock pictures fill it (usable: 150 - the 100 margin)
        repeat(18) { i -> q.plan(req(target = "lab.p$i", cat = "boss")) }
        q.runOnce()
        val waiting = jobs.all().count { it.state == GenState.DEFERRED_BUDGET }
        assertTrue(waiting > 0)
        val b = q.budget()!!
        // The month counts as full only at its cap minus the margin; a picture waiting for the budget asks too (Workshop.askRaise).
        assertTrue(Workshop.askRaise(b, Workshop.view(jobs.all(), history)))
        assertEquals(listOf(1200L, 1500L, 2000L), b.offers)
        assertNull(Workshop.budgetNote(b))   // under EUR 8: no notice line
        assertEquals("This month's pictures: €8.40 of €10 used.", Workshop.budgetNote(GenBudget("2026-12", true, 1000, 840, 60, notice8 = true)))
        assertFalse(Workshop.askRaise(GenBudget("2026-12", true, 2000, 1990, 0, askRaise = true, offers = emptyList()), Workshop.view(jobs.all(), history)))
        // Review B-3: December's waiting pictures on 1 January (a fresh month with room) never ask for a raise.
        assertFalse(Workshop.askRaise(GenBudget("2027-01", true, 1000, 0, 900, offers = listOf(1200L, 1500L, 2000L)), Workshop.view(jobs.all(), history)))
        assertTrue(g.raise(2500, b.month, t) is GenRaise.Refused)
        assertTrue(g.raise(1500, b.month, t - 11 * 60_000) is GenRaise.Refused)
        assertTrue(g.raise(1500, "2027-01", t) is GenRaise.Refused)
        // Shown at bedtime on the 31st, tapped on the 1st: asks again.
        val shownMonth = b.month; t = java.time.ZonedDateTime.of(2027, 1, 1, 0, 5, 0, 0, java.time.ZoneId.of("Europe/Brussels")).toInstant().toEpochMilli()
        assertTrue(q.raise(1500, shownMonth) is GenRaise.Refused)
        t = java.time.ZonedDateTime.of(2026, 12, 15, 20, 1, 0, 0, java.time.ZoneId.of("Europe/Brussels")).toInstant().toEpochMilli()
        val r = q.raise(2000, shownMonth)
        assertTrue(r is GenRaise.Raised); assertEquals(2000L, (r as GenRaise.Raised).budget!!.ceilingCents)
        assertTrue(q.raise(1500, shownMonth) is GenRaise.Refused)    // lower than the cap: no raise
        q.runOnce()
        assertTrue(jobs.all().count { it.state == GenState.DEFERRED_BUDGET } < waiting)
    }

    // ---- P5-PICa ChatGPT closeout (7.4): failing-first regressions F01, F02, F05 ----

    private fun copyFolder(sha: String, bytes: ByteArray) = com.hobbies.tracker.pictures.MemFolder().also { it.docs["c1"] = sha to bytes }

    @Test fun `closeout F01 - an older save restored after the ack gets its picture back from the backup folder, nothing bought`() = runBlocking {
        val q = picQueue()
        q.plan(req()); q.runOnce()
        val j = job("lab.hero"); val sha = j.asset!!.sha256
        val bytes = File(dir, "blobs/$sha").let { if (it.isFile) it.readBytes() else persist.blobs.getValue(sha).copyOf() }
        val folder = copyFolder(sha, bytes)
        repairWith = { a, v -> com.hobbies.tracker.backup.PictureRepair.one(lib, a, v, folder) }
        backed += sha; q.runOnce()
        assertTrue(acks.has(j.logicalKey)); assertFalse(persist.blobs.containsKey(sha))   // the server copy is gone
        // An older save comes back: its library has no row and no file for this picture.
        gen = (gen ?: 0L) + 1; lib.replaceForRestore(emptyList()); File(dir, "blobs/$sha").delete()
        repeat(2) { q.runOnce() }
        assertEquals(GenState.READY, job("lab.hero").state)
        assertEquals(DownloadState.READY, lib.row(j.targetAsset, job("lab.hero").storedVersion!!)!!.state)
        assertEquals(1, gw.state.sends)                         // never bought again
    }

    @Test fun `closeout F01 - with no copy anywhere it is LOST, and only the owner's Try again buys it again, under a new key`() = runBlocking {
        val q = picQueue()
        q.plan(req()); q.runOnce()
        val j = job("lab.hero"); val sha = j.asset!!.sha256
        backed += sha; q.runOnce()
        gen = (gen ?: 0L) + 1; lib.replaceForRestore(emptyList()); File(dir, "blobs/$sha").delete()
        repeat(3) { q.runOnce() }
        val lost = job("lab.hero")
        assertEquals(GenState.PERMANENT_FAILURE, lost.state); assertEquals(1, gw.state.sends)
        val again = q.requeue(lost.jobId)
        assertTrue(again is GenQueue.Planned.Added)
        val nj = (again as GenQueue.Planned.Added).job
        assertTrue(nj.logicalKey != lost.logicalKey)
        q.runOnce()
        assertEquals(2, gw.state.sends)                         // the one explicit repurchase
    }

    @Test fun `closeout F02 - no ack while the phone's own file is missing or damaged, even with a READY row and a backup mark`() = runBlocking {
        val q = picQueue()
        q.plan(req()); q.runOnce()
        val j = job("lab.hero"); val sha = j.asset!!.sha256
        backed += sha
        File(dir, "blobs/$sha").writeBytes(byteArrayOf(1, 2, 3))   // damaged on disk; the row still says READY
        assertEquals(0, q.runOnce().acked)
        assertTrue(persist.blobs.containsKey(sha))
        File(dir, "blobs/$sha").delete()
        assertEquals(0, q.runOnce().acked)
        assertTrue(persist.blobs.containsKey(sha))
    }

    private fun brussels(y: Int, m: Int, d: Int, h: Int = 20) = java.time.ZonedDateTime.of(y, m, d, h, 0, 0, 0, java.time.ZoneId.of("Europe/Brussels")).toInstant().toEpochMilli()

    @Test fun `closeout F05 - a new month starts at the standing cap again (EUR 20 back to EUR 10) with nothing spent`() = runBlocking {
        var t = brussels(2026, 12, 31, 23)
        val g = MockGenGateway(persist, now = { t })
        assertTrue(g.raise(2000, g.month(), t) is GenRaise.Raised)
        assertEquals(2000L, g.budget().ceilingCents)
        t = brussels(2027, 1, 1, 0)
        val b = g.budget()
        assertEquals("2027-01", b.month); assertEquals(1000L, b.ceilingCents); assertEquals(0L, b.committedCents)
    }

    @Test fun `closeout F05 - a picture that waited for December's budget goes out in January under its ORIGINAL key`() = runBlocking {
        var t = brussels(2026, 12, 20)
        val g = MockGenGateway(persist, now = { t })
        val q = GenQueue(jobs, g, lib, "com.hobbies.tracker.test", { history }, now = { t }, newJobId = { "job_" + "%032x".format(++n) })
        g.setCeiling(150)
        repeat(18) { i -> q.plan(req(target = "lab.p$i", cat = "boss")) }
        q.runOnce()
        val waiting = jobs.all().filter { it.state == GenState.DEFERRED_BUDGET }
        assertTrue(waiting.isNotEmpty())
        val key = waiting.first().logicalKey; val target = waiting.first().targetAsset
        t = brussels(2027, 1, 2)
        q.runOnce()
        val after = jobs.all().single { it.logicalKey == key }
        assertEquals(GenState.READY, after.state)
        assertEquals(1, jobs.all().count { it.targetAsset == target })   // no new job, no new key
    }

    @Test fun `closeout F02 - no ack without an exact copy in the backup folder right now, even with an old backup mark`() = runBlocking {
        val q = picQueue()
        q.plan(req()); q.runOnce()
        val sha = job("lab.hero").asset!!.sha256
        backed += sha; copyEvidence = false                    // marked once, but the folder copy is gone or damaged now
        assertEquals(0, q.runOnce().acked); assertTrue(persist.blobs.containsKey(sha))
        copyEvidence = true
        assertEquals(1, q.runOnce().acked); assertFalse(persist.blobs.containsKey(sha))
    }

    @Test fun `closeout F06 - the read-out says what is not final yet, and a failed refresh never shows another month`() = runBlocking {
        assertEquals("This month's pictures: €8.40 of €10 used (€0.40 of it still being settled).",
            Workshop.budgetNote(GenBudget("2026-12", true, 1000, 840, 60, notice8 = true, spentCents = 800, heldCents = 40)))
        var t = brussels(2026, 12, 31, 23)
        val g = MockGenGateway(persist, now = { t })
        val down = object : GenGateway by g { override suspend fun refreshBudget(): GenBudget? = throw IOException("offline") }
        val q2 = GenQueue(jobs, down, lib, "com.hobbies.tracker.test", { history }, now = { t }, newJobId = { "job_" + "%032x".format(++n) })
        val dec = g.budget()
        assertEquals("2026-12", q2.refreshBudget()!!.month)     // offline, same month: the last read-out stays
        t = brussels(2027, 1, 1, 1)
        val stale = object : GenGateway by g { override fun budget(): GenBudget = dec; override suspend fun refreshBudget(): GenBudget? = throw IOException("offline") }
        val q3 = GenQueue(jobs, stale, lib, "com.hobbies.tracker.test", { history }, now = { t }, newJobId = { "job_" + "%032x".format(++n) })
        assertNull(q3.refreshBudget())                          // December's numbers are never shown in January
    }
}
