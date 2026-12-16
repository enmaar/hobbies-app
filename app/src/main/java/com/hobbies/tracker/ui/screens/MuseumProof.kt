package com.hobbies.tracker.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import coil.compose.AsyncImage
import coil.request.ImageRequest
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.museum.Collections
import com.hobbies.tracker.museum.CollectionsPreview
import com.hobbies.tracker.museum.HistoryIndex
import com.hobbies.tracker.museum.MuseumDemo
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * P6-08p: a Hobbies Test-only PROOF of the museum, trophy room, journal, themed collections and monuments (designs
 * P6-08/P6-09, D232 card look). It only READS the saved history ([HistoryIndex], [CollectionsPreview]); it writes,
 * pays, claims and stores nothing. The look is the HD-2D style in code (depth layers, tilt-shift blur, light rays, dust,
 * sprite shadows, warm grade, vignette). The real app never shows it (route refused, [allowed]).
 */
object MuseumProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST
    const val ROUTE = "museum"
    fun allowedRoute(r: String, isTest: Boolean = BuildConfig.IS_TEST) = isTest && r == ROUTE

    enum class Tab(val label: String) { TROPHIES("Trophy room"), JOURNAL("Journal"), HALLS("Museum halls"), COLLECTIONS("Collections") }

    var tab by mutableStateOf(Tab.TROPHIES)
    /** In-memory made-up history (never saved) instead of this phone's own. */
    var demo by mutableStateOf(false)
    var demoRows by mutableIntStateOf(400)
    var journalFilter by mutableStateOf<Boolean?>(null)
    /** Hook: run the hall's motion even at night or while driving (proves the drawing moves; nothing else changes). */
    var forceMotion by mutableStateOf(false)
    /** Hook: hold the hall still (for screenshots; wins over [forceMotion]). */
    var forceStill by mutableStateOf(false)
    /** Hook (emulator diagnosis): parts left out of the drawing: hall, baked, frame, aura, cover, plate, name, caption, live (cards' glow/aura/sparkles). */
    var off by mutableStateOf(emptySet<String>())
    /** Hook: bumped to scroll the screen back to the hall at the top. */
    var toTop by mutableIntStateOf(0)
    /** Hook: jump the list to this row (one frame; the emulator's software GPU can't keep up with a fling). */
    var scrollTo by mutableIntStateOf(-1)

    /** Hobbies Test hook counters. */
    @Volatile var frames = 0L
    @Volatile var shown = false
    /** Whether the history last built on screen was the demo one. */
    @Volatile var demoShown = false
    @Volatile var rows = 0
    @Volatile var loadedRows = 0
    @Volatile var trophies = 0
    @Volatile var monuments = 0
    @Volatile var notRecorded = 0
    @Volatile var realRows = 0
    @Volatile var rpgRows = 0
    @Volatile var cardsShown = 0

    /** Trophy frame tier for a finished title: a PROOF mapping from the stars (and a replay) only; D264 decides. */
    fun trophyTier(rating: Int?, replayed: Boolean): Rarity = when {
        rating == 5 && replayed -> Rarity.DEITY
        rating == 5 -> Rarity.LEGENDARY
        rating == 4 -> Rarity.EPIC
        rating == 3 -> Rarity.VERY_RARE
        rating == 2 -> Rarity.RARE
        else -> Rarity.COMMON
    }
}

private val Gold = listOf(Color(0xFF6E4A14), Color(0xFFFFE8A8), Color(0xFFC8922E), Color(0xFFFFF3CC), Color(0xFF8A6020))
private val Rainbow = listOf(Color(0xFFFF5AA0), Color(0xFFFFC850), Color(0xFF6EE178), Color(0xFF50A0FF), Color(0xFFB57BFF), Color(0xFFFF5AA0))
private val Serif = FontFamily.Serif
private fun Rarity.col() = Color(color)

/**
 * Whether the hall moves: only at FULL motion, or when the hook forces it outside Motion Off. Motion Off (the owner's
 * own setting) always wins over the force, and the hook's still wins over everything. Pure, so a unit test proves it
 * (the CI emulator's software GPU cannot draw this hall in motion for long).
 */
internal fun museumMoves(level: MotionLevel, force: Boolean, still: Boolean): Boolean =
    !still && (level == MotionLevel.FULL || (force && level != MotionLevel.OFF))

/**
 * Motion time in seconds (stands still when motion is not FULL). Returned as a reader that is called only inside draw
 * blocks (review A2), so a new frame redraws the canvases without recomposing the screen or the list.
 */
@Composable
internal fun museumMotionTime(): () -> Float {
    val t = remember { mutableFloatStateOf(0f) }
    // Motion Off always wins over the hook's force (it is the owner's own setting).
    val level = LocalMotion.current
    val full = museumMoves(level, MuseumProof.forceMotion, MuseumProof.forceStill)
    LaunchedEffect(full) {
        if (!full) return@LaunchedEffect
        val start = withFrameNanos { it } - (t.floatValue * 1e9f).toLong()
        while (true) withFrameNanos { t.floatValue = (it - start) / 1e9f }
    }
    return remember(t) { { t.floatValue } }
}

/** What the screen shows, built off the main thread (review A3). */
private class Built(val rows: List<HistoryIndex.Row>, val sets: List<CollectionsPreview.Progress>, val items: List<Item>, val hero: RpgState?)

