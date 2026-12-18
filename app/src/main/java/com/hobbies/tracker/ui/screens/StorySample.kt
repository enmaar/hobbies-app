package com.hobbies.tracker.ui.screens

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.generation.HeroPack
import com.hobbies.tracker.pictures.AssetVersion
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Fetched
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.pictures.Registered
import com.hobbies.tracker.story.SameScene
import com.hobbies.tracker.story.StoryRules
import com.hobbies.tracker.system.CrashLog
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
import java.io.IOException

/**
 * P6-02a same-scene reader prototype (G14, D516–D518), **Hobbies Test only** (the real app returns at once and shows
 * nothing). Settings › About › Story › "Manga sample": the owner opens the manga sample file (`scripts/story-sample-pack.py`,
 * the six vertical-manhwa panels already paid for under D515), the app checks every panel against its pinned hash
 * ([SameScene.read]) and that it really decodes at its stated size, keeps the panels in the picture library as "story
 * test" pictures, and the readers then show one chapter, scene M1, as a novel page and as panels (and Watch).
 *
 * Nothing is paid, downloaded, synced or backed up for it: the story itself stays in memory ([StoryReader.viewForTest],
 * never story.db, forgotten on restart or with "Back to my own story"); the pictures are local Hobbies Test files.
 */
object StorySample {
    val allowed: Boolean get() = BuildConfig.IS_TEST
    const val KIND = "story test"
    const val REF = "test:p602a"
    private const val MAX_VERSIONS = 20

    var busy by mutableStateOf(false); private set
    var note by mutableStateOf<String?>(null); private set
    var error by mutableStateOf(false); private set
    /** Hook evidence: panels kept READY by the last load, loads finished, loads refused. */
    @Volatile var ready = 0; private set
    @Volatile var loads = 0; private set
    @Volatile var refusals = 0; private set
    @Volatile var shown = false; private set
    private val lock = Mutex()

    private fun staged(c: Context) = File(File(c.cacheDir, "story-sample").apply { mkdirs() }, "sample.zip")

    /** The tiny made-up fixture (Hobbies Test asset), for the smoke run. */
    suspend fun loadFixture(c: Context) = load(c, fixture = true) { c.assets.open(SameScene.FIXTURE_ASSET) }

    /** A sample file the owner picked (document picker). */
    suspend fun loadFile(c: Context, uri: android.net.Uri) = load(c, fixture = false) {
        c.contentResolver.openInputStream(uri) ?: throw IOException("That file couldn't be opened.")
    }

    /** The smoke run's tamper check: the fixture with one byte of a panel changed must be refused. */
    suspend fun loadBytes(c: Context, bytes: ByteArray) = load(c, fixture = true) { bytes.inputStream() }

    suspend fun load(c: Context, fixture: Boolean, open: () -> java.io.InputStream): String? = lock.withLock {
        if (!allowed) return@withLock "Not in this app."
        val app = c.applicationContext
        withContext(Dispatchers.Main) { busy = true; note = "Checking the sample…"; error = false }
        val msg: String? = try {
            withContext(Dispatchers.IO) {
                val f = staged(app)
                try {
                    f.delete()
                    open().use { i -> f.outputStream().use { o -> copyBounded(i, o) } }
                    val panels = SameScene.read(f, allowFixture = fixture)
                    for (p in panels) if (!decodes(p)) throw IOException("A picture in this sample file couldn't be shown.")
                    var ok = 0
                    for (p in panels) if (keep(app, SameScene.ART[p.n - 1], p)) ok++
                    ready = ok
                    if (ok < panels.size) throw IOException("Only $ok of ${panels.size} pictures could be kept. Try again.")
                    StoryReader.viewForTest = StoryRules.view(SameScene.build(System.currentTimeMillis()))
                    shown = true
                    null
                } finally { f.delete() }
            }
        } catch (e: IOException) {
            e.message ?: "This sample file couldn't be read."
        } catch (e: OutOfMemoryError) {
            "This sample file is too large for this phone."
        } catch (e: Exception) {
            CrashLog.error(app, "story sample", e); "This sample file couldn't be read."
        }
        runCatching { StoryReader.load(app) }
        withContext(Dispatchers.Main) {
            busy = false; error = msg != null
            note = msg ?: ("Loaded: one chapter, the same scene as text and as ${SameScene.PANELS} panels." +
                if (fixture) " (made-up coloured shapes, not real art)" else "")
        }
        if (msg == null) loads++ else refusals++
        msg
    }

    /** Back to the phone's own story (the in-memory chapter is forgotten; the local test pictures stay, unused). */
    suspend fun clear(c: Context) = lock.withLock {
        StoryReader.viewForTest = null; shown = false
        withContext(Dispatchers.Main) { StoryReader.close(); note = null; error = false }
        runCatching { StoryReader.load(c.applicationContext) }
    }

    /** The phone's own decode at the size the pack states (bounds only, then a small sampled decode). */
    private fun decodes(p: SameScene.Checked): Boolean {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(p.bytes, 0, p.bytes.size, o)
        if (o.outWidth != p.width || o.outHeight != p.height) return false
        val bmp = BitmapFactory.decodeByteArray(p.bytes, 0, p.bytes.size, BitmapFactory.Options().apply { inSampleSize = 8 }) ?: return false
        bmp.recycle(); return true
    }

    /** The panel as a READY library picture under [assetId] (same bytes again: nothing new; other bytes: the next version). */
    private suspend fun keep(c: Context, assetId: String, p: SameScene.Checked): Boolean {
        HeroPack.keep(c.filesDir, p.bytes)
        val lib = Libraries.get(c)
        val rows = lib.rows().filter { it.assetId == assetId }
        val same = rows.firstOrNull { it.sha256 == p.sha256 }
        if (same != null && same.state == DownloadState.READY) return true
        val v = same?.version ?: ((rows.maxOfOrNull { it.version } ?: 0) + 1)
        if (v > MAX_VERSIONS) return false
        val row = AssetVersion(assetId, v, KIND, p.sha256, p.bytes.size.toLong(), "image/png", p.width, p.height, HeroPack.SOURCE + ":" + p.sha256,
            provider = "openai", model = "gpt-image-2.5-flare", jobRef = SameScene.ROUTE, createdAt = System.currentTimeMillis(), refs = setOf(REF))
        val reg = lib.register(row)
        if (reg !is Registered.New && reg !is Registered.Same) return false
        return when (lib.fetch(assetId, v)) { is Fetched.Ready, is Fetched.AlreadyReady -> true; else -> false }
    }

    private fun copyBounded(i: java.io.InputStream, o: java.io.OutputStream) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            total += n
            if (total > SameScene.MAX_TOTAL) throw IOException("This sample file is too large.")
            o.write(buf, 0, n)
        }
    }
}

/** Hobbies Test only: the "Manga sample" card on the Story page. */
fun LazyListScope.storySampleItems() {
    if (!StorySample.allowed) return
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch { StorySample.loadFile(ctx, uri) }
        }
        HCard {
            CardTitle("Manga sample", "Hobbies Test only. Open the manga sample file: one chapter, the same scene as text and as manga panels, in the real readers. Nothing is paid, saved or synced.")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                PrimaryButton("Open the sample file", { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }, Modifier.weight(1f), enabled = !StorySample.busy)
                if (StorySample.shown) SecondaryButton("Back to my own story", { scope.launch { StorySample.clear(ctx) } }, Modifier.weight(1f), enabled = !StorySample.busy)
            }
            StorySample.note?.let { Note(it, color = if (StorySample.error) C.Amber else C.Muted) }
        }
    }
}
