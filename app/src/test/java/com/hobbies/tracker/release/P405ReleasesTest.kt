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
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * P4-05 (D118–D123): release tracking reliability, with synthetic provider sequences (no network). Every case here is a
 * pure rule; the same sequences run through the real checker and store on the emulator (P405Hooks, smoke step 8m).
 */
class P405ReleasesTest {
    private val zone: ZoneId = ZoneId.of("Europe/Brussels")
    private fun at(d: Int, h: Int, mi: Int = 0) = ZonedDateTime.of(2026, 12, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
    private val t0 = at(8, 12)
    private val digestAt = at(8, 18, 30)

    private val anime = Item(1, "Frieren", MediaType.ANIME, Moment.BEDTIME, Status.ON_HOLD, shelf = Shelf.CAUGHT_UP, episode = 10, source = "anilist", externalId = "154587", addedAt = 1_000L)
    private val manga = Item(3, "Hajime no Ippo", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 100, addedAt = 3_000L)
    private val game = Item(4, "Silksong", MediaType.GAME, Moment.DECK, Status.ON_HOLD, shelf = Shelf.SOMEDAY, source = "steam", externalId = "1030300", addedAt = 4_000L)
    private val aniLink = ReleaseLink("anilist", "154587", auto = true)
    private val steamLink = ReleaseLink("steam", "1030300", auto = true)
    private val muLink = ReleaseLink("mu", "15")
    private val on = ReleaseFile(enabled = true, version = Releases.FILE_VERSION)

    private fun ani(out: Int?) = ReleaseInfo(out = out, latest = out?.let { "Episode $it" })
    private fun gameInfo(out: Boolean) = ReleaseInfo(released = out, date = Upcoming("Release", day = "2026-12-08", certainty = Certainty.CONFIRMED))

    /** Feeds a provider sequence through evaluate + enqueue the way the checker does; returns the file and how many queued per answer. */
    private fun feed(i: Item, f0: ReleaseFile, link: ReleaseLink, answers: List<ReleaseInfo>): Pair<ReleaseFile, List<Int>> {
        var f = f0
        val counts = answers.mapIndexed { n, a ->
            val (w, ev) = Releases.evaluate(i, f.watch(i), a, link, t0 + n * 1000L, zone)
            val before = f.pending.size
            f = Releases.enqueue(f.withWatch(i, w), ev)
            f.pending.size - before
        }
        return f to counts
    }

    // ------------------------------------------------------------------ D118 high-water

    @Test fun lowerCountThenRiseNeverRepeatsAnAlert() {
        val (f, q) = feed(anime, on, aniLink, listOf(ani(10), ani(8), ani(10), ani(11)))
        assertEquals(listOf(0, 0, 0, 1), q)
        assertEquals(listOf("anilist:154587:ep:11"), f.pending.map { it.id })
        assertEquals(11, f.watch(anime).high)
    }

    @Test fun highWaterHoldsEvenWhenTheAnnouncedListIsGone() {
        // 10 -> 12 announced and digested, then the announced-ids list is lost (cap or reset): 9 -> 12 is still silent.
        val (f1, q1) = feed(anime, on, aniLink, listOf(ani(10), ani(12)))
        assertEquals(listOf(0, 1), q1)
        val cleared = f1.copy(pending = emptyList(), notified = emptyList())
        val (f2, q2) = feed(anime, cleared, aniLink, listOf(ani(9), ani(12)))
        assertEquals(listOf(0, 0), q2)
        assertTrue(f2.pending.isEmpty())
        assertEquals(12, f2.watch(anime).high)
        // A real rise above the high is announced again.
        assertEquals(listOf(1), feed(anime, f2, aniLink, listOf(ani(13))).second)
    }

    @Test fun mangaReportedCountsUseTheHighToo() {
        val (_, q) = feed(manga, on, muLink, listOf(
            ReleaseInfo(out = 120, certainty = Certainty.REPORTED), ReleaseInfo(out = 118, certainty = Certainty.REPORTED),
            ReleaseInfo(out = 120, certainty = Certainty.REPORTED), ReleaseInfo(out = 121, latest = "Chapter 121", certainty = Certainty.REPORTED)))
        assertEquals(listOf(0, 0, 0, 1), q)
    }

    @Test fun gameOutNotOutOutIsAnnouncedOnce() {
        val (f, q) = feed(game, on, steamLink, listOf(gameInfo(false), gameInfo(true), gameInfo(false), gameInfo(true)))
        assertEquals(listOf(0, 1, 0, 0), q)
        assertTrue(f.watch(game).gameOut)
        // Even after the digest list is gone.
        val (_, q2) = feed(game, f.copy(pending = emptyList(), notified = emptyList()), steamLink, listOf(gameInfo(false), gameInfo(true)))
        assertEquals(listOf(0, 0), q2)
    }

    @Test fun cancelledAnswerNeverRaisesTheHigh() {
        val (f, _) = feed(anime, on, aniLink, listOf(ani(10), ani(30).copy(cancelled = true)))
        assertEquals(10, f.watch(anime).high)
        assertTrue(f.pending.isEmpty())
    }

    @Test fun anotherLinkStartsANewHigh() {
        val (f1, _) = feed(anime, on, aniLink, listOf(ani(10), ani(20)))
        val other = ReleaseLink("anilist", "999")
        val (f2, q) = feed(anime, f1, other, listOf(ani(3), ani(4)))
        assertEquals(listOf(0, 0), q)   // 4 <= episode 10 you've had: nothing new for you
        assertEquals(4, f2.watch(anime).high)
    }

    @Test fun incompleteAnswerKeepsHighAndCount() {
        val (f, q) = feed(anime, on, aniLink, listOf(ani(10), ani(null), ani(11)))
        assertEquals(listOf(0, 0, 1), q)
        assertEquals(11, f.watch(anime).high)
    }

    // ------------------------------------------------------------------ v1 (B25) migration

    @Test fun b25FileMigratesHighFromLastAnswerAndAnnouncedIds() {
        val v1 = ReleaseFile(
            version = 1, enabled = true,
            titles = mapOf(
                "1" to TitleWatch(link = aniLink, info = ani(9)),
                "4" to TitleWatch(link = steamLink, info = gameInfo(false)),
            ),
            notified = listOf("anilist:154587:ep:12", "steam:1030300:out"),
            pending = listOf(PendingRelease("anilist:154587:ep:13", 1, "Frieren: Episode 13 is out", t0)),
        )
        val m = Releases.migrate(v1)
        assertEquals(Releases.FILE_VERSION, m.version)
        assertEquals(13, m.watch(1).high)
        assertTrue(m.watch(4).gameOut)
        assertEquals(13, m.pending.single().upTo)
        // Migrating twice changes nothing.
        assertEquals(m, Releases.migrate(m))
        // After migration 9 -> 12 announces nothing (12 was announced under B25), and the game is never announced again.
        assertEquals(listOf(0), feed(anime, m.copy(pending = emptyList(), notified = emptyList()), aniLink, listOf(ani(12))).second)
        assertEquals(listOf(0), feed(game, m.copy(notified = emptyList()), steamLink, listOf(gameInfo(true))).second)
    }

    @Test fun b25JsonReadsAndOldAppCanReadV2() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        // A B25 file has no version, high, key, upTo...: it reads as version 1 with defaults.
        val old = """{"enabled":true,"digestHour":18,"digestMinute":0,"titles":{"1":{"link":{"provider":"anilist","id":"154587","name":"","auto":true},"info":{"out":9}}},"notified":["anilist:154587:ep:9"],"pending":[{"id":"anilist:154587:ep:10","itemId":1,"text":"x","at":1}]}"""
        val f = json.decodeFromString(ReleaseFile.serializer(), old)
        assertEquals(1, f.version)
        val m = Releases.migrate(f)
        assertEquals(10, m.watch(1).high)
        // A version 2 file is still a valid B25-shaped file for an older reader (unknown fields ignored).
        val text = json.encodeToString(ReleaseFile.serializer(), m)
        assertTrue(text.contains("\"version\":${Releases.FILE_VERSION}"))
        assertTrue(text.contains("\"high\":10"))
    }

