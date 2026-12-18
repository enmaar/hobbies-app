package com.hobbies.tracker.rpg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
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
import com.hobbies.tracker.rpg.VillageMotion.HORIZON
import com.hobbies.tracker.rpg.VillageMotion.Kind
import com.hobbies.tracker.rpg.VillageMotion.VIEW_H
import com.hobbies.tracker.rpg.VillageMotion.VIEW_W
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * P6-05p, D258 = B (owner 2026-12-16): the world as one **illustrated map** where you tap places, no walking, in the same
 * HD-2D style as the village strip. Existing painted art only (sky, homes, monk, the P4-10 lab region picture on the
 * Hobbies Test); nothing paid, nothing saved.
 *
 * [build] bakes the map once off the main thread: the painted sky, a ground plane with perspective grass, stone paths
 * from home to every place and lantern posts, a tilt-shift blur (far and very near soft, the middle sharp), and one
 * picture per place at its depth (locked places as dark silhouettes). [draw] paints a frame for a camera (a gentle push
 * towards the selected place): map → cloud shadows → places, spirits, hero and companions sorted by depth → window and
 * lantern glow → fog over locked places → the selection ring and name plates → fireflies or dust → weather → light rays,
 * bloom, bokeh → grade and vignette.
 */
object VillageMapScene {
    /** Baked at this much above the view's pixel size, so the push-in zoom stays sharp. */
    private const val OVERSAMPLE = 1.25f

    class Layers internal constructor(
        val wPx: Int, val hPx: Int, val k: Float, val sky: String, val homeTier: Int, val gateLocked: Boolean, val style: SceneStyle,
        internal val map: Bitmap,
        internal val places: List<Pair<VillageMotion.MapPlace, Bitmap?>>,
        internal val hero: Bitmap?, internal val heroRim: Bitmap?,
        internal val crowd: List<Bitmap>,
        internal val light: SceneMotion.Light,
        internal val mote: Bitmap, internal val bokehDot: Bitmap,
        internal val raysA: Bitmap, internal val raysB: Bitmap,
        internal val bloom: Shader, internal val grade: Shader, internal val vignette: Shader, internal val shadow: Shader,
        internal val fog: Bitmap,
        val gatePainted: Boolean, val heroPainted: Boolean,
    ) {
        val mapPlaces: List<VillageMotion.MapPlace> get() = places.map { it.first }
        @Volatile var frames: Long = 0; internal set
    }

    class Frame(
        val t: Float, val cam: VillageMotion.MapCam, val selected: String?, val crowd: Int,
        val weather: VillageMotion.Weather, val tun: SceneTuning, val companions: Boolean, val form: Int,
        /** P6-05: the real companions standing by the home (in order, up to three); null = the two proof creatures. */
        val crew: List<VillageScene.Crew>? = null,
    )

    @Volatile var lastDrawn: Int = 0; private set
    @Volatile var lastCulled: Int = 0; private set

    /** Where the hero and the two companions stand on the map (in front of the home). */
    const val HERO_X = 432f
    const val HERO_Y = 394f
    private const val HERO_H = 112f
    private val COMPANION_SPOTS = listOf(478f to 402f, 512f to 392f, 392f to 408f)

