package com.hobbies.tracker.ui.screens

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.rituals.RitualSim
import com.hobbies.tracker.rituals.Rituals
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.GroupLabel
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.Status
import com.hobbies.tracker.ui.components.StatusPill
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * P7-02 proof (Hobbies Test only, Settings › About › Rituals (proof)). Reads the owner's titles, logs and a few settings
 * READ ONLY and shows what the ritual rules ([Rituals]) WOULD do: ideas from real history, the decision right now with
 * its reason, a preview of the nudge (drawn in the app, never posted), the smallest step per moment, the alarms the real
 * build would arm (none are armed) and a practice fortnight on sample data ([RitualSim]). Rituals made here live only
 * in memory: nothing is saved, synced, scheduled or posted, and no title, log, hero or reward changes. The real app
 * refuses the route.
 */
object RitualsProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST
    var state by mutableStateOf(Rituals.State())
    var items by mutableStateOf<List<Item>>(emptyList())
    var logs by mutableStateOf<List<LogEntry>>(emptyList())
    var bedtimeOn by mutableStateOf(true)
    var bedtimeMin by mutableStateOf(22 * 60 + 30)
    var offMoments by mutableStateOf<Set<Moment>>(emptySet())
    /** The phone's real values, read at load; the switches below can play "what if" without changing them. */
    var realDriving by mutableStateOf(false)
    var realCanNotify by mutableStateOf(true)
    var driving by mutableStateOf(false)
    var canNotify by mutableStateOf(true)
    /** Virtual clock: minutes after midnight today, or null for the real time. */
    var clockMin by mutableStateOf<Int?>(null)
    /** The draft ritual of the "Make one" card. */
    var draftMoment by mutableStateOf(Moment.QUICK)
    var draftDays by mutableStateOf(0)
    var draftWindow by mutableStateOf(2)
    var lastRefusal by mutableStateOf<String?>(null)
    var simOpen by mutableStateOf(true)
    /** Hook/screenshot mode: the page uses the practice fortnight's SAMPLE titles and no logs instead of the owner's. */
    var sample by mutableStateOf(false)
    @Volatile var loads = 0
    val zone: ZoneId get() = ZoneId.systemDefault()

    val DAY_CHOICES = listOf(
        "Weekdays" to setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
        "Weekends" to setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
        "Every day" to DayOfWeek.entries.toSet(),
    )
    val WINDOWS = listOf(
        Triple("Morning", 7 * 60, 8 * 60 + 30), Triple("At lunch", 12 * 60, 13 * 60),
        Triple("After dinner", 19 * 60, 20 * 60 + 30), Triple("Afternoon", 14 * 60, 17 * 60),
    )

    /** Reads the owner's list, logs and settings (read only). */
    suspend fun load(ctx: Context) {
        val app = ctx.applicationContext
        val snap = app.repo.snapshotNow()
        val s = app.repo.prefs.get()
        val notify = androidx.core.app.NotificationManagerCompat.from(app).areNotificationsEnabled()
        val drive = com.hobbies.tracker.ui.fx.Motion.driving(s)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            if (!sample) {
                items = snap.items; logs = snap.logs
                bedtimeOn = s.bedtimeEnabled; bedtimeMin = s.bedtimeHour * 60 + s.bedtimeMinute
                offMoments = s.ui.outMoments
            }
            // Review A5: opening the page again never undoes the "what if" switches; only the first load and reset() copy them.
            if (loads == 0) { driving = drive; canNotify = notify }
            realDriving = drive; realCanNotify = notify
        }
        loads++
    }

    fun now(): Long {
        val m = clockMin ?: return System.currentTimeMillis()
        // A virtual time on the current GAME day (a 02:00 clock belongs to the night after it).
        val day = com.hobbies.tracker.data.DayRules.gameDay(System.currentTimeMillis(), zone)
        val date = if (m < com.hobbies.tracker.data.DayRules.RESET_HOUR * 60) day.plusDays(1) else day
        // Review A6: local wall-clock time (DST days included), not minutes added on the instant timeline.
        return date.atTime(m / 60, m % 60).atZone(zone).toInstant().toEpochMilli()
    }

    fun world() = Rituals.World(now(), zone, items, logs, driving, bedtimeOn, bedtimeMin, offMoments, canNotify)

    fun decision(): Rituals.Decision = Rituals.decide(Rituals.settle(state, world()), world())

    fun ideas(): List<Rituals.Idea> = Rituals.ideas(logs, state.rituals, now(), zone, offMoments, Rituals.bedCap(bedtimeOn, bedtimeMin))

    /** Adds a ritual (memory only). Returns the refusal, or null. */
    fun add(moment: Moment, days: Set<DayOfWeek>, start: Int, end: Int, label: String): String? {
        val no = Rituals.refuse(moment, days, start, end, bedtimeOn, bedtimeMin)
        lastRefusal = no
        if (no != null) return no
        if (state.rituals.any { it.moment == moment && it.days == days && it.startMin == start }) return null
        val r = Rituals.Ritual(Rituals.keyFor("proof:${moment.name}:${days.sorted()}:$start:$end:${System.nanoTime()}"), moment, days, start, end, label)
        state = state.copy(rituals = state.rituals + r)
        return null
    }

    fun addDraft(): String? {
        val (dname, days) = DAY_CHOICES[draftDays]
        val (wname, s, e) = WINDOWS[draftWindow]
        return add(draftMoment, days, s, e, "${wname.lowercase()}${if (dname == "Every day") "" else " on ${dname.lowercase()}"}")
    }

    fun adopt(i: Rituals.Idea) = add(i.moment, i.days, i.startMin, i.endMin, i.label)

    /** "Send" the nudge in the proof: marks today as nudged first (saved-before-post), then shows it in the app only. */
    fun fire(): Rituals.Decision {
        val (d, next) = Rituals.decideAndMark(Rituals.settle(state, world()), world())
        state = next
        return d
    }

    fun notToday(key: String) { state = Rituals.notToday(state, key, world()) }
    fun toggle(key: String) { state = state.copy(rituals = state.rituals.map { if (it.key == key) it.copy(on = !it.on) else it }) }
    fun resume(key: String) { state = Rituals.resume(state, key) }
    /** Review A2: the day's nudge marks stay, so removing a ritual never lifts the one-a-day limit. */
    fun remove(key: String) { state = state.copy(rituals = state.rituals.filterNot { it.key == key }) }
    fun reset() { state = Rituals.State(); clockMin = null; driving = realDriving; canNotify = realCanNotify; lastRefusal = null; sample = false }

    /** Switches the page to the sample titles (no logs, every moment on, bedtime 22:30): deterministic device checks. */
    fun useSample() { sample = true; items = RitualSim.items; logs = emptyList(); offMoments = emptySet(); bedtimeOn = true; bedtimeMin = 22 * 60 + 30 }

    val sim: RitualSim.Result by lazy { RitualSim.run() }

    fun moments(): List<Moment> = Rituals.ALLOWED.filter { it !in offMoments }
}

