package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.UUID

/**
 * P7-06 C1 (plan §3.3, AC 1, 2, 8): when the phone writes today's row, on the REAL database functions of isolated throwaway
 * PostgreSQL databases ([TestDb]; synthetic data only; never the live project):
 * - [guarded]: every migration plus the undeployed P7-04b drafts with C1's change (the server after the P7-13 deploy);
 * - [plain]: every migration only (today's server: no binding; the row is taken as a plain `rpg` row).
 */
class P706SyncDbTest {
    companion object {
        private val gName = "hobbies_p706_g_" + UUID.randomUUID().toString().replace("-", "").take(10)
        private val pName = "hobbies_p706_p_" + UUID.randomUUID().toString().replace("-", "").take(10)
        lateinit var guarded: String
        lateinit var plain: String
        @BeforeClass @JvmStatic fun setUp() {
            TestDb.require()
            guarded = TestDb.create(gName, listOf("20261217120000_p704b_hero_guards.sql", "20261217120100_p704b_wire2.sql"))
            plain = TestDb.create(pName)
        }
        @AfterClass @JvmStatic fun tearDown() { if (TestDb.url != null) { TestDb.drop(gName); TestDb.drop(pName) } }
    }

    private val hour = 3_600_000L
    private val day = 24 * hour
    /** 2027-01-15 08:00 UTC: the same game day for the next hours. */
    private val t0 = 1_800_000_000_000L - (1_800_000_000_000L % day) + 8 * hour
    private var now = t0

    class MemState : StateStore { var s = SyncState(); override fun load() = s; override fun save(s: SyncState) { this.s = s } }

    /** The server with recorded writes; [breakToday] makes the server refuse today's row; [loseAnswer] loses one answer. */
    class Wrap(val db: DbRemote) : Remote by db {
        val writes = mutableListOf<JsonArray>()
        var breakToday = false
        var loseAnswer = false
        /** ChatGPT closeout F07: the online today row is moved on once, after the phone chose its base, before the call. */
        var bumpTodayOnce: (() -> Unit)? = null
        /** The answer status of every write call, in order. */
        val statuses = mutableListOf<String>()
        override suspend fun write(writes: JsonArray, atomic: Boolean, opId: String?, opHash: String?, epoch: String?, device: String, heroGen: Int?): JsonObject {
            val w = if (!breakToday) writes else JsonArray(writes.map { e ->
                val o = e.jsonObject
                if (o["id"]?.jsonPrimitive?.content == HeroToday.ID) JsonObject(o + ("data" to JsonObject(o["data"]!!.jsonObject + ("heroRev" to JsonPrimitive(999_999)))))
                else o
            })
            if (w.any { it.jsonObject["id"]?.jsonPrimitive?.content == HeroToday.ID }) bumpTodayOnce?.let { bumpTodayOnce = null; it() }
            this.writes += w
            val r = db.write(w, atomic, opId, opHash, epoch, device, heroGen)
            statuses += r["status"]?.jsonPrimitive?.content.orEmpty()
            if (loseAnswer) { loseAnswer = false; throw OfflineError("answer lost") }
            return r
        }
    }

