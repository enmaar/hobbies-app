package com.hobbies.tracker.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.hobbies.tracker.backup.Backups
import com.hobbies.tracker.backup.BoxRestore
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.prayer.PrayerHabit
import com.hobbies.tracker.prayer.PrayerTimes
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.BoxMessages
import com.hobbies.tracker.privatebox.BoxResult
import com.hobbies.tracker.privatebox.PrivateBox
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.Gap
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.StepperRow
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.resume

/**
 * P4-15 (D161): Settings › Habits. Switching on prayer the first time switches on the private box (P4-12b) with its
 * recovery code, shown only on the full-screen protected [RecoveryCodeHost]. Every prayer setting is kept only in the box.
 */
object HabitSetupState {
    var message by mutableStateOf<String?>(null)
    var olderOffer by mutableStateOf(false)
    var earlier by mutableStateOf(false)
    /** The owner was told an earlier box exists; the next tap on "Track prayer" starts a new box anyway. */
    var newArmed by mutableStateOf(false)
}

/**
 * P4-15 (P4-12b closeout F05, activation precondition): a recovery code is shown ONLY here. A full-screen layer inside the
 * app's own window (not a dialog, which would be a separate window), with FLAG_SECURE while it is up (no screenshot,
 * screen recording or recents preview), plain text that can't be selected or copied, hidden from accessibility services
 * as text, and the setup confirmed by typing two groups back. Drawn once at the app's root ([MainActivity]).
 */
object SecureCode {
    class Pending(val key: BoxEngine.NewKey, val rotating: Boolean, val startNew: Boolean, val ask: List<Int>, val then: suspend (Context) -> Unit)
    var pending by mutableStateOf<Pending?>(null)
    var error by mutableStateOf<String?>(null)

    fun start(key: BoxEngine.NewKey, rotating: Boolean, startNew: Boolean = false, then: suspend (Context) -> Unit = {}) {
        error = null
        pending = Pending(key, rotating, startNew, (0 until 8).shuffled().take(2).sorted(), then)
    }
}

private fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

@Composable
fun RecoveryCodeHost() {
    val p = SecureCode.pending ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    DisposableEffect(p) {
        val w = ctx.activity()?.window
        w?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    BackHandler { SecureCode.pending = null }
    var a by remember(p) { mutableStateOf("") }
    var b by remember(p) { mutableStateOf("") }
    var busy by remember(p) { mutableStateOf(false) }
    val (ga, gb) = p.ask
    // Opaque and catching every touch: nothing of the app underneath is visible or reachable.
    Box(Modifier.fillMaxSize().background(C.Bg).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(Space.screen),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            CardTitle(if (p.rotating) "Your NEW recovery code" else "Your private box recovery code",
                "Write it on paper or save it in a password manager. It is shown only now; screenshots are blocked.")
            Text(
                p.key.formatted, color = C.Text, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 20.sp,
                modifier = Modifier.clearAndSetSemantics { contentDescription = "Recovery code, shown on the screen only" },
            )
            Note("If you lose this phone AND this code, nobody can open your private data. Your game save is not affected.", color = C.Amber)
            Note("To check you have it, type two groups back.", color = C.Muted)
            Field(a, { a = it }, "Group ${ga + 1}", secret = true)
            Field(b, { b = it }, "Group ${gb + 1}", secret = true)
            SecureCode.error?.let { Note(it, color = C.Amber) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                PrimaryButton("Confirm", {
                    busy = true
                    scope.launch {
                        val typed = mapOf(ga to a, gb to b)
                        val r = withContext(Dispatchers.IO) {
                            PrivateBox.guarded(ctx, BoxResult.fail("BOX-E99")) {
                                if (p.rotating) PrivateBox.engine(ctx).finishRotation(p.key, typed, Backups.chosenFolder(ctx), com.hobbies.tracker.BuildConfig.IS_TEST)
                                else PrivateBox.engine(ctx).finishSetup(p.key, typed, BoxRestore.hasEarlierCopy(ctx), p.startNew)
                            }
                        }
                        if (r.ok) {
                            SecureCode.pending = null
                            withContext(Dispatchers.IO) { p.then(ctx); Habits.refresh(ctx) }
                            HabitSetupState.message = r.message
                        } else SecureCode.error = r.message
                        busy = false
                    }
                }, Modifier.weight(1f), enabled = !busy && a.isNotBlank() && b.isNotBlank())
                SecondaryButton("Cancel", { SecureCode.pending = null }, Modifier.weight(1f))
            }
        }
    }
}

