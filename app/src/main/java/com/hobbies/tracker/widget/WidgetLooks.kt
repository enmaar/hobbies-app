package com.hobbies.tracker.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Moment
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * P7-07 (D282, D283, D462): each widget's look. The look lives in Glance's own per-widget state (D282): it is never in a
 * Hobbies backup, the save or the online profile, and a widget removed from the home screen takes its look with it.
 * Android's own device backup copies Glance's files with the rest of `datastore/` (review F4/F5); that is harmless: a
 * restored phone gives widgets new ids, and an unknown or stale look falls back to Cozy dark. Nothing new is saved by the app. The app-wide default for new widgets stays Cozy dark (D283) until P7-08's backup bump.
 *
 * Reader only: no network, no picture generation (AM-02), no reward, sync or ID change.
 */
object WidgetLooks {
    /** Per widget instance (Glance state). Missing = Cozy dark. */
    val KEY = stringPreferencesKey("look")

    /** Hobbies Test only: set on the previews the Widget lab hosts (never on a home-screen widget). */
    val LAB = booleanPreferencesKey("lab_preview")
    /** Hobbies Test only, hero scene previews: "dawn" | "day" | "dusk" | "night"; empty = follow the clock. */
    val SKY = stringPreferencesKey("lab_sky")

    fun receiverOf(kind: WidgetKind): Class<*> = when (kind) {
        WidgetKind.NOW -> NowWidgetReceiver::class.java
        WidgetKind.MOMENT -> MomentWidgetReceiver::class.java
        WidgetKind.ALL -> HobbyWidgetReceiver::class.java
        WidgetKind.STREAK -> StreakWidgetReceiver::class.java
    }

    private fun widgetOf(kind: WidgetKind): GlanceAppWidget = when (kind) {
        WidgetKind.NOW -> NowWidget()
        WidgetKind.MOMENT -> MomentWidget()
        WidgetKind.ALL -> HobbyWidget()
        WidgetKind.STREAK -> StreakWidget()
    }

    /** Which kind of widget an id is (null: another widget, or gone). */
    fun kindOf(c: Context, appWidgetId: Int): WidgetKind? {
        val cls = runCatching { AppWidgetManager.getInstance(c).getAppWidgetInfo(appWidgetId)?.provider?.className }.getOrNull() ?: return null
        return WidgetKind.entries.firstOrNull { receiverOf(it).name == cls }
    }

    /** The look a widget asked for (its own state); the default when none or unknown. */
    suspend fun get(c: Context, appWidgetId: Int): WidgetStyle = runCatching {
        val gid = GlanceAppWidgetManager(c).getGlanceIdBy(appWidgetId)
        WidgetStyle.of(getAppWidgetState(c, PreferencesGlanceStateDefinition, gid)[KEY])
    }.getOrDefault(WidgetStyle.DEFAULT)

    /**
     * Gives one widget a look and redraws only that widget (D282: other widgets keep theirs). A look the widget doesn't
     * offer is refused (false), never stored.
     */
    suspend fun set(c: Context, appWidgetId: Int, look: WidgetStyle): Boolean {
        val app = c.applicationContext
        val kind = kindOf(app, appWidgetId) ?: return false
        if (look !in kind.looks) return false
        return runCatching {
            val gid = GlanceAppWidgetManager(app).getGlanceIdBy(appWidgetId)
            updateAppWidgetState(app, gid) { it[KEY] = look.key }
            widgetOf(kind).update(app, gid)
            true
        }.getOrDefault(false)
    }

    /** Redraws one widget (the look picker closing without a pick: Android 8–11 wait for the first update, review F6). */
    suspend fun refresh(c: Context, appWidgetId: Int) {
        val app = c.applicationContext
        val kind = kindOf(app, appWidgetId) ?: return
        runCatching { widgetOf(kind).update(app, GlanceAppWidgetManager(app).getGlanceIdBy(appWidgetId)) }
    }

    /** The widgets on the home screen that have looks (Settings › Widgets), without the Widget lab's own previews. */
    suspend fun placed(c: Context): List<Triple<Int, WidgetKind, WidgetStyle>> {
        val app = c.applicationContext
        val gm = GlanceAppWidgetManager(app)
        val lab = labIds(app)
        return WidgetKind.entries.flatMap { kind ->
            val cls = when (kind) {
                WidgetKind.NOW -> NowWidget::class.java
                WidgetKind.MOMENT -> MomentWidget::class.java
                WidgetKind.ALL -> HobbyWidget::class.java
                WidgetKind.STREAK -> StreakWidget::class.java
            }
            runCatching { gm.getGlanceIds(cls) }.getOrDefault(emptyList()).mapNotNull { gid ->
                val id = runCatching { gm.getAppWidgetId(gid) }.getOrNull() ?: return@mapNotNull null
                if (id in lab) null else Triple(id, kind, get(app, id))
            }
        }
    }

    /** The Hobbies Test Widget lab's previews (its own widget host); none in the real app. */
    fun labIds(c: Context): Set<Int> =
        if (!BuildConfig.IS_TEST) emptySet()
        else runCatching { android.appwidget.AppWidgetHost(c.applicationContext, LAB_HOST_ID).appWidgetIds.toSet() }.getOrDefault(emptySet())

    /** The Widget lab's widget host number (Hobbies Test only). */
    const val LAB_HOST_ID = 0x7077

