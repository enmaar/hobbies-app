package com.hobbies.tracker.ui.screens

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.Skin
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Motion VI.2 (D873, owner 2026-12-23): Hobbies Test only, display only. The switch lives on this phone (Settings >
 * Appearance), on by default when the private VI.2 picture pack is in the build; off = the current Mythic look exactly
 * (the way back). Without the pack (the public CI build) nothing changes. Motion Off and Calm show the approved pictures
 * still: every VI.2 light is drawn only at Full motion.
 */
object Vi2 {
    private const val FILE = "vi2_local"
    /** True when this build carries the private VI.2 pictures. */
    var pack by mutableStateOf(false)
        private set
    var on by mutableStateOf(false)
        private set

    fun load(ctx: Context) {
        pack = BuildConfig.IS_TEST && SkinArt.exists(ctx, art(Skin.ARENA, Moment.CAR))
        on = pack && ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("on", true)
    }

    fun set(ctx: Context, v: Boolean) {
        if (!pack) return
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean("on", v).commit()
        on = v
    }

    /** The supplied moment picture's asset name (assets/skins/<name>.webp; the PNG converted losslessly). */
    fun art(skin: Skin, m: Moment): String = "vi2_" + SkinPlusRules.word(skin) + "_" + SkinHomeRules.asset(m)
}

/** The page's one VI.2 clock (the shared Mythic seconds), or null when VI.2 is off. */
val LocalVi2Clock = staticCompositionLocalOf<State<Float>?> { null }

/** The VI.2 picture placements (the supplied placements): plate px of the 709 × 1536 reference, recipe order. */
internal object Vi2Place {
    /** Archipelago islands: x, y, w, h (map units; the map is the plate's top 709 × 660). */
    val ISLES = arrayOf(
        doubleArrayOf(199.875, 342.125, 310.25, 233.75), doubleArrayOf(56.0, 44.0, 212.0, 176.0), doubleArrayOf(444.5, 41.5, 235.0, 185.0),
        doubleArrayOf(-4.0, 236.0, 224.0, 184.0), doubleArrayOf(485.5, 235.0, 221.0, 182.0),
    )
    /** Where each island's label sits: its centre below the island's bottom edge (measured on the reference). */
    val LABEL_DY = doubleArrayOf(22.0, 9.0, 3.0, 4.0, 7.0)
    const val MAP_W = 709.0
    const val MAP_H = 660.0
    /**
     * Place [slot]'s picture box in dp (left, top, width, height) for the moment with recipe index [vi] (-1 = no VI.2
     * picture): the picture keeps its own proportions, fits inside the slot, stands centred on the slot's base line.
     * x and y follow the map's width and height ([sx], [sy] dp per unit); sizes follow the width only (never stretched).
     */
    fun fit(slot: DoubleArray, vi: Int, sx: Float, sy: Float): FloatArray {
        val aspect = if (vi in ISLES.indices) ISLES[vi][2] / ISLES[vi][3] else slot[2] / slot[3]
        var w = slot[2]; var h = w / aspect
        if (h > slot[3]) { h = slot[3]; w = h * aspect }
        val cx = (slot[0] + slot[2] / 2) * sx; val bottom = (slot[1] + slot[3]) * sy
        val pw = (w * sx).toFloat(); val ph = (h * sx).toFloat()
        return floatArrayOf((cx - pw / 2).toFloat(), (bottom - ph).toFloat(), pw, ph)
    }
    /** Arena rail rectangles (w, h) and Orbit circle diameters, per recipe index. */
    fun arena(i: Int) = Vi2Fx.RECTS[i]
    fun orbitD(i: Int) = Vi2Fx.RINGS[i][2] * 2
}

/**
 * The VI.2 overlay sheets: decoded off the main thread on first use, kept in their own memory cache while the Home is
 * on screen (the cache holds one Home's full set, about 46 MB for Archipelago, so a loop never decodes a sheet twice)
 * and emptied when the Home leaves ([release]). Missing or undecodable sheets simply leave the still picture.
 */
internal object Vi2Sheets {
    private val cache = object : android.util.LruCache<String, ImageBitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val loading = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val missing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    /** Bumped when a sheet arrives (read while drawing, so the next frame shows it). */
    val arrived = mutableIntStateOf(0)
    /** After an out-of-memory decode no sheet is tried again for a while (never a retry every frame). */
    @Volatile private var pauseUntil = 0L

