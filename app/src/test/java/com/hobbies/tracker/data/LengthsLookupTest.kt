package com.hobbies.tracker.data

import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.Lengths
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * B20 (D63): the length look-ups with FAKE answers shaped like each service's documented answer. Parsing, ranges,
 * confidence and fallbacks only; no claim that the real services answer like this.
 */
class LengthsLookupTest {
    private class FakeFetch(val answers: Map<String, String>) : Fetch {
        val asked = mutableListOf<String>()
        override fun get(url: String): String { asked += url; return answer(url) }
        override fun post(url: String, body: String): String { asked += url; return answer(url) }
        override fun post(url: String, body: String, headers: Map<String, String>, contentType: String): String { asked += url; return answer(url) }
        private fun answer(url: String) = answers.entries.firstOrNull { url.startsWith(it.key) }?.value ?: error("offline")
    }

    private val day = LocalDate.of(2026, 12, 3)
    private fun lengths(f: Fetch) = Lengths(f, { 1_000L }, { day })
    private val igdbKeys = Lengths.Keys(igdbId = "id", igdbSecret = "secret")

    @Test fun igdbTimeToBeatIsARangeInMinutes() = runBlocking {
        val f = FakeFetch(mapOf(
            "https://id.twitch.tv/oauth2/token" to """{"access_token":"t","expires_in":5000,"token_type":"bearer"}""",
            "https://api.igdb.com/v4/games" to """[{"id":7,"name":"Hollow Knight","first_release_date":1487894400}]""",
            "https://api.igdb.com/v4/game_time_to_beats" to """[{"game_id":7,"hastily":97200,"normally":144000,"completely":226800,"count":120}]""",
        ))
        val r = lengths(f).find("Hollow Knight", MediaType.GAME, igdbKeys)
        assertEquals(1, r.size)
        val e = r[0].estimate
        assertEquals(2400, e.minutes); assertEquals(1620, e.low); assertEquals(3780, e.high)
        assertEquals("igdb", e.source); assertEquals(Confidence.HIGH.name, e.confidence)
        assertEquals("2017", r[0].year)
        // The key goes only to Twitch and IGDB, never anywhere else.
        assertTrue(f.asked.all { it.startsWith("https://id.twitch.tv/") || it.startsWith("https://api.igdb.com/") })
    }

    /** DEFERRED P4-04 round 3: a second IGDB search within the token's lifetime reuses it (one token request). */
    @Test fun igdbTokenIsReusedUntilItExpires() = runBlocking {
        val f = FakeFetch(mapOf(
            "https://id.twitch.tv/oauth2/token" to """{"access_token":"t","expires_in":5000,"token_type":"bearer"}""",
            "https://api.igdb.com/v4/games" to """[{"id":7,"name":"Hollow Knight","first_release_date":1487894400}]""",
            "https://api.igdb.com/v4/game_time_to_beats" to """[{"game_id":7,"hastily":97200,"normally":144000,"completely":226800,"count":120}]""",
        ))
        var clock = 1_000L
        val l = Lengths(f, { clock }, { day })
        fun tokenAsks() = f.asked.count { it == Lengths.TOKEN_URL }
        l.find("Hollow Knight", MediaType.GAME, igdbKeys)
        clock += 60_000 // a minute later: still valid
        l.find("Hollow Knight", MediaType.GAME, igdbKeys)
        assertEquals(1, tokenAsks())
        clock += 5_000_000 // past expires_in (minus the 60 s margin): a fresh token
        l.find("Hollow Knight", MediaType.GAME, igdbKeys)
        assertEquals(2, tokenAsks())
    }

    @Test fun gameWithoutKeysLooksNothingUp() = runBlocking {
        val f = FakeFetch(emptyMap())
        assertTrue(lengths(f).find("Hollow Knight", MediaType.GAME, Lengths.Keys()).isEmpty())
        assertTrue(f.asked.isEmpty())
    }

    @Test fun offlineGivesNoCandidatesAndNeverThrows() = runBlocking {
        val f = FakeFetch(emptyMap())
        assertTrue(lengths(f).find("Severance", MediaType.SERIES, Lengths.Keys()).isEmpty())
        assertTrue(lengths(f).find("Frieren", MediaType.ANIME, Lengths.Keys()).isEmpty())
        assertTrue(lengths(f).find("Dune", MediaType.EBOOK, Lengths.Keys()).isEmpty())
    }

    @Test fun rawgPlaytimeIsARoughGuess() = runBlocking {
        val f = FakeFetch(mapOf("https://api.rawg.io/api/games" to """{"results":[{"name":"Celeste","released":"2018-01-25","playtime":9},{"name":"No Time","playtime":0}]}"""))
        val r = lengths(f).find("Celeste", MediaType.GAME, Lengths.Keys(rawg = "k"))
        assertEquals(1, r.size)
        assertEquals(540, r[0].estimate.minutes); assertEquals(Confidence.LOW.name, r[0].estimate.confidence)
    }

