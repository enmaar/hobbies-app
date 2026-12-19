package com.hobbies.tracker.cloud

import com.hobbies.tracker.rpg.HeroSections
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * P7-04a (design §4.3, D278, D279 = A, D533): the hero's display row `rpg/hero_view`.
 *
 * The phone builds it from an ALLOW-LIST, from the very hero row it sends ([build] takes that row, so view and hero come
 * from one snapshot). Web and Claude read only this row (and `rpg/hero_today`, [HeroToday]); nothing reads rewards,
 * claims or money from it (R3): display only, on every client.
 *
 * Never in it: `seed`, `claimed`, the ledger, the vault, private XP, prayer or gym fields, private cosmetics, a fitness
 * stage, gear-look job ids, or a look id (any worn look is shown as [OWN_LOOK]). Every whole number is checked against
 * 2^53: a larger one is written as text.
 *
 * P7-06 C1 (plan §3.2, D606): version 2 adds `sec`, named sections with their own versions ([HeroViewSections]), still a
 * pure function of the hero row. Readers: the top level is strict (refused whole, as v1); inside `sec` an unknown section
 * is not shown, and a known one with another version or failing its own check is hidden ("newer on your phone") while the
 * others show. A v1 view reads as "from an older app" (fallback only).
 */
object HeroView {
    /** The view's own version. Readers refuse any other (P7-06 C1: 2, with `sec`). */
    const val V = 2
    const val ID = "hero_view"
    const val OWN_LOOK = "own look"
    /** 2^53: the largest whole number JavaScript holds exactly. */
    // Review round 1: the same bound as the web (Number.MAX_SAFE_INTEGER, 2^53 - 1); beyond it a whole number is text.
    const val SAFE = 9_007_199_254_740_991L

    /** The hero summary's keys that may be shown (hobby-only numbers and tier names, D279 = A). */
    val SUMMARY_KEYS = listOf("class", "level", "xp", "xpToNextLevel", "gold", "home", "weapon", "armor", "title", "stickersOwned",
        "stickersTotal", "houseTier", "wornWeapon", "wornArmor", "wornHome")

    /** Summary keys holding a whole number (a number, or its digits as text beyond [SAFE]); the others hold text. */
    val SUMMARY_NUMBERS = setOf("level", "xp", "xpToNextLevel", "gold", "stickersOwned", "stickersTotal")
    /** Summary keys every hero with a class has (ChatGPT closeout F04); a hero without a class has an empty summary. */
    val SUMMARY_REQUIRED = setOf("class", "level", "xp", "gold")

    /** The keys a view has (exactly; anything else is refused by [read]). P7-06 C1: v1's keys plus `sec`. */
    val KEYS = setOf("v", "heroGen", "epoch", "heroRev", "heroFormat", "heroClass", "name", "summary", "look", "bosses", "zones", "story", "assets", "sec")

    /**
     * The view of [hero] (the hero row exactly as it is sent: the cloud JSON with its summary) for ownership generation
     * [heroGen] and save history [epoch]. Pure: the same row, generation and history always give the same view.
     * [heroRev] (ChatGPT closeout F03): the online `rev` of the hero row it describes, for a view sent alone (built from
     * that row as read online); null when sent in one call with the hero, where it describes the hero row written just
     * in the same transaction (`view.rev > hero.rev`).
     */
    fun build(hero: JsonObject, heroGen: Int, epoch: String?, heroRev: Long? = null): JsonObject {
        val summary = hero["summary"] as? JsonObject
        val core = buildJsonObject {
            put("v", V)
            put("heroGen", num(heroGen.toLong()))
            put("epoch", epoch?.let { JsonPrimitive(it) } ?: JsonNull)
            put("heroRev", heroRev?.let { num(it) } ?: JsonNull)
            put("heroFormat", num((HeroSections.formatOf(hero) ?: 0).toLong()))
            put("heroClass", str(hero["heroClass"]))
            put("name", str(hero["name"]))
            put("summary", summaryOf(summary))
            put("look", if (summary?.get("wornLook") != null) JsonPrimitive(OWN_LOOK) else JsonNull)
            val stable = hero["stable"] as? JsonObject
            put("bosses", num(((stable?.get("bosses") as? JsonObject)?.size ?: 0).toLong()))
            put("zones", zonesOf(stable))
            // Story and canon ids and the picture list (asset id + checksum, I11) live outside the hero row; P7-06 C5/C6
            // (their first reader) fill them. Empty here, never left out, so readers see the same shape.
            put("story", JsonArray(emptyList()))
            put("assets", JsonArray(emptyList()))
        }
        // P7-06 C1: the sections, the whole view kept under HeroViewSections.MAX_BYTES (oldest list entries dropped first).
        val sec = HeroViewSections.fit(HeroViewSections.build(hero)) { s -> JsonObject(core + ("sec" to s)).toString().toByteArray(Charsets.UTF_8).size }
        return JsonObject(core + ("sec" to sec))
    }

