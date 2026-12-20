package com.hobbies.tracker.rpg

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.ui.components.Confetti
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import androidx.compose.ui.graphics.asImageBitmap
import com.hobbies.tracker.rpgStore
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Short fanfares, made on the fly (no sound files). */
object Fanfare {
    private const val RATE = 44100

    /** Notes as (frequency Hz, length ms). */
    private fun tune(kind: String, rarity: Rarity?): List<Pair<Double, Int>> = when (kind) {
        "level" -> listOf(523.25 to 110, 659.25 to 110, 783.99 to 110, 1046.5 to 380)
        "kill" -> listOf(392.0 to 90, 392.0 to 90, 392.0 to 90, 523.25 to 260, 466.16 to 140, 523.25 to 420)
        "home" -> listOf(440.0 to 120, 554.37 to 120, 659.25 to 320)
        else -> when (rarity) {
            Rarity.DEITY -> listOf(523.25 to 90, 659.25 to 90, 783.99 to 90, 1046.5 to 90, 1318.5 to 90, 1568.0 to 500)
            Rarity.LEGENDARY -> listOf(587.33 to 100, 739.99 to 100, 880.0 to 100, 1174.7 to 450)
            else -> listOf(659.25 to 110, 830.61 to 110, 987.77 to 360)
        }
    }

