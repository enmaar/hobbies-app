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
    /**
     * P4-07 closeout (finding 7): the independent checkpoint (from the hero's JSON alone) agrees with the ledger code's on
     * a rich synthetic hero (perks, stickers, claims, XP book, highest level), and differs as soon as one input differs.
     */
    @Test fun p407_theIndependentCheckpointAgreesWithTheLedgerAndCatchesEachField() {
        val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        val hero = exact.copy(
            goldEarned = 900, shards = 7, home = 2, freezesBought = 3, packsOpened = 4, lastLevel = 11,
            perks = mapOf("SCHOLAR" to 2, "LUCKY" to 0), stickers = mapOf("FF9:b" to 2, "FF9:a" to 1),
            claimed = setOf("kill:3", "drop:3:10", "level:11", "chest:42"),
            stable = com.hobbies.tracker.rpg.StableRewards(version = 1, peakLevel = 12, xpAdjust = 12.5,
                xp = mapOf("3" to com.hobbies.tracker.rpg.ItemXp(hiMin = 600.0, hiXp = 700.0, min = 450.0), "4" to com.hobbies.tracker.rpg.ItemXp(hiMin = 0.0, hiXp = 5.0, min = 1.0))),
        )
        val obj = json.encodeToJsonElement(RpgState.serializer(), hero) as kotlinx.serialization.json.JsonObject
        val ind = P402Expect.independentCheckpoint(obj, 1_800_000_000_000, "restore")
        assertEquals(com.hobbies.tracker.rpg.Ledger.ensure(hero, 1_800_000_000_000, "restore").ledger.cp, ind)
        for (changed in listOf(hero.copy(gold = 501), hero.copy(claimed = hero.claimed + "kill:9"), hero.copy(lastLevel = 10),
                hero.copy(stickers = mapOf("FF9:a" to 1)), hero.copy(stable = hero.stable.copy(peakLevel = 13)))) {
            val o = json.encodeToJsonElement(RpgState.serializer(), changed) as kotlinx.serialization.json.JsonObject
            assertFalse(P402Expect.independentCheckpoint(o, 1_800_000_000_000, "restore") == ind)
        }
        // The settled expectation built from it equals the one from the ledger code.
        assertEquals(P402Expect.settledHero(hero, held, false, false, 1_800_000_000_000 to "restore"),
            P402Expect.settledHero(hero, held, false, false, 1_800_000_000_000 to "restore", obj))
    }

    /** P4-07 final verification 5: the settled-upgrade comparison passes an unchanged hero and catches a minted reward. */
    @Test fun p407_aSettledUpgradeChangesNothingAndAMintedRewardIsCaught() {
        val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        val prev = exact.copy(gold = 300, goldEarned = 900, lastLevel = 7, claimed = setOf("kill:3", "drop:3:10"),
            stickers = mapOf("FF9:a" to 1), pending = listOf(com.hobbies.tracker.rpg.BigMoment("level", "Level 7!", "old one", at = 1_700_000_000_000)))
        val prevJson = json.encodeToJsonElement(RpgState.serializer(), prev) as kotlinx.serialization.json.JsonObject
        // The update only added the checkpoint (and may have shown the old celebration): nothing changed.
        val cur = com.hobbies.tracker.rpg.Ledger.ensure(prev, 1_800_000_000_000, "update")
        assertEquals(emptyList<String>(), P402Expect.upgradeChanges(prevJson, cur))
        assertEquals(emptyList<String>(), P402Expect.upgradeChanges(prevJson, cur.copy(pending = emptyList())))
        // Negative control: one minted reward (and its celebration) is caught on every count it touches.
        val minted = com.hobbies.tracker.rpg.RewardRound.pay(cur, listOf(com.hobbies.tracker.rpg.RpgEvent("drop:p407neg:1", "drop", 25, 0, null, "negative control", 1)), 1_800_000_000_001, false) { _, _ -> null }.state
            .let { it.copy(pending = it.pending + com.hobbies.tracker.rpg.BigMoment("kill", "Negative control!", "never saved")) }
        assertEquals(listOf("claims", "balances", "celebrations", "entries"), P402Expect.upgradeChanges(prevJson, minted))
        // Each on its own too.
        assertEquals(listOf("claims"), P402Expect.upgradeChanges(prevJson, cur.copy(claimed = cur.claimed + "kill:9")))
        assertEquals(listOf("balances"), P402Expect.upgradeChanges(prevJson, cur.copy(shards = 1)))
        assertEquals(listOf("level"), P402Expect.upgradeChanges(prevJson, cur.copy(lastLevel = 8)))
    }

    // D437: the screen's own vault display steps after a restore (wake, reveal) are accepted; anything else is not.
    private fun line(id: String, state: String, big: Boolean = false) =
        com.hobbies.tracker.rpg.VaultEntry(id, "r:$id", "surprise", 10, state, com.hobbies.tracker.rpg.Vault.PREVIEW, "T $id", big = big)
    private val vault = com.hobbies.tracker.rpg.RewardVault(com.hobbies.tracker.rpg.Vault.VERSION, listOf(
        line("a", com.hobbies.tracker.rpg.Vault.WAITING), line("b", com.hobbies.tracker.rpg.Vault.READY, big = true), line("c", com.hobbies.tracker.rpg.Vault.REVEALED)))

    @Test fun d437_screenWakeAndRevealAreAccepted() {
        assertEquals("woken:0 revealed:0", P402Expect.screenSteps(vault, vault))
        assertEquals("woken:1 revealed:0", P402Expect.screenSteps(vault, com.hobbies.tracker.rpg.Vault.wake(vault)))
        assertEquals("woken:0 revealed:1", P402Expect.screenSteps(vault, com.hobbies.tracker.rpg.Vault.reveal(vault, setOf("b"))))
        assertEquals("woken:0 revealed:2", P402Expect.screenSteps(vault, com.hobbies.tracker.rpg.Vault.reveal(vault)))
        assertEquals("woken:1 revealed:1", P402Expect.screenSteps(vault, com.hobbies.tracker.rpg.Vault.reveal(com.hobbies.tracker.rpg.Vault.wake(vault), setOf("b"))))
    }

    @Test fun d437_anyOtherVaultChangeIsRefused() {
        val v = com.hobbies.tracker.rpg.Vault
        fun with(i: Int, e: com.hobbies.tracker.rpg.VaultEntry) = vault.copy(entries = vault.entries.toMutableList().also { it[i] = e })
        // a line added, removed, revoked, moved backwards, or changed in any other field
        assertEquals(null, P402Expect.screenSteps(vault, vault.copy(entries = vault.entries + line("d", v.READY))))
        assertEquals(null, P402Expect.screenSteps(vault, vault.copy(entries = vault.entries.drop(1))))
        assertEquals(null, P402Expect.screenSteps(vault, with(1, vault.entries[1].copy(state = v.REVOKED))))
        assertEquals(null, P402Expect.screenSteps(vault, with(2, vault.entries[2].copy(state = v.READY))))
        assertEquals(null, P402Expect.screenSteps(vault, with(1, vault.entries[1].copy(state = v.WAITING))))
        assertEquals(null, P402Expect.screenSteps(vault, with(0, vault.entries[0].copy(title = "other"))))
        assertEquals(null, P402Expect.screenSteps(vault, with(0, vault.entries[0].copy(state = v.READY, reward = "r:x"))))
        assertEquals(null, P402Expect.screenSteps(vault, vault.copy(folded = 1)))
        assertEquals(null, P402Expect.screenSteps(vault, vault.copy(version = 0)))
        assertEquals(null, P402Expect.screenSteps(vault, vault.copy(entries = vault.entries.reversed())))
        assertEquals("+d:ready", P402Expect.vaultDiff(vault, vault.copy(entries = vault.entries + line("d", v.READY))))
        assertEquals("b:ready->revoked", P402Expect.vaultDiff(vault, with(1, vault.entries[1].copy(state = v.REVOKED))))
    }

    @Test fun d437_theScreenNeverRevealsASecretOrHintSmallLine() {
        val v = com.hobbies.tracker.rpg.Vault
        for (lvl in listOf(v.SECRET, v.HINT)) {
            val secret = vault.copy(entries = vault.entries + line("s", v.READY).copy(level = lvl))
            assertEquals(null, P402Expect.screenSteps(secret, v.reveal(secret, setOf("s"))))
        }
    }

    @Test fun d437_anExactRestoreHidesTheFilesBigMomentsAndARecoveryDoesNot() {
        val v = com.hobbies.tracker.rpg.Vault
        val withBig = vault.copy(entries = vault.entries + line("late", v.READY, big = true).copy(at = 99))
        val hidden = P402Expect.afterRestoreVault(withBig, "50 restore")
        assertEquals(v.REVEALED, hidden.entries.first { it.id == "b" }.state) // big, earned before the mark
        assertEquals(v.READY, hidden.entries.first { it.id == "late" }.state) // big, earned after the mark
        assertEquals(v.WAITING, hidden.entries.first { it.id == "a" }.state) // small lines are not touched
        assertEquals(withBig, P402Expect.afterRestoreVault(withBig, "50 recovery"))
        assertEquals(withBig, P402Expect.afterRestoreVault(withBig, "none"))
        assertEquals(withBig, P402Expect.afterRestoreVault(withBig, null))
        // A restore that failed to hide a file's big moment is refused (a backward step from the expected hidden vault).
        assertEquals("woken:0 revealed:0", P402Expect.screenSteps(hidden, hidden))
        assertEquals(null, P402Expect.screenSteps(hidden, withBig))
    }
}
