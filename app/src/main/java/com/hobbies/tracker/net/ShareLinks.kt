package com.hobbies.tracker.net

import com.hobbies.tracker.data.MediaType
import java.net.URI
import java.net.URLDecoder

/**
 * B19: what kind of page a shared link points to. Only these hosts are recognised; every other link is
 * [UNSUPPORTED] (the title is then typed by hand). A link is never opened: only its id or name is read from it.
 */
enum class LinkKind(val label: String) {
    STEAM("Steam"),
    YOUTUBE("YouTube"),
    ANILIST_ANIME("AniList"),
    ANILIST_MANGA("AniList"),
    MAL_ANIME("MyAnimeList"),
    MAL_MANGA("MyAnimeList"),
    GOODREADS("Goodreads"),
    IMDB("IMDb"),
    STORE("Store"),
    UNSUPPORTED("Link"),
}

/**
 * One recognised link. [id] is validated for its kind (digits for Steam/AniList/Goodreads, 11 safe characters for YouTube,
 * "tt" + digits for IMDb). [slugTitle] is a title read from the page address (stores and Goodreads), [type] the kind of
 * title the page is about when the link tells (null = unknown, the person chooses). [store] names the store.
 */
data class SharedLink(
    val kind: LinkKind,
    val host: String,
    val id: String? = null,
    val slugTitle: String? = null,
    val type: MediaType? = null,
    val store: String? = null,
) {
    /** The name shown under the title ("From Steam", "From PlayStation Store"). */
    val sourceLabel: String get() = store ?: kind.label
}

/** One thing to add: a recognised link, a link we don't know, a broken link, or plain text (a typed title). */
data class ShareEntry(val link: SharedLink?, val hint: String?, val malformed: Boolean = false)

/** The result of reading a share: up to [ShareLinks.MAX_ITEMS] entries; [dropped] counts the ones left out. */
data class ShareInput(val entries: List<ShareEntry>, val dropped: Int = 0) {
    val isEmpty: Boolean get() = entries.isEmpty()
}

/**
 * B19: reads shared text (EXTRA_TEXT / EXTRA_SUBJECT) into things to add. Pure and offline: no network, no link is ever
 * opened or resolved (short links like youtu.be and s.team are read from their address), so nothing a link points to can
 * run or redirect. Only http(s) addresses on the known hosts below count; anything else becomes a manual entry.
 */
object ShareLinks {
    const val MAX_TEXT = 8_000
    const val MAX_ITEMS = 10
    private const val MAX_URL = 2_048

    private val urlRegex = Regex("""(?i)\bhttps?://[^\s<>"'`]+""")
    // Something that looks like an address but is not a usable web address (another scheme, no host).
    private val schemeRegex = Regex("""(?i)\b(?:[a-z][a-z0-9+.-]{1,15}):/{1,3}[^\s<>"'`]*""")

    /**
     * Reads the shared text. Every web address is one entry (recognised or not); the words around a single link are kept
     * as a title hint (apps often share "Title https://…"). Text without any address is one typed title (first line).
     */
    fun parse(text: String?, subject: String? = null): ShareInput {
        val body = (text ?: "").take(MAX_TEXT)
        val subj = subject?.take(300)?.let(::cleanHint)
        val found = urlRegex.findAll(body).map { it.value }.toList()
        val odd = schemeRegex.findAll(body).map { it.value }.filter { s -> found.none { it.startsWith(s) || s.startsWith(it) } && !s.lowercase().startsWith("http") }.toList()
        if (found.isEmpty() && odd.isEmpty()) {
            val line = body.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.let(::cleanHint)
            val title = line ?: subj
            return if (title.isNullOrBlank()) ShareInput(emptyList()) else ShareInput(listOf(ShareEntry(null, title.take(200))))
        }
        // The words around the link(s), for a title when the page has no data (one link only: with a list they are labels).
        var rest = body
        (found + odd).forEach { rest = rest.replace(it, " ") }
        val around = cleanHint(rest)?.takeIf { (found.size + odd.size) == 1 }
        val hint = listOfNotNull(subj, around).firstOrNull { it.isNotBlank() }
        val entries = mutableListOf<ShareEntry>()
        val seen = mutableSetOf<String>()
        for (raw in found) {
            val link = classify(raw)
            val key = link?.let { "${it.kind}:${it.id ?: it.slugTitle ?: raw}" } ?: raw
            if (!seen.add(key)) continue // the same page twice in one share is one entry
            entries += if (link == null) ShareEntry(null, hint, malformed = true) else ShareEntry(link, hint)
        }
        odd.forEach { if (seen.add(it)) entries += ShareEntry(null, hint, malformed = true) }
        val kept = entries.take(MAX_ITEMS)
        return ShareInput(kept, dropped = entries.size - kept.size)
    }

