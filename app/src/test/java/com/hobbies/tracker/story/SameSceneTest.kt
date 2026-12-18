package com.hobbies.tracker.story

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** P6-02a (D516-D518): the same-scene reader prototype: one scene as novel + panel script, and the sample pack check. */
class SameSceneTest {
    private val now = 1_800_000_000_000L
    private val book = Reader.book(StoryRules.view(SameScene.build(now)), { null }, emptySet())
    private val fixture = listOf(File("src/debug/assets/${SameScene.FIXTURE_ASSET}"), File("app/src/debug/assets/${SameScene.FIXTURE_ASSET}")).first { it.isFile }

    @Test fun oneReadableChapterTheSameSceneAsTextAndAsPanels() {
        assertEquals(1, book.chapters.size)
        val ch = book.chapters[0]
        assertEquals(SameScene.NODE, ch.id)
        assertEquals(9, ch.paragraphs.size)
        assertTrue(ch.paragraphs[0].startsWith("The ninth lantern on the road died"))
        assertEquals(SameScene.ART, ch.assets)
        val p = ch.panels
        assertEquals(6, p.size)
        assertEquals(SameScene.ART, p.map { it.asset })
        assertEquals((1..6).toList(), p.map { it.number })
        assertTrue(p.all { it.of == 6 && !it.waiting && it.label.startsWith("Story picture ") })
        assertEquals("The ninth lantern dies while Ilse watches.", p[0].caption)
        assertNull(p[1].caption) // a silent panel: picture only
        assertEquals("\u201CIs that a warning?\u201D\n\u201CIt is a toll.\u201D", p[4].caption)
        assertEquals("Bridge or ford. Before the tenth goes out.", p[5].caption)
        // No speaker id and no art-route description ever reaches the words.
        val words = p.mapNotNull { it.caption }.joinToString("\n")
        assertFalse(words.contains("toll-woman") || words.contains("hero") || SameScene.ALT.any { words.contains(it) })
        // Review B-M1: TalkBack reads the alt text with the picture (never drawn as words).
        assertEquals("Story picture 2 of 6. " + SameScene.ALT[1], p[1].pictureLabel)
        assertEquals("Story picture 2 of 6", p[1].alt)
        // The export stays the prose (plain text of readable chapters).
        assertTrue(Reader.export(book).contains("Bridge or ford. Choose before the tenth goes out."))
    }

    @Test fun watchPlaysThePanelsThatAreOnThisPhone() {
        val ch = book.chapters[0]
        assertNull(Reader.script(ch, emptySet()))
        assertEquals(6, Reader.script(ch, SameScene.ART.toSet())!!.shots.size)
        assertEquals(2, Reader.script(ch, SameScene.ART.take(2).toSet())!!.shots.size)
    }

    @Test fun aScriptPanelNotDrawnYetWaitsAsPictureOnItsWay() {
        val p = Reader.scripted(listOf(
            Panel(asset = null, alt = "A road.", caption = "Night.", lines = listOf(PanelLine("hero", " "), PanelLine("toll-woman", "Go."))),
            Panel(asset = "ast_x", caption = ""),
        ))
        assertTrue(p[0].waiting); assertEquals("Story picture 1 of 2", p[0].label); assertEquals("Night.\n\u201CGo.\u201D", p[0].caption)
        assertEquals("Story picture 1 of 2. A road.", p[0].pictureLabel)
        assertFalse(p[0].caption!!.contains("toll-woman") || p[0].caption!!.contains("A road"))
        assertFalse(p[1].waiting); assertNull(p[1].caption); assertEquals("Story picture 2 of 2", p[1].pictureLabel)
    }

    @Test fun aNodeWithoutAScriptStillPairsParagraphsWithPictures() {
        val v = StoryRules.view(SameScene.build(now)).let { it.copy(nodes = it.nodes.map { n -> n.copy(panels = emptyList()) }) }
        val ch = Reader.book(v, { null }, emptySet()).chapters[0]
        assertEquals(6, ch.panels.size)
        assertEquals(ch.paragraphs[0], ch.panels[0].caption)
    }

