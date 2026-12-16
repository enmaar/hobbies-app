package com.hobbies.tracker.rituals

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** P7-02 proof: the ritual rules (design P7-01-02 §3, AC7–AC9). Pure: no Android, no clock, no writes. */
class P702RitualsTest {
    private val zone: ZoneId = ZoneId.of("Europe/Brussels")
    private val monday: LocalDate = LocalDate.of(2027, 1, 4)
    private val manga = Item(id = 1, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 10)
    private val weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    private val rit = Rituals.Ritual(Rituals.keyFor("t"), Moment.QUICK, weekdays, 19 * 60, 20 * 60 + 30, "after dinner")

    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun world(t: Long, logs: List<LogEntry> = emptyList(), items: List<Item> = listOf(manga), driving: Boolean = false, canNotify: Boolean = true, bedtimeMin: Int = 22 * 60 + 30) =
        Rituals.World(t, zone, items, logs, driving, true, bedtimeMin, emptySet(), canNotify)
    private fun log(t: Long, m: Moment = Moment.QUICK, kind: String = "PLUS", units: Double = 1.0, minutes: Int = 6) =
        LogEntry(id = t, itemId = 1, moment = m, type = MediaType.MANGA, at = t, minutes = minutes, units = units, kind = kind)
    private fun hold(d: Rituals.Decision) = (d as Rituals.Decision.Quiet).hold

    @Test fun `no ritual made means nothing ever (D274 A, off until the owner makes one)`() {
        assertEquals(Rituals.Hold.NONE_MADE, hold(Rituals.decide(Rituals.State(), world(at(monday, 19, 5)))))
    }

    @Test fun `inside the window it nudges, with the owner's own reason and the smallest step`() {
        val d = Rituals.decide(Rituals.State(listOf(rit)), world(at(monday, 19, 5))) as Rituals.Decision.Nudge
        assertEquals("You chose: manga after dinner.", d.why)
        assertTrue(d.text, d.text.startsWith("One chapter (Chapter 11"))
        assertFalse(d.inAppOnly)
        assertFalse(d.welcomeBack)
    }

    @Test fun `before and after the window, and on other days, it stays quiet`() {
        val s = Rituals.State(listOf(rit))
        assertEquals(Rituals.Hold.BEFORE_WINDOW, hold(Rituals.decide(s, world(at(monday, 18, 59)))))
        assertEquals(Rituals.Hold.AFTER_WINDOW, hold(Rituals.decide(s, world(at(monday, 20, 30)))))
        assertEquals(Rituals.Hold.NOT_TODAY, hold(Rituals.decide(s, world(at(monday.plusDays(5), 19, 5)))))
    }

    @Test fun `never in quiet hours, after bedtime or while driving`() {
        val late = rit.copy(startMin = 20 * 60, endMin = 21 * 60)
        val s = Rituals.State(listOf(late))
        assertEquals(Rituals.Hold.QUIET_HOURS, hold(Rituals.decide(s, world(at(monday, 21, 0)))))
        assertEquals(Rituals.Hold.QUIET_HOURS, hold(Rituals.decide(s, world(at(monday.plusDays(1), 2, 0)))))
        assertEquals(Rituals.Hold.AFTER_BEDTIME, hold(Rituals.decide(s, world(at(monday, 20, 30), bedtimeMin = 20 * 60 + 15))))
        assertEquals(Rituals.Hold.DRIVING, hold(Rituals.decide(Rituals.State(listOf(rit)), world(at(monday, 19, 5), driving = true))))
        // After the drive, still inside the window: it comes.
        assertTrue(Rituals.decide(Rituals.State(listOf(rit)), world(at(monday, 19, 45))) is Rituals.Decision.Nudge)
    }

    @Test fun `the car and bedtime can't have a ritual, and windows stay out of quiet hours and bedtime`() {
        assertNotNull(Rituals.refuse(Moment.CAR, weekdays, 8 * 60, 9 * 60))
        assertNotNull(Rituals.refuse(Moment.BEDTIME, weekdays, 19 * 60, 20 * 60))
        assertNotNull(Rituals.refuse(Moment.QUICK, weekdays, 20 * 60, 21 * 60 + 30))
        assertNotNull(Rituals.refuse(Moment.QUICK, weekdays, 3 * 60, 5 * 60))
        assertNotNull(Rituals.refuse(Moment.QUICK, weekdays, 20 * 60, 20 * 60 + 50, bedtimeMin = 20 * 60 + 30))
        assertNotNull(Rituals.refuse(Moment.QUICK, emptySet(), 19 * 60, 20 * 60))
        assertNotNull(Rituals.refuse(Moment.QUICK, weekdays, 19 * 60, 19 * 60 + 10))
        assertNull(Rituals.refuse(Moment.QUICK, weekdays, 19 * 60, 20 * 60 + 30))
    }

