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
import com.hobbies.tracker.data.RestoreEpoch
import com.hobbies.tracker.rpg.Encounter
import com.hobbies.tracker.rpg.EncounterBoss
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.Json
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
 * P6-04a save part (D244, D247 C, D403; design `reports/P6-01_P6-04_design.md` §3.2, AC4 and AC8): the characters'
 * memories in story version 3 (story.db and backup format 28), the upgrade from version 2 (format 27, golden files written
 * by the code before this batch) and version 1, the memory rules, tombstones across a restore, and what is remembered.
 * Synthetic data only (made-up titles, hero and bosses).
 */
class StoryMemoryTest {
    private val t0 = 1_800_000_000_000L
    private val day = 86_400_000L
    private var n = 0
    private fun mint() = "mem_" + "9c" + "%030x".format(++n)
    private fun mintK(kind: String) = kind + "_" + "9d" + "%030x".format(++n)

    private fun mem(id: String = mint(), character: String = "hero", source: String = "finish", ref: String = "finish:$n", at: Long = t0 + day,
                    summary: String = "The day the tale of Made-up Tale closed behind us.", state: String = StoryRules.MEM_ACTIVE) =
        StoryMemory(id, character, source, ref, at, if (state == StoryRules.MEM_DELETED) "" else summary, Memories.scopeOf(source), state)

    /** A story with the engine on, a stored pass (tickets, provenance, a scene) and a few memories. */
    private fun canon(): StoryState {
        val s = StoryEngine.switchOn(StoryState(), t0)
        val inp = StoryEngine.Inputs(listOf(Trigger("finish", listOf(9001L, 1), StoryRules.titleArc(9001), StoryRules.CHAPTER, t0 + day, true)),
            listOf(SceneTriggers.Event("level", "level:5", t0 + 2 * day)), 0, listOf(Frontier(9001, 1, 1000.0)), listOf(9001L), "Ilse", "Cinder",
            companionOf = { null }, titleName = { "Made-up Tale $it" }, now = t0 + 10 * day)
        val st = StoryEngine.passStored(s, inp, StoryEngine.MockStoryWriter, StoryEngine.Tries.NONE, ::mintK).state
        return st.copy(memoriesFrom = t0, memories = listOf(mem(), mem(source = "talk", ref = "talk:ask.next:2027-01-16", summary = "We wondered together what lies ahead."),
            mem(source = "bookmark", ref = "hero.calm.open.day.1@${t0 + day}", summary = "Ilse once told us: \"Onward.\""), mem(state = StoryRules.MEM_DELETED))).sorted()
    }

    // ------------------------------------------------------------------------------------------ the rules (D403)

    @Test fun `a valid memory book passes and every broken memory is refused`() {
        val s = canon()
        assertNull(StoryRules.problem(s))
        val m = s.memories.first { it.state == StoryRules.MEM_ACTIVE && it.source == "finish" }
        fun with(f: (StoryMemory) -> StoryMemory) = s.copy(memories = s.memories.map { if (it.id == m.id) f(it) else it }).sorted()
        val bad = mapOf(
            "id not minted" to with { it.copy(id = "mem-1") }, "other kind" to with { it.copy(id = "snd_" + it.id.substringAfter('_')) },
            "character" to with { it.copy(character = "boss") }, "source" to with { it.copy(source = "prayer") },
            "scope" to with { it.copy(scope = "personal") }, "state" to with { it.copy(state = "GONE") },
            "time" to with { it.copy(at = 0) }, "ref" to with { it.copy(ref = "") }, "ref line" to with { it.copy(ref = "a\nb") },
            "long ref" to with { it.copy(ref = "x".repeat(201)) },
            "blank summary" to with { it.copy(summary = " ") }, "long summary" to with { it.copy(summary = "y".repeat(141)) },
            "two lines" to with { it.copy(summary = "a\nb") }, "untrimmed" to with { it.copy(summary = " a") },
            "deleted with text" to with { it.copy(state = StoryRules.MEM_DELETED) },
            "no clock" to s.copy(memoriesFrom = 0), "negative clock" to s.copy(memoriesFrom = -1),
            "same event twice" to s.copy(memories = s.memories + m.copy(id = mint())).sorted(),
            "same id twice" to s.copy(memories = s.memories + m.copy(ref = "other")),
            "out of order" to s.copy(memories = s.memories.reversed()),
        )
        for ((name, b) in bad) assertNotNull(name, StoryRules.problem(b))
        // A memory book on its own (no story switched on) is valid: talk works without the story.
        assertNull(StoryRules.problem(StoryState(memoriesFrom = t0, memories = listOf(mem()))))
    }

