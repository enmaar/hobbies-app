package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.hobbies.tracker.data.Wellbeing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.platform.LocalDensity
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
fun StatsScreen(padding: PaddingValues, onHall: () -> Unit = {}, onRecap: () -> Unit = {}, onWeek: () -> Unit = {}, onYear: () -> Unit = {}) {
    val ctx = LocalContext.current
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    val catches by remember { com.hobbies.tracker.system.ScrollCatches.state(ctx) }.collectAsState()
    val s = snap ?: return
    // B24 (D82): one period switch drives the summary and the breakdown; everything refreshes every minute and whenever
    // the logs change (contents, not only their number).
    var period by remember { mutableStateOf(Wellbeing.Period.WEEK) }
    val tick = minuteTicker()
    val zone = java.time.ZoneId.systemDefault()
    val today = remember(tick) { LocalDate.now() }
    val sum = remember(s.items, s.logs, period, today, tick) { Wellbeing.summary(period, s.items, s.logs, today, zone) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Text("Your stats", style = MaterialTheme.typography.headlineMedium, color = C.Text) }
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Wellbeing.Period.entries.forEachIndexed { i, p ->
                    SegmentedButton(selected = period == p, onClick = { period = p }, shape = SegmentedButtonDefaults.itemShape(i, Wellbeing.Period.entries.size)) { Text(p.label, maxLines = 1) }
                }
            }
        }
        item {
            // D81: hobby time (timed / estimated) and, apart from it, scrolling as Android measured it.
            Card {
                Label(when (period) { Wellbeing.Period.WEEK -> "THIS WEEK"; Wellbeing.Period.MONTH -> "THIS MONTH"; Wellbeing.Period.YEAR -> "THIS YEAR"; Wellbeing.Period.ALL -> "ALL TIME" })
                Spacer(Modifier.height(6.dp))
                Text(Progress.duration(sum.time.total), color = C.Text, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                Text(if (sum.time.total == 0) "No hobby time logged yet" else Wellbeing.timeLine(sum.time).substringAfter(" · "), color = C.Muted, fontSize = 13.sp)
                Text("Hobbies on ${sum.activeDays} of ${sum.daysSoFar} days · ${sum.finished} finished", color = C.Muted, fontSize = 13.sp)
                if (period == Wellbeing.Period.WEEK || period == Wellbeing.Period.MONTH) {
                    val measured = remember(period, today, settings.scrollApps, tick) {
                        com.hobbies.tracker.system.ScrollTime.minutesBetween(ctx, settings.scrollApps, Wellbeing.startOf(sum.range.start, zone))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(Wellbeing.scrollLine(measured, if (period == Wellbeing.Period.WEEK) "this week" else "this month", Wellbeing.scrollApproximate(Wellbeing.startOf(sum.range.start, zone), System.currentTimeMillis())), color = C.Faint, fontSize = 12.sp)
                }
            }
        }
        item {
            val w = remember(s, settings, today, tick) { com.hobbies.tracker.data.WeekSummary.of(s, settings) }
            ShortcutCard(
                "🗓️", "Weekly recap",
                (w.bestMoment?.let { "Best moment so far: ${it.emoji} ${it.label} · " } ?: "") + "${w.activeDays.size} of 7 days. Tap for highlights and a small goal.",
                C.Violet, Modifier.fillMaxWidth(), onWeek,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShortcutCard(if (com.hobbies.tracker.museum.Museum.enabled) "🏛" else "🏆", if (com.hobbies.tracker.museum.Museum.enabled) "Museum" else "Hall of fame", "${s.finished()} finished", C.Amber, Modifier.weight(1f), onHall)
                ShortcutCard("📅", "Monthly recap", com.hobbies.tracker.data.YearReview.monthName(java.time.YearMonth.from(s.gameDayOf(System.currentTimeMillis()))), C.Rose, Modifier.weight(1f), onRecap)
            }
        }
        // P6-10: the year in review (D266-D268).
        item {
            ShortcutCard("🏮", "Year in review", "Your year as twelve lanterns, yearly goals, monthly tales and a card to share.", C.Amber, Modifier.fillMaxWidth(), onYear)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BigStat("🔥", "${s.currentStreak}", "day streak" + com.hobbies.tracker.rpg.DayWins.tierOf(s.currentStreak).let { if (it.emoji.isEmpty()) "" else " ${it.emoji}" }, C.Amber, Modifier.weight(1f))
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
                        Text("${Progress.duration(s.today.sumOf { it.minutes })} of hobbies today", color = C.Muted, fontSize = 13.sp)
                        if (s.freezeUsedThisWeek) Text("❄️ A streak freeze saved your streak this week", color = Color(0xFF8ECFFF), fontSize = 13.sp)
                    }
                    GoalRing(s.momentsToday, settings.dailyGoal)
                }
            }
        }
        item {
            Card {
                Label("TIME PER MOMENT · " + period.label.uppercase())
                Spacer(Modifier.height(8.dp))
                val top = (sum.perMoment.values.maxOrNull() ?: 0).coerceAtLeast(1)
                Moment.entries.forEach { m ->
                    val v = sum.perMoment[m] ?: 0
                    Row(Modifier.padding(vertical = 6.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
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
                if (sum.topTitles.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Label("TOP TITLES")
                    sum.topTitles.forEachIndexed { n, t ->
                        Row(Modifier.padding(vertical = 4.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                            Text("${n + 1}.", color = C.Faint, fontSize = 13.sp, modifier = Modifier.width(24.dp))
                            // P7-09e (A11Y-11): with large text a long title gets a second line instead of a cut after a few letters.
                            Text("${t.moment.emoji} ${t.title}", color = C.Text, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = titleMaxLines(LocalDensity.current.fontScale), overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(Progress.duration(t.minutes), color = C.Muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        // B23 (D80): what the scroll catcher's pop-ups were followed by (phone-only history; nothing shown while empty and off).
        // B24 (deferred B23 item): recomputed every minute (waiting pop-ups finish) and on any change to the logs.
        if (catches != null && (catches!!.records.isNotEmpty() || catches!!.learn)) item {
            val weekStart = LocalDate.now().with(java.time.DayOfWeek.MONDAY).atStartOfDay(zone).toInstant().toEpochMilli()
            val sc = remember(catches, s.logs, tick) { com.hobbies.tracker.data.ScrollLearning.summary(catches!!.records, s.logs, System.currentTimeMillis(), weekStart) }
            Card {
                Label("SCROLL CATCHER")
                Spacer(Modifier.height(6.dp))
                val lines = com.hobbies.tracker.data.ScrollLearning.lines(sc)
                Text(lines.first(), color = C.Text, fontSize = if (sc.enough) 16.sp else 14.sp, fontWeight = if (sc.enough) FontWeight.Bold else FontWeight.Normal)
                lines.drop(1).forEach { Text(it, color = C.Muted, fontSize = 13.sp) }
                if (settings.choseHobby > 0) Text("You tapped a hobby on ${settings.choseHobby} pop-ups in total.", color = C.Muted, fontSize = 13.sp)
                if (!catches!!.learn) Text("Learning from pop-ups is off (Settings › Scroll catcher).", color = C.Faint, fontSize = 12.sp)
            }
        }
        item { Card { Label("YOUR LAST 20 WEEKS"); Spacer(Modifier.height(10.dp)); Heatmap(s, today, tick) } }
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
                val days = (13 downTo 0).map { today.minusDays(it.toLong()) }
                val mins = remember(s.logs, today, tick) { days.map { s.minutesOn(it) } }
                val max = (mins.maxOrNull() ?: 0).coerceAtLeast(30)
                val desc = remember(mins) { Wellbeing.barsDescription(days.zip(mins).toMap()) }
                Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = desc }) {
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
    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface, modifier = modifier.clip(RoundedCornerShape(22.dp)).clickable(role = Role.Button, onClick = onClick)) { // P7-09e (A11Y-5)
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

/**
 * Calendar heatmap: one square per day, coloured by that day's main moment, brighter with more time. B24 (D82): month
 * labels on top, Mon / Wed / Fri on the left, a less-to-more legend and a screen-reader description.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Heatmap(s: Snapshot, today: LocalDate, tick: Any? = null) {
    val weeks = 20
    val start = today.minusDays(today.dayOfWeek.value.toLong() - 1).minusWeeks(weeks - 1L)
    val data = remember(s.logs, today, tick) {
        (0 until weeks * 7).map { start.plusDays(it.toLong()) }.filter { !it.isAfter(today) }.associateWith { d -> s.momentsOn(d) }
    }
    val desc = remember(data) { Wellbeing.heatmapDescription(data.mapValues { it.value.values.sum() }, weeks) }
    // P7-09e (A11Y-11): the weekday column grows with the text size (up to 2×), so "Mon" is not clipped. The grid's height
    // follows its cells (worked out from the width), and each weekday label sits on its own row, at any text size.
    val scale = heatScale(LocalDensity.current.fontScale)
    val labelW = 30.dp * scale
    val gap = 3.dp
    val labelLine = with(LocalDensity.current) { 9.sp.toDp() } * 1.4f
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = desc }) {
        // Month labels: the month's short name above the first week that starts in it.
        Row(Modifier.fillMaxWidth().padding(start = labelW)) {
            (0 until weeks).forEach { col ->
                val monday = start.plusWeeks(col.toLong())
                val first = col == 0 || monday.month != monday.minusWeeks(1).month
                Text(
                    if (first) monday.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()) else "",
                    color = C.Faint, fontSize = 10.sp, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f),
                )
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cell = heatCell(maxWidth - labelW, weeks, gap)
            val gridH = cell * 7 + gap * 6
            // Room for the Monday label when it is taller than its row (large text), so it never covers the month names.
            Row(Modifier.padding(top = 2.dp + ((labelLine - cell) / 2).coerceAtLeast(0.dp))) {
                Box(Modifier.width(labelW).height(gridH)) {
                    listOf(0, 2, 4).forEach { r ->
                        Text(
                            java.time.DayOfWeek.of(r + 1).getDisplayName(TextStyle.SHORT, Locale.getDefault()), color = C.Faint, fontSize = 9.sp, maxLines = 1, softWrap = false,
                            modifier = Modifier.offset(y = (cell + gap) * r).height(cell).wrapContentHeight(Alignment.CenterVertically, unbounded = true),
                        )
                    }
                }
                Canvas(Modifier.weight(1f).height(gridH)) {
                    val gapPx = gap.toPx()
                    val cellPx = minOf((size.width - gapPx * (weeks - 1)) / weeks, (size.height - gapPx * 6) / 7)
                    data.forEach { (d, moments) ->
                        val idx = java.time.temporal.ChronoUnit.DAYS.between(start, d).toInt()
                        val col = idx / 7; val row = idx % 7
                        val x = col * (cellPx + gapPx); val y = row * (cellPx + gapPx)
                        val total = moments.values.sum()
                        val color = if (total == 0) Color(0x14FFFFFF) else {
                            val top = moments.maxByOrNull { it.value }!!.key
                            Color(top.color).copy(alpha = heatAlpha(total))
                        }
                        drawRoundRect(color, Offset(x, y), Size(cellPx, cellPx), CornerRadius(cellPx / 4))
                        if (d in s.frozenDays) drawRoundRect(Color(0xFF8ECFFF), Offset(x, y), Size(cellPx, cellPx), CornerRadius(cellPx / 4), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    // Less → more: the same brightness steps as the squares (0, 30 min, 1 h, 2 h+).
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Less", color = C.Faint, fontSize = 12.sp)
        Spacer(Modifier.width(4.dp))
        listOf(0, 30, 60, 120).forEach { m ->
            Box(Modifier.padding(horizontal = 2.dp).size(10.dp).clip(RoundedCornerShape(2.dp)).background(if (m == 0) Color(0x14FFFFFF) else C.Violet.copy(alpha = heatAlpha(m))))
        }
        Spacer(Modifier.width(4.dp))
        Text("More", color = C.Faint, fontSize = 12.sp)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(Color.Transparent).border(1.dp, Color(0xFF8ECFFF), RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(4.dp))
        Text("freeze", color = C.Faint, fontSize = 12.sp)
    }
    Spacer(Modifier.height(6.dp))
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

/** P7-09e (A11Y-11): top-title lines: one at normal text sizes, two from 1.3× text. */
internal fun titleMaxLines(fontScale: Float): Int = if (fontScale >= 1.3f) 2 else 1

/** P7-09e (A11Y-11): one heatmap square for [width] (the grid's width), [weeks] columns and [gap] between them. */
internal fun heatCell(width: androidx.compose.ui.unit.Dp, weeks: Int, gap: androidx.compose.ui.unit.Dp): androidx.compose.ui.unit.Dp =
    ((width - gap * (weeks - 1)) / weeks).coerceAtLeast(1.dp)

/** P7-09e (A11Y-11): how much the heatmap's weekday column and height grow with the text size (1× to 2×). */
internal fun heatScale(fontScale: Float): Float = if (fontScale.isNaN()) 1f else fontScale.coerceIn(1f, 2f)

private fun heatAlpha(minutes: Int) = 0.35f + (minutes / 120f).coerceAtMost(1f) * 0.65f
