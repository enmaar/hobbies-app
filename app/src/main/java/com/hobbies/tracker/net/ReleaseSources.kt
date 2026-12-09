package com.hobbies.tracker.net

import com.hobbies.tracker.data.Certainty
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.ReleaseInfo
import com.hobbies.tracker.data.ReleaseLink
import com.hobbies.tracker.data.ReleaseProblem
import com.hobbies.tracker.data.Upcoming
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One possible match for "Find release info" (shown first, saved only when tapped: the B19 confirm-first rule). */
data class ReleaseCandidate(val link: ReleaseLink, val title: String, val detail: String)

/** A check's outcome: a parsed answer, or why there is none (D89). */
sealed class ReleaseResult {
    data class Ok(val info: ReleaseInfo) : ReleaseResult()
    data class Failed(val problem: ReleaseProblem) : ReleaseResult()
}

/**
 * B25 (D86): where release information comes from. Only public, documented APIs (no scraping):
 *  - AniList (anime): episodes out and the next episode's exact air time.
 *  - TVmaze (series): the latest and next episode (with its air time) and the seasons' episode counts.
 *  - MangaUpdates (manga): the latest chapter it has seen reported; no dates, so always "reported".
 *  - Steam store (games): the store's release date, exact ("12 Mar, 2027") or vague ("Q2 2027", "Coming soon").
 *  - RAWG / IGDB (games, with your keys): the release date (IGDB says how exact it is).
 * Trakt is not used for releases (D86). Every answer is parsed defensively; network trouble is OFFLINE, a refused key is
 * KEY, a missing entry is NOT_FOUND. [net] is the transport (HttpFetch in the app, a fake in tests).
 */
class ReleaseSources(private val net: Fetch, private val now: () -> Long = System::currentTimeMillis, private val zone: () -> ZoneId = ZoneId::systemDefault) {
    private val json = Json { ignoreUnknownKeys = true }

    fun check(link: ReleaseLink, keys: Lengths.Keys): ReleaseResult {
        if (link.provider == "rawg" && keys.rawg.isBlank()) return ReleaseResult.Failed(ReleaseProblem.KEY)
        if (link.provider == "igdb" && !keys.hasIgdb) return ReleaseResult.Failed(ReleaseProblem.KEY)
        return guard(link.provider) {
            when (link.provider) {
                "anilist" -> aniList(link.id)
                "tvmaze" -> tvMaze(link.id)
                "mu" -> mangaUpdates(link.id)
                "steam" -> steam(link.id)
                "rawg" -> rawg(link.id, keys.rawg)
                "igdb" -> igdb(link.id, keys)
                else -> throw LookupError("unknown provider", notFound = true)
            }
        }
    }

    private inline fun guard(provider: String, block: () -> ReleaseInfo?): ReleaseResult = try {
        block()?.let { ReleaseResult.Ok(it) } ?: ReleaseResult.Failed(ReleaseProblem.NOT_FOUND)
    } catch (e: LookupError) {
        val m = e.message.orEmpty()
        ReleaseResult.Failed(
            when {
                e.notFound -> ReleaseProblem.NOT_FOUND
                (provider == "rawg" || provider == "igdb") && (m == "HTTP 401" || m == "HTTP 403" || m == "HTTP 400" || m == "no token") -> ReleaseProblem.KEY
                else -> ReleaseProblem.ERROR
            }
        )
    } catch (e: IOException) {
        ReleaseResult.Failed(ReleaseProblem.OFFLINE)
    } catch (e: Exception) {
        ReleaseResult.Failed(ReleaseProblem.ERROR)
    }

    /** Up to 5 matches for "Find release info", best first. Never throws (a failing service gives none). */
    fun search(title: String, type: MediaType, keys: Lengths.Keys): List<ReleaseCandidate> {
        val q = title.trim().take(120)
        if (q.isBlank()) return emptyList()
        return when (type) {
            MediaType.ANIME -> safe { searchAniList(q) }
            MediaType.SERIES -> safe { searchTvMaze(q) }
            MediaType.MANGA -> safe { searchMangaUpdates(q) }
            MediaType.GAME -> (safe { searchSteam(q) } + (if (keys.hasIgdb) safe { searchIgdb(q, keys) } else emptyList()) +
                (if (keys.rawg.isNotBlank()) safe { searchRawg(q, keys.rawg) } else emptyList())).take(8)
            else -> emptyList()
        }
    }

    // ------------------------------------------------------------------ AniList (anime)

