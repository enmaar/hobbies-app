package com.hobbies.tracker.rpg

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Inflater

/**
 * P5-14b (design `P5-14b_design.md`, D236–D238, owner G20 card "A: Approve these rules" 2026-12-16; build picks D475–D479):
 * card packs, the owner's own card sets from a local ZIP file. Pure Kotlin (no Android), so every rule is unit-tested.
 *
 * A pack is one `.zip` with `pack.json` at its root and WebP/PNG pictures under `cards/`. Nothing else: no code, no
 * scripts, fonts, HTML or nested archives. [read] checks the whole file BEFORE anything is written outside app-private
 * staging (G20 threat model, §3.2): the ZIP structure is read from its own central directory (no platform ZIP reader
 * decides what a name means), every name, size, ratio, type and picture is checked, every byte is inflated and counted.
 *
 * Installed packs live in the [PackRegistry] (its own file, one atomic write per change; D475) and their pictures in the
 * picture library (P4-11) as `pack.<ns>.<id>` assets. A pack never grants a card: its cards enter earned drop pools only
 * while "add to drops" is on, from that moment ([PackStep], D238), and can be crafted (P5-14). Owned cards are never
 * taken away (update, retire, remove).
 */
object CardPacks {
    const val FORMAT = 1
    const val MANIFEST = "pack.json"
    const val CARDS_DIR = "cards/"

    // ------------------------------------------------------------------ G20 limits (owner-approved, §3.2)
    const val MAX_ZIP = 50L * 1024 * 1024
    const val MAX_ENTRIES = 500
    const val MAX_IMAGE = 4L * 1024 * 1024
    const val MAX_TOTAL = 150L * 1024 * 1024
    const val MAX_RATIO = 20L
    const val MAX_MANIFEST = 256L * 1024
    const val MIN_SIDE = 256
    const val MAX_SIDE = 2048

    // ------------------------------------------------------------------ build bounds (D476)
    const val MAX_PACKS = 50
    const val MAX_CARDS = 500
    const val MAX_SETS = 50
    const val MAX_STEPS = 1000
    const val MAX_NAME = 60
    const val MAX_TITLE = 60
    const val MAX_RIGHTS = 500

    val NS = Regex("^[a-z0-9-]{3,32}$")
    val LOCAL_ID = Regex("^[a-z0-9-]{1,48}$")
    private val IMAGE = Regex("^cards/[a-z0-9][a-z0-9_-]{0,63}\\.(png|webp)$")
    private val SHA = Regex("^[0-9a-f]{64}$")

    /** Reserved namespaces: the built-in sets (any case), the app's own id kinds, and anything starting with `hobbies`. */
    fun reserved(ns: String): Boolean {
        val n = ns.lowercase()
        // Review B-F8: also the app's other id kinds (D128 / wire contract), so a pack id never reads like one of them.
        return n in setOf("ff9", "ffx", "so3", "crd", "ent", "craft", "run", "enc", "rwd", "ast", "job", "imp", "pack", "cpk", "set", "undo", "fix", "drop", "kill", "chest", "level", "shop") ||
            n.startsWith("hobbies")
    }

    /** A pack card's id everywhere (save, ledger, card records): `<namespace>:<id>`. */
    fun fullId(ns: String, id: String) = "$ns:$id"
    /** Its picture in the library (P4-11 ids: lower-case letters, digits, '.', '-'). */
    fun assetId(ns: String, id: String) = "pack.$ns.$id"
    /** The owner ref of its picture rows. */
    fun ref(ns: String, id: String) = "cpk:$ns:$id"
    /** The library source of a pack picture: the checked bytes already in the blob store. */
    const val SOURCE = "cpack"

    /** Every refusal the owner can read (shown as is; never a stack trace). */
    class Refused(msg: String) : IOException(msg)

    private fun no(msg: String): Nothing = throw Refused(msg)

    // ------------------------------------------------------------------ the manifest (strict schema)

    @Serializable
    data class SetDef(
        val id: String,
        val title: String,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val completionTitle: String? = null,
    )

    @Serializable
    data class CardDef(
        val id: String,
        val name: String,
        val set: String,
        val rarity: String,
        val kind: String,
        val image: String,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val spoiler: Boolean = false,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val mythic: Boolean = false,
    )

