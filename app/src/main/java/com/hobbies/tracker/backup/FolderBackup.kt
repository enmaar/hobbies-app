package com.hobbies.tracker.backup

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A folder the owner picked (for example in Google Drive), seen as a list of documents.
 * On the phone this is Android's document picker (SAF); in tests it is a fake that can fail on purpose.
 * Many providers (Drive among them) can't rename a file safely, so nothing here ever renames or overwrites:
 * a backup is always a new document.
 */
interface DocStore {
    /** [size]: the provider's byte count, or -1 when it doesn't say. */
    data class Doc(val id: String, val name: String, val size: Long = -1)
    fun list(): List<Doc>
    /** Creates a new, empty document and returns its id. */
    fun create(name: String): Doc
    fun write(id: String, bytes: ByteArray)
    fun read(id: String): String
    fun delete(id: String)
    /** P4-12a: a document's exact bytes (picture copies). At most [limit] bytes; more is an error. */
    fun readBytes(id: String, limit: Long): ByteArray = throw UnsupportedOperationException("This folder can't hold pictures")
    /** P4-12a: a subfolder by name (made when [create] and missing), or null when it isn't there / not supported. */
    fun subfolder(name: String, create: Boolean): DocStore? = null
    /**
     * Closeout F03: every document, or null when the provider says the listing may be incomplete (still loading, an
     * error) or listing fails. Pruning only trusts a complete listing.
     */
    fun listComplete(): List<Doc>? = runCatching { list() }.getOrNull()
}

/** Writing a backup into a picked folder, and keeping the newest few (pure, unit tested). */
object FolderBackup {
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")

    /** "<prefix>-2026-11-30-143005-a1b2.json": seconds plus a random tag, so two backups never share a name. */
    fun newName(prefix: String, now: Long, zone: ZoneId, random: () -> Int, taken: Set<String>): String {
        repeat(20) {
            val tag = "%04x".format(random() and 0xffff)
            val n = "$prefix-" + stamp.withZone(zone).format(Instant.ofEpochMilli(now)) + "-$tag.json"
            if (n !in taken) return n
        }
        error("Couldn't find a free file name in the backup folder")
    }

    /**
     * Writes [text] as a new document, reads it back and checks it. Only then are older backups of this app removed,
     * and only those whose own contents say they are ours (a Hobbies backup with this app's label).
     * A failure removes the half-written new document and leaves every older file as it was.
     */
    fun write(
        store: DocStore, text: String, prefix: String, isTestApp: Boolean, keep: Int,
        now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
        random: () -> Int = { kotlin.random.Random.nextInt() },
        pictures: PictureCopies.Plan? = null,
        /** P5-PICa (D303): told which pictures now have a checked copy in the folder (only after this backup succeeded). */
        onPicturesSafe: (Set<String>) -> Unit = {},
    ): String {
        // P4-12a (D153): every picture file this backup needs gets a checked copy first, so a backup file in the folder
        // never points to pictures that aren't there. Any failure stops the backup before its file is written.
        var chosen: Map<String, DocStore.Doc> = emptyMap()
        val pictureFolder = pictures?.takeIf { it.needed.isNotEmpty() }?.let { plan ->
            val sub = store.subfolder(PictureCopies.folderName(isTestApp), create = true)
                ?: error("Couldn't make the pictures folder inside your backup folder")
            chosen = PictureCopies.ensure(sub, plan.needed, plan.localFile)
            sub
        }
        val before = store.list()
        val doc = store.create(newName(prefix, now, zone, random, before.map { it.name }.toSet()))
        try {
            store.write(doc.id, text.toByteArray(Charsets.UTF_8))
            val back = store.read(doc.id)
            if (back != text || BackupCheck.inspect(back, isTestApp) !is Inspection.Ok) error("The new backup in the folder didn't pass its check")
            // Publication guard (review round 1 B-M2; closeout F01): now that its file is written, every picture copy this
            // backup relies on is still there and still passes its full check (length and SHA-256). Otherwise the new
            // file is removed and the backup counts as failed.
            if (pictureFolder != null) PictureCopies.stillGood(pictureFolder, pictures!!.needed, chosen)
                ?.let { error("A picture copy in your backup folder $it during the backup") }
        } catch (e: Exception) {
            runCatching { store.delete(doc.id) }
            throw e
        }
        if (pictureFolder != null) runCatching { onPicturesSafe(pictures!!.needed.keys) }
        prune(store, doc.id, prefix, isTestApp, keep)
        // P4-12a: old picture copies no kept backup needs any more (never fails the new backup).
        if (pictures != null) runCatching {
            val sub = pictureFolder ?: store.subfolder(PictureCopies.folderName(isTestApp), create = false)
            if (sub != null) PictureCopies.prune(store, sub, isTestApp, pictures)
        }
        return doc.name
    }