    private fun aniList(id: String): ReleaseInfo? {
        val query = "query (\$id: Int) { Media(id: \$id, type: ANIME) { title { romaji english } status episodes nextAiringEpisode { episode airingAt } } }"
        val body = buildJsonObject { put("query", query); put("variables", buildJsonObject { put("id", id.toLongOrNull() ?: throw LookupError("bad id", notFound = true)) }) }.toString()
        val root = parseObj(net.post("https://graphql.anilist.co", body))
        val media = root["data"]?.obj?.get("Media")?.obj ?: return null
        return aniOne(media)
    }

    internal fun aniOne(m: JsonObject): ReleaseInfo {
        val status = m.str("status")
        val planned = m.int("episodes")?.takeIf { it > 0 }
        val next = m["nextAiringEpisode"]?.obj
        val nextEp = next?.int("episode")
        val out = when {
            nextEp != null -> (nextEp - 1).coerceAtLeast(0)
            status == "NOT_YET_RELEASED" -> 0
            // B25 closeout F03: the planned count is only the aired count once the show has finished. Still airing or
            // on a break without a next-airing entry, or cancelled: unknown (never a release).
            status == "FINISHED" -> planned
            else -> null
        }
        val airingAt = next?.long("airingAt")
        val up = if (nextEp != null) Upcoming("Episode $nextEp", at = airingAt?.times(1000), certainty = if (airingAt != null) Certainty.CONFIRMED else Certainty.TBA) else null
        val t = m["title"]?.obj
        return ReleaseInfo(
            out = out, latest = out?.takeIf { it > 0 }?.let { "Episode $it" }, next = up,
            ended = status == "FINISHED" || status == "CANCELLED", cancelled = status == "CANCELLED",
            name = t?.str("english") ?: t?.str("romaji"),
        )
    }

    private fun searchAniList(q: String): List<ReleaseCandidate> {
        val query = "query (\$s: String) { Page(perPage: 5) { media(search: \$s, type: ANIME, sort: SEARCH_MATCH) { id title { romaji english } status startDate { year } episodes } } }"
        val body = buildJsonObject { put("query", query); put("variables", buildJsonObject { put("s", q) }) }.toString()
        val media = parse(net.post("https://graphql.anilist.co", body)).obj?.get("data")?.obj?.get("Page")?.obj?.get("media") as? JsonArray ?: return emptyList()
        return media.mapNotNull { it.obj }.mapNotNull { m ->
            val id = m.long("id") ?: return@mapNotNull null
            val t = m["title"]?.obj
            val name = t?.str("english") ?: t?.str("romaji") ?: return@mapNotNull null
            ReleaseCandidate(ReleaseLink("anilist", id.toString(), name), name,
                "AniList · " + listOfNotNull(m["startDate"]?.obj?.int("year")?.toString(), m.int("episodes")?.let { "$it episodes" }, statusWord(m.str("status"))).joinToString(" · "))
        }
    }

    private fun statusWord(s: String?) = when (s) {
        "RELEASING" -> "still airing"; "FINISHED" -> "finished"; "NOT_YET_RELEASED" -> "not out yet"; "CANCELLED" -> "cancelled"; "HIATUS" -> "on a break"; else -> null
    }

    // ------------------------------------------------------------------ TVmaze (series)

    private fun tvMaze(id: String): ReleaseInfo? {
        if (id.toLongOrNull() == null) throw LookupError("bad id", notFound = true)
        val show = parseObj(net.get("https://api.tvmaze.com/shows/$id?embed%5B%5D=previousepisode&embed%5B%5D=nextepisode"))
        val seasons = runCatching { parse(net.get("https://api.tvmaze.com/shows/$id/seasons")) as? JsonArray }.getOrNull()
        return tvOne(show, seasons)
    }

