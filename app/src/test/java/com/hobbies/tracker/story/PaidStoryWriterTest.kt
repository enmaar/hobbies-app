package com.hobbies.tracker.story

import com.hobbies.tracker.generation.GenKeys
import com.hobbies.tracker.generation.MockGenGateway
import com.hobbies.tracker.generation.TextJob
import com.hobbies.tracker.generation.TextQueue
import com.hobbies.tracker.generation.TextSink
import com.hobbies.tracker.generation.TextState
import com.hobbies.tracker.generation.TextStore
import com.hobbies.tracker.generation.TextWire
import kotlinx.coroutines.launch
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
    /** F05: a story the planner started from nothing (its side facts are the planner's own sentence), beats planned, no tickets. */
    private val fresh: StoryState by lazy {
        StoryEngine.passStored(StoryEngine.switchOn(StoryState(), t0), inputs(), PaidStoryWriter.Queued(emptyMap(), emptyList()), StoryEngine.Tries.NONE, ::mint).state
    }
    /**
     * F05: the synthetic world's two facts were hand-made (P5-01), so their wording has no proven source and is never sent.
     * Here they stand for facts a writer draft brought in: their beats get the desk's stored provenance (a `src` and its
     * STORED ticket), exactly as [StoryDesk.receive] leaves a written beat.
     */
    private fun asWriterCanon(s0: StoryState, vararg nodes: String): StoryState {
        var s = s0
        for (id in nodes) {
            val job = mint(StoryRules.JOB)
            s = s.copy(tickets = s.tickets + DeskTicket(job, mint(StoryRules.ASSET), id, StoryRules.TICKET_STORED),
                nodes = s.nodes.map { if (it.id == id) it.copy(src = Src(job, DraftCheck.VERSION)) else it })
        }
        return s.sorted().also { assertNull(StoryRules.problem(it)) }
    }

    /** [world] plus one planned panel beat that cites two facts (a character and a place), both from writer drafts. */
    private fun withFactBeat(): StoryState = StoryRules.plan(asWriterCanon(world(), SyntheticWorld.T1, SyntheticWorld.M1), Node(mint(StoryRules.NODE), StoryRules.MAIN, 40, "PANELS", StoryRules.PANELS,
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
            val f = s.facts.first { it.id == id }
            val v = f.versions.first { it.vis != StoryRules.DRAFT }
            assertEquals(PaidStoryWriter.FactSource.WRITER, PaidStoryWriter.factSource(s, f))
            assertEquals("$id ${f.kind} " + v.text.replace(Regex("\\s+"), " ").trim().take(DraftCheck.MAX_FACT).trim(), b.fields.getValue("f${i + 1}"))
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

    // ------------------------------------------------------------------------------ F05 (D701, D703): fact provenance

    @Test fun `F05 - a brief sends fact wording only from a proven source - planner sentence without the title id, or a stored writer draft`() {
        val s = fresh
        // The planner's side facts (one per title): sent as the fixed wording, never with the title's local id number.
        val side = s.facts.filter { it.versions.first().text.startsWith("Side tale ") }
        assertEquals(titles.size, side.size)
        for (f in side) {
            assertEquals(PaidStoryWriter.FactSource.PLANNER, PaidStoryWriter.factSource(s, f))
            assertEquals(PaidStoryWriter.PLANNER_WORDING, PaidStoryWriter.sentWording(s, f))
        }
        // Hand-made facts (no provenance): never sent; a beat citing one is not a paid beat.
        val raw = world()
        for (id in listOf(SyntheticWorld.F_HERMIT, SyntheticWorld.F_ROAD)) assertNull(PaidStoryWriter.factSource(raw, raw.facts.first { it.id == id }))
        val cites = StoryRules.plan(raw, Node(mint(StoryRules.NODE), StoryRules.MAIN, 40, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1,
            deps = listOf(SyntheticWorld.M4A), facts = listOf(SyntheticWorld.F_HERMIT)))
        assertNull(PaidStoryWriter.brief(cites, cites.nodes.first { it.position == 40 }.id))
        // The planner sentence for ANOTHER title's arc, or edited by one character: not the planner's (no proof).
        val f0 = side.first(); val by = s.node(f0.versions.first().by)!!
        val otherArc = s.copy(facts = s.facts.map { if (it.id == f0.id) it.copy(versions = listOf(it.versions.first().copy(text = StoryPlanner.sideFact(424242L)))) else it })
        assertNull(PaidStoryWriter.factSource(otherArc, otherArc.facts.first { it.id == f0.id }))
        val edited = s.copy(facts = s.facts.map { if (it.id == f0.id) it.copy(versions = listOf(it.versions.first().copy(text = it.versions.first().text + "!"))) else it })
        assertNull(PaidStoryWriter.factSource(edited, edited.facts.first { it.id == f0.id }))
        assertTrue(by.arc != StoryRules.MAIN)
        // A writer fact whose beat lost its provenance (revised: `src` cleared) or whose stored ticket is gone: not sent.
        val w = withFactBeat()
        val writerFact = w.facts.first { it.id == SyntheticWorld.F_HERMIT }
        assertEquals(PaidStoryWriter.FactSource.WRITER, PaidStoryWriter.factSource(w, writerFact))
        val noSrc = w.copy(nodes = w.nodes.map { if (it.id == SyntheticWorld.T1) it.copy(src = null) else it })
        assertNull(PaidStoryWriter.factSource(noSrc, writerFact))
        val notStored = w.copy(tickets = w.tickets.map { if (it.node == SyntheticWorld.T1) it.copy(state = StoryRules.TICKET_REFUSED) else it })
        assertNull(PaidStoryWriter.factSource(notStored, writerFact))
    }

    @Test fun `F05 D703 - a foreshadowed truth (a draft first) and a fact from a scene never leave the phone`() {
        val s0 = withFactBeat()
        val seed = s0.nodes.first { it.state == StoryRules.PLANNED && it.arc != StoryRules.MAIN }.id
        val reveal = s0.nodes.first { it.state == StoryRules.PLANNED && it.arc == StoryRules.MAIN && it.id != seed }.id
        val fid = mint(StoryRules.FACT)
        val s = asWriterCanon(StoryPlanner.foreshadow(s0, fid, "a hint", "the hidden truth", seed, reveal))
        assertNull(PaidStoryWriter.factSource(s, s.facts.first { it.id == fid }))
        // Even when the revealing beat was written by the writer: the canon version is v2 (after a draft), not sent.
        val written = asWriterCanon(s, reveal)
        assertNull(PaidStoryWriter.factSource(written, written.facts.first { it.id == fid }))
        // A fact introduced by a scene node (scene texts carry the hero's and a title's names): never sent.
        val sceneId = mint(StoryRules.NODE)
        val pos = s0.nodes.filter { it.arc == StoryRules.MAIN }.maxOf { it.position } + 1
        val withNode = StoryRules.prepare(StoryRules.plan(s0, Node(sceneId, StoryRules.MAIN, pos, "SCENE", StoryRules.SCENE, StoryRules.PLANNED, 1)), sceneId, "Ilse and Cinder at the gate.", emptyList())
        val sf = Fact(mint(StoryRules.FACT), "place", listOf(FactVersion(1, "Somewhere", sceneId, StoryRules.CANON)))
        val withScene = asWriterCanon(withNode.copy(facts = (withNode.facts + sf).sortedBy { it.id }), sceneId)
        assertEquals("SCENE", withScene.node(sceneId)!!.kind)
        assertNull(PaidStoryWriter.factSource(withScene, sf))
    }

    @Test fun `F05 - over the real fact sources (planner, desk-stored writer facts) every brief sent holds no title, hero, companion or item id`() {
        val q = queue(); val t = tries()
        // The writer brings two new facts with each draft (the paid writer's own canon), so later beats cite writer facts too.
        var k = 0
        val withFacts: (String) -> String = { body ->
            val o = kotlinx.serialization.json.Json.parseToJsonElement(body).let { it as kotlinx.serialization.json.JsonObject }
            kotlinx.serialization.json.JsonObject(o + ("facts" to kotlinx.serialization.json.Json.parseToJsonElement(
                "[{\"kind\":\"place\",\"text\":\"Writer place ${++k}: a ruined mill\"}]"))).toString()
        }
        var s = fresh
        for (i in 1..6) s = cycle(q, s, t, body = withFacts)
        val sent = runBlocking { q.jobs() }.filter { it.kind == PaidStoryWriter.KIND }
        assertTrue("story jobs were planned", sent.size >= 3)
        val forbidden = listOf("Ilse", "Cinder", "Made-up Tale") + titles.map { it.toString() } + listOf("Side tale 9")
        for (j in sent) for ((key, v) in j.fields) for (x in forbidden) assertFalse("$key carries $x", v.contains(x))
        // Every fact any brief cites has a proven source.
        val cited = sent.flatMap { j -> j.fields.filterKeys { Regex("f[0-9]").matches(it) }.values.map { it.substringBefore(' ') } }.toSet()
        for (id in cited) assertTrue(PaidStoryWriter.factSource(s, s.facts.first { it.id == id }) != null)
        assertTrue("the planner's facts were cited", s.facts.any { f -> f.id in cited && PaidStoryWriter.factSource(s, f) == PaidStoryWriter.FactSource.PLANNER })
        assertTrue("the writer's drafts brought facts in", s.facts.any { PaidStoryWriter.factSource(s, it) == PaidStoryWriter.FactSource.WRITER })
    }

    // ------------------------------------------------------------------------------ F04 (D700): right before dispatch

    /** A planned beat with its queue job and an OPEN ticket recorded on this phone, as a pass leaves it before the send. */
    private fun ready(q: TextQueue, t: StoryEngine.Tries, s0: StoryState, node: String): Pair<StoryState, TextJob> = runBlocking {
        val (d, tk) = StoryDesk.request(s0, StoryDesk.Desk(s0.tickets), node, ::mint)!!
        t.record(node, tk.job)
        val p = q.plan(PaidStoryWriter.request(s0, node, PaidStoryWriter.MOCK_ROUTE)!!, history)
        val j = (p as? TextQueue.Planned.Added)?.job ?: (p as TextQueue.Planned.Existing).job
        d.into(s0).sorted() to j
    }

    @Test fun `F04 - the dispatch check refuses a cancelled, written, refused, unrecorded, re-briefed or other-route beat, and allows the waiting one`() {
        val q = queue(); val t = tries()
        val s0 = world()
        val node = beatsWithFacts(s0).first().id
        val (s, j) = ready(q, t, s0, node)
        val rec = t::jobs
        assertTrue(PaidStoryWriter.dispatchable(s, j, rec, PaidStoryWriter.MOCK_ROUTE))
        // The beat was cancelled (another branch chosen) / written / refused.
        assertFalse(PaidStoryWriter.dispatchable(s.copy(nodes = s.nodes.map { if (it.id == node) it.copy(state = StoryRules.CANCELLED) else it }), j, rec, PaidStoryWriter.MOCK_ROUTE))
        assertFalse(PaidStoryWriter.dispatchable(s.copy(nodes = s.nodes.filter { it.id != node }), j, rec, PaidStoryWriter.MOCK_ROUTE))
        assertFalse(PaidStoryWriter.dispatchable(s.copy(tickets = s.tickets + DeskTicket(mint(StoryRules.JOB), mint(StoryRules.ASSET), node, StoryRules.TICKET_REFUSED)), j, rec, PaidStoryWriter.MOCK_ROUTE))
        // The OPEN ticket is gone (closed as an orphan, cancelled by a choice), or it was never recorded on this phone.
        assertFalse(PaidStoryWriter.dispatchable(s.copy(tickets = s.tickets.map { it.copy(state = StoryRules.TICKET_CANCELLED) }), j, rec, PaidStoryWriter.MOCK_ROUTE))
        assertFalse(PaidStoryWriter.dispatchable(s, j, { emptySet() }, PaidStoryWriter.MOCK_ROUTE))
        assertFalse(PaidStoryWriter.dispatchable(s, j, { throw StoryError("tries:io") }, PaidStoryWriter.MOCK_ROUTE))
        // Another question (fields changed) or another route: not this beat's request.
        assertFalse(PaidStoryWriter.dispatchable(s, j.copy(fields = j.fields + ("beat" to "99")), rec, PaidStoryWriter.MOCK_ROUTE))
        assertFalse(PaidStoryWriter.dispatchable(s, j, rec, "openai-lab-text-story"))
        // Another kind or ordinal is never a story send; a text delivered before is a free re-read.
        assertFalse(PaidStoryWriter.dispatchable(s, j.copy(kind = "cardlist"), rec, PaidStoryWriter.MOCK_ROUTE))
        assertFalse(PaidStoryWriter.dispatchable(s, j.copy(ordinal = 2), rec, PaidStoryWriter.MOCK_ROUTE))
        assertTrue(PaidStoryWriter.dispatchable(s.copy(nodes = s.nodes.map { if (it.id == node) it.copy(state = StoryRules.CANCELLED) else it }), j.copy(sha256 = "a".repeat(64)), rec, PaidStoryWriter.MOCK_ROUTE))
    }

    @Test fun `F04 - a beat cancelled after the pass's snapshot is held at dispatch, nothing sent, and its job is cancelled next pass`() = runBlocking {
        val q = queue(); val t = tries()
        val s0 = world()
        val node = beatsWithFacts(s0).first().id
        val (s, j) = ready(q, t, s0, node)
        val only = PaidStoryWriter.sendable(s)           // the pass's filter, from the snapshot before the choice
        assertTrue(only(j))
        val now = s.copy(nodes = s.nodes.map { if (it.id == node) it.copy(state = StoryRules.CANCELLED) else it }) // the choice lands
        val sends = gw.state.sends
        val r = q.runOnce(TextSink { _, _, _ -> true }, only = only, dispatch = { job -> PaidStoryWriter.dispatchable(now, job, t::jobs, PaidStoryWriter.MOCK_ROUTE) })
        assertEquals(sends, gw.state.sends)
        assertEquals(1, r.held)
        assertEquals(TextState.PLANNED, q.job(j.jobId)!!.state)
        assertFalse(q.job(j.jobId)!!.sent)
        // Review A-3: the next prepare cancels the never-sent request of the gone beat (nothing was sent: nothing booked).
        val p = PaidStoryWriter.prepare(q, now, t, PaidStoryWriter.MOCK_ROUTE, history)
        assertEquals(1, p.cancelled)
        assertEquals(TextState.CANCELLED, q.job(j.jobId)!!.state)
        assertEquals(sends, gw.state.sends)
    }

    @Test fun `F04 - a choice tapped during a running pass stops the pass before its next send, then cancels the other branch's request`() = runBlocking {
        val q0Gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var asks = 0
        val slow = object : com.hobbies.tracker.generation.GenGateway by gw {
            override suspend fun ask(jobBatch: String): String { asks++; if (asks == 1) q0Gate.await(); return gw.ask(jobBatch) }
        }
        val q = TextQueue(TextStore.Memory(), slow, "com.hobbies.tracker.test", { history }, { 0L }, { t0 }, { "job_dd" + "%030x".format(++jobN) })
        val t = tries()
        val s0 = world()
        val beats = beatsWithFacts(s0).take(2).map { it.id }
        assertEquals(2, beats.size)
        val (s1, ja) = ready(q, t, s0, beats[0])
        val (s2, jb) = ready(q, t, s1, beats[1])
        var story = s2
        val sends = gw.state.sends
        val pass = launch {
            q.runOnce(TextSink { _, _, _ -> true }, only = PaidStoryWriter.sendable(story),
                dispatch = { job -> PaidStoryWriter.dispatchable(story, job, t::jobs, PaidStoryWriter.MOCK_ROUTE) })
        }
        while (asks == 0) kotlinx.coroutines.yield()             // the first job is on its way (its answer waits)
        var chosenWhilePass = false
        val choice = launch {
            PaidStoryWriter.choose(q, history) {
                chosenWhilePass = pass.isActive
                story = story.copy(nodes = story.nodes.map { if (it.id == beats[1]) it.copy(state = StoryRules.CANCELLED) else it })
                StoryEngine.Chosen(story, StoryDesk.Desk(story.tickets), listOf(beats[1]), emptyList())
            }.let { (c, cancelled) -> assertTrue(c != null); assertEquals(listOf(jb.jobId), cancelled) }
        }
        repeat(5) { kotlinx.coroutines.yield() }
        assertTrue("the choice waits for the pass", choice.isActive)
        q0Gate.complete(Unit)
        pass.join(); choice.join()
        assertFalse("the choice never ran inside a pass", chosenWhilePass)
        assertEquals("only the first job was asked", 1, asks)
        assertEquals(sends + 1, gw.state.sends)
        assertEquals(TextState.CANCELLED, q.job(jb.jobId)!!.state)
        assertFalse(q.job(jb.jobId)!!.sent)
        assertTrue(q.job(ja.jobId)!!.state == TextState.READY)
        // A later pass sends nothing for the cancelled branch.
        q.runOnce(TextSink { _, _, _ -> true }, only = PaidStoryWriter.sendable(story),
            dispatch = { job -> PaidStoryWriter.dispatchable(story, job, t::jobs, PaidStoryWriter.MOCK_ROUTE) })
        assertEquals(sends + 1, gw.state.sends)
    }

    @Test fun `review M1 - a never-sent request whose beat now asks another question is cancelled, its ticket closed, nothing sent`() = runBlocking {
        val q = queue(); val t = tries()
        val s0 = withFactBeat()
        val node = s0.nodes.first { it.kind == "PANELS" && it.position == 40 }.id
        val (s, j) = ready(q, t, s0, node)
        // The writer fact's beat is revised (src cleared): the beat's brief no longer exists in that form.
        val revised = s.copy(nodes = s.nodes.map { if (it.id == SyntheticWorld.T1) it.copy(src = null) else it })
        assertFalse(PaidStoryWriter.dispatchable(revised, j, t::jobs, PaidStoryWriter.MOCK_ROUTE))
        val sends = gw.state.sends
        // Not while another save is loaded (review L1): nothing is cancelled.
        assertEquals(0, PaidStoryWriter.prepare(q, revised, t, PaidStoryWriter.MOCK_ROUTE, history, stillOurs = { false }).cancelled)
        assertEquals(TextState.PLANNED, q.job(j.jobId)!!.state)
        assertEquals(1, PaidStoryWriter.prepare(q, revised, t, PaidStoryWriter.MOCK_ROUTE, history).cancelled)
        assertEquals(TextState.CANCELLED, q.job(j.jobId)!!.state)
        val jobs = PaidStoryWriter.byNode(q.jobs(), history)
        val closed = StoryDesk.closeOrphans(revised, PaidStoryWriter.Queued(jobs, revised.tickets, t::jobs)::inFlight)
        assertTrue(closed.tickets.none { it.node == node && it.state == StoryRules.TICKET_OPEN })
        assertEquals(sends, gw.state.sends)
        // A request that was sent once is never cancelled from prepare (the journal answers it).
        val (s2, j2) = ready(q, t, s0, s0.nodes.first { it.state == StoryRules.PLANNED && it.kind != "SCENE" && it.id != node && PaidStoryWriter.brief(s0, it.id) != null }.id)
        q.runOnce(TextSink { _, _, _ -> false }, only = PaidStoryWriter.sendable(s2), dispatch = { PaidStoryWriter.dispatchable(s2, it, t::jobs, PaidStoryWriter.MOCK_ROUTE) })
        val gone = s2.copy(nodes = s2.nodes.map { if (it.id == PaidStoryWriter.nodeOf(j2.entitlementRef)) it.copy(state = StoryRules.CANCELLED) else it })
        assertTrue(q.job(j2.jobId)!!.sent)
        PaidStoryWriter.prepare(q, gone, t, PaidStoryWriter.MOCK_ROUTE, history)
        assertTrue(q.job(j2.jobId)!!.state != TextState.CANCELLED)
    }
}
