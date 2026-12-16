package com.hobbies.tracker.story

import com.hobbies.tracker.data.RestoreEpoch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * P6-01a turn 2 (D448; D403 since P6-04a): the story's one-time rewrite as today's version and the stored engine's switch-on, each behind a checked
 * safety copy. Without Android, so the restore races are unit-tested; [Story] wires it to the phone ([lock] is the story
 * lock a restore replaces the canon under, [epoch] the restore guard's).
 */
internal class StorySwitch(
    private val lock: Mutex,
    private val epoch: RestoreEpoch,
    private val exists: () -> Boolean,
    private val store: () -> StoryStore,
    /** The whole-phone safety copy; reads the story itself, so it runs outside [lock]. Throws when no copy was made. */
    private val copy: suspend () -> Unit,
) {
    /**
     * An older story.db (version 1 or 2) is rewritten as today's version once (D448, D403), after the copy (fail closed: "upgrade:no-copy"). Tied to one
     * restore generation from the first look to the write (ChatGPT closeout F02): a restore that runs or starts at any
     * point abandons it ([StoryError] "restore-active"); nothing is written over a restored story.
     */
    suspend fun upgradeIfNeeded() { upgrade(epoch.current() ?: throw StoryError("restore-active")) }

    private suspend fun upgrade(gen: Long) {
        if (!exists()) return
        if (lock.withLock { still(gen); store().storedVersion() } !in OLDER) return
        still(gen)
        copyFirst()
        still(gen)
        lock.withLock {
            still(gen)
            val st = store()
            if (st.storedVersion() in OLDER) st.write(st.read())
        }
    }

    /**
     * Stamps `scenesFrom` once (D243), after the copy when a story.db exists (a phone without one has nothing to protect).
     * False when a restore runs, or ran or started at any point of the switch-on (F02: one generation from the first look
     * to the write, the no-story.db path included); nothing is then written. True when on (also when it already was).
     */
    suspend fun engineOn(scenesFrom: Long): Boolean {
        val gen = epoch.current() ?: return false
        return try {
            upgrade(gen)
            val had = exists()
            if (had) {
                if (lock.withLock { still(gen); store().read() }.scenesFrom > 0) return true
                still(gen)
                copyFirst()
                still(gen)
            }
            lock.withLock {
                still(gen)
                val st = store()
                val s = st.read()
                when {
                    s.scenesFrom > 0 -> Unit
                    // A story that appeared after the look (not by a restore: that changes the generation) has no copy.
                    !had && !s.isEmpty -> throw StoryError("upgrade:no-copy")
                    else -> st.write(StoryEngine.switchOn(s, scenesFrom).sorted())
                }
            }
            true
        } catch (e: StoryError) { if (e.code == RESTORE) false else throw e }
    }

    /** Abandons work tied to [gen] once a restore runs or has run since. */
    private fun still(gen: Long) { if (epoch.current() != gen) throw StoryError(RESTORE) }

    private suspend fun copyFirst() {
        try { copy() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { throw StoryError("upgrade:no-copy") }
    }

    private companion object {
        const val RESTORE = "restore-active"
        /** The stored versions rewritten once as today's version: 1 (P5-01, D448) and 2 (P6-01a turn 2, D403). */
        val OLDER = 1 until StoryState.VERSION
    }
}
