package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.HeroSections
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.UUID

/**
 * P7-04c (D745-D748): the phone half of the P7-04b server rules, on the REAL database functions of isolated throwaway
 * PostgreSQL databases ([TestDb]; synthetic users and data only; never the live project):
 * - [guarded]: every migration plus the undeployed P7-04b drafts (the server as it will be after the P7-13 deploy);
 * - [plain]: every migration only (today's server): the bound claim falls back to the B04b claim.
 */
class P704cSyncDbTest {
    companion object {
        private val gName = "hobbies_p704c_g_" + UUID.randomUUID().toString().replace("-", "").take(10)
        private val pName = "hobbies_p704c_p_" + UUID.randomUUID().toString().replace("-", "").take(10)
        lateinit var guarded: String
        lateinit var plain: String
        @BeforeClass @JvmStatic fun setUp() {
            TestDb.require()
            guarded = TestDb.create(gName, listOf("20261217120000_p704b_hero_guards.sql", "20261217120100_p704b_wire2.sql"))
            plain = TestDb.create(pName)
        }
        @AfterClass @JvmStatic fun tearDown() { if (TestDb.url != null) { TestDb.drop(gName); TestDb.drop(pName) } }
    }

    private val t0 = 1_800_000_000_000L
    private var now = t0

    class MemState : StateStore { var s = SyncState(); override fun load() = s; override fun save(s: SyncState) { this.s = s } }

    /** The server with recorded calls and race injections. */
    class Wrap(val db: DbRemote) : Remote by db {
        val claims = mutableListOf<HeroClaim?>()
        val claimAnswers = mutableListOf<String?>()
        val writes = mutableListOf<JsonArray>()
        var duringClaim: (suspend () -> Unit)? = null
        /** Before / after every claim (n = 1, 2, ...): re-armable race injections. */
        var beforeEachClaim: (suspend (Int) -> Unit)? = null
        var afterEachClaim: (suspend (Int) -> Unit)? = null
        var beforeHeroWrite: (suspend () -> Unit)? = null
        var beforeCommit: (suspend () -> Unit)? = null
        /** Turns the written data of one title into one the server can never take (its own `id` disagrees, D601). */
        var corruptItem: String? = null
        var pullOverride: ((Long) -> List<RemoteRow>?)? = null
        override suspend fun claimHero(device: String, expectedGen: Int, bound: HeroClaim?): JsonObject {
            duringClaim?.let { duringClaim = null; it() }
            claims += bound
            beforeEachClaim?.invoke(claims.size)
            return db.claimHero(device, expectedGen, bound).also {
                claimAnswers += it["status"]?.jsonPrimitive?.content
                afterEachClaim?.invoke(claims.size)
            }
        }
        override suspend fun write(writes: JsonArray, atomic: Boolean, opId: String?, opHash: String?, epoch: String?, device: String, heroGen: Int?): JsonObject {
            if (writes.any { it.jsonObject["kind"]?.jsonPrimitive?.content == "rpg" }) beforeHeroWrite?.let { beforeHeroWrite = null; it() }
            val w = JsonArray(writes.map { e ->
                val o = e.jsonObject
                if (corruptItem != null && o["kind"]?.jsonPrimitive?.content == "item" && o["id"]?.jsonPrimitive?.content == corruptItem && o["data"] is JsonObject)
                    JsonObject(o + ("data" to JsonObject(o["data"]!!.jsonObject + ("id" to JsonPrimitive("777777")))))
                else o
            })
            this.writes += w
            return db.write(w, atomic, opId, opHash, epoch, device, heroGen)
        }
        override suspend fun commit(restoreId: String, expectedRev: Long, expectedCount: Int, newEpoch: String, device: String): JsonObject {
            beforeCommit?.let { beforeCommit = null; it() }
            return db.commit(restoreId, expectedRev, expectedCount, newEpoch, device)
        }
        override suspend fun pull(since: Long, limit: Int): List<RemoteRow> = pullOverride?.invoke(since) ?: db.pull(since, limit)
    }

