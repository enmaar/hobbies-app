package com.hobbies.tracker.ui.screens

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Motion VI.2 (D873): the owner's supplied light recipes (the reference: the Home stages, the moment
 * tiles and the nine pages) drawn natively on a DrawScope. Every recipe draws in the reference's own units (plate px of
 * the 709 × 1536 reference, or a panel's local units at that scale); the caller sets the transform. Time t is seconds in
 * the 8 s loop (the shared Mythic clock mod 8, so the loop seam is exact). Decorative only: never touches input,
 * semantics or data. No allocation per frame beyond what Skia needs (brushes and paths are reused).
 */
internal object Vi2Fx {
    const val LOOP = 8f
    private const val T = 2 * PI

    val SUN = Color(0xFFFFAD45); val ICE = Color(0xFF89D8FF); val VIOLET = Color(0xFFB590FF)
    val GOLD = Color(0xFFFFDC87); val WHITE = Color(0xFFFFFCF4)
    private val TORCH_FLAME = Color(0xFFFFB12B); private val TORCH_CORE = Color(0xFFFFFADA); private val TORCH_OUT = Color(0xFFFF760E)
    private val SNOW = Color(0xFFEAFFFF)

    fun fract(x: Double) = x - floor(x)
    fun rnd(i: Double) = fract(sin(i * 55.843 + 7.13) * 19754.789)
    fun rnd(i: Int) = rnd(i.toDouble())
    fun pulse(x: Double) = 0.5 + 0.5 * cos(x)
    fun sat(x: Double) = min(1.0, max(0.0, x))

    // Fixed recipe numbers, built once (not per frame).
    private val K0 = doubleArrayOf(33.0, 39.0, 70.0, 36.0, 66.0, 60.0, 27.0, 63.0)
    private val K1 = doubleArrayOf(22.0, 40.0, 75.0, 35.0, 80.0, 56.0, 28.0, 63.0)
    private val K2 = doubleArrayOf(17.0, 23.0, 94.0, 21.0, 95.0, 63.0, 17.0, 61.0)
    private val K3 = doubleArrayOf(20.0, 22.0, 92.0, 14.0, 92.0, 55.0, 20.0, 56.0)
    private val K4 = doubleArrayOf(45.0, 57.0, 68.0, 55.0, 77.0, 74.0, 54.0, 78.0)
    private val K5 = doubleArrayOf(46.0, 58.0, 71.0, 56.0, 78.0, 76.0, 53.0, 80.0)
    private val K6 = intArrayOf(51, 286, 160, 397, 522)
    private val K7 = doubleArrayOf(0.16, 0.22, 0.74, 0.88)
    private val K8 = doubleArrayOf(0.32, 0.42, 0.71, 0.83)
    private val K9 = doubleArrayOf(0.53, 0.39, 0.65, 0.26)
    private val K10 = intArrayOf(131, 231, 0, 210, 235, 1, 68, 218, 2)
    private val K11 = intArrayOf(218, 159, 0, 274, 177, 1, 163, 207, 2)
    private val K12 = intArrayOf(29, 112, 278, 373)

    /** Seconds in the 8 s loop. */
    fun loop(sec: Float): Float = ((sec % LOOP) + LOOP) % LOOP

    // One halo brush per tint (a unit radial gradient at the origin, scaled per call): built once, reused every frame.
    // D940: looked up without boxing (a HashMap<ULong, _> made a new key object for each of the hundreds of halos a frame).
    private val brushes = ColorCache { tint ->
        Brush.radialGradient(
            0f to tint, 0.24f to tint.copy(alpha = 0xAE / 255f), 0.67f to tint.copy(alpha = 0x38 / 255f), 1f to tint.copy(alpha = 0f),
            center = Offset.Zero, radius = 1f,
        )
    }

    /** The pen: the recipes' drawing words over one DrawScope (with the canvas "global alpha" of the recipes). */
    class Pen {
        lateinit var d: DrawScope
        var ga = 1.0
        private val flame = Path()
        private val strokes = FloatCache { Stroke(it) }
        private val poly = Path()

        fun halo(x: Double, y: Double, w: Double, h: Double, tint: Color, q: Double, rot: Double = 0.0) {
            if (q < 0.005 || w <= 0 || h <= 0) return
            val a = (sat(q) * ga).toFloat()
            if (a <= 0f) return
            d.translate(x.toFloat(), y.toFloat()) {
                rotateRad(rot.toFloat(), Offset.Zero) {
                    scale(w.toFloat(), h.toFloat(), Offset.Zero) {
                        drawRect(brushes[tint], Offset(-1f, -1f), Size(2f, 2f), alpha = a)
                    }
                }
            }
        }

        fun line(x: Double, y: Double, r: Double, s: Double, col: Color, w: Double, a: Double = 1.0) {
            if (a < 0.003) return
            d.drawLine(col, Offset(x.toFloat(), y.toFloat()), Offset(r.toFloat(), s.toFloat()), w.toFloat(), StrokeCap.Round, alpha = (sat(a) * ga).toFloat())
        }

        fun dot(x: Double, y: Double, r: Double, col: Color, a: Double) {
            if (a < 0.004) return
            d.drawCircle(col, r.toFloat(), Offset(x.toFloat(), y.toFloat()), alpha = (sat(a) * ga).toFloat())
        }

        fun star(x: Double, y: Double, r: Double, tint: Color, q: Double) {
            halo(x, y, 2.4 * r, 2.4 * r, tint, 0.85 * q); halo(x, y, r * 3.3, 0.28 * r, WHITE, 0.84 * q)
            halo(x, y, r * 0.25, 1.52 * r, WHITE, 0.9 * q); dot(x, y, 0.36 * r, WHITE, q)
        }

