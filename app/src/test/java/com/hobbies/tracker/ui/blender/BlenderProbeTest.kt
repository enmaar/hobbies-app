package com.hobbies.tracker.ui.blender

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class BlenderProbeTest {
    /** One layer, 3 vertices, 1 triangle, 2 frames: frame 0 absolute, frame 1 as [mode]. */
    private fun clip(mode: Int = 1, picture: Int = 0, trailing: Int = 0, firstMode: Int = 0, index: Int = 2): ByteArray {
        val b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        b.put("HBP2".toByteArray()); b.putShort(1); b.putShort(2)
        b.putShort(3); b.putShort(1)
        floatArrayOf(0f, 0f, 10f, 0f, 0f, 10f).forEach { b.putFloat(it) }
        b.putShort(0); b.putShort(1); b.putShort(index.toShort())
        b.putFloat(1f)
        b.putShort(0); b.put(firstMode.toByte())
        val first = shortArrayOf(8, 16, -8, 0, 80, -800)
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
        // Breathe only (no walk clip): never leaves its spot.
        repeat(100) { assertEquals(0f, ProbeScript.beat(listOf("breathe" to 85), it * 0.7, 3, 0f).dx) }
    }

    @Test fun frameStatsCountSlowFrames() {
        val s = FrameStats(10)
        repeat(9) { s.add(16_666_667L) }
        s.add(50_000_000L)
        assertEquals(60.0, s.fps(), 0.1)
        assertEquals(0.1, s.slowShare(16_666_667L), 1e-9)
        repeat(10) { s.add(16_666_667L) }
        assertEquals(0.0, s.slowShare(16_666_667L), 1e-9)
    }
}
