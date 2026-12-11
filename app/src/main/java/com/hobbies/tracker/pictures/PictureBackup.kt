package com.hobbies.tracker.pictures

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest

/**
 * P4-12a (D153): one picture in a backup's `extras.library` section (backup format 14). Pure Kotlin, unit-tested.
 *
 * It is the library row without its device-only download bookkeeping (attempts, last error, verified time): what the save
 * owns, not how this phone got it. [need] says what a restore must do:
 * - [NEED_BYTES]: the row was READY, so its bytes must come along (from this phone's store or the backup folder's
 *   picture copies); the restore refuses to start without every one of them, checked.
 * - [NEED_PENDING]: the row was not READY (queued, waiting for space, failed, broken), recorded as pending on purpose;
 *   it comes back QUEUED, owned, and downloads again later. Never used for a picture that was ready (C03).
 */
@Serializable
data class PictureEntry(
    val assetId: String,
    val version: Int,
    val kind: String,
    val sha256: String,
    val bytes: Long,
    val mime: String,
    val width: Int,
    val height: Int,
    val source: String,
    val provider: String? = null,
    val model: String? = null,
    val promptVersion: Int? = null,
    val jobRef: String? = null,
    val createdAt: Long,
    val spoiler: String? = null,
    val revealed: Boolean = false,
    val canonical: Boolean = false,
    /** Owners (entitlement / ledger entry IDs), sorted. */
    val refs: List<String>,
    val need: String,
) {
    val key: String get() = "$assetId@$version"
    val needsBytes: Boolean get() = need == NEED_BYTES

    /** The library row this entry restores to: READY (bytes checked by the restore) or QUEUED. */
    fun toAsset(now: Long): AssetVersion = AssetVersion(
        assetId, version, kind, sha256, bytes, mime, width, height, source, provider, model, promptVersion, jobRef, createdAt,
        spoiler, revealed, canonical,
        state = if (needsBytes) DownloadState.READY else DownloadState.QUEUED,
        attempts = 0, lastError = null, verifiedAt = if (needsBytes) now else null, refs = refs.toSet(),
    )

    companion object {
        const val NEED_BYTES = "BYTES"
        const val NEED_PENDING = "PENDING"

        fun of(v: AssetVersion) = PictureEntry(
            v.assetId, v.version, v.kind, v.sha256, v.bytes, v.mime, v.width, v.height, v.source, v.provider, v.model,
            v.promptVersion, v.jobRef, v.createdAt, v.spoiler, v.revealed, v.canonical, v.refs.sorted(),
            if (v.state == DownloadState.READY) NEED_BYTES else NEED_PENDING,
        )
    }
}

/** The picture manifest inside a backup: encoding, checks and its fingerprint (pure). */
object PictureManifest {
    private val canon = Json { encodeDefaults = true; explicitNulls = true }
    private val strict = Json { ignoreUnknownKeys = false }
    private val listSer = ListSerializer(PictureEntry.serializer())

    /** In a fixed order (asset ID, version), so the same library always gives the same bytes and seal. */
    fun sorted(entries: List<PictureEntry>) = entries.sortedWith(compareBy({ it.assetId }, { it.version }))

    fun of(rows: List<AssetVersion>): List<PictureEntry> = sorted(rows.map { PictureEntry.of(it) })

    fun encode(entries: List<PictureEntry>): JsonElement = canon.encodeToJsonElement(listSer, sorted(entries))

    /**
     * Strict: an unknown field or a wrong type refuses the whole section (a newer format would have a new number).
     * Closeout F06: the JSON types themselves are checked first: text fields must be JSON strings, numbers JSON integers
     * (not "1"), flags JSON true/false (not "true"), owners a list of strings; the library's own reader would otherwise
     * accept quoted numbers and booleans.
     */
    fun decode(e: JsonElement): List<PictureEntry> {
        typeProblem(e)?.let { throw IllegalArgumentException("picture list: $it") }
        return strict.decodeFromJsonElement(listSer, e)
    }

    private val STRINGS = setOf("assetId", "kind", "sha256", "mime", "source", "need")
    private val NULLABLE_STRINGS = setOf("provider", "model", "jobRef", "spoiler")
    private val INTS = setOf("version", "bytes", "width", "height", "createdAt")
    private val NULLABLE_INTS = setOf("promptVersion")
    private val BOOLS = setOf("revealed", "canonical")
    private val INT = Regex("^-?(0|[1-9][0-9]*)$")

    private fun typeProblem(e: JsonElement): String? {
        val list = e as? kotlinx.serialization.json.JsonArray ?: return "not a list"
        list.forEachIndexed { i, el ->
            val o = el as? kotlinx.serialization.json.JsonObject ?: return "entry $i is not an object"
            for ((k, v) in o) {
                val p = v as? kotlinx.serialization.json.JsonPrimitive
                val isNull = v is kotlinx.serialization.json.JsonNull
                val ok = when (k) {
                    in STRINGS -> p != null && !isNull && p.isString
                    in NULLABLE_STRINGS -> isNull || (p != null && p.isString)
                    in INTS -> p != null && !isNull && !p.isString && p.content.matches(INT)
                    in NULLABLE_INTS -> isNull || (p != null && !p.isString && p.content.matches(INT))
                    in BOOLS -> p != null && !isNull && !p.isString && (p.content == "true" || p.content == "false")
                    "refs" -> (v as? kotlinx.serialization.json.JsonArray)?.all { r -> r is kotlinx.serialization.json.JsonPrimitive && r !is kotlinx.serialization.json.JsonNull && r.isString } == true
                    else -> return "entry $i has an unknown field $k"
                }
                if (!ok) return "entry $i: $k has the wrong type"
            }
        }
        return null
    }

    /** Why this section can't be restored, or null when every entry is valid and unique. */
    fun problem(entries: List<PictureEntry>): String? {
        val keys = HashSet<String>()
        for (p in entries) {
            if (!keys.add(p.key)) return "the same picture twice (${p.key})"
            if (p.need != PictureEntry.NEED_BYTES && p.need != PictureEntry.NEED_PENDING) return "unknown picture state"
            if (p.refs != p.refs.sorted().distinct()) return "owners out of order"
            LibraryRules.problem(p.toAsset(0))?.let { return "a picture entry is invalid ($it)" }
        }
        // One file, one meaning: two entries that need the same bytes must declare the same size and type. (A pending
        // entry may declare a mismatch: that is exactly why it is not ready, P4-11 closeout fix 1.)
        entries.filter { it.needsBytes }.groupBy { it.sha256 }.values.forEach { g ->
            if (g.map { Triple(it.bytes, it.mime, it.width to it.height) }.distinct().size > 1) return "one picture file described two ways"
        }
        return null
    }

    /** One number for the whole manifest (what a restore must read back exactly). */
    fun fingerprint(entries: List<PictureEntry>): String {
        val text = canon.encodeToString(listSer, sorted(entries))
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /** The distinct picture files a manifest needs (sha256 -> one entry describing it). */
    fun neededFiles(entries: List<PictureEntry>): Map<String, PictureEntry> =
        entries.filter { it.needsBytes }.groupBy { it.sha256 }.mapValues { it.value.first() }
}
