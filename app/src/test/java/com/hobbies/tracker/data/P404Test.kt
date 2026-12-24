package com.hobbies.tracker.data

import com.hobbies.tracker.data.ConnectedApps.Service as CaService
import com.hobbies.tracker.data.ConnectedApps.State as CaState
import com.hobbies.tracker.data.ScrollLearning.ShortsButton as SbB
import com.hobbies.tracker.data.ScrollLearning.Style as SlS
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.Lengths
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
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * P4-04 (D111–D117): failing-first cases per sub-scope (written against `integration` 6555ae3, where each part below
 * fails or does not compile) plus the accepted behaviour each part must keep. Synthetic titles only, no key, no network.
 */
class P404Test {
    private val zone: ZoneId = ZoneOffset.UTC
    private fun ms(t: LocalDateTime) = t.toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun log(i: Item, at: Long, minutes: Int = 30, kind: String = "PLUS") = LogEntry(0, i.id, i.moment, i.type, at, minutes, 1.0, kind)

    // ------------------------------------------------------------------ D117 (DEF-32): no future logs in period stats

    private val wed = LocalDateTime.of(2026, 12, 2, 12, 0)
    private val manga = Item(1, "P404 Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 5, addedAt = 0)

    @Test fun d117_futureLogLeftOutOfEveryPeriod() {
        val now = ms(wed)
        val logs = listOf(log(manga, now - 3_600_000, 20), log(manga, now + 3_600_000, 500), log(manga, ms(wed.plusDays(2)), 400))
        for (p in Wellbeing.Period.entries) {
            val s = Wellbeing.summary(p, listOf(manga), logs, wed.toLocalDate(), zone, now)
            assertEquals("$p counts only the past log", 20, s.time.total)
            assertEquals("$p active days", 1, s.activeDays)
        }
    }

    @Test fun d117_futureCountsOnceItsTimeHasCome() {
        val now = ms(wed)
        val logs = listOf(log(manga, now + 3_600_000, 500))
        assertEquals(0, Wellbeing.summary(Wellbeing.Period.WEEK, listOf(manga), logs, wed.toLocalDate(), zone, now).time.total)
        assertEquals(500, Wellbeing.summary(Wellbeing.Period.WEEK, listOf(manga), logs, wed.toLocalDate(), zone, now + 7_200_000).time.total)
    }

    @Test fun d117_futureFinishAndWeekRecap() {
        val now = ms(wed)
        val done = manga.copy(id = 2, title = "P404 Done", status = Status.FINISHED, finishedAt = now + 86_400_000)
        val mon = LocalDate.of(2026, 11, 30)
        val w = WeekSummary.build(listOf(manga, done), listOf(log(manga, now - 1000, 10), log(manga, now + 1000, 99)), mon, mon.plusDays(6), zone, now = now)
        assertEquals(10, w.minutes)
        assertTrue("a finish dated tomorrow is not finished yet", w.finished.isEmpty())
        assertTrue(w.highlights.none { it.contains("Finished") })
        assertEquals(0, Wellbeing.summary(Wellbeing.Period.WEEK, listOf(done), emptyList(), wed.toLocalDate(), zone, now).finished)
        // Accepted behaviour: past logs and finishes count exactly as before.
        val past = done.copy(finishedAt = now - 1000)
        assertEquals(1, Wellbeing.summary(Wellbeing.Period.WEEK, listOf(past), emptyList(), wed.toLocalDate(), zone, now).finished)
    }

    // ------------------------------------------------------------------ D116 (DEF-30): the re-created card

    private val pick = Item(10, "P404 Pick", MediaType.GAME, Moment.DECK, Status.ACTIVE, addedAt = 0)

    @Test fun d116_savedStateRoundTrip() {
        val s = ScrollLearning.Shown(ScrollLearning.Style.BEST, Moment.DECK, 10, "You usually play")
        assertEquals(s, ScrollLearning.Shown.fromStrings(s.toStrings()))
        val none = ScrollLearning.Shown(ScrollLearning.Style.PHONE_DOWN, Moment.BEDTIME, null, null)
        assertEquals(none, ScrollLearning.Shown.fromStrings(none.toStrings()))
        assertNull(ScrollLearning.Shown.fromStrings(null))
        assertNull(ScrollLearning.Shown.fromStrings(arrayOf("NOPE", "DECK", "", "")))
        assertNull(ScrollLearning.Shown.fromStrings(arrayOf("BEST", "DECK")))
    }

    @Test fun d116_replayShowsTheSameTitle() {
        val s = ScrollLearning.Shown(ScrollLearning.Style.BEST, Moment.DECK, 10, "why")
        assertEquals(s, ScrollLearning.replay(s, listOf(pick), emptySet()))
        // Next up of its moment still counts (the manga card can show the top of the queue).
        val queued = pick.copy(status = Status.UP_NEXT)
        assertEquals(s, ScrollLearning.replay(s, listOf(queued), emptySet()))
        val night = ScrollLearning.Shown(ScrollLearning.Style.PHONE_DOWN, Moment.BEDTIME, null, null)
        assertEquals(night, ScrollLearning.replay(night, emptyList(), emptySet()))
    }

    @Test fun d116_ineligibleFallsBackToCalm() {
        val s = ScrollLearning.Shown(ScrollLearning.Style.BEST, Moment.DECK, 10, "why")
        val calm = ScrollLearning.CALM
        assertEquals(calm, ScrollLearning.replay(s, emptyList(), emptySet()))                                   // deleted
        assertEquals(calm, ScrollLearning.replay(s, listOf(pick.copy(status = Status.FINISHED)), emptySet()))   // finished
        assertEquals(calm, ScrollLearning.replay(s, listOf(pick.copy(status = Status.ON_HOLD, shelf = Shelf.SOMEDAY)), emptySet()))
        assertEquals(calm, ScrollLearning.replay(s, listOf(pick.copy(moment = Moment.BIG_SCREEN)), emptySet())) // moved
        val kobo = ScrollLearning.Shown(ScrollLearning.Style.KOBO, Moment.KOBO, 11, null)
        val book = Item(11, "P404 Book", MediaType.EBOOK, Moment.KOBO, Status.ACTIVE, addedAt = 0)
        assertEquals(kobo, ScrollLearning.replay(kobo, listOf(book), emptySet()))
        // Review round 1: a night card stays a night card (phone down, its own moment), never the daytime "Quick pause".
        val nightCalm = ScrollLearning.Shown(ScrollLearning.Style.PHONE_DOWN, Moment.BEDTIME, null, null)
        assertEquals("Kobo switched off meanwhile", nightCalm, ScrollLearning.replay(kobo, listOf(book), setOf(Moment.KOBO)))
        assertEquals("book finished meanwhile", nightCalm, ScrollLearning.replay(kobo, listOf(book.copy(status = Status.FINISHED)), emptySet()))
        val bed = ScrollLearning.Shown(ScrollLearning.Style.PHONE_DOWN, Moment.BEDTIME, null, null)
        assertEquals(bed, ScrollLearning.replay(bed, emptyList(), emptySet()))
        assertEquals(ScrollLearning.Style.NONE, calm.style); assertNull(calm.itemId)
    }

    @Test fun d116_recordedCatchReplaysItsShowing() {
        val c = Catch("c:1:1", 0, "UTC", "app", ScrollLearning.CARD_OPEN, "MANGA", 1, "QUICK", false)
        assertEquals(ScrollLearning.Shown(ScrollLearning.Style.MANGA, Moment.QUICK, 1, null), ScrollLearning.shownOf(c))
        assertNull(ScrollLearning.shownOf(c.copy(style = "??")))
    }

    @Test fun d116_cardsUseTheSavedStateAndNeverRecordTwice() {
        for (f in listOf("ui/InterceptActivity.kt", "ui/BlockActivity.kt")) {
            val s = src("java/com/hobbies/tracker/$f")
            assertTrue(f, s.contains("override fun onSaveInstanceState(outState: Bundle)") && s.contains("outState.putStringArray(SHOWN_KEY, it.toStrings())"))
            assertTrue(f, s.contains("restored?.let { ScrollCatches.replay(applicationContext, it) } ?: ScrollCatches.plan("))
        }
        val sc = src("java/com/hobbies/tracker/system/ScrollCatches.kt")
        assertTrue(sc.contains("return Plan(r.style, r.moment, item, r.reason, null, replayed = true)"))
        assertTrue(sc.contains("(get(c).records.firstOrNull { it.id == catchId }?.let(ScrollLearning::shownOf) ?: firstShownOf(catchId))"))
    }

    // ------------------------------------------------------------------ D115 (DEF-28): ranking reuses B20 data

    private val now = ms(wed)
    private fun look(chapters: Int? = null, episodes: List<Int>? = null, ongoing: Boolean? = null, planned: Int? = null, epMin: Int? = null,
                     minutes: Int = 600, source: String = "anilist", conf: Confidence = Confidence.MEDIUM) =
        LengthEstimate(minutes, source = source, confidence = conf.name, at = now, ongoing = ongoing, chapters = chapters, episodes = episodes, planned = planned, episodeMinutes = epMin)

    @Test fun d115_lookupChaptersGiveOnlyNLeft() {
        val m = manga.copy(chapter = 38, length = look(chapters = 40))
        assertEquals("Only 2 chapters left", WhatNow.almostDone(m, now))
        assertEquals("Almost done", WhatNow.almostDone(m.copy(chapter = 30, length = look(chapters = 34)), now)) // 88 %, 4 left
        assertNull("far from the end", WhatNow.almostDone(m.copy(chapter = 3), now))
    }

    @Test fun d115_ongoingAndMissingMakeNoClaim() {
        assertNull("more chapters coming", WhatNow.almostDone(manga.copy(chapter = 38, length = look(chapters = 40, ongoing = true)), now))
        assertNull("nothing known", WhatNow.almostDone(manga.copy(chapter = 38), now))
        val airing = Item(20, "P404 Show", MediaType.ANIME, Moment.BEDTIME, Status.ACTIVE, season = 1, episode = 11, addedAt = 0,
            length = look(episodes = listOf(12), ongoing = true))
        assertNull("airing without a known plan", WhatNow.almostDone(airing, now))
        assertEquals("airing with a known plan", "Only 1 episode left", WhatNow.almostDone(airing.copy(length = look(episodes = listOf(12), ongoing = true, planned = 12)), now))
        assertEquals("ended show", "Only 1 episode left", WhatNow.almostDone(airing.copy(length = look(episodes = listOf(12))), now))
    }

    @Test fun d115_yourOwnNumbersWin() {
        // Your total says 100: 38 of 100 is not almost done, whatever the look-up says.
        assertNull(WhatNow.almostDone(manga.copy(chapter = 38, totalChapters = 100, length = look(chapters = 40)), now))
        // Accepted B22 cases unchanged.
        assertEquals("Only 3 chapters left", WhatNow.almostDone(manga.copy(chapter = 97, totalChapters = 100), now))
        val show = Item(21, "P404 Own show", MediaType.ANIME, Moment.BEDTIME, Status.ACTIVE, season = 1, episode = 9, seasonEpisodes = "10", addedAt = 0,
            length = look(episodes = listOf(24)))
        assertEquals("Only 1 episode left", WhatNow.almostDone(show, now))
    }

    @Test fun d115_gamesOnlyWithATrustedLength() {
        val g = Item(30, "P404 Game", MediaType.GAME, Moment.DECK, Status.ACTIVE, hoursPlayed = 9.0, addedAt = 0)
        assertNull("no length", WhatNow.almostDone(g, now))
        assertNull("LOW confidence", WhatNow.almostDone(g.copy(length = look(minutes = 600, source = "rawg", conf = Confidence.LOW)), now))
        assertEquals("HIGH confidence, 90 %", "Almost done", WhatNow.almostDone(g.copy(length = look(minutes = 600, source = "igdb", conf = Confidence.HIGH)), now))
        assertEquals("MEDIUM confidence", "Almost done", WhatNow.almostDone(g.copy(length = look(minutes = 600, source = "igdb", conf = Confidence.MEDIUM)), now))
        assertEquals("your own length", "Almost done", WhatNow.almostDone(g.copy(length = LengthEstimate.manual(600, now)), now))
        assertNull("played past the estimate", WhatNow.almostDone(g.copy(hoursPlayed = 12.0, length = look(minutes = 600, source = "igdb", conf = Confidence.HIGH)), now))
        assertNull("finished titles never", WhatNow.almostDone(g.copy(status = Status.FINISHED, length = look(minutes = 600, source = "igdb", conf = Confidence.HIGH)), now))
    }

    @Test fun d115_episodeMinutesFromTheLookUp() {
        val show = Item(22, "P404 Long eps", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, season = 1, episode = 2, addedAt = 0, length = look(epMin = 50, source = "tvmaze"))
        assertEquals(50, WhatNow.stepNeed(show))
        assertEquals("yours win", 20, WhatNow.stepNeed(show.copy(episodeMinutes = 20)))
        assertEquals("unknown: the default", MediaType.SERIES.defaultMinutes, WhatNow.stepNeed(show.copy(length = null)))
        // "15 min" no longer claims a 50-minute episode fits.
        val r = WhatNow.rank(listOf(show), emptyList(), WhatNow.Ask(time = WhatNow.Time.M15), wed, now, zone)
        assertTrue(r.single().reasons.none { it.startsWith("Fits") })
    }

    // ------------------------------------------------------------------ D112 (DEF-22): name look-ups never pick silently

    private val duneA = MetaResult("P404 Dune", "openlibrary", "/works/A", creator = "Author One", year = "1965")
    private val duneB = MetaResult("P404 Dune", "openlibrary", "/works/B", creator = "Author Two", year = "2021")
    private val duneG = MetaResult("P404 Dune", "googlebooks", "g1", creator = "Author One", year = "1965")

    @Test fun d112_clearMatchRules() {
        assertEquals(duneA, QuickAddRules.clearMatch("P404 Dune", listOf(duneA)))
        assertEquals("the same work from two sources", duneA, QuickAddRules.clearMatch("P404 Dune", listOf(duneA, duneG)))
        assertNull("two different works", QuickAddRules.clearMatch("P404 Dune", listOf(duneA, duneB)))
        assertNull("the top match is another title", QuickAddRules.clearMatch("P404 Dune", listOf(duneA.copy(title = "P404 Dune Messiah"))))
        assertNull("nothing found", QuickAddRules.clearMatch("P404 Dune", emptyList()))
        assertEquals("other titles don't make it ambiguous", duneA, QuickAddRules.clearMatch("P404 Dune", listOf(duneA, duneB.copy(title = "P404 Dune Messiah"))))
    }

    private object NoNet : Fetch {
        override fun get(url: String): String = throw LookupError("not found", notFound = true)
        override fun post(url: String, body: String): String = throw LookupError("not found", notFound = true)
    }

    @Test fun d112_ambiguousShareIsNeverSavedUnchosen() = runBlocking {
        val info = LinkLookup(NoNet) { _, _ -> listOf(duneA, duneB) }.lookup(ShareLinks.classify("https://www.gog.com/en/game/p404_dune")!!, null, MediaType.GAME)
        assertNull(info.meta); assertTrue(info.ambiguous); assertEquals(2, info.choices.size); assertEquals(LinkLookup.WHICH_ONE, info.note)
        val d0 = QuickAddRules.drafts(ShareLinks.parse("https://www.gog.com/en/game/p404_dune").entries).single()
        val d = QuickAddRules.applyLookup(d0, d0.lookId, info)
        assertTrue(d.needsChoice); assertNull(d.meta); assertEquals(LookupState.CHOOSE, d.lookup)
        assertTrue("Add blocked", QuickAddRules.blocked(d, emptyList(), emptySet()))
        // Even if a save were built, the save check refuses it before anything is written.
        assertEquals(d.title, QuickAddRules.saveProblem(emptyList(), listOf(QuickAddRules.saveOf(d, emptyList(), emptySet()))))
        // A tap on a match, on "No info", a typed title or another type answers the question.
        assertFalse(QuickAddRules.blocked(QuickAddRules.pick(d, duneB), emptyList(), emptySet()))
        assertEquals(duneB, QuickAddRules.pick(d, duneB).meta)
        assertFalse(QuickAddRules.blocked(QuickAddRules.pick(d, null), emptyList(), emptySet()))
        assertFalse(QuickAddRules.editTitle(d, "P404 Dune (my edition)").needsChoice)
        assertFalse(QuickAddRules.changeType(d, MediaType.EBOOK).needsChoice)
        assertNull(QuickAddRules.saveProblem(emptyList(), listOf(QuickAddRules.saveOf(QuickAddRules.pick(d, duneB), emptyList(), emptySet()))))
    }

    @Test fun d112_clearMatchStillFillsIn() = runBlocking {
        val info = LinkLookup(NoNet) { _, _ -> listOf(duneA, duneG) }.byName("P404 Dune", MediaType.EBOOK)
        assertEquals(duneA, info.meta); assertFalse(info.ambiguous)
        val d0 = QuickAddRules.drafts(ShareLinks.parse("https://www.gog.com/en/game/p404_dune").entries).single()
        val d = QuickAddRules.applyLookup(d0, d0.lookId, info)
        assertFalse(d.needsChoice); assertEquals(LookupState.FOUND, d.lookup); assertEquals(duneA, d.meta)
    }

    @Test fun d112_idLookupsUnchanged() = runBlocking {
        val steam = """{"1245620":{"success":true,"data":{"name":"P404 Ring","release_date":{"date":"25 Feb, 2022"},"developers":["Dev"]}}}"""
        val f = object : Fetch {
            override fun get(url: String) = steam
            override fun post(url: String, body: String) = throw LookupError("no")
        }
        val r = LinkLookup(f) { _, _ -> listOf(duneA, duneB) }.lookup(ShareLinks.classify("https://store.steampowered.com/app/1245620/x/")!!, null, null)
        assertEquals("P404 Ring", r.meta?.title); assertFalse(r.ambiguous)
    }

    @Test fun d112_namelessLinksSayWhatToDo() = runBlocking {
        val none = LinkLookup(NoNet) { _, _ -> emptyList() }.lookup(ShareLinks.classify("https://store.playstation.com/en-us/product/UP9000-PPSA01411_00-GAME000000000000")!!, null, MediaType.GAME)
        assertNull(none.title); assertEquals(LinkLookup.NO_NAME, none.note)
        val movie = LinkLookup(NoNet) { _, _ -> emptyList() }.lookup(ShareLinks.classify("https://www.imdb.com/title/tt0111161/")!!, null, null)
        assertNull(movie.meta); assertEquals(LinkLookup.IMDB_MOVIE, movie.note)
    }

    @Test fun d112_backgroundFillInUsesOnlyAClearMatch() {
        val repo = src("java/com/hobbies/tracker/data/Repository.kt")
        // D968: the look-up moved into lookUp (a null answer = nothing filled).
        assertTrue(repo.contains("val best = QuickAddRules.clearMatch(i.title, results) ?: return null"))
        assertFalse(repo.contains("results.firstOrNull() ?: return"))
    }

    // ------------------------------------------------------------------ D113 (DEF-23): one safe transport

    @Test fun d113_everyTitleSearchUsesHttpFetch() {
        val meta = src("java/com/hobbies/tracker/net/Metadata.kt")
        assertFalse("the old transport is gone", meta.contains("LegacyFetch") || meta.contains("HttpURLConnection") || meta.contains("openConnection"))
        assertTrue(meta.contains("rawgKey: String = \"\", net: Fetch = HttpFetch)"))
        assertTrue(meta.contains("suspend fun details(m: MetaResult, net: Fetch = HttpFetch)"))
        Regex("\"(https?://[^\"$]+)").findAll(meta).forEach { assertTrue(it.value, it.groupValues[1].startsWith("https://")) }
    }

    @Test fun d113_searchParsesThroughTheGivenTransport() = runBlocking {
        val asked = mutableListOf<String>()
        val f = object : Fetch {
            override fun get(url: String): String { asked += url; return """[{"show":{"id":7,"name":"P404 Show","premiered":"2020-01-01"}}]""" }
            override fun post(url: String, body: String): String = throw LookupError("no")
        }
        val r = com.hobbies.tracker.net.Metadata.search("P404 Show", MediaType.SERIES, net = f)
        assertEquals("P404 Show", r.single().title)
        assertTrue(asked.single().startsWith("https://api.tvmaze.com/search/shows?q="))
        val d = com.hobbies.tracker.net.Metadata.details(r.single(), object : Fetch {
            override fun get(url: String): String { asked += url; return """[{"episodeOrder":10},{"episodeOrder":8}]""" }
            override fun post(url: String, body: String): String = throw LookupError("no")
        })
        assertEquals(listOf(10, 8), d.seasonEpisodes)
        assertEquals("https://api.tvmaze.com/shows/7/seasons", asked.last())
    }

    // ------------------------------------------------------------------ D114 (DEF-24): IGDB key

    private class Rec(val answer: () -> String) : Fetch {
        val urls = mutableListOf<String>(); val bodies = mutableListOf<String>()
        override fun get(url: String): String { urls += url; return answer() }
        override fun post(url: String, body: String): String { urls += url; bodies += body; return answer() }
        override fun post(url: String, body: String, headers: Map<String, String>, contentType: String): String = post(url, body)
    }

    @Test fun d114_secretOnlyInTheBody() = runBlocking {
        val keys = Lengths.Keys(igdbId = "p404 id", igdbSecret = "p404-s&cret")
        val r = Rec { """{"access_token":"tok","expires_in":3600}""" }
        assertEquals(Lengths.KeyCheck.WORKS, Lengths(r).checkIgdb(keys))
        assertEquals(listOf(Lengths.TOKEN_URL), r.urls)
        assertFalse(r.urls.any { it.contains("p404") || it.contains("client_secret") })
        assertEquals("client_id=p404+id&client_secret=p404-s%26cret&grant_type=client_credentials", r.bodies.single())
    }

    @Test fun d114_checkAnswersPlainlyWithoutTheKey() = runBlocking {
        val keys = Lengths.Keys(igdbId = "p404-id", igdbSecret = "p404-secret")
        assertEquals(Lengths.KeyCheck.REFUSED, Lengths(Rec { throw LookupError("HTTP 400") }).checkIgdb(keys))
        assertEquals(Lengths.KeyCheck.REFUSED, Lengths(Rec { """{"status":400}""" }).checkIgdb(keys))
        assertEquals(Lengths.KeyCheck.OFFLINE, Lengths(Rec { throw java.net.UnknownHostException("id.twitch.tv") }).checkIgdb(keys))
        assertEquals(Lengths.KeyCheck.MISSING, Lengths(Rec { "{}" }).checkIgdb(keys.copy(igdbSecret = "")))
        Lengths.KeyCheck.entries.forEach { assertFalse(it.text.contains("p404")) }
    }

    @Test fun d114_lengthLookUpsSendTheSecretInTheBodyToo() = runBlocking {
        val calls = mutableListOf<Pair<String, String>>()
        val f = object : Fetch {
            override fun get(url: String): String = throw LookupError("no")
            override fun post(url: String, body: String): String = throw LookupError("no")
            override fun post(url: String, body: String, headers: Map<String, String>, contentType: String): String {
                calls += url to body
                return if (url == Lengths.TOKEN_URL) """{"access_token":"tok","expires_in":3600}""" else "[]"
            }
        }
        Lengths(f).find("P404 Game", MediaType.GAME, Lengths.Keys(igdbId = "p404-id", igdbSecret = "p404-secret"))
        assertTrue(calls.isNotEmpty())
        assertTrue(calls.none { (u, _) -> u.contains("p404") })
        assertTrue(calls.first().second.contains("client_secret=p404-secret"))
    }

    @Test fun d114_noBuiltInKey() {
        val gradle = listOf(File("build.gradle.kts"), File("app/build.gradle.kts")).first { it.exists() }.readText()
        listOf("RAWG", "IGDB", "TWITCH").forEach { assertFalse(it, gradle.uppercase().contains("\"$it")) }
        val lengths = src("java/com/hobbies/tracker/net/Lengths.kt")
        assertFalse(lengths.contains("client_secret=\${enc(k.igdbSecret)}&grant_type"))
    }

    // ------------------------------------------------------------------ D111 (DEF-14): Connected apps overview

    @Test fun d111_states() {
        val none = ConnectedApps.Input()
        assertTrue(ConnectedApps.overview(none).all { it.second == CaState.NOT_SET })
        assertEquals(7, ConnectedApps.overview(none).size)
        assertEquals("0 of 7 connected", ConnectedApps.summary(none))
        assertEquals(CaState.SET, ConnectedApps.state(CaService.ANILIST, none.copy(anilistUser = true)))
        assertEquals(CaState.SET, ConnectedApps.state(CaService.TRAKT, none.copy(traktConnected = true)))
        assertEquals(CaState.SET, ConnectedApps.state(CaService.TRAKT, none.copy(traktClientId = true, traktUser = true)))
        assertEquals(CaState.ATTENTION, ConnectedApps.state(CaService.TRAKT, none.copy(traktClientId = true)))
        assertEquals(CaState.ATTENTION, ConnectedApps.state(CaService.LISTEN, none.copy(listenOn = true)))
        assertEquals(CaState.SET, ConnectedApps.state(CaService.LISTEN, none.copy(listenOn = true, listenAccess = true)))
        assertEquals(CaState.ATTENTION, ConnectedApps.state(CaService.STEAM, none.copy(steamKey = true)))
        assertEquals(CaState.SET, ConnectedApps.state(CaService.STEAM, none.copy(steamKey = true, steamId = true)))
        assertEquals(CaState.SET, ConnectedApps.state(CaService.PSN, none.copy(psnRefresh = true, psnDaysLeft = 40)))
        assertEquals(CaState.ATTENTION, ConnectedApps.state(CaService.PSN, none.copy(psnRefresh = true, psnDaysLeft = 3)))
        assertEquals(CaState.ATTENTION, ConnectedApps.state(CaService.PSN, none.copy(psnCode = true)))
        assertEquals(CaState.SET, ConnectedApps.state(CaService.RAWG, none.copy(rawgKey = true)))
        assertEquals(CaState.ATTENTION, ConnectedApps.state(CaService.IGDB, none.copy(igdbId = true)))
        assertEquals(CaState.SET, ConnectedApps.state(CaService.IGDB, none.copy(igdbId = true, igdbSecret = true)))
        assertEquals("2 of 7 connected · 1 needs attention", ConnectedApps.summary(none.copy(anilistUser = true, rawgKey = true, igdbId = true)))
    }

    @Test fun d111_pageWiring() {
        val page = src("java/com/hobbies/tracker/ui/screens/SettingsScreen.kt")
        assertTrue(page.contains("item { ConnectedOverview(s) }"))
        val extras = src("java/com/hobbies/tracker/ui/screens/SettingsExtras.kt")
        ConnectedApps.Service.entries.filter { it != ConnectedApps.Service.RAWG && it != ConnectedApps.Service.IGDB }
            .forEach { assertTrue(it.name, extras.contains("ServiceCard(ConnectedApps.Service.${it.name},")) }
        assertTrue(page.contains("ServiceCard(ConnectedApps.Service.RAWG,") && page.contains("ServiceCard(ConnectedApps.Service.IGDB,"))
        // The rules never see a key: only whether one is there.
        assertFalse(extras.contains("ConnectedApps.Input(") && Regex("""= sec\.\w+,""").containsMatchIn(extras))
    }

    // ------------------------------------------------------------------ Review round 1 (internal reviewers A and B)

    @Test fun r1_d112_twoPagesOfOneSourceAreTwoWorks() {
        // A game search: Steam "Prey" plus two Wikipedia pages "Prey (… video game)": the person must choose.
        val steam = MetaResult("P404 Prey", "steam", "1")
        val w1 = MetaResult("P404 Prey (2006 video game)", "wikipedia", "111")
        val w2 = MetaResult("P404 Prey (2017 video game)", "wikipedia", "222")
        assertNull(QuickAddRules.clearMatch("P404 Prey", listOf(steam, w1, w2)))
        // Different known years without creators: two works.
        assertNull(QuickAddRules.clearMatch("P404 Prey", listOf(steam.copy(year = "2006"), MediaTypeless.rawg("P404 Prey", "2017"))))
    }

    private object MediaTypeless { fun rawg(t: String, y: String) = MetaResult(t, "rawg", "r1", year = y) }

    @Test fun r1_d112_sameAuthorIsOneWorkAcrossSourcesAndEditions() {
        val olFirst = duneA                                   // Open Library: first publication 1965
        val gbEdition = duneG.copy(year = "2019")             // Google Books: an edition's date
        val gbOther = duneG.copy(externalId = "g2", year = "2005")
        assertEquals(olFirst, QuickAddRules.clearMatch("P404 Dune", listOf(olFirst, gbEdition)))
        assertEquals(gbEdition, QuickAddRules.clearMatch("P404 Dune", listOf(gbEdition, gbOther)))
        assertNull("another author", QuickAddRules.clearMatch("P404 Dune", listOf(olFirst, gbEdition, duneB.copy(source = "googlebooks"))))
    }

    @Test fun r1_d112_findInfoAgainKeepsAddBlocked() = runBlocking {
        val info = LinkLookup(NoNet) { _, _ -> listOf(duneA, duneB) }.lookup(ShareLinks.classify("https://www.gog.com/en/game/p404_dune")!!, null, MediaType.GAME)
        val d0 = QuickAddRules.drafts(ShareLinks.parse("https://www.gog.com/en/game/p404_dune").entries).single()
        val d = QuickAddRules.applyLookup(d0, d0.lookId, info)
        val (loading, id) = QuickAddRules.startLookup(d)
        assertTrue("still waiting for a choice while it searches again", QuickAddRules.blocked(loading, emptyList(), emptySet()))
        // External review closeout (reversed): once two works were offered, a search again that finds only one candidate
        // doesn't answer the question; the person still taps a match or No info.
        val clear = QuickAddRules.applyLookup(loading, id, com.hobbies.tracker.net.LinkInfo(meta = duneA, title = duneA.title, choices = listOf(duneA)))
        assertTrue(clear.needsChoice)
    }

    @Test fun r1_d112_choicesShowYearCreatorAndSource() {
        val l = QuickAddRules.choiceLabel(duneB)
        assertTrue(l, l.contains("2021") && l.contains("Author Two") && l.contains("Open Library"))
        assertEquals("P404 X", QuickAddRules.choiceLabel(MetaResult("P404 X", "")))
    }

    @Test fun r1_d112_goodreadsByIdIsNotAQuestion() = runBlocking {
        val f = object : Fetch {
            override fun get(url: String) = """{"docs":[{"key":"/works/OL1W","title":"P404 Dune","author_name":["Author One"],"first_publish_year":1965}]}"""
            override fun post(url: String, body: String) = throw LookupError("no")
        }
        val r = LinkLookup(f) { _, _ -> listOf(duneA, duneB) }.lookup(ShareLinks.classify("https://www.goodreads.com/book/show/404-p404-dune")!!, null, MediaType.EBOOK)
        assertEquals("P404 Dune", r.meta?.title); assertFalse(r.ambiguous); assertNull(r.note)
    }

    @Test fun r1_d114_onlyAClearNoMeansABadKey() = runBlocking {
        val keys = Lengths.Keys(igdbId = "p404-id", igdbSecret = "p404-secret")
        assertEquals(Lengths.KeyCheck.REFUSED, Lengths(Rec { throw LookupError("HTTP 401") }).checkIgdb(keys))
        assertEquals(Lengths.KeyCheck.REFUSED, Lengths(Rec { throw LookupError("HTTP 403") }).checkIgdb(keys))
        assertEquals(Lengths.KeyCheck.OFFLINE, Lengths(Rec { throw LookupError("HTTP 503") }).checkIgdb(keys))
        assertEquals(Lengths.KeyCheck.OFFLINE, Lengths(Rec { throw LookupError("answer too big") }).checkIgdb(keys))
    }

    @Test fun r1_d117_goalBarsAndHeatmapWaitForTheirTime() {
        val day = wed.toLocalDate()
        val past = log(manga, ms(wed.withHour(10)), minutes = 20)
        val later = log(manga, ms(wed.withHour(13)), minutes = 50)
        val at11 = ms(wed.withHour(11))
        val snap = Snapshot(listOf(manga), listOf(past, later), dayClock = DayClock(fallback = zone))
        assertEquals(20, snap.minutesOn(day, at11))
        assertEquals(mapOf(Moment.QUICK to 20), snap.momentsOn(day, at11))
        assertEquals(70, snap.minutesOn(day, ms(wed.withHour(14))))
        val monday = day.with(java.time.DayOfWeek.MONDAY).toString()
        val g = Wellbeing.WeekGoal(monday, Wellbeing.GoalKind.MOMENT.name, 2, Moment.QUICK.name)
        assertEquals(1, Wellbeing.goalResult(g, listOf(past, later), zone, at11)!!.done)
        assertEquals(2, Wellbeing.goalResult(g, listOf(past, later), zone, ms(wed.withHour(14)))!!.done)
    }

    @Test fun r1_d117_monthlyRecapAndTickWiring() {
        val fame = src("java/com/hobbies/tracker/ui/screens/Fame.kt")
        assertTrue(fame.contains("Wellbeing.notFuture(s.logs, now)") && fame.contains("Wellbeing.finishedBy(it, now)"))
        val stats = src("java/com/hobbies/tracker/ui/screens/Stats.kt")
        assertTrue(stats.contains("remember(s.items, s.logs, period, today, tick)") && stats.contains("Heatmap(s, today, tick)"))
    }

    @Test fun r1_d116_cardsNoteHowTheyWereBuilt() {
        listOf("InterceptActivity", "BlockActivity").forEach {
            assertTrue(it, src("java/com/hobbies/tracker/ui/$it.kt").contains("ScrollCatches.noteCreation(catchId, restored != null || p.replayed, p.shown)"))
        }
    }

    // ------------------------------------------------------------------ Review round 2

    @Test fun r2_d112_remakesFromOneSourceAreAsked() {
        // An anime and its remake on AniList, both credited to the same original author: two works, the person picks.
        val old = MetaResult("P404 Hunter", "anilist", "136", creator = "P404 Author", year = "1999")
        val remake = MetaResult("P404 Hunter (2011)", "anilist", "11061", creator = "P404 Author", year = "2011")
        assertNull(QuickAddRules.clearMatch("P404 Hunter", listOf(old, remake)))
        val a = MetaResult("P404 Basket", "anilist", "1", creator = "P404 Mangaka", year = "2001")
        assertNull(QuickAddRules.clearMatch("P404 Basket", listOf(a, a.copy(externalId = "2", year = "2019"))))
        // Two Open Library work pages: asked too (the safe side).
        assertNull(QuickAddRules.clearMatch("P404 Dune", listOf(duneA, duneA.copy(externalId = "/works/C"))))
        // Google Books lists editions: the same author there stays one work (book covers keep filling in).
        assertEquals(duneG, QuickAddRules.clearMatch("P404 Dune", listOf(duneG, duneG.copy(externalId = "g9", year = "2019"))))
        // One source, one page, the same work twice: clear.
        assertEquals(old, QuickAddRules.clearMatch("P404 Hunter", listOf(old, old)))
    }

    @Test fun r2_d112_anEmptySearchAgainKeepsTheQuestion() = runBlocking {
        val info = LinkLookup(NoNet) { _, _ -> listOf(duneA, duneB) }.lookup(ShareLinks.classify("https://www.gog.com/en/game/p404_dune")!!, null, MediaType.GAME)
        val d0 = QuickAddRules.drafts(ShareLinks.parse("https://www.gog.com/en/game/p404_dune").entries).single()
        val d = QuickAddRules.applyLookup(d0, d0.lookId, info)
        val (loading, id) = QuickAddRules.startLookup(d)
        val offline = QuickAddRules.applyLookup(loading, id, com.hobbies.tracker.net.LinkInfo(offline = true, note = "offline"))
        assertTrue(offline.needsChoice); assertEquals(d.choices, offline.choices); assertEquals(LookupState.CHOOSE, offline.lookup)
        assertTrue(QuickAddRules.blocked(offline, emptyList(), emptySet()))
        val (l2, id2) = QuickAddRules.startLookup(offline)
        val empty = QuickAddRules.applyLookup(l2, id2, com.hobbies.tracker.net.LinkInfo())
        assertTrue(empty.needsChoice && QuickAddRules.blocked(empty, emptyList(), emptySet()))
        assertFalse(QuickAddRules.blocked(QuickAddRules.pick(empty, null), emptyList(), emptySet()))
    }

    @Test fun r2_d111_cardsFoldOnlyOnceLoaded() {
        val extras = src("java/com/hobbies/tracker/ui/screens/SettingsExtras.kt")
        assertTrue(extras.contains("var chosen by androidx.compose.runtime.saveable.rememberSaveable(svc.name) { mutableStateOf<Boolean?>(null) }"))
        assertTrue(extras.contains("role = androidx.compose.ui.semantics.Role.Button") && extras.contains("stateDescription = if (open) \"Open\" else \"Folded\""))
        assertTrue(extras.contains("LaunchedEffect(ready) { if (ready && chosen == null) chosen = st != ConnectedApps.State.SET }"))
        assertFalse(extras.contains("remember(svc, st == ConnectedApps.State.SET)"))
    }

    // ------------------------------------------------------------------ Review round 3 (owner-allowed small fix)

    @Test fun r3_d114_releaseSearchSendsTheKeyOnlyInTheBody() {
        val r = Rec { """{"access_token":"tok","expires_in":3600}""" }
        com.hobbies.tracker.net.ReleaseSources(r).search("P404 Game", MediaType.GAME, Lengths.Keys(igdbId = "p404-id", igdbSecret = "p404-secret"))
        assertTrue(r.urls.contains(Lengths.TOKEN_URL))
        assertFalse(r.urls.joinToString(), r.urls.any { it.contains("p404") || it.contains("client_secret") })
        assertTrue(r.bodies.any { it.contains("client_secret=p404-secret") })
        assertFalse(src("java/com/hobbies/tracker/net/ReleaseSources.kt").contains("oauth2/token?"))
    }

    @Test fun r3_d112_pendingQuestionNoteSaysToChoose() = runBlocking {
        val info = LinkLookup(NoNet) { _, _ -> listOf(duneA, duneB) }.lookup(ShareLinks.classify("https://www.gog.com/en/game/p404_dune")!!, null, MediaType.GAME)
        val d0 = QuickAddRules.drafts(ShareLinks.parse("https://www.gog.com/en/game/p404_dune").entries).single()
        val (loading, id) = QuickAddRules.startLookup(QuickAddRules.applyLookup(d0, d0.lookId, info))
        val offline = QuickAddRules.applyLookup(loading, id, com.hobbies.tracker.net.LinkInfo(offline = true, note = "Offline. You can still add it by hand."))
        assertEquals(LinkLookup.WHICH_ONE, offline.note)
    }

    // ------------------------------------------------------------------ External review closeout (8.4, build 249)

    // Correction 1 (D112/D115): info attached to a saved title never renames it or replaces its own numbers.
    private val saved = Item(40, "P404 Saved", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 7, totalChapters = 42,
        totalMinutes = 300, episodeMinutes = 12, seasonEpisodes = "10,12", creator = "P404 Own", year = "2001", addedAt = 0)
    private val other = MetaResult("P404 Other Name", "anilist", "p404", coverUrl = "https://example.invalid/c.jpg",
        bannerUrl = "https://example.invalid/b.jpg", description = "P404 info", creator = "P404 Provider", year = "1999",
        totalChapters = 100, seasonEpisodes = listOf(9, 9), episodeMinutes = 30)

    @Test fun c1_attachedInfoKeepsTitleAndOwnNumbers() {
        val m = MetaGuard.merge(saved, other)
        assertEquals("P404 Saved", m.title)
        assertEquals("https://example.invalid/c.jpg", m.coverUrl); assertEquals("https://example.invalid/b.jpg", m.bannerUrl)
        assertEquals("P404 info", m.description); assertEquals("anilist", m.source); assertEquals("p404", m.externalId)
        // The values the hero's boss lengths read (RpgEngine/Runs: totalChapters, episodeMinutes, totalMinutes) and the rest.
        assertEquals(42, m.totalChapters); assertEquals(12, m.episodeMinutes); assertEquals(300, m.totalMinutes)
        assertEquals("10,12", m.seasonEpisodes); assertEquals("P404 Own", m.creator); assertEquals("2001", m.year)
        assertEquals(7, m.chapter); assertEquals(Status.ACTIVE, m.status); assertEquals(saved.id, m.id)
    }

    @Test fun c1_emptyValuesAreFilledIn() {
        val bare = saved.copy(totalChapters = null, episodeMinutes = null, seasonEpisodes = null, creator = null, year = " ")
        val m = MetaGuard.merge(bare, other)
        assertEquals(100, m.totalChapters); assertEquals(30, m.episodeMinutes); assertEquals("9,9", m.seasonEpisodes)
        assertEquals("P404 Provider", m.creator); assertEquals("1999", m.year); assertEquals("P404 Saved", m.title)
        // A look-up without a cover keeps the old one.
        assertEquals(saved.coverUrl, MetaGuard.merge(saved, other.copy(coverUrl = null)).coverUrl)
    }

    @Test fun c1_inFlightEditSurvives() {
        // The look-up started on [saved]; meanwhile the person changed the chapter total. The write uses the title as it
        // is saved now (read inside the write), so the edit stays and only the cover and info change.
        val now = saved.copy(totalChapters = 50)
        assertTrue(MetaGuard.stillFor(saved, now, 3, 3))
        assertEquals(50, MetaGuard.merge(now, other).totalChapters)
        assertFalse("a restore meanwhile writes nothing", MetaGuard.stillFor(saved, now, 3, 4))
    }

    @Test fun c1_bothSavedTitlePathsUseTheMerge() {
        val r = src("java/com/hobbies/tracker/data/Repository.kt")
        assertTrue(r.contains("items.update(MetaGuard.merge(cur, full))"))
        // D968: the background fill-in's details come from lookUp and are written only through applyLookup.
        assertTrue("background fill-in", r.contains("return Metadata.details(best)") && r.contains("return full != null && applyLookup(i, gen, full)"))
        assertTrue("Find cover & info", r.contains("if (applyLookup(i, gen, full)) changed()"))
        assertFalse(r.contains("keepTitle = false)"))
        assertFalse(r.contains("items.update(applyMeta("))
    }

    // Correction 2 (D112): a pending "which one?" question stays until the person chooses.
    private suspend fun pending(): QuickDraft {
        val info = LinkLookup(NoNet) { _, _ -> listOf(duneA, duneB) }.lookup(ShareLinks.classify("https://www.gog.com/en/game/p404_dune")!!, null, MediaType.GAME)
        val d0 = QuickAddRules.drafts(ShareLinks.parse("https://www.gog.com/en/game/p404_dune").entries).single()
        return QuickAddRules.applyLookup(d0, d0.lookId, info)
    }
    private fun gate(d: QuickDraft) = QuickAddRules.blocked(d, emptyList(), emptySet())
    private fun saveCheck(d: QuickDraft) = QuickAddRules.saveProblem(emptyList(), listOf(QuickAddRules.saveOf(d, emptyList(), emptySet())))

    @Test fun c2_aSingleCandidateRetryStillAsks() = runBlocking {
        val d = pending()
        val (loading, id) = QuickAddRules.startLookup(d)
        val one = QuickAddRules.applyLookup(loading, id, com.hobbies.tracker.net.LinkInfo(meta = duneA, title = duneA.title, choices = listOf(duneA)))
        assertTrue(one.needsChoice); assertNull(one.meta); assertEquals(LookupState.CHOOSE, one.lookup)
        assertTrue("UI save gate", gate(one)); assertEquals("repository save check", one.title, saveCheck(one))
        assertTrue(one.choices.containsAll(listOf(duneA, duneB)))
        // A tap answers it.
        assertFalse(gate(QuickAddRules.pick(one, duneA))); assertNull(saveCheck(QuickAddRules.pick(one, duneA)))
        assertFalse(gate(QuickAddRules.pick(one, null)))
    }

    @Test fun c2_aPartialProviderFailureStillAsks() = runBlocking {
        val d = pending()
        val (loading, id) = QuickAddRules.startLookup(d)
        // One provider failed: only one candidate, not marked ambiguous.
        val part = QuickAddRules.applyLookup(loading, id, com.hobbies.tracker.net.LinkInfo(choices = listOf(duneB), note = "One source didn't answer."))
        assertTrue(part.needsChoice); assertTrue(gate(part)); assertEquals(part.title, saveCheck(part))
        assertEquals(LinkLookup.WHICH_ONE, part.note)
        val partMeta = QuickAddRules.applyLookup(loading, id, com.hobbies.tracker.net.LinkInfo(meta = duneB, title = duneB.title))
        assertTrue(partMeta.needsChoice && gate(partMeta))
    }

    @Test fun c2_aTypedTitleThenFindInfoAsksWhenAmbiguous() = runBlocking {
        val d0 = QuickAddRules.drafts(ShareLinks.parse("https://www.gog.com/en/game/p404_dune").entries).single()
        val typed = QuickAddRules.editTitle(d0, "P404 Dune")
        val (loading, id) = QuickAddRules.startLookup(typed)
        val info = LinkLookup(NoNet) { _, _ -> listOf(duneA, duneB) }.byName("P404 Dune", MediaType.EBOOK)
        val d = QuickAddRules.applyLookup(loading, id, info)
        assertTrue(d.needsChoice); assertEquals("P404 Dune", d.title); assertNull(d.meta)
        assertTrue(gate(d)); assertEquals("P404 Dune", saveCheck(d))
        val picked = QuickAddRules.pick(d, duneB)
        assertEquals("the typed title stays", "P404 Dune", picked.title); assertEquals(duneB, picked.meta)
        assertFalse(gate(picked)); assertNull(saveCheck(picked))
    }

    @Test fun c2_manualEntryAndRealChangesStillWork() = runBlocking {
        val d = pending()
        // Typing the same title again is not an answer; a different title or another type is.
        assertTrue(QuickAddRules.editTitle(d, d.title + " ").needsChoice)
        val renamed = QuickAddRules.editTitle(d, "P404 Dune (my edition)")
        assertFalse(renamed.needsChoice); assertNull(saveCheck(renamed))
        assertFalse(QuickAddRules.changeType(d, MediaType.EBOOK).needsChoice)
        // A typed title with a clear match (or nothing found) is used as before, no question.
        val d0 = QuickAddRules.drafts(ShareLinks.parse("https://www.gog.com/en/game/p404_dune").entries).single()
        val (l1, i1) = QuickAddRules.startLookup(QuickAddRules.editTitle(d0, "P404 Dune"))
        val clear = QuickAddRules.applyLookup(l1, i1, LinkLookup(NoNet) { _, _ -> listOf(duneA, duneG) }.byName("P404 Dune", MediaType.EBOOK))
        assertFalse(clear.needsChoice); assertEquals(duneA, clear.meta)
        val (l2, i2) = QuickAddRules.startLookup(QuickAddRules.editTitle(d0, "P404 Unknown"))
        val none = QuickAddRules.applyLookup(l2, i2, com.hobbies.tracker.net.LinkInfo())
        assertFalse(none.needsChoice); assertNull(saveCheck(none))
    }

    // Correction 3 (D117): period numbers are worked out as they stood at the time given.
    @Test fun c3_aLaterLogDoesNotCountBeforeItsTime() {
        val noon = ms(wed)
        val c = Catch("c:p404:1", noon, "UTC", "com.instagram.android", ScrollLearning.CARD_OPEN, "MANGA", manga.id, "QUICK", false)
        val logs = listOf(log(manga, noon + 10 * 60_000L, 10))
        val at1205 = noon + 5 * 60_000L; val at1210 = noon + 10 * 60_000L
        assertEquals(ScrollLearning.Outcome.WAITING, ScrollLearning.outcomes(listOf(c), logs, at1205)[c.id])
        assertEquals(ScrollLearning.Outcome.SUGGESTED, ScrollLearning.outcomes(listOf(c), logs, at1210)[c.id])
        val monday = ms(wed.minusDays(2).withHour(0)); val next = ms(wed.plusDays(5).withHour(0))
        assertEquals("week view at 12:05", 0 to 0, Wellbeing.popupRate(listOf(c), logs, at1205, monday, next))
        assertEquals("week view at 12:10", 1 to 1, Wellbeing.popupRate(listOf(c), logs, at1210, monday, next))
        assertEquals(0, ScrollLearning.summary(listOf(c), logs, at1205, monday).all.total)
        assertEquals(1, ScrollLearning.summary(listOf(c), logs, at1210, monday).all.worked)
        // A pop-up dated later isn't counted at all yet.
        val later = c.copy(id = "c:p404:2", at = noon + 3_600_000L)
        assertNull(ScrollLearning.outcomes(listOf(later), logs, at1210)[later.id])
        assertEquals(0, ScrollLearning.summary(listOf(later), emptyList(), at1210, monday).all.total)
    }

    @Test fun c3_screensRefreshWhenATimeComes() {
        val week = src("java/com/hobbies/tracker/ui/screens/Week.kt")
        assertTrue(week.contains("remember(s, settings, weeksBack, tick) { WeekSummary.of(s, settings, weeksBack) }"))
        val stats = src("java/com/hobbies/tracker/ui/screens/Stats.kt")
        assertTrue(stats.contains("remember(s, settings, today, tick) { com.hobbies.tracker.data.WeekSummary.of(s, settings) }"))
        val fame = src("java/com/hobbies/tracker/ui/screens/Fame.kt")
        assertTrue(fame.contains("LaunchedEffect(snap, monthsBack, tick)") && fame.contains("val tick = minuteTicker()"))
    }

    // Correction 4 (D116): the same card again, or the calm card with a matching button.
    @Test fun c4_recordedBestFitKeepsItsReason() {
        val c = Catch("c:1:2", 0, "UTC", "app", ScrollLearning.CARD_OPEN, "BEST", 10, "DECK", false, reason = "You usually play now")
        assertEquals(ScrollLearning.Shown(ScrollLearning.Style.BEST, Moment.DECK, 10, "You usually play now"), ScrollLearning.shownOf(c))
        // Older records without a reason still read.
        assertNull(ScrollLearning.shownOf(c.copy(reason = null))!!.reason)
    }

    @Test fun c4_aBestFitWhoseMomentIsHiddenIsCalm() {
        val s = ScrollLearning.Shown(ScrollLearning.Style.BEST, Moment.DECK, 10, "why")
        assertEquals(s, ScrollLearning.replay(s, listOf(pick), emptySet(), emptySet()))
        assertEquals(ScrollLearning.CALM, ScrollLearning.replay(s, listOf(pick), emptySet(), setOf(Moment.DECK)))
        // The manga card is not a What now suggestion: hiding a moment elsewhere doesn't change it.
        val m = ScrollLearning.Shown(ScrollLearning.Style.MANGA, Moment.QUICK, 1, null)
        assertEquals(m, ScrollLearning.replay(m, listOf(manga), emptySet(), setOf(Moment.DECK)))
    }

    @Test fun c4_theShortsButtonMatchesTheCard() {
        // The calm card (a daytime suggestion became ineligible): words and action both "Find something better".
        assertEquals(SbB.FIND_BETTER, ScrollLearning.shortsButton(ScrollLearning.CALM.style, ScrollLearning.CALM.moment, false, calm = true))
        // Internal review rounds 1-2: a card with nothing to suggest (no manga at all) keeps its old button, also when
        // re-created (it replays unchanged, see ir2_aCardWithoutATitleReplaysUnchanged).
        assertEquals(SbB.READ_MANGA, ScrollLearning.shortsButton(SlS.NONE, Moment.QUICK, false, calm = false))
        assertEquals(SbB.FIND_BETTER, ScrollLearning.shortsButton(SlS.BEST, Moment.DECK, false))
        assertEquals(SbB.FIND_BETTER, ScrollLearning.shortsButton(SlS.MANGA, Moment.QUICK, false))
        // Night keeps "Phone down".
        assertEquals(SbB.PHONE_DOWN, ScrollLearning.shortsButton(SlS.PHONE_DOWN, Moment.BEDTIME, false))
        // Unchanged cards.
        assertEquals(SbB.READ_MANGA, ScrollLearning.shortsButton(SlS.MANGA, Moment.QUICK, true))
        assertEquals(SbB.GO_TO_PICK, ScrollLearning.shortsButton(SlS.BEST, Moment.DECK, true))
        assertEquals(SbB.KOBO, ScrollLearning.shortsButton(SlS.KOBO, Moment.KOBO, true))
        val block = src("java/com/hobbies/tracker/ui/BlockActivity.kt")
        assertTrue(block.contains("ScrollLearning.ShortsButton.FIND_BETTER -> \"✨ Find something better\""))
        assertTrue(block.contains("ScrollLearning.shortsButton(it, moment, pick != null, calmCard)") && block.contains("calmCard = p.reason == ScrollLearning.CALM_REASON"))
        assertTrue(block.contains("ScrollLearning.ShortsButton.FIND_BETTER -> { startActivity(Intent(this@BlockActivity, MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }"))
        assertTrue(block.contains("answer(if (button == ScrollLearning.ShortsButton.PHONE_DOWN) ScrollLearning.Answer.PHONE_DOWN else ScrollLearning.Answer.HOBBY)"))
    }

    @Test fun c4_aCardWithoutSavedStateReplaysItsCatch() {
        val sc = src("java/com/hobbies/tracker/system/ScrollCatches.kt")
        assertTrue(sc.contains("Catch(catchId, now, zone.id, pkg, card, style.name, item?.id, m?.name, night, reason = reason)"))
        assertTrue(sc.contains("catchOf(style, best.moment, best, false, pick?.reason)"))
        assertTrue(sc.contains("ScrollLearning.replay(shown, items, s.ui.offMoments, s.ui.hiddenMoments)"))
    }

    // Internal review round 1.
    @Test fun ir1_goingBackToTheAskedTitleAsksAgain() = runBlocking {
        val d = pending()
        val away = QuickAddRules.editTitle(d, "P404 Dun")
        assertFalse(away.needsChoice); assertFalse("the which-one note goes", away.note == LinkLookup.WHICH_ONE)
        val back = QuickAddRules.editTitle(away, d.title)
        assertTrue(back.needsChoice); assertTrue(gate(back)); assertEquals(back.title, saveCheck(back))
        // Retyping the same title isn't typing your own: a pick still takes the match's title.
        val same = QuickAddRules.editTitle(d, d.title)
        assertEquals(d.titleEdited, same.titleEdited); assertTrue(same.needsChoice)
        // Answered by a tap: going back no longer asks; another type clears the question for good.
        val picked = QuickAddRules.pick(d, duneA)
        assertFalse(QuickAddRules.editTitle(QuickAddRules.editTitle(picked, "P404 X"), d.title).needsChoice)
        assertFalse(QuickAddRules.editTitle(QuickAddRules.changeType(d, MediaType.EBOOK), d.title).needsChoice)
    }

    @Test fun ir1_anOldCatchFileStillReads() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val old = """{"v":1,"learn":true,"records":[{"id":"c:1:2","at":5,"zone":"UTC","app":"app","card":"open","style":"BEST","itemId":10,"moment":"DECK","night":false}]}"""
        val f = json.decodeFromString(CatchFile.serializer(), old)
        assertNull(f.records.single().reason)
        assertEquals(ScrollLearning.Shown(ScrollLearning.Style.BEST, Moment.DECK, 10, null), ScrollLearning.shownOf(f.records.single()))
        // And a file with a reason, read by a build that doesn't know the field, is ignored there (ignoreUnknownKeys).
        val new = json.encodeToString(CatchFile.serializer(), f.copy(records = f.records.map { it.copy(reason = "why") }))
        assertTrue(new.contains("\"reason\":\"why\""))
    }

    @Test fun ir2_aCardWithoutATitleReplaysUnchanged() {
        val none = ScrollLearning.Shown(ScrollLearning.Style.NONE, Moment.QUICK, null, null)
        assertEquals("no-manga card stays itself", none, ScrollLearning.replay(none, emptyList(), emptySet(), emptySet()))
        assertEquals(SbB.READ_MANGA, ScrollLearning.shortsButton(none.style, none.moment, false, none.reason == ScrollLearning.CALM_REASON))
        // The calm card (instead of a title that became unavailable) stays calm when re-created again.
        val calm = ScrollLearning.replay(ScrollLearning.Shown(ScrollLearning.Style.MANGA, Moment.QUICK, 99, null), emptyList(), emptySet())
        assertEquals(ScrollLearning.CALM, calm)
        val again = ScrollLearning.Shown.fromStrings(calm.toStrings())!!
        assertEquals(ScrollLearning.CALM, ScrollLearning.replay(again, emptyList(), emptySet()))
        assertEquals(SbB.FIND_BETTER, ScrollLearning.shortsButton(again.style, again.moment, false, again.reason == ScrollLearning.CALM_REASON))
    }

    private fun src(path: String): String =
        listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.exists() }.readText()
}
