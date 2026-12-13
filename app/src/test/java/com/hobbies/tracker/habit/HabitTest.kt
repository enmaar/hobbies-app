package com.hobbies.tracker.habit

import com.hobbies.tracker.privatebox.BoxContents
import com.hobbies.tracker.rpg.Rpg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** P4-15 (D161): the pure habit engine. */
class HabitTest {
    private val d = LocalDate.of(2026, 3, 10)

    @Test fun idsAreStableAndValidForTheBox() {
        val e = HabitIds.eventId("prayer", d, "asr")
        assertEquals("habit:prayer:2026-03-10:asr", e)
        assertEquals(HabitIds.recordId(e), HabitIds.recordId("habit:prayer:2026-03-10:asr"))
        assertTrue(BoxContents.ID.matches(HabitIds.recordId(e)))
        assertTrue(HabitIds.recordId(e) != HabitIds.recordId(HabitIds.eventId("prayer", d, "isha")))
        assertEquals(Triple("prayer", d, "asr"), HabitIds.parse(e))
        assertNull(HabitIds.parse("habit:prayer:milestone:slots-10"))
        assertNull(HabitIds.parse("habit:prayer:2026-02-30:asr"))
        assertTrue(HabitIds.eventId("prayer", d, "maghrib").length <= BoxContents.MAX_EVENT_ID)
    }

    @Test fun markRulesFollowWindowsAndTheEditDates() {
        val plan = DayPlan(d, mapOf("asr" to Window(1_000, 2_000)))
        assertEquals(HabitRules.Check.NOT_OPEN, HabitRules.check(d, plan, "asr", 999))
        assertEquals(HabitRules.Check.OK, HabitRules.check(d, plan, "asr", 1_000))
        // After its close it can still be marked (late, or "Forgot to tap?").
        assertEquals(HabitRules.Check.OK, HabitRules.check(d, plan, "asr", 5_000))
        assertEquals(HabitRules.Check.NOT_TRACKED, HabitRules.check(d, plan, "isha", 1_500))
        assertEquals(HabitRules.Check.NOT_TRACKED, HabitRules.check(d, null, "asr", 1_500))
        assertEquals(HabitRules.Check.OK, HabitRules.check(d.plusDays(2), plan, "asr", 5_000))
        assertEquals(HabitRules.Check.TOO_OLD, HabitRules.check(d.plusDays(3), plan, "asr", 5_000))
        assertEquals(HabitRules.Check.FUTURE_DATE, HabitRules.check(d.minusDays(1), plan, "asr", 5_000))
        assertTrue(HabitRules.canUnmark(d.plusDays(2), d))
        assertTrue(!HabitRules.canUnmark(d.plusDays(3), d))
        assertTrue(!HabitRules.canUnmark(d, d.plusDays(1)))
    }

    private fun m(date: LocalDate, slot: String) = Mark(HabitIds.eventId("prayer", date, slot), "prayer", date, slot, 0, true)

    @Test fun statsUseTheSetupOfEachDate() {
        val all = setOf("dhuhr", "asr", "maghrib", "isha")
        val two = setOf("dhuhr", "asr")
        val changed = d.minusDays(1)
        val tracked = { day: LocalDate -> if (day.isBefore(changed)) all else two }
        val live = listOf(m(d.minusDays(3), "dhuhr"), m(d.minusDays(3), "asr"), // not complete under the old setup
            m(d.minusDays(2), "dhuhr"), m(d.minusDays(2), "asr"), m(d.minusDays(2), "maghrib"), m(d.minusDays(2), "isha"),
            m(d, "dhuhr"), m(d, "asr"), m(d.minusDays(10), "isha"))
        val s = HabitStats.of(live, tracked, d)
        assertEquals(8, s.week)
        assertEquals(9, s.all)
        assertEquals(2, s.completeDays)
        assertEquals(setOf(d.minusDays(3), d.minusDays(2), d, d.minusDays(10)), s.markedDates)
        assertEquals(8, s.month) // the 10-days-ago mark is in February
        // No setup on a date = never complete.
        assertEquals(0, HabitStats.of(live, { emptySet() }, d).completeDays)
    }

    @Test fun milestonesAreReachedByCounts() {
        val s = HabitStats.Stats(0, 0, 50, 7, 0, emptySet())
        assertEquals(listOf("slots-10", "slots-50", "days-7"), HabitStats.reached(s).map { it.id })
        assertEquals(HabitStats.milestones.size, HabitStats.milestones.map { it.id }.toSet().size)
        HabitStats.milestones.forEach { assertTrue(HabitIds.milestoneId("prayer", it.id).length <= BoxContents.MAX_EVENT_ID) }
        HabitStats.milestones.mapNotNull { it.cosmetic }.forEach { c -> assertTrue(HabitStats.cosmetics.any { it.first == c }) }
    }

    @Test fun heroDisplayAddsPrivateXpOnlyOnTheBar() {
        val own = HeroDisplay.combined(Rpg.xpFor(5) + 10, 0, Rpg::xpFor)
        assertEquals(5, own.level); assertEquals(10, own.thisLevel); assertEquals(0, own.privateXp)
        val both = HeroDisplay.combined(Rpg.xpFor(5) + 10, Rpg.xpFor(7) - Rpg.xpFor(5), Rpg::xpFor)
        assertEquals(7, both.level); assertEquals(10, both.thisLevel)
        assertEquals(Rpg.xpFor(8) - Rpg.xpFor(7), both.forNext)
        assertEquals(6..7, HeroDisplay.privateLevels(5, both.level))
        assertTrue(HeroDisplay.privateLevels(5, 5).isEmpty())
        // A negative private value can never lower the bar.
        assertEquals(5, HeroDisplay.combined(Rpg.xpFor(5) + 10, -500, Rpg::xpFor).level)
    }
}
