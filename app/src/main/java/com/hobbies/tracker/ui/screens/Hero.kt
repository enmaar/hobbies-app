package com.hobbies.tracker.ui.screens

import androidx.compose.ui.draw.clipToBounds

import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.offset

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import com.hobbies.tracker.ui.components.HoloSticker
import com.hobbies.tracker.ui.components.TiltEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.appScope
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.rpg.Boss
import com.hobbies.tracker.rpg.Gear
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.HeroArt
import com.hobbies.tracker.rpg.HeroClass
import com.hobbies.tracker.rpg.Perk
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.Stat
import com.hobbies.tracker.rpg.Sticker
import com.hobbies.tracker.rpg.StickerSet
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.system.CrashLog
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.GlowBar
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.launch

@Composable
fun HeroScreen(
    padding: PaddingValues, state: AppState, onHabits: () -> Unit = {}, onWorld: () -> Unit = {}, onMuseum: () -> Unit = {},
    /** Screen fix 5 (D890): the Hero tools in a new skin (leaves the route); null = the current look's Hero tab. */
    onBack: (() -> Unit)? = null,
    /** Screen fix 5: the quiet Hero details page (imports, titles, loot log …) instead of the four tool pages. */
    details: Boolean = false,
    onDetails: (() -> Unit)? = null,
) {
    val mythicTools = onBack != null && Mythic.on
    val ctx = LocalContext.current
    // P4-15 (D161 option R): private habit XP is SHOWN on this screen only; the saved and synced hero never contains it.
    val habitView by com.hobbies.tracker.habit.Habits.view.collectAsState()
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.hobbies.tracker.habit.Habits.refresh(ctx) } }
    val st by ctx.rpgStore.state.collectAsState()
    val heroReadOnly by ctx.rpgStore.readOnly.collectAsState()
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val prefs by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    val s = snap
    // P7-09 PERF-5: the full hero derivation runs off the main thread; the screen keeps the last hero while a new one is worked out.
    val computed = rememberHero(s, st, prefs.unlocked, prefs.streakFreeze, "hero screen")
    // A deep-link request ("hero/stickers") is taken at once, also while loading or on an error, so a later Back never
    // finds it again (D850 review: the Mythic Hero C hands parts over through it).
    var requested by remember { mutableStateOf<HeroSection?>(null) }
    LaunchedEffect(state.heroSection) { state.heroSection?.let { requested = it; state.heroSection = null } }
    if (st.cls == null) { ClassPicker(padding); return }
    if (s == null) return
    val result = computed ?: return
    val hero = result.getOrNull() ?: run { HeroError(padding, result.exceptionOrNull()); return }
    // B15: the open part survives leaving the tab, rotation and the app being closed in the background.
    // Screen fix 5: the Mythic tools open on Quests (OVERVIEW is the details page there).
    var sectionKey by rememberSaveable { mutableStateOf(if (mythicTools && !details) HeroSection.QUESTS.key else HeroSection.OVERVIEW.key) }
    // A deep link ("hero/stickers") opens that part once.
    val tab = HeroSection.of(sectionKey) ?: HeroSection.OVERVIEW
    var opened by remember { mutableStateOf<String?>(null) }
    val cardPicks = rememberCardBookPicks()
    var breakDialog by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
    if (tab == HeroSection.STICKERS || tab == HeroSection.SHOP) TiltEffect()
    opened?.let { o -> CardDetail(st, o, state) { opened = null } }
    if (breakDialog) BreakDialog(prefs, hero.freezesLeft, onShop = { sectionKey = HeroSection.SHOP.key }) { breakDialog = false }
    // B15: Back (and Android's predictive back) from a part returns to the overview first, then leaves the tab.
    // The tiles come back into view, so you see where you are.
    // Screen fix 5 (D890): in the Mythic tools Back leaves for the new Hero page at once (one tap, never the old overview).
    androidx.activity.compose.BackHandler(enabled = tab != HeroSection.OVERVIEW && !mythicTools) {
        sectionKey = HeroSection.OVERVIEW.key
        // P5-02a: the next reward bar sits right below the hero card, so the tiles are one row further down.
        scope.launch { list.scrollToItem(if (heroReadOnly) 3 else 2) }
    }

    // Private XP shows only while a private habit is on: switching prayer off hides it (the data is kept, D161 review fix).
    val privateXp = if (com.hobbies.tracker.habit.Habits.anyOn(habitView)) habitView.privateXp else 0L
    val cosmetic = remember(habitView) { heroCosmetic() }
    // P5-05a: the fitness looks live only in the private box (read here on the phone, never saved in the hero file).
    // Review r1: like private XP (D161), they show only while the fitness habit is on (the data is kept).
    val fitnessLooks = remember(habitView, st.identity.id) { com.hobbies.tracker.fitness.FitnessLooks.shown(habitView, st.identity.id) }
    // P5-05a (Hobbies Test only, C06): due evolution looks are planned once and their mock pictures attached. Never in the
    // car or at bedtime (nothing is fetched then); safe to repeat (one job per trigger forever).
    val calmNow = com.hobbies.tracker.generation.HeroCreator.calm(prefs)
    val strengthStages = remember(habitView) { (1..5).count { habitView.claims.containsKey(com.hobbies.tracker.fitness.FitnessIds.muscle(it)) } }
    LaunchedEffect(st.wardrobe.peak, st.wardrobe.v, st.identity.shown, calmNow, strengthStages) {
        if (com.hobbies.tracker.generation.Generation.enabled && !calmNow && com.hobbies.tracker.rpg.Wardrobe.active(st) && !heroReadOnly)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { com.hobbies.tracker.generation.WardrobeJobs.pump(ctx, com.hobbies.tracker.fitness.FitnessLooks.bridge(ctx)) }.onFailure { CrashLog.error(ctx, "wardrobe pump", it) } }
    }
    // Media cards C2/C3b-5 (design §8.5, §9): Hobbies Test asks the free mock routes; the real app has a text queue only once
    // its gateway exists (release) and asks nothing while media cards are switched off (D634/D654).
    LaunchedEffect(calmNow) { // review C2: once per screen visit (an install must not chain the next ask)
        if (com.hobbies.tracker.generation.Generation.textOn && !calmNow && !heroReadOnly)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try { if (!com.hobbies.tracker.generation.MediaListJobs.autoOff(ctx)) com.hobbies.tracker.generation.MediaListJobs.pass(ctx) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { CrashLog.error(ctx, "media lists", e) }
            }
    }
    // Private level cards: each level the combined bar reaches beyond the hero's own is recorded once (never a notification).
    val shownLevel = if (privateXp > 0) com.hobbies.tracker.habit.HeroDisplay.combined(hero.xp, privateXp.coerceAtMost(1_000_000_000L).toInt(), Rpg::xpFor).level else hero.level
    LaunchedEffect(shownLevel, hero.level) {
        if (shownLevel > hero.level) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.hobbies.tracker.habit.Habits.recordLevels(ctx, hero.level, hero.xp, Rpg::xpFor)
        }
    }

    val all = Stickers.all
    val counts = HeroCounts(
        bossesAlive = hero.bosses.count { it.fighting },
        questsDone = hero.quests.count { it.done && !it.skipped },
        questsTotal = hero.quests.count { !it.skipped },
        stickersOwned = all.count { (st.stickers[it.id] ?: 0) > 0 } + com.hobbies.tracker.rpg.PackCatalog.current.count { (st.stickers[it.id] ?: 0) > 0 },
        stickersTotal = all.size + com.hobbies.tracker.rpg.PackCatalog.current.size,
        skillPoints = hero.skillPoints,
        gold = hero.state.gold,
        companions = remember(st.stable.companions, s.items) { com.hobbies.tracker.rpg.Companions.withHero(st.stable, s.items).size },
    )
    // P5-08a: who stands around the hero in the living scene (newest activity first; the scene rotates past 3).
    val companionsWithHero = remember(st.stable.companions, st.stable.companionsFrom, s.items) {
        if (com.hobbies.tracker.rpg.Companions.active(st.stable)) com.hobbies.tracker.rpg.Companions.withHero(st.stable, s.items).map { it.first } else emptyList()
    }
    // P5-05b / P5-07b / P5-08b (D385–D387): imported paid pictures into the library, due looks attached, pieces loaded.
    PaidPicturesPass(st, companionsWithHero, calmNow, heroReadOnly)
    androidx.compose.runtime.SideEffect {
        CompanionScene.shown = companionsWithHero
        CompanionScene.driving = false // D884 (owner): scenes move while driving too
    }
    val onBreak = prefs.pausedSince.isNotEmpty()
    // Where the chosen part starts in the list: hero card, optional read-only note, then either the break card (on a
    // break) or the break link (after the tiles), and the tiles. Always 3 items, plus the read-only note.
    // P5-02a: plus the next reward bar below the hero card (an item even when it draws nothing).
    val contentIndex = 4 + (if (heroReadOnly) 1 else 0)
    // A deep link ("hero/stickers") opens that part once and brings it into view, like tapping its tile.
    // (Two steps: clearing the request restarts the first effect, so the scroll runs in its own effect.)
    var jumps by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(requested) {
        val part = requested ?: return@LaunchedEffect
        sectionKey = part.key
        jumps++
        requested = null
    }
    LaunchedEffect(jumps) {
        if (jumps == 0) return@LaunchedEffect
        kotlinx.coroutines.delay(100) // let the part's rows be laid out first
        list.scrollToItem(if (mythicTools) 0 else contentIndex) // the Mythic tools pages start at their top
    }

    val sectionItems: androidx.compose.foundation.lazy.LazyListScope.(HeroSection) -> Unit = { part ->
        when (part) {
            HeroSection.OVERVIEW -> { item(key = "ov-you") { YourHeroCard(st, state, prefs, heroReadOnly) }; item(key = "ov-paid") { PaidPicturesCard(st, state, prefs, heroReadOnly) }; item(key = "ov-vault") { VaultCard(st, state, heroReadOnly) }; item(key = "ov-fav") { FavouriteCard(st, prefs, heroReadOnly) }; if (prefs.ranks) item(key = "ov-ranks") { RanksOverviewCard(hero, heroReadOnly) }; item(key = "ov-stats") { StatsCard(hero) }; item(key = "ov-titles") { TitlesCard(hero) }; item(key = "ov-log") { LogCard(st) } }
            HeroSection.BOSSES -> {
                val alive = hero.bosses.filter { it.fighting }
                val dead = hero.bosses.filter { it.dead }
                item(key = "b-info") { Text("Every 10% drops loot. Finishing a title is a kill with a big loot drop.", color = C.Muted, fontSize = 13.sp) }
                // P5-06a: encounters (only once switched on): the fight, its stage and boss, and the family victories.
                val sr = hero.state.stable
                val encOn = com.hobbies.tracker.rpg.Encounters.on(sr, hero.asOf)
                fun fightOf(b: Boss) = if (encOn) sr.encounters[b.item.id.toString()]?.firstOrNull { it.run == b.run && it.ord == b.seg } else null
                if (encOn) item(key = "b-families") { FamiliesCard(com.hobbies.tracker.rpg.Encounters.families(sr)) }
                alive.forEach { b -> item(key = "b${b.item.id}") { BossCard(b, fightOf(b), st, s.logs) } }
                if (dead.isNotEmpty()) item(key = "b-dead") { Text("Defeated (${dead.size})", color = C.Text, fontWeight = FontWeight.Bold) }
                dead.take(30).forEach { b -> item(key = "d${b.item.id}") { BossCard(b, fightOf(b), st, s.logs) } }
            }
            HeroSection.QUESTS -> { item(key = "q") { QuestsCard(hero, state) }; item(key = "goals") { GoalsCard(hero, state) } }
            HeroSection.SHOP -> { item(key = "shop") { ShopCard(hero, state) } }
            HeroSection.WARDROBE -> { item(key = "wardrobe") { WardrobeCard(hero, state, prefs, heroReadOnly, fitnessLooks) } }
            HeroSection.COMPANIONS -> companionItems(st.stable, s.items, state, prefs, heroReadOnly, st)
            HeroSection.SKILLS -> { item(key = "skills") { SkillsCard(hero, state) } }
            HeroSection.STICKERS -> cardBook(st, cardPicks, System.currentTimeMillis()) { opened = it }
        }
    }

    // Screen fix 5 (D890): the Mythic Hero tools: four short pages with tabs, or the quiet details page.
    if (mythicTools) {
        MythicHeroTools(
            padding, tab, details, hero, st, heroReadOnly, list, onBack!!, onPick = { sectionKey = it.key; scope.launch { list.scrollToItem(0) } }, onDetails = onDetails,
            detailsTop = {
                if (heroReadOnly) item(key = "hero-readonly") {
                    Text("Your hero lives on another phone now. Here it is shown as it is online; rewards, the shop and gear happen on that phone.", color = C.Muted, fontSize = 12.sp)
                }
                item(key = "hero-talk") { TalkLine(hero, s.items, s.logs, prefs) }
                if (onBreak) item(key = "hero-break") { BreakRow(prefs) } else item(key = "hero-break-link") { BreakLink(hero.freezesLeft) { breakDialog = true } }
                if (com.hobbies.tracker.habit.Habits.anyOn(habitView)) item(key = "hero-habits") { HabitsHeroTile(onHabits) }
                if (com.hobbies.tracker.museum.Museum.enabled) item(key = "hero-museum") { MuseumHeroTile(onMuseum) }
            },
            sections = sectionItems,
        )
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "hero-card") {
            HeroCard(hero, privateXp, cosmetic, fitnessLooks, ranks = if (prefs.ranks) prefs else null) { t ->
                // P1: the Arena rail's quick routes open their part like its tile does.
                sectionKey = t.key
                scope.launch { if (motion == com.hobbies.tracker.ui.fx.MotionLevel.OFF) list.scrollToItem(contentIndex) else list.animateScrollToItem(contentIndex) }
            }
        }
        // P5-05a (design §3.3): a calm "new look ready" note (no sound, no pop-up) until the Wardrobe is opened. Inside the
        // next-reward item, so the list positions (contentIndex) stay as they were.
        val readyLooks = st.wardrobe.looks.count { it.state == com.hobbies.tracker.rpg.Wardrobe.READY && it.trigger != com.hobbies.tracker.rpg.Wardrobe.BASE } + fitnessLooks.count { it.state == com.hobbies.tracker.rpg.Wardrobe.READY }
        if (tab == HeroSection.WARDROBE) com.hobbies.tracker.ui.fx.Seen.put("wardrobe-ready", readyLooks)
        val newest = (st.wardrobe.looks.filter { it.state == com.hobbies.tracker.rpg.Wardrobe.READY && it.trigger != com.hobbies.tracker.rpg.Wardrobe.BASE }.map { it.at } + fitnessLooks.filter { it.state == com.hobbies.tracker.rpg.Wardrobe.READY }.map { it.at }).maxOrNull() ?: 0L
        val newLook = readyLooks > (com.hobbies.tracker.ui.fx.Seen.get("wardrobe-ready") ?: 0) && System.currentTimeMillis() - newest < 86_400_000L && !calmNow
        // P5-02a (D178): the next reward bar, a read-only line on Hero (Home only behind a Settings switch).
        item(key = "hero-next") {
            Column {
                NextRewardBar(hero, prefs, readOnly = heroReadOnly)
                if (newLook) Text("✨ A new look is ready in your Wardrobe.", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp).clickable(onClickLabel = "Open the wardrobe", role = androidx.compose.ui.semantics.Role.Button) { sectionKey = HeroSection.WARDROBE.key })
                CompanionLine(st.stable, s.items, calmNow) { sectionKey = HeroSection.COMPANIONS.key }
                TalkLine(hero, s.items, s.logs, prefs) // P6-04a: characters talk (switch, Hobbies Test only for now)
                // P6-05: the way into the village (Hobbies Test only while G06/G22 are open); inside this item, so the
                // list positions (contentIndex) stay as they were.
                if (WorldLive.live) Text("🏘️ Visit your village", color = C.Muted, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 6.dp).heightIn(min = 48.dp).clickable(onClickLabel = "Open the village") { onWorld() })
            }
        }
        if (heroReadOnly) item(key = "hero-readonly") {
            // B04b: another phone is the hero's writer (you recovered your profile there).
            Text("Your hero lives on another phone now. Here it is shown as it is online; rewards, the shop and gear happen on that phone.", color = C.Muted, fontSize = 12.sp)
        }
        // B15: while you are on a break, the card says so (with "I'm back"); otherwise the break is a small link below the tiles.
        if (onBreak) item(key = "hero-break") { BreakRow(prefs) }
        item(key = "hero-tiles") {
            HeroTiles(tab, counts) { t ->
                sectionKey = t.key
                // Bring the chosen part into view (straight there when motion is off).
                scope.launch {
                    if (motion == com.hobbies.tracker.ui.fx.MotionLevel.OFF) list.scrollToItem(contentIndex) else list.animateScrollToItem(contentIndex)
                }
            }
        }
        if (!onBreak) item(key = "hero-break-link") { BreakLink(hero.freezesLeft) { breakDialog = true } }
        if (com.hobbies.tracker.habit.Habits.anyOn(habitView)) item(key = "hero-habits") { HabitsHeroTile(onHabits) }
        // P6-08: the museum's entry from Hero (only where the museum is switched on).
        if (com.hobbies.tracker.museum.Museum.enabled) item(key = "hero-museum") { MuseumHeroTile(onMuseum) }
        sectionItems(tab)
    }
}

