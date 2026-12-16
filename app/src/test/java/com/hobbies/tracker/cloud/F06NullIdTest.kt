package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonPrimitive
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
 * P7-05a3 ChatGPT closeout F06 (D455): rows the web or Claude may store with `"id": null` (a web edit is a merge and keeps
 * a stored `null`), and sessions that name no title (`"itemId": null`). The phone reads a title or session by its row
 * key, as the server, the web and Claude do; a session without a title is set aside (read again on every sync, never
 * taken, written or deleted from here), also by "Use my online profile". Pure decode checks first, then the sync engine
 * on the isolated test database (made-up titles only).
 */
class F06NullIdTest {
    companion object {
        private val name = "hobbies_f06_" + UUID.randomUUID().toString().replace("-", "").take(12)
        var dbUrl: String? = null
        @BeforeClass @JvmStatic fun setUp() { if (TestDb.url != null || System.getenv("CI") == "true") { TestDb.require(); dbUrl = TestDb.create(name) } }
        @AfterClass @JvmStatic fun tearDown() { if (TestDb.url != null) TestDb.drop(name) }
    }

    private val t0 = 1_800_000_000_000L
    private var now = t0
    private fun item(id: Long, status: Status = Status.UP_NEXT) =
        Item(id, "Title $id", MediaType.MANGA, Moment.QUICK, status, queueOrder = id.toInt(), chapter = 10, totalChapters = 200, addedAt = t0)
    private fun withField(o: JsonObject, k: String, v: kotlinx.serialization.json.JsonElement) = JsonObject(o + (k to v))

    // ---- decode (no database) ----

    @Test fun f06_aTitleWithNullIdIsReadByItsKey() {
        val row = withField(CloudRows.item(item(7)), "id", JsonNull)
        val back = CloudRows.itemOf(row, 7)
        assertNotNull("a title stored with \"id\": null is readable", back)
        assertEquals(7L, back!!.id)
        assertEquals("Title 7", back.title)
        assertNull("\"id\" is a known field, never kept as unknown", back.extra)
        // Sent back (a full replace) it carries its own number again: the row is healed, never renumbered.
        assertEquals(7L, CloudRows.item(back)["id"]!!.jsonPrimitive.long)
    }

    @Test fun f06_onlyNullIsDropped_otherIdsStayStrict() {
        // A wrong `id` is still caught by rowNumber before decoding (set aside); decoding never invents a number.
        assertNull(CloudRows.rowNumber("item", "7", withField(CloudRows.item(item(7)), "id", JsonPrimitive(8)), false))
        assertNull(CloudRows.rowNumber("item", "7", withField(CloudRows.item(item(7)), "id", JsonPrimitive("07")), false))
        assertEquals(7L, CloudRows.rowNumber("item", "7", withField(CloudRows.item(item(7)), "id", JsonNull), false))
        // An unknown field next to a null id is still kept and sent back unchanged.
        val back = CloudRows.itemOf(withField(withField(CloudRows.item(item(7)), "id", JsonNull), "webOnly", JsonPrimitive("x")), 7)!!
        assertEquals("""{"webOnly":"x"}""", back.extra)
    }

    @Test fun f06_aSessionWithNullIdIsReadByItsKey() {
        val log = LogEntry(12, 7, Moment.QUICK, MediaType.MANGA, t0, 30, 1.0, "PLUS")
        val back = CloudRows.logOf(withField(CloudRows.log(log), "id", JsonNull), 12)
        assertEquals(log, back)
        // Its fingerprint is the phone's own spelling, the same as without the null field.
        assertEquals(CloudRows.logHash(CloudRows.log(log), 12), CloudRows.logHash(withField(CloudRows.log(log), "id", JsonNull), 12))
    }

    @Test fun f06_aSessionWithoutTitleIsNeverDecoded_andIsMarked() {
        val o = CloudRows.log(LogEntry(12, 7, Moment.QUICK, MediaType.MANGA, t0, 30, 1.0, "PLUS"))
        val nullTitle = withField(o, "itemId", JsonNull)
        val noTitle = JsonObject(o - "itemId")
        assertNull("never given a made-up title", CloudRows.logOf(nullTitle, 12))
        assertNull(CloudRows.logOf(noTitle, 12))
        assertTrue(CloudRows.sessionWithoutTitle("log", nullTitle))
        assertTrue(CloudRows.sessionWithoutTitle("log", noTitle))
        assertFalse(CloudRows.sessionWithoutTitle("log", o))
        assertFalse(CloudRows.sessionWithoutTitle("item", CloudRows.item(item(7))))
        assertFalse(CloudRows.sessionWithoutTitle("log", JsonPrimitive("not an object")))
    }

