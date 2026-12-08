package com.hobbies.tracker.net

import com.hobbies.tracker.data.Confidence
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.MediaType
import kotlinx.coroutines.Dispatchers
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
import java.net.URLEncoder
import java.text.Normalizer
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * B20 (D63): one length found for a title, shown first and saved only when you tap it (the B19 confirm-first rule).
 * [estimate] goes into [Item.length], together with the episode / chapter counts the source also knows
 * ([LengthEstimate.episodes], [LengthEstimate.chapters], …).
 */
data class LengthFound(
    val title: String,
    val year: String?,
    val estimate: LengthEstimate,
    /** "IGDB · main story 22 h · everything 48 h (214 players)" */
    val detail: String,
) {
    /**
     * The title with this length. B20 closeout F01: ONLY the length changes. Your chapters, episodes per season and
     * minutes per episode are never filled in from a look-up, because XP, boss tiers and loot are worked out from them
     * (B03a: no retroactive change of earned XP); the look-up's counts stay inside the length.
     */
    fun applyTo(i: Item): Item = i.copy(length = estimate)
}

/**
 * B20: where lengths come from. Only official, documented APIs (no scraping): IGDB "time to beat" (with your own free
 * Twitch developer key) and the RAWG average playtime (with your RAWG key) for games; AniList for anime and manga;
 * TVmaze for series (episodes that have aired, per season); Open Library / Google Books page counts for books.
 * HowLongToBeat has no official API, so it is not used. Every answer is parsed defensively: anything odd is skipped.
 */
class Lengths(private val net: Fetch, private val now: () -> Long = System::currentTimeMillis, private val today: () -> LocalDate = LocalDate::now) {
    private val json = Json { ignoreUnknownKeys = true }

    data class Keys(val rawg: String = "", val igdbId: String = "", val igdbSecret: String = "") {
        val hasIgdb get() = igdbId.isNotBlank() && igdbSecret.isNotBlank()
    }

    companion object {
        /** The fixed Twitch token address: no key or secret is ever added to it (P4-04, D114). */
        const val TOKEN_URL = "https://id.twitch.tv/oauth2/token"
        /** The form body of the token request (client credentials). */
        fun tokenBody(k: Keys): String =
            "client_id=${URLEncoder.encode(k.igdbId, "UTF-8")}&client_secret=${URLEncoder.encode(k.igdbSecret, "UTF-8")}&grant_type=client_credentials"
    }

    /** Up to 3 candidates, best first. Never throws: a failing service gives fewer (or no) candidates. */
    suspend fun find(title: String, type: MediaType, keys: Keys): List<LengthFound> = withContext(Dispatchers.IO) {
        val q = title.trim().take(120)
        if (q.isBlank()) return@withContext emptyList()
        val found = when (type) {
            MediaType.GAME -> (if (keys.hasIgdb) safe { igdb(q, keys) } else emptyList()) + (if (keys.rawg.isNotBlank()) safe { rawg(q, keys.rawg) } else emptyList())
            MediaType.ANIME -> safe { aniList(q, "ANIME") }
            MediaType.MANGA -> safe { aniList(q, "MANGA") }
            MediaType.SERIES -> safe { tvMaze(q) }
            MediaType.EBOOK, MediaType.AUDIOBOOK -> safe { pages(q, type) }
        }
        rank(q, found).take(3)
    }

    // ------------------------------------------------------------------ games

    private var token: String? = null
    private var tokenUntil = 0L

    private fun igdbToken(k: Keys): String {
        token?.takeIf { now() < tokenUntil }?.let { return it }
        // P4-04 (D114, DEF-24): the id and secret travel in the request body, never in the address (addresses can end up
        // in logs); see [tokenBody].
        val o = parse(net.post(TOKEN_URL, tokenBody(k), emptyMap(), "application/x-www-form-urlencoded")).obj ?: error("no token")
        val t = o.str("access_token") ?: error("no token")
        token = t; tokenUntil = now() + ((o.long("expires_in") ?: 3600) - 60) * 1000
        return t
    }