    // ------------------------------------------------------------------ D119 recheck before the digest

    @Test fun consumedReleasesAreDroppedAndPartlyWatchedLinesRewritten() {
        val (f, _) = feed(anime, on, aniLink, listOf(ani(11), ani(13)))   // 12, 13 new; you've had 10
        val p = f.pending.single()
        assertEquals(13, p.upTo); assertEquals(11, p.base)
        assertEquals("Frieren: 2 new, up to Episode 13", Releases.digest(f, listOf(anime), digestAt, zone, false, false)!!.lines.single())
        // You watched 12: the line names only 13.
        val watched12 = anime.copy(episode = 12)
        assertEquals("Frieren: Episode 13 is out", Releases.digest(f, listOf(watched12), digestAt, zone, false, false)!!.lines.single())
        // You watched 13: no digest line, and dropConsumed removes and remembers it.
        val watched13 = anime.copy(episode = 13)
        assertNull(Releases.digest(f, listOf(watched13), digestAt, zone, false, false))
        val g = Releases.dropConsumed(f, listOf(watched13))
        assertTrue(g.pending.isEmpty())
        assertTrue(p.id in g.notified)
        // The same answer later never brings it back.
        assertEquals(listOf(0), feed(watched13, g, aniLink, listOf(ani(13))).second)
    }

