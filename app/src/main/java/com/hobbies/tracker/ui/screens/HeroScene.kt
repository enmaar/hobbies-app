package com.hobbies.tracker.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.LivingScene
import com.hobbies.tracker.rpg.SceneMotion
import com.hobbies.tracker.rpg.SceneStyle
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C

/**
 * D146 free motion test: which living-scene look the Hobbies Test shows. Kept in memory only (never saved, never in a
 * backup); the real app keeps the still picture until the owner has picked a look and a later batch switches it on.
 */
object HeroSceneChoice {
    /** Only the Hobbies Test may show the living scene for now. */
    val allowed: Boolean get() = BuildConfig.IS_TEST
    /** D146: the owner picked Cinematic (2026-12-10), so the Hobbies Test opens with it. */
    var style by mutableStateOf(SceneStyle.CINEMATIC)
    /** A sky to preview (dawn, day, dusk, night); null = follow the clock as before. */
    var sky by mutableStateOf<String?>(null)

    /** The scene being shown, for the Hobbies Test hook (frames drawn proves it moves, or stays still). */
    @Volatile var shown: LivingScene.Layers? = null
    /** The hero's pose this frame, in 720 x 400 picture units, so the flying weapon lands on the breathing fist. */
    @Volatile var heroMatrix720: android.graphics.Matrix? = null
    /** Why the last scene could not be built (the Hobbies Test hook shows it); the card then stays dark, never crashes. */
    @Volatile var lastError: String? = null
    /** Times the living picture was composed (Hobbies Test hook: tells "not on screen" apart from "not built"). */
    @Volatile var composed: Int = 0
    /** P6-12 (D701): the living scene's frame cap now and its frame ticks (Hobbies Test hook reads them). */
    @Volatile var fps: Int = SceneMotion.FPS
    @Volatile var ticks: Long = 0

    fun effective(): SceneStyle = SceneMotion.effective(style, allowed)
}

/**
 * The living hero scene (D146): draws [LivingScene] at up to [SceneMotion.FPS] frames per second while it is on screen.
 * The clock only runs while Compose asks for frames, so it stops when the app is in the background or the card is
 * scrolled away. Calm hours and driving slow it down; Remove animations and Motion Off show one still frame.
 */
@Composable
internal fun LivingHeroPicture(h: Hero, frame: Int?, sky: String, withWeapon: Boolean, motion: MotionLevel, style: SceneStyle, fadeMs: Int, figure: android.graphics.Bitmap? = null) {
    val ctx = LocalContext.current
    // P6-12 (D701): battery saver on = fewer particles and light dots, half the frames.
    val tun = com.hobbies.tracker.ui.fx.PowerSave.apply(SceneMotion.tuning(style, motion) ?: return)
    val fps = com.hobbies.tracker.ui.fx.PowerSave.fps
    androidx.compose.runtime.SideEffect { HeroSceneChoice.composed++ }
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(720f / 400f).semantics { contentDescription = "Your hero and home" }) {
        val wPx = with(LocalDensity.current) { maxWidth.toPx() }.toInt().coerceIn(360, 1080)
        val hPx = wPx * 400 / 720
        val layers by produceState<LivingScene.Layers?>(null, h.cls, h.weaponTier, h.armorTier, h.state.home, com.hobbies.tracker.rpg.HeroArt.auraOf(h), h.homeDamaged, h.level >= 10, h.level >= 20, h.hp < 40, frame, sky, withWeapon, style, wPx, figure) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching { LivingScene.build(ctx, h, wPx, hPx, sky, style, frame, withWeapon, figure) }
                    .onFailure {
                        HeroSceneChoice.lastError = it.toString().take(300)
                        // P7-09 PRIV-5: no full trace in logcat; the redacted crash log (Settings, phone status) keeps it.
                        if (it !is kotlinx.coroutines.CancellationException) com.hobbies.tracker.system.CrashLog.error(ctx, "living scene not built", it)
                    }
                    .getOrNull()
            }
        }
        var t by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(tun.speed, fps) {
            HeroSceneChoice.fps = fps
            if (tun.speed == 0f) return@LaunchedEffect // a still frame: nothing asks for new frames
            var last = 0L
            var clock = t
            while (true) {
                withFrameNanos { now ->
                    if (SceneMotion.frameDue(now, last, fps)) {
                        if (last != 0L) clock += (now - last) / 1_000_000_000f * tun.speed
                        last = now
                        t = clock
                        HeroSceneChoice.ticks++
                    }
                }
                // Sleep until the next frame is nearly due, so the app is not woken on every screen refresh (60-120 Hz).
                kotlinx.coroutines.delay(SceneMotion.frameSleepMs(fps))
            }
        }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { HeroSceneChoice.shown = null; HeroSceneChoice.heroMatrix720 = null } }
        Crossfade(layers, animationSpec = tween(fadeMs), label = "living hero") { L ->
            if (L == null) return@Crossfade
            Canvas(Modifier.fillMaxSize()) {
                val time = t
                drawIntoCanvas { c ->
                    val n = c.nativeCanvas
                    n.save()
                    n.scale(size.width / L.w, size.height / L.h)
                    // P5-08a: the real companions; the P5-08p proof pair replaces them only while its chip is on (Hobbies Test).
                    LivingScene.draw(n, L, time, tun, when {
                        CompanionProof.active -> { cv, st -> CompanionProof.paint(cv, st, time, tun.speed == 0f) }
                        CompanionScene.shown.isNotEmpty() -> { cv, st -> CompanionScene.paint(cv, st, time, tun.speed == 0f) }
                        else -> null
                    })
                    n.restore()
                }
                if (L === layers) {
                    HeroSceneChoice.shown = L
                    val m = LivingScene.heroMatrix(L, time, tun)
                    val k = L.w / 720f
                    m.preScale(k, k); m.postScale(1f / k, 1f / k)
                    HeroSceneChoice.heroMatrix720 = m
                }
            }
        }
    }
}

/** Hobbies Test only: pick the look and preview a sky, to choose the style on the phone. Nothing is saved. */
@Composable
internal fun HeroSceneTestPicker() {
    if (!HeroSceneChoice.allowed) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Motion test", color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.width(8.dp))
        SceneStyle.entries.forEach { s ->
            Chip(s.label, HeroSceneChoice.style == s) { HeroSceneChoice.style = s }
        }
        Spacer(Modifier.width(10.dp))
        listOf(null to "Now", "dawn" to "Dawn", "day" to "Day", "dusk" to "Dusk", "night" to "Night").forEach { (k, label) ->
            Chip(label, HeroSceneChoice.sky == k) { HeroSceneChoice.sky = k }
        }
    }
}

@Composable
internal fun Chip(label: String, on: Boolean, click: () -> Unit) {
    FilterChip(
        selected = on, onClick = click, label = { Text(label, fontSize = 12.sp) },
        shape = RoundedCornerShape(12.dp),
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = C.Violet, selectedLabelColor = C.Bg, labelColor = C.Text),
        modifier = Modifier.padding(end = 6.dp),
    )
}
