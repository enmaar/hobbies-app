package com.hobbies.tracker.generation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * P4-13a (D154): what the phone's queue talks to. The real one is the financial gateway (finance/product.mjs behind the
 * journal); in this batch it runs only in owner-started lab runs (D154 (b)), and the always-on connection is decided
 * later with its own card. The phone only ever sends a job batch and reads a result batch ([GenWire]): asking is safe.
 */
interface GenGateway {
    /**
     * Asks about every job in [jobBatch]; answers with a result batch text in the batch's own wire version (1 = pictures,
     * [GenWire]; 2 = jobs with a brief, [TextWire], P5-PICb2). Throws [IOException] when unreachable.
     */
    suspend fun ask(jobBatch: String): String
    /** Cancels the try with [logicalKey] (never one that already delivered its picture: that is kept, never undone). */
    suspend fun cancel(logicalKey: String): Cancelled
    /** The bytes of a delivered picture, by its content address (the library's `gen:` source reads through this). */
    fun open(sha256: String): InputStream

    /**
     * P5-PICa (D303): the phone has the picture READY and copied into a backup at least once, so the server copy may go.
     * True when the gateway confirmed. Asking again is harmless. Throws [IOException] when unreachable.
     */
    suspend fun ack(logicalKey: String, sha256: String): Boolean

    /** P5-PICa (D132/D133): this month's money read-out from the gateway's last answer, or null when none is known yet. */
    fun budget(): GenBudget?

    /** P5-PICa (review B-3): a fresh read-out when the AI Workshop page opens (default: the last one). */
    suspend fun refreshBudget(): GenBudget? = budget()

    /** P5-PICa (D306): the owner's tap raises THIS month's cap to [newTotalCents] (EUR 12/15/20 only). */
    suspend fun raise(newTotalCents: Long, shownMonth: String, tapAt: Long): GenRaise
}

/**
 * P5-PICb2 (review B-F1): the gateway read the batch and refused it as malformed (nothing was booked). Still an
 * [IOException] (the picture queue treats it as before); the text queue ends that one job instead of asking forever.
 */
class RefusedBatchException(msg: String) : IOException(msg)

/** A picture's server copy is gone (acked, or past its 30 days): never "wrong bytes", never a reason to buy again (P5-PICa). */
class GoneException(msg: String = GONE) : IOException(msg) {
    companion object { const val GONE = "the server copy is gone" }
}

/**
 * P5-PICa: the month's money read-out (amounts only, D132/D133). [notice8]: the calm EUR 8 notice; [askRaise]: the month
 * is full, so the owner may be asked "Allow up to EUR N this month?" with [offers] (cents, D306: 12/15/20 above the cap).
 */
data class GenBudget(
    val month: String, val open: Boolean, val ceilingCents: Long = 0, val committedCents: Long = 0, val usableLeftCents: Long = 0,
    val notice8: Boolean = false, val askRaise: Boolean = false, val offers: List<Long> = emptyList(),
    /** Closeout F06: what the committed amount is: spent (settled), reserved (sent, not settled yet), held (being checked). */
    val spentCents: Long = 0, val reservedCents: Long = 0, val heldCents: Long = 0,
) {
    companion object {
        val OFFERS = listOf(1200L, 1500L, 2000L)
        const val NOTICE_CENTS = 800L
        const val MAX_MONTH_CENTS = 2000L
        /** D306: a tap older than this asks again. */
        const val TAP_LIMIT_MS = 10 * 60_000L
        fun offersAbove(ceiling: Long) = OFFERS.filter { it > ceiling }
    }
}

sealed interface GenRaise {
    data class Raised(val budget: GenBudget?) : GenRaise
    data class Refused(val why: String, val budget: GenBudget?) : GenRaise
}

enum class Cancelled {
    /** Nothing was booked for this try. */
    NOTHING_SENT,
    /** Cancelled; what was booked (or sent and held at its worst case) stays in the journal. */
    CANCELLED,
    /** The try already delivered its picture: not cancelled (kept, the queue stores it). */
    ALREADY_DELIVERED,
}

