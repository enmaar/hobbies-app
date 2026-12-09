package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.UUID

/**
 * P4-07 final verification (owner 2026-12-09, Hobbies Test 280), correction 2, on the isolated test database: when the
 * phone's hero can't be replaced by the online one during "Use my online profile" (its full reward records copy fails),
 * the recovery fails explicitly and changes nothing (titles, sessions, settings, hero), this phone doesn't become the
 * hero's writer and adopts nothing, and the same recovery works when tried again. The online hero's fields are exactly
 * the phone's, so a check of what is online alone could not notice.
 */
class P407RecoveryTest {
    companion object {
        private val name = "hobbies_p407r_" + UUID.randomUUID().toString().replace("-", "").take(12)
        lateinit var dbUrl: String
        @BeforeClass @JvmStatic fun setUp() { TestDb.require(); dbUrl = TestDb.create(name) }
        @AfterClass @JvmStatic fun tearDown() { if (TestDb.url != null) TestDb.drop(name) }
    }

    private val t0 = 1_800_000_000_000L
    private var now = t0

    class MemState(var s: SyncState = SyncState()) : StateStore { override fun load() = s; override fun save(s: SyncState) { this.s = s } }

    inner class Dev(val user: String, val device: String) {
        val remote = DbRemote(dbUrl, user)
        val local = MemLocalSave(clock = { now })
        val store = MemState()
        private var n = 0
        val engine = SyncEngine(remote, local, store, device, { now }, { "$device-${++n}-${UUID.randomUUID()}" }, page = 3)
        suspend fun sync(): Outcome = engine.sync(user)
    }

    private fun item(id: Long, status: Status = Status.UP_NEXT) =
        Item(id, "Title $id", MediaType.MANGA, Moment.QUICK, status, queueOrder = id.toInt(), chapter = 10, totalChapters = 200, addedAt = t0)

    @Test fun v2_aHeroThatCanNotBeReplacedFailsTheRecoveryChangesNothingAndARetryWorks() = runBlocking {
        val user = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl, it) }
        val a = Dev(user, "phoneA")
        (1L..4L).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = LogEntry(1, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS")
        a.local.makeHero()
        assertEquals(Outcome.Done, a.sync())

        // Phone B: its own titles and settings, and a hero whose online fields are exactly the online hero's.
        val b = Dev(user, "phoneB")
        b.local.store.items[50] = item(50, Status.ACTIVE)
        b.local.store.logs[51] = LogEntry(51, 50, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS")
        b.local.prefsObj = kotlinx.serialization.json.buildJsonObject { put("dailyGoal", kotlinx.serialization.json.JsonPrimitive(7)); put("bedtimeHour", kotlinx.serialization.json.JsonPrimitive(23)) }
        b.local.hero = a.local.hero
        val items = b.local.store.items.toMap(); val logs = b.local.store.logs.toMap(); val prefs = b.local.prefsObj; val hero = b.local.hero
        val state = b.store.s
        b.local.heroReplaceFails = true

        val r = b.engine.recoverOnline(user, b.engine.preview { null })
        assertEquals("an explicit failure", SyncEngine.Choice.Failed(SyncEngine.HERO_NOT_REPLACED), r)
        assertEquals("titles as they were", items, b.local.store.items.toMap())
        assertEquals("sessions as they were", logs, b.local.store.logs.toMap())
        assertEquals("settings as they were", prefs, b.local.prefsObj)
        assertEquals("hero as it was", hero, b.local.hero)
        assertEquals("nothing adopted (only the account it is for is noted, as before)", state.copy(userId = user), b.store.s)
        assertEquals("no ids reserved", -1L, b.local.reservedAbove)
        assertEquals("not shown as changed", 0, b.local.remoteChanges)
        assertEquals("the writer is still phone A", "phoneA", b.remote.head()["heroWriter"]!!.jsonPrimitive.content)

        // Tried again once the hero can be replaced: the recovery works.
        b.local.heroReplaceFails = false
        val again = b.engine.recoverOnline(user, b.engine.preview { null })
        assertTrue(again.toString(), again is SyncEngine.Choice.Done)
        assertEquals(a.local.store.items.values.toSet(), b.local.store.items.values.toSet())
        assertEquals("phoneB", b.remote.head()["heroWriter"]!!.jsonPrimitive.content)
        assertEquals(Outcome.Done, b.sync())
    }
}
