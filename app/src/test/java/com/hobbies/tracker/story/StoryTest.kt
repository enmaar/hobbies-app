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
import com.hobbies.tracker.rpg.CompletionRecord
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.LedgerEntry
import com.hobbies.tracker.rpg.RewardLedger
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.StableRewards
import com.hobbies.tracker.rpg.TitleRuns
import kotlinx.coroutines.runBlocking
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
import java.io.File
import java.nio.file.Files

/** P5-01 (D170–D173): story canon and spoiler rails, acceptance criteria 1–10 of `reports/P5-01_design.md` §5. */
class StoryTest {
    private val t0 = 1_800_000_000_000L
    private val titles = listOf(9001L, 9002L, 9003L)
    private val w = SyntheticWorld
    private fun world() = w.build(StoryState(), t0, titles)

    private fun finish(itemId: Long, run: Int, at: Long, withdrawn: Boolean = false) =
        CompletionRecord(id = "$itemId:$at", itemId = itemId, run = run, title = "Test $itemId", type = MediaType.MANGA, moment = Moment.QUICK, finishedAt = at, withdrawn = withdrawn)
    /** A hero (finishes only: the real trigger source in P5-01) plus synthetic main-arc panel triggers for the rails. */
    private data class H(val rpg: RpgState, val extra: List<Trigger>)
    private fun rpg(finishes: List<CompletionRecord>, ledger: List<LedgerEntry> = emptyList()) = RpgState(
        stable = StableRewards(runs = finishes.groupBy { it.itemId.toString() }.mapValues { (_, r) -> TitleRuns(run = r.maxOf { it.run }, records = r) }),
        ledger = RewardLedger(version = 1, seq = ledger.size.toLong(), entries = ledger),
    )
    private fun hero(finishes: List<CompletionRecord> = emptyList(), ledger: List<Trigger> = emptyList()) =
        H(rpg(finishes), ledger.groupBy { it.entId }.map { (_, g) -> g.first().copy(at = g.minOf { it.at }, live = g.all { it.live }) })
    /** A synthetic victory trigger (main arc, panels); [undo] = the same trigger taken back. */
    private fun kill(@Suppress("UNUSED_PARAMETER") seq: Long, ref: String, at: Long) = Trigger("victory", listOf(ref.removePrefix("kill:")), StoryRules.MAIN, StoryRules.PANELS, at, true)
    private fun undo(seq: Long, ref: String, at: Long) = kill(seq, ref, at).copy(live = false)
    private val frontierAll = titles.map { Frontier(it, 1, 50.0) }

    private fun rec(s: StoryState, h: H, seen: List<Frontier> = frontierAll, now: Long = t0 + 10_000) =
        StoryRules.reconcile(s, (StoryRules.triggers(h.rpg) + h.extra).sortedWith(compareBy({ it.at }, { it.entId })), seen, now)
    private fun rec(s: StoryState, h: RpgState) = rec(s, H(h, emptyList()))
    private fun leak(x: Any) = x.toString().contains(SyntheticWorld.LOCKED_MARK)

    // ------------------------------------------------------------------ AC1 golden canon, both directions, chronology

    @Test fun `golden world is valid and the same for any event order`() {
        val s = world()
        assertNull(StoryRules.problem(s))
        val events = listOf(kill(1, "kill:a", t0 + 1), kill(2, "kill:b", t0 + 2)) to listOf(finish(9001, 1, t0 + 3), finish(9002, 1, t0 + 4), finish(9003, 1, t0 + 5))
        val forward = rec(s, hero(events.second, events.first)).first
        val reversed = rec(s, hero(events.second.reversed(), events.first.reversed())).first
        // Step by step (each event alone, then the next) ends in the same canon.
        var step = s
        for (k in 1..5) step = rec(step, hero(events.second.take(maxOf(0, k - 2)), events.first.take(minOf(2, k)))).first
        step = rec(step, hero(events.second, events.first)).first
        assertEquals(StoryBackup.fingerprint(forward), StoryBackup.fingerprint(reversed))
        val v = StoryRules.view(forward)
        // Two panels for two victories: M1 then M2 (M2 needed the side story's hermit, T1 unlocked by title 1's finish).
        assertEquals(listOf(w.M1, w.M2), v.nodes.filter { it.arc == StoryRules.MAIN }.map { it.id })
        assertTrue(v.nodes.map { it.id }.containsAll(listOf(w.T1, w.T2, w.T3)))
        assertEquals(setOf(w.F_ROAD, w.F_HERMIT), v.facts.map { it.id }.toSet())
        assertEquals(0, v.owed)
        // Same unlocked set when unlocking happened in smaller steps (positions may differ in time, never in order).
        assertEquals(StoryRules.view(forward).nodes.map { it.id }.toSet(), StoryRules.view(step).nodes.map { it.id }.toSet())
    }

