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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.clearAndSetSemantics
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
private val HP_RED: Color get() = C.Hp

/**
 * P5-07b (D386): the owner's imported paid picture of a creature kind (1 = its first half, 2 = battered), decoded off the
 * main thread at a bounded size and cached; null when none is imported (the real app then draws the fallback card).
 */
private object PaidBossArt {
    private val cache = LruCache<String, ImageBitmap>(6)
    /** Round 2 review: kinds known to have no imported picture at this import revision (a new import starts afresh). */
    private val none = java.util.Collections.synchronizedSet(HashSet<String>())
    /** The cached picture, without loading (round 2 F07: draw a known match at once instead of a stand-in). */
    fun peek(kind: String, n: Int): ImageBitmap? = cache.get("${com.hobbies.tracker.generation.PaidImport.revision.value}:$kind:$n")
    /** True only when an earlier load at this revision found no imported picture (so the bundled one may show at once). */
    fun knownAbsent(kind: String, n: Int): Boolean = "${com.hobbies.tracker.generation.PaidImport.revision.value}:$kind:$n" in none
    suspend fun load(ctx: android.content.Context, kind: String, n: Int): ImageBitmap? {
        val key = "${com.hobbies.tracker.generation.PaidImport.revision.value}:$kind:$n"
        cache.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            // D801: own bosses come at 640 px already (full size); kind art is sampled down as before.
            val own = ownBossId(kind)
            val f = runCatching { if (own != null) com.hobbies.tracker.generation.PaidImport.titleBossFile(ctx, own, n) else com.hobbies.tracker.generation.PaidImport.bossFile(ctx, kind, n) }.getOrNull()
                ?: run { none += key; return@withContext null }
            runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = if (own != null) 1 else 2 }) }.getOrNull()?.asImageBitmap()?.also { cache.put(key, it) }
        }
    }
}

/**
 * Phase 8 B1a (D788): the art slot for bundled Chronicle boss portraits (art request R3): assets/boss/boss_<kind>_<n>.webp,
 * e.g. boss_ink_wyrm_1 .. _4 (pristine, damaged, critical, defeated; owner's R3 delivery 2026-12-20, stored as WebP).
 * Kinds without bundled art return null and the existing fallbacks draw. A figure must be a cut-out (D318): a picture without transparency is refused.
 */
internal object BundledBossArt {
    // Round 2 review: 8, so the Home strip, the full view and the stage gallery don't push each other out.
    private val cache = LruCache<String, ImageBitmap>(8)
    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())
    /**
     * The cached picture without loading: the size asked for, else (for the full boss view) the half-size one already on
     * Home, so the same creature shows at once and the sharp one replaces it (round 2 F07). Null when not cached.
     */
    fun peek(kind: String, n: Int, full: Boolean): ImageBitmap? {
        val p = path(kind, n)
        return cache.get("$p@" + if (full) 1 else 2) ?: if (full) cache.get("$p@2") else null
    }
    /** True when this kind and stage is known to have no bundled picture (an earlier load found none). */
    fun knownMissing(kind: String, n: Int): Boolean = path(kind, n) in missing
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
 * A boss picture: the owner's paid picture of the creature kind when imported (P5-07b), else the bundled painted
 * portrait of that kind (B1a, R3), else the title's own cover with the stage's damage tint. Locked stages never reach here.
 *
 * Round 2 (F07, F11): one loader decides, so a stand-in can never flash before the right creature. While a picture
 * that may exist is loading, a quiet empty tile shows (a cached match of the same kind and stage shows at once; the
 * boss view starts from the Home-size one). Every change of title, kind, stage or size starts again from that state,
 * so an old creature never lingers. The Hobbies Test lab mock is no longer used here: a generic figure must not look
 * like the portrait of a differently named boss (the lab screens keep their own pictures).
 */