/** "Use my location once": one coarse reading (never in the background, never stored unrounded); null when none came. */
@SuppressLint("MissingPermission")
private suspend fun locationOnce(c: Context): Location? {
    val lm = c.getSystemService(LocationManager::class.java) ?: return null
    // Only approximate (coarse) location is asked for, so only the network provider is used: GPS needs fine location and would
    // throw a SecurityException (review fix F3/B-F5). Any refusal means "no location", never a crash.
    val provider = LocationManager.NETWORK_PROVIDER
    if (!runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)) return null
    return try { withTimeoutOrNull(20_000) {
        suspendCancellableCoroutine { cont ->
            if (Build.VERSION.SDK_INT >= 30) {
                val cancel = android.os.CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                lm.getCurrentLocation(provider, cancel, ContextCompat.getMainExecutor(c)) { if (cont.isActive) cont.resume(it) }
            } else {
                val l = object : LocationListener {
                    override fun onLocationChanged(loc: Location) { lm.removeUpdates(this); if (cont.isActive) cont.resume(loc) }
                    @Deprecated("API 26-28") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
                    override fun onProviderEnabled(p: String) {}
                    override fun onProviderDisabled(p: String) {}
                }
                cont.invokeOnCancellation { lm.removeUpdates(l) }
                @Suppress("DEPRECATION") lm.requestSingleUpdate(provider, l, Looper.getMainLooper())
            }
        }
    } } catch (e: SecurityException) { null } catch (e: IllegalArgumentException) { null }
}

private val METHOD_LABELS = mapOf("MWL" to "Muslim World League", "ISNA" to "ISNA (North America)", "Egypt" to "Egyptian Authority",
    "Makkah" to "Umm al-Qura, Makkah", "Karachi" to "Karachi", "Tehran" to "Tehran (Shia)", "Jafari" to "Jafari (Shia)")

/** Settings › Habits. */
fun LazyListScope.habitSettingsItems(onOpenHabits: () -> Unit) {
    item {
        val ctx = LocalContext.current
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) { Habits.refresh(ctx) }
            HabitSetupState.earlier = !PrivateBox.isOn(ctx) && runCatching { BoxRestore.hasEarlierCopy(ctx) }.getOrDefault(false)
        }
        Note("Private habits are kept only on this phone, in an encrypted private box. They are never synced, never shown online, " +
            "on widgets or in notifications, and never change your hero's saved level, gold or rewards. Your Hero screen shows their XP next to your own.")
    }
    item { PrivateBoxCard() }
    item { PrayerCard(onOpenHabits) }
    item { FitnessSettingsCard(onOpenHabits) }
}

