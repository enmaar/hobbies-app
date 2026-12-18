package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.importx.AssetPack
import com.hobbies.tracker.importx.ImportPlan
import com.hobbies.tracker.importx.Imports
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.screens.HistoryImport
import kotlinx.coroutines.flow.first
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * P7-08 (D720-D724), Hobbies Test only: the confirmed history import on the real save, synthetic fixtures only
 * (assets/importx). KEY=value lines, numbers and fixed words only (never a title: a public repository's check log is
 * public). Steps, comma separated, run in order:
 *   import:<a>+<b>  : previews the fixtures and imports every default-ticked title through the page's own route, then two
 *                     reward rounds: IMP (done/stale/...), IMP_TITLES, DORMANT, FIN, MARKS_OK, XP_SAME, GOLD_SAME,
 *                     LEVEL_SAME, RUNS_SAME, MOMENTS_SAME, PICKS_SAME, COPY (a safety copy was made)
 *   stale           : previews goodreads.csv, then a +1 on an own title, then Import: STALE (true = nothing written)
 *   wake            : a +1 on one imported unfinished title, then a round: WAKE, WAKE_AWAKE, WAKE_XP (gain), WAKE_PRECLAIMED,
 *                     WAKE_HERO, WAKE_ROUND0/1 (ok|skipped|error:<kind>), WAKE_PERSISTED (claims on disk), WAKE_UNPAID (no ledger pay)
 *   finplus         : marks the run-1 finish of one imported finished title: FIN_DORMANT (stays history), FIN_XP_SAME
 *   undo            : undoes the latest import: UNDO_REMOVED, UNDO_KEPT, UNDO_LEFT (imported titles left)
 *   pack            : adds a made-up pack of this phone's own pictures (all already here) and a tampered copy:
 *                     PACK_ADDED, PACK_HERE, PACK_BLOBS_SAME, PACK_TAMPER_REFUSED
 *   get             : ITEMS, IMPORTED, DORMANT, PAST, FORMAT
 */
object P708Hooks {
    private data class HeroNow(val xp: Int, val level: Int, val gold: Int, val runs: Int, val moments: Int, val claimed: Set<String>)

    private suspend fun heroNow(app: Context): HeroNow {
        val st = app.rpgStore.state.value
        val prefs = app.repo.prefs.get()
        val h = Rpg.hero(app.repo.snapshot.first(), st, prefs.unlocked, prefs.streakFreeze)
        return HeroNow(h.xp, h.level, st.gold, st.stable.runs.values.sumOf { it.records.size }, st.pending.size, st.claimed)
    }

    /**
     * Two reward rounds. ChatGPT F06: what they did is reported, never swallowed: "ok", "skipped" (a round that did not
     * run, e.g. a restore) or "error:<kind>".
     */
    private suspend fun round(app: Context): String {
        val out = (1..2).map { runCatching { app.rpgStore.process() }.fold({ if (it) "ok" else "skipped" }, { "error:" + it.javaClass.simpleName }) }
        return out.firstOrNull { it != "ok" } ?: "ok"
    }

    /** The claims in the hero file on disk (what a restart would read), or null when it can't be read. */
    private fun claimedOnDisk(app: Context): Set<String>? = runCatching {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(java.io.File(app.filesDir, "rpg_state.json").readText()) as kotlinx.serialization.json.JsonObject
        (o["claimed"] as kotlinx.serialization.json.JsonArray).map { (it as kotlinx.serialization.json.JsonPrimitive).content }.toSet()
    }.getOrNull()

    // A targeted emulator run may start without a hero (no B03a): the reward round does nothing then, so make one first.
    private suspend fun ensureHero(app: Context) {
        if (app.rpgStore.state.value.cls == null) app.rpgStore.create(com.hobbies.tracker.rpg.HeroClass.MONK, "Import test")
    }

    private fun fixture(app: Context, name: String): ByteArray {
        require(Regex("^[a-z0-9.-]{1,60}$").matches(name)) { "bad fixture name" }
        return app.assets.open("importx/$name").use { it.readBytes() }
    }

