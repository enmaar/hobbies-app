package com.hobbies.tracker.backup

import android.app.NotificationManager
import android.content.Context
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.TimerNudge
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.Notifier
import com.hobbies.tracker.system.Timer

/**
 * Fresh-eyes idea 5 (D984-D987), Hobbies Test only: the forgotten timer on a made-up game. KEY=value lines.
 *   plant  "Nudge test game" (end of the Steam Deck Up next) with a timer that started 5 hours ago, no "Still playing"
 *          tap yet: PLANT, NEEDS_CHECK
 *   nudge  the alarm's work now: NOTE (the timer note's title)
 *   sure   "Still playing" on the note: NOTE, NEEDS_CHECK, SURE
 *   unsure forget the tap again (as if never answered): NEEDS_CHECK
 *   state  TIMER (running or none), LAST_MINUTES (the newest timer session saved for the game)
 *   clean  stops a left timer without saving, removes the game and its logs: CLEAN_ITEMS
 */
object TimerNudgeHooks {
    private const val ID = 8_800_000_030L
    private const val H = 3_600_000L

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val repo = app.repo
        fun title(): String = app.getSystemService(NotificationManager::class.java).activeNotifications
            .firstOrNull { it.id == Notifier.ID_TIMER }?.notification?.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() ?: "none"
        // The system can show a posted note a moment later: wait up to 2 s for [want].
        suspend fun note(want: String): String {
            repeat(20) { if (title() == want) return want; kotlinx.coroutines.delay(100) }
            return title()
        }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "plant" -> {
                val all = repo.allItemsOnce().filter { it.id != ID }
                val end = (all.filter { it.moment == Moment.DECK && it.status == Status.UP_NEXT }.maxOfOrNull { it.queueOrder } ?: 0) + 1
                val game = Item(id = ID, title = "Nudge test game", type = MediaType.GAME, moment = Moment.DECK, status = Status.UP_NEXT,
                    queueOrder = end, hoursPlayed = 3.0, addedAt = System.currentTimeMillis() - 10 * 24 * H)
                repo.withProgressPaused { repo.replaceAll(all + game, repo.allLogsOnce().filter { it.itemId != ID }, repo.allOpsOnce()) }
                Timer.cancel(app)
                TimerNudge.forget(app)
                repo.prefs.setTimer(ID, System.currentTimeMillis() - 5 * H)
                line("PLANT", "ok")
                line("NEEDS_CHECK", Timer.needsCheck(app))
            }
            "nudge" -> { repo.runningTimer()?.let { Timer.nudge(app, it.start) }; line("NOTE", note("\uD83C\uDFAE Still playing Nudge test game?")) }
            "sure" -> {
                repo.runningTimer()?.let { Timer.stillPlaying(app, it.start) }
                line("NOTE", note("\uD83C\uDFAE Nudge test game"))
                line("NEEDS_CHECK", Timer.needsCheck(app))
                line("SURE", repo.runningTimer()?.let { TimerNudge.sureAt(app, it.start) != null } ?: false)
            }
            "unsure" -> { TimerNudge.forget(app); line("NEEDS_CHECK", Timer.needsCheck(app)) }
            "state" -> {
                line("TIMER", if (repo.runningTimer() != null) "running" else "none")
                line("LAST_MINUTES", repo.allLogsOnce().filter { it.itemId == ID && it.kind == "TIMER" }.maxByOrNull { it.at }?.minutes ?: "none")
            }
            "clean" -> {
                repo.runningTimer()?.let { if (it.itemId == ID) Timer.cancel(app) }
                TimerNudge.forget(app)
                val all = repo.allItemsOnce()
                val n = all.count { it.id == ID }
                if (n > 0) repo.withProgressPaused { repo.replaceAll(all.filter { it.id != ID }, repo.allLogsOnce().filter { it.itemId != ID }, repo.allOpsOnce()) }
                line("CLEAN_ITEMS", n)
            }
            else -> line("UNKNOWN", cmd)
        }
    }
}
