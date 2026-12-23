package com.hobbies.tracker.ui.screens

import android.content.Context
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.BarScreen
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.BodyPlan
import com.hobbies.tracker.rpg.CompanionRig
import com.hobbies.tracker.rpg.HeroArt
import com.hobbies.tracker.rpg.SceneMotion
import com.hobbies.tracker.rpg.SceneStyle
import com.hobbies.tracker.rpg.VillageMapScene
import com.hobbies.tracker.rpg.VillageMotion
import com.hobbies.tracker.rpg.VillageScene
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.CrashLog
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PageScaffold
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.fx.PowerSave
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import com.hobbies.tracker.world.World

/**
 * P6-05 living world (design `reports/P6-05-07_design.md` §3.1–3.8; D255–D260; D258 A: illustrated map AND walking
 * village). The village is derived from saved data ([WorldFacts]) and the static catalog ([World]); nothing on this page
 * is saved except two cosmetic choices on this phone ([WorldPrefs]: which view opens, the Home preview), and no reward,
 * money or save code is reached from here (unit test).
 *
 * **Staged (G06 / G22):** the world shows only on the Hobbies Test ([live]) until the owner approves the world look and
 * controls on the phone; the real app keeps today's screens. Flipping [live] is the owner's activation step.
 */
object WorldLive {
    /** G06 + G22 are OPEN: the Hobbies Test only, until the owner's world approval switches the real app on. */
    val live: Boolean get() = BuildConfig.IS_TEST

    /** P6-06+07 (D411/D412): the regions map and the sanctuary are two more views of the same village screen. */
    enum class Mode(val label: String, val village: Boolean = false) { MAP("Map", true), STRIP("Walk the village", true), REGIONS("Regions"), SANCTUARY("Sanctuary") }

    var mode by mutableStateOf(Mode.MAP)
    /** The derived world (null until the catalog and facts are read). */
    var view by mutableStateOf<World.View?>(null)
    /** Why the catalog could not be read (the screen then shows the home alone). */
    @Volatile var catalogError: String? = null
    var selected by mutableStateOf<String?>(null)
    var query by mutableStateOf("")

    /** Hobbies Test hook only: made-up facts in place of the save's (in memory; never written anywhere). */
    var testFacts by mutableStateOf<World.Facts?>(null)
    /** Hobbies Test hook only: synthetic lantern spirits for the 100/300/500 entity check (0 in the real village). */
    var crowd by mutableIntStateOf(0)
    /** Hobbies Test hook only: the motion level instead of the app's (null = the app's). */
    var forceMotion by mutableStateOf<MotionLevel?>(null)
    /** Hobbies Test hook only: a fixed sky (null = the clock). */
    var forceSky by mutableStateOf<String?>(null)

    @Volatile var hero = VillageMotion.Walker(World.STRIP_W / 2, World.STRIP_W / 2, 1f, 0f); private set
    @Volatile var followers: List<VillageMotion.Follower> = emptyList(); private set
    @Volatile var cam = VillageMotion.cameraFor(World.STRIP_W / 2); private set
    @Volatile var mapCam = VillageMotion.MAP_HOME_CAM; private set
    var tick by mutableIntStateOf(0)
    @Volatile var still: Boolean = false; internal set

    // Hobbies Test hook numbers.
    val stats = VillageMotion.FrameStats()
    @Volatile var frames: Long = 0; internal set
    /** P6-12 (D711): the frame cap the loop runs at now (Hobbies Test hook reads it). */
    @Volatile var fps: Int = SceneMotion.FPS; internal set
    /** P6-12 (D711): the particles and light dots of the last drawn frame (Hobbies Test hook reads them). */
    @Volatile var drawnParticles: Int = -1; internal set
    @Volatile var drawnBokeh: Int = -1; internal set
    @Volatile var loopTicks: Long = 0; internal set
    @Volatile var shown: VillageScene.Layers? = null; internal set
    @Volatile var shownMap: VillageMapScene.Layers? = null; internal set
    @Volatile var lastError: String? = null; internal set
    @Volatile var builds: Int = 0; internal set
    @Volatile var motionT: Float = 0f; internal set
    @Volatile var previewBuilds: Int = 0; internal set
    /** D671: Home previews drawn once into one flat bitmap (the layers dropped). */
    @Volatile var previewFlat: Int = 0; internal set

