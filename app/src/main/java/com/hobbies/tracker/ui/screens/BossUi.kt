package com.hobbies.tracker.ui.screens

import androidx.compose.material3.Icon

import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight

import androidx.compose.material.icons.Icons

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hobbies.tracker.data.CardDensity
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.rpg.Boss
import com.hobbies.tracker.rpg.BossStages
import com.hobbies.tracker.rpg.Encounter
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.GlowBar
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The boss's red HP colour (kept apart from the media progress colour, AC 8). */
private val HP_RED = Color(0xFFFF5A7A)

/**
 * P5-07a mock stage pictures: the P4-10 lab boss pictures, which only Hobbies Test carries (debug assets). The real app
 * has none, so it always draws the fallback card (D324). Decoded off the main thread, kept in a small cache.
 */
private object BossArt {
    private val cache = LruCache<Int, ImageBitmap>(4)
    private val names = listOf("boss-1-pristine", "boss-2-damaged", "boss-3-critical", "boss-4-defeated")

    suspend fun load(ctx: android.content.Context, n: Int): ImageBitmap? {
        cache.get(n)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { ctx.assets.open("${ArtLab.DIR}/cheap-${names[(n - 1).coerceIn(0, 3)]}.webp").use { BitmapFactory.decodeStream(it) } }
                .getOrNull()?.asImageBitmap()?.also { cache.put(n, it) }
        }
    }
}

/**
 * P5-07b (D386): the owner's imported paid picture of a creature kind (1 = its first half, 2 = battered), decoded off the
 * main thread at a bounded size and cached; null when none is imported (the real app then draws the fallback card).
 */
private object PaidBossArt {
    private val cache = LruCache<String, ImageBitmap>(6)
    suspend fun load(ctx: android.content.Context, kind: String, n: Int): ImageBitmap? {
        val key = "${com.hobbies.tracker.generation.PaidImport.revision.value}:$kind:$n"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            val f = runCatching { com.hobbies.tracker.generation.PaidImport.bossFile(ctx, kind, n) }.getOrNull() ?: return@withContext null
            runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = 2 }) }.getOrNull()?.asImageBitmap()?.also { cache.put(key, it) }
        }
    }
}

/**
 * Phase 8 B1a (D788): the art slot for bundled Chronicle boss portraits (art request R3): assets/boss/boss_<kind>_<n>.webp,
 * e.g. boss_ink_wyrm_1 .. _4 (pristine, damaged, critical, defeated; owner's R3 delivery 2026-12-20, stored as WebP).
 * Kinds without bundled art return null and the existing fallbacks draw. A figure must be a cut-out (D318): a picture without transparency is refused.
 */
internal object BundledBossArt {
    private val cache = LruCache<String, ImageBitmap>(4)
    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())
    fun path(kind: String, n: Int): String = "boss/boss_" + kind.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_') + "_${n.coerceIn(1, 4)}.webp"
    /**
     * [full] = the full 1024 px picture (the boss view, which fills the screen); otherwise half size (the 84 dp Home strip
     * and the stage gallery), so neither is blurred nor oversized.
     */
    suspend fun load(ctx: android.content.Context, kind: String, n: Int, full: Boolean = false): ImageBitmap? {
        val p = path(kind, n)
        val key = "$p@" + if (full) 1 else 2
        cache.get(key)?.let { return it }
        if (p in missing) return null
        return withContext(Dispatchers.IO) {
            val bmp = runCatching {
                ctx.assets.open(p).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = if (full) 1 else 2 }) }
            }.getOrNull()
            if (bmp == null || !bmp.hasAlpha()) { missing += p; null } else bmp.asImageBitmap().also { cache.put(key, it) }
        }
    }
}

/**
 * A boss picture: the owner's paid picture of the creature kind when imported (P5-07b), else the stage's mock picture
 * (Hobbies Test), else the title's own cover with the stage's damage tint. Locked stages never reach here (gallery).
 */
