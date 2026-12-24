package com.hobbies.tracker.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.ViewHeadline
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LibraryQuery
import com.hobbies.tracker.data.LibraryQuery.Length
import com.hobbies.tracker.data.LibraryQuery.Sort
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.GlowBar
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.fx.motionItem
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.launch

/** B18: how the Library shows titles. A phone-only choice (not in backups or sync), like the Continue bar choices. */
enum class LibraryView(val label: String) { LIST("List"), COMPACT("Compact list"), GRID("Cover grid") }

object LibraryLocal {
    private const val FILE = "library_local"
    fun view(ctx: Context): LibraryView = runCatching {
        LibraryView.valueOf(ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("view", null) ?: "LIST")
    }.getOrDefault(LibraryView.LIST)
    fun setView(ctx: Context, v: LibraryView) { ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("view", v.name).apply() }
}

/** The place chips under the moments: one list at a time (Someday is apart from the actionable Now & Up next). */
private enum class PlaceTab(val label: String, val places: Set<Place>) {
    ACTIONABLE("Now & up next", setOf(Place.NOW, Place.UP_NEXT)),
    SOMEDAY("✨ Someday", setOf(Place.SOMEDAY)),
    PAUSED("Paused", setOf(Place.PAUSED)),
    CAUGHT_UP("Caught up", setOf(Place.CAUGHT_UP)),
    ABANDONED("Abandoned", setOf(Place.ABANDONED)),
    FINISHED("Finished", setOf(Place.FINISHED)),
    /** P4-03 (D101): books of a switched-off moment (Kobo), with all their progress. */
    ARCHIVED("Archived", setOf(Place.ARCHIVED)),
    ALL("Everything", emptySet()),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    padding: PaddingValues,
    initialMoment: Moment?,
    onOpenItem: (Long) -> Unit,
    onAdd: (Moment) -> Unit,
    onBulk: (Moment) -> Unit,
    onReleases: (() -> Unit)? = null,
    onDiscover: (() -> Unit)? = null,
    onMuseum: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    val all by repo.allItems.collectAsState(initial = emptyList())

