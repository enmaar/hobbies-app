package com.hobbies.tracker.ui.bossmotion

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * D940: the faster boss raster (only the last frame's box cleared, the row's half of the edge products taken once)
 * draws every frame bit for bit like the shipped one ([BossRasterRef]): many frames in a row on moving, overlapping
 * meshes, so a box left over from an earlier frame would show.
 */
class BossRasterTest {
    private fun mesh(seed: Long, tris: Int): Rig {
        val r = java.util.Random(seed)
        val nv = tris * 3
        val v = FloatArray(nv * 14)
        for (i in 0 until nv) {
            val p = i * 14
            // Clusters of small and large triangles, some partly off the frame, with overlapping depths.
            val cx = r.nextFloat() * 900f - 66f; val cy = r.nextFloat() * 900f - 90f
            val s = if (r.nextInt(5) == 0) 260f else 40f
            v[p] = cx + (r.nextFloat() - .5f) * s; v[p + 1] = cy + (r.nextFloat() - .5f) * s; v[p + 2] = r.nextFloat() * 60f - 30f
            v[p + 3] = r.nextFloat(); v[p + 4] = r.nextFloat(); v[p + 5] = 0.4f + r.nextFloat()
            v[p + 6] = r.nextInt(14).toFloat(); v[p + 7] = r.nextInt(14).toFloat()
            val w0 = 0.3f + r.nextFloat() * 0.7f
            v[p + 10] = w0; v[p + 11] = if (r.nextBoolean()) 1f - w0 else 0f
        }
        // Group each three vertices around one centre so triangles have sensible sizes.
        for (t in 0 until tris) for (k in 1..2) {
            val a = t * 3 * 14; val b = (t * 3 + k) * 14
            v[b] = v[a] + (v[b] - v[a]) * 0.35f; v[b + 1] = v[a + 1] + (v[b + 1] - v[a + 1]) * 0.35f
        }
        return Rig(nv, nv, v, IntArray(nv) { it }, FloatArray(Spec.SAMPLES * Spec.MAT))
    }

    private fun pose(frame: Int, m: FloatArray): FloatArray {
        for (j in 0 until 14) {
            val a = 0.04 * frame * (j % 3 - 1) + j * 0.3
            val c = Math.cos(a).toFloat(); val s = Math.sin(a).toFloat()
            val b = j * 12
            m[b] = c; m[b + 1] = -s; m[b + 2] = 0f; m[b + 3] = (frame * 7 % 120 - 60).toFloat() + j * 3
            m[b + 4] = s; m[b + 5] = c; m[b + 6] = 0f; m[b + 7] = -400f + (frame * 5 % 90).toFloat()
            m[b + 8] = 0f; m[b + 9] = 0f; m[b + 10] = 1f; m[b + 11] = (j - 7).toFloat() * frame * 0.1f
        }
        return m
    }

    private fun tex(seed: Long) = java.util.Random(seed).let { r ->
        IntArray(Spec.SRC * Spec.SRC) { i -> if ((i / 768 / 40 + i % 768 / 40) % 3 == 0) 0 else (r.nextInt(256) shl 24) or (r.nextInt() and 0xffffff) }
    }

    @Test fun sameFramesAsTheShippedRasterOnMovingMeshes() {
        val m = FloatArray(Spec.MAT)
        for ((seed, size) in listOf(1L to (384 to 480), 2L to (768 to 960), 3L to (96 to 120), 4L to (577 to 721))) {
            val rig = mesh(seed, 260); val tx = tex(seed)
            val fast = BossRaster(rig, tx, 0.9f, size.first, size.second)
            val ref = BossRasterRef(rig, tx, 0.9f, size.first, size.second)
            for (f in 0 until 40) {
                pose(f, m)
                val a = fast.render(m).copyOf(); val b = ref.render(m)
                assertArrayEquals("seed $seed frame $f", b, a)
                assertTrue(BossRaster.alphaCount(a) == 0 || fast.dl <= fast.dr)
            }
            // A frame with nothing on it, then the meshes again: the old box is cleared.
            java.util.Arrays.fill(m, 0f)
            assertArrayEquals(ref.render(m), fast.render(m))
            pose(3, m); assertArrayEquals(ref.render(m), fast.render(m))
        }
    }

