package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** B20: lengths (source, range, confidence), time left by meaning, and pace / expected finish. */
class DurationsTest {
    private val utc = ZoneId.of("UTC")
    private val hour = 3_600_000L
    private val day = 24 * hour
    /** Thursday 2026-12-03 12:00 UTC. */
    private val now = 1_796_299_200_000L
    private val today = LocalDate.of(2026, 12, 3)

    private fun game(hours: Double = 0.0, percent: Int = 0, length: LengthEstimate? = null, status: Status = Status.ACTIVE) =
        Item(id = 1, title = "Game", type = MediaType.GAME, moment = Moment.DECK, status = status, hoursPlayed = hours, percent = percent, length = length)
    private fun igdb(mid: Int, lo: Int, hi: Int, at: Long = now) = LengthEstimate(mid * 60, lo * 60, hi * 60, "igdb", Confidence.HIGH.name, at, note = "main story")
    private fun log(at: Long, minutes: Int, units: Double, itemId: Long = 1, kind: String = "PLUS", type: MediaType = MediaType.GAME) =
        LogEntry(itemId = itemId, moment = Moment.DECK, type = type, at = at, minutes = minutes, units = units, kind = kind)

    // ------------------------------------------------------------------ unknown vs zero

    @Test fun unknownLengthIsNullNeverZero() {
        assertNull(Durations.whole(game(), now))
        val left = Durations.left(game(hours = 3.0), now)
        assertNull(left.left)
        assertFalse(left.pastEstimate)
        // A cleared estimate is unknown again, not 0.
        assertNull(Durations.whole(game(length = LengthEstimate.CLEARED), now))
        assertNull(Durations.whole(game(length = LengthEstimate(minutes = 0, source = "manual")), now))
        // Manga without a total, e-book without a time: unknown.
        assertNull(Durations.whole(Item(id = 2, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, chapter = 40), now))
        assertNull(Durations.whole(Item(id = 3, title = "E", type = MediaType.EBOOK, moment = Moment.KOBO, percent = 30), now))
    }

    @Test fun aSourceRangeIsKeptAndShownRounded() {
        val i = game(length = igdb(30, 22, 48))
        val w = Durations.whole(i, now)!!
        assertEquals(Span(1800, 1320, 2880), w.whole)
        assertEquals("IGDB time to beat", w.source)
        assertEquals(Confidence.HIGH, w.confidence)
        assertEquals("22–48 h", Durations.text(w.whole))
        assertFalse(w.stale)
    }

    @Test fun aTypedLengthAlwaysWins() {
        val typed = LengthEstimate.manual(40 * 60, now)!!
        assertTrue(typed.isManual)
        val w = Durations.whole(game(percent = 50, hours = 10.0, length = typed), now)!!
        assertEquals(2400, w.whole.minutes)
        assertEquals("your own estimate", w.source)
        // For shows too: the typed length wins over episodes × minutes.
        val show = Item(id = 4, title = "S", type = MediaType.SERIES, moment = Moment.BEDTIME, seasonEpisodes = "10", episodeMinutes = 50, length = LengthEstimate.manual(300, now))
        assertEquals(300, Durations.whole(show, now)!!.whole.minutes)
        // Nonsense is refused.
        assertNull(LengthEstimate.manual(0, now)); assertNull(LengthEstimate.manual(-5, now)); assertNull(LengthEstimate.manual(LengthEstimate.MAX_MINUTES + 1, now))
    }

    @Test fun staleMetadataIsMarkedButTypedLengthsNeverGoStale() {
        val old = now - 200 * day
        assertTrue(Durations.whole(game(length = igdb(30, 22, 48, at = old)), now)!!.stale)
        assertFalse(Durations.whole(game(length = LengthEstimate.manual(600, old)), now)!!.stale)
    }

    @Test fun gamesUseYourOwnSpeedOnceThereIsAPercent() {
        val w = Durations.whole(game(hours = 10.0, percent = 25), now)!!
        assertEquals(2400, w.whole.minutes)
        assertEquals(Confidence.MEDIUM, w.confidence)
        // Too little to go on (under 5%): unknown, not a wild guess.
        assertNull(Durations.whole(game(hours = 1.0, percent = 2), now))
    }

