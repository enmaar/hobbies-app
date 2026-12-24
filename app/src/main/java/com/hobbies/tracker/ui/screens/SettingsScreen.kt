package com.hobbies.tracker.ui.screens

import com.hobbies.tracker.system.CrashLog

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.ColorLens
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhonelinkErase
import androidx.compose.material.icons.outlined.SettingsBackupRestore
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.cloud
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ConnectedApps
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.AppLinks
import com.hobbies.tracker.system.Bedtime
import com.hobbies.tracker.system.Launcher
import com.hobbies.tracker.system.ScrollCatcherService
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.CardDivider
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.GroupLabel
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.LocalCardTitles
import com.hobbies.tracker.ui.components.NavRow
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PageScaffold
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.SettingRow
import com.hobbies.tracker.ui.components.Status
import com.hobbies.tracker.ui.components.StatusPill
import com.hobbies.tracker.ui.components.StepperRow
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.launch
import com.hobbies.tracker.appScope
import com.hobbies.tracker.rpgStore

private data class BtDevice(val name: String, val address: String)

/**
 * B11: Settings is an overview of categories; each one opens its own page (route "settings/<key>").
 * Every control of the old single long page lives on exactly one page (inventory: master-kit/reports/B11.md).
 */
enum class SettingsPage(val key: String, val title: String, val icon: ImageVector, private val tintOf: () -> Color) {
    PROFILE("profile", "Online profile", Icons.Outlined.Cloud, { Color(0xFF8EA2FF) }),
    APPEARANCE("appearance", "Appearance", Icons.Outlined.ColorLens, { C.Rose }),
    HOME("home", "Home & moments", Icons.Outlined.Dashboard, { C.Amber }),
    GOALS("goals", "Goals & streaks", Icons.Outlined.EmojiEvents, { C.Amber }),
    CAR("car", "Car", Icons.Outlined.DirectionsCar, { Moment.CAR.accent }),
    BEDTIME("bedtime", "Bedtime", Icons.Outlined.Bedtime, { Moment.BEDTIME.accent }),
    SCROLL("scroll", "Scroll catcher", Icons.Outlined.PhonelinkErase, { Moment.QUICK.accent }),
    NOTIFICATIONS("notifications", "Notifications", Icons.Outlined.NotificationsActive, { C.Amber }),
    APPS("apps", "Connected apps", Icons.Outlined.Link, { Color(0xFF5EEAD4) }),
    WIDGETS("widgets", "Widgets & shortcuts", Icons.Outlined.Widgets, { C.Violet }),
    /** P7-07 proof: the widget looks and the hero scene widget (Hobbies Test only). */
    WIDGET_LAB("widgetlab", "Widget lab", Icons.Outlined.Widgets, { C.Violet }),
    BACKUP("backup", "Backup & recovery", Icons.Outlined.SettingsBackupRestore, { Color(0xFF9BE38B) }),
    /** P5-14b (D236–D238): the owner's own card sets from a pack file. */
    CARD_PACKS("cardpacks", "Card packs", Icons.Outlined.AutoAwesome, { Color(0xFFE3C58B) }),
    ABOUT("about", "About & diagnostics", Icons.Outlined.Info, { C.Muted }),
    DESIGN("design", "Design system", Icons.Outlined.Palette, { C.Violet }),
    ART_LAB("artlab", "Art lab", Icons.Outlined.Palette, { C.Rose }),
    PICTURES("pictures", "Picture library", Icons.Outlined.Palette, { Color(0xFF9BE38B) }),
    GEN_QUEUE("genqueue", "Generation queue", Icons.Outlined.Palette, { Color(0xFFE3C58B) }),
    WORKSHOP("workshop", "AI Workshop", Icons.Outlined.AutoAwesome, { C.Violet }),
    PRIVATE_BOX("privatebox", "Private box", Icons.Outlined.Lock, { Color(0xFFB7A6FF) }),
    /** P4-15 (D161): private habits (prayer), kept only in the private box. */
    HABITS("habits", "Habits", Icons.Outlined.Spa, { Color(0xFF9BE38B) }),
    /** P6-05p (D255/D256): the walkable village proof, Hobbies Test only. */
    VILLAGE("village", "Village test", Icons.Outlined.Landscape, { Color(0xFFE3C58B) }),
    /** P6-02/P6-03 proof: cinematic scenes, vault reveal and reader layouts (Hobbies Test only). */
    CINEMA("cinema", "Cinematic proof", Icons.Outlined.AutoAwesome, { Color(0xFFFFD27A) }),
    /** P6-01 proof: story planner, draft checker, mock writer and big-achievement scenes (Hobbies Test only). */
    STORY_ENGINE("storyengine", "Story engine proof", Icons.Outlined.AutoAwesome, { Color(0xFF9FC6FF) }),
    /** P6-04 proof: characters talking from the made-up canon, memories and growth (Hobbies Test only). */
    CHARACTERS("characters", "Characters proof", Icons.Outlined.AutoAwesome, { Color(0xFFE7A6FF) }),
    /** P6-06 proof: world map regions opened by real activity or story unlocks (Hobbies Test only). */
    REGIONS("regions", "Regions proof", Icons.Outlined.AutoAwesome, { Color(0xFF9BE38B) }),
    /** D375: the paid picture packs, checked and shown read-only (Hobbies Test only). */
    PAID_PREVIEW("paidpreview", "Paid pictures preview", Icons.Outlined.Palette, { Color(0xFFE3A58B) }),
    /** P7-02 proof: rituals, gentle nudges and the minimum adventure (Hobbies Test only, never drawn in the real app). */
    RITUALS("rituals", "Rituals", Icons.Outlined.Schedule, { Color(0xFFFFB454) }),

