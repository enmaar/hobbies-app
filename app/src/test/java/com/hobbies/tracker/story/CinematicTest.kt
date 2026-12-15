package com.hobbies.tracker.story

import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RevealSteps
import com.hobbies.tracker.rpg.RewardVault
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.rpg.VaultEntry
import com.hobbies.tracker.story.Cinematic.Cam
import com.hobbies.tracker.story.Cinematic.Enter
import com.hobbies.tracker.story.Cinematic.Fx
import com.hobbies.tracker.story.Cinematic.Shot
import com.hobbies.tracker.ui.fx.CelebrationStyle
import com.hobbies.tracker.ui.screens.CinematicProof
import com.hobbies.tracker.ui.screens.CinematicProof.Show
import com.hobbies.tracker.ui.screens.CinematicProof.Situation
import com.hobbies.tracker.ui.screens.SettingsRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P6-02/P6-03 proof: the cinematic timeline, the step-up reveal (D254), the reader rails and the proof's situation rule. */
class CinematicTest {
    private val a = Shot("a", 1000, Cam(0.2f, 0.5f, 1f), Cam(0.8f, 0.5f, 1.2f), Enter.CUT, Fx.PETALS, caption = "Hello road", alt = "A")
    private val b = Shot("b", 2000, Cam(0.5f, 0.5f, 1f), Cam(0.5f, 0.5f, 1f), Enter.FADE, Fx.NONE, alt = "B")
    private val c = Shot("c", 1000, Cam(0.5f, 0.5f, 1f), Cam(0.5f, 0.5f, 1f), Enter.IMPACT, Fx.SPARKS,
        bubble = Cinematic.Bubble("X", "Hi", 0.5f, 0.2f), alt = "C")
    private val s = Cinematic.Script("t", listOf(a, b, c))

    @Test fun timelineFindsShotsAndEnds() {
        assertEquals(4000L, s.totalMs)
        assertEquals(0, Cinematic.frame(s, 0).index)
        assertEquals(0, Cinematic.frame(s, 999).index)
        assertEquals(1, Cinematic.frame(s, 1000).index)
        assertEquals(2, Cinematic.frame(s, 3000).index)
        assertFalse(Cinematic.frame(s, 3999).done)
        val end = Cinematic.frame(s, 99_999)
        assertTrue(end.done); assertEquals(2, end.index)
        assertEquals(0, Cinematic.frame(s, -50).index)
    }

    @Test fun cameraEasesFromStartToEnd() {
        assertEquals(0.2f, Cinematic.frame(s, 0).cam.cx, 1e-4f)
        assertEquals(0.5f, Cinematic.frame(s, 500).cam.cx, 1e-3f)
        assertEquals(0.8f, Cinematic.frame(s, 999).cam.cx, 1e-2f)
        // Smooth: never outside the two ends.
        for (t in 0L..999L step 7) { val cx = Cinematic.frame(s, t).cam.cx; assertTrue(cx in 0.2f..0.8001f) }
    }

    @Test fun fadeMixesWithThePreviousShotOnly() {
        val f = Cinematic.frame(s, 1000 + 100)
        assertEquals(0, f.prev); assertTrue(f.mix in 0f..0.5f)
        val g = Cinematic.frame(s, 1000L + Cinematic.ENTER_MS + 10)
        assertEquals(-1, g.prev); assertEquals(1f, g.mix, 0f)
        // A cut has no previous picture, and the first shot never has one.
        assertEquals(-1, Cinematic.frame(s, 10).prev)
        assertEquals(-1, Cinematic.frame(s, 3010).prev)
    }

    @Test fun impactFlashesAndShakesThenSettles() {
        val f = Cinematic.frame(s, 3000 + 20)
        assertTrue(f.flash > 0.5f)
        assertTrue(f.shakeX != 0f || f.shakeY != 0f)
        val g = Cinematic.frame(s, 3000L + Cinematic.SHAKE_MS + 1)
        assertEquals(0f, g.flash, 0f); assertEquals(0f, g.shakeX, 0f); assertEquals(0f, g.shakeY, 0f)
        assertEquals(0f, Cinematic.frame(s, 1500).flash, 0f)
    }

