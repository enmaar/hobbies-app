package com.hobbies.tracker.ui.bossmotion

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Boss Motion 03 (D880-D882): the pure part of the boss animation system. Display only: nothing here is saved, synced,
 * paid or ruled, and no item, log, boss or reward id is read or written. The template tables (rigs, paintings, the
 * registry and the art bindings) are private Hobbies Test assets; a build without them shows the current still art.
 *
 * A template = one fighting style (a reusable skeleton family) with four living poses. Each pose = a skinned mesh
 * (.rig: vertices, triangles and 240 sampled 14-joint poses at 24 fps: idle 0-191, guard 96-143, hit 192-239) and the
 * painting it was fitted to. New art reuses a template through optional, versioned visual metadata (see [Registry]).
 */
object Spec {
    const val FPS = 24
    const val LOOP = 192
    const val JOINTS = 14
    const val MAT = 168 // 14 row-major 3 x 4 matrices
    const val SAMPLES = 240
    const val REF_W = 768
    const val REF_H = 960
    const val SRC = 768
    /** The final hit's pose is captured nine frames (375 ms) after contact; the ending's clock starts there. */
    const val CAPTURE_AGE = 9
    const val REACTION = 48
    val ENDING_SECONDS = doubleArrayOf(4.55, 3.55, 3.95, 4.35)
    val ENDING_NAMES = listOf("Ember ash", "Stardust", "Crystal shatter", "Eclipse")
    const val MAX_VERTICES = 150_000
    const val MAX_INDICES = 900_000
}

class RigError(msg: String) : Exception(msg)

/** A validated .rig: little-endian u32 nv, u32 ni, nv x 14 f32 (xyz, uv, gain, 4 joints, 4 weights), ni x u32, 240 x 168 f32. */
class Rig(val nv: Int, val ni: Int, val v: FloatArray, val idx: IntArray, val anim: FloatArray) {
    companion object {
        fun parse(bytes: ByteArray): Rig {
            if (bytes.size < 8) throw RigError("short")
            val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val nvL = bb.getInt(0).toLong() and 0xffffffffL
            val niL = bb.getInt(4).toLong() and 0xffffffffL
            if (nvL !in 1..Spec.MAX_VERTICES.toLong() || niL !in 3..Spec.MAX_INDICES.toLong() || niL % 3 != 0L) throw RigError("counts")
            val nv = nvL.toInt(); val ni = niL.toInt()
            val expect = 8L + 56L * nv + 4L * ni + 4L * Spec.SAMPLES * Spec.MAT
            if (bytes.size.toLong() != expect) throw RigError("size")
            fun le(off: Int, len: Int) = java.nio.ByteBuffer.wrap(bytes, off, len).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val v = FloatArray(nv * 14); le(8, 56 * nv).asFloatBuffer().get(v)
            val idx = IntArray(ni); le(8 + 56 * nv, 4 * ni).asIntBuffer().get(idx)
            val anim = FloatArray(Spec.SAMPLES * Spec.MAT); le(8 + 56 * nv + 4 * ni, 4 * Spec.SAMPLES * Spec.MAT).asFloatBuffer().get(anim)
            for (f in v) if (!f.isFinite()) throw RigError("vertex value")
            for (f in anim) if (!f.isFinite()) throw RigError("pose value")
            for (i in idx) if (i < 0 || i >= nv) throw RigError("index")
            var p = 0
            while (p < v.size) {
                for (l in 0 until 4) {
                    val j = v[p + 6 + l]; val w = v[p + 10 + l]
                    if (j < 0f || j >= Spec.JOINTS || j != floor(j)) throw RigError("joint")
                    if (w < 0f || w > 1.0001f) throw RigError("weight")
                }
                if (v[p + 5] < 0f) throw RigError("gain")
                p += 14
            }
            return Rig(nv, ni, v, idx, anim)
        }
    }
}

/** The 24 fps playback contract (timeline.js): idle loop, hit additive layer, contact point and stage kick. */
object Timeline {
    data class Ev(val f: Int, val j: Int, val strength: Double)