    /** P6-07p: the sanctuary, memorial and expedition grounds proof, Hobbies Test only. */
    SANCTUARY("sanctuary", "Sanctuary test", Icons.Outlined.Spa, { Color(0xFFC9A8E8) }),
    /** P6-02b: the story readers (shown in About once the story is on). */
    STORY("story", "Story", Icons.Outlined.AutoAwesome, { Color(0xFFFFE2A8) }),
    /** P7-08 (D350–D355, D720–D724): history import from other services (with Undo) and the portable/asset export files. */
    HISTORY("history", "Import & export history", Icons.Outlined.SettingsBackupRestore, { Color(0xFF9BE38B) });

    /** F1 (D816, review B F2): read when drawn, so the theme roles among the tints follow a skin switch. */
    val tint: Color get() = tintOf()

    companion object {
        /** The page for a route key, or null. The Design system page exists only in Hobbies Test (D52): the real app refuses it. */
        fun of(key: String?, isTest: Boolean = BuildConfig.IS_TEST): SettingsPage? =
            SettingsRoutes.pageKey(key, isTest, com.hobbies.tracker.generation.Generation.enabled)?.let { k -> entries.first { it.key == k } }
    }
}

private fun notificationsAllowed(ctx: android.content.Context) =
    Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** The Settings tab: version, anything that needs attention, then the categories in four groups. */
@Composable
fun SettingsScreen(padding: PaddingValues, state: AppState, onOpen: (SettingsPage) -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val s by repo.prefs.flow.collectAsState(initial = Settings())
    val cloud = ctx.cloud
    val session by cloud.auth.flow.collectAsState(initial = com.hobbies.tracker.cloud.CloudSession())
    var refresh by remember { mutableStateOf(0) }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val notifOk = refresh >= 0 && notificationsAllowed(ctx)
    val crashed = remember { CrashLog.lastCrash(ctx) != null || CrashLog.lastError(ctx) != null }
    val releases by com.hobbies.tracker.system.ReleaseStore.state(ctx).collectAsState()

    // B11 review: the list starts below the status bar and is clipped there, so nothing scrolls behind the clock.
    LazyColumn(
        Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).clipToBounds(),
        contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = Space.s, bottom = padding.calculateBottomPadding() + Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineMedium, color = C.Text, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Space.xxs))
            Text(
                "Version ${BuildConfig.VERSION_NAME} · build ${BuildConfig.VERSION_CODE}" + if (BuildConfig.IS_TEST) " · Hobbies Test" else "",
                style = MaterialTheme.typography.bodyMedium, color = C.Muted,
            )
        }

        if (!notifOk) item {
            HCard {
                SettingRow("Allow notifications", "Needed for car time, bedtime reminders, the session timer and achievements.", icon = Icons.Outlined.NotificationsActive, tint = C.Amber) {
                    TextAction("Allow", { if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) })
                }
            }
        }
        if (crashed) item {
            HCard {
                SettingRow("Something went wrong earlier", "A short report is waiting in About & diagnostics.", onClick = { onOpen(SettingsPage.ABOUT) }) {
                    StatusPill("Report", Status.WARN)
                }
            }
        }

        val groups = settingsGroups(ctx, s, cloud.isTestServer, session.signedIn, releases)
        groups.forEach { (label, pages) ->
            item { Spacer(Modifier.height(Space.xs)); GroupLabel(label) }
            item {
                HCard(padding = PaddingValues(Space.xxs)) {
                    pages.forEachIndexed { i, (page, summary) ->
                        if (i > 0) CardDivider(Modifier.padding(horizontal = Space.s))
                        NavRow(page.icon, page.tint, page.title, summary) {
                            // P4-13b review B-7 / round 2 B-N1: a fresh Workshop visit shows no message from an earlier one.
                            if (page == SettingsPage.WORKSHOP) WorkshopState.message = null
                            onOpen(page)
                        }
                    }
                }
            }
        }
    }
}

