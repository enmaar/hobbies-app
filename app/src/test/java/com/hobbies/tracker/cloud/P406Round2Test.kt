package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.UUID

/**
 * P4-06 closeout, internal review round 1 findings (correction 3, set-aside protection), on the isolated test database.
 * Every test compares the affected online rows (the title AND its sessions) before and after the next sync:
 * - the sessions of a title that is set aside online are never deleted from this phone (Undo, deleting the title here,
 *   or a session removed here before its title was set aside);
 * - "Replace my online profile" changes nothing when its save holds the key of a set-aside row (phone and server);
 * - the server refuses (status "aside") any write onto a set-aside row or a session of a set-aside title, and the phone
 *   keeps its change waiting when a row becomes set aside between reading and sending;
 * - a session made here while its title was set aside is sent once the title can be read again.
 */
class P406Round2Test {
    companion object {
        private val name = "hobbies_p406r2_" + UUID.randomUUID().toString().replace("-", "").take(12)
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
    private fun item(id: Long, status: Status = Status.UP_NEXT) =
        Item(id, "Title $id", MediaType.MANGA, Moment.QUICK, status, queueOrder = id.toInt(), chapter = 10, totalChapters = 200, addedAt = t0)
    private fun log(id: Long, itemId: Long) = LogEntry(id, itemId, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS")

    /** Titles 1-3, sessions 1 (title 1), 2 and 3 (title 2), all synced. */
    private suspend fun seeded(user: String): Dev {
        val a = Dev(user, "phoneA")
        (1L..3L).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = log(1, 1); a.local.store.logs[2] = log(2, 2); a.local.store.logs[3] = log(3, 2)
        assertEquals(Outcome.Done, a.sync())
        return a
    }

    private fun oldSql(sql: String) = DbRemote.su(dbUrl, "alter table public.records disable trigger records_check_ids; $sql; alter table public.records enable trigger records_check_ids")
    private fun oldRow(user: String, kind: String, id: String, data: String, deleted: Boolean = false) =
        oldSql("insert into public.records(user_id, kind, id, data, deleted, updated_by) values ('$user', '$kind', '$id', '$data'::jsonb, $deleted, 'web')")
    /** An old client gives title [id] an id field naming another number: set aside from then on. */
    private fun setAside(user: String, id: Long) =
        oldSql("update public.records set data = jsonb_set(data, '{id}', '${id + 1000}'::jsonb) where user_id = '$user' and kind = 'item' and id = '$id'")

    private fun snapshot(user: String, where: String = "true"): List<String> = java.sql.DriverManager.getConnection(dbUrl).use { c ->
        c.createStatement().use { st -> st.executeQuery("select kind || ':' || id || '|' || data::text || '|' || deleted || '|' || rev from public.records where user_id = '$user' and ($where) order by kind, id").use { r ->
            val out = mutableListOf<String>(); while (r.next()) out += r.getString(1); out } }
    }
    /** Title 2 and its sessions 2 and 3. */
    private val title2 = "(kind = 'item' and id = '2') or (kind = 'log' and id in ('2', '3'))"

    // ------------------------------------------------------------------ sessions of a set-aside title (review A F1)

    @Test fun r2_undoingASessionOfASetAsideTitleNeverDeletesItOnline() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setAside(user, 2)
        assertEquals(Outcome.Done, a.sync())
        val before = snapshot(user, title2)
        a.local.store.logs.remove(2L) // Undo / delete the session here
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(before, snapshot(user, title2))
    }

    @Test fun r2_deletingASetAsideTitleHereKeepsItAndItsSessionsOnline() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setAside(user, 2)
        assertEquals(Outcome.Done, a.sync())
        val before = snapshot(user, title2)
        a.local.deleteItem(2) // its sessions go with it here
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(before, snapshot(user, title2))
    }

    @Test fun r2_aSessionRemovedHereBeforeItsTitleWasSetAsideIsNotDeletedOnline() = runBlocking {
        val user = newUser(); val a = seeded(user)
        a.local.store.logs.remove(3L) // removed here first (not sent yet) ...
        setAside(user, 2)             // ... then the title is set aside online
        val before = snapshot(user, title2)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(before, snapshot(user, title2))
    }

