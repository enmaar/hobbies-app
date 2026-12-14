package com.hobbies.tracker.rpg

import com.hobbies.tracker.story.StoryView
import com.hobbies.tracker.story.VisibleChoice
import com.hobbies.tracker.story.VisibleFact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** P5-02c (D181): the local game master proposes words only; the validator is the only way to the screen. */
class GameMasterTest {
    private val day = LocalDate.of(2026, 12, 15)
    private fun q(key: String, done: Boolean = false) = Quest("quest:$day:$key", "Quest $key", "*", if (done) 3.0 else 0.0, 3.0)
    private val quests = listOf(q("manga"), q("listen"), q("hour", done = true))
    private val story = StoryView(
        active = true, nodes = emptyList(),
        facts = listOf(VisibleFact("fact_a", "lore", "The old bridge fell.", 1), VisibleFact("fact_b", "lore", "Mira keeps the lantern.", 2)),
        choices = listOf(VisibleChoice("choice:x", "snd_n1", listOf("North", "South"), null, false), VisibleChoice("choice:y", "snd_n2", listOf("A", "B"), "A", false)),
        owed = 0,
    )
    private fun input(calm: Boolean = false, s: StoryView? = story, qs: List<Quest> = quests, titles: List<String> = listOf("Dungeon Crawler Carl: Book 2")) =
        GameMaster.Input(day, qs, titles, s, calm)

    @Test fun templatesPassTheirOwnValidatorAndAreStableAllDay() {
        val a = GameMaster.shown(input()); val b = GameMaster.shown(input())
        assertNotNull(a); assertEquals(a, b)
        assertTrue(a!!.line.length <= GameMaster.MAX_LINE)
        assertTrue(a.line.contains("Dungeon Crawler Carl") && !a.line.contains("Book 2"))
        assertTrue(a.focusId in quests.filter { !it.done }.map { it.id })
        assertEquals("Mira keeps the lantern.", a.fact) // the visible fact with the highest version
        assertEquals("choice:x", a.choice?.id) // only an open choice
    }

    @Test fun everyDayOfAYearIsCalmAndValid() {
        for (d in 0 until 366) {
            val i = input().copy(day = day.plusDays(d.toLong()))
            val s = GameMaster.shown(i); assertNotNull("day $d", s)
            listOf("!", "almost", "so close", "hurry", "streak").forEach { w -> assertTrue("$d $w", !s!!.line.lowercase().contains(w)) }
        }
        assertNotNull(GameMaster.shown(input(titles = emptyList())))
    }

    @Test fun silentWhenCalmOrNoQuests() {
        assertNull(GameMaster.shown(input(calm = true)))
        assertNull(GameMaster.validate(GameMaster.Proposal("A calm day."), input(calm = true)))
        assertNull(GameMaster.shown(input(qs = emptyList())))
    }

    @Test fun allDoneNamesNoFocus() {
        val s = GameMaster.shown(input(qs = quests.map { it.copy(progress = it.target) }))!!
        assertNull(s.focusId)
    }

    @Test fun storyOffOrInactiveShowsNoStoryEvenIfAsked() {
        val off = input(s = story.copy(active = false))
        val s = GameMaster.shown(off)!!
        assertNull(s.fact); assertNull(s.choice)
        assertNull(GameMaster.validate(GameMaster.Proposal("A calm day.", factRef = "fact_a"), off))
        assertNull(GameMaster.validate(GameMaster.Proposal("A calm day.", choiceRef = "choice:x"), input(s = null)))
    }

    @Test fun validatorRejectsEverythingOutsideTheRails() {
        val ok = GameMaster.Proposal("A calm day.", "manga", "fact_a", "choice:x")
        assertNotNull(GameMaster.validate(ok, input()))
        // Ineligible or finished quest keys.
        assertNull(GameMaster.validate(ok.copy(focus = "deck"), input()))
        assertNull(GameMaster.validate(ok.copy(focus = "hour"), input()))
        // A locked (not visible) fact or choice, or a choice already picked.
        assertNull(GameMaster.validate(ok.copy(factRef = "fact_locked"), input()))
        assertNull(GameMaster.validate(ok.copy(choiceRef = "choice:locked"), input()))
        assertNull(GameMaster.validate(ok.copy(choiceRef = "choice:y"), input()))
        // Words about rewards, empty, multi-line or too long.
        for (bad in listOf("Earn 50 gold today", "Big XP waiting", "A sticker for you", "Level up now", "Claim your loot", "Rewards ahead", "", "a\nb", "x".repeat(GameMaster.MAX_LINE + 1)))
            assertNull(bad, GameMaster.validate(ok.copy(line = bad), input()))
    }

    @Test fun aTitleWithARewardWordIsLeftOutNotTheWholeLine() {
        val s = GameMaster.shown(input(titles = listOf("Gold Rush")))
        assertNotNull(s); assertTrue(!s!!.line.contains("Gold"))
        val mixed = (0 until 30).mapNotNull { GameMaster.shown(input(titles = listOf("Gold Rush", "Frieren")).copy(day = day.plusDays(it.toLong()))) }
        assertEquals(30, mixed.size); assertTrue(mixed.none { it.line.contains("Gold") })
    }

    @Test fun lockedStoryThroughTheRealWallIsRejected() {
        val st = com.hobbies.tracker.story.StoryState(
            storyFrom = 1L,
            arcs = listOf(com.hobbies.tracker.story.Arc("arc:main")),
            nodes = listOf(com.hobbies.tracker.story.Node("snd_lock", "arc:main", 1, "CHAPTER", "chapter", "PREPARED", 1)),
            facts = listOf(com.hobbies.tracker.story.Fact("fact_secret", "lore", listOf(com.hobbies.tracker.story.FactVersion(1, "secret", "snd_lock", "canon")))),
            choices = listOf(com.hobbies.tracker.story.Choice("choice:z", "snd_lock", listOf("a", "b"))),
        )
        val v = com.hobbies.tracker.story.StoryRules.view(st)
        assertTrue(v.active && v.facts.isEmpty() && v.choices.isEmpty())
        val i = input(s = v)
        assertNull(GameMaster.validate(GameMaster.Proposal("A calm day.", factRef = "fact_secret"), i))
        assertNull(GameMaster.validate(GameMaster.Proposal("A calm day.", choiceRef = "choice:z"), i))
        val s = GameMaster.shown(i)!!; assertNull(s.fact); assertNull(s.choice)
        // A visible but locked choice is never offered.
        val lockedChoice = input(s = story.copy(choices = listOf(VisibleChoice("choice:x", "snd_n1", listOf("N", "S"), null, true))))
        assertNull(GameMaster.validate(GameMaster.Proposal("A calm day.", choiceRef = "choice:x"), lockedChoice))
        assertNull(GameMaster.shown(lockedChoice)!!.choice)
    }

    @Test fun proposalHasNoRewardOrSaveFields() {
        val names = GameMaster.Proposal::class.java.declaredFields.map { it.name.lowercase() }
        for (bad in listOf("xp", "gold", "item", "target", "tier", "claim", "unlock", "reward", "save", "loot", "sticker", "state"))
            assertTrue(bad, names.none { it.contains(bad) })
    }

    @Test fun questKeyWorksForEveryIdShape() {
        assertEquals("manga", GameMaster.key("quest:2026-12-15:manga"))
        assertEquals("easy_quick", GameMaster.key("quest:2026-12-15:easy_quick"))
    }
}
