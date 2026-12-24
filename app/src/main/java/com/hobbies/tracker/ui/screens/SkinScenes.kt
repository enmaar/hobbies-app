package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlin.math.cos
import kotlin.math.sin

/**
 * Phase 8 P1 (D820): the code-drawn STAND-IN scenes of the three skins, until the painted environment plates of the
 * art pilot replace them (D813; each is one replaceable layer, Wave 2 ready). They are decorative only (no semantics),
 * still (no animation: calm in the car, at night and with Motion off) and keep the area behind live text dark enough for
 * AA contrast. They are NOT benchmark art: every review capture says "stand-in" while they show.
 *
 * The colours here are painted-scene colours (rain, rope, sea, sunset), not UI roles: they stay fixed in every skin.
 */
object SkinScenes {
    /**
     * Arena: a dark, rainy boxing hall. With [plate] (a painted skin plate in assets/skins, D830 art pilot) the painting
     * fills the area (cropped from [align]); until it has loaded, or without one, the code-drawn stand-in shows.
     * A shade keeps the floor dark behind the live name and HP.
     */
    @Composable
    fun ArenaHall(modifier: Modifier = Modifier, floor: Float = 0.80f, plate: String? = "arena_colosseum|arena_stage", align: Alignment = Alignment.BottomCenter) {
        Plate(modifier, plate, align, shadeFrom = 0.72f) { arena(floor) }
    }

    /** Archipelago: a twilight sea seen from above, the sun low on the horizon; islands and paths are drawn on top. */
    @Composable
    fun Sea(modifier: Modifier = Modifier, horizon: Float = 0.16f, plate: String? = "archipelago_sea|archipelago_map", align: Alignment = Alignment.TopCenter) {
        Plate(modifier, plate, align, shadeFrom = 0.82f) { sea(horizon) }
    }

    /** Orbit: drifting smoke on near-black behind the ring. */
    @Composable
    fun Smoke(modifier: Modifier = Modifier, plate: String? = "orbit_stars|orbit_smoke") {
        Plate(modifier, plate, Alignment.Center, shadeFrom = null) { smoke() }
    }

