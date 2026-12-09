package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.UUID

/**
 * P4-06 closeout (external review 7.8, corrections 2 and 3), on the isolated test database:
 * - an online deletion the phone never knew, on the number of a title made here and never sent, pauses syncing (D44)
 *   and keeps the title, its sessions and its waiting operations exactly;
 * - a row that is set aside (it can't be read as a title or session of its own) is never changed online by this phone:
 *   not by a pull, an operation, an edit, a deletion, an answer, a recovery, a demotion or a profile replacement;
 * - a valid session whose title is set aside (or not here yet) is never deleted online.
 */
class P406CloseoutTest {
    companion object {
        private val name = "hobbies_p406c_" + UUID.randomUUID().toString().replace("-", "").take(12)
        lateinit var dbUrl: String
        @BeforeClass @JvmStatic fun setUp() { TestDb.require(); dbUrl = TestDb.create(name) }
        @AfterClass @JvmStatic fun tearDown() { if (TestDb.url != null) TestDb.drop(name) }
    }

    private val t0 = 1_800_000_000_000L
    private var now = t0

    class MemState(var s: SyncState = SyncState()) : StateStore { override fun load() = s; override fun save(s: SyncState) { this.s = s } }

    inner class Dev(val user: String, val device: String, val local: MemLocalSave = MemLocalSave(clock = { now }), val store: MemState = MemState()) {
        val remote = DbRemote(dbUrl, user)
        private var n = 0
        val engine = SyncEngine(remote, local, store, device, { now }, { "$device-${++n}-${UUID.randomUUID()}" }, page = 3)
        suspend fun sync(): Outcome = engine.sync(user)
    }

