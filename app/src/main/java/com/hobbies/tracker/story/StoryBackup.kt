package com.hobbies.tracker.story

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest

/**
 * P5-01 (D170): the story canon in a backup's `extras.story` section (backup format 16; story version 2 since format 27,
 * P6-01a turn 2, D241/D447/D448). Pure, unit-tested.
 * Strict: the section must be exactly the canonical spelling this code writes (an unknown field, a quoted number, lists
 * out of id order or a missing default refuses the whole backup before anything changes), and it must pass [StoryRules.problem].
 */
object StoryBackup {
    private val canon = Json { encodeDefaults = true; explicitNulls = true }
    private val strict = Json { ignoreUnknownKeys = false }

    fun encode(s: StoryState): JsonElement = canon.encodeToJsonElement(StoryState.serializer(), s.sorted())

    /** P6-01a turn 2 (D241/D448): the backup format whose story sections are story version 2; older ones hold version 1. */
    const val V2_SINCE = 27

    /** The story version a section of backup format [format] must have (formats 16–26: 1; 27 and newer: 2). */
    fun sectionVersion(format: Int): Int = if (format >= V2_SINCE) StoryState.VERSION else 1

    /**
     * Reads the section of a backup of format [format]. Strict either way: a version-2 section must be exactly what this
     * code writes; a version-1 section (formats 16–26) must be exactly what P5-01 wrote (no D241/D447 field at all, version
     * 1), and is then upgraded in memory: the new fields take their defaults (`lang` en, no `src`, no panels, engine off,
     * no tickets) and the canon must pass today's rules.
     */
    fun decode(e: JsonElement, format: Int = V2_SINCE): StoryState {
        val want = sectionVersion(format)
        val s = try { strict.decodeFromJsonElement(StoryState.serializer(), e) } catch (x: Exception) { throw StoryError("backup:unreadable") }
        if (s.version != want) throw StoryError("backup:version")
        val spelled = if (want == 1) encodeV1(s) else encode(s)
        if (spelled != e) throw StoryError("backup:not-canonical")
        val up = upgrade(s)
        StoryRules.problem(up)?.let { throw StoryError("backup:$it") }
        return up
    }

    /** A version-1 canon (P5-01; story.db rows or a format 16–26 section) as version 2: only the version changes (D448). */
    fun upgrade(s: StoryState): StoryState = if (s.version == 1) s.copy(version = StoryState.VERSION).sorted() else s

    private val V1_STATE_ONLY = setOf("scenesFrom", "tickets")
    private val V1_NODE_ONLY = setOf("lang", "src", "panels")

    /** The exact spelling P5-01 wrote for [s] (version 1): today's spelling without the D241/D447 fields. */
    internal fun encodeV1(s: StoryState): JsonElement {
        val o = encode(s) as JsonObject
        val nodes = (o["nodes"] as JsonArray).map { n -> JsonObject((n as JsonObject).filterKeys { it !in V1_NODE_ONLY }) }
        return JsonObject(o.filterKeys { it !in V1_STATE_ONLY } + ("nodes" to JsonArray(nodes)) + ("version" to JsonPrimitive(s.version)))
    }

    fun fingerprint(s: StoryState): String {
        val text = canon.encodeToString(StoryState.serializer(), s.sorted())
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /** Counts only, for the restore preview (never a title, node or fact text). */
    data class Counts(val unlocked: Int, val owed: Int)
    fun counts(s: StoryState) = Counts(
        s.ents.count { it.state == StoryRules.UNLOCKED }, s.ents.count { it.state == StoryRules.OWED || it.state == StoryRules.BOUND },
    )
}