    @Test fun captionTypesThenStaysWhole() {
        assertEquals(0, Cinematic.frame(s, 0).chars)
        val mid = Cinematic.frame(s, (Cinematic.TYPE_DELAY_MS + 100).toLong()).chars
        assertTrue(mid in 1 until a.caption!!.length)
        assertEquals(a.caption!!.length, Cinematic.frame(s, 999).chars)
        assertEquals(0, Cinematic.frame(s, 1500).chars)
    }

    @Test fun bubbleFadesInAndOut() {
        assertEquals(0f, Cinematic.frame(s, 3000 + 100).bubbleAlpha, 0f)
        val long = Cinematic.Script("l", listOf(c.copy(ms = 3000)))
        assertEquals(1f, Cinematic.frame(long, Cinematic.BUBBLE_IN_MS + Cinematic.BUBBLE_FADE_MS + 10L).bubbleAlpha, 0f)
        assertTrue(Cinematic.frame(long, 2999).bubbleAlpha < 0.1f)
        assertTrue(Cinematic.frame(s, 3999).bubbleAlpha < 0.1f)
        assertEquals(0f, Cinematic.frame(s, 500).bubbleAlpha, 0f)
    }

    @Test fun letterboxSlidesInAndOut() {
        assertEquals(0f, Cinematic.frame(s, 0).letterbox, 0f)
        assertEquals(1f, Cinematic.frame(s, 2000).letterbox, 0f)
        assertEquals(0f, Cinematic.frame(s, s.totalMs).letterbox, 0f)
    }

    @Test fun stillShowsEverythingWithoutMovement() {
        for (i in s.shots.indices) {
            val f = Cinematic.still(s, i)
            assertTrue(f.still); assertEquals(1f, f.mix, 0f); assertEquals(0f, f.flash, 0f)
            assertEquals(0f, f.shakeX, 0f); assertEquals(0f, f.shakeY, 0f); assertEquals(-1, f.prev)
            assertEquals(s.shots[i].caption?.length ?: 0, f.chars)
            assertFalse(f.done)
        }
        assertEquals(2, Cinematic.still(s, 99).index)
        // The still camera is the middle of the move.
        assertEquals(0.5f, Cinematic.still(s, 0).cam.cx, 1e-4f)
    }

    @Test fun tapJumpsToTheNextShotThenTheEnd() {
        assertEquals(1000L, Cinematic.nextShotStart(s, 10))
        assertEquals(3000L, Cinematic.nextShotStart(s, 1500))
        assertEquals(s.totalMs, Cinematic.nextShotStart(s, 3500))
    }

    @Test fun cropStaysInsideThePictureForEveryCamera() {
        val sizes = listOf(900 to 600, 600 to 900, 300 to 300)
        val screens = listOf(720f to 1440f, 1080f to 2400f, 1440f to 720f)
        for ((iw, ih) in sizes) for ((w, h) in screens) for (cx in listOf(-1f, 0f, 0.3f, 1f, 2f)) for (z in listOf(0.5f, 1f, 1.4f, 3f)) {
            val r = Cinematic.crop(iw, ih, w, h, Cam(cx, cx, z))
            assertTrue(r[0] >= 0 && r[1] >= 0 && r[2] >= 1 && r[3] >= 1)
            assertTrue("x+w inside", r[0] + r[2] <= iw); assertTrue("y+h inside", r[1] + r[3] <= ih)
            // Cover: the crop keeps the screen's shape (within a pixel of rounding) when the picture is big enough.
            if (z >= 1f && r[2] < iw - 1 && r[3] < ih - 1) assertEquals(1f, (r[2].toFloat() / r[3]) / (w / h), 0.03f)
        }
        // Zooming in shows less.
        assertTrue(Cinematic.crop(900, 600, 720f, 1440f, Cam(0.5f, 0.5f, 2f))[3] < Cinematic.crop(900, 600, 720f, 1440f, Cam(0.5f, 0.5f, 1f))[3])
    }

