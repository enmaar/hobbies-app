package com.hobbies.tracker.discovery

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * P7-01 proof (D270-D273 design, reports/P7-01-02_design.md §3), Hobbies Test only: a Discover list of NEW titles per
 * category, ranked on the phone from free source answers and the owner's own list (read only) plus like / not-for-me
 * feedback. Pure logic: no network, no files, no clock. Nothing here writes a title, a log, the hero or a reward.
 *
 * Honesty rules (AC1): a candidate exists only when a source answered with it; its rating is the source's own number
 * (0-100 after scaling) or null ("no rating"), with the source's count or null ("count not given"). Never invented.
 */
@Serializable
data class Candidate(
    /** `disc:<source>:<part>` (D128 derived shape, design §3): stable over refreshes, never on the wire, not in Ids.KINDS. */
    val key: String,
    val category: MediaType,
    val source: String,
    /** The exact id in the source (may be mixed case). */
    val sourceId: String,
    val title: String,
    /** Author / maker when the source gives it (shown beside the title; never part of the title match). */
    val creator: String? = null,
    val year: Int? = null,
    val coverUrl: String? = null,
    /** The source's rating scaled to 0-100, or null when the source gives none. */
    val rating: Int? = null,
    /** How many ratings/reviews it is based on, or null when the source doesn't say. */
    val ratingCount: Int? = null,
    /** Lower-case genre words from the source. */
    val tags: List<String> = emptyList(),
    /** Episodes / chapters / pages when the source gives them (for the "too long" reason). */
    val length: Int? = null,
)

enum class Verdict { LIKE, DISLIKE }

/** Reasons the owner can give with "Not for me" (design §3). */
enum class DislikeReason(val label: String) { TOO_LONG("Too long"), NOT_MY_GENRE("Not my genre"), ALREADY_KNOW("Already know it"), JUST_HIDE("Just hide it") }

@Serializable
data class Feedback(
    val key: String,
    val category: MediaType,
    val verdict: Verdict,
    val reason: DislikeReason? = null,
    /** The candidate's tags when the feedback was given (so it still counts after the candidate leaves the list). */
    val tags: List<String> = emptyList(),
    val length: Int? = null,
    val at: Long = 0,
)

data class Ranked(val candidate: Candidate, val score: Double, val reasons: List<String>)

object Discovery {
    /** Default and allowed size of a category's list (D273: 10, setting 5-20). */
    const val TOP_DEFAULT = 10
    val TOP_RANGE = 5..20

    /** Prior for the honest (Bayesian) score: an unknown title counts as this good … */
    const val PRIOR_RATING = 65.0
    /** … and its own rating weighs as much as the prior after this many ratings. */
    const val PRIOR_COUNT = 50.0
    /** A rating whose count the source doesn't give is trusted like PRIOR_COUNT ratings (half way). */
    const val UNKNOWN_COUNT_WEIGHT = PRIOR_COUNT
    /** Points for each unit of taste weight on a candidate's tags, and the cap on the whole taste part. */
    const val TASTE_POINTS = 3.0
    const val TASTE_CAP = 18.0
    /** "Too long" lowers titles longer than the category's limit by this much per reason given (capped at 3). */
    const val TOO_LONG_PENALTY = 6.0
    /** A title the owner liked floats up (it stays in Discover until they add it, which the build does). */
    const val LIKED_BONUS = 15.0

    private val PART = Regex("[a-z0-9-]{1,40}")