        fun band(x: Double, y: Double, w: Double, h: Double, tint: Color, q: Double, angle: Double = -0.3) {
            halo(x, y, w, h, tint, q, angle); halo(x, y, w * 0.18, h, WHITE, q * 0.65, angle)
        }

        fun torch(x: Double, y: Double, r: Double, a: Double) {
            val k = 0.54 + 0.17 * sin(a * 7 + x) + 0.11 * sin(13 * a + y) + 0.14 * cos(3 * a + x)
            val dx = r * 0.24 * sin(5 * a + y); val l = r * (0.86 + k)
            halo(x, y, r * 3.3, r * 4.4, TORCH_OUT, k); halo(x, y - r * 0.6, r * 1.35, r * 2.7, GOLD, k + 0.1)
            flame.reset()
            flame.moveTo((x - r * 0.48).toFloat(), (y + r * 0.25).toFloat())
            flame.quadraticBezierTo((x - r * 0.55).toFloat(), (y - r * 0.62).toFloat(), (x + dx).toFloat(), (y - l).toFloat())
            flame.quadraticBezierTo((x + r * 0.68).toFloat(), (y - r * 0.37).toFloat(), (x + r * 0.34).toFloat(), (y + r * 0.24).toFloat())
            flame.close()
            d.drawPath(flame, TORCH_FLAME, alpha = (0.85 * ga).toFloat())
            halo(x, y, r * 0.62, r * 1.16, TORCH_CORE, 0.96)
        }

        fun snow(x: Double, y: Double, w: Double, h: Double, a: Double, count: Int) {
            for (i in 0 until count) {
                val f = fract(rnd(i + 75) + (1 + i % 3) * a / T); val z = rnd(i + 185)
                val px = x + w * rnd(i + 44) + sin(a * 2 + 9 * f + i) * w * 0.053; val py = y + h * f
                val b = sat(min(f * 7, (1 - f) * 6)) * (0.5 + 0.45 * z)
                dot(px, py, 0.62 + z * 0.99, SNOW, b)
                if (i % 4 == 0) halo(px, py, 3.8, 3.8, ICE, b * 0.58)
            }
        }

        fun reflections(x: Double, y: Double, w: Double, h: Double, a: Double, n: Int, color: Color) {
            for (i in 0 until n) {
                val phase = rnd(i + 43) * T
                val fx = x + w * rnd(i + 970) + w * 0.07 * sin(a * 2 + phase); val fy = y + h * rnd(i + 320) + h * 0.023 * cos(a * 3 + phase)
                val p = pulse((i % 3 + 2) * a + phase).pow(2.6)
                if (p > 0.09) halo(fx, fy, w * (0.056 + 0.13 * rnd(i + 37)), 0.8 + h * (0.013 + 0.019 * rnd(i + 7)), color, p * 0.59)
            }
        }

        /** Draws [block] clipped to the polygon [pts] (x0, y0, x1, y1, ...). */
        inline fun clip(pts: DoubleArray, block: () -> Unit) {
            polyOf(pts)
            d.clipPath(polyPath()) { block() }
        }
        fun polyPath() = poly
        fun polyOf(pts: DoubleArray) {
            poly.reset()
            var i = 0
            while (i < pts.size) { if (i == 0) poly.moveTo(pts[i].toFloat(), pts[i + 1].toFloat()) else poly.lineTo(pts[i].toFloat(), pts[i + 1].toFloat()); i += 2 }
            poly.close()
        }

        /** [stroke] = the outline width, or 0 for a filled ellipse (D940: a plain Float, so a call boxes nothing). */
        fun ellipse(x: Double, y: Double, rx: Double, ry: Double, rot: Double, col: Color, alpha: Double, stroke: Float = 0f) {
            if (alpha < 0.004) return
            d.translate(x.toFloat(), y.toFloat()) {
                rotateRad(rot.toFloat(), Offset.Zero) {
                    drawOval(col, Offset((-rx).toFloat(), (-ry).toFloat()), Size((2 * rx).toFloat(), (2 * ry).toFloat()), alpha = (sat(alpha) * ga).toFloat(),
                        style = if (stroke > 0f) strokes[stroke] else androidx.compose.ui.graphics.drawscope.Fill)
                }
            }
        }

        // ---- panel helpers (reference panel())
        fun glow(a: Double, x: Double, y: Double, n: Int = 0, r: Double = 13.0, col: Color = GOLD) {
            val l = 0.36 + 0.27 * sin(a * 3 + 1.4 * n) + 0.12 * sin(a * 7 + n * 0.74)
            halo(x, y, r, r * 1.14, col, l); halo(x, y, r * 0.28, r * 0.33, WHITE, 0.16 + 0.65 * l)
        }

        fun stars(a: Double, x: Double, y: Double, w: Double, h: Double, n: Int) {
            for (i in 0 until n) {
                val p = pulse((i % 3 + 2) * a + i * 1.32).pow(5)
                if (p > 0.06) star(x + rnd(i + 8) * w, y + rnd(i + 39) * h, 1.3 + rnd(i + 14) * 2.5, ICE, p)
            }
        }

        fun falls(t: Double, a: Double, x: Double, y: Double, width: Double, height: Double, shift: Double) {
            // Each water filament accelerates from its own lip, then dissolves into white water.
            for (j in 0 until 13) {
                val f = fract((5 + j % 3) * t / 8 + rnd(j)); val u = f * (0.56 + 0.44 * f)
                val r = x + width * rnd(3 + j) + shift * sqrt(u); val v = y + height * u
                val l = height * (0.18 + 0.13 * u); val alpha = sin(f * PI) * 0.74
                halo(r, v, 1.1 + width * 0.084, l, FALL_HALO, alpha * 0.86, -atan2(shift * 0.48, height))
                line(r, v, r + shift * 0.07, v + min(l * 0.56, height * (1 - u)), FALL_LINE, 0.4 + width * 0.04, alpha)
            }
            halo(x + width / 2 + shift, y + height, width * 1.56, 6.0, ICE, 0.38 + 0.22 * cos(a * 7))
            reflections(x + shift - 4, y + height, width + 9, 4.0, a, 9, WHITE)
        }

