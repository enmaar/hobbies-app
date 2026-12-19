package com.hobbies.tracker.cloud

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * P7-06 C1 (plan §3.2 rule 1, R4): small strict shape checks for the display rows' sections. A section passes only when it
 * has exactly the listed keys, each of the listed type; anything else fails the section (the reader hides it). The web
 * port (`web/heroview.js`, C2) and the connector (C4) copy these shapes with the same golden cases.
 */
object RowSpec {
    fun interface Spec { fun ok(e: JsonElement?): Boolean }

    /** A whole number (no fraction, no text), at least [min]. */
    fun int(min: Long = 0) = Spec { e -> (e as? JsonPrimitive)?.takeIf { !it.isString && e !is JsonNull }?.longOrNull?.let { it >= min } == true }
    /** Any finite number (not text). */
    val num = Spec { e -> (e as? JsonPrimitive)?.takeIf { !it.isString && e !is JsonNull && it.content != "true" && it.content != "false" }?.doubleOrNull?.isFinite() == true }
    val text = Spec { e -> e is JsonPrimitive && e !is JsonNull && e.isString }
    val bool = Spec { e -> e is JsonPrimitive && e !is JsonNull && !e.isString && e.booleanOrNull != null }
    /** An ISO day "2026-12-19". */
    val day = Spec { e -> text.ok(e) && (e as JsonPrimitive).content.let { d -> Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(d) && runCatching { java.time.LocalDate.parse(d) }.isSuccess } }
    /** ChatGPT F05: one of a fixed set of texts (an enum the phone writes). */
    fun oneOf(vararg values: String): Spec { val set = values.toSet(); return Spec { e -> text.ok(e) && (e as JsonPrimitive).content in set } }
    /** ChatGPT F05: one of a fixed set of whole numbers. */
    fun intOf(vararg values: Long): Spec { val set = values.toSet(); return Spec { e -> int(Long.MIN_VALUE).ok(e) && (e as JsonPrimitive).longOrNull in set } }
    /** ChatGPT F05: a finite number at least [min]. */
    fun numMin(min: Double) = Spec { e -> num.ok(e) && (e as JsonPrimitive).doubleOrNull!! >= min }
    fun nullable(s: Spec) = Spec { e -> e is JsonNull || s.ok(e) }
    fun arr(s: Spec, max: Int = 10_000) = Spec { e -> e is JsonArray && e.size <= max && e.all { s.ok(it) } }
    /** An object with string keys and values of [s] (e.g. perk levels, owned cards). */
    fun map(s: Spec) = Spec { e -> e is JsonObject && e.values.all { s.ok(it) } }
    /** Exactly these keys, each of its spec. */
    fun obj(vararg fields: Pair<String, Spec>): Spec {
        val m = fields.toMap()
        return Spec { e -> e is JsonObject && e.keys == m.keys && m.all { (k, s) -> s.ok(e[k]) } }
    }

    /** The version of a section object ("v"), or null when it has none. */
    fun version(e: JsonElement?): Long? = ((e as? JsonObject)?.get("v") as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    /**
     * A reader's view of [sec] (a row's `sec` object): [known] = name -> (version, shape) this reader knows. Unknown names
     * are left out (never shown generically); a known one with another version or a failing shape is in [Sections.hidden].
     * Null when [sec] is not an object or a section is not an object with a version (refused whole).
     */
    fun sections(sec: JsonElement?, known: Map<String, Pair<Int, Spec>>): Sections? {
        val o = sec as? JsonObject ?: return null
        val shown = LinkedHashMap<String, JsonObject>()
        val hidden = LinkedHashSet<String>()
        for ((name, body) in o) {
            if (body !is JsonObject || version(body) == null) return null
            val (v, spec) = known[name] ?: continue
            if (version(body) == v.toLong() && spec.ok(body)) shown[name] = body else hidden += name
        }
        return Sections(shown, hidden)
    }

    data class Sections(val shown: Map<String, JsonObject>, val hidden: Set<String>)
}
