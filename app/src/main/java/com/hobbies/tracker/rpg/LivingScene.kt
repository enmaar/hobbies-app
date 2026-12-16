package com.hobbies.tracker.rpg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * D146 (free motion test, early no-spend slice of P4-10): the painted hero scene, alive, in the HD-2D style the owner
 * chose on 2026-12-09 ("puppet rig + HD-2D camera effects in code"). It uses only the existing painted art (sky,
 * home, monk and weapon); no new pictures, no AI, no spending, nothing saved.
 *
 * The scene is split into layers once ([build], off the main thread), then [draw] paints a frame at any time t:
 * far background (depth-of-field blur baked in, slow parallax) → light rays and bloom → home → moving shadow →
 * breathing hero with side light and rim → fireflies or dust → blurred foreground strip (fast parallax) →
 * warm grade and vignette. [SceneMotion] holds all the numbers.
 */
object LivingScene {
    private val builds = java.util.concurrent.atomic.AtomicInteger()

    /** The pictures and fixed shapes of one scene; rebuilt only when the hero, home, sky or size changes. */
    class Layers internal constructor(
        val w: Int, val h: Int, val sky: String, val style: SceneStyle, val withWeapon: Boolean,
        internal val far: Bitmap,
        internal val home: Bitmap,
        internal val hero: Bitmap,
        internal val rim: Bitmap,
        internal val front: Bitmap?,
        internal val frame: Bitmap?,
        internal val feetX: Float, internal val feetY: Float, internal val heroH: Float,
        internal val light: SceneMotion.Light,
        internal val mote: Bitmap,
        /** Soft light shafts, pre-blurred at half size: two groups that breathe in turn. */
        internal val raysA: Bitmap,
        internal val raysB: Bitmap,
        internal val bokehDot: Bitmap,
        internal val bloomShader: Shader,
        internal val gradeShader: Shader,
        internal val vignetteShader: Shader,
        internal val shadowShader: Shader,
    ) {
        /** Which build this is (1, 2, 3, … since the app started), so a test can tell a rebuilt picture apart. */
        val id: Int = builds.incrementAndGet()
        /** Frames drawn of this picture (the Hobbies Test hook reads it to prove the scene moves, or stays still). */
        @Volatile var frames: Long = 0; internal set
    }

