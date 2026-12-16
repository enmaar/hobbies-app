package com.hobbies.tracker.story

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState

/**
 * P6-04a save part (G21, D244, D247 option C, D403; design `master-kit/reports/P6-01_P6-04_design.md` §3.2 "Memories"):
 * what the characters remember, as [StoryMemory] records in the story canon (story.db, story version 3, backup format 28).
 * Pure: every rule is unit-tested; [Story] stores the result through the canon's one checked write.
 *
 * - Significant story events are remembered automatically (a finish, a companion's new form, a boss that fell, a raid
 *   cleared, a story choice), once per event, and only events at or after the memory clock (`memoriesFrom`, set once when
 *   the first memory is kept: old history never floods in, like `scenesFrom`).
 * - Conversations (D247 C): a short automatic summary per question topic and game day ("We talked about …"), never the
 *   lines themselves; one shown line is kept word for word only when bookmarked. No transcript exists anywhere.
 * - Edit (an active memory's summary), delete (removed at once: the text is gone, a tombstone with the id stays) and
 *   export (plain text the owner shares themselves).
 * - Tombstones also live outside story.db on this phone ([MemoryTombstones], no-backup storage), because a restore
 *   replaces story.db whole: after every restore the listed ids (and their event refs) are deleted again ([applyTombstones]),
 *   so a memory deleted after a backup stays deleted when that backup is restored on the same phone. On a new phone the
 *   list is empty and such a memory comes back (stated on the G21 card).
 * - Private habits are never a source: there is no prayer, fitness, place, log time, note or rating input (D174, G09).
 */
object Memories {
    const val MAX_SUMMARY = 140
    /** At most this many relevant memories go into any later request (same character, newest first). */
    const val MAX_IN_REQUEST = 5
    /** Event sources (automatic), the conversation summary (D247 C) and the bookmark. */
    val EVENT_SOURCES = setOf("finish", "evolve", "boss", "choice", "raid")
    val SOURCES = EVENT_SOURCES + setOf("talk", "bookmark")

    /** A conversation (summary or bookmark) is personal; an event is the story's. */
    fun scopeOf(source: String) = if (source == "talk" || source == "bookmark") "personal" else "story"

    /** One significant event a character may remember. [values] fill the summary template `mem.<source>`. */
    data class Event(val character: String, val source: String, val ref: String, val at: Long, val values: Map<String, String>)

    fun active(s: StoryState) = s.memories.filter { it.state == StoryRules.MEM_ACTIVE }

    /** The memory clock starts at [now] once (no-op when it already runs). */
    fun start(s: StoryState, now: Long): StoryState = if (s.memoriesFrom > 0 || now <= 0) s else s.copy(memoriesFrom = now)

    /**
     * A summary is one trimmed line of at most [MAX_SUMMARY] characters with no control character (each becomes a space;
     * the same rule [StoryRules] checks, fix check N1), no placeholder, no reward or guilt word.
     */
    fun clean(raw: String): String? {
        val t = raw.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim().take(MAX_SUMMARY).trim()
        return t.takeIf { it.isNotEmpty() && !Regex("\\{[a-z]+\\}").containsMatchIn(it) && !Talk.bannedWords(it) }
    }

    private fun refTomb(character: String, ref: String) = "ref:$character:$ref"

    /** The device tombstones a deleted memory leaves: its id and its event (so the same event is never remembered again). */
    fun tombstonesOf(m: StoryMemory): Set<String> = setOf(m.id, refTomb(m.character, m.ref))

    private fun known(s: StoryState, character: String, ref: String, tombs: Set<String>) =
        s.memories.any { it.character == character && it.ref == ref } || refTomb(character, ref) in tombs

    /**
     * Remembers [events] (automatic): each new one at or after the memory clock, not remembered before (by character and
     * ref, deleted ones included) and not tombstoned on this phone. [mint] makes a fresh `mem_` id. The clock must run.
     */
    fun remember(s: StoryState, events: List<Event>, tombs: Set<String>, mint: () -> String): StoryState {
        if (s.memoriesFrom <= 0) return s
        var out = s
        for (e in events.sortedWith(compareBy({ it.at }, { it.ref }))) {
            if (e.source !in EVENT_SOURCES || e.character !in StoryRules.MEM_CHARACTERS || e.at < s.memoriesFrom) continue
            if (!StoryRules.memoryRefOk(e.ref) || known(out, e.character, e.ref, tombs)) continue
            val tpl = TalkBank.line("mem.${e.source}") ?: continue
            val text = clean(e.values.entries.fold(tpl) { t, (k, v) -> t.replace("{$k}", v) }) ?: continue
            out = out.copy(memories = out.memories + StoryMemory(mint(), e.character, e.source, e.ref, e.at, text, scopeOf(e.source), StoryRules.MEM_ACTIVE))
        }
        return out.sorted()
    }

