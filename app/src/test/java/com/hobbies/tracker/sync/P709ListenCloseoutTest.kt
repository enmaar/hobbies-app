package com.hobbies.tracker.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P7-09h ChatGPT closeout F02: nothing is recorded while Listen sync is off or after the listener disconnected. */
class P709ListenCloseoutTest {
    @Test fun recordsOnlyOnTheSameConnectionWithListenOn() {
        assertTrue(listenRecords(3, 3, true))
        assertFalse(listenRecords(3, 3, false))  // switched off (also before Android 13, still bound)
        assertFalse(listenRecords(3, 0, true))   // disconnected meanwhile
        assertFalse(listenRecords(3, 4, true))   // a rapid off/on: a new connection, the old stretch is not counted
        assertFalse(listenRecords(0, 0, true))   // heard while disconnected
    }

    @Test fun aResetForgetsTheRunningStretch() {
        val c = ListenClock()
        assertNull(c.stop(1_000))                 // nothing playing
        c.play(1_000); c.play(60_000)             // a second "playing" keeps the start
        assertEquals(3, c.stop(181_000))
        assertNull(c.stop(200_000))
        c.play(1_000); c.reset()                      // disconnected while playing
        assertNull(c.stop(10 * 60_000))           // no listening time across an unbind
        c.play(600_000); assertEquals(1, c.stop(660_000))
    }
}
