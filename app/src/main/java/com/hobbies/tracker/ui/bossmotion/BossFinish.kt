package com.hobbies.tracker.ui.bossmotion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Boss Motion 03 (D882): the contact burst and the four reusable endings, ported from the kit's effects.js with the
 * same seeds, release order and timing. Everything is in reference units (the 768 x 960 frame); [FxCanvas] draws it.
 * The endings read only the captured transparent actor (its silhouette), so they work for any correctly isolated
 * actor, with or without a rig. Pixel work runs on a grid of [Dissolve.gw] x [Dissolve.gh] = the frame times the
 * visible scale, so its cost is bounded by what the screen shows.
 */
interface FxCanvas {
    fun save()
    fun restore()
    /** "lighter" (additive) compositing on/off until the next [restore]. */
    fun additive(on: Boolean)
    /** The soft radial sprite of colour [col] stretched over (x, y, w, h). */
    fun sprite(col: Int, x: Double, y: Double, w: Double, h: Double, a: Double)
    fun polygon(xs: DoubleArray, ys: DoubleArray, col: Int, a: Double)
    fun stroke(xs: DoubleArray, ys: DoubleArray, col: Int, width: Double, a: Double)
    fun rect(x: Double, y: Double, w: Double, h: Double, col: Int, a: Double)
    fun disc(x: Double, y: Double, r: Double, col: Int, a: Double)
    /** A straight-ARGB grid image covering the whole reference frame. */
    fun image(px: IntArray, gw: Int, gh: Int, a: Double)
    /** A shard picture drawn with the affine (a, b, c, d) at (tx, ty), its top-left at (ox, oy) in its own space. */
    fun shard(s: Shard, tx: Double, ty: Double, a: Double, b: Double, c: Double, d: Double, ox: Double, oy: Double, alpha: Double)
}

/** A triangular face of the crystal ending (pixels in reference units, straight ARGB). */
class Shard(val w: Int, val h: Int, val px: IntArray) { @Volatile var handle: Any? = null }

object Fx {
    const val W = 768.0
    const val H = 960.0
    const val T = 2 * PI
    fun sat(x: Double) = max(0.0, min(1.0, x))
    fun sm(x0: Double): Double { val x = sat(x0); return x * x * (3 - 2 * x) }
    fun ease(x: Double) = 1 - (1 - sat(x)).pow(3)
    fun col(hex: String): Int = (0xff000000L or hex.removePrefix("#").toLong(16)).toInt()

    /** The kit's xorshift32 generator: the same sequence as effects.js for the same seed. */
    class Rand(seed: Int) {
        private var s = seed
        fun next(): Double { s = s xor (s shl 13); s = s xor (s ushr 17); s = s xor (s shl 5); return (s.toLong() and 0xffffffffL) / 4294967296.0 }
    }

    private val lut: FloatArray by lazy { val r = Rand(479); FloatArray(65536) { r.next().toFloat() } }

    fun noise(x: Double, y: Double): Double {
        var a = floor(x).toInt(); var b = floor(y).toInt()
        val u = sm(x - a); val v = sm(y - b)
        a = a and 255; b = b and 255
        val c = (a + 1) and 255; val d = (b + 1) and 255
        val l = lut
        return (l[b * 256 + a] * (1 - u) + l[b * 256 + c] * u) * (1 - v) + (l[d * 256 + a] * (1 - u) + l[d * 256 + c] * u) * v
    }

