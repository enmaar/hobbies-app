package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import com.hobbies.tracker.ui.components.LocalMythicFrame
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.WeekSummary
import com.hobbies.tracker.data.Wellbeing
import com.hobbies.tracker.data.ScrollLearning
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.system.GoalFile
import com.hobbies.tracker.system.ScrollTime
import com.hobbies.tracker.system.WeekGoals
import kotlinx.coroutines.launch
import java.time.ZoneId
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.theme.C
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * The weekly recap. B24 (D81, D83): hobby time split into timed and estimated, the best moment, highlights, scrolling only
 * as Android measured it, the pop-up outcomes (B23) and one optional small goal. No "scrolling saved" guess.
 */
@Composable
fun WeekScreen(onBack: () -> Unit, onSwitch: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    val goals by remember { WeekGoals.state(ctx) }.collectAsState()
    val catches by remember { com.hobbies.tracker.system.ScrollCatches.state(ctx) }.collectAsState()
    var weeksBack by remember { mutableIntStateOf(0) }
    val tick = minuteTicker()
    val chips: @Composable () -> Unit = {
        if (Mythic.on) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp).selectableGroup()) {
            MythicChip("This week", weeksBack == 0) { weeksBack = 0 }
            MythicChip("Last week", weeksBack == 1) { weeksBack = 1 }
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            FilterChip(selected = weeksBack == 0, onClick = { weeksBack = 0 }, label = { Text("This week") })
            FilterChip(selected = weeksBack == 1, onClick = { weeksBack = 1 }, label = { Text("Last week") })
        }
    }
    // Restyle (D908): in a new skin Week, Month and Year are one Recap page with a switch (the same cards in Mythic panels).
    if (Mythic.on) {
        MythicPage("Recap", onBack) { top ->
            androidx.compose.runtime.CompositionLocalProvider(com.hobbies.tracker.ui.components.LocalMythicFrame provides true) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = top + 6.dp, bottom = 16.dp)) {
                    RecapTabs(RecapTabs.WEEK, onSwitch)
                    chips()
                    WeekBody(snap, settings, goals, catches, weeksBack, tick)
                }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().background(C.Bg).statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.Text) }
            Text("🗓️ Weekly recap", style = MaterialTheme.typography.headlineMedium, color = C.Text)
        }
        chips()
        WeekBody(snap, settings, goals, catches, weeksBack, tick)
    }
}

