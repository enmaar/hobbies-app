package com.hobbies.tracker.system

import android.content.Context
import com.hobbies.tracker.data.Wellbeing.WeekGoal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** The goals kept with "Keep this goal": at most one per week, newest last, the last 8 weeks. */
@Serializable
data class GoalFile(val goals: List<WeekGoal> = emptyList()) {
    fun forWeek(monday: String): WeekGoal? = goals.lastOrNull { it.week == monday }

    fun with(g: WeekGoal): GoalFile = GoalFile((goals.filter { it.week != g.week } + g).sortedBy { it.week }.takeLast(MAX))

    fun without(monday: String): GoalFile = GoalFile(goals.filter { it.week != monday })

    companion object { const val MAX = 8 }
}

/**
 * B24 (D83): the optional weekly goal, files/week_goal.json, written atomically. Phone-only, like the pop-up history
 * (D78): never in Hobbies backups (they read the database, prefs and hero), never synced, and not listed in Android's own
 * backup rules. No reward, streak, reminder or penalty is attached to it.
 */
object WeekGoals {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Mutex()
    private val _state = MutableStateFlow<GoalFile?>(null)
    const val FILE = "week_goal.json"

    private fun file(c: Context) = File(c.applicationContext.filesDir, FILE)

    private fun load(c: Context): GoalFile =
        runCatching { json.decodeFromString(GoalFile.serializer(), file(c).readText()) }.getOrDefault(GoalFile())

    fun state(c: Context): StateFlow<GoalFile?> {
        if (_state.value == null) _state.value = load(c)
        return _state
    }

    suspend fun get(c: Context): GoalFile = lock.withLock { _state.value ?: load(c).also { _state.value = it } }

    private suspend fun update(c: Context, f: (GoalFile) -> GoalFile): GoalFile = withContext(Dispatchers.IO) {
        lock.withLock {
            val cur = _state.value ?: load(c)
            val n = f(cur)
            if (n != cur && ScrollCatches.persist(file(c), json.encodeToString(GoalFile.serializer(), n))) { _state.value = n; n } else cur
        }
    }

    suspend fun keep(c: Context, g: WeekGoal) = update(c) { it.with(g.copy(setAt = System.currentTimeMillis())) }

    suspend fun clear(c: Context, monday: String) = update(c) { it.without(monday) }
}
