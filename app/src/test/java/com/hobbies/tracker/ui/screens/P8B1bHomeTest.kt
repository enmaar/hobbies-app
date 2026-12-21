package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.BarPrefs
import com.hobbies.tracker.data.BarScreen
import com.hobbies.tracker.data.ContinueBar
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressView
import com.hobbies.tracker.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 8 B1b (owner card 2026-12-21 "Approve B1b look"): the resting dock rule and the one-line focus progress (display only). */
class P8B1bHomeTest {
    private val today = "2026-12-21"
    private fun rest(prefs: BarPrefs = BarPrefs(), screen: BarScreen = BarScreen.HOME, timer: Boolean = false, focus: Boolean = true, keyboard: Boolean = false, cramped: Boolean = false) =
        ContinueBar.restDock(screen, prefs, today, timer, focus, keyboard, cramped)

    @Test fun restingDockOnlyOnHomeWithAFocusTitleAndTheNormalBar() {
        assertTrue(rest())
        assertFalse(rest(screen = BarScreen.HERO))               // Hero keeps its Continue bar
        assertFalse(rest(timer = true))                          // the running dock wins
        assertFalse(rest(focus = false))                         // nothing to bind to: no dock +1 at all
        // Bedtime done tonight: the calm moon bar stays, never a big +1 (review A1).
        assertFalse(ContinueBar.restDock(BarScreen.HOME, BarPrefs(), today, false, true, false, false, bedtimeDone = true))
    }

    @Test fun everyBarSettingStillWinsAndThePanelKeepsItsButtons() {
        assertFalse(rest(prefs = BarPrefs(onHome = false)))      // switched off for Home
        assertFalse(rest(prefs = BarPrefs(hiddenOn = today)))    // Hide for today
        assertTrue(rest(prefs = BarPrefs(hiddenOn = "2026-12-20"))) // yesterday's hide is over
        assertFalse(rest(prefs = BarPrefs(small = true)))        // one line
        assertFalse(rest(cramped = true))                        // big text or landscape
        assertFalse(rest(keyboard = true))                       // keyboard up
        assertTrue(rest(prefs = BarPrefs(onHero = false)))       // Hero's switch is not Home's
    }

    private fun manga(ch: Int, total: Int? = null) =
        ProgressView.of(Item(id = 1, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = ch, totalChapters = total))

    @Test fun focusLineIsOneConciseLineForChapters() {
        assertEquals("Chapter 709 · Next 710", focusLine(manga(709)))
        assertEquals("Chapter 33 of 100 · Next 34", focusLine(manga(33, 100)))
        assertEquals("Not started · Next 1", focusLine(manga(0)))
        assertNull(focusLine(manga(100, 100)))                   // finished: no next step, the main line alone
        // Shows keep their two short lines ("S2 · Episode 3 of 8" + "Next · S2 E4").
        val show = ProgressView.of(Item(id = 2, title = "S", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 2, episode = 3, seasonEpisodes = "8,8"))
        assertNull(focusLine(show))
    }

    @Test fun unknownLengthStaysHonestForTalkBack() {
        // The permanent "Total chapters unknown" line left the panel; the words stay in the bar label TalkBack reads.
        assertEquals("Total chapters unknown", manga(709).barLabel)
        assertEquals(null, homeCaption(manga(33, 100)))
    }

    /** B1b round 2 (F05): a Home row drops only the redundant "· % unknown" when real played time is there. */
    @Test fun homeRowsDropTheRedundantUnknownPercent() {
        val g = Item(id = 1, title = "G", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, hoursPlayed = 13.5)
        val v = ProgressView.of(g)
        assertEquals("13h 30m played", homeShort(v))
        assertTrue(v.short.endsWith("% unknown"))                     // the full words stay for details
        val known = ProgressView.of(g.copy(percent = 40))
        assertEquals(known.short, homeShort(known))                   // a known % is never touched
        val m = ProgressView.of(Item(id = 2, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 4, totalChapters = 30))
        assertEquals(m.short, homeShort(m))
    }
}