    fun hold(heavy: Boolean, calm: Boolean = false) = if (calm) 0 else if (heavy) 2 else 1
    fun rate(heavy: Boolean) = if (heavy) 1.32 else 1.75
    fun strength(heavy: Boolean, calm: Boolean = false) = if (calm) 0.24 else if (heavy) 1.0 else 0.58

    /** [t] = the held idle phase (frames), [age] = whole frames since contact (-1 = no hit). */
    fun event(t: Double, age: Int, heavy: Boolean, calm: Boolean = false): Ev {
        val j = max(0, age - hold(heavy, calm))
        val beat = if (age < 0) 100 else min(Spec.REACTION, floor(j * rate(heavy)).toInt())
        return Ev(Math.floorMod(floor(t).toLong(), Spec.LOOP.toLong()).toInt(), beat, strength(heavy, calm))
    }

    /** M[f] + strength x (M[192+j] - M[96+j]) for j < 48, else M[f]; element by element (float32 results). */
    fun solve(a: FloatArray, ev: Ev, out: FloatArray): FloatArray {
        val base = ev.f * Spec.MAT
        if (ev.j < Spec.REACTION) {
            val hit = (192 + ev.j) * Spec.MAT; val guard = (96 + ev.j) * Spec.MAT
            for (i in 0 until Spec.MAT) out[i] = (a[base + i].toDouble() + ev.strength * (a[hit + i].toDouble() - a[guard + i].toDouble())).toFloat()
        } else System.arraycopy(a, base, out, 0, Spec.MAT)
        return out
    }

    private val LIGHT = arrayOf(intArrayOf(0, 0), intArrayOf(5, -3), intArrayOf(-4, 2), intArrayOf(2, -1), intArrayOf(-1, 0), intArrayOf(0, 0))
    private val HEAVY = arrayOf(intArrayOf(0, 0), intArrayOf(12, -7), intArrayOf(-14, 8), intArrayOf(9, 4), intArrayOf(-7, -4), intArrayOf(5, 1), intArrayOf(-3, 2), intArrayOf(2, -1), intArrayOf(-1, 0), intArrayOf(0, 0))

    /** The damped stage offset (reference px of the 768-wide frame) at [t] frames after contact. */
    fun kick(t: Double, heavy: Boolean, dir: Int = 1): DoubleArray {
        val q = if (heavy) HEAVY else LIGHT
        if (t < 0 || t >= q.size - 1) return doubleArrayOf(0.0, 0.0)
        val j = floor(t).toInt(); val u = t - j
        return doubleArrayOf(dir * (q[j][0] * (1 - u) + q[j + 1][0] * u), q[j][1] * (1 - u) + q[j + 1][1] * u)
    }

    /** Reference-frame position (768 x 960) of a mesh point (x, y) after skinning with [m]. */
    fun project(x: Double, y: Double, scale: Double) = doubleArrayOf(384 + (x - 384) * scale, 837 + (-y - 740) * scale)

    /** The contact point: the vertex nearest the pose's registered target, skinned with [m] (point() of the kit). */
    fun point(rig: Rig, contact: DoubleArray, scale: Double, m: FloatArray): DoubleArray {
        val tx = contact[0]; val h = contact[1]
        var d = 1e9; var id = 0
        val v = rig.v
        var p = 0
        while (p < v.size) {
            val q = (v[p] - tx).let { it * it } + (v[p + 1] + h).let { it * it }
            if (q < d) { d = q; id = p }
            p += 14
        }
        var x = 0.0; var y = 0.0
        for (l in 0 until 4) {
            val n = 12 * v[id + 6 + l].toInt(); val w = v[id + 10 + l].toDouble()
            for (j in 0 until 4) {
                val a = w * (if (j == 3) 1.0 else v[id + j].toDouble())
                x += a * m[n + j]; y += a * m[n + 4 + j]
            }
        }
        return project(x, y, scale)
    }
}