/** Settings › About › Rituals (proof). */
fun LazyListScope.ritualsProofItems() {
    if (!RitualsProof.allowed) return
    item {
        val ctx = LocalContext.current
        LaunchedEffect(Unit) { RitualsProof.load(ctx) }
        HCard {
            CardTitle("Rituals (proof)", "Gentle reminders you choose yourself: \"manga after dinner\". At most one a day, never at night, at bedtime or while driving, and never a guilt trip.")
            StatusPill("Proof only: nothing is saved, scheduled or posted", Status.INFO)
            if (RitualsProof.sample) { Spacer(Modifier.height(Space.xxs)); StatusPill("Showing sample titles, not your list", Status.WARN) }
        }
    }
    item { NowCard() }
    item { IdeasCard() }
    item { RitualListCard() }
    item { MakeCard() }
    item { StepsCard() }
    item { PlanCard() }
    item { SimCard() }
}

@Composable
private fun NowCard() {
    val p = RitualsProof
    val w = p.world()
    val t = w.local
    val d = p.decision()
    HCard {
        CardTitle("Right now", "${t.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }} ${Rituals.hhmm(t.hour * 60 + t.minute)}${if (p.clockMin != null) " (pretend time)" else ""}")
        when (d) {
            is Rituals.Decision.Nudge -> {
                if (d.inAppOnly) {
                    StatusPill("Notifications are off: this shows as a card in the app only", Status.WARN)
                    Spacer(Modifier.height(Space.xs))
                }
                NudgePreview(d)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextAction("Send (preview)", { p.fire() })
                    TextAction("Not today", { p.notToday(d.ritual.key) })
                }
            }
            is Rituals.Decision.Quiet -> {
                StatusPill("Quiet", Status.OFF)
                Spacer(Modifier.height(Space.xxs))
                Text(d.text, style = MaterialTheme.typography.bodyMedium, color = C.Text)
            }
        }
        Spacer(Modifier.height(Space.xs))
        GroupLabel("Try another moment")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xxs), verticalAlignment = Alignment.CenterVertically) {
            val cur = p.clockMin ?: (t.hour * 60 + t.minute)
            TextAction("−1h", { p.clockMin = Math.floorMod(cur - 60, 24 * 60) }, description = "One hour earlier")
            TextAction("−15", { p.clockMin = Math.floorMod(cur - 15, 24 * 60) }, description = "15 minutes earlier")
            TextAction("+15", { p.clockMin = Math.floorMod(cur + 15, 24 * 60) }, description = "15 minutes later")
            TextAction("+1h", { p.clockMin = Math.floorMod(cur + 60, 24 * 60) }, description = "One hour later")
            if (p.clockMin != null) TextAction("Now", { p.clockMin = null }, description = "Back to the real time")
        }
        SwitchRow("Pretend I'm driving", if (p.realDriving) "You are driving now (from the app)" else null, p.driving) { p.driving = it }
        SwitchRow("Notifications allowed", if (!p.realCanNotify) "Android has them off for Hobbies Test" else null, p.canNotify) { p.canNotify = it }
    }
}

