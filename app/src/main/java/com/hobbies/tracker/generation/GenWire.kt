package com.hobbies.tracker.generation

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
 * P4-13a (D154): the generation queue's wire format, version 1 (the phone writes JOB batches, the gateway answers with
 * RESULT batches). The gateway side is finance/product.mjs; the golden fixtures in finance/fixtures/p4-13/ are read by
 * both sides' tests, so the two can't drift apart.
 *
 * Strict, never coercing (as the library manifest, P4-11 closeout fix 2): exact field sets, JSON strings for strings,
 * JSON integers for numbers, known enum values only. One bad result refuses the whole batch (nothing half-applied).
 */
object GenWire {
    /** The most jobs one batch may carry (the gateway refuses more); the queue sends bigger work in several batches. */
    const val MAX_JOBS = 500
    val JOB_FIELDS = listOf("jobId", "logicalKey", "category", "targetAsset", "targetVersion", "entitlementRef", "history",
        "identityVersion", "canonVersion", "profile", "ordinal", "privacy", "route", "priority", "attempt")
    val RESULT_FIELDS = setOf("jobId", "logicalKey", "answer", "reason", "charged", "intent", "asset", "receipt")
    val ASSET_FIELDS = setOf("sha256", "bytes", "mime", "width", "height", "source", "provider", "model", "promptVersion")
    val RECEIPT_FIELDS = setOf("journalSeq", "spentCents")
    private val MIMES = setOf("image/png", "image/webp", "image/jpeg")

    /** The job batch for [jobs] (each on its current try). Jobs from another history are never put in one batch. */
    fun jobBatch(app: String, history: String, jobs: List<GenJob>): String {
        require(app in GenRules.APPS) { "unknown app" }
        require(GenRules.HISTORY.matches(history)) { "bad history" }
        require(jobs.all { it.history == history }) { "a job from another save history" }
        require(jobs.size <= MAX_JOBS) { "at most $MAX_JOBS jobs a batch" }
        val o = buildJsonObject {
            put("formatVersion", GenRules.WIRE)
            put("kind", "hobbies-gen-jobs")
            put("app", app)
            put("history", history)
            put("jobs", buildJsonArray {
                for (j in jobs) add(buildJsonObject {
                    put("jobId", j.jobId); put("logicalKey", j.logicalKey); put("category", j.category); put("targetAsset", j.targetAsset)
                    put("targetVersion", j.targetVersion); put("entitlementRef", j.entitlementRef); put("history", j.history)
                    put("identityVersion", j.identityVersion); put("canonVersion", j.canonVersion); put("profile", j.profile)
                    put("ordinal", j.ordinal); put("privacy", j.privacy.name); put("route", j.route); put("priority", GenRules.wirePriority(j.priority))
                    put("attempt", j.attempt)
                })
            })
        }
        return o.toString()
    }

    sealed interface Parsed<out T> {
        data class Ok<T>(val value: T) : Parsed<T>
        data class Rejected(val reason: String) : Parsed<Nothing>
    }

    /** The value, or null when the text was refused. */
    fun <T> Parsed<T>.okOrNull(): T? = when (this) { is Parsed.Ok -> value; is Parsed.Rejected -> null }

    internal class Bad(msg: String) : Exception(msg)
    private val INT = Regex("^-?(0|[1-9][0-9]*)$")

