package com.hobbies.tracker.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.pictures.AssetSource
import com.hobbies.tracker.pictures.AssetVersion
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Fetched
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.pictures.PictureLibrary
import com.hobbies.tracker.pictures.Registered
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File

/**
 * P4-11 Picture library (D152), Hobbies Test only (Settings › About › Picture library). Imports the 36 P4-10 lab
 * pictures through the library's real download path (local source "lab:", read from the debug-only assets) and shows
 * what the library holds. The real app refuses the route and never has the lab files.
 */
object PicturesLab {
    const val MANIFEST = "lab/p4-10/library-manifest.json"
    const val REF_PREFIX = "lab"

    /** The local "lab:<file>" source: the bundled debug assets. */
    fun ensureSource(c: Context) {
        val app = c.applicationContext
        Libraries.sources.putIfAbsent(REF_PREFIX) { _, _ ->
            AssetSource { ref -> app.assets.open("lab/p4-10/" + ref.removePrefix("$REF_PREFIX:").also { require(it.matches(Regex("^[a-z0-9-]+\\.webp$"))) }) }
        }
    }

    /** The manifest entries (Hobbies Test only; empty in the real app). */
    fun manifest(c: Context): List<AssetVersion> {
        val text = runCatching { c.assets.open(MANIFEST).bufferedReader().use { it.readText() } }.getOrNull() ?: return emptyList()
        val root = Json.parseToJsonElement(text).jsonObject
        // Review F3: an unknown manifest format is refused (fail closed), never half-read.
        if (root["formatVersion"]?.jsonPrimitive?.int != com.hobbies.tracker.pictures.LibraryRules.MANIFEST_FORMAT) return emptyList()
        return root["assets"]!!.jsonArray.map { e ->
            val o = e.jsonObject
            fun s(k: String) = o[k]!!.jsonPrimitive.content
            AssetVersion(
                assetId = s("assetId"), version = o["version"]!!.jsonPrimitive.int, kind = s("kind"), sha256 = s("sha256"),
                bytes = o["bytes"]!!.jsonPrimitive.long, mime = s("mime"), width = o["width"]!!.jsonPrimitive.int,
                height = o["height"]!!.jsonPrimitive.int, source = s("source"), provider = s("provider"), model = s("model"),
                promptVersion = o["promptVersion"]!!.jsonPrimitive.int, jobRef = s("jobRef"), createdAt = System.currentTimeMillis(),
                refs = o["refs"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet(),
            )
        }
    }

    data class Import(val registered: Int, val same: Int, val problems: Int, val ready: Int, val waiting: Int, val failed: Int)

    /** Registers every manifest entry, then downloads everything owned and not ready. Safe to run again. */
    suspend fun import(c: Context): Import = withContext(Dispatchers.IO) {
        if (!BuildConfig.IS_TEST) return@withContext Import(0, 0, 0, 0, 0, 0)
        ensureSource(c)
        val lib = Libraries.get(c)
        var reg = 0; var same = 0; var bad = 0
        manifest(c).forEach { v ->
            when (lib.register(v)) { is Registered.New -> reg++; is Registered.Same -> same++; else -> bad++ }
        }
        val r = lib.drain()
        Import(reg, same, bad, r.count { it is Fetched.Ready }, r.count { it is Fetched.WaitingSpace }, r.count { it is Fetched.Failed })
    }

    /** A safe thumbnail: decoded at most [maxSide] px on the long side, never for a locked spoiler. */
    fun thumbnail(f: File, v: AssetVersion, maxSide: Int = 320): Bitmap? {
        if (!v.showable) return null
        var sample = 1
        while (maxOf(v.width, v.height) / (sample * 2) >= maxSide) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

/** What the page shows (and the Hobbies Test hooks read). */
object PicturesLabState {
    val allowed: Boolean get() = BuildConfig.IS_TEST
    var rows by mutableStateOf<List<AssetVersion>>(emptyList())
    var stats by mutableStateOf<PictureLibrary.Stats?>(null)
    var message by mutableStateOf<String?>(null)
    var refresh by mutableIntStateOf(0)
    @Volatile var shown = false
    @Volatile var thumbsShown = 0
}

private fun mb(b: Long) = "%.1f MB".format(b / 1_048_576.0)
private fun gb(b: Long) = "%.1f GB".format(b / 1_073_741_824.0)

fun LazyListScope.pictureLibraryItems() {
    if (!PicturesLabState.allowed) return
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        LaunchedEffect(PicturesLabState.refresh) {
            withContext(Dispatchers.IO) {
                if (Libraries.exists(ctx)) {
                    val lib = Libraries.get(ctx)
                    PicturesLabState.stats = lib.stats()
                    PicturesLabState.rows = lib.rows()
                }
            }
        }
        SideEffect { PicturesLabState.shown = true }
        HCard {
            CardTitle("Picture library (P4-11)", "Hobbies Test only. Every picture is checked, kept forever and opens offline.")
            val st = PicturesLabState.stats
            if (st == null) Note("Empty: no picture yet.")
            else {
                Note("${st.rows} pictures · ${st.byState[DownloadState.READY] ?: 0} ready · ${mb(st.blobBytes)} in ${st.blobCount} files", color = C.Text)
                Note("Free ${gb(st.free)} · always kept free ${gb(st.reserve)}")
                if (st.quarantineCount > 0) Note("Set aside (never used, kept): ${st.quarantineCount} files, ${mb(st.quarantineBytes)}")
                val waiting = st.byState[DownloadState.WAITING_SPACE] ?: 0
                if (waiting > 0) Note("$waiting waiting: the phone needs more free space first. Nothing was deleted.", color = C.Amber)
                val broken = (st.byState[DownloadState.BROKEN] ?: 0) + (st.byState[DownloadState.FAILED] ?: 0)
                if (broken > 0) Note("$broken still yours but need a new download.", color = C.Amber)
            }
            PicturesLabState.message?.let { Note(it, color = C.Muted) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                PrimaryButton("Import lab pictures", {
                    scope.launch {
                        val r = PicturesLab.import(ctx)
                        PicturesLabState.message = "Added ${r.registered}, ready ${r.ready}, waiting ${r.waiting}, failed ${r.failed}."
                        PicturesLabState.refresh++
                    }
                }, Modifier.weight(1f))
                SecondaryButton("Check all", {
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Libraries.get(ctx).verifyAll() }
                        PicturesLabState.message = "Checked ${r.checked}: ${r.ok} fine, ${r.broken} need a new download."
                        PicturesLabState.refresh++
                    }
                }, Modifier.weight(1f))
            }
        }
    }
    val ready = PicturesLabState.rows
    ready.chunked(3).forEach { row ->
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                row.forEach { LibraryTile(it, Modifier.weight(1f)) }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun LibraryTile(v: AssetVersion, modifier: Modifier) {
    val ctx = LocalContext.current
    val img by produceState<ImageBitmap?>(null, v.key, v.state) {
        value = withContext(Dispatchers.IO) {
            if (v.state != DownloadState.READY) null
            else runCatching {
                val f = Libraries.get(ctx).openReady(v.assetId, v.version) ?: return@runCatching null
                PicturesLab.thumbnail(f, v)?.asImageBitmap()?.also { PicturesLabState.thumbsShown++ }
            }.getOrNull()
        }
    }
    val label = when {
        !v.showable -> "Locked"
        v.state == DownloadState.READY -> v.kind
        v.state == DownloadState.WAITING_SPACE -> "Waiting for space"
        else -> v.state.name.lowercase().replaceFirstChar { it.uppercase() }
    }
    Box(
        modifier.aspectRatio(0.75f).clip(RoundedCornerShape(10)).background(C.Line)
            .semantics { contentDescription = if (v.showable) "Picture: $label" else "Locked picture" },  // no ID or name of a locked spoiler
        contentAlignment = Alignment.BottomStart,
    ) {
        img?.let { Image(it, null, Modifier.fillMaxWidth().aspectRatio(0.75f), contentScale = ContentScale.Crop) }
        Text(label, style = MaterialTheme.typography.labelSmall, color = C.Text,
            modifier = Modifier.background(C.Bg.copy(alpha = 0.7f)).fillMaxWidth())
    }
}
