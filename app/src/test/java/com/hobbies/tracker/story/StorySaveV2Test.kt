package com.hobbies.tracker.story

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.backup.RestoreEngine
import com.hobbies.tracker.backup.RestoreResult
import com.hobbies.tracker.backup.SaveStores
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

/**
 * P6-01a turn 2 (D241, D243, D447, D448; design `reports/P6-01_P6-04_design.md` §3.1, AC2–AC4): story version 2 in
 * story.db and in backup format 27: the D241 node fields, `scenesFrom`, the desk tickets, the version-1 upgrade path and
 * the stored engine pass. Synthetic data only (made-up titles and hero).
 */
class StorySaveV2Test {
    private val t0 = 1_800_000_000_000L
    private val day = 86_400_000L
    private var n = 0
    private fun mint(kind: String) = kind + "_" + "7a" + "%030x".format(++n)
    private val titles = listOf(9001L, 9002L)

    private fun finish(item: Long, at: Long, live: Boolean = true) = Trigger("finish", listOf(item, 1), StoryRules.titleArc(item), StoryRules.CHAPTER, at, live)
    private fun inputs(triggers: List<Trigger> = emptyList(), events: List<SceneTriggers.Event> = emptyList(), now: Long = t0 + 10 * day) =
        StoryEngine.Inputs(triggers, events, 0, titles.map { Frontier(it, 1, 1000.0) }, titles, "Ilse", "Cinder",
            companionOf = { null }, titleName = { "Made-up Tale $it" }, now = now)

    /** A story with the engine on and one stored pass (text with `src`, tickets, a scene). */
    private fun stored(): StoryState {
        val s = StoryEngine.switchOn(StoryState(), t0)
        val inp = inputs(listOf(finish(9001, t0 + day)), listOf(SceneTriggers.Event("level", "level:5", t0 + 2 * day)))
        return StoryEngine.passStored(s, inp, StoryEngine.MockStoryWriter, StoryEngine.Tries.NONE, ::mint).state
    }

    /** A P5-01 canon (version 1, no D241/D447 field used). */
    private fun v1(): StoryState = SyntheticWorld.build(StoryState(), t0, listOf(9001L, 9002L, 9003L)).copy(version = 1)

    // ------------------------------------------------------------------------------------------ the stored pass

    @Test fun `a stored pass keeps text, provenance and tickets together and settles`() {
        val s = stored()
        assertNull(StoryRules.problem(s))
        assertTrue(s.scenesFrom > 0)
        val written = s.nodes.filter { it.src != null }
        assertTrue(written.isNotEmpty())
        // Every written beat names its own stored ticket and the validator version that passed it.
        for (w in written) {
            assertEquals(DraftCheck.VERSION, w.src!!.check)
            assertTrue(s.tickets.any { it.job == w.src.job && it.node == w.id && it.state == StoryRules.TICKET_STORED })
        }
        assertEquals(written.size, s.tickets.count { it.state == StoryRules.TICKET_STORED })
        assertTrue(s.tickets.none { it.state == StoryRules.TICKET_OPEN })
        // Local scenes carry no provenance (no writer job).
        assertTrue(s.nodes.filter { it.kind == "SCENE" }.all { it.src == null })
        // Settles: passes over its own result end with no change at all.
        var cur = s
        repeat(6) { cur = StoryEngine.passStored(cur, inputs(listOf(finish(9001, t0 + day)), listOf(SceneTriggers.Event("level", "level:5", t0 + 2 * day))), StoryEngine.MockStoryWriter, StoryEngine.Tries.NONE, ::mint).state }
        val again = StoryEngine.passStored(cur, inputs(listOf(finish(9001, t0 + day)), listOf(SceneTriggers.Event("level", "level:5", t0 + 2 * day))), StoryEngine.MockStoryWriter, StoryEngine.Tries.NONE, ::mint)
        assertEquals(cur, again.state); assertEquals(0, again.planned); assertEquals(0, again.stored)
        assertNull(StoryRules.transitionProblem(s, cur))
    }

