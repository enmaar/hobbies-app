package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.QuietTitles
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo

/**
 * Fresh-eyes idea 8 (D980-D983), Hobbies Test only: "Still into it?" on made-up titles. KEY=value lines.
 *   plant  noon clock (quiet hours off), "Quiet test manga" becomes the Quick pick with no progress for 30 days (the old
 *          pick steps to the head of Up next) and "Quiet test next" heads Up next; the memory says every other pick was
 *          just seen, so only the made-up one is asked about: PLANT, ASK (the pure check's answer)
 *   state  PICK (Quick pick title), OLD (the made-up pick's status), OLD_LAST (it is the end of Up next), CHAPTER (kept)
 *   clean  removes both made-up titles, gives the Quick pick back, memory "all seen now, asked today", the question
 *          off again for the other sections (marker), real clock: CLEAN_ITEMS
 * The smoke run keeps the question off everywhere else with the no_backup/quiet-titles-off marker (smoke.sh); plant lifts it.
 */
object QuietHooks {
    private const val OLD = 8_800_000_020L
    private const val NEXT = 8_800_000_021L
    private const val DAY = 86_400_000L
    private var oldPick: Long? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val repo = app.repo
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "plant" -> {
                com.hobbies.tracker.system.QuietHours.clockForTest = java.time.LocalTime.NOON
                QuietTitles.muteForTest(app, false)
                val now = System.currentTimeMillis()
                var all = repo.allItemsOnce().filter { it.id != OLD && it.id != NEXT }
                all.firstOrNull { it.moment == Moment.QUICK && it.status == Status.ACTIVE }?.let { if (oldPick == null) oldPick = it.id }
                val head = (all.filter { it.moment == Moment.QUICK && it.status == Status.UP_NEXT }.minOfOrNull { it.queueOrder } ?: 2) - 2
                all = all.map { if (it.moment == Moment.QUICK && it.status == Status.ACTIVE) it.copy(status = Status.UP_NEXT, queueOrder = head + 1) else it }
                val old = Item(id = OLD, title = "Quiet test manga", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE,
                    chapter = 12, totalChapters = 100, addedAt = now - 40 * DAY, startedAt = now - 40 * DAY, lastActivityAt = now - 30 * DAY)
                val next = Item(id = NEXT, title = "Quiet test next", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.UP_NEXT,
                    queueOrder = head, addedAt = now - DAY)
                val items = all + old + next
                repo.withProgressPaused { repo.replaceAll(items, repo.allLogsOnce().filter { it.itemId != OLD && it.itemId != NEXT }, repo.allOpsOnce()) }
                val seen = items.filter { it.status == Status.ACTIVE }.associate { it.id to (if (it.id == OLD) now - 30 * DAY else now) }
                val mem = QuietTitles.Memory(v = 1, seen = seen)
                QuietTitles.writeForTest(app, mem)
                QuietTitles.lastCheckForTest = "none"
                line("PLANT", "ok")
                line("ASK", QuietTitles.check(mem, repo.allItemsOnce(), repo.offMoments(), now).second?.item?.title ?: "none")
            }
            "state" -> {
                val all = repo.allItemsOnce()
                line("PICK", all.firstOrNull { it.moment == Moment.QUICK && it.status == Status.ACTIVE }?.title ?: "none")
                val o = all.firstOrNull { it.id == OLD }
                line("OLD", o?.status ?: "gone")
                val q = all.filter { it.moment == Moment.QUICK && it.status == Status.UP_NEXT }
                line("OLD_LAST", if (o != null && q.maxByOrNull { it.queueOrder }?.id == OLD) "yes" else "no")
                line("CHAPTER", o?.chapter)
                line("LAST_CHECK", QuietTitles.lastCheckForTest)
                line("DRIVING", com.hobbies.tracker.ui.fx.Motion.driving(repo.prefs.get()))
            }
            "clean" -> {
                val all = repo.allItemsOnce()
                val ids = setOf(OLD, NEXT)
                val n = all.count { it.id in ids }
                if (n > 0) repo.withProgressPaused { repo.replaceAll(all.filter { it.id !in ids }, repo.allLogsOnce().filter { it.itemId !in ids }, repo.allOpsOnce()) }
                val back = oldPick?.let { repo.get(it) }
                    ?: repo.allItemsOnce().takeIf { l -> l.none { it.moment == Moment.QUICK && it.status == Status.ACTIVE } }
                        ?.filter { it.moment == Moment.QUICK && it.status == Status.UP_NEXT }?.minByOrNull { it.queueOrder }
                back?.let { repo.moveTo(it.id, com.hobbies.tracker.data.Place.NOW) }
                oldPick = null
                // Review A2: the next sections find a quiet memory ("every pick just seen, asked today") and the marker back.
                val now = System.currentTimeMillis()
                QuietTitles.writeForTest(app, QuietTitles.Memory(v = 1, seen = repo.allItemsOnce().filter { it.status == Status.ACTIVE }.associate { it.id to now },
                    day = QuietTitles.today(now, java.time.ZoneId.systemDefault())))
                QuietTitles.muteForTest(app, true)
                com.hobbies.tracker.system.QuietHours.clockForTest = null
                line("CLEAN_ITEMS", n)
            }
            else -> line("UNKNOWN", cmd)
        }
    }
}
