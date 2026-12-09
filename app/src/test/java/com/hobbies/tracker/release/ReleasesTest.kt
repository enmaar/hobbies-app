package com.hobbies.tracker.release

import com.hobbies.tracker.data.Certainty
import com.hobbies.tracker.data.DigestPlan
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.PendingRelease
import com.hobbies.tracker.data.ReleaseFile
import com.hobbies.tracker.data.ReleaseInfo
import com.hobbies.tracker.data.ReleaseLink
import com.hobbies.tracker.data.ReleaseProblem
import com.hobbies.tracker.data.Releases
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.TitleWatch
import com.hobbies.tracker.data.Upcoming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** B25 (D86–D90): release tracking rules, with simulated provider answers (no network). */
class ReleasesTest {
    private val zone: ZoneId = ZoneId.of("Europe/Brussels")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0, z: ZoneId = zone) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, z).toInstant().toEpochMilli()
    private val t0 = at(2026, 12, 8, 12)

    private val anime = Item(1, "Frieren: Beyond Journey's End", MediaType.ANIME, Moment.BEDTIME, Status.ON_HOLD, shelf = Shelf.CAUGHT_UP, episode = 5, source = "anilist", externalId = "154587")
    private val show = Item(2, "The Boys", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, season = 5, episode = 1, source = "tvmaze", externalId = "15299")
    private val manga = Item(3, "Hajime no Ippo", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 100)
    private val game = Item(4, "Hollow Knight: Silksong", MediaType.GAME, Moment.DECK, Status.ON_HOLD, shelf = Shelf.SOMEDAY, source = "steam", externalId = "1030300")
    private val book = Item(5, "Dungeon Crawler Carl", MediaType.AUDIOBOOK, Moment.CAR, Status.ACTIVE)
    private val items = listOf(anime, show, manga, game, book)
    private val aniLink = ReleaseLink("anilist", "154587", auto = true)
    private val on = ReleaseFile(enabled = true)

    private fun ani(out: Int, nextAt: Long? = null) = ReleaseInfo(out = out, latest = "Episode $out", next = nextAt?.let { Upcoming("Episode ${out + 1}", at = it, certainty = Certainty.CONFIRMED) })

    // ------------------------------------------------------------------ what is followed

    @Test fun followsWatchedAndCaughtUpShowsAndWishlistGamesOnly() {
        assertTrue(Releases.eligible(anime)); assertTrue(Releases.eligible(show)); assertTrue(Releases.eligible(manga)); assertTrue(Releases.eligible(game))
        assertFalse(Releases.eligible(book))
        assertFalse(Releases.eligible(show.copy(status = Status.FINISHED)))
        assertFalse(Releases.eligible(show.copy(status = Status.ON_HOLD, shelf = null)))          // paused
        assertFalse(Releases.eligible(manga.copy(status = Status.ON_HOLD, shelf = Shelf.ABANDONED)))
        assertFalse(Releases.eligible(game.copy(status = Status.ACTIVE)))                         // already playing it
        assertTrue(Releases.eligible(game.copy(status = Status.UP_NEXT, shelf = null)))
    }

    @Test fun offUntilTurnedOnAndPerTitleSwitch() {
        assertFalse(Releases.following(ReleaseFile(), anime))                                     // D87: off by default
        assertTrue(Releases.following(on, anime))
        assertFalse(Releases.following(on.withWatch(1, TitleWatch(follow = false)), anime))
        assertTrue(Releases.following(on.withWatch(1, TitleWatch(follow = true)), anime))
    }

    @Test fun autoLinkUsesTheIdTheTitleAlreadyHas() {
        assertEquals(ReleaseLink("anilist", "154587", auto = true), Releases.autoLink(anime, false))
        assertEquals(ReleaseLink("tvmaze", "15299", auto = true), Releases.autoLink(show, false))
        assertEquals(ReleaseLink("steam", "1030300", auto = true), Releases.autoLink(game, false))
        assertNull(Releases.autoLink(manga, false))                                              // manga: Find release info
        assertNull(Releases.autoLink(game.copy(source = "rawg", externalId = "9"), hasRawg = false))
        assertEquals("rawg", Releases.autoLink(game.copy(source = "rawg", externalId = "9"), hasRawg = true)?.provider)
        assertEquals("777", Releases.autoLink(anime.copy(source = null, externalId = null, linkSource = "anilist", linkId = "777"), false)?.id)
        assertNull(Releases.autoLink(anime.copy(externalId = "abc"), false))
        // Unlinked on purpose: the automatic link is not taken again.
        assertNull(Releases.linkFor(anime, TitleWatch(unlinked = true), false))
        assertEquals("mu", Releases.linkFor(manga, TitleWatch(link = ReleaseLink("mu", "15")), false)?.provider)
    }

    // ------------------------------------------------------------------ simulated releases

    @Test fun firstAnswerIsASilentBaseline() {
        val (w, ev) = Releases.evaluate(anime, TitleWatch(), ani(7), aniLink, t0, zone)
        assertTrue(ev.isEmpty())                       // 2 episodes already out are not announced
        assertEquals(7, w.info?.out)
        assertEquals("2 new episodes out", Releases.newOutText(anime, w))  // but the Caught up badge shows them (D88)
    }

    @Test fun simulatedReleaseIsAnnouncedOnceWithAStableId() {
        val (w1, _) = Releases.evaluate(anime, TitleWatch(), ani(5), aniLink, t0, zone)
        val (w2, ev) = Releases.evaluate(anime, w1, ani(7), aniLink, t0 + 1000, zone)
        assertEquals(1, ev.size)
        assertEquals("anilist:154587:ep:7", ev[0].id)
        assertEquals("Frieren: 2 new, up to Episode 7", ev[0].text)
        // The same answer again (duplicate API response): nothing new.
        val (_, again) = Releases.evaluate(anime, w2, ani(7), aniLink, t0 + 2000, zone)
        assertTrue(again.isEmpty())
        // Already queued or already notified: never added twice.
        val f = Releases.enqueue(on, ev)
        assertEquals(1, Releases.enqueue(f, ev).pending.size)
        val notified = Releases.afterDigest(f, DigestPlan(listOf(ev[0].text), listOf(1), listOf(ev[0].id)), LocalDate.of(2026, 12, 8))
        assertTrue(Releases.enqueue(notified, ev).pending.isEmpty())
        // A provider glitch (7 → 6 → 7) gives the same id, so it is not announced again.
        val (w3, _) = Releases.evaluate(anime, w2, ani(6), aniLink, t0 + 3000, zone)
        val (_, back) = Releases.evaluate(anime, w3, ani(7), aniLink, t0 + 4000, zone)
        assertTrue(Releases.enqueue(notified, back).pending.isEmpty())
    }

    @Test fun oneNewEpisodeSaysWhichOne() {
        val (w1, _) = Releases.evaluate(anime, TitleWatch(), ani(5), aniLink, t0, zone)
        val (_, ev) = Releases.evaluate(anime, w1, ani(6), aniLink, t0, zone)
        assertEquals("Frieren: Episode 6 is out", ev.single().text)
    }

    @Test fun nothingAnnouncedWhenYouAlreadyWatchedIt() {
        val watched = anime.copy(episode = 7)   // e.g. your AniList / Trakt link already counted them
        val (w1, _) = Releases.evaluate(watched, TitleWatch(), ani(5), aniLink, t0, zone)
        assertTrue(Releases.evaluate(watched, w1, ani(7), aniLink, t0, zone).second.isEmpty())
        val (w2, _) = Releases.evaluate(anime.copy(episode = 6), TitleWatch(), ani(5), aniLink, t0, zone)
        val (_, ev) = Releases.evaluate(anime.copy(episode = 6), w2, ani(7), aniLink, t0, zone)
        assertEquals("Frieren: Episode 7 is out", ev.single().text)
    }

    @Test fun pickingAnotherLinkStartsANewBaseline() {
        val (w1, _) = Releases.evaluate(anime, TitleWatch(), ani(5), aniLink, t0, zone)
        val other = ReleaseLink("anilist", "999")
        assertTrue(Releases.evaluate(anime, w1, ani(12), other, t0, zone).second.isEmpty())
    }

    @Test fun seriesCountsSeasonsTheWayTvMazeDoes() {
        val info = ReleaseInfo(out = 18, perSeason = listOf(8, 8, 2), latest = "S3 E2")
        assertEquals(17, Releases.done(show.copy(season = 3, episode = 1), info))
        assertEquals(1, Releases.newCount(show.copy(season = 3, episode = 1), info))
        val link = ReleaseLink("tvmaze", "15299")
        val (w, _) = Releases.evaluate(show.copy(season = 3, episode = 1), TitleWatch(), info.copy(out = 17, perSeason = listOf(8, 8, 1), latest = "S3 E1"), link, t0, zone)
        val (_, ev) = Releases.evaluate(show.copy(season = 3, episode = 1), w, info, link, t0, zone)
        // P4-05 closeout (correction 3): a series release is identified by season and episode.
        assertEquals("tvmaze:15299:s3e2", ev.single().id)
        assertEquals("The Boys: S3 E2 is out", ev.single().text)
    }

    @Test fun mangaCountsAreLabelledReported() {
        val link = ReleaseLink("mu", "15")
        val r = { n: Int -> ReleaseInfo(out = n, latest = "Chapter $n", certainty = Certainty.REPORTED) }
        val (w, _) = Releases.evaluate(manga, TitleWatch(), r(100), link, t0, zone)
        val (w2, ev) = Releases.evaluate(manga, w, r(101), link, t0, zone)
        assertEquals("Hajime no Ippo: Chapter 101 is out (reported)", ev.single().text)
        assertEquals("1 new chapter out (reported)", Releases.newOutText(manga, w2))
    }

    @Test fun wishlistGameReleaseDayIsAnnouncedOnce() {
        val link = ReleaseLink("steam", "1030300")
        val soon = ReleaseInfo(released = false, date = Upcoming("Release", day = "2026-12-10", certainty = Certainty.CONFIRMED))
        val (w, ev0) = Releases.evaluate(game, TitleWatch(), soon, link, t0, zone)
        assertTrue(ev0.isEmpty())
        val (w2, ev) = Releases.evaluate(game, w, soon.copy(released = true), link, t0, zone)
        assertEquals("steam:1030300:out", ev.single().id)
        assertEquals("Hollow Knight is out 🎮", ev.single().text)
        assertTrue(Releases.evaluate(game, w2, soon.copy(released = true), link, t0, zone).second.isEmpty())
        // Already out at the first check: no announcement.
        assertTrue(Releases.evaluate(game, TitleWatch(), soon.copy(released = true), link, t0, zone).second.isEmpty())
    }

    @Test fun changedOrCancelledDatesShowInTheAppOnly() {
        val link = ReleaseLink("steam", "1030300")
        val a = ReleaseInfo(released = false, date = Upcoming("Release", day = "2026-12-10", certainty = Certainty.CONFIRMED))
        val (w, _) = Releases.evaluate(game, TitleWatch(), a, link, t0, zone)
        val (w2, ev) = Releases.evaluate(game, w, a.copy(date = Upcoming("Release", day = "2027-02-20", certainty = Certainty.CONFIRMED)), link, t0, zone)
        assertTrue(ev.isEmpty())
        assertEquals("Moved from Thu 10 Dec", w2.moved)
        // The note stays while the date stays the same.
        assertEquals("Moved from Thu 10 Dec", Releases.evaluate(game, w2, w2.info!!, link, t0, zone).first.moved)
        val (w3, ev3) = Releases.evaluate(game, w2, w2.info!!.copy(cancelled = true), link, t0, zone)
        assertTrue(ev3.isEmpty()); assertEquals("Cancelled", w3.moved)
        val (w4, _) = Releases.evaluate(game, w2, w2.info!!.copy(date = null), link, t0, zone)
        assertTrue(w4.moved!!.startsWith("No date any more"))
        // A TV episode's air time that moves.
        val (s1, _) = Releases.evaluate(anime, TitleWatch(), ani(5, at(2026, 12, 11, 17)), aniLink, t0, zone)
        val (s2, sev) = Releases.evaluate(anime, s1, ani(5, at(2026, 12, 18, 17)), aniLink, t0, zone)
        assertTrue(sev.isEmpty()); assertEquals("Moved from Fri 11 Dec, 17:00", s2.moved)
    }

    // ------------------------------------------------------------------ the digest

    private fun queued(f: ReleaseFile = on) = Releases.enqueue(f, listOf(
        PendingRelease("anilist:154587:ep:7", 1, "Frieren: Episode 7 is out", t0),
        PendingRelease("mu:15:ch:101", 3, "Hajime no Ippo: Chapter 101 is out (reported)", t0 + 1),
        PendingRelease("steam:1030300:out", 4, "Hollow Knight is out 🎮", t0 + 2),
    ))

    @Test fun oneDigestADayAtTheChosenTime() {
        val f = queued()
        assertNull(Releases.digest(f, items, at(2026, 12, 8, 17, 59), zone, quiet = false, driving = false))   // before 18:00
        val plan = Releases.digest(f, items, at(2026, 12, 8, 18, 5), zone, quiet = false, driving = false)
        assertNotNull(plan)
        assertEquals(3, plan!!.lines.size)
        assertEquals(listOf(1L, 3L, 4L), plan.itemIds)
        val after = Releases.afterDigest(f, plan, LocalDate.of(2026, 12, 8))
        assertTrue(after.pending.isEmpty())
        assertEquals(3, after.notified.size)
        // A new release the same evening waits for tomorrow's digest.
        val more = Releases.enqueue(after, listOf(PendingRelease("anilist:154587:ep:8", 1, "Frieren: Episode 8 is out", t0 + 5)))
        assertNull(Releases.digest(more, items, at(2026, 12, 8, 20, 0), zone, quiet = false, driving = false))
        assertNotNull(Releases.digest(more, items, at(2026, 12, 9, 18, 0), zone, quiet = false, driving = false))
    }

    @Test fun neverInQuietHoursWhileDrivingOrWhenOff() {
        val f = queued()
        val t = at(2026, 12, 8, 18, 30)
        assertNull(Releases.digest(f, items, t, zone, quiet = true, driving = false))
        assertNull(Releases.digest(f, items, t, zone, quiet = false, driving = true))
        assertNull(Releases.digest(f.copy(enabled = false), items, t, zone, quiet = false, driving = false))
        // Digest times are kept out of quiet hours (21:00–04:00) and the early morning.
        assertEquals(20, Releases.clampHour(23)); assertEquals(6, Releases.clampHour(2))
    }

    @Test fun digestFollowsYourTimeZone() {
        val f = queued()
        // 17:30 UTC is 18:30 in Brussels (due) but 12:30 in New York (not yet).
        val t = at(2026, 12, 8, 17, 30, ZoneId.of("UTC"))
        assertNotNull(Releases.digest(f, items, t, zone, quiet = false, driving = false))
        assertNull(Releases.digest(f, items, t, ZoneId.of("America/New_York"), quiet = false, driving = false))
        assertEquals(LocalDateTime.of(2026, 12, 9, 18, 0), Releases.nextDigestAt(f, LocalDateTime.of(2026, 12, 8, 18, 30)))
        assertEquals(LocalDateTime.of(2026, 12, 8, 18, 0), Releases.nextDigestAt(f, LocalDateTime.of(2026, 12, 8, 9, 0)))
    }

    @Test fun snoozeHoldsATitleAndOptOutDropsIt() {
        val t = at(2026, 12, 8, 18, 30)
        val snoozed = queued(on.withWatch(3, TitleWatch(snoozeUntil = t + Releases.SNOOZE_MS)))
        val plan = Releases.digest(snoozed, items, t, zone, quiet = false, driving = false)!!
        assertFalse(3L in plan.itemIds)
        val after = Releases.afterDigest(snoozed, plan, LocalDate.of(2026, 12, 8))
        assertEquals(listOf("mu:15:ch:101"), after.pending.map { it.id })      // kept for after the snooze
        assertNotNull(Releases.digest(after, items, t + Releases.SNOOZE_MS + 3600_000, zone, quiet = false, driving = false))
        // Turned off for one title, or the title left the list: it leaves the queue.
        val optOut = queued(on.withWatch(1, TitleWatch(follow = false)))
        assertFalse(1L in Releases.digest(optOut, items, t, zone, quiet = false, driving = false)!!.itemIds)
        val pruned = Releases.prune(optOut, items.map { if (it.id == 4L) it.copy(status = Status.ACTIVE, shelf = null) else it })
        assertEquals(listOf("mu:15:ch:101"), pruned.pending.map { it.id })
        assertTrue(Releases.prune(queued(), items.filter { it.id != 1L }).pending.none { it.itemId == 1L })
    }

    @Test fun notifiedIdsAreCapped() {
        val ids = (1..1100).map { "x:$it" }
        val f = Releases.afterDigest(on, DigestPlan(emptyList(), emptyList(), ids), LocalDate.of(2026, 12, 8))
        assertEquals(Releases.MAX_NOTIFIED, f.notified.size)
        assertEquals("x:1100", f.notified.last())
    }

    @Test fun caughtUpTitleIsNeverChangedByAReleaseCheck() {
        val before = anime
        val (w1, _) = Releases.evaluate(before, TitleWatch(), ani(5), aniLink, t0, zone)
        Releases.evaluate(before, w1, ani(9), aniLink, t0, zone)
        // evaluate only returns the watch and the queued releases: the title itself has no new state.
        assertEquals(Status.ON_HOLD, before.status); assertEquals(Shelf.CAUGHT_UP, before.shelf); assertEquals(5, before.episode)
        assertEquals(Releases.Group.OUT, Releases.group(before, Releases.evaluate(before, w1, ani(9), aniLink, t0, zone).first, aniLink, t0))
    }

    // ------------------------------------------------------------------ status lines and groups

    @Test fun statusLinesExplainEveryState() {
        val now = at(2026, 12, 8, 12)
        assertEquals("Release alerts aren't available for books.", Releases.statusLine(book, TitleWatch(), on, null, now, zone))
        assertEquals("Not linked yet: tap Find release info.", Releases.statusLine(manga, TitleWatch(), on, null, now, zone))
        assertEquals("Off for this title.", Releases.statusLine(anime, TitleWatch(follow = false), on, aniLink, now, zone))
        assertTrue(Releases.statusLine(anime, TitleWatch(), ReleaseFile(), aniLink, now, zone).startsWith("New releases are off"))
        assertEquals(ReleaseProblem.OFFLINE.text, Releases.statusLine(anime, TitleWatch(problem = "OFFLINE", triedAt = now), on, aniLink, now, zone))
        assertTrue(Releases.statusLine(game, TitleWatch(problem = "KEY", okAt = now - 1000, info = ReleaseInfo(released = false)), on, ReleaseLink("rawg", "1"), now, zone).startsWith(ReleaseProblem.KEY.text))
        val stale = TitleWatch(info = ani(5, at(2026, 12, 11, 17)), okAt = at(2026, 12, 1, 9), problem = "OFFLINE")
        val line = Releases.statusLine(anime, stale, on, aniLink, now, zone)
        assertTrue(line, line.startsWith("Couldn't check since Tue 1 Dec"))
        assertTrue(line, line.contains("Episode 6: Fri 11 Dec, 17:00 (confirmed)"))
        assertTrue(Releases.statusLine(anime, TitleWatch(snoozeUntil = now + 1000, info = ani(5)), on, aniLink, now, zone).startsWith("Snoozed until Tue 8 Dec"))
        assertEquals("Release: Q2 2027 (estimated)", Releases.infoText(game, ReleaseInfo(released = false, date = Upcoming("Release", text = "Q2 2027", certainty = Certainty.ESTIMATED)), zone))
        assertEquals("Release: no date yet", Releases.infoText(game, ReleaseInfo(released = false, date = Upcoming("Release", certainty = Certainty.TBA)), zone))
        assertEquals("Out now", Releases.infoText(game, ReleaseInfo(released = true), zone))
    }

    @Test fun releasesScreenGroups() {
        assertEquals(Releases.Group.CANT, Releases.group(manga, TitleWatch(), null, t0))
        assertEquals(Releases.Group.CANT, Releases.group(anime, TitleWatch(problem = "OFFLINE"), aniLink, t0))
        assertEquals(Releases.Group.COMING, Releases.group(anime, TitleWatch(info = ani(5, t0 + 1000)), aniLink, t0))
        assertEquals(Releases.Group.NO_DATE, Releases.group(anime, TitleWatch(info = ani(5)), aniLink, t0))
        assertEquals(Releases.Group.OUT, Releases.group(anime, TitleWatch(info = ani(6)), aniLink, t0))
        assertEquals(Releases.Group.COMING, Releases.group(game, TitleWatch(info = ReleaseInfo(released = false, date = Upcoming("Release", text = "2027", certainty = Certainty.ESTIMATED))), ReleaseLink("steam", "1"), t0))
        assertEquals(Releases.Group.NO_DATE, Releases.group(game, TitleWatch(info = ReleaseInfo(released = false, date = Upcoming("Release", certainty = Certainty.TBA))), ReleaseLink("steam", "1"), t0))
    }

    // ------------------------------------------------------------------ B25 closeout (F01–F04)

    /** F02: an answer asked for before an unlink / relink is not applied; the old link's queue is emptied. */
    @Test fun answersFromAnOlderLinkAreRejectedAndItsQueueDropped() {
        val w0 = TitleWatch(info = ani(5), gen = 0)
        assertTrue(Releases.stillCurrent(anime, w0, 0, aniLink, false))
        val other = ReleaseLink("anilist", "999")
        val relinked = TitleWatch(link = other, gen = 1)
        assertFalse(Releases.stillCurrent(anime, relinked, 0, aniLink, false))                    // other link, newer gen
        assertFalse(Releases.stillCurrent(anime, TitleWatch(link = aniLink, gen = 1), 0, aniLink, false)) // same link picked again
        assertFalse(Releases.stillCurrent(anime, TitleWatch(unlinked = true, gen = 1), 0, aniLink, false))
        assertTrue(Releases.stillCurrent(anime, relinked, 1, other, false))
        val f = on.withWatch(1, w0).copy(pending = listOf(PendingRelease("anilist:154587:ep:6", 1, "x", t0), PendingRelease("tvmaze:15299:ep:9", 2, "y", t0)))
        val g = Releases.relinked(f, 1, relinked)
        assertEquals(listOf("tvmaze:15299:ep:9"), g.pending.map { it.id })
        assertEquals(relinked, g.watch(1))
    }

    /** F03: a cancelled answer announces nothing; an answer without a count keeps the old baseline. */
    @Test fun cancelledAndIncompleteAnswersNeverAnnounce() {
        // P4-05 closeout: a baseline set by a trusted answer (as migration and every real check give it).
        val base = TitleWatch(link = aniLink, info = ani(5), high = 5, based = true)
        val (_, ev) = Releases.evaluate(anime, base, ani(8).copy(cancelled = true, ended = true), aniLink, t0, zone)
        assertTrue(ev.isEmpty())
        val (w1, ev1) = Releases.evaluate(anime, base, ReleaseInfo(out = null), aniLink, t0, zone)
        assertTrue(ev1.isEmpty())
        assertEquals(5, w1.info?.out)                                                               // baseline kept
        val (_, ev2) = Releases.evaluate(anime, w1, ani(6), aniLink, t0, zone)
        assertEquals(listOf("anilist:154587:ep:6"), ev2.map { it.id })
    }

    /** F01: the digest is claimed (ids remembered, day marked) before it is posted, so a second decision finds nothing. */
    @Test fun aClaimedDigestCannotBeClaimedAgain() {
        val f = on.copy(pending = listOf(PendingRelease("anilist:154587:ep:6", 1, "Frieren: Episode 6 is out", t0)))
        val now = at(2026, 12, 8, 18, 5)
        val plan = Releases.digest(f, items, now, zone, quiet = false, driving = false)
        assertNotNull(plan)
        val g = Releases.afterDigest(f, plan!!, LocalDate.of(2026, 12, 8))
        assertNull(Releases.digest(g, items, now + 1000, zone, quiet = false, driving = false))
    }

    /** F04: a waiting driving retry wins over the next daily alarm, and a digest clears it. */
    @Test fun drivingRetryIsKeptUntilTheDigest() {
        val now = at(2026, 12, 8, 18, 5)
        val nextDay = at(2026, 12, 9, 18)
        val retry = now + 30 * 60_000L
        assertEquals(retry, Releases.alarmAt(on.copy(retryAt = retry), nextDay, now))
        assertEquals(nextDay, Releases.alarmAt(on.copy(retryAt = now - 1), nextDay, now))         // already past
        assertEquals(nextDay, Releases.alarmAt(on, nextDay, now))
        val f = on.copy(retryAt = retry, pending = listOf(PendingRelease("a", 1, "x", t0)))
        val plan = Releases.digest(f, items, retry, zone, quiet = false, driving = false)!!
        assertEquals(0L, Releases.afterDigest(f, plan, LocalDate.of(2026, 12, 8)).retryAt)
    }
}
