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
import org.junit.Assert.assertTrue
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
        var duringStage: (() -> Unit)? = null
        var duringClaim: (() -> Unit)? = null
        override suspend fun stage(restoreId: String, rows: JsonArray): JsonObject {
            duringStage?.let { duringStage = null; it() }
            return real.stage(restoreId, rows)
        }
        override suspend fun claimHero(device: String, expectedGen: Int, bound: HeroClaim?): JsonObject {
            duringClaim?.let { duringClaim = null; it() }
            return real.claimHero(device, expectedGen, bound)
        }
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

    // ------------------------------------------------------------------ re-review F03-R

    private inner class Phone(user: String, device: String) {
        val db = DbRemote(dbUrl, user)
        val remote = Slow(db)
        val local = MemLocalSave(clock = { now })
        val state = SyncEngineDbTest.MemState()
        private var n = 0
        val engine = SyncEngine(remote, local, state, device, { now }, { "$device-${++n}-${UUID.randomUUID()}" }, page = 3)
        fun onlineModes() = db.row("rpg", "hero")!!.data.jsonObject["stable"]!!.jsonObject["modes"]
        fun localModes() = local.hero!!["stable"]!!.jsonObject["modes"]
    }

    private fun newUser() = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl, it) }

    @Test fun f03R_replaceOnline_aMarkWrittenDuringTheUpload_staysPending_andTheNextSyncSendsIt() = runBlocking {
        val user = newUser()
        val a = Phone(user, "phoneA")
        a.local.makeHero(gold = 100)
        assertEquals(Outcome.Done, a.engine.sync(user))
        a.local.makeHero(gold = 120)
        // "Replace my online profile": while the save is uploaded, the Cozy switch is turned on.
        a.remote.duringStage = { now += 1_000; a.local.hero = marked(a.local.hero!!) }
        assertTrue(a.engine.replaceOnline(user, a.engine.preview { null }) is SyncEngine.Choice.Done)
        assertEquals("the staged hero (no mark) is online", null, a.onlineModes())
        assertNotEquals("the mark is not counted as sent", a.local.heroFingerprint(), a.state.s.hashes["rpg:hero"])
        now += 1_000
        assertEquals(Outcome.Done, a.engine.sync(user))
        assertEquals(a.localModes(), a.onlineModes())
        assertEquals(a.local.heroFingerprint(), a.state.s.hashes["rpg:hero"])
    }

    @Test fun f03R_recoverOnline_aMarkWrittenDuringRecovery_staysPending_andTheNextSyncSendsIt() = runBlocking {
        val user = newUser()
        val a = Phone(user, "phoneA")
        a.local.makeHero(gold = 100)
        assertEquals(Outcome.Done, a.engine.sync(user))
        // A new phone recovers the online profile; while it claims the hero, a mark is written there.
        val b = Phone(user, "phoneB")
        b.remote.duringClaim = { now += 1_000; b.local.hero = marked(b.local.hero!!) }
        assertTrue(b.engine.recoverOnline(user, b.engine.preview { null }) is SyncEngine.Choice.Done)
        assertEquals(null, b.onlineModes())
        assertNotEquals("the mark is not counted as sent", b.local.heroFingerprint(), b.state.s.hashes["rpg:hero"])
        now += 1_000
        assertEquals(Outcome.Done, b.engine.sync(user))
        assertEquals(b.localModes(), b.onlineModes())
        assertEquals(b.local.heroFingerprint(), b.state.s.hashes["rpg:hero"])
    }

    @Test fun f03R_ordinaryUpload_isAcknowledgedForExactlyThePayloadSent() = runBlocking {
        val user = newUser()
        val a = Phone(user, "phoneA")
        a.local.makeHero(gold = 100)
        assertEquals(Outcome.Done, a.engine.sync(user))
        a.local.makeHero(gold = 150)
        // A mark lands exactly when the hero is read for sending: the payload carries it, so it is acknowledged as sent.
        a.local.onHeroCloud = { now += 1_000; a.local.hero = marked(a.local.hero!!) }
        assertEquals(Outcome.Done, a.engine.sync(user))
        assertEquals(a.localModes(), a.onlineModes())
        assertEquals("acknowledged for the exact payload sent", a.local.heroFingerprint(), a.state.s.hashes["rpg:hero"])
    }
}
