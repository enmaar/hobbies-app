package com.hobbies.tracker.legacy

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.BackupRestoreTest.FakeStores
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.backup.RestoreEngine
import com.hobbies.tracker.backup.RestoreResult
import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.rpg.BigMoment
import com.hobbies.tracker.rpg.RpgState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * P4-02 (AM-06 check 2, AM-07, C08): every backup format the candidate can meet, 1 to 12 (P4-03 closeout F07), restores EXACTLY with the real
 * [RestoreEngine]; an app at every older format refuses a newer file before anything changes; and the exact committed
 * save can be read before anything else may tidy it (DEF-44). Synthetic data only; committed fixtures are never resealed.
 *
 * What this matrix is, exactly (closeout minor note): formats 2, 3, the B03a legacy-hero save and the build-192 format-9
 * backup are the committed HISTORICAL fixtures; format 1 is the v2 fixture relabelled, formats 4–8, 10 and 11 are synthetic
 * current contents relabelled to that format (only fields it already had) and sealed again; 12 is made by today's code.
 * "An older app refuses a newer file" runs today's [BackupCheck] with the older app's configured supported-version limit
 * (`current = old`), NOT the historical APKs themselves. The ordinary previous-Hobbies-Test update and its own backup are
 * the executed emulator check (smoke: update from the previous build).
 */
class LegacyRestoreMatrixTest {
    private companion object { const val CUR = "v12 (current format)" }
    private lateinit var dir: File
    private var tick = 0L
    private fun engine(s: FakeStores) = RestoreEngine(s, dir, true, "test", clock = { 1_800_000_000_000L + tick++ })

    @Before fun setUp() { dir = Files.createTempDirectory("p402").toFile() }

    private fun fixture(name: String) = listOf(File("../test-fixtures/$name"), File("test-fixtures/$name")).first { it.exists() }
    private fun ok(text: String, current: Int = BackupFormat.CURRENT) =
        BackupCheck.inspect(text, true, current) as? Inspection.Ok ?: throw AssertionError("expected Ok: ${BackupCheck.inspect(text, true, current)}")

    /** A phone that already has a hero and settings (what a v1/v2 file must leave alone). */
    private fun phone(): FakeStores {
        val v2 = BackupFormat.decode(fixture("synthetic-save-v2.json").readText())
        return FakeStores(v2.items.take(2), v2.logs.take(3), PortableSettings(dailyGoal = 4, bedtimeHour = 23, weeklyRecap = true),
            RpgState(heroClass = "MONK", name = "Matrix Monk", seed = 9_007_199_254_740_993L, gold = 777, claimed = setOf("log:1", "boss:9"),
                pending = listOf(BigMoment("level", "Level 3!", "A test moment", at = 1_799_000_000_000L))))
    }

    /** What the restored phone must hold exactly: the file's parts, and the phone's own hero/settings where the file has none. */
    private fun expected(d: BackupData, before: FakeStores): String {
        val hero = d.rpg?.let { BackupFormat.decodeHero(it) } ?: before.hero
        val settings = d.settings?.over(before.settings) ?: before.settings
        return BackupFormat.fingerprint(d.items, d.logs, hero, settings)
    }

    /** Current-format contents relabelled as an older format (only fields that format already had), sealed again. */
    private fun relabel(d: BackupData, version: Int): String =
        BackupFormat.encode(if (version >= 3) BackupFormat.seal(d.copy(version = version, checksum = null)) else d.copy(version = version, checksum = null, format = null, environment = null, settings = null, extras = emptyMap()))

