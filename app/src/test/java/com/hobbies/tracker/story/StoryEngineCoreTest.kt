package com.hobbies.tracker.story

import com.hobbies.tracker.rpg.CompanionEvo
import com.hobbies.tracker.rpg.CompanionRec
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.LedgerEntry
import com.hobbies.tracker.rpg.RewardLedger
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.StableRewards
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * P6-01a (save-free part; design `reports/P6-01_P6-04_design.md` §3.1, D243, AC1–AC3): the engine pass, the real
 * big-achievement events, validator hardening and branch cancel. Synthetic data only (made-up titles and hero).
 */
class StoryEngineCoreTest {
    private val t0 = 1_800_000_000_000L
    private val day = 86_400_000L
    private var n = 0
    private fun mint(kind: String) = kind + "_" + "6e" + "%030x".format(++n)
    private val titles = listOf(9001L, 9002L)

    private fun finish(item: Long, at: Long, live: Boolean = true) = Trigger("finish", listOf(item, 1), StoryRules.titleArc(item), StoryRules.CHAPTER, at, live)
    private fun inputs(
        triggers: List<Trigger> = emptyList(), events: List<SceneTriggers.Event> = emptyList(), scenesFrom: Long = t0,
        now: Long = t0 + 10 * day, titles: List<Long> = this.titles,
    ) = StoryEngine.Inputs(triggers, events, scenesFrom, titles.map { Frontier(it, 1, 1000.0) }, titles, "Ilse", "Cinder",
        companionOf = { if (it == 9001L) "Ember" else null }, titleName = { "Made-up Tale $it" }, now = now)
    private fun start() = StoryRules.activate(StoryState(), t0)

    // ------------------------------------------------------------------------------------------ the engine pass

    @Test fun `one pass plans, writes, and unlocks only what a recorded trigger owes, and the engine settles`() {
        val stage = Trigger("stage", listOf(1), StoryRules.MAIN, StoryRules.PANELS, t0 + day / 2, true)
        val inp = inputs(triggers = listOf(stage, finish(9001, t0 + day)), events = listOf(SceneTriggers.Event("level", "level:5", t0 + 2 * day)))
        val p = StoryEngine.pass(start(), StoryDesk.Desk(), inp, StoryEngine.MockStoryWriter, ::mint)
        assertNull(StoryRules.problem(p.state))
        // 3 beats per title arc + 2 main beats (one per side fact: a main beat never cites nothing); all written.
        assertEquals(8, p.planned); assertEquals(8, p.stored); assertEquals(0, p.refused)
        val v = StoryRules.view(p.state)
        // The finish unlocks title 1's first chapter; the boss stage owed before it then gets the main beat citing that
        // chapter's fact (the main story waits for the side story); the level-up gets its scene.
        assertEquals(setOf("CHAPTER", "PANELS", "SCENE"), v.nodes.map { it.kind }.toSet())
        assertEquals(3, p.unlocks.size); assertEquals(0, v.owed)
        assertEquals(1, p.scenes().size)
        // Second pass: only the beat that reading used up is planned again (title 1 is back to 3 unread beats), nothing
        // unlocks twice; a third pass with the same inputs changes nothing (it settles).
        val p2 = StoryEngine.pass(p.state, p.desk, inp, StoryEngine.MockStoryWriter, ::mint)
        assertEquals(1, p2.planned); assertEquals(1, p2.stored); assertTrue(p2.unlocks.isEmpty())
        assertEquals(StoryPlanner.HORIZON, StoryPlanner.open(p2.state, StoryRules.titleArc(9001)))
        val p3 = StoryEngine.pass(p2.state, p2.desk, inp, StoryEngine.MockStoryWriter, ::mint)
        assertEquals(p2.state, p3.state); assertEquals(0, p3.planned); assertEquals(0, p3.stored); assertTrue(p3.unlocks.isEmpty())
    }

