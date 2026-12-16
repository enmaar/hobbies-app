package com.hobbies.tracker.story

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** P6-01p (design `reports/P6-01_P6-04_design.md` §3.1, AC1–AC3, AC6): planner, draft check, desk, scene triggers. */
class StoryEngineTest {
    private val t0 = 1_800_000_000_000L
    private val titles = listOf(9001L, 9002L, 9003L)
    private var n = 0
    private fun mint(kind: String) = kind + "_" + "6e" + "%030x".format(++n)
    private fun planned(): StoryState = StoryPlanner.plan(StoryRules.activate(StoryState(), t0), titles, ::mint).state
    private val seenAll = titles.map { Frontier(it, 1, 1000.0) }

    /** Writes every planned node with the mock writer through the desk. */
    private fun writeAll(s0: StoryState): StoryState {
        var s = s0; var d = StoryDesk.Desk()
        for (node in s.nodes.filter { it.state == StoryRules.PLANNED }.map { it.id }) {
            val (d2, t) = StoryDesk.request(s, d, node, ::mint)!!
            val r = StoryDesk.receive(s, d2, t.job, MockWriter.write(s, node), emptyList(), ::mint)
            assertEquals("node $node: ${r.codes}", StoryDesk.Outcome.STORED, r.outcome)
            s = r.state; d = r.desk
        }
        return s
    }
    private fun finish(item: Long, at: Long) = Trigger("finish", listOf(item, 1), StoryRules.titleArc(item), StoryRules.CHAPTER, at, true)
    private fun stage(k: Int, at: Long) = Trigger("stage", listOf(k), StoryRules.MAIN, StoryRules.PANELS, at, true)

    @Test fun `planner keeps a horizon per arc and is idempotent`() {
        val s = planned()
        for (t in titles) assertEquals(StoryPlanner.HORIZON, StoryPlanner.open(s, StoryRules.titleArc(t)))
        assertEquals(StoryPlanner.HORIZON, StoryPlanner.open(s, StoryRules.MAIN))
        assertNull(StoryRules.problem(s))
        val again = StoryPlanner.plan(s, titles, ::mint)
        assertTrue(again.added.isEmpty()); assertEquals(s, again.state)
        // Off = nothing planned.
        assertTrue(StoryPlanner.plan(StoryState(), titles, ::mint).added.isEmpty())
    }

    @Test fun `main beats each cite a different side fact and wait for that side chapter (AC1)`() {
        val s = writeAll(planned())
        val main = s.nodes.filter { it.arc == StoryRules.MAIN }
        assertEquals(3, main.size)
        val cited = main.map { it.facts.single() }
        assertEquals(cited.toSet().size, 3)
        for (f in cited) assertTrue(s.node(s.facts.first { it.id == f }.versions.first().by)!!.arc != StoryRules.MAIN)
        // A main panel owed before any side chapter is read stays owed ("on its way"), never fake text.
        var (st, ev) = StoryRules.reconcile(s, listOf(stage(1, t0 + 1)), seenAll, t0 + 2)
        assertTrue(ev.isEmpty()); assertEquals(1, StoryRules.view(st).owed)
        // Read the first title's chapter: its fact becomes visible and the main panel unlocks.
        val r = StoryRules.reconcile(st, listOf(stage(1, t0 + 1), finish(9001, t0 + 3)), seenAll, t0 + 4)
        st = r.first; ev = r.second
        assertEquals(2, ev.size)
        val v = StoryRules.view(st)
        assertEquals(0, v.owed)
        // Same fact text in the novel chapter's world and the panel script's speaker (one canon for novel and manga).
        val mainNode = v.nodes.first { it.arc == StoryRules.MAIN }
        assertTrue(mainNode.text.startsWith("The ford was wider"))
        assertNull(StoryRules.problem(st))
    }

