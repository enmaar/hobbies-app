package com.hobbies.tracker.ui.blender

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * The private Blender pack on this phone (D896, D934, D938): the pure file part, unit-tested without Android.
 *
 * The pack (pictures, movements and their data, no program code) is too big for the test APK, so the owner loads it once
 * from two or more part files made by `scripts/blender-pack.py`. Rules:
 *  - a part is checked completely (names, sizes, SHA-256, pictures) before it counts, and nothing outside its own folder
 *    is touched while that happens;
 *  - the new pack is used only when every part of the same set is there; until then the old pack keeps working;
 *  - switching is one atomic rename of the small `current` file, so a crash at any moment leaves the old or the new pack;
 *  - it is pictures only: outside the save, the Hobbies backups, sync and Android's own backup.
 */
class BlenderPackFiles(private val root: File, private val pictureOk: (ByteArray) -> Boolean = { true }) {
    @Serializable
    data class Entry(@SerialName("p") val path: String, @SerialName("b") val bytes: Long, @SerialName("s") val sha256: String)

    @Serializable
    data class Manifest(val kind: String, val format: Int, val set: String, val name: String, val part: Int, val parts: Int, val files: List<Entry>)

    /** A complete, usable pack: every path and the file behind it. */
    class Index(val set: String, val name: String, val files: Map<String, File>, val bytes: Long)

    /** After an import: which part it was, and whether the set is now complete (= in use). */
    data class Result(val part: Int, val parts: Int, val missing: List<Int>) { val complete get() = missing.isEmpty() }

    private val pointer = File(root, "current")
    private fun setDir(set: String) = File(root, "set-$set")
    private fun partDir(set: String, part: Int) = File(setDir(set), "p$part")

    /** Checks [file] (one part) and adds it. Throws [IOException] with a plain reason; the pack in use is then unchanged. */
    @Synchronized
    fun install(file: File): Result {
        if (file.length() > MAX_ZIP) throw IOException("This file is too large to be a Blender pack part.")
        val zip = runCatching { ZipFile(file) }.getOrElse { throw IOException("This isn't a Blender pack part (not a zip file).") }
        val m = zip.use { z ->
            val names = z.entries().toList().map { it.name }
            if (names.size > MAX_FILES + 1) throw IOException("This Blender pack part has too many files.")
            if (names.distinct().size != names.size) throw IOException("This Blender pack part is damaged (a file is in it twice).")
            val me = z.getEntry(MANIFEST) ?: throw IOException("This isn't a Blender pack part (no list of contents).")
            val text = read(z, me, MAX_MANIFEST)
            val m = parse(text) ?: throw IOException("This isn't a Blender pack part (its list of contents can't be read).")
            problem(m)?.let { throw IOException(it) }
            if (names.toSet() != m.files.mapTo(hashSetOf(MANIFEST)) { it.path }) throw IOException("This Blender pack part is damaged (its files don't match its list).")
            // Never let a part that only claims to belong to the pack in use touch it.
            if (current() == m.set && index() != null && part(m.set, m.part) != m) throw IOException("The parts of this pack don't belong together. Load all parts again.")
            root.mkdirs()
            val tmp = File(setDir(m.set), "p${m.part}.tmp")
            tmp.deleteRecursively()
            sweep()
            val need = m.files.sumOf { it.bytes }
            // Room is made from an unfinished other import only when it is needed; the pack in use always stays.
            if (root.usableSpace < need + SPARE) dropOthers(m.set)
            if (root.usableSpace < need + SPARE) throw IOException("Not enough free space on the phone (${need / 1_000_000 + 50} MB needed).")
            try {
                if (!tmp.mkdirs()) throw IOException("The phone could not make room for the pack.")
                for (e in m.files) {
                    val b = read(z, z.getEntry(e.path)!!, e.bytes)
                    if (b.size.toLong() != e.bytes || sha(b) != e.sha256) throw IOException("This Blender pack part is damaged (${e.path}). Download it again.")
                    if (e.path.endsWith(".webp") && !runCatching { pictureOk(b) }.getOrDefault(false)) throw IOException("A picture in this pack can't be shown (${e.path}).")
                    write(File(tmp, e.path).also { it.parentFile!!.mkdirs() }, b)
                }
                write(File(tmp, MANIFEST), text)
                // The same part again: kept when its content is still right, replaced when it is damaged.
                val to = partDir(m.set, m.part)
                if (part(m.set, m.part) == m && m.files.all { e -> File(to, e.path).let { it.length() == e.bytes && sha(it.readBytes()) == e.sha256 } }) tmp.deleteRecursively()
                else {
                    to.deleteRecursively()
                    if (!tmp.renameTo(to)) throw IOException("The phone could not store the pack.")
                }
                dropOthers(m.set)
            } catch (t: Throwable) { tmp.deleteRecursively(); setDir(m.set).delete(); throw t } // delete(): only when empty
            m
        }
        val missing = (1..m.parts).filter { n -> part(m.set, n)?.takeIf { it.parts == m.parts && whole(it) } == null }
        if (missing.isEmpty()) {
            build(m.set) ?: run { drop(m.set); throw IOException("The parts of this pack don't belong together. Load all parts again.") }
            use(m.set)
        }
        return Result(m.part, m.parts, missing)
    }

