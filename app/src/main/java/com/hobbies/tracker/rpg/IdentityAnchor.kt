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
    /** Unit tests (closeout F01): the next set-aside stops right after the copy, as a crash would. */
    @Volatile var failAfterAsideForTest = false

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

    /**
     * P5-04b (DEFERRED "P5-04a" (a)): an online replacement keeps this phone's identity ([Identity.forReplace]), but the
     * online copy of the SAME hero may have asked higher candidate or sheet rounds (another writer phone). Those numbers
     * are reserved here, so a round, and with it a picture key, is never handed out twice. Null: nothing to reserve.
     */
    fun reservedFrom(kept: HeroIdentity, remote: HeroIdentity, now: Long): AnchorHero? {
        if (kept.id != remote.id || !Identity.ID.matches(kept.id)) return null
        val e = entry(kept, emptyList(), now) ?: return null
        val r = remote.versions.filter { it.round > 0 }.associate { it.v to it.round }
        val s = remote.versions.filter { it.sheetRound > 0 }.associate { it.v to it.sheetRound }
        val top = maxOf(e.identity.usedV, remote.usedV, remote.versions.maxOfOrNull { it.v } ?: 0)
        val out = e.copy(identity = e.identity.copy(usedV = top), rounds = maxMap(e.rounds, r), sheetRounds = maxMap(e.sheetRounds, s))
        return out.takeIf { wellFormed(it) }
    }

    /**
     * P5-04b (DEFERRED "P5-04a" (d)): what can still be used of an anchor that can't be read whole: every hero that is
     * well formed, and of any other hero at least its reserved numbers (id, highest version, rounds), so a rebuilt anchor
     * never hands a number out again. Null when nothing can be read (not JSON, another format).
     */
    fun salvage(text: String): IdentityAnchorFile? {
        val root = runCatching { json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject }.getOrNull() ?: return null
        val fmt = (root["format"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
        if (fmt != FORMAT) return null
        val list = root["heroes"] as? kotlinx.serialization.json.JsonArray ?: return null
        // Review B-L4: a hero id named twice (one reason a file can't be read) is united, never the second copy dropped.
        val heroes = list.mapNotNull { el ->
            runCatching { json.decodeFromJsonElement(AnchorHero.serializer(), el) }.getOrNull()?.takeIf(::wellFormed) ?: reservationsOnly(el)
        }.fold(emptyList<AnchorHero>()) { acc, h -> merge(IdentityAnchorFile(FORMAT, acc), h).heroes }
        if (heroes.isEmpty()) return null
        val latest = (root["latest"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { l -> heroes.any { it.identity.id == l } }
        return IdentityAnchorFile(FORMAT, heroes, latest)
    }

    private fun reservationsOnly(el: kotlinx.serialization.json.JsonElement): AnchorHero? = runCatching {
        fun num(e: kotlinx.serialization.json.JsonElement?) = (e as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
        fun nums(e: kotlinx.serialization.json.JsonElement?): Map<Int, Int> = (e as? kotlinx.serialization.json.JsonObject).orEmpty()
            .mapNotNull { (k, v) -> val a = k.toIntOrNull(); val b = num(v); if (a != null && b != null && a >= 1 && b >= 0) a to b else null }.toMap()
        val h = el as kotlinx.serialization.json.JsonObject
        val id = h["identity"] as kotlinx.serialization.json.JsonObject
        val hid = (id["id"] as kotlinx.serialization.json.JsonPrimitive).content
        val versions = (id["versions"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { num((it as? kotlinx.serialization.json.JsonObject)?.get("v")) }
        val rounds = nums(h["rounds"]); val sheets = nums(h["sheetRounds"])
        val top = listOfNotNull(num(id["usedV"]), versions.maxOrNull(), rounds.keys.maxOrNull(), sheets.keys.maxOrNull()).maxOrNull() ?: 0
        AnchorHero(HeroIdentity(hid, emptyList(), null, usedV = top), emptyList(), rounds, sheets, num(h["touchedAt"])?.toLong() ?: 0)
    }.getOrNull()?.takeIf(::wellFormed)

    fun read(dir: File): IdentityAnchorFile? = file(dir).takeIf { it.isFile }?.let { f -> runCatching { decode(f.readText()) }.getOrNull() }

    /**
     * P5-04b closeout F01 (unites [b] into [a], the same hero): approved versions and pictures are united, reservations
     * only grow; [a]'s shown pointer and time stay. Used to fold salvaged copies in without moving what [a] shows.
     */
    private fun unite(a: AnchorHero, b: AnchorHero): AnchorHero {
        val versions = (a.identity.versions + b.identity.versions.filter { n -> a.identity.versions.none { it.v == n.v } }).sortedBy { it.v }
        return AnchorHero(
            a.identity.copy(versions = versions, usedV = maxOf(a.identity.usedV, b.identity.usedV)),
            a.pictures + b.pictures.filter { n -> a.pictures.none { it.assetId == n.assetId && it.version == n.version } },
            maxMap(a.rounds, b.rounds), maxMap(a.sheetRounds, b.sheetRounds), a.touchedAt,
        )
    }

    /** [base] with every hero of [more] united in (a hero [base] lacks is added; nothing is ever dropped). */
    fun unite(base: IdentityAnchorFile?, more: IdentityAnchorFile?): IdentityAnchorFile? {
        if (more == null) return base
        if (base == null) return more
        var heroes = base.heroes
        for (h in more.heroes) {
            val o = heroes.firstOrNull { it.identity.id == h.identity.id }
            heroes = if (o == null) heroes + h else heroes.map { if (it === o) unite(o, h) else it }
        }
        return IdentityAnchorFile(FORMAT, heroes, base.latest ?: more.latest)
    }

    /**
     * P5-04b closeout F01: the anchor as every reader must see it BEFORE reading a reservation or handing out a number:
     * the anchor file (or, when it can't be read whole, what can be salvaged of it) united with every set-aside copy.
     * So a damaged anchor, or a crash in the middle of setting one aside, never hands a version or round out again.
     */
    fun current(dir: File): IdentityAnchorFile? {
        val f = file(dir)
        var a = read(dir) ?: f.takeIf { it.isFile }?.let { runCatching { salvage(it.readText()) }.getOrNull() }
        for (s in setAside(dir)) a = unite(a, runCatching { s.readText().let { decode(it) ?: salvage(it) } }.getOrNull())
        return a
    }

    /** A byte-for-byte copy of [b] as [f]: temporary file, flushed, read back, renamed (atomic), folder flushed. */
    private fun copyAside(b: ByteArray, f: File) {
        val tmp = File(f.path + ".tmp")
        try {
            java.io.FileOutputStream(tmp).use { it.write(b); it.flush(); it.fd.sync() }
            if (!tmp.readBytes().contentEquals(b) || !tmp.renameTo(f)) throw java.io.IOException("The unreadable hero anchor couldn't be set aside.")
            runCatching { HeroFile.syncDir(f.parentFile!!) }
        } catch (e: Exception) {
            tmp.delete(); throw if (e is java.io.IOException) e else java.io.IOException("The unreadable hero anchor couldn't be set aside.", e)
        }
    }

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
     * Read, merge [e], write, read back: one step under [LOCK]. P5-04b closeout F01: a file that exists but can't be read
     * is first COPIED aside byte for byte (`hero-identity-anchor.unreadable-<time>.json`, flushed), and only then replaced
     * by the rebuilt anchor in one atomic rename. A crash at any point leaves either the damaged file (salvaged again by
     * [current]) or its copy, never neither. The rebuilt anchor starts from [current], so no reserved number is lost.
     * Throws when anything fails.
     */
    fun keep(dir: File, e: AnchorHero, now: Long = System.currentTimeMillis(), noted: (String) -> Unit = {}) = synchronized(LOCK) {
        if (failNextKeepForTest) { failNextKeepForTest = false; throw java.io.IOException("anchor write refused (Hobbies Test fault)") }
        val f = file(dir)
        if (read(dir) == null && f.isFile) {
            val b = f.readBytes()
            val have = setAside(dir).firstOrNull { runCatching { it.readBytes().contentEquals(b) }.getOrDefault(false) }
            val aside = have ?: generateSequence(0) { it + 1 }.map { File(dir, "hero-identity-anchor.unreadable-$now${if (it == 0) "" else "-$it"}.json") }.first { !it.exists() }
            if (have == null) copyAside(b, aside)
            if (failAfterAsideForTest) { failAfterAsideForTest = false; throw java.io.IOException("crash after the copy (Hobbies Test fault)") }
            noted("hero anchor unreadable: set aside as ${aside.name}; ${current(dir)?.heroes?.size ?: 0} hero(es) carried over")
        }
        write(dir, merge(current(dir), e))
    }

    /** Every set-aside anchor still on this phone (never deleted; the owner's log names them). */
    fun setAside(dir: File): List<File> = dir.listFiles()?.filter { it.name.startsWith("hero-identity-anchor.unreadable-") && it.name.endsWith(".json") }?.sortedBy { it.name }.orEmpty()
}
