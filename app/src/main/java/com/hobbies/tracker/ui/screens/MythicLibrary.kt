package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NorthEast
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LibraryQuery
import com.hobbies.tracker.data.LibraryQuery.Length
import com.hobbies.tracker.data.LibraryQuery.Sort
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.ProgressView
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.components.Cover
import kotlinx.coroutines.launch

/** Library E's three places (Now / Up next / Someday); the other places stay one tap away in the overflow. */
enum class MythicShelf(val label: String, val places: Set<Place>) {
    NOW("Now", setOf(Place.NOW)),
    UP_NEXT("Up next", setOf(Place.UP_NEXT)),
    SOMEDAY("Someday", setOf(Place.SOMEDAY)),
    PAUSED("Paused", setOf(Place.PAUSED)),
    CAUGHT_UP("Caught up", setOf(Place.CAUGHT_UP)),
    FINISHED("Finished", setOf(Place.FINISHED)),
    ABANDONED("Abandoned", setOf(Place.ABANDONED)),
    ARCHIVED("Archived", setOf(Place.ARCHIVED)),
    ALL("Everything", emptySet());

    companion object { val TABS = listOf(NOW, UP_NEXT, SOMEDAY) }
}

/**
 * Library E · Story strips (D850): search and filters, Now / Up next / Someday, the titles as 86 dp landscape strips with
 * a dark text scrim (real title, real progress), arriving staggered under moving light. Add title, Discover and Museum sit
 * above the tabs. Same data and actions as the current Library: search across all moments, the filters and sort sheet,
 * a moment filter, the cover grid, Paste a list, new releases, favourites and Up next moves (TalkBack actions).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MythicLibraryScreen(
    padding: PaddingValues, initialMoment: Moment?, onOpenItem: (Long) -> Unit, onAdd: (Moment) -> Unit, onBulk: (Moment) -> Unit,
    onReleases: () -> Unit, onDiscover: () -> Unit, onMuseum: () -> Unit,
    /** The current look's full list (Up next order by drag or menu, Resume, every row button); review D850. */
    onFullList: (Moment?) -> Unit = {},
) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    val all by repo.allItems.collectAsState(initial = emptyList())
    var momentIdx by rememberSaveable { mutableStateOf(initialMoment?.ordinal ?: -1) }
    var shelf by rememberSaveable { mutableStateOf(MythicShelf.NOW) }
    var text by rememberSaveable { mutableStateOf("") }
    var types by rememberSaveable { mutableStateOf(emptySet<MediaType>()) }
    var lengths by rememberSaveable { mutableStateOf(emptySet<Length>()) }
    var platforms by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var tagSel by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var favorites by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(Sort.SMART) }
    var view by remember { mutableStateOf(LibraryLocal.view(ctx)) }
    var filtersOpen by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val moment = Moment.entries.getOrNull(momentIdx)
    val filter = LibraryQuery.Filter(text = text, moment = moment, places = shelf.places, types = types, lengths = lengths, platforms = platforms, favoritesOnly = favorites, sort = sort, tags = tagSel)
    val list = remember(all, filter) { LibraryQuery.apply(all, filter) }
    val grid = view == LibraryView.GRID
    // D973 (owner pick 10): on the Up next shelf each moment shows its top 3; the rest is folded under "Later (n)".
    var laterOpen by rememberSaveable { mutableStateOf(false) }
    val folding = shelf == MythicShelf.UP_NEXT && !filter.searching && sort == Sort.SMART && filter.count - shelf.places.size <= 0
    val (top, later) = remember(list, folding) { if (folding) com.hobbies.tracker.data.UpNextFold.split(list) else list to emptyList() }
    val strips = if (laterOpen || later.isEmpty()) list else top

    MythicPage("Library", onBack = null, actions = {
        MythicIconButton(if (grid) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView, if (grid) "Show as strips" else "Show as a cover grid", {
            val next = if (grid) LibraryView.LIST else LibraryView.GRID
            view = next; LibraryLocal.setView(ctx, next)
        })
        Box {
            MythicIconButton(Icons.Outlined.MoreHoriz, "More library options", { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Full list and Up next order") }, onClick = { menu = false; onFullList(moment) })
                DropdownMenuItem({ Text("Paste a list") }, onClick = { menu = false; onBulk(moment ?: MythicLibraryRules.addMoment(all)) })
                DropdownMenuItem({ Text("New releases") }, onClick = { menu = false; onReleases() })
                HorizontalDivider()
                DropdownMenuItem({ Text((if (momentIdx == -1) "✓ " else "") + "All moments") }, onClick = { menu = false; momentIdx = -1 })
                Moment.entries.forEach { m -> DropdownMenuItem({ Text((if (moment == m) "✓ " else "") + m.label) }, onClick = { menu = false; momentIdx = m.ordinal }) }
                HorizontalDivider()
                MythicShelf.entries.drop(3).forEach { s -> DropdownMenuItem({ Text((if (shelf == s) "✓ " else "") + s.label) }, onClick = { menu = false; shelf = s }) }
            }
        }
    }) { top ->
        val t = LocalMythic.current
        val enter = MythicMotion.entry()
        val light = MythicMotion.loop(6400)
        Column(Modifier.fillMaxSize().padding(top = top + 6.dp, bottom = padding.calculateBottomPadding())) {
            Column(Modifier.padding(horizontal = Mythic.SIDE.dp)) {
                SearchField(text, { text = it }, "Find a title", filter.count - shelf.places.size > 0 || sort != Sort.SMART, onFilters = { filtersOpen = true })
                Spacer(Modifier.height(12.dp))
                if (!filter.searching) MythicTabs(MythicShelf.TABS.map { it.label }, MythicShelf.TABS.indexOf(shelf), { shelf = MythicShelf.TABS[it] })
                // Up next is an ordered queue: its order is changed on the full list (drag, Move up / down / top / bottom).
                if (shelf == MythicShelf.UP_NEXT && !filter.searching && list.size > 1)
                    MythicSecondary("Change the order", { onFullList(moment) }, Modifier.padding(top = 8.dp).fillMaxWidth(), icon = Icons.AutoMirrored.Outlined.ViewList)
                if (moment != null || shelf !in MythicShelf.TABS) Text(
                    listOfNotNull(moment?.label, shelf.takeIf { it !in MythicShelf.TABS }?.label).joinToString(" · ") + " · ${list.size} title" + (if (list.size == 1) "" else "s"),
                    color = t.muted, style = Mythic.small, modifier = Modifier.padding(top = 6.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.weight(1f)) {
                if (list.isEmpty()) Text(LibraryQuery.emptyText(filter, all.isEmpty()), color = t.muted, style = Mythic.body, modifier = Modifier.padding(24.dp))
                if (grid) LazyVerticalGrid(
                    GridCells.Adaptive(104.dp), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(strips, key = { it.id }) { item ->
                        Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Open ${item.title}") { onOpenItem(item.id) }) {
                            Cover(item, Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(12.dp)), emojiSize = 30)
                            Text(item.title, color = t.text, style = Mythic.small, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    if (later.isNotEmpty()) item(key = "later", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                        MythicSecondary(com.hobbies.tracker.data.UpNextFold.label(later.size, laterOpen), { laterOpen = !laterOpen }, Modifier.fillMaxWidth().semantics { contentDescription = com.hobbies.tracker.data.UpNextFold.spoken(later.size, laterOpen) }, minHeight = 48.dp)
                    }
                }
                else LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    itemsIndexed(strips, key = { _, it -> it.id }) { i, item ->
                        StoryStrip(item, Modifier.mythicEnter(enter, i.coerceAtMost(8)), light, i, onOpen = { onOpenItem(item.id) },
                            onFavorite = { scope.launch { repo.toggleFavorite(item.id) } },
                            onUpNext = { scope.launch { repo.moveTo(item.id, Place.UP_NEXT, false) } })
                    }
                    if (later.isNotEmpty()) item(key = "later") {
                        MythicSecondary(com.hobbies.tracker.data.UpNextFold.label(later.size, laterOpen), { laterOpen = !laterOpen }, Modifier.fillMaxWidth().semantics { contentDescription = com.hobbies.tracker.data.UpNextFold.spoken(later.size, laterOpen) }, minHeight = 48.dp)
                    }
                }
            }
            // Add title (primary, two lines like the V layout), Discover, Museum.
            Row(Modifier.fillMaxWidth().padding(horizontal = Mythic.SIDE.dp).padding(top = 4.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                MythicPrimary("Add\ntitle", { onAdd(moment ?: MythicLibraryRules.addMoment(all)) }, Modifier.width(100.dp).semantics { contentDescription = "Add a title" }, icon = Icons.Outlined.Add, minHeight = 64.dp)
                MythicSecondary("Discover", onDiscover, Modifier.weight(1f), icon = Icons.Outlined.Explore)
                if (com.hobbies.tracker.museum.Museum.enabled) MythicSecondary("Museum", onMuseum, Modifier.weight(1f), icon = Icons.Outlined.AccountBalance)
            }
        }
    }
    if (filtersOpen) ModalBottomSheet(onDismissRequest = { filtersOpen = false }, containerColor = Mythic.current.surface) {
        FiltersSheet(
            accent = Mythic.current.accent, all = all,
            sort = sort, onSort = { sort = it }, types = types, onTypes = { types = it }, lengths = lengths, onLengths = { lengths = it },
            platforms = platforms, onPlatforms = { platforms = it }, favorites = favorites, onFavorites = { favorites = it },
            tags = tagSel, onTags = { tagSel = it },
            onReset = { sort = Sort.SMART; types = emptySet(); lengths = emptySet(); platforms = emptySet(); tagSel = emptySet(); favorites = false },
        )
    }
}

/** The search line (47 high, radius 15): a magnifier in the accent, the field, and the filters button. */
@Composable
internal fun SearchField(text: String, onText: (String) -> Unit, hint: String, filtersOn: Boolean, onFilters: (() -> Unit)?) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 47.dp).clip(shape).background(t.surface.copy(alpha = 0.85f)).border(1.dp, t.line, shape).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, tint = t.accent, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text(hint, color = t.text.copy(alpha = 0.78f), style = Mythic.body.copy(fontSize = 15.5.sp))
            BasicTextField(text, onText, singleLine = true, textStyle = Mythic.body.copy(color = t.text), cursorBrush = SolidColor(t.accent),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint })
        }
        if (text.isNotEmpty()) MythicIconButton(Icons.Outlined.Close, "Clear search", { onText("") }, size = 18.dp)
        if (onFilters != null) MythicIconButton(Icons.Outlined.Tune, if (filtersOn) "Filters and sort, some on" else "Filters and sort", onFilters, tint = if (filtersOn) t.accent else t.text.copy(alpha = 0.85f))
    }
}