    @Test fun aClippedFrameIsTheWholeFrameInsideTheBoxAndClearOutside() {
        val m = FloatArray(Spec.MAT)
        val rig = mesh(7L, 300); val tx = tex(7L)
        val fast = BossRaster(rig, tx, 0.9f, 384, 480); val ref = BossRasterRef(rig, tx, 0.9f, 384, 480)
        val boxes = listOf(intArrayOf(0, 0, 383, 200), intArrayOf(50, 120, 300, 479), intArrayOf(-5, -9, 999, 999), intArrayOf(100, 100, 100, 100))
        for (f in 0 until 24) {
            pose(f, m)
            val box = boxes[f % boxes.size]
            val a = fast.render(m, box).copyOf(); val b = ref.render(m)
            for (y in 0 until 480) for (x in 0 until 384) {
                val inside = x in box[0].coerceAtLeast(0)..box[2].coerceAtMost(383) && y in box[1].coerceAtLeast(0)..box[3].coerceAtMost(479)
                assertTrue("frame $f ($x,$y)", a[y * 384 + x] == (if (inside) b[y * 384 + x] else 0))
            }
            // And the next whole frame is exact again.
            assertArrayEquals(ref.render(m), fast.render(m))
        }
    }

    /** Small triangles whose painting area sits inside, across or one or two texels next to a transparent stripe. */
    private fun smallUvMesh(seed: Long, tris: Int): Rig {
        val rig = mesh(seed, tris); val r = java.util.Random(seed * 31)
        for (t in 0 until tris) {
            val u0 = r.nextFloat(); val v0 = r.nextFloat(); val spread = (1 + r.nextInt(6)) / 768f
            for (k in 0 until 3) { val p = (t * 3 + k) * 14
                rig.v[p + 3] = (u0 + (r.nextFloat() - .5f) * spread).coerceIn(0f, 1f); rig.v[p + 4] = (v0 + (r.nextFloat() - .5f) * spread).coerceIn(0f, 1f) }
        }
        return rig
    }

    @Test fun skippedTransparentTrianglesLeaveEveryFrameTheSame() {
        val m = FloatArray(Spec.MAT)
        for (seed in 11L..13L) {
            val rig = smallUvMesh(seed, 400); val tx = tex(seed)
            val fast = BossRaster(rig, tx, 0.9f, 384, 480); val ref = BossRasterRef(rig, tx, 0.9f, 384, 480)
            for (f in 0 until 20) { pose(f, m); assertArrayEquals("seed $seed frame $f", ref.render(m), fast.render(m).copyOf()) }
            val skipped = fast.emptyTriangles()
            assertTrue("seed $seed skipped $skipped", skipped in 1 until 400)
        }
    }

    // ------------------------------------------------------------- the real 24 poses (local only, private pack)
    private val pack = System.getenv("BOSSMOTION_RIGS")?.let(::File)?.takeIf { File(it, "templates.json").isFile }
    private val alpha = System.getenv("BOSSMOTION_ALPHA")?.let(::File)?.takeIf { it.isDirectory }

    @Test fun sameFramesOnEveryRealPoseAndTiming() {
        assumeTrue(pack != null && alpha != null)
        val m = FloatArray(Spec.MAT)
        val time = System.getenv("BOSSMOTION_TIME") == "1"
        var fastNs = 0L; var refNs = 0L; var frames = 0
        for (style in 1..6) for (p in 1..4) {
            val rig = Rig.parse(File(pack, "rig/${style}_$p.rig").readBytes())
            val b = File(alpha, "${style}_$p.rgba").readBytes()
            val tx = IntArray(768 * 768) { i -> ((b[i * 4 + 3].toInt() and 255) shl 24) or ((b[i * 4].toInt() and 255) shl 16) or ((b[i * 4 + 1].toInt() and 255) shl 8) or (b[i * 4 + 2].toInt() and 255) }
            for (res in floatArrayOf(0.5f, 0.875f, 1f)) {
                val w = (Spec.REF_W * res).toInt(); val h = (Spec.REF_H * res).toInt()
                val fast = BossRaster(rig, tx, 0.9f, w, h); val ref = BossRasterRef(rig, tx, 0.9f, w, h)
                val evs = (0 until 192 step 4).map { Timeline.event(it.toDouble(), -1, false) } +
                    (0 until 48).map { Timeline.event(40.0, it, it % 2 == 0) }
                for (e in evs) {
                    Timeline.solve(rig.anim, e, m)
                    val t0 = System.nanoTime(); val a = fast.render(m); val t1 = System.nanoTime(); val r = ref.render(m); val t2 = System.nanoTime()
                    assertArrayEquals("$style/$p res $res", r, a)
                    if (res == 1f) { fastNs += t1 - t0; refNs += t2 - t1; frames++ }
                }
            }
        }
        if (time) println("BOSSRASTER full-size frame: shipped %.2f ms, faster %.2f ms (%d frames, desktop JVM)".format(refNs / frames / 1e6, fastNs / frames / 1e6, frames))
    }
}
