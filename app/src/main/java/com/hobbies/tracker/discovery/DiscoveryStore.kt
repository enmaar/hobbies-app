package com.hobbies.tracker.discovery

import com.hobbies.tracker.data.MediaType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** One category's cached result: when it was last fetched fine, and the last refresh's error (null = it worked). */
@Serializable
data class CategoryCache(val candidates: List<Candidate> = emptyList(), val fetchedAt: Long = 0, val lastError: String? = null, val triedAt: Long = 0)

/**
 * P7-01 proof storage (D271): one phone-only atomic file `files/discovery.json`, like D78/D83/D90. Not in the Hobbies
 * backup, not synced, not in Android's own backup (backup_rules.xml lists files one by one; this one is not listed).
 * Losing it only resets the cached lists and the taste feedback. Never holds the owner's titles, only source answers,
 * the source genres of linked titles (by local item id) and like / not-for-me feedback.
 */
@Serializable
data class DiscoveryState(
    val v: Int = 1,
    val categories: Map<MediaType, CategoryCache> = emptyMap(),
    val feedback: List<Feedback> = emptyList(),
    val libraryTags: Map<Long, List<String>> = emptyMap(),
    val top: Int = Discovery.TOP_DEFAULT,
    /** P7-01 review F8: the daily background refresh (the owner can switch it off; G23 opt-out). */
    val daily: Boolean = true,
) {
    /**
     * A refresh merged in: a category that answered replaces its cache; one that failed keeps its last good list and
     * records the error (AC3: honest "offline, showing the last result", never an empty fake list).
     */
    fun merged(answers: List<SourceAnswer>, now: Long, tags: Map<Long, List<String>>?): DiscoveryState {
        val next = categories.toMutableMap()
        answers.forEach { a ->
            val old = next[a.category] ?: CategoryCache()
            next[a.category] = if (a.error == null) CategoryCache(a.candidates, now, null, now) else old.copy(lastError = a.error, triedAt = now)
        }
        // Review M1/F1: fresh tags win per title; a title whose look-up failed (offline, one source down) keeps its
        // earlier tags, so an offline Refresh shows the last result in the same order.
        return copy(categories = next, libraryTags = libraryTags + (tags ?: emptyMap()))
    }

    /** One feedback per candidate: a new verdict replaces the old one; [verdict] null removes it (Undo). */
    fun withFeedback(c: Candidate, verdict: Verdict?, reason: DislikeReason? = null, now: Long): DiscoveryState =
        copy(feedback = feedback.filter { it.key != c.key } + listOfNotNull(
            verdict?.let { Feedback(c.key, c.category, it, if (it == Verdict.DISLIKE) reason ?: DislikeReason.JUST_HIDE else null, c.tags, c.length, now) },
        ))

    fun allCandidates(): List<Candidate> = categories.values.flatMap { it.candidates }
}

class DiscoveryStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** The saved state, or a fresh one when the file is missing or unreadable (a broken file only resets the proof). */
    fun read(): DiscoveryState = runCatching { if (file.exists()) json.decodeFromString(DiscoveryState.serializer(), file.readText()) else null }.getOrNull() ?: DiscoveryState()

    /** Written whole through a checked temp file and a rename, so a crash leaves the old or the new file, never half. */
    fun write(s: DiscoveryState) {
        file.parentFile?.mkdirs()
        com.hobbies.tracker.backup.LocalFiles.writeAtomic(file, json.encodeToString(DiscoveryState.serializer(), s))
    }

    companion object {
        const val FILE = "discovery.json"
    }
}
