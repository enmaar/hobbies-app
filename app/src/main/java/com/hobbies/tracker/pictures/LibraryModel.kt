package com.hobbies.tracker.pictures

/**
 * P4-11 (D152, G08 design stage): the permanent picture library's records and rules. Pure Kotlin (no Android), so
 * every rule here is covered by JVM unit tests.
 *
 * One [AssetVersion] per stable asset ID + version. Its bytes are immutable once accepted: new bytes are a new version.
 * Ownership ([refs]), reveal ([revealed], [spoiler]) and download ([state]) are separate: losing a file never removes
 * ownership, and viewing never changes ownership.
 */
enum class DownloadState {
    /** Owned, bytes not on the phone yet (or a retryable failure; see [AssetVersion.lastError]). */
    QUEUED,
    /** A download is writing its staging file right now. After a restart this goes back to [QUEUED]. */
    DOWNLOADING,
    /** Bytes are in the blob store and passed every check. */
    READY,
    /** Waiting because the phone would drop below the free-space reserve. Nothing was deleted. */
    WAITING_SPACE,
    /** Was READY, but the file is missing or damaged. Still owned; needs a new download. Never removed. */
    BROKEN,
    /**
     * The source kept sending wrong bytes ([LibraryRules.MAX_ATTEMPTS] times), or the bytes are right but this row's
     * declared type or size does not match them. Still owned; a manual retry re-queues it.
     */
    FAILED,
}

data class AssetVersion(
    /** Stable asset ID: lower-case letters, digits, '.', '-', '_' (see [LibraryRules.validId]). Never re-keyed. */
    val assetId: String,
    val version: Int,
    /** What kind of picture (hero, boss, world, card, lab…), for the library page only. */
    val kind: String,
    /** Lower-case hex SHA-256 of the exact accepted bytes; also the blob's file name. */
    val sha256: String,
    val bytes: Long,
    val mime: String,
    val width: Int,
    val height: Int,
    /** Where the bytes come from (a stable source reference, never a signed or secret URL). */
    val source: String,
    val provider: String? = null,
    val model: String? = null,
    val promptVersion: Int? = null,
    /** The generation job / journal attempt it came from. */
    val jobRef: String? = null,
    val createdAt: Long,
    /** Story point this picture may reveal; null = no spoiler. */
    val spoiler: String? = null,
    val revealed: Boolean = false,
    val canonical: Boolean = false,
    val state: DownloadState = DownloadState.QUEUED,
    val attempts: Int = 0,
    val lastError: String? = null,
    val verifiedAt: Long? = null,
    /** Who owns it: entitlement / ledger entry IDs. Separate from the bytes; dedup never merges these. */
    val refs: Set<String> = emptySet(),
) {
    val key: String get() = "$assetId@$version"
    /** A locked spoiler only ever gets a plain placeholder, also as a thumbnail. */
    val showable: Boolean get() = spoiler == null || revealed
}

/** What registering a manifest entry did. */
sealed interface Registered {
    data class New(val v: AssetVersion) : Registered
    /** Same ID, version and bytes: only new ownership refs were added (idempotent). */
    data class Same(val v: AssetVersion, val addedRefs: Int) : Registered
    /** Same ID and version but different bytes: refused; the accepted version is never overwritten. */
    data class Conflict(val existing: AssetVersion, val offeredSha: String) : Registered
    data class Invalid(val reason: String) : Registered
}

/** What one download attempt did. */
sealed interface Fetched {
    data class Ready(val v: AssetVersion, val deduplicated: Boolean) : Fetched
    data class AlreadyReady(val v: AssetVersion) : Fetched
    data class WaitingSpace(val v: AssetVersion, val freeBytes: Long, val neededBytes: Long) : Fetched
    /** A retryable failure (network, interruption, wrong bytes). The row is QUEUED (or FAILED after too many). */
    data class Failed(val v: AssetVersion, val reason: String) : Fetched
    /** A restore started while it ran: the bytes were set aside in quarantine, nothing attached. */
    data class Stale(val v: AssetVersion, val reason: String) : Fetched
    data class Unknown(val key: String) : Fetched
    /** A restore or recovery is running: nothing was written. */
    data object Paused : Fetched
}

object LibraryRules {
    /** D152: keep at least 1 GB free after any download. */
    const val RESERVE_BYTES = 1L shl 30
    /** No accepted picture is bigger than this (P4-10 PNGs were 1.2–3.4 MB). */
    const val MAX_BYTES = 25L * 1024 * 1024
    const val MAX_SIDE = 4096
    const val MAX_ATTEMPTS = 3
    val MIMES = setOf("image/png", "image/webp", "image/jpeg")

    private val idRx = Regex("^[a-z0-9][a-z0-9._-]{0,127}$")
    private val shaRx = Regex("^[0-9a-f]{64}$")
    private val refRx = Regex("^[A-Za-z0-9:._@/-]{1,200}$")

    fun validId(id: String) = idRx.matches(id) && !id.contains("..")
    fun validSha(s: String) = shaRx.matches(s)
    fun validRef(r: String) = refRx.matches(r) && !r.contains("..")

    /** Why a manifest entry can't be registered, or null when it is fine. */
    fun problem(v: AssetVersion): String? = when {
        !validId(v.assetId) -> "bad asset id"
        v.version < 1 -> "bad version"
        !validSha(v.sha256) -> "bad sha256"
        v.bytes <= 0 || v.bytes > MAX_BYTES -> "size out of range"
        v.mime !in MIMES -> "type not allowed"
        v.width !in 1..MAX_SIDE || v.height !in 1..MAX_SIDE -> "dimensions out of range"
        v.refs.isEmpty() -> "no owner"
        v.refs.any { !validRef(it) } -> "bad owner ref"
        !validSource(v.source) -> "bad source"
        else -> null
    }