    // --- the kit's drawing helpers, with its guards ---
    fun soft(g: FxCanvas, x: Double, y: Double, w: Double, h: Double, col: Int, a: Double = 1.0) {
        if (w <= 0 || h <= 0 || a < .002) return
        g.sprite(col, x - w, y - h, w * 2, h * 2, sat(a))
    }
    fun line(g: FxCanvas, x: Double, y: Double, u: Double, v: Double, col: Int, w: Double, a: Double = 1.0) {
        if (a < .006) return
        g.stroke(doubleArrayOf(x, u), doubleArrayOf(y, v), col, w, sat(a))
    }
    /** Canvas ellipse(): parametric angles, rotated by [rot], from [start] over [len]. */
    fun ring(g: FxCanvas, x: Double, y: Double, rx: Double, ry: Double, c: Int, l: Double, a: Double, rot: Double = 0.0, start: Double = 0.0, len: Double = T) {
        if (rx <= 0 || ry <= 0 || a < .002) return
        val n = max(8, min(96, (len / T * 96).toInt() + 2))
        val xs = DoubleArray(n + 1); val ys = DoubleArray(n + 1)
        val cr = cos(rot); val sr = sin(rot)
        for (i in 0..n) {
            val th = start + len * i / n
            val px = rx * cos(th); val py = ry * sin(th)
            xs[i] = x + px * cr - py * sr; ys[i] = y + px * sr + py * cr
        }
        g.stroke(xs, ys, c, l, sat(a))
    }
    fun glint(g: FxCanvas, x: Double, y: Double, r: Double, col: Int, a: Double) {
        soft(g, x, y, r * 1.35, r * 1.4, col, a * .6)
        g.polygon(
            doubleArrayOf(x - r, x - r * .1, x, x + r * .1, x + r, x + r * .1, x, x - r * .1),
            doubleArrayOf(y, y - r * .1, y - r * .8, y - r * .1, y, y + r * .1, y + r * .8, y + r * .1), STAR, sat(a),
        )
    }
    fun streak(g: FxCanvas, x: Double, y: Double, angle: Double, l: Double, w: Double, c: Int, a: Double) {
        if (a < .01) return
        val u = cos(angle); val v = sin(angle)
        g.polygon(
            doubleArrayOf(x, x - l * u * .25 - v * w, x - u * l, x - u * l * .25 + v * w),
            doubleArrayOf(y, y - l * v * .25 + u * w, y - v * l, y - v * l * .25 - u * w), c, sat(a),
        )
    }
    private val STAR = col("#fffcf4")

    /** The contact burst at (x, y), [frame] whole frames after contact (0.375 s blue-white light, 0.640 s gold heavy). */
    fun hit(g: FxCanvas, x: Double, y: Double, frame: Int, heavy: Boolean) {
        val t = frame / 24.0; val life = if (heavy) .64 else .375
        if (t < 0 || t >= life) return
        val q = t / life; val rng = Rand(713); val p = if (heavy) 1.0 else .59
        val b = col(if (heavy) "#ff7b32" else "#60dfff"); val light = col(if (heavy) "#ffcc65" else "#aaeaff")
        val power = 1 - sm(t / (if (heavy) .24 else .134)); val radius = (if (heavy) 278 else 145) * ease(q * 1.34)
        g.save(); g.additive(true)
        soft(g, x, y, 215 * p, 179 * p, b, power * .76); soft(g, x, y, 92 * p, 96 * p, col("#ffecbc"), power * .96)
        soft(g, x, y, 350 * p, 9 * p, light, power * .83)
        soft(g, x, 839.0, 297 * p, 32 * p, b, power * .5)
        for (f in 0 until (if (heavy) 3 else 2)) {
            val r = (.89 + f * .08) * radius + 16
            for (i in 0 until 4) {
                val alpha = (1 - sm(q * 1.48)) * (if (f == 1) .79 else .34)
                ring(g, x, y, r, r * .86, b, 7 * p, .24 * alpha, -.32, i * 1.57 + .05, q * .54 + 1)
                ring(g, x, y, r, r * .86, light, (3.4 - 3 * q) * p, alpha, -.32, i * 1.57 + .1, 1.08 + q * .5)
            }
        }
        val warm = col("#fffbd8")
        for (i in 0 until (if (heavy) 89 else 33)) {
            val ang = T * rng.next(); val v = .28 + rng.next() * .86; val u = sat(q * (1 + .88 * rng.next())); val dx = cos(ang); val dy = sin(ang)
            val dist = (8 + ease(u) * v * 312) * p; val px = x + dx * dist; val py = y + dy * dist * .88 + p * 136 * q * q
            val a = (1 - u * u) * (.65 + .35 * rng.next()); val size = .74 + 1.6 * rng.next()
            streak(g, px, py, ang, (5 + 49 * (1 - u).pow(1.5)) * v * p, size, b, a)
            streak(g, px, py, ang, (5 + 39 * (1 - u).pow(1.7)) * v * p, size * .54, warm, a)
            if (i % 4 == 0) soft(g, px, py, 10.0, 10.0, b, a * .8)
        }
        val white = col("#fff7dd")
        for (j in 0 until 12) {
            val ang = T * j / 12 + .48; val l = p * (38 + rng.next() * 148); val w = p * (3 + rng.next() * 5)
            streak(g, x, y, ang, l, w, white, power * power)
        }
        if (heavy) {
            val u = sat((q - .11) / .78)
            ring(g, 380.0, 835.0, 399 * ease(u), 41 * ease(u), col("#ffb873"), 3.3, (1 - u) * .74)
            soft(g, 380.0, 838.0, 370.0, 60.0, col("#ff7425"), .25 * power)
        }
        g.restore()
    }
}

