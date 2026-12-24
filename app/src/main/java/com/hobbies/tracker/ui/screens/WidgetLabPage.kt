package com.hobbies.tracker.ui.screens

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.datastore.preferences.core.Preferences
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.theme.Space
import com.hobbies.tracker.BuildConfig
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.hobbies.tracker.widget.HeroMiniWidget
import com.hobbies.tracker.widget.HeroMiniWidgetReceiver
import com.hobbies.tracker.widget.HeroSceneWidget
import com.hobbies.tracker.widget.MomentsListWidget
import com.hobbies.tracker.widget.MomentsListWidgetReceiver
import com.hobbies.tracker.widget.NowStripWidget
import com.hobbies.tracker.widget.NowStripWidgetReceiver
import com.hobbies.tracker.widget.QuickPlusWidget
import com.hobbies.tracker.widget.QuickPlusWidgetReceiver
import com.hobbies.tracker.widget.StreakMiniWidget
import com.hobbies.tracker.widget.StreakMiniWidgetReceiver
import com.hobbies.tracker.widget.HeroSceneWidgetReceiver
import com.hobbies.tracker.widget.HobbyWidget
import com.hobbies.tracker.widget.MomentWidget
import com.hobbies.tracker.widget.NowWidget
import com.hobbies.tracker.widget.StreakWidget
import com.hobbies.tracker.widget.WidgetKind
import com.hobbies.tracker.widget.WidgetLooks
import com.hobbies.tracker.widget.WidgetStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * P7-07, Hobbies Test only (route "settings/widgetlab", refused in the real app): the app hosts its own copies of the
 * REAL widgets (Now, One moment, Streak, All moments in each look they offer, and the hero scene at four times of day) the
 * way a launcher does, so the real Glance output can be seen side by side and screenshotted on the emulator. Each preview
 * carries a "lab" mark in its own Glance state (the only place a stand-in cover is allowed); the Settings look list leaves
 * these previews out. Nothing here is saved by the app (deleting the host removes them).
 */
object WidgetLabHost {
    /** This app's own widget host (a launcher uses its own number; this one only holds lab previews). */
    const val HOST_ID = WidgetLooks.LAB_HOST_ID

    /** [kind] null = the hero scene, or with [compact] one of the compact widgets (D955: no looks). */
    data class Slot(
        val key: String, val kind: WidgetKind?, val group: Int, val wDp: Int, val hDp: Int, val style: WidgetStyle? = null, val sky: String? = null,
        val compact: Class<out GlanceAppWidgetReceiver>? = null, val make: (() -> GlanceAppWidget)? = null,
    )

    val GROUPS = listOf("Now", "Tiles", "Streak + list", "Hero scene", "Compact")

    /** D955: the five compact widgets, each once, at their real smallest size (one cell = 57 dp; review A F2). */
    private val compactSlots = listOf(
        Slot("compact-now", null, 4, 300, 57, compact = NowStripWidgetReceiver::class.java, make = { NowStripWidget() }),
        Slot("compact-all", null, 4, 300, 120, compact = MomentsListWidgetReceiver::class.java, make = { MomentsListWidget() }),
        Slot("compact-plus", null, 4, 57, 57, compact = QuickPlusWidgetReceiver::class.java, make = { QuickPlusWidget() }),
        Slot("compact-streak", null, 4, 150, 57, compact = StreakMiniWidgetReceiver::class.java, make = { StreakMiniWidget() }),
        Slot("compact-hero", null, 4, 150, 57, compact = HeroMiniWidgetReceiver::class.java, make = { HeroMiniWidget() }),
    )

