package com.hobbies.tracker.importx

import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.Runs

/**
 * P7-08 (D351, refined by D720): imported titles are DORMANT HISTORY. Pure rules, used by every reader that pays or counts.
 *
 * A title is imported when it carries [Item.importId] (and [Item.importBase], what it was like at the import). The marker
 * lives on the title itself, so it travels with it through Room, backups, the online row, the web and Claude.
 *
 * - **Dormant** ([dormant]): an imported title with no **waking log** (a log after the import that adds minutes or
 *   progress) that is not the current pick and not finished in this app after the import, and every imported title that is still its imported finish (status Finished with the imported finish date,
 *   D720: an imported finish never wakes; "read again" starts a new run of its own). Derived from the title and the logs
 *   alone, so it is the same after a restore, a sync or "use online" (R1). A dormant title is left out of every reward and
 *   count ([rewardView]). Its logs still count as logged time, like the logs of any title (an import writes no logs, so
 *   that is only time logged after the import: new activity, never the imported history).
 * - **Woken**: only progress above the import pays. XP and stat points: [Rpg.legacyMinutes] leaves out [importedMinutes]
 *   (the imported progress at the title's minutes per unit NOW, so a later length change can't pay the imported part).
 *   Boss: the run-1 drops the imported progress reaches, and the run-1 kill of an imported finish, are claimed without pay
 *   ([frozenIds], in every reward round before anything is worked out). Cards, companions and media cards already take a
 *   baseline at first sight; encounters treat it like any title first seen part-way.
 * - A title whose marker can't be read (damaged online, say) is dormant for good: it never pays (fail closed).
 */
object Imports {
    const val VERSION = "v1"
    private val EXT = Regex("[A-Za-z0-9:._-]{1,64}")
    private val FP = Regex("[0-9a-f]{16}")
    const val MAX_UNITS = 1_000_000

    /** What an imported title was like at its import. [hm] = minutes played (games), [fin] = imported as finished. */
    data class Base(
        val t: Long,
        val src: ImportSource,
        val ext: String,
        val ch: Int = 0,
        val pct: Int = 0,
        val hm: Int = 0,
        val s: Int = 1,
        val ep: Int = 0,
        val fin: Boolean = false,
        val fp: String,
    )

    /** The one spelling of [b] (fixed key order; parsed back by [parse] exactly). */
    fun encode(b: Base): String {
        require(b.t > 0 && EXT.matches(b.ext) && FP.matches(b.fp)) { "bad import base" }
        require(listOf(b.ch, b.pct, b.hm, b.s, b.ep).all { it in 0..MAX_UNITS } && b.pct <= 100) { "bad import units" }
        return "$VERSION;t=${b.t};src=${b.src.name};ext=${b.ext};ch=${b.ch};pct=${b.pct};hm=${b.hm};s=${b.s};ep=${b.ep};fin=${if (b.fin) 1 else 0};fp=${b.fp}"
    }

    private val KEYS = listOf("t", "src", "ext", "ch", "pct", "hm", "s", "ep", "fin", "fp")

    /** Strict: exactly [encode]'s spelling (version, keys in order, digits without a leading zero, ranges); else null. */
    fun parse(text: String?): Base? {
        if (text == null || text.length > 400) return null
        val parts = text.split(';')
        if (parts.size != KEYS.size + 1 || parts[0] != VERSION) return null
        val v = HashMap<String, String>()
        for ((k, p) in KEYS.zip(parts.drop(1))) {
            val eq = p.indexOf('=')
            if (eq <= 0 || p.substring(0, eq) != k) return null
            v[k] = p.substring(eq + 1)
        }
        fun num(k: String, max: Long): Long? = v[k]?.takeIf { it.isNotEmpty() && it.length <= 19 && it.all(Char::isDigit) && (it == "0" || it[0] != '0') }
            ?.toLongOrNull()?.takeIf { it in 0..max }
        val t = num("t", Long.MAX_VALUE)?.takeIf { it > 0 } ?: return null
        val src = ImportSource.entries.firstOrNull { it.name == v["src"] } ?: return null
        val ext = v["ext"]?.takeIf { EXT.matches(it) } ?: return null
        val ch = num("ch", MAX_UNITS.toLong()) ?: return null
        val pct = num("pct", 100) ?: return null
        val hm = num("hm", MAX_UNITS.toLong()) ?: return null
        val s = num("s", MAX_UNITS.toLong()) ?: return null
        val ep = num("ep", MAX_UNITS.toLong()) ?: return null
        val fin = when (v["fin"]) { "0" -> false; "1" -> true; else -> return null }
        val fp = v["fp"]?.takeIf { FP.matches(it) } ?: return null
        return Base(t, src, ext, ch.toInt(), pct.toInt(), hm.toInt(), s.toInt(), ep.toInt(), fin, fp)
    }

    /**
     * Whether [i] came from a history import: it carries a marker, or (fail closed) an online row gave it a marker this
     * phone couldn't read as text, kept in [Item.extra].
     */
    fun isImported(i: Item) = i.importId != null || i.importBase != null ||
        (i.extra != null && (i.extra.contains("\"importId\"") || i.extra.contains("\"importBase\"")))

    /** The base of an imported title whose marker is whole and valid; null for every other title (and a damaged marker). */
    fun baseOf(i: Item): Base? = if (i.importId != null && Ids.isNewKindId(i.importId) && i.importId.startsWith("imp_")) parse(i.importBase) else null

    /**
     * Whether the marker of [i] is acceptable in a backup or a write: none at all, or both parts valid (P7-08). Online rows
     * are never refused for it (a damaged marker just keeps the title dormant).
     */
    fun markerOk(i: Item): Boolean = (i.importId == null && i.importBase == null) || baseOf(i) != null