    @Test fun `already logged today means no nudge, and a finish-only mark does not count`() {
        val s = Rituals.State(listOf(rit))
        assertEquals(Rituals.Hold.ALREADY_DONE, hold(Rituals.decide(s, world(at(monday, 19, 5), listOf(log(at(monday, 12)))))))
        assertTrue(Rituals.decide(s, world(at(monday, 19, 5), listOf(log(at(monday, 12), kind = "FINISH")))) is Rituals.Decision.Nudge)
        // A log before 04:00 belongs to the day before (game day).
        assertTrue(Rituals.decide(s, world(at(monday, 19, 5), listOf(log(at(monday, 3))))) is Rituals.Decision.Nudge)
    }

    @Test fun `at most one nudge a game day, across rituals, marked before posting (a duplicate alarm is quiet)`() {
        val deck = Item(id = 2, title = "G", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE)
        val r2 = Rituals.Ritual(Rituals.keyFor("t2"), Moment.DECK, weekdays, 19 * 60 + 30, 20 * 60 + 30, "later")
        val w = world(at(monday, 19, 5), items = listOf(manga, deck))
        val (d1, s1) = Rituals.decideAndMark(Rituals.State(listOf(rit, r2)), w)
        assertTrue(d1 is Rituals.Decision.Nudge)
        assertTrue(s1.nudgedOn(monday))
        val (d2, s2) = Rituals.decideAndMark(s1, w)
        assertEquals(Rituals.Hold.ALREADY_NUDGED, hold(d2))
        assertEquals(s1, s2)
        assertEquals(Rituals.Hold.ALREADY_NUDGED, hold(Rituals.decide(s1, world(at(monday, 19, 45), items = listOf(manga, deck)))))
        // The next game day it may nudge again.
        assertTrue(Rituals.decide(s1, world(at(monday.plusDays(1), 19, 5))) is Rituals.Decision.Nudge)
    }

    @Test fun `three ignored nudges in a row pause the ritual, a log resets the count, Not today is never an ignore`() {
        var s = Rituals.State(listOf(rit))
        var logs = listOf<LogEntry>()
        fun day(n: Long, logged: Boolean = false, notToday: Boolean = false) {
            val d = monday.plusDays(n)
            val (dec, next) = Rituals.decideAndMark(Rituals.settle(s, world(at(d, 5), logs)), world(at(d, 19, 5), logs))
            assertTrue("day $n", dec is Rituals.Decision.Nudge)
            s = next
            if (notToday) s = Rituals.notToday(s, rit.key, world(at(d, 19, 6), logs))
            if (logged) logs = logs + log(at(d, 19, 30))
        }
        day(0) // ignored 1
        day(1, notToday = true) // feedback, not an ignore (and resets)
        s = Rituals.settle(s, world(at(monday.plusDays(2), 5), logs))
        assertEquals(0, s.rituals[0].ignores)
        day(2); day(3) // 1, 2
        day(4, logged = true) // answered by a real log: back to 0
        s = Rituals.settle(s, world(at(monday.plusDays(7), 5), logs))
        assertEquals(0, s.rituals[0].ignores)
        day(7); day(8); day(9) // 1, 2, 3
        s = Rituals.settle(s, world(at(monday.plusDays(10), 5), logs))
        assertTrue(s.rituals[0].paused)
        assertEquals(Rituals.Hold.ALL_PAUSED, hold(Rituals.decide(s, world(at(monday.plusDays(10), 19, 5), logs))))
        // Settling again changes nothing (idempotent).
        assertEquals(s, Rituals.settle(s, world(at(monday.plusDays(10), 6), logs)))
        s = Rituals.resume(s, rit.key)
        assertFalse(s.rituals[0].paused)
        assertEquals(0, s.rituals[0].ignores)
    }