    @Test fun `the engine is off until switched on, and scenes count only from its clock`() {
        val off = StoryRules.activate(StoryState(), t0)
        val p = StoryEngine.passStored(off, inputs(listOf(finish(9001, t0 + day))), StoryEngine.MockStoryWriter, StoryEngine.Tries.NONE, ::mint)
        assertEquals(off, p.state); assertEquals(0, p.planned)
        // Switched on later: an achievement before the clock earns no scene, one after it does.
        val on = StoryEngine.switchOn(off, t0 + 5 * day)
        assertEquals(t0, on.storyFrom); assertEquals(t0 + 5 * day, on.scenesFrom)
        val ev = listOf(SceneTriggers.Event("level", "level:3", t0 + day), SceneTriggers.Event("level", "level:4", t0 + 6 * day))
        val q = StoryEngine.passStored(on, inputs(events = ev), StoryEngine.MockStoryWriter, StoryEngine.Tries.NONE, ::mint)
        assertEquals(1, q.scenes().size)
        // The clock is set once: switching on again keeps it; a write that moves it is refused.
        assertEquals(on, StoryEngine.switchOn(on, t0 + 9 * day))
        assertEquals("scenesFrom", StoryRules.transitionProblem(q.state, q.state.copy(scenesFrom = t0 + 7 * day)))
        // A clock on a story that is off is invalid.
        assertEquals("scenes-from", StoryRules.problem(StoryState(scenesFrom = t0)))
    }

    @Test fun `tries, stored jobs and duplicate deliveries survive a restart`() {
        val s0 = StoryEngine.switchOn(StoryState(), t0)
        val refuse = StoryEngine.Writer { _, _ -> "{\"text\":\"\"}" }
        // Two passes with a refusing writer, the canon "restarted" (rebuilt from its rows) in between.
        val a = StoryEngine.passStored(s0, inputs(), refuse, StoryEngine.Tries.NONE, ::mint).state
        val aRows = StoryRows.of(a)
        val a2 = StoryRows.read(aRows.first, aRows.second)
        assertEquals(a, a2)
        val b = StoryEngine.passStored(a2, inputs(), refuse, StoryEngine.Tries.NONE, ::mint).state
        val beats = b.nodes.filter { it.kind != "SCENE" }.map { it.id }
        assertTrue(beats.isNotEmpty())
        for (id in beats) assertEquals(StoryDesk.MAX_TRIES, b.tickets.count { it.node == id && it.state == StoryRules.TICKET_REFUSED })
        // A third pass asks nothing more for those beats (D154: no blind resend), even with a writer that would pass.
        val c = StoryEngine.passStored(b, inputs(), StoryEngine.MockStoryWriter, StoryEngine.Tries.NONE, ::mint)
        assertEquals(b.tickets.size, c.state.tickets.size)
        // A stored result delivered again is a no-op, even to a desk that lost its tickets (the node's `src` is checked).
        val s = stored()
        val job = s.nodes.first { it.src != null }.src!!.job
        assertEquals(StoryDesk.Outcome.DUPLICATE, StoryDesk.receive(s, StoryDesk.Desk(s.tickets), job, "{\"text\":\"Other.\"}", emptyList(), ::mint).outcome)
        assertEquals(StoryDesk.Outcome.DUPLICATE, StoryDesk.receive(s, StoryDesk.Desk(), job, "{\"text\":\"Other.\"}", emptyList(), ::mint).outcome)
    }

    @Test fun `a pick on a stored canon cancels the open requests of the cancelled branch and keeps them (AC2)`() {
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
        var d = StoryDesk.Desk(s.tickets)
        d = StoryDesk.request(s, d, bridge, ::mint)!!.first
        d = StoryDesk.request(s, d, ford, ::mint)!!.first
        s = s.copy(tickets = d.tickets).sorted()
        assertNull(StoryRules.problem(s))
        val c = StoryEngine.chooseStored(s, cid, "ford", t0 + 3)
        assertEquals(1, c.cancelJobs.size)
        val t = c.state.tickets.single { it.job == c.cancelJobs.single() }
        assertEquals(StoryRules.TICKET_CANCELLED, t.state); assertEquals(bridge, t.node)
        assertEquals(StoryRules.TICKET_OPEN, c.state.tickets.single { it.node == ford }.state)
        assertNull(StoryRules.transitionProblem(s, c.state))
        // A cancelled request is not a try.
        assertEquals(null, StoryDesk.Desk(c.state.tickets).tries[bridge])
    }

    // ------------------------------------------------------------------------------------------ rules