    @Test fun longGameTimeLeftAndPlayingPastTheEstimate() {
        val i = game(hours = 10.0, length = igdb(60, 45, 100))
        assertEquals(Span(3000, 2100, 5400), Durations.left(i, now).left)
        val past = Durations.left(game(hours = 70.0, length = LengthEstimate.manual(60 * 60, now)), now)
        assertNull(past.left); assertTrue(past.pastEstimate)
        // With a %: the share left of the estimate.
        assertEquals(Span(1800, 1350, 3000), Durations.left(game(hours = 30.0, percent = 50, length = igdb(60, 45, 100)), now).left)
    }

    @Test fun shortBookTimeLeft() {
        val book = Item(id = 5, title = "Short", type = MediaType.AUDIOBOOK, moment = Moment.CAR, chapter = 2, totalChapters = 10, totalMinutes = 180, minutesLeft = 140)
        val w = Durations.whole(book, now)!!
        assertEquals(180, w.whole.minutes); assertEquals(Confidence.HIGH, w.confidence)
        assertEquals(Span.of(140), Durations.left(book, now).left)
        assertEquals("about 2.5 h", Durations.text(Durations.left(book, now).left!!))
        val ebook = Item(id = 6, title = "E", type = MediaType.EBOOK, moment = Moment.KOBO, percent = 75, length = LengthEstimate(240, 200, 320, "pages", Confidence.LOW.name, now))
        assertEquals(Span(60, 50, 80), Durations.left(ebook, now).left)
        assertEquals("50 min–1.5 h", Durations.text(Durations.left(ebook, now).left!!))
    }

    @Test fun seasonSeriesAndCatchUpAreSeparate() {
        // Closeout F03: catch-up is about what has AIRED (the look-up's aired counts), the series about all episodes.
        val ongoing = LengthEstimate(0, source = "tvmaze", at = now, ongoing = true, episodes = listOf(8, 8, 5))
        val show = Item(id = 7, title = "Show", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE,
            season = 2, episode = 3, seasonEpisodes = "8,8,8", episodeMinutes = 60, length = ongoing)
        val l = Durations.left(show, now)
        assertEquals(Span.of(5 * 60), l.season)
        assertEquals(Span.of(13 * 60), l.series)
        assertEquals("21 aired, 11 watched", Span.of(10 * 60), l.catchUp)
        assertEquals(l.series, l.left)
        // Not ongoing: no catch-up line.
        assertNull(Durations.left(show.copy(length = null), now).catchUp)
        // A season of unknown length: the season is known, the series isn't.
        val gap = Durations.left(show.copy(seasonEpisodes = "8,8,?", length = null), now)
        assertEquals(Span.of(5 * 60), gap.season); assertNull(gap.series); assertNull(Durations.whole(show.copy(seasonEpisodes = "8,8,?", length = null), now))
    }

    @Test fun mangaNeverClaimsAPersonalReadingSpeed() {
        // Closeout F04: the timer records time only (units 0 for manga), so no minutes per chapter can be measured:
        // the length is always the rough 4–8 minutes a chapter, said as a rough guess.
        val m = Item(id = 8, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 10, totalChapters = 100)
        assertEquals(Confidence.LOW, Durations.whole(m, now)!!.confidence)
        assertEquals(Span(600, 400, 800), Durations.whole(m, now)!!.whole)
    }

    @Test fun finishedTitlesHaveNothingLeft() {
        val l = Durations.left(game(hours = 30.0, length = igdb(30, 20, 40), status = Status.FINISHED), now)
        assertNull(l.left)
    }

    @Test fun textNeverLooksMoreExactThanItIs() {
        assertEquals("about 25 h", Durations.text(Span.of(25 * 60 + 17)))
        assertEquals("about 2.5 h", Durations.text(Span.of(152)))
        assertEquals("about 45 min", Durations.text(Span.of(44)))
        assertEquals("20–30 h", Durations.text(Span(1500, 1200, 1800)))
        assertEquals("40 min–1.5 h", Durations.text(Span(60, 40, 90)))
    }

    // ------------------------------------------------------------------ pace

    private fun daily(n: Int, minutes: Int, units: Double, from: Long = now, every: Long = day) = (0 until n).map { log(from - it * every, minutes, units) }

