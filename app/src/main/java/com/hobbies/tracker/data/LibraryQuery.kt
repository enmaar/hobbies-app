package com.hobbies.tracker.data

import java.text.Normalizer

/**
 * B18: search, filters and sorting of the Library. Pure (no Android), so it is unit tested with large libraries.
 *
 * - Search looks at every moment at once (global): title, creator, year, note and quote, ignoring case and accents
 *   ("pokemon" finds "Pokémon").
 * - Filters combine with AND between groups and OR inside a group (type GAME or ANIME, AND length LONG, AND …).
 * - B22 (D74): tags filter like the other groups (any chosen tag), and search also finds a title by its tags.
 */
object LibraryQuery {

    /** Rough length of a whole title, from what the app already knows (B20: games use their length estimate). */
    enum class Length(val label: String) { SHORT("Short · under 5 h"), MEDIUM("Medium · 5–20 h"), LONG("Long · 20 h +"), UNKNOWN("Unknown length") }

    enum class Sort(val label: String) {
        /** Now, Up next in queue order, then Someday, Paused, Abandoned and Finished (newest first). */
        SMART("Smart order"),
        RECENT("Recently active"),
        ADDED("Date added"),
        TITLE("Title A–Z"),
        RATING("Rating"),
        LENGTH("Length"),
    }

    data class Filter(
        val text: String = "",
        /** null = all six moments. Ignored while searching (search is global). */
        val moment: Moment? = null,
        val places: Set<Place> = emptySet(),
        val types: Set<MediaType> = emptySet(),
        val lengths: Set<Length> = emptySet(),
        val platforms: Set<String> = emptySet(),
        val favoritesOnly: Boolean = false,
        val sort: Sort = Sort.SMART,
        /** B22: titles with any of these tags (stored spelling, see [Tags]). */
        val tags: Set<String> = emptySet(),
    ) {
        val searching: Boolean get() = text.isNotBlank()
        /** How many filters (besides moment and search) are on, for the "Filters (n)" button. */
        val count: Int get() = places.size + types.size + lengths.size + platforms.size + tags.size + (if (favoritesOnly) 1 else 0)
        /** The Up next queue can be reordered only when it is shown alone, in queue order, unfiltered. */
        val canReorder: Boolean get() = !searching && moment != null && Place.UP_NEXT in places && places.all { it == Place.NOW || it == Place.UP_NEXT } && types.isEmpty() &&
            lengths.isEmpty() && platforms.isEmpty() && tags.isEmpty() && !favoritesOnly && sort == Sort.SMART
    }

    /**
     * Total minutes of a whole title, or null when unknown. B20 closeout F03: the same length the title page shows
     * ([Durations.whole]: your own length first, then what you entered, then a confirmed look-up), for every type.
     */
    // Final closeout C03: what has aired of a show without a known plan is not its length ("Unknown" group).
    fun totalMinutes(i: Item): Int? = Durations.whole(i, 0L)?.takeIf { !it.soFar }?.whole?.minutes?.takeIf { it > 0 }

    fun length(i: Item): Length = when (val m = totalMinutes(i)) {
        null -> Length.UNKNOWN
        in 0 until 5 * 60 -> Length.SHORT
        in 5 * 60..20 * 60 -> Length.MEDIUM
        else -> Length.LONG
    }

    /** Where a title is played, read or watched: the linked app, or "Not linked". */
    fun platform(i: Item): String = when (i.linkSource) {
        "steam" -> "Steam"
        "psn" -> "PlayStation"
        "anilist" -> "AniList"
        "trakt" -> "Trakt"
        "listen" -> "Listen"
        null, "" -> NOT_LINKED
        else -> i.linkSource.replaceFirstChar { it.uppercase() }
    }

    const val NOT_LINKED = "Not linked"

    /** The platforms that occur in [items], in a fixed order (for the filter chips). */
    fun platforms(items: List<Item>): List<String> = items.map(::platform).distinct().sortedWith(compareBy({ it == NOT_LINKED }, { it }))

    fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim()