    // ---- shared drawing rules ----

    /** The car is driving (car Bluetooth in the last 4 hours) and has a pick. */
    fun driving(st: WidgetState): Boolean =
        st.settings.driveStart > 0 && System.currentTimeMillis() - st.settings.driveStart < 4 * 3600_000L && st.item(Moment.CAR) != null

    /** D461: no +1 for the car pick while driving (the phone is in the car, Listen keeps the place); everything else keeps it. */
    fun showPlus(moment: Moment, driving: Boolean): Boolean = !(moment == Moment.CAR && driving)

    /** Bytes of the distinct pictures in one update (RemoteViews sends one copy of a picture used in several places). */
    fun distinctBytes(pics: List<Bitmap?>): Long {
        val seen = Collections.newSetFromMap(IdentityHashMap<Bitmap, Boolean>())
        return pics.filterNotNull().filter { seen.add(it) }.sumOf { it.allocationByteCount.toLong() }
    }

    /** One gradient per time of day, shared by every widget (the same picture is sent once). */
    private val gradients = ConcurrentHashMap<DayPart, Bitmap>()
    fun gradient(part: DayPart): Bitmap = gradients.getOrPut(part) { Art.background(part) }
    @Volatile private var scrimPic: Bitmap? = null
    fun scrim(): Bitmap = scrimPic ?: Art.scrim().also { scrimPic = it }

    /**
     * Hobbies Test only: a stand-in cover (a P4-10 lab painting from the debug assets, 150×225 like a cached cover) for a
     * title without one, used only on the Widget lab's previews ([lab]) so Glass and Cover can be judged on the emulator.
     * Real covers always win; the real app has no such asset and never uses it.
     */
    private const val SAMPLE = "lab/p4-10/rich-boss-1-pristine.webp"
    @Volatile private var sample: Pair<Bitmap, Bitmap>? = null
    @Volatile var sampleUsed = false
    fun sampleCover(c: Context, lab: Boolean): Pair<Bitmap, Bitmap>? {
        if (!BuildConfig.IS_TEST || !lab) return null
        sample?.let { sampleUsed = true; return it }
        return runCatching {
            val src = c.assets.open(SAMPLE).use { android.graphics.BitmapFactory.decodeStream(it) } ?: return null
            val cover = Bitmap.createScaledBitmap(src, 150, 225, true)
            (cover to CoverCache.blur(cover)).also { sample = it; sampleUsed = true }
        }.getOrNull()
    }

    fun isLab(p: Preferences): Boolean = BuildConfig.IS_TEST && p[LAB] == true

    // ---- in-memory evidence for the Hobbies Test hook (nothing here is saved) ----
    /** Draws per "kind:look". */
    val renders = ConcurrentHashMap<String, Int>()
    /** Largest picture payload per "kind:look" (0 when it fell back to the flat card). */
    val payload = ConcurrentHashMap<String, Long>()
    private val counters = ConcurrentHashMap<String, Int>()
    val fallbacks: Int get() = counters["fallbacks"] ?: 0
    val plusShown: Int get() = counters["plus"] ?: 0
    val plusHidden: Int get() = counters["noplus"] ?: 0
    fun countPlus(shown: Boolean) { counters.merge(if (shown) "plus" else "noplus", 1, Int::plus) }
    /** Hobbies Test hook only: a lower cap, to prove the flat fallback really runs. */
    @Volatile var capOverride: Int? = null
    fun cap(): Long = (capOverride ?: WidgetPayload.CAP_BYTES).toLong()

    /**
     * Records one draw and returns the look really drawn ([WidgetStyle.effective]). [cozyPics]: what Cozy dark would send
     * for the same widget (an opt-in look sending no more than that never falls back).
     */
    fun draw(kind: WidgetKind, wanted: WidgetStyle, pics: List<Bitmap?>, cozyPics: List<Bitmap?> = emptyList()): WidgetStyle {
        val bytes = distinctBytes(pics)
        // While the Hobbies Test hook lowers the cap, Cozy's allowance is off too, so the flat fallback itself is proven
        // (fix check N1: with today's looks no opt-in look sends more than Cozy, so the real app never needs it).
        val look = WidgetStyle.effective(wanted, kind, bytes, cap(), if (capOverride != null) 0 else distinctBytes(cozyPics))
        val tag = "${kind.key}:${if (wanted in kind.looks) wanted.key else WidgetStyle.DEFAULT.key}"
        renders.merge(tag, 1, Int::plus)
        val fell = look == WidgetStyle.MINIMAL && wanted != WidgetStyle.MINIMAL && wanted in kind.looks
        if (fell) counters.merge("fallbacks", 1, Int::plus)
        payload.merge(tag, if (fell || look == WidgetStyle.MINIMAL) 0L else bytes, ::maxOf)
        return look
    }

    fun reset() {
        renders.clear(); payload.clear(); counters.clear(); sampleUsed = false
        HeroSceneEvidence.reset()
    }
}

/** Hero scene widget evidence for the Hobbies Test hook (in memory only). */
object HeroSceneEvidence {
    val skies = ConcurrentHashMap<String, Int>()
    @Volatile var payload = 0L
    @Volatile var lastSafeUsed = 0
    @Volatile var lastError = "none"
    fun reset() { skies.clear(); payload = 0; lastSafeUsed = 0; lastError = "none" }
}