    @Test fun zeroSessionsAndInsufficientHistoryGiveNoDate() {
        val i = game(hours = 2.0, length = igdb(30, 20, 40))
        assertEquals(PaceState.NOT_ENOUGH_HISTORY, PaceRules.of(i, emptyList(), now, utc).state)
        // Two days only, or three short ones: still no date.
        assertEquals(PaceState.NOT_ENOUGH_HISTORY, PaceRules.of(i, daily(2, 120, 2.0), now, utc).state)
        assertEquals(PaceState.NOT_ENOUGH_HISTORY, PaceRules.of(i, daily(3, 10, 0.2), now, utc).state)
        // Three sessions on the same day: still too little.
        assertEquals(PaceState.NOT_ENOUGH_HISTORY, PaceRules.of(i, (0..2).map { log(now - it * hour, 60, 1.0) }, now, utc).state)
        assertEquals("Not enough history yet for a finish date (3 sessions on 3 days)", PaceRules.whyNoDate(PaceRules.of(i, emptyList(), now, utc)))
    }

    @Test fun pausedInactiveAndUpNextGiveNoDate() {
        val logs = daily(5, 60, 1.0)
        assertEquals(PaceState.PAUSED, PaceRules.of(game(length = igdb(30, 20, 40), status = Status.ON_HOLD), logs, now, utc).state)
        assertEquals(PaceState.NOT_STARTED, PaceRules.of(game(length = igdb(30, 20, 40), status = Status.UP_NEXT), logs, now, utc).state)
        assertEquals(PaceState.FINISHED, PaceRules.of(game(length = igdb(30, 20, 40), status = Status.FINISHED), logs, now, utc).state)
        val old = daily(5, 60, 1.0, from = now - 20 * day)
        assertEquals(PaceState.NO_RECENT_ACTIVITY, PaceRules.of(game(hours = 5.0, length = igdb(30, 20, 40)), old, now, utc).state)
    }

    @Test fun unknownLengthWithEnoughHistoryIsSaid() {
        val p = PaceRules.of(game(hours = 5.0), daily(5, 60, 1.0), now, utc)
        assertEquals(PaceState.NO_LENGTH, p.state)
        assertEquals("Length unknown: no finish date", PaceRules.whyNoDate(p))
    }

    @Test fun steadyPaceGivesAWeekPreciseRange() {
        // 1 hour a day for 10 days, 20 to 40 hours left: about 3 to 6 weeks.
        val i = game(hours = 10.0, length = igdb(40, 30, 50))
        val p = PaceRules.of(i, daily(10, 60, 1.0), now, utc)
        assertEquals(PaceState.OK, p.state)
        val f = p.finish!!
        assertTrue(!f.earliest.isAfter(f.latest))
        val text = PaceRules.finishText(p, today)!!
        assertTrue(text, text.startsWith("Done between ") && text.contains("weeks at your pace"))
        // Deterministic: the same inputs give the same answer.
        assertEquals(p, PaceRules.of(i, daily(10, 60, 1.0), now, utc))
    }

    @Test fun slowPaceSaysMoreThanAYearInsteadOfADate() {
        val i = game(hours = 3.0, length = igdb(200, 150, 300))
        val logs = (0 until 3).map { log(now - it * 9 * day, 20, 0.34) } // 1 hour over 3 weeks
        val p = PaceRules.of(i, logs, now, utc)
        assertEquals(PaceState.OK, p.state)
        assertEquals("More than a year at this pace", PaceRules.finishText(p, today))
    }

    @Test fun shortBookSoonIsThisWeek() {
        val book = Item(id = 1, title = "Short", type = MediaType.AUDIOBOOK, moment = Moment.CAR, status = Status.ACTIVE, chapter = 8, totalChapters = 10)
        val logs = (0 until 4).map { log(now - it * day, 30, 1.0, type = MediaType.AUDIOBOOK) }
        val p = PaceRules.of(book, logs, now, utc)
        assertEquals(PaceState.OK, p.state)
        assertEquals("Likely done this week at your pace", PaceRules.finishText(p, today))
    }

