package com.hobbies.tracker.backup

import android.app.NotificationManager
import android.content.Context
import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.rituals.RitualEngine
import com.hobbies.tracker.rituals.RitualSim
import com.hobbies.tracker.rituals.RitualStore
import com.hobbies.tracker.rituals.Rituals
import com.hobbies.tracker.rpgStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.DayOfWeek
import java.time.ZoneId

/**
 * P7-02 (Hobbies Test hooks): the real ritual engine and its phone-only file, with a hook clock. Hobbies Test never
 * posts a ritual notification and arms no alarm (no background reminders), so "fire" runs the alarm's exact steps
 * (settle, decide, save "nudged today", then the post step, skipped here) and reports what it would have posted.
 *   reset                     : delete files/rituals.json, forget the screen copy and the hook world
 *   load                      : read and settle the file, as the page does
 *   sample                    : the practice fortnight's sample titles and no logs (deterministic checks)
 *   day:+N / clock:HH:MM      : the hook clock: N game days after today, at HH:MM (default today, real time)
 *   drive:1|0, notify:1|0     : the hook world's driving / notification permission, for THIS call only (review: a
 *                               value left over from an earlier call must never change a later check)
 *   add:<MOMENT>:<days>:<start>:<end> : Make one (days = weekdays|weekends|all; minutes after midnight)
 *   fire                      : the window alarm (never posts in Hobbies Test)
 *   inapp                     : Home's in-app card is drawn
 *   nottoday / opened / resume / off / remove : on the first ritual
 *   get                       : nothing
 * Every call prints RITUALS, KEYS_OK, DECISION (NUDGE|IN_APP|QUIET), HOLD, TITLE, TEXT, WHY, NUDGES, NEXT_ALARM_MIN
 * (minutes from the hook time to the alarm the real app would arm), FILE, POSTED (ritual notifications showing),
 * LIB (digest of the owner's titles and logs) and HERO.
 */
object P702Hooks {
    private var dayOffset = 0L
    private var clockMin: Int? = null
    private var sample = false
    private var driving: Boolean? = null
    private var notify: Boolean? = null

    private val zone: ZoneId get() = ZoneId.systemDefault()

    private fun now(): Long {
        val today = DayRules.gameDay(System.currentTimeMillis(), zone).plusDays(dayOffset)
        val m = clockMin ?: return if (dayOffset == 0L) System.currentTimeMillis() else today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val date = if (m < DayRules.RESET_HOUR * 60) today.plusDays(1) else today
        return date.atTime(m / 60, m % 60).atZone(zone).toInstant().toEpochMilli()
    }