/** The week's cards (both looks). */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.WeekBody(
    snap: com.hobbies.tracker.data.Snapshot?, settings: Settings, goals: GoalFile?, catches: com.hobbies.tracker.data.CatchFile?,
    weeksBack: Int, tick: Long,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    run {
        val s = snap ?: return@run
        val zone = ZoneId.systemDefault()
        // P4-04 closeout (D117): recomputed every minute, so a record counts as soon as its time comes.
        val w = remember(s, settings, weeksBack, tick) { WeekSummary.of(s, settings, weeksBack) }
        val fmt = DateTimeFormatter.ofPattern("d MMM")
        Text("${w.start.format(fmt)} to ${w.end.format(fmt)}", color = C.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))

        WCard {
            WLabel("HOBBY TIME")
            Text(Progress.duration(w.minutes), color = C.Amber, fontSize = 40.sp, fontWeight = FontWeight.Bold)
            if (w.time.total > 0) Text(Wellbeing.timeLine(w.time).substringAfter(" · "), color = C.Muted, fontSize = 13.sp)
            val diff = w.minutes - w.minutesWeekBefore
            val vs = when {
                w.minutesWeekBefore == 0 && w.minutes == 0 -> "A quiet week. The next one is yours."
                w.minutesWeekBefore == 0 -> "Nothing logged the week before."
                diff >= 0 -> "▲ ${Progress.duration(diff)} more than the week before"
                else -> "▼ ${Progress.duration(-diff)} less than the week before"
            }
            Text(vs, color = if (diff >= 0 && w.minutes > 0) C.Done else C.Muted, fontSize = 13.sp)
        }
        Spacer(Modifier.height(12.dp))

        w.bestMoment?.let { m ->
            WCard {
                WLabel("BEST MOMENT OF THE WEEK")
                if (LocalMythicFrame.current) Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Text(m.emoji, fontSize = 30.sp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(m.label, color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("${Progress.duration(w.perMoment[m] ?: 0)} this week", color = C.Muted, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        WCard {
            WLabel("YOUR DAYS")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                (0..6).forEach { n ->
                    val d = w.start.plusDays(n.toLong())
                    val on = d in w.activeDays
                    val future = d.isAfter(LocalDate.now())
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.semantics(mergeDescendants = true) {
                        contentDescription = d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + ": " + when { on -> "hobby time"; d in s.frozenDays -> "saved by a streak freeze"; future -> "still to come"; else -> "no hobby time" }
                    }) {
                        Box(
                            Modifier.size(30.dp).clip(CircleShape).background(
                                when { on -> C.Violet; w.freezeUsed && d in s.frozenDays -> Color(0xFF8ECFFF); future -> Color(0x0FFFFFFF); else -> Color(0x22FFFFFF) }
                            ),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Text("✓", color = C.Bg, fontWeight = FontWeight.Bold) else if (d in s.frozenDays) Text("❄️", fontSize = 12.sp) }
                        Text(d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), color = C.Muted, fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "${w.activeDays.size} of 7 days" + (if (w.streak > 0) " · 🔥 ${w.streak} day streak" else "") + (if (w.freezeUsed) " · ❄️ a freeze saved your streak" else ""),
                color = C.Text, fontSize = 14.sp,
            )
        }
        Spacer(Modifier.height(12.dp))

        if (w.perMoment.isNotEmpty()) {
            WCard {
                WLabel("WHERE THE TIME WENT")
                Spacer(Modifier.height(8.dp))
                val top = (w.perMoment.values.maxOrNull() ?: 1).toFloat()
                w.perMoment.entries.sortedByDescending { it.value }.forEach { (m, min) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                        Text("${m.emoji} ${m.label}", color = C.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text(Progress.duration(min), color = C.Muted, fontSize = 13.sp)
                    }
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(C.Track)) {
                        Box(Modifier.fillMaxWidth(min / top).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(m.color)))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        val facts = w.highlights + listOfNotNull(
            w.audiobookChapters.takeIf { it > 0 }?.let { "🎧 $it audiobook chapters in total" },
            w.chapters.takeIf { it > 0 }?.let { "📖 $it manga chapters in total" },
            w.episodes.takeIf { it > 0 }?.let { "🌙 $it episodes in total" },
            w.gameHours.takeIf { it > 0.0 }?.let { "🎮 ${"%.1f".format(it)} hours of games in total" },
        )
        if (facts.isNotEmpty()) {
            WCard {
                WLabel("HIGHLIGHTS")
                Spacer(Modifier.height(6.dp))
                facts.forEach { Text(it, color = C.Text, fontSize = 14.sp, modifier = Modifier.padding(vertical = 3.dp)) }
            }
            Spacer(Modifier.height(12.dp))
        }

        // D81: scrolling only as Android measured it, and the pop-ups as counts and outcomes. Never "saved".
        WCard {
            WLabel("SCROLLING")
            Spacer(Modifier.height(4.dp))
            val from = Wellbeing.startOf(w.start, zone)
            val to = minOf(System.currentTimeMillis(), Wellbeing.startOf(w.end.plusDays(1), zone))
            val measured = remember(w.start, settings.scrollApps, tick) { ScrollTime.minutesBetween(ctx, settings.scrollApps, from, to) }
            Text(Wellbeing.scrollLine(measured, if (weeksBack == 0) "this week" else "that week", Wellbeing.scrollApproximate(from, System.currentTimeMillis())), color = C.Text, fontSize = 14.sp)
            if (measured == null) TextButton(onClick = { runCatching { ctx.startActivity(ScrollTime.settingsIntent()) } }) { Text("Allow usage access") }
            Spacer(Modifier.height(4.dp))
            Text(if (w.caught > 0) "${w.caught} scroll pop-up${if (w.caught == 1) "" else "s"} shown" else "No scroll pop-ups shown", color = C.Muted, fontSize = 13.sp)
            catches?.let { cf ->
                // B24-F02: outcomes over the whole history first, then this week's pop-ups.
                val (worked, total) = remember(cf, s.logs, tick, w.start) { Wellbeing.popupRate(cf.records, s.logs, System.currentTimeMillis(), from, Wellbeing.startOf(w.end.plusDays(1), zone)) }
                if (total > 0) Text("$worked of $total daytime pop-ups were followed by a hobby within 15 minutes", color = C.Muted, fontSize = 13.sp)
            }
            Text("Followed by doesn't mean caused by: these are counts, not proof.", color = C.Faint, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))

        // D83: one optional small goal. Phone-only, no reward, no reminder, no penalty.
        WCard {
            WLabel("A SMALL GOAL (OPTIONAL)")
            Spacer(Modifier.height(4.dp))
            val gf = goals ?: GoalFile()
            gf.forWeek(w.start.toString())?.let { g ->
                Wellbeing.goalResult(g, s.logs, zone)?.let { r ->
                    Text(if (weeksBack == 0) Wellbeing.goalLine(g, r) else Wellbeing.lastGoalLine(g, r), color = C.Text, fontSize = 14.sp)
                    // B24-F03: this week's kept goal can be cleared too (a finished week's goal stays as history).
                    if (weeksBack == 0) TextButton(onClick = { scope.launch { WeekGoals.clear(ctx, w.start.toString()) } }) { Text("Clear this week's goal") }
                    Spacer(Modifier.height(8.dp))
                }
            }
            if (weeksBack == 0) {
                val next = w.start.plusWeeks(1)
                val kept = gf.forWeek(next.toString())
                if (kept != null) {
                    Text("Next week: ${kept.text}", color = C.Text, fontSize = 14.sp)
                    TextButton(onClick = { scope.launch { WeekGoals.clear(ctx, next.toString()) } }) { Text("Clear goal") }
                } else {
                    val idea = Wellbeing.suggestGoal(w.activeDays.size, w.moments, s.items.filter { it.status == Status.ACTIVE }, settings.ui.outMoments, next)
                    Text("Idea for next week: ${idea.text}", color = C.Text, fontSize = 14.sp)
                    Text("Just a suggestion. No rewards or reminders, and it's fine to skip.", color = C.Faint, fontSize = 12.sp)
                    TextButton(onClick = { scope.launch { WeekGoals.keep(ctx, idea) } }) { Text("Keep this goal") }
                }
            } else if (gf.forWeek(w.start.toString()) == null) {
                Text("No goal was kept for that week.", color = C.Muted, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** A value that changes every minute, so time-based summaries (waiting pop-ups, the current week) refresh on their own. */
@Composable
fun minuteTicker(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 60_000L) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L)
            now = System.currentTimeMillis() / 60_000L
        }
    }
    return now
}


@Composable
private fun WCard(content: @Composable () -> Unit) {
    if (com.hobbies.tracker.ui.components.LocalMythicFrame.current) { com.hobbies.tracker.ui.components.HCard { content() }; return }
    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun WLabel(t: String) = Text(t, style = MaterialTheme.typography.labelSmall, color = C.Faint)
