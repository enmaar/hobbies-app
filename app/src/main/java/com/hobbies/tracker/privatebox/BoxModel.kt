package com.hobbies.tracker.privatebox

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * P4-12b (D159): what the private box holds. Generic on purpose: the feature that owns a record (P4-15 and later) defines
 * its [PrivateRecord.kind] and JSON [PrivateRecord.body]. Nothing here is ever sent anywhere except, encrypted, into the
 * owner's backup folder (see [BoxContainer]).
 */
@Serializable
data class PrivateRecord(
    /** New id scheme `prv_<32 hex>` (a new kind of record; existing ids are never re-keyed). */
    val id: String,
    val kind: String,
    val createdAt: Long,
    val updatedAt: Long,
    /** Deleted records stay as tombstones, so a restore or a later sync design can't bring them back by accident. */
    val deleted: Boolean = false,
    val body: String = "{}",
)

/**
 * Private reward provenance (D159 reward invariant): one private event that paid, and how much. Kept only here, never in
 * the hero's `claimed` set, ledger or XP. A box restore MERGES claims (union by [eventId]), so a reward is never paid twice
 * and never taken away; records themselves are restored exactly.
 */
@Serializable
data class PrivateClaim(val eventId: String, val at: Long, val amount: Long, val note: String = "")

@Serializable
data class BoxContent(
    val records: List<PrivateRecord> = emptyList(),
    val claims: List<PrivateClaim> = emptyList(),
) {
    /** Sorted, so the same content always has the same bytes and hash. */
    fun canonical() = BoxContent(records.sortedBy { it.id }, claims.sortedBy { it.eventId })
}

object BoxContents {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }

    fun encode(c: BoxContent): ByteArray = json.encodeToString(BoxContent.serializer(), c.canonical()).toByteArray(Charsets.UTF_8)
    fun decode(b: ByteArray): BoxContent = json.decodeFromString(BoxContent.serializer(), b.toString(Charsets.UTF_8))

    /** SHA-256 of the canonical content: what a restore must find on the phone afterwards. */
    fun hash(c: BoxContent): String = BoxCrypto.sha256Hex(encode(c))

    /**
     * What a box restore leaves: exactly the container's records, and the UNION of the phone's and the container's claims
     * (by event id; where both have one, the phone's stays, so nothing already paid changes).
     */
    fun restored(current: BoxContent, fromCopy: BoxContent): BoxContent {
        val claims = LinkedHashMap<String, PrivateClaim>()
        fromCopy.claims.forEach { claims[it.eventId] = it }
        current.claims.forEach { claims[it.eventId] = it }
        return BoxContent(fromCopy.records, claims.values.toList()).canonical()
    }

    /** Every record id must look like `prv_<32 hex>` and appear once; every claim id once. Returns the problem or null. */
    /** The same checks for a record being written and a record being restored (closeout F05). */
    fun recordProblem(r: PrivateRecord): String? = when {
        !ID.matches(r.id) -> "a record id is not valid"
        !KIND.matches(r.kind) -> "a record kind is not valid"
        r.body.toByteArray().size > MAX_BODY -> "a record is too big"
        r.createdAt < 0 || r.updatedAt < 0 -> "a record has an impossible time"
        else -> null
    }

    fun claimProblem(c: PrivateClaim): String? = when {
        c.eventId.isBlank() -> "a claim has no id"
        c.eventId.length > MAX_EVENT_ID -> "a claim id is too long"
        c.amount < 0 || c.at < 0 -> "a claim has an impossible value"
        else -> null
    }

    fun problem(c: BoxContent): String? {
        c.records.firstNotNullOfOrNull { recordProblem(it) }?.let { return it }
        c.claims.firstNotNullOfOrNull { claimProblem(it) }?.let { return it }
        if (c.records.map { it.id }.toSet().size != c.records.size) return "a record id appears twice"
        if (c.claims.map { it.eventId }.toSet().size != c.claims.size) return "a claim appears twice"
        return null
    }

    val ID = Regex("^prv_[0-9a-f]{32}$")
    /** Limits shared by writing and restoring (closeout F05 seam). */
    const val MAX_BODY = 64 * 1024
    const val MAX_EVENT_ID = 200
    /** P4-15: the whole box (records + claims, as stored in a copy) stays under 8 MiB, well inside a 32 MiB container. */
    const val MAX_TOTAL = 8 * 1024 * 1024
    val KIND = Regex("^[a-z][a-z0-9._-]{0,63}$")
    fun newRecordId() = "prv_" + BoxCrypto.newId(16)
    internal val recordList = ListSerializer(PrivateRecord.serializer())
}
