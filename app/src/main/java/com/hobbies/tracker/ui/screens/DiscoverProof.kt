package com.hobbies.tracker.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.discovery.Candidate
import com.hobbies.tracker.discovery.DislikeReason
import com.hobbies.tracker.discovery.Discovery
import com.hobbies.tracker.discovery.DiscoverySources
import com.hobbies.tracker.discovery.DiscoveryState
import com.hobbies.tracker.discovery.DiscoveryStore
import com.hobbies.tracker.discovery.Ranked
import com.hobbies.tracker.discovery.Verdict
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.net.HttpFetch
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.Status
import com.hobbies.tracker.ui.components.StatusPill
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * P7-01 proof (Hobbies Test only, Settings › About › Discover (proof)). Reads the owner's list READ ONLY (to leave out
 * what they already have and to learn taste from linked titles), fetches free source answers on Refresh, ranks them on
 * the phone and keeps like / not-for-me feedback in the phone-only file (D271). It never adds, moves or changes a
 * title, a log, the hero or a reward, and sends nothing to an AI (D272 free part). The real app refuses the route.
 */
object DiscoverProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST
    var state by mutableStateOf(DiscoveryState())
    var library by mutableStateOf<List<Item>>(emptyList())
    var koboOn by mutableStateOf(false)
    var category by mutableStateOf(MediaType.ANIME)
    var busy by mutableStateOf(false)
    /** The candidate whose "Not for me" reasons are open. */
    var askingFor by mutableStateOf<String?>(null)
    @Volatile var loads = 0
    @Volatile var refreshes = 0
    private val lock = Mutex()

    private fun store(ctx: Context) = DiscoveryStore(File(ctx.applicationContext.filesDir, DiscoveryStore.FILE))

    /** The saved state and the owner's list (read only) and Kobo switch, for ranking. */
    suspend fun load(ctx: Context) = lock.withLock {
        val app = ctx.applicationContext
        val s = withContext(Dispatchers.IO) { store(app).read() }
        val items = app.repo.snapshotNow().items
        val kobo = app.repo.prefs.get().ui.kobo
        withContext(Dispatchers.Main) {
            state = s; library = items; koboOn = kobo
            if (category !in Discovery.categories(kobo)) category = MediaType.ANIME
        }
        loads++
    }

    /** Fetch every category from its free source; a failed one keeps its last list with the error (AC3). */
    suspend fun refresh(ctx: Context, net: Fetch = HttpFetch) {
        if (!allowed) return
        withContext(Dispatchers.Main) { busy = true }
        try {
            load(ctx)
            lock.withLock {
                val app = ctx.applicationContext
                val answers = DiscoverySources.fetchAll(net, koboOn)
                val tags = runCatching { DiscoverySources.libraryTags(net, library) }.getOrNull()
                val next = withContext(Dispatchers.IO) { store(app).read() }.merged(answers, System.currentTimeMillis(), tags)
                withContext(Dispatchers.IO) { store(app).write(next) }
                withContext(Dispatchers.Main) { state = next }
                refreshes++
            }
        } finally {
            // Review M2/F2: also when the page's scope was cancelled (Back, scrolled away), or the button stays stuck.
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { busy = false }
        }
    }

    suspend fun feedback(ctx: Context, c: Candidate, verdict: Verdict?, reason: DislikeReason? = null) = lock.withLock {
        val app = ctx.applicationContext
        val next = withContext(Dispatchers.IO) { store(app).read() }.withFeedback(c, verdict, reason, System.currentTimeMillis())
        withContext(Dispatchers.IO) { store(app).write(next) }
        withContext(Dispatchers.Main) { state = next; askingFor = null }
    }

    suspend fun clearFeedback(ctx: Context) = lock.withLock {
        val app = ctx.applicationContext
        val next = withContext(Dispatchers.IO) { store(app).read() }.copy(feedback = emptyList())
        withContext(Dispatchers.IO) { store(app).write(next) }
        withContext(Dispatchers.Main) { state = next }
    }

    fun ranked(): Map<MediaType, List<Ranked>> =
        Discovery.rank(state.allCandidates(), library, state.libraryTags, state.feedback, koboOn, state.top)

    fun categoryLabel(t: MediaType) = when (t) {
        MediaType.GAME -> "Games"; MediaType.MANGA -> "Manga"; MediaType.ANIME -> "Anime"
        MediaType.SERIES -> "Series"; MediaType.AUDIOBOOK -> "Audiobooks"; MediaType.EBOOK -> "E-books"
    }

    /** The honest status line of one category (AC3): fresh, offline with the last result, or nothing yet. */
    fun statusLine(t: MediaType): Pair<String, Status> {
        val c = state.categories[t] ?: return "Not fetched yet · tap Refresh" to Status.OFF
        val fmt = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
        return when {
            c.lastError != null && c.fetchedAt > 0 -> "Offline · showing the result of ${fmt.format(java.util.Date(c.fetchedAt))}" to Status.WARN
            c.lastError != null -> "Source didn't answer · nothing to show" to Status.WARN
            else -> "Fresh from ${Discovery.sourceName(c.candidates.firstOrNull()?.source ?: sourceOf(t))} · ${fmt.format(java.util.Date(c.fetchedAt))}" to Status.OK
        }
    }

    private fun sourceOf(t: MediaType) = when (t) {
        MediaType.ANIME, MediaType.MANGA -> "anilist"; MediaType.SERIES -> "tvmaze"; MediaType.GAME -> "steam"
        MediaType.AUDIOBOOK, MediaType.EBOOK -> "openlibrary"
    }
}