    @Test fun `main waits for the side fact and side waits for the main fact`() {
        val s = world()
        // Two victories, no finish yet: M1 unlocks, M2 needs the hermit (side story) and waits, bound.
        val a = rec(s, hero(ledger = listOf(kill(1, "kill:a", t0 + 1), kill(2, "kill:b", t0 + 2)))).first
        assertEquals(listOf(w.M1), StoryRules.view(a).nodes.map { it.id })
        assertEquals(1, StoryRules.view(a).owed)
        assertEquals(StoryRules.BOUND, a.ents.single { it.state != StoryRules.UNLOCKED }.state)
        // Title 2's chapter needs the road (main) fact: M1 unlocked, so it can go.
        val b = rec(a, hero(listOf(finish(9002, 1, t0 + 3)), listOf(kill(1, "kill:a", t0 + 1), kill(2, "kill:b", t0 + 2)))).first
        assertTrue(StoryRules.view(b).nodes.any { it.id == w.T2 })
        // Title 1's finish unlocks T1 (hermit) and then M2 on the same reconcile.
        val c = rec(b, hero(listOf(finish(9002, 1, t0 + 3), finish(9001, 1, t0 + 4)), listOf(kill(1, "kill:a", t0 + 1), kill(2, "kill:b", t0 + 2)))).first
        assertTrue(StoryRules.view(c).nodes.map { it.id }.containsAll(listOf(w.T1, w.M2)))
        assertEquals(0, StoryRules.view(c).owed)
    }

    // ------------------------------------------------------------------ AC2 branch change

    @Test fun `changing a choice cancels only unreleased dependents and keeps unlocked chapters byte identical`() {
        val h = hero(listOf(finish(9001, 1, t0 + 1)), listOf(kill(1, "kill:a", t0 + 2), kill(2, "kill:b", t0 + 3)))
        val s = rec(world(), h).first
        val before = s.nodes.filter { StoryRules.unlocked(it) }
        val (bridge, c1) = StoryRules.choose(s, w.CHOICE, "bridge", t0 + 20)
        assertEquals(listOf(w.M3B), c1)
        val (ford, c2) = StoryRules.choose(bridge, w.CHOICE, "ford", t0 + 30)
        // M3A and its dependent M4A go; M3B was already cancelled; unlocked nodes, ents and unlocks untouched.
        assertEquals(listOf(w.M3A, w.M4A).sorted(), c2)
        assertEquals(before, ford.nodes.filter { StoryRules.unlocked(it) })
        assertEquals(s.unlocks, ford.unlocks)
        assertEquals(s.ents.filter { it.state == StoryRules.UNLOCKED }, ford.ents.filter { it.state == StoryRules.UNLOCKED })
        assertNull(StoryRules.transitionProblem(s, bridge)); assertNull(StoryRules.transitionProblem(bridge, ford))
        // A new route gets new ids; a cancelled id is never reused.
        try { StoryRules.plan(ford, ford.node(w.M3A)!!.copy(state = StoryRules.PLANNED)); fail() } catch (e: StoryError) { assertEquals("plan:id", e.code) }
        val fresh = com.hobbies.tracker.data.Ids.minted(StoryRules.NODE)
        val planned = StoryRules.plan(ford, Node(fresh, StoryRules.MAIN, 3, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1, route = Route(w.CHOICE, "ford")))
        assertNotNull(planned.node(fresh))
        // Once a node on the chosen route unlocks, the choice is canon (locked).
        val withPick = StoryRules.choose(s, w.CHOICE, "ford", t0 + 20).first
        val locked = rec(withPick, hero(listOf(finish(9001, 1, t0 + 1)), listOf(kill(1, "kill:a", t0 + 2), kill(2, "kill:b", t0 + 3), kill(3, "kill:c", t0 + 4)))).first
        assertTrue(locked.choice(w.CHOICE)!!.locked)
        try { StoryRules.choose(locked, w.CHOICE, "bridge", t0 + 40); fail() } catch (e: StoryError) { assertEquals("choose:locked", e.code) }
    }

