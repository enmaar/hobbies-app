package com.hobbies.tracker.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.Wellbeing
import com.hobbies.tracker.data.YearReview
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.GoalBook
import com.hobbies.tracker.rpg.QuestBook
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PageScaffold
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * P6-10 (design `reports/P6-10-11_design.md` §3, D266-D268): the year in review (Stats › Year in review), built from the
 * history every time it opens. It reads the save; the only writes are the ordinary P5-02 goal changes the owner taps
 * (a yearly goal is a goal dated 31 December, D267), through the same store calls as the Hero screen. Nothing is synced,
 * paid or sent by this page itself: a share leaves the phone only through Android's share sheet, after the preview with
 * its switches (D268 = A: habits and notes off by default, every time the page opens).
 * Hobbies Test only: "Demo year" swaps in a made-up year (no owner data) for screenshots and checks.
 */
object YearPage {
    /** The made-up demo year exists only in Hobbies Test. */
    val demoAllowed: Boolean get() = BuildConfig.IS_TEST
    var demo by mutableStateOf(false)
    var year by mutableIntStateOf(0)        // 0 = this year
    var month by mutableIntStateOf(0)       // 1..12; 0 = the best month (or this month)
    /** Test hook only: the card to scroll to (-1 = none). */
    var scrollTo by mutableIntStateOf(-1)
    /** What a share would hold. Back to the defaults (habits and notes off) each time the page closes. */
    var parts by mutableStateOf(YearReview.DEFAULT_PARTS)
    /** Frames of the year path painted (tests), the lanterns lit in the last frame, and the last review and share text shown. */
    var frames = 0L; internal set
    var lit = 0; internal set
    var shown: YearReview.Review? = null; internal set
    var shareShown: String = ""; internal set
    /** The habit-day count shown with the last review (tests). */
    var habitDaysShown: Int = 0; internal set
    /** The size of the last share picture drawn and how many preview lines it drew (tests). */
    var lastShareSize: String = ""; internal set
    var lastShareLines: Int = -1; internal set
    /** Hobbies Test only: pretend the last log was this many days earlier, to show the Welcome back card (0 = off). */
    var testBreakDays by mutableIntStateOf(0)
    /** Whether Home showed the Welcome back card in its last composition (tests). */
    var welcomeShown: Boolean = false; internal set
}

/** Phone-only choices of this page (never in a backup or online): the Welcome back card on Home and its last close. */
object YearPrefs {
    private const val FILE = "year-review"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    /** Read once, then kept as Compose state, so Home reacts to the switch without reading the file every frame. */
    private var welcome by mutableStateOf<Boolean?>(null)
    /** Off by default (design §3). */
    fun welcomeOn(c: Context): Boolean = welcome ?: prefs(c).getBoolean("welcome", false).also { welcome = it }
    /** Written at once (commit, one small value): the switch must survive the app being closed right after the tap. */
    fun setWelcome(c: Context, on: Boolean) { prefs(c).edit().putBoolean("welcome", on).commit(); welcome = on }
    /** The last log time a Welcome back card was closed for (the same break never shows it twice). */
    fun closedFor(c: Context): Long = prefs(c).getLong("closedFor", 0L)
    fun close(c: Context, lastLogAt: Long) { prefs(c).edit().putLong("closedFor", lastLogAt).apply() }
}