/** A small solid-colour PNG: the same picture as finance/product.mjs `mockPng` (same header and pixels; the zlib bytes may differ by library). */
object MockPng {
    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        fun be32(v: Long) { out.write((v ushr 24).toInt() and 0xff); out.write((v ushr 16).toInt() and 0xff); out.write((v ushr 8).toInt() and 0xff); out.write(v.toInt() and 0xff) }
        be32(data.size.toLong())
        val td = type.toByteArray(Charsets.US_ASCII) + data
        out.write(td)
        be32(CRC32().apply { update(td) }.value)
    }

    fun of(seed: String, w: Int = 64, h: Int = 64): ByteArray {
        val col = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val ihdr = ByteArray(13).also {
            it[0] = (w ushr 24).toByte(); it[1] = (w ushr 16).toByte(); it[2] = (w ushr 8).toByte(); it[3] = w.toByte()
            it[4] = (h ushr 24).toByte(); it[5] = (h ushr 16).toByte(); it[6] = (h ushr 8).toByte(); it[7] = h.toByte()
            it[8] = 8; it[9] = 2
        }
        val row = ByteArray(1 + w * 3).also { r -> for (x in 0 until w) { r[1 + x * 3] = col[0]; r[2 + x * 3] = col[1]; r[3 + x * 3] = col[2] } }
        val raw = ByteArrayOutputStream().also { o -> repeat(h) { o.write(row) } }.toByteArray()
        // zlib (deflate with header), default level: the same stream Node's deflateSync writes.
        val z = Deflater(Deflater.DEFAULT_COMPRESSION).run { setInput(raw); finish(); val buf = ByteArray(raw.size + 64); val n = deflate(buf); end(); buf.copyOf(n) }
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a))
        chunk(out, "IHDR", ihdr); chunk(out, "IDAT", z); chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }
}

/**
 * The free in-app mock gateway (Hobbies Test only, and the unit tests). It keeps the journal's promises in miniature:
 * one record per logical key (asking again answers the same, never a second "send"), a month cap with its safety
 * margin (a job that does not fit is DEFERRED, never dropped), a held try at its worst case when there was no answer,
 * no provider switch once a try is booked, a cancel that keeps what was sent, PRIVATE refused, unknown routes deferred.
 * Script steps for the NEXT sends: ok, bad_output (billed, damaged), charged_failure, free_refusal, timeout,
 * corrupt_bytes (delivered, but the stored bytes are damaged afterwards: the library's own check must catch it).
 */
