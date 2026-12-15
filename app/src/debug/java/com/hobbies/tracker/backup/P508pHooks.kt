package com.hobbies.tracker.backup

import com.hobbies.tracker.rpg.CompanionAction
import com.hobbies.tracker.rpg.CompanionPainter
import com.hobbies.tracker.ui.screens.CompanionProof

/**
 * P5-08p rig proof (D217), Hobbies Test only: the companions beside the hero in the living scene. KEY=value lines.
 *   test_p508p get                                   : ALLOWED, ON, PAINTED, ART_READY, PAINTED_SHOWN, ACTION, FORMS, FORM, FRAMES, PIECES, POSE, CLIP, CLIPS_STARTED, CLIPS_DONE,
 *                                                      CLIP_RUNNING, REACH (both companions' outer edges as fractions of the picture width).
 *   test_p508p set:on=1|0,painted=1|0,action=WALK,forms=3|4|5,form=0..4 : the same in-memory choice the chips make (nothing saved).
 *   test_p508p evolve                                : the Evolve chip (next form with the local clip; again = skip).
 *   test_p508p probe                                 : Evolve, then the clip 1 s later (MID_CLIP), read inside the app.
 *   test_p508p skip                                  : Evolve, 0.8 s of the clip (MID_CLIP), then Evolve again (= skip).
 */
object P508pHooks {
    /** The proof's state is changed on the main thread, between frames (review M1). */
    suspend fun step(arg: String, out: StringBuilder) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        if (arg == "probe") {
            // Evolve, then read the clip 1 s later inside the app (the hook round trip itself can take longer than the clip).
            CompanionProof.evolve()
            kotlinx.coroutines.delay(1000)
            out.append("MID_CLIP=").append(CompanionProof.lastClip).append('\n')
        }
        if (arg == "skip") {
            // Evolve, let the clip play for 0.8 s (frames keep drawing: delay suspends, it doesn't block), then Evolve again.
            CompanionProof.evolve()
            kotlinx.coroutines.delay(800)
            out.append("MID_CLIP=").append(CompanionProof.lastClip).append('\n')
            CompanionProof.evolve()
        }
        stepOnMain(arg, out)
    }

    private fun stepOnMain(arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        if (arg.startsWith("set:")) {
            arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) {
                    "on" -> CompanionProof.on = v == "1"
                    "painted" -> CompanionProof.painted = v == "1"
                    "action" -> CompanionProof.action = CompanionAction.valueOf(v)
                    "forms" -> CompanionProof.pickForms(v.toInt())
                    "form" -> CompanionProof.pickForm(v.toInt())
                }
            }
        }
        if (arg == "evolve") CompanionProof.evolve()
        line("ALLOWED", CompanionProof.allowed)
        line("ON", CompanionProof.on)
        line("PAINTED", CompanionProof.painted)
        line("ART_READY", com.hobbies.tracker.rpg.CompanionArt.ready)
        line("PAINTED_SHOWN", CompanionProof.lastPainted)
        line("ACTION", CompanionProof.action)
        line("FORMS", CompanionProof.forms)
        line("FORM", CompanionProof.form)
        line("FRAMES", CompanionProof.frames)
        line("PIECES", CompanionPainter.piecesDrawn)
        line("POSE", CompanionProof.lastPose)
        line("CLIP", CompanionProof.lastClip)
        line("CLIPS_STARTED", CompanionProof.clipsStarted)
        line("CLIPS_DONE", CompanionProof.clipsDone)
        line("CLIP_RUNNING", CompanionProof.clipRunning)
        line("REACH", CompanionProof.lastReach)
    }
}