    /** Every look each widget offers (D462) + the hero scene at four times of day + the five compact widgets: twenty-two previews. */
    val slots: List<Slot> =
        WidgetKind.NOW.looks.map { Slot("now-${it.key}", WidgetKind.NOW, 0, 300, 150, style = it) } +
            WidgetKind.MOMENT.looks.map { Slot("moment-${it.key}", WidgetKind.MOMENT, 1, 150, 150, style = it) } +
            WidgetKind.STREAK.looks.map { Slot("streak-${it.key}", WidgetKind.STREAK, 2, 300, 70, style = it) } +
            WidgetKind.ALL.looks.map { Slot("all-${it.key}", WidgetKind.ALL, 2, 300, 250, style = it) } +
            HeroSceneWidget.SKIES.map { Slot("hero-$it", null, 3, 340, 190, sky = it) } +
            compactSlots

    var group by mutableIntStateOf(0)
    var needsConsent by mutableStateOf(false)
    var ready by mutableStateOf(false)
    @Volatile var ids: Map<String, Int> = emptyMap()
    @Volatile var shown = false
    @Volatile var setUps = 0
    @Volatile var lastError = "none"

    private var host: AppWidgetHost? = null

    /** RemoteViews each hosted preview really received (proves a repaint, not only a state change; review F1). */
    val hostUpdates = java.util.concurrent.ConcurrentHashMap<Int, Int>()

    private class LabHost(c: Context) : AppWidgetHost(c, HOST_ID) {
        override fun onCreateView(context: Context, appWidgetId: Int, appWidget: android.appwidget.AppWidgetProviderInfo?): AppWidgetHostView = LabView(context)
    }

    private class LabView(c: Context) : AppWidgetHostView(c) {
        override fun updateAppWidget(remoteViews: android.widget.RemoteViews?) {
            super.updateAppWidget(remoteViews)
            if (remoteViews != null) hostUpdates.merge(appWidgetId, 1, Int::plus)
        }
    }
    private val lock = Mutex()

    fun host(ctx: Context): AppWidgetHost = host ?: LabHost(ctx.applicationContext).also { host = it }

    private fun provider(ctx: Context, s: Slot) = ComponentName(ctx, s.compact ?: s.kind?.let { WidgetLooks.receiverOf(it) } ?: HeroSceneWidgetReceiver::class.java)

    private fun options(s: Slot) = Bundle().apply {
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, s.wDp); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, s.wDp)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, s.hDp); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, s.hDp)
        if (Build.VERSION.SDK_INT >= 31) putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(s.wDp.toFloat(), s.hDp.toFloat())))
    }

    /** The first slot whose widget could not be bound (Android asks the owner once: "Always allow"). */
    var consentSlot: Pair<Int, ComponentName>? = null

    /**
     * Binds the twelve previews (reusing them when they are all still there) and gives each its look or time of day.
     * False when Android needs the owner's one-time permission first ([needsConsent]).
     */
    suspend fun setUp(ctx: Context): Boolean = lock.withLock {
        if (!BuildConfig.IS_TEST) return false
        withContext(Dispatchers.Default) {
            runCatching {
                val app = ctx.applicationContext
                val awm = AppWidgetManager.getInstance(app)
                val h = host(app)
                val existing = h.appWidgetIds.sorted()
                val reuse = existing.size == slots.size && existing.zip(slots).all { (id, s) -> awm.getAppWidgetInfo(id)?.provider == provider(app, s) }
                val list = if (reuse) existing else { h.deleteHost(); slots.map { h.allocateAppWidgetId() } }
                for ((id, s) in list.zip(slots)) {
                    if (!reuse && !awm.bindAppWidgetIdIfAllowed(id, provider(app, s), options(s))) {
                        // Review F2/F4: keep this id alive for Android's permission screen (it binds it); the next set-up
                        // after the answer starts clean. Only "Always allow" lets all twelve previews bind.
                        consentSlot = id to provider(app, s)
                        ids = emptyMap(); needsConsent = true; ready = false
                        return@runCatching false
                    }
                    awm.updateAppWidgetOptions(id, options(s))
                }
                val gm = GlanceAppWidgetManager(app)
                for ((id, s) in list.zip(slots)) {
                    val gid = gm.getGlanceIdBy(id)
                    updateAppWidgetState(app, gid) { p ->
                        p[WidgetLooks.LAB] = true
                        s.style?.let { p[WidgetLooks.KEY] = it.key }
                        s.sky?.let { p[WidgetLooks.SKY] = it }
                    }
                    (s.make?.invoke() ?: when (s.kind) {
                        WidgetKind.NOW -> NowWidget(); WidgetKind.MOMENT -> MomentWidget(); WidgetKind.STREAK -> StreakWidget()
                        WidgetKind.ALL -> HobbyWidget(); null -> HeroSceneWidget()
                    }).update(app, gid)
                }
                // Review F1: (re)start listening after every set-up: deleteHost() drops the host's callbacks on the system
                // side, so a listener started before it would never hear the previews again. Kept running while Hobbies
                // Test runs (a scrolled-away card must not stop the updates).
                withContext(Dispatchers.Main) { h.startListening() }
                ids = slots.map { it.key }.zip(list).toMap()
                needsConsent = false; ready = true; setUps++
                true
            }.getOrElse { e -> lastError = e.javaClass.simpleName + ": " + (e.message ?: ""); false }
        }
    }

    /** Each preview's saved look or time of day, read back from Glance's per-widget state (proves D282: per instance). */
    suspend fun states(ctx: Context): Map<String, String> {
        val app = ctx.applicationContext
        val gm = GlanceAppWidgetManager(app)
        return ids.mapValues { (_, id) ->
            runCatching {
                val p: Preferences = getAppWidgetState(app, PreferencesGlanceStateDefinition, gm.getGlanceIdBy(id))
                p[WidgetLooks.KEY] ?: p[WidgetLooks.SKY] ?: "-"
            }.getOrElse { "error" }
        }
    }

    /** Review F3: built on the application context, so the host's listener map never keeps a closed screen alive. */
    fun view(ctx: Context, id: Int): AppWidgetHostView {
        val app = ctx.applicationContext
        return host(app).createView(app, id, AppWidgetManager.getInstance(app).getAppWidgetInfo(id)).apply { setPadding(0, 0, 0, 0) }
    }

    fun consentIntent(): Intent? = consentSlot?.let { (id, p) ->
        Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, p)
    }
}

