package com.hobbies.tracker.story

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** D1050–D1052: story pages along the way (opening page, every 10 % / 25-50-75 % / every 3rd session). Synthetic data only. */
class StoryPagesTest {
    private val t0 = 1_800_000_000_000L
    private val from = t0 + 1_000
    private val now = t0 + 50_000
    private var n = 0
    private fun mint(kind: String) = kind + "_" + "7a" + "%030x".format(++n)

    private fun manga(id: Long, ch: Int, total: Int?) = Item(id = id, title = "Synthetic $id", type = MediaType.MANGA, moment = Moment.QUICK,
        status = Status.ACTIVE, chapter = ch, totalChapters = total)
    private fun logs(vararg at: Long) = at.map { StoryPages.Log(it, "PLUS") }
    private fun steps(ts: List<Trigger>) = ts.map { it.parts[2] as String }

    @Test fun `a long title gets the opening page and every 10 percent it crosses, once`() {
        val i = manga(9101, 72, 120)
        val ts = StoryPages.triggers(i, 1, 0, logs(from + 1, from + 2), oldPos = 12.0, newPos = 72.0, from = from, now = now)
        assertEquals(listOf("start", "p20", "p30", "p40", "p50", "p60"), steps(ts))
        assertEquals(from + 1, ts.first().at)
        assertTrue(ts.drop(1).all { it.at == now && it.live && it.cls == StoryRules.PANELS && it.arc == StoryRules.titleArc(9101) })
        assertEquals("sent:page:9101:1:p20", ts[1].entId)
        // Same frontier again (nothing new logged): only the opening page, which the canon already has (same id).
        assertEquals(listOf("start"), steps(StoryPages.triggers(i, 1, 0, logs(from + 1), 72.0, 72.0, from, now)))
    }

    @Test fun `a short title gets pages at 25, 50 and 75 percent`() {
        val i = manga(9102, 24, 24)
        assertTrue(StoryPages.isShort(i))
        assertEquals(4, StoryPages.pageCount(i))
        assertEquals(listOf("start", "p25", "p50", "p75"), steps(StoryPages.triggers(i, 1, 0, logs(from + 5), 1.0, 24.0, from, now)))
        assertEquals(10, StoryPages.pageCount(manga(9103, 1, 120)))
    }

    @Test fun `no known length gives a page every 3rd counted session, finishes and old sessions not counted`() {
        val i = manga(9104, 30, null)
        val l = logs(t0, from + 1, from + 2, from + 3, from + 4, from + 5) + StoryPages.Log(from + 6, "FINISH") + logs(from + 7)
        val ts = StoryPages.triggers(i, 1, 0, l, null, 30.0, from, now)
        assertEquals(listOf("start", "s03", "s06"), steps(ts))
        assertEquals(listOf(from + 1, from + 3, from + 7), ts.map { it.at })
    }

    @Test fun `nothing before the clock, and a title started before it pages from where the story first saw it`() {
        val i = manga(9105, 60, 100)
        // Clock off, or no session after the clock: nothing.
        assertTrue(StoryPages.triggers(i, 1, 0, logs(from + 1), 0.0, 60.0, 0, now).isEmpty())
        assertTrue(StoryPages.triggers(i, 1, 0, logs(t0), 0.0, 60.0, from, now).isEmpty())
        // Started before the clock, no frontier yet: the opening page only (the frontier is stored by this pass).
        assertEquals(listOf("start"), steps(StoryPages.triggers(i, 1, 0, logs(t0, from + 1), null, 60.0, from, now)))
        // A run that began after the clock with no frontier counts from 0.
        assertEquals(listOf("start", "p10", "p20"), steps(StoryPages.triggers(manga(9106, 25, 100), 1, 0, logs(from + 1), null, 25.0, from, now)))
        // A later run counts only its own sessions.
        val r2 = StoryPages.triggers(i, 2, from + 10, logs(from + 1, from + 11), null, 10.0, from, now)
        assertEquals(listOf("start", "p10"), steps(r2)); assertEquals(from + 11, r2.first().at)
        assertEquals("sent:page:9105:2:start", r2.first().entId)
    }

    @Test fun `anime positions use the season counts`() {
        val i = Item(id = 9107, title = "Synthetic anime", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.ACTIVE,
            season = 2, episode = 3, seasonEpisodes = "12,12")
        assertTrue(StoryPages.isShort(i))
        assertEquals(0.625f, StoryPages.fractionAt(i, 20003.0)!!, 1e-4f)
        assertEquals(listOf("start", "p50"), steps(StoryPages.triggers(i, 1, 0, logs(from + 1), 10006.0, 20003.0, from, now)))
    }

