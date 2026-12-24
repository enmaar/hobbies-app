package com.hobbies.tracker.importx

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.cloud.CloudRows
import com.hobbies.tracker.data.DbMigrationCopy
import com.hobbies.tracker.data.FakeProgressStore
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressOps
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.RpgEvent
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Runs
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * P7-08 (D351, D720-D724): the save part of the history import, on synthetic data through the real reward round. The
 * golden rule: importing history changes no reward and no count; waking a title pays only the new progress; an imported
 * finish never pays; undo removes only untouched titles; the marker survives backups and online rows and fails closed.
 */
class P708SaveTest {
    @get:Rule val tmp = TemporaryFolder()
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L // Monday 2026-11-30 12:00 UTC
    private val imp = "imp_" + "0123456789abcdef".repeat(2)

    inner class Phone(items: List<Item>, logs: List<LogEntry> = emptyList()) {
        var now = t0
        val db = FakeProgressStore(items, logs)
        val ops = ProgressOps(db) { now }
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 2000)
        private fun date(): LocalDate = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        fun snap() = Snapshot(db.items.values.toList(), db.logs.values.toList(), true, 0, emptySet(), asOf = date()).let { it.copy(savedDays = Rpg.savedDays(it, st, true, now)) }
        fun process(): List<RpgEvent> {
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            val base = h.state
            if (ev.isEmpty() && h.level == base.lastLevel) { st = base; return ev }
            st = RewardRound.pay(base, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
            return ev
        }
        fun hero() = Rpg.hero(snap(), st, emptySet(), true, now)
        /** The XP the titles earned (before missed-day costs and level floors, which a new active day also moves). */
        fun raw() = com.hobbies.tracker.rpg.Stable.rawXp(hero().state.stable)
        fun add(i: Item) { db.items[i.id] = i }
    }

    private fun own() = listOf(
        Item(id = 1, title = "Own Manga", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 10, totalChapters = 100, addedAt = t0 - 10 * day),
        Item(id = 2, title = "Own Book", type = MediaType.AUDIOBOOK, moment = Moment.CAR, status = Status.FINISHED, minutesLeft = 0, totalMinutes = 600,
            addedAt = t0 - 15 * day, finishedAt = t0 - 2 * day, rating = 4),
    )
    private fun ownLogs() = listOf(
        LogEntry(id = 1, itemId = 1, moment = Moment.QUICK, type = MediaType.MANGA, at = t0 - 3 * day, minutes = 30, units = 5.0, kind = "PLUS"),
        LogEntry(id = 2, itemId = 2, moment = Moment.CAR, type = MediaType.AUDIOBOOK, at = t0 - 2 * day, minutes = 600, units = 600.0, kind = "FINISH"),
    )

    private fun base(ch: Int = 0, fin: Boolean = false, t: Long = t0 - hour, fp: String = "0123456789abcdef") =
        Imports.Base(t, ImportSource.MAL, "manga:${ch}x", ch = ch, fin = fin, fp = fp)

    /** An imported manga at chapter [ch] (of 200), finished or not, with a correct untouched fingerprint. */
    private fun imported(id: Long, ch: Int, fin: Boolean = false, t: Long = t0 - hour): Item {
        val i0 = Item(id = id, title = "Imported $id", type = MediaType.MANGA, moment = Moment.QUICK, status = if (fin) Status.FINISHED else Status.ON_HOLD,
            chapter = ch, totalChapters = 200, addedAt = t - 400 * day, finishedAt = if (fin) t - 30 * day else null, rating = 5, importId = imp)
        return i0.copy(importBase = Imports.encode(base(ch, fin, t, Imports.editFp(i0))))
    }

    // ------------------------------------------------------------------ the golden rule

    @Test fun importingHistoryPaysNothingAndCountsNothing() {
        val p = Phone(own(), ownLogs())
        p.process(); p.now += hour; p.process()
        val before = p.hero(); val raw0 = p.raw(); val gold = p.st.gold; val runs = p.st.stable.runs; val snap0 = p.snap()
        // A big import: unfinished at chapter 150, finished at 200, and an untouched one at 0.
        p.add(imported(10, 150)); p.add(imported(11, 200, fin = true)); p.add(imported(12, 0))
        p.now += hour
        val ev = p.process()
        assertTrue("an import pays nothing: $ev", ev.isEmpty())
        val after = p.hero()
        assertEquals(raw0, p.raw(), 0.0); assertEquals(before.xp, after.xp); assertEquals(before.level, after.level); assertEquals(before.stats, after.stats)
        assertEquals(gold, p.st.gold); assertEquals(runs, p.st.stable.runs)
        // Counts that feed achievements and the year review stay as they were.
        val snap1 = p.snap()
        assertEquals(snap0.finished(), snap1.finished()); assertEquals(snap0.rated(), snap1.rated())
        // Nothing of the imported titles was recorded as a run (their run 1 is never recorded).
        assertTrue(listOf("10", "11", "12").none { p.st.stable.runs[it]?.records.orEmpty().isNotEmpty() })
        assertTrue(Runs.killId(11, 1) !in p.st.claimed)
    }

