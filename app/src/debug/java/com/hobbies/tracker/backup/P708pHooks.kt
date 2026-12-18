package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.importx.AssetPack
import com.hobbies.tracker.importx.ImportFiles
import com.hobbies.tracker.importx.ImportPlan
import com.hobbies.tracker.importx.Portable
import com.hobbies.tracker.importx.RowKind
import com.hobbies.tracker.importx.StrictRead
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.screens.HistoryImport
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * P7-08p (D485), Hobbies Test only: the history import preview and the export files on the device. Synthetic fixtures
 * only (assets/importx). KEY=value lines, numbers and fixed words only (never a title: the log of a public repository's
 * check is public). Steps, comma separated, run in order:
 *   reset                 : clears the preview
 *   fixture:<name>[.gz]   : adds assets/importx/<name> to the preview (".gz": gzipped on the fly first)
 *   big                   : a synthetic 10 000-row Goodreads file: BIG_ROWS, BIG_MS, BIG_HEAP_MB (read + preview)
 *   cancel                : the same file, cancelled at row 500: CANCELLED, CANCEL_FP_SAME
 *   export                : portable export through the verified temp route + strict read back: EXP_TITLES, EXP_SAME_MATCH,
 *                           EXP_SAME_NEW, EXP_FRESH_NEW, EXP_EXACT, EXP_CLEAN, EXP_ENTRIES, EXP_FAIL_LEFTOVER, EXP_TAMPER_REFUSED
 *   assets                : asset pack of the owned pictures, verified into a staging folder: AS_ENTRIES, AS_READY,
 *                           AS_BYTE_EQUAL, AS_TAMPER_REFUSED, AS_STAGE_EMPTY
 *   get                   : FILES, ROWS, NEW, MATCH, CONFLICT, SKIPPED, DUPS, TICKED, REFUSED, FP_SAME, HERO_SAME, ITEMS, LOGS, ALLOWED
 */
object P708pHooks {
    private fun heroHash(app: Context): String = File(app.filesDir, "rpg_state.json").let { if (it.isFile) Portable.sha256(it.readBytes()) else "none" }

