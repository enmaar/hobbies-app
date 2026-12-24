package com.hobbies.tracker.ui.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.Skins
import com.hobbies.tracker.ui.theme.W1
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** One ended session, ready for the done card (D990). Read-only facts; holding or dropping it changes nothing. */
data class DoneSession(
    val itemId: Long,
    val title: String,
    val moment: Moment,
    val minutes: Int,
    val next: String?,
    val lines: List<DoneCardRules.Line>,
    /** The XP bar inside the level before and after the save (0..1), or null without XP. */
    val bar: Pair<Float, Float>?,
    val level: Int,
    val mode: DoneCardRules.Mode,
    /** Quiet hours or a Bedtime title: the calm wording, a lantern, only "Good night" (D991), whatever the motion. */
    val night: Boolean,
    val action: DoneCardRules.Action,
)

/**
 * D990-D993: the done card. [current] is the card on screen (one at a time; a newer session replaces an unseen one).
 * [stop] is the one way an in-app Save ends a timed session: it saves through [com.hobbies.tracker.system.Timer.stop]
 * exactly as before, then builds the card from the hero before and after (or shows the old toast in the car, when
 * nothing was saved, or when the hero can't be read).
 */
object DoneCard {
    // A plain StateFlow, never a Compose state in this lazily created object (D437/D580: a state made on first use in one
    // snapshot and read from another crashed start-up). Screens collect [flow].
    private val state = kotlinx.coroutines.flow.MutableStateFlow<DoneSession?>(null)
    val flow: kotlinx.coroutines.flow.StateFlow<DoneSession?> get() = state
    val current: DoneSession? get() = state.value
    /** True while a session is being saved for the card or the card is open: big moments and reward banners wait (D992). */
    private val holding = kotlinx.coroutines.flow.MutableStateFlow(false)
    val held: kotlinx.coroutines.flow.StateFlow<Boolean> get() = holding

    /** Hobbies Test checks (test_donecard): how many cards opened, the last mode and action, skips and closes. */
    @Volatile var opened = 0
    @Volatile var skips = 0
    @Volatile var closes = 0
    @Volatile var oneMore = 0
    @Volatile var lastMode = ""
    @Volatile var lastAction = ""
    /** Hobbies Test only (test_donecard slow:N): the show runs N times slower, so a tap during it can be tested reliably. */
    @Volatile var slowForTest = 1
    /** The show's phase on screen: "" (none), "show", "rest". */
    @Volatile var phase = ""

    fun show(s: DoneSession) { opened++; lastMode = s.mode.name; lastAction = s.action.name; state.value = s; holding.value = true }
    fun close() { state.value = null; holding.value = false; phase = "" }

    /** The hero's public numbers, worked out off the main thread (as HeroCompute does); null without a hero or on failure. */
    private suspend fun nums(c: Context): DoneCardRules.Nums? = withContext(Dispatchers.Default) {
        val st = c.rpgStore.state.value
        if (st.heroClass == null) return@withContext null
        try {
            val h = c.rpgStore.hero(st)
            DoneCardRules.Nums(h.level, h.xp, h.xpThisLevel, h.xpForNext, h.state.gold, h.streak)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            com.hobbies.tracker.system.CrashLog.error(c, "DoneCard.nums", e); null
        }
    }

    /** The card's mode right now (driving, motion settings, [night]). */
    suspend fun modeNow(c: Context, night: Boolean): DoneCardRules.Mode {
        val s = c.repo.prefs.get()
        return DoneCardRules.mode(com.hobbies.tracker.ui.fx.Motion.driving(s), night, com.hobbies.tracker.ui.fx.Motion.systemOff(c), s.ui.motionPref)
    }