    @Test fun wakingPaysOnlyTheNewProgress() = runBlocking {
        val p = Phone(own(), ownLogs())
        p.add(imported(10, 150)); p.process()
        val raw0 = p.raw()
        // A control phone: the same title, not imported, at the same place (its earlier progress already counted).
        val c = Phone(own(), ownLogs()); c.add(imported(10, 150).copy(importId = null, importBase = null)); c.process()
        val cRaw0 = c.raw()
        assertTrue("the control counted the 150 chapters, the import did not", cRaw0 > raw0)
        p.now += hour; c.now += hour
        assertTrue(p.ops.plus(10, null) is ProgressOps.Result.Done)
        assertTrue(c.ops.plus(10, null) is ProgressOps.Result.Done)
        val ev = p.process(); val cev = c.process()
        val i = p.db.items[10]!!
        assertFalse("a +1 wakes it", Imports.dormant(i, p.db.logs.values.toList()))
        val gain = p.raw() - raw0
        assertTrue("the +1 pays something", gain > 0)
        assertEquals("the wake pays what one chapter pays on an own title", c.raw() - cRaw0, gain, 1e-6)
        fun boss(l: List<RpgEvent>) = l.map { it.id }.filter { it.startsWith("drop:") || it.startsWith("kill:") }
        assertEquals("and the same boss rewards", boss(cev), boss(ev))
        // The imported part's run-1 drops were claimed without pay in the waking round.
        val frozen = Imports.frozenIds(i)
        assertTrue(frozen.isNotEmpty() && frozen.all { it in p.st.claimed })
        assertTrue(ev.none { it.id in frozen })
    }

    @Test fun theCurrentPickWakes_withoutPay_thenPaysLikeAnOwnTitle() = runBlocking {
        // Review fix F3/F4: an imported title made the current pick is awake (goals, quests and the boss see it) but its
        // import pays nothing; from then on its boss pays exactly what an own title at the same place pays.
        val p = Phone(own(), ownLogs())
        p.add(imported(10, 150)); p.process()
        val raw0 = p.raw()
        p.add(p.db.items[10]!!.copy(status = Status.ACTIVE)); p.now += hour
        val evPick = p.process()
        val i = p.db.items[10]!!
        assertFalse(Imports.dormant(i, emptyList()))
        assertEquals("made the current pick: nothing paid", raw0, p.raw(), 0.0)
        assertTrue("no boss reward paid for the imported part: $evPick", evPick.none { it.id.startsWith("drop:10") || it.id.startsWith("kill:10") })
        val frozen = Imports.frozenIds(i)
        assertTrue(frozen.size >= 5 && frozen.all { it in p.st.claimed })
        val c = Phone(own(), ownLogs()); c.add(i.copy(importId = null, importBase = null)); c.process()
        val cRaw0 = c.raw()
        var pGain = 0.0; var cGain = 0.0
        val pBoss = mutableListOf<String>(); val cBoss = mutableListOf<String>()
        repeat(30) {
            p.now += hour; c.now += hour
            p.ops.plus(10, null); c.ops.plus(10, null)
            pBoss += p.process().map { it.id }.filter { it.startsWith("drop:") || it.startsWith("kill:") }
            cBoss += c.process().map { it.id }.filter { it.startsWith("drop:") || it.startsWith("kill:") }
        }
        pGain = p.raw() - raw0; cGain = c.raw() - cRaw0
        assertEquals("30 chapters pay the same XP", cGain, pGain, 1e-6)
        assertTrue("a new drop was reached and paid", pBoss.isNotEmpty())
        assertEquals("the same new boss rewards", cBoss, pBoss)
        assertTrue(pBoss.none { it in frozen })
    }

    @Test fun aReopenedImportedFinishStaysHistory() {
        // Round 2 N1: reopen by hand, then finish again: still no finish made here, no record, no count.
        val p = Phone(own(), ownLogs())
        p.add(imported(11, 200, fin = true)); p.process()
        val finished0 = p.snap().finished()
        p.add(p.db.items[11]!!.copy(status = Status.ACTIVE, finishedAt = null)); p.now += hour; p.process()
        assertTrue(Imports.dormant(p.db.items[11]!!, emptyList()))
        p.add(p.db.items[11]!!.copy(status = Status.FINISHED, finishedAt = p.now)); p.now += hour
        val ev = p.process().map { it.id }
        assertTrue(Imports.dormant(p.db.items[11]!!, emptyList()))
        assertEquals(finished0, p.snap().finished())
        assertTrue(ev.none { it.startsWith("kill:11") || it.startsWith("drop:11") })
        assertTrue(p.st.stable.runs["11"]?.records.orEmpty().isEmpty())
    }

    @Test fun finishedHereWakes_andOnlyTheKillPays() = runBlocking {
        val p = Phone(own(), ownLogs())
        p.add(imported(10, 199)); p.process()
        p.add(p.db.items[10]!!.copy(status = Status.FINISHED, chapter = 200, finishedAt = t0 + hour)); p.now += 2 * hour
        val ev = p.process().map { it.id }
        assertFalse(Imports.dormant(p.db.items[10]!!, emptyList()))
        assertTrue(Runs.killId(10, 1) in ev)
        assertTrue(ev.none { it in Imports.frozenIds(p.db.items[10]!!) })
    }

