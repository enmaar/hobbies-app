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
)

/** A release waiting for the next digest. [id] is stable: the same release never gets a second id. */
@Serializable
data class PendingRelease(val id: String, val itemId: Long, val text: String, val at: Long)

@Serializable
data class ReleaseFile(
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
) {
    fun watch(id: Long): TitleWatch = titles[id.toString()] ?: TitleWatch()
    fun withWatch(id: Long, w: TitleWatch) = copy(titles = titles + (id.toString() to w))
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

    fun following(f: ReleaseFile, i: Item): Boolean = f.enabled && eligible(i) && switchedOn(f.watch(i.id))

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
        cur.gen == gen && link.same(linkFor(i, cur, hasRawg))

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
     * Compares a new answer with the last good one (the baseline). Returns the updated watch and the releases to put in
     * the digest. The first answer for a link (or after picking another link) only becomes the baseline: nothing that
     * was already out is announced (D87). A release is announced only when it is out and you haven't had it yet.
     */
    fun evaluate(i: Item, old: TitleWatch, info: ReleaseInfo, link: ReleaseLink, now: Long, zone: ZoneId): Pair<TitleWatch, List<PendingRelease>> {
        val sameLink = link.same(old.link) || (old.link == null && old.info != null)
        val prev = old.info.takeIf { sameLink }
        val events = mutableListOf<PendingRelease>()
        val name = shortTitle(i.title)
        // B25 closeout F03: a cancelled answer never announces anything (its counts can't be trusted).
        if (prev != null && !info.cancelled) {
            if (i.type == MediaType.GAME) {
                if (info.released == true && prev.released != true)
                    events += PendingRelease("${link.provider}:${link.id}:out", i.id, "$name is out 🎮", now)
            } else {
                val o = info.out; val p = prev.out
                if (o != null && p != null && o > p) {
                    val d = done(i, info)
                    val fresh = o - maxOf(d ?: p, p)
                    if (fresh > 0) {
                        val what = info.latest ?: (if (i.type == MediaType.MANGA) "Chapter $o" else "Episode $o")
                        val rep = if (info.certainty == Certainty.REPORTED) " (reported)" else ""
                        val text = if (fresh == 1) "$name: $what is out$rep" else "$name: $fresh new, up to $what$rep"
                        events += PendingRelease("${link.provider}:${link.id}:${unitWord(i.type)}:$o", i.id, text, now)
                    }
                }
            }
        }
        val moved = movedNote(prev, info, zone) ?: old.moved.takeIf { prev != null && (info.next ?: info.date)?.dateKey == (prev.next ?: prev.date)?.dateKey }
        // B25 closeout F03: an answer without a count (incomplete) keeps the count from the last good answer.
        val kept = if (prev != null && info.out == null && i.type != MediaType.GAME) info.copy(out = prev.out, latest = info.latest ?: prev.latest, perSeason = info.perSeason ?: prev.perSeason) else info
        val w = old.copy(link = link, info = kept, okAt = now, triedAt = now, problem = null, moved = moved)
        return w to events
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
        val byId = items.associateBy { it.id }
        val titles = f.titles.filterKeys { k -> k.toLongOrNull()?.let { it in byId } == true }
        val pending = f.pending.filter { p -> byId[p.itemId]?.let { following(f, it) } == true }
        return f.copy(titles = titles, pending = pending)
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
            i != null && following(f, i) && f.watch(i.id).snoozeUntil <= now && p.id !in f.notified
        }
        if (ready.isEmpty()) return null
        val perItem = ready.groupBy { it.itemId }
        val order = perItem.keys.sortedBy { k -> perItem[k]!!.minOf { it.at } }
        return DigestPlan(order.map { k -> perItem[k]!!.maxBy { it.at }.text }, order, ready.map { it.id })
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
        items.filter { following(f, it) }.sortedBy { f.watch(it.id).triedAt }.take(MAX_PER_RUN)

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
    fun statusLine(i: Item, w: TitleWatch, f: ReleaseFile, link: ReleaseLink?, now: Long, zone: ZoneId): String {
        if (!supported(i.type)) return "Release alerts aren't available for books."
        if (!eligible(i)) return if (i.type == MediaType.GAME) "Only for games on your Someday or Up next list." else "Only for titles you're watching, reading or caught up with."
        if (!switchedOn(w)) return "Off for this title."
        if (link == null) return "Not linked yet: tap Find release info."
        val parts = mutableListOf<String>()
        if (!f.enabled) parts += "New releases are off (Settings › Notifications)"
        if (w.snoozeUntil > now) parts += "Snoozed until " + dayFmt.format(Instant.ofEpochMilli(w.snoozeUntil).atZone(zone).toLocalDate())
        val info = w.info
        val problem = w.problem?.let { p -> runCatching { ReleaseProblem.valueOf(p) }.getOrNull() }
        if (problem != null && (w.okAt == 0L || problem == ReleaseProblem.KEY || problem == ReleaseProblem.NOT_FOUND)) parts += problem.text
        else if (w.okAt > 0 && now - w.okAt > STALE_MS) parts += "Couldn't check since " + dayFmt.format(Instant.ofEpochMilli(w.okAt).atZone(zone).toLocalDate())
        if (info != null) parts += infoText(i, info, zone)
        else if (problem == null) parts += "Not checked yet."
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

    fun group(i: Item, w: TitleWatch, link: ReleaseLink?): Group {
        val info = w.info
        val problem = w.problem != null && (w.okAt == 0L || w.problem == ReleaseProblem.KEY.name || w.problem == ReleaseProblem.NOT_FOUND.name)
        if (link == null || info == null || problem) return Group.CANT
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
