package com.hobbies.tracker.story

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * D596/D597 (P6-01b safety prerequisites, DEFERRED "P6-01a turn 2"): the writer's try limit comes from a count a restore
 * can't rewind ([StoryTries], kept outside every backup), and an open request no job answers is closed, never re-sent.
 * Free mock writer only; synthetic data only.
 */
class StoryWriterSafetyTest {
    @get:Rule val tmp = TemporaryFolder()

    private val t0 = 1_800_000_000_000L
    private val day = 86_400_000L
    private var n = 0
    private fun mint(kind: String) = kind + "_" + "7c" + "%030x".format(++n)
    private val titles = listOf(9001L, 9002L)

    private fun inputs() =
        StoryEngine.Inputs(listOf(Trigger("finish", listOf(9001L, 1), StoryRules.titleArc(9001), StoryRules.CHAPTER, t0 + day, true)),
            emptyList(), 0, titles.map { Frontier(it, 1, 1000.0) }, titles, "Ilse", "Cinder",
            companionOf = { null }, titleName = { "Made-up Tale $it" }, now = t0 + 10 * day)

    private val refuse = StoryEngine.Writer { _, _ -> "{\"text\":\"\"}" }

    /** A writer that counts its calls per node. */
    private class Counting(val inner: StoryEngine.Writer) : StoryEngine.Writer {
        val calls = mutableMapOf<String, Int>()
        override fun write(s: StoryState, nodeId: String): String? { calls.merge(nodeId, 1, Int::plus); return inner.write(s, nodeId) }
    }

    private fun tries() = StoryTries.OnFile(tmp.newFile("story-tries.txt").also { it.delete() })

    // ---------------------------------------------------------------------------------------- D596 the try list

    @Test fun `the try list counts distinct requests per beat, keeps them across reads and ignores a repeated line`() {
        val t = tries()
        val node = mint(StoryRules.NODE); val j1 = mint(StoryRules.JOB); val j2 = mint(StoryRules.JOB)
        assertEquals(0, t.used(node))
        t.record(node, j1); t.record(node, j1)
        assertEquals(1, t.used(node))
        t.record(node, j2)
        assertEquals(2, t.used(node))
        assertEquals(2 to 2, t.report())
    }

    @Test fun `the try list refuses ids that are not minted and fails closed on a damaged line`() {
        val f = tmp.newFile("t.txt")
        val t = StoryTries.OnFile(f)
        for ((node, job) in listOf("Ilse" to mint(StoryRules.JOB), mint(StoryRules.NODE) to "a title", mint(StoryRules.NODE) to "${mint(StoryRules.NODE)} x")) {
            try { t.record(node, job); fail("record") } catch (e: StoryError) { assertEquals("tries:id", e.code) }
        }
        f.writeText("${mint(StoryRules.NODE)} ${mint(StoryRules.JOB)}\nnot a line\n")
        try { t.used(mint(StoryRules.NODE)); fail("read") } catch (e: StoryError) { assertEquals("tries:bad", e.code) }
        // A damaged list is never rewritten without the damaged line (no try is ever dropped): the request stops instead.
        try { t.record(mint(StoryRules.NODE), mint(StoryRules.JOB)); fail("record") } catch (e: StoryError) { assertEquals("tries:bad", e.code) }
        assertTrue(f.readText().contains("not a line"))
    }

