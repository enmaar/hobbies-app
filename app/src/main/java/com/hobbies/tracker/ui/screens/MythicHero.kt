package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Toll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.NextReward
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState

/** What every Mythic hero screen reads: the worked-out hero, its save, the library snapshot and the settings. */
class MythicHeroData(val hero: Hero, val st: RpgState, val snap: Snapshot, val prefs: Settings, val readOnly: Boolean)

/**
 * The hero for the Mythic screens: the same derivation as the Hero tab (off the main thread), or null while it loads,
 * before a hero exists, or on an error (the caller shows the current look's answer then).
 */
@Composable
fun rememberMythicHero(): State<MythicHeroData?> = rememberMythicHeroResult().first

/** The hero for the Mythic screens and this caller's own last derivation error (shown as the current look's error card). */
@Composable
fun rememberMythicHeroResult(): Pair<State<MythicHeroData?>, Throwable?> {
    val ctx = LocalContext.current
    val st by ctx.rpgStore.state.collectAsState()
    val ro by ctx.rpgStore.readOnly.collectAsState()
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val prefs by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    val r = rememberHero(snap, st, prefs.unlocked, prefs.streakFreeze, "mythic")
    val h = r?.getOrNull()
    val s = snap
    return remember(h, st, s, prefs, ro) { mutableStateOf(if (h != null && s != null && st.cls != null) MythicHeroData(h, st, s, prefs, ro) else null) } to r?.exceptionOrNull()
}

/** Where the Hero C shortcuts lead (the NavHost routes of the Mythic screens). */
object MythicRoutes {
    const val COMPANIONS = "m/companions"
    const val VILLAGE = "world"
    const val WARDROBE = "m/wardrobe"
    const val CARDS = "m/cards"
    const val SANCTUARY = "m/sanctuary"
    /** The full Hero tools (the current look's Hero page: every part, quests, bosses, shop, skills…). */
    const val TOOLS = "herotools"
    /** The full statistics and settings lists (the current look's pages) under the Stats and Settings tabs. */
    const val STATS_ALL = "m/statsall"
    const val SETTINGS_ALL = "m/settingsall"
    const val LIBRARY_ALL = "m/libraryall"
    /** Routes that belong to the Hero tab (its tab stays lit; the dock and tabs stay). */
    val HERO = setOf(COMPANIONS, WARDROBE, CARDS, SANCTUARY, VILLAGE, TOOLS)

    /** A village place or shortcut ("hero:wardrobe") in the Mythic skins: its Mythic screen, else null (the usual way). */
    /** The tab a Mythic route lights up: Hero for its sub-screens, Stats and Settings for their full lists. */
    fun tabOf(route: String?): String? = when (route) {
        in HERO -> "hero"
        STATS_ALL -> "stats"
        SETTINGS_ALL -> "settings"
        LIBRARY_ALL -> "library"
        else -> route
    }

    fun forWorld(r: String): String? = when (r) {
        "hero:wardrobe" -> WARDROBE
        "hero:stickers" -> CARDS
        "hero:companions" -> COMPANIONS
        else -> null
    }
}

/**
 * Hero C · Hero shortcuts (D850): portrait and identity, level, streak and gold, XP and HP side by side, "Your world" with
 * two rows of two illustrated shortcuts (Companions, Village, Wardrobe, Card book), the next reward and All tools. No
 * progress logging here (the Continue bar stays on Home; D850 "no duplicate logging on Hero").
 */
