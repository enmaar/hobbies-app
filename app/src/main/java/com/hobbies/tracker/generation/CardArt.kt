package com.hobbies.tracker.generation

import android.content.Context
import android.graphics.BitmapFactory
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.pictures.ImageHeader
import com.hobbies.tracker.pictures.LibraryRules
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.system.CrashLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

/**
 * D565–D567 (sticker card pictures): the owner's approved painted sticker cards (D510–D512: one full D232 card picture per
 * built-in sticker, frame, plates, gem and story scene painted in) come into the app as a private **card pack** file,
 * built by `scripts/card-pack.py` from the lab run's decrypted pictures and provenance. Same route as the other paid
 * pictures (D317/D376): nothing is downloaded or paid on the phone, the pictures never enter the public repository, the
 * owner opens the pack file and every picture is checked before anything is kept.
 *
 * **Save-free (D566):** the pictures go to the app-private `card-art/` folder and their list to `card-art.json`, outside
 * the hero file, the backups, sync and the online copy; a card's ownership, rarity, history and rewards never depend on
 * them. A restore never touches them; a new phone imports the pack again (free). Full card art is a scene, so rule 30's
 * cut-out does not apply (D318 exempts full card art).
 *
 * A real pack is exactly the approved one: its [canonical] text (every card's sticker, picture hash and paid source hash)
 * must hash to [APPROVED], so no picture can be swapped or added without a code change.
 */
object CardArt {
    const val FORMAT = 1
    const val KIND = "hobbies-card-pack"
    /** The D511/D512 lab runs (`lab-p5-paid.mjs`, variants p5-12c-*). */
    const val ROUTE = "lab-p5-12c"
    /** The made-up pack of the unit tests and the Hobbies Test hook (sticker pictures from the app itself). */
    const val SYNTHETIC = "synthetic"
    const val MAX_CARDS = 200
    const val MAX_PICTURE = 4L * 1024 * 1024
    const val MAX_TOTAL = 160L * 1024 * 1024
    const val INDEX_FORMAT = 1
    private val FILE = Regex("^c[0-9]{3}\\.webp$")
    private val HEX = Regex("^[0-9a-f]{64}$")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * D567: SHA-256 of the approved pack's [canonical] text (printed by `scripts/card-pack.py`). A pack built again gets a
     * new nonce, so it needs a new pin here (a code change), never a silent swap.
     */
    const val APPROVED = "9bdca4cc01cb402574f6d70711645d5492f7b0dac70b15d64895b58bcd0468cf"

    @Serializable
    data class Source(val variant: String, val run: String = "", val key: String, val logicalKey: String = "", val sha256: String)

    /** One card picture: the built-in sticker it is for ([card] = sticker id, its [asset] and [rarity] as the app has them). */
    @Serializable
    data class Card(
        val card: String, val asset: String, val rarity: String, val file: String, val sha256: String, val bytes: Long,
        val width: Int, val height: Int, val mime: String, val source: Source,
    )

    @Serializable
    data class Manifest(val format: Int, val kind: String, val route: String, val nonce: String = "", val cards: List<Card>)

    /** What the app knows of a built-in sticker: its picture asset and rarity name (null = not a built-in sticker). */
    data class Known(val asset: String, val rarity: String)

    /** The approved content of a pack as one text; byte for byte `canonical()` in `scripts/card-pack.py`. */
    fun canonical(m: Manifest): String = buildString {
        append("hobbies-card-pack-approved-v1\n")
        append("nonce=").append(m.nonce).append('\n')
        append("route=").append(m.route).append('\n')
        for (c in m.cards.sortedBy { it.card }) {
            append("card=").append(c.card).append('|').append(c.asset).append('|').append(c.rarity).append('|').append(c.sha256)
                .append('|').append(c.bytes).append('|').append(c.width).append('|').append(c.height).append('|').append(c.mime)
                .append('|').append(c.source.sha256).append('|').append(c.source.key).append('\n')
        }
    }

    fun digest(m: Manifest): String = HeroPack.sha256(canonical(m).toByteArray(Charsets.UTF_8))