    suspend fun step(app: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        for (st in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            when {
                st.startsWith("import:") -> import(app, st.removePrefix("import:").split('+'), ::line)
                st == "stale" -> {
                    HistoryImport.clear()
                    HistoryImport.add(app) { ByteArrayInputStream(fixture(app, "goodreads.csv")) }
                    val s0 = app.repo.snapshotNow()
                    val own = s0.items.firstOrNull { !Imports.isImported(it) && it.status == com.hobbies.tracker.data.Status.ACTIVE }
                    if (own == null) { line("STALE", "noown"); continue }
                    val logs0 = s0.logs.size
                    app.repo.plusOne(own.id)
                    if (app.repo.snapshotNow().logs.size <= logs0) { line("STALE", "noplus"); HistoryImport.clear(); continue }
                    val msg = HistoryImport.commit(app)
                    val s1 = app.repo.snapshotNow()
                    line("STALE", msg.startsWith("Your library changed") && s1.items.count { Imports.isImported(it) } == s0.items.count { Imports.isImported(it) })
                    HistoryImport.clear()
                }
                st == "wake" -> {
                    val s0 = app.repo.snapshotNow()
                    val byItem = s0.logs.groupBy { it.itemId }
                    // Review fix F2: a paused title with progress (Someday and Abandoned titles refuse a +1 by design).
                    val t = s0.items.firstOrNull { Imports.dormant(it, byItem[it.id].orEmpty()) && !Imports.importedFinish(it) &&
                        it.status == com.hobbies.tracker.data.Status.ON_HOLD && it.shelf == null && Imports.frozenIds(it).isNotEmpty() }
                    if (t == null) { line("WAKE", "none"); continue }
                    ensureHero(app)
                    line("WAKE_HERO", app.rpgStore.state.value.cls != null)
                    line("WAKE_ROUND0", round(app))
                    val h0 = heroNow(app)
                    val seq0 = app.rpgStore.state.value.ledger.seq
                    val ok = app.repo.plusOne(t.id) != null
                    line("WAKE_ROUND1", round(app))
                    val h1 = heroNow(app)
                    val s1 = app.repo.snapshotNow()
                    val i1 = s1.items.first { it.id == t.id }
                    val frozen = Imports.frozenIds(i1, s1.logs.filter { it.itemId == t.id })
                    // The pre-claim reached the hero file on disk, and nothing new in the ledger paid an imported reward.
                    line("WAKE_PERSISTED", claimedOnDisk(app)?.containsAll(frozen) ?: "unreadable")
                    line("WAKE_UNPAID", app.rpgStore.state.value.ledger.entries.filter { it.seq > seq0 }.none { it.ref in frozen })
                    line("WAKE", if (ok) "ok" else "refused")
                    line("WAKE_AWAKE", !Imports.dormant(i1, s1.logs.filter { it.itemId == t.id }))
                    line("WAKE_XP", h1.xp - h0.xp)
                    // The run-1 drops reached at import were claimed without pay before the +1 (pre-claim in the reward round).
                    line("WAKE_PRECLAIMED", frozen.isNotEmpty() && frozen.all { it in h1.claimed && it !in h0.claimed })
                }
                st == "finplus" -> {
                    val s0 = app.repo.snapshotNow()
                    val t = s0.items.firstOrNull { Imports.importedFinish(it) }
                    if (t == null) { line("FIN_DORMANT", "none"); continue }
                    ensureHero(app)
                    round(app)
                    val h0 = heroNow(app)
                    // An edit that is not a log (a note) never wakes it, and the imported finish never pays.
                    app.repo.save(t.copy(note = "synthetic note"))
                    round(app)
                    val h1 = heroNow(app)
                    val s1 = app.repo.snapshotNow()
                    val i1 = s1.items.first { it.id == t.id }
                    line("FIN_DORMANT", Imports.dormant(i1, s1.logs.filter { it.itemId == t.id }))
                    line("FIN_XP_SAME", h1.xp == h0.xp && h1.gold == h0.gold && h1.runs == h0.runs)
                }
                st == "undo" -> {
                    HistoryImport.refreshPast(app)
                    val last = HistoryImport.past.firstOrNull()
                    if (last == null) { line("UNDO_REMOVED", "none"); continue }
                    val r = app.repo.undoImport(last.importId)
                    val s1 = app.repo.snapshotNow()
                    when (r) {
                        is com.hobbies.tracker.data.Repository.UndoImportResult.Done -> { line("UNDO_REMOVED", r.removed); line("UNDO_KEPT", r.kept.size) }
                        else -> line("UNDO_REMOVED", r.javaClass.simpleName)
                    }
                    line("UNDO_LEFT", s1.items.count { it.importId == last.importId })
                }
                st == "pack" -> pack(app, ::line)
                st == "get" -> {
                    val s = app.repo.snapshotNow()
                    HistoryImport.refreshPast(app)
                    val byItem = s.logs.groupBy { it.itemId }
                    line("ITEMS", s.items.size)
                    line("IMPORTED", s.items.count { Imports.isImported(it) })
                    line("DORMANT", s.items.count { Imports.dormant(it, byItem[it.id].orEmpty()) })
                    line("PAST", HistoryImport.past.size)
                    line("FORMAT", BackupFormat.CURRENT)
                }
            }
        }
    }

