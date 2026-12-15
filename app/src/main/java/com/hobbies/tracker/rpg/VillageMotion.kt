package com.hobbies.tracker.rpg

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * P6-05p village proof (design `reports/P6-05-07_design.md` §3.1, D255/D256; owner "village test" 2026-12-15): the
 * numbers behind the walkable HD-2D village strip. Pure maths only (no Android), so every rule is unit-tested: the
 * strip and its places, the camera that follows the hero, parallax per layer, the hero's walk, the companions that
 * follow, the synthetic crowd, viewport culling, the fictional date-seeded weather and the frame-time numbers.
 * [VillageScene] does the drawing. Hobbies Test only; nothing here is saved, paid, synced or sent, and no reward code
 * reads it (walking and visiting never pay).
 *
 * World units: the view is [VIEW_W] x [VIEW_H] units (drawn at any pixel size); the strip is [STRIP_W] units wide
 * (three screens); y grows downwards.
 */
object VillageMotion {
    const val VIEW_W = 720f
    const val VIEW_H = 440f
    /** The village is three screens wide (design §3.1). */
    const val STRIP_W = 3 * VIEW_W
    /** The ground lanes: back lane (smaller, hazier) to front lane, as y of the feet. */
    const val LANE_BACK = 360f
    const val LANE_FRONT = 412f
    /** Where the hero walks (between the lanes, on the path). */
    const val HERO_Y = 396f
    /** The hero's height in units (the monk picture's full height). */
    const val HERO_H = 150f
    /** Walking speed in units per second, and the stride (units per step cycle). */
    const val WALK_SPEED = 130f
    const val STRIDE = 70f
    /** The hero may not walk past these, so he never leaves the strip. */
    const val EDGE = 70f

    /** Parallax: how far each layer moves for one unit of camera movement. */
    const val SKY = 0.22f
    const val FAR = 0.5f
    const val MID = 1f
    const val NEAR = 1.45f

    /** Culling margin around the view (units): a sprite this far outside is skipped. */
    const val CULL_MARGIN = 60f

    /** Synthetic crowd sizes the proof can switch between (design §3.1: 100 / 300 / 500). */
    val CROWDS = listOf(0, 100, 300, 500)

    private const val TAU = (2.0 * PI).toFloat()
    private fun wave(t: Float, period: Float, phase: Float = 0f) = sin(TAU * t / period + phase)

    // ---- Places --------------------------------------------------------------------------------------------------

    /** What kind of thing a place is (decides how it is drawn). */
    enum class Kind { HOME, HOUSE, GATE, LANTERN }

    /**
     * One place in the proof village. [id] uses the D128 derived-id shape from the design (§3.2: `bld:`, `dec:`,
     * `rgn:`), static and never saved. [x] = centre on the strip, [scale] = size relative to the owned home,
     * [back] = stands on the back lane (smaller, hazier). [tier] = which house picture (0..9) for houses.
     */
    data class Place(val id: String, val name: String, val kind: Kind, val x: Float, val scale: Float, val back: Boolean, val tier: Int = 0)

    /**
     * The proof catalog: the owned home in the middle, two neighbours, lanterns along the path and a locked gate to a
     * region at the east end. [homeTier] = the owned home's tier (0..9). Locked places carry a name here only for
     * the code; the screen shows "Locked place" (spoiler wall, design §3.3).
     */
    fun places(homeTier: Int): List<Place> = buildList {
        add(Place("bld:home", "Your home", Kind.HOME, STRIP_W / 2, 1f, back = false, tier = homeTier.coerceIn(0, 9)))
        add(Place("bld:neighbour-west", "Old cottage", Kind.HOUSE, 470f, 0.68f, back = true, tier = 1))
        add(Place("bld:neighbour-east", "Lantern house", Kind.HOUSE, 1620f, 0.74f, back = true, tier = 6))
        add(Place("rgn:east-gate", "East gate", Kind.GATE, STRIP_W - 210f, 1f, back = true))
        for (i in 0 until 6) add(Place("dec:lantern-${i + 1}", "Lantern ${i + 1}", Kind.LANTERN, 190f + i * 360f, 1f, back = false))
    }

    // ---- Camera --------------------------------------------------------------------------------------------------

    /** The camera's left edge for a hero at [heroX]: centred on him, never past the strip's ends. */
    fun cameraFor(heroX: Float): Float = (heroX - VIEW_W / 2).coerceIn(0f, STRIP_W - VIEW_W)

    /** Smooth follow: the camera covers this share of the gap per second (frame-rate independent). */
    fun follow(cam: Float, target: Float, dt: Float, rate: Float = 3.2f): Float {
        if (dt <= 0f) return cam
        val k = 1f - kotlin.math.exp(-rate * dt)
        val next = cam + (target - cam) * k
        return if (abs(target - next) < 0.05f) target else next
    }