    @Test fun `after a gap it is a welcome back, never a streak warning`() {
        val old = listOf(log(at(monday, 19, 10)))
        val d = Rituals.decide(Rituals.State(listOf(rit)), world(at(monday.plusDays(4), 19, 5), old)) as Rituals.Decision.Nudge
        assertTrue(d.welcomeBack)
        assertEquals("Welcome back", d.title)
        assertTrue(d.text.contains("plenty"))
        assertTrue(Rituals.calm(d.title + " " + d.text + " " + d.why))
        Rituals.Hold.entries.forEach { h -> assertTrue("$h", Rituals.calm(Rituals.holdText(h, rit))) }
        assertFalse(Rituals.calm("Don't lose your streak!"))
        assertTrue(Rituals.calm("The window closed at 20:30."))
    }

    @Test fun `Not today before any nudge quiets only that ritual, not the others`() {
        val deck = Item(id = 2, title = "G", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE)
        val r2 = Rituals.Ritual(Rituals.keyFor("t2"), Moment.DECK, weekdays, 19 * 60, 20 * 60, "later")
        val w = world(at(monday, 19, 5), items = listOf(manga, deck))
        val s = Rituals.notToday(Rituals.State(listOf(rit)), rit.key, w)
        assertEquals(Rituals.Hold.SKIPPED_TODAY, hold(Rituals.decide(s, w)))
        assertFalse(s.nudgedOn(monday))
        val d = Rituals.decide(s.copy(rituals = s.rituals + r2), w) as Rituals.Decision.Nudge
        assertEquals(Moment.DECK, d.ritual.moment)
    }

    @Test fun `a bedtime after midnight does not block the day (review A1, B1)`() {
        val s = Rituals.State(listOf(rit))
        assertTrue(Rituals.decide(s, world(at(monday, 19, 5), bedtimeMin = 30)) is Rituals.Decision.Nudge)
        assertNull(Rituals.refuse(Moment.QUICK, weekdays, 19 * 60, 20 * 60 + 30, bedtimeMin = 30))
        assertEquals(Rituals.Hold.QUIET_HOURS, hold(Rituals.decide(s.copy(rituals = listOf(rit.copy(endMin = 21 * 60))), world(at(monday, 21, 10), bedtimeMin = 30))))
        assertNull(Rituals.bedCap(true, 30))
        assertEquals(22 * 60, Rituals.bedCap(true, 22 * 60))
        assertNull(Rituals.bedCap(false, 22 * 60))
    }

    @Test fun `a weekend off a weekday ritual is no gap, two missed ritual days are (review B2)`() {
        val friday = monday.plusDays(4)
        val fri = listOf(log(at(friday, 19, 10)))
        val mon = Rituals.decide(Rituals.State(listOf(rit)), world(at(monday.plusDays(7), 19, 5), fri)) as Rituals.Decision.Nudge
        assertFalse(mon.welcomeBack)
        val wed = Rituals.decide(Rituals.State(listOf(rit)), world(at(monday.plusDays(9), 19, 5), fri)) as Rituals.Decision.Nudge
        assertTrue(wed.welcomeBack) // Mon + Tue missed
        assertEquals(0, Rituals.missedDays(rit, fri, monday.plusDays(7), zone))
    }

    @Test fun `a log of the moment on its own between ignores breaks the row (review A3)`() {
        var s = Rituals.State(listOf(rit))
        var logs = listOf<LogEntry>()
        fun nudge(n: Long) { s = Rituals.decideAndMark(Rituals.settle(s, world(at(monday.plusDays(n), 5), logs)), world(at(monday.plusDays(n), 19, 5), logs)).second }
        nudge(0); nudge(1) // Mon, Tue ignored
        logs = logs + log(at(monday.plusDays(2), 12)) // Wed: read on their own, no nudge (already done)
        s = Rituals.decideAndMark(Rituals.settle(s, world(at(monday.plusDays(2), 5), logs)), world(at(monday.plusDays(2), 19, 5), logs)).second
        nudge(3) // Thu ignored
        s = Rituals.settle(s, world(at(monday.plusDays(4), 5), logs))
        assertFalse(s.rituals[0].paused)
        assertEquals(1, s.rituals[0].ignores)
    }

