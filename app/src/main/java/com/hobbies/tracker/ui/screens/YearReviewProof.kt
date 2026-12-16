package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.YearReview
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PageScaffold
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * P6-10 proof (early design §3, D266-D268), Hobbies Test only: the year in review on one page, built from the history
 * every time it opens, READ ONLY. It never saves, syncs, pays or sends anything: no share button, no reward, no goal
 * change. "Demo year" swaps in a made-up year (no owner data) so the page also shows on an empty test phone; all
 * recordings and screenshots use it. The real app never shows this page.
 */
object YearProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST
    var demo by mutableStateOf(false)
    var year by mutableIntStateOf(0)        // 0 = this year
    var month by mutableIntStateOf(0)       // 1..12; 0 = the best month (or this month)
    /** Test hook only: the card to scroll to (-1 = none). */
    var scrollTo by mutableIntStateOf(-1)
    var parts by mutableStateOf(YearReview.Part.entries.filter { it.default }.toSet())
    /** Frames of the year path painted (tests), the lanterns lit in the last frame, and the last review shown. */
    var frames = 0L; internal set
    var lit = 0; internal set
    var shown: YearReview.Review? = null; internal set
    var shareShown: String = ""; internal set
}

@Composable
fun YearReviewProofScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val hero by ctx.rpgStore.state.collectAsState()
    val tick = minuteTicker()
    val zone = remember { ZoneId.systemDefault() }
    val s = snap
    val demo = YearProof.demo
    val now = remember(s, tick, demo) { System.currentTimeMillis() }
    val today = s?.gameDayOf(now) ?: LocalDate.now(zone)
    val year = YearProof.year.takeIf { it > 0 } ?: today.year
    val dayOf: (Long) -> LocalDate = remember(s, demo) {
        if (demo || s == null) { t -> java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate() } else s::gameDayOf
    }
    val src = remember(s, demo, year, now) { if (demo) YearReview.Demo.build(year, zone, now) else (s?.items.orEmpty() to s?.logs.orEmpty()) }
    val (items, logs) = src
    val years = remember(s, demo, today) { if (demo) listOf(today.year, today.year - 1) else YearReview.years(items, logs, now, today, dayOf) }
    val records = remember(hero, demo) { if (demo) emptyList() else hero?.stable?.runs?.values?.flatMap { it.records }.orEmpty() }
    val r = remember(src, year, now, records) { YearReview.of(year, items, logs, now, today, dayOf, records) }
    YearProof.shown = r
    val goals = remember(hero, src, year, now) { YearReview.yearGoals(year, if (demo) YearReview.Demo.goals(year) else hero?.stable?.goals.orEmpty(), items, logs, today, dayOf, now) }
    val notes = remember(src) { items.mapNotNull { i -> i.note?.let { i.id to it } }.toMap() }
    val selected = YearProof.month.takeIf { it in 1..12 } ?: r.bestMonth?.monthValue ?: today.monthValue
    // Test hook only: scroll the page to a card (the emulator check takes its screenshots this way, without swipes).
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(YearProof.scrollTo) { YearProof.scrollTo.takeIf { it >= 0 }?.let { runCatching { list.scrollToItem(it) } } }
    PageScaffold("Year in review", onBack, list) {
        if (!YearProof.allowed) return@PageScaffold
        if (s == null) { item { Note("Loading your history…") }; return@PageScaffold }
        item {
            Note("Hobbies Test proof of the yearly review (P6-10). It reads your history and never saves, syncs, pays or sends anything.", color = C.Faint)
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                Chip("My history", !demo) { YearProof.demo = false; YearProof.month = 0 }
                Chip("Demo year", demo) { YearProof.demo = true; YearProof.month = 0 }
                Spacer(Modifier.width(8.dp))
                years.forEach { y -> Chip("$y", y == year) { YearProof.year = if (y == today.year) 0 else y; YearProof.month = 0 } }
            }
        }
        item {
            YearPath(r, selected) { YearProof.month = it }
            // The same choice without the picture (TalkBack, review F3): one chip per month.
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp)) {
                r.months.forEach { m -> Chip(m.month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()), m.month.monthValue == selected) { YearProof.month = m.month.monthValue } }
            }
        }
        item { SummaryCard(r) }
        item { MonthsCard(r, selected) }
        item { GoalsYearCard(goals, demo) }
        item { TitlesCard(r) }
        item { MonthTaleCard(r.months[selected - 1]) }
        item { ShareCard(r, notes) }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ------------------------------------------------------------------------------------------ the year path (HD-2D)

