package com.hobbies.tracker.cloud

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.BeforeClass
import org.junit.Test
import java.util.UUID

/**
 * P4-14b ChatGPT closeout F03: the hero row is acknowledged for exactly what was sent. A mark written on the phone while
 * an older hero is on its way stays waiting, and the next sync sends it. Real database functions ([TestDb]); no server change.
 */
class P414bSyncAckTest {
    companion object {
        private val name = "hobbies_kt_" + UUID.randomUUID().toString().replace("-", "").take(12)
        lateinit var dbUrl: String
        @BeforeClass @JvmStatic fun setUp() { TestDb.require(); dbUrl = TestDb.create(name) }
        @AfterClass @JvmStatic fun tearDown() { if (TestDb.url != null) TestDb.drop(name) }
    }

    private var now = 1_800_000_000_000L

    /** The real remote, plus one action run while a hero write is on its way (after it was built, before the answer). */
    private class Slow(val real: DbRemote) : Remote by real {
        var duringHeroWrite: (() -> Unit)? = null
        override suspend fun write(writes: JsonArray, atomic: Boolean, opId: String?, opHash: String?, epoch: String?, device: String, heroGen: Int?): JsonObject {
            if (writes.any { (it as? JsonObject)?.get("kind")?.jsonPrimitive?.contentOrNull == "rpg" }) duringHeroWrite?.let { duringHeroWrite = null; it() }
            return real.write(writes, atomic, opId, opHash, epoch, device, heroGen)
        }
    }

    private fun marked(hero: JsonObject): JsonObject {
        val stable = hero["stable"]!!.jsonObject
        return JsonObject(hero + ("stable" to JsonObject(stable + ("modes" to buildJsonArray { add(buildJsonObject { put("at", now); put("cozy", true) }) }))))
    }

    @Test fun f03_aMarkWrittenWhileAnOlderHeroIsSent_staysPending_andTheNextSyncSendsIt() = runBlocking {
        val user = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl, it) }
        val db = DbRemote(dbUrl, user)
        val remote = Slow(db)
        val local = MemLocalSave(clock = { now })
        local.makeHero(gold = 100)
        val state = SyncEngineDbTest.MemState()
        var n = 0
        val engine = SyncEngine(remote, local, state, "phoneA", { now }, { "phoneA-${++n}" }, page = 3)
        assertEquals(Outcome.Done, engine.sync(user))

        // A reward changes the hero; while that hero is on its way, the Cozy switch is turned on (a mark).
        local.makeHero(gold = 150)
        remote.duringHeroWrite = { now += 1_000; local.hero = marked(local.hero!!) }
        assertEquals(Outcome.Done, engine.sync(user))
        val online1 = db.row("rpg", "hero")!!.data.jsonObject
        assertEquals("the older hero (gold 150, no mark) arrived", "150", online1["gold"]!!.jsonPrimitive.content)
        assertEquals(null, online1["stable"]!!.jsonObject["modes"])
        assertNotEquals("the mark is not counted as sent", local.heroFingerprint(), state.s.hashes["rpg:hero"])

        // The next sync sends the hero with the mark.
        now += 1_000
        assertEquals(Outcome.Done, engine.sync(user))
        val online2 = db.row("rpg", "hero")!!.data.jsonObject
        assertEquals(local.hero!!["stable"]!!.jsonObject["modes"], online2["stable"]!!.jsonObject["modes"])
        assertEquals(local.heroFingerprint(), state.s.hashes["rpg:hero"])
    }
}