    /** A painted plate (cropped to fill) or, while it loads or when missing, the code-drawn [standIn]. Decorative. */
    @Composable
    private fun Plate(modifier: Modifier, plate: String?, align: Alignment, shadeFrom: Float?, standIn: DrawScope.() -> Unit) {
        val img = plate?.let { SkinArt.remember(it) }
        Box(modifier.fillMaxSize().clearAndSetSemantics { }) {
            if (img == null) Canvas(Modifier.fillMaxSize()) { standIn() }
            else {
                Image(img, null, Modifier.fillMaxSize(), alignment = align, contentScale = ContentScale.Crop)
                if (shadeFrom != null) Canvas(Modifier.fillMaxSize()) {
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0xB3030812), startY = size.height * shadeFrom, endY = size.height))
                }
            }
        }
    }

    /**
     * Orbit's ring: a dark steel band with bolts and the skin's orange glow running inside it ([glow] = the skin's
     * selection colour). Drawn around the centre of the canvas with outer radius [r] px.
     */
    fun DrawScope.ring(r: Float, glow: Color, band: Float) {
        val c = center
        drawCircle(Color(0xFF1B1F25), r, c, style = Stroke(band))
        drawCircle(Color(0xFF3A414B), r + band / 2f, c, style = Stroke(band * 0.12f))
        drawCircle(Color(0xFF0C0E11), r - band / 2f, c, style = Stroke(band * 0.10f))
        // The glow: a soft wide stroke, then the bright core.
        drawCircle(glow.copy(alpha = 0.18f), r - band * 0.18f, c, style = Stroke(band * 0.8f))
        drawCircle(glow, r - band * 0.18f, c, style = Stroke(band * 0.14f))
        // Bolts at the four quarters and between them.
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0 + 22.5)
            val p = Offset(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat())
            drawRoundRect(Color(0xFF4A525D), Offset(p.x - band * 0.32f, p.y - band * 0.32f), Size(band * 0.64f, band * 0.64f), CornerRadius(band * 0.12f))
            drawCircle(Color(0xFF15181D), band * 0.12f, p)
        }
    }

    private fun DrawScope.arena(floor: Float) {
        val w = size.width; val h = size.height
        drawRect(Brush.verticalGradient(0f to Color(0xFF0E2340), 0.55f to Color(0xFF0A1A30), 1f to Color(0xFF050E1B)))
        // Cool backlight from a high window (top centre) and a warm lamp at the top right.
        drawRect(Brush.radialGradient(listOf(Color(0x5571A8E0), Color.Transparent), center = Offset(w * 0.42f, 0f), radius = w * 0.75f))
        drawRect(Brush.radialGradient(listOf(Color(0x66FFB25C), Color.Transparent), center = Offset(w * 0.93f, h * 0.10f), radius = w * 0.30f))
        // Rain: fixed thin streaks (never animated).
        val rnd = java.util.Random(7)
        repeat(90) {
            val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h * floor
            val l = h * (0.03f + rnd.nextFloat() * 0.05f)
            drawLine(Color(0x22CFE4FF), Offset(x, y), Offset(x - l * 0.12f, y + l), strokeWidth = 1.2f)
        }
        // Ring ropes, slightly in perspective toward the right.
        val ropes = listOf(0.44f, 0.52f, 0.60f)
        ropes.forEachIndexed { i, y0 ->
            val col = if (i == 1) Color(0xFF8A2C34) else Color(0xFF52606F)
            drawLine(col.copy(alpha = 0.75f), Offset(w * 0.18f, h * y0), Offset(w, h * (y0 - 0.05f)), strokeWidth = h * 0.006f, cap = StrokeCap.Round)
        }
        // Corner post at the right edge.
        drawRect(Color(0xFF26313E), Offset(w * 0.94f, h * 0.30f), Size(w * 0.06f, h * (floor - 0.30f)))
        // Wet floor with a sheen ellipse under the figure; darkest at the bottom where the name and HP sit.
        drawRect(Brush.verticalGradient(0f to Color(0xFF0B1729), 1f to Color(0xFF040A14), startY = h * floor, endY = h), topLeft = Offset(0f, h * floor), size = Size(w, h * (1 - floor)))
        drawOval(Brush.radialGradient(listOf(Color(0x334F86C2), Color.Transparent), center = Offset(w * 0.6f, h * (floor + 0.02f)), radius = w * 0.45f),
            topLeft = Offset(w * 0.15f, h * (floor - 0.06f)), size = Size(w * 0.9f, h * 0.16f))
        // A soft shade over the bottom fifth so the live name and HP read (AA on the floor).
        drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0xCC030812), startY = h * 0.72f, endY = h))
    }

    private fun DrawScope.sea(horizon: Float) {
        val w = size.width; val h = size.height
        val hy = h * horizon
        // Twilight sky band.
        drawRect(Brush.verticalGradient(0f to Color(0xFF2B2450), 0.6f to Color(0xFF8A4A6A), 1f to Color(0xFFF09A5E), endY = hy), size = Size(w, hy))
        drawCircle(Color(0xFFFFD58A), h * 0.035f, Offset(w * 0.64f, hy * 0.92f))
        // Far mountains on the horizon.
        val m = Path().apply {
            moveTo(0f, hy)
            var x = 0f; var up = true
            val r = java.util.Random(3)
            while (x < w) { x += w * (0.05f + r.nextFloat() * 0.07f); lineTo(x, hy - (if (up) h * (0.02f + r.nextFloat() * 0.04f) else 0f)); up = !up }
            lineTo(w, hy); close()
        }
        drawPath(m, Color(0xFF3D3150))
        // Sea: teal, lighter near the horizon, with a sunlit path.
        drawRect(Brush.verticalGradient(0f to Color(0xFF2E8C84), 0.35f to Color(0xFF15615D), 1f to Color(0xFF0A3B3B), startY = hy, endY = h), topLeft = Offset(0f, hy), size = Size(w, h - hy))
        drawRect(Brush.radialGradient(listOf(Color(0x55FFC27A), Color.Transparent), center = Offset(w * 0.64f, hy), radius = w * 0.35f), topLeft = Offset(0f, hy), size = Size(w, h * 0.3f))
        // Wave glints.
        val r = java.util.Random(11)
        repeat(70) {
            val x = r.nextFloat() * w; val y = hy + r.nextFloat() * (h - hy)
            val l = w * (0.01f + r.nextFloat() * 0.025f)
            drawLine(Color(0x2AE6FFF6), Offset(x, y), Offset(x + l, y), strokeWidth = 1.5f, cap = StrokeCap.Round)
        }
        // Low mist at the bottom edge, where the panel overlaps.
        drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color(0xAA06292B), startY = h * 0.80f, endY = h))
    }

    /** An island at [c] (px), [rx] wide: rock, a green crown and a foam ring. Painted-scene colours. */
    fun DrawScope.island(c: Offset, rx: Float, seed: Int) {
        val ry = rx * 0.55f
        drawOval(Color(0x44E9FFF8), Offset(c.x - rx * 1.12f, c.y - ry * 0.85f), Size(rx * 2.24f, ry * 2.1f), style = Stroke(rx * 0.05f))
        val rock = Path()
        val r = java.util.Random(seed.toLong())
        val n = 14
        for (i in 0..n) {
            val a = Math.PI * 2 * i / n
            val k = 0.86f + r.nextFloat() * 0.18f
            val p = Offset(c.x + (rx * k * cos(a)).toFloat(), c.y + (ry * k * sin(a)).toFloat())
            if (i == 0) rock.moveTo(p.x, p.y) else rock.lineTo(p.x, p.y)
        }
        rock.close()
        drawPath(rock, Brush.verticalGradient(listOf(Color(0xFF6B6A5E), Color(0xFF3A3A34)), startY = c.y - ry, endY = c.y + ry))
        drawOval(Brush.radialGradient(listOf(Color(0xFF5E8F44), Color(0xFF2F5A2E)), center = Offset(c.x, c.y - ry * 0.25f), radius = rx * 0.8f),
            Offset(c.x - rx * 0.8f, c.y - ry * 0.95f), Size(rx * 1.6f, ry * 1.25f))
    }

    /** One route's curve and its measure, made once (D940: not a new path and measure for every route on every frame). */
    class Route(val path: Path, val measure: PathMeasure)

    /** The last few routes by their ends and the map width (exact floats), searched without allocating. Main thread only. */
    private class Routes {
        private val keys = FloatArray(5 * 16)
        private val vals = arrayOfNulls<Route>(16)
        private var n = 0; private var next = 0
        fun get(a: Offset, b: Offset, w: Float): Route {
            for (i in 0 until n) { val k = i * 5
                if (keys[k] == a.x && keys[k + 1] == a.y && keys[k + 2] == b.x && keys[k + 3] == b.y && keys[k + 4] == w) return vals[i]!! }
            val mx = (a.x + b.x) / 2f
            val mid = Offset(mx + (w / 2f - mx) * 0.55f, (a.y + b.y) / 2f - kotlin.math.abs(b.x - a.x) * 0.08f)
            val p = Path().apply { moveTo(a.x, a.y); quadraticTo(mid.x, mid.y, b.x, b.y) }
            val r = Route(p, PathMeasure().apply { setPath(p, false) })
            val i = next; next = (next + 1) % vals.size; if (n < vals.size) n++
            val k = i * 5; keys[k] = a.x; keys[k + 1] = a.y; keys[k + 2] = b.x; keys[k + 3] = b.y; keys[k + 4] = w; vals[i] = r
            return r
        }
    }
    private val routes = Routes()

    /** A dotted gold path between two islands (the archipelago's routes). */
    fun DrawScope.route(a: Offset, b: Offset, gold: Color, bright: Boolean = false, t: Float = 0f) {
        // D826: a gently curved sea route (the mockup's arcs), bending away from the straight line.
        // D828: the arc bows toward the map's middle (B3+), so a route never runs behind a side island.
        val r0 = routes.get(a, b, size.width)
        val p = r0.path
        // D825: a soft golden glow under the dotted sea route; the picked island's route shines brighter.
        val d = density
        drawPath(p, gold.copy(alpha = if (bright) 0.30f else 0.12f), style = Stroke(width = (if (bright) 7f else 5f) * d, cap = StrokeCap.Round))
        drawPath(p, gold.copy(alpha = if (bright) 1f else 0.8f), style = Stroke(width = (if (bright) 2.6f else 2f) * d, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.5f * d, 6f * d), -t * (if (bright) 14f else 8f) * d)))
        // Owner 2026-12-23 (1366: "no movement between the islands"): the route's own dots travel out from the harbour,
        // faster on the picked island's route, and a soft light glides along it ([t] = 0: still, for reduced motion).
        if (t != 0f) {
            val m = r0.measure
            val lap = if (bright) 3.6f else 6f
            for (k in 0 until (if (bright) 2 else 1)) {
                val f = (t / lap + k * 0.5f) % 1f
                val at = m.getPosition(m.length * f)
                val r = (if (bright) 18f else 12f) * d
                val fade = kotlin.math.sin(f * Math.PI.toFloat()).coerceIn(0f, 1f)
                val a = (if (bright) 1f else 0.7f) * fade
                drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = 0.75f * a), gold.copy(alpha = 0.22f * a), Color.Transparent), center = at, radius = r), r, at)
                drawCircle(Color(0xFFFFF6DA).copy(alpha = a), 3f * d, at)
            }
        }
    }

    private fun DrawScope.smoke() {
        val w = size.width; val h = size.height
        drawRect(Color(0xFF07090C))
        val r = java.util.Random(5)
        repeat(14) {
            val c = Offset(r.nextFloat() * w, r.nextFloat() * h)
            val rad = w * (0.18f + r.nextFloat() * 0.25f)
            drawCircle(Brush.radialGradient(listOf(Color(0x1FB8C0CC), Color.Transparent), center = c, radius = rad), rad, c)
        }
        drawRect(Brush.radialGradient(listOf(Color(0x22FF8A3D), Color.Transparent), center = Offset(w / 2f, h * 0.45f), radius = w * 0.55f))
    }
}

