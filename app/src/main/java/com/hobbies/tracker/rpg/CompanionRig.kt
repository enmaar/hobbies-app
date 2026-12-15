package com.hobbies.tracker.rpg

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * P5-08p rig proof (D217, design `reports/P5-08-10_design.md` §3 Motion): a companion is a few painted pieces on a rig
 * template, moved in code. Pure maths only (no Android), so every rule is unit-tested: where each piece is at time t
 * for each action, how a form grows while keeping the same look, and the timing of the local evolution clip.
 * [CompanionPainter] does the drawing. Hobbies Test only; nothing here is saved, paid or sent.
 *
 * Rig units: the companion's ground point is (0, 0), y grows downwards, 1 unit = the creature's base height. It faces
 * right; the painter mirrors it for the other way.
 */
enum class BodyPlan(val label: String) {
    /** Four-legged (fox / cat / wolf like). */
    QUAD("Four-legged"),
    /** Bird (wings, two legs, tail feathers). */
    BIRD("Bird"),
}

enum class CompanionAction(val label: String) { IDLE("Idle"), WALK("Walk"), SLEEP("Sleep"), JUMP("Jump"), SIGNATURE("Signature") }

/** The moving pieces. Not every plan uses every piece. */
enum class Part { BODY, HEAD, TAIL, EAR, LEG_FRONT_NEAR, LEG_FRONT_FAR, LEG_BACK_NEAR, LEG_BACK_FAR, WING_NEAR, WING_FAR }

/** One creature's identity: the same in every form (D217 "same markings and palette, same identity version"). */
data class CompanionLook(
    val seed: Long,
    /** Colours as 0xAARRGGBB. */
    val base: Int, val dark: Int, val belly: Int, val accent: Int, val eye: Int,
    /** Markings on the body: (x, y, radius) in body units (-1..1). */
    val spots: List<Triple<Float, Float, Float>>,
)

/** How big and how grand one form is (form 0 = the start form). Shape only; the look never changes. */
data class FormShape(
    val index: Int, val count: Int,
    /** Height multiplier of the whole creature. */
    val scale: Float,
    /** Horns (four-legged) or crest (bird) length, 0 = none. */
    val horns: Float,
    /** Tail length / plume size multiplier. */
    val tail: Float,
    /** Wing span multiplier (bird) or mane size (four-legged). */
    val span: Float,
    /** A soft glow around the creature (final forms), 0..1. */
    val aura: Float,
    /** P5-08a (D314): spines / back plumes along the back, from the 66 % form on (a new feature, not only size). */
    val spines: Float = 0f,
    /** P5-08a (D314): a crown (branching antlers or a crown plume) and a glowing tail tip, only in the final form. */
    val crown: Float = 0f,
)

/** One frame of the rig: the whole body's move, then a turn for each piece around its own joint. */
data class RigPose(
    /** Whole creature offset in rig units (x along the ground, y up is negative). */
    val dx: Float, val dy: Float,
    /** Whole body tilt in degrees. */
    val tilt: Float,
    /** Squash and stretch around the ground point. */
    val sx: Float, val sy: Float,
    /** 1 = facing right, -1 = facing left. */
    val facing: Float,
    /** Rotation in degrees of each piece around its joint. */
    val turn: Map<Part, Float>,
    /** 0 = open, 1 = closed. */
    val eyesClosed: Float,
    /** Extra signature glow, 0..1. */
    val glow: Float,
    /** Sleep "z" marks visible. */
    val zzz: Boolean,
)

object CompanionRig {
    /** Walk range: how far the companion strolls from its spot, in rig units, and the time for one way. */
    const val WALK_RANGE = 1.1f
    const val WALK_LEG_S = 3.2f
    /** Evolution clip length (D217: about 3 s, skippable). */
    const val CLIP_S = 3f
    /** Form counts the owner can compare on the taste card (D222: A = 4, B = 3, C = 5). */
    val FORM_COUNTS = listOf(3, 4, 5)

