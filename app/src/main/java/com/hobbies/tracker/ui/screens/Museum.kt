package com.hobbies.tracker.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.museum.Collections
import com.hobbies.tracker.museum.Galleries
import com.hobbies.tracker.museum.HistoryIndex
import com.hobbies.tracker.museum.JournalExport
import com.hobbies.tracker.museum.Museum
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.story.Story
import com.hobbies.tracker.story.StoryView
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.rpg.CollectionBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * P6-08 (save-free part of P6-08+09; D261, D264 A "list + timeline first, with a walk-in room", D265): the museum. It
 * replaces the Hall of Fame where [Museum.enabled] (both apps since the P6-08+09 switch-on) and READS only what is
 * saved: titles, logs, the hero (runs, encounters, ledger, wardrobe, companions, cards) and the story's spoiler-wall view.
 * It writes, pays, claims and stores nothing; filters and spoiler mode live only on this screen.
 */
object MuseumUi {
    enum class Tab(val label: String) { TROPHIES("Trophies"), JOURNAL("Journal"), GALLERIES("Galleries"), CODEX("Codex"), COLLECTIONS("Collections") }

    enum class Kinds(val label: String, val set: Set<HistoryIndex.Kind>?) {
        ALL("All kinds", null),
        FINISHES("Finishes", setOf(HistoryIndex.Kind.FINISH, HistoryIndex.Kind.REPLAY)),
        ACTIVITY("Activity", setOf(HistoryIndex.Kind.ACTIVITY)),
        BOSSES("Bosses", setOf(HistoryIndex.Kind.BOSS_WIN, HistoryIndex.Kind.CATCH_UP)),
        REWARDS("Rewards", setOf(HistoryIndex.Kind.REWARD, HistoryIndex.Kind.SPEND, HistoryIndex.Kind.ADJUST, HistoryIndex.Kind.CORRECTION)),
    }

    enum class Period(val label: String, val days: Long?) { ALL("All time", null), MONTH("30 days", 30), QUARTER("90 days", 90), YEAR("A year", 365) }

    /** The journal's rows for the chosen filters (pure; rows without a time only in "All time"). */
    fun journal(rows: List<HistoryIndex.Row>, real: Boolean?, kinds: Kinds, period: Period, now: Long): List<HistoryIndex.Row> {
        val from = period.days?.let { now - it * 86_400_000L }
        return HistoryIndex.filter(rows, kinds = kinds.set, real = real).filter { from == null || (it.at != null && it.at >= from) }
    }

    /** Leaving the museum closes the share dialog and the room, so the next visit starts on the lists. */
    fun left() { exporting = false; room = false; scrollTo = -1 }
    var tab by mutableStateOf(Tab.TROPHIES)
    /** The walk-in room (the HD-2D hall and the monuments) instead of the lists. */
    var room by mutableStateOf(false)
    var sort by mutableStateOf(Museum.Sort.NEWEST)
    var family by mutableStateOf<MediaType?>(null)
    var minRating by mutableStateOf<Int?>(null)
    /** Trophy room: only this moment (null = all). */
    var moment by mutableStateOf<com.hobbies.tracker.data.Moment?>(null)
    /** Journal filter: null = everything, true = real activity, false = game events. */
    var real by mutableStateOf<Boolean?>(null)
    /** Journal: which kind of rows, and how far back. */
    var kinds by mutableStateOf(Kinds.ALL)
    var period by mutableStateOf(Period.ALL)
    /** Journal rows loaded so far (kept while the history updates, so "Show more" pages aren't lost). */
    var journalCount by mutableIntStateOf(PAGE)
    var spoilerMode by mutableStateOf(true)
    var codexQuery by mutableStateOf("")
    var exporting by mutableStateOf(false)
    /** Hook: jump the list to this row (one frame; the emulator can't keep up with a fling). */
    var scrollTo by mutableIntStateOf(-1)