    /** A layer at [depth] is shifted this far left for camera position [cam] (units). */
    fun layerShift(cam: Float, depth: Float): Float = cam * depth

    /** Width (units) a layer's picture must have so the camera never shows its edge across the whole strip. */
    fun layerWidth(depth: Float): Float = VIEW_W + (STRIP_W - VIEW_W) * depth

    // ---- Hero walk -----------------------------------------------------------------------------------------------

    /** The hero's walking state: position, where he is going, which way he faces, and the stride phase (in steps). */
    data class Walker(val x: Float, val target: Float, val facing: Float, val phase: Float) {
        val walking: Boolean get() = abs(target - x) > 0.5f
    }

    /** Clamps a tapped point to where the hero may walk. */
    fun clampTarget(x: Float): Float = x.coerceIn(EDGE, STRIP_W - EDGE)

    /** One step of [dt] seconds at [speed] units per second; arrives exactly, never overshoots. */
    fun step(w: Walker, dt: Float, speed: Float = WALK_SPEED): Walker {
        val gap = w.target - w.x
        if (abs(gap) <= 0.5f || dt <= 0f) return w.copy(x = if (abs(gap) <= 0.5f) w.target else w.x)
        val move = (speed * dt).coerceAtMost(abs(gap))
        val dir = if (gap > 0) 1f else -1f
        return Walker(w.x + dir * move, w.target, dir, w.phase + move / STRIDE)
    }

    /** Motion Off: the hero is simply there (still reachable, no walking animation). */
    fun arrive(w: Walker): Walker = w.copy(x = w.target, facing = if (w.target >= w.x) 1f else -1f)

    /** The hero's body for this frame: lift (units, up = negative), lean (degrees) and squash, from stride or breath. */
    data class Body(val dy: Float, val tilt: Float, val sx: Float, val sy: Float)

    fun body(w: Walker, t: Float, breath: Float = 0.012f): Body {
        if (!w.walking) {
            val b = wave(t, SceneMotion.BREATH_PERIOD_S)
            return Body(0f, 0f, 1f - breath * 0.35f * b, 1f + breath * b)
        }
        val s = sin(PI.toFloat() * w.phase * 2f) // two footfalls per stride
        val lift = abs(s)
        // Up on each step, a forward lean that rocks with the steps, a squash at each footfall.
        val rock = sin(PI.toFloat() * w.phase * 2f + 0.8f)
        return Body(-7f * lift, w.facing * (3f + 2.5f * rock), 1f + 0.03f * (1f - lift), 1f - 0.04f * (1f - lift))
    }

    /** Tour mode (for the recording): walk to the far end, wait, walk back. Returns the next target. */
    fun tourTarget(w: Walker): Float = if (w.walking) w.target else if (w.x < STRIP_W / 2) STRIP_W - EDGE - 40f else EDGE + 40f

    // ---- Companions ----------------------------------------------------------------------------------------------

    /** A follower's position and facing. */
    data class Follower(val x: Float, val facing: Float, val moving: Boolean)

    /**
     * A companion follows the hero at [offset] units behind him (on the side he walks away from), easing in so it
     * lags a little; it faces where it is going, or the hero once it has caught up.
     */
    fun follow(f: Follower, hero: Walker, offset: Float, dt: Float): Follower {
        val want = (hero.x - hero.facing * offset).coerceIn(EDGE - 30f, STRIP_W - EDGE + 30f)
        val k = 1f - kotlin.math.exp(-2.4f * dt.coerceAtLeast(0f))
        val nx = f.x + (want - f.x) * k
        val moving = abs(want - nx) > 6f
        val facing = if (moving) (if (want > f.x) 1f else -1f) else (if (hero.x >= nx) 1f else -1f)
        return Follower(nx, facing, moving)
    }

    // ---- Synthetic crowd -----------------------------------------------------------------------------------------

    /** One synthetic villager (a lantern spirit) at a moment: where, which way, whether walking, lane and look. */
    data class Villager(val i: Int, val x: Float, val lane: Float, val facing: Float, val walking: Boolean, val hue: Float, val size: Float, val bob: Float)

