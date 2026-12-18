package com.hobbies.tracker.backup

import android.content.ContentValues
import android.content.Context
import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Hobbies Test only (P4-02, D98). Lives in src/debug like [TestHooks]; the real app doesn't contain it.
 *
 * 1. [restoreExact] (DEF-44): restores through the real [Backups.restore] and reads the save **inside** the restore guard
 *    ([Backups.restore]'s `beforeRelease`), so the exact committed save is compared with the file, the hero's
 *    not-yet-shown moments queue included. Nothing can tidy the save in between: while the guard holds, the hero refuses
 *    every change ([com.hobbies.tracker.rpg.RpgStore] `update`). The state read there is kept in a private file for
 *    [settled].
 * 2. [settled] (DEF-44): then does what the screen does once it may show big moments (`takePending` with the recaps that
 *    still wait, plus the night stash only if it was taken) and checks the settled save against the EXPECTED settled
 *    save computed from the exact one. Strict: only `pending` (and a taken stash) may differ, exactly as the rules say.
 * 3. [legacyRoom] (AM-06 check 1, AM-07): builds a SYNTHETIC Room v2 database (the production schema) in a separate
 *    file, opens it with Room and the app's real migrations 2→3→…→8 (7 until P7-08), and compares every row and column. It never opens
 *    or touches the app's own database `hobbies.db`, and deletes its own file afterwards.
 */
object P402Hooks {
    private const val EXACT_FILE = "test_exact_restore.json"
    private const val EXACT_GEN = "test_exact_restore.gen"
    private const val EXACT_MARK = "test_exact_restore.mark"
    private const val LEGACY_DB = "p402-legacy-v2.db"

    private suspend fun readAll(c: Context): Quad {
        val s = AndroidSaveStores(c)
        return Quad(s.readItems(), s.readLogs(), s.readHero(), s.readSettings(), s.readUi())
    }

    /** P4-03 closeout F08: [ui] = the appearance settings' fixed text (the Kobo switch lives there). */
    private class Quad(val items: List<Item>, val logs: List<LogEntry>, val hero: RpgState, val settings: PortableSettings, val ui: String? = null) {
        val fp: String get() = BackupFormat.fingerprint(items, logs, hero, settings)
    }

    /** Which parts of the restored save differ from what the file says ("" when none). Same rules as the restore itself. */
    private fun differsFromFile(c: Context, data: BackupData, q: Quad): List<String> {
        fun f(items: List<Item> = emptyList(), logs: List<LogEntry> = emptyList(), hero: RpgState? = null, settings: PortableSettings? = null) =
            BackupFormat.fingerprint(items, logs, hero, settings)
        val out = mutableListOf<String>()
        if (f(items = data.items) != f(items = q.items)) out += "items"
        if (f(logs = data.logs) != f(logs = q.logs)) out += "logs"
        // A file with a hero: that hero exactly (after the same sticker clean-up the app applies when it loads one).
        data.rpg?.let { if (f(hero = c.rpgStore.normalize(BackupFormat.decodeHero(it))) != f(hero = q.hero)) out += "hero" }
        // Settings: every setting the file mentions exactly; the ones it doesn't mention keep their value.
        data.settings?.let { if (f(settings = it.over(q.settings)) != f(settings = q.settings)) out += "settings" }
        // P4-03 closeout F08: a file with appearance settings (the Kobo switch) restores them exactly.
        BackupFormat.uiOf(data)?.let { if (com.hobbies.tracker.data.UiPrefs.decode(it) != q.ui?.let { u -> com.hobbies.tracker.data.UiPrefs.decode(u) }) out += "ui" }
        return out
    }

    suspend fun restoreExact(c: Context, data: BackupData, out: StringBuilder): RestoreResult {
        // Closeout F03: never compare with an older capture. Whatever was captured before is removed first; only a capture
        // made inside THIS restore (same restore generation, written completely) can be used by [settled].
        val file = File(c.filesDir, EXACT_FILE)
        file.delete(); File(c.filesDir, EXACT_GEN).delete(); File(c.filesDir, EXACT_MARK).delete()
        var captured = false
        val r = Backups.restore(c, data) {
            val q = readAll(c)
            out.append("EXACT_FINGERPRINT=").append(q.fp).append('\n')
            out.append("EXACT_HERO_FIELDS=").append(TestHooks.heroFields(c)).append('\n')
            out.append("EXACT_PARTS=").append(TestHooks.partsNow(c)).append('\n')
            out.append("EXACT_PENDING_N=").append(q.hero.pending.size).append('\n')
            val koboOn = q.ui?.let { com.hobbies.tracker.data.UiPrefs.decode(it).kobo }
            out.append("EXACT_KOBO=").append(koboOn).append('\n')
            out.append("EXACT_ARCHIVED=").append(q.items.count { com.hobbies.tracker.data.Shelf.isArchived(it.shelf) }).append('\n')
            out.append("EXACT_KOBO_TITLES=").append(q.items.count { it.moment == com.hobbies.tracker.data.Moment.KOBO }).append('\n')
            val d = differsFromFile(c, data, q)
            out.append("EXACT_MATCHES_FILE=").append(if (d.isEmpty()) "true" else "false:" + d.joinToString("+")).append('\n')
            // Written to a temporary file first and renamed only when complete, then stamped with this restore's generation.
            val tmp = File(c.filesDir, "$EXACT_FILE.tmp")
            tmp.writeText(BackupFormat.encode(
                BackupFormat.make(q.items, q.logs, q.hero, q.settings, true, "p4-02-exact", System.currentTimeMillis(),
                    q.ui?.let { mapOf(BackupFormat.EXTRA_UI to kotlinx.serialization.json.Json.parseToJsonElement(it)) } ?: emptyMap())))
            check(tmp.renameTo(file)) { "exact capture not saved" }
            // DEFERRED P4-07 r2 A-N3 / B-N4 (P4-17a): the restore mark exactly as the restore wrote it (time and reason), read
            // inside the guard before anything can use it, so the settled check can compare the checkpoint with it.
            val mark = c.rpgStore.restoreMark()
            out.append("EXACT_MARK=").append(mark?.let { "${it.first} ${it.second}" } ?: "none").append('\n')
            File(c.filesDir, EXACT_MARK).writeText(mark?.let { "${it.first} ${it.second}" } ?: "none")
            File(c.filesDir, EXACT_GEN).writeText(RestoreGuard.generation.toString())
            captured = true
        }
        // Fail closed: a restore that did not commit, or a capture that failed half way, leaves nothing to compare with.
        if (r !is RestoreResult.Restored || !captured) { captured = false; file.delete(); File(c.filesDir, EXACT_GEN).delete() }
        out.append("EXACT_CAPTURED=").append(captured).append('\n')
        return r
    }

    /**
     * The screen's clean-up, done here deterministically by the app's own steps (MainActivity.BigMoments): the big moments
     * to play now ([com.hobbies.tracker.rpg.RpgStore.takePending] with the recaps that still wait) and, only when the
     * screen's motion level is Full, the night stash handed over ([com.hobbies.tracker.rpg.RpgStore.takeQuiet]). The
     * inputs are read BEFORE anything changes, so the expected result never depends on the result itself (closeout F01).
     */
    private class CleanUp(val held: Set<Long>, val readOnly: Boolean, val stashHandedOver: Boolean, val shown: Int)

    private suspend fun cleanUp(c: Context): CleanUp {
        val app = c.applicationContext as com.hobbies.tracker.HobbiesApp
        val held = app.completions.heldItems()
        val readOnly = c.rpgStore.readOnly.value
        val level = com.hobbies.tracker.ui.fx.Motion.withPref(
            com.hobbies.tracker.ui.fx.Motion.levelNow(c), c.repo.prefs.get().ui.motionPref)
        val handOver = P402Expect.stashHandedOver(level)
        val shown = c.rpgStore.takePending(held).size
        // If the screen already handed the stash over, this finds it empty and changes nothing: same end state.
        // P5-03b: the vault's quiet lines are handed over by the same step (takeQuiet = old stash + vault lines).
        if (handOver) c.rpgStore.takeQuiet()
        return CleanUp(held, readOnly, handOver, shown)
    }

    /**
     * Closeout F02: source → backup completeness, independent of any restore. The save is first settled the way the
     * screen settles it (so nothing tidies it while the backup is made), then read from the live stores (SOURCE), backed
     * up by the real [Backups.backupNow], and the newest backup file is decoded from disk (FILE). SOURCE must equal FILE
     * exactly (every field of titles, history, hero (its moments queue and stash included) and settings), and the save
     * right after the backup must still be SOURCE. The restore check then compares the restored save with both.
     */
    suspend fun backupChecked(c: Context, out: StringBuilder) {
        val cu = cleanUp(c)
        val src = readAll(c)
        out.append("SOURCE_FINGERPRINT=").append(src.fp).append('\n')
        out.append("SOURCE_PARTS=").append(TestHooks.partsNow(c)).append('\n')
        out.append("SOURCE_PENDING_N=").append(src.hero.pending.size).append(" SOURCE_STASH_N=").append(src.hero.stash.size)
            .append(" STASH_HANDED_OVER=").append(cu.stashHandedOver).append('\n')
        val ok = Backups.backupNow(c).isSuccess
        out.append("BACKUP=").append(if (ok) "ok" else "failed").append('\n')
        val post = readAll(c)
        out.append("POST_BACKUP_FINGERPRINT=").append(post.fp).append('\n')
        out.append("BACKUP_FINGERPRINT=").append(post.fp).append('\n') // same name as test_backup_now
        out.append("HERO_FIELDS=").append(TestHooks.heroFields(c)).append('\n')
        val f = File(c.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
        val i = f?.let { Backups.inspectFile(it) }
        if (!ok || i !is Inspection.Ok) { out.append("SOURCE_MATCHES_FILE=false:no checked backup file\n"); return }
        val d = i.data
        val fileHero = d.rpg?.let { BackupFormat.decodeHero(it) }
        val fileFp = BackupFormat.fingerprint(d.items, d.logs, fileHero, d.settings)
        out.append("BACKUP_FILE_FINGERPRINT=").append(fileFp).append('\n')
        val parts = mutableListOf<String>()
        fun f1(items: List<Item> = emptyList(), logs: List<LogEntry> = emptyList(), hero: RpgState? = null, settings: PortableSettings? = null) =
            BackupFormat.fingerprint(items, logs, hero, settings)
        if (f1(items = src.items) != f1(items = d.items)) parts += "items"
        if (f1(logs = src.logs) != f1(logs = d.logs)) parts += "logs"
        if (fileHero == null || f1(hero = src.hero) != f1(hero = fileHero)) parts += "hero"
        if (d.settings == null || f1(settings = src.settings) != f1(settings = d.settings)) parts += "settings"
        out.append("SOURCE_MATCHES_FILE=").append(if (parts.isEmpty() && src.fp == fileFp) "true" else "false:" + parts.joinToString("+")).append('\n')
        out.append("SOURCE_STABLE=").append(post.fp == src.fp).append('\n')
        // P4-03 final fix F08-R: the look (the Kobo switch lives there) is checked apart from the fingerprint, strictly:
        // source look == the file's look, and the look is unchanged after the backup.
        val dec = { t: String? -> t?.let { com.hobbies.tracker.data.UiPrefs.decode(it) } }
        val fileUi = BackupFormat.uiOf(d)
        out.append("SOURCE_UI_MATCHES_FILE=").append(src.ui != null && fileUi != null && dec(src.ui) == dec(fileUi)).append('\n')
        out.append("SOURCE_UI_STABLE=").append(src.ui != null && dec(post.ui) == dec(src.ui)).append('\n')
        out.append("PARTS=").append(TestHooks.partsNow(c)).append('\n')
    }

    suspend fun settled(c: Context, out: StringBuilder) {
        val f = File(c.filesDir, EXACT_FILE)
        val g = File(c.filesDir, EXACT_GEN)
        // Closeout F03: fail closed without a complete capture from the latest restore (none, half written, or older).
        val gen = runCatching { g.readText().trim().toLong() }.getOrNull()
        if (!f.exists() || gen == null || gen != RestoreGuard.generation) {
            out.append("SETTLED_OK=false:no fresh exact capture of the latest restore\n"); f.delete(); g.delete(); return
        }
        val exact = runCatching { BackupFormat.decode(f.readText()) }.getOrNull()
        val exactHero = exact?.rpg?.let { runCatching { BackupFormat.decodeHero(it) }.getOrNull() }
        val exactSettings = exact?.settings
        val capturedAt = f.lastModified()
        val mk = File(c.filesDir, EXACT_MARK)
        val capturedMark = runCatching { mk.readText().trim() }.getOrNull()
        f.delete(); g.delete(); mk.delete() // one capture is used once
        if (exact == null || exactHero == null || exactSettings == null) { out.append("SETTLED_OK=false:exact capture unreadable\n"); return }
        // Closeout F01: the expected settled save comes only from the exact capture and the rules' inputs read before the
        // clean-up (recaps still waiting, read-only, the screen's motion level), never from the state after it.
        val markBefore = c.rpgStore.restoreMark()
        val cu = cleanUp(c)
        // P4-07 (D141/D142): a restored hero without a ledger gets its checkpoint at the first change after the restore
        // (balances, claims and level exactly the restored ones; only its time and reason come from the live hero, and
        // those are checked here: reason "restore"/"recovery" from the mark, time not before the restore's capture).
        val liveCp = c.rpgStore.state.value.ledger.cp
        val newCp = exactHero.ledger.version < com.hobbies.tracker.rpg.Ledger.VERSION && liveCp != null
        out.append("SETTLED_LEDGER=").append(when { exactHero.ledger.version >= com.hobbies.tracker.rpg.Ledger.VERSION -> "kept"; liveCp == null -> "none"; else -> "new:" + liveCp.why }).append('\n')
        out.append("SETTLED_MARK_BEFORE=").append(markBefore?.second ?: "none").append('\n')
        if (newCp) out.append("SETTLED_CP_AT_OK=").append(liveCp!!.at >= capturedAt - 60_000 && liveCp.at <= System.currentTimeMillis()).append('\n')
        // P4-07 closeout (finding 7): the new checkpoint against one worked out independently from the restored hero's JSON
        // (balances, claims + hash, level), and its origin: the restore mark it came from (reason and exact time).
        val exactJson = exact.rpg as? kotlinx.serialization.json.JsonObject
        if (newCp && exactJson != null) {
            val ind = P402Expect.independentCheckpoint(exactJson, liveCp!!.at, liveCp.why)
            out.append("SETTLED_CP_BAL_OK=").append(liveCp.bal == ind.bal).append('\n')
            out.append("SETTLED_CP_CLAIMS_OK=").append(liveCp.claimed == ind.claimed && liveCp.claimedHash == ind.claimedHash).append('\n')
            out.append("SETTLED_CP_LEVEL_OK=").append(liveCp.level == ind.level && liveCp.peakLevel == ind.peakLevel).append('\n')
            out.append("SETTLED_CP_ORIGIN_OK=").append(liveCp.why in setOf("restore", "recovery") &&
                (if (markBefore == null) liveCp.at >= capturedAt - 60_000 && liveCp.at <= System.currentTimeMillis()
                 else markBefore.first == liveCp.at && markBefore.second == liveCp.why)).append('\n')
            out.append("SETTLED_CP_MARK_SEEN=").append(markBefore != null).append('\n')
            // DEFERRED P4-07 r2 A-N3 / B-N4 (P4-17a), asserted by smoke.sh: a file with a hero is imported with a restore
            // mark, and the new checkpoint carries exactly that mark's time and reason (whoever made the first change).
            out.append("SETTLED_CP_FROM_RESTORE_MARK=").append(when {
                exact.rpg == null -> "no-hero-in-file"
                capturedMark == null || capturedMark == "none" -> "false:no mark captured"
                capturedMark == "${liveCp!!.at} ${liveCp.why}" -> "true"
                else -> "false:checkpoint ${liveCp.at} ${liveCp.why} vs mark $capturedMark"
            }).append('\n')
            out.append("SETTLED_CP_ENTRIES=").append(c.rpgStore.state.value.ledger.entries.size).append('\n')
        }
        // P4-03 (D101, "the switch wins"): after a restore the app settles the moment switch (a switched-off moment's
        // pick and Up next go to the Archived shelf). Run that documented settle here too, so the check never races the
        // app's own collector, and expect exactly MomentSwitch.reconcile of the captured titles (nothing else changes).
        // Closeout F08: the switch the expectation uses comes from the CAPTURED restored settings (never the live prefs,
        // which a later change could have moved); a capture without them fails closed. The live switch is reported apart.
        val capturedUi = BackupFormat.uiOf(exact)
        if (capturedUi == null) { out.append("SETTLED_OK=false:exact capture has no switch settings\n"); return }
        val off = com.hobbies.tracker.data.UiPrefs.decode(capturedUi).offMoments
        out.append("SETTLED_OFF=").append(off.joinToString(",") { it.name }).append('\n')
        out.append("SETTLED_OFF_LIVE_SAME=").append(c.repo.offMoments() == off).append('\n')
        c.repo.settleMomentSwitch()
        val switched = com.hobbies.tracker.data.MomentSwitch.reconcile(exact.items, off).associateBy { it.id }
        val expectedItems = exact.items.map { switched[it.id] ?: it }
        out.append("SETTLED_SWITCH=").append(switched.size).append('\n')
        val now = readAll(c)
        // F08-R: the settled look is exactly the captured restored look (settling never changes the switch or the look).
        out.append("SETTLED_UI_OK=").append(now.ui != null && com.hobbies.tracker.data.UiPrefs.decode(now.ui) == com.hobbies.tracker.data.UiPrefs.decode(capturedUi)).append('\n')
        val rulesHero = P402Expect.settledHero(exactHero, cu.held, cu.readOnly, cu.stashHandedOver, if (newCp) liveCp!!.at to liveCp.why else null, exactJson)
        // D437: the first hero write after an exact restore applies D142 (Ledger.afterRestore): the big vault moments that
        // came with the file are kept as revealed lines, never played again (not on a recovery). Modelled from the restore
        // mark captured inside the guard; the clean-up's own takePending is usually that first write.
        val ruleHero = if (cu.readOnly) rulesHero else rulesHero.copy(vault = P402Expect.afterRestoreVault(rulesHero.vault, capturedMark))
        // D437: on top of that, only the screen's own display steps (MainActivity.BigMoments: wakeVault, markQuiet of small
        // Preview/Full lines, markShown of a played big moment) are accepted, as forward state steps of exactly the expected
        // lines; see [P402Expect.screenSteps]. A read-only hero accepts none.
        val liveVault = now.hero.vault
        val vaultSteps = if (cu.readOnly) null else P402Expect.screenSteps(ruleHero.vault, liveVault)
        val expectedHero = if (vaultSteps != null) ruleHero.copy(vault = liveVault) else ruleHero
        out.append("SETTLED_VAULT_RESTORE_HIDDEN=").append(ruleHero.vault.entries.count { it.state == com.hobbies.tracker.rpg.Vault.REVEALED } - rulesHero.vault.entries.count { it.state == com.hobbies.tracker.rpg.Vault.REVEALED }).append('\n')
        out.append("SETTLED_VAULT_SCREEN=").append(vaultSteps ?: if (cu.readOnly) "read-only" else "refused").append('\n')
        if (vaultSteps == null && !cu.readOnly) out.append("SETTLED_VAULT_DIFF=").append(P402Expect.vaultDiff(ruleHero.vault, liveVault)).append('\n')
        val expected = BackupFormat.fingerprint(expectedItems, exact.logs, expectedHero, exactSettings)
        out.append("SETTLED_FRESH=true\n")
        out.append("SETTLED_OK=").append(expected == now.fp).append('\n')
        out.append("SETTLED_PENDING=").append(exactHero.pending.size).append("->").append(now.hero.pending.size)
            .append(" (expected ").append(expectedHero.pending.size).append(")\n")
        out.append("SETTLED_STASH=").append(exactHero.stash.size).append("->").append(now.hero.stash.size)
            .append(" (expected ").append(expectedHero.stash.size).append(", handed over by the rules: ").append(cu.stashHandedOver).append(")\n")
        out.append("SETTLED_READ_ONLY=").append(cu.readOnly).append('\n')
        out.append("SETTLE_SHOWN=").append(cu.shown).append('\n')
        out.append("SETTLED_HERO_FIELDS=").append(TestHooks.heroFields(c)).append('\n')
        if (expected != now.fp) {
            // Diagnostics only: which part differs from the expected settled save.
            val parts = mutableListOf<String>()
            if (BackupFormat.fingerprint(expectedItems, emptyList(), null, null) != BackupFormat.fingerprint(now.items, emptyList(), null, null)) parts += "items"
            if (BackupFormat.fingerprint(emptyList(), exact.logs, null, null) != BackupFormat.fingerprint(emptyList(), now.logs, null, null)) parts += "logs"
            if (!P402Expect.sameHero(expectedHero, now.hero)) parts += "hero"
            if (BackupFormat.fingerprint(emptyList(), emptyList(), null, exactSettings) != BackupFormat.fingerprint(emptyList(), emptyList(), null, now.settings)) parts += "settings"
            out.append("SETTLED_DIFFERS=").append(parts.joinToString("+")).append('\n')
        }
    }

    // ------------------------------------------------------------------------------------------ Room v2 → v7

    private fun cell(cur: android.database.Cursor, i: Int): String? = when (cur.getType(i)) {
        android.database.Cursor.FIELD_TYPE_NULL -> null
        android.database.Cursor.FIELD_TYPE_INTEGER -> cur.getLong(i).toString()
        android.database.Cursor.FIELD_TYPE_FLOAT -> cur.getDouble(i).toString()
        else -> cur.getString(i)
    }

    /** The fixture value as the text [cell] would give for it (numbers compared exactly, never through a float). */
    private fun expectedCell(v: kotlinx.serialization.json.JsonElement?, affinity: String): String? {
        if (v == null || v is JsonNull) return null
        val p = v.jsonPrimitive
        return when (affinity) {
            "INTEGER" -> p.content.toLong().toString()
            "REAL" -> p.content.toDouble().toString()
            else -> p.content
        }
    }

    suspend fun legacyRoom(c: Context, fixtureName: String, out: StringBuilder) {
        val fixture = Json.parseToJsonElement(File(c.filesDir, fixtureName).readText()).jsonObject
        // The app's own library before: it must be exactly the same afterwards (this check never touches hobbies.db).
        val appBefore = BackupFormat.fingerprint(AndroidSaveStores(c).readItems(), AndroidSaveStores(c).readLogs(), null, null)
        val dbFile = c.getDatabasePath(LEGACY_DB)
        fun cleanup() { listOf("", "-wal", "-shm", "-journal").forEach { File(dbFile.path + it).delete() } }
        cleanup()
        dbFile.parentFile?.mkdirs()
        val cols = fixture["columns"]!!.jsonObject.mapValues { e -> e.value.jsonArray.map { it.jsonPrimitive.content } }
        // Column affinity from the v7 schema as Room sees it (INTEGER / REAL / TEXT); new columns are all nullable.
        val affinity = mapOf(
            "hoursPlayed" to "REAL", "units" to "REAL",
        )
        val textCols = setOf("title", "type", "moment", "status", "coverUrl", "bannerUrl", "description", "creator", "year", "source",
            "externalId", "seasonEpisodes", "note", "linkSource", "linkId", "kind")
        fun aff(col: String) = affinity[col] ?: if (col in textCols) "TEXT" else "INTEGER"

        // 1. The production schema (v2), exactly as exported, with synthetic rows.
        val raw = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            raw.beginTransaction()
            fixture["create"]!!.jsonArray.forEach { raw.execSQL(it.jsonPrimitive.content) }
            for (table in listOf("items", "logs")) {
                fixture[table]!!.jsonArray.forEach { row ->
                    val cv = ContentValues()
                    row.jsonObject.forEach { (k, v) ->
                        val s = expectedCell(v, aff(k))
                        when {
                            s == null -> cv.putNull(k)
                            aff(k) == "INTEGER" -> cv.put(k, s.toLong())
                            aff(k) == "REAL" -> cv.put(k, s.toDouble())
                            else -> cv.put(k, s)
                        }
                    }
                    if (raw.insert(table, null, cv) == -1L) error("could not insert into $table")
                }
            }
            raw.version = fixture["fromVersion"]!!.jsonPrimitive.content.toInt()
            raw.setTransactionSuccessful()
        } finally { raw.endTransaction(); raw.close() }
        out.append("LEGACY_V2_BUILT=true\n")

        // 2. Room opens it with the app's real migrations only (no destructive fallback): Room checks after migrating that
        //    the tables match the v7 schema the app was compiled with, and throws if not.
        fun open() = androidx.room.Room.databaseBuilder(c, com.hobbies.tracker.data.AppDatabase::class.java, LEGACY_DB)
            .addMigrations(
                com.hobbies.tracker.data.AppDatabase.MIGRATION_2_3, com.hobbies.tracker.data.AppDatabase.MIGRATION_3_4,
                com.hobbies.tracker.data.AppDatabase.MIGRATION_4_5, com.hobbies.tracker.data.AppDatabase.MIGRATION_5_6,
                com.hobbies.tracker.data.AppDatabase.MIGRATION_6_7, com.hobbies.tracker.data.AppDatabase.MIGRATION_7_8,
            ).build()
        fun dump(db: com.hobbies.tracker.data.AppDatabase, sql: String): List<List<String?>> {
            val rows = mutableListOf<List<String?>>()
            db.openHelper.readableDatabase.query(sql).use { cur -> while (cur.moveToNext()) rows += (0 until cur.columnCount).map { cell(cur, it) } }
            return rows
        }
        val db = open()
        try {
            val sdb = db.openHelper.readableDatabase // the migration runs here
            out.append("LEGACY_VERSION=").append(sdb.version).append('\n')
            out.append("LEGACY_SCHEMA_VALID=true\n") // reaching this line means Room's own schema check passed
            val newCols = fixture["newColumns"]!!.jsonObject.mapValues { e -> e.value.jsonArray.map { it.jsonPrimitive.content } }
            var rowsOk = true
            var checked = 0
            val problems = mutableListOf<String>()
            for (table in listOf("items", "logs")) {
                val names = cols.getValue(table) + newCols.getValue(table)
                val got = dump(db, "SELECT ${names.joinToString(",") { "`$it`" }} FROM $table ORDER BY id")
                val want = fixture[table]!!.jsonArray.map { row ->
                    cols.getValue(table).map { expectedCell(row.jsonObject[it], aff(it)) } + newCols.getValue(table).map { null }
                }.sortedBy { it[0]!!.toLong() }
                if (got.size != want.size) { rowsOk = false; problems += "$table count ${got.size} vs ${want.size}" }
                got.zip(want).forEach { (g, w) ->
                    checked++
                    if (g != w) { rowsOk = false; if (problems.size < 5) problems += "$table id ${w[0]}: " + names.indices.filter { g[it] != w[it] }.joinToString { names[it] } }
                }
            }
            out.append("LEGACY_ROWS_EXACT=").append(rowsOk).append('\n')
            out.append("LEGACY_ROWS_CHECKED=").append(checked).append('\n')
            if (problems.isNotEmpty()) out.append("LEGACY_PROBLEMS=").append(problems.joinToString(" | ")).append('\n')
            // Relationships: every log keeps its title id (the orphan log from a deleted title too), per title the same logs.
            val linksBefore = fixture["logs"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content + ">" + it.jsonObject["itemId"]!!.jsonPrimitive.content }.sorted()
            val linksAfter = dump(db, "SELECT id, itemId FROM logs").map { it[0] + ">" + it[1] }.sorted()
            out.append("LEGACY_LINKS_KEPT=").append(linksBefore == linksAfter).append('\n')
            out.append("LEGACY_NEW_TABLES_EMPTY=").append(
                fixture["newTablesEmpty"]!!.jsonArray.all { dump(db, "SELECT COUNT(*) FROM ${it.jsonPrimitive.content}")[0][0] == "0" }).append('\n')
            // Through the app's own DAOs (enum and type converters): every title and log reads.
            out.append("LEGACY_DAO_ITEMS=").append(db.items().allOnce().size).append('\n')
            out.append("LEGACY_DAO_LOGS=").append(db.logs().allOnce().size).append('\n')
        } finally { db.close() }
        // 3. Opening again changes nothing (no second migration, same rows).
        val before = run { val d = open(); try { dump(d, "SELECT * FROM items ORDER BY id") + dump(d, "SELECT * FROM logs ORDER BY id") } finally { d.close() } }
        val again = run { val d = open(); try { d.openHelper.readableDatabase.version to (dump(d, "SELECT * FROM items ORDER BY id") + dump(d, "SELECT * FROM logs ORDER BY id")) } finally { d.close() } }
        out.append("LEGACY_REOPEN_SAME=").append(again.first == 8 && again.second == before).append('\n')
        cleanup()
        out.append("LEGACY_CLEANED=").append(!dbFile.exists()).append('\n')
        out.append("APP_SAVE_UNTOUCHED=").append(appBefore == BackupFormat.fingerprint(AndroidSaveStores(c).readItems(), AndroidSaveStores(c).readLogs(), null, null)).append('\n')
    }
}

/**
 * P4-02 closeout F01: the expected settled hero as a pure function of the exact (pre-clean-up) hero and the rules' inputs,
 * so a wrong deletion or a wrong retention of the stash (or any other change) can never be accepted by looking at the
 * result. Unit-tested in `P402ExpectTest`.
 */
object P402Expect {
    /** MainActivity.BigMoments hands the night stash over only at the Full motion level. */
    fun stashHandedOver(level: com.hobbies.tracker.ui.fx.MotionLevel): Boolean = level == com.hobbies.tracker.ui.fx.MotionLevel.FULL

    /**
     * After the clean-up: read-only (another phone writes the hero) changes nothing; otherwise the moments queue keeps only
     * the boss rewards whose recap still waits ([com.hobbies.tracker.rpg.RecapRewards.settle]) and the stash is empty
     * exactly when the rules hand it over. Every other field stays as it was.
     * P4-07 (D141/D142): when the restored hero had no ledger and the clean-up started it ([checkpoint] = its time and
     * reason), the ledger is exactly [com.hobbies.tracker.rpg.Ledger.ensure] of the restored hero: its balances, claims,
     * level and XP book, no entries. A hero that already had a ledger keeps it exactly (settling books nothing).
     */
    fun settledHero(exact: RpgState, held: Set<Long>, readOnly: Boolean, stashHandedOver: Boolean, checkpoint: Pair<Long, String>? = null, exactJson: kotlinx.serialization.json.JsonObject? = null): RpgState {
        if (readOnly) return exact
        // P4-07 closeout (finding 7): with the restored hero's own JSON, the expected checkpoint is worked out independently
        // of the ledger code ([independentCheckpoint]).
        val ledger = if (checkpoint != null && exact.ledger.version < com.hobbies.tracker.rpg.Ledger.VERSION)
            (if (exactJson != null) com.hobbies.tracker.rpg.RewardLedger(version = com.hobbies.tracker.rpg.Ledger.VERSION, seq = 0, cp = independentCheckpoint(exactJson, checkpoint.first, checkpoint.second))
             else com.hobbies.tracker.rpg.Ledger.ensure(exact, checkpoint.first, checkpoint.second).ledger) else exact.ledger
        return exact.copy(
            pending = com.hobbies.tracker.rpg.RecapRewards.settle(exact.pending, held).keep,
            stash = if (stashHandedOver) emptyList() else exact.stash,
            ledger = ledger,
            // P5-03b (ChatGPT F02): takePending leaves the vault alone (its big moments are marked only after they play);
            // takeQuiet wakes waiting lines and hands over the small ones.
            vault = if (stashHandedOver) com.hobbies.tracker.rpg.Vault.takeQuiet(com.hobbies.tracker.rpg.Vault.wake(exact.vault)).first else exact.vault,
        )
    }

    /**
     * P4-07 closeout (finding 7): the D141 checkpoint of a hero worked out from its JSON fields alone (not through
     * [com.hobbies.tracker.rpg.Ledger]): balances, the number of claims and a SHA-256 of them (sorted, one per line),
     * level, highest level and the XP book. [at] and [why] are the checkpoint's time and origin.
     */
    fun independentCheckpoint(hero: kotlinx.serialization.json.JsonObject, at: Long, why: String): com.hobbies.tracker.rpg.LedgerCheckpoint {
        fun p(o: kotlinx.serialization.json.JsonObject?, k: String) = (o?.get(k) as? kotlinx.serialization.json.JsonPrimitive)
        fun i(k: String) = p(hero, k)?.content?.toIntOrNull() ?: 0
        fun m(k: String): Map<String, Int> = (hero[k] as? kotlinx.serialization.json.JsonObject)?.mapValues { it.value.jsonPrimitive.content.toInt() }
            ?.filterValues { it != 0 }?.toSortedMap() ?: emptyMap()
        val claims = (hero["claimed"] as? kotlinx.serialization.json.JsonArray)?.map { it.jsonPrimitive.content }.orEmpty().toSortedSet()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(claims.joinToString("\n").toByteArray())
        val stable = hero["stable"] as? kotlinx.serialization.json.JsonObject
        val xp = (stable?.get("xp") as? kotlinx.serialization.json.JsonObject)?.values?.sumOf { e ->
            val o = e as kotlinx.serialization.json.JsonObject
            val hiMin = p(o, "hiMin")?.content?.toDouble() ?: 0.0
            val hiXp = p(o, "hiXp")?.content?.toDouble() ?: 0.0
            val min = p(o, "min")?.content?.toDouble() ?: 0.0
            if (hiMin <= 0.0) 0.0 else hiXp * (min.coerceIn(0.0, hiMin) / hiMin)
        } ?: 0.0
        return com.hobbies.tracker.rpg.LedgerCheckpoint(
            at = at, why = why,
            bal = com.hobbies.tracker.rpg.Bal(i("gold"), i("goldEarned"), i("shards"), i("freezesBought"), i("packsOpened"), i("home"), m("perks"), m("stickers")),
            claimed = claims.size, claimedHash = digest.joinToString("") { "%02x".format(it) },
            level = i("lastLevel"), peakLevel = p(stable, "peakLevel")?.content?.toIntOrNull() ?: 0,
            xpBook = xp + (p(stable, "xpAdjust")?.content?.toDouble() ?: 0.0),
        )
    }

    /**
     * P4-07 final verification 5: what changed between a SETTLED older hero ([prev], its file's JSON) and the hero after the
     * update ([cur]), worked out from the JSON fields alone (not the ledger code): "claims" (the exact set), "balances"
     * (every balance: gold, gold earned, shards, freezes, packs, home, perks, stickers), "level", "celebrations" (a pending
     * celebration the older hero didn't have) and "entries" (any ledger entry the older hero's own ledger didn't hold,
     * exactly and in order: nothing may be paid or booked; an older build without a ledger has none). Empty = the update
     * changed none of it.
     */
    fun upgradeChanges(prev: kotlinx.serialization.json.JsonObject, cur: RpgState): List<String> {
        val j = kotlinx.serialization.json.Json { encodeDefaults = true }
        val now = j.encodeToJsonElement(RpgState.serializer(), cur) as kotlinx.serialization.json.JsonObject
        fun claims(o: kotlinx.serialization.json.JsonObject) = (o["claimed"] as? kotlinx.serialization.json.JsonArray)?.map { it.jsonPrimitive.content }.orEmpty().toSet()
        fun pending(o: kotlinx.serialization.json.JsonObject) = (o["pending"] as? kotlinx.serialization.json.JsonArray)?.map { it.toString() }.orEmpty()
        val a = independentCheckpoint(prev, 0, "x"); val b = independentCheckpoint(now, 0, "x")
        val out = mutableListOf<String>()
        if (claims(prev) != claims(now)) out += "claims"
        if (a.bal != b.bal) out += "balances"
        if (a.level != b.level) out += "level"
        if (!pending(prev).containsAll(pending(now))) out += "celebrations"
        // Decoded entries (not raw JSON), so a field the older file left out at its default value can't count as a change.
        fun entries(o: kotlinx.serialization.json.JsonObject): List<com.hobbies.tracker.rpg.LedgerEntry> =
            ((o["ledger"] as? kotlinx.serialization.json.JsonObject)?.get("entries") as? kotlinx.serialization.json.JsonArray)
                ?.let { Json { ignoreUnknownKeys = true }.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(com.hobbies.tracker.rpg.LedgerEntry.serializer()), it) }.orEmpty()
        if (entries(now) != entries(prev)) out += "entries"
        return out
    }

    /**
     * D437: D142 on the vault, from the restore mark captured inside the guard ("<at> <why>", or "none"): on an exact
     * restore the first hero write reveals the unseen big lines earned up to the mark ([com.hobbies.tracker.rpg.Vault.afterRestore]);
     * a recovery or no mark leaves the vault as it is.
     */
    fun afterRestoreVault(v: com.hobbies.tracker.rpg.RewardVault, capturedMark: String?): com.hobbies.tracker.rpg.RewardVault {
        val parts = capturedMark?.trim()?.split(" ") ?: return v
        val at = parts.getOrNull(0)?.toLongOrNull() ?: return v
        return if (parts.getOrNull(1) == "recovery") v else com.hobbies.tracker.rpg.Vault.afterRestore(v, at)
    }

    /**
     * D437: after a restore the screen (MainActivity.BigMoments) moves vault lines forward on its own, depending on its
     * timing: waiting lines wake (`wakeVault`), a shown banner reveals its small Preview/Full lines (`markQuiet`, never a
     * Secret or Hint line), a played big moment is revealed (`markShown`). These pay nothing ([com.hobbies.tracker.rpg.Vault]).
     * Returns "woken:a revealed:b" when [live] is [expected] with only such steps (same lines in the same order, every
     * other field equal, same version and fold count), else null.
     */
    fun screenSteps(expected: com.hobbies.tracker.rpg.RewardVault, live: com.hobbies.tracker.rpg.RewardVault): String? {
        if (expected.version != live.version || expected.folded != live.folded || expected.entries.size != live.entries.size) return null
        var woken = 0; var revealed = 0
        for ((e, l) in expected.entries.zip(live.entries)) {
            if (l != e.copy(state = l.state)) return null
            when {
                e.state == l.state -> {}
                e.state == com.hobbies.tracker.rpg.Vault.WAITING && l.state == com.hobbies.tracker.rpg.Vault.READY -> woken++
                com.hobbies.tracker.rpg.Vault.unseen(e) && l.state == com.hobbies.tracker.rpg.Vault.REVEALED &&
                    (e.big || e.level >= com.hobbies.tracker.rpg.Vault.PREVIEW) -> revealed++
                else -> return null
            }
        }
        return "woken:$woken revealed:$revealed"
    }

    /** Diagnostics only: vault lines by id and state ("-id:state" expected only, "+id:state" live only, "id:a->b" changed). */
    fun vaultDiff(expected: com.hobbies.tracker.rpg.RewardVault, live: com.hobbies.tracker.rpg.RewardVault): String {
        val a = expected.entries.associateBy { it.id }; val b = live.entries.associateBy { it.id }
        val parts = mutableListOf<String>()
        if (expected.version != live.version) parts += "version:${expected.version}->${live.version}"
        if (expected.folded != live.folded) parts += "folded:${expected.folded}->${live.folded}"
        for ((id, e) in a) { val l = b[id]; when { l == null -> parts += "-$id:${e.state}"; l == e -> {}; l == e.copy(state = l.state) -> parts += "$id:${e.state}->${l.state}"; else -> parts += "$id:fields" } }
        for ((id, l) in b) if (id !in a) parts += "+$id:${l.state}"
        if (parts.isEmpty() && expected != live) parts += "order"
        return parts.joinToString(",").ifEmpty { "none" }
    }

    fun sameHero(a: RpgState, b: RpgState): Boolean =
        BackupFormat.fingerprint(emptyList(), emptyList(), a, null) == BackupFormat.fingerprint(emptyList(), emptyList(), b, null)
}
