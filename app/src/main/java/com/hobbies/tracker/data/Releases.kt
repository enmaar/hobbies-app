package com.hobbies.tracker.data

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * B25 (D86–D90): release tracking. Everything here is pure (unit-tested): which titles are followed, what a provider
 * answer means compared with the previous one, which releases go into the one daily digest, and the plain-language
 * status lines. Nothing here changes a title: a release never moves, progresses, finishes or rewards anything (D88).
 * The state lives in the phone-only file `files/releases.json` ([ReleaseFile], system/ReleaseStore.kt, D90).
 */

/** How sure a date or a count is (D86). REPORTED: a count seen by MangaUpdates (no official date). */
@Serializable
enum class Certainty(val label: String) { CONFIRMED("confirmed"), ESTIMATED("estimated"), TBA("no date yet"), REPORTED("reported") }

/** Which provider entry a title is. [auto]: taken from the id the title already had (added from a search). */
@Serializable
data class ReleaseLink(val provider: String, val id: String, val name: String = "", val auto: Boolean = false) {
    fun same(o: ReleaseLink?) = o != null && o.provider == provider && o.id == id
}

/** The next episode / chapter / release: an exact moment ([at]), a day ([day], ISO) or only words ([text], "Q2 2027"). */
@Serializable
data class Upcoming(val label: String, val at: Long? = null, val day: String? = null, val text: String? = null, val certainty: Certainty) {
    /** What identifies the date (for "moved" notes): the moment, else the day, else the words. */
    val dateKey: String get() = at?.toString() ?: day ?: text ?: ""
}

/** One provider answer, already parsed (net/ReleaseSources.kt). */
@Serializable
data class ReleaseInfo(
    /** Episodes / chapters out so far, in all (null: unknown). Never used for games. */
    val out: Int? = null,
    /** Series: episodes out per season (regular episodes only). */
    val perSeason: List<Int>? = null,
    /** The newest one that is out, in words: "S5 E2", "Episode 7", "Chapter 1475". */
    val latest: String? = null,
    val next: Upcoming? = null,
    /** Games: out (true), not yet (false). */
    val released: Boolean? = null,
    /** Games: the release date (exact or vague). */
    val date: Upcoming? = null,
    val ended: Boolean = false,
    val cancelled: Boolean = false,
    /** How sure [out] is: CONFIRMED (AniList, TVmaze) or REPORTED (MangaUpdates). */
    val certainty: Certainty = Certainty.CONFIRMED,
    /** The provider's own name for the title (shown when linking). */
    val name: String? = null,
)

/** Why a title could not be checked (D89). Shown in the app only, never notified. */
enum class ReleaseProblem(val text: String) {
    OFFLINE("Couldn't reach the service, will try again"),
    KEY("Key not accepted, check Connected apps › Game info"),
    NOT_FOUND("Not found any more, pick it again"),
    ERROR("The service answered something odd, will try again"),
}

/** What the phone remembers per title (keyed by the title's id, which never changes). */
@Serializable
data class TitleWatch(
    val link: ReleaseLink? = null,
    /** The per-title switch: null = default (on), false = off for this title. */
    val follow: Boolean? = null,
    val snoozeUntil: Long = 0,
    /** The last good answer (the baseline the next answer is compared with). */
    val info: ReleaseInfo? = null,
    val okAt: Long = 0,
    val triedAt: Long = 0,
    /** [ReleaseProblem] name of the last failed check, null after a good one. */
    val problem: String? = null,
    /** "Moved from Thu 11 Dec" / "No date any more" / "Cancelled": in the app only. */
    val moved: String? = null,
    /** You removed the automatic link: it is not taken again until you pick one. */
    val unlinked: Boolean = false,
    /**
     * B25 closeout F02: goes up on every link / unlink. A provider answer that was asked for under an older value is
     * thrown away, so a slow answer for the previous link can never land on the new one.
     */
    val gen: Long = 0,
    /**
     * P4-05 (D118): the highest count ever seen for this link (episodes / chapters out). Only a count above it can be
     * announced, so a provider that lowers its count and raises it again never repeats an alert. Reset on a new link.
     */
    val high: Int? = null,
    /** P4-05 (D118): games: this link has already been seen out (announced once, never again). */
    val gameOut: Boolean = false,
    /** P4-05 (D120): the next good answer only becomes the new baseline (after New releases or this title was off). */
    val rebase: Boolean = false,
    /** P4-05 (D123): which title this memory belongs to ([Releases.fingerprint]); another save's title doesn't match. */
    val key: String? = null,
    /**
     * P4-05 closeout (correction 4): a trusted answer (a count, or a game's known state, not cancelled) has set this
     * link's baseline. Until then nothing is announced: an unknown or cancelled answer is never a baseline.
     */
    val based: Boolean = false,
    /** P4-05 closeout (correction 3): series: the newest season and episode ever seen out ("S2 E3" = 2, 3). */
    val hiS: Int? = null,
    val hiE: Int? = null,
    /**
     * P4-05 closeout round 2 (correction 2): series from a B25 file: an announced or queued episode count ("ep:N") that
     * the last answer's seasons could not place (TVmaze had rolled the count back). Placed with the seasons of the next
     * trusted answer that reaches it; until then nothing is announced for this link (owner trade-off: never repeat).
     */
    val legacyN: Int? = null,
)

/** A release waiting for the next digest. [id] is stable: the same release never gets a second id. */
@Serializable
data class PendingRelease(
    val id: String, val itemId: Long, val text: String, val at: Long,
    /** P4-05 (D119): the count this release reaches and the high it was above; null for games and old entries. */
    val upTo: Int? = null,
    val base: Int? = null,
    /** P4-05 (D119): the newest one in words ("Episode 7"), to rewrite the line before the digest. */
    val what: String? = null,
    /** P4-05 closeout (correction 2): the fingerprint of the title it was made for; another title never shows it. */
    val key: String? = null,
    /** P4-05 closeout (correction 3): series: the episode it reaches and the high it was above, as [season, episode]. */
    val top: List<Int>? = null,
    val from: List<Int>? = null,
)