    /**
     * Stops the running timer and saves it (the same save as before), then opens the card. Returns the minutes saved, or
     * null when nothing could be saved yet (the timer keeps running; [toast] says so).
     */
    suspend fun stop(c: Context, title: String?, toast: (String) -> Unit): Int? {
        val app = c.applicationContext
        val itemId = runCatching { app.repo.prefs.get().timerItemId }.getOrDefault(-1L)
        // In the car nothing pops up: the save runs exactly as before, with its toast, and no hero numbers are worked out.
        if (modeNow(app, night = false) == DoneCardRules.Mode.NONE) {
            val m = com.hobbies.tracker.system.Timer.stop(app)
            toast(if (m == null) com.hobbies.tracker.ui.NOT_SAVED else "Saved ${com.hobbies.tracker.data.Progress.duration(m)}" + (title?.let { " for $it" } ?: ""))
            return m
        }
        holding.value = true
        var shown = false
        try {
            val before = nums(app)
            val since = System.currentTimeMillis()
            val m = com.hobbies.tracker.system.Timer.stop(app)
            if (m == null) { toast(com.hobbies.tracker.ui.NOT_SAVED); return null }
            val item = if (itemId > 0) runCatching { app.repo.get(itemId) }.getOrNull() else null
            if (m <= 0 || item == null) { toast("Saved ${com.hobbies.tracker.data.Progress.duration(m)}" + ((item?.title ?: title)?.let { " for $it" } ?: "")); return m }
            val after = nums(app)
            val night = com.hobbies.tracker.system.QuietHours.isQuiet() || item.moment == Moment.BEDTIME
            val mode = modeNow(app, night)
            if (mode == DoneCardRules.Mode.NONE) { toast("Saved ${com.hobbies.tracker.data.Progress.duration(m)} for ${item.title}"); return m } // a drive began meanwhile
            val finds = DoneCardRules.finds(app.rpgStore.state.value.vault.entries, since)
            show(build(item, m, before, after, finds, mode, night))
            shown = true
            return m
        } finally {
            if (!shown && state.value == null) holding.value = false
        }
    }

    fun build(item: Item, minutes: Int, before: DoneCardRules.Nums?, after: DoneCardRules.Nums?, finds: List<com.hobbies.tracker.rpg.VaultEntry>, mode: DoneCardRules.Mode, night: Boolean): DoneSession {
        val lines = DoneCardRules.lines(before, after, finds, night)
        val bar = after?.takeIf { lines.any { it.kind == "xp" || it.kind == "level" } && it.xpForNext > 0 }?.let { a ->
            val to = a.xpThisLevel / a.xpForNext.toFloat()
            val from = if (before != null && before.level == a.level && before.xpForNext > 0) before.xpThisLevel / before.xpForNext.toFloat() else 0f
            from.coerceIn(0f, 1f) to to.coerceIn(0f, 1f)
        }
        return DoneSession(
            item.id, item.title, item.moment, minutes, runCatching { Suggest.nextStep(item) }.getOrNull(), lines, bar,
            after?.level ?: 1, mode, night, DoneCardRules.action(night, lines),
        )
    }
}

/** The skin's colours and opener for the card (S0-A palettes; the current look uses the Arena stage with its own colours). */
private data class DoneLook(val index: Int, val plate: String, val glow: Color, val accent: Color, val spark: List<Color>, val floor: Float)

private fun doneLook(): DoneLook = when (Skins.current) {
    Skin.ARCHIPELAGO -> DoneLook(1, "archipelago_encounter", C.Violet, C.Amber, listOf(C.Amber, C.Success, C.Rose), 0.92f)
    Skin.ORBIT -> DoneLook(2, "orbit_encounter", C.Violet, C.Amber, listOf(C.Violet, C.Amber, Color.White), 0.90f)
    else -> DoneLook(0, "arena_encounter", C.Violet, C.Amber, listOf(C.Amber, C.Violet, C.Selection), 0.90f)
}

private fun rnd(i: Int): Float { val x = sin(i * 127.1 + 311.7) * 43758.5453; return (x - kotlin.math.floor(x)).toFloat() }

/** Hosts the card over the whole app (MainActivity draws it above the screens and below nothing else). */
@Composable
fun DoneCardHost(state: com.hobbies.tracker.ui.AppState) {
    val s by DoneCard.flow.collectAsState()
    val shown = s ?: return
    val density = androidx.compose.ui.platform.LocalDensity.current
    // Its own full-screen window, like the vault reveal: above the tabs, the Continue bar and every screen (the emulator
    // found the buttons hidden under the tabs when it sat in the app's content). Back is the card's own (skip, then close).
    androidx.compose.ui.window.Dialog(
        onDismissRequest = {},
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false, dismissOnBackPress = false,
        ),
    ) {
        // A Dialog gets its own LocalDensity, which would drop the app's text size (P6-02p lesson).
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides density) {
            androidx.compose.runtime.key(shown) { DoneCardOverlay(shown, state) }
        }
    }
}

