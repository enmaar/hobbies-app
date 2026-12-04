package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressStepTest {
    private fun item(type: MediaType, moment: Moment = Moment.QUICK) = Item(id = 1, title = "T", type = type, moment = moment)

    @Test fun mangaAndAudiobookAddChapters() {
        assertEquals(732, stepForward(item(MediaType.MANGA).copy(chapter = 731), 1.0).chapter)
        assertEquals(4, stepForward(item(MediaType.AUDIOBOOK).copy(chapter = 1), 3.0).chapter)
    }

    @Test fun ebookAddsPercentAndStopsAtHundred() {
        assertEquals(5.0, defaultStep(MediaType.EBOOK), 0.0)
        val book = item(MediaType.EBOOK).copy(percent = 12, totalMinutes = 600)
        val next = stepForward(book, 5.0)
        assertEquals(17, next.percent)
        assertEquals(498, next.minutesLeft)
        assertEquals(100, stepForward(book.copy(percent = 98), 5.0).percent)
    }

    @Test fun gamesAddHours() {
        assertEquals(1.5, stepForward(item(MediaType.GAME).copy(hoursPlayed = 1.0), 0.5).hoursPlayed, 0.0001)
    }

    @Test fun episodesRollOverToTheNextSeason() {
        val boys = item(MediaType.SERIES, Moment.BEDTIME).copy(season = 1, episode = 8, seasonEpisodes = "8,8")
        val next = stepForward(boys, 1.0)
        assertEquals(2, next.season)
        assertEquals(1, next.episode)
        // Last season: the episode number just goes up.
        val last = stepForward(boys.copy(season = 2, episode = 8), 1.0)
        assertEquals(2, last.season)
        assertEquals(9, last.episode)
    }

    @Test fun unknownSeasonLengthJustCountsUp() {
        val show = item(MediaType.ANIME, Moment.BEDTIME).copy(season = 5, episode = 1)
        val next = stepForward(show, 2.0)
        assertEquals(5, next.season)
        assertEquals(3, next.episode)
    }
}
