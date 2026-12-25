package com.hobbies.tracker.story

import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.rpg.RpgState

/** What the spoiler wall lets out: unlocked nodes, the visible version of each fact, the owed count. Nothing locked. */
data class StoryView(
    val active: Boolean,
    val nodes: List<VisibleNode>,
    val facts: List<VisibleFact>,
    val choices: List<VisibleChoice>,
    /** Chapters earned but not written yet. Counts only OWED/BOUND entitlements, never prepared nodes. */
    val owed: Int,
)
/** [panels]: the node's D241 panel script (P6-02a same-scene reader); empty = the readers pair paragraphs with [assets]. */
data class VisibleNode(val id: String, val arc: String, val position: Int, val kind: String, val text: String, val assets: List<String>, val revised: Boolean, val older: List<Revision>,
                       val panels: List<Panel> = emptyList())
data class VisibleFact(val id: String, val kind: String, val text: String, val v: Int)
data class VisibleChoice(val id: String, val node: String, val options: List<String>, val pick: String?, val locked: Boolean)

/** A title finished before the story began: a legend of the hero's past in the prologue. Grants nothing. */
data class Legend(val itemId: Long, val run: Int, val title: String, val finishedAt: Long)

/**
 * P5-01 (D170–D173): the deterministic story rules. No AI, no rewards: nothing here changes the hero, XP, gold or items.
 */
object StoryRules {
    // D128 kinds (registered in Ids.KINDS).
    const val ARC = "arc"; const val ENT = "sent"; const val NODE = "snd"; const val FACT = "fact"; const val CHOICE = "choice"; const val UNLOCK = "unlock"

    const val OWED = "OWED"; const val BOUND = "BOUND"; const val UNLOCKED = "UNLOCKED"; const val WITHDRAWN = "WITHDRAWN"
    const val PLANNED = "PLANNED"; const val PREPARED = "PREPARED"; const val REVISED = "REVISED"; const val CANCELLED = "CANCELLED"
    val ENT_STATES = setOf(OWED, BOUND, UNLOCKED, WITHDRAWN)
    val NODE_STATES = setOf(PLANNED, PREPARED, UNLOCKED, REVISED, CANCELLED)
    val NODE_KINDS = setOf("CHAPTER", "SCENE", "PANELS")
    /** Entitlement classes: a true finish earns a chapter, an encounter victory a short panel sequence, a big achievement a scene (D173). */
    const val CHAPTER = "chapter"; const val PANELS = "panels"; const val SCENE = "scene"
    val CLASSES = setOf(CHAPTER, PANELS, SCENE)
    const val CANON = "canon"; const val BELIEF = "belief"; const val DRAFT = "draft"
    val VIS = setOf(CANON, BELIEF, DRAFT)
    val FACT_KINDS = setOf("character", "place", "faction", "magic", "artifact", "mystery", "event")
    const val MAIN = "arc:main"

    fun unlocked(n: Node) = n.state == UNLOCKED || n.state == REVISED
    fun titleArc(itemId: Long) = Ids.derived(ARC, "t$itemId")

    // ---------------------------------------------------------------- triggers (from recorded rewards only, C05)

    /**
     * The story triggers in the hero. In P5-01 only a true finish: every completion record, one trigger per title run (a
     * finish marked by mistake and later made real is the same trigger, D172). A finish also pays its boss `kill:` reward,
     * so kills are NOT separate triggers (that would earn two chapters for one finish). Encounter victories, checkpoints,
     * boss stages and big achievements (D173) become triggers with the batches that produce them; private habit
     * milestones never do (G09: they stay in the private box).
     */
    fun triggers(hero: RpgState): List<Trigger> {
        val out = mutableListOf<Trigger>()
        for ((key, runs) in hero.stable.runs) {
            val itemId = key.toLongOrNull()?.takeIf { it > 0 } ?: continue
            runs.records.groupBy { it.run }.forEach { (run, recs) ->
                if (run < 1) return@forEach
                val live = recs.filter { !it.withdrawn }
                val at = (live.ifEmpty { recs }).minOf { it.finishedAt }
                out += Trigger("finish", listOf(itemId, run), titleArc(itemId), CHAPTER, at, live.isNotEmpty())
            }
        }
        // P5-06a (I04 producer, D207): a catch-up win earns a chapter entitlement apart from the finish (`sent:enc:<item>:<run>:<ord>`).
        // A finish win is the finish trigger above (never two chapters for one finish); wins are never taken back (fix forward).
        for (e in com.hobbies.tracker.rpg.Encounters.storyWins(hero.stable)) {
            if (e.item <= 0 || e.run < 1 || e.ord < 1) continue
            out += Trigger("enc", listOf(e.item, e.run, e.ord), titleArc(e.item), CHAPTER, e.wonAt, true)
        }
        // P5-09 (D218, C03 order): a companion's first standing fall and its first revival each earn one SCENE entitlement on
        // the title arc (`sent:cfell:<item>`, `sent:crise:<item>`). An undone fall is not live (entitlement withdrawn); a
        // later fall or revival reuses the same id, so repeats never farm scenes. Pending art; P6-02 fulfils.
        for ((key, c) in hero.stable.companions) {
            val itemId = key.toLongOrNull()?.takeIf { it > 0 } ?: continue
            if (c.item != itemId) continue
            val falls = c.life.filter { it.kind == com.hobbies.tracker.rpg.Companions.FELL }
            val fell = falls.firstOrNull { !it.undone } ?: falls.firstOrNull()
            if (fell != null) out += Trigger("cfell", listOf(itemId), titleArc(itemId), SCENE, fell.at, !fell.undone)
            c.life.firstOrNull { it.kind == com.hobbies.tracker.rpg.Companions.REVIVED }?.let {
                out += Trigger("crise", listOf(itemId), titleArc(itemId), SCENE, it.at, true)
            }
        }
        return out.sortedWith(compareBy({ it.at }, { it.entId }))
    }