/** The Settings categories in their four groups with a live summary each (shared by the current look and Settings L). */
internal fun settingsGroups(
    ctx: android.content.Context, s: Settings, isTestServer: Boolean, signedIn: Boolean, releases: com.hobbies.tracker.data.ReleaseFile?,
): List<Pair<String, List<Pair<SettingsPage, String>>>> {
    val bedtime = if (s.bedtimeEnabled) "Reminder %02d:%02d · %d episode%s".format(s.bedtimeHour, s.bedtimeMinute, s.bedtimeEpisodes, if (s.bedtimeEpisodes == 1) "" else "s") else "Reminder off · ${s.bedtimeEpisodes} episodes"
    return listOf(
        "You" to listOf(
            SettingsPage.PROFILE to when {
                isTestServer -> "Isolated test server"
                signedIn -> "Signed in · sync, web version and Claude"
                else -> "Not signed in · sync, web version and Claude"
            },
            SettingsPage.APPEARANCE to appearanceSummary(s.ui),
            SettingsPage.HOME to homeSummary(s.ui),
            SettingsPage.HABITS to "Private habits, only on this phone",
            SettingsPage.GOALS to "${s.dailyGoal} moments a day · streak freeze ${if (s.streakFreeze) "on" else "off"} · weekly recap ${if (s.weeklyRecap) "on" else "off"}",
        ),
        "Moments" to listOf(
            SettingsPage.CAR to ((if (s.carBtAddress != null) "Car is set" else "No car chosen yet") + " · open Listen ${if (s.autoOpenListen) "on" else "off"}"),
            SettingsPage.BEDTIME to bedtime,
            SettingsPage.SCROLL to (if (ScrollCatcherService.isEnabled(ctx)) "On" else "Off") + " · Shorts blocker ${if (s.shortsBlock) "on" else "off"}",
            SettingsPage.NOTIFICATIONS to releasesSummary(releases),
        ),
        "Apps" to listOf(
            SettingsPage.APPS to "Listen, Mihon, Nuvio, AniList, Trakt, Steam, PlayStation, game info",
            SettingsPage.WIDGETS to "Home screen widgets, shortcuts and the +1 tile",
        ),
        "Data" to listOfNotNull(
            // P4-13b (D160): only where the generation queue exists (Hobbies Test today).
            (SettingsPage.WORKSHOP to "Personal pictures for what you earned").takeIf { com.hobbies.tracker.generation.Generation.enabled },
            SettingsPage.CARD_PACKS to "Your own card sets from a pack file",
            SettingsPage.HISTORY to "Goodreads, MyAnimeList, Steam; your history as a file",
            SettingsPage.BACKUP to if (s.lastBackupAt > 0) "Last checked copy " + java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(s.lastBackupAt)) else "Backups, history and restore",
            SettingsPage.ABOUT to if (BuildConfig.IS_TEST) "Version, crash reports, design system" else "Version, updates and crash reports",
        ),
    )
}

