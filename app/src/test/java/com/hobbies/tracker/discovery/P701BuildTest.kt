package com.hobbies.tracker.discovery

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.QuickAddRules
import com.hobbies.tracker.data.QuickDest
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P7-01 build (design §5 AC3, AC5, AC6; D272 B, D273). Synthetic titles only. */
class P701BuildTest {
    private val anime = Candidate(
        key = Discovery.key("anilist", "101"), category = MediaType.ANIME, source = "anilist", sourceId = "101", title = "Star Garden",
        creator = "Studio X", year = 2026, coverUrl = "https://img.example/101.jpg", rating = 86, ratingCount = 3500,
        tags = listOf("fantasy", "adventure"), length = 12,
    )
    private val book = Candidate(
        key = Discovery.key("openlibrary", "/works/OL1W"), category = MediaType.AUDIOBOOK, source = "openlibrary", sourceId = "/works/OL1W",
        title = "Paper Moon", creator = "A. Writer", year = 2020, rating = 80, ratingCount = 12, tags = listOf("mystery"), length = 320,
    )

    // ---------- AC6: the AI payload holds only the allowed fields ----------

    @Test fun aiPayloadHoldsOnlyAllowedFields() {
        val fb = listOf(
            Feedback(Discovery.key("anilist", "7"), MediaType.ANIME, Verdict.LIKE, tags = listOf("fantasy", "drama"), at = 1),
            Feedback(Discovery.key("anilist", "8"), MediaType.ANIME, Verdict.DISLIKE, DislikeReason.TOO_LONG, listOf("action"), 300, 2),
            Feedback(Discovery.key("anilist", "9"), MediaType.ANIME, Verdict.DISLIKE, DislikeReason.TOO_LONG, listOf("sports"), 200, 3),
        )
        val p = DiscoverAi.payload(anime, fb)
        val wire = DiscoverAi.wire(p)
        val keys = Regex("\"([a-zA-Z]+)\":").findAll(wire).map { it.groupValues[1] }.toSet() - setOf("TOO_LONG")
        assertEquals(setOf("title", "category", "year", "creator", "tags", "likedTags", "notForMe"), keys)
        assertEquals(listOf("fantasy", "drama"), p.likedTags)
        assertEquals(mapOf("TOO_LONG" to 2), p.notForMe)
        // Nothing of the owner's own list, no ids, no keys, no times, no cover link, no counts.
        listOf("disc:", "101", "img.example", "3500", "\"at\"", "prayer", "fitness", "note").forEach { assertFalse("payload has $it", it in wire) }
    }

    @Test fun aiPayloadFieldsAreTheDeclaredOnesOnly() {
        // Guard: a new AiPayload field must be a deliberate change of this list (and of the D272 privacy line).
        val fields = AiPayload::class.java.declaredFields.map { it.name }.filter { !it.startsWith("$") && it != "Companion" }.toSet()
        assertEquals(setOf("title", "category", "year", "creator", "tags", "likedTags", "notForMe"), fields)
    }

    // ---------- AC3 / I14: no paid dispatch without the gateway ----------

    @Test fun realAppAiIsOffAndSendsNothing() = runBlocking {
        val a = DiscoverAi.Off.explain(DiscoverAi.payload(anime, emptyList()))
        assertTrue(a is AiAnswer.Unavailable)
        assertTrue((a as AiAnswer.Unavailable).why.contains("Nothing was sent or spent"))
    }

    @Test fun testMockIsLocalAndMarked() = runBlocking {
        val a = DiscoverAi.Mock.explain(DiscoverAi.payload(anime, listOf(Feedback("k", MediaType.ANIME, Verdict.LIKE, tags = listOf("fantasy")))))
        assertTrue(a is AiAnswer.Reason && a.test && a.text.startsWith("(Test reason, no AI)") && "fantasy" in a.text)
    }

    @Test fun discoveryCodeHasNoPaidOrNetworkPathForAi() {
        // Static check (I14): the AI helper never opens a connection or talks to a provider; paid work may only go
        // through generation/ (the one gateway + journal), which discovery/ does not touch.
        val dir = File("src/main/java/com/hobbies/tracker/discovery")
        assertTrue(dir.isDirectory)
        val ai = File(dir, "DiscoverAi.kt").readText()
        listOf("Fetch", "HttpURLConnection", "OkHttp", "http://", "https://", "openai", "GenGateway", "HttpGenGateway").forEach { assertFalse("DiscoverAi mentions $it", it in ai) }
        dir.listFiles()!!.filter { it.extension == "kt" }.forEach { f ->
            val t = f.readText()
            listOf("generation.", "openai", "api.openai", "GenQueue", "HttpGenGateway").forEach { assertFalse("${f.name} mentions $it", it in t) }
        }
        // The worker only refreshes free sources: no AI call in it.
        assertFalse("askAi" in File(dir, "DiscoverWorker.kt").readText())
    }

