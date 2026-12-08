package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * P4-03 closeout F04: the one eligibility rule on the real entry paths, with fixed inputs.
 * - [Suggest.pickOrNull] always returns one of the moments it was given (never the car), for every subset, hour and habit.
 * - [WhatNow.quickPick] (Continue bar, What now with Smart on/off, Now widget, Quick Settings tile, scroll catcher by day)
 *   never returns a hidden, switched-off or car moment, nor a moment without an eligible current pick (DEF-27).
 * - DEF-29: with Smart off, What now's suggestion is exactly the Continue bar's.
 * - The scroll catcher at night never offers a Kobo book while Kobo is off, even a current pick that is still settling.
 * - A remembered What now chip of a moment that is then switched off no longer counts; other chips (the manual override)
 *   stay as chosen.
 */
class EligibilityPathsTest {
    private val zone = ZoneId.systemDefault()
    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
    private val wed = LocalDateTime.of(2026, 12, 2, 0, 0)
    private val sat = LocalDateTime.of(2026, 12, 5, 0, 0)

    private fun pick(id: Long, m: Moment) = Item(id, "T$id", m.types.first(), m, Status.ACTIVE, addedAt = 0)
    private val allPicks = Moment.entries.mapIndexed { i, m -> pick(i + 1L, m) }

    private fun subsets(): List<Set<Moment>> = (0 until (1 shl Moment.entries.size)).map { bits ->
        Moment.entries.filterIndexed { i, _ -> bits and (1 shl i) != 0 }.toSet()
    }

    /** Strong habits for [m] at hour [h] (enough to win the learned rule), within the last 60 days of [now]. */
    private fun habit(m: Moment, now: LocalDateTime): List<LogEntry> = (1..6L).map { d ->
        LogEntry(0, 99, m, m.types.first(), ms(now.minusDays(d)), 20, 1.0, "PLUS")
    }

    @Test fun pickOrNull_alwaysReturnsOneOfTheGivenMoments_neverTheCar_everySubsetHourAndHabit() {
        var checked = 0
        for (set in subsets()) for (base in listOf(wed, sat)) for (h in 0..23) {
            val now = base.withHour(h)
            val habits = listOf(emptyList<LogEntry>()) + Moment.entries.map { habit(it, now) }
            for (logs in habits) {
                val p = Suggest.pickOrNull(set, logs, now, ms(now))
                if ((set - Moment.CAR).isEmpty()) assertNull("$set $now", p)
                else {
                    assertTrue("$set $now -> $p", p != null && p.moment in set && p.moment != Moment.CAR)
                }
                checked++
            }
        }
        assertEquals(64 * 2 * 24 * 7, checked)
    }

    @Test fun quickPick_neverOffersAnOutMoment_withSmartOnOrOff_forEveryHiddenOrOffCombination() {
        for (out in subsets()) for (smart in listOf(false, true)) for (base in listOf(wed, sat)) for (h in listOf(1, 8, 13, 19, 23)) {
            val now = base.withHour(h)
            for (logs in listOf(emptyList(), habit(Moment.KOBO, now), habit(Moment.CAR, now))) {
                val p = WhatNow.quickPick(allPicks, logs, smart, out, 22 * 60 + 30, now, ms(now), zone)
                val eligible = WhatNow.suggestable(allPicks, out)
                if (eligible.isEmpty()) assertNull("$out smart=$smart $now", p)
                p?.let {
                    assertFalse("$out smart=$smart $now -> ${it.moment}", it.moment in out)
                    assertNotEquals(Moment.CAR, it.moment)
                    assertTrue(it.moment in eligible)
                }
            }
        }
    }

    @Test fun def27_onlyAnOffKoboPickAndTheCar_meansNothingIsSuggested_onEveryPath() {
        // A Kobo pick that has not been archived yet (switch just turned off, or an older client wrote it), and the car.
        val items = listOf(pick(1, Moment.KOBO), pick(2, Moment.CAR))
        val night = wed.withHour(23)
        val s = Settings(ui = UiPrefs(kobo = false))
        for (smart in listOf(false, true)) {
            assertNull(WhatNow.quickPick(items, habit(Moment.KOBO, night), s.copy(ui = s.ui.copy(smartWhatNow = smart)), night))
        }
        assertTrue(MomentSwitch.eligibleActive(items, s.ui.offMoments).none { it.moment == Moment.KOBO })
    }

