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
import com.hobbies.tracker.rpg.HeroArt
import com.hobbies.tracker.rpg.SceneMotion
import com.hobbies.tracker.rpg.SceneStyle
import com.hobbies.tracker.rpg.VillageMotion
import com.hobbies.tracker.rpg.VillageScene
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space

/**
 * P6-05p village proof (design `reports/P6-05-07_design.md` §3.1, D255/D256): the walkable HD-2D village strip on a
 * Hobbies Test-only page (Settings › About › Village test). Everything is in memory only: never saved, never in a
 * backup or sync, nothing paid or sent, and no reward code reads it. Tap the picture to walk; the camera follows the
 * hero and two companions follow him; chips switch the sky, weather, crowd size (synthetic 100/300/500 spirits for the
 * frame-time numbers) and the gate's lock. "Who is here" lists every entity (C06: nothing is reachable only by the
 * picture) and can walk the hero to any of them.
 */
object VillageProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST

    var sky by mutableStateOf<String?>("dusk")
    /** null = today's fictional weather from the date. */
    var weather by mutableStateOf<VillageMotion.Weather?>(null)
    var crowd by mutableIntStateOf(100)
    var homeTier by mutableIntStateOf(5)
    var gateLocked by mutableStateOf(true)
    var companions by mutableStateOf(true)
    /** Walks end to end by itself (for recordings and taste). */
    var tour by mutableStateOf(false)
    var style by mutableStateOf(SceneStyle.CINEMATIC)
    var form by mutableIntStateOf(1)
    var query by mutableStateOf("")
    var lastShortcut by mutableStateOf<String?>(null)

    /** The moving parts (changed only on the main thread: the frame loop, taps, chips and the test hook). */
    @Volatile var hero = VillageMotion.Walker(VillageMotion.STRIP_W / 2, VillageMotion.STRIP_W / 2, 1f, 0f); private set
    @Volatile var followers = listOf(
        VillageMotion.Follower(VillageMotion.STRIP_W / 2 - 70f, 1f, false),
        VillageMotion.Follower(VillageMotion.STRIP_W / 2 - 125f, 1f, false),
    ); private set
    @Volatile var cam = VillageMotion.cameraFor(VillageMotion.STRIP_W / 2); private set
    /** Redraw request for a still frame (Motion Off): bumped when something moves without the frame loop. */
    var tick by mutableIntStateOf(0)
    /** Bumped about once a second while the picture moves, so the numbers under it refresh. */
    var second by mutableIntStateOf(0)
    /** Whether the picture is a still frame right now (Motion Off, Remove animations): taps then move the hero at once. */
    @Volatile var still: Boolean = false; internal set

    /** Hobbies Test hook numbers. */
    val stats = VillageMotion.FrameStats()
    @Volatile var frames: Long = 0; internal set
    @Volatile var shown: VillageScene.Layers? = null; internal set
    @Volatile var lastError: String? = null; internal set
    @Volatile var builds: Int = 0; internal set
    @Volatile var moving: Boolean = false; internal set

    fun skyNow(): String = sky ?: HeroArt.currentSky()
    fun weatherNow(): VillageMotion.Weather = weather ?: VillageMotion.weatherFor(java.time.LocalDate.now().toEpochDay())

    /** Walk to world x (tap, list row or hook). With motion off the hero is simply there. */
    fun walkTo(x: Float, still: Boolean = this.still) {
        hero = hero.copy(target = VillageMotion.clampTarget(x))
        if (still) settle()
    }

    /** Motion Off: hero, companions and camera jump to their resting places (no animation), then one redraw. */
    fun settle() {
        hero = VillageMotion.arrive(hero)
        followers = followers.mapIndexed { i, f -> f.copy(x = VillageMotion.clampTarget(hero.x - hero.facing * (70f + 55f * i)), moving = false) }
        cam = VillageMotion.cameraFor(hero.x)
        tick++
    }

    /** One frame step of [dt] motion seconds. */
    fun advance(dt: Float) {
        var h = hero
        if (tour && !h.walking) h = h.copy(target = VillageMotion.tourTarget(h))
        h = VillageMotion.step(h, dt)
        hero = h
        followers = followers.mapIndexed { i, f -> VillageMotion.follow(f, h, 70f + 55f * i, dt) }
        cam = VillageMotion.follow(cam, VillageMotion.cameraFor(h.x), dt)
        moving = h.walking
    }

    /** Everything in the village, as list rows (C06): name, kind, and where it is now. */
    data class Entry(val id: String, val name: String, val kind: String, val x: Float)

    fun entries(t: Float): List<Entry> = buildList {
        add(Entry("hero", "Your hero", "Hero", hero.x))
        if (companions) followers.forEachIndexed { i, f -> add(Entry("companion:${i + 1}", if (i == 0) "Fox companion" else "Bird companion", "Companion", f.x)) }
        VillageMotion.places(homeTier).forEach { p ->
            val locked = p.kind == VillageMotion.Kind.GATE && gateLocked
            add(Entry(p.id, if (locked) "Locked place" else p.name, if (locked) "Locked" else p.kind.name.lowercase().replaceFirstChar { it.uppercase() }, p.x))
        }
        for (i in 0 until crowd) add(Entry("spirit:${i + 1}", "Lantern spirit ${i + 1}", "Villager", VillageMotion.villager(i, t).x))
    }

    /** How many entities exist (hero, companions, places, crowd): the list must have exactly this many rows. */
    fun entityCount(): Int = 1 + (if (companions) followers.size else 0) + VillageMotion.places(homeTier).size + crowd

    @Volatile var motionT: Float = 0f; internal set
}

