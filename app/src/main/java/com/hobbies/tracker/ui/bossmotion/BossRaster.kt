package com.hobbies.tracker.ui.bossmotion

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Boss Motion 03 (D881): the native actor renderer. A port of the kit's reference player (raster.cpp): linear-blend
 * skinning of every vertex with the solved joints, an orthographic triangle rasterizer with a depth test (the rigs give
 * overlapping parts such as a boxer's fists their own depth), the painting sampled bilinearly with its alpha, and the
 * per-vertex light gain (sqrt). No GPU and no per-frame allocation: the caller owns [out], [depth] and the skin buffer,
 * sized for one output size; a frame is rendered at [w] x [h] = the reference frame (768 x 960) times the visible scale.
 *
 * [tex] = the painting as straight (non-premultiplied) ARGB, 768 x 768. [out] receives straight ARGB (0 = clear).
 */
class BossRaster(private val rig: Rig, private val tex: IntArray, private val scale: Float, val w: Int, val h: Int) {
    init { require(tex.size == Spec.SRC * Spec.SRC && w in 1..Spec.REF_W * 2 && h in 1..Spec.REF_H * 2) }
    private val sx = FloatArray(rig.nv)
    private val sy = FloatArray(rig.nv)
    private val sz = FloatArray(rig.nv)
    private val depth = FloatArray(w * h).also { java.util.Arrays.fill(it, -10000f) }
    val out = IntArray(w * h)

    /**
     * D940: the triangles whose part of the painting is fully transparent (a cut-out figure leaves about half of the
     * mesh's square empty). Every pixel such a triangle covers samples four texels inside its texture box widened by
     * two texels, all of alpha 0, so it would write nothing: it is skipped whole, which leaves every frame the same.
     * Built on the first render (the worker thread), not while the screen is composed.
     */
    private val empty: BooleanArray by lazy(LazyThreadSafetyMode.NONE) {
        val n = Spec.SRC; val sat = IntArray((n + 1) * (n + 1)) // summed count of painted texels
        for (y in 0 until n) { var row = 0; for (x in 0 until n) { if ((tex[y * n + x] ushr 24) != 0) row++; sat[(y + 1) * (n + 1) + x + 1] = sat[y * (n + 1) + x + 1] + row } }
        val v = rig.v
        BooleanArray(rig.ni / 3) { t ->
            var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE; var lo2 = Float.MAX_VALUE; var hi2 = -Float.MAX_VALUE
            for (k in 0 until 3) { val i = rig.idx[t * 3 + k] * 14; val u = v[i + 3] * 768f - 0.5f; val vv = v[i + 4] * 768f - 0.5f
                if (u < lo) lo = u; if (u > hi) hi = u; if (vv < lo2) lo2 = vv; if (vv > hi2) hi2 = vv }
            val x0 = (lo - 2f).coerceIn(0f, 766.99f).toInt(); val x1 = (hi + 2f).coerceIn(0f, 766.99f).toInt() + 1
            val y0 = (lo2 - 2f).coerceIn(0f, 766.99f).toInt(); val y1 = (hi2 + 2f).coerceIn(0f, 766.99f).toInt() + 1
            sat[(y1 + 1) * (n + 1) + x1 + 1] - sat[y0 * (n + 1) + x1 + 1] - sat[(y1 + 1) * (n + 1) + x0] + sat[y0 * (n + 1) + x0] == 0
        }
    }

    /**
     * D940: the rows and columns the last frame may have written (left, top, right, bottom, inclusive; empty when
     * left > right). Only this box is cleared before the next frame, and only it needs copying out: everything outside
     * stays exactly as cleared, so every frame is bit-for-bit the frame of a full clear (BossRasterTest checks this).
     */
    var dl = w; private set
    var dt = h; private set
    var dr = -1; private set
    var db = -1; private set

    /** How many triangles are skipped as fully transparent (for the tests). */
    internal fun emptyTriangles() = empty.count { it }

    // The box this frame draws in (D940): the whole frame, or only the part the screen can show ([render]'s clip).
    private var cl = 0; private var ct = 0; private var cr = w - 1; private var cb = h - 1

    /**
     * Renders the pose [m] (168 floats) into [out]. [clip] (left, top, right, bottom, inclusive) limits the drawing to
     * that box (D940: the part of the frame the slot shows); every pixel inside it is exactly the pixel of a whole
     * frame, and everything outside stays clear. Null = the whole frame.
     */
    fun render(m: FloatArray, clip: IntArray? = null): IntArray {
        if (clip == null) { cl = 0; ct = 0; cr = w - 1; cb = h - 1 }
        else { cl = clip[0].coerceIn(0, w - 1); ct = clip[1].coerceIn(0, h - 1); cr = clip[2].coerceIn(cl, w - 1); cb = clip[3].coerceIn(ct, h - 1) }
        if (dl <= dr && dt <= db) {
            val n = dr - dl + 1
            for (y in dt..db) { val o = y * w + dl; java.util.Arrays.fill(out, o, o + n, 0); java.util.Arrays.fill(depth, o, o + n, -10000f) }
        }
        dl = w; dt = h; dr = -1; db = -1
        val v = rig.v
        val kx = w / 768f; val ky = h / 960f
        for (i in 0 until rig.nv) {
            val p = i * 14
            var h0 = 0f; var h1 = 0f; var h2 = 0f
            val x = v[p]; val y = v[p + 1]; val z = v[p + 2]
            var j = 0
            while (j < 4) {
                val wt = v[p + 10 + j]
                if (!(wt > 0f)) break
                val b = v[p + 6 + j].toInt() * 12
                h0 += wt * (m[b] * x + m[b + 1] * y + m[b + 2] * z + m[b + 3])
                h1 += wt * (m[b + 4] * x + m[b + 5] * y + m[b + 6] * z + m[b + 7])
                h2 += wt * (m[b + 8] * x + m[b + 9] * y + m[b + 10] * z + m[b + 11])
                j++
            }
            sx[i] = (384f + (h0 - 384f) * scale) * kx - 0.5f
            sy[i] = (837f + (-h1 - 740f) * scale) * ky - 0.5f
            sz[i] = h2
        }
        val idx = rig.idx
        var t = 0
        while (t < rig.ni) {
            if (!empty[t / 3]) tri(idx[t], idx[t + 1], idx[t + 2])
            t += 3
        }
        return out
    }

    private fun tri(aa: Int, bb: Int, cc: Int) {
        val ex = sx[aa]; val ey = sy[aa]; val ez = sz[aa]
        val mx = sx[bb]; val my = sy[bb]; val mz = sz[bb]
        val ox = sx[cc]; val oy = sy[cc]; val oz = sz[cc]
        val ax = mx - ex; val ay = my - ey; val bx = ox - ex; val by = oy - ey
        val det = ax * by - bx * ay
        if (abs(det) < 0.001f) return
        val inv = 1f / det
        val x0 = max(cl, ceil(min(ex, min(mx, ox))).toInt()); val x1 = min(cr, max(ex, max(mx, ox)).toInt())
        val y0 = max(ct, ceil(min(ey, min(my, oy))).toInt()); val y1 = min(cb, max(ey, max(my, oy)).toInt())
        if (x0 > x1 || y0 > y1) return
        if (x0 < dl) dl = x0; if (x1 > dr) dr = x1; if (y0 < dt) dt = y0; if (y1 > db) db = y1
        val v = rig.v
        val ua = v[aa * 14 + 3]; val va = v[aa * 14 + 4]
        val ub = v[bb * 14 + 3]; val vb = v[bb * 14 + 4]
        val uc = v[cc * 14 + 3]; val vc = v[cc * 14 + 4]
        val gain = sqrt(v[aa * 14 + 5])
        for (y in y0..y1) {
            val dy = y - ey
            // The same products as before, the row's half taken once (identical floats).
            val dyBx = dy * bx; val axDy = ax * dy
            for (x in x0..x1) {
                val dx = x - ex
                val q = (dx * by - dyBx) * inv
                if (q < -0.00001f) continue
                val r = (axDy - ay * dx) * inv
                if (r < -0.00001f) continue
                val l = 1f - q - r
                if (l < -0.00001f) continue
                val dst = y * w + x
                val z = ez * l + mz * q + oz * r
                if (z <= depth[dst]) continue
                val tx = ((l * ua + q * ub + r * uc) * 768f - 0.5f).coerceIn(0f, 766.99f)
                val ty = ((l * va + q * vb + r * vc) * 768f - 0.5f).coerceIn(0f, 766.99f)
                val xx = tx.toInt(); val yy = ty.toInt()
                val o = yy * 768 + xx
                val p0 = tex[o]; val p1 = tex[o + 1]; val p2 = tex[o + 768]; val p3 = tex[o + 769]
                val a0 = p0 ushr 24; val a1 = p1 ushr 24; val a2 = p2 ushr 24; val a3 = p3 ushr 24
                if ((a0 or a1 or a2 or a3) == 0) continue
                val fx = tx - xx; val fy = ty - yy
                val w0 = a0 * (1 - fx) * (1 - fy); val w1 = a1 * fx * (1 - fy); val w2 = a2 * (1 - fx) * fy; val w3 = a3 * fx * fy
                val op = (w0 + w1 + w2 + w3) / 255f
                if (op < 0.006f) continue
                val rr = ch(p0, p1, p2, p3, 16, w0, w1, w2, w3) * gain / 255f / op
                val gg = ch(p0, p1, p2, p3, 8, w0, w1, w2, w3) * gain / 255f / op
                val bl = ch(p0, p1, p2, p3, 0, w0, w1, w2, w3) * gain / 255f / op
                out[dst] = (byte(op * 255f) shl 24) or (byte(rr) shl 16) or (byte(gg) shl 8) or byte(bl)
                depth[dst] = z
            }
        }
    }

    private fun ch(p0: Int, p1: Int, p2: Int, p3: Int, s: Int, w0: Float, w1: Float, w2: Float, w3: Float) =
        ((p0 shr s) and 255) * w0 + ((p1 shr s) and 255) * w1 + ((p2 shr s) and 255) * w2 + ((p3 shr s) and 255) * w3

    private fun byte(v: Float): Int = min(255f, max(0f, v + 0.5f)).toInt()

    companion object {
        /** Painted bounds (left, top, right, bottom exclusive) of a rendered frame, in its own pixels; null = empty. */
        fun bounds(px: IntArray, w: Int, h: Int, minAlpha: Int = 24): IntArray? {
            var l = w; var t = h; var r = -1; var b = -1
            for (y in 0 until h) for (x in 0 until w) if ((px[y * w + x] ushr 24) > minAlpha) {
                if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y
            }
            return if (r < 0) null else intArrayOf(l, t, r + 1, b + 1)
        }

        fun alphaCount(px: IntArray): Int = px.count { (it ushr 24) != 0 }
    }
}
