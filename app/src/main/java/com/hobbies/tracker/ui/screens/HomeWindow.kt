package com.hobbies.tracker.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.data.CardDensity
import com.hobbies.tracker.rpg.HeroArt
import com.hobbies.tracker.rpg.HeroArtAssets
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Phase 8 B1a Sanctuary Home (D788): the window to your world at the top of Home.
 *
 * It is pure decoration (TalkBack skips it): the real painted valley sky for the time of day, seen through the painted
 * window frame (art request R1, `home/home_window_frame.webp`, delivered by the owner 2026-12-20: arch, ivy, lantern,
 * violet cloth on the sill, transparent centre). A bundled `home/sanctuary_view_<sky>.webp` (R2, not delivered yet)
 * will replace the valley; without the frame the app draws a plain arch stand-in. The sill stays empty (no figure until painted companion poses exist). Nothing moves, so motion, quiet hours and
 * battery saver have nothing to calm. The window shrinks first, and goes away entirely in landscape, so no action,
 * title or queue line is ever pushed off the first view by it.
 */
object HomeWindow {
    /** The deep surround of the arch (the brief's #0D0A12, used only for deep shadow). */
    val Deep: Color get() = C.Deep

    /**
     * The height of the view below the status bar, in dp, or 0 for no window. About a fifth of the portrait height at
     * normal size; smaller for big text, narrow phones and the Compact / Large densities; none in landscape or on very
     * short screens. Pure maths so the rules are unit-tested.
     */
    fun viewHeightDp(screenWidthDp: Int, screenHeightDp: Int, fontScale: Float, density: CardDensity): Int {
        // Short phones (under ~660 dp of app height, e.g. 320 x 640 or 360 x 640) and landscape: no window, so the
        // title, the boss strip and the +1 keep the first view (smoke W1-SANCT on the 320 x 640 CI emulator).
        if (screenHeightDp < SHORT_SCREEN_DP || screenWidthDp > screenHeightDp) return 0
        // Very big text (about 2x): the window goes, so the title, boss and +1 keep the first view (review B7).
        if (fontScale >= COLLAPSE_FONT_SCALE) return 0
        // Round 2 (Art Director F01/F02): a lower base (about 172 dp drawn with the status bar at 411 dp) and one multiplier
        // per reason (text, narrow, density). They do multiply together; the 88 dp floor keeps the result from a sliver.
        var h = screenHeightDp * 0.17f
        if (fontScale > 1.3f) h *= 0.6f else if (fontScale > 1.0f) h *= 0.75f
        if (screenWidthDp <= 360) h *= 0.85f
        when (density) { CardDensity.COMPACT -> h *= 0.88f; CardDensity.LARGE -> h *= 0.8f; else -> Unit }
        return h.toInt().coerceIn(88, 220)
    }

    /** Round 3 (F01/F08): narrow portrait phones fold the window while a session timer runs (the dock takes its room). */
    fun foldForTimer(screenWidthDp: Int): Boolean = screenWidthDp <= NARROW_TIMER_DP
    const val NARROW_TIMER_DP = 360

    const val FRAME = "home/home_window_frame.webp"
    /** From this Android font scale on, Home has no window (shrink first, then collapse). */
    const val SHORT_SCREEN_DP = 660
    const val COLLAPSE_FONT_SCALE = 1.8f

    @Volatile private var frameKnown: Boolean? = null
    /** The decoded frame and the last sky, kept for the app's life, so returning to Home never flashes or decodes again. */
    @Volatile var frameCache: ImageBitmap? = null
        private set
    @Volatile var viewCache: Pair<String, ImageBitmap>? = null
        private set

    /** Whether the painted frame is bundled (looked up once per process, so the layout never jumps when it loads). */
    fun hasFrame(ctx: android.content.Context): Boolean = frameKnown
        ?: runCatching { ctx.assets.list("home")?.contains("home_window_frame.webp") == true }.getOrDefault(false).also { frameKnown = it }

    /** The frame, decoded once at most [maxW] px wide; refused (null, the drawn arch then shows) without transparency (D318). */
    fun frame(ctx: android.content.Context, maxW: Int): ImageBitmap? = frameCache
        ?: slot(ctx, FRAME, maxW)?.let { if (it.hasAlpha()) it else { missing += FRAME; null } }?.asImageBitmap()?.also { frameCache = it }

    /** The view for [sky]: the bundled sanctuary view when there is one (R2), else the valley sky; the last one is kept. */
    fun view(ctx: android.content.Context, sky: String, maxW: Int): ImageBitmap? = viewCache?.takeIf { it.first == sky }?.second
        ?: (slot(ctx, "home/sanctuary_view_$sky.webp", maxW) ?: HeroArtAssets.get(ctx).background(sky))?.asImageBitmap()?.also { viewCache = sky to it }

    /**
     * The height of the whole window (status bar included) in dp. With the painted frame it is at most 0.42 of the width
     * (round 2: 172 dp at 411 dp), never taller than the size rules allow; the frame is anchored at its sill, so a lower
     * window crops the top of the arch and keeps the lantern and cloth.
     */
    fun artHeightDp(widthDp: Int, statusTopDp: Int, viewHeightDp: Int, frame: Boolean): Int =
        if (!frame) statusTopDp + viewHeightDp else minOf(widthDp * 42 / 100, statusTopDp + viewHeightDp)

    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())

    /** A bundled art-slot picture, decoded off the main thread at most [maxW] px wide; null when not bundled. */
    fun slot(ctx: android.content.Context, path: String, maxW: Int): android.graphics.Bitmap? {
        if (path in missing) return null
        return runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.assets.open(path).use { BitmapFactory.decodeStream(it, null, o) }
            var s = 1
            while (o.outWidth / (s * 2) >= maxW) s *= 2
            ctx.assets.open(path).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
        }.getOrNull().also { if (it == null) missing += path }
    }
}

