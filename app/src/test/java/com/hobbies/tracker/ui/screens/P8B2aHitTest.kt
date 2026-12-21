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

    @Test fun theStripPlaysOnlyAFreshHitOnTheFightItShowedWithFullMotion() {
        val k = BossHit.key(boss(3840))
        assertTrue(BossHit.plays(k, 3840, k, 3780, MotionLevel.FULL, savedJustNow = true))
        assertFalse(BossHit.plays(k, 3840, k, 3780, MotionLevel.CALM, true))   // night, car, Reduced: still
        assertFalse(BossHit.plays(k, 3840, k, 3780, MotionLevel.OFF, true))    // Motion off / Remove animations
        assertFalse(BossHit.plays(null, null, k, 3780, MotionLevel.FULL, true)) // first look
        assertFalse(BossHit.plays("8:1:1", 3840, k, 3780, MotionLevel.FULL, true)) // another boss took the strip
        assertFalse(BossHit.plays(k, 3780, k, 3840, MotionLevel.FULL, true))    // Undo: no reverse hit
        assertFalse(BossHit.plays(k, 3840, k, 3780, MotionLevel.FULL, false))   // a +1 elsewhere, seen on return
        assertFalse(BossHit.plays(k, 3840, k, 3780, MotionLevel.FULL, true, bedtime = true)) // a Bedtime title: calm, as its lane
    }

    @Test fun savedJustNowIsThatTitleWithinAFewSecondsWhileHomeShows() {
        BossHit.reset()
        assertFalse(BossHit.savedJustNow(7, now = 2_000, since = 0))
        BossHit.saved(7, at = 1_000)
        assertTrue(BossHit.savedJustNow(7, now = 2_000, since = 500))
        assertFalse(BossHit.savedJustNow(8, now = 2_000, since = 500))
        assertFalse(BossHit.savedJustNow(7, now = 9_000, since = 500))
        assertFalse(BossHit.savedJustNow(7, now = 2_000, since = 1_500))  // saved on Hero, Home opened afterwards
        BossHit.reset()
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