    @Test fun `a normal write never forgets, changes or brings back a memory, and only an active one is edited`() {
        val s = canon()
        val a = s.memories.first { it.state == StoryRules.MEM_ACTIVE }
        val d = s.memories.first { it.state == StoryRules.MEM_DELETED }
        fun to(f: (StoryMemory) -> StoryMemory?) = s.copy(memories = s.memories.mapNotNull { f(it) }).sorted()
        assertEquals("mem-removed", StoryRules.transitionProblem(s, to { if (it.id == a.id) null else it }))
        assertEquals("mem-removed", StoryRules.transitionProblem(s, to { if (it.id == d.id) null else it }))
        for (f in listOf<(StoryMemory) -> StoryMemory>({ it.copy(ref = "x") }, { it.copy(at = it.at + 1) }, { it.copy(character = "all") }, { it.copy(source = "boss") }))
            assertEquals("mem-changed", StoryRules.transitionProblem(s, to { if (it.id == a.id) f(it) else it }))
        assertEquals("mem-undeleted", StoryRules.transitionProblem(s, to { if (it.id == d.id) it.copy(state = StoryRules.MEM_ACTIVE, summary = "Back.") else it }))
        assertEquals("memories-from", StoryRules.transitionProblem(s, s.copy(memoriesFrom = t0 + 1)))
        // Allowed: edit an active one, delete one, add one.
        assertNull(StoryRules.transitionProblem(s, Memories.edit(s, a.id, "A better note.")))
        assertNull(StoryRules.transitionProblem(s, Memories.delete(s, a.id)))
        assertNull(StoryRules.transitionProblem(s, s.copy(memories = s.memories + mem()).sorted()))
        // The pure functions never produce what the rules refuse.
        assertEquals(s, Memories.edit(s, d.id, "Not allowed."))
        assertEquals(s, Memories.edit(s, a.id, "   "))
        assertEquals("One line only.", Memories.edit(s, a.id, "One line\nonly.").memories.first { it.id == a.id }.summary)
        assertEquals(s, Memories.edit(s, a.id, "Earn more gold!"))  // reward words are refused, like every line
        val del = Memories.delete(s, a.id).memories.first { it.id == a.id }
        assertEquals("" to StoryRules.MEM_DELETED, del.summary to del.state)
    }

    // ------------------------------------------------------------------------------------------ what is remembered

    private val items = listOf(
        Item(id = 9001, title = "Made-up Tale", type = MediaType.MANGA, moment = Moment.QUICK, description = "Synthetic"),
        Item(id = 9002, title = "Gold Rush Saga", type = MediaType.MANGA, moment = Moment.QUICK, description = "Synthetic"),
    )
    private fun log(id: Long, item: Long, at: Long, kind: String) = LogEntry(id = id, itemId = item, moment = Moment.QUICK, type = MediaType.MANGA, at = at, minutes = 5, units = 1.0, kind = kind)

    @Test fun `significant events after the clock are remembered once, never before it, never a tombstoned one`() {
        val hero = RpgState().let { h -> h.copy(stable = h.stable.copy(encounters = mapOf("9001" to listOf(
            Encounter(id = "enc:9001:1:1", item = 9001, state = Encounters.WON, wonAt = t0 + 3 * day, boss = EncounterBoss(name = "the Lantern Warden")),
            Encounter(id = "enc:9001:1:2", item = 9001, state = Encounters.WON, wonAt = t0 + 3 * day, legacy = true, boss = EncounterBoss(name = "Old")),
        )))) }
        val logs = listOf(log(1, 9001, t0 - day, "FINISH"), log(2, 9001, t0 + 2 * day, "FINISH"), log(3, 9002, t0 + 2 * day, "FINISH"), log(4, 9001, t0 + 2 * day, "PLUS"))
        val ev = Memories.events(hero, items, logs, StoryState())
        // A finish per FINISH log (a title whose name holds a reward word is left out), the real boss win (not the rollout one).
        assertEquals(setOf("finish:1", "finish:2", "boss:enc:9001:1:1"), ev.map { it.ref }.toSet())
        var s = Memories.start(StoryState(), t0)
        s = Memories.remember(s, ev, emptySet(), ::mint)
        assertEquals(setOf("finish:2", "boss:enc:9001:1:1"), s.memories.map { it.ref }.toSet())  // the finish before the clock is not
        assertNull(StoryRules.problem(s))
        assertTrue(s.memories.all { it.scope == "story" && it.summary.length <= Memories.MAX_SUMMARY })
        assertTrue(s.memories.any { it.summary.contains("the Lantern Warden") })
        // Again: nothing new. A deleted one is never remembered again, also after a restore lost it (device tombstones).
        assertEquals(s, Memories.remember(s, ev, emptySet(), ::mint))
        val f = s.memories.first { it.ref == "finish:2" }
        val tombs = Memories.tombstonesOf(f)
        val deleted = Memories.delete(s, f.id)
        assertEquals(deleted, Memories.remember(deleted, ev, tombs, ::mint))
        val restoredOlder = Memories.start(StoryState(), t0)  // a backup from before the memory existed
        assertFalse(Memories.remember(restoredOlder, ev, tombs, ::mint).memories.any { it.ref == "finish:2" })
        // No clock: nothing is remembered automatically.
        assertEquals(StoryState(), Memories.remember(StoryState(), ev, emptySet(), ::mint))
    }

