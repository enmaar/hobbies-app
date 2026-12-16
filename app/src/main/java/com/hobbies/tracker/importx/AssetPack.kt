package com.hobbies.tracker.importx

import com.hobbies.tracker.pictures.ImageHeader
import com.hobbies.tracker.pictures.LibraryRules
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * One file of `hobbies-assets` v1 (D354). [kind] is the pack's own kind (this build knows only [AssetPack.KINDS]: a kind
 * a later build adds is refused here, never skipped); [use] is the picture library's label (hero, boss, card, lab, …).
 * [sensitive] is always false: sensitive looks (fitness, D201) live only in the private box and are never packed.
 */
@Serializable
data class AssetEntry(
    val sha256: String,
    val kind: String,
    val use: String,
    val bytes: Long,
    val mime: String,
    val width: Int,
    val height: Int,
    val rights: String? = null,
    val sensitive: Boolean = false,
)

@Serializable
data class AssetPackFile(val format: String, val version: Int, val createdAt: Long, val entries: List<AssetEntry>, val checksum: String)

/**
 * P7-08 (D354): the asset pack `hobbies-assets` v1, a `.zip` with `assets.json` and `files/<sha256>` for each owned picture.
 * Content-addressed: the same bytes are one entry. Reading is fully strict and **verify-all-first**: every file's size,
 * SHA-256, real picture type and dimensions must match its entry, names must be exactly `files/<64 hex>`, no unknown or
 * missing part, no unknown kind or field; any failure refuses the whole pack. This build reads it into a staging folder
 * and checks it (the Hobbies Test round trip); adding the files to the picture library is the later save-chain step (D485),
 * and even then a pack never replaces or removes a picture (same hash = same bytes).
 */
object AssetPack {
    const val FORMAT = "hobbies-assets"
    const val VERSION = 1
    const val JSON_NAME = "assets.json"
    val KINDS = setOf("picture")
    const val MAX_FILES = 5_000
    const val MAX_PACK_BYTES = 2L * 1024 * 1024 * 1024
    private val FILE_NAME = Regex("^files/[0-9a-f]{64}$")
    private val USE = Regex("^[a-z0-9][a-z0-9._-]{0,31}$")

    private val write = Json { encodeDefaults = false; explicitNulls = false; prettyPrint = true }
    private val canon = Json { encodeDefaults = true; explicitNulls = true }
    private val strict = Json { ignoreUnknownKeys = false; isLenient = false; coerceInputValues = false }

    fun checksum(entries: List<AssetEntry>): String = Portable.sha256(canon.encodeToString(ListSerializer(AssetEntry.serializer()), entries).toByteArray())

    /** What one picture would be in a pack; null when it must not be packed (sensitive) or its file is missing. */
    class Source(val entry: AssetEntry, val open: () -> InputStream)

    /** Writes the pack: entries sorted by hash, one per hash; sensitive ones are left out (never packed). */
    fun write(out: OutputStream, createdAt: Long, sources: List<Source>): AssetPackFile {
        val uniq = sources.filter { !it.entry.sensitive }.distinctBy { it.entry.sha256 }.sortedBy { it.entry.sha256 }
        require(uniq.size <= MAX_FILES) { "Too many pictures for one pack." }
        val entries = uniq.map { it.entry }
        val f = AssetPackFile(FORMAT, VERSION, createdAt, entries, checksum(entries))
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry(JSON_NAME).apply { time = 0 }); z.write(write.encodeToString(AssetPackFile.serializer(), f).toByteArray()); z.closeEntry()
            for (s in uniq) {
                z.putNextEntry(ZipEntry("files/" + s.entry.sha256).apply { time = 0 })
                s.open().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        return f
    }

    /** A checked pack: the manifest and the staged files (in [dir]), every one verified. */
    class Checked(val file: AssetPackFile, val dir: File) {
        fun fileOf(sha: String) = File(dir, sha)
    }

    /**
     * Reads and checks a pack into [dir] (emptied first). On any failure [dir] is emptied again and the pack is refused
     * whole ([StrictRead.Refused]): nothing of it is kept.
     */
    fun readChecked(input: InputStream, dir: File): Checked {
        dir.deleteRecursively(); dir.mkdirs()
        try {
            return readInto(input, dir)
        } catch (e: StrictRead.Refused) {
            dir.deleteRecursively(); throw e
        } catch (e: java.io.IOException) {
            dir.deleteRecursively(); StrictRead.refuse("The pack is not a readable zip.")
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            dir.deleteRecursively(); throw e
        } catch (e: RuntimeException) {
            // Review F1: e.g. a zip entry name that is not UTF-8 (IllegalArgumentException): refused whole, nothing kept.
            dir.deleteRecursively(); StrictRead.refuse("The pack is damaged or not in a format the app reads.")
        }
    }

