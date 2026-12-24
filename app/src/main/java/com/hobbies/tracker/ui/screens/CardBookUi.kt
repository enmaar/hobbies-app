package com.hobbies.tracker.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.hobbies.tracker.generation.CardArt
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.rpg.CardShelf
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.Crafting
import com.hobbies.tracker.rpg.MarkGuard
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.HoloSticker
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import kotlin.math.PI
import kotlin.math.sin

/**
 * P5-12 + P5-13 (design §3.5/§3.6, D231 tile on Hero, D232 look, D234 spoilers, D346 build picks): the card book.
 * Unified book with collection views, filters, search, set progress, the nine-card cabinet, card inspection with honest
 * history, and spoiler covers. Free local six-tier frames (D233: AI art arrives later through the picture queue).
 */
class CardBookPicks(val filter: MutableState<String>, val collection: MutableState<String?>, val rarity: MutableState<String?>, val query: MutableState<String>)

@Composable
fun rememberCardBookPicks(): CardBookPicks = CardBookPicks(
    rememberSaveable { mutableStateOf(CardShelf.Filter.ALL.name) },
    rememberSaveable { mutableStateOf<String?>(null) },
    rememberSaveable { mutableStateOf<String?>(null) },
    rememberSaveable { mutableStateOf("") },
)

private val Gold = listOf(Color(0xFF7A5A1E), Color(0xFFF3D27A), Color(0xFFB8892F), Color(0xFFFFE9A8), Color(0xFF8C6A26))

/** Frame thickness, glow and sparkle count grow with the tier (Common calm, Deity celestial). */
private fun tierOf(r: Rarity) = r.ordinal // 0..5

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.cardBook(st: RpgState, picks: CardBookPicks, now: Long, onOpen: (String) -> Unit) {
    val all = TestCards.entries(st)
    val filter = runCatching { CardShelf.Filter.valueOf(picks.filter.value) }.getOrDefault(CardShelf.Filter.ALL)
    val rarity = picks.rarity.value?.let { runCatching { Rarity.valueOf(it) }.getOrNull() }
    val shown = CardShelf.view(all, filter, picks.collection.value, rarity, picks.query.value, now)
    val progress = CardShelf.progress(all)
    item(key = "cb-info") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Card book: ${all.count { it.owned }} of ${all.size}", color = C.Text, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("All", picks.collection.value == null) { picks.collection.value = null }
                progress.forEach { (k, got, of) -> Chip("${CardShelf.label(k)} $got/$of", picks.collection.value == k) { picks.collection.value = if (picks.collection.value == k) null else k } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardShelf.Filter.entries.forEach { f -> Chip(f.label, filter == f) { picks.filter.value = f.name } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Rarity.entries.reversed().forEach { r -> Chip(r.label, rarity == r, Color(r.color)) { picks.rarity.value = if (rarity == r) null else r.name } }
            }
            OutlinedTextField(picks.query.value, { picks.query.value = it.take(40) }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Search your cards", color = C.Faint) })
            if (progress.any { it.first == CardShelf.MS }) SpoilerSwitch(st)
            Text("Tap a card you own to see it big and where it came from. Tilt your phone or drag across it to see the shine. Keep up to nine favourites in your cabinet. Tap a missing card to craft it from gold and spare copies.", color = C.Muted, fontSize = 12.sp)
        }
    }
    // Media cards B (D571): the shelves of the titles you are enjoying; nothing while switched off.
    mediaCards(st.stickers) { t, c -> c.spoiler && CardShelf.spoilMode(st.cards, "media/${t.key}") == CardShelf.HIDE && c.id !in st.cards.seen }
    val cab = CardShelf.cabinet(st)
    if (cab.isNotEmpty()) item(key = "cb-cabinet") { Cabinet(all.filter { it.id in cab }.sortedBy { cab.indexOf(it.id) }, onOpen) }
    if (shown.isEmpty()) item(key = "cb-empty") { Text("No cards here yet.", color = C.Faint, fontSize = 13.sp) }
    shown.chunked(3).forEachIndexed { i, row ->
        item(key = "cb-${row.first().id}-$i") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { e -> Box(Modifier.weight(1f)) { CardFrame(e, Modifier.fillMaxWidth(), onOpen = if (e.owned || e.locked || e.sticker != null) ({ onOpen(e.id) }) else null) } }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Chip(text: String, on: Boolean, tint: Color = C.Violet, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(if (on) tint.copy(alpha = 0.28f) else C.Surface)
        .border(1.dp, if (on) tint else C.Line, RoundedCornerShape(50))
        .clickable(role = Role.Checkbox) { onClick() }.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(text, color = if (on) C.Text else C.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun SpoilerSwitch(st: RpgState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val hide = CardShelf.spoilMode(st.cards, CardShelf.MS) == CardShelf.HIDE
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Milestone spoilers: " + if (hide) "hidden until you reveal them" else "shown", color = C.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = {
            scope.launch { ctx.rpgStore.changeCards(ctx.rpgStore.identityToken()) { CardShelf.setMode(it.cards, CardShelf.MS, if (hide) CardShelf.SHOW else CardShelf.HIDE) } }
        }) { Text(if (hide) "Show all" else "Hide spoilers") }
    }
}

@Composable
private fun Cabinet(cards: List<CardShelf.Entry>, onOpen: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("⭐ Cabinet ${cards.size}/${Cards.FAV_MAX}", color = C.Amber, fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            cards.forEach { e -> CardFrame(e, Modifier.width(96.dp), compact = true, onOpen = { onOpen(e.id) }) }
        }
    }
}

