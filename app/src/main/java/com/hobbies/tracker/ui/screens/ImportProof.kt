package com.hobbies.tracker.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.importx.AssetEntry
import com.hobbies.tracker.importx.AssetPack
import com.hobbies.tracker.importx.ImportFiles
import com.hobbies.tracker.importx.ImportPlan
import com.hobbies.tracker.importx.ImportSource
import com.hobbies.tracker.importx.Parsed
import com.hobbies.tracker.importx.Portable
import com.hobbies.tracker.importx.RowKind
import com.hobbies.tracker.importx.SteamOwned
import com.hobbies.tracker.importx.StrictRead
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.Redact
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.Status
import com.hobbies.tracker.ui.components.StatusPill
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.LocalDate

/**
 * P7-08p (D485/D486): the history import PREVIEW and the two export files, Hobbies Test only. Reads the owner's own
 * export files (Goodreads CSV, MyAnimeList XML, the app's portable zip) or the Steam owned-games answer, and shows what a
 * confirmed import WOULD do: new, already there, needs a choice, skipped (with reasons). It never writes the save, the
 * hero or any other app file: the import write, the dormant-history rule and the backup format bump are a later
 * save-chain batch (D485). The exports write only the file the owner picks (and a temp copy in the cache, removed after).
 */
object ImportProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST

    var files by mutableStateOf<List<Parsed>>(emptyList()); private set
    var plan by mutableStateOf<ImportPlan?>(null); private set
    var refused by mutableStateOf<String?>(null); private set
    var line by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    var tab by mutableIntStateOf(0)
    /** Test hook: the save's fingerprint (titles + logs) when the last preview was made, and right after it. */
    var fpBefore: String? = null; private set
    var fpAfter: String? = null; private set

    /** At most this many files in one preview (the oldest drops out). */
    const val MAX_FILES = 4

    fun clear() { files = emptyList(); plan = null; refused = null; line = null; tab = 0 }

    private suspend fun rebuild(c: Context) {
        val list = files
        val (fp0, built, fp1) = withContext(Dispatchers.Default) {
            val s = c.repo.snapshotNow()
            val b = if (list.isEmpty()) null else ImportPlan.build(list, s.items, s.logs)
            val after = c.repo.snapshotNow()
            Triple(ImportPlan.fingerprint(s.items, s.logs), b, ImportPlan.fingerprint(after.items, after.logs))
        }
        fpBefore = fp0; plan = built; fpAfter = fp1
    }

    /** Reads one file into the preview (on a background thread; cancelling the caller stops it at the next row). */
    suspend fun add(c: Context, open: () -> java.io.InputStream) {
        busy = true
        try {
            val r = try {
                withContext(Dispatchers.IO) {
                    val scope = currentCoroutineContext()
                    ImportFiles.readOpening(open, LocalDate.now()) { scope.ensureActive() }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                ImportFiles.Refused("The file couldn't be opened.") // fix check A-N1: an odd provider never crashes the page
            }
            when (r) {
                is ImportFiles.Refused -> { refused = r.reason; line = null }
                is ImportFiles.Read -> { refused = null; files = (files + r.parsed).takeLast(MAX_FILES); line = "Read as ${r.parsed.source.label}."; rebuild(c) }
            }
        } finally { busy = false }
    }

    suspend fun addUri(c: Context, uri: Uri) = add(c) { c.contentResolver.openInputStream(uri) ?: throw java.io.IOException("unreadable") }

    /** Steam: the owned-games list through the app's existing Web API route (owner's own key); nothing is paired or written. */
    suspend fun steam(c: Context) {
        val p = c.repo.prefs.get(); val sec = c.repo.prefs.secrets.get()
        if (sec.steamKey.isBlank() || p.steamId.isBlank()) { refused = "Steam is not connected (Settings › Connected apps)."; return }
        busy = true
        try {
            val games = withContext(Dispatchers.IO) { runCatching { com.hobbies.tracker.importx.SteamLive.owned(sec.steamKey, p.steamId) } }
            games.onFailure { refused = Redact.text(it.message ?: "Steam didn't answer.") }
            games.onSuccess { g ->
                val parsed = try { SteamOwned.fromGames(g) } catch (e: StrictRead.Refused) { refused = e.reason; return }
                refused = null; files = (files.filter { it.source != ImportSource.STEAM } + parsed).takeLast(MAX_FILES); line = "Read ${g.size} Steam games."; rebuild(c)
            }
        } finally { busy = false }
    }

    /** The titles of this save in portable form (with their finished runs from the hero, read only). */
    suspend fun portableNow(c: Context): Pair<com.hobbies.tracker.importx.PortableFile, com.hobbies.tracker.data.Snapshot> {
        val s = c.repo.snapshotNow()
        val records = c.rpgStore.state.value?.stable?.runs?.values?.flatMap { it.records }.orEmpty().groupBy { it.itemId }
        val f = Portable.file(Portable.titlesOf(s.items, s.logs, records), System.currentTimeMillis(), BuildConfig.VERSION_NAME, if (BuildConfig.IS_TEST) "test" else "real")
        return f to s
    }

    /** One export or pack check at a time (review F3); the page's buttons are off meanwhile. */
    private val exportLock = kotlinx.coroutines.sync.Mutex()
    var exporting by mutableStateOf(false); private set

    private suspend fun <T> oneAtATime(block: suspend () -> T): T = exportLock.withLock {
        exporting = true
        try { block() } finally { exporting = false }
    }

    /** Writes the portable export to [uri]; on any failure the half-written target is removed. Returns a line for the page. */
    suspend fun exportPortable(c: Context, uri: Uri): String = oneAtATime { withContext(Dispatchers.IO) {
        val (f, s) = portableNow(c)
        deliver(c, uri) { out -> Portable.writeVerified(File(c.cacheDir, "portable-export-" + java.util.UUID.randomUUID() + ".zip"), f, s.items, s.logs) { it.inputStream().use { i -> i.copyTo(out) } } }
            ?: "Saved: ${f.titles.size} titles (portable history v${Portable.VERSION})."
    } }

    /**
     * Review F2 (D354/D489, fail closed): wardrobe looks (`evo.*` library pictures, public gear looks and private fitness looks alike) are packed only when the
     * hero's PUBLIC wardrobe lists that exact picture; a private fitness look (kept only in the private box) never is, and
     * with no hero loaded no look is packed at all.
     */
    fun packable(assetId: String, sha256: String, publicLooks: Set<String>): Boolean =
        !assetId.startsWith("evo.") || sha256 in publicLooks

    /** The owned pictures as pack sources (ready, verified files only; private looks left out, see [packable]). */
    suspend fun pictureSources(c: Context): List<AssetPack.Source> {
        val lib = Libraries.get(c)
        val publicLooks = c.rpgStore.state.value?.wardrobe?.looks?.mapNotNull { it.sha256 }?.toSet().orEmpty()
        return lib.rows().filter { it.state == DownloadState.READY && lib.blobFile(it.sha256).isFile && packable(it.assetId, it.sha256, publicLooks) }.map { v ->
            AssetPack.Source(AssetEntry(v.sha256, "picture", v.kind.lowercase().filter { ch -> ch.isLetterOrDigit() || ch in "._-" }.take(32).ifEmpty { "picture" },
                v.bytes, v.mime, v.width, v.height)) { lib.blobFile(v.sha256).inputStream() }
        }
    }

    /** Writes the asset pack (every hash checked by reading it back) to [uri]. */
    suspend fun exportAssets(c: Context, uri: Uri): String = oneAtATime { withContext(Dispatchers.IO) {
        val lib = Libraries.get(c)
        val run = java.util.UUID.randomUUID().toString()
        val tmp = File(c.cacheDir, "assets-export-$run.zip"); val stage = File(c.cacheDir, "assets-export-check-$run")
        var n = 0
        val err = deliver(c, uri) { out ->
            try {
                lib.paused { tmp.outputStream().use { o -> n = AssetPack.write(o, System.currentTimeMillis(), pictureSources(c)).entries.size } }
                tmp.inputStream().use { AssetPack.readChecked(it, stage) }
                tmp.inputStream().use { it.copyTo(out) }
            } finally { tmp.delete(); stage.deleteRecursively() }
        }
        err ?: "Saved: $n pictures (asset pack v${AssetPack.VERSION})."
    } }

    /** Checks an asset pack (every file's size, checksum and picture header) without adding anything. */
    suspend fun checkPack(c: Context, uri: Uri): String = oneAtATime { withContext(Dispatchers.IO) {
        val stage = File(c.cacheDir, "assets-check-" + java.util.UUID.randomUUID())
        try {
            val ck = c.contentResolver.openInputStream(uri)?.use { AssetPack.readChecked(it, stage) } ?: return@withContext "The file couldn't be read."
            "Pack checked: ${ck.file.entries.size} pictures, every checksum matches. Nothing was added (that comes with the import build)."
        } catch (e: StrictRead.Refused) { "Refused: ${e.reason}" }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { "The file couldn't be read." } // review F1: never a crash
        finally { stage.deleteRecursively() }
    } }

    /** Copies into the picked document; on failure deletes it, so no partial export is left at the destination. */
    private suspend fun deliver(c: Context, uri: Uri, write: suspend (java.io.OutputStream) -> Unit): String? = try {
        (c.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("unwritable")).use { write(it) }
        null
    } catch (e: Exception) {
        runCatching { DocumentsContract.deleteDocument(c.contentResolver, uri) }
        "Not saved: " + Redact.text(if (e is StrictRead.Refused) e.reason else e.message ?: "the file couldn't be written.")
    }

    fun place(m: com.hobbies.tracker.importx.Mapped) = ImportPlan.placeLabel(m)
}

