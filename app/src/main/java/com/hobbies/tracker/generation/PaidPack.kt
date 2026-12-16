package com.hobbies.tracker.generation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/**
 * P5-05b / P5-07b / P5-08b preparation (D375): a **paid picture pack** holds the owner-approved lab pictures of one set
 * (wardrobe looks, boss stages, companion looks + piece sheets), already cut out (D318) by `scripts/paid-pack.py` on a
 * private machine, each with the exact paid file's hash from its lab run's provenance record. The pictures never enter
 * the public repository (D317 route; owner card D376 pending); the owner imports a pack file.
 *
 * This file only READS and CHECKS a pack: nothing is stored, nothing touches the save, backups, sync or IDs. The import
 * into the app's picture library is the RISKY follow-up batch, which also pins the exact approved slot list here
 * (today only the private builder pins it; this reader checks each set's shape: both boss stages, look + four sheets). Pure JVM (unit-tested); a phone check of the decoded
 * pictures comes in as [decodes]. A whole pack can be 60+ MB, so it is read from a [ZipFile] (random access): every
 * picture is streamed and checked once here, and the preview reads one picture at a time with [bytes] (checked again).
 */
object PaidPack {
    const val FORMAT = 1
    const val KIND = "hobbies-paid-pack"
    const val ROUTE = "lab-p5-paid"
    /** The tiny made-up pack of the Hobbies Test preview and the unit tests (`scripts/paid-pack.py --fixture`). */
    const val SYNTHETIC = "synthetic"
    val SETS = listOf("wardrobe", "boss", "companion")
    const val MAX_FILES = 40
    const val MAX_PICTURE = 12L * 1024 * 1024
    const val MAX_TOTAL = 160L * 1024 * 1024
    private val FILE = Regex("^[a-z0-9][a-z0-9_-]{0,47}\\.png$")
    private val HEX = Regex("^[0-9a-f]{64}$")
    private val WARDROBE = Regex("^wardrobe-(base|w[1-9]|a[1-3])$")
    private val BOSS = Regex("^boss-([a-z0-9]+(?:-[a-z0-9]+){0,4})-([12])$")
    private val COMPANION = Regex("^companion-(c[1-9])-(look|form[1-4])$")
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class Source(val variant: String, val run: String = "", val key: String, val logicalKey: String = "", val sha256: String, val profile: String)

    @Serializable
    data class Picture(
        val slot: String, val file: String, val sha256: String, val bytes: Long, val width: Int, val height: Int, val mime: String,
        val source: Source, val pieces: List<List<Int>> = emptyList(),
    )

    @Serializable
    data class Manifest(val format: Int, val kind: String, val route: String, val set: String, val tool: Int = 1, val pictures: List<Picture>)

    /** Which set a slot belongs to, or null for an unknown slot. */
    fun setOf(slot: String): String? = when {
        WARDROBE.matches(slot) -> "wardrobe"
        BOSS.matches(slot) -> "boss"
        COMPANION.matches(slot) -> "companion"
        else -> null
    }

    /** A boss slot's creature (slug, e.g. "save-point-warden") and stage (1 or 2), or null. */
    fun boss(slot: String): Pair<String, Int>? = BOSS.matchEntire(slot)?.let { it.groupValues[1] to it.groupValues[2].toInt() }

    /** A companion slot's id (c1..c9) and picture ("look" or "form1".."form4"), or null. */
    fun companion(slot: String): Pair<String, String>? = COMPANION.matchEntire(slot)?.let { it.groupValues[1] to it.groupValues[2] }

    /** The pack's bosses (creature slug -> both stage slots), companions (id -> look then forms), in a stable order. */
    fun bosses(m: Manifest): Map<String, List<String>> = m.pictures.mapNotNull { p -> boss(p.slot)?.let { it.first to p.slot } }
        .groupBy({ it.first }, { it.second }).toSortedMap().mapValues { (_, v) -> v.sortedBy { boss(it)!!.second } }

    fun companions(m: Manifest): Map<String, List<String>> = m.pictures.mapNotNull { p -> companion(p.slot)?.let { it.first to p.slot } }
        .groupBy({ it.first }, { it.second }).toSortedMap().mapValues { (_, v) -> v.sortedBy { s -> companion(s)!!.second.let { if (it == "look") "0" else it } } }