    @Test fun `nothing is unlocked without a trigger, and a story that is off does nothing`() {
        val p = StoryEngine.pass(start(), StoryDesk.Desk(), inputs(), StoryEngine.MockStoryWriter, ::mint)
        assertEquals(0, StoryRules.view(p.state).nodes.size)
        assertTrue(p.state.nodes.none { StoryRules.unlocked(it) })
        val off = StoryEngine.pass(StoryState(), StoryDesk.Desk(), inputs(triggers = listOf(finish(9001, t0 + day))), StoryEngine.MockStoryWriter, ::mint)
        assertEquals(StoryState(), off.state); assertTrue(off.unlocks.isEmpty())
    }

    @Test fun `no scene before scenesFrom, none when scenes are off, and the old history stays prologue`() {
        val ev = listOf(SceneTriggers.Event("level", "level:3", t0 - 1), SceneTriggers.Event("raid", "raid:2026-12-14", t0 + day))
        val p = StoryEngine.pass(start(), StoryDesk.Desk(), inputs(events = ev, scenesFrom = t0), StoryEngine.MockStoryWriter, ::mint)
        assertEquals(listOf("sent:raid:2026-12-14"), p.state.ents.filter { it.cls == StoryRules.SCENE }.map { it.id })
        val off = StoryEngine.pass(start(), StoryDesk.Desk(), inputs(events = ev, scenesFrom = 0), StoryEngine.MockStoryWriter, ::mint)
        assertTrue(off.state.ents.none { it.cls == StoryRules.SCENE })
    }

    @Test fun `an evolution scene names its own companion and the final form names its title`() {
        val ev = listOf(SceneTriggers.Event("evolve", "evolve:9001:${Companions.FORMS - 1}", t0 + day))
        val p = StoryEngine.pass(start(), StoryDesk.Desk(), inputs(events = ev), StoryEngine.MockStoryWriter, ::mint)
        val scene = p.scenes().single().second
        assertTrue(scene.text.contains("Ember")); assertTrue(scene.text.contains("Made-up Tale 9001"))
        assertFalse(scene.text.contains("{"))
    }

    @Test fun `a taken-back achievement earns no new scene, and a read scene stays read`() {
        val ev = listOf(SceneTriggers.Event("level", "level:4", t0 + day))
        val p = StoryEngine.pass(start(), StoryDesk.Desk(), inputs(events = ev), StoryEngine.MockStoryWriter, ::mint)
        assertEquals(1, StoryRules.view(p.state).nodes.count { it.kind == "SCENE" })
        val p2 = StoryEngine.pass(p.state, p.desk, inputs(events = emptyList()), StoryEngine.MockStoryWriter, ::mint)
        assertNull(StoryRules.transitionProblem(p.state, p2.state))
        assertEquals(1, StoryRules.view(p2.state).nodes.count { it.kind == "SCENE" })
        // The same event back again: still one scene (same id), never two.
        val p3 = StoryEngine.pass(p2.state, p2.desk, inputs(events = ev), StoryEngine.MockStoryWriter, ::mint)
        assertEquals(1, p3.state.ents.count { it.cls == StoryRules.SCENE })
    }

    @Test fun `an owed unread scene is withdrawn when its event is undone`() {
        // Owe a scene through reconcile only (no scene writer ran), then the event disappears.
        val s0 = start()
        val tr = StoryEngine.sceneTriggers(s0, listOf(SceneTriggers.Event("level", "level:6", t0 + day)), t0)
        val owed = StoryRules.reconcile(s0, tr, emptyList(), t0 + 2 * day).first
        assertEquals(StoryRules.OWED, owed.ent("sent:level:6")!!.state)
        val back = StoryEngine.sceneTriggers(owed, emptyList(), t0)
        assertEquals(listOf(false), back.map { it.live })
        val p = StoryEngine.pass(owed, StoryDesk.Desk(), inputs(events = emptyList()), StoryEngine.MockStoryWriter, ::mint)
        assertEquals(StoryRules.WITHDRAWN, p.state.ent("sent:level:6")!!.state)
        assertTrue(StoryRules.view(p.state).nodes.none { it.kind == "SCENE" })
    }

