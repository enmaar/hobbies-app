package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.MotionPref
import com.hobbies.tracker.system.QuietHours
import com.hobbies.tracker.ui.fx.CelebrationStyle
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.fx.MotionLevel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

/**
 * P6-03 (D252 full + waits outside quiet hours, D254 show once): the pure presentation rules ([Celebration]) on top of the
 * P5-03b vault. Viewing never pays: every check here compares the whole hero save around a reveal.
 */
class P603Test {
    @After fun clock() { QuietHours.clockForTest = null }

    private fun line(id: String, state: String, level: Int = Vault.PREVIEW, big: Boolean = false, cls: String = "surprise", rarity: String? = null) =
        VaultEntry(id, id.removePrefix("vault:"), cls, 1_000L, state, level, "Title $id", "Text $id", rarity, big = big)

    private fun vaultOf(vararg e: VaultEntry) = e.fold(RewardVault(Vault.VERSION)) { v, x -> Vault.put(v, x) }

    @Test fun styleMapsToShow() {
        assertEquals(Celebration.Show.WAIT, Celebration.show(CelebrationStyle.WAIT))
        assertEquals(Celebration.Show.STILL, Celebration.show(CelebrationStyle.QUIET))
        assertEquals(Celebration.Show.FULL, Celebration.show(CelebrationStyle.FULL))
    }

    @Test fun quietHoursAndDrivingAlwaysWaitWhateverTheOtherSettings() {
        // D252 + D187/D188: night and driving win over Remove animations and over every Motion choice.
        for (situation in MotionLevel.entries) for (pref in MotionPref.entries) {
            assertEquals(Celebration.Show.WAIT, Celebration.show(Motion.celebration(situation, pref, nightOrDriving = true)))
        }
        assertEquals(Celebration.Show.STILL, Celebration.show(Motion.celebration(MotionLevel.OFF, MotionPref.FULL, false)))
        assertEquals(Celebration.Show.STILL, Celebration.show(Motion.celebration(MotionLevel.FULL, MotionPref.REDUCED, false)))
        assertEquals(Celebration.Show.FULL, Celebration.show(Motion.celebration(MotionLevel.FULL, MotionPref.FULL, false)))
    }

    @Test fun quietHoursCoverBedtimeAndTheTestClockOnlyMovesTheRule() {
        assertTrue(QuietHours.isQuiet(LocalTime.of(21, 0)))
        assertTrue(QuietHours.isQuiet(LocalTime.of(3, 59)))
        assertFalse(QuietHours.isQuiet(LocalTime.of(4, 0)))
        assertFalse(QuietHours.isQuiet(LocalTime.of(20, 59)))
        QuietHours.clockForTest = LocalTime.of(23, 0); assertTrue(QuietHours.isQuiet())
        QuietHours.clockForTest = LocalTime.of(12, 0); assertFalse(QuietHours.isQuiet())
    }

    @Test fun buildUpOnlyInFullAndLongerForWinsAndRarest() {
        val lvl = BigMoment("level", "Level 5!", "x")
        val kill = BigMoment("kill", "Fight won!", "x")
        val deity = BigMoment("sticker", "Deity sticker!", "x", Rarity.DEITY.name)
        val freeze = BigMoment("freeze", "Freeze", "x")
        assertEquals(Celebration.Build.GATHER, Celebration.build(lvl, Celebration.Show.FULL))
        assertEquals(Celebration.Build.WIN, Celebration.build(kill, Celebration.Show.FULL))
        assertEquals(Celebration.Build.NONE, Celebration.build(freeze, Celebration.Show.FULL))
        assertEquals(Celebration.BUILD_MS, Celebration.buildMs(lvl, Celebration.Show.FULL))
        assertEquals(Celebration.BUILD_WIN_MS, Celebration.buildMs(kill, Celebration.Show.FULL))
        assertEquals(Celebration.BUILD_RARE_MS, Celebration.buildMs(deity, Celebration.Show.FULL))
        for (s in listOf(Celebration.Show.STILL, Celebration.Show.WAIT)) for (m in listOf(lvl, kill, deity)) {
            assertEquals(0, Celebration.buildMs(m, s)); assertEquals(Celebration.Build.NONE, Celebration.build(m, s))
        }
        assertEquals(Celebration.BUILD_MS, Celebration.revealBuildMs(Vault.SECRET, Celebration.Show.FULL))
        assertEquals(0, Celebration.revealBuildMs(Vault.FULL, Celebration.Show.FULL))
        assertEquals(0, Celebration.revealBuildMs(Vault.HINT, Celebration.Show.STILL))
    }

    @Test fun opensOnlyReadyOrRevealedLinesAndNeverWhileWaiting() {
        val ready = line("vault:a", Vault.READY)
        val seen = line("vault:b", Vault.REVEALED)
        val waiting = line("vault:c", Vault.WAITING)
        val revoked = line("vault:d", Vault.REVOKED)
        assertTrue(Celebration.opens(ready, Celebration.Show.FULL))
        assertTrue(Celebration.opens(ready, Celebration.Show.STILL))
        assertTrue(Celebration.opens(seen, Celebration.Show.FULL))
        assertFalse(Celebration.opens(ready, Celebration.Show.WAIT))
        assertFalse(Celebration.opens(waiting, Celebration.Show.FULL))
        assertFalse(Celebration.opens(revoked, Celebration.Show.FULL))
        assertTrue(Celebration.notNow(ready, driving = true).contains("not driving"))
        assertTrue(Celebration.notNow(ready, driving = false).contains("quiet hours"))
        assertTrue(Celebration.notNow(revoked, driving = false).contains("Undo"))
        for (e in listOf(ready, waiting)) assertTrue(Celebration.notNow(e, false).contains("already yours") || e.state == Vault.REVOKED)
    }