@Composable
fun YearReviewScreen(state: AppState, onBack: () -> Unit, onSwitch: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val hero by ctx.rpgStore.state.collectAsState()
    val readOnly by ctx.rpgStore.readOnly.collectAsState()
    val catches by remember { com.hobbies.tracker.system.ScrollCatches.state(ctx) }.collectAsState()
    val settings by ctx.repo.prefs.flow.collectAsState(initial = com.hobbies.tracker.data.Settings())
    val tick = minuteTicker()
    val zone = remember { ZoneId.systemDefault() }
    val s = snap
    val demo = YearPage.demo && YearPage.demoAllowed
    val now = remember(s, tick, demo) { System.currentTimeMillis() }
    val today = s?.gameDayOf(now) ?: LocalDate.now(zone)
    val year = YearPage.year.takeIf { it > 0 } ?: today.year
    val dayOf: (Long) -> LocalDate = remember(s, demo) {
        if (demo || s == null) { t -> java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate() } else s::gameDayOf
    }
    // D268: every opening starts from the defaults (habits and notes off).
    LaunchedEffect(Unit) { YearPage.parts = YearReview.DEFAULT_PARTS }
    DisposableEffect(Unit) { onDispose { YearPage.parts = YearReview.DEFAULT_PARTS; YearPage.scrollTo = -1 } }
    val src = remember(s, demo, year, now) { if (demo) YearReview.Demo.build(year, zone, now) else (s?.items.orEmpty() to s?.logs.orEmpty()) }
    val (items, logs) = src
    val years = remember(s, demo, today) { if (demo) listOf(today.year, today.year - 1) else YearReview.years(items, logs, now, today, dayOf) }
    val records = remember(hero, demo) { if (demo) emptyList() else hero.stable.runs.values.flatMap { it.records } }
    val r = remember(src, year, now, records) { YearReview.of(year, items, logs, now, today, dayOf, records) }
    YearPage.shown = r
    val goals = remember(hero, src, year, now) { YearReview.yearGoals(year, if (demo) YearReview.Demo.goals(year) else hero.stable.goals, items, logs, today, dayOf, now) }
    val notes = remember(src) { items.mapNotNull { i -> i.note?.let { i.id to it } }.toMap() }
    val habitCount = habitDaysIn(year)
    val habitDays = if (demo) 0 else habitCount
    YearPage.habitDaysShown = habitDays
    // B24: the pop-ups of this year with the Week page's honest denominator (outcomes over the whole history first).
    val popups = remember(catches, s, year, demo, tick) {
        if (demo || s == null) null else catches?.let { cf ->
            Wellbeing.popupRate(cf.records, s.logs, now, com.hobbies.tracker.data.DayRules.gameDayStart(LocalDate.of(year, 1, 1), zone), com.hobbies.tracker.data.DayRules.gameDayStart(LocalDate.of(year + 1, 1, 1), zone))
        }?.takeIf { it.second > 0 }
    }
    val rewards = remember(hero.ledger, year, demo, now) { if (demo) null else YearReview.rewards(year, hero.ledger, now, dayOf) }
    val selected = YearPage.month.takeIf { it in 1..12 } ?: r.bestMonth?.monthValue ?: today.monthValue
    // Test hook only: scroll the page to a card (the emulator check takes its screenshots this way, without swipes).
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(YearPage.scrollTo) { YearPage.scrollTo.takeIf { it >= 0 }?.let { runCatching { list.scrollToItem(it) } } }
    // Restyle (D908): in a new skin Week, Month and Year are one Recap page with a switch (in the first card, so the test
    // hooks' card numbers stay the same).
    PageScaffold(if (Mythic.on) "Recap" else "Year in review", onBack, list) {
        if (s == null) { item { Column { if (Mythic.on) RecapTabs(RecapTabs.YEAR, onSwitch); Note("Loading your history…") } }; return@PageScaffold }
        item { Column {
            if (Mythic.on) { RecapTabs(RecapTabs.YEAR, onSwitch); Spacer(Modifier.height(8.dp)) }
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                if (YearPage.demoAllowed) {
                    Chip("My history", !demo) { YearPage.demo = false; YearPage.month = 0 }
                    Chip("Demo year", demo) { YearPage.demo = true; YearPage.month = 0 }
                    Spacer(Modifier.width(8.dp))
                }
                years.forEach { y -> Chip("$y", y == year) { YearPage.year = if (y == today.year) 0 else y; YearPage.month = 0 } }
            }
        } }
        item {
            YearPath(r, selected) { YearPage.month = it }
            // The same choice without the picture (TalkBack): one chip per month.
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp)) {
                r.months.forEach { m -> Chip(YearReview.monthName(m.month, TextStyle.SHORT), m.month.monthValue == selected) { YearPage.month = m.month.monthValue } }
            }
        }
        item { SummaryCard(r, habitDays, popups, rewards) }
        item { MonthsCard(r, selected) }
        item {
            GoalsYearCard(
                goals, demo, editable = !demo && !readOnly && year == today.year, year, items, hero.stable.goals, settings.ui.offMoments,
                onAdd = { g -> scope.launch { if (!ctx.rpgStore.addGoal(g)) state.toast("Couldn't save the goal.") } },
                onChange = { id, f -> scope.launch { if (!ctx.rpgStore.changeGoal(id, f)) state.toast("Couldn't save the goal.") } },
                onInvalid = { state.toast("Couldn't add that goal: pick a title or hours (up to 999), and keep to ${GoalBook.MAX_GOALS} goals.") },
            )
        }
        item { TitlesCard(r) }
        item { MonthTaleCard(r.months[selected - 1]) }
        item { ShareCard(r, notes, habitDays) }
        item { WelcomeSwitchCard() }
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
    // P6-12b (D713, DEFERRED P6-12a-2): half the frames and fewer rays/fireflies with Android's battery saver, like the
    // other living scenes.
    val fps = com.hobbies.tracker.ui.fx.PowerSave.fps
    LaunchedEffect(motion, fps) {
        if (motion == MotionLevel.OFF) return@LaunchedEffect
        val speed = if (motion == MotionLevel.CALM) 0.4f else 1f
        var last = 0L
        // Capped like the Hero scene (SceneMotion.FPS), and the loop sleeps between frames so it is not woken on every
        // screen refresh (60-120 Hz) just to skip it.
        while (true) {
            withFrameNanos { n ->
                if (com.hobbies.tracker.rpg.SceneMotion.frameDue(n, last, fps)) { if (last != 0L) t += (n - last) / 1e9f * speed; last = n }
            }
            kotlinx.coroutines.delay(com.hobbies.tracker.rpg.SceneMotion.frameSleepMs(fps))
        }
    }
    val max = (r.months.maxOfOrNull { it.total } ?: 0).coerceAtLeast(1)
    val glow = r.months.map { if (it.total == 0) 0f else 0.25f + 0.75f * sqrt(it.total.toFloat() / max) }
    val desc = "Your year as twelve lanterns: " + r.months.joinToString("; ") { "${YearReview.monthName(it.month, TextStyle.SHORT)} ${Progress.duration(it.total)}" }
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
                        nearLayers(t, glow, selected, brushes, com.hobbies.tracker.ui.fx.PowerSave.on)
                        YearPage.frames++
                        YearPage.lit = glow.count { it > 0f }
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
    /** Paths reused every frame (rewound, never allocated per frame; P6-10p review). */
    val ridgeA = Path()
    val ridgeB = Path()
    val hill = Path()
    val ray = Path()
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
    fun ridge(p: Path, base: Float, amp: Float, freq: Float, drift: Float, color: Color) {
        p.apply {
            rewind()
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
    ridge(b.ridgeA, 0.52f, 0.10f, 3f, t * 0.010f, Color(0xFF4A2F5C))
    ridge(b.ridgeB, 0.62f, 0.08f, 4f, t * 0.022f, Color(0xFF3A2550))
    // Haze: the far valley fades into the warm dusk light (depth without a blur pass).
    drawRect(b.haze)
}

private fun DrawScope.nearLayers(t: Float, glow: List<Float>, selected: Int, b: PathBrushes, saver: Boolean = false) {
    val w = b.w; val h = b.h; val k = b.k; val o = b.moon
    // Light rays from the moon, falling down to the left (slow sway).
    // P6-12b (D713): battery saver thins rays and fireflies like SceneMotion.saver (rays ×0.5, particles ×2/5).
    for (n in 0 until (if (saver) 2 else 4)) {
        val a = 2.0f + n * 0.22f + 0.03f * sin(t * 0.4f + n)
        val len = w * 1.4f
        val p = b.ray.apply {
            rewind()
            moveTo(o.x, o.y)
            lineTo(o.x + cos(a - 0.04f) * len, o.y + sin(a - 0.04f) * len)
            lineTo(o.x + cos(a + 0.04f) * len, o.y + sin(a + 0.04f) * len)
            close()
        }
        drawPath(p, Color(0x12FFE6B8))
    }
    // Near hill and the path.
    val hill = b.hill.apply {
        rewind()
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
    for (n in 0 until (if (saver) 14 * 2 / 5 else 14)) {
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
private fun SummaryCard(r: YearReview.Review, habitDays: Int, popups: Pair<Int, Int>?, rewards: YearReview.Rewards?) = HCard {
    CardTitle("Your ${r.year}", if (r.empty) null else if (r.daysSoFar < r.days) "Hobbies on ${r.activeDays} of ${r.daysSoFar} days so far (${r.days}-day year)" else "Hobbies on ${r.activeDays} of ${r.days} days")
    if (r.empty) {
        Note("A quiet year so far. Every lantern is waiting to be lit.")
        if (r.future > 0) Text("${r.future} entries dated later than now will count once their time comes.", color = C.Faint, fontSize = 11.sp)
        return@HCard
    }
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
    r.bestDay?.let { Text("Biggest day: ${it.dayOfMonth} ${it.month.getDisplayName(TextStyle.SHORT, java.util.Locale.ENGLISH)} (${Progress.duration(r.bestDayMinutes)}) · longest run ${r.longestRun} days", color = C.Muted, fontSize = 12.sp) }
    val u = r.units
    listOfNotNull(
        u[MediaType.MANGA]?.let { "📖 ${it.toInt()} chapters" }, u[MediaType.AUDIOBOOK]?.let { "🎧 ${it.toInt()} audiobook chapters" },
        ((u[MediaType.ANIME] ?: 0.0) + (u[MediaType.SERIES] ?: 0.0)).takeIf { it > 0 }?.let { "🌙 ${it.toInt()} episodes" },
        u[MediaType.GAME]?.let { "🎮 ${"%.0f".format(it)} game hours" },
    ).takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), color = C.Muted, fontSize = 12.sp) }
    rewards?.takeIf { it.count > 0 }?.let { w ->
        Text("🎁 ${if (w.partial) "At least " else ""}${w.count} rewards earned · ${w.gold} gold" + (if (w.stickers > 0) " · ${w.stickers} stickers" else ""), color = C.Muted, fontSize = 12.sp)
    }
    // On this phone only: habits as one count of days; the scroll pop-ups with the Week page's honest wording (B24, D81).
    if (habitDays > 0) Text("🌿 Habits kept on $habitDays day${if (habitDays == 1) "" else "s"} (private; shared only if you switch it on)", color = C.Muted, fontSize = 12.sp)
    popups?.let { (worked, total) ->
        Text("$worked of $total daytime scroll pop-ups this year were followed by a hobby within 15 minutes. Followed by doesn't mean caused by: these are counts, not proof.", color = C.Faint, fontSize = 11.sp)
    }
    if (r.future > 0) Text("${r.future} entries dated later than now will count once their time comes.", color = C.Faint, fontSize = 11.sp)
}

@Composable
private fun MonthsCard(r: YearReview.Review, selected: Int) = HCard {
    CardTitle("Month by month", r.bestMonth?.let { "Best month: ${YearReview.monthName(it)}" })
    val max = (r.months.maxOfOrNull { it.total } ?: 0).coerceAtLeast(1)
    val desc = remember(r) { "Minutes per month: " + r.months.joinToString("; ") { "${YearReview.monthName(it.month, TextStyle.SHORT)} ${Progress.duration(it.measured)} measured, ${Progress.duration(it.estimated)} estimated" } }
    Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = desc }) {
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
        r.months.forEach { Text(YearReview.monthName(it.month, TextStyle.NARROW), color = C.Faint, fontSize = 10.sp) }
    }
    Text("Teal = measured · violet = estimated · months by game day (04:00 to 04:00), so a night past midnight counts for the day before", color = C.Faint, fontSize = 11.sp)
}

