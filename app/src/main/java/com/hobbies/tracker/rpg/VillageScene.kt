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
import com.hobbies.tracker.rpg.VillageMotion.Kind
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * P6-05p village proof (D255/D256): the walkable HD-2D village strip, drawn in code on the existing painted art (the
 * four skies, the ten homes, the monk) plus, on the Hobbies Test, the P4-10 lab region picture for the east gate.
 * No new pictures, nothing paid, nothing saved. Missing art falls back to code-drawn shapes (design §3.8).
 *
 * [build] bakes the layers once, off the main thread: sky (depth-of-field and haze baked in, slowest), misty far
 * ridges, the village strip (path, grass, houses, gate, lantern posts), a blurred foreground strip (fastest), the
 * hero picture with its rim, eight crowd sprites and the light. [draw] then paints a frame for a camera position,
 * culling every sprite outside the view: sky → light rays and bloom → far ridges → village → window and lantern glow
 * → back-lane crowd → companions and hero → front-lane crowd → fireflies or dust → weather → bokeh → foreground →
 * name plates → warm grade and vignette. [VillageMotion] holds all the numbers.
 */
object VillageScene {
    /** The lab picture used for the region gate (Hobbies Test assets only; absent in the real app). */
    const val GATE_ASSET = "lab/p4-10/rich-region-mid.webp"

    class Layers internal constructor(
        val wPx: Int, val hPx: Int, val k: Float, val sky: String, val homeTier: Int, val gateLocked: Boolean, val style: SceneStyle,
        internal val skyLayer: Bitmap,
        internal val far: Bitmap,
        internal val mid: Bitmap,
        internal val near: Bitmap, internal val nearTop: Float,
        internal val hero: Bitmap?, internal val heroRim: Bitmap?,
        internal val crowd: List<Bitmap>,
        internal val light: SceneMotion.Light,
        internal val mote: Bitmap, internal val bokehDot: Bitmap,
        internal val raysA: Bitmap, internal val raysB: Bitmap,
        internal val bloom: Shader, internal val grade: Shader, internal val vignette: Shader, internal val shadow: Shader,
        internal val glows: List<FloatArray>,
        val places: List<VillageMotion.Place>,
        /** Whether the gate used the painted lab picture (false = the code-drawn placeholder). */
        val gatePainted: Boolean,
        /** Whether the hero used the painted monk (false = the code-drawn placeholder). */
        val heroPainted: Boolean,
    ) {
        @Volatile var frames: Long = 0; internal set
    }

    /** One frame's moving parts (all in world units, except [t] in seconds). */
    class Frame(
        val t: Float, val cam: Float, val hero: VillageMotion.Walker,
        val followers: List<VillageMotion.Follower>, val crowd: Int, val weather: VillageMotion.Weather,
        val tun: SceneTuning, val companions: Boolean, val form: Int,
        /** P6-07p: another scene's figures (sanctuary, memorial, expedition grounds) drawn in place of the village crowd, companions and hero. */
        val actors: ((Canvas) -> Unit)? = null,
        /** P6-07p: that scene's name plates, drawn after the foreground and before the grade. */
        val overlay: ((Canvas) -> Unit)? = null,
        /** P6-05: the real companions walking with the hero (one per follower, in order); null = the two proof creatures. */
        val crew: List<Crew>? = null,
    )

    /**
     * P6-07p: another place's middle strip ([STRIP_W][VillageMotion.STRIP_W] x [VIEW_H][VillageMotion.VIEW_H] units),
     * drawn by [draw] into a canvas already scaled to units, plus its warm glows (world x, y, radius in units). The rest
     * of the scene (sky, ridges, light, motes, weather, foreground, grade) stays the village's.
     */
    class Strip(val draw: (c: Canvas, sky: String, light: SceneMotion.Light) -> Unit, val glows: List<FloatArray>)

    /** What the last frame drew (the Hobbies Test hook reads it). */
    @Volatile var lastDrawn: Int = 0; private set
    @Volatile var lastCulled: Int = 0; private set

    // ---- Build ---------------------------------------------------------------------------------------------------

    /** P6-05: one real companion as the village draws it (its rig template, form and identity look). */
    class Crew(val id: String, val plan: BodyPlan, val form: Int, val forms: Int, val look: CompanionLook)

    /** Whether a place shows as a locked silhouette (P6-05 per place; the proof's gate chip for the proof gate). */
    internal fun locked(p: VillageMotion.Place, gateLocked: Boolean) = p.locked || (p.kind == Kind.GATE && gateLocked)