@Composable
fun MuseumProofScreen(onBack: () -> Unit) {
    if (!MuseumProof.allowed) return
    val ctx = LocalContext.current
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val heroState by ctx.rpgStore.state.collectAsState()
    val demoOn = MuseumProof.demo
    val demoRows = MuseumProof.demoRows
    val built by produceState<Built?>(null, demoOn, demoRows, snap, heroState) {
        val s = snap
        value = withContext(Dispatchers.Default) {
            val w = if (demoOn) MuseumDemo.world(demoRows) else null
            val items: List<Item> = w?.items ?: s?.items.orEmpty()
            val logs: List<LogEntry> = w?.logs ?: s?.logs.orEmpty()
            val hero: RpgState? = w?.hero ?: heroState.takeIf { it.heroClass != null }
            Built(HistoryIndex.build(items, logs, hero), CollectionsPreview.progress(items, hero), items, hero)
        }
    }
    val b = built
    val all = b?.rows.orEmpty()
    val sets = b?.sets.orEmpty()
    val items = b?.items.orEmpty()
    val hero = b?.hero
    LaunchedEffect(b) {
        if (b == null) return@LaunchedEffect
        MuseumProof.shown = true
        MuseumProof.demoShown = demoOn
        MuseumProof.rows = all.size
        MuseumProof.notRecorded = all.count { it.at == null || HistoryIndex.NOT_RECORDED in it.detail }
        MuseumProof.realRows = all.count { it.real }
        MuseumProof.rpgRows = all.size - MuseumProof.realRows
        MuseumProof.monuments = sets.count { it.complete }
    }
    val t = museumMotionTime()
    val list = rememberLazyListState()
    LaunchedEffect(MuseumProof.toTop) { if (MuseumProof.toTop > 0) list.scrollToItem(0) }
    LaunchedEffect(MuseumProof.scrollTo) { if (MuseumProof.scrollTo >= 0) list.scrollToItem(MuseumProof.scrollTo) }
    // The journal's loaded rows: keyset pages of 100 (review A4: emitted as lazy items).
    val jRows = remember(all, MuseumProof.journalFilter) { HistoryIndex.filter(all, real = MuseumProof.journalFilter) }
    var jShown by remember(jRows) { mutableStateOf(HistoryIndex.page(jRows, null, 100)) }
    LaunchedEffect(jShown) { MuseumProof.loadedRows = jShown.size }
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0810))) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item(key = "scene") {
                Box {
                    if ("hall" !in MuseumProof.off) MuseumHall(items, t)
                    Row(Modifier.statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color(0xFFFFF3CC)) }
                    }
                }
            }
            item(key = "intro") { Intro(demoOn, all.size, sets.count { it.complete }) }
            item(key = "tabs") { Tabs() }
            when (MuseumProof.tab) {
                MuseumProof.Tab.TROPHIES -> trophyItems(items, hero, t)
                MuseumProof.Tab.JOURNAL -> journalItems(jRows, jShown) { jShown = jShown + HistoryIndex.page(jRows, HistoryIndex.keyOf(jShown.last()), 100) }
                MuseumProof.Tab.HALLS -> hallItems(items, hero, t)
                MuseumProof.Tab.COLLECTIONS -> collectionItems(sets, t)
            }
        }
    }
}

@Composable
private fun Intro(demo: Boolean, rows: Int, done: Int) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Proof · Hobbies Test only · reads your saved history · nothing is paid, claimed or saved", color = C.Faint, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("My history", !demo) { MuseumProof.demo = false }
            Pill("Demo history (in memory)", demo) { MuseumProof.demo = true }
        }
        Spacer(Modifier.height(6.dp))
        Text("$rows history rows · $done monuments standing", color = C.Muted, fontSize = 12.sp)
    }
}

@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit) {
    // Drawn by hand (no clip + gradient border(): each frame of those cost seconds on the emulator's software GPU).
    Box(
        Modifier.drawBehind {
            val cr = CornerRadius(size.height / 2)
            drawRoundRect(if (on) Color(0x33FFC850) else Color(0x14FFFFFF), cornerRadius = cr)
            drawRoundRect(if (on) Brush.horizontalGradient(Gold, 0f, size.width) else SolidColor(C.Line), cornerRadius = cr, style = Stroke(1.dp.toPx()))
        }.clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    ) { Text(label, color = if (on) Color(0xFFFFE8A8) else C.Muted, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal) }
}

