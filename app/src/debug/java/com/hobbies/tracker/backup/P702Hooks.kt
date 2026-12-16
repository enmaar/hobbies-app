package com.hobbies.tracker.backup

import android.app.NotificationManager
import android.content.Context
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.rituals.RitualSim
import com.hobbies.tracker.rituals.Rituals
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.screens.RitualsProof
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * P7-02 proof (Hobbies Test only): the Rituals page's controller. Comma-separated steps, then KEY=value lines.
 *   reset                  : forget the page's rituals (memory only), back to the real clock, driving and permission
 *   load                   : read the owner's titles, logs and settings (read only), as the page does
 *   sample                 : use the practice fortnight's sample titles and no logs (deterministic checks and screenshots)
 *   clock:HH:MM | clock:now: the page's pretend time
 *   drive:1|0, notify:1|0  : the page's "Pretend I'm driving" / "Notifications allowed" switches
 *   add:<MOMENT>:<days>:<start>:<end> : Make one (days = weekdays|weekends|all; start/end in minutes after midnight)
 *   idea:<n>               : "Make it a ritual" on idea n
 *   fire                   : the preview's Send (marks today first, never posts)
 *   nottoday               : "Not today" on the first ritual
 *   open:<view>            : scroll target for screenshots: sim (open the fortnight) / nosim
 *   get                    : nothing
 * Every call prints ALLOWED, RITUALS, IDEAS, DECISION (NUDGE|IN_APP|QUIET), HOLD, TITLE, TEXT, WHY, ALARMS (the plan the
 * real build would arm), SIM_* (the practice fortnight), POSTED (notifications Hobbies Test shows right now), LIB (a
 * digest of the owner's titles and logs) and HERO, so the device check can prove the page changed nothing.
 */
object P702Hooks {
    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        val app = c.applicationContext
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val p = RitualsProof
        arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { cmd ->
            withContext(Dispatchers.Main) {
                when {
                    cmd == "reset" -> p.reset()
                    cmd == "load" -> Unit
                    cmd == "sample" -> p.useSample()
                    cmd == "clock:now" -> p.clockMin = null
                    cmd.startsWith("clock:") -> cmd.removePrefix("clock:").split(':').let { (h, m) -> p.clockMin = h.toInt() * 60 + m.toInt() }
                    cmd.startsWith("drive:") -> p.driving = cmd.endsWith("1")
                    cmd.startsWith("notify:") -> p.canNotify = cmd.endsWith("1")
                    cmd.startsWith("add:") -> {
                        val (m, d, s, e) = cmd.removePrefix("add:").split(':')
                        val days = when (d) { "weekdays" -> RitualsProof.DAY_CHOICES[0].second; "weekends" -> RitualsProof.DAY_CHOICES[1].second; else -> RitualsProof.DAY_CHOICES[2].second }
                        line("REFUSED", p.add(Moment.valueOf(m), days, s.toInt(), e.toInt(), "after dinner") ?: "none")
                    }
                    cmd.startsWith("idea:") -> line("ADOPTED", p.ideas().getOrNull(cmd.removePrefix("idea:").toInt())?.let { p.adopt(it) ?: "ok" } ?: "no idea")
                    cmd == "fire" -> line("FIRED", when (val d = p.fire()) { is Rituals.Decision.Nudge -> "NUDGE"; is Rituals.Decision.Quiet -> d.hold })
                    cmd == "nottoday" -> p.state.rituals.firstOrNull()?.let { p.notToday(it.key) }
                    cmd == "open:sim" -> p.simOpen = true
                    cmd == "open:nosim" -> p.simOpen = false
                    cmd == "get" -> Unit
                    else -> line("ERROR", "unknown step $cmd")
                }
            }
            if (cmd == "load") p.load(app)
        }
        line("ALLOWED", p.allowed)
        line("SAMPLE", p.sample)
        line("RITUALS", p.state.rituals.joinToString("|") { "${it.key}:${it.moment}:${it.startMin}-${it.endMin}:${if (it.paused) "paused" else if (it.on) "on" else "off"}:${it.ignores}" }.ifEmpty { "none" })
        line("KEYS_OK", p.state.rituals.all { Rituals.KEY.matches(it.key) })
        line("IDEAS", p.ideas().joinToString("|") { "${it.moment}:${Rituals.hhmm(it.startMin)}-${Rituals.hhmm(it.endMin)}:${it.sessions}" }.ifEmpty { "none" })
        when (val d = p.decision()) {
            is Rituals.Decision.Nudge -> { line("DECISION", if (d.inAppOnly) "IN_APP" else "NUDGE"); line("HOLD", "none"); line("TITLE", d.title); line("TEXT", d.text); line("WHY", d.why) }
            is Rituals.Decision.Quiet -> { line("DECISION", "QUIET"); line("HOLD", d.hold); line("TEXT", d.text) }
        }
        // Per allowed moment: has a step (pick or Up next) : already done today (so the device check picks a free one).
        p.world().let { w -> Rituals.ALLOWED.forEach { m -> line("MOMENT_$m", "${Rituals.step(m, p.items) != null}:${Rituals.doneToday(m, p.logs, w.gameDay, w.zone)}:${m in p.offMoments}") } }
        line("NUDGED_TODAY", p.state.nudgedOn(p.world().gameDay))
        line("ALARMS", Rituals.plan(p.state, java.time.Instant.ofEpochMilli(p.now()).atZone(p.zone).toLocalDateTime(), 7).size)
        val sim = p.sim
        line("SIM_NUDGES", sim.days.sumOf { d -> d.events.count { it.kind == RitualSim.Kind.NUDGE || it.kind == RitualSim.Kind.IN_APP } })
        line("SIM_MAX_PER_DAY", sim.nudgesPerDay.values.maxOrNull() ?: 0)
        line("SIM_AT_NIGHT", sim.days.sumOf { d -> d.events.count { (it.kind == RitualSim.Kind.NUDGE || it.kind == RitualSim.Kind.IN_APP) && (it.at.hour >= 21 || it.at.hour < 4) } })
        line("SIM_PAUSED_DAY", sim.days.firstOrNull { d -> d.events.any { it.kind == RitualSim.Kind.PAUSED } }?.n ?: 0)
        line("SIM_WORDS_OK", sim.days.all { d -> d.events.all { Rituals.calm(it.text) } })
        // C09: the proof never posts. Every notification Hobbies Test shows right now (the drive/timer ones of other
        // sections are not expected here; the device check compares before and after).
        val nm = app.getSystemService(NotificationManager::class.java)
        line("POSTED", runCatching { nm.activeNotifications.size }.getOrDefault(-1))
        val snap = app.repo.snapshotNow()
        val j = kotlinx.serialization.json.Json
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(
            (j.encodeToString(kotlinx.serialization.builtins.ListSerializer(com.hobbies.tracker.data.Item.serializer()), snap.items.sortedBy { it.id }) +
                j.encodeToString(kotlinx.serialization.builtins.ListSerializer(com.hobbies.tracker.data.LogEntry.serializer()), snap.logs.sortedBy { it.id })).toByteArray(),
        ).joinToString("") { "%02x".format(it) }.take(16)
        line("LIB", "${snap.items.size}:${snap.logs.size}:$digest")
        line("HERO", app.rpgStore.state.value.hashCode())
    }
}
