package com.hobbies.tracker.cloud

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import java.util.UUID

/**
 * P7-04a ChatGPT closeout F06: one ordinary sync of the writer phone through the REAL [SyncEngine] and the real database
 * functions (a throwaway database, [TestDb]), with a given online hero row. The phone's hero ([local], the JSON the phone
 * would send, as RpgStore writes it) is sent first, so this phone is the writer; then the online row is set to [online]
 * (as if an older upload of this phone or a row from before there was a writer were online) and the phone syncs again.
 * Returns the phone's hero after that sync (what the engine left in the save).
 */
object WriterSync {
    private val dbUrl: String by lazy {
        TestDb.require()
        val name = "hobbies_kt_ws_" + UUID.randomUUID().toString().replace("-", "").take(10)
        TestDb.create(name).also { Runtime.getRuntime().addShutdownHook(Thread { runCatching { TestDb.drop(name) } }) }
    }

    fun pull(local: JsonObject, online: JsonObject): JsonObject = runBlocking {
        TestDb.require()
        val user = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl, it) }
        val db = DbRemote(dbUrl, user)
        var now = 1_800_000_000_000L
        val save = MemLocalSave(clock = { now })
        save.hero = local
        val state = P704aSyncDbTest.MemState()
        var n = 0
        val engine = SyncEngine(db, save, state, "phoneA", { now }, { "phoneA-${++n}" }, page = 50)
        assertEquals(Outcome.Done, engine.sync(user))
        // The online row as given, written as the writer device (the server ignores rpg writes from anyone else).
        val text = JsonObject(online + ("heroFormat" to JsonPrimitive(1))).toString().replace("'", "''")
        DbRemote.su(dbUrl, "select set_config('hobbies.device', 'phoneA', false); " +
            "update public.records set data = '$text'::jsonb where user_id = '$user'::uuid and kind = 'rpg' and id = 'hero'")
        now += 60_000
        assertEquals(Outcome.Done, engine.sync(user))
        assertEquals("the online row was pulled", db.row("rpg", "hero")!!.rev, state.s.revs["rpg:hero"])
        save.hero!!
    }
}
