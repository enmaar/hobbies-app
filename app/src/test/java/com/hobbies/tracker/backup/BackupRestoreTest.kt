package com.hobbies.tracker.backup

import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * B02b: complete backup, exact restore and recovery. Every test works on synthetic data in memory and a
 * temporary folder; nothing here touches a phone, a real save or the online profile.
 * Numbers in the names refer to the 17 scenarios of the B02b prompt (see master-kit/reports/B02b.md).
 */
class BackupRestoreTest {

    /** Simulates the app being killed: the engine only catches Exception, so this goes straight through. */
    class Killed : Error("killed")

    /** The phone's three stores, in memory. [failAt] makes one step fail (or be "killed"). */
    class FakeStores(
        var items: List<Item> = emptyList(),
        var logs: List<LogEntry> = emptyList(),
        var settings: PortableSettings = PortableSettings(),
        var hero: RpgState = RpgState(),
    ) : SaveStores {
        var failAt: String? = null
        var kill = false
        var failOnce = true
        /** Something else writing while a restore runs (a reward, a sync...). */
        var interfere: (() -> Unit)? = null
        var writes = 0

        private fun step(name: String) {
            if (failAt == name) {
                if (failOnce) failAt = null
                if (kill) throw Killed() else throw IllegalStateException("simulated failure at $name")
            }
        }
        override suspend fun readItems() = items
        override suspend fun readLogs() = logs
        override suspend fun replaceItemsAndLogs(items: List<Item>, logs: List<LogEntry>) {
            step("items"); writes++
            this.items = items; this.logs = logs
        }
        override suspend fun readSettings() = settings
        override suspend fun writeSettings(s: PortableSettings) { step("settings"); writes++; settings = s.over(settings) }
        override suspend fun readHero(): RpgState { step("verify"); return hero }
        /**
         * P4-07: like the phone, an exact hero write leaves a D142 restore mark; rollback and recovery clear it. Closeout
         * (finding 6): only for a hero the backup really carries ([imported]); the phone's own hero written back gets none.
         */
        var mark = false
        val imports = mutableListOf<Boolean>()
        override suspend fun writeHero(s: RpgState) = writeHero(s, imported = true)
        override suspend fun writeHero(s: RpgState, imported: Boolean) {
            step("hero"); writes++
            hero = s; mark = imported; imports += imported
            interfere?.invoke()
        }
        override suspend fun clearRestoreMark() { mark = false }
        /** ChatGPT P4-SAFE F01: the floors raised, in order, and what the journal said at that moment. */
        val floorCalls = mutableListOf<Pair<Long, Long>>()
        var journalAtFloors: String? = null
        var journalFile: File? = null
        override suspend fun raiseIdFloors(items: Long, logs: Long) {
            step("floors"); floorCalls += items to logs; journalAtFloors = journalFile?.takeIf { it.exists() }?.readText()
        }
        fun fp() = BackupFormat.fingerprint(items, logs, hero, settings)
    }

    private lateinit var dir: File
    private val clockStart = 1_800_000_000_000L
    private var tick = 0L
    private fun engine(s: SaveStores, test: Boolean = true) = RestoreEngine(s, dir, test, "test", clock = { clockStart + tick++ })

    @Before fun setUp() { dir = Files.createTempDirectory("b02b").toFile() }

    // ------------------------------------------------------------------ synthetic data

    private fun fixtureFile(name: String) = listOf(File("../test-fixtures/$name"), File("test-fixtures/$name")).first { it.exists() }
    private fun v2() = BackupFormat.decode(fixtureFile("synthetic-save-v2.json").readText())
    private fun v3Text() = fixtureFile("synthetic-save-v3.json").readText()

    private fun hero(gold: Int, claimed: Set<String>, stickers: Map<String, Int> = mapOf("TEST:alpha" to 2, "TEST:beta" to 1)) = RpgState(
        heroClass = "MONK", name = "Test Monk", startedAt = 1_795_000_000_000, seed = 9_007_199_254_740_993L,
        gold = gold, goldEarned = gold * 3, shards = 4, home = 2, freezesBought = 1, packsOpened = 3,
        perks = mapOf("SCHOLAR" to 2, "TREASURE" to 1), stickers = stickers, claimed = claimed, title = "first_finish", lastLevel = 5,
    )

    private val settingsA = PortableSettings(
        dailyGoal = 3, bedtimeEnabled = true, bedtimeHour = 22, bedtimeMinute = 30, bedtimeEpisodes = 2, streakFreeze = true,
        windDown = true, windDownDnd = false, autoOpenListen = true, driveEndPrompt = true, listenPackage = "com.example.listen",
        mihonPackage = "com.example.mihon", anilistUser = null, steamId = null, listenSync = false, shortsBlock = true, weeklyRecap = true,
        scrollApps = listOf("com.example.scroll"), achievements = listOf("first_finish", "streak_3"),
        milestones = listOf("1795300000000|🏁|Finished a test title"), pauseDays = "", pausedSince = "",
        caught = 2, caughtWeek = "2026-W47", caughtPrevWeek = "2026-W46", choseHobby = 1, blockCount = 4,
    )

    /** A phone with the v2 fixture's library, a hero and settings: the "current save". */
    private fun phone(): FakeStores {
        val d = v2()
        return FakeStores(d.items, d.logs, settingsA, hero(500, setOf("log:1", "log:2", "log:3", "boss:1")))
    }

    private fun v3Of(s: FakeStores, test: Boolean = true) =
        BackupFormat.make(s.items, s.logs, s.hero, s.settings, test, "test", 1_799_000_000_000)

    private fun ok(text: String, test: Boolean = true): Inspection.Ok =
        BackupCheck.inspect(text, test) as? Inspection.Ok ?: throw AssertionError("expected Ok but got ${BackupCheck.inspect(text, test)}")

    private fun problem(text: String, test: Boolean = true): String =
        (BackupCheck.inspect(text, test) as? Inspection.Problem ?: throw AssertionError("expected a problem for this file")).reason

    // ------------------------------------------------------------------ 1. v1 / v2 compatibility

    @Test fun s01_v2FixtureStillReadsWithWarnings() {
        val i = ok(fixtureFile("synthetic-save-v2.json").readText(), test = true)
        assertEquals(2, i.preview.version)
        assertEquals(10, i.preview.items); assertEquals(16, i.preview.logs)
        assertFalse(i.preview.verified)
        assertTrue(i.warnings.any { "older backup" in it && "can't tell which app made it" in it })
        assertTrue(i.warnings.any { "no hero" in it })
        assertTrue(i.warnings.any { "no settings" in it })
    }

    @Test fun s01_v1BackupKeepsCurrentHeroAndSettings() = runBlocking {
        val s = phone()
        val before = s.hero
        val d = v2()
        val v1 = BackupData(1, d.items.take(3), d.logs.filter { l -> d.items.take(3).any { it.id == l.itemId } })
        val r = engine(s).restore(ok(BackupFormat.encode(v1)).data)
        assertTrue(r.toString(), r is RestoreResult.Restored)
        assertEquals(3, s.items.size)
        assertEquals(before, s.hero)
        assertEquals(settingsA.normalized(), s.settings.normalized())
        // P4-07 closeout (finding 6): the phone's own hero was written back, not imported: no restore mark for it.
        assertEquals(listOf(false), s.imports)
        assertFalse(s.mark)
    }

