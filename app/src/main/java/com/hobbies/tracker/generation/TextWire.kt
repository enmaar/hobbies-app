package com.hobbies.tracker.generation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What a text job asks for: a recipe name ([kind]) and a few small text fields. The gateway's recipe decides the rest. */
data class TextBrief(val kind: String, val fields: Map<String, String>, val v: Int = 1) {
    /** D668: never the field values (a title) in a log line or an error text. */
    override fun toString() = "TextBrief($kind, ${fields.size} fields)"
}

/** The text a DELIVERED v2 answer carries. [body] is the text itself; [sha256] and [bytes] are of its UTF-8 bytes. */
data class GenText(val sha256: String, val bytes: Long, val mime: String, val body: String, val provider: String?, val model: String?, val promptVersion: Int?) {
    override fun toString() = "GenText(${sha256.take(12)}, $bytes bytes)"
}

/**
 * P5-PICb2 (D661-D663, design master-kit/reports/P5-PICb2_design.md §2-§3): wire format 2 of the generation queue. A v2
 * batch is v2 as a whole: every job has the 15 fields of version 1 ([GenWire]) plus a `brief`, every result the 8 fields
 * of version 1 plus `text`. Version 1 (pictures without a brief) is untouched. The gateway side is finance/recipes.mjs +
 * finance/product.mjs; the golden fixtures in finance/fixtures/p5-picb2/ are read by both sides' tests.
 *
 * The brief is bound to the money key (D662): a brief job's target asset IS its brief ([target]), so one logical key
 * names exactly one question. Strict, never coercing, one bad job or result refuses the whole batch. A refusal reason
 * never repeats a brief's value (D668: a title leaves the phone only inside the request itself).
 */
object TextWire {
    const val WIRE = 2
    /** The largest text result, in UTF-8 bytes (finance/recipes.mjs MAX_TEXT). */
    const val MAX_TEXT = 98_304
    /** At most this many brief jobs in one batch; the phone's queue sends one per request. */
    const val MAX_TEXT_JOBS = 4
    const val MIME = "application/json"
    const val MAX_FIELDS = 12
    const val MAX_VALUE = 2000
    const val MAX_TOTAL = 6000
    private val KIND = Regex("^[a-z]{2,16}$")
    private val NAME = Regex("^[a-z][a-zA-Z0-9]{0,23}$")

