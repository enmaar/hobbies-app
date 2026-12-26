package com.hobbies.tracker.ui.blender

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.Canvas as ComposeCanvas
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Blender speed test (D937): a Hobbies Test-only full-screen view that draws the baked Blender creatures over the real
 * Blender Arena place with the GPU route (D932: `drawVertices` + `BitmapShader`), and measures how smoothly this phone
 * plays it. Nothing is saved, synced, paid or earned; closing it frees everything. Only with the private pack.
 */
object BlenderProbe {
    const val DIR = "blenderprobe"

    /** True only on Hobbies Test with the test's files, from the loaded Blender pack or inside the APK. */
    fun pack(ctx: Context): Boolean = BuildConfig.IS_TEST && (BlenderPack.index?.files?.containsKey("$DIR/manifest.json") == true ||
        runCatching { ctx.assets.open("$DIR/manifest.json").close(); true }.getOrDefault(false))

    /** Decoded bytes the probe may hold at once (place paint + front cut + all layer pictures). */
    private const val MAX_BYTES = 64L shl 20

    class Actor(val spec: ProbeManifest.Actor, val pictures: List<Bitmap>, val clips: List<ProbeClip>) {
        val names = spec.clips.mapIndexed { i, c -> c.name to clips[i].frames }
        val breathe = names.indexOfFirst { it.first == "breathe" }.coerceAtLeast(0)
        /** Calm mode plays only the breathe clip. */
        val calmNames = listOf(names[breathe])
        /** Travel speed of the walk = its feet's backward speed on the floor (no sliding); a safe default otherwise. */
        val walkSpeed = names.indexOfFirst { it.first == "walk" }.let { w -> if (w < 0) 0f else clips[w].groundSpeed() }
            .let { if (it in 0.3f..12f) it else 2.2f }
        /** One paint per (clip, layer, picture), made the first time it is needed and then reused (array lookup, no boxing). */
        private val paints = Array(clips.size) { c -> arrayOfNulls<Paint>(clips[c].layers.size * pictures.size) }
        fun paint(clip: Int, layer: Int, picture: Int): Paint {
            val slot = layer * pictures.size + picture
            paints[clip][slot]?.let { return it }
            val gain = clips[clip].layers[layer].gain
            return Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(pictures[picture], Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                if (gain != 1f) {
                    val g = (255 * gain.coerceIn(0f, 1f)).toInt()
                    colorFilter = LightingColorFilter(android.graphics.Color.rgb(g, g, g), 0)
                }
            }.also { paints[clip][slot] = it }
        }
        val verts = FloatArray(clips.maxOf { c -> c.layers.maxOf { it.vertices } } * 2)
    }

    class Pack(val manifest: ProbeManifest, val paint: Bitmap, val front: Bitmap, val actors: List<Actor>) {
        fun recycle() { paint.recycle(); front.recycle(); actors.forEach { a -> a.pictures.forEach { it.recycle() } } }
    }