        fun sakura(t: Double, x: Double, y: Double, w: Double, l: Double, count: Int) {
            for (j in 0 until count) {
                val f = fract(t / 8 * (2 + j % 2) + rnd(j + 23))
                val px = x + rnd(j + 18) * w + 7 * sin(f * 8 + j); val py = y + l * f
                val keep = ga
                ga *= sat(8 * min(f, 1 - f))
                ellipse(px, py, 2.1 + 0.75 * rnd(j), 0.55 + 1.05 * abs(sin(12 * f + j)), j + sin(f * 12 + j) * 1.24, if (j % 3 != 0) PETAL_LIGHT else PETAL_DEEP, 1.0)
                ga = keep
            }
        }

        fun metal(t: Double, x: Double, y: Double, w: Double, h: Double, delay: Double = 0.0) {
            val f = fract(t / 6 + delay)
            if (f < 0.52) band(x + w * (f * 3.1 - 0.3), y, w * 0.14, h, WHITE, 0.48 * sin(PI * f / 0.52), 0.4)
        }
    }

    private val FALL_HALO = Color(0xFFC7F5FF); private val FALL_LINE = Color(0xFFD7F6FF)
    private val PETAL_LIGHT = Color(0xFFFFC8DE); private val PETAL_DEEP = Color(0xFFF681B1)

    // ------------------------------------------------------------------------------------------- moment tiles
    /** The Arena rail rectangles and Orbit rings of the reference (plate px), in the recipe's moment order. */
    val RECTS = arrayOf(doubleArrayOf(543.0, 87.0, 139.0, 125.0), doubleArrayOf(549.0, 259.0, 128.0, 116.0), doubleArrayOf(543.0, 421.0, 139.0, 126.0), doubleArrayOf(543.0, 589.0, 139.0, 124.0), doubleArrayOf(543.0, 756.0, 139.0, 124.0))
    val RINGS = arrayOf(doubleArrayOf(353.0, 172.0, 65.0), doubleArrayOf(592.0, 377.0, 69.0), doubleArrayOf(501.0, 651.0, 66.0), doubleArrayOf(206.0, 650.0, 65.0), doubleArrayOf(116.0, 377.0, 66.0))

