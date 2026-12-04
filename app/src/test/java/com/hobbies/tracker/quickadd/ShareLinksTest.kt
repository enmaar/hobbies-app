package com.hobbies.tracker.quickadd

import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.net.LinkKind
import com.hobbies.tracker.net.ShareLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B19: reading shared links. Pure and offline: nothing here opens a link. */
class ShareLinksTest {
    private fun kind(url: String) = ShareLinks.classify(url)?.kind

    @Test fun steamLinks() {
        val l = ShareLinks.classify("https://store.steampowered.com/app/1245620/ELDEN_RING/?snr=1_7_15")!!
        assertEquals(LinkKind.STEAM, l.kind); assertEquals("1245620", l.id); assertEquals(MediaType.GAME, l.type)
        assertEquals("ELDEN RING", l.slugTitle)
        assertEquals("292030", ShareLinks.classify("https://s.team/a/292030")!!.id)
        assertEquals(LinkKind.STEAM, kind("https://steamcommunity.com/app/570/"))
        assertEquals(LinkKind.STEAM, kind("http://store.steampowered.com/agecheck/app/1091500/"))
        // Not an app page: a Steam address we don't know is just an unsupported link.
        assertEquals(LinkKind.UNSUPPORTED, kind("https://store.steampowered.com/search/?term=rpg"))
    }