@Composable
private fun BossPicture(b: Boss, v: BossStages.View, modifier: Modifier, crop: Alignment = Alignment.TopCenter, stage: Int = v.stage, kind: String? = null, full: Boolean = false) {
    val ctx = LocalContext.current
    val n = BossStages.mockPicture(stage, v.stages, b.dead && stage >= v.stages)
    val pn = com.hobbies.tracker.generation.PaidImport.bossStage(stage, v.stages, b.dead && stage >= v.stages)
    val imported by com.hobbies.tracker.generation.PaidImport.revision.collectAsState()
    val paid by produceState<ImageBitmap?>(null, kind, pn, imported) { value = kind?.takeIf { it.isNotEmpty() }?.let { PaidBossArt.load(ctx, it, pn) } }
    val img by produceState<ImageBitmap?>(null, n) { value = BossArt.load(ctx, n) }
    val bundled by produceState<ImageBitmap?>(null, kind, n, full) { value = kind?.takeIf { it.isNotEmpty() }?.let { BundledBossArt.load(ctx, it, n, full) } }
    val pp = paid ?: bundled
    // A painted cut-out stands on a lifted plane with a soft warm glow behind it, so dark ink still separates (B1a
    // Sanctuary, review B4); the drawn fallback keeps its plain card.
    Box(modifier.background(if (pp != null) Brush.radialGradient(listOf(Color(0xFF4A3F55), C.Sheet)) else androidx.compose.ui.graphics.SolidColor(C.Line))) {
        val pic = img
        if (pp != null) Image(pp, contentDescription = null, contentScale = ContentScale.Fit, alignment = Alignment.BottomCenter, modifier = Modifier.fillMaxSize())
        else if (pic != null) Image(pic, contentDescription = null, contentScale = ContentScale.Crop, alignment = crop, modifier = Modifier.fillMaxSize())
        else Cover(b.item, Modifier.fillMaxSize(), emojiSize = 40, alignment = crop)
        // Missing art: the drawn card gets the stage's damage (a red tint that deepens per stage); never a spinner.
        val tint = BossStages.damageTint(stage, v.stages)
        if (pp == null && pic == null && tint > 0f) Box(Modifier.fillMaxSize().background(HP_RED.copy(alpha = tint * 0.5f)))
    }
}

/**
 * Slow breathing, only at the full motion level (review A2/B3: still while driving, at night, with Reduced motion or Off,
 * AC 8 and design §3 "Driving: Home card still"). Read in the draw phase only (review A1), so nothing recomposes per frame.
 */
@Composable
private fun breathing(): Modifier {
    if (LocalMotion.current != MotionLevel.FULL) return Modifier
    val t = rememberInfiniteTransition(label = "boss-breath")
    val s = t.animateFloat(1f, 1.025f, infiniteRepeatable(tween(2600), RepeatMode.Reverse), label = "s")
    return Modifier.graphicsLayer { val k = s.value; scaleX = k; scaleY = k }
}

/** What the Home card shows: the boss, its fight (once encounters are on) and its stage view. */
data class HomeBoss(val boss: Boss, val fight: Encounter?, val view: BossStages.View, val logs: List<LogEntry> = emptyList(), val seed: Long = 0)

/** The last Home boss, so returning to Home draws the card at once instead of making the +1 cards jump (review A3). */
private object HomeBossCache { @Volatile var last: HomeBoss? = null }

/** Verify L2: the kept card only for the same hero (a restore or a new hero never shows the old boss). */
private fun cached(rpg: RpgState): HomeBoss? = if (rpg.cls == null) null else HomeBossCache.last?.takeIf { it.seed == rpg.seed }

/**
 * The Home boss, worked out entirely off the main thread (the hero and the pick, review A7) so +1 keeps its speed (C11 A12).
 * Starts from the last result; null without a hero or a fighting title in a moment Home shows.
 */
@Composable
fun rememberHomeBoss(snap: Snapshot?, rpg: RpgState, settings: Settings): HomeBoss? {
    val ctx = LocalContext.current
    val h by produceState(cached(rpg), snap, rpg, settings) {
        val s = snap ?: return@produceState
        if (rpg.cls == null) { value = null; HomeBossCache.last = null; return@produceState }
        value = withContext(Dispatchers.Default) {
            runCatching {
                val hero = Rpg.hero(s, rpg, settings.unlocked, settings.streakFreeze)
                val now = nowPick(s, settings.ui, com.hobbies.tracker.data.WhatNow.bedtimeOf(settings))?.moment
                val visible = com.hobbies.tracker.data.HomeOrder.visible(settings.ui, now).toSet()
                BossStages.homeBoss(hero.bosses, s.logs, now, visible)?.let { b -> fightOf(rpg, b, hero.asOf).let { f -> HomeBoss(b, f, BossStages.view(b, f), s.logs, rpg.seed) } }
            }.onFailure { com.hobbies.tracker.system.CrashLog.error(ctx, "home boss", it) }.getOrNull()
        }
        HomeBossCache.last = value
    }
    return h
}

/** The fight of a boss, only once encounters are switched on (P5-06b). */
fun fightOf(rpg: RpgState, b: Boss, now: Long): Encounter? =
    if (Encounters.on(rpg.stable, now)) rpg.stable.encounters[b.item.id.toString()]?.firstOrNull { it.run == b.run && it.ord == b.seg } else null