    /** What is wrong with a manifest, or null. [known] answers for the app's built-in stickers only. */
    fun problem(m: Manifest, known: (String) -> Known?, allowSynthetic: Boolean = false, approved: String = APPROVED): String? {
        val real = m.route == ROUTE
        val ids = m.cards.map { it.card }
        return when {
            m.format != FORMAT || m.kind != KIND -> "This card pack is from a newer or other app version."
            !real && !(allowSynthetic && m.route == SYNTHETIC) -> "This card pack comes from an unknown picture route."
            m.cards.isEmpty() || m.cards.size > MAX_CARDS -> "This card pack is empty or too large."
            ids.distinct().size != ids.size || m.cards.map { it.file }.distinct().size != ids.size -> "This card pack is damaged (a card is in it twice)."
            m.cards.any { c -> known(c.card).let { k -> k == null || k.asset != c.asset || k.rarity != c.rarity } } ->
                "This card pack holds a card this app doesn't have (or with another rarity)."
            m.cards.any { c ->
                !FILE.matches(c.file) || !HEX.matches(c.sha256) || c.bytes <= 0 || c.bytes > MAX_PICTURE || c.mime != "image/webp" ||
                    c.width !in 64..LibraryRules.MAX_SIDE || c.height !in 64..LibraryRules.MAX_SIDE ||
                    !HEX.matches(c.source.sha256) || c.source.key.isBlank() || c.source.variant.isBlank()
            } -> "This card pack is damaged (a picture's details are wrong)."
            // D567: real cards are portrait 2:3, like the painted card.
            real && m.cards.any { it.width * 3 != it.height * 2 } -> "This card pack is damaged (a card has the wrong shape)."
            real && !HEX.matches(m.nonce) -> "This card pack is damaged (no approval seal)."
            real && digest(m) != approved -> "This card pack isn't the approved one."
            else -> null
        }
    }

    /** A checked pack, kept as its file; [bytes] reads one picture again and checks it again (never trusted twice). */
    class Pack(val file: File, val manifest: Manifest) {
        fun bytes(c: Card): ByteArray {
            val b = ZipFile(file).use { z -> z.getEntry(c.file)?.let { e -> readBounded(z, e, c.bytes) } } ?: throw IOException("A card picture is missing.")
            if (b.size.toLong() != c.bytes || HeroPack.sha256(b) != c.sha256) throw IOException("A card picture changed since the check (${c.card}).")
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
            if (out.size() > max) throw IOException("A picture in this card pack is larger than it says.")
        }
        out.toByteArray()
    }

    /**
     * Reads and checks the pack in [file]; throws [IOException] with a plain reason; never writes anything. Every picture:
     * exact length and SHA-256, a WebP header with the stated size, a whole RIFF container, and [decodes] (the phone's real
     * decode) answers true.
     */
    fun read(file: File, known: (String) -> Known?, allowSynthetic: Boolean = false, approved: String = APPROVED,
             decodes: (ByteArray, Card) -> Boolean = { _, _ -> true }): Pack {
        if (file.length() > MAX_TOTAL) throw IOException("This card pack is too large.")
        val zip = runCatching { ZipFile(file) }.getOrElse { throw IOException("This isn't a card pack (not a zip file).") }
        zip.use { z ->
            val names = z.entries().toList()
            if (names.size > MAX_CARDS + 1) throw IOException("This card pack has too many files.")
            if (names.any { it.isDirectory || (it.name != "manifest.json" && !FILE.matches(it.name)) }) throw IOException("This isn't a card pack (unexpected file in it).")
            if (names.map { it.name }.distinct().size != names.size) throw IOException("This card pack is damaged (a file is in it twice).")
            val me = z.getEntry("manifest.json") ?: throw IOException("This isn't a card pack (no manifest).")
            val m = runCatching { json.decodeFromString(Manifest.serializer(), String(readBounded(z, me, 1024L * 1024), Charsets.UTF_8)) }.getOrNull()
                ?: throw IOException("This isn't a card pack (no readable manifest).")
            problem(m, known, allowSynthetic, approved)?.let { throw IOException(it) }
            if (names.any { e -> e.name != "manifest.json" && m.cards.none { it.file == e.name } }) throw IOException("This card pack has an unexpected file in it.")
            var total = 0L
            for (c in m.cards) {
                val e = z.getEntry(c.file) ?: throw IOException("This card pack is missing a picture (${c.card}).")
                val b = readBounded(z, e, c.bytes)
                total += b.size
                if (total > MAX_TOTAL) throw IOException("This card pack is too large.")
                val head = ImageHeader.read(b.copyOfRange(0, minOf(b.size, 64)))
                if (b.size.toLong() != c.bytes || HeroPack.sha256(b) != c.sha256 || HeroPack.mimeOf(b) != "image/webp" ||
                    head == null || head.mime != c.mime || head.width != c.width || head.height != c.height)
                    throw IOException("A picture in this card pack doesn't match its check (${c.card}).")
                if (HeroPack.decodeProblem(b, c.mime) != null) throw IOException("A picture in this card pack is damaged and can't be shown (${c.card}).")
                if (!runCatching { decodes(b, c) }.getOrDefault(false)) throw IOException("A picture in this card pack is damaged (${c.card}).")
            }
            return Pack(file, m)
        }
    }