    @Test fun `a choice can't be made before its question was shown`() {
        try { StoryRules.choose(world(), w.CHOICE, "ford", t0); fail() } catch (e: StoryError) { assertEquals("choose:not-shown", e.code) }
    }

    // ------------------------------------------------------------------ AC3 spoiler wall

    @Test fun `locked content never passes the wall or reaches error texts`() {
        val h = hero(listOf(finish(9001, 1, t0 + 1), finish(9002, 1, t0 + 2), finish(9003, 1, t0 + 3)),
            listOf(kill(1, "kill:a", t0 + 4), kill(2, "kill:b", t0 + 5)))
        val s = rec(world(), h).first
        assertTrue(leak(s)) // the canon holds it (locked) ...
        val v = StoryRules.view(s)
        assertFalse(leak(v)) // ... the wall never lets it out
        // The road shows its first (unlocked) version, not the future one introduced by the locked bridge branch.
        assertEquals(1, v.facts.single { it.id == w.F_ROAD }.v)
        // No prepared node, no count of prepared nodes in the view.
        assertTrue(v.nodes.none { it.id == w.M3A || it.id == w.M4A || it.id == w.M3B })
        // Every refusal is a fixed code, never story text.
        val errors = mutableListOf<String>()
        for (f in listOf<() -> Unit>(
            { StoryRules.unlock(s, "sent:victory:v1", w.M3A, t0) }, { StoryRules.revise(s, w.M3A, "x", emptyList(), "n", true, t0) },
            { StoryRules.choose(s, w.CHOICE, "nope", t0) }, { StoryBackup.decode(JsonPrimitive(SyntheticWorld.LOCKED_MARK)) },
            { StoryRules.revise(s, w.M1, SyntheticWorld.LOCKED_MARK, emptyList(), "n", false, t0) },
        )) try { f(); fail() } catch (e: StoryError) { errors += (e.message ?: "") + e.code }
        assertTrue(errors.none { it.contains(SyntheticWorld.LOCKED_MARK) })
        assertTrue(errors.all { Regex("^[a-z:-]+$").matches(it.substring(0, it.length / 2)) })
    }

    @Test fun `story db is left out of Android's own backup and transfer`() {
        val res = listOf(File("src/main/res/xml"), File("app/src/main/res/xml")).first { it.exists() }
        for (name in listOf("backup_rules.xml", "data_extraction_rules.xml")) {
            val x = File(res, name).readText()
            for (f in listOf("story.db", "story.db-shm", "story.db-wal", "story.db-journal")) {
                val n = Regex("<exclude domain=\"database\" path=\"${Regex.escape(f)}\"/>").findAll(x).count()
                assertEquals("$name $f", if (name == "backup_rules.xml") 1 else 2, n)
            }
        }
    }

    // ------------------------------------------------------------------ AC4 media frontier

    @Test fun `a node past the logged position waits, and the frontier never goes down`() {
        val h = hero(listOf(finish(9001, 1, t0 + 1)))
        val low = rec(world(), h, listOf(Frontier(9001, 1, 9.0))).first
        assertTrue(StoryRules.view(low).nodes.none { it.id == w.T1 })
        assertEquals(1, StoryRules.view(low).owed)
        // Lowered progress (or a rewatch, run 2) never lowers run 1's frontier.
        val lowered = rec(low, h, listOf(Frontier(9001, 1, 4.0), Frontier(9001, 2, 1.0))).first
        assertEquals(9.0, lowered.frontier(9001, 1)!!, 0.0)
        assertEquals(1.0, lowered.frontier(9001, 2)!!, 0.0)
        val reached = rec(lowered, h, listOf(Frontier(9001, 1, 10.0))).first
        assertTrue(StoryRules.view(reached).nodes.any { it.id == w.T1 })
        // Unknown position (nothing logged) = no frontier = refused.
        val none = rec(world(), h, emptyList()).first
        assertTrue(StoryRules.view(none).nodes.none { it.id == w.T1 })
    }