/** How the nudge would look, drawn in the app (the proof never posts one). */
@Composable
private fun NudgePreview(d: Rituals.Decision.Nudge) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Surface2).border(1.dp, C.Line, RoundedCornerShape(18.dp)).padding(Space.s)
            .semantics(mergeDescendants = true) {},
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)).background(C.Violet), contentAlignment = Alignment.Center) {
                Text(d.ritual.moment.emoji, style = MaterialTheme.typography.labelSmall)
            }
            Spacer(Modifier.width(Space.xs))
            Text("Hobbies · ${if (d.inAppOnly) "in the app" else "silent, no sound"}", style = MaterialTheme.typography.labelSmall, color = C.Muted)
        }
        Spacer(Modifier.height(Space.xxs))
        Text(d.title, style = MaterialTheme.typography.titleSmall, color = C.Text, fontWeight = FontWeight.SemiBold)
        Text(d.text, style = MaterialTheme.typography.bodyMedium, color = C.Text)
        Text(d.why, style = MaterialTheme.typography.bodySmall, color = C.Faint)
        Spacer(Modifier.height(Space.xxs))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Text("OPEN", style = MaterialTheme.typography.labelMedium, color = C.Violet)
            Text("NOT TODAY", style = MaterialTheme.typography.labelMedium, color = C.Violet)
        }
    }
}

@Composable
private fun IdeasCard() {
    val p = RitualsProof
    val ideas = p.ideas()
    HCard {
        CardTitle("Ideas from your history", "When you really did each hobby in the last 60 days. Read only: nothing changes until you tap.")
        if (ideas.isEmpty()) Note("No clear pattern yet (an idea needs real steps on at least ${Rituals.IDEA_MIN_DAYS} different days in the same window).")
        ideas.take(4).forEach { i ->
            Spacer(Modifier.height(Space.xs))
            Text("${i.moment.emoji} ${Rituals.what(i.moment).replaceFirstChar { it.uppercase() }} ${i.label} · ${Rituals.dayLetters(i.days)} ${Rituals.hhmm(i.startMin)}–${Rituals.hhmm(i.endMin)}", style = MaterialTheme.typography.bodyMedium, color = C.Text)
            Text(i.why, style = MaterialTheme.typography.bodySmall, color = C.Muted)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextAction("Make it a ritual", { p.adopt(i) }) }
        }
    }
}

