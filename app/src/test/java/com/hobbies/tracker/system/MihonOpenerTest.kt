package com.hobbies.tracker.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** D974: the helper taps only Mihon's own Resume / Start button, never a chapter or title that contains the word. */
class MihonOpenerTest {
    @Test fun resumeAndStartInPhoneLanguages() {
        listOf("Resume", "Start", "Hervatten", "Beginnen", "Fortfahren", "Reprendre", "RESUME", " Start ")
            .forEach { assertTrue(it, MihonOpener.isResumeLabel(it)) }
    }

    @Test fun neverAChapterOrTitle() {
        listOf(null, "", "Chapter 12: A fresh start", "Resume reading", "Restart", "Starting over", "Vol.1 Ch.1 Start")
            .forEach { assertFalse(it.toString(), MihonOpener.isResumeLabel(it)) }
    }
}
