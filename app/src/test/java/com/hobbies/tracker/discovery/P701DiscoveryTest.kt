package com.hobbies.tracker.discovery

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.ui.screens.SettingsRoutes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

/**
 * P7-01 proof (reports/P7-01-02_design.md §5). The answers below are small hand-made copies in the exact shape of each
 * source's documented answer (synthetic titles, no real data); the device run records the live answers.
 */
class P701DiscoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val aniList = """
        {"data":{"Page":{"media":[
          {"id":101,"title":{"english":"Star Garden","romaji":"Hoshi no Niwa"},"averageScore":86,"genres":["Fantasy","Adventure"],
           "episodes":12,"chapters":null,"format":"TV","startDate":{"year":2026},"coverImage":{"large":"https://img.example/101.jpg"},
           "stats":{"scoreDistribution":[{"amount":1000},{"amount":2500}]}},
          {"id":102,"title":{"english":null,"romaji":"Kuroi Mori"},"averageScore":null,"genres":["Horror"],"episodes":64,
           "startDate":{"year":2025},"coverImage":{"large":null},"stats":{"scoreDistribution":[]}},
          {"id":103,"title":{"english":"Quiet Cafe","romaji":"Shizuka"},"averageScore":78,"genres":["Slice of Life","Comedy"],"episodes":12,
           "startDate":{"year":2026},"stats":{"scoreDistribution":[{"amount":40}]}},
          {"id":104,"title":{"english":"Long War","romaji":"Nagai"},"averageScore":88,"genres":["Action","Fantasy"],"episodes":120,
           "startDate":{"year":2024},"stats":{"scoreDistribution":[{"amount":90000}]}}
        ]}}}
    """.trimIndent()

    private val tvMaze = """
        [{"id":1,"name":"Ep 1","_embedded":{"show":{"id":555,"name":"Harbour Lights","genres":["Drama","Crime"],"premiered":"2026-11-01",
            "rating":{"average":7.9},"image":{"medium":"https://img.example/555.jpg"}}}},
         {"id":2,"name":"Ep 2","_embedded":{"show":{"id":555,"name":"Harbour Lights","genres":["Drama","Crime"],"rating":{"average":7.9}}}},
         {"id":3,"name":"Ep 1","_embedded":{"show":{"id":556,"name":"No Score Yet","genres":["Comedy"],"rating":{"average":null}}}}]
    """.trimIndent()

    private val openLibrary = """
        {"numFound":2,"docs":[
          {"key":"/works/OL123W","title":"The Glass Road","author_name":["A. Writer"],"cover_i":42,"first_publish_year":2025,
           "ratings_average":4.2,"ratings_count":310,"subject":["Fiction","Fantasy","Fantasy, general","Magic"],"number_of_pages_median":380},
          {"key":"/works/OL999W","title":"Unrated Book","subject":["Fiction"]}
        ]}
    """.trimIndent()

    private val steamFeatured = """{"top_sellers":{"items":[{"id":10,"name":"Lantern Keep"},{"id":1675200,"name":"Steam Deck"}]},"new_releases":{"items":[{"id":11,"name":"Moss Road"},{"id":10,"name":"Lantern Keep"},{"id":12,"name":"Unknown Details"},{"id":13,"name":"Mature"}]}}"""
    private fun steamDetails(id: String, type: String, genres: List<String>) =
        """{"$id":{"success":true,"data":{"type":"$type","name":"x","genres":[${genres.joinToString(",") { "{\"id\":\"1\",\"description\":\"$it\"}" }}],"release_date":{"date":"3 Dec, 2026"}}}}"""
    private val steamReviews10 = """{"success":1,"query_summary":{"num_reviews":0,"review_score":8,"total_positive":900,"total_negative":100,"total_reviews":1000}}"""
    private val steamReviewsNone = """{"success":1,"query_summary":{"num_reviews":0,"total_positive":0,"total_negative":0,"total_reviews":0}}"""

    private fun item(id: Long, title: String, type: MediaType, status: Status = Status.UP_NEXT, rating: Int? = null, shelf: String? = null, source: String? = null, externalId: String? = null) =
        Item(id = id, title = title, type = type, moment = Moment.entries.first { type in it.types }, status = status, rating = rating, shelf = shelf, source = source, externalId = externalId)

    // ---------- AC1: every title and rating traces to a source answer ----------

    @Test fun aniListAnswerKeepsSourceRatingsAndSaysNoRating() {
        val c = DiscoverySources.parseAniList(aniList, MediaType.ANIME)
        assertEquals(4, c.size)
        val star = c.first { it.sourceId == "101" }
        assertEquals("disc:anilist:101", star.key)
        assertEquals(86, star.rating); assertEquals(3500, star.ratingCount)
        assertEquals(listOf("fantasy", "adventure"), star.tags)
        assertEquals("86% on AniList (3,500 ratings)", Discovery.ratingLine(star))
        val kuroi = c.first { it.sourceId == "102" }
        assertEquals("Kuroi Mori", kuroi.title)  // romaji when there is no English title
        assertNull(kuroi.rating); assertNull(kuroi.ratingCount)
        assertEquals("No rating on AniList", Discovery.ratingLine(kuroi))
    }

    @Test fun tvMazeScheduleGivesOneCandidatePerShowAndNoInventedCount() {
        val c = DiscoverySources.parseTvMazeSchedule(tvMaze)
        assertEquals(listOf("555", "556"), c.map { it.sourceId })
        assertEquals(79, c[0].rating); assertNull(c[0].ratingCount)
        assertEquals("7.9/10 on TVmaze (count not given)", Discovery.ratingLine(c[0]))
        assertEquals("No rating on TVmaze", Discovery.ratingLine(c[1]))
    }

    @Test fun openLibraryIdsAreHashedIntoTheKeyAndGenresFiltered() {
        val c = DiscoverySources.parseOpenLibrary(openLibrary, MediaType.AUDIOBOOK)
        val g = c[0]
        assertEquals("/works/OL123W", g.sourceId)
        assertTrue(g.key, Regex("disc:openlibrary:[0-9a-f]{16}").matches(g.key))
        assertEquals(Discovery.key("openlibrary", "/works/OL123W"), g.key)
        assertEquals(84, g.rating); assertEquals(310, g.ratingCount)
        assertEquals(listOf("fantasy", "magic"), g.tags)
        assertEquals("The Glass Road", g.title); assertEquals("A. Writer", g.creator)
        assertEquals("4.2/5 on Open Library (310 ratings)", Discovery.ratingLine(g))
        assertNull(c[1].rating); assertNull(c[1].ratingCount)
        assertEquals("No rating on Open Library", Discovery.ratingLine(c[1]))
        assertEquals("4.2/5 on Open Library (count not given)", Discovery.ratingLine(g.copy(ratingCount = null)))
    }

    @Test fun booksTheOwnerHasAreLeftOutByTitleToo() {  // review M4/F4
        val books = DiscoverySources.parseOpenLibrary(openLibrary, MediaType.AUDIOBOOK)
        val r = Discovery.rank(books, listOf(item(1, "The Glass Road", MediaType.AUDIOBOOK)), emptyMap(), emptyList(), false)[MediaType.AUDIOBOOK]!!
        assertEquals(listOf("/works/OL999W"), r.map { it.candidate.sourceId })
    }

    @Test fun anOfflineRefreshKeepsTheTasteOfTheOwnersTitles() = runBlocking {  // review M1/F1
        val lib = listOf(item(1, "Loved", MediaType.ANIME, Status.FINISHED, rating = 5, source = "anilist", externalId = "21"))
        val online = FakeNet { url, _ -> if ("anilist" in url) "{\"data\":{\"Page\":{\"media\":[{\"id\":21,\"genres\":[\"Slice of Life\"]}]}}}" else throw java.io.IOException() }
        val s1 = DiscoveryState().merged(listOf(SourceAnswer(MediaType.ANIME, anime)), 1, DiscoverySources.libraryTags(online, lib))
        assertEquals(mapOf(1L to listOf("slice of life")), s1.libraryTags)
        val before = Discovery.rank(s1.allCandidates(), lib, s1.libraryTags, s1.feedback, false)
        val dead = net { throw java.io.IOException("offline") }
        val s2 = s1.merged(DiscoverySources.fetchAll(dead, false), 2, DiscoverySources.libraryTags(dead, lib))
        assertEquals(s1.libraryTags, s2.libraryTags)
        assertEquals(before, Discovery.rank(s2.allCandidates(), lib, s2.libraryTags, s2.feedback, false))
    }

    @Test fun steamParsesFrontListReviewsAndDetails() {
        assertEquals(listOf("10", "1675200", "11", "12"), DiscoverySources.parseSteamFeatured(steamFeatured).map { it.id }.filter { it != "13" })
        // Review L1: bundles / packages (type != 0) are left out; the cover is the one Steam gives.
        val mixed = DiscoverySources.parseSteamFeatured("""{"top_sellers":{"items":[{"id":5,"type":2,"name":"Bundle"},{"id":6,"type":0,"name":"Game","large_capsule_image":"https://img.example/6.jpg"}]}}""")
        assertEquals(listOf("6"), mixed.map { it.id }); assertEquals("https://img.example/6.jpg", mixed[0].cover)
        assertEquals(90 to 1000, DiscoverySources.parseSteamReviews(steamReviews10))
        assertNull(DiscoverySources.parseSteamReviews(steamReviewsNone))
        val d = DiscoverySources.parseSteamDetails(steamDetails("10", "game", listOf("RPG", "Indie")), "10")!!
        assertEquals("game", d.type); assertEquals(listOf("rpg", "indie"), d.genres); assertEquals(2026, d.year); assertFalse(d.adult)
        // Mature games are flagged by age, Steam's mature genres or its adult content descriptors, and left out.
        assertTrue(DiscoverySources.parseSteamDetails("""{"9":{"success":true,"data":{"type":"game","required_age":"18","genres":[]}}}""", "9")!!.adult)
        assertTrue(DiscoverySources.parseSteamDetails(steamDetails("9", "game", listOf("Casual", "Sexual Content")), "9")!!.adult)
        assertTrue(DiscoverySources.parseSteamDetails("""{"9":{"success":true,"data":{"type":"game","required_age":0,"content_descriptors":{"ids":[3]}}}}""", "9")!!.adult)
        assertNull(DiscoverySources.parseSteamDetails("""{"10":{"success":false}}""", "10"))
    }

    @Test fun steamLeavesOutHardwareAndKeepsHonestMissingRatings() = runBlocking {
        val net = net { url ->
            when {
                "featuredcategories" in url -> steamFeatured
                "appdetails?appids=10&" in url -> steamDetails("10", "game", listOf("RPG"))
                "appdetails?appids=1675200&" in url -> steamDetails("1675200", "hardware", emptyList())
                "appdetails?appids=11&" in url -> steamDetails("11", "game", listOf("Casual"))
                "appdetails?appids=12&" in url -> throw java.io.IOException("429")
                "appdetails?appids=13&" in url -> steamDetails("13", "game", listOf("Nudity"))
                "appreviews/10" in url -> steamReviews10
                "appreviews/11" in url -> steamReviewsNone
                else -> error("unexpected $url")
            }
        }
        val a = DiscoverySources.fetchAll(net, koboOn = false).first { it.category == MediaType.GAME }
        assertNull(a.error)
        assertEquals(listOf("10", "11"), a.candidates.map { it.sourceId }.sorted())  // hardware, unknown details and mature games left out
        val moss = a.candidates.first { it.sourceId == "11" }
        assertNull(moss.rating); assertEquals("No rating on Steam", Discovery.ratingLine(moss))
        assertEquals("90% positive on Steam (1,000 reviews)", Discovery.ratingLine(a.candidates.first { it.sourceId == "10" }))
    }

    @Test fun aFailedSourceGivesAnErrorNeverFakeItems() = runBlocking {
        val answers = DiscoverySources.fetchAll(net { throw java.io.IOException("offline") }, koboOn = true)
        assertEquals(Discovery.categories(true).toSet(), answers.map { it.category }.toSet())
        answers.forEach { assertTrue(it.candidates.isEmpty()); assertTrue(it.error != null) }
        // A broken answer (not the source's shape) is an error too, not an empty "fresh" list.
        val broken = DiscoverySources.fetchAll(net { "{}" }, koboOn = false).first { it.category == MediaType.ANIME }
        assertTrue(broken.error != null)
    }

    @Test fun keyShapeFollowsD128() {
        assertEquals("disc:steam:1245620", Discovery.key("steam", "1245620"))
        assertEquals("disc:anilist:21", Discovery.key("AniList", "21"))
        assertEquals(Discovery.key("googlebooks", "AbC_dE"), Discovery.key("googlebooks", "AbC_dE"))  // stable over refreshes
        assertNotEquals(Discovery.key("googlebooks", "abc"), Discovery.key("googlebooks", "ABC"))
        assertTrue(Regex("disc:[a-z0-9]+:[a-z0-9-]+").matches(Discovery.key("openlibrary", "/works/OL1W")))
    }

    // ---------- AC2: feedback changes the order; dislike hides, also after a restart ----------

    private val anime by lazy { DiscoverySources.parseAniList(aniList, MediaType.ANIME) }

    @Test fun rankingIsHonestAndDeterministic() {
        val r = Discovery.rank(anime, emptyList(), emptyMap(), emptyList(), koboOn = false)[MediaType.ANIME]!!
        // Long War: 88 with 90,000 ratings; Star Garden: 86 with 3,500; Quiet Cafe: 78 with only 40 (pulled to 65);
        // Kuroi Mori: no rating (60, never above an average title).
        assertEquals(listOf("104", "101", "103", "102"), r.map { it.candidate.sourceId })
        assertEquals(r, Discovery.rank(anime.reversed(), emptyList(), emptyMap(), emptyList(), koboOn = false)[MediaType.ANIME])
    }

    @Test fun likeAndNotMyGenreMoveTheOrder() {
        val cafe = anime.first { it.sourceId == "103" }
        val s0 = DiscoveryState().merged(listOf(SourceAnswer(MediaType.ANIME, anime)), 1, null)
        val liked = s0.withFeedback(cafe, Verdict.LIKE, now = 2)
        val r1 = Discovery.rank(liked.allCandidates(), emptyList(), emptyMap(), liked.feedback, false)[MediaType.ANIME]!!
        assertEquals("103", r1.first().candidate.sourceId)
        assertTrue(r1.first().reasons.contains("You liked this"))
        // "Not my genre" on Long War hides it and lowers Action/Fantasy: Star Garden (fantasy) loses 2 x 3 points.
        val war = anime.first { it.sourceId == "104" }
        val s2 = s0.withFeedback(war, Verdict.DISLIKE, DislikeReason.NOT_MY_GENRE, 3)
        val r2 = Discovery.rank(s2.allCandidates(), emptyList(), emptyMap(), s2.feedback, false)[MediaType.ANIME]!!
        assertEquals(listOf("101", "103", "102"), r2.map { it.candidate.sourceId })
        val star = r2.first { it.candidate.sourceId == "101" }
        assertEquals(Discovery.honest(star.candidate) - 2 * Discovery.TASTE_POINTS, star.score, 1e-9)
        assertTrue(star.reasons.contains("Less your thing: Fantasy"))
    }

    @Test fun tooLongLowersOnlyLongTitlesAndAlreadyKnowOnlyHides() {
        val war = anime.first { it.sourceId == "104" }
        val kuroi = anime.first { it.sourceId == "102" }
        val s = DiscoveryState().merged(listOf(SourceAnswer(MediaType.ANIME, anime)), 1, null)
            .withFeedback(kuroi, Verdict.DISLIKE, DislikeReason.TOO_LONG, 2)
        val r = Discovery.rank(s.allCandidates(), emptyList(), emptyMap(), s.feedback, false)[MediaType.ANIME]!!
        assertFalse(r.any { it.candidate.key == kuroi.key })
        assertEquals(Discovery.honest(war) - Discovery.TOO_LONG_PENALTY, r.first { it.candidate.key == war.key }.score, 1e-9)
        assertEquals(Discovery.honest(anime[0]), r.first { it.candidate.sourceId == "101" }.score, 1e-9)
        val k = DiscoveryState().merged(listOf(SourceAnswer(MediaType.ANIME, anime)), 1, null).withFeedback(war, Verdict.DISLIKE, DislikeReason.ALREADY_KNOW, 2)
        val rk = Discovery.rank(k.allCandidates(), emptyList(), emptyMap(), k.feedback, false)[MediaType.ANIME]!!
        assertEquals(listOf("101", "103", "102"), rk.map { it.candidate.sourceId })
        assertEquals(Discovery.honest(anime[0]), rk[0].score, 1e-9)  // taste untouched
    }

    @Test fun dislikeStaysAfterARestartAndUndoWorks() {
        val store = DiscoveryStore(tmp.newFile("discovery.json").also { it.delete() })
        assertEquals(DiscoveryState(), store.read())  // no file = fresh
        val war = anime.first { it.sourceId == "104" }
        store.write(DiscoveryState().merged(listOf(SourceAnswer(MediaType.ANIME, anime)), 1, mapOf(7L to listOf("fantasy"))).withFeedback(war, Verdict.DISLIKE, DislikeReason.JUST_HIDE, 2))
        val again = DiscoveryStore(java.io.File(tmp.root, "discovery.json")).read()  // a new store = the app restarted
        assertEquals(listOf(war.key), again.feedback.map { it.key })
        assertEquals(mapOf(7L to listOf("fantasy")), again.libraryTags)
        assertFalse(Discovery.rank(again.allCandidates(), emptyList(), emptyMap(), again.feedback, false)[MediaType.ANIME]!!.any { it.candidate.key == war.key })
        val undone = again.withFeedback(war, null, now = 3)
        assertTrue(undone.feedback.isEmpty())
        // A changed verdict replaces the old one (one feedback per title).
        assertEquals(1, again.withFeedback(war, Verdict.LIKE, now = 4).feedback.size)
    }

    @Test fun aBrokenFileOnlyResetsTheProof() {
        val f = tmp.newFile("discovery.json"); f.writeText("{not json")
        assertEquals(DiscoveryState(), DiscoveryStore(f).read())
    }

    // ---------- AC3: offline keeps the last result, with its error ----------

    @Test fun offlineKeepsTheLastGoodListAndSaysSo() {
        val s1 = DiscoveryState().merged(listOf(SourceAnswer(MediaType.ANIME, anime)), 100, null)
        val s2 = s1.merged(listOf(SourceAnswer(MediaType.ANIME, emptyList(), "IOException"), SourceAnswer(MediaType.SERIES, emptyList(), "IOException")), 200, null)
        assertEquals(anime, s2.categories[MediaType.ANIME]!!.candidates)
        assertEquals(100, s2.categories[MediaType.ANIME]!!.fetchedAt)
        assertEquals("IOException", s2.categories[MediaType.ANIME]!!.lastError)
        assertTrue(s2.categories[MediaType.SERIES]!!.candidates.isEmpty())
        // The next good answer clears the error.
        val s3 = s2.merged(listOf(SourceAnswer(MediaType.ANIME, anime.take(1))), 300, null)
        assertNull(s3.categories[MediaType.ANIME]!!.lastError)
        assertEquals(1, s3.categories[MediaType.ANIME]!!.candidates.size)
    }

    // ---------- AC4 / AC5: Kobo off = no e-books; the owner's list is only read ----------

    @Test fun koboOffMeansNoEbookCategoryOrCandidates() {
        assertFalse(MediaType.EBOOK in Discovery.categories(false))
        assertTrue(MediaType.EBOOK in Discovery.categories(true))
        val books = DiscoverySources.parseOpenLibrary(openLibrary, MediaType.EBOOK)
        assertNull(Discovery.rank(books, emptyList(), emptyMap(), emptyList(), koboOn = false)[MediaType.EBOOK])
        assertEquals(2, Discovery.rank(books, emptyList(), emptyMap(), emptyList(), koboOn = true)[MediaType.EBOOK]!!.size)
        val off = runBlocking { DiscoverySources.fetchAll(net { throw java.io.IOException() }, koboOn = false) }
        assertFalse(off.any { it.category == MediaType.EBOOK })
    }

    @Test fun titlesTheOwnerHasAreLeftOutAndTheListIsNotChanged() {
        val lib = listOf(
            item(1, "Star Garden", MediaType.ANIME),                                             // same title
            item(2, "Something else", MediaType.ANIME, source = "anilist", externalId = "103"),  // same source id
            item(3, "Long War", MediaType.MANGA),                                                // other type: still shown
        )
        val before = lib.toList()
        val r = Discovery.rank(anime, lib, emptyMap(), emptyList(), false)[MediaType.ANIME]!!
        assertEquals(listOf("104", "102"), r.map { it.candidate.sourceId })
        assertEquals(before, lib)
    }

    @Test fun tasteComesFromTheOwnersLinkedTitles() {
        val lib = listOf(
            item(1, "Loved", MediaType.ANIME, Status.FINISHED, rating = 5),
            item(2, "Dropped", MediaType.ANIME, Status.ON_HOLD, shelf = Shelf.ABANDONED),
            item(3, "Disliked", MediaType.ANIME, Status.FINISHED, rating = 1),
        )
        val tags = mapOf(1L to listOf("slice of life"), 2L to listOf("action"), 3L to listOf("action", "horror"))
        val t = Discovery.taste(lib, tags, emptyList())
        assertEquals(2.0, t["slice of life"]!!, 1e-9); assertEquals(-2.5, t["action"]!!, 1e-9); assertEquals(-1.5, t["horror"]!!, 1e-9)
        val r = Discovery.rank(anime, lib, tags, emptyList(), false)[MediaType.ANIME]!!
        // Long War (action) drops from first to second; Quiet Cafe gains 2 x 3 points and says why.
        assertEquals(listOf("101", "104", "103", "102"), r.map { it.candidate.sourceId })
        val cafe = r.first { it.candidate.sourceId == "103" }
        assertEquals(Discovery.honest(cafe.candidate) + 2 * Discovery.TASTE_POINTS, cafe.score, 1e-9)
        assertTrue(cafe.reasons.contains("Matches what you enjoy: Slice of life"))
    }

    @Test fun libraryTagsAskOnlyForLinkedIdsAndSurviveFailures() = runBlocking {
        val asked = mutableListOf<String>()
        val net = FakeNet { url, body ->
            asked += url + (body ?: "")
            when {
                "anilist" in url -> """{"data":{"Page":{"media":[{"id":21,"genres":["Action","Comedy"]}]}}}"""
                "tvmaze.com/shows/9" in url -> """{"id":9,"genres":["Drama"]}"""
                else -> throw java.io.IOException("down")
            }
        }
        val lib = listOf(
            item(1, "A", MediaType.ANIME, source = "anilist", externalId = "21"),
            item(2, "S", MediaType.SERIES, source = "tvmaze", externalId = "9"),
            item(3, "G", MediaType.GAME, source = "steam", externalId = "70"),
            item(4, "Private", MediaType.MANGA),  // not linked: nothing about it leaves the phone
        )
        val t = DiscoverySources.libraryTags(net, lib)
        assertEquals(mapOf(1L to listOf("action", "comedy"), 2L to listOf("drama")), t)
        assertFalse(asked.any { "Private" in it || "\"A\"" in it })
        assertEquals(3, asked.size)
    }

    @Test fun topIsClampedToFiveToTwenty() {
        val many = (1..30).map { Candidate(Discovery.key("steam", "$it"), MediaType.GAME, "steam", "$it", "Game $it", rating = 50 + it, ratingCount = 100) }
        assertEquals(10, Discovery.rank(many, emptyList(), emptyMap(), emptyList(), false)[MediaType.GAME]!!.size)
        assertEquals(5, Discovery.rank(many, emptyList(), emptyMap(), emptyList(), false, top = 1)[MediaType.GAME]!!.size)
        assertEquals(20, Discovery.rank(many, emptyList(), emptyMap(), emptyList(), false, top = 99)[MediaType.GAME]!!.size)
    }

    @Test fun discoverIsNoLongerAHiddenSettingsProofPage() {
        // P7-01 build: Discover is its own screen (Library › Discover) in every build; the proof's Settings page is gone.
        assertNull(SettingsRoutes.pageKey("discover", isTest = true, workshopOn = true))
        assertNull(SettingsRoutes.pageKey("discover", isTest = false, workshopOn = true))
    }

    @Test fun requestsUseOnlyTheFreeHttpsSources() = runBlocking {
        val urls = java.util.Collections.synchronizedList(mutableListOf<String>())
        DiscoverySources.fetchAll(FakeNet { url, _ -> urls += url; throw java.io.IOException() }, koboOn = true, today = LocalDate.of(2026, 12, 16))
        assertTrue(urls.isNotEmpty())
        val hosts = urls.map { java.net.URI(it).also { u -> assertEquals("https", u.scheme) }.host }.toSet()
        assertEquals(setOf("graphql.anilist.co", "api.tvmaze.com", "openlibrary.org", "store.steampowered.com"), hosts)
        assertTrue(urls.contains("https://api.tvmaze.com/schedule/web?date=2026-12-16&country=US"))
    }

    private fun net(get: (String) -> String) = FakeNet { u, _ -> get(u) }

    private class FakeNet(val answer: (String, String?) -> String) : Fetch {
        override fun get(url: String): String = answer(url, null)
        override fun post(url: String, body: String): String = answer(url, body)
    }
}
