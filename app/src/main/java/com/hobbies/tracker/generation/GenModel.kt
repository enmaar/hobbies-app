package com.hobbies.tracker.generation

import com.hobbies.tracker.data.Ids
import java.security.MessageDigest

/**
 * P4-13a (D154): the generation queue's records and rules on the phone. Pure Kotlin (no Android), unit-tested.
 *
 * A [GenJob] asks for one picture (a hero portrait, a boss victory, a companion evolution…) for one target asset in the
 * picture library. The money side lives in the financial journal (finance/journal-p4-13.sql): the phone never decides
 * what is spent, it only keeps its own queue and asks. Asking is always safe: a paid try has exactly one logical key
 * ([GenKeys.logicalKey]), the journal keeps one intent per key, so asking again (after a restart, a restore or on a
 * second phone) returns what is already known and never sends a second time.
 */
enum class GenState {
    /** Written, not yet asked. */
    PLANNED,
    /** Journal side only (the gateway's reservation); the phone shows it but never sets it. */
    RESERVED,
    /** Recorded BEFORE the gateway is asked (record-before-send): after a crash the same try is asked again, never sent twice. */
    DISPATCHED,
    /** The gateway answered with a picture; not yet checked. */
    RESULT_RECEIVED,
    /** The answer's picture description passed every check (type, size, checksum format, source). */
    VALIDATED,
    /** Registered in the picture library (owned); the library downloads and verifies the bytes. */
    STORED,
    /** The picture is in the library, verified. Final. */
    READY,
    /** Not enough budget (or no owner envelope / approved route yet): waits, never dropped. */
    DEFERRED_BUDGET,
    /** The provider is unreachable: waits, nothing was sent. */
    OFFLINE_WAIT,
    /** The journal holds an uncertain try (no answer, or another worker has it open). Asked again later; never re-sent. */
    NEEDS_REVIEW,
    /** A try failed (billed or a free refusal); the next ask uses the second try's own key. */
    RETRYABLE_FAILURE,
    /** Two tries failed, or the gateway refused for good. Only the owner's re-queue (next ordinal) asks again. Final. */
    PERMANENT_FAILURE,
    /** Cancelled. Anything already sent stays in the journal (a cancel never assumes "free"). Final. */
    CANCELLED_UNRELEASED,
    /**
     * Planned for another save history (a restore of another save): never sent. Final for the run; planning the same
     * request again in its own history revives it (same key).
     */
    STALE_DEPENDENCY;

    val final: Boolean get() = this in FINAL
    /** States the queue asks the gateway about on its next run. */
    val askable: Boolean get() = this in ASKABLE

    companion object {
        val FINAL = setOf(READY, PERMANENT_FAILURE, CANCELLED_UNRELEASED, STALE_DEPENDENCY)
        val ASKABLE = setOf(PLANNED, DISPATCHED, DEFERRED_BUDGET, OFFLINE_WAIT, NEEDS_REVIEW, RETRYABLE_FAILURE)
        /** Read a state a newer build wrote as NEEDS_REVIEW (asked again, never sent twice) instead of throwing. */
        fun of(s: String): GenState = entries.firstOrNull { it.name == s } ?: NEEDS_REVIEW
    }
}

enum class GenPrivacy { ORDINARY, PRIVATE }

/** The gateway's answer kinds (wire format 1, finance/product.mjs ANSWERS). */
enum class GenAnswer { DELIVERED, DEFERRED, REFUSED, OFFLINE, UNCERTAIN, FAILED_OUTPUT, CANCELLED }

/** The picture a DELIVERED answer describes. The bytes come through the library's `gen:` source, checked there. */
data class GenAsset(
    val sha256: String, val bytes: Long, val mime: String, val width: Int, val height: Int, val source: String,
    val provider: String?, val model: String?, val promptVersion: Int?,
)

data class GenReceipt(val journalSeq: Long, val spentCents: Long)

data class GenResult(
    val jobId: String, val logicalKey: String, val answer: GenAnswer, val reason: String?, val charged: Boolean,
    val intent: String?, val asset: GenAsset?, val receipt: GenReceipt?,
)

data class GenJob(
    /** `job_<32 hex>` (D128 kind "job"), minted once on this phone. A re-planned job on another phone gets its own. */
    val jobId: String,
    val category: String,
    /** The library asset this picture is for (a stable library asset ID). */
    val targetAsset: String,
    /** The library version it should become; moves up when that version already holds other bytes (A-L6). */
    val targetVersion: Int,
    /** Who is entitled to it (an entitlement / reward / ledger ID). Becomes the picture's owner ref. */
    val entitlementRef: String,
    /** The save history it belongs to ([GenKeys.historyId]). */
    val history: String,
    val identityVersion: Int,
    val canonVersion: Int,
    val profile: String,
    /** 1 for the first request; the owner's re-queue makes the next one. */
    val ordinal: Int,
    val privacy: GenPrivacy,
    /** A route id from the gateway's owner-approved table (finance/routes.json); the phone never names a price or model. */
    val route: String,
    val priority: Int,
    /** The paid try, 1 or 2 ([GenRules.MAX_ATTEMPTS]). */
    val attempt: Int,
    val state: GenState,
    val createdAt: Long,
    val updatedAt: Long,
    val answer: String? = null,
    val reason: String? = null,
    val intent: String? = null,
    val charged: Boolean = false,
    val asset: GenAsset? = null,
    val receipt: GenReceipt? = null,
    /** The library version the picture was stored as (targetVersion, or a later one after a conflict). */
    val storedVersion: Int? = null,
) {
    val logicalKey: String get() = GenKeys.logicalKey(this)
    /** The job without its try: the same request, whichever try it is on. */
    val requestKey: String get() = GenKeys.requestKey(this)
}

