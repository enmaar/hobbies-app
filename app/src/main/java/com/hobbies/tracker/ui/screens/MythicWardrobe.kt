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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Cottage
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SportsMartialArts
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.rpg.Gear
import com.hobbies.tracker.rpg.HeroClass
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.Tiers
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import kotlinx.coroutines.launch

/** Wardrobe A's tabs and the pure rules behind the item row (unit-tested). */
object MythicWardrobeRules {
    enum class Tab(val label: String, val slot: String) { ARMOUR("Armour", Wardrobe.ARMOR), WEAPONS("Weapons", Wardrobe.WEAPON), HOME("Home", Wardrobe.HOME), AURAS("Auras", Wardrobe.AURA) }

    /** The three tiers the row shows around [selected]: the one before, it and the one after (clamped to the list). */
    fun window(selected: Int, size: Int): List<Int> {
        if (size <= 3) return (0 until size).toList()
        val start = (selected - 1).coerceIn(0, size - 3)
        return (start until start + 3).toList()
    }

    /** The armour tier the study portrait wears (Studded Leather). */
    const val PORTRAIT_ARMOUR = 2

    /** The line under the row: what the next tier needs (or that every tier is yours). */
    fun nextLine(tab: Tab, names: List<String>, owned: Int, level: Int, gold: Int, home: Int): String? = when (tab) {
        Tab.ARMOUR -> if (owned >= names.lastIndex) "Every armour is yours." else "${names[owned + 1]} unlocks at level ${3 * (owned + 1) + 1} (you are level $level)."
        Tab.WEAPONS -> if (owned >= names.lastIndex) "Every weapon is yours." else "${names[owned + 1]} unlocks with more gear pieces from loot."
        Tab.HOME -> Gear.homeCost.getOrNull(home)?.let { c -> "${names.getOrNull(home + 1) ?: ""} costs $c gold; you have $gold." } ?: "Your home is the finest there is."
        Tab.AURAS -> null
    }
}

/**
 * Wardrobe A · Portrait (D850): Armour / Weapons / Home / Auras, the hero's portrait under moving light, the chosen piece's
 * name with "Wearing" (or Wear), Follow my power, three pieces (owned, worn, next locked) and what unlocks next. Same rules
 * as the current wardrobe: only owned tiers can be worn, wearing changes no number, a home buy has its 2-minute Undo.
 * The looks gallery and the full list stay in ⋯ (the Hero tools' Wardrobe part).
 */
@Composable
fun MythicWardrobeScreen(state: AppState, padding: PaddingValues, onBack: () -> Unit, onTools: (HeroSection?) -> Unit) {
    val data by rememberMythicHero()
    var menu by remember { mutableStateOf(false) }
    MythicPage("Wardrobe", onBack, actions = {
        Box {
            MythicIconButton(Icons.Outlined.MoreHoriz, "More wardrobe options", { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Looks and full wardrobe") }, onClick = { menu = false; onTools(HeroSection.WARDROBE) })
            }
        }
    }) { top ->
        val d = data
        val t = LocalMythic.current
        if (d == null) return@MythicPage
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = top + 6.dp, bottom = padding.calculateBottomPadding() + 16.dp).padding(horizontal = Mythic.SIDE.dp)) {
            when {
                HeroCreator.calm(d.prefs) -> { MythicPanel(Modifier.fillMaxWidth()) { Text("The wardrobe rests in the car and at bedtime. It's here again later.", color = t.muted, style = Mythic.body) }; return@Column }
                !Wardrobe.active(d.st) -> { MythicPanel(Modifier.fillMaxWidth()) { Text("Your wardrobe opens after the next reward round.", color = t.muted, style = Mythic.body) }; return@Column }
            }
            WardrobeBody(d, state)
        }
    }
}