    /**
     * reference moment(): the light inside one Arena (k = 0) or Orbit (k = 2) moment picture, recipe index [i] (0 car,
     * 1 manga, 2 deck, 3 tv, 4 bedtime). The scope's size is the picture's drawn box (already clipped to its frame or
     * circle). [atlas] = the curved page sheet (9 × 5 cells of 200 px) for the manga page turn.
     */
    fun DrawScope.moment(pen: Pen, k: Int, i: Int, t: Float, atlas: ImageBitmap?) {
        val a = t * T / 8
        val o = k == 2
        val w: Double; val h: Double
        if (o) { val r = RINGS[i][2]; w = 2 * r; h = 2 * r } else { w = RECTS[i][2]; h = RECTS[i][3] }
        pen.d = this; pen.ga = 1.0
        scale(size.width / 100f, size.height / 100f, Offset.Zero) { with(pen) {
            pen.d = this@scale
            fun lamp(x: Double, y: Double, j: Int) = halo(x, y, 6.0, 9.0, GOLD, 0.12 + 0.86 * pulse(a * 3 + j * 0.67).pow(3))
            when (i) {
                0 -> {
                    val cx = if (o) 50.0 else 57.0; val cy = if (o) 80.0 else 68.0
                    if (o) {
                        for (j in 0 until 7) { lamp(9 + j * 5.8, 46 - j * 0.8, j); lamp(91 - j * 5.8, 46 - j * 0.8, j) }
                        halo(72.0, 16.0, 19.0, 19.0, ICE, 0.13 + 0.5 * pulse(a * 2))
                        star(27.0, 16.0, 3.0, GOLD, pulse(a * 4).pow(4))
                    } else {
                        torch(17.0, 36.0, 3.6, a); torch(96.0, 32.0, 4.1, a)
                        halo(62 + 7 * sin(a), 29.0, 6.0, 26.0, ICE, 0.83, 0.09); halo(62.0, 34.0, 19.0, 31.0, ICE, 0.3)
                    }
                    reflections(14.0, if (o) 43.0 else 38.0, 73.0, 10.0, a, 22, if (o) GOLD else ICE)
                    // The stereo inside the dashboard: its own bars, never real app statistics.
                    val rad = if (o) 16.0 else 17.0
                    halo(cx, cy, 22.0, 8.0, SUN, 0.18 + 0.38 * pulse(4 * a))
                    for (j in -13..13) {
                        val amp = (0.75 + 5.8 * pulse(a * (5 + abs(j) % 4) + j * 0.66 + 1.6 * sin(a * 3 + j * 0.26)).pow(1.5)) * (1 - abs(j) * 0.045)
                        line(cx + j * rad / 13, cy - amp, cx + j * rad / 13, cy + amp, if (j % 4 != 0) GOLD else WHITE, 0.78, 0.9)
                    }
                    if (!o) { val q = 3.48 + 1.31 * pulse(2 * a + 0.5); line(27.5, 75.0, 27.5 + cos(q) * 5, 75 + sin(q) * 5, GOLD, 0.73, 0.96) }
                }
                1 -> {
                    val n = (fract(a * 2 / T + (if (o) 0.90 else 0.96)) * 96).roundToInt()
                    if (o) { halo(75.0, 16.0, 20.0, 16.0, SUN, 0.16 + 0.55 * pulse(3 * a)); star(72.0, 12.0, 4.0, GOLD, pulse(3 * a).pow(4)) }
                    else { halo(53.0, 16.0, 20.0, 18.0, SUN, 0.22 + 0.55 * pulse(3 * a)); halo(51.0, 47.0, 10.0, 20.0, ICE, 0.23 + 0.58 * pulse(a * 2)); torch(96.0, 30.0, 3.5, a) }
                    if (atlas != null && n <= 44) {
                        // Back to plate units at the picture's corner, then the sheet's own offset.
                        scale((100 / w).toFloat(), (100 / h).toFloat(), Offset.Zero) {
                            translate(if (o) -3f else -8f, if (o) -3f else -14f) {
                                pen.d = this
                                val tt = n / 44.0; val alpha = min(1.0, min(n / 4.0, (44 - n) / 4.0))
                                halo(72 + 30 * cos(tt * PI), if (o) 92.0 else 111.0, 50.0, if (o) 48.0 else 30.0, PAGE_SHADOW, 0.76 * alpha)
                                if (alpha > 0) drawImage(atlas, IntOffset(n % 9 * 200, n / 9 * 200), IntSize(200, 200), IntOffset.Zero, IntSize(144, 144), alpha = alpha.toFloat())
                            }
                        }
                        pen.d = this@scale
                    }
                }
                2 -> {
                    if (o) halo(36 + 6 * cos(a), 18 + 4 * sin(2 * a), 39.0, 9.0, DECK_WARM, 0.57 * pulse(2 * a), -0.53)
                    else { torch(51.0, 21.0, 3.5, a); torch(62.0, 21.0, 2.7, a); reflections(21.0, 77.0, 68.0, 12.0, a, 17, ICE) }
                    snow(7.0, 1.0, 86.0, 37.0, a, if (o) 33 else 22)
                    clip(if (o) K0 else K1) {
                        halo(48.0, 53.0, 35.0, 17.0, ICE, 0.07 + 0.34 * pulse(4 * a)); band(4 + 97 * fract(2 * a / T + 0.46), 48.0, 7.0, 37.0, WHITE, 0.66, 0.28); snow(24.0, 30.0, 54.0, 34.0, a, 24)
                    }
                }
                3 -> {
                    val l = 0.47 + 0.35 * cos(3 * a) + 0.16 * sin(5 * a)
                    halo(55.0, 50.0, 48.0, 31.0, SUN, l * 0.64); halo(54.0, 73.0, 22.0, 8.0, GOLD, l * 0.65)
                    clip(if (o) K2 else K3) {
                        halo(31 + 17 * cos(a), 40.0, 33.0, 23.0, TV_LIGHT, l * 0.93); band(-8 + 134 * fract(2 * a / T + 0.05), 41.0, 11.0, 45.0, TV_BAND, 0.52, 0.38)
                    }
                    if (o) { lamp(8.0, 33.0, 1); lamp(90.0, 11.0, 5) } else torch(8.0, 48.0, 2.4, a)
                }
                4 -> {
                    val x = if (o) 71.0 else 75.0; val y = if (o) 19.0 else 15.0
                    halo(x, y, 19.0, 19.0, ICE, 0.06 + 0.5 * pulse(2 * a))
                    if (o) halo(31.0, 25.0, 11.0, 20.0, SUN, 0.25 + 0.33 * pulse(4 * a)) else torch(43.0, 36.0, 3.2, a)
                    for (j in 0 until 6) star(51 + 42 * rnd(j), 10 + 28 * rnd(j + 18), 1.2 + rnd(j) * 1.5, ICE, pulse(3 * a + j * 2).pow(4))
                    val p = 0.14 + 0.74 * pulse(a * 3 + 0.4)
                    halo(62.0, 67.0, 26.0, 17.0, if (o) SUN else ICE, 0.59 * p); halo(57.0, 78.0, 25.0, 8.0, if (o) SUN else ICE, 0.48 * p, -0.23)
                    clip(if (o) K4 else K5) {
                        band(31 + 66 * fract(2 * a / T), 66.0, 5.0, 21.0, if (o) GOLD else ICE, 0.68, -0.32)
                    }
                }
            }
        } }
    }

    private val PAGE_SHADOW = Color(0xFF190D08); private val DECK_WARM = Color(0xFFFF977F)
    private val TV_LIGHT = Color(0xFFFFE175); private val TV_BAND = Color(0xFFFFD9A8)

    // ------------------------------------------------------------------------------------------- stages
    private val ARENA_FLOOR = doubleArrayOf(0.0, 685.0, 77.0, 685.0, 42.0, 748.0, 17.0, 785.0, 145.0, 792.0, 168.0, 735.0, 191.0, 678.0, 389.0, 678.0, 416.0, 762.0, 455.0, 800.0, 540.0, 800.0, 540.0, 831.0, 0.0, 837.0)
    private val ARENA_TORCHES = arrayOf(doubleArrayOf(53.0, 618.0, 13.0), doubleArrayOf(290.0, 628.0, 9.0), doubleArrayOf(536.0, 625.0, 9.0), doubleArrayOf(82.0, 450.0, 7.0), doubleArrayOf(499.0, 326.0, 6.0), doubleArrayOf(228.0, 630.0, 5.0), doubleArrayOf(42.0, 152.0, 5.0))
    private val ROOF = Color(0xFFC7EEFF); private val RIPPLE = Color(0xFFB3E0FF)

