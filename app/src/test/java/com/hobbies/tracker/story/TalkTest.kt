package com.hobbies.tracker.story

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** P6-04p (design `reports/P6-01_P6-04_design.md` §3.2, AC7–AC9): shared characters, local talk, memories, growth. */
class TalkTest {
    private val t0 = 1_800_000_000_000L
    private val titles = listOf(9001L, 9002L, 9003L)
    private val day = LocalDate.of(2026, 12, 16)
    private val words = Regex("\\b(xp|gold|loot|stickers?|shards?|levels?|rewards?|claims?|bonus|unlock(s|ed)?|pay(s|out)?|coins?|lonely|miss(ed)? you|abandon(ed)?|disappointed|you forgot|where were you)\\b", RegexOption.IGNORE_CASE)

    /** The synthetic world with M1 (the Lantern Road) and T1 (the hermit) read; the bridge branch stays locked. */
    private fun world(): StoryState {
        var s = SyntheticWorld.build(StoryState(), t0, titles)
        val tr = listOf(Trigger("stage", listOf(1), StoryRules.MAIN, StoryRules.PANELS, t0 + 1, true), Trigger("finish", listOf(9001L, 1), StoryRules.titleArc(9001), StoryRules.CHAPTER, t0 + 2, true))
        s = StoryRules.reconcile(s, tr, titles.map { Frontier(it, 1, 1000.0) }, t0 + 3).first
        return s
    }
    private fun ctx(s: StoryState = world(), temperament: String = "curious", form: Int = 2, growth: Growth.Traits = Growth.Traits()) =
        Talk.Context(StoryRules.view(s), "Ilse", temperament, "companion", "Cinder", form, boss = "the Lantern Warden", title = "Nine Bells",
            legends = listOf("It is told that Ilse once walked through the tale of Nine Bells and came out the other side changed."), growth = growth)
    private fun locked(s: StoryState) = DraftCheck.lockedPhrases(s, listOf(SyntheticWorld.LOCKED_MARK))

    @Test fun `every bank line is short, single-line and free of reward and guilt words`() {
        for ((k, v) in TalkBank.LINES) {
            assertFalse(k, words.containsMatchIn(v))
            for (part in v.split(" || ")) assertTrue(k, part.length <= Talk.MAX_LINE && '\n' !in part)
        }
        // Keys are unique and stable-looking.
        assertTrue(TalkBank.LINES.keys.all { Regex("[a-z0-9]+(\\.[a-z0-9]+)+").matches(it) })
    }

    @Test fun `reactions follow temperament, form and moment, and are stable per day`() {
        val c = ctx()
        val a = Talk.react(c, Talk.Speaker.HERO, "open.day", Talk.Moment.NORMAL, day)!!
        assertEquals(a, Talk.react(c, Talk.Speaker.HERO, "open.day", Talk.Moment.NORMAL, day))
        assertTrue(a.key.startsWith("hero.curious.open.day.") || a.key.startsWith("hero.role."))
        assertTrue(Talk.react(c, Talk.Speaker.COMPANION, "open.day", Talk.Moment.NORMAL, day)!!.key.startsWith("cmp.f2.open."))
        assertTrue(Talk.react(ctx(form = 4), Talk.Speaker.COMPANION, "boss", Talk.Moment.NORMAL, day)!!.key.startsWith("cmp.final.boss."))
        // Car or bedtime event shown later: quiet lines only; driving/bedtime/quiet hours now: nothing at all.
        for (sp in listOf(Talk.Speaker.HERO, Talk.Speaker.COMPANION)) {
            assertTrue(Talk.react(c, sp, "finish", Talk.Moment.CALM, day)!!.key.contains(".quiet."))
            assertNull(Talk.react(c, sp, "finish", Talk.Moment.SILENT, day))
        }
        // Placeholders always filled.
        for (ctxName in listOf("open.day", "open.night", "progress", "finish", "boss", "back"))
            Talk.react(c, Talk.Speaker.HERO, ctxName, Talk.Moment.NORMAL, day)?.let { assertFalse(it.text, it.text.contains('{')) }
    }

