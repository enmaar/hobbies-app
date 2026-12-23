package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.rpg.CompanionRec
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.Expeditions
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.fx.MotionLevel
import androidx.compose.ui.platform.LocalContext

/**
 * The companion animation registry (D850): which supplied animation actor draws a companion. Keyed by an actor id, not by
 * the companion's save record, so a future individual rig or sprite set replaces an entry without touching any save.
 * Today the only supplied actors are the study's three Blender-rendered animals; a real companion uses one only when it
 * matches by name, otherwise it keeps its own art (rig or painted pictures) and is listed as "animation missing".
 */
object MythicActors {
    /** A sprite actor: walk sheet (17 frames: 0–11 walk loop, 12–16 affection forward and back), idle sheet (24), face. */
    data class Sprite(val id: String, val walk: String, val idle: String, val face: String)

    const val FRAME = 224
    const val WALK_FRAMES = 12
    const val AFFECTION_FROM = 12
    const val AFFECTION_FRAMES = 5
    const val IDLE_FRAMES = 24

    /** The study's actors (private art, only in the private test build; never awarded, never a companion). */
    val samples = listOf(
        Sprite("fox", "my_walk0", "my_idle0", "my_face0"),
        Sprite("cat", "my_walk1", "my_idle1", "my_face1"),
        Sprite("rabbit", "my_walk2", "my_idle2", "my_face2"),
    )
    /** The names the study gave its actors (fox Ember, cat Luna, rabbit Pip). */
    val sampleNames = listOf("Ember", "Luna", "Pip")

    /** Explicit actor per companion id (empty today: future rigs are registered here). */
    val byCompanion: Map<String, String> = emptyMap()

    /** The sprite actor for [c], or null = its own art. */
    fun actorFor(c: CompanionRec): Sprite? {
        byCompanion[c.id]?.let { id -> return samples.firstOrNull { it.id == id } }
        val i = sampleNames.indexOfFirst { it.equals(c.name.trim(), ignoreCase = true) }
        return samples.getOrNull(i)
    }

    /** Walk frame at [t] seconds (12 fps loop over frames 0–11). */
    fun walkFrame(t: Float): Int = ((t * 12f).toInt() % WALK_FRAMES + WALK_FRAMES) % WALK_FRAMES
    /** Idle frame at [t] seconds (12 fps loop over 24 frames). */
    fun idleFrame(t: Float): Int = ((t * 12f).toInt() % IDLE_FRAMES + IDLE_FRAMES) % IDLE_FRAMES
    /** Affection frame at [t] seconds since the pet started: 12→16 then back to 12 (10 steps at 10 fps), then null (done). */
    fun affectionFrame(t: Float): Int? {
        val step = (t * 10f).toInt()
        if (t < 0f || step >= AFFECTION_FRAMES * 2) return null
        return AFFECTION_FROM + if (step < AFFECTION_FRAMES) step else AFFECTION_FRAMES * 2 - 1 - step
    }

    /** The 8.4 s portrait loop: walk right 2.8 s, idle 1.4 s, walk back 2.8 s, idle 1.4 s. x in −1..1, facing +1/−1, walking. */
    data class Pose(val x: Float, val facing: Int, val walking: Boolean)
    fun portraitPose(t: Float): Pose {
        val u = ((t % 8.4f) + 8.4f) % 8.4f
        return when {
            u < 2.8f -> Pose(-1f + 2f * MythicMotion.smooth(u / 2.8f), 1, true)
            u < 4.2f -> Pose(1f, 1, false)
            u < 7.0f -> Pose(1f - 2f * MythicMotion.smooth((u - 4.2f) / 2.8f), -1, true)
            else -> Pose(-1f, -1, false)
        }
    }
}

/** The form labels of Companions E: Start, 33 %, 66 %, Finish (D222's four forms; other counts get "Form n"). */
internal fun formLabel(f: Int, forms: Int): String = when {
    forms == 4 -> listOf("Start", "33%", "66%", "Finish")[f]
    f == 0 -> "Start"
    f == forms - 1 -> "Finish"
    else -> "Form ${f + 1}"
}

