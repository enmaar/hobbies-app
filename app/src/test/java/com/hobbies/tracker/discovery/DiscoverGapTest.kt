package com.hobbies.tracker.discovery

import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.QuickDest
import com.hobbies.tracker.ui.components.Status
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/**
 * Test-gap pass 2 (tests only): Discover's honest status line per category (AC3: fresh, offline with the last result,
 * nothing yet), the time text, the labels, and exactly what a Someday add carries from the source (AC5: only the
 * source's own facts, length only where it means chapters or episodes, Someday only).
 */
class DiscoverGapTest {
    @After fun tearDown() = Discover.resetMemory()

    private fun cand(cat: MediaType, length: Int? = 12, year: Int? = 2020) =
        Candidate("disc:anilist:1", cat, "anilist", "AbC1", "  A title  ", creator = "Maker", year = year, coverUrl = "https://x/c.jpg", length = length)

    @Test fun statusLineForEveryState() {
        Discover.state = DiscoveryState()
        val (none, s0) = Discover.statusLine(MediaType.ANIME)
        assertTrue(none.startsWith("Not fetched yet")); assertEquals(Status.OFF, s0)

        Discover.state = DiscoveryState(categories = mapOf(MediaType.ANIME to CategoryCache(lastError = "timeout")))
        val (never, s1) = Discover.statusLine(MediaType.ANIME)
        assertEquals("Source didn't answer · nothing to show", never); assertEquals(Status.WARN, s1)

        val at = System.currentTimeMillis()
        Discover.state = DiscoveryState(categories = mapOf(MediaType.ANIME to CategoryCache(listOf(cand(MediaType.ANIME)), fetchedAt = at, lastError = "timeout")))
        val (offline, s2) = Discover.statusLine(MediaType.ANIME)
        assertTrue(offline, offline.startsWith("Offline · showing the result of ")); assertEquals(Status.WARN, s2)

        Discover.state = DiscoveryState(categories = mapOf(MediaType.ANIME to CategoryCache(listOf(cand(MediaType.ANIME)), fetchedAt = at)))
        val (fresh, s3) = Discover.statusLine(MediaType.ANIME)
        assertTrue(fresh, fresh.startsWith("Fresh from AniList · ")); assertEquals(Status.OK, s3)
    }

    @Test fun anEmptyFreshListNamesTheCategorysOwnSource() {
        val at = System.currentTimeMillis()
        for ((t, name) in listOf(MediaType.SERIES to "TVmaze", MediaType.GAME to "Steam", MediaType.EBOOK to "Open Library", MediaType.AUDIOBOOK to "Open Library", MediaType.MANGA to "AniList")) {
            Discover.state = DiscoveryState(categories = mapOf(t to CategoryCache(emptyList(), fetchedAt = at)))
            assertTrue(t.name, Discover.statusLine(t).first.startsWith("Fresh from $name · "))
        }
    }

    @Test fun timeTextIsTheTimeTodayAndTheDateBefore() {
        val zone = ZoneOffset.UTC
        val now = 1_800_000_000_000L
        val today = Discover.whenText(now - 60_000, now, zone)
        val older = Discover.whenText(now - 3 * 86_400_000L, now, zone)
        assertEquals(java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(now - 60_000)), today)
        assertTrue(older.length > today.length)
        assertTrue(older.endsWith(java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(now - 3 * 86_400_000L))))
    }

    @Test fun everyCategoryHasALabel() {
        val labels = MediaType.entries.map { Discover.categoryLabel(it) }
        assertEquals(labels.size, labels.toSet().size)
    }

    @Test fun aSomedayAddCarriesOnlyTheSourcesFacts() {
        val manga = Discover.meta(cand(MediaType.MANGA))
        assertEquals("AbC1", manga.externalId); assertEquals("anilist", manga.source); assertEquals("2020", manga.year)
        assertEquals(12, manga.totalChapters); assertNull(manga.seasonEpisodes)
        val anime = Discover.meta(cand(MediaType.ANIME))
        assertEquals(listOf(12), anime.seasonEpisodes); assertNull(anime.totalChapters)
        val game = Discover.meta(cand(MediaType.GAME, length = 40, year = null))
        assertNull(game.totalChapters); assertNull(game.seasonEpisodes); assertNull(game.year)
        assertNull(Discover.meta(cand(MediaType.ANIME, length = null)).seasonEpisodes)
    }

    private val expected = mapOf(
        MediaType.AUDIOBOOK to com.hobbies.tracker.data.Moment.CAR, MediaType.MANGA to com.hobbies.tracker.data.Moment.QUICK,
        MediaType.EBOOK to com.hobbies.tracker.data.Moment.KOBO, MediaType.GAME to com.hobbies.tracker.data.Moment.DECK,
        MediaType.ANIME to com.hobbies.tracker.data.Moment.BEDTIME, MediaType.SERIES to com.hobbies.tracker.data.Moment.BEDTIME,
    )

    @Test fun aSomedayAddIsSomedayOnlyTrimmedAndInTheRightMoment() {
        for (t in MediaType.entries) {
            val c = cand(t)
            val save = Discover.somedaySave(c, emptyList())
            assertEquals(QuickDest.SOMEDAY, save.dest)
            assertEquals("A title", save.title)
            assertEquals(expected.getValue(t), save.moment)
            assertTrue(save.ackIds.isEmpty())
        }
        // The duplicates the owner confirmed are exactly the ones acknowledged.
        val hits = listOf(7L, 9L).map { com.hobbies.tracker.data.DupHit(it, "A title", com.hobbies.tracker.data.Moment.BEDTIME, com.hobbies.tracker.data.Place.SOMEDAY, false) }
        assertEquals(setOf(7L, 9L), Discover.somedaySave(cand(MediaType.ANIME), hits).ackIds)
        val long = cand(MediaType.MANGA).copy(title = "x".repeat(300))
        assertEquals(200, Discover.somedaySave(long, emptyList()).title.length)
    }

    @Test fun listSizeStaysWithinFiveToTwenty() {
        assertEquals(5, Discover.sized(DiscoveryState(), -4).top)
        assertEquals(20, Discover.sized(DiscoveryState(), 400).top)
        assertEquals(12, Discover.sized(DiscoveryState(), 12).top)
    }
}
