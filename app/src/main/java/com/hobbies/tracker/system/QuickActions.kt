package com.hobbies.tracker.system

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.hobbies.tracker.MainActivity
import com.hobbies.tracker.R
import com.hobbies.tracker.appScope
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Long-press the app icon: Quick add (B19), What now?, +1 manga, a bedtime episode, a Deck session. */
object Shortcuts {
    const val QUICK_ADD_ID = "quick_add"

    /** B19: the "+" shortcut: opens Quick Add (type a title or paste a link). Also offered as a home-screen icon. */
    fun quickAdd(c: Context): ShortcutInfoCompat =
        ShortcutInfoCompat.Builder(c, QUICK_ADD_ID).setShortLabel("Quick add").setLongLabel("Quick add a title")
            .setIcon(IconCompat.createWithResource(c, R.drawable.ic_plus))
            .setIntent(Intent(c, MainActivity::class.java).setAction(MainActivity.ACTION_QUICK_ADD)).build()

    /** B19: asks the launcher to put the "+" on the home screen (the launcher shows its own confirmation). */
    fun pinQuickAdd(c: Context): Boolean =
        runCatching { ShortcutManagerCompat.isRequestPinShortcutSupported(c) && ShortcutManagerCompat.requestPinShortcut(c, quickAdd(c), null) }.getOrDefault(false)

    fun publish(c: Context) {
        val token = QuickActionActivity.token(c)
        fun quick(action: String, moment: Moment?) = Intent(c, QuickActionActivity::class.java)
            .setAction(action).putExtra(QuickActionActivity.EXTRA_TOKEN, token)
            .apply { moment?.let { putExtra(QuickActionActivity.EXTRA_MOMENT, it.name) } }
        val list = listOf(
            quickAdd(c),
            ShortcutInfoCompat.Builder(c, "whatnow").setShortLabel("What now?").setLongLabel("What should I do now?")
                .setIcon(IconCompat.createWithResource(c, R.drawable.ic_notification))
                .setIntent(Intent(c, MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW)).build(),
            ShortcutInfoCompat.Builder(c, "plus_manga").setShortLabel("+1 manga").setLongLabel("+1 manga chapter")
                .setIcon(IconCompat.createWithResource(c, R.drawable.ic_plus))
                .setIntent(quick(QuickActionActivity.ACTION_PLUS, Moment.QUICK)).build(),
            ShortcutInfoCompat.Builder(c, "plus_bedtime").setShortLabel("Bedtime episode").setLongLabel("+1 bedtime episode")
                .setIcon(IconCompat.createWithResource(c, R.drawable.ic_plus))
                .setIntent(quick(QuickActionActivity.ACTION_PLUS, Moment.BEDTIME)).build(),
            ShortcutInfoCompat.Builder(c, "deck_timer").setShortLabel("Deck session").setLongLabel("Start a Steam Deck session")
                .setIcon(IconCompat.createWithResource(c, R.drawable.ic_notification))
                .setIntent(quick(QuickActionActivity.ACTION_TIMER, Moment.DECK)).build(),
        )
        // B19: never more than the launcher allows (too many would make Android refuse the whole list); Quick add is first.
        val max = runCatching { ShortcutManagerCompat.getMaxShortcutCountPerActivity(c) }.getOrDefault(4).coerceAtLeast(1)
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(c, list.take(max)) }
        // P7-09a review: pinned copies (also ones past the launcher's limit) get the current token too.
        runCatching { ShortcutManagerCompat.updateShortcuts(c, list) }
    }
}

/**
 * Invisible screen that runs a shortcut and closes right away.
 * P7-09 S-2: it has to stay reachable for the launcher, so it only acts on an intent that carries this install's own
 * random shortcut token (baked into the shortcuts by [Shortcuts.publish]); any other caller gets nothing, not even a Toast.
 */
