package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.hobbies.tracker.rpg.CompanionRec
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.Skin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Sanctuary A's roaming rules (the approved study's behaviour, ported to Kotlin; pure, unit-tested). Positions are
 * fractions of the field (x of its width, y of its height); the clock is seconds of unpaused motion.
 */
class SanctuaryWorld(n: Int, private val calm: Boolean) {
    class Animal(var x: Float, var y: Float, var dir: Int) {
        var goal: Pair<Float, Float>? = null
        var until = 0f
        var stay = 0f
        var rest: Float? = null
        var look: Float? = null
    }

    val animals = List(n) { i -> Animal(START_X[i % START_X.size], START_Y[i % START_Y.size], if (i % 3 == 2) -1 else 1) }
    var clock = 0f; private set
    var selected = 0; private set
    var status = "Exploring"; private set
    var paused = false

    fun select(i: Int) { if (i !in animals.indices) return; selected = i; val a = animals[i]; a.goal = null; a.stay = clock + 2f; status = "Listening" }

    /** Sends the chosen companion to a point (clamped to the walkable ground); paused = it is simply there. */
    fun move(x: Float, y: Float) {
        val a = animals.getOrNull(selected) ?: return
        val gx = x.coerceIn(0.24f, 0.76f)
        val gy = y.coerceIn(0.53f, 0.8f).coerceAtMost(MAX_Y)
        a.goal = gx to gy; a.until = 0f; a.stay = 0f; status = "On the way"
        if (paused) { a.x = gx; a.y = gy; a.goal = null; status = "Here with you" }
    }

    fun call() = move(0.5f, 0.79f)

    fun pet() {
        val a = animals.getOrNull(selected) ?: return
        a.goal = null; a.until = clock + PET_S; a.stay = clock + 3f; status = "Loves that!"
    }

    /** One step of [dt] seconds (0 while paused or with motion off). [edge] = half an animal's width as a field fraction. */
    fun step(dt0: Float, edge: (Int) -> Float) {
        val dt = if (paused) 0f else dt0.coerceIn(0f, 0.1f)
        clock += dt
        animals.forEachIndexed { i, a ->
            if (a.goal == null && a.stay <= clock && clock > (a.rest ?: (1f + i * 1.1f))) { a.stay = clock + 2.25f; a.rest = clock + (if (calm) 7f else 5f) + i * 0.5f; a.look = clock }
            val walk = a.stay <= clock
            val g = a.goal
            if (g != null) {
                val dx = g.first - a.x; val dy = g.second - a.y; val r = hypot(dx, dy)
                if (r < 0.024f) { a.goal = null; a.stay = clock + 5f; if (i == selected) status = "Here with you" }
                else { a.dir = if (dx >= 0) 1 else -1; a.x += dx / r * dt * SPEED; a.y += dy / r * dt * SPEED }
            } else if (walk) {
                val e = edge(i)
                if (a.x > 1f - e) a.dir = -1
                if (a.x < e) a.dir = 1
                a.x += dt * a.dir * (0.09f + (i % 3) * 0.017f)
                a.y = (a.y + dt * cos(clock * 1.1f + i) * 0.025f).coerceIn(0.40f, MAX_Y)
            } else if (a.stay - clock <= dt && i == selected && status != "Here with you") status = "Exploring"
            if (i == selected && a.until in 0.001f..clock && status == "Loves that!" && a.stay <= clock + 1.2f) status = "Listening"
        }
        // Keep their own space (the study spreads them out): a wandering animal steps away from one that is too close.
        if (dt > 0f) for (i in animals.indices) for (j in animals.indices) {
            val e = edge(i).coerceIn(0.06f, 0.45f)
            if (i == j) continue
            val a = animals[i]; val b = animals[j]
            if (a.goal != null || a.until > clock || a.stay > clock) continue // only a wandering animal steps aside
            val dx = a.x - b.x; val dy = (a.y - b.y) * 1.6f; val r = hypot(dx, dy)
            if (r < SPACE && r > 0f) {
                a.x = (a.x + dx / r * dt * 0.18f).coerceIn(e, 1f - e)
                a.y = (a.y + dy / r * dt * 0.10f).coerceIn(0.40f, MAX_Y)
            } else if (r == 0f) a.x = (a.x + dt * 0.18f * (if (i < j) -1 else 1)).coerceIn(e, 1f - e)
        }
    }

