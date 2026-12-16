package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch

/**
 * P5-03b (D184, D187–D189): the reward vault on Hero › Overview. Everything in it is already yours; this only shows it.
 * Unseen lines show at their level (Secret / Hint / Preview); "Reveal all" and "Later" are equal choices, and the vault
 * never opens itself. Revealing pays nothing and changes nothing else.
 */
@Composable
internal fun VaultCard(st: RpgState, state: AppState, readOnly: Boolean) {
    val v = st.vault
    if (v.entries.isEmpty()) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val busy by ctx.rpgStore.readOnly.collectAsState()
    // The save this card was read from (a reveal from before a restore or an online replacement changes nothing).
    val token = remember(st) { ctx.rpgStore.vaultToken() }
    var showSeen by remember { mutableStateOf(false) }
    val open: (String) -> Unit = { id -> scope.launch { VaultReveal.request(ctx, id)?.let { state.toast(it) } } }
    val unseen = v.entries.filter { Vault.unseen(it) }.sortedByDescending { it.at }
    val seen = v.entries.filter { !Vault.unseen(it) }.sortedByDescending { it.at }
    Section("🎁 Reward vault") {
        Text(
            if (unseen.isEmpty()) "Everything you earned is already yours. Nothing is waiting to be shown."
            else "${unseen.size} reward${if (unseen.size == 1) "" else "s"} waiting to be shown. ${if (unseen.size == 1) "It's" else "They're"} already yours; reveal whenever you like.",
            color = C.Muted, fontSize = 13.sp,
        )
        unseen.take(20).forEach { e ->
            val (t, s0) = Vault.shown(e)
            val s = if (Vault.isLegacy(e)) listOf(s0, "from before the vault").filter { it.isNotEmpty() }.joinToString(" · ") else s0
            // P6-03 (D252/D254): tap a line to open its step-up reveal (it waits in the car and in quiet hours).
            val canOpen = !readOnly && !busy && e.state == Vault.READY
            Row(Modifier.fillMaxWidth().padding(top = 6.dp).let { m -> if (canOpen) m.clickable(onClickLabel = "Open") { open(e.id) } else m }) {
                Column(Modifier.weight(1f)) {
                    Text("• $t", color = C.Text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (s.isNotEmpty()) Text(s, color = C.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (canOpen) Text("Open ›", color = C.Violet, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (unseen.size > 20) Text("…and ${unseen.size - 20} more", color = C.Muted, fontSize = 12.sp)
        if (unseen.isNotEmpty() && !readOnly && !busy) Row(Modifier.padding(top = 6.dp)) {
            TextAction(if (unseen.size > 20) "Reveal these" else "Reveal all", {
                // Review round 2 (B-3): only the lines this card shows (never lines past the list or added since).
                val shownIds = unseen.take(20).map { it.id }.toSet()
                scope.launch { if (!ctx.rpgStore.revealVault(shownIds, token)) state.toast("Couldn't open the vault right now. Nothing is lost.") }
            })
            TextAction("Later", { state.toast("They stay in the vault.") })
        }
        if (seen.isNotEmpty()) {
            TextAction(if (showSeen) "Hide shown rewards" else "Shown rewards (${seen.size})", { showSeen = !showSeen })
            if (showSeen) seen.take(30).forEach { e ->
                val (t, s0) = Vault.shown(e)
                val s = if (Vault.isLegacy(e)) listOf(s0, "from before the vault").filter { it.isNotEmpty() }.joinToString(" · ") else s0
                // P6-03: a shown line can be watched again (opens at Full; nothing is saved or paid).
                val again = !readOnly && !busy && e.state == Vault.REVEALED
                Text("• $t${if (s.isNotEmpty()) " · $s" else ""}", color = C.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = if (again) Modifier.fillMaxWidth().clickable(onClickLabel = "Show again") { open(e.id) }.padding(vertical = 4.dp) else Modifier)
            }
        }
        if (v.folded > 0) Text("${v.folded} older rewards are kept as a count (already yours).", color = C.Muted, fontSize = 12.sp)
    }
}