/**
 * B15: the parts of the Hero screen as tiles that wrap onto new rows (never cut off at the edge). Each tile shows its
 * count; with bigger text there are fewer tiles per row, down to one. Every tile is at least 56 dp high.
 */
@Composable
private fun HeroTiles(selected: HeroSection, counts: HeroCounts, onPick: (HeroSection) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val cols = HeroSections.columns(maxWidth.value, scale)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            HeroSection.entries.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                    row.forEach { t ->
                        val sel = t == selected
                        val hot = HeroSections.highlight(t, counts)
                        Column(
                            Modifier.weight(1f).fillMaxHeight().heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (sel) C.Violet.copy(alpha = 0.22f) else C.Surface)
                                .border(1.dp, if (sel) C.Violet.copy(alpha = 0.7f) else Color.Transparent, RoundedCornerShape(16.dp))
                                .clickable(role = androidx.compose.ui.semantics.Role.Tab) { onPick(t) }
                                .semantics(mergeDescendants = true) {
                                    this.selected = sel
                                    contentDescription = HeroSections.spoken(t, counts, sel)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text("${t.emoji} ${t.label}" + if (hot) " •" else "", color = if (sel) C.Violet else C.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            HeroSections.badge(t, counts)?.let { Text(it, color = if (hot) C.Amber else C.Muted, fontSize = 12.sp) }
                        }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** B15: the break as a small secondary action (it was a big card above everything). Still one tap away. */
@Composable
private fun BreakLink(freezes: Int, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Open") { onOpen() }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("🏖️ Break & streak freezes", color = C.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        if (freezes > 0) Text("❄️ $freezes", color = Color(0xFF8EC9FF), fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
        Text("›", color = C.Muted, fontSize = 18.sp)
    }
}

/** B15: what a break and a streak freeze do, with the button to start a break. */
@Composable
private fun BreakDialog(prefs: Settings, freezes: Int, onShop: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = C.Surface2,
        title = { Text("🏖️ Holiday or sick?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Take a break: missed days won't count. Your streak, HP and XP stay safe until you tap \"I'm back\".", color = C.Text, fontSize = 14.sp)
                Text(
                    if (freezes > 0) "❄️ You have $freezes streak freeze${if (freezes > 1) "s" else ""}. Each one saves a single missed day by itself."
                    else "❄️ Streak freezes save a single missed day by themselves. You can buy them in the Shop.",
                    color = C.Muted, fontSize = 13.sp,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ctx.appScope.launch {
                    // B03b: a break starts on the current game day (04:00 to 04:00), like the streak.
                    if (prefs.pausedSince.isEmpty()) ctx.repo.prefs.startPause(com.hobbies.tracker.rpg.Rpg.today())
                    com.hobbies.tracker.widget.WidgetUpdater.update(ctx)
                }
                onClose()
            }) { Text("Take a break", color = C.Violet, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onShop(); onClose() }) { Text("Shop", color = C.Muted) }
                TextButton(onClick = onClose) { Text("Not now", color = C.Muted) }
            }
        },
    )
}

