package com.hobbies.tracker.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hobbies.tracker.appScope
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.Notifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.DateFormat
import java.util.Date

/** A title as another app knows it. Kept so you can link items by hand. */
@Serializable
data class Remote(val source: String, val id: String, val title: String, val detail: String = "")

object SyncLinks {
    fun label(source: String) = when (source) {
        "steam" -> "Steam"
        "psn" -> "PlayStation"
        "anilist" -> "AniList (Mihon)"
        "trakt" -> "Trakt (Nuvio)"
        "listen" -> "Listen"
        else -> source
    }

    fun sourcesFor(i: Item): List<String> = when (i.type) {
        MediaType.GAME -> listOf("steam", "psn")
        MediaType.MANGA -> listOf("anilist")
        MediaType.ANIME -> listOf("anilist", "trakt")
        MediaType.SERIES -> listOf("trakt")
        else -> emptyList()
    }
}

/** The last lists fetched from each app. */
object SyncCache {
    private fun file(c: Context) = File(c.filesDir, "sync_cache.json")

    fun read(c: Context): List<Remote> = runCatching {
        Http.json.decodeFromString(ListSerializer(Remote.serializer()), file(c).readText())
    }.getOrDefault(emptyList())

    fun put(c: Context, source: String, list: List<Remote>) {
        val all = read(c).filter { it.source != source } + list
        runCatching { file(c).writeText(Http.json.encodeToString(ListSerializer(Remote.serializer()), all)) }
    }
}

object Sync {
    private val lock = Mutex()

    data class Result(val source: String, val ok: Boolean, val message: String)

    /** B02b: runs [block] once no linked-app sync is running, and keeps new ones out meanwhile. */
    suspend fun <T> drained(block: suspend () -> T): T = lock.withLock { block() }