@Composable
private fun BossPicture(b: Boss, v: BossStages.View, modifier: Modifier, crop: Alignment = Alignment.TopCenter, stage: Int = v.stage, kind: String? = null, full: Boolean = false, open: Boolean = false) {
    val ctx = LocalContext.current
    val n = BossStages.mockPicture(stage, v.stages, b.dead && stage >= v.stages)
    val pn0 = com.hobbies.tracker.generation.PaidImport.bossStage(stage, v.stages, b.dead && stage >= v.stages)
    val imported by com.hobbies.tracker.generation.PaidImport.revision.collectAsState()
    // D801: a title with its own imported boss shows that boss in all four stage pictures instead of its creature kind.
    val own = ownBossKey(b)
    val k = own ?: kind?.takeIf { it.isNotEmpty() }
    val pn = if (own != null) n else pn0
    val pic = remember(b.item.id, k, n, pn, full, imported) {
        mutableStateOf(startPic(k, n, pn, full))
    }
    LaunchedEffect(b.item.id, k, n, pn, full, imported) {
        if (k == null) return@LaunchedEffect
        val art = PaidBossArt.load(ctx, k, pn) ?: BundledBossArt.load(ctx, k, n, full)
        pic.value = art?.let { BossPic.Art(it) } ?: BossPic.Fallback
    }
    when (val p = pic.value) {
        // A painted cut-out stands on a lifted plane with a soft warm glow behind it, so dark ink still separates.
        is BossPic.Art -> if (open) {
            // B1b round 2 (Art Director B1b-F03, Home only): the cut-out stands free in the panel, no tile, with one soft
            // still violet light behind it; scaled 6% so its painted edges (measured ~82% x 94% of the 1024 canvas for
            // the bundled art) fill the slot instead of transparent margin. Never animated.
            Box(modifier.background(Brush.radialGradient(listOf(Color(0x557A4FB0), Color.Transparent)))) {
                Image(
                    p.img, contentDescription = null, contentScale = ContentScale.Fit, alignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = 1.06f; scaleY = 1.06f },
                )
            }
        } else Box(modifier.background(Brush.radialGradient(listOf(C.ArtGlow, C.Sheet)))) {
            Image(p.img, contentDescription = null, contentScale = ContentScale.Fit, alignment = Alignment.BottomCenter, modifier = Modifier.fillMaxSize())
        }
        BossPic.Pending -> Box(modifier.let { if (open) it.clip(RoundedCornerShape(10.dp)) else it }.background(C.Sheet))
        BossPic.Fallback -> Box(modifier.let { if (open) it.clip(RoundedCornerShape(10.dp)) else it }.background(C.Line)) {
            Cover(b.item, Modifier.fillMaxSize(), emojiSize = 40, alignment = crop)
            // Missing art: the title's cover gets the stage's damage (a red tint that deepens per stage); never a spinner.
            val tint = BossStages.damageTint(stage, v.stages)
            if (tint > 0f) Box(Modifier.fillMaxSize().background(HP_RED.copy(alpha = tint * 0.5f)))
        }
    }
}

/**
 * D801: a title's own made-up boss (imported from the owner's private picture pack): its picture key ("own:<title id>"),
 * which [PaidBossArt] reads as the title's own stage pictures, and its name. Null when the title has none (kind art then).
 */
private const val OWN = "own:"
private fun ownBossId(key: String): Long? = key.takeIf { it.startsWith(OWN) }?.removePrefix(OWN)?.toLongOrNull()

/** The title's own boss once its four pictures are READY: read off the main thread, the remembered answer on the first frame. */
@Composable
private fun ownBoss(b: Boss): com.hobbies.tracker.generation.PaidPack.PackTitleBoss? {
    val ctx = LocalContext.current
    val imported by com.hobbies.tracker.generation.PaidImport.revision.collectAsState()
    val own by produceState(com.hobbies.tracker.generation.PaidImport.titleBossCached(b.item.id), b.item.id, imported) {
        value = withContext(Dispatchers.IO) { runCatching { com.hobbies.tracker.generation.PaidImport.titleBossReady(ctx, b.item.id) }.getOrNull() }
    }
    return own
}

@Composable
private fun ownBossKey(b: Boss): String? = ownBoss(b)?.let { OWN + b.item.id }

@Composable
internal fun ownBossName(b: Boss): String? = ownBoss(b)?.name

