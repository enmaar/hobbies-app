package com.hobbies.tracker.backup

import android.content.ContentValues
import android.content.Context
import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.rpg.RpgState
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
 *    file, opens it with Room and the app's real migrations 2→3→…→7, and compares every row and column. It never opens
 *    or touches the app's own database `hobbies.db`, and deletes its own file afterwards.
 */
object P402Hooks {
    private const val EXACT_FILE = "test_exact_restore.json"
    private const val LEGACY_DB = "p402-legacy-v2.db"

    private suspend fun readAll(c: Context): Quad {
        val s = AndroidSaveStores(c)
        return Quad(s.readItems(), s.readLogs(), s.readHero(), s.readSettings())
    }

    private class Quad(val items: List<Item>, val logs: List<LogEntry>, val hero: RpgState, val settings: PortableSettings) {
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
        return out
    }

    suspend fun restoreExact(c: Context, data: BackupData, out: StringBuilder): RestoreResult {
        var captured = false
        val r = Backups.restore(c, data) {
            val q = readAll(c)
            out.append("EXACT_FINGERPRINT=").append(q.fp).append('\n')
            out.append("EXACT_HERO_FIELDS=").append(TestHooks.heroFields(c)).append('\n')
            out.append("EXACT_PARTS=").append(TestHooks.partsNow(c)).append('\n')
            out.append("EXACT_PENDING_N=").append(q.hero.pending.size).append('\n')
            val d = differsFromFile(c, data, q)
            out.append("EXACT_MATCHES_FILE=").append(if (d.isEmpty()) "true" else "false:" + d.joinToString("+")).append('\n')
            File(c.filesDir, EXACT_FILE).writeText(BackupFormat.encode(
                BackupFormat.make(q.items, q.logs, q.hero, q.settings, true, "p4-02-exact", System.currentTimeMillis())))
            captured = true
        }
        out.append("EXACT_CAPTURED=").append(captured).append('\n')
        return r
    }

    suspend fun settled(c: Context, out: StringBuilder) {
        val f = File(c.filesDir, EXACT_FILE)
        if (!f.exists()) { out.append("SETTLED_OK=no exact restore to compare with\n"); return }
        val exact = BackupFormat.decode(f.readText())
        val exactHero = BackupFormat.decodeHero(exact.rpg!!)
        val exactSettings = exact.settings!!
        val app = c.applicationContext as com.hobbies.tracker.HobbiesApp
        val held = app.completions.heldItems()
        val readOnly = c.rpgStore.readOnly.value
        // Exactly what the screen does (MainActivity.BigMoments): the big moments to play now; recap rewards still waiting stay.
        val shown = c.rpgStore.takePending(held)
        val now = readAll(c)
        val stashTaken = exactHero.stash.isNotEmpty() && now.hero.stash.isEmpty()
        val expectedPending = if (readOnly) exactHero.pending else com.hobbies.tracker.rpg.RecapRewards.settle(exactHero.pending, held).keep
        val expectedHero = exactHero.copy(pending = expectedPending, stash = if (stashTaken) emptyList() else exactHero.stash)
        val expected = BackupFormat.fingerprint(exact.items, exact.logs, expectedHero, exactSettings)
        out.append("SETTLED_OK=").append(expected == now.fp).append('\n')
        out.append("SETTLED_PENDING=").append(exactHero.pending.size).append("->").append(now.hero.pending.size)
            .append(" (expected ").append(expectedPending.size).append(")\n")
        out.append("SETTLED_STASH_TAKEN=").append(stashTaken).append('\n')
        out.append("SETTLED_READ_ONLY=").append(readOnly).append('\n')
        out.append("SETTLE_SHOWN=").append(shown.size).append('\n')
        out.append("SETTLED_HERO_FIELDS=").append(TestHooks.heroFields(c)).append('\n')
        if (expected != now.fp) {
            // Diagnostics only: which part differs from the expected settled save.
            val parts = mutableListOf<String>()
            if (BackupFormat.fingerprint(exact.items, emptyList(), null, null) != BackupFormat.fingerprint(now.items, emptyList(), null, null)) parts += "items"
            if (BackupFormat.fingerprint(emptyList(), exact.logs, null, null) != BackupFormat.fingerprint(emptyList(), now.logs, null, null)) parts += "logs"
            if (BackupFormat.fingerprint(emptyList(), emptyList(), expectedHero, null) != BackupFormat.fingerprint(emptyList(), emptyList(), now.hero, null)) parts += "hero"
            if (BackupFormat.fingerprint(emptyList(), emptyList(), null, exactSettings) != BackupFormat.fingerprint(emptyList(), emptyList(), null, now.settings)) parts += "settings"
            out.append("SETTLED_DIFFERS=").append(parts.joinToString("+")).append('\n')
        }
        f.delete()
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
                com.hobbies.tracker.data.AppDatabase.MIGRATION_6_7,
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
        out.append("LEGACY_REOPEN_SAME=").append(again.first == 7 && again.second == before).append('\n')
        cleanup()
        out.append("LEGACY_CLEANED=").append(!dbFile.exists()).append('\n')
        out.append("APP_SAVE_UNTOUCHED=").append(appBefore == BackupFormat.fingerprint(AndroidSaveStores(c).readItems(), AndroidSaveStores(c).readLogs(), null, null)).append('\n')
    }
}
