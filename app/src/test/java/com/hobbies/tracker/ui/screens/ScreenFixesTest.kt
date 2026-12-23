package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.Catch
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.ui.ScrollCardLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Screen fixes before launch (owner card 2026-12-23 "Fix the top 5", D890-D894): the pure rules of the five screens. */
class ScreenFixesTest {
    private val manga = Item(id = 7, title = "Test Manga", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 731, totalChapters = 1500)
    private val game = Item(id = 8, title = "Test Game", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE)
    private val show = Item(id = 9, title = "Test Show", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 2, episode = 3)

    // Fix 2: title page.
    @Test fun stopWordFitsTheKindOfTitle() {
        assertEquals("Stop playing", stopWord(MediaType.GAME))
        assertEquals("Stop reading", stopWord(MediaType.MANGA))
        assertEquals("Stop reading", stopWord(MediaType.EBOOK))
        assertEquals("Stop listening", stopWord(MediaType.AUDIOBOOK))
        assertEquals("Stop watching", stopWord(MediaType.ANIME))
        assertEquals("Stop watching", stopWord(MediaType.SERIES))
    }

    @Test fun linkLabelNamesOnlyThisKindsApps() {
        assertEquals("Link to AniList (Mihon)", linkLabel(manga))
        assertEquals("Link to Steam or PlayStation", linkLabel(game))
        assertEquals("Link to Trakt (Nuvio)", linkLabel(show))
        assertEquals("Linked to Steam · change", linkLabel(game.copy(linkSource = "steam")))
    }

    @Test fun titlePageSubtitleAndBottomBar() {
        assertEquals("Manga · Quick moments · current pick", MythicDetailRules.subtitle(manga).replace(Moment.QUICK.label, "Quick moments"))
        assertEquals("finished", MythicDetailRules.statusWords(manga.copy(status = Status.FINISHED)))
        assertEquals("someday", MythicDetailRules.statusWords(manga.copy(status = Status.ON_HOLD, shelf = com.hobbies.tracker.data.Shelf.SOMEDAY)))
        assertTrue(MythicDetailRules.plusShown(manga))
        assertFalse(MythicDetailRules.plusShown(manga.copy(status = Status.FINISHED)))
        assertFalse(MythicDetailRules.plusShown(manga.copy(status = Status.ON_HOLD, shelf = com.hobbies.tracker.data.Shelf.SOMEDAY)))
        // A timer that already runs for a set-aside title can still be stopped (B18 closeout F04).
        assertTrue(MythicDetailRules.timerShown(manga.copy(status = Status.ON_HOLD, shelf = com.hobbies.tracker.data.Shelf.SOMEDAY), running = true))
        assertFalse(MythicDetailRules.timerShown(manga.copy(status = Status.FINISHED), running = false))
    }

    // Fix 3: scroll pop-up and Shorts blocker.
    @Test fun popUpButtonSaysTheRealNextStep() {
        assertEquals("Read chapter 732", ScrollCardLook.nextLabel(manga, Moment.QUICK))
        assertEquals("Watch S2 E4", ScrollCardLook.nextLabel(show, Moment.BEDTIME))
        assertEquals("Grab your Steam Deck", ScrollCardLook.nextLabel(game, Moment.DECK))
        assertEquals("Grab your Kobo", ScrollCardLook.nextLabel(manga.copy(type = MediaType.EBOOK, moment = Moment.KOBO), Moment.KOBO))
        assertEquals("Listen to chapter 1", ScrollCardLook.nextLabel(manga.copy(type = MediaType.AUDIOBOOK, chapter = 0, moment = Moment.CAR), Moment.CAR))
    }

    @Test fun weekLineCountsTheLastSevenDaysOnly() {
        val now = 100L * 86_400_000L
        fun c(id: String, daysAgo: Double, answer: String?) = Catch(id, now - (daysAgo * 86_400_000L).toLong(), "UTC", "app", "open", "MANGA", answer = answer)
        val recs = listOf(c("a", 1.0, "HOBBY"), c("b", 2.0, "SNOOZE"), c("c", 3.0, "OTHER"), c("d", 6.5, null), c("e", 8.0, "HOBBY"), c("now", 0.0, null))
        assertEquals("This week you chose a hobby 2 of 4 times", ScrollCardLook.weekLine(recs, now, except = "now"))
        assertEquals("This week you chose a hobby 1 of 1 time", ScrollCardLook.weekLine(listOf(c("x", 0.5, "PHONE_DOWN")), now, null))
        assertNull(ScrollCardLook.weekLine(listOf(c("now", 0.0, null)), now, "now"))
        assertNull(ScrollCardLook.weekLine(emptyList(), now, null))
    }

    // Fix 4: What now.
    @Test fun whatNowHeadlineAndSmallButtons() {
        assertEquals("Read Test Manga", MythicWhatNowRules.headline(manga))
        assertEquals("Play Test Game", MythicWhatNowRules.headline(game))
        assertEquals("Watch Test Show", MythicWhatNowRules.headline(show))
        assertEquals("⏱ Any time", MythicWhatNowRules.timeLabel(null))
        assertEquals("Any mood", MythicWhatNowRules.moodLabel(null))
        assertEquals("Any moment", MythicWhatNowRules.momentLabel(null))
        assertEquals("⏱ 15 min", MythicWhatNowRules.timeLabel(com.hobbies.tracker.data.WhatNow.Time.M15))
    }

    // Fix 5: Hero tools.
    @Test fun heroToolsHaveFourTabsAndAQuietDetailsPage() {
        assertEquals(listOf(HeroSection.QUESTS, HeroSection.BOSSES, HeroSection.SKILLS, HeroSection.SHOP), MythicHeroToolsRules.TABS)
        assertFalse(MythicHeroToolsRules.tabbed(HeroSection.WARDROBE))
        assertFalse(MythicHeroToolsRules.tabbed(HeroSection.STICKERS))
        assertFalse(MythicHeroToolsRules.tabbed(HeroSection.COMPANIONS))
        assertEquals("Hero details", MythicHeroToolsRules.title(HeroSection.OVERVIEW, details = true))
        assertEquals("Card book", MythicHeroToolsRules.title(HeroSection.STICKERS, details = false))
        assertEquals("Quests", MythicHeroToolsRules.title(HeroSection.QUESTS, details = false))
        assertTrue(MythicRoutes.DETAILS in MythicRoutes.HERO)
        assertEquals("hero", MythicRoutes.tabOf(MythicRoutes.DETAILS))
    }

    // Small fix: Library's Add follows the title added last (never always In the car).
    @Test fun libraryAddStartsOnTheLastAddedMoment() {
        assertEquals(Moment.QUICK, MythicLibraryRules.addMoment(emptyList()))
        assertEquals(Moment.BEDTIME, MythicLibraryRules.addMoment(listOf(manga, game, show)))
        assertEquals(Moment.DECK, MythicLibraryRules.addMoment(listOf(game.copy(id = 20), show)))
    }
}
