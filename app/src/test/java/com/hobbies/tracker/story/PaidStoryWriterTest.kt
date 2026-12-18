package com.hobbies.tracker.story

import com.hobbies.tracker.generation.GenKeys
import com.hobbies.tracker.generation.MockGenGateway
import com.hobbies.tracker.generation.TextJob
import com.hobbies.tracker.generation.TextQueue
import com.hobbies.tracker.generation.TextSink
import com.hobbies.tracker.generation.TextState
import com.hobbies.tracker.generation.TextStore
import com.hobbies.tracker.generation.TextWire
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * P6-01b (D695-D699): the queued story writer on the free in-app mock gateway. D598's binding (one node = one stable key on
 * any phone), D696's order (queue job before the ticket, send only with an open ticket, in-flight from the queue,
 * delivered jobs re-read, never bought again), and the validator still deciding what is stored. Synthetic data only.
 */
class PaidStoryWriterTest {
    @get:Rule val tmp = TemporaryFolder()

    private val t0 = 1_800_000_000_000L
    private val day = 86_400_000L
    private var n = 0
    private fun mint(kind: String) = kind + "_" + "5d" + "%030x".format(++n)
    private val titles = listOf(9001L, 9002L, 9003L)
    private val history = GenKeys.historyId(t0, 7L)
    private val gw = MockGenGateway(MockGenGateway.Persist.Memory())
    private var jobN = 0
    private fun queue(store: TextStore = TextStore.Memory(), prefix: String = "aa") =
        TextQueue(store, gw, "com.hobbies.tracker.test", { history }, { 0L }, { t0 }, { "job_" + prefix + "%030x".format(++jobN) })
    private fun tries() = StoryTries.OnFile(tmp.newFile().also { it.delete() })

    private fun inputs() = StoryEngine.Inputs(emptyList(), emptyList(), 0, titles.map { Frontier(it, 1, 1000.0) }, titles, "Ilse", "Cinder",
        titleName = { "Made-up Tale $it" }, now = t0 + 10 * day)

    /** The synthetic world, switched on, with its beats already planned (a pass whose writer can't ask: no tickets). */
    private val planned: StoryState by lazy {
        val w = StoryEngine.switchOn(SyntheticWorld.build(StoryState(), t0, titles), t0)
        StoryEngine.passStored(w, inputs(), PaidStoryWriter.Queued(emptyMap(), emptyList()), StoryEngine.Tries.NONE, ::mint).state.also { assertTrue(it.tickets.isEmpty()) }
    }
    private fun world(): StoryState = planned
    /** [world] plus one planned panel beat that cites two facts (a character and a place). */
    private fun withFactBeat(): StoryState = StoryRules.plan(world(), Node(mint(StoryRules.NODE), StoryRules.MAIN, 40, "PANELS", StoryRules.PANELS,
        StoryRules.PLANNED, 1, deps = listOf(SyntheticWorld.M4A), facts = listOf(SyntheticWorld.F_HERMIT, SyntheticWorld.F_ROAD)))

    /** One reconcile as Story.reconcile runs it: prepare, close orphans, the pass, then the queue run with the sink. */
    private fun cycle(q: TextQueue, s0: StoryState, t: StoryEngine.Tries, body: (String) -> String = { it }, ack: Boolean = true): StoryState = runBlocking {
        PaidStoryWriter.prepare(q, s0, t, PaidStoryWriter.MOCK_ROUTE, history)
        val jobs = PaidStoryWriter.byNode(q.jobs(), history)
        val base = StoryDesk.closeOrphans(s0, PaidStoryWriter.Queued(jobs, s0.tickets, t::jobs)::inFlight)
        var s = StoryEngine.passStored(base, inputs(), PaidStoryWriter.Queued(jobs, base.tickets, t::jobs), t, ::mint).state
        q.runOnce(TextSink { job, text, ours ->
            if (!ours()) return@TextSink false
            val r = PaidStoryWriter.receive(s, job, body(text), t.jobs(PaidStoryWriter.nodeOf(job.entitlementRef)!!), ::mint)
            if (r.state != s) { assertNull(StoryRules.problem(r.state)); assertNull(StoryRules.transitionProblem(s, r.state)); s = r.state }
            r.handled && ack
        }, only = PaidStoryWriter.sendable(s))
        s
    }