    @Test fun parallaxLayerMovesFurtherThanTheBackground() {
        val l0 = Cinematic.layerCam(a, 0f); val l1 = Cinematic.layerCam(a, 0.5f)
        assertTrue(l1.cx - l0.cx > (a.to.cx - a.from.cx) * 0.5f)
        assertTrue(Cinematic.layerCam(a, 1f).cx <= 1f)
    }

    @Test fun particlesAreFixedAndOnScreen() {
        for (fx in Fx.entries) for (i in 0 until Cinematic.count(fx)) for (t in listOf(0f, 0.4f, 3.3f, 40f)) {
            val p = Cinematic.particle(fx, 7, i, t)
            assertEquals(p, Cinematic.particle(fx, 7, i, t))
            assertTrue(p.alpha in 0f..1f)
            if (fx != Fx.SPARKS && fx != Fx.NONE) assertTrue("$fx on screen", p.x in 0f..1f && p.y in 0f..1f)
        }
        // Sparks are a short burst: gone after a second.
        assertTrue((0 until Cinematic.count(Fx.SPARKS)).all { Cinematic.particle(Fx.SPARKS, 1, it, 1.2f).alpha == 0f })
        assertEquals(0, Cinematic.count(Fx.NONE))
        for (i in 0 until 50) assertTrue(Cinematic.hash(3, i, 1) in 0f..1f)
    }

    // ---------------------------------------------------------------- the step-up reveal (D254) on the real Vault rules
    private fun vault(state: String, level: Int) = Vault.put(RewardVault(Vault.VERSION),
        VaultEntry("vault:x", "x", "kill", 0, state, level, "Wraps", "Legendary", Rarity.LEGENDARY.name, big = true))

    @Test fun revealStartsAtItsLevelAndStepsUpToFull() {
        val v = vault(Vault.READY, Vault.HINT)
        assertEquals(Vault.HINT, RevealSteps.start(v.entries[0]))
        assertEquals(Vault.PREVIEW, RevealSteps.next(Vault.HINT))
        assertEquals(Vault.FULL, RevealSteps.next(Vault.PREVIEW))
        assertEquals(Vault.FULL, RevealSteps.next(Vault.FULL))
        assertEquals(Vault.SECRET, RevealSteps.start(vault(Vault.READY, Vault.SECRET).entries[0]))
    }

    @Test fun revealedOnlyWhenFullIsShown() {
        val v = vault(Vault.READY, Vault.SECRET)
        // Interrupted before Full: still ready, shows again.
        for (l in Vault.SECRET until Vault.FULL) assertEquals(Vault.READY, RevealSteps.afterShown(v, "vault:x", l).entries[0].state)
        val after = RevealSteps.afterShown(v, "vault:x", Vault.FULL)
        assertEquals(Vault.REVEALED, after.entries[0].state)
        // Revealing twice changes nothing; a revealed line opens straight at Full.
        assertEquals(after, RevealSteps.afterShown(after, "vault:x", Vault.FULL))
        assertEquals(Vault.FULL, RevealSteps.start(after.entries[0]))
        // Only the line itself changes: the reward fields are untouched (viewing never pays or takes).
        assertEquals(v.entries[0].copy(state = Vault.REVEALED), after.entries[0])
        assertEquals(Vault.REVEALED, RevealSteps.revealAll(v).entries[0].state)
    }

    @Test fun waitingAndRevokedLinesNeverOpen() {
        assertNull(RevealSteps.start(vault(Vault.WAITING, Vault.PREVIEW).entries[0]))
        val revoked = Vault.revoke(vault(Vault.READY, Vault.HINT), setOf("x"))
        assertNull(RevealSteps.start(revoked.entries[0]))
        assertEquals(Vault.REVOKED, RevealSteps.afterShown(revoked, "vault:x", Vault.FULL).entries[0].state)
    }

    // ---------------------------------------------------------------- reader rails
    @Test fun lockedChaptersAreOnlyCounted() {
        val rows = ReaderList.rows(listOf(
            ReaderList.Chapter("3", 3, "Third", true), ReaderList.Chapter("1", 1, "First", true),
            ReaderList.Chapter("9", 4, "SECRET NAME", false), ReaderList.Chapter("8", 5, "SECRET OTHER", false),
        ))
        assertEquals(listOf("Chapter 1 · First", "Chapter 3 · Third", "2 more chapters to unlock"), rows.map { it.label })
        assertNull(rows.last().id)
        assertTrue(rows.none { "SECRET" in it.label })
        assertEquals("1 more chapter to unlock", ReaderList.rows(listOf(ReaderList.Chapter("x", 1, "Q", false))).single().label)
        assertTrue(ReaderList.rows(emptyList()).isEmpty())
    }