    @Test fun `position uses only logged progress`() {
        fun item(t: MediaType) = Item(id = 1, title = "Test", type = t, moment = Moment.QUICK)
        assertNull(StoryRules.position(item(MediaType.MANGA)))
        assertEquals(12.0, StoryRules.position(item(MediaType.MANGA).copy(chapter = 12))!!, 0.0)
        // Season 2 episode 3, without any episode list from a provider.
        assertEquals(20003.0, StoryRules.position(item(MediaType.SERIES).copy(season = 2, episode = 3, seasonEpisodes = null))!!, 0.0)
        assertNull(StoryRules.position(item(MediaType.SERIES).copy(season = 2, episode = 0, seasonEpisodes = "10,12")))
    }

    // ------------------------------------------------------------------ AC5 exactly once

    @Test fun `one entitlement and one unlock per trigger under retries, duplicates, undo and restarts`() {
        val k = kill(1, "kill:a", t0 + 1)
        val h = H(RpgState(), listOf(k, k))
        val (a, ev) = rec(world(), h)
        assertEquals(1, ev.size); assertEquals(1, a.ents.size); assertEquals(1, a.unlocks.size)
        // Retry and restart (rows round trip) change nothing.
        val restarted = StoryRows.read(StoryRows.of(a).first, StoryRows.of(a).second)
        assertEquals(a, restarted)
        val (again, ev2) = rec(restarted, h)
        assertEquals(a, again); assertTrue(ev2.isEmpty())
        // Undo after the unlock: the chapter stays (C05 frozen outcome).
        val undone = rec(again, hero(ledger = listOf(k, undo(3, "kill:a", t0 + 2)))).first
        assertEquals(StoryRules.UNLOCKED, undone.ents.single().state)
        // Undo before any chapter was bound: withdrawn; the same trigger back = the same entitlement, owed once.
        val noNodes = StoryRules.ensureArc(StoryRules.activate(StoryState(), t0), StoryRules.MAIN)
        val owed = rec(noNodes, hero(ledger = listOf(kill(5, "kill:z", t0 + 1)))).first
        assertEquals(StoryRules.OWED, owed.ents.single().state)
        val withdrawn = rec(owed, hero(ledger = listOf(kill(5, "kill:z", t0 + 1), undo(6, "kill:z", t0 + 2)))).first
        assertEquals(StoryRules.WITHDRAWN, withdrawn.ents.single().state)
        assertEquals(0, StoryRules.view(withdrawn).owed)
        // A folded (no longer listed) trigger is never treated as undone.
        assertEquals(owed, rec(owed, hero()).first)
    }

    @Test fun `normal writes can never relock or lose anything`() {
        val s = rec(world(), hero(ledger = listOf(kill(1, "kill:a", t0 + 1)))).first
        val m1 = s.node(w.M1)!!
        assertEquals("node-relocked", StoryRules.transitionProblem(s, s.copy(nodes = s.nodes.map { if (it.id == w.M1) it.copy(state = StoryRules.PREPARED) else it })))
        assertEquals("node-changed", StoryRules.transitionProblem(s, s.copy(nodes = s.nodes.map { if (it.id == w.M1) it.copy(text = "x") else it })))
        assertEquals("unlock-removed", StoryRules.transitionProblem(s, s.copy(unlocks = emptyList())))
        assertEquals("storyFrom", StoryRules.transitionProblem(s, s.copy(storyFrom = t0 + 1)))
        assertEquals("node-removed", StoryRules.transitionProblem(s, s.copy(nodes = s.nodes - m1)))
        assertEquals("frontier-lowered", StoryRules.transitionProblem(s, s.copy(frontiers = s.frontiers.map { it.copy(pos = 1.0) })))
    }

