package com.hobbies.tracker.ui.screens

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.generation.PaidPack
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * P5-05b / P5-07b / P5-08b preparation (D375), Hobbies Test only: Settings › About › Paid pictures preview shows a
 * paid picture pack (bosses with both stages, companions with their look and four piece sheets, wardrobe looks) after the
 * app's own pack check ([PaidPack.read]). It can show the built-in made-up sample (debug asset, no lab picture) or a pack
 * file the owner picks. Read only: the picked file is copied to the app's cache for the check and deleted when another
 * pack is shown or the page is cleared; nothing goes into the save, the picture library, backups, sync or the queue.
 * The real app never shows this page (the route is test-only and the code returns at once).
 */
object PaidPreview {
    val allowed: Boolean get() = BuildConfig.IS_TEST
    const val SAMPLE_ASSET = "lab/p5-paid/sample-pack.zip"

    var pack by mutableStateOf<PaidPack.Pack?>(null); private set
    var thumbs by mutableStateOf<Map<String, ImageBitmap>>(emptyMap()); private set
    var error by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    var source by mutableStateOf(""); private set
    /** Test hook counters: loads finished, pictures drawn on screen so far (slots). */
    var loads by mutableIntStateOf(0); private set
    val drawn = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val lock = Mutex()

    private fun staged(c: Context) = File(File(c.cacheDir, "paid-preview").apply { mkdirs() }, "pack.zip")

    /** The phone's own decode (sampled) with see-through corners (D318), as the import will check it. */
    fun decodes(b: ByteArray, p: PaidPack.Picture): Boolean {
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = 4 }) ?: return false
        try {
            if (bmp.width <= 0 || bmp.height <= 0 || p.width <= 0) return false
            val xs = listOf(0, bmp.width - 1); val ys = listOf(0, bmp.height - 1)
            return xs.all { x -> ys.all { y -> android.graphics.Color.alpha(bmp.getPixel(x, y)) <= 8 } }
        } finally { bmp.recycle() }
    }

    /** Shows the built-in made-up sample pack. */
    suspend fun showSample(c: Context) = show(c, "the made-up sample", synthetic = true) { c.assets.open(SAMPLE_ASSET) }

    /** Shows a pack file the owner picked (read through the document picker; copied to the cache first). */
    suspend fun showFile(c: Context, uri: android.net.Uri) = show(c, "the picked pack", synthetic = false) {
        c.contentResolver.openInputStream(uri) ?: throw java.io.IOException("That file couldn't be opened.")
    }

    suspend fun show(c: Context, what: String, synthetic: Boolean, open: () -> java.io.InputStream): String? = lock.withLock {
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val f = staged(c)
                    f.delete()
                    open().use { i -> f.outputStream().use { o -> copyBounded(i, o) } }
                    val p = PaidPack.read(f, allowSynthetic = synthetic, decodes = ::decodes)
                    p to p.manifest.pictures.associate { pic -> pic.slot to thumb(p.bytes(pic.slot)) }
                }
            }
            result.fold({ (p, t) ->
                pack = p; thumbs = t; error = null; source = what; drawn.clear()
            }, { e ->
                forget(c)
                error = when (e) {
                    is java.io.IOException -> e.message ?: "This picture pack couldn't be read."
                    is OutOfMemoryError -> "This picture pack is too large for this phone."
                    else -> "This picture pack couldn't be read."
                }
            })
            loads++
            error
        } finally { busy = false }
    }

    /** Forgets the shown pack (and its last error) and deletes the cached copy; waits for a running check. */
    suspend fun clear(c: Context) = lock.withLock { forget(c); error = null }

    private fun forget(c: Context) {
        pack = null; thumbs = emptyMap(); source = ""; drawn.clear()
        staged(c).delete()
    }

    private fun thumb(b: ByteArray): ImageBitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 480) s *= 2
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s })
            ?: throw java.io.IOException("A picture couldn't be shown.")
        return bmp.asImageBitmap()
    }

    private fun copyBounded(i: java.io.InputStream, o: java.io.OutputStream) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            total += n
            if (total > PaidPack.MAX_TOTAL) throw java.io.IOException("This picture pack is too large.")
            o.write(buf, 0, n)
        }
    }
}

