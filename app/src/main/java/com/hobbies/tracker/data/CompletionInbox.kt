package com.hobbies.tracker.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File
import java.time.ZoneId

/**
 * B17: the phone's saved [InboxState] (files/completions.json, written atomically like the hero file). Phone-only:
 * not in backups or sync, because recaps are derived from the library itself ([CompletionRules.reconcile]); ratings,
 * notes and quotes live on the title and travel with backups and sync.
 */
class CompletionInbox(context: Context) {
    private val app = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file = File(context.filesDir, "completions.json")
    private val lock = Mutex()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<InboxState> = _state
    /** The restore generation the library was last read in: a different one means the save was replaced (no recaps for that). */
    private var gen = com.hobbies.tracker.backup.RestoreGuard.generation

    private fun load(): InboxState = runCatching { json.decodeFromString(InboxState.serializer(), file.readText()) }.getOrDefault(InboxState())

    private fun save(s: InboxState) {
        // D380: the same durable write as the hero file (synced temp, read back, atomic rename; the old file never deleted
        // first). A failed write keeps the old file and is logged; the in-memory state moves on for this run (before, a
        // failed write threw, and a failed rename deleted the file). At worst a recap shows once more after a restart.
        runCatching { com.hobbies.tracker.rpg.HeroFile.write(file, json.encodeToString(InboxState.serializer(), s)) }
            .onFailure { com.hobbies.tracker.system.CrashLog.error(app, "completions save", it) }
        _state.value = s
    }

    private suspend fun update(f: (InboxState) -> InboxState): InboxState = lock.withLock {
        val n = f(_state.value)
        if (n != _state.value) save(n)
        n
    }

    /** Reads the library for new completions. Skipped while a restore runs; the first read after one records quietly. */
    suspend fun reconcile(items: List<Item>, now: Long = System.currentTimeMillis()) {
        if (com.hobbies.tracker.backup.RestoreGuard.active) return
        val zone = ZoneId.systemDefault()
        update { st ->
            val g = com.hobbies.tracker.backup.RestoreGuard.generation
            val silent = g != gen
            gen = g
            CompletionRules.reconcile(st, items, now, silent) { CompletionRules.quietAt(it, zone) }
        }
    }

    suspend fun opened(r: Recap, now: Long = System.currentTimeMillis()) { update { CompletionRules.opened(it, r, now) } }
    suspend fun shown(r: Recap) { update { CompletionRules.shown(it, r) } }
    suspend fun ask(itemId: Long, at: Long) { update { CompletionRules.ask(it, itemId, at) } }
    suspend fun askCaughtUp(itemId: Long, at: Long) { update { CompletionRules.askCaughtUp(it, itemId, at) } }
    suspend fun answered(itemId: Long) { update { CompletionRules.answered(it, itemId) } }
    suspend fun declined(itemId: Long) { update { CompletionRules.declined(it, itemId) } }

    /** Titles with a recap still waiting: their boss rewards are kept for the recap (not shown as a separate moment). */
    fun heldItems(): Set<Long> = _state.value.recaps.map { it.itemId }.toSet()
}
