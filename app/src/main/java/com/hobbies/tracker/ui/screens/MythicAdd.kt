package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.net.Metadata
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.AppState
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Restyle (D905): the pure rules of "Add a title" in a new skin (unit-tested). You type first; it searches every kind at
 * once and picks the moment for each result itself (anime and series go to Bedtime, manga to Quick moments, books to In the
 * car, games to the Steam Deck), while a kind that fits the moment you came from keeps that moment. Switched-off moments are
 * never picked.
 */
internal object MythicAddRules {
    /** The searches behind "Everything": one per online source (books and games each have one for two moments). */
    val SEARCHES = listOf(MediaType.ANIME, MediaType.MANGA, MediaType.SERIES, MediaType.AUDIOBOOK, MediaType.GAME)

    /** The optional kind filter: label and the search it runs (null = everything). */
    val KINDS: List<Pair<String, MediaType?>> = listOf("Everything" to null, "Anime" to MediaType.ANIME, "Manga" to MediaType.MANGA,
        "Series" to MediaType.SERIES, "Books" to MediaType.AUDIOBOOK, "Games" to MediaType.GAME)

    /** Where a result of search [type] can go: a moment and the kind it becomes there (a book: audiobook or e-book). */
    fun choices(type: MediaType, off: Set<Moment>): List<Pair<Moment, MediaType>> {
        val all = when (type) {
            MediaType.AUDIOBOOK, MediaType.EBOOK -> listOf(Moment.CAR to MediaType.AUDIOBOOK, Moment.KOBO to MediaType.EBOOK)
            MediaType.GAME -> listOf(Moment.DECK to MediaType.GAME, Moment.BIG_SCREEN to MediaType.GAME)
            MediaType.MANGA -> listOf(Moment.QUICK to MediaType.MANGA)
            MediaType.ANIME -> listOf(Moment.BEDTIME to MediaType.ANIME)
            MediaType.SERIES -> listOf(Moment.BEDTIME to MediaType.SERIES)
        }
        // A switched-off moment is never offered; if every one is off, the first stays (it then waits on Someday, P4-03).
        return all.filter { it.first !in off }.ifEmpty { all.take(1) }
    }

    /** The moment picked for a result of search [type]: the moment you came from when it fits, else the first choice. */
    fun pick(type: MediaType, from: Moment, off: Set<Moment>): Pair<Moment, MediaType> {
        val c = choices(type, off)
        return c.firstOrNull { it.first == from } ?: c.first()
    }

    /** The searches to run: the kind filter, or everything with the kinds of the moment you came from first. */
    fun searches(kind: MediaType?, from: Moment): List<MediaType> {
        if (kind != null) return listOf(kind)
        val first = SEARCHES.filter { s -> choices(s, emptySet()).any { it.first == from } }
        return first + (SEARCHES - first.toSet())
    }

    /** The last [max] titles added, newest first (the empty Add page shows them so nothing is added twice). */
    fun recent(items: List<com.hobbies.tracker.data.Item>, max: Int = 4): List<com.hobbies.tracker.data.Item> =
        items.sortedByDescending { it.addedAt }.take(max)

    /** The banner's first line, from what was really saved. */
    fun addedLine(m: Moment, status: com.hobbies.tracker.data.Status?, someday: Boolean): String = when {
        someday -> "Added, waiting on Someday"
        status == com.hobbies.tracker.data.Status.ACTIVE -> "Added as your ${m.label} pick"
        else -> "Added to ${m.label}, up next"
    }

    /** One list from several searches: the best match of each kind first, then the second of each, and so on. */
    fun <T> merge(lists: List<List<T>>, max: Int = 24): List<T> {
        val out = mutableListOf<T>()
        var i = 0
        while (out.size < max && lists.any { i < it.size }) { lists.forEach { if (i < it.size && out.size < max) out += it[i] }; i++ }
        return out
    }

    /** "Goes to Bedtime" (or "Saved for Someday" when that moment is off). */
    fun goesTo(m: Moment, off: Set<Moment>): String = if (m in off) "Waits on Someday (${m.label} is off)" else "Goes to ${m.label}"
}