/**
 * The window with "Today" and the fraction laid on its sill. [statusTop] is the status bar's height (the art runs
 * behind it, D57; the arch keeps the status bar dark and legible); [side] is Home's side margin (the art itself is
 * full-bleed). [header] is drawn at the bottom, over a fade into the page colour.
 */
@Composable
fun SanctuaryWindow(viewHeight: Dp, statusTop: Dp, side: Dp, folded: Boolean = false, header: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val sky = HeroArt.currentSky()
    val widthPx = ctx.resources.displayMetrics.widthPixels
    // Review A2/B1: both start from the kept pictures (no flash on return); only a first visit decodes, off the main thread.
    val view by produceState(HomeWindow.viewCache?.takeIf { it.first == sky }?.second, sky) {
        // A new time of day while Home stays open loads the new sky (the kept one is used only for the same sky).
        val kept = HomeWindow.viewCache?.takeIf { it.first == sky }?.second
        value = kept ?: withContext(Dispatchers.IO) { HomeWindow.view(ctx, sky, widthPx) }
    }
    var frameTried by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(HomeWindow.frameCache != null) }
    val frame by produceState(HomeWindow.frameCache) {
        if (value == null) value = withContext(Dispatchers.IO) { HomeWindow.frame(ctx, widthPx) }
        frameTried = true
    }
    val hasFrame = HomeWindow.hasFrame(ctx)
    val widthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val artH = HomeWindow.artHeightDp(widthDp, statusTop.value.toInt(), viewHeight.value.toInt(), hasFrame).dp
    // Full-bleed: widen past Home's side margins (the list keeps them for everything else).
    Box(
        Modifier.fillMaxWidth().layout { m, c ->
            val extra = (side * 2).roundToPx()
            val p = m.measure(c.copy(minWidth = c.maxWidth + extra, maxWidth = c.maxWidth + extra))
            layout(c.maxWidth, p.height) { p.place(-extra / 2, 0) }
        },
    ) {
        // Round 2 (F08): while today's details are open the window folds away (decoration goes first), so the focus title,
        // the boss and the dock keep their room; it comes back when they close. Instant in every motion level (no new
        // animation); the header stays the same node, so TalkBack focus stays on the fraction.
        if (!folded) Box(Modifier.fillMaxWidth().height(artH).background(HomeWindow.Deep).clearAndSetSemantics { }) {
            view?.let { Image(it, null, contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, 0.1f), modifier = Modifier.matchParentSize()) }
            val f = frame
            if (hasFrame && (f != null || !frameTried)) {
                // The painted frame keeps its sill (cropped from the top when the window is small).
                if (f != null) Image(f, null, contentScale = ContentScale.Crop, alignment = Alignment.BottomCenter, modifier = Modifier.matchParentSize())
                // A soft shade behind the status bar only, so the clock and icons stay readable over the ivy.
                Box(Modifier.fillMaxWidth().height(statusTop + 12.dp).background(Brush.verticalGradient(0f to HomeWindow.Deep.copy(alpha = 0.8f), 0.7f to HomeWindow.Deep.copy(alpha = 0.3f), 1f to Color.Transparent)))
            } else {
                // No frame bundled, or it was refused (no transparency) or failed to decode: the drawn stand-in.
                ArchStandIn(statusTop, side, Modifier.matchParentSize())
                // The sill: the view fades into the page, so the words on it always read on a calm, dark plane.
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Transparent, 0.78f to C.Bg.copy(alpha = 0.82f), 1f to C.Bg),
                    ),
                )
            }
        }
        // "Today" and the fraction: on the faded sill of the stand-in, or just under the painted sill (never over the
        // bright lantern light, so the words keep their contrast).
        Column(Modifier.fillMaxWidth().padding(start = side, end = side, top = when { folded -> statusTop + 12.dp; hasFrame -> artH + 4.dp; else -> artH - 44.dp })) { header() }
    }
}

/**
 * The stand-in for art request R1: a plain dark split arch, a thin apricot edge (the one warm detail) and a centre
 * mullion. Drawn by the app; reported as a placeholder, never as finished art.
 */
@Composable
private fun ArchStandIn(statusTop: Dp, side: Dp, modifier: Modifier) {
    Canvas(modifier.clearAndSetSemantics { }) {
        val w = size.width
        val top = statusTop.toPx() + 6.dp.toPx()
        val inset = side.toPx() * 0.6f
        val bottom = size.height
        val r = (w - inset * 2) * 0.22f
        val opening = Path().apply {
            addRoundRect(RoundRect(inset, top, w - inset, bottom + r, CornerRadius(r, r)))
        }
        val frame = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(androidx.compose.ui.geometry.Rect(0f, 0f, w, bottom))
            addPath(opening)
        }
        drawPath(frame, HomeWindow.Deep)
        drawPath(opening, C.Apricot.copy(alpha = 0.35f), style = Stroke(1.5.dp.toPx()))
        // The split: a slim centre mullion from the arch's crown down into the fade.
        val mw = 4.dp.toPx()
        drawRect(HomeWindow.Deep, topLeft = Offset(w / 2 - mw / 2, top), size = Size(mw, bottom - top))
        drawRect(C.Apricot.copy(alpha = 0.18f), topLeft = Offset(w / 2 - 0.5.dp.toPx(), top + r * 0.2f), size = Size(1.dp.toPx(), bottom - top))
    }
}
