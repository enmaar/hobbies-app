package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.LocalFiles
import com.hobbies.tracker.pictures.AssetVersion
import com.hobbies.tracker.pictures.Fetched
import com.hobbies.tracker.pictures.LibraryRules
import com.hobbies.tracker.pictures.PictureEntry
import com.hobbies.tracker.pictures.PictureLibrary
import com.hobbies.tracker.pictures.Registered
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * P5-14b (D475): the phone side of card packs, kept JVM-testable (no Android). Layout under [root] (`files/card-packs/`,
 * app-private, left out of Android's own backup like the picture library; it travels in the Hobbies backup instead):
 * - `registry.json`: the [CardPacks.Registry], replaced only by one atomic, read-back write (the commit point).
 * - `staging/`: the copy of a picked ZIP while it is checked and installed (the only files this class deletes).
 * - `pending.json`: the install journal (C03): written before the first picture is kept, removed after clean-up.
 *
 * Install steps (each a [checkpoint] so tests can stop the app there): `stage` (the ZIP copied in and checked, nothing
 * else written) → `prepare` (journal) → `assets` (every new picture kept in the library, checked, owned by `cpk:<ns>:<id>`)
 * → `commit` (the registry written) → `cleanup` (staging and journal removed). A stop before `commit` leaves the old
 * registry, and the library rows this install added (named in the journal, ChatGPT F08) are taken away again by the
 * refusal itself or by [recover] at the next start; after it, the new one. Never mixed: the registry alone says what is
 * installed. Picture files are never deleted (content-addressed, maybe shared).
 */
class CardPackStore(
    val root: File,
    private val library: suspend () -> PictureLibrary,
    private val decodes: (ByteArray) -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
    /** Tests only: called at each step ("stage", "prepare", "picture:<n>" before the n-th picture, "assets", "commit", "cleanup"); throwing stops there. */
    private val checkpoint: (String) -> Unit = {},
    /** Called right after every committed registry write (the phone refreshes its catalog there, review B-F1). */
    private val published: (CardPacks.Registry) -> Unit = {},
) {
    val registryFile get() = File(root, REGISTRY)
    val journalFile get() = File(root, JOURNAL)
    val staging get() = File(root, "staging")

    @Serializable
    data class Journal(val ns: String, val fromGen: Long, val toGen: Long, val staged: String, val startedAt: Long, val created: List<Made> = emptyList())

    /** ChatGPT F08: a library row this install adds (it wasn't on the phone before), so an unfinished install can take it away. */
    @Serializable
    data class Made(val id: String, val av: Int, val sha256: String, val ref: String)

    private val journalJson = Json { ignoreUnknownKeys = true }

    /** The registry on this phone (no file: none installed). Throws when the file is damaged (never treated as empty). */
    fun read(): CardPacks.Registry = if (!registryFile.isFile) CardPacks.Registry() else CardPacks.decode(registryFile.readText())

    private fun write(r: CardPacks.Registry) {
        CardPacks.problem(r)?.let { throw IllegalStateException("card packs: $it") }
        root.mkdirs()
        LocalFiles.writeAtomic(registryFile, CardPacks.encode(r))
        val back = read()
        published(back)
        if (CardPacks.fingerprint(back) != CardPacks.fingerprint(r)) throw IllegalStateException("The card packs didn't save correctly.")
    }

    /**
     * Start-up: an install that stopped before its commit leaves its staging copy and journal; both go, with the library rows
     * it added. Then any pack row the registry doesn't name is taken away ([removeOrphans]). Nothing else changes.
     */
    suspend fun recover(): Boolean {
        var did = false
        if (journalFile.exists()) { undoUnfinished(); did = true }
        if (registryFile.isFile && removeOrphans() > 0) did = true
        staging.listFiles()?.forEach { if (it.isFile) { it.delete(); did = true } }
        File(root, "$REGISTRY.tmp").takeIf { it.exists() }?.let { it.delete(); did = true }
        return did
    }

    // ------------------------------------------------------------------ import: stage, check, preview

    /** A checked pack waiting for the owner's confirm: its staging copy, the checks' result and the preview. */
    class Staged(val file: File, val checked: CardPacks.Checked, val plan: CardPacks.Plan, val base: String)

    /**
     * Copies the picked file into staging (at most [CardPacks.MAX_ZIP]), checks it whole and plans it against the
     * registry. Any refusal removes the staging copy: nothing else was written.
     */
    fun stage(open: () -> InputStream): Staged {
        // Review A-F6: a refused file leaves no folder behind either (a phone that never had a pack stays without one).
        val made = listOf(root, staging).filter { !it.exists() }
        staging.mkdirs()
        val f = File(staging, "pack-${clock()}-${System.nanoTime()}.zip")
        try {
            open().use { i ->
                java.io.FileOutputStream(f).use { o ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > CardPacks.MAX_ZIP) throw CardPacks.Refused("This card pack is too large (more than 50 MB).")
                        o.write(buf, 0, n)
                    }
                    o.fd.sync()
                }
            }
            val checked = CardPacks.read(f, decodes)
            val now = read()
            val plan = CardPacks.plan(now, checked)
            checkpoint("stage")
            return Staged(f, checked, plan, CardPacks.fingerprint(now))
        } catch (e: Throwable) {
            f.delete()
            made.asReversed().forEach { d -> if (d.list()?.isEmpty() == true) d.delete() }
            throw e
        }
    }

    /** The owner cancelled the preview: the staging copy goes. */
    fun discard(s: Staged) { s.file.delete() }

    // ------------------------------------------------------------------ install / update (all or nothing)

    /**
     * Installs (or updates) the staged pack with the drop switch [drops]. Returns the new registry; throws [CardPacks.Refused]
     * (nothing changed) when the registry moved since the preview, a picture conflicts, space is short or a restore ran.
     */
    suspend fun install(s: Staged, drops: Boolean): CardPacks.Registry {
        val now = clock()
        // An earlier install that stopped (and whose start-up recovery didn't run yet) is undone first.
        if (journalFile.exists()) undoUnfinished()
        removeOrphans()
        try {
            val before = read()
            // The preview was made against exactly this registry (also after a restore that wrote the same count).
            if (before.gen != s.plan.baseGen || CardPacks.fingerprint(before) != s.base) throw CardPacks.Refused("Something changed meanwhile. Open the pack again.")
            val after = CardPacks.install(before, s.checked, drops, now)
            val pack = after.pack(s.plan.ns)!!
            val lib = library()
            val m = s.checked.manifest
            // The pictures of the newest version (retired cards keep theirs). One library row per card and picture version.
            val todo = m.cards.map { d -> d to pack.card(d.id)!! }
            val created = ArrayList<Made>()
            for ((_, c) in todo) {
                val id = CardPacks.assetId(pack.ns, c.id)
                val row = lib.row(id, c.av)
                if (row != null && row.sha256 != c.sha256) throw CardPacks.Refused("This card pack's version ${c.av} had other pictures before. Raise its version.")
                if (row == null) created += Made(id, c.av, c.sha256, CardPacks.ref(pack.ns, c.id))
            }
            val missing = todo.map { it.second }.distinctBy { it.sha256 }.filter { !lib.blobFile(it.sha256).isFile }.sumOf { it.bytes }
            if (!LibraryRules.roomFor(lib.freeSpace(), missing, lib.reserveBytes()))
                throw CardPacks.Refused("There isn't enough free space for this card pack. Nothing changed.")
            root.mkdirs()
            LocalFiles.writeAtomic(journalFile, journalJson.encodeToString(Journal.serializer(), Journal(pack.ns, before.gen, after.gen, s.file.name, now, created)))
            checkpoint("prepare")
            val g0 = lib.generationNow() ?: throw CardPacks.Refused("A restore is running. Try again in a moment.")
            val ours = { runCatching { read().gen == before.gen }.getOrDefault(false) }
            for ((n, dc) in todo.withIndex()) {
                val (d, c) = dc
                if (n > 0) checkpoint("picture:$n")
                val id = CardPacks.assetId(pack.ns, c.id)
                // Phase 5 audit F06 (D585): the fast path (a reinstall) only when the picture's file here really reads back
                // with its bytes now; a missing or damaged file is written again from the pack (the library sets a damaged
                // one aside). Both paths judge the registration the same way (a conflict refuses the pack).
                val ready = lib.fileVerified(id, c.av, c.sha256)
                val ref = CardPacks.ref(pack.ns, c.id)
                if (!ready) {
                    val e = PictureEntry(id, c.av, KIND, c.sha256, c.bytes, c.mime, c.width, c.height, source(c), createdAt = now, refs = listOf(ref), need = PictureEntry.NEED_BYTES)
                    when (val a = lib.adoptIf(e, g0, ours) { CardPacks.pictureBytes(s.file, d.image).inputStream() }) {
                        is PictureLibrary.Adopted.Refused -> throw CardPacks.Refused(if (a.why == PictureLibrary.STALE) STALE_TEXT else "A picture couldn't be kept (${a.why}). Nothing changed.")
                        else -> Unit
                    }
                }
                when (val r = lib.registerIf(asset(id, c, ref, now), g0, ours)) {
                    null -> throw stale()
                    is Registered.New, is Registered.Same -> Unit
                    is Registered.Conflict -> throw CardPacks.Refused("This card pack's version ${c.av} had other pictures before. Raise its version.")
                    is Registered.Invalid -> throw CardPacks.Refused("A picture couldn't be kept (${r.reason}). Nothing changed.")
                }
                if (ready) continue
                when (val f = lib.fetchIf(id, c.av, g0, ours)) {
                    is Fetched.Ready, is Fetched.AlreadyReady -> Unit
                    null, is Fetched.Stale, Fetched.Paused -> throw stale()
                    else -> throw CardPacks.Refused("A picture couldn't be kept. Nothing changed.")
                }
            }
            checkpoint("assets")
            if (lib.generationNow() != g0 || !ours()) throw stale()
            // Review B-F1: the drop step is dated at the commit, not when the pictures started copying, so a reward paid
            // meanwhile (from the old pool) keeps that pool on a redo. The pictures depend only on versions, not on time.
            val committed = CardPacks.install(before, s.checked, drops, maxOf(now, clock()))
            write(committed)
            checkpoint("commit")
            s.file.delete()
            journalFile.delete()
            checkpoint("cleanup")
            return committed
        } catch (e: CardPacks.Refused) {
            // A clean-up that can't finish keeps the journal: the next start or install tries again.
            runCatching { cleanUp(s) }; throw e
        } catch (e: IOException) {
            runCatching { cleanUp(s) }; throw CardPacks.Refused("The card pack couldn't be installed (${e.message ?: "a file problem"}). Nothing changed.")
        } catch (e: Exception) {
            // Anything else (a cancelled screen, a failed read-back): what this install added goes, then the error goes up.
            runCatching { cleanUp(s) }; throw e
        }
    }

    /**
     * ChatGPT F08: a refused or failed install takes away the library rows it added (its journal names them), then its
     * staging copy and journal. Runs even when the caller was cancelled. A row stays when the registry names it (the commit
     * landed) or when it changed meanwhile; picture files always stay.
     */
    private suspend fun cleanUp(s: Staged) = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
        s.file.delete()
        undoUnfinished()
    }

    /**
     * Closeout review B-1: a `pack.*` row that only a pack card owns and that the registry doesn't name (an install whose
     * journal was lost) would block every backup (F06). Such rows go, with the same narrow rule as [undoUnfinished]
     * (still that one owner; picture files stay). Runs only when no install is running: at start-up and at the start of
     * an install, inside the save gate. Returns how many went; an unreadable registry removes nothing.
     */
    suspend fun removeOrphans(): Int {
        val reg = read()
        val known = HashMap<String, Pair<String, Int>>()
        for (p in reg.packs) for (c in p.cards) known[CardPacks.assetId(p.ns, c.id)] = CardPacks.ref(p.ns, c.id) to c.av
        val lib = library()
        var n = 0
        for (v in lib.rows()) {
            val ref = v.refs.singleOrNull() ?: continue
            if (!v.assetId.startsWith("pack.") || !ref.startsWith("cpk:")) continue
            val k = known[v.assetId]
            if (k != null && k.first == ref && v.version <= k.second) continue
            if (lib.removeUncommitted(v.assetId, v.version, v.sha256, ref)) n++
        }
        return n
    }

    /**
     * Undoes what the journal's install added and the registry doesn't name, then removes the journal. When the registry
     * or the library can't be read, the journal stays (the next start or install tries again) and the error goes up.
     */
    private suspend fun undoUnfinished() {
        if (!journalFile.exists()) return
        val j = runCatching { journalJson.decodeFromString(Journal.serializer(), journalFile.readText()) }.getOrNull()
        val made = j?.created.orEmpty()
        if (made.isNotEmpty()) {
            val reg = read()
            val lib = library()
            for (m in made) {
                val named = reg.packs.any { p -> p.cards.any { c -> CardPacks.assetId(p.ns, c.id) == m.id && c.av == m.av && c.sha256 == m.sha256 } }
                if (!named) lib.removeUncommitted(m.id, m.av, m.sha256, m.ref)
            }
        }
        journalFile.delete()
    }

    private fun stale() = CardPacks.Refused(STALE_TEXT)

    private fun source(c: CardPacks.Card) = "${CardPacks.SOURCE}:${c.sha256}"

    private fun asset(id: String, c: CardPacks.Card, ref: String, now: Long) = AssetVersion(
        assetId = id, version = c.av, kind = KIND, sha256 = c.sha256, bytes = c.bytes, mime = c.mime, width = c.width, height = c.height,
        source = source(c), createdAt = now, refs = setOf(ref),
    )

    // ------------------------------------------------------------------ remove, drop switch, restore

    fun remove(ns: String): CardPacks.Registry = CardPacks.remove(read(), ns, clock()).also { write(it) }

    fun setDrops(ns: String, on: Boolean): CardPacks.Registry = CardPacks.setDrops(read(), ns, on, clock()).also { write(it) }

    /** Exact restore: the registry becomes [r] (an empty one on a phone that never had packs writes nothing). */
    fun replaceForRestore(r: CardPacks.Registry) {
        // Review A-4: an older install's journal means nothing after a restore (its leftover rows, if any, are orphans now).
        journalFile.delete()
        if (r.empty && r.gen == 0L && !registryFile.exists()) return
        write(r)
    }

    /** For a backup: the registry as it is (none on a phone that never had packs). */
    fun readForBackup(): CardPacks.Registry = read()

    companion object {
        const val REGISTRY = "registry.json"
        const val JOURNAL = "pending.json"
        const val KIND = "card"
        const val STALE_TEXT = "A restore or another change ran meanwhile. Nothing changed; import the pack again."
    }
}
