package com.hobbies.tracker.data

import com.hobbies.tracker.data.WhatNow.Ask
import com.hobbies.tracker.data.WhatNow.Mood
import com.hobbies.tracker.data.WhatNow.Time
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * B22 (D75/D76): the adaptive What now?, on deterministic fixtures (fixed clock, UTC). Covers sparse/no history,
 * weekdays/weekends, 5/15/30/60+ minutes, busy/quiet hours, the night window, the car, hidden and set-aside titles,
 * every mood and mood+tag combination, reroll order, manual override, "no forced variety" and the baseline comparison.
 */
class WhatNowTest {
    private val zone: ZoneId = ZoneOffset.UTC
    // Wednesday 2 December 2026.
    private val wed19 = LocalDateTime.of(2026, 12, 2, 19, 0)
    private val wed13 = LocalDateTime.of(2026, 12, 2, 13, 0)
    private val sat15 = LocalDateTime.of(2026, 12, 5, 15, 0)
    private val wed23 = LocalDateTime.of(2026, 12, 2, 23, 0)
    private fun ms(t: LocalDateTime) = t.toInstant(ZoneOffset.UTC).toEpochMilli()
    private val day = 24L * 3600 * 1000

    private fun manga(id: Long = 1, ch: Int = 100, total: Int? = null, tags: String? = null, status: Status = Status.ACTIVE, shelf: String? = null) =
        Item(id, "Manga $id", MediaType.MANGA, Moment.QUICK, status, chapter = ch, totalChapters = total, tags = tags, shelf = shelf, addedAt = 0)
    private fun deck(id: Long = 2, hours: Double = 10.0, tags: String? = null) = Item(id, "RPG $id", MediaType.GAME, Moment.DECK, Status.ACTIVE, hoursPlayed = hours, tags = tags, addedAt = 0)
    private fun big(id: Long = 3, tags: String? = null) = Item(id, "Shelf game $id", MediaType.GAME, Moment.BIG_SCREEN, Status.ACTIVE, hoursPlayed = 2.0, tags = tags, addedAt = 0)
    private fun show(id: Long = 4, ep: Int = 3, counts: String? = "10", tags: String? = null, min: Int? = 24) =
        Item(id, "Show $id", MediaType.ANIME, Moment.BEDTIME, Status.ACTIVE, season = 1, episode = ep, seasonEpisodes = counts, episodeMinutes = min, tags = tags, addedAt = 0)
    private fun kobo(id: Long = 5, pct: Int = 40, tags: String? = null) = Item(id, "Book $id", MediaType.EBOOK, Moment.KOBO, Status.ACTIVE, percent = pct, tags = tags, addedAt = 0)
    private fun car(id: Long = 6) = Item(id, "Audiobook", MediaType.AUDIOBOOK, Moment.CAR, Status.ACTIVE, chapter = 3, addedAt = 0)

    private fun log(i: Item, at: LocalDateTime) = LogEntry(0, i.id, i.moment, i.type, ms(at), i.type.defaultMinutes, 1.0, "PLUS")
    /** [n] logs of [i] at [at]'s hour on the previous [n] same-kind days (weekdays or weekends). */
    private fun habit(i: Item, at: LocalDateTime, n: Int): List<LogEntry> {
        val out = ArrayList<LogEntry>(); var t = at.minusDays(7); var k = 0
        while (k < n) { val we = t.dayOfWeek.value >= 6; if (we == (at.dayOfWeek.value >= 6)) { out += log(i, t); k++ }; t = t.minusDays(1) }
        return out
    }

    private fun rank(items: List<Item>, logs: List<LogEntry> = emptyList(), ask: Ask = Ask(), now: LocalDateTime = wed19, hidden: Set<Moment> = emptySet(), bed: Int? = 22 * 60 + 30) =
        WhatNow.rank(items, logs, ask, now, ms(now), zone, hidden, bed)

    private val everyday = listOf(manga(), deck(), big(), show(), kobo(), car())

    // ------------------------------------------------------------------ safety and candidates

