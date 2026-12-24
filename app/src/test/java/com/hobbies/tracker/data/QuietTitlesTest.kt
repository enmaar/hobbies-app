package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Fresh-eyes idea 8 (D980-D983): "Still into it?" on a fixed clock (UTC). */
class QuietTitlesTest {
    private val zone = ZoneOffset.UTC
    private val day = 86_400_000L
    private val now = LocalDateTime.of(2026, 12, 24, 12, 0).toInstant(zone).toEpochMilli()

    private fun manga(id: Long, lastAt: Long?, started: Long? = lastAt, status: Status = Status.ACTIVE, shelf: String? = null, order: Int = 0) =
        Item(id, "Manga $id", MediaType.MANGA, Moment.QUICK, status, queueOrder = order, startedAt = started, lastActivityAt = lastAt, shelf = shelf, addedAt = 0)
    private fun game(id: Long, lastAt: Long?) = Item(id, "Game $id", MediaType.GAME, Moment.DECK, Status.ACTIVE, startedAt = lastAt, lastActivityAt = lastAt, addedAt = 0)

    private fun check(m: QuietTitles.Memory, items: List<Item>, off: Set<Moment> = emptySet(), at: Long = now) = QuietTitles.check(m, items, off, at, zone)

    @Test fun firstRunAsksAboutALongQuietPickAtOnce() {
        val (_, ask) = check(QuietTitles.Memory(), listOf(manga(1, now - 20 * day)))
        assertNotNull(ask); assertEquals(1L, ask!!.item.id); assertEquals(20, ask.days)
    }

    @Test fun recentProgressOrShortQuietNeverAsks() {
        assertNull(check(QuietTitles.Memory(), listOf(manga(1, now - 13 * day))).second)
        assertNull(check(QuietTitles.Memory(), listOf(manga(1, now - day))).second)
    }

    @Test fun gamesAndTheCarWaitLonger() {
        assertNull(check(QuietTitles.Memory(), listOf(game(1, now - 20 * day))).second)
        assertNotNull(check(QuietTitles.Memory(), listOf(game(1, now - 21 * day))).second)
        assertEquals(21, QuietTitles.quietDays(Moment.CAR)); assertEquals(14, QuietTitles.quietDays(Moment.BEDTIME))
    }

    @Test fun aPickFirstSeenLaterStartsItsClockThen() {
        // Not the first run: a title resumed from Someday with old progress gets a fresh clock.
        val m0 = check(QuietTitles.Memory(), emptyList()).first
        val (m1, ask) = check(m0, listOf(manga(1, now - 60 * day)))
        assertNull(ask); assertEquals(now, m1.seen[1L])
        assertNull(check(m1, listOf(manga(1, now - 60 * day)), at = now + 13 * day).second)
        assertNotNull(check(m1, listOf(manga(1, now - 60 * day)), at = now + 14 * day).second)
    }

    @Test fun neverPickedNeverStartedUsesNowOnTheFirstRun() {
        val (m, ask) = check(QuietTitles.Memory(), listOf(manga(1, null, null)))
        assertNull(ask); assertEquals(now, m.seen[1L])
    }

    @Test fun askedOncePerQuietStretchAndAtMostOnceADay() {
        val items = listOf(manga(1, now - 30 * day), manga(2, now - 20 * day))
        val (m, ask) = check(QuietTitles.Memory(), items)
        assertEquals(1L, ask!!.item.id) // the quietest first
        val m2 = QuietTitles.asked(m, ask, now, zone)
        assertNull(check(m2, items).second) // same day: nothing more
        val tomorrow = check(m2, items, at = now + day).second
        assertEquals(2L, tomorrow!!.item.id) // the next day: the other one, never title 1 again
        val m3 = QuietTitles.asked(check(m2, items, at = now + day).first, tomorrow, now + day, zone)
        assertNull(check(m3, items, at = now + 2 * day).second)
        // New progress on title 1, then a new quiet stretch: asked again.
        val later = listOf(manga(1, now + 3 * day), manga(2, now - 20 * day))
        assertNull(check(m3, later, at = now + 10 * day).second)
        assertEquals(1L, check(m3, later, at = now + 17 * day).second!!.item.id)
    }

    @Test fun setAsideSwitchedOffAndNonPicksAreLeftAlone() {
        val old = now - 40 * day
        assertNull(check(QuietTitles.Memory(), listOf(manga(1, old, status = Status.UP_NEXT))).second)
        assertNull(check(QuietTitles.Memory(), listOf(manga(1, old, status = Status.ON_HOLD, shelf = Shelf.SOMEDAY))).second)
        assertNull(check(QuietTitles.Memory(), listOf(manga(1, old, status = Status.FINISHED))).second)
        val kobo = Item(9, "Book", MediaType.EBOOK, Moment.KOBO, Status.ACTIVE, startedAt = old, lastActivityAt = old, addedAt = 0)
        assertNull(check(QuietTitles.Memory(), listOf(kobo), off = setOf(Moment.KOBO)).second)
    }