    private fun readInto(input: InputStream, dir: File): Checked {
        val capped = StrictRead.Capped(input, MAX_PACK_BYTES, "The pack is bigger than 2 GB.")
        var manifest: AssetPackFile? = null
        val got = HashMap<String, Pair<Long, String>>()
        ZipInputStream(capped).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val name = e.name
                if (e.isDirectory) StrictRead.refuse("The pack has an unknown part.")
                if (name == JSON_NAME) {
                    if (manifest != null) StrictRead.refuse("The pack repeats a part.")
                    val buf = ByteArrayOutputStream()
                    StrictRead.Capped(z, 8L * 1024 * 1024, "The pack's list is too big.").copyTo(buf)
                    manifest = parse(StrictRead.utf8(buf.toByteArray().inputStream()).readText())
                    continue
                }
                if (!FILE_NAME.matches(name)) StrictRead.refuse("The pack has an unknown part.")
                // Our own writer puts the list first; a file before the list, or one the list doesn't name, refuses the
                // pack before anything of it is stored.
                val listed = manifest ?: StrictRead.refuse("The pack's list is not where it should be.")
                val sha = name.removePrefix("files/")
                if (sha in got) StrictRead.refuse("The pack repeats a part.")
                if (listed.entries.none { it.sha256 == sha }) StrictRead.refuse("The pack's files don't match its list.")
                val target = File(dir, sha)
                val md = MessageDigest.getInstance("SHA-256")
                var n = 0L
                target.outputStream().use { o ->
                    val cap = StrictRead.Capped(z, LibraryRules.MAX_BYTES, "A picture in the pack is too big.")
                    val b = ByteArray(32 * 1024)
                    while (true) { val k = cap.read(b); if (k < 0) break; md.update(b, 0, k); o.write(b, 0, k); n += k }
                }
                got[sha] = n to md.digest().joinToString("") { "%02x".format(it) }
            }
        }
        val m = manifest ?: StrictRead.refuse("This is not a Hobbies asset pack (no assets.json).")
        if (got.keys != m.entries.map { it.sha256 }.toSet()) StrictRead.refuse("The pack's files don't match its list.")
        for (e in m.entries) {
            val (n, real) = got.getValue(e.sha256)
            if (n != e.bytes || real != e.sha256) StrictRead.refuse("A picture in the pack is damaged (size or checksum).")
            val head = File(dir, e.sha256).inputStream().use { i ->
                val b = ByteArray(64 * 1024); var n0 = 0
                while (n0 < b.size) { val k = i.read(b, n0, b.size - n0); if (k < 0) break; n0 += k }
                b.copyOf(n0)
            }
            val info = ImageHeader.read(head) ?: StrictRead.refuse("A file in the pack is not a picture.")
            if (info.mime != e.mime || info.width != e.width || info.height != e.height) StrictRead.refuse("A picture in the pack is not what its list says.")
        }
        return Checked(m, dir)
    }

    fun parse(text: String): AssetPackFile {
        val f = try { strict.decodeFromString(AssetPackFile.serializer(), text) } catch (e: Exception) {
            StrictRead.refuse("The asset pack doesn't match its format (an unknown or missing field or value).")
        }
        if (f.format != FORMAT) StrictRead.refuse("This is not a Hobbies asset pack.")
        if (f.version != VERSION) StrictRead.refuse("This asset pack was made by a different app version (v${f.version}).")
        if (f.entries.size > MAX_FILES) StrictRead.refuse("The pack has too many files.")
        if (f.checksum != checksum(f.entries)) StrictRead.refuse("The asset pack's checksum doesn't match (changed or damaged).")
        if (f.entries.map { it.sha256 }.toSet().size != f.entries.size) StrictRead.refuse("The pack lists a picture twice.")
        for (e in f.entries) {
            val why = when {
                !LibraryRules.validSha(e.sha256) -> "a bad checksum"
                e.kind !in KINDS -> "a kind this app version doesn't know"
                !USE.matches(e.use) -> "a bad label"
                e.sensitive -> "a private picture (those are never packed)"
                e.bytes !in 1..LibraryRules.MAX_BYTES -> "a size out of range"
                e.mime !in LibraryRules.MIMES -> "a picture type that is not allowed"
                e.width !in 1..LibraryRules.MAX_SIDE || e.height !in 1..LibraryRules.MAX_SIDE -> "dimensions out of range"
                e.rights != null && (e.rights.isBlank() || e.rights.length > 300) -> "a bad rights line"
                else -> null
            }
            if (why != null) StrictRead.refuse("The asset pack has $why.")
        }
        return f
    }
}
