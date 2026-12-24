package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** D970-D973: start first, log after; the game timer on the button; "Done by"; Up next top 3. */
class StartFirstTest {
    private val show = Item(id = 7, title = "Show", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 1, episode = 4, seasonEpisodes = "10")
    private val t0 = 1_000_000_000_000L

    @Test fun onlyMihonAndNuvioOpenTheirApp() {
        assertTrue(StartFirst.opensApp(Moment.QUICK)); assertTrue(StartFirst.opensApp(Moment.BEDTIME))
        listOf(Moment.CAR, Moment.KOBO, Moment.DECK, Moment.BIG_SCREEN).forEach { assertFalse(it.name, StartFirst.opensApp(it)) }
        assertTrue(StartFirst.timesOnButton(Moment.DECK)); assertTrue(StartFirst.timesOnButton(Moment.BIG_SCREEN))
        assertFalse(StartFirst.timesOnButton(Moment.KOBO))
    }

    @Test fun asksWhenNothingMoved() {
        val away = StartFirst.Away(7, t0, StartFirst.mark(show))
        assertEquals(StartFirst.Outcome.Ask(show), StartFirst.onReturn(away, show, t0 + 30 * 60_000L))
    }

    @Test fun traktAlreadyCountedIsReportedNotAskedAgain() {
        val away = StartFirst.Away(7, t0, StartFirst.mark(show))
        val moved = show.copy(episode = 5)
        val o = StartFirst.onReturn(away, moved, t0 + 30 * 60_000L)
        assertTrue(o is StartFirst.Outcome.Counted)
        assertEquals("Season 1 · Episode 5 of 10", (o as StartFirst.Outcome.Counted).now)
    }

    @Test fun aFilledInTotalIsNotProgress() {
        val away = StartFirst.Away(7, t0, StartFirst.mark(show))
        assertEquals(StartFirst.Outcome.Ask(show.copy(seasonEpisodes = "12", title = "Renamed")),
            StartFirst.onReturn(away, show.copy(seasonEpisodes = "12", title = "Renamed"), t0 + 30 * 60_000L))
    }

    @Test fun anAnswerCountsOnlyWhenNothingMovedSinceTheQuestion() {
        val asked = StartFirst.mark(show)
        assertTrue(StartFirst.stillAsked(asked, show))
        assertFalse(StartFirst.stillAsked(asked, show.copy(episode = 5))) // Trakt from the TV landed while the question was open
        assertFalse(StartFirst.stillAsked(asked, null))
        assertFalse(StartFirst.stillAsked(asked, show.copy(status = Status.FINISHED)))
        assertEquals("trakt", StartFirst.source(Moment.BEDTIME)); assertEquals("anilist", StartFirst.source(Moment.QUICK))
        assertNull(StartFirst.source(Moment.DECK))
        assertTrue(StartFirst.dockHasTimer(Moment.DECK)); assertFalse(StartFirst.dockHasTimer(Moment.QUICK))
    }

    @Test fun tooShortTooLongOrAnotherTitleAsksNothing() {
        val away = StartFirst.Away(7, t0, StartFirst.mark(show))
        assertEquals(StartFirst.Outcome.None, StartFirst.onReturn(away, show, t0 + 20_000L))
        assertEquals(StartFirst.Outcome.None, StartFirst.onReturn(away, show, t0 + StartFirst.MAX_AWAY_MS + 1))
        assertEquals(StartFirst.Outcome.None, StartFirst.onReturn(away, show.copy(id = 8), t0 + 30 * 60_000L))
        assertEquals(StartFirst.Outcome.None, StartFirst.onReturn(away, null, t0 + 30 * 60_000L))
        assertEquals(StartFirst.Outcome.None, StartFirst.onReturn(null, show, t0 + 30 * 60_000L))
        assertEquals(StartFirst.Outcome.None, StartFirst.onReturn(away, show.copy(status = Status.UP_NEXT), t0 + 30 * 60_000L))
        assertEquals(StartFirst.Outcome.None, StartFirst.onReturn(away, show.copy(status = Status.ON_HOLD, shelf = Shelf.SOMEDAY), t0 + 30 * 60_000L))
    }

    @Test fun choicesAndWords() {
        assertEquals(listOf("+1 episode" to 1.0, "+2 episodes" to 2.0), StartFirst.choices(MediaType.ANIME))
        assertEquals(listOf("+1 chapter" to 1.0, "+2 chapters" to 2.0), StartFirst.choices(MediaType.MANGA))
        assertEquals("▶ Watch in Nuvio", StartFirst.openWords(Moment.BEDTIME, "Show", named = false))
        assertEquals("▶ Read in Mihon", StartFirst.openWords(Moment.QUICK, "One Piece", named = false))
        assertEquals("▶ Mihon · One Piece", StartFirst.openWords(Moment.QUICK, "One Piece", named = true))
        assertEquals("0:00:00", StartFirst.elapsed(-5))
        assertEquals("1:02:03", StartFirst.elapsed((3600 + 120 + 3) * 1000L))
    }

    @Test fun doneByIsTheNextEpisodesEnd() {
        val utc = ZoneId.of("UTC")
        val at2230 = java.time.ZonedDateTime.of(2026, 12, 24, 22, 30, 0, 0, utc).toInstant().toEpochMilli()
        assertEquals("23:15", DoneBy.clock(show, at2230, utc)) // series default 45 min
        assertEquals("Done by 22:54", DoneBy.line(show.copy(type = MediaType.ANIME, episodeMinutes = 24), at2230, utc))
        // Past midnight it wraps to the next day's clock.
        assertEquals("00:15", DoneBy.clock(show.copy(episodeMinutes = 105), at2230, utc))
    }

    @Test fun doneByOnlyForAShowWithANextEpisode() {
        val now = t0
        assertNull(DoneBy.clock(show.copy(episode = 10), now)) // last season done, nothing next
        assertNull(DoneBy.clock(show.copy(status = Status.UP_NEXT), now))
        assertNull(DoneBy.clock(Item(id = 1, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE), now))
        assertNull(DoneBy.clock(Item(id = 2, title = "G", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE), now))
        // No own length (0 = unknown): the type's usual length, so Done by still shows.
        assertEquals(DoneBy.clock(show, now), DoneBy.clock(show.copy(episodeMinutes = 0), now))
    }

    @Test fun upNextShowsTopThreePerMomentAndKeepsEverything() {
        fun q(id: Long, m: Moment, order: Int) = Item(id = id, title = "T$id", type = m.defaultType, moment = m, status = Status.UP_NEXT, queueOrder = order)
        val now = Item(id = 100, title = "Now", type = MediaType.EBOOK, moment = Moment.KOBO, status = Status.ACTIVE)
        val kobo = (1..6).map { q(it.toLong(), Moment.KOBO, 7 - it) } // stored out of order on purpose
        val bed = (11..12).map { q(it.toLong(), Moment.BEDTIME, it) }
        val all = listOf(now) + kobo + bed
        val (shown, later) = UpNextFold.split(all)
        assertEquals(all.size, shown.size + later.size)
        assertEquals(setOf(1L, 2L, 3L), later.map { it.id }.toSet()) // queueOrder 6, 5, 4 are the back of the queue
        assertTrue(shown.any { it.id == 100L }); assertTrue(shown.containsAll(bed))
        assertEquals("Later (3)", UpNextFold.label(3, open = false))
        val (s2, l2) = UpNextFold.split(bed + now)
        assertEquals(bed + now, s2); assertTrue(l2.isEmpty())
    }
}