    suspend fun play(kind: String, rarity: Rarity? = null) = withContext(Dispatchers.Default) {
        if (com.hobbies.tracker.system.QuietHours.isQuiet()) return@withContext
        runCatching {
            val notes = tune(kind, rarity)
            val total = notes.sumOf { it.second } * RATE / 1000 + RATE / 4
            val buf = ShortArray(total)
            var pos = 0
            for ((f, ms) in notes) {
                val n = ms * RATE / 1000
                val ring = (n * 2.2).toInt() // let each note ring on a little
                for (i in 0 until ring) {
                    val idx = pos + i
                    if (idx >= total) break
                    val t = i.toDouble() / RATE
                    val env = (if (i < 300) i / 300.0 else 1.0) * exp(-t * 5.5)
                    val v = (sin(2 * PI * f * t) + 0.35 * sin(4 * PI * f * t) + 0.15 * sin(6 * PI * f * t)) * env * 0.22
                    buf[idx] = (buf[idx] + (v * Short.MAX_VALUE).toInt()).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
                pos += n
            }
            // B16-F02: the player is always stopped and released, also when the moment is skipped (cancelled).
            var track: AudioTrack? = null
            try {
                track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(buf.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(buf, 0, buf.size)
                track.play()
                delay(total * 1000L / RATE + 200)
            } finally {
                track?.let { t -> runCatching { t.stop() }; runCatching { t.release() } }
            }
        }
        Unit
    }
}

/**
 * P6-03: what the full-screen moments did, for the Hobbies Test checks only (counters, never shown, never saved).
 * [phase] is "build" (the anticipation), "card" (the reveal) or "" (nothing on screen).
 */
object CelebrationStats {
    @Volatile var phase: String = ""
    @Volatile var builds: Int = 0
    @Volatile var winBuilds: Int = 0
    @Volatile var skips: Int = 0
    @Volatile var cards: Int = 0
    @Volatile var quietCards: Int = 0
    @Volatile var lastBuildMs: Int = 0
    /** TEST ONLY (Hobbies Test hooks): stretches the build-up so a real Back key can land inside it. Always 1 in use. */
    @Volatile var slowForTest: Int = 1
}

/**
 * The full-screen moment: a glowing badge that pops in with rays, confetti and an animation
 * (level-up arrow, boss slash, new home). Tap anywhere to skip; it also closes by itself.
 * With Android's "Remove animations" on, it shows the same card without any movement.
 *
 * P6-03 (D252 "full"): first an anticipation build-up ([Celebration.build]: light gathering towards the centre, or for
 * a boss or encounter win a short local win scene with embers and a strike), then the reveal. "Skip" is always on
 * screen during the build-up and goes straight to the reveal (Back does the same); the reveal then plays as before.
 * The moment counts as shown only once the reveal was on screen (the caller marks it in [onDone], D254).
 */
@Composable
fun BigMomentOverlay(m: BigMoment, onDone: () -> Unit) {
    // B12 closeout: with Motion Reduced or Off, or Android's "Remove animations", no full-screen moment and no
    // fanfare: a small still card instead (Motion.celebration). The reward was saved before this shows.
    if (com.hobbies.tracker.ui.fx.LocalMotion.current != com.hobbies.tracker.ui.fx.MotionLevel.FULL) { QuietMoment(m, onDone); return }
    val still = false
    val rarity = m.rarity?.let { runCatching { Rarity.valueOf(it) }.getOrNull() }
    val color = Color(rarity?.color ?: when (m.kind) { "level" -> 0xFFFFD27A; "kill" -> 0xFFFF5A7A; "home" -> 0xFF9BE38B; else -> 0xFFA78BFA })
    val scale = remember { Animatable(if (still) 1f else 0.2f) }
    val fade = remember { Animatable(if (still) 1f else 0f) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val buildKind = remember(m) { Celebration.build(m, Celebration.Show.FULL) }
    val buildMs = remember(m) { Celebration.buildMs(m, Celebration.Show.FULL) * CelebrationStats.slowForTest.coerceIn(1, 20) }
    var building by remember(m) { androidx.compose.runtime.mutableStateOf(buildMs > 0) }
    val build = remember(m) { Animatable(0f) }
    // Skip (and Back) during the build-up go straight to the reveal; once the reveal shows, Back closes it (B16).
    val skip = { if (building) { CelebrationStats.skips++; building = false } }
    androidx.activity.compose.BackHandler { onDone() }
    // Registered later, so it wins while the build-up runs: Back then skips to the reveal instead of closing.
    androidx.activity.compose.BackHandler(enabled = building) { skip() }
    androidx.compose.runtime.DisposableEffect(m) { onDispose { CelebrationStats.phase = "" } }
    LaunchedEffect(m) {
        if (building) {
            CelebrationStats.phase = "build"; CelebrationStats.builds++; CelebrationStats.lastBuildMs = buildMs
            if (buildKind == Celebration.Build.WIN) CelebrationStats.winBuilds++
            launch { fade.animateTo(1f, tween(250)) }
            val run = launch { build.animateTo(1f, tween(buildMs, easing = LinearEasing)) }
            androidx.compose.runtime.snapshotFlow { building to build.value }.first { !it.first || it.second >= 1f }
            run.cancel()
            building = false
        }
        CelebrationStats.phase = "card"; CelebrationStats.cards++
        // B16: the fanfare and a short buzz are optional (Settings › Appearance) and never at night, in the car or on
        // a silent phone. B16-F01: the whole policy (night, driving, Motion, Remove animations) is checked again right
        // now, just before any sound or buzz; night and driving always win.
        val now = com.hobbies.tracker.ui.fx.Motion.celebrationNow(ctx)
        val quiet = now == com.hobbies.tracker.ui.fx.CelebrationStyle.WAIT
        val full = now
        if (com.hobbies.tracker.ui.fx.Feedback.allowSound(com.hobbies.tracker.ui.fx.Feedback.soundOn(ctx), quiet, com.hobbies.tracker.ui.fx.Feedback.ringerNormal(ctx), full)) launch { Fanfare.play(m.kind, rarity) }
        if (m.kind in setOf("level", "kill", "home") && com.hobbies.tracker.ui.fx.Feedback.allowVibration(com.hobbies.tracker.ui.fx.Feedback.vibrateOn(ctx), quiet, full)) com.hobbies.tracker.ui.fx.Feedback.buzz(ctx)
        launch { fade.animateTo(1f, tween(250)) }
        scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 260f))
        delay(2800)
        onDone()
    }
    if (building) { BuildUp(m.kind, buildKind, color, { build.value }, { fade.value }, skip); return }
    val spin = rememberInfiniteTransition(label = "rays")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "a")
    val pulse by spin.animateFloat(0.85f, 1.1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "p")
    Box(
        Modifier.fillMaxSize().alpha(fade.value).background(Color(0xE610131C))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDone() },
        contentAlignment = Alignment.Center,
    ) {
        if (!still) Canvas(Modifier.size(360.dp).rotate(angle).scale(pulse)) {
            val c = Offset(size.width / 2, size.height / 2)
            val r = size.minDimension / 2
            for (i in 0 until 12) {
                val a = i * PI / 6
                val a2 = a + PI / 18
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(c.x, c.y)
                    lineTo(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat())
                    lineTo(c.x + (r * cos(a2)).toFloat(), c.y + (r * sin(a2)).toFloat())
                    close()
                }
                drawPath(path, Brush.radialGradient(listOf(color.copy(alpha = 0.45f), Color.Transparent), c, r))
            }
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.55f), Color.Transparent), c, r * 0.6f), r * 0.6f, c)
        }
        if (!still) Confetti(Modifier.fillMaxSize())
        Column(Modifier.scale(scale.value).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            val sticker = m.sticker?.let { Stickers.card(it) }
            if (sticker != null) {
                // The new sticker, big, with one shine sweep across it.
                val sweep = remember { Animatable(-1.6f) }
                val sweeping = remember { androidx.compose.runtime.mutableStateOf<Offset?>(Offset(-1.6f, 0f)) }
                LaunchedEffect(m) {
                    delay(350)
                    sweep.animateTo(1.6f, tween(1200, easing = FastOutSlowInEasing)) { sweeping.value = Offset(value, value * 0.25f) }
                    sweeping.value = null
                }
                com.hobbies.tracker.ui.components.TiltEffect()
                com.hobbies.tracker.ui.components.HoloSticker(sticker, true, Modifier.size(220.dp), override = sweeping)
            } else if (m.kind == "home") {
                // B16: the old house turns into the new one (the painted pictures), with a soft glow behind it.
                HouseCrossfade(color, m.text)
            } else {
                val anim = when (m.kind) { "level" -> "level_up"; "kill" -> "boss_kill"; "home" -> "home"; else -> null }
                if (anim != null && !still) com.hobbies.tracker.ui.fx.FxLottie(anim, Modifier.size(150.dp))
                else Text(when (m.kind) { "level" -> "⬆️"; "kill" -> "💀"; "home" -> "🏰"; else -> "🌟" }, fontSize = 72.sp)
            }
            Spacer(Modifier.height(12.dp))
            Text(m.title, color = color, fontSize = 30.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(m.text, color = Color(0xFFFFF4E4), fontSize = 17.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            Text("Tap to continue", color = Color(0xFFA9B4C8), fontSize = 12.sp)
        }
    }
}