/** One pose of a template: its rig, the painting it was fitted to and its playback numbers. */
data class PoseTemplate(
    val pose: Int, val rig: String, val rigSha: String, val art: String, val artSha: String,
    val scale: Double, val contact: DoubleArray, val fittedOnly: Boolean,
)

data class Template(val id: Int, val name: String, val ending: Int, val poses: Map<Int, PoseTemplate>)

/** Visual metadata of one pose of a bound boss (version 1): which painting, and whether it may animate. */
data class PoseBinding(val pose: Int, val art: String?, val artSha: String, val rigSha: String?, val status: String)

/** A boss bound to a template by its existing art key (the private hash of its name), never by a title or gameplay id. */
data class Binding(val artKey: String, val template: Int, val ending: Int?, val poses: Map<Int, PoseBinding>)

/** What one pose resolves to: the template pose and the painting to put on it, or a reason for the still fallback. */
sealed class Resolved {
    data class Actor(
        val template: Template, val pose: PoseTemplate, val art: String, val artSha: String, val registered: Boolean, val ending: Int,
    ) : Resolved() {
        fun cacheKey(revision: String, res: Float) = "$artSha|${template.id}|${pose.pose}|$revision|$res"
    }
    data class Still(val reason: String) : Resolved()
}

/**
 * The registry (templates.json) and the art bindings (bind.json), both optional private assets. Corrupt, missing or
 * unknown data never throws to the screen: it resolves to [Resolved.Still] (the existing still art).
 */
class Registry(val revision: String, val templates: Map<Int, Template>, val bindings: Map<String, Binding>) {
    companion object {
        const val VERSION = 1
        private val HEX = Regex("^[0-9a-f]{64}$")
        private val KEY = Regex("^[0-9a-f]{16}$")
        private val FILE = Regex("^[A-Za-z0-9_./-]{1,80}$")
        val STATUSES = setOf("registered", "validated", "candidate")

        fun safeFile(f: String) = FILE.matches(f) && !f.contains("..") && !f.startsWith("/")

        fun parse(templatesJson: String, bindJson: String?): Registry {
            val t = Json.parseToJsonElement(templatesJson) as JsonObject
            if ((t["version"] as? JsonPrimitive)?.intOrNull != VERSION) throw RigError("templates version")
            val rev = (t["revision"] as? JsonPrimitive)?.content ?: throw RigError("revision")
            val tpl = HashMap<Int, Template>()
            for (e in (t["templates"] as? JsonArray).orEmpty()) runCatching { template(e as JsonObject) }.getOrNull()?.let { tpl[it.id] = it }
            val binds = HashMap<String, Binding>()
            if (bindJson != null) runCatching {
                val b = Json.parseToJsonElement(bindJson) as JsonObject
                if ((b["version"] as? JsonPrimitive)?.intOrNull == VERSION)
                    for (e in (b["bindings"] as? JsonArray).orEmpty()) runCatching { binding(e as JsonObject) }.getOrNull()?.let { binds[it.artKey] = it }
            }
            return Registry(rev, tpl, binds)
        }

        private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
        private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }

        private fun template(o: JsonObject): Template {
            val id = o.int("template") ?: throw RigError("template id")
            val ending = o.int("ending")?.takeIf { it in 0..3 } ?: throw RigError("ending")
            val poses = HashMap<Int, PoseTemplate>()
            for (e in (o["poses"] as? JsonArray).orEmpty()) {
                val p = e as JsonObject
                val pose = p.int("pose")?.takeIf { it in 1..4 } ?: continue
                val rig = p.str("rig")?.takeIf(::safeFile) ?: continue
                val art = p.str("art")?.takeIf(::safeFile) ?: continue
                val rs = p.str("rig_sha256")?.takeIf { HEX.matches(it) } ?: continue
                val asha = p.str("art_sha256")?.takeIf { HEX.matches(it) } ?: continue
                val sc = p.num("scale")?.takeIf { it in 0.3..2.0 } ?: continue
                val c = (p["contact"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.takeIf { d -> d.isFinite() && d in -2000.0..2000.0 } }
                if (c == null || c.size != 2) continue
                poses[pose] = PoseTemplate(pose, rig, rs, art, asha, sc, c.toDoubleArray(), (p["fitted_only"] as? JsonPrimitive)?.booleanOrNull ?: false)
            }
            return Template(id, o.str("name") ?: "Template $id", ending, poses)
        }

        private fun binding(o: JsonObject): Binding {
            val key = o.str("art_key")?.takeIf { KEY.matches(it) } ?: throw RigError("art key")
            val tpl = o.int("template") ?: throw RigError("template")
            // An ending override is used only when it is a known ending (0-3); anything else keeps the style's signature.
            val ending = (o["ending"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 0..3 }
            val poses = HashMap<Int, PoseBinding>()
            for (e in (o["poses"] as? JsonArray).orEmpty()) {
                val p = e as? JsonObject ?: continue
                val pose = p.int("pose")?.takeIf { it in 1..4 } ?: continue
                val sha = p.str("art_sha256")?.takeIf { HEX.matches(it) } ?: continue
                val status = p.str("status")?.takeIf { it in STATUSES } ?: continue
                poses[pose] = PoseBinding(pose, p.str("art")?.takeIf(::safeFile), sha, p.str("rig_sha256")?.takeIf { HEX.matches(it) }, status)
            }
            return Binding(key, tpl, ending, poses)
        }
    }

    /**
     * The actor for boss [artKey] in painting [pose] (1-4, the existing stage selector), or why it stays still.
     * Registered = the template's own painting (digest equal). Validated = new art on the same rig: needs a matching rig
     * digest and a template that is not a bespoke fit; it still passes the runtime silhouette check before it is used.
     * Candidate (review still required), unknown or mismatched data = still.
     */
    fun resolve(artKey: String?, pose: Int): Resolved {
        val b = artKey?.let { bindings[it] } ?: return Resolved.Still("no binding")
        val t = templates[b.template] ?: return Resolved.Still("unknown template")
        val pt = t.poses[pose] ?: return Resolved.Still("unknown pose")
        val pb = b.poses[pose] ?: return Resolved.Still("pose not bound")
        val ending = b.ending ?: t.ending
        return when (pb.status) {
            "registered" -> if (pb.artSha == pt.artSha) Resolved.Actor(t, pt, pt.art, pt.artSha, true, ending) else Resolved.Still("registered digest differs")
            "validated" -> when {
                pt.fittedOnly -> Resolved.Still("bespoke fit")
                pb.rigSha != pt.rigSha -> Resolved.Still("rig digest differs")
                pb.art == null -> Resolved.Still("no art file")
                else -> Resolved.Actor(t, pt, pb.art, pb.artSha, false, ending)
            }
            else -> Resolved.Still("candidate: review required")
        }
    }
}

/**
 * Runtime preflight for art that replaces a template's painting (fit.py's screen): one square 768 cut-out, and at least
 * 84 % intersection-over-union of its alpha (>= 128 after a 160 x 160 bilinear reduction) with the template's painting.
 * A good score cannot prove anatomy; that is why only "validated" metadata gets this far.
 */
object Fit {
    const val GRID = 160
    const val MIN_IOU = 0.84

    /** True when the alpha has both fully clear and fully painted pixels (a real cut-out, not a box). */
    fun isCutout(argb: IntArray): Boolean {
        var lo = false; var hi = false
        for (c in argb) { val a = c ushr 24; if (a == 0) lo = true; if (a == 255) hi = true; if (lo && hi) return true }
        return false
    }

    /** Alpha reduced to GRID x GRID with a triangle (bilinear) filter, as an image library does for a downscale. */
    fun mask(argb: IntArray, w: Int, h: Int): BooleanArray {
        val rows = Array(h) { FloatArray(GRID) }
        val sx = w.toDouble() / GRID
        val wx = weights(w, sx)
        for (y in 0 until h) for (i in 0 until GRID) {
            var s = 0.0; val (lo, ws) = wx[i]
            for (k in ws.indices) s += ws[k] * (argb[y * w + lo + k] ushr 24)
            rows[y][i] = s.toFloat()
        }
        val wy = weights(h, h.toDouble() / GRID)
        val out = BooleanArray(GRID * GRID)
        for (j in 0 until GRID) for (i in 0 until GRID) {
            var s = 0.0; val (lo, ws) = wy[j]
            for (k in ws.indices) s += ws[k] * rows[lo + k][i]
            out[j * GRID + i] = Math.round(s).coerceIn(0, 255) >= 128
        }
        return out
    }