    /**
     * Removes our oldest backups beyond [keep] (the new one included). Only files whose own contents prove they are
     * checked backups of this same app count and can be removed; damaged, unlabelled, other-app or unrelated files
     * are never counted and never removed. Problems here never undo the new backup.
     */
    fun prune(store: DocStore, newId: String, prefix: String, isTestApp: Boolean, keep: Int) {
        val candidates = runCatching { store.list() }.getOrDefault(emptyList())
            .filter { it.id != newId && FolderNames.isOurs(it.name, prefix) }
            .sortedByDescending { it.name }
        val checked = candidates.filter { d ->
            runCatching { store.read(d.id) }.getOrNull()?.let { FolderNames.safeToDelete(it, isTestApp) } == true
        }
        checked.drop((keep - 1).coerceAtLeast(0)).forEach { d -> runCatching { store.delete(d.id) } }
    }
}

/** Saving to a file the owner picked by hand ("Save a copy to a file…"). */
object PickedFile {
    /** A picked file that already has something in it is never truncated: it may be a real backup. */
    fun problemWith(existing: String?): String? =
        if (existing.isNullOrEmpty()) null
        else "That file already has something in it, so Hobbies won't write over it. Choose a new file name instead."
}

/**
 * P4-12a (D153): the picture copies in a backup folder (pure, unit tested). One file per picture, named by its SHA-256
 * (a damaged copy gets a new file "<sha>.<n>" beside it; nothing is renamed or overwritten), in the subfolder
 * [folderName]. Written once, read back and hash-checked; reused by every later backup that needs the same picture.
 */
object PictureCopies {
    const val FOLDER = "hobbies-pictures"
    const val TEST_FOLDER = "hobbies-TEST-pictures"
    private val nameRx = Regex("^([0-9a-f]{64})(\\.[0-9]{1,3})?$")

    fun folderName(isTestApp: Boolean) = if (isTestApp) TEST_FOLDER else FOLDER

    /** The picture a copy's name says it holds, or null when the name isn't one of ours. */
    fun shaOf(name: String): String? = nameRx.matchEntire(name)?.groupValues?.get(1)

    /**
     * What a backup with pictures needs from the folder.
     * [needed]: sha256 -> entry for every file the new backup needs. [localFile]: opens this phone's checked file.
     * [localNeeded]: the files every backup kept on the phone needs (null = one of them couldn't be read: then no picture
     * copy is ever pruned). [localOk]: the file is on this phone and passes its check.
     */
    class Plan(
        val needed: Map<String, com.hobbies.tracker.pictures.PictureEntry>,
        val localFile: (String) -> java.io.InputStream?,
        val localNeeded: Set<String>?,
        val localOk: (String) -> Boolean,
    )

