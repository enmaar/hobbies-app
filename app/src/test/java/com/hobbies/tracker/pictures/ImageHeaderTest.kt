package com.hobbies.tracker.pictures

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ImageHeaderTest {
    @Test fun png() = assertEquals(ImageHeader.Info("image/png", 64, 48), ImageHeader.read(PictureLibraryTest.png(64, 48, 1)))

    @Test fun webp_lossy_lossless_extended() {
        val lossy = ByteArray(40).also {
            "RIFF".toByteArray().copyInto(it, 0); "WEBP".toByteArray().copyInto(it, 8); "VP8 ".toByteArray().copyInto(it, 12)
            it[23] = 0x9d.toByte(); it[24] = 0x01; it[25] = 0x2a
            it[26] = (600 and 0xff).toByte(); it[27] = (600 shr 8).toByte(); it[28] = (900 and 0xff).toByte(); it[29] = (900 shr 8).toByte()
        }
        assertEquals(ImageHeader.Info("image/webp", 600, 900), ImageHeader.read(lossy))
        val lossless = ByteArray(40).also {
            "RIFF".toByteArray().copyInto(it, 0); "WEBP".toByteArray().copyInto(it, 8); "VP8L".toByteArray().copyInto(it, 12)
            it[20] = 0x2f
            val bits = (1152 - 1) or ((384 - 1) shl 14)
            for (j in 0..3) it[21 + j] = (bits ushr (8 * j)).toByte()
        }
        assertEquals(ImageHeader.Info("image/webp", 1152, 384), ImageHeader.read(lossless))
        val ext = ByteArray(40).also {
            "RIFF".toByteArray().copyInto(it, 0); "WEBP".toByteArray().copyInto(it, 8); "VP8X".toByteArray().copyInto(it, 12)
            val w = 900 - 1; val h = 600 - 1
            for (j in 0..2) { it[24 + j] = (w ushr (8 * j)).toByte(); it[27 + j] = (h ushr (8 * j)).toByte() }
        }
        assertEquals(ImageHeader.Info("image/webp", 900, 600), ImageHeader.read(ext))
    }

    @Test fun jpeg_skips_segments_to_the_frame() {
        val j = byteArrayOf(
            0xff.toByte(), 0xd8.toByte(),
            0xff.toByte(), 0xe0.toByte(), 0, 4, 1, 2, // APP0, length 4
            0xff.toByte(), 0xc0.toByte(), 0, 11, 8, 0x01, 0x2c, 0x02, 0x58, 3, 0, 0, 0, 0, // SOF0 h=300 w=600
        )
        assertEquals(ImageHeader.Info("image/jpeg", 600, 300), ImageHeader.read(j))
    }

    @Test fun garbage_and_short_input() {
        assertNull(ImageHeader.read(ByteArray(0)))
        assertNull(ImageHeader.read(ByteArray(100) { 7 }))
        assertNull(ImageHeader.read("RIFF0000WEBPVP8Z".toByteArray() + ByteArray(20)))
    }

    /** The Hobbies Test proof set: every manifest entry is valid and matches its committed file exactly. */
    @Test fun lab_manifest_matches_the_committed_pictures() {
        val d = File("src/debug/assets/lab/p4-10")
        val root = Json.parseToJsonElement(File(d, "library-manifest.json").readText()).jsonObject
        assertEquals(LibraryRules.MANIFEST_FORMAT, root["formatVersion"]!!.jsonPrimitive.int)
        val assets = root["assets"]!!.jsonArray
        assertEquals(36, assets.size)
        assets.forEach { e ->
            val o = e.jsonObject
            // The pinned field set of manifest format 1 (golden contract, review F3).
            assertEquals(LibraryRules.MANIFEST_FIELDS.toSet(), o.keys)
            assertTrue(LibraryRules.validSource(o["source"]!!.jsonPrimitive.content))
            val file = File(d, o["source"]!!.jsonPrimitive.content.removePrefix("lab:"))
            val bytes = file.readBytes()
            assertEquals(file.name, o["sha256"]!!.jsonPrimitive.content, PictureLibraryTest.sha(bytes))
            assertEquals(o["bytes"]!!.jsonPrimitive.long, bytes.size.toLong())
            val h = ImageHeader.read(bytes.copyOf(64 * 1024))!!
            assertEquals(ImageHeader.Info(o["mime"]!!.jsonPrimitive.content, o["width"]!!.jsonPrimitive.int, o["height"]!!.jsonPrimitive.int), h)
            assertTrue(LibraryRules.validId(o["assetId"]!!.jsonPrimitive.content))
        }
    }
}