    fun skyNow(): String = forceSky ?: HeroArt.currentSky()
    fun weatherNow(): VillageMotion.Weather = VillageMotion.weatherFor(java.time.LocalDate.now().toEpochDay())

    // ---- The catalog's places as the renderer draws them ------------------------------------------------------------

    fun kindOf(look: String): VillageMotion.Kind = when {
        look == "home" -> VillageMotion.Kind.HOME
        look.startsWith("house:") -> VillageMotion.Kind.HOUSE
        look == "gate" -> VillageMotion.Kind.GATE
        look == "garden" -> VillageMotion.Kind.GARDEN
        else -> VillageMotion.Kind.LANTERN
    }

    private fun tierOf(p: World.PlaceView, v: World.View): Int =
        if (p.look == "home") v.homeTier else p.look.removePrefix("house:").toIntOrNull()?.coerceIn(0, 9) ?: 0

    /** The walking strip's places: everything present (locked buildings and regions as silhouettes, no name). */
    fun stripPlaces(v: World.View): List<VillageMotion.Place> = v.shown.mapNotNull { p ->
        val s = p.strip ?: return@mapNotNull null
        VillageMotion.Place(p.id, p.label, kindOf(p.look), s.x, s.scale, s.back, tierOf(p, v), locked = !p.open)
    }

    /** The map's places (decorations stand in the village only). */
    fun mapPlaces(v: World.View): List<VillageMotion.MapPlace> = v.shown.mapNotNull { p ->
        val m = p.map ?: return@mapNotNull null
        VillageMotion.MapPlace(p.id, p.label, kindOf(p.look), m.x, m.y, tierOf(p, v), locked = !p.open, opens = p.opens ?: "")
    }

    /** The companions as the renderer draws them (their own identity look and form). */
    fun crew(v: World.View): List<VillageScene.Crew> = v.crew.take(3).map {
        VillageScene.Crew(it.id, BodyPlan.entries.firstOrNull { b -> b.name == it.plan } ?: BodyPlan.QUAD, it.form, it.forms, CompanionRig.look(it.seed))
    }

    fun place(id: String?): World.PlaceView? = id?.let { s -> view?.shown?.firstOrNull { it.id == s } }

    // ---- Moving parts ------------------------------------------------------------------------------------------------

    /** Keeps one follower per companion on screen (they trail the hero on the strip). */
    fun syncFollowers(n: Int) {
        if (followers.size == n) return
        followers = List(n) { i -> followers.getOrNull(i) ?: VillageMotion.Follower(VillageMotion.clampTarget(hero.x - hero.facing * (70f + 55f * i)), hero.facing, false) }
    }

    fun walkTo(x: Float, still: Boolean = this.still) {
        hero = hero.copy(target = VillageMotion.clampTarget(x))
        if (still) settle()
    }

    /** Map: select a place (null = clear); only a place that is shown can be selected. */
    fun select(id: String?, still: Boolean = this.still) {
        selected = id?.takeIf { place(it) != null }
        if (still) settle()
    }

    fun tapMap(xPx: Float, yPx: Float, widthPx: Float): VillageMotion.MapPlace? {
        val L = shownMap ?: return null
        val (x, y) = VillageMapScene.toWorld(L, xPx, yPx, widthPx) ?: return null
        val hit = VillageMotion.hit(L.mapPlaces, x, y)
        select(hit?.id)
        return hit
    }

    fun settle() {
        hero = VillageMotion.arrive(hero)
        followers = followers.mapIndexed { i, f -> f.copy(x = VillageMotion.clampTarget(hero.x - hero.facing * (70f + 55f * i)), moving = false) }
        cam = VillageMotion.cameraFor(hero.x)
        mapCam = VillageMotion.mapCamFor(shownMap?.mapPlaces?.firstOrNull { it.id == selected })
        tick++
    }