    // ------------------------------------------------------------------ AC6 no rewards from story

    @Test fun `story actions leave the hero untouched`() {
        val h = hero(listOf(finish(9001, 1, t0 + 1)), listOf(kill(1, "kill:a", t0 + 2)))
        val before = BackupFormat.json.encodeToString(RpgState.serializer(), h.rpg)
        val s = rec(world(), h).first
        StoryRules.view(s); StoryRules.choose(s, w.CHOICE, "ford", t0)
        assertEquals(before, BackupFormat.json.encodeToString(RpgState.serializer(), h.rpg))
        // The rules only read the hero: no function in the story package takes an RpgState and returns one.
        val returnsHero = listOf(StoryRules::class.java, Story::class.java).flatMap { it.declaredMethods.toList() }.filter { it.returnType == RpgState::class.java }
        assertTrue(returnsHero.isEmpty())
    }

    // ------------------------------------------------------------------ AC7 legacy saves

    @Test fun `old history earns no story, only a prologue, and a duplicate claim is one entitlement`() {
        val old = listOf(finish(9001, 1, t0 - 5000), finish(9002, 1, t0 - 4000))
        val h = hero(old, listOf(kill(1, "kill:old", t0 - 3000)))
        val s = rec(world(), h).first
        assertTrue(s.ents.isEmpty()); assertTrue(s.unlocks.isEmpty())
        assertEquals(listOf(9001L, 9002L), StoryRules.prologue(h.rpg, s.storyFrom).map { it.itemId })
        val dup = hero(old + finish(9003, 1, t0 + 1) + finish(9003, 1, t0 + 2))
        assertEquals(1, rec(s, dup).first.ents.size)
        // Story off: nothing at all.
        assertEquals(StoryState(), rec(StoryState(), dup).first)
    }

    // ------------------------------------------------------------------ AC8 backup format

