package com.hobbies.tracker.net

import com.hobbies.tracker.data.MediaType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test-gap pass (2026-12-16): the title importers behind Add search, "Refresh info" and Quick add ([Metadata.search]) were
 * only partly covered (AniList, Open Library, Google Books, Wikipedia and RAWG had no recorded-answer tests). Synthetic
 * answers only; no network.
 */
class MetadataImportersGapTest {
    /** Answers by address prefix; records every address asked. An unknown address fails like a network error. */
    private class Recorded(private val answers: Map<String, String>) : Fetch {
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val bodies = java.util.Collections.synchronizedList(mutableListOf<String>())
        private fun answer(url: String) = answers.entries.firstOrNull { url.startsWith(it.key) }?.value ?: throw LookupError("offline")
        override fun get(url: String): String { asked += url; return answer(url) }
        override fun post(url: String, body: String): String { asked += url; bodies += body; return answer(url) }
    }

    private val aniList = """{"data":{"Page":{"media":[
        {"id":21,"title":{"romaji":"Sora Kaizoku","english":"Sky Pirates"},"coverImage":{"extraLarge":"https://img/xl.jpg","large":"https://img/l.jpg"},
         "bannerImage":"https://img/banner.jpg","description":"A <i>pirate</i> story &amp; more &quot;fun&quot;\n\n\n\nEnd","episodes":1100,"chapters":null,
         "duration":24,"startDate":{"year":1999},"format":"TV_SHORT","staff":{"nodes":[{"name":{"full":"Author A"}}]}},
        {"id":22,"title":{"romaji":"Romaji Only","english":null},"coverImage":{"large":"https://img/l2.jpg"},"chapters":120,"startDate":{"year":null}},
        {"id":23,"title":{"romaji":"","english":"   "}},
        "not an object"
    ]}}}"""

    @Test fun `AniList - english title first, cleaned description, chapters, episodes and a readable subtitle`() = runBlocking {
        val net = Recorded(mapOf("https://graphql.anilist.co" to aniList))
        val r = Metadata.search("sky pirates", MediaType.ANIME, net = net)
        assertEquals(listOf("Sky Pirates", "Romaji Only"), r.map { it.title })
        val a = r[0]
        assertEquals("anilist", a.source); assertEquals("21", a.externalId)
        assertEquals("https://img/xl.jpg", a.coverUrl); assertEquals("https://img/banner.jpg", a.bannerUrl)
        assertEquals("A pirate story & more \"fun\"\n\nEnd", a.description)
        assertEquals("Author A", a.creator); assertEquals("1999", a.year)
        assertEquals(listOf(1100), a.seasonEpisodes); assertEquals(24, a.episodeMinutes); assertNull(a.totalChapters)
        assertEquals("1999 · Tv short · 1100 eps", a.subtitle)
        val b = r[1]
        assertEquals("https://img/l2.jpg", b.coverUrl); assertEquals(120, b.totalChapters); assertNull(b.year); assertNull(b.seasonEpisodes)
        assertEquals("120 ch", b.subtitle)
        // The search text travels as a GraphQL variable, never pasted into the query itself.
        assertTrue(net.bodies.single().contains("\"variables\":{\"s\":\"sky pirates\"}"))
        assertTrue(net.bodies.single().contains("type: ANIME"))
    }

    @Test fun `AniList manga asks for MANGA and a quote in the search text stays inside the variable`() = runBlocking {
        val net = Recorded(mapOf("https://graphql.anilist.co" to """{"data":{"Page":{"media":[]}}}"""))
        assertTrue(Metadata.search("a \"tricky\" } title", MediaType.MANGA, net = net).isEmpty())
        val body = net.bodies.single()
        assertTrue(body.contains("type: MANGA"))
        assertTrue(body.contains("\"s\":\"a \\\"tricky\\\" } title\""))
        assertFalse(body.substringBefore("\"variables\"").contains("tricky"))
    }

    @Test fun `AniList errors, odd shapes and blank searches give an empty list, never a crash`() = runBlocking {
        for (answer in listOf("""{"errors":[{"message":"Too Many Requests"}],"data":null}""", "[]", "not json", """{"data":{"Page":{"media":{}}}}"""))
            assertTrue(answer, Metadata.search("x", MediaType.ANIME, net = Recorded(mapOf("https://graphql.anilist.co" to answer))).isEmpty())
        val net = Recorded(emptyMap())
        assertTrue(Metadata.search("   ", MediaType.ANIME, net = net).isEmpty())
        assertTrue("a blank search asks nothing", net.asked.isEmpty())
    }

    private val openLibrary = """{"docs":[
        {"key":"/works/OL1W","title":"Ash Kingdom","author_name":["Writer B","Other"],"cover_i":123,"first_publish_year":2006},
        {"key":"/works/OL2W","title":"No Cover Book","author_name":["Someone"]},
        {"key":"/works/OL3W","cover_i":5}
    ]}"""
    private val googleBooks = """{"items":[
        {"id":"g1","volumeInfo":{"title":"Ash Kingdom (Audio)","authors":["W. B."],"publishedDate":"2010-05-01",
         "description":"<p>Ash falls</p>","imageLinks":{"thumbnail":"http://books.google.com/x?id=1&zoom=1&edge=curl"}}},
        {"id":"g2","volumeInfo":{"title":"Thumbless"}},
        {"id":"g3"}
    ]}"""

