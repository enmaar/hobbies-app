package com.hobbies.tracker.story

import com.hobbies.tracker.data.RestoreEpoch
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * P6-01a turn 2, ChatGPT closeout (F01–F03): strict story.db reading, the restore race around the version-2 rewrite and
 * the engine switch-on, and the desk ticket lifecycle. Synthetic data only.
 */
class StoryCloseoutTest {
    private val t0 = 1_800_000_000_000L
    private val day = 86_400_000L
    private var n = 0
    private fun mint(kind: String) = kind + "_" + "7b" + "%030x".format(++n)
    private val titles = listOf(9001L, 9002L)

    private fun inputs(now: Long = t0 + 10 * day) =
        StoryEngine.Inputs(listOf(Trigger("finish", listOf(9001L, 1), StoryRules.titleArc(9001), StoryRules.CHAPTER, t0 + day, true)),
            listOf(SceneTriggers.Event("level", "level:5", t0 + 2 * day)), 0, titles.map { Frontier(it, 1, 1000.0) }, titles, "Ilse", "Cinder",
            companionOf = { null }, titleName = { "Made-up Tale $it" }, now = now)

    private fun stored(): StoryState = StoryEngine.passStored(StoryEngine.switchOn(StoryState(), t0), inputs(), StoryEngine.MockStoryWriter, StoryEngine.Tries.NONE, ::mint).state
    private fun v1(): StoryState = SyntheticWorld.build(StoryState(), t0, listOf(9001L, 9002L, 9003L)).copy(version = 1)

    private val V1_NODE_ONLY = setOf("lang", "src", "panels")
    private fun v1Rows(s: StoryState = v1()): Pair<List<StoryRow>, List<StoryMetaRow>> {
        val (r, m) = StoryRows.of(s.copy(version = 1).sorted())
        return r.map { if (it.kind != "node") it else it.copy(json = JsonObject(kotlinx.serialization.json.Json.parseToJsonElement(it.json).jsonObject.filterKeys { k -> k !in V1_NODE_ONLY }).toString()) } to m
    }
    private fun refused(rows: List<StoryRow>, meta: List<StoryMetaRow>, want: String? = null) {
        try { StoryRows.read(rows, meta); fail("read") } catch (e: StoryError) {
            assertTrue(e.code, e.code.startsWith("db:")); if (want != null) assertEquals(want, e.code)
        }
    }

    // -------------------------------------------------------------------------------------- F01 strict story.db reading

    @Test fun `F01 a version-1 node row with a version-2 field is refused, even at its default`() {
        val (r, m) = v1Rows()
        assertEquals(StoryState.VERSION, StoryRows.read(r, m).version)  // P6-04a: read as today's version (3)
        val node = r.first { it.kind == "node" }
        for (extra in listOf("\"lang\":\"en\"", "\"src\":null", "\"panels\":[]")) {
            val bad = r.map { if (it == node) it.copy(json = it.json.dropLast(1) + ",$extra}") else it }
            refused(bad, m, "db:fields")
        }
        // The whole version-2 spelling under a version-1 header is refused too.
        val (r2, _) = StoryRows.of(v1().copy(version = 2))
        refused(r2, m, "db:fields")
    }

    @Test fun `F01 unknown metadata keys and mismatched row ids are refused`() {
        val s = stored()
        val (r, m) = StoryRows.of(s)
        assertEquals(s, StoryRows.read(r, m))
        refused(r, m + StoryMetaRow("mystery", "1"), "db:meta")
        val (r1, m1) = v1Rows()
        refused(r1, m1 + StoryMetaRow("mystery", "1"), "db:meta")
        for (kind in listOf("arc", "ent", "node", "fact", "choice", "unlock", "frontier", "ticket")) {
            val row = r.firstOrNull { it.kind == kind } ?: continue
            refused(r.map { if (it == row) it.copy(id = it.id + "x") else it }, m, "db:id")
        }
    }

