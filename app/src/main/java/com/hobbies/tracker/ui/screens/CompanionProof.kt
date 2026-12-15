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
import com.hobbies.tracker.rpg.CompanionArt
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

    /** P5-08a: off by default now that the real companions stand in the scene (the chip still shows the proof pair). */
    var on by mutableStateOf(false)
    /** Painted pieces from the D313 lab run when the Hobbies Test has them; false = the code-drawn pieces. */
    var painted by mutableStateOf(true)
    /** Compose state, so a scene that is not animating (Motion Off) still redraws once the pieces are loaded (review). */
    var artLoaded by mutableStateOf(false); internal set
    val paintedShown: Boolean get() = painted && artLoaded && CompanionArt.ready
    var action by mutableStateOf(CompanionAction.IDLE)
    var forms by mutableIntStateOf(4); private set
    var form by mutableIntStateOf(0); private set
    /**
     * The evolution clip: the form it starts from (-1 = none) and its start in motion time (NaN = starts on the next
     * frame). Changed only on the main thread (the chips, and the test hook switches to it), and [paint] reads each
     * value once per frame (review M1).
     */
    private var clipFrom: Int = -1
    private var clipStartT: Float = Float.NaN

    /** Hobbies Test hook: frames painted with companions, clips started and finished, the last pose's leg and wing turn. */
    @Volatile var frames: Long = 0; private set
    @Volatile var clipsStarted: Int = 0; private set
    @Volatile var clipsDone: Int = 0; private set
    @Volatile var lastPose: String = "none"; private set
    @Volatile var lastClip: String = "none"; private set
    /** Whether the last frame used the painted pieces. */
    @Volatile var lastPainted: Boolean = false; private set
    /** Where the two companions stood in the last frame, as fractions of the picture width (left edge, right edge of reach). */
    @Volatile var lastReach: String = "none"; private set

    val active: Boolean get() = allowed && on

    /** Number of forms (3, 4 or 5); the current form is lowered first so a frame never sees form >= forms. */
    fun pickForms(n: Int) {
        val k = n.coerceIn(CompanionRig.FORM_COUNTS.first(), CompanionRig.FORM_COUNTS.last())
        cancelClip(); form = form.coerceAtMost(k - 1); forms = k
    }
    fun pickForm(i: Int) { cancelClip(); form = i.coerceIn(0, forms - 1) }
    val clipRunning: Boolean get() = clipFrom >= 0

    /** Next form with the local clip; tapping again while it plays skips it (D217: skippable). Final form: back to start. */
    fun evolve() {
        if (clipFrom >= 0) { cancelClip(); return }
        if (form >= forms - 1) { form = 0; return }
        clipStartT = Float.NaN; clipFrom = form; form += 1; clipsStarted++
    }

    private fun cancelClip() { if (clipFrom >= 0) clipsDone++; clipFrom = -1; clipStartT = Float.NaN }

    /**
     * Paints both companions at motion time [t]; [still] = Motion Off / Remove animations (no clip, one pose).
     * The clip runs on motion time, so in calm hours (half speed) it lasts about 6 s instead of 3 s, like all motion.
     */
    fun paint(c: Canvas, st: LivingScene.Stage, t: Float, still: Boolean) {
        val n = forms
        val now = form.coerceIn(0, n - 1)
        var from = clipFrom
        var clip: CompanionRig.Clip? = null
        if (from >= 0) {
            if (still || from >= n) { cancelClip(); from = -1 }
            else {
                // A new clip, or a card rebuilt with its motion clock back at 0 (review F3): start the clip now.
                if (clipStartT.isNaN() || t < clipStartT) clipStartT = t
                val k = CompanionRig.clip(t - clipStartT)
                if (k.done) { cancelClip(); from = -1 } else clip = k
            }
        }
        val shape = CompanionRig.form(now, n)
        val fromShape = if (clip != null) CompanionRig.form(from, n) else null
        val unit = st.heroH * 0.34f
        val birdUnit = unit * 0.85f
        val quadX = CompanionRig.place(st.feetX, st.heroH, 0.45f, st.w, unit)
        val birdX = CompanionRig.place(st.feetX, st.heroH, 0.95f, st.w, birdUnit)
        val quad = CompanionRig.pose(BodyPlan.QUAD, action, t)
        val bird = CompanionRig.pose(BodyPlan.BIRD, action, t + 1.3f)
        val art = paintedShown
        fun pieces(plan: BodyPlan, i: Int) = if (art) CompanionArt.piecesFor(plan, i, n) else null
        CompanionPainter.draw(c, looks.getValue(BodyPlan.QUAD), BodyPlan.QUAD, shape, quad, quadX, st.feetY, unit, st.lightLeft, clip, fromShape,
            pieces(BodyPlan.QUAD, now), if (clip != null) pieces(BodyPlan.QUAD, from) else null)
        CompanionPainter.draw(c, looks.getValue(BodyPlan.BIRD), BodyPlan.BIRD, shape, bird, birdX, st.feetY, birdUnit, st.lightLeft, clip, fromShape,
            pieces(BodyPlan.BIRD, now), if (clip != null) pieces(BodyPlan.BIRD, from) else null)
        lastPainted = art
        frames++
        // Turns plus the body's lift and squash: a jump's crouch and landing move no limb, only the body (smoke JUMP check).
        lastPose = String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.2f,%.3f,%.3f", quad.turn[com.hobbies.tracker.rpg.Part.LEG_FRONT_NEAR] ?: 0f, bird.turn[com.hobbies.tracker.rpg.Part.WING_NEAR] ?: 0f, quad.dx, quad.dy, quad.sy)
        lastClip = clip?.let { String.format(java.util.Locale.ROOT, "glow=%.2f,mix=%.2f", it.glow, it.mix) } ?: "none"
        lastReach = String.format(java.util.Locale.ROOT, "%.3f,%.3f", (quadX - CompanionRig.REACH * unit) / st.w, (birdX + CompanionRig.REACH * birdUnit) / st.w)
    }
}

/** Hobbies Test only: the companion proof's chips (under the motion test chips). Nothing is saved. */
@Composable
internal fun CompanionProofPicker() {
    if (!CompanionProof.allowed) return
    val ctx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    androidx.compose.runtime.LaunchedEffect(Unit) {
        CompanionProof.artLoaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CompanionArt.load(ctx) }
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Companions", color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.width(8.dp))
        Chip(if (CompanionProof.on) "Shown" else "Hidden", CompanionProof.on) { CompanionProof.on = !CompanionProof.on }
        Chip(if (!CompanionProof.painted) "Code" else if (CompanionProof.artLoaded) "Painted" else "Painted (loading)", CompanionProof.painted) { CompanionProof.painted = !CompanionProof.painted }
        CompanionAction.entries.forEach { a -> Chip(a.label, CompanionProof.action == a) { CompanionProof.action = a } }
        Spacer(Modifier.width(10.dp))
        CompanionRig.FORM_COUNTS.forEach { n -> Chip("$n forms", CompanionProof.forms == n) { CompanionProof.pickForms(n) } }
        Spacer(Modifier.width(10.dp))
        Chip("Form ${CompanionProof.form + 1} of ${CompanionProof.forms}", false) { CompanionProof.pickForm((CompanionProof.form + 1) % CompanionProof.forms) }
        Chip("Evolve", false) { CompanionProof.evolve() }
    }
}