/**
 * Companions E · Portrait gallery (D850): the companions as four scenic portraits that walk and rest in place, the chosen
 * one's forms (reached forms shown, later ones locked), what unlocks the final form, Expeditions, Keepsakes and Visit
 * Sanctuary. Rename is the pencil; the full list (waiting, memorial, signature moves, evolution clips) is the list icon.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MythicCompanionsScreen(state: AppState, padding: PaddingValues, onBack: () -> Unit, onSanctuary: () -> Unit, onTools: (HeroSection?) -> Unit) {
    val ctx = LocalContext.current
    val data by rememberMythicHero()
    val d = data
    var pickedId by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by rememberSaveable { mutableStateOf(0) }
    val list = remember(d?.st?.stable, d?.snap?.items) {
        val sr = d?.st?.stable ?: return@remember emptyList<Pair<CompanionRec, Item?>>()
        if (!Companions.active(sr)) emptyList() else (Companions.withHero(sr, d.snap.items) + Companions.sanctuary(sr, d.snap.items)).map { it.first to it.second }
    }
    val chosen = list.firstOrNull { it.first.id == pickedId } ?: list.firstOrNull()
    MythicPage("Companions", onBack, actions = {
        if (list.size > 4) MythicIconButton(Icons.AutoMirrored.Outlined.List, "All companions", { onTools(HeroSection.COMPANIONS) })
        if (chosen != null && d != null && !d.readOnly) MythicIconButton(Icons.Outlined.Edit, "Rename ${chosen.first.name}", {
            CompanionRename.who = chosen.first to ctx.rpgStore.identityToken()
        })
    }) { top ->
        val t = LocalMythic.current
        if (d == null) return@MythicPage
        if (CompanionRename.who != null) CompanionRenameDialog(state, d.readOnly)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = top + 6.dp, bottom = padding.calculateBottomPadding() + 16.dp).padding(horizontal = Mythic.SIDE.dp)) {
            if (!Companions.active(d.st.stable) || list.isEmpty()) {
                MythicPanel(Modifier.fillMaxWidth()) {
                    Text(if (!Companions.active(d.st.stable)) "Your companions arrive after the next reward round." else "No companions yet. Start a title and one joins you.", color = t.muted, style = Mythic.body)
                }
                Spacer(Modifier.height(16.dp))
                MythicPrimary("Visit Sanctuary", onSanctuary, Modifier.fillMaxWidth(), icon = Icons.Outlined.Pets)
                return@Column
            }
            val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
            val still = motion == MotionLevel.OFF || com.hobbies.tracker.ui.fx.Motion.driving(d.prefs)
            val idle = remember { mutableStateOf(0f) }
            val sec = if (still) idle else (LocalVi2Clock.current ?: rememberMythicSeconds()) // a still page asks for no frames (big test part 1)
            val enter = MythicMotion.entry()
            list.take(4).chunked(2).forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(Mythic.GAP.dp)) {
                    row.forEachIndexed { c, (rec, _) ->
                        CompanionPortrait(rec, rec.id == chosen?.first?.id, still, sec, (r * 2 + c) * 1.7f, Modifier.weight(1f).mythicEnter(enter, r * 2 + c)) { pickedId = rec.id }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(Mythic.GAP.dp))
            }
            val (c, item) = chosen ?: return@Column
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.name, color = t.text, style = Mythic.h3, modifier = Modifier.weight(1f).semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Form ${c.form + 1} of ${c.forms}", color = t.accent, style = Mythic.small)
            }
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                (0 until c.forms).forEach { f -> FormThumb(c, f, Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                when {
                    c.form >= c.forms - 1 -> "${c.name} reached the final form."
                    item != null -> "Finish ${item.title} to unlock the final form."
                    else -> "The final form comes when its title is truly finished."
                },
                color = t.muted, style = Mythic.small,
            )
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MythicSecondary("Expeditions", { sheet = 1 }, Modifier.weight(1f), icon = Icons.Outlined.Explore)
                MythicSecondary("Keepsakes", { sheet = 2 }, Modifier.weight(1f), icon = Icons.Outlined.Layers)
            }
            Spacer(Modifier.height(Mythic.GAP.dp + 14.dp))
            MythicPrimary("Visit Sanctuary", onSanctuary, Modifier.fillMaxWidth(), icon = Icons.Outlined.Pets)
        }
        if (sheet != 0) ModalBottomSheet(onDismissRequest = { sheet = 0 }, containerColor = t.surface) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val on = Expeditions.on(d.st.stable, Long.MAX_VALUE)
                if (sheet == 1) {
                    Text("Expeditions", color = t.text, style = Mythic.h3)
                    Text("While you really play, read or watch, companions sometimes go exploring and bring back a small gift (at most ${Expeditions.DAILY_CAP} a day).", color = t.muted, style = Mythic.body)
                    val trips = Expeditions.trips(d.st)
                    Text(if (!on) "Expeditions start after the next reward round." else if (trips == 0) "No expedition gifts yet." else "$trips expedition gift${if (trips == 1) "" else "s"} so far.", color = t.text, style = Mythic.bodyBold)
                    chosen?.first?.let { Text(Expeditions.specialty(it).label, color = t.muted, style = Mythic.small) }
                } else {
                    Text("Keepsakes", color = t.text, style = Mythic.h3)
                    val keeps = Expeditions.keepsakes(d.st)
                    if (keeps.isEmpty()) Text("No keepsakes yet. Expedition gifts bring them home.", color = t.muted, style = Mythic.body)
                    keeps.reversed().forEach { Text("• $it", color = t.text, style = Mythic.body) }
                }
                MythicSecondary("All companion details", { sheet = 0; onTools(HeroSection.COMPANIONS) }, Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * One 155 dp scenic portrait: the skin's scene behind, the companion walking and resting in place (8.4 s loop; a sprite
 * actor where one is registered, else its own art), its name over a soft scrim. Still with Motion off or while driving.
 */
