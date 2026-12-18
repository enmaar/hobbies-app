package com.hobbies.tracker.importx

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.text.Normalizer

/** How a readable row relates to the save (D350/§3.3). Skipped rows are kept apart in [ImportPlan.skipped]. */
enum class RowKind(val label: String) { NEW("New"), MATCH("Already there"), CONFLICT("Needs a choice") }

/**
 * Where a row would land (D350): imports never become a current pick and never join Up next. Finished → Finished;
 * in progress / paused → Paused; planned → Someday; dropped → Abandoned. Every one of these is a non-actionable place, so a
 * switched-off moment (Kobo) needs nothing extra (D102: new e-books go to Someday while it is off).
 */
data class Mapped(val type: MediaType, val moment: Moment, val status: Status, val shelf: String?)

data class PlanRow(
    val row: ImportRow,
    val kind: RowKind,
    /** The titles of the save it matches (MATCH: exactly one; CONFLICT: zero or more, see [why]). */
    val matches: List<Long>,
    val mapped: Mapped,
    /** Ticked rows are the ones a later confirmed import would write (D350: Steam under 60 minutes unticked). */
    val ticked: Boolean,
    val why: String? = null,
)

/**
 * P7-08 (§3.3, D350–D353): the import PREVIEW. Reads the save (titles and logs) and the read rows, and says for each row
 * what a confirmed import would do. It writes nothing anywhere: the save, the hero and every other file stay exactly as
 * they were (the write step is a later save-chain batch, D485). A MATCH never changes the existing title (R1: newer local
 * data wins; no "fill empty fields"). The [planHash] freezes the plan together with a [fingerprint] of the titles and logs
 * it was made from, so a later write can refuse a stale plan.
 */