    /**
     * D247 C: the automatic summary of a conversation: one per question topic ([bubble]) per game day ([day], ISO date),
     * from the local template `mem.talk.<bubble>` (never the lines). Starts the memory clock when needed.
     */
    fun talked(s: StoryState, id: String, character: String, bubble: String, day: String, at: Long, values: Map<String, String>, tombs: Set<String>): StoryState {
        val ref = "talk:$bubble:$day"
        if (!StoryRules.memoryRefOk(ref) || character !in StoryRules.MEM_CHARACTERS || known(s, character, ref, tombs)) return s
        if (s.memoriesFrom > 0 && at < s.memoriesFrom) return s  // the phone's clock went back: never a memory before the clock
        val tpl = TalkBank.line("mem.talk.$bubble") ?: return s
        val text = clean(values.entries.fold(tpl) { t, (k, v) -> t.replace("{$k}", v) }) ?: return s
        val st = start(s, at)
        return st.copy(memories = st.memories + StoryMemory(id, character, "talk", ref, at, text, "personal", StoryRules.MEM_ACTIVE)).sorted()
    }

    /**
     * Bookmarks one shown line (the only way a line is kept word for word). The ref is the line's key + [shownAt], when
     * that line was put on screen: one stable occurrence, so tapping it again (also after an edit or a forget, deleted
     * memories and tombstones included) never keeps a second copy (ChatGPT F03). [at] = the tap.
     */
    fun bookmark(s: StoryState, id: String, character: String, speakerName: String, said: Talk.Said, shownAt: Long, at: Long, tombs: Set<String>): StoryState {
        val ref = "${said.key}@$shownAt"
        if (shownAt <= 0 || !StoryRules.memoryRefOk(ref) || character !in StoryRules.MEM_CHARACTERS || known(s, character, ref, tombs)) return s
        if (s.memoriesFrom > 0 && at < s.memoriesFrom) return s  // the phone's clock went back: never a memory before the clock
        val text = clean((TalkBank.line("mem.bookmark") ?: return s).replace("{speaker}", speakerName).replace("{line}", said.text)) ?: return s
        // A double tap on the same shown line is one bookmark (proof review A F5).
        if (active(s).any { it.source == "bookmark" && it.character == character && it.summary == text }) return s
        val st = start(s, at)
        return st.copy(memories = st.memories + StoryMemory(id, character, "bookmark", ref, at, text, "personal", StoryRules.MEM_ACTIVE)).sorted()
    }

    /** Edits an active memory's summary (one clean line); a blank or refused text, or a deleted memory, changes nothing. */
    fun edit(s: StoryState, id: String, summary: String): StoryState {
        val t = clean(summary) ?: return s
        return s.copy(memories = s.memories.map { if (it.id == id && it.state == StoryRules.MEM_ACTIVE) it.copy(summary = t) else it })
    }

    /** Removed at once: the text is gone, only the tombstone (id, source, ref) stays. */
    fun delete(s: StoryState, id: String): StoryState =
        s.copy(memories = s.memories.map { if (it.id == id) it.copy(summary = "", state = StoryRules.MEM_DELETED) else it })

    /**
     * After a restore (D247): every memory whose id or event is in this phone's tombstones is deleted again. Everything
     * else in the restored canon stays exactly as in the backup.
     */
    fun applyTombstones(s: StoryState, tombs: Set<String>): StoryState = if (tombs.isEmpty()) s else s.copy(memories = s.memories.map {
        if (it.state == StoryRules.MEM_ACTIVE && (it.id in tombs || refTomb(it.character, it.ref) in tombs)) it.copy(summary = "", state = StoryRules.MEM_DELETED) else it
    })

    /** The memories a request for [character] may carry: same character (or shared story ones), newest first, at most 5. */
    fun relevant(s: StoryState, character: String): List<StoryMemory> =
        active(s).filter { it.character == character || (it.scope == "story" && it.character == "all") }
            .sortedWith(compareByDescending<StoryMemory> { it.at }.thenBy { it.id }).take(MAX_IN_REQUEST)

