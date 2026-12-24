package com.hobbies.tracker.system

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.hobbies.tracker.MainActivity
import com.hobbies.tracker.R
import com.hobbies.tracker.data.Achievement
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress

object Notifier {
    // "car" was a heads-up channel; replaced by a silent one so nothing asks for a tap while driving.
    private const val CH_CAR_OLD = "car"
    const val CH_CAR = "car_quiet"
    const val CH_DRIVE_END = "drive_end"
    const val CH_BEDTIME = "bedtime"
    const val CH_TIMER = "timer"
    const val CH_ACH = "achievements"
    const val CH_SYNC = "sync"
    /** B25 (D87): the one daily digest of new episodes, chapters and wishlist games. */
    const val CH_RELEASES = "releases"
    /** P4-15b (D166): reminders the owner switched on (prayer). A neutral name: it never says what the reminder is for. */
    const val CH_PERSONAL = "personal"
    /** P7-02 (D274 A): the one gentle nudge a day for a ritual the owner made. Silent; never at night or while driving. */
    const val CH_RITUALS = "rituals"

    const val ID_CAR = 10
    const val ID_BEDTIME = 11
    const val ID_TIMER = 12
    const val ID_DRIVE_END = 13
    const val ID_GOODNIGHT = 14
    const val ID_SYNC = 15
    const val ID_WEEKLY = 1900
    const val ID_RELEASES = 1950
    const val ID_PERSONAL = 1960
    const val ID_RITUAL = 1970

