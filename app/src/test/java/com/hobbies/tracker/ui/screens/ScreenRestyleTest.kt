package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.ui.components.FoldRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Restyle of the remaining old screens (D905-D911): the pure rules behind the new looks. */
class ScreenRestyleTest {
    // D905: Add a title.
    @Test fun eachKindGoesToItsOwnMoment() {
        val none = emptySet<Moment>()
        assertEquals(Moment.BEDTIME to MediaType.ANIME, MythicAddRules.pick(MediaType.ANIME, Moment.CAR, none))
        assertEquals(Moment.BEDTIME to MediaType.SERIES, MythicAddRules.pick(MediaType.SERIES, Moment.CAR, none))
        assertEquals(Moment.QUICK to MediaType.MANGA, MythicAddRules.pick(MediaType.MANGA, Moment.CAR, none))
        assertEquals(Moment.CAR to MediaType.AUDIOBOOK, MythicAddRules.pick(MediaType.AUDIOBOOK, Moment.QUICK, none))
        assertEquals(Moment.DECK to MediaType.GAME, MythicAddRules.pick(MediaType.GAME, Moment.QUICK, none))
    }

    @Test fun theMomentYouCameFromWinsWhenTheKindFits() {
        val none = emptySet<Moment>()
        assertEquals(Moment.KOBO to MediaType.EBOOK, MythicAddRules.pick(MediaType.AUDIOBOOK, Moment.KOBO, none))
        assertEquals(Moment.BIG_SCREEN to MediaType.GAME, MythicAddRules.pick(MediaType.GAME, Moment.BIG_SCREEN, none))
        // A kind that doesn't fit the moment you came from still goes to its own moment.
        assertEquals(Moment.BEDTIME to MediaType.ANIME, MythicAddRules.pick(MediaType.ANIME, Moment.BIG_SCREEN, none))
    }

    @Test fun switchedOffMomentsAreNeverPicked() {
        val koboOff = setOf(Moment.KOBO)
        assertEquals(listOf(Moment.CAR to MediaType.AUDIOBOOK), MythicAddRules.choices(MediaType.EBOOK, koboOff))
        assertEquals(Moment.CAR to MediaType.AUDIOBOOK, MythicAddRules.pick(MediaType.AUDIOBOOK, Moment.KOBO, koboOff))
        // Every moment of a kind off: the first stays (it then waits on Someday, P4-03), and the line says so.
        val bedOff = setOf(Moment.BEDTIME)
        assertEquals(Moment.BEDTIME to MediaType.ANIME, MythicAddRules.pick(MediaType.ANIME, Moment.CAR, bedOff))
        assertTrue(MythicAddRules.goesTo(Moment.BEDTIME, bedOff).startsWith("Waits on Someday"))
        assertEquals("Goes to Bedtime", MythicAddRules.goesTo(Moment.BEDTIME, emptySet()))
    }

    @Test fun searchesRunTheComingMomentsKindFirstAndOncePerSource() {
        val s = MythicAddRules.searches(null, Moment.QUICK)
        assertEquals(MediaType.MANGA, s.first())
        assertEquals(MythicAddRules.SEARCHES.toSet(), s.toSet())
        assertEquals(s.size, s.distinct().size)
        assertEquals(listOf(MediaType.GAME), MythicAddRules.searches(MediaType.GAME, Moment.QUICK))
    }

    @Test fun mergeTakesTheBestOfEachKindInTurn() {
        assertEquals(listOf("a1", "b1", "a2", "b2", "a3"), MythicAddRules.merge(listOf(listOf("a1", "a2", "a3"), listOf("b1", "b2"))))
        assertEquals(3, MythicAddRules.merge(listOf(List(10) { "x$it" }), max = 3).size)
        assertTrue(MythicAddRules.merge(listOf(emptyList<String>(), emptyList())).isEmpty())
    }

    // D906: the finish screen.
    @Test fun everyRewardLineBecomesATileAndNothingIsLeftOut() {
        val lines = listOf("+800 gold", "+8 gear pieces", "Rare sticker: Carbuncle", "Level 5! +1 skill point", "Something new")
        val t = MythicFinishRules.tiles(lines)
        assertEquals(lines.size, t.size)
        assertEquals(MythicFinishRules.Tile("+800", "gold", "🪙"), t[0])
        assertEquals("+8", t[1].value); assertEquals("gear", t[1].label)
        assertEquals("Carbuncle", t[2].value); assertEquals("rare sticker", t[2].label)
        assertEquals("Level 5", t[3].value); assertEquals("+1 skill point", t[3].label)
        assertEquals("Something new", t[4].value)
        assertTrue(MythicFinishRules.tiles(listOf("", " ")).isEmpty())
    }

    @Test fun finishNextLineOffersTheSameChoicesAsTheCurrentLook() {
        val cur = Item(id = 1, title = "Next Pick", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE)
        val q = cur.copy(id = 2, title = "Queued", status = Status.UP_NEXT)
        assertEquals(RecapAction.CHOOSE, MythicFinishRules.next(Moment.QUICK, cur, null).action)
        assertEquals(RecapAction.NONE, MythicFinishRules.next(Moment.BEDTIME, cur, null).action)
        assertEquals(RecapAction.START, MythicFinishRules.next(Moment.QUICK, null, q).action)
        assertEquals(RecapAction.CHOOSE, MythicFinishRules.next(Moment.BEDTIME, null, q, phonePromotes = true).action)
        assertEquals(RecapAction.START, MythicFinishRules.next(Moment.BEDTIME, null, q, phonePromotes = false).action)
        assertEquals(RecapAction.ADD, MythicFinishRules.next(Moment.QUICK, null, null).action)
        assertEquals("BOSS DEFEATED", MythicFinishRules.eyebrow(false))
        assertEquals("FINISHED AGAIN", MythicFinishRules.eyebrow(true))
    }

    // D907: long help texts fold in a new skin.
    @Test fun onlyLongHelpTextFolds() {
        assertFalse(FoldRules.long("Hobbies opens these for you."))
        assertTrue(FoldRules.long("x".repeat(111)))
        assertTrue(FoldRules.long("1. one\n2. two\n3. three"))
    }

    // D908: one Recap page.
    @Test fun recapSwitchKeepsTheThreeRoutes() {
        assertEquals(listOf("week", "recap", "year"), (0..2).map(RecapTabs::route))
        assertEquals("week", RecapTabs.route(9))
        assertEquals(3, RecapTabs.LABELS.size)
    }

    @Test fun addBannerSaysWhatWasSaved() {
        // Review: an empty moment makes the title its pick; a switched-off moment puts it on Someday.
        assertEquals("Added as your Bedtime pick", MythicAddRules.addedLine(Moment.BEDTIME, Status.ACTIVE, false))
        assertEquals("Added to Bedtime, up next", MythicAddRules.addedLine(Moment.BEDTIME, Status.UP_NEXT, false))
        assertEquals("Added, waiting on Someday", MythicAddRules.addedLine(Moment.KOBO, Status.ON_HOLD, true))
    }

    @Test fun addRecentIsNewestFirstAndShort() {
        val items = (1..6).map { Item(id = it.toLong(), title = "T$it", type = MediaType.MANGA, moment = Moment.QUICK, addedAt = it * 1000L) }
        assertEquals(listOf(6L, 5L, 4L, 3L), MythicAddRules.recent(items.shuffled()).map { it.id })
        assertTrue(MythicAddRules.recent(emptyList()).isEmpty())
    }
}
