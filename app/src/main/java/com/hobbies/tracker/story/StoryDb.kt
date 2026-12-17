package com.hobbies.tracker.story

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * P5-01 (D170): `story.db`, the story canon's own database (schema v1, exported in `app/schemas/`). Phone only: never
 * synced, left out of Android's own backup and device transfer, carried only in the Hobbies backup. Everything here is
 * `internal` to the story package: other code reads the story only through the spoiler wall ([Story.visibleStory]);
 * `scripts/check-story-wall.sh` fails the build if another package names these classes.
 *
 * One row per record ([kind] + its id), holding the record's exact JSON; one meta row for the header. A write replaces
 * the canon in one transaction after [StoryRules.transitionProblem] passed on the stored canon (nothing is ever lost or
 * re-locked by a normal write); only an exact restore skips that check.
 */
@Entity(tableName = "story_records", primaryKeys = ["kind", "id"])
internal data class StoryRow(val kind: String, val id: String, val json: String)

@Entity(tableName = "story_meta")
internal data class StoryMetaRow(@PrimaryKey val key: String, val value: String)

@Dao
internal abstract class StoryDao {
    @Query("SELECT * FROM story_records ORDER BY kind, id") abstract suspend fun rows(): List<StoryRow>
    @Query("SELECT * FROM story_meta ORDER BY `key`") abstract suspend fun meta(): List<StoryMetaRow>
    @Query("DELETE FROM story_records") abstract suspend fun clearRows()
    @Query("DELETE FROM story_meta") abstract suspend fun clearMeta()
    @Insert(onConflict = OnConflictStrategy.ABORT) abstract suspend fun insertRows(r: List<StoryRow>)
    @Insert(onConflict = OnConflictStrategy.ABORT) abstract suspend fun insertMeta(r: List<StoryMetaRow>)
}

@Database(entities = [StoryRow::class, StoryMetaRow::class], version = 1, exportSchema = true)
internal abstract class StoryDatabase : RoomDatabase() {
    abstract fun dao(): StoryDao

    companion object {
        const val NAME = "story.db"
        fun build(c: Context): StoryDatabase = Room.databaseBuilder(c, StoryDatabase::class.java, NAME).build()
    }
}

/** The canon as rows and back (pure; the round trip is unit-tested). */
internal object StoryRows {
    private val json = Json { encodeDefaults = true; explicitNulls = true }
    private fun <T> rows(kind: String, list: List<T>, ser: KSerializer<T>, id: (T) -> String) = list.map { StoryRow(kind, id(it), json.encodeToString(ser, it)) }

    fun of(s: StoryState): Pair<List<StoryRow>, List<StoryMetaRow>> = (
        rows("arc", s.arcs, Arc.serializer()) { it.id } + rows("ent", s.ents, Entitlement.serializer()) { it.id } +
            rows("node", s.nodes, Node.serializer()) { it.id } + rows("fact", s.facts, Fact.serializer()) { it.id } +
            rows("choice", s.choices, Choice.serializer()) { it.id } + rows("unlock", s.unlocks, UnlockRecord.serializer()) { it.id } +
            rows("frontier", s.frontiers, Frontier.serializer()) { it.key } + rows("ticket", s.tickets, DeskTicket.serializer()) { it.job } +
            rows("mem", s.memories, StoryMemory.serializer()) { it.id }
        ) to listOf(StoryMetaRow("version", s.version.toString()), StoryMetaRow("storyFrom", s.storyFrom.toString()), StoryMetaRow("canon", s.canon.toString())) +
            // D243/D448: written only once the engine is on, so a version-2 canon without it reads the same.
            (if (s.scenesFrom > 0) listOf(StoryMetaRow("scenesFrom", s.scenesFrom.toString())) else emptyList()) +
            // D403: the same for the memory clock (story version 3).
            (if (s.memoriesFrom > 0) listOf(StoryMetaRow("memoriesFrom", s.memoriesFrom.toString())) else emptyList())