    @Test fun `a title arc's companion fall scene is never written from the big-achievement templates`() {
        val s0 = start()
        val fall = Trigger("cfell", listOf(9001L), StoryRules.titleArc(9001), StoryRules.SCENE, t0 + day, true)
        val p = StoryEngine.pass(s0, StoryDesk.Desk(), inputs(triggers = listOf(fall)), StoryEngine.MockStoryWriter, ::mint)
        assertEquals(StoryRules.OWED, p.state.ent("sent:cfell:9001")!!.state)
        assertTrue(p.state.nodes.none { it.kind == "SCENE" })
    }

    @Test fun `refused drafts keep beats planned, two tries per beat, and a throwing writer counts as refused`() {
        val bad = StoryEngine.Writer { s, id -> MockWriter.bad(s, id, MockWriter.Bad.REWARD_FIELD) }
        val p = StoryEngine.pass(start(), StoryDesk.Desk(), inputs(titles = listOf(9001L)), bad, ::mint)
        assertEquals(0, p.stored); assertEquals(p.state.nodes.size, p.refused)
        assertTrue(p.codes.contains("fields"))
        assertTrue(p.state.nodes.all { it.state == StoryRules.PLANNED })
        val p2 = StoryEngine.pass(p.state, p.desk, inputs(titles = listOf(9001L)), bad, ::mint)
        val p3 = StoryEngine.pass(p2.state, p2.desk, inputs(titles = listOf(9001L)), bad, ::mint)
        assertEquals(0, p3.refused)  // every beat used its 2 tries: no blind resend (D154)
        val boom = StoryEngine.Writer { _, _ -> throw IllegalStateException("model down") }
        val q = StoryEngine.pass(start(), StoryDesk.Desk(), inputs(titles = listOf(9001L)), boom, ::mint)
        assertEquals(0, q.stored); assertTrue(q.refused > 0); assertNull(StoryRules.problem(q.state))
    }

    @Test fun `a pass asks the writer at most MAX_REQUESTS times`() {
        var asked = 0
        val counting = StoryEngine.Writer { s, id -> asked++; MockWriter.write(s, id) }
        val many = (1L..6L).map { 9000 + it }
        val p = StoryEngine.pass(start(), StoryDesk.Desk(), inputs(titles = many), counting, ::mint)
        assertEquals(StoryEngine.MAX_REQUESTS, asked); assertEquals(StoryEngine.MAX_REQUESTS, p.stored)
    }

    // ------------------------------------------------------------------------------------------ choices and cancel

    private fun withChoice(): Pair<StoryState, StoryDesk.Desk> {
        var s = start(); s = StoryRules.ensureArc(s, StoryRules.MAIN)
        val ask = mint(StoryRules.NODE)
        s = StoryRules.plan(s, Node(ask, StoryRules.MAIN, 1, "SCENE", StoryRules.SCENE, StoryRules.PREPARED, 1, text = "A fork in the road."))
        s = StoryRules.addChoice(s, ask, listOf("bridge", "ford"))
        val cid = s.choices.single().id
        s = StoryRules.reconcile(s, listOf(Trigger("level", listOf(2), StoryRules.MAIN, StoryRules.SCENE, t0 + 1, true)), emptyList(), t0 + 2).first
        s = s.copy(ents = s.ents.map { it.copy(state = StoryRules.BOUND, node = ask) })
        s = StoryRules.reconcile(s, listOf(Trigger("level", listOf(2), StoryRules.MAIN, StoryRules.SCENE, t0 + 1, true)), emptyList(), t0 + 2).first
        assertTrue(StoryRules.unlocked(s.node(ask)!!))
        val bridge = mint(StoryRules.NODE); val ford = mint(StoryRules.NODE)
        s = StoryRules.plan(s, Node(bridge, StoryRules.MAIN, 2, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1, route = Route(cid, "bridge")))
        s = StoryRules.plan(s, Node(ford, StoryRules.MAIN, 3, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1, route = Route(cid, "ford")))
        var d = StoryDesk.Desk()
        d = StoryDesk.request(s, d, bridge, ::mint)!!.first
        d = StoryDesk.request(s, d, ford, ::mint)!!.first
        return s to d
    }

