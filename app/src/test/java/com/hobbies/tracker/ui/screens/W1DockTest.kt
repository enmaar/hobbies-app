package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.MediaType
import org.junit.Assert.assertEquals
import org.junit.Test

/** Phase 8 Wave 1 Batch 1 (D786): the dock's short +1 labels stay readable for every kind of title. */
class W1DockTest {
    @Test fun shortLabels() {
        assertEquals("+1 ch", dockPlus(MediaType.MANGA.plusLabel))
        assertEquals("+1 ch", dockPlus(MediaType.AUDIOBOOK.plusLabel))
        assertEquals("+1 ep", dockPlus(MediaType.SERIES.plusLabel))
        assertEquals("+1 ep", dockPlus(MediaType.ANIME.plusLabel))
        assertEquals("+1 h", dockPlus(MediaType.GAME.plusLabel))
        assertEquals("+5%", dockPlus(MediaType.EBOOK.plusLabel))
    }

    @Test fun spokenLabelKeepsTheFullStep() {
        assertEquals("Add 1 chapter to Paper Fists", plusSpoken(MediaType.MANGA.plusLabel, "Paper Fists"))
    }
}
