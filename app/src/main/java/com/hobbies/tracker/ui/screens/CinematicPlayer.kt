package com.hobbies.tracker.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.drawWithCache
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.fx.Motion
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hobbies.tracker.rpg.Fanfare
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RevealSteps
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.story.Cinematic
import com.hobbies.tracker.ui.components.Confetti
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.fx.CelebrationStyle
import com.hobbies.tracker.ui.fx.Feedback
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** P6-02/P6-03 proof: the full-screen views of [CinematicProof], one at a time. Hobbies Test only. */
@Composable
internal fun CinematicProofHost() {
    if (!CinematicProof.allowed) return
    val ctx = LocalContext.current
    val settings by ctx.repo.prefs.flow.collectAsState(initial = com.hobbies.tracker.data.Settings())
    // Once the settings flow has a real value it keeps drivingNow current (it starts from the value read on open).
    LaunchedEffect(settings) { if (settings != com.hobbies.tracker.data.Settings()) CinematicProof.drivingNow = Motion.driving(settings) }
    val view = CinematicProof.open ?: return
    val close = { CinematicProof.open = null }
    // Review F6: a Dialog gets its own LocalDensity, which would drop the app's text size; hand the app's one on.
    val density = LocalDensity.current
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        // The proof decides FULL or STILL itself (CinematicProof.show); inside, the app's own effects follow that choice.
        val level = if (CinematicProof.openShow == CinematicProof.Show.FULL) MotionLevel.FULL else MotionLevel.OFF
        CompositionLocalProvider(LocalMotion provides level, LocalDensity provides density) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                when (view) {
                    "scene" -> ScenePlayer(CinematicProof.openShow != CinematicProof.Show.FULL, close)
                    "reveal" -> RevealPlayer(CinematicProof.openShow != CinematicProof.Show.FULL, close)
                    "manga" -> MangaReader(close)
                    "novel" -> NovelReader(close)
                    else -> SideEffect { close() }
                }
            }
        }
    }
}

/**
 * Sound and buzz only where the app's own rules allow them: the switches, the ringer, never at night, never while
 * really driving (review F2) and never in the proof's car/bedtime choice; still views are silent.
 */
private fun feedbackAllowed(ctx: android.content.Context, still: Boolean): Pair<Boolean, Boolean> {
    if (still) return false to false
    val quiet = com.hobbies.tracker.system.QuietHours.isQuiet() || CinematicProof.drivingNow ||
        CinematicProof.situation == CinematicProof.Situation.CAR || CinematicProof.situation == CinematicProof.Situation.BEDTIME
    return Feedback.allowSound(Feedback.soundOn(ctx), quiet, Feedback.ringerNormal(ctx), CelebrationStyle.FULL) to
        Feedback.allowVibration(Feedback.vibrateOn(ctx), quiet, CelebrationStyle.FULL)
}

// ================================================================================================ scene player