    @Test fun `bad drafts are refused and grant nothing (AC3)`() {
        var s = planned()
        // A mystery: hidden hint by the first main beat, truth by the third: its name must not leak anywhere earlier.
        val main = s.nodes.filter { it.arc == StoryRules.MAIN }.sortedBy { it.position }
        s = StoryPlanner.foreshadow(s, mint("fact"), "The Sealed Gate: something waits", "The Sealed Gate: the road ends at a gate of black iron", main[0].id, main[2].id)
        val side = s.nodes.first { it.arc == StoryRules.titleArc(9001) && it.position == 2 }.id
        fun codes(raw: String) = StoryDesk.request(s, StoryDesk.Desk(), side, ::mint)!!.let { (d, t) -> StoryDesk.receive(s, d, t.job, raw, emptyList(), ::mint) }
        assertEquals(listOf("fields"), codes(MockWriter.bad(s, side, MockWriter.Bad.REWARD_FIELD)).codes)
        assertEquals(listOf("locked"), codes(MockWriter.bad(s, side, MockWriter.Bad.LOCKED_NAME, "The Sealed Gate")).codes)
        assertEquals(listOf("frontier"), codes(MockWriter.bad(s, side, MockWriter.Bad.PAST_FRONTIER)).codes)
        assertEquals(listOf("speaker"), codes(MockWriter.bad(s, side, MockWriter.Bad.UNKNOWN_SPEAKER)).codes)
        assertEquals(listOf("malformed"), codes(MockWriter.bad(s, side, MockWriter.Bad.MALFORMED)).codes)
        for (k in MockWriter.Bad.entries) {
            val r = codes(MockWriter.bad(s, side, k, "The Sealed Gate"))
            // Nothing stored, node stays PLANNED; only the refused try is kept (P6-01a turn 2, D447: tries survive a restart).
            assertEquals(s, r.state.copy(tickets = s.tickets))
            assertEquals(listOf(StoryRules.TICKET_REFUSED), r.state.tickets.map { it.state })
            assertEquals(StoryRules.PLANNED, r.state.node(side)!!.state)
        }
        // The third main beat itself may say what it reveals; the first may not.
        val third = DraftCheck.decode(MockWriter.bad(s, main[2].id, MockWriter.Bad.LOCKED_NAME, "The Sealed Gate")).first!!
        assertFalse("locked" in DraftCheck.problems(s, main[2].id, third, DraftCheck.lockedPhrases(s)))
        val first = DraftCheck.decode(MockWriter.bad(s, main[0].id, MockWriter.Bad.LOCKED_NAME, "The Sealed Gate")).first!!
        assertTrue("locked" in DraftCheck.problems(s, main[0].id, first, DraftCheck.lockedPhrases(s)))
        // Citing a fact the reader can't see yet (another title's) is refused; a missing cite of the node's own fact too.
        val other = s.facts.first { f -> s.node(f.versions.first().by)!!.arc == StoryRules.titleArc(9002) }.id
        val good = DraftCheck.decode(MockWriter.write(s, side)).first!!
        assertEquals(listOf("cite"), DraftCheck.problems(s, side, good.copy(cites = listOf(other)), emptyList()))
        assertTrue("cite-missing" in DraftCheck.problems(s, main[0].id, DraftCheck.decode(MockWriter.write(s, main[0].id)).first!!.copy(cites = emptyList()), emptyList()))
        // A proposed fact that rewrites a visible fact's description is a contradiction (fix forward needs a revision).
        val visible = s.nodes.first { it.arc == StoryRules.titleArc(9001) && it.position == 1 }
        var u = StoryRules.prepare(s, visible.id, "x", emptyList())
        u = StoryRules.reconcile(u, listOf(finish(9001, t0 + 1)), seenAll, t0 + 2).first
        val name = StoryPlanner.sideName(9001)
        assertTrue("contradiction" in DraftCheck.problems(u, side, good.copy(facts = listOf(DraftFact("character", "$name: someone else entirely"))), emptyList()))
    }

    @Test fun `the draft has no field that could grant anything`() {
        val names = ProposedDraft.serializer().descriptor.let { d -> (0 until d.elementsCount).map { d.getElementName(it) } } +
            DraftPanel.serializer().descriptor.let { d -> (0 until d.elementsCount).map { d.getElementName(it) } } +
            DraftLine.serializer().descriptor.let { d -> (0 until d.elementsCount).map { d.getElementName(it) } }
        val banned = Regex("xp|gold|item|loot|reward|claim|unlock|entitle|choice|activity|level|sticker|coin|pay", RegexOption.IGNORE_CASE)
        assertTrue(names.toString(), names.none { banned.containsMatchIn(it) })
    }