    /** The legends of the prologue: completions before [storyFrom] (unknown dates never count as after). */
    fun prologue(hero: RpgState, storyFrom: Long): List<Legend> = if (storyFrom <= 0) emptyList() else
        hero.stable.runs.values.flatMap { it.records }.filter { !it.withdrawn && it.finishedAt < storyFrom }
            .map { Legend(it.itemId, it.run, it.title, it.finishedAt) }.sortedWith(compareBy({ it.finishedAt }, { it.itemId }))

    /**
     * The logged position of a title in its own units (chapter, %, or season×10000+episode), or null
     * when nothing was logged. Only the owner's logged progress: never provider metadata (lengths, episode lists).
     */
    fun position(i: Item): Double? = when (i.type) {
        MediaType.MANGA, MediaType.AUDIOBOOK -> i.chapter.takeIf { it > 0 }?.toDouble()
        MediaType.EBOOK -> i.percent.takeIf { it > 0 }?.toDouble()
        // Season and episode as the owner logged them (season × 10000 + episode): no provider episode lists needed.
        MediaType.ANIME, MediaType.SERIES -> if (i.episode > 0 && i.season >= 1) (i.season * 10000L + i.episode).toDouble() else null
        // Percent only: hours are another unit and can't share one frontier with it.
        MediaType.GAME -> i.percent.takeIf { it > 0 }?.toDouble()
    }

    // ---------------------------------------------------------------- reconcile (start-up and after hero changes)

    /**
     * Brings the canon in line with the recorded triggers (C03 order: the hero claim exists → entitlement → unlock;
     * never the other way). Idempotent. Off (no storyFrom) = no change. [seen] = positions logged now (raises frontiers only).
     */
    fun reconcile(s0: StoryState, triggers: List<Trigger>, seen: List<Frontier>, now: Long): Pair<StoryState, List<UnlockRecord>> {
        if (!s0.active) return s0 to emptyList()
        var s = raiseFrontiers(s0, seen)
        for (t in triggers) {
            if (t.at < s.storyFrom) continue
            val e = s.ent(t.entId)
            s = when {
                e == null && t.live -> ensureArc(s, t.arc).let { it.copy(ents = it.ents + Entitlement(t.entId, t.kind, t.arc, t.cls, t.at, OWED)) }
                e != null && e.state == WITHDRAWN && t.live -> replaceEnt(s, e.copy(state = OWED, node = null))
                e != null && (e.state == OWED || e.state == BOUND) && !t.live -> replaceEnt(s, e.copy(state = WITHDRAWN, node = null))
                else -> s
            }
        }
        // Oldest entitlement first; repeated until nothing more unlocks (an unlock can open a node another one waits for).
        val events = mutableListOf<UnlockRecord>()
        do {
            val before = events.size
            for (e in s.ents.filter { it.state == OWED || it.state == BOUND }.sortedWith(compareBy({ it.at }, { it.id }))) {
                val cur = s.ent(e.id)!!
                val candidate = cur.node?.let { s.node(it) }?.takeIf { it.state == PREPARED } ?: nextNode(s, cur) ?: continue
                if (unlockProblem(s, cur, candidate, now) == null) {
                    s = unlock(s, cur.id, candidate.id, now)
                    events += s.unlocks.first { it.ent == cur.id }
                } else if (cur.node != candidate.id) s = replaceEnt(s, cur.copy(state = BOUND, node = candidate.id))
            }
        } while (events.size > before)
        return s.sorted() to events
    }