/** Kind words of a milestone card's template. */
private fun kindWord(kind: String) = when (kind) {
    "q25" -> "25 %"; "q50" -> "Halfway"; "q75" -> "75 %"; "vol" -> "Volume done"; "season" -> "Season done"; "arc" -> "Arc done"
    "finish" -> "Finished"; else -> kind
}

/**
 * D232: one card in its tier frame: an ornate gold frame (thicker per tier), a rarity name plate on top, a tier gem at the
 * bottom, corner ornaments, and a glow plus sparkles that grow per tier. Missing cards are dim silhouettes; a locked spoiler
 * card shows only the generic cover (no name, picture, silhouette or alt text). Sparkles move only with FULL motion.
 */
@Composable
fun CardFrame(
    e: CardShelf.Entry, modifier: Modifier = Modifier, compact: Boolean = false, big: Boolean = false, drag: State<Offset?>? = null,
    /** Media cards B (D572): an unlocked card you don't own yet may show its name. */
    nameShown: Boolean = false,
    /** Media cards B: the glyph in the picture area of a card with no picture (null = the milestone trophy). */
    centre: String? = null,
    /** Media cards B: what a screen reader says instead (never a hidden name). */
    spokenAs: String? = null,
    /** Media cards C1 (D655): the painted picture of an owned media card, when the picture library has it. */
    painted: String? = null,
    onOpen: (() -> Unit)? = null,
    /** Motion VI.2 (D873): a light drawn over the card face only, clipped to the card's own shape (replaces the sparkles). */
    overlay: Modifier = Modifier,
) {
    val col = Color(e.rarity.color)
    val tier = tierOf(e.rarity)
    val lit = e.owned && !e.locked
    val shape = RoundedCornerShape(if (big) 22.dp else 12.dp)
    // Pulse and sparkles only with FULL motion AND the holographic setting on FULL (Settings > Look; SOFT/OFF = still frame).
    val holo = com.hobbies.tracker.ui.theme.LocalUi.current.holoPref
    val moving = lit && tier >= Rarity.EPIC.ordinal && LocalMotion.current == MotionLevel.FULL && holo == com.hobbies.tracker.data.HoloPref.FULL
    val time: State<Float>? = if (moving) rememberInfiniteTransition(label = "card").animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "t") else null
    val spoken = spokenAs ?: when {
        e.locked -> "Hidden card, ${e.rarity.label}" + if (onOpen != null) ". Tap to open." else ""
        !e.owned -> "Missing card, ${e.rarity.label}"
        else -> "${e.name}, ${e.rarity.label}" + if (e.count > 1) ", ${e.count} copies" else ""
    }
    // D566: an owned, visible built-in sticker with an imported painted card shows that card whole (frame painted in).
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CardArt.load(ctx) } }
    val arts by CardArt.files.collectAsState()
    val art = painted?.takeIf { e.owned && !e.locked } ?: CardArt.shows(e.owned, e.locked, e.sticker?.set != null, e.id, arts)
    if (art != null) { PaintedCard(e, art, col, tier, time, modifier, big, onOpen, spoken, overlay); return }
    Column(
        modifier.aspectRatio(0.72f)
            .let { if (lit) it.tierGlow(col, tier, time) else it }
            .clip(shape)
            .then(overlay)
            .background(Brush.verticalGradient(listOf(if (lit) col.copy(alpha = 0.20f) else C.Surface, C.Bg)))
            .drawWithCache {
                // D940: the frame's gradients and gem paths are made once per size, not again on every frame of the
                // sparkles; drawn exactly as before.
                val frame = framePainter(col, tier, lit, big)
                onDrawWithContent { drawContent(); frame(); if (time != null && overlay == Modifier) sparkles(col, tier, time.value, e.id.hashCode()) }
            }
            .then(if (onOpen != null) Modifier.clickable(role = Role.Button) { onOpen() } else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(if (big) 18.dp else 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Name plate: the rarity, in its colour.
        Text(e.rarity.label.uppercase(), color = if (lit) col else C.Faint, fontSize = if (big) 13.sp else 8.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 8.dp, vertical = 1.dp))
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = if (big) 8.dp else 3.dp), contentAlignment = Alignment.Center) {
            when {
                e.locked -> Text("?", color = C.Faint, fontSize = if (big) 72.sp else 28.sp, fontWeight = FontWeight.Bold)
                e.sticker != null -> HoloSticker(e.sticker, e.owned, Modifier.fillMaxSize(), override = drag)
                centre != null -> Text(centre, color = C.Faint, fontSize = if (big) 72.sp else 28.sp, fontWeight = FontWeight.Bold)
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (e.mythic) "✦" else "🏆", fontSize = if (big) 56.sp else 22.sp)
                    Text(kindWord(e.cat?.kind ?: ""), color = if (lit) col else C.Faint, fontSize = if (big) 14.sp else 9.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
        if (!compact || big) Text(if (e.locked || (!e.owned && !nameShown)) "???" else e.name, color = if (lit) C.Text else C.Faint, fontSize = capSp(if (big) 20.sp else 11.sp),
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (e.count > 1 && !e.locked) Text("×${e.count}", color = col, fontSize = if (big) 13.sp else 10.sp)
        Spacer(Modifier.height(if (big) 14.dp else 6.dp)) // room for the gem
    }
}

/** D566: the imported painted card, whole (its own frame, plates and gem), with the tier glow behind and the copy count. */
@Composable
private fun PaintedCard(e: CardShelf.Entry, art: String, col: Color, tier: Int, time: State<Float>?, modifier: Modifier, big: Boolean, onOpen: (() -> Unit)?, spoken: String, overlay: Modifier = Modifier) {
    val ctx = LocalContext.current
    LaunchedEffect(art) { CardArt.drawnForTest++ }
    Box(
        modifier.aspectRatio(0.72f)
            .tierGlow(col, tier, time)
            .then(if (onOpen != null) Modifier.clickable(role = Role.Button) { onOpen() } else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        coil.compose.AsyncImage(
            model = remember(art) { coil.request.ImageRequest.Builder(ctx).data(java.io.File(art)).crossfade(false).build() },
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxHeight().aspectRatio(2f / 3f, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(if (big) 16.dp else 6.dp)).then(overlay),
        )
        if (e.count > 1) Text("×${e.count}", color = Color.White, fontSize = if (big) 14.sp else 10.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomEnd).padding(if (big) 10.dp else 4.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 6.dp, vertical = 1.dp))
    }
}

private fun DrawScope.glow(col: Color, tier: Int, t: Float) {
    if (tier == 0) return
    val (b, r) = glowBrush(col, tier, t, size, center)
    drawCircle(b, r)
}

private fun glowBrush(col: Color, tier: Int, t: Float, size: Size, center: Offset): Pair<Brush, Float> {
    val a = 0.06f + 0.05f * tier + if (tier >= 4) 0.06f * sin(t * 2 * PI).toFloat() else 0f
    val r = size.maxDimension * (0.45f + 0.04f * tier)
    val colors = if (tier == 5) listOf(Color(0xFFFFC850).copy(alpha = a), Color(0xFF7AD7FF).copy(alpha = a * 0.6f), Color.Transparent)
    else listOf(col.copy(alpha = a), Color.Transparent)
    return Brush.radialGradient(colors, center, r) to r
}

/**
 * The tier glow behind a card. D940: below Legendary (or standing still) the glow never changes, so its gradient is
 * made once per size; Legendary and Deity breathe with the card clock and are drawn as before.
 */
private fun Modifier.tierGlow(col: Color, tier: Int, time: State<Float>?): Modifier = drawWithCache {
    val still = if (tier != 0 && (tier < 4 || time == null)) glowBrush(col, tier, 0f, size, size.center) else null
    onDrawBehind { if (still != null) drawCircle(still.first, still.second) else glow(col, tier, time?.value ?: 0f) }
}

/** The card's frame, gem and corner ornaments with their gradients and paths made once ([drawWithCache]); same drawing as before. */
private fun CacheDrawScope.framePainter(col: Color, tier: Int, lit: Boolean, big: Boolean): DrawScope.() -> Unit {
    val s = if (big) 2f else 1f
    val w = (1.5f + 0.7f * tier) * s * density
    val cr = CornerRadius((if (big) 22f else 12f) * density)
    val gold = if (lit) Brush.linearGradient(Gold, Offset.Zero, Offset(size.width, size.height)) else Brush.linearGradient(listOf(C.Line, C.Line))
    val outer = Stroke(w); val inner = Stroke(0.8f * density * s)
    // Corner ornaments (from Very rare up): small gold diamonds.
    val corners = if (lit && tier >= Rarity.VERY_RARE.ordinal) {
        val d = (3f + tier) * s * density
        listOf(Offset(w * 2.4f, w * 2.4f), Offset(size.width - w * 2.4f, w * 2.4f), Offset(w * 2.4f, size.height - w * 2.4f), Offset(size.width - w * 2.4f, size.height - w * 2.4f)).map { c ->
            diamond(c, d) to Brush.linearGradient(Gold, c - Offset(d, d), c + Offset(d, d))
        }
    } else emptyList()
    // The tier gem at the bottom.
    val g = (4f + 1.2f * tier) * s * density
    val gc = Offset(size.width / 2, size.height - w - g * 0.9f)
    val gemOuter = diamond(gc, g * 1.15f); val gemOuterBrush = Brush.linearGradient(Gold, gc - Offset(g, g), gc + Offset(g, g))
    val gemInner = diamond(gc, g * 0.8f)
    val gemInnerBrush = if (lit) Brush.radialGradient(listOf(Color.White.copy(alpha = 0.9f), col, col.copy(alpha = 0.7f)), gc - Offset(g * 0.25f, g * 0.25f), g) else Brush.linearGradient(listOf(C.Surface2, C.Surface2))
    return {
        drawRoundRect(gold, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), cr, style = outer)
        if (lit) drawRoundRect(col.copy(alpha = 0.6f), Offset(w * 1.6f, w * 1.6f), Size(size.width - w * 3.2f, size.height - w * 3.2f), CornerRadius(cr.x * 0.8f), style = inner)
        for ((p, b) in corners) drawPath(p, b)
        drawPath(gemOuter, gemOuterBrush)
        drawPath(gemInner, gemInnerBrush)
    }
}