/** A request to plan a picture. */
data class GenRequest(
    val category: String, val targetAsset: String, val entitlementRef: String, val identityVersion: Int = 1,
    val canonVersion: Int = 1, val profile: String = "std", val privacy: GenPrivacy = GenPrivacy.ORDINARY,
    val route: String, val targetVersion: Int = 1, val ordinal: Int = 1,
    /**
     * P4-13b (D160): null = the category's class ([GenRules.priorityOf]); [GenRules.OWNER_FIRST] = the owner's "Do this
     * first" (only the owner's re-queue of a marked job passes it). Not part of any key.
     */
    val priority: Int? = null,
)

object GenKeys {
    fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /**
     * The save history's id: derived on the phone from the hero's start time and seed (the seed never leaves the phone
     * and is never passed through JavaScript: only this one-way hash is). A restored save keeps its history; a new save
     * gets a new one, so its jobs can never be confused with another save's.
     */
    fun historyId(startedAt: Long, seed: Long): String = "h" + sha256Hex("hobbies-save-history:v1:$startedAt:$seed").take(24)

    /** The entitlement's fingerprint in the key (16 hex), so the key itself carries no readable entitlement. */
    fun entitlementHash(ref: String): String = sha256Hex("hobbies-ent:v1:$ref").take(16)

    /** Exactly finance/product.mjs `logicalKey` (the golden fixture proves both sides agree). */
    fun logicalKey(j: GenJob): String = "${requestStem(j)}:t${j.attempt}#${j.ordinal}"

    fun requestKey(j: GenJob): String = "${requestStem(j)}#${j.ordinal}"

    private fun requestStem(j: GenJob) =
        "gen:${j.category}:${j.targetAsset}:${entitlementHash(j.entitlementRef)}:${j.history}:${j.identityVersion}:${j.canonVersion}:${j.profile}"
}

object GenRules {
    /**
     * How far ahead the planner prepares pictures: 0 = only for entitlements already EARNED (P4-13a). The "prepare the
     * next likely stage" values come with the Phase 5 categories; nothing reads a larger value yet.
     */
    const val PREPARATION_HORIZON = 0

    /** D154 (d): at most two paid tries per job; then only the owner's re-queue (next ordinal). */
    const val MAX_ATTEMPTS = 2
    const val WIRE = 1
    val APPS = setOf("com.hobbies.tracker", "com.hobbies.tracker.test")

    val JOB_ID = Regex("^job_[0-9a-f]{32}$")
    val CATEGORY = Regex("^[a-z]{2,16}$")
    val TARGET = Regex("^[a-z0-9][a-z0-9._-]{0,127}$")
    val ENTITLEMENT = Regex("^[A-Za-z0-9:._@/-]{1,200}$")
    val HISTORY = Regex("^h[0-9a-f]{24}$")
    val PROFILE = Regex("^[a-z0-9-]{1,32}$")
    val ROUTE = Regex("^[a-z0-9-]{3,40}$")
    val SHA = Regex("^[0-9a-f]{64}$")
    val INTENT = Regex("^fint_[0-9a-f]{32}$")

    /**
     * D154 (c): hero first, then boss victories, then companion evolutions, then everything else; inside one class the
     * oldest first. Nothing is ever dropped: a job that does not fit waits.
     */
    fun priorityOf(category: String): Int = when (category) { "hero" -> 0; "boss" -> 1; "companion" -> 2; else -> 3 }

    /**
     * P4-13b (D160): the owner's "Do this first" ahead of every class (stored in the job's priority column). Wire format 1
     * only knows 0..9, so a batch carries it as 0 ([wirePriority]); the batch goes out in [ORDER] and the gateway's sort by
     * priority is stable, so the marked job still runs first. Not part of any key, never sent to the journal.
     */
    const val OWNER_FIRST = -1

    /** Only the owner's mark is translated; any other value goes as it is, so the strict batch check still refuses a bad one. */
    fun wirePriority(p: Int): Int = if (p == OWNER_FIRST) 0 else p

    val ORDER: Comparator<GenJob> = compareBy<GenJob>({ it.priority }, { it.createdAt }, { it.jobId })

    fun newJobId(): String = Ids.minted("job")

    /** Why a request can't be planned, or null. A PRIVATE request is refused here (G09: it never becomes a job). */
    fun problem(r: GenRequest): String? = when {
        r.privacy != GenPrivacy.ORDINARY -> "a private request never leaves the phone"
        !CATEGORY.matches(r.category) -> "bad category"
        !TARGET.matches(r.targetAsset) || r.targetAsset.contains("..") -> "bad target asset"
        !ENTITLEMENT.matches(r.entitlementRef) || r.entitlementRef.contains("..") -> "bad entitlement"
        !PROFILE.matches(r.profile) -> "bad profile"
        !ROUTE.matches(r.route) -> "bad route"
        r.identityVersion !in 0..999_999 || r.canonVersion !in 0..999_999 -> "bad version"
        r.ordinal !in 1..999_999 || r.targetVersion !in 1..1_000_000 -> "bad ordinal or target version"
        r.priority != null && r.priority != OWNER_FIRST && r.priority != priorityOf(r.category) -> "bad priority"
        else -> null
    }

    /**
     * Error and reason texts shown on the test page and kept in the queue: short, one line, and never anything that
     * looks like a key, a connection string or a long secret-shaped value.
     */
    fun safeText(s: String?): String? {
        if (s == null) return null
        val one = s.replace(Regex("[\\r\\n\\t]+"), " ").take(160)
        return one.replace(Regex("(?i)(postgres(ql)?://\\S+|sk-[A-Za-z0-9_-]{8,}|bearer\\s+\\S+|[A-Za-z0-9_-]{40,})"), "[withheld]")
    }
}
