package com.hobbies.tracker.ui.screens

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.flow.first
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hobbies.tracker.data.ConnectedApps
import com.hobbies.tracker.data.SecretValues
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.sync.ListenSyncService
import com.hobbies.tracker.sync.Psn
import com.hobbies.tracker.sync.Sync
import com.hobbies.tracker.sync.SyncLinks
import com.hobbies.tracker.sync.Trakt
import com.hobbies.tracker.system.ScrollApps
import com.hobbies.tracker.system.ScrollCatcherService
import com.hobbies.tracker.system.ScrollTime
import com.hobbies.tracker.system.WindDown
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.HCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Bumps when you come back from Android settings, so permission states refresh. */
@Composable
private fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    return tick
}

private fun open(ctx: android.content.Context, url: String) =
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

@Composable
fun BedtimeExtras(s: Settings) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = rememberResumeTick()
    val dndOk = remember(tick) { WindDown.hasDndAccess(ctx) }
    com.hobbies.tracker.ui.components.StepperRow("Episodes per night", "The widget counts them down, then says goodnight.", s.bedtimeEpisodes, "episodes per night",
        onMinus = { scope.launch { ctx.repo.prefs.setBedtimeEpisodes(s.bedtimeEpisodes - 1) } },
        onPlus = { scope.launch { ctx.repo.prefs.setBedtimeEpisodes(s.bedtimeEpisodes + 1) } })
    Toggle("Goodnight nudge", "After your last episode: \"That's your two. Goodnight 🌙\"", s.windDown) { scope.launch { ctx.repo.prefs.setWindDown(it) } }
    Toggle(
        "Do Not Disturb until 7:00",
        if (dndOk) "Turns on Do Not Disturb after the last episode, and off again at 7:00." else "Needs Do Not Disturb access. Tap to allow.",
        s.windDownDnd && dndOk,
    ) { on ->
        scope.launch { ctx.repo.prefs.setWindDownDnd(on) }
        if (on && !dndOk) runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

@Composable
fun ScrollCatcherSection(s: Settings, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = rememberResumeTick()
    var bump by remember { mutableIntStateOf(0) }
    val enabled = remember(tick, bump) { ScrollCatcherService.isEnabled(ctx) }
    val usageOk = remember(tick) { ScrollTime.hasAccess(ctx) }
    var picker by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val effective = remember(s.scrollApps, tick) { ScrollApps.effective(ctx, s.scrollApps) }
    Section("Scroll catcher") {
        Text(
            "When you open an app you picked, Hobbies shows a calm card with your manga (or, when that works better for you, your best fit right now): pick it up instead, or keep scrolling for 5 minutes.",
            color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(6.dp))
        Row2("Scroll catcher", if (enabled) "On ✓" else "Off. Turn on \"Hobbies scroll catcher\" in Accessibility.") {
            TextButton(onClick = { ctx.startActivity(ScrollCatcherService.settingsIntent()) }) { Text(if (enabled) "Settings" else "Turn on") }
        }
        val oneTap = remember(tick) { com.hobbies.tracker.system.BlockerSwitch.canToggle(ctx) }
        Row2(
            "Using a bank app?",
            if (enabled) "Banks refuse to open while the blocker is on. Pause it, bank, then turn it back on from the notification."
            else if (oneTap) "Blocker is paused. Tap to turn it back on." else "Blocker is off. Tap, then switch \"Hobbies scroll catcher\" on.",
        ) {
            TextButton(onClick = {
                if (enabled) {
                    if (com.hobbies.tracker.system.BlockerSwitch.pause(ctx)) state.toast("Paused. Your bank app works now.")
                    else ctx.startActivity(ScrollCatcherService.settingsIntent())
                } else com.hobbies.tracker.system.BlockerSwitch.resume(ctx)
                scope.launch { kotlinx.coroutines.delay(800); bump++ }
            }) { Text(if (enabled) "Pause" else "Turn on") }
        }
        Row2("Apps to catch", if (effective.isEmpty()) "None picked" else effective.joinToString(", ") { appLabel(ctx, it) }) {
            TextButton(onClick = { picker = true }) { Text("Choose") }
        }
        Toggle(
            "Block Shorts & Reddit videos",
            if (System.currentTimeMillis() < s.shortsPassUntil) "Unlocked for a moment (2-minute pass)"
            else "YouTube Shorts (also in Morphe) and Reddit's video feed get closed with a hobby tip. Type the sentence on the card for a 2-minute pass.",
            s.shortsBlock,
        ) { on -> scope.launch { ctx.repo.prefs.setShortsBlock(on) } }
        val awake = remember(tick) { ScrollCatcherService.batteryExempt(ctx) }
        Row2("Keep the blocker awake", if (awake) "On ✓ (battery saver won't pause it)" else "Stops Samsung's battery saver from pausing the blocker.") {
            if (!awake) TextButton(onClick = {
                runCatching { ctx.startActivity(ScrollCatcherService.batteryIntent(ctx)) }
                    .onFailure { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }) { Text("Allow") }
        }
        Row2("Hobbies vs scrolling", if (usageOk) "On ✓ (shown on Home and Stats)" else "Shows today's scrolling time next to your hobby time. Needs usage access.") {
            if (!usageOk) TextButton(onClick = { ctx.startActivity(ScrollTime.settingsIntent()) }) { Text("Allow") }
        }
        // B23 (D78, D80): the phone-only pop-up history and what the card learns from it.
        val catches by remember { com.hobbies.tracker.system.ScrollCatches.state(ctx) }.collectAsState()
        val cf = catches
        if (cf != null) {
            Toggle(
                "Learn from pop-ups",
                "Remembers when a pop-up showed and what you did in the next 15 minutes, to pick the suggestion that works best for you. Stays on this phone: not in backups, not synced.",
                cf.learn,
            ) { on -> scope.launch { com.hobbies.tracker.system.ScrollCatches.setLearn(ctx, on) } }
            Row2("Pop-up history", if (cf.records.isEmpty()) "Nothing remembered" else "${cf.records.size} pop-ups remembered (kept 180 days)") {
                if (cf.records.isNotEmpty()) TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
            }
        }
        if (s.caught > 0) Text("Caught ${s.caught} times · you picked a hobby ${s.choseHobby} times", color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete pop-up history?") },
        text = { Text("Forgets every remembered pop-up and what followed it. The scroll catcher keeps working; your counters, rewards and achievements stay.") },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                scope.launch { com.hobbies.tracker.system.ScrollCatches.delete(ctx); state.toast("Pop-up history deleted") }
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
    if (picker) AppPicker(s.scrollApps.ifEmpty { effective }, onDismiss = { picker = false }) { chosen ->
        scope.launch { ctx.repo.prefs.setScrollApps(chosen); state.toast("Saved") }
        picker = false
    }
}

private fun appLabel(ctx: android.content.Context, pkg: String): String = ScrollApps.presets[pkg] ?: runCatching {
    ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

@Composable
private fun AppPicker(initial: Set<String>, onDismiss: () -> Unit, onSave: (Set<String>) -> Unit) {
    val ctx = LocalContext.current
    var chosen by remember { mutableStateOf(initial) }
    val apps = remember {
        val pm = ctx.packageManager
        val launchable = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }.distinct().filter { it != ctx.packageName }
        launchable.map { it to appLabel(ctx, it) }
            .sortedWith(compareBy({ it.first !in ScrollApps.presets }, { it.second.lowercase() }))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Which apps pull you into scrolling?") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(apps) { (pkg, label) ->
                    Row(Modifier.fillMaxWidth().clickable { chosen = if (pkg in chosen) chosen - pkg else chosen + pkg }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = pkg in chosen, onCheckedChange = { chosen = if (it) chosen + pkg else chosen - pkg })
                        Text(label, color = C.Text)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(chosen) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        containerColor = C.Surface2,
    )
}

@Composable
fun AppLinksSection(s: Settings, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sec by ctx.repo.prefs.secrets.flow.collectAsState(initial = SecretValues())
    val tick = rememberResumeTick()
    val listenOk = remember(tick) { ListenSyncService.isEnabled(ctx) }
    var syncing by remember { mutableStateOf(false) }
    var traktCode by remember { mutableStateOf<Trakt.DeviceCode?>(null) }

    fun status(source: String) = s.syncInfo[source]?.let { val (t, m) = it.split('|', limit = 2).let { p -> p[0] to p.getOrElse(1) { "" } }; "$m · $t" }
    // P4-04 (D111, DEF-14): one card per service with a plain status; a service that is set up starts folded.
    val input = connectedInput(s, sec, listenOk)
    fun st(x: ConnectedApps.Service) = ConnectedApps.state(x, input)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      ServiceCard(ConnectedApps.Service.ANILIST, st(ConnectedApps.Service.ANILIST), status("anilist")) {
        Text("1. In Mihon: Settings › Tracking › sign in to AniList, so your chapters sync there.\n2. Make your AniList list public.\n3. Type your AniList user name here.", color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        SaveField("AniList user name", s.anilistUser) { scope.launch { ctx.repo.prefs.setAnilistUser(it); state.toast("Saved") } }

      }
      ServiceCard(ConnectedApps.Service.TRAKT, st(ConnectedApps.Service.TRAKT), status("trakt")) {
        if (sec.traktAccess.isNotBlank()) {
            Row2("Trakt", "Connected ✓") {
                TextButton(onClick = { scope.launch { ctx.repo.prefs.secrets.clearTrakt() } }) { Text("Disconnect", color = C.Rose) }
            }
        } else {
            Text(
                "In Nuvio, connect Trakt so it logs what you watch. Then make a free Trakt app: trakt.tv/oauth/applications › New application (name: Hobbies, redirect uri: urn:ietf:wg:oauth:2.0:oob). Paste its Client ID here and tap Connect. New Trakt apps have no Client Secret, so leave that empty.",
                color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { open(ctx, "https://trakt.tv/oauth/applications/new") }) { Text("Open Trakt apps page") }
            var id by remember(sec.traktClientId) { mutableStateOf(sec.traktClientId) }
            var secret by remember(sec.traktSecret) { mutableStateOf(sec.traktSecret) }
            // B11: the app's credentials are shown as dots, with an eye button to check what was pasted.
            com.hobbies.tracker.ui.components.Field(id, { id = it }, "Trakt Client ID", secret = true)
            Spacer(Modifier.height(6.dp))
            com.hobbies.tracker.ui.components.Field(secret, { secret = it }, "Trakt Client Secret (only older apps)", secret = true)
            TextButton(enabled = id.isNotBlank(), onClick = {
                scope.launch {
                    ctx.repo.prefs.secrets.setTraktApp(id, secret)
                    runCatching { Trakt.startDevice(ctx) }.onSuccess { traktCode = it }.onFailure { state.toast("Trakt didn't accept that Client ID") }
                }
            }) { Text("Connect Trakt") }

            // No free connection left on Trakt? Read the public profile instead.
            Spacer(Modifier.height(8.dp))
            if (sec.traktUser.isNotBlank() && sec.traktClientId.isNotBlank()) {
                Row2("Trakt profile", "Reading @${sec.traktUser} ✓") {
                    TextButton(onClick = { scope.launch { ctx.repo.prefs.secrets.setTraktUser("") } }) { Text("Stop", color = C.Rose) }
                }
            } else {
                Text(
                    "\"Connection limit reached\" on Trakt? Skip Connect: fill in the Client ID above, then your Trakt user name here. Hobbies then reads your public watch history and uses no connection. Your Trakt profile must not be private.",
                    color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                )
                SaveField("Trakt user name", sec.traktUser) { name ->
                    scope.launch {
                        if (id.isBlank()) { state.toast("Fill in the Trakt Client ID first"); return@launch }
                        ctx.repo.prefs.secrets.setTraktApp(id, secret)
                        ctx.repo.prefs.secrets.setTraktUser(name)
                        val r = runCatching { Sync.syncAll(ctx) }.getOrDefault(emptyList()).firstOrNull { it.source == "trakt" }
                        state.toast(r?.let { "Trakt: ${it.message}" } ?: "Saved")
                    }
                }
            }
        }

      }
      ServiceCard(ConnectedApps.Service.LISTEN, st(ConnectedApps.Service.LISTEN), null) {
        Toggle("Follow what Listen plays", "Updates the chapter, time left and listening time while you listen.", s.listenSync) { scope.launch { ctx.repo.prefs.setListenSync(it) } }
        Row2("Notification access", if (listenOk) "On ✓" else "Needed to see what Listen is playing. Tap Allow and turn on \"Hobbies: Listen progress\".") {
            if (!listenOk) TextButton(onClick = { ctx.startActivity(ListenSyncService.settingsIntent()) }) { Text("Allow") }
        }
        if (!listenOk) {
            Text(
                "Switch greyed out (\"Restricted setting\")? Android does that for apps installed from a file. Tap App info › ⋮ (top right) › Allow restricted settings, then tap Allow again.",
                color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = {
                ctx.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("App info") }
        }

      }
      ServiceCard(ConnectedApps.Service.STEAM, st(ConnectedApps.Service.STEAM), status("steam")) {
        Text("1. Get a free key at steamcommunity.com/dev/apikey (any domain name works, e.g. localhost).\n2. In Steam: Profile › Edit › Privacy › Game details: Public.\n3. Paste the key and your profile link here.", color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        TextButton(onClick = { open(ctx, "https://steamcommunity.com/dev/apikey") }) { Text("Open Steam key page") }
        SaveField("Steam Web API key", sec.steamKey, secret = true) { scope.launch { ctx.repo.prefs.secrets.setSteamKey(it); state.toast("Saved") } }
        Spacer(Modifier.height(6.dp))
        SaveField("Steam profile link or SteamID", s.steamId) { scope.launch { ctx.repo.prefs.setSteamId(it); state.toast("Saved") } }

      }
      ServiceCard(ConnectedApps.Service.PSN, st(ConnectedApps.Service.PSN), status("psn")) {
        if (sec.psnRefresh.isNotBlank() || sec.psnNpsso.isNotBlank()) {
            val left = Psn.daysLeft(sec.psnRefreshExp)
            val psnState = when {
                sec.psnRefresh.isBlank() -> "Code saved, tap Sync now"
                left == null -> "Connected ✓"
                left <= Psn.WARN_DAYS -> "Connected · ⚠️ needs a new code in $left day${if (left == 1) "" else "s"}"
                else -> "Connected ✓ · works until " + java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(sec.psnRefreshExp))
            }
            Row2("PlayStation", psnState) {
                TextButton(onClick = { scope.launch { ctx.repo.prefs.secrets.clearPsn() } }) { Text("Disconnect", color = C.Rose) }
            }
        }
        Text(
            "Unofficial, so it may break. 1) Sign in at playstation.com in your browser. 2) Open the code page below: it shows {\"npsso\":\"…\"}. 3) Copy it (the whole line is fine) and paste it here. Sony makes it last about 2 months; the app reminds you a week before. Don't sign out of playstation.com afterwards, that cancels the code.",
            color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { open(ctx, "https://www.playstation.com/") }) { Text("1. Sign in") }
            TextButton(onClick = { open(ctx, "https://ca.account.sony.com/api/v1/ssocookie") }) { Text("2. Get code") }
        }
        SaveField("npsso code", "", secret = true, button = "Save code") { pasted ->
            scope.launch {
                val code = Psn.cleanCode(pasted)
                if (code == null) { state.toast("That doesn't look like the code. Copy the long text after \"npsso\":"); return@launch }
                ctx.repo.prefs.secrets.setNpsso(code)
                state.toast("Checking with PlayStation…")
                val msg = Psn.check(ctx)
                state.toast("PlayStation: $msg")
                if (msg.startsWith("Connected")) runCatching { Sync.syncAll(ctx) }
            }
        }

      }
      HCard {
        Note("Keys and sign-ins stay on this phone and aren't included in backups.")
        TextButton(enabled = !syncing, onClick = {
            syncing = true
            scope.launch {
                val r = runCatching { Sync.syncAll(ctx) }.getOrDefault(emptyList())
                syncing = false
                state.toast(if (r.isEmpty()) "Nothing set up yet" else r.joinToString("\n") { "${SyncLinks.label(it.source)}: ${it.message}" })
            }
        }) { Text(if (syncing) "Syncing…" else "🔄 Sync now") }
        Text("Syncs by itself every few hours and when you open the app.", color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
      }
    }

    traktCode?.let { code ->
        LaunchedEffect(code) {
            val end = System.currentTimeMillis() + code.expiresIn * 1000L
            while (System.currentTimeMillis() < end) {
                delay(code.interval * 1000L)
                val done = runCatching { Trakt.pollDevice(ctx, code) }.getOrElse { traktCode = null; state.toast("Trakt connection was cancelled"); return@LaunchedEffect }
                if (done) { traktCode = null; state.toast("Trakt connected ✓"); runCatching { Sync.syncAll(ctx) }; return@LaunchedEffect }
            }
            traktCode = null
        }
        AlertDialog(
            onDismissRequest = { traktCode = null },
            title = { Text("Connect Trakt") },
            text = {
                Column {
                    Text("Open ${code.url} and enter this code:", color = C.Muted)
                    Spacer(Modifier.height(10.dp))
                    SelectionContainer { Text(code.userCode, color = C.Text, fontSize = 32.sp, fontWeight = FontWeight.Bold) }
                    Spacer(Modifier.height(10.dp))
                    Text("This closes by itself once you've approved it.", color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { open(ctx, code.url) }) { Text("Open Trakt") } },
            dismissButton = { TextButton(onClick = { traktCode = null }) { Text("Cancel") } },
            containerColor = C.Surface2,
        )
    }
}

/** P4-04 (D111): what the Connected apps rules may know (whether each value is there, never the value itself). */
internal fun connectedInput(s: Settings, sec: SecretValues, listenAccess: Boolean) = ConnectedApps.Input(
    anilistUser = s.anilistUser.isNotBlank(),
    traktConnected = sec.traktAccess.isNotBlank(),
    traktClientId = sec.traktClientId.isNotBlank(),
    traktUser = sec.traktUser.isNotBlank(),
    listenOn = s.listenSync,
    listenAccess = listenAccess,
    steamKey = sec.steamKey.isNotBlank(),
    steamId = s.steamId.isNotBlank(),
    psnRefresh = sec.psnRefresh.isNotBlank(),
    psnCode = sec.psnNpsso.isNotBlank(),
    psnDaysLeft = if (sec.psnRefresh.isNotBlank()) Psn.daysLeft(sec.psnRefreshExp) else null,
    psnWarnDays = Psn.WARN_DAYS,
    rawgKey = sec.rawgKey.isNotBlank(),
    igdbId = sec.igdbId.isNotBlank(),
    igdbSecret = sec.igdbSecret.isNotBlank(),
)

/** P4-04 (D111): the overview at the top of Connected apps: one line per service, in page order. */
@Composable
fun ConnectedOverview(s: Settings) {
    val ctx = LocalContext.current
    val sec by ctx.repo.prefs.secrets.flow.collectAsState(initial = SecretValues())
    val tick = rememberResumeTick()
    val listenOk = remember(tick) { ListenSyncService.isEnabled(ctx) }
    val input = connectedInput(s, sec, listenOk)
    com.hobbies.tracker.ui.components.HCard {
        com.hobbies.tracker.ui.components.CardTitle("Overview", ConnectedApps.summary(input))
        ConnectedApps.overview(input).forEach { (svc, st) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${svc.emoji} ${svc.title}", color = C.Text, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(st.label, color = stateColor(st), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
        }
    }
}

internal fun stateColor(st: ConnectedApps.State) = when (st) {
    ConnectedApps.State.SET -> C.Violet
    ConnectedApps.State.ATTENTION -> C.Amber
    ConnectedApps.State.NOT_SET -> C.Faint
}

/** True once the saved settings and the keys store have both been read (P4-04 review round 2). */
@Composable
internal fun connectedReady(): Boolean {
    val ctx = LocalContext.current
    val ready by produceState(false) {
        ctx.repo.prefs.secrets.flow.first(); ctx.repo.prefs.flow.first(); value = true
    }
    return ready
}

/**
 * P4-04 (D111): one service: what it does, its status and (folded once it is set up) its steps and fields. Tapping the
 * header folds or unfolds it.
 */
@Composable
internal fun ServiceCard(svc: ConnectedApps.Service, st: ConnectedApps.State, lastSync: String?, content: @Composable () -> Unit) {
    // Review rounds 1–2: decided once, when the saved settings and keys have loaded (they arrive a moment after the
    // first frame): a set-up service starts folded. Saving a key later never folds the card under the person's hands.
    val ready = connectedReady()
    // Round 3: survives scrolling away in the list and rotation, so the person's own fold choice stays.
    var chosen by androidx.compose.runtime.saveable.rememberSaveable(svc.name) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(ready) { if (ready && chosen == null) chosen = st != ConnectedApps.State.SET }
    // Restyle (D907): in a new skin every service starts folded (the Overview above says what works); its steps open on tap.
    val mythic = com.hobbies.tracker.ui.components.LocalMythicFrame.current
    var mythicOpen by androidx.compose.runtime.saveable.rememberSaveable(svc.name + "|m") { mutableStateOf(false) }
    val open = if (mythic) mythicOpen else chosen ?: false
    com.hobbies.tracker.ui.components.HCard {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clickable(onClickLabel = if (open) "Fold" else "Unfold", role = androidx.compose.ui.semantics.Role.Button) { if (mythic) mythicOpen = !open else chosen = !open }
                .semantics { stateDescription = if (open) "Open" else "Folded" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("${svc.emoji} ${svc.title}", color = C.Text, style = androidx.compose.material3.MaterialTheme.typography.titleSmall)
                Text(st.label + (lastSync?.let { " · $it" } ?: ""), color = stateColor(st), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
            if (mythic && !open && st != ConnectedApps.State.SET) Text("Connect", color = com.hobbies.tracker.ui.screens.LocalMythic.current.accent, style = androidx.compose.material3.MaterialTheme.typography.labelLarge, modifier = Modifier.clearAndSetSemantics {})
            else Text(if (open) "▲" else "▼", color = C.Faint, modifier = Modifier.clearAndSetSemantics {})
        }
        if (open) {
            Text(svc.does, color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
private fun SaveField(label: String, value: String, secret: Boolean = false, button: String = "Save", onSave: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    // B11: the field takes the full width (readable on a narrow screen and with large text); Save appears under it.
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        com.hobbies.tracker.ui.components.Field(text, { text = it }, label, secret = secret)
        if (text != value) com.hobbies.tracker.ui.components.TextAction(button, { onSave(text) })
    }
}