/** The picture: built once per sky / home / gate / size / style, then drawn per frame while on screen. */
@Composable
private fun VillagePicture() {
    val ctx = LocalContext.current.applicationContext
    val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
    val tun = SceneMotion.tuning(VillageProof.style, motion) ?: return
    val still = tun.speed == 0f
    val sky = VillageProof.skyNow()
    BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(VillageMotion.VIEW_W / VillageMotion.VIEW_H).clip(RoundedCornerShape(12.dp))
        .semantics { contentDescription = "Village picture. Tap to walk there. Every place and villager is also in the list below." }) {
        val wPx = with(LocalDensity.current) { maxWidth.toPx() }.toInt().coerceIn(360, 1080)
        val gate = VillageProof.gateLocked; val tier = VillageProof.homeTier; val style = VillageProof.style
        val layers by produceState<VillageScene.Layers?>(null, sky, tier, gate, style, wPx) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                CompanionArt.load(ctx)
                runCatching { VillageScene.build(ctx, wPx, sky, tier, gate, style) }
                    .onSuccess { VillageProof.builds++; VillageProof.lastError = null }
                    .onFailure { VillageProof.lastError = it.toString().take(300); android.util.Log.w("Village", "village not built", it) }
                    .getOrNull()
            }
        }
        var t by androidx.compose.runtime.remember { mutableFloatStateOf(VillageProof.motionT) }
        LaunchedEffect(still) {
            VillageProof.still = still
            if (still) { VillageProof.settle(); return@LaunchedEffect }
            var last = 0L
            while (true) {
                withFrameNanos { now ->
                    if (SceneMotion.frameDue(now, last)) {
                        val dt = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.1f) * tun.speed
                        last = now
                        VillageProof.advance(dt)
                        VillageProof.motionT += dt
                        t = VillageProof.motionT
                        if (VillageProof.motionT.toInt() != (VillageProof.motionT - dt).toInt()) VillageProof.second++
                    }
                }
                kotlinx.coroutines.delay(SceneMotion.FRAME_SLEEP_MS)
            }
        }
        DisposableEffect(Unit) { onDispose { VillageProof.shown = null } }
        Crossfade(layers, animationSpec = tween(if (still) 0 else 400), label = "village") { L ->
            if (L == null) return@Crossfade
            Canvas(Modifier.fillMaxSize().pointerInput(still) {
                detectTapGestures { o -> VillageProof.walkTo(VillageProof.cam + o.x / size.width * VillageMotion.VIEW_W) }
            }) {
                @Suppress("UNUSED_VARIABLE") val redraw = VillageProof.tick
                val frame = VillageScene.Frame(t, VillageProof.cam, VillageProof.hero, VillageProof.followers, VillageProof.crowd,
                    VillageProof.weatherNow(), tun, VillageProof.companions, VillageProof.form)
                drawIntoCanvas { c ->
                    val n = c.nativeCanvas
                    val start = System.nanoTime()
                    n.save(); n.scale(size.width / L.wPx, size.height / L.hPx)
                    VillageScene.draw(n, L, frame)
                    n.restore()
                    VillageProof.stats.add((System.nanoTime() - start) / 1_000_000f)
                }
                if (L === layers) VillageProof.shown = L
                VillageProof.frames++
            }
        }
    }
}

