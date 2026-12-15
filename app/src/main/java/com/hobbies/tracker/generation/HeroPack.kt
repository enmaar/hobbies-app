package com.hobbies.tracker.generation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * P5-04b (D192 route A, D196): a **hero pack** is the result of the owner-run lab rounds (one picked look + its six-picture
 * reference sheet, optionally the puppet-pieces sheet for the rig, P5-05). The owner imports it on the phone; nothing is
 * downloaded by the app (no remote download, P4-13a F04 not triggered) and nothing is paid on the phone.
 *
 * A pack is a small zip: `manifest.json` + flat picture files. Every picture is checked against the manifest (length,
 * SHA-256, real PNG header, whole-picture decode) before anything is stored. Closeout review: PNG only (the pack builder
 * makes only PNGs; a WebP's image data can't be checked whole here). Pure (JVM unit-tested); the phone side is [HeroCreator.importPack].
 *
 * The same pack can be imported again (after a restore, or on the real app at release): the pictures are already paid,
 * so a lost draft is never asked or paid again (DEFERRED "P5-04a" A-F2, decided here).
 */
object HeroPack {
    const val FORMAT = 1
    const val KIND = "hobbies-hero-pack"
    /** The identity route of a version made from a pack (never planned on the phone's queue). */
    val ROUTE = com.hobbies.tracker.rpg.Identity.PACK_ROUTE
    /** Library source prefix: `pack:<sha256>` = a picture kept in the app's private `hero-packs/` folder. */
    const val SOURCE = "pack"
    /** The optional rig sheet (P5-05 cuts it into pieces); kept in the library, not part of [com.hobbies.tracker.rpg.Identity.SHEET]. */
    const val PIECES = "pieces"
    /**
     * D318 (owner 2026-12-15): every AI picture of a character is a clean cut-out (transparent background, soft edges),
     * never a box. In a pack that is the look, the four views, the scene figure and the puppet pieces; only the portrait
     * and the card (framed close-ups) may be opaque.
     */
    val CUTOUT = setOf("c1", "front", "side", "back", "scene", PIECES)

    /** D318: a PNG that can hold transparency (an alpha channel, or a tRNS chunk). */
    fun hasAlpha(b: ByteArray): Boolean {
        if (mimeOf(b) != "image/png" || b.size < 33) return false
        val colour = b[25].toInt() and 0xff
        if (colour == 4 || colour == 6) return true
        var o = 8
        while (o + 12 <= b.size) {
            val len = u32(b, o)
            if (String(b, o + 4, 4, Charsets.US_ASCII) == "tRNS") return true
            if (len > b.size - o - 12) return false
            o += 12 + len.toInt()
        }
        return false
    }
    const val MAX_FILES = 12
    const val MAX_PICTURE = 12L * 1024 * 1024
    const val MAX_TOTAL = 64L * 1024 * 1024
    private val NAME = Regex("^[a-z0-9][a-z0-9_-]{0,47}\\.(png|webp|json)$")
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class Picture(val slot: String, val file: String, val sha256: String, val bytes: Long, val width: Int, val height: Int, val mime: String)

    @Serializable
    data class Manifest(val format: Int, val kind: String, val route: String, val description: String, val pictures: List<Picture>)

    /** A checked pack: the manifest and each picture's bytes (by slot). */
    class Pack(val manifest: Manifest, val bytes: Map<String, ByteArray>) {
        val description get() = manifest.description
        fun picture(slot: String) = manifest.pictures.first { it.slot == slot }
    }

    fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** The picture's type from its first bytes (PNG or WebP only), or null. */
    fun mimeOf(b: ByteArray): String? = when {
        b.size >= 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte() -> "image/png"
        b.size >= 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
        else -> null
    }

    /**
     * Closeout F04: the whole picture decodes, not only its header and hash. PNG: every chunk is whole with a correct
     * CRC, IHDR is valid, IDAT inflates completely to exactly the size the IHDR promises (each row with a known filter),
     * nothing follows IEND. WebP: the RIFF container is whole (its size field, each chunk inside it, a VP8/VP8L/VP8X
     * first chunk). Pure and deterministic (JVM-tested); the phone also decodes every picture for real ([read]'s [decodes]).
     */
    fun decodeProblem(b: ByteArray, mime: String): String? = runCatching { if (mime == "image/png") pngProblem(b) else webpProblem(b) }
        .getOrElse { "unreadable (${it.javaClass.simpleName})" }

