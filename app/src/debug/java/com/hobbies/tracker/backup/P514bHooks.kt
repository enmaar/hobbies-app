package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.rpg.CardPackFiles
import com.hobbies.tracker.rpg.CardPackSamples
import com.hobbies.tracker.rpg.CardPacks
import com.hobbies.tracker.rpg.PackCatalog
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.Stickers
import java.io.File

/**
 * P5-14b (D236–D238, D475–D479, G20 B37-T01), Hobbies Test only: card packs on the real phone files, picture library and
 * backup, through the same calls the Card packs page uses. Made-up sample pack and hostile fixtures only
 * ([CardPackSamples]); KEY=value lines, never card names. Commands, comma-separated, in order:
 *   hostile   every hostile fixture is staged: HOSTILE_REFUSED=<refused>/<all>; HOSTILE_SAME = registry, staging,
 *             journal and library rows unchanged
 *   install   the sample pack v1, drops off: INSTALL=ok|why, PICS_READY = every card's picture kept and checked,
 *             SAFETY = a "Before an import" copy was written first
 *   crash     the v2 update stopped at its "assets" step, then start-up recovery: CRASH_STOPPED, CRASH_KEPT (still v1,
 *             journal and staging gone)
 *   update    the sample pack v2 (one renamed, one retired, one new): UPDATE, VERSION, RETIRED_KEPT
 *   lower     v1 again: LOWER_REFUSED, nothing written (LOWER_SAME)
 *   drops     the drop switch on: DROPS, POOL (pack cards in drops now; mythic never), MYTHIC_OUT
 *   dropsoff  the drop switch off: DROPSOFF, POOL_OFF (0 now; the earlier moment keeps its pool: POOL_THEN)
 *   remove    removes the pack: REMOVE, CURRENT_AFTER (0), KEPT_ALL (every card still known for owned copies)
 *   reinstall the v2 file again: REINSTALL
 *   backup    a real backup: FILE_PACKS (the file's packs section equals the phone's registry)
 *   restore   removes the pack, then restores the newest backup: RESTORE, PACKS_BACK
 * Always printed last: BUILTIN_SAME (built-in cards unchanged), GEN, PACKS, CURRENT, PROBLEM, JOURNAL, STAGING.
 */
object P514bHooks {
    private var builtIn: Int? = null
    private var dropsOnAt = 0L