    @Test fun s01_v2BackupWithHeroRestoresThatHeroExactly() = runBlocking {
        val s = phone()
        val old = hero(40, setOf("log:1"))
        val d = v2().copy(rpg = Json.encodeToJsonElement(RpgState.serializer(), old))
        val r = engine(s).restore(ok(BackupFormat.encode(d)).data)
        assertTrue(r is RestoreResult.Restored)
        assertEquals(old, s.hero)
        assertEquals(settingsA.normalized(), s.settings.normalized()) // v2 has no settings: kept
        // P4-07 closeout (finding 6): this hero came from the backup: imported, with its mark.
        assertEquals(listOf(true), s.imports)
        assertTrue(s.mark)
    }

    // ------------------------------------------------------------------ 2. v3 round trip

    @Test fun s02_v3RoundTripIsExact() = runBlocking {
        val src = phone()
        val text = BackupFormat.encode(v3Of(src))
        val i = ok(text)
        assertTrue(i.preview.verified)
        assertEquals(BackupFormat.CURRENT, i.preview.version)
        val target = FakeStores()
        val r = engine(target).restore(i.data)
        assertTrue(r.toString(), r is RestoreResult.Restored)
        assertEquals(src.fp(), target.fp())
        // Encoding the restored save again gives the same contents (only the date differs).
        assertEquals(text, BackupFormat.encode(v3Of(target)))
    }

    @Test fun s02_v3FixtureIsValidAndSealed() {
        val text = v3Text()
        val d = BackupFormat.decode(text)
        assertEquals("Fixture seal; if this fails after a format change, the expected seal is: " + BackupFormat.checksumOf(d), BackupFormat.checksumOf(d), d.checksum)
        val i = ok(text)
        assertEquals(10, i.preview.items); assertEquals(16, i.preview.logs)
        assertEquals("Test Monk", i.preview.heroName); assertEquals(345, i.preview.gold)
        assertTrue(i.preview.hasSettings)
    }

    // ------------------------------------------------------------------ B20 final closeout C01

    @Test fun c01_aSealedBuild192BackupWithLengthsAndBossRunsRestoresWithoutResealing() = runBlocking {
        // Written and sealed by build 192's own backup code (test-fixtures/b20, commit 1863ed2), read here as it is.
        val text = fixtureFile("b20/build192-backup.json").readText()
        val i = ok(text)
        assertTrue("the seal build 192 wrote still matches", i.preview.verified)
        assertEquals(9, i.data.version)
        assertEquals(i.data.checksum, BackupFormat.checksumOf(i.data))
        val game = i.data.items.single { it.id == 1L }.length!!
        assertEquals(600, game.minutes); assertTrue(game.isManual)
        assertEquals(null, game.episodes); assertEquals(null, game.found)
        assertEquals(true, i.data.items.single { it.id == 2L }.length!!.ongoing)
        // Restored exactly (same fingerprint as the file's contents), and the file itself was never changed.
        val target = FakeStores()
        val r = engine(target).restore(i.data)
        assertTrue(r.toString(), r is RestoreResult.Restored)
        val hero = BackupFormat.decodeHero(i.data.rpg!!)
        assertEquals(BackupFormat.fingerprint(i.data.items, i.data.logs, hero, i.data.settings!!.over(PortableSettings())), target.fp())
        assertEquals(text, fixtureFile("b20/build192-backup.json").readText())
        // Its boss runs (build 192's shape) start again from the boss as it is, keeping their max HP.
        assertEquals(setOf("1", "2", "3", "4"), target.hero.stable.bosses.keys)
        val runs = Rpg.advanceRuns(target.hero.stable.bosses, target.items)
        for ((k, run) in runs) { assertEquals(target.hero.stable.bosses[k]!!.maxHp, run.maxHp); assertTrue(run.kind.isNotEmpty()) }
        // A backup made now from that save is sealed and reads back the same (the unset counts are still not written).
        val again = BackupFormat.encode(BackupFormat.make(target.items, target.logs, target.hero, target.settings, true, "test", 1_799_000_000_000))
        assertTrue(ok(again).preview.verified)
        assertFalse(again.contains("\"episodes\"") || again.contains("\"planned\"") || again.contains("\"found\""))
    }

    // ------------------------------------------------------------------ 3. exact hero, gold, equipment, stickers, claims

    @Test fun s03_heroIsRestoredExactlyIncluding64BitSeed() = runBlocking {
        val d = ok(v3Text()).data
        val expected = BackupFormat.decodeHero(d.rpg!!)
        assertEquals(9_007_199_254_740_993L, expected.seed)
        val s = phone()
        assertTrue(engine(s).restore(d) is RestoreResult.Restored)
        assertEquals(expected, s.hero)
        assertEquals(345, s.hero.gold); assertEquals(2, s.hero.home); assertEquals(mapOf("SCHOLAR" to 2, "TREASURE" to 1), s.hero.perks)
        assertEquals(3, s.hero.stickers["TEST:alpha"]) // duplicates kept
        assertEquals(expected.claimed, s.hero.claimed)
        assertEquals(expected.recentSurprises, s.hero.recentSurprises)
    }

    // ------------------------------------------------------------------ 4. settings and achievements

    @Test fun s04_settingsAndAchievementsAreRestored() = runBlocking {
        val d = ok(v3Text()).data
        val s = phone()
        assertTrue(engine(s).restore(d) is RestoreResult.Restored)
        assertEquals(d.settings!!.normalized(), s.settings.normalized())
        assertEquals(listOf("first_finish", "streak_3"), s.settings.achievements)
        assertEquals(2, s.settings.dailyGoal); assertEquals(45, s.settings.bedtimeMinute)
    }

    @Test fun s04_portableSettingsCoverAchievementsMilestonesAndBreaks() {
        val p = PortableSettings.from(Settings(unlocked = setOf("b", "a"), milestones = setOf("1|x|one", "3|y|three"), pauseDays = "2026-11-01", scrollApps = setOf("z", "y")))
        assertEquals(listOf("a", "b"), p.achievements)
        assertEquals(listOf("3|y|three", "1|x|one"), p.milestones)
        assertEquals("2026-11-01", p.pauseDays)
        assertEquals(listOf("y", "z"), p.scrollApps)
    }

    // ------------------------------------------------------------------ 5. an older backup does not keep newer claims

    @Test fun s05_olderBackupReplacesClaimsInsteadOfMerging() = runBlocking {
        val older = phone().apply { hero = hero(100, setOf("log:1")) }
        val backup = v3Of(older)
        val now = phone().apply { hero = hero(900, setOf("log:1", "log:2", "log:3", "boss:1", "quest:w1")) }
        assertTrue(engine(now).restore(ok(BackupFormat.encode(backup)).data) is RestoreResult.Restored)
        assertEquals(setOf("log:1"), now.hero.claimed)
        assertEquals(100, now.hero.gold)
    }

