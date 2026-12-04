package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.data.CaughtUp
import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.PlaceRules
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * B21 (D66–D70): ongoing titles (Caught up), replay/reread/rewatch runs, immutable completion records and the repeat
 * reward rule (owner option A), on synthetic data through the real progress operations and the real reward round.
 */
class RunsTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC

    inner class Phone(items: List<Item>, logs: List<LogEntry> = emptyList()) {
        var now = t0
        val db = FakeProgressStore(items, logs)
        val ops = ProgressOps(db) { now }
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 2000)
        val paid = mutableListOf<RpgEvent>()

        private fun date(): LocalDate = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        fun snap() = Snapshot(db.items.values.toList(), db.logs.values.toList(), true, 0, emptySet(), asOf = date()).let { it.copy(savedDays = Rpg.savedDays(it, st, true, now)) }
        fun process(firstTime: Boolean = false): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            var s = h.state
            if (ev.isNotEmpty() || h.level != s.lastLevel) s = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            s = s.copy(stable = Runs.noteRewards(s.stable, s.claimed))
            st = s; paid += ev
            return ev
        }
        fun hero() = Rpg.hero(snap(), st, emptySet(), true, now)
        fun xp() = hero().xp
        fun rawXp() = Stable.rawXp(hero().state.stable)
        fun runs(id: Long = 1) = st.stable.runs[id.toString()]

        /** As Repository.replay: the run in the hero first, then the title reset, then a reward round. */
        fun replay(id: Long = 1, opId: String = "op-${now}"): Runs.Open = runBlocking {
            val i = db.items[id]!!
            val clock = Stable.clockOf(st, ZoneId.systemDefault())
            val o = Runs.open(st.stable.runs[id.toString()], i, db.logs.values.filter { it.itemId == id }, opId, now, clock::gameDay)
            if (o is Runs.Open.Ok) {
                st = st.copy(stable = st.stable.copy(runs = st.stable.runs + (id.toString() to o.runs)))
                ops.replay(id, i.finishedAt!!) { Runs.reset(it, now) }
                process()
            }
            o
        }
        fun plus(id: Long = 1, n: Int = 1) = runBlocking { repeat(n) { ops.plus(id, 1.0); now += 61_000 }; process() }
        fun finish(id: Long = 1) = runBlocking { ops.finish(id); process() }
    }

    private fun manga(id: Long = 1, total: Int = 20, chapter: Int = 0, status: Status = Status.ACTIVE) =
        Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, status, chapter = chapter, totalChapters = total, addedAt = t0 - 30 * day, startedAt = t0 - 30 * day)

    // ------------------------------------------------------------------ migration and records

    @Test fun migration_finishedTitlesGetRun1RecordsOnce() {
        val done = manga(1, chapter = 20, status = Status.FINISHED).copy(finishedAt = t0 - 5 * day, rating = 4, note = "Great", quote = "Hit me")
        val p = Phone(listOf(done, manga(2, chapter = 3)))
        p.process(firstTime = true)
        val r = p.runs(1)!!
        assertEquals(1, r.records.size)
        val rec = r.records.single()
        assertEquals("1:${t0 - 5 * day}", rec.id)
        assertEquals(1, rec.run); assertTrue(rec.migrated)
        assertEquals(4, rec.rating); assertEquals("Great", rec.note); assertEquals("Hit me", rec.quote)
        assertEquals(t0 - 5 * day, rec.finishedAt)
        assertNull("unfinished titles get no record", p.runs(2))
        assertTrue("first-run kill id unchanged", "kill:1" in p.st.claimed)
        assertEquals((listOf("kill:1") + (1..9).map { "drop:1:$it" }).toSet(), rec.rewards.toSet())
        // Idempotent: more rounds change nothing.
        val before = p.st.stable.runs
        p.now += hour; p.process(); p.process()
        assertEquals(before.keys, p.st.stable.runs.keys)
        assertEquals(before["1"]!!.records.map { it.id }, p.runs(1)!!.records.map { it.id })
    }

    @Test fun finishOnThePhoneWebOrClaudeIsRecordedOnce() {
        val p = Phone(listOf(manga(1, chapter = 19)))
        p.process(firstTime = true)
        p.plus(1); p.finish(1)
        val recs = p.runs(1)!!.records
        assertEquals(1, recs.size)
        assertFalse(recs.single().migrated)
        // A finish written by the web (status + finishedAt only) is recorded the same way.
        p.db.items[2] = manga(2, chapter = 20, status = Status.FINISHED).copy(finishedAt = p.now - hour)
        p.process(); p.process()
        assertEquals(1, p.runs(2)!!.records.size)
    }

    @Test fun correctionWithdrawsTheRecordAndRefinishingAddsANewOne_noNewRun() {
        val p = Phone(listOf(manga(1, chapter = 19)))
        p.process(firstTime = true)
        p.plus(1); p.finish(1)
        val first = p.runs(1)!!.records.single()
        // "Not finished yet" (reopen): same run, finish withdrawn but kept.
        p.db.items[1] = p.db.items[1]!!.copy(status = Status.ACTIVE, finishedAt = null)
        p.now += hour; p.process()
        assertEquals(1, p.runs(1)!!.run)
        assertTrue(p.runs(1)!!.records.single().withdrawn)
        assertTrue(Runs.history(p.st.stable).isEmpty())
        p.now += hour; p.finish(1)
        val recs = p.runs(1)!!.records
        assertEquals(2, recs.size)
        assertTrue(recs.first { it.id == first.id }.withdrawn)
        assertEquals(1, Runs.history(p.st.stable).size)
        assertEquals(1, p.paid.count { it.id == "kill:1" })
        assertEquals(1, p.runs(1)!!.run)
    }

    // ------------------------------------------------------------------ replay

    @Test fun replay_keepsTheFirstRunForGood_andNeverLowersXp() {
        // Progress from before the app (no logs) is XP too: a replay must not take it away.
        val p = Phone(listOf(manga(1, total = 20, chapter = 15)))
        p.process(firstTime = true)
        p.plus(1, 5); p.finish(1)
        p.db.items[1] = p.db.items[1]!!.copy(rating = 5, note = "Loved it", quote = "Stand up")
        p.now += hour; p.process()
        val xpBefore = p.rawXp()
        val levelBefore = p.hero().level
        p.now += day
        val o = p.replay(1)
        assertTrue(o is Runs.Open.Ok)
        val i = p.db.items[1]!!
        assertEquals(Status.ACTIVE, i.status); assertEquals(0, i.chapter); assertNull(i.finishedAt)
        assertNull(i.rating); assertNull(i.note); assertEquals("", i.quote)
        val r = p.runs(1)!!
        assertEquals(2, r.run); assertNull(r.pending)
        val old = r.records.single()
        assertTrue(old.final); assertEquals(5, old.rating); assertEquals("Loved it", old.note); assertEquals("Stand up", old.quote)
        assertTrue("old run's loot is listed", "kill:1" in old.rewards)
        assertEquals("XP is never lower after a replay", xpBefore, p.rawXp(), 0.5)
        assertTrue(p.hero().level >= levelBefore)
        // The old run's kill is never paid again; the new boss is fresh at full HP.
        val b = p.hero().bosses.single { it.item.id == 1L }
        assertEquals(2, b.run); assertEquals(b.maxHp, b.hp); assertFalse(b.dead)
        assertEquals(1, p.paid.count { it.id == "kill:1" })
    }

    @Test fun replayLoot_onlyForLoggedProgress_ownIds_sameRates() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        p.process(firstTime = true)
        p.plus(1); p.finish(1)
        val firstKill = p.paid.single { it.id == "kill:1" }
        p.now += day; p.replay(1)
        // Typed progress (a correction, no log) gives no loot in a replay.
        runBlocking { p.ops.set(p.db.items[1]!!.copy(chapter = 19)) }
        p.process()
        assertTrue("no replay drops for typed progress", p.paid.none { it.id.startsWith("drop:1:r2:") })
        // Logged progress drops loot under the run's own ids, at the first run's rates.
        runBlocking { p.ops.set(p.db.items[1]!!.copy(chapter = 0)) }
        p.process()
        p.plus(1, 20)
        p.finish(1)
        val drops = p.paid.filter { it.id.startsWith("drop:1:r2:") }
        assertEquals((1..9).map { "drop:1:r2:$it" }.toSet(), drops.map { it.id }.toSet())
        val kill = p.paid.single { it.id == "kill:1:r2" }
        assertEquals("same rate as the first time", firstKill.gold, kill.gold)
        assertEquals(1, p.paid.count { it.id == "kill:1" })
        // Never paid twice.
        p.now += hour; p.process(); p.process()
        assertEquals(1, p.paid.count { it.id == "kill:1:r2" })
        val rec2 = p.runs(1)!!.records.single { it.run == 2 }
        assertTrue("kill:1:r2" in rec2.rewards); assertFalse("kill:1" in rec2.rewards)
    }

    @Test fun replayFinishedRightAway_recordsTheCompletion_butPaysNoKill() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        p.process(firstTime = true)
        p.plus(1); p.finish(1)
        p.now += day; p.replay(1)
        p.now += hour; p.finish(1)
        assertTrue(p.paid.none { it.id.startsWith("kill:1:r") || it.id.startsWith("drop:1:r") })
        val recs = p.runs(1)!!.records
        assertEquals(2, recs.size); assertEquals(2, recs.last().run)
        val b = p.hero().bosses.single { it.item.id == 1L }
        assertFalse("not defeated", b.dead); assertFalse("not fighting either", b.fighting)
    }

    @Test fun replayRequests_doubleTapRetryAndOncePerDay() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        p.process(firstTime = true)
        p.plus(1); p.finish(1)
        p.now += day
        assertTrue(p.replay(1, "same") is Runs.Open.Ok)
        assertEquals(Runs.Open.No(Runs.Refusal.DONE), p.replay(1, "same"))
        assertEquals(Runs.Open.No(Runs.Refusal.NOT_FINISHED), p.replay(1, "other"))
        p.plus(1, 20); p.finish(1)
        assertEquals("one new run per title per day", Runs.Open.No(Runs.Refusal.TODAY), p.replay(1, "third"))
        p.now += day
        assertTrue(p.replay(1, "fourth") is Runs.Open.Ok)
        assertEquals(3, p.runs(1)!!.run)
        assertEquals(listOf(1, 2), p.runs(1)!!.records.map { it.run })
    }

    @Test fun interruptedReplay_pendingIsDroppedAndNothingChanges() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        p.process(firstTime = true)
        p.plus(1); p.finish(1)
        p.now += day
        val i = p.db.items[1]!!
        val clock = Stable.clockOf(p.st, ZoneId.systemDefault())
        val o = Runs.open(p.runs(1), i, p.db.logs.values.toList(), "x", p.now, clock::gameDay) as Runs.Open.Ok
        p.st = p.st.copy(stable = p.st.stable.copy(runs = p.st.stable.runs + ("1" to o.runs)))
        // The app stopped before the title was reset.
        p.process()
        assertNotNull("still waiting inside the window", p.runs(1)!!.pending)
        p.now += Runs.PENDING_MS + 1; p.process()
        assertNull(p.runs(1)!!.pending)
        assertEquals(1, p.runs(1)!!.run)
        assertEquals(Status.FINISHED, p.db.items[1]!!.status)
        // A late title reset that finds the title no longer that finished run changes nothing.
        assertNull(runBlocking { p.ops.replay(1, i.finishedAt!! + 1) { Runs.reset(it, p.now) } })
    }

    @Test fun undoInsideAReplayRemovesOnlyThatLog() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        p.process(firstTime = true)
        p.plus(1); p.finish(1)
        p.now += day; p.replay(1)
        val r = runBlocking { p.ops.plus(1, 1.0) } as ProgressOps.Result.Done
        p.process()
        runBlocking { p.ops.undo(com.hobbies.tracker.data.UndoData(r.before, r.logId!!, r.after)) }
        p.now += 60_000; p.process()
        assertEquals("Undo is not a new run", 2, p.runs(1)!!.run)
        assertEquals(0, p.db.items[1]!!.chapter)
        assertEquals(1, Runs.history(p.st.stable).size)
    }

    @Test fun gameReplay_keepsPlaytime_bossCountsFromTheRunStart() {
        val g = Item(1, "Test Game", MediaType.GAME, Moment.DECK, Status.ACTIVE, hoursPlayed = 9.0, percent = 90, addedAt = t0 - 30 * day, startedAt = t0 - 30 * day)
        val p = Phone(listOf(g))
        p.process(firstTime = true)
        p.finish(1)
        val xp = p.rawXp()
        p.now += day; p.replay(1)
        val i = p.db.items[1]!!
        assertEquals(9.0, i.hoursPlayed, 0.0); assertEquals(0, i.percent)
        assertEquals(9.0, p.runs(1)!!.startHours, 0.0)
        assertEquals(xp, p.rawXp(), 0.5)
        val b = p.hero().bosses.single()
        assertEquals("fresh boss for the replay", b.maxHp, b.hp)
    }

    @Test fun deleteKeepsHistory_eraseRemovesIt() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        p.process(firstTime = true)
        p.plus(1); p.finish(1)
        p.db.items.remove(1); p.db.logs.values.removeIf { it.itemId == 1L }
        p.now += hour; p.process()
        assertEquals(1, Runs.history(p.st.stable).size)
        assertEquals("Test Manga 1", Runs.history(p.st.stable).single().title)
        assertTrue("earned rewards stay claimed", "kill:1" in p.st.claimed)
        p.st = p.st.copy(stable = p.st.stable.copy(runs = p.st.stable.runs - "1"))
        assertTrue(Runs.history(p.st.stable).isEmpty())
    }

    @Test fun syncGate_staleReportsIgnored_lowerReportOpensIt() {
        val linked = manga(1, total = 20, chapter = 19).copy(linkSource = "anilist", linkId = "9")
        val p = Phone(listOf(linked))
        p.process(firstTime = true)
        p.plus(1); p.finish(1)
        p.now += day; p.replay(1)
        val tr = p.runs(1)!!
        assertEquals(20.0, tr.syncGate!!, 0.0)
        val cur = p.db.items[1]!!
        assertEquals(false to 20.0, Runs.gate(tr, cur.copy(chapter = 20)))
        assertEquals(true to null, Runs.gate(tr, cur.copy(chapter = 2)))
        assertEquals(true to null, Runs.gate(null, cur.copy(chapter = 20)))
    }

    @Test fun heroWithRunsSurvivesTheBackupSpelling() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        p.process(firstTime = true)
        p.plus(1); p.finish(1)
        p.now += day; p.replay(1)
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val text = json.encodeToString(RpgState.serializer(), p.st)
        assertEquals(p.st, json.decodeFromString(RpgState.serializer(), text))
        assertEquals(10, BackupFormat.CURRENT)
        // A hero from before B21 (no runs) still reads.
        val old = json.decodeFromString(RpgState.serializer(), text.replace("\"runs\":", "\"runsOld\":"))
        assertTrue(old.stable.runs.isEmpty())
    }

    // ------------------------------------------------------------------ Caught up (D66)

    private fun ongoingManga(chapter: Int, out: Int?, total: Int? = null) = manga(1, chapter = chapter).copy(
        totalChapters = total, length = LengthEstimate(0, null, null, "anilist", "LOW", t0, ongoing = true, chapters = out),
    )

    @Test fun caughtUp_ongoingMangaAtTheNewestChapter_isNotAFinish() {
        val before = ongoingManga(99, 100)
        val after = before.copy(chapter = 100)
        assertTrue(CaughtUp.reached(before, after))
        assertFalse(CaughtUp.reached(after, after.copy(chapter = 101)))
        // Even with the newest chapter typed as the total, the title is still running.
        val typed = ongoingManga(100, 100, total = 100)
        assertTrue(Progress.atEnd(typed)); assertTrue(CaughtUp.ongoing(typed)); assertTrue(CaughtUp.atLatest(typed))
        // A finished (not ongoing) manga is the normal "Looks finished?".
        val ended = manga(1, total = 100, chapter = 100)
        assertFalse(CaughtUp.atLatest(ended))
    }

    @Test fun caughtUp_shelfQueueAndNewContent() {
        val pick = ongoingManga(100, 100)
        val queued = manga(2, status = Status.UP_NEXT).copy(queueOrder = 0)
        val moved = PlaceRules.move(listOf(pick, queued), 1, Place.CAUGHT_UP, t0)
        assertEquals(1, moved.size)
        val c = moved.single()
        assertEquals(Status.ON_HOLD, c.status); assertEquals(Shelf.CAUGHT_UP, c.shelf); assertEquals(Place.CAUGHT_UP, c.place)
        assertFalse("caught up is not set aside", c.setAside)
        assertEquals("no automatic promotion", Status.UP_NEXT, queued.status)
        assertNull(CaughtUp.newOut(c))
        // A repeated look-up with the same count changes nothing; more out shows the badge (and never moves the pick).
        val more = c.copy(length = c.length!!.copy(chapters = 103))
        assertEquals(3, CaughtUp.newOut(more))
        assertEquals("3 new chapters out", CaughtUp.newOutText(more))
        // Resume: top of Up next.
        val back = PlaceRules.move(listOf(more, queued), 1, Place.UP_NEXT, t0, top = true).single()
        assertEquals(Status.UP_NEXT, back.status); assertEquals("", back.shelf)
        assertTrue(back.queueOrder < queued.queueOrder)
    }

    @Test fun caughtUp_showsUseAiredEpisodes() {
        val show = Item(1, "Test Show", MediaType.ANIME, Moment.BEDTIME, Status.ACTIVE, season = 2, episode = 5,
            length = LengthEstimate(0, null, null, "anilist", "LOW", t0, ongoing = true, episodes = listOf(12, 5)))
        assertEquals(17, CaughtUp.outNow(show)); assertEquals(17, CaughtUp.done(show))
        assertTrue(CaughtUp.atLatest(show))
        assertFalse(CaughtUp.atLatest(show.copy(episode = 4)))
        assertFalse("not running any more", CaughtUp.atLatest(show.copy(length = show.length!!.copy(ongoing = false))))
    }
}
