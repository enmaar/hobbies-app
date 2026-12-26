package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.data.AccentChoice
import com.hobbies.tracker.data.CardDensity
import com.hobbies.tracker.data.HoloPref
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.MotionPref
import com.hobbies.tracker.data.StartTab
import com.hobbies.tracker.data.TextSize
import com.hobbies.tracker.data.UiPrefs
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.components.CardDivider
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.HoloSticker
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.LocalUi
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.launch

/** The overview summary of Settings › Appearance. */
fun appearanceSummary(u: UiPrefs): String =
    "${u.cardDensity.label} cards · text ${u.text.label.lowercase()} · motion ${u.motionPref.label.lowercase()} · ${u.accentChoice.label}"

/**
 * B12: Settings › Appearance. Every change is saved at once and shows straight away in the live preview at the top
 * (and everywhere else in the app). "Back to the default look" puts back exactly the look from before B12.
 */
fun LazyListScope.appearanceItems() {
    item { LookPreview() }
    item { LookCards() }
    item { LookMotion() }
    // Phase 8 F1 (D816): the three skins, Hobbies Test only until the owner's P1 gate.
    if (com.hobbies.tracker.ui.theme.Skins.canSwitch) item { LookSkin() }
    // The private Blender pack (D938): loaded once from its part files; Hobbies Test only, pictures only.
    if (com.hobbies.tracker.BuildConfig.IS_TEST) item { com.hobbies.tracker.ui.blender.BlenderPackCard() }
    item { LookColorAndStart() }
    item { LookReset() }
}

@Composable
private fun rememberLookChange(): ((UiPrefs) -> UiPrefs) -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    return { change -> scope.launch { ctx.repo.prefs.updateUi(change) } }
}

@Composable
private fun LookPreview() {
    val ui = LocalUi.current
    HCard {
        CardTitle("Live preview", "This is how a moment looks on Home with your choices. Its buttons do nothing here.")
        Spacer(Modifier.height(Space.s))
        Box(Modifier.semantics(mergeDescendants = false) { }) {
            MomentCard(
                moment = Moment.BEDTIME, item = previewItem(Moment.BEDTIME),
                info = CardInfo(next = previewItem(Moment.QUICK).copy(title = "Next in line"), episodesGoal = 2),
                actions = CardActions(), onOpen = {}, onAdd = {},
                density = ui.cardDensity, covers = ui.covers,
            )
        }
    }
}

@Composable
private fun LookCards() {
    val ui = LocalUi.current
    val change = rememberLookChange()
    val system = LocalDensity.current.fontScale / ui.text.scale
    HCard {
        CardTitle("Cards and text")
        ChoiceRow("Card size", ui.cardDensity.hint, CardDensity.entries.map { it.label }, ui.cardDensity.ordinal) { i ->
            change { it.copy(density = CardDensity.entries[i].name) }
        }
        CardDivider()
        ChoiceRow(
            "Text size",
            "On top of Android's own font size (now %.2f×), so both settings count.".format(system).replace(".00×", "×"),
            TextSize.entries.map { it.label }, ui.text.ordinal,
        ) { i -> change { it.copy(textSize = TextSize.entries[i].name) } }
        CardDivider()
        SwitchRow("Cover artwork", "Show cover pictures on Home. Off gives a calmer, text-first Home.", ui.covers) { on -> change { it.copy(covers = on) } }
    }
}

