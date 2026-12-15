package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P5-07a (D210–D212, D214, D324): the boss stage view, gallery lock, hit trigger and Home pick. Made-up titles only. */
class P507aTest {
    private val t0 = 1_796_040_000_000L

    private fun manga(id: Long, ch: Int, out: Int?, status: Status = Status.ACTIVE, moment: Moment = Moment.QUICK) =
        Item(id = id, title = "Made-up Manga $id", type = MediaType.MANGA, moment = moment, status = status, chapter = ch, totalChapters = out,
            length = out?.let { LengthEstimate(minutes = it * 6, source = "anilist", confidence = "HIGH", at = t0, chapters = it) }, addedAt = t0)

    private fun boss(i: Item, fraction: Float, tier: Int = 2, dead: Boolean = false, run: Int = 1, seg: Int = 1) =
        Boss(i, 1000, (1000 * (1 - fraction)).toInt(), fraction, tier, (fraction * 10).toInt().coerceAtMost(9), dead, run, seg)

    private fun fight(i: Item, pct: Int, state: String = Encounters.ACTIVE, run: Int = 1, ord: Int = 1) =
        Encounter(id = Encounters.id(i.id, run, ord), item = i.id, run = run, ord = ord, stagePct = pct, state = state,
            cause = if (state == Encounters.ACTIVE) "" else Encounters.FINISH)

    private fun log(id: Long, item: Long, at: Long, kind: String = "PLUS") =
        LogEntry(id = id, itemId = item, moment = Moment.QUICK, type = MediaType.MANGA, at = at, minutes = 6, units = 1.0, kind = kind)

    @Test fun lockedPlanCountsNotTheLengthNow() {
        // AC 2: the fight's locked 15 % plan wins, even if the length (and so the tier/preview) changed since.
        val i = manga(1, 40, 100)
        val v = BossStages.view(boss(i, 0.47f, tier = 5), fight(i, 15))
        assertEquals(15, v.plan); assertEquals(7, v.stages); assertEquals(3, v.stage); assertEquals(60, v.nextAt); assertTrue(v.locked)
        assertEquals("Stage 3 of 7 · next at 60%", BossStages.label(v))
    }

    @Test fun shortLongAndUnknownLengths() {
        // AC 3: ordinary 15 % (7 stages), long (tier 4+) 10 % (10 stages), unknown = no stages (G16, P5-06a).
        assertEquals(7, BossStages.view(boss(manga(1, 1, 100), 0.1f, tier = 2), null).stages)
        assertEquals(10, BossStages.view(boss(manga(2, 1, 100), 0.1f, tier = 4), null).stages)
        val unknown = BossStages.view(boss(manga(3, 5, null), 0.0f), null)
        assertEquals(0, unknown.stages); assertEquals("Length unknown · won on the finish", BossStages.label(unknown))
        // A fight without a plan stays without one (no preview over a locked "unknown").
        assertEquals(0, BossStages.view(boss(manga(4, 5, 100), 0.5f), fight(manga(4, 5, 100), 0)).stages)
        assertFalse(BossStages.view(boss(manga(5, 1, 100), 0.1f), null).locked)
    }

    @Test fun stageIdsAreStableAndDistinct() {
        // AC 4 (display part): the same fight and stage always give the same id; ids differ from drops and checkpoints.
        val i = manga(7, 60, 100)
        val a = BossStages.view(boss(i, 0.6f, run = 2, seg = 3), fight(i, 15, run = 2, ord = 3))
        val b = BossStages.view(boss(i, 0.6f, run = 2, seg = 3), fight(i, 15, run = 2, ord = 3))
        assertEquals(a.ids, b.ids)
        assertEquals(listOf(1, 2, 3, 4).map { Encounters.stageId(fight(i, 15, run = 2, ord = 3), it) }, a.ids)
        assertTrue(a.ids.all { it.startsWith("stage:7:") } && a.ids.toSet().size == 4)
        // A preview (encounters off, no fight) has no ids at all.
        assertTrue(BossStages.view(boss(i, 0.6f), null).ids.isEmpty())
    }

    @Test fun undoShowsTheEarlierStage() {
        // AC 5: the view follows current HP; an Undo back above a boundary shows the earlier stage, redo the same id again.
        val i = manga(8, 40, 100)
        val f = fight(i, 15)
        val after = BossStages.view(boss(i, 0.31f), f)
        val undone = BossStages.view(boss(i, 0.29f), f)
        val redone = BossStages.view(boss(i, 0.31f), f)
        assertEquals(2, after.stage); assertEquals(1, undone.stage); assertEquals(after.ids, redone.ids)
    }