private val MONTH_HUES = listOf(0xFF8EA2FF, 0xFF9DB4FF, 0xFF9BE38B, 0xFF7BE495, 0xFF5EEAD4, 0xFFFFD27A, 0xFFFFB454, 0xFFFF9F5A, 0xFFFF7AB6, 0xFFE58BFF, 0xFFA78BFA, 0xFF8EA2FF)

/** Where lantern [i] (0..11) stands on the winding path, as fractions of the picture. */
private fun lanternAt(i: Int): Offset {
    val t = i / 11f
    val x = 0.08f + 0.84f * t
    val y = 0.80f - 0.38f * t + 0.07f * sin(t * PI.toFloat() * 3f)
    return Offset(x, y)
}

/**
 * Twelve lanterns on a winding path through a dusk valley, one per month; the brighter a lantern, the more time that
 * month. HD-2D in code (style 2026-12-09): hazy far layers, parallax drift, light rays,
 * fireflies, a warm grade and a vignette. Motion Off gives one still frame; Calm (also used in the car) moves slowly.
 * Tap a lantern (or a month chip below) to open its month.
 */
@Composable
private fun YearPath(r: YearReview.Review, selected: Int, onPick: (Int) -> Unit) {
    val motion = LocalMotion.current
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(motion) {
        if (motion == MotionLevel.OFF) return@LaunchedEffect
        val speed = if (motion == MotionLevel.CALM) 0.4f else 1f
        var last = 0L
        // Capped like the Hero scene (SceneMotion.FPS), so the page never redraws faster than it needs to.
        while (true) withFrameNanos { n ->
            if (com.hobbies.tracker.rpg.SceneMotion.frameDue(n, last)) { if (last != 0L) t += (n - last) / 1e9f * speed; last = n }
        }
    }
    val max = (r.months.maxOfOrNull { it.total } ?: 0).coerceAtLeast(1)
    val glow = r.months.map { if (it.total == 0) 0f else 0.25f + 0.75f * sqrt(it.total.toFloat() / max) }
    val desc = "Your year as twelve lanterns: " + r.months.joinToString("; ") { "${it.month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${Progress.duration(it.total)}" }
    Box(
        Modifier.fillMaxWidth().height(250.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF120D1C))
            .semantics { contentDescription = desc },
    ) {
        // Far layers with an atmospheric haze for depth (sky, moon glow, mountains). No live blur: a blur layer redrawn every
        // frame stalled the emulator's software renderer (first emulator run), and it costs battery on a phone too.
        Spacer(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { p ->
                        val best = (0..11).minByOrNull { i -> val a = lanternAt(i); val dx = a.x * size.width - p.x; val dy = a.y * size.height - p.y; dx * dx + dy * dy }
                        if (best != null) onPick(best + 1)
                    }
                }
                // Every gradient is built once per size (cache); a frame only moves and fades them. Building new gradient
                // shaders every frame made the emulator's software GPU run out and stop (three emulator runs).
                .drawWithCache {
                    val brushes = PathBrushes(size)
                    onDrawBehind {
                        farLayers(t, brushes)
                        nearLayers(t, glow, selected, brushes)
                        YearProof.frames++
                        YearProof.lit = glow.count { it > 0f }
                    }
                },
        )
        Text(
            "${r.year}", color = Color(0xFFFFE9C2), fontSize = 30.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
        )
        Text(
            Progress.duration(r.total) + " · " + r.activeDays + " days", color = Color(0xCCFFE9C2), fontSize = 13.sp,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 54.dp),
        )
    }
}

/** The year path's gradients, made once for a picture size. Glows and fireflies are drawn at the origin and moved/scaled. */
private class PathBrushes(sz: Size) {
    val w = sz.width
    val h = sz.height
    val k = h / 260f
    val moon = Offset(w * 0.78f, h * 0.30f)
    val sky = Brush.verticalGradient(listOf(Color(0xFF2A1B4A), Color(0xFF6B3A5E), Color(0xFFE0875A)), 0f, h * 0.75f)
    val moonGlow = Brush.radialGradient(listOf(Color(0x88FFD9A0), Color(0x00FFD9A0)), moon, h * 0.6f)
    val haze = Brush.verticalGradient(listOf(Color(0x00E0875A), Color(0x33E0875A), Color(0x00E0875A)), h * 0.35f, h * 0.75f)
    /** One unit glow per month colour (radius 1 at the origin): drawn scaled and faded per frame. */
    val glows = MONTH_HUES.map { Brush.radialGradient(listOf(Color(it).copy(alpha = 0.6f), Color(it).copy(alpha = 0f)), Offset.Zero, 1f) }
    val firefly = Brush.radialGradient(listOf(Color(0xFFFFF2A8), Color(0x00FFF2A8)), Offset.Zero, 1f)
    val edges = Brush.verticalGradient(listOf(Color(0x66000000), Color(0x00000000), Color(0x00000000), Color(0x88000000)), 0f, h)
    val vignette = Brush.radialGradient(listOf(Color(0x00000000), Color(0x77000000)), Offset(w / 2, h / 2), max(w, h) * 0.75f)
    val road = Path().apply { (0..11).forEach { i -> val a = lanternAt(i); if (i == 0) moveTo(a.x * w, a.y * h + 14f * k) else lineTo(a.x * w, a.y * h + 14f * k) } }
}