    /** The first prepared node of the entitlement's arc and class, in story order, that no other entitlement waits for. */
    private fun nextNode(s: StoryState, e: Entitlement): Node? {
        // P6-01p review: a scene is written for its own event and bound to it by the scene writer, never picked here,
        // so a scene left over by an undone event can't be handed to another one. (No scene producer exists before P6-01a.)
        if (e.cls == SCENE) return null
        val taken = s.ents.filter { it.id != e.id && it.state == BOUND }.mapNotNull { it.node }.toSet()
        return s.nodes.filter { it.arc == e.arc && it.cls == e.cls && it.state == PREPARED && it.id !in taken && routeOpen(s, it) }
            .minWithOrNull(compareBy({ it.position }, { it.id }))
    }

    private fun routeOpen(s: StoryState, n: Node): Boolean = n.route?.let { r -> s.choice(r.choice)?.pick.let { it == null || it == r.option } } ?: true

    fun raiseFrontiers(s: StoryState, seen: List<Frontier>): StoryState {
        if (seen.isEmpty()) return s
        val m = s.frontiers.associateBy { it.key }.toMutableMap()
        for (f in seen) { if (f.itemId <= 0 || f.run < 1 || f.pos.isNaN() || f.pos <= 0) continue
            val old = m[f.key]; if (old == null || f.pos > old.pos) m[f.key] = f }
        return s.copy(frontiers = m.values.sortedBy { it.key })
    }

    // ---------------------------------------------------------------- unlock (deterministic)

    /** Why [n] can't fulfil [e] now (a fixed code), or null when every rule holds. */
    fun unlockProblem(s: StoryState, e: Entitlement, n: Node, now: Long): String? {
        if (!s.active) return "off"
        if (e.state != OWED && e.state != BOUND) return "ent-state"
        if (e.state == BOUND && e.node != n.id) return "ent-bound-elsewhere"
        if (e.at < s.storyFrom) return "before-story"
        if (s.unlocks.any { it.ent == e.id }) return "ent-already-unlocked"
        if (n.state != PREPARED) return "node-state"
        if (n.arc != e.arc || n.cls != e.cls) return "node-class"
        if (n.deps.any { d -> s.node(d)?.let { unlocked(it) } != true }) return "deps"
        if (n.facts.any { f -> visibleFact(s, f) == null }) return "facts"
        n.route?.let { r -> if (s.choice(r.choice)?.pick != r.option) return "choice" }
        n.media?.let { m -> val f = s.frontier(m.itemId, m.run); if (f == null || m.pos > f) return "media" }
        if (n.canon != s.canon) validationProblem(s, n)?.let { return it }
        return null
    }

    /** The validator a prepared node passes again when the canon moved on (references still exist and are not cancelled). */
    fun validationProblem(s: StoryState, n: Node): String? {
        if (n.deps.any { d -> s.node(d).let { it == null || it.state == CANCELLED } }) return "deps-gone"
        if (n.facts.any { f -> s.facts.none { it.id == f } }) return "facts-gone"
        n.route?.let { r -> val c = s.choice(r.choice) ?: return "choice-gone"; if (r.option !in c.options) return "choice-gone" }
        return null
    }

    fun unlock(s: StoryState, entId: String, nodeId: String, now: Long): StoryState {
        val e = s.ent(entId) ?: throw StoryError("unlock:no-ent")
        val n = s.node(nodeId) ?: throw StoryError("unlock:no-node")
        unlockProblem(s, e, n, now)?.let { throw StoryError("unlock:$it") }
        val unlockId = unlockIdOf(e.id)
        val chosen = n.route?.choice
        return s.copy(
            nodes = s.nodes.map { if (it.id == n.id) it.copy(state = UNLOCKED, canon = s.canon) else it },
            ents = s.ents.map { if (it.id == e.id) it.copy(state = UNLOCKED, node = n.id) else it },
            unlocks = s.unlocks + UnlockRecord(unlockId, e.id, n.id, now, s.canon),
            choices = s.choices.map { if (it.id == chosen) it.copy(locked = true) else it },
        ).sorted()
    }

    // ---------------------------------------------------------------- the spoiler wall's view

    /** The newest version of a fact whose introducing node is unlocked (canon or a character's belief; never a draft). */
    fun visibleFact(s: StoryState, factId: String): FactVersion? = s.facts.firstOrNull { it.id == factId }?.versions
        ?.filter { v -> v.vis != DRAFT && s.node(v.by)?.let { unlocked(it) } == true }?.maxByOrNull { it.v }