    /** What to draw for animal [i] now: the walk sheet's frame, or an idle frame (idle sheet), and whether it walks. */
    data class Frame(val idle: Boolean, val index: Int, val walking: Boolean)
    fun frame(i: Int): Frame {
        val a = animals[i]
        val pet = a.until > clock
        val walk = a.stay <= clock && a.goal == null || a.goal != null
        if (pet) return Frame(false, if (paused) 16 else 12 + (4 * sin(Math.PI * (a.until - clock) / PET_S)).roundToInt().coerceIn(0, 4), false)
        if (walk && !paused) return Frame(false, ((clock * 12).toInt() % 12 + 12) % 12, true)
        val look = a.look
        if (look != null && clock - look < 2.25f) return Frame(true, ((clock - look) * 24f / 2.25f).toInt().coerceIn(0, 23), false)
        return Frame(false, 12, false)
    }

    companion object {
        /** The study's three places first (x .5/.23/.77, y .65/.46/.51), then three more spread over the ground. */
        val START_X = floatArrayOf(0.5f, 0.23f, 0.77f, 0.28f, 0.72f, 0.5f)
        val START_Y = floatArrayOf(0.65f, 0.46f, 0.51f, 0.62f, 0.64f, 0.42f)
        /** How close two wandering animals may come (field fraction, y counted 1.6×). */
        const val SPACE = 0.17f
        /** The animals' size in the approved layout (dp): 121 × 1.12 / 1 / 0.91. */
        val SIZE = floatArrayOf(135.5f, 121f, 110f)
        const val SPEED = 0.43f
        const val PET_S = 1.8f
        /** Sanctuary A keeps the animals above the floating panel. */
        const val MAX_Y = 0.65f
    }
}

/** A roaming figure: a real companion (its own art or its registered actor) or a study sample (private test only). */
private data class Roamer(val name: String, val companion: CompanionRec?, val actor: MythicActors.Sprite?)

/** Hobbies Test only: show the study's three sample animals as visitors (never companions, never saved or awarded). */
object MythicSanctuaryState { var samples by mutableStateOf(false) }

/**
 * Sanctuary A · Open landscape (D850): the full-height scenic field with the companions roaming, resting and looking
 * around; tap one to choose it, tap the ground to send it there, Call brings it close, Pet plays its affection, and the
 * pause button stops and resumes all motion (Motion off = everything stands still, Call and Pet still answer). The
 * floating panel names the chosen one and what it does (read out by TalkBack). Arena adds its approved rain only.
 */
@Composable
fun MythicSanctuaryScreen(state: AppState, padding: PaddingValues, onBack: () -> Unit, onTools: (HeroSection?) -> Unit) {
    val data by rememberMythicHero()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var menu by remember { mutableStateOf(false) }
    MythicPage("Sanctuary", onBack, actions = {
        Box {
            MythicIconButton(Icons.Outlined.MoreHoriz, "More sanctuary options", { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("All companions") }, onClick = { menu = false; onTools(HeroSection.COMPANIONS) })
                if (com.hobbies.tracker.BuildConfig.IS_TEST) DropdownMenuItem({ Text((if (MythicSanctuaryState.samples) "✓ " else "") + "Sample animals (test)") },
                    onClick = { menu = false; MythicSanctuaryState.samples = !MythicSanctuaryState.samples })
            }
        }
    }) { top ->
        val t = LocalMythic.current
        val d = data
        val roamers = remember(d?.st?.stable, d?.snap?.items, MythicSanctuaryState.samples) { // review D850: keyed lists
            val real = d?.let { h -> if (!Companions.active(h.st.stable)) emptyList() else (Companions.withHero(h.st.stable, h.snap.items) + Companions.sanctuary(h.st.stable, h.snap.items)).map { it.first } } ?: emptyList()
            // Sprite actors only when their sheets are bundled (the private study art is local-only).
            val samples = if (MythicSanctuaryState.samples) MythicActors.samples.mapIndexedNotNull { i, a -> Roamer(MythicActors.sampleNames[i], null, a).takeIf { SkinArt.exists(ctx, a.walk) } } else emptyList()
            // The samples come alone (the study scene): they never mix with, or stand in for, real companions.
            if (samples.isNotEmpty()) samples else (real.take(6).map { Roamer(it.name, it, MythicActors.actorFor(it)?.takeIf { a -> SkinArt.exists(ctx, a.walk) }) })
        }
        Box(Modifier.fillMaxSize().padding(top = top + 6.dp, bottom = padding.calculateBottomPadding() + 10.dp)) {
            if (roamers.isEmpty()) {
                Box(Modifier.padding(16.dp)) { MythicPanel(Modifier.fillMaxWidth()) { Text(if (d == null) "Reading your companions…" else "No companions here yet. Start a title and one joins you.", color = t.muted, style = Mythic.body) } }
                return@Box
            }
            Field(roamers, t.skin, d?.prefs?.let { com.hobbies.tracker.ui.fx.Motion.driving(it) } ?: false)
        }
    }
}

