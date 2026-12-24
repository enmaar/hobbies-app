package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Recap
import com.hobbies.tracker.rpg.BigMoment
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.components.Confetti
import com.hobbies.tracker.ui.components.Cover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Restyle (D906): the pure rules of the finish screen in a new skin (unit-tested).
 */
internal object MythicFinishRules {
    /** One loot tile: the big value ("+800") and what it is ("gold"), with its symbol. */
    data class Tile(val value: String, val label: String, val symbol: String)

    /**
     * The reward lines of a completion (the exact lines the current look lists, [BigMoment.lines]) as tiles: "+800 gold",
     * "+8 gear pieces", "Rare sticker: Carbuncle", "Level 5! +1 skill point". A line it does not know becomes one tile with
     * the whole line, so nothing earned is ever left out.
     */
    fun tiles(lines: List<String>): List<Tile> = lines.filter { it.isNotBlank() }.map { l ->
        val s = l.trim()
        when {
            s.startsWith("+") && s.endsWith(" gold") -> Tile(s.removeSuffix(" gold"), "gold", "🪙")
            s.startsWith("+") && s.contains("gear") -> Tile(s.substringBefore(' '), "gear", "⚔️")
            s.contains(" sticker: ") -> Tile(s.substringAfter(": "), s.substringBefore(": ").lowercase(), "✨")
            s.startsWith("Level ") && s.contains("!") -> Tile(s.substringBefore("!"), s.substringAfter("! ", "").ifBlank { "level up" }, "⬆️")
            s.startsWith("+") -> Tile(s.substringBefore(' '), s.substringAfter(' ', ""), "✦")
            else -> Tile(s, "", "✦")
        }
    }

    /** The eyebrow over the title. */
    fun eyebrow(again: Boolean): String = if (again) "FINISHED AGAIN" else "BOSS DEFEATED"

    /** What the one line about the moment's next title says and offers (the same choices as the current look). */
    data class Next(val text: String, val link: String?, val action: RecapAction)

    fun next(moment: Moment, current: Item?, queued: Item?, phonePromotes: Boolean = ProgressRules.PHONE_PROMOTES): Next = when {
        current != null && moment != Moment.BEDTIME -> Next("New boss for ${moment.label}: ${current.title}. Nothing starts by itself.", "Choose another", RecapAction.CHOOSE)
        current != null -> Next("Current ${moment.label} pick: ${current.title}", null, RecapAction.NONE)
        queued != null && moment == Moment.BEDTIME && phonePromotes -> Next("Ready for tonight: ${queued.title}", "Choose another", RecapAction.CHOOSE)
        queued != null -> Next("Up next: ${queued.title}", "Make it the current pick", RecapAction.START)
        else -> Next("Nothing queued for ${moment.label} yet.", "Add something", RecapAction.ADD)
    }
}

/**
 * Restyle (D906): finishing a title in a new skin is one proud screen: the boss you beat on the skin's stage (its
 * defeated picture; the title's own picture when it has none), the title, every reward together as tiles, your stars with
 * an optional line to remember it by, the moment's next title in one line, and one Done button. It is the same recap as
 * the current look's (the same [onClose] answers: rating, note, quote and the next step), so nothing is saved or paid
 * differently; only how it looks changes.
 */
@Composable
internal fun MythicFinishDialog(
    r: Recap, item: Item, reward: BigMoment?, current: Item?, queued: Item?, full: Boolean,
    stars: Int, onStars: (Int) -> Unit, note: String, onNote: (String) -> Unit, quote: String, onQuote: (String) -> Unit,
    showQuote: Boolean, onShowQuote: () -> Unit, close: (RecapAction) -> Unit,
) {
    val t = Mythic.current
    var memo by remember(r.key) { mutableStateOf(note.isNotBlank() || quote.isNotBlank()) }
    val boss = rememberBeatenBoss(item)
    Dialog(onDismissRequest = { close(RecapAction.NONE) }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        CompositionLocalProvider(LocalMythic provides t) {
            Box(Modifier.fillMaxSize().background(t.canvas).semantics { contentDescription = "Boss defeated recap" }) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                    FinishStage(item, boss, t)
                    Column(Modifier.padding(horizontal = Mythic.SIDE.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(MythicFinishRules.eyebrow(r.again), color = t.accent, style = Mythic.eyebrow)
                        Spacer(Modifier.height(4.dp))
                        Text(item.title, color = t.text, style = Mythic.h2, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() })
                        Text("${item.moment.emoji} Finished ${finishedWords(r.finishedAt)}", color = t.muted, style = Mythic.small)
                        Spacer(Modifier.height(14.dp))
                        // Everything this completion earned, together (paid before this showed; never paid twice).
                        val tiles = MythicFinishRules.tiles(reward?.lines.orEmpty())
                        if (tiles.isNotEmpty()) LootTiles(tiles)
                        else if (r.again) Text("Its loot was earned the first time.", color = t.muted, style = Mythic.small)
                        Spacer(Modifier.height(14.dp))
                        // Optional memories: stars first, the line and the quote only when you ask for them.
                        FinishStars(stars, onStars)
                        if (memo) {
                            MemoriesFields(stars, onStars, note, onNote, quote, onQuote, showQuote, onShowQuote, withStars = false)
                        } else Text("Add a line to remember it", color = t.accent, style = Mythic.small,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { memo = true }.heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 15.dp))
                        Spacer(Modifier.height(10.dp))
                        val n = MythicFinishRules.next(r.moment, current, queued)
                        Text(n.text, color = t.muted, style = Mythic.small, textAlign = TextAlign.Center)
                        n.link?.let { l ->
                            Text(l, color = t.accent, style = Mythic.small, modifier = Modifier.clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) { close(n.action) }.heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 15.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        MythicPrimary("Done", { close(RecapAction.NONE) }, Modifier.fillMaxWidth(), minHeight = 56.dp)
                        Spacer(Modifier.height(16.dp))
                    }
                }
                if (full) Confetti(Modifier.fillMaxSize())
            }
        }
    }
}

