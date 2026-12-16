package com.hobbies.tracker.story

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * P6-02/P6-03 proof (Hobbies Test only today): a short LOCAL cinematic sequence over pictures that already exist
 * (camera pan and zoom, fades, a flash or an impact, light particles, letterbox bars, typed captions and speech
 * bubbles drawn as app text). Pure maths: no Android, no clock, no randomness (every frame is a function of the
 * script and the time), so it is unit tested and two runs always look the same. Nothing here is saved, paid or sent;
 * replaying a scene creates no job (design P6-02 §3.2).
 */
object Cinematic {
    /** How a shot comes in. FADE: cross-fade from the shot before; FLASH: a white flash; IMPACT: flash plus a shake. */
    enum class Enter { CUT, FADE, FLASH, IMPACT }

    /** Light particles drawn over a shot (all generated, no picture). */
    enum class Fx { NONE, PETALS, RAIN, EMBERS, FIREFLIES, SPARKS }

    /** The camera: centre as fractions of the picture (0..1), [zoom] 1 = the picture just covers the screen. */
    data class Cam(val cx: Float, val cy: Float, val zoom: Float)

    /** A speech bubble: who speaks, the line, and where it sits (fractions of the screen). */
    data class Bubble(val speaker: String, val text: String, val x: Float, val y: Float)

    data class Shot(
        val picture: String,
        val ms: Int,
        val from: Cam,
        val to: Cam,
        val enter: Enter = Enter.FADE,
        val fx: Fx = Fx.NONE,
        val caption: String? = null,
        val bubble: Bubble? = null,
        /** A nearer picture with a transparent background, moved faster than [picture]: depth (HD-2D parallax). */
        val layer: String? = null,
        /** Soft light rays from the top. */
        val rays: Boolean = false,
        /** Tilt-shift: the top and bottom of the picture blurred, the middle sharp (miniature look). */
        val tilt: Boolean = false,
        /** Manga speed lines from the edges. */
        val speedLines: Boolean = false,
        /** A pulsing glow at this point of the screen (fractions), e.g. a lantern. */
        val glow: Pair<Float, Float>? = null,
        /** A big centred title card. */
        val title: String? = null,
        /** What TalkBack reads for the picture. Never a name or place past the spoiler wall. */
        val alt: String,
    )

    data class Script(val id: String, val shots: List<Shot>) {
        init { require(shots.isNotEmpty() && shots.all { it.ms > 0 }) }
        val totalMs: Long = shots.sumOf { it.ms.toLong() }
        /** Start time of shot [i] (ms). */
        fun start(i: Int): Long = shots.take(i).sumOf { it.ms.toLong() }
    }

    const val ENTER_MS = 650
    const val FLASH_MS = 380
    const val SHAKE_MS = 420
    const val LETTERBOX_MS = 700
    const val TYPE_DELAY_MS = 350
    const val TYPE_CPS = 40
    const val BUBBLE_IN_MS = 550
    const val BUBBLE_FADE_MS = 280

    /** Everything one frame needs. [mix] = how much of the current shot covers the previous one (1 = only current). */
    data class Frame(
        val index: Int,
        val localMs: Int,
        val p: Float,
        val cam: Cam,
        val prev: Int,
        val mix: Float,
        val flash: Float,
        val shakeX: Float,
        val shakeY: Float,
        val chars: Int,
        val bubbleAlpha: Float,
        val letterbox: Float,
        val done: Boolean,
        val still: Boolean = false,
    )

    /** Smooth start and end (cubic). */
    fun ease(x: Float): Float { val k = x.coerceIn(0f, 1f); return k * k * (3f - 2f * k) }

    private fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k
    fun lerp(a: Cam, b: Cam, k: Float) = Cam(lerp(a.cx, b.cx, k), lerp(a.cy, b.cy, k), lerp(a.zoom, b.zoom, k))

    /** Which shot runs at [tMs] (clamped to the script). */
    fun shotAt(s: Script, tMs: Long): Int {
        var acc = 0L
        s.shots.forEachIndexed { i, sh -> acc += sh.ms; if (tMs < acc) return i }
        return s.shots.lastIndex
    }