    fun get(ctx: Context, name: String): ImageBitmap? {
        cache.get(name)?.let { return it }
        if (name in missing || android.os.SystemClock.uptimeMillis() < pauseUntil || !loading.add(name)) return null
        val app = ctx.applicationContext
        scope.launch {
            try {
                val o = android.graphics.BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888 }
                val bmp = app.assets.open("skins/$name.webp").use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
                if (bmp == null) missing += name else cache.put(name, bmp.asImageBitmap())
            } catch (e: java.io.IOException) { missing += name } catch (e: RuntimeException) { missing += name } catch (e: OutOfMemoryError) {
                cache.evictAll(); pauseUntil = android.os.SystemClock.uptimeMillis() + 30_000L // tried again in 30 s, with room
            } finally { loading.remove(name) }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { arrived.intValue++ }
        }
        return null
    }

    /** Frees every decoded sheet (the Home left the screen). */
    fun release() = cache.evictAll()
}

/** Draws a VI.2 panel recipe over this element (clipped to it). Nothing when VI.2 is off or motion isn't Full. */
@Composable
internal fun Modifier.vi2Panel(type: Vi2Fx.Panel, id: Int = 0, skinIndex: Int? = null): Modifier {
    val sec = LocalVi2Clock.current ?: return this
    if (LocalMotion.current != MotionLevel.FULL) return this
    val k = skinIndex ?: LocalMythic.current.index
    val s = vi2Unit()
    val pen = remember { Vi2Fx.Pen() }
    return this.drawWithContent {
        drawContent()
        clipRect {
            scale(s, s, Offset.Zero) {
                with(Vi2Fx) { panel(pen, k, type, id, loop(sec.value), (size.width / s).toDouble(), (size.height / s).toDouble()) }
            }
        }
    }
}

/** True when this page draws VI.2 lights (so the older generic light sweep it supersedes stays off). */
@Composable
fun vi2Lights(): Boolean = LocalVi2Clock.current != null && LocalMotion.current == MotionLevel.FULL

/** Clips to [shape] only while a VI.2 light is drawn (the fallback look keeps its own edges, glow and ripple). */
@Composable
internal fun Modifier.vi2Clip(shape: androidx.compose.ui.graphics.Shape): Modifier = if (vi2Lights()) clip(shape) else this

/** VI.2 panel when on, else the page's existing light sweep (never both). */
@Composable
internal fun Modifier.vi2OrSweep(type: Vi2Fx.Panel, id: Int, phase: State<Float>, color: Color, strength: Float): Modifier =
    if (LocalVi2Clock.current != null) vi2Panel(type, id) else lightSweep(phase, color, strength)

/** Device px per reference unit: the reference screen is 709 units wide. */
@Composable
fun vi2Unit(): Float {
    val conf = LocalConfiguration.current
    return with(LocalDensity.current) { conf.screenWidthDp.toFloat() * density } / 709f
}

// ------------------------------------------------------------------------------------------ Archipelago island life

/**
 * The reference island life and lighting, per island, drawn in the island's own box (the moment's placement
 * rectangle mapped onto wherever this place's island stands). Recipe index [i]; frame f = floor(24 t) mod 192.
 */
internal object Vi2Isles {
    private val pen = Vi2Fx.Pen()
    private val PAPER_SHADE = Color(0xFF000000)
    private val WARM_ADD = Color(118 / 255f, 69 / 255f, 12 / 255f)
    private val TV_ADD = Color(62 / 255f, 37 / 255f, 11 / 255f)
    private val TV_SCREEN = Color(0xFFFFF3D2)
    private val CURTAIN = Color(0xFFCCF4FF)
    private val STREAK = Color(0xFFB6EFFF)
    private val SNOWC = Color(0xFFEEFBFF)

    private fun ramp(x: Double) = Vi2Fx.sat(x).let { it * it * (3 - 2 * it) }
    private fun h01(i: Int): Double { var k = (i.toLong() * 374761393L + 147059671L) and 0xFFFFFFFFL; k = ((k xor (k ushr 13)) * 1274126177L) and 0xFFFFFFFFL; return (k xor (k ushr 16)) / 4294967296.0 }

