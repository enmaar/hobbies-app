package com.hobbies.tracker.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * P4-10 Art lab (Hobbies Test only, Settings › About › Art lab). Shows the 18 pictures of the two paid test runs
 * (D148 main run "rich", D149 compare run "cheap"; D151 chose the cheap model) from the debug-only assets folder
 * `lab/p4-10/`. The real app never has these files and refuses the route. Nothing here is saved or sent anywhere.
 */
object ArtLab {
    const val DIR = "lab/p4-10"
    val SETS = listOf("cheap", "rich")
    val SET_LABELS = listOf("Chosen (2.5 flare)", "Expensive (2.6)")
    val KEYS = listOf(
        "id-portrait", "id-fullbody", "id-card", "equip-tier-mid", "equip-tier-max",
        "boss-1-pristine", "boss-2-damaged", "boss-3-critical", "boss-4-defeated",
        "region-back", "region-mid", "manga-panel", "rarity-common", "rarity-legendary",
        "sprite-idle-1", "sprite-idle-2", "sprite-walk-1", "sprite-walk-2",
    )
    val BOSS = KEYS.filter { it.startsWith("boss-") }

    /** The bundled file for one picture of one run; unknown names are refused. */
    fun path(set: String, key: String): String {
        require(set in SETS && key in KEYS) { "unknown art lab picture $set/$key" }
        return "$DIR/$set-$key.webp"
    }

    /** Boss picture (1-4) for the health left: damaged below 75%, critical at 25% or less, defeated only at 0. */
    fun bossStage(hpPercent: Int): Int = when {
        hpPercent <= 0 -> 4
        hpPercent <= 25 -> 3
        hpPercent < 75 -> 2
        else -> 1
    }

    /** Which of the [frames] frames of a sprite strip to show [elapsedMs] after the start, at [fps]. */
    fun frameAt(elapsedMs: Long, fps: Int, frames: Int): Int =
        if (frames <= 0 || fps <= 0 || elapsedMs < 0) 0 else ((elapsedMs * fps / 1000) % frames).toInt()

    /** A strip of [frames] frames side by side: the source rectangle (x, width) of frame [i] in a strip [width] wide. */
    fun frameRect(width: Int, frames: Int, i: Int): Pair<Int, Int> {
        val w = width / frames
        return (i.coerceIn(0, frames - 1) * w) to w
    }
}

/** What the Art lab did, for the Hobbies Test hooks (in memory only). */
object ArtLabState {
    val allowed: Boolean get() = BuildConfig.IS_TEST
    var set by mutableIntStateOf(0)
    var hp by mutableFloatStateOf(100f)
    var loaded by mutableIntStateOf(0)
    var failed by mutableIntStateOf(0)
    @Volatile var lastError: String? = null
    var slowestDecodeMs by mutableLongStateOf(0L)
    @Volatile var spriteFrames = 0L
    /** Longest gap between two drawn sprite frames (ms) and the average gap, since the page opened: the frame time. */
    @Volatile var maxFrameGapMs = 0L
    @Volatile var frameGapSumMs = 0L
    @Volatile var shown = false
}

@Composable
private fun rememberLabImage(set: String, key: String): ImageBitmap? {
    val ctx = LocalContext.current
    val img by produceState<ImageBitmap?>(null, set, key) {
        value = withContext(Dispatchers.IO) {
            val t0 = SystemClock.elapsedRealtime()
            runCatching {
                ctx.assets.open(ArtLab.path(set, key)).use { BitmapFactory.decodeStream(it) }
                    ?: error("could not decode $key")
            }.fold(
                onSuccess = { b: Bitmap ->
                    val ms = SystemClock.elapsedRealtime() - t0
                    ArtLabState.loaded++
                    if (ms > ArtLabState.slowestDecodeMs) ArtLabState.slowestDecodeMs = ms
                    b.asImageBitmap()
                },
                onFailure = { e -> ArtLabState.failed++; ArtLabState.lastError = e.javaClass.simpleName; null },
            )
        }
    }
    return img
}

@Composable
private fun LabPicture(key: String, ratio: Float, modifier: Modifier = Modifier) {
    val img = rememberLabImage(ArtLab.SETS[ArtLabState.set], key)
    Box(modifier.aspectRatio(ratio).clip(RoundedCornerShape(Space.xs)).background(C.Line)) {
        img?.let { Image(it, contentDescription = key, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(ratio)) }
    }
}

@Composable
private fun PictureRow(keys: List<String>, ratio: Float) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        keys.forEach { LabPicture(it, ratio, Modifier.weight(1f)) }
    }
}