    private fun stamp() = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())

    /** Runs every app link that's set up. Safe to call often. */
    suspend fun syncAll(c: Context, notifyProblems: Boolean = false, only: String? = null): List<Result> = lock.withLock {
        // B02b: linked apps wait while a backup is being restored.
        if (com.hobbies.tracker.backup.RestoreGuard.active) return@withLock emptyList()
        withContext(Dispatchers.IO) {
            val p = c.repo.prefs.get()
            val sec = c.repo.prefs.secrets.get()
            val jobs = buildList<Pair<String, suspend () -> String>> {
                if (p.anilistUser.isNotBlank()) add("anilist" to suspend { AniList.sync(c, p.anilistUser) })
                if (sec.steamKey.isNotBlank() && p.steamId.isNotBlank()) add("steam" to suspend { Steam.sync(c, sec.steamKey, p.steamId) })
                if (sec.psnNpsso.isNotBlank() || sec.psnRefresh.isNotBlank()) add("psn" to suspend { Psn.sync(c) })
                if (sec.traktAccess.isNotBlank() || (sec.traktUser.isNotBlank() && sec.traktClientId.isNotBlank())) add("trakt" to suspend { Trakt.sync(c) })
            }
            // D970: the way back from Mihon/Nuvio syncs only the app that matters (AniList / Trakt).
            val results = jobs.filter { only == null || it.first == only }.map { (source, job) ->
                val r = runCatching { job() }.fold(
                    { Result(source, true, it) },
                    { e -> Result(source, false, friendly(source, e)) },
                )
                c.repo.prefs.setSyncInfo(source, "${stamp()}|${if (r.ok) "✓" else "⚠️"} ${r.message}")
                if (!r.ok && notifyProblems && Regex("sign[- ]in", RegexOption.IGNORE_CASE).containsMatchIn(r.message)) {
                    Notifier.syncProblem(c, "${SyncLinks.label(source)} needs you", r.message)
                }
                r
            }
            if (notifyProblems && results.any { it.source == "psn" && it.ok }) runCatching { Psn.warnIfEndingSoon(c) }
            if (only == null) c.repo.prefs.setLastAutoSync(System.currentTimeMillis())
            results
        }
    }

    /**
     * P7-09 PRIV-3: the text is saved (settings store, which Android's own device backup includes), shown in a notification
     * and sent with the phone status. Every branch is our own fixed wording (P7-09c F01); [Redact] and the crash-log cut
     * stay on top as a second line of defence.
     */
    internal fun friendly(source: String, e: Throwable): String =
        com.hobbies.tracker.system.CrashLog.trim(com.hobbies.tracker.system.Redact.text(friendlyRaw(source, e)))

    private fun friendlyRaw(source: String, e: Throwable): String = when {
        e is PsnSignInError -> "PlayStation sign-in failed: ${e.safeReason}. Paste a fresh code in Settings › Connected apps."
        e is HttpError && (e.code == 401 || e.code == 403) -> when (source) {
            "psn" -> "PlayStation signed in, but wouldn't share your games (HTTP ${e.code}). Try Sync now again later."
            "trakt" -> "Trakt sign-in ran out. Connect Trakt again in Settings › Connected apps."
            "steam" -> "Steam refused the key, or your game details are private."
            else -> "Not allowed (${e.code}). Check the details in Settings."
        }
        e is HttpError && e.code == 404 -> "Not found. Check the user name or ID."
        e is java.net.UnknownHostException -> "No internet right now."
        e is HttpError -> "The service answered with an error (HTTP ${e.code}). Try Sync now again later."
        e is SyncHint && e.safeText != null -> e.safeText!!
        // P7-09c F01: an unknown error's own text (a provider answer, an address) is never shown or saved; its type is.
        else -> "Something went wrong (${e.javaClass.simpleName.ifBlank { "error" }}). Try Sync now again later."
    }

    /** On app open: sync if the last one was more than 30 minutes ago. */
    fun autoSyncIfDue(c: Context) {
        c.appScope.launch {
            if (System.currentTimeMillis() - c.repo.prefs.get().lastAutoSync > 30 * 60_000L) runCatching { syncAll(c) }
        }
    }

    /** Items worth syncing: everything not finished, of the given types. */
    internal suspend fun candidates(c: Context, vararg types: MediaType): List<Item> =
        c.repo.allNow().filter { it.type in types && it.status != Status.FINISHED }

    /**
     * Finds the item for a remote title: first by an existing link, then by the id the cover came from,
     * then by name. A name match is remembered as a link.
     */
    internal suspend fun <T> pair(
        c: Context, source: String, items: List<Item>, remotes: List<T>,
        id: (T) -> String, names: (T) -> List<String>, coverSource: String? = null,
    ): List<Pair<Item, T>> {
        val byId = remotes.associateBy(id)
        val out = mutableListOf<Pair<Item, T>>()
        for (i in items) {
            val linked = when {
                i.linkSource == source && i.linkId != null -> byId[i.linkId]
                i.linkSource != null && i.linkSource != source -> null
                coverSource != null && i.source == coverSource && i.externalId != null -> byId[i.externalId]
                else -> null
            } ?: if (i.linkSource == null) Match.best(i.title, remotes, names = names) else null
            if (linked != null) {
                if (i.linkSource == null) c.repo.link(i.id, source, id(linked))
                out += (c.repo.get(i.id) ?: i) to linked
            }
        }
        return out
    }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        runCatching { Sync.syncAll(applicationContext, notifyProblems = true) }
        return Result.success()
    }

    companion object {
        fun ensureScheduled(c: Context) {
            val req = PeriodicWorkRequestBuilder<SyncWorker>(3, java.util.concurrent.TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("app-links-sync", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

// ------------------------------------------------------------------------------------------------
// AniList: Mihon syncs your manga there; anime lists work the same way. Public lists need no login.
// ------------------------------------------------------------------------------------------------

internal object AniList {
    private data class Entry(val id: String, val names: List<String>, val progress: Int, val kind: String)

    private fun fetch(user: String, kind: String): List<Entry> {
        val q = """
            query (${'$'}u: String, ${'$'}t: MediaType) { MediaListCollection(userName: ${'$'}u, type: ${'$'}t) {
              lists { entries { progress media { id title { romaji english native } synonyms } } } } }
        """.trimIndent()
        val body = buildJsonObject {
            put("query", q)
            put("variables", buildJsonObject { put("u", user); put("t", kind) })
        }.toString()
        val r = Http.postJson("https://graphql.anilist.co", body)
        if (r.code !in 200..299) throw HttpError(r.code, r.body)
        val lists = Http.json.parseToJsonElement(r.body).obj?.o("data")?.o("MediaListCollection")?.a("lists") ?: return emptyList()
        return lists.flatMap { l -> l.obj?.a("entries")?.toList() ?: emptyList() }.mapNotNull { e ->
            val o = e.obj ?: return@mapNotNull null
            val m = o.o("media") ?: return@mapNotNull null
            val t = m.o("title")
            val names = listOfNotNull(t?.str("english"), t?.str("romaji"), t?.str("native")) +
                (m.a("synonyms")?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content } ?: emptyList())
            Entry(m.int("id")?.toString() ?: return@mapNotNull null, names, o.int("progress") ?: 0, kind)
        }
    }

    suspend fun sync(c: Context, user: String): String {
        val manga = fetch(user, "MANGA")
        val anime = runCatching { fetch(user, "ANIME") }.getOrDefault(emptyList())
        SyncCache.put(c, "anilist", (manga + anime).map { Remote("anilist", it.id, it.names.first(), "${it.kind.lowercase()} · ${it.progress}") })
        var updated = 0
        for ((item, e) in Sync.pair(c, "anilist", Sync.candidates(c, MediaType.MANGA), manga, { it.id }, { it.names }, "anilist")) {
            if (e.progress > item.chapter) {
                val d = e.progress - item.chapter
                c.repo.recordSync(item, item.copy(chapter = e.progress), (d * MediaType.MANGA.defaultMinutes).coerceAtMost(240), d.toDouble())
                updated++
            }
        }
        val animeItems = Sync.candidates(c, MediaType.ANIME).filter { it.linkSource == null || it.linkSource == "anilist" }
        for ((item, e) in Sync.pair(c, "anilist", animeItems, anime, { it.id }, { it.names }, "anilist")) {
            if (e.progress > item.episode) {
                val d = e.progress - item.episode
                c.repo.recordSync(item, item.copy(episode = e.progress), (d * (item.episodeMinutes ?: 24)).coerceAtMost(300), d.toDouble())
                updated++
            }
        }
        return "${manga.size} manga, ${anime.size} anime on AniList · $updated updated"
    }
}

// ------------------------------------------------------------------------------------------------
// Steam: real play time from your account (free Web API key, public game details).
// ------------------------------------------------------------------------------------------------

internal object Steam {
    private const val API = "https://api.steampowered.com"

    private fun resolveId(key: String, input: String): String {
        val t = input.trim().trimEnd('/')
        Regex("(\\d{17})").find(t)?.let { return it.value }
        val vanity = Regex("steamcommunity\\.com/id/([^/?#]+)").find(t)?.groupValues?.get(1) ?: t
        val o = Http.getJson("$API/ISteamUser/ResolveVanityURL/v1/?key=${Http.enc(key)}&vanityurl=${Http.enc(vanity)}").obj?.o("response")
        return o?.str("steamid") ?: throw SyncHint("Couldn't find that Steam profile. Paste your profile link or 17-digit SteamID.")
    }

    suspend fun sync(c: Context, key: String, idInput: String): String {
        val id = resolveId(key, idInput)
        val res = Http.getJson("$API/IPlayerService/GetOwnedGames/v1/?key=${Http.enc(key)}&steamid=$id&include_appinfo=1&include_played_free_games=1&format=json").obj?.o("response")
        val games = res?.a("games")?.mapNotNull { it.obj } ?: throw SyncHint("No games visible. In Steam, set Profile › Privacy › Game details to Public.")
        data class G(val appid: String, val name: String, val minutes: Int)
        val list = games.mapNotNull { g -> G(g.int("appid")?.toString() ?: return@mapNotNull null, g.str("name") ?: return@mapNotNull null, g.int("playtime_forever") ?: 0) }
        SyncCache.put(c, "steam", list.sortedByDescending { it.minutes }.map { Remote("steam", it.appid, it.name, "${it.minutes / 60}h") })
        var updated = 0
        for ((item, g) in Sync.pair(c, "steam", Sync.candidates(c, MediaType.GAME), list, { it.appid }, { listOf(it.name) }, "steam")) {
            val hours = g.minutes / 60.0
            var next = item
            if (hours > item.hoursPlayed + 0.05) next = next.copy(hoursPlayed = hours)
            val pct = runCatching { achievements(key, id, g.appid) }.getOrNull()
            if (pct != null && pct != item.achievementPct) next = next.copy(achievementPct = pct)
            if (next != item) {
                val d = (next.hoursPlayed - item.hoursPlayed).coerceAtLeast(0.0)
                c.repo.recordSync(item, next, (d * 60).toInt(), d)
                updated++
            }
        }
        return "${list.size} Steam games · $updated updated"
    }

    private fun achievements(key: String, id: String, appid: String): Int? {
        val r = Http.request("$API/ISteamUserStats/GetPlayerAchievements/v1/?key=${Http.enc(key)}&steamid=$id&appid=$appid")
        if (r.code != 200) return null
        val list = Http.json.parseToJsonElement(r.body).obj?.o("playerstats")?.a("achievements")?.mapNotNull { it.obj } ?: return null
        if (list.isEmpty()) return null
        return list.count { (it.int("achieved") ?: 0) == 1 } * 100 / list.size
    }
}

// ------------------------------------------------------------------------------------------------
// PlayStation: unofficial, the same way the PlayStation app signs in. Needs the "npsso" code from
// https://ca.account.sony.com/api/v1/ssocookie (after signing in at playstation.com).
//
// How long it lasts: the npsso code is Sony's web sign-in cookie and dies after ~2 months, or right
// away when you sign out of playstation.com / change your password. We swap it once for a refresh
// token, which Sony also gives a fixed ~2 month life (refresh_token_expires_in). Using the refresh
// token does not extend it, so one fresh code is needed about every 2 months. We remember the end
// date, show it in Settings and remind a week before.
// ------------------------------------------------------------------------------------------------

/**
 * P7-09c: a problem in our own fixed wording (a setup hint); the only exception whose text the sync screens show, and
 * only when it is one of [HINTS] (fail closed: anything else shows the generic sentence).
 */
class SyncHint(hint: String) : Exception(hint) {
    val safeText: String? get() = message?.takeIf { it in HINTS }

    companion object {
        val HINTS = setOf(
            "Couldn't find that Steam profile. Paste your profile link or 17-digit SteamID.",
            "No games visible. In Steam, set Profile › Privacy › Game details to Public.",
            "Odd answer from PlayStation",
            "No PlayStation token",
            "Your Trakt profile is private. On trakt.tv: Settings › Privacy › turn off Private.",
            "That Trakt user wasn't found. Check the user name.",
        )
    }
}

/** PlayStation said no while signing in (not while reading games). */
class PsnSignInError(val reason: String) : Exception(reason) {
    /**
     * P7-09c F01: only our own fixed wording ever reaches the screen, a notification, the settings store or the phone
     * status. Anything else (a future change passing a server value) falls back to a fixed sentence: fail closed.
     */
    val safeReason: String get() = safe(reason)

    companion object {
        private val FIXED = setOf("no code saved", "code no longer valid", "Sony didn't accept the code")
        private val WITH_CODE = Regex("""(Sony blocked the sign-in \(HTTP \d{3}\), try again later|code not accepted \(HTTP \d{3}\)|Sony refused the sign-in \(HTTP \d{3}\))""")
        fun safe(reason: String): String = if (reason in FIXED || WITH_CODE.matches(reason)) reason else "sign-in not accepted"
    }
}

internal object Psn {
    private const val AUTH = "https://ca.account.sony.com/api/authz/v3/oauth"
    private const val CLIENT_ID = "09515159-7237-4370-9b40-3806e67c0891"
    private const val BASIC = "MDk1MTUxNTktNzIzNy00MzcwLTliNDAtMzgwNmU2N2MwODkxOnVjUGprYTV0bnRCMktxc1A="
    private const val REDIRECT = "com.scee.psxandroid.scecompcall://redirect"
    private const val SCOPE = "psn:mobile.v2.core psn:clientapp"
    // Sony's sign-in server is picky about non-browser clients, so look like the PlayStation app's web view.
    private val SONY_HEADERS = mapOf(
        "User-Agent" to "Mozilla/5.0 (Linux; Android 14; SM-S918B Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.0.0 Mobile Safari/537.36",
        "Accept-Language" to "en-US",
    )
    const val WARN_DAYS = 7

    /**
     * Pulls the code out of whatever was pasted: the bare code, the code in quotes, or the whole
     * {"npsso":"…"} page. Returns null when it doesn't look like a code (it is 64 letters/digits).
     */
    fun cleanCode(pasted: String): String? {
        val t = pasted.trim()
        val inJson = Regex("\"npsso\"\\s*:\\s*\"([^\"]+)\"").find(t)?.groupValues?.get(1)
        val code = (inJson ?: t.trim('"', '\'', '{', '}', ' ')).trim()
        return code.takeIf { Regex("[A-Za-z0-9]{40,100}").matches(it) }
    }

    private fun tokenRequest(form: String) = Http.request(
        "$AUTH/token", "POST", SONY_HEADERS + ("Authorization" to "Basic $BASIC"), form, "application/x-www-form-urlencoded",
    )

    private suspend fun token(c: Context): String {
        val s = c.repo.prefs.secrets.get()
        if (s.psnAccess.isNotBlank() && System.currentTimeMillis() < s.psnAccessExp - 60_000) return s.psnAccess
        val refreshAlive = s.psnRefreshExp == 0L || System.currentTimeMillis() < s.psnRefreshExp
        if (s.psnRefresh.isNotBlank() && refreshAlive) {
            val r = tokenRequest(Http.form("refresh_token" to s.psnRefresh, "grant_type" to "refresh_token", "scope" to SCOPE, "token_format" to "jwt"))
            if (r.code == 200) return save(c, r.body)
        }
        if (s.psnRefresh.isNotBlank()) c.repo.prefs.secrets.dropPsnTokens()
        if (s.psnNpsso.isBlank()) throw PsnSignInError("no code saved")
        // Exchange the npsso code for a one-time code, then for tokens.
        val auth = Http.request(
            "$AUTH/authorize?access_type=offline&client_id=$CLIENT_ID&redirect_uri=${Http.enc(REDIRECT)}&response_type=code&scope=${Http.enc(SCOPE)}",
            headers = SONY_HEADERS + ("Cookie" to "npsso=${s.psnNpsso}"), followRedirects = false,
        )
        val location = auth.headers.entries.firstOrNull { it.key.equals("Location", true) }?.value?.firstOrNull() ?: ""
        val code = Regex("[?&]code=([^&]+)").find(location)?.groupValues?.get(1)
        if (code == null) {
            val err = Regex("[?&]error=([^&]+)").find(location)?.groupValues?.get(1)
            throw PsnSignInError(
                when {
                    err == "login_required" -> "code no longer valid"
                    err != null -> "Sony didn't accept the code"  // P7-09c F01: Sony's own error value is never shown or saved
                    auth.code == 403 || auth.code == 429 -> "Sony blocked the sign-in (HTTP ${auth.code}), try again later"
                    else -> "code not accepted (HTTP ${auth.code})"
                },
            )
        }
        val r = tokenRequest(Http.form("code" to code, "redirect_uri" to REDIRECT, "grant_type" to "authorization_code", "token_format" to "jwt"))
        if (r.code != 200) throw PsnSignInError("Sony refused the sign-in (HTTP ${r.code})")
        return save(c, r.body)
    }

    private suspend fun save(c: Context, body: String): String {
        val o = Http.json.parseToJsonElement(body).obj ?: throw SyncHint("Odd answer from PlayStation")
        val access = o.str("access_token") ?: throw SyncHint("No PlayStation token")
        val refresh = o.str("refresh_token") ?: c.repo.prefs.secrets.get().psnRefresh
        val now = System.currentTimeMillis()
        val exp = now + (o.long("expires_in") ?: 3600) * 1000
        val refreshExp = o.long("refresh_token_expires_in")?.let { now + it * 1000 }
        c.repo.prefs.secrets.setPsnTokens(access, refresh, exp, refreshExp)
        return access
    }

    /** Tries the saved code right away so a bad paste shows up at once, not hours later. */
    suspend fun check(c: Context): String = withContext(Dispatchers.IO) { runCatching { token(c); "Connected ✓" } }
        .getOrElse { e -> checkText(e) }

    /** P7-09c F01: the check result is fixed wording in every branch; no error text from Sony or the network shows. */
    internal fun checkText(e: Throwable): String = when (e) {
        is PsnSignInError -> "Didn't work: ${e.safeReason}"
        is java.net.UnknownHostException -> "No internet right now"
        is HttpError -> "Didn't work (HTTP ${e.code}). Try again later."
        else -> "Didn't work. Try again later."
    }

    /** Days left before a new code is needed, or null when unknown. */
    fun daysLeft(refreshExp: Long): Int? =
        if (refreshExp <= 0) null else ((refreshExp - System.currentTimeMillis()) / 86_400_000L).toInt().coerceAtLeast(0)

    /** Reminds once a day during the last week, so a fresh code can be pasted before syncing stops. */
    suspend fun warnIfEndingSoon(c: Context) {
        val s = c.repo.prefs.secrets.get()
        val left = daysLeft(s.psnRefreshExp) ?: return
        val today = System.currentTimeMillis() / 86_400_000L
        if (left > WARN_DAYS || s.psnWarnedDay == today) return
        c.repo.prefs.secrets.setPsnWarnedDay(today)
        Notifier.syncProblem(
            c, "PlayStation needs a new code soon",
            if (left == 0) "Your PlayStation sign-in ends today. Open Settings › Connected apps and paste a fresh code (takes a minute)."
            else "Your PlayStation sign-in ends in $left day${if (left == 1) "" else "s"}. Open Settings › Connected apps and paste a fresh code (takes a minute).",
        )
    }

    private fun hours(iso: String?): Double {
        if (iso == null) return 0.0
        val m = Regex("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?").find(iso) ?: return 0.0
        val (d, h, mi, s) = m.destructured
        return (d.toDoubleOrNull() ?: 0.0) * 24 + (h.toDoubleOrNull() ?: 0.0) + (mi.toDoubleOrNull() ?: 0.0) / 60 + (s.toDoubleOrNull() ?: 0.0) / 3600
    }

    suspend fun sync(c: Context): String {
        val t = token(c)
        val h = mapOf("Authorization" to "Bearer $t")
        data class G(val id: String, val name: String, val hours: Double)
        val games = mutableListOf<G>()
        var offset = 0
        while (offset < 1000) {
            val o = Http.getJson("https://m.np.playstation.com/api/gamelist/v2/users/me/titles?categories=ps4_game,ps5_native_game&limit=200&offset=$offset", h).obj
            val page = o?.a("titles")?.mapNotNull { it.obj } ?: break
            page.forEach { g -> games += G(g.str("titleId") ?: return@forEach, g.str("name") ?: return@forEach, hours(g.str("playDuration"))) }
            val total = o.int("totalItemCount") ?: 0
            offset += 200
            if (page.isEmpty() || offset >= total) break
        }
        val trophies = runCatching {
            Http.getJson("https://m.np.playstation.com/api/trophy/v1/users/me/trophyTitles?limit=800", h).obj?.a("trophyTitles")
                ?.mapNotNull { it.obj }?.mapNotNull { tt -> (tt.str("trophyTitleName") ?: return@mapNotNull null) to (tt.int("progress") ?: 0) }
        }.getOrNull() ?: emptyList()
        SyncCache.put(c, "psn", games.sortedByDescending { it.hours }.map { Remote("psn", it.id, it.name, "${it.hours.toInt()}h") })
        var updated = 0
        for ((item, g) in Sync.pair(c, "psn", Sync.candidates(c, MediaType.GAME), games, { it.id }, { listOf(it.name) })) {
            var next = item
            if (g.hours > item.hoursPlayed + 0.05) next = next.copy(hoursPlayed = g.hours)
            Match.best(g.name, trophies, 0.8) { listOf(it.first) }?.second?.let { pct -> if (pct != item.achievementPct) next = next.copy(achievementPct = pct) }
            if (next != item) {
                val d = (next.hoursPlayed - item.hoursPlayed).coerceAtLeast(0.0)
                c.repo.recordSync(item, next, (d * 60).toInt(), d)
                updated++
            }
        }
        return "${games.size} PlayStation games · $updated updated"
    }
}

// ------------------------------------------------------------------------------------------------
// Trakt: Nuvio logs what you watch there. Uses your own free Trakt app (client ID + secret).
// ------------------------------------------------------------------------------------------------

object Trakt {
    private const val API = "https://api.trakt.tv"

    // Trakt stopped giving new apps a Client Secret (2026-10). The device sign-in works without
    // one; only apps made before then still have a secret, which we keep sending.
    private fun kotlinx.serialization.json.JsonObjectBuilder.secret(v: String) { if (v.isNotBlank()) put("client_secret", v) }

    data class DeviceCode(val deviceCode: String, val userCode: String, val url: String, val interval: Int, val expiresIn: Int)

    suspend fun startDevice(c: Context): DeviceCode = withContext(Dispatchers.IO) {
        val s = c.repo.prefs.secrets.get()
        val r = Http.postJson("$API/oauth/device/code", buildJsonObject { put("client_id", s.traktClientId) }.toString())
        if (r.code !in 200..299) throw HttpError(r.code, r.body)
        val o = Http.json.parseToJsonElement(r.body).obj!!
        DeviceCode(o.str("device_code")!!, o.str("user_code")!!, o.str("verification_url") ?: "https://trakt.tv/activate", o.int("interval") ?: 5, o.int("expires_in") ?: 600)
    }

    /** Returns true when connected, false while still waiting; throws when it failed or expired. */
    suspend fun pollDevice(c: Context, code: DeviceCode): Boolean = withContext(Dispatchers.IO) {
        val s = c.repo.prefs.secrets.get()
        val body = buildJsonObject { put("code", code.deviceCode); put("client_id", s.traktClientId); secret(s.traktSecret) }.toString()
        val r = Http.postJson("$API/oauth/device/token", body)
        when (r.code) {
            200 -> { saveTokens(c, r.body); true }
            400, 429 -> false
            else -> throw HttpError(r.code, r.body)
        }
    }

    private suspend fun saveTokens(c: Context, body: String) {
        val o = Http.json.parseToJsonElement(body).obj!!
        val exp = System.currentTimeMillis() + (o.long("expires_in") ?: 86400) * 1000
        c.repo.prefs.secrets.setTraktTokens(o.str("access_token")!!, o.str("refresh_token") ?: "", exp)
    }

    private suspend fun access(c: Context): String {
        val s = c.repo.prefs.secrets.get()
        if (System.currentTimeMillis() < s.traktExpires - 3600_000 || s.traktRefresh.isBlank()) return s.traktAccess
        val body = buildJsonObject {
            put("refresh_token", s.traktRefresh); put("client_id", s.traktClientId); secret(s.traktSecret)
            put("redirect_uri", "urn:ietf:wg:oauth:2.0:oob"); put("grant_type", "refresh_token")
        }.toString()
        val r = Http.postJson("$API/oauth/token", body)
        if (r.code != 200) throw HttpError(401, r.body)
        saveTokens(c, r.body)
        return c.repo.prefs.secrets.get().traktAccess
    }

    suspend fun sync(c: Context): String {
        val s = c.repo.prefs.secrets.get()
        val base = mapOf("trakt-api-version" to "2", "trakt-api-key" to s.traktClientId)
        // Signed in: read your own history. Otherwise read the public profile by user name, which
        // needs only the Client ID and doesn't take one of the free account's app connections.
        val shows = if (s.traktAccess.isNotBlank()) {
            Http.getJson("$API/sync/watched/shows", base + ("Authorization" to "Bearer ${access(c)}")).arr
        } else {
            val r = Http.request("$API/users/${Http.enc(s.traktUser)}/watched/shows", headers = base)
            if (r.code == 401 || r.code == 403) throw SyncHint("Your Trakt profile is private. On trakt.tv: Settings › Privacy › turn off Private.")
            if (r.code == 404) throw SyncHint("That Trakt user wasn't found. Check the user name.")
            if (r.code !in 200..299) throw HttpError(r.code, r.body)
            Http.json.parseToJsonElement(r.body.ifBlank { "[]" }).arr
        } ?: return "Nothing watched yet"
        data class W(val id: String, val title: String, val season: Int, val episode: Int)
        val list = shows.mapNotNull { e ->
            val o = e.obj ?: return@mapNotNull null
            val show = o.o("show") ?: return@mapNotNull null
            val id = show.o("ids")?.int("trakt")?.toString() ?: return@mapNotNull null
            val seasons = o.a("seasons")?.mapNotNull { it.obj }?.filter { (it.int("number") ?: 0) > 0 } ?: emptyList()
            val top = seasons.maxByOrNull { it.int("number") ?: 0 } ?: return@mapNotNull null
            val ep = top.a("episodes")?.mapNotNull { it.obj }?.filter { (it.int("plays") ?: 0) > 0 }?.maxOfOrNull { it.int("number") ?: 0 } ?: 0
            W(id, show.str("title") ?: return@mapNotNull null, top.int("number") ?: 1, ep)
        }
        SyncCache.put(c, "trakt", list.map { Remote("trakt", it.id, it.title, "S${it.season} E${it.episode}") })
        val items = Sync.candidates(c, MediaType.SERIES, MediaType.ANIME).filter { it.linkSource == null || it.linkSource == "trakt" }
        var updated = 0
        for ((item, w) in Sync.pair(c, "trakt", items, list, { it.id }, { listOf(it.title) })) {
            val ahead = w.season > item.season || (w.season == item.season && w.episode > item.episode)
            if (ahead) {
                val d = if (w.season == item.season) w.episode - item.episode else w.episode.coerceAtLeast(1)
                c.repo.recordSync(item, item.copy(season = w.season, episode = w.episode), d * (item.episodeMinutes ?: item.type.defaultMinutes), d.toDouble())
                updated++
            }
        }
        return "${list.size} shows on Trakt · $updated updated"
    }
}