    @Test fun `a restore that rewinds the tickets never gives a beat new tries`() {
        val t = tries()
        val s0 = StoryEngine.switchOn(StoryState(), t0)
        // The backup is taken here: the beats are planned, no request made yet.
        val planned = StoryEngine.passStored(s0, inputs(), StoryEngine.Writer { _, _ -> throw IllegalStateException("not yet") }, StoryEngine.Tries.NONE, ::mint).state
        val backup = planned.copy(tickets = emptyList())
        val beats = planned.nodes.filter { it.kind != "SCENE" && it.state == StoryRules.PLANNED }.map { it.id }
        assertTrue(beats.isNotEmpty())
        // Two passes with a refusing writer use both tries of every beat (counted in the list first).
        var cur = StoryEngine.passStored(backup, inputs(), refuse, t, ::mint).state
        cur = StoryEngine.passStored(cur, inputs(), refuse, t, ::mint).state
        for (id in beats) assertEquals(StoryDesk.MAX_TRIES, t.used(id))
        // An exact restore of the backup brings the canon back without a single ticket ...
        assertTrue(backup.tickets.isEmpty())
        // ... and the writer is still never asked again for those beats, even one that would pass.
        val w = Counting(StoryEngine.MockStoryWriter)
        val after = StoryEngine.passStored(backup, inputs(), w, t, ::mint)
        for (id in beats) assertNull(w.calls[id])
        assertTrue(after.state.tickets.none { it.node in beats })
        assertNull(StoryRules.problem(after.state))
        // Without the outside list (the old behaviour) the same restore would have asked again: the guard is the list.
        val w2 = Counting(StoryEngine.MockStoryWriter)
        StoryEngine.passStored(backup, inputs(), w2, StoryEngine.Tries.NONE, ::mint)
        assertTrue(beats.any { (w2.calls[it] ?: 0) > 0 })
    }

    @Test fun `a beat restored after one stored try may ask once more, never a third time`() {
        val t = tries()
        val s0 = StoryEngine.switchOn(StoryState(), t0)
        // The backup: beats planned, no request made yet.
        val backup = StoryEngine.passStored(s0, inputs(), StoryEngine.Writer { _, _ -> throw IllegalStateException("not yet") }, StoryEngine.Tries.NONE, ::mint)
            .state.copy(tickets = emptyList())
        val first = StoryEngine.passStored(backup, inputs(), StoryEngine.MockStoryWriter, t, ::mint).state
        val written = first.nodes.filter { it.src != null }.map { it.id }
        assertTrue(written.isNotEmpty())
        for (id in written) assertEquals(1, t.used(id))
        // An exact restore of the backup forgets the stored texts and their tickets; the list keeps one try per beat.
        val w = Counting(refuse)
        StoryEngine.passStored(backup, inputs(), w, t, ::mint)
        for (id in written) { assertEquals(1, w.calls[id]); assertEquals(2, t.used(id)) }
        // Restored once more: no third try for any of them.
        val w2 = Counting(StoryEngine.MockStoryWriter)
        StoryEngine.passStored(backup, inputs(), w2, t, ::mint)
        for (id in written) assertNull(w2.calls[id])
    }

    @Test fun `a try that can't be counted is never sent, and the rest of the pass still runs`() {
        val s0 = StoryEngine.switchOn(StoryState(), t0)
        for (broken in listOf(
            object : StoryEngine.Tries { override fun jobs(node: String) = emptySet<String>(); override fun record(node: String, job: String) = throw StoryError("tries:io") },
            object : StoryEngine.Tries { override fun jobs(node: String): Set<String> = throw StoryError("tries:bad"); override fun record(node: String, job: String) {} },
        )) {
            val w = Counting(StoryEngine.MockStoryWriter)
            val p = StoryEngine.passStored(s0, inputs(), w, broken, ::mint)
            assertTrue(w.calls.isEmpty())
            assertTrue(p.codes.any { it.startsWith("tries:") })
            // Planning and the owed-chapter bookkeeping still happened and are valid; no request was made.
            assertTrue(p.state.nodes.isNotEmpty())
            assertTrue(p.state.tickets.isEmpty())
            assertNull(StoryRules.problem(p.state))
        }
    }

    @Test fun `tries add up across restored tickets and this phone's list (a union, not the larger count)`() {
        val (s, t) = withOrphan()
        val other = mint(StoryRules.JOB)
        // A restored canon with one refused ticket for the beat (asked on another phone) ...
        val withRefused = s.copy(tickets = s.tickets.filter { it.job != t.job } +
            DeskTicket(other, mint(StoryRules.ASSET), t.node, StoryRules.TICKET_REFUSED)).sorted()
        assertNull(StoryRules.problem(withRefused))
        // ... plus one different job in this phone's list: two tries used, no third.
        val mine = setOf(mint(StoryRules.JOB))
        assertEquals(2, StoryDesk.triesUsed(StoryDesk.Desk(withRefused.tickets), t.node, mine))
        assertNull(StoryDesk.request(withRefused, StoryDesk.Desk(withRefused.tickets), t.node, ::mint, mine))
        // The same job in both places counts once.
        assertEquals(1, StoryDesk.triesUsed(StoryDesk.Desk(withRefused.tickets), t.node, setOf(other)))
    }

