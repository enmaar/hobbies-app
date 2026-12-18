package com.hobbies.tracker.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import com.hobbies.tracker.rpg.CompanionArt
import com.hobbies.tracker.rpg.SanctuaryLayout
import com.hobbies.tracker.rpg.SanctuaryLayout.Demo
import com.hobbies.tracker.rpg.SanctuaryLayout.Family
import com.hobbies.tracker.rpg.SanctuaryLayout.State
import com.hobbies.tracker.rpg.SanctuaryScene
import com.hobbies.tracker.rpg.SanctuaryScene.View
import com.hobbies.tracker.rpg.SceneMotion
import com.hobbies.tracker.rpg.SceneStyle
import com.hobbies.tracker.rpg.VillageMotion
import com.hobbies.tracker.rpg.VillageScene
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space

/**
 * P6-07p sanctuary proof (design `reports/P6-05-07_design.md` §3.5; P5-09+10 rules D218/D219/D224): the sanctuary, the
 * memorial and the expedition grounds on a Hobbies Test-only page (Settings › About › Sanctuary test), drawn on the
 * P6-05p village renderer. Synthetic companions only, in memory: never saved, never in a backup or sync, nothing paid
 * or sent, and no reward code reads it, so viewing can never grant or regrant anything. Every companion, stone and
 * expedition is also a list row (C06): searchable, filterable by family and status, reachable without the picture.
 */
object SanctuaryProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST

    var view by mutableStateOf(View.SANCTUARY)
    /** null = the view's own default sky (sanctuary dusk, grounds day, memorial night). */
    var sky by mutableStateOf<String?>(null)
    var size by mutableIntStateOf(120)
    var painted by mutableStateOf(true)
    var tour by mutableStateOf(false)
    var style by mutableStateOf(SceneStyle.CINEMATIC)
    var query by mutableStateOf("")
    var family by mutableStateOf<Family?>(null)
    var state by mutableStateOf<State?>(null)
    /** The memorial entry whose panel is open (a stone tapped or a row chosen). */
    var selected by mutableStateOf<String?>(null)
    var note by mutableStateOf<String?>(null)

    /** The demo day (fixed per app run so the list never shifts under the reader). */
    val today: Long = java.time.LocalDate.now().toEpochDay()
    private var cacheKey = -1
    private var cache: SanctuaryLayout.Snapshot? = null
    /**
     * The synthetic companions, their expeditions and the derived lists for [n] companions (same size = the same
     * snapshot). Read from the main thread and the build thread, hence the lock.
     */
    @Synchronized fun snapshot(n: Int = size): SanctuaryLayout.Snapshot {
        live?.let { return it }
        val c = cache
        if (c != null && cacheKey == n) return c
        val all = SanctuaryLayout.demo(n, today)
        return SanctuaryLayout.Snapshot(all, SanctuaryLayout.trips(all, 40, today)).also { cache = it; cacheKey = n }
    }
    /**
     * P6-07 (D412): the village's Sanctuary view draws the REAL save's companions and expedition history through this
     * same picture and list (read only, [SanctuaryFromSave]); null = the proof's demo companions. Set by the page that
     * is on screen ([useLive] / [useDemo]); [liveRev] changes when the save's snapshot changes, so the picture rebuilds.
     */
    var live by mutableStateOf<SanctuaryLayout.Snapshot?>(null); private set
    var liveRev by mutableIntStateOf(0)
    val isLive: Boolean get() = live != null

    @Synchronized fun useLive(snap: SanctuaryLayout.Snapshot) {
        if (live === snap) return
        val first = live == null
        live = snap; liveRev++
        // D672: switching between the demo and the live list starts with clear filters (they were shared).
        if (first) { selected = null; note = null; clearFilters(); open(view) }
    }

    @Synchronized fun useDemo() {
        if (live == null) return
        live = null; liveRev++; selected = null; note = null; clearFilters(); open(view)
    }

    private fun clearFilters() { query = ""; family = null; state = null }

    fun all(): List<Demo> = snapshot().all
    fun trips(): List<SanctuaryLayout.Trip> = snapshot().trips

    fun skyNow(): String = sky ?: when (view) { View.SANCTUARY -> "dusk"; View.GROUNDS -> "day"; View.MEMORIAL -> "night" }

    @Volatile var hero = VillageMotion.Walker(SanctuaryLayout.areaX(Family.MANGA), SanctuaryLayout.areaX(Family.MANGA), 1f, 0f); private set
    @Volatile var cam = VillageMotion.cameraFor(hero.x); private set
    var tick by mutableIntStateOf(0)
    var second by mutableIntStateOf(0)
    @Volatile var still: Boolean = false; internal set

    val stats = VillageMotion.FrameStats()
    @Volatile var frames: Long = 0; internal set
    @Volatile var shown: VillageScene.Layers? = null; internal set
    @Volatile var shownView: View? = null; internal set
    /** What the last successful build was made for (view, sky, size): the hook reads these, not the chosen settings. */
    @Volatile var builtView: View? = null; internal set
    @Volatile var builtSky: String? = null; internal set
    @Volatile var builtSize: Int = -1; internal set
    @Volatile var lastError: String? = null; internal set
    @Volatile var builds: Int = 0; internal set
    @Volatile var motionT: Float = 0f; internal set

    fun walkTo(x: Float, still: Boolean = this.still) {
        hero = hero.copy(target = VillageMotion.clampTarget(x))
        if (still) settle()
    }

    /** A tap on the picture: walk there; in the memorial, also open the panel of the stone tapped. */
    fun tap(x: Float) {
        walkTo(x)
        if (view == View.MEMORIAL) {
            val stones = snapshot().stones
            val i = SanctuaryLayout.stoneAt(x, stones.size)
            if (i >= 0) selected = stones[i].id
        }
    }

    fun settle() { hero = VillageMotion.arrive(hero); cam = VillageMotion.cameraFor(hero.x); tick++ }

    fun advance(dt: Float) {
        var h = hero
        if (tour && !h.walking) h = h.copy(target = VillageMotion.tourTarget(h))
        h = VillageMotion.step(h, dt)
        hero = h
        cam = VillageMotion.follow(cam, VillageMotion.cameraFor(h.x), dt)
    }

    /** Switching places puts the hero at that place's start (the camp, the newest stone, or the Manga area). */
    fun open(v: View) {
        view = v; selected = null; note = null
        // A status filter that the new place can't show is cleared (else a hidden filter could empty its list).
        if (v == View.GROUNDS || (v == View.MEMORIAL && state != State.FALLEN && state != State.REVIVED)) state = null
        val x = when (v) { View.SANCTUARY -> SanctuaryLayout.areaX(Family.MANGA); View.GROUNDS -> SanctuaryLayout.CAMP_X + 40f; View.MEMORIAL -> SanctuaryLayout.stoneX(1) }
        hero = VillageMotion.Walker(x, x, 1f, 0f); cam = VillageMotion.cameraFor(x); tick++
    }

    /** One list row: what the reader sees, and where "Go" walks (null = not in the picture, say why instead). */
    data class Row(val id: String, val title: String, val detail: String, val x: Float?, val why: String?)

    fun rows(snap: SanctuaryLayout.Snapshot = snapshot()): List<Row> {
        val all = snap.all
        return when (view) {
            View.SANCTUARY -> SanctuaryLayout.filter(all, query, family, state).map { d ->
                val where = when (d.where) {
                    SanctuaryLayout.Where.SANCTUARY -> "stands in the ${d.family.label} area"
                    SanctuaryLayout.Where.HERO -> "with your hero"
                    SanctuaryLayout.Where.MEMORIAL -> "in the memorial"
                }
                Row(d.id, d.name, "${d.family.label} · ${d.state.label} · form ${d.form + 1} of 4 · $where",
                    if (d.where == SanctuaryLayout.Where.SANCTUARY) SanctuaryLayout.areaX(d.family) else null,
                    if (d.where == SanctuaryLayout.Where.HERO) "${d.name} is with your hero in the village, not here." else "${d.name} rests in the memorial.")
            }
            View.MEMORIAL -> SanctuaryLayout.filter(snap.memorial, query, family, state).map { d ->
                val i = snap.memorialIndex.getValue(d.id)
                Row(d.id, if (d.cameBack) "${d.name} (came back, ${d.state.label.lowercase()})" else d.name,
                    "${d.family.label} · fell ${SanctuaryLayout.date(d.fellAt ?: 0)}" + (d.backAt?.let { " · back ${SanctuaryLayout.date(it)}" } ?: ""),
                    if (i < SanctuaryLayout.STONES) SanctuaryLayout.stoneX(i) else null, "An older stone: kept in this list (the picture shows the newest ${SanctuaryLayout.STONES}).")
            }
            View.GROUNDS -> snap.trips.filter { tr ->
                val q = query.trim().lowercase()
                (family == null || tr.region == family) && (q.isEmpty() || q in tr.companion.name.lowercase() || q in tr.region.label.lowercase() || q in tr.gift)
            }.map { tr ->
                Row(tr.id, "${tr.companion.name} went to the ${tr.region.label} lands",
                    SanctuaryLayout.date(tr.day) + " · " + (if (tr.undone) "log undone, gift reversed" else "brought back ${tr.gift}"),
                    SanctuaryLayout.CAMP_X, null)
            }
        }
    }
}

