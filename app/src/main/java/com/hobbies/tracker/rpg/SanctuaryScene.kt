package com.hobbies.tracker.rpg

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import com.hobbies.tracker.rpg.SanctuaryLayout.Demo
import com.hobbies.tracker.rpg.SanctuaryLayout.Family
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * P6-07p sanctuary proof (design `reports/P6-05-07_design.md` §3.5): the sanctuary, the memorial and the expedition
 * grounds, drawn on the P6-05p village renderer ([VillageScene]: the same sky, ridges, light rays, motes, weather,
 * blurred foreground, warm grade and vignette, the same camera, parallax and hero). This file adds only each place's
 * middle strip (code-drawn shrines, stones, camp and gate; free, nothing new painted) and its figures: the puppet
 * companions of P5-08p/P5-08a ([CompanionPainter], painted lab pieces when the Hobbies Test has them, hue-shifted per
 * companion so hundreds don't look alike). Hobbies Test only; nothing is saved, paid, synced or sent.
 */
object SanctuaryScene {
    enum class View(val label: String) { SANCTUARY("Sanctuary"), GROUNDS("Expedition grounds"), MEMORIAL("Memorial") }

    /** What the last frame drew (the Hobbies Test hook reads it): companions drawn and skipped off screen. */
    @Volatile var lastDrawn: Int = 0; private set
    @Volatile var lastCulled: Int = 0; private set

    private val GROUND = VillageScene.GROUND_TOP

    fun build(ctx: Context, wPx: Int, view: View, sky: String, style: SceneStyle, all: List<Demo>, trips: List<SanctuaryLayout.Trip>): VillageScene.Layers {
        val strip = when (view) {
            View.SANCTUARY -> VillageScene.Strip({ c, s, _ -> sanctuary(c, s, all) }, Family.entries.flatMap { f ->
                val x = SanctuaryLayout.areaX(f); listOf(floatArrayOf(x - 95f, GROUND - 74f, 46f), floatArrayOf(x + 95f, GROUND - 74f, 46f))
            })
            View.MEMORIAL -> {
                val stones = SanctuaryLayout.memorial(all).take(SanctuaryLayout.STONES)
                VillageScene.Strip({ c, s, _ -> memorial(c, s, stones) }, stones.indices.map { floatArrayOf(SanctuaryLayout.stoneX(it) + 18f, GROUND + 14f, 30f) })
            }
            View.GROUNDS -> {
                val gate = runCatching { ctx.assets.open(VillageScene.GATE_ASSET).use { BitmapFactory.decodeStream(it) } }.getOrNull()
                VillageScene.Strip({ c, s, _ -> grounds(c, s, gate); gate?.recycle() },
                    listOf(floatArrayOf(SanctuaryLayout.CAMP_X + 90f, GROUND + 10f, 130f)) + listOf(760f, 1160f, 1560f).map { floatArrayOf(it, VillageScene.LANTERN_TOP + 8f, 55f) })
            }
        }
        return VillageScene.build(ctx, wPx, sky, homeTier = 5, gateLocked = false, style = style, strip = strip)
    }

    // ---- Strips (drawn once, in world units) ---------------------------------------------------------------------

    private fun hue(f: Family, s: Float, v: Float) = CompanionRig.hsv(f.hue, s, v)

    private fun sanctuary(c: Canvas, sky: String, all: List<Demo>) {
        val night = sky == "night"
        VillageScene.ground(c, night, java.util.Random(6071L))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // Blossom trees on the borders between areas (behind everything).
        val r = java.util.Random(6072L)
        for (i in 0..Family.entries.size) tree(c, i * SanctuaryLayout.AREA_W, GROUND + 6f, if (i % 2 == 0) 0xFFF2B6C8.toInt() else 0xFFE9D7A0.toInt(), night, r)
        for (f in Family.entries) {
            val x = SanctuaryLayout.areaX(f)
            // The dais: a round stone platform the finished companions stand on.
            p.shader = LinearGradient(0f, GROUND + 2f, 0f, GROUND + 36f, if (night) 0xFF4C4A5C.toInt() else 0xFFA79E8C.toInt(), if (night) 0xFF25222E.toInt() else 0xFF5E564A.toInt(), Shader.TileMode.CLAMP)
            c.drawOval(RectF(x - 132f, GROUND + 4f, x + 132f, GROUND + 36f), p)
            p.shader = null
            p.color = if (night) 0x55A8A0C8 else 0x66FFF4DC
            c.drawOval(RectF(x - 120f, GROUND + 6f, x + 120f, GROUND + 22f), p)
            // The shrine: two pillars, a sweeping roof beam, a banner in the family's colour with its emblem.
            val wood = hue(f, 0.55f, if (night) 0.32f else 0.48f)
            p.color = wood
            c.drawRect(x - 101f, GROUND - 118f, x - 89f, GROUND + 14f, p)
            c.drawRect(x + 89f, GROUND - 118f, x + 101f, GROUND + 14f, p)
            val roof = Path().apply {
                moveTo(x - 132f, GROUND - 112f); quadTo(x, GROUND - 126f, x + 132f, GROUND - 112f)
                lineTo(x + 140f, GROUND - 124f); quadTo(x, GROUND - 146f, x - 140f, GROUND - 124f); close()
            }
            p.color = if (night) 0xFF241A22.toInt() else 0xFF3A2A26.toInt(); c.drawPath(roof, p)
            p.color = wood; c.drawRect(x - 112f, GROUND - 100f, x + 112f, GROUND - 93f, p)
            p.shader = LinearGradient(0f, GROUND - 92f, 0f, GROUND - 22f, hue(f, 0.6f, 0.78f), hue(f, 0.7f, 0.42f), Shader.TileMode.CLAMP)
            c.drawPath(Path().apply { moveTo(x - 24f, GROUND - 93f); lineTo(x + 24f, GROUND - 93f); lineTo(x + 24f, GROUND - 26f); lineTo(x, GROUND - 16f); lineTo(x - 24f, GROUND - 26f); close() }, p)
            p.shader = null
            emblem(c, f, x, GROUND - 62f, 0xFFFFF1D6.toInt())
            // Hanging lanterns on the pillars (glows added per frame at dusk and night).
            for (sx in listOf(-95f, 95f)) {
                p.color = 0xFF2A1E1A.toInt(); c.drawRect(x + sx - 0.8f, GROUND - 93f, x + sx + 0.8f, GROUND - 82f, p)
                p.color = if (night || sky == "dusk") 0xFFFFC77A.toInt() else 0xFFD9B98A.toInt()
                c.drawRoundRect(RectF(x + sx - 7f, GROUND - 82f, x + sx + 7f, GROUND - 66f), 5f, 5f, p)
            }
            // Stepping stones in front where the front-slot companions stand.
            p.color = if (night) 0xFF3E3A48.toInt() else 0xFF8E826E.toInt()
            for (s in 3 until SanctuaryLayout.ON_SCREEN) {
                val (dx, lane) = SanctuaryLayout.slot(s)
                val y = VillageMotion.laneY(lane)
                c.drawOval(RectF(x + dx - 26f, y - 5f, x + dx + 26f, y + 5f), p)
            }
            // An empty area still looks cared for: a small offering bowl instead of companions.
            if (SanctuaryLayout.residents(all, f).isEmpty()) {
                p.color = 0xFF6E5A45.toInt(); c.drawOval(RectF(x - 14f, GROUND + 8f, x + 14f, GROUND + 16f), p)
            }
        }
    }

    /** A family's emblem, drawn simply at (x, y), about 30 units wide (code-drawn; a painted set can replace it later). */
    private fun emblem(c: Canvas, f: Family, x: Float, y: Float, col: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.STROKE; strokeWidth = 3f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        when (f) {
            Family.GAMES -> { c.drawRoundRect(RectF(x - 14f, y - 8f, x + 14f, y + 8f), 6f, 6f, p); c.drawLine(x - 9f, y, x - 3f, y, p); c.drawLine(x - 6f, y - 3f, x - 6f, y + 3f, p); c.drawPoint(x + 7f, y - 2f, p); c.drawPoint(x + 4f, y + 2f, p) }
            Family.AUDIOBOOKS -> { c.drawArc(RectF(x - 12f, y - 12f, x + 12f, y + 12f), 180f, 180f, false, p); c.drawRect(x - 13f, y, x - 8f, y + 9f, p); c.drawRect(x + 8f, y, x + 13f, y + 9f, p) }
            Family.MANGA -> { c.drawRoundRect(RectF(x - 13f, y - 10f, x + 13f, y + 5f), 7f, 7f, p); c.drawLine(x - 4f, y + 5f, x - 9f, y + 11f, p) }
            Family.ANIME -> { val s = Path(); for (i in 0 until 10) { val a = Math.PI * i / 5 - Math.PI / 2; val rr = if (i % 2 == 0) 13f else 5.5f; val px = x + (cos(a) * rr).toFloat(); val py = y + (sin(a) * rr).toFloat(); if (i == 0) s.moveTo(px, py) else s.lineTo(px, py) }; s.close(); c.drawPath(s, p) }
            Family.SERIES -> { c.drawRoundRect(RectF(x - 14f, y - 9f, x + 14f, y + 7f), 3f, 3f, p); c.drawLine(x - 6f, y + 11f, x + 6f, y + 11f, p) }
            Family.BOOKS -> { c.drawLine(x, y - 8f, x, y + 9f, p); c.drawPath(Path().apply { moveTo(x, y - 8f); quadTo(x - 8f, y - 11f, x - 14f, y - 7f); lineTo(x - 14f, y + 9f); quadTo(x - 8f, y + 6f, x, y + 9f); quadTo(x + 8f, y + 6f, x + 14f, y + 9f); lineTo(x + 14f, y - 7f); quadTo(x + 8f, y - 11f, x, y - 8f) }, p) }
        }
    }

    /** A soft round tree: dark trunk, canopy blobs, blossoms (night: darker, fewer colours). */
    private fun tree(c: Canvas, x: Float, ground: Float, blossom: Int, night: Boolean, r: java.util.Random) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = if (night) 0xFF1A1418.toInt() else 0xFF3E2C24.toInt()
        c.drawPath(Path().apply { moveTo(x - 6f, ground); lineTo(x - 3f, ground - 120f); lineTo(x + 3f, ground - 120f); lineTo(x + 7f, ground); close() }, p)
        repeat(9) {
            val bx = x + (r.nextFloat() - 0.5f) * 90f; val by = ground - 128f + (r.nextFloat() - 0.5f) * 50f; val rr = 22f + r.nextFloat() * 18f
            p.color = if (night) 0xFF1E2A26.toInt() else Color.rgb(60 + r.nextInt(30), 92 + r.nextInt(30), 52 + r.nextInt(20))
            c.drawCircle(bx, by, rr, p)
        }
        repeat(46) {
            val bx = x + (r.nextFloat() - 0.5f) * 110f; val by = ground - 128f + (r.nextFloat() - 0.5f) * 70f
            p.color = blossom; p.alpha = if (night) 90 else 210
            c.drawCircle(bx, by, 2.2f + r.nextFloat() * 2f, p)
        }
        p.alpha = 255
    }

    private val engrave = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 8.5f; isFakeBoldText = true }

    private fun memorial(c: Canvas, sky: String, stones: List<Demo>) {
        val night = sky == "night" || sky == "dusk"
        VillageScene.ground(c, night, java.util.Random(6073L))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = java.util.Random(6074L)
        // A low mossy wall along the back and two weeping trees.
        p.shader = LinearGradient(0f, GROUND - 22f, 0f, GROUND + 6f, if (night) 0xFF3A3A46.toInt() else 0xFF8A8272.toInt(), if (night) 0xFF1C1C24.toInt() else 0xFF4E4A40.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, GROUND - 22f, VillageMotion.STRIP_W, GROUND + 6f, p); p.shader = null
        p.color = if (night) 0x66405A44 else 0x995A7A48.toInt()
        repeat(160) { c.drawCircle(r.nextFloat() * VillageMotion.STRIP_W, GROUND - 22f + r.nextFloat() * 6f, 3f + r.nextFloat() * 4f, p) }
        for (tx in listOf(70f, 1080f, 2100f)) willow(c, tx, GROUND - 4f, night, r)
        // One stele per remembered fall (newest first, west to east): name engraved, a candle at its foot.
        for ((i, d) in stones.withIndex()) {
            val x = SanctuaryLayout.stoneX(i)
            val top = GROUND - 66f + (i % 3) * 5f
            p.shader = LinearGradient(x - 22f, 0f, x + 22f, 0f, if (night) 0xFF5E5C6C.toInt() else 0xFFB7AFA2.toInt(), if (night) 0xFF2C2A36.toInt() else 0xFF6C665C.toInt(), Shader.TileMode.CLAMP)
            c.drawPath(Path().apply { moveTo(x - 21f, GROUND + 18f); lineTo(x - 21f, top + 14f); quadTo(x, top - 8f, x + 21f, top + 14f); lineTo(x + 21f, GROUND + 18f); close() }, p)
            p.shader = null
            engrave.color = if (night) 0xFF1A1820.toInt() else 0xFF3C3832.toInt()
            c.drawText(d.name.substringBefore(' '), x, top + 26f, engrave)
            // The family's mark under the name.
            p.color = hue(d.family, 0.4f, if (night) 0.5f else 0.62f); c.drawCircle(x, top + 38f, 3.4f, p)
            // Candle: lit warm for a companion that came back, pale for one that fell.
            p.color = 0xFFEDE3CF.toInt(); c.drawRect(x + 15f, GROUND + 6f, x + 21f, GROUND + 18f, p)
            p.color = if (d.state == SanctuaryLayout.State.REVIVED) 0xFFFFC266.toInt() else 0xFFFFE9B8.toInt()
            c.drawOval(RectF(x + 15.5f, GROUND - 1f, x + 20.5f, GROUND + 7f), p)
            if (d.state == SanctuaryLayout.State.REVIVED) {
                // A flower at the stone: it came back (the stone stays, nothing is removed).
                p.color = 0xFF3E6B3A.toInt(); c.drawRect(x - 12.6f, GROUND + 4f, x - 11.4f, GROUND + 18f, p)
                p.color = 0xFFF6C7DA.toInt(); for (k in 0 until 5) { val a = k * 72.0 * Math.PI / 180; c.drawCircle(x - 12f + (cos(a) * 3.2f).toFloat(), GROUND + 3f + (sin(a) * 3.2f).toFloat(), 2.4f, p) }
                p.color = 0xFFFFE08A.toInt(); c.drawCircle(x - 12f, GROUND + 3f, 1.6f, p)
            }
        }
        // Stone lanterns between the stones.
        for (lx in listOf(30f, 1010f, 2030f)) {
            p.color = if (night) 0xFF4A4856.toInt() else 0xFF9A927F.toInt()
            c.drawRect(lx - 4f, GROUND - 6f, lx + 4f, GROUND + 18f, p); c.drawRect(lx - 11f, GROUND - 22f, lx + 11f, GROUND - 6f, p)
            c.drawPath(Path().apply { moveTo(lx - 15f, GROUND - 22f); lineTo(lx, GROUND - 34f); lineTo(lx + 15f, GROUND - 22f); close() }, p)
            p.color = 0xFFFFD08A.toInt(); c.drawRect(lx - 5f, GROUND - 19f, lx + 5f, GROUND - 9f, p)
        }
    }

    private fun willow(c: Canvas, x: Float, ground: Float, night: Boolean, r: java.util.Random) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        p.color = if (night) 0xFF161216.toInt() else 0xFF3A2A22.toInt(); p.strokeWidth = 9f
        c.drawLine(x, ground, x + 4f, ground - 140f, p)
        p.strokeWidth = 1.6f
        repeat(70) {
            val sx = x + (r.nextFloat() - 0.5f) * 120f; val sy = ground - 150f + r.nextFloat() * 20f
            p.color = if (night) 0xAA1E3028.toInt() else Color.argb(220, 80 + r.nextInt(30), 120 + r.nextInt(30), 70)
            c.drawPath(Path().apply { moveTo(x + 4f, ground - 140f); quadTo(sx, sy - 10f, sx + (r.nextFloat() - 0.5f) * 10f, sy + 70f + r.nextFloat() * 50f) }, p)
        }
    }

    private fun grounds(c: Canvas, sky: String, gate: android.graphics.Bitmap?) {
        val night = sky == "night"
        val dark = night || sky == "dusk"
        VillageScene.ground(c, night, java.util.Random(6075L))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val camp = SanctuaryLayout.CAMP_X
        // The region gate at the east end (the P4-10 lab region picture on the Hobbies Test, a torii otherwise).
        val gx = SanctuaryLayout.GATE_X
        if (gate != null) {
            val ww = 470f; val hh = gate.height * ww / gate.width
            c.drawBitmap(gate, null, RectF(gx - ww / 2, GROUND + 40f - hh, gx + ww / 2, GROUND + 40f), Paint(Paint.FILTER_BITMAP_FLAG))
        } else VillageScene.torii(c, gx, GROUND + 40f, false)
        // Tent and notice board at the camp.
        p.color = if (night) 0xFF3A3040.toInt() else 0xFF8C6A4A.toInt()
        c.drawPath(Path().apply { moveTo(camp - 150f, GROUND + 20f); lineTo(camp - 95f, GROUND - 58f); lineTo(camp - 40f, GROUND + 20f); close() }, p)
        p.color = if (night) 0xFF1A141C.toInt() else 0xFF4A3424.toInt()
        c.drawPath(Path().apply { moveTo(camp - 108f, GROUND + 20f); lineTo(camp - 95f, GROUND - 22f); lineTo(camp - 82f, GROUND + 20f); close() }, p)
        p.color = 0xFF4A3426.toInt()
        c.drawRect(camp - 232f, GROUND - 50f, camp - 226f, GROUND + 20f, p); c.drawRect(camp - 186f, GROUND - 50f, camp - 180f, GROUND + 20f, p)
        p.color = if (night) 0xFF5A4A3A.toInt() else 0xFFB89A6C.toInt(); c.drawRect(camp - 240f, GROUND - 66f, camp - 172f, GROUND - 26f, p)
        p.color = 0xFFEDE0C4.toInt()
        for (k in 0 until 4) c.drawRect(camp - 234f + (k % 2) * 32f, GROUND - 61f + (k / 2) * 18f, camp - 210f + (k % 2) * 32f, GROUND - 47f + (k / 2) * 18f, p)
        // The campfire's stones and logs (its flames move per frame).
        p.color = 0xFF5A524C.toInt(); for (k in 0 until 7) c.drawCircle(camp + 70f + k * 6.5f, GROUND + 18f - (if (k in 2..4) 2f else 0f), 4.4f, p)
        p.color = 0xFF3A2418.toInt(); c.drawRect(camp + 74f, GROUND + 9f, camp + 106f, GROUND + 14f, p)
        // A signpost pointing east to the six regions.
        p.color = 0xFF4A3426.toInt(); c.drawRect(camp + 196f, GROUND - 70f, camp + 202f, GROUND + 20f, p)
        for ((k, f) in Family.entries.withIndex()) {
            val y = GROUND - 66f + k * 11f
            p.color = hue(f, 0.45f, if (dark) 0.45f else 0.7f)
            c.drawPath(Path().apply { moveTo(camp + 202f, y); lineTo(camp + 236f, y); lineTo(camp + 243f, y + 4.5f); lineTo(camp + 236f, y + 9f); lineTo(camp + 202f, y + 9f); close() }, p)
        }
        // Lantern posts along the trail, cairns and a few rocks.
        for (lx in listOf(760f, 1160f, 1560f)) VillageScene.lanternPost(c, lx, dark)
        val r = java.util.Random(6076L)
        p.color = if (night) 0xFF4A4654.toInt() else 0xFF8A8070.toInt()
        repeat(14) { val x = 600f + r.nextFloat() * 1200f; c.drawOval(RectF(x, GROUND + 8f, x + 18f + r.nextFloat() * 20f, GROUND + 20f), p) }
        for (cx in listOf(960f, 1380f)) for (k in 0 until 4) c.drawOval(RectF(cx - 12f + k * 1.5f, GROUND - 4f - k * 9f, cx + 12f - k * 1.5f, GROUND + 6f - k * 9f), p)
    }

    // ---- Figures (drawn per frame) -------------------------------------------------------------------------------

    private val layerPaint = Paint()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFFF3E6CF.toInt() }
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB0140E1C.toInt() }
    private val flame = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val hues = HashMap<Int, ColorMatrixColorFilter>()

    /** The memorial look for a fallen companion: no colour, darker, a cool tint (P5-09: still pose, dimmed). */
    private val dimFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
        0.17f, 0.34f, 0.06f, 0f, 22f,
        0.17f, 0.34f, 0.06f, 0f, 26f,
        0.19f, 0.38f, 0.07f, 0f, 44f,
        0f, 0f, 0f, 0.62f, 0f,
    )))

    /** A hue rotation by [deg] degrees (keeps brightness): the two painted creatures, recoloured per companion. */
    fun hueMatrix(deg: Float): FloatArray {
        val a = Math.toRadians(deg.toDouble()); val cs = cos(a).toFloat(); val sn = sin(a).toFloat()
        val lr = 0.213f; val lg = 0.715f; val lb = 0.072f
        return floatArrayOf(
            lr + cs * (1 - lr) + sn * -lr, lg + cs * -lg + sn * -lg, lb + cs * -lb + sn * (1 - lb), 0f, 0f,
            lr + cs * -lr + sn * 0.143f, lg + cs * (1 - lg) + sn * 0.140f, lb + cs * -lb + sn * -0.283f, 0f, 0f,
            lr + cs * -lr + sn * -(1 - lr), lg + cs * -lg + sn * lg, lb + cs * (1 - lb) + sn * lb, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** The hue turn (degrees, in 12 steps) a companion's painted pieces get, from its seed: same companion, same colours. */
    fun hueTurn(seed: Long): Int = Math.floorMod(seed ushr 17, 12L).toInt() * 30

    /** One figure to draw, sorted by its feet (lane) so nearer figures cover farther ones. */
    private class Fig(val feet: Float, val draw: (Canvas) -> Unit)

    /**
     * Paints one demo companion with its feet at world ([x], lane) for camera [cam]. [dim] = the memorial look. With
     * [painted] and the lab pieces present, the painted pieces are used (hue-turned per companion), else code-drawn.
     */
    private fun creature(c: Canvas, L: VillageScene.Layers, d: Demo, x: Float, lane: Float, cam: Float, action: CompanionAction, t: Float, facing: Float, painted: Boolean, dim: Boolean) {
        val k = L.k
        val pose0 = CompanionRig.pose(d.plan, action, t + Math.floorMod(d.seed, 97L) * 0.13f)
        val pose = pose0.copy(dx = 0f, facing = facing, zzz = pose0.zzz && !dim)
        val unit = VillageMotion.HERO_H * k * 0.40f * VillageMotion.laneScale(lane) * (if (d.plan == BodyPlan.BIRD) 0.85f else 1f)
        val pieces = if (painted && CompanionArt.ready) CompanionArt.piecesFor(d.plan, d.form, CompanionArt.FORMS) else null
        val filter = when {
            dim -> dimFilter
            pieces != null -> hueTurn(d.seed).let { h -> if (h == 0) null else hues.getOrPut(h) { ColorMatrixColorFilter(ColorMatrix(hueMatrix(h.toFloat()))) } }
            else -> null
        }
        val sx = (x - cam) * k; val gy = VillageMotion.laneY(lane) * k
        if (filter != null) {
            layerPaint.colorFilter = filter
            bounds.set(sx - unit * 2.6f, gy - unit * 3.2f, sx + unit * 2.6f, gy + unit * 0.6f)
            c.saveLayer(bounds, layerPaint)
        }
        CompanionPainter.draw(c, CompanionRig.look(d.seed), d.plan, CompanionRig.form(d.form.coerceIn(0, 3), 4), pose, sx, gy, unit, L.light.x < 0.5f, painted = pieces)
        if (filter != null) c.restore()
    }

    private fun platePaint(c: Canvas, L: VillageScene.Layers, label: String, x: Float, y: Float, a: Float) {
        val k = L.k
        text.textSize = 11f * k
        val tw = text.measureText(label) + 14f * k
        plate.alpha = (176 * a).roundToInt(); text.alpha = (255 * a).roundToInt()
        bounds.set(x - tw / 2, y - 12f * k, x + tw / 2, y + 5f * k)
        c.drawRoundRect(bounds, 6f * k, 6f * k, plate)
        c.drawText(label, x, y, text)
    }

    /** The figures of [view] for frame [f]: companions, the hero, flames; counts drawn and culled. */
    fun actors(view: View, L: VillageScene.Layers, f: VillageScene.Frame, all: List<Demo>, trips: List<SanctuaryLayout.Trip>, painted: Boolean, still: Boolean): (Canvas) -> Unit = { c ->
        val figs = ArrayList<Fig>()
        var drawn = 0; var culled = 0
        val cam = f.cam; val t = f.t
        val night = L.sky == "night"
        fun add(x: Float, lane: Float, half: Float = 70f, draw: (Canvas) -> Unit) {
            if (!VillageMotion.visible(x, half, cam)) { culled++; return }
            drawn++; figs.add(Fig(VillageMotion.laneY(lane), draw))
        }
        when (view) {
            View.SANCTUARY -> for (fam in Family.entries) {
                val res = SanctuaryLayout.residents(all, fam)
                val show = SanctuaryLayout.rotation(res.size, if (still) 0f else t)
                culled += res.size - show.count()
                for ((slot, i) in show.withIndex()) {
                    val d = res[i]
                    val (dx, lane) = SanctuaryLayout.slot(slot)
                    val x = SanctuaryLayout.areaX(fam) + dx
                    val action = when {
                        night -> CompanionAction.SLEEP
                        slot == 0 && !still && ((t / 6f).toInt() + i) % 4 == 0 -> CompanionAction.SIGNATURE
                        else -> CompanionAction.IDLE
                    }
                    val facing = if (dx > 0f) -1f else 1f
                    add(x, lane) { cc -> creature(cc, L, d, x, lane, cam, action, if (still) 0f else t, facing, painted, dim = false) }
                }
            }
            View.MEMORIAL -> {
                val stones = SanctuaryLayout.memorial(all).take(SanctuaryLayout.STONES)
                culled += SanctuaryLayout.memorial(all).size - stones.size
                for ((i, d) in stones.withIndex()) {
                    // A fallen companion rests, dimmed and still, before its stone; one that came back is with the hero (its stone stays).
                    if (d.state != SanctuaryLayout.State.FALLEN) continue
                    val x = SanctuaryLayout.stoneX(i) - 4f
                    add(x, 0.12f) { cc -> creature(cc, L, d, x, 0.12f, cam, CompanionAction.SLEEP, 0f, 1f, painted, dim = true) }
                }
            }
            View.GROUNDS -> {
                val walking = trips.filter { !it.undone }.take(SanctuaryLayout.WALKING)
                for ((i, tr) in walking.withIndex()) {
                    val leg = SanctuaryLayout.leg(i, if (still) i * 4f else t)
                    if (!leg.shown) { culled++; continue }
                    val lane = 0.18f + 0.14f * (i % 5)
                    val d = tr.companion
                    val action = if (leg.walking) CompanionAction.WALK else if (night) CompanionAction.SLEEP else CompanionAction.IDLE
                    add(leg.x, lane) { cc ->
                        // The rig's own walk strolls back and forth; here the path moves it, so only the legs move.
                        creature(cc, L, d, leg.x, lane, cam, action, if (still) 0f else t, leg.facing, painted, dim = false)
                        if (leg.homeward) {
                            // Carrying its gift home: a small glowing orb above it (the gift itself was frozen and paid once, long ago).
                            val gx = (leg.x - cam) * L.k; val gy = (VillageMotion.laneY(lane) - 62f - 3f * sin(t * 3f + i)) * L.k
                            val s = 13f * L.k
                            glowPaint.alpha = 220; bounds.set(gx - s, gy - s, gx + s, gy + s); cc.drawBitmap(L.mote, null, bounds, glowPaint)
                        }
                    }
                }
                // The campfire's flames (still: one frozen flicker).
                val fx = SanctuaryLayout.CAMP_X + 90f
                add(fx, 0.02f) { cc ->
                    val k = L.k; val tt = if (still) 0f else t
                    val bx = (fx - cam) * k; val by = (GROUND + 10f) * k
                    for (j in 0 until 3) {
                        val h = (26f - j * 7f + 4f * sin(tt * 9f + j * 2f)) * k; val w = (12f - j * 3f) * k
                        flame.color = intArrayOf(0xFFFF7A2A.toInt(), 0xFFFFB040.toInt(), 0xFFFFE9A0.toInt())[j]
                        cc.drawPath(Path().apply { moveTo(bx - w, by); quadTo(bx - w * 0.6f, by - h * 0.6f, bx + 2f * k * sin(tt * 7f + j), by - h); quadTo(bx + w * 0.6f, by - h * 0.6f, bx + w, by); close() }, flame)
                    }
                    val s = 70f * k * (0.9f + 0.1f * sin(tt * 6f))
                    glowPaint.alpha = 160; bounds.set(bx - s, by - s * 0.8f, bx + s, by + s * 0.6f); cc.drawBitmap(L.mote, null, bounds, glowPaint)
                }
            }
        }
        add(f.hero.x, (VillageMotion.HERO_Y - VillageMotion.LANE_BACK) / (VillageMotion.LANE_FRONT - VillageMotion.LANE_BACK)) { cc -> VillageScene.hero(cc, L, f) }
        figs.sortBy { it.feet }
        for (g in figs) g.draw(c)
        lastDrawn = drawn; lastCulled = culled
    }

    /** Name plates: area names (sanctuary), the stone nearest the hero (memorial), camp and gate (grounds). */
    fun overlay(view: View, L: VillageScene.Layers, f: VillageScene.Frame, all: List<Demo>): (Canvas) -> Unit = { c ->
        val k = L.k; val cam = f.cam
        fun near(x: Float, reach: Float = 160f) = (1f - (kotlin.math.abs(x - f.hero.x) - reach) / 100f).coerceIn(0f, 1f)
        when (view) {
            View.SANCTUARY -> for (fam in Family.entries) {
                val x = SanctuaryLayout.areaX(fam)
                if (!VillageMotion.visible(x, 90f, cam)) continue
                val n = SanctuaryLayout.residents(all, fam).size
                platePaint(c, L, if (n > SanctuaryLayout.ON_SCREEN) "${fam.label} · $n" else fam.label, (x - cam) * k, (GROUND - 152f) * k, 1f)
            }
            View.MEMORIAL -> {
                val stones = SanctuaryLayout.memorial(all).take(SanctuaryLayout.STONES)
                val i = SanctuaryLayout.stoneAt(f.hero.x, stones.size)
                if (i >= 0) {
                    val d = stones[i]
                    val label = if (d.state == SanctuaryLayout.State.REVIVED) "${d.name} · came back" else d.name
                    platePaint(c, L, label, (SanctuaryLayout.stoneX(i) - cam) * k, (GROUND - 80f) * k, 1f)
                }
            }
            View.GROUNDS -> {
                for ((x, label) in listOf(SanctuaryLayout.CAMP_X - 100f to "Camp", SanctuaryLayout.GATE_X to "Region gate")) {
                    val a = near(x); if (a <= 0f || !VillageMotion.visible(x, 90f, cam)) continue
                    platePaint(c, L, label, (x - cam) * k, (GROUND - 96f) * k, a)
                }
            }
        }
    }
}