    @Test fun `a pick cancels only the other branch's unreleased nodes and their queued jobs (AC2)`() = runBlocking {
        val (s, d) = withChoice()
        val cid = s.choices.single().id
        val read = StoryRules.view(s).nodes
        val c = StoryEngine.choose(s, d, cid, "ford", t0 + 3)
        assertEquals(1, c.cancelledNodes.size); assertEquals(1, c.cancelJobs.size)
        assertEquals(StoryRules.CANCELLED, c.state.node(c.cancelledNodes.single())!!.state)
        assertEquals("bridge", c.state.node(c.cancelledNodes.single())!!.route!!.option)
        assertEquals(read, StoryRules.view(c.state).nodes)  // unlocked chapters byte-identical
        assertNull(StoryRules.transitionProblem(s, c.state))
        val asked = mutableListOf<String>()
        val done = StoryEngine.cancelQueued(c.cancelJobs + "job_unknown", StoryEngine.Jobs { id -> asked += id; id != "job_unknown" })
        assertEquals(c.cancelJobs, done); assertEquals(c.cancelJobs + "job_unknown", asked)
        // A queue that throws is skipped, never retried in a loop.
        assertTrue(StoryEngine.cancelQueued(c.cancelJobs, StoryEngine.Jobs { throw java.io.IOException("down") }).isEmpty())
    }

    // ------------------------------------------------------------------------------------------ real events (D243)

    private fun companion(item: Long, vararg forms: Pair<Int, Boolean>) = CompanionRec("cmp:$item", item, t0, "quad", 1L, "Comp$item", "MANGA",
        form = forms.maxOf { it.first }, evos = forms.map { (f, base) -> CompanionEvo("cfm:$item:$f", f, t0 + f * day, base = base) })

    @Test fun `events come from claimed level and raid ids with their ledger times, and from non-baseline forms`() {
        val hero = RpgState(
            claimed = setOf("level:1", "level:2", "level:7", "level:07", "raid:2026-12-14", "raid:bad", "drop:1", "gym:2026-12-01", "prayer:fajr:2026-12-01", "habit:1"),
            ledger = RewardLedger(version = 1, entries = listOf(
                LedgerEntry(1, "level:2", "level", t0 + day), LedgerEntry(2, "raid:2026-12-14", "raid", t0 + 2 * day),
            )),
            stable = StableRewards(companions = mapOf("9001" to companion(9001, 0 to true, 1 to true, 2 to false, 3 to false), "9002" to companion(9003, 1 to false))),
        )
        val ev = SceneEvents.of(hero, null)
        assertEquals(listOf("level:7", "level:2", "evolve:9001:2", "raid:2026-12-14", "evolve:9001:3"), ev.map { it.key })
        // level:7 has no ledger time (folded/older): time 0, before any scenesFrom, earns nothing.
        assertEquals(0L, ev.first { it.key == "level:7" }.at)
        assertTrue(SceneTriggers.triggers(ev, t0).none { it.entId == "sent:level:7" })
        // No private habit input exists: gym, prayer and habit claims give no event.
        assertTrue(ev.none { it.key.startsWith("gym") || it.key.startsWith("prayer") || it.key.startsWith("habit") })
    }

