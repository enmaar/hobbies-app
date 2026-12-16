package com.hobbies.tracker.story

import com.hobbies.tracker.data.Ids
import kotlinx.serialization.Serializable

/**
 * P5-01 (D170): the story canon's records. Pure Kotlin, unit-tested. Phone only (story.db), in the Hobbies backup
 * (format 16), never synced. Ids follow D128: derived `arc:` / `sent:` / `choice:` / `unlock:`, minted `snd_` (story
 * node; minted kinds are 2–4 letters) and `fact_`. Lists are kept sorted by id, so one canon always encodes the same way.
 */
@Serializable
data class Arc(val id: String, val itemId: Long? = null, val archived: Boolean = false)

/**
 * One chapter owed for one real trigger (C06: written when the trigger is recorded, even if no chapter exists yet).
 * [state]: OWED → BOUND (waiting on one node) → UNLOCKED (for good); OWED/BOUND → WITHDRAWN when the trigger was
 * undone before anything was shown (and back to OWED if the same trigger returns: same id, so never twice).
 */
@Serializable
data class Entitlement(
    val id: String, val trigger: String, val arc: String, val cls: String, val at: Long, val state: String, val node: String? = null,
)

/** The media position a node relies on: run [run] of title [itemId] must have been logged to at least [pos]. */
@Serializable
data class MediaNeed(val itemId: Long, val run: Int, val pos: Double)

/** A node only on one branch: valid while choice [choice] is (or may still become) [option]. */
@Serializable
data class Route(val choice: String, val option: String)

/** An older text of a revised node, kept readable (D170: a marked revision, only with the owner's OK). */
@Serializable
data class Revision(val version: Int, val text: String, val assets: List<String>, val note: String, val at: Long)

@Serializable
data class Node(
    val id: String,
    val arc: String,
    val position: Int,
    /** CHAPTER, SCENE (D173: big achievements) or PANELS. */
    val kind: String,
    /** The entitlement class it can fulfil (see [StoryRules.CLASSES]). */
    val cls: String,
    val state: String,
    val canon: Int,
    val deps: List<String> = emptyList(),
    val facts: List<String> = emptyList(),
    val route: Route? = null,
    val media: MediaNeed? = null,
    val text: String = "",
    /** Opaque minted picture asset ids (never node ids, facts or titles in the picture library). */
    val assets: List<String> = emptyList(),
    val version: Int = 1,
    val revisions: List<Revision> = emptyList(),
    /** P6-01a turn 2 (D241, story version 2): the text's language (fixed `en` now; localization-ready). */
    val lang: String = "en",
    /** D241: where the text came from (the writer's job id + validator version, C05 provenance); null = local template or older. */
    val src: Src? = null,
    /** D241: the ordered panel script the manga (P6-02) draws from; empty until P6-02 writes one. */
    val panels: List<Panel> = emptyList(),
)

/** D241: a node text's provenance: the writer job that delivered it and the [DraftCheck.VERSION] that passed it. */
@Serializable
data class Src(val job: String, val check: Int)

/** D241: one panel of a node's panel script: an opaque picture asset id (null until drawn), its plain alt text, a caption, lines. */
@Serializable
data class Panel(val asset: String? = null, val alt: String = "", val caption: String = "", val lines: List<PanelLine> = emptyList())

/** D241: one spoken line in a panel; [speaker] is a character id or a role word ("hero", "companion", "narrator"). */
@Serializable
data class PanelLine(val speaker: String, val text: String)

/**
 * P6-01a turn 2 (D447): one writer request of the story desk, kept in story.db so a restart keeps the tries (D154), the
 * duplicate-delivery check and the branch-cancel list. [job] and [target] are the only ids that ever leave the phone; the
 * mapping to [node] lives only here. [state]: OPEN → STORED / REFUSED / CANCELLED (final; never removed).
 */
@Serializable
data class DeskTicket(val job: String, val target: String, val node: String, val state: String)

@Serializable
data class FactVersion(val v: Int, val text: String, val by: String, val vis: String)

@Serializable
data class Fact(val id: String, val kind: String, val versions: List<FactVersion>)

@Serializable
data class Choice(
    val id: String, val node: String, val options: List<String>, val pick: String? = null, val pickedAt: Long? = null, val locked: Boolean = false,
)

/** Append-only, exactly one per entitlement: the I09 story unlock event. */
@Serializable
data class UnlockRecord(val id: String, val ent: String, val node: String, val at: Long, val canon: Int)

/** The monotonic media frontier of one run of one title (only ever raised, from logged progress). */
@Serializable
data class Frontier(val itemId: Long, val run: Int, val pos: Double) { val key: String get() = "$itemId:$run" }