@Composable
private fun LookMotion() {
    val ui = LocalUi.current
    val ctx = LocalContext.current
    val change = rememberLookChange()
    val systemOff = Motion.systemOff(ctx)
    HCard {
        CardTitle("Motion and shine")
        ChoiceRow("Motion", ui.motionPref.hint, MotionPref.entries.map { it.label }, ui.motionPref.ordinal) { i ->
            change { it.copy(motion = MotionPref.entries[i].name) }
        }
        if (systemOff) Note("Android's \"Remove animations\" is on, so nothing moves whatever you pick here.")
        else Note("At night and while driving the app is always calm, whatever you pick here.")
        CardDivider()
        // B16: optional sound and buzz for big moments. Kept on this phone only (not in backups, not synced).
        var sound by remember { mutableStateOf(com.hobbies.tracker.ui.fx.Feedback.soundOn(ctx)) }
        var buzz by remember { mutableStateOf(com.hobbies.tracker.ui.fx.Feedback.vibrateOn(ctx)) }
        SwitchRow("Celebration sound", "A short fanfare for a level-up, boss or rare sticker. Never at night, in the car or on a silent phone.", sound) {
            sound = it; com.hobbies.tracker.ui.fx.Feedback.setSound(ctx, it)
        }
        SwitchRow("Celebration buzz", "A short vibration for a level-up, boss or new home. Never at night or in the car.", buzz) {
            buzz = it; com.hobbies.tracker.ui.fx.Feedback.setVibrate(ctx, it)
        }
        CardDivider()
        ChoiceRow("Holographic stickers", ui.holoPref.hint, HoloPref.entries.map { it.label }, ui.holoPref.ordinal) { i ->
            change { it.copy(holo = HoloPref.entries[i].name) }
        }
        val sample = com.hobbies.tracker.rpg.Stickers.all.firstOrNull { it.rarity == com.hobbies.tracker.rpg.Rarity.EPIC && it.asset != null }
            ?: com.hobbies.tracker.rpg.Stickers.all.firstOrNull()
        if (sample != null) {
            Spacer(Modifier.height(Space.xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                HoloSticker(sample, unlocked = true, modifier = Modifier.size(72.dp))
                Spacer(Modifier.padding(start = Space.s))
                Note("A sample sticker with this setting. Tilt the phone to see the Full shine move.")
            }
        }
    }
}

/**
 * F1 (D812, D816): which skin this phone shows. Hobbies Test only; kept on this phone only (never synced or backed up).
 * Switching redraws the screens in place: timers, Undo and where you are stay, and nothing else is saved.
 */
@Composable
private fun LookSkin() {
    val ctx = LocalContext.current
    val skins = listOf(com.hobbies.tracker.ui.theme.Skin.ARENA, com.hobbies.tracker.ui.theme.Skin.ARCHIPELAGO,
        com.hobbies.tracker.ui.theme.Skin.ORBIT, com.hobbies.tracker.ui.theme.Skin.CLASSIC)
    HCard {
        CardTitle("Skin (Hobbies Test)")
        ChoiceRow(
            "Skin", "Colors, letters and corners of the three new looks. Only on this phone; the new layouts come later.",
            skins.map { it.label }, skins.indexOf(com.hobbies.tracker.ui.theme.Skins.current),
        ) { i -> com.hobbies.tracker.ui.theme.Skins.set(ctx, skins[i]) }
        SwitchRow(
            "Show a third of the cards", "Test only: about one card in three of every rarity shows as yours in the card book. Nothing is saved or earned.",
            TestCards.on,
        ) { TestCards.set(ctx, it) }
        // Motion VI.2 (D873): the review look; off = the current Mythic look exactly. Only with the private picture pack.
        if (Vi2.pack) SwitchRow(
            "Motion VI.2 look", "Test only: the new moment pictures and their lights on the three skins. Off shows the current look.",
            Vi2.on,
        ) { Vi2.set(ctx, it) }
        // Boss Motion 03 (D880): the moving bosses; off = the still boss pictures exactly. Only with the private pack.
        if (com.hobbies.tracker.ui.bossmotion.BossMotion.pack) SwitchRow(
            "Boss Motion 03", "Test only: the Home boss fights back, reacts to your progress and falls when you finish. Off shows the still boss.",
            com.hobbies.tracker.ui.bossmotion.BossMotion.on,
        ) { com.hobbies.tracker.ui.bossmotion.BossMotion.set(ctx, it) }
        androidx.compose.runtime.LaunchedEffect(Unit) { com.hobbies.tracker.ui.blender.BlenderPack.refresh(ctx.applicationContext) }
        // Blender speed test (D937): only with its private pack; opens a full-screen test, nothing is saved.
        val probe = androidx.compose.runtime.remember(com.hobbies.tracker.ui.blender.BlenderPack.index) { com.hobbies.tracker.ui.blender.BlenderProbe.pack(ctx) }
        var probeOpen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        if (probe) {
            Note("Blender speed test: Blender pets and hero on the Arena place, to see if this phone plays them smoothly. Nothing is saved.")
            SecondaryButton("Open Blender speed test", { probeOpen = true })
        }
        if (probeOpen) com.hobbies.tracker.ui.blender.BlenderProbe.Screen { probeOpen = false }
    }
}

@Composable
private fun LookColorAndStart() {
    val ui = LocalUi.current
    val change = rememberLookChange()
    HCard {
        CardTitle("Accent and start")
        Text("Accent color", style = MaterialTheme.typography.bodyLarge, color = C.Text)
        Text("Buttons, switches and the selected tab. The six moment colors stay the same.", style = MaterialTheme.typography.bodyMedium, color = C.Muted)
        Spacer(Modifier.height(Space.xs))
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            AccentChoice.entries.forEach { a ->
                val on = a == ui.accentChoice
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(Color(a.argb))
                        .border(if (on) 3.dp else 0.dp, if (on) C.Text else Color.Transparent, CircleShape)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { change { it.copy(accent = a.name) } })
                        .semantics { contentDescription = a.label },
                    contentAlignment = Alignment.Center,
                ) { if (on) Icon(Icons.Filled.Check, null, tint = C.Bg) }
            }
        }
        Text(ui.accentChoice.label, style = MaterialTheme.typography.bodySmall, color = C.Muted, modifier = Modifier.padding(top = Space.xxs))
        // F1: a new skin keeps its own main color (no mixing of skin identities); the choice applies to the current look.
        if (com.hobbies.tracker.ui.theme.Skins.current != com.hobbies.tracker.ui.theme.Skin.CLASSIC) Note("The ${com.hobbies.tracker.ui.theme.Skins.current.label} skin uses its own main color; your accent returns with the current look.")
        CardDivider()
        ChoiceRow("Open the app on", "The tab you see first when Hobbies starts.", StartTab.entries.map { it.label }, ui.start.ordinal) { i ->
            change { it.copy(startTab = StartTab.entries[i].name) }
        }
    }
}

@Composable
private fun LookReset() {
    val ui = LocalUi.current
    val change = rememberLookChange()
    Column(Modifier.fillMaxWidth().padding(vertical = Space.xs)) {
        SecondaryButton("Back to the default look", { change { it.resetLook() } }, Modifier.fillMaxWidth(), enabled = !ui.isDefaultLook)
        Note(
            if (ui.isDefaultLook) "You're using the default look." else "Normal cards, default text, covers on, full motion and holo, Twilight violet, opens on Home.",
            Modifier.padding(top = Space.xxs),
        )
    }
}