/** Settings › About › History import (proof). */
fun LazyListScope.importProofItems() {
    if (!ImportProof.allowed) return
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { scope.launch { ImportProof.addUri(ctx, it) } } }
        HCard {
            CardTitle("History import (preview)", "Your own export files from Goodreads (CSV), MyAnimeList (XML or .xml.gz), Steam or a Hobbies portable file. Nothing is imported: this only shows what would happen.")
            Note(ImportSource.UNSUPPORTED, color = C.Faint)
            Spacer(Modifier.height(Space.xs))
            PrimaryButton(if (ImportProof.busy) "Reading…" else "Add a file to the preview", { pick.launch(arrayOf("*/*")) }, enabled = !ImportProof.busy)
            SecondaryButton("Preview my Steam games", { scope.launch { ImportProof.steam(ctx) } }, enabled = !ImportProof.busy)
            if (ImportProof.files.isNotEmpty() || ImportProof.refused != null) TextAction("Clear the preview", { ImportProof.clear() })
            ImportProof.refused?.let { StatusPill("Refused: $it", Status.WARN) }
            ImportProof.line?.let { Note(it) }
        }
    }
    val p = ImportProof.plan
    if (p != null) {
        item {
            HCard(Modifier.semantics { contentDescription = "Preview: ${p.count(RowKind.NEW)} new, ${p.count(RowKind.MATCH)} already there, ${p.count(RowKind.CONFLICT)} need a choice, ${p.skipped.size} skipped" }) {
                CardTitle("What would happen", p.sources.joinToString(" + ") { it.label })
                Note("${p.count(RowKind.NEW)} new (${p.ticked} ticked) · ${p.count(RowKind.MATCH)} already there · ${p.count(RowKind.CONFLICT)} need a choice · ${p.skipped.size} skipped" +
                    if (p.duplicates > 0) " · ${p.duplicates} exact repeats folded" else "")
                p.totals.forEach { (k, n) -> Text("$n × $k", style = MaterialTheme.typography.bodySmall, color = C.Muted) }
                Note("Imported titles would be history only: never a current pick or Up next, and they pay no rewards until you log new progress on them. Titles you already have are never changed.", color = C.Faint)
                ChoiceRow("Show", null, listOf("New", "Already there", "Needs a choice", "Skipped"), ImportProof.tab) { ImportProof.tab = it }
                StatusPill("Preview only · nothing was changed", Status.INFO)
            }
        }
        val shown: List<Pair<String, String>> = when (ImportProof.tab) {
            3 -> p.skipped.map { (src, s) -> "${src.label} row ${s.row}" to s.reason }
            else -> {
                val k = listOf(RowKind.NEW, RowKind.MATCH, RowKind.CONFLICT)[ImportProof.tab]
                p.rows.filter { it.kind == k }.map { r ->
                    val bits = listOfNotNull(r.mapped.type.label, ImportProof.place(r.mapped), r.row.rating?.let { "$it★" },
                        r.row.finishedOn?.let { "finished $it" }, if (!r.ticked && k == RowKind.NEW) "unticked" else null, r.why) + r.row.notes
                    r.row.title to bits.joinToString(" · ")
                }
            }
        }
        if (shown.isEmpty()) item { HCard { Note("Nothing here.") } }
        shown.take(200).forEachIndexed { i, (t, d) ->
            item(key = "imp-${ImportProof.tab}-$i") {
                HCard(padding = androidx.compose.foundation.layout.PaddingValues(Space.s)) {
                    Text(t, style = MaterialTheme.typography.titleSmall, color = C.Text)
                    Text(d, style = MaterialTheme.typography.bodySmall, color = C.Muted)
                }
            }
        }
        if (shown.size > 200) item { HCard { Note("…and ${shown.size - 200} more.") } }
    }
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        var msg by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
        val portable = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let { scope.launch { msg = ImportProof.exportPortable(ctx, it) } } }
        val assets = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let { scope.launch { msg = ImportProof.exportAssets(ctx, it) } } }
        val check = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { scope.launch { msg = ImportProof.checkPack(ctx, it) } } }
        HCard {
            CardTitle("Export", "Your history as a file you can open anywhere, and your pictures with checksums.")
            Note("The history file holds your library in plain text: titles, dates, progress, ratings, notes and quotes. Never your hero, keys, private box or money journal.", color = C.Amber)
            val idle = !ImportProof.exporting
            PrimaryButton(if (idle) "Export portable history (.zip)" else "Working…", { portable.launch("hobbies-history.zip") }, enabled = idle)
            SecondaryButton("Export pictures & assets (.zip)", { assets.launch("hobbies-assets.zip") }, enabled = idle)
            TextAction("Check an asset pack", { check.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = idle)
            msg?.let { Note(it) }
        }
    }
}