    private fun sha256(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /**
     * Makes sure every needed file has a good copy and returns the copy used for each (sha256 -> document). Closeout F01:
     * an existing copy counts only after it was read and passed the full check (length and SHA-256), every time; a copy
     * that fails is left as it is (never overwritten) and a new, checked copy is written beside it. Throws (plain words)
     * on any failure, so the backup file is never written.
     */
    fun ensure(folder: DocStore, needed: Map<String, com.hobbies.tracker.pictures.PictureEntry>, localFile: (String) -> java.io.InputStream?): Map<String, DocStore.Doc> {
        val docs = folder.list().toMutableList()
        val chosen = LinkedHashMap<String, DocStore.Doc>()
        for ((sha, e) in needed.toSortedMap()) {
            val existing = docs.filter { shaOf(it.name) == sha && (it.size == e.bytes || it.size < 0) }.sortedBy { it.name.length }
                .firstOrNull { good(folder, it, e) }
            if (existing != null) { chosen[sha] = existing; continue }
            val bytes = localFile(sha)?.use { it.readBytes() } ?: error("A picture is missing on this phone (${e.key}), so the backup wasn't made")
            if (bytes.size.toLong() != e.bytes || sha256(bytes) != sha) error("A picture on this phone is damaged (${e.key}), so the backup wasn't made")
            val name = (sequenceOf(sha) + (1..999).asSequence().map { "$sha.$it" }).first { n -> docs.none { it.name == n } }
            val doc = folder.create(name)
            try {
                folder.write(doc.id, bytes)
                if (!good(folder, doc, e)) error("A picture copy in your backup folder didn't pass its check")
            } catch (x: Exception) {
                runCatching { folder.delete(doc.id) }
                throw x
            }
            val made = DocStore.Doc(doc.id, name, e.bytes)
            docs += made; chosen[sha] = made
        }
        return chosen
    }

    private fun good(folder: DocStore, d: DocStore.Doc, e: com.hobbies.tracker.pictures.PictureEntry) =
        runCatching { folder.readBytes(d.id, e.bytes).let { it.size.toLong() == e.bytes && sha256(it) == e.sha256 } }.getOrDefault(false)

    /**
     * Null when every [chosen] copy can still be read and passes its full check again; else what happened.
     * Owner phone test of Hobbies Test 344 (Google Drive): a copy is looked up by the id it was created with first,
     * because Drive's folder listing can lag behind a file it just made (or show it under a new id), so "not in the
     * listing yet" is not "gone". Only when that read fails is the listing searched for any copy of the same picture.
     */
    fun stillGood(folder: DocStore, needed: Map<String, com.hobbies.tracker.pictures.PictureEntry>, chosen: Map<String, DocStore.Doc>): String? {
        var listed: List<DocStore.Doc>? = null
        for ((sha, e) in needed) {
            val d = chosen[sha] ?: return "was never made"
            if (good(folder, d, e)) continue
            val all = listed ?: runCatching { folder.list() }.getOrDefault(emptyList()).also { listed = it }
            if (all.any { it.id != d.id && shaOf(it.name) == sha && good(folder, it, e) }) continue
            return if (all.any { it.id == d.id } || readable(folder, d, e)) "stopped passing its check" else "went missing"
        }
        return null
    }

    private fun readable(folder: DocStore, d: DocStore.Doc, e: com.hobbies.tracker.pictures.PictureEntry) =
        runCatching { folder.readBytes(d.id, e.bytes + 1) }.isSuccess

    /** The copies that may hold [sha], for a restore to try in turn (each is fully checked when it is used). */
    fun candidates(folder: DocStore, sha: String): List<DocStore.Doc> =
        folder.list().filter { shaOf(it.name) == sha }.sortedBy { it.name.length }

    /**
     * Removes picture copies that no kept backup needs. Closeout F03: only when the list of kept backups is certain:
     * (1) both folders list completely ([DocStore.listComplete]); (2) every JSON file in the backup folder, whatever its
     * name (a manual "My copy.json" too), was read and passed its check, and its picture list was read: one that can't
     * be, of any kind, and nothing is removed at all; (3) none of them and none of the phone's kept backups needs the
     * copy ([Plan.localNeeded] null: nothing is removed); (4) the picture is still on this phone, checked.
     * Returns how many were removed.
     */
    fun prune(backupFolder: DocStore, pictures: DocStore, isTestApp: Boolean, plan: Plan): Int {
        val localNeeded = plan.localNeeded ?: return 0
        val backups = backupFolder.listComplete() ?: return 0
        val copies = pictures.listComplete() ?: return 0
        val keep = HashSet<String>(localNeeded)
        keep += plan.needed.keys
        for (d in backups.filter { it.name.endsWith(".json", ignoreCase = true) }) {
            val text = runCatching { backupFolder.read(d.id) }.getOrNull() ?: return 0
            val ok = BackupCheck.inspect(text, isTestApp) as? Inspection.Ok ?: return 0
            val lib = try { BackupFormat.libraryOf(ok.data) } catch (e: Exception) { return 0 } ?: continue
            keep += com.hobbies.tracker.pictures.PictureManifest.neededFiles(lib).keys
        }
        var removed = 0
        for (d in copies) {
            val sha = shaOf(d.name) ?: continue
            if (sha in keep || !plan.localOk(sha)) continue
            if (runCatching { pictures.delete(d.id) }.isSuccess) removed++
        }
        return removed
    }
}

/**
 * P4-12a (D153): a restore's first step (pure, unit tested): every picture file the backup needs is made available on
 * this phone, checked, before anything in the save changes. Files already here are checked in place; missing ones are
 * copied in from the backup folder's picture copies through [com.hobbies.tracker.pictures.PictureLibrary.adopt]
 * (staged, length/SHA-256/type/size checked, atomic). Returns why that isn't possible, or null.
 */
object PictureRestore {
    /** A copy may be read a little past its declared size, so "longer than declared" is seen as wrong bytes (quarantined). */
    private const val SLACK = 64L * 1024
    private fun mb(b: Long) = (b + 999_999) / 1_000_000