@Composable
fun MythicHeroScreen(padding: PaddingValues, state: AppState, onOpen: (String) -> Unit, onTools: (HeroSection?) -> Unit) {
    val (dataState, failure) = rememberMythicHeroResult()
    val data by dataState
    val ctx = LocalContext.current
    val st by ctx.rpgStore.state.collectAsState()
    if (st.cls == null) { HeroScreen(padding, state); return } // the first-run class picker stays as it is
    // A deep link or a village shortcut ("hero/stickers", "Open bosses") opens the part it names (review D850): the
    // Mythic screen for wardrobe / card book / companions, else that part of the full Hero tools page.
    LaunchedEffect(state.heroSection) {
        val part = state.heroSection ?: return@LaunchedEffect
        val mythic = MythicRoutes.forWorld("hero:" + part.key)
        when {
            mythic != null -> { state.heroSection = null; onOpen(mythic) }
            part == HeroSection.OVERVIEW -> state.heroSection = null
            else -> onTools(part) // the tools page takes the request at once (Hero.kt), so Back here finds none
        }
    }
    var menu by remember { mutableStateOf(false) }
    var rewards by remember { mutableStateOf(false) }
    MythicPage("Hero", onBack = null, actions = {
        Box {
            MythicIconButton(Icons.Outlined.MoreHoriz, "More hero tools", { menu = true })
            DropdownMenu(menu, { menu = false }) {
                listOf(null to "All tools", HeroSection.QUESTS to "Quests and goals", HeroSection.BOSSES to "Bosses", HeroSection.SHOP to "Shop",
                    HeroSection.SKILLS to "Skills").forEach { (s, l) ->
                    DropdownMenuItem({ Text(l) }, onClick = { menu = false; onTools(s) })
                }
            }
        }
    }) { top ->
        val d = data ?: run { failure?.let { HeroError(PaddingValues(top = top, bottom = padding.calculateBottomPadding()), it) }; return@MythicPage }
        HeroPasses(d)
        if (rewards) MythicRewardsSheet(d) { rewards = false }
        HeroBody(d, top, padding.calculateBottomPadding(), onOpen, onTools) { rewards = true }
    }
}

/** The Hero tab's background passes that must keep running when it shows the Mythic layout (imports, wardrobe jobs). */
@Composable
private fun HeroPasses(d: MythicHeroData) {
    val ctx = LocalContext.current
    val calm = com.hobbies.tracker.generation.HeroCreator.calm(d.prefs)
    val shown = remember(d.st.stable.companions, d.st.stable.companionsFrom, d.snap.items) {
        if (com.hobbies.tracker.rpg.Companions.active(d.st.stable)) com.hobbies.tracker.rpg.Companions.withHero(d.st.stable, d.snap.items).map { it.first } else emptyList()
    }
    PaidPicturesPass(d.st, shown, calm, d.readOnly)
    // The rest of what the Hero tab runs on each visit (Hero.kt): private habit view, media card lists, private levels.
    val habitView by com.hobbies.tracker.habit.Habits.view.collectAsState()
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.hobbies.tracker.habit.Habits.refresh(ctx) } }
    val strengthStages = remember(habitView) { (1..5).count { habitView.claims.containsKey(com.hobbies.tracker.fitness.FitnessIds.muscle(it)) } }
    LaunchedEffect(calm) {
        if (com.hobbies.tracker.generation.Generation.textOn && !calm && !d.readOnly)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try { if (!com.hobbies.tracker.generation.MediaListJobs.autoOff(ctx)) com.hobbies.tracker.generation.MediaListJobs.pass(ctx) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { com.hobbies.tracker.system.CrashLog.error(ctx, "media lists", e) }
            }
    }
    val privateXp = if (com.hobbies.tracker.habit.Habits.anyOn(habitView)) habitView.privateXp else 0L
    val shownLevel = if (privateXp > 0) com.hobbies.tracker.habit.HeroDisplay.combined(d.hero.xp, privateXp.coerceAtMost(1_000_000_000L).toInt(), com.hobbies.tracker.rpg.Rpg::xpFor).level else d.hero.level
    LaunchedEffect(shownLevel, d.hero.level) {
        if (shownLevel > d.hero.level) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.hobbies.tracker.habit.Habits.recordLevels(ctx, d.hero.level, d.hero.xp, com.hobbies.tracker.rpg.Rpg::xpFor)
        }
    }
    androidx.compose.runtime.SideEffect {
        CompanionScene.shown = shown
        CompanionScene.driving = com.hobbies.tracker.ui.fx.Motion.driving(d.prefs)
    }
    LaunchedEffect(d.st.wardrobe.peak, d.st.wardrobe.v, d.st.identity.shown, calm, strengthStages) {
        if (com.hobbies.tracker.generation.Generation.enabled && !calm && com.hobbies.tracker.rpg.Wardrobe.active(d.st) && !d.readOnly)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { com.hobbies.tracker.generation.WardrobeJobs.pump(ctx, com.hobbies.tracker.fitness.FitnessLooks.bridge(ctx)) }
                    .onFailure { com.hobbies.tracker.system.CrashLog.error(ctx, "wardrobe pump", it) }
            }
    }
}