    fun advance(dt: Float) {
        if (mode == Mode.MAP) {
            mapCam = VillageMotion.follow(mapCam, VillageMotion.mapCamFor(shownMap?.mapPlaces?.firstOrNull { it.id == selected }), dt)
            return
        }
        val h = VillageMotion.step(hero, dt)
        hero = h
        followers = followers.mapIndexed { i, f -> VillageMotion.follow(f, h, 70f + 55f * i, dt) }
        cam = VillageMotion.follow(cam, VillageMotion.cameraFor(h.x), dt)
    }

    /** Every entity as a row (C06): hero, companions, places, and (Hobbies Test only) the synthetic spirits. */
    fun rows(): List<World.Row> {
        val v = view ?: return emptyList()
        val base = World.rows(v)
        return if (crowd == 0) base else base + (0 until crowd).map { World.Row("spirit:${it + 1}", "Lantern spirit ${it + 1}", "Villager", null) }
    }

    /** Entities that exist right now: the list must have exactly this many rows. */
    fun entityCount(): Int = view?.let { 1 + it.crew.size + it.shown.size + crowd } ?: 0

}

/**
 * P6-05: two cosmetic choices of this phone (which view opens, the small village on Home). Kept in this phone's own
 * preferences: never synced, never in a backup, never part of the save (design §3.2 allows cosmetic keys only; keeping
 * them off the synced `UiPrefs` row means an older build can never drop or fight over them).
 */
object WorldPrefs {
    private const val FILE = "world_prefs"
    private fun sp(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    /** D257: the Home preview is off by default. */
    var preview by mutableStateOf(false); private set
    private var loaded = false

    fun load(c: Context) {
        if (loaded) return
        loaded = true
        val p = sp(c)
        preview = p.getBoolean("preview", false)
        WorldLive.mode = runCatching { WorldLive.Mode.valueOf(p.getString("mode", "MAP") ?: "MAP") }.getOrDefault(WorldLive.Mode.MAP)
    }

    fun setPreview(c: Context, on: Boolean) { preview = on; sp(c).edit().putBoolean("preview", on).apply() }
    fun setMode(c: Context, m: WorldLive.Mode) { WorldLive.mode = m; sp(c).edit().putString("mode", m.name).apply() }
}

/** Reads the catalog once (assets; the same file every time) and keeps it. */
private object CatalogCache {
    @Volatile private var cached: World.Catalog? = null
    fun get(c: Context): World.Catalog? = cached ?: runCatching {
        World.parse(c.assets.open(World.CATALOG_ASSET).bufferedReader().use { it.readText() })
    }.onSuccess { cached = it; WorldLive.catalogError = null }
        .onFailure { WorldLive.catalogError = it.message?.take(200); CrashLog.error(c, "world catalog", it) }.getOrNull()
}

/** When the catalog can't be read: the home alone (never a crash, never a blank). */
private val HOME_ONLY = World.Catalog(World.VERSION, listOf(World.Place("bld:home", "Your home", "home", World.Rule(always = true), "hero:wardrobe",
    strip = World.StripSpot(World.STRIP_W / 2), map = World.MapSpot(360f, 352f))))

/** Derives [WorldLive.view] from the save (read only) while a world screen or the Home preview is composed. */
@Composable
internal fun DeriveWorld() {
    val ctx = LocalContext.current.applicationContext
    val st by ctx.rpgStore.state.collectAsState()
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val prefs by ctx.repo.prefs.flow.collectAsState<Settings, Settings?>(initial = null)
    // Validated story chapters past the spoiler wall (0 when the story is off: no story.db is ever created here).
    // Keyed on the hero and the achievements too, so a chapter unlocked right after them is read again.
    val chapters by produceState<Int?>(null, st, prefs?.unlocked) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.hobbies.tracker.story.Story.visibleStory(ctx).nodes.size }.getOrDefault(0)
        }
    }
    val catalog = remember { CatalogCache.get(ctx) ?: HOME_ONLY }
    val test = WorldLive.testFacts
    // Derive only once the save, the settings and the story have been read: never a first "everything locked" picture.
    val s = snap; val p = prefs; val ch = chapters
    if (test == null && (s == null || p == null || ch == null)) return
    // P7-08 (D720): dormant imported history opens no region and counts for nothing in the world.
    val items = s?.let { com.hobbies.tracker.importx.Imports.awake(it.items, it.logs) }.orEmpty()
    val unlocked = p?.unlocked.orEmpty()
    val v = remember(catalog, st, items, unlocked, ch, test) {
        World.derive(catalog, test ?: WorldFacts.of(st, items, unlocked, ch ?: 0, all = s?.items.orEmpty()))
    }
    // P6-06 (D411): the regions read the same save: switched-on moments, finished titles per family, story chapters.
    val off = p?.ui?.offMoments.orEmpty()
    val rf = remember(items, off, ch, st) { WorldFacts.regions(items, off, ch ?: 0, com.hobbies.tracker.rpg.Runs.history(st.stable)) }
    androidx.compose.runtime.SideEffect {
        if (WorldLive.view != v) WorldLive.view = v; WorldLive.syncFollowers(WorldLive.crew(v).size)
        if (RegionsLive.save != rf) RegionsLive.save = rf
    }
}