    /**
     * Review round 1 (A-F3 / B-L1, design §2 "Restore preview"): what the preview says about the pictures before anything
     * is tried: all here, how many will be copied from the backup folder (and the space they need), or how many can't
     * be found (then the restore will be refused). Finding a copy here only means one is there by name; it is fully
     * checked when the restore copies it. Null when the backup needs no picture files.
     */
    suspend fun availability(
        lib: com.hobbies.tracker.pictures.PictureLibrary,
        entries: List<com.hobbies.tracker.pictures.PictureEntry>,
        folder: suspend () -> DocStore?,
        isTestApp: Boolean,
    ): String? {
        val files = com.hobbies.tracker.pictures.PictureManifest.neededFiles(entries)
        if (files.isEmpty()) return null
        lib.descriptionProblem(entries)?.let { return "$it: the restore will be refused, nothing changes" }
        val missing = lib.missingFiles(entries)
        if (missing.isEmpty()) return "all ${files.size} picture files are on this phone and pass their check"
        val sub = runCatching { folder()?.subfolder(PictureCopies.folderName(isTestApp), create = false) }.getOrNull()
        val found = sub?.let { s -> val names = s.list().mapNotNull { PictureCopies.shaOf(it.name) }.toSet(); missing.keys.filter { it in names }.toSet() }.orEmpty()
        val inFolder = found.size
        val notFound = missing.size - inFolder
        val total = missing.values.sumOf { it.bytes }
        val space = com.hobbies.tracker.pictures.LibraryRules.roomFor(lib.freeSpace(), total, lib.reserveBytes())
        return buildString {
            append("${files.size - missing.size} of ${files.size} picture files on this phone")
            if (inFolder > 0) append(", $inFolder to copy from your backup folder (${mb(missing.filterKeys { it in found }.values.sumOf { it.bytes })} MB)")
            if (notFound > 0) append(". $notFound can't be found${if (sub == null) " (choose the backup folder with the pictures first)" else ""}: the restore will be refused, nothing changes")
            else if (!space) append(". Not enough free space: the restore will be refused, nothing changes")
        }
    }

    suspend fun prepare(
        lib: com.hobbies.tracker.pictures.PictureLibrary,
        entries: List<com.hobbies.tracker.pictures.PictureEntry>,
        folder: suspend () -> DocStore?,
        isTestApp: Boolean,
    ): String? {
        lib.descriptionProblem(entries)?.let { return "$it." }
        val missing = lib.missingFiles(entries)
        if (missing.isEmpty()) return null
        val total = missing.values.sumOf { it.bytes }
        if (!com.hobbies.tracker.pictures.LibraryRules.roomFor(lib.freeSpace(), total, lib.reserveBytes()))
            return "there isn't enough free space for ${missing.size} picture(s) (${mb(total)} MB, and Hobbies keeps ${mb(lib.reserveBytes())} MB free)."
        val f = folder()
            ?: return "${missing.size} picture(s) aren't on this phone. Choose your backup folder (the one with the pictures) under Backup folder, then try again."
        val name = PictureCopies.folderName(isTestApp)
        val sub = f.subfolder(name, create = false)
            ?: return "${missing.size} picture(s) aren't on this phone, and your backup folder has no $name folder."
        for ((sha, e) in missing.toSortedMap()) {
            var why = "not in your backup folder"
            var done = false
            for (d in PictureCopies.candidates(sub, sha)) {
                when (val r = lib.adopt(e) { java.io.ByteArrayInputStream(sub.readBytes(d.id, e.bytes + SLACK)) }) {
                    is com.hobbies.tracker.pictures.PictureLibrary.Adopted.Refused -> why = r.why
                    else -> done = true
                }
                if (done) break
            }
            if (!done) return "a picture (${e.key}) is $why."
        }
        return null
    }
}

/**
 * P5-PICa (design §2.9, closes P4-12a A-N3 for generated pictures): a picture whose bytes are missing on this phone and
 * whose server copy is gone is put back from the backup folder's checked copies, exactly as a restore does it
 * ([com.hobbies.tracker.pictures.PictureLibrary.adopt]: staged, length/SHA-256/type/size checked, atomic), then attached
 * without any network. Never buys anything.
 */
object PictureRepair {
    private const val SLACK = 64L * 1024