    /** The candidate key: the source id when it fits `[a-z0-9-]`, else the first 16 hex of its SHA-256 (design §3, F1). */
    fun key(source: String, sourceId: String): String {
        val s = source.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
        require(s.isNotEmpty() && sourceId.isNotEmpty()) { "empty discovery source or id" }
        val part = if (PART.matches(sourceId)) sourceId
        else MessageDigest.getInstance("SHA-256").digest(sourceId.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
        return "disc:$s:$part"
    }

    /** Categories shown: every type the moments use; e-books only while the Kobo moment is on (D103, AC4). */
    fun categories(koboOn: Boolean): List<MediaType> =
        listOf(MediaType.GAME, MediaType.MANGA, MediaType.ANIME, MediaType.SERIES, MediaType.AUDIOBOOK) + if (koboOn) listOf(MediaType.EBOOK) else emptyList()

    /** "Too long" limit per category (episodes, chapters, pages). Games have no length from the free sources. */
    fun longLimit(t: MediaType): Int? = when (t) {
        MediaType.ANIME, MediaType.SERIES -> 26
        MediaType.MANGA -> 150
        MediaType.AUDIOBOOK, MediaType.EBOOK -> 500
        MediaType.GAME -> null
    }

    /** Comparable title: letters and digits only, lower case ("Frieren: Beyond Journey's End" -> "frierenbeyondjourneysend"). */
    fun norm(title: String): String = title.lowercase().filter { it.isLetterOrDigit() }

    /**
     * Taste weights per tag, from the owner's list (read only) and their feedback.
     * [libraryTags]: the genres a source gave for one of the owner's titles (by item id). Weights: finished with 4-5
     * stars +2, finished otherwise or current/up next +1, 1-2 stars -1.5, abandoned -1. Like +1.5 per tag;
     * "Not my genre" -2 per tag. Other reasons don't touch taste.
     */
    fun taste(library: List<Item>, libraryTags: Map<Long, List<String>>, feedback: List<Feedback>): Map<String, Double> {
        val w = HashMap<String, Double>()
        fun add(tags: List<String>, v: Double) = tags.distinct().forEach { w[it] = (w[it] ?: 0.0) + v }
        library.forEach { i ->
            val tags = libraryTags[i.id] ?: return@forEach
            val v = when {
                i.status == Status.ON_HOLD && i.shelf == Shelf.ABANDONED -> -1.0
                i.rating != null && i.rating <= 2 -> -1.5
                i.status == Status.FINISHED && (i.rating ?: 0) >= 4 -> 2.0
                i.status == Status.FINISHED || i.status == Status.ACTIVE || i.status == Status.UP_NEXT -> 1.0
                else -> 0.0
            }
            if (v != 0.0) add(tags, v)
        }
        feedback.forEach { f ->
            when {
                f.verdict == Verdict.LIKE -> add(f.tags, 1.5)
                f.reason == DislikeReason.NOT_MY_GENRE -> add(f.tags, -2.0)
            }
        }
        return w
    }

    /** The source's rating pulled toward the prior by how few ratings it has (an honest score, P4-04 spirit). */
    fun honest(c: Candidate): Double {
        val r = c.rating ?: return PRIOR_RATING - 5.0  // no rating: just below an average title, never above
        val v = (c.ratingCount?.toDouble() ?: UNKNOWN_COUNT_WEIGHT).coerceAtLeast(0.0)
        return (v * r + PRIOR_COUNT * PRIOR_RATING) / (v + PRIOR_COUNT)
    }

    /**
     * The ranked list per category (deterministic: equal scores fall back to the key). Leaves out every candidate the
     * owner already has (same source + id, or the same title in the same type), every disliked one, and e-books while
     * Kobo is off. [top] is clamped to [TOP_RANGE].
     */
    fun rank(
        candidates: List<Candidate>,
        library: List<Item>,
        libraryTags: Map<Long, List<String>>,
        feedback: List<Feedback>,
        koboOn: Boolean,
        top: Int = TOP_DEFAULT,
    ): Map<MediaType, List<Ranked>> {
        val n = top.coerceIn(TOP_RANGE)
        val cats = categories(koboOn)
        val taste = taste(library, libraryTags, feedback)
        val hidden = feedback.filter { it.verdict == Verdict.DISLIKE }.map { it.key }.toSet()
        val liked = feedback.filter { it.verdict == Verdict.LIKE }.map { it.key }.toSet()
        val tooLong = feedback.filter { it.reason == DislikeReason.TOO_LONG }.groupingBy { it.category }.eachCount()
        val owned = library.flatMap { i ->
            listOfNotNull(
                i.externalId?.let { (i.source ?: "") + "|" + it },
                i.linkId?.let { (i.linkSource ?: "") + "|" + it },
            )
        }.toSet()
        val ownedTitles = library.map { it.type to norm(it.title) }.toSet()
        val seen = HashSet<String>()
        return cats.associateWith { cat ->
            candidates.asSequence()
                .filter { it.category == cat && seen.add(it.key) }
                .filter { it.key !in hidden }
                .filter { "${it.source}|${it.sourceId}" !in owned && (cat to norm(it.title)) !in ownedTitles }
                .map { c ->
                    val tasteHits = c.tags.mapNotNull { t -> taste[t]?.let { t to it } }
                    val tastePart = (tasteHits.sumOf { it.second } * TASTE_POINTS).coerceIn(-TASTE_CAP, TASTE_CAP)
                    val limit = longLimit(cat)
                    val longPart = if (limit != null && (c.length ?: 0) > limit) -TOO_LONG_PENALTY * minOf(3, tooLong[cat] ?: 0) else 0.0
                    val likedPart = if (c.key in liked) LIKED_BONUS else 0.0
                    Ranked(c, honest(c) + tastePart + longPart + likedPart, reasons(c, tasteHits, longPart < 0, c.key in liked))
                }
                .sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.candidate.key })
                .take(n)
                .toList()
        }
    }

    /** Plain one-line reasons (templated, built on the phone; no AI, D272 free part). */
    fun reasons(c: Candidate, tasteHits: List<Pair<String, Double>>, tooLong: Boolean, liked: Boolean): List<String> {
        val out = mutableListOf<String>()
        if (liked) out += "You liked this"
        val good = tasteHits.filter { it.second > 0 }.sortedByDescending { it.second }.map { label(it.first) }.take(2)
        val bad = tasteHits.filter { it.second < 0 }.sortedBy { it.second }.map { label(it.first) }.take(1)
        if (good.isNotEmpty()) out += "Matches what you enjoy: " + good.joinToString(", ")
        if (bad.isNotEmpty() && good.isEmpty()) out += "Less your thing: " + bad.joinToString(", ")
        if (tooLong) out += "Long one (you said too long before)"
        out += ratingLine(c)
        return out
    }

    fun sourceName(source: String): String = when (source) {
        "anilist" -> "AniList"
        "tvmaze" -> "TVmaze"
        "openlibrary" -> "Open Library"
        "steam" -> "Steam"
        else -> source
    }

    /** The rating as the source gave it, with its source and count (AC1); "no rating" when absent. */
    fun ratingLine(c: Candidate): String {
        val src = sourceName(c.source)
        val r = c.rating ?: return "No rating on $src"
        val count = c.ratingCount?.let { "%,d".format(java.util.Locale.ROOT, it) }
        return when (c.source) {
            "steam" -> "$r% positive on $src" + (count?.let { " ($it reviews)" } ?: "")
            "tvmaze" -> "%.1f/10 on %s".format(java.util.Locale.ROOT, r / 10.0, src) + (count?.let { " ($it ratings)" } ?: " (count not given)")
            "openlibrary" -> "%.1f/5 on %s".format(java.util.Locale.ROOT, r / 20.0, src) + (count?.let { " ($it ratings)" } ?: " (count not given)")
            else -> "$r% on $src" + (count?.let { " ($it ratings)" } ?: " (count not given)")
        }
    }

    fun label(tag: String): String = tag.replaceFirstChar { it.uppercase() }
}
