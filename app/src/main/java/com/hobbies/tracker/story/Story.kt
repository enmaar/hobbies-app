package com.hobbies.tracker.story

import android.content.Context
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * P5-01 (D170): the story on this phone, and its spoiler wall. [visibleStory] is the only way code outside the story
 * package reads story content (reader, dialogue, previews, Home, widgets, notifications, Workshop labels, accessibility
 * text, recap, journal, export). Only the Hobbies backup reads the whole canon ([readForBackup]).
 *
 * Off by default: a phone that never switched the story on has no story.db at all, and nothing here creates one (P6-04a:
 * except the owner's own first kept memory, a talk answer or a bookmark in Hobbies Test, D403). In
 * P5-01 only Hobbies Test can switch it on (test hooks; no screen yet, C06: producer with pending consumers).
 */
object Story {
    @Volatile private var store: StoryStore? = null
    private val lock = Mutex()

    fun exists(c: Context) = c.applicationContext.getDatabasePath(StoryDatabase.NAME).exists()
    /** P6-04a: the file name of the memories text export (cache/shared; deleted again when a memory is forgotten). */
    const val EXPORT_NAME = "hobbies-memories.txt"

    private fun store(c: Context): StoryStore = store ?: synchronized(this) {
        store ?: RoomStoryStore(StoryDatabase.build(c.applicationContext)).also { store = it }
    }

    /** D1055: only whether the stored engine's clock is set (yes/no; no locked counts reach the UI, D170 wall). */
    suspend fun engineStarted(c: Context): Boolean = engineAllowed && exists(c) && fixedCodes { lock.withLock { store(c).read() }.scenesFrom > 0 }

    /** The spoiler wall. Nothing locked passes: no prepared node, no future fact version, no prepared count. */

    suspend fun visibleStory(c: Context): StoryView = fixedCodes { StoryRules.view(if (exists(c)) lock.withLock { store(c).read() } else StoryState()) }

    /** The prologue: titles finished before the story began (legends; they earn nothing). */
    suspend fun prologue(c: Context): List<Legend> = if (!exists(c)) emptyList()
        else fixedCodes { StoryRules.prologue(c.rpgStore.state.value, lock.withLock { store(c).read() }.storyFrom) }

    /**
     * Start-up and after every hero change: entitlements for new triggers, then unlocks (C03 order). A phone without a
     * story does nothing. Never during a restore (the caller checks the restore guard).
     */
    suspend fun reconcile(c: Context): List<UnlockRecord> = fixedCodes {
        val guard = com.hobbies.tracker.backup.RestoreGuard
        if (!exists(c)) return@fixedCodes emptyList()
        // Closeout review N1: while a restore (or a needed recovery) holds the guard, nothing to do (no "restore-active" error).
        if (guard.active) return@fixedCodes emptyList()
        upgradeIfNeeded(c)
        // Read the hero and titles of THIS save: a restore that starts after this point bumps the generation, and the
        // result is then dropped inside the lock (a restore replaces the canon under the same lock), so chapters owed
        // by the save before a restore never land in the restored story.
        // Generation first, then the guard (the RestoreEpoch order): a restore starting between them is still caught.
        val gen = guard.generation
        if (guard.active) return@fixedCodes emptyList()
        val now = System.currentTimeMillis()
        // Review A F5: the engine's inputs (a whole library snapshot) are gathered only when its clock is set.
        val inputs = if (engineAllowed && lock.withLock { store(c).read() }.scenesFrom > 0) StoryInputs.gather(c, now) else null
        val hero = c.rpgStore.state.value
        val seen = c.repo.allItemsOnce().mapNotNull { i ->
            StoryRules.position(i)?.let { Frontier(i.id, hero.stable.runs[i.id.toString()]?.run ?: 1, it) }
        }
        // P6-01b (D696): the queued writer (Hobbies Test device checks only; the real app has no text queue). Its queue
        // requests are planned BEFORE the pass that opens their tickets, outside the story lock (the queue's text sink
        // takes the story lock, so the two are never held the other way round).
        val paid = if (inputs != null && PaidStoryWriter.on) com.hobbies.tracker.generation.Generation.text(c) else null
        val history = com.hobbies.tracker.generation.Generation.history(c)
        if (paid != null) PaidStoryWriter.prepare(paid, lock.withLock { store(c).read() }, StoryTries.of(c), PaidStoryWriter.MOCK_ROUTE, history,
            stillOurs = { !guard.active && guard.generation == gen })
        val queued = paid?.let { PaidStoryWriter.byNode(it.jobs(), history) }
        val events = lock.withLock {
            if (guard.active || guard.generation != gen) return@withLock emptyList()
            val st = store(c)
            val old = st.read()
            // D597: an open writer request with no job on its way (restored from an older backup, or left by an older
            // build) is closed as CANCELLED first, in this same write; never sent again blindly. P6-01b: with the queued
            // writer, "on its way" is the queue's answer (D696).
            val writer = if (queued != null) PaidStoryWriter.Queued(queued, old.tickets) { node -> StoryTries.of(c).jobs(node) } else StoryEngine.MockStoryWriter
            val base = StoryDesk.closeOrphans(old, writer::inFlight)
            // P6-01a turn 2 (D447): with the engine on, the whole pass (reconcile, scenes, plan, mock writer through the
            // validator, reconcile) is stored in this one write; text, `src`, tickets and unlocks land together or not at all.
            // D596: every writer request is counted first in this phone's try list outside every backup ([StoryTries]).
            val (new, events) = if (inputs != null && base.scenesFrom > 0) {
                val p = StoryEngine.passStored(base, inputs.of(base, base.scenesFrom), writer, StoryTries.of(c)) { kind -> Ids.minted(kind) }
                p.state to p.unlocks
            } else StoryRules.reconcile(base, StoryRules.triggers(hero), seen, now)
            if (new != old) st.write(new)
            events
        }
        // P6-01b: send only the requests whose ticket is open now (D596: their try is already counted) and hand delivered
        // texts to the story through the validator ([textSink]).
        if (paid != null && !guard.active && guard.generation == gen) {
            paid.runOnce(textSink(c, gen), only = PaidStoryWriter.sendable(lock.withLock { store(c).read() }), dispatch = dispatchCheck(c, gen))
        }
        events
    }

    /**
     * P6-01b F04 (D700): the story's last word on a job right before the queue records it as sent: read under the story
     * lock (the queue's lock is held, the same order as [textSink]), only for the save this pass works for.
     */
    private fun dispatchCheck(c: Context, gen: Long): suspend (com.hobbies.tracker.generation.TextJob) -> Boolean = { job ->
        val guard = com.hobbies.tracker.backup.RestoreGuard
        try {
            lock.withLock {
                !guard.active && guard.generation == gen && exists(c) &&
                    PaidStoryWriter.dispatchable(store(c).read(), job, { node -> StoryTries.of(c).jobs(node) }, PaidStoryWriter.MOCK_ROUTE)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }
    }

    /**
     * FQ09 with P6-01b F04 (D700): the owner's confirmed pick at a story choice. The pick is stored in one story.db write
     * (the other options' unreleased beats CANCELLED, their open requests closed) and, with the queued writer on, the
     * queue requests of those beats are cancelled in the same step that no queue pass overlaps
     * ([PaidStoryWriter.choose]). Money already booked stays booked (C02). Null when nothing was chosen (no story, a
     * restore running, or the save changed). No screen calls it yet (the choice screen comes later).
     */
    suspend fun choose(c: Context, choiceId: String, option: String): StoryEngine.Chosen? = fixedCodes {
        val guard = com.hobbies.tracker.backup.RestoreGuard
        if (!exists(c) || guard.active) return@fixedCodes null
        upgradeIfNeeded(c)
        val gen = guard.generation
        if (guard.active) return@fixedCodes null
        val q = if (PaidStoryWriter.on) com.hobbies.tracker.generation.Generation.text(c) else null
        val history = com.hobbies.tracker.generation.Generation.history(c)
        PaidStoryWriter.choose(q, history) {
            lock.withLock {
                if (guard.active || guard.generation != gen) return@withLock null
                val st = store(c)
                val s = st.read()
                val ch = StoryEngine.chooseStored(s, choiceId, option, System.currentTimeMillis())
                StoryRules.problem(ch.state)?.let { throw StoryError("choose:$it") }
                StoryRules.transitionProblem(s, ch.state)?.let { throw StoryError("choose:$it") }
                if (ch.state != s) st.write(ch.state)
                ch
            }
        }.first
    }

    /**
     * P6-01b (D696): where a delivered story text lands: on its node's OPEN ticket, through [StoryDesk.receive] (the
     * validator), in one story.db write, only for the save it was asked for (the queue's own check plus the restore
     * guard's generation). Idempotent: a text for a node already written, or no longer planned, is a no-op.
     */
    private fun textSink(c: Context, gen: Long) = com.hobbies.tracker.generation.TextSink { job, body, stillOurs ->
        if (job.kind != PaidStoryWriter.KIND) return@TextSink false
        val node = PaidStoryWriter.nodeOf(job.entitlementRef) ?: return@TextSink true
        val guard = com.hobbies.tracker.backup.RestoreGuard
        try {
            lock.withLock {
                if (guard.active || guard.generation != gen || !stillOurs() || !exists(c)) return@withLock false
                val st = store(c)
                val s = st.read()
                val outside = StoryTries.of(c).jobs(node)
                val r = PaidStoryWriter.receive(s, job, body, outside) { kind -> Ids.minted(kind) }
                if (r.state != s) {
                    if (StoryRules.problem(r.state) != null || StoryRules.transitionProblem(s, r.state) != null) return@withLock false
                    st.write(r.state)
                }
                r.handled
            }
        } catch (e: StoryError) { false }
    }

    /**
     * P6-01a turn 2: the stored engine runs only in Hobbies Test (its writer is the free local mock; a real writer and the
     * real-app switch come with P6-01b, D248). In the real app a canon with `scenesFrom` set is reconciled as before.
     */
    val engineAllowed: Boolean get() = com.hobbies.tracker.BuildConfig.IS_TEST

    /** The safety-copy tag written before the story's one-time rewrite as version 2 and before the engine's switch-on (D448). */
    const val SAFETY_TAG = "p601a"

    /** Hobbies Test only: the next story safety copy fails (device check of the fail-closed path). */
    @Volatile internal var failNextCopyForTest = false

    /** D448: the version-2 rewrite and the engine switch-on, behind the safety copy and the restore guard ([StorySwitch]). */
    private fun switch(c: Context) = StorySwitch(lock, com.hobbies.tracker.backup.RestoreGuard.epoch, { exists(c) }, { store(c) }) {
        if (failNextCopyForTest) { failNextCopyForTest = false; error("test") }
        com.hobbies.tracker.backup.Backups.safetyCopy(c, SAFETY_TAG)
    }

    /**
     * D448: a story.db written by P5-01 (version 1) is rewritten as version 2 once, after a checked safety copy of the
     * whole phone; if the copy fails nothing is rewritten and the story waits (fail closed, [StoryError] "upgrade:no-copy").
     */
    private suspend fun upgradeIfNeeded(c: Context) = switch(c).upgradeIfNeeded()

    /**
     * P6-01a turn 2 (Hobbies Test only, D401 pattern): switches the stored engine on: `scenesFrom` (D243) is stamped once,
     * after a checked safety copy (fail closed: no copy, no switch). [scenesFromOverride] lets a device check count earlier
     * achievements. Returns false when not allowed (real app, restore running); true when on (also when it already was).
     * A failed safety copy throws [StoryError] "upgrade:no-copy" and nothing is switched on. A phone without a story.db
     * has no story to protect: the switch-on then creates the story without a copy (D448).
     */
    suspend fun engineOn(c: Context, now: Long = System.currentTimeMillis(), scenesFromOverride: Long? = null): Boolean {
        if (!engineAllowed) return false
        return fixedCodes { switch(c).engineOn((scenesFromOverride ?: now).coerceAtMost(now)) }
    }

    /**
     * Hobbies Test only (D448 device check): a story.db as P5-01 left it (version 1), from [s] (story switched on, no
     * engine). Refused when a story.db exists or in the real app.
     */
    internal suspend fun seedV1ForTest(c: Context, s: StoryState): Boolean {
        if (!engineAllowed || exists(c)) return false
        fixedCodes { lock.withLock { (store(c) as RoomStoryStore).putV1ForTest(s) } }
        return true
    }

    /** P6-01a turn 2: numbers only about the stored canon, for the Hobbies Test device check (never a text or an id). */
    internal data class EngineReport(
        val on: Boolean, val stored: Int, val planned: Int, val prepared: Int, val read: Int, val owed: Int, val scenes: Int,
        val tickets: Int, val openTickets: Int, val withSrc: Int, val refused: Int, val valid: String, val leak: Boolean,
        /** D596/D597: cancelled tickets, lines in this phone's try list, and the most tries any one node used there. */
        val cancelled: Int = 0, val tryLines: Int = 0, val tryMax: Int = 0,
        /** D1050: page entitlements along the way, and how many of them are unlocked (readable). */
        val pages: Int = 0, val pagesRead: Int = 0,
    )

    /** D1055 Hobbies Test device check aid: numbers only (counts and yes/no), never story text. */
    internal suspend fun pageDiagForTest(c: Context, i: com.hobbies.tracker.data.Item, logs: List<StoryPages.Log>, tr: com.hobbies.tracker.rpg.TitleRuns?): String = fixedCodes {
        val s = readForBackup(c)
        val run = tr?.run ?: 1
        val trig = StoryPages.triggers(i, run, tr?.runStart ?: 0, logs, s.frontier(i.id, run), StoryRules.position(i), if (s.scenesFrom > 0) maxOf(s.scenesFrom, s.storyFrom) else 0L, System.currentTimeMillis())
        "from=${s.scenesFrom > 0} logs=${logs.size} after=${logs.count { it.at >= s.scenesFrom }} afterStory=${logs.count { it.at >= s.storyFrom }} " +
            "runStartSet=${(tr?.runStart ?: 0) > 0} run=$run trig=${trig.size} trigAfterStory=${trig.count { it.at >= s.storyFrom }} " +
            "ents=${s.ents.count { it.arc == StoryRules.titleArc(i.id) }} type=${i.type}"
    }

    /** ChatGPT N01 (Hobbies Test device check): the state of title [itemId]'s opening page in run [run] (or "none"). */
    internal suspend fun pageStartForTest(c: Context, itemId: Long, run: Int): String = fixedCodes {
        readForBackup(c).ent("${StoryRules.ENT}:${StoryPages.KIND}:$itemId:$run:${StoryPages.START}")?.state ?: "none"
    }

    internal suspend fun engineReport(c: Context): EngineReport = fixedCodes {
        val v = if (exists(c)) lock.withLock { store(c).storedVersion() } else 0
        val s = readForBackup(c)
        val view = StoryRules.view(s)
        val shown = view.nodes.map { it.text } + view.facts.map { it.text }
        val tl = try { StoryTries.report(c) } catch (e: StoryError) { -1 to -1 }
        EngineReport(
            on = s.scenesFrom > 0, stored = v, planned = s.nodes.count { it.state == StoryRules.PLANNED },
            prepared = s.nodes.count { it.state == StoryRules.PREPARED }, read = s.nodes.count { StoryRules.unlocked(it) }, owed = view.owed,
            scenes = view.nodes.count { it.kind == "SCENE" }, tickets = s.tickets.size, openTickets = s.tickets.count { it.state == StoryRules.TICKET_OPEN },
            withSrc = s.nodes.count { it.src != null }, refused = s.tickets.count { it.state == StoryRules.TICKET_REFUSED },
            valid = StoryRules.problem(s) ?: "ok", leak = DraftCheck.lockedPhrases(s).any { h -> shown.any { it.contains(h) } },
            cancelled = s.tickets.count { it.state == StoryRules.TICKET_CANCELLED },
            tryLines = tl.first, tryMax = tl.second,
            pages = s.ents.count { it.trigger == StoryPages.KIND }, pagesRead = s.ents.count { it.trigger == StoryPages.KIND && it.state == StoryRules.UNLOCKED },
        )
    }

    /**
     * Hobbies Test only (D597 device check): an OPEN writer request no job answers, as a restore of an older backup would
     * bring back: a new planned beat on the main arc with one open ticket, written straight to story.db. Refused in the
     * real app, without a stored engine, or while a restore runs.
     */
    internal suspend fun seedOrphanForTest(c: Context): Boolean {
        if (!engineAllowed || !exists(c)) return false
        return fixedCodes { lock.withLock {
            if (com.hobbies.tracker.backup.RestoreGuard.active) return@withLock false
            val st = store(c)
            val s0 = st.read()
            if (s0.scenesFrom <= 0) return@withLock false
            var s = StoryRules.ensureArc(s0, StoryRules.MAIN)
            val id = Ids.minted(StoryRules.NODE)
            val pos = (s.nodes.filter { it.arc == StoryRules.MAIN }.maxOfOrNull { it.position } ?: 0) + 1
            s = StoryRules.plan(s, Node(id, StoryRules.MAIN, pos, "CHAPTER", StoryRules.CHAPTER, StoryRules.PLANNED, 1))
            s = s.copy(tickets = s.tickets + DeskTicket(Ids.minted(StoryRules.JOB), Ids.minted(StoryRules.ASSET), id, StoryRules.TICKET_OPEN)).sorted()
            StoryRules.problem(s)?.let { throw StoryError("seed:$it") }
            st.write(s)
            true
        } }
    }

    /** P6-01a turn 2: the stored engine's scene clock (0 = off). A number only. */
    suspend fun scenesFrom(c: Context): Long = if (!exists(c)) 0 else fixedCodes { lock.withLock { store(c).read() }.scenesFrom }

    /**
     * P6-04a: the locked names and phrases ([DraftCheck.lockedPhrases]), for the talk check only: a line that contains
     * one is refused. Never shown, sent or stored. A phone without a story has none.
     */
    suspend fun lockedPhrases(c: Context): List<String> = if (!exists(c)) emptyList()
        else fixedCodes { DraftCheck.lockedPhrases(lock.withLock { store(c).read() }) }

    // ------------------------------------------------------------------ P6-04a save part: memories (D244, D247, D403)

    /** This phone's deleted-memory tombstones (ids and event refs; never a text), for the restore engine. */
    fun memoryTombstones(c: Context): Set<String> = fixedCodes { MemoryTombstones.read(c) }

    /**
     * The restore generation now: a memory action shown on screen carries the one it was read in (ChatGPT F02). While a
     * restore runs there is none (-1, never a real generation): data read then may still be the save before it, so any
     * memory action from it is refused (fix check: the generation goes up when a restore starts).
     */
    fun generation(): Long = com.hobbies.tracker.backup.RestoreGuard.epoch.current() ?: -1L

    /** The active memories, newest first (summaries are local templates of things already seen; never a locked text). */
    suspend fun memories(c: Context): List<StoryMemory> = Memories.active(readForBackup(c)).sortedWith(compareByDescending<StoryMemory> { it.at }.thenBy { it.id })

    /** The plain-text export of the active memories (the owner shares it; nothing is sent by the app). */
    suspend fun exportMemories(c: Context): String = Memories.export(readForBackup(c), java.time.ZoneId.systemDefault())

    private val exportLock = Any()
    /** Goes up with every forget: an export read before it is never written after it (ChatGPT F05). */
    @Volatile private var exportEpoch = 0L

    private fun exportFile(c: Context) = java.io.File(java.io.File(c.applicationContext.cacheDir, "shared"), EXPORT_NAME)

    /**
     * Writes the text export to the share cache and returns the file, or null when a memory was forgotten while it was
     * being made (a stale export is never written; the owner taps Share again).
     */
    suspend fun exportMemoriesFile(c: Context): java.io.File? {
        val epoch = exportEpoch
        val text = exportMemories(c)
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            synchronized(exportLock) {
                if (exportEpoch != epoch) return@synchronized null
                val f = exportFile(c).also { it.parentFile?.mkdirs() }
                try { com.hobbies.tracker.backup.LocalFiles.writeAtomic(f, text) } catch (e: Exception) { throw StoryError("export:io") }
                f
            }
        }
    }

    /** After a forget: no export written before it may stay or appear later. A file that can't be removed fails loudly. */
    private fun dropExport(c: Context) = synchronized(exportLock) {
        exportEpoch++
        val f = exportFile(c)
        if (f.exists() && !f.delete()) {
            runCatching { f.writeText("") }
            if (f.exists() && f.length() > 0L) throw StoryError("export:stale")
        }
    }

    /** P6-04a: numbers only about the memory book, for the Hobbies Test device check (never a text or an id). */
    internal data class MemoryReport(val stored: Int, val clock: Boolean, val deleted: Int, val valid: String)

    internal suspend fun memoryReport(c: Context): MemoryReport = fixedCodes {
        val v = if (exists(c)) lock.withLock { store(c).storedVersion() } else 0
        val s = readForBackup(c)
        MemoryReport(v, s.memoriesFrom > 0, s.memories.count { it.state == StoryRules.MEM_DELETED }, StoryRules.problem(s) ?: "ok")
    }

    /** A recall line for [character] from the memories (null: none). */
    suspend fun recall(c: Context, character: String, seed: String): String? = if (!exists(c)) null else Memories.recall(readForBackup(c), character, seed)

    /**
     * Remembers the significant events of this hero, titles, logs and story at or after the memory clock. Called where the
     * talk is on (Hobbies Test, D401). A screen visit never creates story.db, never upgrades it and never starts the clock
     * (D403: the clock starts with the first kept memory, a talk answer or a bookmark): without a running clock it does
     * nothing. Only [start] (the Hobbies Test device check) starts the clock, once, at [clockAt] (a little earlier there).
     * The inputs are read before the lock and the write is dropped when a restore ran meanwhile (the same generation rule
     * as [reconcile]), so a restored story never gets events of the save before it.
     */
    suspend fun rememberEvents(c: Context, now: Long = System.currentTimeMillis(), clockAt: Long = now, start: Boolean = false): Boolean {
        val guard = com.hobbies.tracker.backup.RestoreGuard
        if (guard.active) return false
        if (!start && (!exists(c) || readForBackup(c).memoriesFrom <= 0L)) return false
        val gen = guard.generation
        if (guard.active) return false
        val hero = c.rpgStore.state.value
        val items = c.repo.allItemsOnce()
        val logs = c.repo.allLogsOnce()
        return changeMemories(c, gen) { s, tombs ->
            val st = if (start) Memories.start(s, clockAt.coerceAtMost(now)) else s
            Memories.remember(st, Memories.events(hero, items, logs, st), tombs) { Ids.minted(StoryRules.MEM) }
        }
    }

    /**
     * D247 C: the automatic summary of a question asked today ([values] fill the summary template). [gen] = the restore
     * generation the conversation was shown in: after a restore the answer belongs to the save before it and is dropped.
     */
    suspend fun rememberTalk(c: Context, gen: Long, character: String, bubble: String, values: Map<String, String>, now: Long = System.currentTimeMillis()): Boolean =
        changeMemories(c, gen) { s, tombs -> Memories.talked(s, Ids.minted(StoryRules.MEM), character, bubble, com.hobbies.tracker.data.DayRules.gameDay(now, java.time.ZoneId.systemDefault()).toString(), now, values, tombs) }

    /**
     * Bookmarks one shown line, word for word (the only way a line is kept). [shownAt] = when this line was put on screen
     * (one stable occurrence: tapping it again, also after an edit or a forget, never keeps a second copy); [gen] as above.
     */
    suspend fun bookmark(c: Context, gen: Long, character: String, speakerName: String, said: Talk.Said, shownAt: Long, now: Long = System.currentTimeMillis()): Boolean =
        changeMemories(c, gen) { s, tombs -> Memories.bookmark(s, Ids.minted(StoryRules.MEM), character, speakerName, said, shownAt, now, tombs) }

    /** Edits an active memory's summary; [gen] = the generation the memory list was read in. */
    suspend fun editMemory(c: Context, gen: Long, id: String, summary: String): Boolean = changeMemories(c, gen) { s, _ -> Memories.edit(s, id, summary) }

    /**
     * Deletes a memory at once (its text is gone; D247). Under the story lock, in this order: the restore checks, the
     * tombstone on this phone's list (durable), then the canon. A crash after the tombstone leaves the memory hidden
     * everywhere it is read ([readForBackup] applies the list) and the next memory write stores the delete (ChatGPT F01).
     * A full tombstone list refuses the forget (nothing changes; F06). Afterwards no text export may hold it (F05).
     */
    suspend fun deleteMemory(c: Context, gen: Long, id: String): Boolean {
        val done = changeMemories(c, gen, before = { s ->
            val m = s.memories.firstOrNull { it.id == id && it.state == StoryRules.MEM_ACTIVE }
            if (m != null) MemoryTombstones.add(c, Memories.tombstonesOf(m))
        }) { s, _ -> Memories.delete(s, id) }
        if (done) fixedCodes { dropExport(c) }
        // Best effort, outside the lock: a failed checkpoint never undoes or blocks the forget (it is already stored).
        if (done) try { store(c).scrub() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            com.hobbies.tracker.system.CrashLog.error(c, "memories-scrub", e)
        }
        return done
    }

    /**
     * One checked memory change (the canon's normal write, [StoryRules.transitionProblem]). Nothing is written (and no
     * story.db is created) when nothing changes. [gen] = the restore generation the inputs were read in: a change is
     * dropped when a restore runs or ran since. The tombstone list is read inside the story lock and applied to every
     * write, so a delete a crash interrupted is stored with the next change. [before] runs inside the lock, after the
     * checks, with the stored canon (a delete writes its tombstone there).
     */
    private suspend fun changeMemories(c: Context, gen: Long?, before: (StoryState) -> Unit = {}, f: (StoryState, Set<String>) -> StoryState): Boolean = fixedCodes {
        val guard = com.hobbies.tracker.backup.RestoreGuard
        if (exists(c)) upgradeIfNeeded(c)
        lock.withLock {
            if (!commitAllowed(guard.active, gen, guard.generation)) return@withLock false
            val old = if (exists(c)) store(c).read() else StoryState()
            before(old)
            val tombs = MemoryTombstones.read(c)
            val new = Memories.applyTombstones(f(old, tombs), tombs).sorted()
            if (new == old) return@withLock false
            store(c).write(new)
            true
        }
    }

    /** ChatGPT F02: a memory change commits only with no restore running and none since its inputs were read ([gen]). */
    internal fun commitAllowed(restoring: Boolean, gen: Long?, now: Long) = !restoring && (gen == null || gen == now)

    /**
     * Hobbies Test only (D403 device check): story.db as P6-01a turn 2 would have left it (story version 2, no memories):
     * the phone's current canon (or, without one, a story switched on now) rewritten in version-2 rows. Refused in the real
     * app and when memories exist. The database file is closed and replaced under the story lock.
     */
    internal suspend fun reseedV2ForTest(c: Context, seed: (StoryState) -> StoryState): Boolean {
        if (!engineAllowed) return false
        return fixedCodes { lock.withLock {
            val now = if (exists(c)) store(c).read() else StoryState()
            if (now.memories.isNotEmpty() || now.memoriesFrom != 0L) return@withLock false
            (store as? RoomStoryStore)?.close()
            store = null
            c.applicationContext.deleteDatabase(StoryDatabase.NAME)
            (store(c) as RoomStoryStore).putV2ForTest(seed(now).sorted())
            true
        } }
    }

    /** Errors leave the story package as fixed codes only (a database or decoder message could quote story text). */
    private inline fun <T> fixedCodes(block: () -> T): T = try { block() } catch (e: StoryError) { throw e }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { throw StoryError("io") }

    /** Changes the canon through one rule function, checked by [StoryRules.transitionProblem] in the same transaction. */
    internal suspend fun update(c: Context, f: (StoryState) -> StoryState): StoryState = fixedCodes { if (exists(c)) upgradeIfNeeded(c); lock.withLock {
        if (com.hobbies.tracker.backup.RestoreGuard.active) throw StoryError("restore-active")
        val st = store(c)
        val new = f(st.read()).sorted()
        st.write(new)
        new
    } }

    /** The Hobbies backup's copy of the whole canon (locked parts too: the backup is the owner's own exact save). */
    /**
     * The canon as backups and every memory reader see it: story.db with this phone's deleted memories applied (read in the
     * same lock), so a forget that a crash cut short is never visible, exported or backed up (ChatGPT F01).
     */
    suspend fun readForBackup(c: Context): StoryState = fixedCodes {
        if (!exists(c)) StoryState() else lock.withLock {
            val s = store(c).read()
            if (s.memories.isEmpty()) s else Memories.applyTombstones(s, MemoryTombstones.read(c))
        }
    }

    /** An exact restore. A phone without a story and an empty canon to restore: nothing is created. */
    suspend fun replaceForRestore(c: Context, s: StoryState) {
        if (s.isEmpty && !exists(c)) return
        // P6-04a (ChatGPT F01): this phone's deleted memories are applied again with the list read inside the story lock,
        // so a forget that finished just before the restore can't be undone by the restore engine's earlier read of it.
        fixedCodes { lock.withLock { store(c).replaceForRestore(Memories.applyTombstones(s, MemoryTombstones.read(c))) } }
    }
}
