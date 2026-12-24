package com.hobbies.tracker.system

import android.accessibilityservice.AccessibilityService
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.hobbies.tracker.appScope
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.BlockActivity
import com.hobbies.tracker.ui.InterceptActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** The usual time sinks, suggested first in the app picker. */
object ScrollApps {
    val presets = linkedMapOf(
        "com.instagram.android" to "Instagram",
        "com.zhiliaoapp.musically" to "TikTok",
        "com.ss.android.ugc.trill" to "TikTok",
        "com.google.android.youtube" to "YouTube",
        "com.reddit.frontpage" to "Reddit",
        "com.twitter.android" to "X",
        "com.facebook.katana" to "Facebook",
        "com.snapchat.android" to "Snapchat",
        "com.pinterest" to "Pinterest",
        "com.threads.android" to "Threads",
        "com.instagram.barcelona" to "Threads",
        "tv.twitch.android.app" to "Twitch",
    )

    /** The apps the user picked, or the installed presets when nothing is picked yet. */
    fun effective(c: Context, picked: Set<String>): Set<String> =
        picked.ifEmpty { presets.keys.filter { Launcher.isInstalled(c, it) }.toSet() }
}

/** Screen time in scrolling apps today, from Android's own usage data. Null without permission. */
object ScrollTime {
    fun hasAccess(c: Context): Boolean {
        val ops = c.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun settingsIntent() = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * B24 (D81): minutes in the picked scrolling apps between [from] and [to], as Android measured them. Null without
     * usage access (never estimated). Android keeps detailed data for about a week and coarser data for longer, so long
     * periods are only as exact as Android's own buckets.
     */
    fun minutesBetween(c: Context, picked: Set<String>, from: Long, to: Long = System.currentTimeMillis()): Int? {
        if (!hasAccess(c) || to <= from) return null
        return runCatching {
            val usm = c.getSystemService(UsageStatsManager::class.java)
            val apps = ScrollApps.effective(c, picked)
            val stats = usm.queryAndAggregateUsageStats(from, to)
            (stats.filterKeys { it in apps }.values.sumOf { it.totalTimeInForeground } / 60_000L).toInt()
        }.getOrNull()
    }

    fun todayMinutes(c: Context, picked: Set<String>): Int? {
        if (!hasAccess(c)) return null
        return runCatching {
            val usm = c.getSystemService(UsageStatsManager::class.java)
            val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val apps = ScrollApps.effective(c, picked)
            val stats = usm.queryAndAggregateUsageStats(start, System.currentTimeMillis())
            (stats.filterKeys { it in apps }.values.sumOf { it.totalTimeInForeground } / 60_000L).toInt()
        }.getOrNull()
    }
}

/**
 * Spots YouTube Shorts (official YouTube, Morphe, ReVanced and other YouTube builds) and Reddit's
 * full-screen video feed by looking at the view ids and sizes on screen. Nothing is stored or sent.
 */
object ShortsDetector {
    const val REDDIT = "com.reddit.frontpage"

    /** Is this package a YouTube app that has Shorts? Covers patched builds like Morphe (e.g. com.google.android.youtube.morphe). */
    fun isYouTube(pkg: String): Boolean {
        val p = pkg.lowercase()
        if (!p.contains("youtube")) return false
        return listOf("music", "kids", "creator", "studio", "unplugged", "tv", "vr").none { p.contains(".$it") }
    }

    fun isTarget(pkg: String) = pkg == REDDIT || isYouTube(pkg)

    /** Containers that hold the Shorts player itself (not the small Shorts shelf on Home). */
    private val playerIds = listOf(
        "reel_recycler", "reel_player_page_container", "reel_watch_player", "reel_watch_fragment_root", "shorts_player",
    )

    private val shortsLabels = setOf("shorts")

    /**
     * True only when a Short is really on screen: the Shorts player fills most of the screen, or the
     * "Shorts" tab in the bottom bar is the selected one. Long videos (even full screen), comments,
     * Home with its Shorts shelf and the mini player don't count.
     */
    fun isShorts(root: AccessibilityNodeInfo, pkg: String, screenH: Int, screenW: Int): Boolean {
        val r = Rect()
        fun big(n: AccessibilityNodeInfo): Boolean {
            if (!n.isVisibleToUser) return false
            n.getBoundsInScreen(r)
            return r.height() >= screenH * 0.6f && r.width() >= screenW * 0.85f
        }
        // Patched apps keep YouTube's own resource names, so try both prefixes.
        val prefixes = listOf(pkg, "com.google.android.youtube").distinct()
        for (pre in prefixes) for (id in playerIds) {
            val found = runCatching { root.findAccessibilityNodeInfosByViewId("$pre:id/$id") }.getOrNull().orEmpty()
            if (found.any { big(it) }) return true
        }
        return walk(root) { n ->
            val id = n.viewIdResourceName?.substringAfter(":id/")
            (id != null && id in playerIds && big(n)) || isShortsTab(n, screenH, needSelected = true)
        }
    }

