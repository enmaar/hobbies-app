package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.rpg.CardShelf
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.ui.AppState
import kotlin.math.PI
import kotlin.math.sin

/** Card book K's pockets and the fan's rules (unit-tested). */
object MythicCardRules {
    enum class Pocket(val label: String) { FAVOURITES("Favourites"), RECENT("Recently collected"), ALL("All cards") }

    /** The cards of a pocket: the cabinet in its order; the last nine gained; every card you own (no duplicates). */
    fun cards(all: List<CardShelf.Entry>, cabinet: List<String>, p: Pocket): List<CardShelf.Entry> = when (p) {
        Pocket.FAVOURITES -> cabinet.mapNotNull { id -> all.firstOrNull { it.id == id } }.distinctBy { it.id }
        Pocket.RECENT -> all.filter { it.owned && it.lastGain != null }.sortedByDescending { it.lastGain }.take(9)
        Pocket.ALL -> all.filter { it.owned }
    }

    /** The fan around [index]: (position −1/0/+1, list index), only cards that exist and never the same card twice. */
    fun fan(size: Int, index: Int): List<Pair<Int, Int>> = when {
        size <= 0 -> emptyList()
        size == 1 -> listOf(0 to 0)
        size == 2 -> listOf((if (index == 0) 1 else -1) to (1 - index), 0 to index)
        else -> listOf(-1 to (index - 1 + size) % size, 1 to (index + 1) % size, 0 to index)
    }

    /**
     * Where a card of the hand sits across the stage (fraction of its width): ±30 % beside the centre card; with only two
     * cards the pair is spread (front card a little left, the other clearly beside it) so neither hides the other.
     */
    fun shift(size: Int, pos: Int): Float = when {
        size == 2 -> if (pos == 0) -0.12f else 0.22f
        else -> pos * 0.30f
    }

    /** "2 of 9". */
    fun position(index: Int, size: Int) = if (size == 0) "0 of 0" else "${index + 1} of $size"

    /** The deal: card [i]'s arrival 0..1 at [ms] since entry (740 ms each, 65 ms apart, smooth). */
    fun deal(ms: Float, i: Int): Float = MythicMotion.smooth(((ms - 65f * i) / 740f).coerceIn(0f, 1f))
}

/**
 * Card book K · Hand of cards (D850): the chosen pocket as a fanned hand (the centre card large, its neighbours tilted
 * behind), dealt in on arrival, the centre card turning gently (±10°, 3.88 s); "2 of 9" with arrows and Inspect card (the
 * card's own detail: history, cabinet, craft, spoilers); three pockets (Favourites, Recently collected, All cards) that
 * lift softly. Search and the rarity filter are in the header row; the whole book (collections, crafting) is under ⋯.
 */