    @Serializable
    data class Manifest(
        val format: Int,
        val namespace: String,
        val version: Int,
        val title: String,
        /** D237 (owner card, option C): optional; the pack art stays on the phone and in own backups. */
        @EncodeDefault(EncodeDefault.Mode.NEVER) val rights: String? = null,
        val sets: List<SetDef>,
        val cards: List<CardDef>,
    )

    /** Strict: an unknown field, a wrong type or anything lenient refuses the pack. */
    private val strict = Json { ignoreUnknownKeys = false; isLenient = false; allowSpecialFloatingPointValues = false; coerceInputValues = false }
    internal val canon = Json { encodeDefaults = false; explicitNulls = false }

    /** Plain text: trimmed, 1..[max] characters, no control characters. */
    fun textOk(s: String?, max: Int): Boolean = s != null && s.isNotEmpty() && s.length <= max && s == s.trim() && s.none { it.isISOControl() }

    /** What is wrong with a manifest (the owner can read it), or null. */
    fun manifestProblem(m: Manifest): String? {
        if (m.format != FORMAT) return "This card pack is from a newer or other app version."
        if (!NS.matches(m.namespace)) return "This card pack's name (namespace) isn't valid: use 3-32 lower-case letters, digits or '-'."
        if (reserved(m.namespace)) return "This card pack uses a reserved name (${m.namespace})."
        if (m.version !in 1..1_000_000) return "This card pack's version isn't valid."
        if (!textOk(m.title, MAX_TITLE)) return "This card pack's title isn't valid."
        if (m.rights != null && !textOk(m.rights, MAX_RIGHTS)) return "This card pack's rights line isn't valid."
        if (m.sets.isEmpty() || m.sets.size > MAX_SETS) return "This card pack must have 1-$MAX_SETS sets."
        if (m.cards.isEmpty() || m.cards.size > MAX_CARDS) return "This card pack must have 1-$MAX_CARDS cards."
        val setIds = HashSet<String>()
        for (s in m.sets) {
            if (!LOCAL_ID.matches(s.id) || !setIds.add(s.id)) return "A set in this card pack has a bad or repeated id."
            if (!textOk(s.title, MAX_TITLE)) return "A set title in this card pack isn't valid."
            if (s.completionTitle != null && !textOk(s.completionTitle, MAX_TITLE)) return "A set's completion title in this card pack isn't valid."
        }
        val ids = HashSet<String>()
        for (c in m.cards) {
            if (!LOCAL_ID.matches(c.id) || !ids.add(c.id)) return "A card in this card pack has a bad or repeated id."
            if (!textOk(c.name, MAX_NAME)) return "A card name in this card pack isn't valid."
            if (c.set !in setIds) return "A card in this card pack names a set that isn't in it."
            if (Rarity.entries.none { it.name == c.rarity }) return "A card in this card pack has an unknown rarity."
            if (Kind.entries.none { it.name == c.kind }) return "A card in this card pack has an unknown kind."
            if (!IMAGE.matches(c.image)) return "A card in this card pack points to a picture outside its cards folder."
        }
        if (m.sets.any { s -> m.cards.none { it.set == s.id } }) return "A set in this card pack has no cards."
        return null
    }

    // ------------------------------------------------------------------ reading and checking a ZIP (G20 §3.2)

    /** One checked picture (its bytes are read again from the staged ZIP when installed, and checked again then). */
    data class Image(val path: String, val sha256: String, val bytes: Long, val mime: String, val width: Int, val height: Int)

    /** A pack that passed every check. [manifestSha] = SHA-256 of the exact `pack.json` bytes. */
    class Checked(val manifest: Manifest, val manifestSha: String, val images: Map<String, Image>) {
        fun image(c: CardDef): Image = images.getValue(c.image)
    }

    /** A central-directory entry, as written in the ZIP (never trusted until checked). */
    internal class Entry(val name: String, val flags: Int, val method: Int, val crc: Long, val comp: Long, val size: Long, val host: Int, val ext: Long, val local: Long) {
        var dataStart: Long = -1
    }