    // ------------------------------------------------------------------ 6. no duplicate rewards after restore or restart

    @Test fun s06_noRewardIsPaidTwiceAfterRestoreOrRestart() = runBlocking {
        val src = phone()
        // Give the hero every reward its history has earned so far.
        val snap0 = Snapshot(src.items, src.logs)
        val start = hero(0, emptySet())
        val all = Rpg.events(Rpg.hero(snap0, start, emptySet(), true), snap0).map { it.id }.toSet()
        src.hero = start.copy(claimed = all, gold = 777)
        val text = BackupFormat.encode(v3Of(src))

        val target = FakeStores()
        assertTrue(engine(target).restore(ok(text).data) is RestoreResult.Restored)
        fun unpaid(s: FakeStores): List<String> {
            val snap = Snapshot(s.items, s.logs)
            return Rpg.events(Rpg.hero(snap, s.hero, emptySet(), true), snap).map { it.id }.filter { it !in s.hero.claimed }
        }
        assertEquals(emptyList<String>(), unpaid(target))
        assertEquals(777, target.hero.gold)
        // "Restart": a fresh engine on the same stores finds nothing to do and changes nothing.
        val fp = target.fp()
        assertEquals(null, engine(target).recoverIfNeeded())
        assertEquals(fp, target.fp())
        // Restoring the same backup again is harmless too.
        assertTrue(engine(target).restore(ok(text).data) is RestoreResult.Restored)
        assertEquals(fp, target.fp()); assertEquals(emptyList<String>(), unpaid(target))
    }

    // ------------------------------------------------------------------ 7. corrupted, truncated or invalid files

    @Test fun s07_damagedFilesAreRejectedBeforeAnythingChanges() {
        val good = BackupFormat.encode(v3Of(phone()))
        val obj = Json.parseToJsonElement(good).jsonObject
        fun with(key: String, v: kotlinx.serialization.json.JsonElement?) =
            JsonObject(if (v == null) obj - key else obj + (key to v)).toString()

        assertTrue(problem(good.replace("\"gold\": 500", "\"gold\": 501")).contains("seal"))
        assertTrue(problem(good.substring(0, good.length / 2)).contains("damaged or incomplete"))
        assertTrue(problem(good.dropLast(3)).contains("damaged or incomplete"))
        assertTrue(problem("").contains("empty"))
        assertTrue(problem("not json at all").contains("isn't a Hobbies backup"))
        assertTrue(problem("{\"hello\":1}").contains("isn't a Hobbies backup"))
        assertTrue(problem(with("version", JsonPrimitive(99))).contains("newer version"))
        assertTrue(problem(with("version", JsonPrimitive(0))).contains("isn't a Hobbies backup"))
        assertTrue(problem(with("checksum", null)).contains("seal is missing"))
        assertTrue(problem(with("format", JsonPrimitive("other-app"))).contains("isn't a Hobbies backup"))
        assertTrue(problem(" ".repeat(10) + "x".repeat((BackupFormat.MAX_BYTES + 1).toInt())).contains("too big"))
    }

    @Test fun s07_brokenContentsAreRejected() {
        val d = v2()
        fun enc(x: BackupData) = BackupFormat.encode(x)
        assertTrue(problem(enc(d.copy(items = d.items + d.items.first()))).contains("same title number twice"))
        assertTrue(problem(enc(d.copy(items = d.items + d.items.first().copy(id = 0)))).contains("without a valid number"))
        assertTrue(problem(enc(d.copy(logs = d.logs + d.logs.first()))).contains("same history entry twice"))
        assertTrue(problem(enc(d.copy(rpg = JsonPrimitive("not a hero")))).contains("hero in this backup is damaged"))
        // A sealed v3 file with a damaged hero: the seal matches, the hero check still catches it.
        val bad = BackupFormat.seal(v3Of(phone()).copy(rpg = JsonObject(mapOf("gold" to JsonPrimitive("lots")))))
        assertTrue(problem(enc(bad)).contains("hero in this backup is damaged"))
    }

    // ------------------------------------------------------------------ 8. cancelling is safe

    @Test fun s08_checkingAndCancellingChangesNothing() {
        val s = phone()
        val fp = s.fp()
        BackupCheck.inspect(BackupFormat.encode(v3Of(phone().apply { hero = hero(1, emptySet()) })), true)
        // The owner taps Cancel: the engine is never called.
        assertEquals(fp, s.fp())
        assertEquals(0, s.writes)
        assertEquals(0, dir.listFiles()!!.size)
    }

    // ------------------------------------------------------------------ 9. recovery from a failed or interrupted restore

    @Test fun s09_failureAtAnyStepRollsBackExactly() = runBlocking {
        for (step in listOf("items", "settings", "hero")) {
            val s = phone()
            val fp = s.fp()
            s.failAt = step
            val r = engine(s).restore(ok(v3Text()).data)
            assertTrue("$step: $r", r is RestoreResult.RolledBack)
            assertEquals("$step: everything is back", fp, s.fp())
            assertFalse(File(dir, RestoreEngine.JOURNAL).exists())
            assertTrue((r as RestoreResult.RolledBack).safetyCopy.startsWith("before-restore-"))
            // P4-07 (round 1 B-F6): the phone's own hero is back, so no restore mark is left for it.
            assertFalse("$step: no restore mark after a rollback", s.mark)
            // P4-07 closeout (finding 6): the rollback writes the phone's own hero back as not imported.
            if (s.imports.isNotEmpty()) assertFalse("$step: the rollback's hero is not imported", s.imports.last())
        }
    }

    @Test fun s09_killedDuringRestoreIsRecoveredOnNextStart() = runBlocking {
        for (step in listOf("settings", "hero")) {
            dir.listFiles()!!.forEach { it.delete() }
            // One title fewer than the backup, so even a half-finished restore is visible.
            val s = phone().apply { items = items.drop(1) }
            val fp = s.fp()
            s.failAt = step; s.kill = true
            try { engine(s).restore(ok(v3Text()).data); fail("should have been killed") } catch (_: Killed) {}
            assertNotEquals("$step: half restored", fp, s.fp())
            assertTrue(engine(s).restoreInProgress())
            // A new restore is refused until the old one is cleaned up.
            assertTrue(engine(s).restore(ok(v3Text()).data) is RestoreResult.NotStarted)
            // Next app start:
            val r = engine(s).recoverIfNeeded()
            assertTrue("$step: $r", r is RestoreResult.RolledBack)
            assertEquals("$step: the save before the restore is back", fp, s.fp())
            assertFalse(engine(s).restoreInProgress())
            // P4-07 (round 2 D-F3): recovery on the next start leaves no restore mark either.
            assertFalse("$step: no restore mark after recovery", s.mark)
        }
    }

