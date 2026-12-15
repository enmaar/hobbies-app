package com.hobbies.tracker.rpg

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * P5-04a (design §3.4, design-check F2, AC 2b): the identity anchor, kept OUTSIDE the game save (like the money journal,
 * a game restore never rewinds it). It holds the hero id, its approved versions and the library rows of their pictures, so
 * after a restore of an older save (made before the hero existed) "Bring back your hero" re-attaches the SAME hero id and
 * pictures, and nothing is made or paid again. Never in a backup, never online. Written atomically and read back.
 */
@Serializable
data class AnchorPicture(
    val assetId: String, val version: Int, val kind: String, val sha256: String, val bytes: Long, val mime: String,
    val width: Int, val height: Int, val source: String, val refs: List<String>,
)

@Serializable
data class IdentityAnchorFile(val format: Int = IdentityAnchor.FORMAT, val identity: HeroIdentity, val pictures: List<AnchorPicture> = emptyList())

object IdentityAnchor {
    const val FORMAT = 1
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun file(dir: File) = File(dir, "hero-identity-anchor.json")

    fun encode(a: IdentityAnchorFile): String = json.encodeToString(IdentityAnchorFile.serializer(), a)

    /** The anchor, or null (none, damaged, a newer format, or not a well-formed approved identity). */
    fun decode(text: String): IdentityAnchorFile? = runCatching { json.decodeFromString(IdentityAnchorFile.serializer(), text) }.getOrNull()
        ?.takeIf { it.format == FORMAT && Identity.anchored(it.identity) == it.identity }

    fun read(dir: File): IdentityAnchorFile? = file(dir).takeIf { it.isFile }?.let { f -> runCatching { decode(f.readText()) }.getOrNull() }

    /** Writes [a] (atomic) and reads it back; throws when the copy doesn't check out. An unchanged anchor isn't rewritten. */
    fun write(dir: File, a: IdentityAnchorFile) {
        val text = encode(a)
        val f = file(dir)
        if (f.isFile && runCatching { f.readText() == text }.getOrDefault(false)) return
        dir.mkdirs()
        HeroFile.write(f, text)
        if (read(dir) != a) throw java.io.IOException("The hero anchor didn't check out.")
    }
}