@Serializable
data class ReleaseFile(
    /** P4-05: version of this file. Missing (B25) = 1; [Releases.migrate] brings it to [Releases.FILE_VERSION]. */
    val version: Int = 1,
    /** D87: off until turned on. */
    val enabled: Boolean = false,
    val digestHour: Int = Releases.DEFAULT_HOUR,
    val digestMinute: Int = 0,
    val titles: Map<String, TitleWatch> = emptyMap(),
    /** Release ids already in a digest (newest last, capped). */
    val notified: List<String> = emptyList(),
    val pending: List<PendingRelease> = emptyList(),
    /** The local day (ISO) of the last digest: at most one a day. */
    val lastDigestDay: String = "",
    val lastRunAt: Long = 0,
    /** B25 closeout F04: a digest held back while driving is tried again at this moment (0: none). */
    val retryAt: Long = 0,
    /**
     * P4-05 closeout round 2 (correction 3): goes up each time New releases is switched off or on. An answer asked for
     * under an older value is dropped, also for a title that had no memory yet.
     */
    val onGen: Long = 0,
) {
    /** The raw memory under a title number (may belong to another save's title: use [watch] with the title). */
    fun watch(id: Long): TitleWatch = titles[id.toString()] ?: TitleWatch()
    fun withWatch(id: Long, w: TitleWatch) = copy(titles = titles + (id.toString() to w))

    /**
     * P4-05 (D123): this title's memory, or a fresh one when the memory under its number belongs to another title.
     * Closeout (correction 2): the same title whose type changed keeps its switch and snooze ([Releases.adopt]).
     */
    fun watch(i: Item): TitleWatch = Releases.adopt(titles[i.id.toString()], i)

    /** P4-05 (D123, review A-F1): the memory under [i]'s number was made for another save's title. */
    fun foreign(i: Item): Boolean = titles[i.id.toString()]?.key.let { it != null && it != Releases.fingerprint(i) }

    /**
     * P4-05 closeout (correction 2): [p] was queued for [i] itself: by its own fingerprint, or (entries from before
     * fingerprints) by the fingerprint of the memory it was queued under.
     */
    fun belongs(p: PendingRelease, i: Item): Boolean {
        if (p.itemId != i.id) return false
        val k = p.key ?: titles[i.id.toString()]?.key
        return k == null || k == Releases.fingerprint(i)
    }

    /**
     * P4-05 (D123): saves [w] for [i], stamped with the title's fingerprint. Closeout (correction 2): releases queued
     * under this number for another title leave the queue in the same step (a snooze or switch edit made before the
     * next reconcile can never adopt them); older entries without a fingerprint take this title's.
     */
    fun withWatch(i: Item, w: TitleWatch): ReleaseFile {
        val fp = Releases.fingerprint(i)
        val q = pending.mapNotNull { p -> when { p.itemId != i.id -> p; !belongs(p, i) -> null; p.key == null -> p.copy(key = fp); else -> p } }
        return copy(titles = titles + (i.id.toString() to w.copy(key = fp)), pending = q)
    }
}

/** What the next digest notification says. [itemIds]: one per line; [ids]: every release id it covers. */
data class DigestPlan(val lines: List<String>, val itemIds: List<Long>, val ids: List<String>)

object Releases {
    const val DEFAULT_HOUR = 18
    /** D87: digests only between 06:00 and 20:59, so a chosen time is never inside quiet hours (21:00–04:00). */
    const val FIRST_HOUR = 6
    const val LAST_HOUR = 20
    const val SNOOZE_MS = 7L * 24 * 3600_000
    const val STALE_MS = 3L * 24 * 3600_000
    const val MAX_NOTIFIED = 1000
    const val MAX_PER_RUN = 30
    /**
     * P4-05: the current releases.json version (2: high-water marks, fingerprints, rebaseline, recheck fields; 3, the
     * closeout: trusted baselines, series positions, queued releases tied to their title).
     */
    const val FILE_VERSION = 3

    /**
     * P4-05 (D123): what identifies a title across saves: its type and the moment it was added (never edited). The
     * same save restored gives the same fingerprint; another save's title under the same number almost never does.
     */
    fun fingerprint(i: Item): String = "${i.type.name}:${i.addedAt}"

    /**
     * Closeout round 2: [a] and [b] are the same title: the same number and the same moment it was added (its type may
     * have changed, see [adopt]). Another save's title reusing the number was added at another moment.
     */
    fun sameTitle(a: Item, b: Item): Boolean = a.id == b.id && a.addedAt == b.addedAt

    /** Closeout round 2: a [fingerprint] carried by a notification still names [i] (type changes allowed, as [sameTitle]). */
    fun keyMatches(key: String, i: Item): Boolean = key.substringAfter(':') == i.addedAt.toString()

    private val countId = Regex("^(.+):(ep|ch):(\\d+)$")

    /** "anilist:5:ep:12" → ("anilist:5", 12); null for game ids and anything else. */
    internal fun countOf(id: String): Pair<String, Int>? = countId.find(id)?.let { m -> m.groupValues[3].toIntOrNull()?.let { m.groupValues[1] to it } }