    @Test fun anImportedFinishNeverPays_newTimeCountsAsTime() = runBlocking {
        val p = Phone(own(), ownLogs())
        p.add(imported(11, 200, fin = true)); p.process()
        val raw0 = p.raw()
        p.now += hour
        p.db.logs[99] = LogEntry(id = 99, itemId = 11, moment = Moment.QUICK, type = MediaType.MANGA, at = p.now, minutes = 40, units = 3.0, kind = "PLUS")
        val ev = p.process()
        // Still history: its 200 imported chapters, its finish and its boss never pay ...
        assertTrue(Imports.dormant(p.db.items[11]!!, p.db.logs.values.toList()))
        assertTrue(ev.none { it.id.startsWith("drop:11") || it.id.startsWith("kill:11") })
        // ... only the 40 new minutes count, as logged time always does.
        val c = Phone(own(), ownLogs()); c.process(); val cRaw0 = c.raw(); c.now += hour
        c.db.logs[99] = LogEntry(id = 99, itemId = 77, moment = Moment.QUICK, type = MediaType.MANGA, at = c.now, minutes = 40, units = 3.0, kind = "PLUS")
        c.process()
        assertEquals(c.raw() - cRaw0, p.raw() - raw0, 1e-6)
        // A re-finish later than the import ends the imported finish (a new finish of its own).
        assertFalse(Imports.importedFinish(p.db.items[11]!!.copy(finishedAt = p.now)))
    }

    @Test fun aLengthChangeNeverPaysTheImportedPart() {
        val p = Phone(own(), ownLogs())
        p.add(imported(10, 150)); p.process()
        val xp0 = p.hero().xp
        p.add(p.db.items[10]!!.copy(totalChapters = 400)); p.now += hour
        assertTrue(p.process().isEmpty()); assertEquals(xp0, p.hero().xp)
        // Woken, the imported part stays out at the title's length now.
        val w = p.db.items[10]!!
        assertEquals(Rpg.doneMinutes(Imports.atImport(w, Imports.baseOf(w)!!)), Imports.importedMinutes(w), 0.0)
        assertEquals(0.0, Rpg.legacyMinutes(w, 0.0), 0.0)
    }

    @Test fun aDamagedMarkerIsDormantForGood() {
        val p = Phone(own(), ownLogs())
        val q = Phone(own(), ownLogs()); q.process(); val qRaw0 = q.raw()
        p.add(imported(10, 150).copy(importBase = "v1;t=garbage")); p.process()
        val raw0 = p.raw()
        assertEquals("its 150 chapters never count", qRaw0, raw0, 0.0)
        p.db.logs[99] = LogEntry(id = 99, itemId = 10, moment = Moment.QUICK, type = MediaType.MANGA, at = t0 + hour, minutes = 40, units = 3.0, kind = "PLUS")
        p.now += 2 * hour
        val ev = p.process()
        assertTrue(Imports.dormant(p.db.items[10]!!, p.db.logs.values.toList()))
        assertTrue(ev.none { it.id.startsWith("drop:10") || it.id.startsWith("kill:10") })
        assertEquals(Double.MAX_VALUE, Imports.importedMinutes(p.db.items[10]!!), 0.0)
        // An online row with a marker this phone can't read as text: kept in extra, still imported, still dormant.
        val odd = Item(id = 5, title = "x", type = MediaType.MANGA, moment = Moment.QUICK, extra = "{\"importId\":5}")
        assertTrue(Imports.isImported(odd)); assertTrue(Imports.dormant(odd, emptyList()))
    }

    // ------------------------------------------------------------------ the marker

    @Test fun theMarkerIsStrict() {
        val b = base(12, fp = "00000000000000ff")
        assertEquals(b, Imports.parse(Imports.encode(b)))
        val good = Imports.encode(b)
        for (bad in listOf(good.replace("ch=12", "ch=012"), good.replace("v2;", "v3;"), good.replace("v2;", "v1;"), good.replace("pct=0", "pct=101"),
            good + ";x=1", good.replace(";fin=0", ";fin=2"), good.replace("src=MAL", "src=NOPE"), good.replace("t=", "x="),
            good.replace("ext=manga:12x", "ext=a b"), good.replace("fp=00000000000000ff", "fp=XYZ"), "", "v1", "v2")) assertNull(bad, Imports.parse(bad))
        val i = imported(10, 5)
        assertNotNull(Imports.baseOf(i)); assertTrue(Imports.markerOk(i))
        assertNull(Imports.baseOf(i.copy(importId = "imp_short"))); assertFalse(Imports.markerOk(i.copy(importId = "bad")))
        assertFalse(Imports.markerOk(i.copy(importBase = null))); assertTrue(Imports.markerOk(i.copy(importId = null, importBase = null)))
    }

    @Test fun undoRemovesOnlyUntouchedTitles() {
        val i = imported(10, 5)
        assertTrue(Imports.untouched(i, emptyList()))
        assertFalse("an edit keeps it", Imports.untouched(i.copy(note = "mine"), emptyList()))
        assertFalse("any log keeps it", Imports.untouched(i, listOf(LogEntry(id = 1, itemId = 10, moment = Moment.QUICK, type = MediaType.MANGA, at = t0, minutes = 0, units = 0.0, kind = "PLUS"))))
        val s = Imports.summaries(listOf(i, imported(11, 1).copy(note = "x"), own()[0]), emptyList())
        assertEquals(1, s.size); assertEquals(2, s[0].titles); assertEquals(1, s[0].untouched)
    }

