package com.hobbies.tracker.quickadd

import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.LinkLookup
import com.hobbies.tracker.net.LookupError
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.net.ShareLinks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B19: the link look-ups with FAKE answers, shaped like each service's documented answer. These test the parsing and
 * the fallbacks only; that the real services answer like this is checked on the emulator with the real network
 * ("test_b19 live" in scripts/smoke.sh), never claimed from these tests.
 */
class LinkLookupTest {
    /** Answers from a map (address prefix -> body); records every address asked for. */
    private class FakeFetch(val answers: Map<String, String>, val fail: Exception? = null) : Fetch {
        val asked = mutableListOf<String>()
        override fun get(url: String): String { asked += url; return answer(url) }
        override fun post(url: String, body: String): String { asked += "$url $body"; return answer(url) }
        private fun answer(url: String): String {
            fail?.let { throw it }
            return answers.entries.firstOrNull { url.startsWith(it.key) }?.value ?: throw LookupError("not found", notFound = true)
        }
    }

    private val searched = mutableListOf<Pair<String, MediaType>>()
    private fun lookup(f: Fetch, results: List<MetaResult> = listOf(MetaResult("Searched Title", "steam", "99", coverUrl = "https://x/c.jpg"))) =
        LinkLookup(f) { q, t -> searched += q to t; results }

    private fun link(url: String) = ShareLinks.classify(url)!!

    @Test fun steamAppDetails() = runBlocking {
        val f = FakeFetch(mapOf("https://store.steampowered.com/api/appdetails" to """
            {"1245620":{"success":true,"data":{"type":"game","name":"ELDEN RING","short_description":"THE NEW <b>FANTASY</b> ACTION RPG.",
            "header_image":"https://shared.akamai.steamstatic.com/store_item_assets/steam/apps/1245620/header.jpg","developers":["FromSoftware Inc."],
            "release_date":{"coming_soon":false,"date":"24 Feb, 2022"}}}}"""))
        val r = lookup(f).lookup(link("https://store.steampowered.com/app/1245620/ELDEN_RING/"), null, null)
        assertEquals("ELDEN RING", r.meta?.title); assertEquals("steam", r.meta?.source); assertEquals("1245620", r.meta?.externalId)
        assertEquals("2022", r.meta?.year); assertEquals("FromSoftware Inc.", r.meta?.creator); assertEquals("THE NEW FANTASY ACTION RPG.", r.meta?.description)
        assertEquals(MediaType.GAME, r.type)
        // Only the fixed Steam address with the validated id was asked: never the shared link itself.
        assertEquals(listOf("https://store.steampowered.com/api/appdetails?appids=1245620&l=english"), f.asked)
    }

    @Test fun steamUnknownApp() = runBlocking {
        val f = FakeFetch(mapOf("https://store.steampowered.com/api/appdetails" to """{"1":{"success":false}}"""))
        val r = lookup(f).lookup(link("https://store.steampowered.com/app/1/Some_Game/"), "hint", null)
        assertNull(r.meta); assertFalse(r.offline); assertEquals("Some Game", r.title); assertNotNull(r.note)
    }

    @Test fun aniListByIdAndMalId() = runBlocking {
        val body = """{"data":{"Media":{"id":21,"title":{"romaji":"ONE PIECE","english":"ONE PIECE"},"coverImage":{"extraLarge":"https://s4.anilist.co/c.jpg"},
            "bannerImage":null,"description":"Gold Roger...<br>","episodes":null,"chapters":null,"duration":24,"startDate":{"year":1999},"format":"TV","staff":{"nodes":[]}}}}"""
        val f = FakeFetch(mapOf("https://graphql.anilist.co" to body))
        val r = lookup(f).lookup(link("https://anilist.co/anime/21"), null, null)
        assertEquals("ONE PIECE", r.meta?.title); assertEquals("anilist", r.meta?.source); assertEquals("21", r.meta?.externalId); assertEquals(MediaType.ANIME, r.type)
        assertTrue(f.asked.single().contains("Media(id:")); assertTrue(f.asked.single().contains("\"id\":21"))
        val g = FakeFetch(mapOf("https://graphql.anilist.co" to body))
        lookup(g).lookup(link("https://myanimelist.net/anime/5114/x"), null, null)
        assertTrue(g.asked.single().contains("Media(idMal:")); assertTrue(g.asked.single().contains("\"id\":5114"))
    }

    @Test fun aniListMissingIsNotFoundNotOffline() = runBlocking {
        val r = lookup(FakeFetch(emptyMap())).lookup(link("https://anilist.co/anime/999999999"), "Typed", null)
        assertNull(r.meta); assertFalse(r.offline); assertEquals("Typed", r.title)
    }