    @Test fun galleryLocksWithoutHints() {
        // AC 6 (B30-T03): locked stages are only counted; no name, art or % is given for them.
        val i = manga(9, 40, 100)
        val g = BossStages.gallery(BossStages.view(boss(i, 0.31f), fight(i, 15)))
        assertEquals(listOf(1 to 15, 2 to 30), g.reached); assertEquals(5, g.locked)
        // A won fight shows every stage.
        val won = BossStages.gallery(BossStages.view(boss(i, 1f, dead = true), fight(i, 15, Encounters.WON)))
        assertEquals(7, won.reached.size); assertEquals(0, won.locked); assertEquals(100, won.reached.last().second)
    }

    @Test fun mockPictureAndTint() {
        assertEquals(1, BossStages.mockPicture(0, 7, false))
        assertEquals(2, BossStages.mockPicture(3, 7, false))
        assertEquals(3, BossStages.mockPicture(4, 7, false))
        assertEquals(4, BossStages.mockPicture(7, 7, true))
        assertEquals(1, BossStages.mockPicture(0, 0, false))
        assertEquals(0f, BossStages.damageTint(0, 7)); assertEquals(0.45f, BossStages.damageTint(7, 7), 1e-6f); assertEquals(0f, BossStages.damageTint(3, 0))
    }

    @Test fun hitOnlyOnAGenuineNewLog() {
        // AC 9: no hit on opening (nothing seen yet), for an old synced row, a foreign title, driving/bedtime or motion off.
        val now = t0 + 100_000
        val logs = listOf(log(1, 1, now - 5_000))
        assertFalse(BossStages.hit(null, logs, 1, now, calm = false, motionOff = false))
        assertTrue(BossStages.hit(emptySet(), logs, 1, now, calm = false, motionOff = false))
        assertFalse(BossStages.hit(setOf(1L), logs, 1, now, calm = false, motionOff = false))
        assertFalse(BossStages.hit(emptySet(), listOf(log(1, 1, now - 3_600_000)), 1, now, calm = false, motionOff = false))
        assertFalse(BossStages.hit(emptySet(), logs, 2, now, calm = false, motionOff = false))
        assertFalse(BossStages.hit(emptySet(), logs, 1, now, calm = true, motionOff = false))
        assertFalse(BossStages.hit(emptySet(), logs, 1, now, calm = false, motionOff = true))
        assertFalse(BossStages.hit(emptySet(), listOf(log(1, 1, now - 5_000, kind = "PROVIDER")), 1, now, calm = false, motionOff = false))
    }

    @Test fun homePicksTheNewestLoggedFight() {
        val a = manga(1, 10, 100, moment = Moment.QUICK)
        val b = manga(2, 10, 100, moment = Moment.CAR)
        val done = manga(3, 100, 100, status = Status.FINISHED)
        val bosses = listOf(boss(a, 0.1f), boss(b, 0.1f), boss(done, 1f, dead = true))
        assertEquals(2L, BossStages.homeBoss(bosses, listOf(log(1, 1, t0), log(2, 2, t0 + 1)), null)?.item?.id)
        assertEquals(1L, BossStages.homeBoss(bosses, emptyList(), Moment.QUICK)?.item?.id)
        assertNull(BossStages.homeBoss(bosses, listOf(log(3, 3, t0 + 5)), null))
        assertNull(BossStages.homeBoss(listOf(boss(done, 1f, dead = true)), emptyList(), Moment.QUICK))
        // Review B4: a boss from a moment Home doesn't show never appears, even with the newest log.
        assertEquals(1L, BossStages.homeBoss(bosses, listOf(log(1, 1, t0), log(2, 2, t0 + 1)), null, setOf(Moment.QUICK))?.item?.id)
        assertNull(BossStages.homeBoss(bosses, emptyList(), Moment.QUICK, setOf(Moment.BEDTIME)))
    }

    @Test fun linesAreStableAndLocal() {
        val i = manga(1, 95, 100)
        val bb = boss(i, 0.95f)
        val v = BossStages.view(bb, fight(i, 15))
        assertEquals(BossStages.Slot.LAST, BossStages.slot(v, bb))
        assertEquals(BossStages.line(BossStages.Slot.LAST, bb, v.stage), BossStages.line(BossStages.Slot.LAST, bb, v.stage))
        assertEquals(BossStages.Slot.INTRO, BossStages.slot(BossStages.view(boss(i, 0.05f), fight(i, 15)), boss(i, 0.05f)))
    }
}