    @Test fun `page ids are checked by the canon rules`() {
        val s = StoryRules.ensureArc(StoryRules.activate(StoryState(), t0), StoryRules.titleArc(9101))
        fun with(id: String, cls: String = StoryRules.PANELS) = s.copy(ents = listOf(Entitlement(id, "page", StoryRules.titleArc(9101), cls, t0, StoryRules.OWED)))
        assertNull(StoryRules.problem(with("sent:page:9101:1:p20")))
        assertNull(StoryRules.problem(with("sent:page:9101:1:start")))
        assertNull(StoryRules.problem(with("sent:page:9101:1:s09")))
        assertEquals("ent-id", StoryRules.problem(with("sent:page:9101:1:p15")))
        assertEquals("ent-id", StoryRules.problem(with("sent:page:9101:1:s04")))
        assertEquals("ent-page", StoryRules.problem(with("sent:page:9101:1:p20", StoryRules.CHAPTER)))
    }

    @Test fun `the engine plans the pages, writes them free and unlocks the earned ones in order`() {
        val item = manga(9101, 30, 120)
        val s0 = StoryEngine.switchOn(StoryState(), from).copy(frontiers = listOf(Frontier(9101, 1, 6.0)))
        val pages = StoryPages.triggers(item, 1, 0, logs(from + 1), 6.0, 30.0, from, now)
        fun inputs(tr: List<Trigger>, pos: Double) = StoryEngine.Inputs(tr, emptyList(), from, listOf(Frontier(9101, 1, pos)), listOf(9101L), "the hero", "the companion",
            now = now, pages = mapOf(9101L to StoryPages.pageCount(item)))
        var p = StoryEngine.pass(s0, StoryDesk.Desk(), inputs(pages, 30.0), StoryEngine.MockStoryWriter, ::mint)
        // Several passes write ahead and unlock in order (the planner keeps 3 pages ahead, each page needs the one before).
        repeat(4) { p = StoryEngine.pass(p.state, p.desk, inputs(pages, 30.0), StoryEngine.MockStoryWriter, ::mint) }
        val s = p.state
        val ents = s.ents.filter { it.trigger == "page" }
        assertEquals(listOf("sent:page:9101:1:p10", "sent:page:9101:1:p20", "sent:page:9101:1:start"), ents.map { it.id })
        assertTrue(ents.all { it.state == StoryRules.UNLOCKED })
        val pageNodes = s.nodes.filter { it.arc == StoryRules.titleArc(9101) && it.cls == StoryRules.PANELS }
        assertTrue(pageNodes.size <= StoryPages.pageCount(item))
        assertNull(StoryRules.problem(s))
        // The reader shows them as pages 1-3, before any chapter.
        val shelf = Reader.book(StoryRules.view(s), { "Synthetic 9101" }, emptySet()).shelves.first { it.arc == StoryRules.titleArc(9101) }
        assertEquals(listOf("Page 1", "Page 2", "Page 3"), shelf.chapters.filter { it.page }.map { it.label })
        // Undo / a lower position later: pages only move forward, nothing is withdrawn.
        val back = StoryEngine.pass(s, p.desk, inputs(StoryPages.triggers(item.copy(chapter = 3), 1, 0, logs(from + 1), 30.0, 3.0, from, now), 3.0),
            StoryEngine.MockStoryWriter, ::mint).state
        assertTrue(back.ents.filter { it.trigger == "page" }.all { it.state == StoryRules.UNLOCKED })
    }

    @Test fun `a short title never plans more than its 4 pages`() {
        val item = manga(9102, 24, 24)
        val s = StoryPlanner.plan(StoryEngine.switchOn(StoryState(), from), listOf(9102L), ::mint, horizon = 10, pages = mapOf(9102L to StoryPages.pageCount(item))).state
        assertEquals(4, s.nodes.count { it.arc == StoryRules.titleArc(9102) && it.cls == StoryRules.PANELS })
        // Chapters are still planned as before, in their own line.
        assertTrue(s.nodes.any { it.arc == StoryRules.titleArc(9102) && it.cls == StoryRules.CHAPTER })
    }

    @Test fun `an imported title woken by a session pages from its imported position, never for imported history`() {
        val i = manga(9110, 301, 400)
        assertEquals(listOf("start"), steps(StoryPages.triggers(i, 1, 0, logs(from + 1), null, 301.0, from, now, importedAt = t0)))
        // Once the frontier is stored, later crossings count as usual.
        assertEquals(listOf("start", "p80"), steps(StoryPages.triggers(i.copy(chapter = 320), 1, 0, logs(from + 1, from + 2), 301.0, 320.0, from, now, importedAt = t0)))
    }

