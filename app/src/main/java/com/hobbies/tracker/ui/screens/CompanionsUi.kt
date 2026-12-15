package com.hobbies.tracker.ui.screens

import android.graphics.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.rpg.CompanionAction
import com.hobbies.tracker.rpg.CompanionPainter
import com.hobbies.tracker.rpg.CompanionRec
import com.hobbies.tracker.rpg.CompanionRig
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.LivingScene
import com.hobbies.tracker.rpg.SceneMotion
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * P5-08a (D217): the real companions in the living Hero scene. [shown] is set by the Hero screen (the companions with the
 * hero, newest activity first); at most [Companions.ON_SCREEN] stand around the hero at once and the rest rotate in. The
 * local creature is drawn (free, D221; paid pieces are P5-08b). Night: they sleep (D188). Driving: one still pose (D187).
 * Motion Off / Remove animations: one still pose. The frame loop belongs to the scene, so it stops off screen.
 */
object CompanionScene {
    @Volatile var shown: List<CompanionRec> = emptyList()
    @Volatile var driving: Boolean = false
    /** Hobbies Test hook: frames painted with real companions, which ones stood in the last frame, the last action. */
    @Volatile var frames: Long = 0; private set
    @Volatile var lastDrawn: String = "none"; private set
    @Volatile var lastAction: String = "none"; private set
    @Volatile var lastPose: String = "none"; private set

    private val OFFSETS = floatArrayOf(0.45f, 0.95f, -0.6f)

    fun paint(c: Canvas, st: LivingScene.Stage, t: Float, still: Boolean) {
        val list = shown
        if (list.isEmpty()) return
        val night = com.hobbies.tracker.system.QuietHours.isQuiet()
        val frozen = still || driving
        val range = Companions.rotation(list.size, t)
        val unit = st.heroH * 0.34f
        val drawn = StringBuilder()
        for ((slot, k) in range.withIndex()) {
            val comp = list[k]
            val plan = Companions.plan(comp)
            val u = if (plan == com.hobbies.tracker.rpg.BodyPlan.BIRD) unit * 0.85f else unit
            val x = CompanionRig.place(st.feetX, st.heroH, OFFSETS[slot % OFFSETS.size], st.w, u)
            val base = if (slot % 2 == 0) CompanionAction.IDLE else CompanionAction.WALK
            val action = Companions.action(night, base)
            val tt = if (frozen) 0f else t + slot * 1.3f
            val pose = CompanionRig.pose(plan, action, tt)
            CompanionPainter.draw(c, CompanionRig.look(comp.seed), plan, CompanionRig.form(comp.form, comp.forms), pose, x, st.feetY, u, st.lightLeft)
            if (drawn.isNotEmpty()) drawn.append('|')
            drawn.append(comp.id).append(":f").append(comp.form)
            if (slot == 0) {
                lastAction = action.name
                lastPose = String.format(java.util.Locale.ROOT, "%.1f,%.3f,%.3f", pose.turn[com.hobbies.tracker.rpg.Part.LEG_FRONT_NEAR] ?: pose.turn[com.hobbies.tracker.rpg.Part.WING_NEAR] ?: 0f, pose.dx, pose.dy)
            }
        }
        lastDrawn = drawn.toString()
        frames++
    }
}

/** P5-08a: the small line under the Hero card: who walks with the hero, "+N" more, and a waiting evolution. */
@Composable
internal fun CompanionLine(sr: com.hobbies.tracker.rpg.StableRewards, items: List<Item>, calm: Boolean, open: () -> Unit) {
    if (!Companions.active(sr)) return
    val with = remember(sr.companions, items) { Companions.withHero(sr, items) }
    if (with.isEmpty()) return
    val names = with.take(Companions.ON_SCREEN).joinToString(", ") { it.first.name }
    val more = with.size - Companions.ON_SCREEN
    val waiting = with.firstOrNull { Companions.pendingClips(it.first).isNotEmpty() }?.first
    val text = when {
        waiting != null && !calm -> "✨ ${waiting.name} reached a new form. Watch it in Companions."
        more > 0 -> "🐾 $names and +$more more walk with you."
        else -> "🐾 $names ${if (with.size == 1) "walks" else "walk"} with you."
    }
    Text(text, color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp).clickable(onClickLabel = "Open companions", onClick = open))
}