/**
 * One ending of one captured actor. [snapshot] = the transparent actor (straight ARGB) on a [gw] x [gh] grid covering
 * the reference frame (scale [r] = gw / 768). [frame] draws the ending [t] seconds after capture; the last frame is clear.
 */
class Dissolve(snapshot: IntArray, val gw: Int, val gh: Int, val type: Int, seed0: Int = 7) {
    private val r = gw / Fx.W
    private val n = gw * gh
    private val src = snapshot.copyOf()
    val out = IntArray(n)
    private val rng = Fx.Rand(seed0 * 397 + 88)
    private val ids: IntArray
    private val wnn = FloatArray(n)
    private class Dust(val x: Double, val y: Double, val at: Double, val p: Double, val b: Double, val c: Double, val e: Double, val l: Double, val m: Double, val theta: Double, val r: Double)
    private val dust = ArrayList<Dust>()
    private class Piece(val cx: Double, val cy: Double, val x: Double, val y: Double, val pic: Shard, val start: Double, val vx: Double, val vy: Double, val t0: Double, val z: Double, val ground: Double, val a: Double, val b: Double, val c: Double, val shine: Double)
    private val shards = ArrayList<Piece>()
    private var left = Fx.W; private var right = 0.0; private var top = Fx.H; private var bottom = 0.0
    val cx: Double; val cy: Double
    private val span: Double; private val edge: Double
    private val rad: FloatArray; private val theta: FloatArray
    val duration = Spec.ENDING_SECONDS[type]

    private fun rx(i: Int) = (i % gw) / r
    private fun ry(i: Int) = (i / gw) / r
    private fun a(i: Int) = src[i] ushr 24

