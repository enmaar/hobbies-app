package com.hobbies.tracker.data

import com.hobbies.tracker.rpg.CompletionRecord
import com.hobbies.tracker.rpg.GoalBook
import com.hobbies.tracker.rpg.PersonalGoal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** P6-10 (design §6 AC 1-5, D266-D268): the derived year in review. */
class YearReviewTest {
    private val utc = ZoneOffset.UTC
    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0, zone: ZoneId = utc) = LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()
    private val calendar: (Long) -> LocalDate = { java.time.Instant.ofEpochMilli(it).atZone(utc).toLocalDate() }
    /** The game day: 04:00 to 04:00 (like DayClock). */
    private val gameDay: (Long) -> LocalDate = { java.time.Instant.ofEpochMilli(it).atZone(utc).minusHours(4).toLocalDate() }
    private val far = Long.MAX_VALUE
    private fun item(id: Long, title: String = "T$id", added: Long = 0, finished: Long? = null, rating: Int? = null, note: String? = null, fav: Boolean? = null) =
        Item(id, title, MediaType.MANGA, Moment.QUICK, if (finished != null) Status.FINISHED else Status.ACTIVE, addedAt = added, finishedAt = finished, rating = rating, note = note, favorite = fav)
    private fun log(id: Long, t: Long, min: Int, kind: String = ProgressRules.KIND_PLUS, item: Long = 1, moment: Moment = Moment.QUICK) =
        LogEntry(id, item, moment, MediaType.MANGA, t, min, if (kind == ProgressRules.KIND_FINISH) 0.0 else 1.0, kind)

    @Test fun leapYearHas366DaysAndCountsTheTwentyNinth() {
        val r = YearReview.of(2024, listOf(item(1)), listOf(log(1, at(2024, 2, 29), 30)), far, LocalDate.of(2025, 1, 5), calendar)
        assertEquals(366, r.days)
        assertEquals(366, r.daysSoFar)
        assertEquals(30, r.months[1].total)
        assertEquals(365, YearReview.of(2025, emptyList(), emptyList(), far, LocalDate.of(2026, 1, 5), calendar).days)
    }

    @Test fun yearBoundaryFollowsTheGameDayAndTheZone() {
        val t = at(2026, 1, 1, 1, 30) // 01:30 on 1 January: still 31 December's game day
        val logs = listOf(log(1, t, 20))
        assertEquals(20, YearReview.of(2025, listOf(item(1)), logs, far, LocalDate.of(2026, 2, 1), gameDay).total)
        assertEquals(0, YearReview.of(2026, listOf(item(1)), logs, far, LocalDate.of(2026, 2, 1), gameDay).total)
        // The same moment in two zones: 23:30 UTC on 31 Dec is already 1 January in Auckland.
        val u = at(2025, 12, 31, 23, 30)
        val akl = ZoneId.of("Pacific/Auckland")
        val inAkl: (Long) -> LocalDate = { java.time.Instant.ofEpochMilli(it).atZone(akl).toLocalDate() }
        assertEquals(15, YearReview.of(2025, listOf(item(1)), listOf(log(1, u, 15)), far, LocalDate.of(2026, 3, 1), calendar).total)
        assertEquals(15, YearReview.of(2026, listOf(item(1)), listOf(log(1, u, 15)), far, LocalDate.of(2026, 3, 1), inAkl).total)
    }

    @Test fun futureLogsWaitAndTotalsEqualTheRecords() {
        val now = at(2026, 6, 1)
        val logs = listOf(
            log(1, at(2026, 1, 3), 10), log(2, at(2026, 3, 4), 40, ProgressRules.KIND_TIMER), log(3, at(2026, 3, 5), 25, ProgressRules.KIND_SYNC),
            log(4, at(2026, 5, 31), 5), log(5, at(2026, 9, 9), 999), // later than now: not counted yet
        )
        val r = YearReview.of(2026, listOf(item(1)), logs, now, LocalDate.of(2026, 6, 1), calendar)
        assertEquals(1, r.future)
        assertEquals(4, r.logs)
        assertEquals(65, r.measured)
        assertEquals(15, r.estimated)
        assertEquals(80, r.total)
        assertEquals(r.total, r.months.sumOf { it.total })
        assertEquals(logs.filter { it.at <= now }.sumOf { it.minutes }, r.total)
        assertEquals(152, r.daysSoFar)
        assertEquals(4, r.activeDays)
        assertEquals(2, r.longestRun)
        assertEquals(3, r.bestMonth?.monthValue)
    }

    @Test fun firstFinishesReplaysAndImportedAreApart() {
        val items = listOf(
            item(1, "Again", added = at(2025, 1, 1), finished = at(2026, 8, 1)),
            item(2, "Typed in", added = at(2026, 2, 2), finished = at(2026, 2, 2), rating = 5),
            item(3, "Web only", added = at(2026, 1, 1), finished = at(2026, 4, 4), rating = 4),
        )
        val logs = listOf(
            log(1, at(2025, 11, 1), 0, ProgressRules.KIND_FINISH, item = 1), // first finish last year
            log(2, at(2026, 8, 1), 0, ProgressRules.KIND_FINISH, item = 1),  // finished again this year: a replay
        )
        val r = YearReview.of(2026, items, logs, far, LocalDate.of(2026, 12, 31), calendar)
        assertEquals(listOf(3L), r.firsts.map { it.itemId })
        assertEquals(listOf(1L), r.replays.map { it.itemId })
        assertEquals(listOf(2L), r.imported.map { it.itemId })
        assertEquals(listOf(3L), r.favourites.map { it.itemId }) // a typed-in title is no favourite of this year
        assertEquals(1, YearReview.of(2025, items, logs, far, LocalDate.of(2026, 12, 31), calendar).firsts.size)
        // A finish log within a minute of the title's finish is the same finish (never counted twice).
        val one = YearReview.finishes(2026, listOf(item(4, added = 0, finished = at(2026, 5, 5, 12, 0))), listOf(log(9, at(2026, 5, 5, 12, 0) - 20_000, 0, ProgressRules.KIND_FINISH, item = 4)), far, calendar)
        assertEquals(1, one.size)
    }

    @Test fun emptyYearIsFriendly() {
        val r = YearReview.of(2026, emptyList(), emptyList(), far, LocalDate.of(2026, 12, 15), calendar)
        assertTrue(r.empty)
        assertEquals(12, r.months.size)
        assertEquals(0, r.total)
        assertEquals(null, r.bestMonth)
        val tale = YearReview.adventure(r.months[0])
        assertTrue(tale.lines.isNotEmpty())
        assertTrue(YearReview.shareText(r, YearReview.Part.entries.toSet()).startsWith("My hobby year 2026"))
    }

    @Test fun shareTextHoldsOnlyWhatIsSwitchedOn() {
        val items = listOf(item(1, "Starlit Title", added = at(2026, 1, 1), finished = at(2026, 3, 3), rating = 5, note = "my private thought"))
        val logs = listOf(log(1, at(2026, 2, 2), 30), log(2, at(2026, 3, 3), 0, ProgressRules.KIND_FINISH))
        val r = YearReview.of(2026, items, logs, far, LocalDate.of(2026, 12, 31), calendar)
        val notes = mapOf(1L to "my private thought")
        val def = YearReview.shareText(r, YearReview.Part.entries.filter { it.default }.toSet(), notes)
        assertTrue(def.contains("Starlit Title"))
        assertFalse(def.contains("private thought"))
        assertFalse(Regex("""\b\d{7,}\b""").containsMatchIn(def))
        assertTrue(YearReview.shareText(r, setOf(YearReview.Part.NOTES), notes).contains("my private thought"))
        val totalsOnly = YearReview.shareText(r, setOf(YearReview.Part.TOTALS), notes)
        assertFalse(totalsOnly.contains("Starlit"))
        assertEquals("My hobby year 2026", YearReview.shareText(r, emptySet(), notes))
    }

    @Test fun noTimeSavedClaimsAndTalesHoldNoTitles() {
        val (items, logs) = YearReview.Demo.build(2025, utc, far)
        val r = YearReview.of(2025, items, logs, far, LocalDate.of(2026, 1, 10), calendar)
        val texts = r.months.flatMap { m -> YearReview.adventure(m).let { listOf(it.title) + it.lines } } + YearReview.shareText(r, YearReview.Part.entries.toSet())
        texts.forEach { assertFalse(it, it.lowercase().contains("saved")) }
        r.months.forEach { m -> YearReview.adventure(m).lines.forEach { l -> items.forEach { i -> assertFalse(l, l.contains(i.title)) } } }
        // The same month always gives the same tale.
        assertEquals(YearReview.adventure(r.months[5]), YearReview.adventure(r.months[5]))
    }

    @Test fun demoYearIsDeterministicAndHasEveryKind() {
        val now = at(2026, 12, 15)
        val a = YearReview.Demo.build(2026, utc, now)
        val b = YearReview.Demo.build(2026, utc, now)
        assertEquals(a, b)
        assertTrue(a.second.all { it.at <= now })
        val r = YearReview.of(2026, a.first, a.second, now, LocalDate.of(2026, 12, 15), calendar)
        assertTrue(r.total > 0 && r.measured > 0 && r.estimated > 0)
        assertEquals(1, r.replays.size)
        assertEquals(1, r.imported.size)
        assertTrue(r.firsts.size >= 4)
        assertEquals(r.total, a.second.filter { calendar(it.at).year == 2026 }.sumOf { it.minutes })
        // Before the replay's date only the first listen exists.
        val early = YearReview.Demo.build(2026, utc, at(2026, 5, 1))
        val re = YearReview.of(2026, early.first, early.second, at(2026, 5, 1), LocalDate.of(2026, 5, 1), calendar)
        assertEquals(0, re.replays.size)
        assertEquals(1, re.firsts.size)
    }

    @Test fun yearGoalsAreTheGoalsDatedThatYear() {
        fun goal(id: String, due: String?, state: String = GoalBook.ACTIVE) = PersonalGoal(id, GoalBook.TIME, moment = Moment.QUICK.name, amount = 60.0, due = due, state = state)
        val goals = listOf(goal("goal_a", "2026-12-31"), goal("goal_b", "2025-12-31"), goal("goal_c", null), goal("goal_d", "2026-06-30", GoalBook.SKIPPED), goal("goal_e", "2026-07-01", GoalBook.DONE))
        val logs = listOf(log(1, at(2026, 3, 1), 45))
        val yg = YearReview.yearGoals(2026, goals, listOf(item(1)), logs, LocalDate.of(2026, 12, 1), calendar)
        assertEquals(listOf("goal_a", "goal_e"), yg.map { it.id })
        assertEquals(0.75f, yg[0].fraction, 0.001f)
        assertFalse(yg[0].done)
        assertTrue(yg[1].done)
    }

    @Test fun readingNeverChangesItsInput() {
        val (items, logs) = YearReview.Demo.build(2026, utc, far)
        val i0 = items.toList(); val l0 = logs.toList()
        YearReview.of(2026, items, logs, far, LocalDate.of(2026, 12, 31), calendar)
        YearReview.years(items, logs, far, LocalDate.of(2026, 12, 31), calendar)
        assertEquals(i0, items); assertEquals(l0, logs)
        assertEquals(listOf(2026), YearReview.years(items, logs, far, LocalDate.of(2026, 12, 31), calendar))
    }

    @Test fun aWithdrawnFinishNeverCountsAndRecordsDecideReplays() {
        // Finish by mistake on 3 March, "Not finished yet" (record withdrawn, the FINISH log stays), really finished 9 May.
        val mistake = at(2026, 3, 3); val real = at(2026, 5, 9)
        fun rec(run: Int, t: Long, withdrawn: Boolean = false) = CompletionRecord("1:$t", 1, run, "Mistaken", MediaType.MANGA, Moment.QUICK, finishedAt = t, withdrawn = withdrawn)
        val items = listOf(item(1, "Mistaken", added = at(2026, 1, 1), finished = real))
        val logs = listOf(log(1, mistake, 0, ProgressRules.KIND_FINISH), log(2, real, 0, ProgressRules.KIND_FINISH))
        val withRecords = YearReview.of(2026, items, logs, far, LocalDate.of(2026, 12, 31), calendar, listOf(rec(1, mistake, withdrawn = true), rec(1, real)))
        assertEquals(listOf(real), withRecords.firsts.map { it.at })
        assertEquals(0, withRecords.replays.size)
        // Without the run-1 record (only the withdrawn one known), the matching FINISH log is dropped too.
        val onlyWithdrawn = YearReview.finishes(2026, items.map { it.copy(id = 2) }, logs.map { it.copy(itemId = 2) }, far, calendar,
            listOf(rec(1, mistake, withdrawn = true).copy(itemId = 2)))
        assertEquals(listOf(real), onlyWithdrawn.map { it.at })
        // A real second run is a replay; months count first finishes and replays apart.
        val twice = YearReview.of(2026, items, logs, far, LocalDate.of(2026, 12, 31), calendar, listOf(rec(1, mistake), rec(2, real)))
        assertEquals(1, twice.firsts.size); assertEquals(1, twice.replays.size)
        assertEquals(1, twice.months[2].finished); assertEquals(0, twice.months[4].finished); assertEquals(1, twice.months[4].replays)
        // A deleted title's records still count, with the recorded title.
        val gone = YearReview.of(2026, emptyList(), emptyList(), far, LocalDate.of(2026, 12, 31), calendar, listOf(rec(1, real)))
        assertEquals("Mistaken", gone.firsts.single().title)
    }

    @Test fun aPastYearsGoalRingCountsOnlyThatYearsWork() {
        val g = PersonalGoal("goal_p", GoalBook.TIME, moment = Moment.QUICK.name, amount = 60.0, due = "2025-12-31")
        val logs = listOf(log(1, at(2025, 11, 1), 30), log(2, at(2026, 2, 1), 45), log(3, at(2026, 2, 2), 99))
        val ring = YearReview.yearGoals(2025, listOf(g), listOf(item(1)), logs, LocalDate.of(2026, 3, 1), calendar, now = at(2026, 3, 1))
        assertEquals(0.5f, ring.single().fraction, 0.001f)
        assertFalse(ring.single().done)
    }

    @Test fun demoGoalsShowRings() {
        val (items, logs) = YearReview.Demo.build(2025, utc, far)
        val rings = YearReview.yearGoals(2025, YearReview.Demo.goals(2025), items, logs, LocalDate.of(2026, 1, 10), calendar)
        assertEquals(3, rings.size)
        assertTrue(rings.all { it.id.matches(Regex("goal_[0-9a-f]{32}")) })
        assertTrue(rings.any { it.done }) // The Glass Archive is finished in November
        assertTrue(rings.any { !it.done && it.fraction > 0f })
    }

    // ---- P6-10 build (D267, D268) ----

    @Test fun sharingDefaultsAreD268A() {
        assertEquals(setOf(YearReview.Part.TOTALS, YearReview.Part.MOMENTS, YearReview.Part.FINISHED, YearReview.Part.FAVOURITES), YearReview.DEFAULT_PARTS)
        assertFalse(YearReview.Part.HABITS.default)
        assertFalse(YearReview.Part.NOTES.default)
    }

    /** AC5 (share side): the habits part carries one number of days and nothing else; the count itself is HabitDaysTest. */
    @Test fun theHabitsPartIsOneCountOffByDefault() {
        val r = YearReview.of(2026, listOf(item(1, "Lantern", finished = at(2026, 5, 1), rating = 5, note = "secret note")), listOf(log(1, at(2026, 5, 1), 30)), far, LocalDate.of(2026, 12, 31), calendar)
        val notes = mapOf(1L to "secret note")
        val def = YearReview.shareText(r, YearReview.DEFAULT_PARTS, notes, 3)
        assertFalse(def.contains("Habit")); assertFalse(def.contains("secret note"))
        val all = YearReview.shareLines(r, YearReview.Part.entries.toSet(), notes, 3)
        assertEquals(1, all.count { it.contains("Habit") })
        assertEquals("Habits kept on 3 days", all.single { it.contains("Habit") })
        assertEquals(all.joinToString("\n"), YearReview.shareText(r, YearReview.Part.entries.toSet(), notes, 3))
        // No habits kept (or not known): no habits line even when switched on.
        assertFalse(YearReview.shareText(r, YearReview.Part.entries.toSet(), notes, 0).contains("Habit"))
        assertFalse(YearReview.shareText(r, YearReview.Part.entries.toSet(), notes, null).contains("Habit"))
    }

    @Test fun welcomeBackOnlyAfterAWeekAndNeverAboutLoss() {
        val today = LocalDate.of(2026, 6, 20)
        assertEquals(null, YearReview.welcome(null, today, calendar, 3, emptyList()))
        assertEquals(null, YearReview.welcome(at(2026, 6, 14), today, calendar, 3, emptyList()))
        val w = YearReview.welcome(at(2026, 6, 13), today, calendar, 2, listOf(Moment.CAR to "Lantern Road", Moment.QUICK to "Ember", Moment.DECK to "Third"))!!
        assertEquals(7, w.days)
        assertTrue(w.lines.any { it.contains("2 surprises are waiting") })
        assertEquals(2, w.lines.count { it.startsWith("Ready to continue") })
        assertTrue(YearReview.welcome(at(2026, 1, 1), today, calendar, 1, emptyList())!!.lines.any { it.startsWith("1 surprise is waiting") })
        val text = w.lines.joinToString(" ").lowercase()
        for (bad in listOf("lost", "missed", "streak", "broke", "penalty", "behind", "should")) assertFalse("welcome says '$bad'", text.contains(bad))
    }

    @Test fun aYearlyGoalIsAnOrdinaryGoalDatedThirtyFirstDecember() {
        val now = at(2026, 3, 1)
        val g = YearReview.newYearGoal(2026, GoalBook.TIME, null, Moment.QUICK, 120.0, now, emptyList())!!
        assertEquals("2026-12-31", g.due)
        assertTrue(g.id.matches(Regex("goal_[0-9a-f]{32}")))
        assertEquals(GoalBook.ONCE, g.period)
        assertEquals(now, g.vfrom)
        // Only work logged after the goal was made counts (P5-02 rule); it shows in 2026's rings, not 2025's.
        val logs = listOf(log(1, at(2026, 2, 1), 90), log(2, at(2026, 4, 1), 60))
        val ring = YearReview.yearGoals(2026, listOf(g), listOf(item(1)), logs, LocalDate.of(2026, 5, 1), calendar).single()
        assertEquals(0.5f, ring.fraction, 0.001f)
        assertTrue(YearReview.yearGoals(2025, listOf(g), listOf(item(1)), logs, LocalDate.of(2026, 5, 1), calendar).isEmpty())
        // Custom goals (no measure) and invalid amounts are refused; finishing a title works.
        assertEquals(null, YearReview.newYearGoal(2026, GoalBook.CUSTOM, null, null, 1.0, now, emptyList()))
        assertEquals(null, YearReview.newYearGoal(2026, GoalBook.TIME, null, Moment.QUICK, 0.0, now, emptyList()))
        assertEquals("2026-12-31", YearReview.newYearGoal(2026, GoalBook.FINISH, item(1), null, 1.0, now, emptyList())!!.due)
    }

    @Test fun monthNamesAreEnglishWhateverThePhoneLocale() {
        val old = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("March", YearReview.monthName(java.time.YearMonth.of(2026, 3)))
            assertTrue(YearReview.adventure(YearReview.Month(java.time.YearMonth.of(2026, 3), 0, 0, 0, 0, emptyMap(), emptyMap())).title.startsWith("March"))
        } finally { java.util.Locale.setDefault(old) }
    }

    @Test fun rewardsOfTheYearComeFromTheLedgerAndSayWhenPartial() {
        fun e(seq: Long, ref: String, cls: String, t: Long, earned: Int = 0, stickers: Map<String, Int> = emptyMap(), link: String? = null) =
            com.hobbies.tracker.rpg.LedgerEntry(seq, ref, cls, t, com.hobbies.tracker.rpg.Bal(gold = earned, earned = earned, stickers = stickers), link = link)
        val L = com.hobbies.tracker.rpg.Ledger
        val entries = listOf(
            e(1, "drop:a", L.LOOT, at(2026, 2, 1), 30, mapOf("s1" to 1)),
            e(2, "kill:b", L.VICTORY, at(2026, 3, 1), 200),
            e(3, "shop:home:3", L.SPEND, at(2026, 3, 2), 0),            // spending is not a reward
            e(4, "chest:c", L.SURPRISE, at(2026, 4, 1), 50),
            e(5, "fix:chest:c", L.CORRECTION, at(2026, 4, 2), -50, link = "chest:c"), // taken back: not counted
            e(6, "level:9", L.LEVEL, at(2025, 12, 30), 100),            // last year
            e(7, "drop:z", L.LOOT, at(2026, 9, 9), 999),                // later than now
            e(8, "fix:stickers:v1", L.COMP, at(2026, 2, 2), 75, mapOf("s9" to 2)), // a repair, not a reward
            e(9, "chest:d", L.SURPRISE, at(2026, 5, 1), 40),
            e(10, "undo:chest:d", L.CORRECTION, at(2026, 5, 1), -40, link = "chest:d"),
            e(11, "chest:d", L.SURPRISE, at(2026, 5, 2), 40),            // earned again after the undo: counts once
        )
        val now = at(2026, 6, 1)
        val r = YearReview.rewards(2026, com.hobbies.tracker.rpg.RewardLedger(entries = entries), now, calendar)
        assertEquals(YearReview.Rewards(count = 3, gold = 270, stickers = 1, partial = false), r)
        assertEquals(1, YearReview.rewards(2025, com.hobbies.tracker.rpg.RewardLedger(entries = entries), now, calendar).count)
        // A checkpoint dated in (or after) the year: some of the year's rewards are only in its summary, so "at least".
        val folded = com.hobbies.tracker.rpg.RewardLedger(cp = com.hobbies.tracker.rpg.LedgerCheckpoint(at = at(2026, 1, 15)), entries = entries)
        assertTrue(YearReview.rewards(2026, folded, now, calendar).partial)
        assertTrue(YearReview.rewards(2025, folded, now, calendar).partial)
        assertFalse(YearReview.rewards(2027, folded, now, calendar).partial)
        // A later fold: folded entries are older than the oldest kept one, so every year up to that entry's year is
        // "at least" (foldedFirst/foldedLast are ledger seq numbers, never times; the checkpoint's own time does not move).
        val laterFold = com.hobbies.tracker.rpg.RewardLedger(cp = com.hobbies.tracker.rpg.LedgerCheckpoint(at = at(2024, 1, 1), folded = 1000, foldedFirst = 1, foldedLast = 1000), entries = entries.sortedBy { it.at }.drop(1))
        assertTrue(YearReview.rewards(2026, laterFold, now, calendar).partial)
        assertFalse(YearReview.rewards(2027, laterFold, now, calendar).partial)
        val allFolded = com.hobbies.tracker.rpg.RewardLedger(cp = com.hobbies.tracker.rpg.LedgerCheckpoint(at = at(2024, 1, 1), folded = 1000, foldedFirst = 1, foldedLast = 1000), entries = emptyList())
        assertTrue(YearReview.rewards(2026, allFolded, now, calendar).partial)
    }

    @Test
    fun thePaymentRuleIsTheLedgersOwn() {
        // The ledger keeps its rule private (its file is a save-format file); this guards the copy against drift, also when
        // a new ledger class is added: every class constant, with and without a correction link and a `fix:` ref.
        val L = com.hobbies.tracker.rpg.Ledger
        val m = L::class.java.getDeclaredMethod("isPayment", com.hobbies.tracker.rpg.LedgerEntry::class.java).apply { isAccessible = true }
        val classes = L::class.java.declaredFields.filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            .map { it.isAccessible = true; it.get(null) as String }
        assertTrue(classes.size >= 15)
        for (c in classes) for (link in listOf(null, "x")) for (ref in listOf("drop:a", "fix:drop:a")) {
            val e = com.hobbies.tracker.rpg.LedgerEntry(seq = 1, ref = ref, cls = c, at = 0L, d = com.hobbies.tracker.rpg.Bal(), link = link)
            assertEquals("$c $link $ref", m.invoke(L, e) as Boolean, YearReview.isPayment(e))
        }
    }
}