    // ------------------------------------------------------------------ kept on this phone (outside the save)

    /** One kept card picture. */
    @Serializable
    data class Kept(val sha256: String, val bytes: Long)

    /** `card-art.json`: the card pictures kept on this phone, by sticker id, and the pack they came from. */
    @Serializable
    data class Index(val format: Int = INDEX_FORMAT, val route: String = "", val digest: String = "", val cards: Map<String, Kept> = emptyMap())

    @Serializable
    data class Journal(val format: Int = 1, val added: List<String> = emptyList())

    fun dir(base: File) = File(base, "card-art")
    fun indexFile(base: File) = File(base, "card-art.json")
    fun journalFile(base: File) = File(base, "card-art.pending.json")
    fun file(base: File, sha: String) = File(dir(base), "$sha.webp")

    fun readIndex(base: File): Index = synchronized(this) {
        indexFile(base).takeIf { it.isFile }?.let { f -> runCatching { json.decodeFromString(Index.serializer(), f.readText()) }.getOrNull()?.takeIf { it.format == INDEX_FORMAT } }
            ?: Index()
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        FileOutputStream(part).use { it.write(bytes); it.fd.sync() }
        if (!part.renameTo(target)) { part.delete(); throw IOException("Couldn't keep ${target.name}.") }
    }

    /** Unit tests / Hobbies Test: the next pass through this point fails as a full disk or a killed app would (`keep:<n>`, `index`). */
    @Volatile var failAtForTest: String? = null
    private fun fault(point: String) { if (failAtForTest == point) { failAtForTest = null; throw IOException("Hobbies Test fault at $point") } }

    /**
     * Keeps a checked pack, all or nothing (the paid import's way, ChatGPT F03 there): a journal names the pictures new to
     * this phone; every picture is written (part file, sync, rename); then the list (the commit point); then the journal
     * goes and pictures no card names any more are removed. A failure before the commit takes the new pictures away again.
     * The new pack's list replaces the old one (cards it doesn't hold fall back to the sticker template). Pure files.
     */
    internal fun commit(base: File, m: Manifest, bytes: (Card) -> ByteArray): Index = synchronized(this) {
        rollback(base)
        val added = m.cards.map { it.sha256 }.distinct().filter { !file(base, it).isFile }
        writeAtomic(journalFile(base), json.encodeToString(Journal.serializer(), Journal(added = added)).toByteArray(Charsets.UTF_8))
        try {
            for ((n, c) in m.cards.withIndex()) {
                fault("keep:$n")
                val f = file(base, c.sha256)
                if (f.isFile && f.length() == c.bytes && HeroPack.sha256(f.readBytes()) == c.sha256) continue
                writeAtomic(f, bytes(c))
            }
            fault("index")
            val next = Index(route = m.route, digest = digest(m), cards = m.cards.associate { it.card to Kept(it.sha256, it.bytes) }.toSortedMap())
            writeAtomic(indexFile(base), json.encodeToString(Index.serializer(), next).toByteArray(Charsets.UTF_8))
            if (readIndex(base) != next) throw IOException("The card list didn't read back.")
            if (!journalFile(base).delete() && journalFile(base).exists()) throw IOException("The import journal couldn't be closed.")
            val named = next.cards.values.map { "${it.sha256}.webp" }.toSet()
            dir(base).listFiles()?.filter { it.name !in named }?.forEach { it.delete() }
            next
        } catch (e: Exception) {
            rollback(base)
            throw e
        }
    }

    /** Undoes an import that didn't reach its commit: removes the pictures its journal added that the list doesn't name. Safe to repeat. */
    fun rollback(base: File) = synchronized(this) {
        val jf = journalFile(base)
        if (!jf.exists()) return@synchronized
        val j = runCatching { json.decodeFromString(Journal.serializer(), jf.readText()) }.getOrNull()
        val named = readIndex(base).cards.values.map { it.sha256 }.toSet()
        j?.added?.filter { HEX.matches(it) && it !in named }?.forEach { file(base, it).delete(); File(dir(base), "$it.webp.part").delete() }
        jf.delete()
    }

    /** The kept pictures that are really there (right length), by sticker id -> file path. */
    fun available(base: File): Map<String, String> = readIndex(base).cards.mapNotNull { (id, k) ->
        file(base, k.sha256).takeIf { HEX.matches(k.sha256) && it.isFile && it.length() == k.bytes }?.let { id to it.absolutePath }
    }.toMap()

