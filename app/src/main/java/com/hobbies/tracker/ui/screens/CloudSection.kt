package com.hobbies.tracker.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.cloud
import com.hobbies.tracker.repo
import com.hobbies.tracker.cloud.CloudConfig
import com.hobbies.tracker.cloud.CloudSession
import com.hobbies.tracker.cloud.CloudState
import com.hobbies.tracker.cloud.Preview
import com.hobbies.tracker.cloud.SyncEngine
import com.hobbies.tracker.cloud.SyncStatus
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Settings › Online profile: sign in with an email link, and see how syncing is going. */
@Composable
fun CloudSection(state: AppState) {
    val ctx = LocalContext.current
    val cloud = ctx.cloud
    val scope = rememberCoroutineScope()
    val session by cloud.auth.flow.collectAsState(initial = CloudSession())
    val sync by cloud.state.collectAsState(initial = CloudState())
    var busy by remember { mutableStateOf(false) }
    val prefs by ctx.repo.prefs.flow.collectAsState(initial = com.hobbies.tracker.data.Settings())
    var computerCode by remember { mutableStateOf<String?>(null) }

    computerCode?.let { code ->
        AlertDialog(
            onDismissRequest = { computerCode = null },
            title = { Text("Sign in on a computer") },
            text = {
                Column {
                    Text("On the Hobbies website, choose \"Sign in with your phone\" and type:", color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(14.dp))
                    Text(code, color = C.Text, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(14.dp))
                    Text("Works once, for 5 minutes. Only type it on a computer you trust.", color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { computerCode = null }) { Text("Done") } },
            containerColor = C.Surface2,
        )
    }

    Section("Online profile") {
        val testServer = cloud.isTestServer
        if (!CloudConfig.isSetUp && !testServer) {
            Text("The online profile isn't set up in this version of the app yet.", color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
            return@Section
        }

        if (session.signedIn || testServer) {
            // B04b: when syncing waits for a choice (after a restore, a new phone, two different saves).
            SyncChoiceCard(state, sync, held = prefs.cloudHoldSince > 0)
            Text(
                "Your lists and progress are kept in sync with your online profile. Changes from the web version or from Claude show up here within seconds while the app is open, and within 15 minutes on the widgets.",
                color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(4.dp))
            val last = if (sync.lastSync > 0) DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(sync.lastSync)) else "not yet"
            val pending = if (sync.pending > 0) " · ${sync.pending} change${if (sync.pending == 1) "" else "s"} waiting" else ""
            Row2(
                if (testServer) "Hobbies Test · isolated test server" else "Signed in as ${session.email.ifBlank { "you" }}",
                when (sync.status) {
                    SyncStatus.SYNCING -> "Synchronizing…"
                    SyncStatus.UP_TO_DATE -> "Up to date ✓ · last synced $last" + if (sync.live) " · live" else ""
                    SyncStatus.PENDING -> "Changes waiting to be sent$pending · last synced $last"
                    SyncStatus.OFFLINE -> "Offline — changes are saved on this phone$pending · last synced $last"
                    SyncStatus.FAILED -> "⚠️ Couldn't sync: ${sync.error ?: "unknown problem"}$pending · last good sync $last. Trying again by itself."
                    SyncStatus.RECOVERY -> "Waiting for your choice above · nothing is sent or received"
                    SyncStatus.PAUSED_RESTORE -> "Paused after restore · nothing is sent or received"
                    SyncStatus.OFF -> "Not synced yet"
                },
            ) {
                TextButton(enabled = !sync.syncing && sync.status != SyncStatus.RECOVERY && sync.status != SyncStatus.PAUSED_RESTORE, onClick = {
                    scope.launch { if (cloud.syncNow(sendStatus = true)) state.toast("Synced ✓") else state.toast(cloud.state.value.error ?: "Not synced") }
                }) { Text(if (sync.status == SyncStatus.FAILED || sync.status == SyncStatus.OFFLINE) "Retry" else "Sync now") }
            }
            if (sync.unreadable > 0) {
                Text("${sync.unreadable} item${if (sync.unreadable == 1) "" else "s"} from your online profile can't be read by this version yet. They are fetched again on every sync; nothing was skipped or changed.", color = C.Amber, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
            if (sync.heroElsewhere) {
                Text("Your hero lives on another phone now. This phone shows it but doesn't change it (rewards, shop and gear happen there).", color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
            if (sync.notes.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                sync.notes.takeLast(3).forEach { Text("• $it", color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall) }
                TextButton(onClick = { cloud.clearNotes() }) { Text("Got it") }
            }
            if (testServer) return@Section
            Row2("Sign in on a computer", "Shows a code to type on the Hobbies website. No email needed.") {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        runCatching { cloud.auth.computerCode() }
                            .onSuccess { computerCode = it }
                            .onFailure { state.toast(it.message ?: "Couldn't make a code") }
                        busy = false
                    }
                }) { Text("Get code") }
            }
            if (BuildConfig.WEB_URL.isNotBlank()) {
                Row2("Web version & Claude", "Open Hobbies on your computer. Connect Claude from its Settings.") {
                    TextButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.WEB_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Text("Open") }
                }
            }
            Row2("Sign out", "Your data stays on this phone and online.") {
                TextButton(onClick = { scope.launch { cloud.auth.signOut(); state.toast("Signed out") } }) { Text("Sign out", color = C.Rose) }
            }
            return@Section
        }

        Text(
            "Sign in to keep your Hobbies online. Then you can use it on your computer, and Claude can check and change things for you. If your online profile is empty, what's on this phone becomes your profile; if it already has a save, you choose which one to keep.",
            color = C.Muted, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(8.dp))
        if (session.pendingEmail.isBlank()) {
            var email by remember { mutableStateOf("") }
            OutlinedTextField(
                email, { email = it }, label = { Text("Your email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(enabled = !busy && email.contains('@'), onClick = {
                busy = true
                scope.launch {
                    runCatching { cloud.auth.sendLink(email) }
                        .onSuccess { state.toast("Check your email ✉️") }
                        .onFailure { state.toast(it.message ?: "Couldn't send the email") }
                    busy = false
                }
            }) { Text(if (busy) "Sending…" else "Send sign-in link") }
        } else {
            Text(
                "We emailed ${session.pendingEmail}. Open the email on this phone and tap the link. Opened it on another device? Type the 6-digit code from the email here:",
                color = C.Text, fontSize = 13.sp,
            )
            var code by remember { mutableStateOf("") }
            OutlinedTextField(
                code, { code = it.filter { c -> c.isDigit() }.take(8) }, label = { Text("Code") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(enabled = !busy && code.length >= 6, onClick = {
                busy = true
                scope.launch {
                    runCatching { cloud.auth.verifyCode(session.pendingEmail, code) }
                        .onSuccess { state.toast("Signed in ✓") }
                        .onFailure { state.toast(it.message ?: "That code didn't work") }
                    busy = false
                }
            }) { Text("Sign in with code") }
            // Leftovers pass 3 (D500): a network failure here shows a message instead of closing the app, like the first Send.
            TextButton(onClick = {
                scope.launch {
                    runCatching { cloud.auth.sendLink(session.pendingEmail) }
                        .onSuccess { state.toast("Sent again") }
                        .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; state.toast(it.message ?: "Couldn't send the email") }
                }
            }) { Text("Send again") }
            TextButton(onClick = { scope.launch { cloud.auth.cancelPending() } }) { Text("Use another email", color = C.Muted) }
        }
    }
}

/**
 * B04b: the phone and the online profile are two different saves (a restore, an empty new phone, a replacement made on
 * another phone). Nothing is merged or overwritten until you pick one here and confirm it on the preview.
 */
@Composable
private fun SyncChoiceCard(state: AppState, sync: CloudState, held: Boolean) {
    val ctx = LocalContext.current
    val cloud = ctx.cloud
    val scope = rememberCoroutineScope()
    val needs = sync.needs
    if (!held && needs == null) return
    var ask by remember { mutableStateOf<Pair<String, Preview>?>(null) }
    var busy by remember { mutableStateOf(false) }

    val (title, body) = when {
        needs == "replace" -> "Replacing your online profile didn't finish." to
            "Nothing was lost. Continue to finish it safely, or choose again."
        held -> "Syncing is paused because you restored a backup." to
            "Your online profile still has the save from before the restore. This phone keeps working normally. Choose what to do:"
        needs == "recovery" -> "Your online profile has a save, and this phone is empty." to
            "Use it here to get your titles, history, settings and hero back. Nothing online is changed by looking."
        needs == "epoch" -> "Your online profile was replaced from another device." to
            "To keep it safe, this phone doesn't send anything into it. Use the online profile here, or replace it with this phone's save."
        else -> "This phone and your online profile have different saves." to
            "Nothing was merged. Choose which save to keep; the other one is kept as a copy."
    }

    fun start(kind: String) {
        busy = true
        scope.launch {
            val p = cloud.preview()
            busy = false
            if (p == null) state.toast("Couldn't reach your online profile. Try again when you're online.") else ask = kind to p
        }
    }

    androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp), color = C.Amber.copy(alpha = 0.12f), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(title, color = C.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(body, color = C.Muted, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            if (needs == "replace") {
                TextButton(enabled = !busy, onClick = { start("replace") }) { Text("Continue replacing the online profile") }
            }
            TextButton(enabled = !busy, onClick = { start("recover") }) { Text("Use my online profile on this phone") }
            TextButton(enabled = !busy, onClick = { start("replace") }) { Text("Replace my online profile with this phone") }
            TextButton(enabled = !busy, onClick = { state.toast("OK — this phone keeps working on its own. Nothing is sent or received.") }) { Text("Keep this phone offline for now", color = C.Faint) }
        }
    }
    Spacer(Modifier.height(8.dp))

    ask?.let { (kind, p) ->
        val replace = kind == "replace"
        AlertDialog(
            onDismissRequest = { if (!busy) ask = null },
            title = { Text(if (replace) "Replace your online profile?" else "Use your online profile here?") },
            text = {
                Column {
                    Text("On this phone: ${p.localTitles} titles, ${p.localLogs} sessions${p.localHero?.let { ", hero $it" } ?: ""}", color = C.Text, fontSize = 13.sp)
                    Text("Online: ${p.onlineTitles} titles, ${p.onlineLogs} sessions${p.onlineHero?.let { ", hero $it" } ?: ""}", color = C.Text, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (replace) "The online profile becomes exactly this phone's save. A copy of the online profile is kept on this phone and online first. The web version and Claude then see this phone's save."
                        else "This phone's save becomes exactly your online profile, hero included. A backup of this phone is made first (Backup history). This phone then keeps the hero; another phone only shows it.",
                        color = C.Muted, fontSize = 12.sp,
                    )
                    if (!replace && sync.pending > 0) {
                        // D45: unsent changes are only replaced after this clear confirmation, and they stay in that backup.
                        Spacer(Modifier.height(6.dp))
                        Text("⚠ ${sync.pending} change${if (sync.pending == 1) "" else "s"} on this phone ${if (sync.pending == 1) "hasn't" else "haven't"} been sent yet. ${if (sync.pending == 1) "It is" else "They are"} replaced here too, and kept in that backup.", color = C.Amber, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val r = if (replace) cloud.replaceOnline(p) else cloud.recoverOnline(p)
                        busy = false; ask = null
                        state.toast(when (r) {
                            is SyncEngine.Choice.Done -> r.message
                            is SyncEngine.Choice.Changed -> r.message
                            is SyncEngine.Choice.Failed -> r.message
                        })
                    }
                }) { Text(if (busy) "Working…" else if (replace) "Replace online" else "Use online here") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { ask = null }) { Text("Cancel") } },
            containerColor = C.Surface2,
        )
    }
}