    internal fun JsonObject.str(k: String, what: String): String {
        val p = this[k] as? JsonPrimitive
        if (p == null || p is JsonNull || !p.isString) throw Bad("$what: $k is not a string")
        return p.content
    }
    internal fun JsonObject.strOrNull(k: String, what: String): String? = if (this[k] is JsonNull) null else str(k, what)
    internal fun JsonObject.long(k: String, what: String): Long {
        val p = this[k] as? JsonPrimitive
        if (p == null || p is JsonNull || p.isString || !p.content.matches(INT)) throw Bad("$what: $k is not an integer")
        return p.content.toLongOrNull() ?: throw Bad("$what: $k is out of range")
    }
    internal fun JsonObject.int(k: String, what: String): Int = long(k, what).let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else throw Bad("$what: $k is out of range") }
    internal fun JsonObject.intOrNull(k: String, what: String): Int? = if (this[k] is JsonNull) null else int(k, what)
    internal fun JsonObject.bool(k: String, what: String): Boolean {
        val p = this[k] as? JsonPrimitive
        if (p == null || p is JsonNull || p.isString || (p.content != "true" && p.content != "false")) throw Bad("$what: $k is not true/false")
        return p.content == "true"
    }

    /** Reads a job batch exactly as the gateway does (used by the tests and the golden fixture). */
    data class JobBatch(val app: String, val history: String, val jobs: List<GenJob>)

    fun parseJobBatch(text: String, now: Long = 0L): Parsed<JobBatch> = try {
        val root = Json.parseToJsonElement(text) as? JsonObject ?: throw Bad("not a JSON object")
        if (root.keys != setOf("formatVersion", "kind", "app", "history", "jobs")) throw Bad("unexpected fields")
        if (root.long("formatVersion", "batch") != GenRules.WIRE.toLong() || root.str("kind", "batch") != "hobbies-gen-jobs") throw Bad("unsupported format")
        val app = root.str("app", "batch"); if (app !in GenRules.APPS) throw Bad("unknown app")
        val history = root.str("history", "batch"); if (!GenRules.HISTORY.matches(history)) throw Bad("bad history")
        val arr = root["jobs"] as? JsonArray ?: throw Bad("jobs is not a list")
        val seen = HashSet<String>()
        val jobs = arr.mapIndexed { i, e ->
            val o = e as? JsonObject ?: throw Bad("job $i is not an object")
            if (o.keys != JOB_FIELDS.toSet()) throw Bad("job $i has missing or extra fields")
            val j = job(o, "job $i", history, now)
            if (!seen.add(j.jobId) || !seen.add(j.logicalKey)) throw Bad("duplicate job")
            j
        }
        Parsed.Ok(JobBatch(app, history, jobs))
    } catch (b: Bad) { Parsed.Rejected(b.message ?: "bad batch") } catch (e: Exception) { Parsed.Rejected("not valid JSON") }

    /** One job's 15 wire fields, strictly (shared with wire v2, [TextWire], whose jobs add a brief). Throws [Bad]. */
    internal fun job(o: JsonObject, w: String, history: String, now: Long): GenJob {
            val privacy = GenPrivacy.entries.firstOrNull { it.name == o.str("privacy", w) } ?: throw Bad("$w: bad privacy")
            val j = GenJob(
                jobId = o.str("jobId", w), category = o.str("category", w), targetAsset = o.str("targetAsset", w),
                targetVersion = o.int("targetVersion", w), entitlementRef = o.str("entitlementRef", w), history = o.str("history", w),
                identityVersion = o.int("identityVersion", w), canonVersion = o.int("canonVersion", w), profile = o.str("profile", w),
                ordinal = o.int("ordinal", w), privacy = privacy, route = o.str("route", w), priority = o.int("priority", w),
                attempt = o.int("attempt", w), state = GenState.PLANNED, createdAt = now, updatedAt = now,
            )
            if (!GenRules.JOB_ID.matches(j.jobId)) throw Bad("$w: bad jobId")
            if (j.history != history) throw Bad("$w: a job from another save history")
            if (j.attempt !in 1..GenRules.MAX_ATTEMPTS) throw Bad("$w: bad attempt")
            if (j.priority !in 0..9) throw Bad("$w: bad priority")
            GenRules.problem(GenRequest(j.category, j.targetAsset, j.entitlementRef, j.identityVersion, j.canonVersion, j.profile,
                GenPrivacy.ORDINARY, j.route, j.targetVersion, j.ordinal))?.let { throw Bad("$w: $it") }
            if (o.str("logicalKey", w) != j.logicalKey) throw Bad("$w: logical key does not match the job")
        return j
    }

    /** Reads the gateway's result batch. Every result must answer a job of [asked] by its id AND logical key. */
    fun parseResults(text: String, asked: Map<String, String>): Parsed<List<GenResult>> = try {
        val root = Json.parseToJsonElement(text) as? JsonObject ?: throw Bad("not a JSON object")
        if (root.keys != setOf("formatVersion", "kind", "results")) throw Bad("unexpected fields")
        if (root.long("formatVersion", "results") != GenRules.WIRE.toLong() || root.str("kind", "results") != "hobbies-gen-results") throw Bad("unsupported format")
        val arr = root["results"] as? JsonArray ?: throw Bad("results is not a list")
        val seen = HashSet<String>()
        Parsed.Ok(arr.mapIndexed { i, e -> result(e, i, asked).also { if (!seen.add(it.jobId)) throw Bad("two results for one job") } })
    } catch (b: Bad) { Parsed.Rejected(b.message ?: "bad results") } catch (e: Exception) { Parsed.Rejected("not valid JSON") }

    /** [text] = wire v2 ([TextWire]): the result has a `text` slot too, and a delivered one may carry a text instead of a picture. */
    internal fun result(e: JsonElement, i: Int, asked: Map<String, String>, text: Boolean = false): GenResult {
        val w = "result $i"
        val o = e as? JsonObject ?: throw Bad("$w is not an object")
        if (o.keys != (if (text) RESULT_FIELDS + "text" else RESULT_FIELDS)) throw Bad("$w has missing or extra fields")
        val jobId = o.str("jobId", w); val key = o.str("logicalKey", w)
        if (asked[jobId] != key) throw Bad("$w answers a job that was not asked (or with another key)")
        val answer = GenAnswer.entries.firstOrNull { it.name == o.str("answer", w) } ?: throw Bad("$w: unknown answer")
        val intent = o.strOrNull("intent", w)
        if (intent != null && !GenRules.INTENT.matches(intent)) throw Bad("$w: bad intent")
        val asset = when (val a = o["asset"]) {
            is JsonNull -> null
            is JsonObject -> {
                if (a.keys != ASSET_FIELDS) throw Bad("$w: asset has missing or extra fields")
                GenAsset(a.str("sha256", w), a.long("bytes", w), a.str("mime", w), a.int("width", w), a.int("height", w),
                    a.str("source", w), a.strOrNull("provider", w), a.strOrNull("model", w), a.intOrNull("promptVersion", w))
            }
            else -> throw Bad("$w: asset is not an object")
        }
        val receipt = when (val r = o["receipt"]) {
            is JsonNull -> null
            is JsonObject -> { if (r.keys != RECEIPT_FIELDS) throw Bad("$w: receipt has missing or extra fields"); GenReceipt(r.long("journalSeq", w), r.long("spentCents", w)) }
            else -> throw Bad("$w: receipt is not an object")
        }
        if (answer == GenAnswer.DELIVERED && ((asset == null && !text) || receipt == null)) throw Bad("$w: a delivered result needs its picture and receipt")
        if (answer != GenAnswer.DELIVERED && asset != null) throw Bad("$w: only a delivered result carries a picture")
        return GenResult(jobId, key, answer, GenRules.safeText(o.strOrNull("reason", w)), o.bool("charged", w), intent, asset, receipt)
    }

    /** Why a delivered picture's description can't be accepted, or null (the bytes themselves are checked by the library). */
    fun assetProblem(a: GenAsset): String? = when {
        !GenRules.SHA.matches(a.sha256) -> "bad checksum"
        a.source != "gen:" + a.sha256 -> "the source is not the picture's own content address"
        a.mime !in MIMES -> "type not allowed"
        a.bytes <= 0 || a.bytes > 25L * 1024 * 1024 -> "size out of range"
        a.width !in 1..4096 || a.height !in 1..4096 -> "dimensions out of range"
        else -> null
    }

    /** The result batch text (the in-app mock gateway answers with it, so the phone always goes through the parser). */
    fun resultBatch(results: List<GenResult>): String = buildJsonObject {
        put("formatVersion", GenRules.WIRE)
        put("kind", "hobbies-gen-results")
        put("results", buildJsonArray {
            for (r in results) add(buildJsonObject {
                put("jobId", r.jobId); put("logicalKey", r.logicalKey); put("answer", r.answer.name)
                put("reason", r.reason); put("charged", r.charged); put("intent", r.intent)
                put("asset", r.asset?.let { a -> buildJsonObject {
                    put("sha256", a.sha256); put("bytes", a.bytes); put("mime", a.mime); put("width", a.width); put("height", a.height)
                    put("source", a.source); put("provider", a.provider); put("model", a.model); put("promptVersion", a.promptVersion)
                } } ?: JsonNull)
                put("receipt", r.receipt?.let { x -> buildJsonObject { put("journalSeq", x.journalSeq); put("spentCents", x.spentCents) } } ?: JsonNull)
            })
        })
    }.toString()
}