    private fun beatsWithFacts(s: StoryState) = s.nodes.filter { it.state == StoryRules.PLANNED && it.kind != "SCENE" && PaidStoryWriter.brief(s, it.id) != null }

    // ------------------------------------------------------------------------------------- D598 / D695 the binding

    @Test fun `D598 - two tickets for one node give the identical request key, on another phone too, and plan returns the existing job`() = runBlocking {
        val s = withFactBeat()
        val node = beatsWithFacts(s).first { it.facts.isNotEmpty() }.id
        val r = PaidStoryWriter.request(s, node, PaidStoryWriter.MOCK_ROUTE)!!
        assertEquals("story:" + node.substringAfter('_'), r.entitlementRef)
        assertEquals(1, r.ordinal)
        // Two desk tickets (different minted job and asset ids) for the same node ask the same request.
        val (d1, t1) = StoryDesk.request(s, StoryDesk.Desk(), node, ::mint)!!
        val t2 = StoryDesk.request(s, StoryDesk.Desk(d1.tickets.map { it.copy(state = StoryRules.TICKET_CANCELLED) }), node, ::mint)!!.second
        assertTrue(t1.job != t2.job && t1.target != t2.target)
        assertEquals(r, PaidStoryWriter.request(s, node, PaidStoryWriter.MOCK_ROUTE))
        val q1 = queue(prefix = "aa"); val q2 = queue(prefix = "bb")
        val a = (q1.plan(r, history) as TextQueue.Planned.Added).job
        val b = (q2.plan(r, history) as TextQueue.Planned.Added).job       // a new phone: another job id
        assertTrue(a.jobId != b.jobId)
        assertEquals(a.logicalKey, b.logicalKey)
        assertTrue(q1.plan(r, history) is TextQueue.Planned.Existing)
        // The whole key is the node's: no minted ticket id, no title, no hero name, no fact text in it.
        for (x in listOf(t1.job, t1.target, t2.job, t2.target, "Ilse", "Cinder", "Made-up")) assertFalse(a.logicalKey.contains(x))
        assertTrue(a.logicalKey.contains(TextWire.target(com.hobbies.tracker.generation.TextBrief("story", r.fields))))
    }

    @Test fun `D695 - the brief is the node's own beat and the first visible version of each cited fact, nothing else`() {
        val s = withFactBeat()
        val nd = beatsWithFacts(s).first { it.facts.isNotEmpty() }
        val b = PaidStoryWriter.brief(s, nd.id)!!
        assertEquals(setOf("arc", "beat", "form", "reach") + nd.facts.indices.map { "f${it + 1}" }, b.fields.keys)
        assertNull(TextWire.recipeProblem(b))
        nd.facts.forEachIndexed { i, id ->
            val v = s.facts.first { it.id == id }.versions.first { it.vis != StoryRules.DRAFT }
            assertTrue(b.fields.getValue("f${i + 1}").startsWith("$id "))
            assertTrue(b.fields.getValue("f${i + 1}").endsWith(v.text.replace(Regex("\\s+"), " ").trim().take(DraftCheck.MAX_FACT).trim()))
        }
        // A later version of a cited fact (a revision after the request) does not change the brief: fact versions are append-only.
        val f = s.facts.first { it.id == nd.facts.first() }
        val later = s.copy(facts = s.facts.map { if (it.id == f.id) it.copy(versions = it.versions + FactVersion(it.versions.size + 1, "Changed: another text", nd.id, StoryRules.CANON)) else it })
        assertEquals(b, PaidStoryWriter.brief(later, nd.id))
        // Not a beat for the paid writer: scenes, prepared nodes, unknown nodes.
        assertNull(PaidStoryWriter.brief(s, "snd_" + "0".repeat(32)))
        s.nodes.filter { it.kind == "SCENE" || it.state != StoryRules.PLANNED }.forEach { assertNull(PaidStoryWriter.brief(s, it.id)) }
        assertNull(PaidStoryWriter.nodeOf("story:xyz")); assertNull(PaidStoryWriter.nodeOf("ml:" + "a".repeat(32)))
        assertEquals(nd.id, PaidStoryWriter.nodeOf(PaidStoryWriter.entitlement(nd.id)!!))
    }

