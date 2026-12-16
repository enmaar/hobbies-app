package com.hobbies.tracker.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.system.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * P7-09 PERF-5: the full hero derivation ([Rpg.hero], a walk over the whole history) on [Dispatchers.Default] instead of
 * in composition on the main thread, like [rememberHomeBoss]. Null until the first result; after that the last result
 * stays on screen while a newer one is worked out (no flash). Display only: nothing is saved or paid here. A failure is
 * kept as the result (and logged once under [tag]) so the screen can show it, as before.
 */
@Composable
fun rememberHero(snap: Snapshot?, st: RpgState, unlocked: Set<String>, freeze: Boolean, tag: String): Result<Hero>? {
    val ctx = LocalContext.current
    val h by produceState<Result<Hero>?>(null, snap, st, unlocked, freeze) {
        val s = snap ?: return@produceState
        if (st.cls == null) return@produceState
        value = withContext(Dispatchers.Default) {
            runCatching { Rpg.hero(s, st, unlocked, freeze) }.onFailure { CrashLog.error(ctx, tag, it) }
        }
    }
    return h
}
