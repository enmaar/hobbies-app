package com.hobbies.tracker.museum

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Runs
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * P6-08p (proof, Hobbies Test only; design P6-08 §3.1, D261): one READ-ONLY history over records that are already saved:
 * finished titles, logs, completion records of replays, won encounters and the reward ledger. Nothing here writes,
 * pays, claims or stores anything: every call is a pure function of its inputs, so the same save always gives the same
 * rows (and the same order). Habit data (prayer, fitness, the private box) is not an input at all (D265, C04/G09).
 */
object HistoryIndex {
    /** What a row is. REAL rows are the owner's own activity; the others are the game's (RPG) events. */
    enum class Kind(val label: String, val real: Boolean) {
        FINISH("Finished", true),
        REPLAY("Replay finished", true),
        ACTIVITY("Activity", true),
        BOSS_WIN("Boss defeated", false),
        CATCH_UP("Caught up", false),
        REWARD("Reward", false),
        SPEND("Spent", false),
        ADJUST("Adjusted", false),
        CORRECTION("Corrected", false),
    }

    /**
     * One row. [sourceId] is the record's own existing id (`item:<id>`, `log:<id>`, `run:<record id>`, `enc:<id>`,
     * `ledger:<seq>`), so a row is stable across rebuilds. [at] null = the time was never recorded (shown as "not
     * recorded", never guessed). [link] = for a correction, the source id of the row it corrects (provenance).
     */
    data class Row(
        val sourceId: String,
        val kind: Kind,
        val at: Long?,
        val title: String,
        val detail: String,
        val moment: Moment? = null,
        val type: MediaType? = null,
        val itemId: Long? = null,
        val rating: Int? = null,
        val link: String? = null,
    ) {
        val real: Boolean get() = kind.real
    }

    /** Keyset cursor: the last row of the previous page. */
    data class Key(val at: Long?, val sourceId: String)

    const val NOT_RECORDED = "not recorded"
    const val BEFORE_RECORDS = "before records"

    /** Every row, newest first; rows without a time come last (in source-id order), labelled "before records". */
    fun build(items: List<Item>, logs: List<LogEntry>, hero: RpgState?): List<Row> {
        val byId = items.associateBy { it.id }
        val out = ArrayList<Row>(items.size + logs.size + 64)
        // Finished titles. Every non-withdrawn completion record is a finish (run 1 = FINISH, run 2+ = REPLAY), also while
        // the title is being replayed (Runs.reset sets it back to ACTIVE without a finish time). The item's own row is
        // only for a finish that has no record yet (an older save, or before the runs were set up).
        val recorded = HashSet<String>()
        hero?.stable?.runs?.values?.forEach { tr ->
            tr.records.filter { !it.withdrawn }.forEach { r ->
                recorded += r.id
                val replay = r.run > 1
                out += Row("run:${r.id}", if (replay) Kind.REPLAY else Kind.FINISH, r.finishedAt, r.title,
                    listOfNotNull(if (replay) "Run ${r.run}" else r.type.label, r.rating?.let { "★".repeat(it) },
                        r.progress.ifBlank { null }, if (r.minutes > 0) "${r.minutes} min" else "time $NOT_RECORDED").joinToString(" · "),
                    r.moment, r.type, r.itemId, r.rating)
            }
        }
        for (i in items) if (i.status == Status.FINISHED && (i.finishedAt == null || Runs.recordId(i.id, i.finishedAt) !in recorded)) {
            out += Row("item:${i.id}", Kind.FINISH, i.finishedAt, i.title,
                listOfNotNull(i.type.label, i.rating?.let { "★".repeat(it) }, if (i.finishedAt == null) "finish time $NOT_RECORDED" else null).joinToString(" · "),
                i.moment, i.type, i.id, i.rating)
        }
        // Real activity: one row per log (a +1, a timer session, a finish log).
        for (l in logs) {
            val title = byId[l.itemId]?.title ?: "A removed title"
            out += Row("log:${l.id}", Kind.ACTIVITY, l.at, title, activityText(l), l.moment, l.type, l.itemId)
        }
        // Encounters that were won: the true finish and a catch-up win are different rows (I04).
        hero?.stable?.encounters?.values?.flatten()?.filter { it.state == Encounters.WON && !it.legacy }?.forEach { e ->
            val title = byId[e.item]?.title ?: "A removed title"
            val kind = if (e.cause == Encounters.CATCH_UP) Kind.CATCH_UP else Kind.BOSS_WIN
            out += Row("enc:${e.id}", kind, e.wonAt.takeIf { it > 0 }, title,
                (if (e.run > 1) "Run ${e.run} · " else "") + "fight ${e.ord}", byId[e.item]?.moment, byId[e.item]?.type, e.item)
        }
        // Rewards from the audit ledger; a correction links to what it takes back (never silent).
        // Row id by the entry's seq (never reused, Ledger.kt), so ids are unique even if a ref came back.
        val seqOfRef = hero?.ledger?.entries?.associate { it.ref to it.seq }.orEmpty()
        hero?.ledger?.entries?.forEach { le ->
            val gold = le.d.gold
            val corr = le.cls == Ledger.CORRECTION || le.link != null
            val kind = when {
                corr -> Kind.CORRECTION
                le.cls == Ledger.SPEND -> Kind.SPEND
                le.cls == Ledger.DRIFT || le.cls == Ledger.COMP -> Kind.ADJUST
                else -> Kind.REWARD
            }
            val detail = buildList {
                add(le.cls.replace('-', ' '))
                if (gold != 0) add((if (gold > 0) "+" else "") + "$gold gold")
                if (le.d.stickers.isNotEmpty()) add("${le.d.stickers.values.sum()} card(s)")
                if (le.d.shards != 0) add("${le.d.shards} shards")
                le.note?.let { add(it) }
            }.joinToString(" · ")
            out += Row("ledger:${le.seq}", kind, le.at, rewardTitle(le.ref, byId), detail,
                link = le.link?.let { l -> seqOfRef[l]?.let { "ledger:$it" } ?: "ref $l (folded or unknown)" })
        }
        return out.sortedWith(ORDER)
    }

