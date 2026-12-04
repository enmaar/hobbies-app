package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B13: season vs series, unknown vs zero completion, playtime for unknown games, current vs next episode. */
class ProgressViewTest {
    private fun show(season: Int, ep: Int, counts: String?, type: MediaType = MediaType.SERIES) =
        ProgressView.of(Item(id = 1, title = "Show", type = type, moment = Moment.BEDTIME, status = Status.ACTIVE, season = season, episode = ep, seasonEpisodes = counts))

    @Test fun theBarIsTheSeasonAndTheSeriesIsItsOwnLine() {
        val v = show(2, 3, "8,8,8,8,8")
        assertEquals("Season 2 · Episode 3 of 8", v.main)
        assertEquals(3f / 8, v.fraction!!, 0.0001f)
        assertEquals("This season (S2): 3 of 8 episodes · 38%", v.barLabel)
        assertEquals("Whole series: 11 of 40 episodes · 28%", v.extra)
        assertEquals(Completion.KNOWN, v.completion)
    }

    @Test fun currentAndNextEpisodeAreNamedTheSameWayEverywhere() {
        val v = show(2, 3, "8,8,8")
        assertEquals("Watched S2 E3", v.current)
        assertEquals("Next episode: S2 E4", v.next)
        assertEquals("S2 E3 of 8 · next E4", v.short)
    }

    @Test fun seasonTransitionPointsToTheNewSeason() {
        val v = show(4, 8, "8,8,8,8,8")
        assertEquals("Next episode: S5 E1 (new season)", v.next)
        assertEquals("S4 done · next S5 E1", v.short)
        assertEquals(1f, v.fraction!!, 0f)
        val last = show(5, 8, "8,8,8,8,8")
        assertNull(last.next)
        assertEquals("S5 E8 · all caught up", last.short)
        assertEquals("Whole series: 40 of 40 episodes · 100%", last.extra)
        // A new season just started: the season before is finished, nothing watched in this one yet.
        val start = show(3, 0, "8,8,8")
        assertEquals("Season 2 finished", start.current)
        assertEquals("Next episode: S3 E1", start.next)
        assertEquals(0f, start.fraction!!, 0f)
    }

    @Test fun anOngoingSeriesWithoutEpisodeCountsIsUnknownNotZero() {
        val v = show(3, 5, null)
        assertNull(v.fraction)
        assertEquals(Completion.UNKNOWN, v.completion)
        assertEquals("This season (S3): length unknown", v.barLabel)
        assertEquals("Whole series: total unknown", v.extra)
        assertEquals("Season 3 · Episode 5", v.main)
        // Seasons known only up to an earlier one: the current season and the series are unknown.
        val beyond = show(4, 2, "10,10")
        assertNull(beyond.fraction)
        assertEquals("Whole series: total unknown", beyond.extra)
    }

    @Test fun notStartedIsZeroNotUnknown() {
        val v = show(1, 0, "12", MediaType.ANIME)
        assertEquals(Completion.ZERO, v.completion)
        assertEquals(0f, v.fraction!!, 0f)
        assertNull(v.current)
        assertEquals("Next episode: S1 E1", v.next)
        assertEquals("Episode 0 of 12", v.main)
        assertNull(v.extra)
        assertEquals(Completion.ZERO, show(1, 0, null, MediaType.ANIME).completion)
    }

    @Test fun gamesShowPlaytimeWhenCompletionIsUnknown() {
        fun game(h: Double, p: Int) = ProgressView.of(Item(id = 2, title = "RPG", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, hoursPlayed = h, percent = p))
        val unknown = game(12.5, 0)
        assertEquals("12h 30m played", unknown.main)
        assertNull(unknown.fraction)
        assertEquals(Completion.UNKNOWN, unknown.completion)
        assertEquals("Completion unknown · 12h 30m played", unknown.barLabel)
        val known = game(12.5, 34)
        assertEquals("34% complete", known.main)
        assertEquals("12h 30m played", known.extra)
        assertEquals(0.34f, known.fraction!!, 0.0001f)
        val zero = game(0.0, 0)
        assertEquals(Completion.ZERO, zero.completion)
        assertEquals("Not started", zero.main)
        assertEquals(0f, zero.fraction!!, 0f)
    }

    @Test fun chaptersWithAndWithoutATotal() {
        fun manga(c: Int, total: Int?) = ProgressView.of(Item(id = 3, title = "Manga", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = c, totalChapters = total))
        val open = manga(731, null)
        assertEquals("Chapter 731", open.main)
        assertNull(open.fraction)
        assertEquals("Total chapters unknown", open.barLabel)
        assertEquals("Read chapter 731", open.current)
        assertEquals("Next chapter: 732", open.next)
        val known = manga(4, 30)
        assertEquals("Chapter 4 of 30", known.main)
        assertEquals("13% read", known.barLabel)
        val zero = manga(0, 30)
        assertEquals(Completion.ZERO, zero.completion)
        assertEquals("Not started · 30 chapters", zero.main)
        assertEquals("Not started · 0%", zero.barLabel)
        assertNull(manga(30, 30).next)
    }

    @Test fun booksUseTimeLeftAndPercent() {
        val audio = ProgressView.of(Item(id = 4, title = "Book", type = MediaType.AUDIOBOOK, moment = Moment.CAR, status = Status.ACTIVE, chapter = 4, totalChapters = 30, minutesLeft = 300, totalMinutes = 600))
        assertEquals(0.5f, audio.fraction!!, 0.0001f)
        assertEquals("5h left", audio.extra)
        assertEquals("50% listened", audio.barLabel)
        assertEquals("Ch 4/30 · 5h left", audio.short)
        val ebook = ProgressView.of(Item(id = 5, title = "E", type = MediaType.EBOOK, moment = Moment.KOBO, status = Status.ACTIVE, percent = 0))
        assertEquals(Completion.ZERO, ebook.completion)
        assertEquals("Not started", ebook.main)
    }

