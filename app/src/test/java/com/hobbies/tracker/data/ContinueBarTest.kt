package com.hobbies.tracker.data

import com.hobbies.tracker.rpg.Rpg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ContinueBarTest {

    private fun manga(ch: Int) = Item(id = 1, title = "Hajime no Ippo", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = ch)

    // ---------- story lines ----------

    @Test fun mangaStoryNamesTheNextChapter() {
        assertEquals("Chapter 732", Suggest.nextStep(manga(731)))
        assertEquals("Chapter 732 · about 6 min", Suggest.story(manga(731)))
    }

    @Test fun seriesRollsOverToTheNextSeason() {
        val boys = Item(id = 2, title = "The Boys", type = MediaType.SERIES, moment = Moment.BEDTIME, season = 4, episode = 8, seasonEpisodes = "8,8,8,8,8")
        assertEquals("S5 E1", Suggest.nextStep(boys))
        assertEquals("S5 E2", Suggest.nextStep(boys.copy(season = 5, episode = 1)))
        // Last season finished: stays in that season (the app asks if it's done).
        assertEquals("S5 E9", Suggest.nextStep(boys.copy(season = 5, episode = 8)))
    }

    @Test fun episodeMinutesUseTheShowLength() {
        val ep = Item(id = 3, title = "Frieren", type = MediaType.ANIME, moment = Moment.BEDTIME, episode = 3, episodeMinutes = 24)
        assertEquals("S1 E4 · about 24 min", Suggest.story(ep))
    }

    @Test fun gamesAndBooksGetAFriendlyLine() {
        val game = Item(id = 4, title = "FF", type = MediaType.GAME, moment = Moment.DECK)
        assertEquals("First session", Suggest.nextStep(game))
        assertTrue(Suggest.story(game.copy(hoursPlayed = 3.5)).startsWith("3h 30m played"))
        val book = Item(id = 5, title = "Book", type = MediaType.EBOOK, moment = Moment.KOBO, percent = 40)
        assertEquals("40% read", Suggest.nextStep(book))
    }

    // ---------- scroll pop-up by time of day ----------

    @Test fun popUpOffersMangaByDay() {
        assertEquals(Moment.QUICK, Suggest.interceptMoment(LocalTime.of(12, 0), 22, 30, hasKobo = true))
        assertEquals(Moment.QUICK, Suggest.interceptMoment(LocalTime.of(22, 29), 22, 30, hasKobo = true))
        assertEquals(Moment.QUICK, Suggest.interceptMoment(LocalTime.of(4, 0), 22, 30, hasKobo = true))
    }

    @Test fun popUpOffersKoboOrSleepAfterBedtime() {
        assertEquals(Moment.KOBO, Suggest.interceptMoment(LocalTime.of(22, 30), 22, 30, hasKobo = true))
        assertEquals(Moment.KOBO, Suggest.interceptMoment(LocalTime.of(1, 15), 22, 30, hasKobo = true))
        assertEquals(Moment.BEDTIME, Suggest.interceptMoment(LocalTime.of(23, 45), 22, 30, hasKobo = false))
        assertEquals(Moment.BEDTIME, Suggest.interceptMoment(LocalTime.of(3, 59), 22, 30, hasKobo = false))
    }

    // ---------- quests ----------

    @Test fun questTextNamesTheTitleButIdsStayTheSame() {
        val day = LocalDate.of(2026, 11, 29)
        val active = Moment.entries.toSet()
        val plain = Rpg.quests(day, emptyList(), active)
        val titles = mapOf(Moment.QUICK to "Hajime no Ippo", Moment.CAR to "Dungeon Crawler Carl: Book 1", Moment.BEDTIME to "The Boys",
            Moment.DECK to "Final Fantasy Resonance", Moment.BIG_SCREEN to "Grand Theft Auto 6", Moment.KOBO to "Project Hail Mary")
        val story = Rpg.quests(day, emptyList(), active, titles)
        assertEquals(plain.map { it.id }, story.map { it.id })
        assertEquals(plain.map { it.target }, story.map { it.target })
        story.zip(plain).forEach { (s, p) ->
            if (s.text != p.text) assertTrue(s.text, titles.values.any { Rpg.shortTitle(it) in s.text })
        }
        assertTrue(story.none { "Book 1" in it.text })
    }

    @Test fun shortTitleDropsSubtitles() {
        assertEquals("Dungeon Crawler Carl", Rpg.shortTitle("Dungeon Crawler Carl: Book 2"))
        assertEquals("Hajime no Ippo", Rpg.shortTitle("Hajime no Ippo"))
    }
}