    private const val TAU = (2.0 * PI).toFloat()
    private fun wave(t: Float, period: Float, phase: Float = 0f) = sin(TAU * t / period + phase)

    /** The parts a plan moves (the painter draws exactly these). */
    fun parts(plan: BodyPlan): List<Part> = when (plan) {
        BodyPlan.QUAD -> listOf(Part.TAIL, Part.LEG_BACK_FAR, Part.LEG_FRONT_FAR, Part.BODY, Part.LEG_BACK_NEAR, Part.LEG_FRONT_NEAR, Part.HEAD, Part.EAR)
        BodyPlan.BIRD -> listOf(Part.WING_FAR, Part.TAIL, Part.LEG_BACK_FAR, Part.LEG_BACK_NEAR, Part.BODY, Part.HEAD, Part.WING_NEAR)
    }

    /**
     * The look for a creature [seed]: one hue family, a darker shade, a light belly, an accent, and 3-5 markings.
     * Pure and deterministic, so the same seed always gives the same creature.
     */
    fun look(seed: Long): CompanionLook {
        val r = java.util.Random(seed)
        val hue = r.nextFloat() * 360f
        val accentHue = (hue + 150f + r.nextFloat() * 60f) % 360f
        val spots = List(3 + r.nextInt(3)) { Triple(-0.6f + r.nextFloat() * 1.0f, -0.55f + r.nextFloat() * 0.5f, 0.12f + r.nextFloat() * 0.12f) }
        return CompanionLook(
            seed = seed,
            base = hsv(hue, 0.55f, 0.85f), dark = hsv(hue, 0.7f, 0.42f), belly = hsv(hue, 0.18f, 0.97f),
            accent = hsv(accentHue, 0.75f, 0.95f), eye = hsv(accentHue, 0.9f, 0.55f), spots = spots,
        )
    }

    /** HSV (h 0..360, s and v 0..1) to opaque 0xAARRGGBB, without Android so it can be unit-tested. */
    fun hsv(h: Float, s: Float, v: Float): Int {
        val c = v * s
        val hp = ((h % 360f) + 360f) % 360f / 60f
        val x = c * (1f - abs(hp % 2f - 1f))
        val (r1, g1, b1) = when (floor(hp).toInt()) {
            0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
        }
        val m = v - c
        fun ch(f: Float) = ((f + m) * 255f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(r1) shl 16) or (ch(g1) shl 8) or ch(b1)
    }

    /**
     * Form [index] of [count]: the creature grows and gains horns or a crest, a fuller tail, a bigger mane or wings,
     * and in the final form a soft aura. Growth is even across the forms, so 3, 4 or 5 forms all end at the same
     * final shape.
     */
    fun form(index: Int, count: Int): FormShape {
        require(count >= 2 && index in 0 until count)
        val f = index / (count - 1).toFloat()
        return FormShape(
            index = index, count = count,
            scale = 0.72f + 0.48f * f,
            horns = if (f < 0.3f) 0f else 0.15f + 0.35f * f,
            tail = 0.8f + 0.7f * f,
            span = 0.85f + 0.65f * f,
            aura = if (index == count - 1) 1f else 0f,
            spines = if (f < 0.6f) 0f else 0.6f + 0.4f * f,
            crown = if (index == count - 1) 1f else 0f,
        )
    }

    /**
     * P5-08a (D314): the features a form shows. Each later form shows every earlier feature plus at least one new one
     * (horns/crest and mane, then spines, then a crown, glowing tail and aura), so an evolution is never only "bigger".
     */
    fun features(f: FormShape): Set<String> = buildSet {
        if (f.horns > 0f) add("horns"); if (f.span > 1.05f) add("mane"); if (f.spines > 0f) add("spines")
        if (f.crown > 0f) { add("crown"); add("tailglow") }; if (f.aura > 0f) add("aura")
    }

    /**
     * When each form is reached, as a fraction of the title's progress (D216/D222): the start form at 0, the middle
     * forms spread evenly, and the final form only at a true finish (1.0, never by progress alone).
     */
    fun thresholds(count: Int): List<Float> {
        require(count >= 2)
        return List(count) { i -> if (i == count - 1) 1f else i / (count - 1).toFloat() }
    }