@Composable
private fun Tabs() {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MuseumProof.Tab.entries.forEach { tb -> Pill(tb.label, MuseumProof.tab == tb) { MuseumProof.tab = tb } }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// HD-2D museum hall: far arches (blurred), light rays, plinths with trophies and shadows, dust, near railing (blurred),
// warm grade and vignette. Drawn in code; parallax and dust move only with full motion.
// ---------------------------------------------------------------------------------------------------------------------

@Composable
internal fun MuseumHall(items: List<Item>, t: () -> Float) {
    val top = remember(items) {
        items.filter { it.status == Status.FINISHED }.sortedWith(compareByDescending<Item> { it.rating ?: 0 }.thenByDescending { it.finishedAt ?: 0L }).take(3)
    }
    val tiers = top.map { MuseumProof.trophyTier(it.rating, false) }
    Box(Modifier.fillMaxWidth().height(300.dp).semantics { contentDescription = "Museum hall" }) {
        // Far layer: arches and moonlit windows, softly out of focus (tilt-shift).
        // Baked once per size and blurred in software (like LivingScene's depth of field); each frame only moves the
        // picture (parallax). A live RenderEffect blur on every frame made the emulator's software GPU go away.
        if ("baked" !in MuseumProof.off) Spacer(remember(t) { Modifier.fillMaxSize().baked(3.dp, shift = { sin(t() * 0.25f) * 8f }, onFrame = { MuseumProof.frames++ }) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF1A1030), Color(0xFF2A1A2E), Color(0xFF3A2418))))
            val px = 0f
            val n = 5
            for (i in 0 until n) {
                val cx = size.width * (i + 0.5f) / n + px
                val w = size.width / n * 0.52f
                val topY = size.height * 0.12f
                val bot = size.height * 0.66f
                val win = Path().apply {
                    moveTo(cx - w / 2, bot); lineTo(cx - w / 2, topY + w / 2)
                    arcTo(androidx.compose.ui.geometry.Rect(cx - w / 2, topY, cx + w / 2, topY + w), 180f, 180f, false)
                    lineTo(cx + w / 2, bot); close()
                }
                drawPath(win, Brush.verticalGradient(listOf(Color(0xFF5B6FB8), Color(0xFF2C2A55)), topY, bot))
                drawPath(win, Color(0xFF0F0A18), style = Stroke(6f))
                // Pillars between the arches.
                drawRect(Brush.horizontalGradient(listOf(Color(0xFF4A3424), Color(0xFF2A1C16)), cx + w / 2 + 6f, cx + size.width / n - w / 2 - 6f),
                    Offset(cx + w / 2 + 6f, topY - 10f), Size(size.width / n - w - 12f, bot - topY + 10f))
            }
        } })
        // Mid layer (sharp): light rays, floor, plinths with trophies and their shadows.
        Canvas(Modifier.fillMaxSize()) {
            val floorY = size.height * 0.66f
            drawRect(Brush.verticalGradient(listOf(Color(0xFF4A2E1C), Color(0xFF22140E)), floorY, size.height), Offset(0f, floorY), Size(size.width, size.height - floorY))
            // Floor tiles in perspective.
            for (k in -6..6) {
                val x0 = size.width / 2 + k * size.width * 0.06f
                val x1 = size.width / 2 + k * size.width * 0.22f
                drawLine(Color(0x22FFE0B0), Offset(x0, floorY), Offset(x1, size.height), 1.5f)
            }
            // Light rays from the upper left window (side lighting), gently swaying.
            val sway = sin(t() * 0.35f) * 10f
            for (r in 0 until 3) {
                val x = size.width * (0.18f + r * 0.2f) + sway
                val ray = Path().apply {
                    moveTo(x, 0f); lineTo(x + 40f, 0f); lineTo(x + 240f + r * 30f, size.height); lineTo(x + 120f, size.height); close()
                }
                drawPath(ray, Brush.verticalGradient(listOf(Color(0x40FFE2A8), Color(0x00FFE2A8))))
            }
            // Three plinths, the middle one tallest (the best trophy).
            val slots = listOf(0.2f, 0.5f, 0.8f)
            val heights = listOf(0.15f, 0.21f, 0.15f)
            val order = listOf(1, 0, 2)
            slots.forEachIndexed { k, fx ->
                val tier = tiers.getOrNull(order[k])
                val cx = size.width * fx
                val ph = size.height * heights[k]
                val pw = size.width * 0.14f
                val baseY = floorY + size.height * 0.1f
                // Sprite shadow on the floor, away from the light (to the right).
                drawOval(Color(0x88000000), Offset(cx - pw * 0.7f + 14f, baseY - 8f), Size(pw * 1.6f, 22f))
                // Plinth: lit left face, darker right face, gold rim.
                drawRect(Brush.horizontalGradient(listOf(Color(0xFF8B6A52), Color(0xFF4A3628), Color(0xFF2E2018)), cx - pw / 2, cx + pw / 2), Offset(cx - pw / 2, baseY - ph), Size(pw, ph))
                drawRect(Brush.horizontalGradient(Gold, cx - pw / 2 - 6f, cx + pw / 2 + 6f), Offset(cx - pw / 2 - 6f, baseY - ph - 8f), Size(pw + 12f, 8f))
                if (tier != null) {
                    val ty = baseY - ph - 8f
                    val pulse = 0.6f + 0.4f * sin(t() * 1.4f + k)
                    // Aura grows with the tier.
                    drawCircle(Brush.radialGradient(listOf(tier.col().copy(alpha = 0.35f * pulse + 0.1f * tier.ordinal / 5f), Color.Transparent), Offset(cx, ty - pw * 0.55f), pw * (0.8f + tier.ordinal * 0.12f)),
                        pw * (0.8f + tier.ordinal * 0.12f), Offset(cx, ty - pw * 0.55f))
                    drawTrophyCup(Offset(cx, ty), pw * 0.8f, tier)
                } else {
                    drawCircle(Color(0x33FFFFFF), pw * 0.16f, Offset(cx, baseY - ph - pw * 0.3f), style = Stroke(2f))
                }
            }
            // Dust and fireflies in the light.
            for (i in 0 until 46) {
                val sx = ((i * 73) % 100) / 100f
                val sp = 0.02f + (i % 7) * 0.006f
                val y = (((i * 37) % 100) / 100f - t() * sp).mod(1f)
                val x = sx + sin(t() * 0.6f + i) * 0.01f
                val a = (0.25f + 0.55f * (0.5f + 0.5f * sin(t() * 2f + i * 1.7f))) * (if (i % 5 == 0) 1f else 0.6f)
                val c = if (i % 5 == 0) Color(0xFFFFE08A) else Color(0xFFFFF3D6)
                drawCircle(c.copy(alpha = a), if (i % 5 == 0) 3.2f else 1.6f, Offset(x * size.width, y * size.height))
            }
        }
        // Near layer: a dark railing out of focus at the bottom edge (tilt-shift foreground).
        if ("baked" !in MuseumProof.off) Spacer(remember { Modifier.fillMaxSize().baked(6.dp) {
            val y = size.height * 0.9f
            drawRect(Color(0xFF0A0608), Offset(0f, y), Size(size.width, size.height - y))
            for (i in 0..14) drawRect(Color(0xFF120A0C), Offset(i * size.width / 14f - 6f, y - 26f), Size(12f, 30f))
        } })
        // Warm grade and vignette.
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0x12FFB454))
            drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0xCC000000)), Offset(size.width / 2, size.height * 0.45f), size.maxDimension * 0.72f))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF0B0810)), size.height * 0.8f, size.height))
        }
        Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("MUSEUM OF DEEDS", color = Color(0xFFFFE8A8), fontFamily = Serif, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
            Text("everything you finished and earned", color = Color(0xCCFFF3CC), fontFamily = Serif, fontSize = 12.sp)
        }
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 10.dp, start = 12.dp, end = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf(1, 0, 2).forEach { k ->
                Text(top.getOrNull(k)?.title ?: "—", color = Color(0xFFFFF3CC), fontFamily = Serif, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, modifier = Modifier.width(100.dp))
            }
        }
    }
}

/**
 * A layer drawn once per size into a bitmap, blurred in software by down- and up-scaling (the LivingScene way, no
 * RenderEffect), then drawn each frame with an optional horizontal [shift] (parallax). [onFrame] runs on every draw.
 */