    fun view(s: StoryState): StoryView = StoryView(
        active = s.active,
        nodes = s.nodes.filter { unlocked(it) }.sortedWith(compareBy({ it.arc }, { it.position }, { it.id }))
            .map { VisibleNode(it.id, it.arc, it.position, it.kind, it.text, it.assets, it.revisions.isNotEmpty(), it.revisions, it.panels) },
        facts = s.facts.mapNotNull { f -> visibleFact(s, f.id)?.let { VisibleFact(f.id, f.kind, it.text, it.v) } },
        choices = s.choices.filter { c -> s.node(c.node)?.let { unlocked(it) } == true }.map { VisibleChoice(it.id, it.node, it.options, it.pick, it.locked) },
        owed = s.ents.count { it.state == OWED || it.state == BOUND },
    )

    // ---------------------------------------------------------------- planning, choices, corrections

    fun activate(s: StoryState, now: Long): StoryState = if (s.active) s else s.copy(storyFrom = now)

    fun ensureArc(s: StoryState, id: String): StoryState = if (s.arcs.any { it.id == id }) s else
        s.copy(arcs = (s.arcs + Arc(id, id.removePrefix("$ARC:t").toLongOrNull().takeIf { id != MAIN })).sortedBy { it.id })

    /** A new node (PLANNED or PREPARED) with a fresh minted id; a cancelled node's id is never reused (its row stays). */
    fun plan(s: StoryState, n: Node): StoryState {
        if (!isMinted(n.id, NODE) || s.node(n.id) != null) throw StoryError("plan:id")
        if (n.state != PLANNED && n.state != PREPARED) throw StoryError("plan:state")
        if (n.kind !in NODE_KINDS || n.cls !in CLASSES || n.position < 0) throw StoryError("plan:kind")
        if (s.arcs.none { it.id == n.arc }) throw StoryError("plan:arc")
        if (n.revisions.isNotEmpty() || n.version != 1) throw StoryError("plan:version")
        val c = n.copy(canon = s.canon)
        validationProblem(s, c)?.let { throw StoryError("plan:$it") }
        return s.copy(nodes = s.nodes + c).sorted()
    }

    /** Writes or fixes a locked node freely (nobody has read it): new canon version (§3.6). */
    fun prepare(s: StoryState, nodeId: String, text: String, assets: List<String>): StoryState {
        val n = s.node(nodeId) ?: throw StoryError("prepare:no-node")
        if (n.state != PLANNED && n.state != PREPARED) throw StoryError("prepare:state")
        val canon = s.canon + 1
        // D241: new text, so the old provenance no longer describes it (the desk sets the new `src` in the same change).
        return s.copy(canon = canon, nodes = s.nodes.map { if (it.id == nodeId) it.copy(state = PREPARED, text = text, assets = assets, canon = canon, src = null) else it })
    }

    /** A new version of a fact, introduced by a node nobody has read yet (so visible canon never changes behind the reader). */
    fun addFact(s: StoryState, factId: String, kind: String, text: String, by: String, vis: String): StoryState {
        if (!isMinted(factId, FACT) || kind !in FACT_KINDS || vis !in VIS) throw StoryError("fact:bad")
        val n = s.node(by) ?: throw StoryError("fact:no-node")
        if (n.state != PLANNED && n.state != PREPARED) throw StoryError("fact:node-state")
        val old = s.facts.firstOrNull { it.id == factId }
        if (old != null && old.kind != kind) throw StoryError("fact:kind")
        val f = Fact(factId, kind, (old?.versions.orEmpty() + FactVersion((old?.versions?.maxOf { it.v } ?: 0) + 1, text, by, vis)))
        return s.copy(canon = s.canon + 1, facts = (s.facts.filter { it.id != factId } + f).sortedBy { it.id })
    }

    fun addChoice(s: StoryState, nodeId: String, options: List<String>): StoryState {
        if (s.node(nodeId) == null || options.size < 2 || options.distinct() != options) throw StoryError("choice:bad")
        val id = Ids.derived(CHOICE, nodeId.removePrefix("${NODE}_"))
        if (s.choice(id) != null) throw StoryError("choice:exists")
        return s.copy(choices = (s.choices + Choice(id, nodeId, options)).sortedBy { it.id })
    }