    @Test fun pickingNeverWritesAMatch() {
        val today = LocalDate.of(2026, 12, 1)
        val csv = File(listOf(File("src/debug/assets/importx"), File("app/src/debug/assets/importx")).first { it.isDirectory }, "goodreads.csv")
        val parsed = (ImportFiles.read(csv.inputStream(), today) as ImportFiles.Read).parsed
        val plan = ImportPlan.build(parsed, emptyList(), emptyList())
        val defaults = ImportCommit.picked(plan, emptySet())
        assertEquals(plan.rows.indices.filter { plan.rows[it].kind == RowKind.NEW && plan.rows[it].ticked }.toSet(), defaults)
        val titles = ImportCommit.titles(plan, defaults, imp, t0)
        assertEquals(defaults.size, titles.size)
        assertTrue(titles.all { Imports.markerOk(it) && it.importId == imp && Imports.untouched(it, emptyList()) && Imports.dormant(it, emptyList()) })
        assertTrue(titles.none { it.status == Status.ACTIVE || it.status == Status.UP_NEXT })
        assertTrue(titles.all { (it.finishedAt ?: 0) <= t0 && it.addedAt <= t0 })
        // The same file again after the import: every imported title is already there (same source and id).
        val withIds = titles.mapIndexed { n, t -> t.copy(id = 100L + n) }
        val again = ImportPlan.build(parsed, withIds, emptyList())
        assertEquals(0, again.rows.count { it.kind == RowKind.NEW && it.ticked })
        // A MATCH row can never be ticked into the import.
        val m = again.rows.indices.firstOrNull { again.rows[it].kind == RowKind.MATCH }
        if (m != null) assertFalse(m in ImportCommit.picked(again, setOf(m)))
    }

    // ------------------------------------------------------------------ backups, online rows, migration copy