    @Test fun timerSessionsCountAsHistoryButNeverAsInventedChapters() {
        // Closeout F04, logs as the app really writes them: a manga timer session is time only (units 0); the chapters
        // come from the +1 taps (units = chapters).
        val m = Item(id = 1, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 20, totalChapters = 120)
        val onlyTimers = (0 until 6).map { log(now - it * day, 30, 0.0, kind = "TIMER", type = MediaType.MANGA) }
        assertEquals("time alone says nothing about chapters", PaceRules.of(m, onlyTimers, now, utc).finish, null)
        assertEquals(0.0, onlyTimers.sumOf { PaceRules.unitsOf(m, it) }, 0.0)
        val real = onlyTimers + (0 until 6).map { log(now - it * day + 60_000, 30, 5.0, kind = "PLUS", type = MediaType.MANGA) }
        val p = PaceRules.of(m, real, now, utc)
        assertEquals(PaceState.OK, p.state)
        assertNotNull(p.finish)
        assertEquals("5 chapters a day from the +1s only", 30.0, real.sumOf { PaceRules.unitsOf(m, it) }, 0.0)
        // No division by zero anywhere: zero-minute sessions, zero units.
        val zero = (0 until 5).map { log(now - it * day, 0, 0.0, type = MediaType.MANGA) }
        assertEquals(PaceState.NOT_ENOUGH_HISTORY, PaceRules.of(m, zero, now, utc).state)
    }

    @Test fun ongoingSeriesCatchUpPace() {
        val show = Item(id = 1, title = "Show", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE,
            season = 1, episode = 4, seasonEpisodes = "10", episodeMinutes = 45, length = LengthEstimate(0, source = "tvmaze", at = now, ongoing = true, episodes = listOf(8)))
        val logs = (0 until 4).map { log(now - it * day, 45, 1.0, type = MediaType.SERIES) }
        val p = PaceRules.of(show, logs, now, utc)
        assertEquals(PaceState.OK, p.state)
        // Closeout F04: a show still airing gets a catch-up date (4 aired episodes left), never a "done" date.
        assertTrue(p.catchUp)
        assertEquals("Caught up around early-December (in about 1 week at your pace)", PaceRules.finishText(p, today))
        assertEquals("Caught up in about 1 week", LengthText.home(show, logs, now, utc))
        // Without aired counts there is nothing honest to catch up to: no date.
        assertEquals(PaceState.NO_LENGTH, PaceRules.of(show.copy(length = LengthEstimate(0, source = "tvmaze", at = now, ongoing = true)), logs, now, utc).state)
    }

    // ------------------------------------------------------------------ B20 closeout F03 / F04

    @Test fun f03_yourWholeSeriesLengthIsUsedForEveryTimeLeftLine() {
        // 20 episodes; your own whole-series length is 20 h, so 1 h an episode (not the 45 min you entered per episode).
        val show = Item(id = 1, title = "S", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE,
            season = 1, episode = 5, seasonEpisodes = "10,10", episodeMinutes = 45, length = LengthEstimate.manual(20 * 60, now))
        val l = Durations.left(show, now)
        assertEquals(Span.of(5 * 60), l.season)
        assertEquals(Span.of(15 * 60), l.series)
        assertEquals(l.series, l.left)
        // Without episode counts: the whole length, scaled only when the share watched is known.
        val bare = show.copy(seasonEpisodes = null, episode = 0)
        assertEquals(Span.of(20 * 60), Durations.left(bare, now).left)
        assertNull(Durations.left(bare.copy(episode = 3), now).left)
    }

    @Test fun f03_anAiringAnimeKeepsPlannedAndAiredApart() {
        val airing = LengthEstimate(24 * 24, source = "anilist", confidence = "HIGH", at = now, ongoing = true, episodes = listOf(12), planned = 24, episodeMinutes = 24)
        val a = Item(id = 2, title = "A", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 1, episode = 5, length = airing)
        assertEquals("the whole show: 24 planned episodes", 24 * 24, Durations.whole(a, now)!!.whole.minutes)
        val l = Durations.left(a, now)
        assertEquals("catch-up: 12 out, 5 watched", Span.of(7 * 24), l.catchUp)
        assertEquals("the whole show: 24 planned, 5 watched", Span.of(19 * 24), l.series)
        assertTrue(PaceRules.isCatchUp(a, now))
        assertEquals(7.0 to 7.0, PaceRules.unitsLeft(a, now))
        // Planned unknown while airing: no whole-series time is invented, only the catch-up.
        val open = a.copy(length = airing.copy(planned = null, minutes = 12 * 24))
        assertNull(Durations.left(open, now).series)
        assertEquals(Span.of(7 * 24), Durations.left(open, now).left)
        // Your own counts are never replaced by the look-up's.
        assertEquals(listOf<Int?>(26), Durations.seasonCounts(a.copy(seasonEpisodes = "26")))
    }