data class ImportPlan(
    val sources: List<ImportSource>,
    val rows: List<PlanRow>,
    /** Rows that can't be used, with their file's source and why (never written). */
    val skipped: List<Pair<ImportSource, Skip>>,
    val duplicates: Int,
    val fingerprint: String,
    val planHash: String,
) {
    fun count(k: RowKind) = rows.count { it.kind == k }
    val ticked: Int get() = rows.count { it.ticked && it.kind == RowKind.NEW }
    /** Totals per (status place, type) of the rows that would be added. */
    val totals: Map<String, Int> get() = rows.filter { it.kind == RowKind.NEW && it.ticked }
        .groupingBy { placeLabel(it.mapped) + " · " + it.mapped.type.label }.eachCount().toSortedMap()

    companion object {
        /** D350 small pick: Steam games with less than this much playtime are unticked by default. */
        const val STEAM_TICK_MINUTES = 60

        private val canon = Json { encodeDefaults = true; explicitNulls = true }

        fun placeLabel(m: Mapped) = when {
            m.status == Status.FINISHED -> "Finished"
            m.shelf == Shelf.SOMEDAY -> "Someday"
            m.shelf == Shelf.ABANDONED -> "Abandoned"
            else -> "Paused"
        }

        fun defaultMoment(t: MediaType): Moment = when (t) {
            MediaType.AUDIOBOOK -> Moment.CAR
            MediaType.MANGA -> Moment.QUICK
            MediaType.EBOOK -> Moment.KOBO
            MediaType.GAME -> Moment.DECK
            MediaType.ANIME, MediaType.SERIES -> Moment.BEDTIME
        }

        fun map(r: ImportRow): Mapped {
            r.portable?.let { p ->
                // The app's own file keeps its exact place, except it never comes back as a current pick or Up next.
                val (st, sh) = when (p.status) {
                    Status.ACTIVE -> Status.ON_HOLD to null
                    Status.UP_NEXT -> Status.ON_HOLD to Shelf.SOMEDAY
                    else -> p.status to p.shelf?.takeUnless { Shelf.isArchived(it) }
                }
                return Mapped(p.type, p.moment, st, sh)
            }
            val (st, sh) = when (r.status) {
                RowStatus.FINISHED -> Status.FINISHED to null
                RowStatus.IN_PROGRESS, RowStatus.PAUSED -> Status.ON_HOLD to null
                RowStatus.PLANNED -> Status.ON_HOLD to Shelf.SOMEDAY
                RowStatus.DROPPED -> Status.ON_HOLD to Shelf.ABANDONED
            }
            return Mapped(r.type, defaultMoment(r.type), st, sh)
        }

        private val articles = Regex("^(the|a|an) ")
        private val invisible = Regex("[\uFE0E\uFE0F\u200D]")

        /**
         * §3.3: NFKC, lower case, punctuation removed, spaces folded, a leading English article dropped.
         * D560 (review B-F5): a title of only emoji or punctuation would fold to "" and match every other such title; it
         * keys on its own NFKC text instead, marked with "~" (never produced by the folded form, which has only letters,
         * digits and spaces), so only the same symbols match. Invisible emoji marks (text/emoji variation selectors and
         * the zero-width joiner) are dropped first, so "⭐" and "⭐️" still match (review).
         */
        fun norm(s: String?): String {
            if (s == null) return ""
            val n = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()
            val sb = StringBuilder(n.length)
            for (ch in n) sb.append(if (ch.isLetterOrDigit()) ch else ' ')
            val folded = sb.toString().trim().replace(Regex("\\s+"), " ").replace(articles, "")
            if (folded.isNotEmpty()) return folded
            val raw = n.replace(invisible, "").trim().replace(Regex("\\s+"), " ")
            return if (raw.isEmpty()) "" else "~$raw"
        }

        /** D487: e-book and audiobook are one family for matching (the same book); every other type matches only itself. */
        fun family(t: MediaType) = if (t == MediaType.EBOOK || t == MediaType.AUDIOBOOK) "book" else t.name

        /** A fingerprint of the save's titles and logs only (not the hero: a reward round doesn't make a plan stale, M5). */
        fun fingerprint(items: List<Item>, logs: List<LogEntry>): String {
            val a = canon.encodeToString(ListSerializer(Item.serializer()), items.sortedBy { it.id })
            val b = canon.encodeToString(ListSerializer(LogEntry.serializer()), logs.sortedBy { it.id })
            return Portable.sha256((a + "\u0000" + b).toByteArray())
        }

        fun build(parsed: Parsed, items: List<Item>, logs: List<LogEntry>): ImportPlan = build(listOf(parsed), items, logs)

        /**
         * One preview over one or more read files (Goodreads + MyAnimeList together, so a light novel listed in both is
         * caught). A row is numbered within its own file.
         */
        fun build(files: List<Parsed>, items: List<Item>, logs: List<LogEntry>): ImportPlan {
            val all = files.flatMap { it.rows }
            val byLink = items.filter { it.linkSource == "steam" && !it.linkId.isNullOrBlank() }.groupBy { it.linkId!! }
            val byKey = items.groupBy { family(it.type) + "|" + norm(it.title) }
            val byId = items.associateBy { it.id }
            // P7-08 (§3.3 match order 1): a title an earlier import brought from the same source entry.
            val byImport = items.mapNotNull { i -> Imports.baseOf(i)?.let { b -> (b.src.name + "|" + b.ext) to i } }.groupBy({ it.first }, { it.second })
            fun creatorOk(a: String?, b: String?) = a.isNullOrBlank() || b.isNullOrBlank() || norm(a) == norm(b)
            fun prior(r: ImportRow): List<Item>? = byImport[r.source.name + "|" + ImportCommit.ext(r.externalId)]
                ?.filter { r.source != ImportSource.PORTABLE || (family(it.type) == family(r.type) && norm(it.title) == norm(r.title)) }
                ?.takeIf { it.isNotEmpty() }

            val first = all.map { r ->
                val m = map(r)
                val hits: List<Item> = when {
                    // (1) the app's own file: the same title number with the same title and type (same-save reimport).
                    r.portable != null && byId[r.portable.id]?.let { it.title == r.portable.title && it.type == r.portable.type } == true -> listOf(byId.getValue(r.portable.id))
                    // (1b) the same source entry imported before (any title of that earlier import).
                    // Review fix F6: a portable file's entry id is the title number of the save it came from, which another
                    // save can reuse, so there the title and type family must match too.
                    prior(r) != null -> prior(r)!!
                    // (2) the same link (Steam app id; file sources make no network lookups).
                    r.source == ImportSource.STEAM && byLink[r.externalId] != null -> byLink.getValue(r.externalId)
                    // (3) the same normalised title in the same type family, and the same creator when both have one.
                    else -> byKey[family(r.type) + "|" + norm(r.title)].orEmpty().filter { creatorOk(it.creator, r.creator) }
                }
                val tick = !(r.source == ImportSource.STEAM && (r.playMinutes ?: 0) < STEAM_TICK_MINUTES)
                when {
                    hits.size == 1 -> PlanRow(r, RowKind.MATCH, hits.map { it.id }, m, false)
                    hits.size > 1 -> PlanRow(r, RowKind.CONFLICT, hits.map { it.id }.sorted(), m, false, "matches ${hits.size} titles you have")
                    else -> PlanRow(r, RowKind.NEW, emptyList(), m, tick)
                }
            }
            // Two new rows that are the same work (listed twice under different ids, or in two services): the owner chooses.
            // Within one service: same title, same type family and creator. Across services: the same title is enough
            // (a light novel is an e-book on Goodreads and manga on MyAnimeList).
            val newRows = first.filter { it.kind == RowKind.NEW }
            val byTitle = newRows.groupBy { norm(it.row.title) }
            val rows = first.map { p ->
                if (p.kind != RowKind.NEW) return@map p
                val others = byTitle[norm(p.row.title)].orEmpty().filter { o -> o !== p }
                val clash = others.filter { o ->
                    if (o.row.source != p.row.source) true
                    // Review B-F3: the app's own file has unique title numbers: two of its titles are never "the same".
                    // (The same file loaded twice still clashes: the same title number twice is a choice.)
                    else if (p.row.source == ImportSource.PORTABLE) p.row.portable?.id == o.row.portable?.id
                    else family(o.row.type) == family(p.row.type) && creatorOk(o.row.creator, p.row.creator)
                }
                when {
                    clash.isEmpty() -> p
                    clash.any { it.row.source != p.row.source } -> p.copy(kind = RowKind.CONFLICT, ticked = false, why = "also in " + clash.map { it.row.source.label }.distinct().filter { it != p.row.source.label }.joinToString(" and "))
                    else -> p.copy(kind = RowKind.CONFLICT, ticked = false, why = "listed ${clash.size + 1} times in this file")
                }
            }
            val fp = fingerprint(items, logs)
            val sources = files.map { it.source }.distinct()
            return ImportPlan(sources, rows, files.flatMap { f -> f.skipped.map { f.source to it } }, files.sumOf { it.duplicates }, fp, planHash(sources, rows, fp))
        }

        /** SHA-256 over what a confirmed import would write (ticked new rows and their mapping) and the save fingerprint. */
        fun planHash(sources: List<ImportSource>, rows: List<PlanRow>, fp: String): String {
            val sb = StringBuilder(sources.joinToString(",") { it.name }).append('\n').append(fp).append('\n')
            rows.filter { it.kind == RowKind.NEW && it.ticked }.forEach { p ->
                val r = p.row
                sb.append(listOf(r.source, r.externalId, r.title, p.mapped.type, p.mapped.moment, p.mapped.status, p.mapped.shelf, r.creator, r.year,
                    r.rating, r.addedOn, r.startedOn, r.finishedOn, r.units, r.totalUnits, r.playMinutes, r.timesDone, r.isbn13, r.pages, r.volumes,
                    r.portable?.let { canon.encodeToString(PortableTitle.serializer(), it) }).joinToString("\u001f")).append('\n')
            }
            return Portable.sha256(sb.toString().toByteArray())
        }
    }
}
