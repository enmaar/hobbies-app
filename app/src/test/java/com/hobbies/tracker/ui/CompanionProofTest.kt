package com.hobbies.tracker.ui

import com.hobbies.tracker.ui.screens.CompanionProof
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P5-08p (D217): the proof's form and evolution-clip state (Evolve, skip, form count), without drawing. */
class CompanionProofTest {
    @Test fun evolve_skip_and_form_count_rules() {
        CompanionProof.pickForms(4); CompanionProof.pickForm(0)
        val started = CompanionProof.clipsStarted; val done = CompanionProof.clipsDone
        CompanionProof.evolve()
        assertEquals(1, CompanionProof.form); assertTrue(CompanionProof.clipRunning)
        assertEquals(started + 1, CompanionProof.clipsStarted)
        // Tapping again while it plays skips the clip and keeps the new form.
        CompanionProof.evolve()
        assertFalse(CompanionProof.clipRunning); assertEquals(1, CompanionProof.form); assertEquals(done + 1, CompanionProof.clipsDone)
        // Fewer forms: the current form is lowered first, never past the last form.
        CompanionProof.pickForm(3); CompanionProof.pickForms(3)
        assertEquals(3, CompanionProof.forms); assertEquals(2, CompanionProof.form)
        // At the final form Evolve goes back to the start, with no clip.
        CompanionProof.evolve()
        assertEquals(0, CompanionProof.form); assertFalse(CompanionProof.clipRunning)
        CompanionProof.pickForms(9); assertEquals(5, CompanionProof.forms)
        CompanionProof.pickForms(1); assertEquals(3, CompanionProof.forms)
        // Changing the form count while a clip plays ends the clip.
        CompanionProof.pickForm(0); CompanionProof.evolve(); assertTrue(CompanionProof.clipRunning)
        CompanionProof.pickForms(4); assertFalse(CompanionProof.clipRunning)
    }
}