@Composable
private fun ScenePlayer(still: Boolean, onClose: () -> Unit) {
    val script = CinematicProof.scene
    val ctx = LocalContext.current
    // Review F3: the clock is read only where it is needed (drawing, layer alpha, derived shot/characters), so the
    // screen is not recomposed every frame.
    val clock = remember { mutableLongStateOf(0L) }
    var shift by remember { mutableLongStateOf(0L) }
    var run by remember { mutableIntStateOf(0) }
    var ended by remember { mutableStateOf(false) }
    var stillIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(run, still) {
        if (still) return@LaunchedEffect
        ended = false; shift = 0L; clock.longValue = 0L
        val t0 = withFrameMillis { it }
        while (true) {
            val now = withFrameMillis { it }
            clock.longValue = now - t0 + shift
            if (clock.longValue >= script.totalMs) { clock.longValue = script.totalMs; ended = true; CinematicProof.ends++; break }
        }
    }
    val frame: () -> Cinematic.Frame = { if (still) Cinematic.still(script, stillIndex) else Cinematic.frame(script, clock.longValue) }
    val index by remember(still) { derivedStateOf { if (still) stillIndex else Cinematic.shotAt(script, clock.longValue) } }
    val sh = script.shots[index]
    SideEffect { CinematicProof.shot = index; CinematicProof.lastStill = still; CinematicProof.lastAlt = sh.alt }
    LaunchedEffect(index, run, still) {
        val (sound, buzz) = feedbackAllowed(ctx, still)
        if (sh.enter == Cinematic.Enter.IMPACT && buzz) Feedback.buzz(ctx)
        if (index == FANFARE_SHOT && sound) { CinematicProof.sounds++; launch { Fanfare.play("kill") } }
    }
    fun skip() { if (!ended) { CinematicProof.skips++; if (still) { ended = true; CinematicProof.ends++ } else shift += script.totalMs - clock.longValue } }
    fun next() {
        if (ended) return
        if (still) { if (stillIndex < script.shots.lastIndex) stillIndex++ else { ended = true; CinematicProof.ends++ } }
        else shift += Cinematic.nextShotStart(script, clock.longValue) - clock.longValue
    }
    LaunchedEffect(CinematicProof.command) {
        when (CinematicProof.command) { "next" -> next(); "skip" -> skip(); "again" -> if (ended) { stillIndex = 0; ended = false; run++; CinematicProof.plays++ } }
        CinematicProof.command = null
    }
    androidx.activity.compose.BackHandler { if (ended) onClose() else skip() }
    val tapSource = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().clickable(tapSource, null, onClickLabel = if (still) "Next panel" else "Next shot") { next() },
    ) {
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = sh.alt }) {
            CinematicProof.frames++
            val f = frame()
            drawShot(script, f, (if (still) 2000 else f.localMs) / 1000f)
        }
        SceneTexts(sh, frame, still)
        Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)) {
            if (!ended) TextButton(onClick = { skip() }) { Text(if (still) "Close" else "Skip", color = Color.White.copy(alpha = 0.85f)) }
        }
        if (still && !ended) Text("Panel ${stillIndex + 1} of ${script.shots.size} · tap for the next one", color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp, modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(16.dp))
        if (ended) EndCard(onAgain = { stillIndex = 0; ended = false; run++; CinematicProof.plays++ }, onDone = onClose)
    }
}

/** The shot whose start plays the win fanfare: the defeated guardian. */
private val FANFARE_SHOT = CinematicProof.scene.shots.indexOfFirst { it.picture == "rich-boss-4-defeated" }

