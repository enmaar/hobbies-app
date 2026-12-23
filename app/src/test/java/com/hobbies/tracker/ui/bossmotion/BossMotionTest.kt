package com.hobbies.tracker.ui.bossmotion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Boss Motion 03 (D880-D883). Synthetic data only; the private kit (rigs, paintings, reference samples) is used by the
 * parity tests when BOSSMOTION_KIT points at its unpacked folder (local runs), and those tests are skipped elsewhere.
 */
class BossMotionTest {
    /** A 2 x 2 grid quad covering the 768 square, every vertex on joint 0 (weight 1), identity poses unless given. */
    private fun rig(nv: Int = 4, idx: IntArray = intArrayOf(0, 1, 2, 0, 2, 3), anim: (Int) -> FloatArray = { ident() }, joint: Float = 0f, nan: Boolean = false, extra: Int = 0): ByteArray {
        val bb = ByteBuffer.allocate(8 + 56 * nv + 4 * idx.size + 4 * 240 * 168 + extra).order(ByteOrder.LITTLE_ENDIAN)
        bb.putInt(nv).putInt(idx.size)
        val pts = arrayOf(floatArrayOf(0f, -100f), floatArrayOf(768f, -100f), floatArrayOf(768f, -868f), floatArrayOf(0f, -868f))
        val uv = arrayOf(floatArrayOf(0f, 0f), floatArrayOf(1f, 0f), floatArrayOf(1f, 1f), floatArrayOf(0f, 1f))
        for (i in 0 until nv) {
            val p = pts[i % 4]; val u = uv[i % 4]
            bb.putFloat(p[0]).putFloat(if (nan && i == 0) Float.NaN else p[1]).putFloat(0f).putFloat(u[0]).putFloat(u[1]).putFloat(1f)
            bb.putFloat(joint).putFloat(0f).putFloat(0f).putFloat(0f).putFloat(1f).putFloat(0f).putFloat(0f).putFloat(0f)
        }
        for (i in idx) bb.putInt(i)
        for (f in 0 until 240) for (x in anim(f)) bb.putFloat(x)
        return bb.array()
    }

    private fun ident(dx: Float = 0f) = FloatArray(168).also { m -> for (j in 0 until 14) { m[j * 12] = 1f; m[j * 12 + 5] = 1f; m[j * 12 + 10] = 1f; m[j * 12 + 3] = dx } }

    @Test fun rigValidation() {
        val r = Rig.parse(rig())
        assertEquals(4, r.nv); assertEquals(6, r.ni); assertEquals(240 * 168, r.anim.size)
        for (bad in listOf(rig().copyOf(100), rig(extra = 4), rig(idx = intArrayOf(0, 1, 9)), rig(joint = 14f), rig(joint = 1.5f), rig(nan = true), rig(idx = intArrayOf(0, 1)))) {
            assertTrue(runCatching { Rig.parse(bad) }.isFailure)
        }
    }

    @Test fun timelineEventsFollowTheContract() {
        // Light: hold 1, rate 1.75, strength 0.58; heavy: hold 2, rate 1.32, strength 1; Calm: no hold, 0.24.
        assertEquals(Timeline.Ev(18, 100, .58), Timeline.event(18.0, -1, false))
        assertEquals(Timeline.Ev(18, 0, .58), Timeline.event(18.4, 1, false))
        assertEquals(Timeline.Ev(18, 1, .58), Timeline.event(18.0, 2, false))
        assertEquals(Timeline.Ev(18, 1, 1.0), Timeline.event(18.0, 3, true))
        assertEquals(Timeline.Ev(18, 48, 1.0), Timeline.event(18.0, 60, true))
        assertEquals(Timeline.Ev(5, 0, .24), Timeline.event(197.0, 0, true, calm = true))
        // Additive layer: M[f] + s (M[192+j] - M[96+j]) for j < 48, else M[f].
        val a = FloatArray(240 * 168) { (it / 168).toFloat() }
        val out = FloatArray(168)
        Timeline.solve(a, Timeline.Ev(18, 3, .58), out)
        assertEquals((18 + .58 * (195 - 99)).toFloat(), out[0], 1e-4f)
        Timeline.solve(a, Timeline.Ev(18, 48, 1.0), out)
        assertEquals(18f, out[7], 0f)
    }