    @Test fun youTubeNameThenNormalSearch() = runBlocking {
        val f = FakeFetch(mapOf("https://www.youtube.com/oembed" to """{"title":"ELDEN RING - Official Gameplay Trailer","author_name":"BANDAI NAMCO","thumbnail_url":"https://i.ytimg.com/x.jpg"}"""))
        val r = lookup(f).lookup(link("https://youtu.be/AKXiKBnzpBQ"), null, null)
        assertEquals(listOf("ELDEN RING" to MediaType.GAME), searched)
        // P4-04 (D112): "Searched Title" is not the searched name, so it is offered, never chosen by itself.
        assertNull(r.meta); assertTrue(r.ambiguous); assertEquals("Searched Title", r.choices.single().title); assertEquals(MediaType.GAME, r.type)
        assertEquals("ELDEN RING", r.title)
        assertTrue(f.asked.single().startsWith("https://www.youtube.com/oembed?format=json&url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3DAKXiKBnzpBQ"))
    }

    @Test fun youTubeUnknownKindIsNotSearched() = runBlocking {
        val f = FakeFetch(mapOf("https://www.youtube.com/oembed" to """{"title":"A nice song"}"""))
        val r = lookup(f).lookup(link("https://youtu.be/AKXiKBnzpBQ"), null, null)
        assertTrue(searched.isEmpty()); assertNull(r.meta); assertEquals("A nice song", r.title)
    }

    @Test fun goodreadsThroughOpenLibraryThenName() = runBlocking {
        val f = FakeFetch(mapOf("https://openlibrary.org/search.json" to """{"docs":[{"key":"/works/OL5735363W","title":"The Hunger Games","author_name":["Suzanne Collins"],"cover_i":12646537,"first_publish_year":2008}]}"""))
        val r = lookup(f).lookup(link("https://www.goodreads.com/book/show/2767052-the-hunger-games"), null, MediaType.EBOOK)
        assertEquals("The Hunger Games", r.meta?.title); assertEquals("openlibrary", r.meta?.source)
        assertTrue(f.asked.single().contains("id_goodreads%3A2767052"))
        // Open Library doesn't know it: the name from the address goes to the normal search.
        searched.clear()
        val r2 = lookup(FakeFetch(mapOf("https://openlibrary.org/search.json" to """{"docs":[]}"""))).lookup(link("https://www.goodreads.com/book/show/1-the-way-of-kings"), null, MediaType.EBOOK)
        assertEquals(listOf("The Way of Kings" to MediaType.EBOOK), searched)
        // P4-04 (D112): a match under another name is offered, never chosen by itself.
        assertNull(r2.meta); assertTrue(r2.ambiguous); assertEquals("Searched Title", r2.choices.single().title)
    }

    @Test fun imdbThroughTvMaze() = runBlocking {
        val f = FakeFetch(mapOf("https://api.tvmaze.com/lookup/shows" to """{"id":82,"name":"Game of Thrones","premiered":"2011-04-17","averageRuntime":61,"image":{"original":"https://static.tvmaze.com/x.jpg"},"summary":"<p>Based on...</p>","network":{"name":"HBO"}}"""))
        val r = lookup(f).lookup(link("https://www.imdb.com/title/tt0944947/"), null, null)
        assertEquals("Game of Thrones", r.meta?.title); assertEquals("tvmaze", r.meta?.source); assertEquals("82", r.meta?.externalId); assertEquals(MediaType.SERIES, r.type)
        assertEquals("Based on...", r.meta?.description)
    }

    @Test fun storePagesSearchTheNameFromTheAddress() = runBlocking {
        val f = FakeFetch(emptyMap())
        val r = lookup(f).lookup(link("https://www.gog.com/en/game/the_witcher_3_wild_hunt"), null, MediaType.GAME)
        assertTrue(f.asked.isEmpty()) // no store page is ever fetched
        assertEquals(listOf("The Witcher 3 Wild Hunt" to MediaType.GAME), searched)
        // P4-04 (D112): the match has another name: offered, not chosen; the note asks which one it is.
        assertNull(r.meta); assertTrue(r.ambiguous); assertEquals("Searched Title", r.choices.single().title)
        assertEquals(LinkLookup.WHICH_ONE, r.note)
        // PlayStation addresses have no name: the shared words are used, else nothing is searched.
        searched.clear()
        val ps = link("https://store.playstation.com/en-us/product/UP9000-PPSA01411_00-GAME000000000000")
        lookup(f).lookup(ps, "Astro Bot", MediaType.GAME)
        assertEquals(listOf("Astro Bot" to MediaType.GAME), searched)
        val none = lookup(f).lookup(ps, null, MediaType.GAME)
        assertNull(none.meta); assertNull(none.title)
    }

    @Test fun offlineNeverThrowsAndKeepsTheName() = runBlocking {
        val off = FakeFetch(emptyMap(), fail = java.net.UnknownHostException("no network"))
        val r = lookup(off).lookup(link("https://store.steampowered.com/app/1245620/ELDEN_RING/"), null, null)
        assertNull(r.meta); assertTrue(r.offline); assertEquals("ELDEN RING", r.title); assertNotNull(r.note)
        val bad = lookup(FakeFetch(mapOf("https://store.steampowered.com" to "<html>not json"))).lookup(link("https://s.team/a/5"), "Hint", null)
        assertNull(bad.meta); assertEquals("Hint", bad.title)
        val unsupported = lookup(off).lookup(link("https://example.com/whatever"), "Typed name", null)
        assertEquals("Typed name", unsupported.title); assertNull(unsupported.meta)
    }
}