    @Test fun twoQueuedReleasesOfOneTitleMakeOneHonestLine() {
        val (f, q) = feed(anime, on, aniLink, listOf(ani(10), ani(11), ani(12)))
        assertEquals(listOf(0, 1, 1), q)
        assertEquals("Frieren: 2 new, up to Episode 12", Releases.digest(f, listOf(anime), digestAt, zone, false, false)!!.lines.single())
        val plan = Releases.digest(f, listOf(anime.copy(episode = 11)), digestAt, zone, false, false)!!
        assertEquals("Frieren: Episode 12 is out", plan.lines.single())
        assertEquals(2, plan.ids.size)   // both ids are remembered by the digest
    }

    @Test fun seriesConsumedAcrossSeasons() {
        val show = Item(2, "The Boys", MediaType.SERIES, Moment.BEDTIME, Status.ACTIVE, season = 2, episode = 1, source = "tvmaze", externalId = "1", addedAt = 2_000L)
        val link = ReleaseLink("tvmaze", "1", auto = true)
        fun s(perSeason: List<Int>) = ReleaseInfo(out = perSeason.sum(), perSeason = perSeason, latest = "S${perSeason.size} E${perSeason.last()}")
        val (f, q) = feed(show, on, link, listOf(s(listOf(8, 1)), s(listOf(8, 3))))
        assertEquals(listOf(0, 1), q)
        assertTrue(Releases.dropConsumed(f, listOf(show.copy(episode = 3))).pending.isEmpty())
        assertEquals(1, Releases.dropConsumed(f, listOf(show.copy(episode = 2))).pending.size)
    }

    @Test fun gamesAndOldEntriesAreNotDroppedByTheRecheck() {
        val (f, _) = feed(game, on, steamLink, listOf(gameInfo(false), gameInfo(true)))
        assertEquals(f, Releases.dropConsumed(f, listOf(game)))
        val legacy = on.copy(pending = listOf(PendingRelease("anilist:154587:ep:11", 1, "Frieren: Episode 11 is out", t0)))
        // An old (B25) entry has its count in the id: consumed when you've had 11.
        assertTrue(Releases.dropConsumed(legacy, listOf(anime.copy(episode = 11))).pending.isEmpty())
        assertEquals(1, Releases.dropConsumed(legacy, listOf(anime)).pending.size)
        assertEquals("Frieren: Episode 11 is out", Releases.digest(legacy, listOf(anime), digestAt, zone, false, false)!!.lines.single())
    }

    // ------------------------------------------------------------------ D120 rebaseline