    @Test fun theCarIsNeverSuggested_evenWhenItIsTheOnlyPick() {
        assertTrue(rank(listOf(car())).isEmpty())
        assertTrue(rank(everyday, habit(car(), wed19, 20)).none { it.moment == Moment.CAR })
        assertNull(WhatNow.quickPick(listOf(car()), emptyList(), true, emptySet(), null, wed19, ms(wed19), zone))
    }

    @Test fun hiddenMomentsAndSetAsideTitlesAreNeverCandidates() {
        val r = rank(everyday, hidden = setOf(Moment.DECK, Moment.BIG_SCREEN))
        assertTrue(r.none { it.moment == Moment.DECK || it.moment == Moment.BIG_SCREEN })
        val shelved = listOf(manga(1, status = Status.ON_HOLD, shelf = Shelf.ABANDONED), manga(7, status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP),
            manga(8, status = Status.ON_HOLD), manga(9, status = Status.UP_NEXT), Item(10, "Done", MediaType.GAME, Moment.DECK, Status.FINISHED, addedAt = 0))
        assertTrue(rank(shelved).isEmpty())
        assertEquals(listOf(Moment.KOBO), rank(shelved + kobo()).map { it.moment })
    }

    @Test fun onlyCurrentPicksAreRanked_oneTitlePerMoment() {
        val r = rank(everyday + manga(11, status = Status.UP_NEXT, tags = "cozy"))
        assertEquals(r.map { it.moment }.distinct().size, r.size)
        assertTrue(r.all { it.item.status == Status.ACTIVE })
    }

    @Test fun atNightOnlyBedtimeAndKoboAreRanked_quietHours() {
        // Even a strong big-screen habit at 23:00 never wins at night.
        val logs = habit(big(), wed23, 15)
        assertEquals(setOf(Moment.BEDTIME, Moment.KOBO), rank(everyday, logs, now = wed23).map { it.moment }.toSet())
        // After midnight too (until the 04:00 reset).
        assertEquals(setOf(Moment.BEDTIME, Moment.KOBO), rank(everyday, now = wed23.plusHours(3)).map { it.moment }.toSet())
        // With neither a bedtime show nor a book, the other picks are still offered (never an empty sheet).
        assertEquals(setOf(Moment.QUICK, Moment.DECK), rank(listOf(manga(), deck()), now = wed23).map { it.moment }.toSet())
        // A late bedtime moves the window: 22:00 with bedtime 23:30 is not night yet.
        assertTrue(rank(everyday, now = wed23.minusHours(1), bed = 23 * 60 + 30).any { it.moment == Moment.DECK })
        // No (or a morning) bedtime: the window starts at 21:00.
        assertTrue(WhatNow.isNight(LocalDateTime.of(2026, 12, 2, 21, 5), null))
        assertTrue(WhatNow.isNight(LocalDateTime.of(2026, 12, 2, 21, 5), 7 * 60))
        assertFalse(WhatNow.isNight(LocalDateTime.of(2026, 12, 2, 4, 0), null))
    }

    // ------------------------------------------------------------------ habit, sparse history, weekday/weekend

    @Test fun noHistoryFallsBackToTheClock() {
        assertEquals(Moment.DECK, rank(everyday, now = wed19).first().moment) // weekday evening
        assertEquals(Moment.QUICK, rank(everyday, now = wed13).first().moment) // weekday daytime
        assertEquals(Moment.BIG_SCREEN, rank(everyday, now = sat15).first().moment) // weekend afternoon
        assertEquals(Moment.BEDTIME, rank(everyday, now = wed23).first().moment)
    }

    @Test fun sparseHistoryDoesNotOverrideTheClockButARealHabitDoes() {
        // One Kobo log at 19:00: not a habit yet.
        assertEquals(Moment.DECK, rank(everyday, listOf(log(kobo(), wed19.minusDays(7)))).first().moment)
        // Six weekday evenings of Kobo: that is a habit, and the reason says so.
        val r = rank(everyday, habit(kobo(), wed19, 6)).first()
        assertEquals(Moment.KOBO, r.moment)
        assertTrue(r.reason, r.reason.startsWith("You usually read on your Kobo in the evening"))
    }

