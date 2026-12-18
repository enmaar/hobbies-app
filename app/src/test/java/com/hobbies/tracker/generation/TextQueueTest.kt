package com.hobbies.tracker.generation

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** P5-PICb2 (D663, D665, D666): the phone's text queue against the in-app mock gateway. Money facts are read from the mock's own records. */
class TextQueueTest {
    private val persist = MockGenGateway.Persist.Memory()
    private val gw = MockGenGateway(persist)
    private var store: TextStore = TextStore.Memory()
    private var history: String? = GenKeys.historyId(1_700_000_000_000L, -42L)
    private var gen: Long? = 0L
    private var clock = 1_000L
    private var crashOnAsk = false
    private var n = 0
    /** What the consumer saved, by request (kind + entitlement + ordinal): idempotent, as the contract asks. */
    private val saved = LinkedHashMap<String, String>()
    private var sinkCalls = 0
    private var sinkSays = true
    private val sink = TextSink { j, body, ours -> sinkCalls++; if (sinkSays && ours()) { saved["${j.kind}/${j.entitlementRef}/${j.ordinal}"] = body; true } else false }

    private inner class Lossy(val inner: GenGateway) : GenGateway by inner {
        var asks = 0
        var cancels = 0
        /** Closeout F07 tests: runs while the gateway is answering a cancel (a restore landing meanwhile). */
        var duringCancel: (() -> Unit)? = null
        override suspend fun cancel(logicalKey: String): Cancelled { cancels++; val r = inner.cancel(logicalKey); duringCancel?.invoke(); return r }
        override suspend fun ask(jobBatch: String): String { asks++; val r = inner.ask(jobBatch); if (crashOnAsk) { crashOnAsk = false; throw IOException("app killed (test)") }; return r }
    }
    private val lossy = Lossy(gw)
    private fun queue() = TextQueue(store, lossy, "com.hobbies.tracker.test", { history }, { gen }, { clock }, { "job_" + "%032x".format(++n) })
    private var q = queue()
    private val ent = "ml:" + "a".repeat(32)
    private fun list(title: String = "The Lantern Road", e: String = ent, route: String = "mock-cardlist") =
        TextRequest("cardlist", e, mapOf("title" to title, "media" to "game"), route)
    private fun added(p: TextQueue.Planned) = (p as TextQueue.Planned.Added).job
    private fun run() = runBlocking { q.runOnce(sink) }
    private fun job(id: String) = runBlocking { q.job(id)!! }

    @Test fun `a planned list is asked once, delivered, saved by the consumer and READY`() = runBlocking {
        val j = added(q.plan(list()))
        assertTrue(q.plan(list()) is TextQueue.Planned.Existing)
        val r = run()
        assertEquals(1, r.asked); assertEquals(1, r.ready)
        val done = job(j.jobId)
        assertEquals(TextState.READY, done.state)
        assertNull(done.body)
        assertEquals(3L, done.spentCents)
        assertEquals(gw.mockCardList(j.brief), saved.values.single())
        assertEquals(1, gw.state.sends); assertEquals(3L, gw.committedNow())
        // Nothing more happens on later passes.
        run(); run()
        assertEquals(1, lossy.asks); assertEquals(1, sinkCalls); assertEquals(1, gw.state.sends)
    }

    @Test fun `paid twice - a crash after the request left asks the same key again and pays once`() = runBlocking {
        val j = added(q.plan(list()))
        crashOnAsk = true
        assertTrue(run().unreachable)
        assertEquals(TextState.DISPATCHED, job(j.jobId).state)
        assertEquals(1, gw.state.sends)
        q = queue()   // the app starts again and reads its file
        assertEquals(1, run().ready)
        assertEquals(1, gw.state.sends); assertEquals(3L, gw.committedNow()); assertEquals(1, saved.size)
    }

    @Test fun `crash mid-save - a received text is offered again until the consumer saved it, never bought again`() = runBlocking {
        val j = added(q.plan(list()))
        sinkSays = false
        val r = run()
        assertEquals(1, r.waiting); assertEquals(TextState.RECEIVED, job(j.jobId).state)
        q = queue()
        run()
        assertEquals(TextState.RECEIVED, job(j.jobId).state)
        sinkSays = true
        assertEquals(1, run().ready)
        assertEquals(3, sinkCalls); assertEquals(1, lossy.asks); assertEquals(1, gw.state.sends); assertEquals(1, saved.size)
        // A sink that throws counts as "not saved".
        val k = added(q.plan(list("Second Title", "ml:" + "b".repeat(32))))
        val angry = TextSink { _, _, _ -> throw IllegalStateException("disk") }
        assertEquals(1, q.runOnce(angry).waiting)
        assertEquals(TextState.RECEIVED, job(k.jobId).state)
        assertEquals(1, run().ready)
        assertEquals(2, gw.state.sends)
    }

