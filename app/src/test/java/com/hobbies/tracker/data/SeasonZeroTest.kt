package com.hobbies.tracker.data

import com.hobbies.tracker.rpg.NextReward
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Leftovers pass 3 (D500, DEFERRED P7-05a2): the web and the Claude connector can store season 0 (or less). The phone's
 * display rules used `take(season - 1)`, which throws for a negative count. They now read such a title like season 1.
 */
class SeasonZeroTest {
    private fun show(season: Int, episode: Int) = Item(
        id = 1, title = "S", type = MediaType.SERIES, moment = Moment.BEDTIME, season = season, episode = episode, seasonEpisodes = "8,8,8",
    )

    @Test fun progressFractionReadsSeasonZeroLikeSeasonOne() {
        assertEquals(Progress.fraction(show(1, 4)), Progress.fraction(show(0, 4)))
        assertEquals(Progress.fraction(show(1, 4)), Progress.fraction(show(-3, 4)))
        assertEquals(4f / 24f, Progress.fraction(show(0, 4))!!, 1e-6f)
    }

    @Test fun almostDoneDoesNotThrowOnSeasonZero() {
        assertNull(WhatNow.almostDone(show(0, 4)))
        assertEquals("Only 2 episodes left", WhatNow.almostDone(show(1, 22)))
        assertEquals(WhatNow.almostDone(show(1, 22)), WhatNow.almostDone(show(0, 22)))
    }

    /** Helper only: the bar itself reaches it once `RpgEngine.parts` is clamped too (still open in DEFERRED). */
    @Test fun nextRewardAdvanceDoesNotThrowOnSeasonZero() {
        val moved = NextReward.advance(show(0, 4), "ep:8,8,8", 6)
        assertEquals(2, moved.season)
        assertEquals(2, moved.episode)
    }
}
