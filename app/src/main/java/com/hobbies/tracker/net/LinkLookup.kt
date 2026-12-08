package com.hobbies.tracker.net

import com.hobbies.tracker.data.MediaType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/**
 * B19: the network for link look-ups, so the parsing is tested with recorded answers and the app uses [HttpFetch].
 * Every address it is given is built by [LinkLookup] from a fixed service address plus a validated id: never the
 * shared link itself.
 */
interface Fetch {
    fun get(url: String): String
    fun post(url: String, body: String): String
    /**
     * B20: a POST with extra request headers and its own content type (IGDB wants a Client-ID, a bearer token and a
     * plain-text query). Transports that don't support it refuse it.
     */
    fun post(url: String, body: String, headers: Map<String, String>, contentType: String): String = throw UnsupportedOperationException("headers")
}

/**
 * The real network: https only (default port, no user info), short timeouts, at most 1 MB read, and a redirect is
 * followed only to the SAME host on https with the default port and no user info (TVmaze's look-up answers with a
 * redirect to its own show page); any other redirect is refused. Used for every Quick add look-up, including the
 * search by name (B19 closeout F03).
 */
object HttpFetch : Fetch {
    private const val UA = "HobbyTracker/1.0 (personal Android app)"
    const val MAX_BYTES = 1_000_000
    const val MAX_HOPS = 2

    override fun get(url: String): String = call(url, null, 0)
    override fun post(url: String, body: String): String = call(url, body, 0)
    override fun post(url: String, body: String, headers: Map<String, String>, contentType: String): String = call(url, body, 0, headers, contentType)

    /** An address this transport may call: https, a host name, the default port, no user name or password. */
    fun allowed(u: URI): Boolean = u.scheme == "https" && !u.host.isNullOrBlank() && u.rawUserInfo == null && (u.port == -1 || u.port == 443)

    /** Where a redirect from [from] to [location] may go, or null when it is refused (other host, scheme, port, user info, too many hops). */
    fun redirectTarget(from: URI, location: String?, hops: Int): URI? {
        if (location.isNullOrBlank() || hops >= MAX_HOPS) return null
        val next = runCatching { from.resolve(location.trim()) }.getOrNull() ?: return null
        if (!allowed(next) || next.host.lowercase() != from.host.lowercase()) return null
        return next
    }

    /** Reads at most [max] bytes; a longer answer is refused (never cut and parsed half). */
    fun readCapped(input: java.io.InputStream, max: Int = MAX_BYTES): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw LookupError("answer too big")
        }
        return out.toString("UTF-8")
    }

    private fun call(url: String, body: String?, hops: Int, headers: Map<String, String> = emptyMap(), contentType: String = "application/json"): String {
        val uri = URI(url)
        require(allowed(uri)) { "https only" }
        val u = URL(url)
        require(u.protocol == "https") { "https only" }
        val c = (u.openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000; readTimeout = 10_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", contentType)
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            if (code in 300..399) {
                val next = redirectTarget(uri, c.getHeaderField("Location"), hops) ?: throw LookupError("redirect refused")
                return call(next.toString(), null, hops + 1)
            }
            if (code == 404) throw LookupError("not found", notFound = true)
            if (code !in 200..299) throw LookupError("HTTP $code")
            if (c.contentLengthLong > MAX_BYTES) throw LookupError("answer too big")
            return c.inputStream.use { readCapped(it) }
        } finally { c.disconnect() }
    }
}

class LookupError(msg: String, val notFound: Boolean = false) : Exception(msg)

/**
 * What a link look-up found. [meta]: the title's data (null = nothing found; the title can still be added by hand).
 * [title]: the best title to show. [type]: the kind of title when the source tells. [choices]: other matches from the
 * normal search (for "Not this one?"). [note]: a short honest line for the person ("Store pages share no data…").
 * [offline]: the service could not be reached.
 */
data class LinkInfo(
    val meta: MetaResult? = null,
    val title: String? = null,
    val type: MediaType? = null,
    val choices: List<MetaResult> = emptyList(),
    val note: String? = null,
    val offline: Boolean = false,
    /**
     * P4-04 (D112, DEF-22): a search by name found several possible titles (or none clearly the searched one). [meta] is
     * then null and the person must tap a match or "No info" before the title can be added.
     */
    val ambiguous: Boolean = false,
)