    // ------------------------------------------------------------------------------------- D696 the queued writer

    @Test fun `queued writer - the job exists before its ticket, a text is sent only with an open ticket, stored through the validator, once`() {
        val q = queue(); val t = tries()
        var s = world()
        for (i in 1..4) s = cycle(q, s, t)
        val stored = s.nodes.filter { it.src != null }
        assertTrue("some beats stored", stored.isNotEmpty())
        val jobs = runBlocking { PaidStoryWriter.byNode(q.jobs(), history) }
        // Every stored beat: its ticket is the one whose try was counted, its queue job READY, one paid send each.
        for (nd in stored) {
            assertEquals(StoryRules.TICKET_STORED, s.tickets.first { it.job == nd.src!!.job }.state)
            assertEquals(TextState.READY, jobs.getValue(nd.id).state)
            assertTrue(nd.src!!.job in t.jobs(nd.id))
        }
        assertEquals(jobs.values.count { it.sha256 != null }, gw.state.sends)
        assertTrue(s.tickets.none { it.state == StoryRules.TICKET_OPEN && !PaidStoryWriter.live(jobs[it.node]) })
        // Settled: more passes send nothing new.
        val sends = gw.state.sends
        for (i in 1..3) s = cycle(q, s, t)
        assertEquals(sends, gw.state.sends)
        assertNull(StoryRules.problem(s))
    }

    @Test fun `a restore that rewinds story-db re-reads the delivered text from the queue, never buys it again`() {
        val q = queue(); val t = tries()
        val backup = world()
        var s = backup
        for (i in 1..4) s = cycle(q, s, t)
        val stored = s.nodes.filter { it.src != null }.map { it.id }.toSet()
        assertTrue(stored.isNotEmpty())
        val sends = gw.state.sends
        // Exact restore of the older story (no tickets, nothing stored); the queue file and the journal stay.
        var r = backup
        for (i in 1..4) r = cycle(q, r, t)
        assertEquals(sends, gw.state.sends)
        assertTrue(stored.all { id -> r.node(id)?.src != null || r.node(id)?.state != StoryRules.PLANNED })
        assertTrue(t.report().second <= StoryDesk.MAX_TRIES)
    }

    @Test fun `a new phone (empty queue file, same journal) asks the same keys and gets the delivered texts free`() {
        val q1 = queue(TextStore.Memory())
        val backup = world()
        var a = backup
        for (i in 1..4) a = cycle(q1, a, tries())
        val sends = gw.state.sends
        // Clear data: no queue file, no try list. The journal (the mock gateway) still knows every key.
        var b = backup
        val q2 = queue(TextStore.Memory(), prefix = "cc")
        for (i in 1..4) b = cycle(q2, b, tries())
        assertEquals("not one paid send more", sends, gw.state.sends)
        assertEquals(a.nodes.filter { it.src != null }.map { it.id }.toSet(), b.nodes.filter { it.src != null }.map { it.id }.toSet())
    }