    init {
        require(type in 0..3 && snapshot.size == n)
        val list = IntArray(n); var cnt = 0
        var sx = 0.0; var sy = 0.0; var weight = 0
        for (i in 0 until n) if (a(i) > 16) {
            list[cnt++] = i
            if (a(i) < 120) continue
            val x = rx(i); val y = ry(i)
            left = min(left, x); right = max(right, x); top = min(top, y); bottom = max(bottom, y)
            sx += x; sy += y; weight++
        }
        ids = list.copyOf(cnt)
        cx = if (weight > 0) sx / weight else 384.0; cy = if (weight > 0) sy / weight else 440.0
        span = max(1.0, bottom - top); edge = max(1.0, right - left)
        for (i in ids) {
            val x = rx(i); val y = ry(i); val f = (y - top) / span; val u = (x - left) / edge
            val b = .54 * Fx.noise(x / 58, y / 58) + .27 * Fx.noise(x / 19, y / 19) + .13 * Fx.noise(x / 6, y / 6) + .06 * Fx.noise(x / 2, y / 2)
            when (type) {
                0 -> wnn[i] = (.08 + 3.26 * Fx.sat(f * .92 + .105 * (1 - u) + (b - .5) * .37)).toFloat()
                1 -> wnn[i] = (.12 + 1.54 * Fx.sat(hypot((x - cx) / edge, (y - cy) / span) * 1.57 + (b - .5) * .36)).toFloat()
                3 -> wnn[i] = hypot(x - cx, y - cy).toFloat()
            }
        }
        val total = intArrayOf(12800, 9400, 920, 1700)[type]
        var i = 0
        while (i < total && ids.isNotEmpty()) {
            val j = ids[(rng.next() * ids.size).toInt()]; val x = rx(j); val y = ry(j); val dx = x - cx; val dy = y - cy
            val p = rng.next(); val b = rng.next(); val c = rng.next(); val e = rng.next(); val l = rng.next(); val m = rng.next()
            dust += Dust(x, y, wnn[j].toDouble(), p, b, c, e, l, m, atan2(dy, dx), hypot(dx, dy))
            i++
        }
        if (type == 2) fracture()
        if (type == 3) {
            rad = FloatArray(n); theta = FloatArray(n)
            for (k in 0 until n) { val x = rx(k) - cx; val y = ry(k) - cy; rad[k] = hypot(x, y).toFloat(); theta[k] = atan2(y, x).toFloat() }
        } else { rad = FloatArray(0); theta = FloatArray(0) }
    }

    private fun srcAt(x: Double, y: Double): Int {
        val gx = min(gw - 1, (x * r).toInt()); val gy = min(gh - 1, (y * r).toInt())
        return gy * gw + gx
    }

    private fun fracture() {
        val cols = 13; val rows = 16
        val grid = Array(rows + 1) { j -> Array(cols + 1) { DoubleArray(2) } }
        for (j in 0..rows) for (i in 0..cols) {
            val px = (i + (if (i != 0 && i < cols) (rng.next() - .5) * .81 else 0.0)) * Fx.W / cols
            val py = (j + (if (j != 0 && j < rows) (rng.next() - .5) * .81 else 0.0)) * Fx.H / rows
            grid[j][i][0] = px; grid[j][i][1] = py
        }
        for (j in 0 until rows) for (i in 0 until cols) {
            val aP = grid[j][i]; val bP = grid[j][i + 1]; val cP = grid[j + 1][i + 1]; val dP = grid[j + 1][i]
            if (rng.next() < .5) { piece(aP, bP, cP); piece(aP, cP, dP) } else { piece(aP, bP, dP); piece(bP, cP, dP) }
        }
        shards.sortBy { it.z }
    }

