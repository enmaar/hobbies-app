package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.RestoreEpoch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * DEFERRED P4-14b final verification (A1): a small multi-thread check of [MarkGuard]. While one thread keeps replacing
 * the hero, readers take tokens; a token that still holds must never have seen a hero replaced after it was taken.
 * It guards [MarkGuard.still] across threads, not the order of the two counters inside [MarkGuard.replacing].
 */
class MarkGuardStressTest {
    @Test fun aTokenThatStillHoldsNeverSpansAReplacement() {
        val guard = MarkGuard(RestoreEpoch())
        val hero = AtomicLong() // which hero is shown; moves only inside replacing
        val stop = AtomicBoolean(false)
        val violations = AtomicInteger()
        val held = AtomicInteger()
        val start = CountDownLatch(1)
        val readers = (1..4).map {
            thread {
                start.await()
                while (!stop.get()) {
                    val t = guard.current() ?: continue
                    val seen = hero.get()
                    Thread.yield()
                    val now = hero.get()
                    if (guard.still(t)) { held.incrementAndGet(); if (now != seen) violations.incrementAndGet() }
                }
            }
        }
        val writer = thread {
            start.await()
            repeat(20_000) { runBlocking { guard.replacing { hero.incrementAndGet() } } }
        }
        start.countDown()
        writer.join(60_000)
        val until = System.currentTimeMillis() + 5_000 // after the last replacement every token holds
        while (held.get() == 0 && System.currentTimeMillis() < until) Thread.sleep(1)
        stop.set(true); readers.forEach { it.join(10_000) }
        assertEquals(20_000L, hero.get())
        assertEquals(0, violations.get())
        assertTrue("readers took tokens", held.get() > 0)
    }
}
