package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.story.SameScene
import com.hobbies.tracker.ui.screens.StoryArt
import com.hobbies.tracker.ui.screens.StoryReader
import com.hobbies.tracker.ui.screens.StorySample
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * P6-02a same-scene reader prototype (D516), Hobbies Test only. KEY=value lines, never story text. Commands, in order:
 *   tamper         the fixture with one byte of panel 3 changed: must be refused, nothing shown or kept
 *   fixture        loads the made-up fixture pack (six coloured panels, pinned hashes): one chapter, novel + panels
 *   open:<mode>    opens chapter 1 in novel | manga | watch
 *   cmd:<c>        a reader command (scroll:<i>, next, skip, again, done)
 *   close          closes the reader
 *   clean          "Back to my own story"
 *   get (always)   LOADS, REFUSALS, READY, SHOWN, CHAPTERS, PANELS, SCRIPTED (panels with words), WAITING, SPEAKER_SHOWN
 *                  (a speaker id in the words: must be 0), NOVEL_PARAS, ART_READY (sample pictures decoded by the open
 *                  reader), OPEN, MODE, PICTURES, PENDING, SHOTS, STILL, LEVEL, ALT_OK, CANON_DB
 */
object P602aHooks {
    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val r = StoryReader
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                cmd == "fixture" -> {
                    r.panelsShown = 0; r.picturesShown = 0; r.pendingShown = 0; r.shots = 0; r.lastAlt = ""
                    line("ANSWER", StorySample.loadFixture(app) ?: "loaded")
                }
                cmd == "tamper" -> line("ANSWER", StorySample.loadBytes(app, tampered(app)) ?: "loaded")
                cmd.startsWith("open:") -> {
                    val mode = when (cmd.removePrefix("open:")) { "manga" -> StoryReader.Mode.MANGA; "watch" -> StoryReader.Mode.WATCH; else -> StoryReader.Mode.NOVEL }
                    val ch = r.load(app).chapters.firstOrNull()
                    line("ANSWER", if (ch == null) "no-chapter" else r.openChapter(app, ch.id, mode)?.let { "refused" } ?: "opened")
                }
                cmd.startsWith("cmd:") -> withContext(Dispatchers.Main) { r.command = cmd.removePrefix("cmd:") }
                cmd == "close" -> withContext(Dispatchers.Main) { r.close() }
                cmd == "clean" -> StorySample.clear(app)
            }
        }
        val b = r.load(app)
        val ch = b.chapters.firstOrNull()
        val panels = ch?.panels.orEmpty()
        val words = panels.mapNotNull { it.caption }.joinToString("\n")
        line("LOADS", StorySample.loads)
        line("REFUSALS", StorySample.refusals)
        line("READY", StorySample.ready)
        line("SHOWN", StorySample.shown)
        line("CHAPTERS", b.chapters.size)
        line("PANELS", panels.size)
        line("SCRIPTED", panels.count { it.caption != null })
        line("WAITING", panels.count { it.waiting })
        // Review B-L6: no speaker id or name prefix ("toll-woman:", "Ilse:", any "word: " line start) in the words.
        line("SPEAKER_SHOWN", listOf("toll-woman", "hero", "companion", "Ilse", "Cinder").count { words.contains("$it:") || words.contains("\"$it\"") } +
            Regex("(?m)^[\\w][\\w-]*: ").findAll(words).count())
        line("NOVEL_PARAS", ch?.paragraphs?.size ?: 0)
        line("ART_READY", StoryArt.ready.count { it in SameScene.ART })
        line("OPEN", if (r.open != null) 1 else 0)
        line("MODE", r.open?.mode?.name?.lowercase() ?: "none")
        line("PICTURES", r.picturesShown)
        line("PENDING", r.pendingShown)
        line("SHOTS", r.shots)
        line("STILL", r.lastStill)
        line("LEVEL", r.level.ifEmpty { "none" })
        line("ALT_OK", r.lastAlt.isEmpty() || r.lastAlt.startsWith("Story picture ") || r.lastAlt.startsWith("Story text "))
        line("CANON_DB", com.hobbies.tracker.story.Story.exists(app))
    }

    /** The fixture pack again with the last byte of panel 3 changed (its stated hash stays): the check must refuse it. */
    private fun tampered(c: Context): ByteArray {
        val src = c.assets.open(SameScene.FIXTURE_ASSET).use { it.readBytes() }
        val out = ByteArrayOutputStream()
        ZipInputStream(src.inputStream()).use { zin ->
            ZipOutputStream(out).use { zout ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    val data = zin.readBytes()
                    if (e.name == "p3.png") data[data.size - 1] = (data[data.size - 1].toInt() xor 0x01).toByte()
                    val n = ZipEntry(e.name).apply { method = ZipEntry.STORED; size = data.size.toLong(); compressedSize = data.size.toLong(); crc = CRC32().apply { update(data) }.value }
                    zout.putNextEntry(n); zout.write(data); zout.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }
}
