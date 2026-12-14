package com.hobbies.tracker.story

import android.content.Context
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
    suspend fun visibleStory(c: Context): StoryView = StoryRules.view(if (exists(c)) lock.withLock { store(c).read() } else StoryState())

    /** The prologue: titles finished before the story began (legends; they earn nothing). */
    suspend fun prologue(c: Context): List<Legend> = if (!exists(c)) emptyList()
        else StoryRules.prologue(c.rpgStore.state.value, lock.withLock { store(c).read() }.storyFrom)

    /**
     * Start-up and after every hero change: entitlements for new triggers, then unlocks (C03 order). A phone without a
     * story does nothing. Never during a restore (the caller checks the restore guard).
     */
    suspend fun reconcile(c: Context): List<UnlockRecord> {
        if (!exists(c)) return emptyList()
        val hero = c.rpgStore.state.value
        val seen = c.repo.allItemsOnce().mapNotNull { i ->
            StoryRules.position(i)?.let { Frontier(i.id, hero.stable.runs[i.id.toString()]?.run ?: 1, it) }
        }
        return lock.withLock {
            val st = store(c)
            val old = st.read()
            val (new, events) = StoryRules.reconcile(old, StoryRules.triggers(hero), seen, System.currentTimeMillis())
            if (new != old) st.write(new)
            events
        }
    }

    /** Changes the canon through one rule function, checked by [StoryRules.transitionProblem] in the same transaction. */
    internal suspend fun update(c: Context, f: (StoryState) -> StoryState): StoryState = lock.withLock {
        val st = store(c)
        val new = f(st.read()).sorted()
        st.write(new)
        new
    }

    /** The Hobbies backup's copy of the whole canon (locked parts too: the backup is the owner's own exact save). */
    suspend fun readForBackup(c: Context): StoryState = if (exists(c)) lock.withLock { store(c).read() } else StoryState()

    /** An exact restore. A phone without a story and an empty canon to restore: nothing is created. */
    suspend fun replaceForRestore(c: Context, s: StoryState) {
        if (s.isEmpty && !exists(c)) return
        lock.withLock { store(c).replaceForRestore(s) }
    }
}