    private fun file(c: Context, name: String, bytes: ByteArray): File =
        File(c.cacheDir, "p514b-$name.zip").also { it.writeBytes(bytes) }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val store = CardPackFiles.store(app)
        if (builtIn == null) builtIn = Stickers.all.size
        suspend fun rows() = Libraries.get(app).rows()
        suspend fun snapshot() = listOf(
            store.registryFile.takeIf { it.isFile }?.readText(),
            store.journalFile.exists(),
            store.staging.listFiles()?.size ?: 0,
            rows().size,
        )
        suspend fun installPack(bytes: ByteArray, name: String, drops: Boolean? = null): String = try {
            val f = file(app, name, bytes)
            val s = CardPackFiles.stage(app) { f.inputStream() }
            CardPackFiles.install(app, s, drops ?: s.plan.dropsDefault) ?: "ok"
        } catch (e: CardPacks.Refused) { e.message ?: "refused" }
        fun safetyCopies() = File(app.filesDir, "backups").listFiles()?.count { it.name.startsWith("before-import-") } ?: 0
        fun newest() = File(app.filesDir, "backups").listFiles()?.filter { it.name.matches(Regex("hobbies-.*\\.json")) }?.maxByOrNull { it.name }

        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "hostile" -> {
                val before = snapshot()
                val all = CardPackSamples.hostile()
                var refused = 0
                for ((name, bytes) in all) {
                    val f = file(app, "h-$name", bytes)
                    val ok = try { CardPackFiles.stage(app) { f.inputStream() }.also { CardPackFiles.discard(app, it) }; false } catch (e: CardPacks.Refused) { true }
                    if (ok) refused++ else line("HOSTILE_ACCEPTED", name)
                    f.delete()
                }
                line("HOSTILE_REFUSED", "$refused/${all.size}")
                line("HOSTILE_SAME", snapshot() == before)
            }
            "install" -> {
                val copies = safetyCopies()
                line("INSTALL", installPack(CardPackSamples.pack(), "v1", drops = false))
                val p = store.read().pack(CardPackSamples.NS)
                val lib = Libraries.get(app)
                line("PICS_READY", p != null && p.cards.all { k ->
                    lib.row(CardPacks.assetId(p.ns, k.id), k.av)?.let { it.state == DownloadState.READY && it.sha256 == k.sha256 && lib.blobFile(k.sha256).isFile } == true
                })
                line("SAFETY", safetyCopies() > copies)
            }
            "crash" -> {
                // ChatGPT F08: the rows the stopped update added (its new card) go again; the rows that were there stay.
                val rowsBefore = rows().map { it.key to it.sha256 }.toSet()
                CardPackFiles.testCheckpoint = { if (it == "assets") throw java.io.IOException("Hobbies Test stop at $it") }
                val r = try { installPack(CardPackSamples.pack(CardPackSamples.V2, 2), "v2-crash") } finally { CardPackFiles.testCheckpoint = null }
                line("CRASH_STOPPED", r != "ok")
                store.recover()
                CardPackFiles.reload(app)
                line("CRASH_KEPT", store.read().pack(CardPackSamples.NS)?.version == 1 && !store.journalFile.exists() && store.staging.listFiles().orEmpty().isEmpty())
                line("CRASH_ROWS", rows().map { it.key to it.sha256 }.toSet() == rowsBefore)
            }
            "update" -> {
                line("UPDATE", installPack(CardPackSamples.pack(CardPackSamples.V2, 2), "v2"))
                val p = store.read().pack(CardPackSamples.NS)
                line("VERSION", p?.version)
                line("RETIRED_KEPT", p?.card("moss-golem")?.retired == true && PackCatalog.byId.containsKey(CardPacks.fullId(CardPackSamples.NS, "moss-golem")))
            }
            "lower" -> {
                val before = snapshot()
                line("LOWER_REFUSED", installPack(CardPackSamples.pack(), "v1-again") != "ok")
                line("LOWER_SAME", snapshot() == before)
            }
            "drops" -> {
                line("DROPS", CardPackFiles.setDrops(app, CardPackSamples.NS, true) ?: "ok")
                dropsOnAt = System.currentTimeMillis()
                val pool = Rarity.entries.flatMap { PackCatalog.pool(it, dropsOnAt) }
                line("POOL", pool.size)
                line("MYTHIC_OUT", pool.none { it.mythic })
            }
            "dropsoff" -> {
                Thread.sleep(5)
                line("DROPSOFF", CardPackFiles.setDrops(app, CardPackSamples.NS, false) ?: "ok")
                line("POOL_OFF", Rarity.entries.sumOf { PackCatalog.pool(it, System.currentTimeMillis()).size })
                line("POOL_THEN", Rarity.entries.sumOf { PackCatalog.pool(it, dropsOnAt).size })
            }
            "remove" -> {
                val known = PackCatalog.byId.keys.toSet()
                line("REMOVE", CardPackFiles.remove(app, CardPackSamples.NS) ?: "ok")
                line("CURRENT_AFTER", PackCatalog.current.size)
                line("KEPT_ALL", PackCatalog.byId.keys.containsAll(known))
            }
            "reinstall" -> line("REINSTALL", installPack(CardPackSamples.pack(CardPackSamples.V2, 2), "v2-back"))
            "backup" -> {
                line("BACKUP", if (Backups.backupNow(app).isSuccess) "ok" else "failed")
                val i = newest()?.let { Backups.inspectFile(it) } as? Inspection.Ok
                val packs = i?.data?.let { runCatching { BackupFormat.packsOf(it) }.getOrNull() }
                line("FILE_PACKS", packs != null && CardPacks.fingerprint(packs) == CardPacks.fingerprint(store.read()))
            }
            "restore" -> {
                val i = newest()?.let { Backups.inspectFile(it) }
                val want = (i as? Inspection.Ok)?.data?.let { BackupFormat.packsOf(it) }
                if (store.read().pack(CardPackSamples.NS)?.installed == true) CardPackFiles.remove(app, CardPackSamples.NS)
                line("RESTORE", if (i is Inspection.Ok) P402Hooks.restoreExact(app, i.data, StringBuilder()).javaClass.simpleName else "no-file")
                line("PACKS_BACK", want != null && CardPacks.fingerprint(want) == CardPacks.fingerprint(store.read()) && PackCatalog.registry == store.read())
            }
        }
        line("BUILTIN_SAME", Stickers.all.size == builtIn && Stickers.all.none { it.pack != null })
        val r = runCatching { store.read() }
        line("GEN", r.getOrNull()?.gen)
        line("PACKS", r.getOrNull()?.packs?.count { it.installed })
        line("CURRENT", PackCatalog.current.size)
        line("PROBLEM", r.fold({ CardPacks.problem(it) ?: "none" }, { "unreadable" }))
        line("JOURNAL", store.journalFile.exists())
        line("STAGING", store.staging.listFiles()?.size ?: 0)
    }
}