/**
 * B12 closeout: the calm way to show a big moment. A still card at the top of the screen: nothing moves, no sound,
 * no dark full-screen layer, and the rest of the screen keeps working. Tap it (or wait a few seconds) to close it.
 */
@Composable
private fun QuietMoment(m: BigMoment, onDone: () -> Unit) {
    val rarity = m.rarity?.let { runCatching { Rarity.valueOf(it) }.getOrNull() }
    val color = Color(rarity?.color ?: when (m.kind) { "level" -> 0xFFFFD27A; "kill" -> 0xFFFF5A7A; "home" -> 0xFF9BE38B; else -> 0xFFA78BFA })
    LaunchedEffect(m) { CelebrationStats.quietCards++; delay(5000); onDone() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        androidx.compose.foundation.layout.Row(
            Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()
                .background(Color(0xFF1D2330), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                .border(1.dp, color.copy(alpha = 0.5f), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                .clickable(onClickLabel = "Close") { onDone() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val sticker = m.sticker?.let { Stickers.card(it) }
            if (sticker != null) com.hobbies.tracker.ui.components.HoloSticker(sticker, true, Modifier.size(48.dp))
            else Text(when (m.kind) { "level" -> "⬆️"; "kill" -> "💀"; "home" -> "🏰"; else -> "🌟" }, fontSize = 30.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(m.title, color = color, fontSize = 16.sp, fontWeight = FontWeight.Black, maxLines = 2)
                Text(m.text, color = Color(0xFFFFF4E4), fontSize = 13.sp, maxLines = 2)
            }
        }
    }
}


/**
 * B16: the old home fades into the new one. Uses the painted house pictures (assets/hero/house); the new home is the
 * one the hero has now, the old one the step before it. Falls back to the castle emoji when a picture is missing.
 */
@Composable
private fun HouseCrossfade(color: Color, text: String) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // B16 review: the houses of THIS upgrade (from the moment's own text), so two upgrades in a row each show their
    // own old → new step. When it can't be told safely, a plain castle instead of a wrong picture.
    val home = HouseMoment.newHome(text)
    if (home == null) { Text("🏰", fontSize = 72.sp); return }
    val pics by androidx.compose.runtime.produceState<Pair<androidx.compose.ui.graphics.ImageBitmap?, androidx.compose.ui.graphics.ImageBitmap?>?>(null, home) {
        value = withContext(Dispatchers.IO) {
            val a = HeroArtAssets.get(ctx)
            val old = a.house(home - 1)?.asImageBitmapSafe()
            old to a.house(home)?.asImageBitmapSafe()
        }
    }
    val p = pics
    val newPic = p?.second
    if (p == null || newPic == null) { Text("🏰", fontSize = 72.sp); return }
    val t = remember { Animatable(0f) }
    LaunchedEffect(p) { delay(450); t.animateTo(1f, tween(HOUSE_FADE_MS, easing = FastOutSlowInEasing)) }
    Box(Modifier.size(200.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.45f * t.value), Color.Transparent)), size.minDimension / 2)
        }
        p.first?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize().alpha(1f - t.value)) }
        androidx.compose.foundation.Image(newPic, "Your new home", Modifier.fillMaxSize().alpha(if (p.first == null) 1f else t.value).scale(0.92f + 0.08f * t.value))
    }
}