@Composable
internal fun BoxScope.SceneTexts(sh: Cinematic.Shot, frame: () -> Cinematic.Frame, still: Boolean) {
    sh.title?.let { title ->
        fun a(): Float { val f = frame(); return if (still) 1f else ((f.localMs - 300) / 700f).coerceIn(0f, 1f) * ((sh.ms - f.localMs) / 600f).coerceIn(0f, 1f) }
        Text(title, color = Color(0xFFFFE2A8), fontSize = 34.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, letterSpacing = 2.sp, lineHeight = 42.sp,
            modifier = Modifier.align(BiasAlignment(0f, -0.45f)).padding(horizontal = 24.dp)
                .graphicsLayer { val k = a(); alpha = k; scaleX = 1.06f - 0.06f * k; scaleY = scaleX })
    }
    sh.caption?.let { cap ->
        val chars by remember(sh, still) { derivedStateOf { frame().chars } }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 22.dp)) {
            // The full caption sets the size, so typing never makes the box jump; only the typed part is visible.
            Text(cap, color = Color.Transparent, fontSize = 17.sp, fontStyle = FontStyle.Italic, fontFamily = FontFamily.Serif,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().clearAndSetSemantics {})
            Text(cap.take(chars), color = Color(0xFFF6EEDD), fontSize = 17.sp, fontStyle = FontStyle.Italic, fontFamily = FontFamily.Serif,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = cap })
        }
    }
    sh.bubble?.let { b ->
        val shown by remember(sh, still) { derivedStateOf { frame().bubbleAlpha > 0f } }
        if (shown) Column(
            Modifier.align(BiasAlignment(b.x * 2 - 1, b.y * 2 - 1)).padding(horizontal = 28.dp).widthIn(max = 320.dp)
                .graphicsLayer { val k = frame().bubbleAlpha; alpha = k; scaleX = 0.92f + 0.08f * k; scaleY = scaleX }
                .background(Color(0xFFFFFBF2), RoundedCornerShape(18.dp)).border(2.dp, Color(0xFF2A2233), RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(b.speaker, color = Color(0xFFB0476E), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(b.text, color = Color(0xFF1E1826), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun BoxScope.EndCard(onAgain: () -> Unit, onDone: () -> Unit, line: String = "It stays in the reader. Watching again sends nothing and costs nothing.") {
    Column(
        Modifier.align(Alignment.Center).padding(32.dp).background(Color(0xE6150F1D), RoundedCornerShape(24.dp))
            .border(1.dp, Color(0x55FFD27A), RoundedCornerShape(24.dp)).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Scene complete", color = Color(0xFFFFE2A8), fontSize = 22.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
        Text(line, color = C.Muted, fontSize = 14.sp, textAlign = TextAlign.Center)
        PrimaryButton("Watch again", onAgain, Modifier.fillMaxWidth())
        SecondaryButton("Done", onDone, Modifier.fillMaxWidth())
    }
}

/** Draws [img] with camera [cam] over the whole screen, moved by the shake, at [alpha]. Returns the crop used. */
private fun DrawScope.drawPicture(img: ImageBitmap, cam: Cinematic.Cam, alpha: Float, dx: Float, dy: Float, scaleFrom: ImageBitmap? = null): IntArray {
    val ref = scaleFrom ?: img
    val pad = size.width * 0.03f
    val c = Cinematic.crop(ref.width, ref.height, size.width + 2 * pad, size.height + 2 * pad, cam)
    val k = img.width / ref.width.toFloat()
    drawImage(
        img,
        srcOffset = IntOffset((c[0] * k).toInt(), (c[1] * k).toInt()),
        srcSize = IntSize((c[2] * k).toInt().coerceIn(1, maxOf(1, img.width - (c[0] * k).toInt())), (c[3] * k).toInt().coerceIn(1, maxOf(1, img.height - (c[1] * k).toInt()))),
        dstOffset = IntOffset((dx - pad).toInt(), (dy - pad).toInt()),
        dstSize = IntSize((size.width + 2 * pad).toInt(), (size.height + 2 * pad).toInt()),
        alpha = alpha,
    )
    return c
}

/** P6-02b: shared with the story player; [art]/[softArt] find a shot's pictures (the proof's lab cache by default). */
internal fun DrawScope.drawShot(
    s: Cinematic.Script, f: Cinematic.Frame, sec: Float,
    art: (String) -> ImageBitmap? = CinemaArt::get, softArt: (String) -> ImageBitmap? = CinemaArt::soft,
) {
    val sh = s.shots[f.index]
    val w = size.width; val h = size.height
    val dx = f.shakeX * w; val dy = f.shakeY * h
    drawRect(Color(0xFF0B0812))
    if (f.prev >= 0) {
        val ps = s.shots[f.prev]
        art(ps.picture)?.let { drawPicture(it, ps.to, 1f, 0f, 0f) }
        ps.layer?.let { k -> art(k)?.let { drawPicture(it, Cinematic.layerCam(ps, 1f), 1f, 0f, 0f) } }
    }
    val img = art(sh.picture)
    val crop = img?.let { drawPicture(it, f.cam, f.mix, dx, dy) }
    // HD-2D: a nearer layer that moves faster than the background (depth).
    sh.layer?.let { k -> art(k)?.let { drawPicture(it, Cinematic.layerCam(sh, f.p), f.mix, dx, dy) } }
    // Tilt-shift: the soft copy over the top and bottom, faded out towards the sharp middle.
    if (sh.tilt && !f.still) {
        val soft = softArt(sh.picture)
        if (soft != null && img != null) {
            drawIntoCanvas { it.saveLayer(Rect(0f, 0f, w, h), Paint()) }
            drawPicture(soft, f.cam, f.mix, dx, dy, scaleFrom = img)
            drawRect(Brush.verticalGradient(0f to Color.Black, 0.26f to Color.Transparent, 0.66f to Color.Transparent, 1f to Color.Black), blendMode = BlendMode.DstIn)
            drawIntoCanvas { it.restore() }
        }
    }
    // Warm grade, then light: rays from the top left, a glow on the lantern.
    drawRect(Color(0x26FFB070), blendMode = BlendMode.Overlay)
    if (sh.rays) drawRays(sec, f.mix)
    if (sh.glow != null && img != null && crop != null) {
        val pad = w * 0.03f
        val gx = (sh.glow.first * img.width - crop[0]) / crop[2] * (w + 2 * pad) - pad + dx
        val gy = (sh.glow.second * img.height - crop[1]) / crop[3] * (h + 2 * pad) - pad + dy
        val pulse = 0.85f + 0.15f * sin(sec * 3.2f)
        val r = w * 0.32f * pulse
        drawCircle(Brush.radialGradient(listOf(Color(0x88FFC46B), Color(0x22FF9A3D), Color.Transparent), Offset(gx, gy), r), r, Offset(gx, gy), blendMode = BlendMode.Plus)
    }
    if (sh.speedLines && !f.still) drawSpeedLines(f.localMs, f.index)
    drawParticles(sh.fx, f.index * 7 + 3, sec, f.still)
    // Vignette.
    drawRect(Brush.radialGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f), center = Offset(w / 2, h / 2), radius = hypot(w, h) * 0.55f))
    if (f.flash > 0f) drawRect(Color.White.copy(alpha = f.flash * 0.92f))
    val bar = h * 0.11f * f.letterbox
    if (bar > 0f) { drawRect(Color.Black, Offset.Zero, Size(w, bar)); drawRect(Color.Black, Offset(0f, h - bar), Size(w, bar)) }
}

private fun DrawScope.drawRays(sec: Float, alpha: Float) {
    val o = Offset(size.width * 0.12f, -size.height * 0.08f)
    val len = size.height * 1.3f
    for (i in 0 until 5) {
        val a = (52f + i * 9f + 3f * sin(sec * 0.6f + i)) * PI.toFloat() / 180f
        val wd = (0.035f + 0.02f * (i % 2)) * (1f + 0.15f * sin(sec * 0.9f + i * 2))
        val p = Path().apply {
            moveTo(o.x, o.y)
            lineTo(o.x + len * cos(a - wd), o.y + len * sin(a - wd))
            lineTo(o.x + len * cos(a + wd), o.y + len * sin(a + wd))
            close()
        }
        drawPath(p, Brush.radialGradient(listOf(Color(0x40FFE0A0), Color.Transparent), o, len), alpha = alpha * (0.55f + 0.45f * sin(sec * 0.8f + i * 1.7f).let { it * it }), blendMode = BlendMode.Plus)
    }
}

private fun DrawScope.drawSpeedLines(localMs: Int, seed: Int) {
    val fade = (1f - localMs / 1600f).coerceIn(0f, 1f)
    if (fade <= 0f) return
    val c = Offset(size.width / 2, size.height / 2)
    val outer = hypot(size.width, size.height) * 0.6f
    val bucket = localMs / 70
    for (i in 0 until 64) {
        val a = Cinematic.hash(seed + bucket, i, 1) * 2f * PI.toFloat()
        val inner = size.minDimension * (0.30f + 0.18f * Cinematic.hash(seed + bucket, i, 2))
        drawLine(Color.White.copy(alpha = 0.55f * fade), Offset(c.x + cos(a) * inner, c.y + sin(a) * inner), Offset(c.x + cos(a) * outer, c.y + sin(a) * outer),
            strokeWidth = 1.5f + 3f * Cinematic.hash(seed + bucket, i, 3))
    }
}

private val GOLD = Brush.linearGradient(listOf(Color(0xFFFFE7A3), Color(0xFFB8862F), Color(0xFFFFF1C4), Color(0xFF9C6B1F)))
private val EMBER = Color(0xFFFFC46B)
private val MOTE = Color(0xFFFFE3A0)
private val FIREFLY = Color(0xFFE8FFA8)

private fun DrawScope.drawParticles(fx: Cinematic.Fx, seed: Int, sec: Float, still: Boolean) {
    val w = size.width; val h = size.height
    for (i in 0 until Cinematic.count(fx)) {
        val p = Cinematic.particle(fx, seed, i, sec)
        if (p.alpha <= 0.01f) continue
        val x = p.x * w; val y = p.y * h; val s = p.size * w
        when (fx) {
            Cinematic.Fx.PETALS -> rotate(p.turn, Offset(x, y)) { drawOval(Color(0xFFFFB7D5).copy(alpha = p.alpha), Offset(x - s, y - s * 0.6f), Size(2 * s, 1.2f * s)) }
            Cinematic.Fx.RAIN -> drawLine(Color(0xFFCFE3FF).copy(alpha = p.alpha), Offset(x, y), Offset(x - w * 0.012f, y + h * (if (still) 0.03f else 0.06f)), strokeWidth = s)
            // A soft halo and a bright core: two plain circles, no per-particle brush (review F3).
            Cinematic.Fx.EMBERS -> { drawCircle(EMBER, s * 2.5f, Offset(x, y), alpha = p.alpha * 0.22f, blendMode = BlendMode.Plus); drawCircle(EMBER, s, Offset(x, y), alpha = p.alpha, blendMode = BlendMode.Plus) }
            Cinematic.Fx.FIREFLIES -> { drawCircle(FIREFLY, s * 3f, Offset(x, y), alpha = p.alpha * 0.2f, blendMode = BlendMode.Plus); drawCircle(FIREFLY, s, Offset(x, y), alpha = p.alpha, blendMode = BlendMode.Plus) }
            Cinematic.Fx.SPARKS -> rotate(p.turn, Offset(x, y)) { drawLine(Color(0xFFFFE08A).copy(alpha = p.alpha), Offset(x - s * 2, y), Offset(x + s * 2, y), strokeWidth = s * 0.6f) }
            Cinematic.Fx.NONE -> Unit
        }
    }
}

// ================================================================================================ vault reveal

@Composable
private fun RevealPlayer(still: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val start = remember { RevealSteps.start(CinematicProof.entry) ?: Vault.FULL }
    var level by remember { mutableIntStateOf(start) }
    var anticipating by remember { mutableStateOf(!still && start < Vault.FULL) }
    val build = remember { Animatable(0f) }
    val flip = remember { Animatable(0f) }
    val burst = remember { Animatable(1f) }
    val shine = remember { Animatable(-1.5f) }
    // Review F3: the clock and the build-up are read only in the draw and layer phases, never in composition.
    val clock = remember { mutableLongStateOf(0L) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(still) { if (!still) { val t0 = withFrameMillis { it }; while (true) { clock.longValue = withFrameMillis { it } - t0 } } }
    LaunchedEffect(Unit) {
        if (anticipating) { build.animateTo(1f, tween(2600, easing = LinearEasing)); anticipating = false }
    }
    // D254: the line counts as revealed the moment Full is on screen (also after "Reveal all", the skip).
    LaunchedEffect(level) {
        CinematicProof.levelShown = level
        if (level >= Vault.FULL) {
            val before = CinematicProof.entry.state
            CinematicProof.vault = RevealSteps.afterShown(CinematicProof.vault, CinematicProof.ENTRY_ID, level)
            CinematicProof.fullShown++
            if (!still && before != Vault.REVEALED) {
                val (sound, buzz) = feedbackAllowed(ctx, still)
                if (sound) { CinematicProof.sounds++; launch { Fanfare.play("loot", Rarity.LEGENDARY) } }
                if (buzz) Feedback.buzz(ctx)
                burst.snapTo(0f)
                launch { burst.animateTo(1f, tween(1400, easing = FastOutSlowInEasing)) }
                delay(250); shine.snapTo(-1.5f); shine.animateTo(1.5f, tween(1300, easing = FastOutSlowInEasing))
            }
        }
    }
    fun step(to: Int) {
        if (anticipating) { anticipating = false; scope.launch { build.snapTo(1f) }; return }
        if (still) { level = to; return }
        scope.launch {
            flip.animateTo(90f, tween(170)); level = to; flip.snapTo(-90f); flip.animateTo(0f, tween(220, easing = FastOutSlowInEasing))
        }
    }
    fun later() { if (level < Vault.FULL) CinematicProof.laters++; onClose() }
    LaunchedEffect(CinematicProof.command) {
        when (CinematicProof.command) {
            "next" -> if (anticipating) step(level) else if (level < Vault.FULL) step(RevealSteps.next(level))
            "all" -> step(Vault.FULL)
            "later" -> later()
        }
        CinematicProof.command = null
    }
    androidx.activity.compose.BackHandler { later() }
    val e = CinematicProof.entry
    val color = Color(Rarity.LEGENDARY.color)
    fun k() = if (anticipating) build.value else 1f
    fun sec() = clock.longValue / 1000f
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { if (anticipating) step(level) }) {
        Spacer(Modifier.fillMaxSize().drawWithCache {
            // Built once per size (review F3): the background, the 14 ray wedges and their brush.
            val bg = Brush.verticalGradient(listOf(Color(0xFF120B1C), Color(0xFF07050B)))
            val c = Offset(size.width / 2, size.height * 0.42f)
            val r = size.maxDimension * 0.75f
            val rays = Path().apply {
                for (i in 0 until 14) {
                    val a = i * 2 * PI / 14
                    moveTo(c.x, c.y)
                    lineTo(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat())
                    lineTo(c.x + (r * cos(a + 0.12)).toFloat(), c.y + (r * sin(a + 0.12)).toFloat())
                    close()
                }
            }
            val rayBrush = Brush.radialGradient(listOf(color.copy(alpha = 0.35f), Color.Transparent), c, r)
            val glow = Brush.radialGradient(listOf(color.copy(alpha = 0.45f), Color.Transparent), c, size.minDimension * 0.6f)
            onDrawBehind {
            drawRect(bg)
            if (still) return@onDrawBehind
            val k = k(); val sec = sec()
            val lit = if (anticipating) k else (0.45f + 0.15f * (level - Vault.SECRET))
            // Rays behind the card, turning slowly; stronger as the reveal nears Full.
            rotate(sec * 12f, c) { drawPath(rays, rayBrush, alpha = lit.coerceIn(0f, 1f), blendMode = BlendMode.Plus) }
            // Anticipation: motes spiral in towards the card, faster as it builds.
            val n = if (anticipating) 60 else 24
            for (i in 0 until n) {
                val r1 = Cinematic.hash(11, i, 1); val r2 = Cinematic.hash(11, i, 2)
                val life = ((sec * (0.35f + 0.5f * k) + r1) % 1f)
                val rad = size.minDimension * (0.75f - 0.6f * life)
                val ang = r2 * 6.28f + life * (3f + 4f * k)
                val pos = Offset(c.x + cos(ang) * rad, c.y + sin(ang) * rad * 1.2f)
                val s = size.minDimension * 0.012f
                drawCircle(MOTE, s * 2, pos, alpha = 0.2f * life, blendMode = BlendMode.Plus)
                drawCircle(MOTE, s * 0.8f, pos, alpha = 0.8f * life, blendMode = BlendMode.Plus)
            }
            // Full: a burst of sparks out of the card.
            if (burst.value < 1f) for (i in 0 until 70) {
                val a = Cinematic.hash(29, i, 1) * 6.28f
                val d = burst.value * size.minDimension * (0.35f + 0.5f * Cinematic.hash(29, i, 2))
                val pos = Offset(c.x + cos(a) * d, c.y + sin(a) * d + burst.value * burst.value * size.height * 0.08f)
                drawCircle(color.copy(alpha = (1f - burst.value)), size.minDimension * 0.008f, pos)
            }
            drawCircle(glow, size.minDimension * 0.6f, c, alpha = lit.coerceIn(0f, 1f))
            }
        })
        if (burst.value < 1f && !still) Confetti(Modifier.fillMaxSize())
        Column(
            Modifier.align(Alignment.Center).padding(bottom = 80.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            RevealCard(level, e.state, { shine.value }, Modifier.graphicsLayer {
                val k = k(); val sec = sec()
                val pulse = if (anticipating) 1f + (0.02f + 0.05f * k) * sin(sec * (5f + 22f * k)) else 1f
                val shake = if (anticipating && k > 0.6f) (k - 0.6f) * 18f * sin(sec * 60f) else 0f
                rotationY = flip.value; scaleX = pulse; scaleY = pulse; translationX = shake
                cameraDistance = 12f * density
            }.semantics { contentDescription = Vault.shown(e.copy(level = level)).let { "${it.first}. ${it.second}" } })
            Spacer(Modifier.height(18.dp))
            val (title, text) = if (anticipating) "Something stirs…" to "Tap to open" else Vault.shown(e.copy(level = level, state = if (level >= Vault.FULL) Vault.REVEALED else e.state))
            Text(title, color = if (level >= Vault.FULL && !anticipating) color else Color(0xFFFFF4E4), fontSize = 24.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
            if (text.isNotEmpty()) Text(text, color = C.Muted, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp))
        }
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(20.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!anticipating && level < Vault.FULL) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Design §3.3: "Reveal" and "Later" are equal buttons; the vault never forces a look.
                    SecondaryButton("Reveal", { step(RevealSteps.next(level)) }, Modifier.weight(1f))
                    SecondaryButton("Later", { later() }, Modifier.weight(1f))
                }
                TextButton(onClick = { step(Vault.FULL) }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Reveal all", color = C.Muted) }
            } else if (!anticipating) PrimaryButton("Done", onClose, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun RevealCard(level: Int, state: String, shine: () -> Float, modifier: Modifier) {
    val color = Color(Rarity.LEGENDARY.color)
    val sharp = CinemaArt.get(CinematicProof.REWARD_PICTURE)
    val soft = CinemaArt.soft(CinematicProof.REWARD_PICTURE)
    val gold = GOLD
    Box(
        modifier.size(230.dp, 345.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF1A1224))
            .border(4.dp, gold, RoundedCornerShape(18.dp)).padding(10.dp).clip(RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center,
    ) {
        when {
            level <= Vault.SECRET -> Canvas(Modifier.fillMaxSize()) {
                drawRect(Brush.verticalGradient(listOf(Color(0xFF2B1B45), Color(0xFF140C22))))
                val c = center; val r = size.minDimension * 0.34f
                for (i in 0 until 3) drawCircle(Color(0xFFFFD98A).copy(alpha = 0.55f - i * 0.12f), r * (1f - i * 0.22f), c, style = androidx.compose.ui.graphics.drawscope.Stroke(2.5f))
                for (i in 0 until 8) {
                    val a = i * PI / 4
                    drawLine(Color(0xFFFFD98A).copy(alpha = 0.6f), c, Offset(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat()), strokeWidth = 2f)
                }
                drawCircle(Brush.radialGradient(listOf(Color(0x88FFD98A), Color.Transparent), c, r * 0.6f), r * 0.6f, c)
            }
            else -> {
                val img = if (level >= Vault.FULL) sharp else soft
                if (img != null) Image(img, null, Modifier.fillMaxSize().alpha(if (level == Vault.HINT) 0.32f else 1f), contentScale = ContentScale.Crop)
                if (level == Vault.HINT) Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(color.copy(alpha = 0.45f), Color.Transparent))))
                if (level >= Vault.FULL) Canvas(Modifier.fillMaxSize()) {
                    val sh = shine()
                    if (sh <= -1.4f || sh >= 1.4f) return@Canvas
                    val x = size.width * (0.5f + sh * 0.6f)
                    drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.55f), Color.Transparent),
                        Offset(x - size.width * 0.25f, 0f), Offset(x + size.width * 0.25f, size.height * 0.3f)), blendMode = BlendMode.Plus)
                }
            }
        }
        // Corner gems in the rarity colour.
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension * 0.035f
            for (p in listOf(Offset(r * 1.6f, r * 1.6f), Offset(size.width - r * 1.6f, r * 1.6f), Offset(r * 1.6f, size.height - r * 1.6f), Offset(size.width - r * 1.6f, size.height - r * 1.6f))) {
                drawCircle(Brush.radialGradient(listOf(Color.White, color, color.copy(alpha = 0.4f)), p, r), r, p)
            }
        }
        if (state == Vault.REVOKED) Text("Taken back", color = C.Rose, fontWeight = FontWeight.Bold)
    }
}