/** A glow of [brush] (unit radius at the origin) at [c] with radius [r] and opacity [a]. */
private fun DrawScope.glowAt(brush: Brush, c: Offset, r: Float, a: Float) {
    if (r <= 0f || a <= 0f) return
    withTransform({ translate(c.x, c.y); scale(r, r, Offset.Zero) }) { drawCircle(brush, 1f, Offset.Zero, alpha = a.coerceIn(0f, 1f)) }
}

private fun DrawScope.farLayers(t: Float, b: PathBrushes) {
    val w = b.w; val h = b.h
    drawRect(b.sky)
    drawCircle(b.moonGlow, h * 0.6f, b.moon)
    drawCircle(Color(0xFFFFE6B8), h * 0.07f, b.moon)
    fun ridge(base: Float, amp: Float, freq: Float, drift: Float, color: Color) {
        val p = Path().apply {
            moveTo(0f, h)
            var x = 0f
            while (x <= w + 12f) {
                val u = (x / w) * freq + drift
                lineTo(x, h * base - h * amp * (0.6f * sin(u * 2.1f) + 0.4f * sin(u * 5.3f + 1.3f)))
                x += 12f
            }
            lineTo(w, h); close()
        }
        drawPath(p, color)
    }
    ridge(0.52f, 0.10f, 3f, t * 0.010f, Color(0xFF4A2F5C))
    ridge(0.62f, 0.08f, 4f, t * 0.022f, Color(0xFF3A2550))
    // Haze: the far valley fades into the warm dusk light (depth without a blur pass).
    drawRect(b.haze)
}

private fun DrawScope.nearLayers(t: Float, glow: List<Float>, selected: Int, b: PathBrushes) {
    val w = b.w; val h = b.h; val k = b.k; val o = b.moon
    // Light rays from the moon, falling down to the left (slow sway).
    for (n in 0 until 4) {
        val a = 2.0f + n * 0.22f + 0.03f * sin(t * 0.4f + n)
        val len = w * 1.4f
        val p = Path().apply {
            moveTo(o.x, o.y)
            lineTo(o.x + cos(a - 0.04f) * len, o.y + sin(a - 0.04f) * len)
            lineTo(o.x + cos(a + 0.04f) * len, o.y + sin(a + 0.04f) * len)
            close()
        }
        drawPath(p, Color(0x12FFE6B8))
    }
    // Near hill and the path.
    val hill = Path().apply {
        moveTo(0f, h)
        var x = 0f
        while (x <= w + 12f) { val u = x / w; lineTo(x, h * (0.74f - 0.06f * sin(u * 4f + t * 0.03f))); x += 12f }
        lineTo(w, h); close()
    }
    drawPath(hill, Color(0xFF22162E))
    drawPath(b.road, Color(0x55FFD9A0), style = Stroke(width = 6f * k, cap = StrokeCap.Round))
    // Lanterns: post, soft shadow, glow by the month's time.
    glow.forEachIndexed { i, g ->
        val c = lanternAt(i).let { Offset(it.x * w, it.y * h) }
        val lamp = c.copy(y = c.y - 14f * k)
        val flick = 1f + 0.06f * sin(t * 3.1f + i * 1.7f)
        drawOval(Color(0x55000000), topLeft = Offset(c.x - 10f * k, c.y + 10f * k), size = Size(20f * k, 6f * k))
        drawLine(Color(0xFF3B2A44), Offset(c.x, c.y + 13f * k), Offset(c.x, lamp.y), strokeWidth = 3f * k)
        if (g > 0f) glowAt(b.glows[i], lamp, (20f + 40f * g) * k * flick, g)
        drawRoundRect(if (g > 0f) Color(0xFFFFF1D0) else Color(0xFF4B3D57), topLeft = Offset(lamp.x - 5f * k, lamp.y - 7f * k), size = Size(10f * k, 13f * k),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f * k))
        if (i + 1 == selected) drawCircle(Color(0xCCFFF1D0), 15f * k, lamp, style = Stroke(width = 2f * k))
    }
    // Fireflies.
    for (n in 0 until 14) {
        val fx = ((n * 73) % 100) / 100f
        val fy = 0.45f + ((n * 37) % 40) / 100f
        val p = Offset(w * (fx + 0.02f * sin(t * 0.7f + n)), h * (fy + 0.03f * sin(t * 0.9f + n * 2f)))
        glowAt(b.firefly, p, 7f * k, 0.35f + 0.35f * sin(t * 2f + n * 1.3f))
    }
    // Warm grade and vignette (the edges are darker, like a tilt-shift photo).
    drawRect(Color(0x14FF9F5A))
    drawRect(b.edges)
    drawRect(b.vignette)
}