    /**
     * True when the row [assetId]@[version] is READY afterwards; false ONLY for a confirmed absence: no backup folder is
     * chosen, or the folder listed completely and holds no good copy (every candidate read fine and was the wrong bytes);
     * null for anything temporary (closeout F03): the row isn't here yet, the folder or a copy can't be read now, the
     * listing may be incomplete, no space, or a restore / save change came in between (closeout F04). Never buys anything.
     * The copy is read OUTSIDE the library lock (review B-1); adopting it and attaching it are each checked against the
     * restore generation and [stillOurs] under the lock ([PictureLibrary.adoptIf], [PictureLibrary.fetchIf]).
     */
    suspend fun one(lib: com.hobbies.tracker.pictures.PictureLibrary, assetId: String, version: Int, copies: DocStore?,
                    stillOurs: () -> Boolean = { true }): Boolean? {
        val g0 = lib.generationNow() ?: return null
        val row = lib.row(assetId, version) ?: return null
        if (row.state == com.hobbies.tracker.pictures.DownloadState.READY) return true
        if (copies == null) return false
        val e = com.hobbies.tracker.pictures.PictureEntry.of(row)
        val all = runCatching { copies.listComplete() }.getOrNull() ?: return null
        var temporary = false
        for (d in all.filter { PictureCopies.shaOf(it.name) == row.sha256 }.sortedBy { it.name.length }) {
            val bytes = runCatching { copies.readBytes(d.id, e.bytes + SLACK) }.getOrNull()
            if (bytes == null) { temporary = true; continue }
            val r = runCatching { lib.adoptIf(e, g0, stillOurs) { java.io.ByteArrayInputStream(bytes) } }.getOrNull()
            if (r == null) { temporary = true; continue }
            if (r is com.hobbies.tracker.pictures.PictureLibrary.Adopted.Refused) {
                if (r.why == com.hobbies.tracker.pictures.PictureLibrary.STALE) return null
                if (r.why in com.hobbies.tracker.pictures.PictureLibrary.TEMPORARY_REFUSALS) temporary = true
                continue
            }
            return when (lib.fetchIf(assetId, version, g0, stillOurs)) {
                is com.hobbies.tracker.pictures.Fetched.Ready, is com.hobbies.tracker.pictures.Fetched.AlreadyReady -> true
                else -> null   // a restore came in between, or anything unexpected: try again later
            }
        }
        if (lib.generationNow() != g0 || !stillOurs()) return null
        return if (temporary) null else false
    }

    /**
     * Closeout F02: true only when the backup folder holds, right now, a copy of [sha] that reads back whole with exactly
     * those bytes. Null/false = no proof (no ack). Reads the copy; never writes.
     */
    fun copyOk(copies: DocStore?, sha: String, bytes: Long): Boolean {
        if (copies == null || bytes <= 0) return false
        val all = runCatching { copies.listComplete() }.getOrNull() ?: return false
        return all.filter { PictureCopies.shaOf(it.name) == sha }.any { d ->
            val b = runCatching { copies.readBytes(d.id, bytes + 1) }.getOrNull()
            b != null && b.size.toLong() == bytes && com.hobbies.tracker.pictures.PictureLibrary.sha256(b) == sha
        }
    }
}