    private fun piece(A: DoubleArray, B: DoubleArray, C: DoubleArray) {
        val cx0 = (A[0] + B[0] + C[0]) / 3; val cy0 = (A[1] + B[1] + C[1]) / 3
        val m = floor(minOf(A[0], B[0], C[0])).toInt(); val nn = floor(minOf(A[1], B[1], C[1])).toInt()
        val w = Math.ceil(maxOf(A[0], B[0], C[0])).toInt() - m; val h = Math.ceil(maxOf(A[1], B[1], C[1])).toInt() - nn
        val dx = B[0] - A[0]; val dy = B[1] - A[1]; val ex = C[0] - A[0]; val ey = C[1] - A[1]; val det = dx * ey - dy * ex
        var ct = 0
        val px = IntArray(max(1, w * h))
        val shine = rng.next()
        for (j in 0 until h) for (i in 0 until w) {
            val x = i + m + .5; val y = j + nn + .5
            if (x >= Fx.W || y >= Fx.H) continue
            val k = srcAt(x, y)
            val sa = src[k] ushr 24
            if (sa == 0) continue
            val tx = x - A[0]; val ty = y - A[1]; val u = (tx * ey - ty * ex) / det; val v = (ty * dx - tx * dy) / det; val dist = minOf(u, v, 1 - u - v)
            if (dist < 0) continue
            val s = src[k]
            val lum = ((s shr 16) and 255) * .26 + ((s shr 8) and 255) * .67 + (s and 255) * .07
            val rim = exp(-max(0.0, dist) * 51); val shade = .4 + .53 * shine + .5 * u + (if (v > u) .19 else 0.0)
            px[j * w + i] = argb(sa.toDouble(), lum * shade * .68 + 35 + rim * 158, lum * shade * .54 + 17 + rim * 225, lum * shade + 93 + rim * 241)
            ct++
        }
        if (ct == 0) return
        val dx0 = cx0 - cx; val dy0 = cy0 - cy; val angle = atan2(dy0, dx0)
        val start = .69 + min(.9, hypot(dx0, dy0) / 510) + .19 * rng.next(); val speed = 115 + 155 * rng.next()
        val vy = sin(angle) * speed - 105 - 165 * rng.next(); val vx = cos(angle) * speed * (.67 + .48 * rng.next())
        val z = 160 * (rng.next() - .48); val ground = 810 + 53 * rng.next()
        val t0 = (-vy + sqrt(max(0.0, vy * vy + 2 * 1000 * max(0.0, ground - cy0)))) / 1000
        val a = 8 * (rng.next() - .5); val b = 10 * (rng.next() - .5); val c = 15 * (rng.next() - .5)
        shards += Piece(cx0, cy0, (m - cx0), (nn - cy0), Shard(w, h, px), start, vx, vy, t0, z, ground, a, b, c, shine)
    }

    private fun erode(g: FxCanvas, t: Double) {
        val ash = type == 0
        for (i in ids) {
            val d = wnn[i] - t
            if (d < -.021) { out[i] = out[i] and 0x00ffffff; continue }
            val coal = if (ash) Fx.sat((.38 - d) * 5.5) else 0.0; val hot = Fx.sat(1 - abs(d - .037) / .095)
            val l = if (ash) 1 - .87 * coal else 1 + .16 * Fx.sat(1 - d / .27)
            val s = src[i]
            out[i] = argb(
                (s ushr 24) * Fx.sat((d + .021) / .041),
                ((s shr 16) and 255) * l + hot * (if (ash) 302.0 else 112.0),
                ((s shr 8) and 255) * l + hot * (if (ash) 84 + 76 * hot else 221.0),
                (s and 255) * l + hot * (if (ash) 11 + 30 * hot else 332.0),
            )
        }
        g.image(out, gw, gh, 1.0)
    }

    private val C_SMOKE = Fx.col("#171623")
    private val C_DUST = intArrayOf(Fx.col("#181623"), Fx.col("#524951"), Fx.col("#958781"), Fx.col("#dccbbc"))

