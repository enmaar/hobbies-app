package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressView
import com.hobbies.tracker.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Phase 8 Wave 1 B1a: Home says each progress fact once (no "3h played" or "Not started" twice), never a fake amount. */
class W1HomeCaptionTest {
    private fun game(h: Double) = ProgressView.of(Item(id = 2, title = "RPG", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, hoursPlayed = h, percent = 0))
    private fun manga(c: Int, total: Int?) = ProgressView.of(Item(id = 3, title = "M", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = c, totalChapters = total))

    @Test fun unknownCompletionIsSaidOnceWithoutRepeatingPlaytime() {
        assertEquals("Completion unknown", homeCaption(game(3.0)))
    }

    @Test fun notStartedIsNotRepeated() {
        assertNull(homeCaption(manga(0, 100000)))
    }

    @Test fun knownProgressNeedsNoCaption() {
        assertNull(homeCaption(manga(4, 30)))
    }

    @Test fun unknownTotalStillSaysSo() {
        assertEquals("Total chapters unknown", homeCaption(manga(731, null)))
    }
}
