package com.hobbies.tracker.ui.blender

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Blender speed test (D937, plan step 1 probe): the pure part. Display only: nothing here is saved, synced, paid or
 * ruled. The private Hobbies Test pack `blenderprobe/` holds, per actor, its layer pictures and per frame the projected
 * vertex positions that the Blender package's own player produced (baked off the phone, so no package code runs here).
 * The phone only draws them, which is the part whose speed is unknown (D932: GPU `drawVertices`).
 *
 * Clip file `HBP2`, little-endian: magic, u16 layers, u16 frames; per layer u16 vertices, u16 triangles,
 * f32 uv[2 x vertices] (layer picture pixels), u16 indices[3 x triangles], f32 gain; then per frame per layer u16 picture,
 * u8 mode (0 absolute i16, 1 delta i8, 2 delta i16) and 2 x vertices values at 1/8 unit.
 */
object ProbeSpec {
    const val MAX_LAYERS = 64
    const val MAX_FRAMES = 2000
    const val MAX_VERTICES = 20_000
    const val MAX_TEXTURES = 64
    const val MAX_CLIPS = 8
}

class ProbeError(msg: String) : Exception(msg)

/** One mesh layer: fixed triangles and picture coordinates, the picture may change per frame (blink). */
class ProbeLayer(val vertices: Int, val uv: FloatArray, val indices: ShortArray, val gain: Float)

/** A decoded clip: [pos] holds frames x (all layer vertices) x 2 absolute positions in 1/8 author units. */
class ProbeClip(val layers: List<ProbeLayer>, val frames: Int, val tex: IntArray, val pos: ShortArray) {
    val stride = layers.sumOf { it.vertices } * 2
    /** Offset of [layer]'s first value inside one frame. */
    val layerOffset = IntArray(layers.size).also { o -> var s = 0; layers.forEachIndexed { i, l -> o[i] = s; s += l.vertices * 2 } }
    fun picture(frame: Int, layer: Int) = tex[frame * layers.size + layer]

    /**
     * How fast the feet move backwards while they touch the floor (author units per frame, median over the clip):
     * a walk baked in place must travel exactly this fast, or its feet slide. 0 when nothing touches the floor.
     */
    fun groundSpeed(): Float {
        val n = stride / 2
        val moves = ArrayList<Float>()
        val step = FloatArray(n)
        for (f in 0 until frames - 1) {
            var y0 = Int.MIN_VALUE; var y1 = Int.MIN_VALUE
            for (v in 0 until n) { y0 = maxOf(y0, pos[f * stride + 2 * v + 1].toInt()); y1 = maxOf(y1, pos[(f + 1) * stride + 2 * v + 1].toInt()) }
            var c = 0
            for (v in 0 until n) {
                val a = f * stride + 2 * v; val b = a + stride
                if (pos[a + 1] > y0 - 48 && pos[b + 1] > y1 - 48) step[c++] = (pos[b] - pos[a]) / 8f
            }
            if (c > 0) { step.sort(0, c); moves += step[c / 2] }
        }
        if (moves.isEmpty()) return 0f
        moves.sort()
        return -moves[moves.size / 2]
    }

