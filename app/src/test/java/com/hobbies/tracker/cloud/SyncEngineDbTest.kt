package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.OutboxEntry
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UndoData
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.UUID

/**
 * B04b: the phone's sync engine against the REAL database functions on an isolated test database (see [TestDb]).
 * Every test uses its own made-up user. Two "phones", the web version and Claude are simulated by separate clients.
 * The numbers in the test names are the B04b required test areas (see master-kit/reports/B04b.md §10).
 */
class SyncEngineDbTest {
    companion object {
        private val name = "hobbies_kt_" + java.util.UUID.randomUUID().toString().replace("-", "").take(12)
        lateinit var dbUrl: String

        @BeforeClass @JvmStatic fun setUp() { TestDb.require(); dbUrl = TestDb.create(name) }
        @AfterClass @JvmStatic fun tearDown() { if (TestDb.url != null) TestDb.drop(name) }
    }

    private val t0 = 1_800_000_000_000L
    private var now = t0

    class MemState : StateStore { var s = SyncState(); override fun load() = s; override fun save(s: SyncState) { this.s = s } }

    inner class Dev(val user: String, val device: String) {
        val remote = DbRemote(dbUrl, user)
        val local = MemLocalSave(clock = { now })
        val store = MemState()
        var engine = make()
        private var ids = 0
        fun make() = SyncEngine(remote, local, store, device, { now }, { "$device-${++ids}-${UUID.randomUUID()}" }, page = 3)
        /** Closing and opening the app: a new engine and new progress logic on the same save and sync state. */
        fun restart() { local.restart(); engine = make() }
        suspend fun sync(): Outcome = engine.sync(user)
        suspend fun plus(id: Long, opId: String? = null): ProgressOps.Result { now += 5_000; return local.ops.plus(id, null, opId) }
        fun item(id: Long) = local.store.items[id]
    }