/**
 * One title as a landscape strip: its painted skin panorama, banner or cover (dimmed, never zoomed by motion) under a dark
 * scrim, the title in 19 sp, its real progress, and an open arrow. TalkBack: open, favourite, Up next actions.
 */
@Composable
private fun StoryStrip(item: Item, modifier: Modifier, light: androidx.compose.runtime.State<Float>, index: Int, onOpen: () -> Unit, onFavorite: () -> Unit, onUpNext: () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.PIC_RADIUS.dp)
    val progress = remember(item) { runCatching { ProgressView.of(item).main }.getOrDefault("") }
    val pano = SkinArt.remember("media_" + SkinPlusRules.key(item.title) + "_" + SkinPlusRules.word(t.skin))
    val momentArt = if (pano == null && item.bannerUrl.isNullOrEmpty()) SkinArt.remember(MythicLibraryRules.momentArt(item.moment, t.index)) else null
    val phase = remember(light, index) { object : androidx.compose.runtime.State<Float> { override val value get() = (light.value + index * 0.13f) % 1f } }
    Box(
        modifier.fillMaxWidth().height(86.dp).clip(shape).background(t.surface).border(1.dp, t.text.copy(alpha = 0.14f), shape)
            .clickable(role = Role.Button, onClickLabel = "Open", onClick = onOpen)
            .semantics(mergeDescendants = true) {
                contentDescription = item.title + ", " + progress
                stateDescription = if (item.isFavorite) "favourite" else ""
                customActions = listOfNotNull(
                    CustomAccessibilityAction(if (item.isFavorite) "Remove from favourites" else "Add to favourites") { onFavorite(); true },
                    if (item.place == Place.SOMEDAY) CustomAccessibilityAction("Move to Up next") { onUpNext(); true } else null,
                )
            },
    ) {
        Box(Modifier.matchParentSize().clearAndSetSemantics { }.vi2OrSweep(Vi2Fx.Panel.STRIP, index % 5, phase, Color.White, 0.12f)) {
            when {
                pano != null -> Image(pano, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.CenterEnd)
                !item.bannerUrl.isNullOrEmpty() -> coil.compose.AsyncImage(item.bannerUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                // No picture of its own: the skin's painted picture of the title's moment fills the strip (never a
                // small icon beside a hard edge); without even that, the cover as before.
                momentArt != null -> Image(momentArt, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else -> Row(Modifier.fillMaxSize()) {
                    Spacer(Modifier.weight(0.42f))
                    Cover(item, Modifier.weight(0.58f).fillMaxHeight().graphicsLayer { alpha = 0.75f }, emojiSize = 30)
                }
            }
            // The dark text scrim (left), so the title reads on any picture.
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xF2060B14), 0.45f to Color(0xB3060B14), 0.75f to Color(0x33060B14), 1f to Color.Transparent)))
        }
        Column(Modifier.align(Alignment.CenterStart).padding(start = 14.dp, end = 52.dp)) {
            Text(item.title, color = Color.White, style = Mythic.h3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(progress, color = Color.White.copy(alpha = 0.78f), style = Mythic.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Outlined.NorthEast, null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.align(Alignment.CenterEnd).padding(end = 18.dp).size(18.dp))
        if (item.isFavorite) Text("★", color = t.accent, fontSize = 14.sp, modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 10.dp))
    }
}