@Composable
private fun DoneCardOverlay(s: DoneSession, app: com.hobbies.tracker.ui.AppState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val look = remember(Skins.current) { doneLook() }
    val showMs = DoneCardRules.showMs(s.mode) * DoneCard.slowForTest.coerceIn(1, 20)
    val clock = remember(s) { Animatable(if (showMs == 0) 1f else 0f) }
    var resting by remember(s) { mutableStateOf(showMs == 0) }
    val moving = s.mode == DoneCardRules.Mode.FULL || s.mode == DoneCardRules.Mode.CALM
    // A gentle loop after the show (breathing hero, drifting light); none when nothing may move.
    val idle = remember(s) { Animatable(0f) }
    LaunchedEffect(s) {
        DoneCard.phase = if (showMs == 0) "rest" else "show"
        // A Skip snaps the clock, which cancels this animation; the card rests either way.
        if (showMs > 0) try { clock.animateTo(1f, tween(showMs, easing = LinearEasing)) } catch (e: kotlinx.coroutines.CancellationException) {
            if (!kotlinx.coroutines.currentCoroutineContext().isActive) throw e // the card closed: stop here
        }
        resting = true; DoneCard.phase = "rest"
    }
    LaunchedEffect(s, resting) {
        if (resting && moving) while (true) { idle.animateTo(idle.value + 1f, tween(4_000, easing = LinearEasing)) }
    }
    val skip: () -> Unit = { if (!resting) { DoneCard.skips++; resting = true; DoneCard.phase = "rest"; scope.launch { clock.snapTo(1f) } } }
    val close: () -> Unit = { DoneCard.closes++; DoneCard.close() }
    BackHandler { if (!resting) skip() else close() }
    val p = clock.value
    // Seconds of the idle loop, read only inside drawing and layer blocks: the resting card redraws, never recomposes.
    val tNow: () -> Float = { idle.value * 4f }
    val calm = s.night
    val (head, sub) = DoneCardRules.header(look.index, s.night)
    // Where the found card leaves the hero and where its row's thumbnail sits (root coordinates), for the flight.
    var origin by remember { mutableStateOf(Rect.Zero) }
    var heroBox by remember { mutableStateOf(Rect.Zero) }
    var target by remember { mutableStateOf<Rect?>(null) }
    val plate = SkinArt.remember(look.plate)
    val figure = rememberDoneFigure(s.level)
    val burstAt = 0.42f
    val flies = s.mode == DoneCardRules.Mode.FULL && s.lines.any { it.kind == "found" }

    Box(
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.boundsInRoot() }
            .background(C.Bg.copy(alpha = 0.97f * DoneCardRules.beat(p, 0f, 0.12f).coerceAtLeast(if (showMs == 0) 1f else 0f)))
            // A tap anywhere during the show skips to the finished card (not a clickable: the buttons stay their own nodes).
            .pointerInput(s) { detectTapGestures { skip() } }
            .semantics { paneTitle = head },
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // ---- the scene: the skin's stage, its opener, the hero
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onGloballyPositioned { heroBox = it.boundsInRoot() }) {
                val bgIn = DoneCardRules.beat(p, 0f, 0.18f)
                Canvas(Modifier.fillMaxSize()) {
                    plate?.let { drawPlate(it, 1.1f - 0.06f * DoneCardRules.beat(p, 0f, 1f), bgIn) }
                    if (calm) drawRect(Color(0xFF040816).copy(alpha = 0.5f))
                    drawRect(Brush.verticalGradient(0.6f to Color.Transparent, 1f to C.Bg.copy(alpha = 0.85f)))
                    opener(look, calm, s.mode == DoneCardRules.Mode.FULL, DoneCardRules.beat(p, 0.05f, 0.3f), tNow())
                }
                // The hero: enters large, then steps back as the card rises (a short camera pull-back).
                val enter = DoneCardRules.beat(p, 0.08f, 0.18f)
                val pull = 1.18f - 0.18f * DoneCardRules.beat(p, 0.28f, 0.24f)
                if (figure != null) Image(
                    figure, null,
                    Modifier.align(Alignment.BottomCenter).fillMaxHeight(0.74f).padding(bottom = 10.dp)
                        .graphicsLayer {
                            val breath = if (moving && resting) 1f + 0.008f * sin(tNow() * 1.6f) else 1f
                            alpha = enter; scaleX = pull; scaleY = pull * breath
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                            translationY = (1f - enter) * 40f
                        },
                    contentScale = ContentScale.Fit,
                )
                // The moment's light on top of the hero: a burst for a find or a win, a lantern glow at night.
                Canvas(Modifier.fillMaxSize()) {
                    val t = tNow()
                    val hand = Offset(size.width * 0.62f, size.height * 0.62f)
                    if (calm) {
                        val a = 0.22f + 0.06f * sin(t * 2.1f)
                        drawCircle(Brush.radialGradient(listOf(Color(0xFFFFC46E).copy(alpha = a), Color.Transparent), hand, size.minDimension * 0.42f), size.minDimension * 0.42f, hand)
                        fireflies(t, look.accent)
                    } else if (s.mode == DoneCardRules.Mode.FULL && s.action != DoneCardRules.Action.PRIZE) {
                        burst(hand, p - burstAt, look.spark)
                    } else if (s.mode == DoneCardRules.Mode.FULL) {
                        val g = DoneCardRules.beat(p, 0.4f, 0.2f) * (1f - DoneCardRules.beat(p, 0.6f, 0.3f))
                        drawCircle(Brush.radialGradient(listOf(look.accent.copy(alpha = 0.5f * g), Color.Transparent), hand, 160.dp.toPx()), 160.dp.toPx(), hand)
                    }
                    if (moving && !calm) motes(t + p * 3f, look.glow)
                }
                // The header.
                val hIn = DoneCardRules.beat(p, 0.1f, 0.16f)
                Column(
                    Modifier.align(Alignment.TopCenter).padding(top = 18.dp).graphicsLayer { alpha = hIn; translationY = (1f - hIn) * -24f; scaleX = 0.92f + 0.08f * hIn; scaleY = scaleX },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(if (look.index == 0) head.uppercase() else head, color = C.Text, style = W1.page.copy(fontWeight = FontWeight.Black, shadow = androidx.compose.ui.graphics.Shadow(Color.Black, Offset(0f, 3f), 18f)),
                        textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
                    Text(sub, color = look.accent, style = W1.meta.copy(fontWeight = FontWeight.Bold, letterSpacing = 3.sp, shadow = androidx.compose.ui.graphics.Shadow(Color.Black, Offset(0f, 1f), 8f)))
                }
                if (!resting) Text(
                    "Skip ›", color = C.Muted, style = W1.meta,
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .clickable(onClickLabel = "Skip the animation", role = Role.Button) { skip() }.padding(12.dp),
                )
            }
            // ---- the card: what you did, what it earned, the next step
            val up = DoneCardRules.beat(p, 0.26f, 0.18f)
            val shape = RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.sheet)
            Column(
                Modifier.padding(horizontal = 12.dp).padding(bottom = 10.dp).fillMaxWidth()
                    .graphicsLayer { translationY = (1f - up) * 900f; alpha = if (up > 0f) 1f else 0f }
                    .background(C.Sheet.copy(alpha = 0.94f), shape).border(1.dp, C.Line, shape)
                    .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.62f).dp).padding(18.dp),
            ) {
              // The lines scroll on a short screen; the buttons below always stay in view.
              Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(if (calm) "SAVED FOR TONIGHT" else "WHAT YOU DID", color = look.accent, style = W1.meta.copy(fontWeight = FontWeight.Bold, letterSpacing = 2.sp))
                Text(DoneCardRules.minutes(s.minutes), color = C.Text, style = W1.page.copy(fontSize = 28.sp, lineHeight = 32.sp))
                Text("${s.title} · ${s.moment.label}", color = C.Muted, style = W1.secondary, maxLines = 2)
                s.lines.forEachIndexed { i, l ->
                    val k = DoneCardRules.beat(p, 0.36f + i * 0.05f, 0.1f)
                    Row(
                        Modifier.padding(top = 10.dp).fillMaxWidth().graphicsLayer { alpha = k; translationX = (1f - k) * 40f },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(36.dp).background(C.Track, RoundedCornerShape(10.dp)).border(1.dp, C.Line, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                            Text(lineIcon(l.kind), fontSize = 17.sp)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            val shown = if ((l.kind == "xp" || l.kind == "level") && s.bar != null) countUp(l.title, DoneCardRules.beat(p, 0.42f, 0.32f)) else l.title
                            Text(shown, color = if (l.rare) C.Selection else C.Text, style = W1.action.copy(fontWeight = FontWeight.Bold))
                            Text(l.sub, color = C.Muted, style = W1.meta)
                            if ((l.kind == "xp" || l.kind == "level") && s.bar != null) {
                                val f = DoneCardRules.beat(p, 0.42f, 0.32f)
                                val (from, to) = s.bar
                                val w = if (l.kind == "level") (if (f < 0.5f) from + (1f - from) * f * 2f else to * (f - 0.5f) * 2f) else from + (to - from) * f
                                Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(7.dp).background(C.Track, RoundedCornerShape(4.dp))) {
                                    Box(Modifier.fillMaxWidth(w.coerceIn(0f, 1f)).height(7.dp).background(Brush.horizontalGradient(listOf(C.Violet, look.accent)), RoundedCornerShape(4.dp)))
                                }
                            }
                        }
                        if (l.kind == "found" && l === s.lines.firstOrNull { it.kind == "found" }) {
                            val landed = !flies || p >= 0.9f
                            Box(Modifier.size(width = 34.dp, height = 48.dp).onGloballyPositioned { target = it.boundsInRoot() }.graphicsLayer { alpha = if (landed) 1f else 0f }) {
                                Canvas(Modifier.fillMaxSize()) { goldCard(look.accent, if (moving) tNow() * 40f else 0f) }
                            }
                        }
                    }
                }
                val nk = DoneCardRules.beat(p, 0.66f, 0.12f)
                s.next?.let { n ->
                    Row(
                        Modifier.padding(top = 14.dp).fillMaxWidth().graphicsLayer { alpha = nk }.background(C.Track, RoundedCornerShape(12.dp))
                            .border(1.dp, C.Line, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("🧭", fontSize = 18.sp); Spacer(Modifier.width(10.dp))
                        Column { Text(if (calm) "Next time (tomorrow)" else "Next time", color = C.Muted, style = W1.meta); Text(n, color = C.Text, style = W1.action.copy(fontWeight = FontWeight.Bold)) }
                    }
                }
              }
                val bk = DoneCardRules.beat(p, 0.75f, 0.12f)
                Row(Modifier.padding(top = 14.dp).fillMaxWidth().graphicsLayer { alpha = bk; translationY = (1f - bk) * 20f }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val btn = RoundedCornerShape(com.hobbies.tracker.ui.theme.Radius.button)
                    Box(
                        Modifier.weight(1f).heightIn(min = 48.dp).background(C.Violet, btn)
                            .clickable(onClickLabel = "Close", role = Role.Button) { if (resting) close() else skip() },
                        contentAlignment = Alignment.Center,
                    ) { Text(if (calm) "Good night" else "Done for now", color = C.OnPrimary, style = W1.action.copy(fontWeight = FontWeight.ExtraBold)) }
                    // At night the card only offers the stop: "one more" is for the daytime (calm bedtime, D991).
                    if (!calm) Box(
                        Modifier.weight(1f).heightIn(min = 48.dp).border(1.5.dp, C.Violet, btn)
                            .clickable(onClickLabel = "Start another session of ${s.title}", role = Role.Button) {
                                // A tap while the buttons are still fading in only skips the show (no surprise new timer).
                                if (!resting) { skip(); return@clickable }
                                DoneCard.oneMore++; close()
                                // On the app's scope (it outlives this card), with the same words as Home's timer (D924).
                                app.scope.launch {
                                    val ok = com.hobbies.tracker.system.Timer.start(ctx.applicationContext, s.itemId)
                                    app.toast(if (ok) "Timer started. It keeps running in your notifications." else com.hobbies.tracker.ui.NOT_SAVED)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Text("One more", color = C.Violet, style = W1.action.copy(fontWeight = FontWeight.ExtraBold)) }
                }
            }
        }
        // The found card's flight: it rises out of the hero's moment, turns, and lands in its row (FULL only).
        if (flies) {
            val f = ((p - 0.46f) / 0.44f)
            val to = target
            if (f in 0f..1f && to != null && heroBox != Rect.Zero) Canvas(Modifier.fillMaxSize()) {
                val start = Offset(heroBox.left + heroBox.width * 0.62f, heroBox.top + heroBox.height * 0.62f) - origin.topLeft
                val mid = Offset(heroBox.left + heroBox.width * 0.56f, heroBox.top + heroBox.height * 0.3f) - origin.topLeft
                val end = to.center - origin.topLeft
                val u = DoneCardRules.beat(f, 0f, 0.45f); val v = DoneCardRules.beat(f, 0.45f, 0.55f)
                val pos = start + (mid - start) * u + (end - mid) * v
                val sz = 1.9f - 0.9f * v
                val turn = abs(cos(f * PI.toFloat() * 3f) * (1f - v) + v).coerceAtLeast(0.05f)
                translate(pos.x, pos.y) { scale(sz * turn, sz, Offset.Zero) { translate(-to.width / 2f, -to.height / 2f) { goldCard(look.accent, f * 180f, Size(to.width, to.height)) } } }
            }
        }
    }
}