@Composable
private fun CompanionPortrait(c: CompanionRec, chosen: Boolean, still: Boolean, sec: State<Float>, offset: Float, modifier: Modifier, onPick: () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.PIC_RADIUS.dp)
    val scene = SkinArt.remember(Mythic.art("garden${t.index}", SkinHeroRules.backdrop(t.skin)))
    val ctx = LocalContext.current
    // A sprite actor only when its sheets are bundled (the private study art is local-only): else the companion's own art.
    val actor = remember(c.id, c.name) { MythicActors.actorFor(c)?.takeIf { SkinArt.exists(ctx, it.walk) } }
    BoxWithConstraints(
        modifier.height(155.dp).clip(shape).background(t.surface)
            .border(if (chosen) 2.dp else 1.dp, if (chosen) t.accent else Color.White.copy(alpha = 0.10f), shape)
            .clickable(role = Role.Button, onClick = onPick)
            .semantics(mergeDescendants = true) { contentDescription = c.name; selected = chosen; stateDescription = "Form ${c.form + 1} of ${c.forms}" },
    ) {
        if (scene != null) Image(scene, null, Modifier.fillMaxSize().graphicsLayer { alpha = 0.55f }, contentScale = ContentScale.Crop, alignment = Alignment.BottomCenter)
        // VI.2: the habitat's own light under the companion (it keeps walking and resting as before).
        Box(Modifier.matchParentSize().vi2Panel(Vi2Fx.Panel.PET, kotlin.math.round(offset / 1.7f).toInt()))
        val range = (maxWidth.value - 96f) / 2f
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 30.dp).size(104.dp, 92.dp).graphicsLayer {
            val p = if (still) MythicActors.Pose(0f, 1, false) else MythicActors.portraitPose(sec.value + offset)
            translationX = p.x * range * 0.6f * density
            scaleX = p.facing.toFloat()
        }) {
            if (actor != null) SpriteActor(actor, sec, still, walking = { !still && MythicActors.portraitPose(sec.value + offset).walking }, Modifier.fillMaxSize())
            else CompanionView(c, if (still) 0f else 1f, sleep = false, signature = 0, clipFrom = -1) {}
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(56.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC050A12)))))
        Text(c.name, color = Color.White, style = Mythic.bodyBold, modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One form (72 high): reached forms drawn still, the current one with the accent rim, later forms dark with a lock. */
@Composable
private fun FormThumb(c: CompanionRec, f: Int, modifier: Modifier) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(11.dp)
    val reached = f <= c.form
    val current = f == c.form
    Column(modifier.semantics(mergeDescendants = true) { contentDescription = formLabel(f, c.forms) + if (reached) (if (current) ", current form" else ", reached") else ", locked" }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(72.dp).clip(shape).background(t.surface).border(if (current) 2.dp else 1.dp, if (current) t.accent else t.line, shape), contentAlignment = Alignment.Center) {
            // Display only: the record is copied at that form to draw it; nothing is written.
            Box(Modifier.fillMaxSize().padding(4.dp).graphicsLayer { alpha = if (reached) 1f else 0.25f }) {
                CompanionView(remember(c, f) { c.copy(form = f) }, 0f, sleep = false, signature = 0, clipFrom = -1) {}
            }
            if (!reached) androidx.compose.material3.Icon(Icons.Outlined.Lock, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(formLabel(f, c.forms), color = if (current) t.accent else t.text, style = Mythic.label, textAlign = TextAlign.Center)
    }
}

/**
 * A sprite actor drawn from its sheets: walk frames while [walking], idle frames otherwise, or the affection frames for
 * [affectionStart] (seconds on [sec]'s clock) until they end. Nothing when the sheet is missing (the caller falls back).
 */
@Composable
internal fun SpriteActor(actor: MythicActors.Sprite, sec: State<Float>, still: Boolean, walking: () -> Boolean, modifier: Modifier, affectionStart: () -> Float? = { null }) {
    val walk = SkinArt.remember(actor.walk)
    val idle = SkinArt.remember(actor.idle)
    androidx.compose.foundation.Canvas(modifier) {
        val now = sec.value
        val aff = affectionStart()?.let { MythicActors.affectionFrame(now - it) }
        val (sheet, frame) = when {
            aff != null -> walk to aff
            still -> (idle ?: walk) to 0
            walking() -> walk to MythicActors.walkFrame(now)
            else -> (idle ?: walk) to (if (idle != null) MythicActors.idleFrame(now) else 0)
        }
        val img = sheet ?: return@Canvas
        val fs = img.height
        if (fs <= 0 || (frame + 1) * fs > img.width) return@Canvas // a sheet without that frame draws nothing rather than a strip
        val side = minOf(size.width, size.height)
        drawImage(img, srcOffset = androidx.compose.ui.unit.IntOffset(frame * fs, 0), srcSize = androidx.compose.ui.unit.IntSize(fs, fs),
            dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - side) / 2).toInt(), (size.height - side).toInt()), dstSize = androidx.compose.ui.unit.IntSize(side.toInt(), side.toInt()))
    }
}