// ================================================================================================ readers

@Composable
private fun MangaReader(onClose: () -> Unit) {
    var ui by remember { mutableStateOf(true) }
    androidx.activity.compose.BackHandler { onClose() }
    val shots = CinematicProof.scene.shots.associateBy { it.picture }
    Box(Modifier.fillMaxSize().background(Color(0xFF07050B))) {
        LazyColumn(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { ui = !ui }) {
            item { Spacer(Modifier.statusBarsPadding().height(64.dp)) }
            itemsIndexed(CinematicProof.mangaOrder) { i, key ->
                val sh = shots[key]
                val img = CinemaArt.get(key)
                SideEffect { CinematicProof.mangaPanels = maxOf(CinematicProof.mangaPanels, i + 1); if (img == null && CinematicProof.missingSeen.add(i)) CinematicProof.missingShown++ }
                val label = listOfNotNull(sh?.alt ?: "A picture on its way", sh?.caption, sh?.bubble?.let { "${it.speaker}: ${it.text}" }).joinToString(". ")
                Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).semantics(mergeDescendants = true) { contentDescription = label }) {
                    if (img != null) {
                        Image(img, null, Modifier.fillMaxWidth().aspectRatio(img.width / img.height.toFloat()).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
                    } else PendingPanel()
                    sh?.caption?.let { cap ->
                        Text(cap, color = Color(0xFF2A2233), fontSize = 15.sp, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
                            modifier = Modifier.align(Alignment.TopStart).padding(10.dp).widthIn(max = 260.dp)
                                .background(Color(0xFFF5ECD7), RoundedCornerShape(4.dp)).border(1.5.dp, Color(0xFF2A2233), RoundedCornerShape(4.dp)).padding(8.dp))
                    }
                    sh?.bubble?.let { b ->
                        Column(Modifier.align(Alignment.BottomEnd).padding(12.dp).widthIn(max = 260.dp)
                            .background(Color(0xFFFFFBF2), RoundedCornerShape(18.dp)).border(2.dp, Color(0xFF2A2233), RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Text(b.speaker, color = Color(0xFFB0476E), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(b.text, color = Color(0xFF1E1826), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            item {
                Text("End of chapter 3", color = C.Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(32.dp))
            }
        }
        if (ui) Row(
            Modifier.fillMaxWidth().background(Color(0xE610131C)).statusBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onClose) { Text("Close", color = C.Violet) }
            Text("Chapter 3 · The Lantern Road", color = C.Text, fontWeight = FontWeight.Bold)
        }
    }
}

/** A calm frame where a chapter picture has not arrived yet: the text is there, the picture appears in place later. */
@Composable
private fun PendingPanel() {
    val t = remember { Animatable(0f) }
    val moving = LocalMotion.current == MotionLevel.FULL
    LaunchedEffect(moving) { if (moving) while (true) { t.snapTo(0f); t.animateTo(1f, tween(1800, easing = LinearEasing)) } }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(6.dp)).background(Color(0xFF1D2330)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val x = size.width * (t.value * 1.6f - 0.3f)
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color(0x14FFFFFF), Color.Transparent), x - size.width * 0.2f, x + size.width * 0.2f))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Later that night…", color = Color(0xFFF6EEDD), fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic, fontSize = 17.sp)
            Text("Picture on its way", color = C.Muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun NovelReader(onClose: () -> Unit) {
    androidx.activity.compose.BackHandler { onClose() }
    SideEffect { CinematicProof.novelShown++ }
    Column(Modifier.fillMaxSize().background(Color(0xFF14101B)).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("Close", color = C.Violet) }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 12.dp)) {
            Text("Chapter 3", color = C.Muted, fontSize = 14.sp, letterSpacing = 2.sp)
            Text("The Lantern Road", color = Color(0xFFFFE2A8), fontSize = 28.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(18.dp))
            CinematicProof.novel.forEach { p ->
                Text(p, color = Color(0xFFEDE6F4), fontSize = 18.sp, lineHeight = 29.sp, fontFamily = FontFamily.Serif, modifier = Modifier.padding(bottom = 16.dp))
            }
            Text("Ends here for now · two more chapters to unlock", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 24.dp))
        }
    }
}