    /**
     * P4-05: brings a B25 file (version 1) up to date. Each linked title's high-water mark becomes the highest of its
     * last answer and every release id already announced or queued for that link; a game whose ":out" id was announced
     * counts as already out. Queued releases get their count back from their id. Nothing is announced by this.
     * Closeout (version 3): a title with a usable last answer keeps it as its baseline ([TitleWatch.based]); a series
     * gets its newest season and episode (from the last answer and from announced ids); queued releases take the
     * fingerprint of the memory they were queued under.
     */
    fun migrate(f: ReleaseFile): ReleaseFile {
        if (f.version >= FILE_VERSION) return f
        val seen = (f.notified + f.pending.map { it.id })
        val counts = HashMap<String, Int>()
        val outs = HashSet<String>()
        seen.forEach { id ->
            countOf(id)?.let { (k, n) -> counts[k] = maxOf(counts[k] ?: 0, n) }
            if (id.endsWith(":out")) outs += id.removeSuffix(":out")
        }
        val titles = f.titles.mapValues { (_, w0) ->
            val l = w0.link
            val w = if (l == null || f.version >= 2) w0 else {
                val k = "${l.provider}:${l.id}"
                // Closeout round 2 (correction 2): a cancelled answer is not trusted evidence: it neither sets the high
                // nor the baseline (announced / queued ids still do).
                val ok = w0.info?.takeIf { !it.cancelled }
                val hi = listOfNotNull(w0.high, ok?.out, counts[k]).maxOrNull()
                // An announced TVmaze count the last answer's seasons can't place (rolled back): placed later.
                // Internal review round 2 (M1): only a proven roll-back (known seasons that sum below the count), never
                // merely missing season sizes.
                val legacy = counts[k]?.takeIf { n -> l.provider == "tvmaze" && w0.info?.perSeason?.let { it.isNotEmpty() && it.sum() < n } == true }
                w0.copy(high = hi, gameOut = w0.gameOut || k in outs || ok?.released == true, legacyN = legacy)
            }
            val info = w.info
            val based = w.based || (info != null && (w.gameOut || info.released != null || w.high != null))
            var hi: List<Int>? = if (w.hiS != null && w.hiE != null) listOf(w.hiS, w.hiE) else null
            if (l?.provider == "tvmaze" && info != null) {
                listOfNotNull(posOf(info), counts["${l.provider}:${l.id}"]?.let { posAt(it, info.perSeason) }, w.high?.let { posAt(it, info.perSeason) })
                    .forEach { p -> if (hi == null || after(p, hi!!)) hi = p }
            }
            w.copy(based = based, hiS = hi?.get(0), hiE = hi?.get(1))
        }
        val pending = f.pending.map { p ->
            val q = if (p.upTo != null) p else countOf(p.id)?.let { (_, n) -> p.copy(upTo = n) } ?: p
            if (q.key == null) titles[q.itemId.toString()]?.key?.let { q.copy(key = it) } ?: q else q
        }
        return f.copy(version = FILE_VERSION, titles = titles, pending = pending)
    }

    /**
     * P4-05 closeout (correction 2): what is kept from [w] for [i]. The same title (or memory from before fingerprints)
     * keeps everything; the same title whose type changed keeps its switch and snooze only; another title's memory is
     * not kept. The link generation moves on, so an answer that was on its way for the old memory is thrown away.
     */
    fun adopt(w: TitleWatch?, i: Item): TitleWatch = when {
        w == null -> TitleWatch()
        w.key == null || w.key == fingerprint(i) -> w
        w.key.substringAfter(':') == i.addedAt.toString() -> TitleWatch(gen = w.gen + 1, follow = w.follow, snoozeUntil = w.snoozeUntil)
        else -> TitleWatch(gen = w.gen + 1)
    }

    /**
     * P4-05 (D123): keeps release memory with the title it was made for. Memory under a number whose title is gone, or
     * whose fingerprint differs (a different save was restored), is replaced by a fresh one (a silent baseline next
     * time) and its queued releases leave the queue. Memory without a fingerprint (B25) takes the current title's.
     * The link generation moves on, so an answer that was on its way for the old title is thrown away.
     */
    fun reconcile(f: ReleaseFile, items: List<Item>): ReleaseFile {
        val byId = items.associateBy { it.id }
        val titles = HashMap<String, TitleWatch>()
        f.titles.forEach { (k, w) ->
            val i = k.toLongOrNull()?.let { byId[it] } ?: return@forEach
            // Review B-F2: the same title whose type you changed ("It's actually a series") keeps your switch and
            // snooze; only its provider memory starts again ([adopt]).
            titles[k] = adopt(w, i).copy(key = fingerprint(i))
        }
        // Closeout (correction 2): a queued release stays only with the title it was made for.
        val pending = f.pending.mapNotNull { p ->
            val i = byId[p.itemId]?.takeIf { f.belongs(p, it) } ?: return@mapNotNull null
            if (p.key == null) p.copy(key = fingerprint(i)) else p
        }
        val n = f.copy(titles = titles, pending = pending)
        return if (n == f) f else n
    }

    /**
     * P4-05 closeout (correction 5): a title that stopped being followed (its switch is off, or it left its list:
     * finished, paused, abandoned) rebaselines at once, not only at the next check, so leaving and coming back between
     * two checks never announces what came out meanwhile. The link generation moves on, so an answer that was on its
     * way is thrown away. Run whenever the library changes (and at each check).
     */
    fun markAway(f: ReleaseFile, items: List<Item>): ReleaseFile {
        val byId = items.associateBy { it.id }
        val away = HashSet<Long>()
        val titles = f.titles.mapValues { (k, w) ->
            val i = k.toLongOrNull()?.let { byId[it] }
            if (i == null || (w.key != null && w.key != fingerprint(i))) w
            else if (!w.rebase && (w.based || w.info != null) && !(eligible(i) && switchedOn(w))) { away += i.id; w.copy(rebase = true, gen = w.gen + 1) }
            else w
        }
        // Internal review A-F2: like switching the title back on (D120), its old queue goes too, so coming back between
        // two checks never announces a release from before it left.
        return if (away.isEmpty()) f else f.copy(titles = titles, pending = f.pending.filter { it.itemId !in away })
    }

    /**
     * Closeout round 2 (correction 3): [i] is leaving its list right now (the library write hook). Like [markAway], but
     * also for a title with no memory yet: its link generation moves on (an answer on its way is dropped), it
     * rebaselines when it had a baseline, and its queue goes.
     */
    fun leave(f: ReleaseFile, i: Item): ReleaseFile {
        val w = f.watch(i)
        val g = maxOf(w.gen, f.watch(i.id).gen) + 1
        return f.withWatch(i, w.copy(gen = g, rebase = w.rebase || w.based || w.info != null)).copy(pending = f.pending.filter { it.itemId != i.id })
    }

    /** P4-05 (D120): turning New releases on after it was off: the old queue is cleared and every title rebaselines. */
    fun setEnabled(f: ReleaseFile, on: Boolean): ReleaseFile = when {
        on == f.enabled -> f
        // Closeout (correction 5): either way the link generations move on, so an answer asked for before the switch
        // can never land after it (it would end the rebaseline with a count from before the pause).
        !on -> f.copy(enabled = false, retryAt = 0, onGen = f.onGen + 1, titles = f.titles.mapValues { (_, w) -> w.copy(gen = w.gen + 1) })
        else -> f.copy(enabled = true, pending = emptyList(), retryAt = 0, onGen = f.onGen + 1, titles = f.titles.mapValues { (_, w) -> w.copy(rebase = true, gen = w.gen + 1) })
    }