    @Test fun `evolution templates follow the real form count, each form more epic`() {
        assertEquals("scene.evolve.2", SceneEvents.template("evolve", "evolve:1:1"))
        assertEquals("scene.evolve.3", SceneEvents.template("evolve", "evolve:1:${Companions.FORMS - 2}"))
        assertEquals("scene.evolve.final", SceneEvents.template("evolve", "evolve:1:${Companions.FORMS - 1}"))
        assertEquals(SceneTexts.pick("raid", "raid:2026-12-14"), SceneEvents.template("raid", "raid:2026-12-14"))
        assertEquals(9001L, SceneEvents.itemOf("evolve:9001:3")); assertNull(SceneEvents.itemOf("level:3"))
    }

    private fun days(from: LocalDate, n: Int) = (0 until n).map { from.plusDays(it.toLong()) }.toSet()
    private fun streak(active: Set<LocalDate>, today: LocalDate, pause: Set<LocalDate> = emptySet(), saved: Set<LocalDate> = emptySet(), freeze: Boolean = false) =
        SceneEvents.StreakDays(active, pause, saved, freeze, today, active.associateWith { it.toEpochDay() * day + 1 }, dayStart = { it.toEpochDay() * day })

    @Test fun `streak tiers fire once per tier per streak, keyed by the streak's first day`() {
        val d0 = LocalDate.of(2026, 11, 1)
        val ev = SceneEvents.streakEvents(streak(days(d0, 31), d0.plusDays(40)))
        assertEquals(listOf("streak:silver:2026-11-01", "streak:gold:2026-11-01"), ev.map { it.key })
        assertEquals(d0.plusDays(6).toEpochDay() * day + 1, ev[0].at)
        // A break, then a new 7-day streak: a new silver scene.
        val again = SceneEvents.streakEvents(streak(days(d0, 7) + days(d0.plusDays(10), 7), d0.plusDays(20)))
        assertEquals(listOf("streak:silver:2026-11-01", "streak:silver:2026-11-11"), again.map { it.key })
        // Six days: nothing (Undo of the 7th day withdraws the event).
        assertTrue(SceneEvents.streakEvents(streak(days(d0, 6), d0.plusDays(6))).isEmpty())
    }

    @Test fun `break days bridge, saved days count, one freeze a week`() {
        val d0 = LocalDate.of(2026, 11, 2)  // a Monday
        // Day 4 is a break day: it neither counts nor breaks, so the 7th counted day is day 8.
        val p = SceneEvents.streakEvents(streak(days(d0, 8) - d0.plusDays(3), d0.plusDays(9), pause = setOf(d0.plusDays(3))))
        assertEquals(listOf("streak:silver:2026-11-02"), p.map { it.key })
        assertEquals(d0.plusDays(7).toEpochDay() * day + 1, p[0].at)
        // Day 4 saved by a bought freeze: it counts (7th day = day 7, no log that day is needed for day 4).
        val s = SceneEvents.streakEvents(streak(days(d0, 7) - d0.plusDays(3), d0.plusDays(9), saved = setOf(d0.plusDays(3))))
        assertEquals(listOf("streak:silver:2026-11-02"), s.map { it.key })
        // The weekly freeze covers one missed day, not two in the same week.
        val f1 = SceneEvents.streakEvents(streak(days(d0, 7) - d0.plusDays(3), d0.plusDays(9), freeze = true))
        assertEquals(1, f1.size)
        val f2 = SceneEvents.streakEvents(streak(days(d0, 8) - d0.plusDays(2) - d0.plusDays(4), d0.plusDays(9), freeze = true))
        assertTrue(f2.isEmpty())
    }

    // ------------------------------------------------------------------------------------------ validator hardening

    @Test fun `a repeated key anywhere in a draft refuses it`() {
        assertTrue(DraftCheck.repeatedKey("""{"text":"a","text":"b"}"""))
        assertTrue(DraftCheck.repeatedKey("""{"text":"a","panels":[{"picture":"p","picture":"q"}]}"""))
        assertFalse(DraftCheck.repeatedKey("""{"text":"a","panels":[{"picture":"p"},{"picture":"q"}]}"""))
        assertFalse(DraftCheck.repeatedKey("""{"text":"a \"text\": b","cites":["text","text"]}"""))
        assertFalse(DraftCheck.repeatedKey("""{"text":"back\\","cites":[]}"""))
        assertEquals("fields", DraftCheck.decode("""{"text":"a","text":"b"}""").second)
        assertEquals("a", DraftCheck.decode("""{"text":"a"}""").first!!.text)
    }