    @Test fun `F01 a stored canon that breaks today's rules is refused after the upgrade`() {
        val s = stored()
        val w = s.nodes.first { it.src != null }
        val (r, m) = StoryRows.of(s.copy(nodes = s.nodes.map { if (it.id == w.id) it.copy(lang = "fr") else it }))
        refused(r, m, "db:invalid:node-lang")
        // A version-1 canon whose upgrade breaks the rules (a node depending on a node that does not exist).
        val old = v1()
        val first = old.nodes.first()
        val (r1, m1) = v1Rows(old.copy(nodes = old.nodes.map { if (it.id == first.id) it.copy(deps = listOf(mint(StoryRules.NODE))) else it }))
        refused(r1, m1, "db:invalid:node-ref")
        // An empty database stays an empty canon (no story).
        assertEquals(StoryState(), StoryRows.read(emptyList(), emptyList()))
    }

    // -------------------------------------------------------------------------------------- F03 ticket lifecycle

    /** A canon with one planned node and its desk history. */
    private fun withTickets(vararg states: String, nodeState: String = StoryRules.PLANNED): Pair<StoryState, String> {
        var s = StoryRules.ensureArc(StoryEngine.switchOn(StoryState(), t0), StoryRules.MAIN)
        val id = mint(StoryRules.NODE)
        s = StoryRules.plan(s, Node(id, StoryRules.MAIN, 1, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1))
        if (nodeState == StoryRules.PREPARED) s = StoryRules.prepare(s, id, "A synthetic line.", emptyList())
        if (nodeState == StoryRules.CANCELLED) s = s.copy(nodes = s.nodes.map { it.copy(state = StoryRules.CANCELLED) })
        s = s.copy(tickets = states.map { DeskTicket(mint(StoryRules.JOB), mint(StoryRules.ASSET), id, it) }).sorted()
        return s to id
    }

    @Test fun `F03 an open ticket is refused on an exhausted or no longer writable node`() {
        assertNull(StoryRules.problem(withTickets(StoryRules.TICKET_REFUSED, StoryRules.TICKET_OPEN).first))
        val bad = mapOf(
            "exhausted" to withTickets(StoryRules.TICKET_REFUSED, StoryRules.TICKET_REFUSED, StoryRules.TICKET_OPEN).first,
            "prepared" to withTickets(StoryRules.TICKET_OPEN, nodeState = StoryRules.PREPARED).first,
            "cancelled" to withTickets(StoryRules.TICKET_OPEN, nodeState = StoryRules.CANCELLED).first,
        )
        for ((name, s) in bad) {
            assertEquals(name, "ticket-open", StoryRules.problem(s))
            // Hostile stored rows and a hostile format-27 section are refused before anything uses them.
            val (r, m) = StoryRows.of(s)
            refused(r, m, "db:invalid:ticket-open")
            try { StoryBackup.decode(StoryBackup.encode(s), 28); fail(name) } catch (e: StoryError) { assertEquals("backup:ticket-open", e.code) }
            // P6-04a: the same canon in the format-27 spelling (story version 2) is refused the same way.
            try { StoryBackup.decode(StoryBackup.encodeV2(s.copy(version = 2)), 27); fail(name) } catch (e: StoryError) { assertEquals("backup:ticket-open", e.code) }
        }
        // A cancelled or refused ticket on such a node is history and stays valid.
        assertNull(StoryRules.problem(withTickets(StoryRules.TICKET_REFUSED, StoryRules.TICKET_REFUSED, StoryRules.TICKET_CANCELLED).first))
        assertNull(StoryRules.problem(withTickets(StoryRules.TICKET_CANCELLED, nodeState = StoryRules.CANCELLED).first))
    }