    /** P4-05 (D120): this title's own switch. Turning it back on clears its queue and rebaselines it. */
    fun setFollow(f: ReleaseFile, i: Item, on: Boolean): ReleaseFile {
        val w = f.watch(i)
        if (on == switchedOn(w)) return f
        // Closeout (correction 5): the link generation moves on (see [setEnabled]).
        val g = maxOf(w.gen, f.watch(i.id).gen) + 1
        val n = if (on) w.copy(follow = true, rebase = true, gen = g) else w.copy(follow = false, gen = g)
        return f.withWatch(i, n).copy(pending = if (on) f.pending.filter { it.itemId != i.id } else f.pending)
    }

    fun supported(t: MediaType) = t == MediaType.ANIME || t == MediaType.SERIES || t == MediaType.MANGA || t == MediaType.GAME

    /**
     * D87: shows and manga you are watching / reading or caught up with; games on your Someday or Up next list.
     * Finished, paused and abandoned titles are never followed.
     */
    fun eligible(i: Item): Boolean = when (i.type) {
        MediaType.ANIME, MediaType.SERIES, MediaType.MANGA -> i.place == Place.NOW || i.place == Place.UP_NEXT || i.place == Place.CAUGHT_UP
        MediaType.GAME -> i.place == Place.SOMEDAY || i.place == Place.UP_NEXT
        else -> false
    }

    fun switchedOn(w: TitleWatch) = w.follow ?: true

    fun following(f: ReleaseFile, i: Item): Boolean = f.enabled && eligible(i) && switchedOn(f.watch(i))

    fun clampHour(h: Int) = h.coerceIn(FIRST_HOUR, LAST_HOUR)

    /**
     * D86: the id a title already has from the search it was added with (AniList anime, TVmaze series, Steam or RAWG
     * games), or its AniList progress link. Manga need "Find release info" (MangaUpdates has its own ids).
     */
    fun autoLink(i: Item, hasRawg: Boolean): ReleaseLink? {
        val ext = i.externalId?.trim()?.takeIf { it.isNotEmpty() && it.all { c -> c.isDigit() } }
        val aniLinked = i.linkId?.trim()?.takeIf { i.linkSource == "anilist" && it.isNotEmpty() && it.all { c -> c.isDigit() } }
        return when (i.type) {
            MediaType.ANIME -> when {
                i.source == "anilist" && ext != null -> ReleaseLink("anilist", ext, auto = true)
                aniLinked != null -> ReleaseLink("anilist", aniLinked, auto = true)
                else -> null
            }
            MediaType.SERIES -> if (i.source == "tvmaze" && ext != null) ReleaseLink("tvmaze", ext, auto = true) else null
            MediaType.GAME -> when {
                i.source == "steam" && ext != null -> ReleaseLink("steam", ext, auto = true)
                i.source == "rawg" && ext != null && hasRawg -> ReleaseLink("rawg", ext, auto = true)
                else -> null
            }
            else -> null
        }
    }

    fun linkFor(i: Item, w: TitleWatch, hasRawg: Boolean): ReleaseLink? = w.link ?: if (w.unlinked) null else autoLink(i, hasRawg)

    /**
     * B25 closeout F02: an answer asked for with [link] while the title's watch had [gen] still applies only when
     * nothing was linked or unlinked in between and the title still uses the same link.
     */
    fun stillCurrent(i: Item, cur: TitleWatch, gen: Long, link: ReleaseLink, hasRawg: Boolean): Boolean =
        cur.gen == gen && (cur.key == null || cur.key == fingerprint(i)) && link.same(linkFor(i, cur, hasRawg))

    /**
     * P4-05 closeout (correction 5): an answer is stored only if [stillCurrent] and the title ([i] as the library has it
     * now) is still followed: an answer for a title that was switched off or left its list meanwhile is refused.
     * [force]: a check asked for while New releases is off.
     */
    fun applies(f: ReleaseFile, i: Item, gen: Long, link: ReleaseLink, hasRawg: Boolean, force: Boolean = false): Boolean =
        stillCurrent(i, f.watch(i.id), gen, link, hasRawg) && eligible(i) && switchedOn(f.watch(i)) && (f.enabled || force)

    /**
     * You picked a match ("Find release info"). Another entry: a new baseline (nothing already out is announced).
     * Closeout (correction 3): the entry it already follows (picked again, or the automatic one picked by hand) keeps
     * its memory: its high-water mark, baseline and queue, so nothing is announced twice even without announced ids.
     */
    fun pick(f: ReleaseFile, i: Item, link: ReleaseLink): ReleaseFile {
        val o = f.watch(i)
        val g = maxOf(f.watch(i.id).gen, o.gen) + 1
        val current = o.link ?: if (o.unlinked) null else autoLink(i, hasRawg = true)
        if (link.same(current)) return f.withWatch(i, o.copy(link = link, unlinked = false, gen = g))
        return relinked(f, i.id, TitleWatch(link = link, follow = o.follow, snoozeUntil = o.snoozeUntil, gen = g, key = fingerprint(i)))
    }

    /** You removed the link (also the automatic one). */
    fun unpick(f: ReleaseFile, i: Item): ReleaseFile {
        val o = f.watch(i)
        val g = maxOf(f.watch(i.id).gen, o.gen) + 1
        return relinked(f, i.id, TitleWatch(follow = o.follow, snoozeUntil = o.snoozeUntil, unlinked = true, gen = g, key = fingerprint(i)))
    }

    /** Snooze for a week ([until] > now) or end the snooze (0). */
    fun snooze(f: ReleaseFile, i: Item, until: Long): ReleaseFile =
        f.withWatch(i, f.watch(i).copy(snoozeUntil = until, gen = maxOf(f.watch(i).gen, f.watch(i.id).gen)))

    /** B25 closeout F02: a new link (or none) starts over: queued releases of the previous link leave the queue. */
    fun relinked(f: ReleaseFile, id: Long, w: TitleWatch): ReleaseFile =
        f.withWatch(id, w).copy(pending = f.pending.filter { it.itemId != id })

    /** B25 closeout F04: the next digest alarm, or the earlier driving retry when one is waiting. */
    fun alarmAt(f: ReleaseFile, nextDigest: Long, now: Long): Long =
        if (f.retryAt > now && f.retryAt < nextDigest) f.retryAt else nextDigest