    @Test fun `characters only know what the wall shows - future questions and locked names deflect (AC7)`() {
        val s = world(); val c = ctx(s); val lock = locked(s)
        // The bridge branch's sealed gate is locked: neither the question nor any answer may carry it.
        for (q in listOf("What happens next?", "Tell me about the sealed gate", "what is at the end of the road", "${SyntheticWorld.LOCKED_MARK}?")) {
            val a = Talk.show(c, Talk.ask(c, Talk.Speaker.HERO, q, lock), lock)!!
            assertEquals(q, "talk.future", a.key)
            assertFalse(a.text.contains("gate", ignoreCase = true) || a.text.contains(SyntheticWorld.LOCKED_MARK))
        }
        // A visible fact can be asked about, and the answer cites it.
        val known = Talk.show(c, Talk.ask(c, Talk.Speaker.HERO, "who is the hermit?", lock), lock)!!
        assertTrue(known.cites.isNotEmpty() && known.cites.all { id -> c.view.facts.any { it.id == id } })
        // Bubbles are answered locally, each from visible data, and pass the check.
        for (b in Talk.bubbles(c)) {
            val a = Talk.check(Talk.answer(c, Talk.Speaker.HERO, b), c.view, lock)
            assertNotNull(b, a); assertFalse(b, a!!.text.contains('{'))
        }
        assertTrue("ask.next" in Talk.bubbles(c))
        // Before anything is read there is nothing to recap: "talk.empty", never a locked fact.
        val empty = ctx(SyntheticWorld.build(StoryState(), t0, titles))
        assertEquals("talk.empty", Talk.answer(empty, Talk.Speaker.HERO, "ask.recap").key)
    }

    @Test fun `a story character speaks from its own boundary`() {
        val s = world(); val c = ctx(s)
        val hermit = c.view.facts.first { it.kind == "character" }.id
        val said = Talk.check(Talk.character(c, hermit), c.view, locked(s))!!
        assertTrue(said.cites.all { id -> c.view.facts.any { it.id == id } })
        // A locked character can't be made to speak.
        assertNull(Talk.character(c, "fact_" + "0".repeat(32)))
    }

    @Test fun `malformed, oversized, locked and guilt or reward lines become the cached line`() {
        val s = world(); val c = ctx(s); val lock = locked(s)
        val bad = listOf(
            Talk.Said(Talk.Speaker.HERO, "x", ""), Talk.Said(Talk.Speaker.HERO, "x", "a".repeat(141)),
            Talk.Said(Talk.Speaker.HERO, "x", "two\nlines"), Talk.Said(Talk.Speaker.HERO, "x", "I missed you, where were you?"),
            Talk.Said(Talk.Speaker.HERO, "x", "Do this and you'll get bonus gold."), Talk.Said(Talk.Speaker.HERO, "x", "Past the ${SyntheticWorld.LOCKED_MARK} there is more."),
            Talk.Said(Talk.Speaker.HERO, "x", "As you know.", cites = listOf("fact_" + "f".repeat(32))),
        )
        for (b in bad) {
            assertNull(b.text, Talk.check(b, c.view, lock))
            assertEquals("talk.rejected", Talk.show(c, b, lock)!!.key)
        }
    }

    @Test fun `nothing a character says can write anything (field names)`() {
        fun names(c: Class<*>) = c.declaredFields.map { it.name }.filter { !it.startsWith("$") && it != "Companion" }.toSet()
        // A said line is text plus the fact ids it used: no field for rewards, the save, choices or unlocks.
        assertEquals(setOf("speaker", "key", "text", "cites"), names(Talk.Said::class.java))
        // The context holds the visible story and identity words only: no prayer, fitness, place, log, time, note or rating.
        assertEquals(setOf("view", "hero", "temperament", "role", "companion", "companionForm", "boss", "title", "legends", "growth"), names(Talk.Context::class.java))
    }

    @Test fun `memories - events once, bookmarks only, delete stays deleted after restoring an older copy (AC8)`() {
        var b = MemoriesProof.Book()
        b = MemoriesProof.remember(b, "m1", "hero", "finish", "unlock:finish:9001:1", t0, mapOf("title" to "Nine Bells"))
        b = MemoriesProof.remember(b, "m1b", "hero", "finish", "unlock:finish:9001:1", t0 + 1, mapOf("title" to "Nine Bells"))  // same event
        b = MemoriesProof.remember(b, "m2", "companion", "evolve", "evolve:c1:2", t0 + 2, mapOf("companion" to "Cinder"))
        assertEquals(2, b.active.size)
        assertEquals("The day the tale of Nine Bells closed behind us.", b.active.first().summary)
        // A private habit is no source at all.
        assertEquals(b, MemoriesProof.remember(b, "m3", "hero", "prayer", "x", t0, emptyMap()))
        // Conversations: only bookmarked lines, never a transcript.
        val said = Talk.Said(Talk.Speaker.HERO, "hero.curious.finish.1", "So that is how Nine Bells ends.")
        b = MemoriesProof.bookmark(b, "m4", "hero", "Ilse", said, t0 + 3)
        assertEquals(3, b.active.size); assertEquals("personal", b.active.last().scope)
        b = MemoriesProof.edit(b, "m4", "Ilse said something about Nine Bells.")
        val backup = b.list  // a backup made now
        b = MemoriesProof.delete(b, "m4")
        assertTrue(b.list.first { it.id == "m4" }.let { it.deleted && it.summary.isEmpty() })
        // Restoring the older backup on the same phone: deleted again. On a new phone (no tombstones): it comes back.
        assertTrue(MemoriesProof.restore(backup, b.tombstones).active.none { it.id == "m4" })
        assertTrue(MemoriesProof.restore(backup, emptySet()).active.any { it.id == "m4" })
        // At most five relevant memories, newest first, same character.
        repeat(8) { i -> b = MemoriesProof.remember(b, "r$i", "hero", "boss", "kill:$i", t0 + 10 + i, mapOf("boss" to "Warden $i")) }
        val rel = MemoriesProof.relevant(b, "hero")
        assertEquals(5, rel.size); assertEquals("r7", rel.first().id); assertTrue(rel.all { it.character == "hero" })
        // Recall line: one remembered moment, filled, no reward or guilt words.
        val line = MemoriesProof.recall(b, "hero", "seed")!!
        assertFalse(line.contains('{')); assertFalse(words.containsMatchIn(line))
    }

