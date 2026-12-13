package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpgStore
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.BackupHealth
import com.hobbies.tracker.backup.BackupStatus
import com.hobbies.tracker.backup.Backups
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.RecoveryPoint
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Green is only used for a backup that was written and checked (B02b: no green without proof). */
private val Ok = Color(0xFF7EE0A1)

private fun whenText(ms: Long): String {
    if (ms <= 0) return "never"
    val now = System.currentTimeMillis()
    val day = 24L * 60 * 60 * 1000
    val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(ms))
    return when {
        now - ms < day && java.time.LocalDate.now() == java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate() -> "today at $time"
        now - ms < 2 * day -> "yesterday at $time"
        else -> DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))
    }
}

/** A backup that passed every check and waits for the owner's yes. */
private data class Pending(val ok: Inspection.Ok, val source: String)

/** Settings › Backup & recovery. */
@Composable
fun BackupSection(state: AppState, s: Settings) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var points by remember { mutableStateOf<List<RecoveryPoint>>(emptyList()) }
    var reload by remember { mutableStateOf(0) }
    var pending by remember { mutableStateOf<Pending?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var showAll by remember { mutableStateOf(false) }
    var forgetOld by remember { mutableStateOf(false) }
    val notice by Backups.notice.collectAsState()

    LaunchedEffect(reload, s.lastBackupAt) { points = runCatching { Backups.recoveryPoints(ctx) }.getOrDefault(emptyList()) }

    fun check(source: String, inspect: suspend () -> Inspection) {
        scope.launch {
            busy = "Checking the backup…"
            when (val i = runCatching { inspect() }.getOrElse { Inspection.Problem(Backups.friendly(it)) }) {
                is Inspection.Ok -> pending = Pending(i, source)
                is Inspection.Problem -> problem = i.reason
            }
            busy = null
        }
    }

    val saveCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            busy = "Saving and checking the copy…"
            runCatching { Backups.writeToPickedFile(ctx, uri) }
                .onSuccess { state.toast("Saved and checked ✓") }
                .onFailure { problem = "The copy wasn't saved: ${Backups.friendly(it)}" }
            busy = null
        }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val ok = runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }.isSuccess
            if (!ok) { problem = "Hobbies didn't get lasting permission for that folder. Try another one."; return@launch }
            repo.prefs.setBackupFolder(uri.toString())
            busy = "Making the first backup in that folder…"
            Backups.backupNow(ctx)
                .onSuccess { state.toast("Backups will go to that folder ✓") }
                .onFailure { problem = "That folder didn't work: ${Backups.friendly(it)}" }
            busy = null; reload++
        }
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        check("A file you picked") { Backups.inspectUri(ctx, uri) }
    }

    val pendingRestore = reload >= 0 && Backups.engine(ctx).restoreInProgress()
    val sum = BackupStatus.summary(
        s.lastBackupAt, s.backupErrorAt, s.backupFolderUri != null, s.lastFolderBackupAt, s.folderErrorAt,
        pendingRestore, System.currentTimeMillis(),
    )
    val health = sum.health

    // B11: the design-system card; on its own Settings page the top bar already says "Backup & recovery".
    com.hobbies.tracker.ui.components.HCard {
        Column {
            if (com.hobbies.tracker.ui.components.LocalCardTitles.current) {
                com.hobbies.tracker.ui.components.CardTitle("Backup & recovery")
                Spacer(Modifier.height(4.dp))
            }

            notice?.let { n ->
                Banner(n, C.Amber) { TextButton(onClick = { Backups.notice.value = null }) { Text("OK") } }
                Spacer(Modifier.height(10.dp))
            }
            if (pendingRestore) {
                Banner("A restore didn't finish. Rewards and syncing wait until your save is put back.", C.Rose) {
                    TextButton(onClick = { scope.launch { Backups.showNotice(Backups.recoverOnStart(ctx)); reload++ } }) { Text("Try again") }
                }
                Spacer(Modifier.height(10.dp))
            }

            // Header: shield and status.
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (tint, title) = when (health) {
                    BackupHealth.PROTECTED -> Ok to "Your adventure is protected"
                    BackupHealth.PHONE_ONLY -> C.Amber to "Saved on this phone only"
                    BackupHealth.OLD -> C.Amber to "Your backups are getting old"
                    BackupHealth.PROBLEM -> C.Rose to "A backup didn't work"
                    BackupHealth.NONE -> C.Amber to "No checked backup yet"
                    BackupHealth.RESTORE_PENDING -> C.Rose to "A restore needs finishing"
                }
                Box(Modifier.size(52.dp).background(tint.copy(alpha = 0.14f), CircleShape).border(1.dp, tint.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
                    Text("🛡️", fontSize = 24.sp)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = C.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    when (health) {
                        BackupHealth.PHONE_ONLY -> Text("If the phone is lost or reset, this copy goes with it. Choose a backup folder below (for example in Google Drive).", color = C.Muted, fontSize = 12.sp)
                        BackupHealth.NONE -> Text("Tap Create backup now to make one.", color = C.Muted, fontSize = 12.sp)
                        else -> {}
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Where("On this phone", sum.phone, s.lastBackupAt, s.backupError)
            Where("In your backup folder", sum.folder, s.lastFolderBackupAt, s.folderError)
            // P4-12b (D159): the private box's own line (only when a box is on; it never changes the game backup's health).
            if (com.hobbies.tracker.privatebox.PrivateBox.isOn(ctx)) {
                var boxLine by remember { mutableStateOf<Pair<String, Color>?>(null) }
                LaunchedEffect(reload, s.lastBackupAt) {
                    boxLine = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        com.hobbies.tracker.privatebox.PrivateBox.guarded(ctx, null) {
                            val st = com.hobbies.tracker.privatebox.PrivateBox.engine(ctx).status()
                            when {
                                st.copyError != null -> ("Private box copy failed: " + com.hobbies.tracker.privatebox.BoxMessages.text(st.copyError)) to C.Amber
                                st.pointer != null -> "Private box: an encrypted copy was checked with the last backup" to Ok
                                else -> "Private box: no checked copy yet" to C.Amber
                            }
                        }
                    }
                }
                boxLine?.let { (t, tint) -> Text(t, color = tint, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }
            }

            Spacer(Modifier.height(12.dp))
            // Ticks only when the newest copy on the phone was written and checked recently.
            val checked = sum.phone == com.hobbies.tracker.backup.CopyState.VERIFIED
            Included("Library and activity history", "Titles, queues, progress, ratings and notes", checked)
            Included("Hero and equipment", "Level, gold, health, gear, houses and quests", checked)
            Included("Sticker collection", "Every sticker, duplicates and rewards already claimed", checked)
            Included("Achievements and settings", "Titles, milestones and your choices (no passwords or keys)", checked)
            // P4-07: the hero's reward records (read-only).
            val heroState by ctx.rpgStore.state.collectAsState()
            Ledger.summary(heroState)?.let { Text(it, color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)) }

            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    scope.launch {
                        busy = "Making and checking a backup…"
                        Backups.backupNow(ctx)
                            .onSuccess { state.toast("Backup made and checked ✓") }
                            .onFailure { problem = "The backup didn't work: ${Backups.friendly(it)}. Your last good backup is still there." }
                        busy = null; reload++
                    }
                },
                enabled = busy == null,
                colors = ButtonDefaults.buttonColors(containerColor = C.Violet),
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) { Text(if (busy != null) busy!! else "Create backup now", color = C.Bg, fontWeight = FontWeight.Bold) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { saveCopy.launch(Backups.datedName()) }, enabled = busy == null) { Text("Save a copy to a file…") }
                TextButton(onClick = { openFile.launch(arrayOf("application/json", "*/*")) }, enabled = busy == null) { Text("Restore from a file…") }
            }


            // History.
            Spacer(Modifier.height(8.dp))
            Text("Backup history", color = C.Text, fontWeight = FontWeight.Bold)
            Text("Copies kept on this phone. Restoring replaces everything with that copy, after making a safety copy first.", color = C.Faint, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            if (points.isEmpty()) Text("No copies on this phone yet.", color = C.Muted, fontSize = 13.sp)
            (if (showAll) points else points.take(4)).forEach { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.kind.label, color = C.Text, fontSize = 14.sp)
                        val pv = p.preview
                        if (pv != null) {
                            Text("${whenText(p.at)} · ${pv.items} titles · ${pv.logs} sessions", color = C.Muted, fontSize = 12.sp)
                            Text("✓ Checked", color = Ok, fontSize = 11.sp)
                        } else {
                            Text("${whenText(p.at)} · can't be used: ${p.problem}", color = C.Rose, fontSize = 12.sp)
                        }
                    }
                    if (p.preview != null) TextButton(onClick = { check(p.kind.label + ", " + whenText(p.at)) { Backups.inspectFile(p.file) } }, enabled = busy == null) { Text("Restore") }
                }
            }
            if (points.size > 4) TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show fewer" else "Show all ${points.size}") }

            // Automatic backups.
            Spacer(Modifier.height(10.dp))
            Surface(shape = RoundedCornerShape(16.dp), color = C.Surface2, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Automatic backups", color = C.Text, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    if (BuildConfig.IS_TEST) {
                        Text("Off in Hobbies Test. Test backups use their own file names (hobbies-TEST-backup…), so they can never replace your real backups.", color = C.Muted, fontSize = 12.sp)
                    } else {
                        Text("Every day Hobbies makes a checked copy on this phone and keeps the last 7. Android's own backup can also copy them to your Google account.", color = C.Muted, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    val folder = s.backupFolderUri
                    Row2(
                        "Backup folder",
                        if (folder == null) "Optional: pick a folder (for example in Google Drive). Each backup becomes a new dated file there, and the newest $KEEP are kept."
                        else "On · " + (if (s.lastFolderBackupAt > 0) "last copy ${whenText(s.lastFolderBackupAt)}" else "no copy there yet"),
                    ) {
                        if (folder == null) TextButton(onClick = { pickFolder.launch(null) }) { Text("Choose") }
                        else TextButton(onClick = { scope.launch { repo.prefs.setBackupFolder(null) } }) { Text("Turn off") }
                    }
                    if (folder != null) TextButton(onClick = { pickFolder.launch(null) }) { Text("Choose another folder") }
                    if (s.backupUri != null && !BuildConfig.IS_TEST) {
                        Spacer(Modifier.height(8.dp))
                        Text("Your old backup file", color = C.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(
                            "Hobbies no longer writes to it (an unchecked copy could replace a good one) and never deletes it by itself. " +
                                "It stays as an older recovery point.",
                            color = C.Muted, fontSize = 12.sp,
                        )
                        Row {
                            TextButton(onClick = { check("Your old backup file") { Backups.inspectUri(ctx, android.net.Uri.parse(s.backupUri)) } }, enabled = busy == null) { Text("Restore it…") }
                            TextButton(onClick = { forgetOld = true }, enabled = busy == null) { Text("Delete it…", color = C.Rose) }
                        }
                    }
                }
            }
        }
    }

    val unsent by ctx.repo.outboxCount.collectAsState(initial = 0)
    pending?.let { p ->
        val pv = p.ok.preview
        // P4-12a review round 1: where the backup's picture files are (on this phone, in the backup folder, or missing).
        var pictureWhere by remember(p) { mutableStateOf<String?>(null) }
        LaunchedEffect(p) { pictureWhere = Backups.pictureAvailability(ctx, p.ok.data) }
        // P4-12b (D159): the backup's private box part. Default: game only; the combined choice is explicit.
        val boxOffer = remember(p) { com.hobbies.tracker.backup.BoxRestore.offer(ctx, p.ok.data) }
        var alsoBox by remember(p) { mutableStateOf(false) }
        var boxCode by remember(p) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("Restore this backup?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("Everything in the app now will be replaced by this backup. A safety copy of your current save is made first, so you can go back.", color = C.Muted, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    Fact("From", p.source)
                    Fact("Made", pv.createdAt?.let { whenText(it) } ?: "unknown (older backup)")
                    Fact("Made by", when (pv.environment) {
                        BackupFormat.ENV_PRODUCTION -> "Hobbies" + (pv.appVersion?.let { " $it" } ?: "")
                        BackupFormat.ENV_TEST -> "Hobbies Test" + (pv.appVersion?.let { " $it" } ?: "")
                        else -> "an older Hobbies version"
                    })
                    Fact("Titles", "${pv.items}")
                    Fact("Sessions", "${pv.logs}")
                    Fact("Hero", if (pv.hasHero) listOfNotNull(pv.heroName, pv.gold?.let { "$it gold" }, pv.stickers?.let { "$it stickers" }).joinToString(" · ") else if (pv.heroIncluded) "no hero chosen yet in this backup: restoring it replaces your current hero too" else "not in this backup: your current hero stays")
                    Fact("Settings", if (pv.hasSettings) "included" else "not in this backup: your current settings stay")
                    // P4-12a (D153): pictures. Only shown when the backup has some, or when this phone has a picture library.
                    if ((pv.pictures ?: 0) > 0 || com.hobbies.tracker.pictures.Libraries.exists(ctx)) Fact("Pictures", when (val n = pv.pictures) {
                        null -> "not in this older backup: your current pictures stay"
                        0 -> "none: restoring leaves no pictures in your save (their files stay on this phone)"
                        else -> "$n (${pv.pictureFiles ?: 0} files, checked before anything changes)"
                    })
                    pictureWhere?.let { Fact("Picture files", it) }
                    boxOffer?.let { o ->
                        Fact("Private box", o.line)
                        if (o.canCombine) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.Checkbox(checked = alsoBox, onCheckedChange = { alsoBox = it })
                                Text("Also restore the private box", color = C.Text, fontSize = 13.sp)
                            }
                            if (alsoBox) com.hobbies.tracker.ui.components.Field(boxCode, { boxCode = it }, "Recovery code (only if this phone lacks the key)", secret = true)
                        }
                    }
                    if (p.ok.warnings.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        p.ok.warnings.forEach { Text("⚠ $it", color = C.Amber, fontSize = 12.sp) }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (unsent > 0) {
                        // Closeout §3 / D45: changes not yet sent are never dropped without saying so.
                        Text("⚠ $unsent change${if (unsent == 1) "" else "s"} on this phone ${if (unsent == 1) "hasn't" else "haven't"} reached your online profile yet. They stay in the safety copy of your current save, and are not sent into the restored save. If the restore doesn't finish, they are put back and sent as usual.", color = C.Amber, fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                    }
                    Text("After the restore, syncing with your online profile pauses and the online profile is not changed, until you choose in Settings → Online profile (use the online profile here, or replace it with this phone's save).", color = C.Faint, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val data = p.ok.data
                    val withBox = alsoBox && boxOffer?.pointer != null
                    val pointer = boxOffer?.pointer
                    val code = boxCode
                    pending = null
                    scope.launch {
                        busy = "Restoring…"
                        // P4-12b: with the private box, its copy is opened and checked BEFORE the game restore commits.
                        val prep = if (withBox) com.hobbies.tracker.backup.BoxRestore.prepare(ctx, pointer!!, code) else null
                        if (prep is com.hobbies.tracker.privatebox.BoxEngine.Prep.Failed) {
                            result = "Nothing was changed. Private box: ${prep.result.message}"
                            busy = null; reload++
                            return@launch
                        }
                        val r = runCatching { Backups.restore(ctx, data) }
                            .getOrElse { com.hobbies.tracker.backup.RestoreResult.NotStarted(Backups.friendly(it)) }
                        val boxLine = when {
                            prep is com.hobbies.tracker.privatebox.BoxEngine.Prep.Ready && r is com.hobbies.tracker.backup.RestoreResult.Restored ->
                                com.hobbies.tracker.backup.BoxRestore.commit(ctx, prep.prepared).let { b ->
                                    if (b.ok) " ${b.message}" else " Only the game was restored. Private box: ${b.message}"
                                }
                            prep != null -> " The private box was not touched."
                            boxOffer != null -> " The private box on this phone was not changed (game only)."
                            else -> ""
                        }
                        // P4-16 review A F7: a restored private box gets its claims and gym alerts right away.
                        if (prep is com.hobbies.tracker.privatebox.BoxEngine.Prep.Ready) runCatching {
                            com.hobbies.tracker.habit.Habits.refresh(ctx); com.hobbies.tracker.fitness.FitnessApp.onDayChange(ctx)
                        }
                        result = Backups.describe(r) + boxLine
                        busy = null; reload++
                    }
                }) { Text("Restore", color = C.Rose) }
            },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } },
            containerColor = C.Surface2,
        )
    }
    if (forgetOld) {
        AlertDialog(
            onDismissRequest = { forgetOld = false },
            title = { Text("Delete your old backup file?") },
            text = { Text("This removes the old single backup file from where it is saved. Your newer backups stay. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    forgetOld = false
                    scope.launch {
                        val r = Backups.deleteOldFile(ctx)
                        if (r.isSuccess) state.toast("Old backup file deleted") else problem = "The old file wasn't deleted: ${Backups.friendly(r.exceptionOrNull())}"
                    }
                }) { Text("Delete", color = C.Rose) }
            },
            dismissButton = { TextButton(onClick = { forgetOld = false }) { Text("Keep it") } },
            containerColor = C.Surface2,
        )
    }
    problem?.let { msg ->
        AlertDialog(
            onDismissRequest = { problem = null },
            title = { Text("Nothing was changed") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { problem = null }) { Text("OK") } },
            containerColor = C.Surface2,
        )
    }
    result?.let { msg ->
        AlertDialog(
            onDismissRequest = { result = null },
            title = { Text("Restore") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { result = null }) { Text("OK") } },
            containerColor = C.Surface2,
        )
    }
}