    /**
     * Villager [i] at time [t]: fully determined by ([i], [t], [seed]), no stored state, so every frame and every test
     * sees the same crowd. About a third stand still; the rest stroll around their own spot.
     */
    fun villager(i: Int, t: Float, seed: Long = 605L): Villager {
        val r = java.util.Random(seed * 7_919L + i * 104_729L)
        val base = 40f + r.nextFloat() * (STRIP_W - 80f)
        val lane = r.nextFloat()
        val idle = r.nextFloat() < 0.33f
        val amp = if (idle) 0f else 30f + r.nextFloat() * 110f
        val period = 9f + r.nextFloat() * 10f
        val ph = r.nextFloat() * TAU
        val x = (base + amp * sin(TAU * t / period + ph)).coerceIn(20f, STRIP_W - 20f)
        val v = amp * cos(TAU * t / period + ph)
        val walking = !idle && abs(v) > amp * 0.15f
        val facing = if (idle) (if (r.nextBoolean()) 1f else -1f) else if (v >= 0f) 1f else -1f
        val bob = if (walking) abs(sin(TAU * t * 1.6f + ph)) else 0.3f * (0.5f + 0.5f * sin(TAU * t / 3f + ph))
        return Villager(i, x, lane, facing, walking, r.nextFloat(), 0.85f + r.nextFloat() * 0.3f, bob)
    }

    /** Feet y for a lane value 0 (back) .. 1 (front). */
    fun laneY(lane: Float): Float = LANE_BACK + (LANE_FRONT - LANE_BACK) * lane.coerceIn(0f, 1f)

    /** Size factor for a lane: further back is smaller (simple depth). */
    fun laneScale(lane: Float): Float = 0.72f + 0.28f * lane.coerceIn(0f, 1f)

    /** Whether something centred at [x] with half-width [half] is inside the view at camera [cam] (plus the margin). */
    fun visible(x: Float, half: Float, cam: Float, margin: Float = CULL_MARGIN): Boolean =
        x + half >= cam - margin && x - half <= cam + VIEW_W + margin

    // ---- Weather (fictional, date seeded; no location, no network) -----------------------------------------------

    enum class Weather(val label: String) { CLEAR("Clear"), PETALS("Petals"), MIST("Mist"), RAIN("Light rain") }

    /** Today's fictional weather from the local date ([epochDay]): half clear, then petals, mist, a little rain. */
    fun weatherFor(epochDay: Long, seed: Long = 605L): Weather {
        val r = java.util.Random(seed * 31L + epochDay * 1_000_003L).nextInt(20)
        return when {
            r < 10 -> Weather.CLEAR
            r < 15 -> Weather.PETALS
            r < 18 -> Weather.MIST
            else -> Weather.RAIN
        }
    }

    /** One weather particle in view fractions (x, y), its size (fraction of the height), turn (degrees) and alpha. */
    data class Drop(val x: Float, val y: Float, val size: Float, val turn: Float, val alpha: Float)

    fun petal(i: Int, t: Float, seed: Int = 13): Drop {
        val r = java.util.Random(seed * 6_151L + i * 92_821L)
        val bx = r.nextFloat(); val by = r.nextFloat(); val sp = 0.6f + r.nextFloat() * 0.8f; val ph = r.nextFloat() * TAU
        val x = wrap(bx + 0.018f * t * sp + 0.03f * wave(t * sp, 4f, ph))
        val y = wrap(by + 0.045f * t * sp)
        return Drop(x, y, 0.006f + r.nextFloat() * 0.006f, (t * 90f * sp + ph * 57f) % 360f, 0.55f + 0.35f * r.nextFloat())
    }

    fun rain(i: Int, t: Float, seed: Int = 17): Drop {
        val r = java.util.Random(seed * 4_099L + i * 65_537L)
        val bx = r.nextFloat(); val by = r.nextFloat(); val sp = 0.8f + r.nextFloat() * 0.5f
        return Drop(wrap(bx - 0.05f * t * sp), wrap(by + 0.9f * t * sp), 0.03f + r.nextFloat() * 0.03f, 12f, 0.18f + 0.2f * r.nextFloat())
    }

    /** Wraps a fraction to 0..1. */
    fun wrap(v: Float): Float { val m = v % 1f; return if (m < 0f) m + 1f else m }

    /** World-anchored particles: a view-fraction x shifted by the camera at [depth], wrapped (so motes stay put while walking). */
    fun anchored(fx: Float, cam: Float, depth: Float): Float = wrap(fx - cam * depth / VIEW_W)

    // ---- Frame time ----------------------------------------------------------------------------------------------

    /** Rolling draw-time numbers over the last [size] frames (ms): average, 95th percentile and worst. */
    class FrameStats(private val size: Int = 120) {
        private val ring = FloatArray(size)
        private var n = 0
        private var at = 0
        @Synchronized fun add(ms: Float) { ring[at] = ms; at = (at + 1) % size; if (n < size) n++ }
        @Synchronized fun count(): Int = n
        @Synchronized fun avg(): Float = if (n == 0) 0f else ring.take(n).sum() / n
        @Synchronized fun max(): Float = if (n == 0) 0f else ring.take(n).max()
        @Synchronized fun p95(): Float {
            if (n == 0) return 0f
            val s = ring.take(n).sorted()
            return s[((n - 1) * 0.95f).toInt()]
        }
        @Synchronized fun reset() { n = 0; at = 0 }
    }
}