    @Test fun `record before send - a queue file that can't be written sends nothing`() = runBlocking {
        val mem = store as TextStore.Memory
        val j = added(q.plan(list()))
        mem.failSaves = 1
        val r = run()
        assertEquals(0, lossy.asks); assertEquals(0, gw.state.sends)
        assertTrue(r.rejected != null)
        assertEquals(TextState.PLANNED, job(j.jobId).state)
        assertEquals(1, run().ready)
    }

    @Test fun `a lost queue file - the same request planned again gets the journal's answer for free`() = runBlocking {
        added(q.plan(list()))
        run()
        store = TextStore.Memory(); q = queue(); saved.clear()
        val again = added(q.plan(list()))
        assertEquals(1, run().ready)
        assertEquals(1, gw.state.sends); assertEquals(3L, gw.committedNow())
        assertEquals(gw.mockCardList(again.brief), saved.values.single())
    }

    @Test fun `a damaged queue file is moved aside and the queue starts empty`() = runBlocking {
        val dir = Files.createTempDirectory("textq").toFile()
        val f = File(dir, "gen-text.json")
        store = TextStore.FileBacked(f); q = queue()
        val j = added(q.plan(list()))
        run()
        q = queue()
        assertEquals(TextState.READY, job(j.jobId).state)
        f.writeText("{ not json")
        q = queue()
        assertTrue(q.jobs().isEmpty())
        assertTrue(File(dir, "gen-text.json.damaged").isFile)
        // An entry that could not have been planned here (a changed route name) is left out, never sent.
        added(q.plan(list()))
        f.writeText(f.readText().replace("mock-cardlist", "BAD ROUTE"))
        q = queue()
        assertTrue(q.jobs().isEmpty())
        assertEquals(0, run().asked)
        dir.deleteRecursively(); Unit
    }

    @Test fun `tries - a billed failure retries at once, a second failure is final, only requeue buys again`() = runBlocking {
        val j = added(q.plan(list()))
        gw.script("bad_output", "charged_failure")
        val r1 = run()
        assertEquals(1, r1.retry)
        assertEquals(2, job(j.jobId).attempt); assertEquals(0L, job(j.jobId).notBefore)
        assertEquals(1, run().failed)
        assertEquals(TextState.FAILED, job(j.jobId).state)
        run(); run()
        assertEquals(2, gw.state.sends); assertEquals(4L, gw.committedNow())
        assertTrue(q.requeue(j.jobId) is TextQueue.Planned.Added)
        assertEquals(1, run().ready)
        assertEquals(3, gw.state.sends)
        assertEquals(2, q.latest("cardlist", ent)!!.ordinal)
        // Asking for the re-queue again answers the job that exists; a delivered job is never re-queued.
        assertTrue(q.requeue(j.jobId) is TextQueue.Planned.Existing)
        assertTrue(q.requeue(q.latest("cardlist", ent)!!.jobId) is TextQueue.Planned.Refused)
    }

    @Test fun `a free refusal costs nothing, waits six hours and stops the pass`() = runBlocking {
        val a = added(q.plan(list()))
        clock += 10
        val b = added(q.plan(list("Second Title", "ml:" + "b".repeat(32))))
        gw.script("free_refusal")
        val r = run()
        assertEquals(1, r.asked); assertEquals(1, r.retry)
        assertEquals(0L, gw.committedNow())
        assertEquals(TextState.PLANNED, job(b.jobId).state)
        val waiting = job(a.jobId)
        assertEquals(TextState.RETRY, waiting.state); assertEquals(2, waiting.attempt)
        assertEquals(clock + TextQueue.WAIT_AFTER_FREE_REFUSAL_MS, waiting.notBefore)
        // The next pass sends the other job; the refused one waits its six hours.
        assertEquals(1, run().ready)
        assertEquals(TextState.RETRY, job(a.jobId).state)
        clock += TextQueue.WAIT_AFTER_FREE_REFUSAL_MS
        assertEquals(1, run().ready)
        assertEquals(TextState.READY, job(a.jobId).state)
        assertEquals(6L, gw.committedNow())
    }

    @Test fun `no answer - the try is held, asked again and never sent again`() = runBlocking {
        val j = added(q.plan(list()))
        gw.script("timeout")
        assertEquals(1, run().uncertain)
        run(); run()
        assertEquals(TextState.NEEDS_REVIEW, job(j.jobId).state)
        assertEquals(1, gw.state.sends); assertEquals(4L, gw.committedNow())
        // A cancel keeps what was booked.
        val c = q.cancel(j.jobId) as TextQueue.CancelResult.Done
        assertTrue(c.sent); assertEquals(TextState.CANCELLED, c.job.state)
        assertEquals(4L, gw.committedNow())
        run()
        assertEquals(1, gw.state.sends)
    }