class QuickActionActivity : Activity() {
    companion object {
        const val ACTION_PLUS = "com.hobbies.tracker.QUICK_PLUS"
        const val ACTION_TIMER = "com.hobbies.tracker.QUICK_TIMER"
        const val EXTRA_MOMENT = "moment"
        const val EXTRA_TOKEN = "t"
        private const val TOKEN_FILE = "quick_action_token"
        @Volatile private var cached: String? = null

        /**
         * This install's shortcut token: 32 random hex characters in a no-backup file (never in a backup, the cloud or a
         * log). A new install or a restore draws a new one; [Shortcuts.publish] at app start bakes it into the shortcuts again.
         */
        @Synchronized fun token(c: Context): String {
            cached?.let { return it }
            val f = java.io.File(c.noBackupFilesDir, TOKEN_FILE)
            val old = runCatching { f.readText().trim() }.getOrNull()?.takeIf { valid(it) }
            val t = old ?: newToken().also { runCatching { f.writeText(it) } }
            cached = t
            return t
        }

        internal fun newToken(): String {
            val b = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
            return b.joinToString("") { "%02x".format(it) }
        }

        internal fun valid(t: String) = t.length == 32 && t.all { it in '0'..'9' || it in 'a'..'f' }

        /** Constant-time compare, so the check gives nothing away by its timing. */
        internal fun matches(expected: String, given: String?): Boolean =
            given != null && java.security.MessageDigest.isEqual(expected.toByteArray(), given.toByteArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val given = runCatching { intent.getStringExtra(EXTRA_TOKEN) }.getOrNull()
        if (!matches(token(applicationContext), given)) {
            // No +1, no timer, no Toast. An old shortcut of the owner's (made before a reinstall) just opens the app,
            // which any app can do anyway, so this gives nothing away.
            runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            finish(); return
        }
        val moment = intent.getStringExtra(EXTRA_MOMENT)?.let { runCatching { Moment.valueOf(it) }.getOrNull() }
        val action = intent.action
        val ctx = applicationContext
        ctx.appScope.launch {
            // P4-03 closeout F04: an old shortcut for a switched-off moment says so and never touches a title.
            val off = ctx.repo.offMoments()
            val item = moment?.takeIf { it !in off }?.let { m -> com.hobbies.tracker.data.MomentSwitch.eligibleActive(ctx.repo.activeNow(), off).firstOrNull { it.moment == m } }
            val msg = when {
                moment != null && moment in off -> com.hobbies.tracker.data.MomentSwitch.offText(moment)
                item == null -> "Nothing picked for ${moment?.label ?: "that moment"} yet"
                action == ACTION_TIMER -> when (Timer.begin(ctx, item.id)) { // D924, D966
                    Timer.Start.STARTED -> "⏱️ ${item.title}: session started"
                    Timer.Start.CHECK_FIRST -> { Timer.askInNotification(ctx); "Another timer ran for hours: check it first (tap its notification)" }
                    Timer.Start.REFUSED -> "Not saved yet, try again"
                }
                else -> ctx.repo.plusOne(item.id)?.let { "${moment.emoji} ${it.item.title} · ${Progress.short(it.item)}" } ?: "Couldn't add"
            }
            withContext(Dispatchers.Main) { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() }
        }
        finish()
    }
}

/** Quick Settings tile: shows the pick for right now; tap for +1. */
class HobbyTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        // P7-09f review F2: Android shows the tile's last line at once; on the locked phone it is made neutral before the
        // (slower) read below, so a title from an earlier, unlocked look never shows on the lock screen.
        if (isLocked) neutralLine()
        refresh()
    }

    override fun onStopListening() {
        // Review F2: the line Android keeps while the panel is closed never holds a title.
        neutralLine()
        super.onStopListening()
    }

    private fun neutralLine() {
        val t = qsTile ?: return
        if (android.os.Build.VERSION.SDK_INT >= 29 && t.subtitle != null && t.subtitle != "Nothing picked") {
            t.subtitle = LockScreen.tileSubtitle(locked = true, title = "", progress = ""); t.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val ctx = applicationContext
        ctx.appScope.launch {
            val item = current(ctx) ?: return@launch
            ctx.repo.plusOne(item.id)
            withContext(Dispatchers.Main) { refresh() }
        }
    }

    private suspend fun current(ctx: Context) = run {
        val active = ctx.repo.activeNow()
        val snap = ctx.repo.snapshotNow()
        // B22 (D76): the same pick as the Continue bar.
        // P4-03 (D103, DEF-27): no fallback outside the eligible moments (nothing eligible = "Nothing picked").
        val pick = com.hobbies.tracker.data.WhatNow.quickPick(snap.items, snap.logs, ctx.repo.prefs.flow.first()) ?: return@run null
        active.firstOrNull { it.moment == pick.moment }
    }

    private fun refresh() {
        val ctx = applicationContext
        ctx.appScope.launch {
            val item = current(ctx)
            withContext(Dispatchers.Main) {
                val t = qsTile ?: return@withContext
                t.icon = Icon.createWithResource(ctx, R.drawable.ic_plus)
                if (item == null) {
                    t.label = "Hobbies"; t.state = Tile.STATE_INACTIVE
                    if (android.os.Build.VERSION.SDK_INT >= 29) t.subtitle = "Nothing picked"
                } else {
                    t.label = "${item.moment.emoji} ${item.type.plusLabel}"
                    t.state = Tile.STATE_ACTIVE
                    // P7-09f (D717): no title on the locked phone; isLocked = the lock screen is showing right now.
                    if (android.os.Build.VERSION.SDK_INT >= 29) t.subtitle = LockScreen.tileSubtitle(isLocked, item.title, Progress.short(item))
                }
                t.updateTile()
            }
        }
    }
}
