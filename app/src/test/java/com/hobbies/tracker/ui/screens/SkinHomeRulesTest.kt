package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressView
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UiPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 8 P1 (D820): the skins' Home rules (fixed places, focus, short names, stage height, dock words). */
class SkinHomeRulesTest {
    @Test fun placesFollowYourOrderAndLeaveHiddenOnesOut() {
        val ui = UiPrefs(momentOrder = listOf("BEDTIME", "QUICK", "CAR", "DECK", "BIG_SCREEN", "KOBO"), hidden = listOf("DECK"))
        val p = SkinHomeRules.places(ui)
        assertTrue(Moment.DECK !in p)
        assertEquals(listOf(Moment.BEDTIME, Moment.QUICK, Moment.CAR), p.take(3))
    }

    @Test fun placesNeverMoveWhenTheFocusChanges() {
        // The places come only from the settings: the focus is not an input, so nothing is swapped or promoted.
        val ui = UiPrefs()
        val before = SkinHomeRules.places(ui)
        val f = SkinHomeRules.focus(before, Moment.BEDTIME.name, before.first())
        assertEquals(Moment.BEDTIME, f)
        assertEquals(before, SkinHomeRules.places(ui))
    }

    @Test fun focusIsThePickWhileShownElseTheTopPickElseTheFirstPlace() {
        val places = listOf(Moment.CAR, Moment.QUICK, Moment.BEDTIME)
        assertEquals(Moment.QUICK, SkinHomeRules.focus(places, "QUICK", Moment.CAR))
        assertEquals(Moment.BEDTIME, SkinHomeRules.focus(places, "DECK", Moment.BEDTIME)) // picked one hidden meanwhile
        assertEquals(Moment.CAR, SkinHomeRules.focus(places, null, Moment.DECK)) // top pick not shown
        assertNull(SkinHomeRules.focus(emptyList(), null, null))
    }

    @Test fun everyMomentHasAShortNameAndAFullSpokenName() {
        Moment.entries.forEach { m ->
            val s = SkinHomeRules.short(m)
            assertTrue("$m short", s.isNotBlank() && s.length <= 8)
            assertTrue(SkinHomeRules.spoken(m, null).startsWith(m.label + ", "))
        }
        assertEquals("TV", SkinHomeRules.short(Moment.BIG_SCREEN)) // Revision 1 item 03: the skyline is Big screen
        assertEquals("Quick moments, Title", SkinHomeRules.spoken(Moment.QUICK, "Title"))
    }

    @Test fun stageKeepsTheLowerBlockAndDockOnTheFirstView() {
        // S26 Ultra at default text: ~917 dp tall with the status bar; dock + tabs ~170 dp.
        val h = SkinHomeRules.stageHeight(917f, 170f, lower = 200f, share = 0.58f, big = false)
        assertEquals(917f * 0.58f, h, 0.5f)
        assertTrue(h + 200f + 170f <= 917f)
        // A short phone gives the stage less, never under 300 dp.
        assertEquals(300f, SkinHomeRules.stageHeight(640f, 170f, lower = 200f, share = 0.58f, big = false), 0.01f)
        // Big text: smaller stage than at default text.
        assertTrue(SkinHomeRules.stageHeight(917f, 170f, 200f, 0.58f, big = true) < h)
    }

    @Test fun dockWordsOnlyForAPlainNextStep() {
        val manga = Item(id = 1, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 709, totalChapters = 0)
        assertEquals("Log chapter 710", SkinHomeRules.logWords(ProgressView.of(manga)))
        val game = Item(id = 2, title = "G", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE)
        assertNull(SkinHomeRules.logWords(ProgressView.of(game)))
    }

    @Test
    fun heroPicturesAreBundledForEverySkinAndKnightLook() {
        // Each skin's Hero backdrop and both still Knights exist as bundled assets (a missing one would quietly fall back).
        val names = com.hobbies.tracker.ui.theme.Skin.values().filter { it != com.hobbies.tracker.ui.theme.Skin.CLASSIC }
            .map { SkinHeroRules.backdrop(it) } + listOf(SkinHeroRules.knight(1), SkinHeroRules.knight(10))
        assertEquals(5, names.toSet().size)
        names.forEach { n -> assertTrue(n, java.io.File("src/main/assets/skins/$n.webp").isFile) }
        assertEquals("hero_knight_t1", SkinHeroRules.knight(9))
        assertEquals("hero_knight_t2", SkinHeroRules.knight(10))
    }

    @Test
    fun theStageLeavesRoomForTheLowerBlock() {
        // S26 Ultra first view (about 891 - 152 dp): a 210 dp lower block leaves the rest to the stage, within its share.
        assertEquals(529f, SkinHomeRules.fitStage(739f, 210f, minH = 280f, maxH = 891f * 0.61f), 0.01f)
        assertEquals(891f * 0.61f, SkinHomeRules.fitStage(739f, 100f, minH = 280f, maxH = 891f * 0.61f), 0.01f)
        assertEquals(280f, SkinHomeRules.fitStage(500f, 400f, minH = 280f, maxH = 891f * 0.61f), 0.01f)
    }
}
