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
 * P4-06 closeout, internal review round 2 findings (liveness): a change that meets a set-aside row never stalls syncing
 * silently. A never-sent title or session on the number of a set-aside row pauses (D44) with everything kept; a finish
 * whose next title is set aside goes without promoting it; the replacement pre-check follows the server's rule.
 */
class P406Round3Test {
    companion object {
        private val name = "hobbies_p406r3_" + UUID.randomUUID().toString().replace("-", "").take(12)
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

    private fun allOnline(user: String) = snapshot(user)

    @Test fun r3_aPlusOneWhoseSessionNumberIsTakenBySetAsideSessionPauses() = runBlocking {
        val user = newUser(); val a = seeded(user)
        a.local.ops.plus(1, 1.0, null)
        val n = a.local.store.logs.keys.max()
        oldRow(user, "log", "$n", """{"id": ${n + 5}, "itemId": 3, "moment": "QUICK", "type": "MANGA", "at": 1, "chapter": 6, "amount": 1.0, "source": "PLUS"}""")
        val items = a.local.store.items.toMap(); val logs = a.local.store.logs.toMap(); val outbox = a.local.store.outbox.toList()
        val online = allOnline(user)
        assertEquals(Outcome.Needs("reconcile"), a.sync())
        assertEquals(items, a.local.store.items.toMap()); assertEquals(logs, a.local.store.logs.toMap()); assertEquals(outbox, a.local.store.outbox.toList())
        assertEquals(online, allOnline(user))
        assertTrue(a.store.s.unreadable.toString(), "item:1" !in a.store.s.unreadable)
    }

    @Test fun r3_finishingWhenTheNextTitleIsSetAsideFinishesWithoutPromotingIt() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setAside(user, 2)
        assertEquals(Outcome.Done, a.sync())
        val two = snapshot(user, title2)
        a.local.ops.finish(1, null) { true }
        repeat(2) { assertEquals(Outcome.Done, a.sync()) }
        assertEquals("the finish went online", 0, a.local.store.outbox.size)
        val one = a.remote.row("item", "1")!!
        assertEquals("FINISHED", (one.data as JsonObject)["status"]!!.jsonPrimitive.content)
        assertEquals("the set-aside title and its sessions are unchanged online", two, snapshot(user, title2))
        assertTrue(a.store.s.unreadable.toString(), "item:1" !in a.store.s.unreadable && "item:2" in a.store.s.unreadable)
    }

    @Test fun r3_aNewTitleOnTheNumberOfASetAsideRowPauses() = runBlocking {
        val user = newUser(); val a = seeded(user)
        a.local.store.items[50] = item(50)
        oldRow(user, "item", "50", """{"id": 77, "title": "Foreign", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}""")
        val online = allOnline(user); val mine = a.local.store.items[50]
        assertEquals(Outcome.Needs("reconcile"), a.sync())
        assertEquals(mine, a.local.store.items[50]); assertEquals(online, allOnline(user))
    }

    @Test fun r3_aCreateThatMeetsASetAsideRowWhenSendingPauses() = runBlocking {
        val user = newUser(); val a = seeded(user)
        a.local.store.items[51] = item(51)
        var online: List<String>? = null
        a.remote.fail = { call ->
            if (call == "hobbies_write" && online == null) {
                oldRow(user, "item", "51", """{"id": 78, "title": "Foreign", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}""")
                online = allOnline(user)
            }
            null
        }
        val first = a.sync(); a.remote.fail = null
        val outs = listOf(first, a.sync())
        assertTrue(outs.toString(), Outcome.Needs("reconcile") in outs)
        assertEquals(online, allOnline(user))
        assertEquals("Title 51", a.local.store.items[51]!!.title)
    }

