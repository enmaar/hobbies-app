package com.hobbies.tracker.backup

import com.hobbies.tracker.rpg.CompanionAction
import com.hobbies.tracker.rpg.CompanionPainter
import com.hobbies.tracker.ui.screens.CompanionProof

/**
 * P5-08p rig proof (D217), Hobbies Test only: the companions beside the hero in the living scene. KEY=value lines.
 *   test_p508p get                                   : ALLOWED, ON, ACTION, FORMS, FORM, FRAMES, PIECES, POSE, CLIP, CLIPS_STARTED, CLIPS_DONE.
 *   test_p508p set:on=1|0,action=WALK,forms=3|4|5,form=0..4 : the same in-memory choice the chips make (nothing saved).
 *   test_p508p evolve                                : the Evolve chip (next form with the local clip; again = skip).
 */
object P508pHooks {
    fun step(arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.startsWith("set:")) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    "on" -> CompanionProof.on = v == "1"
                    "action" -> CompanionProof.action = CompanionAction.valueOf(v)
                    "forms" -> CompanionProof.pickForms(v.toInt())
                    "form" -> CompanionProof.pickForm(v.toInt())
                }
            }
        }
        if (arg == "evolve") CompanionProof.evolve()
        line("ALLOWED", CompanionProof.allowed)
        line("ON", CompanionProof.on)
        line("ACTION", CompanionProof.action)
        line("FORMS", CompanionProof.forms)
        line("FORM", CompanionProof.form)
        line("FRAMES", CompanionProof.frames)
        line("PIECES", CompanionPainter.piecesDrawn)
        line("POSE", CompanionProof.lastPose)
        line("CLIP", CompanionProof.lastClip)
        line("CLIPS_STARTED", CompanionProof.clipsStarted)
        line("CLIPS_DONE", CompanionProof.clipsDone)
    }
}