    /** The form reached at [progress] (0..1) of [count] forms; the final form needs [finished]. */
    fun formAt(progress: Float, count: Int, finished: Boolean): Int {
        if (finished) return count - 1
        val th = thresholds(count)
        var best = 0
        for (i in 0 until count - 1) if (progress >= th[i]) best = i
        return best
    }

    /** Half the width a companion can take up, in rig units at scale 1: the walk range plus the final form's body. */
    const val REACH = WALK_RANGE / 2 + 0.75f * 1.2f

    /**
     * Where a companion stands (its ground point x, in picture pixels): [offset] hero heights from the hero's feet,
     * clamped so the whole walk range and the final form stay inside the picture of width [w] (review H1: never cut off).
     */
    fun place(feetX: Float, heroH: Float, offset: Float, w: Float, unit: Float): Float {
        val margin = REACH * unit + w * 0.04f
        return if (margin * 2 >= w) w / 2 else (feetX + offset * heroH).coerceIn(margin, w - margin)
    }

    /** The rig at motion time [t] (seconds) doing [action]. Deterministic: the same inputs give the same pose. */
    fun pose(plan: BodyPlan, action: CompanionAction, t: Float): RigPose {
        val turn = HashMap<Part, Float>()
        var dx = 0f; var dy = 0f; var tilt = 0f; var sx = 1f; var sy = 1f; var facing = 1f
        var eyes = blink(t); var glow = 0f; var zzz = false
        val breath = wave(t, 3.4f)
        when (action) {
            CompanionAction.IDLE -> {
                sx = 1f - 0.012f * breath; sy = 1f + 0.025f * breath
                turn[Part.HEAD] = 4f * wave(t, 5.3f)
                turn[Part.TAIL] = 14f * wave(t, 2.6f)
                turn[Part.EAR] = if ((t % 4.1f) < 0.25f) -18f * sin(TAU * (t % 4.1f) / 0.25f) else 0f
                turn[Part.WING_NEAR] = 5f * wave(t, 2.2f); turn[Part.WING_FAR] = -4f * wave(t, 2.2f)
            }
            CompanionAction.WALK -> {
                // Stroll back and forth: the position eases at each end, then the creature turns round.
                val leg = (t % (2 * WALK_LEG_S)) / WALK_LEG_S // 0..2
                val out = leg < 1f
                val u = if (out) leg else leg - 1f
                val e = 0.5f - 0.5f * cos(PI.toFloat() * u)
                dx = if (out) -WALK_RANGE / 2 + WALK_RANGE * e else WALK_RANGE / 2 - WALK_RANGE * e
                facing = if (out) 1f else -1f
                val step = sin(TAU * t * 1.7f)
                if (plan == BodyPlan.QUAD) {
                    turn[Part.LEG_FRONT_NEAR] = 26f * step; turn[Part.LEG_BACK_FAR] = 26f * step
                    turn[Part.LEG_FRONT_FAR] = -26f * step; turn[Part.LEG_BACK_NEAR] = -26f * step
                    dy = -0.035f * abs(step)
                    turn[Part.TAIL] = 10f + 8f * wave(t, 0.6f)
                    turn[Part.HEAD] = 3f * step
                } else {
                    // A bird hops: both legs together, a little flap at the top of each hop.
                    val hop = abs(sin(TAU * t * 1.2f))
                    dy = -0.16f * hop
                    turn[Part.LEG_BACK_NEAR] = -20f * hop; turn[Part.LEG_BACK_FAR] = -20f * hop
                    turn[Part.WING_NEAR] = -35f * hop; turn[Part.WING_FAR] = 28f * hop
                    turn[Part.TAIL] = -8f * hop
                    tilt = 4f * hop
                }
            }
            CompanionAction.SLEEP -> {
                eyes = 1f; zzz = true
                val slow = wave(t, 5f)
                sx = 1.06f + 0.012f * slow; sy = 0.78f + 0.03f * slow
                turn[Part.HEAD] = 18f; turn[Part.TAIL] = 40f; turn[Part.EAR] = 10f
                turn[Part.LEG_FRONT_NEAR] = 70f; turn[Part.LEG_FRONT_FAR] = 70f; turn[Part.LEG_BACK_NEAR] = -60f; turn[Part.LEG_BACK_FAR] = -60f
                turn[Part.WING_NEAR] = 8f; turn[Part.WING_FAR] = -6f
            }
            CompanionAction.JUMP -> {
                val p = (t % 1.6f) / 1.6f
                when {
                    p < 0.2f -> { val k = sin(PI.toFloat() * p / 0.2f); sy = 1f - 0.18f * k; sx = 1f + 0.1f * k }
                    p < 0.8f -> {
                        val a = (p - 0.2f) / 0.6f
                        dy = -0.75f * 4f * a * (1f - a)
                        sy = 1.08f; sx = 0.95f
                        tilt = -12f + 24f * a
                        val tuck = sin(PI.toFloat() * a)
                        turn[Part.LEG_FRONT_NEAR] = -40f * tuck; turn[Part.LEG_FRONT_FAR] = -40f * tuck
                        turn[Part.LEG_BACK_NEAR] = 40f * tuck; turn[Part.LEG_BACK_FAR] = 40f * tuck
                        turn[Part.WING_NEAR] = -55f * sin(TAU * a * 2f); turn[Part.WING_FAR] = 45f * sin(TAU * a * 2f)
                        turn[Part.TAIL] = 20f * tuck
                    }
                    else -> { val k = sin(PI.toFloat() * (p - 0.8f) / 0.2f); sy = 1f - 0.15f * k; sx = 1f + 0.08f * k }
                }
            }
            CompanionAction.SIGNATURE -> {
                // Four-legged: rears up and calls; bird: wings wide, rises and spins once. Both glow at the peak.
                val p = (t % 2.4f) / 2.4f
                val up = sin(PI.toFloat() * min(1f, p / 0.7f))
                glow = max(0f, up)
                if (plan == BodyPlan.QUAD) {
                    tilt = -24f * up
                    turn[Part.HEAD] = -30f * up
                    turn[Part.LEG_FRONT_NEAR] = -50f * up; turn[Part.LEG_FRONT_FAR] = -35f * up
                    turn[Part.TAIL] = 30f * up + 10f * wave(t, 0.3f)
                    turn[Part.EAR] = -15f * up
                } else {
                    dy = -0.45f * up
                    turn[Part.WING_NEAR] = -80f * up + 15f * wave(t, 0.25f); turn[Part.WING_FAR] = 70f * up - 15f * wave(t, 0.25f)
                    turn[Part.HEAD] = -15f * up
                    turn[Part.TAIL] = -20f * up
                    facing = if (p in 0.3f..0.45f) -1f else 1f
                }
            }
        }
        return RigPose(dx, dy, tilt, sx, sy, facing, turn, eyes, glow, zzz)
    }

    /** A short blink every few seconds (0 = open, 1 = closed). */
    fun blink(t: Float): Float {
        val p = t % 3.7f
        return if (p < 0.14f) sin(PI.toFloat() * p / 0.14f) else 0f
    }

    /** Evolution clip at [s] seconds since it started: glow (0..1), how much of the new form shows (0..1), swirl angle. */
    data class Clip(val glow: Float, val mix: Float, val swirl: Float, val done: Boolean)

    fun clip(s: Float): Clip {
        if (s >= CLIP_S) return Clip(0f, 1f, 0f, true)
        val p = (s / CLIP_S).coerceAtLeast(0f)
        val glow = when { p < 0.4f -> p / 0.4f; p < 0.6f -> 1f; else -> 1f - (p - 0.6f) / 0.4f }
        val mix = ((p - 0.4f) / 0.2f).coerceIn(0f, 1f)
        return Clip(glow, mix, 720f * p * p, false)
    }
}