/**
 * P6-04a save part (D244, D247, D403): one thing a character remembers. [id] = minted `mem_<32 hex>`. [character] = who
 * remembers it (`hero`, `companion`, `all`); [source] = what made it ([Memories.SOURCES]); [ref] = the stable event it
 * came from (a claim, unlock, choice or form id; `talk:<bubble>:<game day>` for a conversation summary; `<line key>@<time>`
 * for a bookmark), so one event is remembered once. [summary] = a short local-template text (at most
 * [Memories.MAX_SUMMARY] characters, no transcript). [state] ACTIVE or DELETED: a deleted memory keeps only its id, source
 * and ref (its text is gone at once) and never comes back by a normal write. [scope] `story` (an event) or `personal`
 * (a conversation). Phone only: story.db and the Hobbies backup (format 28), never synced or sent (D246 summaries only
 * for P6-04b's request, not built).
 */
@Serializable
data class StoryMemory(
    val id: String, val character: String, val source: String, val ref: String, val at: Long,
    val summary: String, val scope: String, val state: String,
)

@Serializable
data class StoryState(
    /** Story section version: 1 = P5-01 (formats 16–26), 2 = P6-01a turn 2 (D241, format 27), 3 = P6-04a (memories, format 28). Older canons are upgraded on read. */
    val version: Int = VERSION,
    /** Set once when the story is switched on (0 = off). Nothing before it earns story (C05, B40-T01). */
    val storyFrom: Long = 0,
    val canon: Int = 1,
    val arcs: List<Arc> = emptyList(),
    val ents: List<Entitlement> = emptyList(),
    val nodes: List<Node> = emptyList(),
    val facts: List<Fact> = emptyList(),
    val choices: List<Choice> = emptyList(),
    val unlocks: List<UnlockRecord> = emptyList(),
    val frontiers: List<Frontier> = emptyList(),
    /** D243 (story version 2): big achievements at or after this time earn a scene; 0 = the story engine is off. Set once. */
    val scenesFrom: Long = 0,
    /** D447 (story version 2): the story desk's writer requests, sorted by job id. */
    val tickets: List<DeskTicket> = emptyList(),
    /** D403 (story version 3): automatic event memories count only events at or after this time; 0 = memories never started. Set once. */
    val memoriesFrom: Long = 0,
    /** D244/D247 (story version 3): what the characters remember, sorted by id; never removed (a delete keeps a tombstone). */
    val memories: List<StoryMemory> = emptyList(),
) {
    companion object { const val VERSION = 3 }
    val active: Boolean get() = storyFrom > 0
    val isEmpty: Boolean get() = this == StoryState()
    fun node(id: String) = nodes.firstOrNull { it.id == id }
    fun ent(id: String) = ents.firstOrNull { it.id == id }
    fun choice(id: String) = choices.firstOrNull { it.id == id }
    fun frontier(itemId: Long, run: Int) = frontiers.firstOrNull { it.itemId == itemId && it.run == run }?.pos

    /** The fixed order every list is kept in. */
    fun sorted() = copy(
        arcs = arcs.sortedBy { it.id }, ents = ents.sortedBy { it.id }, nodes = nodes.sortedBy { it.id }, facts = facts.sortedBy { it.id },
        choices = choices.sortedBy { it.id }, unlocks = unlocks.sortedBy { it.id }, frontiers = frontiers.sortedBy { it.key },
        tickets = tickets.sortedBy { it.job }, memories = memories.sortedBy { it.id },
    )
}

/** A real trigger seen in the hero (a recorded reward or completion). [live] false = taken back (Undo, withdrawn finish). */
data class Trigger(val kind: String, val parts: List<Any>, val arc: String, val cls: String, val at: Long, val live: Boolean) {
    val entId: String get() = Ids.derived(StoryRules.ENT, kind, *parts.toTypedArray())
    val unlockId: String get() = Ids.derived(StoryRules.UNLOCK, kind, *parts.toTypedArray())
}

/**
 * Story code never puts story text into an error: only these fixed codes (crash and error texts go online in the
 * status record, so a locked string must never reach them).
 */
class StoryError(val code: String) : Exception(code)

/**
 * What an AI draft may carry in P6 (P5-01 has no model): text, panels and proposed facts only. It has no field for XP,
 * gold, items, activity, entitlements, unlocks or choices (a test checks the field names), so a draft can't grant anything.
 */
@Serializable
data class StoryDraft(val text: String, val panels: List<String> = emptyList(), val facts: List<DraftFact> = emptyList())

@Serializable
data class DraftFact(val kind: String, val text: String)
