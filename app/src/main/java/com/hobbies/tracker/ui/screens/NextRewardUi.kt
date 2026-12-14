package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.RewardBarPrefs
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.NextReward
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.CrashLog
import com.hobbies.tracker.ui.components.CardDivider
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch

/**
 * P5-02a (D178): the next reward bar. One line with the next real reward (unit, amount left, how sure), and a small list
 * below it on a tap. Read-only: it shows numbers the hero already has and never pays, claims or saves anything (the pin is
 * a display choice on this phone). Never moves: no animation, glow or countdown. Calm at night, in quiet hours and while
 * driving (B28-T03): muted colours only.
 */
@Composable
fun NextRewardBar(hero: Hero, prefs: Settings, modifier: Modifier = Modifier, readOnly: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val all = remember(hero, readOnly) { runCatching { NextReward.candidates(hero, readOnly) }.onFailure { CrashLog.error(ctx, "next reward", it) }.getOrDefault(emptyList()) }
    val reward = prefs.reward
    val shown = NextReward.pick(all, reward.pinned) ?: return
    val look = NextReward.look(Motion.nightOrDriving(prefs))
    var open by rememberSaveable { mutableStateOf(false) }
    fun pin(key: String?) { scope.launch { ctx.repo.prefs.updateReward { it.copy(pin = key ?: "") } } }
    HCard(modifier) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = if (open) "Hide the list" else "Show all next rewards") { open = !open }
                .semantics { contentDescription = "Next reward: " + shown.line },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(shown.emoji, fontSize = 18.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Next reward" + if (reward.pinned == shown.key) " · pinned" else "", color = C.Muted, fontSize = 11.sp)
                Text(shown.line, color = if (look.muted) C.Muted else C.Text, fontWeight = if (look.bold) FontWeight.SemiBold else FontWeight.Normal, fontSize = 14.sp)
            }
            Text(if (open) "▴" else "▾", color = C.Muted, fontSize = 14.sp)
        }
        if (open) {
            CardDivider()
            all.forEach { c ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(c.emoji, fontSize = 14.sp)
                    Spacer(Modifier.width(8.dp))
                    Text(c.line, color = if (c.confidence == NextReward.Confidence.UNKNOWN) C.Faint else C.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    androidx.compose.foundation.layout.Box(Modifier.semantics { contentDescription = (if (reward.pinned == c.key) "Unpin: " else "Pin: ") + c.line }) {
                        if (reward.pinned == c.key) TextAction("Unpin", { pin(null) }) else TextAction("Pin", { pin(c.key) })
                    }
                }
            }
            Note("A view only: rewards are paid by the game as before. \"About\" numbers come from a looked-up length; with no known length there is no number.")
        }
    }
}

/** P5-02a (D178): the bar on Home, only when switched on in Settings › Home & moments (off by default). */
@Composable
fun NextRewardHome(settings: Settings) {
    if (!settings.reward.onHome) return
    val ctx = LocalContext.current
    val st by ctx.rpgStore.state.collectAsState()
    val readOnly by ctx.rpgStore.readOnly.collectAsState()
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val s = snap ?: return
    if (st.cls == null) return
    val hero = remember(st, s, settings.unlocked, settings.streakFreeze) {
        runCatching { Rpg.hero(s, st, settings.unlocked, settings.streakFreeze) }.onFailure { CrashLog.error(ctx, "next reward home", it) }.getOrNull()
    } ?: return
    NextRewardBar(hero, settings, readOnly = readOnly)
}

/** P5-02a: the Settings card with the Home switch (and a way to clear the pin). */
@Composable
fun RewardBarCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    val r: RewardBarPrefs = settings.reward
    fun change(f: (RewardBarPrefs) -> RewardBarPrefs) { scope.launch { ctx.repo.prefs.updateReward(f) } }
    HCard {
        com.hobbies.tracker.ui.components.CardTitle("Next reward bar", "The line on Hero with your next real reward and what is left. Tap it for the full list; pin one to keep it there.")
        com.hobbies.tracker.ui.components.SwitchRow("Also on Home", "Show the bar on Home too, below What now.", r.onHome) { on -> change { it.copy(onHome = on) } }
        if (r.pinned != null) {
            CardDivider()
            com.hobbies.tracker.ui.components.SecondaryButton("Clear the pin", { change { it.copy(pin = "") } }, Modifier.fillMaxWidth())
        }
        Note("These choices stay on this phone. The bar only shows numbers; it never pays or changes a reward.")
    }
}