/** One search result with the search kind it came from. */
private data class AddHit(val r: MetaResult, val type: MediaType)

/** What was just added (for its banner: start now, Someday, Undo). */
private data class JustAdded(val id: Long, val title: String, val moment: Moment, val status: com.hobbies.tracker.data.Status?, val someday: Boolean, val moOff: Boolean, val restoreGen: Long, val key: String?)

/** The key of one search hit (also its list key; review: a source that sends the same id twice must not crash the list). */
private fun hitKey(h: AddHit) = h.type.name + "|" + h.r.source + "|" + (h.r.externalId ?: h.r.title)

/**
 * Restyle (D905): "Add a title" in a new skin. The search line comes first and searches every kind at once; each result
 * says where it goes ("Goes to Bedtime · change") and has one + button. After adding, a quiet banner offers Start it now,
 * Someday and Undo. "Not found? Add by hand" and "Paste a list" sit at the bottom. Every save is the current look's own
 * (the same repository calls: add, make current, move to Someday, delete the title just added).
 */
@Composable
internal fun MythicAddBody(initialMoment: Moment, state: AppState, onBack: () -> Unit, onBulk: (Moment) -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    val settings by repo.prefs.flow.collectAsState(initial = Settings())
    val off = settings.ui.offMoments
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<MediaType?>(null) }
    var hits by remember { mutableStateOf<List<AddHit>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var added by remember { mutableStateOf<JustAdded?>(null) }
    var busy by remember { mutableStateOf(false) }
    // The last titles added (read only), shown while the search is empty; refreshed after each add or undo.
    // Bumped after each add and each Undo has finished saving, so the list never shows a title that is gone.
    var saves by remember { mutableStateOf(0) }
    // The hits added on this page (by key): their + stays a check, so the same hit is never added twice.
    val addedKeys = remember { androidx.compose.runtime.mutableStateListOf<String>() }
    val recent by androidx.compose.runtime.produceState(emptyList<com.hobbies.tracker.data.Item>(), saves) {
        value = runCatching { MythicAddRules.recent(repo.allItemsOnce()) }.getOrDefault(emptyList())
    }
    // A result's moment, when changed by hand ("change"): keyed by the result.
    val chosen = remember { mutableStateMapOf<MetaResult, Pair<Moment, MediaType>>() }

    fun search(debounce: Boolean) {
        job?.cancel()
        if (query.isBlank()) { hits = emptyList(); searched = false; loading = false; return }
        val q = query; val k = kind
        job = scope.launch {
            if (debounce) delay(450)
            loading = true
            val key = repo.prefs.secrets.get().rawgKey
            val lists = coroutineScope {
                MythicAddRules.searches(k, initialMoment).map { s -> async { runCatching { Metadata.search(q, s, key) }.getOrDefault(emptyList()).map { AddHit(it, s) } } }.awaitAll()
            }
            hits = MythicAddRules.merge(lists).distinctBy { hitKey(it) }
            loading = false; searched = true
        }
    }

    fun add(r: MetaResult?, target: Pair<Moment, MediaType>, key: String? = null) {
        if (busy) return
        val title = r?.title ?: query.trim()
        if (title.isBlank()) return
        busy = true
        scope.launch {
            try {
                val gen = com.hobbies.tracker.backup.RestoreGuard.generation
                val full = r?.let { runCatching { Metadata.details(it) }.getOrDefault(it) }
                val id = repo.add(title, target.second, target.first, full)
                if (id > 0) {
                    // Review: the banner says what was really saved (current pick, up next, or Someday while the moment is off).
                    val saved = repo.get(id)
                    added = JustAdded(id, title, target.first, saved?.status, saved?.shelf == com.hobbies.tracker.data.Shelf.SOMEDAY, target.first in off, gen, key)
                    key?.let { if (it !in addedKeys) addedKeys += it }
                    saves++
                    state.toast("${target.first.emoji} Added $title")
                }
            } finally { busy = false }
        }
    }

    MythicPage("Add a title", onBack) { top ->
        val t = LocalMythic.current
        Column(Modifier.fillMaxSize().padding(top = top).imePadding()) {
            Column(Modifier.padding(horizontal = Mythic.SIDE.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(Modifier.height(4.dp))
                SearchField(query, { query = it; search(true) }, "Search any title", false, null)
                // The kind is optional: Everything by default.
                Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MythicAddRules.KINDS.forEach { (label, k) ->
                        val on = kind == k
                        Text(label, color = if (on) t.onAccent else t.text, style = Mythic.label,
                            modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(if (on) t.accent else t.surface.copy(alpha = 0.8f))
                                .border(1.dp, if (on) t.accent else t.line, RoundedCornerShape(18.dp))
                                .selectable(selected = on, role = Role.RadioButton) { kind = k; search(false) }
                                .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 14.dp, vertical = 11.dp))
                    }
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = Mythic.SIDE.dp, end = Mythic.SIDE.dp, top = 10.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(Mythic.GAP.dp)) {
                added?.let { a ->
                    item(key = "added") {
                        AddedBanner(a,
                            onStart = { scope.launch { repo.makeActive(a.id); if (repo.get(a.id)?.status == com.hobbies.tracker.data.Status.ACTIVE) state.toast("${a.moment.emoji} ${a.title} is your current pick") }; added = null },
                            onSomeday = { scope.launch { if (repo.moveTo(a.id, Place.SOMEDAY) != null) state.toast("✨ ${a.title} saved for Someday") }; added = null },
                            onUndo = { scope.launch {
                                if (repo.undoFreshAdd(a.id, a.title, a.restoreGen)) { a.key?.let { addedKeys.remove(it) }; state.toast("Removed ${a.title}") }
                                else state.toast("Couldn't undo: ${a.title} has changed since you added it")
                                saves++
                            }; added = null })
                    }
                }
                if (query.isBlank()) {
                    // Restyle polish: a calm panel and the last titles added (so nothing is added twice) fill the empty page.
                    item(key = "hint") {
                        MythicEmpty("🔎", "Find a title", "Anime, manga, series, books and games are searched at once, and each one goes to its own moment.", Modifier.padding(top = 4.dp))
                    }
                    if (recent.isNotEmpty()) item(key = "recentLabel") {
                        Text("RECENTLY ADDED", color = t.muted, style = Mythic.eyebrow, modifier = Modifier.padding(start = 4.dp, top = 10.dp))
                    }
                    items(recent, key = { "recent" + it.id }) { i -> RecentRow(i) }
                } else if (!loading) item(key = "count") {
                    Text(if (hits.isEmpty() && searched) "No matches found online." else if (kind == null) "Everything that matches, any kind" else "Only ${MythicAddRules.KINDS.first { it.second == kind }.first.lowercase()}",
                        color = t.muted, style = Mythic.small, modifier = Modifier.padding(horizontal = 4.dp))
                }
                if (loading) item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp, color = t.accent) }
                }
                items(hits, key = { hitKey(it) }) { h ->
                    val target = chosen[h.r] ?: MythicAddRules.pick(h.type, initialMoment, off)
                    val k = hitKey(h)
                    // Review: the hit just added shows a check, so a second tap can't add it twice.
                    HitRow(h, target, MythicAddRules.choices(h.type, off), off, enabled = !busy, done = k in addedKeys, onChange = { chosen[h.r] = it }, onAdd = { add(h.r, target, k) })
                }
            }
            // Not found? Add it by hand, or paste a whole list.
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Mythic.SIDE.dp, vertical = 6.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                if (query.isNotBlank()) {
                    val byHand = MythicAddRules.pick(kind ?: initialMoment.defaultType, initialMoment, off)
                    LinkText("Add \"${query.trim().take(24)}\" by hand") { add(null, byHand) }
                    Text("·", color = t.muted, style = Mythic.small)
                }
                LinkText("Paste a list") { onBulk(initialMoment) }
            }
        }
    }
}