private const val KEEP = Backups.KEEP_FOLDER

@Composable
private fun Included(title: String, subtitle: String, checked: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = C.Text, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
            Text(subtitle, color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        }
        // A tick only when the newest backup was checked recently; otherwise a quiet dot.
        Text(if (checked) "✓" else "•", color = if (checked) Ok else C.Faint, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Where(label: String, st: com.hobbies.tracker.backup.CopyState, at: Long, error: String) {
    val (text, color) = when (st) {
        com.hobbies.tracker.backup.CopyState.VERIFIED -> "✓ Checked ${whenText(at)}" to Ok
        com.hobbies.tracker.backup.CopyState.OLD -> "Last checked ${whenText(at)}" to C.Amber
        com.hobbies.tracker.backup.CopyState.FAILED -> (error.ifBlank { "The last try didn't work." }) to C.Rose
        com.hobbies.tracker.backup.CopyState.NONE -> "No checked copy yet" to C.Muted
        com.hobbies.tracker.backup.CopyState.NOT_SET_UP -> "Not set up" to C.Muted
    }
    // B11: label above its state, so nothing is squeezed on a narrow screen or with large text.
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = C.Faint, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        Text(text, color = color, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, color = C.Faint, fontSize = 13.sp, modifier = Modifier.widthIn(min = 84.dp).padding(end = 8.dp))
        Text(value, color = C.Text, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Banner(text: String, tint: Color, action: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(14.dp), color = tint.copy(alpha = 0.12f), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(text, color = C.Text, fontSize = 13.sp)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { action() }
        }
    }
}