    @Test fun `removing a ritual keeps the one-a-day limit and the page is in every build`() {
        val all = weekdays + setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val a = Rituals.Ritual(Rituals.keyFor("a"), Moment.QUICK, all, 19 * 60, 20 * 60 + 30, "a")
        val b = Rituals.Ritual(Rituals.keyFor("b"), Moment.DECK, all, 19 * 60, 20 * 60 + 30, "b")
        val deck = Item(id = 2, title = "G", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE)
        val w = world(at(monday, 19, 5), items = listOf(manga, deck))
        val (d, s1) = Rituals.decideAndMark(Rituals.State(listOf(a, b)), w)
        assertTrue(d is Rituals.Decision.Nudge)
        val removed = s1.copy(rituals = s1.rituals.filterNot { it.key == (d as Rituals.Decision.Nudge).ritual.key })
        assertEquals(Rituals.Hold.ALREADY_NUDGED, hold(Rituals.decide(removed, w)))
        // P7-02 build: Settings › Notifications › Rituals exists in the real app too.
        assertEquals("rituals", com.hobbies.tracker.ui.screens.SettingsRoutes.pageKey("rituals", isTest = false, workshopOn = false))
    }

    @Test fun `a later window of another ritual is shown before the first ritual's already done`() {
        val deck = Item(id = 2, title = "G", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE)
        val r2 = Rituals.Ritual(Rituals.keyFor("t3"), Moment.DECK, weekdays, 20 * 60, 20 * 60 + 45, "later")
        val w = world(at(monday, 19, 5), listOf(log(at(monday, 12))), items = listOf(manga, deck))
        val d = Rituals.decide(Rituals.State(listOf(rit, r2)), w) as Rituals.Decision.Quiet
        assertEquals(Rituals.Hold.BEFORE_WINDOW, d.hold)
        assertEquals(Moment.DECK, d.ritual?.moment)
    }

    @Test fun `notifications off turns the nudge into an in-app card only`() {
        val d = Rituals.decide(Rituals.State(listOf(rit)), world(at(monday, 19, 5), canNotify = false)) as Rituals.Decision.Nudge
        assertTrue(d.inAppOnly)
    }

    @Test fun `no current pick uses the first of Up next, nothing at all holds`() {
        val queued = manga.copy(status = Status.UP_NEXT, title = "Q")
        val d = Rituals.decide(Rituals.State(listOf(rit)), world(at(monday, 19, 5), items = listOf(queued))) as Rituals.Decision.Nudge
        assertTrue(d.step.fromQueue)
        assertTrue(d.text.startsWith("Start Q"))
        assertEquals(Rituals.Hold.NO_PICK, hold(Rituals.decide(Rituals.State(listOf(rit)), world(at(monday, 19, 5), items = emptyList()))))
    }

    @Test fun `the same state and clock give the same suggestion (pure rules, page state itself is memory only)`() {
        val s = Rituals.State(listOf(rit))
        val w = world(at(monday, 19, 5))
        assertEquals(Rituals.decide(s, w), Rituals.decide(s.copy(), w.copy()))
    }

    @Test fun `the rules never change titles or logs (AC9, no false credit)`() {
        val items = listOf(manga)
        val logs = listOf(log(at(monday, 12)))
        val before = items.toList() to logs.toList()
        val s = Rituals.State(listOf(rit))
        Rituals.decideAndMark(s, world(at(monday.plusDays(1), 19, 5), logs, items))
        Rituals.settle(s, world(at(monday.plusDays(2), 5), logs, items))
        assertEquals(before, items to logs)
        // A nudge alone is never "done": done needs a real log.
        val (_, s1) = Rituals.decideAndMark(s, world(at(monday.plusDays(1), 19, 5), logs, items))
        assertFalse(Rituals.doneToday(Moment.QUICK, logs, monday.plusDays(1), zone))
        assertEquals(Rituals.Outcome.SHOWN, s1.nudges.single().outcome)
    }

    @Test fun `ritual keys are local rit_ keys of 32 hex`() {
        assertTrue(Rituals.KEY.matches(rit.key))
        assertFalse(Rituals.KEY.matches("rit_ABC"))
    }

    @Test fun `the plan lists window starts of active rituals only, from now on`() {
        val s = Rituals.State(listOf(rit, rit.copy(key = Rituals.keyFor("p"), on = false)))
        val plan = Rituals.plan(s, LocalDateTime.of(2027, 1, 4, 19, 30), 7) // Monday after the start
        assertEquals(4, plan.size) // Tue..Fri
        assertTrue(plan.all { it.ritual.key == rit.key && it.at.hour == 19 })
    }