/** The hero's still picture for the card: the owner's own cut-out figure (D197/D318) when ready, else the still Knight. */
@Composable
private fun rememberDoneFigure(level: Int): ImageBitmap? {
    val ctx = LocalContext.current
    val st = ctx.rpgStore.state.value
    val own by produceState<ImageBitmap?>(null, st.identity, st.wardrobe.shown) {
        value = if (!com.hobbies.tracker.generation.HeroCreator.enabled) null else withContext(Dispatchers.IO) {
            runCatching { com.hobbies.tracker.generation.HeroCreator.figure(ctx, st) { it.hasAlpha() }?.asImageBitmap() }.getOrNull()
        }
    }
    return own ?: SkinArt.remember(SkinHeroRules.knight(level))
}

private fun lineIcon(kind: String) = when (kind) {
    "xp" -> "⭐"; "level" -> "⬆️"; "gold" -> "🪙"; "found" -> "🃏"; "streak" -> "🔥"; "waiting" -> "🌙"; else -> "🎁"
}

/** "+120 XP" counted up from 0 with [f] (other text is shown as it is). */
private val XP_TEXT = Regex("^(\\D*)(\\d+)( XP.*)$")

private fun countUp(text: String, f: Float): String {
    val m = XP_TEXT.find(text) ?: return text
    val n = m.groupValues[2].toIntOrNull() ?: return text
    return m.groupValues[1] + (n * f).toInt() + m.groupValues[3]
}