/** Library E's pure rules. */
internal object MythicLibraryRules {
    /**
     * Small fix (D892): Add (and Paste a list) with "All moments" starts on the moment of the title you added last (the
     * newest id), never always on In the car; Quick moments without any title. The add screen still lets you change it.
     */
    fun addMoment(items: List<com.hobbies.tracker.data.Item>): Moment = items.maxByOrNull { it.id }?.moment ?: Moment.QUICK

    /** The painted picture of a moment for a strip without its own: the study's moment art, then the bundled skin art. */
    fun momentArt(m: Moment, skin: Int): String {
        val study = when (m) { Moment.CAR -> "car"; Moment.QUICK -> "manga"; Moment.DECK -> "deck"; Moment.BIG_SCREEN -> "tv"; Moment.BEDTIME -> "bedtime"; else -> "" }
        val word = when (m) { Moment.CAR -> "car"; Moment.QUICK -> "quick"; Moment.KOBO -> "kobo"; Moment.DECK -> "deck"; Moment.BIG_SCREEN -> "tv"; Moment.BEDTIME -> "bedtime" }
        val bundled = if (skin == 1) "island_$word" else "moment_$word"
        // Archipelago has its own islands; Arena and Orbit share the moment paintings (Plus art first in Hobbies Test).
        val skinArt = if (skin == 1) listOf(bundled) else listOfNotNull("pmoment_$word".takeIf { word != "kobo" }, "moment_$word")
        return (listOfNotNull(study.takeIf { it.isNotEmpty() }?.let { "my_$it" }) + skinArt + "moment_$word").distinct().joinToString("|")
    }
}
