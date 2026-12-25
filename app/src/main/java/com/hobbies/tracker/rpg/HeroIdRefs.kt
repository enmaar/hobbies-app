package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.story.StoryState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Phase 6 audit F02 (D713): the highest phone-band title and session numbers that a restored save still points at.
 *
 * A backup does not carry the phone's number floors. A fresh phone that restores one must therefore never hand out a
 * number that some kept record still names, or a new title would inherit a deleted title's media cards, list, companion,
 * fights, story arc or frozen surprise roll. [Ids.claimedFloors] only read the claimed reward ids of a few kinds; this
 * reads every reference the hero and the story keep, claimed or not, revoked or not:
 * - every string anywhere in the hero and story (claimed ids, ledger refs and links, vault ids, entitlement ids, media
 *   drop ids, dry draws, story arcs/entitlements/unlocks), parsed by the id grammar ([refOf]);
 * - title-number fields (`item`, `itemId`, `ev`), session-number fields (`log`) and title-keyed maps ([ITEM_MAPS], keys
 *   `<title>`, `<title>:r<run>`, `<title>:s<ord>`; card milestone baselines also `s:<title>`);
 * - surprise days, found by their place under `surpriseDays` (never by their fields, which a quiet day leaves out):
 *   `seen`, and the log-keyed `items`, `replays`, `rolls`, `times`, `moms`.
 * Reading more than needed only raises a floor (never lowers one): over-reading is safe, missing a reference is not.
 */
object HeroIdRefs {
    private val json = Json { encodeDefaults = false }

    /** Title-number fields of hero records (cards, companions, fights, goals, big moments, media entitlements). */
    private val ITEM_FIELDS = setOf("item", "itemId", "ev")
    /**
     * Hero maps keyed by a title number: media cards (frozen lists, judged baselines, reached steps) and the stable rewards
     * per title (XP, boss tiers, boss runs, title runs, fights, companions). Keys that are not a number are skipped.
     */
    private val ITEM_MAPS = setOf("sets", "base", "reached", "xp", "tiers", "bosses", "runs", "encounters", "companions", "msBase")
    /** Session-number fields (a first win's or combo's paying log, [SurpriseGift.log]). */
    private val LOG_FIELDS = setOf("log")
    /** Surprise-day maps keyed by a session number (`replays` also holds session numbers as values). */
    private val LOG_MAPS = setOf("rolls", "times", "moms", "replays")

    private val ITEM_KINDS = setOf("kill", "drop", "boss", "enc", "stage", "cmp", "cfm", "cml", "evolve")
    /** `finish:<log>` is a story memory's ref (`Memories.events`); story triggers spell a finished title `sent:finish:<title>`. */
    private val LOG_KINDS = setOf("s", "chest", "crit", "lucky", "exp", "finish")
    /** Story trigger kinds whose first part is a title number (`StoryRules` triggers, companion evolutions, D1051 pages). */
    private val STORY_ITEM_KINDS = setOf("finish", "enc", "cfell", "crise", "evolve", "page")
    /**
     * Wrappers around another id: Ledger corrections (`undo:<ref>:<n>`), vault entries (`vault:<reward id>`, also
     * `vault:kills:<kill id>`), ledger issues (`twice:`/`unclaimed:<ref>`) and drop sizes (`size:<drop id>`). Every
     * remainder after them is read again, so the wrapped id still counts once its original record is folded away.
     */
    private val WRAPPERS = setOf("undo", "vault", "twice", "unclaimed", "size")

    /** (items, logs): the highest phone-band numbers [st] and [story] refer to, 0 when none. */
    fun floors(st: RpgState, story: StoryState = StoryState()): Pair<Long, Long> {
        val acc = Acc()
        walk(json.encodeToJsonElement(RpgState.serializer(), st), null, null, acc)
        walk(json.encodeToJsonElement(StoryState.serializer(), story), null, null, acc)
        return acc.items to acc.logs
    }