    @Test fun r2_aSessionMadeWhileItsTitleWasSetAsideIsSentOnceTheTitleIsReadableAgain() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setAside(user, 2)
        assertEquals(Outcome.Done, a.sync())
        a.local.store.logs[40] = log(40, 2)
        assertEquals(Outcome.Done, a.sync())
        assertNull("not sent while its title is set aside", a.remote.row("log", "40"))
        // The old client's mistake is repaired online: title 2 reads as itself again.
        oldSql("update public.records set data = jsonb_set(data, '{id}', '2'::jsonb) where user_id = '$user' and kind = 'item' and id = '2'")
        repeat(3) { assertEquals(Outcome.Done, a.sync()) }
        assertTrue(a.store.s.unreadable.toString(), a.store.s.unreadable.isEmpty())
        val sent = a.remote.row("log", "40")
        assertTrue("sent now", sent != null && !sent.deleted)
        assertEquals(listOf(false, false), listOf("2", "3").map { a.remote.row("log", it)!!.deleted })
    }

    // ------------------------------------------------------------------ profile replacement (review A F2 / B F1)

    @Test fun r2_replacingTheProfileChangesNothingWhenTheSaveHoldsTheKeyOfASetAsideRow() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setAside(user, 2)
        assertEquals(Outcome.Done, a.sync())
        val before = snapshot(user)
        val r = a.engine.replaceOnline(user, a.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Failed)
        assertEquals("nothing online changed", before, snapshot(user))
        assertNull("nothing half-done is kept", a.store.s.pendingReplace)
    }

    @Test fun r2_theServerRefusesAReplacementOverASetAsideRowOrItsSessions() = runBlocking {
        for (staged in listOf("item" to "70", "log" to "72")) {
            val user = newUser()
            oldRow(user, "item", "70", """{"id": 71, "title": "Set aside", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}""")
            oldRow(user, "log", "72", """{"id": 72, "itemId": 70, "moment": "QUICK", "type": "MANGA", "at": 1, "chapter": 6, "amount": 1.0, "source": "PLUS"}""")
            val r = DbRemote(dbUrl, user)
            val before = snapshot(user)
            val head = r.head()["rev"]!!.jsonPrimitive.content.toLong()
            val rows = JsonArray(listOf(
                buildJsonObject { put("kind", "item"); put("id", "5"); put("data", CloudRows.item(item(5))) },
                buildJsonObject { put("kind", staged.first); put("id", staged.second)
                    put("data", if (staged.first == "item") CloudRows.item(item(70)) else CloudRows.log(log(72, 5))) }))
            assertEquals("staged", r.stage("rid-$user", rows)["status"]!!.jsonPrimitive.content)
            val res = r.commit("rid-$user", head, 2, "epoch-${UUID.randomUUID()}", "phoneZ")
            assertEquals(res.toString(), "aside", res["status"]!!.jsonPrimitive.content)
            assertEquals("${staged.first}: nothing changed", before, snapshot(user))
        }
    }

    // ------------------------------------------------------------------ server guard on writes (review B F3)

    @Test fun r2_theServerRefusesWritesOntoASetAsideRowAndItsSessions() = runBlocking {
        val user = newUser()
        oldRow(user, "item", "70", """{"id": 71, "title": "Set aside", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}""")
        oldRow(user, "log", "72", """{"id": 72, "itemId": 70, "moment": "QUICK", "type": "MANGA", "at": 1, "chapter": 6, "amount": 1.0, "source": "PLUS"}""")
        val r = DbRemote(dbUrl, user)
        val before = snapshot(user)
        val cur = r.row("item", "70")!!
        val epoch = r.head()["epoch"]?.let { if (it is kotlinx.serialization.json.JsonNull) null else (it as JsonPrimitive).content }
        val writes = listOf(
            buildJsonObject { put("kind", "item"); put("id", "70"); put("mode", "merge"); put("base", cur.data); put("data", JsonObject((cur.data as JsonObject) + ("title" to JsonPrimitive("Changed")))) },
            buildJsonObject { put("kind", "item"); put("id", "70"); put("mode", "replace"); put("base_rev", cur.rev); put("data", CloudRows.item(item(70))) },
            buildJsonObject { put("kind", "item"); put("id", "70"); put("mode", "delete") },
            buildJsonObject { put("kind", "log"); put("id", "72"); put("mode", "delete") },
            buildJsonObject { put("kind", "log"); put("id", "73"); put("mode", "create"); put("data", CloudRows.log(log(73, 70))) })
        for (w in writes) {
            val res = r.write(JsonArray(listOf(w)), false, null, null, epoch, "web")
            val row = res["results"]?.jsonArray?.firstOrNull()?.jsonObject ?: error("$w -> $res")
            assertEquals("$w -> $res", "aside", row["status"]!!.jsonPrimitive.content)
        }
        assertEquals("nothing changed", before, snapshot(user))
    }

    @Test fun r2_aTitleSetAsideBetweenReadingAndSendingKeepsItsOperationAndEditWaiting() = runBlocking {
        val user = newUser(); val a = seeded(user)
        a.local.ops.plus(2, 1.0, null)
        a.local.store.items[2] = a.local.store.items[2]!!.copy(title = "Renamed here")
        var before: List<String>? = null
        a.remote.fail = { call ->
            if (call == "hobbies_write" && before == null) { setAside(user, 2); before = snapshot(user, title2) }
            null
        }
        a.sync()
        a.remote.fail = null
        assertEquals(Outcome.Done, a.sync())
        assertEquals("the set-aside title and its sessions are unchanged online", before, snapshot(user, title2))
        assertEquals("its operation still waits", 1, a.local.store.outbox.count { it.itemId == 2L })
        assertEquals("Renamed here", a.local.store.items[2]!!.title)
        assertTrue(a.store.s.unreadable.toString(), "item:2" in a.store.s.unreadable)
    }
}
