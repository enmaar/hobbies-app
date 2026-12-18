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
        /** As Repository.snapshotNow: the replay operations whose reset was saved come from the operation records. */
        fun snap() = Snapshot(db.items.values.toList(), db.logs.values.toList(), true, 0, emptySet(), asOf = date(),
            replays = db.ops.values.filter { it.hash == Runs.REPLAY_HASH }.map { it.opId }.toSet()).let { it.copy(savedDays = Rpg.savedDays(it, st, true, now)) }
        /** As RpgStore.process (closeout F03: the same early return when nothing is paid; no extra bookkeeping here). */
        fun process(firstTime: Boolean = false): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            val base = h.state
            if (ev.isEmpty() && h.level == base.lastLevel) { st = base; return ev }
            st = RewardRound.pay(base, ev, now, firstTime) { _, _ -> null }.state.copy(lastLevel = h.level)
            paid += ev
            return ev
        }
        fun hero() = Rpg.hero(snap(), st, emptySet(), true, now)
        fun xp() = hero().xp
        fun rawXp() = Stable.rawXp(hero().state.stable)
        fun runs(id: Long = 1) = st.stable.runs[id.toString()]

        /** As RpgStore.openReplay: the pending run saved in the hero (nothing else). */
        fun openOnly(id: Long = 1, opId: String = "op-${now}"): Runs.Open {
            Runs.notReady(st)?.let { return Runs.Open.No(it) }
            val i = db.items[id]!!
            val clock = Stable.clockOf(st, ZoneId.systemDefault())
            val o = Runs.open(st.stable.runs[id.toString()], i, db.logs.values.filter { it.itemId == id }, opId, now, clock::gameDay)
            if (o is Runs.Open.Ok) st = st.copy(stable = st.stable.copy(runs = st.stable.runs + (id.toString() to o.runs)))
            return o
        }
        fun cancel(id: Long, opId: String) { st.stable.runs[id.toString()]?.let { st = st.copy(stable = st.stable.copy(runs = st.stable.runs + (id.toString() to Runs.cancel(it, opId)))) } }
        /** As Repository.replay: operation record check, the run in the hero, the title reset (+ its record), a reward round. */
        fun replay(id: Long = 1, opId: String = "op-${now}"): Runs.Open = runBlocking {
            if (db.ops[opId] != null) return@runBlocking Runs.Open.No(Runs.Refusal.DONE)
            val i = db.items[id]!!
            val o = openOnly(id, opId)
            if (o is Runs.Open.Ok) {
                val after = i.finishedAt?.let { f -> runCatching { ops.replay(id, f, opId) { Runs.reset(it, now) } }.getOrNull() }
                if (after == null) { cancel(id, opId); return@runBlocking Runs.Open.No(Runs.Refusal.NOT_FINISHED) }
                process()
            }
            o
        }
        /** As Repository.recordSync (closeout F05): the gate opens only after the lower report was saved, for its run. */
        fun sync(old: Item, new: Item, minutes: Int, units: Double): ProgressOps.Result? = runBlocking {
            var opens: Pair<Int, Double>? = null
            val tr = st.stable.runs[new.id.toString()]
            if (Runs.holdsSync(tr)) return@runBlocking null
            val g = tr?.syncGate
            if (tr != null && g != null) {
                if (!Runs.gate(tr, new).first) return@runBlocking null
                opens = tr.run to g
            }
            val r = ops.sync(old, new, minutes, units)
            if (r is ProgressOps.Result.Done) opens?.let { (run, gate) -> st = st.copy(stable = st.stable.copy(runs = st.stable.runs + (new.id.toString() to Runs.opened(st.stable.runs[new.id.toString()]!!, run, gate)))) }
            process()
            r
        }
        /** As Repository.recordSync, without the reward round after it (the app stopped before one). */
        fun syncNoRound(old: Item, new: Item, minutes: Int, units: Double): ProgressOps.Result? = runBlocking {
            if (Runs.holdsSync(st.stable.runs[new.id.toString()])) return@runBlocking null
            ops.sync(old, new, minutes, units)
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
        assertNull(runBlocking { p.ops.replay(1, i.finishedAt!! + 1, "late") { Runs.reset(it, p.now) } })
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
        assertEquals(33, BackupFormat.CURRENT) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17 (saved quests, goals); P5-01: 16 (story, D170); P4-14b: 15 (favourite/Cozy marks); B21 raised it to 10 (runs), B22 to 11 (tags), P4-03 to 12 (kobo, archived shelves), P4-07 to 13 (ledger), P4-12a to 14 (pictures)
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
        // Closeout F04: Caught up is set aside (no +1, timer or app launch) until Resume, Start now or Pause instead.
        assertTrue("caught up is set aside", c.setAside)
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

    // ------------------------------------------------------------------ closeout F01: replay transaction integrity

    private fun finishedOnce(p: Phone) { p.process(firstTime = true); p.plus(1); p.finish(1) }

    @Test fun f01_failedReset_thenAnUnrelatedReopen_neverCommitsTheReplay() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        finishedOnce(p)
        p.now += day
        // The title reset fails (the database refuses): nothing of it stays, the pending run is forgotten at once.
        p.db.failOnUpdate = true
        assertEquals(Runs.Open.No(Runs.Refusal.NOT_FINISHED), p.replay(1, "fails"))
        p.db.failOnUpdate = false
        assertNull(p.runs(1)!!.pending)
        assertEquals(Status.FINISHED, p.db.items[1]!!.status)
        assertNull("no operation record", p.db.ops["fails"])
        // Interrupted before the reset (the app stopped after saving the hero), then an unrelated correction ("Not
        // finished yet"): the title is no longer that finished run, but that is no evidence of the replay.
        assertTrue(p.openOnly(1, "stopped") is Runs.Open.Ok)
        runBlocking { p.ops.set(p.db.items[1]!!.copy(status = Status.ACTIVE, finishedAt = null)) }
        p.now += 30_000; p.process()
        assertEquals("not committed by a correction", 1, p.runs(1)!!.run)
        assertNotNull(p.runs(1)!!.pending)
        p.now += Runs.PENDING_MS; p.process()
        assertNull("dropped after the window", p.runs(1)!!.pending)
        assertEquals(1, p.runs(1)!!.run)
        assertEquals(emptyList<String>(), p.runs(1)!!.replayOps)
        assertTrue("the finish is withdrawn by the correction, and kept", p.runs(1)!!.records.single().withdrawn)
        assertTrue(p.paid.none { it.id.contains(":r2") })
    }

    @Test fun f01_interruptedAfterTheDatabaseCommit_isCommittedFromTheOperationRecord() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        finishedOnce(p)
        p.now += day
        // Hero saved, title reset saved (with its operation record), then the app stopped before any reward round.
        assertTrue(p.openOnly(1, "r1") is Runs.Open.Ok)
        val f = p.db.items[1]!!.finishedAt!!
        assertNotNull(runBlocking { p.ops.replay(1, f, "r1") { Runs.reset(it, p.now) } })
        assertEquals(Runs.REPLAY_HASH, p.db.ops["r1"]!!.hash)
        // Restart, even long after the window: the record proves the reset, so the run is committed.
        p.now += Runs.PENDING_MS * 10; p.process()
        assertEquals(2, p.runs(1)!!.run); assertNull(p.runs(1)!!.pending)
        assertEquals(listOf("r1"), p.runs(1)!!.replayOps)
        // The same operation again: refused by the operation record and by the hero, nothing changes.
        assertEquals(Runs.Open.No(Runs.Refusal.DONE), p.replay(1, "r1"))
        assertNull(runBlocking { p.ops.replay(1, f, "r1") { Runs.reset(it, p.now) } })
        assertEquals(2, p.runs(1)!!.run)
    }

    @Test fun f01_recoveryWithoutOperationRecords_usesTheResetTitleItself() {
        // A save recovered from the online profile has the reset title but no operation records (they stay on the phone).
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        finishedOnce(p)
        p.now += day
        assertTrue(p.openOnly(1, "r1") is Runs.Open.Ok)
        val f = p.db.items[1]!!.finishedAt!!
        runBlocking { p.ops.replay(1, f, "r1") { Runs.reset(it, p.now) } }
        p.db.ops.clear()
        p.now += hour; p.process()
        assertEquals("the title carries the replay's start time", 2, p.runs(1)!!.run)
    }

    @Test fun f01_deletedBeforeTheReset_dropsThePending_keepsTheHistory() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        finishedOnce(p)
        p.now += day
        assertTrue(p.openOnly(1, "gone") is Runs.Open.Ok)
        p.db.items.remove(1); p.db.logs.values.removeIf { it.itemId == 1L }
        p.process()
        assertNotNull(p.runs(1)!!.pending)
        p.now += Runs.PENDING_MS + 1; p.process()
        assertNull(p.runs(1)!!.pending)
        assertEquals(1, p.runs(1)!!.run)
        assertEquals(1, Runs.history(p.st.stable).size)
    }

    @Test fun f01_replayOperationsAreKeptForGood() {
        val ops = (1..25).map { "old-$it" }
        val tr = TitleRuns(run = 26, runStart = t0 - day, replayOps = ops,
            pending = PendingReplay("new", t0, t0 - hour), records = emptyList())
        val i = manga(1, chapter = 0).copy(startedAt = t0) // reset by replay "new"
        val sr = StableRewards(runs = mapOf("1" to tr), runsFrom = t0 - 30 * day)
        val out = Runs.reconcile(sr, listOf(i), emptyList(), t0 + 1000, setOf("new")).runs["1"]!!
        assertEquals(ops + "new", out.replayOps)
        // The first operation still answers DONE.
        val fin = i.copy(status = Status.FINISHED, finishedAt = t0 + day, chapter = 20)
        assertEquals(Runs.Open.No(Runs.Refusal.DONE), Runs.open(out, fin, emptyList(), "old-1", t0 + 3 * day) { LocalDate.ofEpochDay(it / day) })
    }

    // ------------------------------------------------------------------ closeout F02: stable replay reward eligibility

    @Test fun f02_lengthOrCountChangesAloneUnlockNoReplayLoot() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        finishedOnce(p)
        p.now += day; p.replay(1)
        assertEquals(20.0, p.runs(1)!!.goal, 0.0); assertEquals("ch", p.runs(1)!!.goalUnit)
        p.plus(1, 5) // 5 of 20 chapters logged: two loot steps at most
        val drops0 = p.paid.filter { it.id.startsWith("drop:1:r2:") }.map { it.id }.toSet()
        assertEquals(setOf("drop:1:r2:1", "drop:1:r2:2"), drops0)
        // A much shorter total (and a look-up length) alone: no new drop, no kill.
        runBlocking { p.ops.set(p.db.items[1]!!.copy(totalChapters = 6, length = LengthEstimate(30, null, null, "anilist", "LOW", p.now))) }
        p.now += hour; p.process()
        assertEquals(drops0, p.paid.filter { it.id.startsWith("drop:1:r2:") }.map { it.id }.toSet())
        // A much longer one: nothing taken away, nothing new.
        runBlocking { p.ops.set(p.db.items[1]!!.copy(totalChapters = 200)) }
        p.now += hour; p.process()
        assertEquals(drops0, p.paid.filter { it.id.startsWith("drop:1:r2:") }.map { it.id }.toSet())
        assertTrue(drops0.all { it in p.st.claimed })
        // Finishing now (5 of the 20-chapter goal logged) records the completion but pays no kill.
        runBlocking { p.ops.set(p.db.items[1]!!.copy(totalChapters = 6, chapter = 6)) }
        p.finish(1)
        assertTrue(p.paid.none { it.id == "kill:1:r2" })
        assertEquals(2, p.runs(1)!!.records.size)
        assertEquals(1, p.paid.count { it.id == "kill:1" })
    }

    @Test fun f02_timeOnlySessionsAndUndo_followTheProgressContract() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        finishedOnce(p)
        p.now += day; p.replay(1)
        // Manga timer sessions are time only: XP, but no replay loot.
        runBlocking { repeat(4) { p.ops.timer(1, 60); p.now += 61 * 60_000L } }
        p.process()
        assertTrue(p.paid.none { it.id.startsWith("drop:1:r2:") })
        assertEquals(0.0, Runs.loggedInRun(p.db.logs.values.toList(), 1, p.runs(1)!!), 0.0)
        // +1s count; Undo takes the step back (claimed drops stay claimed, never paid twice).
        p.plus(1, 2)
        val r = runBlocking { p.ops.plus(1, 1.0) } as ProgressOps.Result.Done
        p.process()
        assertEquals(3.0, Runs.loggedInRun(p.db.logs.values.toList(), 1, p.runs(1)!!), 0.0)
        assertTrue("drop:1:r2:1" in p.st.claimed)
        runBlocking { p.ops.undo(com.hobbies.tracker.data.UndoData(r.before, r.logId!!, r.after)) }
        p.now += 60_000; p.process()
        assertEquals(2.0, Runs.loggedInRun(p.db.logs.values.toList(), 1, p.runs(1)!!), 0.0)
        assertEquals(1, p.paid.count { it.id == "drop:1:r2:1" })
        // Logging the whole run then finishing pays the run's kill once, at the first run's rate.
        p.plus(1, 18); p.finish(1)
        assertEquals(1, p.paid.count { it.id == "kill:1:r2" })
        assertEquals(p.paid.single { it.id == "kill:1" }.gold, p.paid.single { it.id == "kill:1:r2" }.gold)
    }

    @Test fun f02_gamesAndAudiobooks_countWhatTheirLogsRecord() {
        val g = Item(1, "Test Game", MediaType.GAME, Moment.DECK, Status.ACTIVE, hoursPlayed = 10.0, percent = 90, addedAt = t0 - 30 * day, startedAt = t0 - 30 * day)
        val p = Phone(listOf(g))
        p.process(firstTime = true); p.finish(1)
        p.now += day; p.replay(1)
        assertEquals("h", p.runs(1)!!.goalUnit); assertEquals(10.0, p.runs(1)!!.goal, 0.0)
        // A new length for the game changes nothing in the goal.
        runBlocking { p.ops.set(p.db.items[1]!!.copy(length = LengthEstimate(120, null, null, "igdb", "HIGH", p.now))) }
        p.process()
        assertEquals(10.0, p.runs(1)!!.goal, 0.0)
        runBlocking { repeat(9) { p.ops.timer(1, 60); p.now += 61 * 60_000L } }
        p.process(); p.finish(1)
        assertEquals("9 of 10 hours played in the run: the kill", 1, p.paid.count { it.id == "kill:1:r2" })

        val book = Item(2, "Test Book", MediaType.AUDIOBOOK, Moment.CAR, Status.ACTIVE, totalMinutes = 600, minutesLeft = 0, addedAt = t0 - 30 * day, startedAt = t0 - 30 * day)
        val q = Phone(listOf(book))
        q.process(firstTime = true); q.finish(2)
        q.now += day; q.replay(2)
        assertEquals("min", q.runs(2)!!.goalUnit); assertEquals(600.0, q.runs(2)!!.goal, 0.0)
        assertEquals(600, q.db.items[2]!!.minutesLeft)
        runBlocking { repeat(3) { q.ops.timer(2, 60); q.now += 61 * 60_000L } }
        q.process()
        assertEquals("listening time counts down an audiobook", 180.0, Runs.loggedInRun(q.db.logs.values.toList(), 2, q.runs(2)!!), 0.0)
    }

    // ------------------------------------------------------------------ closeout F03: reliable completion history

    @Test fun f03_migratedRecordsListLootEarnedBefore_throughTheStorePath() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 19)))
        finishedOnce(p)
        // A hero from before B21: the loot was claimed long ago, there are no runs yet.
        p.st = p.st.copy(stable = p.st.stable.copy(runs = emptyMap(), runsFrom = 0))
        p.now += hour
        val ev = p.process()
        assertTrue("nothing new is paid", ev.isEmpty())
        val rec = p.runs(1)!!.records.single()
        assertTrue(rec.migrated)
        assertEquals((listOf("kill:1") + (1..9).map { "drop:1:$it" }).sorted(), rec.rewards)
    }

    @Test fun f03_noHeroMeansNoReset() {
        val p = Phone(listOf(manga(1, total = 20, chapter = 20, status = Status.FINISHED).copy(finishedAt = t0 - day)))
        p.st = RpgState() // no hero made yet
        assertEquals(Runs.Open.No(Runs.Refusal.NO_HERO), p.replay(1, "x"))
        assertEquals(Status.FINISHED, p.db.items[1]!!.status)
        assertEquals(20, p.db.items[1]!!.chapter)
    }

    // ------------------------------------------------------------------ closeout F04: Caught up actions and prompts

    @Test fun f04_caughtUpTakesNoSession_butResumeFinishAndCorrectionsWork() {
        val c = PlaceRules.move(listOf(ongoingManga(100, 100)), 1, Place.CAUGHT_UP, t0).single()
        val p = Phone(listOf(c))
        val r = runBlocking { p.ops.plus(1, 1.0) }
        assertTrue(r is ProgressOps.Result.Refused && r.reason == com.hobbies.tracker.data.ProgressRules.Reason.SET_ASIDE)
        assertEquals(100, p.db.items[1]!!.chapter)
        // A correction still works.
        assertTrue(runBlocking { p.ops.set(p.db.items[1]!!.copy(chapter = 99)) })
        // Resume (top of Up next) and the +1 works again.
        p.db.items[1] = PlaceRules.move(listOf(p.db.items[1]!!), 1, Place.UP_NEXT, t0, top = true).single()
        assertTrue(runBlocking { p.ops.plus(1, 1.0) } is ProgressOps.Result.Done)
        // "It's really finished" from Caught up.
        p.db.items[1] = PlaceRules.move(listOf(p.db.items[1]!!), 1, Place.CAUGHT_UP, t0).single()
        assertTrue(runBlocking { p.ops.finish(1) } is ProgressOps.Result.Done)
        assertEquals(Status.FINISHED, p.db.items[1]!!.status)
    }

    @Test fun f04_linkedAppAtTheNewestChapter_asksCaughtUpOnce_andKeepsThePick() {
        val CR = com.hobbies.tracker.data.CompletionRules
        val old = ongoingManga(99, 100).copy(linkSource = "mihon", linkId = "7")
        val p = Phone(listOf(old))
        val new = old.copy(chapter = 100)
        assertTrue(CaughtUp.reached(old, new))
        var inbox = com.hobbies.tracker.data.InboxState(from = t0)
        inbox = CR.askCaughtUp(inbox, 1, t0)
        // The report itself: saved, the title stays the current pick (nothing moves by itself).
        val r = p.sync(old, new, 6, 1.0) as ProgressOps.Result.Done
        assertEquals(Status.ACTIVE, r.after.status)
        assertEquals(com.hobbies.tracker.data.CompletionRules.AskNow.ASK, CR.askNow(inbox.asks.single(), p.db.items[1]))
        assertTrue(inbox.asks.single().caughtUp)
        // The same report again (stale, repeated): no new question.
        assertFalse(CaughtUp.reached(new, new))
        inbox = CR.askCaughtUp(inbox, 1, t0 + 1)
        assertEquals(1, inbox.asks.size)
        assertNull("the repeated report changes nothing", p.sync(old, new, 6, 1.0).let { if (it is ProgressOps.Result.Done) it else null })
        // Not saved yet: WAIT; on the Caught up shelf, finished or gone: DROP.
        assertEquals(com.hobbies.tracker.data.CompletionRules.AskNow.WAIT, CR.askNow(inbox.asks.single(), old))
        assertEquals(com.hobbies.tracker.data.CompletionRules.AskNow.DROP, CR.askNow(inbox.asks.single(), PlaceRules.move(listOf(p.db.items[1]!!), 1, Place.CAUGHT_UP, t0).single()))
        assertEquals(com.hobbies.tracker.data.CompletionRules.AskNow.DROP, CR.askNow(inbox.asks.single(), null))
        // A finish question about a title that isn't running is unchanged.
        assertEquals(com.hobbies.tracker.data.CompletionRules.AskNow.ASK, CR.askNow(com.hobbies.tracker.data.FinishAsk(1, t0), manga(1, total = 20, chapter = 20)))
    }

    // ------------------------------------------------------------------ closeout F05: synchronization gate

    @Test fun f05_aRefusedLowerReport_keepsTheGate_soAStaleOldReportIsStillIgnored() {
        val linked = manga(1, total = 20, chapter = 19).copy(linkSource = "mihon", linkId = "9")
        val p = Phone(listOf(linked))
        finishedOnce(p)
        p.now += day; p.replay(1)
        assertEquals(20.0, p.runs(1)!!.syncGate!!, 0.0)
        val cur = p.db.items[1]!!
        // A lower report read from an older state of the title: the sync refuses it (stale), so the gate stays.
        val staleBase = cur.copy(chapter = 7)
        val refused = p.sync(staleBase, cur.copy(chapter = 2), 12, 2.0)
        assertTrue(refused is ProgressOps.Result.Refused)
        assertEquals(20.0, p.runs(1)!!.syncGate!!, 0.0)
        // The old run's last report arrives late: still ignored, nothing logged, nothing finished.
        val logs0 = p.db.logs.size
        assertNull(p.sync(cur, cur.copy(chapter = 20), 6, 1.0))
        assertEquals(logs0, p.db.logs.size); assertEquals(0, p.db.items[1]!!.chapter)
        // Restart: the gate is in the hero file.
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        p.st = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), p.st))
        assertEquals(20.0, p.runs(1)!!.syncGate!!, 0.0)
        // A lower report that IS saved opens it; later reports count normally.
        assertTrue(p.sync(cur, cur.copy(chapter = 2), 12, 2.0) is ProgressOps.Result.Done)
        assertNull(p.runs(1)!!.syncGate)
        assertEquals(2, p.db.items[1]!!.chapter)
    }

    @Test fun f05_theGateBelongsToItsRun() {
        val tr = TitleRuns(run = 3, syncGate = 20.0)
        assertEquals("a report read for run 2 can't open run 3's gate", tr, Runs.opened(tr, 2, 20.0))
        assertEquals("nor a different gate", tr, Runs.opened(tr, 3, 15.0))
        assertNull(Runs.opened(tr, 3, 20.0).syncGate)
    }

    // ------------------------------------------------------------------ final closeout C01: replay transition and sync

    @Test fun c01_staleReportBetweenTheResetAndTheCommit_waits_alsoAfterARestart() {
        val linked = manga(1, total = 20, chapter = 19).copy(linkSource = "mihon", linkId = "9")
        val p = Phone(listOf(linked))
        finishedOnce(p)
        val finished = p.db.items[1]!!
        p.now += day
        // The hero holds the pending run, the title reset is saved (with its operation record), no reward round yet.
        assertTrue(p.openOnly(1, "r1") is Runs.Open.Ok)
        assertNotNull(runBlocking { p.ops.replay(1, finished.finishedAt!!, "r1") { Runs.reset(it, p.now) } })
        assertNull("the old run's gate (none) is not in force", p.runs(1)!!.syncGate)
        assertTrue(Runs.holdsSync(p.runs(1)))
        val reset = p.db.items[1]!!
        val logs0 = p.db.logs.size
        // The old run's last report arrives now (read from the reset title, and read from the finished one): both wait.
        assertNull(p.syncNoRound(reset, reset.copy(chapter = 20), 6, 1.0))
        assertNull(p.syncNoRound(finished, finished.copy(chapter = 20), 6, 1.0))
        assertEquals(0, p.db.items[1]!!.chapter); assertEquals(logs0, p.db.logs.size)
        assertEquals(Status.ACTIVE, p.db.items[1]!!.status)
        // The app stops here and starts again: the pending run is in the hero file, reports still wait.
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        p.st = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), p.st))
        assertNull(p.syncNoRound(reset, reset.copy(chapter = 20), 6, 1.0))
        assertEquals(0, p.db.items[1]!!.chapter)
        // The first reward round commits run 2 from the operation record; its gate is in force from then on.
        p.process()
        assertEquals(2, p.runs(1)!!.run); assertEquals(20.0, p.runs(1)!!.syncGate!!, 0.0)
        assertNull(p.sync(reset, reset.copy(chapter = 20), 6, 1.0))
        assertEquals(0, p.db.items[1]!!.chapter); assertEquals(logs0, p.db.logs.size)
        assertTrue(p.paid.none { it.id.contains(":r2") })
        // The app's reset report is saved and opens the gate.
        assertTrue(p.sync(reset, reset.copy(chapter = 1), 6, 1.0) is ProgressOps.Result.Done)
        assertNull(p.runs(1)!!.syncGate)
    }

    @Test fun c01_aSnapshotReadAcrossTheReset_neverCommitsTheRun() {
        val fin = manga(1, total = 20, chapter = 20, status = Status.FINISHED).copy(finishedAt = t0 - hour)
        val tr = TitleRuns(run = 1, pending = PendingReplay("r1", t0, t0 - hour, goal = 20.0, goalUnit = "ch"), records = emptyList())
        val sr = StableRewards(runs = mapOf("1" to tr), runsFrom = t0 - 30 * day)
        // The operation record is seen but the title is still the finished run (an inconsistent read): not committed.
        val out = Runs.reconcile(sr, listOf(fin), emptyList(), t0 + 1000, setOf("r1")).runs["1"]!!
        assertEquals(1, out.run); assertNotNull(out.pending)
        // A consistent read (reset title and its record together): committed.
        val reset = Runs.reset(fin, t0)
        assertEquals(2, Runs.reconcile(sr, listOf(reset), emptyList(), t0 + 1000, setOf("r1")).runs["1"]!!.run)
    }

    // ------------------------------------------------------------------ final closeout C02: Caught up question lifecycle

    @Test fun c02_caughtUpQuestion_lookupOnlyCounts_quietHoursAndRestart_keepIt() {
        val CR = com.hobbies.tracker.data.CompletionRules
        // Only the look-up knows the newest chapter (no total typed in): Progress.atEnd can't see it.
        val at = ongoingManga(100, 100)
        assertFalse(Progress.atEnd(at)); assertTrue(CaughtUp.atLatest(at))
        var st = CR.askCaughtUp(com.hobbies.tracker.data.InboxState(from = t0 - day), 1, t0)
        // Quiet hours all night: the screen doesn't ask, the question waits well past the grace time.
        st = CR.reconcile(st, listOf(at), t0 + 10 * hour) { true }
        assertEquals(1, st.asks.size)
        // Restart (the inbox file is read again).
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        st = json.decodeFromString(com.hobbies.tracker.data.InboxState.serializer(), json.encodeToString(com.hobbies.tracker.data.InboxState.serializer(), st))
        st = CR.reconcile(st, listOf(at), t0 + 2 * day) { false }
        assertTrue(st.asks.single().caughtUp)
        assertEquals(com.hobbies.tracker.data.CompletionRules.AskNow.ASK, CR.askNow(st.asks.single(), at))
        // Shows: aired episodes from the look-up only.
        val show = Item(2, "Test Show", MediaType.ANIME, Moment.BEDTIME, Status.ACTIVE, season = 1, episode = 8, addedAt = t0 - 30 * day, startedAt = t0 - 30 * day,
            length = LengthEstimate(0, source = "anilist", at = t0, ongoing = true, episodes = listOf(8)))
        assertTrue(CaughtUp.atLatest(show)); assertFalse(Progress.atEnd(show))
        st = CR.askCaughtUp(st, 2, t0)
        assertEquals(2, CR.reconcile(st, listOf(at, show), t0 + 3 * day) { false }.asks.size)
        // Its report never saved (still before the newest chapter): kept for the grace time, then dropped.
        val before = ongoingManga(99, 100)
        val waiting = CR.askCaughtUp(com.hobbies.tracker.data.InboxState(from = t0 - day), 1, t0)
        assertEquals(1, CR.reconcile(waiting, listOf(before), t0 + 60_000) { false }.asks.size)
        assertTrue(CR.reconcile(waiting, listOf(before), t0 + CR.ASK_GRACE_MS + 1) { false }.asks.isEmpty())
    }

    @Test fun c02_aDeclinedFinishQuestion_doesNotBlockCaughtUp_andObsoleteQuestionsNeverComeBack() {
        val CR = com.hobbies.tracker.data.CompletionRules
        val at = ongoingManga(100, 100)
        // "Not yet" was answered to a finish question long ago: the Caught up question is a different one and stays.
        var st = CR.declined(CR.ask(com.hobbies.tracker.data.InboxState(from = t0 - day), 1, t0 - day), 1)
        st = CR.askCaughtUp(st, 1, t0)
        st = CR.reconcile(st, listOf(at), t0 + day) { false }
        assertTrue(st.asks.single().caughtUp)
        // The look-up now says the series ended: the Caught up question is dropped, and no finish question appears.
        val ended = at.copy(length = at.length!!.copy(ongoing = false))
        assertEquals(com.hobbies.tracker.data.CompletionRules.AskNow.DROP, CR.askNow(st.asks.single(), ended))
        st = CR.reconcile(st, listOf(ended), t0 + day + 1) { false }
        assertTrue(st.asks.isEmpty())
        // A finish question about a title that turns out to be still running is obsolete: dropped, and it doesn't
        // come back when the look-up changes again.
        val done = manga(2, total = 20, chapter = 20)
        var f = CR.ask(com.hobbies.tracker.data.InboxState(from = t0 - day), 2, t0)
        val running = done.copy(length = LengthEstimate(0, source = "anilist", at = t0, ongoing = true, chapters = 25))
        assertEquals(com.hobbies.tracker.data.CompletionRules.AskNow.DROP, CR.askNow(f.asks.single(), running))
        f = CR.reconcile(f, listOf(running), t0 + 1) { false }
        assertTrue(f.asks.isEmpty())
        assertTrue(CR.reconcile(f, listOf(done), t0 + 2) { false }.asks.isEmpty())
        // A finish question of a title that isn't running keeps the B17 rules.
        val g = CR.ask(com.hobbies.tracker.data.InboxState(from = t0 - day), 2, t0)
        assertEquals(1, CR.reconcile(g, listOf(done), t0 + day) { false }.asks.size)
    }

    // ------------------------------------------------------------------ final closeout C03: reliable fixed goals

    @Test fun c03_knownLookupTotalsCount_andAnEarlyFinishDoesNotShrinkTheGoal() {
        // Manga: only the look-up knows the 120 chapters; marked finished at chapter 3.
        val m = manga(1, chapter = 3, status = Status.FINISHED).copy(totalChapters = null, finishedAt = t0 - hour,
            length = LengthEstimate(0, source = "anilist", at = t0, ongoing = false, chapters = 120))
        assertEquals(120.0, Runs.goalOf(m, null).goal, 0.0)
        // Shows: the look-up's episodes.
        val s = Item(2, "Test Show", MediaType.SERIES, Moment.BEDTIME, Status.FINISHED, season = 1, episode = 3, finishedAt = t0 - hour,
            addedAt = t0 - 30 * day, length = LengthEstimate(0, source = "tvmaze", at = t0, episodes = listOf(10, 10)))
        assertEquals(20.0, Runs.goalOf(s, null).goal, 0.0)
        // Unknown size: the furthest progress any run reached, never lowered by a shorter run.
        val p = Phone(listOf(manga(1, chapter = 49).copy(totalChapters = null)))
        finishedOnce(p)
        p.now += day; p.replay(1)
        assertEquals(50.0, p.runs(1)!!.goal, 0.0); assertEquals(50.0, p.runs(1)!!.best, 0.0)
        p.plus(1, 3); p.finish(1) // the replay marked finished at chapter 3
        assertTrue("3 of 50 chapters: no kill", p.paid.none { it.id == "kill:1:r2" })
        p.now += day; p.replay(1)
        assertEquals(3, p.runs(1)!!.run)
        assertEquals("the short run doesn't lower the next goal", 50.0, p.runs(1)!!.goal, 0.0)
        // A typed total that is lower (a correction) neither: progress really reached counts.
        p.plus(1, 10)
        runBlocking { p.ops.set(p.db.items[1]!!.copy(totalChapters = 12, chapter = 12)) }
        p.finish(1); p.now += day; p.replay(1)
        assertEquals(50.0, p.runs(1)!!.goal, 0.0)
        assertTrue(p.paid.none { it.id == "kill:1:r3" })
    }

    @Test fun c03_games_earlyFinishFastPlayersRepeatedReplaysAndLengthCorrections() {
        val len = LengthEstimate(40 * 60, source = "igdb", confidence = "HIGH", at = t0)
        // Marked finished after one hour of a 40-hour game: the goal is at least half its known length.
        val early = Item(1, "Test Game", MediaType.GAME, Moment.DECK, Status.ACTIVE, hoursPlayed = 1.0, length = len, addedAt = t0 - 30 * day, startedAt = t0 - 30 * day)
        val p = Phone(listOf(early))
        p.process(firstTime = true); p.finish(1)
        p.now += day; p.replay(1)
        assertEquals(40 * Runs.GAME_LENGTH_SHARE, p.runs(1)!!.goal, 0.0)
        runBlocking { p.ops.timer(1, 60) }; p.now += hour; p.finish(1)
        assertTrue("1 hour logged: no kill", p.paid.none { it.id == "kill:1:r2" })
        // A fast player (30 h of a 40 h estimate): their own run is the goal; a later 2-hour run doesn't lower it.
        val fast = early.copy(hoursPlayed = 30.0)
        val q = Phone(listOf(fast))
        q.process(firstTime = true); q.finish(1)
        q.now += day; q.replay(1)
        assertEquals(30.0, q.runs(1)!!.goal, 0.0)
        // A length correction during the run changes nothing in the goal already fixed.
        runBlocking { q.ops.set(q.db.items[1]!!.copy(length = len.copy(minutes = 120))) }
        q.process()
        assertEquals(30.0, q.runs(1)!!.goal, 0.0)
        runBlocking { q.ops.timer(1, 120) }; q.now += 3 * hour; q.finish(1)
        assertTrue(q.paid.none { it.id == "kill:1:r2" })
        q.now += day; q.replay(1)
        assertEquals(3, q.runs(1)!!.run)
        assertEquals("the furthest run still counts, the 2 h estimate doesn't lower it", 30.0, q.runs(1)!!.goal, 0.0)
        // Rates and ids unchanged: a full run pays its kill once, at the first run's rate.
        runBlocking { repeat(27) { q.ops.timer(1, 60); q.now += 61 * 60_000L } }
        q.process(); q.finish(1)
        assertEquals(1, q.paid.count { it.id == "kill:1:r3" })
        assertEquals(q.paid.single { it.id == "kill:1" }.gold, q.paid.single { it.id == "kill:1:r3" }.gold)
    }
}