    /** Hobbies Test hook counters (what the screen last built and showed). */
    @Volatile var shown = false
    @Volatile var rows = 0
    @Volatile var loaded = 0
    @Volatile var trophies = 0
    @Volatile var favourites = 0
    @Volatile var notRecorded = 0
    @Volatile var realRows = 0
    @Volatile var gameRows = 0
    @Volatile var sets = 0
    @Volatile var complete = 0
    @Volatile var codexFacts = 0
    @Volatile var galleryTiles = 0
    @Volatile var artPending = 0
    @Volatile var goldEarned = 0
    @Volatile var balanced = true
    @Volatile var exportText = ""
    @Volatile var roomShown = false
    /** The tab whose content the screen last composed (proves the switch happened on screen, not only in the hook). */
    @Volatile var tabShown = ""
    @Volatile var shareFile = false
    @Volatile var monuments = 0

    /** The catalog file, read once (a broken file shows no sets instead of breaking the museum). */
    @Volatile private var catalog: List<Collections.Set>? = null
    fun catalog(ctx: android.content.Context): List<Collections.Set> = Collections.shipped.ifEmpty { null } ?: catalog ?: runCatching {
        Collections.sets(Collections.parse(ctx.assets.open(Collections.ASSET).bufferedReader().use { it.readText() }))
    }.getOrElse { emptyList() }.also { catalog = it }
}

private const val PAGE = 100
private val Gold = Color(0xFFFFD98A)
private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.getDefault())
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val dateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

/** What the screen shows, built off the main thread. */
private class MuseumData(
    val items: List<Item>, val hero: RpgState?, val rows: List<HistoryIndex.Row>, val totals: Museum.Totals,
    val sets: List<Collections.Progress>, val galleries: Galleries.All, val story: StoryView?,
    val clock: com.hobbies.tracker.data.DayClock,
)

@Composable
fun MuseumScreen(onBack: () -> Unit, onOpenItem: (Long) -> Unit) {
    val ctx = LocalContext.current
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val heroState by ctx.rpgStore.state.collectAsState()
    val data by produceState<MuseumData?>(null, snap, heroState) {
        val s = snap ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val hero = heroState.takeIf { it.heroClass != null }
            val story = try { Story.visibleStory(ctx) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            // P7-08 (D720): collection progress counts awake titles only, as CollectionBook pays.
            MuseumData(
                s.items, hero, HistoryIndex.build(s.items, s.logs, hero), Museum.totals(s.items, hero),
                Collections.progress(MuseumUi.catalog(ctx), com.hobbies.tracker.importx.Imports.awake(s.items, s.logs), hero), Galleries.build(s.items, hero), story, s.dayClock,
            )
        }
    }
    val d = data
    LaunchedEffect(d) {
        if (d == null) return@LaunchedEffect
        MuseumUi.shown = true
        MuseumUi.rows = d.rows.size
        MuseumUi.notRecorded = d.rows.count { it.at == null || HistoryIndex.NOT_RECORDED in it.detail }
        MuseumUi.realRows = d.rows.count { it.real }
        MuseumUi.gameRows = d.rows.size - MuseumUi.realRows
        MuseumUi.trophies = d.totals.finished
        MuseumUi.favourites = Museum.favourites(d.items, d.hero).size
        MuseumUi.sets = d.sets.size
        MuseumUi.complete = d.sets.count { it.complete }
        MuseumUi.codexFacts = d.story?.facts?.size ?: 0
        MuseumUi.galleryTiles = d.galleries.bosses.size + d.galleries.looks.size + d.galleries.pets.size + d.galleries.cards.size + d.galleries.homes.size
        MuseumUi.artPending = d.galleries.pending
        MuseumUi.goldEarned = d.totals.goldEarned
        MuseumUi.balanced = d.totals.balanced
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { MuseumUi.left() } }
    if (MuseumUi.room) {
        MuseumRoom(d?.items.orEmpty(), d?.hero, d?.sets.orEmpty()) { MuseumUi.room = false }
        return
    }
    val list = rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(MuseumUi.scrollTo) { if (MuseumUi.scrollTo >= 0) list.scrollToItem(MuseumUi.scrollTo) }
    // The journal's loaded rows: keyset pages of 100 by (time, source id) (B39-T01).
    val now = remember(d) { System.currentTimeMillis() }
    val jRows = remember(d, MuseumUi.real, MuseumUi.kinds, MuseumUi.period) { MuseumUi.journal(d?.rows.orEmpty(), MuseumUi.real, MuseumUi.kinds, MuseumUi.period, now) }
    // A new filter starts at one page again; a history update keeps how many rows were loaded.
    LaunchedEffect(MuseumUi.real, MuseumUi.kinds, MuseumUi.period) { MuseumUi.journalCount = PAGE }
    val jShown = remember(jRows, MuseumUi.journalCount) { HistoryIndex.page(jRows, null, MuseumUi.journalCount) }
    LaunchedEffect(jShown) { MuseumUi.loaded = jShown.size }
    LaunchedEffect(MuseumUi.tab, d) { if (d != null) MuseumUi.tabShown = MuseumUi.tab.name }
    // Restyle (D909): in a new skin the museum wears the Mythic page (Back and Walk in in its header) and the trophy
    // filters sit behind one Filters button; the same items in the same order (the test hooks scroll by item number).
    val mythic = Mythic.on
    val lazy: @Composable (Modifier, PaddingValues) -> Unit = { mod, pad ->
        LazyColumn(state = list, modifier = mod, contentPadding = pad) {
            item(key = "top") { if (mythic) Column(Modifier.padding(start = 4.dp, end = 8.dp, bottom = 4.dp)) { Totals(d) } else Header(d, onBack) }
            item(key = "tabs") { TabRow() }
            if (d == null) item(key = "wait") { Note("Opening the museum…", Modifier.padding(16.dp)) }
            else when (MuseumUi.tab) {
                MuseumUi.Tab.TROPHIES -> trophyItems(d, onOpenItem)
                MuseumUi.Tab.JOURNAL -> journalItems(d, jRows, jShown) { MuseumUi.journalCount = jShown.size + PAGE }
                MuseumUi.Tab.GALLERIES -> galleryItems(d)
                MuseumUi.Tab.CODEX -> codexItems(d.story)
                MuseumUi.Tab.COLLECTIONS -> collectionItems(d.sets, d.hero) { off -> scope.launch { ctx.rpgStore.setCollectionsOff(off) } }
            }
        }
    }
    if (mythic) MythicPage("Museum", onBack, actions = {
        Text("Walk in", color = LocalMythic.current.accent, style = Mythic.bodyBold, modifier = Modifier.align(Alignment.CenterVertically).clip(RoundedCornerShape(12.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button) { MuseumUi.room = true }
            .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 12.dp))
    }) { top ->
        androidx.compose.runtime.CompositionLocalProvider(com.hobbies.tracker.ui.components.LocalMythicFrame provides true) {
            lazy(Modifier.fillMaxSize().navigationBarsPadding(), PaddingValues(top = top, bottom = 32.dp))
        }
    } else Box(Modifier.fillMaxSize().background(C.Bg)) {
        lazy(Modifier.fillMaxSize().statusBarsPadding(), PaddingValues(bottom = 32.dp))
    }
    if (MuseumUi.exporting && d != null) ExportDialog(d) { MuseumUi.exporting = false }
}