/** Settings › About › Discover (proof). */
fun LazyListScope.discoverProofItems() {
    if (!DiscoverProof.allowed) return
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { DiscoverProof.load(ctx) }
        HCard {
            CardTitle("Discover (proof)", "New titles from free sources, ranked on this phone from your list and your feedback. Nothing is added to your lists.")
            val cats = Discovery.categories(DiscoverProof.koboOn)
            ChoiceRow("Category", null, cats.map(DiscoverProof::categoryLabel), cats.indexOf(DiscoverProof.category).coerceAtLeast(0)) {
                DiscoverProof.category = cats[it]; DiscoverProof.askingFor = null
            }
            Spacer(Modifier.height(Space.xs))
            val (line, st) = DiscoverProof.statusLine(DiscoverProof.category)
            StatusPill(line, st)
            Spacer(Modifier.height(Space.xs))
            PrimaryButton(if (DiscoverProof.busy) "Refreshing…" else "Refresh", { scope.launch { DiscoverProof.refresh(ctx) } }, enabled = !DiscoverProof.busy)
        }
    }
    val list = DiscoverProof.ranked()[DiscoverProof.category].orEmpty()
    if (list.isEmpty()) item { HCard { Note(if (DiscoverProof.state.categories[DiscoverProof.category] == null) "Tap Refresh to fetch new titles." else "Nothing new to show here (all hidden, already in your lists, or the source gave nothing).") } }
    list.forEachIndexed { i, r -> item(key = r.candidate.key) { DiscoverRow(i + 1, r) } }
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val fb = DiscoverProof.state.feedback
        HCard {
            Note("Your feedback: ${fb.count { it.verdict == Verdict.LIKE }} liked, ${fb.count { it.verdict == Verdict.DISLIKE }} hidden. Kept only on this phone.")
            if (fb.isNotEmpty()) TextAction("Clear feedback", { scope.launch { DiscoverProof.clearFeedback(ctx) } }, danger = true)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DiscoverRow(rank: Int, r: Ranked) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = r.candidate
    val liked = DiscoverProof.state.feedback.any { it.key == c.key && it.verdict == Verdict.LIKE }
    HCard(Modifier.semantics { contentDescription = "Discover $rank ${c.title} · ${Discovery.ratingLine(c)}" }, padding = androidx.compose.foundation.layout.PaddingValues(Space.s)) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(56.dp, 80.dp).clip(RoundedCornerShape(8.dp)).background(C.Surface2)) {
                c.coverUrl?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(56.dp, 80.dp)) }
            }
            Spacer(Modifier.width(Space.s))
            Column(Modifier.weight(1f)) {
                Text("$rank. ${c.title}" + (c.year?.takeIf { "($it)" !in c.title }?.let { " ($it)" } ?: ""), style = MaterialTheme.typography.titleSmall, color = C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                c.creator?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                r.reasons.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Muted) }
                if (c.tags.isNotEmpty()) Text(c.tags.take(4).joinToString(" · ") { Discovery.label(it) }, style = MaterialTheme.typography.bodySmall, color = C.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(if (liked) "Liked ✓" else "Like", { scope.launch { DiscoverProof.feedback(ctx, c, if (liked) null else Verdict.LIKE) } }, description = "Like ${c.title}")
            TextAction("Not for me", { DiscoverProof.askingFor = if (DiscoverProof.askingFor == c.key) null else c.key }, description = "Not for me: ${c.title}")
        }
        if (DiscoverProof.askingFor == c.key) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xxs)) {
                DislikeReason.entries.forEach { why ->
                    TextAction(why.label, { scope.launch { DiscoverProof.feedback(ctx, c, Verdict.DISLIKE, why) } }, description = "${why.label}: ${c.title}")
                }
            }
        }
    }
}