    /** Draws island [i]'s life in plate units; the scope is the island's box. [t] = seconds in the loop. */
    fun DrawScope.life(ctx: Context, i: Int, t: Float) {
        val r = Vi2Place.ISLES[i]
        val f = (t * 24).toInt().mod(192)
        val a = 2 * PI * f / 192.0
        val tt = f / 192.0
        scale((size.width / r[2]).toFloat(), (size.height / r[3]).toFloat(), Offset.Zero) {
            translate((-r[0]).toFloat(), (-r[1]).toFloat()) {
                pen.d = this; pen.ga = 1.0
                when (i) {
                    0 -> car(ctx, f, a)
                    1 -> { manga(ctx, f); amber(208.0, 116.0, 25.0, 10.0, 0.31 + 0.26 * cos(2 * a + 0.94)); leaves(tt, false) }
                    2 -> { deckStreak(a); snow(tt) }
                    3 -> { tvGlow(a); curtain(0, a) }
                    4 -> {
                        Vi2Sheets.get(ctx, "vi2fx_arch_drapes_" + f / 48)?.let { cell(it, f % 48, 8, 130, 118, 578.0, 286.0, 86.0, 78.0, 0.99f, BlendMode.SrcOver) }
                        Vi2Sheets.get(ctx, "vi2fx_arch_drapes_" + ((f / 48 + 1) % 4)) // the next sheet, ahead of time
                        curtain(1, a)
                        amber(635.0, 338.0, 10.0, 11.0, 0.5 + 0.36 * cos(4 * a) + 0.09 * sin(11 * a))
                        amber(602.0, 337.0, 13.0, 16.0, 0.31 + 0.24 * cos(4 * a - 0.6))
                        leaves(tt, true)
                    }
                }
            }
        }
    }

    /** One cell of a sheet drawn into a plate rectangle (no neighbouring-cell bleed: the source rect is exact). */
    private fun DrawScope.cell(img: ImageBitmap, n: Int, cols: Int, cw: Int, ch: Int, x: Double, y: Double, w: Double, h: Double, alpha: Float, blend: BlendMode) {
        translate(x.toFloat(), y.toFloat()) {
            scale((w / cw).toFloat(), (h / ch).toFloat(), Offset.Zero) {
                drawImage(img, IntOffset(n % cols * cw, n / cols * ch), IntSize(cw, ch), IntOffset.Zero, IntSize(cw, ch), alpha = alpha, blendMode = blend)
            }
        }
    }

    // One unit spot brush per colour, built once (no shader per call).
    private val spots = HashMap<ULong, Brush>()
    private fun spotBrush(col: Color): Brush = spots.getOrPut(col.value) {
        Brush.radialGradient(0f to col, 0.35f to col.copy(alpha = 0.6f), 0.7f to col.copy(alpha = 0.12f), 1f to col.copy(alpha = 0f), center = Offset.Zero, radius = 1f)
    }
    private val ARMS = intArrayOf(-1, 1, 0)
    private val LEDGE = doubleArrayOf(111.4, 293.33, 173.4, 285.6, 173.4, 319.4, 111.4, 319.4)

    /** A soft gaussian spot (the recipes' gs()) as an ellipse of radii rx, ry. */
    private fun DrawScope.spot(x: Double, y: Double, rx: Double, ry: Double, col: Color, alpha: Double, blend: BlendMode = BlendMode.SrcOver) {
        if (alpha <= 0.003) return
        translate(x.toFloat(), y.toFloat()) {
            scale(rx.toFloat() * 2f, ry.toFloat() * 2f, Offset.Zero) {
                drawCircle(spotBrush(col), 1f, Offset.Zero, alpha = Vi2Fx.sat(alpha).toFloat(), blendMode = blend)
            }
        }
    }

    private fun DrawScope.amber(x: Double, y: Double, rx: Double, ry: Double, k: Double) = spot(x, y, rx, ry, WARM_ADD, k * 2.2, BlendMode.Plus)

    private fun DrawScope.car(ctx: Context, f: Int, a: Double) {
        // The ledge shading the falls light lands on, then the falls pass (RGB light on black) screened over it.
        spot(423.0, 440.0, 22.0, 14.0, PAPER_SHADE, 0.44 - 0.23 * cos(a * 3 - 0.4))
        Vi2Sheets.get(ctx, "vi2fx_arch_falls_" + (f / 48 + 1) % 4)
        val sheet = Vi2Sheets.get(ctx, "vi2fx_arch_falls_" + f / 48) ?: return
        val n = f % 48
        cell(sheet, n, 8, 248, 144, 300.0, 397.0, 206.66666, 120.0, 0.82f, BlendMode.Screen)
        // The lower right water is lit at full strength (lit(): am = 1 there).
        clipRect(441.67f, 452f, 506.67f, 517f) { cell(sheet, n, 8, 248, 144, 300.0, 397.0, 206.66666, 120.0, 0.22f, BlendMode.Screen) }
    }