    /**
     * P4-04 (D114): "Check key" in Connected apps: one token request with the pasted key. Never throws and never returns or
     * logs the key: only whether Twitch accepted it.
     */
    suspend fun checkIgdb(k: Keys): KeyCheck = withContext(Dispatchers.IO) {
        if (!k.hasIgdb) return@withContext KeyCheck.MISSING
        token = null; tokenUntil = 0L
        try { igdbToken(k); KeyCheck.WORKS }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: java.io.IOException) { KeyCheck.OFFLINE }
        // Review round 1: only a clear "no" from Twitch (400/401/403, or an answer without a token) means a bad key;
        // a server error, a refused redirect or an oversized answer is "couldn't check", so nobody deletes a good key.
        catch (e: LookupError) { if (e.message in setOf("HTTP 400", "HTTP 401", "HTTP 403")) KeyCheck.REFUSED else KeyCheck.OFFLINE }
        catch (e: IllegalStateException) { KeyCheck.REFUSED }
        catch (e: Exception) { KeyCheck.OFFLINE }
    }

    enum class KeyCheck(val text: String) {
        WORKS("Works ✓ Game lengths will come from IGDB."),
        REFUSED("Twitch didn't accept this key. Check the Client ID and Secret."),
        OFFLINE("Couldn't check with Twitch right now. Try again later."),
        MISSING("Fill in both the Client ID and the Client Secret first."),
    }

    internal fun igdb(q: String, k: Keys): List<LengthFound> {
        val h = mapOf("Client-ID" to k.igdbId, "Authorization" to "Bearer ${igdbToken(k)}")
        val games = parse(net.post("https://api.igdb.com/v4/games", "search \"${q.replace("\"", "")}\"; fields id,name,first_release_date; limit 5;", h, "text/plain")) as? JsonArray ?: return emptyList()
        val byId = games.mapNotNull { it.obj }.mapNotNull { g -> g.long("id")?.let { it to g } }.toMap()
        if (byId.isEmpty()) return emptyList()
        val ttb = parse(net.post("https://api.igdb.com/v4/game_time_to_beats", "fields game_id,hastily,normally,completely,count; where game_id = (${byId.keys.joinToString(",")}); limit 10;", h, "text/plain")) as? JsonArray ?: return emptyList()
        return ttb.mapNotNull { it.obj }.mapNotNull { t -> igdbOne(t, byId[t.long("game_id")] ?: return@mapNotNull null) }
    }

    /** One IGDB time to beat: seconds for "hastily" (main story), "normally" and "completely" → minutes, as a range. */
    internal fun igdbOne(t: JsonObject, g: JsonObject): LengthFound? {
        val name = g.str("name") ?: return null
        fun min(k: String) = t.long(k)?.takeIf { it > 0 }?.let { (it / 60.0).roundToInt() }
        val fast = min("hastily"); val mid = min("normally"); val all = min("completely")
        val best = mid ?: fast ?: all ?: return null
        val lo = listOfNotNull(fast, mid, all).min(); val hi = listOfNotNull(fast, mid, all).max()
        val players = t.int("count") ?: 0
        val conf = if (players >= 10 && mid != null) Confidence.HIGH else Confidence.MEDIUM
        val year = g.long("first_release_date")?.let { java.time.Instant.ofEpochSecond(it).atZone(java.time.ZoneOffset.UTC).year.toString() }
        val parts = listOfNotNull(fast?.let { "main story ${h(it)}" }, mid?.let { "normally ${h(it)}" }, all?.let { "everything ${h(it)}" })
        return LengthFound(name, year, LengthEstimate(best, lo, hi, "igdb", conf.name, now(), note = "time to beat, $players players"),
            "IGDB · " + parts.joinToString(" · ") + if (players > 0) " ($players players)" else "")
    }

    internal fun rawg(q: String, key: String): List<LengthFound> {
        val o = parse(net.get("https://api.rawg.io/api/games?key=${enc(key)}&search=${enc(q)}&page_size=5")).obj ?: return emptyList()
        return (o["results"] as? JsonArray)?.mapNotNull { it.obj }?.mapNotNull { g ->
            val name = g.str("name") ?: return@mapNotNull null
            // RAWG's playtime is the AVERAGE hours of its players (often below the main story): a rough value, no range.
            val hours = g.int("playtime")?.takeIf { it > 0 } ?: return@mapNotNull null
            LengthFound(name, g.str("released")?.take(4), LengthEstimate(hours * 60, null, null, "rawg", Confidence.LOW.name, now(), note = "average of RAWG players"),
                "RAWG · average playtime about $hours h (rough)")
        } ?: emptyList()
    }

    // ------------------------------------------------------------------ anime, manga, series

    internal fun aniList(q: String, kind: String): List<LengthFound> {
        val query = """
            query (${'$'}s: String) { Page(perPage: 5) { media(search: ${'$'}s, type: $kind, sort: SEARCH_MATCH) {
              title { romaji english } episodes chapters duration status startDate { year } nextAiringEpisode { episode }
            } } }
        """.trimIndent()
        val body = buildJsonObject { put("query", query); put("variables", buildJsonObject { put("s", q) }) }.toString()
        val media = parse(net.post("https://graphql.anilist.co", body)).obj?.get("data")?.obj?.get("Page")?.obj?.get("media") as? JsonArray ?: return emptyList()
        return media.mapNotNull { it.obj }.mapNotNull { aniOne(it, kind) }
    }

    internal fun aniOne(o: JsonObject, kind: String): LengthFound? {
        val t = o["title"]?.obj
        val name = t?.str("english") ?: t?.str("romaji") ?: return null
        val releasing = o.str("status") == "RELEASING"
        val year = o["startDate"]?.obj?.int("year")?.toString()
        return if (kind == "ANIME") {
            val per = o.int("duration")?.takeIf { it in 1..600 }
            // B20 closeout F03: planned episodes (AniList "episodes") and the ones that have AIRED (the next one to air
            // minus 1 while it is airing) are kept apart: catch-up is about what is out, the length about the whole show.
            val planned = o.int("episodes")?.takeIf { it > 0 }
            val aired = if (releasing) o["nextAiringEpisode"]?.obj?.int("episode")?.minus(1)?.takeIf { it > 0 } else planned
            if (aired == null && planned == null && !releasing) return null
            val eps = planned ?: aired
            val minutes = if (eps != null && per != null) eps * per else 0
            LengthFound(name, year, LengthEstimate(minutes, null, null, "anilist", (if (per != null) Confidence.HIGH else Confidence.MEDIUM).name, now(), ongoing = releasing,
                episodes = aired?.let { listOf(it) }, planned = planned, episodeMinutes = per),
                "AniList · " + listOfNotNull(
                    if (releasing) aired?.let { "$it episodes out" } else planned?.let { "$it episodes" },
                    if (releasing) planned?.let { "$it planned" } else null,
                    per?.let { "$it min each" }, if (releasing) "still airing" else null).joinToString(" · "))
        } else {
            val ch = o.int("chapters")?.takeIf { it > 0 }
            if (ch == null && !releasing) return null
            // Manga: the chapter count (the reading time comes from it in Durations); 0 minutes here, the count is the length.
            LengthFound(name, year, LengthEstimate(0, null, null, "anilist", Confidence.LOW.name, now(), ongoing = releasing, chapters = ch),
                "AniList · " + listOfNotNull(ch?.let { "$it chapters" }, if (releasing) "still running" else null).joinToString(" · "))
        }
    }

    internal fun tvMaze(q: String): List<LengthFound> {
        val arr = parse(net.get("https://api.tvmaze.com/search/shows?q=${enc(q)}")) as? JsonArray ?: return emptyList()
        return arr.mapNotNull { it.obj?.get("show")?.obj }.take(3).mapNotNull { s ->
            val id = s.int("id") ?: return@mapNotNull null
            val eps = runCatching { parse(net.get("https://api.tvmaze.com/shows/$id/episodes")) as? JsonArray }.getOrNull() ?: return@mapNotNull null
            tvOne(s, eps)
        }
    }

    /** Episodes that have aired by today, per season (specials left out). */
    internal fun tvOne(s: JsonObject, episodes: JsonArray): LengthFound? {
        val name = s.str("name") ?: return null
        val day = today()
        val aired = episodes.mapNotNull { it.obj }.filter { e ->
            val d = e.str("airdate")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            d != null && !d.isAfter(day) && e.str("type").let { it == null || it == "regular" }
        }
        val bySeason = aired.mapNotNull { it.int("season") }.groupingBy { it }.eachCount()
        if (bySeason.isEmpty()) return null
        val last = bySeason.keys.max()
        val counts = (1..last).map { bySeason[it] ?: 0 }
        if (counts.any { it == 0 }) return null // a gap would shift the seasons: not trusted
        val per = (s.int("averageRuntime") ?: s.int("runtime"))?.takeIf { it in 1..600 }
        val running = s.str("status") == "Running"
        val total = counts.sum()
        return LengthFound(name, s.str("premiered")?.take(4),
            LengthEstimate(if (per != null) total * per else 0, null, null, "tvmaze", (if (per != null) Confidence.HIGH else Confidence.MEDIUM).name, now(), ongoing = running,
                episodes = counts, episodeMinutes = per),
            "TVmaze · ${counts.size} season${if (counts.size == 1) "" else "s"}, $total episodes aired" + (per?.let { " · $it min each" } ?: "") + if (running) " · still running" else "")
    }

    // ------------------------------------------------------------------ books

    internal fun pages(q: String, type: MediaType): List<LengthFound> {
        val ol = safe {
            val o = parse(net.get("https://openlibrary.org/search.json?q=${enc(q)}&limit=5&fields=title,first_publish_year,number_of_pages_median")).obj
            (o?.get("docs") as? JsonArray)?.mapNotNull { it.obj }?.mapNotNull { d -> pageOne(d.str("title"), d.int("first_publish_year")?.toString(), d.int("number_of_pages_median"), type, "Open Library") } ?: emptyList()
        }
        val gb = safe {
            val o = parse(net.get("https://www.googleapis.com/books/v1/volumes?q=${enc(q)}&maxResults=5&printType=books")).obj
            (o?.get("items") as? JsonArray)?.mapNotNull { it.obj?.get("volumeInfo")?.obj }?.mapNotNull { v -> pageOne(v.str("title"), v.str("publishedDate")?.take(4), v.int("pageCount"), type, "Google Books") } ?: emptyList()
        }
        return ol + gb
    }

    /**
     * A page count as a time range. Reading (e-book): 1 to 2 minutes a page, about 1.5. Listening (audiobook): 1.5 to
     * 2.4 minutes a page, about 1.9 (narration is about 150–160 words a minute, a page about 250–300 words). Always LOW
     * confidence; your own pace replaces it as soon as you have one.
     */
    internal fun pageOne(title: String?, year: String?, pages: Int?, type: MediaType, from: String): LengthFound? {
        val name = title ?: return null
        val p = pages?.takeIf { it in 20..5000 } ?: return null
        val (lo, mid, hi) = if (type == MediaType.AUDIOBOOK) Triple(1.5, 1.9, 2.4) else Triple(1.0, 1.5, 2.0)
        return LengthFound(name, year, LengthEstimate((p * mid).roundToInt(), (p * lo).roundToInt(), (p * hi).roundToInt(), "pages", Confidence.LOW.name, now(), note = "$p pages, $from"),
            "$from · $p pages · " + (if (type == MediaType.AUDIOBOOK) "listening" else "reading") + " about ${h((p * lo).roundToInt())}–${h((p * hi).roundToInt())} (rough)")
    }

    // ------------------------------------------------------------------ helpers

    /** Exact title matches first (accents and case ignored), then the source's own order. */
    internal fun rank(q: String, l: List<LengthFound>): List<LengthFound> {
        val f = fold(q)
        return l.withIndex().sortedWith(compareBy({ fold(it.value.title) != f }, { !fold(it.value.title).startsWith(f) }, { it.index })).map { it.value }
    }

    private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun h(m: Int): String = if (m < 60) "$m min" else if (m < 600) "${(m / 30.0).roundToInt() / 2.0} h".replace(".0 h", " h") else "${(m / 60.0).roundToInt()} h"

    private inline fun safe(block: () -> List<LengthFound>): List<LengthFound> = runCatching(block).getOrDefault(emptyList())
    private fun parse(s: String): JsonElement = json.parseToJsonElement(s)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private val JsonElement.obj: JsonObject? get() = this as? JsonObject
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content?.takeIf { it.isNotBlank() }
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.intOrNull ?: it.doubleOrNull?.roundToInt() }
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
}
