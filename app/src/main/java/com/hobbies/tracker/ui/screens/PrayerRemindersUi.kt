package com.hobbies.tracker.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.prayer.PrayerHabit
import com.hobbies.tracker.prayer.PrayerReminderAlarms
import com.hobbies.tracker.prayer.PrayerReminders
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.theme.C

/**
 * P4-15b (D166): the reminder switches under the prayer settings. Off by default; one switch per tracked prayer or combined
 * group, and one "when" choice. Hobbies Test (C09): the first switch-on asks first and opens a 14-day window; the switches
 * are the kill switch.
 */
@Composable
internal fun PrayerRemindersSection(s: PrayerHabit.Settings, save: (PrayerHabit.Settings) -> Unit) {
    val ctx = LocalContext.current
    val now = System.currentTimeMillis()
    var pendingOn by remember { mutableStateOf<List<String>?>(null) }
    var confirmTest by remember { mutableStateOf<List<String>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    fun turnOn(g: List<String>) = save(PrayerReminders.toggle(s, g, true, System.currentTimeMillis(), BuildConfig.IS_TEST))
    fun afterPermission(g: List<String>) {
        val testOpen = s.reminders.testUntil?.let { System.currentTimeMillis() < it } == true
        if (BuildConfig.IS_TEST && !testOpen) confirmTest = g else turnOn(g)
    }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val g = pendingOn ?: return@rememberLauncherForActivityResult
        pendingOn = null
        if (!ok) note = "Notifications are off for this app, so reminders can't show. You can allow them in Android settings."
        afterPermission(g)
    }
    fun canPost() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    Text("Reminders", color = C.Text)
    Note("Off unless you switch one on. A quiet note when that time begins (\"A gentle reminder\", it never says what for), none if you already marked it, and it goes away when the time ends. Silent at night and while driving.")
    s.setup.groups.forEach { g ->
        SwitchRow(PrayerReminders.label(g), null, PrayerReminders.isOn(s, g, now, BuildConfig.IS_TEST)) { on ->
            note = null
            when {
                !on -> save(PrayerReminders.toggle(s, g, false, System.currentTimeMillis(), BuildConfig.IS_TEST))
                !canPost() -> { pendingOn = g; perm.launch(Manifest.permission.POST_NOTIFICATIONS) }
                else -> afterPermission(g)
            }
        }
    }
    val delays = PrayerReminders.DELAYS
    ChoiceRow("When", null, delays.map { if (it == 0) "At the start" else "$it min later" }, delays.indexOf(s.reminders.delayMin).coerceAtLeast(0)) {
        save(s.copy(reminders = s.reminders.copy(delayMin = delays[it])))
    }
    if (s.setup.groups.any { PrayerReminders.isOn(s, it, now, BuildConfig.IS_TEST) } && !PrayerReminderAlarms.exactAllowed(ctx))
        Note("Android doesn't allow on-the-minute alarms for this app right now, so a reminder can come up to about 10 minutes late (more when the phone is in deep sleep).", color = C.Amber)
    if (BuildConfig.IS_TEST) {
        val until = s.reminders.testUntil
        Note(if (until != null && now < until) "Hobbies Test: reminders run in the background until ${java.text.DateFormat.getDateInstance().format(java.util.Date(until))}, then switch themselves off."
             else "Hobbies Test: reminders run in the background only after you switch one on (for 14 days).")
        SecondaryButton("Send a test reminder in 1 minute", {
            if (!canPost()) note = "Allow notifications for Hobbies Test first (switch a reminder on)."
            else { PrayerReminderAlarms.testIn(ctx); note = "A test reminder comes in about a minute." }
        })
    }
    note?.let { Note(it, color = C.Amber) }
    confirmTest?.let { g ->
        AlertDialog(
            onDismissRequest = { confirmTest = null },
            title = { Text("Test reminders for 14 days?") },
            text = { Text("Hobbies Test normally runs nothing in the background. Reminders will run for 14 days and then switch themselves off. Switch them off here at any time.") },
            confirmButton = { TextButton({ confirmTest = null; turnOn(g) }) { Text("Start test") } },
            dismissButton = { TextButton({ confirmTest = null }) { Text("Cancel") } },
        )
    }
}