    /** A recall line for one remembered event (at most one per open, chosen stably); conversations are never recalled. */
    fun recall(s: StoryState, character: String, seed: String): String? {
        // Proof review A F2: only event memories are recalled (a bookmark quotes someone; as a phrase it reads wrongly).
        val m = relevant(s, character).firstOrNull { it.scope == "story" } ?: return null
        val keys = if (character == "companion") listOf("recall.cmp.1") else listOf("recall.1", "recall.2")
        val key = keys[Math.floorMod(seed.hashCode(), keys.size)]
        // "{memory}" reads as a phrase: the summary without its final full stop, first letter lower-case (event templates
        // start with "The"/"We", never a name).
        val phrase = m.summary.trimEnd('.').replaceFirstChar { it.lowercase() }
        val line = TalkBank.line(key)?.replace("{memory}", phrase) ?: return null
        // The same output rule as every other line: ≤140 characters, one line, no reward or guilt words.
        return line.takeIf { Talk.check(Talk.Said(Talk.Speaker(character), key, it), StoryView(true, emptyList(), emptyList(), emptyList(), 0), emptyList()) != null }
    }

    /** Plain-text export of the active memories (the owner shares it themselves; nothing is sent by the app). */
    fun export(s: StoryState, zone: java.time.ZoneId): String = buildString {
        append("Hobbies: what your characters remember\n\n")
        for (m in active(s).sortedWith(compareBy({ it.at }, { it.id }))) {
            append(java.time.Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate()).append("  ").append(m.summary).append('\n')
        }
    }

    /** What a free-text request (P6-04b, not built) would send under D246 option A: nothing else exists to send. */
    data class Request(val titleName: String?, val progress: Double?, val canon: List<String>, val message: String, val memories: List<String>)

    fun request(c: Talk.Context, s: StoryState, character: String, message: String, progress: Double?): Request =
        Request(c.title, progress?.coerceIn(0.0, 1.0), c.view.facts.map { it.text }, message.take(500), relevant(s, character).map { it.summary })

    /**
     * The significant events of this phone's hero, titles, logs and story (pure). Never a private habit: the inputs have no
     * prayer, fitness, place or note field. Names pass [TalkLive.safeName] (a name it refuses leaves the event out).
     * - finish: a FINISH log (`finish:<log id>`), the hero remembers the title.
     * - evolve: a companion's new form (`evolve:<item>:<form>`, [SceneEvents]), the companion remembers it.
     * - boss: a won, non-rollout fight (`boss:<encounter id>`), the hero remembers the boss.
     * - raid: a cleared raid (`raid:<monday>` claim), the hero remembers it.
     * - choice: a picked choice on an unlocked node (`choice:<id>`), everyone remembers it.
     */
    fun events(hero: RpgState, items: List<Item>, logs: List<LogEntry>, story: StoryState): List<Event> {
        val out = mutableListOf<Event>()
        val byId = items.associateBy { it.id }
        for (l in logs) if (l.kind == "FINISH") {
            val t = byId[l.itemId]?.let { TalkLive.safeName(Rpg.shortTitle(it.title)) } ?: continue
            out += Event("hero", "finish", "finish:${l.id}", l.at, mapOf("title" to t))
        }
        for (e in SceneEvents.of(hero, null)) when (e.kind) {
            SceneTriggers.EVOLVE -> {
                val name = SceneEvents.itemOf(e.key)?.let { hero.stable.companions[it.toString()]?.name }?.let(TalkLive::safeName) ?: continue
                out += Event("companion", "evolve", e.key, e.at, mapOf("companion" to name))
            }
            SceneTriggers.RAID -> out += Event("hero", "raid", e.key, e.at, emptyMap())
        }
        for (list in hero.stable.encounters.values) for (f in list) if (f.state == Encounters.WON && !f.legacy && f.wonAt > 0) {
            val name = TalkLive.safeName(f.boss.name) ?: continue
            out += Event("hero", "boss", "boss:${f.id}", f.wonAt, mapOf("boss" to name))
        }
        val view = StoryRules.view(story)
        for (c in story.choices) {
            val pick = c.pick ?: continue
            val at = c.pickedAt ?: continue
            if (view.choices.none { it.id == c.id }) continue
            val option = TalkLive.safeName(pick) ?: continue
            out += Event("all", "choice", c.id, at, mapOf("option" to option))
        }
        return out
    }
}