    @Test fun `a game logged by hours then finished keeps its one session grid`() {
        val g = Item(id = 9111, title = "Synthetic game", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, percent = 100)
        val l = logs(from + 1, from + 2, from + 3, from + 4, from + 5, from + 6) + StoryPages.Log(from + 7, "FINISH")
        // At the finish (100 %) no percentage grid starts: no p-steps (its session pages were earned before and stay).
        assertEquals(listOf("start"), steps(StoryPages.triggers(g, 1, 0, l, null, 100.0, from, now)))
        // While it was logged by hours (no percent): session pages.
        assertEquals(listOf("start", "s03", "s06"), steps(StoryPages.triggers(g.copy(percent = 0), 1, 0, l.dropLast(1), null, null, from, now)))
    }

    @Test fun `a short game by its estimated length earns at most 3 session pages`() {
        val g = Item(id = 9112, title = "Synthetic game", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE,
            length = com.hobbies.tracker.data.LengthEstimate(minutes = 360))
        assertTrue(StoryPages.isShort(g)); assertEquals(4, StoryPages.pageCount(g))
        val l = logs(*LongArray(15) { from + 1 + it })
        assertEquals(listOf("start", "s03", "s06", "s09"), steps(StoryPages.triggers(g, 1, 0, l, null, null, from, now)))
        // An e-book read by timer only (no percent) also pages by sessions.
        val e = Item(id = 9113, title = "Synthetic book", type = MediaType.EBOOK, moment = Moment.KOBO, status = Status.ACTIVE)
        assertTrue(!StoryPages.lengthKnown(e))
        assertEquals(listOf("start", "s03"), steps(StoryPages.triggers(e, 1, 0, logs(from + 1, from + 2, from + 3), null, null, from, now)))
    }

    @Test fun `the page cap follows what was earned, so a replay and a grid change never strand a page`() {
        val arc = StoryRules.titleArc(9114)
        val s0 = StoryRules.ensureArc(StoryEngine.switchOn(StoryState(), from), arc)
        fun ents(vararg ids: String) = s0.copy(ents = ids.map { Entitlement(it, "page", arc, StoryRules.PANELS, from, StoryRules.UNLOCKED) })
        assertEquals(10, StoryPlanner.pageCap(s0, arc, 10))
        val run1 = (listOf("start") + StoryPages.LONG.map { "p$it" }).map { "sent:page:9114:1:$it" }.toTypedArray()
        assertEquals(10, StoryPlanner.pageCap(ents(*run1), arc, 10))
        // Run 2 has started: every run-1 page plus a full run 2.
        assertEquals(20, StoryPlanner.pageCap(ents(*run1, "sent:page:9114:2:start"), arc, 10))
        // Session pages, then percentage pages once the length is known: never fewer nodes than pages earned.
        val mixed = (listOf("start", "s03", "s06", "s09", "s12", "s15", "s18", "s21", "s24", "s27", "p50", "p60")).map { "sent:page:9114:1:$it" }.toTypedArray()
        assertEquals(12, StoryPlanner.pageCap(ents(*mixed), arc, 10))
    }

    @Test fun `a replay's pages are planned, written and unlocked after a full first run`() {
        val item = manga(9115, 40, 100)
        val arc = StoryRules.titleArc(9115)
        var p = StoryEngine.pass(StoryEngine.switchOn(StoryState(), from), StoryDesk.Desk(),
            StoryEngine.Inputs(emptyList(), emptyList(), from, emptyList(), listOf(9115L), "the hero", "the companion", now = now, pages = mapOf(9115L to 10)),
            StoryEngine.MockStoryWriter, ::mint)
        val run1 = StoryPages.triggers(item.copy(chapter = 100), 1, 0, logs(from + 1), 0.0, 100.0, from, now)
        assertEquals(10, run1.size)
        val run2 = StoryPages.triggers(item.copy(chapter = 20), 2, from + 10, logs(from + 1, from + 11), null, 20.0, from, now + 1)
        assertEquals(listOf("start", "p10", "p20"), steps(run2))
        fun inputs(tr: List<Trigger>) = StoryEngine.Inputs(tr, emptyList(), from, listOf(Frontier(9115, 1, 100.0), Frontier(9115, 2, 20.0)), listOf(9115L),
            "the hero", "the companion", now = now + 1, pages = mapOf(9115L to 10))
        repeat(12) { p = StoryEngine.pass(p.state, p.desk, inputs(run1 + run2), StoryEngine.MockStoryWriter, ::mint) }
        val ents = p.state.ents.filter { it.arc == arc && it.trigger == "page" }
        assertEquals(13, ents.size)
        assertTrue(ents.all { it.state == StoryRules.UNLOCKED })
        assertNull(StoryRules.problem(p.state))
    }

