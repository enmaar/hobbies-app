package com.hobbies.tracker.completion

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.BackupRestoreTest
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.backup.RestoreEngine
import com.hobbies.tracker.backup.RestoreResult
import com.hobbies.tracker.cloud.OpReplay
import com.hobbies.tracker.data.CompletionRules
import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.InboxState
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.OpParam
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Recap
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.BigMoment
import com.hobbies.tracker.rpg.RecapRewards
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.ui.RecapFlow
import com.hobbies.tracker.ui.fx.CelebrationStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * B17 closeout (independent review 8.0/10): F01 atomic online finish + promotion, F02 recoverable recap lifecycle,
 * F03 reward coordination, F05 memories and linked-app questions, F06 backup compatibility. Synthetic titles only.
 * (F04, the connector and web, is covered by supabase/tests/connector-db.test.mjs; F01's online side by SyncEngineDbTest.)
 */
class CompletionCloseoutTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0, day: Int = 2) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private var now = at(15)

    private fun game(id: Long, status: Status, order: Int = 0) =
        Item(id, "Test Game $id", MediaType.GAME, Moment.DECK, status, queueOrder = order, hoursPlayed = 3.0, addedAt = at(9) + id)
    private fun show(id: Long, status: Status, order: Int = 0) =
        Item(id, "Test Show $id", MediaType.SERIES, Moment.BEDTIME, status, queueOrder = order, episode = 2, addedAt = at(9) + id)
    private fun manga(id: Long, chapter: Int) =
        Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = chapter, totalChapters = 10, addedAt = at(9) + id)

    // ------------------------------------------------------------------ the phone's library + recap inbox behind RecapFlow

    /** The phone in one object: library (fake store + real ProgressOps), recap inbox (real rules), hero rewards, clock. */
    inner class Phone(items: List<Item>) : RecapFlow.Ports {
        val store = FakeProgressStore(items)
        val ops = ProgressOps(store) { now }
        var inbox = CompletionRules.reconcile(InboxState(), store.items.values.toList(), now) { CompletionRules.quietAt(it, zone) }
        var styleNow: () -> CelebrationStyle = { CelebrationStyle.FULL }
        var earn = true
        var gen = 0L
        var pending = mutableListOf<BigMoment>()
        val claimed = mutableSetOf<String>()
        var rounds = 0
        var roundDelayMs = 0L
        var onRound: () -> Unit = {}
        val calls = mutableListOf<String>()

        var seenGen = 0L
        var onRate: () -> Unit = {}
        /** Like the phone: the first read after a restore (a new generation) records quietly and drops waiting recaps. */
        fun reconcileNow(silent: Boolean = false) {
            val quiet = silent || gen != seenGen
            seenGen = gen
            inbox = CompletionRules.reconcile(inbox, store.items.values.toList(), now, quiet) { CompletionRules.quietAt(it, zone) }
        }
        suspend fun finish(id: Long, at: Long? = null) {
            ops.finish(id, at) { ProgressRules.phonePromotesOnFinish(it) }
            reconcileNow()
        }
        fun due() = CompletionRules.next(inbox, now, zone)

        override suspend fun style() = styleNow()
        override suspend fun item(id: Long) = store.items[id]
        override suspend fun reconcile() = reconcileNow()
        override fun canEarn() = earn
        override suspend fun rewardRound(): Boolean {
            rounds++
            if (roundDelayMs > 0) delay(roundDelayMs) // a slow round: the recap waits for it, however long it takes
            onRound()
            // Paid once per claimed id; the boss of every waiting recap gets one tagged reward.
            for (r in inbox.recaps) if (claimed.add("kill:${r.itemId}")) pending += BigMoment("kill", "Boss defeated!", "+100 gold", item = r.itemId, lines = listOf("+100 gold"))
            return true
        }
        override fun reward(itemId: Long) = pending.lastOrNull { it.item == itemId }
        override fun restoreGen() = gen
        override suspend fun opened(r: Recap) { calls += "opened"; inbox = CompletionRules.opened(inbox, r, now) }
        // Like Repository.rate/promoteNext (C02): nothing on another save or another completion.
        override suspend fun rate(id: Long, rating: Int?, note: String?, quote: String?, finishedAt: Long, restoreGen: Long) {
            calls += "rate"
            val i = store.items[id] ?: return
            if (restoreGen != gen || i.status != Status.FINISHED || i.finishedAt != finishedAt) return
            store.items[id] = i.copy(rating = rating, note = note, quote = quote)
            onRate()
        }
        override suspend fun promoteNext(moment: Moment, restoreGen: Long): Item? {
            calls += "promote"
            if (restoreGen != gen) return null
            return ProgressRules.promoteAfterRecap(store.items.values.toList(), moment, now)?.also { store.items[it.id] = it }
        }
        // P4-07 closeout (finding 4): like HeroBook.takeRecapReward: true only when the reward is off the list (or wasn't there).
        override suspend fun takeReward(itemId: Long, restoreGen: Long): Boolean {
            calls += "take"
            if (pending.none { it.item == itemId }) return restoreGen == gen
            if (restoreGen != gen || !earn) return false
            pending.removeAll { it.item == itemId }
            return true
        }
        override suspend fun acknowledge(r: Recap) { calls += "ack"; inbox = CompletionRules.shown(inbox, r) }
        fun heldItems() = inbox.recaps.map { it.itemId }.toSet()
    }

    private fun current(p: Phone, m: Moment) = p.store.items.values.filter { it.moment == m && it.status == Status.ACTIVE }.map { it.id }

    // ------------------------------------------------------------------ F02: the recap's life

    @Test fun f02_aStopBeforeTheRecapShowsLosesNothing() = runBlocking {
        val p = Phone(listOf(game(1, Status.ACTIVE), game(2, Status.UP_NEXT)))
        p.finish(1)
        val r = p.due()!!
        // The app stops right after the reward round, before the recap is marked opened: nothing was taken or acknowledged.
        p.styleNow = { CelebrationStyle.FULL }
        p.rewardRound()
        assertEquals(1, p.inbox.recaps.size)
        assertNull(p.inbox.recaps.single().opened)
        val prepared = RecapFlow(p).prepare(p.due()!!)!!
        assertEquals(r.key, prepared.recap.key)
        assertFalse("first time on screen: the full celebration", prepared.replay)
        assertEquals(CelebrationStyle.FULL, prepared.style)
        assertEquals("+100 gold", prepared.reward?.lines?.single())
        assertEquals("the boss was paid once", 1, p.claimed.count { it == "kill:1" })
    }

    @Test fun f02_aStopWhileTheRecapIsOnScreenShowsItOnceMoreQuietlyWithTheSameLoot() = runBlocking {
        val p = Phone(listOf(game(1, Status.ACTIVE), game(2, Status.UP_NEXT)))
        p.finish(1)
        val first = RecapFlow(p).prepare(p.due()!!)!!
        assertNotNull("opened is saved before it shows", p.inbox.recaps.single().opened)
        // The app stops while it is on screen (nothing closed): after the restart it is the next recap again.
        val again = RecapFlow(p).prepare(p.due()!!)!!
        assertTrue(again.replay)
        assertEquals("no second confetti or fanfare", CelebrationStyle.QUIET, again.style)
        assertEquals(first.reward, again.reward)
        assertEquals(1, p.claimed.count { it == "kill:1" })
        // Closed now: rewards taken, then acknowledged; never queued again.
        RecapFlow(p).close(again, RecapFlow.Memories(4, "nice", null))
        assertEquals(listOf("opened", "opened", "rate", "take", "ack"), p.calls)
        assertTrue(p.inbox.recaps.isEmpty())
        assertTrue(p.pending.none { it.item == 1L })
        p.reconcileNow()
        assertNull(p.due())
        assertEquals(4, p.store.items[1]!!.rating)
    }

    @Test fun f02_theNextDayBedtimePromotionHappensOnTheRealClock_andAStopBeforeItLosesNothing() = runBlocking {
        val p = Phone(listOf(show(1, Status.ACTIVE), show(2, Status.UP_NEXT), show(3, Status.UP_NEXT, order = 1)))
        now = at(22, 30)
        p.finish(1)
        assertEquals("Bedtime: nothing promoted at finish", emptyList<Long>(), current(p, Moment.BEDTIME))
        assertTrue(p.inbox.recaps.single().bedtime)
        // The clock moves through the night: nothing is due before the 04:00 game-day reset.
        for (t in listOf(at(23, 0), at(2, 0, day = 3), at(3, 59, day = 3))) { now = t; assertNull(p.due()) }
        now = at(4, 0, day = 3)
        val r = p.due()!!
        // Opened, then the app stops before it was closed: no promotion yet.
        RecapFlow(p).prepare(r)!!
        assertEquals(emptyList<Long>(), current(p, Moment.BEDTIME))
        now = at(8, 15, day = 3)
        val again = RecapFlow(p).prepare(p.due()!!)!!
        val promoted = RecapFlow(p).close(again, null)
        assertEquals("the first Up next show is the pick now", 2L, promoted?.id)
        assertEquals(listOf(2L), current(p, Moment.BEDTIME))
        assertEquals("started at the real time of the promotion", at(8, 15, day = 3), p.store.items[2]!!.startedAt)
        assertEquals(Status.UP_NEXT, p.store.items[3]!!.status)
        // A stop between the promotion and the acknowledgement: the recap comes back, promoting again changes nothing.
        assertNull(ProgressRules.promoteAfterRecap(p.store.items.values.toList(), Moment.BEDTIME, now))
        assertTrue(p.inbox.recaps.isEmpty())
    }

    @Test fun f02_aStopBetweenTheBedtimePromotionAndTheAcknowledgement_promotesOnce() = runBlocking {
        val p = Phone(listOf(show(1, Status.ACTIVE), show(2, Status.UP_NEXT), show(3, Status.UP_NEXT, order = 1)))
        now = at(22, 30); p.finish(1); now = at(9, 0, day = 3)
        val prepared = RecapFlow(p).prepare(p.due()!!)!!
        p.promoteNext(Moment.BEDTIME, p.gen) // promoted, then the app stopped before the recap was acknowledged
        val again = RecapFlow(p).prepare(p.due()!!)!!
        assertEquals(prepared.recap.key, again.recap.key)
        assertNull("nothing more to promote", RecapFlow(p).close(again, null))
        assertEquals(listOf(2L), current(p, Moment.BEDTIME))
    }

    @Test fun f02_aRestoreDropsTheWaitingRecaps_andNeverCelebratesWhatItBroughtBack() {
        val st0 = CompletionRules.reconcile(InboxState(), listOf(game(1, Status.ACTIVE)), at(14)) { false } // B17 started at 14:00
        val st1 = CompletionRules.reconcile(st0, listOf(game(1, Status.FINISHED).copy(finishedAt = at(14, 50))), now) { false }
        assertEquals(1, st1.recaps.size)
        // A restore (new generation → silent): the waiting recap and the restored save's completions are only recorded.
        val restored = listOf(game(1, Status.FINISHED).copy(finishedAt = at(14, 50)), game(5, Status.FINISHED).copy(finishedAt = at(14, 55)))
        val st2 = CompletionRules.reconcile(st1, restored, now, silent = true) { false }
        assertTrue(st2.recaps.isEmpty())
        assertTrue(CompletionRules.key(5, at(14, 55)) in st2.seen)
        assertTrue(CompletionRules.reconcile(st2, restored, now) { false }.recaps.isEmpty())
    }

    // ------------------------------------------------------------------ final closeout C02: closing after or during a restore

    @Test fun c02_closingARecapOpenedBeforeARestore_changesNothingInTheRestoredSave() = runBlocking {
        val p = Phone(listOf(show(1, Status.ACTIVE), show(2, Status.UP_NEXT)))
        now = at(22, 30); p.finish(1); now = at(9, 0, day = 3)
        val prepared = RecapFlow(p).prepare(p.due()!!)!! // on screen
        // A restore replaces the save (same titles, a new generation) while the recap is still open.
        p.gen++
        p.calls.clear()
        assertNull(RecapFlow(p).close(prepared, RecapFlow.Memories(5, "stale note", "stale quote")))
        assertTrue("no rating, promotion, reward or acknowledgement", p.calls.none { it in setOf("rate", "promote", "take", "ack") })
        assertNull(p.store.items[1]!!.rating)
        assertNull(p.store.items[1]!!.note)
        assertEquals("the restored Bedtime queue is untouched", emptyList<Long>(), current(p, Moment.BEDTIME))
        assertEquals(Status.UP_NEXT, p.store.items[2]!!.status)
        assertTrue("the restore dropped the old recap; it never comes back", p.inbox.recaps.isEmpty())
        assertNull(p.due())
    }

    @Test fun c02_aRestoreDuringTheClose_stopsEverythingAfterIt() = runBlocking {
        val p = Phone(listOf(show(1, Status.ACTIVE), show(2, Status.UP_NEXT)))
        now = at(22, 30); p.finish(1); now = at(9, 0, day = 3)
        val prepared = RecapFlow(p).prepare(p.due()!!)!!
        p.onRate = { p.gen++ } // the restore starts right after the rating was saved (on the old save)
        assertNull(RecapFlow(p).close(prepared, RecapFlow.Memories(4, null, null)))
        assertEquals("not promoted on the restored save", emptyList<Long>(), current(p, Moment.BEDTIME))
        assertEquals(Status.UP_NEXT, p.store.items[2]!!.status)
        assertTrue(p.calls.none { it == "take" || it == "ack" })
        assertEquals("the boss reward stays with its hero", 1, p.pending.count { it.item == 1L })
    }

    @Test fun c02_aRecapWhoseCompletionIsGone_changesNothingWhenClosed() = runBlocking {
        val p = Phone(listOf(game(1, Status.ACTIVE), game(2, Status.UP_NEXT)))
        p.finish(1)
        val prepared = RecapFlow(p).prepare(p.due()!!)!!
        // "Start again" elsewhere while it was open: the title isn't that completion any more.
        p.store.items[1] = p.store.items[1]!!.copy(status = Status.UP_NEXT, finishedAt = null)
        p.calls.clear()
        assertNull(RecapFlow(p).close(prepared, RecapFlow.Memories(3, "x", null)))
        assertTrue(p.calls.none { it in setOf("rate", "promote", "take", "ack") })
        assertNull(p.store.items[1]!!.rating)
        assertTrue("dropped by the library check", p.inbox.recaps.isEmpty())
    }

    // ------------------------------------------------------------------ F03: rewards

    @Test fun f03_aSlowRewardRoundIsWaitedFor_noTimeout() = runBlocking {
        val p = Phone(listOf(game(1, Status.ACTIVE)))
        p.finish(1)
        p.roundDelayMs = 4_000 // longer than the old 3-second wait
        val prepared = RecapFlow(p).prepare(p.due()!!)!!
        assertEquals("the loot is in the recap", "+100 gold", prepared.reward?.lines?.single())
        assertEquals(1, p.rounds)
    }

    @Test fun f03_nightOrDrivingStartingDuringTheRoundStopsTheRecapBeforeItShows() = runBlocking {
        val p = Phone(listOf(game(1, Status.ACTIVE)))
        p.finish(1)
        var driving = false
        p.styleNow = { if (driving) CelebrationStyle.WAIT else CelebrationStyle.FULL }
        p.onRound = { driving = true }
        assertNull(RecapFlow(p).prepare(p.due()!!))
        assertNull("not marked opened: it shows in full later", p.inbox.recaps.single().opened)
        assertEquals(1, p.pending.count { it.item == 1L })
        driving = false; p.onRound = {}
        assertEquals(CelebrationStyle.FULL, RecapFlow(p).prepare(p.due()!!)!!.style)
        assertEquals("paid once", 1, p.claimed.count { it == "kill:1" })
    }

    @Test fun f03_aRestoreDuringTheRecap_andAReadOnlyHero_takeNothingFromTheHero() = runBlocking {
        val p = Phone(listOf(game(1, Status.ACTIVE)))
        p.finish(1)
        // A restore starts during the reward round: the recap isn't shown on stale data.
        p.onRound = { p.gen++ }
        assertNull(RecapFlow(p).prepare(p.due()!!))
        p.onRound = {}
        val prepared = RecapFlow(p).prepare(p.due()!!)!!
        p.gen++ // and one after it was prepared: closing takes nothing from the (replaced) hero
        RecapFlow(p).close(prepared, null)
        assertEquals(1, p.pending.count { it.item == 1L })
        // The leftover reward is never shown as a separate moment: dropped quietly once its recap is gone.
        val settled = RecapRewards.settle(p.pending, p.heldItems())
        assertTrue(settled.show.isEmpty() && settled.keep.isEmpty())

        // Read-only hero (another phone writes it): no reward round here, no loot in the recap, nothing taken.
        val q = Phone(listOf(game(1, Status.ACTIVE)))
        q.earn = false
        q.finish(1)
        val pr = RecapFlow(q).prepare(q.due()!!)!!
        assertNull(pr.reward)
        assertEquals(0, q.rounds)
        RecapFlow(q).close(pr, null)
        assertTrue(q.inbox.recaps.isEmpty())
    }

    @Test fun f03_anAbandonedRecapLeavesNoStrandedRewardAndNoSecondBossMoment() {
        val tagged = BigMoment("kill", "Boss defeated!", "Champion · +300 gold", item = 7, lines = listOf("+300 gold", "Level 12! +1 skill point"))
        val waiting = BigMoment("kill", "Boss defeated!", "+50 gold", item = 8, lines = listOf("+50 gold"))
        val plain = BigMoment("sticker", "Epic sticker!", "x")
        val s = RecapRewards.settle(listOf(tagged, waiting, plain), held = setOf(8))
        assertEquals("the recap of 8 still waits", listOf(waiting), s.keep)
        assertTrue("no separate Boss defeated moment for 7", s.show.none { it.kind == "kill" })
        assertEquals(listOf("sticker", "level"), s.show.map { it.kind })
        assertEquals("Level 12!", s.show.last().title)
    }

    @Test fun c03_aWaitingRecapThatDisappears_cleansUpItsRewardWithoutAnyHeroChange() {
        val tagged = BigMoment("kill", "Boss defeated!", "+100 gold", item = 7, lines = listOf("+100 gold"))
        val pending = listOf(tagged) // the hero's pending list: unchanged from here on
        assertFalse("kept while its recap waits: nothing to do", RecapRewards.needsSettle(pending, held = setOf(7)))
        // The recap is dropped (Start again, a restore...): only the held set changes, and that alone asks for cleanup.
        assertTrue(RecapRewards.needsSettle(pending, held = emptySet()))
        val s = RecapRewards.settle(pending, held = emptySet())
        assertTrue("dropped quietly, never a second boss moment", s.show.isEmpty() && s.keep.isEmpty())
        assertTrue(RecapRewards.needsSettle(listOf(BigMoment("sticker", "Epic sticker!", "x")), setOf(7)))
        assertFalse(RecapRewards.needsSettle(emptyList(), emptySet()))
        // The screen that plays rewards watches both the pending list and the waiting recaps.
        val src = File("src/main/java/com/hobbies/tracker/MainActivity.kt").readText()
        assertTrue("LaunchedEffect(rpgState.pending, held, vaultBig)" in src && "ctx.completions.state.collectAsState()" in src)
    }

    // ------------------------------------------------------------------ F05: linked-app questions

    @Test fun f05_aQuestionRecordedBeforeItsReportSurvives_andIsDroppedIfTheReportNeverCame() {
        var st = CompletionRules.reconcile(InboxState(), listOf(manga(1, 9)), now) { false }
        st = CompletionRules.ask(st, 1, now) // recorded first; the report (chapter 10) is being saved
        st = CompletionRules.reconcile(st, listOf(manga(1, 9)), now + 1_000) { false }
        assertEquals("kept while the report may still arrive", 1, st.asks.size)
        assertEquals(1, CompletionRules.reconcile(st, listOf(manga(1, 10)), now + 60 * 60_000) { false }.asks.size)
        assertTrue("the report never arrived", CompletionRules.reconcile(st, listOf(manga(1, 9)), now + CompletionRules.ASK_GRACE_MS + 1) { false }.asks.isEmpty())
    }

    @Test fun f05_notYetIsRemembered_untilTheTitleIsFinished() {
        var st = CompletionRules.reconcile(InboxState(), listOf(manga(1, 10)), now) { false }
        st = CompletionRules.ask(st, 1, now)
        st = CompletionRules.declined(st, 1)
        assertTrue(st.asks.isEmpty())
        st = CompletionRules.ask(st, 1, now + 1)
        assertTrue("not asked again", st.asks.isEmpty())
        st = CompletionRules.reconcile(st, listOf(manga(1, 10)), now + 2) { false }
        assertEquals(listOf(1L), st.declined)
        st = CompletionRules.reconcile(st, listOf(manga(1, 10).copy(status = Status.FINISHED, finishedAt = now)), now + 3) { false }
        assertTrue("forgotten once it is finished", st.declined.isEmpty())
    }

    @Test fun f05_yesKeepsTheQuestionUntilTheFinishIsSaved() {
        var st = CompletionRules.ask(CompletionRules.reconcile(InboxState(), listOf(manga(1, 10)), now) { false }, 1, now)
        // "Yes", then the app stopped before the finish was saved: the question is still there (answered comes after).
        st = CompletionRules.reconcile(st, listOf(manga(1, 10)), now + 5_000) { false }
        assertEquals(1, st.asks.size)
        // The finish was saved (but "answered" wasn't reached): the question goes by itself.
        st = CompletionRules.reconcile(st, listOf(manga(1, 10).copy(status = Status.FINISHED, finishedAt = now)), now + 6_000) { false }
        assertTrue(st.asks.isEmpty())
    }

    @Test fun f05_memoriesAndAnswersAreSavedOnTheAppScope() {
        val src = File("src/main/java/com/hobbies/tracker/ui/screens/BossDefeated.kt").readText()
        val dialog = src.substringAfter("fun MemoriesDialog(").substringBefore("private fun finishedText")
        assertFalse("not a screen scope that closing the dialog cancels", "rememberCoroutineScope" in dialog)
        assertTrue("ctx.appScope" in dialog)
        val recaps = src.substringAfter("fun CompletionRecaps(").substringBefore("internal class AndroidRecapPorts")
        assertTrue("recap closing runs on the app scope", "app.launch" in recaps && "flow.close" in recaps)
        assertTrue("Yes: answered only after the finish", recaps.indexOf("finishNow") in 0 until recaps.indexOf("completions.answered(ai.id)"))
    }

    @Test fun f02_theInboxReadsTheLibraryAgainWhenARestoreEnds() {
        // Found by the emulator gate: reads during a restore are skipped, and a restored library equal to the old one
        // emits nothing new. The app therefore also reads it again when the restore ends (silent: new generation).
        val src = File("src/main/java/com/hobbies/tracker/HobbiesApp.kt").readText()
        val watch = src.substringAfter("combine(repo.allItems, com.hobbies.tracker.backup.RestoreGuard.running)").substringBefore("\n        }")
        assertTrue("reconciles only once the restore is over", "if (!running)" in watch && "completions.reconcile(items)" in watch)
    }

    @Test fun c04_aQuestionRecordedBeforeTheReportIsSaved_isAskedOnceTheReportLands() = runBlocking {
        // The order on the phone: the question is recorded first, the linked-app report is saved after it.
        val p = Phone(listOf(manga(1, chapter = 9)))
        p.inbox = CompletionRules.ask(p.inbox, 1, now)
        // The screen looks now: the title isn't at its end yet (report not saved) -> wait, keep the question.
        assertEquals(CompletionRules.AskNow.WAIT, CompletionRules.askNow(p.store.items[1]))
        p.reconcileNow()
        assertEquals("kept within the grace period", 1, p.inbox.asks.size)
        // The report lands (the title changes): the screen looks again and now asks.
        p.store.items[1] = p.store.items[1]!!.copy(chapter = 10)
        assertEquals(CompletionRules.AskNow.ASK, CompletionRules.askNow(p.store.items[1]))
        p.reconcileNow()
        assertEquals(1, p.inbox.asks.size)
        // Finished meanwhile some other way, or deleted: the question goes.
        assertEquals(CompletionRules.AskNow.DROP, CompletionRules.askNow(p.store.items[1]!!.copy(status = Status.FINISHED, finishedAt = now)))
        assertEquals(CompletionRules.AskNow.DROP, CompletionRules.askNow(null))
        // The screen watches the title itself (not only the question list), so it looks again when the report is saved.
        val src = File("src/main/java/com/hobbies/tracker/ui/screens/BossDefeated.kt").readText()
        assertTrue("ctx.repo.item(it.itemId)" in src && "LaunchedEffect(ask, askedTitle, showing == null)" in src)
    }

    // ------------------------------------------------------------------ F01: the outbox carries the promotion

    @Test fun f01_theFinishOperationCarriesItsPromotion_andIsPlannedAgainOnTheOnlineQueue() = runBlocking {
        val s = FakeProgressStore(listOf(game(1, Status.ACTIVE), game(2, Status.UP_NEXT), game(3, Status.UP_NEXT, order = 1)))
        val r = ProgressOps(s) { now }.finish(1, at(14)) { ProgressRules.phonePromotesOnFinish(it) } as ProgressOps.Result.Done
        val e = s.outbox.single()
        val param = OpReplay.param(e)
        assertEquals(true, param.promote)
        assertEquals(r.next!!.id, param.promoted)
        // Online the queue is as on the phone: the same title, in the same request as the finish.
        val online = listOf(game(1, Status.ACTIVE), game(2, Status.UP_NEXT), game(3, Status.UP_NEXT, order = 1))
        val plan = OpReplay.planFinish(e, online[0], online) as OpReplay.Plan.Send
        assertEquals(Status.FINISHED, plan.after.status)
        assertEquals(2L, plan.promoted?.id)
        assertEquals(Status.ACTIVE, plan.promoted?.status)
        assertEquals("started at the finish time", at(14), plan.promoted?.startedAt)
        // The queue changed online meanwhile: the online first is promoted.
        val reordered = listOf(game(1, Status.ACTIVE), game(2, Status.UP_NEXT, order = 9), game(3, Status.UP_NEXT, order = 1))
        assertEquals(3L, (OpReplay.planFinish(e, reordered[0], reordered) as OpReplay.Plan.Send).promoted?.id)
        // Another pick was chosen online: the finish still goes, nothing is promoted.
        val picked = listOf(game(1, Status.UP_NEXT), game(2, Status.UP_NEXT), game(3, Status.ACTIVE, order = 1))
        assertNull((OpReplay.planFinish(e, picked[0], picked) as OpReplay.Plan.Send).promoted)
        // Already finished online: nothing is sent.
        assertTrue(OpReplay.planFinish(e, game(1, Status.FINISHED).copy(finishedAt = at(14)), online) is OpReplay.Plan.Drop)
        // Bedtime and older FINISH entries carry no promotion.
        val b = FakeProgressStore(listOf(show(1, Status.ACTIVE), show(2, Status.UP_NEXT)))
        ProgressOps(b) { now }.finish(1) { ProgressRules.phonePromotesOnFinish(it) }
        assertEquals(OpParam(), OpReplay.param(b.outbox.single()))
    }

    // ------------------------------------------------------------------ F06: backup compatibility

    private val dir: File = Files.createTempDirectory("b17c").toFile()
    private var tick = 0L
    private fun engine(s: BackupRestoreTest.FakeStores) = RestoreEngine(s, dir, true, "test", clock = { 1_800_000_000_000L + tick++ })
    private fun library() = listOf(game(1, Status.FINISHED).copy(finishedAt = at(14), rating = 4, note = "Great", quote = "Hello there"), game(2, Status.ACTIVE))
    private val logs = listOf(LogEntry(1, 1, Moment.DECK, MediaType.GAME, at(14), 0, 0.0, "FINISH"))

    @Test fun f06_newBackupsAreFormat7_andAnOlderAppRefusesThemBeforeChangingAnything() = runBlocking {
        assertEquals(33, BackupFormat.CURRENT) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17 (saved quests, goals, D182); P5-01: 16 (story, D170); P4-14b: 15 (marks, D158); P4-12a: 14 (pictures, D153); B18 raised it to 8 (shelf, favourite), B20 to 9 (length, D63), B21 to 10 (runs, D70), B22 to 11 (tags, D77), P4-03 to 12 (kobo), P4-07 to 13 (ledger, D141); an app from before B17 (6) still refuses
        val text = BackupFormat.encode(engine(BackupRestoreTest.FakeStores(library(), logs, PortableSettings(dailyGoal = 2), RpgState())).snapshot())
        assertEquals(33, BackupFormat.decode(text).version) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17; P5-01: 16; P4-14b: 15; P4-03: format 12; P4-07: 13; P4-12a: 14
        val asOldApp = BackupCheck.inspect(text, true, current = 6)
        assertTrue(asOldApp is Inspection.Problem)
        assertTrue((asOldApp as Inspection.Problem).reason.contains("newer version"))
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
    }

    @Test fun f06_olderBackupsStillRestoreExactly_includingV6FilesWithAQuoteFromBuild163() = runBlocking {
        val phone = BackupRestoreTest.FakeStores(library(), logs, PortableSettings(dailyGoal = 2), RpgState())
        val v7 = engine(phone).snapshot()
        for (old in listOf(6, 5, 4, 3)) {
            // A v6 file (Hobbies Test build 163 wrote quotes in format 6) and the older formats, each with its own seal.
            val file = BackupFormat.encode(BackupFormat.seal(v7.copy(version = old, checksum = null)))
            val ok = BackupCheck.inspect(file, true) as Inspection.Ok
            val target = BackupRestoreTest.FakeStores()
            assertTrue("v$old", engine(target).restore(ok.data) is RestoreResult.Restored)
            assertEquals("v$old", "Hello there", target.items.first { it.id == 1L }.quote)
            assertEquals("v$old", library().map { it.id to it.status }, target.items.sortedBy { it.id }.map { it.id to it.status })
        }
        // A v6 file without any quote: written exactly as before B17 (no quote key), so its v6 seal is unchanged.
        val noQuotes = BackupFormat.seal(v7.copy(version = 6, checksum = null, items = v7.items.map { it.copy(quote = null) }))
        assertFalse(BackupFormat.encode(noQuotes).contains("\"quote\""))
        assertTrue(BackupCheck.inspect(BackupFormat.encode(noQuotes), true, current = 6) is Inspection.Ok)
    }
}