/**
 * P5-08a: the Companions part of the Hero screen: every companion (the full list behind "+N"), its form, history, name and
 * signature move; a waiting evolution clip plays here when the moment is calm enough to show it. Display only.
 */
@Composable
internal fun CompanionsCard(sr: com.hobbies.tracker.rpg.StableRewards, items: List<Item>, state: AppState, prefs: Settings, readOnly: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    if (!Companions.active(sr)) {
        Section("🐾 Companions") { Text("Your companions arrive after the next reward round.", color = C.Muted, fontSize = 13.sp) }
        return
    }
    val byId = remember(items) { items.associateBy { it.id } }
    val with = remember(sr.companions, items) { Companions.withHero(sr, items) }
    val sanctuary = remember(sr.companions, items) {
        sr.companions.values.filter { Companions.where(it, byId[it.item]) == Companions.Where.SANCTUARY }.sortedByDescending { byId[it.item]?.finishedAt ?: 0L }
    }
    val calm = HeroCreator.calm(prefs)
    var renaming by remember { mutableStateOf<CompanionRec?>(null) }
    fun write(f: (com.hobbies.tracker.rpg.StableRewards) -> com.hobbies.tracker.rpg.StableRewards?) = scope.launch {
        val r = ctx.rpgStore.changeCompanions(ctx.rpgStore.identityToken(), f)
        HeroCreator.words(r)?.let { state.toast(it) }
    }
    Section("🐾 Companions") {
        Text("Every title you start brings its own companion. It grows as you go, and its last form comes only when you truly finish. Companions never change gold, XP or rewards.", color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        if (with.isEmpty() && sanctuary.isEmpty()) Text("No companions yet. Start a title and one joins you.", color = C.Muted, fontSize = 13.sp)
        if (with.isNotEmpty()) Text("With you (${with.size})", color = C.Text, fontWeight = FontWeight.Bold)
        with.forEach { (c, i) ->
            CompanionRow(c, i, calm, readOnly, onRename = { renaming = c }) { ids -> write { Companions.markShown(it, ids) } }
        }
        if (sanctuary.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Sanctuary (${sanctuary.size})", color = C.Text, fontWeight = FontWeight.Bold)
            Text("Companions of finished titles rest here in their final form.", color = C.Muted, fontSize = 12.sp)
            sanctuary.forEach { c -> CompanionRow(c, byId[c.item], calm, readOnly, onRename = { renaming = c }) { ids -> write { Companions.markShown(it, ids) } } }
        }
    }
    renaming?.let { c ->
        var text by remember(c.id) { mutableStateOf(c.name) }
        val clean = Companions.cleanName(text)
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename ${c.name}") },
            text = { OutlinedTextField(text, { text = it.take(Companions.NAME_MAX) }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton({ renaming = null; write { Companions.rename(it, c.item, text) } }, enabled = clean != null && !readOnly) { Text("Save") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CompanionRow(c: CompanionRec, item: Item?, calm: Boolean, readOnly: Boolean, onRename: () -> Unit, onClipsShown: (Set<String>) -> Unit) {
    val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
    val pending = Companions.pendingClips(c)
    val still = motion == MotionLevel.OFF
    val canPlay = pending.isNotEmpty() && !readOnly && Companions.clipMayPlay(driving = calm, night = calm, still = still)
    var signature by remember(c.id) { mutableStateOf(0) }
    Surface(shape = RoundedCornerShape(16.dp), color = C.Surface2, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(120.dp).height(96.dp)) {
                    CompanionView(c, motion, night = calm, signature = signature, clipFrom = if (canPlay) pending.first().form - 1 else -1) {
                        if (canPlay) onClipsShown(pending.map { it.id }.toSet())
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, color = C.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("Form ${c.form + 1} of ${c.forms}" + (item?.let { " · ${it.title}" } ?: ""), color = C.Muted, fontSize = 12.sp)
                    if (c.legacy) Text("Joined from a title you finished earlier.", color = C.Muted, fontSize = 12.sp)
                    if (pending.isNotEmpty() && !canPlay) Text("✨ A new form is waiting. It shows at a calmer moment.", color = C.Muted, fontSize = 12.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({ signature++ }, enabled = !still) { Text("Signature move") }
                TextButton(onRename, enabled = !readOnly) { Text("Rename") }
                TextButton({}, enabled = false) { Text("Talk (later)") }
            }
            val df = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
            c.evos.forEach { e ->
                Text("Form ${e.form + 1}: " + (if (e.base) "already reached when ${c.name} joined" else "reached ${df.format(Date(e.at))}"), color = C.Muted, fontSize = 11.sp)
            }
        }
    }
}

/**
 * One companion drawn on its own (the Companions list): idle, a signature move after [signature] changes, and the local
 * evolution clip from form [clipFrom] when >= 0 (about 3 s; tapping the picture skips it). [onClipDone] once it ends.
 */
@Composable
internal fun CompanionView(c: CompanionRec, motion: MotionLevel, night: Boolean, signature: Int, clipFrom: Int, onClipDone: () -> Unit) {
    val speed = when (motion) { MotionLevel.FULL -> 1f; MotionLevel.CALM -> 0.5f; MotionLevel.OFF -> 0f }
    var t by remember { mutableFloatStateOf(0f) }
    var sigAt by remember(c.id) { mutableFloatStateOf(-99f) }
    var clipAt by remember(c.id, clipFrom) { mutableFloatStateOf(Float.NaN) }
    var clipDone by remember(c.id, clipFrom) { mutableStateOf(false) }
    LaunchedEffect(signature) { if (signature > 0) sigAt = t }
    LaunchedEffect(speed) {
        if (speed == 0f) return@LaunchedEffect
        var last = 0L
        var clock = t
        while (true) {
            withFrameNanos { now ->
                if (SceneMotion.frameDue(now, last)) {
                    if (last != 0L) clock += (now - last) / 1_000_000_000f * speed
                    last = now
                    t = clock
                }
            }
            kotlinx.coroutines.delay(SceneMotion.FRAME_SLEEP_MS)
        }
    }
    val plan = Companions.plan(c)
    val look = remember(c.seed) { CompanionRig.look(c.seed) }
    val playing = clipFrom >= 0 && !clipDone && speed > 0f
    LaunchedEffect(playing, t) {
        if (!playing) return@LaunchedEffect
        if (clipAt.isNaN()) clipAt = t
        if (CompanionRig.clip(t - clipAt).done) { clipDone = true; onClipDone() }
    }
    val skip = Modifier.semantics { contentDescription = "${c.name}, form ${c.form + 1} of ${c.forms}" }
        .then(if (playing) Modifier.clickable(onClickLabel = "Skip") { clipDone = true; onClipDone() } else Modifier)
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize().then(skip)) {
        val time = t
        val action = when {
            night -> CompanionAction.SLEEP
            time - sigAt in 0f..2.4f -> CompanionAction.SIGNATURE
            else -> CompanionAction.IDLE
        }
        val pose = CompanionRig.pose(plan, action, if (speed == 0f) 0f else time)
        val clip = if (playing && !clipAt.isNaN()) CompanionRig.clip(time - clipAt).takeIf { !it.done } else null
        val unit = size.height * 0.62f
        drawIntoCanvas { cv ->
            CompanionPainter.draw(cv.nativeCanvas, look, plan, CompanionRig.form(c.form, c.forms), pose, size.width / 2f, size.height * 0.92f, unit, true,
                clip, if (clip != null) CompanionRig.form(clipFrom.coerceIn(0, c.forms - 1), c.forms) else null)
        }
    }
}
