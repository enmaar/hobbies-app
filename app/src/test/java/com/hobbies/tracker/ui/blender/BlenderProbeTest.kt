package com.hobbies.tracker.ui.blender

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class BlenderProbeTest {
    /** One layer, 3 vertices, 1 triangle, 2 frames: frame 0 absolute, frame 1 as [mode]. */
    private fun clip(mode: Int = 1, picture: Int = 0, trailing: Int = 0, firstMode: Int = 0, index: Int = 2, gain: Float = 1f, big: Short = -800): ByteArray {
        val b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        b.put("HBP2".toByteArray()); b.putShort(1); b.putShort(2)
        b.putShort(3); b.putShort(1)
        floatArrayOf(0f, 0f, 10f, 0f, 0f, 10f).forEach { b.putFloat(it) }
        b.putShort(0); b.putShort(1); b.putShort(index.toShort())
        b.putFloat(gain)
        b.putShort(0); b.put(firstMode.toByte())
        val first = shortArrayOf(8, 16, -8, 0, 80, big)
        if (firstMode == 0) first.forEach { b.putShort(it) } else first.forEach { b.put(it.toByte()) }
        b.putShort(picture.toShort()); b.put(mode.toByte())
        val d = intArrayOf(1, -1, 2, -2, 0, 127)
        if (mode == 1) d.forEach { b.put(it.toByte()) } else if (mode == 2) d.forEach { b.putShort(it.toShort()) } else d.forEach { b.putShort(it.toShort()) }
        repeat(trailing) { b.put(0) }
        return b.array().copyOf(b.position())
    }

    @Test fun parsesAbsoluteAndDeltaFrames() {
        val c = ProbeClip.parse(clip(mode = 1), textures = 1)
        assertEquals(2, c.frames)
        assertEquals(6, c.stride)
        assertEquals(listOf<Short>(8, 16, -8, 0, 80, -800), c.pos.toList().subList(0, 6))
        assertEquals(listOf<Short>(9, 15, -6, -2, 80, -673), c.pos.toList().subList(6, 12))
        val w = ProbeClip.parse(clip(mode = 2), textures = 1)
        assertEquals(c.pos.toList(), w.pos.toList())
        val a = ProbeClip.parse(clip(mode = 0), textures = 1)
        assertEquals(listOf<Short>(1, -1, 2, -2, 0, 127), a.pos.toList().subList(6, 12))
    }

    private fun rejects(bytes: ByteArray, textures: Int = 1) {
        try { ProbeClip.parse(bytes, textures); fail("accepted a bad clip") } catch (_: ProbeError) {}
    }

    @Test fun rejectsBadClips() {
        rejects(clip(trailing = 1))
        rejects(clip(picture = 1))
        rejects(clip(firstMode = 1))
        rejects(clip(index = 3))
        rejects(clip(mode = 7))
        rejects(clip().copyOf(40))
        rejects(clip().also { it[0] = 'X'.code.toByte() })
        rejects(ByteArray(0))
        rejects(clip(gain = 9f))
        rejects(clip(mode = 1, big = Short.MAX_VALUE)) // delta 127 overflows int16
        // A header that claims 2000 frames of 20,000 vertices but carries no frame data fails before reserving memory.
        val b = ByteBuffer.allocate(8 + 4 + 8 * 20_000 + 6 + 4).order(ByteOrder.LITTLE_ENDIAN)
        b.put("HBP2".toByteArray()); b.putShort(1); b.putShort(2000); b.putShort(20_000); b.putShort(1)
        repeat(40_000) { b.putFloat(0f) }; b.putShort(0); b.putShort(1); b.putShort(2); b.putFloat(1f)
        rejects(b.array())
    }

    private val manifest = """{"version":1,"fps":24,"actors":[{"role":"pet","textures":[{"file":"a0/t0.webp","w":20,"h":20}],
        "clips":[{"name":"breathe","file":"a0/breathe.bin","frames":85,"loop":true},{"name":"walk","file":"a0/walk.bin","frames":37,"loop":true}],
        "bounds":[-100,-200,100,0]}],"place":{"paint":"place/paint.webp","front":"place/front.webp","w":1080,"h":2184,
        "spots":[{"key":"hero","x":0.5,"y":0.62,"scale":1,"height":0.2,"tint":"#fff"},{"key":"pet1","x":0.25,"y":0.44,"scale":0.8,"height":0.12}]}}"""

    @Test fun readsManifest() {
        val m = ProbeManifest.parse(manifest)
        assertEquals(1, m.actors.size)
        assertEquals("walk", m.actors[0].clips[1].name)
        assertEquals(2, m.place.spots.size)
    }

    @Test fun rejectsUnsafeOrBrokenManifests() {
        listOf(
            manifest.replace("a0/t0.webp", "../secret.webp"),
            manifest.replace("a0/walk.bin", "/sdcard/x.bin"),
            manifest.replace("\"version\":1", "\"version\":2"),
            manifest.replace("\"x\":0.25", "\"x\":3"),
            manifest.replace("[-100,-200,100,0]", "[100,-200,-100,0]"),
            manifest.replace("\"w\":1080", "\"w\":10"),
            manifest.replace(",{\"key\":\"pet1\",\"x\":0.25,\"y\":0.44,\"scale\":0.8,\"height\":0.12}", ""), // hero spot only
            manifest.replace("\"frames\":37", "\"frames\":1"),
        ).forEach { bad ->
            try { ProbeManifest.parse(bad); fail("accepted: $bad") } catch (_: ProbeError) {}
        }
    }

    @Test fun scriptIsDeterministicAndStaysInLane() {
        val clips = listOf("breathe" to 85, "walk" to 37)
        val a = ProbeScript.beat(clips, 12.34, 2, 60f)
        assertEquals(a, ProbeScript.beat(clips, 12.34, 2, 60f))
        var walked = false
        for (i in 0 until 2000) {
            val b = ProbeScript.beat(clips, i / 24.0, 1, 60f)
            assertTrue(b.dx in -60.01f..60.01f)
            assertTrue(b.frame >= 0f && b.frame < clips[b.clip].second - 1)
            if (b.clip == 1) walked = true else assertEquals(0f, b.dx)
        }
        assertTrue(walked)
        // The path is continuous: never more than one step between frames, also when a walk starts or ends.
        for (slot in 0..5) for (i in 0 until 3000) {
            val a0 = ProbeScript.beat(clips, i / 24.0, slot, 60f).dx
            val a1 = ProbeScript.beat(clips, (i + 1) / 24.0, slot, 60f).dx
            assertTrue("slot $slot frame $i: $a0 -> $a1", kotlin.math.abs(a1 - a0) <= 2.2f + 1e-3f)
        }
        // Breathe only (no walk clip): never leaves its spot.
        repeat(100) { assertEquals(0f, ProbeScript.beat(listOf("breathe" to 85), it * 0.7, 3, 0f).dx) }
    }

    @Test fun groundSpeedIsTheFeetsBackwardSpeed() {
        // One layer of 4 vertices: two feet on the floor (y = 0) moving back 2 units a frame, two body points above.
        val frames = 5
        val b = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        b.put("HBP2".toByteArray()); b.putShort(1); b.putShort(frames.toShort()); b.putShort(4); b.putShort(2)
        repeat(8) { b.putFloat(1f) }
        shortArrayOf(0, 1, 2, 1, 2, 3).forEach { b.putShort(it) }
        b.putFloat(1f)
        for (f in 0 until frames) {
            b.putShort(0); b.put(0)
            shortArrayOf((-16 * f).toShort(), 0, (40 - 16 * f).toShort(), 0, 0, -800, 40, -800).forEach { b.putShort(it) }
        }
        val c = ProbeClip.parse(b.array().copyOf(b.position()), 1)
        assertEquals(2f, c.groundSpeed(), 1e-4f)
    }

    @Test fun frameStatsCountSlowFrames() {
        val s = FrameStats(10)
        repeat(9) { s.add(16_666_667L) }
        s.add(50_000_000L)
        assertEquals(10 * 1e9 / (9 * 16_666_667.0 + 50_000_000.0), s.fps(), 0.01)
        assertEquals(0.1, s.slowShare(16_666_667L), 1e-9)
        repeat(10) { s.add(16_666_667L) }
        assertEquals(0.0, s.slowShare(16_666_667L), 1e-9)
        // Worst 5 %: with 6 slow frames in 100 the 95th-percentile frame is a slow one; with 4 it is not.
        val p = FrameStats(100)
        repeat(94) { p.add(16_666_667L) }; repeat(6) { p.add(50_000_000L) }
        assertEquals(50.0, p.p95Ms(), 0.01)
        p.clear(); repeat(96) { p.add(16_666_667L) }; repeat(4) { p.add(50_000_000L) }
        assertEquals(16.67, p.p95Ms(), 0.01)
    }
}
