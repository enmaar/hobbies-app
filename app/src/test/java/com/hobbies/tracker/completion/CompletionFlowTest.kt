package com.hobbies.tracker.completion

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.BackupRestoreTest
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.backup.RestoreEngine
import com.hobbies.tracker.backup.RestoreResult
import com.hobbies.tracker.cloud.CloudRows
import com.hobbies.tracker.data.CompletionRules
import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.InboxState
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UndoData
import com.hobbies.tracker.rpg.Kind
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RecapRewards
import com.hobbies.tracker.rpg.RpgEvent
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Sticker
import com.hobbies.tracker.rpg.StickerSet
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * B17: one completion transaction, one recap per completion, queue promotion, bedtime deferral, memories, and their
 * persistence. Synthetic titles only.
 */
class CompletionFlowTest {
    private val zone = ZoneId.of("Europe/Brussels")
    private fun at(h: Int, m: Int = 0, day: Int = 2) = ZonedDateTime.of(2026, 12, day, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private var now = at(15)
    private fun quiet(t: Long) = CompletionRules.quietAt(t, zone)

    private fun game(id: Long, status: Status, moment: Moment = Moment.DECK, order: Int = 0) =
        Item(id, "Test Game $id", MediaType.GAME, moment, status, queueOrder = order, hoursPlayed = 3.0, addedAt = at(9) + id)
    private fun show(id: Long, status: Status, order: Int = 0) =
        Item(id, "Test Show $id", MediaType.SERIES, Moment.BEDTIME, status, queueOrder = order, episode = 2, addedAt = at(9) + id)
    private fun ops(s: FakeProgressStore) = ProgressOps(s) { now }
    private fun promote(m: Moment) = ProgressRules.phonePromotesOnFinish(m)
    private fun done(r: ProgressOps.Result) = r as ProgressOps.Result.Done

    // ------------------------------------------------------------------ one completion transaction + queue

    @Test fun finishPromotesFirstOfQueueInTheSameTransactionAndOpensNothing() = runBlocking {
        val s = FakeProgressStore(listOf(game(1, Status.ACTIVE), game(2, Status.UP_NEXT, order = 5), game(3, Status.UP_NEXT, order = 1)))
        val t0 = s.transactions
        val r = done(ops(s).finish(1, at(14, 30)) { promote(it) })
        assertEquals("one transaction for title, log and new pick", t0 + 1, s.transactions)
        assertEquals(Status.FINISHED, s.items[1]!!.status)
        assertEquals("exact finish time", at(14, 30), s.items[1]!!.finishedAt)
        assertEquals(at(14, 30), s.logs.values.single().at)
        assertEquals("FINISH", s.logs.values.single().kind)
        assertEquals("first of Up next (lowest order) becomes the pick", 3L, r.next?.id)
        assertEquals(Status.ACTIVE, s.items[3]!!.status)
        assertEquals(Status.UP_NEXT, s.items[2]!!.status)
        assertEquals("queue order of the rest is kept", 5, s.items[2]!!.queueOrder)
        assertEquals("one current pick", 1, s.items.values.count { it.moment == Moment.DECK && it.status == Status.ACTIVE })
        assertEquals("the online profile gets the same finish time", at(14, 30), s.outbox.single().at)
        assertEquals("only the FINISH goes as an operation (no 'start' of anything)", listOf("FINISH"), s.outbox.map { it.kind })
    }

    @Test fun finishTwiceFinishesAndPromotesOnce() = runBlocking {
        val s = FakeProgressStore(listOf(game(1, Status.ACTIVE), game(2, Status.UP_NEXT), game(3, Status.UP_NEXT, order = 1)))
        val o = ops(s)
        done(o.finish(1) { promote(it) })
        val again = o.finish(1) { promote(it) }
        assertEquals(ProgressRules.Reason.ALREADY_FINISHED, (again as ProgressOps.Result.Refused).reason)
        assertEquals(1, s.logs.size)
        assertEquals("the second title stays in the queue", Status.UP_NEXT, s.items[3]!!.status)
        assertEquals(1, s.outbox.size)
    }

    @Test fun emptyQueueAndNonCurrentTitlesPromoteNothing() = runBlocking {
        val s = FakeProgressStore(listOf(game(1, Status.ACTIVE), game(4, Status.ON_HOLD, Moment.BIG_SCREEN), game(5, Status.UP_NEXT, Moment.BIG_SCREEN, 1), game(6, Status.ACTIVE, Moment.BIG_SCREEN)))
        assertNull("empty queue: nothing promoted", done(ops(s).finish(1) { promote(it) }).next)
        assertEquals(0, s.items.values.count { it.moment == Moment.DECK && it.status == Status.ACTIVE })
        assertNull("a title on hold isn't the pick: the queue is left alone", done(ops(s).finish(4) { promote(it) }).next)
        assertEquals(Status.UP_NEXT, s.items[5]!!.status)
        assertEquals(Status.ACTIVE, s.items[6]!!.status)
    }

    @Test fun bedtimePromotesNothing() = runBlocking {
        val s = FakeProgressStore(listOf(show(1, Status.ACTIVE), show(2, Status.UP_NEXT)))
        assertNull(done(ops(s).finish(1) { promote(it) }).next)
        assertEquals(Status.UP_NEXT, s.items[2]!!.status)
        assertFalse(ProgressRules.phonePromotesOnFinish(Moment.BEDTIME))
    }

    @Test fun phoneWebAndClaudeUseTheSamePromotionRule() {
        for (m in Moment.entries) assertEquals(m.name, ProgressRules.promotesOnFinish(m), ProgressRules.phonePromotesOnFinish(m))
        // And the same pick: the shared rule on the same library.
        val all = listOf(game(1, Status.ACTIVE), game(2, Status.UP_NEXT, order = 2), game(3, Status.UP_NEXT, order = 2))
        assertEquals("equal order: the one added first", 2L, ProgressRules.nextAfterFinish(all[0], all, true, now)?.id)
    }

    @Test fun aFailedFinishLeavesNothingHalfDone() = runBlocking {
        val s = object : FakeProgressStoreProxy(listOf(game(1, Status.ACTIVE), game(2, Status.UP_NEXT))) {}
        s.failOnPick = true
        val r = runCatching { ProgressOps(s) { now }.finish(1) { promote(it) } }
        assertTrue(r.isFailure)
        assertEquals("title untouched", Status.ACTIVE, s.items[1]!!.status)
        assertEquals(Status.UP_NEXT, s.items[2]!!.status)
        assertTrue("no log", s.logs.isEmpty())
        assertTrue("no operation", s.ops.isEmpty() && s.outbox.isEmpty())
        // Retried after the crash: done once.
        s.failOnPick = false
        done(ProgressOps(s) { now }.finish(1) { promote(it) })
        assertEquals(1, s.logs.size)
        assertEquals(Status.ACTIVE, s.items[2]!!.status)
    }

    @Test fun undoOfThePlusThatReachedTheEndCannotUndoTheFinish() = runBlocking {
        val s = FakeProgressStore(listOf(game(1, Status.ACTIVE).copy(type = MediaType.MANGA, moment = Moment.QUICK, chapter = 9, totalChapters = 10)))
        val o = ops(s)
        val p = done(o.plus(1, null))
        now += 60_000
        done(o.finish(1, p.after.lastActivityAt) { promote(it) })
        assertEquals("finished at the moment the last chapter was read", p.after.lastActivityAt, s.items[1]!!.finishedAt)
        val u = o.undo(UndoData(p.before, p.logId!!, p.after))
        assertEquals(ProgressRules.Reason.STALE, (u as ProgressOps.Result.Refused).reason)
        assertEquals(Status.FINISHED, s.items[1]!!.status)
    }

    @Test fun aFinishTimeInTheFutureIsNeverUsed() = runBlocking {
        val s = FakeProgressStore(listOf(game(1, Status.ACTIVE)))
        done(ops(s).finish(1, now + 3_600_000) { promote(it) })
        assertEquals(now, s.items[1]!!.finishedAt)
    }

    // ------------------------------------------------------------------ recaps: one per completion

    private fun finished(id: Long, t: Long, moment: Moment = Moment.DECK) = game(id, Status.FINISHED, moment).copy(finishedAt = t)
    private fun reconcile(st: InboxState, items: List<Item>, silent: Boolean = false) = CompletionRules.reconcile(st, items, now, silent) { quiet(it) }

    @Test fun firstRunCelebratesNothingOld() {
        val st = reconcile(InboxState(), listOf(finished(1, at(10)), game(2, Status.ACTIVE)))
        assertEquals(now, st.from)
        assertTrue(st.recaps.isEmpty())
        assertEquals(listOf(CompletionRules.key(1, at(10))), st.seen)
    }

    @Test fun eachCompletionGetsExactlyOneRecapWhicheverWayItArrived() {
        var st = reconcile(InboxState(), listOf(game(1, Status.ACTIVE)))
        now = at(15, 5)
        val lib = listOf(finished(1, at(15, 1)))
        st = reconcile(st, lib)
        assertEquals(1, st.recaps.size)
        // The same library read again (a sync, a restart, the reward round): nothing new.
        assertEquals(st, reconcile(st, lib))
        assertEquals(st, reconcile(reconcile(st, lib), lib))
        // Shown: gone for good, never queued again.
        val r = st.recaps.single()
        st = CompletionRules.shown(st, r)
        assertTrue(st.recaps.isEmpty())
        assertTrue(reconcile(st, lib).recaps.isEmpty())
    }

    @Test fun startedAgainBeforeTheRecapShowedDropsItAndAReFinishIsQuiet() {
        var st = reconcile(InboxState(), listOf(game(1, Status.ACTIVE)))
        st = reconcile(st, listOf(finished(1, at(15, 1))))
        // "Start again" before the recap showed: the recap goes.
        st = reconcile(st, listOf(game(1, Status.ACTIVE)))
        assertTrue(st.recaps.isEmpty())
        // Finished again later: a new completion, a new recap (not marked "again": the first was never shown).
        st = reconcile(st, listOf(finished(1, at(15, 20))))
        assertFalse(st.recaps.single().again)
        st = CompletionRules.shown(st, st.recaps.single())
        // A third time after it was shown: a quiet "finished again" recap.
        st = reconcile(st, listOf(game(1, Status.ACTIVE)))
        st = reconcile(st, listOf(finished(1, at(15, 40))))
        assertTrue(st.recaps.single().again)
    }

    @Test fun oldOrRestoredCompletionsAreRecordedQuietly() {
        var st = reconcile(InboxState(), emptyList())
        now = at(15, 0, day = 9)
        st = reconcile(st, listOf(finished(1, at(15, 0, day = 5)), finished(2, at(10, 0, day = 1))))
        assertTrue("older than 3 days, or before B17: no recap", st.recaps.isEmpty())
        assertEquals(2, st.seen.size)
        st = reconcile(st, listOf(finished(3, at(14, 0, day = 9))), silent = true)
        assertTrue("a restored save: no recap", st.recaps.isEmpty())
        assertTrue(CompletionRules.key(3, at(14, 0, day = 9)) in st.seen)
    }

    @Test fun bedtimeAndQuietHourFinishesWaitForTheNextGameDay() {
        var st = reconcile(InboxState(), emptyList())
        now = at(23, 10)
        st = reconcile(st, listOf(finished(1, at(22, 40), Moment.BEDTIME), finished(2, at(23, 0)), finished(3, at(20, 0), Moment.BEDTIME)))
        val byId = st.recaps.associateBy { it.itemId }
        assertTrue("Bedtime moment", byId[1]!!.bedtime)
        assertTrue("quiet hours", byId[2]!!.bedtime)
        assertTrue("Bedtime moment before quiet hours", byId[3]!!.bedtime)
        assertNull("nothing due tonight", CompletionRules.next(st, at(23, 30), zone))
        assertNull(CompletionRules.next(st, at(3, 59, day = 3), zone))
        assertEquals("from 04:00: the oldest first", 3L, CompletionRules.next(st, at(4, 0, day = 3), zone)?.itemId)
        assertEquals(DayRules.nextReset(at(20, 0), zone), at(4, 0, day = 3))
        // A daytime finish is due at once.
        now = at(15, 0, day = 3)
        st = reconcile(st, listOf(finished(1, at(22, 40), Moment.BEDTIME), finished(2, at(23, 0)), finished(3, at(20, 0), Moment.BEDTIME), finished(4, at(14, 59, day = 3))))
        assertFalse(st.recaps.first { it.itemId == 4L }.bedtime)
    }

    @Test fun aLinkedAppAsksOnceAndTheQuestionGoesWhenFinished() {
        // (Closeout F05: a question is kept while its title is at its end; here the game is at 100%.)
        val atEnd = game(1, Status.ACTIVE).copy(percent = 100)
        var st = reconcile(InboxState(), listOf(atEnd))
        st = CompletionRules.ask(st, 1, at(14))
        st = CompletionRules.ask(st, 1, at(14, 30))
        assertEquals("asked once, at the first report", listOf(at(14)), st.asks.map { it.at })
        st = reconcile(st, listOf(atEnd))
        assertEquals(1, st.asks.size)
        st = reconcile(st, listOf(finished(1, at(14))))
        assertTrue(st.asks.isEmpty())
        assertTrue(reconcile(CompletionRules.ask(st, 9, at(14)), emptyList()).asks.isEmpty())
    }

    @Test fun theInboxSurvivesARestart() {
        // (B17 started on this phone at 14:00; the title is finished at 15:00, so it has a recap.)
        var st = CompletionRules.reconcile(InboxState(), emptyList(), at(14)) { quiet(it) }
        val atEnd = game(2, Status.ACTIVE).copy(percent = 100)
        st = CompletionRules.ask(reconcile(st, listOf(finished(1, at(15)), atEnd)), 2, at(14))
        st = CompletionRules.opened(st, st.recaps.single(), at(15, 5))
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val back = json.decodeFromString(InboxState.serializer(), json.encodeToString(InboxState.serializer(), st))
        assertEquals(st, back)
        assertEquals("the opened mark survives a restart", at(15, 5), back.recaps.single().opened)
        assertEquals(st, reconcile(back, listOf(finished(1, at(15)), atEnd)))
    }

    // ------------------------------------------------------------------ rewards in the recap

    private val sticker = Sticker("s1", StickerSet.entries.first(), "Test Sticker", Kind.entries.first(), Rarity.EPIC)

    @Test fun theRecapShowsWhatTheRoundReallyPaidAndNothingIsCelebratedTwice() {
        val kill = RpgEvent("kill:7", "kill", 300, 3, "kill3", "Defeated Test Game 7", 3)
        val drop = RpgEvent("drop:7:10", "drop", 25, 0, null, "100% loot from Test Game 7")
        val other = RpgEvent("kill:8", "kill", 100, 3, "kill1", "Defeated Test Game 8", 1)
        val quest = RpgEvent("quest:x", "quest", 50, 0, null, "Quest")
        val got = listOf(kill to sticker, drop to null, other to null, quest to null)
        val split = RecapRewards.split(got, listOf(kill, other), held = setOf(7), levelUpTo = 12)
        val t = split.tagged.single()
        assertEquals(7L, t.item)
        assertEquals(listOf("+325 gold", "+3 gear pieces", "Epic sticker: Test Sticker", "Level 12! +1 skill point"), t.lines)
        assertEquals("Champion · +325 gold", t.text)
        assertEquals(setOf("kill:7", "drop:7:10"), split.recapped)
        assertTrue(split.levelFolded)
        // Without a recap waiting, nothing is tagged (the old Boss defeated moment stays).
        val none = RecapRewards.split(got, listOf(kill, other), emptySet(), 12)
        assertTrue(none.tagged.isEmpty() && none.recapped.isEmpty() && !none.levelFolded)
    }

    // ------------------------------------------------------------------ memories: sync and backup

    @Test fun theQuoteSyncsAsAKnownFieldAndOldRowsStayTheSame() {
        val plain = game(1, Status.FINISHED)
        assertFalse("never set: not in the online row", "quote" in CloudRows.item(plain))
        val withQuote = plain.copy(rating = 5, note = "n", quote = "To be continued")
        val row = CloudRows.item(withQuote)
        assertEquals(JsonPrimitive("To be continued"), row["quote"])
        val back = CloudRows.itemOf(row, 1)!!
        assertEquals("To be continued", back.quote)
        assertNull("a quote is not an unknown extra field", back.extra)
        // Cleared: "" (so the removal reaches the online profile), shown as no quote.
        val cleared = CloudRows.itemOf(CloudRows.item(withQuote.copy(quote = "")), 1)!!
        assertEquals("", cleared.quote)
        assertNull(cleared.quoteText)
        // A quote written online by the web or Claude arrives on the phone.
        val web = buildJsonObject { CloudRows.item(plain).forEach { (k, v) -> put(k, v) }; put("quote", JsonPrimitive("from the web")) }
        assertEquals("from the web", CloudRows.itemOf(web, 1)!!.quote)
    }

    @Test fun ratingNoteAndQuoteTravelInABackupAndOldBackupsReadTheSame() = runBlocking {
        val dir = Files.createTempDirectory("b17").toFile()
        var tick = 0L
        fun engine(s: BackupRestoreTest.FakeStores) = RestoreEngine(s, dir, true, "test", clock = { 1_800_000_000_000L + tick++ })
        val items = listOf(finished(1, at(14)).copy(rating = 4, note = "Great", quote = "Hello there"), game(2, Status.ACTIVE))
        val logs = listOf(LogEntry(1, 1, Moment.DECK, MediaType.GAME, at(14), 0, 0.0, "FINISH"))
        val phone = BackupRestoreTest.FakeStores(items, logs, PortableSettings(dailyGoal = 2), RpgState())
        val text = BackupFormat.encode(engine(phone).snapshot())
        val rows = Json.parseToJsonElement(text).jsonObject["items"]!!.jsonArray.map { it.jsonObject }
        assertEquals(JsonPrimitive("Hello there"), rows.first { it["id"].toString() == "1" }["quote"])
        assertFalse("an item without a quote has no quote field (seals of older backups stay valid)", "quote" in rows.first { it["id"].toString() == "2" })
        val fresh = BackupRestoreTest.FakeStores()
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertTrue(engine(fresh).restore(ok.data) is RestoreResult.Restored)
        val r = fresh.items.first { it.id == 1L }
        assertEquals(Triple(4, "Great", "Hello there"), Triple(r.rating, r.note, r.quote))
        assertEquals(at(14), r.finishedAt)
        assertEquals(Status.FINISHED, r.status)
    }

    @Test fun anItemWithoutAQuoteSerializesExactlyAsBefore() {
        val json = Json { encodeDefaults = true; explicitNulls = true }
        val o = json.encodeToJsonElement(Item.serializer(), game(1, Status.ACTIVE)).jsonObject
        assertFalse("quote" in o)
        assertFalse("extra" in o)
        assertNotNull(o["note"])
    }
}

/** A [FakeProgressStore] whose queue lookup can fail inside the finish transaction (a crash halfway). */
open class FakeProgressStoreProxy(items: List<Item>) : com.hobbies.tracker.data.ProgressStore {
    private val inner = FakeProgressStore(items)
    var failOnPick = false
    val items get() = inner.items
    val logs get() = inner.logs
    val ops get() = inner.ops
    val outbox get() = inner.outbox
    override suspend fun <T> transaction(block: suspend () -> T): T = inner.transaction(block)
    override suspend fun item(id: Long) = inner.item(id)
    override suspend fun update(item: Item) = inner.update(item)
    override suspend fun insertLog(log: LogEntry) = inner.insertLog(log)
    override suspend fun logExists(id: Long) = inner.logExists(id)
    override suspend fun deleteLog(id: Long) = inner.deleteLog(id)
    override suspend fun log(id: Long) = inner.log(id)
    override suspend fun findOp(opId: String) = inner.findOp(opId)
    override suspend fun saveOp(r: com.hobbies.tracker.data.OpRecord) = inner.saveOp(r)
    override suspend fun enqueue(e: com.hobbies.tracker.data.OutboxEntry) = inner.enqueue(e)
    override suspend fun cancelQueuedPlus(logId: Long) = inner.cancelQueuedPlus(logId)
    override suspend fun pickAndQueue(moment: Moment): List<Item> { if (failOnPick) throw IllegalStateException("injected: crash before promoting"); return inner.pickAndQueue(moment) }
}
