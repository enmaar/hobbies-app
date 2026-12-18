package com.hobbies.tracker.habit

import com.hobbies.tracker.cloud.DbRemote
import com.hobbies.tracker.cloud.MemLocalSave
import com.hobbies.tracker.cloud.Outcome
import com.hobbies.tracker.cloud.Remote
import com.hobbies.tracker.cloud.RemoteRow
import com.hobbies.tracker.cloud.SyncEngine
import com.hobbies.tracker.cloud.SyncEngineDbTest
import com.hobbies.tracker.cloud.TestDb
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.prayer.PrayerHabit
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.FakeWrapper
import com.hobbies.tracker.privatebox.MemRows
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * P4-15 (D161 option R, design §3.7 / acceptance row 7, the sync channel): the REAL [SyncEngine] against the real database
 * functions ([TestDb], a throwaway Postgres; required in CI) runs one scripted hobby history three times: prayer off,
 * prayer on without marks, prayer on with many marks, unmarks and milestones between the syncs. Every request the phone
 * makes (method, body, count, order and the injected time) must be identical in all three runs, and so must the online
 * hero row. Only the user id (a fresh made-up user per run) is normalised.
 */
class P415SyncNonInterferenceTest {
    companion object {
        private val name = "hobbies_kt_" + UUID.randomUUID().toString().replace("-", "").take(12)
        lateinit var dbUrl: String
        @BeforeClass @JvmStatic fun setUp() { TestDb.require(); dbUrl = TestDb.create(name) }
        @AfterClass @JvmStatic fun tearDown() { if (TestDb.url != null) TestDb.drop(name) }
    }

    private enum class Mode { OFF, ON_EMPTY, ON_MANY }

    /** Records every request the engine makes, with the injected time. */
    private class Recording(val real: Remote, val now: () -> Long, val user: String) : Remote by real {
        val log = mutableListOf<String>()
        private fun rec(s: String) { log += "${now()} " + s.replace(user, "USER") }
        override suspend fun head(): JsonObject { rec("head"); return real.head() }
        override suspend fun pull(since: Long, limit: Int): List<RemoteRow> { rec("pull $since $limit"); return real.pull(since, limit) }
        override suspend fun get(kind: String, id: String): RemoteRow? { rec("get $kind $id"); return real.get(kind, id) }
        override suspend fun write(writes: JsonArray, atomic: Boolean, opId: String?, opHash: String?, epoch: String?, device: String, heroGen: Int?): JsonObject {
            rec("write $writes $atomic $opId $opHash $epoch $device $heroGen"); return real.write(writes, atomic, opId, opHash, epoch, device, heroGen)
        }
        override suspend fun claimHero(device: String, expectedGen: Int, bound: com.hobbies.tracker.cloud.HeroClaim?): JsonObject { rec("claimHero $device $expectedGen"); return real.claimHero(device, expectedGen, bound) }
        override suspend fun stage(restoreId: String, rows: JsonArray): JsonObject { rec("stage $restoreId $rows"); return real.stage(restoreId, rows) }
        override suspend fun commit(restoreId: String, expectedRev: Long, expectedCount: Int, newEpoch: String, device: String): JsonObject {
            rec("commit $restoreId $expectedRev $expectedCount $newEpoch $device"); return real.commit(restoreId, expectedRev, expectedCount, newEpoch, device)
        }
    }