    /**
     * Reads one web address. Returns null when it is not a safe, well-formed http(s) address (another scheme, a user
     * name or password in it, an unusual port, an IP address instead of a name, too long); an [LinkKind.UNSUPPORTED]
     * link when it is fine but not a page Hobbies knows.
     */
    fun classify(raw0: String): SharedLink? {
        val raw = raw0.trim().trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '>', '"', '\'')
        if (raw.length > MAX_URL) return null
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && scheme != "http") return null
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
        if (uri.rawUserInfo != null) return null
        if (uri.port != -1 && uri.port != 80 && uri.port != 443) return null
        if (!host.contains('.') || host.matches(Regex("""[0-9.]+""")) || host.startsWith("[") || host.contains(':')) return null
        if (!host.matches(Regex("""[a-z0-9.-]+"""))) return null
        val path = (uri.rawPath ?: "").let { p -> runCatching { URLDecoder.decode(p.replace("+", "%2B"), "UTF-8") }.getOrDefault(p) }
        val query = query(uri.rawQuery)
        return recognise(host, path, query) ?: SharedLink(LinkKind.UNSUPPORTED, host)
    }

    private fun on(host: String, vararg domains: String) = domains.any { host == it || host.endsWith(".$it") }

    private fun recognise(host: String, path: String, q: Map<String, String>): SharedLink? {
        val p = path.trimEnd('/')
        fun m(re: String) = Regex(re, RegexOption.IGNORE_CASE).find(p)
        return when {
            host == "store.steampowered.com" || host == "steamcommunity.com" ->
                m("""^(?:/agecheck)?/app/(\d{1,9})(?:/([^/]+))?""")?.let { SharedLink(LinkKind.STEAM, host, it.groupValues[1], slug(it.groupValues[2]), MediaType.GAME) }
            host == "s.team" -> m("""^/a/(\d{1,9})$""")?.let { SharedLink(LinkKind.STEAM, host, it.groupValues[1], type = MediaType.GAME) }
            on(host, "youtube.com") -> {
                val id = q["v"]?.takeIf { p == "/watch" } ?: m("""^/(?:shorts|live|embed)/([A-Za-z0-9_-]{11})$""")?.groupValues?.get(1)
                id?.takeIf { it.matches(ytId) }?.let { SharedLink(LinkKind.YOUTUBE, host, it) }
            }
            host == "youtu.be" -> m("""^/([A-Za-z0-9_-]{11})$""")?.let { SharedLink(LinkKind.YOUTUBE, host, it.groupValues[1]) }
            host == "anilist.co" -> m("""^/(anime|manga)/(\d{1,9})(?:/([^/]+))?""")?.let {
                val anime = it.groupValues[1].equals("anime", true)
                SharedLink(if (anime) LinkKind.ANILIST_ANIME else LinkKind.ANILIST_MANGA, host, it.groupValues[2], slug(it.groupValues[3]), if (anime) MediaType.ANIME else MediaType.MANGA)
            }
            on(host, "myanimelist.net") -> m("""^/(anime|manga)/(\d{1,9})(?:/([^/]+))?""")?.let {
                val anime = it.groupValues[1].equals("anime", true)
                SharedLink(if (anime) LinkKind.MAL_ANIME else LinkKind.MAL_MANGA, host, it.groupValues[2], slug(it.groupValues[3]), if (anime) MediaType.ANIME else MediaType.MANGA)
            }
            on(host, "goodreads.com") -> m("""^(?:/[a-z]{2})?/book/show/(\d{1,12})(?:[.-]([^/]+))?""")?.let {
                SharedLink(LinkKind.GOODREADS, host, it.groupValues[1], slug(it.groupValues[2]), MediaType.EBOOK)
            }
            on(host, "imdb.com") -> m("""^(?:/[a-z]{2})?/title/(tt\d{5,10})""")?.let { SharedLink(LinkKind.IMDB, host, it.groupValues[1]) }
            else -> store(host, p, q)
        }
    }

    /** Store pages: no open data service, so only the name in the address is read (if there is one). */
    private fun store(host: String, p: String, q: Map<String, String>): SharedLink? {
        fun m(re: String) = Regex(re, RegexOption.IGNORE_CASE).find(p)
        fun s(store: String, type: MediaType?, slug: String?) = SharedLink(LinkKind.STORE, host, slugTitle = slug(slug), type = type, store = store)
        return when {
            host == "store.playstation.com" -> if (m("""/(?:product|concept)/[A-Za-z0-9_-]+""") != null) s("PlayStation Store", MediaType.GAME, null) else null
            on(host, "nintendo.com") -> m("""/store/products/([a-z0-9-]+?)(?:-switch2?|-\d{5,})?$""")?.let { s("Nintendo eShop", MediaType.GAME, it.groupValues[1]) }
            on(host, "xbox.com") -> m("""/games/store/([^/]+)/[A-Za-z0-9]+""")?.let { s("Xbox Store", MediaType.GAME, it.groupValues[1]) }
            on(host, "gog.com") -> m("""^(?:/[a-z]{2})?/game/([a-z0-9_-]+)""")?.let { s("GOG", MediaType.GAME, it.groupValues[1]) }
            host == "store.epicgames.com" -> m("""^(?:/[a-z]{2}(?:-[A-Za-z]{2})?)?/p/([a-z0-9-]+)""")?.let { s("Epic Games Store", MediaType.GAME, it.groupValues[1].replace(Regex("-[0-9a-f]{6}$"), "")) }
            on(host, "humblebundle.com") -> m("""^/store/([a-z0-9-]+)""")?.let { s("Humble Store", MediaType.GAME, it.groupValues[1]) }
            on(host, "audible.com", "audible.co.uk", "audible.de", "audible.nl", "audible.fr", "audible.ca", "audible.com.au") ->
                m("""^(?:/[a-z]{2}_[A-Z]{2})?/pd/([^/]+)/[A-Z0-9]{10}""")?.let { s("Audible", MediaType.AUDIOBOOK, it.groupValues[1].removeSuffix("-Audiobook")) }
            on(host, "kobo.com") -> m("""/(ebook|audiobook)/([a-z0-9-]+)""")?.let {
                s("Kobo", if (it.groupValues[1] == "audiobook") MediaType.AUDIOBOOK else MediaType.EBOOK, it.groupValues[2])
            }
            host == "play.google.com" -> when {
                p.startsWith("/store/audiobooks/details") -> s("Google Play", MediaType.AUDIOBOOK, m("""/details/([^/]+)$""")?.groupValues?.get(1))
                p.startsWith("/store/books/details") -> s("Google Play", MediaType.EBOOK, m("""/details/([^/]+)$""")?.groupValues?.get(1))
                p.startsWith("/store/apps/details") && q["id"] != null -> s("Google Play", MediaType.GAME, null)
                else -> null
            }
            on(host, "amazon.com", "amazon.co.uk", "amazon.de", "amazon.nl", "amazon.fr", "amazon.com.be") ->
                m("""^/([^/]+)/dp/[A-Z0-9]{10}""")?.let { s("Amazon", null, it.groupValues[1]) }
            else -> null
        }
    }

    private val ytId = Regex("^[A-Za-z0-9_-]{11}$")

    private fun query(raw: String?): Map<String, String> = raw.orEmpty().split('&').mapNotNull { kv ->
        val i = kv.indexOf('=').takeIf { it > 0 } ?: return@mapNotNull null
        kv.substring(0, i) to runCatching { URLDecoder.decode(kv.substring(i + 1), "UTF-8") }.getOrDefault("")
    }.toMap()

    /** "the-witcher-3-wild-hunt" -> "The Witcher 3 Wild Hunt" (null when there is no readable name). */
    fun slug(s: String?): String? {
        val words = s.orEmpty().replace(Regex("[_+-]+"), " ").replace(Regex("[^\\p{L}\\p{N}' :&!.]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (words.length < 2 || words.none { it.isLetter() }) return null
        return words.split(' ').joinToString(" ") { w -> if (w.length <= 3 && w.lowercase() in small) w.lowercase() else w.replaceFirstChar { it.uppercase() } }
            .replaceFirstChar { it.uppercase() }.take(150)
    }
    private val small = setOf("of", "the", "a", "an", "and", "in", "on", "to", "for", "at", "by", "or")

    /** Removes the usual sharing phrases ("Check out", "on Steam", "- YouTube", "| Goodreads") from a title hint. */
    fun cleanHint(s: String): String? {
        var t = s.replace(Regex("\\s+"), " ").trim()
        val patterns = listOf(
            """(?i)^(check out|look at|watch|i (?:just )?(?:found|shared))\s*:?\s*""",
            """(?i)^save \d+% on\s+""",
            """(?i)\s*(?:on|-|\||·)\s*(steam|youtube|goodreads|anilist|myanimelist|imdb|playstation store|nintendo eshop|gog\.com|epic games store|audible|kobo)\s*$""",
            """(?i)^\s*(?:steam|youtube)\s*[:|-]\s*""",
            """^[\s:|·-]+|[\s:|·-]+$""",
        )
        repeat(2) { patterns.forEach { p -> t = t.replace(Regex(p), "").trim() } }
        return t.take(200).takeIf { it.length >= 2 && it.any(Char::isLetterOrDigit) }
    }

    /**
     * A clean title from a YouTube video name, for the normal search: "ELDEN RING - Official Launch Trailer [4K]"
     * -> "ELDEN RING". Only words around the name are removed; the name itself is kept as written.
     */
    fun cleanVideoTitle(s: String): String {
        var t = s.replace(Regex("""[\[(【][^\])】]*[\])】]"""), " ")
        t = t.replace(Regex("""(?i)\s*[-|:–—]\s*(official|launch|story|gameplay|final|reveal|announcement|announce|teaser|cinematic|release date|main|character|opening|ending|season|episode|full|anime|tv|trailer|ps5|xbox|switch|pc|nintendo).*$"""), "")
        t = t.replace(Regex("""(?i)\b(official\s+)?(launch\s+|story\s+|gameplay\s+|reveal\s+|announcement\s+|teaser\s+|final\s+|cinematic\s+)?(trailer|teaser)\b.*$"""), "")
        t = t.replace(Regex("\\s+"), " ").trim().trim('-', '|', ':', '–', '—', ' ')
        return t.ifBlank { s.trim() }.take(150)
    }

    /** A rough guess at what a video is about, from its name (null = can't tell; the person chooses). */
    fun guessVideoType(s: String): MediaType? {
        val t = s.lowercase()
        return when {
            Regex("""\b(anime|opening|ending|op\s?\d|ed\s?\d|crunchyroll)\b""").containsMatchIn(t) -> MediaType.ANIME
            Regex("""\b(audiobook|audible)\b""").containsMatchIn(t) -> MediaType.AUDIOBOOK
            Regex("""\b(gameplay|ps5|ps4|xbox|nintendo|switch|steam|playstation|game|rpg|dlc)\b""").containsMatchIn(t) -> MediaType.GAME
            Regex("""\b(season \d|netflix|hbo|prime video|disney\+|series)\b""").containsMatchIn(t) -> MediaType.SERIES
            else -> null
        }
    }
}
