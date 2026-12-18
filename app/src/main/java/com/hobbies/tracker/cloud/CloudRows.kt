package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.ProgressFields
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * B04b: titles and logs as rows of the online profile, and back. Pure (no Android).
 * - Fields the online profile has but this app version doesn't know are kept in `extra` and sent back unchanged
 *   (e.g. Claude's `opId` on older apps, or fields a newer web version adds). Nothing is lost by a round trip.
 * - The phone's own `extra` column itself never appears online.
 */
object CloudRows {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }
    // B17/B18: "quote", "shelf" and "favorite" are only written once set, so it is added by name (a quote online is a known field, never "extra").
    private val itemKeys: Set<String> by lazy { json.encodeToJsonElement(Item.serializer(), Item(title = "", type = com.hobbies.tracker.data.MediaType.GAME, moment = com.hobbies.tracker.data.Moment.DECK)).jsonObject.keys + "quote" + "shelf" + "favorite" + "length" + "tags" + IMPORT_KEYS }
    /** P7-08 (D351): the title's import marker, known only as text (written only once set, like the quote). */
    private val IMPORT_KEYS = setOf("importId", "importBase")
    private val logKeys: Set<String> by lazy { json.encodeToJsonElement(LogEntry.serializer(), LogEntry(itemId = 0, moment = com.hobbies.tracker.data.Moment.DECK, type = com.hobbies.tracker.data.MediaType.GAME, minutes = 0, units = 0.0, kind = "PLUS")).jsonObject.keys }

    private fun withExtra(known: JsonObject, extra: String?): JsonObject {
        val e = extra?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return JsonObject(known - "extra")
        return JsonObject(e + (known - "extra"))
    }

    private fun extraOf(o: JsonObject, known: Set<String>): String? {
        val unknown = o.filterKeys { it !in known && it != "extra" }
        return if (unknown.isEmpty()) null else JsonObject(unknown).toString()
    }

    fun item(i: Item): JsonObject = withExtra(json.encodeToJsonElement(Item.serializer(), i).jsonObject, i.extra)

    fun log(l: LogEntry): JsonObject {
        val o = withExtra(json.encodeToJsonElement(LogEntry.serializer(), l).jsonObject, l.extra)
        // Logs without an operation id are sent without the field (as before B04b), so nothing changes for them online.
        return if (l.opId == null) JsonObject(o - "opId") else o
    }

    /**
     * P4-06 (D126): the number of a title or session row, or null when the row must be set aside (counted, never read as
     * another title). The id must be canonical safe digits; a live row's own "id" field, when present, must name the same
     * number; a live session's "itemId" must be a safe number too. Deleted rows only need a safe id.
     */
    fun rowNumber(kind: String, id: String, data: JsonElement, deleted: Boolean): Long? {
        val n = Ids.number(id) ?: return null
        if (deleted || kind !in setOf("item", "log")) return n
        val o = data as? JsonObject ?: return n
        fun same(e: JsonElement?): Boolean = e == null || e is JsonNull || (e is JsonPrimitive && Ids.number(e.content) == n)
        if (!same(o["id"])) return null
        if (kind == "log") {
            val item = o["itemId"]
            if (item != null && item !is JsonNull && (item !is JsonPrimitive || Ids.number(item.content) == null)) return null
        }
        return n
    }

    /**
     * P7-05a3 closeout F06 (D455): a row's own `"id": null` is the same as no `id` field (as on the server, the web and in
     * Claude, which all read a row by its key). It is left out before decoding, so the title or session is read by its key
     * instead of being unreadable. Only this one field. A stored `null` online is never rewritten by a merge from here
     * (a merge sends the stored base's own `id` back unchanged); a full replace (+1, Finish) writes the title's own number.
     */
    private fun withoutNullId(o: JsonObject): JsonObject = if (o["id"] is JsonNull) JsonObject(o - "id") else o

    /**
     * D455: a live session row that names no title (`itemId` missing or JSON null). The web and Claude list it under "a
     * deleted title"; this phone can't keep a session without a title, so it sets it aside like a session whose title isn't
     * here: read again on every sync, never taken, written or deleted from here, except by an explicit "Replace my online
     * profile" (as for any orphan session; the server keeps an archive). [logOf] stays null for it.
     */
    fun sessionWithoutTitle(kind: String, data: JsonElement): Boolean =
        kind == "log" && (data as? JsonObject)?.let { it["itemId"] == null || it["itemId"] is JsonNull } == true

    /** A row's data as a title; null when it can't be read (counted and retried, never silently skipped). */
    fun itemOf(e: JsonElement, id: Long): Item? = runCatching {
        val o = withoutNullId(e.jsonObject)
        // B22: "tags" is known only as text. A row whose "tags" is something else (another client's list, say) keeps it as
        // an unknown field, sent back unchanged, instead of making the whole title unreadable.
        fun text(k: String) = o[k].let { v -> v == null || v is JsonNull || (v is JsonPrimitive && v.isString) }
        // P7-08: the same for the import marker; a marker that isn't text is kept as an unknown field, sent back unchanged,
        // and the title stays dormant for good (Imports.isImported sees it in `extra`: fail closed, it never pays).
        // Review fix F1: a text marker that isn't a whole, valid one (damaged online, or a newer marker version) is kept
        // the same way, so every backup of this phone still passes its check (it accepts no broken marker on a title).
        val markOk = IMPORT_KEYS.all(::text) && com.hobbies.tracker.importx.Imports.markerOk(
            com.hobbies.tracker.data.Item(title = "", type = com.hobbies.tracker.data.MediaType.MANGA, moment = com.hobbies.tracker.data.Moment.QUICK,
                importId = (o["importId"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                importBase = (o["importBase"] as? JsonPrimitive)?.takeIf { it.isString }?.content))
        val odd = ((listOf("tags") + IMPORT_KEYS).filterNot(::text) + if (markOk) emptyList() else IMPORT_KEYS.filter { o[it] != null && o[it] !is JsonNull }).toSet()
        val known = itemKeys - odd
        val data = JsonObject(o - "extra" - odd)
        json.decodeFromJsonElement(Item.serializer(), JsonObject(data)).copy(id = id, extra = extraOf(o, known))
    }.getOrNull()

    fun logOf(e: JsonElement, id: Long): LogEntry? = runCatching {
        val o = withoutNullId(e.jsonObject)
        json.decodeFromJsonElement(LogEntry.serializer(), JsonObject(o - "extra")).copy(id = id, extra = extraOf(o, logKeys))
    }.getOrNull()

    /**
     * The phone's version of a row after a newer online version arrived: the online version, plus the fields this phone
     * changed since it last saw the row ([base]) and hasn't sent yet. With [keepProgress] false the progress fields always
     * come from online (used once every progress operation of the title has been confirmed).
     */
    fun rebase(local: JsonObject, base: JsonObject?, remote: JsonObject, keepProgress: Boolean = true): JsonObject {
        if (base == null) return remote
        val out = remote.toMutableMap()
        for ((k, v) in local) {
            if (k == "id" || k == "extra") continue
            if (!keepProgress && k in ProgressFields.NAMES) continue
            if (!same(base[k] ?: JsonNull, v)) out[k] = v
        }
        return JsonObject(out)
    }

    /** The fields of [local] that differ from [base] (what a merge write sends). */
    fun changed(local: JsonObject, base: JsonObject?, skipProgress: Boolean): JsonObject =
        JsonObject(local.filter { (k, v) -> k != "id" && (base == null || !same(base[k] ?: JsonNull, v)) && !(skipProgress && k in ProgressFields.NAMES) })

    /**
     * The same JSON value, ignoring how numbers are written and the order of keys (the database stores JSON in its own
     * form: 5.0 may come back as 5.0 or 5, 1.0E-5 as 0.00001).
     */
    fun same(a: JsonElement, b: JsonElement): Boolean = canon(a) == canon(b)

    /**
     * B19 final closeout (B04b read-back diagnostics): where two JSON values differ after [canon], as paths such as
     * "gold", "summary.hp", "claimed (273 vs 274 entries)" or "claimed[12]". Only names and sizes, never values, unless
     * [values] (test builds) asks for them. At most [max] paths. Empty when they are the same.
     */
    fun diffPaths(a: JsonElement, b: JsonElement, max: Int = 12, values: Boolean = false): List<String> {
        val out = mutableListOf<String>()
        fun show(e: JsonElement?) = if (e == null) "(missing)" else e.toString().take(80)
        // Walks the values as sent (canon only to compare), so test builds show "10", not "1E+1".
        fun walk(x: JsonElement?, y: JsonElement?, path: String) {
            if (out.size >= max) return
            val cx = x?.let { canon(it) }; val cy = y?.let { canon(it) }
            if (cx == cy) return
            val here = path.ifEmpty { "(whole value)" }
            when {
                cx is JsonObject && cy is JsonObject -> (cx.keys + cy.keys).sorted().forEach { k -> walk((x as JsonObject)[k], (y as JsonObject)[k], if (path.isEmpty()) k else "$path.$k") }
                cx is kotlinx.serialization.json.JsonArray && cy is kotlinx.serialization.json.JsonArray -> {
                    if (cx.size != cy.size) out += "$here (${cx.size} vs ${cy.size} entries)" + if (values) ": only in one: " + show(kotlinx.serialization.json.JsonArray((cx - cy.toSet()) + (cy - cx.toSet()))) else ""
                    else cx.indices.forEach { i -> walk((x as kotlinx.serialization.json.JsonArray)[i], (y as kotlinx.serialization.json.JsonArray)[i], "$path[$i]") }
                }
                else -> out += here + if (values) ": ${show(x)} vs ${show(y)}" else " (${kind(cx)} vs ${kind(cy)})"
            }
        }
        walk(a, b, "")
        return out
    }

    private fun kind(e: JsonElement?): String = when (e) {
        null -> "missing"; JsonNull -> "null"; is JsonObject -> "object"; is kotlinx.serialization.json.JsonArray -> "list"
        is JsonPrimitive -> if (e.isString) "text" else if (e.content == "true" || e.content == "false") "yes/no" else "number"
    }

    fun canon(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { canon(it.value) })
        is kotlinx.serialization.json.JsonArray -> kotlinx.serialization.json.JsonArray(e.map { canon(it) })
        JsonNull -> JsonNull
        is JsonPrimitive -> if (e.isString || e.content == "true" || e.content == "false") e
            else e.content.toBigDecimalOrNull()?.let { JsonPrimitive(it.stripTrailingZeros()) } ?: e
    }

    /** What a log fingerprint is made of: the log as this app reads and writes it (never the database's own spelling). */
    fun logHash(data: JsonElement, id: Long): Int? = logOf(data, id)?.let { fingerprint(log(it)) }

    fun fingerprint(e: JsonElement): Int = e.toString().hashCode()

    fun prim(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is Number -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        else -> JsonPrimitive(v.toString())
    }
}
