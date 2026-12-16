package com.hobbies.tracker.widget

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.UiPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Test-gap pass (2026-12-16): what the home-screen widgets read ([WidgetState], [DayPart]); the widget code had no tests. */
class WidgetStateGapTest {
    private fun state(active: List<Item>, settings: Settings = Settings(), now: LocalDateTime = LocalDateTime.of(2026, 12, 16, 9, 0)) =
        WidgetState(active, Snapshot(active, emptyList()), settings, emptyMap(), emptyMap(), now)

    private val car = Item(id = 1, title = "Audiobook", type = MediaType.AUDIOBOOK, moment = Moment.CAR, status = Status.ACTIVE)
    private val kobo = Item(id = 2, title = "E-book", type = MediaType.EBOOK, moment = Moment.KOBO, status = Status.ACTIVE)

    @Test fun `each moment shows its own pick`() {
        val s = state(listOf(car))
        assertEquals(car, s.item(Moment.CAR))
        assertNull(s.item(Moment.BEDTIME))
    }

    @Test fun `a switched-off moment never shows a pick, also while its title is still active`() {
        assertNull(state(listOf(kobo)).item(Moment.KOBO))
        assertEquals(kobo, state(listOf(kobo), Settings(ui = UiPrefs(kobo = true))).item(Moment.KOBO))
    }

    @Test fun `a set-aside title is never the widget's pick`() {
        val aside = car.copy(status = Status.ON_HOLD, shelf = Shelf.SOMEDAY)
        assertTrue(aside.setAside)
        assertNull(state(listOf(aside)).item(Moment.CAR))
        // With two, the first one that isn't set aside wins.
        val second = car.copy(id = 3, title = "Second")
        assertEquals(second, state(listOf(aside, second)).item(Moment.CAR))
    }

    @Test fun `undo shows for 12 seconds after a +1 only`() {
        val now = System.currentTimeMillis()
        assertFalse(state(emptyList()).undoVisible)
        assertTrue(state(emptyList(), Settings(undoJson = "{}", undoAt = now - 2_000)).undoVisible)
        assertTrue(state(emptyList(), Settings(undoJson = "{}", undoAt = now - 11_500)).undoVisible)
        assertFalse(state(emptyList(), Settings(undoJson = "{}", undoAt = now - 13_000)).undoVisible)
        assertFalse(state(emptyList(), Settings(undoJson = null, undoAt = now)).undoVisible)
    }

    @Test fun `day parts change at 5, 12, 18 and 22 o'clock`() {
        fun at(h: Int) = DayPart.of(LocalDateTime.of(2026, 1, 1, h, 30))
        assertEquals(DayPart.NIGHT, at(4)); assertEquals(DayPart.MORNING, at(5)); assertEquals(DayPart.MORNING, at(11))
        assertEquals(DayPart.AFTERNOON, at(12)); assertEquals(DayPart.AFTERNOON, at(17))
        assertEquals(DayPart.EVENING, at(18)); assertEquals(DayPart.EVENING, at(21))
        assertEquals(DayPart.NIGHT, at(22)); assertEquals(DayPart.NIGHT, at(0))
        // Every part's accent is fully opaque.
        DayPart.entries.forEach { assertEquals(1f, it.accent.alpha) }
    }
}