    private suspend fun import(app: Context, names: List<String>, line: (String, Any?) -> Unit) {
        HistoryImport.clear()
        for (n in names) HistoryImport.add(app) { ByteArrayInputStream(fixture(app, n)) }
        val s0 = app.repo.snapshotNow()
        val picks0 = s0.items.filter { it.status == com.hobbies.tracker.data.Status.ACTIVE }.map { it.id }.sorted()
        round(app)
        val h0 = heroNow(app)
        val t0 = System.currentTimeMillis()
        val chosen = HistoryImport.picks().size
        val msg = HistoryImport.commit(app)
        round(app)
        val h1 = heroNow(app)
        val s1 = app.repo.snapshotNow()
        val byItem = s1.logs.groupBy { it.itemId }
        val mine = s1.items.filter { Imports.isImported(it) && it.id !in s0.items.map { o -> o.id }.toSet() }
        line("IMP", if (msg.startsWith("Imported")) "done" else msg.take(40).replace('\n', ' '))
        line("IMP_TITLES", "${mine.size}/$chosen")
        line("DORMANT", mine.count { Imports.dormant(it, byItem[it.id].orEmpty()) })
        line("FIN", mine.count { Imports.importedFinish(it) })
        line("MARKS_OK", mine.all { Imports.markerOk(it) })
        line("XP_SAME", h1.xp == h0.xp)
        line("GOLD_SAME", h1.gold == h0.gold)
        line("LEVEL_SAME", h1.level == h0.level)
        line("RUNS_SAME", h1.runs == h0.runs)
        line("MOMENTS_SAME", h1.moments == h0.moments)
        line("PICKS_SAME", s1.items.filter { it.status == com.hobbies.tracker.data.Status.ACTIVE }.map { it.id }.sorted() == picks0)
        line("COPY", Backups.dir(app).listFiles().orEmpty().any { f -> f.name.startsWith("before-history-import-") && (f.name.removePrefix("before-history-import-").removeSuffix(".json").toLongOrNull() ?: 0) >= t0 })
        line("FP_CHANGED", ImportPlan.fingerprint(s1.items, s1.logs) != ImportPlan.fingerprint(s0.items, s0.logs))
    }

    private suspend fun pack(app: Context, line: (String, Any?) -> Unit) {
        val lib = Libraries.get(app)
        val packFile = File(app.cacheDir, "p708-add.zip")
        try {
            val sources = HistoryImport.pictureSources(app)
            lib.paused { packFile.outputStream().use { AssetPack.write(it, System.currentTimeMillis(), sources) } }
            val blobs0 = lib.stats().blobCount
            val msg = HistoryImport.addPackFrom(app) { packFile.inputStream() }
            val n = Regex("(\\d+) added, (\\d+) already here").find(msg)
            line("PACK_ENTRIES", sources.size)
            line("PACK_ADDED", n?.groupValues?.get(1) ?: msg.take(40))
            line("PACK_HERE", n?.groupValues?.get(2) ?: "-")
            line("PACK_BLOBS_SAME", lib.stats().blobCount == blobs0)
            // One changed byte: the whole pack refused, nothing added.
            val first = sources.firstOrNull()?.entry?.sha256
            val bad = ByteArrayOutputStream().also { o ->
                ZipOutputStream(o).use { zo -> ZipInputStream(packFile.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; var b = z.readBytes()
                    if (e.name == "files/$first") b = b.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
                    zo.putNextEntry(ZipEntry(e.name)); zo.write(b); zo.closeEntry() } } }
            }.toByteArray()
            val r = HistoryImport.addPackFrom(app) { ByteArrayInputStream(bad) }
            line("PACK_TAMPER_REFUSED", first == null || (r.startsWith("Refused") && lib.stats().blobCount == blobs0))
        } finally { packFile.delete() }
    }
}
