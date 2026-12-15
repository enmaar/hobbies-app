package com.hobbies.tracker.discovery

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.net.Fetch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import kotlin.math.roundToInt

/** One category's answer: its candidates, or why there are none (never fake items, AC3). */
data class SourceAnswer(val category: MediaType, val candidates: List<Candidate>, val error: String? = null)

/**
 * P7-01 proof: the free, keyless sources that return real ids AND ratings (design §3). Every call goes through the
 * app's [Fetch] (https only, 1 MB cap, same-host redirects; P4-04 D113). Parsers take the raw answer text, so unit
 * tests feed recorded answers. A failed source gives an error for its category, never an invented title or score.
 *   ANIME, MANGA : AniList trending (averageScore 0-100, count = sum of the score distribution)
 *   SERIES       : TVmaze streaming schedule of the day (rating 0-10, TVmaze gives no count)
 *   AUDIOBOOK    : Open Library trending fiction (ratings 1-5 + count); EBOOK: Open Library best-rated fiction (Kobo on only)
 *   GAME         : Steam top sellers + new releases, each with its review summary (positive %, count) and genres
 */
object DiscoverySources {
    private val json = Json { ignoreUnknownKeys = true }

    /** Why a part of a source gave less (debug evidence only, in memory, last 20; public ids and error class names). */
    val notes = java.util.concurrent.ConcurrentLinkedDeque<String>()
    private fun note(s: String) { notes.addLast(s); while (notes.size > 20) notes.pollFirst() }

    /** Genre words kept from Open Library's long subject lists (the rest are shelf noise). */
    private val BOOK_GENRES = listOf(
        "fantasy", "science fiction", "mystery", "romance", "horror", "thriller", "historical fiction", "humor",
        "adventure", "young adult", "biography", "history", "self-help", "crime", "dystopian", "magic", "comics",
    )

    suspend fun fetchAll(net: Fetch, koboOn: Boolean, today: LocalDate = LocalDate.now()): List<SourceAnswer> = withContext(Dispatchers.IO) {
        coroutineScope {
            Discovery.categories(koboOn).map { cat ->
                async {
                    runCatching { SourceAnswer(cat, fetch(net, cat, today)) }
                        .getOrElse { e -> SourceAnswer(cat, emptyList(), e.javaClass.simpleName.ifEmpty { "error" }) }
                }
            }.awaitAll()
        }
    }

    private suspend fun fetch(net: Fetch, cat: MediaType, today: LocalDate): List<Candidate> = when (cat) {
        MediaType.ANIME -> parseAniList(net.post("https://graphql.anilist.co", aniListBody("ANIME")), MediaType.ANIME)
        MediaType.MANGA -> parseAniList(net.post("https://graphql.anilist.co", aniListBody("MANGA")), MediaType.MANGA)
        // Review M3/F3: the worldwide web schedule can pass the 1 MB transport cap; one country keeps it small.
        MediaType.SERIES -> parseTvMazeSchedule(net.get("https://api.tvmaze.com/schedule/web?date=$today&country=US"))
        MediaType.AUDIOBOOK -> parseOpenLibrary(net.get(openLibraryUrl("trending")), MediaType.AUDIOBOOK)
        MediaType.EBOOK -> parseOpenLibrary(net.get(openLibraryUrl("rating")), MediaType.EBOOK)
        MediaType.GAME -> steam(net)
    }

    fun aniListBody(kind: String): String {
        val q = """
            query { Page(perPage: 30) { media(type: $kind, sort: [TRENDING_DESC], isAdult: false) {
              id title { english romaji } averageScore genres episodes chapters format startDate { year }
              coverImage { large } stats { scoreDistribution { amount } }
            } } }
        """.trimIndent()
        return buildJsonObject { put("query", q) }.toString()
    }

    fun openLibraryUrl(sort: String) =
        "https://openlibrary.org/search.json?q=subject%3Afiction&sort=$sort&limit=30&lang=en" +
            "&fields=key,title,author_name,cover_i,first_publish_year,ratings_average,ratings_count,subject,number_of_pages_median"

    fun parseAniList(text: String, cat: MediaType): List<Candidate> {
        val media = json.parseToJsonElement(text).obj?.get("data")?.obj?.get("Page")?.obj?.get("media") as? JsonArray ?: error("AniList answer without media")
        return media.mapNotNull { e ->
            val o = e.obj ?: return@mapNotNull null
            val id = o.long("id")?.toString() ?: return@mapNotNull null
            val t = o["title"]?.obj
            val title = t?.str("english") ?: t?.str("romaji") ?: return@mapNotNull null
            val count = (o["stats"]?.obj?.get("scoreDistribution") as? JsonArray)?.sumOf { it.obj?.long("amount") ?: 0L }
            val score = o.int("averageScore")
            Candidate(
                key = Discovery.key("anilist", id), category = cat, source = "anilist", sourceId = id, title = title,
                year = o["startDate"]?.obj?.int("year"), coverUrl = o["coverImage"]?.obj?.str("large"),
                rating = score, ratingCount = if (score != null) count?.toInt() else null,
                tags = o.strings("genres").map { it.lowercase() },
                length = o.int("episodes") ?: o.int("chapters"),
            )
        }
    }