    /** Reads and checks the whole pack off the main thread; any fault = an error message, never a crash. */
    suspend fun load(ctx: Context): Pack = withContext(Dispatchers.IO) {
        val job = coroutineContext
        val am = ctx.assets
        // One source for the whole test: the loaded pack when it has the test, else the APK (never a mix of the two).
        val loaded = BlenderPack.index?.files?.takeIf { it.containsKey("$DIR/manifest.json") }
        fun bytes(p: String) = if (loaded != null) (loaded["$DIR/$p"] ?: throw ProbeError("missing $p")).readBytes() else am.open("$DIR/$p").use { it.readBytes() }
        var held = 0L
        val made = ArrayList<Bitmap>()
        fun bitmap(p: String, w: Int, h: Int): Bitmap {
            val o = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val b = bytes(p).let { BitmapFactory.decodeByteArray(it, 0, it.size, o) } ?: throw ProbeError("picture $p")
            made += b
            if (b.width != w || b.height != h) throw ProbeError("picture size $p")
            held += b.byteCount
            if (held > MAX_BYTES) throw ProbeError("too big")
            return b
        }
        try {
            val m = ProbeManifest.parse(String(bytes("manifest.json"), Charsets.UTF_8))
            val paint = bitmap(m.place.paint, m.place.w, m.place.h)
            val front = bitmap(m.place.front, m.place.w, m.place.h)
            val actors = m.actors.map { a ->
                val pics = a.textures.map { bitmap(it.file, it.w, it.h) }
                val clips = a.clips.map { c ->
                    ProbeClip.parse(bytes(c.file), pics.size).also { pc ->
                        // The decoded clip counts against the same memory cap as the pictures.
                        held += pc.pos.size * 2L + pc.tex.size * 4L + pc.layers.sumOf { it.uv.size * 4L + it.indices.size * 2L }
                        if (held > MAX_BYTES) throw ProbeError("too big")
                        if (pc.frames != c.frames) throw ProbeError("frames ${c.file}")
                        pc.layers.forEach { l -> l.uv.forEachIndexed { i, u -> if (u > (if (i % 2 == 0) pics.maxOf { it.width } else pics.maxOf { it.height }) + 1) throw ProbeError("uv") } }
                    }
                }
                Actor(a, pics, clips)
            }
            // Closed while loading: free everything here instead of dropping a finished pack.
            job.ensureActive()
            Pack(m, paint, front, actors)
        } catch (e: Throwable) {
            made.forEach { it.recycle() }
            throw e
        }
    }

    private class Up(val a: Actor, val x: Float, val y: Float, val hgt: Float, val slot: Int)

    enum class Mode(val label: String) { FULL("Full"), CALM("Calm"), STILL("Still") }

    /** Where actor [i] of [count] stands: the place's seven spots first, then a second row a little in front. */
    private fun spot(m: ProbeManifest, i: Int, hero: Boolean): Triple<Float, Float, Float> {
        val pets = m.place.spots.filter { it.key != "hero" }.let { s -> if (hero) s.sortedBy { if (it.x == 0.5f) 1 else 0 } else s }
        val s = pets[i % pets.size]
        val row = i / pets.size
        return Triple(s.x + if (row % 2 == 1) 0.12f else 0f, s.y + row * 0.05f, s.height * (1f + row * 0.08f))
    }

    /** Draws one actor's clip at [frame] (between baked frames = linear), feet at ([ox], [oy]), [px] screen px per unit. */
    private fun drawActor(c: Canvas, a: Actor, clip: Int, frame: Float, ox: Float, oy: Float, px: Float, facing: Int) {
        val k = a.clips[clip]
        val f0 = frame.toInt().coerceIn(0, k.frames - 1)
        val f1 = (f0 + 1).coerceAtMost(k.frames - 1)
        val t = frame - f0
        val sx = px * facing
        for (li in k.layers.indices) {
            val l = k.layers[li]
            val pic = k.picture(f0, li)
            val b0 = f0 * k.stride + k.layerOffset[li]
            val b1 = f1 * k.stride + k.layerOffset[li]
            val n = l.vertices * 2
            val v = a.verts
            var i = 0
            while (i < n) {
                val x0 = k.pos[b0 + i] / 8f; val x1 = k.pos[b1 + i] / 8f
                val y0 = k.pos[b0 + i + 1] / 8f; val y1 = k.pos[b1 + i + 1] / 8f
                v[i] = ox + (x0 + (x1 - x0) * t) * sx
                v[i + 1] = oy + (y0 + (y1 - y0) * t) * px
                i += 2
            }
            c.drawVertices(Canvas.VertexMode.TRIANGLES, n, v, 0, l.uv, 0, null, 0, l.indices, 0, l.indices.size, a.paint(clip, li, pic))
        }
    }