/** One Settings category on its own page. */
@SuppressLint("MissingPermission")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPageScreen(page: SettingsPage, state: AppState, onBack: () -> Unit, onOpen: (SettingsPage) -> Unit, onReleases: () -> Unit = {}, onHabits: () -> Unit = {}, onMuseum: () -> Unit = {}) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val s by repo.prefs.flow.collectAsState(initial = Settings())
    val scope = rememberCoroutineScope()
    var btList by remember { mutableStateOf<List<BtDevice>?>(null) }
    var showTime by remember { mutableStateOf(false) }

    fun loadDevices() {
        val bm = ctx.getSystemService(BluetoothManager::class.java)
        btList = runCatching { bm?.adapter?.bondedDevices?.map { BtDevice(it.name ?: it.address, it.address) }?.sortedBy { it.name } }.getOrNull() ?: emptyList()
    }
    val btPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) loadDevices() else state.toast("Bluetooth permission is needed to spot your car")
    }

    // P7-09 PRIV-4: the private habits page (prayer place and times, reminders, gym spots) and the test-only private box page
    // stay out of screenshots and Recents. Page level, so scrolling never drops the flag.
    if (page == SettingsPage.HABITS || page == SettingsPage.PRIVATE_BOX) com.hobbies.tracker.ui.components.SecureWindow()
    // A page that is one card: its top bar is the title, so the card doesn't repeat it.
    CompositionLocalProvider(LocalCardTitles provides false) {
        PageScaffold(page.title, onBack) {
            when (page) {
                SettingsPage.PROFILE -> item { CloudSection(state) }

                SettingsPage.APPEARANCE -> appearanceItems()

                SettingsPage.HOME -> homeItems()

                SettingsPage.GOALS -> item {
                    HCard {
                        StepperRow("Moments per day", "How many different hobby moments count as a good day.", s.dailyGoal, "moments per day",
                            onMinus = { scope.launch { repo.prefs.setGoal(s.dailyGoal - 1) } }, onPlus = { scope.launch { repo.prefs.setGoal(s.dailyGoal + 1) } })
                        CardDivider()
                        SwitchRow("Streak freeze ❄️", "One missed day a week won't break your streak.", s.streakFreeze) { scope.launch { repo.prefs.setStreakFreeze(it) } }
                        CozySwitch()
                        SwitchRow("Weekly recap 🗓️", "Sunday at 19:00: your week, best moment, highlights and an optional small goal. Silent at night and while driving.", s.weeklyRecap) { scope.launch { repo.prefs.setWeeklyRecap(it) } }
                    }
                }

                SettingsPage.CAR -> item {
                    HCard {
                        SettingRow("Car Bluetooth", s.carBtName?.let { "Connected to $it → audiobook notification" } ?: "Pick your car so the app knows when you start driving.") {
                            TextAction(if (s.carBtName == null) "Choose" else "Change", {
                                if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                                    btPerm.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                else loadDevices()
                            })
                        }
                        CardDivider()
                        SwitchRow("Open Listen automatically", "When the car connects, jump straight into Listen. Needs the \"display over other apps\" permission.", s.autoOpenListen) { on ->
                            scope.launch {
                                repo.prefs.setAutoOpen(on)
                                if (on && !AndroidSettings.canDrawOverlays(ctx)) {
                                    ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                            }
                        }
                        SwitchRow("Ask after the drive", "When the car disconnects, offer to log the drive time (or +1 chapter).", s.driveEndPrompt) { scope.launch { repo.prefs.setDriveEnd(it) } }
                    }
                }

                SettingsPage.BEDTIME -> item {
                    HCard {
                        SwitchRow("Bedtime reminder", "A gentle nudge with your current episode.", s.bedtimeEnabled) { on ->
                            scope.launch { repo.prefs.setBedtime(on, s.bedtimeHour, s.bedtimeMinute); Bedtime.schedule(ctx) }
                        }
                        SettingRow("Reminder time", "%02d:%02d".format(s.bedtimeHour, s.bedtimeMinute)) { TextAction("Change", { showTime = true }) }
                        CardDivider()
                        BedtimeExtras(s)
                    }
                }

                SettingsPage.SCROLL -> item { ScrollCatcherSection(s, state) }

                SettingsPage.NOTIFICATIONS -> {
                    item { ReleaseSettingsCard(state, onOpenReleases = onReleases) }
                    // P7-02 (D274 A): rituals are off until the owner makes one.
                    item { HCard(padding = PaddingValues(Space.xxs)) { NavRow(SettingsPage.RITUALS.icon, SettingsPage.RITUALS.tint, "Rituals", "Gentle nudges you choose yourself: at most one a day, off until you make one") { onOpen(SettingsPage.RITUALS) } } }
                }

                SettingsPage.APPS -> {
                    item { ConnectedOverview(s) }
                    item { AppsCard(s, state) }
                    item { CompositionLocalProvider(LocalCardTitles provides true) { AppLinksSection(s, state) } }
                    item { GameInfoCard(s, state) }
                }

                SettingsPage.WIDGETS -> {
                    item { WidgetsCard() }
                    // P7-07 (D462): each placed widget's own look.
                    item { com.hobbies.tracker.widget.PlacedWidgetLooks() }
                    // P7-07 proof: the lab previews (Hobbies Test only; the live widgets are unchanged).
                    if (BuildConfig.IS_TEST) item {
                        HCard(padding = PaddingValues(Space.xxs)) {
                            NavRow(SettingsPage.WIDGET_LAB.icon, SettingsPage.WIDGET_LAB.tint, "Widget lab", "Every widget look side by side, and the hero scene by time of day (Hobbies Test only)") { onOpen(SettingsPage.WIDGET_LAB) }
                        }
                    }
                }

                SettingsPage.BACKUP -> {
                    item { BackupSection(state, s) }
                    // P4-12b (D159): the private box page, Hobbies Test only until a private feature exists (P4-15).
                    if (BuildConfig.IS_TEST) item {
                        HCard(padding = PaddingValues(Space.xxs)) {
                            NavRow(SettingsPage.PRIVATE_BOX.icon, SettingsPage.PRIVATE_BOX.tint, "Private box (test)", "P4-12b encrypted private copies and the recovery code (Hobbies Test only)") { onOpen(SettingsPage.PRIVATE_BOX) }
                        }
                    }
                }

                SettingsPage.ABOUT -> {
                    item { VersionCard() }
                    // P6-02b: the readers, once the story is on (it can only be switched on in Hobbies Test today).
                    if (BuildConfig.IS_TEST || com.hobbies.tracker.story.Story.exists(ctx)) item {
                        HCard(padding = PaddingValues(Space.xxs)) {
                            NavRow(SettingsPage.STORY.icon, SettingsPage.STORY.tint, "Story", "Read your chapters as text or panels") { onOpen(SettingsPage.STORY) }
                        }
                    }
                    if (BuildConfig.IS_TEST) item {
                        HCard(padding = PaddingValues(Space.xxs)) {
                            NavRow(SettingsPage.DESIGN.icon, SettingsPage.DESIGN.tint, "Design system", "Every shared color, text style and control (Hobbies Test only)") { onOpen(SettingsPage.DESIGN) }
                            NavRow(SettingsPage.ART_LAB.icon, SettingsPage.ART_LAB.tint, "Art lab", "P4-10 AI art test pictures (Hobbies Test only)") { onOpen(SettingsPage.ART_LAB) }
                            NavRow(SettingsPage.PICTURES.icon, SettingsPage.PICTURES.tint, "Picture library", "P4-11 permanent offline pictures (Hobbies Test only)") { onOpen(SettingsPage.PICTURES) }
                            NavRow(SettingsPage.GEN_QUEUE.icon, SettingsPage.GEN_QUEUE.tint, "Generation queue", "P4-13 picture jobs on the free mock (Hobbies Test only)") { onOpen(SettingsPage.GEN_QUEUE) }
                            NavRow(Icons.Outlined.EmojiEvents, C.Amber, "Museum", "P6-08 trophies, journal, galleries, codex and collections (Hobbies Test only until the switch-on, read-only)") { onMuseum() }
                            NavRow(SettingsPage.VILLAGE.icon, SettingsPage.VILLAGE.tint, "Village test", "P6-05p walkable village look (Hobbies Test only)") { onOpen(SettingsPage.VILLAGE) }
                            NavRow(SettingsPage.CINEMA.icon, SettingsPage.CINEMA.tint, "Cinematic proof", "P6-02/03 scenes, vault reveal and readers (Hobbies Test only)") { onOpen(SettingsPage.CINEMA) }
                            NavRow(SettingsPage.STORY_ENGINE.icon, SettingsPage.STORY_ENGINE.tint, "Story engine proof", "P6-01 plan, write (mock), finish, read (Hobbies Test only)") { onOpen(SettingsPage.STORY_ENGINE) }
                            NavRow(SettingsPage.CHARACTERS.icon, SettingsPage.CHARACTERS.tint, "Characters proof", "P6-04 local talk, questions and memories (Hobbies Test only)") { onOpen(SettingsPage.CHARACTERS) }
                            NavRow(SettingsPage.REGIONS.icon, SettingsPage.REGIONS.tint, "Regions proof", "P6-06 world map, locked places, walking, NPC cards (Hobbies Test only)") { onOpen(SettingsPage.REGIONS) }
                            NavRow(SettingsPage.PAID_PREVIEW.icon, SettingsPage.PAID_PREVIEW.tint, "Paid pictures preview", "Bosses, companions and wardrobe from a checked pack (Hobbies Test only)") { onOpen(SettingsPage.PAID_PREVIEW) }
                            NavRow(SettingsPage.SANCTUARY.icon, SettingsPage.SANCTUARY.tint, "Sanctuary test", "P6-07p sanctuary, memorial and expedition grounds (Hobbies Test only)") { onOpen(SettingsPage.SANCTUARY) }
                        }
                    }
                }

                SettingsPage.DESIGN -> if (BuildConfig.IS_TEST) designSystemItems() else Unit  // never drawn in the real app (D52)
                SettingsPage.ART_LAB -> if (BuildConfig.IS_TEST) artLabItems() else Unit  // P4-10: never drawn in the real app
                SettingsPage.WIDGET_LAB -> if (BuildConfig.IS_TEST) widgetLabItems() else Unit  // P7-07 proof: never drawn in the real app
                SettingsPage.PICTURES -> if (BuildConfig.IS_TEST) pictureLibraryItems() else Unit  // P4-11: never drawn in the real app
                SettingsPage.GEN_QUEUE -> if (BuildConfig.IS_TEST) generationQueueItems() else Unit  // P4-13a: never drawn in the real app
                SettingsPage.WORKSHOP -> aiWorkshopItems()  // P4-13b: draws nothing where the queue doesn't exist
                SettingsPage.PRIVATE_BOX -> if (BuildConfig.IS_TEST) privateBoxItems() else Unit  // P4-12b test page: never drawn in the real app
                SettingsPage.VILLAGE -> if (BuildConfig.IS_TEST) villageProofItems() else Unit  // P6-05p: never drawn in the real app
                SettingsPage.CINEMA -> if (BuildConfig.IS_TEST) cinematicProofItems() else Unit  // P6-02/03 proof: never drawn in the real app
                SettingsPage.STORY_ENGINE -> if (BuildConfig.IS_TEST) storyEngineProofItems() else Unit  // P6-01 proof: never drawn in the real app
                SettingsPage.CHARACTERS -> if (BuildConfig.IS_TEST) charactersProofItems() else Unit  // P6-04 proof: never drawn in the real app
                SettingsPage.REGIONS -> if (BuildConfig.IS_TEST) regionsProofItems() else Unit  // P6-06 proof: never drawn in the real app
                SettingsPage.PAID_PREVIEW -> if (BuildConfig.IS_TEST) paidPreviewItems() else Unit  // D375 preview: never drawn in the real app
                SettingsPage.SANCTUARY -> if (BuildConfig.IS_TEST) sanctuaryProofItems() else Unit  // P6-07p: never drawn in the real app
                SettingsPage.HISTORY -> historyImportItems()  // P7-08: Settings › Data › Import & export history
                SettingsPage.HABITS -> habitSettingsItems(onHabits)  // P4-15: the real app's private box card lives here
                SettingsPage.CARD_PACKS -> cardPackItems()  // P5-14b
                SettingsPage.RITUALS -> ritualsItems()  // P7-02: Settings › Notifications › Rituals
                SettingsPage.STORY -> storyReaderItems()  // P6-02b: the readers (empty "not started" card while the story is off)
            }
        }
    }

    // P6-02/03 proof (review F1): the full-screen views and the picture cache belong to the page, not to a list item
    // that scrolls away. Hobbies Test only.
    if (page == SettingsPage.CINEMA && BuildConfig.IS_TEST) CinematicProofPage()

    btList?.let { list ->
        AlertDialog(
            onDismissRequest = { btList = null },
            title = { Text("Which one is your car?") },
            text = {
                Column {
                    if (list.isEmpty()) Text("No paired Bluetooth devices found. Pair your phone with the car first.")
                    list.forEach { d ->
                        Text(d.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                            scope.launch { repo.prefs.setCar(d.address, d.name) }; btList = null
                        }.padding(vertical = 12.dp), color = C.Text)
                    }
                    if (s.carBtAddress != null) Text("Forget car", style = MaterialTheme.typography.bodyLarge, color = C.Rose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                        scope.launch { repo.prefs.setCar(null, null) }; btList = null
                    }.padding(vertical = 12.dp))
                }
            },
            confirmButton = { TextButton(onClick = { btList = null }) { Text("Close") } },
            containerColor = C.Surface2,
        )
    }

    if (showTime) {
        val tp = rememberTimePickerState(s.bedtimeHour, s.bedtimeMinute, true)
        AlertDialog(
            onDismissRequest = { showTime = false },
            title = { Text("Bedtime reminder") },
            text = { TimePicker(tp) },
            confirmButton = { TextButton(onClick = {
                showTime = false
                scope.launch { repo.prefs.setBedtime(true, tp.hour, tp.minute); Bedtime.schedule(ctx); state.toast("Reminder at %02d:%02d".format(tp.hour, tp.minute)) }
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("Cancel") } },
            containerColor = C.Surface2,
        )
    }
}