    @Test fun theFixturePackIsAcceptedOnlyAsTheFixture() {
        val got = SameScene.read(fixture, allowFixture = true)
        assertEquals((1..6).toList(), got.map { it.n })
        assertEquals(SameScene.FIXTURE, got.map { it.sha256 })
        refused(fixture, allowFixture = false)
    }

    @Test fun anyChangeToThePackIsRefused() {
        val dir = File(System.getProperty("java.io.tmpdir"), "samescene-" + System.nanoTime()).apply { mkdirs() }
        try {
            // One byte of a panel changed (stated hash kept).
            refused(rewrite(dir, "a") { name, b -> if (name == "p3.png") b.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() } else b })
            // The fixture's own bytes claimed as the approved paid pack.
            refused(rewrite(dir, "b") { name, b -> if (name == "manifest.json") String(b).replace("\"synthetic\"", "\"${SameScene.ROUTE}\"").toByteArray() else b })
            // Panels swapped (each panel is pinned to its place).
            refused(rewrite(dir, "c", swap = "p1.png" to "p2.png") { _, b -> b })
            // An extra file.
            refused(rewrite(dir, "d", extra = "x.png") { _, b -> b })
            // A missing panel.
            refused(rewrite(dir, "e", drop = "p6.png") { _, b -> b })
            // A consistent pack (manifest hashes rewritten to the new bytes) still fails the pin of its place.
            refused(consistent(dir))
            // A stated size that disagrees with the entry.
            refused(rewrite(dir, "g") { name, b -> if (name == "manifest.json") Regex("\"bytes\": (\\d+)").replace(String(b)) { m -> "\"bytes\": " + (m.groupValues[1].toLong() + 1) }.toByteArray() else b })
            // An unknown manifest key.
            refused(rewrite(dir, "h") { name, b -> if (name == "manifest.json") String(b).replaceFirst("{", "{\"extra\": 1, ").toByteArray() else b })
            // Another scene or style.
            refused(rewrite(dir, "f") { name, b -> if (name == "manifest.json") String(b).replace("\"M1\"", "\"M2\"").toByteArray() else b })
        } finally { dir.deleteRecursively() }
    }

    /** p3 replaced by other bytes, with its manifest hash and size updated to match: only the pin can refuse it. */
    private fun consistent(dir: File): File {
        val other = ZipFile(fixture).use { z -> z.getInputStream(z.getEntry("p4.png")).readBytes() }
        val m0 = ZipFile(fixture).use { z -> String(z.getInputStream(z.getEntry("manifest.json")).readBytes()) }
        val p3 = SameScene.FIXTURE[2]
        val oldSize = ZipFile(fixture).use { z -> z.getEntry("p3.png").size }
        val m = m0.replace(p3, SameScene.sha256(other)).replace("\"bytes\": $oldSize,\n   \"file\": \"p3.png\"", "\"bytes\": ${other.size},\n   \"file\": \"p3.png\"")
        return rewrite(dir, "consistent") { name, b -> when (name) { "p3.png" -> other; "manifest.json" -> m.toByteArray(); else -> b } }
    }

    private fun refused(f: File, allowFixture: Boolean = true) {
        try { SameScene.read(f, allowFixture); fail("accepted ${f.name}") } catch (e: IOException) { assertTrue(e.message!!.isNotBlank()) }
    }

    private fun rewrite(dir: File, name: String, swap: Pair<String, String>? = null, extra: String? = null, drop: String? = null, change: (String, ByteArray) -> ByteArray): File {
        val entries = ZipFile(fixture).use { z -> z.entries().asSequence().map { it.name to z.getInputStream(it).readBytes() }.toList() }.toMap().toMutableMap()
        swap?.let { (a, b) -> val t = entries[a]!!; entries[a] = entries[b]!!; entries[b] = t }
        extra?.let { entries[it] = entries["p1.png"]!! }
        drop?.let { entries.remove(it) }
        val out = File(dir, "$name.zip")
        ZipOutputStream(out.outputStream()).use { z ->
            for ((n, b0) in entries) {
                val b = change(n, b0)
                z.putNextEntry(ZipEntry(n).apply { method = ZipEntry.STORED; size = b.size.toLong(); compressedSize = b.size.toLong(); crc = CRC32().apply { update(b) }.value })
                z.write(b); z.closeEntry()
            }
        }
        return out
    }
}
