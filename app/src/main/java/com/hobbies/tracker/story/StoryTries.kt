package com.hobbies.tracker.story

import android.content.Context
import java.io.File

/**
 * D596 (P6-01b safety prerequisite 1, DEFERRED "P6-01a turn 2"): the story writer's try count lives OUTSIDE everything a
 * restore can rewind. story.db's desk tickets come back with every exact restore of an older backup, so a limit counted
 * from them alone would let a restore hand a node fresh tries (with a paid writer: pay again). This phone's own append-only
 * list of writer requests is kept in app-private no-backup storage (`noBackupFilesDir`: never in the Hobbies backup, never
 * in Android's own backup or device transfer) and is never trimmed or rewound; a node may be asked at most
 * [StoryDesk.MAX_TRIES] times in all, whatever the tickets say.
 *
 * Each line is `<node id> <job id>` (two opaque minted ids; never a title, a text or a fact). A request is written here
 * BEFORE the writer is asked (record-before-send): a crash in between leaves one extra counted try, never an uncounted one.
 * A list that can't be read, is damaged or can't be written stops every writer request (fail closed, [StoryError]
 * "tries:io" / "tries:bad" / "tries:full"; the rest of the story pass still runs); nothing is ever dropped from it.
 * Wiped with the app's data (clear data, uninstall, a new phone): there the money journal is the guard (D598).
 *
 * On a NEW phone the list is empty; there the paid writer's own guard is the money journal (D598: in P6-01b a node is one
 * stable queue request, so the journal's one record per key and its two paid tries per request hold on any phone).
 */
internal object StoryTries {
    private const val NAME = "story-tries.txt"
    /** Far above any real use (at most two lines per planned beat). A full list is never trimmed: requests stop instead. */
    internal const val MAX_LINES = 100_000
    private val lock = Any()

    private fun file(c: Context) = File(c.applicationContext.noBackupFilesDir, NAME)

    /** This phone's list as the engine's [StoryEngine.Tries]. */
    fun of(c: Context): StoryEngine.Tries = OnFile(file(c))

    /** Pure file parts (unit-tested without Android). */
    class OnFile(private val f: File) : StoryEngine.Tries {
        /** node id → distinct job ids asked for it (read whole each time: a handful of lines, and never a stale copy). */
        private fun read(): Map<String, Set<String>> = synchronized(lock) {
            if (!f.exists()) return emptyMap()
            lines().map { parse(it) ?: throw StoryError("tries:bad") }.groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
        }

        /** The kept lines. A line that isn't two minted ids means the list was damaged: fail closed, never drop a try. */
        private fun lines(): List<String> = if (!f.exists()) emptyList()
            else try { f.readLines(Charsets.UTF_8).filter { it.isNotEmpty() } } catch (e: Exception) { throw StoryError("tries:io") }

        override fun jobs(node: String): Set<String> = read()[node] ?: emptySet()

        fun used(node: String): Int = jobs(node).size

        override fun record(node: String, job: String) = synchronized(lock) {
            if (!StoryRules.isMinted(node, StoryRules.NODE) || !StoryRules.isMinted(job, StoryRules.JOB)) throw StoryError("tries:id")
            val have = lines().onEach { if (parse(it) == null) throw StoryError("tries:bad") }
            val line = "$node $job"
            if (line in have) return@synchronized
            if (have.size + 1 > MAX_LINES) throw StoryError("tries:full")
            f.parentFile?.mkdirs()
            // The shared durable write (flushed, read back, renamed or atomically replaced): never deletes the old list
            // first, so a failed write leaves every earlier try counted and the request is not sent.
            try { com.hobbies.tracker.backup.LocalFiles.writeAtomic(f, (have + line).joinToString("\n", postfix = "\n")) }
            catch (e: Exception) { throw StoryError("tries:io") }
        }

        /** Numbers only, for the Hobbies Test device check: lines kept and the most tries any one node used. */
        fun report(): Pair<Int, Int> = read().let { m -> m.values.sumOf { it.size } to (m.values.maxOfOrNull { it.size } ?: 0) }

        /** A line exactly as written (never trimmed or normalised): two minted ids, one space. */
        private fun parse(s: String): Pair<String, String>? {
            val parts = s.split(' ')
            if (parts.size != 2) return null
            val (node, job) = parts
            return if (StoryRules.isMinted(node, StoryRules.NODE) && StoryRules.isMinted(job, StoryRules.JOB)) node to job else null
        }
    }

    /** Hobbies Test device check: this phone's list in numbers. */
    fun report(c: Context): Pair<Int, Int> = OnFile(file(c)).report()
}
