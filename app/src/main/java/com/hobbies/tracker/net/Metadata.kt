package com.hobbies.tracker.net

import com.hobbies.tracker.data.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class MetaResult(
    val title: String,
    val source: String,
    val externalId: String? = null,
    val coverUrl: String? = null,
    val bannerUrl: String? = null,
    val description: String? = null,
    val creator: String? = null,
    val year: String? = null,
    val totalChapters: Int? = null,
    val seasonEpisodes: List<Int>? = null,
    val episodeMinutes: Int? = null,
    val subtitle: String? = null,
)

/**
 * Free databases that need no account or key:
 *  AniList (anime, manga), TVmaze (series), Open Library + Google Books (audiobooks),
 *  Steam store + Wikipedia (games). RAWG is used too when a key is set in Settings.
 */
object Metadata {
    private val json = Json { ignoreUnknownKeys = true }
    private const val UA = "HobbyTracker/1.0 (personal Android app)"

    /**
     * [net]: the transport. The normal Add search keeps the original one ([LegacyFetch]); Quick add (B19) passes
     * [HttpFetch] (https only, 1 MB cap, redirects only to the same host, port and no user info).
     */
    suspend fun search(query: String, type: MediaType, rawgKey: String = "", net: Fetch = LegacyFetch): List<MetaResult> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        when (type) {
            MediaType.ANIME -> safe { aniList(net, query, "ANIME") }
            MediaType.MANGA -> safe { aniList(net, query, "MANGA") }
            MediaType.SERIES -> safe { tvMaze(net, query) }
            MediaType.AUDIOBOOK, MediaType.EBOOK -> coroutineScope {
                val a = async { safe { openLibrary(net, query) } }
                val b = async { safe { googleBooks(net, query) } }
                interleave(a.await(), b.await())
            }
            MediaType.GAME -> coroutineScope {
                val jobs = listOf(
                    async { if (rawgKey.isNotBlank()) safe { rawg(net, query, rawgKey) } else emptyList() },
                    async { safe { steam(net, query) } },
                    async { safe { wikipediaGames(net, query) } },
                )
                val (r, s, w) = jobs.awaitAll()
                r + interleave(s, w)
            }
        }
    }

    /** Extra lookups done once a result is picked (e.g. episodes per season). */
    suspend fun details(m: MetaResult): MetaResult = withContext(Dispatchers.IO) {
        when (m.source) {
            "tvmaze" -> m.externalId?.let { id ->
                runCatching {
                    val arr = get(LegacyFetch, "https://api.tvmaze.com/shows/$id/seasons").jsonArray
                    val counts = arr.mapNotNull { s -> s.obj?.int("episodeOrder") ?: s.obj?.let { 0 } }
                    m.copy(seasonEpisodes = counts.takeIf { it.isNotEmpty() })
                }.getOrNull()
            } ?: m
            else -> m
        }
    }

    // ---------------- Sources ----------------

    private fun aniList(net: Fetch, q: String, kind: String): List<MetaResult> {
        val query = """
            query (${'$'}s: String) { Page(perPage: 10) { media(search: ${'$'}s, type: $kind, sort: SEARCH_MATCH) {
              id title { romaji english } coverImage { extraLarge large } bannerImage
              description(asHtml: false) episodes chapters duration startDate { year } format
              staff(perPage: 1) { nodes { name { full } } }
            } } }
        """.trimIndent()
        val body = buildJsonObject {
            put("query", query)
            put("variables", buildJsonObject { put("s", q) })
        }.toString()
        val res = post(net, "https://graphql.anilist.co", body)
        val media = res.obj?.get("data")?.obj?.get("Page")?.obj?.get("media")?.jsonArray ?: return emptyList()
        return media.mapNotNull { e ->
            val o = e.obj ?: return@mapNotNull null
            val t = o["title"]?.obj
            val title = t?.str("english") ?: t?.str("romaji") ?: return@mapNotNull null
            val eps = o.int("episodes")
            MetaResult(
                title = title,
                source = "anilist",
                externalId = o.int("id")?.toString(),
                coverUrl = o["coverImage"]?.obj?.let { it.str("extraLarge") ?: it.str("large") },
                bannerUrl = o.str("bannerImage"),
                description = o.str("description")?.let(::clean),
                creator = o["staff"]?.obj?.get("nodes")?.jsonArray?.firstOrNull()?.obj?.get("name")?.obj?.str("full"),
                year = o["startDate"]?.obj?.int("year")?.toString(),
                totalChapters = o.int("chapters"),
                seasonEpisodes = eps?.let { listOf(it) },
                episodeMinutes = o.int("duration"),
                subtitle = listOfNotNull(
                    o["startDate"]?.obj?.int("year")?.toString(),
                    o.str("format")?.replace('_', ' ')?.lowercase()?.replaceFirstChar { it.uppercase() },
                    eps?.let { "$it eps" }, o.int("chapters")?.let { "$it ch" },
                ).joinToString(" · "),
            )
        }
    }

    private fun tvMaze(net: Fetch, q: String): List<MetaResult> {
        val arr = get(net, "https://api.tvmaze.com/search/shows?q=${enc(q)}").jsonArray
        return arr.mapNotNull { e ->
            val s = e.obj?.get("show")?.obj ?: return@mapNotNull null
            val img = s["image"]?.obj
            val year = s.str("premiered")?.take(4)
            MetaResult(
                title = s.str("name") ?: return@mapNotNull null,
                source = "tvmaze",
                externalId = s.int("id")?.toString(),
                coverUrl = img?.str("original") ?: img?.str("medium"),
                description = s.str("summary")?.let(::clean),
                year = year,
                episodeMinutes = s.int("averageRuntime") ?: s.int("runtime"),
                subtitle = listOfNotNull(year, s["network"]?.obj?.str("name") ?: s["webChannel"]?.obj?.str("name"), s.str("status")).joinToString(" · "),
            )
        }
    }

    private fun openLibrary(net: Fetch, q: String): List<MetaResult> {
        val o = get(net, "https://openlibrary.org/search.json?q=${enc(q)}&limit=8&fields=key,title,author_name,cover_i,first_publish_year").obj
        return o?.get("docs")?.jsonArray?.mapNotNull { e ->
            val d = e.obj ?: return@mapNotNull null
            val cover = d.int("cover_i")
            val author = d["author_name"]?.jsonArray?.firstOrNull()?.str
            MetaResult(
                title = d.str("title") ?: return@mapNotNull null,
                source = "openlibrary",
                externalId = d.str("key"),
                coverUrl = cover?.let { "https://covers.openlibrary.org/b/id/$it-L.jpg" },
                creator = author,
                year = d.int("first_publish_year")?.toString(),
                subtitle = listOfNotNull(author, d.int("first_publish_year")?.toString()).joinToString(" · "),
            )
        }?.filter { it.coverUrl != null } ?: emptyList()
    }

    private fun googleBooks(net: Fetch, q: String): List<MetaResult> {
        val o = get(net, "https://www.googleapis.com/books/v1/volumes?q=${enc(q)}&maxResults=8&printType=books").obj
        return o?.get("items")?.jsonArray?.mapNotNull { e ->
            val v = e.obj?.get("volumeInfo")?.obj ?: return@mapNotNull null
            val links = v["imageLinks"]?.obj
            val thumb = (links?.str("thumbnail") ?: links?.str("smallThumbnail"))
                ?.replace("http://", "https://")?.replace("&edge=curl", "")?.replace("zoom=1", "zoom=2")
            val author = v["authors"]?.jsonArray?.firstOrNull()?.str
            MetaResult(
                title = v.str("title") ?: return@mapNotNull null,
                source = "googlebooks",
                externalId = e.obj?.str("id"),
                coverUrl = thumb,
                description = v.str("description")?.let(::clean),
                creator = author,
                year = v.str("publishedDate")?.take(4),
                subtitle = listOfNotNull(author, v.str("publishedDate")?.take(4)).joinToString(" · "),
            )
        } ?: emptyList()
    }

    private fun steam(net: Fetch, q: String): List<MetaResult> {
        val o = get(net, "https://store.steampowered.com/api/storesearch/?term=${enc(q)}&l=english&cc=US").obj
        return o?.get("items")?.jsonArray?.mapNotNull { e ->
            val g = e.obj ?: return@mapNotNull null
            val id = g.int("id") ?: return@mapNotNull null
            MetaResult(
                title = g.str("name") ?: return@mapNotNull null,
                source = "steam",
                externalId = id.toString(),
                coverUrl = "https://cdn.cloudflare.steamstatic.com/steam/apps/$id/library_600x900_2x.jpg",
                bannerUrl = "https://cdn.cloudflare.steamstatic.com/steam/apps/$id/header.jpg",
                subtitle = "Steam",
            )
        }?.take(6) ?: emptyList()
    }

    private fun wikipediaGames(net: Fetch, q: String): List<MetaResult> {
        val url = "https://en.wikipedia.org/w/api.php?action=query&format=json&generator=search" +
            "&gsrsearch=${enc("$q video game")}&gsrlimit=6&prop=pageimages%7Cextracts%7Cdescription" +
            "&piprop=original&pilimit=6&exintro=1&explaintext=1&exsentences=3&exlimit=6"
        val pages = get(net, url).obj?.get("query")?.obj?.get("pages")?.obj ?: return emptyList()
        return pages.values.mapNotNull { it.obj }
            .sortedBy { it.int("index") ?: 99 }
            .filter { (it.str("description") ?: "").contains("game", ignoreCase = true) }
            .map { p ->
                MetaResult(
                    title = p.str("title") ?: "",
                    source = "wikipedia",
                    externalId = p.int("pageid")?.toString(),
                    coverUrl = p["original"]?.obj?.str("source"),
                    description = p.str("extract"),
                    subtitle = p.str("description")?.replaceFirstChar { it.uppercase() },
                )
            }
    }

    private fun rawg(net: Fetch, q: String, key: String): List<MetaResult> {
        val o = get(net, "https://api.rawg.io/api/games?key=${enc(key)}&search=${enc(q)}&page_size=6").obj
        return o?.get("results")?.jsonArray?.mapNotNull { e ->
            val g = e.obj ?: return@mapNotNull null
            MetaResult(
                title = g.str("name") ?: return@mapNotNull null,
                source = "rawg",
                externalId = g.int("id")?.toString(),
                coverUrl = g.str("background_image"),
                bannerUrl = g.str("background_image"),
                year = g.str("released")?.take(4),
                subtitle = listOfNotNull(g.str("released")?.take(4), "RAWG").joinToString(" · "),
            )
        } ?: emptyList()
    }

    // ---------------- Helpers ----------------

    private fun <T> interleave(a: List<T>, b: List<T>): List<T> {
        val out = mutableListOf<T>()
        for (n in 0 until maxOf(a.size, b.size)) { a.getOrNull(n)?.let(out::add); b.getOrNull(n)?.let(out::add) }
        return out
    }

    private inline fun safe(block: () -> List<MetaResult>): List<MetaResult> = runCatching(block).getOrDefault(emptyList())

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun clean(s: String) = s.replace(Regex("<[^>]+>"), "").replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#039;", "'").replace(Regex("\\n{3,}"), "\n\n").trim()

    private fun get(net: Fetch, url: String): JsonElement = json.parseToJsonElement(net.get(url))

    private fun post(net: Fetch, url: String, body: String): JsonElement = json.parseToJsonElement(net.post(url, body))

    /** The transport the normal Add search has always used (unchanged since before B19). */
    object LegacyFetch : Fetch {
        private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/json")
        }

        override fun get(url: String): String {
            val c = open(url)
            try { return c.inputStream.bufferedReader().readText() } finally { c.disconnect() }
        }

        override fun post(url: String, body: String): String {
            val c = open(url)
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            try {
                c.outputStream.use { it.write(body.toByteArray()) }
                return c.inputStream.bufferedReader().readText()
            } finally { c.disconnect() }
        }
    }

    private val JsonElement.obj: JsonObject? get() = this as? JsonObject
    private val JsonElement.str: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content?.takeIf { it.isNotBlank() }
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull
}
