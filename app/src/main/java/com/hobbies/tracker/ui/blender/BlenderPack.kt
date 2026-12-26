package com.hobbies.tracker.ui.blender

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.appScope
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** The loaded private Blender pack (D938): Hobbies Test only; see [BlenderPackFiles] for the rules it follows. */
object BlenderPack {
    const val DIR = "blender-pack"

    /** The pack in use, or null. Set after the first [refresh]. */
    var index by mutableStateOf<BlenderPackFiles.Index?>(null)
        private set
    /** An unfinished import: (parts present, parts in all). */
    var waiting by mutableStateOf<Pair<List<Int>, Int>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    private val lock = Mutex()

    fun files(ctx: Context) = BlenderPackFiles(File(ctx.filesDir, DIR), ::pictureOk)

    /** Header check only (type and size), so 368 pictures are checked without decoding 28 full screens. */
    private fun pictureOk(b: ByteArray): Boolean {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        return o.outMimeType == "image/webp" && o.outWidth in 1..4096 && o.outHeight in 1..4096
    }

    /** Reads what is on the phone (off the main thread). */
    suspend fun refresh(ctx: Context) {
        if (!BuildConfig.IS_TEST) return
        lock.withLock { publish(ctx) }
    }

    private suspend fun publish(ctx: Context) {
        val (i, w) = withContext(Dispatchers.IO) { files(ctx).let { f -> runCatching { f.tidy() }; runCatching { f.index() to f.waiting() }.getOrDefault(null to null) } }
        withContext(Dispatchers.Main) { index = i; waiting = w }
    }

    /** Adds the chosen part files one by one; a refused file never changes the pack in use. */
    suspend fun load(ctx: Context, uris: List<Uri>) = work(ctx) {
        var last: String? = null
        for (u in uris) {
            val tmp = File.createTempFile("blender-part", ".zip", ctx.cacheDir)
            last = try {
                (ctx.contentResolver.openInputStream(u) ?: throw java.io.IOException("This file can't be opened.")).use { i ->
                    tmp.outputStream().use { o -> copyBounded(i, o) }
                }
                files(ctx).install(tmp).let { r ->
                    if (r.complete) "The Blender pack is loaded." else "Part ${r.part} of ${r.parts} is in. Still needed: part ${r.missing.joinToString(" and ")}."
                }
            } catch (e: java.io.IOException) {
                // The phone's own words ("ENOSPC") are no help; the pack's own reasons are plain sentences.
                throw java.io.IOException(if (e.message?.contains("ENOSPC") == true) "Not enough free space on the phone." else e.message ?: "This file could not be read.")
            } finally { tmp.delete() }
        }
        last
    }

    suspend fun remove(ctx: Context) = work(ctx) { files(ctx).remove(); "The Blender pack is removed." }

    private suspend fun work(ctx: Context, block: () -> String?) {
        if (!BuildConfig.IS_TEST) return
        lock.withLock {
            withContext(Dispatchers.Main) { busy = true; message = null }
            val m = withContext(Dispatchers.IO) {
                runCatching(block).getOrElse { if (it is java.io.IOException) it.message else "This file could not be loaded (${it.javaClass.simpleName})." }
            }
            publish(ctx)
            withContext(Dispatchers.Main) { message = m; busy = false }
        }
    }

    private fun copyBounded(i: java.io.InputStream, o: java.io.OutputStream) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = i.read(buf)
            if (n < 0) return
            total += n
            if (total > BlenderPackFiles.MAX_ZIP) throw java.io.IOException("This file is too large to be a Blender pack part.")
            o.write(buf, 0, n)
        }
    }

    private val PLACE = Regex("^app/world/([a-z0-9-]+)-paint\\.webp$")
    /** The painted places in the pack, as (name on screen, file). */
    fun places(i: BlenderPackFiles.Index): List<Pair<String, File>> = i.files.mapNotNull { (p, f) ->
        PLACE.matchEntire(p)?.let { m -> m.groupValues[1].replace('-', ' ').replaceFirstChar { it.uppercase() } to f }
    }.sortedBy { it.first }
}

/** Settings › More appearance options (Hobbies Test only): load, look at and remove the private Blender pack. */
@Composable
fun BlenderPackCard() {
    val ctx = LocalContext.current
    // The work goes on when this page is left: it runs in the app's own scope.
    val scope = ctx.applicationContext.appScope
    var places by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { BlenderPack.refresh(ctx.applicationContext) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch { BlenderPack.load(ctx.applicationContext, uris) }
    }
    val pack = BlenderPack.index
    HCard {
        CardTitle("Blender pack (Hobbies Test)", "The big Blender pictures and movements, loaded once from the downloaded part files. They stay on this phone: not in your save, backups or online profile.")
        when {
            BlenderPack.busy -> Note("Checking and loading. This can take a minute.")
            BlenderPack.message != null -> Note(BlenderPack.message!!)
        }
        if (!BlenderPack.busy) {
            if (pack != null) Note("Loaded: ${pack.name}, ${pack.files.size} files, ${pack.bytes / 1_000_000} MB.")
            else if (BlenderPack.waiting == null) Note("No pack loaded yet.")
            BlenderPack.waiting?.let { (have, all) -> Note("Waiting for the other parts: ${have.joinToString(" and ")} of $all is in.") }
        }
        PrimaryButton("Choose the part files", { pick.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }, Modifier.fillMaxWidth(), enabled = !BlenderPack.busy)
        if (pack != null) {
            SecondaryButton("Look at the places", { places = true }, Modifier.fillMaxWidth(), enabled = !BlenderPack.busy)
        }
        if (pack != null || BlenderPack.waiting != null) TextAction("Remove the pack", { scope.launch { BlenderPack.remove(ctx.applicationContext) } }, enabled = !BlenderPack.busy, danger = true)
    }
    if (places && pack != null) Places(remember(pack) { BlenderPack.places(pack) }) { places = false }
}

/** One painted place at a time, full screen, to see that the pack arrived well (still pictures, no lights or movement). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Places(list: List<Pair<String, File>>, onClose: () -> Unit) {
    var at by remember { mutableIntStateOf(0) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val (name, file) = list.getOrNull(at) ?: ("No places in this pack" to null)
            val bmp by produceState<Bitmap?>(null, file) {
                value = null
                value = withContext(Dispatchers.IO) { runCatching { file?.let { BitmapFactory.decodeFile(it.path) } }.getOrNull() }
            }
            bmp?.let { Image(it.asImageBitmap(), name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            // At the top: a full-screen dialog can reach below the visible bottom on some phones (D937 phone test).
            Column(Modifier.fillMaxWidth().align(Alignment.TopCenter).background(Color(0xCC0B0A12)).statusBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (list.isEmpty()) name else "$name (${at + 1} of ${list.size})", color = C.Text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Back", { at = (at + list.size - 1) % list.size }, enabled = list.size > 1)
                    SecondaryButton("Next", { at = (at + 1) % list.size }, enabled = list.size > 1)
                    SecondaryButton("Close", onClose)
                }
            }
        }
    }
}