@Composable
private fun Header(d: MuseumData?, onBack: () -> Unit) {
    Column(Modifier.padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.Text) }
            Text("🏛 Museum", style = MaterialTheme.typography.headlineMedium, color = C.Text, modifier = Modifier.weight(1f))
            TextButton(onClick = { MuseumUi.room = true }) { Text("Walk in", color = Gold) }
        }
        Totals(d)
    }
}

/** The museum's totals line (under the header). */
@Composable
private fun Totals(d: MuseumData?) {
    Column {
        val t = d?.totals
        if (t != null) {
            Text(
                "${t.finished} finished · ${t.bossWins} boss wins" + (if (t.catchUps > 0) " (+${t.catchUps} caught up)" else "") +
                    " · ${t.goldEarned} gold earned" +
                    (if (t.started && t.beforeRecords > 0) " (${t.beforeRecords} ${if (t.folded) "in earlier, summarised records" else "before records"})" else ""),
                color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp),
            )
            if (!t.balanced) Text("The reward books don't balance right now; the numbers are shown as recorded (Settings › Backup & recovery).", color = C.Amber, fontSize = 12.sp, modifier = Modifier.padding(start = 12.dp, top = 2.dp))
        }
    }
}

@Composable
private fun MChip(label: String, on: Boolean, onClick: () -> Unit) {
    // Restyle polish: the skin's own chip in a new skin (same labels, same order).
    if (Mythic.on) { MythicChip(label, on, onClick); return }
    FilterChip(selected = on, onClick = onClick, label = { Text(label, fontSize = 13.sp) },
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = C.Violet.copy(alpha = 0.25f), labelColor = C.Muted, selectedLabelColor = C.Text))
}