    @Test fun `books - Open Library and Google Books are interleaved, covers are https, Open Library books without a cover are dropped`() = runBlocking {
        val net = Recorded(mapOf("https://openlibrary.org/" to openLibrary, "https://www.googleapis.com/books/" to googleBooks))
        val r = Metadata.search("ash kingdom & co", MediaType.AUDIOBOOK, net = net)
        assertEquals(listOf("Ash Kingdom", "Ash Kingdom (Audio)", "Thumbless"), r.map { it.title })
        val ol = r[0]
        assertEquals("openlibrary", ol.source); assertEquals("/works/OL1W", ol.externalId)
        assertEquals("https://covers.openlibrary.org/b/id/123-L.jpg", ol.coverUrl)
        assertEquals("Writer B", ol.creator); assertEquals("2006", ol.year); assertEquals("Writer B · 2006", ol.subtitle)
        val gb = r[1]
        assertEquals("https://books.google.com/x?id=1&zoom=2", gb.coverUrl)
        assertEquals("Ash falls", gb.description); assertEquals("2010", gb.year); assertEquals("W. B. · 2010", gb.subtitle)
        assertNull(r[2].coverUrl); assertEquals("", r[2].subtitle)
        // The search text is URL-encoded in both addresses.
        assertTrue(net.asked.all { it.contains("ash+kingdom+%26+co") })
    }

    @Test fun `books - one source failing still shows the other`() = runBlocking {
        val r = Metadata.search("ash kingdom", MediaType.EBOOK, net = Recorded(mapOf("https://www.googleapis.com/books/" to googleBooks)))
        assertEquals(listOf("Ash Kingdom (Audio)", "Thumbless"), r.map { it.title })
        val r2 = Metadata.search("ash kingdom", MediaType.EBOOK, net = Recorded(mapOf("https://openlibrary.org/" to openLibrary, "https://www.googleapis.com/books/" to "{oops")))
        assertEquals(listOf("Ash Kingdom"), r2.map { it.title })
    }

    private val steam = """{"items":[{"id":1245620,"name":"Rune Lands"},{"id":null,"name":"No id"},{"id":7}]}"""
    private val wiki = """{"query":{"pages":{
        "9":{"pageid":9,"index":2,"title":"Rune Lands Nightreign","description":"2025 video game","extract":"Second.","original":{"source":"https://w/2.jpg"}},
        "8":{"pageid":8,"index":1,"title":"Rune Lands","description":"video game by Studio C","extract":"First."},
        "7":{"pageid":7,"index":3,"title":"Rune (film)","description":"2019 film"}
    }}}"""
    private val rawg = """{"results":[{"id":326243,"name":"Rune Lands","background_image":"https://r/er.jpg","released":"2022-02-25"},{"id":1}]}"""

    @Test fun `games - RAWG first only with a key, then Steam and Wikipedia interleaved, Wikipedia keeps only games in its own order`() = runBlocking {
        val answers = mapOf("https://store.steampowered.com/" to steam, "https://en.wikipedia.org/" to wiki, "https://api.rawg.io/" to rawg)
        val noKey = Recorded(answers)
        val r = Metadata.search("rune lands", MediaType.GAME, net = noKey)
        assertEquals(listOf("Rune Lands" to "steam", "Rune Lands" to "wikipedia", "Rune Lands Nightreign" to "wikipedia"), r.map { it.title to it.source })
        assertFalse("no key: RAWG is never asked", noKey.asked.any { it.contains("rawg") })
        assertEquals("https://cdn.cloudflare.steamstatic.com/steam/apps/1245620/library_600x900_2x.jpg", r[0].coverUrl)
        assertEquals("Video game by Studio C", r[1].subtitle); assertNull(r[1].coverUrl); assertEquals("8", r[1].externalId)

        val withKey = Recorded(answers)
        val k = Metadata.search("rune lands", MediaType.GAME, rawgKey = "k&y", net = withKey)
        assertEquals("rawg", k[0].source); assertEquals("326243", k[0].externalId); assertEquals("2022", k[0].year)
        assertEquals("2022 · RAWG", k[0].subtitle); assertEquals("https://r/er.jpg", k[0].bannerUrl)
        assertEquals(1 + 3, k.size) // the RAWG entry without a name is dropped
        assertTrue("the key is URL-encoded", withKey.asked.any { it.contains("key=k%26y") })
    }

    @Test fun `games - every source down gives an empty list`() = runBlocking {
        assertTrue(Metadata.search("rune lands", MediaType.GAME, rawgKey = "k", net = Recorded(emptyMap())).isEmpty())
    }

    @Test fun `series details - episodes per season from TVmaze, a failed look-up keeps the picked result as it was`() = runBlocking {
        val m = MetaResult(title = "Show", source = "tvmaze", externalId = "42")
        val seasons = """[{"number":1,"episodeOrder":10},{"number":2,"episodeOrder":null},{"number":3,"episodeOrder":8}]"""
        val net = Recorded(mapOf("https://api.tvmaze.com/shows/42/seasons" to seasons))
        assertEquals(listOf(10, 0, 8), Metadata.details(m, net).seasonEpisodes)
        assertEquals(m, Metadata.details(m, Recorded(emptyMap())))
        assertEquals(m.copy(source = "anilist"), Metadata.details(m.copy(source = "anilist"), Recorded(emptyMap())))
        assertEquals(m.copy(externalId = null), Metadata.details(m.copy(externalId = null), net))
        assertNull(Metadata.details(m, Recorded(mapOf("https://api.tvmaze.com/shows/42/seasons" to "[]"))).seasonEpisodes)
    }
}
