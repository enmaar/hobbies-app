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
 * from one snapshot). Web and Claude will read only this row (no reader ships in P7-04a; G09 re-approval first). Nothing
 * reads rewards, claims or money from it (R3): display only, on every client.
 *
 * Never in it: `seed`, `claimed`, the ledger, the vault, private XP, prayer or gym fields, private cosmetics, a fitness
 * stage, gear-look job ids, or a look id (any worn look is shown as [OWN_LOOK]). Every whole number is checked against
 * 2^53: a larger one is written as text.
 */
object HeroView {
    /** The view's own version. Readers refuse any other. */
    const val V = 1
    const val ID = "hero_view"
    const val OWN_LOOK = "own look"
    /** 2^53: the largest whole number JavaScript holds exactly. */
    // Review round 1: the same bound as the web (Number.MAX_SAFE_INTEGER, 2^53 - 1); beyond it a whole number is text.
    const val SAFE = 9_007_199_254_740_991L

    /** The hero summary's keys that may be shown (hobby-only numbers and tier names, D279 = A). */
    val SUMMARY_KEYS = listOf("class", "level", "xp", "xpToNextLevel", "gold", "home", "weapon", "armor", "title", "stickersOwned",
        "stickersTotal", "houseTier", "wornWeapon", "wornArmor", "wornHome")

    /** The keys a v1 view has (exactly; anything else is refused by [read]). */
    val KEYS = setOf("v", "heroGen", "epoch", "heroFormat", "heroClass", "name", "summary", "look", "bosses", "zones", "story", "assets")

    /**
     * The view of [hero] (the hero row exactly as it is sent: the cloud JSON with its summary) for ownership generation
     * [heroGen] and save history [epoch]. Pure: the same row, generation and history always give the same view.
     */
    fun build(hero: JsonObject, heroGen: Int, epoch: String?): JsonObject {
        val summary = hero["summary"] as? JsonObject
        return buildJsonObject {
            put("v", V)
            put("heroGen", num(heroGen.toLong()))
            put("epoch", epoch?.let { JsonPrimitive(it) } ?: JsonNull)
            put("heroFormat", num((HeroSections.formatOf(hero) ?: 0).toLong()))
            put("heroClass", str(hero["heroClass"]))
            put("name", str(hero["name"]))
            put("summary", buildJsonObject { SUMMARY_KEYS.forEach { k -> summary?.get(k)?.let { v -> safe(v)?.let { put(k, it) } } } })
            put("look", if (summary?.get("wornLook") != null) JsonPrimitive(OWN_LOOK) else JsonNull)
            val stable = hero["stable"] as? JsonObject
            put("bosses", num(((stable?.get("bosses") as? JsonObject)?.size ?: 0).toLong()))
            put("zones", buildJsonArray {
                (stable?.get("zones") as? JsonArray)?.forEach { z ->
                    val o = z as? JsonObject ?: return@forEach
                    val from = (o["from"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return@forEach
                    val zone = (o["zone"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return@forEach
                    add(buildJsonObject { put("from", num(from)); put("zone", zone) })
                }
            })
            // Story and canon ids and the picture list (asset id + checksum, I11) live outside the hero row; P7-06 (their
            // first reader) fills them. Empty here, never left out, so readers see the same shape.
            put("story", JsonArray(emptyList()))
            put("assets", JsonArray(emptyList()))
        }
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

    /** A readable v1 view: [heroGen] and [epoch] for the freshness rule. */
    class Read(val heroGen: Long, val epoch: String?, val data: JsonObject)

    /**
     * Strict reader: null (refused) for another version, a missing or extra key, a wrong type, or any whole number beyond
     * 2^53 written as a number (anywhere in the row).
     */
    fun read(e: JsonElement?): Read? {
        val o = e as? JsonObject ?: return null
        if (o.keys != KEYS) return null
        if (!numbersSafe(o)) return null
        val v = (o["v"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return null
        if (v != V.toLong()) return null
        val gen = (o["heroGen"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 } ?: return null
        val epoch = when (val ep = o["epoch"]) { is JsonNull -> null; is JsonPrimitive -> if (ep.isString) ep.content else return null; else -> return null }
        fun textOrNull(k: String) = o[k].let { it is JsonNull || (it is JsonPrimitive && it.isString) }
        fun count(k: String) = (o[k] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.let { it >= 0 } == true
        // Review round 1 (A minor 3 / B minor 6): every field's type, the summary flat (text, numbers, true/false only).
        if (!textOrNull("name") || !textOrNull("heroClass") || !textOrNull("look") || !count("heroFormat") || !count("bosses")) return null
        val summary = o["summary"] as? JsonObject ?: return null
        if (summary.values.any { it !is JsonPrimitive }) return null
        if (o["zones"] !is JsonArray || o["story"] !is JsonArray || o["assets"] !is JsonArray) return null
        return Read(gen, epoch, o)
    }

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
        /** The view is fresh: its numbers may be shown. */
        data class Fresh(val view: JsonObject) : Shown
        /** The view is older than the hero (or of another generation or history): the hero summary, "updating from your phone". */
        data class Updating(val summary: JsonObject) : Shown
        /** No (readable) view: the hero summary, "from an older app". */
        data class OlderApp(val summary: JsonObject) : Shown
        /** No hero online at all. */
        data object None : Shown
    }

    /**
     * The freshness rule (R1): the view counts only if `view.rev > hero.rev`, `view.heroGen == head.heroGen` and
     * `view.epoch == head.epoch`. Otherwise the hero summary ([fallback]) is shown, labelled; never stale view numbers and
     * never nothing. Readers need only the hero row's `rev`; since every `rev` comes from one per-profile counter, an
     * interleaved read can only give "updating", never a false "fresh".
     */
    fun shown(heroRev: Long?, hero: JsonElement?, viewRev: Long?, view: JsonElement?, headGen: Long, headEpoch: String?): Shown {
        if (heroRev == null || hero !is JsonObject) return Shown.None
        val r = read(view)
        return when {
            r == null || viewRev == null -> Shown.OlderApp(fallback(hero))
            viewRev > heroRev && r.heroGen == headGen && r.epoch == headEpoch -> Shown.Fresh(r.data)
            else -> Shown.Updating(fallback(hero))
        }
    }

    /**
     * What a reader may take from the hero row while the view isn't fresh (design §4.3): its summary minus `wornLook`, its
     * `name` and `stable.zones` (the day rules need them). Nothing else (no perks, claims, seed or look ids).
     */
    fun fallback(hero: JsonObject): JsonObject = buildJsonObject {
        put("summary", JsonObject(((hero["summary"] as? JsonObject) ?: JsonObject(emptyMap())) - "wornLook"))
        put("name", str(hero["name"]))
        put("zones", ((hero["stable"] as? JsonObject)?.get("zones") as? JsonArray) ?: JsonArray(emptyList()))
    }
}
