package com.hobbies.tracker.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.fitness.FitnessApp
import com.hobbies.tracker.fitness.FitnessRules
import com.hobbies.tracker.fitness.FitnessView
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.privatebox.PrivateBox
import com.hobbies.tracker.privatebox.BoxResult
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.Gap
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * P4-16 (D162, option F): the gym part of the Habits hub and of Settings › Habits. Everything is read from the private box
 * and stays on this phone: never on widgets, notifications, recaps, What now or the share sheet. Calm wording, no red,
 * no list of missed weeks.
 */
private val SOFT = Color(0xFF9BE38B)

/** The gym cards on the Habits hub (only while fitness is on). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FitnessHubCards() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val v by Habits.view.collectAsState()
    val shownGen = v.gen
    // Review A F8: the screen notices the game-day change (04:00) without a new box write.
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); tick++ } }
    val today = remember(tick) { FitnessApp.today() }
    val fv = remember(v, today) { FitnessView.of(v, today) }
    if (!fv.settings.on) return
    var msg by remember { mutableStateOf<String?>(null) }
    var forgot by remember { mutableStateOf(false) }
    var countAnyway by remember { mutableStateOf(false) }
    val monday = FitnessRules.monday(today)
    val week = fv.result.week(monday)
    // Each action's lambda captures shownGen (the generation this screen showed when the owner decided it, P4-15 F01).
    fun act(block: suspend () -> BoxResult, after: (BoxResult) -> Unit = {}) {
        scope.launch { val r = withContext(Dispatchers.IO) { block() }; msg = if (r.ok) null else r.message; after(r) }
    }
    HCard {
        CardTitle("Gym", "This week ${week?.visits ?: 0} of ${FitnessRules.TARGET}" + if ((week?.visits ?: 0) >= 3) " · 3rd visit bonus ✓" else "")
        val todayMethod = fv.visits[today]
        if (todayMethod != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (todayMethod == "auto") "Visit counted automatically" else "Visit counted today", color = C.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                TextAction("Undo", { act({ FitnessApp.unvisit(ctx, today, shownGen) }) })
            }
        } else {
            PrimaryButton("I'm at the gym", { act({ FitnessApp.checkIn(ctx, shownGen) }) { r -> countAnyway = r.code == "FIT-E04" } })
            if (countAnyway) {
                Note("Couldn't confirm the place.", color = C.Amber)
                SecondaryButton("Count it anyway", { act({ FitnessApp.visit(ctx, today, "tap", shownGen) }) { countAnyway = false } })
            }
        }
        if (fv.settings.auto && !FitnessApp.autoActive(ctx, fv.settings)) Note("Automatic check is off: tap when you're at the gym.")
        TextAction(if (forgot) "Hide earlier days" else "Forgot to tap?", { forgot = !forgot })
        if (forgot) (1..FitnessRules.EDIT_DAYS).map { today.minusDays(it) }.filter { fv.firstOn != null && !it.isBefore(fv.firstOn) }.forEach { d ->
            val has = fv.visits[d] != null
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(d.format(DateTimeFormatter.ofPattern("EEEE d MMMM")) + if (has) " · counted" else "", color = C.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextAction(if (has) "Undo" else "I went", { act({ if (has) FitnessApp.unvisit(ctx, d, shownGen) else FitnessApp.visit(ctx, d, "tap", shownGen) }) })
            }
        }
        msg?.let { Note(it, color = C.Amber) }
    }
    HCard {
        CardTitle("Streak and training bonus", null)
        Text("Fitness streak: ${fv.result.streak} week" + (if (fv.result.streak == 1) "" else "s"), color = C.Text, fontSize = 14.sp)
        Text(if (week?.train == true) "Training bonus on this week (+${FitnessRules.TRAIN_PERCENT} % per visit)"
             else "New week, new start: ${FitnessRules.TARGET} visits turn the training bonus back on", color = C.Muted, fontSize = 13.sp)
        val rest = monday in fv.rests
        val used = FitnessRules.restUsed(fv.result, monday.year)
        SwitchRow("Rest week", "Ill, on holiday or the gym is closed: the streak pauses. Used $used of ${FitnessRules.REST_CAP} this year.", rest) { on ->
            act({ FitnessApp.rest(ctx, monday, on, shownGen) })
        }
        val last = monday.minusDays(7)
        if (FitnessRules.canEditRest(last, today, fv.firstOn) && fv.result.week(last)?.state != FitnessRules.State.MET) {
            SwitchRow("Last week was a rest week", null, last in fv.rests) { on -> act({ FitnessApp.rest(ctx, last, on, shownGen) }) }
        }
    }
    HCard {
        CardTitle("Strength", "Counted, never reset.")
        val next = FitnessRules.STAGES.getOrNull(fv.stage)
        Text(if (fv.stage == 0) "Strength stage 0" else "Strength stage ${fv.stage}: the new hero look comes with the hero update", color = C.Text, fontSize = 14.sp)
        next?.let { Text("Weeks on target: ${fv.result.finalMet} of $it for the next stage", color = C.Muted, fontSize = 13.sp) }
        val unlocked = v.unlocked(com.hobbies.tracker.fitness.FitnessIds.HABIT)
        Gap(Space.xs)
        FitnessRules.MILESTONES.forEach { m ->
            val got = "${com.hobbies.tracker.fitness.FitnessIds.VERSION}:${m.id}" in unlocked
            Text((if (got) "✓ " else "· ") + m.label, color = if (got) C.Text else C.Faint, fontSize = 13.sp)
        }
        val levels = v.levelCards(com.hobbies.tracker.fitness.FitnessIds.HABIT)
        if (levels.isNotEmpty()) Text("Private level-ups: " + levels.takeLast(5).joinToString(" · ") { "Level $it" }, color = C.Muted, fontSize = 13.sp)
        // A calm month view: a soft dot on visit days only.
        val first = today.withDayOfMonth(1)
        FlowRow(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = 7) {
            (0 until today.lengthOfMonth()).forEach { i ->
                val d: LocalDate = first.plusDays(i.toLong())
                Box(Modifier.size(22.dp).clip(CircleShape).background(if (d in fv.visits) SOFT.copy(alpha = 0.45f) else C.Surface2),
                    contentAlignment = Alignment.Center) { Text("${d.dayOfMonth}", color = C.Faint, fontSize = 9.sp) }
            }
        }
    }
}

/** Settings › Habits › Fitness. */
@Composable
fun FitnessSettingsCard(onOpenHabits: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val v by Habits.view.collectAsState()
    val shownGen = v.gen
    val boxOn = Habits.box.collectAsState().value != null
    val fv = remember(v) { FitnessView.of(v, FitnessApp.today()) }
    val s = fv.settings
    var msg by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var lat by remember { mutableStateOf("") }
    var lng by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmAuto by remember { mutableStateOf(false) }
    fun act(block: suspend () -> BoxResult) { scope.launch { val r = withContext(Dispatchers.IO) { block() }; msg = if (r.ok) null else r.message } }
    val finePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.ACCESS_FINE_LOCATION] != true) msg = "Precise location is needed for this. You can still tap \"Count it anyway\"."
        else act { FitnessApp.saveHere(ctx, name, shownGen) }
    }
    val autoPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.ACCESS_FINE_LOCATION] != true) { msg = "Automatic check needs precise location \"all the time\". Tapping still works."; return@rememberLauncherForActivityResult }
        if (!FitnessApp.hasBackground(ctx)) {
            // API 30+: "Allow all the time" is chosen on Android's own settings page.
            msg = "Choose \"Allow all the time\" under Location, then switch the automatic check on again."
            runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return@rememberLauncherForActivityResult
        }
        act { FitnessApp.setAuto(ctx, true, shownGen) }
    }
    HCard {
        CardTitle("Fitness", "Count gym visits. Private XP: ${FitnessRules.VISIT_XP} a visit, +${FitnessRules.BONUS3_XP} for a 3rd visit in a week, " +
            "+${FitnessRules.TRAIN_PERCENT} % training bonus while your streak is alive. Shown on your Hero screen only; never gold, armor or skill points.")
        SwitchRow("Track gym visits", if (s.on) "On · goal ${FitnessRules.TARGET} visits a week" else "Off · your gym data is kept while off", s.on) { on ->
            if (boxOn) act { FitnessApp.setOn(ctx, on, shownGen) }
            else if (on) scope.launch {
                val startNew = HabitSetupState.earlier
                if (startNew && !HabitSetupState.newArmed) {
                    HabitSetupState.newArmed = true
                    msg = "A private box copy already exists. Restore it above with your recovery code, or tap the switch again to start a new box anyway."
                    return@launch
                }
                SecureCode.start(PrivateBox.engine(ctx).beginSetup(), rotating = false, startNew = startNew) { c -> FitnessApp.setOn(c, true, -1) }
            }
        }
        if (s.on) {
            Gap()
            Text("Gym spots (kept only in the private box, to about 11 m)", color = C.Text)
            s.spots.forEach { sp ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(sp.name, color = C.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    TextAction("Rename", { renaming = sp.id; newName = sp.name })
                    TextAction("Remove", { act { FitnessApp.removeSpot(ctx, sp.id, shownGen) } }, danger = true)
                }
                if (renaming == sp.id) Row(verticalAlignment = Alignment.CenterVertically) {
                    Field(newName, { newName = it }, "New name", Modifier.weight(1f))
                    TextAction("Save", { renaming = null; act { FitnessApp.renameSpot(ctx, sp.id, newName, shownGen) } })
                }
            }
            if (s.spots.size < com.hobbies.tracker.fitness.FitnessSettings.MAX_SPOTS) {
                Field(name, { name = it }, "Name (e.g. My gym)")
                SecondaryButton("Save this spot (I'm at the gym now)", {
                    finePerm.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    Field(lat, { lat = it }, "Latitude", Modifier.weight(1f), suggestions = false)
                    Field(lng, { lng = it }, "Longitude", Modifier.weight(1f), suggestions = false)
                }
                TextAction("Add typed spot", {
                    val a = lat.replace(',', '.').toDoubleOrNull(); val b = lng.replace(',', '.').toDoubleOrNull()
                    if (a == null || b == null) msg = "Type a latitude and longitude." else act { FitnessApp.addSpot(ctx, name, a, b, shownGen).also { if (it.ok) { lat = ""; lng = "" } } }
                })
            }
            Gap()
            val active = FitnessApp.autoActive(ctx, s)
            SwitchRow("Automatic check", when {
                !s.auto -> "Off · counts a visit after 30 minutes at a gym spot (needs location \"all the time\", small battery cost, no notification)"
                active -> if (com.hobbies.tracker.BuildConfig.IS_TEST) "On · Hobbies Test switches it off by itself after 14 days" else "On"
                else -> "Automatic check is off: tap when you're at the gym"
            }, s.auto) { on ->
                if (!on) act { FitnessApp.setAuto(ctx, false, shownGen) }
                else if (com.hobbies.tracker.BuildConfig.IS_TEST) confirmAuto = true
                else autoPerm.launch(autoPerms())
            }
            SwitchRow("Show on Home", "A small \"Gym 1 of 2 this week\" card", s.showOnHome) { on -> act { FitnessApp.edit(ctx, shownGen) { it.copy(showOnHome = on) } } }
            SecondaryButton("Open gym", onOpenHabits)
        }
        msg?.let { Note(it, color = C.Amber) }
        if (boxOn && v.settings.containsKey(com.hobbies.tracker.fitness.FitnessIds.HABIT)) TextAction("Delete fitness data", { confirmDelete = true }, danger = true)
    }
    if (confirmAuto) AlertDialog(
        onDismissRequest = { confirmAuto = false },
        title = { Text("Automatic check in Hobbies Test") },
        text = { Text("Hobbies Test normally runs nothing in the background. This test switch lets it check your gym spots in the background for 14 days, then it switches itself off and deletes your saved gym spots from Hobbies Test.") },
        confirmButton = { TextButton({ confirmAuto = false; autoPerm.launch(autoPerms()) }) { Text("Switch on") } },
        dismissButton = { TextButton({ confirmAuto = false }) { Text("Cancel") } },
    )
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete fitness data?") },
        text = { Text("Every gym visit, rest week, gym spot and setting is deleted from the private box, and your fitness XP leaves the Hero bar. A safety copy is kept on this phone first. Strength stages and milestones stay unlocked, and a visit already rewarded never pays twice.") },
        confirmButton = { TextButton({ confirmDelete = false; act { FitnessApp.delete(ctx, shownGen) } }) { Text("Delete", color = C.Rose) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Keep") } },
    )
}

private fun autoPerms(): Array<String> = when {
    Build.VERSION.SDK_INT == 29 -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
}

/** The optional Home card: "Gym 1 of 2 this week" (nothing else). */
@Composable
fun FitnessHomeLine(): String? {
    val v by Habits.view.collectAsState()
    val today = FitnessApp.today()
    val fv = remember(v, today) { FitnessView.of(v, today) }
    if (!fv.settings.on || !fv.settings.showOnHome) return null
    return "Gym ${fv.result.week(FitnessRules.monday(today))?.visits ?: 0} of ${FitnessRules.TARGET} this week"
}
