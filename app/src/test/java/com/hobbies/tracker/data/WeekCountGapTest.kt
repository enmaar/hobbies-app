package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Test-gap pass (2026-12-16): the "weekId:count" counters behind the scroll catcher's weekly numbers ([WeekCount]). */
class WeekCountGapTest {
    @Test fun `week ids follow ISO weeks across new year`() {
        assertEquals(202651, WeekCount.weekOf(LocalDate.of(2026, 12, 16)))
        assertEquals(202653, WeekCount.weekOf(LocalDate.of(2026, 12, 31)))
        assertEquals(202653, WeekCount.weekOf(LocalDate.of(2027, 1, 3)))  // still last year's week 53
        assertEquals(202701, WeekCount.weekOf(LocalDate.of(2027, 1, 4)))
        assertEquals(202601, WeekCount.weekOf(LocalDate.of(2025, 12, 29))) // already next year's week 1
    }

    @Test fun `parse reads only well-formed counters`() {
        assertEquals(202651 to 4, WeekCount.parse("202651:4"))
        // A negative count parses as written (the app only ever stores counts it adds up from 0); pinned, no effect today.
        assertEquals(202651 to -1, WeekCount.parse("202651:-1"))
        listOf(null, "", "202651", "202651:", ":4", "a:4", "202651:x", "1:2:3", "202651 :4").forEach { assertNull(it, WeekCount.parse(it)) }
    }

    @Test fun `caught in a week comes from either stored counter, else zero`() {
        val s = Settings(caughtWeek = "202651:3", caughtPrevWeek = "202650:7")
        assertEquals(3, WeekCount.caughtIn(202651, s))
        assertEquals(7, WeekCount.caughtIn(202650, s))
        assertEquals(0, WeekCount.caughtIn(202649, s))
        assertEquals(0, WeekCount.caughtIn(202651, Settings(caughtWeek = "broken", caughtPrevWeek = "")))
        // When both counters claim the same week, the current one wins.
        assertEquals(2, WeekCount.caughtIn(202651, Settings(caughtWeek = "202651:2", caughtPrevWeek = "202651:9")))
    }
}