/** P6-07 (D412): the sanctuary, memorial and expedition grounds from the save (read only), or null until it is read. */
@Composable
internal fun sanctuarySnapshot(): com.hobbies.tracker.rpg.SanctuaryLayout.Snapshot? {
    val ctx = LocalContext.current.applicationContext
    val st by ctx.rpgStore.state.collectAsState()
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val s = snap ?: return null
    return remember(st, s.items, s.logs) { com.hobbies.tracker.rpg.SanctuaryFromSave.snapshot(st, s.items, s.logs) }
}

/** The picture: built once per view / sky / places / size, then drawn per frame while on screen ([preview]: one still frame). */
private val PREVIEW_PAINT = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

/** D671: Home's still village frame, drawn once at the layers' own size (the same frame the preview drew every time). */
internal fun flatPreview(L: VillageMapScene.Layers, tun: com.hobbies.tracker.rpg.SceneTuning, crew: List<VillageScene.Crew>): android.graphics.Bitmap {
    val bmp = android.graphics.Bitmap.createBitmap(L.wPx, L.hPx, android.graphics.Bitmap.Config.ARGB_8888)
    VillageMapScene.draw(android.graphics.Canvas(bmp), L, VillageMapScene.Frame(0f, VillageMotion.MAP_HOME_CAM, null, 0, WorldLive.weatherNow(), tun, false, 0, crew = crew))
    WorldLive.previewFlat++
    return bmp
}