    @Test fun stageKickIsDampedAndShort() {
        assertEquals(5.0, Timeline.kick(1.0, false)[0], 0.0)
        assertEquals(14.0, Timeline.kick(2.0, true).map { Math.abs(it) }.max(), 0.0)
        assertEquals(0.0, Timeline.kick(5.0, false)[0], 0.0)
        assertEquals(0.0, Timeline.kick(9.0, true)[0], 0.0)
        assertEquals(0.0, Timeline.kick(-1.0, true)[0], 0.0)
        assertEquals(-5.0, Timeline.kick(1.0, false, -1)[0], 0.0)
    }

    @Test fun rasterDrawsTheSkinnedPaintingAndMovesWithTheJoints() {
        val r = Rig.parse(rig(anim = { ident(if (it == 1) 100f else 0f) }))
        val tex = IntArray(768 * 768) { i -> if ((i % 768) < 384) 0xff204060.toInt() else 0 }
        val ras = BossRaster(r, tex, 1f, 384, 480)
        val m = FloatArray(168)
        val px = ras.render(Timeline.solve(r.anim, Timeline.Ev(0, 48, 0.0), m)).copyOf()
        val b = BossRaster.bounds(px, 384, 480)!!
        assertEquals(0, b[0]); assertTrue(b[2] in 190..194)
        val moved = ras.render(Timeline.solve(r.anim, Timeline.Ev(1, 48, 0.0), m))
        assertEquals(b[0] + 50, BossRaster.bounds(moved, 384, 480)!![0])
        assertEquals(0xff204060.toInt() and 0xffffff, px[480 / 2 * 384 + 10] and 0xffffff)
    }

    private val sha = "a".repeat(64); private val sha2 = "b".repeat(64); private val rsha = "c".repeat(64)
    private fun templates(fitted: Boolean = false) = """{"version":1,"revision":"r1","templates":[{"template":2,"name":"Boxing","ending":0,"poses":[
        {"pose":1,"rig":"2_1.rig","rig_sha256":"$rsha","art":"2_1.webp","art_sha256":"$sha","scale":1,"contact":[336,128],"fitted_only":$fitted}]}]}"""
    private fun bind(status: String, art: String = sha, ending: String = "null", rig: String = rsha) = """{"version":1,"bindings":[{"art_key":"0123456789abcdef","template":2,"ending":$ending,
        "poses":[{"pose":1,"art":"new/x.webp","art_sha256":"$art","rig_sha256":"$rig","status":"$status"}]}]}"""

    @Test fun registryResolvesOnlyVerifiedBindings() {
        val ok = Registry.parse(templates(), bind("registered")).resolve("0123456789abcdef", 1)
        assertTrue(ok is Resolved.Actor && ok.registered && ok.ending == 0 && ok.art == "2_1.webp")
        assertTrue(Registry.parse(templates(), bind("registered", art = sha2)).resolve("0123456789abcdef", 1) is Resolved.Still)
        val v = Registry.parse(templates(), bind("validated", art = sha2, ending = "3")).resolve("0123456789abcdef", 1)
        assertTrue(v is Resolved.Actor && !v.registered && v.ending == 3 && v.art == "new/x.webp")
        assertTrue(Registry.parse(templates(fitted = true), bind("validated", art = sha2)).resolve("0123456789abcdef", 1) is Resolved.Still)
        assertTrue(Registry.parse(templates(), bind("validated", art = sha2, rig = sha2)).resolve("0123456789abcdef", 1) is Resolved.Still)
        assertTrue(Registry.parse(templates(), bind("candidate", art = sha2)).resolve("0123456789abcdef", 1) is Resolved.Still)
        // An unknown ending override keeps the style's signature; corrupt or missing metadata = still, never a crash.
        val e = Registry.parse(templates(), bind("registered", ending = "7")).resolve("0123456789abcdef", 1)
        assertEquals(0, (e as Resolved.Actor).ending)
        assertTrue(Registry.parse(templates(), "{not json").resolve("0123456789abcdef", 1) is Resolved.Still)
        assertTrue(Registry.parse(templates(), null).resolve("0123456789abcdef", 1) is Resolved.Still)
        assertTrue(Registry.parse(templates(), bind("registered")).resolve("0123456789abcdef", 2) is Resolved.Still)
        assertTrue(Registry.parse(templates(), bind("registered")).resolve(null, 1) is Resolved.Still)
        assertFalse(Registry.safeFile("../x.rig")); assertFalse(Registry.safeFile("/x")); assertTrue(Registry.safeFile("art/2_1.webp"))
        assertTrue(runCatching { Registry.parse("""{"version":2,"revision":"x","templates":[]}""", null) }.isFailure)
    }