    private fun ash(g: FxCanvas, t: Double) {
        val front = top + (t - .11) * span / 3.27
        erode(g, t); g.save()
        var i = 0
        while (i < dust.size) {
            val d = dust[i]; val u = (t - d.at) / 1.07
            if (u >= 0 && u < 1) { val w = 30 + 87 * u; Fx.soft(g, d.x + u * 100, d.y - 132 * u, w, w, C_SMOKE, sin(PI * u) * .52) }
            i += 43
        }
        for (d in dust) {
            val u = (t - d.at) / (.47 + .74 * d.p); if (u < 0 || u >= 1) continue
            val phi = 7 * u + 15 * d.e; val x = d.x + u * (8 + 168 * d.b) + sin(phi) * u * 24; val y = d.y - (32 + 205 * d.c) * u + 15 * u * cos(6 * d.l + u * 11)
            val rr = (1.1 + 3.55 * d.l) * (1 - u * .68); val v = .19 + .81 * abs(sin(phi))
            g.rect(x, y, rr * v, rr * .84, if (d.m < .39) C_DUST[0] else if (d.m < .71) C_DUST[1] else if (d.m < .88) C_DUST[2] else C_DUST[3], Fx.sat((1 - u * u) * .97))
        }
        g.additive(true)
        if (t < 3.36) Fx.soft(g, cx, front, edge * .6, 82.0, Fx.col("#e3470d"), .56 * Fx.sm(t / .25) * Fx.sm((3.36 - t) / .33))
        i = 0
        val ember = Fx.col("#ff440d"); val spark = Fx.col("#ffbc5f")
        while (i < dust.size) {
            val d = dust[i]; val u = (t - d.at + .044) / (.42 + .75 * d.b)
            if (u >= 0 && u < 1) {
                val x = d.x + u * (96 * d.b + 85 * d.p) + 24 * u * sin(7 * u + 18 * d.e); val y = d.y - 255 * u * d.c - 35 * u
                val glow = (1 - u) * (.63 + .37 * sin(15 * u + 28 * d.l)); val rr = 1 + 2 * d.l
                Fx.soft(g, x, y, rr * 4, rr * 3, ember, glow * .94)
                Fx.line(g, x, y, x - 3 * d.c, y + 3 * d.b, spark, rr * .74, glow)
            }
            i += 6
        }
        Fx.soft(g, 384.0, 835.0, 278.0, 34.0, Fx.col("#eb4a06"), Fx.sm((t - 2.25) / 1.2) * Fx.sm((4.41 - t) / 1.1) * .52); g.restore()
    }

    private fun stars(g: FxCanvas, t: Double) {
        erode(g, t); g.save(); g.additive(true)
        val rr = max(0.0, (t - .09) * 255); val s = Fx.sm(t / .33) * Fx.sm((1.94 - t) / .86)
        Fx.soft(g, cx, cy, 177.0, 177.0, Fx.col("#17d3ff"), s * .9)
        Fx.ring(g, cx, cy, rr, rr * .98, Fx.col("#96edff"), 2.0, s * .54)
        Fx.ring(g, cx, cy, rr + 7, rr + 5, Fx.col("#2699ff"), 8.0, s * .22)
        val gold = Fx.col("#ffcb78"); val mint = Fx.col("#a2fff5"); val blue = Fx.col("#49beff")
        for ((i, d) in dust.withIndex()) {
            val u = (t - d.at) / (.64 + 1.21 * d.l); if (u < 0 || u >= 1) continue
            val ang = d.theta + .83 * (d.p - .5) + .37 * u; val step = (24 + 302 * d.b) * Fx.ease(u * .85)
            val x = d.x + cos(ang) * step + u * 27 * sin(u * 8 + d.m * 7); val y = d.y + sin(ang) * step - 162 * u * u + u * 34 * cos(u * 6 + d.p * 6)
            val op = (1 - u * u) * (.68 + .32 * cos(u * 18 + Fx.T * d.p)); val sz = .7 + d.e * 2.35; val ink = if (d.c > .85) gold else if (d.c > .56) mint else blue
            if (i % 3 == 0) Fx.soft(g, x, y, sz * 3.1, sz * 3.1, ink, op * .72)
            if (i % 107 == 0) Fx.glint(g, x, y, sz * 6, ink, op)
            if (u < .48 && i % 3 == 1) Fx.streak(g, x, y, ang, sz * (1 - u * 2) * 6, sz * .55, ink, op * .66)
            g.rect(x - sz * .5, y - sz * .5, sz, sz, ink, Fx.sat(op))
        }
        Fx.soft(g, cx, 828.0, 306.0, 39.0, Fx.col("#0789fc"), Fx.sm(t) * Fx.sm((3 - t) / 1.5) * .48); g.restore()
    }

