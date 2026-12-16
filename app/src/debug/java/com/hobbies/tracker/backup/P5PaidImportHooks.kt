package com.hobbies.tracker.backup

import android.content.Context
import kotlinx.coroutines.async
import com.hobbies.tracker.generation.HeroPack
import com.hobbies.tracker.generation.PaidImport
import com.hobbies.tracker.generation.PaidPack
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.CompanionArt
import com.hobbies.tracker.rpg.CompanionPainter
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.rpg.WardrobeKeys
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.screens.PaidPreview
import java.io.File

/**
 * D385–D387 paid picture import (Hobbies Test only). Comma-separated commands, then KEY=value lines.
 *   reset      : forgets the kept picture list and the loaded pieces (library rows stay; the same import gives the same rows).
 *   map        : the made-up pack's companion c1 stands for the "P508 Manga" test title (with its companion's own rig).
 *   import     : imports the built-in made-up sample pack (as the Hero page's button does with a file).
 *   tampered   : imports the sample with one picture byte changed: refused, nothing kept.
 *   refresh    : the Hero page's quiet pass (library rows, due looks).
 *   load       : loads the test companion's painted pieces (as the Hero page does).
 *   dropkey    : takes the look key out of the save (as a restore of a format-24 save would).
 *   fault:key  : the next key-file write fails (as a full disk would).
 *   clearpieces: drops the loaded painted pieces (the Hero page's own pass must load them again).
 *   wipekeys   : deletes this phone's kept look keys (WIPED line).
 *   ensure     : makes sure the hero has its look key (ENSURED line: true when kept and in the save).
 * get lines: ERROR, STASH, BOSS_ROWS / CMP_ROWS (READY paid rows), BOSS_FILES (both stages of the sample's Pixel Behemoth
 * readable), LOOK (state of this hero version's base look), LOOK_PAID (its picture is the pack's), LOOKS, WAITING, KEY (the save
 * has a look key), KEY_FILE (keys kept outside the save for this hero), KEY_SAME (the save's key is the latest kept one),
 * KEY_ONLINE (the online copy carries a key), CMP_PAINTED (paid pieces loaded for the test companion), CMP_PIECES, PIECES_DRAWN, PAID_DRAWN (pieces drawn from painted pictures only), CALM (night or car: the Hero page loads no pictures).
 */