    /**
     * The newest episode out ("previousepisode"), the next one (with its exact air time when TVmaze has it) and the
     * episodes out per season: every earlier season's episode count, plus the newest episode's number in its season.
     */
    internal fun tvOne(show: JsonObject, seasons: JsonArray?): ReleaseInfo {
        val emb = show["_embedded"]?.obj
        val prev = emb?.get("previousepisode")?.obj
        val next = emb?.get("nextepisode")?.obj
        val status = show.str("status")
        val ps = prev?.int("season"); val pn = prev?.int("number")
        var per: List<Int>? = null
        if (ps != null && pn != null && ps >= 1) {
            val counts = seasons?.mapNotNull { it.obj }?.mapNotNull { s -> s.int("number")?.let { n -> n to s.int("episodeOrder") } }?.toMap()
            if (counts != null) {
                val before = (1 until ps).map { counts[it] }
                if (before.all { it != null && it > 0 }) per = before.map { it!! } + pn
            } else if (ps == 1) per = listOf(pn)
        }
        val up = next?.let { n ->
            val label = listOfNotNull(n.int("season")?.let { "S$it" }, n.int("number")?.let { "E$it" }).joinToString(" ").ifEmpty { "Next episode" }
            val at = n.str("airstamp")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() ?: runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
            val day = n.str("airdate")?.takeIf { runCatching { LocalDate.parse(it) }.isSuccess }
            Upcoming(label, at = at, day = if (at == null) day else null, certainty = if (at != null || day != null) Certainty.CONFIRMED else Certainty.TBA)
        } ?: if (status == "Running" || status == "To Be Determined" || status == "In Development") Upcoming("Next episode", certainty = Certainty.TBA) else null
        return ReleaseInfo(
            out = per?.sum(), perSeason = per,
            latest = if (ps != null && pn != null) "S$ps E$pn" else null,
            next = up, ended = status == "Ended", name = show.str("name"),
        )
    }

    private fun searchTvMaze(q: String): List<ReleaseCandidate> {
        val arr = parse(net.get("https://api.tvmaze.com/search/shows?q=${enc(q)}")) as? JsonArray ?: return emptyList()
        return arr.mapNotNull { it.obj?.get("show")?.obj }.take(5).mapNotNull { s ->
            val id = s.long("id") ?: return@mapNotNull null
            val name = s.str("name") ?: return@mapNotNull null
            ReleaseCandidate(ReleaseLink("tvmaze", id.toString(), name), name,
                "TVmaze · " + listOfNotNull(s.str("premiered")?.take(4), s["network"]?.obj?.str("name") ?: s["webChannel"]?.obj?.str("name"), s.str("status")).joinToString(" · "))
        }
    }

    // ------------------------------------------------------------------ MangaUpdates (manga)

    private fun mangaUpdates(id: String): ReleaseInfo? {
        if (id.toLongOrNull() == null) throw LookupError("bad id", notFound = true)
        return muOne(parseObj(net.get("https://api.mangaupdates.com/v1/series/$id")))
    }

    internal fun muOne(o: JsonObject): ReleaseInfo {
        val latest = o.int("latest_chapter")?.takeIf { it > 0 }
        val done = o.bool("completed") == true
        return ReleaseInfo(out = latest, latest = latest?.let { "Chapter $it" }, ended = done, certainty = Certainty.REPORTED, name = o.str("title"))
    }

    private fun searchMangaUpdates(q: String): List<ReleaseCandidate> {
        val body = buildJsonObject { put("search", q); put("perpage", 5) }.toString()
        val res = parse(net.post("https://api.mangaupdates.com/v1/series/search", body)).obj?.get("results") as? JsonArray ?: return emptyList()
        return res.mapNotNull { it.obj?.get("record")?.obj }.mapNotNull { r ->
            val id = r.long("series_id") ?: return@mapNotNull null
            val name = r.str("title") ?: return@mapNotNull null
            ReleaseCandidate(ReleaseLink("mu", id.toString(), name), name, "MangaUpdates · " + listOfNotNull(r.str("year"), r.str("type")).joinToString(" · ").ifEmpty { "manga" })
        }
    }

    // ------------------------------------------------------------------ Steam (games)

    private fun steam(id: String): ReleaseInfo? {
        if (id.toLongOrNull() == null) throw LookupError("bad id", notFound = true)
        fun get(filters: Boolean): JsonObject? {
            val o = parseObj(net.get("https://store.steampowered.com/api/appdetails?appids=$id&cc=US&l=english" + if (filters) "&filters=basic,release_date" else ""))[id]?.obj ?: return null
            if (o.bool("success") != true) throw LookupError("not on Steam", notFound = true)
            return o["data"]?.obj
        }
        val data = get(true)?.takeIf { it["release_date"] != null } ?: get(false) ?: return null
        return steamOne(data)
    }

    internal fun steamOne(data: JsonObject): ReleaseInfo? {
        val rd = data["release_date"]?.obj ?: return null
        // P4-05 closeout (correction 4): only Steam's own "coming_soon" says out or not; without it ("release_date": {})
        // the state is unknown, never "out".
        val released = when (rd.bool("coming_soon")) { true -> false; false -> true; null -> null }
        val date = steamDate(rd.str("date"))
        return ReleaseInfo(released = released, date = date, name = data.str("name"))
    }