    suspend fun step(app: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val hero0 = heroHash(app)
        val s0 = app.repo.snapshotNow()
        val fp0 = ImportPlan.fingerprint(s0.items, s0.logs)
        for (st in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                st == "reset" -> HistoryImport.clear()
                st.startsWith("fixture:") -> {
                    val name = st.removePrefix("fixture:")
                    require(Regex("^[a-z0-9.-]{1,60}$").matches(name)) { "bad fixture name" }
                    val raw = app.assets.open("importx/" + name.removeSuffix(".gz")).use { it.readBytes() }
                    val bytes = if (name.endsWith(".gz")) ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(raw) } }.toByteArray() else raw
                    HistoryImport.add(app) { ByteArrayInputStream(bytes) }
                }
                st == "big" -> {
                    val bytes = bigFile(app)
                    val rt = Runtime.getRuntime()
                    System.gc()
                    val used0 = rt.totalMemory() - rt.freeMemory()
                    val t0 = System.nanoTime()
                    val r = ImportFiles.read(ByteArrayInputStream(bytes), LocalDate.now())
                    val rows = (r as? ImportFiles.Read)?.parsed?.let { p -> ImportPlan.build(p, s0.items, s0.logs).rows.size } ?: -1
                    line("BIG_ROWS", rows)
                    line("BIG_MS", (System.nanoTime() - t0) / 1_000_000)
                    line("BIG_HEAP_MB", ((rt.totalMemory() - rt.freeMemory() - used0) / (1024 * 1024)).coerceAtLeast(0))
                }
                st == "cancel" -> {
                    var n = 0
                    val cancelled = try { ImportFiles.read(ByteArrayInputStream(bigFile(app)), LocalDate.now()) { if (++n > 500) throw CancellationException("cancel") }; false } catch (e: CancellationException) { true }
                    val s1 = app.repo.snapshotNow()
                    line("CANCELLED", cancelled)
                    line("CANCEL_FP_SAME", ImportPlan.fingerprint(s1.items, s1.logs) == fp0)
                }
                st == "export" -> export(app, ::line)
                st == "assets" -> assets(app, ::line)
                st == "get" -> {
                    val p = HistoryImport.plan
                    val s1 = app.repo.snapshotNow()
                    line("ALLOWED", HistoryImport.allowed)
                    line("FILES", HistoryImport.files.size)
                    line("ROWS", p?.rows?.size ?: 0)
                    line("NEW", p?.count(RowKind.NEW) ?: 0)
                    line("MATCH", p?.count(RowKind.MATCH) ?: 0)
                    line("CONFLICT", p?.count(RowKind.CONFLICT) ?: 0)
                    line("SKIPPED", p?.skipped?.size ?: 0)
                    line("DUPS", p?.duplicates ?: 0)
                    line("TICKED", p?.ticked ?: 0)
                    line("REFUSED", HistoryImport.refused?.let { r -> r.replace('\n', ' ').take(120) } ?: "none")
                    line("FP_SAME", ImportPlan.fingerprint(s1.items, s1.logs) == fp0 && (HistoryImport.fpBefore == null || HistoryImport.fpBefore == HistoryImport.fpAfter))
                    line("HERO_SAME", heroHash(app) == hero0)
                    // A hash of the emulator's synthetic save (titles + logs), compared across hooks by the smoke section.
                    line("FP", ImportPlan.fingerprint(s1.items, s1.logs).take(16))
                    line("HERO_FP", heroHash(app).take(16))
                    line("ITEMS", s1.items.size)
                    line("LOGS", s1.logs.size)
                }
            }
        }
    }

    private fun bigFile(app: Context): ByteArray {
        val h = app.assets.open("importx/goodreads.csv").use { it.readBytes() }.toString(Charsets.UTF_8).lineSequence().first()
        return buildString {
            append(h).append('\n')
            for (i in 1..10_000) append(i).append(",Synthetic Title ").append(i).append(",Author ").append(i % 97)
                .append(",,,,,").append(i % 6).append(",4,P,B,100,2000,2000,").append(if (i % 2 == 0) "2020/01/02" else "").append(",2019/12/01,,,")
                .append(if (i % 2 == 0) "read" else "to-read").append(",,,,0,0\n")
        }.toByteArray()
    }

    private suspend fun export(app: Context, line: (String, Any?) -> Unit) {
        val (f, s) = HistoryImport.portableNow(app)
        val target = File(app.cacheDir, "p708-export.zip")
        target.delete()
        Portable.writeVerified(File(app.cacheDir, "portable-export.zip"), f, s.items, s.logs) { it.copyTo(target, overwrite = true) }
        val back = target.inputStream().use { Portable.read(it) }
        val same = (ImportFiles.read(target.inputStream(), LocalDate.now()) as ImportFiles.Read).parsed
        val samePlan = ImportPlan.build(same, s.items, s.logs)
        val freshPlan = ImportPlan.build(same, emptyList(), emptyList())
        line("EXP_TITLES", f.titles.size)
        line("EXP_SAME_MATCH", samePlan.count(RowKind.MATCH))
        line("EXP_SAME_NEW", samePlan.count(RowKind.NEW))
        line("EXP_FRESH_NEW", freshPlan.count(RowKind.NEW))
        line("EXP_EXACT", back == f && freshPlan.rows.map { it.row.portable } == f.titles)
        // Never in it: sync state, linked ids, reward ids, the hero, keys, the private box, the money journal.
        val all = StringBuilder()
        var entries = 0
        ZipInputStream(target.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; entries++; all.append(String(z.readBytes())) } }
        val text = all.toString()
        val sec = app.repo.prefs.secrets.get()
        val keys = listOf(sec.steamKey, sec.psnNpsso, sec.psnRefresh, sec.traktAccess).filter { it.length >= 8 }
        val opIds = s.logs.mapNotNull { it.opId }.filter { it.length >= 8 }
        line("EXP_CLEAN", keys.none { text.contains(it) } && opIds.none { text.contains(it) } && listOf("\"extra\"", "\"opId\"", "\"seed\"", "\"claimed\"", "\"linkId\"", "\"rewards\"", "\"achievementPct\"").none { text.contains(it) })
        line("EXP_ENTRIES", entries)
        // A failure after the temp file was written leaves no export file anywhere.
        runCatching { Portable.writeVerified(File(app.cacheDir, "portable-export.zip"), f, s.items, s.logs) { error("interrupted") } }
        line("EXP_FAIL_LEFTOVER", app.cacheDir.listFiles()!!.count { it.name.startsWith("portable-export") })
        // A changed title in the file (checksum no longer matches) refuses the whole file.
        val tampered = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { zo -> ZipInputStream(target.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; var b = z.readBytes()
                if (e.name == Portable.JSON_NAME) b = String(b).replaceFirst("\"title\": \"", "\"title\": \"x").toByteArray()
                zo.putNextEntry(ZipEntry(e.name)); zo.write(b); zo.closeEntry() } } }
        }.toByteArray()
        line("EXP_TAMPER_REFUSED", f.titles.isEmpty() || ImportFiles.read(ByteArrayInputStream(tampered), LocalDate.now()) is ImportFiles.Refused)
        target.delete()
    }

    private suspend fun assets(app: Context, line: (String, Any?) -> Unit) {
        val lib = Libraries.get(app)
        val pack = File(app.cacheDir, "p708-assets.zip"); val stage = File(app.cacheDir, "p708-assets-stage")
        try {
            // The page's own source list (private looks left out, review F2).
            val sources = HistoryImport.pictureSources(app)
            val ready = sources.map { it.entry.sha256 }.toSet()
            val f = lib.paused { pack.outputStream().use { AssetPack.write(it, System.currentTimeMillis(), sources) } }
            val ck = pack.inputStream().use { AssetPack.readChecked(it, stage) }
            line("AS_ENTRIES", f.entries.size)
            line("AS_READY", ready.size)
            line("AS_BYTE_EQUAL", f.entries.all { e -> ck.fileOf(e.sha256).readBytes().contentEquals(lib.blobFile(e.sha256).readBytes()) })
            // One changed byte in one picture refuses the whole pack, and nothing stays in the staging folder.
            val first = f.entries.firstOrNull()?.sha256
            val bad = ByteArrayOutputStream().also { o ->
                ZipOutputStream(o).use { zo -> ZipInputStream(pack.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; var b = z.readBytes()
                    if (e.name == "files/$first") b = b.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
                    zo.putNextEntry(ZipEntry(e.name)); zo.write(b); zo.closeEntry() } } }
            }.toByteArray()
            val refused = first == null || try { AssetPack.readChecked(ByteArrayInputStream(bad), stage); false } catch (e: StrictRead.Refused) { true }
            line("AS_TAMPER_REFUSED", refused)
            line("AS_STAGE_EMPTY", !stage.exists() || stage.list().isNullOrEmpty())
        } finally { pack.delete(); stage.deleteRecursively() }
    }
}