    @Test fun `a damaged delivered text is never a reason for a new paid try`() = runBlocking {
        val j = added(q.plan(list()))
        gw.script("corrupt_bytes")
        val r = run()
        assertTrue(r.rejected != null); assertEquals(1, r.uncertain)
        run()
        val after = job(j.jobId)
        assertEquals(TextState.NEEDS_REVIEW, after.state); assertEquals(1, after.attempt)
        assertEquals(1, gw.state.sends); assertTrue(saved.isEmpty())
        // Review B-F1: it does not block the jobs behind it, and after three unreadable answers it ends (never a paid try).
        val behind = added(q.plan(list("Second Title", "ml:" + "b".repeat(32))))
        val third = run()
        assertEquals(1, third.failed); assertEquals(1, third.ready)
        assertEquals(TextState.FAILED, job(j.jobId).state); assertEquals(1, job(j.jobId).attempt)
        assertEquals(TextState.READY, job(behind.jobId).state)
        run()
        assertEquals(2, gw.state.sends)
        // Only the owner's re-queue asks again (a new ordinal, its own money).
        assertTrue(q.requeue(j.jobId) is TextQueue.Planned.Added)
    }

    @Test fun `a request the gateway refuses as malformed ends that job only - the pass goes on (review B-F1)`() = runBlocking {
        // A brief the recipe would refuse is never planned.
        assertTrue(q.plan(list("x".repeat(201))) is TextQueue.Planned.Refused)
        assertTrue(q.plan(TextRequest("cardlist", ent, mapOf("title" to "A", "media" to "podcast"), "mock-cardlist")) is TextQueue.Planned.Refused)
        assertTrue(q.plan(TextRequest("cardlist", ent, mapOf("title" to "A", "media" to "game", "extra" to "x"), "mock-cardlist")) is TextQueue.Planned.Refused)
        // A gateway with other rules than this build's refuses the first job's request whole.
        var refuseNext = true
        val strict = object : GenGateway by gw {
            override suspend fun ask(jobBatch: String): String { if (refuseNext) { refuseNext = false; throw RefusedBatchException("refused (test)") }; return gw.ask(jobBatch) }
        }
        val q2 = TextQueue(store, strict, "com.hobbies.tracker.test", { history }, { gen }, { clock }, { "job_" + "%032x".format(++n) })
        val a = added(q2.plan(list()))
        clock += 10
        val b = added(q2.plan(list("Second Title", "ml:" + "b".repeat(32))))
        val r = q2.runOnce(sink)
        assertEquals(1, r.failed); assertEquals(1, r.ready); assertFalse(r.unreachable)
        assertEquals(TextState.FAILED, q2.job(a.jobId)!!.state); assertEquals(TextState.READY, q2.job(b.jobId)!!.state)
        assertEquals(1, gw.state.sends)
        // A text brief on the wrong text route is a final refusal on the mock, as on the real gateway (review B-F9).
        val wrong = added(q2.plan(TextRequest("cardlist", "ml:" + "c".repeat(32), mapOf("title" to "Third", "media" to "game"), "mock-cardcheck")))
        assertEquals(1, q2.runOnce(sink).failed)
        assertEquals(MockGenGateway.WRONG_KIND, q2.job(wrong.jobId)!!.reason)
        assertEquals(1, gw.state.sends)
    }

    @Test fun `a damaged server copy of a delivered text is final - never a paid second try by itself (review B-F2)`() = runBlocking {
        val j = added(q.plan(list()))
        run()
        gw.damageCopy(job(j.jobId).sha256!!)
        q.redeliver(j.jobId)
        assertEquals(1, run().failed)
        val after = job(j.jobId)
        assertEquals(TextState.FAILED, after.state); assertEquals(1, after.attempt); assertEquals(MockGenGateway.DAMAGED, after.reason)
        run(); run()
        assertEquals(1, gw.state.sends); assertEquals(3L, gw.committedNow())
        // A new phone (no queue file) asks the same key: the same final answer, still one send.
        store = TextStore.Memory(); q = queue()
        val again = added(q.plan(list()))
        run(); run()
        assertEquals(TextState.FAILED, job(again.jobId).state); assertEquals(1, job(again.jobId).attempt)
        assertEquals(1, gw.state.sends)
        // Defence on the phone too: a gateway that answers "failed try" for a text this job already received never starts try 2.
        val k = added(q.plan(list("Second Title", "ml:" + "b".repeat(32))))
        run()
        var failNext = true
        val odd = object : GenGateway by gw {
            override suspend fun ask(jobBatch: String): String {
                if (!failNext) return gw.ask(jobBatch)
                failNext = false
                val b = with(GenWire) { TextWire.parseJobBatch(jobBatch).okOrNull()!! }.jobs.single().job
                return TextWire.resultBatch(listOf(TextWire.Result(GenResult(b.jobId, b.logicalKey, GenAnswer.FAILED_OUTPUT, "the stored text is damaged", true, null, null, null), null)))
            }
        }
        val q2 = TextQueue(store, odd, "com.hobbies.tracker.test", { history }, { gen }, { clock }, { "job_" + "%032x".format(++n) })
        q2.redeliver(k.jobId)
        assertEquals(1, q2.runOnce(sink).failed)
        assertEquals(1, q2.job(k.jobId)!!.attempt)
        q2.runOnce(sink)
        assertEquals(2, gw.state.sends)
    }