/** The picture: built once per view / sky / size / style / width, then drawn per frame while on screen. */
@Composable
private fun SanctuaryPicture() {
    val ctx = LocalContext.current.applicationContext
    val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
    // P6-12 (D701): battery saver on = fewer particles and light dots, half the frames.
    val tun = com.hobbies.tracker.ui.fx.PowerSave.apply(SceneMotion.tuning(SanctuaryProof.style, motion) ?: return)
    val fps = com.hobbies.tracker.ui.fx.PowerSave.fps
    val still = tun.speed == 0f
    val view = SanctuaryProof.view
    val sky = SanctuaryProof.skyNow()
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(VillageMotion.VIEW_W / VillageMotion.VIEW_H).clip(RoundedCornerShape(12.dp))
        .semantics { contentDescription = "${view.label} picture. Tap to walk there. Everything in it is also in the list below." }) {
        val wPx = with(LocalDensity.current) { maxWidth.toPx() }.toInt().coerceIn(360, 1080)
        val count = SanctuaryProof.size; val style = SanctuaryProof.style; val rev = SanctuaryProof.liveRev
        val layers by produceState<VillageScene.Layers?>(null, view, sky, count, style, wPx, rev) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                CompanionArt.load(ctx)
                runCatching { SanctuaryScene.build(ctx, wPx, view, sky, style, SanctuaryProof.snapshot(count)) }
                    .onSuccess { SanctuaryProof.builtView = view; SanctuaryProof.builtSky = sky; SanctuaryProof.builtSize = count; SanctuaryProof.builds++; SanctuaryProof.lastError = null }
                    .onFailure { SanctuaryProof.lastError = it.toString().take(300); android.util.Log.w("Sanctuary", "not built", it) }
                    .getOrNull()
            }
        }
        var t by remember { mutableFloatStateOf(SanctuaryProof.motionT) }
        LaunchedEffect(still, fps) {
            SanctuaryProof.still = still
            if (still) { SanctuaryProof.settle(); return@LaunchedEffect }
            var last = 0L
            while (true) {
                withFrameNanos { now ->
                    if (SceneMotion.frameDue(now, last, fps)) {
                        val dt = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.1f) * tun.speed
                        last = now
                        SanctuaryProof.advance(dt)
                        SanctuaryProof.motionT += dt
                        t = SanctuaryProof.motionT
                        if (SanctuaryProof.motionT.toInt() != (SanctuaryProof.motionT - dt).toInt()) SanctuaryProof.second++
                    }
                }
                kotlinx.coroutines.delay(SceneMotion.frameSleepMs(fps))
            }
        }
        DisposableEffect(Unit) { onDispose { SanctuaryProof.shown = null; SanctuaryProof.shownView = null } }
        Crossfade(layers, animationSpec = tween(if (still) 0 else 400), label = "sanctuary") { L ->
            if (L == null) return@Crossfade
            Canvas(Modifier.fillMaxSize().pointerInput(still) {
                detectTapGestures { o -> SanctuaryProof.tap(SanctuaryProof.cam + o.x / size.width * VillageMotion.VIEW_W) }
            }) {
                @Suppress("UNUSED_VARIABLE") val redraw = SanctuaryProof.tick
                val snap = SanctuaryProof.snapshot()
                val base = VillageScene.Frame(t, SanctuaryProof.cam, SanctuaryProof.hero, emptyList(), 0,
                    VillageMotion.Weather.CLEAR, tun, companions = false, form = 3)
                val frame = VillageScene.Frame(base.t, base.cam, base.hero, base.followers, 0, base.weather, tun, false, 3,
                    actors = SanctuaryScene.actors(view, L, base, snap, SanctuaryProof.painted, still),
                    overlay = SanctuaryScene.overlay(view, L, base, snap))
                drawIntoCanvas { c ->
                    val n = c.nativeCanvas
                    val start = System.nanoTime()
                    n.save(); n.scale(size.width / L.wPx, size.height / L.hPx)
                    VillageScene.draw(n, L, frame)
                    n.restore()
                    SanctuaryProof.stats.add((System.nanoTime() - start) / 1_000_000f)
                }
                if (L === layers) { SanctuaryProof.shown = L; SanctuaryProof.shownView = view }
                SanctuaryProof.frames++
            }
        }
    }
}