    @Test fun r3_replacingIsNotRefusedForAnOrphanSessionTheServerAccepts() = runBlocking {
        val user = newUser(); val a = seeded(user)
        // An old client deleted title 3 without its session 30: the tombstone and a live orphan session (a valid row).
        oldRow(user, "log", "30", """{"id": 30, "itemId": 3, "moment": "QUICK", "type": "MANGA", "at": 1, "chapter": 6, "amount": 1.0, "source": "PLUS"}""")
        oldSql("update public.records set deleted = true where user_id = '$user' and kind = 'item' and id = '3'")
        a.local.store.logs[30] = log(30, 3) // a restored save holding title 3 and session 30
        val r = a.engine.replaceOnline(user, a.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals(false, a.remote.row("item", "3")!!.deleted)
    }

    @Test fun r3_aCreateOntoALiveSetAsideRowIsAClashNotAside() = runBlocking {
        // So the web and the connector try a fresh number (D127) and the phone pauses (D44) as for any taken number.
        val user = newUser()
        oldRow(user, "item", "70", """{"id": 71, "title": "Set aside", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}""")
        val r = DbRemote(dbUrl, user); val before = snapshot(user)
        val epoch = r.head()["epoch"]?.let { if (it is kotlinx.serialization.json.JsonNull) null else (it as JsonPrimitive).content }
        for (atomic in listOf(true, false)) {
            val res = r.write(JsonArray(listOf(buildJsonObject { put("kind", "item"); put("id", "70"); put("mode", "create"); put("data", CloudRows.item(item(70))) })), atomic, null, null, epoch, "web")
            val row = res["results"]?.jsonArray?.firstOrNull()?.jsonObject ?: error("$res")
            assertEquals("$res", "conflict", row["status"]!!.jsonPrimitive.content)
        }
        assertEquals(before, snapshot(user))
    }

    // ------------------------------------------------------------------ extra internal check (reviewer C3)

    @Test fun r3_updatingFromBeforeB04bWithASetAsideTitleOfItsOwnDoesNotPause() = runBlocking {
        val user = newUser()
        val b = Dev(user, "phoneB")
        (1L..3L).forEach { b.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        b.local.store.logs[1] = log(1, 1)
        assertEquals(Outcome.Done, b.sync())
        setAside(user, 2) // an old online row of this phone's own title 2 that can't be read as itself
        val online = snapshot(user)
        // The same save on a phone that synced before B04b (state version 0, fingerprints known): the real phone's update.
        val a = Dev(user, "phoneA", store = MemState(SyncState(userId = user, hashes = mapOf("log:1" to 1, "item:1" to 1, "item:2" to 2, "item:3" to 3), version = 0)))
        (1L..3L).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = log(1, 1)
        repeat(2) { assertEquals(Outcome.Done, a.sync()) }
        assertEquals(online, snapshot(user))
        assertTrue(a.store.s.unreadable.toString(), "item:2" in a.store.s.unreadable)
        assertEquals("Title 2", a.local.store.items[2]!!.title)
    }

    @Test fun r3_aFinishWhoseNextTitleIsSetAsideLeavesOnePickHere() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setAside(user, 2)
        assertEquals(Outcome.Done, a.sync())
        a.local.ops.finish(1, null) { true } // this phone promotes title 2 (next in its queue)
        repeat(2) { assertEquals(Outcome.Done, a.sync()) }
        val here = a.local.store.items.values.filter { it.moment == Moment.QUICK && it.status == Status.ACTIVE }.map { it.id }
        val online = a.remote.live("item").filter { (it.data as JsonObject)["status"]?.jsonPrimitive?.content == "ACTIVE" }.map { it.id.toLong() }
        assertEquals("one pick here, the one online", online, here)
        assertEquals(1, here.size)
    }

    // ------------------------------------------------------------------ focused check of the fix (reviewer E4)

    @Test fun r3_aSessionMadeHereOnASetAsideTitleMeetingASetAsideRowPauses() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setAside(user, 2)
        assertEquals(Outcome.Done, a.sync())
        a.local.ops.plus(2, 1.0, null) // its session is kept back with its set-aside title
        val n = a.local.store.logs.keys.max()
        assertEquals(Outcome.Done, a.sync())
        oldRow(user, "log", "$n", """{"id": ${n + 5}, "itemId": 3, "moment": "QUICK", "type": "MANGA", "at": 1, "chapter": 6, "amount": 1.0, "source": "PLUS"}""")
        val logs = a.local.store.logs.toMap(); val outbox = a.local.store.outbox.toList(); val online = allOnline(user)
        assertEquals(Outcome.Needs("reconcile"), a.sync())
        assertEquals(logs, a.local.store.logs.toMap()); assertEquals(outbox, a.local.store.outbox.toList())
        assertEquals(online, allOnline(user))
    }

    @Test fun r3_aNeverSentTitleOnAPhoneFromBeforeB04bMeetingASetAsideRowPauses() = runBlocking {
        val user = newUser()
        val b = Dev(user, "phoneB")
        (1L..3L).forEach { b.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        b.local.store.logs[1] = log(1, 1)
        assertEquals(Outcome.Done, b.sync())
        oldRow(user, "item", "50", """{"id": 77, "title": "Foreign", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}""")
        val online = snapshot(user)
        val a = Dev(user, "phoneA", store = MemState(SyncState(userId = user, hashes = mapOf("log:1" to 1, "item:1" to 1, "item:2" to 2, "item:3" to 3), version = 0)))
        (1L..3L).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = log(1, 1)
        a.local.store.items[50] = item(50) // made here, never sent
        val outs = listOf(a.sync(), a.sync())
        assertTrue(outs.toString(), Outcome.Needs("reconcile") in outs)
        assertEquals(online, snapshot(user))
        assertEquals("Title 50", a.local.store.items[50]!!.title)
    }

    // ------------------------------------------------------------------ emulator run (b29a2da): old spellings in a save

    @Test fun r3_aReplacementThatKeepsAnOldSpellingRowStillWorks() = runBlocking {
        // D126: rows under an old key spelling ("066") keep working, restore included; another phone's replacement that
        // copies the whole profile (that row too) is not refused. Only rows with a safe number can be set aside.
        val user = newUser()
        oldRow(user, "item", "66", """{"id": 66, "title": "Title 66", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}""")
        oldRow(user, "item", "066", """{"id": 66, "title": "Alias row", "type": "MANGA", "moment": "QUICK", "status": "UP_NEXT", "queueOrder": 0}""")
        oldRow(user, "log", "067", """{"id": 67, "itemId": 66, "moment": "QUICK", "type": "MANGA", "at": 1, "chapter": 6, "amount": 1.0, "source": "PLUS"}""")
        val r = DbRemote(dbUrl, user)
        val head = r.head()["rev"]!!.jsonPrimitive.content.toLong()
        val rows = JsonArray(r.live("item").plus(r.live("log")).map { x -> buildJsonObject { put("kind", x.kind); put("id", x.id); put("data", x.data) } })
        assertEquals("staged", r.stage("rid-$user", rows)["status"]!!.jsonPrimitive.content)
        val res = r.commit("rid-$user", head, rows.size, "epoch-${UUID.randomUUID()}", "phoneZ")
        assertEquals(res.toString(), "replaced", res["status"]!!.jsonPrimitive.content)
    }
}
