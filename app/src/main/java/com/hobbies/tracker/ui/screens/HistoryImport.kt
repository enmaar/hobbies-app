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
 * P7-08 (D350-D355, D485/D486, D720-D724): Settings › Data › Import & export history, in both apps. Reads the owner's own
 * export files (Goodreads CSV, MyAnimeList XML, the app's portable zip) or the Steam owned-games answer and shows what a
 * confirmed import does: new, already there, needs a choice, skipped (with reasons). Only "Import" writes, through
 * [com.hobbies.tracker.data.Repository.importHistory]: a safety copy first, then all ticked titles at once as dormant
 * history that pays no rewards ([com.hobbies.tracker.importx.Imports]). Each import can be undone while its titles are
 * untouched. The exports write only the file the owner picks (and a temp copy in the cache, removed after); an asset pack
 * adds checked picture files to the store and never replaces or removes one (D723).
 */
object HistoryImport {
    /** P7-08: the page is in both apps (it was Hobbies Test only as the P7-08p preview). */
    val allowed: Boolean get() = true

    /** Rows whose default tick the owner flipped (indices into [plan]'s rows); cleared whenever the preview changes. */
    var toggled by mutableStateOf<Set<Int>>(emptySet()); private set
    var result by mutableStateOf<String?>(null); private set
    var past by mutableStateOf<List<com.hobbies.tracker.importx.Imports.Summary>>(emptyList()); private set

    fun toggle(n: Int) { toggled = if (n in toggled) toggled - n else toggled + n }
    fun picks(): Set<Int> = plan?.let { com.hobbies.tracker.importx.ImportCommit.picked(it, toggled) } ?: emptySet()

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

    fun clear() { files = emptyList(); plan = null; refused = null; line = null; tab = 0; toggled = emptySet() }

    private suspend fun rebuild(c: Context) {
        val list = files
        val (fp0, built, fp1) = withContext(Dispatchers.Default) {
            val s = c.repo.snapshotNow()
            val b = if (list.isEmpty()) null else ImportPlan.build(list, s.items, s.logs)
            val after = c.repo.snapshotNow()
            Triple(ImportPlan.fingerprint(s.items, s.logs), b, ImportPlan.fingerprint(after.items, after.logs))
        }
        fpBefore = fp0; plan = built; fpAfter = fp1; toggled = emptySet()
    }

    /** The earlier imports of this library (newest first), for the Undo list. */
    suspend fun refreshPast(c: Context) {
        past = withContext(Dispatchers.Default) { val s = c.repo.snapshotNow(); com.hobbies.tracker.importx.Imports.summaries(s.items, s.logs) }
    }

    /**
     * Imports the ticked rows of the current preview (D353: all or none, after a safety copy). On "the library changed" the
     * preview is made again from the same files, so the owner sees the new state before trying again.
     */
    suspend fun commit(c: Context): String {
        val p = plan ?: return "Nothing to import."
        val chosen = picks()
        busy = true
        try {
            val r = c.repo.importHistory(p, chosen)
            val msg = when (r) {
                is com.hobbies.tracker.data.Repository.ImportResult.Done -> { files = emptyList(); plan = null; toggled = emptySet(); "Imported ${r.ids.size} titles as history. A safety copy was made first; you can undo this below." }
                com.hobbies.tracker.data.Repository.ImportResult.Stale -> { rebuild(c); "Your library changed since the preview. Nothing was imported: check the new preview and try again." }
                com.hobbies.tracker.data.Repository.ImportResult.Busy -> "A restore is running. Nothing was imported."
                com.hobbies.tracker.data.Repository.ImportResult.Empty -> "Nothing is ticked."
                is com.hobbies.tracker.data.Repository.ImportResult.Failed -> "Nothing was imported: ${r.why}"
            }
            result = msg; refreshPast(c)
            return msg
        } finally { busy = false }
    }

    /** Undoes one import: its untouched titles go, titles used or changed since stay (named). */
    suspend fun undo(c: Context, importId: String): String {
        busy = true
        try {
            val msg = when (val r = c.repo.undoImport(importId)) {
                is com.hobbies.tracker.data.Repository.UndoImportResult.Done ->
                    "Removed ${r.removed} imported titles." + if (r.kept.isEmpty()) "" else " Kept ${r.kept.size} you used or changed since: " + r.kept.take(5).joinToString(", ") + if (r.kept.size > 5) "…" else "."
                com.hobbies.tracker.data.Repository.UndoImportResult.Busy -> "A restore is running. Nothing was removed."
                com.hobbies.tracker.data.Repository.UndoImportResult.Stale -> "A backup was restored meanwhile. Nothing was removed: try again."
                is com.hobbies.tracker.data.Repository.UndoImportResult.Failed -> "Nothing was removed: ${r.why}"
            }
            result = msg; refreshPast(c)
            if (plan != null) rebuild(c)
            return msg
        } finally { busy = false }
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

    /**
     * D723: adds an asset pack's pictures to this phone's picture store. The whole pack is read and checked first (every
     * size, checksum and picture header; any problem refuses all of it, nothing added); then the free space for the
     * missing files is checked before the first one is added. Each file is added content-addressed through the library's
     * own checked route, so a picture already here is never replaced and nothing is ever removed. Files only: which
     * picture a hero, card or title shows still comes from the save. A stop part-way leaves only whole, unused files.
     */
    suspend fun addPack(c: Context, uri: Uri): String = addPackFrom(c) { c.contentResolver.openInputStream(uri) }

    /** [addPack] from any source (the test hook passes a made-up pack). */
    suspend fun addPackFrom(c: Context, open: () -> java.io.InputStream?): String = oneAtATime { withContext(Dispatchers.IO) {
        val stage = File(c.cacheDir, "assets-add-" + java.util.UUID.randomUUID())
        try {
            val ck = open()?.use { AssetPack.readChecked(it, stage) } ?: return@withContext "The file couldn't be read."
            val lib = Libraries.get(c)
            val now = System.currentTimeMillis()
            val entries = ck.file.entries.map { packEntry(it, now) }
            val missing = lib.missingFiles(entries)
            if (missing.values.sumOf { it.bytes } > lib.freeSpace()) return@withContext "Not added: not enough free space for ${missing.size} pictures."
            var added = 0; var here = 0; val refused = mutableListOf<String>()
            for (e in entries) when (val a = lib.adopt(e) { ck.fileOf(e.sha256).inputStream() }) {
                is com.hobbies.tracker.pictures.PictureLibrary.Adopted.Added -> added++
                com.hobbies.tracker.pictures.PictureLibrary.Adopted.Here -> here++
                is com.hobbies.tracker.pictures.PictureLibrary.Adopted.Refused -> refused += a.why
            }
            "Pictures: $added added, $here already here" + if (refused.isEmpty()) "." else ", ${refused.size} not added (${refused.distinct().take(2).joinToString()})."
        } catch (e: StrictRead.Refused) { "Refused: ${e.reason}. Nothing was added." }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { "The file couldn't be read. Nothing was added." } // review F1: never a crash
        finally { stage.deleteRecursively() }
    } }

    /** The library entry an asset pack file is checked and stored as (bytes only; no owner, no row in the save). */
    fun packEntry(a: AssetEntry, now: Long) = com.hobbies.tracker.pictures.PictureEntry(
        assetId = "pack." + a.sha256.take(16), version = 1, kind = a.kind, sha256 = a.sha256, bytes = a.bytes, mime = a.mime,
        width = a.width, height = a.height, source = "asset-pack", createdAt = now, refs = emptyList(),
        need = com.hobbies.tracker.pictures.PictureEntry.NEED_BYTES,
    )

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

/** Settings › Data › Import & export history (P7-08). */
fun LazyListScope.historyImportItems() {
    if (!HistoryImport.allowed) return
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        androidx.compose.runtime.LaunchedEffect(Unit) { HistoryImport.refreshPast(ctx) }
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { scope.launch { HistoryImport.addUri(ctx, it) } } }
        HCard {
            CardTitle("Import your history", "Your own export files from Goodreads (CSV), MyAnimeList (XML or .xml.gz), Steam or a Hobbies portable file. You see what would happen first; nothing is added until you tap Import.")
            Note(ImportSource.UNSUPPORTED, color = C.Faint)
            Spacer(Modifier.height(Space.xs))
            PrimaryButton(if (HistoryImport.busy) "Working…" else "Choose a file", { pick.launch(arrayOf("*/*")) }, enabled = !HistoryImport.busy)
            SecondaryButton("Read my Steam games", { scope.launch { HistoryImport.steam(ctx) } }, enabled = !HistoryImport.busy)
            if (HistoryImport.files.isNotEmpty() || HistoryImport.refused != null) TextAction("Clear", { HistoryImport.clear() })
            HistoryImport.refused?.let { StatusPill("Refused: $it", Status.WARN) }
            HistoryImport.line?.let { Note(it) }
            HistoryImport.result?.let { Note(it, color = C.Text) }
        }
    }
    val p = HistoryImport.plan
    if (p != null) {
        val chosen = HistoryImport.picks()
        item {
            val ctx = LocalContext.current
            val scope = rememberCoroutineScope()
            HCard(Modifier.semantics { contentDescription = "Preview: ${p.count(RowKind.NEW)} new, ${p.count(RowKind.MATCH)} already there, ${p.count(RowKind.CONFLICT)} need a choice, ${p.skipped.size} skipped, ${chosen.size} ticked" }) {
                CardTitle("What would happen", p.sources.joinToString(" + ") { it.label })
                Note("${p.count(RowKind.NEW)} new · ${p.count(RowKind.MATCH)} already there · ${p.count(RowKind.CONFLICT)} need a choice · ${p.skipped.size} skipped" +
                    if (p.duplicates > 0) " · ${p.duplicates} exact repeats folded" else "")
                p.totals.forEach { (k, n) -> Text("$n × $k", style = MaterialTheme.typography.bodySmall, color = C.Muted) }
                Note("Imported titles are history only: never a current pick or Up next, and they pay no rewards. A title wakes up when you log new progress on it, and then only that new progress counts. Titles you already have are never changed.", color = C.Faint)
                ChoiceRow("Show", "Tap a new title or one that needs a choice to tick or untick it.", listOf("New", "Already there", "Needs a choice", "Skipped"), HistoryImport.tab) { HistoryImport.tab = it }
                PrimaryButton(if (HistoryImport.busy) "Working…" else "Import ${chosen.size} titles", { scope.launch { HistoryImport.commit(ctx) } }, enabled = !HistoryImport.busy && chosen.isNotEmpty())
            }
        }
        val shown: List<Triple<Int?, String, String>> = when (HistoryImport.tab) {
            3 -> p.skipped.map { (src, sk) -> Triple(null, "${src.label} row ${sk.row}", sk.reason) }
            else -> {
                val k = listOf(RowKind.NEW, RowKind.MATCH, RowKind.CONFLICT)[HistoryImport.tab]
                p.rows.indices.filter { p.rows[it].kind == k }.map { n ->
                    val r = p.rows[n]
                    val bits = listOfNotNull(r.mapped.type.label, HistoryImport.place(r.mapped), r.row.rating?.let { "$it★" },
                        r.row.finishedOn?.let { "finished $it" }, r.why) + r.row.notes
                    Triple(if (k == RowKind.MATCH) null else n, r.row.title, bits.joinToString(" · "))
                }
            }
        }
        if (shown.isEmpty()) item { HCard { Note("Nothing here.") } }
        shown.take(200).forEachIndexed { i, (n, t, d) ->
            item(key = "imp-${HistoryImport.tab}-$i") {
                HCard(padding = androidx.compose.foundation.layout.PaddingValues(Space.s)) {
                    if (n == null) {
                        Text(t, style = MaterialTheme.typography.titleSmall, color = C.Text)
                        Text(d, style = MaterialTheme.typography.bodySmall, color = C.Muted)
                    } else {
                        com.hobbies.tracker.ui.components.SwitchRow(t, d, checked = n in chosen, enabled = !HistoryImport.busy) { HistoryImport.toggle(n) }
                    }
                }
            }
        }
        if (shown.size > 200) item { HCard { Note("…and ${shown.size - 200} more.") } }
    }
    if (HistoryImport.past.isNotEmpty()) item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        HCard {
            CardTitle("Earlier imports", "Undo removes the titles you haven't used or changed since; the rest stay.")
            HistoryImport.past.forEach { sm ->
                val day = java.time.Instant.ofEpochMilli(sm.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                Note("$day · ${sm.sources.joinToString(" + ") { it.label }} · ${sm.titles} titles (${sm.untouched} untouched)")
                TextAction("Undo this import", { scope.launch { HistoryImport.undo(ctx, sm.importId) } }, enabled = !HistoryImport.busy && sm.untouched > 0,
                    danger = true, description = "Undo the import of $day")
            }
        }
    }
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        var msg by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
        val portable = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let { scope.launch { msg = HistoryImport.exportPortable(ctx, it) } } }
        val assets = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let { scope.launch { msg = HistoryImport.exportAssets(ctx, it) } } }
        val add = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { scope.launch { msg = HistoryImport.addPack(ctx, it) } } }
        HCard {
            CardTitle("Export", "Your history as a file you can open anywhere, and your pictures with checksums.")
            Note("The history file holds your library in plain text: titles, dates, progress, ratings, notes and quotes. Never your hero, keys, private box or money journal.", color = C.Amber)
            val idle = !HistoryImport.exporting
            PrimaryButton(if (idle) "Export portable history (.zip)" else "Working…", { portable.launch("hobbies-history.zip") }, enabled = idle)
            SecondaryButton("Export pictures & assets (.zip)", { assets.launch("hobbies-assets.zip") }, enabled = idle)
            TextAction("Add pictures from an asset pack", { add.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = idle)
            msg?.let { Note(it) }
        }
    }
}
