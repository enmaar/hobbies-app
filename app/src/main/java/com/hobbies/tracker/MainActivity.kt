@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.hobbies.tracker

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.screens.AddScreen
import com.hobbies.tracker.ui.screens.AmountSheet
import com.hobbies.tracker.ui.screens.HallOfFameScreen
import com.hobbies.tracker.ui.screens.RecapScreen
import com.hobbies.tracker.ui.screens.WeekScreen
import com.hobbies.tracker.ui.screens.BulkScreen
import com.hobbies.tracker.ui.screens.DetailScreen
import com.hobbies.tracker.ui.screens.HomeScreen
import com.hobbies.tracker.ui.screens.LibraryScreen
import com.hobbies.tracker.ui.screens.PromptDialog
import com.hobbies.tracker.completions
import com.hobbies.tracker.ui.screens.SettingsScreen
import com.hobbies.tracker.ui.screens.StatsScreen
import com.hobbies.tracker.ui.screens.WhatNowSheet
import com.hobbies.tracker.ui.theme.C
import androidx.compose.foundation.background
import com.hobbies.tracker.ui.theme.HobbiesTheme
import com.hobbies.tracker.ui.fx.FxHost
import androidx.compose.foundation.layout.fillMaxSize

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ITEM = "open_item"
        const val EXTRA_ROUTE = "open_route"
        const val ACTION_WHAT_NOW = "com.hobbies.tracker.WHAT_NOW"
        /** D966: the timer notification's Stop found a forgotten timer (over 6 h): ask in the app before saving. */
        const val ACTION_TIMER_CHECK = "com.hobbies.tracker.TIMER_CHECK"
        /** B19: the "+" launcher shortcut: opens Quick Add with an empty title. */
        const val ACTION_QUICK_ADD = "com.hobbies.tracker.QUICK_ADD"
    }

    private var pendingWhatNow by mutableStateOf(false)

    /** D966: the timer notification asked to check a forgotten timer (a StateFlow, D580). */
    private val pendingTimerCheck = kotlinx.coroutines.flow.MutableStateFlow(false)

    private var pendingItem by mutableStateOf<Long?>(null)
    private var pendingRoute by mutableStateOf<String?>(null)
    private var pendingShare by mutableStateOf<String?>(null)
    /** B19: a Quick Add session to open (its token), and whether it came from another app's Share (then Add returns there). */
    private var pendingQuick by mutableStateOf<Int?>(null)
    private var quickFromShare = false

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(0), navigationBarStyle = SystemBarStyle.dark(0))
        super.onCreate(savedInstanceState)
        handle(intent, restored = savedInstanceState != null)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // B12: the look and the start tab, read once before the first frame (so it never flashes the default look).
        val firstSettings = runCatching { kotlinx.coroutines.runBlocking { repo.prefs.get() } }.getOrNull() ?: com.hobbies.tracker.data.Settings()
        val startRoute = startRouteFor(firstSettings.ui.start)
        setContent {
            val live by repo.prefs.flow.collectAsState(initial = firstSettings)
            HobbiesTheme(live.ui) {
                val nav = rememberNavController()
                val scope = rememberCoroutineScope()
                val ctx = LocalContext.current
                val state = remember { AppState(ctx, scope) }

                LaunchedEffect(pendingRoute) {
                    pendingRoute?.let {
                        // B15: "hero/<part>" opens the Hero tab on that part (for example the sticker book).
                        val heroPart = com.hobbies.tracker.ui.screens.HeroSections.sectionOfRoute(it)
                        if (heroPart != null) {
                            state.heroSection = heroPart
                            nav.navigate("hero") { launchSingleTop = true }
                            pendingRoute = null
                            return@LaunchedEffect
                        }
                        // A Settings page opens on top of the Settings overview, so Back lands there.
                        if (it.startsWith("settings/")) nav.navigate("settings") { launchSingleTop = true }
                        nav.navigate(it) { launchSingleTop = true }
                        pendingRoute = null
                    }
                }
                LaunchedEffect(pendingItem) { pendingItem?.let { nav.navigate("item/$it"); pendingItem = null } }
                LaunchedEffect(pendingWhatNow) { if (pendingWhatNow) { state.showWhatNow = true; pendingWhatNow = false } }
                val timerCheckAsked by pendingTimerCheck.collectAsState()
                LaunchedEffect(timerCheckAsked) { if (timerCheckAsked) { state.stopTimer(); pendingTimerCheck.value = false } }
                LaunchedEffect(Unit) { runCatching { com.hobbies.tracker.sync.Sync.autoSyncIfDue(ctx) } }
                LaunchedEffect(pendingShare) { if (pendingShare != null) nav.navigate("bulk?moment=${Moment.QUICK.name}") }
                LaunchedEffect(pendingQuick) {
                    pendingQuick?.let { t -> nav.navigate("quick?t=$t") { popUpTo("quick?t={t}") { inclusive = true }; launchSingleTop = true }; pendingQuick = null }
                }

                com.hobbies.tracker.ui.fx.ProvideMotion { AppNav(nav, state, startRoute) }
                com.hobbies.tracker.ui.TimerCheckDialog(state)
                // B02b: while a backup is restored or recovered, nothing in the app can be changed by hand.
                val restoring by com.hobbies.tracker.backup.RestoreGuard.flow.collectAsState()
                if (restoring) androidx.compose.material3.AlertDialog(
                    onDismissRequest = {},
                    properties = androidx.compose.ui.window.DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
                    title = { androidx.compose.material3.Text("Restoring your save…") },
                    text = { androidx.compose.material3.Text("This takes a few seconds. Please keep Hobbies open.") },
                    confirmButton = {},
                    containerColor = C.Surface2,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?, restored: Boolean = false) {
        intent ?: return
        // P7-02: a ritual nudge was tapped: counts as answered (never as ignored). Only a well-formed local key, and only
        // for a real tap: not when Android re-creates the screen or reopens it from Recents with the old intent (review).
        // Bug hunt D929: the same for EVERY one-time launch action. After Android stopped the app in the background and
        // brings it back (or Recents reopens it), the old launch intent is handed in again: it no longer opens that title,
        // page, Quick Add or What now on top of where you were, and an already used sign-in link isn't tried again.
        if (LaunchReplay.skip(restored, intent.flags)) { setIntent(Intent(this, MainActivity::class.java)); return }
        val id = intent.getLongExtra(EXTRA_ITEM, -1)
        if (id > 0) pendingItem = id
        intent.getStringExtra(com.hobbies.tracker.rituals.RitualEngine.EXTRA_KEY)?.takeIf { com.hobbies.tracker.rituals.Rituals.KEY.matches(it) }?.let { k ->
            intent.removeExtra(com.hobbies.tracker.rituals.RitualEngine.EXTRA_KEY)
            lifecycleScope.launch { runCatching { com.hobbies.tracker.rituals.RitualEngine.opened(applicationContext, k) } }
        }
        // B11: also a Settings page ("settings/bedtime", …), for shortcuts and the screenshot/test scripts.
        intent.getStringExtra(EXTRA_ROUTE)?.takeIf {
            com.hobbies.tracker.ui.screens.SettingsRoutes.topRouteAllowed(it, BuildConfig.IS_TEST) || (it == "world" && com.hobbies.tracker.ui.screens.WorldLive.live) || com.hobbies.tracker.ui.screens.MuseumProof.allowedRoute(it) || (it == "hall" && com.hobbies.tracker.museum.Museum.enabled) || com.hobbies.tracker.ui.screens.HeroSections.allowedRoute(it) || (BuildConfig.IS_TEST && (it in com.hobbies.tracker.ui.screens.MythicRoutes.TEST_OPEN || Moment.entries.any { m -> it == "add?moment=${m.name}" })) || com.hobbies.tracker.ui.screens.SettingsRoutes.allowedRoute(it, BuildConfig.IS_TEST, com.hobbies.tracker.generation.Generation.enabled)
        }?.let { pendingRoute = it }
        if (intent.action == ACTION_WHAT_NOW) pendingWhatNow = true
        if (intent.action == ACTION_TIMER_CHECK) pendingTimerCheck.value = true
        // B19: a shared link (or links, or a title) opens Quick Add; a shared list of several plain lines keeps the
        // "Paste a list" screen as before. The shared text is only read, never opened (see ShareLinks).
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val text = if (intent.action == Intent.ACTION_SEND_MULTIPLE)
                runCatching { intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)?.joinToString("\n") }.getOrNull()
            else runCatching { intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() }.getOrNull()
            val subject = runCatching { intent.getStringExtra(Intent.EXTRA_SUBJECT) }.getOrNull()
            val input = com.hobbies.tracker.net.ShareLinks.parse(text, subject)
            val lines = text.orEmpty().lines().count { it.isNotBlank() }
            val hasLink = input.entries.any { it.link != null || it.malformed }
            if (!hasLink && lines > 1) pendingShare = text
            else if (!input.isEmpty) {
                quickFromShare = true
                pendingQuick = com.hobbies.tracker.ui.screens.QuickAddSession.start(input, Moment.QUICK)
            }
        }
        if (intent.action == ACTION_QUICK_ADD) {
            quickFromShare = false
            pendingQuick = com.hobbies.tracker.ui.screens.QuickAddSession.start(com.hobbies.tracker.net.ShareInput(emptyList()), Moment.QUICK)
        }
        intent.data?.takeIf { it.scheme == com.hobbies.tracker.BuildConfig.LOGIN_SCHEME && it.host == "login" }?.let { uri ->
            // App-wide scope: the server exchange must not be cut off when this screen is rebuilt (for example on rotation).
            val app = applicationContext
            app.appScope.launch {
                val msg = try {
                    app.cloud.auth.handleRedirect(uri); "Signed in to your online profile ✓"
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: com.hobbies.tracker.cloud.CloudError) {
                    e.message ?: com.hobbies.tracker.cloud.LoginLink.GENERIC
                } catch (e: Exception) {
                    com.hobbies.tracker.system.CrashLog.error(app, "signin-link", com.hobbies.tracker.cloud.LoginLink.forLog(e))
                    com.hobbies.tracker.cloud.LoginLink.GENERIC
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        setIntent(Intent(this, MainActivity::class.java))
    }

    /** Plays level-ups, boss kills and rare stickers one after another, with an animation and a sound. */
    @androidx.compose.runtime.Composable
    private fun BigMoments() {
        val ctx = LocalContext.current
        val rpgState by ctx.rpgStore.state.collectAsState()
        // Final closeout C03: also react when a waiting recap goes away (dropped, restored over, acknowledged) without any
        // change to the hero, so its boss reward is cleaned up then and never stranded.
        val inbox by ctx.completions.state.collectAsState()
        val held = remember(inbox.recaps) { inbox.recaps.map { it.itemId }.toSet() }
        // ChatGPT F02: each queued moment keeps its vault line id (null for the old pending list); the line is marked
        // shown only after the moment has played, so a moment held back by quiet hours or a drive is never used up.
        val queue = remember { androidx.compose.runtime.mutableStateListOf<Pair<String?, com.hobbies.tracker.rpg.BigMoment>>() }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val tokens = remember { mutableMapOf<String, com.hobbies.tracker.rpg.MarkGuard.Token?>() }
        val played = remember { mutableSetOf<String>() } // played here; never queued twice while its mark is saving
        val bannered = remember { mutableSetOf<String>() }
        // P5-03b: the vault's unseen big moments (level-ups, bosses, rare stickers, new homes) play the same way.
        val vaultBig = rpgState.vault.entries.count { it.big && com.hobbies.tracker.rpg.Vault.unseen(it) }
        LaunchedEffect(rpgState.pending, held, vaultBig) {
            if (vaultBig == 0 && !com.hobbies.tracker.rpg.RecapRewards.needsSettle(rpgState.pending, held)) return@LaunchedEffect
            while (ctx.rpgStore.screenHandOverPausedForTest) kotlinx.coroutines.delay(1_000)
            // At night the rewards are already saved; the big celebration waits until morning.
            // While driving too: nothing pops up on the screen in the car.
            // (B12 closeout: the same rule with the Motion choice, so it can never make a pop-up appear in the car.)
            while (com.hobbies.tracker.ui.fx.Motion.celebrationNow(ctx) == com.hobbies.tracker.ui.fx.CelebrationStyle.WAIT) kotlinx.coroutines.delay(60_000)
            // B17: boss rewards kept for a Boss defeated recap that is still waiting stay for that recap.
            queue += ctx.rpgStore.takePending(ctx.completions.heldItems()).map { null to it }
            val queued = queue.mapNotNull { it.first }.toSet()
            val t = ctx.rpgStore.vaultToken()
            ctx.rpgStore.peekBig().filter { it.first !in queued && it.first !in played }.forEach { tokens[it.first] = t; queue += it }
        }
        // Surprises found at night or in the car (P5-03b: waiting in the vault, D187/D188): one chest banner the next time
        // the app is lively. With reduced motion no banner plays: they just become "ready" in the vault on the Hero tab.
        val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
        val quietN = rpgState.stash.size + rpgState.vault.entries.count { !it.big && com.hobbies.tracker.rpg.Vault.unseen(it) }
        val waitingN = rpgState.vault.entries.count { it.state == com.hobbies.tracker.rpg.Vault.WAITING }
        val revealOpen = com.hobbies.tracker.ui.screens.VaultReveal.openId != null
        LaunchedEffect(quietN, waitingN, motion, revealOpen) {
            if (quietN == 0 && waitingN == 0) return@LaunchedEffect
            // P6-03 review: never a banner under an open vault reveal (it would mark lines shown unseen); runs again after.
            if (revealOpen) return@LaunchedEffect
            while (ctx.rpgStore.screenHandOverPausedForTest) kotlinx.coroutines.delay(1_000)
            if (motion != com.hobbies.tracker.ui.fx.MotionLevel.FULL) {
                if (com.hobbies.tracker.ui.fx.Motion.celebrationNow(ctx) != com.hobbies.tracker.ui.fx.CelebrationStyle.WAIT) ctx.rpgStore.wakeVault()
                return@LaunchedEffect
            }
            if (quietN == 0) return@LaunchedEffect
            // Review B-3 (D187/D188): checked again right before the hand-over (the motion level can lag behind a drive start or 21:00).
            // ChatGPT F02: read first, then the banner marks the lines shown when it is really on screen (never used up unseen).
            val token = ctx.rpgStore.vaultToken()
            val lines = ctx.rpgStore.peekQuiet().filter { (it.first ?: "stash:${it.second}") !in bannered }
            if (lines.isEmpty()) return@LaunchedEffect
            if (com.hobbies.tracker.ui.fx.Motion.celebrationNow(ctx) == com.hobbies.tracker.ui.fx.CelebrationStyle.WAIT) return@LaunchedEffect
            lines.forEach { bannered += it.first ?: "stash:${it.second}" } // one banner each while this screen lives
            com.hobbies.tracker.ui.fx.FxBus.emit(
                com.hobbies.tracker.ui.fx.FxEvent.Surprise(
                    "chest", 0xFFFFB454,
                    if (lines.size == 1) "Saved for you: 1 surprise" else "Saved for you: ${lines.size} surprises",
                    lines.joinToString(" · ") { it.second.second.ifEmpty { it.second.first } },
                    onShown = run {
                        val once = java.util.concurrent.atomic.AtomicBoolean(false)
                        // Marked only once the banner is really on screen; a dropped banner leaves them for next time.
                        val mark: () -> Unit = { if (once.compareAndSet(false, true)) scope.launch { ctx.rpgStore.markQuiet(lines, token) } }
                        mark
                    },
                )
            )
        }
        // B16-F01: the night/driving policy is checked again right before EACH queued moment shows (a queue taken in
        // the evening must not keep playing once quiet hours or a drive start). Night and driving always win.
        val head = queue.firstOrNull()
        var ready by remember { mutableStateOf<Pair<String?, com.hobbies.tracker.rpg.BigMoment>?>(null) }
        LaunchedEffect(head) {
            ready = null
            if (head == null) return@LaunchedEffect
            while (com.hobbies.tracker.ui.fx.Motion.celebrationNow(ctx) == com.hobbies.tracker.ui.fx.CelebrationStyle.WAIT) kotlinx.coroutines.delay(60_000)
            ready = head
        }
        // B17: never on top of a Boss defeated recap (it waits until the recap is closed).
        if (com.hobbies.tracker.ui.screens.RecapGate.showing) return
        // D992: never on top of the done card; a level-up or rare find from the session plays right after it closes.
        // (also while the session is being saved, so a moment never starts its fanfare just before the card opens)
        val doneHeld by com.hobbies.tracker.ui.screens.DoneCard.held.collectAsState()
        if (doneHeld) return
        // P6-03: never under an open vault reveal (it would play unseen behind it and be marked shown); it waits.
        if (com.hobbies.tracker.ui.screens.VaultReveal.openId != null) return
        // P6-03: a moment whose vault line was revealed meanwhile (from the vault card) is not played twice.
        LaunchedEffect(head, rpgState.vault) {
            val h = head ?: return@LaunchedEffect
            if (!com.hobbies.tracker.rpg.Celebration.stillToPlay(h.first, rpgState.vault)) { queue.remove(h); h.first?.let { played += it; tokens.remove(it) } }
        }
        ready?.takeIf { it == head }?.takeIf { com.hobbies.tracker.rpg.Celebration.stillToPlay(it.first, rpgState.vault) }?.let { e ->
            com.hobbies.tracker.rpg.BigMomentOverlay(e.second) {
                queue.remove(e)
                // ChatGPT F02: marked shown now that it has played (bound to the save it was read from).
                e.first?.let { id -> played += id; val t = tokens.remove(id); scope.launch { ctx.rpgStore.markShown(id, t) } }
            }
        }
    }

    private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

    /** B12: the NavHost route of the tab chosen in Settings › Appearance (Library has an optional filter). */
    private fun startRouteFor(t: com.hobbies.tracker.data.StartTab): String =
        if (t == com.hobbies.tracker.data.StartTab.LIBRARY) "library?moment={moment}" else t.route

    @androidx.compose.runtime.Composable
    private fun AppNav(nav: NavHostController, state: AppState, startRoute: String) {
        val tabs = listOf(
            Tab("home", "Home", Icons.Outlined.Home),
            Tab("hero", "Hero", Icons.Outlined.Shield),
            Tab("library", "Library", Icons.AutoMirrored.Outlined.LibraryBooks),
            Tab("stats", "Stats", Icons.Outlined.Insights),
            Tab("settings", "Settings", Icons.Outlined.Settings),
        )
        val entry by nav.currentBackStackEntryAsState()
        val route = entry?.destination?.route?.substringBefore("?") ?: "home"
        // D850 (Mythic): the Hero tab's own screens (Companions, Village, Wardrobe, Card book, Sanctuary, All tools) keep
        // the tabs with Hero lit, as in the approved V screens.
        val mythic = com.hobbies.tracker.ui.screens.Mythic.on
        // Big test part 2 (D864): also after "Back to the current look", when a tab's saved Mythic page comes back (tabOf
        // changes nothing for the current look's own routes).
        val tabRoute = com.hobbies.tracker.ui.screens.MythicRoutes.tabOf(route)
        val showBar = tabs.any { it.route == tabRoute }
        // Fresh-eyes idea 8 (D983): "Still into it?" is asked only on Home, a moment after it opens (a finish recap or
        // another question goes first), at most once a day.
        LaunchedEffect(route) {
            state.onHome = route == "home"
            if (route != "home") return@LaunchedEffect
            kotlinx.coroutines.delay(1500)
            state.checkQuiet()
        }

        // B16: a double tap on a card opens its page once, not twice.
        fun openItem(id: Long) {
            val top = nav.currentBackStackEntry
            if (com.hobbies.tracker.ui.fx.NavGuard.shouldOpenItem(top?.destination?.route, top?.arguments?.getLong("id"), id)) nav.navigate("item/$id")
        }
        val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
        fun settingsPage(p: com.hobbies.tracker.ui.screens.SettingsPage) = nav.navigate("settings/${p.key}") { launchSingleTop = true }
        fun add(m: Moment) = nav.navigate("add?moment=${m.name}")
        // Restyle (D908): the Recap switch swaps Week / Month / Year in place (Back then leaves the Recap page).
        fun recapSwitch(route: String) = nav.navigate(route) { nav.currentDestination?.id?.let { popUpTo(it) { inclusive = true } }; launchSingleTop = true }
        fun bulk(m: Moment) = nav.navigate("bulk?moment=${m.name}")
        // B12: tabs pop back to the start tab (Home unless another start tab was chosen), as Android's tabs do.
        fun library(m: Moment) = nav.navigate("library?moment=${m.name}") { launchSingleTop = true; popUpTo(nav.graph.findStartDestination().id) }
        // P6-05: a village place or shortcut opens its tab (and Hero part) like the tab bar does: one tap, no walking.
        fun worldOpen(r: String) {
            if (com.hobbies.tracker.ui.screens.Mythic.on) com.hobbies.tracker.ui.screens.MythicRoutes.forWorld(r)?.let { nav.navigate(it) { launchSingleTop = true }; return }
            val tab = r.substringBefore(':')
            com.hobbies.tracker.ui.screens.HeroSection.of(r.substringAfter(':', "")).takeIf { tab == "hero" }?.let { state.heroSection = it }
            val route = if (tab in setOf("home", "hero", "library", "stats")) tab else "home"
            nav.navigate(route) { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true }
        }

        Scaffold(
            containerColor = C.Bg,
            // Phase 8 B2a (D792): every message (a +1 with its Undo, a timer Save, What now) reads as the one feedback lane above the dock.
            snackbarHost = { SnackbarHost(state.snackbar) { com.hobbies.tracker.ui.screens.FeedbackLane(it) } },
            bottomBar = {
                // B14: a solid backing, so nothing scrolls visibly behind the Continue bar or the tabs. The screen's
                // content ends above this whole column (Scaffold reserves its height), so the bar never covers it.
                if (showBar) androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.background(C.Bg)) {
                // The Continue bar sits right above the tabs, in easy reach of the thumb.
                // D850: never on the Mythic Hero (no duplicate progress logging there; Home keeps it).
                if (route == "home" || (route == "hero" && !mythic)) com.hobbies.tracker.ui.screens.NowBar(
                    state,
                    screen = if (route == "hero") com.hobbies.tracker.data.BarScreen.HERO else com.hobbies.tracker.data.BarScreen.HOME,
                    onSettings = { settingsPage(com.hobbies.tracker.ui.screens.SettingsPage.HOME) },
                    modifier = androidx.compose.ui.Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                )
                // B1b (Sanctuary Home): the tabs sit on the canvas itself (no separate slab), under one quiet hairline,
                // with a softer lavender pill for the selected tab. Labels, icon sizes, insets and targets unchanged.
                androidx.compose.material3.HorizontalDivider(color = C.Line.copy(alpha = 0.6f))
                val skinned = com.hobbies.tracker.ui.theme.Skins.current != com.hobbies.tracker.ui.theme.Skin.CLASSIC
                NavigationBar(containerColor = C.Bg, tonalElevation = 0.dp) {
                    tabs.forEach { t ->
                        NavigationBarItem(
                            selected = tabRoute == t.route,
                            onClick = { nav.navigate(t.route) { popUpTo(nav.graph.findStartDestination().id) { saveState = true }; launchSingleTop = true; restoreState = true } },
                            // B15: with big system text the icons grow too (up to 28 dp), so the bar stays easy to read
                            // while the labels stop at 1.3x to stay on one line.
                            icon = {
                                val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                                Icon(t.icon, null, modifier = androidx.compose.ui.Modifier.size(com.hobbies.tracker.ui.screens.NavBarRules.iconDp(scale).dp + (if (skinned) 2.dp else 0.dp)))
                            },
                            // B11: one line always. With very large system text the label stops growing at 1.3x
                            // (still larger than normal) instead of breaking "Settings" over two lines.
                            label = {
                                val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                                // Phase 8 P1 (D825): a skin marks the selected tab with the mockups' underline instead of the pill.
                                val under = skinned && tabRoute == t.route
                                val lineColor = C.Violet
                                Text(t.label, maxLines = 1, softWrap = false, fontSize = com.hobbies.tracker.ui.screens.NavBarRules.labelSp(scale).sp,
                                    fontWeight = if (under) androidx.compose.ui.text.font.FontWeight.Bold else null,
                                    modifier = androidx.compose.ui.Modifier.drawBehind {
                                        if (under) drawRoundRect(lineColor, topLeft = androidx.compose.ui.geometry.Offset(-6.dp.toPx(), size.height + 3.dp.toPx()),
                                            size = androidx.compose.ui.geometry.Size(size.width + 12.dp.toPx(), 3.dp.toPx()), cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
                                    })
                            },
                            colors = if (skinned) NavigationBarItemDefaults.colors(selectedIconColor = C.Violet, selectedTextColor = C.Violet, indicatorColor = Color.Transparent, unselectedIconColor = C.Text.copy(alpha = 0.82f), unselectedTextColor = C.Text.copy(alpha = 0.78f))
                            else NavigationBarItemDefaults.colors(selectedIconColor = C.Violet, selectedTextColor = C.Violet, indicatorColor = C.Violet.copy(alpha = 0.14f), unselectedIconColor = C.Muted, unselectedTextColor = C.Muted),
                        )
                    }
                }
                }
            },
        ) { pad ->
            // B16: short screen changes that follow the Motion choice (see NavMotion); none with Motion Off.
            // P5-12 (B33-T04): title covers grow from their card into the detail page (FULL motion only; see Cover).
            androidx.compose.animation.SharedTransitionLayout {
            androidx.compose.runtime.CompositionLocalProvider(com.hobbies.tracker.ui.components.LocalSharedCovers provides this) {
            NavHost(
                nav, startDestination = startRoute,
                enterTransition = { com.hobbies.tracker.ui.fx.NavMotion.enter(motion, this) },
                exitTransition = { com.hobbies.tracker.ui.fx.NavMotion.exit(motion, this) },
                popEnterTransition = { com.hobbies.tracker.ui.fx.NavMotion.popEnter(motion, this) },
                popExitTransition = { com.hobbies.tracker.ui.fx.NavMotion.popExit(motion, this) },
            ) {
                composable("home") { androidx.compose.runtime.CompositionLocalProvider(com.hobbies.tracker.ui.components.LocalCoverAnim provides this) { HomeScreen(state, pad, ::openItem, ::add, onHomeSettings = { settingsPage(com.hobbies.tracker.ui.screens.SettingsPage.HOME) },
                    onHabits = { nav.navigate("habits") { launchSingleTop = true } }, onWorld = { nav.navigate("world") { launchSingleTop = true } }, onWorldOpen = ::worldOpen, onQueue = ::library) } }
                // P6-05: the village (Hobbies Test only while G06/G22 are open; the screen says so otherwise).
                composable("world") {
                    if (com.hobbies.tracker.ui.screens.Mythic.on) com.hobbies.tracker.ui.screens.MythicVillageScreen(state, pad, onBack = { if (!nav.popBackStack()) nav.navigate("hero") }, onOpen = ::worldOpen, onSanctuary = { nav.navigate(com.hobbies.tracker.ui.screens.MythicRoutes.SANCTUARY) { launchSingleTop = true } })
                    else com.hobbies.tracker.ui.screens.WorldScreen(state, onBack = { if (!nav.popBackStack()) nav.navigate("hero") }, onOpen = ::worldOpen)
                }
                // D850 (Mythic): the Hero tab's own screens in the three skins; the current look never routes here.
                fun heroTools(part: com.hobbies.tracker.ui.screens.HeroSection?) {
                    state.heroSection = part // null: the tools page opens at its top (review D850)
                    nav.navigate(com.hobbies.tracker.ui.screens.MythicRoutes.TOOLS) { launchSingleTop = true }
                }
                fun mythicBack() { if (!nav.popBackStack()) nav.navigate("hero") }
                // Screen fix 5 (D890): the four tool pages and the quiet details page; Back leaves for the new Hero page in one step.
                composable(com.hobbies.tracker.ui.screens.MythicRoutes.TOOLS) { com.hobbies.tracker.ui.screens.HeroScreen(pad, state, onHabits = { nav.navigate("habits") { launchSingleTop = true } }, onWorld = { nav.navigate("world") { launchSingleTop = true } }, onMuseum = { nav.navigate("hall") { launchSingleTop = true } }, onBack = ::mythicBack, onDetails = { nav.navigate(com.hobbies.tracker.ui.screens.MythicRoutes.DETAILS) { launchSingleTop = true } }) }
                composable(com.hobbies.tracker.ui.screens.MythicRoutes.DETAILS) { com.hobbies.tracker.ui.screens.HeroScreen(pad, state, onHabits = { nav.navigate("habits") { launchSingleTop = true } }, onWorld = { nav.navigate("world") { launchSingleTop = true } }, onMuseum = { nav.navigate("hall") { launchSingleTop = true } }, onBack = ::mythicBack, details = true) }
                composable(com.hobbies.tracker.ui.screens.MythicRoutes.COMPANIONS) { com.hobbies.tracker.ui.screens.MythicCompanionsScreen(state, pad, onBack = ::mythicBack, onSanctuary = { nav.navigate(com.hobbies.tracker.ui.screens.MythicRoutes.SANCTUARY) { launchSingleTop = true } }, onTools = ::heroTools) }
                composable(com.hobbies.tracker.ui.screens.MythicRoutes.WARDROBE) { com.hobbies.tracker.ui.screens.MythicWardrobeScreen(state, pad, onBack = ::mythicBack, onTools = ::heroTools) }
                composable(com.hobbies.tracker.ui.screens.MythicRoutes.CARDS) { com.hobbies.tracker.ui.screens.MythicCardBookScreen(state, pad, onBack = ::mythicBack, onTools = ::heroTools) }
                composable(com.hobbies.tracker.ui.screens.MythicRoutes.SANCTUARY) { com.hobbies.tracker.ui.screens.MythicSanctuaryScreen(state, pad, onBack = ::mythicBack, onTools = ::heroTools) }
                composable("library?moment={moment}", arguments = listOf(navArgument("moment") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                    val m = it.arguments?.getString("moment")?.let { n -> runCatching { Moment.valueOf(n) }.getOrNull() }
                    androidx.compose.runtime.CompositionLocalProvider(com.hobbies.tracker.ui.components.LocalCoverAnim provides this) {
                        if (com.hobbies.tracker.ui.screens.Mythic.on) com.hobbies.tracker.ui.screens.MythicLibraryScreen(pad, m, ::openItem, ::add, ::bulk, onReleases = { nav.navigate("releases") { launchSingleTop = true } }, onDiscover = { nav.navigate("discover") { launchSingleTop = true } }, onMuseum = { nav.navigate("hall") { launchSingleTop = true } }, onFullList = { cur -> nav.navigate(com.hobbies.tracker.ui.screens.MythicRoutes.LIBRARY_ALL + (cur?.let { "?moment=${it.name}" } ?: "")) { launchSingleTop = true } })
                        else LibraryScreen(pad, m, ::openItem, ::add, ::bulk, onReleases = { nav.navigate("releases") { launchSingleTop = true } }, onDiscover = { nav.navigate("discover") { launchSingleTop = true } }, onMuseum = { nav.navigate("hall") { launchSingleTop = true } })
                    }
                }
                // P7-01: Library › Discover (new titles from free sources, ranked on the phone).
                // D850 review: the current look's full library (Up next order, Resume, every row button) one tap from Library E.
                composable(com.hobbies.tracker.ui.screens.MythicRoutes.LIBRARY_ALL + "?moment={moment}", arguments = listOf(navArgument("moment") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                    val m = it.arguments?.getString("moment")?.let { n -> runCatching { Moment.valueOf(n) }.getOrNull() }
                    androidx.compose.runtime.CompositionLocalProvider(com.hobbies.tracker.ui.components.LocalCoverAnim provides this) {
                        LibraryScreen(pad, m, ::openItem, ::add, ::bulk, onReleases = { nav.navigate("releases") { launchSingleTop = true } }, onDiscover = { nav.navigate("discover") { launchSingleTop = true } }, onMuseum = { nav.navigate("hall") { launchSingleTop = true } })
                    }
                }
                composable("discover") { com.hobbies.tracker.ui.screens.DiscoverScreen(onBack = { if (!nav.popBackStack()) nav.navigate("library") }) }
                composable("stats") {
                    if (com.hobbies.tracker.ui.screens.Mythic.on) com.hobbies.tracker.ui.screens.MythicStatsScreen(pad, onHall = { nav.navigate("hall") }, onRecap = { nav.navigate("recap") }, onWeek = { nav.navigate("week") }, onYear = { nav.navigate("year") }, onAll = { nav.navigate(com.hobbies.tracker.ui.screens.MythicRoutes.STATS_ALL) { launchSingleTop = true } })
                    else StatsScreen(pad, onHall = { nav.navigate("hall") }, onRecap = { nav.navigate("recap") }, onWeek = { nav.navigate("week") }, onYear = { nav.navigate("year") })
                }
                // P6-10: the year in review (D266-D268).
                composable("year") { com.hobbies.tracker.ui.screens.YearReviewScreen(state, onBack = { if (!nav.popBackStack()) nav.navigate("stats") }, onSwitch = ::recapSwitch) }
                // P6-08: the museum replaces the Hall of Fame where it is switched on (Hobbies Test until the P6-08+09 switch-on).
                composable("hall") { if (com.hobbies.tracker.museum.Museum.enabled) com.hobbies.tracker.ui.screens.MuseumScreen(onBack = { nav.popBackStack() }, onOpenItem = ::openItem) else HallOfFameScreen(onBack = { nav.popBackStack() }, onOpenItem = ::openItem) }
                composable("recap") { RecapScreen(onBack = { nav.popBackStack() }, onSwitch = ::recapSwitch) }
                // P6-08p: the museum proof, Hobbies Test only (the screen draws nothing and the deep link is refused in the real app).
                composable(com.hobbies.tracker.ui.screens.MuseumProof.ROUTE) { com.hobbies.tracker.ui.screens.MuseumProofScreen(onBack = { if (!nav.popBackStack()) nav.navigate("settings") }) }
                composable("week") { WeekScreen(onBack = { nav.popBackStack() }, onSwitch = ::recapSwitch) }
                // B25 (D89): followed titles by Out now / Coming up / No date yet / Can't check.
                composable("releases") { com.hobbies.tracker.ui.screens.ReleasesScreen(onBack = { if (!nav.popBackStack()) nav.navigate("home") }, onOpenItem = ::openItem, onSettings = { settingsPage(com.hobbies.tracker.ui.screens.SettingsPage.NOTIFICATIONS) }) }
                composable("settings") {
                    if (com.hobbies.tracker.ui.screens.Mythic.on) com.hobbies.tracker.ui.screens.MythicSettingsScreen(pad, state, onOpen = ::settingsPage, onAll = { nav.navigate(com.hobbies.tracker.ui.screens.MythicRoutes.SETTINGS_ALL) { launchSingleTop = true } })
                    else SettingsScreen(pad, state, onOpen = ::settingsPage)
                }
                // D850: the full lists behind Stats C ("All stats") and Settings L (overflow "All settings").
                composable(com.hobbies.tracker.ui.screens.MythicRoutes.STATS_ALL) { StatsScreen(pad, onHall = { nav.navigate("hall") }, onRecap = { nav.navigate("recap") }, onWeek = { nav.navigate("week") }, onYear = { nav.navigate("year") }) }
                composable(com.hobbies.tracker.ui.screens.MythicRoutes.SETTINGS_ALL) { SettingsScreen(pad, state, onOpen = ::settingsPage) }
                // B11: one page per Settings category. Back returns to the overview.
                composable("settings/{page}", arguments = listOf(navArgument("page") { type = NavType.StringType })) {
                    val page = com.hobbies.tracker.ui.screens.SettingsPage.of(it.arguments?.getString("page")) ?: com.hobbies.tracker.ui.screens.SettingsPage.ABOUT
                    com.hobbies.tracker.ui.screens.SettingsPageScreen(page, state, onBack = { if (!nav.popBackStack()) nav.navigate("settings") }, onOpen = ::settingsPage, onReleases = { nav.navigate("releases") { launchSingleTop = true } },
                        onHabits = { nav.navigate("habits") { launchSingleTop = true } },
                        onMuseum = { nav.navigate(if (com.hobbies.tracker.museum.Museum.enabled) "hall" else com.hobbies.tracker.ui.screens.MuseumProof.ROUTE) { launchSingleTop = true } })
                }
                composable("hero") { if (com.hobbies.tracker.ui.screens.Mythic.on) com.hobbies.tracker.ui.screens.MythicHeroScreen(pad, state, onOpen = { r -> nav.navigate(r) { launchSingleTop = true } }, onTools = ::heroTools) else com.hobbies.tracker.ui.screens.HeroScreen(pad, state, onHabits = { nav.navigate("habits") { launchSingleTop = true } }, onWorld = { nav.navigate("world") { launchSingleTop = true } }, onMuseum = { nav.navigate("hall") { launchSingleTop = true } }) }
                // P4-15 (D161): the private Habits hub (prayer). Its data lives only in the private box on this phone.
                composable("habits") {
                    com.hobbies.tracker.ui.screens.HabitsScreen(onBack = { if (!nav.popBackStack()) nav.navigate("hero") },
                        onSettings = { settingsPage(com.hobbies.tracker.ui.screens.SettingsPage.HABITS) })
                }
                composable("item/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    androidx.compose.runtime.CompositionLocalProvider(com.hobbies.tracker.ui.components.LocalCoverAnim provides this) {
                        DetailScreen(it.arguments!!.getLong("id"), state, onBack = { nav.popBackStack() }, onFindInfo = { id -> nav.navigate("add?moment=QUICK&attach=$id") })
                    }
                }
                composable(
                    "add?moment={moment}&attach={attach}",
                    arguments = listOf(
                        navArgument("moment") { type = NavType.StringType; defaultValue = Moment.QUICK.name },
                        navArgument("attach") { type = NavType.LongType; defaultValue = -1L },
                    ),
                ) {
                    val m = Moment.valueOf(it.arguments?.getString("moment") ?: Moment.QUICK.name)
                    val attach = it.arguments?.getLong("attach")?.takeIf { a -> a > 0 }
                    AddScreen(m, attach, state, onBack = { nav.popBackStack() }, onBulk = ::bulk)
                }
                // B19: Quick add (shared links, the "+" shortcut). Nothing is saved until Add; Cancel changes nothing.
                composable("quick?t={t}", arguments = listOf(navArgument("t") { type = NavType.IntType; defaultValue = -1 })) {
                    com.hobbies.tracker.ui.screens.QuickAddScreen(it.arguments?.getInt("t") ?: -1, state, onOpenItem = ::openItem) { added ->
                        val fromShare = quickFromShare
                        quickFromShare = false
                        if (fromShare) added?.let { msg -> android.widget.Toast.makeText(this@MainActivity, msg, android.widget.Toast.LENGTH_SHORT).show() }
                        else added?.let { msg -> state.toast(msg) }
                        // From another app's Share (opened on top of that app): go back to that app. Otherwise back in Hobbies.
                        if (fromShare && !isTaskRoot) finish()
                        else if (!nav.popBackStack()) nav.navigate("home")
                    }
                }
                composable("bulk?moment={moment}", arguments = listOf(navArgument("moment") { type = NavType.StringType; defaultValue = Moment.QUICK.name })) {
                    val m = Moment.valueOf(it.arguments?.getString("moment") ?: Moment.QUICK.name)
                    val text = remember { pendingShare.orEmpty().also { pendingShare = null } }
                    BulkScreen(m, text, state, onBack = { nav.popBackStack() })
                }
            }
            }
            }
            if (state.showWhatNow) WhatNowSheet(state, ::openItem) { state.showWhatNow = false }
            PromptDialog(state, onChooseOther = ::library)
            // D970: back from Mihon or Nuvio after Home's big button: "How far?" (or "already counted" by Trakt/AniList).
            val life = androidx.lifecycle.compose.LocalLifecycleOwner.current
            androidx.compose.runtime.DisposableEffect(life) {
                val o = androidx.lifecycle.LifecycleEventObserver { _, ev -> when (ev) {
                    androidx.lifecycle.Lifecycle.Event.ON_STOP -> com.hobbies.tracker.data.StartFirstStore.markLeft(this@MainActivity)
                    androidx.lifecycle.Lifecycle.Event.ON_RESUME -> state.checkReturn()
                    else -> {}
                } }
                life.lifecycle.addObserver(o)
                onDispose { life.lifecycle.removeObserver(o) }
            }
            com.hobbies.tracker.ui.screens.HowFarDialog(state)
            com.hobbies.tracker.ui.screens.MihonHelpDialog(state)
            // B17: the one Boss defeated recap of every completion (any device), and "did you finish it?" from linked apps.
            com.hobbies.tracker.ui.screens.CompletionRecaps(state, onAdd = ::add, onChoose = ::library)
            AmountSheet(state)
            // D990: the done card at the end of a timed session (its own window above everything; big moments wait for it).
            com.hobbies.tracker.ui.screens.DoneCardHost(state)
            BigMoments()
            // P6-03: the step-up vault reveal (one host, outside every scrolling list).
            com.hobbies.tracker.ui.screens.VaultRevealHost()
            // P6-02b: the story reader (novel, panels, cinematic), one host outside every scrolling list.
            com.hobbies.tracker.ui.screens.StoryReaderHost()
            // Small banners (loot, streak) on top of everything; they never catch taps outside themselves.
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) { FxHost() }
            // P4-15 (P4-12b closeout F05): a recovery code is shown only on this full-screen, screenshot-blocked layer.
            com.hobbies.tracker.ui.screens.RecoveryCodeHost()
        }
    }
}

/** Bug hunt D929: a launch intent handed in again (screen re-created after the app was stopped, or reopened from Recents). */
object LaunchReplay {
    fun skip(restored: Boolean, flags: Int): Boolean = restored || (flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
}