    @Test fun `D597 with the queue - a ticket is on its way only when recorded here and its job is live, an unrecorded one is closed and replaced`() = runBlocking {
        val s0 = world()
        val node = beatsWithFacts(s0).first().id
        val (d, tk) = StoryDesk.request(s0, StoryDesk.Desk(), node, ::mint)!!
        val s = d.into(s0)
        val t = tries()
        val q = queue()
        q.plan(PaidStoryWriter.request(s, node, PaidStoryWriter.MOCK_ROUTE)!!, history)
        val live = PaidStoryWriter.byNode(q.jobs(), history)
        // No live job: closed. A live job but the ticket was never recorded on this phone (another phone's backup): closed too.
        assertEquals(StoryRules.TICKET_CANCELLED, StoryDesk.closeOrphans(s, PaidStoryWriter.Queued(emptyMap(), s.tickets, t::jobs)::inFlight).tickets.first { it.job == tk.job }.state)
        assertEquals(StoryRules.TICKET_CANCELLED, StoryDesk.closeOrphans(s, PaidStoryWriter.Queued(live, s.tickets, t::jobs)::inFlight).tickets.first { it.job == tk.job }.state)
        // Recorded here and live: kept.
        t.record(node, tk.job)
        assertEquals(s, StoryDesk.closeOrphans(s, PaidStoryWriter.Queued(live, s.tickets, t::jobs)::inFlight))
        // canAsk: only a node whose request the queue holds, can still deliver and has not delivered yet.
        assertTrue(PaidStoryWriter.Queued(live, s.tickets).canAsk(s, node))
        assertFalse(PaidStoryWriter.Queued(emptyMap(), s.tickets).canAsk(s, node))
        assertFalse(PaidStoryWriter.Queued(live.mapValues { it.value.copy(state = TextState.READY) }, s.tickets).canAsk(s, node))
        assertFalse(PaidStoryWriter.Queued(live.mapValues { it.value.copy(state = TextState.RECEIVED, sha256 = "a".repeat(64)) }, s.tickets).canAsk(s, node))
    }

    @Test fun `an unrecorded open ticket from an old backup is closed, the beat asks on a recorded ticket of its own, one send`() {
        val q = queue(); val t = tries()
        val s0 = world()
        val node = beatsWithFacts(s0).first().id
        val stale = StoryDesk.request(s0, StoryDesk.Desk(), node, ::mint)!!
        val s1 = stale.first.into(s0)
        val sends = gw.state.sends
        var s = s1
        for (i in 1..3) s = cycle(q, s, t)
        assertEquals(StoryRules.TICKET_CANCELLED, s.tickets.first { it.job == stale.second.job }.state)
        val src = s.node(node)!!.src!!
        assertTrue(src.job != stale.second.job && src.job in t.jobs(node))
        val jobs = runBlocking { PaidStoryWriter.byNode(q.jobs(), history) }
        assertEquals(jobs.values.count { it.sha256 != null }, gw.state.sends - sends)
        assertNull(StoryRules.problem(s))
    }

    @Test fun `a delivered draft the validator refuses ends the node's paid route - REFUSED ticket, no new request, no new key`() = runBlocking {
        val s0 = world()
        val node = beatsWithFacts(s0).first().id
        val (d, tk) = StoryDesk.request(s0, StoryDesk.Desk(), node, ::mint)!!
        val s = d.into(s0)
        val job = TextJob("job_" + "ee".repeat(16), "story", PaidStoryWriter.brief(s, node)!!.fields, PaidStoryWriter.entitlement(node)!!, history, PaidStoryWriter.MOCK_ROUTE)
        val r = PaidStoryWriter.receive(s, job, "{\"text\":\"x\",\"xp\":500}", emptySet(), ::mint)
        assertTrue(r.handled)
        assertEquals(StoryDesk.Outcome.REFUSED, r.outcome)
        assertEquals(StoryRules.TICKET_REFUSED, r.state.tickets.first { it.job == tk.job }.state)
        // A second delivery of the same text for a node that is already written is a no-op.
        val good = MockGenGateway(MockGenGateway.Persist.Memory()).mockStory(PaidStoryWriter.brief(s, node)!!)
        val ok = PaidStoryWriter.receive(s, job, good, emptySet(), ::mint)
        assertEquals(StoryDesk.Outcome.STORED, ok.outcome)
        assertEquals(StoryDesk.Outcome.DUPLICATE, PaidStoryWriter.receive(ok.state, job, good, emptySet(), ::mint).outcome)
        // No open ticket (a text delivered again after a rewind): it lands on a ticket named by the queue job, once.
        val late = PaidStoryWriter.receive(s0, job, good, emptySet(), ::mint)
        assertEquals(StoryDesk.Outcome.STORED, late.outcome)
        assertEquals(job.jobId, late.state.node(node)!!.src!!.job)
        assertNull(StoryRules.problem(late.state))
        // A node that already used its refusals takes no late text.
        val twice = s0.copy(tickets = listOf(DeskTicket(mint("job"), mint("ast"), node, StoryRules.TICKET_REFUSED), DeskTicket(mint("job"), mint("ast"), node, StoryRules.TICKET_REFUSED))).sorted()
        val none = PaidStoryWriter.receive(twice, job, good, emptySet(), ::mint)
        assertTrue(none.handled); assertEquals(twice, none.state)
    }