    /**
     * reference stage(), Arena: roof apertures, the painted torches, wet-floor reflections and ripples (clipped to the
     * floor), rain. Drawn in the reference stage's plate px (the caller maps them onto the hall picture). The boss-bound
     * glints of the sample (its buckle and headband) are left out: they belong to the sample's figure, not the stage.
     */
    fun DrawScope.arenaStage(pen: Pen, t: Float, weather: Boolean = true) {
        val a = t * T / 8
        pen.d = this; pen.ga = 1.0
        with(pen) {
            for (i in 0 until 6) {
                val x = 370 + 30 * sin(a) + 31 * (i - 2.5); val ang = 0.11 * (2 - i) + 0.1 * sin(a + 0.28 * i)
                halo(x, 24.0, 16.0 + i % 2 * 13, 142.0, ICE, 0.25 + 0.3 * pulse(2 * a + i), ang)
            }
            halo(355 + 34 * sin(a), 2.0, 85.0, 134.0, ROOF, 0.45 + 0.32 * cos(a))
            for (tr in ARENA_TORCHES) torch(tr[0], tr[1], tr[2], a)
            clip(ARENA_FLOOR) {
                reflections(0.0, 687.0, 537.0, 143.0, a, 155, ICE)
                for (x in K6) { halo(x.toDouble(), 751.0, 19.0, 107.0, SUN, 0.09 + 0.31 * pulse(2 * a + x)); reflections(x - 13.0, 692.0, 30.0, 127.0, a, 22, GOLD) }
                for (i in 0 until 34) {
                    val f = fract(t * (2 + i % 4) / 8.0 + rnd(i)); val x = 540 * rnd(i + 27); val y = 695 + 126 * rnd(i + 56)
                    ellipse(x, y, 1 + f * 22, 0.25 + f * 4, 0.0, RIPPLE, 0.73 * (1 - f) * (1 - f), 1.25f)
                }
            }
            halo(286 + 48 * sin(a), 271.0, 57.0, 38.0, SUN, 0.08 + 0.25 * pulse(2 * a))
            if (weather) for (i in 0 until 64) {
                val f = fract((8 + i % 6) * t / 8.0 + rnd(i + 47)); val x = 650 * rnd(i + 226) - f * 101; val y = 65 + 730 * f
                if (x < 531) line(x, y, x - 5, y + 22 + 22 * rnd(i), ICE, 1.18, 0.52 * sin(PI * f))
            }
        }
    }

    private val ORBIT_PATHS = arrayOf(
        doubleArrayOf(46.0, 351.0, 15.0, 259.0, 89.0, 147.0, 285.0, 151.0), doubleArrayOf(417.0, 161.0, 506.0, 178.0, 725.0, 226.0, 692.0, 407.0),
        doubleArrayOf(-12.0, 450.0, 15.0, 440.0, 42.0, 434.0, 65.0, 427.0), doubleArrayOf(662.0, 317.0, 680.0, 317.0, 700.0, 317.0, 717.0, 317.0),
        doubleArrayOf(-8.0, 598.0, 118.0, 610.0, 476.0, 576.0, 729.0, 492.0), doubleArrayOf(4.0, 651.0, 54.0, 720.0, 289.0, 748.0, 715.0, 615.0),
    )
    private val NEBULAE = arrayOf(doubleArrayOf(134.0, 108.0), doubleArrayOf(645.0, 90.0), doubleArrayOf(52.0, 550.0), doubleArrayOf(674.0, 615.0))
    private val NEBULA_BLUE = Color(0xFF5788FB)

    /**
     * reference stage(), Orbit: stars travelling with short trails along the approved constellation arcs, a glint
     * circling each (stationary) node, amber on the picked one ([picked] = recipe index or -1), and the drifting nebula
     * light. The sample boss's own glint is left out (it belongs to the sample's figure).
     */
    fun DrawScope.orbitArcs(pen: Pen, t: Float) {
        val a = t * T / 8
        pen.d = this; pen.ga = 1.0
        with(pen) {
            for (j in ORBIT_PATHS.indices) {
                val p = ORBIT_PATHS[j]
                fun bx(u: Double) = p[0] * (1 - u).pow(3) + 3 * p[2] * u * (1 - u).pow(2) + 3 * p[4] * u * u * (1 - u) + p[6] * u * u * u
                fun by(u: Double) = p[1] * (1 - u).pow(3) + 3 * p[3] * u * (1 - u).pow(2) + 3 * p[5] * u * u * (1 - u) + p[7] * u * u * u
                for (l in 0 until (if (j > 3) 3 else 1)) {
                    val f = fract((if (j < 4) 2 else 1) * t / 8.0 + 0.15 * j + l / 3.0); val dir = if (j % 2 == 0) 1 else -1
                    val u = if (dir == 1) f else 1 - f; val alpha = sat(8 * min(f, 1 - f))
                    for (b in 1..16) { val v = u - dir * b * 0.0065; if (v < 0 || v > 1) continue; halo(bx(v), by(v), if (j > 3) 14.0 else 7.0, 5.0, ICE, alpha * 0.19 * (1 - b / 17.0)) }
                    star(bx(u), by(u), if (j > 3) 8.0 else 6.0, ICE, 0.99 * alpha)
                }
            }
            for (n in NEBULAE) {
                val x = n[0]; val y = n[1]
                halo(x + 25 * cos(a + y), y + 9 * sin(a), 130.0, 38.0, if (x < 300) NEBULA_BLUE else VIOLET, 0.1 + 0.19 * pulse(2 * a + y), -0.49)
            }
            halo(303.0, 504.0, 69.0, 55.0, SUN, 0.075 + 0.24 * pulse(2 * a - 0.82))
        }
    }

    /**
     * The glint circling one stationary node (centre [x], [y] in plate px of the reference, ring radius [r]); amber on
     * the picked node. The scope is in plate px. Rings below the middle turn the other way, as in the recipe.
     */
    fun DrawScope.orbitRing(pen: Pen, t: Float, x: Double, y: Double, r: Double, active: Boolean) {
        val a = t * T / 8
        pen.d = this; pen.ga = 1.0
        with(pen) {
            val q = a * (if (y > 450) -1 else 1) + x
            // Drawn round the scope's origin (the node's centre); x and y only set the phase and the direction.
            for (j in 0 until 18) { val v = q - 0.036 * j; halo((r + 3.9) * cos(v), (r + 3.9) * sin(v), 7.0, 7.0, if (active) SUN else ICE, 0.5 * (1 - j / 18.0)) }
            star((r + 4) * cos(q), (r + 4) * sin(q), 5.0, if (active) GOLD else ICE, 0.94)
        }
    }

