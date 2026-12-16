package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.pictures.Fetched
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.pictures.Registered
import com.hobbies.tracker.repo
import com.hobbies.tracker.story.Reader
import com.hobbies.tracker.story.ReaderMarks
import com.hobbies.tracker.story.ReaderWorld
import com.hobbies.tracker.story.Story
import com.hobbies.tracker.story.StoryRules
import com.hobbies.tracker.ui.screens.PicturesLab
import com.hobbies.tracker.ui.screens.StoryReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * P6-02b readers, Hobbies Test only. A made-up story in memory ([ReaderWorld], read through the spoiler wall); the
 * phone's own story.db is never touched. KEY=value lines, never story text. Commands, comma-separated, in order:
 *   world          the made-up story replaces what the readers show (until clean); every reading mark forgotten
 *   art            two of chapter 1's three pictures stored in the picture library (P4-10 lab files, local, €0)
 *   land           the third picture arrives (it must appear in place, with no new unlock)
 *   open:<n>:<m>   opens chapter n of the book (1-based, book order) in m = novel | manga | watch
 *   cmd:<c>        a reader command: scroll:<i>, next, skip, again, done
 *   close          closes the reader
 *   drive:1|0      drive mode on/off (Settings drive start), for the "not while driving" check
 *   newphone       forgets every reading mark (what a new phone or a restore does)
 *   clean          back to the phone's own story, reader closed, drive mode off
 *   get (always)   ACTIVE, SHELVES, CHAPTERS, NEW, ON_THE_WAY, OPEN, MODE, OPENS, NOVEL, MANGA, PANELS, PICTURES,
 *                  PENDING, WATCH_STARTS, WATCH_ENDS, SKIPS, SHOTS, STILL, REFUSED, INDEX, POS_M1_MANGA, POS_M1_NOVEL,
 *                  LEVEL (motion level the open reader got), SEEN, EXPORT_CHAPTERS, EXPORT_LEAK, LEAK (the locked marker in anything the readers hold: must be 0),
 *                  ALT_OK (the last accessibility label is a fixed story label), ART_READY (chapter 1 pictures shown by the
 *                  open reader), CANON_DB (story.db exists). "world" also zeroes the counters.
 */
object P602bHooks {
    private var lastAnswer = ""

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val r = StoryReader
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                cmd == "world" -> {
                    r.opens = 0; r.novelShown = 0; r.mangaShown = 0; r.panelsShown = 0; r.picturesShown = 0; r.pendingShown = 0
                    r.watchStarts = 0; r.watchEnds = 0; r.skips = 0; r.refused = 0; r.lastStill = false; r.lastAlt = ""; r.lastIndex = -1; r.shots = 0; r.level = ""
                    val side = app.repo.allItemsOnce().minByOrNull { it.id }?.id ?: 1L
                    r.viewForTest = StoryRules.view(ReaderWorld.build(System.currentTimeMillis(), side))
                    ReaderMarks.clearForTest(app)
                    r.load(app)
                }
                cmd == "art" -> line("ART", store(app, listOf(ReaderWorld.ART_1, ReaderWorld.ART_2)))
                cmd == "land" -> line("LAND", store(app, listOf(ReaderWorld.ART_LATE)))
                cmd.startsWith("open:") -> {
                    val (n, m) = cmd.removePrefix("open:").split(':').let { it[0].toInt() to it.getOrElse(1) { "novel" } }
                    val b = r.load(app)
                    val ch = b.chapters.getOrNull(n - 1)
                    val mode = when (m) { "manga" -> StoryReader.Mode.MANGA; "watch" -> StoryReader.Mode.WATCH; else -> StoryReader.Mode.NOVEL }
                    lastAnswer = if (ch == null) "no-chapter" else r.openChapter(app, ch.id, mode)?.let { "refused" } ?: "opened"
                    line("ANSWER", lastAnswer)
                }
                cmd.startsWith("cmd:") -> withContext(Dispatchers.Main) { r.command = cmd.removePrefix("cmd:") }
                cmd == "close" -> withContext(Dispatchers.Main) { r.close() }
                cmd == "drive:1" -> app.repo.prefs.setDriveStart(System.currentTimeMillis())
                cmd == "drive:0" -> app.repo.prefs.setDriveStart(0)
                cmd == "newphone" -> { ReaderMarks.clearForTest(app); r.load(app) }
                cmd == "clean" -> {
                    withContext(Dispatchers.Main) { r.close(); r.command = null }
                    r.viewForTest = null
                    app.repo.prefs.setDriveStart(0)
                    r.load(app)
                }
            }
        }
        val b = r.load(app)
        val open = r.open
        val export = Reader.export(b)
        val held = listOf(b.toString(), export, r.lastAlt).joinToString("\n")
        line("ACTIVE", b.active)
        line("SHELVES", b.shelves.size)
        line("CHAPTERS", b.chapters.size)
        line("NEW", b.newCount)
        line("ON_THE_WAY", b.onTheWay)
        line("OPEN", open?.let { o -> b.chapters.indexOfFirst { it.id == o.id } + 1 } ?: 0)
        line("MODE", open?.mode?.name?.lowercase() ?: "none")
        line("OPENS", r.opens)
        line("NOVEL", r.novelShown)
        line("MANGA", r.mangaShown)
        line("PANELS", r.panelsShown)
        line("PICTURES", r.picturesShown)
        line("PENDING", r.pendingShown)
        line("WATCH_STARTS", r.watchStarts)
        line("WATCH_ENDS", r.watchEnds)
        line("SKIPS", r.skips)
        line("SHOTS", r.shots)
        line("STILL", r.lastStill)
        line("LEVEL", r.level.ifEmpty { "none" })
        line("REFUSED", r.refused)
        line("INDEX", r.lastIndex)
        line("POS_M1_MANGA", ReaderMarks.position(app, ReaderWorld.M1, manga = true))
        line("POS_M1_NOVEL", ReaderMarks.position(app, ReaderWorld.M1, manga = false))
        line("SEEN", ReaderMarks.seen(app).size)
        line("EXPORT_CHAPTERS", Regex("(?m)^Chapter \\d+$").findAll(export).count())
        line("EXPORT_LEAK", if (export.contains(ReaderWorld.LOCKED_MARK)) 1 else 0)
        line("LEAK", if (held.contains(ReaderWorld.LOCKED_MARK)) 1 else 0)
        line("ALT_OK", r.lastAlt.isEmpty() || r.lastAlt.startsWith("Story picture ") || r.lastAlt.startsWith("Story text "))
        line("ART_READY", com.hobbies.tracker.ui.screens.StoryArt.ready.count { it in ReaderWorld.LAB.keys })
        line("CANON_DB", Story.exists(app))
    }

    /** Stores lab pictures under the made-up chapter's picture ids (the library's real register + download path). */
    private suspend fun store(c: Context, ids: List<String>): String {
        PicturesLab.ensureSource(c)
        val lib = Libraries.get(c)
        val lab = PicturesLab.manifest(c).associateBy { it.assetId }
        var ready = 0
        for (id in ids) {
            val base = lab[ReaderWorld.LAB.getValue(id)] ?: continue
            val reg = lib.register(base.copy(assetId = id, kind = "story test", refs = setOf("test:p602b")))
            if (reg !is Registered.New && reg !is Registered.Same) continue
            if (lib.openReady(id, base.version) != null || lib.fetch(id, base.version) is Fetched.Ready) ready++
        }
        return "$ready/${ids.size}"
    }
}