    /** [places] = P6-05 the real map (from the world catalog); null = the proof map. */
    fun build(ctx: Context, wPx: Int, sky: String, homeTier: Int, gateLocked: Boolean, style: SceneStyle, places: List<VillageMotion.MapPlace>? = null): Layers {
        val tun = SceneMotion.tuning(style, com.hobbies.tracker.ui.fx.MotionLevel.FULL) ?: error("STILL has no map")
        val k = wPx / VIEW_W
        val hPx = (VIEW_H * k).roundToInt()
        val kb = k * OVERSAMPLE
        val light = SceneMotion.light(sky)
        val art = HeroArtAssets.get(ctx)
        val night = sky == "night"

        // 1. The map: sky (cover), ground plane, paths, lantern posts, then the tilt-shift blur.
        val mw = (VIEW_W * kb).roundToInt(); val mh = (VIEW_H * kb).roundToInt()
        var map = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        val c = Canvas(map)
        art.background(sky)?.let { bg ->
            val s = max(mw.toFloat() / bg.width, mh.toFloat() / bg.height)
            val dw = bg.width * s; val dh = bg.height * s
            c.drawBitmap(bg, null, RectF((mw - dw) / 2, 0f, (mw + dw) / 2, dh), Paint(Paint.FILTER_BITMAP_FLAG))
        } ?: c.drawColor(0xFF2A2140.toInt())
        c.save(); c.scale(kb, kb)
        ground(c, night, light)
        @Suppress("NAME_SHADOWING") val places = places ?: VillageMotion.mapPlaces(homeTier, gateLocked)
        // P6-05: a map without a home (never in the catalog, which always has one) still draws: the paths start mid-front.
        val home = places.firstOrNull { it.kind == Kind.HOME } ?: VillageMotion.MapPlace("", "", Kind.HOME, VIEW_W / 2, 352f, 0, false, "")
        for (p in places) if (p !== home) path(c, home, p, night)
        for (p in places) if (p !== home) {
            // A lantern half way along each path.
            val (lx, ly) = pathPoint(home, p, 0.5f)
            lantern(c, lx, ly, VillageMotion.depthScale(ly), night || sky == "dusk")
        }
        c.restore()
        map = LivingScene.toned(map, tun.tone, far = true)
        map = tiltShift(map, (6f * kb).roundToInt().coerceAtLeast(2))
        if (tun.haze > 0f) LivingScene.haze(map, light, tun.haze * 0.7f)

        // 2. One picture per place at its depth: houses painted, locked places as dark silhouettes, the shrine path from the lab.
        var gatePainted = false
        val placeBitmaps = places.map { p ->
            val h = (VillageMotion.placeHeight(p) * kb).roundToInt().coerceAtLeast(4)
            val src: Bitmap? = when {
                p.kind == Kind.GATE && !p.locked ->
                    runCatching { ctx.assets.open(VillageScene.GATE_ASSET).use { BitmapFactory.decodeStream(it) } }.getOrNull()?.also { gatePainted = true }
                else -> art.house(p.tier)
            }
            val b = src?.let { placeBitmap(it, h, p, light, recycleSrc = p.kind == Kind.GATE && !p.locked) } ?: placeholder(h, p.locked)
            p to b
        }

        // 3. Hero, crowd sprites and the light (same pieces as the strip).
        val heroSrc = art.hero(HeroClass.MONK)?.body('b')
        val heroPx = (HERO_H * VillageMotion.depthScale(HERO_Y) * kb).roundToInt().coerceAtLeast(8)
        val hero = heroSrc?.let { Bitmap.createScaledBitmap(it, max(1, it.width * heroPx / it.height), heroPx, true) }
        val heroRim = hero?.let { rim(it, light) }
        val crowd = (0 until 8).map { spirit((40f * kb).roundToInt().coerceAtLeast(8), it / 8f) }
        val lx = light.x * wPx; val ly = light.y * hPx
        val (raysA, raysB) = LivingScene.rays(wPx, hPx, lx, ly, light)
        val c0 = light.color and 0x00FFFFFF
        val bloom = RadialGradient(lx, ly, hPx * 0.7f, intArrayOf(c0 or 0x88000000.toInt(), c0 or 0x22000000, c0), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        val warm = if (light.warm) 0xFFB070 else 0x8FA8FF
        val grade = LinearGradient(lx, ly, wPx - lx, hPx.toFloat(), intArrayOf(warm or 0x40000000, warm or 0x10000000, 0x00000000), null, Shader.TileMode.CLAMP)
        val vignette = RadialGradient(wPx / 2f, hPx * 0.55f, max(wPx, hPx) * 0.72f, intArrayOf(0x00000000, 0x00000000, 0xD0000000.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        val shadow = RadialGradient(0f, 0f, 1f, intArrayOf(0x88000000.toInt(), 0x44000000, 0x00000000), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        return Layers(wPx, hPx, k, sky, homeTier, gateLocked, style, map, placeBitmaps, hero, heroRim, crowd, light,
            LivingScene.moteBitmap(SceneMotion.fireflies(sky)), LivingScene.bokehBitmap(SceneMotion.fireflies(sky)), raysA, raysB,
            bloom, grade, vignette, shadow, fogPuff(), gatePainted, heroSrc != null)
    }

    // ---- Build helpers -------------------------------------------------------------------------------------------

    /** The ground plane: fades in over the painted landscape at the horizon, grass tufts bigger towards the front. */
    private fun ground(c: Canvas, night: Boolean, light: SceneMotion.Light) {
        val top = HORIZON - 20f
        c.drawRect(0f, top, VIEW_W, VIEW_H, Paint().apply {
            shader = LinearGradient(0f, top, 0f, VIEW_H,
                intArrayOf(0x00000000, if (night) 0xF0223030.toInt() else 0xF04C6A34.toInt(), if (night) 0xFF17221F.toInt() else 0xFF31472A.toInt(), if (night) 0xFF0F1714.toInt() else 0xFF22331C.toInt()),
                floatArrayOf(0f, 0.22f, 0.6f, 1f), Shader.TileMode.CLAMP)
        })
        // Light pooling on the ground towards the light's side.
        c.drawRect(0f, top, VIEW_W, VIEW_H, Paint().apply {
            shader = RadialGradient(light.x * VIEW_W, HORIZON + 40f, VIEW_W * 0.6f, (light.color and 0x00FFFFFF) or 0x30000000, 0x00000000, Shader.TileMode.CLAMP)
        })
        val r = java.util.Random(6058L)
        val tuft = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        repeat(1400) {
            val y = HORIZON + 10f + r.nextFloat() * (VIEW_H - HORIZON - 10f)
            val x = r.nextFloat() * VIEW_W
            val s = VillageMotion.depthScale(y)
            tuft.strokeWidth = 1.4f * s
            tuft.color = if (night) Color.rgb(36 + r.nextInt(20), 58 + r.nextInt(20), 56 + r.nextInt(16)) else Color.rgb(70 + r.nextInt(50), 104 + r.nextInt(50), 40 + r.nextInt(24))
            tuft.alpha = 150 + r.nextInt(100)
            c.drawLine(x, y, x + (r.nextFloat() - 0.5f) * 4f * s, y - (4f + r.nextFloat() * 8f) * s, tuft)
        }
        // A few flower dots.
        val flower = Paint(Paint.ANTI_ALIAS_FLAG)
        repeat(160) {
            val y = HORIZON + 30f + r.nextFloat() * (VIEW_H - HORIZON - 30f); val x = r.nextFloat() * VIEW_W
            flower.color = listOf(0xFFF4B6C8.toInt(), 0xFFFFE6A0.toInt(), 0xFFD8C2FF.toInt())[r.nextInt(3)]
            flower.alpha = if (night) 90 else 200
            c.drawCircle(x, y, 1.3f * VillageMotion.depthScale(y), flower)
        }
    }

    /** A point on the curved path from [a] to [b] at [f] (0..1). */
    private fun pathPoint(a: VillageMotion.MapPlace, b: VillageMotion.MapPlace, f: Float): Pair<Float, Float> {
        val cx = (a.x + b.x) / 2 + (b.y - a.y) * 0.25f; val cy = (a.y + b.y) / 2 + 14f
        val u = 1 - f
        return (u * u * a.x + 2 * u * f * cx + f * f * b.x) to (u * u * a.y + 2 * u * f * cy + f * f * b.y)
    }

    /** A stone path from home to a place, wider in front (perspective), with scattered flagstones. */
    private fun path(c: Canvas, a: VillageMotion.MapPlace, b: VillageMotion.MapPlace, night: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val steps = 40
        for (i in 0..steps) {
            val (x, y) = pathPoint(a, b, i / steps.toFloat())
            val s = VillageMotion.depthScale(y)
            p.color = if (night) 0xFF3E3A48.toInt() else 0xFF9A8266.toInt()
            p.alpha = 235
            c.drawOval(RectF(x - 14f * s, y - 4.5f * s, x + 14f * s, y + 4.5f * s), p)
        }
        val r = java.util.Random(a.id.hashCode() * 31L + b.id.hashCode())
        for (i in 0..steps step 2) {
            val (x, y) = pathPoint(a, b, i / steps.toFloat())
            val s = VillageMotion.depthScale(y)
            p.color = if (night) 0xFF57526A.toInt() else 0xFFB89E7C.toInt(); p.alpha = 200
            val ox = (r.nextFloat() - 0.5f) * 14f * s
            c.drawOval(RectF(x + ox - 4f * s, y - 1.6f * s, x + ox + 4f * s, y + 1.6f * s), p)
        }
    }

    private fun lantern(c: Canvas, x: Float, y: Float, s: Float, lit: Boolean) {
        val wood = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A2A22.toInt() }
        val x0 = x + 18f * s
        c.drawRect(x0 - 1.6f * s, y - 46f * s, x0 + 1.6f * s, y, wood)
        c.drawRoundRect(RectF(x0 - 5f * s, y - 52f * s, x0 + 5f * s, y - 40f * s), 2f * s, 2f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (lit) 0xFFFFD08A.toInt() else 0xFFB8A27E.toInt() })
    }

    /** Tilt-shift: a blurred copy over the far band (near the horizon) and the very front, the middle stays sharp. */
    private fun tiltShift(src: Bitmap, radius: Int): Bitmap {
        val h = src.height.toFloat()
        val blurred = LivingScene.blur(src, radius)
        Canvas(blurred).drawRect(0f, 0f, src.width.toFloat(), h, Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h,
                intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000, 0x00000000, 0x99000000.toInt()),
                floatArrayOf(0f, HORIZON / VIEW_H, (HORIZON + 95f) / VIEW_H, 0.9f, 1f), Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
        Canvas(src).drawBitmap(blurred, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        blurred.recycle()
        return src
    }

    /**
     * A place's picture at height [h] pixels: far places hazed towards the sky, locked ones a dark violet silhouette
     * (no colours, no detail). The lab region picture is a scene, so its bottom edge is faded into the ground.
     */
    private fun placeBitmap(src: Bitmap, h: Int, p: VillageMotion.MapPlace, light: SceneMotion.Light, recycleSrc: Boolean): Bitmap {
        val wide = p.kind == Kind.GATE && !p.locked
        val w = max(1, (src.width * h.toFloat() / src.height * (if (wide) 1.5f else 1f)).roundToInt())
        val hh = if (wide) (h * 1.1f).roundToInt() else h
        val out = Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val far = 1f - VillageMotion.depthScale(p.y)
        paint.colorFilter = if (p.locked) ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            0.05f, 0.05f, 0.05f, 0f, 22f, 0.04f, 0.04f, 0.04f, 0f, 16f, 0.07f, 0.07f, 0.07f, 0f, 36f, 0f, 0f, 0f, 0.9f, 0f)))
        else PorterDuffColorFilter((light.color and 0x00FFFFFF) or ((far * 120).roundToInt().coerceIn(0, 255) shl 24), PorterDuff.Mode.SRC_ATOP)
        c.drawBitmap(src, null, RectF(0f, 0f, w.toFloat(), hh.toFloat()), paint)
        if (wide) c.drawRect(0f, hh * 0.7f, w.toFloat(), hh.toFloat(), Paint().apply {
            shader = LinearGradient(0f, hh * 0.7f, 0f, hh.toFloat(), 0xFF000000.toInt(), 0x00000000, Shader.TileMode.CLAMP)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        })
        if (recycleSrc) src.recycle()
        return out
    }

