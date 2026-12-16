package com.hobbies.tracker.ui.components

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.Sticker
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * How far the phone is tilted, from -1 to 1 on each axis. One shared sensor listener for the whole app,
 * only running while a screen that shows stickers is visible ([TiltEffect]).
 */
object Tilt {
    /** x: tilt left/right, y: tilt towards/away from you. */
    val value = mutableStateOf(Offset.Zero)
    /** True while a working sensor is sending readings and animations are on. */
    val live = mutableStateOf(false)

    private var users = 0
    private var manager: SensorManager? = null
    private var baseX = Float.NaN
    private var baseY = Float.NaN
    private var sx = 0f
    private var sy = 0f
    private var useRotation = true
    private val rot = FloatArray(9)
    private val orient = FloatArray(3)

    private val listener = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        override fun onSensorChanged(e: SensorEvent) {
            val rx: Float
            val ry: Float
            if (useRotation) {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                SensorManager.getOrientation(rot, orient)
                rx = orient[2] // roll
                ry = orient[1] // pitch
            } else {
                rx = -e.values[0] / SensorManager.GRAVITY_EARTH
                ry = e.values[1] / SensorManager.GRAVITY_EARTH
            }
            if (baseX.isNaN()) { baseX = rx; baseY = ry }
            // The resting position slowly follows how you hold the phone, so the shine centres again.
            baseX += wrap(rx - baseX) * 0.01f
            baseY += wrap(ry - baseY) * 0.01f
            val range = if (useRotation) 0.35f else 0.35f
            val tx = (wrap(rx - baseX) / range).coerceIn(-1f, 1f)
            val ty = (wrap(ry - baseY) / range).coerceIn(-1f, 1f)
            sx += (tx - sx) * 0.25f
            sy += (ty - sy) * 0.25f
            val old = value.value
            if (abs(old.x - sx) > 0.003f || abs(old.y - sy) > 0.003f) value.value = Offset(sx, sy)
            live.value = true
        }
    }

    private fun wrap(a: Float): Float = if (!useRotation) a else when {
        a > PI -> (a - 2 * PI).toFloat()
        a < -PI -> (a + 2 * PI).toFloat()
        else -> a
    }

    fun start(context: Context) {
        users++
        if (users > 1) return
        if (!animationsOn(context)) return
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)?.also { useRotation = true }
            ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.also { useRotation = false }
            ?: return
        baseX = Float.NaN; baseY = Float.NaN
        manager = sm
        runCatching { sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        if (users == 0) return
        users--
        if (users > 0) return
        runCatching { manager?.unregisterListener(listener) }
        manager = null
        live.value = false
        value.value = Offset.Zero
        sx = 0f; sy = 0f
    }

    /** False when animations are turned off in Android settings. */
    fun animationsOn(context: Context): Boolean =
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f }.getOrDefault(true)
}

/** Listens to the tilt sensor while this screen is visible. Put it once in each screen that shows stickers. */
@Composable
fun TiltEffect() {
    val ctx = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        var on = false
        fun set(v: Boolean) { if (v != on) { on = v; if (v) Tilt.start(ctx) else Tilt.stop() } }
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> set(true)
                Lifecycle.Event.ON_PAUSE -> set(false)
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) set(true)
        onDispose { lifecycle.removeObserver(obs); set(false) }
    }
}

/** The shine for each rarity: colours of the band, its width and strength, and the extras. */
private class HoloStyle(val colors: List<Color>, val width: Float, val alpha: Float, val sparkles: Int, val tilt3d: Boolean, val glow: Boolean) {
    /** B12 "Soft": the same colors, about half as strong, and nothing that moves by itself. */
    fun soft() = HoloStyle(colors, width, alpha * 0.55f, 0, false, false)

    companion object {
        private val T = Color.Transparent
        private val W = Color.White
        fun of(r: Rarity): HoloStyle = when (r) {
            Rarity.COMMON -> HoloStyle(listOf(T, W.copy(alpha = 0.7f), T), 0.16f, 0.18f, 0, false, false)
            Rarity.RARE -> HoloStyle(listOf(T, Color(0xFF6EE178), W, Color(0xFF3FD8C2), T), 0.22f, 0.30f, 0, false, false)
            Rarity.VERY_RARE -> HoloStyle(listOf(T, Color(0xFF50A0FF), W, Color(0xFF4FE3FF), T), 0.24f, 0.34f, 0, false, false)
            Rarity.EPIC -> HoloStyle(listOf(T, Color(0xFFB57BFF), Color(0xFFFF8AD8), Color(0xFFE2C8FF), Color(0xFFB57BFF), T), 0.28f, 0.38f, 4, true, false)
            Rarity.LEGENDARY -> HoloStyle(
                listOf(T, Color(0xFFFF4D6D), Color(0xFFFFA24D), Color(0xFFFFF15A), Color(0xFF6EE178), Color(0xFF4FE3FF), Color(0xFF5A7BFF), Color(0xFFC86BFF), T),
                0.34f, 0.42f, 4, true, false,
            )
            Rarity.DEITY -> HoloStyle(listOf(T, Color(0xFFFFB13B), Color(0xFFFFE9A8), W, Color(0xFFFFC850), T), 0.30f, 0.42f, 4, true, true)
        }
    }
}

/**
 * A sticker picture with a holo shine that follows the phone's tilt.
 * Locked stickers show as a dark silhouette (or ❔ when there is no picture) without shine.
 * [override] moves the shine instead of the sensor (finger drag, unlock sweep). x and y run from about -1.5 to 1.5.
 */