    // ---- sync engine on the test database ----

    class MemState : StateStore { var s = SyncState(); override fun load() = s; override fun save(s: SyncState) { this.s = s } }

    inner class Dev(val user: String, val device: String) {
        val remote = DbRemote(dbUrl!!, user)
        val local = MemLocalSave(clock = { now })
        val store = MemState()
        private var n = 0
        val engine = SyncEngine(remote, local, store, device, { now }, { "$device-${++n}-${UUID.randomUUID()}" }, page = 3)
        suspend fun sync(): Outcome = engine.sync(user)
    }

    private fun db() { TestDb.require() }
    private fun newUser(): String = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl!!, it) }

    private suspend fun seeded(user: String): Dev {
        val a = Dev(user, "phoneA")
        (1L..3L).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = LogEntry(1, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS")
        assertEquals(Outcome.Done, a.sync())
        return a
    }

    /** What a web edit (a merge onto the stored row) leaves behind: the given fields changed, `id` stored as null. */
    private fun webMerge(user: String, kind: String, id: String, patch: String) = DbRemote.su(dbUrl!!,
        "update public.records set data = data || '$patch'::jsonb where user_id = '$user' and kind = '$kind' and id = '$id'")

    private fun webInsert(user: String, kind: String, id: String, data: String) = DbRemote.su(dbUrl!!,
        "insert into public.records(user_id, kind, id, data, deleted, updated_by) values ('$user', '$kind', '$id', '$data'::jsonb, false, 'web')")

    @Test fun f06_syncTakesATitleEditedWithNullId() = runBlocking {
        db(); val user = newUser(); val a = seeded(user)
        webMerge(user, "item", "2", """{"id": null, "title": "Renamed on the web"}""")
        assertEquals(Outcome.Done, a.sync())
        assertEquals("Renamed on the web", a.local.store.items[2]!!.title)
        assertTrue(a.store.s.unreadable.toString(), a.store.s.unreadable.isEmpty())
        // The phone's next edit is a merge: it never rewrites the stored `id`, and the title stays readable everywhere.
        a.local.store.items[2] = a.local.store.items[2]!!.copy(chapter = 11)
        assertEquals(Outcome.Done, a.sync())
        val online = a.remote.row("item", "2")!!
        assertEquals(11, CloudRows.itemOf(online.data, 2)!!.chapter)
        assertTrue("a merge keeps the stored null id", online.data.jsonObject["id"] is JsonNull)
        assertTrue(a.store.s.unreadable.isEmpty())
        // Nothing changed: nothing is sent again (no fingerprint loop on the null id).
        assertEquals(Outcome.Done, a.sync())
        assertEquals(online.rev, a.remote.row("item", "2")!!.rev)
    }

    @Test fun f06_aWebDeleteAfterANullIdPullKeepsNoFalseCopy() = runBlocking {
        // Review B F1: the base stored with "id": null is the same title as the phone's, not an unsent change.
        db(); val user = newUser(); val a = seeded(user)
        webMerge(user, "item", "2", """{"id": null, "title": "Web"}""")
        assertEquals(Outcome.Done, a.sync())
        DbRemote.su(dbUrl!!, "update public.records set deleted = true where user_id = '$user' and kind = 'item' and id = '2'")
        assertEquals(Outcome.Done, a.sync())
        assertNull(a.local.store.items[2])
        assertTrue(a.local.copies.keys.toString(), a.local.copies.isEmpty())
    }

    @Test fun f06_aWebDeleteAfterANullIdPullStillKeepsRealUnsentChanges() = runBlocking {
        // ChatGPT hardening: the fix above must not hide a genuine unsent change.
        db(); val user = newUser(); val a = seeded(user)
        webMerge(user, "item", "2", """{"id": null, "title": "Web"}""")
        assertEquals(Outcome.Done, a.sync())
        a.local.store.items[2] = a.local.store.items[2]!!.copy(title = "Changed here, not sent")
        DbRemote.su(dbUrl!!, "update public.records set deleted = true where user_id = '$user' and kind = 'item' and id = '2'")
        assertEquals(Outcome.Done, a.sync())
        assertNull(a.local.store.items[2])
        assertEquals(a.local.copies.keys.toString(), 1, a.local.copies.size)
        assertTrue(a.local.copies.values.single().contains("Changed here, not sent"))
    }

    @Test fun f06_aSessionWhoseTitleIsAddedLaterIsTaken() = runBlocking {
        // ChatGPT hardening: a titleless session set aside is read again; once the web names its title it is taken.
        db(); val user = newUser(); val a = seeded(user)
        val log = LogEntry(43, 2, Moment.QUICK, MediaType.MANGA, t0, 30, 1.0, "PLUS")
        webInsert(user, "log", "43", withField(CloudRows.log(log), "itemId", JsonNull).toString())
        assertEquals(Outcome.Done, a.sync())
        assertTrue("log:43" in a.store.s.unreadable)
        webMerge(user, "log", "43", """{"itemId": 2}""")
        assertEquals(Outcome.Done, a.sync())
        assertEquals(log, a.local.store.logs[43])
        assertFalse(a.store.s.unreadable.toString(), "log:43" in a.store.s.unreadable)
    }

    @Test fun f06_aPlusOneHealsANullIdTitle() = runBlocking {
        db(); val user = newUser(); val a = seeded(user)
        webMerge(user, "item", "2", """{"id": null}""")
        assertEquals(Outcome.Done, a.sync())
        a.local.ops.plus(2, 1.0, null)
        assertEquals(Outcome.Done, a.sync())
        val online = a.remote.row("item", "2")!!.data.jsonObject
        assertEquals(11L, online["chapter"]!!.jsonPrimitive.long)
        // A +1 is a full replace: the row carries its own number again (never another one).
        assertEquals(2L, online["id"]!!.jsonPrimitive.long)
    }

    @Test fun f06_aSessionWithNullIdIsPulledOnceAndNotResent() = runBlocking {
        db(); val user = newUser(); val a = seeded(user)
        val log = LogEntry(42, 2, Moment.QUICK, MediaType.MANGA, t0, 30, 1.0, "PLUS")
        webInsert(user, "log", "42", withField(CloudRows.log(log), "id", JsonNull).toString())
        assertEquals(Outcome.Done, a.sync())
        assertEquals(log, a.local.store.logs[42])
        val rev = a.remote.row("log", "42")!!.rev
        assertEquals(Outcome.Done, a.sync())
        assertEquals(rev, a.remote.row("log", "42")!!.rev)
        assertTrue(a.store.s.unreadable.isEmpty())
    }

    @Test fun f06_syncTakesANewTitleWithNullId() = runBlocking {
        db(); val user = newUser(); val a = seeded(user)
        val data = withField(CloudRows.item(item(9).copy(title = "Added online")), "id", JsonNull).toString()
        webInsert(user, "item", "9", data)
        assertEquals(Outcome.Done, a.sync())
        assertEquals("Added online", a.local.store.items[9]!!.title)
        assertTrue(a.store.s.unreadable.toString(), a.store.s.unreadable.isEmpty())
    }

    @Test fun f06_aSessionWithoutTitleIsSetAside_neverTakenOrDeleted() = runBlocking {
        db(); val user = newUser(); val a = seeded(user)
        val orphan = withField(CloudRows.log(LogEntry(40, 2, Moment.QUICK, MediaType.MANGA, t0, 30, 1.0, "PLUS")), "itemId", JsonNull).toString()
        webInsert(user, "log", "40", orphan)
        assertEquals(Outcome.Done, a.sync())
        assertNull(a.local.store.logs[40])
        assertTrue(a.store.s.unreadable.toString(), "log:40" in a.store.s.unreadable)
        assertEquals(Outcome.Done, a.sync()) // read again, still left alone
        assertTrue(a.remote.row("log", "40")?.deleted == false)
        assertEquals(3, a.local.store.items.size)
    }

    @Test fun f06_useMyOnlineProfileSetsASessionWithoutTitleAside() = runBlocking {
        // Before D455 one such session stopped the whole recovery ("A session online can't be read").
        db(); val user = newUser(); seeded(user)
        webMerge(user, "item", "3", """{"id": null}""")
        val orphan = withField(CloudRows.log(LogEntry(41, 2, Moment.QUICK, MediaType.MANGA, t0, 30, 1.0, "PLUS")), "itemId", JsonNull).toString()
        webInsert(user, "log", "41", orphan)
        val b = Dev(user, "phoneB")
        val r = b.engine.recoverOnline(user, b.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals(3, b.local.store.items.size)
        assertEquals("Title 3", b.local.store.items[3]!!.title) // the null-id title came over by its key
        assertNull(b.local.store.logs[41])
        assertTrue(b.store.s.unreadable.toString(), "log:41" in b.store.s.unreadable)
        assertFalse(b.store.s.unreadable.toString(), "item:3" in b.store.s.unreadable)
        assertTrue(b.remote.row("log", "41")?.deleted == false) // left online untouched
        assertEquals(Outcome.Done, b.sync())
    }
}