    // -1 = all six moments.
    var momentIdx by rememberSaveable { mutableStateOf(initialMoment?.ordinal ?: -1) }
    var tab by rememberSaveable { mutableStateOf(PlaceTab.ACTIONABLE) }
    var text by rememberSaveable { mutableStateOf("") }
    var types by rememberSaveable { mutableStateOf(emptySet<MediaType>()) }
    var lengths by rememberSaveable { mutableStateOf(emptySet<Length>()) }
    var platforms by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var tagSel by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var favorites by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(Sort.SMART) }
    var view by remember { mutableStateOf(LibraryLocal.view(ctx)) }
    var filtersOpen by remember { mutableStateOf(false) }

    val moment = Moment.entries.getOrNull(momentIdx)
    val accent = com.hobbies.tracker.ui.theme.skinTint(moment?.accent ?: C.DefaultAccent)
    val filter = LibraryQuery.Filter(text, moment, tab.places, types, lengths, platforms, favorites, sort, tagSel)
    val list = remember(all, filter) { LibraryQuery.apply(all, filter) }
    val reorderable = filter.canReorder

    val skinned = com.hobbies.tracker.ui.theme.SkinType.current != null
    Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding())) {
        Column {
            // Phase 8 P1 (D820, Tier 2): in a skin the header sits on the skin's own art band (stand-in scene until the art
            // pilot); same title, view switch and filters at the same height (so the list below starts where it does today). The
            // current look is unchanged.
            Box(Modifier.fillMaxWidth()) {
            SkinLibraryBand()
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Library", style = MaterialTheme.typography.headlineMedium, color = C.Text, modifier = Modifier.weight(1f))
                val next = LibraryView.entries[(view.ordinal + 1) % LibraryView.entries.size]
                IconButton(onClick = { view = next; LibraryLocal.setView(ctx, next) }) {
                    Icon(
                        when (view) { LibraryView.LIST -> Icons.AutoMirrored.Filled.ViewList; LibraryView.COMPACT -> Icons.Filled.ViewHeadline; LibraryView.GRID -> Icons.Filled.GridView },
                        "View: ${view.label}. Switch to ${next.label}", tint = C.Muted,
                    )
                }
                IconButton(onClick = { filtersOpen = true }) {
                    Box {
                        Icon(Icons.Filled.Tune, if (filter.count > 0 || sort != Sort.SMART) "Filters and sort, ${filter.count} on" else "Filters and sort", tint = if (filter.count - tab.places.size > 0 || sort != Sort.SMART) accent else C.Muted)
                    }
                }
                // Phase 8 P1 (D825): in a skin, Paste and Add live in the header (one tap, same actions), so no floating
                // button ever covers a title in the list. The current look keeps its floating buttons.
                if (skinned) {
                    val narrowHead = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 380
                    IconButton(onClick = { onBulk(moment ?: Moment.CAR) }) { Icon(Icons.Filled.ContentPaste, "Paste a list", tint = C.Muted) }
                    Row(
                        Modifier.padding(start = 2.dp, end = 8.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(accent)
                            .clickable(onClickLabel = "Add a title", role = Role.Button) { onAdd(moment ?: Moment.CAR) }
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Add, if (narrowHead) "Add" else null, tint = C.OnPrimary, modifier = Modifier.size(20.dp))
                        if (!narrowHead) {
                            Spacer(Modifier.width(4.dp))
                            Text("Add", color = C.OnPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            }
            // Global search: looks through all six moments at once.
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                placeholder = { Text("Search all moments…") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (text.isNotEmpty()) IconButton(onClick = { text = "" }) { Icon(Icons.Filled.Close, "Clear search") } },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
            if (!filter.searching) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("All moments", momentIdx == -1, C.DefaultAccent) { momentIdx = -1 }
                    Moment.entries.forEach { m -> Chip("${m.emoji} ${m.label}", momentIdx == m.ordinal, m.accent) { momentIdx = m.ordinal } }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlaceTab.entries.forEach { t -> Chip(t.label, tab == t, accent) { tab = t } }
            }
            // B25 (D89): a small chip when the release check found something new (opens Releases). Calm: no badge on the tab.
            val rel by com.hobbies.tracker.system.ReleaseStore.state(ctx).collectAsState()
            val newOut = remember(all, rel) {
                val f = rel
                if (f == null || !f.enabled) 0 else all.count { i ->
                    val w = f.watch(i)
                    com.hobbies.tracker.data.Releases.following(f, i) && com.hobbies.tracker.data.Releases.group(i, w, com.hobbies.tracker.data.Releases.linkFor(i, w, true), System.currentTimeMillis()) == com.hobbies.tracker.data.Releases.Group.OUT
                }
            }
            if (!filter.searching && ((newOut > 0 && onReleases != null) || onDiscover != null)) Row(Modifier.padding(start = 16.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (newOut > 0 && onReleases != null) Chip("✨ $newOut new release${if (newOut == 1) "" else "s"}", false, accent) { onReleases() }
                // P7-01: new titles from free sources (a separate list; nothing joins Up next by itself).
                if (onDiscover != null) Chip("🧭 Discover new", false, accent) { onDiscover() }
            }
            // P6-08: the museum's entry from the collection (only where the museum is switched on).
            if (onMuseum != null && com.hobbies.tracker.museum.Museum.enabled && !filter.searching) Row(Modifier.padding(start = 16.dp, top = 6.dp)) {
                Chip("🏛 Museum", false, accent) { onMuseum() }
            }
            Text(
                buildString {
                    append("${list.size} title${if (list.size == 1) "" else "s"}")
                    if (filter.searching) append(" in all moments")
                    if (filter.count - tab.places.size > 0) append(" · ${filter.count - tab.places.size} filter${if (filter.count - tab.places.size == 1) "" else "s"}")
                    if (sort != Sort.SMART) append(" · ${sort.label}")
                    if (reorderable && list.count { it.place == Place.UP_NEXT } > 1) append(" · drag ≡ to reorder")
                },
                color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 4.dp),
            )
            if (list.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(moment?.emoji ?: "📚", fontSize = 48.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(LibraryQuery.emptyText(filter, all.isEmpty()), color = C.Muted)
                    if (filter.count - tab.places.size > 0) TextButton(onClick = { types = emptySet(); lengths = emptySet(); platforms = emptySet(); tagSel = emptySet(); favorites = false }) { Text("Clear filters", color = accent) }
                }
            }
            val showMoment = moment == null || filter.searching
            val actions = ItemActions(
                open = onOpenItem,
                favorite = { id -> scope.launch { repo.toggleFavorite(id) } },
                moveTo = { id, to, top -> scope.launch { repo.moveTo(id, to, top) } },
            )
            when (view) {
                LibraryView.GRID -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp, top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(list, key = { it.id }) { item -> GridTile(item, showMoment, actions) }
                }
                // D973: fold only the queue in queue order (no search, Smart sort, no filters).
                else -> QueueList(list, view == LibraryView.COMPACT, showMoment, reorderable, moment, actions,
                    fold = !filter.searching && sort == Sort.SMART && filter.count - tab.places.size <= 0) { m, ids -> scope.launch { repo.reorderQueue(m, ids) } }
            }
        }
        if (!skinned) Column(Modifier.align(Alignment.BottomEnd).padding(16.dp), horizontalAlignment = Alignment.End) {
            SmallFloatingActionButton(onClick = { onBulk(moment ?: Moment.CAR) }, containerColor = C.Surface2, contentColor = accent) {
                Icon(Icons.Filled.ContentPaste, "Paste a list")
            }
            Spacer(Modifier.height(12.dp))
            ExtendedFloatingActionButton(
                onClick = { onAdd(moment ?: Moment.CAR) }, containerColor = accent, contentColor = if (com.hobbies.tracker.ui.theme.SkinType.current != null) C.OnPrimary else C.Bg,
                icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add", fontWeight = FontWeight.Bold) },
            )
        }
    }

    if (filtersOpen) ModalBottomSheet(onDismissRequest = { filtersOpen = false }, containerColor = C.Surface) {
        FiltersSheet(
            accent = accent,
            all = all,
            sort = sort, onSort = { sort = it },
            types = types, onTypes = { types = it },
            lengths = lengths, onLengths = { lengths = it },
            platforms = platforms, onPlatforms = { platforms = it },
            favorites = favorites, onFavorites = { favorites = it },
            tags = tagSel, onTags = { tagSel = it },
            onReset = { sort = Sort.SMART; types = emptySet(); lengths = emptySet(); platforms = emptySet(); tagSel = emptySet(); favorites = false },
        )
    }
}

private class ItemActions(
    val open: (Long) -> Unit,
    val favorite: (Long) -> Unit,
    val moveTo: (Long, Place, Boolean) -> Unit,
)

@Composable
private fun Chip(label: String, selected: Boolean, tint: Color, onClick: () -> Unit) {
    val accent = com.hobbies.tracker.ui.theme.skinTint(tint)
    FilterChip(
        selected = selected, onClick = onClick, label = { Text(label) },
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent.copy(alpha = 0.2f), selectedLabelColor = accent),
    )
}