    /** Steam's date words: exact day = confirmed; a month, quarter or year = estimated; anything else = no date yet. */
    internal fun steamDate(s: String?): Upcoming {
        val t = s?.trim().orEmpty()
        val label = "Release"
        if (t.isEmpty()) return Upcoming(label, certainty = Certainty.TBA)
        for (p in listOf("d MMM, yyyy", "MMM d, yyyy", "d MMMM, yyyy", "MMMM d, yyyy", "d MMM yyyy", "d MMMM yyyy", "MMM d yyyy")) {
            runCatching { LocalDate.parse(t.replace("Sept", "Sep"), DateTimeFormatter.ofPattern(p, Locale.US)) }.getOrNull()?.let { return Upcoming(label, day = it.toString(), certainty = Certainty.CONFIRMED) }
        }
        for (p in listOf("MMMM yyyy", "MMM yyyy", "MMM, yyyy")) {
            runCatching { YearMonth.parse(t.replace("Sept", "Sep"), DateTimeFormatter.ofPattern(p, Locale.US)) }.getOrNull()?.let { return Upcoming(label, text = t, certainty = Certainty.ESTIMATED) }
        }
        if (Regex("^Q[1-4] \\d{4}$").matches(t) || Regex("^\\d{4}$").matches(t) || Regex("^(Early|Mid|Late|Spring|Summer|Fall|Autumn|Winter) \\d{4}$", RegexOption.IGNORE_CASE).matches(t))
            return Upcoming(label, text = t, certainty = Certainty.ESTIMATED)
        return Upcoming(label, text = null, certainty = Certainty.TBA)
    }

    private fun searchSteam(q: String): List<ReleaseCandidate> {
        val o = parse(net.get("https://store.steampowered.com/api/storesearch/?term=${enc(q)}&l=english&cc=US")).obj ?: return emptyList()
        return (o["items"] as? JsonArray)?.mapNotNull { it.obj }?.take(5)?.mapNotNull { g ->
            val id = g.long("id") ?: return@mapNotNull null
            val name = g.str("name") ?: return@mapNotNull null
            ReleaseCandidate(ReleaseLink("steam", id.toString(), name), name, "Steam")
        } ?: emptyList()
    }

    // ------------------------------------------------------------------ RAWG (games, your key)

    private fun rawg(id: String, key: String): ReleaseInfo? {
        if (id.toLongOrNull() == null) throw LookupError("bad id", notFound = true)
        return rawgOne(parseObj(net.get("https://api.rawg.io/api/games/$id?key=${enc(key)}")))
    }

    internal fun rawgOne(g: JsonObject): ReleaseInfo {
        val tba = g.bool("tba") == true
        val day = g.str("released")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val today = Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()
        val date = when {
            tba || day == null -> Upcoming("Release", certainty = Certainty.TBA)
            else -> Upcoming("Release", day = day.toString(), certainty = Certainty.CONFIRMED)
        }
        // P4-05 closeout (correction 4): "to be announced" = not out; a date = out once it has passed; no date and not
        // "to be announced" = unknown.
        val released = when { tba -> false; day == null -> null; else -> !day.isAfter(today) }
        return ReleaseInfo(released = released, date = date, name = g.str("name"))
    }

    private fun searchRawg(q: String, key: String): List<ReleaseCandidate> {
        val o = parse(net.get("https://api.rawg.io/api/games?key=${enc(key)}&search=${enc(q)}&page_size=5")).obj ?: return emptyList()
        return (o["results"] as? JsonArray)?.mapNotNull { it.obj }?.mapNotNull { g ->
            val id = g.long("id") ?: return@mapNotNull null
            val name = g.str("name") ?: return@mapNotNull null
            ReleaseCandidate(ReleaseLink("rawg", id.toString(), name), name, "RAWG · " + (if (g.bool("tba") == true) "no date yet" else g.str("released") ?: "no date"))
        } ?: emptyList()
    }

    // ------------------------------------------------------------------ IGDB (games, your Twitch key)

    private var token: String? = null
    private var tokenUntil = 0L