/** Listen, Mihon and Nuvio: are they installed, open them, and the package names for forks. */
@Composable
private fun AppsCard(s: Settings, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var listen by remember(s.listenPackage) { mutableStateOf(s.listenPackage) }
    var mihon by remember(s.mihonPackage) { mutableStateOf(s.mihonPackage) }
    HCard {
        CardTitle("Your apps", "Hobbies opens these for you.")
        SettingRow("Listen Audiobook Player", if (Launcher.isInstalled(ctx, s.listenPackage)) "Installed ✓" else "Not found. Tap Open to get it from the Play Store.") {
            TextAction("Open", { Launcher.open(ctx, s.listenPackage) })
        }
        SettingRow("Mihon", if (Launcher.isInstalled(ctx, s.mihonPackage)) "Installed ✓" else "Not found. If you use a Mihon fork, put its package name below.") {
            TextAction("Open", { Launcher.open(ctx, s.mihonPackage) })
        }
        SettingRow("Nuvio", if (AppLinks.nuvioPackage(ctx) != null) "Installed ✓ The bedtime button opens your show's page." else "Not found. Tap Get for its download page.") {
            TextAction(if (AppLinks.nuvioPackage(ctx) != null) "Open" else "Get", { scope.launch { AppLinks.openNuvio(ctx, null) } })
        }
        CardDivider()
        // Restyle (D907): in a new skin the package names (only for forks) open on tap.
        var names by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        val folded = com.hobbies.tracker.ui.components.LocalMythicFrame.current && !names && listen == s.listenPackage && mihon == s.mihonPackage
        if (folded) { TextAction("Package names (for forks)", { names = true }); return@HCard }
        Field(listen, { listen = it }, "Listen package name")
        Spacer(Modifier.height(Space.xs))
        Field(mihon, { mihon = it }, "Mihon package name")
        if (listen != s.listenPackage || mihon != s.mihonPackage) {
            Spacer(Modifier.height(Space.xs))
            PrimaryButton("Save app names", { scope.launch { ctx.repo.prefs.setPackages(listen, mihon); state.toast("Saved") } })
        }
    }
}

