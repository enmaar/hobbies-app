package com.hobbies.tracker.backup

import android.content.Context
import android.content.Intent
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.appScope
import com.hobbies.tracker.repo
import kotlinx.coroutines.launch
import com.hobbies.tracker.system.QuickActionActivity
import kotlinx.coroutines.delay

/**
 * P7-09 (save-free hardening), Hobbies Test only. KEY=value lines; never prints titles or the shortcut token. Uses one
 * made-up manga ("P709 Manga <time>") as the quick-moment pick. Commands, comma-separated, in order:
 *   reset    removes the made-up manga and puts the old quick pick back
 *   add      adds the made-up manga as the quick pick
 *   foreign  starts the shortcut screen the way another app could (a +1 for the quick moment, no token): FOREIGN_LOGS
 *   own      starts it exactly as the app's own +1 shortcut does (with this install's token): OWN_LOGS
 *   count    LOGS = the made-up manga's progress logs now (for a start from adb, a real outside caller)
 *   lock     P7-09f: posts a made-up notification and reads back its lock-screen form (LOCK_* lines)
 */
object P709Hooks {
    private const val PREFIX = "P709 Manga"
    private var oldPick: Long? = null

    /**
     * The hook's own entry (called from [TestHooks.handle] before the shared list): after the app's start-up work, runs
     * [step] and writes files/test_hook_result.txt like every other hook (an error as ERROR=…).
     */
    fun run(c: Context, arg: String) {
        val app = c.applicationContext
        app.appScope.launch {
            val out = StringBuilder()
            kotlinx.coroutines.withTimeoutOrNull(45_000) { (app as com.hobbies.tracker.HobbiesApp).startupDone.await() }
                ?: out.append((app as com.hobbies.tracker.HobbiesApp).startupStillRunning())
            runCatching { step(app, arg, out) }
                .onFailure { out.append("ERROR=").append(it.javaClass.simpleName).append(' ').append(it.message).append('\n') }
            java.io.File(app.filesDir, "test_hook_result.txt").writeText(out.toString())
        }
    }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val repo = app.repo
        suspend fun mine(): Long? = repo.allItemsOnce().firstOrNull { it.title.startsWith(PREFIX) }?.id
        suspend fun logs(): Int { val id = mine() ?: return -1; return repo.allLogsOnce().count { it.itemId == id } }
        suspend fun start(token: Boolean): Int {
            val before = logs()
            val i = Intent(app, QuickActionActivity::class.java).setAction(QuickActionActivity.ACTION_PLUS)
                .putExtra(QuickActionActivity.EXTRA_MOMENT, Moment.QUICK.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (token) i.putExtra(QuickActionActivity.EXTRA_TOKEN, QuickActionActivity.token(app))
            app.startActivity(i)
            // The shortcut screen works in the background; wait until its +1 (if any) has landed.
            repeat(20) { if (logs() != before) return logs() - before; delay(250) }
            return logs() - before
        }
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "reset" -> {
                repo.allItemsOnce().filter { it.title.startsWith(PREFIX) }.forEach { repo.delete(it.id) }
                oldPick?.let { id -> repo.get(id)?.let { repo.moveTo(it.id, Place.NOW) } }
                oldPick = null
                line("RESET", "ok")
            }
            "add" -> {
                oldPick = repo.activeNow().firstOrNull { it.moment == Moment.QUICK }?.id
                val id = repo.add("$PREFIX ${System.currentTimeMillis()}", MediaType.MANGA, Moment.QUICK)
                repo.moveTo(id, Place.NOW)
                line("ADD", if (id > 0) "ok" else "failed")
            }
            "foreign" -> line("FOREIGN_LOGS", start(token = false))
            "own" -> line("OWN_LOGS", start(token = true))
            "count" -> line("LOGS", logs())
            // P7-09f (D717): a made-up "App links" notification as Android holds it: private, with the neutral public
            // version (no made-up words in it). Removed again afterwards. LOCK_POSTED=no when notifications are off.
            "lock" -> {
                val title = "P709f made-up check"
                com.hobbies.tracker.system.Notifier.syncProblem(app, title, "P709f made-up text")
                val nm = app.getSystemService(android.app.NotificationManager::class.java)
                var sbn: android.service.notification.StatusBarNotification? = null
                for (k in 0 until 20) {
                    sbn = nm.activeNotifications.firstOrNull { it.notification.extras.getString(android.app.Notification.EXTRA_TITLE) == title }
                    if (sbn != null) break
                    delay(250)
                }
                val n = sbn?.notification
                line("LOCK_POSTED", if (n != null) "yes" else "no")
                if (n != null) {
                    line("LOCK_VIS", if (n.visibility == android.app.Notification.VISIBILITY_PRIVATE) "private" else n.visibility)
                    val pub = n.publicVersion
                    line("LOCK_PUBLIC_TITLE", pub?.extras?.getString(android.app.Notification.EXTRA_TITLE))
                    val words = listOfNotNull(pub?.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE), pub?.extras?.getCharSequence(android.app.Notification.EXTRA_TEXT)).joinToString(" ")
                    line("LOCK_PUBLIC_LEAKS", words.contains("P709f"))
                    sbn?.let { nm.cancel(it.tag, it.id) }
                }
            }
            else -> line("UNKNOWN", cmd)
        }
    }
}