    @Test fun `a clock set back never ends the wait after a free refusal early (review B-F4)`() = runBlocking {
        val a = added(q.plan(list()))
        gw.script("free_refusal", "free_refusal")
        run()
        clock -= 1
        assertEquals(0, run().asked)
        clock -= 10 * TextQueue.WAIT_AFTER_FREE_REFUSAL_MS
        assertEquals(0, run().asked)
        assertEquals(clock + TextQueue.WAIT_AFTER_FREE_REFUSAL_MS, job(a.jobId).notBefore)
        assertEquals(1, gw.state.sends)
        clock += TextQueue.WAIT_AFTER_FREE_REFUSAL_MS
        assertEquals(1, run().asked)
        assertEquals(2, gw.state.sends)
    }

    @Test fun `a new ordinal only through requeue, after the one before it failed or was cancelled (review B-F5)`() = runBlocking {
        assertTrue(q.plan(list().copy(ordinal = 2)) is TextQueue.Planned.Refused)
        val j = added(q.plan(list()))
        assertTrue(q.plan(list().copy(ordinal = 2)) is TextQueue.Planned.Refused)
        run()
        assertTrue(q.plan(list().copy(ordinal = 2)) is TextQueue.Planned.Refused)
        assertTrue(q.requeue(j.jobId) is TextQueue.Planned.Refused)
        assertEquals(1, q.jobs().size); assertEquals(1, gw.state.sends)
    }

    @Test fun `a changed queue file - another title is never asked, a changed kept text is never handed over (review B-F6)`() = runBlocking {
        val mem = store as TextStore.Memory
        val j = added(q.plan(list()))
        mem.jobs = mem.jobs.map { it.copy(fields = it.fields + ("title" to "Another Title")) }
        q = queue()
        assertTrue(q.jobs().isEmpty())
        assertEquals(0, run().asked); assertEquals(0, gw.state.sends)
        // A received text changed in the file is dropped and asked again (free), not given to the consumer.
        val k = added(q.plan(list()))
        sinkSays = false
        run()
        assertEquals(TextState.RECEIVED, job(k.jobId).state)
        mem.jobs = mem.jobs.map { it.copy(body = it.body!!.replace("Mock figure 1", "Mock figure X")) }
        q = queue(); sinkSays = true
        val r = run()
        assertEquals(1, r.ready)
        assertEquals(gw.mockCardList(k.brief), saved.values.single())
        assertEquals(1, gw.state.sends)
        assertNotEquals(j.jobId, k.jobId)
    }

    @Test fun `a restore that lands while the consumer saves keeps the text for the next pass (review B-F7)`() = runBlocking {
        val j = added(q.plan(list()))
        val racing = TextSink { _, _, _ -> gen = 1L; true }
        assertEquals(1, q.runOnce(racing).waiting)
        assertEquals(TextState.RECEIVED, job(j.jobId).state)
        assertEquals(1, run().ready)
        assertEquals(1, gw.state.sends)
    }

    @Test fun `a text in hand survives another save being loaded (review B-F10)`() = runBlocking {
        val mine = history
        val j = added(q.plan(list()))
        sinkSays = false
        run()
        history = GenKeys.historyId(1L, 2L)
        sinkSays = true
        assertEquals(1, run().stale)
        assertTrue(saved.isEmpty())
        history = mine
        assertTrue(q.plan(list()) is TextQueue.Planned.Existing)
        assertEquals(TextState.RECEIVED, job(j.jobId).state)
        assertEquals(1, run().ready)
        assertEquals(1, saved.size); assertEquals(1, gw.state.sends); assertEquals(1, lossy.asks)
    }

