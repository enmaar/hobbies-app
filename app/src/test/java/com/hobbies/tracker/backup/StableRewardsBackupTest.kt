package com.hobbies.tracker.backup

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Stable
import com.hobbies.tracker.rpg.Surprises
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.TimeZone

/**
 * B03a t18-t20 on the real B02b backup engine: the new reward data (rpg.stable) travels in v3 backups, restores exactly,
 * and restored heroes pay each reward once. Synthetic data only.
 */
class StableRewardsBackupTest {
    private var oldZone: TimeZone? = null
    private lateinit var dir: File
    @Before fun setUp() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")); dir = Files.createTempDirectory("b03a").toFile() }
    @After fun tearDown() { oldZone?.let { TimeZone.setDefault(it) } }

    private val t0 = 1_796_040_000_000L
    private val hour = 3_600_000L

    class Stores(var items: List<Item>, var logs: List<LogEntry>, var hero: RpgState, var settings: PortableSettings = PortableSettings(streakFreeze = true)) : SaveStores {
        override suspend fun readItems() = items
        override suspend fun readLogs() = logs
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>) { this.items = items; this.logs = logs }
        override suspend fun readSettings() = settings
        override suspend fun writeSettings(s: PortableSettings) { settings = s.over(settings) }
        override suspend fun readHero() = hero
        override suspend fun writeHero(s: RpgState) { hero = s }
        fun fp() = BackupFormat.fingerprint(items, logs, hero, settings)
    }

    private var tick = 0L
    private fun engine(s: SaveStores) = RestoreEngine(s, dir, true, "test", clock = { t0 + tick++ })

    /** A phone that has played for a while, so every part of rpg.stable is filled in. */
    private fun played(n: Int = 40): Stores {
        val items = listOf(
            Item(1, "Test Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, totalChapters = 500, addedAt = t0),
            Item(2, "Test Game", MediaType.GAME, Moment.DECK, Status.ACTIVE, addedAt = t0),
        )
        val s = Stores(items, emptyList(), RpgState(heroClass = "MONK", startedAt = t0, seed = 9_007_199_254_740_993L, gold = 900))
        var now = t0
        fun round() {
            val (h, ev) = RewardRound.prepare(s.hero, Snapshot(s.items, s.logs), emptySet(), true, now)
            s.hero = RewardRound.pay(h.state, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
        }
        round()
        s.hero = RewardRound.buyFreeze(s.hero, now)!!
        for (k in 1..n) {
            val id = if (k % 3 == 0) 2L else 1L
            s.items = s.items.map { if (it.id == id) it.copy(chapter = it.chapter + (if (id == 1L) 1 else 0), hoursPlayed = it.hoursPlayed + (if (id == 2L) 1.0 else 0.0)) else it }
            s.logs = s.logs + LogEntry(k.toLong(), id, if (id == 1L) Moment.QUICK else Moment.DECK, if (id == 1L) MediaType.MANGA else MediaType.GAME, now, if (id == 1L) 6 else 60, 1.0, "PLUS")
            round()
            now += 5 * hour
        }
        return s
    }

    private fun unpaid(s: Stores, now: Long): List<String> =
        RewardRound.prepare(s.hero, Snapshot(s.items, s.logs), emptySet(), true, now).second.map { it.id }

    @Test fun t18_theNewRewardDataIsBackedUpAndRestoredExactly() = runBlocking {
        val src = played()
        val st = src.hero.stable
        assertEquals(Stable.VERSION, st.version)
        assertTrue(st.tokens.any { it.id.startsWith("buy:") }); assertTrue(st.xp.isNotEmpty()); assertTrue(st.quests.isNotEmpty())
        assertTrue(st.tiers.isNotEmpty()); assertTrue(st.surpriseDays.isNotEmpty())
        val data = BackupFormat.make(src.items, src.logs, src.hero, src.settings, true, "test", t0)
        val text = BackupFormat.encode(data)
        assertTrue("the hero's stable data is in the file", "stable" in Json.parseToJsonElement(text).jsonObject["rpg"]!!.jsonObject)
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(src.hero, BackupFormat.decodeHero(ok.data.rpg!!))
        // Restore onto a phone with a different hero: exact copy, same fingerprint.
        val target = Stores(emptyList(), emptyList(), RpgState(heroClass = "KNIGHT", gold = 5))
        assertTrue(engine(target).restore(ok.data) is RestoreResult.Restored)
        assertEquals(src.hero, target.hero)
        assertEquals(src.fp(), target.fp())
        // The seal covers it: changing a freeze date is noticed.
        val tampered = text.replace("\"buy:", "\"buy:9")
        assertFalse(BackupCheck.inspect(tampered, true) is Inspection.Ok)
    }

    /** P5-02b closeout: an exact format-17 backup and restore with every new field filled in (all states and flags). */
    @Test fun p502b_format17_everyNewFieldRestoresExactly() = runBlocking {
        val src = played()
        val h = src.hero
        val cp = h.ledger.cp ?: com.hobbies.tracker.rpg.LedgerCheckpoint(at = t0, why = "update")
        val slots = listOf(
            com.hobbies.tracker.rpg.QuestSlot("manga", "adventure", 3.0, "QUICK", state = "replaced"),
            com.hobbies.tracker.rpg.QuestSlot("deck", "adventure", 60.0, "DECK", state = "skipped"),
            com.hobbies.tracker.rpg.QuestSlot("manga5", "epic", 5.0, "QUICK", since = t0 + 7, swap = true),
        )
        val goal = com.hobbies.tracker.rpg.PersonalGoal("goal_" + "a".repeat(32), "time", name = "x", item = 1, moment = "QUICK", amount = 90.0,
            period = "week", due = "2026-12-31", created = t0, version = 2, vfrom = t0 + 1, state = "paused", doneAt = 0, pinned = true)
        src.hero = h.copy(
            stable = h.stable.copy(
                assign = mapOf("2026-12-01" to com.hobbies.tracker.rpg.DayAssign(slots = slots), "2026-12-02" to com.hobbies.tracker.rpg.DayAssign(slots = slots.take(1), closed = true)),
                raids = mapOf("2026-11-30" to com.hobbies.tracker.rpg.WeekAssign(moments = 1), "2026-12-07" to com.hobbies.tracker.rpg.WeekAssign(closed = true)),
                questsFrom = "2026-12-01", raidsFrom = "2026-12-07", questFloor = "2026-11-28", raidFloor = "2026-11-23", goals = listOf(goal),
                // P5-03a (format 18): the first-win / combo start, the day's moments and frozen gold.
                winsFrom = t0 + 3,
                surpriseDays = mapOf("2026-12-02" to com.hobbies.tracker.rpg.SurpriseDay(seen = listOf(7L, 8L), count = 1,
                    moms = mapOf(7L to "QUICK", 8L to ""), wins = mapOf("first:2026-12-02" to 14, "combo2:2026-12-02" to 15))),
            ),
            recentSurprises = mapOf("first:2026-12-02" to com.hobbies.tracker.rpg.SurpriseGift(t0, gold = 14, day = "2026-12-02", log = 7L),
                "combo2:2026-12-02" to com.hobbies.tracker.rpg.SurpriseGift(t0, gold = 15, day = "2026-12-02", log = 8L, need = 2)),
            ledger = h.ledger.copy(cp = cp.copy(foldedIds = listOf("0123456789abcdef", "fedcba9876543210:2").sorted())),
        )
        val text = BackupFormat.encode(BackupFormat.make(src.items, src.logs, src.hero, src.settings, true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18
        assertEquals(src.hero, BackupFormat.decodeHero(ok.data.rpg!!))
        val target = Stores(emptyList(), emptyList(), RpgState(heroClass = "KNIGHT", gold = 5))
        assertTrue(engine(target).restore(ok.data) is RestoreResult.Restored)
        assertEquals(src.hero, target.hero)
        assertEquals(src.fp(), target.fp())
        // A format-16 (and, P5-03a, a format-17) app refuses the file before anything changes.
        assertFalse(BackupCheck.inspect(text, true, current = 16) is Inspection.Ok)
        assertFalse(BackupCheck.inspect(text, true, current = 17) is Inspection.Ok)
    }

    @Test fun t18_olderBackupsWithoutTheNewDataStillRestoreAndMigrateOnce() = runBlocking {
        val src = played()
        // What build 101 wrote: the same hero without "stable" (an older app doesn't know the field).
        val legacyHero = src.hero.copy(stable = com.hobbies.tracker.rpg.StableRewards())
        val data = BackupFormat.make(src.items, src.logs, legacyHero, src.settings, true, "test", t0)
        val obj = Json.parseToJsonElement(BackupFormat.encode(data)).jsonObject
        val rpg = JsonObject(obj["rpg"]!!.jsonObject - "stable")
        val stripped = BackupFormat.seal(BackupFormat.decode(JsonObject(obj + ("rpg" to rpg)).toString()).copy(checksum = null))
        val ok = BackupCheck.inspect(BackupFormat.encode(stripped), true) as Inspection.Ok
        val target = Stores(emptyList(), emptyList(), RpgState())
        assertTrue(engine(target).restore(ok.data) is RestoreResult.Restored)
        assertEquals(0, target.hero.stable.version)
        val now = t0 + 300 * hour
        // The next reward round migrates it once and pays nothing old.
        val (h, ev) = RewardRound.prepare(target.hero, Snapshot(target.items, target.logs), emptySet(), true, now)
        assertTrue("old logs pay nothing: ${ev.map { it.id }}", ev.none { Surprises.isSurprise(it.id) || it.id.startsWith("drop:") || it.id.startsWith("kill:") || it.id.startsWith("level:") })
        assertEquals(Stable.VERSION, h.state.stable.version)
    }

    @Test fun t19_t20_restoredHeroesPayEachRewardOnceAndOlderBackupsKeepTheirOwnClaims() = runBlocking {
        val older = played(20)
        val olderBackup = BackupFormat.make(older.items, older.logs, older.hero, older.settings, true, "test", t0)
        val newer = played(40)
        val now = t0 + 400 * hour
        assertEquals(emptyList<String>(), unpaid(newer, now).filter { !it.startsWith("quest") && !it.startsWith("raid") })
        // Restore the older backup onto the newer phone: its own claims, not the newer ones.
        assertTrue(engine(newer).restore(olderBackup) is RestoreResult.Restored)
        assertEquals(older.hero.claimed, newer.hero.claimed)
        val newerOnly = played(40).hero.claimed - older.hero.claimed
        assertTrue(newerOnly.isNotEmpty())
        assertTrue(newerOnly.none { it in newer.hero.claimed })
        // Restoring it again and repeating the reward round pays nothing twice.
        val fp = newer.fp()
        assertTrue(engine(newer).restore(olderBackup) is RestoreResult.Restored)
        assertEquals(fp, newer.fp())
        val first = unpaid(newer, older.logs.maxOf { it.at } + hour)
        assertTrue("nothing owed right after: $first", first.none { Surprises.isSurprise(it) || it.startsWith("drop:") || it.startsWith("level:") })
    }

    // ------------------------------------------------------------------ B03a corrections: format v4 and downgrades

    private fun fixtureText(name: String) = listOf(File("../test-fixtures/$name"), File("test-fixtures/$name")).first { it.exists() }.readText()

    @Test fun c09_aV4BackupIsRefusedByTheBuild101ReaderBeforeAnythingChanges() {
        val src = played()
        val text = BackupFormat.encode(BackupFormat.make(src.items, src.logs, src.hero, src.settings, true, "test", t0))
        // B03b raised the format to 5 (new day-rule fields), B04b to 6 (operations). The guarantees below are unchanged:
        // build 101 refuses the current format, the new reader still reads every older one, and a later format is refused.
        assertEquals(33, BackupFormat.decode(text).version) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17 (saved quests, goals); P5-01: 16 (story); P4-14b: 15 (marks); P4-12a: 14 (pictures); B17 closeout: 7, B18: 8 (shelf, favourite), B20: 9 (length), B21: 10 (runs), B22: 11 (tags), P4-03: 12 (kobo), P4-07: 13 (ledger)
        // The reader of build 101 (verbatim copy) refuses it at the first check. In that app a restore only starts after
        // this check says Ok (Backups.inspectFile -> preview -> restore), so nothing on the phone changes.
        val old = com.hobbies.tracker.backup.build101.BackupCheck.inspect(text, true)
        assertTrue("$old", old is com.hobbies.tracker.backup.build101.Inspection.Problem)
        assertTrue((old as com.hobbies.tracker.backup.build101.Inspection.Problem).reason.contains("newer version"))
        // The same old reader still accepts the older formats, and the new reader reads v1..v4.
        for (f in listOf("synthetic-save-v2.json", "synthetic-save-v3.json")) {
            assertTrue(f, com.hobbies.tracker.backup.build101.BackupCheck.inspect(fixtureText(f), true) is com.hobbies.tracker.backup.build101.Inspection.Ok)
            assertTrue(f, BackupCheck.inspect(fixtureText(f), true) is Inspection.Ok)
        }
        assertTrue(BackupCheck.inspect(fixtureText("b03a/synthetic-save-b03a-legacy-hero.json"), true) is Inspection.Ok)
        assertTrue(BackupCheck.inspect(text, true) is Inspection.Ok)
        // A file from a later format is refused by this app the same way.
        val v4 = BackupFormat.encode(BackupFormat.seal(BackupFormat.decode(text).copy(version = 4, checksum = null)))
        assertTrue("a v4 file from the B03a builds still opens", BackupCheck.inspect(v4, true) is Inspection.Ok)
        // (The current format is 8 since B18, so the "later" format is now 9.)
        val later = BackupFormat.encode(BackupFormat.seal(BackupFormat.decode(text).copy(version = BackupFormat.CURRENT + 1, checksum = null)))
        assertEquals(34, BackupFormat.CURRENT + 1) // P7-08: 33 (+1 = 34); P6-11b: 32 (+1 = 33); Media cards C2: 31 (+1 = 32); Media cards A: 30 (+1 = 31); P6-09: 29 (+1 = 30); P6-04a: 28; P6-01a turn 2: 27; P5-14b: 26; P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P5-02b: 17; P5-01: 16; P4-14b: 15; B22 raised the format to 11, P4-03 to 12, P4-07 to 13, P4-12a to 14
        assertFalse(BackupCheck.inspect(later, true) is Inspection.Ok)
    }

    @Test fun c09_aV3FileFromTheB03aTestBuildsWithStableDataStillRestoresExactly() = runBlocking {
        // Builds 102-107 wrote v3 files that already hold rpg.stable: they restore exactly, nothing is migrated again.
        val src = played()
        val v3 = BackupFormat.seal(BackupFormat.make(src.items, src.logs, src.hero, src.settings, true, "test", t0).copy(version = 3, checksum = null))
        val ok = BackupCheck.inspect(BackupFormat.encode(v3), true) as Inspection.Ok
        val target = Stores(emptyList(), emptyList(), RpgState(heroClass = "KNIGHT", gold = 5))
        assertTrue(engine(target).restore(ok.data) is RestoreResult.Restored)
        assertEquals(src.hero, target.hero)
        assertEquals(src.hero.stable.migration, target.hero.stable.migration)
    }

    @Test fun c04_theFreezeCompensationIsPaidOncePerSaveHistoryAcrossRestores() = runBlocking {
        // A pre-B03a hero with 2 bought freezes that the old rules spent on missed days.
        val items = listOf(Item(1, "Test Manga", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, totalChapters = 500, addedAt = t0))
        val logs = (0 until 12).filter { it !in setOf(3, 5, 7) }.mapIndexed { k, d ->
            LogEntry(k + 1L, 1, Moment.QUICK, MediaType.MANGA, t0 + d * 24 * hour, 6, 1.0, "PLUS")
        }
        val legacy = RpgState(heroClass = "MONK", startedAt = t0, seed = 77L, gold = 600, freezesBought = 2)
        val now = t0 + 12 * 24 * hour
        val phone = Stores(items, logs, legacy, PortableSettings(streakFreeze = false))
        fun round(at: Long): List<String> {
            val (h, ev) = RewardRound.prepare(phone.hero, Snapshot(phone.items, phone.logs, false), emptySet(), false, at)
            phone.hero = RewardRound.pay(h.state, ev, at, false) { _, _ -> null }.state.copy(lastLevel = h.level)
            return ev.map { it.id }
        }
        // Backup of the old save, before the update.
        val oldBackup = BackupFormat.make(items, logs, legacy, phone.settings, true, "test", t0)
        assertTrue(Stable.COMP_FREEZE_ID in round(now))
        val spent = phone.hero.stable.migration!!.freezesSpentOnPastDays
        assertEquals(2, spent)
        val comp = phone.hero.stable.tokens.filter { it.id.startsWith(Stable.COMP_FREEZE_ID) }
        assertEquals(spent, comp.size)
        assertEquals(600, phone.hero.gold)
        // Restarts, repeated rounds, a remote copy of an older hero state: never again.
        repeat(3) { assertFalse(Stable.COMP_FREEZE_ID in round(now + it * hour)) }
        // P7-04a (D532): a remote copy of an older hero state reaching this (writer) phone is only noted (SyncEngine), never
        // applied (the merge path is retired); a deliberate takeover of that older hero is the restore case below.
        assertFalse(Stable.COMP_FREEZE_ID in round(now + 5 * hour))
        assertEquals(comp, phone.hero.stable.tokens.filter { it.id.startsWith(Stable.COMP_FREEZE_ID) })
        // A backup made after the payout restores with it, and pays nothing more.
        val newBackup = BackupFormat.make(phone.items, phone.logs, phone.hero, phone.settings, true, "test", now + 6 * hour)
        assertTrue(engine(phone).restore(newBackup) is RestoreResult.Restored)
        assertFalse(Stable.COMP_FREEZE_ID in round(now + 7 * hour))
        assertEquals(spent, phone.hero.stable.tokens.count { it.id.startsWith(Stable.COMP_FREEZE_ID) })
        // Restoring the older save goes back to that history (without the payout): it is migrated and paid once there,
        // exactly like the first time - not a second payout on top of the first (the restore replaced the hero).
        assertTrue(engine(phone).restore(oldBackup) is RestoreResult.Restored)
        assertEquals(0, phone.hero.stable.version)
        assertTrue(Stable.COMP_FREEZE_ID in round(now + 8 * hour))
        assertEquals(spent, phone.hero.stable.tokens.count { it.id.startsWith(Stable.COMP_FREEZE_ID) })
        assertFalse(Stable.COMP_FREEZE_ID in round(now + 9 * hour))
    }
}