/** The supplied study portraits of the owner's painted hero (private), then the bundled still Knight. */
internal fun heroPortrait(t: Mythic.Tokens, level: Int): String = Mythic.art("gear${t.index}", SkinHeroRules.knight(level))

@Composable
private fun HeroBody(d: MythicHeroData, top: Dp, bottom: Dp, onOpen: (String) -> Unit, onTools: (HeroSection?) -> Unit, onRewards: () -> Unit) {
    val t = LocalMythic.current
    val h = d.hero
    val enter = MythicMotion.entry()
    val light = MythicMotion.loop(5200)
    val nf = remember { java.text.NumberFormat.getIntegerInstance() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val avail = maxHeight - top - bottom
        // The V rhythm: five equal gaps between the blocks (about 45 at 844 tall), never below 16.
        val gap = ((avail - 490.dp) / 4.6f).coerceIn(16.dp, 64.dp)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = top + 6.dp, bottom = bottom + 12.dp).padding(horizontal = Mythic.SIDE.dp),
        ) {
            // Identity row.
            Row(Modifier.fillMaxWidth().mythicEnter(enter, 0), verticalAlignment = Alignment.CenterVertically) {
                val pic = SkinArt.remember(heroPortrait(t, h.level))
                MythicPicture(pic, Modifier.size(91.dp).border(1.dp, t.line, RoundedCornerShape(11.dp)), radius = 11.dp, alignment = BiasAlignment(0f, -0.55f))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
                    Text(d.st.name, color = t.text, style = Mythic.h2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Level ${h.level} · ${h.streak}-day streak", color = t.muted, style = Mythic.small, maxLines = 2)
                }
                Row(
                    // 48 dp touch target around the 30 dp gold chip.
                    Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = "Open the shop") { onTools(HeroSection.SHOP) }
                        .semantics(mergeDescendants = true) { contentDescription = "${nf.format(h.state.gold)} gold" }
                        .padding(vertical = 9.dp)
                        .clip(RoundedCornerShape(20.dp)).background(Color(0xCC060B14)).border(1.dp, t.text.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                        .heightIn(min = 30.dp).padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Toll, null, tint = t.text, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(nf.format(h.state.gold), color = t.text, style = Mythic.label)
                }
            }
            Spacer(Modifier.height(gap))
            // XP and HP side by side (fills grow on entry).
            val xpF = if (h.xpForNext > 0) h.xpThisLevel / h.xpForNext.toFloat() else 1f
            val hpF = h.hp / h.maxHp.coerceAtLeast(1).toFloat()
            val fill = MythicMotion.smooth(((enter.value * 1400f - 250f) / 900f).coerceIn(0f, 1f))
            Row(Modifier.fillMaxWidth().mythicEnter(enter, 1), horizontalArrangement = Arrangement.spacedBy(Mythic.GAP.dp)) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "${h.xpThisLevel} of ${h.xpForNext} XP to level ${h.level + 1}" }) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        val xpText = "${nf.format(h.xpThisLevel)} / ${nf.format(h.xpForNext)} XP"
                        // Long numbers step down a size instead of being cut (the level label keeps its room).
                        Text(xpText, color = t.text, style = if (xpText.length > 13) Mythic.bodyBold.copy(fontSize = 13.5.sp) else Mythic.bodyBold, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(6.dp))
                        Text("Level ${h.level + 1}", color = t.muted, style = Mythic.small, maxLines = 1, softWrap = false)
                    }
                    Spacer(Modifier.height(7.dp))
                    MythicBar(xpF * fill, Brush.horizontalGradient(listOf(t.accent, lerpColor(t.accent, Color.White, 0.25f))), Modifier.fillMaxWidth())
                }
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "${h.hp} of ${h.maxHp} hit points" }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${h.hp} / ${h.maxHp} HP", color = t.text, style = Mythic.bodyBold, maxLines = 1, modifier = Modifier.weight(1f))
                        Icon(Icons.Outlined.FavoriteBorder, null, tint = t.text, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.height(7.dp))
                    MythicBar(hpF * fill, Brush.horizontalGradient(listOf(Color(0xFFFF6B7A), Color(0xFFFF8E8E))), Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.height(gap))
            MythicSection("Your world", "All tools ›", { onTools(null) }, Modifier.mythicEnter(enter, 2))
            Spacer(Modifier.height((gap - 12.dp).coerceAtLeast(8.dp)))
            // The Companions tile shows your first companion walking in the sanctuary light (its own art).
            val lead = remember(d.st.stable, d.snap.items) { if (com.hobbies.tracker.rpg.Companions.active(d.st.stable)) com.hobbies.tracker.rpg.Companions.withHero(d.st.stable, d.snap.items).firstOrNull()?.first else null }
            val tiles = listOf(
                Triple("Companions", if (lead != null) Mythic.art("garden${t.index}", SkinHeroRules.backdrop(t.skin)) else Mythic.art("pet${t.index}", SkinHeroRules.backdrop(t.skin)), MythicRoutes.COMPANIONS),
                Triple("Village", Mythic.art("map${t.index}", SkinHeroRules.backdrop(t.skin)), MythicRoutes.VILLAGE),
                Triple("Wardrobe", Mythic.art("gear${t.index}", SkinHeroRules.knight(h.level)), MythicRoutes.WARDROBE),
                Triple("Card book", Mythic.art("card2", "arena_encounter"), MythicRoutes.CARDS),
            )
            tiles.chunked(2).forEachIndexed { r, row ->
                if (r > 0) Spacer(Modifier.height(Mythic.GAP.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Mythic.GAP.dp)) {
                    row.forEachIndexed { c, (label, art, route) ->
                        val i = r * 2 + c
                        val img = SkinArt.remember(art)
                        // Each tile's light passes at its own moment (a staggered sweep, never a zoom).
                        val phase = remember(light, i) { derivedLoop(light, i * 0.21f) }
                        MythicPicture(
                            img,
                            Modifier.weight(1f).height(135.dp).mythicEnter(enter, 3 + i).lightSweep(phase, Color.White, 0.14f)
                                .clickable(role = Role.Button, onClickLabel = "Open $label") { onOpen(route) }
                                .semantics(mergeDescendants = true) { contentDescription = label },
                            scrim = true,
                            alignment = if (label == "Card book") BiasAlignment(0f, -0.4f) else Alignment.Center,
                        ) {
                            if (label == "Companions" && lead != null) Box(Modifier.align(Alignment.Center).padding(bottom = 10.dp).size(112.dp, 96.dp)) {
                                CompanionView(lead, if (com.hobbies.tracker.ui.fx.LocalMotion.current == com.hobbies.tracker.ui.fx.MotionLevel.OFF) 0f else 1f, sleep = false, signature = 0, clipFrom = -1) {}
                            }
                            Text(label, color = Color.White, style = Mythic.bodyBold.copy(fontSize = 15.5.sp), modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 10.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(gap))
            NextRewardLine(d, Modifier.mythicEnter(enter, 7), onRewards)
        }
    }
}

/** A loop offset by [shift] (0..1) for staggered light. */
private fun derivedLoop(base: State<Float>, shift: Float): State<Float> = object : State<Float> {
    override val value: Float get() = (base.value + shift) % 1f
}

/** "NEXT REWARD · 360 XP to level 10" as one line; tap = every next reward (pin and list, the current sheet). */
@Composable
private fun NextRewardLine(d: MythicHeroData, modifier: Modifier, onOpen: () -> Unit) {
    val t = LocalMythic.current
    val all = remember(d.hero, d.readOnly) { runCatching { NextReward.candidates(d.hero, d.readOnly) }.getOrDefault(emptyList()) }
    val shown = NextReward.pick(all, d.prefs.reward.pinned) ?: return
    MythicPanel(
        modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Show all next rewards", onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = "Next reward: " + shown.line },
        padding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 39.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.EmojiEvents, null, tint = t.accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text("NEXT REWARD", color = t.accent, style = Mythic.eyebrow)
                Text(shown.line, color = t.text, style = Mythic.bodyBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = t.text, modifier = Modifier.size(22.dp))
        }
    }
}

/** Every next reward with pinning: the current look's card, in a sheet. */
@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun MythicRewardsSheet(d: MythicHeroData, onClose: () -> Unit) {
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, containerColor = LocalMythic.current.surface) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) { NextRewardBar(d.hero, d.prefs, readOnly = d.readOnly) }
    }
}
