package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B14: when and how the Continue bar shows. */
class ContinueBarRulesTest {
    private val today = "2026-12-02"

    private fun mode(
        screen: BarScreen = BarScreen.HOME, prefs: BarPrefs = BarPrefs(), timer: Boolean = false, pick: Boolean = true,
        redundant: Boolean = false, keyboard: Boolean = false, cramped: Boolean = false,
    ) = ContinueBar.mode(screen, prefs, today, timer, pick, redundant, keyboard, cramped)

    @Test fun normalBarByDefaultOnHomeAndHero() {
        assertEquals(BarMode.FULL, mode())
        assertEquals(BarMode.FULL, mode(screen = BarScreen.HERO))
    }

    @Test fun nothingToContinueMeansNoBar() = assertEquals(BarMode.HIDDEN, mode(pick = false))

    @Test fun stepsAsideWhenTheTopHomeCardIsTheSameMoment() {
        assertEquals(BarMode.HIDDEN, mode(redundant = true))
        // Hero has no moment cards: never redundant there.
        assertEquals(BarMode.FULL, mode(screen = BarScreen.HERO, redundant = true))
    }

    @Test fun perScreenSwitches() {
        val homeOff = BarPrefs(onHome = false)
        assertEquals(BarMode.HIDDEN, mode(prefs = homeOff))
        assertEquals(BarMode.FULL, mode(screen = BarScreen.HERO, prefs = homeOff))
        val heroOff = BarPrefs(onHero = false)
        assertEquals(BarMode.FULL, mode(prefs = heroOff))
        assertEquals(BarMode.HIDDEN, mode(screen = BarScreen.HERO, prefs = heroOff))
    }

    @Test fun hiddenForTodayComesBackTomorrow() {
        val p = BarPrefs(hiddenOn = today)
        assertEquals(BarMode.HIDDEN, mode(prefs = p))
        assertEquals(BarMode.HIDDEN, mode(screen = BarScreen.HERO, prefs = p))
        assertEquals(BarMode.FULL, mode(prefs = BarPrefs(hiddenOn = "2026-12-01")))
    }

    @Test fun aRunningTimerAlwaysShows() {
        assertEquals(BarMode.FULL, mode(timer = true, redundant = true))
        assertEquals(BarMode.FULL, mode(timer = true, prefs = BarPrefs(onHome = false, onHero = false, hiddenOn = today)))
        assertEquals(BarMode.FULL, mode(timer = true, pick = false))
        assertEquals(BarMode.SMALL, mode(timer = true, prefs = BarPrefs(small = true)))
    }

    @Test fun keyboardWins() {
        assertEquals(BarMode.HIDDEN, mode(keyboard = true))
        assertEquals(BarMode.HIDDEN, mode(keyboard = true, timer = true))
    }

    @Test fun oneLineByChoiceOrWhenCramped() {
        assertEquals(BarMode.SMALL, mode(prefs = BarPrefs(small = true)))
        assertEquals(BarMode.SMALL, mode(cramped = true))
        assertTrue(ContinueBar.cramped(1.3f, landscape = false))
        assertTrue(ContinueBar.cramped(1.0f, landscape = true))
        assertFalse(ContinueBar.cramped(1.15f, landscape = false))
    }

    @Test fun topCardMustBeMostlyOnScreen() {
        // Viewport 0..2000. A card 0..400 is the top card.
        assertEquals(Moment.QUICK, ContinueBar.topCard(listOf(Triple(Moment.QUICK, 300, 400), Triple(Moment.CAR, 720, 400)), 0, 2000))
        // Scrolled so only 100 of 400 px show: not "the card you see".
        assertNull(ContinueBar.topCard(listOf(Triple(Moment.QUICK, -300, 400), Triple(Moment.CAR, 120, 400)), 0, 2000))
        // Exactly half counts.
        assertEquals(Moment.QUICK, ContinueBar.topCard(listOf(Triple(Moment.QUICK, -200, 400)), 0, 2000))
        assertNull(ContinueBar.topCard(emptyList(), 0, 2000))
    }

    @Test fun prefsAreTolerantAndDefaultsWriteNothing() {
        assertEquals("{}", BarPrefs.encode(BarPrefs()))
        assertEquals(BarPrefs(), BarPrefs.decode(null))
        assertEquals(BarPrefs(), BarPrefs.decode("not json"))
        val p = BarPrefs(onHome = false, small = true, hiddenOn = today)
        assertEquals(p, BarPrefs.decode(BarPrefs.encode(p)))
        assertEquals(BarPrefs(onHero = false), BarPrefs.decode("""{"onHero":false,"fromANewerApp":1}"""))
    }

    @Test fun barChoicesAreNotPartOfTheSave() {
        // The look (B12) and Home order (B13) are synced in prefs field "ui"; the bar's choices are not.
        val text = UiPrefs.encode(UiPrefs())
        assertFalse(text.contains("onHome") || text.contains("small") || text.contains("hiddenOn"))
    }

    @Test fun settingsSummary() {
        assertEquals("Home and Hero", ContinueBar.summary(BarPrefs(), today))
        assertEquals("Hero only · one line", ContinueBar.summary(BarPrefs(onHome = false, small = true), today))
        assertEquals("Off (a running timer still shows) · hidden for today", ContinueBar.summary(BarPrefs(onHome = false, onHero = false, hiddenOn = today), today))
    }
}