    // ------------------------------------------------------------------------------------------- panels
    enum class Panel { SKY, PORTRAIT, SHORTCUT, PET, VILLAGE, GEAR, ITEM, STRIP, FOIL, METER, DAY, LANDSCAPE, FIELD }

    private val SEA = Color(0xFF78FFF5); private val NIGHT_BLUE = Color(0xFF615ED5); private val STAR_VIOLET = Color(0xFF7061F9)
    private val INK = arrayOf(ICE, GOLD, Color(0xFFA8B8FF)); private val WARM = arrayOf(SUN, Color(0xFFFFC053), Color(0xFFD4AFFF))
    private val ARCH_LIGHT = Color(0xFFFEE687); private val ARCH_HALO = Color(0xFFFFD075)

    /** The village lamps per skin, in the painted map's 358 × 449 units. */
    private val LAMPS = arrayOf(
        intArrayOf(61, 181, 51, 219, 111, 213, 247, 270, 260, 314, 202, 330, 159, 342, 281, 355, 214, 123, 320, 198),
        intArrayOf(53, 169, 74, 188, 136, 333, 189, 334, 237, 342, 302, 350, 246, 374, 164, 314, 202, 373, 297, 201),
        intArrayOf(78, 136, 100, 143, 184, 204, 261, 322, 300, 335, 314, 335, 259, 118, 307, 110, 159, 357, 336, 182),
    )