    /** Well-formed UTF-16 (no lone surrogate) without control characters: the same rule as the gateway's. */
    internal fun cleanText(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.code <= 0x1f || c.code == 0x7f -> return false
                c.isHighSurrogate() -> { if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return false; i++ }
                c.isLowSurrogate() -> return false
            }
            i++
        }
        return true
    }

    /** Why a brief can't travel, or null: the wire grammar (which kinds and fields exist is the gateway's recipe table). */
    fun briefProblem(b: TextBrief): String? = when {
        !KIND.matches(b.kind) -> "bad brief kind"
        b.v != 1 -> "unsupported brief version"
        b.fields.isEmpty() || b.fields.size > MAX_FIELDS -> "bad number of brief fields"
        b.fields.keys.any { !NAME.matches(it) } -> "bad brief field name"
        b.fields.values.any { it.isEmpty() || it.length > MAX_VALUE || !cleanText(it) } -> "bad brief value"
        b.fields.values.sumOf { it.length } > MAX_TOTAL -> "brief too long"
        else -> null
    }

    val MEDIA = setOf("game", "anime", "manga", "series", "audiobook", "book", "film")

    /**
     * Review B-F1 + closeout F08: exactly what the gateway's recipe table (finance/recipes.mjs `fieldsProblem`) asks of a
     * brief. A brief that fails here would be refused by the gateway with its whole request, so it is never planned and a
     * batch carrying one is refused at parse. A kind with no recipe is refused too (the same as the gateway's
     * "unknown brief kind"); the shared negative fixture finance/fixtures/p5-picb2/bad-briefs.json pins both sides.
     */
    fun recipeProblem(b: TextBrief): String? {
        val f = b.fields
        val title = { (f["title"]?.length ?: 0) in 1..200 && f["media"] in MEDIA }
        return when (b.kind) {
            "cardlist" -> if (f.keys == setOf("title", "media") && title()) null else "cardlist takes a title (at most 200 characters) and a known media type"
            "cardcheck" -> if (f.keys == setOf("title", "media", "draftKey", "draftSha") && title() && GenRules.SHA.matches(f.getValue("draftSha")) &&
                DRAFT_KEY.matches(f.getValue("draftKey"))) null else "cardcheck takes title, media, draftKey (the draft's try-1 key) and draftSha"
            "story" -> storyProblem(f)
            else -> "unknown brief kind"
        }
    }

    /** P6-01b (D695): the story recipe's fact kinds (StoryRules.FACT_KINDS, finance/recipes.mjs STORY_FACT_KINDS). */
    val STORY_FACT_KINDS = setOf("character", "place", "faction", "magic", "artifact", "mystery", "event")
    private val STORY_FACT = Regex("^(fact_[0-9a-f]{32}) (${STORY_FACT_KINDS.joinToString("|")}) (\\S.{0,239})$")
    private val STORY_REACH = Regex("^(none|[0-9]{1,9}\\.[0-9]{3})$")
    /** Review A-2: characters the two regex engines read differently (C1 controls, the BOM) are refused on both sides. */
    private val STORY_ODD = Regex("[\\u0080-\\u009f\\ufeff]")
    private val FACT_FIELD = Regex("^f[0-9]{1,2}$")
    private val STORY_BEAT = Regex("^[1-9][0-9]{0,5}$")

    /** The parts of a story brief's fact field `f<N>` (id, kind, text), or null (finance/recipes.mjs `storyFact`). */
    fun storyFact(v: String): Triple<String, String, String>? = STORY_FACT.matchEntire(v)?.let {
        val text = it.groupValues[3]
        if (text.first().isWhitespace() || text.endsWith(' ') || "  " in text || STORY_ODD.containsMatchIn(text)) null else Triple(it.groupValues[1], it.groupValues[2], text)
    }

    /**
     * P6-01b (D695, exactly finance/recipes.mjs RECIPES.story.fieldsProblem): `arc` main|side, `beat` 1-999999, `form`
     * chapter|panels, `reach` none or a number with 3 decimals, then `f1`..`fN` (N 0-6, no gaps) each `<fact id> <kind> <text>`
     * with distinct fact ids. Everything is built from the node alone (D598).
     */
    private fun storyProblem(f: Map<String, String>): String? {
        val facts = f.keys.filter { FACT_FIELD.matches(it) }.sortedBy { it.drop(1).toInt() }
        val bad = "story takes arc, beat, form, reach and f1..f6 facts"
        if (f.keys != setOf("arc", "beat", "form", "reach") + facts || facts.size > 6 || facts != (1..facts.size).map { "f$it" }) return bad
        if (f["arc"] !in setOf("main", "side") || !STORY_BEAT.matches(f.getValue("beat")) || f["form"] !in setOf("chapter", "panels") ||
            !STORY_REACH.matches(f.getValue("reach"))) return bad
        val parsed = facts.map { storyFact(f.getValue(it)) ?: return bad }
        return if (parsed.map { it.first }.toSet().size != parsed.size) bad else null
    }
    /**
     * finance/recipes.mjs DRAFT_REF_RX (closeout F02): a check names its draft by the CANONICAL reference, the card list's
     * try-1 key, whichever try delivered it; so one draft (and one question about it) always has one spending key.
     */
    val DRAFT_KEY = Regex("^gen:cardlist:(b\\.[0-9a-f]{40}):[0-9a-f]{16}:(h[0-9a-f]{24}):[0-9]{1,6}:[0-9]{1,6}:[a-z0-9-]{1,32}:t1#[0-9]{1,6}$")
    private val DRAFT_KEY_ANY = Regex("^(gen:cardlist:b\\.[0-9a-f]{40}:[0-9a-f]{16}:h[0-9a-f]{24}:[0-9]{1,6}:[0-9]{1,6}:[a-z0-9-]{1,32}:)t[12](#[0-9]{1,6})$")
    /** The canonical draft reference of a card list key of either try (recipes.mjs `draftRef`), or null. */
    fun draftRef(key: String): String? = DRAFT_KEY_ANY.matchEntire(key)?.let { it.groupValues[1] + "t1" + it.groupValues[2] }
    /** D666/D668: a brief job's entitlement is an opaque id (a short prefix and a hash), never a readable title. */
    val ENTITLEMENT = Regex("^[a-z]{2,12}:[0-9a-f]{16,64}$")

    /** sha256 of the brief's canonical text (kind, version, every field in name order): exactly recipes.mjs `briefHash`. */
    fun briefHash(b: TextBrief): String =
        GenKeys.sha256Hex("hobbies-brief:v1\n${b.kind}\n${b.v}\n" + b.fields.keys.sorted().joinToString("") { "$it=${b.fields.getValue(it)}\n" })

    /** D662: the target asset of a brief job: 40 hex of its brief's hash. */
    fun target(b: TextBrief): String = "b." + briefHash(b).take(40)

    /** A brief job on the wire: the money job ([job], whose category is the brief's kind and whose target is the brief) and its brief. */
    data class Job(val job: GenJob, val brief: TextBrief)
    data class Batch(val app: String, val history: String, val jobs: List<Job>)
    /** A v2 result: the v1 part ([base], its picture slot empty for a text job) and the text. */
    data class Result(val base: GenResult, val text: GenText?)

    private fun bound(j: Job): String? = briefProblem(j.brief)
        ?: recipeProblem(j.brief)   // closeout F08: the recipe's own fields, the same on both sides
        ?: (if (j.job.category != j.brief.kind) "the category is not the brief's kind" else null)
        ?: (if (j.job.targetAsset != target(j.brief)) "the target is not this brief" else null)
        ?: (if (!ENTITLEMENT.matches(j.job.entitlementRef)) "a brief job's entitlement is an opaque id" else null)

    fun jobBatch(app: String, history: String, jobs: List<Job>): String {
        require(app in GenRules.APPS) { "unknown app" }
        require(GenRules.HISTORY.matches(history)) { "bad history" }
        require(jobs.all { it.job.history == history }) { "a job from another save history" }
        require(jobs.size <= MAX_TEXT_JOBS) { "at most $MAX_TEXT_JOBS brief jobs a batch" }
        jobs.forEach { j -> bound(j)?.let { throw IllegalArgumentException(it) } }
        return buildJsonObject {
            put("formatVersion", WIRE)
            put("kind", "hobbies-gen-jobs")
            put("app", app)
            put("history", history)
            put("jobs", buildJsonArray {
                for ((j, b) in jobs) add(buildJsonObject {
                    put("jobId", j.jobId); put("logicalKey", j.logicalKey); put("category", j.category); put("targetAsset", j.targetAsset)
                    put("targetVersion", j.targetVersion); put("entitlementRef", j.entitlementRef); put("history", j.history)
                    put("identityVersion", j.identityVersion); put("canonVersion", j.canonVersion); put("profile", j.profile)
                    put("ordinal", j.ordinal); put("privacy", j.privacy.name); put("route", j.route); put("priority", GenRules.wirePriority(j.priority))
                    put("attempt", j.attempt)
                    put("brief", buildJsonObject {
                        put("kind", b.kind); put("v", b.v)
                        put("fields", buildJsonObject { for (k in b.fields.keys.sorted()) put(k, b.fields.getValue(k)) })
                    })
                })
            })
        }.toString()
    }

    /** Reads a v2 job batch exactly as the gateway does (the in-app mock gateway and the tests). */
    fun parseJobBatch(text: String, now: Long = 0L): GenWire.Parsed<Batch> = try {
        with(GenWire) {
            val root = Json.parseToJsonElement(text) as? JsonObject ?: throw GenWire.Bad("not a JSON object")
            if (root.keys != setOf("formatVersion", "kind", "app", "history", "jobs")) throw GenWire.Bad("unexpected fields")
            if (root.long("formatVersion", "batch") != WIRE.toLong() || root.str("kind", "batch") != "hobbies-gen-jobs") throw GenWire.Bad("unsupported format")
            val app = root.str("app", "batch"); if (app !in GenRules.APPS) throw GenWire.Bad("unknown app")
            val history = root.str("history", "batch"); if (!GenRules.HISTORY.matches(history)) throw GenWire.Bad("bad history")
            val arr = root["jobs"] as? JsonArray ?: throw GenWire.Bad("jobs is not a list")
            if (arr.size > MAX_TEXT_JOBS) throw GenWire.Bad("at most $MAX_TEXT_JOBS brief jobs a batch")
            val seen = HashSet<String>()
            val jobs = arr.mapIndexed { i, e ->
                val w = "job $i"
                val o = e as? JsonObject ?: throw GenWire.Bad("$w is not an object")
                if (o.keys != GenWire.JOB_FIELDS.toSet() + "brief") throw GenWire.Bad("$w has missing or extra fields")
                val j = GenWire.job(o, w, history, now)
                val bo = o["brief"] as? JsonObject ?: throw GenWire.Bad("$w: brief is not an object")
                if (bo.keys != setOf("kind", "v", "fields")) throw GenWire.Bad("$w: brief has missing or extra fields")
                val fo = bo["fields"] as? JsonObject ?: throw GenWire.Bad("$w: brief fields is not an object")
                val brief = TextBrief(bo.str("kind", w), fo.keys.associateWith { fo.str(it, w) }, bo.int("v", w))
                val job = Job(j, brief)
                bound(job)?.let { throw GenWire.Bad("$w: $it") }
                if (!seen.add(j.jobId) || !seen.add(j.logicalKey)) throw GenWire.Bad("duplicate job")
                job
            }
            GenWire.Parsed.Ok(Batch(app, history, jobs))
        }
    } catch (b: GenWire.Bad) { GenWire.Parsed.Rejected(b.message ?: "bad batch") } catch (e: Exception) { GenWire.Parsed.Rejected("not valid JSON") }

    /** Why a delivered text can't be accepted, or null: its size and checksum are recomputed from the body itself. */
    fun textProblem(t: GenText): String? {
        if (!GenRules.SHA.matches(t.sha256)) return "bad checksum"
        if (t.mime != MIME) return "type not allowed"
        if (t.body.isEmpty() || !wellFormed(t.body)) return "not well-formed text"
        val raw = t.body.toByteArray(Charsets.UTF_8)
        if (raw.size > MAX_TEXT || raw.size.toLong() != t.bytes) return "size does not match"
        if (HttpGenGateway.sha256Hex(raw) != t.sha256) return "checksum does not match"
        return null
    }

    private fun wellFormed(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate()) { if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return false; i++ } else if (c.isLowSurrogate()) return false
            i++
        }
        return true
    }

    /** Reads the gateway's v2 result batch. Every result must answer a job of [asked] by its id AND logical key. */
    fun parseResults(text: String, asked: Map<String, String>): GenWire.Parsed<List<Result>> = try {
        with(GenWire) {
            val root = Json.parseToJsonElement(text) as? JsonObject ?: throw GenWire.Bad("not a JSON object")
            if (root.keys != setOf("formatVersion", "kind", "results")) throw GenWire.Bad("unexpected fields")
            if (root.long("formatVersion", "results") != WIRE.toLong() || root.str("kind", "results") != "hobbies-gen-results") throw GenWire.Bad("unsupported format")
            val arr = root["results"] as? JsonArray ?: throw GenWire.Bad("results is not a list")
            val seen = HashSet<String>()
            GenWire.Parsed.Ok(arr.mapIndexed { i, e ->
                val w = "result $i"
                val base = GenWire.result(e, i, asked, text = true)
                if (!seen.add(base.jobId)) throw GenWire.Bad("two results for one job")
                val t = when (val x = (e as JsonObject)["text"]) {
                    is JsonNull -> null
                    is JsonObject -> {
                        if (x.keys != setOf("sha256", "bytes", "mime", "body", "provider", "model", "promptVersion")) throw GenWire.Bad("$w: text has missing or extra fields")
                        GenText(x.str("sha256", w), x.long("bytes", w), x.str("mime", w), x.str("body", w), x.strOrNull("provider", w), x.strOrNull("model", w), x.intOrNull("promptVersion", w))
                    }
                    else -> throw GenWire.Bad("$w: text is not an object")
                }
                if (base.answer == GenAnswer.DELIVERED && (base.asset == null) == (t == null)) throw GenWire.Bad("$w: a delivered result carries exactly one of a picture and a text")
                if (base.answer != GenAnswer.DELIVERED && t != null) throw GenWire.Bad("$w: only a delivered result carries a text")
                if (t != null) textProblem(t)?.let { throw GenWire.Bad("$w: the text was refused: $it") }
                Result(base, t)
            })
        }
    } catch (b: GenWire.Bad) { GenWire.Parsed.Rejected(b.message ?: "bad results") } catch (e: Exception) { GenWire.Parsed.Rejected("not valid JSON") }

    /** The v2 result batch text (the in-app mock gateway answers with it, so the phone always goes through the parser). */
    fun resultBatch(results: List<Result>): String = buildJsonObject {
        put("formatVersion", WIRE)
        put("kind", "hobbies-gen-results")
        put("results", buildJsonArray {
            for ((r, t) in results) add(buildJsonObject {
                put("jobId", r.jobId); put("logicalKey", r.logicalKey); put("answer", r.answer.name)
                put("reason", r.reason); put("charged", r.charged); put("intent", r.intent)
                put("asset", JsonNull)
                put("receipt", r.receipt?.let { x -> buildJsonObject { put("journalSeq", x.journalSeq); put("spentCents", x.spentCents) } } ?: JsonNull)
                put("text", t?.let { x -> buildJsonObject {
                    put("sha256", x.sha256); put("bytes", x.bytes); put("mime", x.mime); put("body", x.body)
                    put("provider", x.provider); put("model", x.model); put("promptVersion", x.promptVersion)
                } } ?: JsonNull)
            })
        })
    }.toString()
}