    @Test fun `a picked story choice is remembered by everyone, only once its question is visible`() {
        val titles = listOf(9001L, 9002L, 9003L)
        val world = SyntheticWorld.build(StoryState(), t0, titles)
        val hidden = world.copy(choices = world.choices.map { it.copy(pick = "ford", pickedAt = t0 + day) })
        assertTrue(Memories.events(RpgState(), emptyList(), emptyList(), hidden).none { it.source == "choice" })
        // A synthetic victory unlocks the asking node (the StoryTest rails), then the owner picks.
        val kill = Trigger("victory", listOf("a"), StoryRules.MAIN, StoryRules.PANELS, t0 + 1, true)
        val open = StoryRules.reconcile(world, listOf(kill), titles.map { Frontier(it, 1, 50.0) }, t0 + 10_000).first
        val (picked, _) = StoryRules.choose(open, SyntheticWorld.CHOICE, "ford", t0 + day)
        val ev = Memories.events(RpgState(), emptyList(), emptyList(), picked).filter { it.source == "choice" }
        assertEquals(listOf("all" to "ford"), ev.map { it.character to it.values["option"] })
        val s = Memories.remember(Memories.start(picked, t0), ev, emptySet(), ::mint)
        assertNull(StoryRules.problem(s))
        assertEquals("We chose the ford when the road split.", s.memories.single().summary)
    }

    @Test fun `a conversation is summarised once per topic and day, a bookmark keeps one line once, and no private source exists`() {
        var s = StoryState()
        s = Memories.talked(s, mint(), "hero", "ask.next", "2027-01-16", t0, mapOf("hero" to "Ilse"), emptySet())
        assertEquals(t0, s.memoriesFrom)  // the clock starts with the first memory
        val again = Memories.talked(s, mint(), "hero", "ask.next", "2027-01-16", t0 + 5, emptyMap(), emptySet())
        assertEquals(s, again)
        s = Memories.talked(s, mint(), "hero", "ask.next", "2027-01-17", t0 + day, emptyMap(), emptySet())
        s = Memories.talked(s, mint(), "hero", "ask.boss", "2027-01-17", t0 + day, mapOf("boss" to "the Lantern Warden"), emptySet())
        // A template whose name is missing is left out (never a "{boss}" summary); an unknown topic too.
        assertEquals(s, Memories.talked(s, mint(), "hero", "ask.title", "2027-01-17", t0 + day, emptyMap(), emptySet()))
        assertEquals(s, Memories.talked(s, mint(), "hero", "ask.unknown", "2027-01-17", t0 + day, emptyMap(), emptySet()))
        assertEquals(3, s.memories.count { it.source == "talk" })
        assertTrue(s.memories.all { it.scope == "personal" && !it.summary.contains('{') })
        val said = Talk.Said(Talk.Speaker.HERO, "hero.calm.open.day.1", "Onward, then.")
        val shownAt = t0 + 2 * day - 5_000
        s = Memories.bookmark(s, mint(), "hero", "Ilse", said, shownAt, t0 + 2 * day, emptySet())
        assertEquals(s, Memories.bookmark(s, mint(), "hero", "Ilse", said, shownAt, t0 + 2 * day + 1, emptySet()))  // double tap
        assertEquals(1, s.memories.count { it.source == "bookmark" })
        // ChatGPT F03: the same shown line again after an edit, or after a forget (also with only its tombstone), is no new copy.
        val kept = s.memories.single { it.source == "bookmark" }
        val edited = Memories.edit(s, kept.id, "A line I liked.")
        assertEquals(edited, Memories.bookmark(edited, mint(), "hero", "Ilse", said, shownAt, t0 + 3 * day, emptySet()))
        val forgotten = Memories.delete(s, kept.id)
        assertEquals(forgotten, Memories.bookmark(forgotten, mint(), "hero", "Ilse", said, shownAt, t0 + 3 * day, emptySet()))
        assertEquals(edited, Memories.bookmark(edited, mint(), "hero", "Ilse", said, shownAt, t0 + 3 * day, Memories.tombstonesOf(kept)))
        // The same line shown again later is a new occurrence (a new bookmark is allowed).
        assertEquals(2, Memories.bookmark(edited, mint(), "hero", "Ilse", said, t0 + 3 * day, t0 + 3 * day, emptySet()).memories.count { it.source == "bookmark" })
        assertNull(StoryRules.problem(s))
        // The record and the event have no field for a private habit, place, time of day, note or rating (C04, G09).
        val private = setOf("prayer", "fitness", "gym", "place", "location", "note", "rating", "minutes", "moment")
        for (k in listOf(StoryMemory::class.java, Memories.Event::class.java))
            assertTrue(k.simpleName, k.declaredFields.map { it.name.lowercase() }.none { it in private })
        assertFalse(Memories.SOURCES.any { it in private })
    }

