package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore

/**
 * P4-06 (D126, review round 1), Hobbies Test only: on the real Room database, a new title and a new session made after
 * this phone holds web-band rows (pulled from the isolated test server) still get phone-band numbers.
 */
object P406Hooks {
    /** Test-only access to the app's database (no raw SQL entry point in the app itself). */
    private fun dbOf(app: Context): com.hobbies.tracker.data.AppDatabase =
        com.hobbies.tracker.data.Repository::class.java.getDeclaredField("db").apply { isAccessible = true }.get(app.repo) as com.hobbies.tracker.data.AppDatabase

    /** The phone's own number floor of [table], or null when it has none. */
    private fun floor(app: Context, table: String): Long? = dbOf(app).openHelper.writableDatabase
        .query("SELECT seq FROM sqlite_sequence WHERE name = ?", arrayOf<Any>(com.hobbies.tracker.data.PHONE_FLOOR_PREFIX + table))
        .use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }

    suspend fun step(app: Context, step: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        when (step) {
            "newids" -> {
                val repo = app.repo
                val web = repo.allItemsOnce().count { it.id >= Ids.PHONE_END } + repo.allLogsOnce().count { it.id >= Ids.PHONE_END }
                line("WEB_ROWS_HERE", web)
                val item = repo.add("P4-06 number check", MediaType.MANGA, Moment.QUICK, someday = true)
                line("NEW_ITEM", item)
                line("NEW_ITEM_BAND", Ids.band(item)?.name)
                val active = repo.activeNow().minByOrNull { it.id }
                val before = repo.allLogsOnce().map { it.id }.toSet()
                if (active != null) repo.addProgress(active.id, 1.0)
                val log = repo.allLogsOnce().map { it.id }.firstOrNull { it !in before }
                line("NEW_LOG", log)
                line("NEW_LOG_BAND", log?.let { Ids.band(it)?.name })
            }
            "upgrade_seed" -> {
                // Round 2: a phone updated from a build before P4-06 that pulled a web row: its SQLite sequence is past
                // 10^14 and it has no floor of its own. A title number it used and deleted must not come back.
                val repo = app.repo
                val gone = repo.add("P4-06 deleted title", MediaType.MANGA, Moment.QUICK, someday = true)
                repo.delete(gone)
                // Test-only access to the app's database (no raw SQL entry point in the app itself).
                val db = com.hobbies.tracker.data.Repository::class.java.getDeclaredField("db").apply { isAccessible = true }.get(repo) as com.hobbies.tracker.data.AppDatabase
                val w = db.openHelper.writableDatabase
                w.execSQL("UPDATE sqlite_sequence SET seq = ? WHERE name = 'items'", arrayOf<Any>(Ids.PHONE_END + 5))
                w.execSQL("DELETE FROM sqlite_sequence WHERE name = ?", arrayOf<Any>(com.hobbies.tracker.data.PHONE_FLOOR_PREFIX + "items"))
                val next = repo.add("P4-06 after the update", MediaType.MANGA, Moment.QUICK, someday = true)
                line("DELETED", gone)
                line("NEXT", next)
                line("NEXT_ABOVE_DELETED", next > gone)
                line("NEXT_BAND", Ids.band(next)?.name)
            }
            "cold_prep" -> {
                // Closeout (correction 2), part 1: a phone just updated from a build before P4-06. Its title sequence went
                // past 10^14 (it pulled a web row), it has no floors of its own yet, and its saved sync state knows phone
                // numbers online above everything in its tables (used elsewhere and deleted). The app is then stopped.
                val db = dbOf(app)
                val w = db.openHelper.writableDatabase
                val repo = app.repo
                val seenItem = (repo.allItemsOnce().map { it.id }.filter { it < Ids.PHONE_END }.maxOrNull() ?: 0L) + 777
                val seenLog = (repo.allLogsOnce().map { it.id }.filter { it < Ids.PHONE_END }.maxOrNull() ?: 0L) + 555
                val file = java.io.File(app.filesDir, "cloud_sync_state.json")
                val store = com.hobbies.tracker.cloud.FileStateStore(file)
                val st = store.load()
                // Known online, never sent from here (no base, no fingerprint): nothing is sent for these keys.
                store.save(st.copy(revs = st.revs + ("item:$seenItem" to 1L) + ("log:$seenLog" to 1L)))
                w.execSQL("UPDATE sqlite_sequence SET seq = ? WHERE name = 'items'", arrayOf<Any>(Ids.PHONE_END + 5))
                w.execSQL("DELETE FROM sqlite_sequence WHERE name IN (?, ?)", arrayOf<Any>(com.hobbies.tracker.data.PHONE_FLOOR_PREFIX + "items", com.hobbies.tracker.data.PHONE_FLOOR_PREFIX + "logs"))
                line("SEEN_ITEM", seenItem)
                line("SEEN_LOG", seenLog)
                line("FLOORS_LEFT", floor(app, "items") ?: floor(app, "logs") ?: "none")
            }
            "cold_insert" -> {
                // Part 2, right after a cold start (this step skips the start-up wait): the very first new title and
                // session set the floor up themselves and never reuse a number the sync state knows online.
                val repo = app.repo
                val itemFloorBefore = floor(app, "items")
                val logFloorBefore = floor(app, "logs")
                val item = repo.add("P4-06 cold start", MediaType.MANGA, Moment.QUICK, someday = true)
                val active = repo.activeNow().minByOrNull { it.id }
                val before = repo.allLogsOnce().map { it.id }.toSet()
                if (active != null) repo.addProgress(active.id, 1.0)
                val log = repo.allLogsOnce().map { it.id }.firstOrNull { it !in before }
                val st = com.hobbies.tracker.cloud.SyncEngine.seenFloors(runCatching { java.io.File(app.filesDir, "cloud_sync_state.json").readText() }.getOrNull())
                line("ITEM_FLOOR_BEFORE", itemFloorBefore ?: "none")
                line("LOG_FLOOR_BEFORE", logFloorBefore ?: "none")
                line("NEW_ITEM", item)
                line("NEW_ITEM_ABOVE_SEEN", item > (st?.first ?: Long.MAX_VALUE))
                line("NEW_ITEM_BAND", Ids.band(item)?.name)
                line("NEW_LOG", log)
                line("NEW_LOG_ABOVE_SEEN", log != null && log > (st?.second ?: Long.MAX_VALUE))
                line("NEW_LOG_BAND", log?.let { Ids.band(it)?.name })
                line("ITEM_FLOOR_AFTER_IS_NEW", floor(app, "items") == item)
            }
            "claimfloors" -> {
                // P4 safety closeout (DEFERRED "P4-06 extra check"): like a fresh install, the phone has no number floors;
                // a restore of the current save must set them at once past every title/session number the hero was paid for.
                val data = Backups.build(app)
                val (ci, cl) = Ids.claimedFloors(app.rpgStore.state.value.claimed)
                dbOf(app).openHelper.writableDatabase.execSQL("DELETE FROM sqlite_sequence WHERE name IN (?, ?)",
                    arrayOf<Any>(com.hobbies.tracker.data.PHONE_FLOOR_PREFIX + "items", com.hobbies.tracker.data.PHONE_FLOOR_PREFIX + "logs"))
                line("FLOORS_CLEARED", floor(app, "items") == null && floor(app, "logs") == null)
                line("CLAIM_KINDS", "${ci > 0}/${cl > 0}")
                line("CF_RESTORE", Backups.restore(app, data).javaClass.simpleName)
                line("CF_ITEMS_OK", ci == 0L || (floor(app, "items") ?: -1L) >= ci)
                line("CF_LOGS_OK", cl == 0L || (floor(app, "logs") ?: -1L) >= cl)
                // Without this closeout a restore never set a floor (they were only set up by the next new number).
                line("CF_SET_AT_RESTORE", (ci == 0L || floor(app, "items") != null) && (cl == 0L || floor(app, "logs") != null) && (ci > 0 || cl > 0))
            }
            else -> line("P406", "unknown step")
        }
    }
}
