package com.hobbies.tracker.story

import com.hobbies.tracker.ui.screens.SettingsRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P6-02b (design §3.2, D253, D426-D429): the readers' book, panels, cinematic script, export and reading marks. */
class ReaderTest {
    private val now = 1_800_000_000_000L
    private val side = 42L
    private val world = ReaderWorld.build(now, side)
    private val view = StoryRules.view(world)
    private fun titles(arc: String) = if (arc == StoryRules.titleArc(side)) "Made-up title" else null
    private val book = Reader.book(view, ::titles, emptySet())

    @Test fun theBookHoldsOnlyWhatTheWallShowsMainStoryFirst() {
        assertTrue(book.active)
        assertEquals(listOf(Reader.MAIN_TITLE, "Made-up title"), book.shelves.map { it.title })
        assertEquals(listOf(ReaderWorld.M1, ReaderWorld.M2), book.shelves[0].chapters.map { it.id })
        assertEquals(listOf(ReaderWorld.S1), book.shelves[1].chapters.map { it.id })
        // The prepared, locked chapter is neither listed nor counted; the only number is the owed count the wall shows.
        assertNull(book.chapter(ReaderWorld.M3))
        assertEquals(2, book.onTheWay)
        assertFalse(book.toString().contains(ReaderWorld.LOCKED_MARK))
        assertFalse(Reader.export(book).contains(ReaderWorld.LOCKED_MARK))
    }

    @Test fun chaptersAreNumberedInReadingOrderNeverByTheirPlannedPosition() {
        // M3 sits at planned position 5: if it were unlocked it would still be "Chapter 3", so a gap never hints at a branch.
        assertEquals(listOf("Chapter 1", "Chapter 2"), book.shelves[0].chapters.map { it.label })
        val s = StoryRules.unlock(world, world.ents.first { it.state == StoryRules.OWED && it.cls == StoryRules.CHAPTER && it.arc == StoryRules.MAIN }.id, ReaderWorld.M3, now)
        val b = Reader.book(StoryRules.view(s), ::titles, emptySet())
        assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 3"), b.shelves[0].chapters.map { it.label })
        assertEquals(1, b.onTheWay)
    }

    @Test fun aGoneOrBlankTitleIsASideStoryAndNewMarksFollowTheSeenSet() {
        val b = Reader.book(view, { "  " }, setOf(ReaderWorld.M1))
        assertEquals(Reader.SIDE_TITLE, b.shelves[1].title)
        assertEquals(2, b.newCount)
        assertFalse(b.chapter(ReaderWorld.M1)!!.isNew)
        assertEquals(3, book.newCount)
    }

    @Test fun panelsPairWordsWithPicturesInOrder() {
        val ch = book.chapter(ReaderWorld.M1)!!
        val p = ch.panels
        assertEquals(listOf(ReaderWorld.ART_1, ReaderWorld.ART_2, ReaderWorld.ART_LATE), p.map { it.asset })
        assertEquals(ch.paragraphs, p.map { it.caption })
        assertEquals(listOf(1, 2, 3), p.map { it.number })
        assertTrue(p.all { it.alt.startsWith("Story picture ${it.number} of 3. ") })
        // Extra words join the last panel; text without pictures is one caption card per paragraph.
        val two = Reader.panels(listOf("a", "b", "c"), listOf("x", "y"))
        assertEquals(listOf("a", "b\n\nc"), two.map { it.caption })
        val none = book.chapter(ReaderWorld.M2)!!.panels
        assertTrue(none.all { it.asset == null && it.alt.startsWith("Story text ") })
        assertEquals(2, none.size)
        // More pictures than words: the extra panels have no caption.
        assertEquals(listOf("a", null), Reader.panels(listOf("a"), listOf("x", "y")).map { it.caption })
    }

    @Test fun theMangaLayoutIsVerticalOnePanelPerRowInScriptOrder() {
        val p = book.chapter(ReaderWorld.M1)!!.panels
        val rows = Reader.mangaRows(p)
        assertEquals(p.size, rows.size)
        assertTrue(rows.all { it.size == 1 })
        assertEquals(p, rows.flatten())
    }