@Composable
private fun MChipRow(content: @Composable () -> Unit) {
    // In a new skin every museum line starts at the page's 16 dp edge (owner's 1430 screenshot).
    val mythic = Mythic.on
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = if (mythic) 16.dp else 12.dp).let { if (mythic) it.padding(vertical = 3.dp).selectableGroup() else it },
        horizontalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun TabRow() {
    MChipRow { MuseumUi.Tab.entries.forEach { tb -> MChip(tb.label, MuseumUi.tab == tb) { MuseumUi.tab = tb } } }
}

@Composable
private fun MSection(text: String, sub: String? = null) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)) {
        Text(text, color = C.Text, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        if (sub != null) Text(sub, color = C.Faint, fontSize = 12.sp)
    }
}

private fun mDate(ms: Long?): String = ms?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(dateFmt) } ?: "finish ${HistoryIndex.NOT_RECORDED}"

// ------------------------------------------------------------------------------------------------ trophies + favourites

private fun LazyListScope.trophyItems(d: MuseumData, onOpenItem: (Long) -> Unit) {
    val favs = Museum.favourites(d.items, d.hero)
    item(key = "fav") {
        MSection("⭐ My favourites", "Titles you marked as favourite, best rated first. Just yours: no ranking, no score.")
        if (favs.isEmpty()) Note("Mark a finished title as favourite (the heart in your library) to place it on this shelf.", Modifier.padding(horizontal = 16.dp))
        else Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            favs.forEach { f ->
                Column(Modifier.width(84.dp).clickable { onOpenItem(f.item.id) }) {
                    Cover(f.item, Modifier.size(84.dp, 120.dp).clip(RoundedCornerShape(8.dp)))
                    Text(f.item.title, color = C.Text, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    f.rating?.let { Text("★".repeat(it), color = Gold, fontSize = 11.sp) }
                }
            }
        }
    }
    item(key = "tsort") {
        MSection("🏆 Trophy room", "Every title finished at least once. Changing a rating or note here changes what you see, never your rewards.")
        // Restyle (D909): in a new skin the sort and the three filters open behind one button.
        var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
        val on = listOfNotNull(MuseumUi.family, MuseumUi.moment, MuseumUi.minRating).size
        if (Mythic.on && !open) { MChipRow { MChip("Sort and filters" + if (on > 0) " ($on on)" else "", on > 0) { open = true } }; return@item }
        MChipRow { Museum.Sort.entries.forEach { s -> MChip(s.label, MuseumUi.sort == s) { MuseumUi.sort = s } } }
        MChipRow {
            MChip("All kinds", MuseumUi.family == null) { MuseumUi.family = null }
            MediaType.entries.forEach { t -> MChip(t.label, MuseumUi.family == t) { MuseumUi.family = if (MuseumUi.family == t) null else t } }
        }
        MChipRow {
            MChip("Every moment", MuseumUi.moment == null) { MuseumUi.moment = null }
            com.hobbies.tracker.data.Moment.entries.forEach { m -> MChip(m.emoji, MuseumUi.moment == m) { MuseumUi.moment = if (MuseumUi.moment == m) null else m } }
        }
        MChipRow {
            MChip("Any rating", MuseumUi.minRating == null) { MuseumUi.minRating = null }
            (3..5).forEach { r -> MChip("${"★".repeat(r)}+", MuseumUi.minRating == r) { MuseumUi.minRating = if (MuseumUi.minRating == r) null else r } }
        }
    }
    val list = Museum.trophies(d.items, d.hero, MuseumUi.sort, MuseumUi.family, MuseumUi.minRating).filter { MuseumUi.moment == null || it.item.moment == MuseumUi.moment }
    item(key = "tcount") {
        val rated = list.mapNotNull { it.rating }
        Note("${list.size} shown" + (if (rated.isNotEmpty()) " · average ${"%.1f".format(rated.average())}★" else ""), Modifier.padding(horizontal = 16.dp))
    }
    if (list.isEmpty()) item(key = "tnone") {
        // Restyle polish: in a new skin the empty trophy room is a lit plinth, not a bare line.
        if (Mythic.on) MythicEmpty("🏆", "Your trophy room is waiting", "Finish a title and its trophy stands here, with your stars and your note.", Modifier.padding(16.dp))
        else Note("Nothing here yet. Your first finished title will shine here.", Modifier.padding(16.dp))
    }
    items(list, key = { "t" + it.item.id }) { f ->
        Row(Modifier.fillMaxWidth().clickable { onOpenItem(f.item.id) }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(f.item, Modifier.size(44.dp, 62.dp).clip(RoundedCornerShape(6.dp)), emojiSize = 18)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(f.item.title, color = C.Text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(f.item.type.label, mDate(Museum.lastFinish(f.item, d.hero).takeIf { it > 0 }), if (f.replayed) "replayed" else null).joinToString(" · "),
                    color = C.Faint, fontSize = 12.sp,
                )
                f.item.quoteText?.takeIf { it.isNotBlank() }?.let { Text("“$it”", color = C.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            f.rating?.let { Text("★".repeat(it), color = Gold, fontSize = 12.sp) }
        }
    }
}

// ------------------------------------------------------------------------------------------------ journal (timeline)

private fun LazyListScope.journalItems(d: MuseumData, rows: List<HistoryIndex.Row>, shown: List<HistoryIndex.Row>, loadMore: () -> Unit) {
    val clock = d.clock
    // Provenance: a correction names the entry it takes back (by its own row in this history).
    val bySource = d.rows.associateBy { it.sourceId }
    item(key = "jtop") {
        MSection("📜 Journal", "Grouped by the app's day, each time in the time zone of that moment. 🌿 your own activity · ⚔ the game's events. Nothing is guessed: missing times say so.")
        MChipRow {
            MChip("Everything", MuseumUi.real == null) { MuseumUi.real = null }
            MChip("🌿 Real", MuseumUi.real == true) { MuseumUi.real = true }
            MChip("⚔ Game", MuseumUi.real == false) { MuseumUi.real = false }
            MChip("Share…", false) { MuseumUi.exporting = true }
        }
        MChipRow { MuseumUi.Kinds.entries.forEach { k -> MChip(k.label, MuseumUi.kinds == k) { MuseumUi.kinds = k } } }
        MChipRow { MuseumUi.Period.entries.forEach { p -> MChip(p.label, MuseumUi.period == p) { MuseumUi.period = p } } }
    }
    if (rows.isEmpty()) item(key = "jnone") { Note(if (d.rows.isEmpty()) "Your journal starts with your first +1." else "Nothing matches these filters.", Modifier.padding(16.dp)) }
    var last: String? = null
    shown.forEach { r ->
        val day = r.at?.let { clock.gameDay(it).format(dayFmt) } ?: "Before records"
        if (day != last) { val k = day; item(key = "d:" + r.sourceId) { Text(k, color = Gold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp)) }; last = day }
        item(key = "j" + r.sourceId) { JournalRow(r, clock, r.link?.let { l -> bySource[l]?.let { "${it.kind.label}: ${it.title}" } ?: "an entry from before records" }) }
    }
    if (shown.size < rows.size) item(key = "jmore") {
        TextButton(onClick = loadMore, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Show more (${rows.size - shown.size} older)", color = C.Violet) }
    }
}

@Composable
private fun JournalRow(r: HistoryIndex.Row, clock: com.hobbies.tracker.data.DayClock, corrects: String?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp)) {
        Text(r.at?.let { Instant.ofEpochMilli(it).atZone(clock.zoneAt(it)).format(timeFmt) } ?: "--:--", color = C.Faint, fontSize = 12.sp, modifier = Modifier.width(44.dp))
        Text(if (r.real) "🌿" else "⚔", fontSize = 12.sp, modifier = Modifier.width(22.dp))
        Column(Modifier.weight(1f)) {
            Text("${r.kind.label}: ${r.title}", color = if (r.real) C.Text else C.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(r.detail + (corrects?.let { " · corrects $it" } ?: ""), color = C.Faint, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ExportDialog(d: MuseumData, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var parts by remember { mutableStateOf(JournalExport.Parts()) }
    var csv by remember { mutableStateOf(false) }
    val notes = remember(d) { d.items.associate { it.id to listOfNotNull(it.note?.takeIf { n -> n.isNotBlank() }, it.quoteText?.takeIf { q -> q.isNotBlank() }).joinToString(" · ") } }
    val text = remember(d, parts, csv) { JournalExport.render(d.rows, parts, d.clock, if (csv) JournalExport.Format.CSV else JournalExport.Format.TEXT, notes) }
    LaunchedEffect(text) { MuseumUi.exportText = text }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Share my journal") },
        text = {
            Column {
                Note("Only what you switch on leaves the phone, and only when you press Share. Habits, prayer, fitness and the private box are never in it.")
                SwitchRow("Finished titles", null, parts.finishes) { parts = parts.copy(finishes = it) }
                SwitchRow("My activity (+1s, timers)", null, parts.activity) { parts = parts.copy(activity = it) }
                SwitchRow("Game events (bosses, rewards)", null, parts.game) { parts = parts.copy(game = it) }
                SwitchRow("Ratings", null, parts.ratings) { parts = parts.copy(ratings = it) }
                SwitchRow("Notes and quotes", null, parts.notes) { parts = parts.copy(notes = it) }
                SwitchRow("As a spreadsheet (CSV)", null, csv) { csv = it }
                Text("Preview", color = C.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                Text(text.take(600) + if (text.length > 600) "\n…" else "", color = C.Faint, fontSize = 11.sp, maxLines = 12, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { contentDescription = "Share preview" })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val ok = shareJournal(ctx, text, csv)
                if (!ok) android.widget.Toast.makeText(ctx, "Sharing didn't work. Nothing was sent.", android.widget.Toast.LENGTH_LONG).show()
                onClose()
            }) { Text("Share") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

/**
 * Hands the export to the owner's share sheet. A short text goes inline; a long one (or any CSV) goes as a file in the
 * app's shared cache folder through the existing FileProvider, because an intent over ~1 MB fails. False = it failed.
 */
private fun shareJournal(ctx: android.content.Context, text: String, csv: Boolean): Boolean = runCatching {
    val send = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_SUBJECT, "My journal")
    MuseumUi.shareFile = csv || text.length > JournalExport.INLINE_MAX
    if (MuseumUi.shareFile) {
        val dir = java.io.File(ctx.cacheDir, "shared").apply { mkdirs() }
        val f = java.io.File(dir, if (csv) "my-journal.csv" else "my-journal.txt")
        f.writeText(text)
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        send.setType(if (csv) "text/csv" else "text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } else send.setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    ctx.startActivity(Intent.createChooser(send, "Share my journal"))
    true
}.getOrElse { false }

// ------------------------------------------------------------------------------------------------ galleries

/** A picture from the library when it is READY (offline), else null; decoded small, off the main thread. */
@Composable
private fun libraryPicture(asset: String?, version: Int): ImageBitmap? {
    val ctx = LocalContext.current
    val img by produceState<ImageBitmap?>(null, asset, version) {
        if (asset == null) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (!Libraries.exists(ctx)) return@runCatching null
                val f = Libraries.get(ctx).openReady(asset, version) ?: return@runCatching null
                BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
            }.getOrNull()
        }
    }
    return img
}

@Composable
private fun assetPicture(path: String?): ImageBitmap? {
    val ctx = LocalContext.current
    val img by produceState<ImageBitmap?>(null, path) {
        if (path == null) return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching { ctx.assets.open(path).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 2 }) }?.asImageBitmap() }.getOrNull()
        }
    }
    return img
}

@Composable
private fun MTile(name: String, caption: String, picture: ImageBitmap?, item: Item? = null, pending: Boolean = false) {
    Column(Modifier.width(96.dp)) {
        Box(Modifier.size(96.dp, 128.dp).clip(RoundedCornerShape(8.dp)).background(C.Surface2), contentAlignment = Alignment.Center) {
            when {
                picture != null -> Image(picture, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                item != null -> Cover(item, Modifier.fillMaxSize(), emojiSize = 30)
                else -> Text(if (pending) "🎨\nart pending" else "🖼", color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(6.dp))
            }
        }
        Text(name, color = C.Text, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(caption, color = C.Faint, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A lazy row of tiles: every entry is reachable (no cut-off), only the visible ones are composed and decoded. */
@Composable
private fun <T> MTileRow(list: List<T>, key: (T) -> String, tile: @Composable (T) -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(list, key = key) { tile(it) }
    }
}

/** A date as the galleries show it, or "before records" when it was never recorded (never guessed). */
private fun galleryDate(ms: Long?): String = ms?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(dateFmt) } ?: HistoryIndex.BEFORE_RECORDS

private fun LazyListScope.galleryItems(d: MuseumData) {
    val g = d.galleries
    val byId = d.items.associateBy { it.id }
    item(key = "gboss") {
        MSection("🐉 Bosses defeated (${g.bosses.size})", "True finishes and catch-up wins are kept apart.")
        if (g.bosses.isEmpty()) Note("Your first boss win will hang here.", Modifier.padding(horizontal = 16.dp))
        else MTileRow(g.bosses, { it.id }) { b -> MTile(b.title, (if (b.catchUp) "caught up" else "defeated") + " · " + galleryDate(b.at), null, byId[b.item]) }
    }
    item(key = "glooks") {
        MSection("✨ Hero looks (${g.looks.size})", "Every look your hero reached. Pictures that are still being made show as art pending.")
        if (g.looks.isEmpty()) Note("Your hero's looks appear here as they grow.", Modifier.padding(horizontal = 16.dp))
        else MTileRow(g.looks, { it.id }) { l -> MTile(l.name, galleryDate(l.at), if (l.ready) libraryPicture(l.asset, l.version) else null, pending = !l.ready) }
    }
    item(key = "ghomes") {
        MSection("🏠 Home upgrades (${g.homes.size})", "Every home your hero built.")
        if (g.homes.isEmpty()) Note("Your first home upgrade will appear here.", Modifier.padding(horizontal = 16.dp))
        else MTileRow(g.homes, { "h" + it.tier }) { h -> MTile("Home ${h.tier}", galleryDate(h.at), null) }
    }
    item(key = "gpets") {
        MSection("🐾 Companions (${g.pets.size})", "Each companion with the form it reached.")
        if (g.pets.isEmpty()) Note("A companion joins when you start a title.", Modifier.padding(horizontal = 16.dp))
        else MTileRow(g.pets, { it.id }) { p -> MTile(p.name, "${p.title} · form ${p.form + 1} of ${p.forms}", null, byId[p.item]) }
        if (g.memorial.isNotEmpty()) {
            MSection("🕯 Memorial", "Companions whose titles were set aside. They are remembered here, always.")
            MTileRow(g.memorial, { "m" + it.id }) { p -> MTile(p.name, "fell " + galleryDate(p.fellAt), null, byId[p.item]) }
        }
    }
    item(key = "gcards") {
        MSection("🃏 Cards (${g.cards.size})", "Every card you own. Hidden story cards stay hidden until you reveal them in the card book.")
        if (g.cards.isEmpty()) Note("Cards you collect appear here.", Modifier.padding(horizontal = 16.dp))
        else MTileRow(g.cards, { it.id }) { c ->
            if (c.locked) MTile(Galleries.HIDDEN, c.setLabel, null)
            else MTile(c.name, "${c.rarity.label} · ${c.setLabel}" + if (c.copies > 1) " ×${c.copies}" else "", assetPicture(c.asset))
        }
    }
}

// ------------------------------------------------------------------------------------------------ codex

private fun LazyListScope.codexItems(story: StoryView?) {
    item(key = "ctop") {
        MSection("📖 Codex", "Only what your story has already revealed. Nothing ahead of you is listed or searchable.")
        SwitchRow("Spoiler mode", "Hide each entry until you tap it", MuseumUi.spoilerMode) { MuseumUi.spoilerMode = it }
    }
    item(key = "cq") {
        Field(MuseumUi.codexQuery, { MuseumUi.codexQuery = it.take(60) }, "Search the codex", Modifier.fillMaxWidth().padding(horizontal = 16.dp))
    }
    val view = story
    if (view == null || (view.facts.isEmpty() && view.nodes.isEmpty())) {
        item(key = "cnone") { Note("Your story hasn't revealed anything yet. Chapters and lore appear here as you unlock them.", Modifier.padding(16.dp)) }
        return
    }
    item(key = "clist") {
        val sections = Museum.codex(view, MuseumUi.codexQuery)
        Column {
            sections.forEach { s ->
                Text(s.title, color = Gold, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                s.facts.forEach { f -> CodexEntry(f.text) }
            }
            if (sections.isEmpty()) Note("No revealed entry matches.", Modifier.padding(16.dp))
            val ch = Museum.chapters(view)
            if (ch.isNotEmpty()) {
                Text("Chapters read (${ch.size})", color = Gold, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                ch.forEach { n -> CodexEntry(n.text.lineSequence().firstOrNull().orEmpty().take(120)) }
            }
        }
    }
}

@Composable
private fun CodexEntry(text: String) {
    var open by remember(text) { mutableStateOf(false) }
    val hidden = MuseumUi.spoilerMode && !open
    Text(if (hidden) "▒▒▒▒▒▒  tap to read" else text, color = if (hidden) C.Faint else C.Text, fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 4.dp))
}

// ------------------------------------------------------------------------------------------------ collections

private fun LazyListScope.collectionItems(sets: List<Collections.Progress>, hero: RpgState?, onOff: (Boolean) -> Unit) {
    val sr = hero?.stable
    val off = sr?.collectionsOff == true
    item(key = "stop") {
        MSection("🏺 Collections", "Permanent sets: start or finish them any time. No deadline, no season, nothing to miss.")
        // P6-09 (D263, D430, D265): what a set pays, whether the rewards are running, and the opt-out.
        Note(
            when {
                hero == null -> "Make your hero to earn collection rewards; your progress already counts."
                off -> "Collections are off: progress is hidden and nothing new is earned. Everything you earned stays."
                !CollectionBook.active(sr!!) -> "Collection rewards start the next time your hero saves. Sets you finished before then get their monument, not the reward."
                else -> "A finished set pays a one-time gold gift (150, 300 or 500 by its size) and a title, and raises its monument for good. Sets finished before ${dateFmt.format(java.time.Instant.ofEpochMilli(sr.collectionsFrom).atZone(java.time.ZoneId.systemDefault()))} keep their monument without the reward."
            },
            Modifier.padding(horizontal = 16.dp),
        )
        if (hero != null) Box(Modifier.padding(horizontal = 16.dp)) {
            com.hobbies.tracker.ui.components.SwitchRow("Collections", "Track sets and earn their rewards", checked = !off) { onOff(!it) }
        }
    }
    // ChatGPT F04: a paid completion stands by its mark or its surviving claim.
    val shown = if (off) sets.filter { p -> hero != null && CollectionBook.standing(hero, p.set.def.slug) } else sets
    if (shown.isEmpty()) item(key = "snone") { Note(if (off) "No finished collections yet." else "No collections yet.", Modifier.padding(16.dp)) }
    items(shown, key = { "set:" + it.set.def.slug }) { p ->
        val slug = p.set.def.slug
        val status = if (hero == null || !CollectionBook.standing(hero, slug)) null else CollectionBook.earned(hero, slug)
        CollectionRow(p, status, hidden = off)
    }
}

@Composable
private fun CollectionRow(p: Collections.Progress, earned: Boolean?, hidden: Boolean) {
    // [earned]: null = no saved completion; true = its reward was paid; false = completed before records.
    val done = earned != null || p.complete
    HCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.set.def.name, color = C.Text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text(p.set.def.blurb, color = C.Faint, fontSize = 12.sp)
            }
            Text(if (done) "✓ complete" else if (hidden) "" else "${p.have.coerceAtMost(p.need)} / ${p.need}", color = if (done) Gold else C.Muted, fontSize = 13.sp)
        }
        if (!hidden) {
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(progress = { if (done) 1f else (p.have.toFloat() / p.need).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = if (done) Gold else Color(p.tier.color), trackColor = C.Line)
        }
        Spacer(Modifier.height(4.dp))
        Text(
            buildString {
                if (!hidden) {
                    append(if (p.set.def.all) "Every one of ${p.need}" else "Milestones " + p.set.milestones.joinToString(" · ") { if (it <= p.have) "✓$it" else "$it" })
                    p.next?.let { append(" · next at ").append(it) }
                    append(" · ")
                }
                append("monument: ").append(p.set.monument.label)
                if (earned != null) append(if (earned) " · reward earned" else " · before records")
            },
            color = C.Faint, fontSize = 11.sp,
        )
    }
}

/** P6-08: the museum's tile on the Hero tab. */
@Composable
fun MuseumHeroTile(onOpen: () -> Unit) {
    HCard(Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onOpen)) {
        com.hobbies.tracker.ui.components.CardTitle("🏛 Museum", "Trophies, journal, galleries, codex and collections")
    }
}