    @Test fun youTubeLinks() {
        listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ?si=abc",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=x",
        ).forEach { assertEquals(it, "dQw4w9WgXcQ", ShareLinks.classify(it)?.id) }
        // A bad video id is not looked up.
        assertEquals(LinkKind.UNSUPPORTED, kind("https://www.youtube.com/watch?v=short"))
        assertEquals(LinkKind.UNSUPPORTED, kind("https://www.youtube.com/@somechannel"))
    }

    @Test fun aniListMalGoodreadsImdb() {
        ShareLinks.classify("https://anilist.co/anime/21/ONE-PIECE/")!!.let { assertEquals(LinkKind.ANILIST_ANIME, it.kind); assertEquals("21", it.id); assertEquals(MediaType.ANIME, it.type) }
        ShareLinks.classify("https://anilist.co/manga/30013")!!.let { assertEquals(LinkKind.ANILIST_MANGA, it.kind); assertEquals(MediaType.MANGA, it.type) }
        ShareLinks.classify("https://myanimelist.net/anime/5114/Fullmetal_Alchemist__Brotherhood")!!.let { assertEquals(LinkKind.MAL_ANIME, it.kind); assertEquals("5114", it.id); assertEquals("Fullmetal Alchemist Brotherhood", it.slugTitle) }
        ShareLinks.classify("https://www.goodreads.com/book/show/2767052-the-hunger-games")!!.let {
            assertEquals(LinkKind.GOODREADS, it.kind); assertEquals("2767052", it.id); assertEquals("The Hunger Games", it.slugTitle); assertEquals(MediaType.EBOOK, it.type)
        }
        assertEquals("2767052", ShareLinks.classify("https://www.goodreads.com/en/book/show/2767052.The_Hunger_Games")?.id)
        assertEquals("tt0944947", ShareLinks.classify("https://m.imdb.com/title/tt0944947/?ref_=x")?.id)
    }

    @Test fun storePages() {
        ShareLinks.classify("https://www.gog.com/en/game/the_witcher_3_wild_hunt")!!.let {
            assertEquals(LinkKind.STORE, it.kind); assertEquals("GOG", it.store); assertEquals("The Witcher 3 Wild Hunt", it.slugTitle); assertEquals(MediaType.GAME, it.type)
        }
        assertEquals("Hades", ShareLinks.classify("https://store.epicgames.com/en-US/p/hades")?.slugTitle)
        assertEquals("Hollow Knight", ShareLinks.classify("https://www.nintendo.com/us/store/products/hollow-knight-switch/")?.slugTitle)
        assertEquals("Starfield", ShareLinks.classify("https://www.xbox.com/en-US/games/store/starfield/9NCJSXWZTP88")?.slugTitle)
        ShareLinks.classify("https://store.playstation.com/en-us/product/UP9000-PPSA01411_00-GAME000000000000")!!.let {
            assertEquals("PlayStation Store", it.store); assertNull(it.slugTitle); assertEquals(MediaType.GAME, it.type)
        }
        ShareLinks.classify("https://www.audible.com/pd/Project-Hail-Mary-Audiobook/B08G9PRS1K")!!.let { assertEquals("Project Hail Mary", it.slugTitle); assertEquals(MediaType.AUDIOBOOK, it.type) }
        ShareLinks.classify("https://www.kobo.com/us/en/ebook/project-hail-mary")!!.let { assertEquals(MediaType.EBOOK, it.type); assertEquals("Project Hail Mary", it.slugTitle) }
        ShareLinks.classify("https://www.kobo.com/us/en/audiobook/dungeon-crawler-carl")!!.let { assertEquals(MediaType.AUDIOBOOK, it.type) }
        ShareLinks.classify("https://www.amazon.com/Dungeon-Crawler-Carl/dp/B08BKGYQXW")!!.let { assertEquals("Amazon", it.store); assertNull(it.type); assertEquals("Dungeon Crawler Carl", it.slugTitle) }
    }

    @Test fun unsafeOrBrokenLinksAreRefused() {
        listOf(
            "javascript:alert(1)", "file:///sdcard/x", "intent://scan/#Intent;scheme=zxing;end", "content://x/y",
            "https://user:pw@store.steampowered.com/app/1/", // a name or password in the address
            "https://store.steampowered.com:8443/app/1/", // an unusual port
            "https://192.168.1.10/app/1", "https://[::1]/x", // an IP address instead of a name
            "https://localhost/x", "https://exa mple.com", "https://", "https://" + "a".repeat(3000) + ".com/x",
        ).forEach { assertNull(it, ShareLinks.classify(it)) }
        // Look-alike hosts are not the real service.
        assertEquals(LinkKind.UNSUPPORTED, kind("https://store.steampowered.com.evil.example/app/1/"))
        assertEquals(LinkKind.UNSUPPORTED, kind("https://notanilist.co/anime/21"))
        assertEquals(LinkKind.UNSUPPORTED, kind("https://evilyoutube.com/watch?v=dQw4w9WgXcQ"))
        // Ids are digits only, so nothing else can reach a look-up address.
        assertEquals("21", ShareLinks.classify("https://anilist.co/anime/21%20or%201=1")?.id)
        assertEquals("21", ShareLinks.classify("https://anilist.co/anime/21%22%7D%7Bx")?.id)
    }

    @Test fun sharedTextBecomesEntries() {
        // A typical share: words, then the link. The words are a title hint.
        val one = ShareLinks.parse("Check out ELDEN RING on Steam https://store.steampowered.com/app/1245620/ELDEN_RING/")
        assertEquals(1, one.entries.size); assertEquals("ELDEN RING", one.entries[0].hint)
        // The subject (YouTube puts the video name there) wins.
        assertEquals("My video", ShareLinks.parse("https://youtu.be/dQw4w9WgXcQ", subject = "My video - YouTube").entries[0].hint)
        // Several links: one entry each, the same page twice counts once, the words between them are not one title.
        val many = ShareLinks.parse("a https://anilist.co/anime/21\nb https://anilist.co/anime/21/ONE-PIECE\nc https://www.gog.com/en/game/hades\nd https://example.com/page")
        assertEquals(listOf(LinkKind.ANILIST_ANIME, LinkKind.STORE, LinkKind.UNSUPPORTED), many.entries.map { it.link?.kind })
        assertTrue(many.entries.all { it.hint == null })
        // A broken address and another scheme become manual entries (marked broken), never looked up.
        val odd = ShareLinks.parse("look steam://store/123 and https://exa")
        assertEquals(2, odd.entries.size); assertTrue(odd.entries.all { it.malformed && it.link == null })
        // Plain text: one typed title (first line). Empty: nothing.
        assertEquals("Vinland Saga", ShareLinks.parse("Vinland Saga").entries.single().hint)
        assertTrue(ShareLinks.parse("   ").isEmpty)
        assertTrue(ShareLinks.parse(null).isEmpty)
    }

    @Test fun manyLinksAreCapped() {
        val text = (1..15).joinToString(" ") { "https://anilist.co/anime/$it" }
        val r = ShareLinks.parse(text)
        assertEquals(ShareLinks.MAX_ITEMS, r.entries.size); assertEquals(5, r.dropped)
        // Huge shared text is cut before reading.
        assertTrue(ShareLinks.parse("x".repeat(100_000) + " https://anilist.co/anime/21").isEmpty.not())
    }

    @Test fun cleanTitles() {
        assertEquals("ELDEN RING", ShareLinks.cleanVideoTitle("ELDEN RING - Official Launch Trailer [4K]"))
        assertEquals("Frieren", ShareLinks.cleanVideoTitle("Frieren | Official Trailer"))
        assertEquals("Persona 3 Reload", ShareLinks.cleanVideoTitle("Persona 3 Reload — Gameplay Showcase (PS5)"))
        assertEquals("Just a song", ShareLinks.cleanVideoTitle("Just a song"))
        assertEquals(MediaType.ANIME, ShareLinks.guessVideoType("Frieren Opening 2 | Crunchyroll"))
        assertEquals(MediaType.GAME, ShareLinks.guessVideoType("ELDEN RING Gameplay PS5"))
        assertNull(ShareLinks.guessVideoType("Rick Astley - Never Gonna Give You Up"))
        assertEquals("Hades", ShareLinks.cleanHint("Check out Hades on Steam"))
        assertEquals("Frieren", ShareLinks.cleanHint("Frieren - YouTube"))
    }
}