    /** Builds the layers for [hero] at [w] x [h] pixels (the scene keeps the 720 x 400 shape). Slow: call off the main thread. */
    fun build(ctx: Context, hero: Hero, w: Int, h: Int, sky: String, style: SceneStyle, frameColor: Int?, withWeapon: Boolean, figure: android.graphics.Bitmap? = null): Layers {
        val tun = SceneMotion.tuning(style, com.hobbies.tracker.ui.fx.MotionLevel.FULL) ?: error("STILL has no layers")
        val light = SceneMotion.light(sky)
        val bg = toned(HeroArt.render(ctx, hero, w, h, null, sky, withWeapon, parts = HeroArt.BACKGROUND), tun.tone, far = true)
        val far = depthOfField(bg, (w * tun.farBlur).roundToInt(), cinematic = tun.tone > 0f)
        if (tun.haze > 0f) haze(far, light, tun.haze)
        val home = toned(HeroArt.render(ctx, hero, w, h, null, sky, withWeapon, parts = HeroArt.HOME), tun.tone)
        val heroLayer = toned(HeroArt.render(ctx, hero, w, h, null, sky, withWeapon, parts = HeroArt.HERO, heroShadow = false, figure = figure), tun.tone)
        val frame = frameColor?.let { HeroArt.render(ctx, hero, w, h, it, sky, withWeapon, parts = HeroArt.FRAME) }
        val feet = HeroArt.heroFeet(ctx, hero, w, h, sky, figure != null)
        val rim = rimLight(heroLayer, light, w)
        val front = if (tun.foreground) foreground(bg, w, h, tun.frontTop) else null
        bg.recycle()

        // Light shafts: soft wedges from the light, fanning towards the ground, blurred once (no hard lines).
        val lx = light.x * w; val ly = light.y * h
        val c0 = light.color and 0x00FFFFFF
        val (raysA, raysB) = rays(w, h, lx, ly, light)
        val bloomShader = RadialGradient(lx, ly, h * (if (tun.tone > 0f) 0.7f else 0.55f), intArrayOf(c0 or 0x88000000.toInt(), c0 or 0x22000000, c0), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        val warm = if (light.warm) 0xFFB070 else 0x8FA8FF
        val gradeShader = LinearGradient(lx, ly, w - lx, h.toFloat(), intArrayOf(warm or 0x40000000, warm or 0x10000000, 0x00000000), null, Shader.TileMode.CLAMP)
        val vignetteShader = if (tun.tone > 0f)
            RadialGradient(w / 2f, h * 0.55f, max(w, h) * 0.70f, intArrayOf(0x00000000, 0x00000000, 0xD8000000.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        else RadialGradient(w / 2f, h * 0.55f, max(w, h) * 0.72f, intArrayOf(0x00000000, 0x00000000, 0xB0000000.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        val shadowShader = RadialGradient(0f, 0f, 1f, intArrayOf(0x88000000.toInt(), 0x44000000, 0x00000000), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        return Layers(w, h, sky, style, withWeapon, far, home, heroLayer, rim, front, frame, feet[0], feet[1], feet[2], light,
            moteBitmap(SceneMotion.fireflies(sky)), raysA, raysB, bokehBitmap(SceneMotion.fireflies(sky)), bloomShader, gradeShader, vignetteShader, shadowShader)
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val screen = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val m = Matrix()
    private val r = RectF()
    private val mc = Matrix()

    /** The hero's pose at time [t] (breathing scale and sway around the feet, plus the camera), in layer pixels. */
    fun heroMatrix(L: Layers, t: Float, tun: SceneTuning, out: Matrix = Matrix()): Matrix {
        val (sx, sy) = SceneMotion.heroScale(t, tun)
        out.reset()
        out.postScale(sx, sy, L.feetX, L.feetY)
        out.postRotate(SceneMotion.sway(t, tun), L.feetX, L.feetY)
        camera(L, t, tun, SceneMotion.MID, out)
        return out
    }

    /** Applies the camera (zoom around the centre, then the parallax slide for a layer at [depth]). */
    private fun camera(L: Layers, t: Float, tun: SceneTuning, depth: Float, out: Matrix) {
        val (cx, cy) = SceneMotion.camera(t, tun)
        out.postTranslate(cx * L.w * depth, cy * L.h * depth)
        val z = SceneMotion.zoom(t, tun)
        out.postScale(z, z, L.w / 2f, L.h / 2f)
    }

    /**
     * Where the companions stand (P5-08p): the hero's feet and height in picture pixels, and the light's side.
     * [companions] gets the canvas already moved with the middle layer (home and hero), so they share its parallax.
     */
    data class Stage(val w: Float, val feetX: Float, val feetY: Float, val heroH: Float, val lightLeft: Boolean)

    /**
     * Paints the scene at motion time [t] (seconds) into [c], which is [Layers.w] x [Layers.h] pixels.
     * [companions] (P5-08p, Hobbies Test only) paints in front of the hero and behind the fireflies and foreground.
     */
    @Synchronized
    fun draw(c: Canvas, L: Layers, t: Float, tun: SceneTuning, companions: ((Canvas, Stage) -> Unit)? = null) {
        val p = paint
        p.reset(); p.isAntiAlias = true; p.isFilterBitmap = true
        c.save(); c.clipRect(0f, 0f, L.w.toFloat(), L.h.toFloat())
        c.drawColor(Color.BLACK)

        // 1. Far background: soft focus, slowest.
        m.reset(); camera(L, t, tun, SceneMotion.FAR, m)
        c.drawBitmap(L.far, m, p)

        // 2. Light rays and a bloom around the light.
        p.xfermode = add
        r.set(0f, 0f, L.w.toFloat(), L.h.toFloat())
        p.alpha = (255 * SceneMotion.rayAlpha(0, t, tun) * L.light.strength).roundToInt().coerceIn(0, 255)
        c.drawBitmap(L.raysA, null, r, p)
        p.alpha = (255 * SceneMotion.rayAlpha(1, t, tun) * L.light.strength).roundToInt().coerceIn(0, 255)
        c.drawBitmap(L.raysB, null, r, p)
        p.shader = L.bloomShader; p.alpha = (255 * tun.rays * L.light.strength).roundToInt().coerceIn(0, 255)
        c.drawRect(0f, 0f, L.w.toFloat(), L.h.toFloat(), p)
        p.shader = null; p.xfermode = null; p.alpha = 255

        // 3. Home (in focus, with the hero).
        m.reset(); camera(L, t, tun, SceneMotion.MID, m)
        c.drawBitmap(L.home, m, p)

        // 4. The hero's shadow, cast away from the light, breathing with him.
        val b = SceneMotion.breath(t)
        val away = if (L.light.x < 0.5f) 1f else -1f
        c.save(); c.concat(m)
        c.translate(L.feetX + away * L.heroH * 0.07f, L.feetY - L.heroH * 0.005f)
        c.scale(L.heroH * (0.26f - 0.006f * b), L.heroH * 0.045f)
        c.skew(away * 0.35f, 0f)
        p.shader = L.shadowShader
        c.drawCircle(0f, 0f, 1f, p)
        p.shader = null
        c.restore()

        // 5. The hero: breathing and a slight sway, then side light and rim from the light's side.
        heroMatrix(L, t, tun, m)
        c.drawBitmap(L.hero, m, p)
        p.xfermode = add
        p.alpha = (255 * tun.rim * (0.85f + 0.15f * b) * L.light.strength).roundToInt().coerceIn(0, 255)
        c.drawBitmap(L.rim, m, p)
        p.xfermode = null; p.alpha = 255

        // 5b. Companions (P5-08p proof), on the same ground and in the same light as the hero.
        if (companions != null) {
            mc.reset(); camera(L, t, tun, SceneMotion.MID, mc)
            c.save(); c.concat(mc)
            companions(c, Stage(L.w.toFloat(), L.feetX, L.feetY, L.heroH, L.light.x < 0.5f))
            c.restore()
            p.reset(); p.isAntiAlias = true; p.isFilterBitmap = true
        }

        // 6. Fireflies (dusk, night) or dust in the light (dawn, day); the front ones move faster and are bigger.
        p.xfermode = if (SceneMotion.fireflies(L.sky)) add else screen
        for (i in 0 until tun.particles) {
            val mo = SceneMotion.mote(i, t, L.sky)
            val depth = if (mo.front) SceneMotion.NEAR else SceneMotion.MID
            val (cx, cy) = SceneMotion.camera(t, tun)
            val z = SceneMotion.zoom(t, tun)
            val x = (mo.x * L.w + cx * L.w * depth - L.w / 2f) * z + L.w / 2f
            val y = (mo.y * L.h + cy * L.h * depth - L.h / 2f) * z + L.h / 2f
            val s = mo.size * L.h * 4f
            p.alpha = (255 * mo.alpha).roundToInt().coerceIn(0, 255)
            r.set(x - s, y - s, x + s, y + s)
            c.drawBitmap(L.mote, null, r, p)
        }
        // Bokeh (Cinematic): big soft lights in front of the lens, never over the hero.
        p.xfermode = screen
        for (i in 0 until tun.bokeh) {
            val mo = SceneMotion.bokeh(i, t)
            val s = mo.size * L.h * SceneMotion.BOKEH_RADIUS
            val x = mo.x * L.w; val y = mo.y * L.h
            p.alpha = (255 * mo.alpha).roundToInt().coerceIn(0, 255)
            r.set(x - s, y - s, x + s, y + s)
            c.drawBitmap(L.bokehDot, null, r, p)
        }
        p.xfermode = null; p.alpha = 255

        // 7. Blurred foreground strip, fastest (Lively and Cinematic).
        L.front?.let { f -> m.reset(); camera(L, t, tun, SceneMotion.NEAR, m); c.drawBitmap(f, m, p) }

        // 8. Warm grade and vignette, then the sticker-set frame on top (it never moves).
        p.xfermode = screen; p.shader = L.gradeShader; p.alpha = (255 * tun.grade).roundToInt()
        c.drawRect(0f, 0f, L.w.toFloat(), L.h.toFloat(), p)
        p.xfermode = null; p.shader = L.vignetteShader; p.alpha = (255 * tun.vignette).roundToInt()
        c.drawRect(0f, 0f, L.w.toFloat(), L.h.toFloat(), p)
        p.shader = null; p.alpha = 255
        L.frame?.let { c.drawBitmap(it, 0f, 0f, p) }
        c.restore()
        L.frames++
    }

    /** Depth of field: the far background, blurred more towards the top (far away) and a little at the bottom. */
    internal fun depthOfField(bg: Bitmap, radius: Int, cinematic: Boolean = false): Bitmap {
        val w = bg.width; val h = bg.height
        val out = bg.copy(Bitmap.Config.ARGB_8888, true)
        if (radius < 1) return out
        val blurred = blur(bg, radius)
        // Strong blur at the top fading to sharp just above the ground, a touch again at the very bottom.
        val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(mask).drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
            shader = if (cinematic)
                // Cinematic: everything behind the hero and home soft, sharp only on the ground where they stand.
                LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(0xFF000000.toInt(), 0xE6000000.toInt(), 0x73000000, 0x00000000, 0x00000000, 0x99000000.toInt()),
                    floatArrayOf(0f, 0.45f, 0.7f, 0.84f, 0.92f, 1f), Shader.TileMode.CLAMP)
            else LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(0xFF000000.toInt(), 0xE0000000.toInt(), 0x00000000, 0x00000000, 0x60000000),
                floatArrayOf(0f, 0.45f, 0.78f, 0.9f, 1f), Shader.TileMode.CLAMP)
        })
        val bc = Canvas(blurred)
        bc.drawBitmap(mask, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        Canvas(out).drawBitmap(blurred, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        mask.recycle(); blurred.recycle()
        return out
    }

    /** A cheap, smooth blur: shrink, then grow back with filtering, twice. */
    internal fun blur(src: Bitmap, radius: Int): Bitmap {
        val f = (radius / 2).coerceIn(2, 24)
        val small = Bitmap.createScaledBitmap(src, max(1, src.width / f), max(1, src.height / f), true)
        val smaller = Bitmap.createScaledBitmap(small, max(1, small.width / 2), max(1, small.height / 2), true)
        val up = Bitmap.createScaledBitmap(smaller, small.width, small.height, true)
        val out = Bitmap.createScaledBitmap(up, src.width, src.height, true).copy(Bitmap.Config.ARGB_8888, true)
        small.recycle(); smaller.recycle(); up.recycle()
        return out
    }

    /** Side light: the light's colour on the hero, strongest on the side facing it, plus a thin bright rim on that edge. */
    private fun rimLight(hero: Bitmap, light: SceneMotion.Light, w: Int): Bitmap {
        val out = Bitmap.createBitmap(hero.width, hero.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val fromLeft = light.x < 0.5f
        val tint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(light.color, PorterDuff.Mode.SRC_IN) }
        // Broad side light, fading across the body.
        c.drawBitmap(hero, 0f, 0f, tint)
        val heroLeft = w * 0.12f; val heroRight = w * 0.38f
        c.drawRect(0f, 0f, hero.width.toFloat(), hero.height.toFloat(), Paint().apply {
            shader = LinearGradient(if (fromLeft) heroLeft else heroRight, 0f, if (fromLeft) heroRight else heroLeft, 0f,
                intArrayOf(0x66000000, 0x00000000), floatArrayOf(0f, 0.6f), Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
        // Rim: the tinted shape minus itself shifted away from the light leaves the lit edge.
        val edge = Bitmap.createBitmap(hero.width, hero.height, Bitmap.Config.ARGB_8888)
        val ec = Canvas(edge)
        ec.drawBitmap(hero, 0f, 0f, tint)
        val d = w * 0.005f * (if (fromLeft) 1f else -1f)
        ec.drawBitmap(hero, d, -w * 0.002f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
        c.drawBitmap(edge, 0f, 0f, Paint().apply { alpha = 220 })
        edge.recycle()
        return out
    }

    /** The front strip: the bottom of the sky picture, darker and very blurred, as out-of-focus grass in front of the lens. */
    private fun foreground(bg: Bitmap, w: Int, h: Int, topAt: Float): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val strip = Bitmap.createBitmap(bg, 0, (h * 0.78f).toInt(), w, h - (h * 0.78f).toInt())
        val soft = blur(strip, (w * 0.03f).roundToInt())
        val c = Canvas(out)
        val top = h * topAt
        c.drawBitmap(soft, null, RectF(-w * 0.05f, top, w * 1.05f, h * 1.06f), Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = PorterDuffColorFilter(0x99000000.toInt(), PorterDuff.Mode.SRC_ATOP)
        })
        // Fade its top edge so it reads as a blur, not a band.
        c.drawRect(0f, top, w.toFloat(), h * 0.95f, Paint().apply {
            shader = LinearGradient(0f, top, 0f, h * 0.95f, 0x00000000, 0xFF000000.toInt(), Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
        strip.recycle(); soft.recycle()
        return out
    }

    /**
     * The split-tone grade (and, for the far layer, a little more colour and contrast) baked into a layer.
     * Returns [src] untouched when [tone] is 0; otherwise a new picture and [src] is recycled.
     */
    internal fun toned(src: Bitmap, tone: Float, far: Boolean = false): Bitmap {
        if (tone <= 0f) return src
        val cm = android.graphics.ColorMatrix(SceneMotion.splitTone(tone))
        if (far) {
            cm.preConcat(android.graphics.ColorMatrix().apply { setSaturation(1.15f) })
            val k = 1.08f; val o = 128f * (1f - k)
            cm.preConcat(android.graphics.ColorMatrix(floatArrayOf(k, 0f, 0f, 0f, o, 0f, k, 0f, 0f, o, 0f, 0f, k, 0f, o, 0f, 0f, 0f, 1f, 0f)))
        }
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = android.graphics.ColorMatrixColorFilter(cm) })
        src.recycle()
        return out
    }

    /** Atmospheric haze in the light's colour, strongest just above the horizon (baked into the far layer). */
    internal fun haze(far: Bitmap, light: SceneMotion.Light, k: Float) {
        val h = far.height.toFloat(); val c0 = light.color and 0x00FFFFFF
        fun a(v: Float) = ((v * k * light.strength * 255).roundToInt().coerceIn(0, 255) shl 24) or c0
        Canvas(far).drawRect(0f, 0f, far.width.toFloat(), h, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(a(0.15f), a(1f), a(0.25f), c0), floatArrayOf(0f, 0.55f, 0.8f, 1f), Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        })
    }

    /** Two groups of soft light shafts (half size, blurred once), drawn scaled up and faded in turn. */
    internal fun rays(w: Int, h: Int, lx: Float, ly: Float, light: SceneMotion.Light): Pair<Bitmap, Bitmap> {
        val hw = w / 2; val hh = h / 2
        val c0 = light.color and 0x00FFFFFF
        val fromLeft = light.x < 0.5f
        fun group(odd: Boolean): Bitmap {
            val b = Bitmap.createBitmap(hw, hh, Bitmap.Config.ARGB_8888)
            val c = Canvas(b); c.scale(0.5f, 0.5f)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(lx, ly, w * 1.2f, intArrayOf(c0 or 0x9A000000.toInt(), c0 or 0x3A000000, c0), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            }
            for (i in 0 until 5) {
                if ((i % 2 == 1) != odd) continue
                val a = Math.toRadians((if (fromLeft) 28.0 else 152.0) + (i - 2) * 11.0 + (if (fromLeft) 10.0 else -10.0)).toFloat()
                val len = w * 1.4f; val half = Math.toRadians(3.0 + i % 3 * 2.0).toFloat()
                c.drawPath(Path().apply {
                    moveTo(lx, ly)
                    lineTo(lx + len * kotlin.math.cos(a - half), ly + len * kotlin.math.sin(a - half))
                    lineTo(lx + len * kotlin.math.cos(a + half), ly + len * kotlin.math.sin(a + half))
                    close()
                }, p)
            }
            val soft = blur(b, (hw * 0.05f).roundToInt())
            b.recycle()
            return soft
        }
        return group(false) to group(true)
    }

    /** A big, soft out-of-focus light (bokeh): a flat disc with a soft edge. */
    internal fun bokehBitmap(warm: Boolean): Bitmap {
        val s = 96
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val col = if (warm) 0xFFDC8C else 0xFFF5DC
        Canvas(b).drawCircle(s / 2f, s / 2f, s / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(s / 2f, s / 2f, s / 2f, intArrayOf(col or 0x70000000, col or 0x60000000, col or 0x40000000, col),
                floatArrayOf(0f, 0.6f, 0.8f, 1f), Shader.TileMode.CLAMP)
        })
        return b
    }

    /** One soft glowing dot (a firefly's glow, or a mote of dust), drawn scaled for every particle. */
    internal fun moteBitmap(firefly: Boolean): Bitmap {
        val s = 64
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val col = if (firefly) 0xD8FF8A else 0xFFF1D6
        Canvas(b).drawCircle(s / 2f, s / 2f, s / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(s / 2f, s / 2f, s / 2f, intArrayOf(col or 0xFF000000.toInt(), col or 0x90000000.toInt(), col or 0x22000000, col),
                floatArrayOf(0f, 0.12f, 0.4f, 1f), Shader.TileMode.CLAMP)
        })
        return b
    }

}
