package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.StartFirst
import com.hobbies.tracker.data.StartFirstStore
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo

/**
 * D970 (Hobbies Test only): notes a trip away for the Quick pick as Home's big "Read in Mihon" button would, without
 * opening Mihon (not installed on the emulator), so the run can check what happens on the way back. KEY=value lines.
 *   away    the Quick pick was left 5 minutes ago at its current progress (coming back asks "How far?"): ITEM, MARK
 *   moved   the same, but noted at other progress, as if Trakt/AniList moved it meanwhile ("Already counted"): ITEM
 *   state   the Quick pick's chapter and whether a trip is still noted: CHAPTER, PENDING
 *   clear   forgets any noted trip: PENDING
 */
object StartFirstHooks {
    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val pick = app.repo.allItemsOnce().firstOrNull { it.moment == Moment.QUICK && it.status == Status.ACTIVE }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "away", "moved" -> {
                if (pick == null) { line("ITEM", "none"); continue }
                val mark = if (cmd == "away") StartFirst.mark(pick) else "Chapter -1"
                StartFirstStore.put(app, StartFirst.Away(pick.id, System.currentTimeMillis() - 5 * 60_000L, mark))
                line("ITEM", pick.id); line("MARK", mark)
            }
            "state" -> { line("CHAPTER", pick?.chapter ?: "none"); line("PENDING", StartFirstStore.pending(app)) }
            "clear" -> { StartFirstStore.take(app); line("PENDING", StartFirstStore.pending(app)) }
            else -> line("UNKNOWN", cmd)
        }
    }
}