/** B16 review: which home a "New home!" moment is about, read from its text ("You moved into your Manor."). */
object HouseMoment {
    private const val PREFIX = "You moved into your "
    fun newHome(text: String): Int? {
        if (!text.startsWith(PREFIX) || !text.endsWith(".")) return null
        val i = Gear.homes.indexOf(text.removePrefix(PREFIX).removeSuffix("."))
        return if (i >= 1) i else null
    }
}

/** B16: how long the old-to-new house crossfade takes (a rare moment, so longer than routine changes). */
const val HOUSE_FADE_MS = 900

private fun android.graphics.Bitmap.asImageBitmapSafe(): androidx.compose.ui.graphics.ImageBitmap? =
    runCatching { asImageBitmap() }.getOrNull()

/**
 * P6-03 (D252): the anticipation before a big moment's reveal. [progress] runs 0 → 1 over the build-up (read only while
 * drawing, so the screen is not recomposed each frame). GATHER: motes spiral in towards a growing glow. WIN: a short
 * local win scene: embers rise, the light gathers, and near the end a strike flashes across. Nothing here is generated or
 * paid; the reveal follows. "Skip" is always there (a real button, so TalkBack offers it).
 */
@Composable
private fun BuildUp(kind: String, build: Celebration.Build, color: Color, progress: () -> Float, fade: () -> Float, onSkip: () -> Unit) {
    val win = build == Celebration.Build.WIN
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = fade() }.background(Color(0xF210131C))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSkip() },
        contentAlignment = Alignment.Center,
    ) {
        Spacer(Modifier.fillMaxSize().drawWithCache {
            val c = Offset(size.width / 2, size.height * 0.44f)
            val glow = Brush.radialGradient(listOf(color.copy(alpha = 0.6f), Color.Transparent), c, size.minDimension * 0.5f)
            val ember = Color(0xFFFFB066)
            val mote = Color(0xFFFFE3A0)
            onDrawBehind {
                val k = progress()
                val sec = k * (if (win) Celebration.BUILD_WIN_MS else Celebration.BUILD_MS) / 1000f
                // The light gathers: the glow grows and brightens towards the reveal.
                drawCircle(glow, size.minDimension * (0.18f + 0.32f * k), c, alpha = (0.25f + 0.75f * k).coerceIn(0f, 1f), blendMode = androidx.compose.ui.graphics.BlendMode.Plus)
                if (win) {
                    // Embers rise from the bottom, faster as the strike nears.
                    for (i in 0 until 48) {
                        val r1 = com.hobbies.tracker.story.Cinematic.hash(41, i, 1); val r2 = com.hobbies.tracker.story.Cinematic.hash(41, i, 2)
                        val life = ((sec * (0.35f + 0.6f * k) + r1) % 1f)
                        val pos = Offset(size.width * r2 + sin((sec * 2f + r1 * 6f).toDouble()).toFloat() * size.width * 0.03f, size.height * (1.05f - 1.1f * life))
                        drawCircle(ember, size.minDimension * 0.006f, pos, alpha = (1f - life) * 0.9f, blendMode = androidx.compose.ui.graphics.BlendMode.Plus)
                    }
                    // The strike: a bright diagonal slash and a flash in the last part of the build-up.
                    if (k > 0.72f) {
                        val t = ((k - 0.72f) / 0.28f).coerceIn(0f, 1f)
                        val a = Offset(size.width * (0.1f - 0.2f * (1f - t)), size.height * 0.2f)
                        val b = Offset(size.width * (0.1f + 0.8f * t), size.height * (0.2f + 0.5f * t))
                        drawLine(Color.White, a, b, strokeWidth = size.minDimension * 0.012f, alpha = 0.9f, blendMode = androidx.compose.ui.graphics.BlendMode.Plus)
                        drawLine(color, a, b, strokeWidth = size.minDimension * 0.035f, alpha = 0.45f, blendMode = androidx.compose.ui.graphics.BlendMode.Plus)
                        if (t > 0.85f) drawRect(Color.White, alpha = (1f - t) * 4f * 0.5f)
                    }
                } else {
                    // Motes spiral in towards the light, faster and tighter as it builds.
                    for (i in 0 until 56) {
                        val r1 = com.hobbies.tracker.story.Cinematic.hash(23, i, 1); val r2 = com.hobbies.tracker.story.Cinematic.hash(23, i, 2)
                        val life = ((sec * (0.4f + 0.7f * k) + r1) % 1f)
                        val rad = size.minDimension * (0.7f - 0.62f * life)
                        val ang = r2 * 6.28f + life * (3f + 4f * k)
                        val pos = Offset(c.x + cos(ang.toDouble()).toFloat() * rad, c.y + sin(ang.toDouble()).toFloat() * rad * 1.2f)
                        val s = size.minDimension * 0.011f
                        drawCircle(mote, s * 2f, pos, alpha = 0.18f * life, blendMode = androidx.compose.ui.graphics.BlendMode.Plus)
                        drawCircle(mote, s * 0.8f, pos, alpha = 0.8f * life, blendMode = androidx.compose.ui.graphics.BlendMode.Plus)
                    }
                }
            }
        })
        Column(
            Modifier.fillMaxSize().navigationBarsPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom,
        ) {
            Text(
                if (win) "The final blow…" else when (kind) { "level" -> "Power gathers…"; "home" -> "Something is changing…"; else -> "Something is coming…" },
                color = Color(0xFFFFF4E4), fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            com.hobbies.tracker.ui.components.SecondaryButton("Skip", onSkip)
            // Emulator recording: the app's bottom bar sits above this layer, so the button stays clear of it.
            Spacer(Modifier.height(128.dp))
        }
    }
}