    @Test fun reenablingClearsTheQueueAndRebaselines() {
        val (f, _) = feed(anime, on, aniLink, listOf(ani(10), ani(11)))
        assertEquals(1, f.pending.size)
        val off = Releases.setEnabled(f, false)
        assertFalse(off.enabled)
        assertEquals(1, off.pending.size)   // kept while off (nothing is posted), cleared on the way back
        val back = Releases.setEnabled(off, true)
        assertTrue(back.pending.isEmpty())
        assertTrue(back.watch(anime).rebase)
        // What came out while off is only the new baseline; the next real release is announced.
        val (g, q) = feed(anime, back, aniLink, listOf(ani(15), ani(16)))
        assertEquals(listOf(0, 1), q)
        assertFalse(g.watch(anime).rebase)
        assertEquals(16, g.watch(anime).high)
        // Turning on when already on changes nothing.
        assertEquals(g, Releases.setEnabled(g, true))
    }

    @Test fun titleSwitchBackOnClearsItsQueueOnly() {
        val (f1, _) = feed(anime, on, aniLink, listOf(ani(10), ani(11)))
        val (f, _) = feed(game, f1, steamLink, listOf(gameInfo(false), gameInfo(true)))
        assertEquals(2, f.pending.size)
        val off = Releases.setFollow(f, anime, false)
        assertFalse(Releases.following(off, anime))
        val back = Releases.setFollow(off, anime, true)
        assertEquals(listOf(game.id), back.pending.map { it.itemId })
        assertTrue(back.watch(anime).rebase)
        assertEquals(listOf(0), feed(anime, back, aniLink, listOf(ani(14))).second)
    }

    @Test fun titleThatLeftAndCameBackRebaselines() {
        val (f, _) = feed(game, on, steamLink, listOf(gameInfo(false)))
        val playing = game.copy(status = Status.ACTIVE, shelf = null)   // you started it: not followed
        val pruned = Releases.prune(f, listOf(playing))
        assertTrue(pruned.watch(game).rebase)
        // Back on Someday after it came out: not announced late.
        assertEquals(listOf(0), feed(game, pruned, steamLink, listOf(gameInfo(true))).second)
    }

    // ------------------------------------------------------------------ D121 date scope

    @Test fun gameDatesSayWhatTheyCannotTell() {
        assertEquals("Date from the Steam store (US store)", Releases.dateScope(game, steamLink))
        assertEquals("Date from RAWG: earliest date on any platform, region unknown", Releases.dateScope(game, ReleaseLink("rawg", "1")))
        assertEquals("Date from IGDB: earliest date on any platform, region unknown", Releases.dateScope(game, ReleaseLink("igdb", "1")))
        assertNull(Releases.dateScope(anime, aniLink))
        assertNull(Releases.dateScope(game, null))
    }

    // ------------------------------------------------------------------ D122 one rule for problems