    @Test fun `game words, guilt aimed at the owner and control characters are refused, literary words pass`() {
        fun codes(t: String) = DraftCheck.contentProblems(ProposedDraft(t))
        assertEquals(listOf("game-words"), codes("You gained 50 XP and a loot box."))
        assertEquals(listOf("game-words"), codes("Ilse levelled up."))
        assertEquals(listOf("guilt"), codes("Where have you been? You abandoned us."))
        assertEquals(listOf("control"), codes("A line\u0007 with a bell."))
        assertEquals(listOf("control"), codes("Mirror ‮text"))
        assertTrue(codes("A gold flame lit the river's level; the bandits' loot lay scattered.\n\nShe missed him.").isEmpty())
        for ((k, smp) in MockWriter.SAMPLES) {
            val all = buildList { add(smp.prose); smp.panels.forEach { p -> add(p.caption); add(p.picture); p.lines.forEach { add(it.second) } } }
            for (t in all) assertTrue("sample $k", codes(t).isEmpty())
        }
        for (k in SceneTexts.ALL.keys) assertTrue(k, codes(SceneTexts.render(k, "Ilse", "Cinder")).isEmpty())
    }

    @Test fun `escaped spellings of one key are the same key`() {
        val esc = "{\"te\\u0078t\":\"a\",\"text\":\"b\"}"
        assertTrue(DraftCheck.repeatedKey(esc))
        assertEquals("fields", DraftCheck.decode(esc).second)
        assertFalse(DraftCheck.repeatedKey("{\"te\\u0078t\":\"a\",\"cites\":[]}"))
    }

    @Test fun `literary words and quoted speech pass, counted payouts and lookalikes do not`() {
        fun codes(t: String) = DraftCheck.contentProblems(ProposedDraft(t))
        for (ok in listOf("The lantern burst into shards.", "She paid in gold coins.", "Glass stickers of frost on the pane.",
            "\"Where have you been?\" the toll-woman asked Ilse.", "\u201CYou abandoned us,\u201D the hermit told the river.",
            "Malcolm proved the road was older than the sea.", "The box pole leaned.")) assertTrue(ok, codes(ok).isEmpty())
        for (bad in listOf("You gained 50XP.", "Ilse earned 3 shards.", "+200 gold for the raid.", "Ilse leveled  up.", "Ilse levelled-up.",
            "\uFF38\uFF30 for everyone.", "Where have you been? The road waited.")) assertTrue(bad, codes(bad).isNotEmpty())
        assertEquals(listOf("control"), codes("Zero\u200Bwidth"))
        assertTrue(codes("'Where have you been?' she asked.").isEmpty())
        assertTrue(DraftCheck.contentProblems(ProposedDraft("The ford.", listOf(DraftPanel("A river.", lines = listOf(DraftLine("hero", "Where have you been?")))))).isEmpty())
        assertTrue(codes("Ilse levels up.").isNotEmpty()); assertTrue(codes("Ilse is leveling up.").isNotEmpty())
        assertTrue(codes("The hermit's daughter wasn't 'there'.").isEmpty())
    }

    @Test fun `started titles are planned first, then titles with an arc`() {
        assertEquals(listOf(50L, 60L, 1L, 2L), StoryEngine.titlesToPlan(listOf(60L, 50L, 60L, -1L), setOf(2L, 1L, 50L, 3L), 4))
        assertEquals(listOf(1L, 2L), StoryEngine.titlesToPlan(emptyList(), setOf(2L, 1L), 6))
    }