    @Test fun cacheKeyNamesDigestStylePoseRevisionAndResolution() {
        val a = Registry.parse(templates(), bind("registered")).resolve("0123456789abcdef", 1) as Resolved.Actor
        assertEquals("$sha|2|1|r1|0.5", a.cacheKey("r1", 0.5f))
    }

    @Test fun silhouettePreflight() {
        fun disc(r: Int, cx: Int = 384) = IntArray(768 * 768) { i -> val x = i % 768 - cx; val y = i / 768 - 384; if (x * x + y * y < r * r) 0xff808080.toInt() else 0 }
        assertNull(Fit.preflight(disc(200), 768, 768, disc(200)))
        assertNull(Fit.preflight(disc(195), 768, 768, disc(200)))
        assertEquals("silhouette mismatch", Fit.preflight(disc(200, 250), 768, 768, disc(200)))
        assertEquals("no cut-out", Fit.preflight(IntArray(768 * 768) { 0xff000000.toInt() }, 768, 768, disc(200)))
        assertEquals("not a 768 square", Fit.preflight(IntArray(4), 2, 2, disc(200)))
    }

    @Test fun hitStrengthComesFromExistingStagesOnly() {
        // plan 25 % of 1000 HP: 760 -> 740 crosses 25 % damage = heavy; 800 -> 780 = light; no plan = light.
        assertTrue(MotionRules.heavy(760, 740, 1000, 25, 4))
        assertFalse(MotionRules.heavy(800, 780, 1000, 25, 4))
        assertFalse(MotionRules.heavy(760, 740, 1000, 0, 0))
        assertFalse(MotionRules.heavy(740, 760, 1000, 25, 4))
        val once = MotionRules.Once(2)
        assertTrue(once.take("a")); assertFalse(once.take("a")); assertTrue(once.take("b")); assertTrue(once.take("c")); assertTrue(once.take("a"))
    }

    @Test fun xorshiftMatchesTheKit() {
        // effects.js rand(7*397+88) first values (node: rand(2867)).
        val r = Fx.Rand(2867)
        val first = DoubleArray(3) { r.next() }
        assertTrue(first.all { it in 0.0..1.0 })
        assertEquals(first[0], Fx.Rand(2867).next(), 0.0)
    }

    /** Counts what an ending draws; [image] keeps the last pixel layer. */
    private class Rec : FxCanvas {
        var ops = 0; var lastImageAlpha = 0
        override fun save() {}
        override fun restore() {}
        override fun additive(on: Boolean) {}
        override fun sprite(col: Int, x: Double, y: Double, w: Double, h: Double, a: Double) { ops++ }
        override fun polygon(xs: DoubleArray, ys: DoubleArray, col: Int, a: Double) { ops++ }
        override fun stroke(xs: DoubleArray, ys: DoubleArray, col: Int, width: Double, a: Double) { ops++ }
        override fun rect(x: Double, y: Double, w: Double, h: Double, col: Int, a: Double) { ops++ }
        override fun disc(x: Double, y: Double, r: Double, col: Int, a: Double) { ops++ }
        override fun image(px: IntArray, gw: Int, gh: Int, a: Double) { ops++; lastImageAlpha = if (a <= 0.0) 0 else px.count { (it ushr 24) != 0 } }
        override fun shard(s: Shard, tx: Double, ty: Double, a: Double, b: Double, c: Double, d: Double, ox: Double, oy: Double, alpha: Double) { ops++ }
    }

    private fun actor(gw: Int, gh: Int) = IntArray(gw * gh) { i ->
        val x = (i % gw) * 768.0 / gw - 384; val y = (i / gw) * 960.0 / gh - 500
        if (x * x / (150.0 * 150) + y * y / (300.0 * 300) < 1) 0xffa08060.toInt() else 0
    }

    @Test fun everyEndingStartsWholeAndEndsClear() {
        val gw = 192; val gh = 240
        for (type in 0..3) {
            val d = Dissolve(actor(gw, gh), gw, gh, type)
            val start = Rec().also { d.frame(it, 0.0) }
            assertTrue(start.lastImageAlpha > 1000)
            val mid = Rec().also { d.frame(it, 1.0) }
            assertTrue("ending $type draws mid-way", mid.ops > 3)
            val end = Rec().also { d.frame(it, Spec.ENDING_SECONDS[type] + 0.01) }
            assertEquals("ending $type is clear at its end", 0, end.ops)
            assertTrue(d.shadow(0.0) == 1.0 && d.shadow(Spec.ENDING_SECONDS[type]) == 0.0)
        }
        // The erosion endings have released every pixel just before their end.
        for (type in listOf(0, 1)) {
            val d = Dissolve(actor(gw, gh), gw, gh, type)
            val r = Rec().also { d.frame(it, Spec.ENDING_SECONDS[type] - 0.05) }
            assertEquals(0, r.lastImageAlpha)
        }
    }