    /**
     * The owner's confirmed pick (FQ09). Allowed once its question was shown (asking node unlocked) and until a node that
     * depends on it unlocks. Cancels only PLANNED/PREPARED nodes of the other options and everything depending on them;
     * unlocked chapters, entitlements and unlock records are never touched. The open desk tickets of the cancelled nodes
     * are closed (CANCELLED) in the same change. Returns the cancelled node ids (their queued jobs are cancelled through
     * the generation queue by the caller; money spent stays spent, C02).
     */
    fun choose(s: StoryState, choiceId: String, option: String, now: Long): Pair<StoryState, List<String>> {
        val c = s.choice(choiceId) ?: throw StoryError("choose:no-choice")
        if (c.locked) throw StoryError("choose:locked")
        if (option !in c.options) throw StoryError("choose:option")
        if (s.node(c.node)?.let { unlocked(it) } != true) throw StoryError("choose:not-shown")
        if (c.pick == option) return s to emptyList()
        val cancel = mutableSetOf<String>()
        s.nodes.filter { it.route?.choice == choiceId && it.route.option != option && it.state in setOf(PLANNED, PREPARED) }.forEach { cancel += it.id }
        var grew = true
        while (grew) {
            grew = false
            // A fact whose every version comes from a cancelled node will never be visible: nodes needing it go too.
            val gone = cancel + s.nodes.filter { it.state == CANCELLED }.map { it.id }
            val deadFacts = s.facts.filter { f -> f.versions.all { it.by in gone } }.map { it.id }.toSet()
            s.nodes.filter { it.id !in cancel && it.state in setOf(PLANNED, PREPARED) && (it.deps.any { d -> d in cancel } || it.facts.any { f -> f in deadFacts }) }
                .forEach { cancel += it.id; grew = true }
        }
        val out = s.copy(
            choices = s.choices.map { if (it.id == choiceId) it.copy(pick = option, pickedAt = now) else it },
            nodes = s.nodes.map { if (it.id in cancel) it.copy(state = CANCELLED) else it },
            ents = s.ents.map { if (it.state == BOUND && it.node in cancel) it.copy(state = OWED, node = null) else it },
            // ChatGPT closeout F03: the cancelled nodes' open requests close in the same change (D447: kept, never removed).
            tickets = s.tickets.map { if (it.state == TICKET_OPEN && it.node in cancel) it.copy(state = TICKET_CANCELLED) else it },
        ).sorted()
        return out to cancel.sorted()
    }

    /** A marked revision of an unlocked node: only with the owner's OK; the old text stays readable (D170). */
    fun revise(s: StoryState, nodeId: String, text: String, assets: List<String>, note: String, ownerOk: Boolean, now: Long): StoryState {
        if (!ownerOk) throw StoryError("revise:needs-owner")
        val n = s.node(nodeId) ?: throw StoryError("revise:no-node")
        if (!unlocked(n)) throw StoryError("revise:locked-node")
        if (note.isBlank()) throw StoryError("revise:note")
        // D241 (review B F2): the owner's rewrite is not the writer job's text, so its provenance goes (the old text and its
        // version stay in the revision list).
        val r = n.copy(state = REVISED, text = text, assets = assets, version = n.version + 1, src = null,
            revisions = n.revisions + Revision(n.version, n.text, n.assets, note, now))
        return s.copy(nodes = s.nodes.map { if (it.id == nodeId) r else it })
    }

    private fun replaceEnt(s: StoryState, e: Entitlement) = s.copy(ents = s.ents.map { if (it.id == e.id) e else it })

    // ---------------------------------------------------------------- safety checks

    /**
     * Why going from [old] to [new] would break the canon's promises, or null. Every normal write passes it (a restore
     * replaces the canon exactly and does not): nothing is removed, an unlocked node stays unlocked and its text only
     * changes with a kept revision, an unlocked entitlement and every unlock record stay, storyFrom is set once, frontiers
     * only rise, a locked choice keeps its pick.
     */
    fun transitionProblem(old: StoryState, new: StoryState): String? {
        if (old.active && new.storyFrom != old.storyFrom) return "storyFrom"
        if (old.scenesFrom > 0 && new.scenesFrom != old.scenesFrom) return "scenesFrom"
        // D447: a writer request is never forgotten, and a settled one never changes (tries and duplicate checks stay true).
        for (t in old.tickets) { val u = new.tickets.firstOrNull { it.job == t.job } ?: return "ticket-removed"
            if (u.target != t.target || u.node != t.node || (t.state != TICKET_OPEN && u != t)) return "ticket-changed" }
        memoryTransitionProblem(old, new)?.let { return it }
        if (new.canon < old.canon) return "canon"
        if (!new.arcs.map { it.id }.containsAll(old.arcs.map { it.id })) return "arc-removed"
        for (e in old.ents) { val n = new.ent(e.id) ?: return "ent-removed"; if (e.state == UNLOCKED && n != e) return "ent-unlocked-changed" }
        for (n in old.nodes) {
            val m = new.node(n.id) ?: return "node-removed"
            if (unlocked(n)) {
                if (!unlocked(m)) return "node-relocked"
                if (m.version < n.version) return "node-version"
                if (m.version == n.version && m != n) return "node-changed"
                if (m.version > n.version && m.revisions.take(n.revisions.size) != n.revisions) return "node-history"
            }
            if (n.state == CANCELLED && m.state != CANCELLED) return "node-uncancelled"
        }
        if (!new.facts.map { it.id }.containsAll(old.facts.map { it.id })) return "fact-removed"
        for (f in old.facts) if (new.facts.first { it.id == f.id }.versions.take(f.versions.size) != f.versions) return "fact-history"
        for (c in old.choices) { val d = new.choice(c.id) ?: return "choice-removed"; if (c.locked && d != c) return "choice-locked" }
        if (!new.unlocks.containsAll(old.unlocks)) return "unlock-removed"
        for (f in old.frontiers) if ((new.frontier(f.itemId, f.run) ?: -1.0) < f.pos) return "frontier-lowered"
        return problem(new)
    }

