package com.hobbies.tracker.fitness

import com.hobbies.tracker.fitness.FitnessRules.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** P4-16 (D162 §3.1, §3.3): week states, training bonus, streak, claims and stages as pure rules. */
class FitnessRulesTest {
    private val m0 = LocalDate.of(2027, 1, 4) // a Monday
    private fun wk(n: Int, d: Long = 0) = m0.plusDays(n * 7L + d)
    private fun ev(visits: Collection<LocalDate>, today: LocalDate, rests: Set<LocalDate> = emptySet(),
                   switches: List<SwitchAt> = listOf(SwitchAt(m0.toString(), true)), first: LocalDate? = m0) =
        FitnessRules.evaluate(FitnessRules.Input(visits.toSet(), rests, switches, first, today))

    @Test fun neverOnMeansNothing() {
        val r = ev(listOf(m0), m0.plusDays(30), first = null)
        assertTrue(r.weeks.isEmpty()); assertTrue(r.holding.isEmpty())
    }

    @Test fun weekStatesFromRecords() {
        // w0 first (1 visit), w1 met, w2 missed, w3 rest, w4 met, w5 running
        val visits = listOf(wk(0), wk(1), wk(1, 2), wk(2), wk(4), wk(4, 3))
        val r = ev(visits, wk(5, 1), rests = setOf(wk(3)))
        assertEquals(listOf(State.FIRST, State.MET, State.MISSED, State.REST, State.MET, State.RUNNING), r.weeks.map { it.state })
        // Training bonus: w1 none (first skipped), w2 from w1 met, w3 n/a, w4 off (w2 missed), w5 on (w4 met)
        assertEquals(listOf(false, false, true, false, false, true), r.weeks.map { it.train })
        assertEquals(1, r.streak)
    }

    @Test fun aMetFirstWeekIsMetAndGivesTheBonusNextWeek() {
        val r = ev(listOf(wk(0), wk(0, 1), wk(1)), wk(1, 2))
        assertEquals(State.MET, r.weeks[0].state)
        assertTrue(r.weeks[1].train)
        assertTrue(FitnessIds.train(wk(1)) in r.holding)
        assertFalse(FitnessIds.train(wk(0)) in r.holding)
    }

    @Test fun thirdVisitBonusAndFourthIsNormal() {
        val r = ev(listOf(wk(1), wk(1, 1), wk(1, 2), wk(1, 3)), wk(1, 4))
        assertEquals(FitnessRules.BONUS3_XP, r.holding[FitnessIds.bonus3(wk(1))])
        assertEquals(4, r.holding.keys.count { it.endsWith(":visit") })
        assertEquals(1, r.holding.keys.count { it.endsWith(":bonus3") })
    }

    @Test fun missedWeekResetsStreakAndBonusComesBackAfterAMetWeek() {
        val v = listOf(wk(1), wk(1, 1), wk(2), wk(2, 1), /* w3 missed */ wk(4), wk(4, 1), wk(5), wk(6))
        val r = ev(v, wk(6, 1))
        assertEquals(State.MISSED, r.week(wk(3))!!.state)
        assertFalse(r.week(wk(4))!!.train) // after a missed week: off
        assertTrue(r.week(wk(5))!!.train)  // the met week w4 switched it back on
        assertFalse(r.week(wk(6))!!.train) // w5 (1 visit) missed
        assertEquals(0, r.streak)
    }

    @Test fun restPausesAndIsCappedPerYear() {
        val rests = (1..8).map { wk(it) }.toSet()
        val r = ev(listOf(wk(0), wk(0, 1)), wk(9, 1), rests = rests)
        assertEquals(6, r.weeks.count { it.state == State.REST })
        assertEquals(listOf(State.MISSED, State.MISSED), r.weeks.filter { it.monday in setOf(wk(7), wk(8)) }.map { it.state })
        // A rest mark in a week that ends up met doesn't use one up.
        val r2 = ev(listOf(wk(1), wk(1, 1)), wk(2), rests = setOf(wk(1)))
        assertEquals(State.MET, r2.week(wk(1))!!.state); assertEquals(0, FitnessRules.restUsed(r2, wk(1).year))
        // Rest keeps the streak and the bonus.
        val r3 = ev(listOf(wk(1), wk(1, 1), wk(3)), wk(3, 1), rests = setOf(wk(2)))
        assertEquals(1, r3.streak); assertTrue(r3.week(wk(3))!!.train)
    }

    @Test fun offOnlyForAWholeWeek() {
        // Off from w2's Sunday to w4's Tuesday: w2 and w4 were on at some moment (judged), w3 was off all week (pause).
        val sw = listOf(SwitchAt(m0.toString(), true), SwitchAt(wk(2, 6).toString(), false), SwitchAt(wk(4, 1).toString(), true))
        val r = ev(listOf(wk(1), wk(1, 1), wk(5), wk(5, 1)), wk(5, 2), switches = sw)
        assertEquals(State.MISSED, r.week(wk(2))!!.state)
        assertEquals(State.OFF, r.week(wk(3))!!.state)
        assertEquals(State.MISSED, r.week(wk(4))!!.state)
        // A quick off/on around Monday 04:00 leaves the week judged.
        val sw2 = listOf(SwitchAt(m0.toString(), true), SwitchAt(wk(1, 6).toString(), false), SwitchAt(wk(2).toString(), true))
        assertEquals(State.MISSED, ev(listOf(wk(0)), wk(3), switches = sw2).week(wk(2))!!.state)
        // An "off" week with a visit (an older copy of the settings) is judged by its visits.
        val sw3 = listOf(SwitchAt(m0.toString(), true), SwitchAt(wk(1).toString(), false))
        assertEquals(State.MISSED, ev(listOf(wk(2)), wk(3, 1), switches = sw3).week(wk(2))!!.state)
    }

