package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** B13: Home order (Smart / your order), reorder, hide and show. Display only: titles and queues are never touched. */
/** B13 rules with all six moments switched on (P4-03: Kobo is off by default; the Kobo-off cases are in MomentSwitchTest). */
class HomeOrderTest {
    private val all = Moment.entries.toList()

    @Test fun theDefaultIsTheClassicOrderWithTheRightMomentFirst() {
        val ui = UiPrefs(kobo = true)
        assertEquals(all, HomeOrder.visible(ui, null))
        // Before B13 Home put the moment that fits now first and kept the rest in order: Smart does exactly that.
        assertEquals(listOf(Moment.BEDTIME) + (all - Moment.BEDTIME), HomeOrder.visible(ui, Moment.BEDTIME))
        // P4-03: the only non-default choice here is the Kobo switch (on); the classic look itself is still written as nothing.
        assertEquals("""{"kobo":true}""", UiPrefs.encode(ui))
        assertEquals("{}", UiPrefs.encode(UiPrefs()))
    }

    @Test fun yourOrderIgnoresTheTimeOfDay() {
        val ui = HomeOrder.reorder(UiPrefs(kobo = true, homeOrder = "PINNED"), listOf(Moment.DECK, Moment.QUICK))
        val expected = listOf(Moment.DECK, Moment.QUICK, Moment.CAR, Moment.KOBO, Moment.BIG_SCREEN, Moment.BEDTIME)
        assertEquals(expected, HomeOrder.visible(ui, Moment.BEDTIME))
        assertEquals(expected, HomeOrder.visible(ui.copy(homeOrder = "SMART"), null))
        assertEquals(listOf(Moment.BEDTIME, Moment.DECK, Moment.QUICK, Moment.CAR, Moment.KOBO, Moment.BIG_SCREEN), HomeOrder.visible(ui.copy(homeOrder = "SMART"), Moment.BEDTIME))
    }

    @Test fun movingStaysInsideTheListAndKeepsEveryMomentOnce() {
        var ui = UiPrefs(kobo = true)
        ui = HomeOrder.move(ui, Moment.BEDTIME, -1)
        assertEquals(listOf(Moment.CAR, Moment.QUICK, Moment.KOBO, Moment.DECK, Moment.BEDTIME, Moment.BIG_SCREEN), ui.moments)
        ui = HomeOrder.move(ui, Moment.BEDTIME, -6)
        assertEquals(Moment.BEDTIME, ui.moments.first())
        assertEquals(ui, HomeOrder.move(ui, Moment.BEDTIME, -1))
        ui = HomeOrder.move(ui, Moment.CAR, 6)
        assertEquals(Moment.CAR, ui.moments.last())
        assertEquals(6, ui.moments.toSet().size)
    }

    @Test fun brokenStoredOrdersAreRepaired() {
        val ui = UiPrefs.decode("""{"momentOrder":["DECK","DECK","PHONE","CAR"],"hidden":["NOPE","CAR","CAR"],"homeOrder":"WEIRD"}""")
        assertEquals(listOf(Moment.DECK, Moment.CAR, Moment.QUICK, Moment.KOBO, Moment.BIG_SCREEN, Moment.BEDTIME), ui.moments)
        assertEquals(setOf(Moment.CAR), ui.hiddenMoments)
        assertEquals(HomeOrderMode.SMART, ui.order)
        assertEquals(ui, UiPrefs.decode(UiPrefs.encode(ui)))
    }

    @Test fun hiddenMomentsLeaveHomeButNotTheirTitles() {
        var ui = HomeOrder.setHidden(UiPrefs(kobo = true), Moment.KOBO, hide = true)
        ui = HomeOrder.setHidden(ui, Moment.BIG_SCREEN, hide = true)
        assertEquals(listOf(Moment.CAR, Moment.QUICK, Moment.DECK, Moment.BEDTIME), HomeOrder.visible(ui, null))
        // A hidden moment that fits now is not pulled to the top either.
        assertEquals(listOf(Moment.CAR, Moment.QUICK, Moment.DECK, Moment.BEDTIME), HomeOrder.visible(ui, Moment.KOBO))
        // The Continue bar leaves it out too.
        assertEquals(setOf(Moment.QUICK, Moment.BEDTIME), HomeOrder.continueCandidates(ui, setOf(Moment.QUICK, Moment.KOBO, Moment.BEDTIME)))
        // Shown again: back in its place.
        ui = HomeOrder.setHidden(ui, Moment.KOBO, hide = false)
        assertEquals(listOf(Moment.CAR, Moment.QUICK, Moment.KOBO, Moment.DECK, Moment.BEDTIME), HomeOrder.visible(ui, null))
    }

    @Test fun theLastVisibleMomentCanNotBeHidden() {
        var ui = UiPrefs(kobo = true)
        for (m in all.dropLast(1)) ui = HomeOrder.setHidden(ui, m, hide = true)
        assertEquals(listOf(Moment.BEDTIME), HomeOrder.visible(ui, null))
        assertFalse(HomeOrder.canHide(ui, Moment.BEDTIME))
        assertEquals(ui, HomeOrder.setHidden(ui, Moment.BEDTIME, hide = true))
        assertTrue(HomeOrder.canHide(ui, Moment.CAR))
        // Even a stored list with all six hidden shows everything.
        assertEquals(all, HomeOrder.visible(UiPrefs(kobo = true, hidden = all.map { it.name }), null))
    }

    @Test fun everyOrderShowsEachVisibleMomentExactlyOnce() {
        val perms = listOf(all, all.reversed(), listOf(Moment.BEDTIME, Moment.CAR) + (all - Moment.BEDTIME - Moment.CAR))
        for (p in perms) for (mode in HomeOrderMode.entries) for (rec in all + listOf<Moment?>(null)) for (h in all) {
            val ui = HomeOrder.setHidden(HomeOrder.reorder(UiPrefs(kobo = true, homeOrder = mode.name), p), h, true)
            val v = HomeOrder.visible(ui, rec)
            assertEquals(5, v.size)
            assertEquals(v.toSet().size, v.size)
            assertFalse(h in v)
        }
    }

    @Test fun resetGivesTheClassicHome() {
        val ui = HomeOrder.reset(UiPrefs(kobo = true, homeOrder = "PINNED", momentOrder = all.reversed().map { it.name }, hidden = listOf("CAR"), density = "LARGE"))
        // P4-03: "Reset Home" never flips the Kobo switch (that one archives or brings back books; D101).
        assertEquals("""{"density":"LARGE","kobo":true}""", UiPrefs.encode(ui))
    }
}
