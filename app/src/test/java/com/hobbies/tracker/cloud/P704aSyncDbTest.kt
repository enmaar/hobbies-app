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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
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
 * P7-04a (design §4.2–§4.4; AC3, AC4, AC5, AC8) on the REAL database functions of an isolated throwaway PostgreSQL
 * database ([TestDb]; synthetic users and data only; never the live project): the hero format gate on all three replace
 * paths, the `rpg/hero_view` writes, retries and the freshness rule, including 20 seeded interleavings.
 */
class P704aSyncDbTest {
    companion object {
        private val name = "hobbies_p704a_" + UUID.randomUUID().toString().replace("-", "").take(12)
        lateinit var dbUrl: String
        @BeforeClass @JvmStatic fun setUp() { TestDb.require(); dbUrl = TestDb.create(name) }
        @AfterClass @JvmStatic fun tearDown() { if (TestDb.url != null) TestDb.drop(name) }
    }

    private val t0 = 1_800_000_000_000L
    private var now = t0

    class MemState : StateStore { var s = SyncState(); override fun load() = s; override fun save(s: SyncState) { this.s = s } }

    /** The server, with an optional fault: [refuseView] turns the view write into one the server refuses ('invalid'). */
    class Wrap(val db: DbRemote) : Remote by db {
        var refuseView = false
        var writes = mutableListOf<JsonArray>()
        /** Runs right before every hero write (race injection between the phone's read and its write). */
        var beforeHeroWrite: (suspend () -> Unit)? = null
        /** Runs once right before the writer claim (race injection between a recovery's read and its claim). */
        var duringClaim: (suspend () -> Unit)? = null
        override suspend fun claimHero(device: String, expectedGen: Int, bound: HeroClaim?): JsonObject {
            duringClaim?.let { duringClaim = null; it() }
            return db.claimHero(device, expectedGen, bound)
        }
        override suspend fun write(writes: JsonArray, atomic: Boolean, opId: String?, opHash: String?, epoch: String?, device: String, heroGen: Int?): JsonObject {
            if (writes.any { it.jsonObject["kind"]?.jsonPrimitive?.content == "rpg" }) beforeHeroWrite?.invoke()
            val w = if (!refuseView) writes else JsonArray(writes.map { e -> val o = e.jsonObject; if (o["id"]?.jsonPrimitive?.content == HeroView.ID) JsonObject(o + ("mode" to JsonPrimitive("merge"))) else o })
            this.writes += w
            return db.write(w, atomic, opId, opHash, epoch, device, heroGen)
        }
    }

    inner class Dev(val user: String, val device: String) {
        val db = DbRemote(dbUrl, user)
        val remote = Wrap(db)
        val local = MemLocalSave(clock = { now })
        val store = MemState()
        var engine = make()
        private var ids = 0
        fun make() = SyncEngine(remote, local, store, device, { now }, { "$device-${++ids}-${UUID.randomUUID()}" }, page = 3)
        fun restart() { local.restart(); engine = make() }
        suspend fun sync(): Outcome = engine.sync(user)
        fun hero() = db.row("rpg", "hero")
        fun view() = db.row("rpg", HeroView.ID)
        suspend fun head() = db.head()
        /** What a reader shows now (the freshness rule on the rows as they are). */
        suspend fun shown(): HeroView.Shown {
            val h = head(); val hr = hero(); val vr = view()
            return HeroView.shown(hr?.takeIf { !it.deleted }?.rev, hr?.data, vr?.takeIf { !it.deleted }?.rev, vr?.data, h["heroGen"]!!.jsonPrimitive.longOrNull ?: 0, h["epoch"]?.jsonPrimitive?.contentOrNull)
        }
        fun gold(g: Int) { local.hero = JsonObject(local.hero!! + ("gold" to JsonPrimitive(g))) }
    }