    @Test fun `desk stores once per job, refuses unknown jobs and gives up after two tries (AC3)`() {
        val s = planned()
        val node = s.nodes.first { it.state == StoryRules.PLANNED && it.arc != StoryRules.MAIN }.id
        val (d1, t) = StoryDesk.request(s, StoryDesk.Desk(), node, ::mint)!!
        // The ticket carries no node id, fact id or title.
        val wire = t.toString()
        assertFalse(wire.contains("snd_") || wire.contains("fact_") || wire.contains("arc:") || wire.contains("9001"))
        assertNull(StoryDesk.request(s, d1, node, ::mint))  // one open request per node
        assertEquals(StoryDesk.Outcome.UNKNOWN_JOB, StoryDesk.receive(s, d1, mint("job"), MockWriter.write(s, node), emptyList(), ::mint).outcome)
        // A crash before storing: the same job is received again later and stored once.
        val r1 = StoryDesk.receive(s, d1, t.job, MockWriter.write(s, node), emptyList(), ::mint)
        assertEquals(StoryDesk.Outcome.STORED, r1.outcome)
        assertEquals(StoryRules.PREPARED, r1.state.node(node)!!.state)
        val dup = StoryDesk.receive(r1.state, r1.desk, t.job, MockWriter.write(s, node), emptyList(), ::mint)
        assertEquals(StoryDesk.Outcome.DUPLICATE, dup.outcome); assertEquals(r1.state, dup.state)
        // Two refused tries: given up, no third request (D154).
        val other = s.nodes.filter { it.state == StoryRules.PLANNED && it.arc != StoryRules.MAIN }[1].id
        var d = StoryDesk.Desk(); var st = s
        repeat(2) { i ->
            val (dd, tt) = StoryDesk.request(st, d, other, ::mint)!!
            val r = StoryDesk.receive(st, dd, tt.job, MockWriter.bad(st, other, MockWriter.Bad.REWARD_FIELD), emptyList(), ::mint)
            assertEquals(if (i == 0) StoryDesk.Outcome.REFUSED else StoryDesk.Outcome.GAVE_UP, r.outcome)
            d = r.desk; st = r.state
        }
        assertNull(StoryDesk.request(st, d, other, ::mint))
    }

    @Test fun `changing a choice with jobs in flight cancels only unreleased tickets (AC2)`() {
        var s = SyntheticWorld.build(StoryState(), t0, titles)
        // A new bridge-branch beat still being written, plus one on the ford branch.
        val bridge = mint("snd"); val ford = mint("snd")
        s = StoryRules.plan(s, Node(bridge, StoryRules.MAIN, 5, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1, deps = listOf(SyntheticWorld.M4A)))
        s = StoryRules.plan(s, Node(ford, StoryRules.MAIN, 4, "PANELS", StoryRules.PANELS, StoryRules.PLANNED, 1, deps = listOf(SyntheticWorld.M3B)))
        var d = StoryDesk.Desk()
        val tb = StoryDesk.request(s, d, bridge, ::mint)!!.also { d = it.first }.second
        val tf = StoryDesk.request(s, d, ford, ::mint)!!.also { d = it.first }.second
        // Show the question (M1 unlocked by a main trigger), keep a copy of what was read.
        s = StoryRules.reconcile(s, listOf(stage(1, t0 + 1)), seenAll, t0 + 2).first
        val read = StoryRules.view(s).nodes
        val (s2, cancelled) = StoryRules.choose(s, SyntheticWorld.CHOICE, "ford", t0 + 3)
        assertTrue(bridge in cancelled && SyntheticWorld.M3A in cancelled && ford !in cancelled)
        val (d2, jobs) = StoryDesk.cancel(d, cancelled)
        assertEquals(listOf(tb.job), jobs)
        assertTrue(tf.job in d2.open && tb.job in d2.closed)
        assertEquals(read, StoryRules.view(s2).nodes)  // unlocked chapters byte-identical
        // A late answer for the cancelled job is refused (not open any more), the canon stays.
        assertEquals(StoryDesk.Outcome.UNKNOWN_JOB, StoryDesk.receive(s2, d2, tb.job, "{}", emptyList(), ::mint).outcome)
    }