/** Phase 8 B1a Sanctuary (D788): boss HP on Home, the brief's muted coral, always with its "HP" words beside it. */
internal val HOME_HP = Color(0xFFFF989B)

/** The source line of a Home boss strip: inside the top pick's panel, or its own strip naming the real title and moment. */
internal fun homeBossSource(hb: HomeBoss, inPanel: Boolean): String =
    if (inPanel) "Boss of this title" else "Boss · ${hb.boss.item.title} (${hb.boss.item.moment.label})"

/** The creature's name without the title (the strip already says which title): "Ink Wyrm"; "Boss" before a fight exists. */
internal fun homeBossName(hb: HomeBoss): String = hb.fight?.boss?.kind?.ifEmpty { null } ?: hb.fight?.boss?.name?.ifEmpty { null } ?: "${hb.boss.tierName} boss"

/** "★★ Elite · Manga": the real tier stars and name and the kind of title. */
internal fun homeBossTier(b: Boss): String = "${"★".repeat(b.tier.coerceIn(1, 5))} ${b.tierName} · ${b.item.type.label}"

/** "2,400 / 6,000 HP" with the phone's digit grouping (sans numerals, from the boss snapshot only). */
internal fun homeBossHp(b: Boss): String {
    val f = java.text.NumberFormat.getIntegerInstance()
    return "${f.format(b.hp)} / ${f.format(b.maxHp)} HP"
}

/** What TalkBack hears for the strip, once: source, name, HP, stage or "Length unknown". Starts with "Boss" (smoke checks). */
internal fun homeBossSpoken(hb: HomeBoss, inPanel: Boolean): String {
    val b = hb.boss
    val v = hb.view
    val stage = BossStages.label(v) + if (v.stages > 0 && !v.locked) " (preview)" else ""
    val src = if (inPanel) "of this title" else "of ${b.item.title}, ${b.item.moment.label}"
    val name = if (hb.fight == null) "" else homeBossName(hb) + " "
    return "Boss $name$src, ${b.tierName}, HP ${b.hp} of ${b.maxHp}, $stage"
}

/**
 * Phase 8 B1a Sanctuary Home (D788): the Home boss back on the first view. A portrait (the creature's art when there is
 * some, else the title's cover with the stage's damage tint), the creature's name, its tier, the real HP numbers and a
 * labelled HP bar, and the stage line. [inPanel] = drawn inside the top pick's panel (the boss of that same title);
 * otherwise it is its own strip that names the real source title and moment. Unknown length = the honest words and no
 * bar. Values come only from the Home boss snapshot ([rememberHomeBoss]); tap opens the same boss view as before.
 * No hit animation here (that is the next slice).
 */
