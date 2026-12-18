package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.importx.ImportSource
import com.hobbies.tracker.importx.Imports
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.UUID

/**
 * P7-08 ChatGPT closeout F02: an imported title's marker is set once and never taken away by a row written without it
 * (an older client, a full replace on the web). The sync engine on the isolated test database (made-up titles only).
 */
class P708SyncMarkerTest {
    companion object {
        private val name = "hobbies_p708m_" + UUID.randomUUID().toString().replace("-", "").take(12)
        var dbUrl: String? = null
        @BeforeClass @JvmStatic fun setUp() { if (TestDb.url != null || System.getenv("CI") == "true") { TestDb.require(); dbUrl = TestDb.create(name) } }
        @AfterClass @JvmStatic fun tearDown() { if (TestDb.url != null) TestDb.drop(name) }
    }

    private val t0 = 1_800_000_000_000L
    private var now = t0
    private val imp = "imp_" + "0123456789abcdef".repeat(2)

    private fun imported(id: Long): Item {
        val i0 = Item(id, "Imported $id", MediaType.MANGA, Moment.QUICK, Status.ON_HOLD, chapter = 150, totalChapters = 200, addedAt = t0 - 1000, importId = imp)
        return i0.copy(importBase = Imports.encode(Imports.Base(t0 - 500, ImportSource.MAL, "manga:$id", ch = 150, fp = Imports.editFp(i0))))
    }

    class MemState : StateStore { var s = SyncState(); override fun load() = s; override fun save(s: SyncState) { this.s = s } }

    inner class Dev(val user: String, val device: String) {
        val remote = DbRemote(dbUrl!!, user)
        val local = MemLocalSave(clock = { now })
        val store = MemState()
        private var n = 0
        val engine = SyncEngine(remote, local, store, device, { now }, { "$device-${++n}-${UUID.randomUUID()}" }, page = 3)
        suspend fun sync(): Outcome = engine.sync(user)
    }

    private fun strip(user: String, id: String, alsoTitle: Boolean) = DbRemote.su(dbUrl!!,
        "update public.records set data = (data - 'importId' - 'importBase')" + (if (alsoTitle) " || '{\"title\": \"Renamed on the web\"}'::jsonb" else "") +
            " where user_id = '$user' and kind = 'item' and id = '$id'")

    @Test fun f02_aRowWithoutTheMarkerNeverStripsItHere_andItGoesBackOnline() = runBlocking {
        TestDb.require()
        val user = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl!!, it) }
        val a = Dev(user, "phoneA")
        a.local.store.items[5] = imported(5)
        a.local.store.items[6] = Item(6, "Own", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 3, addedAt = t0)
        assertEquals(Outcome.Done, a.sync())
        val marker = a.local.store.items[5]!!.importBase
        // Written online without its marker (and renamed): the edit is taken, the marker stays.
        strip(user, "5", alsoTitle = true)
        now += 1000
        assertEquals(Outcome.Done, a.sync())
        val here = a.local.store.items[5]!!
        assertEquals("Renamed on the web", here.title)
        assertEquals(imp, here.importId); assertEquals(marker, here.importBase)
        assertTrue("still dormant history", Imports.dormant(here, emptyList()))
        // The kept marker goes back online with the next sync.
        now += 1000
        assertEquals(Outcome.Done, a.sync())
        val online = CloudRows.itemOf(a.remote.row("item", "5")!!.data, 5)!!
        assertEquals(marker, online.importBase); assertEquals(imp, online.importId)
        assertTrue(a.store.s.unreadable.isEmpty())
    }

    @Test fun f02_aMarkerOnlyStrippedStillHealsOnline() = runBlocking {
        TestDb.require()
        val user = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl!!, it) }
        val a = Dev(user, "phoneA")
        a.local.store.items[5] = imported(5)
        assertEquals(Outcome.Done, a.sync())
        strip(user, "5", alsoTitle = false)
        now += 1000
        assertEquals(Outcome.Done, a.sync()); now += 1000; assertEquals(Outcome.Done, a.sync())
        assertEquals(imported(5).importBase, a.local.store.items[5]!!.importBase)
        assertEquals(imported(5).importBase, a.remote.row("item", "5")!!.data.jsonObject["importBase"]?.let { (it as kotlinx.serialization.json.JsonPrimitive).content })
    }

    /** Review N3: "Use my online profile" never brings back an imported title here without its mark. */
    @Test fun n3_useMyOnlineProfileRefusesWhileAMarkIsMissingOnline() = runBlocking {
        TestDb.require()
        val user = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl!!, it) }
        val a = Dev(user, "phoneA")
        a.local.store.items[5] = imported(5)
        assertEquals(Outcome.Done, a.sync())
        strip(user, "5", alsoTitle = false)
        val r = a.engine.recoverOnline(user, a.engine.preview { null })
        assertTrue("$r", r is SyncEngine.Choice.Failed && r.message.contains("lost their import mark"))
        assertEquals(imported(5), a.local.store.items[5])
        // A normal sync puts the mark back online; then the profile can be used.
        now += 1000; assertEquals(Outcome.Done, a.sync())
        val r2 = a.engine.recoverOnline(user, a.engine.preview { null })
        assertTrue("$r2", r2 !is SyncEngine.Choice.Failed)
        assertEquals(imported(5).importBase, a.local.store.items[5]!!.importBase)
    }
}