@Composable
private fun LinkText(label: String, onClick: () -> Unit) {
    val t = LocalMythic.current
    Text(label, color = t.accent, style = Mythic.small, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 15.dp))
}

@Composable
private fun HitRow(h: AddHit, target: Pair<Moment, MediaType>, choices: List<Pair<Moment, MediaType>>, off: Set<Moment>, enabled: Boolean, done: Boolean, onChange: (Pair<Moment, MediaType>) -> Unit, onAdd: () -> Unit) {
    val t = LocalMythic.current
    var menu by remember { mutableStateOf(false) }
    MythicPanel(Modifier.fillMaxWidth(), padding = PaddingValues(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(56.dp).height(80.dp).clip(RoundedCornerShape(10.dp)).background(Brushes.cover(t, target.first)), contentAlignment = Alignment.Center) {
                Text(target.first.emoji)
                AsyncImage(h.r.coverUrl ?: h.r.bannerUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(h.r.title, color = t.text, style = Mythic.bodyBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(target.second.label, h.r.year?.takeIf { it.isNotBlank() }, h.r.creator?.takeIf { it.isNotBlank() }).joinToString(" · "),
                    color = t.muted, style = Mythic.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box {
                    Text(MythicAddRules.goesTo(target.first, off) + if (choices.size > 1) " · change" else "", color = t.accent, style = Mythic.small,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).let { if (choices.size > 1) it.clickable(role = Role.Button, onClickLabel = "Change the moment") { menu = true } else it }
                            .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically).padding(vertical = 7.dp))
                    DropdownMenu(menu, { menu = false }, containerColor = t.surface) {
                        choices.forEach { c ->
                            DropdownMenuItem(text = { Text("${c.first.emoji} ${c.first.label} (${c.second.label.lowercase()})", color = t.text, style = Mythic.body) },
                                onClick = { menu = false; onChange(c) }, leadingIcon = if (c == target) ({ Icon(Icons.Filled.Check, null, tint = t.accent) }) else null)
                        }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(t.accent.copy(alpha = if (enabled && !done) 1f else 0.45f))
                    .clickable(enabled = enabled && !done, role = Role.Button, onClickLabel = "Add ${h.r.title} to ${target.first.label}", onClick = onAdd)
                    .semantics { contentDescription = if (done) "${h.r.title} added" else "Add ${h.r.title}" },
                contentAlignment = Alignment.Center,
            ) { Icon(if (done) Icons.Filled.Check else Icons.Filled.Add, null, tint = t.onAccent, modifier = Modifier.size(26.dp)) }
        }
    }
}

@Composable
private fun RecentRow(i: com.hobbies.tracker.data.Item) {
    val t = LocalMythic.current
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(36.dp).height(50.dp).clip(RoundedCornerShape(7.dp)).background(Brushes.cover(t, i.moment)), contentAlignment = Alignment.Center) {
            Text(i.moment.emoji, modifier = Modifier.clearAndSetSemantics { })
            AsyncImage(i.coverUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(i.title, color = t.text, style = Mythic.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${i.moment.label} · ${i.type.label}", color = t.muted, style = Mythic.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AddedBanner(a: JustAdded, onStart: () -> Unit, onSomeday: () -> Unit, onUndo: () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(androidx.compose.ui.graphics.Color(0xFF123F35)).border(1.dp, androidx.compose.ui.graphics.Color(0xFF2F7A66), shape)
            .padding(horizontal = 14.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(MythicAddRules.addedLine(a.moment, a.status, a.someday), color = t.text, style = Mythic.bodyBold, modifier = Modifier.padding(top = 4.dp))
        Text(a.title, color = t.muted, style = Mythic.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            // Only the steps that can still change something: a current pick can't start again, a title on Someday or
            // in a switched-off moment can't start or move there again.
            val waiting = a.status == com.hobbies.tracker.data.Status.UP_NEXT && !a.someday
            if (waiting && !a.moOff) LinkText("Start it now", onStart)
            if (waiting) LinkText("Someday", onSomeday)
            LinkText("Undo", onUndo)
        }
    }
}

/** The dim stand-in behind a result's cover while it loads (the moment's colour on the skin's surface). */
private object Brushes {
    fun cover(t: Mythic.Tokens, m: Moment): androidx.compose.ui.graphics.Brush =
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(lerpColor(t.surface, androidx.compose.ui.graphics.Color(m.color), 0.35f), t.surface))
}