    fun matches(i: Item, words: List<String>): Boolean {
        if (words.isEmpty()) return true
        val hay = fold((listOfNotNull(i.title, i.creator, i.year, i.note, i.quoteText) + Tags.parse(i.tags)).joinToString(" "))
        return words.all { it in hay }
    }

    fun apply(all: List<Item>, f: Filter): List<Item> {
        val words = fold(f.text).split(Regex("\\s+")).filter { it.isNotEmpty() }
        val out = all.filter { i ->
            (f.searching || f.moment == null || i.moment == f.moment) &&
                matches(i, words) &&
                (f.places.isEmpty() || i.place in f.places) &&
                (f.types.isEmpty() || i.type in f.types) &&
                (f.lengths.isEmpty() || length(i) in f.lengths) &&
                (f.platforms.isEmpty() || platform(i) in f.platforms) &&
                (f.tags.isEmpty() || Tags.parse(i.tags).any { it in f.tags }) &&
                (!f.favoritesOnly || i.isFavorite)
        }
        return sort(out, f.sort)
    }

    private fun recent(i: Item) = maxOf(i.lastActivityAt ?: 0L, i.finishedAt ?: 0L, i.startedAt ?: 0L, i.addedAt)

    fun sort(items: List<Item>, sort: Sort): List<Item> {
        val byTitle = compareBy<Item, String>(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.id }
        return when (sort) {
            Sort.SMART -> items.sortedWith(
                compareBy<Item> { it.place.ordinal }
                    .thenBy { if (it.place == Place.NOW || it.place == Place.UP_NEXT) it.moment.ordinal else 0 }
                    .thenBy { if (it.place == Place.UP_NEXT) it.queueOrder else 0 }
                    .thenBy { if (it.place == Place.UP_NEXT) it.addedAt else 0L }
                    .thenByDescending { if (it.place == Place.FINISHED) it.finishedAt ?: 0L else recent(it) }
                    .thenBy { it.moment.ordinal }.then(byTitle),
            )
            Sort.RECENT -> items.sortedWith(compareByDescending<Item> { recent(it) }.then(byTitle))
            Sort.ADDED -> items.sortedWith(compareByDescending<Item> { it.addedAt }.then(byTitle))
            Sort.TITLE -> items.sortedWith(byTitle)
            // Rated titles first (5 → 1), unrated after them.
            Sort.RATING -> items.sortedWith(compareByDescending<Item> { it.rating ?: 0 }.then(byTitle))
            // Shortest first, unknown lengths last.
            Sort.LENGTH -> items.sortedWith(compareBy<Item> { totalMinutes(it) ?: Int.MAX_VALUE }.then(byTitle))
        }
    }

    /** What an empty result says. */
    fun emptyText(f: Filter, libraryEmpty: Boolean): String = when {
        libraryEmpty -> "Nothing here yet. Add a title or paste a whole list."
        f.searching -> "Nothing matches “${f.text.trim()}” in any moment."
        f.places == setOf(Place.SOMEDAY) -> "Your Someday list is empty. Save titles here that you don't want in Up next yet."
        f.places == setOf(Place.ABANDONED) -> "Nothing abandoned. Good taste, or great patience."
        f.places == setOf(Place.PAUSED) -> "Nothing paused. Pause something from its page."
        f.places == setOf(Place.CAUGHT_UP) -> "Nothing caught up. When you reach the newest chapter or episode of something still running, it can wait here."
        f.places == setOf(Place.FINISHED) -> "Nothing finished yet. You've got this."
        f.places == setOf(Place.ARCHIVED) -> "Nothing archived. Books of a switched-off moment (Kobo reading) wait here, with all their progress."
        f.count > 0 -> "No titles match these filters."
        else -> "Nothing here yet. Add a title or paste a whole list."
    }
}

/**
 * B18: moving titles between places, as pure rules (used by [Repository.moveTo]), so the one-current-pick-per-moment rule
 * and the queue order are unit tested. Never touches progress, dates of history, rating or logs.
 */
