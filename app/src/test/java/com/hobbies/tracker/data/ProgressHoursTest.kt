package com.hobbies.tracker.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** DEFERRED T-1: the played-hours text carries rounded minutes into the hour. */
class ProgressHoursTest {
    @Test fun almostTwoHoursIsTwoHours() = assertEquals("2h played", Progress.hours(1.999))
    @Test fun almostOneHourIsOneHour() = assertEquals("1h played", Progress.hours(0.9999))
    @Test fun ordinaryValuesAreUnchanged() {
        assertEquals("Not started", Progress.hours(0.0))
        assertEquals("30m played", Progress.hours(0.5))
        assertEquals("1h 30m played", Progress.hours(1.5))
        assertEquals("3h played", Progress.hours(3.0))
        assertEquals("2h 1m played", Progress.hours(2.0 + 1.0 / 60))
    }
}
