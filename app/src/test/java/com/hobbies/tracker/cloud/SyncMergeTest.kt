package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncMergeTest {
    private fun item(id: Long, chapter: Int, last: Long?) = Item(id = id, title = "T$id", type = MediaType.MANGA, moment = Moment.QUICK, chapter = chapter, lastActivityAt = last)
    private fun log(id: Long, itemId: Long, minutes: Int = 6) = LogEntry(id = id, itemId = itemId, moment = Moment.QUICK, type = MediaType.MANGA, at = id, minutes = minutes, units = 1.0, kind = "PLUS")

    @Test fun phoneOnlyChangesAreKept() {
        // Signed out, read two chapters offline, signed back in.
        val r = SyncMerge.merge(
            localItems = listOf(item(1, 733, 2_000)),
            localLogs = listOf(log(10, 1), log(11, 1), log(12, 1)),
            remoteItems = listOf(item(1, 731, 1_000)),
            remoteLogs = listOf(log(10, 1)),
        )
        assertEquals(733, r.items.single().chapter)
        assertEquals(setOf(10L, 11L, 12L), r.logs.map { it.id }.toSet())
    }

    @Test fun newerOnlineChangeWins() {
        val r = SyncMerge.merge(listOf(item(1, 731, 1_000)), emptyList(), listOf(item(1, 740, 5_000)), emptyList())
        assertEquals(740, r.items.single().chapter)
    }

    @Test fun titlesFromBothSidesAreKept() {
        val r = SyncMerge.merge(listOf(item(1, 1, 1)), listOf(log(10, 1)), listOf(item(2, 5, 1)), listOf(log(20, 2)))
        assertEquals(setOf(1L, 2L), r.items.map { it.id }.toSet())
        assertEquals(setOf(10L, 20L), r.logs.map { it.id }.toSet())
    }

    @Test fun emptyPhoneTakesTheProfile() {
        val remote = listOf(item(1, 731, 1_000), item(2, 3, 900))
        val r = SyncMerge.merge(emptyList(), emptyList(), remote, listOf(log(10, 1)))
        assertEquals(remote, r.items)
        assertEquals(1, r.logs.size)
    }

    @Test fun tieGoesToThePhone() {
        val r = SyncMerge.merge(listOf(item(1, 735, null)), emptyList(), listOf(item(1, 731, null)), emptyList())
        assertEquals(735, r.items.single().chapter)
    }
}