    /** The frame at [tMs] since the scene started. At or past the end: the last frame, [Frame.done] true. */
    fun frame(s: Script, tMs: Long): Frame {
        val t = tMs.coerceAtLeast(0L)
        val done = t >= s.totalMs
        val i = shotAt(s, t)
        val sh = s.shots[i]
        val local = (t - s.start(i)).coerceIn(0L, sh.ms.toLong()).toInt()
        val p = ease(local / sh.ms.toFloat())
        val prev = if (i > 0 && sh.enter == Enter.FADE && local < ENTER_MS) i - 1 else -1
        val mix = if (prev >= 0) ease(local / ENTER_MS.toFloat()) else 1f
        val flash = when (sh.enter) {
            Enter.FLASH -> if (local < FLASH_MS) 1f - local / FLASH_MS.toFloat() else 0f
            Enter.IMPACT -> if (local < FLASH_MS / 2) 1f - local / (FLASH_MS / 2f) else 0f
            else -> 0f
        }
        var sx = 0f; var sy = 0f
        if (sh.enter == Enter.IMPACT && local < SHAKE_MS) {
            val k = local / SHAKE_MS.toFloat()
            val a = 0.025f * (1f - k)
            sx = a * sin(k * 38f); sy = a * 0.7f * cos(k * 31f)
        }
        val chars = sh.caption?.let { c -> (((local - TYPE_DELAY_MS).coerceAtLeast(0) * TYPE_CPS) / 1000).coerceIn(0, c.length) } ?: 0
        val bubble = if (sh.bubble == null) 0f else {
            val inK = ((local - BUBBLE_IN_MS) / BUBBLE_FADE_MS.toFloat()).coerceIn(0f, 1f)
            val outK = ((sh.ms - local) / BUBBLE_FADE_MS.toFloat()).coerceIn(0f, 1f)
            minOf(inK, outK)
        }
        val lb = minOf(1f, t / LETTERBOX_MS.toFloat(), ((s.totalMs - t) / LETTERBOX_MS.toFloat()).coerceAtLeast(0f))
        return Frame(i, local, p, lerp(sh.from, sh.to, p), prev, mix, flash, sx, sy, chars, bubble, ease(lb), done)
    }

    /**
     * The still version of shot [i] (Android "Remove animations", Motion Off, or the proof's Still choice): no camera
     * move (the middle of the move), no fade, flash or shake, the whole caption and bubble, bars on.
     */
    fun still(s: Script, i: Int): Frame {
        val k = i.coerceIn(0, s.shots.lastIndex)
        val sh = s.shots[k]
        return Frame(k, sh.ms / 2, 0.5f, lerp(sh.from, sh.to, 0.5f), -1, 1f, 0f, 0f, 0f, sh.caption?.length ?: 0,
            if (sh.bubble != null) 1f else 0f, 1f, done = false, still = true)
    }

    /** Time to jump to for "next shot" (a tap during play); past the last shot = the end. */
    fun nextShotStart(s: Script, tMs: Long): Long {
        val i = shotAt(s, tMs)
        return if (i >= s.shots.lastIndex) s.totalMs else s.start(i + 1)
    }

    /**
     * The part of a picture ([iw] x [ih]) that fills a [w] x [h] screen for camera [cam] ("cover": no empty edges),
     * kept inside the picture: x, y, width, height in picture pixels.
     */
    fun crop(iw: Int, ih: Int, w: Float, h: Float, cam: Cam): IntArray {
        if (iw <= 0 || ih <= 0 || w <= 0f || h <= 0f) return intArrayOf(0, 0, iw.coerceAtLeast(1), ih.coerceAtLeast(1))
        val cover = maxOf(w / iw, h / ih) * cam.zoom.coerceAtLeast(1f)
        val cw = (w / cover).coerceIn(1f, iw.toFloat())
        val ch = (h / cover).coerceIn(1f, ih.toFloat())
        val x = (cam.cx * iw - cw / 2f).coerceIn(0f, iw - cw)
        val y = (cam.cy * ih - ch / 2f).coerceIn(0f, ih - ch)
        return intArrayOf(x.toInt(), y.toInt(), cw.toInt().coerceAtMost(iw - x.toInt()), ch.toInt().coerceAtMost(ih - y.toInt()))
    }