/**
 * Phase 8 P1 (D820): the skins' painted plates and cut-outs, bundled in assets/skins/ (generic original art from the
 * D830 art pilot, owner-approved look 2026-12-22 00:14 UTC; no titles, no personal data). Only the shown skin's pictures
 * are read, off the main thread, and kept in a small cache; a missing file just means the stand-in stays.
 */
object SkinArt {
    // Sized by memory (D828: the Plus scenes, islands, frames and media cards all stay decoded while Home shows).
    private val cache = object : android.util.LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val missing = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /** True when assets/skins/<name>.webp is bundled (a cheap open; used to fall back before drawing nothing). */
    fun exists(ctx: android.content.Context, name: String): Boolean =
        name.split('|').any { n -> try { ctx.assets.open("skins/$n.webp").close(); true } catch (e: java.io.IOException) { false } }

    /**
     * The picture assets/skins/<name>.webp, or null while loading or when there is none. "a|b" = the first of these that
     * exists (Plus art in Hobbies Test, D828, with the bundled pilot art as its fallback).
     */
    @Composable
    fun remember(name: String): ImageBitmap? {
        val ctx = LocalContext.current
        // Owner bug 2026-12-23 (1366): produceState keeps its last value when its key changes, so after switching titles
        // the first title's media card and boss figure stayed. The picture is now held together with its name and only
        // shown for that same name (SkinArtRules.shown), and a new name starts from the cache, never from the old picture.
        val held by produceState<Pair<String, ImageBitmap?>>(name to cache.get(name), name) {
            val now = cache.get(name)
            value = name to now
            if (now != null || name in missing) return@produceState
            // Only a file that isn't bundled is remembered as missing; a failed decode (low memory) is tried again later.
            val img = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                var failed = false
                val img = name.split('|').firstNotNullOfOrNull { n ->
                    try {
                        ctx.assets.open("skins/$n.webp").use { android.graphics.BitmapFactory.decodeStream(it) }?.asImageBitmap()
                    } catch (e: java.io.FileNotFoundException) { null } catch (e: java.io.IOException) { failed = true; null } catch (e: OutOfMemoryError) { failed = true; null }
                }
                if (img == null && !failed) missing += name
                img
            }?.also { cache.put(name, it) }
            value = name to img
        }
        return SkinArtRules.shown(held, name) { cache.get(it) }
    }
}

/** D850 fix: which picture a slot shows. A picture loaded for another name is never shown (no title shows another's art). */
internal object SkinArtRules {
    fun <T> shown(held: Pair<String, T?>, name: String, cached: (String) -> T?): T? =
        if (held.first == name) held.second else cached(name)
}
