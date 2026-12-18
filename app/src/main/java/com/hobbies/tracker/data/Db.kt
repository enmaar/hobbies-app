package com.hobbies.tracker.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface ItemDao {
    @Query("SELECT * FROM items ORDER BY moment, status, queueOrder, addedAt")
    fun all(): Flow<List<Item>>

    @Query("SELECT * FROM items")
    suspend fun allOnce(): List<Item>

    @Query("SELECT * FROM items WHERE id = :id")
    fun byId(id: Long): Flow<Item?>

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun get(id: Long): Item?

    @Query("SELECT * FROM items WHERE status = 'ACTIVE'")
    fun active(): Flow<List<Item>>

    @Query("SELECT * FROM items WHERE status = 'ACTIVE'")
    suspend fun activeOnce(): List<Item>

    @Query("SELECT * FROM items WHERE moment = :moment AND status = :status ORDER BY queueOrder, addedAt")
    suspend fun byMomentStatus(moment: Moment, status: Status): List<Item>

    @Insert suspend fun insert(item: Item): Long
    @Insert suspend fun insertAll(items: List<Item>)
    @Update suspend fun update(item: Item)
    @Upsert suspend fun upsert(item: Item)
    @Delete suspend fun delete(item: Item)
    @Query("DELETE FROM items") suspend fun clear()
}

@Dao
interface LogDao {
    @Query("SELECT * FROM logs ORDER BY at DESC")
    fun all(): Flow<List<LogEntry>>

    @Query("SELECT * FROM logs ORDER BY at DESC")
    suspend fun allOnce(): List<LogEntry>

    /** P7-09d (PERF-9): one title's logs, newest first (uses the itemId index; no schema change). */
    @Query("SELECT * FROM logs WHERE itemId = :itemId ORDER BY at DESC")
    fun forItem(itemId: Long): Flow<List<LogEntry>>

    @Insert suspend fun insert(log: LogEntry): Long
    @Insert suspend fun insertAll(logs: List<LogEntry>)
    @Upsert suspend fun upsert(log: LogEntry)
    @Query("DELETE FROM logs WHERE itemId = :itemId") suspend fun deleteForItem(itemId: Long)
    @Query("SELECT * FROM logs WHERE itemId = :itemId ORDER BY at") suspend fun forItemOnce(itemId: Long): List<LogEntry>
    @Query("DELETE FROM logs WHERE id = :id") suspend fun deleteById(id: Long)
    @Query("SELECT COUNT(*) FROM logs WHERE id = :id") suspend fun count(id: Long): Int
    @Query("DELETE FROM logs") suspend fun clear()
    @Query("SELECT * FROM logs WHERE id = :id") suspend fun get(id: Long): LogEntry?
    @Query("SELECT * FROM logs WHERE opId = :opId") suspend fun byOp(opId: String): LogEntry?
}

/** B04b: applied operations (kept for the life of the save) and the outbox (until the online profile confirms). */
@Dao
interface OpDao {
    @Query("SELECT * FROM operations WHERE opId = :opId") suspend fun get(opId: String): OpRecord?
    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE) suspend fun insert(r: OpRecord): Long
    @Query("SELECT * FROM operations") suspend fun all(): List<OpRecord>
    /** B21 closeout F01: the replay operations whose title reset was saved (no schema change: the existing table). */
    @Query("SELECT opId FROM operations WHERE hash = 'REPLAY'") suspend fun replayOps(): List<String>
    @Query("DELETE FROM operations") suspend fun clear()
    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE) suspend fun insertAll(r: List<OpRecord>)

    @Insert suspend fun enqueue(e: OutboxEntry): Long
    @Query("SELECT * FROM outbox ORDER BY seq") suspend fun outbox(): List<OutboxEntry>
    @Query("SELECT COUNT(*) FROM outbox") fun outboxCount(): Flow<Int>
    @Query("SELECT COUNT(*) FROM outbox") suspend fun outboxCountOnce(): Int
    @Query("DELETE FROM outbox WHERE seq = :seq") suspend fun done(seq: Long)
    @Query("DELETE FROM outbox WHERE kind = 'PLUS' AND logId = :logId") suspend fun cancelPlus(logId: Long): Int
    @Query("DELETE FROM outbox") suspend fun clearOutbox()
    /** Closeout §3: puts unsent operations back exactly (same order numbers) after a failed or interrupted restore. */
    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE) suspend fun putBack(e: List<OutboxEntry>)
    @Query("DELETE FROM outbox WHERE itemId = :itemId") suspend fun clearOutboxFor(itemId: Long)
}