    /** Why a canon is invalid on its own (a backup section or a write), or null. */
    fun problem(s: StoryState): String? {
        if (s.version != StoryState.VERSION) return "version"
        if (s.storyFrom < 0 || s.canon < 1) return "header"
        // D243: the engine's scene clock exists only on a switched-on story.
        if (s.scenesFrom < 0 || (s.scenesFrom > 0 && !s.active)) return "scenes-from"
        if (s != s.sorted()) return "order"
        fun dup(ids: List<String>) = ids.size != ids.toSet().size
        if (dup(s.arcs.map { it.id }) || dup(s.ents.map { it.id }) || dup(s.nodes.map { it.id }) || dup(s.facts.map { it.id }) ||
            dup(s.choices.map { it.id }) || dup(s.unlocks.map { it.id }) || dup(s.frontiers.map { it.key })) return "duplicate"
        if (!s.active && (s.ents.isNotEmpty() || s.unlocks.isNotEmpty())) return "inactive-with-ents"
        val arcs = s.arcs.map { it.id }.toSet()
        if (s.arcs.any { a -> a.id != (if (a.itemId == null) MAIN else if (a.itemId > 0) titleArc(a.itemId) else "") }) return "arc-id"
        for (e in s.ents) {
            if (!Ids.isNewKindId(e.id) || !e.id.startsWith("$ENT:") || e.state !in ENT_STATES || e.cls !in CLASSES || e.arc !in arcs) return "ent"
            if ((e.state == BOUND || e.state == UNLOCKED) != (e.node != null)) return "ent-node"
            if (e.node != null && s.node(e.node) == null) return "ent-node"
            if (e.state == UNLOCKED && s.unlocks.count { it.ent == e.id } != 1) return "ent-unlock"
            entIdProblem(e)?.let { return it }
        }
        // One node serves at most one entitlement (bound or unlocked), and every unlocked node has exactly its one record.
        val claimedNodes = s.ents.filter { it.state == BOUND || it.state == UNLOCKED }.mapNotNull { it.node }
        if (claimedNodes.size != claimedNodes.toSet().size) return "node-two-ents"
        for (e in s.ents.filter { it.state == BOUND }) if (s.node(e.node!!)?.state != PREPARED) return "ent-bound-node"
        for (n in s.nodes.filter { unlocked(it) }) {
            val u = s.unlocks.filter { it.node == n.id }
            if (u.size != 1 || s.ent(u.single().ent)?.node != n.id) return "node-unlock"
        }
        for (n in s.nodes) {
            if (!isMinted(n.id, NODE) || n.arc !in arcs || n.state !in NODE_STATES || n.kind !in NODE_KINDS || n.cls !in CLASSES) return "node"
            if (n.canon < 1 || n.canon > s.canon || n.version != n.revisions.size + 1 || (n.state == REVISED) != n.revisions.isNotEmpty()) return "node-version"
            if (n.deps.any { s.node(it) == null } || n.facts.any { f -> s.facts.none { it.id == f } }) return "node-ref"
            n.route?.let { r -> if (s.choice(r.choice)?.options?.contains(r.option) != true) return "node-route" }
            if (n.media != null && (n.media.itemId <= 0 || n.media.run < 1)) return "node-media"
            d241Problem(n)?.let { return it }
        }
        ticketProblem(s)?.let { return it }
        memoryProblem(s)?.let { return it }
        for (f in s.facts) {
            if (!isMinted(f.id, FACT) || f.kind !in FACT_KINDS || f.versions.isEmpty()) return "fact"
            if (f.versions.map { it.v } != (1..f.versions.size).toList() || f.versions.any { it.vis !in VIS || s.node(it.by) == null }) return "fact-version"
        }
        for (c in s.choices) {
            if (s.node(c.node) == null || c.id != Ids.derived(CHOICE, c.node.removePrefix("${NODE}_")) || c.options.size < 2 || c.options.distinct() != c.options) return "choice"
            if (c.pick != null && c.pick !in c.options || (c.pick == null) != (c.pickedAt == null) || (c.locked && c.pick == null)) return "choice-pick"
        }
        for (u in s.unlocks) {
            val e = s.ent(u.ent) ?: return "unlock-ent"
            if (u.id != unlockIdOf(u.ent) || e.state != UNLOCKED || e.node != u.node || s.node(u.node)?.let { unlocked(it) } != true) return "unlock"
        }
        if (s.unlocks.map { it.node }.toSet().size != s.unlocks.size) return "unlock-node-twice"
        return null
    }