object PlaceRules {
    /**
     * The changed titles when [id] moves to [to] in its moment. [all] = the titles of that moment. Moving to NOW makes the
     * old current pick the front of Up next (as [Repository.makeActive]). Moving to UP_NEXT puts it at the end of the
     * queue ([top] = the front). Leaving ON_HOLD clears the shelf ("" when it was set, so the change syncs).
     */
    fun move(all: List<Item>, id: Long, to: Place, now: Long, top: Boolean = false): List<Item> {
        val i = all.firstOrNull { it.id == id } ?: return emptyList()
        if (i.place == to) return emptyList()
        val queue = all.filter { it.status == Status.UP_NEXT && it.id != id }
        val cleared = if (i.shelf != null) "" else null
        return when (to) {
            Place.NOW -> {
                val front = (queue.minOfOrNull { it.queueOrder } ?: 0) - 1
                all.filter { it.status == Status.ACTIVE && it.id != id }.map { it.copy(status = Status.UP_NEXT, queueOrder = front) } +
                    i.copy(status = Status.ACTIVE, shelf = cleared, startedAt = i.startedAt ?: now, finishedAt = null)
            }
            Place.UP_NEXT -> listOf(i.copy(
                status = Status.UP_NEXT, shelf = cleared, finishedAt = null,
                queueOrder = if (top) (queue.minOfOrNull { it.queueOrder } ?: 0) - 1 else (queue.maxOfOrNull { it.queueOrder } ?: 0) + 1,
            ))
            Place.SOMEDAY -> listOf(i.copy(status = Status.ON_HOLD, shelf = Shelf.SOMEDAY, finishedAt = null))
            Place.ABANDONED -> listOf(i.copy(status = Status.ON_HOLD, shelf = Shelf.ABANDONED, finishedAt = null))
            Place.PAUSED -> listOf(i.copy(status = Status.ON_HOLD, shelf = cleared, finishedAt = null))
            // B21 (D66): waiting for more chapters/episodes. Like Pause: no promotion, progress and history untouched.
            Place.CAUGHT_UP -> listOf(i.copy(status = Status.ON_HOLD, shelf = Shelf.CAUGHT_UP, finishedAt = null))
            // Finishing has its own transaction with rewards and the recap (Repository.finish).
            Place.FINISHED -> emptyList()
            // P4-03 (D101): only the moment switch archives (MomentSwitch), never a move by hand.
            Place.ARCHIVED -> emptyList()
        }
    }

    /** The queue in the new order [ids] (from a drag): queueOrder 0..n-1, only the titles whose number changed. */
    fun reorder(queue: List<Item>, ids: List<Long>): List<Item> {
        val byId = queue.associateBy { it.id }
        // Titles that joined or left the queue meanwhile: ignore unknown ids, keep the others after the dragged ones.
        val ordered = ids.mapNotNull { byId[it] } + queue.filter { it.id !in ids }.sortedBy { it.queueOrder }
        return ordered.mapIndexedNotNull { n, it -> if (it.queueOrder != n) it.copy(queueOrder = n) else null }
    }

    /**
     * B18 closeout F01: [i] moved to another [moment]; [target] = the titles already in that moment. Someday, Paused and
     * Abandoned titles keep their place (status ON_HOLD and their shelf), a finished title stays finished; only a current
     * pick or Up next title joins the new moment as before: its current pick when it has none, else the end of Up next.
     * Progress, history, rating and favourite are untouched. The type becomes one the new moment allows.
     */
    fun changeMoment(i: Item, moment: Moment, target: List<Item>): Item {
        if (i.moment == moment) return i
        val type = if (i.type in moment.types) i.type else moment.defaultType
        val endOfQueue = (target.filter { it.status == Status.UP_NEXT && it.id != i.id }.maxOfOrNull { it.queueOrder } ?: 0) + 1
        val hasActive = target.any { it.status == Status.ACTIVE && it.id != i.id }
        val status = when (i.status) {
            Status.FINISHED, Status.ON_HOLD -> i.status
            else -> if (hasActive) Status.UP_NEXT else Status.ACTIVE
        }
        return i.copy(moment = moment, type = type, status = status, queueOrder = endOfQueue)
    }

    /** The favourite switched; unfavouriting stores false (not null) so the change syncs. */
    fun toggleFavorite(i: Item): Item = i.copy(favorite = !i.isFavorite)
}