    /**
     * reference panel(): skin [k] (0 Arena, 1 Archipelago, 2 Orbit), the panel's own [w] × [h] in reference units (the
     * caller scales device px to the reference's 709-wide screen). [id] = which of its kind (tile, row, card, bar).
     */
    fun DrawScope.panel(pen: Pen, k: Int, type: Panel, id: Int, t: Float, w: Double, h: Double) {
        val a = t * T / 8; val tt = t.toDouble()
        val ink = INK[k]; val warm = WARM[k]
        pen.d = this; pen.ga = 1.0
        with(pen) {
            when (type) {
                Panel.SKY -> {
                    ga = 0.78
                    when (k) {
                        0 -> {
                            for (i in 0 until 4) halo(w * (0.43 + 0.06 * i + 0.08 * sin(a)), 0.0, 12.0, 105.0, ICE, 0.18 + 0.13 * pulse(a * 2 + i), 0.16 * (1.6 - i))
                            val gx = K7
                            for (j in 0 until 4) glow(a, w * gx[j], h * 0.82, j, 7.0, SUN)
                        }
                        1 -> { halo(w * 0.32, 7.0, 56.0, 31.0, SUN, 0.18 + 0.26 * pulse(a * 2)); reflections(w * 0.17, h * 0.21, w * 0.61, h * 0.75, a, 27, GOLD) }
                        else -> { halo(w * (0.57 + 0.18 * sin(a)), h * 0.41, 135.0, 22.0, NIGHT_BLUE, 0.19 + 0.23 * pulse(2 * a), -0.23); stars(a, 8.0, 6.0, w - 16, h * 0.89, 19) }
                    }
                }
                Panel.PORTRAIT -> { halo(w * (0.15 + 0.28 * pulse(a * 2)), h * 0.19, w * 0.34, h * 0.49, ink, 0.12 + 0.24 * pulse(a * 2)); star(w * 0.69, h * 0.7, 4.7, GOLD, pulse(3 * a).pow(7)) }
                Panel.SHORTCUT -> when (id) {
                    0 -> { halo(w * 0.77, 33.0, 44.0, 32.0, warm, 0.16 + 0.3 * pulse(2 * a)); star(w * 0.64, 52.0, 4.0, GOLD, pulse(3 * a).pow(6)) }
                    1 -> {
                        val xs = K8; val ys = K9
                        for (j in 0 until 4) glow(a, w * xs[j], h * ys[j], j, 11.0)
                        if (k == 2) stars(a, 8.0, 3.0, w - 20, 55.0, 7)
                    }
                    2 -> metal(tt, 37.0, 85.0, w * 0.68, 46.0, 0.71)
                    3 -> { halo(w * 0.7, 38.0, 53.0, 44.0, warm, 0.14 + 0.26 * pulse(a * 2)); star(w * 0.8, h * 0.34, 5.0, WHITE, pulse(a * 3).pow(6)) }
                }
                Panel.PET -> when {
                    id == 0 -> { halo(w * 0.7, 34.0, 39.0, 39.0, warm, 0.31 * pulse(2 * a)); star(w * 0.68, h * 0.39, 4.0, GOLD, pulse(3 * a).pow(7)); if (k == 2) stars(a, 4.0, 3.0, w * 0.5, 86.0, 8) }
                    k == 0 -> { reflections(3.0, h * 0.28, w - 10, h * 0.5, a + id, 21, ICE); glow(a, w * 0.18, 6.0, id, 24.0) }
                    k == 1 -> { halo(w * (0.45 + 0.32 * sin(a + id)), h * 0.58, w * 0.49, 31.0, ARCH_LIGHT, 0.29, -0.25); sakura(tt, 15.0, 0.0, w - 36, 111.0, 6) }
                    else -> { stars(a, 8.0, 0.0, w - 18, 93.0, 13); halo(w * 0.3, 57.0, 96.0, 23.0, VIOLET, 0.33 * pulse(2 * a + id), -0.34) }
                }
                Panel.VILLAGE -> scale((w / 358).toFloat(), (h / 449).toFloat(), Offset.Zero) {
                    pen.d = this
                    val lamps = LAMPS[k]
                    for (j in 0 until lamps.size / 2) glow(a, lamps[2 * j].toDouble(), lamps[2 * j + 1].toDouble(), j, 14.0 + (j % 3) * 3)
                    when (k) {
                        0 -> {
                            halo(243.0, 16.0, 30.0, 30.0, ICE, 0.17 + 0.36 * pulse(2 * a)); falls(tt, a, 201.0, 197.0, 27.0, 42.0, -3.0); falls(tt, a, 38.0, 242.0, 23.0, 55.0, -12.0)
                            reflections(173.0, 390.0, 144.0, 53.0, a, 56, GOLD); halo(245.0, 356.0, 64.0, 43.0, SUN, 0.33 * pulse(3 * a))
                        }
                        1 -> {
                            halo(177.0, 83.0, 34.0, 35.0, ARCH_HALO, 0.22 + 0.46 * pulse(a * 2))
                            reflections(146.0, 103.0, 49.0, 61.0, a, 31, GOLD); falls(tt, a, 89.0, 243.0, 15.0, 43.0, 5.0); falls(tt, a, 164.0, 229.0, 14.0, 24.0, -5.0)
                            sakura(tt, 6.0, 23.0, 166.0, 107.0, 14); sakura(tt, 288.0, 119.0, 70.0, 89.0, 7); reflections(165.0, 360.0, 87.0, 82.0, a, 16, GOLD)
                        }
                        else -> {
                            stars(a, 12.0, 2.0, 323.0, 57.0, 22); falls(tt, a, 47.0, 340.0, 36.0, 47.0, -22.0); falls(tt, a, 235.0, 192.0, 15.0, 19.0, -6.0)
                            reflections(19.0, 386.0, 87.0, 57.0, a, 39, ICE); reflections(160.0, 239.0, 59.0, 32.0, a, 22, ICE)
                            halo(246.0, 30.0, 110.0, 24.0, VIOLET, 0.22 + 0.2 * sin(a), -0.13)
                        }
                    }
                }
                Panel.GEAR -> scale((w / 358).toFloat(), (h / 294).toFloat(), Offset.Zero) {
                    pen.d = this
                    when (k) {
                        0 -> { torch(316.0, 40.0, 6.0, a); halo(30.0, 99.0, 36.0, 145.0, ICE, 0.24 + 0.12 * sin(2 * a), 0.26); star(28.0, 114.0, 6.0, ICE, pulse(2 * a).pow(6)) }
                        1 -> { glow(a, 60.0, 70.0, 1, 33.0, SUN); glow(a, 12.0, 98.0, 2, 20.0); sakura(tt, 222.0, 0.0, 131.0, 109.0, 14); halo(324.0, 107.0, 36.0, 33.0, GOLD, 0.46 * pulse(a * 2)); reflections(308.0, 119.0, 34.0, 49.0, a, 27, GOLD) }
                        else -> { stars(a, 4.0, 8.0, 105.0, 104.0, 14); stars(a, 261.0, 7.0, 91.0, 157.0, 12); halo(43.0, 60.0, 78.0, 15.0, ICE, 0.43 * pulse(2 * a), -0.56) }
                    }
                    val glints = if (k == 2) K10 else K11
                    for (g in 0 until 3) star(glints[3 * g].toDouble(), glints[3 * g + 1].toDouble(), 6.6, GOLD, pulse(a * 2 + glints[3 * g + 2] * 1.45).pow(7))
                }
                Panel.ITEM -> metal(tt, 9.0, h * 0.44, w * 0.88, h * 0.62, 0.16 * id)
                Panel.STRIP -> {
                    if (id == 0 && k == 0) { for (j in 0 until 3) halo(w - 50 - 12 * j, 10.0 + j * 5, 16.0, 36.0, ICE, 0.24 + 0.42 * pulse(a * 4 + j), 0.4) }
                    else if (id == 0 && k == 1) { reflections(w * 0.56, 50.0, 136.0, 35.0, a, 23, SEA); halo(234.0, 20.0, 47.0, 19.0, SUN, 0.51 * pulse(a * 3)) }
                    else if (id == 0) { halo(w * 0.89, 36.0, 39.0, 36.0, SUN, 0.32 + 0.33 * cos(3 * a)); stars(a, 200.0, 2.0, 132.0, 62.0, 8) }
                    when (id) {
                        1 -> { glow(a, 267.0, 37.0, 2, 21.0); glow(a, 309.0, 28.0, 5, 21.0); reflections(168.0, 59.0, 124.0, 23.0, a, 18, ICE) }
                        2 -> snow(177.0, 0.0, 161.0, h, a, 29)
                        3 -> { halo(249.0, 37.0, 68.0, 31.0, SUN, 0.36 * pulse(3 * a)); star(306.0, 34.0, 5.5, GOLD, pulse(a * 3).pow(6)) }
                        4 -> { halo(302.0, 17.0, 31.0, 34.0, ICE, 0.17 + 0.24 * pulse(2 * a)); glow(a, 254.0, 63.0, 0, 9.0); glow(a, 282.0, 55.0, 2, 8.0) }
                    }
                }
                Panel.FOIL -> {
                    val u = fract(tt / 7 + 0.22 * id)
                    if (u < 0.5) band((u * 3 - 0.25) * w, h * 0.51, w * 0.19, h, ink, 0.27 * sin(T * u), 0.36)
                    val phi = fract(tt / 6 + 0.19 * id) * 4
                    val bx = if (phi < 1) phi else if (phi < 2) 1.0 else if (phi < 3) 3 - phi else 0.0
                    val by = if (phi < 1) 0.0 else if (phi < 2) phi - 1 else if (phi < 3) 1.0 else 4 - phi
                    star(3 + bx * (w - 6), 3 + by * (h - 6), min(w / 9, 6.0), GOLD, 0.86)
                }
                Panel.METER -> { val f = fract(tt / 4 - id * 0.106); if (f < 0.56) band(w * f / 0.56, h * 0.46, min(w / 4, 18.0), h * 1.6, WHITE, 0.92 * sin(PI * f / 0.56), 0.04) }
                Panel.DAY -> halo(w / 2, 1.0, w * 0.79, 10.0, WHITE, 0.98 * pulse(a * 2 - id * 0.76).pow(6))
                Panel.LANDSCAPE -> when (id) {
                    0 -> { halo(185 + 31 * sin(a), 14.0, 34.0, 85.0, ICE, 0.48 + 0.14 * cos(a), 0.3); glow(a, 117.0, 31.0, 1, 9.0); glow(a, 242.0, 32.0, 2, 9.0) }
                    1 -> { reflections(67.0, 7.0, w - 98, h - 16, a, 57, SEA); reflections(93.0, 1.0, 58.0, h - 5, a, 22, GOLD) }
                    else -> { halo(195 + 45 * sin(a), 34.0, 102.0, 19.0, STAR_VIOLET, 0.44, -0.31); stars(a, 85.0, 7.0, 210.0, 47.0, 19) }
                }
                Panel.FIELD -> scale((w / 390).toFloat(), (h / 663).toFloat(), Offset.Zero) {
                    pen.d = this
                    when (k) {
                        0 -> {
                            halo(237.0, 22.0, 38.0, 30.0, ICE, 0.08 + 0.29 * pulse(a * 2))
                            val xs = K12
                            for (i in 0 until 4) { glow(a, xs[i].toDouble(), 178.0, i, 24.0); reflections(xs[i] - 22.0, 222.0, 45.0, 177.0, a + 2 * i, 34, GOLD) }
                            for (i in 0 until 4) halo(91.0 + i * 73 + 12 * sin(a + i), 108.0, 17.0, 93.0, GOLD, 0.11 + 0.23 * pulse(a * 2 + i), 0.23 - i * 0.15)
                            reflections(19.0, 251.0, 350.0, 253.0, a, 82, ICE)
                        }
                        1 -> {
                            halo(113.0, 119.0, 54.0, 49.0, GOLD, 0.2 + 0.39 * pulse(a * 2)); reflections(76.0, 141.0, 71.0, 42.0, a, 28, GOLD)
                            falls(tt, a, 239.0, 154.0, 31.0, 57.0, -12.0); falls(tt, a, 268.0, 151.0, 17.0, 53.0, -9.0); reflections(129.0, 207.0, 166.0, 21.0, a, 42, SEA)
                            sakura(tt, 249.0, 20.0, 132.0, 152.0, 18); glow(a, 311.0, 123.0, 1, 17.0); glow(a, 266.0, 129.0, 2, 20.0)
                            halo(165 + 104 * sin(a), 326.0, 140.0, 38.0, GOLD, 0.18, -0.34)
                        }
                        else -> {
                            stars(a, 5.0, 18.0, 369.0, 174.0, 42); halo(180 + 57 * sin(a), 90.0, 237.0, 33.0, VIOLET, 0.27 + 0.17 * pulse(a), -0.56)
                            halo(46.0, 195.0, 47.0, 43.0, ICE, 0.38 + 0.34 * cos(a * 3)); halo(368.0, 195.0, 46.0, 43.0, ICE, 0.38 + 0.34 * sin(a * 3))
                            falls(tt, a, 119.0, 156.0, 10.0, 34.0, 1.0); falls(tt, a, 256.0, 165.0, 11.0, 26.0, 0.0)
                            halo(180 + 131 * cos(a), 324.0, 135.0, 39.0, VIOLET, 0.21, -0.37)
                        }
                    }
                }
            }
        }
    }

