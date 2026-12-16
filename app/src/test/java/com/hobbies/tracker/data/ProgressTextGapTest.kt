package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Test-gap pass (2026-12-16): the progress words on cards and widgets ([Progress.main], [Progress.short], [Progress.extra]). */
class ProgressTextGapTest {
    private fun item(type: MediaType, moment: Moment = Moment.entries.first { type in it.types }) = Item(title = "T", type = type, moment = moment)

    @Test fun audiobooks() {
        val a = item(MediaType.AUDIOBOOK).copy(chapter = 3)
        assertEquals("Chapter 3", Progress.main(a))
        assertEquals("Ch 3", Progress.short(a))
        assertNull(Progress.extra(a))
        val b = a.copy(totalChapters = 20, minutesLeft = 125)
        assertEquals("Chapter 3 of 20", Progress.main(b))
        assertEquals("Ch 3 · 2h 5m left", Progress.short(b))
        assertEquals("2h 5m left", Progress.extra(b))
        assertEquals("Ch 3/20", Progress.short(b.copy(minutesLeft = null)))
    }

    @Test fun ebooks() {
        val e = item(MediaType.EBOOK)
        assertEquals("Not started", Progress.main(e))
        assertEquals("0%", Progress.short(e))
        val r = e.copy(percent = 42, minutesLeft = 60)
        assertEquals("42% read", Progress.main(r))
        assertEquals("42% · 1h left", Progress.short(r))
        assertEquals("1h left", Progress.extra(r))
    }

    @Test fun manga() {
        val m = item(MediaType.MANGA).copy(chapter = 709)
        assertEquals("Chapter 709", Progress.main(m))
        assertEquals("Ch 709", Progress.short(m))
        assertEquals("Ch 709/1400", Progress.short(m.copy(totalChapters = 1400)))
        assertNull(Progress.extra(m.copy(minutesLeft = 5)))
    }

    @Test fun games() {
        val g = item(MediaType.GAME)
        assertEquals("Not started", Progress.main(g))
        assertEquals("45m played", Progress.short(g.copy(hoursPlayed = 0.75)))
        assertEquals("12h played · 30%", Progress.main(g.copy(hoursPlayed = 12.0, percent = 30)))
        assertEquals("1h 30m played", Progress.short(g.copy(hoursPlayed = 1.5)))
        // KNOWN (DEFERRED "Test-gap pass" T-1, cosmetic): minutes are rounded after the hours are cut off, so 1.999 h
        // reads "1h 60m played" instead of "2h played". Pinned as it is today; a later fix changes this line on purpose.
        assertEquals("1h 60m played", Progress.hours(1.999))
        assertEquals("Not started", Progress.hours(-1.0))
    }

    @Test fun `series and anime`() {
        val s = item(MediaType.SERIES).copy(season = 2, episode = 4, seasonEpisodes = "10,8")
        assertEquals("Season 2 · Episode 4 of 8", Progress.main(s))
        assertEquals("S2 E4/8", Progress.short(s))
        val a = item(MediaType.ANIME).copy(episode = 3)
        // A one-season anime leaves the season out; a series always shows it.
        assertEquals("Episode 3", Progress.main(a))
        assertEquals("Season 1 · Episode 3", Progress.main(a.copy(type = MediaType.SERIES)))
        assertEquals("Season 1 · Episode 3 of 12", Progress.main(a.copy(seasonEpisodes = "12,12")))
        assertEquals("S1 E3", Progress.short(a))
        // A season without a known count shows no "of".
        assertEquals("S3 E1", Progress.short(s.copy(season = 3, episode = 1)))
    }

    @Test fun durations() {
        assertEquals("0m", Progress.duration(0))
        assertEquals("59m", Progress.duration(59))
        assertEquals("1h", Progress.duration(60))
        assertEquals("25h 1m", Progress.duration(1501))
    }
}
