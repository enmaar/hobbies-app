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

    @Test fun stoppingAsksOnlyAfterFourQuietHours() {
        // A normal 3.5-hour session isn't questioned: the quiet note (3 h) must have gone unanswered for an hour.
        assertFalse(TimerNudge.askAtStop(start, null, start + 210 * min))
        assertFalse(TimerNudge.askAtStop(start, null, start + 240 * min))
        assertTrue(TimerNudge.askAtStop(start, null, start + 241 * min))
        // "Still playing" at 3 h 10: a stop at 6 h 20 is fine, at 7 h 20 it asks again.
        assertFalse(TimerNudge.askAtStop(start, start + 190 * min, start + 380 * min))
        assertTrue(TimerNudge.askAtStop(start, start + 190 * min, start + 440 * min))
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
        assertEquals(120, TimerNudge.about(start, null, 130, emptyList(), MediaType.GAME)) // exactly 10 min shorter
    }

    @Test fun theQuietNoteUsesTheRightVerb() {
        assertEquals("playing", TimerNudge.verb(MediaType.GAME))
        assertEquals("reading", TimerNudge.verb(MediaType.EBOOK))
        assertEquals("watching", TimerNudge.verb(MediaType.ANIME))
        assertEquals("listening to", TimerNudge.verb(MediaType.AUDIOBOOK))
    }

    @Test fun aboutIsRounded() {
        assertEquals(120, TimerNudge.about(start, null, 580, listOf(117), MediaType.GAME))
        assertEquals(25, TimerNudge.about(start, null, 580, listOf(23), MediaType.GAME))
    }
}