    @Test fun showOnceStepUpAndInterruptedStaysReady() {
        // D254 on the real Vault rules: one level per step, revealed only when Full is on screen, Later keeps it ready.
        val v0 = vaultOf(line("vault:s", Vault.READY, Vault.SECRET), line("vault:o", Vault.READY))
        var lvl = RevealSteps.start(v0.entries[0])!!
        assertEquals(Vault.SECRET, lvl)
        var v = v0
        while (lvl < Vault.FULL) { v = RevealSteps.afterShown(v, "vault:s", lvl); assertEquals(Vault.READY, v.entries[0].state); lvl = RevealSteps.next(lvl) }
        assertEquals(Vault.HINT + 2, lvl)
        v = RevealSteps.afterShown(v, "vault:s", lvl)
        assertEquals(Vault.REVEALED, v.entries[0].state)
        assertEquals(Vault.READY, v.entries[1].state) // only that line
        // Showing it again changes nothing (same object: nothing to save).
        assertTrue(RevealSteps.afterShown(v, "vault:s", Vault.FULL) === v)
        // Interrupted at Preview: still ready, opens again at its own level.
        val left = RevealSteps.afterShown(v0, "vault:o", Vault.PREVIEW)
        assertTrue(left === v0)
        assertEquals(Vault.PREVIEW, RevealSteps.start(left.entries[1]))
    }

    @Test fun theStoreRevealTransformTouchesOnlyThatLine() {
        // The exact transform RpgStore.revealVault applies (st.copy(vault = Vault.reveal(st.vault, ids))) on a full hero.
        val other = line("vault:o2", Vault.READY)
        val st = RpgState(gold = 50, shards = 3, home = 2, stickers = mapOf("s" to 1), claimed = setOf("k1", "o2"), log = listOf("x"),
            vault = vaultOf(line("vault:k1", Vault.READY, Vault.SECRET, big = true, cls = "kill"), other))
        val after = Vault.reveal(st.vault, setOf("vault:k1")).let { v -> if (v === st.vault) st else st.copy(vault = v) }
        assertEquals(listOf(Vault.REVEALED, Vault.READY), after.vault.entries.map { it.state })
        assertEquals(st.vault.entries.map { it.copy(state = "") }, after.vault.entries.map { it.copy(state = "") })
        assertEquals(st, after.copy(vault = st.vault))
        // Twice: nothing to save.
        assertTrue(Vault.reveal(after.vault, setOf("vault:k1")) === after.vault)
    }

    @Test fun revealNeverTouchesRewards() {
        // C05 / AC7: the hero is equal except that vault line's state (XP, gold, items, claimed, ledger identical).
        val st = RpgState(gold = 567, goldEarned = 900, stickers = mapOf("s1" to 2), claimed = setOf("k1"), vault = vaultOf(line("vault:k1", Vault.READY, Vault.HINT, big = true, cls = "kill")))
        val after = st.copy(vault = RevealSteps.afterShown(st.vault, "vault:k1", Vault.FULL))
        assertEquals(st.copy(vault = after.vault), after)
        assertEquals(st.gold, after.gold); assertEquals(st.stickers, after.stickers); assertEquals(st.claimed, after.claimed); assertEquals(st.ledger, after.ledger)
        assertEquals(Vault.REVEALED, after.vault.entries.single().state)
        assertEquals(st.vault.entries.single().copy(state = Vault.REVEALED), after.vault.entries.single())
    }

    /** AC7 "reveal before restore ignored" is the P5-03b token guard (MarkFlowTest / MarkGuardStressTest), reused as is. */
    @Test fun aRevokedLineNeverOpensOrReveals() {
        val v = Vault.revoke(vaultOf(line("vault:r", Vault.READY)), setOf("r"))
        assertNull(RevealSteps.start(v.entries.single()))
        assertTrue(RevealSteps.afterShown(v, "vault:r", Vault.FULL) === v)
    }

    @Test fun aQueuedBigMomentPlaysOnlyWhileItsLineIsUnseen() {
        val v = vaultOf(line("vault:x", Vault.READY, big = true), line("vault:y", Vault.REVEALED, big = true))
        assertTrue(Celebration.stillToPlay(null, v)) // the old pending list: no line, always plays
        assertTrue(Celebration.stillToPlay("vault:x", v))
        assertFalse(Celebration.stillToPlay("vault:y", v)) // revealed from the vault card meanwhile: not twice
        assertFalse(Celebration.stillToPlay("vault:gone", v)) // folded or capped away
        assertFalse(Celebration.stillToPlay("vault:x", Vault.reveal(v, setOf("vault:x"))))
        assertFalse(Celebration.stillToPlay("vault:x", Vault.revoke(v, setOf("x"))))
    }
}