    private fun u32(b: ByteArray, o: Int): Long = ((b[o].toLong() and 0xff) shl 24) or ((b[o + 1].toLong() and 0xff) shl 16) or
        ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)

    private fun pngProblem(b: ByteArray): String? {
        if (mimeOf(b) != "image/png" || b[4] != 0x0D.toByte() || b[5] != 0x0A.toByte() || b[6] != 0x1A.toByte() || b[7] != 0x0A.toByte()) return "not a PNG"
        var o = 8
        var w = 0L; var h = 0L; var depth = 0; var colour = 0; var interlace = 0
        val idat = ByteArrayOutputStream()
        var first = true; var ended = false
        while (o < b.size) {
            if (ended) return "data after the end"
            if (o + 12 > b.size) return "a chunk is cut off"
            val len = u32(b, o)
            if (len > b.size - o - 12) return "a chunk is cut off"
            val type = String(b, o + 4, 4, Charsets.US_ASCII)
            val crc = java.util.zip.CRC32().apply { update(b, o + 4, 4 + len.toInt()) }.value
            if (crc != u32(b, o + 8 + len.toInt())) return "a chunk is damaged ($type)"
            val d = o + 8
            if (first != (type == "IHDR")) return "IHDR is not first"
            when (type) {
                "IHDR" -> {
                    if (len != 13L) return "bad IHDR"
                    w = u32(b, d); h = u32(b, d + 4); depth = b[d + 8].toInt() and 0xff; colour = b[d + 9].toInt() and 0xff
                    interlace = b[d + 12].toInt() and 0xff
                    val ok = when (colour) { 0 -> depth in setOf(1, 2, 4, 8, 16); 3 -> depth in setOf(1, 2, 4, 8); 2, 4, 6 -> depth in setOf(8, 16); else -> false }
                    if (w !in 1..LIMIT_SIDE || h !in 1..LIMIT_SIDE || !ok || b[d + 10].toInt() != 0 || b[d + 11].toInt() != 0 || interlace > 1) return "bad IHDR"
                }
                "IDAT" -> idat.write(b, d, len.toInt())
                "IEND" -> ended = true
            }
            first = false
            o += 12 + len.toInt()
        }
        if (!ended) return "no end chunk"
        val channels = when (colour) { 0, 3 -> 1; 2 -> 3; 4 -> 2; else -> 4 }
        val bits = channels * depth
        fun rowBytes(pw: Long) = (pw * bits + 7) / 8
        // Adam7 passes (start x, start y, step x, step y) or the whole picture.
        val passes = if (interlace == 0) listOf(Pair(w, h)) else listOf(
            intArrayOf(0, 0, 8, 8), intArrayOf(4, 0, 8, 8), intArrayOf(0, 4, 4, 8), intArrayOf(2, 0, 4, 4),
            intArrayOf(0, 2, 2, 4), intArrayOf(1, 0, 2, 2), intArrayOf(0, 1, 1, 2),
        ).map { (sx, sy, dx, dy) -> Pair((w - sx + dx - 1) / dx, (h - sy + dy - 1) / dy) }.map { (pw, ph) -> Pair(maxOf(pw, 0), maxOf(ph, 0)) }
        val inf = java.util.zip.Inflater()
        try {
            inf.setInput(idat.toByteArray())
            val buf = ByteArray(64 * 1024)
            var pos = 0L
            val rowStarts = ArrayList<Long>()
            var at = 0L
            for ((pw, ph) in passes) if (pw > 0 && ph > 0) repeat(ph.toInt()) { rowStarts += at; at += 1 + rowBytes(pw) }
            val want = at
            var next = 0
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) return "the picture data is cut off"
                if (pos + n > want) return "more picture data than the size says"
                while (next < rowStarts.size && rowStarts[next] < pos + n) {
                    if ((buf[(rowStarts[next] - pos).toInt()].toInt() and 0xff) > 4) return "a row has an unknown filter"
                    next++
                }
                pos += n
            }
            if (pos != want) return "the picture data is cut off"
            if (inf.remaining > 0) return "extra bytes after the picture data"
        } finally { inf.end() }
        return null
    }

    private fun le32(b: ByteArray, o: Int): Long = (b[o].toLong() and 0xff) or ((b[o + 1].toLong() and 0xff) shl 8) or
        ((b[o + 2].toLong() and 0xff) shl 16) or ((b[o + 3].toLong() and 0xff) shl 24)

    private fun webpProblem(b: ByteArray): String? {
        if (mimeOf(b) != "image/webp" || le32(b, 4) + 8 != b.size.toLong()) return "the WebP container is cut off"
        var o = 12; var first = true
        while (o < b.size) {
            if (o + 8 > b.size) return "a chunk is cut off"
            val type = String(b, o, 4, Charsets.US_ASCII); val len = le32(b, o + 4)
            if (first && type !in setOf("VP8 ", "VP8L", "VP8X")) return "no picture chunk"
            if (len > b.size - o - 8) return "a chunk is cut off"
            o += 8 + len.toInt() + (len.toInt() and 1)
            first = false
        }
        return if (o == b.size && !first) null else "the WebP container is cut off"
    }

    private val LIMIT_SIDE = com.hobbies.tracker.pictures.LibraryRules.MAX_SIDE.toLong()

    /**
     * Reads and checks a pack; throws [IOException] with a plain reason the owner can read. Never writes anything.
     * [decodes] (the phone: a real decode of every picture, closeout F04) must answer true for each picture.
     */
    fun read(input: InputStream, decodes: (ByteArray, Picture) -> Boolean = { _, _ -> true }): Pack {
        val files = LinkedHashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(input).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory || !NAME.matches(e.name)) throw IOException("This isn't a hero pack (unexpected file in it).")
                if (files.containsKey(e.name)) throw IOException("This hero pack is damaged (a file is in it twice).")
                if (files.size >= MAX_FILES) throw IOException("This hero pack has too many files.")
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = z.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    total += n
                    if (out.size() > MAX_PICTURE || total > MAX_TOTAL) throw IOException("This hero pack is too large.")
                }
                files[e.name] = out.toByteArray()
            }
        }
        val m = files["manifest.json"]?.let { runCatching { json.decodeFromString(Manifest.serializer(), String(it, Charsets.UTF_8)) }.getOrNull() }
            ?: throw IOException("This isn't a hero pack (no readable manifest).")
        problem(m)?.let { throw IOException(it) }
        val bytes = LinkedHashMap<String, ByteArray>()
        for (p in m.pictures) {
            val b = files[p.file] ?: throw IOException("This hero pack is missing a picture (${p.slot}).")
            val head = com.hobbies.tracker.pictures.ImageHeader.read(b.copyOfRange(0, minOf(b.size, 64)))
            if (b.size.toLong() != p.bytes || sha256(b) != p.sha256 || mimeOf(b) != p.mime ||
                head == null || head.mime != p.mime || head.width != p.width || head.height != p.height) throw IOException("A picture in this hero pack doesn't match its check (${p.slot}).")
            if (decodeProblem(b, p.mime) != null)
                throw IOException("A picture in this hero pack is damaged and can't be shown (${p.slot}).")
            // D318 before the full decode: a boxed figure gets the cut-out message, not "damaged".
            if (p.slot in CUTOUT && !hasAlpha(b))
                throw IOException("A character picture in this hero pack isn't cut out: it would show in a box (${p.slot}). Build the pack again.")
            if (!runCatching { decodes(b, p) }.getOrDefault(false))
                throw IOException("A picture in this hero pack is damaged or not cut out cleanly (${p.slot}). Build the pack again.")
            bytes[p.slot] = b
        }
        if (files.keys.any { it != "manifest.json" && m.pictures.none { p -> p.file == it } }) throw IOException("This hero pack has an unexpected file in it.")
        return Pack(m, bytes)
    }

    /** What is wrong with a manifest, or null: format, route, words (local check), exactly one look + the six sheet slots. */
    fun problem(m: Manifest): String? {
        val slots = m.pictures.map { it.slot }
        val sheet = com.hobbies.tracker.rpg.Identity.SHEET
        return when {
            m.format != FORMAT || m.kind != KIND -> "This hero pack is from a newer or other app version."
            m.route != ROUTE -> "This hero pack comes from an unknown picture route."
            com.hobbies.tracker.rpg.Identity.problem(m.description) != null -> "This hero pack's description can't be used."
            slots.distinct().size != slots.size -> "This hero pack is damaged (a picture is in it twice)."
            slots.count { it == "c1" } != 1 || !slots.containsAll(sheet) || slots.any { it != "c1" && it != PIECES && it !in sheet } ->
                "This hero pack must hold one chosen look and the six sheet pictures."
            m.pictures.any { !NAME.matches(it.file) || it.file == "manifest.json" || !Regex("^[0-9a-f]{64}$").matches(it.sha256) ||
                it.bytes <= 0 || it.bytes > MAX_PICTURE || it.width !in 1..com.hobbies.tracker.pictures.LibraryRules.MAX_SIDE || it.height !in 1..com.hobbies.tracker.pictures.LibraryRules.MAX_SIDE || it.mime != "image/png" } ->
                "This hero pack is damaged (a picture's details are wrong)."
            else -> null
        }
    }

    /** The app-private folder of imported pack pictures (content-addressed; outside the save, never online). */
    fun dir(filesDir: File) = File(filesDir, "hero-packs")

    /** The kept file of a picture by its SHA-256 (only lower-case hex names, so no path can be built from a ref). */
    fun file(filesDir: File, sha: String): File {
        require(Regex("^[0-9a-f]{64}$").matches(sha)) { "bad picture id" }
        return File(dir(filesDir), sha)
    }

    /** Keeps [b] as `hero-packs/<sha256>` (atomic, read back); the same bytes again: the same file. */
    fun keep(filesDir: File, b: ByteArray): File {
        val sha = sha256(b)
        val f = file(filesDir, sha)
        if (f.isFile && f.length() == b.size.toLong() && sha256(f.readBytes()) == sha) return f
        dir(filesDir).mkdirs()
        val part = File(dir(filesDir), "$sha.part")
        java.io.FileOutputStream(part).use { it.write(b); it.fd.sync() }
        if (!part.renameTo(f)) { part.delete(); throw IOException("The picture couldn't be kept.") }
        if (sha256(f.readBytes()) != sha) throw IOException("The kept picture didn't check out.")
        return f
    }
}