fun LazyListScope.widgetLabItems() {
    if (!BuildConfig.IS_TEST) return
    item(key = "p707-intro") {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { scope.launch { WidgetLabHost.setUp(ctx) } }
        SideEffect { WidgetLabHost.shown = true }
        LaunchedEffect(Unit) { WidgetLabHost.setUp(ctx) }
        HCard {
            CardTitle("Widget looks (P7-07)", "Hobbies Test only. The real widgets in every look, drawn here the way your home screen draws them.")
            ChoiceRow("Show", null, WidgetLabHost.GROUPS, WidgetLabHost.group) { WidgetLabHost.group = it }
            Note("A title without a cover gets a stand-in painting here, marked “sample art”. Home-screen widgets never do.")
            if (WidgetLabHost.needsConsent) {
                Note("Android asks once: tick “Always allow”, otherwise only one preview can be shown.")
                // Asking for the one-time permission is the only way an app may host widgets.
                PrimaryButton("Allow widget previews", { WidgetLabHost.consentIntent()?.let { consent.launch(it) } }, Modifier.fillMaxWidth())
            }
        }
    }
    if (!WidgetLabHost.ready) return
    val shown = WidgetLabHost.slots.filter { it.group == WidgetLabHost.group }
    // Small (≤ 150 dp wide) previews sit two in a row.
    val rows = shown.groupBy { it.wDp <= 150 }.flatMap { (small, l) -> if (small) l.chunked(2) else l.map { listOf(it) } }
    rows.forEach { row ->
        item(key = "p707-" + row.joinToString { it.key }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m, androidx.compose.ui.Alignment.CenterHorizontally)) {
                row.forEach { s ->
                    val id = WidgetLabHost.ids[s.key] ?: return@forEach
                    AndroidView(factory = { c -> WidgetLabHost.view(c, id) }, modifier = Modifier.size(s.wDp.dp, s.hDp.dp))
                }
            }
        }
    }
}
