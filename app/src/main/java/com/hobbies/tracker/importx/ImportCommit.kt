package com.hobbies.tracker.importx

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Status
import java.time.LocalDate
import java.time.ZoneId

/**
 * P7-08 (D351, D720–D722): the titles a confirmed import writes. Pure: the plan and the owner's picks in, new titles
 * (number 0: the store gives each its phone number in the one write transaction) out. Every title carries the import's
 * [Item.importId] and its [Imports.Base]; none is a current pick or in Up next (the plan's mapping).
 *
 * Picks (D721): every NEW row that is ticked by default, plus the rows the owner ticked or unticked in the preview; a
 * "Needs a choice" row is written only when the owner ticked "add as new"; "Already there" rows are never written (a
 * match never changes the existing title, R1).
 */
object ImportCommit {
    /** Indices of [plan]'s rows the owner left ticked: the defaults, then [toggled] flips (never a MATCH row). */
    fun picked(plan: ImportPlan, toggled: Set<Int>): Set<Int> = plan.rows.indices.filter { n ->
        val r = plan.rows[n]
        r.kind != RowKind.MATCH && ((r.kind == RowKind.NEW && r.ticked) xor (n in toggled))
    }.toSet()

    private fun ms(d: LocalDate?, zone: ZoneId): Long? = d?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()

    /** A safe `ext` for [Imports.Base]: the source's own id when it is plain, else a short hash of it. */
    fun ext(s: String): String = if (Regex("[A-Za-z0-9:._-]{1,64}").matches(s)) s else "h" + Portable.sha256(s.toByteArray()).take(16)

    /** The titles to write for [picks] of [plan], made at [t] for import [importId]. */
    fun titles(plan: ImportPlan, picks: Set<Int>, importId: String, t: Long, zone: ZoneId = ZoneId.systemDefault()): List<Item> {
        require(importId.startsWith("imp_")) { "not an import id" }
        return picks.sorted().map { n ->
            val p = plan.rows[n]
            require(p.kind != RowKind.MATCH) { "a match is never written" }
            title(p, importId, t, zone)
        }
    }

    fun title(p: PlanRow, importId: String, t: Long, zone: ZoneId): Item {
        val r = p.row
        val m = p.mapped
        fun past(v: Long?) = v?.takeIf { it in 1..t }
        val base: Item = r.portable?.let { pt ->
            Item(
                title = pt.title, type = m.type, moment = m.moment, status = m.status, shelf = m.shelf, creator = pt.creator, year = pt.year,
                addedAt = past(pt.addedAt) ?: t, startedAt = past(pt.startedAt), finishedAt = if (m.status == Status.FINISHED) past(pt.finishedAt) else null,
                rating = pt.rating, note = pt.note, quote = pt.quote, tags = pt.tags, favorite = pt.favorite,
                chapter = pt.chapter, totalChapters = pt.totalChapters, minutesLeft = pt.minutesLeft, totalMinutes = pt.totalMinutes,
                hoursPlayed = pt.hoursPlayed, percent = pt.percent, season = pt.season, episode = pt.episode,
                seasonEpisodes = pt.seasonEpisodes, episodeMinutes = pt.episodeMinutes,
            )
        } ?: run {
            val fin = m.status == Status.FINISHED
            val i0 = Item(
                title = r.title, type = m.type, moment = m.moment, status = m.status, shelf = m.shelf, creator = r.creator, year = r.year,
                rating = r.rating, addedAt = past(ms(r.addedOn, zone)) ?: t, startedAt = past(ms(r.startedOn, zone)),
                finishedAt = if (fin) past(ms(r.finishedOn, zone)) else null,
                // Steam: paired, so later real playtime is reported and logged (which wakes it).
                linkSource = if (r.source == ImportSource.STEAM) "steam" else null, linkId = if (r.source == ImportSource.STEAM) r.externalId else null,
            )
            when (m.type) {
                MediaType.EBOOK -> i0.copy(percent = if (fin) 100 else r.units.coerceIn(0, 100))
                MediaType.AUDIOBOOK -> if (fin) i0.copy(percent = 100) else i0
                MediaType.MANGA -> i0.copy(chapter = r.units.coerceIn(0, Imports.MAX_UNITS), totalChapters = r.totalUnits?.coerceIn(1, Imports.MAX_UNITS))
                MediaType.ANIME, MediaType.SERIES -> i0.copy(episode = r.units.coerceIn(0, Imports.MAX_UNITS), seasonEpisodes = r.totalUnits?.coerceIn(1, Imports.MAX_UNITS)?.toString())
                MediaType.GAME -> i0.copy(hoursPlayed = (r.playMinutes ?: (r.units * 60)).coerceIn(0, Imports.MAX_UNITS) / 60.0)
            }
        }
        // The title's progress is exactly what its base records (in range; games to the whole minute), so the imported part
        // is all of it and nothing of it pays (Imports.importedMinutes).
        val hm = Math.round(base.hoursPlayed.coerceIn(0.0, Imports.MAX_UNITS / 60.0) * 60).toInt().coerceIn(0, Imports.MAX_UNITS)
        val c = base.copy(
            chapter = base.chapter.coerceIn(0, Imports.MAX_UNITS), percent = base.percent.coerceIn(0, 100), hoursPlayed = hm / 60.0,
            season = base.season.coerceIn(0, Imports.MAX_UNITS), episode = base.episode.coerceIn(0, Imports.MAX_UNITS),
            minutesLeft = base.minutesLeft?.coerceIn(0, Imports.MAX_UNITS), totalMinutes = base.totalMinutes?.coerceIn(0, Imports.MAX_UNITS),
        )
        // ChatGPT F03: an audiobook's time left and length at the import are part of its base (its imported progress).
        val b = Imports.Base(t = t, src = r.source, ext = ext(r.externalId), ch = c.chapter, pct = c.percent, hm = hm, s = c.season,
            ep = c.episode, ml = c.minutesLeft, tm = c.totalMinutes, fin = c.status == Status.FINISHED, fp = Imports.editFp(c))
        return c.copy(importId = importId, importBase = Imports.encode(b))
    }
}
