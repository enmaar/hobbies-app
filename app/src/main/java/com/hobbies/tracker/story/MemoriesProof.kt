package com.hobbies.tracker.story

/**
 * P6-04 proof (P6-04p, G21, D247 recommended option A, design §3.2 "Memories"; kept for the proof screen only since the
 * real memories ([Memories], P6-04a save part) are stored): what characters remember, in memory only
 * (the real `mem_` record kind, its story.db rows and backup format come with P6-04a; this proof registers no id kind
 * and changes no save). Significant story events are remembered automatically; a conversation only when its line is
 * bookmarked; no transcript is ever kept. Delete removes at once and leaves a tombstone (the id only, no text) that
 * re-deletes the memory after restoring an older copy on the same phone.
 */
object MemoriesProof {
    const val MAX_SUMMARY = 140
    /** At most this many relevant memories go into any later request (same character, newest first). */
    const val MAX_IN_REQUEST = 5
    val SOURCES = setOf("finish", "evolve", "boss", "choice", "raid", "bookmark")

    data class Memory(
        val id: String, val character: String, val source: String, val ref: String, val at: Long,
        val summary: String, val scope: String = "story", val deleted: Boolean = false,
    )

    /** [tombstones] = deleted memory ids and (review B2) their event refs, so replaying a deleted event never brings it back. */
    data class Book(val list: List<Memory> = emptyList(), val tombstones: Set<String> = emptySet()) {
        val active get() = list.filter { !it.deleted }
    }

    /**
     * A big story event remembered automatically. [ref] = its stable event id (an unlock or claim id), so the same event
     * is remembered once. Private habits are not a source (there is no such source: D174, G09).
     */
    fun remember(b: Book, id: String, character: String, source: String, ref: String, at: Long, values: Map<String, String>): Book {
        if (source !in SOURCES || source == "bookmark" || b.list.any { it.ref == ref && it.character == character } || refTomb(character, ref) in b.tombstones) return b
        val tpl = TalkBank.line("mem.$source") ?: return b
        val text = values.entries.fold(tpl) { t, (k, v) -> t.replace("{$k}", v) }.take(MAX_SUMMARY)
        return b.copy(list = b.list + Memory(id, character, source, ref, at, text))
    }

    /** Bookmarks one shown line (the only way a conversation is remembered). [ref] = the line's key + when it was said. */
    fun bookmark(b: Book, id: String, character: String, speakerName: String, said: Talk.Said, at: Long): Book {
        val ref = "${said.key}@$at"
        // A double tap on the same shown line is one bookmark (review A F5).
        if (b.active.any { it.source == "bookmark" && it.character == character && it.summary.endsWith("\"${said.text}\"".take(MAX_SUMMARY)) }) return b
        if (b.list.any { it.ref == ref }) return b
        val text = (TalkBank.line("mem.bookmark") ?: "").replace("{speaker}", speakerName).replace("{line}", said.text).take(MAX_SUMMARY)
        return b.copy(list = b.list + Memory(id, character, "bookmark", ref, at, text, scope = "personal"))
    }

    fun edit(b: Book, id: String, summary: String): Book =
        if (summary.isBlank()) b else b.copy(list = b.list.map { if (it.id == id && !it.deleted) it.copy(summary = summary.trim().take(MAX_SUMMARY)) else it })

    /** Removed at once: the text is gone, only a tombstone (id) stays. */
    fun delete(b: Book, id: String): Book = b.copy(
        list = b.list.map { if (it.id == id) it.copy(summary = "", deleted = true) else it },
        tombstones = b.tombstones + id + listOfNotNull(b.list.firstOrNull { it.id == id }?.let { refTomb(it.character, it.ref) }),
    )

    private fun refTomb(character: String, ref: String) = "ref:$character:$ref"

    /**
     * Restoring an older copy (a backup made before a delete) on the same phone: the device's tombstones are applied
     * again, so a deleted memory stays deleted. On a new phone the tombstones are empty: such a memory comes back (G21 card).
     */
    fun restore(fromBackup: List<Memory>, deviceTombstones: Set<String>): Book =
        Book(fromBackup.map { if (it.id in deviceTombstones) it.copy(summary = "", deleted = true) else it }, deviceTombstones)

    /** The memories a request for [character] may carry: same character (or shared story ones), newest first, at most 5. */
    fun relevant(b: Book, character: String): List<Memory> =
        b.active.filter { it.character == character || (it.scope == "story" && it.character == "all") }.sortedByDescending { it.at }.take(MAX_IN_REQUEST)

    /** A recall line for one remembered moment (at most one per open, chosen stably). */
    fun recall(b: Book, character: String, seed: String): String? {
        // Review A F2: only event memories are recalled (a bookmark quotes someone; as a phrase it reads wrongly).
        val m = relevant(b, character).firstOrNull { it.source != "bookmark" } ?: return null
        val keys = if (character == "companion") listOf("recall.cmp.1") else listOf("recall.1", "recall.2")
        val key = keys[Math.floorMod(seed.hashCode(), keys.size)]
        // "{memory}" reads as a phrase: the summary without its final full stop, first letter lower-case (templates
        // start with "The"/"We", never a name).
        val phrase = m.summary.trimEnd('.').replaceFirstChar { it.lowercase() }
        val line = TalkBank.line(key)?.replace("{memory}", phrase) ?: return null
        // The same output rule as every other line: ≤140 characters, one line, no reward or guilt words.
        return line.takeIf { Talk.check(Talk.Said(Talk.Speaker(character), key, it), StoryView(true, emptyList(), emptyList(), emptyList(), 0), emptyList()) != null }
    }

    /** What a free-text request (P6-04b, not built) would send under D246 option A: nothing else exists to send. */
    data class Request(val titleName: String?, val progress: Double?, val canon: List<String>, val message: String, val memories: List<String>)

    fun request(c: Talk.Context, b: Book, character: String, message: String, progress: Double?): Request =
        Request(c.title, progress?.coerceIn(0.0, 1.0), c.view.facts.map { it.text }, message.take(500), relevant(b, character).map { it.summary })
}