    /** Recipe index of a moment (0 car, 1 manga, 2 deck, 3 tv, 4 bedtime), or -1 when VI.2 has no picture for it (Kobo). */
    fun index(m: com.hobbies.tracker.data.Moment): Int = when (m) {
        com.hobbies.tracker.data.Moment.CAR -> 0; com.hobbies.tracker.data.Moment.QUICK -> 1; com.hobbies.tracker.data.Moment.DECK -> 2
        com.hobbies.tracker.data.Moment.BIG_SCREEN -> 3; com.hobbies.tracker.data.Moment.BEDTIME -> 4; else -> -1
    }

    @Suppress("unused") private val keepBlend = BlendMode.Screen
}

/**
 * D940: a small draw-time cache keyed by a colour, searched without allocating (the recipes use a handful of fixed
 * colours, so a short list beats a HashMap that boxes its key on every lookup). Main thread only, like the drawing.
 */
internal class ColorCache<T : Any>(private val make: (Color) -> T) {
    private var keys = LongArray(8)
    private var vals = arrayOfNulls<Any>(8)
    private var n = 0

    @Suppress("UNCHECKED_CAST")
    operator fun get(c: Color): T {
        val k = c.value.toLong()
        for (i in 0 until n) if (keys[i] == k) return vals[i] as T
        if (n == keys.size) { keys = keys.copyOf(n * 2); vals = vals.copyOf(n * 2) }
        val v = make(c); keys[n] = k; vals[n] = v; n++
        return v
    }
}

/** D940: the same for a Float key (stroke widths). */
internal class FloatCache<T : Any>(private val make: (Float) -> T) {
    private var keys = FloatArray(4)
    private var vals = arrayOfNulls<Any>(4)
    private var n = 0

    @Suppress("UNCHECKED_CAST")
    operator fun get(f: Float): T {
        for (i in 0 until n) if (keys[i].toRawBits() == f.toRawBits()) return vals[i] as T
        if (n == keys.size) { keys = keys.copyOf(n * 2); vals = vals.copyOf(n * 2) }
        val v = make(f); keys[n] = f; vals[n] = v; n++
        return v
    }
}