    /** A damaged row stops with a fixed code: a decoder's own message would quote the row (story text) into error texts. */
    fun read(rows: List<StoryRow>, meta: List<StoryMetaRow>): StoryState = try { readUnchecked(rows, meta) } catch (e: StoryError) { throw e } catch (e: Exception) { throw StoryError("db:unreadable") }

    /**
     * Strict per version (D448, ChatGPT closeout F01; D403): only the known metadata keys (`scenesFrom` from version 2,
     * `memoriesFrom` and `mem` rows from version 3), only
     * known row kinds, each row's key equal to its record's id, version-1 node rows without any D241 field (not even at
     * its default), and the upgraded canon must pass today's rules ([StoryRules.problem]). Fixed codes only.
     */
    private fun readUnchecked(rows: List<StoryRow>, meta: List<StoryMetaRow>): StoryState {
        if (rows.isEmpty() && meta.isEmpty()) return StoryState()
        val m = meta.associate { it.key to it.value }
        if (m.size != meta.size) throw StoryError("db:meta")
        val version = m["version"]?.toInt() ?: throw StoryError("db:meta")
        if (version !in 1..StoryState.VERSION) throw StoryError("db:version")
        // A version-1 database (P5-01) has no scenesFrom and no tickets (D448); a version-2 one (P6-01a turn 2) and a
        // version-1 one have no memories and no memory clock (D403).
        if (version == 1 && ("scenesFrom" in m || rows.any { it.kind == "ticket" })) throw StoryError("db:version")
        if (version < 3 && ("memoriesFrom" in m || rows.any { it.kind == "mem" })) throw StoryError("db:version")
        if (m.keys.any { it !in (when (version) { 1 -> META_V1; 2 -> META_V2; else -> META_V3 }) }) throw StoryError("db:meta")
        if (rows.any { it.kind !in KINDS }) throw StoryError("db:kind")
        if (version == 1 && rows.any { r -> r.kind == "node" && json.parseToJsonElement(r.json).jsonObject.keys.any { it in V1_NODE_ONLY } }) throw StoryError("db:fields")
        fun <T> list(kind: String, ser: KSerializer<T>, id: (T) -> String) = rows.filter { it.kind == kind }.map { r ->
            json.decodeFromString(ser, r.json).also { if (id(it) != r.id) throw StoryError("db:id") }
        }
        val s = StoryState(
            version = version, storyFrom = m["storyFrom"]?.toLong() ?: throw StoryError("db:meta"),
            canon = m["canon"]?.toInt() ?: throw StoryError("db:meta"),
            arcs = list("arc", Arc.serializer()) { it.id }, ents = list("ent", Entitlement.serializer()) { it.id }, nodes = list("node", Node.serializer()) { it.id },
            facts = list("fact", Fact.serializer()) { it.id }, choices = list("choice", Choice.serializer()) { it.id },
            unlocks = list("unlock", UnlockRecord.serializer()) { it.id }, frontiers = list("frontier", Frontier.serializer()) { it.key },
            scenesFrom = m["scenesFrom"]?.toLong() ?: 0L, tickets = list("ticket", DeskTicket.serializer()) { it.job },
            memoriesFrom = m["memoriesFrom"]?.toLong() ?: 0L, memories = list("mem", StoryMemory.serializer()) { it.id },
        ).sorted().let(StoryBackup::upgrade)
        StoryRules.problem(s)?.let { throw StoryError("db:invalid:$it") }
        return s
    }

    private val KINDS = setOf("arc", "ent", "node", "fact", "choice", "unlock", "frontier", "ticket", "mem")
    private val META_V1 = setOf("version", "storyFrom", "canon")
    private val META_V2 = META_V1 + "scenesFrom"
    private val META_V3 = META_V2 + "memoriesFrom"
    /** The D241 node fields P5-01 never wrote. */
    private val V1_NODE_ONLY = setOf("lang", "src", "panels")

    /** The version the stored rows were written with (0 = an empty database), without decoding them. */
    fun storedVersion(meta: List<StoryMetaRow>): Int = meta.firstOrNull { it.key == "version" }?.value?.toIntOrNull() ?: 0
}

