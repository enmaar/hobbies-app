package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.rituals.RitualEngine
import com.hobbies.tracker.rituals.Rituals
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.LocalCardTitles
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.Status
import com.hobbies.tracker.ui.components.StatusPill
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.launch
import java.time.DayOfWeek

/**
 * P7-02: Settings › Notifications › Rituals (D274 A). The owner's own rituals ("manga after dinner"): at most one silent
 * nudge a game day across all of them, never at night, after bedtime, while driving, for the car or for bedtime; a ritual
 * pauses after 3 ignored nudges in a row. Ideas come from real history (read only). Nothing here changes a title, a log,
 * the hero or a reward; the minimum adventure counts only when it is really logged.
 */
object RitualsUi {
    val DAY_CHOICES = listOf(
        "Weekdays" to setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
        "Weekends" to setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
        "Every day" to DayOfWeek.entries.toSet(),
    )
    val WINDOWS = listOf(
        Triple("Morning", 7 * 60, 8 * 60 + 30), Triple("At lunch", 12 * 60, 13 * 60),
        Triple("Afternoon", 14 * 60, 17 * 60), Triple("After dinner", 19 * 60, 20 * 60 + 30),
    )

    fun label(window: Int, days: Int): String {
        val (dname, _) = DAY_CHOICES[days]
        return "${WINDOWS[window].first.lowercase()}${if (dname == "Every day") "" else " on ${dname.lowercase()}"}"
    }
}

fun LazyListScope.ritualsItems() {
    item {
        val ctx = LocalContext.current
        LaunchedEffect(Unit) { RitualEngine.load(ctx) }
        // D580: observe the engine's StateFlow (never a Compose state inside the object).
        val state by RitualEngine.stateFlow.collectAsState()
        HCard {
            // D560: on its own Settings page the top bar already says "Rituals", so the card keeps only its explanation.
            val intro = "Gentle nudges you choose yourself: \"manga after dinner\". At most one a day, silent, never at night, at bedtime or while driving, and never a guilt trip."
            if (LocalCardTitles.current) CardTitle("Rituals", intro) else Note(intro)
            val on = state.rituals.count { it.active }
            StatusPill(
                when { state.rituals.isEmpty() -> "Off: nothing will remind you until you make one"; on == 0 -> "Every ritual is paused or off"; else -> "$on on · at most one nudge a day" },
                if (on > 0) Status.OK else Status.OFF,
            )
            Spacer(Modifier.height(Space.xxs))
            Note("Kept only on this phone (not in backups or online). If Android's notifications are off, a small card shows on Home instead.")
        }
    }
    item { RitualListCard() }
    item { MakeRitualCard() }
    item { RitualIdeasCard() }
    item { MinimumAdventureCard() }
}

@Composable
private fun RitualListCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val rs = RitualEngine.stateFlow.collectAsState().value.rituals
    HCard {
        CardTitle("Your rituals")
        if (rs.isEmpty()) Note("None yet. Nothing will ever remind you until you make one.")
        rs.forEach { r ->
            Spacer(Modifier.height(Space.xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.moment.emoji, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(Space.xs))
                Column(Modifier.weight(1f)) {
                    Text("${Rituals.what(r.moment).replaceFirstChar { it.uppercase() }} ${r.label}", style = MaterialTheme.typography.bodyMedium, color = C.Text)
                    Text("${Rituals.dayLetters(r.days)} · ${Rituals.hhmm(r.startMin)}–${Rituals.hhmm(r.endMin)}", style = MaterialTheme.typography.bodySmall, color = C.Muted)
                }
                StatusPill(
                    when { r.paused -> "Paused"; !r.on -> "Off"; else -> "On" },
                    if (r.active) Status.OK else Status.OFF,
                )
            }
            if (r.paused) Note("Paused after ${Rituals.MAX_IGNORES} nudges in a row went unanswered. Turn it back on any time.")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (r.paused) TextAction("Turn back on", { scope.launch { RitualEngine.resume(ctx, r.key) } })
                else TextAction(if (r.on) "Turn off" else "Turn on", { scope.launch { RitualEngine.setOn(ctx, r.key, !r.on) } })
                TextAction("Not today", { scope.launch { RitualEngine.notToday(ctx, r.key) } }, enabled = r.active)
                TextAction("Remove", { scope.launch { RitualEngine.remove(ctx, r.key) } }, danger = true)
            }
        }
    }
}