    @Test fun `scene triggers - only big achievements after scenesFrom, one per tier per streak, undo withdraws (D243)`() {
        val from = t0
        val day0 = LocalDate.of(2026, 12, 1)
        val days = (0 until 31).associate { day0.plusDays(it.toLong()) to from + it * 86_400_000L }
        val streak = SceneTriggers.streakEvents(days)
        assertEquals(listOf("streak:silver:2026-12-01", "streak:gold:2026-12-01"), streak.map { it.key })
        // Broken and rebuilt: a new streak earns its own silver; the old one isn't earned twice.
        val rebuilt = SceneTriggers.streakEvents(days + (0 until 7).associate { day0.plusDays(40L + it) to from + (40 + it) * 86_400_000L })
        assertEquals(3, rebuilt.size); assertEquals("streak:silver:2027-01-10", rebuilt.last().key)
        val events = streak + listOf(
            SceneTriggers.Event("level", "level:12", from + 5), SceneTriggers.Event("level", "level:11", from - 5),  // old: no scene
            SceneTriggers.Event("raid", "raid:2026-12-14", from + 6), SceneTriggers.Event("evolve", "evolve:c1:2", from + 7),
            SceneTriggers.Event("gym", "gym:2026-12-14", from + 8), SceneTriggers.Event("prayer", "prayer:2026-12-14", from + 9),  // never
            SceneTriggers.Event("level", "level:12", from + 50),  // duplicate: one scene
        )
        val tr = SceneTriggers.triggers(events, from)
        assertEquals(setOf("sent:level:12", "sent:raid:2026-12-14", "sent:evolve:c1:2", "sent:streak:silver:2026-12-01", "sent:streak:gold:2026-12-01"), tr.map { it.entId }.toSet())
        assertTrue(tr.all { it.cls == StoryRules.SCENE && it.arc == StoryRules.MAIN })
        assertTrue(SceneTriggers.triggers(events, 0).isEmpty())
        // Scenes are written locally, each bound to its own event, and unlock.
        var s = StoryRules.activate(StoryState(), from)
        s = StoryRules.reconcile(s, tr, emptyList(), from + 100).first
        s = StoryDesk.writeScenes(s, "Ilse", "Cinder", ::mint)
        val pre = StoryRules.reconcile(s, tr, emptyList(), from + 101).first
        assertNull(StoryRules.problem(pre))
        val v = StoryRules.view(pre)
        assertEquals(5, v.nodes.size); assertEquals(0, v.owed)
        val levelNode = pre.ent("sent:level:12")!!.node!!
        assertEquals(SceneTexts.render(SceneTexts.pick("level", "level:12"), "Ilse", "Cinder"), pre.node(levelNode)!!.text)
        // Undo before reading: the level scene is withdrawn and its written scene never goes to another event.
        var u = StoryRules.reconcile(s, listOf(tr.first { it.kind == "level" }.copy(live = false)), emptyList(), from + 102).first
        assertEquals(StoryRules.WITHDRAWN, u.ent("sent:level:12")!!.state)
        u = StoryDesk.writeScenes(u, "Ilse", "Cinder", ::mint)
        assertEquals(StoryRules.CANCELLED, u.node(levelNode)!!.state)
        val back = SceneTriggers.triggers(events.filter { it.key != "level:12" }, from, seenBefore = setOf("level:12"))
        assertFalse(back.first { it.kind == "level" }.live)
    }

    @Test fun `scene texts - stable pick, no reward or guilt words, placeholders filled`() {
        val words = Regex("\\b(xp|gold|loot|stickers?|shards?|levels?|rewards?|claims?|bonus|unlock(s|ed)?|pay(s|out)?|coins?|lonely|miss you|abandoned|disappointed|you forgot|where were you)\\b", RegexOption.IGNORE_CASE)
        for ((k, v) in SceneTexts.ALL) { assertFalse(k, words.containsMatchIn(v.first)); assertFalse(k, words.containsMatchIn(v.second)) }
        assertEquals(SceneTexts.pick("raid", "raid:2026-12-14"), SceneTexts.pick("raid", "raid:2026-12-14"))
        assertTrue(SceneTexts.pick("streak", "streak:gold:2026-12-01").startsWith("scene.streak.gold."))
        assertEquals("scene.evolve.final", SceneTexts.pick("evolve", "evolve:c1:4"))
        val t = SceneTexts.render("scene.streak.silver.2", "Ilse", "Cinder")
        assertFalse(t.contains("{")); assertTrue(t.contains("Cinder"))
    }