/** What [BossPicture] draws: a matching painted picture, a quiet tile while one may still load, or the honest cover. */
/**
 * Round 2 (F07, review): the first frame. A cached paid picture; the cached bundled one only when the kind is known to
 * have no paid picture (so a painting never swaps for the paid one); the cover fallback when both are known to be absent;
 * otherwise the neutral tile until the loader answers. Never another boss's picture: every key names this kind and stage.
 */
private fun startPic(k: String?, n: Int, pn: Int, full: Boolean): BossPic {
    if (k == null) return BossPic.Fallback
    PaidBossArt.peek(k, pn)?.let { return BossPic.Art(it) }
    if (!PaidBossArt.knownAbsent(k, pn)) return BossPic.Pending
    BundledBossArt.peek(k, n, full)?.let { return BossPic.Art(it) }
    return if (BundledBossArt.knownMissing(k, n)) BossPic.Fallback else BossPic.Pending
}

private sealed interface BossPic {
    data class Art(val img: ImageBitmap) : BossPic
    data object Pending : BossPic
    data object Fallback : BossPic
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
internal val HOME_HP: Color get() = C.HomeHp

/**
 * The source line of a Home boss strip. Round 2 (F09): its own strip names the real title first ("Test Series: Night
 * Shift · Bedtime", a readable secondary line right under the boss's name); inside the top pick's panel it is short.
 */
internal fun homeBossSource(hb: HomeBoss, inPanel: Boolean): String? =
    // B1b: inside the title's own panel the separator already says whose boss it is; TalkBack still hears "of this title".
    if (inPanel) null else "${hb.boss.item.title} · ${hb.boss.item.moment.label}"

/** B1b: the gold rarity stars of a boss ("★★★"), drawn apart from its tier name. */
internal fun homeBossStars(b: Boss): String = "★".repeat(b.tier.coerceIn(1, 5))

/** B1b: the words after the stars: "Elite · Manga". */
internal fun homeBossTierWords(b: Boss): String = "${b.tierName} · ${b.item.type.label}"

/** B1b: the warm gold of the boss's rarity stars (11:1 on the canvas). */
internal val BOSS_GOLD = Color(0xFFF6C36C)

/** The creature's name without the title (the strip already says which title): "Ink Wyrm"; "Boss" before a fight exists. */
internal fun homeBossName(hb: HomeBoss, own: String? = null): String = own ?: hb.fight?.boss?.kind?.ifEmpty { null } ?: hb.fight?.boss?.name?.ifEmpty { null } ?: "${hb.boss.tierName} boss"

/**
 * Phase 8 B2a (D792): the name the feedback lane gives a fight, the same words as the Home strip: the title's own boss
 * (D801) when its pictures are ready, else the fight's kind or name, else "<tier> boss". Off the main thread.
 */
internal suspend fun bossWords(c: android.content.Context, b: Boss, rpg: RpgState, now: Long): String {
    val own = withContext(Dispatchers.IO) { runCatching { com.hobbies.tracker.generation.PaidImport.titleBossReady(c, b.item.id) }.getOrNull() }?.name
    val f = fightOf(rpg, b, now)
    return homeBossName(HomeBoss(b, f, BossStages.view(b, f)), own)
}

/** "★★ Elite · Manga": the real tier stars and name and the kind of title. */
internal fun homeBossTier(b: Boss): String = "${"★".repeat(b.tier.coerceIn(1, 5))} ${b.tierName} · ${b.item.type.label}"

/** "2,400 / 6,000 HP" with the phone's digit grouping (sans numerals, from the boss snapshot only). */
internal fun homeBossHp(b: Boss): String {
    val f = java.text.NumberFormat.getIntegerInstance()
    return "${f.format(b.hp)} / ${f.format(b.maxHp)} HP"
}

/** What TalkBack hears for the strip, once: source, name, HP, stage or "Length unknown". Starts with "Boss" (smoke checks). */
internal fun homeBossSpoken(hb: HomeBoss, inPanel: Boolean, own: String? = null): String {
    val b = hb.boss
    val v = hb.view
    val stage = BossStages.label(v) + if (v.stages > 0 && !v.locked) " (preview)" else ""
    val src = if (inPanel) "of this title" else "of ${b.item.title}, ${b.item.moment.label}"
    val name = if (hb.fight == null && own == null) "" else homeBossName(hb, own) + " "
    return "Boss $name$src, ${b.tierName}, HP ${b.hp} of ${b.maxHp}, $stage"
}

/**
 * Phase 8 B1a Sanctuary Home (D788): the Home boss on the first view. A portrait (the creature's art when there is
 * some, else the title's cover with the stage's damage tint), the creature's name, where it comes from, the real HP
 * numbers with its tier, a labelled HP bar, and the stage line. [inPanel] = drawn inside the top pick's panel (the boss
 * of that same title); otherwise its own strip names the real source title and moment. Unknown length = the honest
 * words plus (B1b round 2, D791) the same HP bar as the boss view, never a % of the title. Values come only from the Home boss snapshot ([rememberHomeBoss]); tap opens the same boss view.
 *
 * Round 2 (Art Director F02, F03, F09): no separate "Boss ·" line; the name, then the source title (secondary, more
 * prominent than the tier), then HP with the tier beside it (wraps when it can't fit). With big text (over 1.3x) the
 * portrait gets smaller and the HP comes right after the name, so name and HP lead; nothing is cut or hidden.
 * No hit animation here (B2a).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun HomeBossStrip(hb: HomeBoss, inPanel: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val b = hb.boss
    val v = hb.view
    val known = v.stages > 0
    val big = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    val type = com.hobbies.tracker.ui.theme.W1
    val own = ownBossName(b)
    // Phase 8 B2a (D792): a confirmed hit on this very fight (its HP went down while the strip showed it) plays once,
    // Full motion only: local light and a soft recoil on the portrait, the ghost HP draining, the "−60 HP" figure.
    // Undo (HP back up), another boss taking the strip and the first look never play; nothing here is saved.
    val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
    val fightKey = BossHit.key(b)
    var ghostHp by remember { androidx.compose.runtime.mutableIntStateOf(b.hp) }
    val clock = remember { androidx.compose.animation.core.Animatable(BossHit.TOTAL_MS.toFloat()) }
    val hit by BossHit.hits.collectAsState()
    var played by remember { mutableStateOf<BossHit.Hit?>(null) }
    LaunchedEffect(hit, fightKey, b.hp) {
        val h = hit
        val go = h != played && BossHit.plays(h, fightKey, b.hp, motion, b.item.moment == com.hobbies.tracker.data.Moment.BEDTIME, System.currentTimeMillis(), BossHit.homeShownAt)
        if (com.hobbies.tracker.BuildConfig.IS_TEST && h != null && h.key == fightKey) android.util.Log.i("P8Hit", "hit=$h hp=${b.hp} motion=$motion shownAt=${BossHit.homeShownAt} play=$go")
        if (go) {
            played = h
            ghostHp = h!!.from
            clock.snapTo(0f)
            clock.animateTo(BossHit.TOTAL_MS.toFloat(), androidx.compose.animation.core.tween(BossHit.TOTAL_MS, easing = androidx.compose.animation.core.LinearEasing))
        } else if (clock.value < BossHit.TOTAL_MS) {
            // Final review F2: a hit cut short (Undo, another change within 650 ms) never leaves the light or tilt behind.
            clock.snapTo(BossHit.TOTAL_MS.toFloat())
        }
        ghostHp = b.hp
    }
    // Review F3/F6: read through derivedStateOf, so the strip recomposes twice per hit, not every frame.
    val playing by remember { androidx.compose.runtime.derivedStateOf { clock.value < BossHit.TOTAL_MS } }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(if (inPanel) 12.dp else 16.dp))
            .let { if (inPanel) it else it.background(C.Surface2) }
            .clickable(onClickLabel = "Open the boss", role = Role.Button, onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = homeBossSpoken(hb, inPanel, own) }
            .padding(horizontal = if (inPanel) 0.dp else 12.dp, vertical = if (inPanel) 8.dp else 10.dp),
        verticalAlignment = if (big) Alignment.Top else Alignment.CenterVertically,
    ) {
        // B1b round 2 (F03): 84 dp (was 72), the painted figure free-standing (see [BossPicture] open); 64 dp at big text.
        Box(Modifier.size(if (big) 64.dp else 84.dp)) {
            BossPicture(
                b, v,
                Modifier.fillMaxSize().graphicsLayer {
                    val r = BossHit.recoil(clock.value)
                    translationX = 4.dp.toPx() * r
                    rotationZ = 1.5f * r
                }.drawWithContent {
                    drawContent()
                    val l = BossHit.light(clock.value)
                    if (l > 0f) drawRect(Brush.radialGradient(listOf(Color(0xFFFFE2B8).copy(alpha = 0.55f * l), Color.Transparent), center = center, radius = size.minDimension * 0.6f))
                },
                crop = Alignment.Center, kind = hb.fight?.boss?.kind, open = true,
            )
            if (playing && ghostHp > b.hp) {
                val a = BossHit.delta(clock.value)
                Text(
                    "−${java.text.NumberFormat.getIntegerInstance().format(ghostHp - b.hp)} HP", color = HOME_HP,
                    style = type.meta.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                    modifier = Modifier.align(Alignment.TopEnd).graphicsLayer { alpha = a; translationY = -6.dp.toPx() * (clock.value / BossHit.TOTAL_MS) }
                        .clip(RoundedCornerShape(6.dp)).background(C.Bg.copy(alpha = 0.8f)).padding(horizontal = 4.dp, vertical = 1.dp)
                        .clearAndSetSemantics { },
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // B1b: a strong name (20 sp) with the gold rarity stars; the tier words stay beside the HP.
            Text(homeBossName(hb, own), color = C.Text, style = type.section.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 25.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            val source: @Composable () -> Unit = {
                homeBossSource(hb, inPanel)?.let { Text(it, color = C.Muted, style = type.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            val hp: @Composable () -> Unit = {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
                    Text(homeBossHp(b), color = C.Text, style = type.secondary.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), modifier = Modifier.align(Alignment.CenterVertically))
                    Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
                        Text(homeBossStars(b), color = BOSS_GOLD, style = type.meta)
                        Text(" " + homeBossTierWords(b), color = C.Muted, style = type.meta)
                    }
                }
            }
            // Big text: name and HP first (they must stay on the first view); the source follows.
            // B1b round 2 (F03): the bar draws exactly the HP numbers printed beside it (the boss snapshot's hp / maxHp,
            // the same bar the boss view always shows), also for an unknown length. It is never a % of the title: no percent
            // text is added and the stage line still says "Length unknown · won on the finish".
            val bar: @Composable () -> Unit = {
                Spacer(Modifier.height(4.dp))
                val max = b.maxHp.coerceAtLeast(1).toFloat()
                GlowBar(
                    b.hp / max, HOME_HP, height = 6.dp, announce = false, track = Color(0x33FFFFFF),
                    // B2a: the ghost of the HP just lost, draining 100-380 ms after a confirmed hit (Full motion only).
                    modifier = Modifier.drawWithContent {
                        drawContent()
                        if (ghostHp > b.hp && clock.value < BossHit.TOTAL_MS) {
                            val d = BossHit.drain(clock.value)
                            val from = b.hp / max
                            val to = from + (ghostHp - b.hp) / max * (1f - d)
                            val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                            val x0 = size.width * from; val x1 = size.width * to.coerceAtMost(1f)
                            drawRoundRect(
                                Color(0xFFFFD2C8).copy(alpha = 0.8f),
                                topLeft = androidx.compose.ui.geometry.Offset(if (rtl) size.width - x1 else x0, 0f),
                                size = androidx.compose.ui.geometry.Size((x1 - x0).coerceAtLeast(0f), size.height),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                            )
                        }
                    },
                )
            }
            // Big text: name, HP and its bar first (they must stay on the first view); the source follows.
            if (big) { hp(); bar(); Spacer(Modifier.height(2.dp)); source() } else { source(); if (!inPanel) Spacer(Modifier.height(2.dp)); hp(); bar() }
            Spacer(Modifier.height(4.dp))
            Text(
                BossStages.label(v) + if (known && !v.locked) " (preview)" else "", color = C.Faint,
                style = type.meta, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = C.Faint, modifier = Modifier.padding(start = 4.dp).let { if (big) it.padding(top = 16.dp) else it })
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
    val own = ownBossName(b)
    var artOnly by remember { mutableStateOf(false) }
    val still = com.hobbies.tracker.ui.fx.LocalMotion.current == com.hobbies.tracker.ui.fx.MotionLevel.OFF
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // B1a round 3 (F14): with Motion Off (Hobbies' setting or Android's "Remove animations") the boss view opens and
        // closes without Android's window fade; Full and Reduced keep the platform's short fade.
        val dialogView = androidx.compose.ui.platform.LocalView.current
        androidx.compose.runtime.SideEffect {
            if (still) (dialogView.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.setWindowAnimations(0)
        }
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
                    Text(own ?: fight?.boss?.name?.ifEmpty { null } ?: "Boss of ${Rpg.shortTitle(b.item.title)}", color = C.Text, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.weight(1f))
                    Text("Close", color = C.Violet, modifier = Modifier.clickable(onClick = onClose).semantics { role = Role.Button }.padding(8.dp))
                }
                BossPicture(b, v, Modifier.fillMaxWidth().aspectRatio(0.67f).clip(RoundedCornerShape(18.dp)).then(breathing())
                    .clickable(onClickLabel = "Show the picture only") { artOnly = true }, crop = Alignment.Center, kind = fight?.boss?.kind, full = true)
                Text("“${BossStages.line(BossStages.slot(v, b), b, v.stage)}”", color = C.Muted, fontSize = 14.sp)
                // AD B1b closeout item 2: a title's own boss (D801) has its own name and picture but no lore of its own, so the
                // creature kind's lore (e.g. "a brushstroke kitsune") would contradict it: shown only without an own boss.
                if (own == null) fight?.boss?.lore?.takeIf { it.isNotEmpty() }?.let { Text(loreArticle(it), color = C.Faint, fontSize = 13.sp) }
                GlowBar(b.hp / b.maxHp.coerceAtLeast(1).toFloat(), HP_RED, height = 10.dp)
                Text("HP ${b.hp} / ${b.maxHp} · ${"★".repeat(b.tier)} ${b.tierName}", color = C.Text, fontSize = 13.sp)
                Text(mediaLine(b), color = C.Muted, fontSize = 13.sp)
                Text(BossStages.label(v) + if (v.stages > 0 && !v.locked) " (preview until fights start)" else "", color = C.Muted, fontSize = 13.sp)
                Text(if (b.dead) "Defeated · loot ${b.drops}/9" else "Loot ${b.drops}/${b.dropCap} · a drop every 10% · finishing is a kill with a big loot drop", color = C.Faint, fontSize = 12.sp)
                history(rpg, b, own).takeIf { it.isNotEmpty() }?.let { h -> Text("Fights", color = C.Text, fontWeight = FontWeight.Bold); h.forEach { Text(it, color = C.Muted, fontSize = 12.sp) } }
                StageGallery(b, v, fight?.boss?.kind)
            }
        }
    }
}

private fun history(rpg: RpgState, b: Boss, own: String? = null): List<String> =
    rpg.stable.encounters[b.item.id.toString()].orEmpty().filter { it.run == b.run }.sortedBy { it.ord }.map { e ->
        val st = when (e.state) { Encounters.ACTIVE -> "in progress"; else -> if (e.legacy) "earlier" else "won" }
        // D801 + AD closeout item 2: the title's own boss names every fight of that title (display only; ids unchanged).
        "Fight ${e.ord}: ${own ?: e.boss.name.ifEmpty { "boss" }} · $st"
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

/**
 * B1a round 2 (F04): presentation only. Saved lore like "A Elite-sized ..." reads "An Elite-sized ..." on screen; the
 * saved text itself is never changed.
 */
internal fun loreArticle(lore: String): String =
    if (lore.length > 2 && lore.startsWith("A ") && lore[2].lowercaseChar() in "aeiou") "An " + lore.substring(2) else lore
