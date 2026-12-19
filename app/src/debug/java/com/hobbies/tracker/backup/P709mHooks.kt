package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import kotlinx.coroutines.delay
import java.io.File

/**
 * P7-09 proper (D772): the measurements of the pre-audit §6 on a large made-up library, Hobbies Test only. Prints numbers
 * (KEY=value), never titles. Every made-up title is called "P709M <n>" and has an id in its own high band, so `clean`
 * finds exactly them. Commands, comma-separated, in order:
 *   seed:N:M  adds N made-up manga (one is the quick-moment pick, the rest in the Someday list) and M made-up +1 logs
 *             spread over the last year, then runs one reward round: SEED_ITEMS, SEED_LOGS, REWARD_MS
 *   plus:K    K timed +1s on the made-up pick, 1.2 s apart (a +1 waits for its reward round): PLUS_N, PLUS_P50_MS, PLUS_MAX_MS
 *   snap      times three full snapshot reads (titles + history + the day walk): SNAP_P50_MS
 *   sizes     ITEMS, LOGS, OPS (rows), RPG_KB (rpg_state.json), SYNC_KB (cloud sync state, 0 without a profile)
 *   clean     removes every made-up title and its logs: CLEAN_ITEMS
 * The hero keeps what the made-up history paid (Hobbies Test only; the section runs in targeted runs only).
 */
object P709mHooks {
    private const val PREFIX = "P709M "
    /** Far above every phone id Hobbies Test hands out in a run, below the web band. */
    private const val BASE = 9_000_000_000L
    /** The real quick pick that `seed` moved to Up next; `clean` makes it the pick again. */
    private var oldPick: Long? = null

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val app = c.applicationContext
        val repo = app.repo
        fun p50(xs: List<Long>) = xs.sorted()[xs.size / 2]
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val parts = cmd.split(':')
            when (parts[0]) {
                "seed" -> {
                    val n = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 5_000) ?: 500
                    val m = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 100_000) ?: 20_000
                    val now = System.currentTimeMillis()
                    val made = (0 until n).map { k ->
                        Item(id = BASE + k, title = "$PREFIX$k", type = MediaType.MANGA, moment = Moment.QUICK,
                            status = if (k == 0) Status.ACTIVE else Status.ON_HOLD, shelf = if (k == 0) null else Shelf.SOMEDAY, queueOrder = k, chapter = 0, totalChapters = 100_000,
                            addedAt = now - 400L * 86_400_000L)
                    }
                    val rnd = java.util.Random(709)
                    val year = 365L * 86_400_000L
                    val madeLogs = (0 until m).map { k ->
                        val item = made[rnd.nextInt(n)]
                        LogEntry(id = BASE + k, itemId = item.id, moment = item.moment, type = item.type,
                            at = now - 60_000L - (rnd.nextDouble() * year).toLong(), minutes = 6, units = 1.0, kind = ProgressRules.KIND_PLUS)
                    }
                    // The current quick pick steps aside (Up next) so the made-up one is the only active quick title.
                    val before = repo.allItemsOnce().filter { !it.title.startsWith(PREFIX) }
                    before.firstOrNull { it.moment == Moment.QUICK && it.status == Status.ACTIVE }?.let { oldPick = it.id }
                    val keep = before.map { if (it.moment == Moment.QUICK && it.status == Status.ACTIVE) it.copy(status = Status.UP_NEXT) else it }
                    val keepLogs = repo.allLogsOnce().filter { it.itemId < BASE }
                    repo.withProgressPaused { repo.replaceAll(keep + made, keepLogs + madeLogs, repo.allOpsOnce()) }
                    line("SEED_ITEMS", n); line("SEED_LOGS", m)
                    val t = System.nanoTime(); repo.rpgUpdate(); line("REWARD_MS", (System.nanoTime() - t) / 1_000_000)
                }
                "plus" -> {
                    val k = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 50) ?: 10
                    val id = BASE
                    val times = mutableListOf<Long>()
                    repeat(k) {
                        val t = System.nanoTime()
                        val r = repo.plusOne(id)
                        if (r != null) times += (System.nanoTime() - t) / 1_000_000
                        delay(1_200)
                    }
                    line("PLUS_N", times.size)
                    if (times.isNotEmpty()) { line("PLUS_P50_MS", p50(times)); line("PLUS_MAX_MS", times.max()) }
                }
                "snap" -> {
                    val times = (0 until 3).map { val t = System.nanoTime(); repo.snapshotNow(); (System.nanoTime() - t) / 1_000_000 }
                    line("SNAP_P50_MS", p50(times))
                }
                "sizes" -> {
                    line("ITEMS", repo.allItemsOnce().size); line("LOGS", repo.allLogsOnce().size); line("OPS", repo.allOpsOnce().size)
                    fun kb(f: File) = if (f.exists()) f.length() / 1024 else 0
                    line("RPG_KB", kb(File(app.filesDir, "rpg_state.json")))
                    line("SYNC_KB", kb(File(app.filesDir, "cloud_sync_state.json")))
                }
                "clean" -> {
                    val all = repo.allItemsOnce()
                    val mine = all.filter { it.id >= BASE && it.title.startsWith(PREFIX) }
                    if (mine.isNotEmpty()) {
                        val ids = mine.map { it.id }.toSet()
                        repo.withProgressPaused {
                            repo.replaceAll(all.filter { it.id !in ids }, repo.allLogsOnce().filter { it.itemId !in ids }, repo.allOpsOnce())
                        }
                    }
                    oldPick?.let { id -> repo.get(id)?.let { repo.moveTo(it.id, com.hobbies.tracker.data.Place.NOW) } }
                    oldPick = null
                    line("CLEAN_ITEMS", mine.size)
                }
                else -> line("UNKNOWN", parts[0])
            }
        }
    }
}
