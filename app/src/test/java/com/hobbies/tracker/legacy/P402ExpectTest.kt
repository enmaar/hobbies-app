package com.hobbies.tracker.legacy

import com.hobbies.tracker.backup.P402Expect
import com.hobbies.tracker.rpg.BigMoment
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.ui.fx.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P4-02 closeout F01: the expected settled hero is computed from the exact (pre-clean-up) hero and the rules' inputs only.
 * Failing-first: the first test shows that the old expectation (stash removal read from the state AFTER the clean-up)
 * accepted a wrong deletion of the night stash; the new one refuses it, and refuses a wrong retention too.
 */
class P402ExpectTest {
    private val boss = BigMoment("boss", "Boss defeated", "x", at = 1, item = 7, lines = listOf("+300 gold"))
    private val orphanBoss = BigMoment("boss", "Boss defeated", "y", at = 2, item = 8, lines = listOf("Level 12! +1 skill point"))
    private val plain = BigMoment("level", "Level 3!", "z", at = 3)
    private val exact = RpgState(name = "Synthetic", gold = 500, pending = listOf(boss, orphanBoss, plain), stash = listOf("night · 20 gold", "car · sticker"))
    private val held = setOf(7L) // the recap of title 7 still waits; title 8's recap is gone

    /** The P4-02 (pre-closeout) rule, kept here only to prove the defect: "taken" was read from the result itself. */
    private fun oldCircular(exact: RpgState, now: RpgState): RpgState {
        val stashTaken = exact.stash.isNotEmpty() && now.stash.isEmpty()
        return exact.copy(pending = com.hobbies.tracker.rpg.RecapRewards.settle(exact.pending, held).keep, stash = if (stashTaken) emptyList() else exact.stash)
    }

    @Test fun f01_wrongStashDeletion_wasAcceptedByTheOldRule_andIsRefusedNow() {
        // Calm motion (night / driving / Reduced): the rules never hand the stash over. A defect deletes it anyway.
        val wrong = exact.copy(pending = listOf(boss), stash = emptyList())
        assertTrue("old rule: accepts the wrong deletion (the defect)", P402Expect.sameHero(oldCircular(exact, wrong), wrong))
        val expected = P402Expect.settledHero(exact, held, readOnly = false, stashHandedOver = P402Expect.stashHandedOver(MotionLevel.CALM))
        assertFalse("new rule: a wrong stash deletion fails", P402Expect.sameHero(expected, wrong))
        assertEquals(exact.stash, expected.stash)
    }

    @Test fun f01_wrongStashRetention_fails() {
        // Full motion: the rules hand the stash over. A defect keeps it.
        val wrong = exact.copy(pending = listOf(boss))
        val expected = P402Expect.settledHero(exact, held, readOnly = false, stashHandedOver = P402Expect.stashHandedOver(MotionLevel.FULL))
        assertFalse("a wrong stash retention fails", P402Expect.sameHero(expected, wrong))
        assertTrue(expected.stash.isEmpty())
    }

    @Test fun correctClean_upsPass_forEveryMotionLevel() {
        for (level in MotionLevel.values()) {
            val handOver = P402Expect.stashHandedOver(level)
            assertEquals(level == MotionLevel.FULL, handOver)
            val right = exact.copy(pending = listOf(boss), stash = if (handOver) emptyList() else exact.stash)
            assertTrue("$level", P402Expect.sameHero(P402Expect.settledHero(exact, held, false, handOver), right))
        }
    }

    @Test fun pendingKeepsOnlyRewardsWhoseRecapStillWaits() {
        val e = P402Expect.settledHero(exact, held, readOnly = false, stashHandedOver = false)
        assertEquals(listOf(boss), e.pending)
        // A wrong queue (orphan reward kept, or the waiting one dropped) fails.
        assertFalse(P402Expect.sameHero(e, exact.copy(pending = listOf(boss, orphanBoss))))
        assertFalse(P402Expect.sameHero(e, exact.copy(pending = emptyList())))
    }

    @Test fun readOnly_changesNothing() {
        val e = P402Expect.settledHero(exact, held, readOnly = true, stashHandedOver = true)
        assertTrue(P402Expect.sameHero(e, exact))
        assertFalse(P402Expect.sameHero(e, exact.copy(stash = emptyList())))
    }

    @Test fun everyOtherFieldStaysStrict() {
        val e = P402Expect.settledHero(exact, held, readOnly = false, stashHandedOver = true)
        val right = exact.copy(pending = listOf(boss), stash = emptyList())
        assertTrue(P402Expect.sameHero(e, right))
        assertFalse(P402Expect.sameHero(e, right.copy(gold = 501)))
        assertFalse(P402Expect.sameHero(e, right.copy(name = "Other")))
    }

    // P4-07 round 1 (internal reviews A-F1 / B-F1): the settled hero after a restore of a hero without a ledger.
    @Test fun p407_restoredHeroWithoutALedgerGetsExactlyItsCheckpoint() {
        val e = P402Expect.settledHero(exact, held, readOnly = false, stashHandedOver = false, checkpoint = 1_800_000_000_000 to "restore")
        val cp = e.ledger.cp!!
        assertEquals("restore", cp.why)
        assertEquals(1_800_000_000_000, cp.at)
        assertEquals(com.hobbies.tracker.rpg.Ledger.balances(exact), cp.bal)
        assertEquals(exact.claimed.size, cp.claimed)
        assertTrue(e.ledger.entries.isEmpty())
        // A clean-up that changed the balances (or skipped the checkpoint) is refused.
        assertFalse(P402Expect.sameHero(e, e.copy(gold = e.gold + 1)))
        assertFalse(P402Expect.sameHero(e, e.copy(ledger = com.hobbies.tracker.rpg.RewardLedger())))
        assertFalse(P402Expect.sameHero(e, e.copy(ledger = e.ledger.copy(cp = cp.copy(bal = cp.bal.copy(gold = 1))))))
    }

    @Test fun p407_aHeroThatHadALedgerKeepsItExactly() {
        val withLedger = com.hobbies.tracker.rpg.Ledger.ensure(exact, 1_700_000_000_000, "update")
        val e = P402Expect.settledHero(withLedger, held, readOnly = false, stashHandedOver = false, checkpoint = 1_800_000_000_000 to "restore")
        assertEquals(withLedger.ledger, e.ledger)
        // Without a checkpoint (read-only or nothing changed), the ledger stays as it was too.
        assertEquals(exact.ledger, P402Expect.settledHero(exact, held, readOnly = false, stashHandedOver = false).ledger)
        assertEquals(exact, P402Expect.settledHero(exact, held, readOnly = true, stashHandedOver = true, checkpoint = 1L to "restore"))
    }
}