private fun Modifier.baked(blur: androidx.compose.ui.unit.Dp, shift: (() -> Float)? = null, onFrame: (() -> Unit)? = null, draw: DrawScope.() -> Unit): Modifier =
    drawWithCache {
        val pad = if (shift != null) 12.dp.toPx() else 0f
        val w = (size.width + 2 * pad).toInt().coerceAtLeast(1)
        val h = size.height.toInt().coerceAtLeast(1)
        val img = ImageBitmap(w, h)
        CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(img), Size(w.toFloat(), h.toFloat()), draw)
        val out = softBlur(img.asAndroidBitmap(), blur.toPx().toInt()).asImageBitmap()
        onDrawBehind {
            onFrame?.invoke()
            drawImage(out, Offset(-pad + (shift?.invoke() ?: 0f), 0f))
        }
    }

private fun softBlur(src: android.graphics.Bitmap, radius: Int): android.graphics.Bitmap {
    val f = (radius / 2).coerceIn(2, 24)
    val small = android.graphics.Bitmap.createScaledBitmap(src, maxOf(1, src.width / f), maxOf(1, src.height / f), true)
    val smaller = android.graphics.Bitmap.createScaledBitmap(small, maxOf(1, small.width / 2), maxOf(1, small.height / 2), true)
    val up = android.graphics.Bitmap.createScaledBitmap(smaller, small.width, small.height, true)
    val out = android.graphics.Bitmap.createScaledBitmap(up, src.width, src.height, true)
    if (small !== src) small.recycle(); smaller.recycle(); up.recycle()
    return out
}

private fun DrawScope.drawTrophyCup(base: Offset, w: Float, tier: Rarity) {
    val metal = Brush.horizontalGradient(Gold, base.x - w / 2, base.x + w / 2)
    // Foot and stem.
    drawRect(metal, Offset(base.x - w * 0.28f, base.y - w * 0.1f), Size(w * 0.56f, w * 0.1f))
    drawRect(metal, Offset(base.x - w * 0.06f, base.y - w * 0.34f), Size(w * 0.12f, w * 0.24f))
    // Bowl.
    val bowl = Path().apply {
        moveTo(base.x - w * 0.4f, base.y - w * 0.9f)
        quadraticTo(base.x - w * 0.38f, base.y - w * 0.3f, base.x, base.y - w * 0.32f)
        quadraticTo(base.x + w * 0.38f, base.y - w * 0.3f, base.x + w * 0.4f, base.y - w * 0.9f); close()
    }
    drawPath(bowl, metal)
    // Handles.
    drawArc(Brush.linearGradient(Gold), 90f, 180f, false, Offset(base.x - w * 0.56f, base.y - w * 0.84f), Size(w * 0.3f, w * 0.34f), style = Stroke(w * 0.05f))
    drawArc(Brush.linearGradient(Gold), -90f, 180f, false, Offset(base.x + w * 0.26f, base.y - w * 0.84f), Size(w * 0.3f, w * 0.34f), style = Stroke(w * 0.05f))
    // The tier gem on the bowl.
    drawGem(Offset(base.x, base.y - w * 0.62f), w * 0.13f, tier)
}

private fun DrawScope.drawGem(c: Offset, r: Float, tier: Rarity) {
    val gem = Path().apply { moveTo(c.x, c.y - r); lineTo(c.x + r * 0.8f, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r * 0.8f, c.y); close() }
    val fill = if (tier == Rarity.LEGENDARY || tier == Rarity.DEITY) Brush.sweepGradient(Rainbow, c) else Brush.radialGradient(listOf(Color.White, tier.col(), tier.col().copy(alpha = 0.8f)), c, r * 1.2f)
    drawPath(gem, fill)
    drawPath(gem, Brush.linearGradient(Gold), style = Stroke(r * 0.18f))
    drawLine(Color(0xCCFFFFFF), Offset(c.x - r * 0.3f, c.y - r * 0.35f), Offset(c.x, c.y - r * 0.7f), r * 0.12f)
}

// ---------------------------------------------------------------------------------------------------------------------
// D232 card frame: ornate gold frame on every tier, tier gem at the bottom, name plate on top, glow and particles that
// grow per tier (Common calm ... Deity celestial, multi-colour aura). The rarity is never changed by styling.
// ---------------------------------------------------------------------------------------------------------------------

private fun Modifier.tierFrame(tier: Rarity, t: () -> Float): Modifier = drawWithCache {
    // The still gold frame (shading, tier line, frame, filigree, crest, gem) is drawn once into a bitmap per card size;
    // each frame only blits it and draws the small live parts (glow, Deity aura, sparkles). ~60 gradient shapes per
    // card on every frame were too heavy for the emulator's software GPU, and cost phones battery for nothing.
    val pad = 32f
    val bw = (size.width + 2 * pad).toInt().coerceAtLeast(1)
    val bh = (size.height + 2 * pad).toInt().coerceAtLeast(1)
    val still = ImageBitmap(bw, bh)
    CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(still), Size(bw.toFloat(), bh.toFloat())) {
        translate(pad, pad) { drawStillFrame(tier, this@drawWithCache.size) }
    }
    onDrawWithContent {
        if ("frame" in MuseumProof.off) { drawContent(); return@onDrawWithContent }
        val k = tier.ordinal
        val col = tier.col()
        val inset = 7.dp.toPx()
        val r = CornerRadius(12.dp.toPx())
        val fw = size.width - 2 * inset
        val fh = size.height - 2 * inset
        val live = "live" !in MuseumProof.off
        // Outer glow, wider and stronger per tier.
        if (live && k > 0) for (i in 1..(2 + k)) {
            val a = (0.05f + 0.035f * k) * (1f - i / (3f + k)) * (0.75f + 0.25f * sin(t() * 1.6f))
            val glowCol = if (tier == Rarity.LEGENDARY || tier == Rarity.DEITY) Rainbow[(i + (t() * 2).toInt()) % (Rainbow.size - 1)] else col
            drawRoundRect(glowCol.copy(alpha = a), Offset(inset - i * 1.6f, inset - i * 1.6f), Size(fw + i * 3.2f, fh + i * 3.2f), CornerRadius(r.x + i * 1.6f), style = Stroke(2.2f))
        }
        // Deity: a slowly turning celestial aura behind the art.
        // Kept inside the card (it spilled over its neighbours in the first emulator screenshot).
        if (live && tier == Rarity.DEITY && "aura" !in MuseumProof.off) clipRect(inset, inset, size.width - inset, size.height - inset) {
            rotate(t() * 20f) { drawCircle(Brush.sweepGradient(Rainbow.map { it.copy(alpha = 0.22f) }), size.maxDimension * 0.75f, center) }
        }
        drawContent()
        drawImage(still, Offset(-pad, -pad))
        // Sparkles, more per tier, twinkling along the frame.
        val n = if (live) k * 4 else 0
        for (i in 0 until n) {
            val ang = (i.toFloat() / n) * 2 * PI.toFloat() + t() * 0.25f
            val px = size.width / 2 + cos(ang) * (fw / 2 + 2f)
            val py = size.height / 2 + sin(ang) * (fh / 2 + 2f)
            val a = 0.5f + 0.5f * sin(t() * 3f + i * 1.3f)
            val sc = if (tier == Rarity.DEITY || tier == Rarity.LEGENDARY) Rainbow[i % (Rainbow.size - 1)] else Color(0xFFFFF3CC)
            drawCircle(sc.copy(alpha = a), 1.4f + (i % 3) * 0.7f, Offset(px.coerceIn(0f, size.width), py.coerceIn(0f, size.height)))
        }
    }
}