    @Test fun backupsCarryTheMarkerAndRefuseBadOnes() {
        val i = imported(10, 5)
        val st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L)
        val d = BackupFormat.make(listOf(i), emptyList(), st, com.hobbies.tracker.backup.PortableSettings(dailyGoal = 3), true, "p708", t0, emptyMap())
        assertEquals(33, d.version)
        val text = BackupFormat.encode(d)
        val ok = BackupCheck.inspect(text, true)
        assertTrue("$ok", ok is Inspection.Ok)
        assertEquals(i, (ok as Inspection.Ok).data.items.single())
        val broken = BackupFormat.encode(BackupFormat.seal(d.copy(items = listOf(i.copy(importBase = "v1;nope")), checksum = null)))
        assertTrue((BackupCheck.inspect(broken, true) as Inspection.Problem).reason.contains("broken import mark"))
        val old = BackupFormat.encode(BackupFormat.seal(d.copy(version = 32, checksum = null)))
        assertTrue((BackupCheck.inspect(old, true) as Inspection.Problem).reason.contains("format 32"))
    }

    @Test fun onlineRowsKeepTheMarker_andAnOddOneFailsClosed() {
        val i = imported(10, 5)
        val row = CloudRows.item(i)
        assertEquals(i, CloudRows.itemOf(row, 10))
        // Review fix F1: a text marker that isn't valid is kept aside the same way, so backups still pass their check.
        val damaged = CloudRows.itemOf(JsonObject(row.jsonObject + ("importBase" to JsonPrimitive("v9;x"))), 10)!!
        assertNull(damaged.importId); assertNull(damaged.importBase)
        assertTrue(Imports.isImported(damaged) && Imports.dormant(damaged, emptyList()) && Imports.markerOk(damaged))
        assertEquals("v9;x", kotlinx.serialization.json.Json.parseToJsonElement(damaged.extra!!).jsonObject["importBase"]!!.let { (it as JsonPrimitive).content })
        val odd = JsonObject(row.jsonObject + ("importId" to JsonPrimitive(7)))
        val got = CloudRows.itemOf(odd, 10)!!
        assertNull(got.importId)
        assertTrue(Imports.isImported(got)); assertTrue(Imports.dormant(got, emptyList()))
    }

    @Test fun theMigrationCopyIsMadeOnceBeforeAnUpgrade() {
        fun sqlite(f: File, v: Int) { val b = ByteArray(4096); "SQLite format 3\u0000".toByteArray().copyInto(b); b[60] = (v ushr 24).toByte(); b[61] = (v ushr 16).toByte(); b[62] = (v ushr 8).toByte(); b[63] = v.toByte(); f.writeBytes(b) }
        val dir = tmp.newFolder("databases"); val root = tmp.newFolder("nb")
        val db = File(dir, "hobbies.db"); sqlite(db, 7); File(dir, "hobbies.db-wal").writeText("wal")
        assertEquals(7, DbMigrationCopy.version(db))
        assertTrue(DbMigrationCopy.beforeOpen(db, root, 8))
        val copy = File(DbMigrationCopy.copyDir(root, 8), "hobbies.db")
        assertTrue(copy.readBytes().contentEquals(db.readBytes()))
        assertEquals("wal", File(DbMigrationCopy.copyDir(root, 8), "hobbies.db-wal").readText())
        // Never replaced: a second call keeps the first copy.
        sqlite(db, 7); db.appendBytes(byteArrayOf(1))
        assertTrue(DbMigrationCopy.beforeOpen(db, root, 8))
        assertEquals(4096L, copy.length())
        // Already at the new version, a new install, or not a database: no copy.
        val root2 = tmp.newFolder("nb2")
        sqlite(db, 8); assertFalse(DbMigrationCopy.beforeOpen(db, root2, 8))
        assertFalse(DbMigrationCopy.beforeOpen(File(dir, "none.db"), root2, 8))
        File(dir, "junk.db").writeText("x".repeat(200)); assertFalse(DbMigrationCopy.beforeOpen(File(dir, "junk.db"), root2, 8))
        assertTrue(root2.list()!!.isEmpty())
    }

    // ------------------------------------------------------------------ AC3: every library reader is reviewed

    /**
     * AC3 tripwire: every main-code file that reads the whole library (a Snapshot, snapshotNow or allItemsOnce) was checked
     * for dormant imported history (P7-08). A new reader fails this test until it is checked and added here: rewards and
     * counts must use [Imports.rewardView] / [Imports.awake]; plain lists, backups, sync and search may show every title.
     */
    @Test fun everyLibraryReaderWasCheckedForDormantHistory() {
        val root = listOf(File("src/main/java/com/hobbies/tracker"), File("app/src/main/java/com/hobbies/tracker")).first { it.isDirectory }
        val reader = Regex("\\b(Snapshot|snapshotNow|allItemsOnce)\\b|repo\\.(snapshot|allItems)\\b")
        val found = root.walkTopDown().filter { it.isFile && it.extension == "kt" && reader.containsMatchIn(it.readText()) }
            .map { it.relativeTo(root).path.replace('\\', '/') }.toSortedSet()
        val checked = sortedSetOf(
            // rewards and counts: through the reward view / awake titles
            "rpg/RewardRound.kt", "rpg/RpgEngine.kt", "rpg/RpgStore.kt", "rpg/StableRewards.kt", "data/Stats.kt", "importx/Imports.kt",
            "story/StoryInputs.kt", "ui/screens/WorldScreen.kt", "generation/MediaListJobs.kt",
            // hero views: Rpg.hero applies the reward view itself
            "ui/screens/BossUi.kt", "ui/screens/Hero.kt", "ui/screens/HeroCompute.kt", "ui/screens/GoalsUi.kt", "widget/HeroSceneWidget.kt",
            "widget/WidgetData.kt", "ui/screens/Home.kt", "ui/AppState.kt", "rpg/SanctuaryFromSave.kt", "rpg/SanctuaryLayout.kt",
            // P7-06 C1: today's display row, through RewardRound.prepare / Rpg.streakView / Rpg.hero like the Hero screen
            "cloud/HeroToday.kt",
            // Phase 8 P1 (D820): the skins' Home reads the same snapshot as Home.kt (current and Up next titles, the Home boss via Rpg.hero)
            "ui/screens/SkinHome.kt",
            // D850 Mythic screens: Hero C through rememberHero / Rpg.hero like Hero.kt; Library E the same list and query as
            // Library.kt; Stats C the same Wellbeing summary (finishes via finishedBy) and logged minutes as Stats.kt
            "ui/screens/MythicHero.kt", "ui/screens/MythicLibrary.kt", "ui/screens/MythicStatsSettings.kt",
            // D892 title page: its boss through rememberHomeBoss / Rpg.hero and the boss view's logs, like Home.kt
            "ui/screens/MythicDetail.kt",
            "rpg/SanctuaryScene.kt", "ui/screens/SanctuaryProof.kt", "story/Story.kt", "story/SceneEvents.kt", "ui/screens/StoryReader.kt",
            // finishes: Wellbeing.finishedBy / YearReview / Completions leave imported finishes out
            "data/Weekly.kt", "ui/screens/Fame.kt", "ui/screens/Stats.kt", "ui/screens/YearReviewScreen.kt",
            // every title on purpose (save, backup, sync, lists, search, suggestions of what to do next)
            "backup/Backups.kt", "backup/RestoreEngine.kt", "cloud/CloudSync.kt", "data/Repository.kt", "privatebox/BoxEngine.kt",
            "discovery/Discover.kt", "rituals/RitualEngine.kt", "ui/screens/RitualsPage.kt", "system/QuickActions.kt", "system/ReleaseAlerts.kt",
            "system/ScrollCatches.kt", "system/Services.kt", "ui/screens/HistoryImport.kt",
            // D1000: the pop-up deal looks up its one title by id (no rewards or counts)
            "system/ScrollDeals.kt", "ui/InterceptActivity.kt",
            // round 2: readers through the repository's flows (hero views via Rpg.hero, finishes via Wellbeing/Completions,
            // museum collections awake-only; the rest are plain lists, pickers and settings)
            "HobbiesApp.kt", "ui/screens/ContinueBarUi.kt", "ui/screens/NextRewardUi.kt", "ui/screens/Week.kt", "widget/HeroWidget.kt",
            // D955 compact widgets: the hero tile through Rpg.hero like HeroWidget.kt; the rest read WidgetData like the big widgets
            "widget/CompactWidgets.kt",
            "ui/screens/Museum.kt", "ui/screens/MuseumProof.kt", "ui/screens/Library.kt", "ui/screens/MomentSwitchUi.kt",
            "ui/screens/ReleasesUi.kt", "ui/screens/SettingsHome.kt", "ui/screens/Sheets.kt",
            // D905 Add a title: "Recently added" is a plain read-only list of every title (imported ones too, so nothing is added twice)
            "ui/screens/MythicAdd.kt",
        )
        assertEquals("new or moved library readers: check them for dormant imported titles, then list them here", emptySet<String>(), found - checked)
    }

    // ------------------------------------------------------------------ ChatGPT closeout (F01-F05)

    /** F01: an Undo keeps a title the owner changed in ANY way: length, links, pictures, info, unknown online fields. */
    @Test fun f01_undoKeepsATitleWithAnyOwnerEdit() {
        val i = imported(10, 5)
        assertTrue(Imports.untouched(i, emptyList()))
        val edits = mapOf(
            "length" to i.copy(length = com.hobbies.tracker.data.LengthEstimate(minutes = 900, source = "manual", confidence = "high", at = t0)),
            "link" to i.copy(linkSource = "anilist", linkId = "123"),
            "achievements" to i.copy(achievementPct = 40),
            "cover" to i.copy(coverUrl = "https://example.test/c.jpg"),
            "banner" to i.copy(bannerUrl = "https://example.test/b.jpg"),
            "description" to i.copy(description = "about it"),
            "info source" to i.copy(source = "anilist", externalId = "9"),
            "unknown online field" to i.copy(extra = """{"webOnly":1}"""),
        )
        for ((what, e) in edits) assertFalse("an Undo must keep a title whose $what changed", Imports.untouched(e, emptyList()))
        // What the app keeps up to date by itself never blocks an Undo.
        assertTrue(Imports.untouched(i.copy(queueOrder = 7), emptyList()))
    }

    /** F01: every field of a title is in the Undo fingerprint, except the few the app itself keeps up to date. */
    @Test fun f01_everyTitleFieldIsFingerprintedOrSkippedOnPurpose() {
        assertEquals(setOf("id", "queueOrder", "lastActivityAt", "importId", "importBase"), Imports.EDIT_FP_SKIPPED)
        val d = Item.serializer().descriptor
        val names = (0 until d.elementsCount).map(d::getElementName).toSet()
        assertTrue("a skipped name is not a field: ${Imports.EDIT_FP_SKIPPED - names}", names.containsAll(Imports.EDIT_FP_SKIPPED))
        // Every other field, changed one at a time, changes the fingerprint.
        val json = kotlinx.serialization.json.Json { encodeDefaults = true; explicitNulls = true }
        val i = imported(10, 5)
        val o = json.encodeToJsonElement(Item.serializer(), i).jsonObject
        val tries = listOf<kotlinx.serialization.json.JsonElement>(JsonPrimitive("x"), JsonPrimitive(3), JsonPrimitive(true),
            json.encodeToJsonElement(com.hobbies.tracker.data.LengthEstimate.serializer(), com.hobbies.tracker.data.LengthEstimate(minutes = 7)))
        for (k in names - Imports.EDIT_FP_SKIPPED) {
            val v = o[k] ?: kotlinx.serialization.json.JsonNull
            val candidates = when {
                v is JsonPrimitive && v.isString -> (listOf(v.content + "x") + MediaType.entries.map { it.name } + Moment.entries.map { it.name } + Status.entries.map { it.name })
                    .filter { it != v.content }.map(::JsonPrimitive)
                v is JsonPrimitive && v.content == "true" -> listOf(JsonPrimitive(false))
                v is JsonPrimitive && v.content == "false" -> listOf(JsonPrimitive(true))
                v is JsonPrimitive && v.content.toDoubleOrNull() != null -> listOf(JsonPrimitive(v.content.toDouble().toLong() + 1))
                else -> tries
            }
            val changed = candidates.firstNotNullOfOrNull { c -> runCatching { json.decodeFromJsonElement(Item.serializer(), JsonObject(o + (k to c))) }.getOrNull()?.takeIf { it != i } }
            assertNotNull("field $k could not be changed in the test", changed)
            assertTrue("field $k is not in the fingerprint", Imports.editFp(changed!!) != Imports.editFp(i))
        }
    }

    /** F02: a title read from online without its marker (or with another one) keeps this phone's marker. */
    @Test fun f02_aRowWithoutTheMarkerNeverStripsIt() {
        val mine = imported(10, 150)
        val stripped = mine.copy(importId = null, importBase = null, title = "Renamed online")
        val kept = Imports.keepMarker(mine, stripped)
        assertEquals("Renamed online", kept.title)
        assertEquals(mine.importId, kept.importId); assertEquals(mine.importBase, kept.importBase)
        assertTrue(Imports.dormant(kept, emptyList()))
        // Another marker online: this phone's stays (set once, never changed), and an odd copy in extra is dropped.
        val other = Imports.keepMarker(mine, stripped.copy(importId = "imp_" + "f".repeat(32), importBase = mine.importBase, extra = """{"importBase":5,"webOnly":1}"""))
        assertEquals(mine.importId, other.importId); assertEquals("""{"webOnly":1}""", other.extra)
        // Through a real decode of a row whose marker was removed online.
        val row = JsonObject(CloudRows.item(mine) - "importId" - "importBase")
        assertEquals(mine.importBase, Imports.keepMarker(mine, CloudRows.itemOf(row, 10)!!).importBase)
        // A title made here stays as online says; a marker only online is taken (fail closed: it only makes it dormant).
        val own = own()[0]
        assertEquals(own.copy(title = "x"), Imports.keepMarker(own, own.copy(title = "x")))
        assertEquals(mine.importBase, Imports.keepMarker(own, own.copy(importId = mine.importId, importBase = mine.importBase)).importBase)
        // Known only from an odd online marker (kept in extra): a row without it keeps it there.
        val odd = own.copy(id = 12, extra = """{"importId":7}""")
        assertTrue(Imports.isImported(Imports.keepMarker(odd, odd.copy(extra = null))))
        // Review N4: other unknown fields that changed online are kept next to it.
        val merged = Imports.keepMarker(odd, odd.copy(extra = """{"webOnly":2}"""))
        assertTrue(Imports.isImported(merged)); assertTrue(merged.extra!!.contains("\"webOnly\":2"))
    }

    /**
     * F03: an imported audiobook's progress is its time left at the import. Listening further pays its new drops (the
     * base keeps 500 of 600 minutes left; before the fix today's time left was used, which froze every drop reached).
     */
    @Test fun f03_anImportedAudiobookPaysItsNewDrops() {
        val i0 = Item(id = 20, title = "Imported audiobook", type = MediaType.AUDIOBOOK, moment = Moment.CAR, status = Status.ON_HOLD,
            minutesLeft = 500, totalMinutes = 600, addedAt = t0 - 300 * day, importId = imp)
        val fp = Imports.editFp(i0)
        val marker = "v2;t=${t0 - hour};src=GOODREADS;ext=book:1;ch=0;pct=0;hm=0;s=1;ep=0;ml=500;tm=600;fin=0;fp=$fp"
        val p = Phone(own(), ownLogs())
        p.add(i0.copy(importBase = marker)); p.process()
        assertEquals(setOf(Runs.dropId(20, 1, 1)), Imports.frozenIds(p.db.items[20]!!))
        // Made the current pick (wakes it, pays nothing), then listened down to 100 minutes left.
        p.now += hour; p.add(p.db.items[20]!!.copy(status = Status.ACTIVE, startedAt = p.now)); p.process()
        val ev = mutableListOf<RpgEvent>()
        for (left in listOf(400, 300, 200, 100)) {
            p.now += hour
            p.db.logs[1000L + left] = LogEntry(id = 1000L + left, itemId = 20, moment = Moment.CAR, type = MediaType.AUDIOBOOK, at = p.now, minutes = 100, units = 100.0, kind = "PLUS")
            p.add(p.db.items[20]!!.copy(minutesLeft = left)); ev += p.process()
        }
        val drops = ev.map { it.id }.filter { it.startsWith("drop:20:") }.toSet()
        val logs = p.db.logs.values.filter { it.itemId == 20L }
        assertEquals("the frozen imported part stays as it was at the import", setOf(Runs.dropId(20, 1, 1)), Imports.frozenIds(p.db.items[20]!!, logs))
        assertEquals("the new listening pays exactly its drops", (2..8).map { Runs.dropId(20, 1, it) }.toSet(), drops)
    }

    private fun audiobook(id: Long, ml: Int?, tm: Int?): Item {
        val i0 = Item(id = id, title = "Imported audiobook $id", type = MediaType.AUDIOBOOK, moment = Moment.CAR, status = Status.ON_HOLD,
            minutesLeft = ml, totalMinutes = tm, addedAt = t0 - 300 * day, importId = imp)
        return i0.copy(importBase = Imports.encode(Imports.Base(t0 - hour, ImportSource.PORTABLE, "book:$id", ml = ml, tm = tm, fp = Imports.editFp(i0))))
    }

    /** Wakes [id] as the current pick and runs a few rounds; the drops of [id] paid on the way. */
    private fun wakeAndRun(p: Phone, id: Long): Set<String> {
        val ev = mutableListOf<RpgEvent>()
        p.now += hour; p.add(p.db.items[id]!!.copy(status = Status.ACTIVE, startedAt = p.now)); ev += p.process()
        repeat(3) { p.now += hour; ev += p.process() }
        return ev.map { it.id }.filter { it.startsWith("drop:$id:") }.toSet()
    }

    /** Review round 1 N1: a length raised while dormant never pays the imported part (no listening, no drop). */
    @Test fun f03_aLengthChangeWhileDormantPaysNoDrop() {
        val p = Phone(own(), ownLogs())
        p.add(audiobook(20, 500, 600)); p.process()
        p.now += hour; p.add(p.db.items[20]!!.copy(totalMinutes = 6000)); p.process()
        assertTrue(Imports.dormant(p.db.items[20]!!, emptyList()))
        assertEquals("no listening, no drop", emptySet<String>(), wakeAndRun(p, 20))
    }

    /** Review round 1 N1/N2: imported with no time left known, a position entered later pays nothing until real listening. */
    @Test fun f03_aFirstPositionEnteredLaterPaysNothingUntilListening() {
        val p = Phone(own(), ownLogs())
        p.add(audiobook(21, null, null)); p.process()
        p.now += hour; p.add(p.db.items[21]!!.copy(minutesLeft = 300, totalMinutes = 1000)); p.process()
        assertEquals("the position from before the import pays nothing", emptySet<String>(), wakeAndRun(p, 21))
        // Logged listening (300 minutes) pays its own drops, and only those.
        p.now += hour
        p.db.logs[2100] = LogEntry(id = 2100, itemId = 21, moment = Moment.CAR, type = MediaType.AUDIOBOOK, at = p.now, minutes = 300, units = 300.0, kind = "PLUS")
        p.add(p.db.items[21]!!.copy(minutesLeft = 0, totalMinutes = 1000))
        val ev = p.process().map { it.id }.filter { it.startsWith("drop:21:") }.toSet()
        assertEquals((8..9).map { Runs.dropId(21, 1, it) }.toSet(), ev)
    }

    /**
     * Round-2 review: a time left entered while dormant, then a +1 (moves only the chapter, logs minutes), then current
     * pick: no drop from before the import pays (the dormant round already claimed it, before any log existed).
     */
    @Test fun f03_aPositionEnteredWhileDormantNeverPaysAfterAPlus() = runBlocking {
        val p = Phone(own(), ownLogs())
        p.add(audiobook(23, null, null)); p.process()
        p.now += hour; p.add(p.db.items[23]!!.copy(minutesLeft = 300, totalMinutes = 1000)); p.process()
        assertTrue((1..7).all { Runs.dropId(23, 1, it) in p.st.claimed })
        p.now += hour
        p.db.logs[2300] = LogEntry(id = 2300, itemId = 23, moment = Moment.CAR, type = MediaType.AUDIOBOOK, at = p.now, minutes = 30, units = 1.0, kind = "PLUS")
        p.add(p.db.items[23]!!.copy(chapter = 1)); p.process()
        assertEquals("pre-import listening pays nothing", emptySet<String>(), wakeAndRun(p, 23))
    }

    /** Review round 1 N1: an imported e-book's imported part never pays XP after a length is set (always at today's length). */
    @Test fun f03_anEbookLengthSetLaterNeverPaysTheImportedPart() {
        val i0 = Item(id = 22, title = "Imported e-book", type = MediaType.EBOOK, moment = Moment.KOBO, status = Status.ON_HOLD, percent = 60,
            addedAt = t0 - 300 * day, importId = imp)
        val i = i0.copy(importBase = Imports.encode(Imports.Base(t0 - hour, ImportSource.GOODREADS, "book:22", pct = 60, fp = Imports.editFp(i0))))
        val p = Phone(own(), ownLogs())
        p.add(i); p.process()
        val raw0 = p.raw()
        p.now += hour; p.add(p.db.items[22]!!.copy(status = Status.ACTIVE, startedAt = p.now, totalMinutes = 1000)); p.process()
        p.now += hour; p.process()
        val w = p.db.items[22]!!
        assertFalse(Imports.dormant(w, emptyList()))
        assertEquals(0.0, Rpg.legacyMinutes(w, 0.0), 0.0)
        assertEquals(raw0, p.raw(), 0.0)
    }

    /** F03: the v2 marker is strict and keeps time left / length; v1 (test builds) is still read. */
    @Test fun f03_theMarkerKeepsTimeLeftAndLength() {
        val b = Imports.Base(t0, ImportSource.GOODREADS, "book:1", ml = 500, tm = 600, fp = "0123456789abcdef")
        val text = Imports.encode(b)
        assertEquals("v2;t=$t0;src=GOODREADS;ext=book:1;ch=0;pct=0;hm=0;s=1;ep=0;ml=500;tm=600;fin=0;fp=0123456789abcdef", text)
        assertEquals(b, Imports.parse(text))
        assertEquals(b.copy(ml = null, tm = null), Imports.parse(Imports.encode(b.copy(ml = null, tm = null))))
        for (bad in listOf(text.replace("ml=500", "ml=0500"), text.replace("ml=500", "ml=-1"), text.replace("ml=500;", ""), text.replace("v2", "v3")))
            assertNull(bad, Imports.parse(bad))
        val v1 = Imports.parse("v1;t=$t0;src=GOODREADS;ext=book:1;ch=0;pct=0;hm=0;s=1;ep=0;fin=0;fp=0123456789abcdef")
        assertNotNull(v1); assertTrue(v1!!.v1); assertNull(v1.ml)
        assertNull("a v1 spelling with v2 keys", Imports.parse(text.replace("v2", "v1")))
    }

    /** F05: the unpaid kill of a woken imported finish never becomes a world kill, also after its title is deleted. */
    @Test fun f05_aDeletedWokenImportedFinishNeverCountsAsAKill() {
        val p = Phone(own(), ownLogs())
        p.add(imported(11, 200, fin = true)); p.process()
        val kills0 = com.hobbies.tracker.ui.screens.WorldFacts.kills(p.st, p.db.items.values.toList())
        // Read again: reopened and new logged time wake it; its imported kill is claimed without pay.
        p.now += hour
        p.add(p.db.items[11]!!.copy(status = Status.ACTIVE, finishedAt = null))
        p.db.logs[50] = LogEntry(id = 50, itemId = 11, moment = Moment.QUICK, type = MediaType.MANGA, at = p.now, minutes = 30, units = 1.0, kind = "PLUS")
        p.process()
        assertFalse(Imports.dormant(p.db.items[11]!!, listOf(p.db.logs[50]!!)))
        assertTrue(Runs.killId(11, 1) in p.st.claimed)
        assertEquals(kills0, com.hobbies.tracker.ui.screens.WorldFacts.kills(p.st, p.db.items.values.toList()))
        // Deleted: the claim stays (claims are never taken away) and still isn't a kill.
        p.db.items.remove(11); p.db.logs.remove(50); p.now += hour; p.process()
        assertTrue(Runs.killId(11, 1) in p.st.claimed)
        assertEquals(kills0, com.hobbies.tracker.ui.screens.WorldFacts.kills(p.st, p.db.items.values.toList()))
    }

    /** F04: import and Undo refuse to write when a backup was restored after their safety copy (or one is running). */
    @Test fun f04_importAndUndoAreBoundToTheSaveTheirSafetyCopyIsOf() {
        val root = listOf(File("src/main/java/com/hobbies/tracker"), File("app/src/main/java/com/hobbies/tracker")).first { it.isDirectory }
        val src = File(root, "data/Repository.kt").readText()
        for ((fn, copy) in listOf("importHistory" to "\"history-import\"", "undoImport" to "\"history-undo\"")) {
            val body = src.substring(src.indexOf("suspend fun $fn(")).let { it.substring(0, it.indexOf("\n    }\n")) }
            val gen = body.indexOf("RestoreGuard.generation"); val c = body.indexOf(copy); val ex = body.indexOf("ops.exclusive"); val check = body.indexOf("sameSave(gen)")
            assertTrue("$fn: generation read before its safety copy", gen in 0 until c)
            assertTrue("$fn: checked inside the exclusive write, before anything is written", check > ex && ex > c)
        }
        assertTrue(src.contains("RestoreGuard.generation == gen && !com.hobbies.tracker.backup.RestoreGuard.active"))
    }
}