    @Test fun `invalid D241 fields and tickets are refused`() {
        val s = stored()
        val w = s.nodes.first { it.src != null }
        val stTicket = s.tickets.first { it.state == StoryRules.TICKET_STORED }
        fun node(f: (Node) -> Node) = s.copy(nodes = s.nodes.map { if (it.id == w.id) f(it) else it })
        val bad = mapOf(
            "lang" to node { it.copy(lang = "fr") },
            "src job" to node { it.copy(src = Src("job_x", 2)) },
            "src check" to node { it.copy(src = Src(it.src!!.job, DraftCheck.VERSION + 1)) },
            "src without ticket" to node { it.copy(src = Src(mint(StoryRules.JOB), DraftCheck.VERSION)) },
            "panel asset" to node { it.copy(panels = listOf(Panel(asset = "snd_" + "1".repeat(32)))) },
            "panel speaker" to node { it.copy(panels = listOf(Panel(lines = listOf(PanelLine(" ", "Hi."))))) },
            "too many panels" to node { it.copy(panels = List(StoryRules.MAX_PANELS + 1) { Panel() }) },
            "ticket dup job" to s.copy(tickets = (s.tickets + stTicket.copy(target = mint(StoryRules.ASSET))).sortedBy { it.job }),
            "ticket bad state" to s.copy(tickets = s.tickets.map { if (it == stTicket) it.copy(state = "DONE") else it }),
            "ticket unknown node" to s.copy(tickets = (s.tickets + DeskTicket(mint(StoryRules.JOB), mint(StoryRules.ASSET), mint(StoryRules.NODE), StoryRules.TICKET_REFUSED)).sortedBy { it.job }),
            "two open" to s.copy(tickets = (s.tickets + List(2) { DeskTicket(mint(StoryRules.JOB), mint(StoryRules.ASSET), w.id, StoryRules.TICKET_OPEN) }).sortedBy { it.job }),
            "three tries" to s.copy(tickets = (s.tickets + List(3) { DeskTicket(mint(StoryRules.JOB), mint(StoryRules.ASSET), w.id, StoryRules.TICKET_REFUSED) }).sortedBy { it.job }),
            "old version" to s.copy(version = 1),
        )
        for ((name, b) in bad) assertNotNull(name, StoryRules.problem(b.sorted()))
        // A good panel script passes.
        assertNull(StoryRules.problem(node { it.copy(panels = listOf(Panel(mint(StoryRules.ASSET), "A lantern on a road.", "Night.", listOf(PanelLine("hero", "Onward."))))) }))
        // Transitions: a ticket is never forgotten and a settled one never changes; an unlocked node's D241 fields stay.
        assertEquals("ticket-removed", StoryRules.transitionProblem(s, s.copy(tickets = s.tickets - stTicket)))
        assertEquals("ticket-changed", StoryRules.transitionProblem(s, s.copy(tickets = s.tickets.map { if (it == stTicket) it.copy(state = StoryRules.TICKET_REFUSED) else it })))
        val read = s.nodes.first { StoryRules.unlocked(it) }
        assertEquals("node-changed", StoryRules.transitionProblem(s, s.copy(nodes = s.nodes.map { if (it.id == read.id) it.copy(lang = "en", panels = listOf(Panel())) else it })))
    }

    // ------------------------------------------------------------------------------------------ story.db rows (D448)

    @Test fun `story db rows round trip version 2 and upgrade a version-1 database`() {
        val s = stored()
        val (rows, meta) = StoryRows.of(s)
        assertEquals(s, StoryRows.read(rows, meta))
        assertEquals(StoryState.VERSION, StoryRows.storedVersion(meta))  // P6-04a: rows are written as version 3 now
        // A P5-01 database: version 1, rows without the new fields. Read as version 2 with defaults.
        val old = v1()
        val (r1, m1) = StoryRows.of(old)
        val stripped = r1.map { if (it.kind == "node") it.copy(json = it.json.replace(Regex(",\"lang\":\"en\",\"src\":null,\"panels\":\\[\\]"), "")) else it }
        assertTrue(stripped.filter { it.kind == "node" }.none { it.json.contains("\"lang\"") })
        assertEquals(1, StoryRows.storedVersion(m1))
        val up = StoryRows.read(stripped, m1)
        assertEquals(StoryState.VERSION, up.version); assertEquals(old.copy(version = StoryState.VERSION), up)
        assertNull(StoryRules.problem(up))
        // A version-1 database never has tickets or a scene clock; an unknown row kind or a future version is refused.
        val ticket = StoryRows.of(stored()).first.first { it.kind == "ticket" }
        for ((r, m) in listOf(
            (stripped + ticket) to m1, stripped to (m1 + StoryMetaRow("scenesFrom", "5")),
            (stripped + StoryRow("mystery", "x", "{}")) to m1, stripped to m1.map { if (it.key == "version") it.copy(value = "4") else it },
        )) try { StoryRows.read(r, m); fail("refused") } catch (e: StoryError) { assertTrue(e.code.startsWith("db:")) }
    }

