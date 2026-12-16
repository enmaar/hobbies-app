package com.hobbies.tracker.quickadd

import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.HttpFetch
import com.hobbies.tracker.net.LinkLookup
import com.hobbies.tracker.net.LookupError
import com.hobbies.tracker.net.Metadata
import com.hobbies.tracker.net.ShareLinks
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.URI

/** B19 closeout F03: the same network safeguards on every Quick add look-up, including the search by name. */
class QuickAddNetSafetyTest {
    private class Recorder(val answer: (String) -> String) : Fetch {
        // Thread-safe: Metadata.search asks its sources at the same time on IO threads. A plain list could fail one
        // recording (and with it that source's answer) when two threads add at once.
        val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
        override fun get(url: String): String { asked += url; return answer(url) }
        override fun post(url: String, body: String): String { asked += url; return answer(url) }
    }

    @Test fun redirectsOnlyToTheSameHostPortAndNoUserInfo() {
        val from = URI("https://api.tvmaze.com/lookup/shows?imdb=tt0944947")
        assertEquals("https://api.tvmaze.com/shows/82", HttpFetch.redirectTarget(from, "/shows/82", 0).toString())
        assertNotNull(HttpFetch.redirectTarget(from, "https://API.tvmaze.com:443/shows/82", 1))
        listOf(
            "https://evil.example/x", // another host
            "http://api.tvmaze.com/shows/82", // not https
            "https://api.tvmaze.com:8443/shows/82", // unexpected port
            "https://user:pw@api.tvmaze.com/shows/82", // user info
            "https://api.tvmaze.com@evil.example/x", // looks like the host, isn't
            "javascript:alert(1)", "file:///etc/hosts", "", "   ",
        ).forEach { assertNull(it, HttpFetch.redirectTarget(from, it, 0)) }
        assertNull("no Location", HttpFetch.redirectTarget(from, null, 0))
        assertNull("too many hops", HttpFetch.redirectTarget(from, "/shows/82", HttpFetch.MAX_HOPS))
        assertTrue(HttpFetch.allowed(URI("https://graphql.anilist.co")))
        listOf("http://graphql.anilist.co", "https://graphql.anilist.co:8080", "https://a:b@graphql.anilist.co").forEach { assertTrue(it, !HttpFetch.allowed(URI(it))) }
    }

    @Test fun oversizedAnswersAreRefused() {
        assertEquals("ok", HttpFetch.readCapped("ok".byteInputStream(), 10))
        try { HttpFetch.readCapped(ByteArray(HttpFetch.MAX_BYTES + 1).inputStream()); fail("too big must be refused") } catch (e: LookupError) { assertTrue(e.message!!.contains("too big")) }
        assertEquals(HttpFetch.MAX_BYTES, HttpFetch.readCapped(ByteArray(HttpFetch.MAX_BYTES).inputStream()).length)
    }

    @Test fun theSearchByNameUsesTheTransportItIsGiven() = runBlocking {
        val net = Recorder { url -> if (url.startsWith("https://store.steampowered.com")) """{"items":[{"id":367520,"name":"Hollow Knight","tiny_image":"https://x/t.jpg"}]}""" else """{"query":{"pages":{}}}""" }
        val r = Metadata.search("Hollow Knight", MediaType.GAME, "", net = net)
        assertEquals("Hollow Knight", r.first().title)
        assertTrue(net.asked.isNotEmpty() && net.asked.all { it.startsWith("https://") })
        // Every kind of title goes through it (nothing bypasses the transport).
        MediaType.entries.forEach { t -> val n = Recorder { "{}" }; Metadata.search("x", t, "", net = n); assertTrue("$t", n.asked.isNotEmpty()) }
    }

    @Test fun offlineSearchByNameNeverThrows() = runBlocking {
        val off = Recorder { throw java.net.UnknownHostException("no network") }
        assertTrue(Metadata.search("Hollow Knight", MediaType.GAME, "", net = off).isEmpty())
        val tooBig = Recorder { throw LookupError("answer too big") }
        assertTrue(Metadata.search("Frieren", MediaType.ANIME, "", net = tooBig).isEmpty())
        val redirect = Recorder { throw LookupError("redirect refused") }
        val info = LinkLookup(redirect) { q, t -> Metadata.search(q, t, "", net = redirect) }
            .lookup(ShareLinks.classify("https://www.gog.com/en/game/hollow_knight")!!, null, MediaType.GAME)
        assertNull(info.meta); assertEquals("Hollow Knight", info.title)
    }

    @Test fun aCancelledLookupEndsAndReturnsNothing() = runBlocking {
        val slow = LinkLookup(Recorder { "{}" }) { _, _ -> delay(10_000); emptyList() }
        val started = System.currentTimeMillis()
        val r = withTimeoutOrNull(200) { slow.lookup(ShareLinks.classify("https://www.gog.com/en/game/hades")!!, null, MediaType.GAME) }
        assertNull(r); assertTrue(System.currentTimeMillis() - started < 5_000)
    }

    @Test fun quickAddUsesTheSafeTransportEverywhere() {
        fun src(p: String) = listOf(File("src/main/$p"), File("app/src/main/$p")).first { it.exists() }.readText()
        val screen = src("java/com/hobbies/tracker/ui/screens/QuickAddScreen.kt")
        assertTrue(screen.contains("Metadata.search(q, t, runCatching { repo.prefs.secrets.get().rawgKey }.getOrDefault(\"\"), net = HttpFetch)"))
        assertTrue(Regex("""Metadata\.search\(""").findAll(screen).count() == 1)
        // The link look-ups themselves use HttpFetch by default.
        assertTrue(src("java/com/hobbies/tracker/net/LinkLookup.kt").contains("private val fetch: Fetch = HttpFetch"))
    }
}
