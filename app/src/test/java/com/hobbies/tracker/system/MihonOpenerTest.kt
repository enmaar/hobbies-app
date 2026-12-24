package com.hobbies.tracker.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** D974: the helper taps only Mihon's own Resume / Start button, never a chapter or title that contains the word. */
class MihonOpenerTest {
    @Test fun resumeAndStartInPhoneLanguages() {
        // Mihon's action_resume / action_start in en, nl, de, fr, es, it, pt-BR (checked in its string files 2026-12-24).
        listOf(
            "Resume", "Start", "Hervatten", "Beginnen", "Fortfahren", "Starten", "Reprendre", "Commencer",
            "Reanudar", "Empezar", "Riprendi", "Inizia", "Retomar", "Iniciar", "RESUME", " Start ",
        )
            .forEach { assertTrue(it, MihonOpener.isResumeLabel(it)) }
    }

    @Test fun neverAChapterOrTitle() {
        listOf(null, "", "Chapter 12: A fresh start", "Resume reading", "Restart", "Starting over", "Vol.1 Ch.1 Start")
            .forEach { assertFalse(it.toString(), MihonOpener.isResumeLabel(it)) }
    }

    @Test fun onlyTheButtonSpotLowerRight() {
        // 1080 x 2340 phone: the round button sits low and to the right; chapter rows start at the left edge.
        assertTrue(MihonOpener.inResumeSpot(700, 2000, 1080, 2340))
        assertFalse(MihonOpener.inResumeSpot(40, 2000, 1080, 2340))   // a chapter row
        assertFalse(MihonOpener.inResumeSpot(700, 600, 1080, 2340))   // the top of the page
    }
}