private fun DrawScope.drawStillFrame(tier: Rarity, size: Size) {
    val k = tier.ordinal
    val col = tier.col()
    val inset = 7.dp.toPx()
    val r = CornerRadius(12.dp.toPx())
    val fw = size.width - 2 * inset
    val fh = size.height - 2 * inset
    val center = Offset(size.width / 2, size.height / 2)
    // Inner shading for depth.
    drawRoundRect(Brush.verticalGradient(listOf(Color(0x33000000), Color.Transparent, Color(0x88000000))), Offset(inset, inset), Size(fw, fh), r)
    // Tier line inside the gold.
    drawRoundRect(if (tier == Rarity.LEGENDARY) Brush.sweepGradient(Rainbow, center) else Brush.linearGradient(listOf(col, col.copy(alpha = 0.6f), col)),
        Offset(inset + 5f, inset + 5f), Size(fw - 10f, fh - 10f), CornerRadius(r.x - 4f), style = Stroke(2f + k * 0.3f))
    // The gold frame (thicker for higher tiers).
    val gw = 4.5f + k * 0.9f
    drawRoundRect(Brush.linearGradient(Gold, Offset(0f, 0f), Offset(size.width, size.height)), Offset(inset, inset), Size(fw, fh), r, style = Stroke(gw))
    // Corner filigree: a diamond and two curls in each corner, more curls per tier.
    val corners = listOf(Offset(inset, inset), Offset(size.width - inset, inset), Offset(inset, size.height - inset), Offset(size.width - inset, size.height - inset))
    corners.forEachIndexed { i, c ->
        val sx = if (i % 2 == 0) 1f else -1f
        val sy = if (i < 2) 1f else -1f
        val d = 6f + k * 1.2f
        val dia = Path().apply { moveTo(c.x, c.y - d); lineTo(c.x + d, c.y); lineTo(c.x, c.y + d); lineTo(c.x - d, c.y); close() }
        drawPath(dia, Brush.linearGradient(Gold, Offset(c.x - d, c.y - d), Offset(c.x + d, c.y + d)))
        drawCircle(col, d * 0.32f, c)
        for (j in 0 until 1 + k / 2) {
            val rr = 9f + j * 7f
            drawArc(Brush.linearGradient(Gold), if (sx > 0 && sy > 0) 0f else if (sx < 0 && sy > 0) 90f else if (sx > 0) 270f else 180f, 90f, false,
                Offset(c.x + sx * (4f + j * 5f) - rr, c.y + sy * (4f + j * 5f) - rr), Size(rr * 2, rr * 2), style = Stroke(1.6f))
        }
    }
    // Crest on top for Epic and up; Deity gets a crown of spikes.
    if (k >= 3) {
        val cx = size.width / 2
        val spikes = if (tier == Rarity.DEITY) 5 else 3
        for (s in 0 until spikes) {
            val off = (s - (spikes - 1) / 2f) * 12f
            val h = (if (s == spikes / 2) 18f else 11f) + k
            val p = Path().apply { moveTo(cx + off - 5f, inset + 2f); lineTo(cx + off, inset - h); lineTo(cx + off + 5f, inset + 2f); close() }
            drawPath(p, Brush.verticalGradient(Gold, inset - h, inset))
        }
    }
    // Bottom gem in a gold setting.
    drawGem(Offset(size.width / 2, size.height - inset), 9f + k * 1.6f, tier)
}

