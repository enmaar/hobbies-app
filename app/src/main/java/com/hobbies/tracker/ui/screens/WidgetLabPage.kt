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
import com.hobbies.tracker.widget.HeroSceneLabWidget
import com.hobbies.tracker.widget.HeroSceneLabWidgetReceiver
import com.hobbies.tracker.widget.StyleLabWidget
import com.hobbies.tracker.widget.StyleLabWidgetReceiver
import com.hobbies.tracker.widget.WidgetLab
import com.hobbies.tracker.widget.WidgetStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * P7-07 proof, Hobbies Test only (route "settings/widgetlab", refused in the real app): the app hosts its own lab widgets
 * ([StyleLabWidget], [HeroSceneLabWidget]) the way a launcher does, so the real Glance output of every look and size can be
 * seen side by side and screenshotted on the emulator. The owner can also add both lab widgets to the Hobbies Test home
 * screen. Nothing here is saved by the app (Glance keeps each lab widget's look in its own state; deleting the host removes it).
 */
object WidgetLabHost {
    /** This app's own widget host (a launcher uses its own number; this one only holds lab previews). */
    const val HOST_ID = 0x7077

    enum class Kind { STYLE, HERO }
    data class Slot(val key: String, val kind: Kind, val group: Int, val wDp: Int, val hDp: Int, val style: WidgetStyle? = null, val sky: String? = null)

    val GROUPS = listOf("Wide (4×2)", "Small (2×2)", "Hero scene")

    /** 4 looks × 2 sizes + the hero scene at four times of day: twelve previews. */
    val slots: List<Slot> =
        WidgetStyle.entries.map { Slot("wide-${it.key}", Kind.STYLE, 0, 300, 150, style = it) } +
            WidgetStyle.entries.map { Slot("small-${it.key}", Kind.STYLE, 1, 150, 150, style = it) } +
            WidgetLab.SKIES.map { Slot("hero-$it", Kind.HERO, 2, 340, 190, sky = it) }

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

    private fun provider(ctx: Context, k: Kind) = ComponentName(ctx, if (k == Kind.STYLE) StyleLabWidgetReceiver::class.java else HeroSceneLabWidgetReceiver::class.java)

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
        if (!WidgetLab.allowed) return false
        withContext(Dispatchers.Default) {
            runCatching {
                val app = ctx.applicationContext
                val awm = AppWidgetManager.getInstance(app)
                val h = host(app)
                val existing = h.appWidgetIds.sorted()
                val reuse = existing.size == slots.size && existing.zip(slots).all { (id, s) -> awm.getAppWidgetInfo(id)?.provider == provider(app, s.kind) }
                val list = if (reuse) existing else { h.deleteHost(); slots.map { h.allocateAppWidgetId() } }
                for ((id, s) in list.zip(slots)) {
                    if (!reuse && !awm.bindAppWidgetIdIfAllowed(id, provider(app, s.kind), options(s))) {
                        // Review F2/F4: keep this id alive for Android's permission screen (it binds it); the next set-up
                        // after the answer starts clean. Only "Always allow" lets all twelve previews bind.
                        consentSlot = id to provider(app, s.kind)
                        ids = emptyMap(); needsConsent = true; ready = false
                        return@runCatching false
                    }
                    awm.updateAppWidgetOptions(id, options(s))
                }
                val gm = GlanceAppWidgetManager(app)
                for ((id, s) in list.zip(slots)) {
                    val gid = gm.getGlanceIdBy(id)
                    updateAppWidgetState(app, gid) { p ->
                        s.style?.let { p[WidgetLab.STYLE] = it.key }
                        s.sky?.let { p[WidgetLab.SKY] = it }
                    }
                    if (s.kind == Kind.STYLE) StyleLabWidget().update(app, gid) else HeroSceneLabWidget().update(app, gid)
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
                p[WidgetLab.STYLE] ?: p[WidgetLab.SKY] ?: "-"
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
    if (!WidgetLab.allowed) return
    item(key = "p707-intro") {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { scope.launch { WidgetLabHost.setUp(ctx) } }
        SideEffect { WidgetLabHost.shown = true }
        LaunchedEffect(Unit) { WidgetLabHost.setUp(ctx) }
        HCard {
            CardTitle("Widget looks (P7-07 proof)", "Hobbies Test only. Real widgets, drawn here the way your home screen draws them.")
            ChoiceRow("Show", null, WidgetLabHost.GROUPS, WidgetLabHost.group) { WidgetLabHost.group = it }
            Note("Tap a widget's look chip to change only that widget. You can also add “Hobbies Test · Style lab” and “Hero scene lab” to your home screen.")
            if (WidgetLabHost.needsConsent) {
                Note("Android asks once: tick “Always allow”, otherwise only one preview can be shown.")
                // Asking for the one-time permission is the only way an app may host widgets.
                PrimaryButton("Allow widget previews", { WidgetLabHost.consentIntent()?.let { consent.launch(it) } }, Modifier.fillMaxWidth())
            }
        }
    }
    if (!WidgetLabHost.ready) return
    val shown = WidgetLabHost.slots.filter { it.group == WidgetLabHost.group }
    val rows = if (WidgetLabHost.group == 1) shown.chunked(2) else shown.map { listOf(it) }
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