class MockGenGateway(
    private val persist: Persist = Persist.Memory(),
    private val app: String = "com.hobbies.tracker.test",
    /** P5-PICa: the month and the tap age of the in-app raise are judged by this clock (the real gateway: the database's). */
    private val now: () -> Long = System::currentTimeMillis,
) : GenGateway {
    interface Persist {
        fun load(): String?
        fun save(text: String)
        fun putBytes(sha: String, b: ByteArray)
        fun bytes(sha: String): ByteArray?
        /** P5-PICa: the server copy goes after the phone's ack (D303). */
        fun deleteBytes(sha: String)
        class Memory : Persist {
            var text: String? = null
            val blobs = HashMap<String, ByteArray>()
            override fun load() = text
            override fun save(text: String) { this.text = text }
            override fun putBytes(sha: String, b: ByteArray) { blobs[sha] = b }
            override fun bytes(sha: String) = blobs[sha]
            override fun deleteBytes(sha: String) { blobs.remove(sha) }
        }
    }

    @Serializable data class Rec(val intent: String, val route: String, val outcome: String, val sha: String? = null,
                                 val spentCents: Long = 0, val heldCents: Long = 0, val seq: Long = 0,
                                 /** Closeout F05: the Brussels month the try was booked in ("" = before P5-PICa: counts now). */
                                 val month: String = "",
                                 /** P5-PICb2: a text try (wire v2): its result is a text in [sha], never a picture. */
                                 val text: Boolean = false,
                                 /** Test step corrupt_bytes on a text: every delivery of it arrives damaged (a transport fault). */
                                 val garble: Boolean = false)
    @Serializable data class State(
        val records: Map<String, Rec> = emptyMap(),
        val script: List<String> = emptyList(),
        val down: Set<String> = emptySet(),
        val ceilingCents: Long = 1000,
        val sends: Int = 0,
        val seq: Long = 1,
        val unreachable: Boolean = false,
        /** P5-PICa: the logical keys whose server copy the phone confirmed (acked); their bytes are gone from here. */
        val acked: Set<String> = emptySet(),
        /** Closeout F05: an in-app raise applies to [raisedMonth] only; every other month is back at [ceilingCents]. */
        val raisedMonth: String = "",
        val raisedCents: Long = 0,
    ) {
        val committed: Long get() = records.values.sumOf { it.spentCents + it.heldCents }
    }

    data class Route(val id: String, val category: String, val provider: String, val model: String, val worst: Long, val cost: Long, val fallback: String? = null)

    companion object {
        /** The mock routes (finance/routes.json's free routes, same ids). Worst case and billed cost in cents. */
        val ROUTES = listOf(
            Route("mock-hero", "hero", "mock-provider", "mock-image-1", 5, 4, fallback = "mock-alt-hero"),
            Route("mock-alt-hero", "hero", "mock-provider-b", "mock-image-2", 6, 5),
            Route("mock-boss", "boss", "mock-provider", "mock-image-1", 5, 4),
            Route("mock-companion", "companion", "mock-provider", "mock-image-1", 5, 4),
            Route("mock-card", "card", "mock-provider", "mock-image-1", 5, 4),
            Route("mock-world", "world", "mock-provider", "mock-image-1", 5, 4),
        )
        /** P5-PICb2: the mock text routes (finance/routes.json `mock-cardlist`, `mock-cardcheck`): category = the recipe. */
        val TEXT_ROUTES = listOf(
            Route("mock-cardlist", "cardlist", "mock-provider", "mock-text-1", 4, 3),
            Route("mock-cardcheck", "cardcheck", "mock-provider", "mock-text-1", 4, 3),
            // P6-01b (D697): the story writer's free route (finance/routes.json `mock-story`).
            Route("mock-story", "story", "mock-provider", "mock-text-1", 4, 3),
        )
        const val WRONG_KIND = "this route is not for this kind of job"
        const val ONE_TEXT = "one text request at a time; asked again"
        const val NO_DRAFT = "the draft is gone or is not this title's"
        const val DAMAGED = "the stored text is damaged"
        val TIERS = listOf("COMMON", "RARE", "VERY_RARE", "EPIC", "LEGENDARY", "DEITY")
        const val MARGIN = 100L
        val STEPS = setOf("ok", "bad_output", "charged_failure", "free_refusal", "timeout", "corrupt_bytes")
        private val json = Json { ignoreUnknownKeys = true }
    }

    private val lock = Any()
    private var st: State = persist.load()?.let { runCatching { json.decodeFromString(State.serializer(), it) }.getOrNull() } ?: State()
    val state: State get() = synchronized(lock) { st }
    private fun put(s: State) { st = s; persist.save(json.encodeToString(State.serializer(), s)) }

    fun script(vararg steps: String) = synchronized(lock) { require(steps.all { it in STEPS }); put(st.copy(script = st.script + steps)) }
    fun setDown(provider: String, down: Boolean) = synchronized(lock) { put(st.copy(down = if (down) st.down + provider else st.down - provider)) }
    /** The whole gateway unreachable (the phone's network is off): [ask] throws, nothing is booked. */
    fun setUnreachable(v: Boolean) = synchronized(lock) { put(st.copy(unreachable = v)) }
    /** P5-PICa (test): delivered pictures whose server copy is still kept. */
    fun serverCopies(): Int = synchronized(lock) { st.records.values.filter { it.outcome == "settled" && it.sha != null && !it.text }.mapNotNull { it.sha }.distinct().count { persist.bytes(it) != null } }
    fun setCeiling(cents: Long) = synchronized(lock) { require(cents in 0..2000); put(st.copy(ceilingCents = cents)) }
    /**
     * The reconciler's answer for a held try (test only): it was billed, and the picture never came, or (withPicture,
     * review A-F1) it arrived late and is this try's result: delivered, never paid for again.
     */
    fun settleHeld(logicalKey: String, withPicture: Boolean = false) = synchronized(lock) {
        val r = st.records[logicalKey] ?: return@synchronized false
        if (r.outcome != "held") return@synchronized false
        val settled = if (withPicture) {
            val png = MockPng.of(logicalKey); val s = sha(png); persist.putBytes(s, png)
            r.copy(outcome = "settled", sha = s, spentCents = r.heldCents, heldCents = 0)
        } else r.copy(outcome = "failed_charged", spentCents = r.heldCents, heldCents = 0)
        put(st.copy(records = st.records + (logicalKey to settled)))
        true
    }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    override suspend fun ask(jobBatch: String): String = synchronized(lock) {
        if (st.unreachable) throw IOException("gateway unreachable (test)")
        val b = with(GenWire) { parseJobBatch(jobBatch).okOrNull() } ?: return@synchronized askText(jobBatch)
        // Like finance/product.mjs runBatch: a stable sort by priority only; the phone already sent the batch in its own
        // order (GenRules.ORDER, the owner's "Do this first" included, D160).
        val out = b.jobs.sortedBy { it.priority }.map { answer(b, it) }
        GenWire.resultBatch(out)
    }

    private fun res(j: GenJob, a: GenAnswer, reason: String?, rec: Rec? = null, asset: GenAsset? = null) = GenResult(
        j.jobId, j.logicalKey, a, reason, (rec?.spentCents ?: 0) > 0, rec?.intent, asset,
        if (asset != null && rec != null) GenReceipt(rec.seq, rec.spentCents) else null)

    private fun delivered(j: GenJob, r: Rec): GenResult {
        val route = ROUTES.first { it.id == r.route }
        val b = persist.bytes(r.sha!!) ?: return res(j, GenAnswer.UNCERTAIN, "the result's bytes are not here", r)
        return res(j, GenAnswer.DELIVERED, null, r, GenAsset(r.sha, b.size.toLong(), "image/png", 64, 64, "gen:" + r.sha, route.provider, route.model, 1))
    }

    private fun answer(b: GenWire.JobBatch, j: GenJob): GenResult {
        if (j.privacy != GenPrivacy.ORDINARY) return res(j, GenAnswer.REFUSED, "a private job never leaves the phone")
        // P5-PICb2: a text route or a text try is never answered as a picture (wire v1 has no brief).
        if (TEXT_ROUTES.any { it.id == j.route } || st.records[j.logicalKey]?.text == true) return res(j, GenAnswer.REFUSED, WRONG_KIND)
        st.records[j.logicalKey]?.let { r ->
            return when (r.outcome) {
                "settled" -> delivered(j, r)
                "held" -> res(j, GenAnswer.UNCERTAIN, "an attempt is still open or held; it is never sent again", r)
                "cancelled" -> res(j, GenAnswer.CANCELLED, "cancelled", r)
                "failed_charged" -> res(j, GenAnswer.FAILED_OUTPUT, "this try failed (billed)", r)
                else -> res(j, GenAnswer.FAILED_OUTPUT, "this try was refused for free", r)
            }
        }
        // Try 2 only after try 1 ended (the journal's rule, review A-F2), and never when try 1's picture is good (A-F1).
        if (j.attempt == 2) {
            val r1 = st.records[j.logicalKey.replace(Regex(":t2#(\\d+)$"), ":t1#$1")]
            if (r1 == null || r1.outcome == "held" || r1.outcome == "cancelled") {
                return res(j, GenAnswer.UNCERTAIN, "try 1 has not ended; it is never retried while uncertain")
            }
            if (r1.outcome == "settled") {
                // External review F03: try 1's declared picture whose bytes are not here is being recovered: try 2 waits.
                val b = persist.bytes(r1.sha!!) ?: return res(j, GenAnswer.UNCERTAIN, "try 1's picture is being recovered; try 2 waits")
                if (sha(b) == r1.sha) return delivered(j, r1)
            }
        }
        var route = ROUTES.firstOrNull { it.id == j.route }
        if (route == null || route.category != j.category || j.profile != "std") return res(j, GenAnswer.DEFERRED, "no approved route for this job")
        if (route.provider in st.down) {
            val fb = route.fallback?.let { f -> ROUTES.first { it.id == f } }
            route = if (fb != null && fb.provider !in st.down) fb else return res(j, GenAnswer.OFFLINE, "the provider is unreachable; the job waits (nothing sent)")
        }
        if (committedNow() + route.worst > ceilingNow() - MARGIN) return res(j, GenAnswer.DEFERRED, "cap would be passed")
        val step = st.script.firstOrNull() ?: "ok"
        val seq = st.seq
        val intent = "fint_" + sha(("intent:" + j.logicalKey).toByteArray()).take(32)
        val png = MockPng.of(j.logicalKey)
        val s = sha(png)
        val rec = when (step) {
            "ok", "corrupt_bytes" -> {
                persist.putBytes(s, if (step == "corrupt_bytes") png.copyOf().also { it[40] = (it[40] + 1).toByte() } else png)
                Rec(intent, route.id, "settled", s, route.cost, 0, seq)
            }
            "bad_output" -> Rec(intent, route.id, "failed_charged", null, route.cost, 0, seq)
            "charged_failure" -> Rec(intent, route.id, "failed_charged", null, route.cost / 2, 0, seq)
            "free_refusal" -> Rec(intent, route.id, "failed_free", null, 0, 0, seq)
            else -> Rec(intent, route.id, "held", null, 0, route.worst, seq)   // timeout: held at the worst case
        }
        put(st.copy(records = st.records + (j.logicalKey to rec.copy(month = month())), script = st.script.drop(1), sends = st.sends + 1, seq = seq + 1))
        return answer(b, j)
    }

    // ------------------------------------------------------------------ P5-PICb2: text jobs (wire v2), in miniature

    /** P5-PICb2 (test): the server copy of a delivered text is past its 30 days. */
    fun forgetCopy(sha256: String) = synchronized(lock) { persist.deleteBytes(sha256) }

    private fun pick(h: String, i: Int, n: Int): Int { val at = (i * 2) % 60; return h.substring(at, at + 4).toInt(16) % n }

    /** The free mock's card list: exactly finance/recipes.mjs `RECIPES.cardlist.mock` (invented figures, never a real list). */
    internal fun mockCardList(b: TextBrief): String {
        val h = TextWire.briefHash(b); val n = 5 + pick(h, 0, 8)
        return buildJsonObject {
            put("v", 1)
            put("entries", buildJsonArray { for (i in 0 until n) add(buildJsonObject {
                put("name", "Mock figure ${i + 1}"); put("role", "an invented test figure"); put("scene", "a small painted test scene")
                put("tier", if (i == n - 1) "LEGENDARY" else TIERS[pick(h, i + 1, 4)]); put("at", (i * 100) / n)
                put("why", "mock answer (no real lookup)"); put("sources", buildJsonArray { })
            }) })
        }.toString()
    }

    /** The free mock's second check: exactly `RECIPES.cardcheck.mock`. */
    internal fun mockCardCheck(b: TextBrief, draft: String): String {
        val h = TextWire.briefHash(b)
        val entries = json.parseToJsonElement(draft).jsonObject.getValue("entries").jsonArray
        return buildJsonObject {
            put("v", 1)
            put("verdicts", buildJsonArray { entries.forEachIndexed { i, e ->
                val tier = e.jsonObject.getValue("tier").jsonPrimitive.content
                val agree = pick(h, i, 5) != 0
                add(buildJsonObject {
                    put("name", e.jsonObject.getValue("name").jsonPrimitive.content)
                    // Closeout F09: a disagreeing verdict always names ANOTHER tier (one lower; COMMON goes up to RARE), like recipes.mjs.
                    val idx = TIERS.indexOf(tier)
                    put("tier", if (agree) tier else TIERS[if (idx > 0) idx - 1 else 1]); put("agree", agree)
                    put("why", "mock check (no real lookup)"); put("sources", buildJsonArray { })
                })
            } })
        }.toString()
    }

    /**
     * P6-01b (D697): the free mock's story beat: exactly finance/recipes.mjs `RECIPES.story.mock` (an invented, valid
     * draft that cites every fact of the brief; no AI, nothing from a real title).
     */
    internal fun mockStory(b: TextBrief): String {
        val f = b.fields
        val ids = f.keys.filter { Regex("^f[0-9]{1,2}$").matches(it) }.sortedBy { it.drop(1).toInt() }.map { f.getValue(it).substringBefore(' ') }
        val panels = f["form"] == "panels"
        return buildJsonObject {
            put("text", "Mock story beat ${f["beat"]} of the ${f["arc"]} road. The lanterns burn low, and the road goes on.")
            put("panels", buildJsonArray { if (panels) add(buildJsonObject {
                put("picture", "A lantern post on a dark road."); put("caption", "The road goes on.")
                put("lines", buildJsonArray { add(buildJsonObject { put("speaker", "hero"); put("text", "Onward.") }) })
            }) })
            put("cites", buildJsonArray { ids.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
            put("speakers", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("hero")) })
            put("reach", kotlinx.serialization.json.JsonNull)
            put("facts", buildJsonArray { })
        }.toString()
    }

    /** The recipe's own field rules (the real gateway refuses the whole batch for these, so does the mock). */
    private fun recipeProblem(b: TextBrief): String? = if (b.kind !in setOf("cardlist", "cardcheck", "story")) "no recipe" else TextWire.recipeProblem(b)

    /** P5-PICb2 (test): the stored copy of a delivered text is damaged on the server. */
    fun damageCopy(sha256: String) = synchronized(lock) { persist.putBytes(sha256, "{broken".toByteArray()) }

    /** The draft a check reads: only this gateway's own delivered card list of the same title and save history. */
    private fun draftFor(b: TextWire.Batch, brief: TextBrief): String? {
        val f = brief.fields
        val key = f.getValue("draftKey")
        // The same checks as finance/product.mjs draftFor: key grammar, history, title, this app, the booked checksum.
        if (!TextWire.DRAFT_KEY.matches(key) || b.app != app) return null
        val target = TextWire.target(TextBrief("cardlist", mapOf("title" to f.getValue("title"), "media" to f.getValue("media"))))
        if (!key.startsWith("gen:cardlist:$target:") || !key.contains(":${b.history}:")) return null
        val sibling = key.replace(":t1#", ":t2#")   // the key is the canonical try-1 reference (closeout F02); try 2 may have delivered
        val r = listOfNotNull(st.records[key], st.records[sibling]).firstOrNull { it.text && it.outcome == "settled" && it.sha == f.getValue("draftSha") } ?: return null
        val bytes = persist.bytes(r.sha!!) ?: return null
        return if (sha(bytes) == r.sha) bytes.toString(Charsets.UTF_8) else null
    }

    private fun askText(jobBatch: String): String {
        val b = with(GenWire) { TextWire.parseJobBatch(jobBatch).okOrNull() } ?: throw RefusedBatchException("refused: malformed job batch")
        if (b.jobs.any { recipeProblem(it.brief) != null }) throw RefusedBatchException("refused: malformed job batch")
        val sent = HashSet<String>()
        return TextWire.resultBatch(b.jobs.map { textAnswer(b, it, sent) })
    }

    private fun textDelivered(j: GenJob, r: Rec): TextWire.Result {
        val route = TEXT_ROUTES.first { it.id == r.route }
        // Text is never acked; a copy that is gone (30 days) is a final refusal, never a new paid try by itself (D663).
        val bytes = persist.bytes(r.sha!!) ?: return TextWire.Result(GenResult(j.jobId, j.logicalKey, GenAnswer.REFUSED, GoneException.GONE, true, r.intent, null, null), null)
        // A damaged copy is final like a gone one (finance/product.mjs deliverText, review B-F2).
        if (sha(bytes) != r.sha) return TextWire.Result(GenResult(j.jobId, j.logicalKey, GenAnswer.REFUSED, DAMAGED, true, r.intent, null, null), null)
        val sentBytes = if (r.garble) bytes + ' '.code.toByte() else bytes
        return TextWire.Result(GenResult(j.jobId, j.logicalKey, GenAnswer.DELIVERED, null, r.spentCents > 0, r.intent, null, GenReceipt(r.seq, r.spentCents)),
            GenText(r.sha, sentBytes.size.toLong(), TextWire.MIME, sentBytes.toString(Charsets.UTF_8), route.provider, route.model, 1))
    }

    private fun textAnswer(b: TextWire.Batch, tj: TextWire.Job, sent: MutableSet<String>): TextWire.Result {
        val j = tj.job
        fun plain(a: GenAnswer, reason: String?, rec: Rec? = null) = TextWire.Result(res(j, a, reason, rec), null)
        if (j.privacy != GenPrivacy.ORDINARY) return plain(GenAnswer.REFUSED, "a private job never leaves the phone")
        st.records[j.logicalKey]?.let { r ->
            if (!r.text) return plain(GenAnswer.REFUSED, WRONG_KIND)
            return when (r.outcome) {
                "settled" -> textDelivered(j, r)
                "held" -> plain(GenAnswer.UNCERTAIN, "an attempt is still open or held; it is never sent again", r)
                "cancelled" -> plain(GenAnswer.CANCELLED, "cancelled", r)
                "failed_charged" -> plain(GenAnswer.FAILED_OUTPUT, "this try failed (billed)", r)
                else -> plain(GenAnswer.FAILED_OUTPUT, "this try was refused for free", r)
            }
        }
        if (j.attempt == 2) {
            val r1 = st.records[j.logicalKey.replace(Regex(":t2#(\\d+)$"), ":t1#$1")]
            if (r1 == null || r1.outcome == "held" || r1.outcome == "cancelled") return plain(GenAnswer.UNCERTAIN, "try 1 has not ended; it is never retried while uncertain")
            // Try 1 delivered: its text is this request's answer (or, its copy gone, a final refusal): never paid over.
            if (r1.outcome == "settled") return if (r1.text) textDelivered(j, r1) else plain(GenAnswer.REFUSED, WRONG_KIND)
        }
        val route = TEXT_ROUTES.firstOrNull { it.id == j.route }
            ?: return if (ROUTES.any { it.id == j.route }) plain(GenAnswer.REFUSED, WRONG_KIND) else plain(GenAnswer.DEFERRED, "no approved route for this job")
        // A brief of another kind on a text route is refused for good, as the real gateway does (review B-F9).
        if (route.category != j.category) return plain(GenAnswer.REFUSED, WRONG_KIND)
        if (j.profile != "std") return plain(GenAnswer.DEFERRED, "no approved route for this job")
        val draft = if (j.category == "cardcheck") draftFor(b, tj.brief) ?: return plain(GenAnswer.REFUSED, NO_DRAFT) else null
        // The real gateway starts at most one new paid text per request (its time limit); the rest is asked again.
        if (sent.isNotEmpty()) return plain(GenAnswer.DEFERRED, ONE_TEXT)
        if (route.provider in st.down) return plain(GenAnswer.OFFLINE, "the provider is unreachable; the job waits (nothing sent)")
        if (committedNow() + route.worst > ceilingNow() - MARGIN) return plain(GenAnswer.DEFERRED, "cap would be passed")
        val step = st.script.firstOrNull() ?: "ok"
        val seq = st.seq
        val intent = "fint_" + sha(("intent:" + j.logicalKey).toByteArray()).take(32)
        val rec = when (step) {
            "ok", "corrupt_bytes" -> {
                val body = (if (draft != null) mockCardCheck(tj.brief, draft) else if (j.category == "story") mockStory(tj.brief) else mockCardList(tj.brief)).toByteArray(Charsets.UTF_8)
                val s = sha(body)
                persist.putBytes(s, body)
                Rec(intent, route.id, "settled", s, route.cost, 0, seq, text = true, garble = step == "corrupt_bytes")
            }
            "bad_output" -> Rec(intent, route.id, "failed_charged", null, route.cost, 0, seq, text = true)
            "charged_failure" -> Rec(intent, route.id, "failed_charged", null, 1, 0, seq, text = true)
            "free_refusal" -> Rec(intent, route.id, "failed_free", null, 0, 0, seq, text = true)
            else -> Rec(intent, route.id, "held", null, 0, route.worst, seq, text = true)
        }
        put(st.copy(records = st.records + (j.logicalKey to rec.copy(month = month())), script = st.script.drop(1), sends = st.sends + 1, seq = seq + 1))
        sent.add(j.logicalKey)
        return textAnswer(b, tj, sent)
    }

    override suspend fun cancel(logicalKey: String): Cancelled = synchronized(lock) {
        if (st.unreachable) throw IOException("gateway unreachable (test)")
        val r = st.records[logicalKey] ?: return@synchronized Cancelled.NOTHING_SENT
        if (r.outcome == "settled") return@synchronized Cancelled.ALREADY_DELIVERED
        // A held try stays held at its worst case (a cancel never gives the money back); only the answer changes.
        put(st.copy(records = st.records + (logicalKey to r.copy(outcome = "cancelled"))))
        Cancelled.CANCELLED
    }

    override fun open(sha256: String): InputStream = synchronized(lock) {
        persist.bytes(sha256)?.let { ByteArrayInputStream(it) }
            // P5-PICa: a delivered picture whose copy was acked (or expired) is GONE: a clear "gone", never wrong bytes.
            ?: if (st.records.values.any { it.sha == sha256 }) throw GoneException() else throw IOException("no such picture")
    }

    override suspend fun ack(logicalKey: String, sha256: String): Boolean = synchronized(lock) {
        if (st.unreachable) throw IOException("gateway unreachable (test)")
        val r = st.records[logicalKey] ?: return@synchronized false
        // P5-PICb2 (D663): a text is never acked (its server copy stays its 30 days).
        if (r.outcome != "settled" || r.sha != sha256 || r.text) return@synchronized false
        // Like the real gateway (D305 as amended by review A-2): the copy is named by its hash and goes on the first ack. The
        // phone's library keeps pictures by hash too, so the acking phone already holds (and backed up) those exact bytes.
        put(st.copy(acked = st.acked + logicalKey))
        persist.deleteBytes(sha256)
        true
    }

    /** Closeout F05: like the journal: this month's cap (a raise only for its own month) and this month's committed amount. */
    fun ceilingNow(): Long = synchronized(lock) { if (st.raisedMonth == month()) maxOf(st.raisedCents, st.ceilingCents) else st.ceilingCents }
    fun committedNow(): Long = synchronized(lock) { val m = month(); st.records.values.filter { it.month == m || it.month.isEmpty() }.sumOf { it.spentCents + it.heldCents } }

    /** "yyyy-MM" in Europe/Brussels (the journal's month). */
    fun month(at: Long = now()): String =
        java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.of("Europe/Brussels")).let { "%04d-%02d".format(it.year, it.monthValue) }

    override fun budget(): GenBudget = synchronized(lock) {
        val c = committedNow(); val ceil = ceilingNow()
        val m = month(); val mine = st.records.values.filter { it.month == m || it.month.isEmpty() }
        GenBudget(m, true, ceil, c, maxOf(ceil - MARGIN - c, 0), notice8 = c >= GenBudget.NOTICE_CENTS,
            spentCents = mine.sumOf { it.spentCents }, heldCents = mine.sumOf { it.heldCents },
            askRaise = ceil <= 1000 && c >= ceil - MARGIN, offers = GenBudget.offersAbove(ceil))
    }

    override suspend fun raise(newTotalCents: Long, shownMonth: String, tapAt: Long): GenRaise = synchronized(lock) {
        if (st.unreachable) throw IOException("gateway unreachable (test)")
        val t = now()
        val why = when {
            shownMonth != month(t) -> "the question was shown for another month; ask again"
            tapAt < t - GenBudget.TAP_LIMIT_MS || tapAt > t + 60_000 -> "the tap is too old (or from the future); ask again"
            newTotalCents !in GenBudget.OFFERS -> "the app may only offer 12, 15 or 20 EUR"
            newTotalCents <= ceilingNow() -> "this month already allows that much"
            else -> null
        }
        if (why != null) return@synchronized GenRaise.Refused(why, null)
        put(st.copy(raisedMonth = month(t), raisedCents = newTotalCents))
        GenRaise.Raised(null)
    }.let { if (it is GenRaise.Raised) GenRaise.Raised(budget()) else (it as GenRaise.Refused).copy(budget = budget()) }
}