/** Where the canon lives (Room on the phone, memory in tests). */
internal interface StoryStore {
    suspend fun read(): StoryState
    /** Normal write: refused (nothing changes) unless [StoryRules.transitionProblem] passes against the stored canon. */
    suspend fun write(new: StoryState)
    /** Exact restore: replaces the canon as it is (validated by [StoryRules.problem] only). */
    suspend fun replaceForRestore(s: StoryState)
    /** D448/D403: the story version the stored rows were written with (0 = empty); 1 or 2 = an older database not yet rewritten. */
    suspend fun storedVersion(): Int
    /**
     * P6-04a review (info): after a forget, move the write-ahead log into the database file and empty it, so the deleted
     * memory's text doesn't linger in the log file. Best effort (nothing to do for a store in memory).
     */
    suspend fun scrub() {}
}

internal class RoomStoryStore(private val db: StoryDatabase) : StoryStore {
    private val dao = db.dao()
    override suspend fun read(): StoryState = StoryRows.read(dao.rows(), dao.meta())
    override suspend fun storedVersion(): Int = StoryRows.storedVersion(dao.meta())
    override suspend fun write(new: StoryState) = db.withTransaction {
        val old = read()
        StoryRules.transitionProblem(old, new.sorted())?.let { throw StoryError("write:$it") }
        put(new)
    }
    override suspend fun replaceForRestore(s: StoryState) = db.withTransaction {
        StoryRules.problem(s.sorted())?.let { throw StoryError("restore:$it") }
        put(s)
    }
    /**
     * Hobbies Test only (device check of D448): writes [s] exactly as P5-01 did (story version 1: no D241 node fields, no
     * scene clock, no tickets), into an empty database. Never used by the real app.
     */
    suspend fun putV1ForTest(s: StoryState) = db.withTransaction {
        if (dao.meta().isNotEmpty() || s.scenesFrom != 0L || s.tickets.isNotEmpty() || s.memoriesFrom != 0L || s.memories.isNotEmpty()) throw StoryError("seed:refused")
        val (rows, meta) = StoryRows.of(s.copy(version = 1).sorted())
        val strip = Json { encodeDefaults = true; explicitNulls = true }
        dao.insertRows(rows.map { r ->
            if (r.kind != "node") r else r.copy(json = kotlinx.serialization.json.JsonObject(strip.parseToJsonElement(r.json).let { it as kotlinx.serialization.json.JsonObject }.filterKeys { it !in setOf("lang", "src", "panels") }).toString())
        })
        dao.insertMeta(meta)
    }

    /**
     * Hobbies Test only (device check of D403): writes [s] exactly as P6-01a turn 2 did (story version 2: no memory clock,
     * no memories), into an empty database. Never used by the real app.
     */
    suspend fun putV2ForTest(s: StoryState) = db.withTransaction {
        if (dao.meta().isNotEmpty() || s.memoriesFrom != 0L || s.memories.isNotEmpty()) throw StoryError("seed:refused")
        val (rows, meta) = StoryRows.of(s.copy(version = 2).sorted())
        dao.insertRows(rows); dao.insertMeta(meta)
    }

    /** Hobbies Test only (D403 device check): closes the database before its file is replaced. */
    fun close() = db.close()

    override suspend fun scrub() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        // TRUNCATE also resets the log file to zero bytes; a reader holding it open only makes the checkpoint partial.
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        Unit
    }

    private suspend fun put(s: StoryState) {
        // P6-04a review (info): deleted rows (a forgotten memory) are overwritten with zeros, not left in free pages. Set on
        // the connection this write transaction holds (the one that writes); harmless where the platform already does it.
        db.openHelper.writableDatabase.query("PRAGMA secure_delete = 1").use { it.moveToFirst() }
        dao.clearRows(); dao.clearMeta()
        if (s.isEmpty) return
        val (rows, meta) = StoryRows.of(s.sorted())
        dao.insertRows(rows); dao.insertMeta(meta)
    }
}
