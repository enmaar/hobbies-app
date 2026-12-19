package com.hobbies.tracker.cloud

import com.hobbies.tracker.rpg.CardShelf
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.GoalBook
import com.hobbies.tracker.rpg.HeroSections
import com.hobbies.tracker.rpg.QuestBook
import com.hobbies.tracker.rpg.RpgState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * P7-06 C1 (plan `reports/P7-06_plan.md` §3.2, D606): the sections of `rpg/hero_view` version 2, and the table that says
 * for EVERY field of [RpgState] and [com.hobbies.tracker.rpg.StableRewards] whether a reader may see it.
 *
 * The table is separate from [HeroSections] (which decides what the hero row itself carries): a field can be in the hero
 * row and still never be shown to a reader. The guard test (`P706GuardTest`) fails when a hero field is added, removed or
 * renamed without a line here; a new field starts HIDDEN. A section is built from the hero row exactly as it is sent (or
 * as it was read online), so the view stays a pure function of that row (P7-04a's write and freshness rules hold).
 *
 * Never in any section (plan §3.2 rule 2): a `seed` (hero or companion), `claimed`, the ledger, the vault, `pending`,
 * wardrobe look ids, the identity anchor, private-side values, spending or queue data, picture bytes, character memories,
 * or whether the phone is in quiet hours, at bedtime or driving. Locked things only as a count (rule 3). A section is sent
 * only when its feature is switched on in this hero (rule 4). Lists are newest first with a cap and a `more` count; the
 * whole view is kept under [MAX_BYTES] by dropping the oldest entries of the largest list (rule 5). Titles are named by
 * their item id only (rule 6); ready-made lines (`events`) are opaque text.
 */
object HeroViewSections {
    /** Where a hero field may be seen by a reader. */
    enum class Show { CORE, SECTION, HIDDEN }

    data class Field(val name: String, val show: Show, val section: String = "")

    private fun core(vararg n: String) = n.map { Field(it, Show.CORE) }
    private fun hidden(vararg n: String) = n.map { Field(it, Show.HIDDEN) }
    private fun sec(section: String, vararg n: String) = n.map { Field(it, Show.SECTION, section) }

    // Section names (each section carries its own version "v").
    const val WORDS = "words"
    const val PERKS = "perks"
    const val QUESTS = "quests"
    const val GOALS = "goals"
    const val FIGHTS = "fights"
    const val RUNS = "runs"
    const val COMPANIONS = "companions"
    const val CARDS = "cards"
    const val EVENTS = "events"
    const val SETS = "sets"

    /** Every section this app writes, with its version. A reader knows a section only at exactly this version. */
    val VERSIONS: Map<String, Int> = linkedMapOf(WORDS to 1, PERKS to 1, QUESTS to 1, GOALS to 1, FIGHTS to 1, RUNS to 1,
        COMPANIONS to 1, CARDS to 1, EVENTS to 1, SETS to 1)

    private val MOMENTS = com.hobbies.tracker.data.Moment.entries.map { it.name }.toTypedArray()

    /** The shape of every section this app reads (plan §3.2 rule 1: allow-list at the reading end too). */
    val SPECS: Map<String, Pair<Int, RowSpec.Spec>> = run {
        val r = RowSpec
        val v = "v" to r.int(1)
        val more = "more" to r.int(0)
        mapOf(
            WORDS to r.obj(v, "description" to r.text, "personality" to r.text, "relationship" to r.text),
            PERKS to r.obj(v, "perks" to r.map(r.int(0)), "tokens" to r.int(0)),
            QUESTS to r.obj(v,
                "days" to r.arr(r.obj("day" to r.day, "closed" to r.bool, "slots" to r.arr(r.obj("key" to r.text,
                    "tier" to r.oneOf(QuestBook.BUSY, QuestBook.EASY, QuestBook.ADVENTURE, QuestBook.EPIC), "target" to r.numMin(0.0),
                    "moment" to r.oneOf("", *MOMENTS), "state" to r.oneOf(QuestBook.OPEN, QuestBook.REPLACED, QuestBook.SKIPPED), "swap" to r.bool))), QUEST_DAYS),
                "weeks" to r.arr(r.obj("week" to r.day, "minutes" to r.int(0), "moments" to r.int(0), "closed" to r.bool), RAID_WEEKS)),
            GOALS to r.obj(v, "list" to r.arr(r.obj("id" to r.text, "kind" to r.oneOf(GoalBook.FINISH, GoalBook.AMOUNT, GoalBook.TIME, GoalBook.CUSTOM),
                "name" to r.nullable(r.text), "item" to r.nullable(r.int(0)), "moment" to r.nullable(r.oneOf(*MOMENTS)), "amount" to r.numMin(0.0),
                "period" to r.oneOf(GoalBook.ONCE, GoalBook.WEEK), "due" to r.nullable(r.day), "state" to r.oneOf(GoalBook.ACTIVE, GoalBook.PAUSED, GoalBook.DONE),
                "pinned" to r.bool), GOALS_MAX), more),
            FIGHTS to r.obj(v,
                "open" to r.arr(r.obj("item" to r.int(0), "run" to r.int(1), "ord" to r.int(1), "scope" to r.oneOf(Encounters.WHOLE, Encounters.SEGMENT), "stagePct" to r.intOf(0, 10, 15))),
                "won" to r.arr(r.obj("item" to r.int(0), "run" to r.int(1), "ord" to r.int(1), "wonAt" to r.int(0), "cause" to r.oneOf("", Encounters.FINISH, Encounters.CATCH_UP),
                    "family" to r.text, "tier" to r.int(0), "boss" to r.text, "legacy" to r.bool), WINS_MAX), more),
            RUNS to r.obj(v, "list" to r.arr(r.obj("item" to r.int(0), "run" to r.int(1), "startedAt" to r.nullable(r.int(0)),
                "finishedAt" to r.int(0), "progress" to r.text, "minutes" to r.int(0), "rating" to r.nullable(r.int(0)),
                "withdrawn" to r.bool), RUNS_MAX), more),
            COMPANIONS to r.obj(v, "list" to r.arr(r.obj("item" to r.int(0), "name" to r.text, "plan" to r.text, "form" to r.int(0),
                "forms" to r.int(1), "born" to r.int(0), "legacy" to r.bool,
                "life" to r.arr(r.obj("kind" to r.oneOf(Companions.FELL, Companions.REVIVED), "at" to r.int(0), "undone" to r.bool))), COMPANIONS_MAX), more),
            CARDS to r.obj(v, "owned" to r.map(r.int(1)), "fav" to r.arr(r.text), "hidden" to r.int(0), "locked" to r.nullable(r.int(0))),
            EVENTS to r.obj(v, "lines" to r.arr(r.text, EVENTS_MAX), more),
            SETS to r.obj(v, "done" to r.arr(r.obj("slug" to r.text, "at" to r.int(0)))),
        ).mapValues { (k, spec) -> VERSIONS.getValue(k) to spec }
    }

    /** Every field of [RpgState], in declaration order (guard test). CORE = the v1 keys of the view (incl. its summary). */
    val hero: List<Field> = core("heroClass", "name") + hidden("startedAt", "seed") + core("gold") +
        hidden("goldEarned", "shards") + core("home") + hidden("freezesBought", "packsOpened") + sec(PERKS, "perks") +
        sec(CARDS, "stickers") + hidden("claimed") + core("title") + hidden("lastLevel", "pending") + sec(EVENTS, "log") +
        hidden("surprisesFrom", "recentSurprises", "stash") +
        Field("stable", Show.SECTION, "per field: stable") + hidden("ledger", "vault") + sec(WORDS, "identity") +
        // The worn tiers come through the summary (core); the wardrobe itself holds look ids: never shown.
        hidden("wardrobe") +
        // Shown parts only: the favourites cabinet. Revealed / spoiler / catalog fields stay on the phone.
        sec(CARDS, "cards")

    /** Every field of [com.hobbies.tracker.rpg.StableRewards], in declaration order (guard test). */
    val stable: List<Field> = hidden("version", "from", "fromDay", "peakLevel", "xpAdjust", "xp") + sec(PERKS, "tokens") +
        hidden("frostGranted", "quests", "golden", "tiers", "surpriseFloor", "surpriseDays", "sinceChest", "pityOwed",
            "migration", "dayRule", "dayRuleAt") + core("zones", "bosses") + sec(RUNS, "runs") +
        hidden("runsFrom", "speedFrom", "undoShort", "favs", "looks", "modes") + sec(QUESTS, "assign", "raids") +
        hidden("questsFrom", "raidsFrom") + sec(GOALS, "goals") + hidden("questFloor", "raidFloor", "winsFrom", "winsFloor") +
        sec(FIGHTS, "encounters") + hidden("encountersFrom") + sec(COMPANIONS, "companions") +
        hidden("companionsFrom", "giftsFrom", "collectionsFrom") + sec(SETS, "colDone") + hidden("collectionsOff", "ascend")

    /** Keys that must never appear inside a view section or a today row (test and debug hook; the core `look` is "own look" only). */
    val NEVER_KEYS = setOf("seed", "claimed", "ledger", "vault", "pending", "wardrobe", "identity", "recentSurprises", "stash",
        "look", "looks", "lookId", "wornLook", "job", "jobKey", "anchor", "otherOnline", "asset", "quiet", "bedtime", "driving", "calm")

    /** Caps (plan §3.2 rule 5). */
    const val EVENTS_MAX = 50
    const val WINS_MAX = 50
    const val RUNS_MAX = 50
    const val GOALS_MAX = 50
    const val COMPANIONS_MAX = 50
    const val QUEST_DAYS = 2
    const val RAID_WEEKS = 2
    /** Hard cap of the whole view (UTF-8 bytes): long lists trimmed first, then whole sections left out ([fit]); a core over it = no view (F03). */
    const val MAX_BYTES = 256 * 1024

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * The sections of the hero row [row] (the row as sent or as read online, with its summary). Pure. A row this app can't
     * read gets no sections (the core v1 keys still show).
     */
    fun build(row: JsonObject): JsonObject {
        val st = HeroSections.decodeOnline(json, row) ?: return JsonObject(emptyMap())
        val summary = row["summary"] as? JsonObject
        val out = LinkedHashMap<String, JsonElement>()
        words(summary)?.let { out[WORDS] = it }
        perks(st)?.let { out[PERKS] = it }
        quests(st)?.let { out[QUESTS] = it }
        goals(st)?.let { out[GOALS] = it }
        fights(st)?.let { out[FIGHTS] = it }
        runs(st)?.let { out[RUNS] = it }
        companions(st)?.let { out[COMPANIONS] = it }
        cards(st, summary)?.let { out[CARDS] = it }
        events(st)?.let { out[EVENTS] = it }
        sets(st)?.let { out[SETS] = it }
        return JsonObject(out)
    }

    private fun head(name: String) = VERSIONS.getValue(name)

    /** The shown hero's words (D194, P5-04a: already in the summary for web and Claude). */
    private fun words(summary: JsonObject?): JsonObject? {
        fun t(k: String) = (summary?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content
        val d = t("heroDescription"); val p = t("heroPersonality"); val r = t("heroRelationship")
        if (d == null && p == null && r == null) return null
        return buildJsonObject { put("v", head(WORDS)); put("description", d.orEmpty()); put("personality", p.orEmpty()); put("relationship", r.orEmpty()) }
    }

    private fun perks(st: RpgState): JsonObject? {
        if (st.perks.isEmpty() && st.stable.tokens.isEmpty()) return null
        return buildJsonObject {
            put("v", head(PERKS))
            put("perks", buildJsonObject { st.perks.toSortedMap().forEach { (k, n) -> put(k, n) } })
            put("tokens", st.stable.tokens.size)
        }
    }

    /** The saved quests of the newest days and the newest raid weeks (only once the hero is on saved quests, P5-02b). */
    private fun quests(st: RpgState): JsonObject? {
        val s = st.stable
        if (!QuestBook.switched(s)) return null
        return buildJsonObject {
            put("v", head(QUESTS))
            put("days", buildJsonArray {
                s.assign.entries.sortedByDescending { it.key }.take(QUEST_DAYS).forEach { (day, a) ->
                    add(buildJsonObject {
                        put("day", day); put("closed", a.closed)
                        put("slots", buildJsonArray {
                            a.slots.forEach { q -> add(buildJsonObject { put("key", q.key); put("tier", q.tier); put("target", q.target); put("moment", q.moment); put("state", q.state); put("swap", q.swap) }) }
                        })
                    })
                }
            })
            put("weeks", buildJsonArray {
                s.raids.entries.sortedByDescending { it.key }.take(RAID_WEEKS).forEach { (week, w) ->
                    add(buildJsonObject { put("week", week); put("minutes", w.minutes); put("moments", w.moments); put("closed", w.closed) })
                }
            })
        }
    }

    /** Personal goals; a custom goal's name is the owner's own words (web only: the connector never returns it, D609). */
    private fun goals(st: RpgState): JsonObject? {
        val all = st.stable.goals.filter { it.state != GoalBook.SKIPPED }.sortedWith(compareByDescending<com.hobbies.tracker.rpg.PersonalGoal> { it.created }.thenBy { it.id })
        if (all.isEmpty()) return null
        return buildJsonObject {
            put("v", head(GOALS))
            put("list", buildJsonArray {
                all.take(GOALS_MAX).forEach { g ->
                    add(buildJsonObject {
                        put("id", g.id); put("kind", g.kind)
                        put("name", if (g.kind == GoalBook.CUSTOM) JsonPrimitive(g.name) else JsonNull)
                        put("item", g.item?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("moment", g.moment?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("amount", g.amount); put("period", g.period)
                        put("due", g.due?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("state", g.state); put("pinned", g.pinned)
                    })
                }
            })
            put("more", (all.size - GOALS_MAX).coerceAtLeast(0))
        }
    }

    /** Open fights (no boss shown: an undefeated boss stays unrevealed) and the newest wins (only once fights are on). */
    private fun fights(st: RpgState): JsonObject? {
        val s = st.stable
        if (s.encountersFrom <= 0L) return null
        val all = s.encounters.values.flatten()
        val open = all.filter { it.state == com.hobbies.tracker.rpg.Encounters.ACTIVE }.sortedWith(compareBy({ it.item }, { it.run }, { it.ord }))
        val won = all.filter { it.state != com.hobbies.tracker.rpg.Encounters.ACTIVE && it.wonAt > 0 }.sortedWith(compareByDescending<com.hobbies.tracker.rpg.Encounter> { it.wonAt }.thenBy { it.id })
        return buildJsonObject {
            put("v", head(FIGHTS))
            put("open", buildJsonArray {
                open.forEach { e -> add(buildJsonObject { put("item", e.item); put("run", e.run); put("ord", e.ord); put("scope", e.scope); put("stagePct", e.stagePct) }) }
            })
            put("won", buildJsonArray {
                won.take(WINS_MAX).forEach { e ->
                    add(buildJsonObject {
                        put("item", e.item); put("run", e.run); put("ord", e.ord); put("wonAt", e.wonAt); put("cause", e.cause)
                        put("family", e.family); put("tier", e.tier); put("boss", if (e.boss.spoilerSafe) e.boss.name else ""); put("legacy", e.legacy)
                    })
                }
            })
            put("more", (won.size - WINS_MAX).coerceAtLeast(0))
        }
    }

    /** Finished runs per title (B21), newest first. The owner's notes and quotes on a run stay on the phone. */
    private fun runs(st: RpgState): JsonObject? {
        val recs = st.stable.runs.values.flatMap { it.records }.sortedWith(compareByDescending<com.hobbies.tracker.rpg.CompletionRecord> { it.finishedAt }.thenBy { it.id })
        if (recs.isEmpty()) return null
        return buildJsonObject {
            put("v", head(RUNS))
            put("list", buildJsonArray {
                recs.take(RUNS_MAX).forEach { r ->
                    add(buildJsonObject {
                        put("item", r.itemId); put("run", r.run)
                        put("startedAt", r.startedAt?.let { JsonPrimitive(it) } ?: JsonNull)
                        put("finishedAt", r.finishedAt); put("progress", r.progress); put("minutes", r.minutes)
                        put("rating", r.rating?.let { JsonPrimitive(it) } ?: JsonNull); put("withdrawn", r.withdrawn)
                    })
                }
            })
            put("more", (recs.size - RUNS_MAX).coerceAtLeast(0))
        }
    }

    /** Companions (only once they are rolled out): never their trait `seed`, never a picture. */
    private fun companions(st: RpgState): JsonObject? {
        val s = st.stable
        if (!com.hobbies.tracker.rpg.Companions.active(s) || s.companions.isEmpty()) return null
        val all = s.companions.values.sortedWith(compareByDescending<com.hobbies.tracker.rpg.CompanionRec> { it.born }.thenBy { it.id })
        return buildJsonObject {
            put("v", head(COMPANIONS))
            put("list", buildJsonArray {
                all.take(COMPANIONS_MAX).forEach { c ->
                    add(buildJsonObject {
                        put("item", c.item); put("name", c.name); put("plan", c.plan); put("form", c.form); put("forms", c.forms)
                        put("born", c.born); put("legacy", c.legacy)
                        put("life", buildJsonArray { c.life.forEach { l -> add(buildJsonObject { put("kind", l.kind); put("at", l.at); put("undone", l.undone) }) } })
                    })
                }
            })
            put("more", (all.size - COMPANIONS_MAX).coerceAtLeast(0))
        }
    }

    /**
     * Owned cards with copies, the favourites cabinet, how many owned cards are hidden spoilers (`hidden`, the phone's
     * [CardShelf.locked]: never by id, so no reader can spoil) and how many are still to find (`locked`, a count).
     */
    private fun cards(st: RpgState, summary: JsonObject?): JsonObject? {
        val all = st.stickers.filterValues { it > 0 }.toSortedMap()
        if (all.isEmpty() && st.cards.fav.isEmpty()) return null
        val owned = all.filterKeys { !CardShelf.locked(st.cards, it) }
        val total = (summary?.get("stickersTotal") as? JsonPrimitive)?.content?.toIntOrNull()
        return buildJsonObject {
            put("v", head(CARDS))
            put("owned", buildJsonObject { owned.forEach { (k, n) -> put(k, n) } })
            put("fav", buildJsonArray { st.cards.fav.filter { it in owned }.forEach { add(JsonPrimitive(it)) } })
            put("hidden", all.size - owned.size)
            put("locked", total?.let { JsonPrimitive((it - all.size).coerceAtLeast(0)) } ?: JsonNull)
        }
    }

    /** The newest event lines exactly as the phone wrote them (opaque text; the connector never returns them, D609). */
    private fun events(st: RpgState): JsonObject? {
        if (st.log.isEmpty()) return null
        return buildJsonObject {
            put("v", head(EVENTS))
            put("lines", buildJsonArray { st.log.take(EVENTS_MAX).forEach { add(JsonPrimitive(it)) } })
            put("more", (st.log.size - EVENTS_MAX).coerceAtLeast(0))
        }
    }

    /** Completed collection sets (P6-09), only while collections are on. */
    private fun sets(st: RpgState): JsonObject? {
        val s = st.stable
        if (s.collectionsFrom <= 0L || s.collectionsOff || s.colDone.isEmpty()) return null
        return buildJsonObject {
            put("v", head(SETS))
            put("done", buildJsonArray { s.colDone.sortedWith(compareByDescending<com.hobbies.tracker.rpg.CollDone> { it.at }.thenBy { it.slug }).forEach { d -> add(buildJsonObject { put("slug", d.slug); put("at", d.at) }) } })
        }
    }

    // ------------------------------------------------------------------ size (rule 5)

    /** The lists that may be trimmed, as (section, list key): the oldest entries go first (every list is newest first). */
    private val TRIMMABLE = listOf(EVENTS to "lines", FIGHTS to "won", RUNS to "list", COMPANIONS to "list", GOALS to "list")

    /**
     * [sec] trimmed so that [size] (the whole view's UTF-8 size for these sections) is at most [MAX_BYTES]: the oldest
     * entries of the largest trimmable list are dropped and its `more` raised. The hero itself is never held back.
     */
    fun fit(sec: JsonObject, size: (JsonObject) -> Int): JsonObject {
        var cur = sec
        while (size(cur) > MAX_BYTES) {
            val (name, key) = TRIMMABLE.filter { (n, k) -> ((cur[n] as? JsonObject)?.get(k) as? JsonArray)?.isNotEmpty() == true }
                .maxByOrNull { (n, k) -> ((cur[n] as JsonObject)[k] as JsonArray).toString().length } ?: break
            val o = cur[name] as JsonObject
            val list = o[key] as JsonArray
            val drop = (list.size / 4).coerceAtLeast(1)
            val more = ((o["more"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0) + drop
            cur = JsonObject(cur + (name to JsonObject(o + (key to JsonArray(list.dropLast(drop))) + ("more" to JsonPrimitive(more)))))
        }
        // ChatGPT closeout F03: still too big once the trimmable lists are as short as they get (very long text in a
        // section that is never trimmed): the largest whole section is left out, again until it fits (same input, same
        // result; equal sizes go by name). A reader shows a left-out section as "not there", never wrong. If even the core
        // is too big, the caller leaves the view out (HeroView.sendable); the hero still goes.
        while (size(cur) > MAX_BYTES && cur.isNotEmpty()) {
            val biggest = cur.entries.sortedWith(compareByDescending<Map.Entry<String, JsonElement>> { it.value.toString().length }.thenBy { it.key }).first().key
            cur = JsonObject(cur - biggest)
        }
        return cur
    }
}