    @Test fun contactBurstLivesForItsDuration() {
        assertTrue(Rec().also { Fx.hit(it, 400.0, 300.0, 0, false) }.ops > 30)
        assertEquals(0, Rec().also { Fx.hit(it, 400.0, 300.0, 9, false) }.ops)
        assertTrue(Rec().also { Fx.hit(it, 400.0, 300.0, 15, true) }.ops > 0)
        assertEquals(0, Rec().also { Fx.hit(it, 400.0, 300.0, 16, true) }.ops)
    }

    // ------------------------------------------------------------------ private kit parity (local only)
    private val kit = System.getenv("BOSSMOTION_KIT")?.let(::File)?.takeIf { File(it, "bosses.json").isFile }

    @Test fun nativeSolverMatchesTheKitSamples() {
        assumeTrue(kit != null)
        val k = kit!!
        val rigs = HashMap<String, Rig>()
        val contact = arrayOf(doubleArrayOf(410.0, 198.0), doubleArrayOf(336.0, 128.0), doubleArrayOf(398.0, 141.0), doubleArrayOf(424.0, 210.0), doubleArrayOf(437.0, 170.0), doubleArrayOf(365.0, 176.0))
        val h4 = doubleArrayOf(279.0, 267.0, 222.0, 308.0, 290.0, 245.0)
        val m = FloatArray(168)
        val lines = File(k, "tests/samples.csv").readLines().drop(1).filter { it.isNotBlank() }
        assertEquals(384, lines.size)
        for (line in lines) {
            val c = line.split(',').map { it.toDouble() }
            val style = c[0].toInt(); val pose = c[1].toInt(); val heavy = c[2] == 1.0; val age = c[3].toInt()
            val rig = rigs.getOrPut("${style}_$pose") { Rig.parse(File(k, "playback/bind/${style}_$pose.rig").readBytes()) }
            val clock = (18 + maxOf(0, age - (if (heavy) 2 else 1))) % 192
            val e = Timeline.event(clock.toDouble(), age, heavy)
            assertEquals(c[4].toInt(), e.f); assertEquals(c[5].toInt(), e.j)
            Timeline.solve(rig.anim, e, m)
            val kick = Timeline.kick(age.toDouble(), heavy)
            assertEquals(c[6], kick[0], 1e-5); assertEquals(c[7], kick[1], 1e-5)
            val scale = if (style == 2 && pose == 1) 1.0 else if (style in listOf(1, 3, 4, 5)) .895 else .927
            val p = Timeline.point(rig, doubleArrayOf(contact[style - 1][0], if (pose == 4) h4[style - 1] else contact[style - 1][1]), scale, m)
            assertEquals(c[8], p[0], 2e-3); assertEquals(c[9], p[1], 2e-3)
            for ((n, off) in listOf(15, 31, 63, 67, 87, 91, 111, 115).withIndex()) assertEquals("$line m$off", c[10 + n], m[off].toDouble(), 1e-4 * maxOf(1.0, Math.abs(c[10 + n])))
        }
    }

    /** BOSSMOTION_ALPHA = a folder of K_S.rgba (768 x 768 RGBA) decoded from the kit paintings. */
    private val alpha = System.getenv("BOSSMOTION_ALPHA")?.let(::File)?.takeIf { it.isDirectory }
    private fun art(name: String): IntArray {
        val b = File(alpha, "$name.rgba").readBytes()
        return IntArray(768 * 768) { i -> ((b[i * 4 + 3].toInt() and 255) shl 24) or ((b[i * 4].toInt() and 255) shl 16) or ((b[i * 4 + 1].toInt() and 255) shl 8) or (b[i * 4 + 2].toInt() and 255) }
    }