    @Test fun oneHealthRuleForTitlePageAndScreen() {
        val now = at(8, 12)
        val fresh = TitleWatch(info = ani(10), okAt = now - 3600_000, triedAt = now, problem = "OFFLINE")
        assertEquals(Releases.Health.OK, Releases.health(fresh, aniLink, now))
        assertEquals(Releases.Group.NO_DATE, Releases.group(anime, fresh, aniLink, now))
        assertFalse(Releases.statusLine(anime, fresh, on, aniLink, now, zone).contains("Couldn't"))

        val stale = TitleWatch(info = ani(12), okAt = at(1, 9), triedAt = now, problem = "OFFLINE")
        assertEquals(Releases.Health.FAILING, Releases.health(stale, aniLink, now))
        assertEquals(Releases.Group.CANT, Releases.group(anime, stale, aniLink, now))
        val line = Releases.statusLine(anime, stale, on, aniLink, now, zone)
        assertTrue(line, line.startsWith("Couldn't check since Tue 1 Dec (couldn't reach the service)"))
        assertTrue(line, line.contains("2 new for you"))   // the last good answer is still shown

        // Old and New releases on (checks should have run): stale, like B25 showed it (review A-F2), in both places.
        val quiet = TitleWatch(info = ani(12), okAt = at(1, 9), triedAt = at(1, 9))
        assertEquals(Releases.Health.FAILING, Releases.health(quiet, aniLink, now, enabled = true))
        assertEquals(Releases.Group.CANT, Releases.group(anime, quiet, aniLink, now, enabled = true))
        val qLine = Releases.statusLine(anime, quiet, on, aniLink, now, zone)
        assertTrue(qLine, qLine.startsWith("Couldn't check since Tue 1 Dec · Episode 12 is out"))
        // Old while New releases is off (nothing is checked): not a problem, and the screen doesn't say "off" per row.
        assertEquals(Releases.Health.OK, Releases.health(quiet, aniLink, now, enabled = false))
        assertEquals(Releases.Group.OUT, Releases.group(anime, quiet, aniLink, now, enabled = false))
        assertTrue(Releases.statusLine(anime, quiet, ReleaseFile(), aniLink, now, zone).startsWith("New releases are off"))
        assertTrue(Releases.statusLine(anime, quiet, ReleaseFile(), aniLink, now, zone, showOff = false).startsWith("Episode 12 is out"))

        val key = TitleWatch(info = gameInfo(false), okAt = now, problem = ReleaseProblem.KEY.name)
        assertEquals(Releases.Health.NEEDS_YOU, Releases.health(key, ReleaseLink("rawg", "1"), now))
        assertEquals(Releases.Group.CANT, Releases.group(game, key, ReleaseLink("rawg", "1"), now))
        assertEquals(ReleaseProblem.KEY.text, Releases.healthText(key, ReleaseLink("rawg", "1"), now, zone))
        assertEquals(Releases.Health.NEEDS_YOU, Releases.health(TitleWatch(), null, now))
        // Never answered: failing, with the problem's own words, in both places.
        val never = TitleWatch(problem = "ERROR", triedAt = now)
        assertEquals(Releases.Group.CANT, Releases.group(anime, never, aniLink, now))
        assertEquals(ReleaseProblem.ERROR.text, Releases.statusLine(anime, never, on, aniLink, now, zone))
    }

    // ------------------------------------------------------------------ D123 different save

    @Test fun differentSaveTitleUnderTheSameNumberStartsFresh() {
        val (f1, _) = feed(anime, on, aniLink.copy(auto = false), listOf(ani(10), ani(11)))
        val f = f1.withWatch(anime, f1.watch(anime).copy(snoozeUntil = t0 + 1))
        assertEquals(Releases.fingerprint(anime), f.watch(1).key)
        // Another save restored: title 1 is now a different show (other added-at moment).
        val otherTitle = anime.copy(title = "Dandadan", addedAt = 9_999L, externalId = "171018")
        assertEquals(TitleWatch(gen = f.watch(1).gen + 1), f.watch(otherTitle))   // reads never mix (closeout: newer link generation)
        val r = Releases.reconcile(f, listOf(otherTitle))
        assertNull(r.watch(1).info); assertNull(r.watch(1).link); assertNull(r.watch(1).high)
        assertEquals(0L, r.watch(1).snoozeUntil)
        assertEquals(Releases.fingerprint(otherTitle), r.watch(1).key)
        assertTrue(r.watch(1).gen > f.watch(1).gen)   // an answer on its way for the old title is thrown away
        assertTrue(r.pending.isEmpty())
        assertFalse(Releases.stillCurrent(anime, r.watch(1), f.watch(1).gen, aniLink, false))
        // Its first answer is a silent baseline.
        assertEquals(listOf(0), feed(otherTitle, r, ReleaseLink("anilist", "171018", auto = true), listOf(ani(5))).second)
    }

    @Test fun sameSaveRestoredKeepsEverything() {
        val (f, _) = feed(anime, on, aniLink, listOf(ani(10), ani(11)))
        val sameTitleEdited = anime.copy(title = "Frieren: Beyond Journey's End", episode = 10)
        assertEquals(f, Releases.reconcile(f, listOf(sameTitleEdited)))
    }