    /** Reaches the disk before anything points to it, so a power cut can't leave a pack in use with empty files. */
    private fun write(f: File, b: ByteArray) = java.io.FileOutputStream(f).use { it.write(b); it.fd.sync() }

    private fun sets() = root.listFiles().orEmpty().filter { it.name.startsWith("set-") }.map { it.name.removePrefix("set-") }

    /** Takes a set away in one step (renamed first), so a kill halfway never leaves half a set that looks like an import. */
    private fun drop(set: String) {
        val gone = File(root, "gone-$set")
        gone.deleteRecursively()
        if (setDir(set).renameTo(gone)) gone.deleteRecursively() else setDir(set).deleteRecursively()
    }
    private fun sweep() = root.listFiles().orEmpty().filter { it.name.startsWith("gone-") }.forEach { it.deleteRecursively() }

    /** Deletes every set except [keep] and the pack in use. */
    private fun dropOthers(keep: String) { val c = current(); sets().filter { it != keep && it != c }.forEach { drop(it) } }

    /** Switches to a complete set in one atomic step, then deletes the rest. */
    private fun use(set: String) {
        val next = File(root, "current.tmp")
        write(next, set.toByteArray())
        java.nio.file.Files.move(next.toPath(), pointer.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        dropOthers(set)
    }

    /** Finishes what a kill interrupted: a leftover complete set is deleted, or used when there is no working pack. */
    @Synchronized
    fun tidy() {
        sweep()
        // A part that was being unpacked when the app was killed.
        sets().forEach { s -> setDir(s).listFiles().orEmpty().filter { it.name.endsWith(".tmp") }.forEach { it.deleteRecursively() }; setDir(s).delete() }
        val works = index() != null
        val whole = sets().filter { it != current() && build(it) != null }
        if (works) whole.forEach { drop(it) } else whole.firstOrNull()?.let { use(it) }
    }

    /** The pack in use, or null when there is none or when a file is missing or cut short (then it must be loaded again). */
    @Synchronized
    fun index(): Index? = current()?.let { build(it) }

    /** An import that still waits for other parts: (parts present, parts in all), or null. */
    @Synchronized
    fun waiting(): Pair<List<Int>, Int>? {
        val inUse = index()?.set
        val set = sets().filter { s -> s != inUse && (1..MAX_PARTS).any { n -> part(s, n)?.let { whole(it) } == true } }.minByOrNull { if (it == current()) 1 else 0 } ?: return null
        val have = (1..MAX_PARTS).mapNotNull { part(set, it) }.filter { whole(it) }
        return if (have.isEmpty()) null else have.map { it.part } to have[0].parts
    }

    @Synchronized
    fun remove() { sets().forEach { drop(it) }; root.deleteRecursively() } // sets first, so a kill halfway can't bring it back

    private fun current(): String? = runCatching { pointer.readText() }.getOrNull()?.takeIf { SET.matches(it) }

    private fun part(set: String, n: Int): Manifest? =
        runCatching { File(partDir(set, n), MANIFEST).readBytes() }.getOrNull()?.let { parse(it) }?.takeIf { it.set == set && it.part == n && problem(it) == null }

    /** Every file of this part is there with its full length (a power cut can leave one short). */
    private fun whole(m: Manifest) = m.files.all { File(partDir(m.set, m.part), it.path).length() == it.bytes }

    private fun build(set: String): Index? {
        val first = part(set, 1) ?: return null
        val files = HashMap<String, File>()
        var bytes = 0L
        for (n in 1..first.parts) {
            val m = (if (n == 1) first else part(set, n)) ?: return null
            if (m.parts != first.parts || m.name != first.name) return null
            for (e in m.files) {
                val f = File(partDir(set, n), e.path)
                if (f.length() != e.bytes || files.put(e.path, f) != null) return null
                bytes += e.bytes
            }
        }
        return Index(set, first.name, files, bytes)
    }

    companion object {
        const val KIND = "hobbies-blender-pack"
        const val FORMAT = 1
        const val MANIFEST = "manifest.json"
        const val MAX_ZIP = 28L * 1024 * 1024
        const val MAX_FILES = 1500
        const val MAX_FILE = 8L * 1024 * 1024
        const val MAX_PART = 48L * 1024 * 1024
        const val MAX_PARTS = 4
        private const val MAX_MANIFEST = 1024L * 1024
        private const val SPARE = 50_000_000L
        private val SET = Regex("^[0-9a-f]{16}$")
        private val SHA = Regex("^[0-9a-f]{64}$")
        private val NAME = Regex("^[A-Za-z0-9 ._-]{1,40}$")
        /** Plain names only: no dots except the ending, so no "..", no absolute path, no hidden file, no code file. */
        private val PATH = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}(/[A-Za-z0-9][A-Za-z0-9_-]{0,63}){0,6}\\.(webp|json|rig|bin)$")
        private val json = Json { ignoreUnknownKeys = false }

        private fun parse(b: ByteArray): Manifest? = runCatching { json.decodeFromString(Manifest.serializer(), b.toString(Charsets.UTF_8)) }.getOrNull()

        /** Why this list of contents is refused, or null. */
        fun problem(m: Manifest): String? = when {
            m.kind != KIND -> "This isn't a Blender pack part."
            m.format != FORMAT -> "This Blender pack was made for another version of the app."
            !SET.matches(m.set) || !NAME.matches(m.name) || m.parts !in 1..MAX_PARTS || m.part !in 1..m.parts -> "This Blender pack part is damaged (wrong numbering)."
            m.files.isEmpty() || m.files.size > MAX_FILES || m.files.any { it.path == MANIFEST || !PATH.matches(it.path) || !SHA.matches(it.sha256) || it.bytes !in 1..MAX_FILE } ->
                "This Blender pack part has a file in it that doesn't belong there."
            // Compared without upper/lower case too, so two entries can never land on one file.
            m.files.distinctBy { it.path.lowercase() }.size != m.files.size -> "This Blender pack part is damaged (a file is in it twice)."
            m.files.sumOf { it.bytes } > MAX_PART -> "This Blender pack part is too large."
            else -> null
        }

        fun sha(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

        private fun read(z: ZipFile, e: ZipEntry, max: Long): ByteArray = try {
            z.getInputStream(e).use { readBounded(it, max) }
        } catch (x: java.util.zip.ZipException) { throw IOException("This Blender pack part is damaged. Download it again.") }
        catch (x: java.io.EOFException) { throw IOException("This Blender pack part is not complete. Download it again.") }

        fun readBounded(i: InputStream, max: Long): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = i.read(buf)
                if (n < 0) return out.toByteArray()
                if (out.size() + n > max) throw IOException("A file in this pack is larger than it says.")
                out.write(buf, 0, n)
            }
        }
    }
}