    /**
     * What is wrong with a manifest, or null. Real packs (route [ROUTE]) hold one set and are whole: each boss has both
     * stages, each companion its look and four piece sheets. Every picture is a PNG cut-out with its source's paid hash.
     */
    fun problem(m: Manifest, allowSynthetic: Boolean = false): String? {
        val slots = m.pictures.map { it.slot }
        val real = m.route == ROUTE
        return when {
            m.format != FORMAT || m.kind != KIND -> "This picture pack is from a newer or other app version."
            !real && !(allowSynthetic && m.route == SYNTHETIC) -> "This picture pack comes from an unknown picture route."
            real && m.set !in SETS -> "This picture pack holds an unknown set."
            m.pictures.isEmpty() || m.pictures.size >= MAX_FILES -> "This picture pack is empty or too large."
            slots.distinct().size != slots.size || m.pictures.map { it.file }.distinct().size != slots.size -> "This picture pack is damaged (a picture is in it twice)."
            m.pictures.any { setOf(it.slot) == null || (real && setOf(it.slot) != m.set) } -> "This picture pack holds a picture of an unknown kind."
            m.pictures.any { p ->
                p.file != "${p.slot}.png" || !FILE.matches(p.file) || !HEX.matches(p.sha256) || p.bytes <= 0 || p.bytes > MAX_PICTURE ||
                    p.width !in 1..com.hobbies.tracker.pictures.LibraryRules.MAX_SIDE || p.height !in 1..com.hobbies.tracker.pictures.LibraryRules.MAX_SIDE ||
                    p.mime != "image/png" || !HEX.matches(p.source.sha256) || p.source.profile !in setOf("grey", "green") || p.source.key.isBlank() || p.source.variant.isBlank()
            } -> "This picture pack is damaged (a picture's details are wrong)."
            m.pictures.any { p ->
                val sheet = companion(p.slot)?.second?.startsWith("form") == true
                (sheet && p.pieces.isEmpty()) || (!sheet && p.pieces.isNotEmpty()) || p.pieces.size > 12 ||
                    p.pieces.any { b -> b.size != 4 || b[0] < 0 || b[1] < 0 || b[2] <= 0 || b[3] <= 0 || b[0] + b[2] > p.width || b[1] + b[3] > p.height }
            } -> "This picture pack is damaged (a piece sheet's pieces are wrong)."
            bosses(m).values.any { it.size != 2 } -> "This picture pack is missing a boss stage."
            real && companions(m).values.any { it.size != 5 } -> "This picture pack is missing a companion picture."
            else -> null
        }
    }

    /** A checked pack, kept as its file: the manifest, plus [bytes] to read one picture again (re-checked). */
    class Pack(val file: File, val manifest: Manifest) {
        fun picture(slot: String) = manifest.pictures.first { it.slot == slot }
        /** The picture's bytes, read again from the pack file and checked against the manifest (never trusted twice). */
        fun bytes(slot: String): ByteArray {
            val p = picture(slot)
            val b = ZipFile(file).use { z -> z.getEntry(p.file)?.let { e -> readBounded(z, e, p.bytes) } } ?: throw IOException("A picture is missing.")
            if (b.size.toLong() != p.bytes || HeroPack.sha256(b) != p.sha256) throw IOException("A picture changed since the check (${p.slot}).")
            return b
        }
    }

    private fun readBounded(z: ZipFile, e: java.util.zip.ZipEntry, max: Long): ByteArray = z.getInputStream(e).use { i ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("A picture in this pack is larger than it says.")
        }
        out.toByteArray()
    }

    /**
     * Reads and checks the pack in [file]; throws [IOException] with a plain reason. Never writes anything.
     * Every picture: exact length and SHA-256, PNG header size, whole-picture decode (chunks, CRCs, data length), an alpha
     * channel (D318: always a cut-out), and [decodes] (the phone: a real decode with see-through corners) answers true.
     */
    fun read(file: File, allowSynthetic: Boolean = false, decodes: (ByteArray, Picture) -> Boolean = { _, _ -> true }): Pack {
        if (file.length() > MAX_TOTAL) throw IOException("This picture pack is too large.")
        val zip = runCatching { ZipFile(file) }.getOrElse { throw IOException("This isn't a picture pack (not a zip file).") }
        zip.use { z ->
            val names = z.entries().toList()
            if (names.size > MAX_FILES) throw IOException("This picture pack has too many files.")
            if (names.any { it.isDirectory || (it.name != "manifest.json" && !FILE.matches(it.name)) }) throw IOException("This isn't a picture pack (unexpected file in it).")
            if (names.map { it.name }.distinct().size != names.size) throw IOException("This picture pack is damaged (a file is in it twice).")
            val me = z.getEntry("manifest.json") ?: throw IOException("This isn't a picture pack (no manifest).")
            val m = runCatching { json.decodeFromString(Manifest.serializer(), String(readBounded(z, me, 1024L * 1024), Charsets.UTF_8)) }.getOrNull()
                ?: throw IOException("This isn't a picture pack (no readable manifest).")
            problem(m, allowSynthetic)?.let { throw IOException(it) }
            if (names.any { e -> e.name != "manifest.json" && m.pictures.none { it.file == e.name } }) throw IOException("This picture pack has an unexpected file in it.")
            var total = 0L
            for (p in m.pictures) {
                val e = z.getEntry(p.file) ?: throw IOException("This picture pack is missing a picture (${p.slot}).")
                val b = readBounded(z, e, p.bytes)
                total += b.size
                if (total > MAX_TOTAL) throw IOException("This picture pack is too large.")
                val head = com.hobbies.tracker.pictures.ImageHeader.read(b.copyOfRange(0, minOf(b.size, 64)))
                if (b.size.toLong() != p.bytes || HeroPack.sha256(b) != p.sha256 || HeroPack.mimeOf(b) != "image/png" ||
                    head == null || head.mime != p.mime || head.width != p.width || head.height != p.height)
                    throw IOException("A picture in this pack doesn't match its check (${p.slot}).")
                if (HeroPack.decodeProblem(b, p.mime) != null) throw IOException("A picture in this pack is damaged and can't be shown (${p.slot}).")
                if (!HeroPack.hasAlpha(b)) throw IOException("A picture in this pack isn't cut out: it would show in a box (${p.slot}). Build the pack again.")
                if (!runCatching { decodes(b, p) }.getOrDefault(false)) throw IOException("A picture in this pack is damaged or not cut out cleanly (${p.slot}). Build the pack again.")
            }
            return Pack(file, m)
        }
    }
}