    @Test fun `relevant memories are at most five, recall uses events only, and the export holds only active summaries`() {
        var s = Memories.start(StoryState(), t0)
        s = Memories.remember(s, (1..8).map { Memories.Event("hero", "boss", "boss:e$it", t0 + it, mapOf("boss" to "Warden $it")) }, emptySet(), ::mint)
        s = Memories.bookmark(s, mint(), "hero", "Ilse", Talk.Said(Talk.Speaker.HERO, "k", "Onward."), t0 + 100, t0 + 100, emptySet())
        assertEquals(Memories.MAX_IN_REQUEST, Memories.relevant(s, "hero").size)
        assertTrue(Memories.recall(s, "hero", "seed")!!.contains("Warden 8"))
        val gone = s.memories.first { it.ref == "boss:e8" }
        s = Memories.delete(s, gone.id)
        val text = Memories.export(s, java.time.ZoneOffset.UTC)
        assertFalse(text.contains("Warden 8"))
        assertTrue(text.contains("Warden 7") && text.contains("Onward."))
        assertFalse(Memories.recall(s, "hero", "seed")!!.contains("Warden 8"))
    }

    // ------------------------------------------------------------------------------------------ story.db rows (version 3)

    @Test fun `story db rows round trip version 3, and an older database is strict about memory rows`() {
        val s = canon()
        val (rows, meta) = StoryRows.of(s)
        assertEquals(s, StoryRows.read(rows, meta))
        assertEquals(3, StoryRows.storedVersion(meta))
        assertTrue(rows.count { it.kind == "mem" } == s.memories.size && meta.any { it.key == "memoriesFrom" })
        // Version 2 (or 1) with a memory row or the memory clock is refused; a future version too.
        val v2meta = meta.filter { it.key != "memoriesFrom" }.map { if (it.key == "version") it.copy(value = "2") else it }
        val noMem = rows.filter { it.kind != "mem" }
        assertEquals(s.copy(memoriesFrom = 0, memories = emptyList()), StoryRows.read(noMem, v2meta))
        for ((r, m) in listOf(rows to v2meta, noMem to (v2meta + StoryMetaRow("memoriesFrom", "5")), rows to meta.map { if (it.key == "version") it.copy(value = "4") else it }))
            try { StoryRows.read(r, m); fail("refused") } catch (e: StoryError) { assertTrue(e.code, e.code.startsWith("db:")) }
        // A row whose key is not its memory's id is refused.
        val moved = rows.map { if (it.kind == "mem" && it.id == s.memories.first().id) it.copy(id = mint()) else it }
        try { StoryRows.read(moved, meta); fail("refused") } catch (e: StoryError) { assertEquals("db:id", e.code) }
    }

    // ------------------------------------------------------------------------------------------ golden files (P6-01a turn 2 code)