    /** The time-zone history as `{from, zone}` entries only (the day rules need it). */
    private fun zonesOf(stable: JsonObject?): JsonArray = buildJsonArray {
        (stable?.get("zones") as? JsonArray)?.forEach { z ->
            val o = z as? JsonObject ?: return@forEach
            val from = (o["from"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it in 0..SAFE } ?: return@forEach
            val zone = (o["zone"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() } ?: return@forEach
            add(buildJsonObject { put("from", from); put("zone", zone) })
        }
    }

    /** The allow-listed summary of a hero row's summary (the same for the view and the fallback). */
    private fun summaryOf(summary: JsonObject?): JsonObject = buildJsonObject {
        SUMMARY_KEYS.forEach { k -> summary?.get(k)?.let { v -> safe(v)?.let { put(k, it) } } }
    }

    private fun str(e: JsonElement?): JsonElement = (e as? JsonPrimitive)?.takeIf { it.isString } ?: JsonNull
    private fun num(n: Long): JsonPrimitive = if (n > SAFE || n < -SAFE) JsonPrimitive(n.toString()) else JsonPrimitive(n)

    /** A summary value as it may be shown: text stays text; a whole number beyond 2^53 becomes text; nothing else. */
    private fun safe(v: JsonElement): JsonPrimitive? {
        val p = v as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        if (p.isString) return p
        p.longOrNull?.let { return num(it) }
        return p.content.toDoubleOrNull()?.takeIf { it.isFinite() && kotlin.math.abs(it) < SAFE }?.let { p }
    }

    // ------------------------------------------------------------------ readers (design §4.3, AC4, AC7)

    /**
     * A readable view: [heroGen] and [epoch] for the freshness rule; [sections] the known sections that passed their own
     * check; [hidden] the known ones of another version or failing it ("newer on your phone, update this page").
     */
    class Read(val heroGen: Long, val epoch: String?, val heroRev: Long?, val data: JsonObject,
        val sections: Map<String, JsonObject> = emptyMap(), val hidden: Set<String> = emptySet())

    /**
     * Strict reader: null (refused) for another version, a missing or extra key, a wrong type, or any whole number beyond
     * 2^53 written as a number (anywhere in the row).
     */
    fun read(e: JsonElement?): Read? {
        val o = e as? JsonObject ?: return null
        if (o.keys != KEYS) return null
        if (!numbersSafe(o)) return null
        fun whole(k: String) = (o[k] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        if (whole("v") != V.toLong()) return null
        val gen = whole("heroGen")?.takeIf { it >= 0 } ?: return null
        val epoch = when (val ep = o["epoch"]) { is JsonNull -> null; is JsonPrimitive -> if (ep.isString) ep.content else return null; else -> return null }
        val heroRev = when (o["heroRev"]) { is JsonNull -> null; else -> whole("heroRev")?.takeIf { it >= 0 } ?: return null }
        fun textOrNull(k: String) = o[k].let { it is JsonNull || (it is JsonPrimitive && it.isString) }
        // ChatGPT closeout F04: every field's meaning, not only its type.
        if (!textOrNull("name") || !textOrNull("heroClass")) return null
        if (o["look"] !is JsonNull && o["look"] != JsonPrimitive(OWN_LOOK)) return null
        if ((whole("heroFormat") ?: return null) < 1) return null
        if ((whole("bosses") ?: return null) < 0) return null
        val summary = o["summary"] as? JsonObject ?: return null
        if (!summaryOk(summary, hasClass = o["heroClass"] !is JsonNull)) return null
        val zones = o["zones"] as? JsonArray ?: return null
        if (!zones.all { z -> z is JsonObject && z.keys == setOf("from", "zone") && (z["from"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.let { it >= 0 } == true &&
                (z["zone"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.isNotEmpty() == true }) return null
        // No story or picture schema yet (P7-06 C5/C6 bring them with a new view version): both must be empty.
        if (o["story"] != JsonArray(emptyList()) || o["assets"] != JsonArray(emptyList())) return null
        // P7-06 C1: sections, each on its own (an unknown one is not shown; a known one that fails is hidden).
        val sec = RowSpec.sections(o["sec"], HeroViewSections.SPECS) ?: return null
        return Read(gen, epoch, heroRev, o, sec.shown, sec.hidden)
    }

    /** Only allow-listed keys; whole numbers where numbers belong, text elsewhere; the required ones when there is a class. */
    private fun summaryOk(summary: JsonObject, hasClass: Boolean): Boolean {
        if (!SUMMARY_KEYS.containsAll(summary.keys)) return false
        if (hasClass != summary.keys.containsAll(SUMMARY_REQUIRED) || (!hasClass && summary.isNotEmpty())) return false
        return summary.all { (k, v) ->
            val p = v as? JsonPrimitive ?: return@all false
            if (p is JsonNull) false
            else if (k in SUMMARY_NUMBERS) (if (p.isString) Regex("-?[0-9]+").matches(p.content) && p.content.toBigInteger().abs() > SAFE.toBigInteger() else p.longOrNull != null)
            else p.isString
        }
    }

    /**
     * ChatGPT closeout F03/F04 (P7-06 C1): a view may leave the phone only when this app's own strict reader takes it whole
     * (every number finite and safe, every section shown, none hidden) and it is at most [HeroViewSections.MAX_BYTES]
     * bytes of UTF-8. Otherwise it is left out; the hero still goes.
     */
    fun sendable(view: JsonObject?): Boolean {
        if (view == null || view.toString().toByteArray(Charsets.UTF_8).size > HeroViewSections.MAX_BYTES) return false
        val r = read(view) ?: return false
        return r.hidden.isEmpty() && r.sections.keys == (view["sec"] as? JsonObject)?.keys
    }

    /** P7-06 C1: the same 2^53 check for the today row. */
    internal fun numbersSafeFor(e: JsonElement): Boolean = numbersSafe(e)

    private fun numbersSafe(e: JsonElement): Boolean = when (e) {
        is JsonObject -> e.values.all { numbersSafe(it) }
        is JsonArray -> e.all { numbersSafe(it) }
        is JsonNull -> true
        is JsonPrimitive -> e.isString || e.content == "true" || e.content == "false" || run {
            val t = e.content
            if (Regex("-?[0-9]+").matches(t)) t.toBigInteger().abs() <= SAFE.toBigInteger()
            else t.toDoubleOrNull()?.let { kotlin.math.abs(it) < SAFE } ?: false
        }
    }

    /** What a reader shows for the hero. */
    sealed interface Shown {
        /** The view is fresh: its numbers may be shown; [sections] / [hidden] as [Read] (P7-06 C1). */
        data class Fresh(val view: JsonObject, val sections: Map<String, JsonObject> = emptyMap(), val hidden: Set<String> = emptySet()) : Shown
        /** The view is older than the hero (or of another generation or history): the hero summary, "updating from your phone". */
        data class Updating(val summary: JsonObject) : Shown
        /** No (readable) view: the hero summary, "from an older app". */
        data class OlderApp(val summary: JsonObject) : Shown
        /** No hero online at all. */
        data object None : Shown
    }

    /**
     * The freshness rule (R1, tightened by ChatGPT closeout F03): `view.heroGen == head.heroGen`, `view.epoch == head.epoch`
     * and the view describes the hero row the reader holds or a later one, never an earlier one:
     * - a view sent alone names the online `rev` of the hero row it was built from: it counts only if `view.heroRev ==
     *   hero.rev` (a hero written after it makes it "updating");
     * - a view sent in one call with its hero (`heroRev` null) counts if `view.rev > hero.rev`. Both rows take their
     *   `rev` in one transaction under the profile's head row lock (records_rev), so no other row's `rev` falls between
     *   them: the view's hero has a `rev` between the reader's hero and the view, i.e. it is that hero or a later one.
     * Otherwise the hero summary ([fallback]) is shown, labelled; never stale view numbers and never nothing. This holds
     * for separate reads too (hero, then view): a later hero write gets a `rev` above the view's, so the reader holding
     * the older hero sees a view of that hero or of a later one.
     */
    fun shown(heroRev: Long?, hero: JsonElement?, viewRev: Long?, view: JsonElement?, headGen: Long, headEpoch: String?): Shown {
        if (heroRev == null || hero !is JsonObject) return Shown.None
        val r = read(view)
        return when {
            r == null || viewRev == null -> Shown.OlderApp(fallback(hero))
            r.heroGen == headGen && r.epoch == headEpoch && (if (r.heroRev != null) r.heroRev == heroRev else viewRev > heroRev) -> Shown.Fresh(r.data, r.sections, r.hidden)
            else -> Shown.Updating(fallback(hero))
        }
    }

    /**
     * What a reader may take from the hero row while the view isn't fresh (design §4.3): its allow-listed summary
     * ([SUMMARY_KEYS], like the view), its `name` and `stable.zones` as `{from, zone}` (the day rules need them). Nothing
     * else (no character words, perks, claims, seed or look ids).
     */
    fun fallback(hero: JsonObject): JsonObject = buildJsonObject {
        // ChatGPT closeout F04: the same allow-list as the view (no character words, no look ids, nothing else).
        put("summary", summaryOf(hero["summary"] as? JsonObject))
        put("name", str(hero["name"]))
        put("zones", zonesOf(hero["stable"] as? JsonObject))
    }
}