/**
 * The optional RAWG key for better game info. B05a: kept with the other secrets (never in a backup), shown as dots.
 * P4-04 (D111, D114): RAWG and IGDB are two service cards; IGDB gets "Check key" (one token request; the answer says only
 * whether Twitch accepted it, never the key).
 */
@Composable
private fun GameInfoCard(s: Settings, state: AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sec by ctx.repo.prefs.secrets.flow.collectAsState(initial = com.hobbies.tracker.data.SecretValues())
    val input = connectedInput(s, sec, false)
    var key by remember(sec.rawgKey) { mutableStateOf(sec.rawgKey) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.cards)) {
        ServiceCard(ConnectedApps.Service.RAWG, ConnectedApps.state(ConnectedApps.Service.RAWG, input), null) {
            Note("Game covers come from Steam and Wikipedia for free. For even better game info:\n1. Make a free account at rawg.io and open rawg.io/apidocs.\n2. Copy your API key.\n3. Paste it here and tap Save key.")
            Spacer(Modifier.height(Space.xs))
            Field(key, { key = it }, "RAWG key", secret = true)
            if (key != sec.rawgKey) {
                Spacer(Modifier.height(Space.xs))
                PrimaryButton("Save key", { scope.launch { ctx.repo.prefs.setRawg(key); state.toast("Saved") } })
            }
        }
        // B20: game lengths. IGDB "time to beat" is the only official source of real game lengths (HowLongToBeat has no API).
        var igId by remember(sec.igdbId) { mutableStateOf(sec.igdbId) }
        var igSecret by remember(sec.igdbSecret) { mutableStateOf(sec.igdbSecret) }
        var checking by remember { mutableStateOf(false) }
        var checkResult by remember(sec.igdbId, sec.igdbSecret) { mutableStateOf<String?>(null) }
        ServiceCard(ConnectedApps.Service.IGDB, ConnectedApps.state(ConnectedApps.Service.IGDB, input), null) {
            Note("1. Make a free app at dev.twitch.tv/console (category: Application Integration).\n2. Copy its Client ID and make a Client Secret.\n3. Paste both here, tap Save IGDB key, then Check key.\nWithout them you can still type a game's length yourself, and a RAWG key gives a rough average.")
            Spacer(Modifier.height(Space.xs))
            Field(igId, { igId = it }, "IGDB / Twitch Client ID", secret = true)
            Spacer(Modifier.height(Space.xs))
            Field(igSecret, { igSecret = it }, "IGDB / Twitch Client Secret", secret = true)
            if (igId != sec.igdbId || igSecret != sec.igdbSecret) {
                Spacer(Modifier.height(Space.xs))
                PrimaryButton("Save IGDB key", { scope.launch { ctx.repo.prefs.secrets.setIgdb(igId, igSecret); state.toast(if (igId.isBlank() || igSecret.isBlank()) "Removed" else "Saved") } })
            } else if (sec.igdbId.isNotBlank() && sec.igdbSecret.isNotBlank()) {
                TextAction(if (checking) "Checking…" else "Check key", {
                    checking = true
                    scope.launch {
                        val r = com.hobbies.tracker.net.Lengths(com.hobbies.tracker.net.HttpFetch)
                            .checkIgdb(com.hobbies.tracker.net.Lengths.Keys(igdbId = sec.igdbId, igdbSecret = sec.igdbSecret))
                        checkResult = r.text; checking = false
                    }
                }, enabled = !checking)
            }
            checkResult?.let { Note(it) }
        }
    }
}