    @Test fun `a chapter owed with nothing written shows as pending, never fake text (AC6)`() {
        val refuse = StoryEngine.Writer { _, _ -> "{" }
        val p = StoryEngine.pass(start(), StoryDesk.Desk(), inputs(triggers = listOf(finish(9001, t0 + day)), titles = listOf(9001L)), refuse, ::mint)
        val v = StoryRules.view(p.state)
        assertEquals(1, v.owed); assertTrue(v.nodes.isEmpty()); assertTrue(v.facts.isEmpty())
    }

    @Test fun `an event that is still there but lost its time is not taken back (ledger fold)`() {
        val s0 = start()
        val owed = StoryRules.reconcile(s0, StoryEngine.sceneTriggers(s0, listOf(SceneTriggers.Event("level", "level:6", t0 + day)), t0), emptyList(), t0 + 2 * day).first
        val again = StoryEngine.sceneTriggers(owed, listOf(SceneTriggers.Event("level", "level:6", 0L)), t0)
        assertTrue(again.isEmpty())
        assertEquals(StoryRules.OWED, StoryRules.reconcile(owed, again, emptyList(), t0 + 3 * day).first.ent("sent:level:6")!!.state)
    }

    @Test fun `a taken-back event is withdrawn even when scenes count from before the story`() {
        // The shadow's on:all case: scenesFrom (1) is earlier than storyFrom (t0).
        val s0 = start()
        val tr = StoryEngine.sceneTriggers(s0, listOf(SceneTriggers.Event("level", "level:6", t0 + day)), 1L)
        val owed = StoryRules.reconcile(s0, tr, emptyList(), t0 + 2 * day).first
        val back = StoryEngine.sceneTriggers(owed, emptyList(), 1L)
        assertEquals(t0 + day, back.single().at)
        assertEquals(StoryRules.WITHDRAWN, StoryRules.reconcile(owed, back, emptyList(), t0 + 3 * day).first.ent("sent:level:6")!!.state)
    }

    @Test fun `a tier reached on a frozen day is dated by the next logged day`() {
        val d0 = LocalDate.of(2026, 11, 2)
        val ev = SceneEvents.streakEvents(streak(days(d0, 8) - d0.plusDays(6), d0.plusDays(9), freeze = true))
        assertEquals(1, ev.size)
        assertEquals(d0.plusDays(7).toEpochDay() * day + 1, ev.single().at)
    }

    @Test fun `the P4-13 queue cancels a planned story job once (QueueJobs)`() = runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("p601a").toFile()
        try {
            val gw = com.hobbies.tracker.generation.MockGenGateway(com.hobbies.tracker.generation.MockGenGateway.Persist.Memory())
            val lib = com.hobbies.tracker.pictures.PictureLibrary(dir, com.hobbies.tracker.pictures.MemoryLibraryStore(), source = { null },
                freeBytes = { 10L shl 30 }, generation = { 0L }, now = { t0 })
            val jobs = com.hobbies.tracker.generation.MemoryJobStore()
            var k = 0
            val q = com.hobbies.tracker.generation.GenQueue(jobs, gw, lib, "com.hobbies.tracker.test",
                { com.hobbies.tracker.generation.GenKeys.historyId(1_700_000_000_000L, -42L) }, now = { t0 }, newJobId = { "job_" + "%032x".format(++k) })
            assertTrue(q.plan(com.hobbies.tracker.generation.GenRequest("hero", "lab.hero", "ent_test:lab.hero", route = "mock-hero")) is com.hobbies.tracker.generation.GenQueue.Planned.Added)
            val id = jobs.all().single().jobId
            val qj = StoryEngine.QueueJobs(q)
            assertEquals(listOf(id), StoryEngine.cancelQueued(listOf(id, "job_" + "f".repeat(32)), qj))
            assertFalse(qj.cancel(id))  // already cancelled: never twice
        } finally { dir.deleteRecursively() }
    }
}
