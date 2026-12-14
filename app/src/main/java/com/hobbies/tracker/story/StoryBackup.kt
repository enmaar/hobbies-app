package com.hobbies.tracker.story

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest

/**
 * P5-01 (D170): the story canon in a backup's `extras.story` section (backup format 16). Pure, unit-tested.
 * Strict: the section must be exactly the canonical spelling this code writes (an unknown field, a quoted number, a
 * wrong order or a missing default refuses the whole backup before anything changes), and it must pass [StoryRules.problem].
 */
object StoryBackup {
    private val canon = Json { encodeDefaults = true; explicitNulls = true }
    private val strict = Json { ignoreUnknownKeys = false }

    fun encode(s: StoryState): JsonElement = canon.encodeToJsonElement(StoryState.serializer(), s.sorted())

    fun decode(e: JsonElement): StoryState {
        val s = try { strict.decodeFromJsonElement(StoryState.serializer(), e) } catch (x: Exception) { throw StoryError("backup:unreadable") }
        if (encode(s) != e) throw StoryError("backup:not-canonical")
        StoryRules.problem(s)?.let { throw StoryError("backup:$it") }
        return s
    }

    fun fingerprint(s: StoryState): String {
        val text = canon.encodeToString(StoryState.serializer(), s.sorted())
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /** Counts only, for the restore preview (never a title, node or fact text). */
    data class Counts(val unlocked: Int, val owed: Int, val prepared: Int)
    fun counts(s: StoryState) = Counts(
        s.ents.count { it.state == StoryRules.UNLOCKED }, s.ents.count { it.state == StoryRules.OWED || it.state == StoryRules.BOUND },
        s.nodes.count { it.state == StoryRules.PREPARED || it.state == StoryRules.PLANNED },
    )
}