    @Test fun theCinematicUsesOnlyPicturesOnThisPhoneAndNamesNothing() {
        val ch = book.chapter(ReaderWorld.M1)!!
        assertNull(Reader.script(ch, emptySet()))
        assertNull(Reader.script(book.chapter(ReaderWorld.M2)!!, setOf(ReaderWorld.ART_1)))
        val s = Reader.script(ch, setOf(ReaderWorld.ART_1, ReaderWorld.ART_2))!!
        assertEquals(listOf(ReaderWorld.ART_1, ReaderWorld.ART_2), s.shots.map { it.picture })
        assertEquals("Chapter 1", s.shots[0].title)
        assertNull(s.shots[1].title)
        assertEquals(listOf("Story picture 1 of 3", "Story picture 2 of 3"), s.shots.map { it.alt })
        assertTrue(s.shots.all { it.ms in 3_000..12_000 && (it.caption?.length ?: 0) <= 182 })
        // When the late picture lands it simply joins: same chapter, one more shot, nothing else changes.
        val all = Reader.script(ch, setOf(ReaderWorld.ART_1, ReaderWorld.ART_2, ReaderWorld.ART_LATE))!!
        assertEquals(3, all.shots.size)
        assertEquals(Cinematic.Fx.FIREFLIES, all.shots.last().fx)
    }

    @Test fun shortCaptionsCutAtASentence() {
        val long = "One short line. " + "Two ".repeat(60) + "end."
        val c = Reader.shortCaption(long)
        assertEquals("One short line. …", c)
        assertEquals("Short.", Reader.shortCaption("Short."))
        assertTrue(Reader.shortCaption("x".repeat(400)).length <= 182)
    }

    @Test fun theExportIsPlainTextOfEveryReadableChapter() {
        val e = Reader.export(book)
        assertTrue(e.startsWith("Hobbies story\n"))
        assertEquals(3, Regex("(?m)^Chapter \\d+$").findAll(e).count())
        for (ch in book.chapters) ch.paragraphs.forEach { assertTrue(e.contains(it)) }
        assertTrue(e.contains(Reader.MAIN_TITLE) && e.contains("Made-up title"))
        assertFalse(e.contains("snd_") || e.contains("ast_") || e.contains("sent:"))
        assertEquals("Hobbies story\n", Reader.export(Reader.book(StoryRules.view(StoryState()), { null }, emptySet())))
    }

    @Test fun paragraphsSplitOnBlankLinesAndJoinSoftBreaks() {
        assertEquals(listOf("a b", "c"), Reader.paragraphs("a\nb\n\n \n\nc\n"))
        assertEquals(emptyList<String>(), Reader.paragraphs("  \n "))
    }

    @Test fun theOnTheWayLineCountsOnlyOwedChapters() {
        assertNull(Reader.onTheWayLine(0))
        assertEquals("1 more page or chapter on its way", Reader.onTheWayLine(1))
        assertEquals("3 more pages or chapters on their way", Reader.onTheWayLine(3))
    }

    @Test fun aRevisedChapterShowsItsNewTextAndSaysSo() {
        val s = StoryRules.revise(world, ReaderWorld.M2, "A gentler morning.", emptyList(), "typo", ownerOk = true, now = now)
        val b = Reader.book(StoryRules.view(s), ::titles, emptySet())
        val ch = b.chapter(ReaderWorld.M2)!!
        assertTrue(ch.revised)
        assertEquals(listOf("A gentler morning."), ch.paragraphs)
    }

    @Test fun readingMarksStayOnThisPhone() {
        // D253: their own preferences file; Android's backup rules include no shared preferences, and no backup or
        // sync code names the file.
        for (x in listOf("src/main/res/xml/backup_rules.xml", "src/main/res/xml/data_extraction_rules.xml")) {
            val t = File(x).readText()
            assertFalse(x, t.contains("sharedpref"))
        }
        val code = File("src/main/java/com/hobbies/tracker").walk().filter { it.isFile && it.extension == "kt" }
            .filter { f -> listOf("backup", "sync", "cloud").any { f.path.contains("/$it/") } || f.name.contains("PortableSettings") }
            .toList()
        assertTrue(code.isNotEmpty())
        code.forEach { assertFalse(it.path, it.readText().contains(ReaderMarks.FILE)) }
    }

    @Test fun theStoryPageExistsInBothApps() {
        assertEquals("story", SettingsRoutes.pageKey("story", isTest = false, workshopOn = false))
        assertEquals("story", SettingsRoutes.pageKey("story", isTest = true, workshopOn = false))
        assertTrue(SettingsRoutes.allowedRoute("settings/story", isTest = false, workshopOn = false))
    }

    @Test fun theMadeUpWorldPassesTheRealRules() {
        assertNull(StoryRules.problem(world))
        assertNotNull(world.node(ReaderWorld.M3))
        assertEquals(StoryRules.PREPARED, world.node(ReaderWorld.M3)!!.state)
    }
}
