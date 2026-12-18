package com.hobbies.tracker.legacy

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.hobbies.tracker.data.AppDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/**
 * P4-02 (AM-06 check 1, AM-07): the JVM half of the direct Room v2 -> v8 proof (v7 until P7-08). The emulator half (test_legacy_room in
 * scripts/smoke.sh) runs the real migrations on Android's SQLite and lets Room validate the v8 schema; here:
 * the chain 2 -> 8 is complete, every step only ADDS (no drop, delete, update or rename can lose a record), the columns
 * it adds are exactly the v8 schema minus the v2 schema, and the synthetic fixture is built from the exported v2 schema.
 */
class LegacyRoomStaticTest {
    private val root = FixtureManifest.root()
    private fun schema(v: Int): JsonObject =
        Json.parseToJsonElement(File(root, "app/schemas/com.hobbies.tracker.data.AppDatabase/$v.json").readText()).jsonObject["database"]!!.jsonObject
    private fun columns(s: JsonObject): Map<String, List<Pair<String, Boolean>>> = s["entities"]!!.jsonArray.associate { e ->
        e.jsonObject["tableName"]!!.jsonPrimitive.content to e.jsonObject["fields"]!!.jsonArray.map {
            it.jsonObject["columnName"]!!.jsonPrimitive.content to (it.jsonObject["notNull"]?.jsonPrimitive?.content == "true")
        }
    }

    /** The SQL a migration runs, captured without a database. */
    private fun sqlOf(m: Migration): List<String> {
        val seen = mutableListOf<String>()
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, method, args ->
            if (method.name == "execSQL") { seen += args!![0] as String; null } else throw AssertionError("a migration may only run plain SQL, called ${method.name}")
        } as SupportSQLiteDatabase
        m.migrate(db)
        return seen
    }

    private val steps = listOf(AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7, AppDatabase.MIGRATION_7_8)

    @Test fun theChainFromProductionV2ToV8IsComplete_andEverySchemaIsExported() {
        assertEquals((2..7).map { it to it + 1 }, steps.map { it.startVersion to it.endVersion })
        for (v in 2..8) assertEquals(v, schema(v)["version"]!!.jsonPrimitive.content.toInt())
        // The app's database is version 8 (P7-08: import marks; the last exported schema).
        assertTrue(File(root, "app/src/main/java/com/hobbies/tracker/data/Db.kt").readText().contains("version = 8, exportSchema = true"))
        assertTrue(!File(root, "app/schemas/com.hobbies.tracker.data.AppDatabase/9.json").exists())
    }

    @Test fun everyStepOnlyAdds_andTheAddedColumnsAreExactlyV8MinusV2() {
        val allowed = Regex("""^\s*(ALTER TABLE \w+ ADD COLUMN \w+ \w+|CREATE (UNIQUE )?INDEX IF NOT EXISTS .+|CREATE TABLE IF NOT EXISTS .+)$""", RegexOption.IGNORE_CASE)
        val forbidden = Regex("""\b(DROP|DELETE|UPDATE|RENAME|REPLACE|INSERT)\b""", RegexOption.IGNORE_CASE)
        val added = mutableMapOf<String, MutableList<String>>()
        val createdTables = mutableListOf<String>()
        for (m in steps) for (sql in sqlOf(m)) {
            assertTrue("not an additive statement: $sql", allowed.matches(sql))
            assertTrue("a statement that could lose data: $sql", !forbidden.containsMatchIn(sql.replace("NOT NULL", "")))
            Regex("""ALTER TABLE (\w+) ADD COLUMN (\w+)""", RegexOption.IGNORE_CASE).find(sql)?.let { added.getOrPut(it.groupValues[1]) { mutableListOf() } += it.groupValues[2] }
            Regex("""CREATE TABLE IF NOT EXISTS `?(\w+)`?""", RegexOption.IGNORE_CASE).find(sql)?.let { createdTables += it.groupValues[1] }
        }
        val v2 = columns(schema(2)); val v7 = columns(schema(8))
        for ((table, cols) in v2) {
            val v7names = v7.getValue(table).map { it.first }
            // Every v2 column is still there, in the same place, with the same NOT NULL rule.
            assertEquals(table, cols, v7.getValue(table).take(cols.size))
            assertEquals("$table: added columns", v7names.drop(cols.size), added[table].orEmpty())
            // New columns are optional (existing rows get NULL, never an invented value).
            assertTrue(table, v7.getValue(table).drop(cols.size).none { it.second })
        }
        assertEquals(v7.keys - v2.keys, createdTables.toSet())
    }

    @Test fun theSyntheticV2FixtureIsTheExportedProductionSchema() {
        val f = Json.parseToJsonElement(File(root, "test-fixtures/p4-02/room-v2-legacy.json").readText()).jsonObject
        val s = schema(2)
        val create = mutableListOf<String>()
        s["entities"]!!.jsonArray.forEach { e ->
            val t = e.jsonObject["tableName"]!!.jsonPrimitive.content
            create += e.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", t)
            e.jsonObject["indices"]?.jsonArray?.forEach { create += it.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", t) }
        }
        create += s["setupQueries"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(create, f["create"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(s["identityHash"]!!.jsonPrimitive.content, f["identityHash"]!!.jsonPrimitive.content)
        val v2 = columns(s)
        for (table in listOf("items", "logs")) {
            val rows = f[table]!!.jsonArray
            assertTrue(rows.isNotEmpty())
            rows.forEach { assertEquals(table, v2.getValue(table).map { c -> c.first }.toSet(), it.jsonObject.keys) }
        }
        // Relationships worth proving: several logs per title, and one log whose title was deleted (allowed in v2).
        val ids = f["items"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet()
        val links = f["logs"]!!.jsonArray.map { it.jsonObject["itemId"]!!.jsonPrimitive.content }
        assertTrue(links.groupingBy { it }.eachCount().values.any { it > 1 })
        assertEquals(1, links.count { it !in ids })
        // Synthetic only, and pinned.
        assertTrue(f["about"]!!.jsonPrimitive.content.startsWith("SYNTHETIC"))
        assertEquals(FixtureManifest.expected()["test-fixtures/p4-02/room-v2-legacy.json"], FixtureManifest.actual()["test-fixtures/p4-02/room-v2-legacy.json"])
    }
}
