package com.hobbies.tracker.discovery

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.DupHit
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.QuickAddRules
import com.hobbies.tracker.data.QuickDest
import com.hobbies.tracker.data.Repository
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.HttpFetch
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.components.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * P7-01 (design reports/P7-01-02_design.md, D270-D273, D272 B): the Discover page's controller, in every build.
 * Reads the owner's list READ ONLY (to leave out what they have and to learn taste), fetches the free sources on
 * Refresh (and once a day in the background, real app only, once Discover was used), ranks on the phone and keeps
 * like / not-for-me feedback in the phone-only file (D271). The only write to the library is the owner's confirmed
 * "Add to Someday", through the normal Quick Add save ([Repository.quickAdd]): never Up next, never a current pick.
 */
object Discover {
    var state by mutableStateOf(DiscoveryState())
    var library by mutableStateOf<List<Item>>(emptyList())
    var koboOn by mutableStateOf(false)
    var category by mutableStateOf(MediaType.ANIME)
    var busy by mutableStateOf(false)
    /** The candidate whose "Not for me" reasons are open. */
    var askingFor by mutableStateOf<String?>(null)
    /** The candidate whose "Add to Someday" preview is open. */
    var adding by mutableStateOf<Candidate?>(null)
    /** AI answers shown on this run, by candidate key (memory only; asked again only by a new tap). */
    var aiAnswers by mutableStateOf<Map<String, AiAnswer>>(emptyMap())
    var aiBusy by mutableStateOf<String?>(null)
    /** The last Someday add's message, shown once. */
    var message by mutableStateOf<String?>(null)
    /** An "Add to Someday" is being saved: the preview's button waits (review F2: one save per tap). */
    var addBusy by mutableStateOf(false)
    @Volatile var loads = 0
    @Volatile var refreshes = 0
    @Volatile var aiTaps = 0
    private val lock = Mutex()

    fun store(ctx: Context) = DiscoveryStore(File(ctx.applicationContext.filesDir, DiscoveryStore.FILE))

    /** The saved state and the owner's list (read only) and Kobo switch, for ranking. */
    suspend fun load(ctx: Context) = lock.withLock {
        val app = ctx.applicationContext
        val s = withContext(Dispatchers.IO) { store(app).read() }
        val items = app.repo.allItemsOnce()
        val kobo = app.repo.prefs.get().ui.kobo
        withContext(Dispatchers.Main) {
            state = s; library = items; koboOn = kobo
            if (category !in Discovery.categories(kobo)) category = MediaType.ANIME
        }
        loads++
    }

    /** Fetch every category from its free source; a failed one keeps its last list with the error (AC3). */
    suspend fun refresh(ctx: Context, net: Fetch = HttpFetch) {
        withContext(Dispatchers.Main) { busy = true }
        try {
            load(ctx)
            val next = fetchAndSave(ctx.applicationContext, net, koboOn, library)
            withContext(Dispatchers.Main) { state = next }
            refreshes++
        } finally {
            // Also when the page's scope was cancelled (Back, scrolled away), or the button stays stuck.
            withContext(NonCancellable + Dispatchers.Main) { busy = false }
        }
    }