/** A framed card: art inside the D232 frame, name plate on top, caption below. */
@Composable
private fun FramedCard(tier: Rarity, name: String, t: () -> Float, modifier: Modifier = Modifier, caption: String? = null, art: @Composable BoxScope.() -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // Remembered: a new modifier on every recomposition would bake the frame again (and upload a new bitmap).
        Box(Modifier.fillMaxWidth().aspectRatio(0.7f).then(remember(tier, t) { Modifier.tierFrame(tier, t) })) {
            Box(Modifier.fillMaxSize().padding(10.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF140E1C)), content = art)
            // Rarity name plate.
            // Drawn by hand: the gradient border() + clip() pair lost the emulator's software GPU (13 plates at once).
            if ("plate" !in MuseumProof.off) Box(
                Modifier.align(Alignment.TopCenter).padding(top = 12.dp).drawBehind {
                    val cr = CornerRadius(4.dp.toPx())
                    drawRoundRect(Color(0xE61A1222), cornerRadius = cr)
                    drawRoundRect(Brush.horizontalGradient(Gold, 0f, size.width), cornerRadius = cr, style = Stroke(1.dp.toPx()))
                }.padding(horizontal = 8.dp, vertical = 1.dp),
            ) { Text(tier.label.uppercase(Locale.ROOT), color = Color(0xFFFFE8A8), fontFamily = Serif, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp) }
        }
        if ("name" !in MuseumProof.off) Text(name, color = C.Text, fontFamily = Serif, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        caption?.takeIf { "caption" !in MuseumProof.off }?.let { Text(it, color = C.Muted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
    }
}

private fun <T> LazyListScope.grid(key: String, list: List<T>, cols: Int, cell: @Composable (T, Modifier) -> Unit) {
    val rows = list.chunked(cols)
    items(rows.size, key = { "$key-$it" }) { r ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            rows[r].forEach { cell(it, Modifier.weight(1f)) }
            repeat(cols - rows[r].size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun SectionTitle(text: String, sub: String? = null) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
        Text(text, color = Color(0xFFFFE8A8), fontFamily = Serif, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        sub?.let { Text(it, color = C.Muted, fontSize = 12.sp) }
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Tabs
// ---------------------------------------------------------------------------------------------------------------------

private fun LazyListScope.trophyItems(items: List<Item>, hero: RpgState?, t: () -> Float) {
    // Every title finished at least once, also while it is being replayed (review B-F1).
    val done = HistoryIndex.finishedTitles(items, hero)
        .sortedWith(compareByDescending<HistoryIndex.Finished> { it.rating ?: 0 }.thenByDescending { it.item.finishedAt ?: 0L })
    MuseumProof.trophies = done.size
    item(key = "tr-title") { SectionTitle("Trophy room", "${done.size} finished · frame tier from your stars (proof mapping, D264 decides)") }
    if (done.isEmpty()) item(key = "tr-empty") { Text("Nothing finished yet. Try the demo history.", color = C.Muted, modifier = Modifier.padding(16.dp)) }
    grid("tr", done, 2) { f, m ->
        val i = f.item
        val tier = MuseumProof.trophyTier(f.rating, f.replayed)
        val when_ = when {
            i.status != Status.FINISHED -> "replaying now"
            i.finishedAt == null -> "finish ${HistoryIndex.NOT_RECORDED}"
            else -> null
        }
        FramedCard(tier, i.title, t, m, caption = listOfNotNull(f.rating?.let { "★".repeat(it) }, if (f.replayed) "↻" else null, when_).joinToString(" · ")) {
            if ("cover" !in MuseumProof.off) Cover(i, Modifier.fillMaxSize(), emojiSize = 40)
        }
    }
}

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.getDefault())
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

/** The journal as lazy items (review A4): a day header whenever the calendar day changes, then one item per row. */
private fun LazyListScope.journalItems(rows: List<HistoryIndex.Row>, shown: List<HistoryIndex.Row>, loadMore: () -> Unit) {
    val zone = ZoneId.systemDefault()
    item(key = "jr-title") {
        Column {
            SectionTitle("Adventure journal", "Real activity and the game's events kept apart · keyset pages of 100 · times in ${zone.id}")
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("All", MuseumProof.journalFilter == null) { MuseumProof.journalFilter = null }
                Pill("🌿 Real", MuseumProof.journalFilter == true) { MuseumProof.journalFilter = true }
                Pill("⚔ RPG", MuseumProof.journalFilter == false) { MuseumProof.journalFilter = false }
            }
        }
    }
    var lastDay: String? = null
    shown.forEach { r ->
        val day = HistoryIndex.dayOf(r, zone)?.format(dayFmt) ?: HistoryIndex.BEFORE_RECORDS.replaceFirstChar { it.uppercase() }
        if (day != lastDay) {
            lastDay = day
            item(key = "jd-$day") {
                Text(day, color = Color(0xFFFFE8A8), fontFamily = Serif, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp))
            }
        }
        item(key = "jr-${r.sourceId}") { Box(Modifier.padding(horizontal = 12.dp)) { JournalRow(r, zone) } }
    }
    item(key = "jr-more") {
        Box(Modifier.padding(12.dp)) {
            if (shown.size < rows.size) Pill("Load the next 100 (${shown.size} of ${rows.size})", false, loadMore)
            else Text("The beginning of your records.", color = C.Faint, fontSize = 12.sp)
        }
    }
}

@Composable
private fun JournalRow(r: HistoryIndex.Row, zone: ZoneId) {
    val accent = if (r.real) Color(0xFF9BE38B) else Color(0xFFE3C58B)
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).drawBehind { drawRoundRect(Color(0xFF17121F), cornerRadius = CornerRadius(10.dp.toPx())) }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).drawBehind { drawCircle(accent) })
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("${if (r.real) "🌿" else "⚔"} ${r.kind.label} · ${r.title}", color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(r.detail, color = C.Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            r.link?.let { Text("corrects $it", color = Color(0xFFFFB454), fontSize = 11.sp) }
        }
        Text(r.at?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).format(timeFmt) } ?: HistoryIndex.NOT_RECORDED, color = C.Faint, fontSize = 11.sp)
    }
}

@Composable
private fun labPicture(name: String): ImageBitmap? {
    val ctx = LocalContext.current
    // Decoded once for the whole screen at half size (every boss card shows one of two pictures).
    return remember(name) {
        labCache.getOrPut(name) {
            runCatching {
                ctx.assets.open("${ArtLab.DIR}/$name.webp").use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 }) }?.asImageBitmap()
            }.getOrNull()
        }
    }
}
private val labCache = HashMap<String, ImageBitmap?>()