@Composable
private fun Field(roamers: List<Roamer>, skin: Skin, driving: Boolean) {
    val t = LocalMythic.current
    val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
    val still = motion == MotionLevel.OFF || driving
    val world = remember(roamers.map { it.name }, motion) { SanctuaryWorld(roamers.size, calm = motion == MotionLevel.CALM) }
    var paused by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.SideEffect { world.paused = paused || still }
    var frame by remember { mutableIntStateOf(0) }
    var statusText by remember(world) { mutableStateOf(world.status) }
    var sel by remember(world) { mutableIntStateOf(world.selected) } // a rebuilt world starts on its own choice
    var fieldW by remember { mutableFloatStateOf(1f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // The frame loop runs only while the screen is shown (resumed) and something can move.
    LaunchedEffect(world, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = 0L
            while (true) {
                if (world.paused) { last = 0L; kotlinx.coroutines.delay(200); if (statusText != world.status) statusText = world.status; continue }
                withFrameNanos { n ->
                    val dt = if (last == 0L) 0f else (n - last) / 1e9f
                    last = n
                    world.step(dt) { i -> SanctuaryWorld.SIZE[i % 3] / fieldW * 0.48f }
                    frame++
                    if (statusText != world.status) statusText = world.status
                }
            }
        }
    }
    fun sync() { statusText = world.status; sel = world.selected; frame++ }
    val garden = SkinArt.remember(Mythic.art("garden${t.index}", SkinHeroRules.backdrop(skin)))
    // Only Arena's rain reads this clock: other skins (and a still or paused field) ask for no frames (big test part 1).
    val idle = remember { mutableStateOf(0f) }
    val sec = if (skin == Skin.ARENA && !still && !paused) (LocalVi2Clock.current ?: rememberMythicSeconds()) else idle
    BoxWithConstraints(Modifier.fillMaxSize()) {
        fieldW = maxWidth.value
        Box(Modifier.fillMaxSize().pointerInput(world) {
            detectTapGestures { o -> world.move(o.x / size.width, o.y / size.height); sync() }
        }.semantics { contentDescription = "Sanctuary field. Tap the ground to send ${roamers.getOrNull(sel)?.name ?: "your companion"} there, or use Call." }) {
            if (garden != null) Image(garden, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.Center)
            // VI.2: the field's light (Arena torches and wet ground, island falls and petals, Orbit crystal light); it
            // stops with the pause button and in the car, like the animals.
            val vi2 = vi2Lights()
            if (vi2 && !still && !paused) Box(Modifier.fillMaxSize().clearAndSetSemantics { }.vi2Panel(Vi2Fx.Panel.FIELD))
            if (skin == Skin.ARENA) Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) { arenaWeather(if (still || paused) 0f else sec.value, floor = 1.2f, rain = true, light = !(vi2 && !still && !paused)) }
        }
        roamers.forEachIndexed { i, r ->
            val sz = SanctuaryWorld.SIZE[i % 3].dp
            val a = world.animals[i]
            val chosen = i == sel
            Box(
                Modifier.size(sz).graphicsLayer {
                    @Suppress("UNUSED_EXPRESSION") frame
                    translationX = a.x * maxWidth.toPx() - size.width / 2f
                    translationY = a.y * maxHeight.toPx() - size.height * 0.85f
                    scaleX = a.dir.toFloat()
                }.clickable(role = Role.Button, onClickLabel = "Choose") { world.select(i); sync() }
                    .semantics { contentDescription = r.name; selected = chosen; stateDescription = if (chosen) statusText else "" },
            ) {
                // The chosen one stands on a soft accent ring.
                if (chosen) Canvas(Modifier.fillMaxSize()) {
                    drawOval(t.accent.copy(alpha = 0.9f), topLeft = Offset(size.width * 0.18f, size.height * 0.80f), size = androidx.compose.ui.geometry.Size(size.width * 0.64f, size.height * 0.14f), style = Stroke(2.dp.toPx()))
                    drawOval(Brush.radialGradient(listOf(t.accent.copy(alpha = 0.35f), Color.Transparent)), topLeft = Offset(size.width * 0.18f, size.height * 0.80f), size = androidx.compose.ui.geometry.Size(size.width * 0.64f, size.height * 0.14f))
                }
                if (r.actor != null) SheetFrame(r.actor, { @Suppress("UNUSED_EXPRESSION") frame; world.frame(i) }, Modifier.fillMaxSize())
                else if (r.companion != null) Box(Modifier.fillMaxSize().padding(bottom = 8.dp)) {
                    CompanionView(r.companion, if (paused || still) 0f else 1f, sleep = false, signature = 0, clipFrom = -1) {}
                }
            }
        }
        // "Open landscape" and the pause button over the field.
        MythicPill("Open landscape", Modifier.align(Alignment.TopStart).padding(start = 15.dp, top = 18.dp))
        Box(Modifier.align(Alignment.TopEnd).padding(end = 10.dp, top = 10.dp).size(48.dp).clip(CircleShape).background(Color(0xB3081220))
            .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape)
            .clickable(role = Role.Button, enabled = !still) { paused = !paused }
            .semantics { contentDescription = if (still) "Motion is off" else if (paused) "Resume motion" else "Pause motion" }, contentAlignment = Alignment.Center) {
            Icon(if (paused || still) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, null, tint = Color.White)
        }
        // The floating panel (338 × 135): face, name, what it does, Call and Pet.
        val r = roamers.getOrNull(sel) ?: roamers.first()
        Column(
            Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp).padding(bottom = 10.dp).fillMaxWidth()
                .clip(RoundedCornerShape(Mythic.RADIUS.dp)).background(t.surface.copy(alpha = 0.88f)).border(1.dp, t.line, RoundedCornerShape(Mythic.RADIUS.dp))
                .padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(12.dp)).clearAndSetSemantics { }) {
                    val face = r.actor?.let { SkinArt.remember(it.face) }
                    if (face != null) Image(face, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else r.companion?.let { CompanionView(it, 0f, sleep = false, signature = 0, clipFrom = -1) {} }
                }
                Spacer(Modifier.size(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.name, color = t.text, style = Mythic.h3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(statusText, color = t.muted, style = Mythic.small, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (r.companion == null) Text("Test sample, not one of your companions", color = t.muted.copy(alpha = 0.7f), style = Mythic.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Outlined.Pets, null, tint = t.accent, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(10.dp))
            Row {
                MythicSecondary("Call", { world.call(); sync() }, Modifier.weight(1f).heightIn(min = 51.dp), icon = Icons.Outlined.Pets)
                Spacer(Modifier.size(10.dp))
                MythicPrimary("Pet", { world.pet(); sync() }, Modifier.weight(1f), icon = Icons.Outlined.FavoriteBorder, minHeight = 51.dp)
            }
        }
    }
}

/** Draws one sprite frame: the walk sheet (walk loop and affection) or the idle sheet, centred at the bottom. */
@Composable
private fun SheetFrame(actor: MythicActors.Sprite, frame: () -> SanctuaryWorld.Frame, modifier: Modifier) {
    val walk = SkinArt.remember(actor.walk)
    val idle = SkinArt.remember(actor.idle)
    Canvas(modifier) {
        val f = frame()
        val img = (if (f.idle) idle else walk) ?: walk ?: return@Canvas
        val fs = img.height
        val i = (if (f.idle && idle == null) 12 else f.index).let { if (fs > 0 && (it + 1) * fs <= img.width) it else 0 }
        if (fs <= 0 || fs > img.width) return@Canvas
        val side = minOf(size.width, size.height)
        drawImage(img, srcOffset = androidx.compose.ui.unit.IntOffset(i * fs, 0), srcSize = androidx.compose.ui.unit.IntSize(fs, fs),
            dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - side) / 2).toInt(), (size.height - side).toInt()), dstSize = androidx.compose.ui.unit.IntSize(side.toInt(), side.toInt()))
    }
}