    fun createChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_CAR, "Car time", NotificationManager.IMPORTANCE_LOW).apply { description = "Silent note when your car connects" },
                NotificationChannel(CH_DRIVE_END, "After a drive", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Save your listening time after the car disconnects" },
                NotificationChannel(CH_BEDTIME, "Bedtime reminder", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CH_TIMER, "Session timer", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CH_ACH, "Achievements & milestones", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel(CH_SYNC, "App links", NotificationManager.IMPORTANCE_LOW).apply { description = "When a link to Steam, PlayStation, Trakt or AniList needs attention" },
                NotificationChannel(CH_PERSONAL, "Personal reminders", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Reminders you switched on yourself"; lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET },
                NotificationChannel(CH_RELEASES, "New releases", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "At most once a day: new episodes, chapters and wishlist games (never at night or while driving)" },
                NotificationChannel(CH_RITUALS, "Rituals you made", NotificationManager.IMPORTANCE_LOW).apply { description = "At most one silent nudge a day, only for rituals you made yourself (never at night, at bedtime or while driving)"; setSound(null, null); enableVibration(false) },
            )
        )
        nm.deleteNotificationChannel(CH_CAR_OLD)
    }

    fun canPost(c: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun post(c: Context, id: Int, n: android.app.Notification) {
        if (!canPost(c)) return
        try { NotificationManagerCompat.from(c).notify(id, lockSafe(c, n)) } catch (_: SecurityException) {}
    }

    /**
     * P7-09f (PRIV-7, D717, owner card 2026-12-18 "Follow phone setting"): every hobby notification is marked private
     * and carries a neutral public version, so a phone set to hide sensitive content on the lock screen shows only
     * "Hobbies" (no title, progress or buttons); a phone set to show everything still shows it all. A notification that
     * already has its own rule (the secret personal reminder) is left exactly as it is.
     */
    internal fun lockSafe(c: Context, n: android.app.Notification): android.app.Notification {
        if (!LockScreen.needsPublicVersion(n.visibility, n.publicVersion != null)) return n
        n.visibility = android.app.Notification.VISIBILITY_PRIVATE
        n.publicVersion = NotificationCompat.Builder(c, n.channelId ?: CH_ACH)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(n.color)
            .setContentTitle(LockScreen.PUBLIC_TITLE)
            .setContentText(LockScreen.publicText(ongoing = (n.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0))
            .setShowWhen(false)
            .build()
        return n
    }

    /**
     * P4-15b (D166): the discreet reminder ([title]/[text] are the caller's neutral words). Its text never names what it is for (no prayer, time or count); hidden on the lock
     * screen, never mirrored to a watch; disappears by itself when the time ends ([timeoutMs]). [silent]: quiet hours or
     * driving (rule 10). Tap opens the private Habits screen. Returns true when it was handed to Android.
     */
    fun personalReminder(c: Context, title: String, text: String, silent: Boolean, timeoutMs: Long): Boolean {
        // Review A F9: the app's notifications or this channel switched off in Android = not shown.
        if (!canPost(c) || !NotificationManagerCompat.from(c).areNotificationsEnabled()) return false
        val ch = c.getSystemService(NotificationManager::class.java).getNotificationChannel(CH_PERSONAL)
        if (ch != null && ch.importance == NotificationManager.IMPORTANCE_NONE) return false
        val open = Intent(c, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_ROUTE, "habits")
        }
        val b = NotificationCompat.Builder(c, CH_PERSONAL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(PendingIntent.getActivity(c, 1960, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .setSilent(silent)
            .setLocalOnly(true)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setShowWhen(false)
            .setTimeoutAfter(timeoutMs.coerceAtLeast(60_000L))
        post(c, ID_PERSONAL, b.build())
        return true
    }

    fun cancel(c: Context, id: Int) = NotificationManagerCompat.from(c).cancel(id)

    /**
     * P7-02: the ritual nudge. Silent, low priority, local only; the text is the smallest real step and the owner's own
     * reason ("You chose: manga after dinner."), never a streak or a warning, never a private habit (rituals can't be
     * made for prayer or fitness). Tap opens the title (and counts as answered); "Not today" quiets that ritual for the
     * day. Returns true when it was handed to Android.
     */
    /**
     * P7-02 review: a ritual nudge can really be seen: the permission, the app's notifications and the "Rituals you made"
     * channel are all on. When not, the nudge becomes Home's in-app card instead (AC8), never a silent lost nudge.
     */
    fun ritualsCanPost(c: Context): Boolean {
        if (!canPost(c) || !NotificationManagerCompat.from(c).areNotificationsEnabled()) return false
        val ch = c.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CH_RITUALS)
        return ch == null || ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** [timeoutMs]: the nudge disappears when its window closes (review: no stale nudge the next day). */
    fun ritual(c: Context, d: com.hobbies.tracker.rituals.Rituals.Decision.Nudge, day: java.time.LocalDate, timeoutMs: Long? = null): Boolean {
        if (!ritualsCanPost(c)) return false
        val key = d.ritual.key
        val open = Intent(c, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            d.step.item?.let { putExtra(MainActivity.EXTRA_ITEM, it.id) }
            putExtra(com.hobbies.tracker.rituals.RitualEngine.EXTRA_KEY, key)
        }
        val skip = Intent(c, MidnightReceiver::class.java).setAction(com.hobbies.tracker.rituals.RitualEngine.ACTION_NOT_TODAY)
            .putExtra(com.hobbies.tracker.rituals.RitualEngine.EXTRA_KEY, key).putExtra(com.hobbies.tracker.rituals.RitualEngine.EXTRA_DAY, day.toString())
        val b = NotificationCompat.Builder(c, CH_RITUALS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(d.ritual.moment.color.toInt())
            .setContentTitle(d.title)
            .setContentText(d.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("${d.text}\n${d.why}"))
            .setContentIntent(PendingIntent.getActivity(c, 1970, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .addAction(0, "Not today", PendingIntent.getBroadcast(c, 1971, skip, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .setSilent(true)
            .setLocalOnly(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
        timeoutMs?.takeIf { it > 0 }?.let { b.setTimeoutAfter(it) }
        return try { NotificationManagerCompat.from(c).notify(ID_RITUAL, lockSafe(c, b.build())); true } catch (_: SecurityException) { false }
    }

    fun openApp(c: Context, itemId: Long? = null, req: Int = 0): PendingIntent {
        val i = Intent(c, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            itemId?.let { putExtra(MainActivity.EXTRA_ITEM, it) }
        }
        return PendingIntent.getActivity(c, 1000 + req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun plusOneAction(c: Context, item: Item, req: Int): NotificationCompat.Action {
        val i = Intent(c, ActionReceiver::class.java).setAction(ActionReceiver.PLUS_ONE).putExtra(ActionReceiver.EXTRA_ITEM, item.id).putExtra(ActionReceiver.EXTRA_NOTIF, req)
            // B04b: one operation id per shown button: delivered twice (or retried after a restart) it still counts once.
            .putExtra(ActionReceiver.EXTRA_OP, "notif:$req:${item.id}:${System.currentTimeMillis()}")
        val pi = PendingIntent.getBroadcast(c, 2000 + req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action(0, item.type.plusLabel, pi)
    }

    fun car(c: Context, item: Item, listenPkg: String) {
        val listen = Launcher.launchIntent(c, listenPkg)
        val content = listen?.let { PendingIntent.getActivity(c, 3000, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) } ?: openApp(c, item.id, 1)
        val b = NotificationCompat.Builder(c, CH_CAR)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(Moment.CAR.color.toInt())
            .setContentTitle("${item.title} is ready in Listen")
            .setContentText(com.hobbies.tracker.widget.WidgetWording.line(item))
            .setContentIntent(content)
            .setAutoCancel(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
        post(c, ID_CAR, b.build())
    }

    fun driveEnded(c: Context, item: Item, minutes: Int) {
        val b = NotificationCompat.Builder(c, CH_DRIVE_END)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(Moment.CAR.color.toInt())
            .setContentTitle(if (minutes >= 3) "$minutes min with ${shortTitle(item.title)}. Save it?" else "Drive over. How far did you get?")
            .setContentText("${item.title} · ${com.hobbies.tracker.widget.WidgetWording.line(item)}")
            .setContentIntent(openApp(c, item.id, 3))
            .setAutoCancel(true)
            .setTimeoutAfter(60 * 60 * 1000L)
        if (minutes >= 3) {
            val i = Intent(c, ActionReceiver::class.java).setAction(ActionReceiver.LOG_TIME)
                .putExtra(ActionReceiver.EXTRA_ITEM, item.id).putExtra(ActionReceiver.EXTRA_MINUTES, minutes).putExtra(ActionReceiver.EXTRA_NOTIF, ID_DRIVE_END)
                .putExtra(ActionReceiver.EXTRA_OP, "drive:${item.id}:${System.currentTimeMillis()}")
            val pi = PendingIntent.getBroadcast(c, 2500, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            b.addAction(0, "Save $minutes min", pi)
        }
        b.addAction(plusOneAction(c, item, ID_DRIVE_END))
        post(c, ID_DRIVE_END, b.build())
    }

    /** "Dungeon Crawler Carl: Book 2" -> "Dungeon Crawler Carl", capped so the title stays short. */
    internal fun shortTitle(t: String): String {
        val base = t.substringBefore(':').substringBefore(" - ").trim().ifEmpty { t }
        return if (base.length <= 28) base else base.take(27).trimEnd() + "…"
    }

    fun goodnight(c: Context, episodes: Int, dnd: Boolean) {
        val b = NotificationCompat.Builder(c, CH_BEDTIME)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(Moment.BEDTIME.color.toInt())
            .setContentTitle(if (episodes == 1) "That's your episode. Goodnight 🌙" else "That's your $episodes. Goodnight 🌙")
            .setContentText(if (dnd) "Do Not Disturb is on until 7:00. Sleep well." else "Phone down, lights off. Sleep well.")
            .setAutoCancel(true)
            .setTimeoutAfter(2 * 60 * 60 * 1000L)
        post(c, ID_GOODNIGHT, b.build())
    }

    /**
     * B24 (D81, D83): the Sunday recap. Hobby time (timed / estimated), days, best moment, highlights, measured scrolling
     * when Android measured it, and how this week's goal went. No "scrolling saved" guess. [silent] (quiet hours or
     * driving): it arrives without sound or buzz.
     */
    fun weeklyRecap(c: Context, w: com.hobbies.tracker.data.WeekSummary, scrollMinutes: Int?, goalLine: String?, silent: Boolean) {
        val title = if (w.minutes > 0) "Your week: ${Progress.duration(w.minutes)} of hobbies ✨" else "A quiet week. Next week is yours ✨"
        val text = com.hobbies.tracker.data.Wellbeing.weeklyText(w, scrollMinutes, goalLine)
        val i = Intent(c, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_ROUTE, "week")
        }
        val pi = PendingIntent.getActivity(c, 1900, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(c, CH_ACH)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFA78BFA.toInt())
            .setContentTitle(title)
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setSilent(silent)
            .setAutoCancel(true)
        post(c, ID_WEEKLY, b.build())
    }

    /**
     * B25 (D87, D88): the daily digest. One title: tapping opens it (Resume is there), with "Snooze 7 days". Several:
     * a list that opens the Releases screen. Nothing here changes a title.
     */
    fun releaseDigest(c: Context, plan: com.hobbies.tracker.data.DigestPlan, items: Map<Long, Item>) {
        if (plan.lines.isEmpty()) return
        val single = plan.itemIds.distinct().singleOrNull()
        val content = if (single != null) openApp(c, single, 9) else {
            val i = Intent(c, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_ROUTE, "releases")
            }
            PendingIntent.getActivity(c, 1950, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val color = single?.let { items[it]?.moment?.color?.toInt() } ?: 0xFFA78BFA.toInt()
        val b = NotificationCompat.Builder(c, CH_RELEASES)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(color)
            .setContentTitle(if (plan.lines.size == 1) "New for you ✨" else "${plan.lines.size} new for you ✨")
            .setContentText(plan.lines.first())
            .setContentIntent(content)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
        if (plan.lines.size > 1) b.setStyle(NotificationCompat.InboxStyle().also { st -> plan.lines.take(6).forEach { st.addLine(it) }; if (plan.lines.size > 6) st.setSummaryText("+${plan.lines.size - 6} more") })
        if (single != null) {
            val si = Intent(c, ActionReceiver::class.java).setAction(ActionReceiver.SNOOZE_RELEASE).putExtra(ActionReceiver.EXTRA_ITEM, single)
                .putExtra(ActionReceiver.EXTRA_KEY, items[single]?.let { com.hobbies.tracker.data.Releases.fingerprint(it) })
            b.addAction(0, "Snooze 7 days", PendingIntent.getBroadcast(c, 2600, si, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        post(c, ID_RELEASES, b.build())
    }

    /** Bug hunt D920: reward-style notifications (milestones, achievements) stay silent at night AND while driving
     *  (rule 10, the same calm rule RpgStore uses for reward notes); the moment itself is still saved and listed. */
    fun buzzAllowed(quiet: Boolean, driving: Boolean): Boolean = !quiet && !driving

    fun milestone(c: Context, emoji: String, text: String, moment: Moment, detail: String? = null, driving: Boolean = false) {
        if (!buzzAllowed(QuietHours.isQuiet(), driving)) return // the moment is still saved; it just doesn't buzz at night or in the car
        val b = NotificationCompat.Builder(c, CH_ACH)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(moment.color.toInt())
            .setContentTitle("$emoji $text")
            .apply { detail?.let { setContentText(it) } }
            .setContentIntent(openApp(c, null, 7))
            .setAutoCancel(true)
        post(c, 500 + text.hashCode() % 400, b.build())
    }

    fun syncProblem(c: Context, title: String, text: String) {
        val b = NotificationCompat.Builder(c, CH_SYNC)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFA78BFA.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(c, null, 8))
            .setAutoCancel(true)
        post(c, ID_SYNC + title.hashCode() % 50, b.build())
    }

    fun bedtime(c: Context, item: Item?) {
        val b = NotificationCompat.Builder(c, CH_BEDTIME)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(Moment.BEDTIME.color.toInt())
            .setContentTitle(if (item != null) "🌙 Bedtime: ${item.title}" else "🌙 Bedtime")
            .setContentText(if (item != null) "${com.hobbies.tracker.widget.WidgetWording.progress(item)} · a couple of episodes, then sleep" else "Pick something cozy for tonight")
            .setContentIntent(openApp(c, item?.id, 4))
            .setAutoCancel(true)
        if (item != null && AppLinks.nuvioPackage(c) != null) {
            val pi = PendingIntent.getActivity(c, 4100, OpenAppActivity.intent(c, Moment.BEDTIME, item.id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            b.addAction(0, "Open Nuvio", pi)
        }
        item?.let { b.addAction(plusOneAction(c, it, ID_BEDTIME)) }
        post(c, ID_BEDTIME, b.build())
    }

    fun timer(c: Context, item: Item, start: Long) {
        val stop = PendingIntent.getBroadcast(
            c, 4000, Intent(c, ActionReceiver::class.java).setAction(ActionReceiver.TIMER_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(c, CH_TIMER)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(item.moment.color.toInt())
            .setContentTitle("${item.moment.emoji} ${item.title}")
            .setContentText("${com.hobbies.tracker.widget.WidgetWording.progress(item)} · timer running, stop it in the app when you're done")
            .setWhen(start)
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(c, item.id, 5))
            .addAction(0, "Stop & save", stop)
        if (item.type.name != "GAME") b.addAction(plusOneAction(c, item, ID_TIMER))
        post(c, ID_TIMER, b.build())
    }

    /**
     * D984: the quiet "Still playing?" form of the timer note after 3 hours (same notification, low channel, alert once:
     * no sound or buzz). "Still playing" keeps it going; "Stop" asks how long it really was when it was long.
     */
    fun timerStill(c: Context, item: Item, start: Long, minutes: Int) {
        val sure = PendingIntent.getBroadcast(c, 4003, Intent(c, ActionReceiver::class.java).setAction(ActionReceiver.TIMER_SURE)
            .putExtra(ActionReceiver.EXTRA_START, start), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // Stop opens the app in one tap: it saves at once, or asks first when the timer was forgotten (D985).
        val stop = PendingIntent.getActivity(c, 4001, Intent(c, MainActivity::class.java).setAction(MainActivity.ACTION_TIMER_CHECK)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val verb = com.hobbies.tracker.data.TimerNudge.verb(item.type)
        val b = NotificationCompat.Builder(c, CH_TIMER)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(item.moment.color.toInt())
            .setContentTitle("${item.moment.emoji} Still $verb ${item.title}?")
            .setContentText("The timer has run ${com.hobbies.tracker.data.Progress.duration(minutes)}. Stop it if you're done.")
            .setWhen(start)
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp(c, item.id, 5))
            .addAction(0, if (item.type == com.hobbies.tracker.data.MediaType.GAME) "Still playing" else "Still going", sure)
            .addAction(0, "Stop", stop)
        post(c, ID_TIMER, b.build())
    }

    /** D966: the timer ran over 6 hours: the timer note asks to check the time in the app (it keeps running until then). */
    fun timerCheck(c: Context, item: Item, start: Long, minutes: Int) {
        val i = Intent(c, MainActivity::class.java).setAction(MainActivity.ACTION_TIMER_CHECK)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = PendingIntent.getActivity(c, 4001, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(c, CH_TIMER)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(item.moment.color.toInt())
            .setContentTitle("${item.moment.emoji} ${item.title}: timer ran ${com.hobbies.tracker.data.Progress.duration(minutes)}")
            .setContentText("Tap to check the time before it is saved")
            .setWhen(start)
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Check time", open)
        post(c, ID_TIMER, b.build())
    }

    fun achievement(c: Context, a: Achievement, driving: Boolean = false) {
        if (!buzzAllowed(QuietHours.isQuiet(), driving)) return // still unlocked and listed in the app, just no buzz at night
        val b = NotificationCompat.Builder(c, CH_ACH)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFFFB454.toInt())
            .setContentTitle("${a.emoji} Achievement unlocked: ${a.title}")
            .setContentText(a.description)
            .setContentIntent(openApp(c, null, 6))
            .setAutoCancel(true)
        post(c, 100 + a.id.hashCode() % 1000, b.build())
    }
}
