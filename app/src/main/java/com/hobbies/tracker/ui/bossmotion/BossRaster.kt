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
    private val depth = FloatArray(w * h)
    val out = IntArray(w * h)

    /** Renders the pose [m] (168 floats) into [out]. */
    fun render(m: FloatArray): IntArray {
        java.util.Arrays.fill(out, 0)
        java.util.Arrays.fill(depth, -10000f)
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
            tri(idx[t], idx[t + 1], idx[t + 2])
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
        val x0 = max(0, ceil(min(ex, min(mx, ox))).toInt()); val x1 = min(w - 1, max(ex, max(mx, ox)).toInt())
        val y0 = max(0, ceil(min(ey, min(my, oy))).toInt()); val y1 = min(h - 1, max(ey, max(my, oy)).toInt())
        if (x0 > x1 || y0 > y1) return
        val v = rig.v
        val ua = v[aa * 14 + 3]; val va = v[aa * 14 + 4]
        val ub = v[bb * 14 + 3]; val vb = v[bb * 14 + 4]
        val uc = v[cc * 14 + 3]; val vc = v[cc * 14 + 4]
        val gain = sqrt(v[aa * 14 + 5])
        for (y in y0..y1) {
            val dy = y - ey
            for (x in x0..x1) {
                val dx = x - ex
                val q = (dx * by - dy * bx) * inv
                val r = (ax * dy - ay * dx) * inv
                val l = 1f - q - r
                if (min(l, min(q, r)) < -0.00001f) continue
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
