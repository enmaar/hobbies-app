package com.hobbies.tracker.story

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest

/**
 * P5-01 (D170): the story canon in a backup's `extras.story` section (backup format 16; story version 2 since format 27,
 * P6-01a turn 2, D241/D447/D448; story version 3 with the characters' memories since format 28, P6-04a, D244/D403).
 * Pure, unit-tested.
 * Strict: the section must be exactly the canonical spelling this code writes (an unknown field, a quoted number, lists
 * out of id order or a missing default refuses the whole backup before anything changes), and it must pass [StoryRules.problem].
 */
object StoryBackup {
    private val canon = Json { encodeDefaults = true; explicitNulls = true }
    private val strict = Json { ignoreUnknownKeys = false }

    fun encode(s: StoryState): JsonElement = canon.encodeToJsonElement(StoryState.serializer(), s.sorted())

    /** P6-01a turn 2 (D241/D448): the backup format whose story sections are story version 2; older ones hold version 1. */
    const val V2_SINCE = 27
    /** P6-04a save part (D244/D403): the backup format whose story sections are story version 3 (memories). */
    const val V3_SINCE = 28

    /** The story version a section of backup format [format] must have (formats 16–26: 1; 27: 2; 28 and newer: 3). */
    fun sectionVersion(format: Int): Int = when {
        format >= V3_SINCE -> StoryState.VERSION
        format >= V2_SINCE -> 2
        else -> 1
    }

    /**
     * Reads the section of a backup of format [format]. Strict either way: the section must be exactly what the code of
     * that format wrote: version 3 exactly as this code writes it; version 2 (format 27) exactly as P6-01a turn 2 wrote it
     * (no memory field at all); version 1 (formats 16–26) exactly as P5-01 wrote it (no D241/D447 field either). An older
     * section is then upgraded in memory: the new fields take their defaults (`lang` en, no `src`, no panels, engine off,
     * no tickets, no memories) and the canon must pass today's rules.
     */
    fun decode(e: JsonElement, format: Int = V3_SINCE): StoryState {
        val want = sectionVersion(format)
        val s = try { strict.decodeFromJsonElement(StoryState.serializer(), e) } catch (x: Exception) { throw StoryError("backup:unreadable") }
        if (s.version != want) throw StoryError("backup:version")
        val spelled = when (want) { 1 -> encodeV1(s); 2 -> encodeV2(s); else -> encode(s) }
        if (spelled != e) throw StoryError("backup:not-canonical")
        val up = upgrade(s)
        StoryRules.problem(up)?.let { throw StoryError("backup:$it") }
        return up
    }

    /**
     * An older canon (version 1: P5-01; version 2: P6-01a turn 2; story.db rows or an older backup section) as today's
     * version: only the version changes (D448, D403); the fields it never had keep their defaults.
     */
    fun upgrade(s: StoryState): StoryState = if (s.version in 1 until StoryState.VERSION) s.copy(version = StoryState.VERSION).sorted() else s

    private val V2_STATE_ONLY = setOf("scenesFrom", "tickets")
    private val V1_NODE_ONLY = setOf("lang", "src", "panels")
    private val V3_STATE_ONLY = setOf("memoriesFrom", "memories")

    /** The exact spelling P6-01a turn 2 wrote for [s] (version 2): today's spelling without the memory fields. */
    internal fun encodeV2(s: StoryState): JsonElement {
        val o = encode(s) as JsonObject
        return JsonObject(o.filterKeys { it !in V3_STATE_ONLY } + ("version" to JsonPrimitive(s.version)))
    }

    /** The exact spelling P5-01 wrote for [s] (version 1): today's spelling without the D241/D447 and memory fields. */
    internal fun encodeV1(s: StoryState): JsonElement {
        val o = encodeV2(s) as JsonObject
        val nodes = (o["nodes"] as JsonArray).map { n -> JsonObject((n as JsonObject).filterKeys { it !in V1_NODE_ONLY }) }
        return JsonObject(o.filterKeys { it !in V2_STATE_ONLY } + ("nodes" to JsonArray(nodes)) + ("version" to JsonPrimitive(s.version)))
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