    /** [places] = P6-05 the real village (from the world catalog); null = the proof village. */
    fun build(ctx: Context, wPx: Int, sky: String, homeTier: Int, gateLocked: Boolean, style: SceneStyle, strip: Strip? = null, places: List<VillageMotion.Place>? = null): Layers {
        val tun = SceneMotion.tuning(style, com.hobbies.tracker.ui.fx.MotionLevel.FULL) ?: error("STILL has no village")
        val k = wPx / VillageMotion.VIEW_W
        val hPx = (VillageMotion.VIEW_H * k).roundToInt()
        val light = SceneMotion.light(sky)
        val art = HeroArtAssets.get(ctx)
        @Suppress("NAME_SHADOWING") val places = places ?: if (strip == null) VillageMotion.places(homeTier) else emptyList()

        // 1. Sky: the painted sky, mirrored side by side to cover the slow layer's width; blur and haze baked in.
        val skyW = (VillageMotion.layerWidth(VillageMotion.SKY) * k).roundToInt()
        var skyLayer = Bitmap.createBitmap(skyW, hPx, Bitmap.Config.ARGB_8888)
        run {
            val c = Canvas(skyLayer)
            val bg = art.background(sky)
            if (bg != null) {
                val bw = bg.width * hPx.toFloat() / bg.height
                var x = 0f; var flip = false
                val p = Paint(Paint.FILTER_BITMAP_FLAG)
                while (x < skyW) {
                    c.save()
                    if (flip) { c.translate(x + bw, 0f); c.scale(-1f, 1f) } else c.translate(x, 0f)
                    c.drawBitmap(bg, null, RectF(0f, 0f, bw, hPx.toFloat()), p)
                    c.restore()
                    x += bw; flip = !flip
                }
            } else c.drawRect(0f, 0f, skyW.toFloat(), hPx.toFloat(), Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, hPx.toFloat(), 0xFF1B1530.toInt(), 0xFF3A2A4A.toInt(), Shader.TileMode.CLAMP)
            })
        }
        skyLayer = LivingScene.toned(skyLayer, tun.tone, far = true)
        val skyBlurred = LivingScene.depthOfField(skyLayer, (wPx * tun.farBlur).roundToInt(), cinematic = tun.tone > 0f)
        skyLayer.recycle()
        if (tun.haze > 0f) LivingScene.haze(skyBlurred, light, tun.haze)

        // 2. Far ridges: two misty hill lines in the sky's colours, softly blurred (tilt-shift: far = out of focus).
        val farW = (VillageMotion.layerWidth(VillageMotion.FAR) * k).roundToInt()
        val far = ridges(farW, hPx, k, light, sky)

        // 3. The village strip.
        val mid = if (strip == null) village(ctx, art, places, k, hPx, sky, light, gateLocked) else {
            val b = Bitmap.createBitmap((VillageMotion.STRIP_W * k).roundToInt(), hPx, Bitmap.Config.ARGB_8888)
            val c = Canvas(b); c.scale(k, k); strip.draw(c, sky, light)
            b to false
        }
        val gatePainted = mid.second

        // 4. The foreground: dark blurred grass and bushes along the bottom, fastest.
        val nearW = (VillageMotion.layerWidth(VillageMotion.NEAR) * k).roundToInt()
        val nearTop = hPx * 0.80f
        val near = foreground(nearW, hPx - nearTop.toInt(), k, sky)

        // 5. The hero (the monk picture; code-drawn stand-in if it is missing) and his lit edge.
        val heroSrc = art.hero(HeroClass.MONK)?.body('b')
        val heroH = (VillageMotion.HERO_H * k).roundToInt().coerceAtLeast(8)
        val hero = heroSrc?.let { Bitmap.createScaledBitmap(it, max(1, it.width * heroH / it.height), heroH, true) } ?: placeholderHero(heroH)
        val heroRim = rim(hero, light)

        // 6. The crowd: eight robed lantern spirits (one per colour), drawn once, stamped per villager.
        val crowd = (0 until 8).map { spirit((46f * k).roundToInt().coerceAtLeast(8), it / 8f) }

        val lx = light.x * wPx; val ly = light.y * hPx
        val (raysA, raysB) = LivingScene.rays(wPx, hPx, lx, ly, light)
        val c0 = light.color and 0x00FFFFFF
        val bloom = RadialGradient(lx, ly, hPx * 0.7f, intArrayOf(c0 or 0x88000000.toInt(), c0 or 0x22000000, c0), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        val warm = if (light.warm) 0xFFB070 else 0x8FA8FF
        val grade = LinearGradient(lx, ly, wPx - lx, hPx.toFloat(), intArrayOf(warm or 0x40000000, warm or 0x10000000, 0x00000000), null, Shader.TileMode.CLAMP)
        val vignette = RadialGradient(wPx / 2f, hPx * 0.55f, max(wPx, hPx) * 0.72f, intArrayOf(0x00000000, 0x00000000, 0xD0000000.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        val shadow = RadialGradient(0f, 0f, 1f, intArrayOf(0x88000000.toInt(), 0x44000000, 0x00000000), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)

        // Warm window and lantern glows (dusk and night): world x, y, radius in units.
        val glows = strip?.glows ?: places.mapNotNull { p ->
            if (locked(p, gateLocked)) null else when (p.kind) {
                Kind.HOME -> floatArrayOf(p.x, 300f, 120f)
                Kind.HOUSE -> floatArrayOf(p.x, 300f, 80f * p.scale)
                Kind.LANTERN -> floatArrayOf(p.x, LANTERN_TOP + 8f, 55f)
                Kind.GATE -> floatArrayOf(p.x, 300f, 90f)
                Kind.GARDEN -> null
            }
        }
        return Layers(wPx, hPx, k, sky, homeTier, gateLocked, style, skyBlurred, far, mid.first, near, nearTop, hero, heroRim, crowd, light,
            LivingScene.moteBitmap(SceneMotion.fireflies(sky)), LivingScene.bokehBitmap(SceneMotion.fireflies(sky)), raysA, raysB,
            bloom, grade, vignette, shadow, glows, places, gatePainted, heroSrc != null)
    }

    internal const val GROUND_TOP = 338f
    /** The owned home's height in units (about twice the hero, so the hero reads as standing in front of a real house). */
    internal const val HOUSE_H = 300f
    internal const val PATH_TOP = 372f
    internal const val LANTERN_TOP = 300f

    /** The village strip: grass, the stone path, houses on two lanes, the gate and lantern posts. Returns (bitmap, gate painted). */
    private fun village(ctx: Context, art: HeroArtAssets, places: List<VillageMotion.Place>, k: Float, hPx: Int, sky: String, light: SceneMotion.Light, gateLocked: Boolean): Pair<Bitmap, Boolean> {
        val w = (VillageMotion.STRIP_W * k).roundToInt()
        val out = Bitmap.createBitmap(w, hPx, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.scale(k, k)
        val night = sky == "night"
        val dark = sky == "night" || sky == "dusk"
        val rnd = java.util.Random(6052L)
        ground(c, night, rnd)

        // Houses and the gate, back lane first. Back-lane things are smaller and hazed towards the sky.
        val hp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val haze = PorterDuffColorFilter((light.color and 0x00FFFFFF) or 0x30000000, PorterDuff.Mode.SRC_ATOP)
        var gatePainted = false
        for (p in places.sortedBy { if (it.back) 0 else 1 }) {
            when (p.kind) {
                Kind.HOME, Kind.HOUSE -> {
                    val hh = HOUSE_H * p.scale
                    val bottom = if (p.back) GROUND_TOP + 22f else PATH_TOP + 4f
                    // Missing picture: a simple code-drawn house, never a gap (design §3.8, review).
                    val b = art.house(p.tier) ?: run { codeHouse(c, p.x, bottom, hh, p.locked); null } ?: continue
                    val ww = b.width * hh / b.height
                    hp.colorFilter = if (p.locked) ColorMatrixColorFilter(locked()) else if (p.back) haze else null
                    c.drawBitmap(b, null, RectF(p.x - ww / 2, bottom - hh, p.x + ww / 2, bottom), hp)
                    hp.colorFilter = null
                }
                Kind.GATE -> {
                    val g = runCatching { ctx.assets.open(GATE_ASSET).use { BitmapFactory.decodeStream(it) } }.getOrNull()
                    val bottom = GROUND_TOP + 40f
                    if (g != null) {
                        val ww = 470f; val hh = g.height * ww / g.width
                        hp.colorFilter = if (locked(p, gateLocked)) ColorMatrixColorFilter(locked()) else haze
                        c.drawBitmap(g, null, RectF(p.x - ww / 2, bottom - hh, p.x + ww / 2, bottom), hp)
                        hp.colorFilter = null
                        g.recycle(); gatePainted = true
                    } else torii(c, p.x, bottom, locked(p, gateLocked))
                }
                Kind.LANTERN -> if (p.locked) Unit else lanternPost(c, p.x, dark)
                Kind.GARDEN -> if (p.locked) Unit else garden(c, p.x, night)
            }
        }
        return out to gatePainted
    }

    /** The grass, the stone path with its flagstones and edge, and grass tufts along the path (units; P6-07p shares it). */
    internal fun ground(c: Canvas, night: Boolean, rnd: java.util.Random) {
        // Grass: fades in over the sky's bottom edge so the strip sits on the painted world.
        c.drawRect(0f, GROUND_TOP - 30f, VillageMotion.STRIP_W, VillageMotion.VIEW_H, Paint().apply {
            shader = LinearGradient(0f, GROUND_TOP - 30f, 0f, VillageMotion.VIEW_H,
                intArrayOf(0x00000000, if (night) 0xFF1E2A2A.toInt() else 0xFF3F5A2E.toInt(), if (night) 0xFF121A1C.toInt() else 0xFF26381E.toInt()),
                floatArrayOf(0f, 0.25f, 1f), Shader.TileMode.CLAMP)
        })
        // The path: a warm stone band with scattered flagstones.
        val pathPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, PATH_TOP, 0f, VillageMotion.VIEW_H, if (night) 0xFF4A4552.toInt() else 0xFF9C8466.toInt(), if (night) 0xFF2C2834.toInt() else 0xFF6E5A45.toInt(), Shader.TileMode.CLAMP)
    }
    c.drawRect(0f, PATH_TOP, VillageMotion.STRIP_W, VillageMotion.VIEW_H, pathPaint)
    val stone = Paint(Paint.ANTI_ALIAS_FLAG)
    val oval = RectF()
    repeat(420) {
        val x = rnd.nextFloat() * VillageMotion.STRIP_W; val y = PATH_TOP + 6f + rnd.nextFloat() * 58f
        val sw = 14f + rnd.nextFloat() * 22f; val sh = sw * (0.32f + rnd.nextFloat() * 0.12f)
        val v = 0.82f + rnd.nextFloat() * 0.3f
        val base = if (night) 0xFF5A5466.toInt() else 0xFFB49A78.toInt()
        stone.color = Color.rgb((Color.red(base) * v).toInt().coerceAtMost(255), (Color.green(base) * v).toInt().coerceAtMost(255), (Color.blue(base) * v).toInt().coerceAtMost(255))
        stone.alpha = 150
        oval.set(x - sw / 2, y - sh / 2, x + sw / 2, y + sh / 2)
        c.drawOval(oval, stone)
    }
    // Path edge: a soft darker line so the path reads against the grass.
    c.drawRect(0f, PATH_TOP - 3f, VillageMotion.STRIP_W, PATH_TOP + 4f, Paint().apply {
        shader = LinearGradient(0f, PATH_TOP - 3f, 0f, PATH_TOP + 4f, 0x00000000, 0x66000000, Shader.TileMode.CLAMP)
    })
    // Grass tufts along the path edge.
    val tuft = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND }
    repeat(900) {
        val x = rnd.nextFloat() * VillageMotion.STRIP_W; val y = GROUND_TOP + rnd.nextFloat() * (PATH_TOP - GROUND_TOP + 4f)
        val hgt = 5f + rnd.nextFloat() * 9f
        tuft.color = if (night) 0xFF2E4040.toInt() else Color.rgb(70 + rnd.nextInt(40), 100 + rnd.nextInt(50), 40 + rnd.nextInt(20))
        c.drawLine(x, y, x + (rnd.nextFloat() - 0.5f) * 5f, y - hgt, tuft)
    }
    }

    /** A locked place: a dark violet silhouette, no colours, no detail (spoiler wall, design §3.3). */
    private fun locked(): ColorMatrix = ColorMatrix(floatArrayOf(
        0.06f, 0.06f, 0.06f, 0f, 18f,
        0.05f, 0.05f, 0.05f, 0f, 12f,
        0.08f, 0.08f, 0.08f, 0f, 30f,
        0f, 0f, 0f, 0.92f, 0f,
    ))

    private fun codeHouse(c: Canvas, x: Float, bottom: Float, h: Float, locked: Boolean = false) {
        val w = h * 0.9f
        c.drawRect(x - w * 0.35f, bottom - h * 0.55f, x + w * 0.35f, bottom, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (locked) 0xFF1E1628.toInt() else 0xFFB8A07C.toInt() })
        c.drawPath(Path().apply { moveTo(x - w * 0.45f, bottom - h * 0.52f); lineTo(x, bottom - h * 0.92f); lineTo(x + w * 0.45f, bottom - h * 0.52f); close() },
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (locked) 0xFF140E1C.toInt() else 0xFF5A4A78.toInt() })
    }

    /** P6-05: a small code-drawn flower bed beside the path (decoration only, free art, design §3.8). */
    internal fun garden(c: Canvas, x: Float, night: Boolean) {
        val bed = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (night) 0xFF1F2A22.toInt() else 0xFF3C5530.toInt() }
        c.drawOval(RectF(x - 70f, PATH_TOP - 16f, x + 70f, PATH_TOP + 2f), bed)
        val petal = Paint(Paint.ANTI_ALIAS_FLAG)
        val cols = intArrayOf(0xFFF2A7C4.toInt(), 0xFFFFD37A.toInt(), 0xFFB9A6F2.toInt(), 0xFFF5F0E6.toInt())
        val rnd = java.util.Random(605_9L)
        repeat(26) { i ->
            val fx = x - 60f + rnd.nextFloat() * 120f; val fy = PATH_TOP - 12f + rnd.nextFloat() * 10f
            petal.color = cols[i % cols.size]; if (night) petal.alpha = 150
            c.drawCircle(fx, fy - 4f, 2.6f + rnd.nextFloat() * 1.6f, petal)
        }
    }

    /** Code-drawn gate (no lab picture, e.g. outside the Hobbies Test): a simple torii. */
    internal fun torii(c: Canvas, x: Float, bottom: Float, locked: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (locked) 0xFF1E1628.toInt() else 0xFFB2382E.toInt() }
        c.drawRect(x - 70f, bottom - 150f, x - 58f, bottom, p)
        c.drawRect(x + 58f, bottom - 150f, x + 70f, bottom, p)
        c.drawRect(x - 95f, bottom - 160f, x + 95f, bottom - 146f, p)
        c.drawRect(x - 80f, bottom - 128f, x + 80f, bottom - 120f, p)
    }

    internal fun lanternPost(c: Canvas, x: Float, lit: Boolean) {
        val wood = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A2A22.toInt() }
        c.drawRect(x - 2.5f, LANTERN_TOP, x + 2.5f, PATH_TOP + 2f, wood)
        c.drawRect(x - 9f, LANTERN_TOP - 3f, x + 9f, LANTERN_TOP, wood)
        val glass = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (lit) 0xFFFFD08A.toInt() else 0xFFB8A27E.toInt() }
        c.drawRoundRect(RectF(x - 7f, LANTERN_TOP, x + 7f, LANTERN_TOP + 16f), 3f, 3f, glass)
        c.drawRect(x - 8f, LANTERN_TOP + 16f, x + 8f, LANTERN_TOP + 19f, wood)
    }

    /** Two misty hill lines (far, out of focus), coloured by the sky's light. */
    private fun ridges(w: Int, h: Int, k: Float, light: SceneMotion.Light, sky: String): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.scale(k, k)
        val ww = w / k
        val tint = light.color
        fun ridge(base: Float, amp: Float, seed: Long, col: Int) {
            val r = java.util.Random(seed)
            val path = Path(); path.moveTo(0f, VillageMotion.VIEW_H)
            var x = 0f
            val ph1 = r.nextFloat() * 6f; val ph2 = r.nextFloat() * 6f
            while (x <= ww) {
                val y = base - amp * (0.55f * kotlin.math.sin(x / 140f + ph1) + 0.3f * kotlin.math.sin(x / 53f + ph2) + 0.15f * kotlin.math.sin(x / 23f))
                path.lineTo(x, y); x += 6f
            }
            path.lineTo(ww, VillageMotion.VIEW_H); path.close()
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, base - amp, 0f, GROUND_TOP + 20f, col, col and 0x00FFFFFF or 0x40000000, Shader.TileMode.CLAMP)
            })
        }
        val night = sky == "night"
        fun mix(a: Int, b: Int, f: Float) = Color.argb(255, (Color.red(a) * (1 - f) + Color.red(b) * f).toInt(), (Color.green(a) * (1 - f) + Color.green(b) * f).toInt(), (Color.blue(a) * (1 - f) + Color.blue(b) * f).toInt())
        val deep = if (night) 0xFF1A2036.toInt() else 0xFF4A3A5E.toInt()
        ridge(GROUND_TOP - 40f, 34f, 61L, mix(deep, tint, 0.28f) and 0x00FFFFFF or 0xB0000000.toInt())
        ridge(GROUND_TOP - 10f, 22f, 62L, mix(deep, tint, 0.12f) and 0x00FFFFFF or 0xE0000000.toInt())
        // Pagoda roof silhouettes on the far ridge (code-drawn, far = no detail).
        val roof = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = mix(deep, 0xFF000000.toInt(), 0.35f) and 0x00FFFFFF or 0xC0000000.toInt() }
        for (px in listOf(260f, 980f, 1300f)) {
            val by = GROUND_TOP - 30f
            for (tier in 0 until 3) {
                val y = by - tier * 16f; val half = 26f - tier * 6f
                c.drawPath(Path().apply { moveTo(px - half - 6f, y); lineTo(px + half + 6f, y); lineTo(px + half - 4f, y - 8f); lineTo(px - half + 4f, y - 8f); close() }, roof)
                c.drawRect(px - half + 6f, y, px + half - 6f, y + 8f, roof)
            }
        }
        val soft = LivingScene.blur(out, (3f * k).roundToInt().coerceAtLeast(2))
        out.recycle()
        return soft
    }

    /** Dark, blurred grass and bushes in front of the lens (bottom strip only, to keep it small). */
    private fun foreground(w: Int, h: Int, k: Float, sky: String): Bitmap {
        val out = Bitmap.createBitmap(w, max(1, h), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val r = java.util.Random(6053L)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val col = if (sky == "night") 0xFF06090C.toInt() else 0xFF0E140A.toInt()
        var x = 0f
        while (x < w) {
            // A bush every so often, with gaps so the path stays visible.
            if (r.nextFloat() < 0.4f) {
                val bw = (40f + r.nextFloat() * 90f) * k
                val bh = h * (0.3f + r.nextFloat() * 0.45f)
                p.color = col; p.alpha = 210 + r.nextInt(45)
                c.drawOval(RectF(x, h - bh, x + bw, h + bh * 0.4f), p)
                repeat(6) {
                    val bx = x + r.nextFloat() * bw
                    c.drawLine(bx, h.toFloat(), bx + (r.nextFloat() - 0.5f) * 20f * k, h - bh * (0.8f + r.nextFloat() * 0.7f), p.apply { strokeWidth = 3f * k })
                }
                x += bw
            }
            x += (120f + r.nextFloat() * 300f) * k
        }
        val soft = LivingScene.blur(out, (12f * k).roundToInt().coerceAtLeast(2))
        out.recycle()
        return soft
    }

    /** One crowd sprite: a small hooded figure in a robe of [hue], facing right, holding a lantern (glow added per frame). */
    private fun spirit(h: Int, hue: Float): Bitmap {
        val w = (h * 0.75f).roundToInt().coerceAtLeast(4)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val s = h / 60f
        c.scale(s, s)
        val robe = CompanionRig.hsv(hue * 360f, 0.28f, 0.55f)
        val robeDark = CompanionRig.hsv(hue * 360f, 0.35f, 0.3f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(8f, 0f, 36f, 0f, robe, robeDark, Shader.TileMode.CLAMP)
        c.drawPath(Path().apply { moveTo(22f, 6f); cubicTo(34f, 6f, 36f, 18f, 34f, 26f); lineTo(38f, 58f); lineTo(6f, 58f); lineTo(10f, 26f); cubicTo(8f, 16f, 12f, 6f, 22f, 6f); close() }, p)
        p.shader = null
        p.color = 0xFF140E18.toInt()
        c.drawOval(RectF(18f, 13f, 32f, 26f), p) // the face in the hood's shadow
        p.color = 0xFFFFE2A8.toInt()
        c.drawCircle(27f, 19f, 1.3f, p); c.drawCircle(22.5f, 19f, 1.3f, p) // two small eyes
        p.color = 0xFF3A2A22.toInt(); p.strokeWidth = 1.6f
        c.drawLine(33f, 34f, 42f, 30f, p) // the lantern stick
        p.color = 0xFFFFCB7A.toInt()
        c.drawRoundRect(RectF(39.5f, 30f, 44.5f, 38f), 1.5f, 1.5f, p)
        return b
    }

    /** A plain stand-in hero when the monk picture is missing (never a blank). */
    private fun placeholderHero(h: Int): Bitmap {
        val w = (h * 0.45f).roundToInt().coerceAtLeast(4)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB9A27A.toInt() }
        c.drawCircle(w / 2f, h * 0.14f, h * 0.1f, p)
        c.drawRoundRect(RectF(w * 0.15f, h * 0.26f, w * 0.85f, h.toFloat()), w * 0.2f, w * 0.2f, p)
        return b
    }

    /** The lit edge of the hero on the light's side (same idea as the Hero scene's rim). */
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
    private val r = RectF()
    private val src = android.graphics.Rect()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = 0xFFF3E6CF.toInt() }
    private val plate = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB0140E1C.toInt() }

    /** Draws one layer picture shifted for the camera at [depth], at [top] pixels. */
    private fun layer(c: Canvas, b: Bitmap, L: Layers, cam: Float, depth: Float, top: Float = 0f) {
        val x = VillageMotion.layerShift(cam, depth) * L.k
        val sx = x.roundToInt().coerceIn(0, max(0, b.width - L.wPx))
        src.set(sx, 0, (sx + L.wPx).coerceAtMost(b.width), b.height)
        r.set(0f, top, (src.width()).toFloat(), top + b.height)
        c.drawBitmap(b, src, r, paint)
    }

    /**
     * Paints the village at frame [f] into [c] ([Layers.wPx] x [Layers.hPx] pixels). Sprites outside the view (plus a
     * margin) are skipped; [lastDrawn] and [lastCulled] count them.
     */
    @Synchronized
    fun draw(c: Canvas, L: Layers, f: Frame) {
        val p = paint
        p.reset(); p.isAntiAlias = true; p.isFilterBitmap = true
        val k = L.k; val cam = f.cam; val t = f.t; val tun = f.tun
        val dark = L.sky == "night" || L.sky == "dusk"
        c.save(); c.clipRect(0f, 0f, L.wPx.toFloat(), L.hPx.toFloat())
        c.drawColor(Color.BLACK)

        // 1. Sky (slowest), then the light: rays breathing in turn and a bloom around the light.
        layer(c, L.skyLayer, L, cam, VillageMotion.SKY)
        p.xfermode = add
        r.set(0f, 0f, L.wPx.toFloat(), L.hPx.toFloat())
        p.alpha = (255 * SceneMotion.rayAlpha(0, t, tun) * L.light.strength).roundToInt().coerceIn(0, 255); c.drawBitmap(L.raysA, null, r, p)
        p.alpha = (255 * SceneMotion.rayAlpha(1, t, tun) * L.light.strength).roundToInt().coerceIn(0, 255); c.drawBitmap(L.raysB, null, r, p)
        p.shader = L.bloom; p.alpha = (255 * tun.rays * L.light.strength).roundToInt().coerceIn(0, 255)
        c.drawRect(0f, 0f, L.wPx.toFloat(), L.hPx.toFloat(), p)
        p.shader = null; p.xfermode = null; p.alpha = 255

        // 2. Far ridges, 3. the village strip (in focus).
        layer(c, L.far, L, cam, VillageMotion.FAR)
        layer(c, L.mid, L, cam, VillageMotion.MID)

        // 4. Window and lantern glow at dusk and night, flickering gently.
        if (dark) {
            p.xfermode = add
            for ((i, g) in L.glows.withIndex()) {
                if (!VillageMotion.visible(g[0], g[2], cam)) continue
                val flick = 0.82f + 0.18f * kotlin.math.sin(t * 2.3f + i * 1.7f)
                val s = g[2] * k * 0.5f
                val x = (g[0] - cam) * k; val y = g[1] * k
                p.alpha = (150 * flick).roundToInt()
                r.set(x - s, y - s, x + s, y + s); c.drawBitmap(L.mote, null, r, p)
            }
            p.xfermode = null; p.alpha = 255
        }

        // 5. Crowd behind the hero, the hero and companions, then the crowd in front (sorted by lane).
        val heroLane = (VillageMotion.HERO_Y - VillageMotion.LANE_BACK) / (VillageMotion.LANE_FRONT - VillageMotion.LANE_BACK)
        var drawn = 0; var culled = 0
        val front = ArrayList<VillageMotion.Villager>()
        val back = ArrayList<VillageMotion.Villager>()
        for (i in 0 until f.crowd) {
            val v = VillageMotion.villager(i, t)
            if (!VillageMotion.visible(v.x, 30f, cam)) { culled++; continue }
            drawn++
            if (v.lane < heroLane) back.add(v) else front.add(v)
        }
        back.sortBy { it.lane }; front.sortBy { it.lane }
        for (v in back) villager(c, L, v, cam, dark)
        val actors = f.actors
        if (actors != null) actors(c) else {
            if (f.companions) companions(c, L, f)
            hero(c, L, f)
        }
        drawn++
        for (v in front) villager(c, L, v, cam, dark)
        lastDrawn = drawn; lastCulled = culled

        // 6. Fireflies (dusk, night) or dust in the light (dawn, day), anchored to the world so they stay put while walking.
        p.xfermode = if (SceneMotion.fireflies(L.sky)) add else screen
        for (i in 0 until tun.particles * 2) {
            val mo = SceneMotion.mote(i, t, L.sky)
            val depth = if (mo.front) VillageMotion.NEAR else VillageMotion.MID
            val x = VillageMotion.anchored(mo.x, cam, depth) * L.wPx
            val y = mo.y * L.hPx
            val s = mo.size * L.hPx * 4f
            p.alpha = (255 * mo.alpha).roundToInt().coerceIn(0, 255)
            r.set(x - s, y - s, x + s, y + s); c.drawBitmap(L.mote, null, r, p)
        }
        p.xfermode = null; p.alpha = 255

        // 7. Weather (fictional): falling petals, light rain or drifting mist.
        weather(c, L, f)

        // 8. Bokeh (Cinematic), then the blurred foreground (fastest).
        p.xfermode = screen
        for (i in 0 until tun.bokeh) {
            val mo = SceneMotion.bokeh(i, t)
            val s = mo.size * L.hPx * SceneMotion.BOKEH_RADIUS
            val x = VillageMotion.anchored(mo.x, cam, VillageMotion.NEAR) * L.wPx
            p.alpha = (255 * mo.alpha).roundToInt().coerceIn(0, 255)
            r.set(x - s, mo.y * L.hPx - s, x + s, mo.y * L.hPx + s); c.drawBitmap(L.bokehDot, null, r, p)
        }
        p.xfermode = null; p.alpha = 255
        layer(c, L.near, L, cam, VillageMotion.NEAR, L.nearTop)

        // 9. Name plates over places the hero is near (a locked place shows only "?").
        plates(c, L, f)
        f.overlay?.invoke(c)

        // 10. Warm grade and vignette.
        p.xfermode = screen; p.shader = L.grade; p.alpha = (255 * tun.grade).roundToInt()
        c.drawRect(0f, 0f, L.wPx.toFloat(), L.hPx.toFloat(), p)
        p.xfermode = null; p.shader = L.vignette; p.alpha = (255 * tun.vignette).roundToInt()
        c.drawRect(0f, 0f, L.wPx.toFloat(), L.hPx.toFloat(), p)
        p.shader = null; p.alpha = 255
        c.restore()
        L.frames++
    }

    private fun villager(c: Canvas, L: Layers, v: VillageMotion.Villager, cam: Float, dark: Boolean) {
        val k = L.k
        val b = L.crowd[(v.hue * L.crowd.size).toInt().coerceIn(0, L.crowd.size - 1)]
        val sc = VillageMotion.laneScale(v.lane) * v.size
        val x = (v.x - cam) * k; val feet = VillageMotion.laneY(v.lane) * k
        val hh = b.height * sc; val ww = b.width * sc
        val lift = v.bob * 3f * k * sc
        // Shadow on the ground.
        c.save(); c.translate(x, feet); c.scale(ww * 0.45f, hh * 0.06f)
        paint.shader = L.shadow; c.drawCircle(0f, 0f, 1f, paint); paint.shader = null
        c.restore()
        m.reset()
        m.postScale(v.facing * sc, sc, 0f, 0f)
        m.postTranslate(x - v.facing * ww / 2, feet - hh - lift)
        // Back lane: a touch of haze (alpha), front: full.
        paint.alpha = (255 * (0.78f + 0.22f * v.lane)).roundToInt()
        c.drawBitmap(b, m, paint)
        paint.alpha = 255
        if (dark) {
            // The lantern's glow, on the side the spirit faces.
            val lx = x + v.facing * ww * 0.37f; val ly = feet - hh * 0.43f - lift
            val s = 16f * k * sc
            paint.xfermode = add; paint.alpha = 170
            r.set(lx - s, ly - s, lx + s, ly + s); c.drawBitmap(L.mote, null, r, paint)
            paint.xfermode = null; paint.alpha = 255
        }
    }

    internal fun hero(c: Canvas, L: Layers, f: Frame) {
        val hero = L.hero ?: return
        val k = L.k
        val body = VillageMotion.body(f.hero, f.t, f.tun.breath)
        val x = (f.hero.x - f.cam) * k; val feet = VillageMotion.HERO_Y * k
        // Shadow, cast away from the light.
        val away = if (L.light.x < 0.5f) 1f else -1f
        c.save(); c.translate(x + away * hero.height * 0.06f, feet)
        c.scale(hero.height * (0.2f + 0.02f * (body.dy / 6f)), hero.height * 0.035f); c.skew(away * 0.35f, 0f)
        paint.shader = L.shadow; c.drawCircle(0f, 0f, 1f, paint); paint.shader = null
        c.restore()
        m.reset()
        m.postTranslate(-hero.width / 2f, -hero.height.toFloat())
        m.postScale(f.hero.facing * body.sx, body.sy)
        m.postRotate(body.tilt)
        m.postTranslate(x, feet + body.dy * k)
        c.drawBitmap(hero, m, paint)
        L.heroRim?.let {
            paint.xfermode = add; paint.alpha = (255 * f.tun.rim * L.light.strength).roundToInt().coerceIn(0, 255)
            c.drawBitmap(it, m, paint)
            paint.xfermode = null; paint.alpha = 255
        }
    }

    private fun companions(c: Canvas, L: Layers, f: Frame) {
        val k = L.k
        val unit = VillageMotion.HERO_H * k * 0.46f
        val plans = listOf(BodyPlan.QUAD, BodyPlan.BIRD)
        val art = CompanionArt.ready
        val crew = f.crew
        for ((i, fl) in f.followers.withIndex()) {
            val real = crew?.getOrNull(i)
            if (crew != null && real == null) continue
            val plan = real?.plan ?: plans[i % plans.size]
            if (!VillageMotion.visible(fl.x, 60f, f.cam)) continue
            val action = if (fl.moving) CompanionAction.WALK else CompanionAction.IDLE
            val pose = CompanionRig.pose(plan, action, f.t + i * 1.3f).copy(dx = 0f, facing = fl.facing)
            val u = if (plan == BodyPlan.BIRD) unit * 0.85f else unit
            // P6-05: a real companion keeps its own identity look and form (free local creature, D221); the proof pair
            // uses the proof looks and the painted proof pieces.
            val shape = if (real != null) CompanionRig.form(real.form, real.forms) else CompanionRig.form(f.form, CompanionArt.FORMS)
            CompanionPainter.draw(c, real?.look ?: CompanionLooks.of(plan), plan, shape, pose, (fl.x - f.cam) * k, (VillageMotion.HERO_Y + 8f) * k, u,
                L.light.x < 0.5f, painted = if (real == null && art) CompanionArt.piecesFor(plan, f.form, CompanionArt.FORMS) else null)
        }
    }

    private fun weather(c: Canvas, L: Layers, f: Frame) {
        val p = paint
        when (f.weather) {
            VillageMotion.Weather.CLEAR -> Unit
            VillageMotion.Weather.PETALS -> {
                p.color = 0xFFF6B8CF.toInt()
                for (i in 0 until 26) {
                    val d = VillageMotion.petal(i, f.t)
                    val x = VillageMotion.anchored(d.x, f.cam, VillageMotion.MID) * L.wPx; val y = d.y * L.hPx; val s = d.size * L.hPx
                    p.alpha = (255 * d.alpha).roundToInt()
                    c.save(); c.translate(x, y); c.rotate(d.turn); r.set(-s, -s * 0.55f, s, s * 0.55f); c.drawOval(r, p); c.restore()
                }
                p.alpha = 255
            }
            VillageMotion.Weather.RAIN -> {
                p.color = 0xFFC8D4F0.toInt(); p.strokeWidth = 1.2f * L.k; p.strokeCap = Paint.Cap.ROUND
                for (i in 0 until 70) {
                    val d = VillageMotion.rain(i, f.t)
                    val x = d.x * L.wPx; val y = d.y * L.hPx; val len = d.size * L.hPx
                    p.alpha = (255 * d.alpha).roundToInt()
                    c.drawLine(x, y, x - len * 0.2f, y + len, p)
                }
                p.alpha = 255
            }
            VillageMotion.Weather.MIST -> {
                for (band in 0 until 2) {
                    val y = L.hPx * (0.62f + band * 0.14f)
                    val drift = (kotlin.math.sin(f.t / (11f + band * 4f)) * 0.5f + 0.5f)
                    p.shader = LinearGradient(0f, y - L.hPx * 0.08f, 0f, y + L.hPx * 0.08f, intArrayOf(0x00FFFFFF, 0x38E8E4F4, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
                    p.alpha = (140 + 80 * drift).roundToInt()
                    c.drawRect(0f, y - L.hPx * 0.08f, L.wPx.toFloat(), y + L.hPx * 0.08f, p)
                    p.shader = null
                }
                p.alpha = 255
            }
        }
    }

    /** Just above the roof (houses) or the gate's top, in units. */
    private fun plateY(p: VillageMotion.Place): Float = when (p.kind) {
        Kind.HOME, Kind.HOUSE -> (if (p.back) GROUND_TOP + 22f else PATH_TOP + 4f) - HOUSE_H * p.scale - 6f
        Kind.GATE -> GROUND_TOP - 150f
        Kind.LANTERN -> LANTERN_TOP - 10f
        Kind.GARDEN -> PATH_TOP - 30f
    }

    private fun plates(c: Canvas, L: Layers, f: Frame) {
        val k = L.k
        text.textSize = 12f * k
        for (pl in L.places) {
            if (pl.kind == Kind.LANTERN || pl.kind == Kind.GARDEN) continue
            val near = 1f - (kotlin.math.abs(pl.x - f.hero.x) - 120f) / 120f
            val a = near.coerceIn(0f, 1f)
            if (a <= 0f || !VillageMotion.visible(pl.x, 80f, f.cam)) continue
            val label = if (locked(pl, L.gateLocked)) "?" else pl.name
            val x = (pl.x - f.cam) * k
            val y = plateY(pl) * k
            val tw = text.measureText(label) + 14f * k
            plate.alpha = (176 * a).roundToInt(); text.alpha = (255 * a).roundToInt()
            r.set(x - tw / 2, y - 13f * k, x + tw / 2, y + 5f * k)
            c.drawRoundRect(r, 6f * k, 6f * k, plate)
            c.drawText(label, x, y, text)
        }
    }
}

/** The two proof companions' looks (the same fixed pair as the P5-08p proof, so every screenshot shows the same creatures). */
object CompanionLooks {
    private val looks = mapOf(BodyPlan.QUAD to CompanionRig.look(20261215L), BodyPlan.BIRD to CompanionRig.look(8L))
    fun of(plan: BodyPlan): CompanionLook = looks.getValue(plan)
}