@Composable
fun HoloSticker(s: Sticker, unlocked: Boolean, modifier: Modifier = Modifier, override: State<Offset?>? = null) {
    val ctx = LocalContext.current
    // B12: Settings › Appearance › Holographic effects. Off = plain picture; Soft = a light still shine (no sparkles,
    // no tilt, no pulsing glow); Full = as before. Android's "Remove animations" and Motion Off also stop the movement.
    val holo = com.hobbies.tracker.ui.theme.LocalUi.current.holoPref
    // B12 closeout: only the FULL motion level moves the shine. CALM (Reduced, night, driving) and OFF (Motion Off,
    // Android's "Remove animations") keep it still, and then nothing moves it: no tilt, no sparkles, no pulsing
    // glow, and no override either (the unlock sweep or a finger drag), so the shine stays where it rests.
    val motionFull = com.hobbies.tracker.ui.fx.LocalMotion.current == com.hobbies.tracker.ui.fx.MotionLevel.FULL
    val anim = remember { Tilt.animationsOn(ctx) } && holo == com.hobbies.tracker.data.HoloPref.FULL && motionFull
    val style = remember(s.rarity, holo) { HoloStyle.of(s.rarity).let { if (holo == com.hobbies.tracker.data.HoloPref.SOFT) it.soft() else it } }
    val density = LocalDensity.current.density
    val shiny = unlocked && holo != com.hobbies.tracker.data.HoloPref.OFF
    val moving = shiny && anim && (style.sparkles > 0 || style.glow)
    val time: State<Float>? = if (moving) {
        val t = rememberInfiniteTransition(label = "holo")
        t.animateFloat(0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "t")
    } else null
    val seed = remember(s.id) { s.id.hashCode() }
    fun tilt(): Offset = if (!anim) Offset.Zero else override?.value ?: if (Tilt.live.value) Tilt.value.value else Offset.Zero

    Box(
        modifier.then(
            if (shiny && style.glow) Modifier.drawBehind {
                val p = time?.value ?: 0f
                val a = 0.30f + 0.18f * sin(p * 2 * PI).toFloat()
                drawCircle(Brush.radialGradient(listOf(Color(0xFFFFC850).copy(alpha = a), Color.Transparent), center, size.minDimension * 0.62f), size.minDimension * 0.62f)
            } else Modifier,
        ),
        contentAlignment = Alignment.Center,
    ) {
        val layer = if (!shiny) Modifier.fillMaxSize() else Modifier.fillMaxSize()
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                if (style.tilt3d && anim) {
                    val t = tilt()
                    rotationY = t.x.coerceIn(-1f, 1f) * 8f
                    rotationX = -t.y.coerceIn(-1f, 1f) * 8f
                    cameraDistance = 14f * density
                }
            }
            .drawWithContent {
                drawContent()
                drawShine(style, tilt(), time?.value, seed)
            }
        Box(layer, contentAlignment = Alignment.Center) {
            // P5-14b: a card pack card's picture is its checked library file (missing: the kind's template below).
            if (s.asset != null || s.file != null) {
                AsyncImage(
                    model = remember(s.asset, s.file) { ImageRequest.Builder(ctx).data(s.file?.let { java.io.File(it) } ?: "file:///android_asset/${s.asset}").crossfade(false).build() },
                    contentDescription = if (unlocked) s.name else null,
                    contentScale = ContentScale.Fit,
                    colorFilter = if (unlocked) null else Silhouette,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val px = with(LocalDensity.current) { maxWidth.toPx() }
                    Text(if (unlocked) s.icon else "❔", fontSize = (px * 0.42f / LocalDensity.current.fontScale / density).sp)
                }
            }
        }
    }
}

private val Silhouette = ColorFilter.tint(Color(0xFF06040A), BlendMode.SrcIn)

/** The shine band and sparkles, drawn only on the sticker itself (SrcAtop keeps the see-through edge clear). */
private fun DrawScope.drawShine(style: HoloStyle, t: Offset, time: Float?, seed: Int) {
    val w = size.width
    val h = size.height
    val pos = 0.5f + t.x * 0.55f + t.y * 0.35f
    val bw = style.width
    val start = Offset(w * (pos - bw), h * (pos - bw))
    val end = Offset(w * (pos + bw), h * (pos + bw))
    drawRect(Brush.linearGradient(style.colors, start, end, TileMode.Clamp), blendMode = BlendMode.SrcAtop, alpha = style.alpha)
    if (style.sparkles > 0 && time != null) {
        val r = java.util.Random(seed.toLong())
        repeat(style.sparkles) { i ->
            val x = w * (0.25f + r.nextFloat() * 0.5f)
            val y = h * (0.25f + r.nextFloat() * 0.5f)
            val phase = (time + i / style.sparkles.toFloat() + r.nextFloat() * 0.3f) % 1f
            val a = sin(phase * PI).toFloat().let { it * it * it }
            if (a < 0.02f) return@repeat
            val len = size.minDimension * 0.06f * (0.6f + a * 0.6f)
            val c = Color.White.copy(alpha = a)
            drawLine(c, Offset(x - len, y), Offset(x + len, y), strokeWidth = len * 0.18f, blendMode = BlendMode.SrcAtop)
            drawLine(c, Offset(x, y - len), Offset(x, y + len), strokeWidth = len * 0.18f, blendMode = BlendMode.SrcAtop)
            drawCircle(c, len * 0.16f, Offset(x, y), blendMode = BlendMode.SrcAtop)
        }
    }
}