    private fun newUser(): String = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl, it) }
    private fun item(id: Long, status: Status = Status.UP_NEXT, ch: Int = 10, order: Int = id.toInt()) =
        Item(id, "Title $id", MediaType.MANGA, Moment.QUICK, status, queueOrder = order, chapter = ch, totalChapters = 200, addedAt = t0)
    private fun log(id: Long, itemId: Long, at: Long = t0 + id) = LogEntry(id, itemId, Moment.QUICK, MediaType.MANGA, at, 6, 1.0, "PLUS")

    /** A phone with a library of [n] titles (title 1 is the current pick), a few sessions and a hero, synced once. */
    private suspend fun seeded(user: String, device: String = "phoneA", n: Int = 5): Dev {
        val a = Dev(user, device)
        (1L..n).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        (1L..3L).forEach { a.local.store.logs[it] = log(it, 1) }
        a.local.makeHero()
        assertEquals(Outcome.Done, a.sync())
        return a
    }

    private fun online(d: Dev, id: Long): Item? = d.remote.row("item", "$id")?.takeIf { !it.deleted }?.let { CloudRows.itemOf(it.data, id) }
    private fun onlineLogs(d: Dev) = d.remote.live("log")
    private suspend fun epoch(r: DbRemote) = r.head()["epoch"]?.let { if (it is JsonNull) null else it.jsonPrimitive.contentOrNull }

    /** The web version or Claude making a +1 the B04b way (compare-and-set with an operation id). */
    private suspend fun webPlus(r: DbRemote, id: Long, opId: String, device: String = "web"): String {
        val row = r.get("item", "$id")!!
        val d = row.data.jsonObject
        val after = JsonObject(d + ("chapter" to JsonPrimitive(d["chapter"]!!.jsonPrimitive.intOrNull!! + 1)))
        val logId = 5_000_000_000L + (opId.hashCode().toLong() and 0xffff)
        val lg = buildJsonObject { put("id", logId); put("itemId", id); put("moment", "QUICK"); put("type", "MANGA"); put("at", now); put("minutes", 6); put("units", 1.0); put("kind", "PLUS"); put("opId", opId) }
        val res = r.write(buildJsonArray {
            add(buildJsonObject { put("kind", "item"); put("id", "$id"); put("mode", "replace"); put("base_rev", row.rev); put("data", after) })
            add(buildJsonObject { put("kind", "log"); put("id", "$logId"); put("mode", "create"); put("data", lg) })
        }, true, opId, "hash-$opId", epoch(r), device)
        return res["status"]!!.jsonPrimitive.content
    }

    private suspend fun webMerge(r: DbRemote, id: Long, change: Map<String, JsonPrimitive>, device: String = "web"): String {
        val row = r.get("item", "$id")!!
        val base = row.data.jsonObject
        val res = r.write(buildJsonArray {
            add(buildJsonObject { put("kind", "item"); put("id", "$id"); put("mode", "merge"); put("base", base); put("data", JsonObject(base + change)) })
        }, false, null, null, epoch(r), device)
        return res["status"]!!.jsonPrimitive.content
    }

    private suspend fun webDelete(r: DbRemote, id: Long): String =
        r.write(buildJsonArray { add(buildJsonObject { put("kind", "item"); put("id", "$id"); put("mode", "delete") }) }, false, null, null, epoch(r), "web")["status"]!!.jsonPrimitive.content

    // ------------------------------------------------------------------------------------------------ first contact

    @Test fun b04b_30_32_33_newDeviceRecovery_heroTransfer_olderDeviceReconnects() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        assertEquals(5, a.remote.live("item").size)
        assertEquals("phoneA", a.remote.head()["heroWriter"]!!.jsonPrimitive.content)

        // An empty new phone never overwrites the populated profile: it waits for "Use my online profile".
        val b = Dev(user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        assertEquals(5, b.remote.live("item").size)
        val p = b.engine.preview { it?.toString() }
        val r = b.engine.recoverOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals(a.local.store.items.values.toSet(), b.local.store.items.values.toSet())
        assertEquals(a.local.store.logs.values.toSet(), b.local.store.logs.values.toSet())
        assertEquals("9007199254740993", b.local.heroSeed())
        assertEquals(listOf("recover"), b.local.safety)
        assertEquals("phoneB", b.remote.head()["heroWriter"]!!.jsonPrimitive.content)
        assertTrue("ids reserved above the recovered ones", b.local.reservedAbove >= 5)

        // The new phone's sessions get numbers far from the old phone's.
        b.plus(1)
        assertTrue(b.local.store.logs.keys.max() >= SyncEngine.ID_BLOCK)
        assertEquals(Outcome.Done, b.sync())

        // The old phone reconnects: it gets the new phone's progress and keeps the hero read-only.
        val heroRevBefore = a.remote.row("rpg", "hero")!!.rev
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.local.heroRO)
        assertEquals(11, a.item(1)!!.chapter)
        a.local.makeHero(gold = 999) // a reward on the old phone (can't happen with the read-only hero; even so)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(heroRevBefore, a.remote.row("rpg", "hero")!!.rev) // the old phone never writes the hero
        assertEquals("100", a.remote.row("rpg", "hero")!!.data.jsonObject["gold"]!!.jsonPrimitive.content)
        // ChatGPT P4-SAFE F02: every hero replacement on both phones ran inside the exclusive hold (the save gate).
        assertEquals(0, a.local.heroOutsideExclusive + b.local.heroOutsideExclusive)
        assertTrue(a.local.heroReplaces + b.local.heroReplaces > 0)
    }

    @Test fun b04b_31_aPhoneWithItsOwnSaveIsNeverMergedIntoAPopulatedProfile() = runBlocking {
        val user = newUser()
        seeded(user)
        val other = Dev(user, "phoneC")
        other.local.store.items[1] = item(1, Status.ACTIVE, ch = 99).copy(title = "Something else")
        other.local.store.logs[9] = log(9, 1)
        assertEquals(Outcome.Needs("reconcile"), other.sync())
        assertEquals(Outcome.Needs("reconcile"), other.sync())
        assertEquals("Title 1", online(other, 1)!!.title)
        assertEquals(10, online(other, 1)!!.chapter)
    }

    // ------------------------------------------------------------------------------------------------ offline, retries

    @Test fun b04b_13_14_15_offlineProgressSurvivesRestart_failedUploadAndLostAnswerCountOnce() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        a.remote.fail = { "before" }
        repeat(3) { a.plus(1) }
        val f = a.sync()
        assertTrue(f is Outcome.Failed && f.offline)
        assertEquals(3, a.local.store.outbox.size)
        assertEquals(10, online(a, 1)!!.chapter)

        a.restart()
        var lost = false
        a.remote.fail = { call -> if (call == "hobbies_write" && !lost) { lost = true; "after" } else null }
        assertTrue(a.sync() is Outcome.Failed) // the first +1 arrived, its answer didn't
        a.remote.fail = null
        assertEquals(Outcome.Done, a.sync())
        assertEquals(13, online(a, 1)!!.chapter)
        assertEquals(13, a.item(1)!!.chapter)
        assertEquals(0, a.local.store.outbox.size)
        assertEquals(6, onlineLogs(a).size)
        assertEquals(a.local.store.logs.values.mapNotNull { it.opId }.toSet(), onlineLogs(a).mapNotNull { (it.data as JsonObject)["opId"]?.jsonPrimitive?.contentOrNull }.toSet())
        assertTrue(a.engine.state.lastGood > 0)
    }

    @Test fun b04b_3_1_2_notificationAndTimerOperationsAreAppliedOnceAcrossRestarts() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        a.plus(1, "notif:5:1:1800000001000")
        a.restart()
        a.plus(1, "notif:5:1:1800000001000") // the same notification button again after a restart
        a.local.ops.timer(1, 25, "timer:1:1800000000000")
        a.restart()
        a.local.ops.timer(1, 25, "timer:1:1800000000000") // the timer note was still there after a crash
        assertEquals(Outcome.Done, a.sync())
        assertEquals(5, onlineLogs(a).size)
        assertEquals(11, online(a, 1)!!.chapter)
    }

    @Test fun b04b_16_signInRefusedKeepsEverything() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        a.plus(1)
        a.remote.fail = { "auth" }
        val f = a.sync()
        assertTrue(f is Outcome.Failed && f.auth)
        assertEquals(1, a.local.store.outbox.size)
        a.remote.fail = null
        assertEquals(Outcome.Done, a.sync())
        assertEquals(11, online(a, 1)!!.chapter)
    }

    // ------------------------------------------------------------------------------------------------ conflicts

    @Test fun b04b_8_concurrentIncrementsFromPhoneWebAndClaudeAllCount() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        a.plus(1) // offline, waiting
        assertEquals("applied", webPlus(a.remote, 1, "web:plus:1"))
        assertEquals("applied", webPlus(a.remote, 1, "claude:plus:1", "claude"))
        assertEquals("duplicate", webPlus(a.remote, 1, "claude:plus:1", "claude")) // Claude retried the same request
        assertEquals(Outcome.Done, a.sync())
        assertEquals(13, online(a, 1)!!.chapter)
        assertEquals(13, a.item(1)!!.chapter)
        assertEquals(6, onlineLogs(a).size)
        assertEquals(6, a.local.store.logs.size)
    }

    @Test fun b04b_5_operationIdReusedForADifferentRequestIsRefused() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        assertEquals("applied", webPlus(a.remote, 1, "claude:x"))
        val r = a.remote.write(buildJsonArray {
            add(buildJsonObject { put("kind", "item"); put("id", "1"); put("mode", "merge"); put("base", JsonObject(emptyMap())); put("data", buildJsonObject { put("chapter", 99) }) })
        }, true, "claude:x", "a different hash", epoch(a.remote), "claude")
        assertEquals("mismatch", r["status"]!!.jsonPrimitive.content)
        assertEquals(11, online(a, 1)!!.chapter)
        // The phone: a waiting operation whose id was used online for something else is dropped with a note.
        a.local.store.outbox += OutboxEntry(seq = 99, opId = "claude:x", hash = "phone hash", kind = "PLUS", itemId = 1, logId = null, param = "{}", at = now)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(11, online(a, 1)!!.chapter)
        assertTrue(a.engine.state.notes.any { "mismatch" in it })
    }

    @Test fun b04b_11_20_staleEditsKeepUnrelatedFields_incomingChangesKeepPendingProgress() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        a.plus(1)                                              // progress waiting here
        a.local.store.items[2] = a.item(2)!!.copy(note = "phone note")  // a library edit here
        assertEquals("applied", webMerge(a.remote, 1, mapOf("title" to JsonPrimitive("Renamed on the web"))))
        assertEquals("applied", webMerge(a.remote, 2, mapOf("rating" to JsonPrimitive(4))))
        // The first sync can read but not send: the title arrives, this phone's +1 stays.
        a.remote.fail = { call -> if (call == "hobbies_write") "before" else null }
        assertTrue(a.sync() is Outcome.Failed)
        assertEquals("Renamed on the web", a.item(1)!!.title)
        assertEquals(11, a.item(1)!!.chapter)
        assertEquals(4, a.item(2)!!.rating)
        assertEquals("phone note", a.item(2)!!.note)
        a.remote.fail = null
        assertEquals(Outcome.Done, a.sync())
        assertEquals("Renamed on the web", online(a, 1)!!.title)
        assertEquals(11, online(a, 1)!!.chapter)
        assertEquals(4, online(a, 2)!!.rating)
        assertEquals("phone note", online(a, 2)!!.note)
    }

    @Test fun b04b_9_10_finishAndPromotionKeepOneCurrentPickPerMoment() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        now += 60_000
        val fin = a.local.ops.finish(1)
        assertTrue(fin is ProgressOps.Result.Done)
        a.local.store.items[2] = a.item(2)!!.copy(status = Status.ACTIVE) // the phone promotes Up next
        assertEquals("applied", webMerge(a.remote, 4, mapOf("status" to JsonPrimitive("ACTIVE")))) // meanwhile on the web
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        val actives = a.remote.live("item").count { (it.data as JsonObject)["status"]!!.jsonPrimitive.content == "ACTIVE" }
        assertEquals(1, actives)
        assertEquals(Status.FINISHED, online(a, 1)!!.status)
        assertEquals(1, a.local.store.items.values.count { it.status == Status.ACTIVE })
        assertEquals(a.local.store.items.values.associate { it.id to it.status }, (1L..5L).associateWith { online(a, it)!!.status })
        // Finishing again elsewhere (Claude retry) never writes a second finish log.
        assertEquals(1, onlineLogs(a).count { (it.data as JsonObject)["kind"]!!.jsonPrimitive.content == "FINISH" })
    }

    // ------------------------------------------------------------------------------------ B17 closeout F01

    private fun actives(d: Dev) = d.remote.live("item").count { (it.data as JsonObject)["status"]!!.jsonPrimitive.content == "ACTIVE" }
    private fun finishLogs(d: Dev) = onlineLogs(d).count { (it.data as JsonObject)["kind"]!!.jsonPrimitive.content == "FINISH" }
    private suspend fun phoneFinish(d: Dev, id: Long): ProgressOps.Result.Done {
        now += 60_000
        return d.local.ops.finish(id) { true } as ProgressOps.Result.Done
    }

    @Test fun b17_f01_finishAndPromotionGoOnlineAsOneOperation_anInterruptedUploadChangesNothing() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        val fin = phoneFinish(a, 1)
        assertEquals(2L, fin.next!!.id)
        assertEquals(1, a.local.store.outbox.size) // one operation: the finish and its promotion
        // No connection: nothing online changes, neither the finish nor the promotion.
        a.remote.fail = { "before" }
        assertTrue(a.sync() is Outcome.Failed)
        assertEquals(Status.ACTIVE, online(a, 1)!!.status)
        assertEquals(Status.UP_NEXT, online(a, 2)!!.status)
        // The request arrives but its answer is lost: the retry is recognised (duplicate), nothing is applied twice.
        var lost = false
        a.remote.fail = { call -> if (call == "hobbies_write" && !lost) { lost = true; "after" } else null }
        assertTrue(a.sync() is Outcome.Failed)
        assertEquals("finish and promotion arrived together", Status.FINISHED to Status.ACTIVE, online(a, 1)!!.status to online(a, 2)!!.status)
        a.restart()
        a.remote.fail = null
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(0, a.local.store.outbox.size)
        assertEquals(1, finishLogs(a))
        assertEquals(1, actives(a))
        assertEquals(fin.after.finishedAt, online(a, 1)!!.finishedAt)
        assertEquals((1L..5L).associateWith { a.item(it)!!.status }, (1L..5L).associateWith { online(a, it)!!.status })
    }

    @Test fun b17_f01_aQueueChangedOnTheWebMeanwhile_promotesTheOnlineFirst_andThePhoneFollows() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        phoneFinish(a, 1) // offline: title 2 became the pick here
        // Meanwhile on the web: title 3 moved to the front of Up next (title 2's place changed too).
        assertEquals("applied", webMerge(a.remote, 3, mapOf("queueOrder" to JsonPrimitive(-5))))
        assertEquals("applied", webMerge(a.remote, 2, mapOf("queueOrder" to JsonPrimitive(7))))
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Status.FINISHED, online(a, 1)!!.status)
        assertEquals(Status.ACTIVE, online(a, 3)!!.status)
        assertEquals(Status.UP_NEXT, online(a, 2)!!.status)
        assertEquals(1, actives(a))
        assertEquals("the phone follows the online pick", (1L..5L).associateWith { online(a, it)!!.status }, (1L..5L).associateWith { a.item(it)!!.status })
        assertEquals(1, finishLogs(a))
    }

    @Test fun b17_f01_aPickChosenOnTheWebMeanwhile_isKept_andNothingIsPromoted() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        phoneFinish(a, 1)
        // Meanwhile on the web: title 4 became the pick (the server moved title 1 back to Up next).
        assertEquals("applied", webMerge(a.remote, 4, mapOf("status" to JsonPrimitive("ACTIVE"))))
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Status.FINISHED, online(a, 1)!!.status)
        assertEquals(Status.ACTIVE, online(a, 4)!!.status)
        assertEquals(Status.UP_NEXT, online(a, 2)!!.status)
        assertEquals(1, actives(a))
        assertEquals((1L..5L).associateWith { online(a, it)!!.status }, (1L..5L).associateWith { a.item(it)!!.status })
    }

    @Test fun b17_f01_theTitleToPromoteWasDeletedOnline_theFinishStillArrives() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        phoneFinish(a, 1)
        assertEquals("applied", webDelete(a.remote, 2))
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Status.FINISHED, online(a, 1)!!.status)
        assertEquals(1, finishLogs(a))
        assertTrue(actives(a) <= 1)
    }

    // ------------------------------------------------------------------------------------ B17 final closeout C01

    @Test fun b17_c01_thePromotedTitlePutOnHoldBeforeTheSync_staysOnHold_hereAndOnline() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        assertEquals(2L, phoneFinish(a, 1).next!!.id) // offline: title 2 became the pick
        now += 60_000
        a.local.store.items[2] = a.item(2)!!.copy(status = Status.ON_HOLD) // later, still offline: put on hold
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals("the newer decision is kept here", Status.ON_HOLD, a.item(2)!!.status)
        assertEquals("and reaches the online profile", Status.ON_HOLD, online(a, 2)!!.status)
        assertEquals(Status.FINISHED, online(a, 1)!!.status)
        assertEquals(1, finishLogs(a))
        assertEquals((1L..5L).associateWith { a.item(it)!!.status }, (1L..5L).associateWith { online(a, it)!!.status })
        assertEquals(0, a.local.store.outbox.size)
    }

    @Test fun b17_c01_thePromotedTitleFinishedBeforeTheSync_staysFinished_andItsOwnPromotionFollows() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        assertEquals(2L, phoneFinish(a, 1).next!!.id)
        val second = phoneFinish(a, 2) // offline again: the promoted title is finished too
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Status.FINISHED, a.item(2)!!.status)
        assertEquals(Status.FINISHED, online(a, 2)!!.status)
        assertEquals(second.after.finishedAt, online(a, 2)!!.finishedAt)
        assertEquals(2, finishLogs(a))
        assertEquals(1, actives(a))
        assertEquals((1L..5L).associateWith { a.item(it)!!.status }, (1L..5L).associateWith { online(a, it)!!.status })
    }

    @Test fun b04b_23_undoAfterSyncPutsBackOnlineToo_undoBeforeSyncNeverReachesIt() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        val d = a.plus(1) as ProgressOps.Result.Done
        assertEquals(Outcome.Done, a.sync())
        assertEquals(11, online(a, 1)!!.chapter)
        a.local.ops.undo(UndoData(d.before, d.logId!!, d.after))
        assertEquals(Outcome.Done, a.sync())
        assertEquals(10, online(a, 1)!!.chapter)
        assertNull(onlineLogs(a).firstOrNull { it.id == d.logId.toString() })
        // Closeout §5: the next pull brings that +1's own row back; the undone session must not come back here.
        assertNull(a.local.store.logs[d.logId])
        assertEquals(Outcome.Done, a.sync())
        assertNull(a.local.store.logs[d.logId])
        assertTrue(a.engine.state.localOnly.isEmpty())

        val e = a.plus(1) as ProgressOps.Result.Done
        a.local.ops.undo(UndoData(e.before, e.logId!!, e.after))
        assertEquals(0, a.local.store.outbox.size)
        val calls = a.remote.calls
        assertEquals(Outcome.Done, a.sync())
        assertEquals(10, online(a, 1)!!.chapter)
        assertTrue(a.remote.calls - calls <= 3) // head + one empty page (+ nothing to send)
    }

    // ------------------------------------------------------------------------------------------------ reading changes

    @Test fun b04b_17_18_partialDownloadNeverMovesTheCursorPastWhatWasSaved_pagesBySameTimeRows() = runBlocking {
        val user = newUser()
        val a = seeded(user, n = 10)
        val b = Dev(user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        assertTrue(b.engine.recoverOnline(user, b.engine.preview { null }) is SyncEngine.Choice.Done)
        // Seven changes in one statement: the same timestamp for all of them.
        DbRemote.su(dbUrl, "update public.records set data = data || '{\"note\":\"batch\"}' where user_id = '$user' and kind = 'item' and id::int between 2 and 8")
        var pulls = 0
        b.remote.fail = { call -> if (call == "select" && ++pulls == 2) "before" else null }
        assertTrue(b.sync() is Outcome.Failed)
        val cursor = b.engine.state.rev
        assertEquals(3, b.local.store.items.values.count { it.note == "batch" }) // the first page of 3 only
        assertTrue(cursor > 0)
        b.remote.fail = null
        assertEquals(Outcome.Done, b.sync())
        assertEquals(7, b.local.store.items.values.count { it.note == "batch" })
        assertTrue(b.engine.state.rev > cursor)
        assertEquals(0, b.engine.state.unreadable.size)
    }

    @Test fun b04b_rowsThatCantBeReadAreCountedAndFetchedAgain() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        a.remote.legacyUpsert("item", "77", """{"id":77,"title":"From a newer version","type":"HOLOGRAM","moment":"QUICK"}""")
        assertEquals(Outcome.Done, a.sync())
        assertEquals(listOf("item:77"), a.engine.state.unreadable)
        assertNull(a.item(77))
        a.remote.legacyUpsert("item", "77", CloudRows.item(item(77)).toString())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(emptyList<String>(), a.engine.state.unreadable)
        assertNotNull(a.item(77))
    }

    @Test fun b04b_19_deletedTitlesStayDeleted_unsentChangesAreKeptInACopy() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        a.local.store.items[3] = a.item(3)!!.copy(note = "unsent")
        assertEquals("applied", webDelete(a.remote, 3))
        assertEquals(Outcome.Done, a.sync())
        assertNull(a.item(3))
        assertTrue(a.local.copies.keys.any { it.startsWith("deleted-elsewhere-3") })
        assertTrue(a.remote.row("item", "3")!!.deleted)
        // An old app version writing it back the old way doesn't bring it back either.
        a.remote.legacyUpsert("item", "3", CloudRows.item(item(3)).toString())
        assertTrue(a.remote.row("item", "3")!!.deleted)
        assertEquals(Outcome.Done, a.sync())
        assertNull(a.item(3))
        // Deleting here goes online as a deletion (with its sessions).
        a.local.deleteItem(1)
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.remote.row("item", "1")!!.deleted)
        assertEquals(0, onlineLogs(a).size)
    }

    @Test fun b04b_7_claudesOperationIdsSurviveThePhone() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        assertEquals("applied", webPlus(a.remote, 2, "claude:log_progress:abc", "claude"))
        assertEquals(Outcome.Done, a.sync())
        val mine = a.local.store.logs.values.single { it.opId == "claude:log_progress:abc" }
        val rev = a.remote.row("log", mine.id.toString())!!.rev
        a.local.store.items[2] = a.item(2)!!.copy(note = "edit")
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(rev, a.remote.row("log", mine.id.toString())!!.rev) // never written back
        assertEquals("claude:log_progress:abc", (a.remote.row("log", mine.id.toString())!!.data as JsonObject)["opId"]!!.jsonPrimitive.content)
    }

    @Test fun b04b_unknownFieldsFromANewerVersionAreKept() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        assertEquals("applied", webMerge(a.remote, 2, mapOf("mood" to JsonPrimitive("cozy"))))
        assertEquals(Outcome.Done, a.sync())
        a.plus(2)
        a.local.store.items[2] = a.item(2)!!.copy(note = "phone")
        assertEquals(Outcome.Done, a.sync())
        val o = a.remote.row("item", "2")!!.data as JsonObject
        assertEquals("cozy", o["mood"]!!.jsonPrimitive.content)
        assertEquals("phone", o["note"]!!.jsonPrimitive.content)
        assertEquals(11, o["chapter"]!!.jsonPrimitive.intOrNull)
    }

    @Test fun b04b_settingsMergeFieldByField() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        val base = a.remote.row("prefs", "main")!!.data as JsonObject
        a.remote.write(buildJsonArray { add(buildJsonObject { put("kind", "prefs"); put("id", "main"); put("mode", "merge"); put("base", base); put("data", JsonObject(base + ("dailyGoal" to JsonPrimitive(5)))) }) }, false, null, null, epoch(a.remote), "web")
        a.local.prefsObj = JsonObject(a.local.prefsObj + ("bedtimeHour" to JsonPrimitive(23)))
        assertEquals(Outcome.Done, a.sync())
        val o = a.remote.row("prefs", "main")!!.data as JsonObject
        assertEquals(5, o["dailyGoal"]!!.jsonPrimitive.intOrNull)
        assertEquals(23, o["bedtimeHour"]!!.jsonPrimitive.intOrNull)
        assertEquals(5, a.local.prefsObj["dailyGoal"]!!.jsonPrimitive.intOrNull)
    }

    /** B12/B13 closeout: two phones of one profile, the second recovered from it (so both start from the same save). */
    private suspend fun twoPhones(user: String): Pair<Dev, Dev> {
        val a = seeded(user)
        val b = Dev(user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        assertTrue(b.engine.recoverOnline(user, b.engine.preview { it?.toString() }) is SyncEngine.Choice.Done)
        assertEquals(Outcome.Done, a.sync())
        return a to b
    }

    @Test fun b12_closeout_appearanceChangesOnTwoPhonesBothStay() = runBlocking {
        val (a, b) = twoPhones(newUser())
        val itemsBefore = a.local.store.items.values.toSet()
        a.local.ui = a.local.ui.copy(density = "COMPACT")
        b.local.ui = b.local.ui.copy(accent = "ROSE", textSize = "LARGER")
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, b.sync())
        assertEquals(Outcome.Done, a.sync())
        for (d in listOf(a, b)) {
            assertEquals(listOf("COMPACT", "ROSE", "LARGER"), listOf(d.local.ui.density, d.local.ui.accent, d.local.ui.textSize))
            assertEquals(2, d.local.prefsObj["dailyGoal"]!!.jsonPrimitive.intOrNull) // unrelated setting unchanged
        }
        assertEquals(itemsBefore, a.local.store.items.values.toSet()) // titles untouched
        assertEquals(itemsBefore, b.local.store.items.values.toSet())
    }

    // ------------------------------------------------------------------ P4-03 closeout F03 (settings consistency)

    @Test fun p403_f03_aPartialOlderClientUpdateNeverResetsTheKoboChoice_andThePhoneEstablishesItAgain() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        a.local.ui = a.local.ui.copy(kobo = true)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(JsonPrimitive(true), (a.remote.row("prefs", "main")!!.data as JsonObject)["ui.momentOn.KOBO"])
        // An older client rewrites the settings row without the field (it doesn't know it), changing the daily goal.
        val row = a.remote.get("prefs", "main")!!
        val older = JsonObject((row.data as JsonObject) - "ui.momentOn.KOBO" + ("dailyGoal" to JsonPrimitive(3)))
        val res = a.remote.write(buildJsonArray { add(buildJsonObject { put("kind", "prefs"); put("id", "main"); put("mode", "replace"); put("base_rev", row.rev); put("data", older) }) },
            false, null, null, epoch(a.remote), "olderPhone")
        assertEquals("applied", res["status"]!!.jsonPrimitive.content)
        assertEquals(Outcome.Done, a.sync())
        assertTrue("the explicit choice stays on the phone", a.local.ui.kobo)
        assertEquals("the older client's own change arrives", 3, a.local.prefsObj["dailyGoal"]!!.jsonPrimitive.intOrNull)
        assertEquals(Outcome.Done, a.sync())
        assertEquals("the phone sends its choice back: web and Claude agree again", JsonPrimitive(true),
            (a.remote.row("prefs", "main")!!.data as JsonObject)["ui.momentOn.KOBO"])
    }

    /**
     * P4-03 closeout F06 (pending outbox): a finish queued offline while Kobo was on, then Kobo switched off before the
     * sync. The finish arrives once, without its promotion: online never gets a Kobo pick, the phone keeps its archive.
     */
    @Test fun p403_f06_aQueuedFinishSentAfterKoboWentOff_promotesNothingOnline() = runBlocking {
        val user = newUser()
        val a = Dev(user, "phoneA")
        a.local.ui = a.local.ui.copy(kobo = true)
        fun book(id: Long, st: Status) = Item(id, "Book $id", MediaType.EBOOK, Moment.KOBO, st, queueOrder = id.toInt(), percent = 50, addedAt = t0, startedAt = if (st == Status.ACTIVE) t0 else null)
        a.local.store.items[1] = book(1, Status.ACTIVE); a.local.store.items[2] = book(2, Status.UP_NEXT); a.local.store.items[3] = book(3, Status.UP_NEXT)
        a.local.makeHero()
        assertEquals(Outcome.Done, a.sync())
        val fin = phoneFinish(a, 1) // offline, Kobo on: title 2 became the pick here, the finish waits in the outbox
        assertEquals(2L, fin.next!!.id)
        // Kobo switched off before the sync: the phone archives the pick and Up next (MomentSwitch, as the coordinator does).
        a.local.ui = a.local.ui.copy(kobo = false)
        com.hobbies.tracker.data.MomentSwitch.reconcile(a.local.store.items.values.toList(), setOf(Moment.KOBO)).forEach { a.local.store.items[it.id] = it }
        assertEquals(com.hobbies.tracker.data.Shelf.ARCHIVED_PICK, a.item(2)!!.shelf)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Status.FINISHED, online(a, 1)!!.status)
        assertEquals(1, finishLogs(a))
        assertEquals("no Kobo pick online", 0, (1L..3L).count { online(a, it)!!.status == Status.ACTIVE })
        assertEquals("the phone keeps its archive", com.hobbies.tracker.data.Shelf.ARCHIVED_PICK, a.item(2)!!.shelf)
        assertEquals((1L..3L).associateWith { a.item(it)!!.status to a.item(it)!!.shelf.orEmpty() }, (1L..3L).associateWith { online(a, it)!!.status to online(a, it)!!.shelf.orEmpty() })
        assertEquals(0, a.local.store.outbox.size)
    }

    /**
     * P4-03 final F06-R: Kobo is switched off WHILE the queued finish (planned with its promotion while Kobo was still on)
     * is on its way. The switch wins: when the answer is saved (under the lock the switch is written under), the pick
     * online made is archived again, and the same sync takes that archive online. No Kobo pick stays anywhere.
     */
    @Test fun p403_f06r_koboSwitchedOffWhileTheFinishIsOnItsWay_switchWinsInTheSameSync() = runBlocking {
        val user = newUser()
        val a = Dev(user, "phoneA")
        a.local.ui = a.local.ui.copy(kobo = true)
        fun book(id: Long, st: Status) = Item(id, "Book $id", MediaType.EBOOK, Moment.KOBO, st, queueOrder = id.toInt(), percent = 50, addedAt = t0, startedAt = if (st == Status.ACTIVE) t0 else null)
        a.local.store.items[1] = book(1, Status.ACTIVE); a.local.store.items[2] = book(2, Status.UP_NEXT); a.local.store.items[3] = book(3, Status.UP_NEXT)
        a.local.makeHero()
        assertEquals(Outcome.Done, a.sync())
        val fin = phoneFinish(a, 1)
        assertEquals(2L, fin.next!!.id)
        var toggled = false
        a.remote.fail = { call ->
            if (call == "hobbies_write" && !toggled) {
                // The toggle lands after the finish was planned (Kobo on) and before its request reaches the server.
                toggled = true
                a.local.ui = a.local.ui.copy(kobo = false)
                com.hobbies.tracker.data.MomentSwitch.reconcile(a.local.store.items.values.toList(), setOf(Moment.KOBO)).forEach { a.local.store.items[it.id] = it }
            }
            null
        }
        assertEquals(Outcome.Done, a.sync())
        a.remote.fail = null
        assertTrue("the toggle really landed mid-send", toggled)
        assertEquals(Status.FINISHED, online(a, 1)!!.status)
        assertEquals(1, finishLogs(a))
        assertEquals("no Kobo pick online after the same sync", 0, (1L..3L).count { online(a, it)!!.status == Status.ACTIVE })
        assertEquals("no Kobo pick on the phone", 0, (1L..3L).count { a.item(it)!!.status == Status.ACTIVE })
        assertEquals(com.hobbies.tracker.data.Shelf.ARCHIVED_PICK, a.item(2)!!.shelf)
        assertEquals(Outcome.Done, a.sync())
        assertEquals((1L..3L).associateWith { a.item(it)!!.status to a.item(it)!!.shelf.orEmpty() }, (1L..3L).associateWith { online(a, it)!!.status to online(a, it)!!.shelf.orEmpty() })
        assertEquals(0, a.local.store.outbox.size)
    }

    @Test fun p403_f03_aCompleteProfileFromBeforeP403MeansKoboOff_asOnTheWebAndInClaude() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        // The online settings row from before P4-03: no Kobo field at all.
        val row = a.remote.get("prefs", "main")!!
        val legacy = JsonObject((row.data as JsonObject) - "ui.momentOn.KOBO")
        a.remote.write(buildJsonArray { add(buildJsonObject { put("kind", "prefs"); put("id", "main"); put("mode", "replace"); put("base_rev", row.rev); put("data", legacy) }) },
            false, null, null, epoch(a.remote), "olderPhone")
        // A phone that had Kobo on replaces its whole save with that profile ("Use my online profile").
        val b = Dev(user, "phoneB")
        b.local.ui = b.local.ui.copy(kobo = true)
        assertEquals(Outcome.Needs("recovery"), b.sync())
        assertTrue(b.engine.recoverOnline(user, b.engine.preview { null }) is SyncEngine.Choice.Done)
        assertFalse("complete legacy profile: Kobo off (D100), like the web and Claude", b.local.ui.kobo)
        // A complete profile WITH the field keeps it exactly.
        a.local.ui = a.local.ui.copy(kobo = true); assertEquals(Outcome.Done, a.sync())
        val c = Dev(user, "phoneC")
        assertEquals(Outcome.Needs("recovery"), c.sync())
        assertTrue(c.engine.recoverOnline(user, c.engine.preview { null }) is SyncEngine.Choice.Done)
        assertTrue(c.local.ui.kobo)
    }

    @Test fun b13_closeout_appearanceAndHomeOrderOnTwoPhonesBothStay_andAResetToDefaultTravels() = runBlocking {
        val (a, b) = twoPhones(newUser())
        a.local.ui = a.local.ui.copy(density = "LARGE", hidden = listOf("KOBO"))
        b.local.ui = b.local.ui.copy(homeOrder = "PINNED", momentOrder = listOf("BEDTIME", "CAR", "QUICK", "KOBO", "DECK", "BIG_SCREEN"), hidden = listOf("DECK"))
        assertEquals(Outcome.Done, a.sync()); assertEquals(Outcome.Done, b.sync()); assertEquals(Outcome.Done, a.sync())
        for (d in listOf(a, b)) {
            assertEquals("LARGE", d.local.ui.density)
            assertEquals("PINNED", d.local.ui.homeOrder)
            assertEquals("BEDTIME", d.local.ui.moments.first().name)
            assertEquals(setOf("KOBO", "DECK"), d.local.ui.hidden.toSet()) // hidden per moment: both kept
        }
        // Back to the defaults on one phone while the other changes something else: both arrive.
        a.local.ui = a.local.ui.copy(density = "NORMAL", hidden = listOf("DECK"))
        b.local.ui = b.local.ui.copy(accent = "MOON")
        assertEquals(Outcome.Done, a.sync()); assertEquals(Outcome.Done, b.sync()); assertEquals(Outcome.Done, a.sync())
        for (d in listOf(a, b)) {
            assertEquals(listOf("NORMAL", "MOON"), listOf(d.local.ui.density, d.local.ui.accent))
            assertEquals(listOf("DECK"), d.local.ui.hidden)
        }
        // Online: one field per choice, no nested object.
        val o = a.remote.row("prefs", "main")!!.data as JsonObject
        assertNull(o["ui"])
        assertEquals("NORMAL", o["ui.density"]!!.jsonPrimitive.content)
    }

    @Test fun b12_closeout_anOlderClientChangingAnotherSettingKeepsTheLook() = runBlocking {
        val (a, _) = twoPhones(newUser())
        a.local.ui = a.local.ui.copy(accent = "TEAL")
        assertEquals(Outcome.Done, a.sync())
        // The web or an older phone only knows its own fields: a field merge without any "ui." field.
        val base = a.remote.row("prefs", "main")!!.data as JsonObject
        val old = JsonObject(base.filterKeys { !it.startsWith("ui") })
        a.remote.write(buildJsonArray { add(buildJsonObject { put("kind", "prefs"); put("id", "main"); put("mode", "merge"); put("base", old); put("data", JsonObject(old + ("dailyGoal" to JsonPrimitive(4)))) }) }, false, null, null, epoch(a.remote), "web")
        assertEquals(Outcome.Done, a.sync())
        assertEquals("TEAL", a.local.ui.accent)
        assertEquals(4, a.local.prefsObj["dailyGoal"]!!.jsonPrimitive.intOrNull)
        assertEquals("TEAL", (a.remote.row("prefs", "main")!!.data as JsonObject)["ui.accent"]!!.jsonPrimitive.content)
    }

    // ------------------------------------------------------------------------------------------------ the hero

    @Test fun b04b_6_heroIsWrittenOnlyByItsPhone_webAndClaudeAreRefused_seedKeptExactly() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        val before = a.remote.row("rpg", "hero")!!
        val r = a.remote.write(buildJsonArray { add(buildJsonObject { put("kind", "rpg"); put("id", "hero"); put("mode", "replace"); put("base_rev", before.rev); put("data", buildJsonObject { put("heroClass", "MAGE"); put("gold", 99999) }) }) }, true, null, null, epoch(a.remote), "web")
        assertEquals("not_writer", r["status"]!!.jsonPrimitive.content)
        a.remote.legacyUpsert("rpg", "hero", """{"heroClass":"MAGE","gold":99999}""", by = "web") // an old web version
        assertEquals(before.data.toString(), a.remote.row("rpg", "hero")!!.data.toString())
        assertTrue(a.remote.row("rpg", "hero")!!.data.toString().contains("9007199254740993"))
        a.local.makeHero(gold = 150)
        assertEquals(Outcome.Done, a.sync())
        assertEquals("150", (a.remote.row("rpg", "hero")!!.data as JsonObject)["gold"]!!.jsonPrimitive.content)
        assertEquals("9007199254740993", (a.remote.row("rpg", "hero")!!.data as JsonObject)["seed"]!!.jsonPrimitive.content)
    }

    // ------------------------------------------------------------------------------------------------ restore → replace

    @Test fun b04b_27_28_29_replaceOnlineAfterRestore_interruptedThenFinished_operationsAcrossTheBoundary() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        val b = Dev(user, "phoneB")
        b.sync(); b.engine.recoverOnline(user, b.engine.preview { null })
        b.plus(2); assertEquals(Outcome.Done, b.sync())

        // Phone A restores an older backup: 3 titles, chapter 5 on title 1. Syncing is paused until A chooses.
        a.local.replaceAll(listOf(item(1, Status.ACTIVE, ch = 5), item(2), item(3)), listOf(log(1, 1)))
        a.plus(1)                           // made after the restore, before the choice: part of the uploaded save
        val p = a.engine.preview { null }
        var commits = 0
        a.remote.fail = { call -> if (call == "hobbies_restore_commit" && ++commits == 1) "after" else null }
        val first = a.engine.replaceOnline(user, p)
        assertTrue(first.toString(), first is SyncEngine.Choice.Failed)
        assertNotNull(a.engine.state.pendingReplace)
        assertEquals(Outcome.Needs("replace"), a.sync())
        a.plus(1)                           // after the snapshot: must still be sent, exactly once
        val again = a.engine.replaceOnline(user, p)
        assertTrue(again.toString(), again is SyncEngine.Choice.Done)
        assertTrue(a.local.copies.keys.any { it.startsWith("online-profile-before-replace") })
        assertEquals(setOf("1", "2", "3"), a.remote.live("item").map { it.id }.toSet())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(7, online(a, 1)!!.chapter)
        assertEquals(7, a.item(1)!!.chapter)
        assertEquals(a.local.store.logs.keys.map { it.toString() }.toSet(), onlineLogs(a).map { it.id }.toSet())
        // The archive kept the profile from before.
        val archived = java.sql.DriverManager.getConnection(dbUrl).use { c -> c.createStatement().use { s -> s.executeQuery("select count(*) from public.records_archive where user_id = '$user'").use { it.next(); it.getInt(1) } } }
        assertTrue(archived >= 5)
        // The other phone never sends its old save into the replaced profile.
        b.plus(1)
        assertEquals(Outcome.Needs("epoch"), b.sync())
        assertEquals(7, online(a, 1)!!.chapter)
    }

    @Test fun closeout7_theCopyOfTheReplacedProfileIsExactAndCanBePutBack() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        webMerge(a.remote, 2, mapOf("note" to JsonPrimitive("made on the web")))
        assertEquals(Outcome.Done, a.sync())
        val beforeRows = a.remote.live("item").associate { it.id to it.data.toString() } + a.remote.live("log").associate { "log" + it.id to it.data.toString() }
        val heroBefore = a.remote.row("rpg", "hero")!!.data.toString()
        // This phone restores an older save and replaces the profile with it.
        a.local.replaceAll(listOf(item(1, Status.ACTIVE, ch = 2)), emptyList())
        assertTrue(a.engine.replaceOnline(user, a.engine.preview { null }) is SyncEngine.Choice.Done)
        assertEquals(1, a.remote.live("item").size)
        // The recovery copy is the previewed profile, row for row.
        val copy = CloudRows.json.parseToJsonElement(a.local.copies.entries.single { it.key.startsWith("online-profile-before-replace") }.value) as kotlinx.serialization.json.JsonArray
        val live = copy.map { it.jsonObject }.filter { it["deleted"]!!.jsonPrimitive.content == "false" && it["kind"]!!.jsonPrimitive.content in setOf("item", "log", "prefs", "rpg") }
        assertEquals(beforeRows, live.filter { it["kind"]!!.jsonPrimitive.content == "item" }.associate { it["id"]!!.jsonPrimitive.content to it["data"].toString() } +
            live.filter { it["kind"]!!.jsonPrimitive.content == "log" }.associate { "log" + it["id"]!!.jsonPrimitive.content to it["data"].toString() })
        // Recovery procedure: stage the copy's live rows and commit them. The old profile is back exactly (hero seed too).
        val rows = buildJsonArray { live.forEach { r -> add(buildJsonObject { put("kind", r["kind"]!!); put("id", r["id"]!!); put("data", r["data"]!!) }) } }
        assertEquals("staged", a.remote.stage("recover-1", rows)["status"]!!.jsonPrimitive.content)
        val head = a.remote.head()
        val res = a.remote.commit("recover-1", head["rev"]!!.jsonPrimitive.content.toLong(), live.size, "epoch-recovered", "phoneA")
        assertEquals("replaced", res["status"]!!.jsonPrimitive.content)
        assertEquals(beforeRows, a.remote.live("item").associate { it.id to it.data.toString() } + a.remote.live("log").associate { "log" + it.id to it.data.toString() })
        assertEquals(heroBefore, a.remote.row("rpg", "hero")!!.data.toString())
        assertTrue(heroBefore.contains("9007199254740993"))
        // Retrying the same recovery creates no second profile history.
        val again = a.remote.commit("recover-1", head["rev"]!!.jsonPrimitive.content.toLong(), live.size, "epoch-recovered", "phoneA")
        assertEquals("duplicate", again["status"]!!.jsonPrimitive.content)
        assertEquals("epoch-recovered", epoch(a.remote))
    }

    @Test fun closeout7_aChangeBetweenPreviewAndCopyReplacesNothing() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        a.local.replaceAll(listOf(item(1, Status.ACTIVE, ch = 1)), emptyList())
        val p = a.engine.preview { null }
        assertEquals("applied", webPlus(a.remote, 3, "web:between"))
        assertTrue(a.engine.replaceOnline(user, p) is SyncEngine.Choice.Changed)
        assertTrue(a.local.copies.keys.none { it.startsWith("online-profile-before-replace") })
        assertEquals(5, a.remote.live("item").size)
    }

    @Test fun closeout5_d38_aStaleOfflineCorrectionSetsProgressOnly_newerActivityAndEditsStay() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        // Offline on the phone: a typed correction to chapter 40 (made first, sent last).
        now += 5_000
        assertTrue(a.local.ops.set(a.item(1)!!.copy(chapter = 40)))
        // Meanwhile online: the web renames the title and logs a +1 (its own session).
        assertEquals("applied", webMerge(a.remote, 1, mapOf("title" to JsonPrimitive("Renamed on the web"))))
        assertEquals("applied", webPlus(a.remote, 1, "web:newer"))
        val webSessions = onlineLogs(a).map { it.id }.toSet()
        assertEquals(Outcome.Done, a.sync())
        // D38: the correction arrived last, so its progress wins; nothing else of the newer activity is removed.
        assertEquals(40, online(a, 1)!!.chapter)
        assertEquals("Renamed on the web", online(a, 1)!!.title)
        assertTrue(onlineLogs(a).map { it.id }.toSet().containsAll(webSessions))
        assertEquals(40, a.item(1)!!.chapter)
        assertEquals("Renamed on the web", a.item(1)!!.title)
        assertEquals(0, a.local.store.outbox.size)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(40, online(a, 1)!!.chapter)
    }

    @Test fun b04b_28_replaceIsRefusedWhenTheProfileChangedAfterThePreview() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        a.local.replaceAll(listOf(item(1, Status.ACTIVE, ch = 1)), emptyList())
        val p = a.engine.preview { null }
        assertEquals("applied", webPlus(a.remote, 2, "web:late"))
        val r = a.engine.replaceOnline(user, p)
        assertTrue(r is SyncEngine.Choice.Changed)
        assertEquals(5, a.remote.live("item").size)
        assertNull(a.engine.state.pendingReplace)
    }

    // ------------------------------------------------------------------------------------------------ upgrade, isolation

    @Test fun b04b_34_upgradeFromTheOldSyncWritesNothingThatDidntChange() = runBlocking {
        val user = newUser()
        val r = DbRemote(dbUrl, user)
        val items = (1L..4L).map { item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        items.forEach { r.legacyUpsert("item", it.id.toString(), CloudRows.item(it).toString(), by = "phone") }
        val a = Dev(user, "phoneA")
        items.forEach { a.local.store.items[it.id] = it }
        a.local.store.items[2] = items[1].copy(note = "changed before the update") // not sent yet by the old app
        // What the old app remembered (fingerprints of what it last sent).
        a.store.s = SyncState(userId = user, cursor = "2026-11-30T10:00:00Z", hashes = items.associate { "item:${it.id}" to CloudRows.fingerprint(CloudRows.item(it)) })
        a.engine = a.make()
        val revs = r.live("item").associate { it.id to it.rev }
        assertEquals(Outcome.Done, a.sync())
        val after = r.live("item").associate { it.id to it.rev }
        assertEquals(revs["1"], after["1"]); assertEquals(revs["3"], after["3"]); assertEquals(revs["4"], after["4"])
        assertEquals("changed before the update", online(a, 2)!!.note)
        assertEquals(2, a.engine.state.version)
    }

    @Test fun b04b_35_accountsAreIsolated() = runBlocking {
        val a = seeded(newUser())
        val other = Dev(newUser(), "phoneX")
        assertEquals(Outcome.Done, other.sync())
        assertEquals(0, other.local.store.items.size)
        assertEquals(0, other.remote.live("item").size)
        assertEquals(5, a.remote.live("item").size)
    }

    /** D44 (revised): the deleted-number case of build 127 (progress was sent without its session) now pauses instead. */
    private suspend fun deletedNumberCase(): Dev {
        val user = newUser()
        val a = seeded(user)
        // Session 3 is deleted online (e.g. undone on the web); a fresh install then hands out number 3 again.
        a.remote.write(buildJsonArray { add(buildJsonObject { put("kind", "log"); put("id", "3"); put("mode", "delete") }) }, false, null, null, epoch(a.remote), "web")
        assertEquals(Outcome.Done, a.sync())
        assertNull(a.local.store.logs[3])
        // Since P4-06 the phone numbers above every session number it has seen online, so the reuse needs a phone that
        // doesn't know the tombstone (an app version before P4-06, or a fresh install): the D44 safety net still holds.
        a.local.store.forgetFloor()
        val d = a.plus(1) as ProgressOps.Result.Done
        assertEquals(3L, d.logId)
        assertEquals(Outcome.Needs("reconcile"), a.sync())
        // Nothing is half-applied: no progress without its session, and the deleted session isn't brought back by itself.
        assertEquals(10, online(a, 1)!!.chapter)
        assertTrue(a.remote.row("log", "3")!!.deleted)
        // Nothing here is lost: progress, session (same id, so its reward ids stay) and the waiting operation.
        assertEquals(11, a.item(1)!!.chapter)
        assertNotNull(a.local.store.logs[3])
        assertEquals(1, a.local.store.outbox.size)
        assertTrue(a.engine.state.localOnly.isEmpty())
        assertTrue(a.engine.state.notes.last().contains("waits for your choice"))
        // Syncing again changes nothing until you choose.
        assertEquals(Outcome.Needs("reconcile"), a.sync())
        assertEquals(10, online(a, 1)!!.chapter)
        return a
    }

    @Test fun d44_aNewSessionWithTheNumberOfADeletedOne_pauses_thenReplaceOnlineKeepsProgressAndSessionTogether() = runBlocking {
        val a = deletedNumberCase()
        val r = a.engine.replaceOnline(a.user, a.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals(11, online(a, 1)!!.chapter)
        assertEquals(false, a.remote.row("log", "3")!!.deleted)  // your explicit choice; the old profile is archived
        assertEquals(0, a.local.store.outbox.size)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(11, online(a, 1)!!.chapter)                // counted once
        assertEquals(11, a.item(1)!!.chapter)
    }

    @Test fun d44_aNewSessionWithTheNumberOfADeletedOne_useOnlineKeepsItInTheBackupFirst() = runBlocking {
        val a = deletedNumberCase()
        val r = a.engine.recoverOnline(a.user, a.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals(listOf("recover"), a.local.safety)        // D45: a checked backup of this phone came first
        assertEquals(10, a.item(1)!!.chapter)
        assertNull(a.local.store.logs[3])
        assertEquals(0, a.local.store.outbox.size)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(10, online(a, 1)!!.chapter)
    }

    @Test fun d44_aSessionNumberUsedOnlineByADifferentSession_pausesWithoutOverwritingEither() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        // The web version made session 4 on title 2 (another device); this phone, offline, also made session 4 with a +1.
        val webLog = buildJsonObject { put("id", 4); put("itemId", 2); put("moment", "QUICK"); put("type", "MANGA"); put("at", now); put("minutes", 6); put("units", 1.0); put("kind", "PLUS") }
        a.remote.write(buildJsonArray { add(buildJsonObject { put("kind", "log"); put("id", "4"); put("mode", "create"); put("data", webLog) }) }, false, null, null, epoch(a.remote), "web")
        val d = a.local.ops.let { now += 5_000; it.plus(1, null, null) } as ProgressOps.Result.Done
        assertEquals(4L, d.logId)
        assertEquals(Outcome.Needs("reconcile"), a.sync())
        assertEquals(10, online(a, 1)!!.chapter)                            // nothing half-applied
        assertEquals("2", (a.remote.row("log", "4")!!.data as JsonObject)["itemId"]!!.jsonPrimitive.content) // web's kept
        assertEquals(1L, a.local.store.logs[4]!!.itemId)                    // this phone's kept, still pointing at its title
        assertEquals(11, a.item(1)!!.chapter)
        assertEquals(1, a.local.store.outbox.size)
    }

    @Test fun d44_sameIdFromTwoDevicesNeverOverwritesEitherTitle_andSessionsKeepTheirTitle() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        // A title made on the web with an id this phone also used for a new, unsent title (with a session of its own).
        a.remote.write(buildJsonArray { add(buildJsonObject { put("kind", "item"); put("id", "40"); put("mode", "create"); put("data", CloudRows.item(item(40).copy(title = "Web title"))) }) }, false, null, null, epoch(a.remote), "web")
        a.local.store.items[40] = item(40).copy(title = "Phone title")
        a.local.store.logs[41] = log(41, 40)
        assertEquals(Outcome.Needs("reconcile"), a.sync())
        assertEquals("Web title", online(a, 40)!!.title)
        assertEquals("Phone title", a.item(40)!!.title)
        // The phone's session was never sent: online, nothing points from a session of "Phone title" to "Web title".
        assertNull(a.remote.row("log", "41"))
        assertEquals(40L, a.local.store.logs[41]!!.itemId)
    }

    @Test fun closeout6_aLateHeroWriteFromTheOldOwnerIsRefused_andItsUnsentHeroIsKeptInACopy() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        assertEquals(Outcome.Done, a.sync())               // learns its ownership generation from the profile
        assertNotNull(a.engine.state.heroGen)
        val b = Dev(user, "phoneB")
        b.sync(); assertTrue(b.engine.recoverOnline(user, b.engine.preview { null }) is SyncEngine.Choice.Done)
        b.local.makeHero(gold = 777); assertEquals(Outcome.Done, b.sync())
        // Phone A still believes it owns the hero (it hasn't heard of the transfer) and sends a change with its old generation.
        a.local.makeHero(gold = 5)
        val w = buildJsonObject { put("kind", "rpg"); put("id", "hero"); put("mode", "replace"); put("base_rev", a.remote.row("rpg", "hero")!!.rev); put("data", a.local.heroCloud()!!) }
        assertEquals("not_writer", a.remote.write(buildJsonArray { add(w) }, true, null, null, epoch(a.remote), "phoneA", heroGen = a.engine.state.heroGen)["status"]!!.jsonPrimitive.content)
        // Its next sync learns the transfer: A only shows the hero now, B's hero is the one that counts, A's change is kept.
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.engine.state.heroElsewhere)
        assertTrue(a.local.heroRO)
        assertEquals("777", (a.remote.row("rpg", "hero")!!.data as JsonObject)["gold"]!!.jsonPrimitive.content)
        assertTrue(a.local.copies.keys.any { it.startsWith("hero-not-sent-") })
        assertTrue(a.local.copies.values.any { "\"gold\":5" in it })
        // ChatGPT P4-SAFE F02: the hero was replaced (heroLost), and only ever inside the exclusive hold (the save gate).
        assertTrue(a.local.heroReplaces > 0)
        assertEquals(0, a.local.heroOutsideExclusive)
    }

    // ------------------------------------------------------------------------------------------------ B19 final closeout

    /**
     * B19 final closeout (B04b read-back mismatch, CI run 47154917261, "rpg:hero" after "Replace my online profile"):
     * a hero with every kind of value the real one can hold (64-bit seed, hundreds of claimed ids, long and exponent
     * doubles, negative zero, unicode, empty lists and objects, nulls) goes through the real database and reads back
     * identical, for the replacement and for "Use my online profile". The check stays strict.
     */
    @Test fun b19_heroWithEveryKindOfValueReadsBackIdentical() = runBlocking {
        val user = newUser()
        val a = seeded(user)
        val claimed = (1..300).joinToString(",") { "\"quest:$it:${1_796_317_609_695L + it}\"" }
        a.local.hero = CloudRows.json.parseToJsonElement("""{"heroClass":"MONK","name":"Mönk 🧘 \"Zen\"","seed":9007199254740993,"gold":4518,
            "xp":0.30000000000000004,"rate":1.0E-7,"big":1.7976931348623157E308,"neg":-0.0,"half":12.50,"flag":true,"none":null,
            "claimed":[$claimed],"stable":{"zones":[{"from":0,"zone":"Europe/Brussels"}],"empty":{},"list":[]},"log":[{"at":1796317609695,"text":"A\u0001B\nC"}]}""") as JsonObject
        // A restore makes the phone choose; it replaces the online profile with this hero.
        a.local.replaceAll(listOf(item(1, Status.ACTIVE)), emptyList())
        val r = a.engine.replaceOnline(user, a.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertTrue(CloudRows.same(a.local.heroCloud()!!, a.remote.row("rpg", "hero")!!.data))
        assertTrue("no mismatch copy kept", a.local.copies.keys.none { it.startsWith("replace-check-") })
        // Another phone takes the online profile: the same hero arrives there.
        val b = Dev(user, "phoneB")
        b.sync()
        val rb = b.engine.recoverOnline(user, b.engine.preview { null })
        assertTrue(rb.toString(), rb is SyncEngine.Choice.Done)
    }

    /** The diagnostics name the differing fields (never values) and keep both versions on the phone. */
    @Test fun b19_readBackMismatchNamesTheFields() {
        val sent = CloudRows.json.parseToJsonElement("""{"gold":10,"claimed":["a","b","c"],"summary":{"hp":5,"level":2},"seed":9007199254740993}""")
        val online = CloudRows.json.parseToJsonElement("""{"gold":12,"claimed":["a","b","c","d"],"summary":{"hp":5,"level":3},"seed":9007199254740993}""")
        assertEquals(listOf("claimed (3 vs 4 entries)", "gold (number vs number)", "summary.level (number vs number)"), CloudRows.diffPaths(sent, online))
        assertTrue(CloudRows.diffPaths(sent, sent).isEmpty())
        // Formatting only (12.50 vs 12.5, key order) is not a difference.
        assertTrue(CloudRows.diffPaths(CloudRows.json.parseToJsonElement("""{"a":12.50,"b":1}"""), CloudRows.json.parseToJsonElement("""{"b":1,"a":12.5}""")).isEmpty())
        // Test builds may show the values.
        assertEquals("gold: 10 vs 12", CloudRows.diffPaths(sent, online, values = true)[1])
    }
}