    @Test fun b25MemoryAdoptsItsTitleAndDeletedTitlesAreForgotten() {
        val v1 = ReleaseFile(enabled = true, version = 2, titles = mapOf("1" to TitleWatch(link = aniLink, info = ani(9), high = 9), "77" to TitleWatch(info = ani(1))),
            pending = listOf(PendingRelease("x:ep:3", 77, "x", t0)))
        val r = Releases.reconcile(v1, listOf(anime))
        assertEquals(Releases.fingerprint(anime), r.watch(1).key)
        assertEquals(9, r.watch(1).high)
        assertNull(r.titles["77"])
        assertTrue(r.pending.isEmpty())
    }

    @Test fun fingerprintIsTypeAndAddedMoment() {
        assertEquals("ANIME:1000", Releases.fingerprint(anime))
        assertEquals(Releases.fingerprint(anime), Releases.fingerprint(anime.copy(title = "x", episode = 99, status = Status.FINISHED)))
        assertFalse(Releases.fingerprint(anime) == Releases.fingerprint(anime.copy(type = MediaType.SERIES)))
    }

    // ------------------------------------------------------------------ D88 kept

    @Test fun releaseCodeNeverWritesTitles() {
        // The checker only touches releases.json: no repository write is reachable from the release code (D88), so a
        // caught-up title is never resumed, moved, progressed, finished or rewarded by a release.
        val roots = listOf(File("src/main/java/com/hobbies/tracker/system/ReleaseAlerts.kt"), File("app/src/main/java/com/hobbies/tracker/system/ReleaseAlerts.kt"))
        val file = roots.firstOrNull { it.exists() }
        assertNotNull("ReleaseAlerts.kt must be found from the test's working folder", file)
        val src = file!!.readText()
        val writes = listOf("repo.save(", "repo.moveTo(", "repo.makeActive(", "repo.finish", "repo.plusOne(", "repo.addProgress(", "repo.setStatus(", "repo.update(", "repo.delete(", "logTime(", "rpg")
        writes.forEach { w -> assertFalse("release code must not call $w", src.contains(w)) }
        // The pure rules and the release screens too (review B-F5).
        listOf("data/Releases.kt", "data/ReleaseCore.kt", "ui/screens/ReleasesUi.kt", "net/ReleaseSources.kt").forEach { rel ->
            val f = listOf(File("src/main/java/com/hobbies/tracker/$rel"), File("app/src/main/java/com/hobbies/tracker/$rel")).first { it.exists() }.readText()
            writes.forEach { w -> assertFalse("$rel must not call $w", f.contains(w)) }
        }
    }

    // ------------------------------------------------------------------ internal review round 1

    /** Review B-F1: an incomplete or cancelled answer after a pause doesn't end the rebaseline. */
    @Test fun untrustedAnswerAfterAPauseKeepsTheRebaseline() {
        val (f, _) = feed(anime, on, aniLink, listOf(ani(10)))
        val back = Releases.setEnabled(Releases.setEnabled(f, false), true)
        val (g1, q1) = feed(anime, back, aniLink, listOf(ani(null), ani(14)))
        assertEquals(listOf(0, 0), q1)
        assertEquals(14, g1.watch(anime).high)
        val (_, q2) = feed(anime, back, aniLink, listOf(ani(30).copy(cancelled = true), ani(14)))
        assertEquals(listOf(0, 0), q2)
        // Per-title switch and a title that came back to its list: the same.
        val t = Releases.setFollow(Releases.setFollow(f, anime, false), anime, true)
        assertEquals(listOf(0, 0), feed(anime, t, aniLink, listOf(ani(null), ani(14))).second)
        val pruned = Releases.prune(f, listOf(anime.copy(status = Status.FINISHED, shelf = null)))
        assertEquals(listOf(0, 0), feed(anime, pruned, aniLink, listOf(ani(null), ani(14))).second)
        // After a trusted answer it ends: the next rise is announced.
        assertEquals(listOf(0, 0, 1), feed(anime, back, aniLink, listOf(ani(null), ani(14), ani(15))).second)
    }

