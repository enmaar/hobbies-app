package com.hobbies.tracker.story

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.ProgressRules
import java.util.Locale

/**
 * D1050 (owner 2026-12-25, "ok good" to pages every 10 %): story PAGES along the way of a title. Pure, unit-tested.
 *
 * A title run earns an opening page on its first logged session after the story engine's clock ([StoryState.scenesFrom]),
 * then one page per step of its grid, and its finish chapter as before ([StoryRules.triggers]). Each page is a
 * `panels` entitlement on the title's own arc, id `sent:page:<title>:<run>:<step>` (D1051):
 * - `start`: the opening page (dated at that first counted session);
 * - `p10` … `p90` (a long title) or `p25` / `p50` / `p75` (a short title, [isShort]): progress crossed that percentage
 *   between the story's stored frontier and the position logged now (dated now: the frontier is the story's own record
 *   that the step was not reached before, and it only ever rises, so a step is crossed once);
 * - `s03` … `s27`: a title with no known length, every 3rd counted session (dated at that session).
 * Pages only move forward: a page trigger is never sent as "taken back", so an earned page stays after an Undo or a
 * correction (like encounter wins). History before the clock earns nothing: a title already started when the clock was
 * set starts its percentage pages from the position the story first recorded for it.
 */
object StoryPages {
    const val KIND = "page"
    const val START = "start"
    /** A long title's steps (percent). */
    val LONG = listOf(10, 20, 30, 40, 50, 60, 70, 80, 90)
    /** A short title's steps (percent). */
    val SHORT = listOf(25, 50, 75)
    /** A title with no known length: a page every [SESSION_EVERY] counted sessions, at most [SESSION_PAGES]. */
    const val SESSION_EVERY = 3
    const val SESSION_PAGES = 9
    /** Short = under these (D1052): manga chapters, anime/series episodes, minutes (audiobooks, games, e-books). */
    const val SHORT_CHAPTERS = 40
    const val SHORT_EPISODES = 26
    const val SHORT_MINUTES = 600

    /** One logged session of a title (time and kind only: no amounts, notes or places). */
    data class Log(val at: Long, val kind: String)

    /** True when the title's own known length is short (D1052). Unknown lengths count as long. */
    fun isShort(i: Item): Boolean = when (i.type) {
        MediaType.MANGA -> (i.totalChapters ?: 0) in 1 until SHORT_CHAPTERS
        MediaType.ANIME, MediaType.SERIES -> i.seasonCounts.sum().takeIf { it > 0 }?.let { it < SHORT_EPISODES } ?: false
        MediaType.AUDIOBOOK -> ((i.totalMinutes ?: 0).takeIf { it > 0 } ?: lengthMinutes(i)) in 1 until SHORT_MINUTES
        MediaType.GAME, MediaType.EBOOK -> lengthMinutes(i) in 1 until SHORT_MINUTES
    }

    private fun lengthMinutes(i: Item): Int = i.length?.takeIf { it.ongoing != true }?.minutes ?: 0

    /** How many pages one run of a title gets along the way, the opening page included (a short title: 3 steps, by
     *  percentage or, when only an estimated length is known, by sessions; D1054). */
    fun pageCount(i: Item): Int = 1 + if (isShort(i)) SHORT.size else maxOf(LONG.size, SESSION_PAGES)

    /** Session pages a run can earn: a short title (by its estimated length) 3, others [SESSION_PAGES] (D1054). */
    fun sessionPages(i: Item): Int = if (isShort(i)) SHORT.size else SESSION_PAGES

    /** True when [fractionAt] can place a position of this title (its length is known in its own units). */
    fun lengthKnown(i: Item): Boolean = when (i.type) {
        MediaType.MANGA, MediaType.AUDIOBOOK -> (i.totalChapters ?: 0) > 0
        MediaType.ANIME, MediaType.SERIES -> i.seasonCounts.sum() > 0 || i.episodesThisSeason != null
        MediaType.EBOOK, MediaType.GAME -> i.percent > 0
    }

    /**
     * The share done at a logged position [pos] in the title's own units ([StoryRules.position]: chapters, percent, or
     * season × 10000 + episode), with the title's current length; null when the length is unknown.
     */
    fun fractionAt(i: Item, pos: Double): Float? {
        if (pos.isNaN() || pos < 0) return null
        val f = when (i.type) {
            MediaType.MANGA -> i.totalChapters?.takeIf { it > 0 }?.let { (pos / it).toFloat() }
            // A chapter position needs a chapter total (a minutes-only audiobook has no chapter scale).
            MediaType.AUDIOBOOK -> i.totalChapters?.takeIf { it > 0 }?.let { (pos / it).toFloat() }
            MediaType.EBOOK, MediaType.GAME -> (pos / 100.0).toFloat()
            MediaType.ANIME, MediaType.SERIES -> {
                val season = (pos / 10000).toLong().toInt(); val episode = (pos - season * 10000.0).toInt()
                if (season < 1) null else Progress.fraction(i.copy(season = season, episode = episode))
            }
        }
        return f?.coerceIn(0f, 1f)
    }