    /** A title finished at least once (now FINISHED, or with a kept completion record while it is being replayed). */
    data class Finished(val item: Item, val rating: Int?, val replayed: Boolean)

    /** Every title finished at least once, one entry per title (also while a replay runs). */
    fun finishedTitles(items: List<Item>, hero: RpgState?): List<Finished> {
        val recs = hero?.stable?.runs?.values?.flatMap { it.records }.orEmpty().filter { !it.withdrawn }.groupBy { it.itemId }
        return items.filter { it.status == Status.FINISHED || recs[it.id]?.isNotEmpty() == true }.map { i ->
            val rs = recs[i.id].orEmpty()
            Finished(i, i.rating ?: rs.maxByOrNull { it.finishedAt }?.rating, rs.any { it.run > 1 })
        }
    }

    /** Newest first; unknown times last; ties by source id, so the order never depends on the input order. */
    val ORDER: Comparator<Row> = Comparator { a, b ->
        when {
            a.at == null && b.at == null -> a.sourceId.compareTo(b.sourceId)
            a.at == null -> 1
            b.at == null -> -1
            a.at != b.at -> b.at.compareTo(a.at)
            else -> a.sourceId.compareTo(b.sourceId)
        }
    }

    /** One page after [after] (null = from the top). Stable: the same rows never appear twice or get skipped. */
    fun page(rows: List<Row>, after: Key?, size: Int): List<Row> {
        if (after == null) return rows.take(size)
        val probe = Row(after.sourceId, Kind.ACTIVITY, after.at, "", "")
        // rows are in ORDER: binary search for the first row strictly after the key.
        var lo = 0; var hi = rows.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (ORDER.compare(rows[mid], probe) <= 0) lo = mid + 1 else hi = mid }
        return rows.subList(lo, minOf(rows.size, lo + size)).toList()
    }

    fun keyOf(r: Row) = Key(r.at, r.sourceId)

    /** Filters for the museum lists. [real] null = both. */
    fun filter(rows: List<Row>, kinds: Set<Kind>? = null, real: Boolean? = null, moment: Moment? = null, minRating: Int? = null): List<Row> =
        rows.filter { r ->
            (kinds == null || r.kind in kinds) && (real == null || r.real == real) && (moment == null || r.moment == moment) &&
                (minRating == null || (r.rating ?: 0) >= minRating)
        }

    /** The calendar day of a row in [zone] (shown with the zone), or null for "before records". */
    fun dayOf(r: Row, zone: ZoneId): LocalDate? = r.at?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

    private fun activityText(l: LogEntry): String {
        val u = l.units
        val amount = when (l.type) {
            MediaType.GAME -> "%.1f h".format(u)
            MediaType.EBOOK -> "${u.toInt()} %"
            else -> "${u.toInt()} ${l.type.unit}${if (u.toInt() == 1) "" else "s"}"
        }
        val how = when (l.kind) { "TIMER" -> "timer"; "FINISH" -> "finish"; else -> "+1" }
        return "$how · $amount · ${if (l.minutes > 0) "${l.minutes} min" else "time $NOT_RECORDED"}"
    }

    /** A readable title for a reward ref (`kill:<item>…`, `drop:<item>…`, `level:7`, `chest:…`). */
    private fun rewardTitle(ref: String, byId: Map<Long, Item>): String {
        val parts = ref.split(':')
        val head = parts.firstOrNull().orEmpty()
        val item = parts.getOrNull(1)?.toLongOrNull()?.let { byId[it] }?.title
        return when (head) {
            "kill" -> "Boss reward" + (item?.let { ": $it" } ?: "")
            "drop" -> "Loot" + (item?.let { ": $it" } ?: "")
            "level" -> "Level ${parts.getOrNull(1) ?: ""}".trim()
            "quest", "questall" -> "Quest reward"
            "raid" -> "Raid reward"
            "crit", "lucky", "chest" -> "Surprise"
            "goal" -> "Personal goal"
            "shop" -> "Shop"
            else -> head.replaceFirstChar { it.uppercase() }.ifBlank { "Reward" }
        }
    }
}
