package com.hobbies.tracker.system

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.hobbies.tracker.R

/**
 * Pausing the blocker for banking apps. Banks (like Belfius) refuse to run while an app that wasn't
 * installed from the Play Store has accessibility access switched on. Pausing turns that access off.
 *
 * Android only lets the app turn itself back on when it was given one extra permission once from a
 * computer (`adb shell pm grant com.hobbies.tracker android.permission.WRITE_SECURE_SETTINGS`).
 * Without it, turning back on opens Android's Accessibility screen (one switch).
 */
object BlockerSwitch {
    const val ID_PAUSED = 16
    const val ACTION_RESUME = "com.hobbies.tracker.RESUME_BLOCKER"

    /** True when the one-time computer step was done, so pause and resume are both one tap. */
    fun canToggle(c: Context) =
        c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun me(c: Context) = ComponentName(c, ScrollCatcherService::class.java)

    private fun enabledList(c: Context): List<String> =
        (Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .split(':').filter { it.isNotBlank() }

    /** Turns the blocker's accessibility access off. Returns false if it couldn't. */
    fun pause(c: Context): Boolean {
        val ok = if (canToggle(c)) runCatching {
            val mine = me(c)
            val rest = enabledList(c).filter { ComponentName.unflattenFromString(it) != mine }
            Settings.Secure.putString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, rest.joinToString(":"))
            true
        }.getOrDefault(false) else false
        val done = ok || ScrollCatcherService.instance?.let { runCatching { it.disableSelf(); true }.getOrDefault(false) } == true
        if (done) remind(c)
        return done
    }

    /** Turns it back on (one tap with the extra permission, otherwise opens Accessibility settings). */
    fun resume(c: Context) {
        NotificationManagerCompat.from(c).cancel(ID_PAUSED)
        if (canToggle(c)) {
            val ok = runCatching {
                val mine = me(c).flattenToString()
                val list = enabledList(c).filter { ComponentName.unflattenFromString(it) != me(c) } + mine
                Settings.Secure.putString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.joinToString(":"))
                Settings.Secure.putInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            }.isSuccess
            if (ok) return
        }
        openServiceSettings(c)
    }

    /** Opens the blocker's own on/off page in Accessibility (Android 12+), or the Accessibility list. */
    fun openServiceSettings(c: Context) {
        val direct = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            .putExtra(Intent.EXTRA_COMPONENT_NAME, me(c).flattenToString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = android.os.Build.VERSION.SDK_INT >= 31 && runCatching { c.startActivity(direct) }.isSuccess
        if (!ok) runCatching { c.startActivity(ScrollCatcherService.settingsIntent()) }
    }

    /** A notification that stays until the blocker is back on, so it isn't forgotten after banking. */
    private fun remind(c: Context) {
        if (!Notifier.canPost(c)) return
        val tap = if (canToggle(c)) {
            PendingIntent.getBroadcast(
                c, 4100, Intent(c, BlockerResumeReceiver::class.java).setAction(ACTION_RESUME),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            PendingIntent.getActivity(c, 4101, Intent(c, BlockerToggleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val text = if (canToggle(c)) "Done with your bank app? Tap to turn the Shorts blocker back on."
        else "Done with your bank app? Tap, then switch \"Hobbies scroll catcher\" back on."
        val n = NotificationCompat.Builder(c, Notifier.CH_SYNC)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFA78BFA.toInt())
            .setContentTitle("⏸ Shorts blocker paused")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(tap)
            .setOngoing(true)
            .build()
        try { NotificationManagerCompat.from(c).notify(ID_PAUSED, Notifier.lockSafe(c, n)) } catch (_: SecurityException) {}
    }

    /** Clears the reminder once the blocker is on again (called when the service connects). */
    fun clearReminder(c: Context) = NotificationManagerCompat.from(c).cancel(ID_PAUSED)
}

class BlockerResumeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == BlockerSwitch.ACTION_RESUME) BlockerSwitch.resume(context)
    }
}

/**
 * What the Blocker widget opens on tap. An activity (not a background callback), because Android always
 * lets a widget tap open a screen, while a background callback may not be allowed to open Settings.
 */
class BlockerToggleActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val c = applicationContext
        if (ScrollCatcherService.isEnabled(c)) {
            if (BlockerSwitch.pause(c)) android.widget.Toast.makeText(c, "Blocker paused. Your bank app works now.", android.widget.Toast.LENGTH_SHORT).show()
            else runCatching { startActivity(ScrollCatcherService.settingsIntent()) }
        } else if (BlockerSwitch.canToggle(c)) {
            BlockerSwitch.resume(c)
        } else {
            BlockerSwitch.openServiceSettings(this)
            android.widget.Toast.makeText(c, "Switch on \"Hobbies scroll catcher\" to turn the blocker back on", android.widget.Toast.LENGTH_LONG).show()
        }
        // Show the real state on the widget once Android has switched the service.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            com.hobbies.tracker.widget.BlockerStatus.set(c, ScrollCatcherService.isEnabled(c))
        }, 900)
        finish()
    }
}