object P5PaidImportHooks {
    private var lastError: String = "none"
    private var oldBackup: File? = null
    private fun sampleShas(app: Context): List<String> = runCatching {
        java.util.zip.ZipInputStream(app.assets.open(PaidPreview.SAMPLE_ASSET)).use { z ->
            while (true) { val e = z.nextEntry ?: break; if (e.name == "manifest.json") return@use Regex("\"sha256\":\\s*\"([0-9a-f]{64})\"").findAll(z.readBytes().toString(Charsets.UTF_8)).map { it.groupValues[1] }.toList() }
            emptyList()
        }
    }.getOrDefault(emptyList())
    private var last: PaidImport.Done? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = app.rpgStore
        suspend fun testItem(): Long? = app.repo.allItemsOnce().firstOrNull { it.title.startsWith("P508 Manga") }?.id
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when {
            cmd == "reset" -> { PaidImport.failAtForTest = null; WardrobeKeys.failNextForTest = false; PaidImport.stashFile(app.filesDir).delete(); CompanionArt.clearPaid(); PaidImport.syntheticCompanionsForTest = null; lastError = "none"; last = null }
            cmd == "map" -> {
                val id = testItem()
                val comp = id?.let { store.state.value.stable.companions[it.toString()] }
                PaidImport.syntheticCompanionsForTest = if (id != null && comp != null) mapOf("c1" to PaidPack.PackCompanion(id, Companions.plan(comp).name)) else null
                line("MAP", PaidImport.syntheticCompanionsForTest?.get("c1")?.plan ?: "none")
            }
            cmd == "import" -> lastError = PaidImport.import(app, store.identityToken()) { app.assets.open(PaidPreview.SAMPLE_ASSET) }.let { if (it.ok) "none" else it.message }
            cmd == "tampered" -> lastError = PaidImport.import(app, store.identityToken()) {
                val b = app.assets.open(PaidPreview.SAMPLE_ASSET).use { it.readBytes() }
                // One byte inside the first picture (past the manifest) changes.
                java.io.ByteArrayInputStream(changed(b))
            }.let { if (it.ok) "none" else it.message }
            cmd == "refresh" -> last = PaidImport.refresh(app, store.identityToken())
            cmd == "load" -> {
                val id = testItem(); val comp = id?.let { store.state.value.stable.companions[it.toString()] }
                if (comp != null) {
                    val f = CompanionArt.painted(comp.form, comp.forms)
                    PaidImport.companionSheet(app, comp.item, Companions.plan(comp).name, f)?.let { sh -> CompanionArt.loadPaid(CompanionArt.paidKey(comp.item, f), Companions.plan(comp), sh.file, sh.boxes, sh.sha256) }
                }
            }
            cmd == "dropkey" -> store.updateForTest { st -> st.copy(wardrobe = st.wardrobe.copy(key = "")) }
            cmd == "fault:key" -> WardrobeKeys.failNextForTest = true
            cmd == "clearpieces" -> CompanionArt.clearPaid()
            // ChatGPT F03 evidence: interruptions, an older backup restored, a restore racing an import.
            cmd.startsWith("fault:") && cmd != "fault:key" -> PaidImport.failAtForTest = cmd.removePrefix("fault:")
            cmd == "dropsample" -> {
                // The kept list and the sample's own picture files go (as on a phone that never imported it); library rows stay.
                PaidImport.stashFile(app.filesDir).delete(); CompanionArt.clearPaid()
                val shas = sampleShas(app); shas.forEach { HeroPack.file(app.filesDir, it).delete() }
                line("SAMPLE_SHAS", shas.distinct().size)
            }
            cmd == "oldbackup" -> {
                line("OLD_BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                oldBackup = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }
            }
            cmd == "restoreold" -> {
                val i = oldBackup?.let { Backups.inspectFile(it) }
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("RESTORED_LOOK", store.state.value.wardrobe.looks.any { it.trigger == com.hobbies.tracker.rpg.Wardrobe.BASE && it.state == com.hobbies.tracker.rpg.Wardrobe.READY })
            }
            cmd == "racerestore" -> {
                // An import and a restore of the older backup at the same time; whichever order they run in, nothing breaks.
                val i = oldBackup?.let { Backups.inspectFile(it) } as? Inspection.Ok
                kotlinx.coroutines.coroutineScope {
                    val a = async { PaidImport.import(app, store.identityToken()) { app.assets.open(PaidPreview.SAMPLE_ASSET) } }
                    val b = async { if (i != null) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file" }
                    line("RACE_IMPORT", a.await().ok); line("RESTORE", b.await())
                }
            }
            cmd == "wipekeys" -> { val id = store.state.value.identity.id; WardrobeKeys.file(app.filesDir).delete(); line("WIPED", id.isNotBlank()) }
            cmd == "ensure" -> line("ENSURED", com.hobbies.tracker.generation.WardrobeJobs.ensureKey(app, store.identityToken()) != null)
        }
        val st = store.state.value
        val stash = PaidImport.readStash(app.filesDir)
        val rows = runCatching { Libraries.get(app).rows() }.getOrDefault(emptyList()).filter { it.state == DownloadState.READY }
        line("ERROR", lastError)
        line("STASH", stash.pictures.size)
        line("BOSS_ROWS", rows.count { it.assetId.startsWith("boss.paid.") })
        line("CMP_ROWS", rows.count { it.assetId.startsWith("cmp.paid.") })
        line("BOSS_FILES", (1..2).count { PaidImport.bossFile(app, "Pixel Behemoth", it) != null })
        val ver = Identity.shown(st.identity)
        val base = ver?.let { v -> st.wardrobe.looks.firstOrNull { it.identityV == v.v && it.trigger == Wardrobe.BASE } }
        line("LOOK", base?.state ?: "none")
        line("LOOK_PAID", base?.sha256 != null && base.sha256 == stash.kept("wardrobe-base")?.sha256)
        line("LOOK_ID", base?.id ?: "none")
        line("LOOKS", ver?.let { v -> st.wardrobe.looks.count { it.identityV == v.v && it.state == Wardrobe.READY } } ?: 0)
        line("WAITING", last?.waiting ?: -1)
        line("KEY", Wardrobe.KEY.matches(st.wardrobe.key))
        val kept = if (st.identity.id.isNotBlank()) WardrobeKeys.keys(app.filesDir, st.identity.id) else emptyList()
        line("KEY_FILE", kept.size)
        line("KEY_SAME", kept.isNotEmpty() && kept.last() == st.wardrobe.key)
        line("KEY_ONLINE", Ledger.forCloud(st).wardrobe.key.isNotEmpty())
        val id = testItem(); val comp = id?.let { st.stable.companions[it.toString()] }
        val pieces = comp?.let { CompanionArt.paidFor(it.item, it.form, it.forms, Companions.plan(it)) }
        line("CMP_PAINTED", pieces != null)
        line("CMP_PIECES", pieces?.size ?: 0)
        line("PIECES_DRAWN", CompanionPainter.piecesDrawn)
        line("PAID_DRAWN", CompanionPainter.paidPiecesDrawn)
        line("PENDING", PaidImport.pending.value)
        line("REVISION", PaidImport.revision.value)
        line("JOURNAL", PaidImport.journalFile(app.filesDir).exists())
        line("LOOK_NAMES", stash.looks.size)
        line("SAMPLE_FILES", sampleShas(app).distinct().count { HeroPack.file(app.filesDir, it).isFile })
        line("CALM", com.hobbies.tracker.generation.HeroCreator.calm(app.repo.prefs.get()))
        line("HERO_PACK_FILES", File(app.filesDir, "hero-packs").listFiles()?.size ?: 0)
        line("KEPT_OK", stash.pictures.all { HeroPack.file(app.filesDir, it.sha256).isFile })
    }

    private fun changed(zip: ByteArray): ByteArray {
        val files = LinkedHashMap<String, ByteArray>()
        java.util.zip.ZipInputStream(zip.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; files[e.name] = z.readBytes() } }
        val name = files.keys.first { it.endsWith(".png") }
        files[name] = files.getValue(name).copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z -> files.forEach { (n, b) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(b); z.closeEntry() } }
        return out.toByteArray()
    }
}