@Composable
fun HomeBossStrip(hb: HomeBoss, inPanel: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val b = hb.boss
    val v = hb.view
    val known = v.stages > 0
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(if (inPanel) 12.dp else 16.dp))
            .let { if (inPanel) it else it.background(C.Surface2) }
            .clickable(onClickLabel = "Open the boss", role = Role.Button, onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = homeBossSpoken(hb, inPanel) }
            .padding(horizontal = if (inPanel) 0.dp else 12.dp, vertical = if (inPanel) 8.dp else 12.dp),
    ) {
        Text(
            homeBossSource(hb, inPanel), color = C.Faint, style = com.hobbies.tracker.ui.theme.W1.meta,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BossPicture(b, v, Modifier.size(84.dp).clip(RoundedCornerShape(8.dp)), crop = Alignment.Center, kind = hb.fight?.boss?.kind)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(homeBossName(hb), color = C.Text, style = com.hobbies.tracker.ui.theme.W1.section.copy(fontWeight = FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(homeBossTier(b), color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(homeBossHp(b), color = C.Text, style = com.hobbies.tracker.ui.theme.W1.secondary.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"))
                // A bar only for a known length (its HP falls as the title progresses); unknown = words only, never a fake amount.
                if (known) {
                    Spacer(Modifier.height(4.dp))
                    GlowBar(b.hp / b.maxHp.coerceAtLeast(1).toFloat(), HOME_HP, height = 6.dp, announce = false)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    BossStages.label(v) + if (known && !v.locked) " (preview)" else "", color = C.Faint,
                    style = com.hobbies.tracker.ui.theme.W1.meta, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = C.Faint, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

/** The media progress line, apart from the HP (AC 8); an exact % only when the length is known (G16). */
private fun mediaLine(b: Boss): String {
    val pct = Progress.fraction(b.item)?.takeIf { BossStages.exactProgress(b.item) }?.let { " · ${(it * 100).toInt()}%" } ?: ""
    return "📖 ${Progress.main(b.item)}$pct"
}

/**
 * The active boss overview (from the Home card or Hero › Bosses): full-height picture, tap = artwork only (all text
 * hidden), lore, HP, exact progress, the stage line, the loot preview, the fight history and the stage gallery.
 */
@Composable
fun BossOverview(b: Boss, fight: Encounter?, rpg: RpgState, logs: List<LogEntry>, onClose: () -> Unit) {
    val v = BossStages.view(b, fight)
    var artOnly by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = C.Bg, modifier = Modifier.fillMaxSize()) {
            if (artOnly) {
                Box(Modifier.fillMaxSize().clickable(onClickLabel = "Show the details") { artOnly = false }
                    .semantics { contentDescription = "Boss picture, ${BossStages.label(v)}" }) {
                    BossPicture(b, v, Modifier.fillMaxSize().then(breathing()), crop = Alignment.Center, kind = fight?.boss?.kind, full = true)
                }
                return@Surface
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fight?.boss?.name?.ifEmpty { null } ?: "Boss of ${Rpg.shortTitle(b.item.title)}", color = C.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.weight(1f))
                    Text("Close", color = C.Violet, modifier = Modifier.clickable(onClick = onClose).semantics { role = Role.Button }.padding(8.dp))
                }
                BossPicture(b, v, Modifier.fillMaxWidth().aspectRatio(0.67f).clip(RoundedCornerShape(18.dp)).then(breathing())
                    .clickable(onClickLabel = "Show the picture only") { artOnly = true }, crop = Alignment.Center, kind = fight?.boss?.kind, full = true)
                Text("“${BossStages.line(BossStages.slot(v, b), b, v.stage)}”", color = C.Muted, fontSize = 14.sp)
                fight?.boss?.lore?.takeIf { it.isNotEmpty() }?.let { Text(it, color = C.Faint, fontSize = 13.sp) }
                GlowBar(b.hp / b.maxHp.coerceAtLeast(1).toFloat(), HP_RED, height = 10.dp)
                Text("HP ${b.hp} / ${b.maxHp} · ${"★".repeat(b.tier)} ${b.tierName}", color = C.Text, fontSize = 13.sp)
                Text(mediaLine(b), color = C.Muted, fontSize = 13.sp)
                Text(BossStages.label(v) + if (v.stages > 0 && !v.locked) " (preview until fights start)" else "", color = C.Muted, fontSize = 13.sp)
                Text(if (b.dead) "Defeated · loot ${b.drops}/9" else "Loot ${b.drops}/${b.dropCap} · a drop every 10% · finishing is a kill with a big loot drop", color = C.Faint, fontSize = 12.sp)
                history(rpg, b).takeIf { it.isNotEmpty() }?.let { h -> Text("Fights", color = C.Text, fontWeight = FontWeight.Bold); h.forEach { Text(it, color = C.Muted, fontSize = 12.sp) } }
                StageGallery(b, v, fight?.boss?.kind)
            }
        }
    }
}

private fun history(rpg: RpgState, b: Boss): List<String> =
    rpg.stable.encounters[b.item.id.toString()].orEmpty().filter { it.run == b.run }.sortedBy { it.ord }.map { e ->
        val st = when (e.state) { Encounters.ACTIVE -> "in progress"; else -> if (e.legacy) "earlier" else "won" }
        "Fight ${e.ord}: ${e.boss.name.ifEmpty { "boss" }} · $st"
    }

/** Reached stages with their picture and where they start; locked ones only as a plain cover (B30-T03: no art, name or hint). */
@Composable
private fun StageGallery(b: Boss, v: BossStages.View, kind: String? = null) {
    if (v.stages == 0) return
    val g = BossStages.gallery(v)
    Text("Stages", color = C.Text, fontWeight = FontWeight.Bold)
    val cells = g.reached.map { it as Pair<Int, Int>? } + List(g.locked) { null }
    cells.chunked(4).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            row.forEach { c ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (c != null) {
                        BossPicture(b, v, Modifier.fillMaxWidth().aspectRatio(0.75f).clip(RoundedCornerShape(10.dp)), stage = c.first, kind = kind)
                        Text("Stage ${c.first} · ${c.second}%", color = C.Muted, fontSize = 11.sp)
                    } else {
                        LockedCover(Modifier.fillMaxWidth().aspectRatio(0.75f).clip(RoundedCornerShape(10.dp)))
                        Text("Locked", color = C.Faint, fontSize = 11.sp)
                    }
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun LockedCover(modifier: Modifier) {
    Box(modifier.background(C.Line), contentAlignment = Alignment.Center) { Text("?", color = C.Faint, fontSize = 22.sp) }
}