    private fun DrawScope.manga(ctx: Context, f: Int) {
        val z = if (f < 96) f - 8 else f - 111
        if (z !in 0..44) { Vi2Sheets.get(ctx, "vi2fx_arch_page"); return }
        val u = z / 44.0; val w = sin(PI * u); val amt = ramp(z / 4.0) * ramp((44 - z) / 4.0)
        // The page's travelling shadow, kept on the book (102..222 × 114..164).
        clipRect(102f, 114f, 222f, 164f) {
            spot(162 + 24 * cos(PI * u), 138.0, 15 + 9 * w, 15.0, PAPER_SHADE, 0.54 * amt)
        }
        val sheet = Vi2Sheets.get(ctx, "vi2fx_arch_page") ?: return
        cell(sheet, z, 9, 210, 154, 91.0, 72.0, 140.0, 102.0, amt.toFloat(), BlendMode.SrcOver)
    }

    private fun DrawScope.deckStreak(a: Double) {
        clipRect(550f, 132f, 612f, 163f) {
            val p = Vi2Fx.fract(2 * a / (2 * PI) + 0.48)
            val x = 550 + 62 * (1.72 * p - 0.32)
            pen.d = this; pen.halo(x, 147.5, 6.0, 18.0, STREAK, 0.56, -0.004 * 62)
        }
    }

    private fun DrawScope.snow(t: Double) {
        for (k in 0 until 88) {
            val n = 2000 + k * 13; val p = 2 * PI * h01(n); val u = Vi2Fx.fract(t * (1 + if (k % 4 == 0) 1 else 0) + h01(n + 1))
            val x = 469 + 199 * h01(n + 2) + 5 * sin(u * 8 + p) + 14 * u - 8 + 2 * sin(3 * 2 * PI * t + p)
            val top = 54 + abs(x - 573) * 0.29; val bottom = 208 - ((x - 570) / 108).let { it * it } * 25
            val y = top + u * (bottom - top)
            var op = ramp(u * 8) * ramp((1 - u) * 7) * (0.60 + 0.35 * h01(n + 3))
            val rr = 0.66 + 0.96 * h01(n + 4).let { it * it }
            val inScreen = x in 515.0..579.0 && y in 119.0..147.0
            if (k % 5 != 0 && inScreen) op *= 0.08
            op *= ramp((x - 451) / 21) * ramp((680 - x) / 22)
            if (op > 0.01) drawCircle(SNOWC, rr.toFloat() * 1.3f, Offset(x.toFloat(), y.toFloat()), alpha = op.toFloat())
        }
    }

    private fun DrawScope.tvGlow(a: Double) {
        val light = 0.48 + 0.37 * cos(3 * a - 0.16) + 0.115 * sin(5 * a + 0.6)
        spot(141.0, 306.0, 38.0, 22.0, TV_ADD, 0.86 * light * 2.0, BlendMode.Plus)
        spot(141.0, 330.0, 33.0, 6.0, TV_ADD, 0.76 * light * 2.0, BlendMode.Plus)
        pen.polyOf(LEDGE)
        clipPath(pen.polyPath()) {
            drawRect(TV_SCREEN, Offset(111f, 284f), Size(63f, 36f), alpha = (light * 0.21).toFloat().coerceIn(0f, 1f))
            spot(128 + 6 * sin(3 * a), 304.0, 18.0, 8.0, TV_SCREEN, light * 0.34)
            val bx = 88 + 111 * Vi2Fx.fract(2 * a / (2 * PI) + 0.12)
            pen.d = this; pen.halo(bx, 304.0, 8.0, 40.0, TV_SCREEN, 0.24, -0.45)
        }
    }