    inner class Dev(val url: String, val user: String, val device: String) {
        val db = DbRemote(url, user)
        val remote = Wrap(db)
        val local = MemLocalSave(clock = { now })
        val store = MemState()
        var engine = make()
        private var ids = 0
        fun make() = SyncEngine(remote, local, store, device, { now }, { "$device-${++ids}-${UUID.randomUUID()}" }, page = 3)
        fun restart() { local.restart(); engine = make() }
        suspend fun sync(): Outcome = engine.sync(user)
        fun hero() = db.row("rpg", "hero")
        suspend fun head() = db.head()
        fun gold(g: Int) { local.hero = JsonObject(local.hero!! + ("gold" to JsonPrimitive(g))) }
    }

    private fun newUser(url: String): String = UUID.randomUUID().toString().also { DbRemote.addUser(url, it) }
    private fun item(id: Long, status: Status = Status.UP_NEXT) =
        Item(id, "Title $id", MediaType.MANGA, Moment.QUICK, status, queueOrder = id.toInt(), chapter = 10, totalChapters = 200, addedAt = t0)
    private fun log(id: Long, itemId: Long) = LogEntry(id, itemId, Moment.QUICK, MediaType.MANGA, t0 + id, 6, 1.0, "PLUS")

    private suspend fun seeded(url: String, user: String, device: String = "phoneA"): Dev {
        val a = Dev(url, user, device)
        (1L..3).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = log(1, 1)
        a.local.makeHero()
        assertEquals(Outcome.Done, a.sync())
        return a
    }

    private fun gold(r: RemoteRow?) = r!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt()
    private fun format(r: RemoteRow?) = r!!.data.jsonObject[HeroSections.FORMAT_KEY]?.jsonPrimitive?.content

    /** A deliberate repair of the online hero (the owner's manual SQL path: `hobbies.rpc = on`, as its writer). */
    private fun repair(url: String, user: String, set: String) = DbRemote.su(url,
        "select set_config('hobbies.rpc', 'on', false); " +
        "select set_config('hobbies.device', coalesce((select hero_writer from public.sync_heads where user_id = '$user'::uuid), ''), false); " +
        "update public.records set data = $set where user_id = '$user'::uuid and kind = 'rpg' and id = 'hero'")

    /** The online hero changes WITHOUT a new change number (triggers off): a phone's knowledge of it is stale then. */
    private fun silently(url: String, user: String, set: String) = DbRemote.su(url,
        "set session_replication_role = replica; " +
        "update public.records set data = $set where user_id = '$user'::uuid and kind = 'rpg' and id = 'hero'")

    private fun newerFormat() = "data || jsonb_build_object('${HeroSections.FORMAT_KEY}', ${HeroSections.HERO_FORMAT + 1})"

    // ------------------------------------------------------------------ D745: the bound writer claim

    @Test fun d745_recoveryClaimIsBoundToTheHeroItRead_theHistoryAndThisAppsFormat() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        val b = Dev(guarded, user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val p = b.engine.preview { null }
        val r = b.engine.recoverOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        val c = b.remote.claims.single()!!
        assertEquals(a.hero()!!.rev, c.heroRev)
        assertEquals(p.epoch, c.epoch)
        assertEquals(HeroSections.HERO_FORMAT, c.heroFormat)
        assertEquals(listOf("claimed"), b.remote.claimAnswers)
        assertEquals("phoneB", b.head()["heroWriter"]!!.jsonPrimitive.content)
        assertFalse(b.engine.state.heroElsewhere)
    }

    @Test fun d745_oldWriterSendsANewerHeroBeforeTheClaim_changed_thenTakenAndClaimedOnIt() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        a.gold(100); assertEquals(Outcome.Done, a.sync())
        val b = Dev(guarded, user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val p = b.engine.preview { null }
        b.remote.duringClaim = { a.gold(150); assertEquals(Outcome.Done, a.sync()) }
        val r = b.engine.recoverOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals("the server refused the first claim (the hero moved)", listOf("changed", "claimed"), b.remote.claimAnswers)
        assertEquals("bound to the newer hero the second time", a.hero()!!.rev, b.remote.claims.last()!!.heroRev)
        assertEquals(150, b.local.hero!!["gold"]!!.jsonPrimitive.content.toInt())
        assertEquals(Outcome.Done, b.sync())
        assertEquals("never rolled back online", 150, gold(b.hero()))
        assertEquals("phoneB", b.head()["heroWriter"]!!.jsonPrimitive.content)
    }