    private fun applyWorld() {
        RitualEngine.testWorld = { w ->
            var x = w
            if (sample) x = x.copy(items = RitualSim.items, logs = emptyList(), offMoments = emptySet(), bedtimeOn = true, bedtimeMin = 22 * 60 + 30)
            driving?.let { x = x.copy(driving = it) }
            notify?.let { x = x.copy(canNotify = it) }
            x
        }
    }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        val app = c.applicationContext
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        fun first() = RitualEngine.state.rituals.firstOrNull()?.key
        driving = null; notify = null
        arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { cmd ->
            when {
                cmd == "reset" -> {
                    withContext(Dispatchers.IO) { File(app.filesDir, RitualStore.FILE).delete(); File(app.filesDir, RitualStore.FILE + ".bad").delete() }
                    dayOffset = 0; clockMin = null; sample = false; driving = null; notify = null
                    withContext(Dispatchers.Main) { RitualEngine.resetMemory() }
                }
                cmd == "load" -> RitualEngine.load(app, now())
                cmd == "sample" -> sample = true
                cmd.startsWith("day:") -> dayOffset = cmd.removePrefix("day:").removePrefix("+").toLong()
                cmd.startsWith("clock:") -> clockMin = cmd.removePrefix("clock:").let { if (it == "now") null else it.split(':').let { (h, m) -> h.toInt() * 60 + m.toInt() } }
                cmd.startsWith("drive:") -> driving = cmd.endsWith("1")
                cmd.startsWith("notify:") -> notify = cmd.endsWith("1")
                cmd.startsWith("add:") -> {
                    val (_, m, d, s, e) = cmd.split(':')
                    val days = when (d) {
                        "weekdays" -> setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
                        "weekends" -> setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
                        else -> DayOfWeek.entries.toSet()
                    }
                    applyWorld()
                    line("REFUSED", RitualEngine.add(app, Moment.valueOf(m), days, s.toInt(), e.toInt(), "after dinner", now()) ?: "none")
                }
                cmd == "fire" -> {
                    applyWorld()
                    val f = RitualEngine.fire(app, now(), post = false)
                    line("FIRED", when (val d = f.decision) { is Rituals.Decision.Nudge -> if (d.inAppOnly) "IN_APP" else "NUDGE"; is Rituals.Decision.Quiet -> d.hold.name })
                    line("WOULD_POST", f.decision is Rituals.Decision.Nudge && !(f.decision as Rituals.Decision.Nudge).inAppOnly)
                    line("RETRY_MIN", f.retryAt?.let { (it - now()) / 60_000 } ?: "none")
                }
                cmd == "inapp" -> { applyWorld(); line("INAPP", RitualEngine.inAppCard(app, now())?.ritual?.key?.let { "card" } ?: "none") }
                cmd == "nottoday" -> first()?.let { RitualEngine.notToday(app, it, now()) }
                cmd == "opened" -> first()?.let { RitualEngine.opened(app, it, now()) }
                cmd == "resume" -> first()?.let { RitualEngine.resume(app, it) }
                cmd == "off" -> first()?.let { RitualEngine.setOn(app, it, false) }
                cmd == "remove" -> first()?.let { RitualEngine.remove(app, it) }
                cmd == "get" -> Unit
                else -> line("ERROR", "unknown step $cmd")
            }
        }
        applyWorld()
        val st = RitualEngine.load(app, now())
        val w = RitualEngine.world(app, now())
        val d = Rituals.decide(st, w)
        line("SAMPLE", sample)
        line("RITUALS", st.rituals.joinToString("|") { "${it.moment}:${it.startMin}-${it.endMin}:${if (it.paused) "paused" else if (it.on) "on" else "off"}:${it.ignores}" }.ifEmpty { "none" })
        line("KEYS_OK", st.rituals.all { Rituals.KEY.matches(it.key) } && st.rituals.map { it.key }.distinct().size == st.rituals.size)
        line("CREATED", st.rituals.joinToString("|") { it.createdDay.toString() }.ifEmpty { "none" })
        line("DECISION", when (d) { is Rituals.Decision.Nudge -> if (d.inAppOnly) "IN_APP" else "NUDGE"; is Rituals.Decision.Quiet -> "QUIET" })
        line("HOLD", (d as? Rituals.Decision.Quiet)?.hold ?: "none")
        (d as? Rituals.Decision.Nudge)?.let { line("TITLE", it.title); line("TEXT", it.text); line("WHY", it.why); line("CALM", Rituals.calm(it.title + " " + it.text + " " + it.why)) }
        line("NUDGES", st.nudges.joinToString("|") { "${it.day}:${it.outcome}${if (it.inApp) ":inapp" else ""}" }.ifEmpty { "none" })
        line("NEXT_ALARM_MIN", RitualEngine.nextAlarm(st, now())?.let { (it - now()) / 60_000 } ?: "none")
        line("FILE", File(app.filesDir, RitualStore.FILE).exists())
        val nm = app.getSystemService(NotificationManager::class.java)
        line("POSTED", runCatching { nm.activeNotifications.count { it.notification.channelId == com.hobbies.tracker.system.Notifier.CH_RITUALS } }.getOrDefault(-1))
        val snap = app.repo.snapshotNow()
        val j = kotlinx.serialization.json.Json
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(
            (j.encodeToString(kotlinx.serialization.builtins.ListSerializer(com.hobbies.tracker.data.Item.serializer()), snap.items.sortedBy { it.id }) +
                j.encodeToString(kotlinx.serialization.builtins.ListSerializer(com.hobbies.tracker.data.LogEntry.serializer()), snap.logs.sortedBy { it.id })).toByteArray(),
        ).joinToString("") { "%02x".format(it) }.take(16)
        line("LIB", "${snap.items.size}:${snap.logs.size}:$digest")
        line("HERO", app.rpgStore.state.value.hashCode())
        // D437 (P5-15 full run): per-field hashes, so a changed hero names the field that moved.
        line("HERO_FIELDS", TestHooks.heroFields(c))
    }
}