    private fun crystal(g: FxCanvas, t: Double) {
        val cover = Fx.sm((t - .05) / .55)
        if (cover < 1) g.image(src, gw, gh, 1 - cover)
        val violet = Fx.col("#c7a6ff")
        for (s in shards) {
            val u = max(0.0, t - s.start); val impact = u - s.t0; val fade = Fx.sm((3.74 - t) / .6) * Fx.sm((.57 - impact) / .48) * cover
            if (fade <= .001) continue
            val x = s.cx + s.vx * (if (u > 0) (min(u, s.t0) + max(0.0, impact) * .36) else 0.0)
            var y = s.cy + s.vy * u + 500 * u * u
            if (impact >= 0) y = s.ground - max(0.0, (s.vy + s.t0 * 1000) * .24 * impact - 485 * impact * impact)
            val z = s.z * u; val scale = 810 / (810 - z); val v = scale * (1 - .82 * Fx.sm((impact - .03) / .49))
            val ax = s.a * u; val ay = s.b * u; val az = s.c * u
            val ca = cos(ax); val sa = sin(ax); val cb = cos(ay); val sb = sin(ay); val cc = cos(az); val sc = sin(az)
            g.shard(s.pic, cx + (x - cx) * scale, y, v * cb * cc, v * cb * sc, v * (cc * sa * sb - sc * ca), v * (sc * sa * sb + cc * ca), s.x, s.y, fade)
            if (s.shine > .86 && u < .51) { g.save(); g.additive(true); Fx.glint(g, x, y, 18.0, violet, fade * Fx.sm(t / .43) * Fx.sm((.51 - u) / .48)); g.restore() }
        }
        g.save(); g.additive(true)
        val flash = Fx.sm(t / .54) * Fx.sm((1.28 - t) / .64)
        Fx.soft(g, cx, cy, 190.0, 202.0, Fx.col("#9b69ff"), flash * .88); Fx.soft(g, cx, cy, 313.0, 8.0, Fx.col("#efdfff"), flash * .87)
        val pale = Fx.col("#e1ddff"); val sky = Fx.col("#8cbcff")
        for (d in dust) {
            val u = (t - .69 - d.r / 510 - .26 * d.m) / 1.31; if (u < 0 || u >= 1) continue
            val x = d.x + cos(d.theta) * 247 * d.p * u; val y = d.y + (sin(d.theta) * 245 - 240 * d.b) * u + 496 * u * u
            if (y > 858) continue
            Fx.streak(g, x, y, d.theta + 9 * u + 3 * d.m, 3 + 14 * d.c, 1.9 * d.l + .5, if (d.p > .45) pale else sky, 1 - u)
        }
        Fx.soft(g, 384.0, 835.0, 375.0, 49.0, Fx.col("#875afb"), .72 * Fx.sm((t - .9) / .65) * Fx.sm((3.6 - t) / 1.4)); g.restore()
    }