    @Test fun s09_missingOrDamagedSafetyCopyNeedsRecoveryAndKeepsTheNotes() = runBlocking {
        val s = phone()
        s.failAt = "hero"; s.kill = true
        try { engine(s).restore(ok(v3Text()).data) } catch (_: Killed) {}
        val copy = dir.listFiles()!!.first { it.name.startsWith("before-restore-") }
        copy.writeText(copy.readText().dropLast(10))
        assertTrue(engine(s).recoverIfNeeded() is RestoreResult.NeedsRecovery)
        assertTrue("the notes stay, so nothing pretends to be fine", engine(s).restoreInProgress())
    }

    @Test fun s09_whenRollbackAlsoFailsItIsRetriedOnStart() = runBlocking {
        val s = phone()
        val fp = s.fp()
        s.failAt = "hero"; s.failOnce = false
        val r = engine(s).restore(ok(v3Text()).data)
        assertTrue(r.toString(), r is RestoreResult.NeedsRecovery)
        assertTrue(engine(s).restoreInProgress())
        s.failAt = null
        assertTrue(engine(s).recoverIfNeeded() is RestoreResult.RolledBack)
        assertEquals(fp, s.fp())
    }

    // ------------------------------------------------------------------ 10. storage unavailable, no permission, no space

    @Test fun s10_noSafetyCopyMeansNoRestore() = runBlocking {
        val s = phone()
        val fp = s.fp()
        val blocked = File(dir, "not-a-folder").apply { writeText("x") }
        val r = RestoreEngine(s, File(blocked, "backups"), true, "test").restore(ok(v3Text()).data)
        assertTrue(r.toString(), r is RestoreResult.NotStarted)
        assertEquals(fp, s.fp()); assertEquals(0, s.writes)
    }

    @Test fun s10_readOnlyFolderMeansNoRestore() = runBlocking {
        val ro = File(dir, "ro").apply { mkdirs(); setWritable(false) }
        if (ro.canWrite()) return@runBlocking // running as root: the OS ignores the flag, covered by the test above
        val s = phone()
        val r = RestoreEngine(s, ro, true, "test").restore(ok(v3Text()).data)
        assertTrue(r is RestoreResult.NotStarted)
        assertEquals(0, s.writes)
    }

    // ------------------------------------------------------------------ 11. a failed backup keeps the last good one

    @Test fun s11_failedWriteNeverReplacesTheLastGoodBackup() {
        val target = File(dir, "hobbies-2026-11-30.json")
        val good = BackupFormat.encode(v3Of(phone()))
        LocalFiles.writeVerified(target, good, true)
        assertEquals(good, target.readText())
        try { LocalFiles.writeVerified(target, good.dropLast(20), true); fail() } catch (_: IllegalStateException) {}
        assertEquals("the last good backup is untouched", good, target.readText())
        assertFalse("no half file left behind", File(target.path + ".tmp").exists())
        // The real app never writes a file labelled "test" as one of its backups.
        try { LocalFiles.writeVerified(File(dir, "p.json"), BackupFormat.encode(v3Of(phone(), test = true)), isTestApp = false); fail() } catch (_: IllegalStateException) {}
    }

    @Test fun s11_folderPruningKeepsTheNewestAndOnlyTouchesOurFiles() {
        val names = (1..9).map { "hobbies-backup-2026-11-%02d-1200.json".format(it) } + listOf("hobbies-backup-2026-11-09-1200 (1).json", "notes.json", "hobbies-TEST-backup-2026-11-01-1200.json")
        val ours = names.filter { FolderNames.isOurs(it, "hobbies-backup") }
        assertEquals(10, ours.size)
        val prune = FolderNames.toPrune(ours, Backups.KEEP_FOLDER - 1)
        assertEquals(4, prune.size)
        assertTrue(prune.none { "-11-09-" in it || "-11-08-" in it })
        assertTrue(prune.all { FolderNames.isOurs(it, "hobbies-backup") })
    }

    // ------------------------------------------------------------------ 12. production refuses test backups

    @Test fun s12_realAppRefusesTestBackups() {
        val testFile = BackupFormat.encode(v3Of(phone(), test = true))
        assertTrue(problem(testFile, test = false).contains("Hobbies Test"))
        assertTrue(problem(v3Text(), test = false).contains("Hobbies Test"))
        // Relabelling a test file breaks its seal.
        assertTrue(problem(testFile.replace("\"environment\": \"test\"", "\"environment\": \"production\""), test = false).contains("seal"))
        // The test app may read a real backup, with a warning.
        val prod = ok(BackupFormat.encode(v3Of(phone(), test = false)), test = true)
        assertTrue(prod.warnings.any { "real Hobbies app" in it })
    }

    @Test fun s12_realAppRefusesTestBackupsInTheEngineToo() = runBlocking {
        // Even the safety copy a test app makes is labelled "test".
        val s = phone()
        engine(s, test = true).restore(ok(v3Text()).data)
        val copy = dir.listFiles()!!.first { it.name.startsWith("before-restore-") }
        assertTrue(BackupCheck.inspect(copy.readText(), false) is Inspection.Problem)
    }

    // ------------------------------------------------------------------ 13. the test app can't replace real backups

    @Test fun s13_testAndRealBackupNamesNeverOverlap() {
        val real = "hobbies-backup"; val test = "hobbies-TEST-backup"
        assertFalse(FolderNames.isOurs("hobbies-TEST-backup-2026-11-30-1200.json", real))
        assertFalse(FolderNames.isOurs("hobbies-backup-2026-11-30-1200.json", test))
        assertTrue(FolderNames.isOurs("hobbies-backup-2026-11-30-1200.json", real))
        assertTrue(FolderNames.isOurs("hobbies-backup-2026-11-30.json", real))
        assertFalse(FolderNames.isOurs("hobbies-backup.json", real)) // the old single file is never pruned
        val mixed = listOf("hobbies-backup-2026-11-01-1200.json", "hobbies-TEST-backup-2026-11-02-1200.json")
        assertEquals(emptyList<String>(), FolderNames.toPrune(mixed.filter { FolderNames.isOurs(it, test) }, 0).filter { it.startsWith("hobbies-backup") })
    }

    // ------------------------------------------------------------------ 14. nothing else can write during a restore

    @Test fun s14_aWriteDuringRestoreIsCaughtAndRolledBack() = runBlocking {
        val s = phone()
        val fp = s.fp()
        var once = true
        s.interfere = { if (once) { once = false; s.hero = s.hero.copy(gold = s.hero.gold + 50, claimed = s.hero.claimed + "sneaky") } }
        val r = engine(s).restore(ok(v3Text()).data)
        assertTrue(r.toString(), r is RestoreResult.RolledBack)
        assertEquals(fp, s.fp())
    }

    @Test fun s14_restoreGuardMarksEveryRestore() {
        val g0 = RestoreGuard.generation
        RestoreGuard.active = true
        assertTrue(RestoreGuard.generation > g0)
        RestoreGuard.active = false
        assertFalse(RestoreGuard.active)
    }

    // ------------------------------------------------------------------ 15. no secrets in a backup