@Composable
private fun WardrobeBody(d: MythicHeroData, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val t = LocalMythic.current
    val h = d.hero
    val st = d.st
    val cur = Tiers(h.weaponTier, h.armorTier, st.home)
    val worn = Wardrobe.worn(st, cur)
    val canWrite = !d.readOnly
    var tabIdx by rememberSaveable { mutableStateOf(0) }
    val tab = MythicWardrobeRules.Tab.entries[tabIdx]
    fun wear(slot: String, value: String?) = scope.launch {
        val r = ctx.rpgStore.changeWardrobe(ctx.rpgStore.identityToken()) { Wardrobe.wear(it, slot, value, Tiers(h.weaponTier, h.armorTier, it.home)) }
        HeroCreator.words(r)?.let { state.toast(it) }
    }
    val names = when (tab) {
        MythicWardrobeRules.Tab.ARMOUR -> Gear.armor
        MythicWardrobeRules.Tab.WEAPONS -> (h.cls ?: HeroClass.KNIGHT).weapons
        MythicWardrobeRules.Tab.HOME -> Gear.homes
        MythicWardrobeRules.Tab.AURAS -> Wardrobe.AURAS.map { if (it == Wardrobe.AURA_GLOW) "Golden glow" else "Ember glow" }
    }
    val owned = when (tab) { MythicWardrobeRules.Tab.AURAS -> -1; else -> Wardrobe.ownedMax(st.wardrobe, tab.slot, cur) }
    val power = when (tab) { MythicWardrobeRules.Tab.ARMOUR -> cur.armor; MythicWardrobeRules.Tab.WEAPONS -> cur.weapon; MythicWardrobeRules.Tab.HOME -> cur.home; else -> -1 }
    val wornIdx = when (tab) {
        MythicWardrobeRules.Tab.ARMOUR -> worn.armor; MythicWardrobeRules.Tab.WEAPONS -> worn.weapon; MythicWardrobeRules.Tab.HOME -> worn.home
        MythicWardrobeRules.Tab.AURAS -> Wardrobe.AURAS.indexOf(worn.aura)
    }
    val isOwned: (Int) -> Boolean = { i -> if (tab == MythicWardrobeRules.Tab.AURAS) Wardrobe.AURAS[i] in st.wardrobe.earned else i <= owned }
    var picked by rememberSaveable(tabIdx) { mutableStateOf(-1) }
    val sel = (if (picked >= 0) picked else wornIdx.coerceAtLeast(0)).coerceIn(0, names.lastIndex)

    MythicTabs(MythicWardrobeRules.Tab.entries.map { it.label }, tabIdx, { tabIdx = it })
    Spacer(Modifier.height(Mythic.GAP.dp + 21.dp))
    // The portrait (294 high) under a slow light sweep; the home tab shows the village home, the others the hero.
    val sweep = MythicMotion.loop(7800)
    // The study portrait wears Studded Leather: with a heavier armour on, the bundled still Knight shows instead (the
    // painted portrait for each armour is a missing picture, not drawn over).
    val art = when {
        tab == MythicWardrobeRules.Tab.HOME -> Mythic.art("map${t.index}", SkinHeroRules.backdrop(t.skin))
        worn.armor > MythicWardrobeRules.PORTRAIT_ARMOUR -> SkinHeroRules.knight(h.level)
        else -> heroPortrait(t, h.level)
    }
    MythicPicture(SkinArt.remember(art), Modifier.fillMaxWidth().height(294.dp).vi2Clip(RoundedCornerShape(Mythic.PIC_RADIUS.dp)).vi2OrSweep(Vi2Fx.Panel.GEAR, 0, sweep, Color.White, 0.14f)
        .semantics { contentDescription = "Your hero" + if (tab == MythicWardrobeRules.Tab.HOME) "'s home" else "" }, alignment = BiasAlignmentTop)
    Spacer(Modifier.height(29.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(names[sel], color = t.text, style = Mythic.h2, modifier = Modifier.weight(1f).semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.size(8.dp))
        when {
            sel == wornIdx -> MythicPill("Wearing", icon = Icons.Outlined.Check)
            isOwned(sel) && canWrite -> MythicSecondary("Wear", {
                if (tab == MythicWardrobeRules.Tab.AURAS) wear(Wardrobe.AURA, Wardrobe.AURAS[sel]) else wear(tab.slot, if (sel == power) null else sel.toString())
            })
            !isOwned(sel) -> MythicPill("Locked", icon = Icons.Outlined.Lock)
        }
    }
    Spacer(Modifier.height(16.dp))
    if (tab != MythicWardrobeRules.Tab.AURAS) {
        val following = tab.slot !in st.wardrobe.shown
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Follow my power", color = t.text, style = Mythic.bodyBold, modifier = Modifier.weight(1f))
            Switch(
                following, { on -> wear(tab.slot, if (on) null else wornIdx.toString()) }, enabled = canWrite,
                colors = SwitchDefaults.colors(checkedTrackColor = t.accent, checkedThumbColor = t.onAccent, uncheckedTrackColor = t.surface, uncheckedThumbColor = t.text),
                modifier = Modifier.semantics { contentDescription = "Follow my power" },
            )
        }
    } else if (worn.aura != null && canWrite) {
        MythicSecondary("Take off the aura", { wear(Wardrobe.AURA, null) }, Modifier.fillMaxWidth())
    }
    Spacer(Modifier.height(14.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MythicWardrobeRules.window(sel, names.size).forEach { i ->
            PieceTile(tab, i, names[i], i == sel, i == wornIdx, isOwned(i), Modifier.weight(1f)) { picked = i }
        }
    }
    Spacer(Modifier.height(16.dp))
    val note = if (tab == MythicWardrobeRules.Tab.AURAS) (if (Wardrobe.AURAS[sel] == Wardrobe.AURA_GLOW) "Earned by reaching the last armour." else "Earned by a 30-day streak.")
        else MythicWardrobeRules.nextLine(tab, names, owned, h.level, st.gold, st.home)
    note?.let { Text(it, color = t.muted, style = Mythic.small) }
    if (tab == MythicWardrobeRules.Tab.HOME && canWrite) HomeBuy(d, state)
    Spacer(Modifier.height(8.dp))
    Text("Wearing changes only how your hero looks: power, gold and rewards stay the same.", color = t.muted.copy(alpha = 0.8f), style = Mythic.small)
}

private val BiasAlignmentTop = androidx.compose.ui.BiasAlignment(0f, -0.45f)

/** One piece (113 × 87 picture + name): the private study picture where it matches, else the piece's icon; a lock when not owned. */
@Composable
private fun PieceTile(tab: MythicWardrobeRules.Tab, i: Int, name: String, selected: Boolean, worn: Boolean, owned: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(11.dp)
    // The study's three equipment samples are Leather Vest, Studded Leather and Chainmail (armour tiers 1–3).
    // The Chainmail sample has its lock painted in, so it is used only while Chainmail is still locked.
    val img = if (tab == MythicWardrobeRules.Tab.ARMOUR && i in 1..3 && (i != 3 || !owned)) SkinArt.remember("my_item${i - 1}") else null
    val icon: ImageVector = when (tab) {
        MythicWardrobeRules.Tab.ARMOUR -> Icons.Outlined.Shield; MythicWardrobeRules.Tab.WEAPONS -> Icons.Outlined.SportsMartialArts
        MythicWardrobeRules.Tab.HOME -> Icons.Outlined.Cottage; MythicWardrobeRules.Tab.AURAS -> Icons.Outlined.AutoAwesome
    }
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onPick)
            .semantics(mergeDescendants = true) { stateDescription = listOfNotNull(if (worn) "wearing" else null, if (owned) "owned" else "locked", if (selected) "shown" else null).joinToString(", ") },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().height(87.dp).clip(shape).background(t.surface)
                .border(if (selected) 2.dp else 1.dp, if (selected) t.accent else t.line, shape)
                // VI.2: a glint across owned pieces only (locked pieces stay dim and still).
                .then(if (owned) Modifier.vi2Panel(Vi2Fx.Panel.ITEM, i) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(icon, null, tint = if (owned) t.accent else t.muted, modifier = Modifier.size(34.dp))
            if (!owned) Box(Modifier.fillMaxSize().background(Color(0x99050A12)), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Lock, null, tint = Color.White, modifier = Modifier.size(26.dp)) }
        }
        Spacer(Modifier.height(8.dp))
        Text(name, color = if (selected) t.accent else t.text, style = Mythic.bodyBold.copy(fontSize = Mythic.small.fontSize), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The next home's buy (one per tap) and its 2-minute Undo, as the current wardrobe has them. */
@Composable
private fun HomeBuy(d: MythicHeroData, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val buy = d.st.wardrobe.buy
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(buy) { while (buy != null && System.currentTimeMillis() - buy.at < Wardrobe.UNDO_MS) { kotlinx.coroutines.delay(5_000); tick = System.currentTimeMillis() } }
    fun handle(r: RpgStore.Buy) = when (r) { is RpgStore.Buy.Ok -> state.toast(r.text); is RpgStore.Buy.No -> state.toast(r.why) }
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Gear.homeCost.getOrNull(d.st.home)?.let { cost ->
            val home = d.st.home
            MythicPrimary("Buy next home · $cost gold", { busy = true; scope.launch { try { handle(ctx.rpgStore.buyHome(home)) } finally { busy = false } } }, Modifier.weight(1f), icon = Icons.Outlined.Cottage, enabled = !busy)
        }
        if (buy != null && tick - buy.at in 0 until Wardrobe.UNDO_MS && d.st.home == buy.n) {
            MythicSecondary("Undo", { scope.launch { handle(ctx.rpgStore.undoHome()) } })
        }
    }
}