    companion object {
        fun parse(bytes: ByteArray, textures: Int): ProbeClip {
            val b = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            fun need(n: Int) { if (b.remaining() < n) throw ProbeError("short") }
            need(8)
            if (String(bytes, 0, 4, Charsets.US_ASCII) != "HBP2") throw ProbeError("magic")
            b.position(4)
            val nl = b.short.toInt() and 0xffff
            val nf = b.short.toInt() and 0xffff
            if (nl !in 1..ProbeSpec.MAX_LAYERS || nf !in 2..ProbeSpec.MAX_FRAMES) throw ProbeError("counts")
            val layers = ArrayList<ProbeLayer>(nl)
            var total = 0
            repeat(nl) {
                need(4)
                val vc = b.short.toInt() and 0xffff
                val tc = b.short.toInt() and 0xffff
                if (vc !in 3..ProbeSpec.MAX_VERTICES || tc !in 1..ProbeSpec.MAX_VERTICES * 2) throw ProbeError("layer counts")
                need(8 * vc + 6 * tc + 4)
                val uv = FloatArray(2 * vc) { b.float }
                for (f in uv) if (!f.isFinite() || f < -1f || f > 8192f) throw ProbeError("uv")
                val idx = ShortArray(3 * tc) {
                    val q = b.short.toInt() and 0xffff
                    if (q >= vc) throw ProbeError("index")
                    q.toShort()
                }
                val gain = b.float
                if (!gain.isFinite() || gain < 0f || gain > 4f) throw ProbeError("gain")
                layers += ProbeLayer(vc, uv, idx, gain)
                total += vc
            }
            if (total > ProbeSpec.MAX_VERTICES) throw ProbeError("vertices")
            val stride = total * 2
            // The smallest possible frame data (every layer 3 header bytes + 1 byte per value) must be there before
            // anything is reserved, so a short file can't make a big allocation.
            need(nf * (3 * nl + stride))
            val pos = ShortArray(nf * stride)
            val tex = IntArray(nf * nl)
            var off = 0
            for (f in 0 until nf) for ((li, l) in layers.withIndex()) {
                need(3)
                val t = b.short.toInt() and 0xffff
                if (t >= textures) throw ProbeError("picture")
                tex[f * nl + li] = t
                val mode = b.get().toInt() and 0xff
                val n = 2 * l.vertices
                val base = f * stride + off
                when (mode) {
                    0 -> { need(2 * n); for (i in 0 until n) pos[base + i] = b.short }
                    1, 2 -> {
                        if (f == 0) throw ProbeError("delta on first frame")
                        need(if (mode == 1) n else 2 * n)
                        val prev = base - stride
                        for (i in 0 until n) {
                            val d = if (mode == 1) b.get().toInt() else b.short.toInt()
                            val v = pos[prev + i] + d
                            if (v !in Short.MIN_VALUE..Short.MAX_VALUE) throw ProbeError("range")
                            pos[base + i] = v.toShort()
                        }
                    }
                    else -> throw ProbeError("mode")
                }
                off = (off + n) % stride
            }
            if (b.remaining() != 0) throw ProbeError("trailing bytes")
            return ProbeClip(layers, nf, tex, pos)
        }
    }
}

/** The pack index (manifest.json). */
data class ProbeManifest(val actors: List<Actor>, val place: Place) {
    data class Texture(val file: String, val w: Int, val h: Int)
    data class Clip(val name: String, val file: String, val frames: Int, val loop: Boolean)
    data class Actor(val role: String, val textures: List<Texture>, val clips: List<Clip>, val bounds: FloatArray)
    data class Spot(val key: String, val x: Float, val y: Float, val scale: Float, val height: Float)
    data class Place(val paint: String, val front: String, val w: Int, val h: Int, val spots: List<Spot>)

    companion object {
        private val SAFE = Regex("^[a-z0-9]+(/[a-z0-9_-]+)*\\.(webp|bin)$")
        private fun safe(p: String) = p.also { if (!SAFE.matches(it)) throw ProbeError("path") }

        fun parse(text: String): ProbeManifest {
            val o = Json.parseToJsonElement(text).jsonObject
            if (o["version"]?.jsonPrimitive?.intOrNull != 1 || o["fps"]?.jsonPrimitive?.intOrNull != 24) throw ProbeError("version")
            fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content ?: throw ProbeError("missing $k")
            fun JsonObject.i(k: String) = this[k]?.jsonPrimitive?.intOrNull ?: throw ProbeError("missing $k")
            fun JsonObject.f(k: String) = (this[k]?.jsonPrimitive?.doubleOrNull ?: throw ProbeError("missing $k")).toFloat().also { if (!it.isFinite()) throw ProbeError(k) }
            val actors = o["actors"]!!.jsonArray.map { e ->
                val a = e.jsonObject
                val tex = a["textures"]!!.jsonArray.map { t -> t.jsonObject.let { Texture(safe(it.s("file")), it.i("w"), it.i("h")) } }
                if (tex.isEmpty() || tex.size > ProbeSpec.MAX_TEXTURES || tex.any { it.w !in 1..4096 || it.h !in 1..4096 }) throw ProbeError("textures")
                val clips = a["clips"]!!.jsonArray.map { c -> c.jsonObject.let { Clip(it.s("name"), safe(it.s("file")), it.i("frames"), it["loop"]?.jsonPrimitive?.content == "true") } }
                if (clips.isEmpty() || clips.size > ProbeSpec.MAX_CLIPS || clips.any { it.frames !in 2..ProbeSpec.MAX_FRAMES }) throw ProbeError("clips")
                val bounds = a["bounds"]!!.jsonArray.map { it.jsonPrimitive.doubleOrNull?.toFloat() ?: throw ProbeError("bounds") }.toFloatArray()
                if (bounds.size != 4 || bounds.any { !it.isFinite() } || bounds[2] <= bounds[0] || bounds[3] <= bounds[1]) throw ProbeError("bounds")
                Actor(a.s("role"), tex, clips, bounds)
            }
            if (actors.isEmpty() || actors.size > 32) throw ProbeError("actors")
            val p = o["place"]!!.jsonObject
            val spots = p["spots"]!!.jsonArray.map { e -> e.jsonObject.let { Spot(it.s("key"), it.f("x"), it.f("y"), it.f("scale"), it.f("height")) } }
            if (spots.none { it.key != "hero" } || spots.any { it.x !in 0f..1f || it.y !in 0f..1f || it.scale !in 0.05f..4f || it.height !in 0.01f..1f }) throw ProbeError("spots")
            val place = Place(safe(p.s("paint")), safe(p.s("front")), p.i("w"), p.i("h"), spots)
            if (place.w !in 64..4096 || place.h !in 64..4096) throw ProbeError("place size")
            return ProbeManifest(actors, place)
        }
    }
}