    // ---------- B13 closeout ----------

    @Test fun theSeasonBarAndTheSeriesFigureAreNamedDifferently() {
        val v = show(2, 3, "8,8,8")
        assertTrue(v.barLabel.startsWith("This season (S2): "))
        assertTrue(v.extra!!.startsWith("Whole series: "))
        // The bar is the season's share, never the series' share.
        assertEquals(3f / 8, v.fraction!!, 0.0001f)
        // A single-season anime has no separate series line and no season prefix.
        val one = show(1, 5, "12", MediaType.ANIME)
        assertEquals("5 of 12 episodes · 42%", one.barLabel)
        assertNull(one.extra)
    }

    @Test fun incompleteSeasonCountsNeverShiftOrInventATotal() {
        // Seasons 1 and 2 known, season 3 (the current one) not yet: watched so far is known, the total isn't.
        val partial = show(3, 2, "10,10")
        assertEquals(Completion.UNKNOWN, partial.completion)
        assertNull(partial.fraction)
        assertEquals("Whole series: 22 episodes watched · total unknown", partial.extra)
        // A gap ("?") in an earlier season: no watched count and no total, rather than a wrong one.
        val gap = show(3, 2, "8,?,8")
        assertEquals("Whole series: total unknown", gap.extra)
        // A gap in a later season: the current season is fine, the total is unknown.
        val later = show(1, 4, "8,?")
        assertEquals("This season (S1): 4 of 8 episodes · 50%", later.barLabel)
        assertEquals("Whole series: 4 episodes watched · total unknown", later.extra)
    }

    @Test fun aGapInTheSeasonCountsIsUsedByPositionEverywhere() {
        // B13-C01: "8,?,12" = S1 8 episodes, S2 unknown, S3 12. Never "S2 of 12" or "S3 unknown".
        assertEquals(listOf(8, null, 12), ProgressView.bySeason("8,?,12"))
        assertEquals(listOf(8, null, 12), ProgressView.bySeason("8, ,12"))
        assertEquals(emptyList<Int?>(), ProgressView.bySeason(""))

        // Season 1 finished: the next episode is the new season, even though its length is unknown.
        val s1 = show(1, 8, "8,?,12")
        assertEquals("Season 1 · Episode 8 of 8", s1.main)
        assertEquals("Next episode: S2 E1 (new season)", s1.next)
        assertEquals("S1 done · next S2 E1", s1.short)

        // Season 2: unknown length. No "of N", no fill, never "done", and the next episode stays in season 2.
        val s2 = show(2, 5, "8,?,12")
        assertEquals("Season 2 · Episode 5", s2.main)
        assertEquals(Completion.UNKNOWN, s2.completion)
        assertNull(s2.fraction)
        assertEquals("This season (S2): length unknown", s2.barLabel)
        assertEquals("Next episode: S2 E6", s2.next)
        assertEquals("S2 E5 · next E6", s2.short)
        assertEquals("Whole series: 13 episodes watched · total unknown", s2.extra)

        // Season 3: 12 episodes (by position, not shifted onto season 2).
        val s3 = show(3, 4, "8,?,12")
        assertEquals("Season 3 · Episode 4 of 12", s3.main)
        assertEquals(4f / 12, s3.fraction!!, 0.0001f)
        assertEquals("This season (S3): 4 of 12 episodes · 33%", s3.barLabel)
        assertEquals("Next episode: S3 E5", s3.next)
        assertEquals("Whole series: total unknown", s3.extra)

        // Season 3 is the final season: finishing it is "all caught up", with no next episode.
        val end = show(3, 12, "8,?,12")
        assertNull(end.next)
        assertEquals("S3 E12 · all caught up", end.short)
        assertEquals(1f, end.fraction!!, 0f)

        // The final season itself has an unknown length: it never ends on its own, and the next episode stays in it.
        val openEnd = show(3, 7, "8,8,?")
        assertEquals("Next episode: S3 E8", openEnd.next)
        assertEquals("This season (S3): length unknown", openEnd.barLabel)
        assertEquals("Whole series: 23 episodes watched · total unknown", openEnd.extra)
    }

    @Test fun zeroAndUnknownAreTheSameRuleForEveryKind() {
        // Zero: an empty bar (0 %) that says "Not started", whether or not the length is known.
        for (v in listOf(show(1, 0, "12", MediaType.ANIME), show(1, 0, null, MediaType.ANIME), show(1, 0, "8,8"))) {
            assertEquals(Completion.ZERO, v.completion)
            assertEquals(0f, v.fraction!!, 0f)
            assertTrue(v.barLabel, v.barLabel.startsWith("Not started · "))
        }
        assertEquals("Not started · 0 of 12 episodes · 0%", show(1, 0, "12", MediaType.ANIME).barLabel)
        assertEquals("Not started · 0% · length unknown", show(1, 0, null, MediaType.ANIME).barLabel)
        // Unknown: no fill at all, and the label says what is unknown.
        val unknown = show(2, 4, null)
        assertEquals(Completion.UNKNOWN, unknown.completion)
        assertNull(unknown.fraction)
        assertTrue(unknown.barLabel.endsWith("length unknown"))
        // Started but at the start of a new season: known 0 %, not "not started".
        val newSeason = show(3, 0, "8,8,8")
        assertEquals(Completion.KNOWN, newSeason.completion)
        assertEquals("This season (S3): 0 of 8 episodes · 0%", newSeason.barLabel)
    }
}