private fun diamond(c: Offset, r: Float) = Path().apply { moveTo(c.x, c.y - r); lineTo(c.x + r * 0.75f, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r * 0.75f, c.y); close() }

private fun DrawScope.sparkles(col: Color, tier: Int, t: Float, seed: Int) {
    val n = (tier - 2) * 3 // Epic 3, Legendary 6, Deity 9
    val rnd = java.util.Random(seed.toLong())
    repeat(n) { i ->
        val x = rnd.nextFloat() * size.width
        val y = rnd.nextFloat() * size.height
        val ph = (t + i / n.toFloat()) % 1f
        val a = (sin(ph * PI).toFloat()).coerceAtLeast(0f) * 0.9f
        val c = if (tier == 5) listOf(Color(0xFFFFC850), Color(0xFF7AD7FF), Color(0xFFFF7AB6))[i % 3] else Color.White
        drawCircle(c.copy(alpha = a), (1.2f + 1.3f * a) * density, Offset(x, y))
        drawCircle(col.copy(alpha = a * 0.3f), (3.5f * a) * density, Offset(x, y))
    }
}

/** A card shown big (zoom) with its history, cabinet and spoiler actions. Drag across it to move the shine (no sensor needed). */
@Composable
fun CardDetail(st: RpgState, id: String, state: AppState, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val e = remember(st, id, TestCards.on) { TestCards.entries(st).firstOrNull { it.id == id } }
    // The card can vanish while open (a restore or an online replacement): close from an effect, never while drawing.
    LaunchedEffect(e == null) { if (e == null) onClose() }
    if (e == null) return
    val drag = remember { mutableStateOf<Offset?>(null) }
    var confirmReveal by remember { mutableStateOf(false) }
    fun change(f: (RpgState) -> com.hobbies.tracker.rpg.CardBook?) {
        scope.launch {
            val r = ctx.rpgStore.changeCards(ctx.rpgStore.identityToken(), f)
            HeroCreator.words(r)?.let { state.toast(it) }
        }
    }
    if (confirmReveal) AlertDialog(
        onDismissRequest = { confirmReveal = false },
        title = { Text("Reveal this card?") },
        text = { Text("It may show a story moment you haven't reached yet. You can hide it again later.") },
        confirmButton = { TextButton(onClick = { confirmReveal = false; change { CardShelf.reveal(it.cards, id) } }) { Text("Reveal") } },
        dismissButton = { TextButton(onClick = { confirmReveal = false }) { Text("Keep hidden") } },
    )
    Dialog(onDismissRequest = onClose) {
        Column(Modifier.clip(RoundedCornerShape(24.dp)).background(C.Bg).verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CardFrame(e, Modifier.width(minOf(maxWidth, 300.dp)).pointerInput(id) {
                    fun at(p: Offset) = Offset((p.x / size.width) * 3f - 1.5f, (p.y / size.height) * 3f - 1.5f) * 0.6f
                    detectDragGestures(onDragStart = { drag.value = at(it) }, onDragEnd = { drag.value = null }, onDragCancel = { drag.value = null }) { ch, _ -> ch.consume(); drag.value = at(ch.position) }
                }, big = true, drag = drag)
            }
            Spacer(Modifier.height(10.dp))
            if (e.locked) {
                Text("A hidden spoiler card", color = C.Text, fontWeight = FontWeight.Bold)
                TextButton(onClick = { confirmReveal = true }) { Text("Reveal") }
            } else if (!e.owned) {
                Text(e.name, color = C.Text, fontWeight = FontWeight.Bold)
                Text("${e.rarity.label} · ${CardShelf.label(e.collection)} · missing", color = Color(e.rarity.color), fontSize = 13.sp)
                CraftBlock(st, e, state)
            } else {
                Text("${e.rarity.label} · ${CardShelf.label(e.collection)}" + if (e.count > 1) " · ×${e.count}" else "", color = Color(e.rarity.color), fontSize = 13.sp)
                if (e.preview) Text("Test preview: not yours yet, earn it to keep it", color = C.Faint, fontSize = 12.sp)
                Row {
                    val inCab = id in st.cards.fav
                    if (!e.preview && (inCab || e.owned)) TextButton(onClick = { change { s -> CardShelf.toggleFav(s, id) } }, enabled = inCab || st.cards.fav.size < Cards.FAV_MAX) {
                        Text(if (inCab) "Remove from cabinet" else "Add to cabinet")
                    }
                    if (inCab) {
                        TextButton(onClick = { change { CardShelf.moveFav(it.cards, id, -1) } }) { Text("◀") }
                        TextButton(onClick = { change { CardShelf.moveFav(it.cards, id, 1) } }) { Text("▶") }
                    }
                }
                if (e.cat?.spoiler == true && id in st.cards.seen) TextButton(onClick = { change { CardShelf.hide(it.cards, id) } }) { Text("Hide again") }
                UndoCraft(st, id, state)
                History(st, e)
            }
        }
    }
}