@Composable
private fun ProofChips(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.width(8.dp))
        content()
    }
}

/** Hobbies Test only: the village proof page items. */
fun LazyListScope.villageProofItems() {
    if (!VillageProof.allowed) return
    item {
        HCard(padding = androidx.compose.foundation.layout.PaddingValues(Space.xs)) {
            CardTitle("Village test (P6-05p)", "Hobbies Test only. Tap the picture to walk. Nothing is saved, paid or sent.")
            VillagePicture()
            // Shortcut bar (design §3.4): the tracker stays one tap away from the world. Proof: shows what it would open.
            ProofChips("Shortcuts") {
                listOf("+1 log", "Timer", "Library", "Hero", "Stats").forEach { s -> Chip(s, VillageProof.lastShortcut == s) { VillageProof.lastShortcut = s } }
            }
            VillageProof.lastShortcut?.let { Note("In the real village this opens $it at once (proof: nothing opens here).") }
        }
    }
    item {
        HCard {
            ProofChips("Sky") {
                listOf(null to "Now", "dawn" to "Dawn", "day" to "Day", "dusk" to "Dusk", "night" to "Night").forEach { (k, l) -> Chip(l, VillageProof.sky == k) { VillageProof.sky = k } }
            }
            ProofChips("Weather") {
                Chip("Today (${VillageMotion.weatherFor(java.time.LocalDate.now().toEpochDay()).label})", VillageProof.weather == null) { VillageProof.weather = null }
                VillageMotion.Weather.entries.forEach { w -> Chip(w.label, VillageProof.weather == w) { VillageProof.weather = w } }
            }
            ProofChips("Look") {
                listOf(SceneStyle.CINEMATIC, SceneStyle.LIVELY, SceneStyle.GENTLE).forEach { s -> Chip(s.label, VillageProof.style == s) { VillageProof.style = s } }
            }
            ProofChips("Walk") {
                Chip(if (VillageProof.tour) "Touring" else "Tour", VillageProof.tour) { VillageProof.tour = !VillageProof.tour }
                Chip("Companions", VillageProof.companions) { VillageProof.companions = !VillageProof.companions }
                Chip("Form ${VillageProof.form + 1} of 4", false) { VillageProof.form = (VillageProof.form + 1) % CompanionArt.FORMS }
            }
            ProofChips("World") {
                Chip("Home tier ${VillageProof.homeTier}", false) { VillageProof.homeTier = (VillageProof.homeTier + 1) % 10 }
                Chip(if (VillageProof.gateLocked) "Gate locked" else "Gate open", VillageProof.gateLocked) { VillageProof.gateLocked = !VillageProof.gateLocked }
            }
            ProofChips("Crowd") {
                VillageMotion.CROWDS.forEach { n -> Chip("$n", VillageProof.crowd == n) { VillageProof.crowd = n } }
            }
            val st = VillageProof.stats
            @Suppress("UNUSED_VARIABLE") val redraw = VillageProof.tick + VillageProof.second
            Note("Draw time: average %.1f ms, slowest %.1f ms over %d frames. Drawn %d, skipped off screen %d.".format(
                st.avg(), st.max(), st.count(), VillageScene.lastDrawn, VillageScene.lastCulled))
        }
    }
    item {
        HCard {
            CardTitle("Who is here", "Every place, companion and villager, also without the picture (TalkBack, search).")
            Field(VillageProof.query, { VillageProof.query = it }, "Search")
        }
    }
    val q = VillageProof.query.trim().lowercase()
    val rows = VillageProof.entries(VillageProof.motionT).filter { q.isEmpty() || q in it.name.lowercase() || q in it.kind.lowercase() }
    items(rows, key = { it.id }) { e ->
        HCard(padding = androidx.compose.foundation.layout.PaddingValues(horizontal = Space.m, vertical = Space.xxs)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.name, color = C.Text, fontSize = 14.sp)
                    Text(e.kind, color = C.Muted, fontSize = 12.sp)
                }
                if (e.id != "hero") TextAction("Go", {
                    // Villagers stroll: walk to where this one is now, not where it was when the list was drawn.
                    VillageProof.walkTo(VillageProof.entries(VillageProof.motionT).firstOrNull { it.id == e.id }?.x ?: e.x)
                }, description = "Walk to ${e.name}")
            }
        }
    }
}
