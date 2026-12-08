package com.hobbies.tracker.release

import com.hobbies.tracker.data.Certainty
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
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.ReleaseSources
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * P4-05 closeout (external review 8.2, corrections 2–7): failing-first regressions for the pure release rules. Each case
 * failed on the reviewed code (849fe76) and passes on the closeout code; the raw before/after runs are in the closeout
 * report. Correction 1 (restore overtaking a check) is in [P405RaceTest].
 */
class P405CloseoutTest {
    private val zone: ZoneId = ZoneId.of("Europe/Brussels")
    private fun at(d: Int, h: Int, mi: Int = 0) = ZonedDateTime.of(2026, 12, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
    private val t0 = at(8, 12)
    private val digestAt = at(8, 18, 30)
    private val on = ReleaseFile(enabled = true, version = Releases.FILE_VERSION)

    private val anime = Item(1, "Frieren", MediaType.ANIME, Moment.BEDTIME, Status.ON_HOLD, shelf = Shelf.CAUGHT_UP, episode = 10, source = "anilist", externalId = "154587", addedAt = 1_000L)
    private val series = Item(2, "The Boys", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, season = 2, episode = 1, source = "tvmaze", externalId = "15299", addedAt = 2_000L)
    private val game = Item(4, "Silksong", MediaType.GAME, Moment.DECK, Status.ON_HOLD, shelf = Shelf.SOMEDAY, source = "steam", externalId = "1030300", addedAt = 4_000L)
    private val aniLink = ReleaseLink("anilist", "154587", auto = true)
    private val tvLink = ReleaseLink("tvmaze", "15299", auto = true)
    private val steamLink = ReleaseLink("steam", "1030300", auto = true)

    private fun ani(out: Int?, cancelled: Boolean = false) = ReleaseInfo(out = out, latest = out?.let { "Episode $it" }, cancelled = cancelled, ended = cancelled)
    private fun tv(vararg per: Int) = ReleaseInfo(out = per.sum(), perSeason = per.toList(), latest = "S${per.size} E${per.last()}")
    private fun gameInfo(out: Boolean?) = ReleaseInfo(released = out, date = Upcoming("Release", day = "2026-12-08", certainty = Certainty.CONFIRMED))

    /** Feeds a provider sequence through evaluate + enqueue the way the checker does; returns the file and the queued releases per answer. */
    private fun feed(i: Item, f0: ReleaseFile, link: ReleaseLink, answers: List<ReleaseInfo>): Pair<ReleaseFile, List<List<PendingRelease>>> {
        var f = f0
        val added = answers.mapIndexed { n, a ->
            val (w, ev) = Releases.evaluate(i, f.watch(i), a, link, t0 + n * 1000L, zone)
            val before = f.pending.map { it.id }.toSet()
            f = Releases.enqueue(f.withWatch(i, w), ev)
            f.pending.filter { it.id !in before }
        }
        return f to added
    }

    /** Digests the queue (as the alarm would) and returns the file afterwards and the lines shown. */
    private fun digestAll(f: ReleaseFile, items: List<Item>, now: Long = digestAt): Pair<ReleaseFile, List<String>> {
        val p = Releases.digest(f, items, now, zone, quiet = false, driving = false) ?: return f to emptyList()
        return Releases.afterDigest(f, p, java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) to p.lines
    }

    // ------------------------------------------------------------------ correction 2: queued releases keep their title

    /** A title number reused by another save's title, then snooze / unsnooze before any reconcile, then the digest. */
    @Test fun reusedIdSnoozeUnsnoozeNeverAnnouncesTheOldTitlesRelease() {
        val (f1, q) = feed(anime, on, aniLink, listOf(ani(10), ani(11)))
        assertEquals(1, q[1].size)
        // Another save is restored: number 1 is now a different anime (other addedAt). No reconcile has run yet.
        val other = anime.copy(title = "Dandadan", addedAt = 77_000L, episode = 0, externalId = "171018")
        val snoozed = Releases.snooze(f1, other, t0 + Releases.SNOOZE_MS)
        val back = Releases.snooze(snoozed, other, 0)
        val (_, lines) = digestAll(back, listOf(other))
        assertEquals(emptyList<String>(), lines)
        // Its own switch edit doesn't adopt the old queue either.
        val off = Releases.setFollow(back, other, false)
        val reOn = Releases.setFollow(off, other, true)
        assertEquals(emptyList<String>(), digestAll(reOn, listOf(other)).second)
        // Its queue is never measured against the new title either (not "consumed" by the new title's progress).
        assertFalse("anilist:154587:ep:11" in Releases.dropConsumed(back, listOf(other.copy(episode = 99))).notified)
    }

    /** The original title keeps its queue through the same edits (snooze holds it back, unsnooze lets it out). */
    @Test fun sameTitleSnoozeKeepsItsQueue() {
        val (f1, _) = feed(anime, on, aniLink, listOf(ani(10), ani(11)))
        val snoozed = Releases.snooze(f1, anime, digestAt + 1)
        assertEquals(emptyList<String>(), digestAll(snoozed, listOf(anime)).second)
        assertEquals(listOf("Frieren: Episode 11 is out"), digestAll(Releases.snooze(snoozed, anime, 0), listOf(anime)).second)
    }

    /** A genuine type change ("it's actually a series") keeps the switch and snooze even before reconcile runs. */
    @Test fun typeChangeKeepsSwitchAndSnoozeBeforeReconcile() {
        val f1 = Releases.snooze(Releases.setFollow(on, anime, false), anime, t0 + Releases.SNOOZE_MS)
        val asSeries = anime.copy(type = MediaType.SERIES)
        assertEquals(false, f1.watch(asSeries).follow)
        assertEquals(t0 + Releases.SNOOZE_MS, f1.watch(asSeries).snoozeUntil)
        // A snooze edit on the changed title keeps the switch off.
        val f2 = Releases.snooze(f1, asSeries, 0)
        assertEquals(false, f2.watch(asSeries).follow)
        assertFalse(Releases.following(f2, asSeries))
        // And reconcile agrees.
        assertEquals(false, Releases.reconcile(f1, listOf(asSeries)).watch(asSeries).follow)
    }

    // ------------------------------------------------------------------ correction 3: release identity (TVmaze revisions)

    @Test fun tvmazeRevisingAnEarlierSeasonAnnouncesEachEpisodeOnce() {
        val (f, q) = feed(series, on, tvLink, listOf(tv(10, 1), tv(10, 2), tv(11, 2), tv(11, 3)))
        assertEquals(listOf(0, 1, 0, 1), q.map { it.size })
        assertTrue(q[1].single().text, q[1].single().text.contains("S2 E2"))
        assertTrue(q[3].single().text, q[3].single().text.contains("S2 E3"))
        // Only S2 E2 and S2 E3 were ever queued, once each.
        assertEquals(2, f.pending.size)
        assertEquals(2, f.pending.map { it.id }.toSet().size)
        // The digest line counts what you haven't seen (S2 E2 and S2 E3, you're at S2 E1).
        assertEquals(listOf("The Boys: 2 new, up to S2 E3"), digestAll(f, listOf(series)).second)
    }

    @Test fun tvmazeRevisionAfterTheDigestStaysSilent() {
        val (f1, _) = feed(series, on, tvLink, listOf(tv(10, 1), tv(10, 2)))
        val (f2, lines) = digestAll(f1, listOf(series))
        assertEquals(1, lines.size)
        // Next day, notified list lost (cap), S1 grows by one: S2 E2 is not announced again; S2 E3 is.
        val (f3, q) = feed(series, f2.copy(notified = emptyList()), tvLink, listOf(tv(11, 2), tv(11, 3)))
        assertEquals(listOf(0, 1), q.map { it.size })
        assertTrue(f3.pending.single().text.contains("S2 E3"))
    }

    @Test fun reselectingTheSameLinkKeepsTheHighEvenWithoutAnnouncedHistory() {
        val (f1, _) = feed(anime, on, aniLink, listOf(ani(10), ani(12)))
        val (f2, _) = digestAll(f1, listOf(anime))
        val cleared = f2.copy(notified = emptyList())
        // You pick the same AniList entry again (Find release info), while AniList briefly says 11.
        val again = Releases.pick(cleared, anime, aniLink.copy(auto = false))
        assertEquals(12, again.watch(anime).high)
        val (f3, q) = feed(anime, again, aniLink.copy(auto = false), listOf(ani(11), ani(12), ani(13)))
        assertEquals(listOf(0, 0, 1), q.map { it.size })
        assertEquals("anilist:154587:ep:13", f3.pending.single().id)
    }

    @Test fun aGenuinelyDifferentLinkStartsWithASilentBaseline() {
        val (f1, _) = feed(anime, on, aniLink, listOf(ani(10), ani(12)))
        val other = ReleaseLink("anilist", "999")
        val picked = Releases.pick(f1, anime, other)
        assertNull(picked.watch(anime).high)
        assertTrue(picked.pending.isEmpty())
        val (_, q) = feed(anime, picked, other, listOf(ani(30), ani(30)))
        assertEquals(listOf(0, 0), q.map { it.size })
    }

    // ------------------------------------------------------------------ correction 4: unknown is not "out" or "not out"

    private val noNet = object : Fetch {
        override fun get(url: String): String = throw java.io.IOException("offline")
        override fun post(url: String, body: String): String = throw java.io.IOException("offline")
    }
    private val src = ReleaseSources(noNet, { t0 }, { zone })
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun steamEmptyReleaseDateIsUnknown() {
        assertNull(src.steamOne(obj("""{"name":"X","release_date":{}}"""))!!.released)
        assertEquals(true, src.steamOne(obj("""{"release_date":{"coming_soon":false,"date":"4 Sep, 2025"}}"""))!!.released)
        assertEquals(false, src.steamOne(obj("""{"release_date":{"coming_soon":true,"date":"Q2 2027"}}"""))!!.released)
    }

    @Test fun rawgAndIgdbWithoutDateEvidenceAreUnknown() {
        assertNull(src.rawgOne(obj("""{"name":"X","tba":false}""")).released)
        assertEquals(false, src.rawgOne(obj("""{"name":"X","tba":true}""")).released)
        assertEquals(true, src.rawgOne(obj("""{"name":"X","released":"2025-09-04"}""")).released)
        assertEquals(false, src.rawgOne(obj("""{"name":"X","released":"2027-09-04"}""")).released)
        assertNull(src.igdbOne(obj("""{"name":"X"}""")).released)
        // A vague date (a year) that has passed: unknown, not "out".
        assertNull(src.igdbOne(obj("""{"name":"X","first_release_date":1704067200,"release_dates":[{"date":1704067200,"date_format":2}]}""")).released)
        assertEquals(false, src.igdbOne(obj("""{"name":"X","first_release_date":1830297600,"release_dates":[{"date":1830297600,"date_format":2}]}""")).released)
        assertEquals(false, src.igdbOne(obj("""{"name":"X","release_dates":[{"date_format":7}]}""")).released)
    }

    @Test fun unknownGameStateNeverAnnouncesOrConsumesTheBaseline() {
        // First answer unknown, then out: the first trusted answer is only the baseline.
        val (_, q1) = feed(game, on, steamLink, listOf(gameInfo(null), gameInfo(true)))
        assertEquals(listOf(0, 0), q1.map { it.size })
        // Not out (trusted baseline), unknown, then out: announced once.
        val (f2, q2) = feed(game, on, steamLink, listOf(gameInfo(false), gameInfo(null), gameInfo(true), gameInfo(true)))
        assertEquals(listOf(0, 0, 1, 0), q2.map { it.size })
        assertTrue(f2.watch(game).gameOut)
    }

    @Test fun missingDateEvidenceAfterReEnableKeepsTheRebaseline() {
        val (f1, _) = feed(game, on, steamLink, listOf(gameInfo(false)))
        val re = Releases.setEnabled(Releases.setEnabled(f1, false), true)
        // Back on: an answer without date evidence must not end the rebaseline; the release seen next is from the pause.
        val (f2, q) = feed(game, re, steamLink, listOf(gameInfo(null), gameInfo(true)))
        assertEquals(listOf(0, 0), q.map { it.size })
        assertFalse(f2.watch(game).rebase)
        assertTrue(f2.watch(game).gameOut)
    }

    @Test fun firstCancelledAniListAnswerWithACountIsNotABaseline() {
        val (f, q) = feed(anime, on, aniLink, listOf(ani(12, cancelled = true), ani(13), ani(14)))
        assertEquals(listOf(0, 0, 1), q.map { it.size })
        assertEquals("anilist:154587:ep:14", f.pending.single().id)
    }

    // ------------------------------------------------------------------ correction 5: answers crossing off / on

    @Test fun delayedAnswerCrossingPerTitleOffOnIsDropped() {
        val (f1, _) = feed(anime, on, aniLink, listOf(ani(10)))
        val gen = f1.watch(anime).gen
        val crossed = Releases.setFollow(Releases.setFollow(f1, anime, false), anime, true)
        assertFalse(Releases.stillCurrent(anime, crossed.watch(anime.id), gen, aniLink, false))
    }

    @Test fun delayedAnswerCrossingGlobalOffOnIsDropped() {
        val (f1, _) = feed(anime, on, aniLink, listOf(ani(10)))
        val gen = f1.watch(anime).gen
        val crossed = Releases.setEnabled(Releases.setEnabled(f1, false), true)
        assertFalse(Releases.stillCurrent(anime, crossed.watch(anime.id), gen, aniLink, false))
    }

    // ------------------------------------------------------------------ correction 6: honest lines for B25 / mixed queues

    private fun legacy(n: Int, text: String) = PendingRelease("anilist:154587:ep:$n", 1, text, t0)

    @Test fun partlyWatchedB25LineMakesNoCountClaim() {
        // A B25 entry "3 new, up to Episode 13" (made when you were at 10); you have watched 11 since.
        val f = Releases.migrate(on.copy(version = 1, titles = mapOf("1" to TitleWatch(link = aniLink, info = ani(13))), pending = listOf(legacy(13, "Frieren: 3 new, up to Episode 13"))))
        val lines = digestAll(f, listOf(anime.copy(episode = 11))).second
        assertEquals(listOf("Frieren: new episodes, up to Episode 13"), lines)
        // One left that you haven't seen: that one is out (an exact, honest claim).
        assertEquals(listOf("Frieren: Episode 13 is out"), digestAll(f, listOf(anime.copy(episode = 12))).second)
        // All watched: nothing to say.
        assertEquals(emptyList<String>(), digestAll(Releases.dropConsumed(f, listOf(anime.copy(episode = 13))), listOf(anime.copy(episode = 13))).second)
    }

    @Test fun mixedB25AndNewLinesMakeNoCountClaim() {
        val f0 = Releases.migrate(on.copy(version = 1, titles = mapOf("1" to TitleWatch(link = aniLink, info = ani(12))), pending = listOf(legacy(12, "Frieren: 2 new, up to Episode 12"))))
        val (f, _) = feed(anime, f0, aniLink, listOf(ani(14)))
        assertEquals(2, f.pending.size)
        assertEquals(listOf("Frieren: new episodes, up to Episode 14"), digestAll(f, listOf(anime)).second)
    }

    // ------------------------------------------------------------------ correction 7: D122 while New releases is off

    @Test fun transientProblemWhileOffIsNotAFailure() {
        val w = TitleWatch(link = aniLink, info = ani(10), okAt = t0 - 5 * 24 * 3600_000L, triedAt = t0 - 4 * 24 * 3600_000L, problem = ReleaseProblem.OFFLINE.name)
        assertEquals(Releases.Health.OK, Releases.health(w, aniLink, t0, enabled = false))
        assertEquals(Releases.Health.OK, Releases.health(w.copy(problem = ReleaseProblem.ERROR.name), aniLink, t0, enabled = false))
        // Still a problem you must fix, off or on.
        assertEquals(Releases.Health.NEEDS_YOU, Releases.health(w.copy(problem = ReleaseProblem.KEY.name), aniLink, t0, enabled = false))
        // On: the same old failure is FAILING.
        assertEquals(Releases.Health.FAILING, Releases.health(w, aniLink, t0, enabled = true))
        assertNotNull(Releases.healthText(w, aniLink, t0, zone, enabled = true))
        assertNull(Releases.healthText(w, aniLink, t0, zone, enabled = false))
    }

    // ------------------------------------------------------------------ internal review round 1

    /** Review A-F3: a B25 line of a title with ": " in its name keeps the right "newest". */
    @Test fun b25LineOfATitleWithAColon() {
        val mi = anime.copy(title = "Mission: Impossible", episode = 11)
        val f = Releases.migrate(on.copy(version = 1, titles = mapOf("1" to TitleWatch(link = aniLink, info = ani(13))), pending = listOf(legacy(13, "Mission: Impossible: Episode 13 is out"))))
        assertEquals(listOf("Mission: new episodes, up to Episode 13"), digestAll(f, listOf(mi)).second)
    }

    /**
     * Review B-F2, decided in closeout round 2 (correction 2, owner trade-off "never repeat"): a B25 file whose announced
     * count (13) is above the last answer's seasons ([10, 2]) can't say whether TVmaze rolled S2 E3 back or shrank season 1.
     * The count is placed with the seasons of the first answer that reaches it: S2 E3 counts as announced (never twice);
     * the next episode is announced once.
     */
    @Test fun b25SeriesCountAboveTodaysSeasonsIsPlacedWhenAnAnswerReachesIt() {
        val f = Releases.migrate(on.copy(version = 1, titles = mapOf("2" to TitleWatch(link = tvLink, info = tv(10, 2))), notified = listOf("tvmaze:15299:ep:13")))
        assertEquals(2, f.watch(series).hiS); assertEquals(2, f.watch(series).hiE)
        assertEquals(13, f.watch(series).legacyN)
        val (g, q) = feed(series, f, tvLink, listOf(tv(10, 2), tv(10, 3), tv(10, 3), tv(10, 4)))
        assertEquals(listOf(0, 0, 0, 1), q.map { it.size })
        assertEquals("tvmaze:15299:s2e4", q[3].single().id)
        assertNull(g.watch(series).legacyN)
    }
}