    fun parseTvMazeSchedule(text: String): List<Candidate> {
        val arr = json.parseToJsonElement(text) as? JsonArray ?: error("TVmaze answer is not a list")
        return arr.mapNotNull { e ->
            val s = e.obj?.get("_embedded")?.obj?.get("show")?.obj ?: return@mapNotNull null
            val id = s.long("id")?.toString() ?: return@mapNotNull null
            val name = s.str("name") ?: return@mapNotNull null
            val avg = s["rating"]?.obj?.double("average")
            Candidate(
                key = Discovery.key("tvmaze", id), category = MediaType.SERIES, source = "tvmaze", sourceId = id, title = name,
                year = s.str("premiered")?.take(4)?.toIntOrNull(), coverUrl = s["image"]?.obj?.let { it.str("medium") ?: it.str("original") },
                rating = avg?.let { (it * 10).roundToInt() }, ratingCount = null,
                tags = s.strings("genres").map { it.lowercase() },
            )
        }.distinctBy { it.key }
    }

    fun parseOpenLibrary(text: String, cat: MediaType): List<Candidate> {
        val docs = json.parseToJsonElement(text).obj?.get("docs") as? JsonArray ?: error("Open Library answer without docs")
        return docs.mapNotNull { e ->
            val d = e.obj ?: return@mapNotNull null
            val id = d.str("key") ?: return@mapNotNull null  // "/works/OL123W": mixed case, so the key part is hashed
            val title = d.str("title") ?: return@mapNotNull null
            val avg = d.double("ratings_average")
            val subjects = d.strings("subject").map { it.lowercase() }
            Candidate(
                key = Discovery.key("openlibrary", id), category = cat, source = "openlibrary", sourceId = id,
                title = title, creator = d.strings("author_name").firstOrNull(),
                year = d.int("first_publish_year"), coverUrl = d.long("cover_i")?.let { "https://covers.openlibrary.org/b/id/$it-M.jpg" },
                rating = avg?.let { (it * 20).roundToInt() }, ratingCount = if (avg != null) d.int("ratings_count") else null,
                tags = BOOK_GENRES.filter { g -> subjects.any { it == g || it.startsWith("$g,") || it.startsWith("$g ") } },
                length = d.int("number_of_pages_median"),
            )
        }
    }

    /** One entry of Steam's front lists: id, name and the cover picture Steam itself gives. */
    data class SteamItem(val id: String, val name: String, val cover: String?)

    /** Steam's two front lists, up to [max] apps (type 0 = app; bundles and packages are left out, review L1). */
    fun parseSteamFeatured(text: String, max: Int = 16): List<SteamItem> {
        val o = json.parseToJsonElement(text).obj ?: error("Steam answer is not an object")
        if (o["top_sellers"] == null && o["new_releases"] == null) error("Steam answer without its lists")
        return listOf("top_sellers", "new_releases").flatMap { k ->
            (o[k]?.obj?.get("items") as? JsonArray).orEmpty().mapNotNull { e ->
                val g = e.obj ?: return@mapNotNull null
                if ((g.int("type") ?: 0) != 0) return@mapNotNull null
                val id = g.long("id")?.toString() ?: return@mapNotNull null
                SteamItem(id, g.str("name") ?: return@mapNotNull null, g.str("large_capsule_image") ?: g.str("header_image"))
            }
        }.distinctBy { it.id }.take(max)
    }

    /** Review summary: (positive %, total reviews), or null when Steam gives no reviews. */
    fun parseSteamReviews(text: String): Pair<Int, Int>? {
        val q = json.parseToJsonElement(text).obj?.get("query_summary")?.obj ?: return null
        val total = q.int("total_reviews") ?: return null
        val pos = q.int("total_positive") ?: return null
        if (total <= 0) return null
        return ((pos * 100.0) / total).roundToInt() to total
    }

    /** What appdetails says about one app. [adult]: 18+ or sexual content / nudity (never shown in Discover). */
    data class SteamDetails(val type: String?, val genres: List<String>, val year: Int?, val adult: Boolean)

    /** Genres Steam uses for mature content; such games are left out (the proof shows no adult titles). */
    private val ADULT_GENRES = setOf("sexual content", "nudity")