@Composable
internal fun WorldPicture(preview: Boolean, onTapPlace: (VillageMotion.MapPlace?) -> Unit = {}) {
    val ctx = LocalContext.current.applicationContext
    val v = WorldLive.view ?: return
    val motion = if (preview) MotionLevel.OFF else WorldLive.forceMotion ?: com.hobbies.tracker.ui.fx.LocalMotion.current
    val style = SceneStyle.CINEMATIC
    val full = SceneMotion.tuning(style, MotionLevel.FULL) ?: return
    // A still frame in calm hours, car and bedtime too (design §3.1, D187/D188): the same light, nothing moves.
    val still = motion != MotionLevel.FULL
    // P6-12 (D711): battery saver on = fewer particles and light dots, half the frames (no rebuild, same look).
    val tun = PowerSave.apply(if (still) full.copy(speed = 0f) else full)
    val fps = PowerSave.fps
    val sky = WorldLive.skyNow()
    val mode = if (preview) WorldLive.Mode.MAP else WorldLive.mode
    val strip = remember(v) { WorldLive.stripPlaces(v) }
    val map = remember(v) { WorldLive.mapPlaces(v) }
    val crew = remember(v) { WorldLive.crew(v) }
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(VillageMotion.VIEW_W / VillageMotion.VIEW_H).clip(RoundedCornerShape(12.dp))
        .semantics { contentDescription = if (preview) "Small village picture. Opens the village." else if (mode == WorldLive.Mode.MAP) "Village map. Every place is also in the list below." else "Village. Tap to walk there. Every place is also in the list below." }) {
        // Sized to the view (DEFERRED P6-05p: smaller layers than the proof's fixed 1080 px).
        val wPx = with(LocalDensity.current) { maxWidth.toPx() }.toInt().coerceIn(240, 1080)
        val layers by produceState<Any?>(null, mode, sky, map, strip, wPx, if (preview) crew else null) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching<Any> {
                    if (mode == WorldLive.Mode.MAP) {
                        val m = VillageMapScene.build(ctx, wPx, sky, v.homeTier, false, style, map)
                        // D671: Home's small picture is one still frame: draw it once into one view-sized bitmap and keep
                        // only that (the map layers, ~20 MB at 1080 px, are dropped here instead of living while Home shows).
                        if (preview) flatPreview(m, tun, crew) else m
                    } else VillageScene.build(ctx, wPx, sky, v.homeTier, false, style, places = strip)
                }
                    .onSuccess { if (preview) WorldLive.previewBuilds++ else WorldLive.builds++; WorldLive.lastError = null }
                    .onFailure { WorldLive.lastError = it.toString().take(300); CrashLog.error(ctx, "world picture", it) }
                    .getOrNull()
            }
        }
        var t by remember { mutableFloatStateOf(WorldLive.motionT) }
        if (!preview) LaunchedEffect(tun.speed, fps) {
            WorldLive.still = still
            WorldLive.fps = fps
            if (still) { WorldLive.settle(); return@LaunchedEffect }
            var last = 0L
            while (true) {
                withFrameNanos { now ->
                    if (SceneMotion.frameDue(now, last, fps)) {
                        val dt = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.1f) * tun.speed
                        last = now
                        WorldLive.advance(dt)
                        WorldLive.loopTicks++
                        WorldLive.motionT += dt
                        t = WorldLive.motionT
                    }
                }
                kotlinx.coroutines.delay(SceneMotion.frameSleepMs(fps))
            }
        }
        if (!preview) DisposableEffect(Unit) { onDispose { WorldLive.shown = null; WorldLive.shownMap = null } }
        Crossfade(layers, animationSpec = tween(if (still) 0 else 400), label = "world") { L ->
            if (L == null) return@Crossfade
            Canvas(Modifier.fillMaxSize().pointerInput(L, preview) {
                if (!preview) detectTapGestures { o ->
                    if (L is VillageMapScene.Layers) onTapPlace(WorldLive.tapMap(o.x, o.y, size.width.toFloat()))
                    else WorldLive.walkTo(VillageMotion.tapToWorld(WorldLive.cam, o.x, size.width.toFloat()))
                }
            }) {
                @Suppress("UNUSED_VARIABLE") val redraw = WorldLive.tick + (WorldLive.selected?.length ?: 0)
                drawIntoCanvas { c ->
                    val n = c.nativeCanvas
                    val start = System.nanoTime()
                    n.save()
                    when (L) {
                        is android.graphics.Bitmap -> n.drawBitmap(L, null, android.graphics.RectF(0f, 0f, size.width, size.height), PREVIEW_PAINT)
                        is VillageMapScene.Layers -> {
                            n.scale(size.width / L.wPx, size.height / L.hPx)
                            VillageMapScene.draw(n, L, VillageMapScene.Frame(if (preview) 0f else t, if (preview) VillageMotion.MAP_HOME_CAM else WorldLive.mapCam,
                                if (preview) null else WorldLive.selected, if (preview) 0 else WorldLive.crowd, WorldLive.weatherNow(), tun, false, 0, crew = crew))
                        }
                        is VillageScene.Layers -> {
                            n.scale(size.width / L.wPx, size.height / L.hPx)
                            VillageScene.draw(n, L, VillageScene.Frame(t, WorldLive.cam, WorldLive.hero, WorldLive.followers, WorldLive.crowd,
                                WorldLive.weatherNow(), tun, crew.isNotEmpty(), 0, crew = crew))
                        }
                    }
                    n.restore()
                    if (!preview && L === layers) { WorldLive.drawnParticles = tun.particles; WorldLive.drawnBokeh = tun.bokeh }
                    if (!preview && L === layers) WorldLive.stats.add((System.nanoTime() - start) / 1_000_000f)
                }
                if (!preview && L === layers) {
                    if (L is VillageMapScene.Layers) WorldLive.shownMap = L
                    if (L is VillageScene.Layers) WorldLive.shown = L
                    WorldLive.frames++
                }
            }
        }
    }
}