    inner class Dev(val url: String, val user: String, val device: String) {
        val db = DbRemote(url, user)
        val remote = Wrap(db)
        val local = MemLocalSave(clock = { now })
        val store = MemState()
        var engine = make()
        private var ids = 0
        /** Rewards still to pay (the dry run found something): no today row. */
        var unpaid = false
        /** The phone's time zone (hours east of UTC): the game day follows it, the change key names it. */
        var zoneHours = 0
        /** ChatGPT closeout F04: a today content with a non-finite number (or another value the strict reader refuses). */
        var badToday: JsonObject? = null
        fun make() = SyncEngine(remote, local, store, device, { now }, { "$device-${++ids}-${UUID.randomUUID()}" }, page = 3)
        suspend fun sync(): Outcome = engine.sync(user)
        fun restart() { local.restart(); engine = make() }
        fun row(id: String) = db.row("rpg", id)
        /** The rpg ids of every write call since [from], in order. */
        fun rpgWrites(from: Int = 0) = remote.writes.drop(from).map { w -> w.filter { it.jsonObject["kind"]?.jsonPrimitive?.content == "rpg" }.map { it.jsonObject["id"]!!.jsonPrimitive.content } }.filter { it.isNotEmpty() }
        init {
            // A today content that depends on the sessions, titles and day, like the real one (HeroToday.content).
            local.today = { t ->
                if (unpaid) null else {
                    val d = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneOffset.ofHours(zoneHours)).toLocalDate().toString()
                    val minutes = local.store.logs.values.sumOf { it.minutes }
                    buildJsonObject {
                        put("day", d)
                        put("sec", buildJsonObject {
                            put(HeroToday.NUMBERS, buildJsonObject {
                                put("v", 1); put("level", 1 + local.store.items.size); put("xp", minutes); put("xpToNextLevel", 100); put("hp", 10); put("maxHp", 10)
                                put("missedDays", 0); put("stats", buildJsonObject { put("focus", local.store.items.values.sumOf { it.title.length }) })
                            })
                        })
                    }.let { c -> badToday?.let { b -> JsonObject(c + ("sec" to JsonObject(c["sec"]!!.jsonObject + b))) } ?: c }
                }
            }
        }
    }

    private fun newUser(url: String): String = UUID.randomUUID().toString().also { DbRemote.addUser(url, it) }
    private fun item(id: Long, status: Status = Status.UP_NEXT) =
        Item(id, "Title $id", MediaType.MANGA, Moment.QUICK, status, queueOrder = id.toInt(), chapter = 10, totalChapters = 200, addedAt = t0)
    private fun log(id: Long, itemId: Long, minutes: Int = 6) = LogEntry(id, itemId, Moment.QUICK, MediaType.MANGA, t0 + id, minutes, 1.0, "PLUS")

    private suspend fun seeded(url: String, user: String = newUser(url)): Dev {
        val a = Dev(url, user, "phoneA")
        (1L..3).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = log(1, 1)
        a.local.makeHero()
        assertEquals(Outcome.Done, a.sync())
        return a
    }

    /** Today's row as the web will read it (hobbies_hero_read, the deploy-later reader). */
    private fun todayFresh(a: Dev) = a.db.heroRead()["todayFresh"]!!.jsonPrimitive.boolean

    /** The phone-side freshness check on the rows as online. */
    private suspend fun phoneFresh(a: Dev): HeroToday.Shown {
        val h = a.row("hero")!!; val t = a.row(HeroToday.ID)!!
        val head = a.db.head()
        val gen = head["heroGen"]!!.jsonPrimitive.content.toLong()
        val ep = head["epoch"]?.let { if (it is kotlinx.serialization.json.JsonNull) null else it.jsonPrimitive.content }
        return HeroToday.shown(h.rev, t.rev, t.data, gen, ep, HeroToday.dayOf(t.data)!!)
    }

    @Test fun ac1_firstSync_sendsHeroThenViewThenToday_andTodayIsFresh() = runBlocking {
        val a = seeded(guarded)
        // The first hero write raises the generation in the same call: the display rows are refreshed once (P7-04a).
        assertEquals(listOf(listOf("hero", HeroView.ID, HeroToday.ID), listOf(HeroView.ID, HeroToday.ID)), a.rpgWrites())
        assertTrue(HeroToday.read(a.row(HeroToday.ID)!!.data)!!.heroRev != null)
        assertTrue(todayFresh(a))
        assertTrue(phoneFresh(a) is HeroToday.Shown.Fresh)
    }

    @Test fun ac1_syncsWithNothingChanged_writeNothing_andBuildNothing() = runBlocking {
        val a = seeded(guarded)
        val n = a.remote.writes.size
        assertEquals(Outcome.Done, a.sync())
        val builds = a.local.todayBuilds
        now += 3 * hour
        assertEquals(Outcome.Done, a.sync()); assertEquals(Outcome.Done, a.sync())
        assertEquals(n, a.remote.writes.size)
        assertEquals("same key: no content build", builds, a.local.todayBuilds)
        // A key change with the same content (a setting that changes nothing shown): no write, built once, then quiet.
        a.local.todayExtra = "settings-2"
        assertEquals(Outcome.Done, a.sync())
        assertEquals(builds + 1, a.local.todayBuilds)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(builds + 1, a.local.todayBuilds)
        assertEquals(n, a.remote.writes.size)
    }

    /** A change made on the web (pulled by the phone): one write call as the web sends it. */
    private suspend fun web(a: Dev, w: JsonObject): String {
        val r = DbRemote(a.url, a.user)
        val ep = r.head()["epoch"]?.let { if (it is kotlinx.serialization.json.JsonNull) null else it.jsonPrimitive.content }
        return r.write(JsonArray(listOf(w)), true, null, null, ep, "web")["status"]!!.jsonPrimitive.content
    }
    private fun w(kind: String, id: Long, mode: String, data: JsonObject? = null, base: JsonObject? = null) = buildJsonObject {
        put("kind", kind); put("id", "$id"); put("mode", mode); data?.let { put("data", it) }; base?.let { put("base", it) }
    }

    @Test fun ac1_eachChange_exactlyOneTodayWrite_alone_namingTheHeroRev() = runBlocking {
        val a = seeded(guarded)
        a.sync()
        val heroRev = a.row("hero")!!.rev
        val changes: List<Pair<String, suspend () -> Unit>> = listOf(
            "a session added on the phone" to { assertTrue(a.local.ops.plus(2, 1.0) is ProgressOps.Result.Done) },
            "a session added on the web" to { assertEquals("applied", web(a, w("log", 40, "create", CloudRows.log(log(40, 3, 25))))) },
            "a session edited on the web" to { assertEquals("applied", web(a, w("log", 40, "merge", CloudRows.log(log(40, 3, 50)), CloudRows.log(log(40, 3, 25))))) },
            "a session deleted on the web" to { assertEquals("applied", web(a, w("log", 40, "delete"))) },
            "a title edited on the web" to { assertEquals("applied", web(a, w("item", 3, "merge", CloudRows.item(item(3).copy(title = "A longer title")), CloudRows.item(item(3))))) },
            "a setting that changes nothing shown" to { a.local.todayExtra = "settings-x" },
        )
        for ((what, change) in changes) {
            val n = a.remote.writes.size
            val before = a.row(HeroToday.ID)!!.data
            change()
            assertEquals(what, Outcome.Done, a.sync())
            assertEquals(what, Outcome.Done, a.sync())
            val todays = a.rpgWrites(n)
            if (what.startsWith("a setting")) { assertTrue(what, todays.isEmpty()); continue } // same content: nothing to send
            assertEquals(what, listOf(listOf(HeroToday.ID)), todays)
            assertTrue(what, before != a.row(HeroToday.ID)!!.data)
            assertEquals(what, heroRev, HeroToday.read(a.row(HeroToday.ID)!!.data)!!.heroRev)
            assertTrue(what, todayFresh(a))
            assertTrue(what, phoneFresh(a) is HeroToday.Shown.Fresh)
        }
    }

    @Test fun ac1_aNewDay_oneWrite() = runBlocking {
        val a = seeded(guarded)
        val n = a.remote.writes.size
        now += day
        a.sync(); a.sync(); now += hour; a.sync()
        assertEquals(listOf(listOf(HeroToday.ID)), a.rpgWrites(n))
    }

    @Test fun ac3_unpaid_noTodayRow_thenAloneOnceThePayIsDone_heroNeverHeldBack() = runBlocking {
        val user = newUser(guarded)
        val a = Dev(guarded, user, "phoneA")
        a.local.store.items[1] = item(1, Status.ACTIVE)
        a.local.makeHero()
        a.unpaid = true
        assertEquals(Outcome.Done, a.sync())
        assertEquals(listOf(listOf("hero", HeroView.ID), listOf(HeroView.ID)), a.rpgWrites())
        assertNull(a.row(HeroToday.ID))
        a.sync()
        val n = a.remote.writes.size
        a.unpaid = false
        assertEquals(Outcome.Done, a.sync())
        assertEquals(listOf(listOf(HeroToday.ID)), a.rpgWrites(n))
        assertTrue(todayFresh(a))
    }

    @Test fun reviewB_F2_aHeroSentWithoutTodayRow_thenBackToTheSameHero_todayIsSentAgain() = runBlocking {
        val a = seeded(guarded)
        a.sync()
        a.unpaid = true; a.local.makeHero(gold = 250); a.sync()
        assertTrue(!todayFresh(a))
        a.local.makeHero(gold = 100); a.sync()
        val n = a.remote.writes.size
        a.unpaid = false
        assertEquals(Outcome.Done, a.sync())
        assertEquals(listOf(listOf(HeroToday.ID)), a.rpgWrites(n))
        assertTrue(todayFresh(a))
    }

    @Test fun ac2_refusedToday_heroAndViewStillGo_andItIsNotResentUntilItChanges() = runBlocking {
        val a = seeded(guarded)
        a.remote.breakToday = true
        a.local.makeHero(gold = 250)
        assertEquals(Outcome.Done, a.sync())
        assertEquals(250, a.row("hero")!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt())
        assertTrue(a.db.heroRead()["fresh"]!!.jsonPrimitive.boolean)
        assertTrue("old today row no longer fresh", !todayFresh(a))
        assertNotNull(a.engine.state.todayRefused)
        // Refused with its hero: tried once alone (naming the hero's rev), refused again; that exact form is not resent.
        val n0 = a.remote.writes.size
        a.sync()
        assertEquals(listOf(listOf(HeroToday.ID)), a.rpgWrites(n0))
        val n = a.remote.writes.size
        a.sync(); now += hour; a.sync(); a.restart(); a.sync()
        assertEquals("refused content not resent", n, a.remote.writes.size)
        a.remote.breakToday = false
        a.local.store.logs[5] = log(5, 1, 40)
        a.sync(); a.sync()
        assertEquals(listOf(listOf(HeroToday.ID)), a.rpgWrites(n))
        assertTrue(todayFresh(a))
    }

    @Test fun ac1_lostAnswer_converges() = runBlocking {
        val a = seeded(guarded)
        a.local.store.logs[7] = log(7, 1, 30)
        a.remote.loseAnswer = true
        a.sync()
        a.sync(); a.sync()
        val n = a.remote.writes.size
        a.sync(); a.sync()
        assertEquals(n, a.remote.writes.size)
        assertTrue(todayFresh(a))
        assertTrue(phoneFresh(a) is HeroToday.Shown.Fresh)
    }

    @Test fun ac8_notSentWhileTheHeroIsAnotherPhones() = runBlocking {
        val user = newUser(guarded); seeded(guarded, user)
        val b = Dev(guarded, user, "phoneB")
        val c = Dev(guarded, user, "phoneC")
        assertEquals(Outcome.Needs("recovery"), b.sync()); assertEquals(Outcome.Needs("recovery"), c.sync())
        val pb = b.engine.preview { null }; val pc = c.engine.preview { null }
        assertTrue(c.engine.recoverOnline(user, pc) is SyncEngine.Choice.Done)
        b.engine.recoverOnline(user, pb)
        assertTrue(b.engine.state.heroElsewhere)
        b.local.makeHero(gold = 999)
        val n = b.remote.writes.size
        b.sync(); now += day; b.sync()
        assertTrue(b.rpgWrites(n).isEmpty())
    }

    @Test fun ac8_replaceMyOnlineProfile_rewritesTheTodayRow() = runBlocking {
        val user = newUser(guarded); seeded(guarded, user)
        val c = Dev(guarded, user, "phoneC"); c.local.makeHero(gold = 7)
        c.local.store.items[9] = item(9, Status.ACTIVE)
        val r = c.engine.replaceOnline(user, c.engine.preview { null })
        assertTrue(r.toString(), r is SyncEngine.Choice.Done)
        c.sync()
        assertTrue(todayFresh(c))
        assertEquals(2, HeroToday.read(c.row(HeroToday.ID)!!.data)!!.sections.getValue(HeroToday.NUMBERS)["level"]!!.jsonPrimitive.content.toInt())
    }

    @Test fun ac1_twentyInterleavings_aFreshTodayRowIsAlwaysOfTheOnlineHero_andItConverges() = runBlocking {
        for (seed in 0 until 20) {
            val user = newUser(guarded); val a = seeded(guarded, user)
            val rnd = java.util.Random(seed.toLong())
            repeat(8) { step ->
                when (rnd.nextInt(7)) {
                    0 -> a.local.makeHero(gold = 1000 + seed * 10 + step)
                    1 -> { a.local.ops.plus(1 + rnd.nextInt(3).toLong(), 1.0); a.remote.loseAnswer = true }
                    2 -> { a.remote.breakToday = true; a.local.store.logs[100L + step] = log(100L + step, 1, step + 1); a.sync(); a.remote.breakToday = false }
                    3 -> a.restart()
                    4 -> now += day
                    5 -> { a.unpaid = rnd.nextBoolean(); a.local.makeHero(gold = 2000 + step) }
                    else -> web(a, w("log", 200L + seed * 10 + step, "create", CloudRows.log(log(200L + seed * 10 + step, 2, 7))))
                }
                runCatching { a.sync() }
                assertHonest(a, "seed $seed step $step")
            }
            a.remote.breakToday = false; a.remote.loseAnswer = false; a.unpaid = false
            // A refused today row is resent once its content changes (a refusal in the same form would repeat).
            a.local.ops.plus(1, 1.0)
            assertEquals("seed $seed", Outcome.Done, a.sync())
            assertEquals("seed $seed", Outcome.Done, a.sync())
            assertTrue("seed $seed converges", todayFresh(a))
            assertEquals("seed $seed: the online row is today's content", a.local.today!!(now)!!["sec"], a.row(HeroToday.ID)!!.data.jsonObject["sec"])
            val n = a.remote.writes.size
            a.sync()
            assertEquals("seed $seed: quiet once converged", n, a.remote.writes.size)
        }
    }

    /** A today row the server calls fresh belongs to the online hero (generation, history, and rev rule). */
    private suspend fun assertHonest(a: Dev, what: String) {
        val t = a.row(HeroToday.ID) ?: return
        if (!todayFresh(a)) return
        val r = HeroToday.read(t.data)
        assertNotNull(what, r)
        assertTrue(what, phoneFresh(a) !is HeroToday.Shown.No)
        assertTrue(what, r!!.heroRev?.let { it == a.row("hero")!!.rev } ?: (t.rev > a.row("hero")!!.rev))
    }

    @Test fun ac1_aZoneChange_atMostOneWrite_oneWhenTheContentChanged() = runBlocking {
        val a = seeded(guarded)
        a.sync()
        var n = a.remote.writes.size
        // 08:00 UTC -> 10:00 at +2: the same day, nothing shown changes: no write.
        a.zoneHours = 2; a.local.todayExtra = "zone+2"
        a.sync(); a.sync()
        assertEquals(n, a.remote.writes.size)
        // -> 07:00 the day before at -13 (well, 19:00): another game day: exactly one write.
        a.zoneHours = -13; a.local.todayExtra = "zone-13"
        a.sync(); a.sync()
        assertEquals(listOf(listOf(HeroToday.ID)), a.rpgWrites(n))
        assertTrue(todayFresh(a))
    }

    @Test fun ac2_aConflictOnTheTodayRow_isRetriedWithTheOnlineRev_andConverges() = runBlocking {
        val a = seeded(guarded)
        // ChatGPT closeout F07: a genuine compare-and-set conflict. Another write moves the online today row on AFTER the
        // phone chose its base (just before the call reaches the server; a lost answer of an earlier write looks the same).
        // (As the hero writer: the rev trigger silently ignores an rpg write from anyone else, so a plain update moved nothing.)
        a.remote.bumpTodayOnce = { DbRemote.su(a.url, "begin; select set_config('hobbies.device', (select hero_writer from public.sync_heads where user_id = '${a.user}'::uuid), true); " +
            "update public.records set data = data where user_id = '${a.user}'::uuid and kind = 'rpg' and id = 'hero_today'; commit;") }
        val n = a.remote.writes.size
        val s0 = a.remote.statuses.size
        a.local.store.logs[9] = log(9, 1, 33)
        assertEquals(Outcome.Done, a.sync())
        assertNull("the bump ran", a.remote.bumpTodayOnce)
        val todayCalls = a.rpgWrites(n)
        assertTrue(todayCalls.all { it == listOf(HeroToday.ID) })
        // The today call was answered "conflict" and retried with the online rev: the retry was applied.
        val st = a.remote.statuses.drop(s0).takeLast(todayCalls.size)
        assertEquals(listOf("conflict", "applied"), st)
        assertTrue(todayFresh(a))
        assertEquals(33 + 6, HeroToday.read(a.row(HeroToday.ID)!!.data)!!.sections.getValue(HeroToday.NUMBERS)["xp"]!!.jsonPrimitive.content.toInt())
        val m = a.remote.writes.size
        a.sync()
        assertEquals(m, a.remote.writes.size)
    }

    @Test fun closeoutF01_aLostTodayAnswer_thenTheInputUndone_theOnlineRowIsPutBack_thenQuiet() = runBlocking {
        val a = seeded(guarded)
        a.sync()
        val contentA = a.row(HeroToday.ID)!!.data.jsonObject["day"]
        // Content B (another game day in another zone): its today-only write is applied online, but the answer is lost.
        a.zoneHours = -13; a.local.todayExtra = "zone-13"
        a.remote.loseAnswer = true
        runCatching { a.sync() }
        assertTrue("B is online", a.row(HeroToday.ID)!!.data.jsonObject["day"] != contentA)
        // The input is undone (back to A: the key this phone last confirmed) and the app restarts.
        a.zoneHours = 0; a.local.todayExtra = "settings-1"
        a.restart()
        assertEquals(Outcome.Done, a.sync())
        assertEquals("the online row is A again", contentA, a.row(HeroToday.ID)!!.data.jsonObject["day"])
        assertEquals(a.local.today!!(now)!!["sec"], a.row(HeroToday.ID)!!.data.jsonObject["sec"])
        assertTrue(todayFresh(a))
        val n = a.remote.writes.size
        a.sync(); a.sync()
        assertEquals("quiet", n, a.remote.writes.size)
    }

    @Test fun closeoutF02_inputsChangeBetweenKeyAndBuild_AtoBtoA_theOnlineRowFollows_thenQuiet() = runBlocking {
        val a = seeded(guarded)
        a.sync()
        val dayA = a.row(HeroToday.ID)!!.data.jsonObject["day"]
        // A content change (a session) makes the key differ; between that key read and the build the zone moves to B.
        a.local.store.logs[11] = log(11, 1, 20)
        a.local.onTodayBuild = { a.local.onTodayBuild = null; a.zoneHours = -13; a.local.todayExtra = "zone-13" }
        assertEquals(Outcome.Done, a.sync())
        assertTrue("B (what was built) is online", a.row(HeroToday.ID)!!.data.jsonObject["day"] != dayA)
        assertNull("the key read before the build is not confirmed", a.engine.state.todayKey)
        // Back to A's inputs: the earlier key again, so it must not be taken as already sent.
        a.zoneHours = 0; a.local.todayExtra = "settings-1"
        assertEquals(Outcome.Done, a.sync())
        assertEquals(dayA, a.row(HeroToday.ID)!!.data.jsonObject["day"])
        assertEquals(a.local.today!!(now)!!["sec"], a.row(HeroToday.ID)!!.data.jsonObject["sec"])
        assertTrue(todayFresh(a))
        val n = a.remote.writes.size
        a.sync()
        val builds = a.local.todayBuilds
        a.sync(); a.sync()
        assertEquals("quiet", n, a.remote.writes.size)
        assertEquals("cheap again: nothing built", builds, a.local.todayBuilds)
    }

    /**
     * ChatGPT closeout F02-R: today's row through the real build ([com.hobbies.tracker.rpg.RpgStore.todayBuild], the real
     * snapshot maker [com.hobbies.tracker.data.Repository.snapshotOf], the real content and key text). Only the database
     * read is stood in for, by [snapshotNow] with the same `settings ?: read again` line as `Repository.snapshotNow`.
     */
    inner class RealToday(val a: Dev) {
        val utc: java.time.ZoneId = java.time.ZoneOffset.UTC
        val prefsA = com.hobbies.tracker.data.Settings()
        /** B: two break days (yesterday and the day before). */
        val prefsB = com.hobbies.tracker.data.Settings(pauseDays = "2027-01-14,2027-01-13")
        var cur = prefsA
        /** Once: the settings move to B while the snapshot is read, and back to A right after. */
        var flipDuringSnapshot = false
        var hero = com.hobbies.tracker.rpg.RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 3 * day, seed = 4242L, gold = 0)
        fun snapshotNow(settings: com.hobbies.tracker.data.Settings?): com.hobbies.tracker.data.Snapshot {
            if (flipDuringSnapshot) cur = prefsB
            val s = com.hobbies.tracker.data.Repository.snapshotOf(settings ?: cur, a.local.store.items.values.toList(), a.local.store.logs.values.toList(), emptySet(), now, hero)
            if (flipDuringSnapshot) { cur = prefsA; flipDuringSnapshot = false }
            return s
        }
        /** As RpgStore.cloudToday: the settings read once are given to the snapshot. */
        suspend fun build(t: Long) = com.hobbies.tracker.rpg.RpgStore.todayBuild(t, utc, { cur }, { p -> emptySet<Moment>() to snapshotNow(p) }, { hero }, { a.local.heroCloudExact()!! })
        /** As AndroidLocalSave.heroTodayKey. */
        fun key(t: Long) = HeroToday.keyText(cur.streakFreeze, com.hobbies.tracker.data.PauseDays.format(com.hobbies.tracker.data.PauseDays.of(cur)), cur.dayRuleAt,
            cur.ui.offMoments, cur.reward.pinned, cur.unlocked, emptyList(), utc, com.hobbies.tracker.rpg.Stable.clockOf(hero, utc).gameDay(t).toString())
        /** The reward round (as the phone runs it before a sync). */
        fun pay() {
            val raw = com.hobbies.tracker.data.Repository.snapshotOf(cur, a.local.store.items.values.toList(), a.local.store.logs.values.toList(), emptySet(), now, null)
            val view = com.hobbies.tracker.rpg.Rpg.streakView(raw, hero, cur.streakFreeze, now, utc)
            val (h, ev) = com.hobbies.tracker.rpg.RewardRound.prepare(hero, view, emptySet(), cur.streakFreeze, now, utc)
            var st = h.state
            if (ev.isNotEmpty() || h.level != st.lastLevel) st = com.hobbies.tracker.rpg.RewardRound.pay(st, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
            hero = st
        }
        init { a.local.realKey = { t -> key(t) }; a.local.realBuild = { t -> build(t) } }
    }

    @Test fun closeoutF02R_breakDays_AtoBduringTheSnapshotToA_theOnlineRowIsA_thenQuiet_thenBandBackToA() = runBlocking {
        val a = Dev(guarded, newUser(guarded), "phoneA")
        (1L..3).forEach { a.local.store.items[it] = item(it, if (it == 1L) Status.ACTIVE else Status.UP_NEXT) }
        a.local.store.logs[1] = log(1, 1)
        a.local.makeHero()
        val r = RealToday(a)
        r.pay()
        assertEquals(Outcome.Done, a.sync()); a.sync()
        val contentA = r.build(now).content!!
        r.cur = r.prefsB; val contentB = r.build(now).content!!; r.cur = r.prefsA
        assertTrue("break days change the content", contentA != contentB)
        assertEquals(contentA["sec"], a.row(HeroToday.ID)!!.data.jsonObject["sec"])
        // A new session (the key changes), then a sync during which the break days are B only while the snapshot is read.
        a.local.store.logs[2] = log(2, 1, 40); r.pay()
        val contentA2 = r.build(now).content!!
        r.flipDuringSnapshot = true
        assertEquals(Outcome.Done, a.sync())
        assertEquals("the online row is A's content, never B's under A's key", contentA2["sec"], a.row(HeroToday.ID)!!.data.jsonObject["sec"])
        assertTrue(todayFresh(a))
        var n = a.remote.writes.size
        a.sync(); a.sync()
        assertEquals("quiet", n, a.remote.writes.size)
        // B for real, then back to A: each converges once, then quiet.
        r.cur = r.prefsB
        a.sync(); a.sync()
        assertEquals(r.build(now).content!!["sec"], a.row(HeroToday.ID)!!.data.jsonObject["sec"])
        r.cur = r.prefsA
        a.sync()
        assertEquals(contentA2["sec"], a.row(HeroToday.ID)!!.data.jsonObject["sec"])
        n = a.remote.writes.size
        a.sync(); a.sync()
        assertEquals("quiet again", n, a.remote.writes.size)
        assertTrue(todayFresh(a))
    }

    @Test fun closeoutF04_anInvalidTodayRow_isNeverSent_theHeroStillUploads() = runBlocking {
        val user = newUser(guarded)
        val a = Dev(guarded, user, "phoneA")
        a.local.store.items[1] = item(1, Status.ACTIVE)
        a.local.makeHero()
        for (bad in listOf(
            buildJsonObject { put(HeroToday.NUMBERS, buildJsonObject { put("v", 1); put("level", Double.NaN) }) },
            buildJsonObject { put(HeroToday.NUMBERS, buildJsonObject { put("v", 1); put("level", Double.POSITIVE_INFINITY) }) },
        )) {
            a.badToday = bad
            val gold = 100 + a.remote.writes.size
            a.local.makeHero(gold = gold)
            assertEquals(Outcome.Done, a.sync())
            assertEquals("the hero uploaded", gold, a.row("hero")!!.data.jsonObject["gold"]!!.jsonPrimitive.content.toInt())
            assertTrue("no today row sent", a.rpgWrites().none { HeroToday.ID in it })
        }
        // Valid again: sent.
        a.badToday = null
        assertEquals(Outcome.Done, a.sync())
        assertTrue(todayFresh(a))
    }

    @Test fun r5_todaysServer_takesTheRowAsAPlainRpgRow() = runBlocking {
        val a = seeded(plain)
        assertNotNull(a.row(HeroToday.ID))
        assertEquals(listOf(listOf("hero", HeroView.ID, HeroToday.ID), listOf(HeroView.ID, HeroToday.ID)), a.rpgWrites())
    }
}