    @Test fun f03_theLibraryUsesTheSameLengthAsTheTitlePage() {
        val items = listOf(
            game(length = igdb(30, 20, 40)), game(hours = 10.0, percent = 25), game(),
            Item(id = 11, title = "Book", type = MediaType.AUDIOBOOK, moment = Moment.CAR, totalChapters = 4),
            Item(id = 12, title = "Book 2", type = MediaType.AUDIOBOOK, moment = Moment.CAR, totalMinutes = 600),
            Item(id = 13, title = "E", type = MediaType.EBOOK, moment = Moment.KOBO, length = LengthEstimate(600, 400, 800, "pages", "LOW", now)),
            Item(id = 14, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, totalChapters = 1400),
            Item(id = 15, title = "M2", type = MediaType.MANGA, moment = Moment.QUICK, length = LengthEstimate(0, source = "anilist", at = now, chapters = 50)),
            Item(id = 16, title = "S", type = MediaType.SERIES, moment = Moment.BEDTIME, seasonEpisodes = "10", episodeMinutes = 50, length = LengthEstimate.manual(300, now)),
            Item(id = 17, title = "T", type = MediaType.SERIES, moment = Moment.BEDTIME, length = LengthEstimate(500, source = "tvmaze", at = now, episodes = listOf(10), episodeMinutes = 50)),
        )
        for (i in items) assertEquals(i.title, Durations.whole(i, now)?.whole?.minutes, LibraryQuery.totalMinutes(i))
        assertEquals(300, LibraryQuery.totalMinutes(items[8])) // your own length, also in the Library
    }

    @Test fun f04_noFinishDateWithoutAKnownLength() {
        val e = Item(id = 1, title = "E", type = MediaType.EBOOK, moment = Moment.KOBO, status = Status.ACTIVE, percent = 20)
        val logs = (0 until 6).map { log(now - it * day, 40, 5.0, type = MediaType.EBOOK) }
        assertEquals(PaceState.NO_LENGTH, PaceRules.of(e, logs, now, utc).state)
        assertNull(LengthText.of(e, logs, now, utc).finish)
        assertNull(LengthText.home(e.copy(status = Status.ACTIVE), logs, now, utc))
        assertEquals(PaceState.OK, PaceRules.of(e.copy(totalMinutes = 600), logs, now, utc).state)
        // Paused and inactive titles keep their own answers.
        assertEquals(PaceState.PAUSED, PaceRules.of(e.copy(totalMinutes = 600, status = Status.ON_HOLD), logs, now, utc).state)
        val old = logs.map { it.copy(at = it.at - 30 * day) }
        assertEquals(PaceState.NO_RECENT_ACTIVITY, PaceRules.of(e.copy(totalMinutes = 600), old, now, utc).state)
    }

    @Test fun f01_aLookUpChangesOnlyTheLengthNeverYourCounts() {
        val found = com.hobbies.tracker.net.LengthFound("Show", null, LengthEstimate(500, source = "tvmaze", confidence = "HIGH", at = now, episodes = listOf(10), episodeMinutes = 50), "d")
        val mine = Item(id = 1, title = "Show", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, episode = 3)
        val r = found.applyTo(mine)
        assertEquals(mine.copy(length = found.estimate), r)
        assertNull(r.seasonEpisodes); assertNull(r.episodeMinutes)
        // Lengths and time left still use the look-up's counts.
        assertEquals(Span.of(7 * 50), Durations.left(r, now).left)
    }

    // ------------------------------------------------------------------ B20 final closeout C03