/**
 * The village screen (route `world`): the map or the walking village, the selected place with what it opens, the
 * Continue bar (+1 and the timer stay one tap away, design §3.4), the tracker shortcuts and "Who is here".
 */
@Composable
fun WorldScreen(state: AppState, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current.applicationContext
    remember { WorldPrefs.load(ctx); true }
    DeriveWorld()
    val sanctuary = if (WorldLive.mode == WorldLive.Mode.SANCTUARY) sanctuarySnapshot() else null
    // Leaving the Sanctuary view (or the screen) hands the shared picture back to the proof's demo.
    if (WorldLive.mode != WorldLive.Mode.SANCTUARY) androidx.compose.runtime.SideEffect { SanctuaryProof.useDemo() }
    DisposableEffect(Unit) { onDispose { SanctuaryProof.useDemo() } }
    fun open(route: String) = onOpen(route)
    PageScaffold("Village", onBack) {
        if (!WorldLive.live) { item { Note("The village is not switched on yet.") }; return@PageScaffold }
        item(key = "picture") {
            HCard(padding = PaddingValues(Space.xs)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    WorldLive.Mode.entries.forEach { m -> Chip(m.label, WorldLive.mode == m) { WorldPrefs.setMode(ctx, m) } }
                }
                if (WorldLive.mode.village) {
                    WorldPicture(preview = false)
                    if (WorldLive.mode == WorldLive.Mode.MAP) SelectedPlace(::open)
                    else Note("Tap the picture to walk. Walking and visiting never change your progress.")
                }
            }
        }
        if (WorldLive.mode == WorldLive.Mode.REGIONS) {
            // P6-12a (D712): +1 and the timer one tap away in every village view (design §3.4).
            item(key = "bar") { NowBar(state, BarScreen.HOME, onSettings = { open("home") }) }
            if (!RegionsLive.ready) { item(key = "regions-wait") { Note("Reading your places…") }; return@PageScaffold }
            regionsMapItems(RegionsLive, "Regions", "A region opens when you finish a title in its moment; the far ford opens with your story. Never with gold.",
                listOf("Log" to "home", "Library" to "library", "Hero" to "hero", "Stats" to "stats"), ::open)
            return@PageScaffold
        }
        if (WorldLive.mode == WorldLive.Mode.SANCTUARY) {
            // The tracker stays one tap away here too (design §3.4); P6-12a (D712): with the Continue bar (+1, timer).
            item(key = "bar") { NowBar(state, BarScreen.HOME, onSettings = { open("home") }) }
            item(key = "sanct-shortcuts") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    SHORTCUTS.forEach { (label, route) -> Chip(label, false) { open(route) } }
                }
            }
            val snap = sanctuary
            if (snap == null) item(key = "sanct-wait") { Note("Reading your companions…") } else sanctuaryLiveItems(snap)
            return@PageScaffold
        }
        item(key = "bar") { NowBar(state, BarScreen.HOME, onSettings = { open("home") }) }
        item(key = "shortcuts") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                SHORTCUTS.forEach { (label, route) -> Chip(label, false) { open(route) } }
            }
        }
        item(key = "who") {
            HCard {
                CardTitle("Who is here", "Every place and companion, also without the picture.")
                Field(WorldLive.query, { WorldLive.query = it }, "Search")
            }
        }
        val rows = World.search(WorldLive.rows(), WorldLive.query)
        items(rows, key = { it.id }) { r -> WhoRow(r, ::open) }
        item(key = "prefs") {
            HCard {
                SwitchRow("Small village on Home", "A still picture of your village with quick links, at the top of Home.", WorldPrefs.preview) { WorldPrefs.setPreview(ctx, it) }
                WorldLive.catalogError?.let { Note("Some places could not be read; your home is shown.") }
            }
        }
    }
}