    @Test fun `every mock draft of the planned story passes and the whole story stays valid offline (AC6)`() {
        val s = writeAll(planned())
        assertTrue(s.nodes.none { it.state == StoryRules.PLANNED })
        val (st, ev) = StoryRules.reconcile(s, titles.mapIndexed { i, t -> finish(t, t0 + i + 1) } + (1..3).map { stage(it, t0 + 10 + it) }, seenAll, t0 + 20)
        assertEquals(6, ev.size)
        assertNull(StoryRules.problem(st))
        // Unlocked text is local: reading it again needs nothing else; locked text never passes the wall.
        val v = StoryRules.view(st)
        assertTrue(v.nodes.all { it.text.isNotBlank() })
        assertEquals(st.nodes.count { StoryRules.unlocked(it) }, v.nodes.size)
    }

    @Test fun `the proof page exists only in Hobbies Test`() {
        assertEquals("storyengine", com.hobbies.tracker.ui.screens.SettingsRoutes.pageKey("storyengine", isTest = true, workshopOn = false))
        assertNull(com.hobbies.tracker.ui.screens.SettingsRoutes.pageKey("storyengine", isTest = false, workshopOn = true))
    }

    @Test fun `review - scenes never use up main beats, and an undone scene is never given to another event`() {
        // B1: five titles, four scenes on the main arc, three main beats read: planning again still adds main beats.
        val five = listOf(9001L, 9002L, 9003L, 9004L, 9005L)
        var s = writeAll(StoryPlanner.plan(StoryRules.activate(StoryState(), t0), five, ::mint).state)
        val ev = (10..13).map { SceneTriggers.Event("level", "level:$it", t0 + it) }
        val tr = SceneTriggers.triggers(ev, t0) + five.mapIndexed { i, t -> finish(t, t0 + 20 + i) } + (1..3).map { stage(it, t0 + 30 + it) }
        s = StoryRules.reconcile(s, tr, five.map { Frontier(it, 1, 1000.0) }, t0 + 40).first
        s = StoryDesk.writeScenes(s, "Ilse", "Cinder", ::mint)
        s = StoryRules.reconcile(s, tr, five.map { Frontier(it, 1, 1000.0) }, t0 + 41).first
        assertEquals(4, s.nodes.count { it.cls == StoryRules.SCENE && StoryRules.unlocked(it) })
        assertEquals(3, s.nodes.count { it.arc == StoryRules.MAIN && it.cls == StoryRules.PANELS && StoryRules.unlocked(it) })
        val again = StoryPlanner.plan(s, five, ::mint)
        assertTrue(again.added.any { again.state.node(it)!!.arc == StoryRules.MAIN })
        assertTrue(again.state.nodes.filter { it.arc == StoryRules.MAIN && it.cls == StoryRules.PANELS }.all { n -> n.deps.all { again.state.node(it)!!.cls == StoryRules.PANELS } })
        // A F1: the level scene is written, then undone in the same pass as a new raid clear: the raid gets its own text.
        var u = StoryRules.activate(StoryState(), t0)
        val lvl = SceneTriggers.triggers(listOf(SceneTriggers.Event("level", "level:12", t0 + 1)), t0)
        u = StoryDesk.writeScenes(StoryRules.reconcile(u, lvl, emptyList(), t0 + 2).first, "Ilse", "Cinder", ::mint)
        val both = SceneTriggers.triggers(listOf(SceneTriggers.Event("raid", "raid:2026-12-14", t0 + 3)), t0, seenBefore = setOf("level:12"))
        u = StoryRules.reconcile(u, both, emptyList(), t0 + 4).first
        assertEquals(StoryRules.OWED, u.ent("sent:raid:2026-12-14")!!.state)
        u = StoryDesk.writeScenes(u, "Ilse", "Cinder", ::mint)
        u = StoryRules.reconcile(u, both, emptyList(), t0 + 5).first
        val raidNode = u.node(u.ent("sent:raid:2026-12-14")!!.node!!)!!
        assertEquals(SceneTexts.render(SceneTexts.pick("raid", "raid:2026-12-14"), "Ilse", "Cinder"), raidNode.text)
        assertNull(StoryRules.problem(u))
        // B4: the final evolution has its title filled (or a neutral phrase), and only form 4 is final.
        assertEquals("scene.evolve.2", SceneTexts.pick("evolve", "evolve:c1:9"))
        assertFalse(SceneTexts.render("scene.evolve.final", "Ilse", "Cinder").contains("tale of  "))
    }
}