private fun DrawScope.drawPlate(img: ImageBitmap, zoom: Float, alpha: Float) {
    val s = maxOf(size.width / img.width, size.height / img.height) * zoom
    val w = img.width * s; val h = img.height * s
    drawImage(
        img, srcOffset = androidx.compose.ui.unit.IntOffset.Zero, srcSize = androidx.compose.ui.unit.IntSize(img.width, img.height),
        dstOffset = androidx.compose.ui.unit.IntOffset(((size.width - w) / 2f).toInt(), (size.height - h).toInt()),
        dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), h.toInt()), alpha = alpha,
    )
}

/** D991: the skin's opener. Arena: a spotlight snaps on. Archipelago: a sun path on the water. Orbit: the ring ignites. */
private fun DrawScope.opener(look: DoneLook, night: Boolean, full: Boolean, on0: Float, t: Float) {
    val on = if (night) on0 * 0.4f else on0
    if (on <= 0f) return
    val cx = size.width / 2f
    val fy = size.height * look.floor
    when (look.index) {
        1 -> {
            for (i in 0 until 40) {
                val y = fy - 30f + i * 5.2f * density / 2f
                val w = (10f + i * 3.4f) * density / 2f * (0.6f + 0.4f * sin(t * 3f + i * 1.7f))
                drawRect(Color(0xFFFFD27A).copy(alpha = ((0.30f - i * 0.006f) * on).coerceAtLeast(0f)), Offset(cx - w / 2f + sin(t * 2f + i) * 6f, y), Size(w, 1.6f * density / 2f))
            }
            val c = Offset(cx, fy - size.height * 0.3f)
            drawCircle(Brush.radialGradient(listOf(Color(0xFFFFC86E).copy(alpha = 0.32f * on), Color.Transparent), c, size.minDimension * 0.6f), size.minDimension * 0.6f, c)
        }
        2 -> {
            val r = size.minDimension * 0.42f
            val c = Offset(cx, fy - size.height * 0.36f)
            drawCircle(Brush.radialGradient(0.55f to Color.Transparent, 0.8f to look.glow.copy(alpha = 0.22f * on), 1f to Color.Transparent, center = c, radius = r * 1.35f), r * 1.35f, c)
            val sweep = 360f * on
            drawArc(look.glow.copy(alpha = 0.9f * on), -90f, sweep, false, c - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round))
            val r2 = r + 12.dp.toPx()
            drawArc(look.glow.copy(alpha = 0.35f * on), 90f, sweep, false, c - Offset(r2, r2), Size(2 * r2, 2 * r2), style = Stroke(1.2.dp.toPx()))
            if (full && !night) {
                val a = (-90f + sweep + t * 90f) * PI.toFloat() / 180f
                drawCircle(Color.White, 4.5.dp.toPx(), c + Offset(r * cos(a), r * sin(a)))
            }
        }
        else -> {
            val flick = 1f + 0.04f * sin(t * 9f)
            val path = Path().apply { moveTo(cx - 16.dp.toPx(), 0f); lineTo(cx + 16.dp.toPx(), 0f); lineTo(cx + 120.dp.toPx(), fy); lineTo(cx - 120.dp.toPx(), fy); close() }
            drawPath(path, Brush.verticalGradient(0f to Color.Transparent, 0.25f to look.glow.copy(alpha = 0.28f * on * flick), 1f to look.glow.copy(alpha = 0.10f * on), endY = fy))
            scale(1f, 0.22f, Offset(cx, fy)) {
                drawCircle(Brush.radialGradient(listOf(look.glow.copy(alpha = 0.45f * on), Color.Transparent), Offset(cx, fy), 140.dp.toPx()), 140.dp.toPx(), Offset(cx, fy))
            }
        }
    }
}