    private fun weights(n: Int, scale: Double): Array<Pair<Int, DoubleArray>> = Array(GRID) { i ->
        val support = max(1.0, scale)
        val c = (i + 0.5) * scale
        val lo = max(0, floor(c - support).toInt()); val hi = min(n, Math.ceil(c + support).toInt())
        val ws = DoubleArray(hi - lo) { k -> max(0.0, 1 - Math.abs((lo + k + 0.5 - c) / support)) }
        val sum = ws.sum().takeIf { it > 0 } ?: 1.0
        for (k in ws.indices) ws[k] /= sum
        lo to ws
    }

    fun iou(a: BooleanArray, b: BooleanArray): Double {
        var shared = 0; var total = 0
        for (i in a.indices) { if (a[i] || b[i]) total++; if (a[i] && b[i]) shared++ }
        return shared.toDouble() / max(1, total)
    }

    /** Null = compatible; else the reason the pose stays on its still picture. */
    fun preflight(art: IntArray, w: Int, h: Int, template: IntArray): String? = when {
        w != Spec.SRC || h != Spec.SRC -> "not a 768 square"
        !isCutout(art) -> "no cut-out"
        iou(mask(art, w, h), mask(template, Spec.SRC, Spec.SRC)) < MIN_IOU -> "silhouette mismatch"
        else -> null
    }
}

/** Which confirmed events a Home actor plays (pure; display only). */
object MotionRules {
    /** The painting stage an HP value stands at (the existing stage plan; 0 = before the first stage). */
    fun stageAt(hp: Int, maxHp: Int, plan: Int, stages: Int): Int {
        if (plan <= 0 || maxHp <= 0) return 0
        val pct = ((1f - hp.toFloat() / maxHp) * 100).toInt().coerceIn(0, 100)
        return (pct / plan).coerceIn(0, stages)
    }

    /**
     * Heavy when the hit crossed an existing damage milestone (a stage step, which may also advance the living painting);
     * light for ordinary positive damage; unknown strength (no plan) is light. No gameplay thresholds of its own.
     */
    fun heavy(fromHp: Int, toHp: Int, maxHp: Int, plan: Int, stages: Int): Boolean =
        plan > 0 && toHp < fromHp && stageAt(toHp, maxHp, plan, stages) > stageAt(fromHp, maxHp, plan, stages)

    /**
     * Whether a confirmed hit plays on the actor of this fight: the same fight, the HP it shows is exactly the saved
     * result and lower than before (an Undo or older history never plays), saved after this Home appeared and within
     * the last 3 s; never on a Bedtime title or with motion off.
     */
    fun hitPlays(hitKey: String, from: Int, to: Int, at: Long, fightKey: String, hp: Int, shownAt: Long, now: Long, bedtime: Boolean, off: Boolean): Boolean =
        hitKey == fightKey && to == hp && from > hp && at >= shownAt && now - at in 0..3_000 && !bedtime && !off

    /** Whether a confirmed completion of [itemId] plays its final hit and ending here (Full motion only, never at bedtime). */
    fun finishPlays(finItem: Long, at: Long, itemId: Long, shownAt: Long, now: Long, full: Boolean, bedtime: Boolean): Boolean =
        finItem == itemId && at >= shownAt && now - at in 0..3_000 && full && !bedtime

    /** One play per existing event: the event's own identity (fight key + save time), remembered for this process only. */
    class Once(private val cap: Int = 64) {
        private val seen = LinkedHashSet<String>()
        @Synchronized fun take(id: String): Boolean {
            if (!seen.add(id)) return false
            if (seen.size > cap) seen.remove(seen.first())
            return true
        }
    }
}
