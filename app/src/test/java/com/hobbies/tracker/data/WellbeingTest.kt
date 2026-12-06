package com.hobbies.tracker.data

import com.hobbies.tracker.data.Wellbeing.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * B24 (D81–D83): honest totals, periods, DST, empty weeks, best moment, highlights, the optional goal, the recap text
 * (no cause-and-effect claims, no "scrolling saved" estimate), the recap schedule, chart descriptions and achievements.
 */
class WellbeingTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private val ippo = Item(id = 1, title = "Hajime no Ippo", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE)
    private val ff = Item(id = 2, title = "Final Fantasy", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE)
    private val boys = Item(id = 3, title = "The Boys", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE)
    private val carl = Item(id = 4, title = "Dungeon Crawler Carl", type = MediaType.AUDIOBOOK, moment = Moment.CAR, status = Status.ACTIVE)
    private val items = listOf(ippo, ff, boys, carl)

    private fun log(i: Item, t: Long, minutes: Int, units: Double = 1.0, kind: String = "PLUS") =
        LogEntry(itemId = i.id, moment = i.moment, type = i.type, at = t, minutes = minutes, units = units, kind = kind)

    // Week of Mon 30 Nov – Sun 6 Dec 2026.
    private val mon = LocalDate.of(2026, 11, 30)
    private val sun = LocalDate.of(2026, 12, 6)
    private val logs = listOf(
        log(ippo, at(2026, 11, 30, 8), 6), log(ippo, at(2026, 11, 30, 8, 5), 12, 2.0),
        log(ff, at(2026, 12, 1, 20), 90, kind = "TIMER"),
        log(boys, at(2026, 12, 2, 22), 48, 2.0),
        log(ff, at(2026, 12, 4, 21), 60),
        log(carl, at(2026, 11, 20, 9), 30), // the week before
    )

    @Test fun totals_fromKnownLogs_splitTimedAndEstimated() {
        val t = Wellbeing.hobbyTime(logs.filter { Wellbeing.dayOf(it.at, zone) in mon..sun })
        assertEquals(90, t.timed)
        assertEquals(6 + 12 + 48 + 60, t.estimated)
        assertEquals(216, t.total)
        assertEquals("3h 36m of hobbies · 1h 30m timed, 2h 6m estimated from progress", Wellbeing.timeLine(t))
        assertEquals("No hobby time logged", Wellbeing.timeLine(Wellbeing.HobbyTime(0, 0)))
        assertEquals("1h 30m of hobbies · all timed", Wellbeing.timeLine(Wellbeing.HobbyTime(90, 0)))
    }

    @Test fun periods_weekMonthYearAll() {
        val today = LocalDate.of(2026, 12, 3)
        assertEquals(mon..sun, Wellbeing.range(Period.WEEK, today, null))
        assertEquals(LocalDate.of(2026, 12, 1)..LocalDate.of(2026, 12, 31), Wellbeing.range(Period.MONTH, today, null))
        assertEquals(LocalDate.of(2026, 1, 1)..LocalDate.of(2026, 12, 31), Wellbeing.range(Period.YEAR, today, null))
        assertEquals(LocalDate.of(2026, 11, 20)..today, Wellbeing.range(Period.ALL, today, LocalDate.of(2026, 11, 20)))
        assertEquals(today..today, Wellbeing.range(Period.ALL, today, null))
    }

    @Test fun summary_multipleMoments_topTitles_daysSoFar() {
        val today = LocalDate.of(2026, 12, 4)
        val w = Wellbeing.summary(Period.WEEK, items, logs, today, zone)
        assertEquals(mapOf(Moment.QUICK to 18, Moment.DECK to 150, Moment.BEDTIME to 48), w.perMoment)
        assertEquals(listOf("Final Fantasy", "The Boys", "Hajime no Ippo"), w.topTitles.map { it.title })
        assertEquals(4, w.activeDays)
        assertEquals(5, w.daysSoFar) // Mon..Fri
        val all = Wellbeing.summary(Period.ALL, items, logs, today, zone)
        assertEquals(246, all.time.total)
        assertEquals(4, all.perMoment.size)
        val month = Wellbeing.summary(Period.MONTH, items, logs, today, zone)
        assertEquals(90 + 48 + 60, month.time.total) // December only
    }

    @Test fun deletedTitle_stillCountsInTopTitles() {
        val w = Wellbeing.summary(Period.WEEK, listOf(ippo), logs, LocalDate.of(2026, 12, 6), zone)
        assertTrue(w.topTitles.any { it.title == "Deleted title" && it.moment == Moment.DECK })
    }

    @Test fun dst_springForwardAndFallBack_dayIsStillOneDay() {
        // Brussels: 29 Mar 2026 has 23 hours, 25 Oct 2026 has 25 hours.
        val spring = listOf(log(ippo, at(2026, 3, 29, 0, 30), 6), log(ippo, at(2026, 3, 29, 23, 30), 6), log(ippo, at(2026, 3, 30, 0, 10), 6))
        val s = Wellbeing.summary(Period.WEEK, items, spring, LocalDate.of(2026, 3, 29), zone)
        assertEquals(1, s.activeDays) // both on Sun 29 (a 23-hour day); Mon 30 is the next week
        assertEquals(12, s.time.total)
        val fall = listOf(log(ippo, at(2026, 10, 25, 2, 30), 6), log(ippo, at(2026, 10, 25, 23, 50), 6))
        val f = WeekSummary.build(items, fall, LocalDate.of(2026, 10, 19), LocalDate.of(2026, 10, 25), zone)
        assertEquals(setOf(LocalDate.of(2026, 10, 25)), f.activeDays)
        assertEquals(12, f.minutes)
        // The recap stays at 19:00 local in a DST week.
        assertEquals(LocalDateTime.of(2026, 3, 29, 19, 0), Wellbeing.nextRecapAt(LocalDateTime.of(2026, 3, 27, 10, 0)))
    }

    @Test fun emptyWeek_isCalm() {
        val w = WeekSummary.build(items, logs, LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 8), zone)
        assertEquals(0, w.minutes)
        assertNull(w.bestMoment)
        assertTrue(w.highlights.isEmpty())
        val text = Wellbeing.weeklyText(w, null, null)
        assertTrue(text.startsWith("0 of 7 days"))
        assertFalse(text.contains("best moment"))
    }

    @Test fun bestMoment_mostTime_thenDays_thenOrder() {
        val w = WeekSummary.build(items, logs, mon, sun, zone)
        assertEquals(Moment.DECK, w.bestMoment)
        // Tie on time: more days wins; then the moment order.
        val tie = listOf(log(ippo, at(2026, 12, 1, 8), 30), log(boys, at(2026, 12, 1, 22), 15), log(boys, at(2026, 12, 2, 22), 15))
        assertEquals(Moment.BEDTIME, Wellbeing.bestMoment(tie, zone))
        val tie2 = listOf(log(ippo, at(2026, 12, 1, 8), 30), log(boys, at(2026, 12, 1, 22), 30))
        assertEquals(Moment.QUICK, Wellbeing.bestMoment(tie2, zone))
    }

    @Test fun highlights_finishedFirst_thenBiggestProgress_max3() {
        val done = boys.copy(status = Status.FINISHED, finishedAt = at(2026, 12, 3, 23))
        val h = Wellbeing.highlights(listOf(ippo, ff, done, carl), logs.filter { Wellbeing.dayOf(it.at, zone) in mon..sun }, mon..sun, zone)
        assertEquals(listOf("🏁 Finished The Boys", "🎮 2 hours of Final Fantasy", "📖 3 chapters of Hajime no Ippo"), h)
    }

    @Test fun goal_suggestion_isSmall_neverCar_neverHidden() {
        val next = sun.plusDays(1)
        assertEquals("Enjoy a hobby on 2 days", Wellbeing.suggestGoal(0, emptySet(), items, emptySet(), next).text)
        assertEquals("Enjoy a hobby on 4 days", Wellbeing.suggestGoal(3, emptySet(), items, emptySet(), next).text)
        // 5+ days: a skipped moment with a current pick (the car is never suggested).
        val g = Wellbeing.suggestGoal(5, setOf(Moment.QUICK), items, emptySet(), next)
        assertEquals("One Steam Deck session (Final Fantasy)", g.text)
        assertEquals(next.toString(), g.week)
        val hidden = Wellbeing.suggestGoal(5, setOf(Moment.QUICK), items, setOf(Moment.DECK), next)
        assertEquals(Moment.BEDTIME.name, hidden.moment)
        val none = Wellbeing.suggestGoal(6, setOf(Moment.QUICK, Moment.DECK, Moment.BEDTIME), items, emptySet(), next)
        assertEquals("Enjoy a hobby on 6 days", none.text)
    }

    @Test fun goal_result_andWording_neverPunishing() {
        val g = Wellbeing.WeekGoal(mon.toString(), Wellbeing.GoalKind.DAYS.name, 4)
        val r = Wellbeing.goalResult(g, logs, zone)!!
        assertEquals(4, r.done); assertTrue(r.reached)
        assertTrue(Wellbeing.lastGoalLine(g, r).endsWith("done ✓"))
        val m = Wellbeing.WeekGoal(mon.toString(), Wellbeing.GoalKind.MOMENT.name, 1, Moment.KOBO.name)
        val r2 = Wellbeing.goalResult(m, logs, zone)!!
        assertEquals(0, r2.done)
        assertTrue(Wellbeing.lastGoalLine(m, r2).contains("that's fine"))
        assertNull(Wellbeing.goalResult(g.copy(week = "nonsense"), logs, zone))
    }

    @Test fun goalFile_onePerWeek_keepsLast8() {
        var f = com.hobbies.tracker.system.GoalFile()
        (0 until 10).forEach { f = f.with(Wellbeing.WeekGoal(mon.plusWeeks(it.toLong()).toString(), "DAYS", 3)) }
        assertEquals(8, f.goals.size)
        f = f.with(Wellbeing.WeekGoal(mon.plusWeeks(9).toString(), "DAYS", 5))
        assertEquals(8, f.goals.size)
        assertEquals(5, f.forWeek(mon.plusWeeks(9).toString())!!.target)
        assertNull(f.without(mon.plusWeeks(9).toString()).forWeek(mon.plusWeeks(9).toString()))
    }

    @Test fun recapText_74pops_noEstimate_noCausalClaims() {
        val w = WeekSummary.build(items, logs, mon, sun, zone, caught = 74, streak = 5)
        val text = Wellbeing.weeklyText(w, null, null)
        assertTrue(text.contains("74 scroll pop-ups shown"))
        // The old guess was 74 × 10 min = 12h 20m "saved": it must be gone.
        assertFalse(text.contains("12h 20m"))
        val banned = listOf("saved", "instead of", "won back", "stopped you", "prevented", "avoided")
        banned.forEach { assertFalse("'$it' in recap", text.lowercase().contains(it)) }
        assertTrue(text.contains("best moment: 🎮 Steam Deck"))
        assertTrue(text.contains("1h 30m timed"))
        // Scrolling only as measured; nothing at all without usage access.
        assertFalse(text.contains("Scrolling apps"))
        assertTrue(Wellbeing.weeklyText(w, 125, null).contains("Scrolling apps this week: 2h 5m (measured by Android)"))
        assertEquals("Scrolling time: not measured (needs usage access)", Wellbeing.scrollLine(null, "this week"))
    }

    @Test fun recapSchedule_nextSunday1900() {
        assertEquals(LocalDateTime.of(2026, 12, 6, 19, 0), Wellbeing.nextRecapAt(LocalDateTime.of(2026, 12, 2, 9, 0)))
        assertEquals(LocalDateTime.of(2026, 12, 6, 19, 0), Wellbeing.nextRecapAt(LocalDateTime.of(2026, 12, 6, 18, 59)))
        assertEquals(LocalDateTime.of(2026, 12, 13, 19, 0), Wellbeing.nextRecapAt(LocalDateTime.of(2026, 12, 6, 19, 0)))
        // 19:00 is before quiet hours (21:00), so the recap can buzz normally; later deliveries are silent (Services).
        assertFalse(com.hobbies.tracker.system.QuietHours.isQuiet(java.time.LocalTime.of(19, 0)))
    }

    @Test fun shareCard_subtitle_hasNoScrollData() {
        val sub = Wellbeing.monthSubtitle(12)
        assertEquals("of hobbies · 12 active days", sub)
        assertFalse(sub.contains("scroll"))
    }

    @Test fun chartDescriptions_forScreenReaders() {
        val days = mapOf(LocalDate.of(2026, 11, 30) to 18, LocalDate.of(2026, 12, 1) to 90, LocalDate.of(2026, 12, 2) to 0)
        assertEquals("Last 3 days: 1h 48m in total, busiest Tuesday 1 Dec, 1h 30m.", Wellbeing.barsDescription(days))
        assertEquals("Last 20 weeks: hobbies on 2 of 3 days, most time on Tuesday 1 Dec, 1h 30m.", Wellbeing.heatmapDescription(days, 20))
        assertEquals("Last 20 weeks: hobbies on 0 of 1 days.", Wellbeing.heatmapDescription(mapOf(LocalDate.of(2026, 12, 2) to 0), 20))
    }

    @Test fun achievements_keepIdsAndTargets_noCausalWording() {
        val a = Achievements.all.associateBy { it.id }
        assertEquals(600.0, a.getValue("hours10").target, 0.0)
        assertEquals(3000.0, a.getValue("hours50").target, 0.0)
        assertEquals(12000.0, a.getValue("hours200").target, 0.0)
        assertEquals("Taking it back", a.getValue("hours10").title)
        Achievements.all.forEach { assertFalse(it.id, it.description.contains("instead of scrolling")) }
        assertEquals(22, Achievements.all.size)
    }

    @Test fun f01_longerRanges_labelledApproximate() {
        val day = 24 * 3_600_000L
        val now = at(2026, 12, 20, 12)
        assertFalse(Wellbeing.scrollApproximate(now - 3 * day, now))
        assertFalse(Wellbeing.scrollApproximate(now - 7 * day, now))
        assertTrue(Wellbeing.scrollApproximate(now - 8 * day, now))
        assertEquals("Scrolling apps this week: 2h 5m (measured by Android)", Wellbeing.scrollLine(125, "this week"))
        val month = Wellbeing.scrollLine(600, "this month", approximate = true)
        assertTrue(month.startsWith("Scrolling apps this month: about 10h"))
        assertTrue(month.contains("approximate"))
        assertEquals("Scrolling time: not measured (needs usage access)", Wellbeing.scrollLine(null, "this month", approximate = true))
    }

    @Test fun f02_popupRate_attributesOverFullHistory_thenFilters() {
        val m = 60_000L
        val from = at(2026, 11, 30, 0)
        val to = at(2026, 12, 7, 0)
        fun c(id: String, t: Long) = Catch(id, t, "Europe/Brussels", "com.instagram.android", ScrollLearning.CARD_OPEN, ScrollLearning.Style.MANGA.name, ippo.id, "QUICK", false)
        // A: last pop-up of the week; B: first pop-up of the next week, 2 minutes later; the +1 at 4 minutes belongs to B.
        val a = c("a", to - 2 * m)
        val b = c("b", to + 2 * m)
        val l = listOf(log(ippo, to + 4 * m, 6))
        val now = to + 60 * m
        assertEquals(0 to 1, Wellbeing.popupRate(listOf(a, b), l, now, from, to))
        // Filtering first would wrongly hand the +1 to A.
        assertEquals(1 to 1, Wellbeing.popupRate(listOf(a), l, now, from, to))
        // Waiting pop-ups and night pop-ups stay out.
        val w = c("w", to - 5 * m)
        assertEquals(0 to 0, Wellbeing.popupRate(listOf(w), emptyList(), to, from, to + m))
        assertEquals(0 to 0, Wellbeing.popupRate(listOf(c("n", from + m).copy(night = true)), emptyList(), now, from, to))
    }
}