/** A 6-frame transparent strip played as an animation on the dark card. */
@Composable
private fun SpriteStrip(key: String, fps: Int, modifier: Modifier = Modifier) {
    val img = rememberLabImage(ArtLab.SETS[ArtLabState.set], key) ?: return
    var start by remember(key) { mutableLongStateOf(0L) }
    var now by remember(key) { mutableLongStateOf(0L) }
    LaunchedEffect(key, img) {
        var last = 0L
        while (true) withFrameNanos { t ->
            if (start == 0L) start = t
            now = t
            if (last != 0L) {
                val gap = (t - last) / 1_000_000
                ArtLabState.frameGapSumMs += gap
                if (gap > ArtLabState.maxFrameGapMs) ArtLabState.maxFrameGapMs = gap
            }
            last = t
            ArtLabState.spriteFrames++
        }
    }
    val frame = ArtLab.frameAt((now - start) / 1_000_000, fps, 6)
    val (x, w) = ArtLab.frameRect(img.width, 6, frame)
    Canvas(modifier.aspectRatio(w.toFloat() / img.height)) {
        drawImage(img, srcOffset = IntOffset(x, 0), srcSize = IntSize(w, img.height), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
}

/** Back layer still, middle (transparent) layer drifting slowly: the HD-2D parallax idea in its simplest form. */
@Composable
private fun WorldLayers() {
    val set = ArtLab.SETS[ArtLabState.set]
    val back = rememberLabImage(set, "region-back")
    val mid = rememberLabImage(set, "region-mid")
    val wave by rememberInfiniteTransition(label = "drift").animateFloat(-1f, 1f, infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Reverse), label = "x")
    // DEFERRED P4-10 A8: follow the app's motion setting (Calm drifts less, Off stands still).
    val drift = when (com.hobbies.tracker.ui.fx.LocalMotion.current) {
        com.hobbies.tracker.ui.fx.MotionLevel.FULL -> wave
        com.hobbies.tracker.ui.fx.MotionLevel.CALM -> wave * 0.4f
        com.hobbies.tracker.ui.fx.MotionLevel.OFF -> 0f
    }
    Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(Space.xs)).background(C.Line)) {
        back?.let { Image(it, "region-back", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(1.5f).graphicsLayer { scaleX = 1.04f; scaleY = 1.04f; translationX = drift * 4f }) }
        mid?.let { Image(it, "region-mid", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(1.5f).graphicsLayer { scaleX = 1.08f; scaleY = 1.08f; translationX = drift * 18f }) }
    }
}

fun LazyListScope.artLabItems() {
    if (!ArtLabState.allowed) return
    item {
        SideEffect { ArtLabState.shown = true }
        HCard {
            CardTitle("AI art test (P4-10)", "Hobbies Test only. Two paid test runs of the same 18 pictures.")
            ChoiceRow("Model", "D151: the cheaper model is the default.", ArtLab.SET_LABELS, ArtLabState.set) { ArtLabState.set = it }
        }
    }
    item {
        HCard {
            CardTitle("Sprite strips", "Weak spot: motion will be drawn by the app instead")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                SpriteStrip("sprite-idle-1", 4, Modifier.weight(1f)); SpriteStrip("sprite-walk-1", 8, Modifier.weight(1f))
            }
            Note("Decoded ${ArtLabState.loaded} pictures, slowest ${ArtLabState.slowestDecodeMs} ms.", color = C.Muted)
        }
    }
    item { HCard { CardTitle("Hero"); PictureRow(listOf("id-portrait", "id-fullbody", "id-card"), 0.67f) } }
    item { HCard { CardTitle("Equipment tiers"); PictureRow(listOf("equip-tier-mid", "equip-tier-max"), 0.67f) } }
    item {
        HCard {
            val hp = ArtLabState.hp.toInt()
            CardTitle("Boss damage", "Health ${hp}%: damaged below 75%, critical at 25%, defeated at 0")
            LabPicture(ArtLab.BOSS[ArtLab.bossStage(hp) - 1], 0.67f, Modifier.fillMaxWidth(0.7f))
            Slider(ArtLabState.hp, { ArtLabState.hp = it }, valueRange = 0f..100f, steps = 19,
                colors = SliderDefaults.colors(thumbColor = C.Rose, activeTrackColor = C.Rose))
        }
    }
    item { HCard { CardTitle("World layers", "Back layer + see-through middle layer"); WorldLayers() } }
    item { HCard { CardTitle("Rarity"); PictureRow(listOf("rarity-common", "rarity-legendary"), 0.67f) } }
    item { HCard { CardTitle("Manga panel", "Weak spot: painted, not ink"); LabPicture("manga-panel", 1.5f, Modifier.fillMaxWidth()) } }
}