    @Test fun `branch cancel - a planned story request is cancelled through the queue, a delivered one is kept`() = runBlocking {
        val q = queue(); val t = tries()
        var s = cycle(q, withFactBeat(), t)
        val extra = s.nodes.first { it.kind == "PANELS" && it.position == 40 }.id
        val delivered = PaidStoryWriter.byNode(q.jobs(), history).filterValues { it.state == TextState.READY }.keys
        assertTrue(delivered.isNotEmpty())
        // One more request planned and not sent (no ticket yet).
        val waiting = StoryRules.plan(s, Node(mint(StoryRules.NODE), StoryRules.MAIN, 41, "CHAPTER", StoryRules.CHAPTER, StoryRules.PLANNED, 1, deps = listOf(extra)))
        val newNode = waiting.nodes.first { it.position == 41 && it.arc == StoryRules.MAIN }.id
        assertTrue(q.plan(PaidStoryWriter.request(waiting, newNode, PaidStoryWriter.MOCK_ROUTE)!!, history) is TextQueue.Planned.Added)
        val cancelled = PaidStoryWriter.cancelNodes(q, delivered.toList() + newNode, history)
        val after = PaidStoryWriter.byNode(q.jobs(), history)
        for (id in delivered) assertEquals(TextState.READY, after.getValue(id).state)
        assertEquals(listOf(after.getValue(newNode).jobId), cancelled)
        assertEquals(TextState.CANCELLED, after.getValue(newNode).state)
    }

    @Test fun `review A-1 - a queue run without its own filter never sends a story job`() = runBlocking {
        val s = withFactBeat()
        val q = queue()
        val node = beatsWithFacts(s).first().id
        q.plan(PaidStoryWriter.request(s, node, PaidStoryWriter.MOCK_ROUTE)!!, history)
        val sends = gw.state.sends
        q.runOnce(TextSink { _, _, _ -> true })
        assertEquals(sends, gw.state.sends)
        assertEquals(TextState.PLANNED, PaidStoryWriter.byNode(q.jobs(), history).getValue(node).state)
    }

    // ------------------------------------------------------------------------------ ChatGPT closeout F01 / F02 (D696)

    private val badDraft = "{\"text\":\"x\",\"xp\":500}"
    private fun refusals(s: StoryState, node: String) = s.tickets.count { it.node == node && it.state == StoryRules.TICKET_REFUSED }