/**
 * D267: yearly goals are ordinary P5-02 goals dated 31 December. This year's can be added, changed or skipped here with
 * the same rules and store calls as the Hero screen; past years' goals are shown as they were (read only).
 */
@Composable
private fun GoalsYearCard(
    goals: List<YearReview.YearGoal>, demo: Boolean, editable: Boolean, year: Int, items: List<Item>, allGoals: List<com.hobbies.tracker.rpg.PersonalGoal>, off: Set<Moment>,
    onAdd: (com.hobbies.tracker.rpg.PersonalGoal) -> Unit, onChange: (String, (com.hobbies.tracker.rpg.PersonalGoal) -> com.hobbies.tracker.rpg.PersonalGoal?) -> Unit, onInvalid: () -> Unit,
) = HCard {
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<com.hobbies.tracker.rpg.PersonalGoal?>(null) }
    CardTitle("Yearly goals", "Personal goals dated 31 December $year. Only work logged after you set one counts; skipping costs nothing.")
    if (demo) Note("Made-up demo goals.", color = C.Faint)
    if (goals.isEmpty()) Note(if (editable) "No yearly goal yet." else "No goal with a date in this year.")
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        goals.forEach { g ->
            Column(Modifier.width(104.dp).padding(end = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp).semantics { contentDescription = "${g.label}: " + if (g.done) "done" else "${(g.fraction * 100).toInt()} percent" }, contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawArc(Color(0x33FFFFFF), 0f, 360f, false, style = Stroke(8f))
                        drawArc(if (g.done) Color(0xFF7BE495) else Color(0xFFA78BFA), -90f, 360f * g.fraction, false, style = Stroke(8f, cap = StrokeCap.Round))
                    }
                    Text(if (g.done) "✓" else "${(g.fraction * 100).toInt()}%", color = C.Text, fontSize = 13.sp, modifier = Modifier.clearAndSetSemantics { })
                }
                Text(g.label, color = C.Muted, fontSize = 11.sp, maxLines = 2)
                val pg = g.goal
                if (editable && pg != null && pg.state == GoalBook.ACTIVE && !g.done) {
                    if (pg.kind == GoalBook.TIME || pg.kind == GoalBook.AMOUNT) TextAction("Change", { editing = pg }, description = "Change the target of ${g.label}")
                    TextAction("Skip", { onChange(pg.id, GoalBook::skip) }, description = "Skip ${g.label}, no penalty")
                }
            }
        }
    }
    if (editable) TextAction("+ Add a yearly goal", { adding = true })
    if (adding) AddYearGoalDialog(year, items, off, onDismiss = { adding = false }) { kind, item, moment, amount ->
        val g = YearReview.newYearGoal(year, kind, item, moment, amount, System.currentTimeMillis(), allGoals)
        if (g == null) onInvalid() else { adding = false; onAdd(g) }
    }
    editing?.let { pg ->
        var text by remember(pg.id) { mutableStateOf(if (pg.kind == GoalBook.TIME) fmtNum(pg.amount / 60) else fmtNum(pg.amount)) }
        AlertDialog(onDismissRequest = { editing = null }, containerColor = C.Surface,
            title = { Text("Change the target") },
            text = { Column {
                Field(text, { text = it.filter { c -> c.isDigit() }.take(if (pg.kind == GoalBook.TIME) 3 else 5) }, if (pg.kind == GoalBook.TIME) "Hours" else "Amount")
                Text("Raising it keeps your progress. Lowering it starts the count again from now.", color = C.Muted, fontSize = 12.sp)
            } },
            confirmButton = { TextButton(onClick = {
                val v = text.toDoubleOrNull()?.let { if (pg.kind == GoalBook.TIME) it * 60 else it }
                editing = null
                if (v != null) onChange(pg.id) { GoalBook.edit(it, v, System.currentTimeMillis()) }
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}

private fun fmtNum(v: Double) = if (v == Math.floor(v)) v.toLong().toString() else "%.1f".format(java.util.Locale.ROOT, v)

/** A yearly goal: hours on a hobby (a category goal), or finishing a title. Hobby moments only (no prayer or fitness). */
@Composable
private fun AddYearGoalDialog(year: Int, items: List<Item>, off: Set<Moment>, onDismiss: () -> Unit, onAdd: (String, Item?, Moment?, Double) -> Unit) {
    val hobbies = Moment.entries.filter { it in QuestBook.KEYS && it !in off }
    val titles = items.filter { (it.status == Status.ACTIVE || it.status == Status.UP_NEXT) && it.moment in QuestBook.KEYS && it.moment !in off }
    var kind by remember { mutableIntStateOf(0) }
    var pick by remember { mutableIntStateOf(0) }
    var hours by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, containerColor = C.Surface,
        title = { Text("New goal for $year") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            ChoiceRow("Kind", null, listOf("Hours on a hobby", "Finish a title"), kind) { kind = it; pick = 0 }
            if (kind == 0) {
                ChoiceRow("Hobby", null, hobbies.map { "${it.emoji} ${it.label}" }, pick.coerceAtMost(hobbies.size - 1)) { pick = it }
                Field(hours, { hours = it.filter { c -> c.isDigit() }.take(3) }, "Hours by 31 December (up to 999)")
            } else {
                if (titles.isEmpty()) Text("Start or queue a title in one of your moments first.", color = C.Faint, fontSize = 13.sp)
                else ChoiceRow("Title", null, titles.map { it.title.take(28) }, pick.coerceAtMost(titles.size - 1)) { pick = it }
            }
            Text("A yearly goal is a personal goal dated 31 December: the same rules as on the Hero screen.", color = C.Faint, fontSize = 12.sp)
        } },
        confirmButton = { TextButton(onClick = {
            if (kind == 0) onAdd(GoalBook.TIME, null, hobbies.getOrNull(pick), (hours.toDoubleOrNull() ?: 0.0) * 60)
            else onAdd(GoalBook.FINISH, titles.getOrNull(pick), null, 1.0)
        }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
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
    CardTitle(YearReview.monthName(m.month), "The facts, then a made-up tale")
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
private fun ShareCard(r: YearReview.Review, notes: Map<Long, String>, habitDays: Int) = HCard {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    CardTitle("Share your year", "Choose what goes in. Nothing leaves the phone until you tap Share and pick an app.")
    YearReview.Part.entries.forEach { p ->
        val on = p in YearPage.parts
        // The whole row is one switch with its label (TalkBack reads "Totals, switch, on").
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Switch) { v -> YearPage.parts = if (v) YearPage.parts + p else YearPage.parts - p },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(p.label + if (!p.default) " (off by default)" else "", color = C.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Switch(checked = on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = C.Violet, checkedThumbColor = C.Text))
        }
    }
    val lines = YearReview.shareLines(r, YearPage.parts, notes, habitDays)
    val text = lines.joinToString("\n").also { YearPage.shareShown = it }
    Spacer(Modifier.height(6.dp))
    Text(text, color = C.Muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x14FFFFFF)).padding(10.dp))
    Note("Never in a share: ids, account data, prayer or fitness details, places or scroll time.", color = C.Faint)
    if (YearReview.Part.NOTES in YearPage.parts) Note("A very long note can be shortened on the picture; the text sent with it keeps the note in full.", color = C.Faint)
    Spacer(Modifier.height(6.dp))
    var busy by remember { mutableStateOf(false) }
    PrimaryButton("Share…", {
        if (busy) return@PrimaryButton
        busy = true
        scope.launch {
            val ok = YearShare.send(ctx, r.year, lines, text)
            busy = false
            if (!ok) android.widget.Toast.makeText(ctx, "Couldn't prepare the share card.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }, Modifier.fillMaxWidth(), enabled = !busy)
}

/** D268: the Welcome back card on Home is optional and off by default; it is a phone-only choice. */
@Composable
private fun WelcomeSwitchCard() = HCard {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(YearPrefs.welcomeOn(ctx)) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Switch) { v -> on = v; YearPrefs.setWelcome(ctx, v) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Welcome back on Home", color = C.Text, fontSize = 14.sp)
            Text("After a break of a week or more, a short card shows what is waiting for you. Never in the car or at night.", color = C.Muted, fontSize = 12.sp)
        }
        Switch(checked = on, onCheckedChange = null, colors = SwitchDefaults.colors(checkedTrackColor = C.Violet, checkedThumbColor = C.Text))
    }
}

/** The Welcome back card on Home (design §3): only when switched on, after a long break, never in the car or at night. */
@Composable
internal fun WelcomeBackCard(w: YearReview.Welcome, onClose: () -> Unit) = HCard {
    CardTitle("👋 Welcome back")
    w.lines.forEach { Text(it, color = C.Muted, fontSize = 13.sp) }
    TextAction("Close", onClose, description = "Close the welcome back card")
}

/**
 * The share picture of the year: the preview's lines and nothing else (no covers, ids or account data), on the same dark
 * card style as the monthly recap. Sent together with the same text, which is the picture's text alternative.
 */
object YearShare {
    const val W = 1080
    const val H = 1350

    fun draw(year: Int, lines: List<String>): Bitmap {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(b)
        cv.drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, H.toFloat(), 0xFF2A1B4A.toInt(), 0xFF0D0A12.toInt(), Shader.TileMode.CLAMP) })
        cv.drawCircle(W * 0.82f, 160f, 520f, Paint().apply { shader = RadialGradient(W * 0.82f, 160f, 520f, 0x66FFB454, 0x00FFB454, Shader.TileMode.CLAMP) })
        val pad = 80f
        fun p(size: Float, color: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
        cv.drawText("MY HOBBY YEAR", pad, 140f, p(34f, 0xFFA79DB5.toInt(), true).apply { letterSpacing = 0.15f })
        cv.drawText("$year", pad, 260f, p(120f, 0xFFFFE9C2.toInt(), true))
        // Every preview line goes on the picture (D268: the picture shows exactly what the preview shows). The text gets
        // smaller until all of it fits; only a very long note can still be cut short, and then it is not counted as drawn.
        val top = 330f
        val bottom = H - 140f
        val width = (W - 2 * pad).toInt()
        val body = lines.drop(1)
        fun layouts(size: Float, max: Int) = body.map { line ->
            StaticLayout.Builder.obtain(line, 0, line.length, p(size, 0xFFF3EEF8.toInt()), width).setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setMaxLines(max).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
        }
        fun height(ls: List<StaticLayout>, gap: Float) = ls.sumOf { it.height.toDouble() }.toFloat() + gap * (ls.size - 1).coerceAtLeast(0)
        val (ls, gap) = listOf(38f, 34f, 30f, 27f, 24f, 21f).firstNotNullOfOrNull { sz ->
            val g = sz * 0.55f
            layouts(sz, Int.MAX_VALUE).takeIf { height(it, g) <= bottom - top }?.let { it to g }
        } ?: (layouts(21f, 6) to 12f)
        var y = top
        var drawn = 0
        for (layout in ls) {
            if (y + layout.height > bottom) break
            cv.save(); cv.translate(pad, y); layout.draw(cv); cv.restore()
            y += layout.height + gap
            if (layout.lineCount == 0 || layout.getEllipsisCount(layout.lineCount - 1) == 0) drawn++
        }
        YearPage.lastShareLines = drawn
        cv.drawText("Hobbies · swap a scroll for a story", pad, H - 60f, p(28f, 0xFF8F86A3.toInt()))
        YearPage.lastShareSize = "${b.width}x${b.height}"
        return b
    }

    /** Draws and writes the picture off the main thread, then opens the share sheet. False when anything failed. */
    suspend fun send(c: Context, year: Int, lines: List<String>, text: String): Boolean = try {
        val f = withContext(Dispatchers.IO) {
            val b = draw(year, lines)
            try {
                val dir = File(c.cacheDir, "shared").apply { mkdirs() }
                File(dir, "hobbies-year-$year.png").also { f -> f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            } finally { b.recycle() }
        }
        run {
            val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
            val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, text)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            c.startActivity(Intent.createChooser(send, "Your hobby year").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e // the page closed: no failure message
    } catch (e: Exception) {
        false
    }
}

/**
 * The Welcome back card for Home, or null: switched on (phone-only, off by default), a break of at least a week since the
 * last log, not closed for this break, and never at night or in the car (D187/D188). Returns the card and its close action.
 */
@Composable
internal fun rememberWelcome(snap: com.hobbies.tracker.data.Snapshot?, rpg: com.hobbies.tracker.rpg.RpgState, settings: com.hobbies.tracker.data.Settings): Pair<YearReview.Welcome, () -> Unit>? {
    val ctx = LocalContext.current
    YearPage.welcomeShown = false
    // Switched off (the default): nothing else runs, so Home gains no ticker and no work.
    if (!YearPrefs.welcomeOn(ctx)) return null
    val tick = minuteTicker()
    var closed by remember { mutableStateOf(YearPrefs.closedFor(ctx)) }
    val s = snap ?: return null
    if (com.hobbies.tracker.ui.fx.Motion.nightOrDriving(settings)) return null
    val shift = if (BuildConfig.IS_TEST) YearPage.testBreakDays * 86_400_000L else 0L
    val w = remember(s, rpg.vault, settings.ui, tick, shift) {
        val now = System.currentTimeMillis()
        val past = s.logs.filter { it.at <= now }
        val last = past.maxOfOrNull { it.at }?.minus(shift)
        val lastBy = past.groupBy { it.itemId }.mapValues { (_, l) -> l.maxOf { it.at } }
        val ready = s.items.filter { it.status == Status.ACTIVE && it.moment !in settings.ui.outMoments }
            .sortedByDescending { lastBy[it.id] ?: 0L }.map { it.moment to it.title }
        last?.let { it to YearReview.welcome(it, s.gameDayOf(now), s::gameDayOf, rpg.vault.entries.count { e -> com.hobbies.tracker.rpg.Vault.unseen(e) }, ready) }
    } ?: return null
    val (lastAt, card) = w
    if (card == null || lastAt == closed) return null
    YearPage.welcomeShown = true
    return card to { YearPrefs.close(ctx, lastAt); closed = lastAt }
}
