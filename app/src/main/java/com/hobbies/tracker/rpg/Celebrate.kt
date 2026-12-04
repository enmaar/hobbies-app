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
 * The full-screen moment: a glowing badge that pops in with rays, confetti and an animation
 * (level-up arrow, boss slash, new home). Tap anywhere to skip; it also closes by itself.
 * With Android's "Remove animations" on, it shows the same card without any movement.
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
    // B16: Back skips it too (the reward was saved before it showed).
    androidx.activity.compose.BackHandler { onDone() }
    LaunchedEffect(m) {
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
    val spin = rememberInfiniteTransition(label = "rays")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(9000, easing = LinearEasing)), label = "a")
    val pulse by spin.animateFloat(0.85f, 1.1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "p")
    Box(
        Modifier.fillMaxSize().alpha(fade.value).background(Color(0xE60D0A12))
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
            val sticker = m.sticker?.let { Stickers.byId[it] }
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
            Text(m.text, color = Color(0xFFF3EEF8), fontSize = 17.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(18.dp))
            Text("Tap to continue", color = Color(0xFF8F86A3), fontSize = 12.sp)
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
    LaunchedEffect(m) { delay(5000); onDone() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        androidx.compose.foundation.layout.Row(
            Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()
                .background(Color(0xFF211A2C), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                .border(1.dp, color.copy(alpha = 0.5f), androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                .clickable(onClickLabel = "Close") { onDone() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val sticker = m.sticker?.let { Stickers.byId[it] }
            if (sticker != null) com.hobbies.tracker.ui.components.HoloSticker(sticker, true, Modifier.size(48.dp))
            else Text(when (m.kind) { "level" -> "⬆️"; "kill" -> "💀"; "home" -> "🏰"; else -> "🌟" }, fontSize = 30.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(m.title, color = color, fontSize = 16.sp, fontWeight = FontWeight.Black, maxLines = 2)
                Text(m.text, color = Color(0xFFF3EEF8), fontSize = 13.sp, maxLines = 2)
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