// ------------------------------------------------------------------------------------------ cards

@Composable
private fun SummaryCard(r: YearReview.Review) = HCard {
    CardTitle("Your ${r.year}", if (r.empty) null else if (r.daysSoFar < r.days) "Hobbies on ${r.activeDays} of ${r.daysSoFar} days so far (${r.days}-day year)" else "Hobbies on ${r.activeDays} of ${r.days} days")
    if (r.empty) { Note("A quiet year so far. Every lantern is waiting to be lit."); return@HCard }
    Text(Progress.duration(r.total), color = C.Amber, fontSize = 34.sp, fontWeight = FontWeight.Bold)
    // Measured vs estimated, side by side (never added into a "time saved" claim, D81).
    val f = if (r.total == 0) 0f else r.measured.toFloat() / r.total
    Canvas(Modifier.fillMaxWidth().height(10.dp).padding(vertical = 2.dp)) {
        drawRoundRect(Color(0x33FFFFFF), cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f))
        drawRoundRect(Color(0xFF5EEAD4), size = Size(size.width * f, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f))
    }
    Text("● ${Progress.duration(r.measured)} measured (timers, linked apps)   ○ ${Progress.duration(r.estimated)} estimated from progress", color = C.Muted, fontSize = 12.sp)
    Spacer(Modifier.height(8.dp))
    Text("🏁 ${r.firsts.size} finished · 🔁 ${r.replays.size} replayed" + (if (r.imported.isNotEmpty()) " · 📥 ${r.imported.size} typed in" else ""), color = C.Text, fontSize = 14.sp)
    r.topMoment?.let { Text("Top moment: ${it.emoji} ${it.label}", color = C.Text, fontSize = 14.sp) }
    r.bestDay?.let { Text("Biggest day: ${it.dayOfMonth} ${it.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())} (${Progress.duration(r.bestDayMinutes)}) · longest run ${r.longestRun} days", color = C.Muted, fontSize = 12.sp) }
    val u = r.units
    listOfNotNull(
        u[MediaType.MANGA]?.let { "📖 ${it.toInt()} chapters" }, u[MediaType.AUDIOBOOK]?.let { "🎧 ${it.toInt()} audiobook chapters" },
        ((u[MediaType.ANIME] ?: 0.0) + (u[MediaType.SERIES] ?: 0.0)).takeIf { it > 0 }?.let { "🌙 ${it.toInt()} episodes" },
        u[MediaType.GAME]?.let { "🎮 ${"%.0f".format(it)} game hours" },
    ).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), color = C.Muted, fontSize = 12.sp) }
    if (r.future > 0) Text("${r.future} entries dated later than now will count once their time comes.", color = C.Faint, fontSize = 11.sp)
}

@Composable
private fun MonthsCard(r: YearReview.Review, selected: Int) = HCard {
    CardTitle("Month by month", r.bestMonth?.let { "Best month: ${it.month.getDisplayName(TextStyle.FULL, Locale.getDefault())}" })
    val max = (r.months.maxOfOrNull { it.total } ?: 0).coerceAtLeast(1)
    Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "Minutes per month, measured and estimated" }) {
        val bw = size.width / 12f
        r.months.forEachIndexed { i, m ->
            val x = i * bw + bw * 0.18f
            val hm = size.height * 0.85f * m.measured / max
            val he = size.height * 0.85f * m.estimated / max
            val base = size.height * 0.9f
            drawRect(Color(0xFFA78BFA).copy(alpha = if (i + 1 == selected) 1f else 0.6f), Offset(x, base - he - hm), Size(bw * 0.64f, he))
            drawRect(Color(0xFF5EEAD4).copy(alpha = if (i + 1 == selected) 1f else 0.7f), Offset(x, base - hm), Size(bw * 0.64f, hm))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        r.months.forEach { Text(it.month.month.getDisplayName(TextStyle.NARROW, Locale.getDefault()), color = C.Faint, fontSize = 10.sp) }
    }
    Text("Teal = measured · violet = estimated · months by game day (04:00 to 04:00), so a night past midnight counts for the day before", color = C.Faint, fontSize = 11.sp)
}