    /** The two existing waterfall curtains (TV island 0, Bedtime island 1): water bands sliding down. */
    private fun DrawScope.curtain(i: Int, a: Double) {
        val y0 = if (i == 1) 363.0 else 364.0; val len = if (i == 1) 34.0 else 38.0
        for (s in 0 until 18) {
            val u = (s + 0.5) / 18.0; val tq = kotlin.math.sqrt(u)
            val x0 = (if (i == 1) 540.0 else 115.0) - 7 * tq
            val h = (if (i == 1) 5.7 else 7.8) * (1.04 - 0.23 * u)
            val z = ramp(u * 10) * ramp((1 - u) * 7)
            val wave = 0.5 + 0.31 * cos(9 * tq - 16 * a + i * 2) + 0.18 * sin(tq * 13 - 23 * a)
            drawRect(CURTAIN, Offset((x0 - h).toFloat(), (y0 + u * len - len / 36).toFloat()), Size((2 * h).toFloat(), (len / 18 + 0.3).toFloat()), alpha = (z * (0.09 + 0.89 * wave) * 0.8).toFloat().coerceIn(0f, 1f))
        }
        spot((if (i == 1) 533.0 else 108.0), y0 + len, 11.0, 3.0, CURTAIN, 0.38 + 0.21 * cos(16 * a))
    }

    private val PINK_HI = Color(0xFFFFEAE8); private val PINK = Color(0xFFFF88AF); private val PURPLE_HI = Color(0xFFF4B0FF); private val PURPLE = Color(0xFFC55AF6)