/** The moment's burst: sparks thrown up and falling back, and a short white flash. [b] = time since it began (0..). */
private fun DrawScope.burst(at: Offset, b: Float, colors: List<Color>) {
    if (b <= 0f || b > 0.5f) return
    val tt = b * 3.4f // seconds
    for (i in 0 until 60) {
        val a = -PI.toFloat() * (0.15f + 0.7f * rnd(i))
        val sp = (80f + 170f * rnd(i + 9)) * density / 2f
        val pos = at + Offset(cos(a) * sp * tt, sin(a) * sp * tt + 70f * density / 2f * tt * tt)
        drawCircle(colors[i % colors.size].copy(alpha = (1f - tt / 1.6f).coerceIn(0f, 1f)), (1.4f + 2.2f * rnd(i + 3)) * density / 2f * 2f, pos)
    }
    if (tt < 0.5f) drawCircle(Brush.radialGradient(listOf(Color(0xFFFFF0C8).copy(alpha = 0.9f * (1f - tt / 0.5f)), Color.Transparent), at, 130.dp.toPx()), 130.dp.toPx(), at)
}

private fun DrawScope.motes(t: Float, c: Color) {
    for (i in 0 until 26) {
        val x = rnd(i) * size.width + sin(t * 0.7f + i) * 14f
        val y = size.height - ((t * (10f + rnd(i + 1) * 14f) * density + rnd(i + 2) * size.height) % size.height)
        val a = 0.18f + 0.4f * abs(sin(t * 1.3f + i))
        drawCircle(c.copy(alpha = a), 1.3.dp.toPx(), Offset(x, y))
    }
}