@Composable
private fun RitualListCard() {
    val p = RitualsProof
    HCard {
        CardTitle("Your rituals", "Off until you make one (D274 option A). Kept in memory only in this proof.")
        if (p.state.rituals.isEmpty()) Note("None yet. Nothing will ever remind you until you make one.")
        p.state.rituals.forEach { r ->
            Spacer(Modifier.height(Space.xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.moment.emoji, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(Space.xs))
                Column(Modifier.weight(1f)) {
                    Text("${Rituals.what(r.moment).replaceFirstChar { it.uppercase() }} ${r.label}", style = MaterialTheme.typography.bodyMedium, color = C.Text)
                    Text("${Rituals.dayLetters(r.days)} · ${Rituals.hhmm(r.startMin)}–${Rituals.hhmm(r.endMin)}", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                }
                StatusPill(
                    when { r.paused -> "Paused"; !r.on -> "Off"; r.ignores > 0 -> "On · ${r.ignores} ignored"; else -> "On" },
                    when { r.paused || !r.on -> Status.OFF; else -> Status.OK },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (r.paused) TextAction("Turn back on", { p.resume(r.key) }) else TextAction(if (r.on) "Turn off" else "Turn on", { p.toggle(r.key) })
                TextAction("Remove", { p.remove(r.key) }, danger = true)
            }
        }
    }
}

@Composable
private fun MakeCard() {
    val p = RitualsProof
    val ms = p.moments()
    HCard {
        CardTitle("Make one", "Pick a hobby, the days and a window. The car and bedtime can't have one.")
        ChoiceRow("Hobby", null, ms.map { "${it.emoji} ${Rituals.what(it)}" }, ms.indexOf(p.draftMoment).coerceAtLeast(0)) { p.draftMoment = ms[it] }
        ChoiceRow("Days", null, RitualsProof.DAY_CHOICES.map { it.first }, p.draftDays) { p.draftDays = it }
        ChoiceRow("When", null, RitualsProof.WINDOWS.map { "${it.first} ${Rituals.hhmm(it.second)}–${Rituals.hhmm(it.third)}" }, p.draftWindow) { p.draftWindow = it }
        p.lastRefusal?.let { StatusPill(it, Status.WARN) }
        Spacer(Modifier.height(Space.xs))
        PrimaryButton("Add ritual (memory only)", { p.addDraft() })
        if (p.state.rituals.isNotEmpty()) TextAction("Clear all", { p.reset() }, danger = true)
    }
}

@Composable
private fun StepsCard() {
    val p = RitualsProof
    val w = p.world()
    HCard {
        CardTitle("Minimum adventure", "The smallest real step of each current pick. It only counts once you log it: no XP, quest or reward from a reminder.")
        p.moments().forEach { m ->
            val st = Rituals.step(m, p.items)
            val done = Rituals.doneToday(m, p.logs, w.gameDay, w.zone)
            val gap = Rituals.gapDays(m, p.logs, w.gameDay, w.zone)
            val r = p.state.rituals.firstOrNull { it.moment == m }
            val back = r != null && (Rituals.missedDays(r, p.logs, w.gameDay, w.zone) ?: 0) >= Rituals.RETURN_MISSED
            Spacer(Modifier.height(Space.xxs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.emoji, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(Space.xs))
                Column(Modifier.weight(1f)) {
                    Text(st?.let { (it.item?.title ?: "") + if (it.fromQueue) " (first in Up next)" else "" } ?: "Nothing picked", style = MaterialTheme.typography.bodyMedium, color = C.Text)
                    Text(st?.text ?: "Pick something for ${m.label}", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                }
                StatusPill(
                    when { done -> "Done today"; gap == null -> "Not yet"; back -> "Welcome back"; gap == 1L -> "Yesterday"; else -> "${gap}d ago" },
                    if (done) Status.OK else Status.OFF,
                )
            }
        }
    }
}

@Composable
private fun PlanCard() {
    val p = RitualsProof
    val alarms = Rituals.plan(p.state, Instant.ofEpochMilli(p.now()).atZone(p.zone).toLocalDateTime(), 7)
    HCard {
        CardTitle("Alarms the real build would set", "Next 7 days. None are set in this proof. Each one checks the rules again when it rings; after a drive it tries again every 30 minutes while the window is open.")
        if (alarms.isEmpty()) Note("None: no ritual is on.")
        alarms.take(8).forEach { a ->
            Text("${a.at.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${a.at.toLocalDate()} ${Rituals.hhmm(a.at.hour * 60 + a.at.minute)} · ${a.ritual.moment.emoji} ${Rituals.what(a.ritual.moment)}", style = MaterialTheme.typography.bodySmall, color = C.Muted)
        }
        if (alarms.size > 8) Note("… and ${alarms.size - 8} more.")
    }
}

private fun kindColor(k: RitualSim.Kind): Color = when (k) {
    RitualSim.Kind.NUDGE -> C.Violet
    RitualSim.Kind.IN_APP -> Color(Moment.BIG_SCREEN.color)
    RitualSim.Kind.LOG -> Status.OK.color
    RitualSim.Kind.HELD, RitualSim.Kind.DRIVE -> C.Amber
    RitualSim.Kind.NOT_TODAY, RitualSim.Kind.IGNORED -> C.Faint
    RitualSim.Kind.PAUSED, RitualSim.Kind.RESUMED -> C.Rose
}

@Composable
private fun SimCard() {
    val p = RitualsProof
    val r = p.sim
    HCard {
        CardTitle("A practice fortnight", "Sample data, not your list: manga after dinner on weekdays, the Deck on weekend afternoons. Every rule shows up once.")
        val nudges = r.days.sumOf { d -> d.events.count { it.kind == RitualSim.Kind.NUDGE || it.kind == RitualSim.Kind.IN_APP } }
        val maxDay = r.nudgesPerDay.values.maxOrNull() ?: 0
        val night = r.days.sumOf { d -> d.events.count { (it.kind == RitualSim.Kind.NUDGE || it.kind == RitualSim.Kind.IN_APP) && (it.at.hour >= 21 || it.at.hour < 4) } }
        StatusPill("$nudges nudges in 14 days · max $maxDay a day · $night at night", if (maxDay <= 1 && night == 0) Status.OK else Status.WARN)
        Spacer(Modifier.height(Space.xs))
        Legend()
        TextAction(if (p.simOpen) "Hide the days" else "Show the days", { p.simOpen = !p.simOpen })
        if (p.simOpen) r.days.forEach { d -> SimDay(d) }
    }
}

@Composable
private fun Legend() {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        listOf("nudge" to RitualSim.Kind.NUDGE, "in app" to RitualSim.Kind.IN_APP, "logged" to RitualSim.Kind.LOG, "held" to RitualSim.Kind.HELD, "paused" to RitualSim.Kind.PAUSED).forEach { (n, k) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(kindColor(k)))
                Spacer(Modifier.width(3.dp))
                Text(n, style = MaterialTheme.typography.labelSmall, color = C.Muted)
            }
        }
    }
}