    /** The "Shorts" button in YouTube's bottom bar (selected, when [needSelected]). */
    fun isShortsTab(n: AccessibilityNodeInfo, screenH: Int, needSelected: Boolean): Boolean {
        if (needSelected && !n.isSelected) return false
        val label = (n.contentDescription ?: n.text)?.toString()?.trim()?.lowercase() ?: return false
        if (label !in shortsLabels || !n.isVisibleToUser) return false
        val r = Rect()
        n.getBoundsInScreen(r)
        return r.top >= screenH * 0.8f
    }

    /** Did this tap hit the Shorts tab (or a child of it) in the bottom bar? */
    fun tappedShortsTab(source: AccessibilityNodeInfo?, screenH: Int): Boolean {
        source ?: return false
        if (isShortsTab(source, screenH, needSelected = false)) return true
        for (i in 0 until source.childCount) source.getChild(i)?.let { if (isShortsTab(it, screenH, needSelected = false)) return true }
        return false
    }

    /** Reddit's swipeable video feed: a video surface that fills most of the screen. */
    fun isRedditVideo(root: AccessibilityNodeInfo, screenH: Int, screenW: Int): Boolean {
        val r = Rect()
        return walk(root) { n ->
            val cls = n.className?.toString() ?: ""
            val id = n.viewIdResourceName?.lowercase() ?: ""
            val looksVideo = cls.contains("PlayerView") || cls.contains("TextureView") || cls.contains("SurfaceView") ||
                cls.contains("VideoView") || id.contains("video_player") || id.contains("fullscreen_video") || id.contains("player_view")
            if (!looksVideo || !n.isVisibleToUser) return@walk false
            n.getBoundsInScreen(r)
            r.height() >= screenH * 0.55f && r.width() >= screenW * 0.8f
        }
    }

    private val homeLabels = setOf("home", "startpagina", "start", "accueil", "startseite", "inicio")

    /** YouTube's "Home" tab in the bottom bar (clickable), or null when it isn't on screen. */
    fun homeTab(root: AccessibilityNodeInfo, screenH: Int): AccessibilityNodeInfo? {
        val r = Rect()
        var hit: AccessibilityNodeInfo? = null
        walk(root) { n ->
            val label = (n.contentDescription ?: n.text)?.toString()?.trim()?.lowercase() ?: return@walk false
            if (label !in homeLabels || !n.isVisibleToUser) return@walk false
            n.getBoundsInScreen(r)
            if (r.top < screenH * 0.7f) return@walk false
            var c: AccessibilityNodeInfo? = n
            var depth = 0
            while (c != null && !c.isClickable && depth < 4) { c = c.parent; depth++ }
            hit = c?.takeIf { it.isClickable }
            hit != null
        }
        return hit
    }

    private fun walk(root: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): Boolean {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        var seen = 0
        while (stack.isNotEmpty() && seen < 2500) {
            val n = stack.removeLast()
            seen++
            if (test(n)) return true
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return false
    }
}

/**
 * P7-09 BAT-5: which YouTube/Reddit events start a look at the screen. A tap, a new screen or a window change always do
 * (and open a short burst); content and scroll events only inside that burst or while a Short seen once is being
 * confirmed. Pure, so it is unit-tested.
 */
object ShortsBurst {
    const val BURST_MS = 3_000L

    fun opens(type: Int): Boolean = type == AccessibilityEvent.TYPE_VIEW_CLICKED ||
        type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED

    fun looks(type: Int, now: Long, burstUntil: Long, confirming: Boolean): Boolean = opens(type) || now < burstUntil || confirming
}

/**
 * The scroll catcher: when one of the picked apps opens, it shows a calm card offering your manga instead.
 * In YouTube and Reddit it also blocks Shorts and the Reddit video feed: it looks at what is on screen there
 * (only to spot those players), steps back out, and recommends a hobby. Nothing on screen is saved or sent.
 */
class ScrollCatcherService : AccessibilityService() {
    private var lastPkg: String? = null
    private var lastShown = 0L
    private var lastCheck = 0L
    private var lastBlock = 0L
    @Volatile private var blockOn = true
    @Volatile private var passUntil = 0L
    private val main = Handler(Looper.getMainLooper())
    /** The YouTube/Reddit app that is on screen right now, or null. Drives the watchdog. */
    private var targetFg: String? = null
    private var pendingCheck = false
    private var lastRelaunch = 0L
    /** When a Short was first seen; it must still be there a moment later before we act (no false alarms on Back). */
    private var firstHitAt = 0L
    /**
     * P7-09 BAT-5: until when screen-content and scroll events of YouTube/Reddit still start a look (a few seconds after a
     * tap or a screen change, when a Short can appear). Outside that, plain scrolling no longer reads the screen up to 3
     * times a second: the 1.5 s watchdog still looks, so a Short is still caught.
     */
    private var burstUntil = 0L
    /** P7-09 BAT-6: the one settings collector of this connection (cancelled on reconnect and when the service ends). */
    private var prefsJob: kotlinx.coroutines.Job? = null

    /** Keeps the Mihon helper moving even when Mihon sends no new screen events. */
    private val mihonTick = object : Runnable {
        override fun run() {
            val root = runCatching { rootInActiveWindow }.getOrNull()
            val p = root?.packageName?.toString()
            if (p != null && MihonOpener.isActiveFor(p)) MihonOpener.onEvent(this@ScrollCatcherService)
            if (MihonOpener.isPending()) main.postDelayed(this, 400)
        }
    }

    /**
     * Watchdog: while YouTube or Reddit is open, look again every 1.5 s. Android sometimes sends no new
     * events (a Short resumed after reopening the app, or events dropped while busy), so we don't rely on them alone.
     */
    private val watchdog = object : Runnable {
        override fun run() {
            val pkg = targetFg ?: return
            if (!getSystemService(PowerManager::class.java).isInteractive) { targetFg = null; return }
            // P7-09 BAT-5: no watchdog while the blocker is off; during a pass, wake up only when it ends (or once a minute).
            if (!blockOn) { targetFg = null; return }
            val now = System.currentTimeMillis()
            if (now < passUntil) { main.postDelayed(this, (passUntil - now + 50).coerceAtMost(60_000)); return }
            val fg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
            if (fg != null && fg != pkg && fg != packageName && !fg.contains("inputmethod") && !fg.contains("keyboard") && fg != "com.android.systemui") {
                targetFg = if (ShortsDetector.isTarget(fg)) fg else null
                if (targetFg == null) return
            }
            checkBlock(targetFg!!)
            main.postDelayed(this, 1_500)
        }
    }