    @Test fun d745_newerFormatBeforeTheClaim_serverAnswersNewer_nothingClaimedNothingOverwritten() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        val b = Dev(guarded, user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val p = b.engine.preview { null }
        b.remote.duringClaim = { repair(guarded, user, newerFormat()) }
        val r = b.engine.recoverOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done && r.message.contains("newer version"))
        assertEquals(listOf("newer"), b.remote.claimAnswers)
        assertEquals("the writer role stays where it was", "phoneA", b.head()["heroWriter"]!!.jsonPrimitive.content)
        assertTrue(b.engine.state.heroNewer); assertTrue(b.local.heroRO)
        val rev = b.hero()!!.rev
        b.gold(5); assertEquals(Outcome.Done, b.sync())
        assertEquals("never written over", rev, b.hero()!!.rev)
        assertEquals("${HeroSections.HERO_FORMAT + 1}", format(b.hero()))
    }

    @Test fun d745_anotherPhoneClaimsFirst_theRecoveryShowsTheHeroButNeverWritesIt() = runBlocking {
        val user = newUser(guarded); seeded(guarded, user)
        val b = Dev(guarded, user, "phoneB")
        val c = Dev(guarded, user, "phoneC")
        assertEquals(Outcome.Needs("recovery"), b.sync()); assertEquals(Outcome.Needs("recovery"), c.sync())
        val pb = b.engine.preview { null }; val pc = c.engine.preview { null }
        assertTrue(c.engine.recoverOnline(user, pc) is SyncEngine.Choice.Done)
        val r = b.engine.recoverOnline(user, pb)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done && r.message.contains("another phone"))
        assertEquals("phoneC", b.head()["heroWriter"]!!.jsonPrimitive.content)
        assertTrue(b.engine.state.heroElsewhere); assertTrue(b.local.heroRO)
    }

    @Test fun d745_todaysServerWithoutTheBoundClaim_fallsBackToTheB04bClaim() = runBlocking {
        val user = newUser(plain); seeded(plain, user)
        val b = Dev(plain, user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val r = b.engine.recoverOnline(user, b.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals("one bound try (no such function), then the B04b claim", 2, b.remote.claims.size)
        assertTrue(b.remote.claims[0] != null); assertNull(b.remote.claims[1])
        assertEquals(listOf("claimed"), b.remote.claimAnswers)
        assertEquals("phoneB", b.head()["heroWriter"]!!.jsonPrimitive.content)
    }

    // ------------------------------------------------------------------ D746: refusals end, never loop

    @Test fun d746_heroWriteRefusedAsOlderThanOnline_blocksLikeAPull_neverResent() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        // The online hero becomes a newer app's without a new change number: this phone's base still matches, so the
        // server answers `invalid` (P7-04b D602), not `conflict`.
        silently(guarded, user, newerFormat())
        a.gold(321)
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.engine.state.heroNewer); assertTrue(a.local.heroRO)
        assertTrue(a.engine.state.notes.contains(SyncEngine.NEWER_NOTE))
        assertEquals("${HeroSections.HERO_FORMAT + 1}", format(a.hero()))
        assertFalse(gold(a.hero()) == 321)
        val heroWrites = a.remote.writes.count { w -> w.any { it.jsonObject["id"]?.jsonPrimitive?.content == "hero" } }
        assertEquals(Outcome.Done, a.sync()); assertEquals(Outcome.Done, a.sync())
        assertEquals("never resent", heroWrites, a.remote.writes.count { w -> w.any { it.jsonObject["id"]?.jsonPrimitive?.content == "hero" } })
    }

    @Test fun d746_replaceRefusedForANewerOnlineHero_endsThePendingReplacement() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        a.local.store.items[2] = a.local.store.items[2]!!.copy(title = "Mine")
        val p = a.engine.preview { null }
        a.remote.beforeCommit = { silently(guarded, user, newerFormat()) }
        val r = a.engine.replaceOnline(user, p)
        assertEquals(SyncEngine.Choice.Failed(SyncEngine.NEWER_REFUSED), r)
        assertNull("not retried on every sync", a.engine.state.pendingReplace)
        assertTrue(a.engine.state.heroNewer)
        assertEquals("${HeroSections.HERO_FORMAT + 1}", format(a.hero()))
        assertEquals("nothing replaced", "Title 2", CloudRows.itemOf(a.db.row("item", "2")!!.data, 2)!!.title)
        assertEquals(Outcome.Done, a.sync())
    }

    @Test fun d746_aRowTheServerCanNeverTake_isNotResentUntilItChanges_thenClears() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        a.remote.corruptItem = "2"
        a.local.store.items[2] = a.local.store.items[2]!!.copy(title = "Edit one")
        assertEquals(Outcome.Done, a.sync())
        assertTrue("item:2" in a.engine.state.refused)
        assertEquals(1, a.engine.state.notes.count { it == SyncEngine.ROW_REFUSED })
        fun sentItem2() = a.remote.writes.sumOf { w -> w.count { it.jsonObject["kind"]?.jsonPrimitive?.content == "item" && it.jsonObject["id"]?.jsonPrimitive?.content == "2" } }
        val n = sentItem2()
        assertEquals(Outcome.Done, a.sync()); assertEquals(Outcome.Done, a.sync())
        assertEquals("the same refused write is not sent again", n, sentItem2())
        // Other titles keep syncing.
        a.local.store.items[3] = a.local.store.items[3]!!.copy(title = "Three here")
        assertEquals(Outcome.Done, a.sync())
        assertEquals("Three here", CloudRows.itemOf(a.db.row("item", "3")!!.data, 3)!!.title)
        // Changed here: tried once more (still refused, recorded again, no repeated note).
        a.local.store.items[2] = a.local.store.items[2]!!.copy(title = "Edit two")
        assertEquals(Outcome.Done, a.sync())
        assertEquals(n + 1, sentItem2())
        assertEquals(1, a.engine.state.notes.count { it == SyncEngine.ROW_REFUSED })
        // Taken once the server can: the refusal is forgotten.
        a.remote.corruptItem = null
        a.local.store.items[2] = a.local.store.items[2]!!.copy(title = "Edit three")
        assertEquals(Outcome.Done, a.sync())
        assertEquals("Edit three", CloudRows.itemOf(a.db.row("item", "2")!!.data, 2)!!.title)
        assertFalse("item:2" in a.engine.state.refused)
    }

    // ------------------------------------------------------------------ D747: the pull cursor never moves back

    @Test fun d747_anAnswerWithAnOlderRow_isRefusedWhole_cursorAndRowsUntouched() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        assertEquals(Outcome.Done, a.sync()) // the first upload's own rows come back with the next pull
        val rev = a.engine.state.rev
        assertTrue(rev > 1)
        val old = a.db.row("item", "2")!!
        val revs = a.engine.state.revs
        var served = false
        a.remote.pullOverride = { since -> if (!served && since == rev) { served = true; listOf(old.copy(rev = 1, data = JsonObject(old.data.jsonObject + ("title" to JsonPrimitive("Old"))))) } else null }
        val r = a.sync()
        assertTrue(r.toString(), r is Outcome.Failed && r.why.contains("can't be read"))
        assertEquals("cursor unchanged", rev, a.engine.state.rev)
        assertEquals("no row's change number lowered", revs, a.engine.state.revs)
        assertEquals("Title 2", a.local.store.items[2]!!.title)
        assertEquals(Outcome.Done, a.sync())
    }

    // ------------------------------------------------------------------ D748: P7-04a-8 / -9

    @Test fun d748_aFailedTakeOnceReadableSaysSo_once() = runBlocking {
        val user = newUser(plain); val a = seeded(plain, user)
        repair(plain, user, newerFormat())
        repair(plain, user, "data || '{\"name\":\"Newer\"}'::jsonb")
        assertEquals(Outcome.Done, a.sync()); assertTrue(a.engine.state.heroNewer)
        repair(plain, user, "data || jsonb_build_object('${HeroSections.FORMAT_KEY}', ${HeroSections.HERO_FORMAT})")
        a.local.heroReplaceFails = true
        assertEquals(Outcome.Done, a.sync()); assertEquals(Outcome.Done, a.sync())
        assertTrue(a.engine.state.heroNewer)
        assertEquals(1, a.engine.state.notes.count { it == SyncEngine.TAKE_FAILED })
        a.local.heroReplaceFails = false
        assertEquals(Outcome.Done, a.sync())
        assertFalse(a.engine.state.heroNewer)
        assertEquals("Newer", a.local.hero!!["name"]!!.jsonPrimitive.content)
    }

    @Test fun d748_aSetAsideHeroRowThatIsGoneCompletely_leavesTheList_theBlockStays() = runBlocking {
        val user = newUser(plain); val a = seeded(plain, user)
        repair(plain, user, newerFormat())
        repair(plain, user, "data || '{\"name\":\"Newer\"}'::jsonb")
        assertEquals(Outcome.Done, a.sync())
        assertTrue("rpg:hero" in a.engine.state.unreadable)
        DbRemote.su(plain, "delete from public.records where user_id = '$user'::uuid and kind = 'rpg' and id = 'hero'")
        assertEquals(Outcome.Done, a.sync())
        assertFalse("rpg:hero" in a.engine.state.unreadable)
        assertTrue("still blocked (fail closed)", a.engine.state.heroNewer)
        assertTrue(a.local.heroRO)
    }

    // ------------------------------------------------------------------ review fixes (round 1)

    @Test fun fix_claimLoop_heroMovesThreeTimes_keptByAnotherPhone_newestTakenHere_neverOverwritten() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        val b = Dev(guarded, user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val p = b.engine.preview { null }
        b.remote.beforeEachClaim = { n -> a.gold(200 + n); assertEquals(Outcome.Done, a.sync()) }
        val r = b.engine.recoverOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done && r.message.contains("another phone"))
        assertEquals(listOf("changed", "changed", "changed"), b.remote.claimAnswers)
        assertEquals("phoneA", b.head()["heroWriter"]!!.jsonPrimitive.content)
        assertTrue(b.engine.state.heroElsewhere); assertTrue(b.local.heroRO)
        assertEquals("the newest hero read before the last claim", 202, b.local.hero!!["gold"]!!.jsonPrimitive.content.toInt())
        assertEquals(203, gold(b.hero()))
        b.remote.beforeEachClaim = null
        assertEquals(Outcome.Done, b.sync())
        assertEquals("shown, never written", 203, gold(b.hero())); assertEquals(203, b.local.hero!!["gold"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun fix_claimLoop_theReReadHeroIsFromANewerApp_blockedNothingClaimed() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        val b = Dev(guarded, user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val p = b.engine.preview { null }
        b.remote.beforeEachClaim = { n -> if (n == 1) { a.gold(301); assertEquals(Outcome.Done, a.sync()) } }
        b.remote.afterEachClaim = { n -> if (n == 1) repair(guarded, user, newerFormat()) }
        val r = b.engine.recoverOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done && r.message.contains("newer version"))
        assertEquals(1, b.remote.claims.size)
        assertTrue(b.engine.state.heroNewer); assertTrue(b.local.heroRO)
        assertEquals("phoneA", b.head()["heroWriter"]!!.jsonPrimitive.content)
        assertEquals("${HeroSections.HERO_FORMAT + 1}", format(b.hero()))
    }

    @Test fun fix_claimLoop_takingTheNewerHeroFails_recoveryWaits_nothingClaimed() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        val b = Dev(guarded, user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val p = b.engine.preview { null }
        b.remote.beforeEachClaim = { n -> if (n == 1) { a.gold(401); assertEquals(Outcome.Done, a.sync()) } }
        b.remote.afterEachClaim = { n -> if (n == 1) b.local.heroReplaceFails = true }
        val r = b.engine.recoverOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Failed)
        assertEquals("recovery", b.engine.state.needs)
        assertEquals("phoneA", b.head()["heroWriter"]!!.jsonPrimitive.content)
        assertEquals(401, gold(b.hero()))
    }

    @Test fun fix_claimLoop_theSaveHistoryChanged_notRetried_notTheWriter() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        val b = Dev(guarded, user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val p = b.engine.preview { null }
        b.remote.beforeEachClaim = { n -> if (n == 1) assertTrue(a.engine.replaceOnline(user, a.engine.preview { null }) is SyncEngine.Choice.Done) }
        val r = b.engine.recoverOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done && r.message.contains("another phone"))
        assertEquals(listOf("changed"), b.remote.claimAnswers)
        assertEquals("phoneA", b.head()["heroWriter"]!!.jsonPrimitive.content)
        assertEquals("the new history is noticed on the next sync", Outcome.Needs("epoch"), b.sync())
    }

    @Test fun fix_refusalsAreForgottenWhenAWholeProfileIsTakenOver() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        a.remote.corruptItem = "2"
        a.local.store.items[2] = a.local.store.items[2]!!.copy(title = "Edit one")
        assertEquals(Outcome.Done, a.sync())
        assertTrue("item:2" in a.engine.state.refused)
        a.remote.corruptItem = null
        assertTrue(a.engine.replaceOnline(user, a.engine.preview { null }) is SyncEngine.Choice.Done)
        assertTrue(a.engine.state.refused.isEmpty())
        assertEquals("Edit one", CloudRows.itemOf(a.db.row("item", "2")!!.data, 2)!!.title)
    }

    @Test fun fix_aRefusedCurrentPickIsNotRemembered_itsRefusalCanDependOnTheCall() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        a.remote.corruptItem = "1" // title 1 is the current pick (ACTIVE)
        a.local.store.items[1] = a.local.store.items[1]!!.copy(title = "Pick edited")
        assertEquals(Outcome.Done, a.sync())
        assertFalse("item:1" in a.engine.state.refused)
        a.remote.corruptItem = null
        assertEquals(Outcome.Done, a.sync())
        assertEquals("sent again without a change here", "Pick edited", CloudRows.itemOf(a.db.row("item", "1")!!.data, 1)!!.title)
    }

    @Test fun fix_heroChangesHeldBackWhileBlocked_areKeptInARecoveryCopyBeforeTheTake() = runBlocking {
        val user = newUser(plain); val a = seeded(plain, user)
        repair(plain, user, newerFormat())
        repair(plain, user, "data || '{\"name\":\"Newer\"}'::jsonb")
        assertEquals(Outcome.Done, a.sync()); assertTrue(a.engine.state.heroNewer)
        a.gold(777) // made here while blocked, never sent
        repair(plain, user, "data || jsonb_build_object('${HeroSections.FORMAT_KEY}', ${HeroSections.HERO_FORMAT})")
        assertEquals(Outcome.Done, a.sync())
        assertFalse(a.engine.state.heroNewer)
        val copy = a.local.copies.entries.single { it.key.startsWith("hero-not-sent-") }
        assertTrue(copy.value.contains("777"))
        assertTrue(a.engine.state.notes.contains(SyncEngine.HELD_BACK_COPY))
        assertEquals("Newer", a.local.hero!!["name"]!!.jsonPrimitive.content)
    }

    // ------------------------------------------------------------------ the P7-04a phone flows on the guarded server

    @Test fun guarded_normalWritesAndTheViewStillWork() = runBlocking {
        val user = newUser(guarded); val a = seeded(guarded, user)
        a.gold(444); assertEquals(Outcome.Done, a.sync())
        assertEquals(444, gold(a.hero()))
        val read = a.db.heroRead()
        assertEquals(read.toString(), "true", read["fresh"]?.jsonPrimitive?.content)
        assertEquals("phoneA", a.head()["heroWriter"]!!.jsonPrimitive.content)
        assertTrue(a.head()["rev"]!!.jsonPrimitive.long > 0)
    }
}
