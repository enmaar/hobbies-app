package com.hobbies.tracker.rpg

import com.hobbies.tracker.ui.fx.MotionLevel
import kotlin.math.PI
import kotlin.math.sin

/**
 * D146 (free motion test, early no-spend slice of P4-10): the numbers behind the living Hero scene.
 * Pure maths only (no Android), so every rule here is unit-tested: how much the hero breathes, how the camera drifts,
 * where each firefly or dust mote is at a given time, and how the calm rules (night, driving, Remove animations)
 * slow or stop it. [LivingScene] does the drawing.
 */
enum class SceneStyle(val label: String) {
    /** The old still picture, unchanged. */
    STILL("Still picture"),
    /** Soft: a little breathing, light depth of field, a few motes. */
    GENTLE("Gentle"),
    /** Full HD-2D: strong depth of field, blurred foreground, more light rays and fireflies. */
    LIVELY("Lively");

    fun next(): SceneStyle = entries[(ordinal + 1) % entries.size]
}

/** Every strength the scene uses, for one style at one motion level. 0 always means "off". */
data class SceneTuning(
    /** The motion clock runs this much faster or slower; 0 = a still frame (effects stay, nothing moves). */
    val speed: Float,
    /** Breathing: vertical stretch at the top of a breath (fraction of the hero's height). */
    val breath: Float,
    /** Camera drift: how far the scene slides, as a fraction of its width. */
    val camera: Float,
    /** Particles (fireflies at dusk and night, dust in the light by day). */
    val particles: Int,
    /** Light rays and bloom strength, 0..1. */
    val rays: Float,
    /** Side light / rim on the hero, 0..1. */
    val rim: Float,
    /** Depth of field: blur radius of the far background, as a fraction of the width (baked once). */
    val farBlur: Float,
    /** A blurred, darker foreground strip that slides faster than the rest. */
    val foreground: Boolean,
    /** Warm colour grade, 0..1. */
    val grade: Float,
    /** Dark corners, 0..1. */
    val vignette: Float,
)

object SceneMotion {
    const val BREATH_PERIOD_S = 4.2f
    const val SWAY_PERIOD_S = 7.5f
    const val CAMERA_PERIOD_S = 16f
    /** Frames per second for the living scene: smooth enough for slow motion, kinder to the battery than 60. */
    const val FPS = 30
    /** How long the frame loop sleeps between frames: a little under one frame, then it waits for the next refresh. */
    const val FRAME_SLEEP_MS = 1000L / FPS - 6L
    /** Parallax: far background, middle (home and hero) and front layers move this much of the camera drift. */
    const val FAR = 0.45f
    const val MID = 1f
    const val NEAR = 1.6f
    /** The whole picture is zoomed in this much so the drift never shows an edge. */
    const val BASE_ZOOM = 1.04f

    /** Which style the Hero screen draws: the owner's pick, and the still picture whenever the build may not show it. */
    fun effective(pick: SceneStyle, allowed: Boolean): SceneStyle = if (allowed) pick else SceneStyle.STILL

    /**
     * The strengths for [style] at [level]. FULL = as designed; CALM (night 21:00-04:00, or driving) = slower, smaller
     * and fewer, nothing bright; OFF (Remove animations or Motion Off) = one still frame with the same light and depth.
     */
    fun tuning(style: SceneStyle, level: MotionLevel): SceneTuning? {
        val base = when (style) {
            SceneStyle.STILL -> return null
            SceneStyle.GENTLE -> SceneTuning(1f, 0.010f, 0.006f, 10, 0.45f, 0.45f, 0.004f, false, 0.55f, 0.55f)
            SceneStyle.LIVELY -> SceneTuning(1f, 0.014f, 0.012f, 22, 0.85f, 0.8f, 0.009f, true, 0.85f, 0.75f)
        }
        return when (level) {
            MotionLevel.FULL -> base
            MotionLevel.CALM -> base.copy(speed = 0.5f, breath = base.breath * 0.6f, camera = base.camera * 0.4f,
                particles = base.particles * 2 / 5, rays = base.rays * 0.5f)
            MotionLevel.OFF -> base.copy(speed = 0f)
        }
    }

    private fun wave(t: Float, period: Float, phase: Float = 0f): Float = sin(2f * PI.toFloat() * t / period + phase)

    /** -1..1: where in a breath the hero is ([t] in seconds of motion time). */
    fun breath(t: Float): Float = wave(t, BREATH_PERIOD_S)