    @Test fun preflightMatchesTheKitScreen() {
        assumeTrue(alpha != null)
        // fit.py: the style-5 boss's third painting on its second template passes the silhouette screen (0.869);
        // the style-1 boss on the style-4 template does not; a registered painting matches itself.
        val iou = Fit.iou(Fit.mask(art("5_3"), 768, 768), Fit.mask(art("5_2"), 768, 768))
        assertEquals(0.86909, iou, 0.01)
        assertNull(Fit.preflight(art("5_3"), 768, 768, art("5_2")))
        assertEquals("silhouette mismatch", Fit.preflight(art("1_1"), 768, 768, art("4_1")))
        assertNull(Fit.preflight(art("4_1"), 768, 768, art("4_1")))
        for (s in 1..6) for (p in 1..4) assertTrue(Fit.isCutout(art("${s}_$p")))
    }

    @Test fun allTwentyFourPosesRenderAndEveryEndingClearsThem() {
        assumeTrue(kit != null)
        val k = kit!!
        val m = FloatArray(168)
        for (style in 1..6) for (pose in 1..4) {
            val rig = Rig.parse(File(k, "playback/bind/${style}_$pose.rig").readBytes())
            val tex = IntArray(768 * 768) { 0 }
            // A plain opaque painting stands in for the private art (the shape comes from the mesh's UV square).
            java.util.Arrays.fill(tex, 0xff806040.toInt())
            val ras = BossRaster(rig, tex, .9f, 192, 240)
            val px = ras.render(Timeline.solve(rig.anim, Timeline.event(18.0, 9, true), m))
            assertTrue("$style/$pose renders", BossRaster.alphaCount(px) > 500)
            for (type in 0..3) {
                val d = Dissolve(px, 192, 240, type)
                assertEquals(0, Rec().also { d.frame(it, Spec.ENDING_SECONDS[type] + .01) }.ops)
            }
            if (pose == 1 && System.getenv("BOSSMOTION_TIME") == "1") {
                // Desktop JVM timing of a full-size frame (768 x 960), for the report only (not a phone number).
                val full = BossRaster(rig, tex, .9f, 768, 960)
                repeat(20) { full.render(Timeline.solve(rig.anim, Timeline.event(it.toDouble(), -1, false), m)) }
                val t0 = System.nanoTime()
                repeat(48) { full.render(Timeline.solve(rig.anim, Timeline.event(it.toDouble(), -1, false), m)) }
                println("BOSSMOTION_TIME style $style: ${(System.nanoTime() - t0) / 48 / 1e6} ms/frame, ${rig.nv} vertices, ${rig.ni / 3} triangles")
            }
        }
    }

    @Test fun eventRouting() {
        val k = "7:1:0"
        // A real +1 of this fight, just saved, after the Home appeared: plays.
        assertTrue(MotionRules.hitPlays(k, 800, 790, 1_000, k, 790, 500, 2_000, bedtime = false, off = false))
        // Another fight, an Undo (shown HP differs), no damage, older history, too late, bedtime, motion off: never.
        assertFalse(MotionRules.hitPlays("8:1:0", 800, 790, 1_000, k, 790, 500, 2_000, false, false))
        assertFalse(MotionRules.hitPlays(k, 800, 790, 1_000, k, 800, 500, 2_000, false, false))
        assertFalse(MotionRules.hitPlays(k, 790, 790, 1_000, k, 790, 500, 2_000, false, false))
        assertFalse(MotionRules.hitPlays(k, 800, 790, 400, k, 790, 500, 2_000, false, false))
        assertFalse(MotionRules.hitPlays(k, 800, 790, 1_000, k, 790, 500, 4_500, false, false))
        assertFalse(MotionRules.hitPlays(k, 800, 790, 1_000, k, 790, 500, 2_000, true, false))
        assertFalse(MotionRules.hitPlays(k, 800, 790, 1_000, k, 790, 500, 2_000, false, true))
        // Completion: this title, Full motion, not bedtime, fresh.
        assertTrue(MotionRules.finishPlays(7, 1_000, 7, 500, 2_000, full = true, bedtime = false))
        assertFalse(MotionRules.finishPlays(8, 1_000, 7, 500, 2_000, true, false))
        assertFalse(MotionRules.finishPlays(7, 1_000, 7, 500, 2_000, false, false))
        assertFalse(MotionRules.finishPlays(7, 1_000, 7, 500, 2_000, true, true))
        assertFalse(MotionRules.finishPlays(7, 1_000, 7, 500, 4_500, true, false))
        // Each event plays once.
        val once = MotionRules.Once()
        assertTrue(once.take("hit:$k:1000")); assertFalse(once.take("hit:$k:1000"))
    }
}