    @Test fun c03_yourOwnLengthKeepsWhatTheSourceKnowsAboutAnAiringAnime() {
        val airing = LengthEstimate(28 * 24, source = "anilist", confidence = "HIGH", at = now, ongoing = true, episodes = listOf(10), planned = 28, episodeMinutes = 24)
        val a = Item(id = 2, title = "Frieren", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 1, episode = 4, length = airing)
        val mine = LengthEstimate.manual(14 * 60, now, airing)!!
        assertTrue(mine.isManual); assertEquals(14 * 60, mine.minutes)
        assertEquals(true, mine.ongoing); assertEquals(listOf(10), mine.episodes); assertEquals(28, mine.planned); assertEquals(24, mine.episodeMinutes)
        assertEquals("the look-up it overrides is remembered", airing, mine.found)
        val m = a.copy(length = mine)
        val info = Durations.whole(m, now)!!
        assertEquals(14 * 60, info.whole.minutes); assertTrue(info.manual); assertTrue(info.ongoing); assertFalse(info.soFar)
        // 14 h over the 28 planned episodes = 30 min an episode; catch-up only to the 10 that are out.
        val l = Durations.left(m, now)
        assertEquals(Span.of(6 * 30), l.catchUp)
        assertEquals(Span.of(24 * 30), l.series)
        assertTrue(PaceRules.isCatchUp(m, now))
        assertEquals(6.0 to 6.0, PaceRules.unitsLeft(m, now))
        val logs = (0 until 4).map { log(now - it * day, 30, 1.0, itemId = 2, type = MediaType.ANIME) }
        val lines = LengthText.of(m, logs, now, utc)
        assertEquals("About 14 h in all", lines.length)
        assertTrue(lines.source!!, lines.source!!.contains("your own estimate") && lines.source!!.contains("still running"))
        assertTrue(lines.left.toString(), lines.left.contains("Catch up to the latest episode: about 3 h"))
        assertTrue(lines.finish!!, lines.finish!!.startsWith("Caught up"))
        // Clear mine: the look-up is back with everything it knew (same time left, same pace).
        val cleared = a.copy(length = LengthEstimate.clearManual(mine))
        assertEquals(airing, cleared.length)
        assertEquals(Durations.left(a, now), Durations.left(cleared, now))
        assertEquals(LengthText.of(a, logs, now, utc), LengthText.of(cleared, logs, now, utc))
        // Changing your length again still remembers the original look-up, never your earlier number.
        val again = LengthEstimate.manual(10 * 60, now, mine)!!
        assertEquals(airing, again.found); assertEquals(true, again.ongoing); assertEquals(listOf(10), again.episodes)
        // Without a look-up, Clear mine gives "unknown".
        assertEquals(LengthEstimate.CLEARED, LengthEstimate.clearManual(LengthEstimate.manual(600, now)))
    }

    @Test fun c03_anUnknownPlanIsNeverShownAsTheWholeSeries() {
        // Still airing, 12 out, nobody knows how many are planned.
        val open = LengthEstimate(12 * 24, source = "anilist", confidence = "HIGH", at = now, ongoing = true, episodes = listOf(12), episodeMinutes = 24)
        val a = Item(id = 3, title = "Apothecary", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 1, episode = 5, length = open)
        assertTrue(Durations.whole(a, now)!!.soFar)
        assertEquals("About 5 h aired so far", LengthText.of(a, emptyList(), now, utc).length)
        assertNull("not a series length in the Library either", LibraryQuery.totalMinutes(a))
        assertNull(Durations.left(a, now).series)
        assertEquals(Span.of(7 * 24), Durations.left(a, now).catchUp)
        // Your own length on top: that is your whole series. The episodes out keep the source's 24 minutes (no minutes
        // per episode invented from 20 h / 12 aired), and the whole series left is your length minus what you watched.
        val m = a.copy(length = LengthEstimate.manual(20 * 60, now, open))
        val mi = Durations.whole(m, now)!!
        assertFalse(mi.soFar); assertTrue(mi.ongoing); assertTrue(mi.manual)
        assertEquals("About 20 h in all", LengthText.of(m, emptyList(), now, utc).length)
        assertEquals(20 * 60, LibraryQuery.totalMinutes(m))
        val ml = Durations.left(m, now)
        assertEquals(Span.of(7 * 24), ml.catchUp)
        assertEquals(Span.of(7 * 24), ml.season)
        assertEquals(Span.of(20 * 60 - 5 * 24), ml.series)
        // Pace: still a catch-up date (to what is out), never "Done".
        val logs = (0 until 4).map { log(now - it * day, 24, 1.0, itemId = 3, type = MediaType.ANIME) }
        val p = PaceRules.of(m, logs, now, utc)
        assertEquals(PaceState.OK, p.state); assertTrue(p.catchUp)
        assertEquals(7.0 to 7.0, PaceRules.unitsLeft(m, now))
        assertTrue(PaceRules.finishText(p, today)!!.startsWith("Caught up"))
        // Clear mine: back to "aired so far".
        val c = m.copy(length = LengthEstimate.clearManual(m.length))
        assertEquals(open, c.length); assertTrue(Durations.whole(c, now)!!.soFar)
        // A finished show (not airing) keeps "in all".
        assertEquals("About 5 h in all", LengthText.of(a.copy(length = open.copy(ongoing = false)), emptyList(), now, utc).length)
    }