    /** The unlock record id of an entitlement: the same parts under `unlock:` (one per entitlement, D128 derived). */
    fun unlockIdOf(entId: String): String = Ids.derived(UNLOCK, *entId.removePrefix("$ENT:").split(':').map { it.toLongOrNull() ?: it }.toTypedArray())

    /** Why an entitlement id doesn't match its own fields (null when it does); finish ids are checked part by part. */
    private fun entIdProblem(e: Entitlement): String? {
        val parts = e.id.removePrefix("$ENT:").split(':')
        if (parts.size < 2 || parts[0] != e.trigger) return "ent-id"
        if (e.trigger == "enc") {
            val item = parts.getOrNull(1)?.toLongOrNull(); val run = parts.getOrNull(2)?.toIntOrNull(); val ord = parts.getOrNull(3)?.toIntOrNull()
            if (parts.size != 4 || item == null || item <= 0 || run == null || run < 1 || ord == null || ord < 1) return "ent-id"
            if (e.arc != titleArc(item) || e.cls != CHAPTER) return "ent-enc"
        }
        // D1051: a page along the way, `sent:page:<title>:<run>:<step>`, a panels entitlement on the title's own arc.
        if (e.trigger == StoryPages.KIND) {
            // ChatGPT F05: the title and run parts are plain numbers in the shared safe range (Ids.number).
            val item = Ids.number(parts.getOrNull(1)); val run = Ids.number(parts.getOrNull(2))?.takeIf { it <= Int.MAX_VALUE }?.toInt(); val step = parts.getOrNull(3)
            if (parts.size != 4 || item == null || item <= 0 || run == null || run < 1 || step == null || !StoryPages.validStep(step)) return "ent-id"
            if (e.arc != titleArc(item) || e.cls != PANELS) return "ent-page"
        }
        if (e.trigger == "finish") {
            val item = parts.getOrNull(1)?.toLongOrNull(); val run = parts.getOrNull(2)?.toIntOrNull()
            if (parts.size != 3 || item == null || item <= 0 || run == null || run < 1) return "ent-id"
            if (e.arc != titleArc(item) || e.cls != CHAPTER) return "ent-finish"
        }
        return null
    }

    // ---------------------------------------------------------------- D241 node fields and D447 desk tickets

    /** The node languages the story knows (D241: English only now; a new language is a new validator rule, not data). */
    val LANGS = setOf("en")
    const val MAX_PANELS = 24
    const val MAX_PANEL_TEXT = 2_000
    const val MAX_PANEL_LINES = 12
    const val JOB = "job"; const val ASSET = "ast"
    const val TICKET_OPEN = "OPEN"; const val TICKET_STORED = "STORED"; const val TICKET_REFUSED = "REFUSED"; const val TICKET_CANCELLED = "CANCELLED"
    val TICKET_STATES = setOf(TICKET_OPEN, TICKET_STORED, TICKET_REFUSED, TICKET_CANCELLED)

    /** Why a node's D241 fields are invalid, or null. */
    private fun d241Problem(n: Node): String? {
        if (n.lang !in LANGS) return "node-lang"
        n.src?.let { if (!isMinted(it.job, JOB) || it.check !in 1..DraftCheck.VERSION) return "node-src" }
        if (n.panels.size > MAX_PANELS) return "node-panels"
        for (p in n.panels) {
            if (p.asset != null && !isMinted(p.asset, ASSET)) return "node-panels"
            if (p.alt.length > MAX_PANEL_TEXT || p.caption.length > MAX_PANEL_TEXT || p.lines.size > MAX_PANEL_LINES) return "node-panels"
            if (p.lines.any { it.speaker.isBlank() || it.speaker.length > 64 || it.text.isBlank() || it.text.length > MAX_PANEL_TEXT }) return "node-panels"
        }
        return null
    }