    /** Missing art: a simple code-drawn house (never a blank, design §3.8). */
    private fun placeholder(h: Int, locked: Boolean): Bitmap {
        val w = (h * 0.9f).roundToInt().coerceAtLeast(4)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val wall = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (locked) 0xFF1E1628.toInt() else 0xFFB8A07C.toInt() }
        val roof = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (locked) 0xFF140E1C.toInt() else 0xFF5A4A78.toInt() }
        c.drawRect(w * 0.15f, h * 0.45f, w * 0.85f, h.toFloat(), wall)
        c.drawPath(Path().apply { moveTo(w * 0.05f, h * 0.48f); lineTo(w * 0.5f, h * 0.08f); lineTo(w * 0.95f, h * 0.48f); close() }, roof)
        return b
    }

    /** One soft fog puff (drawn many times, drifting, over locked places). */
    private fun fogPuff(): Bitmap {
        val s = 96
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        Canvas(b).drawCircle(s / 2f, s / 2f, s / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(s / 2f, s / 2f, s / 2f, intArrayOf(0xB0D8D0EA.toInt(), 0x50C8C0E0, 0x00C8C0E0), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        })
        return b
    }

    private fun spirit(h: Int, hue: Float): Bitmap {
        val w = (h * 0.75f).roundToInt().coerceAtLeast(4)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); val s = h / 60f; c.scale(s, s)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(8f, 0f, 36f, 0f, CompanionRig.hsv(hue * 360f, 0.28f, 0.55f), CompanionRig.hsv(hue * 360f, 0.35f, 0.3f), Shader.TileMode.CLAMP)
        c.drawPath(Path().apply { moveTo(22f, 6f); cubicTo(34f, 6f, 36f, 18f, 34f, 26f); lineTo(38f, 58f); lineTo(6f, 58f); lineTo(10f, 26f); cubicTo(8f, 16f, 12f, 6f, 22f, 6f); close() }, p)
        p.shader = null; p.color = 0xFF140E18.toInt(); c.drawOval(RectF(18f, 13f, 32f, 26f), p)
        p.color = 0xFFFFE2A8.toInt(); c.drawCircle(27f, 19f, 1.3f, p); c.drawCircle(22.5f, 19f, 1.3f, p)
        p.color = 0xFF3A2A22.toInt(); p.strokeWidth = 1.6f; c.drawLine(33f, 34f, 42f, 30f, p)
        p.color = 0xFFFFCB7A.toInt(); c.drawRoundRect(RectF(39.5f, 30f, 44.5f, 38f), 1.5f, 1.5f, p)
        return b
    }

    private fun rim(hero: Bitmap, light: SceneMotion.Light): Bitmap {
        val out = Bitmap.createBitmap(hero.width, hero.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(hero, 0f, 0f, Paint().apply { colorFilter = PorterDuffColorFilter(light.color, PorterDuff.Mode.SRC_IN) })
        val d = hero.width * 0.04f * (if (light.x < 0.5f) 1f else -1f)
        c.drawBitmap(hero, d, -hero.height * 0.005f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
        return out
    }

    // ---- Draw ----------------------------------------------------------------------------------------------------

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val screen = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    private val m = Matrix()
    private val world = Matrix()
    private val inverse = Matrix()
    private val pt = FloatArray(2)

    /**
     * Where a tap at ([xPx], [yPx]) on a picture [widthPx] wide lands on the map (world units), using the camera of the
     * last frame drawn (zoom, drift included). Null before the first frame. Main thread (taps and drawing both run there).
     */
    @Synchronized
    fun toWorld(L: Layers, xPx: Float, yPx: Float, widthPx: Float): Pair<Float, Float>? {
        if (L.frames == 0L || widthPx <= 0f) return null
        val s = L.wPx / widthPx
        pt[0] = xPx * s; pt[1] = yPx * s
        inverse.mapPoints(pt)
        return pt[0] to pt[1]
    }
    private val r = RectF()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFFF3E6CF.toInt() }
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB0140E1C.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG)

    /** One thing to draw in depth order: a place, a spirit, the hero or a companion. */
    private class Item(val y: Float, val draw: (Canvas) -> Unit)

    @Synchronized
    fun draw(c: Canvas, L: Layers, f: Frame) {
        val p = paint
        p.reset(); p.isAntiAlias = true; p.isFilterBitmap = true
        val t = f.t; val tun = f.tun; val k = L.k
        val dark = L.sky == "night" || L.sky == "dusk"
        c.save(); c.clipRect(0f, 0f, L.wPx.toFloat(), L.hPx.toFloat())
        c.drawColor(Color.BLACK)
        // The camera, plus a slow drift so a still map breathes (none in a still frame: speed 0 keeps t fixed).
        val drift = (SceneMotion.camera(t, tun).first * VIEW_W * 0.6f)
        world.reset()
        world.postTranslate(-f.cam.fx + drift, -f.cam.fy)
        // Never below the base zoom, so the drift never shows an edge.
        world.postScale(f.cam.zoom * SceneMotion.zoom(t, tun), f.cam.zoom * SceneMotion.zoom(t, tun))
        world.postTranslate(VIEW_W / 2, VIEW_H / 2)
        world.postScale(k, k)
        world.invert(inverse)

        // 1. The baked map.
        m.set(world); m.preScale(1f / (k * OVERSAMPLE), 1f / (k * OVERSAMPLE))
        c.drawBitmap(L.map, m, p)

        c.save(); c.concat(world)
        // 2. Cloud shadows drifting over the ground (by day and at dawn/dusk).
        if (L.sky != "night") {
            p.shader = L.shadow
            for (i in 0 until 3) {
                val (cx, cy, rad) = VillageMotion.cloudShadow(i, t)
                c.save(); c.translate(cx, cy); c.scale(rad, rad * 0.32f); p.alpha = 70; c.drawCircle(0f, 0f, 1f, p); c.restore()
            }
            p.shader = null; p.alpha = 255
        }

        // 3. Places, spirits, hero and companions in depth order.
        val items = ArrayList<Item>()
        for ((pl, b) in L.places) if (b != null) items.add(Item(pl.y) { cv -> place(cv, L, pl, b, f) })
        var drawn = 0; var culled = 0
        val z = f.cam.zoom
        for (i in 0 until f.crowd) {
            val v = VillageMotion.mapVillager(i, t)
            val y = VillageMotion.mapLaneY(v.lane)
            if (kotlin.math.abs(v.x - f.cam.fx) > VIEW_W / (2 * z) + 30f || kotlin.math.abs(y - f.cam.fy) > VIEW_H / (2 * z) + 40f) { culled++; continue }
            drawn++
            items.add(Item(y) { cv -> spiritAt(cv, L, v, y, dark) })
        }
        val crew = f.crew
        if (crew != null) crew.take(COMPANION_SPOTS.size).forEachIndexed { i, cr -> val (x, y) = COMPANION_SPOTS[i]; items.add(Item(y) { cv -> crewMember(cv, L, i, cr, x, y, f) }) }
        else if (f.companions) COMPANION_SPOTS.take(2).forEachIndexed { i, (x, y) -> items.add(Item(y) { cv -> companion(cv, L, i, x, y, f) }) }
        items.add(Item(HERO_Y) { cv -> hero(cv, L, f) })
        drawn++
        items.sortBy { it.y }
        for (it in items) it.draw(c)
        lastDrawn = drawn; lastCulled = culled

        // 4. Window and lantern glow at dusk and night, flickering.
        if (dark) {
            p.xfermode = add
            for ((i, pl) in L.mapPlaces.withIndex()) {
                if (pl.locked) continue
                val s = VillageMotion.placeHeight(pl) * 0.42f
                val flick = 0.82f + 0.18f * kotlin.math.sin(t * 2.3f + i * 1.7f)
                p.alpha = (140 * flick).roundToInt()
                r.set(pl.x - s, pl.y - s * 1.3f - s, pl.x + s, pl.y - s * 1.3f + s); c.drawBitmap(L.mote, null, r, p)
            }
            p.xfermode = null; p.alpha = 255
        }

        // 5. Fog drifting over locked places (they stay hidden: no name, no detail).
        for ((i, pl) in L.mapPlaces.withIndex()) {
            if (!pl.locked) continue
            val h = VillageMotion.placeHeight(pl)
            for (j in 0 until 5) {
                val ox = kotlin.math.sin(t * 0.25f + j * 1.3f + i) * h * 0.25f + (j - 2) * h * 0.22f
                val oy = -h * (0.25f + 0.13f * (j % 3)) + kotlin.math.cos(t * 0.2f + j) * h * 0.05f
                val s = h * (0.42f + 0.08f * (j % 2))
                p.alpha = 190
                r.set(pl.x + ox - s, pl.y + oy - s * 0.6f, pl.x + ox + s, pl.y + oy + s * 0.6f); c.drawBitmap(L.fog, null, r, p)
            }
            p.alpha = 255
        }

        // 6. Selection ring, then name plates (locked: "?").
        f.selected?.let { id -> L.mapPlaces.firstOrNull { it.id == id } }?.let { pl ->
            val s = VillageMotion.placeHeight(pl) * 0.5f
            val pulse = 0.75f + 0.25f * kotlin.math.sin(t * 3f)
            ring.style = Paint.Style.STROKE; ring.strokeWidth = 2.2f * VillageMotion.depthScale(pl.y)
            ring.color = 0xFFFFE2A8.toInt(); ring.alpha = (230 * pulse).roundToInt()
            r.set(pl.x - s, pl.y - s * 0.22f, pl.x + s, pl.y + s * 0.22f); c.drawOval(r, ring)
            ring.style = Paint.Style.FILL; ring.xfermode = add; ring.alpha = (60 * pulse).roundToInt(); c.drawOval(r, ring); ring.xfermode = null
        }
        text.textSize = 10.5f
        for (pl in L.mapPlaces) {
            val label = if (pl.locked) "?" else pl.name
            val h = VillageMotion.placeHeight(pl)
            val y = pl.y - h - 5f
            val tw = text.measureText(label) + 12f
            val sel = pl.id == f.selected
            plate.alpha = if (sel) 230 else 160; text.alpha = if (sel) 255 else 215
            r.set(pl.x - tw / 2, y - 11f, pl.x + tw / 2, y + 4f)
            c.drawRoundRect(r, 5f, 5f, plate); c.drawText(label, pl.x, y, text)
        }
        c.restore()

        // 7. Fireflies or dust, weather, light rays and bloom, bokeh, grade and vignette (screen space).
        p.xfermode = if (SceneMotion.fireflies(L.sky)) add else screen
        for (i in 0 until tun.particles * 2) {
            val mo = SceneMotion.mote(i, t, L.sky)
            val s = mo.size * L.hPx * 4f
            p.alpha = (255 * mo.alpha).roundToInt().coerceIn(0, 255)
            r.set(mo.x * L.wPx - s, mo.y * L.hPx - s, mo.x * L.wPx + s, mo.y * L.hPx + s); c.drawBitmap(L.mote, null, r, p)
        }
        p.xfermode = null; p.alpha = 255
        weather(c, L, f)
        p.xfermode = add
        r.set(0f, 0f, L.wPx.toFloat(), L.hPx.toFloat())
        p.alpha = (255 * SceneMotion.rayAlpha(0, t, tun) * L.light.strength).roundToInt().coerceIn(0, 255); c.drawBitmap(L.raysA, null, r, p)
        p.alpha = (255 * SceneMotion.rayAlpha(1, t, tun) * L.light.strength).roundToInt().coerceIn(0, 255); c.drawBitmap(L.raysB, null, r, p)
        p.shader = L.bloom; p.alpha = (255 * tun.rays * L.light.strength).roundToInt().coerceIn(0, 255)
        c.drawRect(0f, 0f, L.wPx.toFloat(), L.hPx.toFloat(), p)
        p.shader = null; p.xfermode = screen
        for (i in 0 until tun.bokeh) {
            val mo = SceneMotion.bokeh(i, t)
            val s = mo.size * L.hPx * SceneMotion.BOKEH_RADIUS
            p.alpha = (255 * mo.alpha).roundToInt().coerceIn(0, 255)
            r.set(mo.x * L.wPx - s, mo.y * L.hPx - s, mo.x * L.wPx + s, mo.y * L.hPx + s); c.drawBitmap(L.bokehDot, null, r, p)
        }
        p.shader = L.grade; p.alpha = (255 * tun.grade).roundToInt()
        c.drawRect(0f, 0f, L.wPx.toFloat(), L.hPx.toFloat(), p)
        p.xfermode = null; p.shader = L.vignette; p.alpha = (255 * tun.vignette).roundToInt()
        c.drawRect(0f, 0f, L.wPx.toFloat(), L.hPx.toFloat(), p)
        p.shader = null; p.alpha = 255
        c.restore()
        L.frames++
    }

    /** A place's picture standing on its base point (world units; the canvas is in world units here). */
    private fun place(c: Canvas, L: Layers, pl: VillageMotion.MapPlace, b: Bitmap, f: Frame) {
        val kb = L.k * OVERSAMPLE
        val w = b.width / kb; val h = b.height / kb
        // Ground shadow under the place.
        c.save(); c.translate(pl.x, pl.y); c.scale(w * 0.5f, h * 0.06f)
        paint.shader = L.shadow; c.drawCircle(0f, 0f, 1f, paint); paint.shader = null
        c.restore()
        val lift = if (pl.id == f.selected) 1.5f * kotlin.math.abs(kotlin.math.sin(f.t * 2.2f)) else 0f
        r.set(pl.x - w / 2, pl.y - h - lift, pl.x + w / 2, pl.y - lift)
        c.drawBitmap(b, null, r, paint)
    }

    private fun spiritAt(c: Canvas, L: Layers, v: VillageMotion.Villager, y: Float, dark: Boolean) {
        val kb = L.k * OVERSAMPLE
        val b = L.crowd[(v.hue * L.crowd.size).toInt().coerceIn(0, L.crowd.size - 1)]
        val s = VillageMotion.depthScale(y) * v.size / kb
        val w = b.width * s; val h = b.height * s
        val lift = v.bob * 2f * s * kb / 40f
        m.reset(); m.postScale(v.facing * s, s); m.postTranslate(v.x - v.facing * w / 2, y - h - lift)
        c.drawBitmap(b, m, paint)
        if (dark) {
            val gs = 10f * VillageMotion.depthScale(y)
            paint.xfermode = add; paint.alpha = 160
            r.set(v.x + v.facing * w * 0.37f - gs, y - h * 0.43f - gs, v.x + v.facing * w * 0.37f + gs, y - h * 0.43f + gs); c.drawBitmap(L.mote, null, r, paint)
            paint.xfermode = null; paint.alpha = 255
        }
    }

    private fun hero(c: Canvas, L: Layers, f: Frame) {
        val hero = L.hero ?: return
        val kb = L.k * OVERSAMPLE
        val body = VillageMotion.body(VillageMotion.Walker(HERO_X, HERO_X, -1f, 0f), f.t, f.tun.breath)
        val w = hero.width / kb; val h = hero.height / kb
        val away = if (L.light.x < 0.5f) 1f else -1f
        c.save(); c.translate(HERO_X + away * h * 0.06f, HERO_Y); c.scale(h * 0.2f, h * 0.035f); c.skew(away * 0.35f, 0f)
        paint.shader = L.shadow; c.drawCircle(0f, 0f, 1f, paint); paint.shader = null
        c.restore()
        m.reset()
        m.postScale(1f / kb, 1f / kb)
        m.postTranslate(-w / 2, -h)
        m.postScale(-body.sx, body.sy) // faces left, towards home and the map
        m.postTranslate(HERO_X, HERO_Y)
        c.drawBitmap(hero, m, paint)
        L.heroRim?.let {
            paint.xfermode = add; paint.alpha = (255 * f.tun.rim * L.light.strength).roundToInt().coerceIn(0, 255)
            c.drawBitmap(it, m, paint)
            paint.xfermode = null; paint.alpha = 255
        }
    }

    private fun companion(c: Canvas, L: Layers, i: Int, x: Float, y: Float, f: Frame) {
        val plan = if (i == 0) BodyPlan.QUAD else BodyPlan.BIRD
        val unit = HERO_H * VillageMotion.depthScale(y) * (if (plan == BodyPlan.BIRD) 0.4f else 0.46f)
        val pose = CompanionRig.pose(plan, CompanionAction.IDLE, f.t + i * 1.3f).copy(facing = -1f)
        CompanionPainter.draw(c, CompanionLooks.of(plan), plan, CompanionRig.form(f.form, CompanionArt.FORMS), pose, x, y, unit,
            L.light.x < 0.5f, painted = if (CompanionArt.ready) CompanionArt.piecesFor(plan, f.form, CompanionArt.FORMS) else null)
    }

    /** P6-05: a real companion by the home, with its own identity look and form (free local creature, D221). */
    private fun crewMember(c: Canvas, L: Layers, i: Int, cr: VillageScene.Crew, x: Float, y: Float, f: Frame) {
        val unit = HERO_H * VillageMotion.depthScale(y) * (if (cr.plan == BodyPlan.BIRD) 0.4f else 0.46f)
        val pose = CompanionRig.pose(cr.plan, CompanionAction.IDLE, f.t + i * 1.3f).copy(facing = -1f)
        CompanionPainter.draw(c, cr.look, cr.plan, CompanionRig.form(cr.form, cr.forms), pose, x, y, unit, L.light.x < 0.5f)
    }

    private fun weather(c: Canvas, L: Layers, f: Frame) {
        val p = paint
        when (f.weather) {
            VillageMotion.Weather.CLEAR -> Unit
            VillageMotion.Weather.PETALS -> {
                p.color = 0xFFF6B8CF.toInt()
                for (i in 0 until 26) {
                    val d = VillageMotion.petal(i, f.t)
                    val s = d.size * L.hPx
                    p.alpha = (255 * d.alpha).roundToInt()
                    c.save(); c.translate(d.x * L.wPx, d.y * L.hPx); c.rotate(d.turn); r.set(-s, -s * 0.55f, s, s * 0.55f); c.drawOval(r, p); c.restore()
                }
                p.alpha = 255
            }
            VillageMotion.Weather.RAIN -> {
                p.color = 0xFFC8D4F0.toInt(); p.strokeWidth = 1.2f * L.k; p.strokeCap = Paint.Cap.ROUND
                for (i in 0 until 70) {
                    val d = VillageMotion.rain(i, f.t)
                    val len = d.size * L.hPx
                    p.alpha = (255 * d.alpha).roundToInt()
                    c.drawLine(d.x * L.wPx, d.y * L.hPx, d.x * L.wPx - len * 0.2f, d.y * L.hPx + len, p)
                }
                p.alpha = 255
            }
            VillageMotion.Weather.MIST -> {
                for (band in 0 until 2) {
                    val y = L.hPx * (0.45f + band * 0.22f)
                    val drift = kotlin.math.sin(f.t / (11f + band * 4f)) * 0.5f + 0.5f
                    p.shader = LinearGradient(0f, y - L.hPx * 0.08f, 0f, y + L.hPx * 0.08f, intArrayOf(0x00FFFFFF, 0x38E8E4F4, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
                    p.alpha = (140 + 80 * drift).roundToInt()
                    c.drawRect(0f, y - L.hPx * 0.08f, L.wPx.toFloat(), y + L.hPx * 0.08f, p)
                    p.shader = null
                }
                p.alpha = 255
            }
        }
    }
}