    private fun startWatchdog(pkg: String) {
        if (!blockOn) return // P7-09 BAT-5
        val wasRunning = targetFg != null
        targetFg = pkg
        if (!wasRunning) { main.removeCallbacks(watchdog); main.postDelayed(watchdog, 800) }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        BlockerSwitch.clearReminder(applicationContext)
        com.hobbies.tracker.widget.BlockerStatus.set(applicationContext, true)
        prefsJob?.cancel()
        prefsJob = applicationContext.appScope.launch {
            applicationContext.repo.prefs.flow.collect { blockOn = it.shortsBlock; passUntil = it.shortsPassUntil }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (MihonOpener.isActiveFor(pkg)) {
            MihonOpener.onEvent(this)
            main.removeCallbacks(mihonTick); main.postDelayed(mihonTick, 400)
        }
        if (ShortsDetector.isTarget(pkg)) {
            startWatchdog(pkg)
            val now = System.currentTimeMillis()
            if (ShortsBurst.opens(event.eventType)) burstUntil = now + ShortsBurst.BURST_MS
            // P7-09 BAT-5: content/scroll events only count right after a tap or screen change, or while a Short seen
            // once is being confirmed; otherwise the watchdog (1.5 s) is enough.
            if (ShortsBurst.looks(event.eventType, now, burstUntil, firstHitAt != 0L)) {
                val tappedShorts = event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && pkg != ShortsDetector.REDDIT &&
                    ShortsDetector.tappedShortsTab(event.source, resources.displayMetrics.heightPixels)
                checkBlock(pkg, tappedShorts)
            }
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        // Bug hunt D927: the shade, the keyboard and our own pop-up don't count as leaving the app (see [ScrollOpens]).
        val locked = runCatching { getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked }.getOrDefault(false)
        val step = ScrollOpens.step(pkg, event.className?.toString(), lastPkg, packageName, locked)
        lastPkg = step.lastPkg
        if (!step.opened) return
        val ctx = applicationContext
        ctx.appScope.launch {
            val s = ctx.repo.prefs.get()
            val now = System.currentTimeMillis()
            if (pkg !in ScrollApps.effective(ctx, s.scrollApps)) return@launch
            // YouTube and Reddit only get stopped on Shorts / the video feed, never just for opening them.
            if (s.shortsBlock && ShortsDetector.isTarget(pkg)) return@launch
            if (now < s.snoozeUntil || now - lastShown < 20_000) return@launch
            // Pop-up deal (D1000): your step is done, so the free minutes start now and no pop-up shows.
            if (ScrollDeals.check(ctx, now) == com.hobbies.tracker.data.ScrollDeal.Verdict.GRANT) {
                lastShown = now
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    runCatching { android.widget.Toast.makeText(ctx, "Deal kept 🎉 ${com.hobbies.tracker.data.ScrollDeal.FREE_MS / 60_000} minutes free", android.widget.Toast.LENGTH_LONG).show() }
                }
                return@launch
            }
            lastShown = now
            ctx.repo.prefs.addCaught()
            val i = Intent(ctx, InterceptActivity::class.java)
                .putExtra(InterceptActivity.EXTRA_PKG, pkg)
                .putExtra(InterceptActivity.EXTRA_CATCH, ScrollCatches.newId(now))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            runCatching { ctx.startActivity(i) }
        }
    }

    private fun checkBlock(pkg: String, tappedShorts: Boolean = false) {
        if (!blockOn) return
        val now = System.currentTimeMillis()
        if (now < passUntil) return
        // While the pop-up is up, wait. Once it is closed (Back or "Back to YouTube"), look again almost at once:
        // if a Short is on screen again, it is stopped again. There is no free window to watch Shorts.
        val closed = BlockActivity.closedAt
        val restEnd = if (closed > lastBlock) minOf(lastBlock + COOLDOWN_MS, closed + AFTER_CLOSE_MS) else lastBlock + COOLDOWN_MS
        if (now < restEnd) {
            if (!pendingCheck) { pendingCheck = true; main.postDelayed({ pendingCheck = false; checkBlock(pkg) }, restEnd - now + 50) }
            return
        }
        if (!tappedShorts) {
            // Too soon after the last look? Look again a moment later instead of dropping it.
            val wait = lastCheck + 300 - now
            if (wait > 0) {
                if (!pendingCheck) { pendingCheck = true; main.postDelayed({ pendingCheck = false; checkBlock(pkg) }, wait) }
                return
            }
        }
        lastCheck = now
        // Only the app's own windows. Look in every one of them, not just the "active" one (Samsung pop-ups and the keyboard can steal that).
        val roots = buildList {
            rootInActiveWindow?.let { add(it) }
            runCatching { windows }.getOrNull().orEmpty().forEach { w -> w.root?.let { add(it) } }
        }.filter { it.packageName?.toString() == pkg }
        if (roots.isEmpty()) { firstHitAt = 0L; return }
        val root = roots.first()
        val dm = resources.displayMetrics
        val hit = tappedShorts || roots.any { r ->
            if (pkg == ShortsDetector.REDDIT) ShortsDetector.isRedditVideo(r, dm.heightPixels, dm.widthPixels)
            else ShortsDetector.isShorts(r, pkg, dm.heightPixels, dm.widthPixels)
        }
        if (!hit) { firstHitAt = 0L; return }
        if (!tappedShorts) {
            // Seen once: make sure it is still there a moment later (screens flash past while you press Back or switch tabs).
            if (firstHitAt == 0L || now - firstHitAt > 4_000) {
                firstHitAt = now
                if (!pendingCheck) { pendingCheck = true; main.postDelayed({ pendingCheck = false; checkBlock(pkg) }, CONFIRM_MS) }
                return
            }
            if (now - firstHitAt < CONFIRM_MS - 50) return
        }
        firstHitAt = 0L
        // Back on a Short soon after the last pop-up? The gentle way didn't work: restart the app on its home screen
        // (that also wipes YouTube's Back history, so Back can't lead to Shorts), and the next time leave YouTube.
        val repeat = now - lastBlock < REPEAT_MS
        lastBlock = now
        lastShown = now + 40_000 // don't stack the normal catcher card on top right after
        val relaunched = when {
            pkg == ShortsDetector.REDDIT -> { performGlobalAction(GLOBAL_ACTION_BACK); false }
            tappedShorts -> {
                // The Shorts tab is still loading: step back onto Home behind the pop-up, so closing it doesn't land on a Short.
                main.postDelayed({
                    val h = resources.displayMetrics.heightPixels
                    runCatching { windows }.getOrNull().orEmpty().mapNotNull { it.root }
                        .filter { it.packageName?.toString() == pkg }
                        .firstNotNullOfOrNull { ShortsDetector.homeTab(it, h) }
                        ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }, 700)
                false
            }
            else -> leaveShorts(root, pkg, repeat)
        }
        val ctx = applicationContext
        ctx.appScope.launch {
            val n = ctx.repo.prefs.addBlock()
            ctx.repo.prefs.addCaught()
            if (relaunched) delay(600) // let YouTube come up first, so the card lands on top of it
            val i = Intent(ctx, BlockActivity::class.java)
                .putExtra(BlockActivity.EXTRA_PKG, pkg)
                .putExtra(BlockActivity.EXTRA_COUNT, n)
                .putExtra(BlockActivity.EXTRA_CATCH, ScrollCatches.newId())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            runCatching { ctx.startActivity(i) }
        }
    }

    /**
     * Moves YouTube off Shorts and onto its Home tab, so reopening YouTube later doesn't land on a Short again.
     * First taps the Home tab in YouTube's bottom bar; if that isn't there, restarts YouTube fresh on Home.
     * Returns true when it restarted the app.
     */
    private fun leaveShorts(root: AccessibilityNodeInfo, pkg: String, repeat: Boolean): Boolean {
        if (!repeat) {
            val tab = ShortsDetector.homeTab(root, resources.displayMetrics.heightPixels)
            if (tab != null && tab.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return false
        }
        // Restarted it a moment ago and it still came back on a Short: leave YouTube completely.
        val now = System.currentTimeMillis()
        if (now - lastRelaunch < REPEAT_MS) { performGlobalAction(GLOBAL_ACTION_HOME); return false }
        lastRelaunch = now
        val launch = packageManager.getLaunchIntentForPackage(pkg)
        if (launch == null) { performGlobalAction(GLOBAL_ACTION_BACK); return false }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return runCatching { startActivity(launch) }.isSuccess
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        com.hobbies.tracker.widget.BlockerStatus.set(applicationContext, false)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        prefsJob?.cancel(); prefsJob = null
        if (instance === this) instance = null
        com.hobbies.tracker.widget.BlockerStatus.set(applicationContext, false)
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        /** Rest after a pop-up, so it can't loop. */
        const val COOLDOWN_MS = 10_000L
        /** After the pop-up is closed, look again this soon. */
        const val AFTER_CLOSE_MS = 700L
        /** A Short again within this time counts as "came back": escalate (restart YouTube, then leave it). */
        const val REPEAT_MS = 60_000L

        /** The running service, so "Pause for banking" can switch it off. */
        @Volatile var instance: ScrollCatcherService? = null
        /** A Short must still be on screen this long after it was first seen. */
        const val CONFIRM_MS = 450L

        fun isEnabled(c: Context): Boolean {
            val enabled = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(c, ScrollCatcherService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        fun settingsIntent() = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** True when Android (and Samsung's battery saver) is told never to put Hobbies to sleep. */
        fun batteryExempt(c: Context): Boolean = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

        @android.annotation.SuppressLint("BatteryLife")
        fun batteryIntent(c: Context) = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:${c.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/**
 * Bug hunt D927: which window changes count as OPENING a scroll app. Before, every window change set the "last app", so
 * the notification shade, the volume panel or the keyboard (their own packages) made the next screen change inside
 * Instagram count as a new open (the card came back mid-use), and Back from the card after 20 s showed it again at once.
 */
object ScrollOpens {
    data class Step(val lastPkg: String?, val opened: Boolean)

    /** Overlays that sit on top of an app without leaving it (same rule as the Shorts watchdog). */
    fun transient(pkg: String): Boolean = pkg.contains("inputmethod") || pkg.contains("keyboard") || pkg == "com.android.systemui"

    /** Our own pop-ups (the open-app card, the Shorts card) and see-through helpers (a tile or shortcut action, the
     *  blocker switch) sit on top of the app they were used in. */
    private val OWN_OVERLAYS = listOf(".InterceptActivity", ".BlockActivity", ".QuickActionActivity", ".BlockerToggleActivity")
    fun ownPopup(className: String?): Boolean = className != null && OWN_OVERLAYS.any { className.endsWith(it) }

    /** [locked]: the lock screen is showing. Unlocking back into the app then counts as opening it again. */
    fun step(pkg: String, className: String?, lastPkg: String?, ownPkg: String, locked: Boolean = false): Step = when {
        transient(pkg) && locked -> Step(null, false)
        transient(pkg) -> Step(lastPkg, false)
        pkg == ownPkg && ownPopup(className) -> Step(lastPkg, false)
        pkg == ownPkg || pkg == lastPkg -> Step(pkg, false)
        else -> Step(pkg, true)
    }
}