    // ------------------------------------------------------------------------------------------ backup format 27 (AC4)

    private class Phone(var story: StoryState = StoryState(), var hero: RpgState = RpgState()) : SaveStores {
        var items = listOf(Item(id = 1, title = "Test 1", type = MediaType.MANGA, moment = Moment.QUICK, description = "Synthetic test title"))
        var logs = emptyList<LogEntry>(); var settings = PortableSettings(dailyGoal = 2)
        override suspend fun readItems() = items
        override suspend fun readLogs() = logs
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>) { this.items = items; this.logs = logs }
        override suspend fun readSettings() = settings
        override suspend fun writeSettings(s: PortableSettings) { settings = s.over(settings) }
        override suspend fun readHero() = hero
        override suspend fun writeHero(s: RpgState) { hero = s }
        override suspend fun readStory() = story
        override suspend fun replaceStory(s: StoryState) { story = s }
    }

    private fun tmp() = Files.createTempDirectory("story2").toFile()

    @Test fun `format 27 round trip carries every new field and an older app refuses it`() = runBlocking {
        val s = stored().let { st ->
            val w = st.nodes.first { it.state == StoryRules.PREPARED && it.src != null }
            st.copy(nodes = st.nodes.map { if (it.id == w.id) it.copy(panels = listOf(Panel(mint(StoryRules.ASSET), "A lantern.", "Night.", listOf(PanelLine("hero", "Onward."))))) else it })
        }
        assertNull(StoryRules.problem(s))
        val backup = RestoreEngine(Phone(s), tmp(), true, "t").snapshot()
        assertEquals(BackupFormat.CURRENT, backup.version); assertEquals(33, BackupFormat.CURRENT) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3)
        val text = BackupFormat.encode(backup)
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        val b = Phone()
        assertTrue(RestoreEngine(b, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
        assertEquals(s, b.story)
        assertTrue(b.story.tickets.isNotEmpty() && b.story.scenesFrom > 0 && b.story.nodes.any { it.panels.isNotEmpty() })
        // A format-26 app refuses the file before anything changes ("made by a newer version").
        assertTrue(BackupCheck.inspect(text, true, current = 26) is Inspection.Problem)
        // A version-2 section relabelled as format 26 is refused (an older format holds version 1 only).
        val as26 = BackupFormat.encode(BackupFormat.seal(backup.copy(version = 26, checksum = null)))
        assertTrue(BackupCheck.inspect(as26, true) is Inspection.Problem)
        // P6-04a: today's section (story version 3) relabelled as format 27 is refused too (27 holds version 2 only).
        val as27 = BackupFormat.encode(BackupFormat.seal(backup.copy(version = 27, checksum = null)))
        assertTrue(BackupCheck.inspect(as27, true) is Inspection.Problem)
    }

    @Test fun `every older story format restores into version 2 exactly, and a mixed or altered section is refused`() = runBlocking {
        val old = v1()
        val section = StoryBackup.encodeV1(old)
        assertEquals(JsonPrimitive(1), section.jsonObject["version"])
        assertFalse(section.jsonObject.containsKey("tickets") || section.jsonObject.containsKey("scenesFrom"))
        val base = RestoreEngine(Phone(), tmp(), true, "t").snapshot()
        for (format in 16..26) {
            val d = BackupFormat.seal(base.copy(version = format, checksum = null, extras = base.extras + (BackupFormat.EXTRA_STORY to section)))
            val ok = BackupCheck.inspect(BackupFormat.encode(d), true) as? Inspection.Ok ?: fail("format $format refused") as Nothing
            val phone = Phone()
            assertTrue("format $format", RestoreEngine(phone, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
            assertEquals("format $format", old.copy(version = StoryState.VERSION), phone.story)
        }
        // The same version-1 section in a format-27 file is refused, and so is a version-1 section that carries a new field.
        val o = section.jsonObject
        val node0 = (o["nodes"] as JsonArray)[0].jsonObject
        val altered = listOf(
            27 to section,
            26 to JsonObject(o + ("scenesFrom" to JsonPrimitive(5))),
            26 to JsonObject(o + ("tickets" to JsonArray(emptyList()))),
            26 to JsonObject(o + ("nodes" to JsonArray(listOf(JsonObject(node0 + ("lang" to JsonPrimitive("en")))) + (o["nodes"] as JsonArray).drop(1)))),
            26 to JsonObject(o + ("version" to JsonPrimitive(2))),
        )
        for ((format, sec) in altered) {
            val d = BackupFormat.seal(base.copy(version = format, checksum = null, extras = base.extras + (BackupFormat.EXTRA_STORY to sec)))
            assertTrue("format $format", BackupCheck.inspect(BackupFormat.encode(d), true) is Inspection.Problem)
            try { StoryBackup.decode(sec, format); fail("decoded") } catch (e: StoryError) { assertTrue(e.code.startsWith("backup:")) }
        }
    }

    // ------------------------------------------------------------------------------------------ golden files from P5-01 code

    /** Written once by the code before this batch (commit 3474456, P5-01's encoder) and never regenerated: pinned by hash. */
    private fun golden(name: String): String {
        val bytes = javaClass.classLoader!!.getResource("p601a/$name")!!.readBytes()
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("$name was changed", PINNED.getValue(name), sha)
        return String(bytes, Charsets.UTF_8)
    }
    private val PINNED = mapOf(
        "story-v1-section.json" to "baa7ba1ca7a5c369aa1be5ce3ce8813773087d79853d96d5a98cd2487f1abd86",
        "story-v1-rows.tsv" to "4ad3a1d569acff4242c09e68bed788b1b51e41a73fc5bb6b737b591ed6d22ef5",
        "story-v1-meta.tsv" to "6e60a5809e34112eb749c48a11cc35abc35e5bc90468f8ddf5ace7be940cd5e0",
    )

    @Test fun `a story section and story db written by the old code read back as version 2 (review A F1, B F1)`() = runBlocking {
        val section = kotlinx.serialization.json.Json.parseToJsonElement(golden("story-v1-section.json"))
        val rows = golden("story-v1-rows.tsv").lines().filter { it.isNotBlank() }.map { l -> l.split('\t', limit = 3).let { StoryRow(it[0], it[1], it[2]) } }
        val meta = golden("story-v1-meta.tsv").lines().filter { it.isNotBlank() }.map { l -> l.split('\t').let { StoryMetaRow(it[0], it[1]) } }
        val fromRows = StoryRows.read(rows, meta)
        assertEquals(1, StoryRows.storedVersion(meta)); assertEquals(StoryState.VERSION, fromRows.version)
        assertNull(StoryRules.problem(fromRows))
        val base = RestoreEngine(Phone(), tmp(), true, "t").snapshot()
        for (format in 16..26) {
            assertEquals("format $format", fromRows, StoryBackup.decode(section, format))
            val d = BackupFormat.seal(base.copy(version = format, checksum = null, extras = base.extras + (BackupFormat.EXTRA_STORY to section)))
            val ok = BackupCheck.inspect(BackupFormat.encode(d), true) as? Inspection.Ok ?: fail("format $format refused") as Nothing
            val phone = Phone()
            assertTrue(RestoreEngine(phone, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
            assertEquals("format $format", fromRows, phone.story)
        }
        // The same old section in a format-27 file is refused; the rewrite as version 2 passes the write rules.
        try { StoryBackup.decode(section, 27); fail("decoded") } catch (e: StoryError) { assertEquals("backup:version", e.code) }
        assertNull(StoryRules.transitionProblem(fromRows, fromRows))
        val (r2, m2) = StoryRows.of(fromRows)
        assertEquals(StoryState.VERSION, StoryRows.storedVersion(m2)); assertEquals(fromRows, StoryRows.read(r2, m2))
    }

    @Test fun `an owner revision clears the writer provenance (review B F2)`() {
        var s = stored()
        val read = s.nodes.first { StoryRules.unlocked(it) && it.src != null }
        s = StoryRules.revise(s, read.id, "A synthetic fix.", emptyList(), "typo", true, t0 + 20 * day)
        assertNull(s.node(read.id)!!.src)
        assertNull(StoryRules.problem(s))
    }
}
