package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Achievements
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.components.glow
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun StatsScreen(padding: PaddingValues, onHall: () -> Unit = {}, onRecap: () -> Unit = {}, onWeek: () -> Unit = {}) {
    val ctx = LocalContext.current
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    val catches by remember { com.hobbies.tracker.system.ScrollCatches.state(ctx) }.collectAsState()
    val s = snap ?: return
    var range by remember { mutableIntStateOf(0) } // 0 week, 1 month, 2 all

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Text("Your stats", style = MaterialTheme.typography.headlineMedium, color = C.Text) }
        item {
            val w = com.hobbies.tracker.data.WeekSummary.of(s, settings)
            ShortcutCard(
                "🗓️", "This week: ${Progress.duration(w.minutes)} of hobbies",
                if (w.caught > 0) "${w.caught} scrolls caught · about ${Progress.duration(w.scrollMinutesSaved)} saved. Tap for your weekly recap."
                else "${w.activeDays.size} of 7 days so far. Tap for your weekly recap.",
                C.Violet, Modifier.fillMaxWidth(), onWeek,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShortcutCard("🏆", "Hall of fame", "${s.finished()} finished", C.Amber, Modifier.weight(1f), onHall)
                ShortcutCard("📅", "Monthly recap", java.time.LocalDate.now().month.getDisplayName(TextStyle.FULL, Locale.getDefault()), C.Rose, Modifier.weight(1f), onRecap)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigStat("🔥", "${s.currentStreak}", "day streak", C.Amber, Modifier.weight(1f))
                BigStat("🏅", "${s.bestStreak}", "best streak", C.Rose, Modifier.weight(1f))
                BigStat("🏁", "${s.finished()}", "finished", Color(0xFF7BE495), Modifier.weight(1f))
            }
        }
        item {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Label("TODAY")
                        Text("${s.momentsToday} of ${settings.dailyGoal} moments", color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("${Progress.duration(s.today.sumOf { it.minutes })} of hobbies instead of scrolling", color = C.Muted, fontSize = 13.sp)
                    }
                    GoalRing(s.momentsToday, settings.dailyGoal)
                }
            }
        }
        item {
            Card {
                Label("WON BACK FROM SCROLLING")
                Spacer(Modifier.height(6.dp))
                Text(Progress.duration(s.totalMinutes), color = C.Text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text("of hobbies in total" + if (settings.choseHobby > 0) " · ${settings.choseHobby}× picked a hobby over scrolling" else "", color = C.Muted, fontSize = 13.sp)
                if (s.freezeUsedThisWeek) Text("❄️ A streak freeze saved your streak this week", color = Color(0xFF8ECFFF), fontSize = 13.sp)
            }
        }
        // B23 (D80): what the scroll catcher's pop-ups were followed by (phone-only history; nothing shown while empty and off).
        if (catches != null && (catches!!.records.isNotEmpty() || catches!!.learn)) item {
            val now = System.currentTimeMillis()
            val weekStart = LocalDate.now().with(java.time.DayOfWeek.MONDAY).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val sum = remember(catches, s.logs.size) { com.hobbies.tracker.data.ScrollLearning.summary(catches!!.records, s.logs, now, weekStart) }
            Card {
                Label("SCROLL CATCHER")
                Spacer(Modifier.height(6.dp))
                val lines = com.hobbies.tracker.data.ScrollLearning.lines(sum)
                Text(lines.first(), color = C.Text, fontSize = if (sum.enough) 16.sp else 14.sp, fontWeight = if (sum.enough) FontWeight.Bold else FontWeight.Normal)
                lines.drop(1).forEach { Text(it, color = C.Muted, fontSize = 13.sp) }
                if (!catches!!.learn) Text("Learning from pop-ups is off (Settings › Scroll catcher).", color = C.Faint, fontSize = 12.sp)
            }
        }
        item { Card { Label("YOUR LAST 20 WEEKS"); Spacer(Modifier.height(10.dp)); Heatmap(s) } }
        if (settings.milestones.isNotEmpty()) item {
            Card {
                Label("MILESTONES")
                Spacer(Modifier.height(6.dp))
                settings.milestones.sortedByDescending { it.substringBefore('|').toLongOrNull() ?: 0L }.take(8).forEach { m ->
                    val parts = m.split('|', limit = 3)
                    if (parts.size == 3) Row(Modifier.padding(vertical = 4.dp)) {
                        Text(parts[1], modifier = Modifier.width(28.dp))
                        Text(parts[2], color = C.Text, fontSize = 14.sp)
                    }
                }
            }
        }
        item {
            Card {
                Label("LAST 14 DAYS")
                Spacer(Modifier.height(12.dp))
                val days = (13 downTo 0).map { LocalDate.now().minusDays(it.toLong()) }
                val mins = days.map { s.minutesOn(it) }
                val max = (mins.maxOrNull() ?: 0).coerceAtLeast(30)
                Canvas(Modifier.fillMaxWidth().height(120.dp)) {
                    val gap = 6.dp.toPx()
                    val w = (size.width - gap * 13) / 14
                    mins.forEachIndexed { n, m ->
                        val h = (m.toFloat() / max) * size.height
                        val x = n * (w + gap)
                        drawRoundRect(Color(0x14FFFFFF), Offset(x, 0f), Size(w, size.height), CornerRadius(w / 2))
                        if (m > 0) drawRoundRect(
                            Brush.verticalGradient(listOf(C.Rose, C.Violet), startY = size.height - h, endY = size.height),
                            Offset(x, size.height - h), Size(w, h), CornerRadius(w / 2),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth()) {
                    days.forEachIndexed { n, d ->
                        Text(
                            if (n % 2 == 1) "" else d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                            color = C.Faint, fontSize = 12.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
        }
        item {
            Card {
                Label("TIME PER HOBBY")
                Spacer(Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("Week", "Month", "All time").forEachIndexed { i, l ->
                        SegmentedButton(selected = range == i, onClick = { range = i }, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text(l) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                val days = when (range) { 0 -> 7; 1 -> 30; else -> null }
                val per = Moment.entries.associateWith { s.minutesBy(it, days) }
                val top = (per.values.maxOrNull() ?: 0).coerceAtLeast(1)
                Moment.entries.forEach { m ->
                    val v = per[m] ?: 0
                    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(m.emoji, modifier = Modifier.width(28.dp))
                        Column(Modifier.weight(1f)) {
                            Row { Text(m.label, color = C.Text, fontSize = 13.sp, modifier = Modifier.weight(1f)); Text(Progress.duration(v), color = C.Muted, fontSize = 13.sp) }
                            Spacer(Modifier.height(4.dp))
                            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(Color(0x14FFFFFF))) {
                                if (v > 0) Box(Modifier.fillMaxWidth(v.toFloat() / top).height(8.dp).clip(RoundedCornerShape(50)).background(m.accent))
                            }
                        }
                    }
                }
            }
        }
        item {
            Card {
                Label("FINISHED")
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf(MediaType.AUDIOBOOK to "🎧", MediaType.EBOOK to "📚", MediaType.MANGA to "📖", MediaType.GAME to "🎮", MediaType.ANIME to "🌸", MediaType.SERIES to "📺").forEach { (t, e) ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(e, fontSize = 22.sp)
                            Text("${s.finished(t)}", color = C.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(t.label, color = C.Faint, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Achievements", style = MaterialTheme.typography.titleLarge, color = C.Text, modifier = Modifier.weight(1f))
                Text("${Achievements.all.count { it.unlocked(s) }} / ${Achievements.all.size}", color = C.Muted)
            }
        }
        Achievements.all.chunked(2).forEach { pair ->
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { a ->
                        val done = a.unlocked(s)
                        Surface(shape = RoundedCornerShape(20.dp), color = if (done) Color(0xFF2A2036) else C.Surface, modifier = Modifier.weight(1f).then(if (done) Modifier.glow(C.Amber, 6.dp, 0.25f) else Modifier)) {
                            Column(Modifier.padding(14.dp)) {
                                Text(a.emoji, fontSize = 28.sp, modifier = Modifier.alpha(if (done) 1f else 0.35f))
                                Spacer(Modifier.height(6.dp))
                                Text(a.title, color = if (done) C.Text else C.Muted, fontWeight = FontWeight.Bold)
                                Text(a.description, color = C.Faint, fontSize = 12.sp, minLines = 2)
                                Spacer(Modifier.height(8.dp))
                                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(Color(0x14FFFFFF))) {
                                    Box(Modifier.fillMaxWidth(a.progress(s).toFloat().coerceAtLeast(0.01f)).height(4.dp).background(if (done) C.Amber else C.Violet.copy(alpha = 0.6f)))
                                }
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun Label(t: String) = Text(t, style = MaterialTheme.typography.labelSmall, color = C.Faint)

@Composable
private fun BigStat(emoji: String, value: String, label: String, color: Color, modifier: Modifier) {
    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface, modifier = modifier) {
        Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(40.dp).glow(color, 8.dp, 0.35f), contentAlignment = Alignment.Center) { Text(emoji, fontSize = 24.sp) }
            Text(value, color = C.Text, fontWeight = FontWeight.Bold, fontSize = 24.sp)
            Text(label, color = C.Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ShortcutCard(emoji: String, title: String, sub: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface, modifier = modifier.clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).glow(color, 8.dp, 0.35f), contentAlignment = Alignment.Center) { Text(emoji, fontSize = 22.sp) }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, color = C.Text, fontWeight = FontWeight.Bold)
                Text(sub, color = C.Muted, fontSize = 12.sp)
            }
        }
    }
}

/** Calendar heatmap: one square per day, coloured by that day's main moment, brighter with more time. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Heatmap(s: Snapshot) {
    val weeks = 20
    val today = LocalDate.now()
    val start = today.minusDays(today.dayOfWeek.value.toLong() - 1).minusWeeks(weeks - 1L)
    val data = remember(s.logs.size) {
        (0 until weeks * 7).map { start.plusDays(it.toLong()) }.associateWith { d -> s.momentsOn(d) }
    }
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val gap = 3.dp.toPx()
        val cell = minOf((size.width - gap * (weeks - 1)) / weeks, (size.height - gap * 6) / 7)
        data.forEach { (d, moments) ->
            val idx = java.time.temporal.ChronoUnit.DAYS.between(start, d).toInt()
            val col = idx / 7; val row = idx % 7
            if (d.isAfter(today)) return@forEach
            val x = col * (cell + gap); val y = row * (cell + gap)
            val total = moments.values.sum()
            val color = if (total == 0) Color(0x14FFFFFF) else {
                val top = moments.maxByOrNull { it.value }!!.key
                Color(top.color).copy(alpha = (0.35f + (total / 120f).coerceAtMost(1f) * 0.65f))
            }
            drawRoundRect(color, Offset(x, y), Size(cell, cell), CornerRadius(cell / 4))
            if (d in s.frozenDays) drawRoundRect(Color(0xFF8ECFFF), Offset(x, y), Size(cell, cell), CornerRadius(cell / 4), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
        }
    }
    Spacer(Modifier.height(8.dp))
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Moment.entries.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(m.accent))
                Spacer(Modifier.width(4.dp))
                Text(m.label, color = C.Faint, fontSize = 12.sp)
            }
        }
    }
}