    private class Acc {
        var items = 0L
        var logs = 0L
        fun item(n: Long?) { if (n != null && n < Ids.PHONE_END) items = maxOf(items, n) }
        fun log(n: Long?) { if (n != null && n < Ids.PHONE_END) logs = maxOf(logs, n) }
    }

    private fun num(e: JsonElement?): Long? = (e as? JsonPrimitive)?.takeIf { !it.isString }?.content?.let { Ids.number(it) }

    /** The leading title number of a title-keyed map key (`950`, `950:r2`, `950:s3`; `s:950` in [CardBook.msBase]). */
    private fun keyItem(k: String): Long? = Ids.number(if (k.startsWith("s:")) k.substring(2) else k.substringBefore(':'))

    /** [key] is the name [e] sits under; [parent] the name its container sits under (a surprise day sits under `surpriseDays`). */
    private fun walk(e: JsonElement, key: String?, parent: String?, acc: Acc) {
        when (e) {
            is JsonObject -> {
                val surpriseDay = parent == "surpriseDays"
                for ((k, v) in e) {
                    // msBase keys are read through [keyItem] below: its `s:<title>` names a title, not a session.
                    if (key != "msBase") refOf(k, acc)
                    when {
                        k in ITEM_FIELDS -> acc.item(num(v))
                        k in LOG_FIELDS -> acc.log(num(v))
                        k in ITEM_MAPS && v is JsonObject -> v.keys.forEach { acc.item(keyItem(it)) }
                        surpriseDay && k == "seen" && v is JsonArray -> v.forEach { acc.log(num(it)) }
                        surpriseDay && k == "items" && v is JsonObject -> v.forEach { (log, item) -> acc.log(Ids.number(log)); acc.item(num(item)) }
                        surpriseDay && k in LOG_MAPS && v is JsonObject -> v.forEach { (log, x) -> acc.log(Ids.number(log)); if (k == "replays") acc.log(num(x)) }
                    }
                    walk(v, k, key, acc)
                }
            }
            is JsonArray -> e.forEach { walk(it, key, parent, acc) }
            is JsonPrimitive -> if (e.isString) refOf(e.content, acc)
        }
    }

    /**
     * Reads the title or session number an id spells (`kill:7`, `ent:card:media:7:2`, `sent:finish:7:1`, `arc:t7`, `s:12` …).
     * A wrapped id (`undo:chest:55:1`, `vault:kills:kill:7`) is read by trying the plain grammar once on every remainder
     * after the wrapper: linear in the parts, never recursive (any text, even a title of nested wrappers, stays cheap).
     */
    private fun refOf(s: String, acc: Acc) {
        if (':' !in s || s.length > 200) return
        val p = s.split(':')
        if (p[0] in WRAPPERS) { for (i in 1 until p.size) plain(p.subList(i, p.size), acc) } else plain(p, acc)
    }

    /** A number part, without a card copy suffix (`kill:7#2`). */
    private fun part(p: List<String>, i: Int): Long? = Ids.number(p.getOrNull(i)?.substringBefore('#'))

    private fun plain(p: List<String>, acc: Acc) {
        when {
            // A story memory of a won fight: boss:<encounter id> = boss:enc:<title>:…
            p[0] == "boss" && p.getOrNull(1) == "enc" -> acc.item(part(p, 2))
            p[0] in ITEM_KINDS -> acc.item(part(p, 1))
            p[0] in LOG_KINDS -> acc.log(part(p, 1))
            // Cards.entId / MediaCards earn, buy and drop ids: ent:card:<kind>:<title or step title>:…
            p[0] == "ent" && p.getOrNull(1) == "card" -> acc.item(part(p, 3))
            p[0] == "arc" -> acc.item(p.getOrNull(1)?.takeIf { it.startsWith("t") }?.let { Ids.number(it.substring(1)) })
            (p[0] == "sent" || p[0] == "unlock") && p.getOrNull(1) in STORY_ITEM_KINDS -> acc.item(part(p, 2))
        }
    }

    /** For tests: the numbers one id spells, as (items, logs). */
    internal fun refFloors(s: String): Pair<Long, Long> = Acc().also { refOf(s, it) }.let { it.items to it.logs }
}