    @Test fun weekdayHabitsCountLessOnWeekends() {
        val weekdayKobo = habit(kobo(), wed19, 4)
        assertEquals(Moment.KOBO, rank(everyday, weekdayKobo).first().moment)
        // Saturday 19:00, same logs: weekend clock prior (big screen) and the down-weighted weekday habit.
        val sat19 = LocalDateTime.of(2026, 12, 5, 19, 0)
        val weekendR = rank(everyday, weekdayKobo, now = sat19)
        assertEquals(Moment.BIG_SCREEN, weekendR.first().moment)
    }

    @Test fun logsOutsideTheWindowOrFromTheFutureDoNotCount() {
        val old = (1..10).map { log(kobo(), wed19.minusDays(61L + it)) }
        val future = (1..10).map { log(kobo(), wed19.plusDays(it.toLong())) }
        assertEquals(Moment.DECK, rank(everyday, old + future).first().moment)
    }

    // ------------------------------------------------------------------ available time

    @Test fun fiveMinutesPicksMangaNotAGameOrAnEpisode() {
        val r = rank(everyday, ask = Ask(time = Time.M5))
        assertEquals(Moment.QUICK, r.first().moment)
        assertTrue(r.first().reason, r.first().reason.contains("Fits 5 min"))
        // Everything that needs more than a few minutes drops below zero (kept, never removed).
        assertTrue(r.drop(1).all { it.score < 0 })
        assertEquals(5, r.size)
    }

    @Test fun fifteenMinutesAllowsABookSession_thirtyAnEpisode_anHourTheBigScreen() {
        val noManga = everyday.filter { it.moment != Moment.QUICK }
        val r15 = rank(noManga, ask = Ask(time = Time.M15), now = wed13)
        assertEquals(Moment.KOBO, r15.first().moment)
        // 30 minutes in the evening: a 24-minute episode or the Deck fit; never the big screen.
        val r30 = rank(noManga, ask = Ask(time = Time.M30))
        assertNotEquals(Moment.BIG_SCREEN, r30.first().moment)
        assertTrue(r30.first { it.moment == Moment.BIG_SCREEN }.score < r30.first { it.moment == Moment.DECK }.score)
        // An hour or more on a weekend afternoon: the big screen.
        assertEquals(Moment.BIG_SCREEN, rank(everyday, ask = Ask(time = Time.H1), now = sat15).first().moment)
        assertTrue(rank(everyday, ask = Ask(time = Time.H1), now = sat15).first().reason.contains("Fits 1 h"))
    }

    @Test fun aLongEpisodeDoesNotFitFifteenMinutes() {
        val longShow = show(min = 50)
        assertEquals(50, WhatNow.stepNeed(longShow))
        val r = rank(listOf(longShow, kobo()), ask = Ask(time = Time.M15), now = wed13)
        assertEquals(Moment.KOBO, r.first().moment)
        assertEquals(15, WhatNow.stepNeed(kobo())); assertEquals(60, WhatNow.stepNeed(big())); assertEquals(30, WhatNow.stepNeed(deck()))
        assertEquals(6, WhatNow.stepNeed(manga()))
    }

    // ------------------------------------------------------------------ mood and tags

    @Test fun cozyMoodPicksTheCozyOrComfortTitle() {
        val items = listOf(manga(tags = "intense"), deck(tags = "comfort rewatch"), show(tags = "funny"), kobo())
        val r = rank(items, ask = Ask(mood = Mood.COZY), now = wed13)
        assertEquals(Moment.DECK, r.first().moment)
        assertTrue(r.first().reason.contains("Nice and cozy"))
        assertEquals(Moment.QUICK, r.last().moment) // intense goes down for cozy
    }

    @Test fun intenseLightAndTiredMoods() {
        val items = listOf(manga(tags = "intense"), deck(tags = "cozy"), show(tags = "funny,short"), kobo(tags = "emotional"))
        assertEquals(Moment.QUICK, rank(items, ask = Ask(mood = Mood.INTENSE)).first().moment)
        assertEquals(Moment.BEDTIME, rank(items, ask = Ask(mood = Mood.LIGHT)).first().moment)
        val tired = rank(items, ask = Ask(mood = Mood.TIRED))
        assertEquals(Moment.BEDTIME, tired.first().moment) // funny + short step
        assertEquals(Moment.QUICK, tired.last().moment) // intense is kept away from a tired mind
        assertTrue(tired.first().reason.contains("Easy on a tired mind"))
    }