    @Test fun s15_backupsNeverContainSecretsOrDeviceSettings() {
        val secret = Settings(
            carBtAddress = "AA:BB:CC:DD:EE:FF", backupUri = "content://secret/file",
            backupFolderUri = "content://secret/folder", backupError = "private error text",
        )
        val p = PortableSettings.from(secret)
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), RpgState(), p, false, "1", 1))
        listOf("RAWG-SECRET-123", "AA:BB:CC:DD:EE:FF", "content://", "private error text").forEach { assertFalse(it, it in text) }
        val fields = PortableSettings.serializer().descriptor.let { d -> (0 until d.elementsCount).map { d.getElementName(it).lowercase() } }
        listOf("key", "token", "password", "secret", "uri", "address", "email", "session").forEach { bad ->
            assertTrue("no field like '$bad': $fields", fields.none { bad in it })
        }
    }

    // ------------------------------------------------------------------ 16. data from older builds still loads

    @Test fun s16_backupFromBuild86FormatStillRestores() = runBlocking {
        // Build 86 wrote format 2: {version, items, logs, rpg}.
        val s = FakeStores()
        val r = engine(s).restore(ok(fixtureFile("synthetic-save-v2.json").readText()).data)
        assertTrue(r.toString(), r is RestoreResult.Restored)
        assertEquals(10, s.items.size); assertEquals(16, s.logs.size)
    }

    // ------------------------------------------------------------------ backup health header

    @Test fun healthIsOnlyGreenWithACheckedCopyOutsideThePhone() {
        val now = 2_000_000_000_000L
        val h = 3_600_000L
        fun sum(lp: Long, le: Long, set: Boolean, lf: Long, fe: Long, pending: Boolean = false) = BackupStatus.summary(lp, le, set, lf, fe, pending, now)
        assertEquals(BackupHealth.NONE, sum(0, 0, false, 0, 0).health)
        // Only on the phone: never "protected".
        sum(now - h, 0, false, 0, 0).let { assertEquals(BackupHealth.PHONE_ONLY, it.health); assertEquals(CopyState.VERIFIED, it.phone); assertEquals(CopyState.NOT_SET_UP, it.folder) }
        assertEquals(BackupHealth.PROTECTED, sum(now - h, 0, true, now - h, 0).health)
        // Folder chosen but no checked copy there yet, or an old one.
        assertEquals(BackupHealth.OLD, sum(now - h, 0, true, 0, 0).health)
        assertEquals(BackupHealth.OLD, sum(now - h, 0, true, now - 3 * 24 * h, 0).health)
        assertEquals(BackupHealth.OLD, sum(now - 3 * 24 * h, 0, false, 0, 0).health)
        // Failures, each place on its own.
        sum(now - h, 0, true, now - 2 * h, now - 60_000).let { assertEquals(BackupHealth.PROBLEM, it.health); assertEquals(CopyState.VERIFIED, it.phone); assertEquals(CopyState.FAILED, it.folder) }
        sum(now - h, now - 60_000, true, now - h, 0).let { assertEquals(BackupHealth.PROBLEM, it.health); assertEquals(CopyState.FAILED, it.phone) }
        assertEquals(BackupHealth.PROTECTED, sum(now - 60_000, now - h, true, now - 60_000, now - h).health)
        // A restore that needs finishing comes first.
        assertEquals(BackupHealth.RESTORE_PENDING, sum(now - h, 0, true, now - h, 0, pending = true).health)
    }

    // ------------------------------------------------------------------ review corrections (B02b follow-up)

    @After fun resetFiles() { LocalFiles.open = { java.io.FileOutputStream(it) } }

    /** A save that changes while it is being read, like a +1 or a reward arriving during a backup. */
    @Test fun f01_backupSnapshotIsOneConsistentMoment() = runBlocking {
        val s = phone()
        var reads = 0
        val extra = s.logs.first()
        val churning = object : SaveStores by s {
            override suspend fun readLogs(): List<LogEntry> {
                reads++
                // The first three reads each see one more +1 (and the hero gets paid for it): the save is moving.
                if (reads <= 3) {
                    s.logs = s.logs + extra.copy(id = 1000L + reads)
                    s.hero = s.hero.copy(gold = s.hero.gold + 10, claimed = s.hero.claimed + "log:${1000 + reads}")
                }
                return s.logs
            }
        }
        val snap = engine(churning).snapshot()
        // The backup equals the save as it finally was, as one whole: every +1 together with its reward.
        assertEquals(s.fp(), BackupFormat.fingerprint(snap.items, snap.logs, BackupFormat.decodeHero(snap.rpg!!), snap.settings))
        assertEquals(snap.logs.count { it.id > 1000 }, BackupFormat.decodeHero(snap.rpg!!).claimed.count { it.startsWith("log:100") })
        assertEquals("read until two readings matched", 4, reads)
    }

    @Test fun f02_aSaveThatNeverStopsChangingIsNotBackedUp() = runBlocking {
        val s = phone()
        var n = 0
        val busy = object : SaveStores by s {
            override suspend fun readHero(): RpgState { n++; s.hero = s.hero.copy(gold = s.hero.gold + 1); return s.hero }
        }
        try { engine(busy).snapshot(); fail() } catch (e: IllegalStateException) { assertTrue(e.message!!.contains("kept changing")) }
        // And a restore that can't make its safety copy changes nothing.
        val fpBefore = s.fp()
        val r = engine(busy).restore(ok(v3Text()).data)
        assertTrue(r is RestoreResult.NotStarted)
        assertEquals(0, s.writes)
        assertNotEquals(fpBefore, s.fp()) // only the simulated outside writer changed it
    }

    @Test fun f03_killedJustBeforeAndJustAfterTheCommitPoint() = runBlocking {
        // Killed after the notes were written, before anything changed: next start puts back the same save.
        run {
            dir.listFiles()!!.forEach { it.delete() }
            val s = phone(); val fp = s.fp()
            val e = RestoreEngine(s, dir, true, "test", checkpoint = { if (it == "journal-written") throw Killed() })
            try { e.restore(ok(v3Text()).data); fail() } catch (_: Killed) {}
            assertEquals(0, s.writes)
            assertTrue(engine(s).recoverIfNeeded() is RestoreResult.RolledBack)
            assertEquals(fp, s.fp())
        }
        // Killed after the restored save was checked and marked finished: next start keeps the restored save.
        run {
            dir.listFiles()!!.forEach { it.delete() }
            val s = phone()
            val e = RestoreEngine(s, dir, true, "test", checkpoint = { if (it == "committed") throw Killed() })
            try { e.restore(ok(v3Text()).data); fail() } catch (_: Killed) {}
            val restored = s.fp()
            assertTrue(engine(s).restoreInProgress())
            val r = engine(s).recoverIfNeeded()
            assertTrue(r.toString(), r is RestoreResult.Restored)
            assertEquals(restored, s.fp())
            assertFalse(engine(s).restoreInProgress())
            val target = FakeStores(); engine(target).restore(ok(v3Text()).data)
            assertEquals("it really is the backup", target.fp(), s.fp())
        }
    }

    /** ChatGPT P4-SAFE F01: the number floors are raised durably BEFORE the restore is marked finished. */
    @Test fun p4safe_floorsAreRaisedBeforeTheCommitAndAFailureRollsBack() = runBlocking {
        // Normal restore: called once with the restored hero's claims, while the journal still says "not finished".
        run {
            dir.listFiles()!!.forEach { it.delete() }
            val s = phone(); s.journalFile = File(dir, RestoreEngine.JOURNAL)
            val data = ok(v3Text()).data
            val r = engine(s).restore(data)
            assertTrue(r.toString(), r is RestoreResult.Restored)
            assertEquals(listOf(com.hobbies.tracker.rpg.HeroIdRefs.floors(s.hero)), s.floorCalls)
            // Never below what the rule before F02 raised (claimed kill/drop/boss/enc and session ids).
            val old = com.hobbies.tracker.data.Ids.claimedFloors(s.hero.claimed)
            assertTrue("${s.floorCalls} vs $old", s.floorCalls.single().first >= old.first && s.floorCalls.single().second >= old.second)
            assertTrue("the restored hero names title 1 (boss:1)", s.floorCalls.single().first >= 1)
            val j = s.journalAtFloors
            assertTrue("the restore journal is still open (not committed) when the floors are raised", j != null && !j.contains("\"committed\":true"))
        }
        // The floor write fails: the restore is put back exactly, nothing half-done.
        run {
            dir.listFiles()!!.forEach { it.delete() }
            val s = phone(); val fp = s.fp()
            s.failAt = "floors"
            val r = engine(s).restore(ok(v3Text()).data)
            assertTrue(r.toString(), r is RestoreResult.RolledBack)
            assertEquals(fp, s.fp())
        }
        // Killed right after the floors, before the commit: next start puts the old save back (floors only ever rise).
        run {
            dir.listFiles()!!.forEach { it.delete() }
            val s = phone(); val fp = s.fp()
            val e = RestoreEngine(s, dir, true, "test", checkpoint = { if (it == "floors-raised") throw Killed() })
            try { e.restore(ok(v3Text()).data); fail() } catch (_: Killed) {}
            assertEquals(1, s.floorCalls.size)
            assertTrue(engine(s).recoverIfNeeded() is RestoreResult.RolledBack)
            assertEquals(fp, s.fp())
        }
        // Killed after the commit: the floors were already raised for the restored hero.
        run {
            dir.listFiles()!!.forEach { it.delete() }
            val s = phone()
            val e = RestoreEngine(s, dir, true, "test", checkpoint = { if (it == "committed") throw Killed() })
            try { e.restore(ok(v3Text()).data); fail() } catch (_: Killed) {}
            assertEquals(listOf(com.hobbies.tracker.rpg.HeroIdRefs.floors(s.hero)), s.floorCalls)
            assertTrue(engine(s).recoverIfNeeded() is RestoreResult.Restored)
        }
    }

    @Test fun f04_theSafetyCopyOfAnUnfinishedRestoreIsProtected() = runBlocking {
        val s = phone()
        s.failAt = "hero"; s.kill = true
        try { engine(s).restore(ok(v3Text()).data) } catch (_: Killed) {}
        val name = engine(s).protectedCopy()
        assertTrue(name!!.startsWith("before-restore-"))
        assertTrue(File(dir, name).exists())
        assertTrue(engine(s).recoverIfNeeded() is RestoreResult.RolledBack)
        assertEquals(null, engine(s).protectedCopy())
    }

    @Test fun f05_noSpaceOrNoPermissionKeepsTheLastGoodBackup() = runBlocking {
        val target = File(dir, "hobbies-2026-11-30.json")
        val good = BackupFormat.encode(v3Of(phone()))
        LocalFiles.writeVerified(target, good, true)
        // A full disk: the write stops halfway.
        LocalFiles.open = { f -> object : java.io.FileOutputStream(f) {
            var n = 0
            override fun write(b: ByteArray, off: Int, len: Int) { if (n + len > 100) throw java.io.IOException("write failed: ENOSPC (No space left on device)"); n += len; super.write(b, off, len) }
            override fun write(b: ByteArray) = write(b, 0, b.size)
        } }
        try { LocalFiles.writeVerified(target, BackupFormat.encode(v3Of(phone().apply { hero = hero(1, emptySet()) })), true); fail() } catch (e: java.io.IOException) { assertTrue("ENOSPC" in e.message!!) }
        assertEquals(good, target.readText()); assertFalse(File(target.path + ".tmp").exists())
        // A restore can't make its safety copy: nothing changes.
        val s = phone(); val fp = s.fp()
        assertTrue(engine(s).restore(ok(v3Text()).data) is RestoreResult.NotStarted)
        assertEquals(fp, s.fp()); assertEquals(0, s.writes)
        // No permission.
        LocalFiles.open = { throw java.io.FileNotFoundException("${it.path}: open failed: EACCES (Permission denied)") }
        try { LocalFiles.writeVerified(target, good, true); fail() } catch (_: java.io.FileNotFoundException) {}
        assertEquals(good, target.readText())
        assertTrue(engine(s).restore(ok(v3Text()).data) is RestoreResult.NotStarted)
        assertEquals(fp, s.fp())
    }

    /** A picked folder in memory, with failures on demand. */
    class FakeFolder : DocStore {
        val docs = linkedMapOf<String, Pair<String, String>>() // id -> (name, text)
        var n = 0
        var failCreate: Exception? = null
        var failWrite: Exception? = null
        var corruptReadBack = false
        var listFails = false
        fun add(name: String, text: String) { docs["d${n++}"] = name to text }
        fun names() = docs.values.map { it.first }.sorted()
        override fun list(): List<DocStore.Doc> { if (listFails) throw java.io.IOException("offline"); return docs.map { DocStore.Doc(it.key, it.value.first) } }
        override fun create(name: String): DocStore.Doc { failCreate?.let { throw it }; val id = "d${n++}"; docs[id] = name to ""; return DocStore.Doc(id, name) }
        override fun write(id: String, bytes: ByteArray) {
            failWrite?.let { docs[id] = docs[id]!!.first to String(bytes).take(50); throw it }
            docs[id] = docs[id]!!.first to String(bytes)
        }
        override fun read(id: String): String = docs[id]!!.second.let { if (corruptReadBack) it.dropLast(5) else it }
        override fun delete(id: String) { docs.remove(id) }
    }

    /** A synthetic stand-in for a real backup: made-up data, but without the test-save markers. */
    private fun standIn() = phone().apply { items = items.map { it.copy(title = "Sample " + it.title.removePrefix("Test "), description = null) } }

    private val realPrefix = "hobbies-backup"
    private val testPrefix = "hobbies-TEST-backup"
    private fun dayName(prefix: String, d: Int) = "$prefix-2026-11-%02d-120000-00%02x.json".format(d, d)

    @Test fun f06_folderBackupsAreNewFilesAndOnlyCheckedOwnCopiesArePruned() {
        val f = FakeFolder()
        val mine = BackupFormat.encode(v3Of(standIn(), test = false))
        (1..9).forEach { f.add(dayName(realPrefix, it), mine) }
        f.add("hobbies-backup-2026-11-10-120000-0abc.json", "{damaged")      // ours by name, but damaged: kept
        f.add("hobbies-backup-2026-11-00-120000-0def.json", BackupFormat.encode(v3Of(phone(), test = true))) // test label: kept
        f.add("notes.txt", "my notes"); f.add("hobbies-backup.json", "old single file")
        var r = 0
        val name = FolderBackup.write(f, mine, realPrefix, isTestApp = false, keep = 7, now = 1_795_000_000_000, random = { r++ })
        assertTrue(name.matches(Regex("hobbies-backup-\\d{4}-\\d{2}-\\d{2}-\\d{6}-[0-9a-f]{4}\\.json")))
        val left = f.names()
        assertTrue(name in left)
        assertEquals("the new one + the 6 newest checked real copies", 7, f.docs.values.count { it.second == mine })
        (1..3).forEach { assertFalse("oldest removed", dayName(realPrefix, it) in left) }
        listOf("hobbies-backup-2026-11-10-120000-0abc.json", "hobbies-backup-2026-11-00-120000-0def.json", "notes.txt", "hobbies-backup.json").forEach { assertTrue(it, it in left) }
    }

    @Test fun f07_twoBackupsInTheSameMinuteNeverShareAName() {
        val zone = java.time.ZoneId.of("Europe/Brussels")
        var r = 7
        val a = FolderBackup.newName(realPrefix, 1_795_000_000_000, zone, { r }, emptySet())
        val b = FolderBackup.newName(realPrefix, 1_795_000_000_000, zone, { r++ }, setOf(a))
        assertNotEquals(a, b)
        assertTrue(FolderNames.isOurs(a, realPrefix)); assertTrue(FolderNames.isOurs(b, realPrefix))
        // Writing twice at the same moment gives two files, the first untouched.
        val f = FakeFolder(); val text = BackupFormat.encode(v3Of(standIn(), test = false))
        val n1 = FolderBackup.write(f, text, realPrefix, false, 7, now = 1_795_000_000_000, random = { 1 })
        var q = 1
        val n2 = FolderBackup.write(f, text, realPrefix, false, 7, now = 1_795_000_000_000, random = { q++ })
        assertNotEquals(n1, n2); assertEquals(2, f.docs.size)
    }

    @Test fun f08_folderFailuresLeaveEveryOlderFileAsItWas() {
        val text = BackupFormat.encode(v3Of(standIn(), test = false))
        fun folder() = FakeFolder().apply { (1..7).forEach { add(dayName(realPrefix, it), text) } }
        val failures = listOf<Pair<String, FakeFolder.() -> Unit>>(
            "permission revoked" to { failCreate = SecurityException("Permission Denial") },
            "no space" to { failWrite = java.io.IOException("ENOSPC (No space left on device)") },
            "damaged on the way" to { corruptReadBack = true },
            "folder gone" to { listFails = true },
        )
        for ((why, setUp) in failures) {
            val f = folder(); val before = f.docs.toMap()
            f.setUp()
            try { FolderBackup.write(f, text, realPrefix, false, 7, now = 1_796_000_000_000, random = { 9 }); fail(why) } catch (_: Exception) {}
            assertEquals("$why: older files untouched, no half file", before, f.docs.toMap())
        }
    }

    @Test fun f09_testAppNeverTouchesRealBackupsInTheSameFolder() {
        // Synthetic stand-ins for real backups (never the owner's real files).
        val real = BackupFormat.encode(v3Of(standIn(), test = false))
        val f = FakeFolder()
        (1..9).forEach { f.add(dayName(realPrefix, it), real) }
        // Even a real backup renamed to look like a test file is kept: its contents say "production".
        (1..3).forEach { f.add(dayName(testPrefix, it), real) }
        val before = f.docs.toMap()
        val testText = BackupFormat.encode(v3Of(phone(), test = true))
        repeat(10) { k -> FolderBackup.write(f, testText, testPrefix, isTestApp = true, keep = 2, now = 1_797_000_000_000 + k * 1000L, random = { k }) }
        before.forEach { (id, v) -> assertEquals("real file ${v.first} untouched", v, f.docs[id]) }
        assertEquals("only 2 test backups kept", 2, f.docs.values.count { it.second == testText })
        // The real app likewise keeps test files, even ones named like real backups.
        val g = FakeFolder(); (1..3).forEach { g.add(dayName(realPrefix, it), testText) }
        val gb = g.docs.toMap()
        repeat(5) { k -> FolderBackup.write(g, real, realPrefix, false, 1, now = 1_798_000_000_000 + k * 1000L, random = { k }) }
        gb.forEach { (id, v) -> assertEquals(v, g.docs[id]) }
    }

    @Test fun f10_aPickedFileWithContentIsNeverOverwritten() {
        assertEquals(null, PickedFile.problemWith(null))
        assertEquals(null, PickedFile.problemWith(""))
        val realStandIn = BackupFormat.encode(v3Of(standIn(), test = false))
        assertTrue(PickedFile.problemWith(realStandIn)!!.contains("won't write over it"))
        assertTrue(PickedFile.problemWith("x") != null)
    }

    @Test fun f11_madeUpTestSavesAreRefusedByTheRealApp() {
        val v2 = fixtureFile("synthetic-save-v2.json").readText()
        assertTrue(problem(v2, test = false).contains("made-up test save"))
        assertTrue(problem(v3Text(), test = false).contains("Hobbies Test"))
        // Without the marker, the made-up titles still give it away.
        val unmarked = BackupFormat.encode(BackupFormat.decode(v2))
        assertFalse("synthetic" in unmarked)
        assertTrue(problem(unmarked, test = false).contains("made-up test save"))
        // Hobbies Test may use them.
        ok(v2, test = true); ok(v3Text(), test = true)
        // An ordinary older backup (synthetic stand-in with normal-looking titles) is accepted, with a clear warning.
        val d = BackupFormat.decode(v2)
        val ordinary = BackupFormat.encode(d.copy(items = d.items.map { it.copy(title = it.title.removePrefix("Test "), description = null) }))
        val i = ok(ordinary, test = false)
        assertTrue(i.warnings.any { "can't tell which app made it" in it })
    }

    @Test fun f12_thePreviewSaysWhenRestoringReplacesTheHero() = runBlocking {
        // A backup made before a hero was chosen still has a hero file: restoring it replaces the current hero,
        // so the preview must not say "your current hero stays".
        val noHeroYet = phone().apply { hero = RpgState() }
        val p = ok(BackupFormat.encode(v3Of(noHeroYet))).preview
        assertFalse(p.hasHero); assertTrue(p.heroIncluded)
        val s = phone()
        engine(s).restore(ok(BackupFormat.encode(v3Of(noHeroYet))).data)
        assertEquals("the current hero was replaced", null, s.hero.heroClass)
        // A v1 backup has no hero file at all: the current hero really stays.
        val d = v2()
        val v1 = ok(BackupFormat.encode(BackupData(1, d.items.take(3), d.logs.filter { l -> d.items.take(3).any { it.id == l.itemId } }))).preview
        assertFalse(v1.hasHero); assertFalse(v1.heroIncluded)
        // With a hero, both are true.
        val full = ok(BackupFormat.encode(v3Of(phone()))).preview
        assertTrue(full.hasHero); assertTrue(full.heroIncluded)
    }

    @Test fun f13_aBackupTakenBetweenProgressAndItsRewardPaysTheRewardOnceAfterRestore() = runBlocking {
        // A +1 is saved first and its reward a moment later (Repository.addProgress, then RpgStore.process).
        // A backup made in between is stable (both readings agree) but has the +1 without its reward.
        val src = phone()
        val snap0 = Snapshot(src.items, src.logs)
        val start = hero(0, emptySet())
        src.hero = start.copy(claimed = Rpg.events(Rpg.hero(snap0, start, emptySet(), true), snap0).map { it.id }.toSet())
        fun unpaid(s: FakeStores): List<String> {
            val snap = Snapshot(s.items, s.logs)
            return Rpg.events(Rpg.hero(snap, s.hero, emptySet(), true), snap).map { it.id }.filter { it !in s.hero.claimed }
        }
        assertEquals(emptyList<String>(), unpaid(src))
        // The progress step that earns loot: finishing the current title (its item row and its log are saved together).
        val item = src.items.first { it.status == com.hobbies.tracker.data.Status.ACTIVE }
        src.items = src.items.map { if (it.id == item.id) it.copy(status = com.hobbies.tracker.data.Status.FINISHED, finishedAt = 1_799_000_000_000) else it }
        src.logs = src.logs + src.logs.first().copy(id = src.logs.maxOf { it.id } + 1, itemId = item.id, moment = item.moment, type = item.type, minutes = 0, units = 0.0, kind = "FINISH")
        val owed = unpaid(src)
        assertTrue("finishing earns loot", owed.any { it.startsWith("kill:") })
        val snap = engine(src).snapshot() // the double read accepts this moment: nothing is moving
        val target = FakeStores()
        assertTrue(engine(target).restore(ok(BackupFormat.encode(snap)).data) is RestoreResult.Restored)
        // After the restore exactly the missing reward is still owed, nothing that was already paid.
        assertEquals(owed, unpaid(target))
        // The normal reward round (RpgStore.process: at every app start and after every +1) pays it; that leaves the same
        // claims as on the original phone
        // once its own reward landed, and nothing is owed twice.
        target.hero = target.hero.copy(claimed = target.hero.claimed + owed)
        src.hero = src.hero.copy(claimed = src.hero.claimed + owed)
        assertEquals(emptyList<String>(), unpaid(target))
        assertEquals(src.hero.claimed, target.hero.claimed)
    }

    @Test fun f14_editsAlreadyRunningFinishBeforeARestoreAndNewOnesWaitOut() = runBlocking {
        var restoring = false
        val gate = EditGate { restoring }
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        var writes = 0
        // An edit (say "finish") started just before the restore and is still busy.
        val running = launch(kotlinx.coroutines.Dispatchers.Default) { gate.run(Unit) { started.complete(Unit); kotlinx.coroutines.runBlocking { release.await() }; writes++ } }
        started.await()
        restoring = true
        assertEquals(1, gate.inFlight)
        assertFalse("the restore waits for it", gate.awaitIdle(timeoutMs = 100))
        // A new edit during the restore changes nothing.
        assertEquals("skipped", gate.run("skipped") { writes++; "written" })
        release.complete(Unit); running.join()
        assertTrue(gate.awaitIdle(timeoutMs = 1_000))
        assertEquals("only the edit that started before the restore wrote", 1, writes)
        // An edit inside an edit is fine (no lock).
        restoring = false
        assertEquals(2, gate.run(0) { gate.run(0) { 2 } })
    }

    // ------------------------------------------------------------------ D380 (Bug Check dry run)

    @Test fun `D380 a bedtime outside the clock is refused whole`() {
        assertTrue("bedtime" in problem(BackupFormat.encode(v3Of(phone().apply { settings = settings.copy(bedtimeHour = 99) }))))
        assertTrue("bedtime" in problem(BackupFormat.encode(v3Of(phone().apply { settings = settings.copy(bedtimeMinute = 60) }))))
        assertTrue("bedtime" in problem(BackupFormat.encode(v3Of(phone().apply { settings = settings.copy(bedtimeHour = -1) }))))
        ok(BackupFormat.encode(v3Of(phone().apply { settings = settings.copy(bedtimeHour = 23, bedtimeMinute = 59) })))
        ok(BackupFormat.encode(v3Of(phone().apply { settings = settings.copy(bedtimeHour = null, bedtimeMinute = null) })))
    }

    @Test fun `D380 an atomic write replaces an existing file and leaves no temp file`() {
        val dir = kotlin.io.path.createTempDirectory("d380").toFile()
        try {
            val f = File(dir, "journal.json")
            LocalFiles.writeAtomic(f, "old")
            LocalFiles.writeAtomic(f, "new")
            assertEquals("new", f.readText())
            assertTrue(dir.listFiles()!!.none { it.name.endsWith(".tmp") })
        } finally { dir.deleteRecursively() }
    }

    // ------------------------------------------------------------------ PR #133 ChatGPT closeout F04 (bedtime)

    @Test fun `F04 a valid edge bedtime restores exactly after a checked safety copy`() = runBlocking {
        val s = phone()
        val backup = v3Of(phone().apply { settings = settings.copy(bedtimeHour = 23, bedtimeMinute = 59) })
        val r = engine(s).restore(ok(BackupFormat.encode(backup)).data)
        assertTrue(r is RestoreResult.Restored)
        assertEquals(23, s.settings.bedtimeHour); assertEquals(59, s.settings.bedtimeMinute)
        val safety = File(dir, (r as RestoreResult.Restored).safetyCopy)
        assertTrue(BackupCheck.inspect(safety.readText(), true) is Inspection.Ok)
        assertEquals(22, BackupFormat.decode(safety.readText()).settings!!.bedtimeHour) // the phone's own settings before
    }

    @Test fun `F04 an invalid bedtime backup is refused before anything changes`() = runBlocking {
        val s = phone()
        val before = s.fp()
        val bad = v3Of(phone().apply { settings = settings.copy(bedtimeHour = 99) })
        assertTrue("bedtime" in problem(BackupFormat.encode(bad)))
        val r = engine(s).restore(bad) // a caller that skipped the screen's check
        assertTrue(r is RestoreResult.NotStarted)
        assertEquals(0, s.writes)
        assertEquals(before, s.fp())
        assertTrue(dir.listFiles().orEmpty().none { it.name.startsWith("before-restore-") })
    }
}