@Database(entities = [Item::class, LogEntry::class, OpRecord::class, OutboxEntry::class], version = 8, exportSchema = true)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    /** The rows themselves; use [items] (P4-05 closeout round 2: title updates pass through [ItemWrites]). */
    abstract fun itemRows(): ItemDao
    @Volatile private var itemsWrapped: ItemDao? = null
    fun items(): ItemDao = itemsWrapped ?: ItemWrites.wrap(itemRows()).also { itemsWrapped = it }
    abstract fun logs(): LogDao
    abstract fun ops(): OpDao

    companion object {
        fun build(context: Context): AppDatabase {
            // P7-08 (D720, rule: a backup before every migration): a raw copy of the database files before Room upgrades them.
            DbMigrationCopy.beforeOpen(context.getDatabasePath("hobbies.db"), java.io.File(context.noBackupFilesDir, DbMigrationCopy.DIR), 8) { e -> runCatching { com.hobbies.tracker.system.CrashLog.error(context, "pre-migration copy", e) } }
            return Room.databaseBuilder(context, AppDatabase::class.java, "hobbies.db")
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        Prefill.items().forEach { db.insert("items", android.database.sqlite.SQLiteDatabase.CONFLICT_NONE, Prefill.toValues(it)) }
                    }
                })
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                .build()
        }

        /**
         * P7-08 (D351/D720): two new optional columns (the history-import marker on a title). Every existing title, log and
         * id stays as it is; no title gets a value. A raw copy of the database files is kept first ([DbMigrationCopy]).
         */
        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN importId TEXT")
                db.execSQL("ALTER TABLE items ADD COLUMN importBase TEXT")
            }
        }

        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN rating INTEGER")
                db.execSQL("ALTER TABLE items ADD COLUMN note TEXT")
                db.execSQL("ALTER TABLE items ADD COLUMN linkSource TEXT")
                db.execSQL("ALTER TABLE items ADD COLUMN linkId TEXT")
                db.execSQL("ALTER TABLE items ADD COLUMN achievementPct INTEGER")
            }
        }

        /** B04b: adds columns and tables only; every existing title, log and id stays as it is. */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN extra TEXT")
                db.execSQL("ALTER TABLE logs ADD COLUMN opId TEXT")
                db.execSQL("ALTER TABLE logs ADD COLUMN extra TEXT")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_logs_opId` ON `logs` (`opId`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `operations` (`opId` TEXT NOT NULL, `hash` TEXT NOT NULL, `itemId` INTEGER NOT NULL, `logId` INTEGER, `at` INTEGER NOT NULL, PRIMARY KEY(`opId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `outbox` (`seq` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `opId` TEXT NOT NULL, `hash` TEXT NOT NULL, `kind` TEXT NOT NULL, `itemId` INTEGER NOT NULL, `logId` INTEGER, `param` TEXT NOT NULL, `at` INTEGER NOT NULL)")
            }
        }

        /** B17: one new optional column (the favourite quote); every existing title, log and id stays as it is. */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN quote TEXT")
            }
        }

        /**
         * B18: two new optional columns (Someday / abandoned shelf, favourite). Every existing title keeps its status, id
         * and history; old ON_HOLD titles read as "Paused" (shelf null).
         */
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN shelf TEXT")
                db.execSQL("ALTER TABLE items ADD COLUMN favorite INTEGER")
            }
        }

        /**
         * B20 (D63): one new optional column, the length estimate (JSON text). Every existing title, log and id stays as
         * it is; no title gets a value (unknown stays unknown until it is looked up or typed).
         */
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN length TEXT")
            }
        }

        /**
         * B22 (D74/D77): one new optional column, the title's tags (comma-separated text). Every existing title, log and
         * id stays as it is; no title gets a value.
         */
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN tags TEXT")
            }
        }
    }
}

/** The picks the user is currently on, so the app is useful from the first launch. */
object Prefill {
    fun items(): List<Item> {
        val now = System.currentTimeMillis()
        return listOf(
            Item(title = "Dungeon Crawler Carl", type = MediaType.AUDIOBOOK, moment = Moment.CAR, status = Status.ACTIVE, chapter = 1, creator = "Matt Dinniman", startedAt = now),
            Item(title = "Hajime no Ippo", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 1, startedAt = now),
            Item(title = "Final Fantasy Resonance", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, startedAt = now),
            Item(title = "Grand Theft Auto VI", type = MediaType.GAME, moment = Moment.BIG_SCREEN, status = Status.ACTIVE, startedAt = now),
            Item(title = "The Boys", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 5, episode = 1, startedAt = now),
        )
    }

    fun toValues(i: Item) = android.content.ContentValues().apply {
        put("title", i.title); put("type", i.type.name); put("moment", i.moment.name)
        put("status", i.status.name); put("queueOrder", i.queueOrder)
        putNull("coverUrl"); putNull("bannerUrl"); putNull("description")
        put("creator", i.creator); putNull("year"); putNull("source"); putNull("externalId")
        put("chapter", i.chapter); putNull("totalChapters"); putNull("minutesLeft"); putNull("totalMinutes")
        put("hoursPlayed", i.hoursPlayed); put("percent", i.percent)
        put("season", i.season); put("episode", i.episode); putNull("seasonEpisodes"); putNull("episodeMinutes")
        put("addedAt", i.addedAt); put("startedAt", i.startedAt); putNull("finishedAt"); putNull("lastActivityAt")
    }
}