/**
 * B19: looks up a shared link with the services Hobbies already uses or their official open endpoints (no keys, no
 * scraping of web pages):
 *  - Steam: the Steam store's public app details (store.steampowered.com/api/appdetails).
 *  - AniList and MyAnimeList: AniList's public GraphQL API (a MyAnimeList id is looked up through AniList's idMal).
 *  - YouTube: YouTube's public oEmbed (video name only), then the normal search for that name.
 *  - IMDb: TVmaze's public look-up by IMDb id (series only).
 *  - Goodreads: has no public API since 2020: Open Library's search by Goodreads id, else the normal search by the name
 *    in the address.
 *  - Other stores (PlayStation, Nintendo, Xbox, GOG, Epic, Humble, Audible, Kobo, Google Play, Amazon): no open data,
 *    so the name in the address (or the shared text) goes into the normal search.
 * [search] is the normal title search (Metadata.search), injected for tests.
 */
class LinkLookup(
    private val fetch: Fetch = HttpFetch,
    private val search: suspend (String, MediaType) -> List<MetaResult>,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Never throws (except cancellation) and never blocks the caller's thread: the network runs on the IO threads. */
    suspend fun lookup(link: SharedLink, hint: String?, type: MediaType?): LinkInfo = withContext(Dispatchers.IO) { lookupNow(link, hint, type) }

    private suspend fun lookupNow(link: SharedLink, hint: String?, type: MediaType?): LinkInfo = try {
        when (link.kind) {
            LinkKind.STEAM -> steam(link.id!!)
            LinkKind.ANILIST_ANIME -> aniList("id", link.id!!, "ANIME")
            LinkKind.ANILIST_MANGA -> aniList("id", link.id!!, "MANGA")
            LinkKind.MAL_ANIME -> aniList("idMal", link.id!!, "ANIME")
            LinkKind.MAL_MANGA -> aniList("idMal", link.id!!, "MANGA")
            LinkKind.IMDB -> imdb(link.id!!, hint)
            LinkKind.YOUTUBE -> youtube(link.id!!, type)
            LinkKind.GOODREADS -> goodreads(link, hint, type ?: MediaType.EBOOK)
            LinkKind.STORE -> byName(link.slugTitle ?: hint, type ?: link.type, "${link.sourceLabel} pages share no data, so Hobbies searched for the name.")
            LinkKind.UNSUPPORTED -> LinkInfo(title = hint)
        }
    } catch (e: LookupError) {
        if (e.notFound && link.kind == LinkKind.IMDB) LinkInfo(title = link.slugTitle ?: hint, note = IMDB_MOVIE)
        else if (e.notFound) LinkInfo(title = link.slugTitle ?: hint, note = "${link.sourceLabel} doesn't know this page. You can still add it.")
        else LinkInfo(title = link.slugTitle ?: hint, offline = true, note = "Couldn't reach ${link.sourceLabel}. You can still add it by hand.")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // No connection, a timeout or an answer we can't read: never blocks adding by hand.
        LinkInfo(title = link.slugTitle ?: hint, offline = e is java.io.IOException, note = "Couldn't get the info right now. You can still add it by hand.")
    }

    /**
     * A search by name only (store links, YouTube, Goodreads without id, the "Find info" button).
     * P4-04 (D112, DEF-22): the top match is used only when it is clearly the searched title
     * ([com.hobbies.tracker.data.QuickAddRules.clearMatch]); otherwise the matches are offered and nothing is chosen.
     */
    suspend fun byName(name: String?, type: MediaType?, note: String? = null): LinkInfo {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return LinkInfo(note = NO_NAME)
        if (type == null) return LinkInfo(title = n, note = note)
        val found = search(n, type)
        if (found.isEmpty()) return LinkInfo(title = n, type = type, note = note)
        val clear = com.hobbies.tracker.data.QuickAddRules.clearMatch(n, found)
        if (clear == null) return LinkInfo(title = n, type = type, choices = found.take(5), ambiguous = true, note = WHICH_ONE)
        return LinkInfo(meta = clear, title = clear.title, type = type, choices = (listOf(clear) + found.filter { it != clear }).take(5), note = note)
    }

    companion object {
        /** P4-04 (D112): shown when a name look-up found several possible titles. */
        const val WHICH_ONE = "Which one is it? Tap the right match under Info from, or No info to add it with just this name."
        /** P4-04 (D112): a link that carries no name (a store page without one). */
        const val NO_NAME = "This page shares no name. Type the title."
        /** P4-04 (D112): IMDb links are looked up for series only (TVmaze); movies aren't in the free databases. */
        const val IMDB_MOVIE = "IMDb movies aren't in the free databases Hobbies uses. Type the title."
    }

    // ---------------- Sources ----------------

    private fun steam(id: String): LinkInfo {
        val o = parse(fetch.get("https://store.steampowered.com/api/appdetails?appids=${id.toLong()}&l=english")).obj
        return parseSteam(id, o) ?: throw LookupError("not found", notFound = true)
    }

    private fun aniList(field: String, id: String, kind: String): LinkInfo {
        val query = """
            query (${'$'}id: Int) { Media($field: ${'$'}id, type: $kind) {
              id title { romaji english } coverImage { extraLarge large } bannerImage
              description(asHtml: false) episodes chapters duration startDate { year } format
              staff(perPage: 1) { nodes { name { full } } }
            } }
        """.trimIndent()
        val body = buildJsonObject { put("query", query); put("variables", buildJsonObject { put("id", id.toInt()) }) }.toString()
        // AniList answers 404 when no title has this id (HttpFetch turns it into "not found").
        val text = fetch.post("https://graphql.anilist.co", body)
        return parseAniList(parse(text), kind) ?: throw LookupError("not found", notFound = true)
    }

    private fun imdb(id: String, hint: String?): LinkInfo {
        val s = parse(fetch.get("https://api.tvmaze.com/lookup/shows?imdb=$id")).obj ?: throw LookupError("not found", notFound = true)
        return parseTvMaze(s) ?: LinkInfo(title = hint)
    }

    private suspend fun youtube(id: String, type: MediaType?): LinkInfo {
        val watch = "https://www.youtube.com/watch?v=$id"
        val o = parse(fetch.get("https://www.youtube.com/oembed?format=json&url=${enc(watch)}")).obj ?: throw LookupError("not found", notFound = true)
        val video = o.str("title") ?: throw LookupError("not found", notFound = true)
        val name = ShareLinks.cleanVideoTitle(video)
        val t = type ?: ShareLinks.guessVideoType(video)
        val found = byName(name, t, "YouTube only shares the video's name, so Hobbies searched for \"$name\".")
        return found.copy(title = found.meta?.title ?: name, type = t)
    }

    private suspend fun goodreads(link: SharedLink, hint: String?, type: MediaType): LinkInfo {
        // Open Library keeps Goodreads ids for many books.
        val byId = runCatching {
            val o = parse(fetch.get("https://openlibrary.org/search.json?q=${enc("id_goodreads:${link.id}")}&limit=1&fields=key,title,author_name,cover_i,first_publish_year")).obj
            o?.get("docs")?.arr?.firstOrNull()?.obj?.let(::parseOpenLibraryDoc)
        }.getOrNull()
        val name = byId?.title ?: link.slugTitle ?: hint
        val found = byName(name, type, if (byId == null) "Goodreads has no public data service, so Hobbies searched for the name." else null)
        return if (byId != null) found.copy(meta = byId, title = byId.title, ambiguous = false, note = null, choices = listOf(byId) + found.choices.filter { it.title != byId.title }) else found
    }

    // ---------------- Parsing (also used by the tests with recorded answers) ----------------

    internal fun parseSteam(id: String, root: JsonObject?): LinkInfo? {
        val entry = root?.get(id)?.obj ?: return null
        if (entry["success"]?.prim?.booleanOrNull != true) return null
        val d = entry["data"]?.obj ?: return null
        val name = d.str("name") ?: return null
        val year = d["release_date"]?.obj?.str("date")?.let { Regex("""(19|20)\d{2}""").find(it)?.value }
        val dev = d["developers"]?.arr?.firstOrNull()?.prim?.takeIf { it.isString }?.content
        val meta = MetaResult(
            title = name, source = "steam", externalId = id,
            coverUrl = "https://cdn.cloudflare.steamstatic.com/steam/apps/$id/library_600x900_2x.jpg",
            bannerUrl = d.str("header_image")?.takeIf { it.startsWith("https://") },
            description = d.str("short_description")?.let(::clean), creator = dev, year = year,
            subtitle = listOfNotNull(year, dev, "Steam").joinToString(" · "),
        )
        return LinkInfo(meta = meta, title = name, type = MediaType.GAME, choices = listOf(meta))
    }

    internal fun parseAniList(root: JsonElement, kind: String): LinkInfo? {
        val o = root.obj?.get("data")?.obj?.get("Media")?.obj ?: return null
        val t = o["title"]?.obj
        val title = t?.str("english") ?: t?.str("romaji") ?: return null
        val eps = o.int("episodes")
        val year = o["startDate"]?.obj?.int("year")?.toString()
        val meta = MetaResult(
            title = title, source = "anilist", externalId = o.int("id")?.toString(),
            coverUrl = o["coverImage"]?.obj?.let { it.str("extraLarge") ?: it.str("large") },
            bannerUrl = o.str("bannerImage"),
            description = o.str("description")?.let(::clean),
            creator = o["staff"]?.obj?.get("nodes")?.arr?.firstOrNull()?.obj?.get("name")?.obj?.str("full"),
            year = year, totalChapters = o.int("chapters"), seasonEpisodes = eps?.let { listOf(it) }, episodeMinutes = o.int("duration"),
            subtitle = listOfNotNull(year, o.str("format")?.replace('_', ' ')?.lowercase()?.replaceFirstChar { it.uppercase() },
                eps?.let { "$it eps" }, o.int("chapters")?.let { "$it ch" }).joinToString(" · "),
        )
        return LinkInfo(meta = meta, title = title, type = if (kind == "ANIME") MediaType.ANIME else MediaType.MANGA, choices = listOf(meta))
    }

    internal fun parseTvMaze(s: JsonObject): LinkInfo? {
        val name = s.str("name") ?: return null
        val img = s["image"]?.obj
        val year = s.str("premiered")?.take(4)
        val meta = MetaResult(
            title = name, source = "tvmaze", externalId = s.int("id")?.toString(),
            coverUrl = img?.str("original") ?: img?.str("medium"),
            description = s.str("summary")?.let(::clean), year = year,
            episodeMinutes = s.int("averageRuntime") ?: s.int("runtime"),
            subtitle = listOfNotNull(year, s["network"]?.obj?.str("name") ?: s["webChannel"]?.obj?.str("name")).joinToString(" · "),
        )
        return LinkInfo(meta = meta, title = name, type = MediaType.SERIES, choices = listOf(meta))
    }

    internal fun parseOpenLibraryDoc(d: JsonObject): MetaResult? {
        val title = d.str("title") ?: return null
        val cover = d.int("cover_i")
        val author = d["author_name"]?.arr?.firstOrNull()?.prim?.takeIf { it.isString }?.content
        val year = d.int("first_publish_year")?.toString()
        return MetaResult(
            title = title, source = "openlibrary", externalId = d.str("key"),
            coverUrl = cover?.let { "https://covers.openlibrary.org/b/id/$it-L.jpg" }, creator = author, year = year,
            subtitle = listOfNotNull(author, year).joinToString(" · "),
        )
    }

    // ---------------- Helpers ----------------

    private fun parse(text: String): JsonElement = try { json.parseToJsonElement(text) } catch (e: Exception) { throw LookupError("unreadable answer") }
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun clean(s: String) = s.replace(Regex("<[^>]+>"), "").replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#039;", "'").replace(Regex("\\n{3,}"), "\n\n").trim()
    private val JsonElement.obj: JsonObject? get() = this as? JsonObject
    private val JsonElement.arr: JsonArray? get() = this as? JsonArray
    private val JsonElement.prim: JsonPrimitive? get() = this as? JsonPrimitive
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content?.takeIf { it.isNotBlank() }
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull
}
