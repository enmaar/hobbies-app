package com.hobbies.tracker.rpg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.max
import kotlin.math.min

/**
 * Draws the hero standing next to their home, as one picture for the hero screen and the widget.
 * Gear gets brighter and more ornate with each tier; the home grows from a straw hut into a sky castle.
 * When a day was missed, the home shows cracks and smoke until you're active again.
 */
object HeroArt {
    private val tierGlow = intArrayOf(
        0xFF9A8F80.toInt(), 0xFFB0B7C3.toInt(), 0xFFD5DCE6.toInt(), 0xFF6FB7FF.toInt(), 0xFF7DF0C8.toInt(),
        0xFFB57BFF.toInt(), 0xFFFF7AB6.toInt(), 0xFFFFB454.toInt(), 0xFFFFE08A.toInt(), 0xFFFFFFFF.toInt(),
    )
    private val armorColor = intArrayOf(
        0xFF6E5B4A.toInt(), 0xFF8B5E3C.toInt(), 0xFF7A5230.toInt(), 0xFF8E96A3.toInt(), 0xFF9EA7B5.toInt(),
        0xFFC3CCD8.toInt(), 0xFF4C6FD6.toInt(), 0xFF5ED0C6.toInt(), 0xFF2EA36B.toInt(), 0xFFF2E6B8.toInt(),
    )