    @Test fun `titles with earned but unwritten pages get a planning slot first`() {
        assertEquals(listOf(50L, 7L, 1L), StoryEngine.titlesToPlan(listOf(50L), setOf(1L, 2L, 7L), 3, owed = setOf(7L)))
        assertEquals(listOf(50L, 1L, 2L), StoryEngine.titlesToPlan(listOf(50L), setOf(1L, 2L, 7L), 3))
    }

    @Test fun `on a phone with the synthetic world the mock writer's pages pass the wall and unlock`() {
        // D1054 (emulator run on 42048ed): the plain mock beat said "Synthetic", the synthetic world's locked fact name,
        // so every page past the samples was refused as "locked" and the earned opening page stayed owed.
        val base = StoryRules.activate(StoryState(), t0)
        var s = StoryEngine.switchOn(SyntheticWorld.build(base, t0, listOf(1L, 2L, 3L), mediaPos = 1.0), from)
        val trig = listOf(Trigger(StoryPages.KIND, listOf(1L, 1, "start"), StoryRules.titleArc(1), StoryRules.PANELS, from + 100, true))
        val titles = listOf(1L, 3L, 4L, 5L, 7L, 8L)
        val inp = StoryEngine.Inputs(trig, emptyList(), from, listOf(Frontier(1, 1, 5.0)), titles, "the hero", "the companion",
            now = now, pages = titles.associateWith { 10 })
        repeat(3) { val p = StoryEngine.passStored(s, inp, StoryEngine.MockStoryWriter, StoryEngine.Tries.NONE, ::mint); s = p.state; assertTrue(p.codes.isEmpty()) }
        assertEquals(StoryRules.UNLOCKED, s.ent("sent:page:1:1:start")?.state)
        assertNull(StoryRules.problem(s))
    }

    // ---------------------------------------------------------------- ChatGPT review round (F01-F05, N01)

    @Test fun `F01 three sessions before the engine's first pass still earn every crossed step`() {
        val i = manga(9120, 30, 100)
        assertEquals(listOf("start", "p10", "p20", "p30"), steps(StoryPages.triggers(i, 1, 0, logs(from + 1, from + 2, from + 3), null, 30.0, from, now)))
        // Only a run that already pages by sessions keeps its one grid.
        assertEquals(listOf("start"), steps(StoryPages.triggers(i, 1, 0, logs(from + 1, from + 2, from + 3), null, 30.0, from, now, sessionPaged = true)))
    }

    @Test fun `F01 a replay of an imported title starts its grid fresh`() {
        val i = manga(9121, 20, 100)
        val r2 = StoryPages.triggers(i, 2, from + 10, logs(from + 11), null, 20.0, from, now, importedAt = t0)
        assertEquals(listOf("start", "p10", "p20"), steps(r2))
    }

    @Test fun `F03 a game finished after zero, one, two, three or six hour sessions gets no percentage burst`() {
        val g = Item(id = 9122, title = "Synthetic game", type = MediaType.GAME, moment = Moment.DECK, status = Status.FINISHED, percent = 100)
        for (n in listOf(0, 1, 2, 3, 6)) {
            val l = logs(*LongArray(n) { from + 1 + it }) + StoryPages.Log(from + 50, "FINISH")
            val expect = if (n == 0) emptyList() else listOf("start")
            assertEquals("after $n sessions", expect, steps(StoryPages.triggers(g, 1, 0, l, null, 100.0, from, now)))
        }
    }

    @Test fun `F04 an awake imported title counts only sessions after the import and none from the future`() {
        val i = manga(9123, 10, null)
        val l = logs(from + 1, from + 2, from + 3) + logs(from + 20, from + 21, from + 22) + logs(now + 1, now + 2, now + 3)
        // Imported at from + 10: the three sessions before it and the three future ones don't count.
        assertEquals(listOf("start", "s03"), steps(StoryPages.triggers(i, 1, 0, l, null, 10.0, from, now, importedAt = from + 10)))
        assertEquals(from + 20, StoryPages.triggers(i, 1, 0, l, null, 10.0, from, now, importedAt = from + 10).first().at)
    }