/** Hobbies Test only: the Paid pictures preview page (Settings › About). */
fun LazyListScope.paidPreviewItems() {
    if (!PaidPreview.allowed) return
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch { PaidPreview.showFile(ctx, uri) }
        }
        HCard {
            CardTitle("Paid pictures preview", "Hobbies Test only. Shows a checked picture pack: bosses (their stages), companions (look and piece sheets), wardrobe looks. Nothing is saved, kept, synced or paid.")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                PrimaryButton("Show the sample", { scope.launch { PaidPreview.showSample(ctx) } }, Modifier.weight(1f), enabled = !PaidPreview.busy)
                SecondaryButton("Open a pack file", { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }, Modifier.weight(1f), enabled = !PaidPreview.busy)
            }
            when {
                PaidPreview.busy -> Note("Checking the pack…")
                PaidPreview.error != null -> Note(PaidPreview.error!!, color = C.Amber)
                PaidPreview.pack != null -> PaidPreview.pack!!.manifest.let { m ->
                    Note("Showing ${PaidPreview.source}: ${m.pictures.size} pictures, every one checked and cut out." +
                        if (m.route == PaidPack.SYNTHETIC) " (made-up shapes, not real art)" else "")
                }
                else -> Note("No pack shown.")
            }
            if (PaidPreview.pack != null && !PaidPreview.busy) SecondaryButton("Clear", { scope.launch { PaidPreview.clear(ctx) } }, Modifier.fillMaxWidth())
        }
    }
    val p = PaidPreview.pack ?: return
    val m = p.manifest
    PaidPack.bosses(m).forEach { (kind, slots) ->
        item(key = "boss-$kind") {
            HCard {
                CardTitle(kind.split('-').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }, "Stage 1, then stage 2 (battle-worn)")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    slots.forEach { s -> PackPicture(s, Modifier.weight(1f), 2f / 3f) }
                }
            }
        }
    }
    // D801: a title's own boss, all four Home damage stages.
    PaidPack.titleBosses(m).forEach { (id, slots) ->
        item(key = "titleboss-$id") {
            HCard {
                CardTitle(m.titleBosses[id]?.name ?: "Boss $id", "Stages 1 to 4 (fresh, then more battered)")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    slots.forEach { s -> PackPicture(s, Modifier.weight(1f), 1f) }
                }
            }
        }
    }
    PaidPack.companions(m).forEach { (id, slots) ->
        item(key = "companion-$id") {
            HCard {
                CardTitle("Companion $id", "The look (all four forms), then each form's piece sheet (outlines = the pieces the rig will move)")
                slots.forEach { s -> PackPicture(s, Modifier.fillMaxWidth(), 1.5f, pieces = p.picture(s).pieces, px = p.picture(s).width to p.picture(s).height) }
            }
        }
    }
    val wardrobe = m.pictures.filter { PaidPack.setOf(it.slot) == "wardrobe" }.map { it.slot }
    if (wardrobe.isNotEmpty()) item(key = "wardrobe") {
        HCard {
            CardTitle("Wardrobe looks")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                wardrobe.forEach { s -> PackPicture(s, Modifier.weight(1f), 2f / 3f) }
            }
        }
    }
}

/** One checked picture on a dark checkered tile (so the cut-out is visible), with optional piece outlines. */
@Composable
private fun PackPicture(slot: String, modifier: Modifier, ratio: Float, pieces: List<List<Int>> = emptyList(), px: Pair<Int, Int> = 0 to 0) {
    val img = PaidPreview.thumbs[slot] ?: return
    SideEffect { PaidPreview.drawn.add(slot) }
    val outline = C.Amber
    androidx.compose.foundation.layout.Column(modifier) {
    Image(img, slot, Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1B1626)).drawWithContent {
        val cell = 16.dp.toPx()
        var y = 0f
        while (y < size.height) {
            var x = if (((y / cell).toInt()) % 2 == 0) 0f else cell
            while (x < size.width) { drawRect(Color(0xFF241D33), Offset(x, y), Size(cell, cell)); x += cell * 2 }
            y += cell
        }
        drawContent()
        if (pieces.isNotEmpty() && px.first > 0) {
            // ContentScale.Fit: the picture is scaled by the smaller ratio and centred.
            val k = minOf(size.width / px.first, size.height / px.second)
            val ox = (size.width - px.first * k) / 2; val oy = (size.height - px.second * k) / 2
            pieces.forEach { b -> drawRect(outline, Offset(ox + b[0] * k, oy + b[1] * k), Size(b[2] * k, b[3] * k), style = Stroke(1.5.dp.toPx())) }
        }
    }, contentScale = ContentScale.Fit)
    Text(slot, style = MaterialTheme.typography.labelSmall, color = C.Muted)
    }
}