// ---------------------------------------------------------------------------------------------

/** Shown instead of closing the app when the hero can't be worked out. */
@Composable
internal fun HeroError(padding: PaddingValues, e: Throwable?) {
    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 24.dp)) {
        Text("🐞 Your hero couldn't load", style = MaterialTheme.typography.headlineSmall, color = C.Text)
        Spacer(Modifier.height(6.dp))
        Text("The problem was written down and sent to your online profile, so it can be fixed. The rest of the app keeps working.", color = C.Muted)
        Spacer(Modifier.height(10.dp))
        Text(e?.toString().orEmpty(), color = C.Faint, fontSize = 12.sp)
    }
}

@Composable
private fun ClassPicker(padding: PaddingValues) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pick by remember { mutableStateOf<HeroClass?>(null) }
    var fav by remember { mutableStateOf<com.hobbies.tracker.data.Moment?>(null) }
    val prefs by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 20.dp, bottom = padding.calculateBottomPadding() + 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("⚔️ Create your hero", style = MaterialTheme.typography.headlineMedium, color = C.Text)
            Spacer(Modifier.height(4.dp))
            Text("Your hobbies become an adventure. Pick a class for your look and title, and your favourite hobby: it earns +20% XP. Everything you've already done counts, so you won't start at level 1.", color = C.Muted)
        }
        HeroClass.entries.forEach { c ->
            item {
                val sel = pick == c
                Surface(
                    shape = RoundedCornerShape(20.dp), color = if (sel) Color(c.color).copy(alpha = 0.18f) else C.Surface,
                    border = if (sel) BorderStroke(2.dp, Color(c.color)) else null,
                    modifier = Modifier.fillMaxWidth().selectable(selected = sel, role = androidx.compose.ui.semantics.Role.RadioButton) { pick = c },
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(c.emoji, fontSize = 34.sp)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(c.label, color = C.Text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text("Starts with: ${c.weapons[0]}", color = C.Faint, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        item {
            val choices = com.hobbies.tracker.data.Moment.entries.filter { com.hobbies.tracker.data.MomentSwitch.isOn(it, prefs.ui) }
            com.hobbies.tracker.ui.components.ChoiceRow(
                title = "Favourite hobby", hint = "+20% XP from it. You can change it later.",
                options = choices.map { "${it.emoji} ${it.label}" }, selected = choices.indexOf(fav),
            ) { fav = choices[it] }
        }
        item {
            OutlinedTextField(
                value = name, onValueChange = { name = it.take(20) }, label = { Text("Hero name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = C.Text, unfocusedTextColor = C.Text),
            )
        }
        item {
            Button(
                onClick = {
                    val c = pick ?: return@Button
                    busy = true
                    // App-wide scope: this screen is swapped for the hero screen as soon as the class is saved,
                    // and a screen scope would then cancel the first rewards halfway.
                    ctx.appScope.launch {
                        runCatching { ctx.rpgStore.create(c, name, fav) }.onFailure { CrashLog.error(ctx, "create hero", it); busy = false }
                    }
                },
                enabled = pick != null && fav != null && !busy, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = C.Violet, contentColor = C.Bg),
            ) { Text(if (busy) "Counting your past adventures…" else "Begin the adventure", fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 6.dp)) }
        }
    }
}

@Composable
private fun HeroCard(h: Hero, privateXp: Long = 0, cosmetic: String? = null, fitnessLooks: List<com.hobbies.tracker.rpg.FitnessLook> = emptyList(), ranks: Settings? = null, onSection: (HeroSection) -> Unit = {}) {
    // P5-05a (B27-T02): the picture shows the worn looks; every number and text below keeps the power (h).
    val d = com.hobbies.tracker.rpg.Wardrobe.dressed(h, fitnessLooks.filter { it.state == com.hobbies.tracker.rpg.Wardrobe.READY }.map { it.wlk }.toSet())
    val frame = h.completedSets.lastOrNull()?.frame?.toInt()
    val ctx = LocalContext.current
    // The background follows the time of day; check it again every few minutes.
    var clockSky by remember { mutableStateOf(HeroArt.currentSky()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(5 * 60_000L); clockSky = HeroArt.currentSky() } }
    // D146 free motion test: the Hobbies Test can preview another sky and the living scene (nothing saved).
    val sceneStyle = HeroSceneChoice.effective()
    val living = sceneStyle != com.hobbies.tracker.rpg.SceneStyle.STILL
    val sky = (if (HeroSceneChoice.allowed) HeroSceneChoice.sky else null) ?: clockSky
    val livingNow = androidx.compose.runtime.rememberUpdatedState(living)
    val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
    // B16: a new weapon flies into the fist and a level-up glows, once, when it happens while the app is open.
    // P5-05a review r1: "seen" follows the POWER tier (wearing an older weapon and going back is not a new weapon); the
    // weapon flies in only while the worn weapon is the power one.
    val weaponBefore = remember(h.weaponTier) { com.hobbies.tracker.ui.fx.Seen.get("hero-weapon") }
    val levelBefore = remember(h.level) { com.hobbies.tracker.ui.fx.Seen.get("hero-level") }
    LaunchedEffect(h.weaponTier) { com.hobbies.tracker.ui.fx.Seen.put("hero-weapon", h.weaponTier) }
    LaunchedEffect(h.level) { com.hobbies.tracker.ui.fx.Seen.put("hero-level", h.level) }
    // B16-F03: each moment plays at most once. When motion gets calmer (night starts, the car connects, Motion Off)
    // it stops at once, its temporary picture is cleared, and it is not replayed when motion comes back.
    var flyDone by remember(h.weaponTier) { mutableStateOf(false) }
    var glowDone by remember(h.level) { mutableStateOf(false) }
    // P5-04a (D191–D195): the shown universal hero's scene figure, once its picture is READY on this phone (Hobbies Test
    // only, C06). Missing / not yet arrived: the class look stays, with a small note below; never an empty scene.
    val shownIdentity = com.hobbies.tracker.rpg.Identity.shown(h.state.identity)
    // D318 (rule 30): a figure is drawn only as a cut-out. A picture without transparency (the free mock's solid test square
    // in Hobbies Test) would show as a box in the scene, so the class look stays and a short note says why.
    var boxOnly by remember(shownIdentity) { mutableStateOf(false) }
    val figure by produceState<android.graphics.Bitmap?>(null, shownIdentity, h.state.wardrobe.shown, h.state.wardrobe.looks, fitnessLooks) {
        boxOnly = false
        if (shownIdentity == null || !com.hobbies.tracker.generation.HeroCreator.enabled) { value = null; return@produceState }
        // Review A-F5: pictures that become READY later (a download after a restore) replace the class look without a new
        // hero change: looked at again every 30 s while missing (a local file check only; nothing is fetched here).
        while (true) {
            // Review fix (A-F1/B-F1): opaque pictures are skipped inside the look chain, so an older cut-out still shows.
            val b = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.hobbies.tracker.generation.HeroCreator.figure(ctx, h.state, fitnessLooks) { it.hasAlpha() } }
            value = b
            if (value != null) break
            val any = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.hobbies.tracker.generation.HeroCreator.figure(ctx, h.state, fitnessLooks) }
            if (any != null) { boxOnly = true; break }
            kotlinx.coroutines.delay(30_000)
        }
    }
    val flyNow = com.hobbies.tracker.ui.fx.HeroMotion.weaponFlies(weaponBefore, h.weaponTier, motion) && d.weaponTier == h.weaponTier && !flyDone && figure == null
    val glowNow = com.hobbies.tracker.ui.fx.HeroMotion.levelGlow(levelBefore, h.level, motion) && !glowDone
    val fly = remember(d.weaponTier) { androidx.compose.animation.core.Animatable(if (flyNow) 0f else 1f) }
    var pose by remember(d.weaponTier) { mutableStateOf<HeroArt.WeaponPose?>(null) }
    // While the weapon is flying, the picture is drawn without it; once it has landed, the full picture takes over.
    val flying = flyNow && fly.value < 1f
    val art by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, h.cls, d.weaponTier, d.armorTier, d.state.home, com.hobbies.tracker.rpg.HeroArt.auraOf(d), h.homeDamaged, h.level >= 10, h.level >= 20, h.hp < 40, frame, sky, flying, living, figure) {
        if (living) return@produceState // the living scene builds its own layers
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { HeroArt.render(ctx, d, frame = frame, sky = sky, withWeapon = !flying, figure = figure).asImageBitmap() }
    }
    LaunchedEffect(d.weaponTier, flyNow) {
        if (!flyNow) { fly.snapTo(1f); pose = null; flyDone = true; return@LaunchedEffect }
        val p = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { HeroArt.weaponPose(ctx, d, sky = sky) }.getOrNull() }
        if (p == null) { fly.snapTo(1f); flyDone = true; return@LaunchedEffect } // no painted weapon: just show the new picture
        pose = p
        kotlinx.coroutines.delay(250)
        fly.animateTo(1f, androidx.compose.animation.core.tween(com.hobbies.tracker.ui.fx.HeroMotion.WEAPON_FLY_MS, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        // Landed: keep it drawn in place until the full picture (with the weapon) has faded in underneath.
        // D146: the living scene first rebuilds its layers with the weapon (heavier than one picture); wait for that.
        // (A newer build than the one on screen at landing: the old picture also holds a weapon, the old one.)
        val before = HeroSceneChoice.shown?.id ?: 0
        if (livingNow.value) kotlinx.coroutines.withTimeoutOrNull(4_000) {
            while (HeroSceneChoice.shown?.let { it.withWeapon && it.id > before } != true && livingNow.value) kotlinx.coroutines.delay(50)
        }
        kotlinx.coroutines.delay(com.hobbies.tracker.ui.fx.HeroMotion.artFadeMs(motion) + 150L)
        pose = null
        flyDone = true
    }
    val glow = remember(h.level) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(h.level, glowNow) {
        if (!glowNow) { glow.snapTo(0f); glowDone = true; return@LaunchedEffect }
        glow.animateTo(1f, androidx.compose.animation.core.tween(com.hobbies.tracker.ui.fx.HeroMotion.LEVEL_GLOW_MS * 3 / 10))
        glow.animateTo(0f, androidx.compose.animation.core.tween(com.hobbies.tracker.ui.fx.HeroMotion.LEVEL_GLOW_MS * 7 / 10))
        glowDone = true
    }
    val accent = Color(h.cls?.color ?: 0xFFA78BFA)
    val bar = if (privateXp > 0) com.hobbies.tracker.habit.HeroDisplay.combined(h.xp, privateXp.coerceAtMost(1_000_000_000L).toInt(), Rpg::xpFor) else null
    Surface(shape = RoundedCornerShape(24.dp), color = C.Surface, modifier = Modifier.fillMaxWidth()) {
        Column {
            // New gear or a new home fades in over the old picture.
            // Phase 8 P1 (D820): a skin frames the same living scene its own way (SkinHeroFrame); the current look is unchanged.
            // P1 (D824): in a skin, the hero stands in front of the skin's own approved backdrop as a still cut-out: the
            // hero's own figure picture when it has one, else the still Knight for a Knight; other classes keep their scene.
            val stillHero: androidx.compose.ui.graphics.ImageBitmap? = if (com.hobbies.tracker.ui.theme.Skins.current == com.hobbies.tracker.ui.theme.Skin.CLASSIC) null
                else remember(figure) { figure?.asImageBitmap() }
                    ?: if ((h.cls ?: com.hobbies.tracker.rpg.HeroClass.KNIGHT) == com.hobbies.tracker.rpg.HeroClass.KNIGHT && !boxOnly)
                        SkinArt.remember(SkinHeroRules.knight(d.level)) else null
            SkinHeroFrame(onSection, stillHero, overlays = {
                cosmetic?.let { HabitCosmetic(it, moving = motion == com.hobbies.tracker.ui.fx.MotionLevel.FULL, modifier = Modifier.matchParentSize()) }
                if (glow.value > 0f) Box(
                    Modifier.matchParentSize().background(
                        Brush.radialGradient(listOf(Color(0xFFFFD27A).copy(alpha = 0.55f * glow.value), Color.Transparent))
                    )
                )
            }) {
            Box {
                // B16: follows the Motion choice (instant with Motion Off or Remove animations).
                if (living) {
                    Box(Modifier.fillMaxWidth().aspectRatio(720f / 400f).background(C.ArtBack)) {
                        LivingHeroPicture(d, frame, sky, withWeapon = !flying, motion = motion, style = sceneStyle,
                            fadeMs = com.hobbies.tracker.ui.fx.HeroMotion.artFadeMs(motion), figure = figure)
                    }
                } else androidx.compose.animation.Crossfade(art, animationSpec = androidx.compose.animation.core.tween(com.hobbies.tracker.ui.fx.HeroMotion.artFadeMs(motion)), label = "hero art") { a ->
                    if (a != null) Image(a, contentDescription = "Your hero and home", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(720f / 400f))
                    else Box(Modifier.fillMaxWidth().aspectRatio(720f / 400f).background(C.ArtBack))
                }
                val p = pose
                if (p != null) WeaponFlight(p, fly.value, Modifier.matchParentSize(), if (living) HeroSceneChoice.heroMatrix720 else null)
                // P4-15: a phone-only scene effect unlocked by a private milestone (code-drawn; still with Motion Off).
                cosmetic?.let { HabitCosmetic(it, moving = motion == com.hobbies.tracker.ui.fx.MotionLevel.FULL, modifier = Modifier.matchParentSize()) }
                // P6-11 (D269): the rank aura at the hero's feet (switch off by default; looks only).
                if (ranks != null) RankAura(h, d, sky, figure != null, ranks, Modifier.matchParentSize())
                if (glow.value > 0f) Box(
                    Modifier.matchParentSize().background(
                        Brush.radialGradient(listOf(Color(0xFFFFD27A).copy(alpha = 0.55f * glow.value), Color.Transparent))
                    )
                )
            }
            }
            // P1 refinement (D825): in a skin the scene's test choices fold into one "Scene options" row (all still one tap
            // away), so the hero, level, HP, XP, gold, streak and next reward lead the overview. The current look is unchanged.
            if (com.hobbies.tracker.ui.theme.Skins.current == com.hobbies.tracker.ui.theme.Skin.CLASSIC) {
                HeroSceneTestPicker()
                if (living) CompanionProofPicker()
            } else if (HeroSceneChoice.allowed) {
                var sceneOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(onClickLabel = if (sceneOpen) "Hide scene options" else "Show scene options", role = androidx.compose.ui.semantics.Role.Button) { sceneOpen = !sceneOpen }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Scene options", color = C.Muted, style = com.hobbies.tracker.ui.theme.W1.meta, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Icon(if (sceneOpen) androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp else androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown, null, tint = C.Muted)
                }
                if (sceneOpen) {
                    HeroSceneTestPicker()
                    if (living) CompanionProofPicker()
                }
            }
            if (shownIdentity != null && figure == null && boxOnly) {
                Text("Your hero's picture isn't cut out yet, so your class look is shown.", color = C.Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
            } else if (shownIdentity != null && figure == null && com.hobbies.tracker.generation.HeroCreator.enabled) {
                Text("Your hero's pictures are on their way. Your class look is shown meanwhile.", color = C.Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
            }
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.state.name, color = C.Text, fontWeight = FontWeight.Black, fontSize = 22.sp)
                        Text(listOfNotNull(h.titleText, "Level ${bar?.level ?: h.level} ${h.cls?.label}").joinToString(" · "), color = accent,
                            fontSize = if (com.hobbies.tracker.ui.theme.SkinType.current != null) 15.sp else 13.sp,
                            fontWeight = if (com.hobbies.tracker.ui.theme.SkinType.current != null) FontWeight.SemiBold else null)
                        if (ranks != null) RankBadge(h)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("🪙 ${h.state.gold}", color = C.Amber, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("🔥 ${h.streak} day streak${com.hobbies.tracker.rpg.DayWins.tierSuffix(h.streak)}", color = C.Muted, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (bar == null) {
                    Text("XP ${h.xpThisLevel} / ${h.xpForNext}", color = C.Muted, fontSize = 12.sp)
                    com.hobbies.tracker.ui.fx.FillBar("xp", h.xpThisLevel, h.xpForNext, accent, height = 8.dp)
                } else {
                    // P4-15 (D161 option R): hobby XP + private habit XP, shown here only. Gold, skill points, armor and
                    // titles keep following the hobby level (${h.level}), which is what the hero saves and syncs.
                    Text("XP ${bar.thisLevel} / ${bar.forNext} · includes ${bar.privateXp} habit XP", color = C.Muted, fontSize = 12.sp)
                    com.hobbies.tracker.ui.fx.FillBar("xp", bar.thisLevel, bar.forNext, accent.copy(alpha = 0.8f), height = 8.dp)
                    if (bar.level > h.level) Text("Hobby level ${h.level}: gold, skill points and gear follow it.", color = C.Faint, fontSize = 11.sp)
                }
                if (h.xpGap > 0) {
                    // D30: a correction lowered XP; the level stays, and new activity first makes up the difference.
                    Text("XP paused after a correction: your level stays. The next ${h.xpGap} XP make up the difference first.", color = C.Muted, fontSize = 11.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text("HP ${h.hp} / ${h.maxHp}", color = C.Muted, fontSize = 12.sp)
                com.hobbies.tracker.ui.fx.HitBar("hero", h.hp, h.maxHp, if (h.hp < 40) C.Hp else C.Success, height = 8.dp)
                Spacer(Modifier.height(10.dp))
                Text("🗡️ ${h.weapon}   🛡️ ${h.armor}   🏠 ${h.homeName}", color = C.Text, fontSize = 13.sp)
                if (h.homeDamaged) {
                    Spacer(Modifier.height(8.dp))
                    Text("🛠️ Your ${h.homeName} needs a little care. One chapter, episode or game session today fixes it.", color = C.Care, fontSize = 13.sp)
                }
                if (h.dayDone) {
                    Spacer(Modifier.height(8.dp))
                    Text("✓ Today is saved. Your home and streak are safe until ${com.hobbies.tracker.system.resetTime(ctx)}.", color = C.Success, fontSize = 13.sp)
                } else if (!h.homeDamaged) {
                    Spacer(Modifier.height(8.dp))
                    Text("One chapter or episode before ${com.hobbies.tracker.system.resetTime(ctx)} keeps your home safe. Your adventure resets then.", color = C.Muted, fontSize = 13.sp)
                }
                if (h.freezesLeft > 0) Text("❄️ ${h.freezesLeft} streak freeze${if (h.freezesLeft > 1) "s" else ""} ready", color = Color(0xFF8EC9FF), fontSize = 12.sp)
            }
        }
    }
}

/**
 * B16: the new weapon flying into the raised fist: it comes in from the top right, turning and growing, and lands
 * exactly where the painted picture puts it ([t] goes from 0 to 1). Drawn over the 720 x 400 picture, scaled to fit.
 */
@Composable
private fun WeaponFlight(pose: HeroArt.WeaponPose, t: Float, modifier: Modifier, scene: android.graphics.Matrix? = null) {
    val paint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG) }
    androidx.compose.foundation.Canvas(modifier) {
        val k = size.width / 720f
        val rest = 1f - t
        val m = android.graphics.Matrix(pose.matrix)
        m.postScale(0.6f + 0.4f * t, 0.6f + 0.4f * t, pose.fistX, pose.fistY)
        m.postRotate(-160f * rest, pose.fistX, pose.fistY)
        m.postTranslate(420f * rest, -260f * rest)
        drawIntoCanvas { c ->
            val n = c.nativeCanvas
            n.save()
            n.scale(k, k)
            // D146: on the living scene the fist breathes and the camera drifts; land on where it is this frame.
            scene?.let { n.concat(it) }
            paint.alpha = (255 * (0.35f + 0.65f * t)).toInt().coerceIn(0, 255)
            n.drawBitmap(pose.bitmap, m, paint)
            n.restore()
        }
    }
}

/** Holiday or sick: a break keeps the streak, HP and XP safe until you come back. */
@Composable
private fun BreakRow(prefs: Settings) {
    val ctx = LocalContext.current
    val since = remember(prefs.pausedSince) { runCatching { java.time.LocalDate.parse(prefs.pausedSince) }.getOrNull() }
    Surface(shape = RoundedCornerShape(18.dp), color = C.Surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (since != null) {
                    Text("🏖️ On a break since ${since.dayOfMonth} ${since.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())}", color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("Your streak, HP and XP are safe. Enjoy it.", color = C.Muted, fontSize = 12.sp)
                } else {
                    Text("🏖️ Holiday or sick?", color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("Take a break: missed days won't count.", color = C.Muted, fontSize = 12.sp)
                }
            }
            TextButton(onClick = {
                ctx.appScope.launch {
                    // B03b: a break starts and ends on the current game day (04:00 to 04:00), like the streak.
                    val today = com.hobbies.tracker.rpg.Rpg.today()
                    if (since != null) ctx.repo.prefs.endPause(today) else ctx.repo.prefs.startPause(today)
                    com.hobbies.tracker.widget.WidgetUpdater.update(ctx)
                }
            }) { Text(if (since != null) "I'm back" else "Take a break", color = C.Violet, fontWeight = FontWeight.Bold) }
        }
    }
}

/**
 * P4-14b (D157, D158): the favourite hobby. Until one is picked the class bonus stays exactly as before; after a pick the
 * favourite earns +20 % XP from that moment on (nothing earned earlier changes).
 */
@Composable
private fun FavouriteCard(st: com.hobbies.tracker.rpg.RpgState, prefs: Settings, readOnly: Boolean) {
    val ctx = LocalContext.current
    val fav = com.hobbies.tracker.rpg.Stable.favourite(st)
    val picked = st.stable.favs.isNotEmpty()
    val choices = com.hobbies.tracker.data.Moment.entries.filter { com.hobbies.tracker.data.MomentSwitch.isOn(it, prefs.ui) || it == fav }
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val restoring by com.hobbies.tracker.backup.RestoreGuard.flow.collectAsState()
    val setUp = com.hobbies.tracker.rpg.Stable.canMark(st)
    val canChange = !readOnly && !restoring && setUp && !busy
    Section("Favourite hobby") {
        when {
            fav != null -> Text("${fav.emoji} ${fav.label} earns +20% XP. Your ${st.cls?.label ?: "class"} is your look and title.", color = C.Text, fontSize = 14.sp)
            picked -> Text("Your favourite hobby isn't available in this version. Pick one again for its +20% XP.", color = C.Muted, fontSize = 14.sp)
            else -> Text("Pick your favourite hobby: it earns +20% XP from now on. Until then your class bonus stays (${st.cls?.bonusText ?: ""}).", color = C.Muted, fontSize = 14.sp)
        }
        if (fav == com.hobbies.tracker.data.Moment.KOBO && !com.hobbies.tracker.data.MomentSwitch.isOn(fav, prefs.ui))
            Text("Kobo reading is switched off, so it earns nothing right now. Pick another favourite if you like.", color = C.Faint, fontSize = 12.sp)
        when {
            readOnly -> Text("Your hero lives on another phone; change it there.", color = C.Faint, fontSize = 12.sp)
            restoring -> Text("A backup is being restored. Try again in a moment.", color = C.Faint, fontSize = 12.sp)
            !setUp -> Text("Your hero is still being set up. Try again in a moment.", color = C.Faint, fontSize = 12.sp)
        }
        // Review round 1 (B7): the chips are only shown while a pick can really be saved (never a silent dead tap).
        if ((open || !picked) && (canChange || busy)) {
            com.hobbies.tracker.ui.components.ChoiceRow(
                title = if (picked) "Change favourite" else "Favourite hobby",
                hint = "Counts from the moment you pick it. XP you already earned stays.",
                options = choices.map { "${it.emoji} ${it.label}" },
                selected = choices.indexOf(fav),
            ) { i ->
                if (!canChange) return@ChoiceRow
                val m = choices[i]
                if (m == fav) { open = false; return@ChoiceRow }
                busy = true
                ctx.appScope.launch {
                    try {
                        val r = ctx.rpgStore.setFavourite(m)
                        note = markNote(r)
                        if (r == com.hobbies.tracker.rpg.RpgStore.MarkResult.DONE) open = false
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        CrashLog.error(ctx, "favourite hobby", e); note = markNote(com.hobbies.tracker.rpg.RpgStore.MarkResult.FAILED)
                    } finally { busy = false }
                }
            }
        } else if (canChange) {
            com.hobbies.tracker.ui.components.TextAction("Change", { open = true })
        }
        note?.let { Text(it, color = C.Faint, fontSize = 12.sp) }
    }
}

/** P4-14b: what a favourite or Cozy change says when it didn't go through (null when it did). */
internal fun markNote(r: com.hobbies.tracker.rpg.RpgStore.MarkResult): String? = when (r) {
    com.hobbies.tracker.rpg.RpgStore.MarkResult.DONE -> null
    com.hobbies.tracker.rpg.RpgStore.MarkResult.BLOCKED -> "Not now: your hero can't be changed at the moment (restore running or hero on another phone)."
    com.hobbies.tracker.rpg.RpgStore.MarkResult.NO_BACKUP -> "Nothing changed: the safety copy couldn't be written first. Check free space and try again."
    com.hobbies.tracker.rpg.RpgStore.MarkResult.FAILED -> "Couldn't save. Nothing changed; try again."
}

@Composable
private fun StatsCard(h: Hero) {
    Section("Stats") {
        val max = (h.stats.values.maxOrNull() ?: 1).coerceAtLeast(10)
        Stat.entries.forEach { s ->
            val v = h.stats[s] ?: 0
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${s.emoji} ${s.label}", color = C.Text, modifier = Modifier.width(130.dp))
                Box(Modifier.weight(1f)) { GlowBar(v / max.toFloat(), C.Violet) }
                Text("$v", color = C.Text, fontWeight = FontWeight.Bold, modifier = Modifier.width(40.dp), textAlign = TextAlign.End)
            }
        }
        Text("Manga trains Wisdom, Steam Deck Strength, audiobooks and books Intelligence, episodes Luck, big-screen games Dexterity. One point per hour.", color = C.Faint, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TitlesCard(h: Hero) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Section("Titles") {
        Text("Tap a title to show it under your name.", color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            h.titles.forEach { t ->
                val sel = h.state.title == t.id
                Box(
                    // P7-09 A11Y-5: a chip TalkBack reads as selected or not (one title at a time, tap again to clear); 48 dp to
                    // touch around the small pill, which keeps its size (the min size comes first, like Sheets' chips).
                    Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(50)).background(if (sel) C.Amber.copy(alpha = 0.25f) else C.Surface2)
                        .selectable(selected = sel, role = androidx.compose.ui.semantics.Role.RadioButton) { scope.launch { ctx.rpgStore.setTitle(if (sel) null else t.id) } }.padding(horizontal = 12.dp, vertical = 6.dp),
                ) { Text(t.text, color = if (sel) C.Amber else C.Text, fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun LogCard(st: RpgState) {
    if (st.log.isEmpty()) return
    Section("Loot log") {
        st.log.take(12).forEach { Text("• $it", color = C.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun BossCard(b: Boss, fight: com.hobbies.tracker.rpg.Encounter?, st: RpgState, logs: List<com.hobbies.tracker.data.LogEntry>) {
    val accent = b.item.moment.accent
    // P5-07a: tap opens the boss overview (full picture, stages, history).
    var open by remember { mutableStateOf(false) }
    if (open) BossOverview(b, fight, st, logs) { open = false }
    Surface(shape = RoundedCornerShape(20.dp), color = C.Surface, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(onClickLabel = "Open the boss") { open = true }) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(b.item, Modifier.size(56.dp, 78.dp).clip(RoundedCornerShape(12.dp)), emojiSize = 22)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(b.item.title, color = C.Text, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${"★".repeat(b.tier)} ${b.tierName} · ${b.item.moment.emoji} ${b.item.moment.label}", color = accent, fontSize = 12.sp)
                fight?.let { e ->
                    val v = com.hobbies.tracker.rpg.BossStages.view(b, e)
                    val where = if (v.stages > 0) " · stage ${v.stage} of ${v.stages}" else ""
                    val won = if (e.state != com.hobbies.tracker.rpg.Encounters.ACTIVE) " · won" else ""
                    Text("Fight ${e.ord}: ${ownBossName(b) ?: e.boss.name.ifEmpty { b.item.title }}$where$won", color = C.Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(6.dp))
                if (b.dead) Text("💀 Defeated", color = C.Faint, fontSize = 13.sp)
                else {
                    // Shakes and drains when the boss took damage since you last looked.
                    com.hobbies.tracker.ui.fx.HitBar("boss${b.item.id}", b.hp, b.maxHp, C.Hp, height = 8.dp)
                    // G16: a fight whose length is unknown shows no % (only the true finish wins it).
                    if (fight != null && fight.stagePct == 0 && !com.hobbies.tracker.rpg.Encounters.lengthKnown(b.item)) Text("Length unknown · won on the finish", color = C.Muted, fontSize = 12.sp)
                    else Text("HP ${b.hp} / ${b.maxHp} · loot ${b.drops}/9 · next at ${(b.drops + 1) * 10}%", color = C.Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

/** P5-06a: victories per boss family (media × size), with the family title and the mastery stat. Display only. */
@Composable
private fun FamiliesCard(list: List<com.hobbies.tracker.rpg.FamilyRecord>) {
    Surface(shape = RoundedCornerShape(20.dp), color = C.Surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("Boss families", color = C.Text, fontWeight = FontWeight.Bold)
            if (list.isEmpty()) Text("Win a fight to start a family record.", color = C.Muted, fontSize = 13.sp)
            list.take(8).forEach { r ->
                val earlier = if (r.earlier > 0) " (${r.earlier} earlier)" else ""
                val next = r.next?.let { " · next title at $it" } ?: ""
                val stat = r.stat?.let { " · ${it.emoji} ${it.short}" } ?: ""
                Text("${r.label}: ${r.wins} won$earlier$stat$next", color = C.Muted, fontSize = 13.sp)
                r.title?.let { Text(it, color = C.Violet, fontSize = 12.sp) }
            }
        }
    }
}

@Composable
private fun QuestsCard(h: Hero, state: AppState) = Column {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val readOnly by ctx.rpgStore.readOnly.collectAsState()
    Section("Daily quests") {
        GameMasterLine(h)
        val sized = h.questsSized
        Text("Next daily quests at ${com.hobbies.tracker.system.resetTime(ctx)}. " +
            (if (sized) "Sized to your own days: easy, normal and hard pay 25, 30 and 45 gold, each with a sticker (common to very rare). All three: +50 gold."
            else "Each gives 25 gold and a sticker (common to very rare). All three: +50 gold.") +
            (if (h.quests.any { it.tier.isNotEmpty() } && h.quests.size < 3) " (The +50 needs three quests; days with fewer hobbies have none.)" else "") +
            if (h.quests.any { it.tier.isNotEmpty() }) " You can swap a quest once or skip it; nothing is lost." else "", color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        // D291: one tap turns today's open quests easy (counting from now); the +50 is then out of reach.
        if (!readOnly && h.questBusyOpen) com.hobbies.tracker.ui.components.TextAction("Busy day: make today's quests easy", {
            scope.launch { if (!ctx.rpgStore.questAction("", replace = false, busy = true)) state.toast("Couldn't change today's quests.") }
        }, description = "Busy day: make today's open quests easy, counting from now. The all-quests bonus is then off; nothing is lost.")
        if (h.quests.isEmpty()) Text("No quests today: start a title in one of your moments to get some tomorrow.", color = C.Faint, fontSize = 13.sp)
        h.quests.forEach { q ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (q.done && !q.skipped) "✅" else q.emoji, fontSize = 20.sp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(q.text, color = if (q.done || q.skipped) C.Faint else C.Text)
                    if (q.skipped) Text("Skipped · no penalty", color = C.Faint, fontSize = 12.sp)
                    else {
                        // D291: size and pay on a sized day only (review A1/B3: the bar stays on every day).
                        if (h.questsSized && q.gold > 0) Text("${tierWord(q.tier)} · ${q.gold} gold", color = C.Faint, fontSize = 12.sp)
                        GlowBar((q.progress / q.target).toFloat().coerceIn(0f, 1f), C.Amber, height = 5.dp)
                    }
                    // P5-02b: swap once or skip an open quest (not when it's done or paid, not on a read-only hero).
                    if (!readOnly && com.hobbies.tracker.rpg.QuestBook.canAct(q, h.state.claimed)) Row {
                        if (q.canReplace) com.hobbies.tracker.ui.components.TextAction("Swap", { scope.launch { if (!ctx.rpgStore.questAction(q.key, replace = true)) state.toast("Couldn't swap this quest.") } }, description = "Swap this quest for another one")
                        com.hobbies.tracker.ui.components.TextAction("Skip", { scope.launch { if (!ctx.rpgStore.questAction(q.key, replace = false)) state.toast("Couldn't skip this quest.") } }, description = "Skip this quest, no penalty")
                    }
                }
                if (!q.skipped) Text("${q.progress.toInt().coerceAtMost(q.target.toInt())}/${q.target.toInt()}", color = C.Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    val r = h.raid
    Section("⚔️ Weekly raid") {
        val hobbies = if (r.targetMoments == 1) "1 hobby" else "at least ${r.targetMoments} different hobbies"
        Text("Spend ${hm(r.targetMinutes)} on $hobbies this week. Raids and boss kills are the only way to get epic, legendary and deity stickers.", color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        GlowBar((r.minutes / r.targetMinutes.toFloat()).coerceIn(0f, 1f), Color(0xFFB57BFF), height = 8.dp)
        Text("${r.minutes / 60}h ${r.minutes % 60}m of ${hm(r.targetMinutes)} · ${r.moments.coerceAtMost(r.targetMoments)}/${r.targetMoments} hobbies · ends ${r.endsOn.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }}" + if (r.done) " · cleared ✅" else "", color = C.Muted, fontSize = 12.sp)
    }
}

@Composable
private fun ShopCard(h: Hero, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun handle(r: RpgStore.Buy) = when (r) {
        is RpgStore.Buy.Ok -> state.toast(r.text)
        is RpgStore.Buy.No -> state.toast(r.why)
    }
    // Restyle (D911): in a skin the page's gold badge already shows the total, so the card says only "Shop".
    Section(if (Mythic.on) "🛒 Shop" else "🛒 Shop · 🪙 ${h.state.gold}") {
        val next = Gear.homes.getOrNull(h.state.home + 1)
        val cost = Gear.homeCost.getOrNull(h.state.home)
        ShopRow("🏠", if (next != null) "Upgrade to $next" else "Your home is a Sky Castle", "Now: ${h.homeName}", cost) { val home = h.state.home; scope.launch { handle(ctx.rpgStore.buyHome(home)) } }
        // P5-14 (D230): the gold-bought random pack is retired; a missing card is crafted from the card book instead.
        ShopRow("❄️", "Streak freeze", "Saves one missed day from punishment", Gear.FREEZE_COST) { scope.launch { handle(ctx.rpgStore.buyFreeze()) } }
        // Media cards B (D573) + A (D632): each title's shop pack; with media cards switched on it sells its next card (story
        // order, tier shown, craft price) for gold. Otherwise it only says how many wait.
        val shelves = com.hobbies.tracker.rpg.MediaShelf.sets
        com.hobbies.tracker.rpg.MediaShelf.shopPacks(shelves, owned = h.state.stickers).forEach { p ->
            val item = com.hobbies.tracker.rpg.MediaCards.itemOf(p.key)
            val step = shelves.firstOrNull { it.key == p.key }?.progress?.takeIf { it >= 0 }
            val offer = if (com.hobbies.tracker.rpg.MediaCards.approved && item != null) com.hobbies.tracker.rpg.MediaCards.offer(h.state, item, step) else null
            if (offer == null) {
                ShopRow("📦", "${p.title} pack", "${p.waiting} card${if (p.waiting == 1) "" else "s"} waiting · opens with the next update", null) {}
            } else {
                val token = remember(offer) { ctx.rpgStore.identityToken() }
                ShopRow("📦", "${p.title} pack", "${p.waiting} waiting · next: a ${offer.rarity.label.lowercase()} card", offer.gold) {
                    scope.launch { handle(ctx.rpgStore.buyMediaCard(token, offer)) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text("Gear upgrades itself from loot: your weapon from loot drops (${h.state.shards} pieces so far), your armor as you level up. Missing a card? Craft it in your card book.", color = C.Faint, fontSize = 12.sp)
    }
}

@Composable
private fun ShopRow(emoji: String, title: String, sub: String, cost: Int?, onBuy: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(emoji, fontSize = 24.sp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) { Text(title, color = C.Text); Text(sub, color = C.Muted, fontSize = 12.sp) }
        if (cost != null) Button(onClick = onBuy, colors = ButtonDefaults.buttonColors(containerColor = C.Amber, contentColor = C.Bg)) {
            // Restyle (D911): the same drawn coin as the gold badge in a skin; TalkBack reads "<n> gold".
            if (Mythic.on) Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "$cost gold" }, verticalAlignment = Alignment.CenterVertically) {
                GoldCoin(14.dp); Spacer(Modifier.width(5.dp)); Text("$cost")
            } else Text("🪙 $cost")
        }
    }
}

@Composable
private fun SkillsCard(h: Hero, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Section("🌳 Skill tree · ${h.skillPoints} point${if (h.skillPoints == 1) "" else "s"}") {
        Text("You get one skill point every level.", color = C.Muted, fontSize = 12.sp)
        Perk.entries.forEach { p ->
            val rank = h.state.perk(p)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(p.emoji, fontSize = 24.sp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("${p.label}  ${"●".repeat(rank)}${"○".repeat(p.max - rank)}", color = C.Text)
                    Text(p.text, color = C.Muted, fontSize = 12.sp)
                }
                if (rank < p.max) TextButton(enabled = h.skillPoints > 0, onClick = {
                    scope.launch { if (ctx.rpgStore.addPerk(p)) state.toast("${p.emoji} ${p.label} rank ${rank + 1}") }
                }) { Text("Learn") }
            }
        }
    }
}

private val Rainbow = listOf(Color(0xFFFF4D6D), Color(0xFFFFA24D), Color(0xFFFFF15A), Color(0xFF6EE178), Color(0xFF4FE3FF), Color(0xFF5A7BFF), Color(0xFFC86BFF), Color(0xFFFF4D6D))

/** The card border: one colour, or a rainbow for legendary stickers. */
private fun Modifier.rarityBorder(r: Rarity, have: Boolean, shape: RoundedCornerShape): Modifier =
    if (have && r == Rarity.LEGENDARY) border(1.5.dp, Brush.sweepGradient(Rainbow), shape)
    else border(1.5.dp, if (have) Color(r.color) else C.Line, shape)

@Composable
private fun StickerCard(s: Sticker, owned: Int, wide: Boolean = false, onOpen: ((Sticker) -> Unit)? = null) {
    val col = Color(s.rarity.color)
    val have = owned > 0
    val shape = RoundedCornerShape(14.dp)
    val base = Modifier.fillMaxWidth().clip(shape)
        .background(if (have) col.copy(alpha = 0.12f) else C.Surface)
        .rarityBorder(s.rarity, have, shape)
        .then(if (have && onOpen != null) Modifier.clickable(onClickLabel = "Open the card", role = androidx.compose.ui.semantics.Role.Button) { onOpen(s) } else Modifier)
        .padding(8.dp)
    if (wide) {
        Row(base, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HoloSticker(s, have, Modifier.size(64.dp))
            Column {
                Text(if (have) s.name else "???", color = if (have) C.Text else C.Faint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(s.kind.label + if (owned > 1) " ×$owned" else "", color = col.copy(alpha = if (have) 1f else 0.5f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${s.rarity.label} · ${s.short}", color = col, fontSize = 12.sp)
            }
        }
    } else {
        Column(base, horizontalAlignment = Alignment.CenterHorizontally) {
            HoloSticker(s, have, Modifier.fillMaxWidth().aspectRatio(1f))
            Text(if (have) s.name else "???", color = if (have) C.Text else C.Faint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(s.kind.label + if (owned > 1) " ×$owned" else "", color = col.copy(alpha = if (have) 1f else 0.5f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            GameTag(s)
        }
    }
}

/** A small coloured tag that says which game a sticker is from. */
@Composable
private fun GameTag(s: Sticker) {
    Box(Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50)).background(Color(s.frame).copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(s.short, color = Color(s.frame), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** D291 (review B2): a raid target that may end in a half hour ("5h 30m", "6h"). */
private fun hm(min: Int) = if (min % 60 == 0) "${min / 60}h" else "${min / 60}h ${min % 60}m"

/** D291: the size word shown under a quest. */
private fun tierWord(t: String) = when (t) {
    com.hobbies.tracker.rpg.QuestBook.EASY -> "Easy"
    com.hobbies.tracker.rpg.QuestBook.BUSY -> "Easy (busy day)"
    com.hobbies.tracker.rpg.QuestBook.EPIC -> "Hard"
    else -> "Normal"
}


/**
 * Phase 8 P1 (D820): the Hero scene in a skin's frame (Tier 1; S0-A Revision 1 pages 1-3). The scene itself (living or
 * still, its 720 x 400 layers) is unchanged; the frame crops it to fill:
 *  - Arena: a quick-route rail on the left (Bosses, Quests, Skills: one tap each, the same parts as the tiles) beside a
 *    taller crop of the scene.
 *  - Archipelago: the full-width harbour scene, taller.
 *  - Orbit: the scene inside a copper ring.
 * The current look draws the scene exactly as before.
 */
@Composable
private fun SkinHeroFrame(
    onSection: (HeroSection) -> Unit,
    still: androidx.compose.ui.graphics.ImageBitmap?,
    overlays: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
    scene: @Composable () -> Unit,
) {
    val skin = com.hobbies.tracker.ui.theme.Skins.current
    if (skin == com.hobbies.tracker.ui.theme.Skin.CLASSIC) { scene(); return }
    val backdrop = SkinArt.remember(SkinHeroRules.backdrop(skin))
    @Composable
    fun Cropped(modifier: Modifier) {
        if (still != null && backdrop != null) {
            // The skin's backdrop fills the frame; the still hero stands at the bottom, whole (never cut at an edge).
            Box(modifier.clipToBounds().semantics(mergeDescendants = true) { contentDescription = "Your hero" }) {
                androidx.compose.foundation.Image(backdrop, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                androidx.compose.foundation.Image(still, null, Modifier.align(Alignment.BottomCenter).fillMaxHeight(0.9f).padding(bottom = 6.dp), contentScale = ContentScale.Fit)
                overlays()
            }
            return
        }
        // The living scene is wide (720:400) with the hero left of centre: a narrower frame keeps its left part, so the
        // hero stays whole instead of being cut at the frame's edge (stand-in scene until the skins' own Hero art).
        androidx.compose.foundation.layout.BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
            val w = maxOf(maxWidth, maxHeight * (720f / 400f))
            Box(Modifier.requiredWidth(w).absoluteOffset(x = (w - maxWidth) / 2)) { scene() }
        }
    }
    when (skin) {
        com.hobbies.tracker.ui.theme.Skin.ARENA -> Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
            Column(Modifier.width(84.dp).padding(start = 8.dp, top = 12.dp, end = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(HeroSection.BOSSES, HeroSection.QUESTS, HeroSection.SKILLS).forEach { t ->
                    val shape = RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.button)
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(shape).background(C.Surface2).border(1.dp, C.Outline.copy(alpha = 0.7f), shape)
                            .clickable(onClickLabel = "Open ${t.label}", role = androidx.compose.ui.semantics.Role.Button) { onSection(t) },
                        contentAlignment = Alignment.Center,
                    ) { Text(t.label, color = C.Text, style = com.hobbies.tracker.ui.theme.W1.meta.copy(fontWeight = FontWeight.Bold), maxLines = 2) }
                }
            }
            Cropped(Modifier.weight(1f).aspectRatio(0.95f))
        }
        com.hobbies.tracker.ui.theme.Skin.ORBIT -> Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth(0.86f).aspectRatio(1f).clip(androidx.compose.foundation.shape.CircleShape).border(5.dp, C.Selection, androidx.compose.foundation.shape.CircleShape)) {
                Cropped(Modifier.fillMaxSize())
            }
        }
        else -> Cropped(Modifier.fillMaxWidth().aspectRatio(412f / 300f))
    }
}

/** P1 (D824): which bundled skin pictures the Hero frame uses (assets/skins/). */
internal object SkinHeroRules {
    fun backdrop(skin: com.hobbies.tracker.ui.theme.Skin): String = when (skin) {
        com.hobbies.tracker.ui.theme.Skin.ARCHIPELAGO -> "archipelago_hero"
        com.hobbies.tracker.ui.theme.Skin.ORBIT -> "orbit_hero"
        else -> "arena_hero"
    }
    /** The still Knight: the plain look first, the gold-trimmed one from level 10 (when the painted hero also changes). */
    fun knight(level: Int): String = if (level >= 10) "hero_knight_t2" else "hero_knight_t1"
}

/**
 * D850: what the Hero tab runs for private habits on each visit (view refresh, private level cards), for the Mythic Hero C,
 * which may not name the private packages itself. Returns the strength stages (the wardrobe pump's key). Display only.
 */
@Composable
internal fun HeroPrivatePasses(hero: Hero): Int {
    val ctx = LocalContext.current
    val habitView by com.hobbies.tracker.habit.Habits.view.collectAsState()
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.hobbies.tracker.habit.Habits.refresh(ctx) } }
    val privateXp = if (com.hobbies.tracker.habit.Habits.anyOn(habitView)) habitView.privateXp else 0L
    val shownLevel = if (privateXp > 0) com.hobbies.tracker.habit.HeroDisplay.combined(hero.xp, privateXp.coerceAtMost(1_000_000_000L).toInt(), Rpg::xpFor).level else hero.level
    LaunchedEffect(shownLevel, hero.level) {
        if (shownLevel > hero.level) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.hobbies.tracker.habit.Habits.recordLevels(ctx, hero.level, hero.xp, Rpg::xpFor)
        }
    }
    return remember(habitView) { (1..5).count { habitView.claims.containsKey(com.hobbies.tracker.fitness.FitnessIds.muscle(it)) } }
}

/** D850: the strength-look bridge for the wardrobe pump, for screens outside the private-habit allowlist. */
internal fun heroLooksBridge(ctx: android.content.Context) = com.hobbies.tracker.fitness.FitnessLooks.bridge(ctx)