    private fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8)
    private fun le32(b: ByteArray, i: Int): Long = (b[i].toLong() and 0xff) or ((b[i + 1].toLong() and 0xff) shl 8) or
        ((b[i + 2].toLong() and 0xff) shl 16) or ((b[i + 3].toLong() and 0xff) shl 24)

    /** The names a pack may hold: `pack.json`, the `cards/` folder entry and `cards/<name>.png|webp`. */
    internal fun nameProblem(n: String): String? = when {
        n.isEmpty() || n.length > 200 -> "a file name is too long or empty"
        n.startsWith("/") || n.contains('\\') || n.contains(':') || n.contains('\u0000') -> "a file has an absolute or unsafe path"
        n.split('/').any { it == ".." || it == "." } -> "a file points outside the pack"
        n.split('/').dropLast(1).any { it.isEmpty() } -> "a file has an unsafe path"
        n == MANIFEST || n == CARDS_DIR || IMAGE.matches(n) -> null
        else -> "the pack has a file that isn't allowed (only pack.json and PNG/WebP pictures in cards/)"
    }

    /**
     * The central directory of [f], checked: one disk, no ZIP64, at most [MAX_ENTRIES] entries, every name allowed and
     * unique (also ignoring case), no encrypted, linked or special entries, only stored/deflated data, every entry's data
     * inside the file before the directory and never overlapping another entry (overlap bombs).
     */
    internal fun directory(raf: RandomAccessFile): List<Entry> {
        val len = raf.length()
        if (len > MAX_ZIP) no("This card pack is too large (more than 50 MB).")
        if (len < 22) no("This isn't a card pack (not a ZIP file).")
        val tailLen = minOf(len, 22L + 65_535).toInt()
        val tail = ByteArray(tailLen)
        raf.seek(len - tailLen); raf.readFully(tail)
        var e = -1
        for (i in tailLen - 22 downTo 0) if (le32(tail, i) == 0x06054b50L && i + 22 + le16(tail, i + 20) == tailLen) { e = i; break }
        if (e < 0) no("This isn't a card pack (not a ZIP file).")
        val disk = le16(tail, e + 4); val cdDisk = le16(tail, e + 6); val nHere = le16(tail, e + 8); val n = le16(tail, e + 10)
        val cdSize = le32(tail, e + 12); val cdOff = le32(tail, e + 16)
        if (disk != 0 || cdDisk != 0 || nHere != n) no("This card pack is split over several files.")
        if (n == 0xffff || cdSize == 0xffffffffL || cdOff == 0xffffffffL) no("This card pack is too large (ZIP64 isn't allowed).")
        if (n > MAX_ENTRIES) no("This card pack has too many files (more than $MAX_ENTRIES).")
        val eocdAt = len - tailLen + e
        if (cdOff + cdSize != eocdAt) no("This card pack is damaged (its file list doesn't add up).")
        if (cdSize > 2L * 1024 * 1024) no("This card pack is damaged (its file list is too large).")
        val cd = ByteArray(cdSize.toInt())
        raf.seek(cdOff); raf.readFully(cd)
        val out = ArrayList<Entry>(n)
        var p = 0
        repeat(n) {
            if (p + 46 > cd.size || le32(cd, p) != 0x02014b50L) no("This card pack is damaged (its file list is broken).")
            val made = le16(cd, p + 4); val flags = le16(cd, p + 8); val method = le16(cd, p + 10)
            val crc = le32(cd, p + 16); val comp = le32(cd, p + 20); val size = le32(cd, p + 24)
            val nl = le16(cd, p + 28); val xl = le16(cd, p + 30); val cl = le16(cd, p + 32)
            val dn = le16(cd, p + 34); val ext = le32(cd, p + 38); val local = le32(cd, p + 42)
            if (p + 46 + nl + xl + cl > cd.size) no("This card pack is damaged (its file list is broken).")
            val raw = cd.copyOfRange(p + 46, p + 46 + nl)
            if (raw.any { it < 0x20 || it > 0x7e }) no("A file name in this card pack isn't plain text.")
            val name = String(raw, Charsets.US_ASCII)
            if (dn != 0) no("This card pack is split over several files.")
            if (comp == 0xffffffffL || size == 0xffffffffL || local == 0xffffffffL) no("This card pack is too large (ZIP64 isn't allowed).")
            if (flags and 0x1 != 0 || flags and 0x40 != 0) no("This card pack is encrypted.")
            nameProblem(name)?.let { no("This card pack can't be used: $it ($name).") }
            val host = made ushr 8
            // Unix mode in the high half of the external attributes: only plain files and folders (no links or devices).
            val type = (ext ushr 16) and 0xF000
            if (host == 3 && type != 0L && type != 0x8000L && type != 0x4000L) no("This card pack has a link or special file in it ($name).")
            if (method != 0 && method != 8) no("This card pack uses an unsupported compression ($name).")
            out += Entry(name, flags, method, crc, comp, size, host, ext, local)
            p += 46 + nl + xl + cl
        }
        if (p != cd.size) no("This card pack is damaged (its file list doesn't add up).")
        val seen = HashSet<String>()
        for (x in out) if (!seen.add(x.name.lowercase())) no("This card pack has a file twice (${x.name}).")
        // Local headers: where each entry's data really starts; the same name; data never past the directory or overlapping.
        val sorted = out.sortedBy { it.local }
        for ((i, x) in sorted.withIndex()) {
            if (x.local + 30 > cdOff) no("This card pack is damaged (${x.name}).")
            val h = ByteArray(30)
            raf.seek(x.local); raf.readFully(h)
            if (le32(h, 0) != 0x04034b50L) no("This card pack is damaged (${x.name}).")
            val nl = le16(h, 26); val xl = le16(h, 28)
            if (x.local + 30 + nl + xl > cdOff) no("This card pack is damaged (${x.name}).")
            val nm = ByteArray(nl)
            raf.readFully(nm)
            if (String(nm, Charsets.US_ASCII) != x.name || le16(h, 6) and 0x1 != 0) no("This card pack is damaged (${x.name}).")
            x.dataStart = x.local + 30 + nl + xl
            val end = x.dataStart + x.comp
            val next = sorted.getOrNull(i + 1)?.local ?: cdOff
            if (end > next) no("This card pack is damaged (files overlap: ${x.name}).")
        }
        return out
    }

    /** One entry's bytes, inflated and counted (never more than it says, never more than [cap]); CRC-32 checked. */
    internal fun bytes(raf: RandomAccessFile, x: Entry, cap: Long): ByteArray {
        if (x.size > cap) no("A file in this card pack is too large (${x.name}).")
        if (x.method == 8 && x.size > maxOf(x.comp, 1L) * MAX_RATIO) no("A file in this card pack is packed too tightly (${x.name}): it could be a ZIP bomb.")
        if (x.method == 0 && x.comp != x.size) no("This card pack is damaged (${x.name}).")
        raf.seek(x.dataStart)
        val out = ByteArrayOutputStream(x.size.toInt().coerceAtLeast(0))
        val buf = ByteArray(64 * 1024)
        if (x.method == 0) {
            var left = x.comp
            while (left > 0) { val k = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (k < 0) no("This card pack is cut off (${x.name})."); out.write(buf, 0, k); left -= k }
        } else {
            val inf = Inflater(true)
            try {
                var left = x.comp
                val inBuf = ByteArray(64 * 1024)
                var total = 0L
                while (!inf.finished()) {
                    if (inf.needsInput()) {
                        if (left <= 0) no("This card pack is cut off (${x.name}).")
                        val k = raf.read(inBuf, 0, minOf(inBuf.size.toLong(), left).toInt())
                        if (k < 0) no("This card pack is cut off (${x.name}).")
                        left -= k
                        inf.setInput(inBuf, 0, k)
                    }
                    val k = try { inf.inflate(buf) } catch (e: java.util.zip.DataFormatException) { no("This card pack is damaged (${x.name}).") }
                    if (k == 0 && inf.needsDictionary()) no("This card pack is damaged (${x.name}).")
                    total += k
                    if (total > x.size || total > cap) no("A file in this card pack is bigger than it says (${x.name}).")
                    out.write(buf, 0, k)
                }
                if (left != 0L || inf.remaining != 0) no("This card pack is damaged (${x.name}).")
            } finally { inf.end() }
        }
        val b = out.toByteArray()
        if (b.size.toLong() != x.size) no("This card pack is damaged (${x.name}: wrong size).")
        if (CRC32().apply { update(b) }.value != x.crc) no("This card pack is damaged (${x.name}: wrong checksum).")
        return b
    }

    fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** PNG or WebP by its first bytes; else null. */
    fun mimeOf(b: ByteArray): String? = com.hobbies.tracker.generation.HeroPack.mimeOf(b)

    /**
     * Reads and checks the staged pack [zip] whole. Throws [Refused] with a plain reason; writes nothing. [decodes] (the
     * phone: a real bounds-then-full decode) must answer true for every picture; the pure checks run first.
     */
    fun read(zip: File, decodes: (ByteArray) -> Boolean = { true }): Checked = RandomAccessFile(zip, "r").use { raf ->
        val entries = directory(raf)
        val total = entries.sumOf { it.size }
        if (total > MAX_TOTAL) no("This card pack is too large when unpacked (more than 150 MB).")
        val man = entries.firstOrNull { it.name == MANIFEST } ?: no("This isn't a card pack (no pack.json).")
        val mb = bytes(raf, man, MAX_MANIFEST)
        val text = try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(mb)).toString() } catch (e: Exception) { no("This card pack's pack.json isn't valid text.") }
        val m = try { strict.decodeFromString(Manifest.serializer(), text) } catch (e: Exception) {
            no("This card pack's pack.json can't be read (an unknown field, a missing field or a wrong value).")
        }
        manifestProblem(m)?.let { no(it) }
        val files = entries.filter { it.name != MANIFEST && it.name != CARDS_DIR }
        val used = m.cards.map { it.image }.toSet()
        files.firstOrNull { it.name !in used }?.let { no("This card pack has a picture no card uses (${it.name}).") }
        used.firstOrNull { u -> files.none { it.name == u } }?.let { no("A card's picture is missing from this card pack ($it).") }
        if (entries.any { it.name == CARDS_DIR && it.size != 0L }) no("This card pack is damaged (its cards folder).")
        var counted = mb.size.toLong()
        val images = LinkedHashMap<String, Image>()
        for (x in files.sortedBy { it.name }) {
            val b = bytes(raf, x, MAX_IMAGE)
            counted += b.size
            if (counted > MAX_TOTAL) no("This card pack is too large when unpacked (more than 150 MB).")
            val mime = mimeOf(b) ?: no("A picture in this card pack isn't a PNG or WebP (${x.name}).")
            if ((mime == "image/png") != x.name.endsWith(".png")) no("A picture's type doesn't match its name (${x.name}).")
            val head = com.hobbies.tracker.pictures.ImageHeader.read(b.copyOfRange(0, minOf(b.size, 64)))
                ?: no("A picture in this card pack can't be read (${x.name}).")
            if (head.mime != mime) no("A picture in this card pack can't be read (${x.name}).")
            if (head.width !in MIN_SIDE..MAX_SIDE || head.height !in MIN_SIDE..MAX_SIDE)
                no("A picture in this card pack must be $MIN_SIDE-$MAX_SIDE pixels on each side (${x.name}).")
            com.hobbies.tracker.generation.HeroPack.decodeProblem(b, mime)?.let { no("A picture in this card pack is damaged (${x.name}: $it).") }
            if (!runCatching { decodes(b) }.getOrDefault(false)) no("A picture in this card pack is damaged and can't be shown (${x.name}).")
            images[x.name] = Image(x.name, sha256(b), b.size.toLong(), mime, head.width, head.height)
        }
        Checked(m, sha256(mb), images)
    }

    /** The bytes of one picture of a staged pack (for the install; checked again by the library when kept). */
    fun pictureBytes(zip: File, path: String): ByteArray = RandomAccessFile(zip, "r").use { raf ->
        val x = directory(raf).firstOrNull { it.name == path } ?: no("A card's picture is missing from this card pack ($path).")
        bytes(raf, x, MAX_IMAGE)
    }

    // ------------------------------------------------------------------ the registry (what is installed)

    /** One card of an installed pack (every card a version ever had; [retired] = not in the newest version). */
    @Serializable
    data class Card(
        val id: String,
        val name: String,
        val set: String,
        val rarity: String,
        val kind: String,
        val sha256: String,
        val bytes: Long,
        val mime: String,
        val width: Int,
        val height: Int,
        /** The library version of its picture (the pack version that brought these bytes). */
        val av: Int,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val spoiler: Boolean = false,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val mythic: Boolean = false,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val retired: Boolean = false,
    )

    /** D238: from [at] on, exactly [cards] (local ids, sorted) of this pack are in earned drop pools. Append-only. */
    @Serializable
    data class Step(val at: Long, val cards: List<String>)

    /** One installed (or removed) pack. [removedAt] 0 = installed. */
    @Serializable
    data class Pack(
        val ns: String,
        val version: Int,
        val title: String,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val rights: String? = null,
        /** SHA-256 of the installed version's `pack.json`. */
        val sha256: String,
        val installedAt: Long,
        val updatedAt: Long,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val removedAt: Long = 0,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val drops: Boolean = false,
        val sets: List<SetDef>,
        val cards: List<Card>,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val steps: List<Step> = emptyList(),
    ) {
        val installed: Boolean get() = removedAt == 0L
        fun card(id: String) = cards.firstOrNull { it.id == id }
    }

    /** Every pack on this phone; [gen] goes up by one with every committed change (the install journal compares it). */
    @Serializable
    data class Registry(
        val format: Int = FORMAT,
        val gen: Long = 0,
        @EncodeDefault(EncodeDefault.Mode.NEVER) val packs: List<Pack> = emptyList(),
    ) {
        val empty: Boolean get() = packs.isEmpty()
        fun pack(ns: String) = packs.firstOrNull { it.ns == ns }
    }

    private val registryJson = Json { ignoreUnknownKeys = false; encodeDefaults = false; explicitNulls = false }

    /** The registry's one fixed spelling (file, backup section and fingerprint). */
    fun encode(r: Registry): String = registryJson.encodeToString(Registry.serializer(), r.copy(packs = r.packs.sortedBy { it.ns }))

    /** Strict reading (a field this app doesn't know refuses it); throws on anything damaged. */
    fun decode(text: String): Registry = registryJson.decodeFromString(Registry.serializer(), text).also { r -> problem(r)?.let { throw IllegalArgumentException(it) } }

    fun fingerprint(r: Registry): String = sha256(encode(r).toByteArray(Charsets.UTF_8))

    /** What is wrong with a registry (a backup's or the phone's), or null. */
    fun problem(r: Registry): String? {
        if (r.format != FORMAT) return "card packs from a newer version of Hobbies"
        if (r.gen < 0) return "an invalid card pack count"
        if (r.packs.size > MAX_PACKS) return "too many card packs"
        if (r.packs.map { it.ns }.toSet().size != r.packs.size) return "a card pack twice"
        for (p in r.packs) {
            if (!NS.matches(p.ns) || reserved(p.ns)) return "a card pack with an invalid name"
            if (p.version !in 1..1_000_000 || !textOk(p.title, MAX_TITLE) || (p.rights != null && !textOk(p.rights, MAX_RIGHTS))) return "a card pack with invalid details"
            if (!SHA.matches(p.sha256) || p.installedAt <= 0 || p.updatedAt < p.installedAt || p.removedAt < 0 || (p.removedAt != 0L && p.removedAt < p.installedAt)) return "a card pack with invalid details"
            if (p.sets.isEmpty() || p.sets.size > MAX_SETS * 4 || p.sets.map { it.id }.toSet().size != p.sets.size) return "a card pack with invalid sets"
            if (p.sets.any { !LOCAL_ID.matches(it.id) || !textOk(it.title, MAX_TITLE) || (it.completionTitle != null && !textOk(it.completionTitle, MAX_TITLE)) }) return "a card pack with invalid sets"
            if (p.cards.isEmpty() || p.cards.size > MAX_CARDS * 4 || p.cards.map { it.id }.toSet().size != p.cards.size) return "a card pack with invalid cards"
            val setIds = p.sets.map { it.id }.toSet()
            for (c in p.cards) {
                if (!LOCAL_ID.matches(c.id) || !textOk(c.name, MAX_NAME) || c.set !in setIds) return "a card pack with invalid cards"
                if (Rarity.entries.none { it.name == c.rarity } || Kind.entries.none { it.name == c.kind }) return "a card pack with invalid cards"
                if (!SHA.matches(c.sha256) || c.bytes !in 1..MAX_IMAGE || c.mime !in setOf("image/png", "image/webp")) return "a card pack with invalid pictures"
                if (c.width !in MIN_SIDE..MAX_SIDE || c.height !in MIN_SIDE..MAX_SIDE || c.av !in 1..p.version) return "a card pack with invalid pictures"
            }
            if (p.cards.none { !it.retired }) return "a card pack without current cards"
            if (p.steps.size > MAX_STEPS) return "a card pack with too many drop changes"
            var last = Long.MIN_VALUE
            for (s in p.steps) {
                if (s.at < last || s.at <= 0) return "a card pack whose drop changes are out of order"
                last = s.at
                if (s.cards != s.cards.sorted() || s.cards.toSet().size != s.cards.size) return "a card pack with invalid drop changes"
                if (s.cards.any { id -> p.card(id).let { it == null || it.mythic } }) return "a card pack with invalid drop changes"
            }
            // The newest step must say what is true now: nothing drops from a removed pack or with the switch off.
            val now = p.steps.lastOrNull()?.cards.orEmpty()
            if ((!p.installed || !p.drops) && now.isNotEmpty()) return "a card pack that drops while it is off"
            if (p.installed && p.drops && now != dropIds(p)) return "a card pack whose drops don't match its cards"
            if (!p.installed && p.drops) return "a card pack that drops while it is off"
        }
        return null
    }

    /** The cards of [p] that drop while its switch is on: current (not retired), never mythic (one of a kind). */
    fun dropIds(p: Pack): List<String> = p.cards.filter { !it.retired && !it.mythic }.map { it.id }.sorted()

    // ------------------------------------------------------------------ preview, install, update, remove

    enum class How { NEW, UPDATE, REINSTALL }

    /** What an import would do (the preview). Spoiler card names are never listed. */
    data class Plan(
        val ns: String,
        val how: How,
        val from: Int?,
        val version: Int,
        val title: String,
        val rights: String?,
        val perRarity: Map<Rarity, Int>,
        val sets: List<String>,
        val spoilers: Int,
        val added: List<String>,
        val renamed: List<String>,
        val retired: List<String>,
        val back: List<String>,
        /** The drop switch the confirm shows first: off for a new pack (opt-in, D238), the current one for an update. */
        val dropsDefault: Boolean,
        val baseGen: Long,
        val manifestSha: String,
    )

    /** The preview of [c] against [r], or [Refused] (version, rarity change, picture conflict, too many packs). */
    fun plan(r: Registry, c: Checked): Plan {
        val m = c.manifest
        val old = r.pack(m.namespace)
        val how = when {
            old == null -> How.NEW
            old.installed -> if (m.version > old.version) How.UPDATE else no("This card pack (version ${old.version}) is already installed. Only a higher version can update it.")
            m.version > old.version || (m.version == old.version && c.manifestSha == old.sha256) -> How.REINSTALL
            else -> no("This card pack had version ${old.version} before. Only that same file or a higher version can come back.")
        }
        if (old == null && r.packs.size >= MAX_PACKS) no("You have the most card packs this app keeps ($MAX_PACKS).")
        if (old != null) for (d in m.cards) {
            val o = old.card(d.id) ?: continue
            // D477: a card's rarity and one-of-a-kind flag never change (owned copies, refunds and odds stay what they were).
            if (o.rarity != d.rarity) no("A card's rarity can't change in an update (${d.id}).")
            if (o.mythic != d.mythic) no("A card's one-of-a-kind flag can't change in an update (${d.id}).")
            // The same pack version with other picture bytes would collide with the pictures already kept for it.
            if ((m.version == o.av || (how == How.REINSTALL && m.version == old.version)) && c.image(d).sha256 != o.sha256) no("This card pack's version ${m.version} had other pictures before. Raise its version.")
        }
        val newIds = m.cards.map { it.id }.toSet()
        val oldCur = old?.cards?.filter { !it.retired }?.map { it.id }?.toSet().orEmpty()
        val oldAll = old?.cards?.associateBy { it.id }.orEmpty()
        return Plan(
            ns = m.namespace, how = how, from = old?.version, version = m.version, title = m.title, rights = m.rights,
            perRarity = Rarity.entries.associateWith { r0 -> m.cards.count { it.rarity == r0.name } }.filterValues { it > 0 },
            sets = m.sets.map { it.title },
            spoilers = m.cards.count { it.spoiler },
            added = m.cards.filter { it.id !in oldAll }.filter { !it.spoiler }.map { it.name },
            renamed = m.cards.filter { d -> oldAll[d.id]?.let { it.name != d.name } == true && !d.spoiler }.map { it.name },
            retired = oldCur.filter { it !in newIds }.mapNotNull { oldAll[it] }.filter { !it.spoiler }.map { it.name },
            back = m.cards.filter { d -> oldAll[d.id]?.retired == true && d.id !in oldCur && !d.spoiler }.map { it.name },
            dropsDefault = old?.takeIf { it.installed }?.drops ?: false,
            baseGen = r.gen, manifestSha = c.manifestSha,
        )
    }

    /** The registry after installing / updating [c] with the drop switch [drops], at [now] (one new generation). */
    fun install(r: Registry, c: Checked, drops: Boolean, now: Long): Registry {
        val p = plan(r, c)
        if (p.baseGen != r.gen) no("Something changed meanwhile. Open the pack again.")
        val m = c.manifest
        val old = r.pack(m.namespace)
        val cur = m.cards.map { d ->
            val img = c.image(d)
            val o = old?.card(d.id)
            val av = if (o != null && o.sha256 == img.sha256 && o.bytes == img.bytes) o.av else m.version
            Card(d.id, d.name, d.set, d.rarity, d.kind, img.sha256, img.bytes, img.mime, img.width, img.height, av, d.spoiler, d.mythic)
        }
        val ids = cur.map { it.id }.toSet()
        val kept = old?.cards?.filter { it.id !in ids }?.map { it.copy(retired = true) }.orEmpty()
        val setIds = m.sets.map { it.id }.toSet()
        val sets = m.sets + old?.sets?.filter { it.id !in setIds && kept.any { k -> k.set == it.id } }.orEmpty()
        val base = Pack(
            ns = m.namespace, version = m.version, title = m.title, rights = m.rights, sha256 = c.manifestSha,
            installedAt = old?.installedAt ?: now, updatedAt = maxOf(now, old?.updatedAt ?: now), removedAt = 0, drops = drops,
            sets = sets, cards = cur + kept, steps = old?.steps.orEmpty(),
        )
        return put(r, step(base, now))
    }

    /** Removes [ns]: out of drops and the shop of unowned cards; owned cards, counts, history and pictures stay. */
    fun remove(r: Registry, ns: String, now: Long): Registry {
        val p = r.pack(ns)?.takeIf { it.installed } ?: no("This card pack isn't installed.")
        return put(r, step(p.copy(removedAt = maxOf(now, p.updatedAt), updatedAt = maxOf(now, p.updatedAt), drops = false), now))
    }

    /** D238: the drop switch, from [now] on only. */
    fun setDrops(r: Registry, ns: String, on: Boolean, now: Long): Registry {
        val p = r.pack(ns)?.takeIf { it.installed } ?: no("This card pack isn't installed.")
        if (p.drops == on) return r
        return put(r, step(p.copy(drops = on, updatedAt = maxOf(now, p.updatedAt)), now))
    }

    /** Appends a drop step when what drops changes (never back in time: a clock set back reuses the last moment). */
    private fun step(p: Pack, now: Long): Pack {
        val want = if (p.installed && p.drops) dropIds(p) else emptyList()
        val last = p.steps.lastOrNull()
        if ((last?.cards ?: emptyList()) == want) return p
        if (p.steps.size >= MAX_STEPS) no("This card pack's drop switch changed too often.")
        val at = maxOf(now, last?.at ?: now, 1L)
        return p.copy(steps = p.steps + Step(at, want))
    }

    private fun put(r: Registry, p: Pack): Registry {
        val out = r.copy(gen = r.gen + 1, packs = (r.packs.filter { it.ns != p.ns } + p).sortedBy { it.ns })
        problem(out)?.let { no("That can't be done ($it).") }
        return out
    }

    /**
     * D238 / design F1: the pack cards (full ids) in earned drop pools for an event decided at [t]: per pack, the newest
     * [Step] at or before [t]. An older event (paid, redone or re-run later) always sees the pool of its own moment.
     */
    fun poolAt(r: Registry, t: Long): List<String> = r.packs.sortedBy { it.ns }.flatMap { p ->
        p.steps.lastOrNull { it.at <= t }?.cards.orEmpty().map { fullId(p.ns, it) }
    }
}
