package com.hobbies.tracker.data

/**
 * B21 (D66): ongoing manga and shows. "Caught up" = you have read or watched everything that is out of a title that is
 * still running, and it waits on its own shelf ([Shelf.CAUGHT_UP]) until more is out. Never a completion: no FINISH
 * log, kill, loot or Boss defeated recap. Pure (unit-tested); reuses B20's look-up counts ([Durations]).
 */
object CaughtUp {
    fun applies(i: Item): Boolean = i.type == MediaType.MANGA || i.type == MediaType.ANIME || i.type == MediaType.SERIES

    /** Still running, as a look-up said (kept under your own length too, B20 C03). */
    fun ongoing(i: Item): Boolean = applies(i) && i.length?.ongoing == true

    /** Chapters / episodes out so far, or null when unknown. */
    fun outNow(i: Item): Int? = when (i.type) {
        MediaType.MANGA -> i.length?.chapters?.takeIf { it > 0 } ?: i.totalChapters?.takeIf { it > 0 }
        MediaType.ANIME, MediaType.SERIES -> {
            val aired = i.length?.episodes?.takeIf { l -> l.isNotEmpty() && l.all { it > 0 } }?.sum()
            aired ?: i.seasonCounts.takeIf { c -> c.isNotEmpty() && c.all { it > 0 } }?.sum()
        }
        else -> null
    }

    /** Chapters / episodes done in all, or null when the seasons before this one are unknown. */
    fun done(i: Item): Int? = when (i.type) {
        MediaType.MANGA -> i.chapter
        MediaType.ANIME, MediaType.SERIES -> {
            val counts = Durations.seasonCounts(i)
            val s = i.season.coerceAtLeast(1)
            val before = counts.take(s - 1)
            if (counts.size >= s - 1 && before.all { it != null }) before.sumOf { it!! } + i.episode.coerceAtLeast(0) else null
        }
        else -> null
    }

    /** At the newest chapter / episode that is out of a title still running. */
    fun atLatest(i: Item): Boolean {
        if (!ongoing(i)) return false
        val out = outNow(i) ?: return false
        val d = done(i) ?: return false
        return d >= out
    }

    /**
     * Whether a +1 or a linked-app report that moved [before] to [after] should ask "Caught up?" instead of "Looks
     * finished?": the title is still running and the step reached what is out.
     */
    fun reached(before: Item, after: Item): Boolean = after.status != Status.FINISHED && atLatest(after) && !atLatest(before)

    /** On the Caught up shelf, and more is out than you have read or watched: "New chapters out" / "New episodes out". */
    fun newOut(i: Item): Int? {
        if (i.place != Place.CAUGHT_UP) return null
        val out = outNow(i) ?: return null
        val d = done(i) ?: return null
        return (out - d).takeIf { it > 0 }
    }

    fun newOutText(i: Item): String? = newOut(i)?.let { n ->
        val unit = if (i.type == MediaType.MANGA) "chapter" else "episode"
        "$n new $unit${if (n == 1) "" else "s"} out"
    }
}