    /** Detached petals (pink sakura over Manga) or purple leaves (Bedtime) on local wind. */
    private fun DrawScope.leaves(t: Double, purple: Boolean) {
        val tau = 2 * PI
        for (i in 0 until (if (purple) 14 else 15)) {
            val k = i * 43 + (if (purple) 795 else 0)
            val p = tau * h01(k); val u = Vi2Fx.fract((2 + if (i % 3 == 0) 1 else 0) * t + h01(k + 8))
            val x0: Double; val y0: Double; val d: Double
            if (purple) {
                if (i % 2 == 0) { x0 = 506 + 54 * h01(k + 1); y0 = 317 + 10 * h01(k + 2); d = 45 + 18 * h01(k + 3) }
                else { x0 = 652 + 40 * h01(k + 1); y0 = 280 + 19 * h01(k + 2); d = 65 + 26 * h01(k + 3) }
            } else {
                if (i % 5 == 1) { x0 = 219 + 21 * h01(k + 1); y0 = 114 + 7 * h01(k + 2); d = 45 + 23 * h01(k + 3) }
                else { x0 = 76 + 86 * h01(k + 1); y0 = 76 + 26 * h01(k + 2); d = 67 + 32 * h01(k + 3) }
            }
            val a = tau * t
            val breeze = sin(1.47 * tau * u + p + 0.47 * sin(2 * a)) * (7 + 5 * h01(k + 4)) + 2 * sin(2.5 * tau * u + p)
            val x = x0 + breeze + u * ((if (purple) -6 else 6) + 14 * (h01(k + 7) - 0.5))
            val y = y0 + d * (u * 0.88 + 0.12 * u * u) + 1.85 * sin(2 * tau * u + p)
            var op = ramp(u * 8) * ramp((1 - u) * 7)
            op *= if (purple) ramp((391 - y) / 9) else ramp((189 - y) / 8)
            if (!purple) op *= 1 - 0.64 * exp(-(((x - 161) / 42).let { it * it } + ((y - 134) / 25).let { it * it }))
            if (op < 0.01) continue
            val phi = 0.85 + 1.1 * sin(2 * tau * u + p) + 0.5 * cos(a + p)
            val roll = p + u * (8 + 5 * h01(k + 6))
            val len = (if (purple) 1.09 else 1.26) * (2.22 + 1.8 * h01(k + 5))
            val wid = len * (0.19 + 0.40 * abs(cos(roll)))
            val col = androidx.compose.ui.graphics.lerp(if (purple) PURPLE else PINK, if (purple) PURPLE_HI else PINK_HI, (0.39 + 0.19 * sin(roll)).toFloat().coerceIn(0f, 1f))
            translate(x.toFloat(), y.toFloat()) {
                rotateRad(phi.toFloat(), Offset.Zero) {
                    drawOval(col, Offset((-len).toFloat(), (-wid).toFloat()), Size((2 * len).toFloat(), (2 * wid).toFloat()), alpha = (0.97 * op).toFloat())
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------- the water and boats

    private val WAKE = Color(0xFFD1FFFF); private val HULL_SHADOW = Color(0xFF053444)

    /**
     * The reference boats: the two boats cross the open channel once a loop and reset only behind cliffs; each draws its
     * wake (a churned V of white water) and hull shadow. Map units; [draw] puts the boat picture at its (x, y, roll).
     */
    fun DrawScope.boats(t: Float, draw: DrawScope.(x: Float, y: Float, roll: Float) -> Unit) {
        val a = 2 * PI * (t / 8.0)
        for (k in 0..1) {
            val u = Vi2Fx.fract(a / (2 * PI) + if (k == 1) 0.884 else 0.47)
            val bx = if (k == 1) 542 - 174 * u else 531 - 343 * u
            var by = if (k == 1) 305 + 105 * u else 128 + 47 * u
            val roll = sin(7 * a + k * 0.7); by += 1.05 * roll - 3 * sin(u * 2 * PI)
            val slope = if (k == 1) 0.5 else 0.13
            // The wake: two arms opening behind the hull (its trailing side is +x), churning as it fades out.
            for (arm in ARMS) {
                var px = bx; var py = by
                for (s in 1..12) {
                    val dx = s * 4.0
                    val spread = if (arm == 0) 0.0 else arm * (1.1 + 0.112 * dx)
                    val nx = bx + dx; val ny = by - dx * slope + spread + 0.54 * sin(dx * 0.53 - 8 * a) * (if (arm == 0) 0.4 else 1.0)
                    val churn = 0.73 + 0.22 * sin(dx * 1.6 - 21 * a)
                    val fade = ramp((48 - dx) / 42)
                    drawLine(WAKE, Offset(px.toFloat(), py.toFloat()), Offset(nx.toFloat(), ny.toFloat()), strokeWidth = if (arm == 0) 2.2f else 1.1f,
                        alpha = ((if (arm == 0) 0.38 else 0.72) * churn * fade).toFloat().coerceIn(0f, 1f))
                    px = nx; py = ny
                }
            }
            spot(bx, by + 2, 9.0, 2.3, HULL_SHADOW, 0.45)
            draw(bx.toFloat(), by.toFloat(), roll.toFloat())
        }
    }

    /** A cheap stand-in for the offline sea: the sun's glitter column and a slow swell of soft highlights. */
    fun DrawScope.water(t: Float) {
        val a = 2 * PI * (t / 8.0)
        pen.d = this; pen.ga = 1.0
        for (j in 0 until 9) {
            val y = 90.0 + j * 40; val x = 232 + 0.055 * (y - 80); val w = 35 + 0.13 * (y - 80)
            pen.ga = Vi2Fx.sat((448 - y) / 220)
            pen.reflections(x - w, y, 2 * w, 38.0, a + j, 7, Vi2Fx.SUN)
        }
        pen.ga = 0.5
        pen.reflections(20.0, 80.0, 670.0, 560.0, a, 60, Color(0xFF9FFCFB))
        pen.ga = 1.0
    }

    private val sweepBrush = HashMap<ULong, Brush>()

    /** The light travelling round the picked island's halo. */
    fun DrawScope.haloSweep(center: Offset, size: Size, t: Float, gold: Color) {
        val a = 2 * PI * (t / 8.0)
        val x = center.x + (size.width / 2f * 0.88f) * sin(2 * a).toFloat()
        val dy = (size.height / 2f) * kotlin.math.sqrt((1 - ((x - center.x) / (size.width / 2f)).let { it * it }).coerceAtLeast(0f))
        val b = sweepBrush.getOrPut(gold.value) { Brush.radialGradient(listOf(Color(0xFFFFFFDB), gold.copy(alpha = 0.4f), Color.Transparent), center = Offset.Zero, radius = 1f) }
        val r = 14f * density
        for (k in 0..1) {
            val y = if (k == 0) center.y - dy else center.y + dy
            translate(x, y) { scale(r, r, Offset.Zero) { drawCircle(b, 1f, Offset.Zero, alpha = 0.85f) } }
        }
    }
}

/** True on Full motion (VI.2 lights move only then; Calm and Off keep the pictures still). */
@Composable
fun vi2Moving(): Boolean = Vi2.on && LocalMotion.current == MotionLevel.FULL

@Composable
fun vi2Ctx(): Context = LocalContext.current

@Suppress("unused") private val keepMin = min(1, 2)