    /** Episodes / chapters you have had, counted the way the provider counts them (null: unknown). */
    fun done(i: Item, info: ReleaseInfo?): Int? = when (i.type) {
        MediaType.MANGA -> i.chapter
        // AniList counts episodes per entry (one season), like the AniList progress link writes them.
        MediaType.ANIME -> i.episode
        MediaType.SERIES -> {
            val s = i.season.coerceAtLeast(1)
            val per = info?.perSeason
            if (per != null && per.size >= s - 1) per.take(s - 1).sum() + i.episode.coerceAtLeast(0) else CaughtUp.done(i)
        }
        else -> null
    }

    /** How many are out that you haven't had yet (null or 0: none / unknown). */
    fun newCount(i: Item, info: ReleaseInfo?): Int? {
        if (i.type == MediaType.GAME) return null
        val out = info?.out ?: return null
        val d = done(i, info) ?: return null
        return (out - d).takeIf { it > 0 }
    }

    /** "2 new episodes out" (the Caught up badge, D88), from the release check. */
    fun newOutText(i: Item, w: TitleWatch?): String? = newCount(i, w?.info)?.let { n ->
        val unit = if (i.type == MediaType.MANGA) "chapter" else "episode"
        "$n new $unit${if (n == 1) "" else "s"} out" + if (w?.info?.certainty == Certainty.REPORTED) " (reported)" else ""
    }

    private fun unitWord(t: MediaType) = if (t == MediaType.MANGA) "ch" else "ep"

    /**
     * P4-05 closeout (correction 4): an answer that may set a baseline or move a high: not cancelled, and with real
     * evidence: a count (shows, manga), a season and episode (series) or a known out / not-out state (games). Unknown
     * is neither "out" nor "not out".
     */
    fun trusted(i: Item, info: ReleaseInfo): Boolean = !info.cancelled && when (i.type) {
        MediaType.GAME -> info.released != null
        MediaType.SERIES -> info.out != null || posOf(info) != null
        else -> info.out != null
    }

    private val seRegex = Regex("^S(\\d+) E(\\d+)$")

    /** P4-05 closeout (correction 3): a series answer's newest episode as [season, episode] ("S2 E3"), or null. */
    internal fun posOf(info: ReleaseInfo?): List<Int>? =
        info?.latest?.let { seRegex.find(it.trim()) }?.let { m -> listOfNotNull(m.groupValues[1].toIntOrNull(), m.groupValues[2].toIntOrNull()).takeIf { it.size == 2 && it[0] >= 1 } }

    /** [a] comes after [b] (season first, then episode). */
    internal fun after(a: List<Int>, b: List<Int>) = a[0] > b[0] || (a[0] == b[0] && a[1] > b[1])

    /** Position from the very first episode, with these episodes-per-season counts (null: unknown). */
    internal fun index(p: List<Int>, per: List<Int>?): Int? =
        if (p[0] == 1) p[1] else per?.takeIf { it.size >= p[0] - 1 }?.take(p[0] - 1)?.sum()?.plus(p[1])

    /** The season and episode of the [n]th episode with these counts (null: unknown). */
    internal fun posAt(n: Int, per: List<Int>?): List<Int>? {
        // Internal review B-F2: never beyond the episodes these counts know about (a count from before a provider lowered
        // an earlier season would otherwise point past the real newest episode).
        if (per.isNullOrEmpty() || n <= 0 || n > per.sum()) return null
        var rest = n
        per.forEachIndexed { k, c -> if (rest <= c || k == per.lastIndex) return listOf(k + 1, rest); rest -= c }
        return null
    }

    /**
     * Compares a new answer with the last good one (the baseline). Returns the updated watch and the releases to put in
     * the digest. The first trusted answer for a link (or after picking another link) only becomes the baseline:
     * nothing that was already out is announced (D87). A release is announced only when it is out and you haven't had
     * it yet. Closeout: only a trusted answer ([trusted]) can set the baseline, move the high or end a rebaseline
     * (correction 4); a series is followed by season and episode, so TVmaze recounting an earlier season never
     * announces an episode twice (correction 3); every release carries its title's fingerprint (correction 2).
     */
    fun evaluate(i: Item, old: TitleWatch, info: ReleaseInfo, link: ReleaseLink, now: Long, zone: ZoneId): Pair<TitleWatch, List<PendingRelease>> {
        val sameLink = link.same(old.link) || (old.link == null && (old.info != null || old.based))
        val prev = old.info.takeIf { sameLink }
        val trusted = trusted(i, info)
        // P4-05 (D120): after a pause the answer only becomes the baseline (nothing that came out meanwhile is announced).
        // B25 closeout F03 / closeout correction 4: an untrusted answer (cancelled, unknown) never announces anything.
        // P4-05 (D118): the high-water mark of this link (no fallback to an untrusted earlier answer any more).
        val high0 = if (sameLink) old.high else null
        val hiOld = if (sameLink && old.hiS != null && old.hiE != null) listOf(old.hiS, old.hiE) else null
        // Closeout round 2 (correction 2): a B25 count not placed yet is placed with this trusted answer's seasons; until
        // it can be, nothing is announced for this link (never the same episode twice).
        val legacyOld = if (sameLink) old.legacyN else null
        // Internal review round 2 (M1): an answer without season sizes can't place it: its own newest episode becomes the
        // silent high instead (nothing announced with that answer), so the series is never silenced for good.
        val unsized = legacyOld != null && trusted && info.perSeason.isNullOrEmpty()
        val placed = if (legacyOld != null && trusted) (if (unsized) posOf(info) else posAt(legacyOld, info.perSeason)) else null
        val hi0 = if (placed != null && (hiOld == null || after(placed, hiOld))) placed else hiOld
        val legacy = if (placed != null || unsized) null else legacyOld
        val announce = sameLink && old.based && !old.rebase && trusted && legacy == null
        val wasOut = sameLink && old.gameOut
        val pos = if (i.type == MediaType.SERIES) posOf(info) else null
        val fp = fingerprint(i)
        val events = mutableListOf<PendingRelease>()
        val name = shortTitle(i.title)
        if (announce) {
            if (i.type == MediaType.GAME) {
                if (info.released == true && !wasOut)
                    events += PendingRelease("${link.provider}:${link.id}:out", i.id, "$name is out 🎮", now, key = fp)
            } else if (pos != null && hi0 != null) {
                // Correction 3: a series release is "S2 E3", whatever TVmaze says about earlier seasons later.
                if (after(pos, hi0)) {
                    val per = info.perSeason
                    val top = index(pos, per)
                    val from = index(hi0, per)
                    val what = "S${pos[0]} E${pos[1]}"
                    val fresh = if (top != null && from != null) top - maxOf(done(i, info) ?: from, from) else null
                    if (fresh == null || fresh > 0) {
                        val text = if (fresh != null) countText(name, fresh, what, false)
                            else if (pos[0] == hi0[0] && pos[1] == hi0[1] + 1) "$name: $what is out" else noCountText(name, i.type, what, false)
                        events += PendingRelease("${link.provider}:${link.id}:s${pos[0]}e${pos[1]}", i.id, text, now, upTo = top, base = from, what = what, key = fp, top = pos, from = hi0)
                    }
                }
            } else if (i.type != MediaType.SERIES || hi0 == null) {
                val o = info.out
                if (o != null && high0 != null && o > high0) {
                    val base = maxOf(done(i, info) ?: high0, high0)
                    val fresh = o - base
                    if (fresh > 0) {
                        val what = info.latest ?: (if (i.type == MediaType.MANGA) "Chapter $o" else "Episode $o")
                        val rep = info.certainty == Certainty.REPORTED
                        events += PendingRelease("${link.provider}:${link.id}:${unitWord(i.type)}:$o", i.id, countText(name, fresh, what, rep), now, upTo = o, base = high0, what = what, key = fp)
                    }
                }
            }
        }
        val moved = movedNote(prev, info, zone) ?: old.moved.takeIf { prev != null && (info.next ?: info.date)?.dateKey == (prev.next ?: prev.date)?.dateKey }
        // B25 closeout F03: an answer without a count (incomplete) keeps the count from the last good answer.
        val kept = if (prev != null && info.out == null && i.type != MediaType.GAME) info.copy(out = prev.out, latest = info.latest ?: prev.latest, perSeason = info.perSeason ?: prev.perSeason) else info
        // D118: the high only goes up, and only with a trusted answer; a new link starts from its first trusted answer.
        val high = if (trusted) listOfNotNull(high0, info.out).maxOrNull() else high0
        val hi = if (trusted && pos != null && (hi0 == null || after(pos, hi0))) pos else hi0
        val gameOut = wasOut || (trusted && info.released == true)
        // Review B-F1 / correction 4: only a trusted answer ends the rebaseline or sets the baseline.
        val w = old.copy(link = link, info = kept, okAt = now, triedAt = now, problem = null, moved = moved, high = high, gameOut = gameOut,
            rebase = old.rebase && !trusted, based = (sameLink && old.based) || trusted, hiS = hi?.get(0), hiE = hi?.get(1), legacyN = legacy)
        return w to events
    }