@Composable
private fun MakeRitualCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var off by remember { mutableStateOf<Set<Moment>>(emptySet()) }
    LaunchedEffect(Unit) { off = ctx.repo.prefs.get().ui.outMoments }
    val ms = Rituals.ALLOWED.filter { it !in off }
    var moment by rememberSaveable { mutableStateOf(Moment.QUICK) }
    var days by rememberSaveable { mutableStateOf(0) }
    var window by rememberSaveable { mutableStateOf(3) }
    var refusal by remember { mutableStateOf<String?>(null) }
    HCard {
        CardTitle("Make one", "Pick a hobby, the days and a window. The car and bedtime can't have one.")
        if (ms.isEmpty()) { Note("Every hobby that can have a ritual is switched off."); return@HCard }
        if (moment !in ms) moment = ms.first()
        ChoiceRow("Hobby", null, ms.map { "${it.emoji} ${Rituals.what(it)}" }, ms.indexOf(moment).coerceAtLeast(0)) { moment = ms[it] }
        ChoiceRow("Days", null, RitualsUi.DAY_CHOICES.map { it.first }, days) { days = it }
        ChoiceRow("When", null, RitualsUi.WINDOWS.map { "${it.first} ${Rituals.hhmm(it.second)}–${Rituals.hhmm(it.third)}" }, window) { window = it }
        refusal?.let { StatusPill(it, Status.WARN) }
        Spacer(Modifier.height(Space.xs))
        PrimaryButton("Add ritual", {
            scope.launch {
                val w = RitualsUi.WINDOWS[window]
                refusal = RitualEngine.add(ctx, moment, RitualsUi.DAY_CHOICES[days].second, w.second, w.third, RitualsUi.label(window, days))
            }
        })
    }
}

@Composable
private fun RitualIdeasCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var logs by remember { mutableStateOf<List<LogEntry>>(emptyList()) }
    var off by remember { mutableStateOf<Set<Moment>>(emptySet()) }
    var bed by remember { mutableStateOf<Int?>(22 * 60 + 30) }
    LaunchedEffect(Unit) {
        logs = ctx.repo.snapshotNow().logs
        val s = ctx.repo.prefs.get()
        off = s.ui.outMoments; bed = Rituals.bedCap(s.bedtimeEnabled, s.bedtimeHour * 60 + s.bedtimeMinute)
    }
    val state by RitualEngine.stateFlow.collectAsState()
    val ideas = Rituals.ideas(logs, state.rituals, System.currentTimeMillis(), RitualEngine.zone, off, bed)
    HCard {
        CardTitle("Ideas from your history", "When you really did each hobby in the last 60 days. Nothing changes until you tap.")
        if (ideas.isEmpty()) Note("No clear pattern yet (an idea needs real steps on at least ${Rituals.IDEA_MIN_DAYS} different days in the same window).")
        ideas.take(4).forEach { i ->
            Spacer(Modifier.height(Space.xs))
            Text("${i.moment.emoji} ${Rituals.what(i.moment).replaceFirstChar { it.uppercase() }} ${i.label} · ${Rituals.dayLetters(i.days)} ${Rituals.hhmm(i.startMin)}–${Rituals.hhmm(i.endMin)}", style = MaterialTheme.typography.bodyMedium, color = C.Text)
            Text(i.why, style = MaterialTheme.typography.bodySmall, color = C.Muted)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextAction("Make it a ritual", { scope.launch { RitualEngine.add(ctx, i.moment, i.days, i.startMin, i.endMin, i.label) } })
            }
        }
    }
}

@Composable
private fun MinimumAdventureCard() {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf<List<Item>>(emptyList()) }
    val state by RitualEngine.stateFlow.collectAsState()
    LaunchedEffect(state) { items = ctx.repo.snapshotNow().items }
    HCard {
        CardTitle("Minimum adventure", "The smallest real step of each current pick. It only counts once you log it: no XP, quest or reward comes from a reminder.")
        Rituals.ALLOWED.forEach { m ->
            val st = Rituals.step(m, items) ?: return@forEach
            Spacer(Modifier.height(Space.xxs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.emoji, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(Space.xs))
                Column(Modifier.weight(1f)) {
                    Text((st.item?.title ?: "") + if (st.fromQueue) " (first in Up next)" else "", style = MaterialTheme.typography.bodyMedium, color = C.Text)
                    Text(st.text, style = MaterialTheme.typography.bodySmall, color = C.Muted)
                }
            }
        }
    }
}

/** P7-02 (AC8): Home's in-app ritual card, only when Android's notifications are off and a ritual is due now. */
@Composable
fun RitualHomeCard(onOpenItem: (Long) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var card by remember { mutableStateOf<Rituals.Decision.Nudge?>(null) }
    LaunchedEffect(Unit) { card = runCatching { RitualEngine.inAppCard(ctx) }.getOrNull() }
    val d = card ?: return
    HCard {
        Text("${d.ritual.moment.emoji} ${d.title}", style = MaterialTheme.typography.titleSmall, color = C.Text)
        Text(d.text, style = MaterialTheme.typography.bodyMedium, color = C.Text)
        Text(d.why, style = MaterialTheme.typography.bodySmall, color = C.Faint)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            d.step.item?.let { i -> TextAction("Open", { scope.launch { RitualEngine.opened(ctx, d.ritual.key); card = null; onOpenItem(i.id) } }) }
            TextAction("Not today", { scope.launch { RitualEngine.notToday(ctx, d.ritual.key); card = null } })
        }
    }
}
