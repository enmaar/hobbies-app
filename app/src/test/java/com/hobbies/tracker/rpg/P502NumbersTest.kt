package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * P5-02b numbers follow-up (D291, owner card "Balanced"): sized quests and raid, pay by size, busy day, goal pay.
 * The phone's own pure code on synthetic data at a fixed clock.
 */
class P502NumbersTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    /** Monday 2026-11-30 12:00 UTC. */
    private val t0 = 1_796_040_000_000L
    private val utcDay = { t: Long -> java.time.Instant.ofEpochMilli(t).atZone(ZoneId.of("UTC")).toLocalDate() }

    inner class Sim(items: List<Item>, var st: RpgState, var now: Long = t0) {
        val items = items.toMutableList()
        val logs = mutableListOf<LogEntry>()
        var nextLog = 1L
        val paid = mutableListOf<String>()
        fun date(t: Long = now): LocalDate = java.time.Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
        fun snap() = Rpg.streakView(Snapshot(items.toList(), logs.toList(), true, 0, emptySet(), asOf = date()), st, true, now)
        fun hero() = Rpg.hero(snap(), st, emptySet(), true, now)
        fun process(firstTime: Boolean = false) {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now, switchOk = true)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            paid += ev.map { it.id }
            st = s
        }
        fun log(id: Long, units: Double = 1.0, minutes: Int = 6, at: Long = now) {
            val i = items.first { it.id == id }
            logs += LogEntry(nextLog++, id, i.moment, i.type, at, minutes, units, "PLUS")
        }
        fun days(n: Long) { now += n * day }
        fun gameDay() = hero().clock.gameDay(now)
        fun assign() = st.stable.assign[Stable.dayKey(gameDay())]
    }

    private fun manga(id: Long = 1) = Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 0, totalChapters = 5000, addedAt = t0 - 60 * day)
    private fun game(id: Long = 2) = Item(id, "Test Game $id", MediaType.GAME, Moment.DECK, Status.ACTIVE, hoursPlayed = 0.0, addedAt = t0 - 60 * day)
    private fun show(id: Long = 3) = Item(id, "Test Show $id", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, addedAt = t0 - 60 * day)
    private fun sim(vararg items: Item) = Sim(items.toList(), RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 3 * day, seed = 4242L, gold = 0))
        .also { it.process(firstTime = true); it.process() }

    // ------------------------------------------------------------------ sizes

    @Test fun typical_isTheMedianOfActiveDays_nullWithTooFew() {
        assertNull(QuestSizes.typical(listOf(0.0, 5.0, 0.0, 3.0, 4.0)))
        assertEquals(4.5, QuestSizes.typical(listOf(3.0, 4.0, 5.0, 9.0, 0.0))!!, 1e-9)
    }

    @Test fun targets_followHistory_insideFloorsAndCaps_inWholeSteps() {
        val p = QuestSizes.BALANCED
        // Manga: no history -> today's 3; a typical day of 5 -> normal 5, hard 7, easy 3; a huge day is capped (2x, 2.5x).
        assertEquals(3.0, QuestSizes.target(Moment.QUICK, QuestBook.ADVENTURE, null, p), 0.0)
        assertEquals(5.0, QuestSizes.target(Moment.QUICK, QuestBook.ADVENTURE, 5.0, p), 0.0)
        assertEquals(7.0, QuestSizes.target(Moment.QUICK, QuestBook.EPIC, 5.0, p), 0.0)
        assertEquals(3.0, QuestSizes.target(Moment.QUICK, QuestBook.EASY, 5.0, p), 0.0)    // easy cap = today's size
        assertEquals(6.0, QuestSizes.target(Moment.QUICK, QuestBook.ADVENTURE, 100.0, p), 0.0)
        // ChatGPT F03: rounding never passes the cap: hard manga cap 7.5 -> 7, hard bedtime cap 2.5 -> 2.
        assertEquals(7.0, QuestSizes.target(Moment.QUICK, QuestBook.EPIC, 100.0, p), 0.0)
        assertEquals(2.0, QuestSizes.target(Moment.BEDTIME, QuestBook.EPIC, 100.0, p), 0.0)
        for (m in QuestSizes.FIXED.keys) for (tier in listOf(QuestBook.EASY, QuestBook.ADVENTURE, QuestBook.EPIC)) for (typ in listOf(null, 0.1, 1.0, 7.0, 50.0, 1e4))
            assertTrue("$m $tier $typ", QuestSizes.target(m, tier, typ, p) <= maxOf(QuestSizes.FIXED.getValue(m) * p.tier(tier).cap, QuestSizes.STEP.getValue(m)) + 1e-9)
        // Normal never below today's size; minutes move in quarter hours.
        assertEquals(30.0, QuestSizes.target(Moment.CAR, QuestBook.ADVENTURE, 10.0, p), 0.0)
        assertEquals(75.0, QuestSizes.target(Moment.DECK, QuestBook.EPIC, null, p), 0.0)
        assertEquals(15.0, QuestSizes.target(Moment.CAR, QuestBook.EASY, 10.0, p), 0.0)
        // Review A2/B1: the easy floor is a third of today's size (1 chapter, not 2).
        assertEquals(1.0, QuestSizes.target(Moment.QUICK, QuestBook.EASY, 1.0, p), 0.0)
        assertEquals(1.0, QuestSizes.target(Moment.QUICK, QuestBook.BUSY, 2.0, p), 0.0)
        // Busy = easy.
        assertEquals(QuestSizes.target(Moment.BEDTIME, QuestBook.EASY, 3.0, p), QuestSizes.target(Moment.BEDTIME, QuestBook.BUSY, 3.0, p), 0.0)
    }

    @Test fun raid_isThreeQuartersOfTheTypicalWeek_3to10Hours() {
        val p = QuestSizes.BALANCED
        // ChatGPT F01: quiet weeks count as 0 in the median (no minimum number of active weeks).
        assertEquals(180, QuestSizes.raidMinutes(listOf(0, 0, 100, 200), p))
        assertEquals(180, QuestSizes.raidMinutes(listOf(0, 0, 0, 0), p))
        assertEquals(450, QuestSizes.raidMinutes(listOf(0, 600, 600, 600), p))
        assertEquals(180, QuestSizes.raidMinutes(listOf(60, 90, 100, 120), p))
        assertEquals(450, QuestSizes.raidMinutes(listOf(600, 600, 600, 600), p))
        assertEquals(600, QuestSizes.raidMinutes(listOf(5000, 5000, 5000, 5000), p))
    }

    // ------------------------------------------------------------------ the day (rule 5: old days keep their pay)

    @Test fun today_isSized_normalEasyHard_payBySize_oldSavedDayKeeps25() {
        val s = sim(manga(), game(), show())
        // A day saved by the old rule keeps its fixed size and 25 gold.
        val old = DayAssign(slots = listOf(QuestSlot("manga", QuestBook.ADVENTURE, 3.0, "QUICK")))
        assertEquals(25, QuestBook.goldOf(old, old.slots[0]))
        s.days(1); s.process()
        val a = s.assign()!!
        assertEquals(QuestBook.SIZED, a.rule)
        assertEquals(QuestBook.SIZED_TIERS, a.slots.map { it.tier })
        assertEquals(listOf(30, 25, 45), a.slots.map { QuestBook.goldOf(a, it) })
        repeat(5) { s.log(1) }; s.log(2, minutes = 90); s.log(3, minutes = 24); s.log(3, minutes = 24); s.process(); s.process()
        val d = s.gameDay()
        val ev = QuestBook.events(d, s.st.stable.assign[Stable.dayKey(d)]!!, s.logs, s.hero().clock::gameDay) { it }
        assertEquals(30 + 25 + 45 + 50, ev.sumOf { it.gold })
        assertTrue(ev.all { it.id in s.st.claimed })
        assertEquals(1, s.paid.count { it == "questall:2026-12-01" })
    }

    @Test fun aMissedEarlierDay_isPlannedOnTheFixedRule_onlyTodayIsSized() {
        val s = sim(manga())
        s.days(3); s.process()                       // the app was not opened on 12-01 and 12-02
        val f = s.st.stable
        assertEquals(QuestBook.RULE, f.assign["2026-12-01"]!!.rule)
        assertEquals(QuestBook.RULE, f.assign["2026-12-02"]!!.rule)
        assertEquals(QuestBook.SIZED, f.assign["2026-12-03"]!!.rule)
    }

    @Test fun aDaySavedOnTheOldRule_stillPays25_andIsNeverResized() {
        val s = sim(manga())
        s.days(1)
        val d = s.gameDay()
        // Saved before the update (rule 1, fixed size 3), then the update's first round runs on it.
        s.st = s.st.copy(stable = s.st.stable.copy(assign = s.st.stable.assign + (Stable.dayKey(d) to DayAssign(slots = listOf(QuestSlot("manga", QuestBook.ADVENTURE, 3.0, "QUICK"))))))
        val gold = s.st.gold
        repeat(3) { s.log(1) }; s.process(); s.process()
        assertEquals(QuestBook.RULE, s.assign()!!.rule)
        assertEquals(3.0, s.assign()!!.slots.single().target, 0.0)
        val ev = QuestBook.events(d, s.assign()!!, s.logs, s.hero().clock::gameDay) { it }
        assertEquals(listOf(25), ev.map { it.gold })
        assertTrue(ev.single().id in s.st.claimed)
        assertTrue(s.st.gold >= gold + 25)
        assertFalse(s.hero().questsSized)
    }

    @Test fun historyMakesTodaysQuestBigger() {
        val s = sim(manga())
        repeat(10) { s.days(1); repeat(5) { s.log(1) }; s.process() }
        s.days(1); s.process()
        assertEquals(5.0, s.assign()!!.slots.single().target, 0.0)
        assertTrue(s.hero().quests.single().text.startsWith("Read 5 chapters"))
    }

    @Test fun sizedRaid_onlyFromItsOwnWeek_oldWeekKeeps6Hours() {
        val s = sim(manga(), show())
        s.days(7)
        // ChatGPT F06: a week genuinely saved by the old app (rule 1, 6 h) before the update keeps its target and rule.
        val old = WeekAssign(minutes = QuestBook.RAID_MINUTES, moments = 2)
        s.st = s.st.copy(stable = s.st.stable.copy(raids = s.st.stable.raids + ("2026-12-07" to old)))
        repeat(30) { s.days(1); s.log(1, minutes = 60); s.process() }
        val weeks = s.st.stable.raids
        assertEquals(old, weeks["2026-12-07"])
        val now = weeks[Stable.dayKey(DayRules.weekStart(s.gameDay()))]!!
        assertEquals(QuestBook.SIZED, now.rule)
        assertEquals(330, now.minutes)  // 7 x 60 x 0.75 = 315 -> 330 in half hours
    }

    // ------------------------------------------------------------------ busy day

    @Test fun busyDay_makesOpenQuestsEasyFromNow_doneKeepPay_bonusOff_once() {
        val s = sim(manga(), game(), show())
        s.days(1); s.process()
        s.log(2, minutes = 30); s.log(2, minutes = 30); s.process()         // the normal deck quest (60 min) is done
        val d = s.gameDay()
        assertTrue(s.paid.contains("quest:$d:deck"))
        val st0 = s.st.stable
        val typ = { _: Moment -> null as Double? }
        val doneKeys = QuestBook.lockedKeys(d, setOf("deck"), s.st.claimed)
        val n = QuestBook.busyDay(st0, d, doneKeys, s.now, typ)!!
        val a = n.assign[Stable.dayKey(d)]!!
        assertEquals(QuestBook.ADVENTURE, a.slots.first { it.key == "deck" }.tier)
        assertTrue(a.slots.filter { it.key != "deck" && it.tier != QuestBook.EASY }.all { it.tier == QuestBook.BUSY && it.since == s.now })
        assertTrue(a.slots.any { it.tier == QuestBook.BUSY })
        assertFalse(QuestBook.bonusPossible(a))
        assertNull("a second tap changes nothing", QuestBook.busyDay(n, d, doneKeys, s.now, typ))
        // Review A3/B7: a slot that was already easy keeps its progress start.
        val easy = st0.assign[Stable.dayKey(d)]!!.slots.first { it.tier == QuestBook.EASY }
        assertEquals(easy, a.slots.first { it.key == easy.key })
        // Not on an old-rule day.
        val old = st0.copy(assign = st0.assign + (Stable.dayKey(d) to a.copy(rule = QuestBook.RULE)))
        assertNull(QuestBook.busyDay(old, d, doneKeys, s.now, typ))
    }

    @Test fun replaceOnASizedDay_keepsTheSlotsSize() {
        val s = sim(manga(), game(), show(), Item(4, "Test Big 4", MediaType.GAME, Moment.BIG_SCREEN, Status.ACTIVE, hoursPlayed = 0.0, addedAt = t0 - 60 * day))
        s.days(1); s.process()
        val d = s.gameDay()
        val a = s.assign()!!
        val slot = a.slots.first { it.tier == QuestBook.EPIC }
        val n = QuestBook.replace(s.st.stable, d, slot.key, s.items.map { it.moment }.toSet(), emptySet(), s.now) { null }
        assertNotNull(n)
        val swapped = n!!.assign[Stable.dayKey(d)]!!.slots.last()
        assertEquals(QuestBook.EPIC, swapped.tier)
        assertTrue(swapped.swap)
        val m = Moment.valueOf(swapped.moment)
        assertEquals(QuestSizes.target(m, QuestBook.EPIC, null, QuestSizes.BALANCED), swapped.target, 0.0)
        // Swap after busy day: the replacement keeps the busy size and pay.
        val busy = QuestBook.busyDay(s.st.stable, d, emptySet(), s.now) { null }!!
        val open = busy.assign[Stable.dayKey(d)]!!.slots.first { it.tier == QuestBook.BUSY }
        val after = QuestBook.replace(busy, d, open.key, s.items.map { it.moment }.toSet(), emptySet(), s.now + 1) { null }!!
        val a2 = after.assign[Stable.dayKey(d)]!!
        assertEquals(QuestBook.BUSY, a2.slots.last().tier)
        assertEquals(25, QuestBook.goldOf(a2, a2.slots.last()))
    }

    // ------------------------------------------------------------------ goals through the full reward round (ChatGPT F06)

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private fun reload(s: Sim) { s.st = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), s.st)) }
    /** A hero whose clock starts after the goal pay stamp (Thursday 2026-12-17 12:00 UTC). */
    private fun goalSim(): Sim {
        val start = GoalBook.PAY_FROM + 2 * day + 12 * hour
        val items = listOf(manga().copy(addedAt = start - 60 * day), show().copy(addedAt = start - 60 * day))
        return Sim(items, RpgState(heroClass = "MONK", name = "Test", startedAt = start - 3 * day, seed = 4242L, gold = 0), start)
            .also { it.process(firstTime = true); it.process() }
    }
    private fun add(s: Sim, g: PersonalGoal) { s.st = s.st.copy(stable = s.st.stable.copy(goals = s.st.stable.goals + g)) }

    @Test fun round_goalPaysOnce_acrossRoundsReloadAndRestore_editsNeverPayAgain() {
        val s = goalSim()
        val g = GoalBook.create(GoalBook.AMOUNT, "", s.items[0], null, 10.0, GoalBook.ONCE, null, s.now + 1, emptyList())!!
        add(s, g)
        s.now += hour
        repeat(10) { s.log(1, minutes = 7) }
        s.process(); s.process()
        val id = "goal:" + g.id.removePrefix("goal_")
        assertEquals(1, s.paid.count { it == id })
        assertTrue(id in s.st.claimed)
        val gold = s.st.gold
        val before = s.st
        reload(s); s.process()                                        // a restart / restored copy of the same save
        s.st = before; reload(s); s.process(); s.process()            // restoring the older copy again
        assertEquals(1, s.paid.count { it == id })
        assertEquals(gold, s.st.gold)
        // A done goal can't be edited (so it can never pay again under another version).
        val done = s.st.stable.goals.single()
        assertEquals(GoalBook.DONE, done.state)
        assertNull(GoalBook.edit(done, 20.0, s.now))
        // An open goal: raising keeps the progress start, lowering restarts it (no farming).
        val open = GoalBook.create(GoalBook.AMOUNT, "", s.items[0], null, 10.0, GoalBook.ONCE, null, s.now, emptyList())!!
        assertEquals(open.vfrom, GoalBook.edit(open, 20.0, s.now + 5)!!.vfrom)
        assertEquals(s.now + 5, GoalBook.edit(open, 5.0, s.now + 5)!!.vfrom)
    }

    @Test fun round_mixedOnceAndWeeklyGoals_payAtMostTwoInTheWeek_customNever() {
        val s = goalSim()
        val a = GoalBook.create(GoalBook.AMOUNT, "", s.items[0], null, 5.0, GoalBook.ONCE, null, s.now + 1, emptyList())!!
        val b = GoalBook.create(GoalBook.AMOUNT, "", s.items[1], null, 2.0, GoalBook.ONCE, null, s.now + 2, emptyList())!!
        val w = GoalBook.create(GoalBook.TIME, "", s.items[0], null, 60.0, GoalBook.WEEK, null, s.now + 3, emptyList())!!
        val c = GoalBook.create(GoalBook.CUSTOM, "x", null, null, 1.0, GoalBook.ONCE, null, s.now + 4, emptyList())!!
        listOf(a, b, w, c).forEach { add(s, it) }
        s.st = GoalBook.update(s.st, c.id) { GoalBook.tick(it, s.now + 5) }!!
        s.now += hour
        repeat(5) { s.log(1, minutes = 15) }                           // a: 5 chapters, 75 min; w: 75 min this week
        repeat(2) { s.log(3, minutes = 35) }                           // b: 2 episodes, 70 min
        s.process(); s.process(); reload(s); s.process()
        assertEquals(2, s.st.claimed.count { it.startsWith("goal:") })
        assertTrue(s.st.claimed.none { it == "goal:" + c.id.removePrefix("goal_") })
        // D292: the next week starts with fresh room; the weekly goal can pay there again, the old week never more.
        s.days(7)
        repeat(4) { s.log(1, minutes = 20) }
        s.process(); s.process()
        assertEquals(3, s.st.claimed.count { it.startsWith("goal:") })
    }

    // ------------------------------------------------------------------ goals

    private val after = GoalBook.PAY_FROM + 7 * day
    private val dayOf = utcDay
    private fun log(id: Long, item: Long, at: Long, minutes: Int, units: Double = 1.0, m: Moment = Moment.QUICK) =
        LogEntry(id, item, m, MediaType.MANGA, at, minutes, units, "PLUS")
    private fun goal(n: Int, kind: String = GoalBook.AMOUNT, created: Long = after, doneAt: Long = after + 3 * hour, period: String = GoalBook.ONCE, amount: Double = 10.0) =
        PersonalGoal(id = "goal_" + n.toString().padStart(32, '0'), kind = kind, item = 1, amount = amount, period = period,
            created = created, vfrom = created, state = if (period == GoalBook.ONCE) GoalBook.DONE else GoalBook.ACTIVE, doneAt = if (period == GoalBook.ONCE) doneAt else 0)

    private fun pay(goals: List<PersonalGoal>, logs: List<LogEntry>, claimed: Set<String> = emptySet()) =
        GoalBook.events(goals, logs, claimed, dayOf(after + 2 * day), dayOf) { it }

    @Test fun goal_paysOnce_withEnoughWork_customAndOldGoalsNever() {
        val work = listOf(log(1, 1, after + hour, 70))
        val ev = pay(listOf(goal(1)), work)
        assertEquals(listOf("goal:" + "1".padStart(32, '0')), ev.map { it.id })
        assertEquals(GoalBook.GOLD, ev[0].gold); assertEquals(GoalBook.SHARDS, ev[0].shards); assertEquals("goal", ev[0].kind)
        assertTrue("too little work", pay(listOf(goal(1)), listOf(log(1, 1, after + hour, 59))).isEmpty())
        assertTrue("work before the version start", pay(listOf(goal(1)), listOf(log(1, 1, after - hour, 120))).isEmpty())
        assertTrue("custom", pay(listOf(goal(1, kind = GoalBook.CUSTOM)), work).isEmpty())
        assertTrue("made before the card", pay(listOf(goal(1, created = GoalBook.PAY_FROM - 1).copy(vfrom = after)), work).isEmpty())
    }

    @Test fun goal_atMostTwoPaidPerWeek_claimsUseTheRoomFirst() {
        val goals = (1..3).map { goal(it, doneAt = after + it * hour) }
        val work = listOf(log(1, 1, after + 10 * 60_000, 70))
        assertEquals(2, pay(goals, work).size)
        val third = "goal:" + "3".padStart(32, '0')
        // Goal 3 was already paid (an older copy): it keeps its claim and leaves room for one more only.
        val ev = pay(goals, work, setOf(third))
        assertEquals(2, ev.size); assertTrue(ev.any { it.id == third })
        // Review A5: a claim whose goal isn't in this copy uses room everywhere: never more than the cap.
        assertEquals(1, pay(goals, work, setOf("goal:" + "9".padStart(32, '0'))).size)
    }

    @Test fun weeklyTimeGoal_paysEachReachedWeek_byItsOwnId() {
        val g = goal(5, kind = GoalBook.TIME, period = GoalBook.WEEK, amount = 120.0)
        val ev = pay(listOf(g), listOf(log(1, 1, after + hour, 130)))
        val w = DayRules.weekStart(dayOf(after))
        assertEquals(listOf("goal:" + "5".padStart(32, '0') + ":$w"), ev.map { it.id })
        assertTrue("paused: nothing while paused", pay(listOf(g.copy(state = GoalBook.PAUSED)), listOf(log(1, 1, after + hour, 130))).isEmpty())
        // ChatGPT F05: resuming keeps this week's progress (logged before the pause) and only this week is judged (D292).
        val resumed = GoalBook.resume(g.copy(state = GoalBook.PAUSED), after + 2 * hour, dayOf)!!
        assertEquals(1, pay(listOf(resumed), listOf(log(1, 1, after + hour, 130))).size)
        // D292: a week that is over never pays (no late pile-up).
        assertTrue(GoalBook.events(listOf(g), listOf(log(1, 1, after + hour, 130)), emptySet(), dayOf(after + 8 * day), dayOf) { it }.isEmpty())
        // ChatGPT F04: the hour minimum is on the work logged, not on the goal's own target.
        val small = goal(5, kind = GoalBook.TIME, period = GoalBook.WEEK, amount = 30.0)
        assertTrue("below an hour logged never pays", pay(listOf(small), listOf(log(1, 1, after + hour, 50))).isEmpty())
        assertEquals(1, pay(listOf(small), listOf(log(1, 1, after + hour, 70))).size)
    }
}