/**
 * Who plays what (deterministic, nothing saved): each slot cycles breathe x2, then walks across its lane and back,
 * starting at a different phase so the creatures never move in sync. [walkSpeed] is author units per frame.
 */
object ProbeScript {
    data class Beat(val clip: Int, val frame: Float, val dx: Float, val facing: Int)

    /** [clips] = (name, frames) of the actor; [t] = seconds since start; [lane] = half the lane width in author units. */
    fun beat(clips: List<Pair<String, Int>>, t: Double, slot: Int, lane: Float, walkSpeed: Float = 2.2f): Beat {
        val breathe = clips.indexOfFirst { it.first == "breathe" }.coerceAtLeast(0)
        val walk = clips.indexOfFirst { it.first == "walk" }
        val fb = clips[breathe].second - 1
        val restFrames = 2 * fb
        val walkFrames = if (walk < 0) 0 else kotlin.math.ceil(4 * lane / walkSpeed).toInt().coerceAtLeast(1)
        val period = restFrames + walkFrames
        val f = (t * 24.0 + slot * 37.0) % period
        if (walk < 0 || f < restFrames) return Beat(breathe, (f % fb).toFloat(), 0f, 1)
        val w = (f - restFrames).toFloat()
        val fw = clips[walk].second - 1
        // From the spot to the right end, back past the spot to the left end, and back to the spot: the path is
        // continuous (no jump at the start or end of a walk) and the walk cycle repeats while the actor moves.
        val d = w * (4 * lane / walkFrames) // the step closes the path exactly at the end of the walk
        val back = d >= lane && d < 3 * lane
        val dx = if (d < lane) d else if (back) 2 * lane - d else d - 4 * lane
        return Beat(walk, w % fw, dx, if (back) -1 else 1)
    }
}

/** Frame-time statistics over a sliding window (pure, unit-tested). */
class FrameStats(private val size: Int = 240) {
    private val ns = LongArray(size)
    private var n = 0
    private var at = 0
    fun add(intervalNs: Long) { ns[at] = intervalNs; at = (at + 1) % size; if (n < size) n++ }
    fun count() = n
    fun clear() { n = 0; at = 0 }
    private fun sorted() = ns.copyOf(n).also { it.sort() }
    /** Frames per second over the window (frame count / time taken), so uneven frames lower it. */
    fun fps(): Double = if (n == 0) 0.0 else n * 1e9 / (0 until n).sumOf { ns[it] }
    fun p95Ms(): Double = if (n == 0) 0.0 else sorted()[((n - 1) * 95) / 100] / 1e6
    /** The typical frame time (median): the rate the system actually gives this screen (60 Hz on many phones). */
    fun medianNs(): Long = if (n == 0) 0L else sorted()[n / 2]
    /** Share of frames that took longer than 1.5 x the display's frame time [vsyncNs]. */
    fun slowShare(vsyncNs: Long): Double = if (n == 0) 0.0 else (0 until n).count { ns[it] > vsyncNs * 3 / 2 }.toDouble() / n
}