    /** Which sky to show: dawn 5-7, day 8-16, dusk 17-19, night otherwise. */
    fun skyFor(hour: Int): String = when (hour) { in 5..7 -> "dawn"; in 8..16 -> "day"; in 17..19 -> "dusk"; else -> "night" }
    fun currentSky(): String = skyFor(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))

    /**
     * Paints the scene. With [ctx] it uses the painted art in assets/hero (background per time of day,
     * one house picture per home level, and for classes that have art a body per armour look with the
     * weapon laid over the raised fist). Anything without art falls back to the simple drawn version.
     */
    fun render(
        ctx: Context?, h: Hero, w: Int = 720, ht: Int = 400, frame: Int? = null, sky: String = currentSky(), withWeapon: Boolean = true,
        parts: Int = ALL, heroShadow: Boolean = true,
        /** P5-04a: the shown universal hero's scene figure (one whole-body picture at the Monk's place), or null = class look. */
        figure: Bitmap? = null,
    ): Bitmap {
        val bmp = Bitmap.createBitmap(w, ht, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val art = ctx?.let { HeroArtAssets.get(it) }
        val bg = art?.background(sky)
        val houseImg = art?.house(h.state.home)
        val heroArt = h.cls?.let { art?.hero(it) }

        val ground = if (bg != null) ht * 0.90f else ht * 0.80f
        if (parts and BACKGROUND != 0) { if (bg != null) drawCover(c, p, bg, w, ht) else drawSky(c, p, h, w, ht, ground) }

        if (parts and HOME != 0) {
            if (houseImg != null) drawHomeImage(c, p, houseImg, h.state.home, h.homeDamaged, w, ht, ground)
            else drawHome(c, p, h.state.home, h.homeDamaged, w * 0.70f, ground, ht * 0.62f)
        }

        if (parts and HERO != 0) {
            // P5-05a (D203): an earned, worn aura: a soft still glow behind the hero (drawn in code; no motion, no stats).
            auraOf(h)?.let { a -> drawAura(c, p, a, heroFeet(ctx, h, w, ht, sky, figure != null)) }
            if (figure != null) drawFigure(c, p, figure, w, ht, ground, heroShadow)
            else if (heroArt != null) drawHeroImage(c, p, h, heroArt, w, ht, ground, withWeapon, heroShadow)
            else drawHero(c, p, h, w * 0.30f, ground, ht * 0.56f)
        }

        // A frame for each completed sticker set.
        if (parts and FRAME != 0) frame?.let {
            p.style = Paint.Style.STROKE; p.strokeWidth = 10f * w / 720f; p.color = it
            c.drawRoundRect(RectF(5f, 5f, w - 5f, ht - 5f), 36f * w / 720f, 36f * w / 720f, p)
            p.style = Paint.Style.FILL
        }
        return bmp
    }

    /** P5-05a: the worn aura (earned ones only), or null. */
    fun auraOf(h: Hero): String? = h.state.wardrobe.shown[Wardrobe.AURA]?.takeIf { it in h.state.wardrobe.earned && h.state.wardrobe.v > 0 }

    private fun drawAura(c: Canvas, p: Paint, aura: String, feet: FloatArray) {
        val (x, ground, tall) = Triple(feet[0], feet[1], feet[2])
        val col = if (aura == Wardrobe.AURA_EMBER) 0xFFFF8A3C.toInt() else 0xFFFFD27A.toInt()
        val cy = ground - tall * 0.45f
        val r = tall * 0.6f
        val old = p.shader
        p.shader = android.graphics.RadialGradient(x, cy, r, intArrayOf((col and 0x00FFFFFF) or 0x66000000, (col and 0x00FFFFFF) or 0x22000000, 0), floatArrayOf(0f, 0.6f, 1f), android.graphics.Shader.TileMode.CLAMP)
        c.drawCircle(x, cy, r, p)
        p.shader = old
    }

    /** D146: [render] can paint one layer at a time (on a see-through picture) for the living scene. */
    const val BACKGROUND = 1
    const val HOME = 2
    const val HERO = 4
    const val FRAME = 8
    const val ALL = BACKGROUND or HOME or HERO or FRAME

    /** D146: where the hero stands in a [render] of [w] x [ht]: feet x, ground y, and the hero's height. */
    fun heroFeet(ctx: Context?, h: Hero, w: Int, ht: Int, sky: String, figure: Boolean = false): FloatArray {
        val art = ctx?.let { HeroArtAssets.get(it) }
        val painted = figure || h.cls?.let { art?.hero(it) } != null
        val ground = if (art?.background(sky) != null) ht * 0.90f else ht * 0.80f
        return if (painted) floatArrayOf(w * 0.24f, ground + ht * 0.01f, ht * 0.74f) else floatArrayOf(w * 0.30f, ground, ht * 0.56f)
    }

    private fun drawCover(c: Canvas, p: Paint, b: Bitmap, w: Int, ht: Int) {
        val s = max(w / b.width.toFloat(), ht / b.height.toFloat())
        val dw = b.width * s; val dh = b.height * s
        c.drawBitmap(b, null, RectF((w - dw) / 2, (ht - dh) / 2, (w + dw) / 2, (ht + dh) / 2), p)
    }

    private fun drawHomeImage(c: Canvas, p: Paint, b: Bitmap, level: Int, damaged: Boolean, w: Int, ht: Int, ground: Float) {
        var s = ht * (0.50f + level * 0.03f) / b.height // grows with every upgrade
        if (b.width * s > w * 0.58f) s = w * 0.58f / b.width
        val bw = b.width * s; val bh = b.height * s
        val bottom = ground - if (level >= 9) ht * 0.04f else 0f // the sky castle floats
        val r = RectF(w * 0.68f - bw / 2, bottom - bh, w * 0.68f + bw / 2, bottom)
        if (damaged) {
            // Dimmed and greyed, with cracks and smoke, until you're active again.
            val cm = ColorMatrix().apply { setSaturation(0.35f) }
            cm.postConcat(ColorMatrix().apply { setScale(0.62f, 0.6f, 0.66f, 1f) })
            p.colorFilter = ColorMatrixColorFilter(cm)
            c.drawBitmap(b, null, r, p)
            p.colorFilter = null
            p.color = 0xCC1A1420.toInt(); p.strokeWidth = bw * 0.012f; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
            c.drawPath(Path().apply { moveTo(r.left + bw * 0.30f, r.top + bh * 0.45f); lineTo(r.left + bw * 0.36f, r.top + bh * 0.58f); lineTo(r.left + bw * 0.31f, r.top + bh * 0.68f); lineTo(r.left + bw * 0.37f, r.top + bh * 0.82f) }, p)
            c.drawPath(Path().apply { moveTo(r.left + bw * 0.72f, r.top + bh * 0.50f); lineTo(r.left + bw * 0.66f, r.top + bh * 0.64f); lineTo(r.left + bw * 0.73f, r.top + bh * 0.76f) }, p)
            p.style = Paint.Style.FILL
            for (i in 0..5) { p.color = Color.argb(120 - i * 16, 110, 108, 120); c.drawCircle(r.left + bw * 0.55f + i * bw * 0.025f, r.top + bh * 0.15f - i * bh * 0.11f, bh * (0.06f + i * 0.025f), p) }
        } else c.drawBitmap(b, null, r, p)
    }

    /**
     * B16: the painted weapon and where it sits in a [render] of size [w] x [ht] (its fist on the hero's raised fist),
     * so the Hero screen can let a new weapon fly into the hand. Null when this class has no painted art.
     */
    class WeaponPose(val bitmap: Bitmap, val matrix: Matrix, val fistX: Float, val fistY: Float)

    fun weaponPose(ctx: Context, h: Hero, w: Int = 720, ht: Int = 400, sky: String = currentSky()): WeaponPose? {
        val art = HeroArtAssets.get(ctx)
        val heroArt = h.cls?.let { art.hero(it) } ?: return null
        val ground = if (art.background(sky) != null) ht * 0.90f else ht * 0.80f
        return placeWeapon(h, heroArt, w, ht, ground)
    }

    private fun placeWeapon(h: Hero, art: HeroArtAssets.ClassArt, w: Int, ht: Int, ground: Float): WeaponPose? {
        val look = when { h.armorTier >= 9 -> 'd'; h.armorTier >= 6 -> 'c'; h.armorTier >= 3 -> 'b'; else -> 'a' }
        val body = art.body(look) ?: return null
        val anchors = art.bodyAnchors(look) ?: return null
        val weapon = art.weapon(h.weaponTier) ?: return null
        val wa = art.weaponAnchors(h.weaponTier) ?: return null
        val bh = ht * 0.74f; val s = bh / body.height; val bw = body.width * s
        val cx = w * 0.24f
        val left = cx - bw / 2; val top = ground + ht * 0.01f - bh
        val fx = left + anchors[0] * s; val fy = top + anchors[1] * s
        val ex = left + anchors[2] * s; val ey = top + anchors[3] * s
        val m = Matrix()
        m.setPolyToPoly(floatArrayOf(wa[0], wa[1], wa[2], wa[3]), 0, floatArrayOf(fx, fy, ex, ey), 0, 2)
        return WeaponPose(weapon, m, fx, fy)
    }

    /**
     * P5-04a (design §3.3): the universal hero as one whole-body figure, at the painted Monk's place and height (feet at
     * x 24 %, 74 % of the height), keeping its own proportions. Gear stays in the gear list; no weapon is laid over it.
     */
    private fun drawFigure(c: Canvas, p: Paint, fig: Bitmap, w: Int, ht: Int, ground: Float, shadow: Boolean) {
        val bh = ht * 0.74f; val s = bh / fig.height.coerceAtLeast(1); val bw = fig.width * s
        val cx = w * 0.24f
        val left = cx - bw / 2; val top = ground + ht * 0.01f - bh
        if (shadow) {
            p.shader = RadialGradient(cx, ground + ht * 0.005f, bw * 0.42f, 0x77000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.save(); c.scale(1f, 0.16f, cx, ground + ht * 0.005f); c.drawCircle(cx, ground + ht * 0.005f, bw * 0.42f, p); c.restore(); p.shader = null
        }
        c.drawBitmap(fig, null, RectF(left, top, left + bw, top + bh), p)
    }

    private fun drawHeroImage(c: Canvas, p: Paint, h: Hero, art: HeroArtAssets.ClassArt, w: Int, ht: Int, ground: Float, withWeapon: Boolean = true, shadow: Boolean = true) {
        val look = when { h.armorTier >= 9 -> 'd'; h.armorTier >= 6 -> 'c'; h.armorTier >= 3 -> 'b'; else -> 'a' }
        val body = art.body(look) ?: return
        val anchors = art.bodyAnchors(look)
        val bh = ht * 0.74f; val s = bh / body.height; val bw = body.width * s
        val cx = w * 0.24f
        val left = cx - bw / 2; val top = ground + ht * 0.01f - bh
        val glow = tierGlow[h.weaponTier]
        // Aura from level 10 on.
        if (h.level >= 10) {
            p.shader = RadialGradient(cx, top + bh * 0.5f, bh * 0.55f, (glow and 0x00FFFFFF) or 0x55000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawCircle(cx, top + bh * 0.5f, bh * 0.55f, p); p.shader = null
        }
        // Soft shadow at the feet (the living scene draws its own, moving one).
        if (shadow) p.shader = RadialGradient(cx, ground + ht * 0.005f, bw * 0.42f, 0x77000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        if (shadow) { c.save(); c.scale(1f, 0.16f, cx, ground + ht * 0.005f); c.drawCircle(cx, ground + ht * 0.005f, bw * 0.42f, p); c.restore(); p.shader = null }
        c.drawBitmap(body, null, RectF(left, top, left + bw, top + bh), p)

        // Weapon over the raised fist: its fist goes on the hero's fist and its cuff runs down the forearm.
        val weapon = art.weapon(h.weaponTier)
        val wa = art.weaponAnchors(h.weaponTier)
        if (withWeapon && weapon != null && anchors != null && wa != null) {
            val fx = left + anchors[0] * s; val fy = top + anchors[1] * s
            val ex = left + anchors[2] * s; val ey = top + anchors[3] * s
            val tx = fx + (ex - fx) * 1.0f; val ty = fy + (ey - fy) * 1.0f
            if (h.weaponTier >= 4) {
                val r = bh * 0.16f
                p.shader = RadialGradient(fx, fy, r, (glow and 0x00FFFFFF) or 0x66000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                c.drawCircle(fx, fy, r, p); p.shader = null
            }
            val m = Matrix()
            m.setPolyToPoly(floatArrayOf(wa[0], wa[1], wa[2], wa[3]), 0, floatArrayOf(fx, fy, tx, ty), 0, 2)
            c.drawBitmap(weapon, m, p)
        }
        val headX = left + bw * (art.headX(look) ?: 0.5f)
        if (h.level >= 20) { // a crown for champions
            val u = bh / 10f; val y = top + u * 0.15f
            p.color = 0xFFFFD27A.toInt()
            c.drawPath(Path().apply { moveTo(headX - u * 0.45f, y); lineTo(headX - u * 0.35f, y - u * 0.4f); lineTo(headX - u * 0.15f, y - u * 0.12f); lineTo(headX, y - u * 0.5f); lineTo(headX + u * 0.15f, y - u * 0.12f); lineTo(headX + u * 0.35f, y - u * 0.4f); lineTo(headX + u * 0.45f, y); close() }, p)
        }
        // HP low: a little sweat drop.
        if (h.hp < 40) { p.color = 0xFF7FD1FF.toInt(); c.drawCircle(headX - bh * 0.06f, top + bh * 0.06f, bh * 0.018f, p) }
    }

    private fun drawSky(c: Canvas, p: Paint, h: Hero, w: Int, ht: Int, ground: Float) {
        // Night sky with a soft glow, then stars and the moon.
        p.shader = LinearGradient(0f, 0f, 0f, ht.toFloat(), 0xFF1B1430.toInt(), 0xFF0D0A12.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), ht.toFloat(), p)
        val accent = (h.cls?.color ?: 0xFFA78BFA).toInt()
        p.shader = RadialGradient(w * 0.32f, ground - ht * 0.2f, ht * 0.7f, (accent and 0x00FFFFFF) or 0x44000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), ht.toFloat(), p)
        p.shader = null
        val rnd = java.util.Random(7)
        p.color = Color.WHITE
        repeat(40) { p.alpha = 60 + rnd.nextInt(160); c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * ground * 0.7f, 1f + rnd.nextFloat() * 1.8f, p) }
        p.alpha = 255
        p.color = 0xFFFFF4D6.toInt(); c.drawCircle(w * 0.88f, ht * 0.16f, ht * 0.07f, p)
        p.color = 0xFF1B1430.toInt(); c.drawCircle(w * 0.86f, ht * 0.145f, ht * 0.065f, p)

        // Hills and ground.
        p.color = 0xFF231A38.toInt()
        val hills = Path().apply { moveTo(0f, ground); quadTo(w * 0.25f, ground - ht * 0.18f, w * 0.5f, ground - ht * 0.04f); quadTo(w * 0.75f, ground - ht * 0.2f, w.toFloat(), ground - ht * 0.02f); lineTo(w.toFloat(), ht.toFloat()); lineTo(0f, ht.toFloat()); close() }
        c.drawPath(hills, p)
        p.color = 0xFF2B2140.toInt(); c.drawRect(0f, ground, w.toFloat(), ht.toFloat(), p)
        p.color = 0xFF3A2D55.toInt(); c.drawRect(0f, ground, w.toFloat(), ground + 4f, p)
    }

    private fun drawHome(c: Canvas, p: Paint, level: Int, damaged: Boolean, cx: Float, ground: Float, maxH: Float) {
        val s = 0.42f + level * 0.065f // grows with every upgrade
        val bw = maxH * 0.9f * s
        val bh = maxH * 0.55f * s
        val left = cx - bw / 2
        val top = ground - bh
        val wall = when {
            level <= 1 -> 0xFF8B6A43.toInt()
            level <= 3 -> 0xFFA88B67.toInt()
            level <= 5 -> 0xFF8C8C9A.toInt()
            else -> 0xFFB9B4C9.toInt()
        }
        val roof = when { level == 0 -> 0xFFD8B65A.toInt(); level <= 3 -> 0xFF8E3B3B.toInt(); level <= 6 -> 0xFF4A3B7A.toInt(); else -> 0xFF3B5AA8.toInt() }

        // Towers for the bigger homes.
        if (level >= 5) {
            val towers = if (level >= 8) 2 else 1
            for (t in 0 until towers) {
                val tw = bw * 0.24f
                val tx = if (t == 0) left - tw * 0.4f else left + bw - tw * 0.6f
                val th = bh * (1.3f + level * 0.04f)
                p.color = wall; c.drawRect(tx, ground - th, tx + tw, ground, p)
                p.color = roof
                c.drawPath(Path().apply { moveTo(tx - tw * 0.15f, ground - th); lineTo(tx + tw / 2, ground - th - tw * 1.1f); lineTo(tx + tw * 1.15f, ground - th); close() }, p)
                p.color = 0xFFFFD27A.toInt(); c.drawRect(tx + tw * 0.35f, ground - th * 0.75f, tx + tw * 0.65f, ground - th * 0.62f, p)
                if (level >= 7) { p.color = 0xFFFF5A7A.toInt(); c.drawRect(tx + tw / 2, ground - th - tw * 1.6f, tx + tw / 2 + tw * 0.5f, ground - th - tw * 1.3f, p); p.color = 0xFFDDDDDD.toInt(); c.drawRect(tx + tw / 2 - 1.5f, ground - th - tw * 1.6f, tx + tw / 2 + 1.5f, ground - th - tw * 1.05f, p) }
            }
        }
        // Main building.
        p.color = wall; c.drawRect(left, top, left + bw, ground, p)
        if (level >= 4) { // battlements
            p.color = wall
            val n = 5; val bwStep = bw / (n * 2 - 1)
            for (i in 0 until n) c.drawRect(left + i * 2 * bwStep, top - bwStep * 0.8f, left + i * 2 * bwStep + bwStep, top, p)
        } else {
            p.color = roof
            c.drawPath(Path().apply { moveTo(left - bw * 0.1f, top); lineTo(cx, top - bh * 0.75f); lineTo(left + bw * 1.1f, top); close() }, p)
        }
        // Door and windows (warm light, or dark when damaged).
        p.color = 0xFF3A2414.toInt()
        val dw = bw * 0.2f
        c.drawRoundRect(RectF(cx - dw / 2, ground - bh * 0.5f, cx + dw / 2, ground), dw / 2, dw / 2, p)
        p.color = if (damaged) 0xFF2A2633.toInt() else 0xFFFFD27A.toInt()
        val win = bw * 0.14f
        c.drawRect(left + bw * 0.12f, top + bh * 0.25f, left + bw * 0.12f + win, top + bh * 0.25f + win, p)
        c.drawRect(left + bw * 0.74f, top + bh * 0.25f, left + bw * 0.74f + win, top + bh * 0.25f + win, p)

        if (damaged) {
            // Cracks, a broken board and smoke.
            p.color = 0xFF1A1420.toInt(); p.strokeWidth = 3f; p.style = Paint.Style.STROKE
            c.drawPath(Path().apply { moveTo(left + bw * 0.3f, top + 4); lineTo(left + bw * 0.38f, top + bh * 0.3f); lineTo(left + bw * 0.32f, top + bh * 0.5f); lineTo(left + bw * 0.4f, top + bh * 0.75f) }, p)
            c.drawPath(Path().apply { moveTo(left + bw * 0.85f, top + bh * 0.1f); lineTo(left + bw * 0.78f, top + bh * 0.4f); lineTo(left + bw * 0.86f, top + bh * 0.6f) }, p)
            p.style = Paint.Style.FILL
            p.color = 0xFF5C4630.toInt()
            c.save(); c.rotate(-18f, cx, ground - bh * 0.25f); c.drawRect(cx - dw, ground - bh * 0.3f, cx + dw, ground - bh * 0.22f, p); c.restore()
            for (i in 0..4) { p.color = Color.argb(110 - i * 18, 120, 120, 130); c.drawCircle(left + bw * 0.6f + i * 6f, top - bh * 0.3f - i * bh * 0.18f, bh * (0.08f + i * 0.03f), p) }
        }
    }

    private fun drawHero(c: Canvas, p: Paint, h: Hero, cx: Float, ground: Float, size: Float) {
        val cls = h.cls ?: HeroClass.KNIGHT
        val glow = tierGlow[h.weaponTier]
        val armor = armorColor[h.armorTier]
        val u = size / 10f
        // Aura from level 10 on.
        if (h.level >= 10) {
            p.shader = RadialGradient(cx, ground - u * 5, u * 6, (glow and 0x00FFFFFF) or 0x55000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawCircle(cx, ground - u * 5, u * 6, p); p.shader = null
        }
        // Shadow.
        p.color = 0x55000000; c.drawOval(RectF(cx - u * 2.4f, ground - u * 0.4f, cx + u * 2.4f, ground + u * 0.4f), p)
        // Cape in the class color (longer with better armor).
        p.color = cls.color.toInt()
        val capeLen = u * (3.6f + h.armorTier * 0.25f)
        c.drawPath(Path().apply { moveTo(cx - u * 1.2f, ground - u * 6.6f); lineTo(cx - u * 2.2f - h.armorTier * u * 0.08f, ground - u * 6.6f + capeLen); lineTo(cx + u * 0.4f, ground - u * 6.6f + capeLen * 0.95f); lineTo(cx + u * 1.0f, ground - u * 6.6f); close() }, p)
        // Legs and boots.
        p.color = darker(armor, 0.75f)
        c.drawRect(cx - u * 1.0f, ground - u * 3.0f, cx - u * 0.2f, ground - u * 0.3f, p)
        c.drawRect(cx + u * 0.2f, ground - u * 3.0f, cx + u * 1.0f, ground - u * 0.3f, p)
        p.color = 0xFF3A2414.toInt()
        c.drawRoundRect(RectF(cx - u * 1.2f, ground - u * 0.7f, cx - u * 0.1f, ground), u * 0.3f, u * 0.3f, p)
        c.drawRoundRect(RectF(cx + u * 0.1f, ground - u * 0.7f, cx + u * 1.2f, ground), u * 0.3f, u * 0.3f, p)
        // Body armor.
        p.color = armor
        c.drawRoundRect(RectF(cx - u * 1.3f, ground - u * 6.8f, cx + u * 1.3f, ground - u * 2.8f), u * 0.6f, u * 0.6f, p)
        if (h.armorTier >= 3) { // chest plate trim
            p.color = lighter(armor, 1.3f); c.drawRect(cx - u * 0.15f, ground - u * 6.6f, cx + u * 0.15f, ground - u * 3.0f, p)
            c.drawRect(cx - u * 1.3f, ground - u * 3.4f, cx + u * 1.3f, ground - u * 3.0f, p)
        }
        if (h.armorTier >= 6) { // shoulder pads with a glow
            p.color = glow; c.drawCircle(cx - u * 1.3f, ground - u * 6.5f, u * 0.65f, p); c.drawCircle(cx + u * 1.3f, ground - u * 6.5f, u * 0.65f, p)
        }
        // Head.
        p.color = 0xFFF1C9A5.toInt(); c.drawCircle(cx, ground - u * 7.8f, u * 1.05f, p)
        p.color = 0xFF1B1430.toInt(); c.drawCircle(cx + u * 0.35f, ground - u * 7.9f, u * 0.12f, p); c.drawCircle(cx - u * 0.25f, ground - u * 7.9f, u * 0.12f, p)
        // Class headgear.
        when (cls) {
            HeroClass.MAGE -> { p.color = cls.color.toInt(); c.drawPath(Path().apply { moveTo(cx - u * 1.6f, ground - u * 8.3f); lineTo(cx + u * 0.3f, ground - u * 11f); lineTo(cx + u * 1.6f, ground - u * 8.3f); close() }, p) }
            HeroClass.THIEF -> { p.color = 0xFF2A2633.toInt(); c.drawArc(RectF(cx - u * 1.15f, ground - u * 9f, cx + u * 1.15f, ground - u * 6.9f), 180f, 180f, true, p); c.drawRect(cx - u * 1.1f, ground - u * 7.4f, cx + u * 1.1f, ground - u * 7.05f, p) }
            HeroClass.MONK -> { p.color = cls.color.toInt(); c.drawRect(cx - u * 1.1f, ground - u * 8.55f, cx + u * 1.1f, ground - u * 8.25f, p) }
            else -> { p.color = lighter(armor, 1.15f); c.drawArc(RectF(cx - u * 1.2f, ground - u * 9.0f, cx + u * 1.2f, ground - u * 6.9f), 180f, 180f, true, p) }
        }
        if (h.level >= 20) { // a crown for champions
            p.color = 0xFFFFD27A.toInt()
            c.drawPath(Path().apply { moveTo(cx - u * 0.8f, ground - u * 9.0f); lineTo(cx - u * 0.6f, ground - u * 9.7f); lineTo(cx - u * 0.25f, ground - u * 9.2f); lineTo(cx, ground - u * 9.9f); lineTo(cx + u * 0.25f, ground - u * 9.2f); lineTo(cx + u * 0.6f, ground - u * 9.7f); lineTo(cx + u * 0.8f, ground - u * 9.0f); close() }, p)
        }
        // Arms.
        p.color = armor
        c.drawRoundRect(RectF(cx + u * 1.1f, ground - u * 6.6f, cx + u * 1.9f, ground - u * 4.2f), u * 0.4f, u * 0.4f, p)
        c.drawRoundRect(RectF(cx - u * 1.9f, ground - u * 6.6f, cx - u * 1.1f, ground - u * 4.2f), u * 0.4f, u * 0.4f, p)
        // Weapon: longer and brighter with each tier, with a glow from tier 4.
        val len = u * (3.0f + h.weaponTier * 0.28f)
        val hx = cx + u * 1.5f; val hy = ground - u * 4.3f
        if (h.weaponTier >= 4) {
            p.shader = RadialGradient(hx + len * 0.35f, hy - len * 0.7f, len * 0.7f, (glow and 0x00FFFFFF) or 0x66000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawCircle(hx + len * 0.35f, hy - len * 0.7f, len * 0.7f, p); p.shader = null
        }
        c.save(); c.rotate(25f, hx, hy)
        when (cls) {
            HeroClass.MAGE -> { p.color = 0xFF6B4A2B.toInt(); c.drawRect(hx - u * 0.15f, hy - len, hx + u * 0.15f, hy + u * 1.2f, p); p.color = glow; c.drawCircle(hx, hy - len, u * (0.45f + h.weaponTier * 0.05f), p) }
            HeroClass.PALADIN -> { p.color = 0xFF6B4A2B.toInt(); c.drawRect(hx - u * 0.15f, hy - len, hx + u * 0.15f, hy + u * 0.8f, p); p.color = glow; c.drawRoundRect(RectF(hx - u * 0.8f, hy - len - u * 0.5f, hx + u * 0.8f, hy - len + u * 0.7f), u * 0.2f, u * 0.2f, p) }
            HeroClass.MONK -> { p.color = glow; c.drawCircle(hx, hy, u * (0.5f + h.weaponTier * 0.04f), p) }
            HeroClass.THIEF -> { p.color = glow; val dl = len * 0.6f; c.drawPath(Path().apply { moveTo(hx - u * 0.25f, hy); lineTo(hx, hy - dl); lineTo(hx + u * 0.25f, hy); close() }, p); p.color = 0xFF3A2414.toInt(); c.drawRect(hx - u * 0.5f, hy, hx + u * 0.5f, hy + u * 0.25f, p) }
            HeroClass.KNIGHT -> { p.color = glow; c.drawPath(Path().apply { moveTo(hx - u * 0.3f, hy); lineTo(hx - u * 0.3f, hy - len); lineTo(hx, hy - len - u * 0.5f); lineTo(hx + u * 0.3f, hy - len); lineTo(hx + u * 0.3f, hy); close() }, p); p.color = 0xFFC9A44C.toInt(); c.drawRect(hx - u * 0.8f, hy - u * 0.1f, hx + u * 0.8f, hy + u * 0.25f, p); p.color = 0xFF3A2414.toInt(); c.drawRect(hx - u * 0.15f, hy + u * 0.25f, hx + u * 0.15f, hy + u * 1.1f, p) }
        }
        c.restore()
        // Shield for knights and paladins.
        if (cls == HeroClass.KNIGHT || cls == HeroClass.PALADIN) {
            p.color = lighter(armor, 1.1f)
            val sx = cx - u * 1.9f; val sy = ground - u * 5.2f
            c.drawPath(Path().apply { moveTo(sx - u * 0.9f, sy - u * 1.1f); lineTo(sx + u * 0.9f, sy - u * 1.1f); lineTo(sx + u * 0.9f, sy + u * 0.3f); lineTo(sx, sy + u * 1.4f); lineTo(sx - u * 0.9f, sy + u * 0.3f); close() }, p)
            p.color = glow; c.drawCircle(sx, sy, u * 0.35f, p)
        }
        // HP low: a little sweat drop.
        if (h.hp < 40) { p.color = 0xFF7FD1FF.toInt(); c.drawCircle(cx - u * 1.2f, ground - u * 8.4f, u * 0.25f, p) }
    }

    private fun darker(c: Int, f: Float) = Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())
    private fun lighter(c: Int, f: Float) = Color.rgb(min(255, (Color.red(c) * f).toInt()), min(255, (Color.green(c) * f).toInt()), min(255, (Color.blue(c) * f).toInt()))
}
