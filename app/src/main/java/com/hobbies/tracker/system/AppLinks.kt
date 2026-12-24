package com.hobbies.tracker.system

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import com.hobbies.tracker.appScope
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.repo
import com.hobbies.tracker.sync.Http
import com.hobbies.tracker.sync.o
import com.hobbies.tracker.sync.obj
import com.hobbies.tracker.sync.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder

/**
 * Opens the app where a hobby happens, as close to "right where you left off" as that app allows.
 *
 * Mihon (manga): its "Recently read" screen. The top entry is the chapter you read last, and one tap
 * on it opens the reader at the exact page. For a manga that isn't your current pick, Mihon searches
 * for its title instead. Mihon has no public link that opens a manga or chapter directly.
 *
 * Nuvio (series and anime): a nuvio://meta link opens the show's own page, where Nuvio's Resume /
 * Play button points at your next episode. The link needs the show's IMDb id, which is looked up
 * once on TVmaze and then remembered. Nuvio has no link that starts one episode directly.
 *
 * When any of this fails, the app is simply opened as before.
 */
object AppLinks {
    const val NUVIO = "com.nuvio.app"
    private val NUVIO_PACKAGES = listOf(NUVIO, "com.nuviodebug.com")
    private const val NUVIO_DOWNLOAD = "https://github.com/NuvioMedia/NuvioMobile/releases/latest"

    // Mihon (and Tachiyomi forks) understand these on their main screen.
    private const val MIHON_RECENTLY_READ = "eu.kanade.tachiyomi.SHOW_RECENTLY_READ"
    private const val MIHON_SEARCH = "eu.kanade.tachiyomi.SEARCH"

    fun nuvioPackage(c: Context): String? = NUVIO_PACKAGES.firstOrNull { Launcher.isInstalled(c, it) }

    /** Opens the external app for this moment, at the active pick when there is one. */
    suspend fun open(c: Context, moment: Moment, item: Item? = null) {
        val pick = item ?: c.repo.activeNow().firstOrNull { it.moment == moment }
        val s = c.repo.prefs.get()
        when (moment) {
            Moment.CAR -> Launcher.open(c, s.listenPackage)
            Moment.QUICK -> openMihon(c, s.mihonPackage, pick)
            Moment.BEDTIME -> openNuvio(c, pick)
            else -> {}
        }
    }

    // ---- Mihon