    @Test fun c01_unsetCountsAreNeverWrittenSoOldBackupsKeepTheirSeal() {
        // A build-192 length (only the fields that build knew) is spelled exactly as that build spelled it, also by the
        // backup writer that writes every default (format 9 seal). Set counts are written as before.
        val old = LengthEstimate(600, null, null, "manual", "HIGH", now)
        val j = com.hobbies.tracker.backup.BackupFormat.json
        val keys = j.parseToJsonElement(j.encodeToString(Item.serializer(), Item(id = 1, title = "G", type = MediaType.GAME, moment = Moment.DECK, length = old)))
            .let { (it as kotlinx.serialization.json.JsonObject)["length"] as kotlinx.serialization.json.JsonObject }.keys
        assertEquals(setOf("minutes", "low", "high", "source", "confidence", "at", "ongoing", "note"), keys)
        val withCounts = old.copy(episodes = listOf(10), planned = 12, episodeMinutes = 24, chapters = 5, found = old.copy(source = "anilist"))
        val back = j.decodeFromString(LengthEstimate.serializer(), j.encodeToString(LengthEstimate.serializer(), withCounts))
        assertEquals(withCounts, back)
        assertEquals(withCounts, LengthEstimate.decode(LengthEstimate.encode(withCounts)))
    }

    // ------------------------------------------------------------------ saved data (D63)

    @Test fun aTitleWithoutALengthIsWrittenExactlyAsBefore() {
        val j = com.hobbies.tracker.backup.BackupFormat.json
        val plain = Item(id = 1, title = "Game", type = MediaType.GAME, moment = Moment.DECK)
        assertFalse(j.encodeToString(Item.serializer(), plain).contains("\"length\""))
        val withLength = plain.copy(length = LengthEstimate(1800, 1320, 2880, "igdb", "HIGH", now, note = "time to beat"))
        val back = j.decodeFromString(Item.serializer(), j.encodeToString(Item.serializer(), withLength))
        assertEquals(withLength, back)
        // Room column round trip.
        val c = Converters()
        assertEquals(withLength.length, c.toLength(c.fromLength(withLength.length)))
        assertNull(c.toLength(null)); assertNull(c.toLength("not json"))
        assertEquals(LengthEstimate.CLEARED, c.toLength(c.fromLength(LengthEstimate.CLEARED)))
    }

    @Test fun theOnlineRowKeepsTheLengthAsAKnownField() {
        val i = Item(id = 1, title = "Game", type = MediaType.GAME, moment = Moment.DECK, length = LengthEstimate.manual(600, now))
        val row = com.hobbies.tracker.cloud.CloudRows.item(i)
        val back = com.hobbies.tracker.cloud.CloudRows.itemOf(row, 1)!!
        assertEquals(i.length, back.length)
        assertNull("a known field, never kept as unknown extra", back.extra)
        // A cleared length still travels (so the removal reaches the web and Claude).
        val cleared = com.hobbies.tracker.cloud.CloudRows.itemOf(com.hobbies.tracker.cloud.CloudRows.item(i.copy(length = LengthEstimate.CLEARED)), 1)!!
        assertEquals(LengthEstimate.CLEARED, cleared.length)
    }

    @Test fun libraryLengthFilterUsesGameLengths() {
        val g = game(length = igdb(30, 22, 48))
        assertEquals(LibraryQuery.Length.LONG, LibraryQuery.length(g))
        assertEquals(LibraryQuery.Length.SHORT, LibraryQuery.length(game(length = LengthEstimate.manual(150, now))))
        assertEquals(LibraryQuery.Length.UNKNOWN, LibraryQuery.length(game()))
        assertEquals(LibraryQuery.Length.MEDIUM, LibraryQuery.length(game(hours = 3.0, percent = 25)))
    }
}