/** The tracker is never more than one tap away (design §3.4); every destination is also a row. */
private val SHORTCUTS = listOf("Log on Home" to "home", "Library" to "library", "Hero" to "hero", "Stats" to "stats")

@Composable
private fun SelectedPlace(open: (String) -> Unit) {
    val p = WorldLive.place(WorldLive.selected) ?: run { Note("Tap a place on the map, or pick one in the list below."); return }
    if (!p.open) {
        Text(World.LOCKED, color = C.Text, fontSize = 15.sp)
        Note("It opens from real progress and story, never from gold or visits.")
        return
    }
    Text(p.name ?: "", color = C.Text, fontSize = 15.sp)
    p.blurb?.let { Note(it) }
    p.opens?.let { r -> Row(verticalAlignment = Alignment.CenterVertically) {
        Note("Opens ${routeLabel(r)}.", Modifier.weight(1f))
        TextAction("Open", { open(r) }, description = "Open ${routeLabel(r)} from ${p.name}")
    } }
}

@Composable
private fun WhoRow(r: World.Row, open: (String) -> Unit) {
    HCard(padding = PaddingValues(horizontal = Space.m, vertical = Space.xxs)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).semantics { contentDescription = if (r.kind == "Locked") "${World.LOCKED}, not open yet" else "${r.label}, ${r.kind}" }) {
                Text(r.label, color = C.Text, fontSize = 14.sp)
                Text(r.kind, color = C.Muted, fontSize = 12.sp)
            }
            val place = WorldLive.place(r.id)
            if (place != null && place.map != null && WorldLive.mode == WorldLive.Mode.MAP) TextAction("Show", { WorldLive.select(r.id) }, description = "Show ${r.label} on the map")
            else if (place?.strip != null && WorldLive.mode == WorldLive.Mode.STRIP) TextAction("Go", { WorldLive.walkTo(place.strip.x) }, description = "Walk to ${r.label}")
            r.opens?.let { route -> TextAction("Open", { open(route) }, description = "Open ${routeLabel(route)}") }
        }
    }
}

fun routeLabel(route: String): String = when (route) {
    "home" -> "Home"
    "library" -> "the Library"
    "stats" -> "Stats"
    "hero" -> "the Hero page"
    else -> HeroSection.of(route.substringAfter(':', ""))?.let { "Hero › ${it.label}" } ?: "the Hero page"
}

/**
 * D257 / I12: the optional small village on Home (off by default): one still picture from the same derived world and
 * quick links. Nothing moves (no frame loop), nothing is fetched or generated.
 */
@Composable
internal fun WorldPreviewCard(onOpenWorld: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current.applicationContext
    remember { WorldPrefs.load(ctx); true }
    if (!WorldLive.live || !WorldPrefs.preview) return
    DeriveWorld()
    HCard(padding = PaddingValues(Space.xs)) {
        Column(Modifier.clickable(onClickLabel = "Open the village") { onOpenWorld() }) { WorldPicture(preview = true) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip("Village", false, onOpenWorld)
            SHORTCUTS.drop(1).forEach { (label, route) -> Chip(label, false) { onOpen(route) } }
        }
    }
}