    private class Phone(var story: StoryState = StoryState(), var hero: RpgState = RpgState()) : SaveStores {
        var items = listOf(Item(id = 1, title = "Test 1", type = MediaType.MANGA, moment = Moment.QUICK, description = "Synthetic test title"))
        var logs = emptyList<LogEntry>(); var settings = PortableSettings(dailyGoal = 2)
        var failStory = false
        override suspend fun readItems() = items
        override suspend fun readLogs() = logs
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>) { this.items = items; this.logs = logs }
        override suspend fun readSettings() = settings
        override suspend fun writeSettings(s: PortableSettings) { settings = s.over(settings) }
        override suspend fun readHero() = hero
        override suspend fun writeHero(s: RpgState) { hero = s }
        override suspend fun readStory() = story
        override suspend fun replaceStory(s: StoryState) { if (failStory) { failStory = false; throw IllegalStateException("disk") }; story = s }
    }

    private fun tmp() = Files.createTempDirectory("story").toFile()

    @Test fun `exact round trip, older app refuses, damaged section refused, rollback keeps the story`() = runBlocking {
        val s = StoryRules.revise(rec(world(), hero(listOf(finish(9001, 1, t0 + 1)), listOf(kill(1, "kill:a", t0 + 2)))).first.let { StoryRules.choose(it, w.CHOICE, "ford", t0 + 3).first },
            w.M1, "Synthetic revised.", emptyList(), "typo", true, t0 + 4)
        val a = Phone(s)
        val backup = RestoreEngine(a, tmp(), true, "t").snapshot()
        assertEquals(33, backup.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17
        val text = BackupFormat.encode(backup)
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(2, ok.preview.storyUnlocked); assertEquals(0, ok.preview.storyOwed)
        assertFalse(leak(ok.preview))
        assertTrue(BackupCheck.inspect(text, true, current = 15) is Inspection.Problem)
        // A new phone gets it exactly (owed, locked, unlocked, choices, revisions, storyFrom).
        val b = Phone()
        assertTrue(RestoreEngine(b, tmp(), true, "t").restore(ok.data) is RestoreResult.Restored)
        assertEquals(StoryBackup.fingerprint(s), StoryBackup.fingerprint(b.story))
        // Damaged section (a quoted number, an unknown field): refused before anything changes.
        val story = backup.extras.getValue(BackupFormat.EXTRA_STORY).jsonObject
        for (bad in listOf(JsonObject(story + ("canon" to JsonPrimitive(story["canon"].toString()))), JsonObject(story + ("extra" to JsonPrimitive(1))))) {
            val d = BackupFormat.seal(backup.copy(extras = backup.extras + (BackupFormat.EXTRA_STORY to bad)))
            assertTrue(BackupCheck.inspect(BackupFormat.encode(d), true) is Inspection.Problem)
        }
        // A failing story write rolls the whole restore back; the phone keeps its own story.
        val c = Phone(StoryRules.activate(StoryState(), t0 - 1)).also { it.failStory = true }
        val r = RestoreEngine(c, tmp(), true, "t").restore(ok.data)
        assertTrue(r is RestoreResult.RolledBack)
        assertEquals(StoryRules.activate(StoryState(), t0 - 1), c.story)
    }

    @Test fun `older backup empties the story but keeps its switch-on moment so owed chapters come back`() = runBlocking {
        val h = hero(listOf(finish(9001, 1, t0 + 1)))
        val s = rec(world(), h).first
        val phone = Phone(s, h.rpg)
        val v15 = BackupFormat.seal(RestoreEngine(Phone(hero = h.rpg), tmp(), true, "t").snapshot().copy(version = 15))
        assertTrue(RestoreEngine(phone, tmp(), true, "t").restore(v15) is RestoreResult.Restored)
        assertEquals(StoryState(storyFrom = s.storyFrom), phone.story)
        val rebuilt = rec(phone.story, phone.hero).first
        assertEquals(1, StoryRules.view(rebuilt).owed)
        // A format-16 save whose story was never switched on means: no story.
        val none = RestoreEngine(Phone(hero = h.rpg), tmp(), true, "t").snapshot()
        assertFalse(none.extras.containsKey(BackupFormat.EXTRA_STORY))
        assertTrue(RestoreEngine(phone, tmp(), true, "t").restore(none) is RestoreResult.Restored)
        assertEquals(StoryState(), phone.story)
    }

    // ------------------------------------------------------------------ AC9 corrections

    @Test fun `revision keeps the old text, fix forward leaves it, a wrong finish keeps its chapter once`() {
        val s = rec(world(), hero(listOf(finish(9001, 1, t0 + 1)))).first
        val t1 = s.node(w.T1)!!
        try { StoryRules.revise(s, w.T1, "new", emptyList(), "why", ownerOk = false, now = t0); fail() } catch (e: StoryError) { assertEquals("revise:needs-owner", e.code) }
        val r = StoryRules.revise(s, w.T1, "Synthetic fixed.", emptyList(), "name slip", true, t0 + 9)
        assertNull(StoryRules.transitionProblem(s, r))
        val vn = StoryRules.view(r).nodes.single { it.id == w.T1 }
        assertTrue(vn.revised); assertEquals(t1.text, vn.older.single().text)
        // D172: the finish is withdrawn (marked by mistake): the chapter stays; finishing it for real later adds nothing.
        val wrong = rec(s, hero(listOf(finish(9001, 1, t0 + 1, withdrawn = true)))).first
        assertEquals(s.ents, wrong.ents); assertEquals(t1, wrong.node(w.T1))
        val real = rec(wrong, hero(listOf(finish(9001, 1, t0 + 1, withdrawn = true), finish(9001, 1, t0 + 50)))).first
        assertEquals(1, real.ents.size); assertEquals(1, real.unlocks.size)
    }

    // ------------------------------------------------------------------ AC10 I03 / I09 producers, draft format

    @Test fun `unlock event and canon dependency producers, and drafts can't grant anything`() {
        val (s, ev) = rec(world(), hero(ledger = listOf(kill(1, "kill:a", t0 + 1))), now = t0 + 77)
        // I09: one durable unlock event with entitlement, node, time and canon version.
        val u = ev.single()
        assertEquals(s.unlocks.single(), u)
        assertEquals(w.M1, u.node); assertEquals(t0 + 77, u.at); assertEquals(s.canon, u.canon)
        assertEquals("unlock:victory:a", u.id)
        // I03: dependencies and the media frontier a node relies on are stored with the node.
        assertEquals(listOf(w.M1), s.node(w.M2)!!.deps)
        assertEquals(MediaNeed(9001, 1, 10.0), s.node(w.T1)!!.media)
        val names = (0 until StoryDraft.serializer().descriptor.elementsCount).map { StoryDraft.serializer().descriptor.getElementName(it).lowercase() } +
            (0 until DraftFact.serializer().descriptor.elementsCount).map { DraftFact.serializer().descriptor.getElementName(it).lowercase() }
        for (bad in listOf("xp", "gold", "item", "activity", "ent", "unlock", "choice", "reward", "claim")) assertTrue(bad, names.none { it.contains(bad) })
    }

    @Test fun `a real finish earns one chapter, not a second one for its boss kill`() {
        // The finish pays its boss `kill:` reward into the ledger (class VICTORY): still one trigger, one entitlement.
        val h = rpg(listOf(finish(9001, 1, t0 + 1)), listOf(LedgerEntry(1, com.hobbies.tracker.rpg.Runs.killId(9001, 1), Ledger.VICTORY, t0 + 1)))
        assertEquals(listOf("sent:finish:9001:1"), StoryRules.triggers(h).map { it.entId })
        assertEquals(1, rec(world(), h).first.ents.size)
    }

    @Test fun `a branch change also cancels nodes that need a fact only the cancelled branch introduces`() {
        var s = rec(world(), hero(listOf(finish(9001, 1, t0 + 1)), listOf(kill(1, "kill:a", t0 + 2), kill(2, "kill:b", t0 + 3)))).first
        val gate = com.hobbies.tracker.data.Ids.minted(StoryRules.FACT)
        val x = com.hobbies.tracker.data.Ids.minted(StoryRules.NODE)
        s = StoryRules.addFact(s, gate, "place", "Synthetic gate.", w.M3A, StoryRules.CANON)
        s = StoryRules.plan(s, Node(x, StoryRules.MAIN, 9, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1, facts = listOf(gate)))
        val (_, cancelled) = StoryRules.choose(s, w.CHOICE, "ford", t0 + 9)
        assertTrue(x in cancelled)
    }

    @Test fun `a damaged story row stops with a fixed code, never the row's text`() {
        val (rows, meta) = StoryRows.of(world())
        val bad = rows.map { if (it.kind == "node") it.copy(json = it.json.replace("\"position\":", "\"position\":\"${SyntheticWorld.LOCKED_MARK}\"," )) else it }
        try { StoryRows.read(bad, meta); fail() } catch (e: StoryError) { assertEquals("db:unreadable", e.message); assertFalse(leak(e.stackTraceToString())) }
    }

    // ------------------------------------------------------------------ ChatGPT closeout F01 / V02

    @Test fun `F01 ids must be the canonical ones and entitlement, node and unlock stay one to one`() {
        val s = rec(world(), hero(listOf(finish(9001, 1, t0 + 1)), listOf(kill(1, "kill:a", t0 + 2)))).first
        assertNull(StoryRules.problem(s))
        val t1Ent = s.ents.single { it.node == w.T1 }
        val bad = mapOf(
            // an arc whose id doesn't match its title
            "arc" to s.copy(arcs = s.arcs.map { if (it.itemId == 9001L) it.copy(itemId = 9002) else it }),
            // a choice whose id isn't derived from its node
            "choice" to s.copy(choices = s.choices.map { it.copy(node = w.M2) }),
            // a finish entitlement on another title's arc
            "ent" to s.copy(ents = s.ents.map { if (it.id == t1Ent.id) it.copy(arc = StoryRules.titleArc(9002), node = it.node) else it }),
            // an unlock record whose id doesn't match its entitlement
            "unlock" to s.copy(unlocks = s.unlocks.map { if (it.ent == t1Ent.id) it.copy(id = "unlock:finish:9001:2") else it }.sortedBy { it.id }),
            // an unlocked node without its unlock record (and entitlement)
            "orphan-unlocked-node" to s.copy(nodes = s.nodes.map { if (it.id == w.T2) it.copy(state = StoryRules.UNLOCKED) else it }),
            // two entitlements bound to one node
            "double-bound" to s.copy(ents = (s.ents + Entitlement("sent:finish:9002:1", "finish", StoryRules.titleArc(9002), StoryRules.CHAPTER, t0 + 5, StoryRules.BOUND, w.T2) +
                Entitlement("sent:finish:9002:2", "finish", StoryRules.titleArc(9002), StoryRules.CHAPTER, t0 + 6, StoryRules.BOUND, w.T2)).sortedBy { it.id }),
        )
        for ((name, b) in bad) {
            assertNotNull(name, StoryRules.problem(b.sorted()))
            // normal persistence refuses it ...
            assertNotNull(name, StoryRules.transitionProblem(s, b.sorted()))
            // ... and so does backup decoding
            try { StoryBackup.decode(StoryBackup.encode(b.sorted())); fail(name) } catch (e: StoryError) { assertTrue(name, e.code.startsWith("backup:")) }
        }
    }

    @Test fun `V02 a restore killed after the story was replaced comes back exactly on the next start`() = runBlocking {
        val h = hero(listOf(finish(9001, 1, t0 + 1)))
        val mine = rec(world(), h).first
        val phone = Phone(mine, h.rpg)
        val items0 = phone.items; val hero0 = phone.hero
        val other = BackupFormat.seal(RestoreEngine(Phone(StoryRules.activate(StoryState(), t0 - 9)), tmp(), true, "t").snapshot())
        val dir = tmp()
        try {
            RestoreEngine(phone, dir, true, "t", checkpoint = { if (it == "stores-written") throw Kill() }).restore(other)
            fail("the kill must end the restore")
        } catch (e: Kill) { }
        // The story was already replaced when the app died.
        assertEquals(StoryRules.activate(StoryState(), t0 - 9), phone.story)
        val r = RestoreEngine(phone, dir, true, "t").recoverIfNeeded()
        assertTrue("$r", r is RestoreResult.RolledBack)
        assertEquals(StoryBackup.fingerprint(mine), StoryBackup.fingerprint(phone.story))
        assertEquals(items0, phone.items)
        assertEquals(BackupFormat.json.encodeToString(RpgState.serializer(), hero0), BackupFormat.json.encodeToString(RpgState.serializer(), phone.hero))
        assertNull(RestoreEngine(phone, dir, true, "t").recoverIfNeeded())
    }

    @Test fun `V02 a restore failing after the story was replaced rolls story, titles and hero back exactly`() = runBlocking {
        val h = hero(listOf(finish(9001, 1, t0 + 1)))
        val mine = rec(world(), h).first
        val phone = Phone(mine, h.rpg)
        val items0 = phone.items; val hero0 = phone.hero
        val other = BackupFormat.seal(RestoreEngine(Phone(), tmp(), true, "t").snapshot())
        var once = true
        val r = RestoreEngine(phone, tmp(), true, "t", checkpoint = { if (it == "stores-written" && once) { once = false; throw IllegalStateException("disk") } }).restore(other)
        assertTrue("$r", r is RestoreResult.RolledBack)
        assertEquals(StoryBackup.fingerprint(mine), StoryBackup.fingerprint(phone.story))
        assertEquals(items0, phone.items)
        assertEquals(BackupFormat.json.encodeToString(RpgState.serializer(), hero0), BackupFormat.json.encodeToString(RpgState.serializer(), phone.hero))
    }

    private class Kill : Error("killed")

    @Test fun `story kinds are registered D128 ids`() {
        val s = world()
        assertTrue(s.nodes.all { StoryRules.isMinted(it.id, "snd") })
        assertTrue(s.arcs.all { com.hobbies.tracker.data.Ids.isNewKindId(it.id) })
        assertEquals("sent:finish:9001:1", Trigger("finish", listOf(9001L, 1), "arc:t9001", StoryRules.CHAPTER, 0, true).entId)
    }
}
