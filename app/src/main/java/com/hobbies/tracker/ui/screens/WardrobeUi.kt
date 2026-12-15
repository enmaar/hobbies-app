package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.rpg.FitnessLook
import com.hobbies.tracker.rpg.Gear
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.HeroClass
import com.hobbies.tracker.rpg.NextReward
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.Tiers
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch

/**
 * P5-05a (design §3.1–§3.6): the Wardrobe page. Weapon, armour and home: what you own (highest tier ever reached), what
 * you wear, your power, the next tier with its real requirement (the P5-02 measures; unknown stays unknown) and locked
 * tiers as silhouettes (no name or picture beyond the next: spoiler-safe). Wearing changes only what is drawn. The home
 * row keeps the Shop's purchase and adds its 2-minute Undo. Hidden in the car and at bedtime (AC 12).
 */
@Composable
internal fun WardrobeCard(h: Hero, state: AppState, prefs: Settings, readOnly: Boolean, fitness: List<FitnessLook>) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st = h.state
    if (HeroCreator.calm(prefs)) {
        Section("👘 Wardrobe") { Text("The wardrobe rests in the car and at bedtime. It's here again later.", color = C.Muted, fontSize = 13.sp) }
        return
    }
    if (!Wardrobe.active(st)) {
        Section("👘 Wardrobe") { Text("Your wardrobe opens after the next reward round.", color = C.Muted, fontSize = 13.sp) }
        return
    }
    val cur = Tiers(h.weaponTier, h.armorTier, st.home)
    val privateIds = fitness.filter { it.state == Wardrobe.READY }.map { it.wlk }.toSet()
    val worn = Wardrobe.worn(st, cur, privateIds)
    val canWrite = !readOnly
    fun wear(slot: String, value: String?) = scope.launch {
        val r = ctx.rpgStore.changeWardrobe(ctx.rpgStore.identityToken()) { Wardrobe.wear(it, slot, value, Tiers(h.weaponTier, h.armorTier, it.home), privateIds) }
        HeroCreator.words(r)?.let { state.toast(it) }
    }
    val candidates = remember(h) { NextReward.candidates(h, readOnly) }
    val cls = h.cls ?: HeroClass.KNIGHT

    Section("👘 Wardrobe") {
        Text("Wear any look you own. It changes only how your hero looks: power, gold and rewards stay the same.", color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        // Review r1: the "next" text names the tier after your power; it shows only while power = owned (else the next
        // tile would be another tier than the text).
        val ownW = Wardrobe.ownedMax(st.wardrobe, Wardrobe.WEAPON, cur)
        val ownA = Wardrobe.ownedMax(st.wardrobe, Wardrobe.ARMOR, cur)
        val ownH = Wardrobe.ownedMax(st.wardrobe, Wardrobe.HOME, cur)
        GearRow("🗡️ Weapon", cls.weapons, ownW, cur.weapon, worn.weapon,
            next = if (ownW != cur.weapon) null else candidates.firstOrNull { it.key == "weapon" }?.line ?: if (cur.weapon >= 9) null else "Next: more gear pieces from loot",
            enabled = canWrite) { t -> wear(Wardrobe.WEAPON, if (t == cur.weapon) null else t.toString()) }
        GearRow("🛡️ Armour", Gear.armor, ownA, cur.armor, worn.armor,
            next = if (cur.armor >= 9 || ownA != cur.armor) null else "Next: ${Gear.armor[cur.armor + 1]} at level ${3 * (cur.armor + 1) + 1} (you are level ${h.level})",
            enabled = canWrite) { t -> wear(Wardrobe.ARMOR, if (t == cur.armor) null else t.toString()) }
        GearRow("🏠 Home", Gear.homes, ownH, cur.home, worn.home,
            next = if (ownH != cur.home) null else Gear.homeCost.getOrNull(st.home)?.let { cost -> "Next: ${Gear.homes[st.home + 1]} for $cost gold, you have ${st.gold}" + if (st.gold < cost) ": ${cost - st.gold} to go" else "" },
            enabled = canWrite) { t -> wear(Wardrobe.HOME, if (t == cur.home) null else t.toString()) }
        if (canWrite) HomeButtons(h, state)
        LooksGallery(h, worn.look, st.wardrobe.shown.containsKey(Wardrobe.LOOK), fitness, canWrite) { id -> wear(Wardrobe.LOOK, id) }
        Auras(st.wardrobe.earned, worn.aura, canWrite) { a -> wear(Wardrobe.AURA, a) }
    }
}