    private fun countText(name: String, fresh: Int, what: String, reported: Boolean): String {
        val rep = if (reported) " (reported)" else ""
        return if (fresh == 1) "$name: $what is out$rep" else "$name: $fresh new, up to $what$rep"
    }

    /** P4-05 closeout (correction 6): the line when the first new one can't be known: no number is claimed. */
    private fun noCountText(name: String, t: MediaType, what: String, reported: Boolean): String =
        "$name: new ${if (t == MediaType.MANGA) "chapters" else "episodes"}, up to $what" + if (reported) " (reported)" else ""

    /** What a B25 line said was the newest ("… up to Episode 12", "…: Chapter 9 is out"), for entries without [PendingRelease.what]. */
    private fun legacyWhat(text: String): String? {
        val t = text.removeSuffix(" (reported)")
        // Internal review A-F3: the title itself may contain ": " ("Mission: Impossible: Episode 13 is out").
        return t.substringAfterLast("up to ", "").ifEmpty { null } ?: t.substringAfterLast(": ", "").removeSuffix(" is out").takeIf { t.endsWith(" is out") && it.isNotEmpty() }
    }

    /** D87: a date that moved, disappeared or was cancelled is noted for the app only (never a buzz). */
    internal fun movedNote(prev: ReleaseInfo?, now: ReleaseInfo, zone: ZoneId): String? {
        if (prev == null) return null
        if (now.cancelled && !prev.cancelled) return "Cancelled"
        val a = prev.next ?: prev.date
        val b = now.next ?: now.date
        if (a == null) return null
        if (now.released == true) return null
        if (b == null) return if (now.ended) null else "No date any more (was ${whenText(a, zone)})"
        if (a.label == b.label && a.dateKey != b.dateKey) return "Moved from ${whenText(a, zone)}"
        return null
    }

    /** Adds new releases to the queue, leaving out ids already queued or already in a digest (no duplicates, D87). */
    fun enqueue(f: ReleaseFile, events: List<PendingRelease>): ReleaseFile {
        val known = f.notified.toHashSet() + f.pending.map { it.id }
        val add = events.filter { it.id !in known }.distinctBy { it.id }
        return if (add.isEmpty()) f else f.copy(pending = f.pending + add)
    }

    /** Forgets titles that were deleted, and drops queued releases of titles no longer followed. */
    fun prune(f: ReleaseFile, items: List<Item>): ReleaseFile {
        val g = markAway(reconcile(f, items), items)
        val byId = items.associateBy { it.id }
        val pending = g.pending.filter { p -> byId[p.itemId]?.let { following(g, it) } == true }
        // P4-05 (D120): a title that is not followed now (switch off, finished, moved off its list) rebaselines when it
        // comes back, so what came out meanwhile is not announced late.
        val titles = g.titles.mapValues { (k, w) ->
            val i = k.toLongOrNull()?.let { byId[it] }
            if (i != null && !following(g, i) && !w.rebase && w.info != null) w.copy(rebase = true) else w
        }
        return g.copy(titles = titles, pending = pending)
    }

    /** How far a queued release reaches, counted the way [done] counts (series: from its season and episode). */
    private fun upToOf(p: PendingRelease, info: ReleaseInfo?): Int? = p.top?.let { index(it, info?.perSeason) } ?: p.upTo ?: countOf(p.id)?.second

    /** The high a queued release was above, counted the same way (null: unknown, as for B25 entries). */
    private fun baseOf(p: PendingRelease, info: ReleaseInfo?): Int? = if (p.from != null) index(p.from, info?.perSeason) else p.base