@Composable
private fun GoalsYearCard(goals: List<YearReview.YearGoal>, demo: Boolean) = HCard {
    CardTitle("Yearly goals", "Your personal goals with a date in this year (read only here)")
    if (demo) Note("Made-up demo goals (your own goals show here with your history).", color = C.Faint)
    if (goals.isEmpty()) { Note("No goal with a date in this year yet. In the build, a goal with date 31 December shows here as a ring."); return@HCard }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        goals.forEach { g ->
            Column(Modifier.width(96.dp).padding(end = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawArc(Color(0x33FFFFFF), 0f, 360f, false, style = Stroke(8f))
                        drawArc(if (g.done) Color(0xFF7BE495) else Color(0xFFA78BFA), -90f, 360f * g.fraction, false, style = Stroke(8f, cap = StrokeCap.Round))
                    }
                    Text(if (g.done) "✓" else "${(g.fraction * 100).toInt()}%", color = C.Text, fontSize = 13.sp)
                }
                Text(g.label, color = C.Muted, fontSize = 11.sp, maxLines = 2)
            }
        }
    }
}

@Composable
private fun TitlesCard(r: YearReview.Review) = HCard {
    CardTitle("Titles of the year")
    if (r.topTitles.isEmpty() && r.finishes.isEmpty()) { Note("Nothing logged in this year yet."); return@HCard }
    r.topTitles.forEach { Text("${it.moment.emoji} ${it.title} · ${Progress.duration(it.minutes)}", color = C.Text, fontSize = 13.sp) }
    if (r.favourites.isNotEmpty()) { Spacer(Modifier.height(6.dp)); Text("⭐ Favourites: " + r.favourites.joinToString(", ") { it.title }, color = C.Amber, fontSize = 13.sp) }
    if (r.replays.isNotEmpty()) Text("🔁 Replayed: " + r.replays.joinToString(", ") { it.title }, color = C.Muted, fontSize = 12.sp)
    if (r.imported.isNotEmpty()) Text("📥 Typed in (finished before you added them): " + r.imported.joinToString(", ") { it.title }, color = C.Faint, fontSize = 12.sp)
}

@Composable
private fun MonthTaleCard(m: YearReview.Month) = HCard {
    val name = m.month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())
    CardTitle("$name", "The facts, then a made-up tale")
    Text("${Progress.duration(m.total)} on ${m.activeDays} days · ${m.finished} finished" + (if (m.replays > 0) " · ${m.replays} replayed" else ""), color = C.Text, fontSize = 14.sp)
    m.perMoment.entries.sortedByDescending { it.value }.forEach { (mo, min) -> Text("${mo.emoji} ${mo.label} ${Progress.duration(min)}", color = C.Muted, fontSize = 12.sp) }
    Spacer(Modifier.height(10.dp))
    val tale = YearReview.adventure(m)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(Color(0xFF2A1B3D), Color(0xFF3A2238)))).padding(12.dp)) {
        Text("📜 ${tale.title}", color = Color(0xFFFFE9C2), fontSize = 15.sp, fontWeight = FontWeight.Bold)
        tale.lines.forEach { Text(it, color = Color(0xFFEADBC8), fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
        Text("A tale, not a fact: written on this phone from the month's counts.", color = C.Faint, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun ShareCard(r: YearReview.Review, notes: Map<Long, String>) = HCard {
    CardTitle("Share preview", "What a shared summary would hold. Nothing leaves the phone in this proof.")
    YearReview.Part.entries.forEach { p ->
        val on = p in YearProof.parts
        // The whole row is one switch with its label (TalkBack reads "Totals, switch, on"; review F3).
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Switch) { v -> YearProof.parts = if (v) YearProof.parts + p else YearProof.parts - p },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(p.label + if (!p.default) " (off by default)" else "", color = C.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Switch(checked = on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = C.Violet, checkedThumbColor = C.Text))
        }
    }
    val text = YearReview.shareText(r, YearProof.parts, notes).also { YearProof.shareShown = it }
    Spacer(Modifier.height(6.dp))
    Text(text, color = C.Muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x14FFFFFF)).padding(10.dp))
    Note("Never in a share: ids, account data, prayer, fitness, places or scroll time.", color = C.Faint)
}