@Composable
private fun PrivateBoxCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Habits.box.collectAsState()
    var code by remember { mutableStateOf("") }
    var confirmRestore by remember { mutableStateOf<Boolean?>(null) } // null = no dialog, false = latest, true = older copy
    fun act(block: suspend () -> BoxResult?) {
        scope.launch {
            val typed = code.isNotBlank()
            val r = withContext(Dispatchers.IO) { PrivateBox.guarded(ctx, BoxResult.fail("BOX-E99")) { block() }.also { afterPrivateBoxChange(ctx) } }
            // An older copy under another key with no code typed: ask for the newest code first instead of offering the older copy.
            HabitSetupState.message = if (r?.code == "BOX-E44" && !typed) "Type your newest recovery code first, then tap Restore again." else r?.message
            HabitSetupState.olderOffer = (r?.code == "BOX-E44" && typed) || r?.code == "BOX-E47"
        }
    }
    HCard {
        CardTitle("Private box", "Encrypted. Copies go to your backup folder with every backup; only your recovery code opens them on a new phone.")
        val s = st
        if (s == null) {
            Note("Off. It switches on the first time you switch on a private habit.")
            if (HabitSetupState.earlier) Note("A private box copy already exists (in a backup or your backup folder). Restore it below with your recovery code.", color = C.Amber)
        } else {
            Note("On" + (if (!s.keyReadable) " · this phone can't open its key: type your code and tap Check my code" else ""), color = C.Text)
            s.notice?.let { n ->
                Note(n, color = C.Amber)
                TextAction("Dismiss this note", { scope.launch { withContext(Dispatchers.IO) { Habits.dismissNotice(ctx) } } })
            }
            if (s.blocked) Note(BoxMessages.text("BOX-E40"), color = C.Amber)
            s.copyError?.let { Note("Last private copy failed: " + BoxMessages.text(it), color = C.Amber) }
        }
        HabitSetupState.message?.let { Note(it, color = C.Muted) }
        Field(code, { code = it }, "Recovery code", secret = true)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            if (s != null) SecondaryButton("Check my code", { act { PrivateBox.engine(ctx).checkCode(code) } }, Modifier.weight(1f))
            SecondaryButton("Restore private box", { confirmRestore = false }, Modifier.weight(1f))
        }
        if (HabitSetupState.olderOffer) SecondaryButton("Restore the older copy", { confirmRestore = true })
        if (s != null) TextAction("Make a new recovery code", {
            scope.launch {
                val id = withContext(Dispatchers.IO) { PrivateBox.guarded(ctx, null) { PrivateBox.engine(ctx).status().boxId } }
                if (id != null) SecureCode.start(PrivateBox.engine(ctx).beginRotation(id), rotating = true)
            }
        })
    }
    confirmRestore?.let { older ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text(if (older) "Restore the older copy?" else "Restore private box?") },
            text = { Text("Your private habits on this phone are replaced by the " + (if (older) "older copy" else "newest copy") +
                ". A safety copy of what is here now is kept on this phone first. Rewards already paid are never paid twice.") },
            confirmButton = { TextButton({
                confirmRestore = null
                act { BoxRestore.restoreLatest(ctx, code, allowOlderKey = older) }
            }) { Text("Restore") } },
            dismissButton = { TextButton({ confirmRestore = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PrayerCard(onOpenHabits: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val v by Habits.view.collectAsState()
    val shownGen = v.gen // closeout F01 (verification N2): the generation of what this screen shows
    val boxOn = Habits.box.collectAsState().value != null
    val s = Habits.prayer(v)
    var draft by remember(s.setup) { mutableStateOf(s.setup) }
    var lat by remember(s.setup) { mutableStateOf(s.setup.lat?.let { "%.2f".format(java.util.Locale.ROOT, it) }.orEmpty()) }
    var lng by remember(s.setup) { mutableStateOf(s.setup.lng?.let { "%.2f".format(java.util.Locale.ROOT, it) }.orEmpty()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var adjust by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    // Closeout F01: the generation is read here, when the owner acts, not later inside the launched work.
    fun save(n: PrayerHabit.Settings) { val g = shownGen; scope.launch { HabitSetupState.message = withContext(Dispatchers.IO) { Habits.savePrayer(ctx, n, g) }.takeIf { !it.ok }?.message } }
    val withPlace = draft.copy(lat = lat.replace(',', '.').toDoubleOrNull()?.let(PrayerHabit::round), lng = lng.replace(',', '.').toDoubleOrNull()?.let(PrayerHabit::round))
    val problem = PrayerHabit.problem(withPlace)
    val locPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) { HabitSetupState.message = "No location permission: type your place instead."; return@rememberLauncherForActivityResult }
        scope.launch {
            val l = locationOnce(ctx)
            if (l == null) HabitSetupState.message = "No location came in. Type your place instead."
            else { lat = "%.2f".format(java.util.Locale.ROOT, PrayerHabit.round(l.latitude)); lng = "%.2f".format(java.util.Locale.ROOT, PrayerHabit.round(l.longitude)) }
        }
    }
    HCard {
        CardTitle("Prayer", "Mark each salat you pray. Private XP: ${PrayerHabit.XP} per salat, shown on your Hero screen only.")
        SwitchRow("Track prayer", if (s.on) "On" else "Off · your prayer data is kept while off", s.on) { on ->
            if (!on) { save(s.copy(on = false)); return@SwitchRow }
            if (problem != null) { HabitSetupState.message = problem; return@SwitchRow }
            val next = s.copy(on = true).withSetup(withPlace, today)
            if (boxOn) save(next)
            else scope.launch {
                val startNew = HabitSetupState.earlier
                // An earlier box exists: restore it first (above); a second tap on the switch starts a new box anyway.
                if (startNew && !HabitSetupState.newArmed) {
                    HabitSetupState.newArmed = true
                    HabitSetupState.message = "A private box copy already exists. Restore it above with your recovery code, or tap the switch again to start a new box anyway."
                    return@launch
                }
                SecureCode.start(PrivateBox.engine(ctx).beginSetup(), rotating = false, startNew = startNew) { c -> Habits.savePrayer(c, next, -1) } // the box was just switched on by this same action
            }
        }
        // P4-16 (owner phone test of P4-15a): why the switch can't go on yet, right under it.
        if (!s.on && problem != null) Note(problem + if (problem == "Set your place first.") " Use \"Use my location once\" or type it below." else "", color = C.Amber)
        Text("Prayers to track", color = C.Text)
        PrayerHabit.PRAYERS.forEach { p ->
            val tracked = p in draft.tracked
            SwitchRow(PrayerHabit.LABELS.getValue(p), null, tracked) { on -> draft = draft.copy(groups = groupsFor(if (on) draft.tracked + p else draft.tracked - p, draft)) }
        }
        val dhuhrAsr = draft.groups.any { it.containsAll(listOf("dhuhr", "asr")) }
        val maghribIsha = draft.groups.any { it.containsAll(listOf("maghrib", "isha")) }
        SwitchRow("Dhuhr and Asr together", "Both open at Dhuhr", dhuhrAsr) { on -> draft = draft.copy(groups = groupsFor(draft.tracked, draft, da = on, mi = maghribIsha)) }
        SwitchRow("Maghrib and Isha together", "Both open at Maghrib", maghribIsha) { on -> draft = draft.copy(groups = groupsFor(draft.tracked, draft, da = dhuhrAsr, mi = on)) }
        val methods = PrayerTimes.methods.map { it.id }
        ChoiceRow("Calculation method", null, methods.map { METHOD_LABELS[it] ?: it }, methods.indexOf(draft.method).coerceAtLeast(0)) { draft = draft.copy(method = methods[it]) }
        ChoiceRow("Asr", null, listOf("Standard", "Hanafi"), draft.asrFactor - 1) { draft = draft.copy(asrFactor = it + 1) }
        val hl = listOf("ANGLE", "MIDDLE", "SEVENTH")
        ChoiceRow("Far north or south", "Used only where the sun stays near the horizon", listOf("Angle based", "Middle of the night", "One seventh"), hl.indexOf(draft.highLat).coerceAtLeast(0)) { draft = draft.copy(highLat = hl[it]) }
        Text("Your place (rounded to about 5 km, kept only in the private box)", color = C.Text)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Field(lat, { lat = it }, "Latitude", Modifier.weight(1f), suggestions = false)
            Field(lng, { lng = it }, "Longitude", Modifier.weight(1f), suggestions = false)
        }
        // The permission is asked only on this tap (granted already = no prompt, straight to the one reading).
        SecondaryButton("Use my location once", { locPerm.launch(Manifest.permission.ACCESS_COARSE_LOCATION) })
        Note("Times are calculated, not an authority: check them against your local timetable and adjust them below if needed.")
        TextAction(if (adjust) "Hide time adjustments" else "Adjust times (± minutes)", { adjust = !adjust })
        if (adjust) (listOf("fajr", "sunrise", "dhuhr", "asr", "maghrib", "isha", "midnight")).forEach { k ->
            val m = draft.offsets[k] ?: 0
            StepperRow(PrayerHabit.LABELS[k] ?: k.replaceFirstChar { it.uppercase() }, null, m, "minutes for $k",
                onMinus = { draft = draft.copy(offsets = (draft.offsets + (k to (m - 1).coerceAtLeast(-30))).filterValues { it != 0 }) },
                onPlus = { draft = draft.copy(offsets = (draft.offsets + (k to (m + 1).coerceAtMost(30))).filterValues { it != 0 }) })
        }
        if (s.on) problem?.let { Note(it, color = C.Amber) }
        if (s.on) PrimaryButton("Save prayer settings", { if (problem == null) save(s.withSetup(withPlace, today)) }, enabled = problem == null && withPlace != s.setup)
        if (s.on) {
            Gap()
            SwitchRow("Show on Home", "A small \"Habits\" card with the next open salat", s.showOnHome) { save(s.copy(showOnHome = it)) }
            Gap()
            PrayerRemindersSection(s) { save(it) }
            Gap()
            SecondaryButton("Open prayer", onOpenHabits)
        }
        if (boxOn && v.settings.containsKey(PrayerHabit.ID)) TextAction("Delete prayer data", { confirmDelete = true }, danger = true)
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete prayer data?") },
        text = { Text("Every prayer mark and setting is deleted from the private box, and your prayer XP on the Hero screen goes away. A safety copy is kept on this phone first. The private note that each salat was already rewarded stays, so marking the same salat again never pays twice. Milestones you reached stay unlocked.") },
        confirmButton = { TextButton({
            confirmDelete = false
            val g = shownGen
            scope.launch { HabitSetupState.message = withContext(Dispatchers.IO) { Habits.deletePrayer(ctx, g) }.let { if (it.ok) "Prayer data deleted." else it.message } }
        }) { Text("Delete", color = C.Rose) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Keep") } },
    )
}

/** The groups for [tracked] with the two common pairings ([da] Dhuhr+Asr, [mi] Maghrib+Isha); the rest each alone. */
private fun groupsFor(tracked: List<String>, s: PrayerHabit.Setup,
                      da: Boolean = s.groups.any { it.containsAll(listOf("dhuhr", "asr")) },
                      mi: Boolean = s.groups.any { it.containsAll(listOf("maghrib", "isha")) }): List<List<String>> {
    val t = PrayerHabit.PRAYERS.filter { it in tracked }
    val out = mutableListOf<List<String>>()
    val done = mutableSetOf<String>()
    for (p in t) {
        if (p in done) continue
        val pair = when {
            da && p == "dhuhr" && "asr" in t -> listOf("dhuhr", "asr")
            mi && p == "maghrib" && "isha" in t -> listOf("maghrib", "isha")
            else -> listOf(p)
        }
        out += pair; done += pair
    }
    return out
}

/**
 * After any private box action or restore (P4-16 review A F7): the screens read the box again and the gym claims and
 * alerts follow it. Lives here so the game's backup screen never names the private habit packages (boundary script).
 */
internal suspend fun afterPrivateBoxChange(ctx: android.content.Context) {
    // A failure here is ignored (the next app start or day change repeats it), but a cancellation is passed on
    // (DEFERRED P4-16 round 2 A N2).
    try { Habits.refresh(ctx); com.hobbies.tracker.fitness.FitnessApp.onDayChange(ctx) }
    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {}
    // P4-15b (D166): a restored or deleted box moves the prayer reminder alarm with it.
    try { com.hobbies.tracker.prayer.PrayerReminderAlarms.rearm(ctx) }
    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {}
}