private fun DrawScope.fireflies(t: Float, c: Color) {
    for (i in 0 until 14) {
        val x = rnd(i) * size.width + sin(t * 0.5f + i * 2f) * 20f
        val y = size.height * (0.2f + 0.6f * rnd(i + 5)) + cos(t * 0.4f + i) * 16f
        val a = 0.2f + 0.5f * abs(sin(t * 0.9f + i))
        drawCircle(Color(0xFFFFD278).copy(alpha = a), 1.8.dp.toPx(), Offset(x, y))
        drawCircle(c.copy(alpha = a * 0.15f), 6.dp.toPx(), Offset(x, y))
    }
}

/** A gold card face with a moving shine (code-drawn; the real card art is in the vault and the card book). */
private fun DrawScope.goldCard(edge: Color, shine: Float, s: Size = size) {
    val r = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx())
    val k = (shine % 360f) / 360f
    drawRoundRect(
        Brush.linearGradient(
            0f to Color(0xFF3A2A12), (0.3f + 0.3f * k) to Color(0xFFC99A3C), (0.37f + 0.3f * k) to Color(0xFFFFF4C4),
            (0.45f + 0.3f * k).coerceAtMost(1f) to Color(0xFF8A5A1C), 1f to Color(0xFF2B1D0C), start = Offset.Zero, end = Offset(s.width, s.height),
        ),
        size = s, cornerRadius = r,
    )
    drawRoundRect(edge, size = s, cornerRadius = r, style = Stroke(1.5.dp.toPx()))
}