private fun LazyListScope.hallItems(items: List<Item>, hero: RpgState?, t: () -> Float) {
    val byId = items.associateBy { it.id }
    val wins = hero?.stable?.encounters?.values?.flatten()?.filter { it.state == Encounters.WON && !it.legacy }.orEmpty().sortedByDescending { it.wonAt }
    item(key = "h-boss") { SectionTitle("Hall of bosses", "${wins.size} fights won · true finish and catch-up shown apart") }
    if (wins.isEmpty()) item(key = "h-boss-empty") { Text("No boss fights won yet.", color = C.Muted, modifier = Modifier.padding(16.dp)) }
    grid("hb", wins, 3) { e, m ->
        val catchUp = e.cause == Encounters.CATCH_UP
        val tier = Rarity.entries[(e.tier - 1).coerceIn(0, 5)]
        FramedCard(tier, byId[e.item]?.title ?: "A removed title", t, m, caption = if (catchUp) "Caught up" else "Defeated") {
            val pic = labPicture(if (catchUp) "cheap-boss-3-critical" else "cheap-boss-4-defeated")
            if (pic != null) Image(pic, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text("art pending", color = C.Faint, fontSize = 11.sp, modifier = Modifier.align(Alignment.Center))
        }
    }
    val owned = hero?.stickers.orEmpty().filterValues { it > 0 }
    val cards = Stickers.all.filter { it.id in owned }.sortedByDescending { it.rarity.ordinal }
    MuseumProof.cardsShown = cards.size
    item(key = "h-cards") { SectionTitle("Card gallery", "${cards.size} of ${Stickers.all.size} cards · D232 frames, tier = the card's own rarity") }
    grid("hc", cards, 3) { s, m ->
        // The plain card picture inside the D232 frame (the frame shows the rarity). HoloSticker's offscreen layer per card
        // is too heavy for the emulator's software GPU with a screen full of them.
        FramedCard(s.rarity, s.name, t, m, caption = s.set.short) { PlainSticker(s) }
    }
    val replays = hero?.stable?.runs?.values?.flatMap { tr -> tr.records.filter { it.run > 1 && !it.withdrawn } }.orEmpty().sortedByDescending { it.finishedAt }
    item(key = "h-replay") { SectionTitle("Replays", "${replays.size} second (or later) runs") }
    items(replays, key = { "hr-${it.id}" }) { r ->
        Text("↻ ${r.title} · run ${r.run} · ${r.progress.ifBlank { "progress ${HistoryIndex.NOT_RECORDED}" }}", color = C.Text, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
}

@Composable
private fun PlainSticker(s: com.hobbies.tracker.rpg.Sticker) {
    val ctx = LocalContext.current
    val asset = s.asset
    if (asset != null) AsyncImage(
        model = remember(asset) { ImageRequest.Builder(ctx).data("file:///android_asset/$asset").crossfade(false).build() },
        contentDescription = s.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(6.dp),
    ) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(s.icon, fontSize = 34.sp) }
}

private fun LazyListScope.collectionItems(sets: List<CollectionsPreview.Progress>, t: () -> Float) {
    item(key = "c-village") {
        Column {
            SectionTitle("Monument village", "A monument rises when a set is complete · no deadlines, no seasons")
            MonumentVillage(sets, t)
        }
    }
    item(key = "c-title") { SectionTitle("Themed collections", "Progress comes from your history · proof: nothing is paid or saved") }
    items(sets, key = { "c-${it.set.slug}" }) { p -> CollectionRow(p) }
}

@Composable
private fun CollectionRow(p: CollectionsPreview.Progress) {
    val col = p.tier.col()
    // Edge drawn by hand, like the card name plates (the gradient border() modifier lost the emulator's software GPU).
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp).drawBehind {
        val cr = CornerRadius(12.dp.toPx())
        drawRoundRect(Color(0xFF17121F), cornerRadius = cr)
        drawRoundRect(if (p.complete) Brush.horizontalGradient(Gold, 0f, size.width) else SolidColor(C.Line), cornerRadius = cr, style = Stroke(1.dp.toPx()))
    }.padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.set.name, color = C.Text, fontFamily = Serif, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(if (p.complete) "Complete · ${p.set.monument.label}" else "${p.have} / ${p.need}", color = if (p.complete) Color(0xFFFFE8A8) else C.Muted, fontSize = 12.sp)
        }
        Text(p.set.blurb, color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            val f = (p.have.toFloat() / p.need).coerceIn(0f, 1f)
            drawRoundRect(Color(0x22FFFFFF), cornerRadius = CornerRadius(5.dp.toPx()))
            drawRoundRect(Brush.horizontalGradient(listOf(col.copy(alpha = 0.7f), col)), size = Size(size.width * f, size.height), cornerRadius = CornerRadius(5.dp.toPx()))
            // Milestone ticks.
            p.set.milestones.forEach { ms ->
                val x = size.width * ms / p.need
                drawCircle(if (ms <= p.have) Color(0xFFFFE8A8) else Color(0x66FFFFFF), 4f, Offset(x.coerceIn(4f, size.width - 4f), size.height / 2))
            }
        }
        Text("Milestones ${p.set.milestones.joinToString(" · ")}" + (p.next?.let { " · next at $it" } ?: ""), color = C.Faint, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

/** The village at dusk: one plot per set; a complete set's monument stands with a glow, the rest are empty plots. */
@Composable
private fun MonumentVillage(sets: List<CollectionsPreview.Progress>, t: () -> Float) =
    MonumentScene(sets.map { MonumentPlot(it.set.monument, it.tier, it.complete) }, t)

/** One plot of the monument scene: the monument shape, its tier glow, and whether it stands yet. */
internal data class MonumentPlot(val monument: Collections.Monument, val tier: Rarity, val standing: Boolean)

/** The dusk village with one plot per entry (shared by the P6-08p proof and the P6-08 walk-in room). */
@Composable
internal fun MonumentScene(plots: List<MonumentPlot>, t: () -> Float) {
    Box(Modifier.fillMaxWidth().height(200.dp).padding(horizontal = 12.dp).clip(RoundedCornerShape(16.dp))) {
        Spacer(remember { Modifier.fillMaxSize().baked(2.dp) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF2B1D4A), Color(0xFF8A4A5E), Color(0xFFE59A62))))
            drawCircle(Color(0x66FFE0B0), size.height * 0.18f, Offset(size.width * 0.8f, size.height * 0.42f))
            val hill = Path().apply {
                moveTo(0f, size.height * 0.62f)
                for (i in 0..8) { val x = size.width * i / 8f; lineTo(x, size.height * (0.55f + 0.06f * sin(i * 1.3f))) }
                lineTo(size.width, size.height); lineTo(0f, size.height); close()
            }
            drawPath(hill, Color(0xFF3A2A44))
        } })
        Canvas(Modifier.fillMaxSize()) {
            val ground = size.height * 0.78f
            drawRect(Brush.verticalGradient(listOf(Color(0xFF2A1E22), Color(0xFF140E10)), ground, size.height), Offset(0f, ground), Size(size.width, size.height - ground))
            val n = plots.size.coerceAtLeast(1)
            plots.forEachIndexed { i, p ->
                val cx = size.width * (i + 0.5f) / n
                val w = size.width / n * 0.6f
                drawOval(Color(0x66000000), Offset(cx - w * 0.6f + 6f, ground - 4f), Size(w * 1.2f, 10f))
                if (p.standing) {
                    val pulse = 0.7f + 0.3f * sin(t() * 1.5f + i)
                    drawCircle(Brush.radialGradient(listOf(p.tier.col().copy(alpha = 0.45f * pulse), Color.Transparent), Offset(cx, ground - w * 1.2f), w * 1.3f), w * 1.3f, Offset(cx, ground - w * 1.2f))
                    drawMonument(p.monument, cx, ground, w)
                    drawGem(Offset(cx, ground - w * 2.05f), w * 0.14f, p.tier)
                } else {
                    // An empty plot with a faint outline of what will stand there.
                    drawRect(Color(0x33FFFFFF), Offset(cx - w * 0.3f, ground - 4f), Size(w * 0.6f, 4f))
                    drawLine(Color(0x22FFFFFF), Offset(cx, ground - 4f), Offset(cx, ground - w * 1.3f), 1.5f)
                }
            }
            for (i in 0 until 24) {
                val x = ((i * 41) % 100) / 100f * size.width + sin(t() * 0.7f + i) * 6f
                val y = size.height * (0.35f + ((i * 29) % 40) / 100f) + cos(t() * 0.5f + i) * 5f
                drawCircle(Color(0xFFFFE08A).copy(alpha = 0.35f + 0.45f * (0.5f + 0.5f * sin(t() * 2.3f + i))), 2.2f, Offset(x, y))
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.radialGradient(listOf(Color.Transparent, Color(0x99000000)), center, size.maxDimension * 0.7f))
        }
    }
}

