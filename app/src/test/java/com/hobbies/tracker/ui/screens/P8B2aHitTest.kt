package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Boss
import com.hobbies.tracker.ui.fx.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 8 B2a (owner card 2026-12-21 "Approve B2a look", D792): the hit and the feedback lane (display only). */
class P8B2aHitTest {
    private val manga = Item(id = 7, title = "P8 Sanctuary manga", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = 37, totalChapters = 120)
    private fun boss(hp: Int, id: Long = 7, run: Int = 1, seg: Int = 1) =
        Boss(item = manga.copy(id = id), maxHp = 6000, hp = hp, fraction = 0.3f, tier = 3, drops = 0, dead = false, run = run, seg = seg)

    @Test fun damageCountsOnlyTheSameFight() {
        assertEquals(60, BossHit.damage(boss(3840), boss(3780)))
        assertNull(BossHit.damage(boss(3840), boss(3840)))               // nothing lost
        assertNull(BossHit.damage(boss(3780), boss(3840)))               // Undo: HP back up is never a hit
        assertNull(BossHit.damage(boss(3840), boss(3780, id = 8)))       // another title's boss
        assertNull(BossHit.damage(boss(3840), boss(3780, run = 2)))      // a replay is another fight
        assertNull(BossHit.damage(boss(3840), boss(3780, seg = 2)))      // a new season is another fight
        assertNull(BossHit.damage(null, boss(3780)))
        assertNull(BossHit.damage(boss(3840), null))
    }

    @Test fun theStripPlaysOnlyTheConfirmedHitOfTheFightItShows() {
        val k = BossHit.key(boss(3840))
        val h = BossHit.Hit(k, 3840, 3780, at = 10_000)
        fun play(hit: BossHit.Hit? = h, key: String = k, hp: Int = 3780, level: MotionLevel = MotionLevel.FULL, bedtime: Boolean = false, now: Long = 11_000, since: Long = 5_000) =
            BossHit.plays(hit, key, hp, level, bedtime, now, since)
        assertTrue(play())
        assertFalse(play(level = MotionLevel.CALM))       // night, car, Reduced: still
        assertFalse(play(level = MotionLevel.OFF))        // Motion off / Remove animations
        assertFalse(play(bedtime = true))                 // a Bedtime title: calm, as its lane
        assertFalse(play(hit = null))                     // no confirmed hit (Undo, sync, first look)
        assertFalse(play(key = "8:1:1"))                  // another boss on the strip
        assertFalse(play(hp = 3840))                      // the strip doesn't show the new HP yet
        assertFalse(play(now = 14_000))                   // too late (a return to Home much later)
        assertFalse(play(since = 12_000))                 // saved before Home came on screen (on Hero, say)
        assertFalse(play(hit = BossHit.Hit(k, 3780, 3840, 10_000), hp = 3840)) // HP up is never a hit
    }

    @Test fun onlyAPlusOneGetsTheHpLineAndUndo() {
        val v = LaneVisuals("+1 ch · M → Ch 2", "−60 HP · Ink Wyrm")
        assertEquals("Undo", v.actionLabel)
        assertEquals(androidx.compose.material3.SnackbarDuration.Long, v.duration)
        assertEquals("−60 HP · Ink Wyrm", v.hp)
    }

    @Test fun laneLinesSayWhatWasSavedAndOnlyARealHpChange() {
        assertEquals("+1 ch · P8 Sanctuary manga → Ch 37/120", BossHit.line1(manga, null, quiet = false, driving = false))
        assertEquals("Saved. Goodnight. · Ch 37/120", BossHit.line1(manga, null, quiet = true, driving = false))
        assertEquals("Saved. · Ch 37/120", BossHit.line1(manga, null, quiet = false, driving = true))
        assertTrue(BossHit.line1(manga, 3.0, false, false).startsWith("Saved · "))
        assertEquals("−60 HP · Ink Wyrm", BossHit.line2("Ink Wyrm", 60, false, false))
        assertNull(BossHit.line2("Ink Wyrm", null, false, false))
        assertNull(BossHit.line2("Ink Wyrm", 60, quiet = true, driving = false))
        assertNull(BossHit.line2("Ink Wyrm", 60, quiet = false, driving = true))
        assertNull(BossHit.line2(null, 60, false, false))
    }

    @Test fun timelineFollowsTheCard() {
        assertEquals(0f, BossHit.light(0f), 0f); assertEquals(1f, BossHit.light(120f), 0.01f); assertEquals(0f, BossHit.light(420f), 0f)
        assertEquals(0f, BossHit.recoil(79f), 0f); assertEquals(1f, BossHit.recoil(165f), 0.01f); assertEquals(0f, BossHit.recoil(251f), 0f)
        assertEquals(0f, BossHit.drain(100f), 0f); assertEquals(1f, BossHit.drain(380f), 0f)
        assertEquals(0f, BossHit.delta(99f), 0f); assertEquals(1f, BossHit.delta(300f), 0f); assertEquals(0f, BossHit.delta(650f), 0f)
    }

    @Test fun screenChangesFadeThroughNeverOverlap() {
        for (ms in listOf(150, 200, 280)) {
            val out = com.hobbies.tracker.ui.fx.NavMotion.outMs(ms)
            assertEquals(out, com.hobbies.tracker.ui.fx.NavMotion.inDelayMs(ms))  // the new screen starts once the old is gone
            assertTrue(out in 1 until ms)
        }
    }
}