    private fun files(): Map<String, String> {
        val v2 = fixture("synthetic-save-v2.json").readText()
        val base = BackupFormat.decode(fixture("synthetic-save-v3.json").readText())
        val current = BackupFormat.make(base.items, base.logs, BackupFormat.decodeHero(base.rpg!!), base.settings!!, true, "matrix", 1_799_000_000_000)
        return linkedMapOf(
            "v1 (relabelled v2 fixture, no hero)" to BackupFormat.encode(BackupFormat.decode(v2).copy(version = 1, rpg = null)),
            "v2 fixture (production format, build 86 and earlier)" to v2,
            "v3 fixture" to fixture("synthetic-save-v3.json").readText(),
            "v3 legacy hero fixture (pre-B03a)" to fixture("b03a/synthetic-save-b03a-legacy-hero.json").readText(),
        ) + (4..8).associate { "v$it (relabelled current contents)" to relabel(current, it) } + linkedMapOf(
            "v9 fixture written by build 192's own code" to fixture("b20/build192-backup.json").readText(),
            "v10 (relabelled current contents)" to relabel(current, 10),
            "v11 (relabelled current contents)" to relabel(current, 11),
            "v12 (relabelled current contents)" to relabel(current, 12),
            // P4-12a: format 13 (ledger) is now an older format too; 14 (pictures) is made by today's code.
            "v13 (relabelled current contents)" to relabel(current, 13),
            // P4-14b: format 14 (pictures) is now an older format too; 15 (favourite / look / Cozy marks) is today's.
            "v14 (relabelled current contents)" to relabel(current, 14),
            // P5-01: format 15 (marks) is now an older format too; 16 (story) is today's.
            "v15 (relabelled current contents)" to relabel(current, 15),
            "v16 (relabelled current contents)" to relabel(current, 16),
            // P5-03a: format 17 (saved quests, goals) is now an older format too; 18 (first wins, combos) is today's.
            "v17 (relabelled current contents)" to relabel(current, 17),
            // P5-03b: format 18 (first wins, combos) is now an older format too; 19 (reward vault) is today's.
            "v18 (relabelled current contents)" to relabel(current, 18),
            // P5-04a: format 19 (reward vault) is now an older format too; 20 (hero identity) is today's.
            "v19 (relabelled current contents)" to relabel(current, 19),
            // P5-05a: format 20 (hero identity) is now an older format too; 21 (wardrobe) is today's.
            "v20 (relabelled current contents)" to relabel(current, 20),
            // P5-06a: format 21 (wardrobe) is now an older format too; 22 (encounters) is today's.
            "v21 (relabelled current contents)" to relabel(current, 21),
            // P5-08a: format 22 (encounters) is now an older format too; 23 (companions) is today's.
            "v22 (relabelled current contents)" to relabel(current, 22),
            // P5-11: format 23 (companions) is now an older format too; 24 (cards) is today's.
            "v23 (relabelled current contents)" to relabel(current, 23),
            // P5-14b: format 24 (cards) is now an older format too; 25 is the paid picture import's (same contents without
            // its look keys); 26 (card packs) is today's. These contents carry no packs section, as older files never do.
            "v24 (relabelled current contents)" to relabel(current, 24),
            "v25 (relabelled current contents)" to relabel(current, 25),
            // P6-01a turn 2: format 26 (card packs) is now an older format too; 27 (story version 2) is today's. These
            // contents carry no story section (an older story section is checked in StorySaveV2Test).
            "v26 (relabelled current contents)" to relabel(current, 26),
            // P6-04a save part: format 27 (story version 2) is now an older format too; 28 (story version 3, memories) is
            // today's. These contents carry no story section (an older story section is checked in StoryMemoryTest).
            "v27 (relabelled current contents)" to relabel(current, 27),
            // P6-09 save part: format 28 (story version 3) is now an older format too; 29 (collections) is today's. These
            // contents carry no collection fields (a format-28 file with them is refused: CollectionBookTest).
            "v28 (relabelled current contents)" to relabel(current, 28),
            // Media cards A: format 29 (collections) is now an older format too; 30 (cards.media) is today's. These
            // contents carry no media block (a format-29 file with one is refused: MediaCardsTest).
            "v29 (relabelled current contents)" to relabel(current, 29),
            // Media cards C2: format 30 (cards.media) is now an older format too; 31 (card backs) is today's. These contents
            // carry no card backs (a format-30 file with one is refused: BackupSectionMatrixTest, MediaCardsTest).
            "v30 (relabelled current contents)" to relabel(current, 30),
            // P6-11b: format 31 (card backs) is now an older format too; 32 (ascension marks) is today's. These contents carry
            // no ascension marks (a format-31 file with them is refused: AscensionTest, BackupSectionMatrixTest).
            "v31 (relabelled current contents)" to relabel(current, 31),
            // P7-08: format 32 (ascension marks) is now an older format too; 33 (title import marks) is today's. These
            // contents carry no import marks (a format-32 file with one is refused: BackupSectionMatrixTest, P708SaveTest).
            "v32 (relabelled current contents)" to relabel(current, 32),
            CUR to BackupFormat.encode(current),
        )
    }