    fun mihonIntent(c: Context, pkg: String, item: Item?, isCurrent: Boolean = true): Intent? {
        val base = Launcher.launchIntent(c, pkg) ?: return null
        val i = Intent(base).apply {
            categories?.toList()?.forEach { removeCategory(it) }
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return if (item != null && !isCurrent) i.setAction(MIHON_SEARCH).putExtra("query", item.title)
        else i.setAction(MIHON_RECENTLY_READ)
    }

    private const val MIHON_LIBRARY = "eu.kanade.tachiyomi.SHOW_LIBRARY"

    /**
     * Opens the manga's own page in your Mihon library: Mihon opens on its Library, and the scroll catcher
     * searches it for the title, taps the manga and then its Resume button (D974). Without the scroll catcher, Mihon searches all sources for
     * the title instead. With no manga known, Mihon opens on "Recently read".
     */
    suspend fun openMihon(c: Context, pkg: String, item: Item?) {
        val target = item ?: c.repo.activeNow().firstOrNull { it.moment == Moment.QUICK } ?: c.repo.queued(Moment.QUICK).firstOrNull()
        val base = Launcher.launchIntent(c, pkg)
        val i = when {
            base == null -> null
            target == null -> mihonIntent(c, pkg, null)
            ScrollCatcherService.isEnabled(c) -> {
                MihonOpener.request(pkg, target.title)
                Intent(base).apply {
                    categories?.toList()?.forEach { removeCategory(it) }
                    action = MIHON_LIBRARY
                    // A fresh start, so Mihon is on its Library and not on whatever screen was left open.
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
            }
            else -> mihonIntent(c, pkg, target, isCurrent = false)
        }
        withContext(Dispatchers.Main) {
            if (i == null || runCatching { c.startActivity(i) }.isFailure) { MihonOpener.cancel(); Launcher.open(c, pkg) }
        }
    }

    // ---- P7-03 "Open in Mihon" (D275 A): exact title or a pasted source link; Add / Download stay the owner's taps in Mihon.

    enum class MihonResult { LINK, TITLE, LAUNCHER, MISSING, FAILED }

    /** What [openInMihon] did: the result and the intents it tried, in order (the test hook reads these). */
    data class MihonOpen(val result: MihonResult, val tried: List<Intent>)

    const val MIHON_SITE = "https://mihon.app"

    /**
     * Opens [target] in Mihon: a link as ACTION_SEARCH, else (or when that can't start) the title search, else the plain
     * app. Cancels any pending library-helper request first (design §3, AC4). Main thread. [installed] and [start] are
     * injectable for the Hobbies Test hook only; nothing is stored or logged.
     */
    fun openInMihon(
        c: Context, pkg: String, target: MihonTarget.Target, title: String,
        installed: Boolean = Launcher.isInstalled(c, pkg),
        start: (Intent) -> Boolean = { i -> runCatching { c.startActivity(i) }.isSuccess },
    ): MihonOpen {
        MihonOpener.cancel()
        if (!installed) return MihonOpen(MihonResult.MISSING, emptyList())
        val tried = mutableListOf<Intent>()
        val order = listOfNotNull(target as? MihonTarget.Target.Link, MihonTarget.Target.Title(title))
        for (t in order) {
            val i = MihonTarget.intent(t, pkg)
            tried += i
            if (start(i)) return MihonOpen(if (t is MihonTarget.Target.Link) MihonResult.LINK else MihonResult.TITLE, tried)
        }
        val plain = Launcher.launchIntent(c, pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (plain != null) { tried += plain; if (start(plain)) return MihonOpen(MihonResult.LAUNCHER, tried) }
        return MihonOpen(MihonResult.FAILED, tried)
    }

    // ---- Nuvio

    fun nuvioMetaUri(imdb: String): Uri = Uri.parse("nuvio://meta?type=series&id=${URLEncoder.encode(imdb, "UTF-8")}")

    suspend fun openNuvio(c: Context, item: Item?) {
        val pkg = nuvioPackage(c)
        if (pkg == null) {
            withContext(Dispatchers.Main) {
                Toast.makeText(c, "Nuvio isn't installed. Opening its download page.", Toast.LENGTH_LONG).show()
                runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(NUVIO_DOWNLOAD)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            return
        }
        val imdb = item?.let { withTimeoutOrNull(6_000) { imdbId(c, it) } }
        withContext(Dispatchers.Main) {
            val deep = imdb?.let {
                Intent(Intent.ACTION_VIEW, nuvioMetaUri(it)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (deep == null || runCatching { c.startActivity(deep) }.isFailure) Launcher.open(c, pkg)
        }
    }

    /** The show's IMDb id (tt1234567), from a small cache or from TVmaze. Null when it can't be found. */
    suspend fun imdbId(c: Context, item: Item): String? {
        if (item.type != MediaType.SERIES && item.type != MediaType.ANIME) return null
        val cache = c.getSharedPreferences("nuvio_links", Context.MODE_PRIVATE)
        val key = "imdb_${item.id}"
        cache.getString(key, null)?.split("|", limit = 2)?.let { (id, title) -> if (title == item.title) return id }
        val found = withContext(Dispatchers.IO) {
            runCatching {
                val show = if (item.source == "tvmaze" && !item.externalId.isNullOrBlank())
                    Http.getJson("https://api.tvmaze.com/shows/${item.externalId}").obj
                else
                    Http.getJson("https://api.tvmaze.com/singlesearch/shows?q=${URLEncoder.encode(item.title, "UTF-8")}").obj
                show?.o("externals")?.str("imdb")?.takeIf { it.startsWith("tt") }
            }.getOrNull()
        } ?: return null
        cache.edit().putString(key, "$found|${item.title}").apply()
        return found
    }
}

/**
 * An invisible screen that widgets and shortcuts tap into: it works out the right link
 * (which can need a quick lookup) and then hands over to Listen, Mihon or Nuvio.
 */
class OpenAppActivity : Activity() {
    companion object {
        const val EXTRA_MOMENT = "moment"
        const val EXTRA_ITEM = "item"

        fun intent(c: Context, moment: Moment, itemId: Long? = null): Intent =
            Intent(c, OpenAppActivity::class.java)
                .putExtra(EXTRA_MOMENT, moment.name)
                .apply { itemId?.let { putExtra(EXTRA_ITEM, it) } }
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                // A unique data URI keeps each widget tap separate.
                .setData(Uri.parse("hobbies://open/${moment.name}/${itemId ?: 0}"))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val moment = intent.getStringExtra(EXTRA_MOMENT)?.let { runCatching { Moment.valueOf(it) }.getOrNull() }
        val itemId = intent.getLongExtra(EXTRA_ITEM, 0L)
        if (moment == null) { finish(); return }
        // Stay open (invisible) until the other app is started: Android only lets a visible app open another one.
        applicationContext.appScope.launch {
            try {
                val item = if (itemId > 0) repo.get(itemId) else null
                AppLinks.open(this@OpenAppActivity, moment, item)
            } finally {
                withContext(Dispatchers.Main) { finish() }
            }
        }
    }
}
