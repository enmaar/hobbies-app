package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.ReleaseFile
import com.hobbies.tracker.data.Releases
import com.hobbies.tracker.net.HttpFetch
import com.hobbies.tracker.net.ReleaseCandidate
import com.hobbies.tracker.net.ReleaseSources
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.ReleaseAlerts
import com.hobbies.tracker.system.ReleaseStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.CardDivider
import com.hobbies.tracker.ui.components.GroupLabel
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PageScaffold
import com.hobbies.tracker.ui.components.SettingRow
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** B25: the Settings overview line for Notifications. */
fun releasesSummary(f: ReleaseFile?): String =
    if (f?.enabled == true) "New releases on · digest at %02d:%02d".format(Releases.clampHour(f.digestHour), f.digestMinute) else "New releases off"

/** B25 (D87, D89): Settings › Notifications › New releases. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReleaseSettingsCard(state: AppState, onOpenReleases: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val f by ReleaseStore.state(ctx).collectAsState()
    val file = f ?: ReleaseFile()
    var picking by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    HCard {
        Text("NEW RELEASES", style = MaterialTheme.typography.labelSmall, color = C.Faint)
        SwitchRow(
            "New episodes, chapters and games",
            "At most one notification a day when something you follow is out: new episodes or chapters of shows and manga you watch, read or are caught up with, and Someday / Up next games on their release day. Never at night (21:00–04:00) or while driving. Nothing in your list changes by itself.",
            file.enabled,
        ) { on ->
            scope.launch {
                ReleaseStore.setEnabled(ctx, on)
                if (on) {
                    // The first check only notes what is already out (no notification for it).
                    state.toast("New releases on. Checking what's out now…")
                    runCatching { ReleaseAlerts.run(ctx, digest = false) }
                }
            }
        }
        if (file.enabled) {
            CardDivider()
            SettingRow("Daily digest", "%02d:%02d · between 06:00 and 20:59".format(Releases.clampHour(file.digestHour), file.digestMinute)) { TextAction("Change", { picking = true }) }
            SettingRow("Check now", if (file.lastRunAt > 0) "Last check " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(file.lastRunAt)) else "Not checked yet") {
                TextAction(if (checking) "Checking…" else "Check", {
                    checking = true
                    scope.launch {
                        val r = runCatching { ReleaseAlerts.run(ctx, digest = false) }.getOrNull()
                        checking = false
                        state.toast(when {
                            r == null -> "Couldn't check right now"
                            r.checked == 0 -> "Nothing to check yet: follow a title from its page"
                            r.queued > 0 -> "${r.queued} new, in your next digest"
                            r.failed > 0 -> "Checked ${r.checked}, ${r.failed} couldn't be reached"
                            else -> "Checked ${r.checked}, nothing new"
                        })
                    }
                }, enabled = !checking)
            }
            if (BuildConfig.IS_TEST) Note("Hobbies Test checks only when you tap Check (no background reminders).")
        }
        onOpenReleases?.let { open -> CardDivider(); SettingRow("Releases", "Out now, coming up, no date yet, can't check", onClick = open) }
    }
    if (picking) {
        val tp = rememberTimePickerState(Releases.clampHour(file.digestHour), file.digestMinute, true)
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Daily digest time") },
            text = { Column { Text("Between 06:00 and 20:59, so it never arrives at night.", color = C.Muted, fontSize = 12.sp); TimePicker(tp) } },
            confirmButton = { TextButton(onClick = {
                picking = false
                scope.launch { ReleaseStore.setDigestTime(ctx, tp.hour, tp.minute); state.toast("Digest at %02d:%02d".format(Releases.clampHour(tp.hour), tp.minute)) }
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
            containerColor = C.Surface2,
        )
    }
}

/** B25 (D89): every followed title by Out now / Coming up / No date yet / Can't check. Tapping one opens it. */
@Composable
fun ReleasesScreen(onBack: () -> Unit, onOpenItem: (Long) -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val items by repo.allItems.collectAsState(initial = emptyList())
    val f by ReleaseStore.state(ctx).collectAsState()
    val file = f ?: ReleaseFile()
    var hasRawg by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { hasRawg = repo.lengthKeys().rawg.isNotBlank() }
    val zone = ZoneId.systemDefault()
    val now = System.currentTimeMillis()
    val followed = items.filter { Releases.eligible(it) && Releases.switchedOn(file.watch(it)) }
    val groups = followed.groupBy { Releases.group(it, file.watch(it), Releases.linkFor(it, file.watch(it), hasRawg), now, file.enabled) }
    PageScaffold("Releases", onBack) {
        if (!file.enabled) item {
            HCard { SettingRow("New releases are off", "Turn them on in Settings › Notifications. You can still see what's known below.", onClick = onSettings) { TextAction("Open", onSettings) } }
        }
        if (followed.isEmpty()) item { Note("Nothing followed yet. Shows and manga you watch, read or are caught up with, and games on your Someday or Up next list, appear here.") }
        Releases.Group.entries.forEach { g ->
            val list = groups[g].orEmpty().sortedBy { it.title.lowercase() }
            if (list.isNotEmpty()) {
                item { GroupLabel(g.title) }
                item {
                    HCard {
                        list.forEachIndexed { n, i ->
                            if (n > 0) CardDivider()
                            val w = file.watch(i)
                            val l = Releases.linkFor(i, w, hasRawg)
                            val line = Releases.statusLine(i, w, file, l, now, zone, showOff = false)
                            // P4-05 (D121): where a game's date comes from and what it can't tell.
                            val scopeLine = Releases.dateScope(i, l)
                            Column(Modifier.fillMaxWidth().clickable { onOpenItem(i.id) }.padding(vertical = 6.dp).semantics { contentDescription = "${i.title}. $line.${scopeLine?.let { " $it." } ?: ""} Opens the title." }) {
                                Text("${i.moment.emoji} ${i.title}", color = C.Text, fontWeight = FontWeight.SemiBold)
                                Text(line, color = C.Muted, fontSize = 13.sp)
                                scopeLine?.let { Text(it, color = C.Faint, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** B25 (D87–D89): the title page's release row: status, the per-title switch, Snooze and Find / change link. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReleaseCard(i: Item, state: AppState) {
    if (!Releases.supported(i.type)) return
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    val f by ReleaseStore.state(ctx).collectAsState()
    val file = f ?: ReleaseFile()
    val w = file.watch(i)
    var hasRawg by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { hasRawg = repo.lengthKeys().rawg.isNotBlank() }
    val link = Releases.linkFor(i, w, hasRawg)
    val now = System.currentTimeMillis()
    var finding by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<ReleaseCandidate>?>(null) }
    val line = Releases.statusLine(i, w, file, link, now, ZoneId.systemDefault())

    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface) {
        Column(Modifier.padding(16.dp)) {
            Text("RELEASE ALERTS", style = MaterialTheme.typography.labelSmall, color = C.Faint)
            Spacer(Modifier.height(6.dp))
            Text(line, color = C.Text.copy(alpha = 0.9f))
            link?.let { l -> Text("Linked to " + providerName(l.provider) + (l.name.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") + if (l.auto) " (from how you added it)" else "", color = C.Faint, fontSize = 12.sp) }
            // P4-05 (D121): game dates say what they can't tell (platform, region).
            Releases.dateScope(i, link)?.let { Text(it, color = C.Faint, fontSize = 12.sp) }
            if (Releases.eligible(i)) {
                Spacer(Modifier.height(4.dp))
                SwitchRow("Release alerts for this title", null, Releases.switchedOn(w)) { on -> scope.launch { ReleaseStore.setFollow(ctx, i, on) } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(enabled = !finding, onClick = {
                        finding = true
                        scope.launch {
                            val keys = repo.lengthKeys()
                            val r = withContext(Dispatchers.IO) { runCatching { ReleaseSources(HttpFetch).search(i.title, i.type, keys) }.getOrDefault(emptyList()) }
                            finding = false
                            if (r.isEmpty()) state.toast("Nothing found. Check the title, or try again when you're online.") else found = r
                        }
                    }) { Text(if (finding) "Looking up…" else if (link == null) "Find release info" else "Change link") }
                    if (link != null) TextButton(onClick = { scope.launch { ReleaseStore.unlink(ctx, i); state.toast("Link removed") } }) { Text("Unlink", color = C.Muted) }
                    if (w.snoozeUntil > now) TextButton(onClick = { scope.launch { ReleaseStore.unsnooze(ctx, i) } }) { Text("End snooze") }
                    else if (link != null && Releases.switchedOn(w)) TextButton(onClick = { scope.launch { ReleaseStore.snooze(ctx, i); state.toast("Snoozed for 7 days") } }) { Text("Snooze 7 days") }
                }
            }
        }
    }

    found?.let { list ->
        AlertDialog(
            onDismissRequest = { found = null },
            title = { Text("Which one is it?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Release alerts follow the one you tap. What's already out won't be announced.", color = C.Muted, fontSize = 12.sp)
                    list.forEach { cand ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                found = null
                                scope.launch {
                                    ReleaseStore.link(ctx, i, cand.link)
                                    state.toast("Linked. Checking…")
                                    runCatching { checkOne(ctx, i) }
                                }
                            }.padding(vertical = 6.dp).semantics { contentDescription = "${cand.title}, ${cand.detail}. Tap to use." },
                        ) {
                            Text(cand.title, color = C.Text, fontWeight = FontWeight.SemiBold)
                            Text(cand.detail, color = C.Muted, fontSize = 12.sp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { found = null }) { Text("Cancel") } },
        )
    }
}

/** A first check right after linking: only the baseline (and the status line), never a notification. */
private suspend fun checkOne(ctx: android.content.Context, i: Item): Unit = withContext(Dispatchers.IO) {
    val w = ReleaseStore.get(ctx).watch(i)
    val keys = ctx.repo.lengthKeys()
    val hasRawg = keys.rawg.isNotBlank()
    val link = Releases.linkFor(i, w, hasRawg) ?: return@withContext
    val zone = ZoneId.systemDefault()
    // B25 closeout F02: an answer is kept only if the title still has this link (not linked / unlinked meanwhile).
    when (val r = ReleaseSources(HttpFetch).check(link, keys)) {
        is com.hobbies.tracker.net.ReleaseResult.Ok -> ReleaseStore.applyAnswer(ctx, i, w.gen, link, hasRawg) { f, cur ->
            val (nw, ev) = Releases.evaluate(i, cur, r.info, link, System.currentTimeMillis(), zone)
            Releases.enqueue(f.withWatch(i, nw), ev)
        }
        is com.hobbies.tracker.net.ReleaseResult.Failed -> ReleaseStore.applyAnswer(ctx, i, w.gen, link, hasRawg) { f, cur ->
            f.withWatch(i, cur.copy(triedAt = System.currentTimeMillis(), problem = r.problem.name))
        }
    }
    Unit
}

private fun providerName(p: String) = when (p) {
    "anilist" -> "AniList"; "tvmaze" -> "TVmaze"; "mu" -> "MangaUpdates"; "steam" -> "Steam"; "rawg" -> "RAWG"; "igdb" -> "IGDB"; else -> p
}
