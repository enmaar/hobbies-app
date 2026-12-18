package com.hobbies.tracker.museum

import com.hobbies.tracker.data.DayClock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * P6-08 (design §3.2, D265, D268 A): the journal's share/export, built locally and shown in a preview with per-part
 * switches before anything leaves the phone (the owner's share sheet; nothing is uploaded by the app).
 *
 * - Inputs are only journal rows ([HistoryIndex.Row]); habit data (prayer, fitness, the private box) is never an input,
 *   so it can't appear whatever is switched on (C04/G09).
 * - No ids, no account data: source ids, item ids and ledger refs are never written; only date, time, zone, kind, title
 *   and the shown detail.
 * - Notes and quotes are OFF by default (D268 A); ratings on; real activity and game events each have a switch.
 */
object JournalExport {
    data class Parts(
        val finishes: Boolean = true,
        val activity: Boolean = true,
        val game: Boolean = true,
        val ratings: Boolean = true,
        val notes: Boolean = false,
    )

    enum class Format { TEXT, CSV }

    private val day = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    private val FINISH_KINDS = setOf(HistoryIndex.Kind.FINISH, HistoryIndex.Kind.REPLAY)

    /** The rows a share may hold with [p] switched on. */
    fun pick(rows: List<HistoryIndex.Row>, p: Parts): List<HistoryIndex.Row> = rows.filter { r ->
        when {
            r.kind in FINISH_KINDS -> p.finishes
            r.real -> p.activity
            else -> p.game
        }
    }

    /**
     * The export text. [notes] maps an item id to its note/quote lines, used only when [Parts.notes] is on; stars are
     * stripped from details when [Parts.ratings] is off. Rows are grouped by the app's own game day ([DayClock], the
     * same day the rest of the app shows) and each time is in the zone that applied then (named per row in CSV). Rows
     * without a time are listed last under "Before records".
     */
    fun render(rows: List<HistoryIndex.Row>, p: Parts, clock: DayClock, f: Format, notes: Map<Long, String> = emptyMap()): String {
        val picked = pick(rows, p)
        val sb = StringBuilder()
        fun detail(r: HistoryIndex.Row): String {
            var d = r.detail
            if (!p.ratings) d = d.split(" · ").filterNot { s -> s.isNotEmpty() && s.all { it == '★' } }.joinToString(" · ")
            val n = if (p.notes && r.kind in FINISH_KINDS) r.itemId?.let { notes[it] }?.takeIf { it.isNotBlank() } else null
            return if (n != null) "$d · \"$n\"" else d
        }
        if (f == Format.CSV) {
            sb.append("date,time,zone,kind,real,title,detail\n")
            picked.forEach { r ->
                val z = r.at?.let { Instant.ofEpochMilli(it).atZone(clock.zoneAt(it)) }
                sb.append(listOf(r.at?.let { clock.gameDay(it).toString() } ?: "", z?.format(time) ?: "", z?.zone?.id ?: "", r.kind.label,
                    if (r.real) "real" else "game", r.title, detail(r)).joinToString(",") { csv(it) }).append('\n')
            }
            return sb.toString()
        }
        sb.append("My journal (by day, local times)\n")
        var last: String? = null
        picked.forEach { r ->
            val head = r.at?.let { clock.gameDay(it).format(day) } ?: HistoryIndex.BEFORE_RECORDS.replaceFirstChar { it.uppercase() }
            if (head != last) { sb.append('\n').append(head).append('\n'); last = head }
            val t = r.at?.let { Instant.ofEpochMilli(it).atZone(clock.zoneAt(it)).format(time) } ?: "--:--"
            sb.append("  ").append(t).append("  ").append(if (r.real) "" else "[game] ").append(r.kind.label).append(": ")
                .append(r.title).append(detail(r).takeIf { it.isNotBlank() }?.let { " · $it" } ?: "").append('\n')
        }
        if (picked.isEmpty()) sb.append("\nNothing selected.\n")
        return sb.toString()
    }

    /** Longest text the share sheet gets inline; a longer export is shared as a file (an intent over ~1 MB fails). */
    const val INLINE_MAX = 100_000

    /** CSV field: quoted when needed; a leading formula sign is neutralised so a spreadsheet never runs it. */
    internal fun csv(s: String): String {
        val safe = if (s.isNotEmpty() && s[0] in "=+-@\t\r") "'$s" else s
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}
