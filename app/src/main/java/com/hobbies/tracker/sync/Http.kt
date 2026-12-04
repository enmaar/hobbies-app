package com.hobbies.tracker.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class HttpError(val code: Int, val body: String) : Exception("HTTP $code")

/** A tiny HTTP helper for the app links. */
internal object Http {
    val json = Json { ignoreUnknownKeys = true }
    private const val UA = "HobbyTracker/1.0 (personal Android app)"

    data class Response(val code: Int, val body: String, val headers: Map<String, List<String>>)

    fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        contentType: String = "application/json",
        followRedirects: Boolean = true,
    ): Response {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 20_000
            requestMethod = method
            instanceFollowRedirects = followRedirects
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", contentType)
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code in 200..399) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: ""
            return Response(code, text, c.headerFields.filterKeys { it != null })
        } finally { c.disconnect() }
    }

    fun getJson(url: String, headers: Map<String, String> = emptyMap()): JsonElement {
        val r = request(url, headers = headers)
        if (r.code !in 200..299) throw HttpError(r.code, r.body)
        return json.parseToJsonElement(r.body.ifBlank { "{}" })
    }

    fun postJson(url: String, body: String, headers: Map<String, String> = emptyMap()): Response =
        request(url, "POST", headers, body)

    fun form(vararg pairs: Pair<String, String>) = pairs.joinToString("&") { (k, v) -> "${enc(k)}=${enc(v)}" }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}

internal val JsonElement.obj: JsonObject? get() = this as? JsonObject
internal val JsonElement.arr: JsonArray? get() = this as? JsonArray
internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it.isNotBlank() }
internal fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.intOrNull ?: it.doubleOrNull?.toInt() }
internal fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull
internal fun JsonObject.o(k: String): JsonObject? = this[k] as? JsonObject
internal fun JsonObject.a(k: String): JsonArray? = this[k] as? JsonArray

/** Matches titles that are written a little differently ("GTA VI" vs "Grand Theft Auto VI™"). */
object Match {
    private val roman = mapOf("ii" to "2", "iii" to "3", "iv" to "4", "vi" to "6", "vii" to "7", "viii" to "8", "ix" to "9")

    fun tokens(t: String): List<String> = t.lowercase()
        .replace("&", " and ")
        .replace(Regex("[™®©:’'`.,!?()\\[\\]{}\\-–—_/+]"), " ")
        .split(Regex("\\s+")).filter { it.isNotBlank() }
        .map { roman[it] ?: it }
        .filter { it !in setOf("the", "a", "an", "edition", "remastered", "ps4", "ps5", "deluxe") }

    fun compact(t: String) = tokens(t).joinToString("")

    fun score(a: String, b: String): Double {
        val ca = compact(a); val cb = compact(b)
        if (ca.isEmpty() || cb.isEmpty()) return 0.0
        if (ca == cb) return 1.0
        if (minOf(ca.length, cb.length) >= 5 && (ca.contains(cb) || cb.contains(ca))) return 0.88
        val ta = tokens(a).toSet(); val tb = tokens(b).toSet()
        val inter = ta.intersect(tb).size.toDouble()
        return inter / (ta.union(tb).size.coerceAtLeast(1))
    }

    fun <T> best(title: String, candidates: List<T>, min: Double = 0.75, names: (T) -> List<String>): T? =
        candidates.map { c -> c to names(c).maxOfOrNull { score(title, it) }.let { it ?: 0.0 } }
            .filter { it.second >= min }.maxByOrNull { it.second }?.first
}
