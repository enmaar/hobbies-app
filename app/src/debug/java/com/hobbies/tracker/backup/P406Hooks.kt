package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo

/**
 * P4-06 (D126, review round 1), Hobbies Test only: on the real Room database, a new title and a new session made after
 * this phone holds web-band rows (pulled from the isolated test server) still get phone-band numbers.
 */
object P406Hooks {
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
            else -> line("P406", "unknown step")
        }
    }
}