@Composable
private fun Chips(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.width(8.dp))
        content()
    }
}

/** Hobbies Test only: the sanctuary proof page items. */
fun LazyListScope.sanctuaryProofItems() {
    if (!SanctuaryProof.allowed) return
    item(key = "sanct-demo") { androidx.compose.runtime.SideEffect { SanctuaryProof.useDemo() } }
    sanctuaryItems(live = false, null)
}

/**
 * P6-07 (D412): the village's Sanctuary view on the real save: the same picture and list as the proof, with the save's
 * companions and expedition history ([snap], read only). Viewing, walking and searching never give or take anything.
 */
fun LazyListScope.sanctuaryLiveItems(snap: SanctuaryLayout.Snapshot) {
    item(key = "sanct-live") { androidx.compose.runtime.SideEffect { SanctuaryProof.useLive(snap) } }
    sanctuaryItems(live = true, snap)
}

/** [snap] = the save's snapshot in the live view (the list is built from it directly, never from a stale global). */
private fun LazyListScope.sanctuaryItems(live: Boolean, snap: SanctuaryLayout.Snapshot?) {
    item(key = "sanct-picture") {
        HCard(padding = androidx.compose.foundation.layout.PaddingValues(Space.xs)) {
            if (live) CardTitle("Sanctuary", "Your companions: finished ones in their family's area, the memorial and the expedition grounds. Looking never gives or takes anything.")
            else CardTitle("Sanctuary test (P6-07p)", "Hobbies Test only. Demo companions. Nothing is saved, paid or sent; viewing never gives anything.")
            Chips("Place") { View.entries.forEach { v -> Chip(v.label, SanctuaryProof.view == v) { SanctuaryProof.open(v) } } }
            if (!live || SanctuaryProof.isLive) SanctuaryPicture()
            if (live && snap?.all.isNullOrEmpty()) Note("No companions yet. Every title you start brings its own companion.")
            SanctuaryProof.note?.let { Note(it) }
        }
    }
    if (!live) item {
        HCard {
            Chips("Sky") {
                listOf(null to "Default", "dawn" to "Dawn", "day" to "Day", "dusk" to "Dusk", "night" to "Night").forEach { (k, l) -> Chip(l, SanctuaryProof.sky == k) { SanctuaryProof.sky = k } }
            }
            Chips("Look") {
                listOf(SceneStyle.CINEMATIC, SceneStyle.LIVELY, SceneStyle.GENTLE).forEach { s -> Chip(s.label, SanctuaryProof.style == s) { SanctuaryProof.style = s } }
                Chip(if (SanctuaryProof.painted) "Painted" else "Code-drawn", SanctuaryProof.painted) { SanctuaryProof.painted = !SanctuaryProof.painted }
                Chip(if (SanctuaryProof.tour) "Touring" else "Tour", SanctuaryProof.tour) { SanctuaryProof.tour = !SanctuaryProof.tour }
            }
            Chips("Companions") { SanctuaryLayout.SIZES.forEach { n -> Chip("$n", SanctuaryProof.size == n) { SanctuaryProof.size = n; SanctuaryProof.selected = null } } }
            val st = SanctuaryProof.stats
            @Suppress("UNUSED_VARIABLE") val redraw = SanctuaryProof.tick + SanctuaryProof.second
            Note("Draw time: average %.1f ms, slowest %.1f ms over %d frames. Companions drawn %d, not in the picture now %d.".format(
                st.avg(), st.max(), st.count(), SanctuaryScene.lastDrawn, SanctuaryScene.lastCulled))
        }
    }
    // The memorial panel (P5-09 local fallback: still pose, dimmed, short template text) and its way back.
    if (SanctuaryProof.view == View.MEMORIAL) item(key = "sanct-panel") {
        val d = SanctuaryProof.selected?.let { id -> (snap ?: SanctuaryProof.snapshot()).all.firstOrNull { it.id == id } }
        HCard {
            if (d == null) Note("Tap a stone, or Go on a row, to read its story.")
            else {
                CardTitle(d.name, "${d.family.label} · ${d.title}")
                SanctuaryLayout.panel(d).forEach { Note(it) }
                if (d.state == State.FALLEN) TextAction("Resume ${d.title}", { SanctuaryProof.note =
                    if (live) "Find ${d.title} in your Library and move it back to Current, Up next or Paused: ${d.name} comes back."
                    else "In the real app this opens ${d.title}; resuming it brings ${d.name} back (proof: nothing changes here)." })
            }
        }
    }
    item {
        HCard {
            CardTitle(when (SanctuaryProof.view) {
                View.SANCTUARY -> "Every companion"
                View.MEMORIAL -> "Remembered"
                View.GROUNDS -> "Expedition history (read only)"
            }, if (SanctuaryProof.view == View.GROUNDS) "From history: viewing it never pays a gift again." else "Also without the picture (TalkBack, search).")
            Field(SanctuaryProof.query, { SanctuaryProof.query = it }, "Search")
            Chips("Family") {
                Chip("All", SanctuaryProof.family == null) { SanctuaryProof.family = null }
                Family.entries.forEach { f -> Chip(f.label, SanctuaryProof.family == f) { SanctuaryProof.family = f } }
            }
            if (SanctuaryProof.view != View.GROUNDS) Chips("Status") {
                Chip("All", SanctuaryProof.state == null) { SanctuaryProof.state = null }
                val states = if (SanctuaryProof.view == View.MEMORIAL) listOf(State.FALLEN, State.REVIVED) else State.entries
                states.forEach { s -> Chip(s.label, SanctuaryProof.state == s) { SanctuaryProof.state = s } }
            }
        }
    }
    val rows = SanctuaryProof.rows(snap ?: SanctuaryProof.snapshot())
    item { Note("${rows.size} shown", Modifier.padding(horizontal = Space.m)) }
    items(rows, key = { it.id }) { r ->
        HCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = Space.m, vertical = Space.xxs)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r.title, color = C.Text, fontSize = 14.sp)
                    Text(r.detail, color = C.Muted, fontSize = 12.sp)
                }
                TextAction("Go", {
                    if (SanctuaryProof.view == View.MEMORIAL) SanctuaryProof.selected = r.id
                    if (r.x != null) { SanctuaryProof.walkTo(r.x); SanctuaryProof.note = null } else SanctuaryProof.note = r.why
                }, description = "Go to ${r.title}")
            }
        }
    }
}