    /**
     * P4-05 (D119): just before the digest, queued releases you have already watched or read leave the queue (and are
     * remembered, so they never come back). Entries made for another title are never measured against this title.
     */
    fun dropConsumed(f: ReleaseFile, items: List<Item>): ReleaseFile {
        val byId = items.associateBy { it.id }
        val gone = f.pending.filter { p ->
            val i = byId[p.itemId]?.takeIf { f.belongs(p, it) } ?: return@filter false
            val info = f.watch(i).info
            val upTo = upToOf(p, info) ?: return@filter false
            val d = done(i, info) ?: return@filter false
            d >= upTo
        }.map { it.id }.toSet()
        if (gone.isEmpty()) return f
        return f.copy(pending = f.pending.filter { it.id !in gone }, notified = (f.notified + gone.filter { it !in f.notified }).takeLast(MAX_NOTIFIED))
    }

    /**
     * P4-05 (D119): the digest line for one title's queued releases, counted against what you have had now.
     * Closeout (correction 6): when the first new one is not known for every entry (B25 entries, or B25 and newer ones
     * mixed), no number is claimed: "new episodes, up to Episode 14", or "Episode 14 is out" when only one is left.
     */
    internal fun lineFor(i: Item, ps: List<PendingRelease>, w: TitleWatch): String? {
        val newest = ps.maxBy { it.at }
        if (i.type == MediaType.GAME) return newest.text
        val info = w.info
        val top = ps.maxBy { upToOf(it, info) ?: -1 }
        val topN = upToOf(top, info)
        val what = top.what ?: legacyWhat(top.text) ?: return newest.text
        val rep = info?.certainty == Certainty.REPORTED || ps.any { it.text.endsWith("(reported)") }
        val d = done(i, info)
        if (topN != null && d != null && d >= topN) return null
        val bases = ps.map { baseOf(it, info) }
        val name = shortTitle(i.title)
        if (topN == null || bases.any { it == null }) {
            return if (topN != null && d != null && topN - d == 1) "$name: $what is out" + (if (rep) " (reported)" else "") else noCountText(name, i.type, what, rep)
        }
        val base = bases.filterNotNull().min()
        val fresh = topN - maxOf(d ?: base, base)
        if (fresh <= 0) return null
        return countText(name, fresh, what, rep)
    }

    /**
     * D87: the digest, at most one a day: at or after the chosen time, not in quiet hours, not while driving, with at
     * least one queued release of a followed title that isn't snoozed. Snoozed ones stay queued for a later digest.
     */
    fun digest(f: ReleaseFile, items: List<Item>, now: Long, zone: ZoneId, quiet: Boolean, driving: Boolean): DigestPlan? {
        if (!f.enabled || quiet || driving) return null
        val t = Instant.ofEpochMilli(now).atZone(zone)
        if (f.lastDigestDay == t.toLocalDate().toString()) return null
        if (t.toLocalTime().isBefore(LocalTime.of(clampHour(f.digestHour), f.digestMinute.coerceIn(0, 59)))) return null
        val byId = items.associateBy { it.id }
        val ready = f.pending.filter { p ->
            val i = byId[p.itemId]
            // Review A-F1 / closeout correction 2: a release queued for another title under this number is never
            // announced as this one, whatever edits were made to this title's memory before the next reconcile.
            i != null && f.belongs(p, i) && following(f, i) && f.watch(i).snoozeUntil <= now && p.id !in f.notified
        }
        if (ready.isEmpty()) return null
        val perItem = ready.groupBy { it.itemId }
        // P4-05 (D119): each line counts only what you haven't had yet; a title with nothing left is left out.
        val lines = perItem.mapNotNull { (k, ps) -> lineFor(byId[k]!!, ps, f.watch(byId[k]!!))?.let { k to it } }.toMap()
        if (lines.isEmpty()) return null
        val order = lines.keys.sortedBy { k -> perItem[k]!!.minOf { it.at } }
        return DigestPlan(order.map { lines[it]!! }, order, order.flatMap { k -> perItem[k]!!.map { it.id } })
    }

    /** After the digest is posted: its ids are remembered (capped, newest kept) and leave the queue. */
    fun afterDigest(f: ReleaseFile, plan: DigestPlan, today: LocalDate): ReleaseFile {
        val ids = plan.ids.toSet()
        return f.copy(
            notified = (f.notified + plan.ids.filter { it !in f.notified }).takeLast(MAX_NOTIFIED),
            pending = f.pending.filter { it.id !in ids },
            lastDigestDay = today.toString(),
            retryAt = 0,
        )
    }

    /** The next digest time (today if still ahead, else tomorrow). */
    fun nextDigestAt(f: ReleaseFile, now: LocalDateTime): LocalDateTime {
        val today = now.toLocalDate().atTime(clampHour(f.digestHour), f.digestMinute.coerceIn(0, 59))
        return if (today.isAfter(now.plusSeconds(30))) today else today.plusDays(1)
    }

    /** Which titles a run checks: followed ones, the longest-unchecked first, at most [MAX_PER_RUN]. */
    fun toCheck(f: ReleaseFile, items: List<Item>): List<Item> =
        items.filter { following(f, it) }.sortedBy { f.watch(it).triedAt }.take(MAX_PER_RUN)

    // ------------------------------------------------------------------ words

    private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val dayYearFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    /** "Thu 11 Dec, 03:00", "Thu 11 Dec", "Q2 2027", in your time zone. */
    fun whenText(u: Upcoming, zone: ZoneId, today: LocalDate = LocalDate.now(zone)): String {
        fun d(x: LocalDate) = if (x.year == today.year || x.isBefore(today.plusMonths(6))) dayFmt.format(x) else dayYearFmt.format(x)
        u.at?.let { val z = Instant.ofEpochMilli(it).atZone(zone); return d(z.toLocalDate()) + ", " + timeFmt.format(z) }
        u.day?.let { s -> runCatching { LocalDate.parse(s) }.getOrNull()?.let { return d(it) } }
        return u.text ?: "no date yet"
    }

    fun upcomingText(u: Upcoming, zone: ZoneId, today: LocalDate = LocalDate.now(zone)): String =
        if (u.certainty == Certainty.TBA && u.at == null && u.day == null) "${u.label}: no date yet"
        else "${u.label}: ${whenText(u, zone, today)} (${u.certainty.label})"