    /**
     * The page triggers of run [run] of title [i] now. [logs] = the title's sessions (any order); [runStart] = when this
     * run began (0 = the first run); [oldPos] = the story's stored frontier for this run (null = none yet); [newPos] = the
     * position logged now; [from] = the engine clock ([StoryState.scenesFrom], 0 = off: no pages); [importedAt] = when the
     * title came in with history from elsewhere (null = not imported; D720: that history pays nothing, and only the
     * imported first run carries it, a replay starts fresh); [sessionPaged] = this run already earned session pages.
     */
    fun triggers(i: Item, run: Int, runStart: Long, logs: List<Log>, oldPos: Double?, newPos: Double?, from: Long, now: Long,
                 importedAt: Long? = null, sessionPaged: Boolean = false): List<Trigger> {
        if (from <= 0 || i.id <= 0 || run < 1) return emptyList()
        val arc = StoryRules.titleArc(i.id)
        fun t(step: String, at: Long) = Trigger(KIND, listOf(i.id, run, step), arc, StoryRules.PANELS, at, true)
        // ChatGPT F04: never a session dated after now, and the imported first run counts only sessions after the import.
        val importedRun = importedAt != null && run == 1
        val runLogs = logs.filter { it.at <= now && (runStart <= 0 || it.at >= runStart) && (!importedRun || it.at > importedAt!!) }.sortedBy { it.at }
        val counted = runLogs.filter { it.at >= from }
        // ChatGPT F03: a finish on its own is no session: it opens no page (the finish chapter is its story).
        val sessions = counted.filter { it.kind != ProgressRules.KIND_FINISH }
        if (sessions.isEmpty()) return emptyList()
        val out = mutableListOf(t(START, sessions.first().at))
        val fNew = newPos?.let { fractionAt(i, it) }
        if (fNew == null) {
            // No known length (or nothing logged as a position): every 3rd counted session.
            for (k in 1..sessionPages(i)) {
                val nth = k * SESSION_EVERY
                if (sessions.size < nth) break
                out += t(String.format(Locale.ROOT, "s%02d", nth), sessions[nth - 1].at)
            }
            return out
        }
        // The story's frontier says how far this run was before. None yet = 0 only for a fresh run wholly after the clock
        // (also when the engine first runs after several sessions: ChatGPT F01). Otherwise the grid starts at this position:
        // the imported first run (its imported progress was never earned here, D720), a run already paging by sessions
        // (its one grid, D1054), and every game with no stored percent (a finish sets 100 % without logged progress, F03; so a
        // game's percentage pages start at the first percent the story stores, D1056).
        val fOld = when {
            oldPos != null -> fractionAt(i, oldPos) ?: return out
            importedRun || sessionPaged || i.type == MediaType.GAME -> return out
            runLogs.first().at >= from -> 0f
            else -> return out
        }
        val steps = if (isShort(i)) SHORT else LONG
        for (p in steps) if (reached(fNew, p) && !reached(fOld, p)) out += t(String.format(Locale.ROOT, "p%02d", p), now)
        return out
    }

    /** True when run [run] of title [itemId] already earned session pages (`s03`…; never the opening page `start`). */
    fun sessionPaged(ents: List<Entitlement>, itemId: Long, run: Int): Boolean = ents.any { e ->
        e.trigger == KIND && e.id.split(':').let { p -> p.size == 5 && p[2] == itemId.toString() && p[3] == run.toString() &&
            p[4] != START && p[4].startsWith("s") && validStep(p[4]) }
    }

    /** Pages per run for each planned title; a title that is gone gets 0 more (its earned pages still get nodes, F02). */
    fun perTitle(titles: List<Long>, byId: Map<Long, Item>): Map<Long, Int> = titles.associateWith { id -> byId[id]?.let(::pageCount) ?: 0 }

    private fun reached(f: Float, percent: Int) = f * 100f + 1e-3f >= percent

    /** True for a page entitlement id's step part (`start`, `p10`…`p90` / `p25`/`p50`/`p75`, `s03`…`s27`). */
    fun validStep(step: String): Boolean = step == START ||
        (step.length == 3 && step[0] == 'p' && step.drop(1).toIntOrNull()?.let { it in LONG || it in SHORT } == true) ||
        (step.length == 3 && step[0] == 's' && step.drop(1).toIntOrNull()?.let { it in SESSION_EVERY..SESSION_EVERY * SESSION_PAGES && it % SESSION_EVERY == 0 } == true)
}