    private fun newUser(): String = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl, it) }
    private fun item(id: Long, status: Status = Status.UP_NEXT) =
        Item(id, "Title $id", MediaType.MANGA, Moment.QUICK, status, queueOrder = id.toInt(), chapter = 10, totalChapters = 200, addedAt = t0)
    private fun log(id: Long, itemId: Long) = LogEntry(id, itemId, Moment.QUICK, MediaType.MANGA, t0 + id, 6, 1.0, "PLUS")

    private suspend fun seeded(user: String, device: String = "phoneA"): Dev {
        val a = Dev(user, device)
        (1L..3).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = log(1, 1)
        a.local.makeHero()
        assertEquals(Outcome.Done, a.sync())
        return a
    }

    /** A fresh view must be exactly the one built from the hero row online for the head's generation and history. */
    private suspend fun assertHonest(d: Dev) {
        val s = d.shown()
        if (s is HeroView.Shown.Fresh) {
            val h = d.head()
            val heroRev = s.view["heroRev"]?.jsonPrimitive?.contentOrNull?.toLong()
            val built = HeroView.build(d.hero()!!.data as JsonObject, h["heroGen"]!!.jsonPrimitive.content.toInt(), h["epoch"]?.jsonPrimitive?.contentOrNull, heroRev)
            assertEquals("a fresh view shows exactly the online hero", built, s.view)
        } else assertTrue("never nothing while a hero is online: $s", s is HeroView.Shown.Updating || s is HeroView.Shown.OlderApp)
    }

    /** Superuser change of the online hero row, as its writer device (the server ignores hero writes from anyone else). */
    private fun asWriter(user: String, set: String) = DbRemote.su(dbUrl,
        "select set_config('hobbies.device', coalesce((select hero_writer from public.sync_heads where user_id = '$user'::uuid), ''), false); " +
        "update public.records set data = $set where user_id = '$user'::uuid and kind = 'rpg' and id = 'hero'")

    private fun setOnline(user: String, key: String, value: String) = asWriter(user, "data || jsonb_build_object('$key', '$value'::jsonb)")

    // ------------------------------------------------------------------ AC4/AC5: writes, freshness, retries

    @Test fun ac4_firstWrite_heroAndViewInOneCall_viewAfterHero_freshForTheNewGeneration() = runBlocking {
        val a = seeded(newUser())
        val hero = a.hero()!!; val view = a.view()!!
        assertTrue("view rev above hero rev", view.rev > hero.rev)
        // The first hero write claimed the writer role and raised the generation in that call; the view was refreshed once.
        assertEquals(a.head()["heroGen"]!!.jsonPrimitive.content.toLong(), view.data.jsonObject["heroGen"]!!.jsonPrimitive.content.toLong())
        assertTrue(a.shown() is HeroView.Shown.Fresh)
        assertHonest(a)
        // One atomic call held both rows, hero first.
        val pair = a.remote.writes.first { w -> w.any { it.jsonObject["id"]?.jsonPrimitive?.content == HeroView.ID } }
        assertEquals(listOf("hero", HeroView.ID), pair.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        // Nothing changed: nothing more is written.
        val n = a.remote.writes.size
        assertEquals(Outcome.Done, a.sync())
        assertEquals(n, a.remote.writes.size)
        // A hero change: hero + view again, fresh.
        a.gold(777); assertEquals(Outcome.Done, a.sync())
        assertEquals(777, a.hero()!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt())
        assertTrue(a.shown() is HeroView.Shown.Fresh); assertHonest(a)
    }

    @Test fun ac4_replaceMyOnlineProfile_newEpochAndGeneration_updatingUntilTheViewOnlyRefresh() = runBlocking {
        val user = newUser(); val a = seeded(user)
        val p = a.engine.preview { null }
        val r = a.engine.replaceOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        // The profile has a new history and generation; the old view no longer counts (never stale numbers, never nothing).
        assertTrue(a.shown() is HeroView.Shown.Updating); assertHonest(a)
        val heroRev = a.hero()!!.rev
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.shown() is HeroView.Shown.Fresh); assertHonest(a)
        assertEquals("view-only: the hero was not written again", heroRev, a.hero()!!.rev)
    }

    @Test fun ac5_lostAnswerAfterTheWrite_conflictOnBothRows_convergesOnTheNextTry() = runBlocking {
        val a = seeded(newUser())
        a.gold(301)
        a.db.fail = { c -> if (c == "hobbies_write") "after" else null }
        val r = a.sync()
        assertTrue(r is Outcome.Failed && r.offline)
        a.db.fail = null
        // Applied but not acknowledged: the next try sends both with old bases, gets 'conflict' on both, patches both, converges.
        assertTrue(a.shown() is HeroView.Shown.Fresh || a.shown() is HeroView.Shown.Updating); assertHonest(a)
        a.restart()
        assertEquals(Outcome.Done, a.sync())
        assertEquals(301, a.hero()!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt())
        assertTrue(a.shown() is HeroView.Shown.Fresh); assertHonest(a)
        val n = a.remote.writes.size
        assertEquals(Outcome.Done, a.sync()); assertEquals("settled", n, a.remote.writes.size)
    }

    @Test fun ac5_aRefusedViewNeverHoldsTheHeroBack_heroSentAlone_noteKept_thenTheViewCatchesUp() = runBlocking {
        val a = seeded(newUser())
        a.remote.refuseView = true
        a.gold(555)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(555, a.hero()!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt())
        assertTrue(a.engine.state.notes.last().contains("display row"))
        // The hero is newer than its view now: readers show the hero summary, labelled.
        assertTrue(a.shown() is HeroView.Shown.Updating); assertHonest(a)
        assertEquals(1, a.engine.state.notes.count { it == SyncEngine.VIEW_REFUSED })
        a.remote.refuseView = false
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.shown() is HeroView.Shown.Fresh); assertHonest(a)
    }

    @Test fun ac5_aDeletedViewRowNeverHoldsTheHeroBack_heroSentAlone() = runBlocking {
        // Review round 1 (A MAJOR-2 / B minor 4): a tombstoned view row answers "deleted" for the whole atomic pair.
        val user = newUser(); val a = seeded(user)
        DbRemote.su(dbUrl, "select set_config('hobbies.device', coalesce((select hero_writer from public.sync_heads where user_id = '$user'::uuid), ''), false); " +
            "update public.records set deleted = true where user_id = '$user'::uuid and kind = 'rpg' and id = '${HeroView.ID}'")
        assertTrue(a.view()!!.deleted)
        a.gold(777)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(777, a.hero()!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt())
        assertTrue(a.engine.state.notes.any { it == SyncEngine.VIEW_REFUSED })
        assertFalse("never a fresh view from a deleted row", a.shown() is HeroView.Shown.Fresh)
        a.gold(778); assertEquals(Outcome.Done, a.sync())
        assertEquals("keeps sending the hero", 778, a.hero()!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun ac1_theWriterPullsAStaleOwnHeroRow_neverReplacesItsHero_nextChangeOverwritesIt() = runBlocking {
        // Review round 1 (B minor 1): the property the retired merge tests guarded, now at the engine level.
        val user = newUser(); val a = seeded(user)
        a.gold(300); assertEquals(Outcome.Done, a.sync())
        asWriter(user, "data || '{\"gold\":5,\"name\":\"Old copy\"}'::jsonb")
        assertEquals(Outcome.Done, a.sync())
        assertEquals("the phone's hero is untouched", 300, a.local.hero!!["gold"]!!.jsonPrimitive.content.toInt())
        assertEquals("Hero", a.local.hero!!["name"]!!.jsonPrimitive.content)
        a.gold(301); assertEquals(Outcome.Done, a.sync())
        val online = a.hero()!!.data.jsonObject
        assertEquals(301, online["gold"]!!.jsonPrimitive.content.toInt()); assertEquals("Hero", online["name"]!!.jsonPrimitive.content)
        assertHonest(a)
    }

    @Test fun ac3_replaceMyOnlineProfile_refusesANewerHeroItHasNotSeenYet() = runBlocking {
        // Review round 1 (B minor 3): first contact (no heroNewer yet) still never writes over a newer hero.
        val user = newUser(); seeded(user)
        setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT + 1}")
        val c = Dev(user, "phoneC"); c.local.makeHero()
        val r = c.engine.replaceOnline(user, c.engine.preview { null })
        assertTrue("refused: $r", r is SyncEngine.Choice.Failed && r.message == SyncEngine.NEWER_REFUSED)
        assertEquals("${HeroSections.HERO_FORMAT + 1}", c.hero()!!.data.jsonObject[HeroSections.FORMAT_KEY]!!.jsonPrimitive.content)
    }

    // ------------------------------------------------------------------ ChatGPT closeout (F01, F02, F07)

    private fun gold(r: RemoteRow?) = r!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt()

    @Test fun f01_oldWriterSendsANewerHeroBetweenTheRecoveryReadAndTheClaim_theNewOneIsTaken() = runBlocking {
        val user = newUser(); val a = seeded(user)
        a.gold(100); assertEquals(Outcome.Done, a.sync())
        val b = Dev(user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val p = b.engine.preview { null }
        // Phone A earns more and sends it after B read the profile, before B claims (the generation is unchanged).
        // It also sends a new session (sent before its hero): B must still receive it (internal re-check B1).
        b.remote.duringClaim = { a.local.store.logs[2] = log(2, 1); a.gold(150); assertEquals(Outcome.Done, a.sync()) }
        val r = b.engine.recoverOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        assertEquals("B holds the newer hero", 150, b.local.hero!!["gold"]!!.jsonPrimitive.content.toInt())
        assertEquals(Outcome.Done, b.sync())
        assertEquals("never rolled back online", 150, gold(b.hero()))
        assertNotNull("the old writer's session sent during the race is on B", a.db.row("log", "2")); assertNotNull(b.local.store.logs[2])
        assertEquals("phoneB", b.head()["heroWriter"]!!.jsonPrimitive.content)
        // A learns it lost the hero and shows B's (the same 150).
        assertEquals(Outcome.Done, a.sync()); assertTrue(a.engine.state.heroElsewhere)
        assertEquals(150, a.local.hero!!["gold"]!!.jsonPrimitive.content.toInt())
        assertHonest(b)
    }

    @Test fun f01_oldWriterSendsANewerFormatBetweenTheReadAndTheClaim_neverTakenNeverOverwritten() = runBlocking {
        val user = newUser(); val a = seeded(user)
        val b = Dev(user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        val p = b.engine.preview { null }
        b.remote.duringClaim = { a.gold(170); assertEquals(Outcome.Done, a.sync()); setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT + 1}") }
        val r = b.engine.recoverOnline(user, p)
        assertTrue(r.toString(), r is SyncEngine.Choice.Done && r.message.contains("newer version"))
        assertTrue(b.engine.state.heroNewer); assertTrue(b.local.heroRO)
        val rev = b.hero()!!.rev
        b.gold(5); assertEquals(Outcome.Done, b.sync())
        assertEquals("never written over", rev, b.hero()!!.rev)
        assertEquals("${HeroSections.HERO_FORMAT + 1}", b.hero()!!.data.jsonObject[HeroSections.FORMAT_KEY]!!.jsonPrimitive.content)
        // Once that hero reads (an update that knows its format), B takes A's 170, never sends its held-back copy over it.
        setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT}")
        assertEquals(Outcome.Done, b.sync())
        assertFalse(b.engine.state.heroNewer); assertFalse(b.local.heroRO)
        assertEquals(170, b.local.hero!!["gold"]!!.jsonPrimitive.content.toInt())
        assertEquals(Outcome.Done, b.sync())
        assertEquals(170, gold(b.hero()))
    }

    @Test fun f02_firstRunAfterTheUpdate_cursorAlreadyPastANewerHero_itIsFoundBeforeAnythingIsSent() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT + 1}")
        val rev = a.hero()!!.rev
        // As an app from before P7-04a left it: the cursor already past that hero row, no format check yet.
        a.store.s = a.store.s.copy(rev = a.head()["rev"]!!.jsonPrimitive.long, heroChecked = false, heroNewer = false)
        a.restart(); a.gold(999)
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.engine.state.heroNewer); assertTrue(a.engine.state.heroChecked); assertTrue(a.local.heroRO)
        assertTrue("rpg:hero" in a.engine.state.unreadable)
        assertEquals("never written over", rev, a.hero()!!.rev)
        // Checked once: later syncs don't read it again by this path (the unreadable list keeps watching it).
        assertEquals(Outcome.Done, a.sync()); assertEquals(rev, a.hero()!!.rev)
    }

    @Test fun f02_aConflictAnswerWithANewerHero_isNeverRetriedOver() = runBlocking {
        val user = newUser(); val a = seeded(user)
        a.gold(222)
        // Between the phone's pull and its hero write, the online hero becomes a newer app's (rev moves: conflict).
        a.remote.beforeHeroWrite = { a.remote.beforeHeroWrite = null; setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT + 2}") }
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.engine.state.heroNewer); assertTrue(a.local.heroRO)
        assertEquals("${HeroSections.HERO_FORMAT + 2}", a.hero()!!.data.jsonObject[HeroSections.FORMAT_KEY]!!.jsonPrimitive.content)
        assertFalse("not overwritten", gold(a.hero()) == 222)
        val heroWrites = a.remote.writes.count { w -> w.any { it.jsonObject["id"]?.jsonPrimitive?.content == "hero" } }
        assertEquals(Outcome.Done, a.sync())
        assertEquals("no hero write while blocked", heroWrites, a.remote.writes.count { w -> w.any { it.jsonObject["id"]?.jsonPrimitive?.content == "hero" } })
    }

    @Test fun f07_aConflictThatKeepsComing_isReportedNotSilent_andTheNextSyncSends() = runBlocking {
        val user = newUser(); val a = seeded(user)
        a.gold(333)
        var n = 0
        a.remote.beforeHeroWrite = { n++; asWriter(user, "data || jsonb_build_object('shards', $n)") }
        val r = a.sync()
        assertTrue("reported: $r", r is Outcome.Failed)
        assertTrue(n >= 3)
        assertFalse("never counted as sent", a.engine.state.hashes["rpg:hero"] == a.local.heroFingerprint())
        a.remote.beforeHeroWrite = null
        assertEquals(Outcome.Done, a.sync())
        assertEquals(333, gold(a.hero()))
        assertTrue(a.shown() is HeroView.Shown.Fresh); assertHonest(a)
    }

    @Test fun f07_theViewRefusedNote_onlyOnceTheHeroWasConfirmed() = runBlocking {
        val user = newUser(); val a = seeded(user)
        a.remote.refuseView = true
        a.gold(444)
        // The hero-alone retry fails (connection lost after the refusal): no note claims the hero was sent.
        var calls = 0
        a.remote.beforeHeroWrite = { if (++calls == 2) a.db.fail = { c -> if (c == "hobbies_write") "before" else null } }
        val r = a.sync()
        assertTrue("$r", r is Outcome.Failed)
        a.db.fail = null; a.remote.beforeHeroWrite = null
        assertFalse(a.engine.state.notes.any { it == SyncEngine.VIEW_REFUSED })
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.engine.state.notes.any { it == SyncEngine.VIEW_REFUSED })
        assertEquals(444, gold(a.hero()))
    }

    @Test fun ac4_twentyInterleavings_neverAFalseFresh_alwaysConverges() = runBlocking {
        for (seed in 0 until 20) {
            val user = newUser(); val a = seeded(user)
            val rnd = java.util.Random(seed.toLong())
            repeat(8) { step ->
                when (rnd.nextInt(6)) {
                    0 -> a.gold(1000 + seed * 10 + step)
                    1 -> { a.gold(2000 + step); a.db.fail = { c -> if (c == "hobbies_write") "after" else null }; a.sync(); a.db.fail = null }
                    2 -> { a.db.fail = { c -> if (c == "hobbies_write") "before" else null }; a.sync(); a.db.fail = null }
                    3 -> { val p = a.engine.preview { null }; a.engine.replaceOnline(user, p) }
                    4 -> a.restart()
                    else -> { a.remote.refuseView = rnd.nextBoolean(); a.gold(3000 + step); a.sync(); a.remote.refuseView = false }
                }
                assertHonest(a)
                a.sync()
                assertHonest(a)
            }
            a.remote.refuseView = false; a.db.fail = null
            assertEquals("seed $seed", Outcome.Done, a.sync())
            assertEquals("seed $seed converges", HeroView.Shown.Fresh::class, a.shown()::class)
            assertHonest(a)
            assertEquals("seed $seed: the online hero is this phone's", a.local.hero!!["gold"], a.hero()!!.data.jsonObject["gold"])
        }
    }

    // ------------------------------------------------------------------ AC3: the format gate on all three replace paths

    @Test fun ac3_pull_aNewerHeroIsNeverTaken_flagSurvivesRestarts_andBlocksPushesEvenAsTheWriter() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT + 1}")
        // Another hero change makes the online row arrive on the next pull (the server's rev moves).
        asWriter(user, "data || '{\"name\":\"Newer\"}'::jsonb")
        val heroRev = a.hero()!!.rev
        a.gold(999)
        a.local.store.items[2] = a.local.store.items[2]!!.copy(title = "Renamed here")
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.engine.state.heroNewer)
        assertTrue("rpg:hero" in a.engine.state.unreadable)
        assertTrue(a.engine.state.notes.any { it == SyncEngine.NEWER_NOTE })
        assertEquals("never uploaded over it", heroRev, a.hero()!!.rev)
        assertEquals("Hero", a.local.hero!!["name"]!!.jsonPrimitive.content) // never replaced
        assertTrue(a.local.heroRO)
        // Titles keep syncing.
        assertEquals("Renamed here", CloudRows.itemOf(a.db.row("item", "2")!!.data, 2)!!.title)
        // Survives a restart (durable), still the writer, still blocked.
        assertEquals("phoneA", a.head()["heroWriter"]!!.jsonPrimitive.content)
        a.restart(); a.gold(1001)
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.engine.state.heroNewer); assertEquals(heroRev, a.hero()!!.rev)
        // "Replace my online profile" refuses too.
        val r = a.engine.replaceOnline(user, a.engine.preview { null })
        assertTrue(r is SyncEngine.Choice.Failed && r.message == SyncEngine.NEWER_REFUSED)
        // Malformed is newer too.
        setOnline(user, HeroSections.FORMAT_KEY, "\"x\""); assertEquals(Outcome.Done, a.sync()); assertTrue(a.engine.state.heroNewer)
        // The online hero back at a known format (an app update that knows it would read it the same way): cleared. The
        // online hero it was blocked on is newer than the copy held back here, so it is taken (closeout M2), never
        // overwritten; the next change here is sent on top of it.
        setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT}")
        assertEquals(Outcome.Done, a.sync())
        assertFalse(a.engine.state.heroNewer)
        assertFalse("rpg:hero" in a.engine.state.unreadable)
        assertEquals("Newer", a.local.hero!!["name"]!!.jsonPrimitive.content)
        assertEquals("not overwritten", "Newer", a.hero()!!.data.jsonObject["name"]!!.jsonPrimitive.content)
        a.gold(1001); assertEquals(Outcome.Done, a.sync())
        assertEquals(1001, a.hero()!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt())
        assertEquals("Newer", a.hero()!!.data.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test fun recheck_aFailedTakeOnceReadableKeepsTheBlock_theHeldBackHeroIsNeverSentOverIt() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT + 1}")
        asWriter(user, "data || '{\"name\":\"Newer\"}'::jsonb")
        assertEquals(Outcome.Done, a.sync()); assertTrue(a.engine.state.heroNewer)
        a.gold(999)
        // Readable again, but taking it fails on this phone (bad decode, disk): still blocked, nothing sent over it.
        setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT}")
        a.local.heroReplaceFails = true
        assertEquals(Outcome.Done, a.sync()); assertEquals(Outcome.Done, a.sync())
        assertTrue(a.engine.state.heroNewer)
        assertTrue("rpg:hero" in a.engine.state.unreadable)
        assertTrue(a.local.heroRO)
        assertEquals("Newer", a.hero()!!.data.jsonObject["name"]!!.jsonPrimitive.content)
        assertTrue(a.hero()!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt() != 999)
        // Once the take works, the online hero is taken first.
        a.local.heroReplaceFails = false
        assertEquals(Outcome.Done, a.sync())
        assertFalse(a.engine.state.heroNewer)
        assertEquals("Newer", a.local.hero!!["name"]!!.jsonPrimitive.content)
        assertEquals("Newer", a.hero()!!.data.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test fun ac3_pullWhileAnotherPhoneWrites_andHeroLost_aNewerHeroIsShownNeverReplaced() = runBlocking {
        val user = newUser(); val a = seeded(user)
        // Phone B recovers the profile and becomes the writer.
        val b = Dev(user, "phoneB")
        assertEquals(Outcome.Needs("recovery"), b.sync())
        assertTrue(b.engine.recoverOnline(user, b.engine.preview { null }) is SyncEngine.Choice.Done)
        assertEquals(Outcome.Done, b.sync())
        // B's hero row now says it was written by a newer app.
        setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT + 1}")
        val aHero = a.local.hero
        // A learns it lost the hero (heroLost): the newer online hero is never taken.
        assertEquals(Outcome.Done, a.sync())
        assertTrue(a.engine.state.heroElsewhere)
        assertTrue(a.engine.state.heroNewer)
        assertEquals(aHero, a.local.hero)
        assertTrue("rpg:hero" in a.engine.state.unreadable)
        // Later pulls (another device writes) keep refusing it.
        asWriter(user, "data || '{\"gold\":4}'::jsonb")
        assertEquals(Outcome.Done, a.sync())
        assertEquals(aHero, a.local.hero)
        // Missing or lower: replaced through the contract exactly as before.
        asWriter(user, "data - '${HeroSections.FORMAT_KEY}'")
        assertEquals(Outcome.Done, a.sync())
        assertFalse(a.engine.state.heroNewer)
        assertEquals(4, a.local.hero!!["gold"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun ac3_recovery_aNewerHeroIsNotTaken_titlesAre_noClaim_heroCheckSkipped() = runBlocking {
        val user = newUser(); val a = seeded(user)
        setOnline(user, HeroSections.FORMAT_KEY, "${HeroSections.HERO_FORMAT + 2}")
        val writerBefore = a.head()["heroWriter"]!!.jsonPrimitive.content; val genBefore = a.head()["heroGen"]!!.jsonPrimitive.content
        val c = Dev(user, "phoneC")
        assertEquals(Outcome.Needs("recovery"), c.sync())
        val r = c.engine.recoverOnline(user, c.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done && (r as SyncEngine.Choice.Done).message.contains("newer version"))
        assertEquals(3, c.local.store.items.size)
        assertNull("the hero is not taken", c.local.hero)
        assertEquals(0, c.local.heroReplaces)
        assertEquals("no claim", writerBefore, c.head()["heroWriter"]!!.jsonPrimitive.content)
        assertEquals(genBefore, c.head()["heroGen"]!!.jsonPrimitive.content)
        assertTrue(c.engine.state.heroNewer && c.engine.state.heroElsewhere)
        assertTrue("rpg:hero" in c.engine.state.unreadable)
        assertEquals(Outcome.Done, c.sync())
        assertNull(c.local.hero)
    }

    @Test fun ac8_theFixedRowIdHeroViewPassesTheWriterGate_otherDevicesAreRefused() = runBlocking {
        val user = newUser(); val a = seeded(user)
        val b = Dev(user, "phoneB")
        val view = buildJsonObject { put("v", 1) }
        val res = b.db.write(JsonArray(listOf(buildJsonObject { put("kind", "rpg"); put("id", HeroView.ID); put("mode", "replace"); put("base_rev", a.view()!!.rev); put("data", view) })), true, null, null, a.engine.state.epoch, "phoneB")
        assertEquals("not_writer", res["status"]!!.jsonPrimitive.content)
        assertNotNull(a.view())
        // The web and Claude never write rpg rows (static check in P704aViewTest.ac10); their device names are refused too.
        val w = b.db.write(JsonArray(listOf(buildJsonObject { put("kind", "rpg"); put("id", HeroView.ID); put("mode", "replace"); put("base_rev", a.view()!!.rev); put("data", view) })), true, null, null, a.engine.state.epoch, "web-1")
        assertEquals("not_writer", w["status"]!!.jsonPrimitive.content)
    }
}
