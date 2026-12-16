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
 * Off by default: a phone that never switched the story on has no story.db at all, and nothing here creates one. In
 * P5-01 only Hobbies Test can switch it on (test hooks; no screen yet, C06: producer with pending consumers).
 */
object Story {
    @Volatile private var store: StoryStore? = null
    private val lock = Mutex()

    fun exists(c: Context) = c.applicationContext.getDatabasePath(StoryDatabase.NAME).exists()

    private fun store(c: Context): StoryStore = store ?: synchronized(this) {
        store ?: RoomStoryStore(StoryDatabase.build(c.applicationContext)).also { store = it }
    }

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
        lock.withLock {
            if (guard.active || guard.generation != gen) return@withLock emptyList()
            val st = store(c)
            val old = st.read()
            // P6-01a turn 2 (D447): with the engine on, the whole pass (reconcile, scenes, plan, mock writer through the
            // validator, reconcile) is stored in this one write; text, `src`, tickets and unlocks land together or not at all.
            val (new, events) = if (inputs != null && old.scenesFrom > 0) {
                val p = StoryEngine.passStored(old, inputs.of(old, old.scenesFrom), StoryEngine.MockStoryWriter) { kind -> Ids.minted(kind) }
                p.state to p.unlocks
            } else StoryRules.reconcile(old, StoryRules.triggers(hero), seen, now)
            if (new != old) st.write(new)
            events
        }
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

    /**
     * D448: a story.db written by P5-01 (version 1) is rewritten as version 2 once, after a checked safety copy of the
     * whole phone; if the copy fails nothing is rewritten and the story waits (fail closed, [StoryError] "upgrade:no-copy").
     * The copy is made outside the story lock (it reads the story itself).
     */
    private suspend fun upgradeIfNeeded(c: Context) {
        if (lock.withLock { store(c).storedVersion() } != 1) return
        // Review B F3a: no copy of a half-restored phone.
        if (com.hobbies.tracker.backup.RestoreGuard.active) throw StoryError("restore-active")
        copyFirst(c)
        lock.withLock {
            if (com.hobbies.tracker.backup.RestoreGuard.active) throw StoryError("restore-active")
            val st = store(c)
            if (st.storedVersion() == 1) st.write(st.read())
        }
    }

    private suspend fun copyFirst(c: Context) {
        try {
            if (failNextCopyForTest) { failNextCopyForTest = false; error("test") }
            com.hobbies.tracker.backup.Backups.safetyCopy(c, SAFETY_TAG)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { throw StoryError("upgrade:no-copy") }
    }

    /**
     * P6-01a turn 2 (Hobbies Test only, D401 pattern): switches the stored engine on: `scenesFrom` (D243) is stamped once,
     * after a checked safety copy (fail closed: no copy, no switch). [scenesFromOverride] lets a device check count earlier
     * achievements. Returns false when not allowed (real app, restore running); true when on (also when it already was).
     * A failed safety copy throws [StoryError] "upgrade:no-copy" and nothing is switched on. A phone without a story.db
     * has no story to protect: the switch-on then creates the story without a copy (D448).
     */
    suspend fun engineOn(c: Context, now: Long = System.currentTimeMillis(), scenesFromOverride: Long? = null): Boolean {
        if (!engineAllowed || com.hobbies.tracker.backup.RestoreGuard.active) return false
        return fixedCodes {
            if (exists(c)) upgradeIfNeeded(c)
            if (readForBackup(c).scenesFrom > 0) return@fixedCodes true
            if (exists(c)) { if (com.hobbies.tracker.backup.RestoreGuard.active) return@fixedCodes false; copyFirst(c) }
            update(c) { s -> if (s.scenesFrom > 0) s else StoryEngine.switchOn(s, (scenesFromOverride ?: now).coerceAtMost(now)) }
            true
        }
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
    )

    internal suspend fun engineReport(c: Context): EngineReport = fixedCodes {
        val v = if (exists(c)) lock.withLock { store(c).storedVersion() } else 0
        val s = readForBackup(c)
        val view = StoryRules.view(s)
        val shown = view.nodes.map { it.text } + view.facts.map { it.text }
        EngineReport(
            on = s.scenesFrom > 0, stored = v, planned = s.nodes.count { it.state == StoryRules.PLANNED },
            prepared = s.nodes.count { it.state == StoryRules.PREPARED }, read = s.nodes.count { StoryRules.unlocked(it) }, owed = view.owed,
            scenes = view.nodes.count { it.kind == "SCENE" }, tickets = s.tickets.size, openTickets = s.tickets.count { it.state == StoryRules.TICKET_OPEN },
            withSrc = s.nodes.count { it.src != null }, refused = s.tickets.count { it.state == StoryRules.TICKET_REFUSED },
            valid = StoryRules.problem(s) ?: "ok", leak = DraftCheck.lockedPhrases(s).any { h -> shown.any { it.contains(h) } },
        )
    }

    /** P6-01a turn 2: the stored engine's scene clock (0 = off). A number only. */
    suspend fun scenesFrom(c: Context): Long = if (!exists(c)) 0 else fixedCodes { lock.withLock { store(c).read() }.scenesFrom }

    /**
     * P6-04a: the locked names and phrases ([DraftCheck.lockedPhrases]), for the talk check only: a line that contains
     * one is refused. Never shown, sent or stored. A phone without a story has none.
     */
    suspend fun lockedPhrases(c: Context): List<String> = if (!exists(c)) emptyList()
        else fixedCodes { DraftCheck.lockedPhrases(lock.withLock { store(c).read() }) }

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
    suspend fun readForBackup(c: Context): StoryState = fixedCodes { if (exists(c)) lock.withLock { store(c).read() } else StoryState() }

    /** An exact restore. A phone without a story and an empty canon to restore: nothing is created. */
    suspend fun replaceForRestore(c: Context, s: StoryState) {
        if (s.isEmpty && !exists(c)) return
        fixedCodes { lock.withLock { store(c).replaceForRestore(s) } }
    }
}