    private val shown = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Sticker id -> its kept card picture, for the card book (empty until [load]). */
    val files: StateFlow<Map<String, String>> = shown
    private val loaded = AtomicBoolean(false)

    /**
     * Reads the kept list once (undoing a killed import first). Read and publish happen under the same lock as [commit], so an older list never overwrites a newer one.
     * Call off the main thread.
     */
    fun load(c: Context, force: Boolean = false) {
        if (!force && !loaded.compareAndSet(false, true)) return
        val app = c.applicationContext
        val base = app.filesDir
        runCatching { synchronized(this) { rollback(base); shown.value = available(base) } }
            .onFailure { loaded.set(false); CrashLog.error(c, "card art load", it) }
    }

    /**
     * D566: whether a card shows its painted picture: only a built-in sticker the hero owns and can see (a missing card
     * stays a dim silhouette and a locked spoiler card stays "?", so a painted card never gives a card away).
     */
    fun shows(owned: Boolean, locked: Boolean, builtIn: Boolean, id: String, files: Map<String, String>): String? =
        if (owned && !locked && builtIn) files[id] else null

    /** The app's built-in stickers as the pack check sees them. */
    fun known(id: String): Known? = Stickers.byId[id]?.takeIf { it.set != null && it.asset != null }?.let { Known(it.asset!!, it.rarity.name) }

    data class Result(val ok: Boolean, val message: String)
    private val importing = AtomicBoolean(false)

    /** Imports a card pack file: read and checked in the cache (nothing kept), then kept ([commit]). Synthetic only in Hobbies Test. */
    fun import(c: Context, open: () -> java.io.InputStream): Result {
        if (!importing.compareAndSet(false, true)) return Result(false, "Card pictures are already being imported.")
        val app = c.applicationContext
        // A staged pack a killed import left in the cache goes first (only here, under the import guard: no race).
        app.cacheDir.listFiles()?.filter { it.name.startsWith("card-pack-") && it.name.endsWith(".zip") }?.forEach { it.delete() }
        val staged = try { File.createTempFile("card-pack-", ".zip", app.cacheDir) } catch (e: Exception) { importing.set(false); return Result(false, "This card pack couldn't be read.") }
        try {
            val pack = try {
                open().use { i -> FileOutputStream(staged).use { o -> copyBounded(i, o) } }
                read(staged, ::known, allowSynthetic = BuildConfig.IS_TEST, decodes = ::decodes)
            } catch (e: IOException) {
                return Result(false, e.message ?: "This card pack couldn't be read.")
            } catch (e: OutOfMemoryError) {
                return Result(false, "This card pack is too large for this phone.")
            } catch (e: Exception) {
                CrashLog.error(c, "card pack read", e); return Result(false, "This card pack couldn't be read.")
            }
            val need = pack.manifest.cards.sumOf { it.bytes } + 50L * 1024 * 1024
            if (app.filesDir.usableSpace in 1 until need) return Result(false, "There isn't enough free space for these card pictures.")
            try {
                commit(app.filesDir, pack.manifest) { card -> pack.bytes(card) }
            } catch (e: Exception) {
                CrashLog.error(c, "card pack keep", e); return Result(false, "The card pictures couldn't be kept. Nothing changed.")
            }
            load(app, force = true)
            return Result(true, "Card pictures imported: ${pack.manifest.cards.size}. Your cards show them in the card book.")
        } finally { staged.delete(); importing.set(false) }
    }

    private fun copyBounded(i: java.io.InputStream, o: java.io.OutputStream) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_TOTAL) throw IOException("This card pack is too large.")
            o.write(buf, 0, n)
        }
    }

    /** The phone's own check: the picture decodes for real at the stated size. */
    private fun decodes(b: ByteArray, card: Card): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, bounds)
        if (bounds.outWidth != card.width || bounds.outHeight != card.height) return false
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = 8 }) ?: return false
        try { return bmp.width > 0 && bmp.height > 0 } finally { bmp.recycle() }
    }

    /** Hobbies Test (smoke): painted cards drawn on screen since start. */
    @Volatile var drawnForTest = 0

    /** Hobbies Test: forgets the kept card pictures (the list, the folder, a pending journal). */
    fun resetForTest(c: Context) = synchronized(this) {
        val base = c.applicationContext.filesDir
        indexFile(base).delete(); journalFile(base).delete(); dir(base).deleteRecursively()
        shown.value = emptyMap()
    }
}