    private val t0 = 1_800_000_000_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun run(mode: Mode): Pair<List<String>, String> = runBlocking {
        var now = t0
        var pnow = t0
        val tmp = Files.createTempDirectory("p415-sync").toFile()
        try {
            val engineBox = BoxEngine(MemRows(), File(tmp, "box").apply { mkdirs() }, FakeWrapper(), "test", clock = { pnow }, freeBytes = { 10L shl 30 })
            val store = BoxHabitStore(engineBox) { pnow }
            if (mode != Mode.OFF) {
                val n = engineBox.beginSetup()
                assertTrue(engineBox.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
                val s = PrayerHabit.Settings(on = true).withSetup(PrayerHabit.Setup(lat = 51.5, lng = -0.1), LocalDate.of(2027, 1, 15))
                assertTrue(store.saveSettings(PrayerHabit.ID, json.encodeToString(PrayerHabit.Settings.serializer(), s), null).ok)
            }
            val user = UUID.randomUUID().toString().also { DbRemote.addUser(dbUrl, it) }
            val db = DbRemote(dbUrl, user)
            val remote = Recording(db, { now }, user)
            val local = MemLocalSave(clock = { now })
            var ids = 0
            val sync = SyncEngine(remote, local, SyncEngineDbTest.MemState(), "phoneA", { now }, { "phoneA-${++ids}" }, page = 3)
            var items = listOf(
                Item(1, "Test Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, totalChapters = 500, addedAt = t0),
                Item(2, "Test Game", MediaType.GAME, Moment.DECK, Status.ACTIVE, addedAt = t0),
            )
            items.forEach { local.putItem(it) }
            var logs = emptyList<LogEntry>()
            var hero = RpgState(heroClass = "MONK", startedAt = t0, seed = 9_007_199_254_740_993L, gold = 900)
            for (k in 1..40) {
                val id = if (k % 3 == 0) 2L else 1L
                items = items.map { if (it.id == id) it.copy(chapter = it.chapter + (if (id == 1L) 1 else 0), hoursPlayed = it.hoursPlayed + (if (id == 2L) 1.0 else 0.0)) else it }
                val log = LogEntry(k.toLong(), id, if (id == 1L) Moment.QUICK else Moment.DECK, if (id == 1L) MediaType.MANGA else MediaType.GAME, now, if (id == 1L) 6 else 60, 1.0, "PLUS")
                logs = logs + log
                local.putItem(items.first { it.id == id }); local.putLog(log)
                if (mode == Mode.ON_MANY) {
                    pnow = now + (k % 13) * 60_000L
                    val date = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate()
                    for (slot in PrayerHabit.PRAYERS.take(1 + k % 5)) assertTrue(store.mark(PrayerHabit.ID, date, slot, "UTC", PrayerHabit.XP, null).ok)
                    if (k % 7 == 0) store.unmark(PrayerHabit.ID, date, PrayerHabit.PRAYERS[0], null)
                    val v = store.view()!!
                    store.record(PrayerHabit.ID, HabitStats.reached(HabitStats.of(v.live(PrayerHabit.ID), { PrayerHabit.PRAYERS.toSet() }, date)).map { it.id }, emptyList())
                }
                val (h, ev) = RewardRound.prepare(hero, Snapshot(items, logs), emptySet(), true, now)
                hero = RewardRound.pay(h.state, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
                // What the phone hands to sync: the real online form of the hero (no ledger, no display queue).
                local.hero = json.encodeToJsonElement(RpgState.serializer(), Ledger.forCloud(hero).copy(pending = emptyList())) as JsonObject
                if (k % 5 == 0) assertEquals(Outcome.Done, sync.sync(user))
                now += 3 * 3_600_000L
            }
            if (mode == Mode.ON_MANY) assertTrue(store.view()!!.privateXp > 0)
            remote.log to db.row("rpg", "hero")!!.data.toString()
        } finally { tmp.deleteRecursively() }
    }

    @Test fun everySyncRequestAndTheOnlineHeroAreTheSameWithAndWithoutPrayer() {
        val off = run(Mode.OFF)
        val empty = run(Mode.ON_EMPTY)
        val many = run(Mode.ON_MANY)
        assertTrue("the harness really synced", off.first.count { it.contains(" write ") } >= 8)
        assertEquals("request count", off.first.size, many.first.size)
        off.first.indices.forEach { i ->
            assertEquals("request $i (prayer on, no marks)", off.first[i], empty.first[i])
            assertEquals("request $i (prayer on, many marks)", off.first[i], many.first[i])
        }
        assertEquals(off.second, empty.second)
        assertEquals(off.second, many.second)
    }
}
