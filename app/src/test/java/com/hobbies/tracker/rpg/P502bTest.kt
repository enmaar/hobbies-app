package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import kotlinx.serialization.json.Json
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
 * P5-02b (D179, D180, D182, D183): saved daily quests and weekly raids, the switch-over, replace/skip, personal goals and
 * the folded-ledger id set (Phase 4 audit item 7). Runs the phone's own pure code on synthetic data at a fixed clock.
 */
class P502bTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    /** Monday 2026-11-30 12:00 UTC. */
    private val t0 = 1_796_040_000_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    inner class Sim(items: List<Item>, var st: RpgState, var now: Long = t0) {
        val items = items.toMutableList()
        val logs = mutableListOf<LogEntry>()
        var nextLog = 1L
        fun date(t: Long = now): LocalDate = java.time.Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
        fun snap() = Rpg.streakView(Snapshot(items.toList(), logs.toList(), true, 0, emptySet(), asOf = date()), st, true, now)
        fun hero() = Rpg.hero(snap(), st, emptySet(), true, now)
        val paid = mutableListOf<String>()
        fun process(firstTime: Boolean = false, switchOk: Boolean = true) {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now, switchOk = switchOk)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            paid += ev.map { it.id }
            st = s
        }
        fun log(id: Long, units: Double = 1.0, minutes: Int = 6, at: Long = now, kind: String = "PLUS") {
            val i = items.first { it.id == id }
            logs += LogEntry(nextLog++, id, i.moment, i.type, at, minutes, units, kind)
        }
        fun days(n: Long) { now += n * day }
        fun reload() { st = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), st)) }
        fun gameDay() = hero().clock.gameDay(now)
        fun assign() = st.stable.assign[Stable.dayKey(gameDay())]
    }

    private fun manga(id: Long = 1) = Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 0, totalChapters = 5000, addedAt = t0 - 60 * day)
    private fun game(id: Long = 2, moment: Moment = Moment.DECK) = Item(id, "Test Game $id", MediaType.GAME, moment, Status.ACTIVE, hoursPlayed = 0.0, addedAt = t0 - 60 * day)
    private fun show(id: Long = 3) = Item(id, "Test Show $id", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, addedAt = t0 - 60 * day)
    private fun hero() = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 3 * day, seed = 4242L, gold = 0)
    private fun sim(vararg items: Item) = Sim(items.toList(), hero()).also { it.process(firstTime = true); it.process() }

    // ------------------------------------------------------------------ switch-over

    @Test fun switchOver_startsTomorrowAndNextWeek_todayStaysOnTheOldRecord() {
        val s = sim(manga(), game())
        assertEquals("2026-12-01", s.st.stable.questsFrom)
        assertEquals("2026-12-07", s.st.stable.raidsFrom)
        assertNotNull(s.st.stable.quests["2026-11-30"])
        assertNull(s.st.stable.assign["2026-11-30"])
        // Set once: later rounds never move it.
        s.days(3); s.process()
        assertEquals("2026-12-01", s.st.stable.questsFrom)
    }

    @Test fun withoutSafetyCopy_noSwitch_andTheFileHasNoNewKeys() {
        val s = Sim(listOf(manga()), hero()).also { it.process(firstTime = true, switchOk = false); it.process(switchOk = false) }
        s.days(2); s.process(switchOk = false)
        assertEquals("", s.st.stable.questsFrom)
        assertTrue(s.st.stable.assign.isEmpty())
        val text = json.encodeToString(RpgState.serializer(), s.st)
        listOf("assign", "raids", "questsFrom", "raidsFrom", "goals", "foldedIds").forEach { assertFalse(it, text.contains("\"$it\"")) }
    }

    @Test fun oldDaysKeepTheirExactRecordAndIds() {
        val s = sim(manga(), game())
        val before = s.st.stable.quests["2026-11-30"]
        s.days(1); s.process()
        assertEquals(before, s.st.stable.quests["2026-11-30"])
        assertNull("no old record for a new day", s.st.stable.quests["2026-12-01"])
        assertNotNull(s.st.stable.assign["2026-12-01"])
    }

    // ------------------------------------------------------------------ saved days

    @Test fun newDay_oneSlotPerHobby_noVariety_writtenOnce() {
        val s = sim(manga(), game(), show())
        s.days(1); s.process()
        val a = s.assign()!!
        assertEquals(3, a.slots.size)
        assertEquals(a.slots.map { it.moment }.distinct().size, a.slots.size)
        assertTrue(a.slots.none { it.key == "two" || it.key == "hour" })
        // A later hobby change (a new title, a title set aside) never rewrites the saved day.
        s.items.replaceAll { if (it.id == 3L) it.copy(status = Status.ON_HOLD) else it }
        s.items += game(9, Moment.BIG_SCREEN)
        s.process()
        assertEquals(a, s.assign())
        s.reload(); assertEquals(a, s.assign())
    }

    @Test fun favouritePickedFirst_andChangingItLaterKeepsTheDay() {
        val s = sim(manga(), game(), show(), game(4, Moment.BIG_SCREEN))
        s.st = Stable.withFavourite(s.st, Moment.BIG_SCREEN, s.now)
        s.days(1); s.process()
        assertTrue(s.assign()!!.slots.any { it.moment == "BIG_SCREEN" })
        val a = s.assign()
        s.st = Stable.withFavourite(s.st, Moment.CAR, s.now); s.process()
        assertEquals(a, s.assign())
    }

    @Test fun oneHobbyDay_oneQuest_paysTodaysPayOnce_bonusStillNeedsThree() {
        val s = sim(manga())
        s.days(1); s.process()
        assertEquals(listOf("manga"), s.assign()!!.slots.map { it.key })
        val gold = s.st.gold
        repeat(3) { s.log(1) }; s.process(); s.process()
        // D182: the all-quests bonus needs three quests until the numbers card (never cheaper than today).
        // (P5-03a: the same switch-over round activates first wins from 2026-12-01, so that day's first win is paid too;
        // these checks are about quest rewards.)
        assertEquals(listOf("quest:2026-12-01:manga"), s.paid.filter { it.contains("2026-12-01") && !DayWins.isWin(it) })
        // D291: today is a sized day; its one (normal) quest pays 30.
        assertEquals(listOf("first:2026-12-01"), s.paid.filter { DayWins.isWin(it) })
        assertEquals(gold + 30 + s.st.ledger.entries.filter { it.ref == "first:2026-12-01" }.sumOf { it.d.gold }, s.st.gold)
        assertFalse(s.hero().questBonusOpen)
    }

    @Test fun threeHobbyDay_bonusPaysOnce() {
        val s = sim(manga(), game(), show())
        s.days(1); s.process()
        // D291: sized day without history: normal = today's size, easy below it, hard 1.25x (4 ch / 75 min / 2 ep).
        repeat(5) { s.log(1) }; s.log(2, minutes = 90); s.log(3, minutes = 24); s.log(3, minutes = 24); s.process(); s.process()
        assertEquals(1, s.paid.count { it == "questall:2026-12-01" })
        assertEquals(4, s.paid.count { it.contains("2026-12-01") && !DayWins.isWin(it) })
        assertEquals("P5-03a: plus that day's first win and both combos", 3, s.paid.count { it.contains("2026-12-01") && DayWins.isWin(it) })
    }

    @Test fun emptyDay_noQuests_noClaims() {
        val s = sim(manga())
        s.items.replaceAll { it.copy(status = Status.ON_HOLD) }
        s.days(1); s.process()
        assertTrue(s.assign()!!.slots.isEmpty())
        assertTrue(s.hero().quests.isEmpty())
        assertTrue(s.st.claimed.none { it.contains("2026-12-01") })
    }

    @Test fun oneSessionNeverFinishesTwoPayingQuests() {
        val s = sim(manga(), game())
        s.days(1); s.process()
        s.log(2, units = 1.0, minutes = 600); s.process()
        assertEquals(listOf("quest:2026-12-01:deck"), s.paid.filter { it.startsWith("quest:2026-12-01") })
    }

    @Test fun lateLog_countsForItsOwnGameDay_once() {
        val s = sim(manga())
        s.days(1); s.process()            // Tue 12:00, Tue assigned
        s.days(1); s.process()            // Wed 12:00
        // Logged Wed 03:59 = game day Tuesday (D33), arriving late.
        val at = s.now - 8 * hour - 60_000
        repeat(3) { s.log(1, at = at) }
        s.process(); s.process()
        assertEquals(1, s.paid.count { it == "quest:2026-12-01:manga" })
        assertEquals(0, s.paid.count { it == "quest:2026-12-02:manga" })
        // 04:01 the same morning counts for Wednesday.
        repeat(3) { s.log(1, at = at + 2 * 60_000) }
        s.process()
        assertEquals(1, s.paid.count { it == "quest:2026-12-02:manga" })
    }

    // ------------------------------------------------------------------ replace / skip

    @Test fun replace_oncePerSlot_countsOnlyLaterLogs_replacedNeverPays_noGoldChange() {
        val s = sim(manga(), game(), show(), game(4, Moment.BIG_SCREEN))
        s.days(1); s.process()
        val a = s.assign()!!
        val key = a.slots.first().key
        s.log(a.slots.first().let { sl -> s.items.first { it.moment.name == sl.moment }.id }, units = 1.0, minutes = 10)
        val gold = s.st.gold
        val today = s.gameDay()
        val active = s.items.filter { it.status == Status.ACTIVE }.map { it.moment }.toSet()
        val n = QuestBook.replace(s.st.stable, today, key, active, emptySet(), s.now)!!
        s.st = s.st.copy(stable = n)
        assertEquals(gold, s.st.gold)
        val b = s.assign()!!
        val swap = b.slots.last()
        assertTrue(swap.swap); assertEquals(s.now, swap.since)
        assertEquals(QuestBook.REPLACED, b.slots.first { it.key == key }.state)
        // Not rerollable, and the replaced slot can't be replaced again.
        assertNull(QuestBook.replace(n, today, swap.key, active, emptySet(), s.now))
        assertNull(QuestBook.replace(n, today, key, active, emptySet(), s.now))
        // Finish the replaced quest's work: it never pays.
        val replacedItem = s.items.first { it.moment.name == a.slots.first().moment }.id
        repeat(10) { s.log(replacedItem, units = 1.0, minutes = 60) }
        s.process()
        assertFalse(s.paid.contains("quest:$today:$key"))
        assertFalse(s.hero().quests.any { it.key == key })
    }

    @Test fun doneSlotIsLocked_skipHidesWithoutPenalty_andTheBonusIsOutOfReach() {
        val s = sim(manga(), game())
        s.days(1); s.process()
        val today = s.gameDay()
        val keys = s.assign()!!.slots.map { it.key }
        val mangaKey = keys.first { it.startsWith("manga") }
        repeat(5) { s.log(1) }; s.process()
        assertNull(QuestBook.skip(s.st.stable, today, mangaKey, setOf(mangaKey)))
        assertNull(QuestBook.replace(s.st.stable, today, mangaKey, setOf(Moment.QUICK, Moment.DECK), setOf(mangaKey), s.now))
        val other = keys.first { it != mangaKey }
        val gold = s.st.gold; val xp = s.hero().xp; val hp = s.hero().hp
        s.st = s.st.copy(stable = QuestBook.skip(s.st.stable, today, other, setOf(mangaKey))!!)
        assertEquals(gold, s.st.gold); assertEquals(xp, s.hero().xp); assertEquals(hp, s.hero().hp)
        assertFalse(s.hero().questBonusOpen)
        s.log(2, minutes = 120); s.process()
        assertFalse(s.paid.contains("quest:$today:$other"))
        assertFalse(s.paid.contains("questall:$today"))
    }

    @Test fun paidQuest_staysLockedAfterItsLogsAreUndone() {
        val s = sim(manga(), game(), show())
        s.days(1); s.process()
        val today = s.gameDay()
        repeat(3) { s.log(1) }; s.process()
        assertTrue(s.paid.contains("quest:$today:manga"))
        s.logs.removeAll { it.itemId == 1L }                  // undone
        s.process()
        assertFalse(s.hero().quests.first { it.key == "manga" }.canReplace)
        val locked = QuestBook.lockedKeys(today, emptySet(), s.st.claimed)
        assertNull(QuestBook.replace(s.st.stable, today, "manga", setOf(Moment.QUICK, Moment.DECK, Moment.BEDTIME), locked, s.now))
        assertNull(QuestBook.skip(s.st.stable, today, "manga", locked))
    }

    @Test fun switchingRound_stillJudgesLastWeeksRaid() {
        val s = Sim(listOf(manga(), game(), show()), hero().copy(startedAt = t0 - 10 * day)).also { it.process(firstTime = true, switchOk = false) }
        val at = t0 - 5 * day                                  // week of 2026-11-23, arriving before the update's first round
        s.log(1, minutes = 200, at = at); s.log(2, minutes = 200, at = at); s.log(3, minutes = 200, at = at)
        s.process(switchOk = true)
        assertTrue(s.paid.contains("raid:2026-11-23"))
        assertTrue(QuestBook.switched(s.st.stable))
    }

    @Test fun switchOver_clockSetBack_neverLandsOnASettledDayOrWeek() {
        val s = Sim(listOf(manga()), hero()).also { it.process(firstTime = true, switchOk = false) }
        s.days(5); s.process(switchOk = false)                 // Saturday 2026-12-05 settled
        s.now = t0                                             // clock set back to Monday
        s.process(switchOk = true)
        assertEquals("2026-12-06", s.st.stable.questsFrom)
        assertEquals("2026-12-07", s.st.stable.raidsFrom)
    }

    @Test fun thirtyFiveOpenDays_withATwoQuest_switchOver_thenAZoneChange_nothingRepaidNothingRewritten() {
        val s = Sim(listOf(manga(), game(), show()), hero().copy(startedAt = t0 - 40 * day), now = t0 - 36 * day).also { it.process(firstTime = true, switchOk = false) }
        repeat(36) { s.days(1); repeat(5) { s.log(1) }; s.log(2, minutes = 70); s.log(3, minutes = 24); s.process(switchOk = false) }
        assertTrue("a day with the old two-hobby quest exists", s.st.stable.quests.values.any { "two" in it })
        val oldQuests = s.st.stable.quests
        s.process(switchOk = true)
        val from = s.st.stable.questsFrom
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
        s.days(2); repeat(5) { s.log(1) }; s.process(); s.process()
        oldQuests.filterKeys { it < from && it in s.st.stable.quests }.forEach { (k, v) -> assertEquals(k, v, s.st.stable.quests[k]) }
        assertEquals("no reward id paid twice", s.paid.size, s.paid.toSet().size)
        assertTrue(Ledger.audit(s.st).overPaid.isEmpty())
    }

    // ------------------------------------------------------------------ closed days

    @Test fun olderBackupRestore_dayWithClaimsButNoRecord_isRebuiltAndClosed() {
        val s = sim(manga(), game(), show())
        s.days(1)
        // A restored older hero: the day has no record, but claims came back (joined online) for two other keys.
        s.st = s.st.copy(claimed = s.st.claimed + "quest:2026-12-01:deck" + "quest:2026-12-01:episode" + "quest:2026-12-01:big")
        s.process()
        val a = s.st.stable.assign["2026-12-01"]!!
        assertTrue(a.closed)
        repeat(10) { s.log(1) }; s.process()
        assertTrue(s.paid.none { it.contains("2026-12-01") && !DayWins.isWin(it) })
        assertEquals("only the first win activated by the switch-over (one hobby: no combo)", listOf("first:2026-12-01"), s.paid.filter { DayWins.isWin(it) })
    }

    @Test fun unknownSavedKey_closesTheDay() {
        val a = DayAssign(slots = listOf(QuestSlot("future-kind", target = 1.0, moment = "QUICK"), QuestSlot("manga", target = 3.0, moment = "QUICK")))
        assertTrue(QuestBook.closed(a))
        val logs = (1..5).map { LogEntry(it.toLong(), 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS") }
        assertTrue(QuestBook.events(LocalDate.of(2026, 11, 30), a, logs, { LocalDate.of(2026, 11, 30) }) { it }.isEmpty())
    }

    // ------------------------------------------------------------------ raid (D179)

    @Test fun raid_oneHobbyWeekClears_switchWeekKeepsTheOldRule() {
        val s = sim(manga())
        assertEquals(3, s.hero().raid.targetMoments)        // switch-over week: old rule
        s.days(7); s.process()                               // Monday 2026-12-07
        val w = s.st.stable.raids["2026-12-07"]!!
        // D291 / ChatGPT F01: the first sized week with no hobby time in the 4 weeks before = the 3-hour floor.
        assertEquals(1, w.moments); assertEquals(180, w.minutes)
        s.log(1, minutes = 361); s.process()
        assertTrue(s.paid.contains("raid:2026-12-07"))
        // A second hobby later that week never changes the saved targets.
        s.items += game(); s.process()
        assertEquals(w, s.st.stable.raids["2026-12-07"])
    }

    @Test fun raid_atMostThreeHobbies() {
        val s = sim(manga(), game(), show(), game(4, Moment.BIG_SCREEN))
        s.days(7); s.process()
        assertEquals(3, s.st.stable.raids["2026-12-07"]!!.moments)
    }

    @Test fun raid_weekBeforeTheSwitchWeekIsNeverJudgedAgain() {
        val s = Sim(listOf(manga(), game(), show()), hero().copy(startedAt = t0 - 10 * day)).also { it.process(firstTime = true); it.process() }
        // Late logs for the week before the switch-over week (Mon 2026-11-23) that would clear its old raid.
        val at = t0 - 5 * day
        s.log(1, minutes = 200, at = at); s.log(2, minutes = 200, at = at); s.log(3, minutes = 200, at = at)
        s.process()
        assertFalse(s.paid.contains("raid:2026-11-23"))
    }

    // ------------------------------------------------------------------ goals (D180)

    @Test fun goals_progressOnlyFromVersionStart_loweringRestarts_customPaysNothing() {
        val s = sim(manga())
        repeat(5) { s.log(1) }                                   // history before the goal: never counts
        val g = GoalBook.create(GoalBook.AMOUNT, "", s.items[0], null, 10.0, GoalBook.ONCE, null, s.now + 1, emptyList())!!
        assertTrue(g.id.matches(Regex("goal_[0-9a-f]{32}")))
        s.st = s.st.copy(stable = s.st.stable.copy(goals = listOf(g)))
        s.now += 2
        repeat(4) { s.log(1) }; s.process()
        assertEquals(4.0, s.hero().goalProgress[g.id]!!.first, 0.0)
        // Raising keeps the progress; lowering restarts the count.
        val up = GoalBook.edit(g, 12.0, s.now)!!
        assertEquals(g.vfrom, up.vfrom)
        val down = GoalBook.edit(up, 3.0, s.now + 1)!!
        assertEquals(s.now + 1, down.vfrom)
        s.st = s.st.copy(stable = s.st.stable.copy(goals = listOf(down))); s.now += 5
        s.process()
        assertEquals(0.0, s.hero().goalProgress[g.id]!!.first, 0.0)
        repeat(3) { s.log(1) }; s.process()
        val done = s.st.stable.goals.first()
        assertEquals(GoalBook.DONE, done.state)
        assertNull("a done goal can't be edited", GoalBook.edit(done, 50.0, s.now))
        assertTrue("goals pay nothing yet (numbers card)", s.paid.none { it.startsWith("goal") })
        // Custom: ticked by hand, pays nothing.
        val c = GoalBook.create(GoalBook.CUSTOM, "Read in the park", null, null, 0.0, GoalBook.ONCE, null, s.now, emptyList())!!
        assertEquals(GoalBook.DONE, GoalBook.tick(c, s.now)!!.state)
    }

    @Test fun goals_deletedTitleSkipsOpenGoals_doneStaysDone_pauseAndSkipCostNothing() {
        val s = sim(manga(), game())
        val open = GoalBook.create(GoalBook.FINISH, "", s.items[1], null, 0.0, GoalBook.ONCE, null, s.now, emptyList())!!
        val done = GoalBook.create(GoalBook.TIME, "", s.items[1], null, 30.0, GoalBook.ONCE, null, s.now, emptyList())!!.copy(state = GoalBook.DONE, doneAt = s.now)
        s.st = s.st.copy(stable = s.st.stable.copy(goals = listOf(open, done)))
        val gold = s.st.gold
        s.st = GoalBook.update(s.st, open.id, GoalBook::pause)!!
        assertEquals(gold, s.st.gold)
        s.items.removeAll { it.id == 2L }; s.process()
        assertEquals(GoalBook.SKIPPED, s.st.stable.goals.first { it.id == open.id }.state)
        assertEquals(GoalBook.DONE, s.st.stable.goals.first { it.id == done.id }.state)
        assertEquals(open.id, s.st.stable.goals.first().id)  // never re-keyed
    }

    @Test fun goals_noPrayerOrFitness_andWeeklyOnlyForTime() {
        val now = t0
        assertNull(GoalBook.create(GoalBook.TIME, "", null, null, 60.0, GoalBook.ONCE, null, now, emptyList()))
        assertNull(GoalBook.create(GoalBook.AMOUNT, "", manga(), null, 5.0, GoalBook.WEEK, null, now, emptyList()))
        assertNotNull(GoalBook.create(GoalBook.TIME, "", null, Moment.DECK, 60.0, GoalBook.WEEK, null, now, emptyList()))
        assertTrue(Moment.entries.filter { it !in QuestBook.KEYS }.all { m -> GoalBook.create(GoalBook.TIME, "", null, m, 60.0, GoalBook.ONCE, null, now, emptyList()) == null })
    }

    // ------------------------------------------------------------------ save round trip

    @Test fun newFields_roundTripExactly() {
        val s = sim(manga(), game())
        s.days(8); s.process()
        s.st = s.st.copy(stable = s.st.stable.copy(goals = listOf(GoalBook.create(GoalBook.CUSTOM, "x", null, null, 0.0, GoalBook.ONCE, "2026-12-31", s.now, emptyList())!!)))
        val before = s.st
        s.reload()
        assertEquals(before, s.st)
    }

    // ------------------------------------------------------------------ folded ledger id set (audit item 7)

    private fun entry(seq: Long, ref: String, cls: String = Ledger.QUEST, link: String? = null) =
        LedgerEntry(seq, ref, cls, seq, Bal(gold = if (cls == Ledger.CORRECTION) -25 else 25, earned = if (cls == Ledger.CORRECTION) -25 else 25), link = link)

    private fun ledgerState(entries: List<LedgerEntry>): RpgState {
        val bal = entries.fold(Bal()) { a, e -> a + e.d }
        return RpgState(gold = bal.gold, goldEarned = bal.earned, claimed = entries.filter { it.link == null }.map { it.ref }.toSet(),
            ledger = RewardLedger(version = Ledger.VERSION, seq = entries.size.toLong(), cp = LedgerCheckpoint(at = 0, why = "update"), entries = entries))
    }

    @Test fun foldedPayment_paidAgainAfterTheFold_isCaught() {
        val first = (1..Ledger.FOLD_AT + 1).map { entry(it.toLong(), "quest:2026-01-01:k$it") }
        var st = Ledger.fold(ledgerState(first))
        assertEquals(Ledger.FOLD_N, st.ledger.cp!!.foldedIds.size)
        assertTrue(Ledger.audit(st).overPaid.isEmpty())
        // The first (folded) id paid a second time.
        st = Ledger.post(st, "quest:2026-01-01:k1", Ledger.QUEST, 1, Bal(gold = 25, earned = 25))
        assertEquals(listOf("quest:2026-01-01:k1"), Ledger.audit(st).overPaid)
    }

    @Test fun correctionOfAFoldedPayment_netsAgainstIt() {
        val first = (1..Ledger.FOLD_AT + 1).map { entry(it.toLong(), "quest:2026-01-01:k$it") }
        var st = Ledger.fold(ledgerState(first))
        st = Ledger.post(st, "fix:k1", Ledger.CORRECTION, 1, Bal(gold = -25, earned = -25), link = "quest:2026-01-01:k1")
        assertTrue(Ledger.audit(st).overPaid.isEmpty())
        // Paid again after its correction: once net, fine.
        st = Ledger.post(st, "quest:2026-01-01:k1", Ledger.QUEST, 1, Bal(gold = 25, earned = 25))
        assertTrue(Ledger.audit(st).overPaid.isEmpty())
    }

    @Test fun foldIds_paymentCorrectedInsideTheBatchLeavesTheSet() {
        val set = Ledger.foldIds(emptyList(), listOf(entry(1, "a"), entry(2, "fix:a", Ledger.CORRECTION, link = "a"), entry(3, "b")))
        assertEquals(listOf(Ledger.idHash("b")), set)
        assertEquals(emptyList<String>(), Ledger.foldIds(set, listOf(entry(4, "fix:b", Ledger.CORRECTION, link = "b"))))
    }

    // ------------------------------------------------------------------ ChatGPT closeout (8.5): F01-F05, failing first

    @Test fun f01_clockSetBackAfterPruning_neverRecreatesASkippedDay() {
        val s = sim(manga(), game(), show())
        s.days(1); s.process()
        val d1 = s.gameDay()
        s.st = s.st.copy(stable = QuestBook.skip(s.st.stable, d1, "episode", emptySet())!!)
        s.log(3); s.process()
        assertFalse(s.paid.contains("quest:$d1:episode"))
        s.days(40); s.process()
        assertNull("pruned after the 35-day window", s.st.stable.assign[Stable.dayKey(d1)])
        // The clock goes back 10 days: the skipped day is inside the window again.
        s.now -= 10 * day; s.process()
        assertFalse("a skipped quest never pays", s.paid.contains("quest:$d1:episode"))
        assertFalse(s.paid.contains("questall:$d1"))
        assertNull(s.st.stable.assign[Stable.dayKey(d1)])
    }

    @Test fun f01_clockSetBackAfterPruning_neverRewritesAnUnpaidRaidWeek() {
        val s = sim(manga())
        s.days(7); s.process()
        val w = "2026-12-07"
        assertEquals(1, s.st.stable.raids[w]!!.moments)
        s.items += game(); s.items += show()
        s.days(50); s.process()
        assertNull("pruned after 6 weeks", s.st.stable.raids[w])
        s.now -= 20 * day; s.process()
        val back = s.st.stable.raids[w]
        assertTrue("an unpaid week is never re-planned with today's hobbies", back == null || back.moments == 1)
    }

    @Test fun f02_joinedClaims_dayStillPaysAtMostThreeQuests() {
        val s = sim(manga(), game(), show())
        s.days(1); s.process()
        val d = s.gameDay()
        assertTrue(s.assign()!!.slots.none { it.key in setOf("big", "listen", "kobo") })
        // Claims joined from elsewhere for three other quests of the same day: the day's 3 quests are already paid.
        s.st = s.st.copy(claimed = s.st.claimed + "quest:$d:big" + "quest:$d:listen" + "quest:$d:kobo")
        repeat(3) { s.log(1) }; s.log(3); s.log(2, minutes = 120); s.process()
        assertTrue(s.paid.none { it.startsWith("quest:$d:") || it == "questall:$d" })
        // Two joined claims leave room for exactly one more.
        val t = sim(manga(), game(), show())
        t.days(1); t.process()
        val e = t.gameDay()
        t.st = t.st.copy(claimed = t.st.claimed + "quest:$e:big" + "quest:$e:listen")
        repeat(3) { t.log(1) }; t.log(3); t.log(2, minutes = 120); t.process()
        assertEquals(1, t.paid.count { it.startsWith("quest:$e:") })
        assertFalse(t.paid.contains("questall:$e"))
    }

    @Test fun f03_staleSnapshot_neverSkipsAGoalMadeAfterTheRead() {
        val s = sim(manga())
        val readAt = s.now
        val stale = s.snap().copy(readAt = readAt)            // read before the new title and its goal existed
        s.now += 5_000
        s.items += game(9)
        val g = GoalBook.create(GoalBook.FINISH, "", s.items.last(), null, 0.0, GoalBook.ONCE, null, s.now, emptyList())!!
        s.st = s.st.copy(stable = s.st.stable.copy(goals = listOf(g)))
        val h = Rpg.hero(stale, s.st, emptySet(), true, s.now)
        assertEquals(GoalBook.ACTIVE, h.state.stable.goals.single().state)
        // A read made after the goal still skips it when its title is really gone.
        val fresh = s.snap().copy(items = s.items.filter { it.id != 9L }, readAt = s.now + 1)
        assertEquals(GoalBook.SKIPPED, Rpg.hero(fresh, s.st, emptySet(), true, s.now + 1).state.stable.goals.single().state)
    }

    @Test fun f05_doublePaymentFolded_keepsItsCount_correctionAndRepayAreJudgedRight() {
        val k1 = "quest:2026-01-01:k1"
        val first = listOf(entry(1, k1), entry(2, k1)) + (3..Ledger.FOLD_AT + 1).map { entry(it.toLong(), "quest:2026-01-01:k$it") }
        var st = Ledger.fold(ledgerState(first))
        assertTrue(st.ledger.cp!!.foldedIds.contains(Ledger.idHash(k1) + ":2"))
        // One correction leaves it paid once net: fine.
        st = Ledger.post(st, "fix:k1", Ledger.CORRECTION, 1, Bal(gold = -25, earned = -25), link = k1)
        assertTrue(Ledger.audit(st).overPaid.isEmpty())
        // Paid again: twice net, caught.
        st = Ledger.post(st, k1, Ledger.QUEST, 1, Bal(gold = 25, earned = 25))
        assertEquals(listOf(k1), Ledger.audit(st).overPaid)
    }

    @Test fun f05_repeatedFolds_keepExceptionalCounts() {
        val k1 = "quest:2026-01-01:k1"
        val first = listOf(entry(1, k1), entry(2, k1)) + (3..Ledger.FOLD_AT + 1).map { entry(it.toLong(), "quest:2026-01-01:k$it") }
        var st = Ledger.fold(ledgerState(first))
        val more = (1..Ledger.FOLD_N).map { entry(10_000L + it, "quest:2026-02-01:m$it") }
        st = st.copy(ledger = st.ledger.copy(entries = st.ledger.entries + more), gold = st.gold + 25 * more.size, goldEarned = st.goldEarned + 25 * more.size)
        st = Ledger.fold(st)
        assertTrue(st.ledger.cp!!.foldedIds.contains(Ledger.idHash(k1) + ":2"))
        assertTrue(st.ledger.cp!!.foldedIds.contains(Ledger.idHash("quest:2026-01-01:k${Ledger.FOLD_N + 1}")))
    }

    @Test fun f05_foldedPaymentWithALostClaim_isNeverPaidAgain_butACorrectedOneCanBeReEarned() {
        val k1 = "quest:2026-01-01:k1"
        val first = (1..Ledger.FOLD_AT + 1).map { entry(it.toLong(), "quest:2026-01-01:k$it") }
        val folded = Ledger.fold(ledgerState(first))
        val lost = folded.copy(claimed = folded.claimed - k1)
        val ev = listOf(RpgEvent(k1, "quest", 25, 0, "daily", "Quest done"))
        val p = RewardRound.pay(lost, ev, 99, false) { _, _ -> null }
        assertEquals(lost.gold, p.state.gold)
        assertTrue(k1 in p.state.claimed)
        assertTrue(p.state.ledger.issues.contains("unclaimed:$k1"))
        // Corrected (taken back, claim gone): earning it again is legitimate.
        val fixed = Ledger.post(lost, "fix:k1", Ledger.CORRECTION, 1, Bal(gold = -25, earned = -25), link = k1).let { it.copy(gold = it.gold - 25, goldEarned = it.goldEarned - 25) }
        val q = RewardRound.pay(fixed, ev, 99, false) { _, _ -> null }
        assertEquals(fixed.gold + 25, q.state.gold)
    }

    @Test fun n1_clockSetFarForwardThenCorrected_onlyTheDroppedDaysStayClosed() {
        val s = sim(manga(), game(), show())
        s.days(1); s.process()
        val real = s.now
        s.now += 400 * day; s.process()                     // the clock jumps a year ahead for one round
        s.now = real + day; s.process()                      // corrected: the next real day
        val d = s.gameDay()
        assertNotNull("the next day is planned again", s.assign())
        repeat(5) { s.log(1) }; s.log(3); s.log(3); s.log(2, minutes = 120); s.process()
        assertEquals(3, s.paid.count { it.startsWith("quest:$d:") })
        assertTrue(s.paid.contains("questall:$d"))
        // The first raid week after the switch-over is still planned and judged.
        s.now = real + 6 * day; s.process()
        assertNotNull(s.st.stable.raids["2026-12-07"])
    }

    @Test fun f01_clockSetBack_neverReplansAnOldRuleDayDroppedFromTheWindow() {
        val s = sim(manga())
        val old = Stable.dayKey(s.gameDay())
        val before = s.st.stable.quests[old]!!
        repeat(36) { s.days(1); s.process() }
        assertNull(s.st.stable.quests[old])
        s.items += game(); s.items += show()
        s.now -= 20 * day; s.process()
        val back = s.st.stable.quests[old]
        assertTrue("a dropped old-rule day is never planned again with today's hobbies", back == null || back == before)
    }
}
