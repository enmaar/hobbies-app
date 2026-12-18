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
    /** The marker spelling written now. v2 (ChatGPT F03) adds an audiobook's time left and length at the import. */
    const val VERSION = "v2"
    private const val V1 = "v1"
    private val EXT = Regex("[A-Za-z0-9:._-]{1,64}")
    private val FP = Regex("[0-9a-f]{16}")
    const val MAX_UNITS = 1_000_000

    /**
     * What an imported title was like at its import. [hm] = minutes played (games), [fin] = imported as finished.
     * [ml]/[tm] (v2): its time left and length in minutes at the import (null = not set then); [v1] = a marker written by
     * a test build before v2, which recorded neither (see [atImport]).
     */
    data class Base(
        val t: Long,
        val src: ImportSource,
        val ext: String,
        val ch: Int = 0,
        val pct: Int = 0,
        val hm: Int = 0,
        val s: Int = 1,
        val ep: Int = 0,
        val ml: Int? = null,
        val tm: Int? = null,
        val fin: Boolean = false,
        val fp: String,
        val v1: Boolean = false,
    )

    /** The one spelling of [b] (fixed key order; parsed back by [parse] exactly). */
    fun encode(b: Base): String {
        require(b.t > 0 && EXT.matches(b.ext) && FP.matches(b.fp) && !b.v1) { "bad import base" }
        require(listOfNotNull(b.ch, b.pct, b.hm, b.s, b.ep, b.ml, b.tm).all { it in 0..MAX_UNITS } && b.pct <= 100) { "bad import units" }
        return "$VERSION;t=${b.t};src=${b.src.name};ext=${b.ext};ch=${b.ch};pct=${b.pct};hm=${b.hm};s=${b.s};ep=${b.ep};" +
            "ml=${b.ml ?: ""};tm=${b.tm ?: ""};fin=${if (b.fin) 1 else 0};fp=${b.fp}"
    }

    private val KEYS_V1 = listOf("t", "src", "ext", "ch", "pct", "hm", "s", "ep", "fin", "fp")
    private val KEYS = listOf("t", "src", "ext", "ch", "pct", "hm", "s", "ep", "ml", "tm", "fin", "fp")

    /**
     * Strict: exactly [encode]'s spelling (version, keys in order, digits without a leading zero, ranges; [Base.ml] and
     * [Base.tm] may be empty = not set), or the older v1 spelling of test builds; else null.
     */
    fun parse(text: String?): Base? {
        if (text == null || text.length > 400) return null
        val parts = text.split(';')
        val v1 = parts.firstOrNull() == V1
        val keys = if (v1) KEYS_V1 else KEYS
        if (parts.size != keys.size + 1 || (parts[0] != VERSION && !v1)) return null
        val v = HashMap<String, String>()
        for ((k, p) in keys.zip(parts.drop(1))) {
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
        fun opt(k: String): Pair<Boolean, Int?> = when {
            v1 -> true to null
            v[k] == "" -> true to null
            else -> num(k, MAX_UNITS.toLong()).let { (it != null) to it?.toInt() }
        }
        val (mlOk, ml) = opt("ml"); val (tmOk, tm) = opt("tm")
        if (!mlOk || !tmOk) return null
        val fin = when (v["fin"]) { "0" -> false; "1" -> true; else -> return null }
        val fp = v["fp"]?.takeIf { FP.matches(it) } ?: return null
        return Base(t, src, ext, ch.toInt(), pct.toInt(), hm.toInt(), s.toInt(), ep.toInt(), ml, tm, fin, fp, v1)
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
     * The title as it was imported: its own metadata and length now, its imported progress and status. Used for the XP
     * part ([importedMinutes]: always at today's length, so a length change never pays the imported part) and, except
     * for an audiobook's time left, for the boss ([frozenIds]).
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
     *
     * ChatGPT F03 (round 2): an audiobook's progress is its time left against its length, which today's values can't
     * tell apart from listening done since the import. So its imported part is the larger of two views, both at most
     * what it has reached now: (1) the time left and length at the import ([Base.ml]/[Base.tm], v2), and (2) today's
     * progress minus the minutes logged on it since the import ([logs] = its logs; none given = nothing logged, fail
     * closed). Only logged listening pays new drops; a length change or a first position entered later never pays the
     * imported part.
     */
    fun frozenIds(i: Item, logs: List<LogEntry> = emptyList()): Set<String> {
        val b = baseOf(i) ?: return emptySet()
        val at = atImport(i, b)
        // An audiobook's time left is judged only by [audiobookImported] (today's would include new listening).
        val plain = if (i.type == com.hobbies.tracker.data.MediaType.AUDIOBOOK) at.copy(minutesLeft = null) else at
        val reached = if (b.fin) 9 else maxOf(Rpg.boss(plain).drops, audiobookImported(i, b, logs)).coerceIn(0, 9)
        val out = LinkedHashSet<String>()
        for (n in 1..reached) out += Runs.dropId(i.id, 1, n)
        if (b.fin) out += Runs.killId(i.id, 1)
        return out
    }

    /** The run-1 drops an imported audiobook's imported part reached by its time left (see [frozenIds]); 0 otherwise. */
    private fun audiobookImported(i: Item, b: Base, logs: List<LogEntry>): Int {
        if (i.type != com.hobbies.tracker.data.MediaType.AUDIOBOOK) return 0
        val atBase = if (b.v1) 0 else if (b.ml != null && (b.tm ?: 0) > 0)
            Rpg.boss(i.copy(chapter = b.ch, minutesLeft = b.ml, totalMinutes = b.tm, status = Status.ON_HOLD)).drops else 0
        val left = i.minutesLeft; val total = i.totalMinutes ?: 0
        val now = if (left == null || total <= 0) 0 else {
            val logged = logs.filter { it.itemId == i.id && it.at > b.t && it.minutes > 0 }.sumOf { it.minutes.toLong() }
            val beforeImport = (total.toLong() - left.toLong() - logged).coerceIn(0L, total.toLong())
            Rpg.boss(i.copy(chapter = b.ch, minutesLeft = (total - beforeImport).toInt(), status = Status.ON_HOLD)).drops
        }
        // v1 (test builds): today's time left, as before (fewer drops pay, never more).
        val v1 = if (b.v1) Rpg.boss(i.copy(chapter = b.ch, status = Status.ON_HOLD)).drops else 0
        return maxOf(atBase, now, v1)
    }

    /**
     * What a reward round claims without pay before anything else ([com.hobbies.tracker.rpg.RewardRound.prepare]), over
     * the WHOLE library [all] with all [logs]: [frozenIds] of every awake imported title, and (round-2 review) the drops of
     * every dormant imported audiobook too, so a time left entered while it is dormant is claimed at once, before any
     * log could be subtracted from it. Claims never shrink, so a later log can't reopen them.
     */
    fun preclaimIds(all: List<Item>, logs: List<LogEntry>): Set<String> {
        val byItem = logs.groupBy { it.itemId }
        return all.filter(::isImported).flatMapTo(LinkedHashSet()) { i ->
            val l = byItem[i.id].orEmpty()
            when {
                !dormant(i, l) -> frozenIds(i, l)
                i.type == com.hobbies.tracker.data.MediaType.AUDIOBOOK && !importedFinish(i) -> frozenIds(i, l).filter { it.startsWith("drop:") }
                else -> emptyList()
            }
        }
    }

    /** [frozenIds] of every imported title in [items] ([logs]: their logs, see [frozenIds]). */
    fun frozenIds(items: List<Item>, logs: List<LogEntry> = emptyList()): Set<String> {
        val byItem = logs.groupBy { it.itemId }
        return items.filter(::isImported).flatMapTo(LinkedHashSet()) { frozenIds(it, byItem[it.id].orEmpty()) }
    }

    /**
     * ChatGPT F05: claimed next to an imported kill that the reward round claimed without pay (`unpaid:kill:<item>`), so
     * it is never counted as a kill in this app, also after the title is deleted (claims are never taken away).
     */
    const val UNPAID = "unpaid:"

    /**
     * The fingerprint of everything about the title except what the app itself keeps up to date ([EDIT_FP_SKIPPED]);
     * an Undo removes only titles whose fingerprint still equals the one saved at the import. ChatGPT F01: every field
     * the owner (or a lookup or a picture pack the owner asked for) can change counts: progress, length, links, pictures,
     * info, notes. A field added to [Item] later counts automatically (unit test: every field is fingerprinted or skipped
     * on purpose); a title changed in any of them stays after an Undo (it is the owner's now).
     */
    fun editFp(i: Item): String {
        val o = FP_JSON.encodeToJsonElement(Item.serializer(), i).let { it as kotlinx.serialization.json.JsonObject }
        // Review N2: only the fields the title has (not at their default), sorted: a field added to Item later changes no
        // fingerprint of an earlier import until it is actually set.
        // addedAt is always in it (round-2 review L4: its default is the clock, so it could be left out as "default").
        val s = "addedAt=${i.addedAt}\u001f" + o.keys.filter { it !in EDIT_FP_SKIPPED && it != "addedAt" }.sorted().joinToString("\u001f") { k -> "$k=${o[k]}" }
        return Portable.sha256(s.toByteArray()).take(16)
    }

    /**
     * Not in [editFp]: the title's own number, its place in a queue (renumbered when other titles move), when it was last
     * used (set by logs, which an Undo checks on its own) and the marker itself.
     */
    val EDIT_FP_SKIPPED = setOf("id", "queueOrder", "lastActivityAt", "importId", "importBase")
    private val FP_JSON = kotlinx.serialization.json.Json { encodeDefaults = false; explicitNulls = false }

    /**
     * ChatGPT F02: the marker is set once at the import and never taken away. A title read from online ([next]) that has
     * lost it (or carries another one) while this phone's version ([cur]) has it keeps this phone's marker, so a row
     * written without it (an older client, a full replace) can never turn imported history into rewards here. The kept
     * marker goes back online with the next change. A marker only online (a title made here, marked elsewhere) is taken:
     * that only ever makes a title dormant (fail closed).
     */
    fun keepMarker(cur: Item?, next: Item): Item {
        if (cur == null || !isImported(cur)) return next
        // This phone only knows it from an odd online marker (kept in extra): keep that, fail closed.
        if (cur.importId == null && cur.importBase == null) {
            if (isImported(next)) return next
            val merged = next.copy(extra = withMarkerOf(cur.extra, next.extra))
            // Round-2 review L3: a mark only found nested can't be merged by key: keep this phone's extra whole (fail closed).
            return if (isImported(merged)) merged else next.copy(extra = cur.extra)
        }
        if (next.importId == cur.importId && next.importBase == cur.importBase) return next
        return next.copy(importId = cur.importId, importBase = cur.importBase, extra = withoutMarker(next.extra))
    }

    /** [next]'s unknown fields plus the odd marker keys of [mine] (review N4: other online fields are kept). */
    private fun withMarkerOf(mine: String?, next: String?): String? {
        fun obj(t: String?) = t?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as kotlinx.serialization.json.JsonObject }.getOrNull() }
        val m = obj(mine) ?: return mine
        val n = if (next == null) kotlinx.serialization.json.JsonObject(emptyMap()) else obj(next) ?: return mine
        return kotlinx.serialization.json.JsonObject(n + m.filterKeys { it == "importId" || it == "importBase" }).toString()
    }

    /** [extra] without an odd online marker (the title's own marker replaces it). */
    private fun withoutMarker(extra: String?): String? {
        if (extra == null || (!extra.contains("\"importId\"") && !extra.contains("\"importBase\""))) return extra
        val o = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(extra) as kotlinx.serialization.json.JsonObject }.getOrNull() ?: return extra
        val left = kotlinx.serialization.json.JsonObject(o - "importId" - "importBase")
        return if (left.isEmpty()) null else left.toString()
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
