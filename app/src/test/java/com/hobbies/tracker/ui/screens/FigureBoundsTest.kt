package com.hobbies.tracker.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** D825: cut-outs are placed by what is painted, never by their canvas. */
class FigureBoundsTest {
    private fun picture(w: Int, h: Int, l: Int, t: Int, r: Int, b: Int): IntArray =
        IntArray(w * h) { i -> val x = i % w; val y = i / w; if (x in l until r && y in t until b) 0xFF336699.toInt() else 0 }

    @Test
    fun scanFindsThePaintedBoundsAndTheHead() {
        val px = picture(100, 100, 20, 10, 60, 90)
        val b = FigureBounds.scan(px, 100, 100)
        assertTrue(b.l in 20..21 && b.t in 10..11)
        assertTrue(b.r in 59..62 && b.b in 89..92)
        assertTrue(b.headX in 38..42)
    }

    @Test
    fun anEmptyPictureCountsAsFullyPainted() {
        val b = FigureBounds.scan(IntArray(16), 4, 4)
        assertEquals(FigureBounds.B(0, 0, 4, 4, 2, 4, 4), b)
    }

    @Test
    fun fullStandsOnTheFloorAtTheLargestUnclippedSize() {
        val b = FigureBounds.B(100, 50, 300, 450, 200, 512, 512) // 200 x 400 painted
        val (src, dst) = FigureBounds.place(b, 300f, 400f, FigureCrop.FULL)
        assertEquals(listOf(100, 50, 200, 400), src.toList())
        // Height-limited: 400 tall, 200 wide, centred, feet on the bottom edge.
        assertEquals(listOf(50, 0, 200, 400), dst.toList())
        // A wide frame: still the whole height, feet on the floor.
        val (_, d2) = FigureBounds.place(b, 1000f, 200f, FigureCrop.FULL)
        assertEquals(200, d2[1] + d2[3])
        assertEquals(100, d2[2])
    }

    @Test
    fun fourStagesShareOneFloorLine() {
        // Different canvases and paddings: every stage's feet land on the frame's bottom.
        listOf(FigureBounds.B(0, 0, 512, 512, 256, 512, 512), FigureBounds.B(40, 120, 470, 500, 250, 512, 512), FigureBounds.B(10, 0, 1000, 990, 500, 1024, 1024))
            .forEach { b -> val (_, d) = FigureBounds.place(b, 320f, 360f, FigureCrop.FULL); assertEquals(360, d[1] + d[3]); assertTrue(d[2] <= 320) }
    }

    @Test
    fun bustFillsTheFrameAroundTheHeadAndStaysInThePicture() {
        val b = FigureBounds.B(100, 50, 300, 450, 180, 512, 512)
        val (src, dst) = FigureBounds.place(b, 200f, 200f, FigureCrop.BUST)
        assertEquals(listOf(0, 0, 200, 200), dst.toList())
        assertTrue(src[0] >= 0 && src[0] + src[2] <= 512 && src[1] >= 0 && src[1] + src[3] <= 512)
        assertTrue(src[0] < 180 && src[0] + src[2] > 180) // the head is inside the window
        assertTrue(src[1] <= 50) // starts at or above the top of the head
    }

    @org.junit.Test
    fun aFigureCutOffOnOneSideComesInFromThatSide() {
        val right = FigureBounds.B(100, 50, 512, 450, 300, 512, 512) // painted up to the right edge
        assertTrue(right.cutRight && !right.cutLeft && !right.opaque)
        val (_, d) = FigureBounds.place(right, 600f, 400f, FigureCrop.FULL)
        assertEquals(600, d[0] + d[2])
        val left = FigureBounds.B(0, 50, 300, 450, 150, 512, 512)
        assertEquals(0, FigureBounds.place(left, 600f, 400f, FigureCrop.FULL).second[0])
        assertTrue(FigureBounds.B(0, 0, 512, 512, 256, 512, 512).opaque)
    }
}
