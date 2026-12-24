package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fresh-eyes idea 5 (D984-D987): the forgotten timer's quiet check and "about X" offer. */
class TimerNudgeTest {
    private val min = 60_000L
    private val start = 1_800_000_000_000L

    @Test fun theQuietCheckIsDueThreeHoursAfterTheStartOrTheLastStillPlaying() {
        assertEquals(start + 180 * min, TimerNudge.dueAt(start, null))
        assertEquals(start + 400 * min, TimerNudge.dueAt(start, start + 220 * min))
        assertEquals(start + 180 * min, TimerNudge.dueAt(start, start - 5 * min)) // an older timer's tap never counts
    }

    @Test fun stoppingAsksOnlyAfterThreeQuietHours() {
        assertFalse(TimerNudge.askAtStop(start, null, start + 180 * min))
        assertTrue(TimerNudge.askAtStop(start, null, start + 181 * min))
        // "Still playing" at 3 h 10: a stop at 5 h is fine, at 6 h 20 it asks again.
        assertFalse(TimerNudge.askAtStop(start, start + 190 * min, start + 300 * min))
        assertTrue(TimerNudge.askAtStop(start, start + 190 * min, start + 380 * min))
    }

    @Test fun aboutIsTheLastStillPlayingTap() {
        assertEquals(190, TimerNudge.about(start, start + 192 * min, 580, emptyList(), MediaType.GAME))
        assertEquals(45, TimerNudge.about(start, start + 44 * min, 580, emptyList(), MediaType.GAME))
    }

    @Test fun withoutATapAboutIsTheUsualSession() {
        // Median of the recent sessions between 10 min and 6 h (a 9-hour forgotten one and a 3-minute one are left out).
        assertEquals(110, TimerNudge.about(start, null, 580, listOf(90, 3, 540, 110, 130), MediaType.GAME))
        // No history: games 2 h, others twice their usual step.
        assertEquals(120, TimerNudge.about(start, null, 580, emptyList(), MediaType.GAME))
        assertEquals(40, TimerNudge.about(start, null, 580, emptyList(), MediaType.EBOOK))
    }

    @Test fun aboutIsOfferedOnlyWhenClearlyShorter() {
        assertNull(TimerNudge.about(start, null, 125, emptyList(), MediaType.GAME))
        assertEquals(120, TimerNudge.about(start, null, 200, emptyList(), MediaType.GAME))
    }

    @Test fun aboutIsRounded() {
        assertEquals(120, TimerNudge.about(start, null, 580, listOf(117), MediaType.GAME))
        assertEquals(25, TimerNudge.about(start, null, 580, listOf(23), MediaType.GAME))
    }
}