    /** D720: still the imported finish (Finished, with no finish date or the imported one; a re-finish is later than the import). */
    fun importedFinish(i: Item): Boolean {
        if (!isImported(i)) return false
        val b = baseOf(i) ?: return true
        return b.fin && i.status == Status.FINISHED && (i.finishedAt == null || i.finishedAt <= b.t)
    }

    /** A log that wakes an imported title: made after the import and adding minutes or progress. */
    fun waking(l: LogEntry, b: Base): Boolean = l.at > b.t && (l.minutes > 0 || l.units > 0.0)

    /** See the object's doc. [logs] = this title's logs (others are ignored). */
    fun dormant(i: Item, logs: List<LogEntry>): Boolean {
        if (!isImported(i)) return false
        val b = baseOf(i) ?: return true
        if (importedFinish(i)) return true
        // Review fix (F3/L3): the owner putting it back in play wakes it too: made the current pick (goals, quests and the
        // boss need it) or finished in this app after the import. Both pay nothing by themselves: the imported minutes stay
        // out and the imported drops are claimed without pay in the same round; only the kill of a finish made here pays.
        // Round 2 N1: never for an imported finish reopened by hand (that would count it as a finish made here); it wakes
        // only with new logged progress, or through a replay.
        if (!b.fin && (i.status == Status.ACTIVE || i.status == Status.FINISHED)) return false
        return logs.none { it.itemId == i.id && waking(it, b) }
    }

    /** The titles of [items] that take part in rewards and counts (every title except the dormant imported ones). */
    fun awake(items: List<Item>, logs: List<LogEntry>): List<Item> {
        if (items.none(::isImported)) return items
        val byItem = logs.groupBy { it.itemId }
        return items.filter { !dormant(it, byItem[it.id].orEmpty()) }
    }

    /** [snap] as every reward and count reads it: dormant imported titles left out (their logs stay: new logged time). */
    fun rewardView(snap: Snapshot): Snapshot {
        val a = awake(snap.items, snap.logs)
        return if (a.size == snap.items.size) snap else snap.copy(items = a)
    }

    /**
     * The title as it was imported (its own metadata now, its imported progress and status). An audiobook's time left is
     * not in the base: today's is used, which can only make the imported part look bigger (fewer drops pay, never more).
     */
    fun atImport(i: Item, b: Base): Item = i.copy(
        chapter = b.ch, percent = b.pct, hoursPlayed = b.hm / 60.0, season = b.s, episode = b.ep,
        status = if (b.fin) Status.FINISHED else Status.ON_HOLD,
    )

    /** Minutes of progress the import brought, at the title's minutes per unit now; 0 for every other title. */
    fun importedMinutes(i: Item): Double {
        val b = baseOf(i) ?: return if (isImported(i)) Double.MAX_VALUE else 0.0
        return Rpg.doneMinutes(atImport(i, b))
    }

    /**
     * The boss rewards an imported title's imported part reached (run 1): its drops, and the kill of an imported finish.
     * Claimed without pay in every reward round ([com.hobbies.tracker.rpg.RewardRound.prepare]); never more than run 1.
     */
    fun frozenIds(i: Item): Set<String> {
        val b = baseOf(i) ?: return emptySet()
        val at = atImport(i, b)
        val reached = if (b.fin) 9 else Rpg.boss(at).drops.coerceIn(0, 9)
        val out = LinkedHashSet<String>()
        for (n in 1..reached) out += Runs.dropId(i.id, 1, n)
        if (b.fin) out += Runs.killId(i.id, 1)
        return out
    }

    /** [frozenIds] of every imported title in [items]. */
    fun frozenIds(items: List<Item>): Set<String> = items.filter(::isImported).flatMapTo(LinkedHashSet()) { frozenIds(it) }

    /**
     * The fingerprint of the fields the owner can edit (title, type, moment, status, shelf, rating, note, quote, tags,
     * favourite, progress, dates); an Undo removes only titles whose fingerprint still equals the one saved at the import.
     */
    fun editFp(i: Item): String {
        val s = listOf(i.title, i.type.name, i.moment.name, i.status.name, i.shelf, i.rating, i.note, i.quote, i.tags, i.favorite,
            i.chapter, i.totalChapters, i.minutesLeft, i.totalMinutes, i.hoursPlayed, i.percent, i.season, i.episode, i.seasonEpisodes,
            i.episodeMinutes, i.addedAt, i.startedAt, i.finishedAt, i.creator, i.year).joinToString("\u001f") { it?.toString() ?: "\u0000" }
        return Portable.sha256(s.toByteArray()).take(16)
    }

    /** Untouched since its import: dormant and its owner-editable fields unchanged (an Undo may remove it). */
    fun untouched(i: Item, logs: List<LogEntry>): Boolean {
        val b = baseOf(i) ?: return false
        return dormant(i, logs) && logs.none { it.itemId == i.id } && editFp(i) == b.fp
    }

    /** One past import, for Settings › Import history (newest first). [untouched] = titles an Undo would remove now. */
    data class Summary(val importId: String, val at: Long, val sources: List<ImportSource>, val titles: Int, val untouched: Int)

    fun summaries(items: List<Item>, logs: List<LogEntry>): List<Summary> {
        val byItem = logs.groupBy { it.itemId }
        return items.filter { it.importId != null }.groupBy { it.importId!! }.mapNotNull { (id, l) ->
            val bases = l.mapNotNull(::baseOf)
            if (bases.isEmpty()) return@mapNotNull null
            Summary(id, bases.minOf { it.t }, bases.map { it.src }.distinct().sortedBy { it.ordinal }, l.size, l.count { untouched(it, byItem[it.id].orEmpty()) })
        }.sortedByDescending { it.at }
    }
}