/**
 * The list views. When the Up next queue of one moment is shown in queue order, each Up next title gets a drag handle
 * (drag, or tap it for Move up / down / to the top / to Someday). TalkBack gets the same moves as actions.
 */
@Composable
private fun QueueList(
    list: List<Item>, compact: Boolean, showMoment: Boolean, reorderable: Boolean, moment: Moment?,
    actions: ItemActions, fold: Boolean = false, onReorder: (Moment, List<Long>) -> Unit,
) {
    val saved = list.filter { it.place == Place.UP_NEXT }.map { it.id }
    // While dragging, the queue order lives here; it is saved when the finger lifts.
    var order by remember(saved) { mutableStateOf(saved) }
    var dragging by remember { mutableStateOf<Long?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Long, Int>() }
    val byId = list.associateBy { it.id }
    // D973 (owner pick 10): each moment's queue shows its top 3; the rest is folded under "Later (n)" (order unchanged).
    var laterOpen by rememberSaveable { mutableStateOf(false) }
    val full = if (reorderable) list.filter { it.place != Place.UP_NEXT } .let { now -> now + order.mapNotNull { byId[it] } } else list
    val (top, later) = remember(full, fold) { if (fold) com.hobbies.tracker.data.UpNextFold.split(full) else full to emptyList() }
    val shown = if (laterOpen || later.isEmpty()) full else top
    // Read by the drag handles' long-lived gesture code, so it always sees the current fold.
    val folded by androidx.compose.runtime.rememberUpdatedState(if (laterOpen) emptySet() else later.map { it.id }.toSet())

    fun commit() { if (moment != null && order != saved) onReorder(moment, order) }
    fun moveBy(id: Long, delta: Int) {
        val i = order.indexOf(id); if (i < 0 || moment == null) return
        val t = (i + delta).coerceIn(0, order.lastIndex); if (t == i) return
        val l = order.toMutableList().apply { add(t, removeAt(i)) }
        order = l; onReorder(moment, l)
    }

    // The drag handle of one Up next title (drag, or tap for the Move menu).
    fun handleFor(item: Item, qIndex: Int): @Composable () -> Unit = {
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(
                                onClick = { menu = true },
                                modifier = Modifier.pointerInput(item.id) {
                                    detectDragGestures(
                                        onDragStart = { dragging = item.id; offset = 0f },
                                        onDragEnd = { dragging = null; offset = 0f; commit() },
                                        onDragCancel = { dragging = null; offset = 0f; order = saved },
                                        onDrag = { pointer, amount ->
                                            pointer.consume()
                                            offset += amount.y
                                            val i = order.indexOf(item.id)
                                            // D973: a drag stays among the titles on screen (folded ones are moved with the menu).
                                            val down = order.getOrNull(i + 1)?.takeIf { it !in folded }
                                            val up = order.getOrNull(i - 1)
                                            if (down != null && offset > (heights[down] ?: 160) / 2f) {
                                                order = order.toMutableList().apply { add(i + 1, removeAt(i)) }
                                                offset -= (heights[down] ?: 160).toFloat()
                                            } else if (up != null && offset < -(heights[up] ?: 160) / 2f) {
                                                order = order.toMutableList().apply { add(i - 1, removeAt(i)) }
                                                offset += (heights[up] ?: 160).toFloat()
                                            }
                                        },
                                    )
                                },
                            ) { Icon(Icons.Filled.DragHandle, "Move ${item.title}", tint = C.Muted) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = C.Surface2) {
                                DropdownMenuItem(text = { Text("Move up") }, enabled = qIndex > 0, onClick = { menu = false; moveBy(item.id, -1) })
                                DropdownMenuItem(text = { Text("Move down") }, enabled = qIndex < order.lastIndex, onClick = { menu = false; moveBy(item.id, 1) })
                                DropdownMenuItem(text = { Text("Move to the top") }, enabled = qIndex > 0, onClick = { menu = false; moveBy(item.id, -order.size) })
                                DropdownMenuItem(text = { Text("Move to the bottom") }, enabled = qIndex < order.lastIndex, onClick = { menu = false; moveBy(item.id, order.size) })
                                DropdownMenuItem(text = { Text("Move to Someday") }, onClick = { menu = false; actions.moveTo(item.id, Place.SOMEDAY, false) })
                            }
                        }
    }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
        items(shown, key = { it.id }) { item ->
            val qIndex = if (item.place == Place.UP_NEXT) (if (reorderable) order else saved).indexOf(item.id) else -1
            val canDrag = reorderable && qIndex >= 0
            val isDragged = dragging == item.id
            Box(
                (if (isDragged) Modifier else motionItem())
                    .onSizeChanged { heights[item.id] = it.height }
                    .zIndex(if (isDragged) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragged) offset else 0f; shadowElevation = if (isDragged) 12f else 0f },
            ) {
                LibraryRow(
                    item = item, compact = compact, showMoment = showMoment,
                    queuePos = if (qIndex >= 0) qIndex + 1 else null,
                    actions = actions,
                    accessibilityMoves = if (canDrag) listOfNotNull(
                        if (qIndex > 0) CustomAccessibilityAction("Move up") { moveBy(item.id, -1); true } else null,
                        if (qIndex < order.lastIndex) CustomAccessibilityAction("Move down") { moveBy(item.id, 1); true } else null,
                        if (qIndex > 0) CustomAccessibilityAction("Move to the top") { moveBy(item.id, -order.size); true } else null,
                    ) else emptyList(),
                    handle = if (!canDrag) null else handleFor(item, qIndex),
                )
            }
        }
        if (later.isNotEmpty()) item(key = "later") {
            TextButton(onClick = { laterOpen = !laterOpen }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .semantics { contentDescription = com.hobbies.tracker.data.UpNextFold.spoken(later.size, laterOpen) }) {
                Text(com.hobbies.tracker.data.UpNextFold.label(later.size, laterOpen), color = C.Muted, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}


@Composable
private fun LibraryRow(
    item: Item, compact: Boolean, showMoment: Boolean, queuePos: Int?, actions: ItemActions,
    accessibilityMoves: List<CustomAccessibilityAction>, handle: (@Composable () -> Unit)?,
) {
    val accent = item.moment.accent
    val active = item.place == Place.NOW
    val releases by com.hobbies.tracker.system.ReleaseStore.state(LocalContext.current).collectAsState()
    val tag = tagOf(item, queuePos, releases)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(if (compact) 14.dp else 18.dp))
            .background(if (active) accent.copy(alpha = 0.12f) else C.Surface)
            // P7-09e (A11Y-5): a button that says what a tap does ("Double tap to open").
            .clickable(role = Role.Button, onClickLabel = "Open") { actions.open(item.id) }
            .semantics {
                stateDescription = tag + if (item.isFavorite) ", favourite" else ""
                customActions = accessibilityMoves + listOfNotNull(
                    CustomAccessibilityAction(if (item.isFavorite) "Remove from favourites" else "Add to favourites") { actions.favorite(item.id); true },
                    if (item.place == Place.SOMEDAY) CustomAccessibilityAction("Move to Up next") { actions.moveTo(item.id, Place.UP_NEXT, false); true } else null,
                )
            }
            .heightIn(min = 48.dp)
            .padding(if (compact) 6.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (compact) Cover(item, Modifier.width(30.dp).height(42.dp).clip(RoundedCornerShape(6.dp)), emojiSize = 14)
        else Cover(item, Modifier.width(48.dp).height(68.dp).clip(RoundedCornerShape(10.dp)), emojiSize = 20, shared = true)
        Spacer(Modifier.width(if (compact) 10.dp else 12.dp))
        Column(Modifier.weight(1f)) {
            if (!compact) Text(
                (if (showMoment) "${item.moment.emoji} " else "") + tag,
                style = MaterialTheme.typography.labelSmall, color = if (active) accent else C.Faint, maxLines = 1,
            )
            Text(item.title, color = C.Text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = if (compact) 14.sp else 16.sp)
            if (compact) Text((if (showMoment) "${item.moment.emoji} " else "") + tag, color = if (active) accent else C.Faint, fontSize = 11.sp, maxLines = 1)
            else Text(listOfNotNull(item.type.label, item.creator, item.year).joinToString(" · "), color = C.Muted, fontSize = 12.sp, maxLines = 1)
            if (active && !compact) { Spacer(Modifier.height(6.dp)); GlowBar(Progress.fraction(item), accent, height = 4.dp) }
        }
        // B21 (D66): a caught-up title with more out: one tap back to the top of Up next (never changes the pick by itself).
        if (com.hobbies.tracker.data.CaughtUp.newOut(item) != null) {
            TextButton(onClick = { actions.moveTo(item.id, Place.UP_NEXT, true) }, modifier = Modifier.semantics { contentDescription = "Resume ${item.title}: move it to the top of Up next" }) {
                Text("Resume", color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (item.place == Place.SOMEDAY) {
            // One tap from the wishlist into the actionable queue (end of Up next).
            TextButton(onClick = { actions.moveTo(item.id, Place.UP_NEXT, false) }, modifier = Modifier.semantics { contentDescription = "Move ${item.title} to Up next" }) {
                Text("→ Up next", color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        IconButton(onClick = { actions.favorite(item.id) }, modifier = Modifier.size(40.dp)) {
            Text(if (item.isFavorite) "★" else "☆", color = if (item.isFavorite) C.Amber else C.Faint, fontSize = 18.sp,
                modifier = Modifier.semantics { contentDescription = if (item.isFavorite) "Remove ${item.title} from favourites" else "Add ${item.title} to favourites" })
        }
        handle?.invoke()
    }
}

@Composable
private fun GridTile(item: Item, showMoment: Boolean, actions: ItemActions) {
    val accent = item.moment.accent
    val releases by com.hobbies.tracker.system.ReleaseStore.state(LocalContext.current).collectAsState()
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClickLabel = "Open") { actions.open(item.id) }
            .semantics(mergeDescendants = true) {
                stateDescription = tagOf(item, null, releases) + if (item.isFavorite) ", favourite" else ""
                customActions = listOfNotNull(
                    CustomAccessibilityAction(if (item.isFavorite) "Remove from favourites" else "Add to favourites") { actions.favorite(item.id); true },
                    if (item.place == Place.SOMEDAY) CustomAccessibilityAction("Move to Up next") { actions.moveTo(item.id, Place.UP_NEXT, false); true } else null,
                )
            },
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.7f).clip(RoundedCornerShape(14.dp)).background(C.Surface)) {
            Cover(item, Modifier.fillMaxSize(), emojiSize = 30)
            Text(
                (if (showMoment) item.moment.emoji + " " else "") + item.place.tag,
                color = if (item.place == Place.NOW) C.Bg else C.Text, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(50))
                    .background(if (item.place == Place.NOW) accent else C.Bg.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
            if (item.isFavorite) Text("★", color = C.Amber, fontSize = 16.sp, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
            if (item.place == Place.NOW) GlowBar(Progress.fraction(item), accent, height = 4.dp, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(6.dp))
        }
        Text(item.title, color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        if (item.place == Place.SOMEDAY) Text(
            "→ Up next", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            // P7-09e (A11Y-5): its own button with a full label and a 48 dp touch area (the text keeps its size).
            modifier = Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(8.dp))
                .clickable(role = Role.Button, onClickLabel = "Move ${item.title} to Up next") { actions.moveTo(item.id, Place.UP_NEXT, false) }
                .padding(vertical = 6.dp),
        )
    }
}

/** B25 (D88): a Caught up title also shows what the release check found ("2 NEW EPISODES OUT"). */
private fun tagOf(item: Item, queuePos: Int?, releases: com.hobbies.tracker.data.ReleaseFile? = null): String = when (item.place) {
    Place.UP_NEXT -> if (queuePos != null) "UP NEXT · #$queuePos" else "UP NEXT"
    Place.FINISHED -> "FINISHED" + (item.rating?.let { " · " + "★".repeat(it) } ?: "")
    Place.ARCHIVED -> "ARCHIVED · ${item.moment.label.uppercase()} OFF"
    Place.CAUGHT_UP -> "CAUGHT UP" + ((com.hobbies.tracker.data.CaughtUp.newOutText(item)
        ?: releases?.takeIf { it.enabled }?.let { com.hobbies.tracker.data.Releases.newOutText(item, it.watch(item)) })?.let { " · " + it.uppercase() } ?: "")
    else -> item.place.tag
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FiltersSheet(
    accent: Color, all: List<Item>,
    sort: Sort, onSort: (Sort) -> Unit,
    types: Set<MediaType>, onTypes: (Set<MediaType>) -> Unit,
    lengths: Set<Length>, onLengths: (Set<Length>) -> Unit,
    platforms: Set<String>, onPlatforms: (Set<String>) -> Unit,
    favorites: Boolean, onFavorites: (Boolean) -> Unit,
    tags: Set<String>, onTags: (Set<String>) -> Unit,
    onReset: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Sort and filter", style = MaterialTheme.typography.titleLarge, color = C.Text, modifier = Modifier.weight(1f))
            TextButton(onClick = onReset) { Text("Reset", color = accent) }
        }
        Text("SORT", style = MaterialTheme.typography.labelSmall, color = C.Faint)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Sort.entries.forEach { s -> Chip(s.label, sort == s, accent) { onSort(s) } } }
        Text("TYPE", style = MaterialTheme.typography.labelSmall, color = C.Faint)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MediaType.entries.forEach { t -> Chip(t.label, t in types, accent) { onTypes(if (t in types) types - t else types + t) } }
        }
        Text("LENGTH", style = MaterialTheme.typography.labelSmall, color = C.Faint)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Length.entries.forEach { l -> Chip(l.label, l in lengths, accent) { onLengths(if (l in lengths) lengths - l else lengths + l) } }
        }
        Text("PLATFORM / LINKED APP", style = MaterialTheme.typography.labelSmall, color = C.Faint)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryQuery.platforms(all).forEach { p -> Chip(p, p in platforms, accent) { onPlatforms(if (p in platforms) platforms - p else platforms + p) } }
        }
        // P7-09e (A11Y-6): the shared switch row: read once by TalkBack with its role and state, 48 dp tall.
        SwitchRow("★ Favourites only", checked = favorites, onChange = onFavorites)
        // B22 (D74): mood / tag filter (any chosen tag). Only tags that are in use are offered.
        Text("MOOD / TAGS", style = MaterialTheme.typography.labelSmall, color = C.Faint)
        val inUse = com.hobbies.tracker.data.Tags.inUse(all)
        if (inUse.isEmpty()) Text("No tags yet. Add tags like Cozy or Intense on a title's page.", color = C.Faint, fontSize = 12.sp)
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (inUse + tags.filter { it !in inUse }).forEach { t -> Chip(com.hobbies.tracker.data.Tags.label(t), t in tags, accent) { onTags(if (t in tags) tags - t else tags + t) } }
        }
    }
}


/** P1 (D820): the Library header's art band in a skin (decorative stand-in; nothing in the current look). */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.SkinLibraryBand() {
    val skin = com.hobbies.tracker.ui.theme.Skins.current
    if (skin == com.hobbies.tracker.ui.theme.Skin.CLASSIC) return
    Box(Modifier.matchParentSize()) {
        when (skin) {
            com.hobbies.tracker.ui.theme.Skin.ARENA -> SkinScenes.ArenaHall(floor = 0.95f, align = Alignment.Center)
            com.hobbies.tracker.ui.theme.Skin.ARCHIPELAGO -> SkinScenes.Sea(horizon = 0.55f, align = Alignment.TopCenter)
            else -> {
                SkinScenes.Smoke()
                val glow = C.Selection
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    drawArc(glow, 200f, 100f, false, topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.45f, size.height * 0.1f),
                        size = androidx.compose.ui.geometry.Size(size.width * 0.9f, size.height * 2.4f), style = androidx.compose.ui.graphics.drawscope.Stroke(6.dp.toPx()))
                }
            }
        }
        // Keep the title and icons readable (AA) over the band.
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(C.Bg.copy(alpha = 0.55f), androidx.compose.ui.graphics.Color.Transparent))))
    }
}