@Composable
private fun SimDay(d: RitualSim.Day) {
    Spacer(Modifier.height(Space.xs))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${d.date.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${d.n}", style = MaterialTheme.typography.labelMedium, color = C.Text, modifier = Modifier.width(52.dp))
        // 04:00 → 24:00 bar; quiet hours (21–24) shaded.
        val summary = d.events.filter { it.kind != RitualSim.Kind.DRIVE }.joinToString(", ") { "${Rituals.hhmm(it.at.hour * 60 + it.at.minute)} ${it.kind.name.lowercase().replace('_', ' ')}" }
        Canvas(Modifier.weight(1f).height(14.dp).semantics { contentDescription = "Day ${d.n} timeline: ${summary.ifEmpty { "nothing" }}" }) {
            val span = 20f * 60f
            fun x(t: LocalDateTime) = ((t.hour * 60 + t.minute - 4 * 60).coerceIn(0, 20 * 60) / span) * size.width
            drawRect(C.Surface2, size = size)
            drawRect(C.Bg, topLeft = Offset(17f / 20f * size.width, 0f), size = androidx.compose.ui.geometry.Size(3f / 20f * size.width, size.height))
            d.events.filter { it.kind != RitualSim.Kind.DRIVE }.forEach { e -> drawCircle(kindColor(e.kind), radius = size.height / 2.6f, center = Offset(x(e.at), size.height / 2)) }
        }
    }
    Text(d.note, style = MaterialTheme.typography.bodySmall, color = C.Text, modifier = Modifier.padding(start = 52.dp))
    d.events.forEach { e ->
        Text("${Rituals.hhmm(e.at.hour * 60 + e.at.minute)} ${e.text}", style = MaterialTheme.typography.bodySmall, color = kindColor(e.kind).copy(alpha = 0.9f), modifier = Modifier.padding(start = 52.dp))
    }
}
