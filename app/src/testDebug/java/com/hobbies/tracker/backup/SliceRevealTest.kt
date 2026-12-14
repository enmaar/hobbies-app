package com.hobbies.tracker.backup

import com.hobbies.tracker.pictures.AssetVersion
import com.hobbies.tracker.pictures.DownloadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P4-17a (D164, C06): the slice's generic reveal rule (Hobbies Test only). */
class SliceRevealTest {
    private fun v(id: String, refs: Set<String>, state: DownloadState = DownloadState.READY, revealed: Boolean = false, source: String = "gen:" + "a".repeat(64), at: Long = 1) =
        AssetVersion(id, 1, "card", "a".repeat(64), 10, "image/png", 64, 64, source, createdAt = at, revealed = revealed, state = state, refs = refs)

    @Test fun only_a_verified_generated_unrevealed_picture_of_an_earned_reward_waits() {
        val claimed = setOf("drop:7:1")
        assertTrue(SliceReveal.waiting(v("x", setOf("drop:7:1", "job_1")), claimed))
        assertFalse("not earned in this save (a restore took the reward back)", SliceReveal.waiting(v("x", setOf("drop:8:1")), claimed))
        assertFalse("already revealed", SliceReveal.waiting(v("x", setOf("drop:7:1"), revealed = true), claimed))
        assertFalse("not verified yet", SliceReveal.waiting(v("x", setOf("drop:7:1"), state = DownloadState.QUEUED), claimed))
        assertFalse("not a generated picture", SliceReveal.waiting(v("x", setOf("drop:7:1"), source = "lab:abc"), claimed))
    }

    @Test fun pending_is_in_creation_order_and_leaves_the_rows_as_they_are() {
        val claimed = setOf("drop:1:1", "drop:2:1")
        val rows = listOf(v("b", setOf("drop:2:1"), at = 5), v("a", setOf("drop:1:1"), at = 3), v("c", setOf("drop:9:1"), at = 1))
        val before = rows.toList()
        assertEquals(listOf("a", "b"), SliceReveal.pending(rows, claimed).map { it.assetId })
        // Only a filter: no row is marked revealed or changed by asking what waits.
        assertEquals(before, rows)
        assertTrue(rows.none { it.revealed })
    }
}