    @Test fun `F01 - a refused answer offered again after a crash before the queue's acknowledgement is a no-op, one refusal`() {
        val store = TextStore.Memory(); val q = queue(store); val t = tries()
        val s0 = world()
        val node = beatsWithFacts(s0).first().id
        // Pass 1 opens the ticket and the send delivers a draft the validator refuses; the story is saved, then the app
        // dies before the queue notes the delivery (the sink's answer never reaches it).
        var s = cycle(q, s0, t, body = { badDraft }, ack = false)
        assertEquals(1, refusals(s, node))
        val sends = gw.state.sends
        val job = runBlocking { PaidStoryWriter.byNode(q.jobs(), history) }.getValue(node)
        assertEquals(TextState.RECEIVED, job.state)
        // Direct: the same answer again changes nothing (both with and without an open ticket).
        val again = PaidStoryWriter.receive(s, job, badDraft, emptySet(), ::mint)
        assertTrue(again.handled); assertEquals(s, again.state)
        val good = MockGenGateway(MockGenGateway.Persist.Memory()).mockStory(PaidStoryWriter.brief(s, node)!!)
        assertEquals(s, PaidStoryWriter.receive(s, job, good, emptySet(), ::mint).state)
        // Restart: a new queue object on the same file offers the text again; it is acknowledged, nothing new is refused.
        val q2 = TextQueue(store, gw, "com.hobbies.tracker.test", { history }, { 0L }, { t0 }, { "job_bb" + "%030x".format(++jobN) })
        for (i in 1..3) s = cycle(q2, s, t, body = { badDraft })
        assertEquals(1, refusals(s, node))
        assertEquals(TextState.READY, runBlocking { PaidStoryWriter.byNode(q2.jobs(), history) }.getValue(node).state)
        assertEquals(StoryRules.PLANNED, s.node(node)!!.state); assertNull(s.node(node)!!.src)
        assertTrue(s.tickets.none { it.node == node && it.state == StoryRules.TICKET_OPEN })
        assertEquals(sends, gw.state.sends)
        assertNull(StoryRules.problem(s))
    }

    @Test fun `F02 - a refused beat is never reopened - queue lost, queue recreated, delivered job, recorded open ticket`() {
        val q = queue(); val t = tries()
        val s0 = world()
        val node = beatsWithFacts(s0).first().id
        var s = cycle(q, s0, t, body = { badDraft })
        assertEquals(1, refusals(s, node))
        val sends = gw.state.sends
        val tickets = s.tickets.size
        // Queue lost (a new phone or a trimmed file): planning skips the beat, no ticket, no send.
        val lost = queue(prefix = "cc")
        for (i in 1..3) s = cycle(lost, s, t)
        assertTrue(runBlocking { PaidStoryWriter.byNode(lost.jobs(), history) }[node] == null)
        assertEquals(tickets, s.tickets.size)
        // The old queue still holds the delivered job: no redeliver, the writer won't ask, a send is not allowed.
        val held = runBlocking { PaidStoryWriter.byNode(q.jobs(), history) }.getValue(node)
        assertEquals(PaidStoryWriter.Prepared(0, 0, 0), runBlocking { PaidStoryWriter.prepare(q, s, t, PaidStoryWriter.MOCK_ROUTE, history) })
        val jobs = runBlocking { PaidStoryWriter.byNode(q.jobs(), history) }
        assertFalse(PaidStoryWriter.Queued(jobs, s.tickets, t::jobs).canAsk(s, node))
        assertTrue(PaidStoryWriter.sendable(s)(held)) // a free re-read only: it lands as a no-op
        assertFalse(PaidStoryWriter.sendable(s)(held.copy(sha256 = null)))
        // An OPEN ticket next to the refusal (an older backup merged in, recorded here): not on its way, closed.
        val extra = DeskTicket(mint(StoryRules.JOB), mint(StoryRules.ASSET), node, StoryRules.TICKET_OPEN)
        val withOpen = s.copy(tickets = s.tickets + extra).sorted()
        t.record(node, extra.job)
        val closed = StoryDesk.closeOrphans(withOpen, PaidStoryWriter.Queued(jobs, withOpen.tickets, t::jobs)::inFlight)
        assertEquals(StoryRules.TICKET_CANCELLED, closed.tickets.first { it.job == extra.job }.state)
        assertEquals(sends, gw.state.sends)
        assertEquals(1, refusals(s, node))
    }
}