    /**
     * Why the desk tickets are invalid, or null (D447): minted job and target ids, each used once; a known node; at most one
     * open request per node; a node's `src` names a stored ticket of that same node;
     * at most [StoryDesk.MAX_TRIES] refused tries per node; an open request only on a PLANNED node with tries left (F03).
     */
    private fun ticketProblem(s: StoryState): String? {
        if (s.tickets.isNotEmpty() && !s.active) return "ticket"
        if (s.tickets.map { it.job }.toSet().size != s.tickets.size || s.tickets.map { it.target }.toSet().size != s.tickets.size) return "ticket-dup"
        for (t in s.tickets) {
            if (!isMinted(t.job, JOB) || !isMinted(t.target, ASSET) || t.state !in TICKET_STATES || s.node(t.node) == null) return "ticket"
        }
        for (n in s.nodes) n.src?.let { src -> if (s.tickets.none { it.job == src.job && it.node == n.id && it.state == TICKET_STORED }) return "ticket-src" }
        val open = s.tickets.filter { it.state == TICKET_OPEN }.map { it.node }
        if (open.size != open.toSet().size) return "ticket-open"
        val tries = s.tickets.filter { it.state == TICKET_REFUSED }.groupingBy { it.node }.eachCount()
        if (tries.values.any { it > StoryDesk.MAX_TRIES }) return "ticket-tries"
        // ChatGPT closeout F03: a request stays open only for a node the desk may still write (planned, tries left).
        if (open.any { id -> s.node(id)?.state != PLANNED || (tries[id] ?: 0) >= StoryDesk.MAX_TRIES }) return "ticket-open"
        return null
    }

    // ---------------------------------------------------------------- P6-04a memories (D244, D247, D403)

    const val MEM = "mem"
    const val MEM_ACTIVE = "ACTIVE"; const val MEM_DELETED = "DELETED"
    val MEM_STATES = setOf(MEM_ACTIVE, MEM_DELETED)
    val MEM_CHARACTERS = setOf("hero", "companion", "all")
    val MEM_SCOPES = setOf("story", "personal")
    /** A bound far above any real use (a few a day), so a damaged or hostile file can't grow without end. */
    const val MAX_MEMORIES = 20_000
    const val MAX_MEMORY_REF = 200

    /**
     * Why the memories are invalid, or null (D403): minted unique `mem_` ids; known character, source, scope and state;
     * a time; a short one-line ref; one memory per character and event ref; an active memory has a one-line summary of at
     * most [Memories.MAX_SUMMARY] characters, a deleted one has none (its text is gone, D247); the memory clock is never
     * negative and memories other than bookmarks exist only once it started.
     */
    /**
     * ChatGPT F04: the one canonical memory ref, used when a memory is made, read from story.db or a backup, and in the
     * tombstone list: not blank, at most [MAX_MEMORY_REF] characters, no control character (so no line break or carriage
     * return) and no leading or trailing space. Anything else is refused, never normalised.
     */
    fun memoryRefOk(ref: String) = ref.isNotBlank() && ref.length <= MAX_MEMORY_REF && ref == ref.trim() && ref.none { it.isISOControl() }

    private fun memoryProblem(s: StoryState): String? {
        if (s.memoriesFrom < 0) return "memories-from"
        if (s.memories.size > MAX_MEMORIES) return "mem-count"
        if (s.memories.map { it.id }.toSet().size != s.memories.size) return "duplicate"
        if (s.memories.map { it.character to it.ref }.toSet().size != s.memories.size) return "mem-ref-twice"
        for (m in s.memories) {
            if (!isMinted(m.id, MEM) || m.character !in MEM_CHARACTERS || m.source !in Memories.SOURCES || m.scope !in MEM_SCOPES || m.state !in MEM_STATES) return "mem"
            if (m.at <= 0 || !memoryRefOk(m.ref)) return "mem"
            if (m.scope != Memories.scopeOf(m.source)) return "mem-scope"
            when (m.state) {
                // ChatGPT F04: an active summary is exactly what the app itself would keep (Memories.clean: one trimmed line,
                // no control character, no placeholder, no reward or guilt word, at most MAX_SUMMARY characters).
                MEM_ACTIVE -> if (m.summary.any { it.isISOControl() } || Memories.clean(m.summary) != m.summary) return "mem-summary"
                MEM_DELETED -> if (m.summary.isNotEmpty()) return "mem-summary"
            }
            if (s.memoriesFrom == 0L) return "memories-from"
            // ChatGPT F04: nothing is remembered from before the memory clock.
            if (m.at < s.memoriesFrom) return "mem-before-clock"
        }
        return null
    }

    /**
     * D247/D403: a memory is never forgotten by a normal write (a delete keeps it as a tombstone), its id, character,
     * source, ref, time and scope never change, a deleted one never comes back, and only an active one's summary may be
     * edited. The memory clock is set once.
     */
    private fun memoryTransitionProblem(old: StoryState, new: StoryState): String? {
        if (old.memoriesFrom > 0 && new.memoriesFrom != old.memoriesFrom) return "memories-from"
        for (m in old.memories) {
            val n = new.memories.firstOrNull { it.id == m.id } ?: return "mem-removed"
            if (n.copy(summary = m.summary, state = m.state) != m) return "mem-changed"
            if (m.state == MEM_DELETED && n != m) return "mem-undeleted"
        }
        return null
    }

    fun isMinted(id: String, kind: String) = id.startsWith(kind + "_") && Ids.isNewKindId(id)
}