    /** The hero's scale around the feet: a breath stretches up a little and narrows a touch. */
    fun heroScale(t: Float, tun: SceneTuning): Pair<Float, Float> {
        val b = breath(t)
        return (1f - tun.breath * 0.35f * b) to (1f + tun.breath * b)
    }

    /** A tiny weight shift, in degrees, around the feet. */
    fun sway(t: Float, tun: SceneTuning): Float = wave(t, SWAY_PERIOD_S, 1.3f) * tun.breath * 40f

    /** Camera drift, in fractions of the width (x) and height (y). A slow figure-of-eight, never a jump. */
    fun camera(t: Float, tun: SceneTuning): Pair<Float, Float> =
        (wave(t, CAMERA_PERIOD_S) * tun.camera) to (wave(t, CAMERA_PERIOD_S / 2f, 0.7f) * tun.camera * 0.35f)

    /** A slow zoom breath of the camera on top of [BASE_ZOOM]. */
    fun zoom(t: Float, tun: SceneTuning): Float = BASE_ZOOM + (wave(t, CAMERA_PERIOD_S * 1.3f, 2f) + 1f) * tun.camera * 0.6f

    /** One light ray's strength, 0..1, for ray [i]: each breathes at its own pace. */
    fun rayAlpha(i: Int, t: Float, tun: SceneTuning): Float =
        (tun.rays * (0.55f + 0.45f * wave(t, 5.5f + i * 1.7f, i * 1.9f))).coerceIn(0f, 1f)

    /** Where the light comes from, per sky, as fractions of the picture, and its colour. */
    data class Light(val x: Float, val y: Float, val color: Int, val strength: Float, val warm: Boolean)

    fun light(sky: String): Light = when (sky) {
        "dawn" -> Light(0.10f, 0.18f, 0xFFFFB38A.toInt(), 0.85f, true)
        "day" -> Light(0.22f, -0.08f, 0xFFFFF1C8.toInt(), 1f, true)
        "dusk" -> Light(0.90f, 0.22f, 0xFFFF9A5A.toInt(), 0.95f, true)
        else -> Light(0.86f, 0.06f, 0xFFA9C4FF.toInt(), 0.5f, false) // moonlight
    }

    /** Fireflies at dusk and night; drifting dust in the light at dawn and by day. */
    fun fireflies(sky: String): Boolean = sky == "dusk" || sky == "night"

    /** One particle at time [t]: position in fractions of the picture, size (fraction of height), brightness and layer. */
    data class Mote(val x: Float, val y: Float, val size: Float, val alpha: Float, val front: Boolean)

    /**
     * Particle [i] of a scene at time [t]. Fully determined by ([i], [t], [seed]): no stored state, so a frame can be
     * drawn at any moment and tests can check every position. Positions stay inside the picture (they wrap around).
     */
    fun mote(i: Int, t: Float, sky: String, seed: Int = 7): Mote {
        val r = java.util.Random((seed * 7919L) + i * 104729L)
        val bx = r.nextFloat(); val by = r.nextFloat(); val ph = r.nextFloat() * 6.283f
        val sp = 0.6f + r.nextFloat() * 0.8f
        val front = r.nextFloat() < 0.25f
        return if (fireflies(sky)) {
            // Low over the ground, wandering in slow loops, blinking.
            val x = wrap(bx + 0.035f * wave(t * sp, 9f, ph) + 0.004f * t * sp)
            val y = (0.42f + by * 0.5f + 0.03f * wave(t * sp, 6.5f, ph * 1.3f)).coerceIn(0.02f, 0.98f)
            val blink = (0.5f + 0.5f * wave(t, 2.6f + sp * 1.4f, ph)).let { it * it }
            Mote(x, y, if (front) 0.012f else 0.006f, (0.25f + 0.75f * blink).coerceIn(0f, 1f), front)
        } else {
            // Dust in the light: rising slowly, drifting with the air.
            val x = wrap(bx + 0.006f * t * sp + 0.012f * wave(t * sp, 7f, ph))
            val y = wrap(by - 0.008f * t * sp)
            val tw = 0.5f + 0.5f * wave(t, 3.4f + sp, ph)
            Mote(x, y, if (front) 0.007f else 0.0035f, (0.18f + 0.42f * tw).coerceIn(0f, 1f), front)
        }
    }

    private fun wrap(v: Float): Float { val m = v % 1f; return if (m < 0f) m + 1f else m }

    /** Whether a new frame is due ([nowNs] and [lastNs] from the frame clock): caps the scene at [FPS]. */
    fun frameDue(nowNs: Long, lastNs: Long): Boolean = lastNs == 0L || nowNs - lastNs >= 1_000_000_000L / FPS - 2_000_000L
}