    private fun igdbHeaders(k: Lengths.Keys): Map<String, String> {
        val t = token?.takeIf { now() < tokenUntil } ?: run {
            // P4-04 (D114, internal review round 3): the id and secret travel only in the body, never in the address.
            val o = parse(net.post(Lengths.TOKEN_URL, Lengths.tokenBody(k), emptyMap(), "application/x-www-form-urlencoded")).obj ?: throw LookupError("no token")
            val v = o.str("access_token") ?: throw LookupError("no token")
            token = v; tokenUntil = now() + ((o.long("expires_in") ?: 3600) - 60) * 1000
            v
        }
        return mapOf("Client-ID" to k.igdbId, "Authorization" to "Bearer $t")
    }

    private fun igdb(id: String, k: Lengths.Keys): ReleaseInfo? {
        val n = id.toLongOrNull() ?: throw LookupError("bad id", notFound = true)
        val arr = parse(net.post("https://api.igdb.com/v4/games", "fields name,first_release_date,release_dates.date,release_dates.date_format,release_dates.category; where id = $n;", igdbHeaders(k), "text/plain")) as? JsonArray
        return arr?.firstOrNull()?.obj?.let { igdbOne(it) }
    }

    /**
     * IGDB's first release date with how exact it is (date_format, formerly category): 0 = exact day (confirmed),
     * 1 = month, 2 = year, 3–6 = quarter (estimated), 7 = to be decided (no date yet).
     */
    internal fun igdbOne(g: JsonObject): ReleaseInfo {
        val first = g.long("first_release_date")
        val dates = (g["release_dates"] as? JsonArray)?.mapNotNull { it.obj } ?: emptyList()
        val match = dates.firstOrNull { it.long("date") == first } ?: dates.minByOrNull { it.long("date") ?: Long.MAX_VALUE }
        val fmt = match?.int("date_format") ?: match?.int("category") ?: if (first != null) 0 else -1
        val day = first?.let { Instant.ofEpochSecond(it).atZone(ZoneOffset.UTC).toLocalDate() }
        val date = when {
            day == null || fmt == 7 -> Upcoming("Release", certainty = Certainty.TBA)
            fmt == 0 -> Upcoming("Release", day = day.toString(), certainty = Certainty.CONFIRMED)
            fmt == 1 -> Upcoming("Release", text = day.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + " ${day.year}", certainty = Certainty.ESTIMATED)
            fmt in 3..6 -> Upcoming("Release", text = "Q${fmt - 2} ${day.year}", certainty = Certainty.ESTIMATED)
            else -> Upcoming("Release", text = "${day.year}", certainty = Certainty.ESTIMATED)
        }
        val today = Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()
        // P4-05 closeout (correction 4): out only on an exact date that has passed; "to be decided" or any date still
        // ahead = not out; no date at all, or a vague date (a month, quarter or year) that has started = unknown.
        val released = when {
            fmt == 7 -> false
            day == null -> null
            day.isAfter(today) -> false
            fmt == 0 -> true
            else -> null
        }
        return ReleaseInfo(released = released, date = date, name = g.str("name"))
    }

    private fun searchIgdb(q: String, k: Lengths.Keys): List<ReleaseCandidate> {
        val arr = parse(net.post("https://api.igdb.com/v4/games", "search \"${q.replace("\"", "")}\"; fields id,name,first_release_date; limit 5;", igdbHeaders(k), "text/plain")) as? JsonArray ?: return emptyList()
        return arr.mapNotNull { it.obj }.mapNotNull { g ->
            val id = g.long("id") ?: return@mapNotNull null
            val name = g.str("name") ?: return@mapNotNull null
            val year = g.long("first_release_date")?.let { Instant.ofEpochSecond(it).atZone(ZoneOffset.UTC).year.toString() }
            ReleaseCandidate(ReleaseLink("igdb", id.toString(), name), name, "IGDB" + (year?.let { " · $it" } ?: ""))
        }
    }

    // ------------------------------------------------------------------ helpers

    private inline fun safe(block: () -> List<ReleaseCandidate>): List<ReleaseCandidate> = runCatching(block).getOrDefault(emptyList())
    private fun parse(s: String): JsonElement = json.parseToJsonElement(s)
    /** An answer that must be a JSON object; anything else is an odd answer (ERROR), not "not found". */
    private fun parseObj(s: String): JsonObject = parse(s) as? JsonObject ?: throw IllegalStateException("odd answer")
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private val JsonElement.obj: JsonObject? get() = this as? JsonObject
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content?.takeIf { it.isNotBlank() }
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.doubleOrNull?.toLong() ?: it.content.toLongOrNull() }
    private fun JsonObject.int(k: String): Int? = long(k)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull
}