    @Test fun firstWeekOnlyOnceEverAndWeeksBeforeAreNotFitness() {
        val r = ev(listOf(wk(2)), wk(3), first = wk(2), switches = listOf(SwitchAt(wk(2).toString(), true)))
        assertEquals(wk(2), r.weeks.first().monday)
        assertEquals(State.FIRST, r.weeks.first().state)
        // Switching off/on later never makes a new first week (the first-on stamp is fixed).
        val sw = listOf(SwitchAt(wk(0).toString(), true), SwitchAt(wk(1).toString(), false), SwitchAt(wk(3).toString(), true))
        val r2 = ev(emptyList(), wk(3, 2), switches = sw, first = wk(0))
        assertEquals(State.FIRST, r2.week(wk(0))!!.state)
        assertEquals(State.MISSED, r2.week(wk(1))!!.state) // on on Monday, judged
        assertEquals(State.OFF, r2.week(wk(2))!!.state)
        assertEquals(State.RUNNING, r2.week(wk(3))!!.state)
        // A visit before the first-on day is not fitness.
        assertNull(ev(listOf(wk(1)), wk(3), first = wk(2)).holding[FitnessIds.visit(wk(1))])
    }

    @Test fun finalityAndStagesOnlyFromFinalWeeks() {
        val v = (0..3).flatMap { listOf(wk(it), wk(it, 1)) }
        // Tuesday after week 3: week 3 ended but not final (edit window) -> 3 final met weeks, no stage.
        val tue = ev(v, wk(4, 1))
        assertEquals(3, tue.finalMet); assertNull(tue.holding[FitnessIds.muscle(1)])
        assertNull(tue.holding[FitnessIds.met(wk(3))])
        val wed = ev(v, wk(4, 2))
        assertEquals(4, wed.finalMet); assertEquals(0L, wed.holding[FitnessIds.muscle(1)])
        assertEquals(1, FitnessRules.stage(emptyList(), wed))
        // A stage once claimed stays (after "Delete fitness data" nothing is on record any more).
        val empty = ev(emptyList(), wk(5))
        assertEquals(1, FitnessRules.stage(listOf(FitnessIds.muscle(1)), empty))
        assertEquals(listOf(4, 12, 26, 52, 104), FitnessRules.STAGES)
    }

    @Test fun sameRecordsSameTotalInAnyOrder() {
        // The total is a function of the records only: evaluate is order-free by construction; countedXp reads frozen amounts.
        val v = listOf(wk(1), wk(1, 1), wk(1, 2), wk(2), wk(2, 4))
        val a = ev(v, wk(2, 5)); val b = ev(v.reversed(), wk(2, 5))
        assertEquals(a.holding, b.holding)
        val claimed = a.holding
        assertEquals(FitnessRules.countedXp(a, claimed), FitnessRules.countedXp(b, claimed))
        // Unmark the 3rd visit: bonus3 stops counting; the claim (frozen amount) would count again if marked again.
        val c = ev(v - wk(1, 2), wk(2, 5))
        assertFalse(FitnessIds.bonus3(wk(1)) in c.holding)
        assertEquals(FitnessRules.countedXp(a, claimed) - FitnessRules.VISIT_XP - FitnessRules.BONUS3_XP, FitnessRules.countedXp(c, claimed))
    }

    @Test fun milestonesCountLiveVisitsAndFinalWeeks() {
        val v = (0..4).flatMap { listOf(wk(it), wk(it, 1)) }
        val r = ev(v, wk(6))
        assertTrue(FitnessIds.milestone("visits-10") in r.holding)
        assertTrue(FitnessIds.milestone("weeks-4") in r.holding)
        assertFalse(FitnessIds.milestone("visits-25") in r.holding)
    }

    @Test fun editWindows() {
        val today = wk(2, 3) // Thursday
        assertTrue(FitnessRules.canEditVisit(today.minusDays(2), today, m0))
        assertFalse(FitnessRules.canEditVisit(today.minusDays(3), today, m0))
        assertFalse(FitnessRules.canEditVisit(today.plusDays(1), today, m0))
        assertFalse(FitnessRules.canEditVisit(m0.minusDays(1), m0.plusDays(1), m0))
        assertTrue(FitnessRules.canEditRest(wk(2), today, m0))
        assertFalse(FitnessRules.canEditRest(wk(1), today, m0)) // Thursday: last week is final
        assertTrue(FitnessRules.canEditRest(wk(1), wk(2, 1), m0)) // Tuesday: still editable
        assertFalse(FitnessRules.canEditRest(wk(3), today, m0))
    }
}