    /** Review A-F1: a release queued for another save's title is never announced or measured as this title's. */
    @Test fun digestNeverUsesAnotherSavesQueue() {
        val (f, _) = feed(anime, on, aniLink, listOf(ani(10), ani(12)))
        assertEquals(1, f.pending.size)
        val other = anime.copy(title = "Dandadan", addedAt = 9_999L, episode = 0)
        assertNull(Releases.digest(f, listOf(other), digestAt, zone, false, false))
        // Not dropped as "watched" using the other title's progress either (it leaves only through reconcile).
        assertEquals(f, Releases.dropConsumed(f, listOf(other.copy(episode = 50))))
        assertTrue(Releases.dropConsumed(Releases.reconcile(f, listOf(other)), listOf(other)).pending.isEmpty())
        // The right title still gets its line.
        assertEquals("Frieren: 2 new, up to Episode 12", Releases.digest(f, listOf(anime), digestAt, zone, false, false)!!.lines.single())
    }

    /** Review B-F2: changing a title's type keeps your switch and snooze (its provider memory starts again). */
    @Test fun typeChangeKeepsSwitchAndSnooze() {
        val f = on.withWatch(anime, TitleWatch(link = aniLink, info = ani(10), high = 10, follow = false, snoozeUntil = t0 + 5))
        val asSeries = anime.copy(type = MediaType.SERIES)
        val r = Releases.reconcile(f, listOf(asSeries))
        assertEquals(false, r.watch(asSeries).follow)
        assertEquals(t0 + 5, r.watch(asSeries).snoozeUntil)
        assertNull(r.watch(asSeries).info); assertNull(r.watch(asSeries).high)
        // Another save's title (other added-at moment) keeps nothing.
        assertNull(Releases.reconcile(f, listOf(anime.copy(addedAt = 2L))).watch(1).follow)
    }

    /** Reviews A-F5 / B-F5: an older (B25) app really reads a version 2 file (unknown fields ignored). */
    @Test fun b25ShapedReaderDecodesVersion2() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val (f, _) = feed(anime, on, aniLink, listOf(ani(10), ani(12)))
        val text = json.encodeToString(ReleaseFile.serializer(), Releases.migrate(f.copy(version = 1)))
        val old = json.decodeFromString(B25File.serializer(), text)
        assertTrue(old.enabled)
        assertEquals(12, old.titles["1"]!!.info!!.out)
        assertEquals("anilist:154587:ep:12", old.pending.single().id)
        assertEquals("Frieren: 2 new, up to Episode 12", old.pending.single().text)
    }

    @Test fun digestDayRuleUnchanged() {
        val (f, _) = feed(anime, on, aniLink, listOf(ani(10), ani(11)))
        val plan = Releases.digest(f, listOf(anime), digestAt, zone, false, false)!!
        val after = Releases.afterDigest(f, plan, LocalDate.of(2026, 12, 8))
        assertNull(Releases.digest(Releases.enqueue(after, listOf(PendingRelease("anilist:154587:ep:12", 1, "x", t0, 12, 11, "Episode 12"))), listOf(anime), at(8, 19), zone, false, false))
    }
}

/** The B25 shape of releases.json (only the fields an older app reads), to prove it still reads a version 2 file. */
@kotlinx.serialization.Serializable
private data class B25Info(val out: Int? = null, val latest: String? = null)
@kotlinx.serialization.Serializable
private data class B25Watch(val link: ReleaseLink? = null, val follow: Boolean? = null, val snoozeUntil: Long = 0, val info: B25Info? = null, val okAt: Long = 0, val gen: Long = 0)
@kotlinx.serialization.Serializable
private data class B25Pending(val id: String, val itemId: Long, val text: String, val at: Long)
@kotlinx.serialization.Serializable
private data class B25File(val enabled: Boolean = false, val digestHour: Int = 18, val titles: Map<String, B25Watch> = emptyMap(), val notified: List<String> = emptyList(), val pending: List<B25Pending> = emptyList(), val lastDigestDay: String = "")