    @Test fun tvMazeCountsOnlyAiredRegularEpisodesPerSeason() = runBlocking {
        val f = FakeFetch(mapOf(
            "https://api.tvmaze.com/search/shows" to """[{"score":1,"show":{"id":5,"name":"Slow Horses","status":"Running","averageRuntime":50,"premiered":"2022-04-01"}}]""",
            "https://api.tvmaze.com/shows/5/episodes" to """[
              {"season":1,"airdate":"2022-04-01","type":"regular"},{"season":1,"airdate":"2022-04-08","type":"regular"},
              {"season":2,"airdate":"2022-12-01","type":"regular"},{"season":2,"airdate":"2022-12-02","type":"insignificant_special"},
              {"season":2,"airdate":"2027-01-01","type":"regular"},{"season":2,"airdate":"","type":"regular"}]""",
        ))
        val r = lengths(f).find("Slow Horses", MediaType.SERIES, Lengths.Keys())
        assertEquals(listOf(2, 1), r[0].estimate.episodes)
        assertEquals(150, r[0].estimate.minutes); assertEquals(true, r[0].estimate.ongoing)
    }

    @Test fun tvMazeWithAGapInTheSeasonsIsNotTrusted() = runBlocking {
        val f = FakeFetch(mapOf(
            "https://api.tvmaze.com/search/shows" to """[{"show":{"id":6,"name":"Gap","status":"Ended","runtime":30}}]""",
            "https://api.tvmaze.com/shows/6/episodes" to """[{"season":1,"airdate":"2020-01-01"},{"season":3,"airdate":"2022-01-01"}]""",
        ))
        assertTrue(lengths(f).find("Gap", MediaType.SERIES, Lengths.Keys()).isEmpty())
    }

    @Test fun aniListAiringAnimeCountsAiredEpisodesAndMangaGivesChapters() = runBlocking {
        val anime = FakeFetch(mapOf("https://graphql.anilist.co" to """{"data":{"Page":{"media":[
            {"title":{"romaji":"Kusuriya","english":"The Apothecary Diaries"},"episodes":null,"duration":24,"status":"RELEASING","startDate":{"year":2023},"nextAiringEpisode":{"episode":13}}]}}}"""))
        val a = lengths(anime).find("The Apothecary Diaries", MediaType.ANIME, Lengths.Keys())[0]
        assertEquals(12 * 24, a.estimate.minutes); assertEquals(true, a.estimate.ongoing); assertEquals(24, a.estimate.episodeMinutes)
        assertEquals(listOf(12), a.estimate.episodes); assertEquals(null, a.estimate.planned)
        val manga = FakeFetch(mapOf("https://graphql.anilist.co" to """{"data":{"Page":{"media":[
            {"title":{"romaji":"Hajime no Ippo","english":null},"chapters":null,"status":"RELEASING"},
            {"title":{"romaji":"Monster"},"chapters":162,"status":"FINISHED"}]}}}"""))
        val m = lengths(manga).find("Monster", MediaType.MANGA, Lengths.Keys())
        assertEquals("Monster", m[0].title) // exact title first
        assertEquals(162, m[0].estimate.chapters)
        assertFalse(m[0].estimate.isSet) // the count is the length; the minutes come from Durations
    }

    @Test fun pageCountsAreLowConfidenceRangesForReadingAndListening() = runBlocking {
        val f = FakeFetch(mapOf("https://openlibrary.org/search.json" to """{"docs":[{"title":"Dune","first_publish_year":1965,"number_of_pages_median":400},{"title":"Tiny","number_of_pages_median":5}]}"""))
        val ebook = lengths(f).find("Dune", MediaType.EBOOK, Lengths.Keys())
        assertEquals(1, ebook.size)
        assertEquals(600, ebook[0].estimate.minutes); assertEquals(400, ebook[0].estimate.low); assertEquals(800, ebook[0].estimate.high)
        assertEquals(Confidence.LOW.name, ebook[0].estimate.confidence)
        val audio = lengths(f).find("Dune", MediaType.AUDIOBOOK, Lengths.Keys())
        assertEquals(760, audio[0].estimate.minutes)
    }

    @Test fun anAiringAnimeWithPlannedEpisodesKeepsBothCounts() = runBlocking {
        // Closeout F03: AniList's "episodes" is the planned total; the aired ones are the next to air minus 1.
        val f = FakeFetch(mapOf("https://graphql.anilist.co" to """{"data":{"Page":{"media":[
            {"title":{"english":"Frieren"},"episodes":28,"duration":24,"status":"RELEASING","startDate":{"year":2023},"nextAiringEpisode":{"episode":11}}]}}}"""))
        val a = lengths(f).find("Frieren", MediaType.ANIME, Lengths.Keys())[0]
        assertEquals(listOf(10), a.estimate.episodes)
        assertEquals(28, a.estimate.planned)
        assertEquals("the whole show is the planned episodes", 28 * 24, a.estimate.minutes)
        assertTrue(a.detail.contains("10 episodes out") && a.detail.contains("28 planned"))
    }

    @Test fun applyingAMatchChangesOnlyTheLength() {
        // Closeout F01: your counts are never filled in by a look-up (XP and bosses read them); the counts stay in the length.
        val found = com.hobbies.tracker.net.LengthFound("Show", null, LengthEstimate(500, null, null, "tvmaze", "HIGH", 1, episodes = listOf(10, 8), episodeMinutes = 25), "d")
        val mine = Item(id = 1, title = "Show", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, episodeMinutes = 40)
        assertEquals(mine.copy(length = found.estimate), found.applyTo(mine))
        assertEquals(null, found.applyTo(Item(id = 2, title = "Empty", type = MediaType.SERIES, moment = Moment.BEDTIME)).seasonEpisodes)
    }
}