    @Test fun `F03 a pick cancels the branch and settles its open tickets in one change`() {
        var s = StoryEngine.switchOn(StoryState(), t0)
        s = StoryRules.ensureArc(s, StoryRules.MAIN)
        val ask = mint(StoryRules.NODE)
        s = StoryRules.plan(s, Node(ask, StoryRules.MAIN, 1, "SCENE", StoryRules.SCENE, StoryRules.PREPARED, 1, text = "A synthetic question."))
        s = StoryRules.addChoice(s, ask, listOf("bridge", "ford"))
        val cid = s.choices.single().id
        val lv = listOf(Trigger("level", listOf(2), StoryRules.MAIN, StoryRules.SCENE, t0 + 1, true))
        s = StoryRules.reconcile(s, lv, emptyList(), t0 + 2).first
        s = s.copy(ents = s.ents.map { it.copy(state = StoryRules.BOUND, node = ask) })
        s = StoryRules.reconcile(s, lv, emptyList(), t0 + 2).first
        val bridge = mint(StoryRules.NODE); val ford = mint(StoryRules.NODE)
        s = StoryRules.plan(s, Node(bridge, StoryRules.MAIN, 2, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1, route = Route(cid, "bridge")))
        s = StoryRules.plan(s, Node(ford, StoryRules.MAIN, 3, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1, route = Route(cid, "ford")))
        var d = StoryDesk.Desk()
        d = StoryDesk.request(s, d, bridge, ::mint)!!.first
        d = StoryDesk.request(s, d, ford, ::mint)!!.first
        s = s.copy(tickets = d.tickets).sorted()
        assertNull(StoryRules.problem(s))
        // The rule function itself: the cancelled node and its ticket change together, so its result is always valid.
        val (out, cancelled) = StoryRules.choose(s, cid, "ford", t0 + 3)
        assertEquals(listOf(bridge), cancelled)
        assertNull(StoryRules.problem(out))
        assertEquals(StoryRules.TICKET_CANCELLED, out.tickets.single { it.node == bridge }.state)
        assertEquals(StoryRules.TICKET_OPEN, out.tickets.single { it.node == ford }.state)
        assertNull(StoryRules.transitionProblem(s, out))
        // The engine's pick returns the same canon and names the job for the queue to cancel.
        val c = StoryEngine.chooseStored(s, cid, "ford", t0 + 3)
        assertEquals(out, c.state)
        assertEquals(listOf(d.tickets.single { it.node == bridge }.job), c.cancelJobs)
        // A canon that cancels the node but keeps its ticket open is refused.
        assertEquals("ticket-open", StoryRules.problem(out.copy(tickets = s.tickets)))
    }

    // -------------------------------------------------------------------------------------- F02 restore race

    /** story.db in memory, with the Room store's write rules and the rows' strict reading. */
    private class MemStore : StoryStore {
        var rows: List<StoryRow> = emptyList(); var meta: List<StoryMetaRow> = emptyList()
        var db = false
        var writes = 0
        var onVersion: () -> Unit = {}
        var onRead: () -> Unit = {}
        override suspend fun read(): StoryState { onRead(); return StoryRows.read(rows, meta) }
        override suspend fun storedVersion(): Int { onVersion(); return StoryRows.storedVersion(meta) }
        override suspend fun write(new: StoryState) {
            StoryRules.transitionProblem(read(), new.sorted())?.let { throw StoryError("write:$it") }
            put(new); writes++
        }
        override suspend fun replaceForRestore(s: StoryState) { StoryRules.problem(s.sorted())?.let { throw StoryError("restore:$it") }; put(s) }
        fun put(s: StoryState) { db = true; if (s.isEmpty) { rows = emptyList(); meta = emptyList() } else StoryRows.of(s.sorted()).let { rows = it.first; meta = it.second } }
    }

    private class Rig {
        val lock = Mutex()
        val epoch = RestoreEpoch()
        val st = MemStore()
        var copies = 0
        var duringCopy: suspend () -> Unit = {}
        var onExists: () -> Unit = {}
        val sw = StorySwitch(lock, epoch, { onExists(); st.db }, { st.db = true; st }) { duringCopy(); copies++ }
        /** A whole restore, as the phone does it: guard on, canon replaced under the story lock, guard off. */
        suspend fun restore(s: StoryState) { epoch.active = true; lock.withLock { st.replaceForRestore(s) }; epoch.active = false }
        /** The same, when the story lock can't be taken here (it is held by the caller). */
        fun restoreNow(s: StoryState) { epoch.active = true; st.put(s); epoch.active = false }
    }

    /** What the owner restores: a valid version-2 canon with the engine off. */
    private fun backup(): StoryState = SyntheticWorld.build(StoryState(), t0 + 3 * day, listOf(9004L, 9005L, 9006L))

    private fun Rig.seedV1() { val (r, m) = v1Rows(); st.rows = r; st.meta = m; st.db = true }

    private suspend fun abandoned(block: suspend () -> Unit) {
        try { block(); fail("not abandoned") } catch (e: StoryError) { assertEquals("restore-active", e.code) }
    }