/** P5-14 (D229): the exact cost of a missing card and the craft button (with a confirm). */
@Composable
private fun CraftBlock(st: RpgState, e: CardShelf.Entry, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Review fix: re-quoted every minute too (a recent surprise copy becomes a spare once its Undo window ends).
    var tick by remember { mutableStateOf(System.currentTimeMillis() / 60_000) }
    LaunchedEffect(e.id) { while (true) { kotlinx.coroutines.delay(15_000); tick = System.currentTimeMillis() / 60_000 } }
    val q = remember(st, e.id, tick) { Crafting.quote(st, e.id, System.currentTimeMillis()) } ?: return
    // Review F4/F5: no craft button on a read-only hero or during a restore (the store refuses it anyway).
    val canChange = ctx.rpgStore.readOnly.collectAsState().value.not() && ctx.rpgStore.canChangeIdentity()
    // ChatGPT F02: the hero's token is taken when the confirm opens (not when it is pressed), so a confirm that outlives a
    // restore or an online replacement can never craft on the new hero.
    var confirm by remember { mutableStateOf<Pair<Crafting.Quote, MarkGuard.Token?>?>(null) }
    val spares = q.spares.joinToString(", ") { (k, n) -> (Stickers.card(k)?.name ?: k) + if (n > 1) " ×$n" else "" }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (Crafting.craftable(q.rarity)) {
            val copies = if (q.need == 1) "1 spare ${q.rarity.label.lowercase()} copy" else "${q.need} spare ${q.rarity.label.lowercase()} copies"
            Text("Craft it: 🪙 ${q.gold} + $copies" + if (q.near) " (half price: this set is nearly complete)" else "", color = C.Text, fontSize = 13.sp, textAlign = TextAlign.Center)
            if (spares.isNotEmpty()) Text("Uses: $spares. Your last copy of a card is never used.", color = C.Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
        q.why?.let { Text(it, color = C.Faint, fontSize = 12.sp, textAlign = TextAlign.Center) }
        if (q.why == null && canChange) com.hobbies.tracker.ui.components.TextAction("Craft this card", { confirm = q to ctx.rpgStore.identityToken() }, description = "Craft this card for ${q.gold} gold")
    }
    confirm?.let { (shown, token) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Craft ${e.name}?") },
            text = { Text("🪙 ${shown.gold} gold" + (if (spares.isNotEmpty()) " and $spares" else "") + ". Spare copies give no gold back. You can undo it for 5 minutes.") },
            confirmButton = { TextButton(onClick = {
                confirm = null
                scope.launch {
                    when (val r = ctx.rpgStore.craftCard(token, shown)) {
                        is RpgStore.Buy.Ok -> state.toast(r.text)
                        is RpgStore.Buy.No -> state.toast(r.why)
                    }
                }
            }) { Text("Craft") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Not now") } },
        )
    }
}

/** P5-14: Undo of the last craft, shown on that card while it can still be undone. */
@Composable
private fun UndoCraft(st: RpgState, id: String, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val e = Crafting.undoable(st, now)?.takeIf { it.d.stickers[id] == 1 } ?: return
    if (ctx.rpgStore.readOnly.collectAsState().value || !ctx.rpgStore.canChangeIdentity()) return
    // ChatGPT F02: bound to the hero the button was shown on and to exactly this craft.
    val token = remember(e.ref) { ctx.rpgStore.identityToken() }
    LaunchedEffect(e.seq) { while (true) { kotlinx.coroutines.delay(5_000); now = System.currentTimeMillis() } }
    TextButton(onClick = {
        scope.launch {
            when (val r = ctx.rpgStore.undoCraft(token, e.ref)) {
                is RpgStore.Buy.Ok -> state.toast(r.text)
                is RpgStore.Buy.No -> state.toast(r.why)
            }
        }
    }) { Text("Undo craft") }
}

@Composable
private fun History(st: RpgState, e: CardShelf.Entry) {
    val lines = remember(st.cards, e.id) { CardShelf.history(st.cards, e.id) }
    val df = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Where it came from", color = C.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        if (lines.isEmpty()) Text("No history yet.", color = C.Faint, fontSize = 12.sp)
        lines.take(20).forEach { l ->
            val whenText = when {
                l.at == null -> "date unknown"
                l.untilAt != null && l.untilAt != l.at -> "${df.format(Date(l.at))} – ${df.format(Date(l.untilAt))}"
                else -> df.format(Date(l.at))
            }
            val odds = CardShelf.odds(l.pull, l.luck, e.rarity, at = l.at)?.let { (r, c) ->
                "${e.rarity.label} chance ${pct(r)}, this card ${pct(c)}" + if (l.luck > 0) " (Lucky Star rank ${l.luck})" else ""
            }
            Column {
                Text(CardShelf.srcLabel(l.src) + (if (l.n > 1) " ×${l.n}" else "") + if (l.dup) " · duplicate" else "", color = C.Text, fontSize = 12.sp)
                Text(whenText + (odds?.let { " · $it" } ?: ""), color = C.Muted, fontSize = 11.sp)
            }
        }
        if (lines.size > 20) Text("…and ${lines.size - 20} older", color = C.Faint, fontSize = 11.sp)
        val used = CardShelf.usedCount(st.cards, e.id)
        if (used > 0) Text("$used ${if (used == 1) "copy" else "copies"} left the book (traded, undone or spent).", color = C.Faint, fontSize = 11.sp)
    }
}

private fun pct(x: Double): String = when {
    x >= 0.1 -> String.format(java.util.Locale.ROOT, "%.0f %%", x * 100)
    x >= 0.01 -> String.format(java.util.Locale.ROOT, "%.1f %%", x * 100)
    else -> String.format(java.util.Locale.ROOT, "%.2f %%", x * 100)
}
