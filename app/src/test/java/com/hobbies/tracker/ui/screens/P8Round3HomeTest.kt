package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressView
import com.hobbies.tracker.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 8 B1a round 3 (F15, F01/F08): the shorter series focus lines and the narrow-timer fold (display only). */
class P8Round3HomeTest {
    private fun show(season: Int, ep: Int, counts: String?) =
        ProgressView.of(Item(id = 1, title = "Show", type = MediaType.SERIES, moment = Moment.BEDTIME, status = Status.ACTIVE, season = season, episode = ep, seasonEpisodes = counts))

    @Test fun seriesFocusSaysPositionNextAndTonightOnce() {
        val v = show(2, 3, "8,8")
        assertEquals("S2 · Episode 3 of 8", homeMain(v.main))
        assertEquals("Next · S2 E4", homeNext(v.next!!))
        assertNull(homeExtra(v))                 // the whole series lives on the title page
        assertNull(homeCaption(v))               // no repeated "This season (S2): 3 of 8 episodes · 38%"
        assertTrue(v.barLabel.startsWith("This season (S2)")) // TalkBack still hears what the bar is
        assertEquals("1 of 2 tonight", homeTonight("Episode 1 of 2 tonight"))
    }

    @Test fun otherLinesAreUnchanged() {
        assertEquals("Episode 3 of 8", homeMain("Episode 3 of 8"))
        assertEquals("Chapter 33 of 100", homeMain("Chapter 33 of 100"))
        assertEquals("Next chapter: 34", homeNext("Next chapter: 34"))
        assertEquals("Next · S3 E1 (new season)", homeNext("Next episode: S3 E1 (new season)"))
        assertEquals("✓ 2 of 2 tonight. Sleep well 🌙", homeTonight("✓ 2 of 2 tonight. Sleep well 🌙"))
        // An unknown season length keeps its honest caption.
        assertEquals("This season (S2): length unknown", homeCaption(show(2, 3, "8")))
    }

    @Test fun singleSeasonAnimeAndUnknownLengthSeriesStayHonest() {
        val anime = ProgressView.of(Item(id = 2, title = "Anime", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.ACTIVE, season = 1, episode = 3, seasonEpisodes = "8"))
        assertEquals(anime.main, homeMain(anime.main))   // no "Season" prefix, nothing shortened
        val unknown = show(2, 3, "8")                      // season 2 length unknown
        assertEquals(homeMain(unknown.main), homeMain(unknown.main).trim())
        assertNull(homeExtra(unknown))                     // "Whole series: …" stays on the title page in every case
        assertFalse(homeMain(unknown.main).contains("%"))
    }

    @Test fun onlyNarrowPhonesFoldTheWindowForATimer() {
        assertTrue(HomeWindow.foldForTimer(360))
        assertTrue(HomeWindow.foldForTimer(320))
        assertFalse(HomeWindow.foldForTimer(411))
    }
}