    @Test fun somethingNewPrefersUntouchedOrUnstartedTitles_onlyWhenAsked() {
        val now = ms(wed19)
        val fresh = kobo(pct = 0)
        val logs = habit(deck(), wed19, 10) + log(deck(), wed19.minusHours(3))
        // Without asking: the habit wins (no forced variety).
        assertEquals(Moment.DECK, rank(listOf(deck(), fresh), logs).first().moment)
        // Asked: the unstarted book, and the reason says why.
        val r = rank(listOf(deck(), fresh), logs, Ask(mood = Mood.NEW))
        assertEquals(Moment.KOBO, r.first().moment)
        assertTrue(r.first().reason.contains("Something fresh"))
        assertTrue(now > 0)
    }

    @Test fun yourOwnTagMatchesAMoodWithTheSameName() {
        val r = rank(listOf(manga(tags = "tired"), deck()), ask = Ask(mood = Mood.TIRED))
        assertEquals(Moment.QUICK, r.first().moment)
        assertTrue(WhatNow.tagsFit(manga(tags = "tired"), Mood.TIRED))
        assertTrue(WhatNow.tagsFit(manga(tags = "something new"), Mood.NEW))
    }

    @Test fun moodAndTimeCombine() {
        // Cozy + 5 minutes: the cozy Deck game doesn't fit 5 minutes; the plain manga does.
        val items = listOf(manga(), deck(tags = "cozy"))
        assertEquals(Moment.QUICK, rank(items, ask = Ask(Time.M5, Mood.COZY)).first().moment)
        // Cozy + an hour: the cozy game.
        assertEquals(Moment.DECK, rank(items, ask = Ask(Time.H1, Mood.COZY)).first().moment)
    }

    @Test fun untaggedTitlesAreNeverRemovedByAMood() {
        val r = rank(everyday, ask = Ask(mood = Mood.INTENSE))
        assertEquals(5, r.size)
    }

    @Test fun surprisePoolPrefersMatchingQueuedTitles() {
        val q = listOf(manga(20, status = Status.UP_NEXT, tags = "intense"), manga(21, status = Status.UP_NEXT, tags = "cozy"), manga(22, status = Status.UP_NEXT))
        assertEquals(listOf(21L), WhatNow.surprisePool(q, Mood.COZY).map { it.id })
        assertEquals(q, WhatNow.surprisePool(q, null))
        assertEquals(q, WhatNow.surprisePool(q, Mood.NEW)) // nothing fits: the whole queue
    }

    // ------------------------------------------------------------------ momentum, almost done, gentle return

    @Test fun almostDoneAndMomentumBoostAndExplain() {
        val nearEnd = manga(ch = 98, total = 100)
        assertEquals("Only 2 chapters left", WhatNow.almostDone(nearEnd))
        assertEquals("Only 1 episode left", WhatNow.almostDone(show(ep = 9)))
        assertEquals("Almost done", WhatNow.almostDone(kobo(pct = 90)))
        assertNull(WhatNow.almostDone(kobo(pct = 100)))
        assertNull(WhatNow.almostDone(manga(ch = 50, total = 100)))
        assertNull(WhatNow.almostDone(manga(ch = 100, total = null)))
        val r = rank(listOf(nearEnd, deck()), now = wed13)
        assertEquals(Moment.QUICK, r.first().moment)
        assertTrue(r.first().reason.contains("Only 2 chapters left"))
        // Momentum: yesterday's Deck session nudges it up on a weekday afternoon (clock favours manga).
        val rolled = rank(listOf(manga(), deck()), listOf(log(deck(), wed13.minusDays(1).minusHours(5))), now = wed13)
        assertTrue(rolled.first { it.moment == Moment.DECK }.reasons.contains("You're on a roll"))
    }