/** How to add the four widgets, the shortcuts and the Quick Settings tile. */
@Composable
private fun WidgetsCard() {
    HCard {
        Note("Long-press your home screen › Widgets › Hobbies. The main ones:")
        listOf(
            "All moments" to "Every pick with its cover and a +1 button. Make it tall to see all six.",
            "Now" to "One big cover that follows your day.",
            "One moment" to "A small cover tile, like your manga next to the Mihon icon.",
            "Streak" to "Your goal ring, streak, tier and week.",
            "Hero scene" to "Only your painted hero scene, by time of day.",
        ).forEach { (t, d) -> SettingRow(t, d) }
        Note("Change a widget's look below, or long-press the widget and open its settings.")
        CardDivider()
        Note("Tap a cover to jump into Listen or Mihon. After a +1 the widget shows Undo for a few seconds.")
        Note("Long-press the Hobbies icon for shortcuts, and add the \"Hobbies +1\" tile to your Quick Settings (pull down twice › edit).")
        CardDivider()
        // B19: the "+" Quick add shortcut as its own home-screen icon (the launcher asks to confirm).
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Note("Quick add: share a link from Steam, YouTube, a store, Goodreads or AniList to Hobbies, or tap the + shortcut and type a title.")
        // P7-09 A11Y-9: the how-to stays on screen (a toast went away before it could be read or followed).
        var pinFailed by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
        SecondaryButton("Put a + Quick add icon on your home screen", onClick = {
            pinFailed = !com.hobbies.tracker.system.Shortcuts.pinQuickAdd(ctx)
        }, modifier = Modifier.fillMaxWidth())
        if (pinFailed) Note("Your launcher can't add it from here. Long-press the Hobbies icon and drag \"Quick add\" to your home screen.", color = C.Text)
    }
}