    /** The nearer layer moves 1.8x as far as the background and sits a little closer (parallax depth). */
    fun layerCam(sh: Shot, p: Float): Cam {
        val k = 1.8f
        val cx = (sh.from.cx + (sh.to.cx - sh.from.cx) * p * k).coerceIn(0f, 1f)
        val cy = (sh.from.cy + (sh.to.cy - sh.from.cy) * p * k).coerceIn(0f, 1f)
        return Cam(cx, cy, lerp(sh.from.zoom, sh.to.zoom, p) * 1.06f)
    }

    /** One particle: position (fractions of the screen), size (fraction of the screen width), alpha, turn (degrees). */
    data class Particle(val x: Float, val y: Float, val size: Float, val alpha: Float, val turn: Float)

    /** How many particles a kind draws. */
    fun count(fx: Fx): Int = when (fx) { Fx.NONE -> 0; Fx.RAIN -> 90; Fx.PETALS -> 34; Fx.EMBERS -> 40; Fx.FIREFLIES -> 26; Fx.SPARKS -> 48 }

    /** A fixed pseudo-random number 0..1 for (seed, i, k): the same every run. */
    fun hash(seed: Int, i: Int, k: Int): Float {
        var h = seed * 374761393 + i * 668265263 + k * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0xFFFFFF) / 16777216f
    }

    private fun wrap(v: Float) = v - floor(v)

    /**
     * Particle [i] of kind [fx] at [sec] seconds into the shot. SPARKS burst out from the centre during the first
     * second and are gone after it (alpha 0).
     */
    fun particle(fx: Fx, seed: Int, i: Int, sec: Float): Particle {
        val r1 = hash(seed, i, 1); val r2 = hash(seed, i, 2); val r3 = hash(seed, i, 3); val r4 = hash(seed, i, 4)
        return when (fx) {
            Fx.NONE -> Particle(0f, 0f, 0f, 0f, 0f)
            Fx.PETALS -> Particle(
                wrap(r1 + sec * 0.035f * (0.5f + r2) + 0.03f * sin(sec * 1.3f + r3 * 6.28f)),
                wrap(r2 + sec * 0.055f * (0.6f + r4)),
                0.012f + 0.014f * r3, 0.55f + 0.4f * r4, sec * 90f * (r3 - 0.5f) + r1 * 360f)
            Fx.RAIN -> Particle(
                wrap(r1 - sec * 0.10f), wrap(r2 + sec * (1.2f + r3)),
                0.0025f + 0.002f * r4, 0.18f + 0.25f * r3, 12f)
            Fx.EMBERS -> Particle(
                wrap(r1 + 0.025f * sin(sec * (1f + r3) + r2 * 6.28f)),
                1f - wrap(r2 + sec * 0.07f * (0.5f + r3)),
                0.004f + 0.007f * r4, (0.45f + 0.55f * sin(sec * (2f + 3f * r1) + r4 * 6.28f)).coerceIn(0f, 1f), 0f)
            Fx.FIREFLIES -> Particle(
                (r1 + 0.04f * sin(sec * 0.6f + r3 * 6.28f)).coerceIn(0f, 1f),
                (0.35f + 0.6f * r2 + 0.03f * cos(sec * 0.8f + r4 * 6.28f)).coerceIn(0f, 1f),
                0.006f + 0.006f * r3, (0.5f + 0.5f * sin(sec * (1.4f + r4) + r1 * 6.28f)).coerceIn(0f, 1f), 0f)
            Fx.SPARKS -> {
                val a = r1 * 2f * PI.toFloat()
                val d = sec * (0.35f + 0.65f * r2)
                Particle(0.5f + cos(a) * d * 0.9f, 0.5f + sin(a) * d * 0.6f + sec * sec * 0.15f,
                    0.004f + 0.006f * r3, (1f - sec).coerceIn(0f, 1f), a * 57.3f)
            }
        }
    }
}
