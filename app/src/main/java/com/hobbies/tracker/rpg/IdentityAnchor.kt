package com.hobbies.tracker.rpg

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * P5-04a (design §3.4, design-check F2, AC 2b): the identity anchor, kept OUTSIDE the game save (like the money journal,
 * a game restore never rewinds it). Never in a backup, never online. Written atomically and read back.
 *
 * External review closeout (F01–F03): the anchor keeps EVERY hero this phone made (never replaced by another id), and for
 * each one the reservations a restore must never hand out again: the highest version number and, per version, the
 * highest candidate round and sheet round ever asked (drafts and cancelled versions too). It is written AHEAD of every
 * identity change, inside the hero's write lock: when it can't be written, the change is refused and nothing is saved
 * ([RpgStore.changeIdentity]'s `keep`), so a crash or a failed write never leaves the save ahead of the anchor.
 */
@Serializable
data class AnchorPicture(
    val assetId: String, val version: Int, val kind: String, val sha256: String, val bytes: Long, val mime: String,
    val width: Int, val height: Int, val source: String, val refs: List<String>,
)

/** One hero: its id, approved versions and shown pointer ([HeroIdentity.usedV] = highest version number ever used). */
@Serializable
data class AnchorHero(
    val identity: HeroIdentity,
    val pictures: List<AnchorPicture> = emptyList(),
    /** Per version: the highest candidate round ever asked. */
    val rounds: Map<Int, Int> = emptyMap(),
    /** Per version: the highest sheet round ever asked. */
    val sheetRounds: Map<Int, Int> = emptyMap(),
    val touchedAt: Long = 0,
)

@Serializable
data class IdentityAnchorFile(val format: Int = IdentityAnchor.FORMAT, val heroes: List<AnchorHero> = emptyList(), val latest: String? = null) {
    fun hero(id: String): AnchorHero? = heroes.firstOrNull { it.identity.id == id }
    /** The hero "Bring back your hero" offers: the last one this phone worked on that has an approved version. */
    fun lastApproved(): AnchorHero? = (listOfNotNull(latest?.let { hero(it) }) + heroes.sortedByDescending { it.touchedAt })
        .firstOrNull { h -> h.identity.versions.any { it.state == Identity.APPROVED } }
}

object IdentityAnchor {
    /** 2: every hero + reservations (format 1 existed only in unreleased test builds of this batch). */
    const val FORMAT = 2
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    /** One writer at a time (the hero lock already serializes identity changes; this also covers [keep] callers). */
    private val LOCK = Any()
    /** Hobbies Test fault (smoke): the next [keep] fails as a full disk would. */
    @Volatile var failNextKeepForTest = false

    fun file(dir: File) = File(dir, "hero-identity-anchor.json")

    fun encode(a: IdentityAnchorFile): String = json.encodeToString(IdentityAnchorFile.serializer(), a)

    private fun wellFormed(h: AnchorHero): Boolean {
        val id = h.identity
        val top = id.versions.maxOfOrNull { it.v } ?: 0
        return Identity.ID.matches(id.id) && id.versions.all { it.state == Identity.APPROVED } &&
            id.versions.map { it.v }.distinct().size == id.versions.size && id.usedV >= top &&
            (id.shown == null || id.versions.any { it.v == id.shown }) &&
            h.rounds.all { (v, r) -> v in 1..id.usedV && r >= 0 } && h.sheetRounds.all { (v, r) -> v in 1..id.usedV && r >= 0 }
    }

    /** The anchor, or null (none, damaged, another format, or a hero that isn't well formed). */
    fun decode(text: String): IdentityAnchorFile? = runCatching { json.decodeFromString(IdentityAnchorFile.serializer(), text) }.getOrNull()
        ?.takeIf { a -> a.format == FORMAT && a.heroes.all(::wellFormed) && a.heroes.map { it.identity.id }.distinct().size == a.heroes.size }

    /** What the anchor keeps of the save's identity [id] (null without an id): approved versions, shown, reservations. */
    fun entry(id: HeroIdentity, pictures: List<AnchorPicture>, now: Long): AnchorHero? {
        if (!Identity.ID.matches(id.id)) return null
        val approved = id.versions.filter { it.state == Identity.APPROVED }
        val top = maxOf(id.usedV, id.versions.maxOfOrNull { it.v } ?: 0)
        return AnchorHero(
            HeroIdentity(id.id, approved, id.shown?.takeIf { s -> approved.any { it.v == s } }, usedV = top),
            pictures, id.versions.filter { it.round > 0 }.associate { it.v to it.round },
            id.versions.filter { it.sheetRound > 0 }.associate { it.v to it.sheetRound }, now,
        )
    }

    private fun maxMap(a: Map<Int, Int>, b: Map<Int, Int>) = (a.keys + b.keys).associateWith { maxOf(a[it] ?: 0, b[it] ?: 0) }

    /**
     * Adds [e] to the anchor; never removes. Another hero id is added next to the others (closeout F03). The same hero:
     * approved versions and pictures are united (an entry already kept stays as it is), reservations only grow, and the
     * shown pointer follows the save (closeout F05: also back to the class look).
     */
    fun merge(old: IdentityAnchorFile?, e: AnchorHero): IdentityAnchorFile {
        val others = old?.heroes.orEmpty().filter { it.identity.id != e.identity.id }
        val o = old?.hero(e.identity.id)
        val merged = if (o == null) e else {
            val versions = (o.identity.versions + e.identity.versions.filter { n -> o.identity.versions.none { it.v == n.v } }).sortedBy { it.v }
            AnchorHero(
                HeroIdentity(e.identity.id, versions, e.identity.shown, usedV = maxOf(o.identity.usedV, e.identity.usedV)),
                o.pictures + e.pictures.filter { n -> o.pictures.none { it.assetId == n.assetId && it.version == n.version } },
                maxMap(o.rounds, e.rounds), maxMap(o.sheetRounds, e.sheetRounds), maxOf(o.touchedAt, e.touchedAt),
            )
        }
        return IdentityAnchorFile(FORMAT, others + merged, e.identity.id)
    }

    fun read(dir: File): IdentityAnchorFile? = file(dir).takeIf { it.isFile }?.let { f -> runCatching { decode(f.readText()) }.getOrNull() }

    /** Writes [a] (atomic) and reads it back; throws when the copy doesn't check out. An unchanged anchor isn't rewritten. */
    fun write(dir: File, a: IdentityAnchorFile) {
        val text = encode(a)
        val f = file(dir)
        if (f.isFile && runCatching { f.readText() == text }.getOrDefault(false)) return
        dir.mkdirs()
        HeroFile.write(f, text)
        if (read(dir) != a) throw java.io.IOException("The hero anchor didn't check out.")
    }

    /**
     * Read, merge [e], write, read back: one step under [LOCK]. A file that exists but can't be read is set aside first
     * (`hero-identity-anchor.unreadable-<time>.json`), never overwritten. Throws when anything fails.
     */
    fun keep(dir: File, e: AnchorHero, now: Long = System.currentTimeMillis()) = synchronized(LOCK) {
        if (failNextKeepForTest) { failNextKeepForTest = false; throw java.io.IOException("anchor write refused (Hobbies Test fault)") }
        val f = file(dir)
        val old = read(dir)
        if (old == null && f.isFile && !f.renameTo(File(dir, "hero-identity-anchor.unreadable-$now.json")))
            throw java.io.IOException("The unreadable hero anchor couldn't be set aside.")
        write(dir, merge(old, e))
    }
}
