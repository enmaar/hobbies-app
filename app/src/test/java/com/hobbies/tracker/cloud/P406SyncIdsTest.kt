package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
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
 * P4-06 (D126, D129, D43 band): how the phone's sync engine reads title and session numbers, on the isolated test
 * database. Rows with a number spelled another way ("007"), a number JavaScript can't hold, or an `id` field that
 * disagrees with the row are SET ASIDE (kept online, counted as unreadable, retried), never read as another title.
 * Old rows like these can only come from before the server check (written here with the check switched off).
 */
class P406SyncIdsTest {
    companion object {
        private val name = "hobbies_p406_" + UUID.randomUUID().toString().replace("-", "").take(12)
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
        private var n = 0
        val engine = SyncEngine(remote, local, store, device, { now }, { "$device-${++n}-${UUID.randomUUID()}" }, page = 3)
        suspend fun sync(): Outcome = engine.sync(user)
    }

    private fun newUser(): String = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl, it) }
    private fun item(id: Long, status: Status = Status.UP_NEXT) =
        Item(id, "Title $id", MediaType.MANGA, Moment.QUICK, status, queueOrder = id.toInt(), chapter = 10, totalChapters = 200, addedAt = t0)

    private suspend fun seeded(user: String): Dev {
        val a = Dev(user, "phoneA")
        (1L..3L).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = LogEntry(1, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS")
        assertEquals(Outcome.Done, a.sync())
        return a
    }

    /** An old row written before the P4-06 server check existed (only the P4-06 check trigger is switched off for this one insert; the others, such as the sync sequence, still run). */
    private fun oldRow(user: String, kind: String, id: String, data: String) = DbRemote.su(dbUrl,
        "alter table public.records disable trigger records_check_ids; " +
            "insert into public.records(user_id, kind, id, data, deleted, updated_by) values ('$user', '$kind', '$id', '$data'::jsonb, false, 'web'); " +
            "alter table public.records enable trigger records_check_ids")

    private fun opCount(): Long = java.sql.DriverManager.getConnection(dbUrl).use { c -> c.createStatement().use { st -> st.executeQuery("select count(*) from public.sync_ops").use { it.next(); it.getLong(1) } } }

    private fun itemJson(id: String, title: String) = CloudRows.item(item(7).copy(title = title)).let { JsonObject(it + ("id" to JsonPrimitive(id.toLongOrNull() ?: 0))) }.toString()

    @Test fun p406_aRowSpelled007IsSetAsideNotReadAsTitle7() = runBlocking {
        val user = newUser(); val a = seeded(user)
        oldRow(user, "item", "007", itemJson("7", "Alias of seven"))
        assertEquals(Outcome.Done, a.sync())
        assertNull("no title 7 made from row 007", a.local.store.items[7])
        assertTrue(a.store.s.unreadable.toString(), "item:007" in a.store.s.unreadable)
        assertEquals(3, a.local.store.items.size)
    }

    @Test fun p406_anAliasOfAnExistingTitleNeverTouchesIt() = runBlocking {
        val user = newUser(); val a = seeded(user)
        oldRow(user, "item", "02", itemJson("2", "Alias of two"))
        assertEquals(Outcome.Done, a.sync())
        assertEquals("Title 2", a.local.store.items[2]!!.title)
        assertTrue("item:02" in a.store.s.unreadable)
    }

    @Test fun p406_aNumberJavaScriptCantHoldIsSetAside() = runBlocking {
        val user = newUser(); val a = seeded(user)
        oldRow(user, "item", "9007199254740993", itemJson("9007199254740993", "Too big"))
        assertEquals(Outcome.Done, a.sync())
        assertNull(a.local.store.items[9_007_199_254_740_993L])
        assertTrue("item:9007199254740993" in a.store.s.unreadable)
    }

    @Test fun p406_aRowWhoseIdFieldDisagreesIsSetAside() = runBlocking {
        val user = newUser(); val a = seeded(user)
        oldRow(user, "item", "8", itemJson("9", "Says nine"))
        assertEquals(Outcome.Done, a.sync())
        assertNull(a.local.store.items[8]); assertNull(a.local.store.items[9])
        assertTrue("item:8" in a.store.s.unreadable)
    }

    @Test fun p406_aSessionPointingAtAnUnsafeTitleIsSetAside() = runBlocking {
        val user = newUser(); val a = seeded(user)
        oldRow(user, "log", "5", """{"id":5,"itemId":9007199254740993,"moment":"QUICK","type":"MANGA","at":$t0,"minutes":6,"units":1.0,"kind":"PLUS"}""")
        assertEquals(Outcome.Done, a.sync())
        assertNull(a.local.store.logs[5])
        assertTrue("log:5" in a.store.s.unreadable)
    }

    @Test fun p406_recoveryNeverNumbersAPhoneIntoTheWebBand() = runBlocking {
        // D43 + D126: online phone numbers already close to 10^14: a new block would reach the web band. The recovery
        // refuses before anything on this phone changes.
        val user = newUser(); val a = seeded(user)
        oldRow(user, "item", "99999000000001", itemJson("99999000000001", "High phone number"))
        val b = Dev(user, "phoneB")
        b.local.store.items[50] = item(50)
        val before = b.local.store.items.toMap()
        val r = b.engine.recoverOnline(user, b.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Failed)
        assertEquals(before, b.local.store.items.toMap())
        assertEquals(-1L, b.local.reservedAbove)
        assertTrue(b.local.safety.isEmpty())
    }

    @Test fun p406_aNewerWireVersionStopsSendingButKeepsReading() = runBlocking {
        // D129: reads keep working (rows this version can't read are set aside as always); nothing is sent.
        val user = newUser(); val a = seeded(user)
        a.local.ops.plus(2, null, null)
        a.local.store.items[3] = a.local.store.items[3]!!.copy(title = "Renamed here")
        oldRow(user, "item", "40", itemJson("40", "Made by a newer client"))
        val ops0 = opCount()
        DbRemote.su(dbUrl, "update public.hobbies_wire set wire = 3, wire_min = 3")
        try {
            val r = a.sync()
            assertTrue(r.toString(), r is Outcome.Failed && r.why.contains("Update"))
            assertEquals(1, a.local.store.outbox.size) // the +1 waits here, not sent
            assertEquals("Made by a newer client", a.local.store.items[40]?.title) // read
            assertEquals(10, CloudRows.itemOf(a.remote.row("item", "2")!!.data, 2)!!.chapter)
            assertEquals("Title 3", CloudRows.itemOf(a.remote.row("item", "3")!!.data, 3)!!.title) // the edit not sent
            assertEquals(ops0, opCount())
        } finally { DbRemote.su(dbUrl, "update public.hobbies_wire set wire = 1, wire_min = 1") }
        assertEquals(Outcome.Done, a.sync())
        assertEquals(11, CloudRows.itemOf(a.remote.row("item", "2")!!.data, 2)!!.chapter)
        assertEquals("Renamed here", CloudRows.itemOf(a.remote.row("item", "3")!!.data, 3)!!.title)
    }

    @Test fun p406_newPhoneNumbersStayInThePhoneBandAfterPullingWebRows() = runBlocking {
        // Review round 1 (reviewer B, F1): Room's AUTOINCREMENT would number the next session above a pulled web
        // number. The phone now numbers new sessions itself (Ids.phoneNext), modelled by FakeProgressStore.
        val user = newUser(); val a = seeded(user)
        val web = Ids.WEB_NEW_START + 12_345
        oldRow(user, "log", web.toString(), """{"id":$web,"itemId":2,"moment":"QUICK","type":"MANGA","at":$t0,"minutes":6,"units":1.0,"kind":"PLUS"}""")
        oldRow(user, "item", (Ids.WEB_NEW_START + 5).toString(), itemJson((Ids.WEB_NEW_START + 5).toString(), "Added on the web"))
        assertEquals(Outcome.Done, a.sync())
        assertTrue(web in a.local.store.logs)
        a.local.ops.plus(2, null, null)
        val mine = a.local.store.logs.keys.filter { it != web }.max()
        assertEquals(Ids.Band.PHONE, Ids.band(mine))
        assertEquals(2L, mine) // the seeded session was 1
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.remote.row("log", "2") != null)
    }

    @Test fun p406_anUpdatedPhoneNeverReusesANumberDeletedOnline() = runBlocking {
        // Review round 2: on the first number after updating, the phone has no floor of its own yet; a session number
        // above its highest one that was deleted online (a tombstone) must not be given out again.
        val user = newUser(); val a = seeded(user)
        a.local.ops.plus(2, 1.0, null); a.local.ops.plus(2, 1.0, null)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(setOf(1L, 2L, 3L), a.local.store.logs.keys)
        DbRemote.su(dbUrl, "update public.records set deleted = true where user_id = '$user' and kind = 'log' and id = '3'")
        assertEquals(Outcome.Done, a.sync())
        assertEquals(setOf(1L, 2L), a.local.store.logs.keys)
        // The update: a new app version starts with the same save and sync state, without the phone's own floor.
        val upgraded = MemLocalSave(FakeProgressStore(a.local.store.items.values.toList(), a.local.store.logs.values.toList()), clock = { now })
        val engine = SyncEngine(a.remote, upgraded, a.store, "phoneA", { now }, { "phoneA-u-${UUID.randomUUID()}" }, page = 3)
        assertEquals(Outcome.Done, engine.sync(user))
        upgraded.ops.plus(2, 1.0, null)
        assertEquals(4L, upgraded.store.logs.keys.max())
        assertEquals(Outcome.Done, engine.sync(user))
        assertTrue(a.remote.row("log", "4")?.deleted == false)
        assertTrue(a.remote.row("log", "3")!!.deleted)
    }

    @Test fun p406_anOlderSaveStillGetsNumbersAboveEveryOneUsed() = runBlocking {
        // Restore across histories: the phone's floor is never lowered, so a restored older save numbers above it.
        val user = newUser(); val a = seeded(user)
        repeat(3) { a.local.ops.plus(2, 1.0, null) } // an amount, so no double-tap guard
        val top = a.local.store.logs.keys.max()
        assertEquals(4L, top)
        a.local.replaceAll(a.local.store.items.values.toList(), a.local.store.logs.values.filter { it.id == 1L })
        a.local.ops.plus(2, 1.0, null)
        assertEquals(top + 1, a.local.store.logs.keys.max())
    }

    @Test fun p406_recoveryLeavesAnOldAliasRowOnlineAndBringsTheRest() = runBlocking {
        // Review round 1 (reviewer A, F1): an alias row "02" never stops "Use my online profile"; it is set aside.
        val user = newUser(); seeded(user)
        oldRow(user, "item", "02", itemJson("2", "Alias of two"))
        val b = Dev(user, "phoneB")
        val r = b.engine.recoverOnline(user, b.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals(3, b.local.store.items.size)
        assertEquals("Title 2", b.local.store.items[2]!!.title)
        assertTrue(b.store.s.unreadable.toString(), "item:02" in b.store.s.unreadable)
        assertTrue(b.remote.row("item", "02")?.deleted == false) // left online untouched
        assertEquals(Outcome.Done, b.sync())
    }

    @Test fun p406_replaceNeverNumbersAPhoneIntoTheWebBand() = runBlocking {
        val user = newUser(); seeded(user)
        oldRow(user, "item", "99999000000001", itemJson("99999000000001", "High phone number"))
        val b = Dev(user, "phoneB")
        b.local.store.items[50] = item(50)
        val before = b.local.store.items.toMap()
        val r = b.engine.replaceOnline(user, b.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Failed && r.message == SyncEngine.NUMBERS_USED_UP)
        assertEquals(before, b.local.store.items.toMap())
        assertEquals(-1L, b.local.reservedAbove)
        assertNull(b.remote.row("item", "50"))
        assertEquals("Title 2", CloudRows.itemOf(b.remote.row("item", "2")!!.data, 2)!!.title)
    }

    @Test fun p406_aNewerWireVersionAlsoStopsReplaceAndRecover() = runBlocking {
        val user = newUser(); seeded(user)
        val b = Dev(user, "phoneB")
        b.local.store.items[50] = item(50)
        val before = b.local.store.items.toMap()
        val p = b.engine.preview { null }
        DbRemote.su(dbUrl, "update public.hobbies_wire set wire = 3, wire_min = 3")
        try {
            val r1 = b.engine.recoverOnline(user, p)
            assertTrue(r1.toString(), r1 is SyncEngine.Choice.Failed && r1.message.contains("Update"))
            val r2 = b.engine.replaceOnline(user, p)
            assertTrue(r2.toString(), r2 is SyncEngine.Choice.Failed && r2.message.contains("Update"))
            assertEquals(before, b.local.store.items.toMap())
            assertTrue(b.local.safety.isEmpty())
            assertEquals("Title 2", CloudRows.itemOf(b.remote.row("item", "2")!!.data, 2)!!.title)
            assertNull(b.remote.row("item", "50"))
        } finally { DbRemote.su(dbUrl, "update public.hobbies_wire set wire = 1, wire_min = 1") }
    }

    @Test fun p406_aServerWithoutWireFieldsIsVersionOne() = runBlocking {
        // An older server (B04b) answers without wire fields: the phone treats it as version 1 and syncs normally.
        val user = newUser(); val a = seeded(user)
        assertEquals(1L, a.remote.head()["wireMin"]!!.jsonPrimitive.content.toLong()) // the server minimum stays 1 until P7-13 (D281)
        DbRemote.su(dbUrl, "delete from public.hobbies_wire")
        try {
            assertTrue(a.remote.head()["wireMin"]?.jsonPrimitive?.contentOrNull == null)
            a.local.ops.plus(2, null, null)
            assertEquals(Outcome.Done, a.sync())
            assertEquals(11, CloudRows.itemOf(a.remote.row("item", "2")!!.data, 2)!!.chapter)
        } finally { DbRemote.su(dbUrl, "insert into public.hobbies_wire(wire, wire_min) values (1, 1)") }
    }
}