/** The skin's stage with the beaten boss on it (or the title's own picture when it has no boss picture). */
@Composable
private fun FinishStage(item: Item, figure: ImageBitmap?, t: Mythic.Tokens) {
    val sky = SkinArt.remember(Mythic.sky(t))
    val pano = if (figure == null) SkinArt.remember("media_" + SkinPlusRules.key(item.title) + "_" + SkinPlusRules.word(t.skin)) else null
    val light = MythicMotion.loop(9000)
    Box(Modifier.fillMaxWidth().height(400.dp).clearAndSetSemantics { }) {
        when {
            figure != null -> {
                if (sky != null) Image(sky, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                // The painted cut-out stands free on the stage (rule 30), never in a box.
                Image(figure, null, Modifier.fillMaxSize().padding(top = 36.dp).silhouetteLight(light, t.accent, 1f, 0.18f),
                    contentScale = ContentScale.Fit, alignment = Alignment.BottomCenter)
            }
            pano != null -> Image(pano, null, Modifier.fillMaxSize().lightSweep(light), contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, -0.6f))
            !item.bannerUrl.isNullOrEmpty() -> coil.compose.AsyncImage(item.bannerUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else -> {
                // No title art yet: the skin's sky with the cover standing on it as a framed poster, never a bare emoji.
                if (sky != null) Image(sky, null, Modifier.fillMaxSize().lightSweep(light), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                val frame = RoundedCornerShape(Mythic.RADIUS.dp)
                Box(Modifier.align(BiasAlignment(0f, 0.25f)).size(150.dp, 210.dp).clip(frame).border(1.dp, t.accent.copy(alpha = 0.6f), frame)) {
                    Cover(item, Modifier.fillMaxSize(), emojiSize = 56)
                }
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.25f), 0.2f to Color.Transparent, 0.7f to Color.Transparent, 1f to t.canvas)))
    }
}

@Composable
private fun LootTiles(tiles: List<MythicFinishRules.Tile>) {
    val t = LocalMythic.current
    // Three to a row; more rewards wrap onto the next row.
    Column(verticalArrangement = Arrangement.spacedBy(Mythic.GAP.dp)) {
        tiles.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Mythic.GAP.dp)) {
                row.forEach { tile ->
                    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
                    Column(
                        Modifier.weight(1f).heightIn(min = 104.dp).clip(shape).background(t.surface.copy(alpha = 0.92f)).border(1.dp, t.line, shape)
                            .padding(horizontal = 8.dp, vertical = 12.dp).semantics(mergeDescendants = true) { },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        if (tile.symbol == "🪙") GoldCoin(28.dp) else Text(tile.symbol, fontSize = capSp(24.sp))
                        Spacer(Modifier.height(4.dp))
                        Text(tile.value, color = t.text, style = Mythic.bodyBold.capScale(), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (tile.label.isNotBlank()) Text(tile.label, color = t.muted, style = Mythic.small.capScale(), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun FinishStars(stars: Int, onStars: (Int) -> Unit) {
    val t = LocalMythic.current
    Row(Modifier.selectableGroup().semantics { contentDescription = "How was it? (optional)" }) {
        (1..5).forEach { n ->
            Text(if (n <= stars) "★" else "☆", color = if (n <= stars) com.hobbies.tracker.ui.theme.C.Amber else t.muted, fontSize = capSp(38.sp),
                modifier = Modifier.clip(RoundedCornerShape(50))
                    .semantics { contentDescription = "$n star${if (n == 1) "" else "s"}"; starState(n, stars)?.let { stateDescription = it } }
                    .selectable(selected = stars == n, role = Role.RadioButton) { onStars(if (stars == n) 0 else n) }.padding(5.dp))
        }
    }
}

/** The defeated picture of the boss [item] beat (null when it has none). Read off the main thread. */
@Composable
private fun rememberBeatenBoss(item: Item): ImageBitmap? {
    val ctx = LocalContext.current
    val rpg by ctx.rpgStore.state.collectAsState()
    val fight = remember(rpg, item.id) {
        rpg.stable.encounters[item.id.toString()].orEmpty().filter { it.wonAt > 0 }.maxByOrNull { it.wonAt }
    }
    val name = fight?.boss?.kind?.ifEmpty { null } ?: fight?.boss?.name?.ifEmpty { null }
    // A supplied clean full-body figure for exactly this boss first (Hobbies Test art), then the bundled defeated picture.
    val own = name?.let { SkinArt.remember("bossfig_" + SkinPlusRules.key(it)) }
    val bundled by produceState<ImageBitmap?>(null, fight?.boss?.kind) {
        val k = fight?.boss?.kind?.takeIf { it.isNotEmpty() } ?: return@produceState
        value = withContext(Dispatchers.IO) { runCatching { BundledBossArt.load(ctx, k, 4, full = true) }.getOrNull() }
    }
    return own ?: bundled
}

private fun finishedWords(t: Long): String =
    java.time.format.DateTimeFormatter.ofPattern("EEE d MMM, HH:mm").format(java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()))
