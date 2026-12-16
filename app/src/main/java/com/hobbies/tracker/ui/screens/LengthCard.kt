package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.LengthText
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.net.HttpFetch
import com.hobbies.tracker.net.LengthFound
import com.hobbies.tracker.net.Lengths
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch

/**
 * B20: length, time left and the expected finish on the title page, with "Find length" (a look-up you confirm first,
 * like B19) and "Set my own" (always wins; can be cleared). Calm: plain text, no deadline, no pop-ups.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LengthCard(i: Item, state: AppState) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    // P7-09d (PERF-9): collect only this title's logs (the itemId index), not the whole logs table.
    val mineFlow = remember(repo, i.id) { repo.logsFor(i.id) }
    val mine by mineFlow.collectAsState(initial = emptyList())
    val lines = remember(i, mine) { LengthText.of(i, mine, System.currentTimeMillis()) }
    var finding by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<LengthFound>?>(null) }
    var typing by remember { mutableStateOf(false) }
    val lookups = remember { Lengths(HttpFetch) }

    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface) {
        Column(Modifier.padding(16.dp)) {
            Text("LENGTH & PACE", style = MaterialTheme.typography.labelSmall, color = C.Faint)
            Spacer(Modifier.height(6.dp))
            Text(lines.length, color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            lines.source?.let { Text(it, color = C.Muted, fontSize = 13.sp) }
            lines.left.forEach { Text(it, color = C.Text.copy(alpha = 0.85f)) }
            lines.finish?.let { Text(it, color = C.Text.copy(alpha = 0.85f)) }
            lines.why?.let { Text(it, color = C.Faint, fontSize = 12.sp) }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(enabled = !finding, onClick = {
                    finding = true
                    scope.launch {
                        val keys = repo.lengthKeys()
                        val r = runCatching { lookups.find(i.title, i.type, keys) }.getOrDefault(emptyList())
                        finding = false
                        if (r.isEmpty()) state.toast(noneFound(i.type, keys)) else found = r
                    }
                }) { Text(if (finding) "Looking up…" else "Find length") }
                TextButton(onClick = { typing = true }) { Text(if (i.length?.isManual == true) "Change my length" else "Set my own") }
                if (i.length?.isManual == true) TextButton(onClick = {
                    scope.launch { repo.setLength(i.id) { it.copy(length = LengthEstimate.clearManual(it.length)) }; state.toast("Your length was removed") }
                }) { Text("Clear mine", color = C.Muted) }
            }
        }
    }

    found?.let { list ->
        AlertDialog(
            onDismissRequest = { found = null },
            title = { Text("Which one is it?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (i.length?.isManual == true) Text("You set your own length. Tapping a match replaces it.", color = C.Muted, fontSize = 12.sp)
                    list.forEach { f ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                found = null
                                scope.launch { repo.setLength(i.id) { cur -> f.applyTo(cur) }; state.toast("Length saved") }
                            }.padding(vertical = 6.dp).semantics { contentDescription = "${f.title}, ${f.detail}. Tap to use." },
                        ) {
                            Text(listOfNotNull(f.title, f.year).joinToString(" · "), color = C.Text, fontWeight = FontWeight.SemiBold)
                            Text(f.detail, color = C.Muted, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { found = null }) { Text("Cancel") } },
        )
    }

    if (typing) {
        val cur = i.length?.takeIf { it.isManual }?.minutes
        var hours by remember { mutableStateOf(cur?.let { (it / 60).toString() } ?: "") }
        var mins by remember { mutableStateOf(cur?.let { (it % 60).takeIf { m -> m > 0 }?.toString() } ?: "") }
        val total = (hours.toIntOrNull() ?: 0) * 60 + (mins.toIntOrNull() ?: 0)
        val value = LengthEstimate.manual(total.takeIf { it > 0 }, System.currentTimeMillis())
        AlertDialog(
            onDismissRequest = { typing = false },
            title = { Text(if (i.type == MediaType.SERIES || i.type == MediaType.ANIME) "How long is the whole show?" else "How long is it?") },
            text = {
                Column {
                    Text("Your own length always wins over a look-up.", color = C.Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                    Row {
                        OutlinedTextField(hours, { t -> hours = t.filter { it.isDigit() }.take(4) }, label = { Text("Hours") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(110.dp))
                        Spacer(Modifier.width(10.dp))
                        OutlinedTextField(mins, { t -> mins = t.filter { it.isDigit() }.take(2) }, label = { Text("Minutes") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(110.dp))
                    }
                    if (total > LengthEstimate.MAX_MINUTES) Text("That is more than 2000 hours.", color = C.Muted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = value != null, onClick = {
                    typing = false
                    // C03: keeps what the source knows (aired / planned episodes, still airing); only the minutes are yours.
                    scope.launch { repo.setLength(i.id) { cur -> cur.copy(length = LengthEstimate.manual(value!!.minutes, value.at, cur.length)) }; state.toast("Length saved") }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { typing = false }) { Text("Cancel") } },
        )
    }
}

private fun noneFound(type: MediaType, keys: Lengths.Keys): String = when {
    type == MediaType.GAME && !keys.hasIgdb && keys.rawg.isBlank() -> "Game lengths need an IGDB key (Settings › Connected apps › Game info). You can set your own length."
    else -> "No length found. You can set your own."
}