    @Test fun `the free mock writer has nothing on its way between passes`() {
        assertFalse(StoryEngine.MockStoryWriter.inFlight(mint(StoryRules.JOB)))
    }

    // ---------------------------------------------------------------------------------------- D597 orphan requests

    private fun withOrphan(): Pair<StoryState, DeskTicket> {
        // Beats planned, none asked yet (the outside list says "no tries left", so nothing is requested).
        val none = object : StoryEngine.Tries {
            override fun jobs(node: String) = setOf(mint(StoryRules.JOB), mint(StoryRules.JOB)); override fun record(node: String, job: String) {}
        }
        val s0 = StoryEngine.passStored(StoryEngine.switchOn(StoryState(), t0), inputs(), refuse, none, ::mint).state
        val node = s0.nodes.first { it.state == StoryRules.PLANNED && it.kind != "SCENE" && s0.tickets.none { t -> t.node == it.id } }
        val t = DeskTicket(mint(StoryRules.JOB), mint(StoryRules.ASSET), node.id, StoryRules.TICKET_OPEN)
        val s = s0.copy(tickets = s0.tickets + t).sorted()
        assertNull(StoryRules.problem(s))
        return s to t
    }

    @Test fun `an open request no job answers is closed as cancelled, kept, and passes the canon's checks`() {
        val (s, t) = withOrphan()
        val closed = StoryDesk.closeOrphans(s) { false }
        val u = closed.tickets.single { it.job == t.job }
        assertEquals(StoryRules.TICKET_CANCELLED, u.state)
        assertEquals(t.copy(state = StoryRules.TICKET_CANCELLED), u)
        assertEquals(s.tickets.size, closed.tickets.size)
        assertNull(StoryRules.problem(closed))
        assertNull(StoryRules.transitionProblem(s, closed))
        // Only open requests change; everything else is exactly as it was.
        assertEquals(s.tickets.filter { it.job != t.job }, closed.tickets.filter { it.job != t.job })
        assertEquals(s.nodes, closed.nodes)
        // A job still on its way keeps its request open; nothing open: the canon is returned unchanged.
        assertEquals(s, StoryDesk.closeOrphans(s) { it == t.job })
        assertEquals(closed, StoryDesk.closeOrphans(closed) { false })
    }

    @Test fun `after an orphan is closed the beat asks again only within its tries, and the cancelled request counts as one`() {
        val (s, t) = withOrphan()
        val closed = StoryDesk.closeOrphans(s) { false }
        assertEquals(1, StoryDesk.triesUsed(StoryDesk.Desk(closed.tickets), t.node, emptySet()))
        // The orphan's open request blocked the beat; once closed, the desk may ask for it once more.
        assertNull(StoryDesk.request(s, StoryDesk.Desk(s.tickets), t.node, ::mint))
        assertTrue(StoryDesk.request(closed, StoryDesk.Desk(closed.tickets), t.node, ::mint) != null)
        // With this phone's list holding one more job for that beat, it is never asked again.
        val full = object : StoryEngine.Tries {
            override fun jobs(node: String) = if (node == t.node) setOf("job_other") else emptySet()
            override fun record(node: String, job: String) {}
        }
        assertNull(StoryDesk.request(closed, StoryDesk.Desk(closed.tickets), t.node, ::mint, full.jobs(t.node)))
        val w = Counting(StoryEngine.MockStoryWriter)
        val p = StoryEngine.passStored(closed, inputs(), w, full, ::mint)
        assertNull(w.calls[t.node])
        assertNull(StoryRules.problem(p.state))
        assertFalse(p.state.tickets.any { it.node == t.node && it.state == StoryRules.TICKET_OPEN })
    }
}