    @Test fun aStalledPickGetsOnlyAGentleNudge() {
        val stale = deck().copy(lastActivityAt = ms(wed13) - 20 * day)
        val r = rank(listOf(manga(), stale), now = wed13)
        assertEquals(Moment.QUICK, r.first().moment) // never pushed above the clock pick
        assertTrue(r.first { it.moment == Moment.DECK }.reason.contains("Been a while"))
    }

    // ------------------------------------------------------------------ reroll, manual, determinism, opt-out

    @Test fun rankingIsDeterministicAndRerollCyclesThroughEveryPickOnce() {
        val a = rank(everyday, habit(kobo(), wed19, 4))
        val b = rank(everyday, habit(kobo(), wed19, 4))
        assertEquals(a, b)
        assertEquals(5, a.map { it.moment }.toSet().size)
        // The sheet shows ranked[reroll % size]: five rerolls visit five different picks, the sixth comes back.
        assertEquals(a.map { it.moment }, (0 until 5).map { a[it % a.size].moment })
        assertEquals(a[0].moment, a[5 % a.size].moment)
    }

    @Test fun noForcedVariety_theSameHabitWinsEveryTime() {
        val logs = habit(deck(), wed19, 12) + (1..6).map { log(deck(), wed19.minusHours(it.toLong() * 20)) }
        repeat(5) { assertEquals(Moment.DECK, rank(everyday, logs).first().moment) }
    }

    @Test fun everyPickHasAtLeastOneReasonAndAtMostTwo() {
        for (now in listOf(wed13, wed19, sat15, wed23)) for (ask in listOf(Ask(), Ask(Time.M5), Ask(mood = Mood.TIRED), Ask(Time.H1, Mood.NEW))) {
            rank(everyday, ask = ask, now = now).forEach { assertTrue(it.reasons.size in 1..2) }
        }
    }

    @Test fun switchedOffGivesExactlyThePreB22Suggestion() {
        val logs = habit(kobo(), wed19, 6)
        val off = WhatNow.quickPick(everyday, logs, smart = false, hidden = emptySet(), bedtimeMinutes = null, now = wed19, nowMillis = ms(wed19), zone = zone)!!
        val old = Suggest.pick(everyday.map { it.moment }.toSet(), logs, wed19, ms(wed19))
        assertEquals(old, off)
    }

    /**
     * Baseline (pre-B22 `Suggest.pick`) vs the new ranker with no questions, on the same fixtures. They agree where the
     * old one was right (clear habits, the clock with no history); the new one adds reasons and almost-done.
     */
    @Test fun baselineVsNewRankingComparison() {
        data class Case(val name: String, val items: List<Item>, val logs: List<LogEntry>, val now: LocalDateTime, val expectOld: Moment, val expectNew: Moment)
        val cases = listOf(
            Case("no history, weekday evening", everyday, emptyList(), wed19, Moment.DECK, Moment.DECK),
            Case("no history, weekend afternoon", everyday, emptyList(), sat15, Moment.BIG_SCREEN, Moment.BIG_SCREEN),
            Case("no history, late night", everyday, emptyList(), wed23, Moment.BEDTIME, Moment.BEDTIME),
            Case("clear Kobo evening habit", everyday, habit(kobo(), wed19, 8), wed19, Moment.KOBO, Moment.KOBO),
            // New: two chapters left beats the plain clock rule at lunchtime.
            Case("manga almost done, weekday noon", listOf(manga(ch = 98, total = 100), kobo(), deck()), emptyList(), wed13, Moment.QUICK, Moment.QUICK),
            Case("book almost done, weekday evening", listOf(kobo(pct = 95), deck()), emptyList(), wed19, Moment.DECK, Moment.KOBO),
            // New: at night a big-screen habit no longer wins.
            Case("big-screen habit at 23:00", everyday, habit(big(), wed23, 15), wed23, Moment.BIG_SCREEN, Moment.BEDTIME),
        )
        for (c in cases) {
            val old = Suggest.pick(c.items.map { it.moment }.toSet(), c.logs, c.now, ms(c.now))
            assertEquals("baseline: ${c.name}", c.expectOld, old.moment)
            assertEquals("new: ${c.name}", c.expectNew, rank(c.items, c.logs, now = c.now).first().moment)
        }
    }
}