    /**
     * Review F4: the network part runs OUTSIDE the lock, so a Like or Not-for-me tap never waits for a slow source; only
     * the re-read, merge and write are locked (feedback given meanwhile is kept, it is read again from the file).
     */
    private suspend fun fetchAndSave(app: Context, net: Fetch, kobo: Boolean, items: List<Item>): DiscoveryState {
        val answers = DiscoverySources.fetchAll(net, kobo)
        val tags = try { DiscoverySources.libraryTags(net, items) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        return lock.withLock {
            val next = withContext(Dispatchers.IO) { store(app).read() }.merged(answers, System.currentTimeMillis(), tags)
            save(app, next)
            next
        }
    }

    /**
     * Review B3: a failed write (storage full) never crashes the page: the list stays on screen and an honest line says
     * it could not be kept. The file keeps its last good content (atomic write).
     */
    private suspend fun save(app: Context, s: DiscoveryState): Boolean {
        val ok = try { withContext(Dispatchers.IO) { store(app).write(s) }; true } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
        if (!ok) withContext(Dispatchers.Main) { message = "Couldn't save on this phone (is the storage full?). It will be lost when the app closes." }
        return ok
    }

    /**
     * The daily background refresh (D273; real app only, free sources only). Only when Discover was used once (there is
     * a saved list): nobody's linked ids leave the phone for a page they never opened. Returns true when it fetched.
     */
    suspend fun refreshInBackground(ctx: Context, net: Fetch = HttpFetch): Boolean {
        val app = ctx.applicationContext
        if (!backgroundAllowed(withContext(Dispatchers.IO) { store(app).read() })) return false
        val items = app.repo.allItemsOnce()
        val kobo = app.repo.prefs.get().ui.kobo
        val next = fetchAndSave(app, net, kobo, items)
        withContext(Dispatchers.Main) { state = next }
        return true
    }

    /**
     * The background refresh runs only once the owner used Discover (a list was fetched by hand at least once) and while
     * the owner's "Refresh once a day" switch is on (review F8: an opt-out; G23).
     */
    fun backgroundAllowed(s: DiscoveryState): Boolean = s.daily && s.categories.isNotEmpty()

    /** Review F8: the daily refresh switch (on by default once Discover was used). */
    suspend fun setDaily(ctx: Context, on: Boolean) = lock.withLock {
        val app = ctx.applicationContext
        val next = withContext(Dispatchers.IO) { store(app).read() }.copy(daily = on)
        save(app, next)
        withContext(Dispatchers.Main) { state = next }
    }

    suspend fun feedback(ctx: Context, c: Candidate, verdict: Verdict?, reason: DislikeReason? = null) = lock.withLock {
        val app = ctx.applicationContext
        val next = withContext(Dispatchers.IO) { store(app).read() }.withFeedback(c, verdict, reason, System.currentTimeMillis())
        save(app, next)
        withContext(Dispatchers.Main) { state = next; askingFor = null }
    }

    suspend fun clearFeedback(ctx: Context) = lock.withLock {
        val app = ctx.applicationContext
        val next = withContext(Dispatchers.IO) { store(app).read() }.copy(feedback = emptyList())
        save(app, next)
        withContext(Dispatchers.Main) { state = next }
    }

    /** D273: [s] with the list size [n], kept within 5-20. */
    fun sized(s: DiscoveryState, n: Int) = s.copy(top = n.coerceIn(Discovery.TOP_RANGE))

    /** D273: the list size, 5-20 (default 10). */
    suspend fun setTop(ctx: Context, n: Int) = lock.withLock {
        val app = ctx.applicationContext
        val next = sized(withContext(Dispatchers.IO) { store(app).read() }, n)
        save(app, next)
        withContext(Dispatchers.Main) { state = next }
    }

    fun ranked(): Map<MediaType, List<Ranked>> =
        Discovery.rank(state.allCandidates(), library, state.libraryTags, state.feedback, koboOn, state.top)

    // ---------- Add to Someday (AC5) ----------

    /** The moment a discovered title goes to (its Someday list there). */
    fun momentOf(c: Candidate) = QuickAddRules.momentFor(c.category)

    /** The title info a Someday add carries: only what the source gave (its own id, cover, maker, year, length). */
    fun meta(c: Candidate) = MetaResult(
        title = c.title, source = c.source, externalId = c.sourceId, coverUrl = c.coverUrl, creator = c.creator,
        year = c.year?.toString(),
        totalChapters = c.length.takeIf { c.category == MediaType.MANGA },
        seasonEpisodes = c.length?.takeIf { c.category == MediaType.ANIME }?.let { listOf(it) },
    )

    /** Titles already in the library that look like [c] (shown in the preview; "Add anyway" confirms exactly these). */
    fun duplicates(c: Candidate, items: List<Item>): List<DupHit> = QuickAddRules.duplicates(items, c.title, meta(c))

    /** The one save "Add to Someday" makes: Someday only, with the duplicates the owner confirmed. */
    fun somedaySave(c: Candidate, ackedDuplicates: List<DupHit>) = QuickAddRules.Save(
        title = c.title.trim().take(200), type = c.category, moment = momentOf(c), dest = QuickDest.SOMEDAY, meta = meta(c),
        ackIds = ackedDuplicates.map { it.id }.toSet(),
    )

    /**
     * The owner confirmed the preview. Returns the plain outcome line, or null when another add is already being saved
     * (review F2: a double tap saves once and keeps the first answer). Runs to the end even if the page is left (F3).
     */
    suspend fun addToSomeday(ctx: Context, c: Candidate, ackedDuplicates: List<DupHit>): String? {
        val app = ctx.applicationContext
        // The check-and-set and the save run in one non-cancellable block (fix check N1): leaving the page at the wrong
        // moment can never leave the button stuck on "Adding…".
        return withContext(NonCancellable) {
            val mine = withContext(Dispatchers.Main) { if (addBusy) false else { addBusy = true; true } }
            if (!mine) return@withContext null
            try {
                val r = app.repo.quickAdd(listOf(somedaySave(c, ackedDuplicates)))
                val line = when (r) {
                    is Repository.QuickResult.Added -> "Added to your ${momentOf(c).label} Someday list. It won't become a pick by itself."
                    is Repository.QuickResult.NewDuplicate -> "Not added: your list changed meanwhile. Open it again to check."
                    Repository.QuickResult.Busy -> "Not added: a backup is being restored. Try again in a moment."
                }
                runCatching { load(app) }
                withContext(Dispatchers.Main) { message = line; adding = null }
                line
            } finally {
                withContext(Dispatchers.Main) { addBusy = false }
            }
        }
    }

    // ---------- AI on tap (D272 B) ----------

    /** The owner's "Ask AI why" tap. Only the fixed payload goes to [ai]; nothing at all leaves the phone in the real app today. */
    suspend fun askAi(c: Candidate, ai: DiscoverAi = DiscoverAi.current): AiAnswer {
        withContext(Dispatchers.Main) { aiBusy = c.key }
        aiTaps++
        return try {
            val a = runCatching { ai.explain(DiscoverAi.payload(c, state.feedback)) }.getOrElse { AiAnswer.Unavailable("The AI helper didn't answer. Nothing was added to your list.") }
            withContext(Dispatchers.Main) { aiAnswers = aiAnswers + (c.key to a) }
            a
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { aiBusy = null }
        }
    }

    fun categoryLabel(t: MediaType) = when (t) {
        MediaType.GAME -> "Games"; MediaType.MANGA -> "Manga"; MediaType.ANIME -> "Anime"
        MediaType.SERIES -> "Series"; MediaType.AUDIOBOOK -> "Audiobooks"; MediaType.EBOOK -> "E-books"
    }

    /** The honest status line of one category (AC3): fresh, offline with the last result, or nothing yet. */
    fun statusLine(t: MediaType): Pair<String, Status> {
        val c = state.categories[t] ?: return "Not fetched yet · tap Refresh" to Status.OFF
        return when {
            c.lastError != null && c.fetchedAt > 0 -> "Offline · showing the result of ${whenText(c.fetchedAt)}" to Status.WARN
            c.lastError != null -> "Source didn't answer · nothing to show" to Status.WARN
            else -> "Fresh from ${Discovery.sourceName(c.candidates.firstOrNull()?.source ?: sourceOf(t))} · ${whenText(c.fetchedAt)}" to Status.OK
        }
    }

    /** Review F5: the time for today's result, the date and time for an older one. */
    fun whenText(at: Long, now: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        val t = java.time.Instant.ofEpochMilli(at).atZone(zone)
        val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(at))
        return if (t.toLocalDate() == java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) time
        else java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(at)) + " " + time
    }

    private fun sourceOf(t: MediaType) = when (t) {
        MediaType.ANIME, MediaType.MANGA -> "anilist"; MediaType.SERIES -> "tvmaze"; MediaType.GAME -> "steam"
        MediaType.AUDIOBOOK, MediaType.EBOOK -> "openlibrary"
    }

    /** Test hooks: forget the screen's memory (the file is handled by the caller). */
    fun resetMemory() {
        state = DiscoveryState(); askingFor = null; adding = null; aiAnswers = emptyMap(); message = null; category = MediaType.ANIME; addBusy = false
    }

    val isTest: Boolean get() = BuildConfig.IS_TEST

    /** True when this build has an AI helper that can answer (Hobbies Test's free mock; the real app once G07 allows). */
    val aiAvailable: Boolean get() = DiscoverAi.current !== DiscoverAi.Off
}