    @Test fun `a request would carry only D246 option A fields - no private data can be planted (AC9)`() {
        val s = world(); val c = ctx(s)
        var b = MemoriesProof.Book()
        b = MemoriesProof.remember(b, "m1", "hero", "finish", "u1", t0, mapOf("title" to "Nine Bells"))
        val r = MemoriesProof.request(c, b, "hero", "Tell me about the ford", 0.42)
        val names = MemoriesProof.Request::class.java.declaredFields.map { it.name }.filter { !it.startsWith("$") }.toSet()
        assertEquals(setOf("titleName", "progress", "canon", "message", "memories"), names)
        assertEquals(c.view.facts.map { it.text }, r.canon)
        // Temperament and role choose local lines only: never in a request (D194).
        assertFalse(r.toString().contains("curious") || r.toString().contains("companion,"))
    }

    @Test fun `growth is derived from history and replays the same`() {
        val a = Growth.traits("calm", victories = 9, evolutions = 1, losses = 1)
        assertEquals(a, Growth.traits("calm", 9, 1, 1))
        assertEquals(Growth.Traits(), Growth.traits("calm", 0, 0, 0).copy(roleWeight = 1))
        assertTrue(Growth.traits("calm", 50, 9, 9).let { it.steadiness <= 5 && it.warmth <= 5 && it.roleWeight <= 3 })
        // More history = the role line shows more often (still a local line, still checked).
        val more = ctx(growth = Growth.traits("curious", 20, 3, 0))
        assertTrue((0 until 60).count { Talk.react(more, Talk.Speaker.HERO, "progress", Talk.Moment.NORMAL, day.plusDays(it.toLong()))!!.key.startsWith("hero.role.") } > 0)
    }

    @Test fun `the proof page exists only in Hobbies Test`() {
        assertEquals("characters", com.hobbies.tracker.ui.screens.SettingsRoutes.pageKey("characters", isTest = true, workshopOn = false))
        assertNull(com.hobbies.tracker.ui.screens.SettingsRoutes.pageKey("characters", isTest = false, workshopOn = true))
    }

    @Test fun `review - a deleted event memory stays deleted when its event replays, recall lines pass the check`() {
        var b = MemoriesProof.remember(MemoriesProof.Book(), "m1", "hero", "finish", "unlock:finish:1:1", t0, mapOf("title" to "Nine Bells"))
        val old = b.list
        b = MemoriesProof.delete(b, "m1")
        b = MemoriesProof.restore(old, b.tombstones)
        b = MemoriesProof.remember(b, "m2", "hero", "finish", "unlock:finish:1:1", t0 + 5, mapOf("title" to "Nine Bells"))
        assertTrue(b.active.isEmpty())
        // A double tap bookmarks once; a bookmark is not recalled as a phrase.
        val said = Talk.Said(Talk.Speaker.HERO, "hero.curious.finish.1", "So that is how Nine Bells ends.")
        b = MemoriesProof.bookmark(b, "m3", "hero", "Ilse", said, t0 + 6)
        b = MemoriesProof.bookmark(b, "m4", "hero", "Ilse", said, t0 + 7)
        assertEquals(1, b.active.size)
        assertNull(MemoriesProof.recall(b, "hero", "x"))
        b = MemoriesProof.remember(b, "m5", "hero", "boss", "kill:1", t0 + 8, mapOf("boss" to "W".repeat(130)))
        assertNull(MemoriesProof.recall(b, "hero", "x"))  // over 140 characters: not shown
    }
}