private fun DrawScope.drawMonument(kind: Collections.Monument, cx: Float, ground: Float, w: Float) {
    val lit = Brush.horizontalGradient(listOf(Color(0xFFE8D6B8), Color(0xFFA89070), Color(0xFF5A4838)), cx - w / 2, cx + w / 2)
    val trim = Brush.horizontalGradient(Gold, cx - w / 2, cx + w / 2)
    when (kind) {
        Collections.Monument.OBELISK -> {
            val p = Path().apply { moveTo(cx - w * 0.2f, ground); lineTo(cx - w * 0.12f, ground - w * 1.7f); lineTo(cx, ground - w * 1.95f); lineTo(cx + w * 0.12f, ground - w * 1.7f); lineTo(cx + w * 0.2f, ground); close() }
            drawPath(p, lit); drawRect(trim, Offset(cx - w * 0.3f, ground - w * 0.12f), Size(w * 0.6f, w * 0.12f))
        }
        Collections.Monument.STATUE -> {
            drawRect(lit, Offset(cx - w * 0.3f, ground - w * 0.5f), Size(w * 0.6f, w * 0.5f))
            drawRect(trim, Offset(cx - w * 0.34f, ground - w * 0.56f), Size(w * 0.68f, w * 0.07f))
            val body = Path().apply { moveTo(cx - w * 0.18f, ground - w * 0.56f); lineTo(cx - w * 0.1f, ground - w * 1.4f); lineTo(cx + w * 0.1f, ground - w * 1.4f); lineTo(cx + w * 0.18f, ground - w * 0.56f); close() }
            drawPath(body, lit); drawCircle(lit, w * 0.12f, Offset(cx, ground - w * 1.55f))
            drawLine(trim, Offset(cx + w * 0.12f, ground - w * 1.3f), Offset(cx + w * 0.3f, ground - w * 1.9f), w * 0.04f)
        }
        Collections.Monument.ARCH -> {
            drawRect(lit, Offset(cx - w * 0.45f, ground - w * 1.3f), Size(w * 0.2f, w * 1.3f))
            drawRect(lit, Offset(cx + w * 0.25f, ground - w * 1.3f), Size(w * 0.2f, w * 1.3f))
            drawArc(trim, 180f, 180f, false, Offset(cx - w * 0.45f, ground - w * 1.75f), Size(w * 0.9f, w * 0.9f), style = Stroke(w * 0.16f))
        }
        Collections.Monument.SHRINE -> {
            drawRect(lit, Offset(cx - w * 0.36f, ground - w * 1.0f), Size(w * 0.12f, w))
            drawRect(lit, Offset(cx + w * 0.24f, ground - w * 1.0f), Size(w * 0.12f, w))
            val roof = Path().apply { moveTo(cx - w * 0.55f, ground - w * 1.0f); lineTo(cx, ground - w * 1.6f); lineTo(cx + w * 0.55f, ground - w * 1.0f); close() }
            drawPath(roof, trim)
            drawCircle(Color(0xFFFFE8A8), w * 0.1f, Offset(cx, ground - w * 0.6f))
        }
        Collections.Monument.TOWER -> {
            drawRect(lit, Offset(cx - w * 0.25f, ground - w * 1.5f), Size(w * 0.5f, w * 1.5f))
            for (b in 0 until 3) drawRect(Color(0x55FFE8A8), Offset(cx - w * 0.06f, ground - w * (0.4f + b * 0.4f)), Size(w * 0.12f, w * 0.18f))
            val cone = Path().apply { moveTo(cx - w * 0.32f, ground - w * 1.5f); lineTo(cx, ground - w * 2.0f); lineTo(cx + w * 0.32f, ground - w * 1.5f); close() }
            drawPath(cone, trim)
        }
    }
}
