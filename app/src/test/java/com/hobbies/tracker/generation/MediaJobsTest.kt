package com.hobbies.tracker.generation

import com.hobbies.tracker.rpg.MediaCard
import com.hobbies.tracker.rpg.MediaCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Media cards C1 (D655): picture keys, the refusal rule and which picture a card shows. Made-up names only. */
class MediaJobsTest {
    private var n = 0
    private fun job(item: Long, ord: Int, round: Int, state: GenState, h: String = "h1", attempt: Int = 1, asset: Boolean = state == GenState.READY) = GenJob(
        "job_" + "%032x".format(++n), MediaJobs.CATEGORY, MediaJobs.target(item, ord, round), 1, MediaCards.earnId(item, ord), h, 1, 1, "std", 1,
        GenPrivacy.ORDINARY, MediaJobs.MOCK_ROUTE, 5, attempt, state, 1L, 1L,
        asset = if (asset) GenAsset("a".repeat(64), 10, "image/png", 64, 64, "gen:x", "mock-provider", "mock-image-1", 1) else null,
    )

    @Test fun request_isValidAndStable() {
        val r = MediaJobs.request(12, 3, 1)!!
        assertNull(GenRules.problem(r))
        assertEquals("media-card.12.3.r1", r.targetAsset)
        assertEquals(MediaCards.earnId(12, 3), r.entitlementRef)
        assertEquals("mock-card", r.route)
        assertEquals(r, MediaJobs.request(12, 3, 1))
        assertNull(MediaJobs.request(0, 3, 1)); assertNull(MediaJobs.request(12, 31, 1)); assertNull(MediaJobs.request(12, 3, 3))
        assertEquals(Triple(12L, 3, 2), MediaJobs.parse(MediaJobs.target(12, 3, 2)))
        for (bad in listOf("media-card.12.3.r3", "media-card.0.3.r1", "media-card.12.31.r1", "media-card.12.03.r1", "x.media-card.12.3.r1", "media-card.12.3"))
            assertNull(bad, MediaJobs.parse(bad))
    }

    @Test fun next_refusedGetsOneGentleRound_thenTheFrame() {
        assertEquals(MediaJobs.Next.DONE, MediaJobs.next(GenState.READY, 1))
        assertEquals(MediaJobs.Next.RETRY_GENTLE, MediaJobs.next(GenState.PERMANENT_FAILURE, 1))
        assertEquals(MediaJobs.Next.FRAME, MediaJobs.next(GenState.PERMANENT_FAILURE, 2))
        assertEquals("an owner's cancel is respected", MediaJobs.Next.FRAME, MediaJobs.next(GenState.CANCELLED_UNRELEASED, 1))
        assertEquals("still running", MediaJobs.Next.DONE, MediaJobs.next(GenState.RETRYABLE_FAILURE, 1))
        assertEquals(MediaJobs.Next.DONE, MediaJobs.next(GenState.PLANNED, 1))
    }

    @Test fun due_oneJobPerRound_onlyInThisHistory() {
        assertEquals(1, MediaJobs.due(emptyList(), 5, 1, "h1"))
        assertNull("no save history: nothing", MediaJobs.due(emptyList(), 5, 1, null))
        assertEquals("another history's job doesn't count", 1, MediaJobs.due(listOf(job(5, 1, 1, GenState.READY, h = "h0")), 5, 1, "h1"))
        assertNull(MediaJobs.due(listOf(job(5, 1, 1, GenState.PLANNED)), 5, 1, "h1"))
        assertNull(MediaJobs.due(listOf(job(5, 1, 1, GenState.READY)), 5, 1, "h1"))
        val refused = job(5, 1, 1, GenState.PERMANENT_FAILURE)
        assertEquals(2, MediaJobs.due(listOf(refused), 5, 1, "h1"))
        assertNull("round 2 exists", MediaJobs.due(listOf(refused, job(5, 1, 2, GenState.PERMANENT_FAILURE)), 5, 1, "h1"))
        assertNull("cancelled: the frame", MediaJobs.due(listOf(job(5, 1, 1, GenState.CANCELLED_UNRELEASED)), 5, 1, "h1"))
        assertEquals("a stale round 1 (restore round trip) is planned again", 1, MediaJobs.due(listOf(job(5, 1, 1, GenState.STALE_DEPENDENCY)), 5, 1, "h1"))
        assertEquals("a stale round 2 too", 2, MediaJobs.due(listOf(refused, job(5, 1, 2, GenState.STALE_DEPENDENCY)), 5, 1, "h1"))
        assertEquals("another card's job doesn't count", 1, MediaJobs.due(listOf(job(5, 2, 1, GenState.READY), job(6, 1, 1, GenState.READY)), 5, 1, "h1"))
    }

    @Test fun picture_newestReadyRoundOfThisCard() {
        val r1 = job(5, 1, 1, GenState.READY)
        val r2 = job(5, 1, 2, GenState.READY)
        assertEquals(r2, MediaJobs.picture(listOf(r1, r2), 5, 1, "h1"))
        assertEquals(r1, MediaJobs.picture(listOf(r1, job(5, 1, 2, GenState.PERMANENT_FAILURE)), 5, 1, "h1"))
        assertNull(MediaJobs.picture(listOf(r1), 5, 1, "h2"))
        assertNull(MediaJobs.picture(listOf(r1), 5, 2, "h1"))
        assertNull("no asset: no picture", MediaJobs.picture(listOf(job(5, 1, 1, GenState.READY, asset = false)), 5, 1, "h1"))
    }

    @Test fun brief_gentleRoundNamesNoTitleOrCard() {
        val c = MediaCard(4, "Mcc card 4", "EPIC", 20, MediaCards.EARNED)
        val full = MediaJobs.brief("Mcc Saga", "Manga", c, gentle = false)
        assertTrue(full.contains("Mcc card 4") && full.contains("Mcc Saga") && full.contains("Epic") && full.contains("cut-out"))
        val soft = MediaJobs.brief("Mcc Saga", "Manga", c, gentle = true)
        assertFalse(soft.contains("Mcc"))
        assertTrue(soft.contains("Epic") && soft.contains("cut-out"))
    }
}