    @Test fun proofChaptersAndSceneLeakNothingLocked() {
        val rows = ReaderList.rows(CinematicProof.chapters)
        assertTrue(rows.none { CinematicProof.LOCKED_MARK in it.label })
        for (sh in CinematicProof.scene.shots) {
            val text = listOfNotNull(sh.alt, sh.caption, sh.title, sh.bubble?.text, sh.bubble?.speaker).joinToString()
            assertFalse(CinematicProof.LOCKED_MARK in text)
        }
        assertFalse(CinematicProof.novel.any { CinematicProof.LOCKED_MARK in it })
    }

    // ---------------------------------------------------------------- the proof's situation rule
    @Test fun carAndBedtimeAlwaysWait() {
        for (real in CelebrationStyle.entries) for (off in listOf(true, false)) for (still in listOf(true, false)) {
            assertEquals(Show.WAIT, CinematicProof.show(Situation.CAR, real, off, still))
            assertEquals(Show.WAIT, CinematicProof.show(Situation.BEDTIME, real, off, still))
        }
    }

    @Test fun autoFollowsTheAppsCelebrationRuleAndStillOnlyCalms() {
        assertEquals(Show.WAIT, CinematicProof.show(Situation.AUTO, CelebrationStyle.WAIT, false, false))
        assertEquals(Show.STILL, CinematicProof.show(Situation.AUTO, CelebrationStyle.QUIET, false, false))
        assertEquals(Show.FULL, CinematicProof.show(Situation.AUTO, CelebrationStyle.FULL, false, false))
        assertEquals(Show.STILL, CinematicProof.show(Situation.AUTO, CelebrationStyle.FULL, false, true))
        assertEquals(Show.FULL, CinematicProof.show(Situation.DAY, CelebrationStyle.WAIT, false, false))
        // Remove animations always wins over the daytime override.
        assertEquals(Show.STILL, CinematicProof.show(Situation.DAY, CelebrationStyle.FULL, true, false))
        assertEquals(Show.STILL, CinematicProof.show(Situation.DAY, CelebrationStyle.FULL, false, true))
        // Daytime ignores only the clock: real driving still waits, the app's Motion setting below Full still calms it.
        assertEquals(Show.WAIT, CinematicProof.show(Situation.DAY, CelebrationStyle.WAIT, false, false, driving = true))
        assertEquals(Show.STILL, CinematicProof.show(Situation.DAY, CelebrationStyle.FULL, false, false, motionFull = false))
    }

    @Test fun pageOnlyInHobbiesTestAndPicturesExist() {
        assertEquals("cinema", SettingsRoutes.pageKey("cinema", isTest = true, workshopOn = false))
        assertNull(SettingsRoutes.pageKey("cinema", isTest = false, workshopOn = true))
        assertFalse(SettingsRoutes.allowedRoute("settings/cinema", isTest = false, workshopOn = true))
        val root = listOf(File("src"), File("app/src")).first { it.isDirectory }
        val dir = File(root, "debug/assets/" + CinematicProof.DIR)
        val keys = CinematicProof.scene.shots.flatMap { listOfNotNull(it.picture, it.layer) } + CinematicProof.REWARD_PICTURE
        for (k in keys) assertTrue("$k.webp exists", File(dir, "$k.webp").isFile)
        // The manga reader has exactly one picture that is "on its way" (no file), to show the missing-art frame.
        assertEquals(1, CinematicProof.mangaOrder.count { !File(dir, "$it.webp").isFile })
        assertNotNull(CinematicProof.mangaOrder.firstOrNull { it == CinematicProof.PENDING })
        // Never in the real app's own assets.
        assertFalse(File(root, "main/assets/" + CinematicProof.DIR).exists())
    }
}