    /** Written once by the code before this batch (integration d5b9ee7, P6-01a turn 2's encoder) and never regenerated. */
    private fun golden(name: String): String {
        val bytes = javaClass.classLoader!!.getResource("p604a/$name")!!.readBytes()
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("$name was changed", PINNED.getValue(name), sha)
        return String(bytes, Charsets.UTF_8)
    }
    private val PINNED = mapOf(
        "story-v2-section.json" to "13dcd545e0083b317980a4576868fcf145726566ac885d6cd022c3af85f83086",
        "story-v2-rows.tsv" to "86396fcbf2b7317ee5ad0380d20a96ec73908a9f39fa297bb16e501022ef7b16",
        "story-v2-meta.tsv" to "19a58b480cf851ed25898b2a54841ace13644427d20db824998a262273654d99",
    )
    private fun goldenRows() = golden("story-v2-rows.tsv").lines().filter { it.isNotBlank() }.map { l -> l.split('\t', limit = 3).let { StoryRow(it[0], it[1], it[2]) } } to
        golden("story-v2-meta.tsv").lines().filter { it.isNotBlank() }.map { l -> l.split('\t').let { StoryMetaRow(it[0], it[1]) } }

    private class Phone(var story: StoryState = StoryState(), var tombs: Set<String> = emptySet(), val onReplace: (Phone) -> Unit = {}) : SaveStores {
        var items = listOf(Item(id = 1, title = "Test 1", type = MediaType.MANGA, moment = Moment.QUICK, description = "Synthetic test title"))
        var logs = emptyList<LogEntry>(); var settings = PortableSettings(dailyGoal = 2); var hero = RpgState()
        override suspend fun readItems() = items
        override suspend fun readLogs() = logs
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>) { this.items = items; this.logs = logs }
        override suspend fun readSettings() = settings
        override suspend fun writeSettings(s: PortableSettings) { settings = s.over(settings) }
        override suspend fun readHero() = hero
        override suspend fun writeHero(s: RpgState) { hero = s }
        override suspend fun readStory() = story
        override suspend fun replaceStory(s: StoryState) { onReplace(this); story = Memories.applyTombstones(s, tombs) }
        override fun memoryTombstones() = tombs
    }
    private fun tmp() = Files.createTempDirectory("story3").toFile()

    @Test fun `a format-27 section and a version-2 story db written by the old code read back as version 3`() = runBlocking {
        val section = Json.parseToJsonElement(golden("story-v2-section.json"))
        val (rows, meta) = goldenRows()
        assertEquals(2, StoryRows.storedVersion(meta))
        val fromRows = StoryRows.read(rows, meta)
        assertEquals(StoryState.VERSION, fromRows.version)
        assertTrue(fromRows.tickets.isNotEmpty() && fromRows.scenesFrom > 0 && fromRows.memories.isEmpty() && fromRows.memoriesFrom == 0L)
        assertNull(StoryRules.problem(fromRows))
        assertEquals(fromRows, StoryBackup.decode(section, 27))
        // Through the real restore engine, as a format-27 file.
        val base = RestoreEngine(Phone(), tmp(), true, "t").snapshot()
        val d = BackupFormat.seal(base.copy(version = 27, checksum = null, extras = base.extras + (BackupFormat.EXTRA_STORY to section)))
        val ok = BackupCheck.inspect(BackupFormat.encode(d), true) as? Inspection.Ok ?: fail("format 27 refused") as Nothing
        val phone = Phone()
        assertTrue(RestoreEngine(phone, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
        assertEquals(fromRows, phone.story)
        // The same version-2 section in a format-28 file, or with a memory field in a format-27 file, is refused.
        val o = section.jsonObject
        for ((format, sec) in listOf(
            28 to section,
            27 to JsonObject(o + ("memories" to JsonArray(emptyList()))),
            27 to JsonObject(o + ("memoriesFrom" to JsonPrimitive(0))),
            27 to JsonObject(o + ("version" to JsonPrimitive(3))),
        )) {
            try { StoryBackup.decode(sec, format); fail("decoded") } catch (e: StoryError) { assertTrue(e.code.startsWith("backup:")) }
            val bad = BackupFormat.seal(base.copy(version = format, checksum = null, extras = base.extras + (BackupFormat.EXTRA_STORY to sec)))
            assertTrue("format $format", BackupCheck.inspect(BackupFormat.encode(bad), true) is Inspection.Problem)
        }
        // The rewrite as version 3 passes the write rules and reads back the same.
        assertNull(StoryRules.transitionProblem(fromRows, fromRows))
        val (r3, m3) = StoryRows.of(fromRows)
        assertEquals(3, StoryRows.storedVersion(m3)); assertEquals(fromRows, StoryRows.read(r3, m3))
    }

    @Test fun `the version-3 rewrite of a version-2 database happens once, after a copy, and a failed copy leaves it alone`() = runBlocking {
        val (rows, meta) = goldenRows()
        val st = object : StoryStore {
            var r = rows; var m = meta; var writes = 0
            override suspend fun read() = StoryRows.read(r, m)
            override suspend fun storedVersion() = StoryRows.storedVersion(m)
            override suspend fun write(new: StoryState) { StoryRules.transitionProblem(read(), new.sorted())?.let { throw StoryError("write:$it") }; StoryRows.of(new.sorted()).let { r = it.first; m = it.second }; writes++ }
            override suspend fun replaceForRestore(s: StoryState) = Unit
        }
        var copies = 0; var failCopy = true
        val sw = StorySwitch(Mutex(), RestoreEpoch(), { true }, { st }) { if (failCopy) error("no copy"); copies++ }
        try { sw.upgradeIfNeeded(); fail("upgraded without a copy") } catch (e: StoryError) { assertEquals("upgrade:no-copy", e.code) }
        assertEquals(0 to 2, st.writes to st.storedVersion())
        failCopy = false
        sw.upgradeIfNeeded(); sw.upgradeIfNeeded()
        assertEquals(Triple(1, 1, 3), Triple(copies, st.writes, st.storedVersion()))
        assertEquals(StoryRows.read(rows, meta), st.read())
    }

    // ------------------------------------------------------------------------------------------ backup format 28 + tombstones

    @Test fun `format 28 carries the memories exactly, an older app refuses it, and a forgotten memory stays forgotten after a restore`() = runBlocking {
        val s = canon()
        val backup = RestoreEngine(Phone(s), tmp(), true, "t").snapshot()
        assertEquals(33, backup.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28
        val text = BackupFormat.encode(backup)
        assertTrue(BackupCheck.inspect(text, true, current = 27) is Inspection.Problem)
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        // A new phone (no tombstones): exact.
        val fresh = Phone()
        assertTrue(RestoreEngine(fresh, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
        assertEquals(s, fresh.story)
        // The same phone, which forgot a memory after the backup: it is forgotten again, nothing else changes.
        val forgot = s.memories.first { it.state == StoryRules.MEM_ACTIVE && it.source == "talk" }
        val same = Phone(Memories.delete(s, forgot.id), Memories.tombstonesOf(forgot))
        assertTrue(RestoreEngine(same, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
        assertEquals(Memories.delete(s, forgot.id), same.story)
        // A tombstone by event ref only (the memory was made and forgotten after a backup that had another id) works too.
        val byRef = Memories.applyTombstones(s, setOf("ref:${forgot.character}:${forgot.ref}"))
        assertEquals(StoryRules.MEM_DELETED, byRef.memories.first { it.id == forgot.id }.state)
        assertNull(StoryRules.problem(byRef))
        assertEquals(s, Memories.applyTombstones(s, emptySet()))
    }

    @Test fun `the tombstone file keeps ids and refs only, adds without duplicates and ignores damaged lines`() {
        val f = java.io.File(tmp(), "memory-tombstones.txt")
        assertEquals(emptySet<String>(), MemoryTombstones.read(f))
        val m = mem()
        MemoryTombstones.add(f, Memories.tombstonesOf(m))
        MemoryTombstones.add(f, Memories.tombstonesOf(m) + "not an id" + "")
        assertEquals(Memories.tombstonesOf(m), MemoryTombstones.read(f))
        f.appendText("garbage\n\n")
        assertEquals(Memories.tombstonesOf(m), MemoryTombstones.read(f))
        assertFalse(f.readText().contains(m.summary))
    }
    @Test fun `a failed tombstone write keeps the earlier list exactly (never deleted first)`() {
        val f = java.io.File(tmp(), "memory-tombstones.txt")
        val first = mem()
        MemoryTombstones.add(f, Memories.tombstonesOf(first))
        val before = f.readText()
        val oldRename = com.hobbies.tracker.backup.LocalFiles.rename
        val oldMove = com.hobbies.tracker.backup.LocalFiles.atomicMove
        try {
            com.hobbies.tracker.backup.LocalFiles.rename = { _, _ -> false }
            com.hobbies.tracker.backup.LocalFiles.atomicMove = { _, _ -> throw java.io.IOException("forced") }
            val second = first.copy(id = mint(), ref = "finish:other")
            val e = runCatching { MemoryTombstones.add(f, Memories.tombstonesOf(second)) }.exceptionOrNull()
            assertTrue(e is StoryError)
            assertEquals(before, f.readText())
            assertEquals(Memories.tombstonesOf(first), MemoryTombstones.read(f))
        } finally {
            com.hobbies.tracker.backup.LocalFiles.rename = oldRename
            com.hobbies.tracker.backup.LocalFiles.atomicMove = oldMove
        }
        // With a working disk the next write goes through and keeps both.
        val third = first.copy(id = mint(), ref = "finish:third")
        MemoryTombstones.add(f, Memories.tombstonesOf(third))
        assertEquals(Memories.tombstonesOf(first) + Memories.tombstonesOf(third), MemoryTombstones.read(f))
    }
    // ------------------------------------------------------------------------------------------ ChatGPT closeout F01-F06

    @Test fun `F01 a forget cut short after its tombstone is hidden everywhere it is read and stored with the next change`() {
        val s = canon()
        val m = s.memories.first { it.state == StoryRules.MEM_ACTIVE && it.source == "talk" }
        val f = java.io.File(tmp(), "memory-tombstones.txt")
        MemoryTombstones.add(f, Memories.tombstonesOf(m))   // the tombstone is durable; the app dies before story.db changes
        val tombs = MemoryTombstones.read(f)
        val view = Memories.applyTombstones(s, tombs)          // what Story.readForBackup returns after the restart
        assertTrue(Memories.active(view).none { it.id == m.id })
        assertFalse(Memories.export(view, java.time.ZoneOffset.UTC).contains(m.summary))
        assertFalse(StoryBackup.encode(view).toString().contains(m.summary))
        assertNull(StoryRules.problem(view))
        // The next memory change (Story.changeMemories applies the list to every write) stores the delete, as a normal write.
        val next = Memories.applyTombstones(Memories.edit(s, s.memories.first { it.source == "finish" && it.state == StoryRules.MEM_ACTIVE }.id, "Edited."), tombs).sorted()
        assertNull(StoryRules.transitionProblem(s, next))
        assertEquals(StoryRules.MEM_DELETED, next.memories.first { it.id == m.id }.state)
    }

    @Test fun `F01 a forget that finishes while a restore runs is kept, and the restore still passes its check`() = runBlocking {
        val s = canon()
        val ok = BackupCheck.inspect(BackupFormat.encode(RestoreEngine(Phone(s), tmp(), true, "t").snapshot()), true) as Inspection.Ok
        val m = s.memories.first { it.state == StoryRules.MEM_ACTIVE && it.source == "talk" }
        // The restore engine reads the (empty) list first; the forget's tombstone lands before the story is replaced (the
        // story store re-reads the list in its own lock, like Story.replaceForRestore).
        val phone = Phone(s, emptySet(), onReplace = { it.tombs = Memories.tombstonesOf(m) })
        assertTrue(RestoreEngine(phone, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
        assertEquals(StoryRules.MEM_DELETED, phone.story.memories.first { it.id == m.id }.state)
        assertEquals(Memories.applyTombstones(s, Memories.tombstonesOf(m)), phone.story)
    }

    @Test fun `F02 a memory change commits only with no restore running and none since its inputs were read`() {
        assertTrue(Story.commitAllowed(false, 7, 7))
        assertTrue(Story.commitAllowed(false, null, 7))
        assertFalse(Story.commitAllowed(false, 6, 7))   // a restore ran since the conversation or list was shown
        assertFalse(Story.commitAllowed(true, 7, 7))    // a restore is running
        assertFalse(Story.commitAllowed(true, null, 7))
        assertFalse(Story.commitAllowed(false, -1, 7))  // read while a restore ran (Story.generation() = -1): never commits
    }

    @Test fun `fix check N1 every control character becomes a space in a summary, so making and checking agree`() {
        assertEquals("A tale with a tab.", Memories.clean("A tale\twith a tab."))
        assertEquals("Bell sound here.", Memories.clean("Bell\u0007sound here."))
        var s = Memories.start(StoryState(), t0)
        s = Memories.remember(s, listOf(Memories.Event("hero", "boss", "boss:tab", t0 + 1, mapOf("boss" to "Warden\tTab"))), emptySet(), ::mint)
        assertEquals(1, s.memories.size)
        assertNull(StoryRules.problem(s))
        assertNull(StoryRules.problem(Memories.edit(s, s.memories.single().id, "Pasted\ttext.")))
        // A clock that went back keeps no memory from before the memory clock (talk and bookmark).
        assertEquals(s, Memories.talked(s, mint(), "hero", "ask.next", "2027-01-16", t0 - 1, mapOf("hero" to "Ilse"), emptySet()))
        assertEquals(s, Memories.bookmark(s, mint(), "hero", "Ilse", Talk.Said(Talk.Speaker.HERO, "k", "Onward."), t0 - 5, t0 - 1, emptySet()))
    }

    @Test fun `F04 memories that the app would never make are refused in story db rows and in a backup`() = runBlocking {
        val s = canon()
        val m = s.memories.first { it.state == StoryRules.MEM_ACTIVE && it.source == "talk" }
        val bad = listOf(
            m.copy(ref = m.ref + " "),                                   // trailing space (would differ once trimmed)
            m.copy(ref = " " + m.ref),
            m.copy(ref = m.ref.replaceFirst(":", ":\r")),               // a carriage return inside
            m.copy(summary = "We wondered\rtogether."),
            m.copy(summary = "We wondered about {boss}."),                // a placeholder left in
            m.copy(summary = "We wondered  "),                            // not trimmed
            m.copy(at = s.memoriesFrom - 1),                              // from before the memory clock
        )
        // Control: the same rewrite with the memory unchanged is still a good backup (so a refusal below is the memory's).
        for (b in listOf(m) + bad) {
            val broken = s.copy(memories = s.memories.map { if (it.id == m.id) b else it })
            if (b != m) {
                assertNotNull(b.toString(), StoryRules.problem(broken))
                val (rows, meta) = StoryRows.of(broken)
                try { StoryRows.read(rows, meta); fail("rows accepted: $b") } catch (e: StoryError) { }
            }
            // The same memory in an otherwise valid format-28 backup: the whole backup is refused.
            val text = BackupFormat.encode(RestoreEngine(Phone(s), tmp(), true, "t").snapshot())
            var hits = 0
            fun swap(e: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement = when (e) {
                is JsonObject -> if ((e["id"] as? JsonPrimitive)?.content == m.id && "ref" in e) {
                    hits++
                    JsonObject(e + mapOf("ref" to JsonPrimitive(b.ref), "summary" to JsonPrimitive(b.summary), "at" to JsonPrimitive(b.at)))
                } else JsonObject(e.mapValues { swap(it.value) })
                is JsonArray -> JsonArray(e.map { swap(it) })
                else -> e
            }
            val evil = swap(Json.parseToJsonElement(text)).toString()
            assertEquals(1, hits)
            val verdict = BackupCheck.inspect(evil, true)
            if (b == m) assertTrue(verdict.toString(), verdict is Inspection.Ok) else assertTrue(b.toString(), verdict is Inspection.Problem)
        }
        assertTrue(StoryRules.memoryRefOk(m.ref))
    }

    @Test fun `F04 the tombstone list reads lines exactly as written and refuses refs story db would refuse`() {
        val f = java.io.File(tmp(), "memory-tombstones.txt")
        val m = mem()
        f.writeText("ref:hero:${m.ref} \n ${m.id}\nref:hero:${m.ref}\nref:nobody:${m.ref}\n${m.id}\n")
        assertEquals(setOf("ref:hero:${m.ref}", m.id), MemoryTombstones.read(f))
        MemoryTombstones.add(f, setOf("ref:hero:x\ry", "ref:hero: x"))   // refused refs are never written
        assertEquals(setOf("ref:hero:${m.ref}", m.id), MemoryTombstones.read(f))
    }

    @Test fun `F06 a full tombstone list refuses a new line and never drops an old one`() {
        val f = java.io.File(tmp(), "memory-tombstones.txt")
        val first = mint()
        f.writeText((listOf(first) + (2..MemoryTombstones.MAX_LINES).map { mint() }).joinToString("\n", postfix = "\n"))
        assertEquals(MemoryTombstones.MAX_LINES, MemoryTombstones.read(f).size)
        val before = f.readText()
        val e = runCatching { MemoryTombstones.add(f, setOf(mint())) }.exceptionOrNull()
        assertEquals("tombstones:full", (e as StoryError).code)
        assertEquals(before, f.readText())
        assertTrue(first in MemoryTombstones.read(f))
    }
}