    /** The title page's one line (D89). */
    fun statusLine(i: Item, w: TitleWatch, f: ReleaseFile, link: ReleaseLink?, now: Long, zone: ZoneId, showOff: Boolean = true): String {
        if (!supported(i.type)) return "Release alerts aren't available for books."
        if (!eligible(i)) return if (i.type == MediaType.GAME) "Only for games on your Someday or Up next list." else "Only for titles you're watching, reading or caught up with."
        if (!switchedOn(w)) return "Off for this title."
        if (link == null) return "Not linked yet: tap Find release info."
        val parts = mutableListOf<String>()
        if (!f.enabled && showOff) parts += "New releases are off (Settings › Notifications)"
        if (w.snoozeUntil > now) parts += "Snoozed until " + dayFmt.format(Instant.ofEpochMilli(w.snoozeUntil).atZone(zone).toLocalDate())
        val info = w.info
        // P4-05 (D122): the same rule as the Releases screen's "Can't check" group.
        healthText(w, link, now, zone, f.enabled)?.let { parts += it }
        if (info != null) parts += infoText(i, info, zone)
        else if (health(w, link, now, f.enabled) == Health.OK) parts += "Not checked yet."
        w.moved?.let { parts += it }
        return parts.joinToString(" · ")
    }

    fun infoText(i: Item, info: ReleaseInfo, zone: ZoneId): String {
        val today = LocalDate.now(zone)
        if (i.type == MediaType.GAME) return when {
            info.released == true -> "Out now"
            info.cancelled -> "Cancelled"
            info.date != null -> "Release: " + (if (info.date.certainty == Certainty.TBA && info.date.at == null && info.date.day == null) "no date yet" else "${whenText(info.date, zone, today)} (${info.date.certainty.label})")
            else -> "Release: no date yet"
        }
        val bits = mutableListOf<String>()
        info.latest?.let { bits += "$it is out" + if (info.certainty == Certainty.REPORTED) " (reported)" else "" }
        newCount(i, info)?.let { n -> bits += "$n new for you" }
        when {
            info.cancelled -> bits += "Cancelled"
            info.next != null -> bits += upcomingText(info.next, zone, today)
            info.ended -> bits += "Finished airing"
            info.certainty != Certainty.REPORTED -> bits += "Next: no date yet"
        }
        return bits.joinToString(" · ")
    }

    /** The Releases screen's four groups (D89). */
    enum class Group(val title: String) { OUT("Out now"), COMING("Coming up"), NO_DATE("No date yet"), CANT("Can't check") }

    /**
     * P4-05 (D122): one rule for problems, used by the title page and the Releases screen. NEEDS_YOU: no link, key not
     * accepted, or not found. FAILING: never answered well, or no good answer for [Releases.STALE_MS] (while New
     * releases is on: checks should have run; review A-F2, as B25 showed it). A single failed try after a recent good
     * answer is still OK (shown normally). While New releases is off nothing is checked, so age alone is no problem.
     */
    enum class Health { OK, NEEDS_YOU, FAILING }

    private fun problemOf(w: TitleWatch) = w.problem?.let { p -> runCatching { ReleaseProblem.valueOf(p) }.getOrNull() }

    fun health(w: TitleWatch, link: ReleaseLink?, now: Long, enabled: Boolean = true): Health {
        // Closeout (correction 7): while New releases is off nothing is checked, so a passing problem (offline, an odd
        // answer) from before is no problem now; a key or a missing entry still needs you.
        val p = problemOf(w)?.takeIf { enabled || it == ReleaseProblem.KEY || it == ReleaseProblem.NOT_FOUND }
        val old = w.okAt > 0 && now - w.okAt > STALE_MS
        return when {
            link == null || p == ReleaseProblem.KEY || p == ReleaseProblem.NOT_FOUND -> Health.NEEDS_YOU
            p != null && (w.okAt == 0L || old) -> Health.FAILING
            enabled && old -> Health.FAILING
            else -> Health.OK
        }
    }

    /** P4-05 (D122): the reason shown for [health], the same words everywhere (null when OK). */
    fun healthText(w: TitleWatch, link: ReleaseLink?, now: Long, zone: ZoneId, enabled: Boolean = true): String? = when (health(w, link, now, enabled)) {
        Health.OK -> null
        Health.NEEDS_YOU -> if (link == null) "Not linked yet: tap Find release info." else problemOf(w)?.text ?: "Not linked yet: tap Find release info."
        Health.FAILING -> {
            val p = problemOf(w)
            if (w.okAt == 0L) p?.text ?: ReleaseProblem.ERROR.text
            else "Couldn't check since " + dayFmt.format(Instant.ofEpochMilli(w.okAt).atZone(zone).toLocalDate()) + (p?.let { " (" + it.text.substringBefore(",").lowercase() + ")" } ?: "")
        }
    }

    /**
     * P4-05 (D121): what a game's date means. Steam: the US store's date; RAWG and IGDB: one earliest date for any
     * platform, region unknown. Null for shows and manga.
     */
    fun dateScope(i: Item, link: ReleaseLink?): String? = if (i.type != MediaType.GAME || link == null) null else when (link.provider) {
        "steam" -> "Date from the Steam store (US store)"
        "rawg" -> "Date from RAWG: earliest date on any platform, region unknown"
        "igdb" -> "Date from IGDB: earliest date on any platform, region unknown"
        else -> null
    }

    fun group(i: Item, w: TitleWatch, link: ReleaseLink?, now: Long, enabled: Boolean = true): Group {
        val info = w.info
        if (info == null || health(w, link, now, enabled) != Health.OK) return Group.CANT
        if (i.type == MediaType.GAME) return when {
            info.released == true -> Group.OUT
            info.date != null && (info.date.at != null || info.date.day != null || info.date.certainty != Certainty.TBA) -> Group.COMING
            else -> Group.NO_DATE
        }
        return when {
            newCount(i, info) != null -> Group.OUT
            info.next != null && info.next.certainty != Certainty.TBA -> Group.COMING
            else -> Group.NO_DATE
        }
    }

    /** "Dungeon Crawler Carl: Book 2" → "Dungeon Crawler Carl", capped (the same rule as other notifications). */
    fun shortTitle(t: String): String {
        val base = t.substringBefore(':').substringBefore(" - ").trim().ifEmpty { t }
        return if (base.length <= 28) base else base.take(27).trimEnd() + "…"
    }
}