    /**
     * Review F4: a source is a stable reference, never a signed or secret URL: either `https://host/path` without
     * query, fragment or user info, or `<prefix>:<name>` for a registered local source. Error texts are redacted too.
     */
    private val prefixRx = Regex("^[a-z]{2,16}:[A-Za-z0-9._/-]{1,200}$")
    fun validSource(s: String): Boolean {
        if (s.length > 500 || s.contains("..")) return false
        if (s.startsWith("https://")) {
            val u = runCatching { java.net.URI(s) }.getOrNull() ?: return false
            return u.scheme == "https" && !u.host.isNullOrBlank() && u.rawQuery == null && u.rawFragment == null && u.rawUserInfo == null
        }
        return prefixRx.matches(s) && !s.startsWith("http:") && !s.startsWith("file:") && !s.startsWith("content:")
    }

    /**
     * Review F3 (C08 / I11): the manifest wire contract, version 1. A manifest with another `formatVersion` is refused
     * (fail closed). Key = `<assetId>@<version>`; IDs, refs and sources follow [validId], [validRef], [validSource];
     * numbers that could exceed JavaScript's safe range are never used as IDs (all IDs are strings).
     */
    const val MANIFEST_FORMAT = 1
    val MANIFEST_FIELDS = listOf("assetId", "version", "kind", "sha256", "bytes", "mime", "width", "height", "source",
        "provider", "model", "promptVersion", "jobRef", "refs")

    /** True when downloading [bytes] would keep at least [reserve] free. */
    fun roomFor(freeBytes: Long, bytes: Long, reserve: Long = RESERVE_BYTES): Boolean = freeBytes - bytes >= reserve

    /**
     * Free bytes on the disk that holds [f], measured on its nearest folder that exists (P4-12a verification N1:
     * `File.usableSpace` is 0 for a path that doesn't exist yet, as `files/library` on a new phone).
     */
    fun usableSpace(f: java.io.File): Long {
        var d: java.io.File? = f.absoluteFile
        while (d != null && !d.exists()) d = d.parentFile
        return d?.usableSpace ?: 0L
    }
}

/**
 * Reads the real type and pixel size from a picture's first bytes (PNG IHDR, WebP VP8/VP8L/VP8X, JPEG SOFn), without
 * decoding it. The declared MIME and size must match, so a file can't pretend to be something else.
 */
object ImageHeader {
    data class Info(val mime: String, val width: Int, val height: Int)

    fun read(h: ByteArray): Info? = png(h) ?: webp(h) ?: jpeg(h)

    private fun u8(h: ByteArray, i: Int) = h[i].toInt() and 0xff
    private fun be32(h: ByteArray, i: Int) = (u8(h, i) shl 24) or (u8(h, i + 1) shl 16) or (u8(h, i + 2) shl 8) or u8(h, i + 3)
    private fun be16(h: ByteArray, i: Int) = (u8(h, i) shl 8) or u8(h, i + 1)
    private fun le16(h: ByteArray, i: Int) = u8(h, i) or (u8(h, i + 1) shl 8)
    private fun le24(h: ByteArray, i: Int) = u8(h, i) or (u8(h, i + 1) shl 8) or (u8(h, i + 2) shl 16)

    private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun png(h: ByteArray): Info? {
        if (h.size < 24 || !h.copyOfRange(0, 8).contentEquals(PNG_SIG)) return null
        if (String(h, 12, 4, Charsets.US_ASCII) != "IHDR") return null
        return Info("image/png", be32(h, 16), be32(h, 20))
    }

    private fun webp(h: ByteArray): Info? {
        if (h.size < 30 || String(h, 0, 4, Charsets.US_ASCII) != "RIFF" || String(h, 8, 4, Charsets.US_ASCII) != "WEBP") return null
        return when (String(h, 12, 4, Charsets.US_ASCII)) {
            "VP8 " -> if (u8(h, 23) == 0x9d && u8(h, 24) == 0x01 && u8(h, 25) == 0x2a)
                Info("image/webp", le16(h, 26) and 0x3fff, le16(h, 28) and 0x3fff) else null
            "VP8L" -> if (u8(h, 20) == 0x2f) {
                val b = u8(h, 21) or (u8(h, 22) shl 8) or (u8(h, 23) shl 16) or (u8(h, 24) shl 24)
                Info("image/webp", (b and 0x3fff) + 1, ((b ushr 14) and 0x3fff) + 1)
            } else null
            "VP8X" -> Info("image/webp", le24(h, 24) + 1, le24(h, 27) + 1)
            else -> null
        }
    }

    private fun jpeg(h: ByteArray): Info? {
        if (h.size < 4 || u8(h, 0) != 0xff || u8(h, 1) != 0xd8) return null
        var i = 2
        while (i + 9 < h.size) {
            if (u8(h, i) != 0xff) return null
            val m = u8(h, i + 1)
            if (m == 0xff) { i++; continue }
            val len = be16(h, i + 2)
            if (m in 0xc0..0xcf && m != 0xc4 && m != 0xc8 && m != 0xcc) return Info("image/jpeg", be16(h, i + 7), be16(h, i + 5))
            if (len < 2) return null
            i += 2 + len
        }
        return null
    }
}