@Composable
private fun GearRow(title: String, names: List<String>, owned: Int, power: Int, worn: Int, next: String?, enabled: Boolean, onPick: (Int) -> Unit) {
    Text(title, color = C.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEachIndexed { i, name ->
            val own = i <= owned
            val isNext = i == owned + 1 && owned == power
            val label = when {
                own -> name
                isNext -> name
                else -> "Locked"
            }
            val note = listOfNotNull(
                if (i == worn) "wearing" else null,
                if (i == power) "your power" else null,
                if (!own && isNext) "next" else null,
            ).joinToString(" · ")
            Column(
                Modifier.widthIn(min = 96.dp).heightIn(min = 56.dp)
                    .background(if (i == worn) C.Violet.copy(alpha = 0.22f) else if (own) C.Surface else Color(0xFF0F0B15), RoundedCornerShape(12.dp))
                    .border(1.dp, if (i == worn) C.Violet.copy(alpha = 0.7f) else Color.Transparent, RoundedCornerShape(12.dp))
                    .clickable(enabled = enabled && own && i != worn, role = Role.Button) { onPick(i) }
                    .semantics(mergeDescendants = true) { contentDescription = listOf(label, if (own) "owned" else if (isNext) "next" else "locked", note).filter { it.isNotEmpty() }.joinToString(", ") }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(if (own) label else if (isNext) label else "🔒", color = if (own) C.Text else C.Faint, fontSize = 13.sp)
                if (note.isNotEmpty()) Text(note, color = if (i == worn) C.Violet else C.Muted, fontSize = 11.sp)
            }
        }
    }
    next?.let { Text(it, color = C.Faint, fontSize = 12.sp) }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun HomeButtons(h: Hero, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val buy = h.state.wardrobe.buy
    var busy by remember { mutableStateOf(false) }
    // The Undo button shows while its 2 minutes run (checked again on the hero under the lock).
    LaunchedEffect(buy) { while (buy != null && System.currentTimeMillis() - buy.at < Wardrobe.UNDO_MS) { kotlinx.coroutines.delay(5_000); tick = System.currentTimeMillis() } }
    fun handle(r: RpgStore.Buy) = when (r) { is RpgStore.Buy.Ok -> state.toast(r.text); is RpgStore.Buy.No -> state.toast(r.why) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Gear.homeCost.getOrNull(h.state.home)?.let { cost ->
            // Review r1: one purchase per tap (busy) and per shown home (a second tap that arrives late buys nothing).
            val home = h.state.home
            Button(enabled = !busy, onClick = { busy = true; scope.launch { try { handle(ctx.rpgStore.buyHome(home)) } finally { busy = false } } }, colors = ButtonDefaults.buttonColors(containerColor = C.Amber, contentColor = C.Bg)) { Text("Buy · 🪙 $cost") }
        }
        if (buy != null && tick - buy.at in 0 until Wardrobe.UNDO_MS && h.state.home == buy.n) {
            TextButton(onClick = { scope.launch { handle(ctx.rpgStore.undoHome()) } }) { Text("Undo purchase", color = C.Muted) }
        }
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun LooksGallery(h: Hero, worn: String?, pinned: Boolean, fitness: List<FitnessLook>, enabled: Boolean, onWear: (String?) -> Unit) {
    val ver = com.hobbies.tracker.rpg.Identity.shown(h.state.identity) ?: return
    val looks = h.state.wardrobe.looks.filter { it.identityV == ver.v }.map { Triple(it.id, it.at, lookName(it.trigger) to it.state) } +
        fitness.filter { it.v == ver.v }.map { Triple(it.wlk, it.at, "Stronger look" to it.state) }
    Text("✨ Your looks", color = C.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    if (looks.isEmpty()) { Text("Each upgrade your hero reaches makes a new look here. Every look stays.", color = C.Faint, fontSize = 12.sp); return }
    looks.sortedBy { it.second }.forEach { (id, _, nameState) ->
        val (name, s) = nameState
        val wearing = id == worn
        Row(Modifier.padding(vertical = 4.dp)) {
            Text(name + if (s == Wardrobe.READY) "" else " · on its way", color = C.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (s == Wardrobe.READY && enabled) {
                if (wearing) TextButton(onClick = { onWear(null) }) { Text("Follow my power", color = C.Muted) }
                else TextButton(onClick = { onWear(id) }) { Text("Wear", color = C.Violet) }
            }
        }
    }
    if (worn == null) Text("Following your power: the newest look is shown.", color = C.Faint, fontSize = 12.sp)
    // Review r1: a pinned look that can't be shown here (another hero version, or a look not on this phone) can still be let go.
    if (worn == null && pinned && enabled) TextButton(onClick = { onWear(null) }) { Text("Follow my power", color = C.Muted) }
    Spacer(Modifier.height(10.dp))
}

private fun lookName(trigger: String): String = when {
    trigger == Wardrobe.BASE -> "Starting look"
    trigger.startsWith("w") -> "Weapon upgrade ${trigger.drop(1)}"
    trigger.startsWith("a") -> "Armour upgrade ${trigger.drop(1)}"
    else -> "Look"
}

@Composable
private fun Auras(earned: List<String>, worn: String?, enabled: Boolean, onWear: (String?) -> Unit) {
    Text("🌟 Auras", color = C.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    Wardrobe.AURAS.forEach { a ->
        val name = if (a == Wardrobe.AURA_GLOW) "Golden glow" else "Ember glow"
        val how = if (a == Wardrobe.AURA_GLOW) "Earned by reaching the last armour" else "Earned by a 30-day streak"
        Row(Modifier.padding(vertical = 4.dp)) {
            Column(Modifier.weight(1f)) {
                Text(name, color = if (a in earned) C.Text else C.Faint, fontSize = 13.sp)
                Text(if (a in earned) "Earned" else how, color = C.Faint, fontSize = 11.sp)
            }
            if (a in earned && enabled) {
                if (a == worn) TextButton(onClick = { onWear(null) }) { Text("Take off", color = C.Muted) }
                else TextButton(onClick = { onWear(a) }) { Text("Wear", color = C.Violet) }
            }
        }
    }
}
