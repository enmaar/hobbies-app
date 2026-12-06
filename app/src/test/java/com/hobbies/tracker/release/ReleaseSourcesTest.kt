package com.hobbies.tracker.release

import com.hobbies.tracker.data.Certainty
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.ReleaseLink
import com.hobbies.tracker.data.ReleaseProblem
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.Lengths
import com.hobbies.tracker.net.LookupError
import com.hobbies.tracker.net.ReleaseResult
import com.hobbies.tracker.net.ReleaseSources
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime

/** B25 (D86): provider answers parsed from recorded-shape fixtures; failures mapped to calm states (no network). */
class ReleaseSourcesTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private val now = ZonedDateTime.of(2026, 12, 8, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    /** Answers by URL prefix; a Throwable value is thrown (offline, refused key …). */
    private class FakeFetch(val answers: Map<String, Any>) : Fetch {
        val calls = mutableListOf<String>()
        private fun answer(url: String): String {
            calls += url
            val a = answers.entries.firstOrNull { url.startsWith(it.key) }?.value ?: throw LookupError("not found", notFound = true)
            if (a is Throwable) throw a
            return a as String
        }
        override fun get(url: String) = answer(url)
        override fun post(url: String, body: String) = answer(url)
        override fun post(url: String, body: String, headers: Map<String, String>, contentType: String) = answer(url)
    }

    private fun src(vararg a: Pair<String, Any>) = ReleaseSources(FakeFetch(mapOf(*a)), { now }, { zone })
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
    private val keys = Lengths.Keys()

    // ------------------------------------------------------------------ AniList

    @Test fun aniListAiringShowHasConfirmedNextEpisode() {
        val r = src("https://graphql.anilist.co" to """{"data":{"Media":{"title":{"romaji":"Sousou no Frieren","english":"Frieren"},"status":"RELEASING","episodes":28,"nextAiringEpisode":{"episode":8,"airingAt":1765465200}}}}""")
            .check(ReleaseLink("anilist", "154587"), keys) as ReleaseResult.Ok
        assertEquals(7, r.info.out)
        assertEquals("Episode 7", r.info.latest)
        assertEquals("Episode 8", r.info.next?.label)
        assertEquals(1765465200_000L, r.info.next?.at)
        assertEquals(Certainty.CONFIRMED, r.info.next?.certainty)
        assertFalse(r.info.ended)
    }

    @Test fun aniListFinishedAndNotYetReleased() {
        val s = src()
        val done = s.aniOne(obj("""{"status":"FINISHED","episodes":12,"nextAiringEpisode":null}"""))
        assertEquals(12, done.out); assertTrue(done.ended); assertNull(done.next)
        val soon = s.aniOne(obj("""{"status":"NOT_YET_RELEASED","episodes":null}"""))
        assertEquals(0, soon.out); assertNull(soon.latest)
        val cancelled = s.aniOne(obj("""{"status":"CANCELLED","episodes":3}"""))
        assertTrue(cancelled.cancelled)
        assertNull(cancelled.out)                                                                   // F03: not "3 aired"
    }

    /** B25 closeout F03: a planned episode count is not an aired count while the show still airs or is on a break. */
    @Test fun aniListPlannedCountIsNotAiredWithoutNextAiring() {
        val s = src()
        val airing = s.aniOne(obj("""{"status":"RELEASING","episodes":24,"nextAiringEpisode":null}"""))
        assertNull(airing.out); assertNull(airing.latest); assertNull(airing.next)
        val hiatus = s.aniOne(obj("""{"status":"HIATUS","episodes":12}"""))
        assertNull(hiatus.out)
        val unknown = s.aniOne(obj("""{"episodes":12}"""))
        assertNull(unknown.out)
    }

    // ------------------------------------------------------------------ TVmaze

    private val boys = """{"id":15299,"name":"The Boys","status":"Running","_embedded":{
        "previousepisode":{"season":5,"number":2,"airdate":"2026-12-04","airstamp":"2026-12-04T07:00:00+00:00"},
        "nextepisode":{"season":5,"number":3,"airdate":"2026-12-11","airstamp":"2026-12-11T07:00:00+00:00"}}}"""
    private val boysSeasons = """[{"number":1,"episodeOrder":8},{"number":2,"episodeOrder":8},{"number":3,"episodeOrder":8},{"number":4,"episodeOrder":8},{"number":5,"episodeOrder":8}]"""

    @Test fun tvMazeLatestNextAndSeasons() {
        val r = src("https://api.tvmaze.com/shows/15299/seasons" to boysSeasons, "https://api.tvmaze.com/shows/15299" to boys)
            .check(ReleaseLink("tvmaze", "15299"), keys) as ReleaseResult.Ok
        assertEquals(listOf(8, 8, 8, 8, 2), r.info.perSeason)
        assertEquals(34, r.info.out)
        assertEquals("S5 E2", r.info.latest)
        assertEquals("S5 E3", r.info.next?.label)
        assertEquals(ZonedDateTime.of(2026, 12, 11, 8, 0, 0, 0, zone).toInstant().toEpochMilli(), r.info.next?.at)
        assertEquals(Certainty.CONFIRMED, r.info.next?.certainty)
    }

    @Test fun tvMazeRunningWithoutANextEpisodeIsTbaAndEndedIsEnded() {
        val s = src()
        val tba = s.tvOne(obj("""{"status":"Running","_embedded":{"previousepisode":{"season":1,"number":6}}}"""), null)
        assertEquals("Next episode", tba.next?.label); assertEquals(Certainty.TBA, tba.next?.certainty)
        assertEquals(listOf(6), tba.perSeason)
        val ended = s.tvOne(obj("""{"status":"Ended","_embedded":{"previousepisode":{"season":2,"number":10}}}"""), Json.parseToJsonElement("""[{"number":1,"episodeOrder":10},{"number":2,"episodeOrder":10}]""") as JsonArray)
        assertTrue(ended.ended); assertNull(ended.next); assertEquals(20, ended.out)
        // An earlier season without an episode count: the total isn't trusted (no false "new").
        val gap = s.tvOne(obj("""{"status":"Running","_embedded":{"previousepisode":{"season":3,"number":1}}}"""), Json.parseToJsonElement("""[{"number":1,"episodeOrder":10},{"number":2,"episodeOrder":null}]""") as JsonArray)
        assertNull(gap.out)
        // Only the air date known: confirmed day without a time.
        val day = s.tvOne(obj("""{"status":"Running","_embedded":{"nextepisode":{"season":2,"number":1,"airdate":"2027-01-15","airstamp":null}}}"""), null)
        assertEquals("2027-01-15", day.next?.day); assertNull(day.next?.at)
    }

    // ------------------------------------------------------------------ MangaUpdates

    @Test fun mangaUpdatesLatestChapterIsReported() {
        val r = src("https://api.mangaupdates.com/v1/series/15" to """{"series_id":15,"title":"Hajime no Ippo","latest_chapter":1475,"completed":false}""")
            .check(ReleaseLink("mu", "15"), keys) as ReleaseResult.Ok
        assertEquals(1475, r.info.out)
        assertEquals("Chapter 1475", r.info.latest)
        assertEquals(Certainty.REPORTED, r.info.certainty)
        assertNull(r.info.next)
    }

    // ------------------------------------------------------------------ games

    @Test fun steamDatesConfirmedEstimatedOrTba() {
        val s = src()
        assertEquals("2027-03-12", s.steamDate("12 Mar, 2027").day)
        assertEquals("2027-03-12", s.steamDate("Mar 12, 2027").day)
        assertEquals(Certainty.CONFIRMED, s.steamDate("Sep 4, 2025").certainty)
        assertEquals(Certainty.ESTIMATED, s.steamDate("Q2 2027").certainty)
        assertEquals("Q2 2027", s.steamDate("Q2 2027").text)
        assertEquals(Certainty.ESTIMATED, s.steamDate("2027").certainty)
        assertEquals(Certainty.ESTIMATED, s.steamDate("March 2027").certainty)
        assertEquals(Certainty.TBA, s.steamDate("Coming soon").certainty)
        assertEquals(Certainty.TBA, s.steamDate("To be announced").certainty)
        assertEquals(Certainty.TBA, s.steamDate(null).certainty)
    }

    @Test fun steamComingSoonAndReleased() {
        val soon = src("https://store.steampowered.com/api/appdetails" to """{"1030300":{"success":true,"data":{"name":"Hollow Knight: Silksong","release_date":{"coming_soon":true,"date":"Q2 2027"}}}}""")
            .check(ReleaseLink("steam", "1030300"), keys) as ReleaseResult.Ok
        assertEquals(false, soon.info.released); assertEquals("Q2 2027", soon.info.date?.text)
        val out = src("https://store.steampowered.com/api/appdetails" to """{"1030300":{"success":true,"data":{"release_date":{"coming_soon":false,"date":"4 Sep, 2025"}}}}""")
            .check(ReleaseLink("steam", "1030300"), keys) as ReleaseResult.Ok
        assertEquals(true, out.info.released)
        val gone = src("https://store.steampowered.com/api/appdetails" to """{"1030300":{"success":false}}""").check(ReleaseLink("steam", "1030300"), keys)
        assertEquals(ReleaseResult.Failed(ReleaseProblem.NOT_FOUND), gone)
    }

    @Test fun rawgAndIgdbDates() {
        val s = src()
        val tba = s.rawgOne(obj("""{"name":"GTA VI","released":null,"tba":true}"""))
        assertEquals(false, tba.released); assertEquals(Certainty.TBA, tba.date?.certainty)
        val past = s.rawgOne(obj("""{"name":"X","released":"2026-11-01","tba":false}"""))
        assertEquals(true, past.released)
        val future = s.rawgOne(obj("""{"name":"X","released":"2027-05-26","tba":false}"""))
        assertEquals(false, future.released); assertEquals("2027-05-26", future.date?.day)
        // IGDB: 1779753600 = 2026-05-26 (past), 1811289600 = 2027-05-26.
        val exact = s.igdbOne(obj("""{"name":"X","first_release_date":1811289600,"release_dates":[{"date":1811289600,"date_format":0}]}"""))
        assertEquals(Certainty.CONFIRMED, exact.date?.certainty); assertEquals(false, exact.released)
        val quarter = s.igdbOne(obj("""{"name":"X","first_release_date":1811289600,"release_dates":[{"date":1811289600,"category":4}]}"""))
        assertEquals("Q2 2027", quarter.date?.text); assertEquals(Certainty.ESTIMATED, quarter.date?.certainty)
        val tbd = s.igdbOne(obj("""{"name":"X","release_dates":[{"date_format":7}]}"""))
        assertEquals(Certainty.TBA, tbd.date?.certainty)
        val released = s.igdbOne(obj("""{"name":"X","first_release_date":1779753600,"release_dates":[{"date":1779753600,"date_format":0}]}"""))
        assertEquals(true, released.released)
    }

    // ------------------------------------------------------------------ failures (D89)

    @Test fun offlineKeyNotFoundAndOddAnswers() {
        val link = ReleaseLink("anilist", "1")
        assertEquals(ReleaseResult.Failed(ReleaseProblem.OFFLINE), src("https://graphql.anilist.co" to IOException("no network")).check(link, keys))
        assertEquals(ReleaseResult.Failed(ReleaseProblem.OFFLINE), src("https://graphql.anilist.co" to java.net.UnknownHostException("graphql.anilist.co")).check(link, keys))
        assertEquals(ReleaseResult.Failed(ReleaseProblem.NOT_FOUND), src("https://graphql.anilist.co" to LookupError("not found", notFound = true)).check(link, keys))
        assertEquals(ReleaseResult.Failed(ReleaseProblem.ERROR), src("https://graphql.anilist.co" to "<html>oops").check(link, keys))
        assertEquals(ReleaseResult.Failed(ReleaseProblem.ERROR), src("https://graphql.anilist.co" to LookupError("HTTP 500")).check(link, keys))
        // A refused or missing key (token expired / revoked): KEY, never a notification.
        assertEquals(ReleaseResult.Failed(ReleaseProblem.KEY), src().check(ReleaseLink("rawg", "1"), keys))
        assertEquals(ReleaseResult.Failed(ReleaseProblem.KEY), src("https://api.rawg.io" to LookupError("HTTP 401")).check(ReleaseLink("rawg", "1"), Lengths.Keys(rawg = "k")))
        assertEquals(ReleaseResult.Failed(ReleaseProblem.KEY), src("https://id.twitch.tv" to LookupError("HTTP 400")).check(ReleaseLink("igdb", "1"), Lengths.Keys(igdbId = "a", igdbSecret = "b")))
        assertEquals(ReleaseResult.Failed(ReleaseProblem.NOT_FOUND), src().check(ReleaseLink("anilist", "x1"), keys))
        assertEquals(ReleaseResult.Failed(ReleaseProblem.NOT_FOUND), src().check(ReleaseLink("nope", "1"), keys))
    }

    // ------------------------------------------------------------------ Find release info

    @Test fun searchOffersMatchesToConfirm() {
        val s = src(
            "https://graphql.anilist.co" to """{"data":{"Page":{"media":[{"id":154587,"title":{"english":"Frieren"},"status":"RELEASING","startDate":{"year":2023},"episodes":28}]}}}""",
            "https://api.tvmaze.com/search/shows" to """[{"show":{"id":15299,"name":"The Boys","premiered":"2019-07-26","status":"Running","webChannel":{"name":"Prime Video"}}}]""",
            "https://api.mangaupdates.com/v1/series/search" to """{"results":[{"record":{"series_id":15,"title":"Hajime no Ippo","year":"1989","type":"Manga"}}]}""",
            "https://store.steampowered.com/api/storesearch" to """{"items":[{"id":1030300,"name":"Hollow Knight: Silksong"}]}""",
        )
        assertEquals(ReleaseLink("anilist", "154587", "Frieren"), s.search("Frieren", MediaType.ANIME, keys).single().link)
        assertEquals("TVmaze · 2019 · Prime Video · Running", s.search("The Boys", MediaType.SERIES, keys).single().detail)
        assertEquals(ReleaseLink("mu", "15", "Hajime no Ippo"), s.search("Ippo", MediaType.MANGA, keys).single().link)
        assertEquals("steam", s.search("Silksong", MediaType.GAME, keys).single().link.provider)
        assertTrue(s.search("x", MediaType.AUDIOBOOK, keys).isEmpty())
        assertTrue(src("https://graphql.anilist.co" to IOException("x")).search("x", MediaType.ANIME, keys).isEmpty())
    }
}