    @Test fun `reads never wait for a running pass (review B-F3) and no text of a job shows in its string form`() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = object : GenGateway by gw {
            override suspend fun ask(jobBatch: String): String { entered.complete(Unit); gate.await(); return gw.ask(jobBatch) }
        }
        val q2 = TextQueue(store, slow, "com.hobbies.tracker.test", { history }, { gen }, { clock }, { "job_" + "%032x".format(++n) })
        val j = added(q2.plan(list("Zzyzx Quillon Saga")))
        val pass = launch(kotlinx.coroutines.Dispatchers.Default) { q2.runOnce(sink) }
        entered.await()
        val seen = kotlinx.coroutines.withTimeoutOrNull(2_000) { Triple(q2.jobs(), q2.job(j.jobId), q2.latest("cardlist", ent)) }
        assertEquals(TextState.DISPATCHED, seen!!.second!!.state)
        assertEquals(j.jobId, seen.third!!.jobId)
        gate.complete(Unit); pass.join()
        assertEquals(TextState.READY, q2.job(j.jobId)!!.state)
        for (text in listOf(j.toString(), j.brief.toString(), list("Zzyzx Quillon Saga").toString(), GenText("a".repeat(64), 5, TextWire.MIME, "Zzyzx", null, null, 1).toString())) {
            assertFalse(text.contains("Zzyzx"))
        }
    }

    @Test fun `redeliver - a text the consumer lost comes again for free, and a gone copy is final`() = runBlocking {
        val j = added(q.plan(list()))
        run()
        saved.clear()
        assertTrue(q.redeliver(j.jobId) is TextQueue.Planned.Existing)
        assertEquals(1, run().ready)
        assertEquals(1, saved.size); assertEquals(1, gw.state.sends); assertEquals(3L, gw.committedNow())
        // The server copy is past its 30 days.
        gw.forgetCopy(job(j.jobId).sha256!!)
        q.redeliver(j.jobId)
        assertEquals(1, run().failed)
        val gone = job(j.jobId)
        assertEquals(TextState.FAILED, gone.state); assertEquals(GoneException.GONE, gone.reason)
        run()
        assertEquals(1, gw.state.sends)
        // Only a delivered text is asked again.
        assertTrue(q.redeliver(j.jobId) is TextQueue.Planned.Refused)
    }

    @Test fun `plan - one entitlement never buys two questions, private and malformed requests never become jobs`() = runBlocking {
        added(q.plan(list()))
        assertTrue(q.plan(list("Another Title")) is TextQueue.Planned.Refused)
        assertTrue(q.plan(list(route = "mock-cardcheck")) is TextQueue.Planned.Refused)
        assertTrue(q.plan(list().copy(privacy = GenPrivacy.PRIVATE)) is TextQueue.Planned.Refused)
        assertTrue(q.plan(list(e = "the-lantern-road")) is TextQueue.Planned.Refused)
        assertTrue(q.plan(list(e = "ml:xyz")) is TextQueue.Planned.Refused)
        assertTrue(q.plan(list("a\u0000b", "ml:" + "c".repeat(32))) is TextQueue.Planned.Refused)
        history = null
        assertTrue(q.plan(list("Third", "ml:" + "d".repeat(32))) is TextQueue.Planned.Refused)
        assertEquals(1, q.jobs().size)
        assertEquals(0, gw.state.sends)
    }

    @Test fun `another save history - never sent, revived when its own save is back, and a restore stops the pass`() = runBlocking {
        val mine = history
        val j = added(q.plan(list()))
        history = GenKeys.historyId(1L, 2L)
        assertEquals(1, run().stale)
        assertEquals(0, gw.state.sends)
        // The other save plans the same title: its own job, its own key.
        val other = added(q.plan(list()))
        assertNotEquals(j.logicalKey, other.logicalKey)
        history = mine
        assertTrue(q.plan(list()) is TextQueue.Planned.Existing)
        assertEquals(TextState.PLANNED, job(j.jobId).state)
        // While a restore runs nothing is asked; a restore during the pass means the consumer saves nothing.
        gen = null
        assertEquals(0, run().asked)
        gen = 0L
        val restoring = TextSink { _, _, ours -> gen = 1L; ours() }
        assertEquals(1, q.runOnce(restoring).waiting)
        assertEquals(TextState.RECEIVED, job(j.jobId).state)
        assertEquals(1, run().ready)
        assertEquals(1, gw.state.sends)
    }

    @Test fun `cancel - a job that never left is cancelled without the gateway, a delivered one is kept`() = runBlocking {
        val j = added(q.plan(list()))
        val c = q.cancel(j.jobId) as TextQueue.CancelResult.Done
        assertFalse(c.sent)
        assertEquals(0, lossy.asks)
        assertTrue(q.cancel(j.jobId) is TextQueue.CancelResult.Refused)
        val k = added(q.plan(list("Second Title", "ml:" + "b".repeat(32))))
        sinkSays = false
        run()
        assertTrue(q.cancel(k.jobId) is TextQueue.CancelResult.Refused)
        gw.setUnreachable(true)
        val m = added(q.plan(list("Third Title", "ml:" + "c".repeat(32))))
        assertTrue(run().unreachable)
        assertTrue(q.cancel(m.jobId) is TextQueue.CancelResult.Refused)
        assertEquals(TextState.DISPATCHED, job(m.jobId).state)
    }

    @Test fun `the second check reads only the gateway's own draft of the same title`() = runBlocking {
        val a = added(q.plan(list()))
        run()
        val draft = job(a.jobId)
        fun check(title: String, key: String, sha: String, e: String) =
            TextRequest("cardcheck", e, mapOf("title" to title, "media" to "game", "draftKey" to key, "draftSha" to sha), "mock-cardcheck")
        val c = added(q.plan(check("The Lantern Road", draft.logicalKey, draft.sha256!!, "mc:" + "1".repeat(32))))
        assertEquals(1, run().ready)
        assertEquals(gw.mockCardCheck(c.brief, saved.values.first()), saved.values.last())
        assertEquals(2, gw.state.sends)
        // Another title's check, or another checksum, is refused for good before anything is booked.
        val wrongTitle = added(q.plan(check("Another Title", draft.logicalKey, draft.sha256!!, "mc:" + "2".repeat(32))))
        val wrongSha = added(q.plan(check("The Lantern Road", draft.logicalKey, "0".repeat(64), "mc:" + "3".repeat(32))))
        assertEquals(2, run().failed)
        assertEquals(MockGenGateway.NO_DRAFT, job(wrongTitle.jobId).reason); assertEquals(TextState.FAILED, job(wrongSha.jobId).state)
        assertEquals(2, gw.state.sends); assertEquals(6L, gw.committedNow())
    }

    @Test fun `the mock gateway - one new text per request, the cap, and no mixing with pictures`() = runBlocking {
        val h = history!!
        fun tj(id: Int, title: String) = TextJob("job_" + "%032x".format(id), "cardlist", mapOf("title" to title, "media" to "game"), "ml:" + "%032x".format(id), h, "mock-cardlist")
        val two = listOf(tj(1, "One"), tj(2, "Two")).map { TextWire.Job(it.money(), it.brief) }
        val asked = two.associate { it.job.jobId to it.job.logicalKey }
        val r = with(GenWire) { TextWire.parseResults(gw.ask(TextWire.jobBatch("com.hobbies.tracker.test", h, two)), asked).okOrNull()!! }
        assertEquals(listOf(GenAnswer.DELIVERED, GenAnswer.DEFERRED), r.map { it.base.answer })
        assertEquals(MockGenGateway.ONE_TEXT, r[1].base.reason)
        assertEquals(1, gw.state.sends)
        // A v1 (picture) job on a text route or on a text try is refused, never answered as a picture and never booked.
        val asPicture = two[0].job
        val v1 = with(GenWire) { GenWire.parseResults(gw.ask(GenWire.jobBatch("com.hobbies.tracker.test", h, listOf(asPicture))), mapOf(asPicture.jobId to asPicture.logicalKey)).okOrNull()!! }
        assertEquals(GenAnswer.REFUSED, v1[0].answer); assertEquals(MockGenGateway.WRONG_KIND, v1[0].reason)
        // A text job on a picture route is refused too.
        val onPicture = tj(3, "Three").copy(route = "mock-card").let { TextWire.Job(it.money(), it.brief) }
        val r3 = with(GenWire) { TextWire.parseResults(gw.ask(TextWire.jobBatch("com.hobbies.tracker.test", h, listOf(onPicture))), mapOf(onPicture.job.jobId to onPicture.job.logicalKey)).okOrNull()!! }
        assertEquals(GenAnswer.REFUSED, r3[0].base.answer)
        assertEquals(1, gw.state.sends)
        // A text is never acked: its server copy stays.
        assertFalse(gw.ack(two[0].job.logicalKey, r[0].text!!.sha256))
        // The month's cap: a job that does not fit waits.
        gw.setCeiling(100)
        val late = added(q.plan(list("Late Title", "ml:" + "e".repeat(32))))
        assertEquals(1, run().deferred)
        assertEquals(TextState.DEFERRED, job(late.jobId).state)
        // A brief the recipe does not know (a 201-character title): the phone never writes it (closeout F08: the same
        // recipe check on both sides), and a batch carrying one anyway is refused whole by the gateway: nothing is booked.
        val long = tj(4, "x".repeat(201)).let { TextWire.Job(it.money(), it.brief) }
        assertTrue(runCatching { TextWire.jobBatch("com.hobbies.tracker.test", h, listOf(long)) }.exceptionOrNull() is IllegalArgumentException)
        val ok4 = tj(4, "x".repeat(200)).let { TextWire.Job(it.money(), it.brief) }
        val forced = TextWire.jobBatch("com.hobbies.tracker.test", h, listOf(ok4)).replace("x".repeat(200), "x".repeat(201))
        assertTrue(runCatching { gw.ask(forced) }.exceptionOrNull() is IOException)
        assertEquals(1, gw.state.sends)
    }

    @Test fun `privacy - no reason or state text ever repeats a brief value`() = runBlocking {
        val title = "Zzyzx Quillon Saga"
        val a = added(q.plan(list(title)))
        gw.script("free_refusal", "timeout")
        run(); clock += TextQueue.WAIT_AFTER_FREE_REFUSAL_MS; run()
        q.cancel(a.jobId)
        val b = added(q.plan(list(title, "ml:" + "f".repeat(32))))
        gw.script("bad_output", "bad_output")
        run(); run()
        assertTrue(q.plan(list("Other $title")) is TextQueue.Planned.Refused)
        for (j in q.jobs()) {
            assertFalse(j.reason.orEmpty().contains("Zzyzx")); assertFalse(j.logicalKey.contains("Zzyzx")); assertFalse(j.entitlementRef.contains("Zzyzx"))
        }
        assertFalse((q.plan(list("Other $title")) as TextQueue.Planned.Refused).reason.contains("Zzyzx"))
        assertFalse(persist.text!!.contains("Zzyzx"))
        assertEquals(TextState.FAILED, job(b.jobId).state)
    }

    // ------------------------------------------------------------------------------------- ChatGPT closeout (8.3)

    /** Replaces one stored entry (as a damaged or edited file would), keeping its old seal. */
    private fun corrupt(jobId: String, f: (TextJob) -> TextJob) {
        val m = store as TextStore.Memory
        m.jobs = m.jobs.map { if (it.jobId == jobId) f(it) else it }
        q = queue()
    }

    @Test fun `closeout F05 - a valid-looking change to any spending field or the state leaves the entry out, and it never sends`() = runBlocking {
        val base = added(q.plan(list()))
        val variants: List<Pair<String, (TextJob) -> TextJob>> = listOf(
            "ordinal" to { j -> j.copy(ordinal = 2) },
            "entitlement" to { j -> j.copy(entitlementRef = "ml:" + "b".repeat(32)) },
            "history" to { j -> j.copy(history = GenKeys.historyId(1_700_000_000_001L, 7L)) },
            "attempt" to { j -> j.copy(attempt = 2) },
            "route" to { j -> j.copy(route = "mock-cardcheck") },
            "createdAt" to { j -> j.copy(createdAt = j.createdAt + 1) },
            "charged" to { j -> j.copy(charged = true) },
            "seal" to { j -> j.copy(seal = "0".repeat(64)) },
            "no seal" to { j -> j.copy(seal = "") },
        )
        val clean = (store as TextStore.Memory).jobs
        for ((what, f) in variants) {
            (store as TextStore.Memory).jobs = clean
            corrupt(base.jobId, f)
            assertTrue(what, q.jobs().isEmpty())
            assertEquals(what, 0, run().asked)
            assertEquals(what, 0, gw.state.sends)
        }
        // A cancelled (never sent) job edited back to PLANNED: the owner's cancel is never undone into a purchase.
        (store as TextStore.Memory).jobs = clean; q = queue()
        assertTrue(q.cancel(base.jobId) is TextQueue.CancelResult.Done)
        corrupt(base.jobId) { it.copy(state = TextState.PLANNED) }
        assertTrue(q.jobs().isEmpty()); assertEquals(0, run().asked); assertEquals(0, gw.state.sends)
        // States that can't go together are left out even with a fresh seal.
        for (bad in listOf(base.copy(state = TextState.RECEIVED), base.copy(state = TextState.READY), base.copy(state = TextState.DISPATCHED, sent = false),
            base.copy(state = TextState.PLANNED, body = "{}"), base.copy(sha256 = "not a checksum"))) {
            assertFalse(bad.toString(), TextQueue.valid(TextQueue.sealed(bad)))
        }
        assertTrue(TextQueue.valid(TextQueue.sealed(base)))
    }

    @Test fun `closeout F05 - a job id or a request that appears twice is left out entirely`() = runBlocking {
        val a = added(q.plan(list()))
        val m = store as TextStore.Memory
        m.jobs = m.jobs + m.jobs.single()
        q = queue()
        assertTrue(q.jobs().isEmpty()); assertEquals(0, run().asked)
        m.jobs = listOf(TextQueue.sealed(a), TextQueue.sealed(a.copy(jobId = "job_" + "f".repeat(32))))
        q = queue()
        assertTrue(q.jobs().isEmpty()); assertEquals(0, run().asked); assertEquals(0, gw.state.sends)
    }

    @Test fun `closeout F05 - the file is read entry by entry, never coerced - an unknown state, a wrong type or a missing seal drops only that entry`() = runBlocking {
        val dir = Files.createTempDirectory("textq5").toFile()
        val f = File(dir, "gen-text.json")
        store = TextStore.FileBacked(f); q = queue()
        val a = added(q.plan(list("Alpha Road")))
        val b = added(q.plan(list("Beta Road", "ml:" + "c".repeat(32))))
        val text = f.readText()
        assertTrue(text.contains("\"seal\""))
        q = queue(); assertEquals(2, q.jobs().size)
        // An unknown state (a newer build's) is no longer turned into a dispatchable one: that entry is left out.
        f.writeText(text.replaceFirst("\"state\":\"PLANNED\"", "\"state\":\"SOME_NEW_STATE\""))
        q = queue(); assertEquals(listOf(b.jobId), q.jobs().map { it.jobId })
        // A wrong type in one entry.
        f.writeText(text.replaceFirst("\"ordinal\":1", "\"ordinal\":\"x\""))
        q = queue(); assertEquals(listOf(b.jobId), q.jobs().map { it.jobId })
        // A missing seal.
        f.writeText(text.replaceFirst(Regex("\"seal\":\"[0-9a-f]{64}\""), "\"seal\":\"\""))
        q = queue(); assertEquals(listOf(b.jobId), q.jobs().map { it.jobId })
        assertEquals(1, run().asked); assertEquals(1, gw.state.sends)
        assertNotEquals(a.jobId, b.jobId)
        dir.deleteRecursively(); Unit
    }

    @Test fun `closeout F06 - the caller's map is copied and frozen, the kept map can't be changed, the key never moves`() = runBlocking {
        val fields = linkedMapOf("title" to "The Lantern Road", "media" to "game")
        val j = added(q.plan(TextRequest("cardlist", ent, fields, "mock-cardlist")))
        val key = j.logicalKey
        fields["title"] = "Another Title"
        fields["media"] = "anime"
        assertEquals("The Lantern Road", job(j.jobId).fields["title"])
        assertEquals(key, job(j.jobId).logicalKey)
        @Suppress("UNCHECKED_CAST")
        assertTrue(runCatching { (job(j.jobId).fields as MutableMap<String, String>)["title"] = "Changed" }.exceptionOrNull() is UnsupportedOperationException)
        assertTrue(runCatching { (q.jobs().single().fields as MutableMap<String, String>).clear() }.exceptionOrNull() is UnsupportedOperationException)
        // The same through a loaded file (the decoder's own maps are frozen too).
        val dir = Files.createTempDirectory("textq6").toFile()
        store = TextStore.FileBacked(File(dir, "gen-text.json")); q = queue()
        val k = added(q.plan(list()))
        q = queue()
        assertTrue(runCatching { (job(k.jobId).fields as MutableMap<String, String>)["title"] = "Changed" }.exceptionOrNull() is UnsupportedOperationException)
        assertEquals(1, run().ready)
        assertEquals(gw.mockCardList(TextBrief("cardlist", mapOf("title" to "The Lantern Road", "media" to "game"))), saved.values.single())
        dir.deleteRecursively(); Unit
    }

    @Test fun `closeout F07 - cancel only for the loaded save, never during a restore, and nothing is written when the save changes meanwhile`() = runBlocking {
        val j = added(q.plan(list()))
        gw.script("timeout")
        run()   // sent, no answer: the try is held (NEEDS_REVIEW, sent) and a cancel asks the gateway
        assertTrue(job(j.jobId).sent); assertEquals(TextState.NEEDS_REVIEW, job(j.jobId).state)
        val mine = history
        // Another save is loaded: refused, the gateway is not asked.
        history = GenKeys.historyId(1_700_000_000_001L, 7L)
        assertTrue(q.cancel(j.jobId) is TextQueue.CancelResult.Refused)
        assertEquals(0, lossy.cancels)
        // A restore is running: refused.
        history = mine; gen = null
        assertTrue(q.cancel(j.jobId) is TextQueue.CancelResult.Refused)
        assertEquals(0, lossy.cancels)
        gen = 0L
        // A restore lands while the gateway answers the cancel: nothing is written for the save that is gone.
        val before = job(j.jobId)
        lossy.duringCancel = { gen = 1L }
        assertTrue(q.cancel(j.jobId) is TextQueue.CancelResult.Refused)
        assertEquals(1, lossy.cancels)
        assertEquals(before.state, job(j.jobId).state)
        lossy.duringCancel = null
        // Its own save's next pass reads the journal's answer for the same key: cancelled, nothing sent again.
        gen = 0L
        run()
        assertEquals(TextState.CANCELLED, job(j.jobId).state)
        assertEquals(1, gw.state.sends)
    }
}