    // ---------- AC5: Someday add goes through the Quick Add save, Someday only ----------

    @Test fun somedaySaveIsSomedayOnlyWithTheSourceInfo() {
        val s = Discover.somedaySave(anime, emptyList())
        assertEquals(QuickDest.SOMEDAY, s.dest)
        assertEquals(Moment.BEDTIME, s.moment)
        assertEquals(MediaType.ANIME, s.type)
        assertEquals("Star Garden", s.title)
        assertEquals("anilist", s.meta!!.source)
        assertEquals("101", s.meta!!.externalId)
        assertEquals(listOf(12), s.meta!!.seasonEpisodes)
        assertNull(s.meta!!.totalChapters)
        assertEquals("2026", s.meta!!.year)
        assertTrue(s.ackIds.isEmpty())
        val b = Discover.somedaySave(book, emptyList())
        assertEquals(Moment.CAR, b.moment)
        assertNull("pages are not chapters", b.meta!!.totalChapters)
    }

    @Test fun somedayPlacementNeverTouchesPickOrUpNext() {
        val pick = Item(id = 1, title = "Now", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.ACTIVE)
        val next = Item(id = 2, title = "Next", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.UP_NEXT, queueOrder = 1)
        val s = Discover.somedaySave(anime, emptyList())
        val (placed, demoted) = QuickAddRules.place(listOf(pick, next), Item(title = s.title, type = s.type, moment = s.moment), s.dest, 0)
        assertEquals(Status.ON_HOLD, placed.status)
        assertEquals(com.hobbies.tracker.data.Shelf.SOMEDAY, placed.shelf)
        assertTrue(demoted.isEmpty())
    }

    @Test fun duplicatesAreShownAndMustBeConfirmedExactly() {
        val have = Item(id = 5, title = "Star Garden", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.FINISHED)
        val dups = Discover.duplicates(anime, listOf(have))
        assertEquals(listOf(5L), dups.map { it.id })
        // Unconfirmed: the save is refused inside the transaction (B19 F02); confirmed: allowed.
        assertEquals("Star Garden", QuickAddRules.saveProblem(listOf(have), listOf(Discover.somedaySave(anime, emptyList()))))
        assertNull(QuickAddRules.saveProblem(listOf(have), listOf(Discover.somedaySave(anime, dups))))
    }

    // ---------- D273: background refresh only after Discover was used ----------

    @Test fun backgroundRefreshWaitsUntilDiscoverWasUsed() {
        assertFalse(Discover.backgroundAllowed(DiscoveryState()))
        val used = DiscoveryState().merged(listOf(SourceAnswer(MediaType.ANIME, listOf(anime))), 1, null)
        assertTrue(Discover.backgroundAllowed(used))
        // An offline first try still counts as "used" (the owner pressed Refresh).
        assertTrue(Discover.backgroundAllowed(DiscoveryState().merged(listOf(SourceAnswer(MediaType.ANIME, emptyList(), "IOException")), 1, null)))
    }

    @Test fun listSizeIsClampedAndSaved() {
        val dir = kotlin.io.path.createTempDirectory("p701").toFile()
        try {
            val store = DiscoveryStore(File(dir, DiscoveryStore.FILE))
            assertEquals(Discovery.TOP_DEFAULT, store.read().top)
            store.write(Discover.sized(store.read(), 99))
            assertEquals(20, store.read().top)
            store.write(Discover.sized(store.read(), 1))
            assertEquals(5, store.read().top)
            store.write(Discover.sized(store.read(), 15))
            assertEquals(15, DiscoveryStore(File(dir, DiscoveryStore.FILE)).read().top)
        } finally { dir.deleteRecursively() }
    }

    // ---------- Review F8: the daily refresh can be switched off ----------

    @Test fun dailySwitchOffStopsTheBackgroundRefreshAndIsSaved() {
        val dir = kotlin.io.path.createTempDirectory("p701").toFile()
        try {
            val store = DiscoveryStore(File(dir, DiscoveryStore.FILE))
            val used = DiscoveryState().merged(listOf(SourceAnswer(MediaType.ANIME, listOf(anime))), 1, null)
            store.write(used.copy(daily = false))
            val back = DiscoveryStore(File(dir, DiscoveryStore.FILE)).read()
            assertFalse(back.daily)
            assertFalse(Discover.backgroundAllowed(back))
            assertTrue(Discover.backgroundAllowed(back.copy(daily = true)))
            // A file written before the switch existed reads as "on" (the old behaviour).
            val old = File(dir, DiscoveryStore.FILE).readText().replace(",\"daily\":false", "").replace("\"daily\":false,", "")
            assertFalse(old.contains("daily"))
            File(dir, DiscoveryStore.FILE).writeText(old)
            assertTrue(DiscoveryStore(File(dir, DiscoveryStore.FILE)).read().daily)
        } finally { dir.deleteRecursively() }
    }
}