    private fun eclipse(g: FxCanvas, t: Double) {
        val f = Fx.sm((t - .12) / 2.78); val scale = 1 - f; val bh = (9 + 76 * Fx.sm(t / .93)) * Fx.sm((3.29 - t) / .77); val weight = Fx.sm(t / .6) * Fx.sm((3.36 - t) / .86)
        if (scale > .002) {
            java.util.Arrays.fill(out, 0)
            val rmax = scale * 680; val swirl = 8.9 * f.pow(.85)
            val y0 = max(0, floor((cy - rmax) * r).toInt()); val y1 = min(gh, Math.ceil((cy + rmax) * r).toInt())
            val x0 = max(0, floor((cx - rmax) * r).toInt()); val x1 = min(gw, Math.ceil((cx + rmax) * r).toInt())
            val tint = 1 - .6 * weight
            for (gy in y0 until y1) for (gx in x0 until x1) {
                val i = gy * gw + gx; val rr = rad[i] / scale; if (rr > 667) continue
                val ang = theta[i] - swirl * (1.11 - .00168 * rr) - weight * .16 * sin(.044 * rr + t * 3)
                val u = cx + cos(ang) * rr; val v = cy + sin(ang) * rr
                if (u < 0 || u >= Fx.W - 1 || v < 0 || v >= Fx.H - 1) continue
                val s = src[srcAt(u, v)]; if ((s ushr 24) == 0) continue
                val rim = weight * max(0.0, 1 - abs(rad[i] - bh) / 44)
                out[i] = argb((s ushr 24).toDouble(), ((s shr 16) and 255) * tint + rim * 220 + weight * 16, ((s shr 8) and 255) * tint + rim * 111, (s and 255) * tint + rim * 14)
            }
            g.image(out, gw, gh, 1.0)
        }
        g.save(); g.additive(true)
        val pale = Fx.col("#fff5b3"); val red = Fx.col("#fc6850")
        for (d in dust) {
            val u = (t - d.p * .95) / 2.22; if (u < 0 || u >= 1) continue
            val rr = d.r * (1 - u * u) + 29 * u; val phi = d.theta + 8 * u * u + u * 1.1
            val x = cx + cos(phi) * rr; val y = cy + sin(phi) * rr
            Fx.streak(g, x, y, phi + 1.57 + .22 * u, (3 + 48 * d.m) * u + .8, d.b * 1.52 + .25, if (d.e < .21) pale else red, sin(u * PI) * (.24 + .72 * d.l))
        }
        Fx.soft(g, cx, cy, 215.0, 215.0, Fx.col("#ff440b"), .86 * weight); g.additive(false)
        if (t < 3.29) g.disc(cx, cy, bh, Fx.col("#070311"), Fx.sm(t / .3))
        g.additive(true)
        for (i in 0 until 5) Fx.ring(g, cx, cy, bh + 1 + i * 3, bh + 1 + i * 3, Fx.col(if (i != 0) "#ff500e" else "#ffeba0"), if (i != 0) 4.7 else 3.6, weight * (1 - i * .19))
        for (i in 0 until 28) {
            val w = (98 + 6.6 * i) * weight
            Fx.ring(g, cx, cy, w, w * .23, Fx.col(if (i % 4 != 0) "#fc4e26" else "#ffeea5"), if (i % 3 != 0) 1.4 else 3.1, weight * (1 - i / 32.0), -.32, 3.8 * t + .75 * i, 2 + .71 * sin(i * 32.0))
        }
        val pulse = Fx.sm((t - 2.95) / .34) * Fx.sm((3.85 - t) / .56)
        Fx.soft(g, cx, cy, 356.0, 11.0, Fx.col("#ff9b4a"), pulse); Fx.glint(g, cx, cy, 106.0, Fx.col("#ff633a"), pulse)
        Fx.soft(g, 384.0, 836.0, 344.0, 49.0, Fx.col("#d6340b"), .66 * weight); g.restore()
    }

    /** Draws the ending at [t] s after capture: the whole actor at t <= 0, nothing once it has run its course. */
    fun frame(g: FxCanvas, t: Double) {
        g.save()
        if (t <= 0) g.image(src, gw, gh, 1.0)
        else if (t < duration) when (type) { 0 -> ash(g, t); 1 -> stars(g, t); 2 -> crystal(g, t); else -> eclipse(g, t) }
        g.restore()
    }

    /** The contact shadow's share during the ending (the kit's --shadow / .75): fades out as the actor goes. */
    fun shadow(t: Double): Double = Fx.sat(1.35 - t / (duration * .56))

    companion object {
        fun argb(a: Double, r: Double, g: Double, b: Double): Int =
            (clamp(a) shl 24) or (clamp(r) shl 16) or (clamp(g) shl 8) or clamp(b)
        /** Uint8ClampedArray: nearest, ties to even. */
        fun clamp(v: Double): Int = if (v.isNaN()) 0 else Math.rint(v.coerceIn(0.0, 255.0)).toInt()
    }
}