    /** appdetails, or null when Steam answers "success": false. */
    fun parseSteamDetails(text: String, id: String): SteamDetails? {
        val e = json.parseToJsonElement(text).obj?.get(id)?.obj ?: return null
        if ((e["success"] as? JsonPrimitive)?.content != "true") return null
        val d = e["data"]?.obj ?: return null
        val genres = (d["genres"] as? JsonArray).orEmpty().mapNotNull { it.obj?.str("description")?.lowercase() }
        val year = d["release_date"]?.obj?.str("date")?.let { Regex("(19|20)\\d\\d").find(it)?.value?.toIntOrNull() }
        val age = (d["required_age"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        val descriptors = (d["content_descriptors"]?.obj?.get("ids") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }
        val adult = age >= 18 || genres.any { it in ADULT_GENRES } || descriptors.any { it == 3 || it == 4 }
        return SteamDetails(d.str("type"), genres.filter { it !in ADULT_GENRES }, year, adult)
    }

    private suspend fun steam(net: Fetch): List<Candidate> {
        val ids = parseSteamFeatured(net.get("https://store.steampowered.com/api/featuredcategories?cc=US&l=english"))
        val gate = Semaphore(4)
        return coroutineScope {
            ids.map { (id, name, cover) ->
                async {
                    gate.withPermit {
                        // Review L1: only what Steam confirms is a game (unknown details = left out, never guessed).
                        val details = runCatching { parseSteamDetails(net.get("https://store.steampowered.com/api/appdetails?appids=$id&filters=basic,genres,release_date,content_descriptors&cc=US&l=english"), id) }
                            .onFailure { note("steam details $id: ${it.javaClass.simpleName}") }.getOrNull()
                        if (details?.type != "game" || details.adult) return@withPermit null
                        // Review L4: Steam purchases only, the number the store page shows by default.
                        val reviews = runCatching { parseSteamReviews(net.get("https://store.steampowered.com/appreviews/$id?json=1&filter=all&num_per_page=1&language=all&purchase_type=steam")) }
                            .onFailure { note("steam reviews $id: ${it.javaClass.simpleName} ${it.message?.take(60)}") }.getOrNull()
                            ?: null.also { note("steam reviews $id: no summary") }
                        Candidate(
                            key = Discovery.key("steam", id), category = MediaType.GAME, source = "steam", sourceId = id, title = name,
                            year = details.year, coverUrl = cover,
                            rating = reviews?.first, ratingCount = reviews?.second, tags = details.genres,
                        )
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    /**
     * Read-only taste input: the genres the free sources give for the owner's OWN titles that are linked to them
     * (AniList ids in one call; up to [maxPerSource] TVmaze and Steam ids). Only the source ids leave the phone, the
     * same look-ups "Refresh info" already makes (P4-04). Failures just give fewer tags: the caller keeps the earlier
     * tags of every title whose look-up failed (review M1/F1), see [DiscoveryState.merged].
     */
    suspend fun libraryTags(net: Fetch, library: List<Item>, maxPerSource: Int = 12): Map<Long, List<String>> = withContext(Dispatchers.IO) {
        val out = HashMap<Long, List<String>>()
        fun idOf(i: Item, src: String) = when { i.source == src -> i.externalId; i.linkSource == src -> i.linkId; else -> null }?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
        val ani = library.mapNotNull { i -> idOf(i, "anilist")?.let { i.id to it } }.take(50)
        if (ani.isNotEmpty()) runCatching {
            val q = "query { Page(perPage: 50) { media(id_in: [${ani.joinToString(",") { it.second }}]) { id genres } } }"
            val res = json.parseToJsonElement(net.post("https://graphql.anilist.co", buildJsonObject { put("query", q) }.toString()))
            val byId = (res.obj?.get("data")?.obj?.get("Page")?.obj?.get("media") as? JsonArray).orEmpty()
                .mapNotNull { m -> m.obj?.let { o -> o.long("id")?.toString()?.let { it to o.strings("genres").map(String::lowercase) } } }.toMap()
            ani.forEach { (itemId, id) -> byId[id]?.let { out[itemId] = it } }
        }
        library.mapNotNull { i -> idOf(i, "tvmaze")?.let { i.id to it } }.take(maxPerSource).forEach { (itemId, id) ->
            runCatching { json.parseToJsonElement(net.get("https://api.tvmaze.com/shows/$id")).obj?.strings("genres")?.map(String::lowercase) }
                .getOrNull()?.takeIf { it.isNotEmpty() }?.let { out[itemId] = it }
        }
        library.mapNotNull { i -> idOf(i, "steam")?.let { i.id to it } }.take(maxPerSource).forEach { (itemId, id) ->
            runCatching { parseSteamDetails(net.get("https://store.steampowered.com/api/appdetails?appids=$id&filters=genres&cc=US&l=english"), id)?.genres }
                .getOrNull()?.takeIf { it.isNotEmpty() }?.let { out[itemId] = it }
        }
        out
    }

    private val JsonElement.obj: JsonObject? get() = this as? JsonObject
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content?.takeIf { it.isNotBlank() }
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull
    private fun JsonObject.double(k: String): Double? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull
    private fun JsonObject.strings(k: String): List<String> =
        (this[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.takeIf { s -> s.isNotBlank() } }
}