@Composable
fun MythicCardBookScreen(state: AppState, padding: PaddingValues, onBack: () -> Unit, onTools: (HeroSection?) -> Unit) {
    val data by rememberMythicHero()
    var menu by remember { mutableStateOf(false) }
    MythicPage("Card book", onBack, actions = {
        Box {
            MythicIconButton(Icons.Outlined.MoreHoriz, "More card book options", { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Whole card book (sets, crafting)") }, onClick = { menu = false; onTools(HeroSection.STICKERS) })
            }
        }
    }) { top ->
        val d = data ?: return@MythicPage
        CardBookBody(d.st, state, top, padding)
    }
}

@Composable
private fun CardBookBody(st: RpgState, state: AppState, top: androidx.compose.ui.unit.Dp, padding: PaddingValues) {
    val t = LocalMythic.current
    val all = remember(st, TestCards.on) { TestCards.entries(st) }
    val cabinet = remember(st) { CardShelf.cabinet(st) }
    var pocketIdx by rememberSaveable { mutableStateOf(if (cabinet.isEmpty()) 1 else 0) }
    var index by rememberSaveable(pocketIdx) { mutableStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var rarity by rememberSaveable { mutableStateOf<String?>(null) }
    var filterMenu by remember { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val pocket = MythicCardRules.Pocket.entries[pocketIdx]
    val cards = remember(all, cabinet, pocket, query, rarity) {
        MythicCardRules.cards(all, cabinet, pocket).filter { e ->
            (query.isBlank() || (!e.locked && e.name.contains(query.trim(), ignoreCase = true))) && (rarity == null || e.rarity.name == rarity)
        }
    }
    val i = index.coerceIn(0, (cards.size - 1).coerceAtLeast(0))
    opened?.let { o -> CardDetail(st, o, state) { opened = null } }
    val dealMs = remember { androidx.compose.animation.core.Animatable(0f) }
    val motionOn = com.hobbies.tracker.ui.fx.LocalMotion.current != com.hobbies.tracker.ui.fx.MotionLevel.OFF
    LaunchedEffect(pocketIdx, motionOn) {
        if (!motionOn) dealMs.snapTo(2000f) else { dealMs.snapTo(0f); dealMs.animateTo(2000f, androidx.compose.animation.core.tween(2000, easing = androidx.compose.animation.core.LinearEasing)) }
    }
    val sec = (LocalVi2Clock.current ?: rememberMythicSeconds()) // VI.2: reuse the page's one clock (no second frame loop)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = top + 2.dp, bottom = padding.calculateBottomPadding() + 16.dp).padding(horizontal = Mythic.SIDE.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(pocket.label, color = t.text, style = Mythic.h3, modifier = Modifier.weight(1f).semantics { heading() })
            MythicIconButton(Icons.Outlined.Search, if (searching) "Close search" else "Search your cards", { searching = !searching; if (!searching) query = "" })
            Box {
                MythicIconButton(Icons.Outlined.Tune, if (rarity != null) "Rarity filter, on" else "Rarity filter", { filterMenu = true }, tint = if (rarity != null) t.accent else t.text)
                DropdownMenu(filterMenu, { filterMenu = false }) {
                    DropdownMenuItem({ Text((if (rarity == null) "✓ " else "") + "Every rarity") }, onClick = { filterMenu = false; rarity = null })
                    HorizontalDivider()
                    Rarity.entries.reversed().forEach { r -> DropdownMenuItem({ Text((if (rarity == r.name) "✓ " else "") + r.label) }, onClick = { filterMenu = false; rarity = r.name; index = 0 }) }
                }
            }
        }
        if (searching) { SearchField(query, { query = it.take(40); index = 0 }, "Search your cards", false, onFilters = null); Spacer(Modifier.height(8.dp)) }
        Spacer(Modifier.height(4.dp))
        // The stage (374 high): the skin's light behind a fanned hand.
        val stage = SkinArt.remember(Mythic.sky(t))
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(374.dp).clip(RoundedCornerShape(Mythic.PIC_RADIUS.dp)).background(t.surface)
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(Mythic.PIC_RADIUS.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (stage != null) Image(stage, null, Modifier.fillMaxSize().graphicsLayer { alpha = 0.55f }.clearAndSetSemantics { }, contentScale = ContentScale.Crop, alignment = Alignment.BottomCenter)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, t.canvas.copy(alpha = 0.55f)))))
            if (cards.isEmpty()) Text(
                when { pocket == MythicCardRules.Pocket.FAVOURITES && query.isBlank() && rarity == null -> "No favourites yet. Open a card and keep it in your cabinet (up to nine)."; else -> "No cards here yet." },
                color = t.muted, style = Mythic.body, textAlign = TextAlign.Center, modifier = Modifier.padding(32.dp),
            )
            val w = 192.dp
            val h = 291.dp
            MythicCardRules.fan(cards.size, i).forEachIndexed { order, (pos, ci) ->
                val e = cards[ci]
                // Read inside the layer only (big test part 1): the deal moves the cards without recomposing the page.
                Box(Modifier.width(w).height(h).graphicsLayer {
                    val arrive = MythicCardRules.deal(dealMs.value, order)
                    translationX = MythicCardRules.shift(cards.size, pos) * maxWidth.toPx()
                    translationY = (1f - arrive) * 120.dp.toPx() + (if (pos != 0) 18.dp.toPx() else 0f)
                    rotationZ = kotlin.math.sign(MythicCardRules.shift(cards.size, pos)) * (if (pos == 0) 0f else 9f) // leans the way it sits
                    alpha = arrive * (if (pos == 0) 1f else 0.82f)
                    if (pos == 0) {
                        rotationY = if (motionOn) 10f * sin(2.0 * PI * (sec.value / 3.88f)).toFloat() else 0f
                        cameraDistance = 14f * density
                    }
                }) {
                    CardFrame(e, Modifier.fillMaxSize(), overlay = if (e.count > 0) Modifier.vi2Panel(Vi2Fx.Panel.FOIL, order) else Modifier, big = pos == 0, onOpen = if (pos == 0) ({ opened = e.id }) else ({ index = ci }))
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            MythicIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Previous card", { if (cards.isNotEmpty()) index = (i - 1 + cards.size) % cards.size })
            Text(MythicCardRules.position(i, cards.size), color = t.text, style = Mythic.bodyBold, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            MythicPrimary("Inspect card", { cards.getOrNull(i)?.let { opened = it.id } }, Modifier.width(164.dp), enabled = cards.isNotEmpty())
            Spacer(Modifier.weight(0.4f))
            MythicIconButton(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Next card", { if (cards.isNotEmpty()) index = (i + 1) % cards.size })
        }
        Spacer(Modifier.height(19.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MythicCardRules.Pocket.entries.forEachIndexed { pi, p ->
                PocketTile(p, MythicCardRules.cards(all, cabinet, p), pi == pocketIdx, sec, pi, Modifier.weight(1f)) { pocketIdx = pi; index = 0 }
            }
        }
    }
}

/** A pocket (167 high): three of its cards in a small fan, its name and a chevron; lifts 6 dp on a 3.1 s breath. */
@Composable
private fun PocketTile(p: MythicCardRules.Pocket, cards: List<CardShelf.Entry>, on: Boolean, sec: State<Float>, n: Int, modifier: Modifier, onPick: () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
    val motionOn = com.hobbies.tracker.ui.fx.LocalMotion.current != com.hobbies.tracker.ui.fx.MotionLevel.OFF
    Column(
        modifier.heightIn(min = 181.dp).graphicsLayer {
            translationY = if (motionOn) -6.dp.toPx() * (0.5f - 0.5f * kotlin.math.cos(2.0 * PI * ((sec.value + n * 0.5f) / 3.1f)).toFloat()) else 0f
        }.clip(shape).background(t.surface.copy(alpha = 0.92f)).border(if (on) 2.dp else 1.dp, if (on) t.accent else t.line, shape)
            .clickable(role = Role.Tab, onClick = onPick).semantics(mergeDescendants = true) { selected = on; contentDescription = "${p.label}, ${cards.size} cards" }
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The pocket's first cards as a small fanned hand (the V layout's pocket pictures).
        Box(Modifier.fillMaxWidth().height(96.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
            val shown = cards.take(3)
            shown.forEachIndexed { k, e ->
                val pos = k - (shown.size - 1) / 2f
                Box(Modifier.width(54.dp).height(80.dp).graphicsLayer { translationX = pos * 20.dp.toPx(); rotationZ = pos * 6f }) {
                    CardFrame(e, Modifier.fillMaxSize(), compact = true)
                }
            }
            if (shown.isEmpty()) Text("—", color = t.muted, style = Mythic.body)
        }
        Spacer(Modifier.height(10.dp))
        Text(p.label, color = t.text, style = Mythic.bodyBold.copy(fontSize = capSp(Mythic.small.fontSize)), textAlign = TextAlign.Center, minLines = 2, maxLines = 2)
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = t.text.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
    }
}