    @Test fun `F02 the version-2 rewrite happens once, after one copy`() = runBlocking {
        val g = Rig().apply { seedV1() }
        g.sw.upgradeIfNeeded()
        // P6-04a (D403): a version-1 database is rewritten straight as today's version (3), still once and after one copy.
        assertEquals(1, g.copies); assertEquals(1, g.st.writes); assertEquals(StoryState.VERSION, StoryRows.storedVersion(g.st.meta))
        assertEquals(v1().copy(version = StoryState.VERSION), g.st.read())
        g.sw.upgradeIfNeeded()
        assertEquals(1, g.copies); assertEquals(1, g.st.writes)
    }

    @Test fun `F02 a restore during the inspection stops the rewrite before the copy`() = runBlocking {
        val g = Rig().apply { seedV1() }
        val b = backup()
        g.st.onVersion = { g.st.onVersion = {}; g.epoch.active = true; launch { g.lock.withLock { g.st.replaceForRestore(b) }; g.epoch.active = false } }
        abandoned { g.sw.upgradeIfNeeded() }
        while (g.epoch.active) kotlinx.coroutines.yield()
        assertEquals(0, g.copies); assertEquals(0, g.st.writes); assertEquals(b, g.st.read())
    }

    @Test fun `F02 a restore during the copy abandons the rewrite`() = runBlocking {
        val g = Rig().apply { seedV1() }
        val b = backup()
        g.duringCopy = { g.duringCopy = {}; g.restore(b) }
        abandoned { g.sw.upgradeIfNeeded() }
        assertEquals(0, g.st.writes); assertEquals(b, g.st.read())
    }

    @Test fun `F02 a restore that starts after the copy abandons the rewrite before the write`() = runBlocking {
        val g = Rig().apply { seedV1() }
        val b = backup()
        g.duringCopy = { g.duringCopy = {}; g.epoch.active = true; launch { g.lock.withLock { g.st.replaceForRestore(b) }; g.epoch.active = false } }
        abandoned { g.sw.upgradeIfNeeded() }
        while (g.epoch.active) kotlinx.coroutines.yield()
        assertEquals(0, g.st.writes); assertEquals(b, g.st.read())
    }

    @Test fun `F02 the switch-on copies first and stamps the clock once`() = runBlocking {
        val g = Rig().apply { seedV1() }
        assertTrue(g.sw.engineOn(t0 + 5 * day))
        assertEquals(1 + 1, g.copies) // the rewrite's copy, then the switch-on's
        assertEquals(t0 + 5 * day, g.st.read().scenesFrom)
        assertTrue(g.sw.engineOn(t0 + 9 * day))
        assertEquals(2, g.copies); assertEquals(t0 + 5 * day, g.st.read().scenesFrom)
        // No story.db: nothing to protect, so no copy (D448).
        val e = Rig()
        assertTrue(e.sw.engineOn(t0)); assertEquals(0, e.copies); assertEquals(t0, e.st.read().scenesFrom)
        // A restore running: refused, nothing touched.
        val r = Rig().apply { seedV1() }
        r.epoch.active = true
        assertFalse(r.sw.engineOn(t0)); assertEquals(0, r.copies); assertEquals(0, r.st.writes)
    }

    @Test fun `F02 a restore during the switch-on copy leaves the restored story off`() = runBlocking {
        val g = Rig()
        g.st.put(StoryRules.activate(StoryState(), t0))
        val b = backup()
        g.duringCopy = { g.duringCopy = {}; g.restore(b) }
        assertFalse(g.sw.engineOn(t0 + 5 * day))
        assertEquals(b, g.st.read()); assertEquals(0L, g.st.read().scenesFrom)
    }

    @Test fun `F02 a restore that creates the story while a phone without one switches on is not overwritten`() = runBlocking {
        val g = Rig()
        val b = backup()
        g.onExists = { g.onExists = {}; g.restoreNow(b) }
        assertFalse(g.sw.engineOn(t0 + 5 * day))
        assertEquals(b, g.st.read()); assertEquals(0, g.st.writes)
    }

    @Test fun `F02 a restore that starts just before the switch-on write abandons it`() = runBlocking {
        val g = Rig().apply { st.put(StoryRules.activate(StoryState(), t0)) }
        val b = backup()
        g.duringCopy = { g.duringCopy = {}; g.epoch.active = true; launch { g.lock.withLock { g.st.replaceForRestore(b) }; g.epoch.active = false } }
        assertFalse(g.sw.engineOn(t0 + 5 * day))
        while (g.epoch.active) kotlinx.coroutines.yield()
        assertEquals(0, g.st.writes); assertEquals(b, g.st.read())
    }
}