    @Suppress("DEPRECATION")
    private fun display(ctx: Context): android.view.Display? =
        if (Build.VERSION.SDK_INT >= 30) ctx.display else (ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay

    /** The fastest refresh rate this screen offers at its current size (the yardstick we ask for). */
    private fun maxHz(ctx: Context): Float {
        val d = display(ctx) ?: return 60f
        val cur = d.mode
        return d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .maxOfOrNull { it.refreshRate }?.coerceIn(30f, 240f) ?: d.refreshRate.coerceIn(30f, 240f)
    }

    /** Asks Android to run this test window at the screen's fastest rate (many phones give apps 60 Hz otherwise). */
    private fun askFastest(ctx: Context, window: android.view.Window?) {
        val d = display(ctx) ?: return
        val w = window ?: return
        val cur = d.mode
        val best = d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        w.attributes = w.attributes.also { it.preferredDisplayModeId = best.modeId; it.preferredRefreshRate = best.refreshRate }
    }

    @Composable
    fun Screen(onClose: () -> Unit) {
        val ctx = LocalContext.current
        var pack by remember { mutableStateOf<Pack?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) {
            try { pack = load(ctx) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { error = e.message ?: "could not load" }
        }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { pack?.recycle() } }
        Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                val p = pack
                when {
                    error != null -> Text("Speed test could not start: $error", color = C.Text, modifier = Modifier.align(Alignment.Center).padding(24.dp))
                    p == null -> Text("Loading the Blender test…", color = C.Muted, modifier = Modifier.align(Alignment.Center))
                    else -> {
                        val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
                        LaunchedEffect(window) { runCatching { askFastest(ctx, window) } }
                        Stage(p, maxHz(ctx), onClose)
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun Stage(p: Pack, maxHz: Float, onClose: () -> Unit) {
        val stats = remember { FrameStats() }
        val test = remember { FrameStats((60 * maxHz).toInt() + 120) }
        var count by remember { mutableIntStateOf(3) }
        var hero by remember { mutableStateOf(true) }
        var mode by remember { mutableStateOf(Mode.FULL) }
        var now by remember { mutableLongStateOf(0L) }
        var start by remember { mutableLongStateOf(0L) }
        var testFrom by remember { mutableLongStateOf(-1L) }
        var result by remember { mutableStateOf<String?>(null) }
        val drawNs = remember { LongArray(1) }
        var shown by remember { mutableStateOf("") }
        LaunchedEffect(mode) {
            var last = 0L
            var lastLabel = 0L
            while (true) {
                withFrameNanos { t ->
                    if (start == 0L) start = t
                    if (last != 0L && mode != Mode.STILL) { stats.add(t - last); if (testFrom > 0) test.add(t - last) }
                    if (testFrom == -2L) { testFrom = t; test.clear() }
                    last = t
                    if (mode != Mode.STILL) now = t
                    if (testFrom > 0 && t - testFrom >= 60_000_000_000L) {
                        // Slow = a frame that missed the beat the screen actually runs at (the typical frame time), so a
                        // phone that gives this window 60 Hz is judged at 60 Hz, not at its 120 Hz maximum.
                        val beat = test.medianNs()
                        val hz = if (beat > 0) 1e9 / beat else 0.0
                        val slow = test.slowShare(beat) * 100
                        val ok = slow < 2.0 && test.fps() >= 0.9 * hz && hz >= 55
                        result = "60 s test: %.0f fps at %.0f Hz (screen max %.0f), %.1f%% missed frames, worst-5%% %.0f ms — %s".format(
                            test.fps(), hz, maxHz, slow, test.p95Ms(), if (ok) "smooth ✅" else "not smooth ❌")
                        testFrom = -1L
                    }
                    if (t - lastLabel > 500_000_000L) {
                        lastLabel = t
                        val rt = Runtime.getRuntime()
                        val mb = ((rt.totalMemory() - rt.freeMemory()) + android.os.Debug.getNativeHeapAllocatedSize()) shr 20
                        shown = if (mode == Mode.STILL) "Still: nothing moves (record %.1f ms) · %d MB".format(drawNs[0] / 1e6, mb)
                        else stats.medianNs().let { beat ->
                            "%.0f fps at %.0f Hz (max %.0f) · missed %.1f%% · worst-5%% %.0f ms · record %.1f ms · %d MB".format(
                                stats.fps(), if (beat > 0) 1e9 / beat else 0.0, maxHz, stats.slowShare(beat) * 100, stats.p95Ms(), drawNs[0] / 1e6, mb)
                        }
                    }
                }
            }
        }
        val src = remember { Rect() }
        val dst = remember { RectF() }
        val plain = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
        // Who stands where, back to front: worked out once per (count, hero), so the draw loop only reads it.
        val ups = remember(count, hero) {
            val pets = p.actors.filter { it.spec.role == "pet" }
            val heroActor = p.actors.firstOrNull { it.spec.role == "hero" }
            val list = ArrayList<Up>(13)
            if (hero && heroActor != null) p.manifest.place.spots.firstOrNull { it.key == "hero" }?.let { list += Up(heroActor, it.x, it.y, it.height, 99) }
            if (pets.isNotEmpty()) for (i in 0 until count) {
                val (x, y, hh) = spot(p.manifest, i, hero)
                list += Up(pets[i % pets.size], x, y, hh, i)
            }
            list.sortBy { it.y }
            list.toTypedArray()
        }
        Box(Modifier.fillMaxSize()) {
            ComposeCanvas(Modifier.fillMaxSize()) {
                val t0 = System.nanoTime()
                val secs = (now - start).coerceAtLeast(0L) / 1e9
                val w = size.width; val h = size.height
                // The place covers the screen (cropped, never stretched); Full sways the whole view slowly (place, actors, front).
                val s = maxOf(w / p.manifest.place.w, h / p.manifest.place.h) * 1.04f
                val drift = if (mode == Mode.FULL) (kotlin.math.sin(secs * 0.35) * 0.015 * w).toFloat() else 0f
                val ox = (w - p.manifest.place.w * s) / 2 + drift
                val oy = (h - p.manifest.place.h * s) / 2
                dst.set(ox, oy, ox + p.manifest.place.w * s, oy + p.manifest.place.h * s)
                drawIntoCanvas { cv ->
                    val c = cv.nativeCanvas
                    src.set(0, 0, p.paint.width, p.paint.height)
                    c.drawBitmap(p.paint, src, dst, plain)
                    for (u in ups) {
                        val b = u.a.spec.bounds
                        val px = u.hgt * p.manifest.place.h * s / (b[3] - b[1])
                        val beat = when (mode) {
                            Mode.FULL -> ProbeScript.beat(u.a.names, secs, u.slot, 60f, u.a.walkSpeed)
                            Mode.CALM -> ProbeScript.beat(u.a.calmNames, secs, u.slot, 0f).let { ProbeScript.Beat(u.a.breathe, it.frame, 0f, 1) }
                            Mode.STILL -> ProbeScript.Beat(u.a.breathe, 0f, 0f, 1)
                        }
                        drawActor(c, u.a, beat.clip, beat.frame, ox + u.x * p.manifest.place.w * s + beat.dx * px, oy + u.y * p.manifest.place.h * s, px, beat.facing)
                    }
                    // The place's front cut (pillars, rails) goes over the actors, with the same drift as the place.
                    src.set(0, 0, p.front.width, p.front.height)
                    c.drawBitmap(p.front, src, dst, plain)
                }
                drawNs[0] = System.nanoTime() - t0
            }
            val idle = testFrom == -1L
            // At the top, under the status bar: on some phones a full-screen dialog reaches below the visible bottom.
            Column(Modifier.fillMaxWidth().align(Alignment.TopCenter).background(Color(0xCC0B0A12), RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp)).statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(shown, color = C.Text, fontSize = 13.sp)
                if (Build.VERSION.SDK_INT < 29) Text("This Android version draws these without the graphics chip: the real app would show still pictures here.", color = C.Muted, fontSize = 12.sp)
                result?.let { Text(it, color = C.Text, fontSize = 13.sp) }
                if (testFrom != -1L) Text("60 s test running… keep the phone still", color = C.Muted, fontSize = 12.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 3, 6, 12).forEach { n -> SecondaryButton(if (n == count) "$n ✓" else "$n", { count = n; stats.clear() }, enabled = idle) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(if (hero) "Hero on" else "Hero off", { hero = !hero; stats.clear() }, enabled = idle)
                    SecondaryButton(mode.label, { mode = Mode.entries[(mode.ordinal + 1) % Mode.entries.size]; stats.clear() }, enabled = idle)
                    SecondaryButton("60 s test", { stats.clear(); result = null; testFrom = -2L; if (mode == Mode.STILL) mode = Mode.FULL }, enabled = idle)
                }
                SecondaryButton("Close", onClose)
            }
        }
    }
}
