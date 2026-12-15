package com.hobbies.tracker.ui.screens

import android.graphics.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.rpg.BodyPlan
import com.hobbies.tracker.rpg.CompanionAction
import com.hobbies.tracker.rpg.CompanionPainter
import com.hobbies.tracker.rpg.CompanionRig
import com.hobbies.tracker.rpg.LivingScene
import com.hobbies.tracker.ui.theme.C

/**
 * P5-08p rig proof (D217, owner card D222): two companions (a four-legged one and a bird) beside the hero in the living
 * Hero scene, Hobbies Test only, in memory only (never saved, never in a backup or sync, nothing paid or sent). The
 * chips under the scene pick the action, the number of forms and the form, and play the local evolution clip, so the
 * owner can judge the puppet look and the form count on the phone. The real app never draws them.
 */
object CompanionProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST
    /** Two fixed creatures, so every screenshot and test shows the same pair. */
    const val SEED_QUAD = 20261215L
    const val SEED_BIRD = 8L
    val looks = mapOf(BodyPlan.QUAD to CompanionRig.look(SEED_QUAD), BodyPlan.BIRD to CompanionRig.look(SEED_BIRD))

    var on by mutableStateOf(true)
    var action by mutableStateOf(CompanionAction.IDLE)
    var forms by mutableIntStateOf(4)
    var form by mutableIntStateOf(0)
    /** The form an evolution clip starts from, and its start in motion time (set on the first frame after Evolve). */
    @Volatile private var clipFrom: Int = -1
    @Volatile private var clipStartT: Float = Float.NaN
    @Volatile private var clipPending = false

    /** Hobbies Test hook: frames painted with companions, clips started and finished, the last pose's leg and wing turn. */
    @Volatile var frames: Long = 0; private set
    @Volatile var clipsStarted: Int = 0; private set
    @Volatile var clipsDone: Int = 0; private set
    @Volatile var lastPose: String = "none"; private set
    @Volatile var lastClip: String = "none"; private set

    val active: Boolean get() = allowed && on

    fun pickForms(n: Int) { forms = n.coerceIn(CompanionRig.FORM_COUNTS.first(), CompanionRig.FORM_COUNTS.last()); form = form.coerceAtMost(forms - 1); cancelClip() }
    fun pickForm(i: Int) { form = i.coerceIn(0, forms - 1); cancelClip() }

    /** Next form with the local clip; tapping again while it plays skips it (D217: skippable). Final form: back to start. */
    fun evolve() {
        if (clipFrom >= 0) { cancelClip(); return }
        if (form >= forms - 1) { form = 0; return }
        clipFrom = form; form += 1; clipPending = true; clipsStarted++
    }

    private fun cancelClip() { if (clipFrom >= 0) clipsDone++; clipFrom = -1; clipPending = false; clipStartT = Float.NaN }

    /** Paints both companions at motion time [t]; [still] = Motion Off / Remove animations (no clip, one pose). */
    fun paint(c: Canvas, st: LivingScene.Stage, t: Float, still: Boolean) {
        val shape = CompanionRig.form(form, forms)
        var clip: CompanionRig.Clip? = null
        if (clipFrom >= 0) {
            if (still) cancelClip()
            else {
                if (clipPending) { clipStartT = t; clipPending = false }
                val k = CompanionRig.clip(t - clipStartT)
                if (k.done) cancelClip() else clip = k
            }
        }
        val from = if (clip != null) CompanionRig.form(clipFrom, forms) else null
        val unit = st.heroH * 0.34f
        val quad = CompanionRig.pose(BodyPlan.QUAD, action, t)
        val bird = CompanionRig.pose(BodyPlan.BIRD, action, t + 1.3f)
        CompanionPainter.draw(c, looks.getValue(BodyPlan.QUAD), BodyPlan.QUAD, shape, quad, st.feetX - st.heroH * 0.62f, st.feetY, unit, st.lightLeft, clip, from)
        CompanionPainter.draw(c, looks.getValue(BodyPlan.BIRD), BodyPlan.BIRD, shape, bird, st.feetX + st.heroH * 0.55f, st.feetY, unit * 0.85f, st.lightLeft, clip, from)
        frames++
        lastPose = String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.2f", quad.turn[com.hobbies.tracker.rpg.Part.LEG_FRONT_NEAR] ?: 0f, bird.turn[com.hobbies.tracker.rpg.Part.WING_NEAR] ?: 0f, quad.dx)
        lastClip = clip?.let { String.format(java.util.Locale.ROOT, "glow=%.2f,mix=%.2f", it.glow, it.mix) } ?: "none"
    }
}

/** Hobbies Test only: the companion proof's chips (under the motion test chips). Nothing is saved. */
@Composable
internal fun CompanionProofPicker() {
    if (!CompanionProof.allowed) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Companions", color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.width(8.dp))
        Chip(if (CompanionProof.on) "Shown" else "Hidden", CompanionProof.on) { CompanionProof.on = !CompanionProof.on }
        CompanionAction.entries.forEach { a -> Chip(a.label, CompanionProof.action == a) { CompanionProof.action = a } }
        Spacer(Modifier.width(10.dp))
        CompanionRig.FORM_COUNTS.forEach { n -> Chip("$n forms", CompanionProof.forms == n) { CompanionProof.pickForms(n) } }
        Spacer(Modifier.width(10.dp))
        Chip("Form ${CompanionProof.form + 1} of ${CompanionProof.forms}", false) { CompanionProof.pickForm((CompanionProof.form + 1) % CompanionProof.forms) }
        Chip("Evolve", false) { CompanionProof.evolve() }
    }
}