    @Test fun aTitleThatLeftThePickIsForgottenAndStartsFreshWhenItComesBack() {
        val (m, ask) = check(QuietTitles.Memory(), listOf(manga(1, now - 30 * day)))
        val m1 = QuietTitles.asked(m, ask!!, now, zone)
        val m2 = check(m1, listOf(manga(1, now - 30 * day, status = Status.ON_HOLD, shelf = Shelf.SOMEDAY)), at = now + day).first
        assertTrue(m2.seen.isEmpty() && m2.asked.isEmpty())
        val (m3, back) = check(m2, listOf(manga(1, now - 30 * day)), at = now + 2 * day)
        assertNull(back); assertEquals(now + 2 * day, m3.seen[1L])
    }

    @Test fun swapPutsTheOldPickAtTheEndOfUpNextWithItsProgress() {
        val old = manga(1, now - 30 * day).copy(chapter = 42)
        val a = manga(2, null, null, status = Status.UP_NEXT, order = 3)
        val b = manga(3, null, null, status = Status.UP_NEXT, order = 7)
        val ch = QuietTitles.swap(listOf(old, a, b), 1, 2, now).associateBy { it.id }
        assertEquals(Status.ACTIVE, ch.getValue(2).status); assertEquals(now, ch.getValue(2).startedAt)
        assertEquals(Status.UP_NEXT, ch.getValue(1).status); assertEquals(8, ch.getValue(1).queueOrder); assertEquals(42, ch.getValue(1).chapter)
        assertEquals(old.lastActivityAt, ch.getValue(1).lastActivityAt)
        assertEquals(2, ch.size)
    }

    @Test fun swapDoesNothingWhenTheTitlesMovedMeanwhile() {
        val old = manga(1, now - 30 * day)
        val a = manga(2, null, null, status = Status.UP_NEXT)
        assertTrue(QuietTitles.swap(listOf(old.copy(status = Status.UP_NEXT), a), 1, 2, now).isEmpty())
        assertTrue(QuietTitles.swap(listOf(old, a.copy(status = Status.ACTIVE)), 1, 2, now).isEmpty())
        assertTrue(QuietTitles.swap(listOf(old, a.copy(moment = Moment.KOBO)), 1, 2, now).isEmpty())
        assertTrue(QuietTitles.swap(listOf(old), 1, 2, now).isEmpty())
    }

    @Test fun memoryRoundTripsAsJson() {
        val m = QuietTitles.Memory(1, mapOf(1L to 5L), mapOf(1L to 4L), 20000)
        val j = kotlinx.serialization.json.Json
        assertEquals(m, j.decodeFromString(QuietTitles.Memory.serializer(), j.encodeToString(QuietTitles.Memory.serializer(), m)))
    }

    @Test fun aLoggedSessionCountsEvenWithoutNewUnits() {
        // Review B1: the car audiobook logs minutes every drive while the chapter stays the same.
        val book = Item(7, "Audiobook", MediaType.AUDIOBOOK, Moment.CAR, Status.ACTIVE, startedAt = now - 60 * day, lastActivityAt = now - 60 * day, addedAt = 0)
        val logs = listOf(LogEntry(0, 7, Moment.CAR, MediaType.AUDIOBOOK, now - 2 * day, 35, 0.0, "TIMER"),
            LogEntry(0, 7, Moment.CAR, MediaType.AUDIOBOOK, now - 1 * day, 0, 0.0, "FINISH"))
        val last = QuietTitles.lastLogs(logs)
        assertEquals(now - 2 * day, last[7L])
        assertNull(QuietTitles.check(QuietTitles.Memory(), listOf(book), emptySet(), now, zone, lastLog = last).second)
        assertNotNull(QuietTitles.check(QuietTitles.Memory(), listOf(book), emptySet(), now, zone).second)
    }

    @Test fun neverAboutATitleWhoseTimerRuns() {
        val g = game(4, now - 40 * day)
        assertNull(QuietTitles.check(QuietTitles.Memory(), listOf(g), emptySet(), now, zone, timerItemId = 4).second)
    }

    @Test fun calmTimesOnly() {
        assertTrue(QuietTitles.canAsk(onHome = true, quietHours = false, driving = false, otherPrompt = false, recap = false))
        assertFalse(QuietTitles.canAsk(false, false, false, false, false))
        assertFalse(QuietTitles.canAsk(true, true, false, false, false))
        assertFalse(QuietTitles.canAsk(true, false, true, false, false))
        assertFalse(QuietTitles.canAsk(true, false, false, true, false))
        assertFalse(QuietTitles.canAsk(true, false, false, false, true))
    }

    @Test fun swapRefusesWhenTheNamedTitleIsNoLongerFirst() {
        val old = manga(1, now - 30 * day)
        val a = manga(2, null, null, status = Status.UP_NEXT, order = 3)
        val b = manga(3, null, null, status = Status.UP_NEXT, order = 1)
        assertTrue(QuietTitles.swap(listOf(old, a, b), 1, 2, now).isEmpty())
    }

    @Test fun swapLeavesOnePickWhenAnOlderClientLeftTwo() {
        val old = manga(1, now - 30 * day)
        val other = manga(4, now - day)
        val a = manga(2, null, null, status = Status.UP_NEXT, order = 3)
        val b = manga(3, null, null, status = Status.UP_NEXT, order = 5)
        val ch = QuietTitles.swap(listOf(old, other, a, b), 1, 2, now).associateBy { it.id }
        assertEquals(Status.UP_NEXT, ch.getValue(4).status); assertEquals(4, ch.getValue(4).queueOrder)
        assertEquals(6, ch.getValue(1).queueOrder); assertEquals(Status.ACTIVE, ch.getValue(2).status)
    }
}