    @Test fun `F02 owed titles are planned even when active titles fill every slot`() {
        val six = listOf(1L, 2L, 3L, 4L, 5L, 6L)
        assertEquals(six + 9L, StoryEngine.titlesToPlan(six, setOf(1L, 9L, 10L), 6, owed = setOf(9L)))
    }

    @Test fun `F02 a title that is gone still gets nodes for the pages it earned`() {
        val arc = StoryRules.titleArc(9124)
        var s = StoryRules.ensureArc(StoryEngine.switchOn(StoryState(), from), arc)
        val earned = (listOf("start") + (10..70 step 10).map { "p$it" }).map { Entitlement("sent:page:9124:1:$it", "page", arc, StoryRules.PANELS, from, StoryRules.OWED) }
        s = s.copy(ents = earned)
        // The item is gone: its pages entry is 0 more per run, so the cap is what it earned (8), never more.
        assertEquals(8, StoryPlanner.pageCap(s, arc, 0))
        val p = StoryPlanner.plan(s, listOf(9124L), ::mint, horizon = 20, pages = mapOf(9124L to 0)).state
        assertEquals(8, p.nodes.count { it.arc == arc && it.cls == StoryRules.PANELS })
    }

    @Test fun `F05 page ids use the shared safe number range`() {
        val s = StoryRules.ensureArc(StoryRules.activate(StoryState(), t0), StoryRules.titleArc(9101))
        fun check(id: String, item: Long) = StoryRules.problem(StoryRules.ensureArc(s, StoryRules.titleArc(item)).copy(
            ents = listOf(Entitlement(id, "page", StoryRules.titleArc(item), StoryRules.PANELS, t0, StoryRules.OWED))))
        val big = com.hobbies.tracker.data.Ids.MAX_SAFE + 1
        assertTrue(check("sent:page:$big:1:p20", big) != null)
        assertTrue(check("sent:page:9101:01:p20", 9101) != null)
        assertNull(check("sent:page:${com.hobbies.tracker.data.Ids.MAX_SAFE}:1:p20", com.hobbies.tracker.data.Ids.MAX_SAFE))
    }

    @Test fun `sessionPaged reads only real session pages of that title and run`() {
        fun e(id: String) = Entitlement(id, "page", StoryRules.titleArc(1), StoryRules.PANELS, t0, StoryRules.UNLOCKED)
        assertTrue(!StoryPages.sessionPaged(listOf(e("sent:page:1:1:start")), 1, 1))
        assertTrue(StoryPages.sessionPaged(listOf(e("sent:page:1:1:start"), e("sent:page:1:1:s03")), 1, 1))
        assertTrue(!StoryPages.sessionPaged(listOf(e("sent:page:1:2:s03")), 1, 1))
        assertTrue(!StoryPages.sessionPaged(listOf(e("sent:page:12:1:s03")), 1, 1))
        assertTrue(!StoryPages.sessionPaged(listOf(e("sent:page:1:1:p20")), 1, 1))
    }

    @Test fun `an e-book timed first, then given a percent, earns every step from 0`() {
        val b = Item(id = 9125, title = "Synthetic book", type = MediaType.EBOOK, moment = Moment.KOBO, status = Status.ACTIVE, percent = 35)
        val ents = listOf(Entitlement("sent:page:9125:1:start", "page", StoryRules.titleArc(9125), StoryRules.PANELS, from + 1, StoryRules.UNLOCKED))
        val ts = StoryPages.triggers(b, 1, 0, listOf(StoryPages.Log(from + 1, "TIMER"), StoryPages.Log(from + 2, "PLUS")), null, 35.0, from, now,
            sessionPaged = StoryPages.sessionPaged(ents, 9125, 1))
        assertEquals(listOf("start", "p10", "p20", "p30"), steps(ts))
    }

    @Test fun `a title that is gone gets 0 more pages per run, not a missing entry`() {
        val m = StoryPages.perTitle(listOf(1L, 2L), mapOf(1L to manga(1, 5, 100)))
        assertEquals(mapOf(1L to 10, 2L to 0), m)
    }

    @Test fun `a page id run part above the int range is refused`() {
        val s = StoryRules.ensureArc(StoryRules.activate(StoryState(), t0), StoryRules.titleArc(9101))
        val bad = s.copy(ents = listOf(Entitlement("sent:page:9101:3000000000:p20", "page", StoryRules.titleArc(9101), StoryRules.PANELS, t0, StoryRules.OWED)))
        assertTrue(StoryRules.problem(bad) != null)
    }
}