    private fun newUser(): String = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl, it) }
    private fun item(id: Long, status: Status = Status.UP_NEXT, moment: Moment = Moment.QUICK) =
        Item(id, "Title $id", MediaType.MANGA, moment, status, queueOrder = id.toInt(), chapter = 10, totalChapters = 200, addedAt = t0)

    private suspend fun seeded(user: String): Dev {
        val a = Dev(user, "phoneA")
        (1L..3L).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = LogEntry(1, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS")
        assertEquals(Outcome.Done, a.sync())
        return a
    }

    /** A row as only an old client could have written it (the P4-06 check trigger off for this one statement). */
    private fun oldSql(sql: String) = DbRemote.su(dbUrl, "alter table public.records disable trigger records_check_ids; $sql; alter table public.records enable trigger records_check_ids")
    private fun oldRow(user: String, kind: String, id: String, data: String, deleted: Boolean = false) =
        oldSql("insert into public.records(user_id, kind, id, data, deleted, updated_by) values ('$user', '$kind', '$id', '$data'::jsonb, $deleted, 'web')")

    /** Every row of the profile exactly (kind, id, data text, deleted, change number). */
    private fun snapshot(user: String, where: String = "true"): List<String> = java.sql.DriverManager.getConnection(dbUrl).use { c ->
        c.createStatement().use { st -> st.executeQuery("select kind || ':' || id || '|' || data::text || '|' || deleted || '|' || rev from public.records where user_id = '$user' and ($where) order by kind, id").use { r ->
            val out = mutableListOf<String>(); while (r.next()) out += r.getString(1); out } }
    }

    private fun itemJson(idField: Long, title: String, status: String = "UP_NEXT"): String =
        JsonObject(CloudRows.item(item(idField).copy(title = title, status = Status.valueOf(status))) as JsonObject).toString()

    private fun web(user: String, vararg writes: JsonObject): JsonObject = runBlocking {
        val r = DbRemote(dbUrl, user)
        r.write(JsonArray(writes.toList()), true, null, null, r.head()["epoch"]?.let { if (it is kotlinx.serialization.json.JsonNull) null else (it as kotlinx.serialization.json.JsonPrimitive).content }, "web")
    }

    // ------------------------------------------------------------------ correction 2: an unfamiliar tombstone

    @Test fun c2_anUnknownOnlineDeletionOnTheNumberOfAnUnsentTitlePausesAndKeepsEverything() = runBlocking {
        val user = newUser(); val a = seeded(user)
        // Made here and never sent: a title, a +1 on it (its session and its waiting operation).
        a.local.store.items[60] = item(60)
        a.local.ops.plus(60, 1.0, null)
        val items = a.local.store.items.toMap(); val logs = a.local.store.logs.toMap(); val outbox = a.local.store.outbox.toList()
        assertTrue(outbox.any { it.itemId == 60L })
        // Another history used number 60 and deleted it (this phone never knew that row).
        oldRow(user, "item", "60", itemJson(60, "Another sixty"), deleted = true)
        val online = snapshot(user)
        val r = a.sync()
        assertEquals(Outcome.Needs("reconcile"), r)
        assertEquals(items, a.local.store.items.toMap())
        assertEquals(logs, a.local.store.logs.toMap())
        assertEquals(outbox, a.local.store.outbox.toList())
        assertEquals(online, snapshot(user))
        assertTrue(a.store.s.notes.last(), a.store.s.notes.last().contains("same number"))
    }

    @Test fun c2_anUnknownDeletionMetWhenSendingAlsoPauses() = runBlocking {
        // The tombstone is behind this phone's cursor (e.g. the sync state came back from before it): the create meets it.
        val user = newUser(); val a = seeded(user)
        oldRow(user, "item", "61", itemJson(61, "Another sixty-one"), deleted = true)
        assertEquals(Outcome.Done, a.sync())
        val forgot = MemState(a.store.s.copy(revs = a.store.s.revs - "item:61"))
        val b = Dev(user, "phoneA", a.local, forgot)
        a.local.store.items[61] = item(61)
        a.local.ops.plus(61, 1.0, null)
        val items = a.local.store.items.toMap(); val logs = a.local.store.logs.toMap(); val outbox = a.local.store.outbox.toList()
        val online = snapshot(user)
        assertEquals(Outcome.Needs("reconcile"), b.sync())
        assertEquals(items, a.local.store.items.toMap())
        assertEquals(logs, a.local.store.logs.toMap())
        // A title that was never online carries its own progress (B04b, intended: its operations are folded into it
        // before it is sent, so none can count twice). So its one waiting operation is gone from the outbox AFTER the
        // sync, and the +1 is in the title (chapter 11) with its session kept above.
        assertEquals("one operation was waiting before the sync", 1, outbox.count { it.itemId == 61L })
        assertEquals("folded into the title after the sync", 0, a.local.store.outbox.count { it.itemId == 61L })
        assertEquals(11, a.local.store.items[61]!!.chapter)
        assertEquals(online, snapshot(user))
    }

    // ------------------------------------------------------------------ correction 3: set-aside rows stay untouched

    @Test fun c3_aKnownTitleThatBecomesUnreadableIsNeverChangedOnline() = runBlocking {
        val user = newUser(); val a = seeded(user)
        // Title 2 was read before; an old client now gives it an id field naming another number (set aside from here on).
        oldSql("update public.records set data = jsonb_set(data, '{id}', '9'::jsonb) where user_id = '$user' and kind = 'item' and id = '2'")
        // Meanwhile on this phone: a +1 (a waiting operation) and a rename of title 2.
        a.local.ops.plus(2, 1.0, null)
        a.local.store.items[2] = a.local.store.items[2]!!.copy(title = "Renamed here")
        val mine = a.local.store.items[2]
        val before = snapshot(user, "kind = 'item' and id = '2'")
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals("the set-aside row is unchanged online", before, snapshot(user, "kind = 'item' and id = '2'"))
        assertEquals("this phone's title is unchanged", mine, a.local.store.items[2])
        assertEquals("its operation still waits (not dropped)", 1, a.local.store.outbox.count { it.itemId == 2L })
        assertTrue(a.store.s.unreadable.toString(), "item:2" in a.store.s.unreadable)
        // Its session isn't sent while its title is set aside.
        assertTrue(a.local.store.logs.values.filter { it.itemId == 2L }.all { a.remote.row("log", it.id.toString()) == null })
    }

    @Test fun c3_aValidSessionOfASetAsideTitleIsNeverDeletedOnline() = runBlocking {
        val user = newUser(); val a = seeded(user)
        oldRow(user, "item", "70", itemJson(71, "Says seventy-one"))
        oldRow(user, "log", "72", """{"id": 72, "itemId": 70, "moment": "QUICK", "type": "MANGA", "at": $t0, "minutes": 6, "units": 1.0, "kind": "PLUS"}""")
        val before = snapshot(user, "id in ('70', '72')")
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(before, snapshot(user, "id in ('70', '72')"))
    }

    @Test fun c3_aSessionArrivingBeforeItsTitleInAPageIsKeptAndNeverDeletedOnline() = runBlocking {
        // A title made on the web, a +1 on it, then an edit: the page holds the session before the title.
        val user = newUser(); val a = seeded(user)
        val t = buildJsonObject { put("kind", "item"); put("id", "80"); put("mode", "create"); put("data", CloudRows.item(item(80))) }
        val l = buildJsonObject { put("kind", "log"); put("id", "81"); put("mode", "create"); put("data", CloudRows.log(LogEntry(81, 80, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS"))) }
        assertEquals("applied", (web(user, t)["status"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals("applied", (web(user, l)["status"] as kotlinx.serialization.json.JsonPrimitive).content)
        val edit = buildJsonObject { put("kind", "item"); put("id", "80"); put("mode", "merge"); put("base", CloudRows.item(item(80))); put("data", CloudRows.item(item(80).copy(title = "Edited on the web"))) }
        assertEquals("applied", (web(user, edit)["status"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertNotNull("the session is on this phone", a.local.store.logs[81])
        assertTrue("and still online", a.remote.row("log", "81")?.deleted == false)
    }

    @Test fun c3_recoveryNeverDeletesAValidSessionOfASetAsideTitle() = runBlocking {
        val user = newUser(); seeded(user)
        oldRow(user, "item", "70", itemJson(71, "Says seventy-one"))
        oldRow(user, "log", "72", """{"id": 72, "itemId": 70, "moment": "QUICK", "type": "MANGA", "at": $t0, "minutes": 6, "units": 1.0, "kind": "PLUS"}""")
        val before = snapshot(user, "id in ('70', '72')")
        val b = Dev(user, "phoneB")
        val r = b.engine.recoverOnline(user, b.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals(Outcome.Done, b.sync())
        assertEquals(Outcome.Done, b.sync())
        assertEquals(before, snapshot(user, "id in ('70', '72')"))
    }

    @Test fun c3_replacingTheOnlineProfileLeavesSetAsideRowsAsTheyAre() = runBlocking {
        val user = newUser(); seeded(user)
        oldRow(user, "item", "02", itemJson(2, "Alias of two"))
        oldRow(user, "item", "70", itemJson(71, "Says seventy-one", "ACTIVE"))
        oldRow(user, "log", "72", """{"id": 72, "itemId": 70, "moment": "QUICK", "type": "MANGA", "at": $t0, "minutes": 6, "units": 1.0, "kind": "PLUS"}""")
        val before = snapshot(user, "id in ('02', '70', '72')")
        val b = Dev(user, "phoneB")
        b.local.store.items[50] = item(50, Status.ACTIVE)
        b.local.store.logs[51] = LogEntry(51, 50, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS")
        val r = b.engine.replaceOnline(user, b.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals(before, snapshot(user, "id in ('02', '70', '72')"))
        assertEquals(Outcome.Done, b.sync())
        assertEquals(Outcome.Done, b.sync())
        assertEquals(before, snapshot(user, "id in ('02', '70', '72')"))
    }

    @Test fun c3_aNewPickNeverDemotesASetAsideRow() = runBlocking {
        val user = newUser(); val a = seeded(user)
        oldRow(user, "item", "07", itemJson(7, "Alias pick", "ACTIVE"))
        oldRow(user, "item", "75", itemJson(76, "Says seventy-six", "ACTIVE"))
        val before = snapshot(user, "id in ('07', '75')")
        assertEquals(Outcome.Done, a.sync())
        a.local.store.items[1] = a.local.store.items[1]!!.copy(status = Status.UP_NEXT)
        a.local.store.items[3] = a.local.store.items[3]!!.copy(status = Status.ACTIVE)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(before, snapshot(user, "id in ('07', '75')"))
    }
}