    @Test fun def29_withSmartOff_whatNowSuggestsExactlyTheContinueBarsPick() {
        val ui = UiPrefs(smartWhatNow = false, kobo = false, hidden = listOf("DECK"))
        val s = Settings(ui = ui)
        for (base in listOf(wed, sat)) for (h in 0..23) {
            val now = base.withHour(h)
            val logs = habit(Moment.BIG_SCREEN, now) + habit(Moment.KOBO, now)
            // Home's Continue bar: quickPick(items, logs, ui.smartWhatNow, ui.outMoments, bedtime) (Home.kt).
            val continueBar = WhatNow.quickPick(allPicks, logs, ui.smartWhatNow, ui.outMoments, WhatNow.bedtimeOf(s), now, ms(now), zone)
            // What now with Smart off: quickPick(all, logs, false, out, bedtime) (Sheets.kt "basic").
            val sheet = WhatNow.quickPick(allPicks, logs, false, ui.outMoments, WhatNow.bedtimeOf(s), now, ms(now), zone)
            // Now widget / Quick Settings tile / scroll catcher by day: quickPick(items, logs, settings).
            val widget = WhatNow.quickPick(allPicks, logs, s, now)
            assertEquals("$now", continueBar?.moment, sheet?.moment)
            assertEquals("$now", continueBar?.moment, widget?.moment)
            assertTrue(continueBar?.moment !in setOf(Moment.KOBO, Moment.DECK, Moment.CAR))
        }
    }

    @Test fun scrollCatcherAtNight_neverOffersAKoboBookWhileKoboIsOff_evenOneStillSettling() {
        val active = listOf(pick(1, Moment.KOBO), pick(2, Moment.QUICK), pick(3, Moment.BEDTIME))
        for (t in listOf(LocalTime.of(23, 0), LocalTime.of(1, 30))) {
            // ScrollCatches.plan: active = eligibleActive(activeNow, off); kobo = active.firstOrNull { KOBO }.
            val offKobo = MomentSwitch.eligibleActive(active, setOf(Moment.KOBO)).firstOrNull { it.moment == Moment.KOBO }
            assertNull(offKobo)
            assertEquals(Moment.BEDTIME, Suggest.interceptMoment(t, 22, 30, offKobo != null))
            // Kobo on: the approved night behaviour is unchanged (the Kobo book).
            val onKobo = MomentSwitch.eligibleActive(active, emptySet()).firstOrNull { it.moment == Moment.KOBO }
            assertEquals(Moment.KOBO, Suggest.interceptMoment(t, 22, 30, onKobo != null))
        }
        // By day nothing changes: the manga.
        assertEquals(Moment.QUICK, Suggest.interceptMoment(LocalTime.of(14, 0), 22, 30, false))
    }

    @Test fun aRememberedWhatNowChipOfASwitchedOffMomentNoLongerCounts_otherChipsStay() {
        assertNull(MomentSwitch.manualOrNull(Moment.KOBO, setOf(Moment.KOBO)))
        assertEquals(Moment.KOBO, MomentSwitch.manualOrNull(Moment.KOBO, emptySet()))
        for (m in Moment.entries - Moment.KOBO) assertEquals(m, MomentSwitch.manualOrNull(m, setOf(Moment.KOBO)))
        assertNull(MomentSwitch.manualOrNull(null, setOf(Moment.KOBO)))
    }

    @Test fun eligibleActive_dropsSetAsideAndOffMomentPicks_only() {
        val items = allPicks + Item(20, "Someday", MediaType.MANGA, Moment.QUICK, Status.ON_HOLD, shelf = Shelf.SOMEDAY, addedAt = 0) +
            Item(21, "Archived", MediaType.EBOOK, Moment.KOBO, Status.ON_HOLD, shelf = Shelf.ARCHIVED_PICK, addedAt = 0)
        assertEquals(Moment.entries.toSet() - Moment.KOBO, MomentSwitch.eligibleActive(items, setOf(Moment.KOBO)).map { it.moment }.toSet())
        assertEquals(Moment.entries.toSet(), MomentSwitch.eligibleActive(items, emptySet()).map { it.moment }.toSet())
        assertEquals(Moment.entries.size, MomentSwitch.eligibleActive(items, emptySet()).size)
    }
}