    @Test fun everyFormatFrom1To13RestoresExactly() = runBlocking {
        val seen = mutableSetOf<Int>()
        for ((name, text) in files()) {
            val i = ok(text)
            seen += i.data.version
            val target = phone()
            val want = expected(i.data, target)
            val r = engine(target).restore(i.data)
            assertTrue("$name: $r", r is RestoreResult.Restored)
            assertEquals("$name restores exactly", want, target.fp())
            // A file without a hero or settings keeps the phone's own, exactly.
            if (i.data.rpg == null) assertEquals("$name keeps the hero", phone().hero, target.hero)
            if (i.data.settings == null) assertEquals("$name keeps the settings", phone().settings, target.settings)
            // Every title id and every log -> title link is the file's (no re-keying).
            assertEquals(name, i.data.items.map { it.id }.sorted(), target.items.map { it.id }.sorted())
            assertEquals(name, i.data.logs.map { it.id to it.itemId }.sortedBy { it.first }, target.logs.map { it.id to it.itemId }.sortedBy { it.first })
            assertFalse("$name: no restore notes left", File(dir, RestoreEngine.JOURNAL).exists())
        }
        assertEquals((1..BackupFormat.CURRENT).toSet(), seen)
        assertEquals(33, BackupFormat.CURRENT) // P7-08: 33 (import marks); P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2); P5-14b: 26 (card packs; 25 = paid picture import); P5-11: 24; P5-08a: 23; P5-06a: 22; P5-05a: 21; P5-04a: 20; P5-03b: 19; P5-03a: 18; P4-12a: 14 (pictures); P4-14b: 15 (marks); P5-01: 16 (story); P5-02b: 17 (saved quests, goals)
        // Committed fixtures were read as they are (never resealed or rewritten).
        assertEquals(FixtureManifest.expected(), FixtureManifest.actual())
    }

    @Test fun everyOlderAppRefusesANewerFile_beforeAnythingChanges() = runBlocking {
        val current = files().getValue(CUR)
        for (old in 1 until BackupFormat.CURRENT) {
            val i = BackupCheck.inspect(current, true, current = old)
            assertTrue("an app reading up to format $old refuses format ${BackupFormat.CURRENT}", i is Inspection.Problem)
            assertTrue((i as Inspection.Problem).reason.contains("newer version"))
        }
        // A future format (14) is refused by this candidate.
        val future = BackupFormat.encode(BackupFormat.seal(BackupFormat.decode(current).copy(version = BackupFormat.CURRENT + 1, checksum = null)))
        assertTrue(BackupCheck.inspect(future, true) is Inspection.Problem)
        // The app only restores what passed the check: the phone, its folder and its notes stay exactly as they were.
        val target = phone(); val fp0 = target.fp()
        val writes0 = target.writes
        when (val i = BackupCheck.inspect(future, true)) {
            is Inspection.Ok -> engine(target).restore(i.data)
            is Inspection.Problem -> Unit
        }
        assertEquals(fp0, target.fp())
        assertEquals(writes0, target.writes)
        assertTrue("no safety copy or notes were written", dir.listFiles().isNullOrEmpty())
    }

    /**
     * DEF-44 failing-first: something tidies the hero's not-yet-shown moments queue as soon as the restore guard lifts
     * (like the screen). Reading after the restore returns (the old hook) sees a save that is no longer the file;
     * reading in `afterCommit` (the P4-02 seam, still inside the guard) sees the file exactly. The comparison is strict.
     */
    @Test fun def44_theExactSaveIsReadBeforeTheGuardLifts_andTheOldReadOrderRacedTheClean_up() = runBlocking {
        val i = ok(files().getValue(CUR))
        val hero = BackupFormat.decodeHero(i.data.rpg!!).copy(pending = listOf(BigMoment("level", "Level 9!", "queued", at = 1_799_000_000_000L)))
        val withQueue = BackupFormat.make(i.data.items, i.data.logs, hero, i.data.settings!!, true, "matrix", 1_799_000_000_000)
        val target = phone()
        val fileFp = expected(withQueue, target)
        var exact: String? = null
        val r = engine(target).restore(withQueue) { exact = target.fp() }
        // ...the guard lifts, and the screen tidies the queue at once:
        target.hero = target.hero.copy(pending = emptyList())
        assertTrue(r is RestoreResult.Restored)
        assertEquals("read inside the guard: exactly the file, queue included", fileFp, exact)
        assertNotEquals("the old read order (after the guard lifted) would have seen another save", fileFp, target.fp())
    }

    @Test fun def44_afterCommitRunsOnlyAfterACheckedCommit_andCannotChangeTheOutcome() = runBlocking {
        val i = ok(files().getValue(CUR))
        // A failing restore: put back, and the reader never runs.
        val failing = phone().apply { failAt = "hero" }
        var ran = false
        val r1 = engine(failing).restore(i.data) { ran = true }
        assertTrue(r1 is RestoreResult.RolledBack)
        assertFalse(ran)
        // A reader that throws cannot turn a good restore into a failure, and leaves no notes.
        val target = phone()
        val r2 = engine(target).restore(i.data) { error("reader failed") }
        assertTrue(r2 is RestoreResult.Restored)
        assertFalse(File(dir, RestoreEngine.JOURNAL).exists())
        // Without a reader (the real app) the result is identical.
        val a = phone(); val b = phone()
        engine(a).restore(i.data); engine(b).restore(i.data) { }
        assertEquals(a.fp(), b.fp())
    }
}