/** Old building blocks, kept so existing sections (Online profile, Backup, Scroll catcher, App links, Hero) use the design system. */
@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    val showTitle = LocalCardTitles.current
    HCard {
        if (showTitle) CardTitle(title)
        content()
    }
}

/** The app's version, with a button that opens the download link of the newest build, and the last crash report. */
@Composable
private fun VersionCard() = Column(verticalArrangement = Arrangement.spacedBy(Space.cards)) {
    val ctx = LocalContext.current
    HCard {
        SettingRow("Version ${BuildConfig.VERSION_NAME}", "Build ${BuildConfig.VERSION_CODE}") {
            // Hobbies Test never offers the real app's update (that APK is a different app).
            if (BuildConfig.IS_TEST) StatusPill("Test version", Status.INFO)
        }
        if (BuildConfig.IS_TEST) Note("Hobbies Test is a separate app: it never changes your real app or its data.")
        else PrimaryButton("Check for update", {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UPDATE_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }, Modifier.fillMaxWidth())
    }
    val report = remember { mutableStateOf(listOfNotNull(CrashLog.lastCrash(ctx)?.let { "Last crash:\n$it" }, CrashLog.lastError(ctx)?.let { "Last error:\n$it" }).joinToString("\n\n").ifBlank { null }) }
    HCard {
        CardTitle("Crash reports")
        val text = report.value
        if (text == null) {
            SettingRow("No problems noted", "If something goes wrong, a short report shows up here.") { StatusPill("All good", Status.OK) }
        } else {
            Note("This report is sent to your online profile, so Claude can read it and fix the problem.")
            Text(text.lineSequence().take(6).joinToString("\n"), color = C.Faint, style = MaterialTheme.typography.bodySmall, maxLines = 6)
            Row {
                TextAction("Copy", {
                    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("Hobbies crash", text))
                })
                TextAction("Clear", { CrashLog.clear(ctx); report.value = null })
            }
        }
    }
}

/** The newest build is always published here (see .github/workflows/build.yml). */
const val UPDATE_URL = "https://github.com/enmaar/hobbies-app/releases/download/latest/Hobbies.apk"

@Composable
internal fun Row2(title: String, subtitle: String?, trailing: @Composable () -> Unit) {
    SettingRow(title, subtitle) { trailing() }
}

@Composable
internal fun Toggle(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SwitchRow(title, subtitle, checked, onChange = onChange)
}

/**
 * P4-14b (D157, D158): Adventure is the default; Cozy makes quiet days work like break days (no HP or XP lost, no freeze
 * used, the streak keeps going), from today on. Switching it off counts from tomorrow. Nothing earlier changes.
 */
@Composable
private fun CozySwitch() {
    val ctx = LocalContext.current
    val st by ctx.rpgStore.state.collectAsState()
    val readOnly by ctx.rpgStore.readOnly.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val restoring by com.hobbies.tracker.backup.RestoreGuard.flow.collectAsState()
    val usable = !readOnly && !restoring && com.hobbies.tracker.rpg.Stable.canMark(st)
    val why = when {
        st.cls == null -> "Make your hero first."
        readOnly -> "Your hero lives on another phone; switch it there."
        restoring -> "A backup is being restored; try again in a moment."
        !usable -> "Your hero is still being set up; try again in a moment."
        else -> null
    }
    SwitchRow(
        "Cozy mode 🍵",
        listOfNotNull("Quiet days cost no HP or XP, use no freeze and keep your streak. Counts from today; off again from tomorrow.", why, note).joinToString(" "),
        com.hobbies.tracker.rpg.Stable.cozyNow(st),
        enabled = usable && !busy,
    ) { on ->
        busy = true
        ctx.appScope.launch {
            try { note = markNote(ctx.rpgStore.setCozy(on)) }
            catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                com.hobbies.tracker.system.CrashLog.error(ctx, "cozy switch", e); note = markNote(com.hobbies.tracker.rpg.RpgStore.MarkResult.FAILED)
            } finally { busy = false }
        }
    }
}