    @Test fun `ideas come from real history around the same hour, never car, bedtime or quiet hours`() {
        val now = at(monday.plusDays(14), 12)
        val logs = (0L until 10L).flatMap { i ->
            val d = monday.plusDays(i)
            listOf(log(at(d, 19, 10)), log(at(d, 22, 30)), log(at(d, 8), m = Moment.CAR), log(at(d, 21, 30), m = Moment.BEDTIME))
        }
        val ideas = Rituals.ideas(logs, emptyList(), now, zone)
        assertTrue(ideas.first().why, ideas.first().why.startsWith("You did manga on 8 different days between 18:30 and 20:30"))
        assertTrue(ideas.isNotEmpty())
        assertTrue(ideas.all { it.moment in Rituals.ALLOWED })
        val weekday = ideas.first { it.days.contains(DayOfWeek.MONDAY) }
        assertEquals(Moment.QUICK, weekday.moment)
        assertEquals(18 * 60 + 30, weekday.startMin)
        assertTrue(weekday.endMin <= 21 * 60)
        assertNull(Rituals.refuse(weekday.moment, weekday.days, weekday.startMin, weekday.endMin))
        // A moment that already has a ritual gets no idea.
        assertTrue(Rituals.ideas(logs, listOf(rit), now, zone).none { it.moment == Moment.QUICK })
        // Too few days: no idea.
        assertTrue(Rituals.ideas(logs.take(8), emptyList(), now, zone).isEmpty())
        // Review B3: one long evening (many +1s) is not a habit.
        val oneEvening = (0 until 12).map { log(at(monday, 19, it * 4)) }
        assertTrue(Rituals.ideas(oneEvening, emptyList(), now, zone).isEmpty())
        // Logs outside the proposed window don't count (18:05 and 20:55 around a 19:00 peak).
        val spread = listOf(19, 19, 19).mapIndexed { i, h -> log(at(monday.plusDays(i.toLong()), h, 10)) } +
            listOf(log(at(monday.plusDays(3), 18, 5)), log(at(monday.plusDays(4), 20, 55)))
        assertTrue(Rituals.ideas(spread, emptyList(), now, zone).single().sessions == 3)
        // A bedtime after midnight puts no daytime cap on ideas.
        assertTrue(Rituals.ideas(logs, emptyList(), now, zone, bedtimeMin = null).isNotEmpty())
    }

    @Test fun `the practice fortnight shows every rule and stays within the limits`() {
        val r = RitualSim.run()
        assertEquals(14, r.days.size)
        assertTrue(r.nudgesPerDay.values.all { it <= 1 })
        val all = r.days.flatMap { it.events }
        assertTrue(all.none { (it.kind == RitualSim.Kind.NUDGE || it.kind == RitualSim.Kind.IN_APP) && (it.at.hour >= 21 || it.at.hour < 4) })
        fun day(n: Int) = r.days[n - 1].events
        assertTrue(day(1).any { it.kind == RitualSim.Kind.NUDGE })
        assertTrue(day(1).any { it.kind == RitualSim.Kind.HELD && it.at.hour == 21 && it.text.startsWith("Quiet hours") })
        // Each log moves the sample title on: the five manga steps name five different chapters.
        assertEquals(r.logs.count { it.moment == Moment.QUICK }, all.filter { it.kind == RitualSim.Kind.LOG && it.moment == Moment.QUICK }.map { it.text }.distinct().size)
        // Day 13 (Sat) after a played Saturday a week before is not a "welcome back" (only one Deck day missed).
        assertTrue(day(13).none { it.text.startsWith("Welcome back") })
        assertTrue(day(2).none { it.kind == RitualSim.Kind.NUDGE }) // read at lunch
        assertTrue(day(3).any { it.kind == RitualSim.Kind.HELD && it.text.startsWith("Driving") })
        assertEquals(20, day(3).first { it.kind == RitualSim.Kind.NUDGE }.at.hour) // after parking
        assertTrue(day(4).any { it.kind == RitualSim.Kind.NOT_TODAY })
        assertTrue(r.days[9].events.any { it.kind == RitualSim.Kind.PAUSED }) // day 10
        assertTrue(day(10).none { it.kind == RitualSim.Kind.NUDGE })
        assertTrue(day(11).any { it.kind == RitualSim.Kind.NUDGE && it.text.startsWith("Welcome back") })
        assertTrue(day(12).any { it.kind == RitualSim.Kind.IN_APP })
        assertTrue(day(14).none { it.kind == RitualSim.Kind.NUDGE })
        // The Deck ritual was ignored once only: still on.
        assertFalse(r.state.rituals.first { it.moment == Moment.DECK }.paused)
        assertTrue(all.all { Rituals.calm(it.text) })
        // Every log in the fortnight is a real step; nothing logged without the owner (sample data only).
        assertEquals(r.logs.size, all.count { it.kind == RitualSim.Kind.LOG })
    }
}
