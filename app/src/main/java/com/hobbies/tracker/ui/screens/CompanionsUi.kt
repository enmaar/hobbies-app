package com.hobbies.tracker.ui.screens

import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.hobbies.tracker.appScope
import android.graphics.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.rpg.CompanionAction
import com.hobbies.tracker.rpg.CompanionPainter
import com.hobbies.tracker.rpg.CompanionRec
import com.hobbies.tracker.rpg.CompanionRig
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.LivingScene
import com.hobbies.tracker.rpg.SceneMotion
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * P5-08a (D217): the real companions in the living Hero scene. [shown] is set by the Hero screen (the companions with the
 * hero, newest activity first); at most [Companions.ON_SCREEN] stand around the hero at once and the rest rotate in. The
 * local creature is drawn (free, D221; paid pieces are P5-08b). Night: they sleep (D188). Driving: one still pose (D187).
 * Motion Off / Remove animations: one still pose. The frame loop belongs to the scene, so it stops off screen.
 */
object CompanionScene {
    /** Compose state (review r1 A-F7): with Motion Off a changed list still redraws the still scene. */
    var shown: List<CompanionRec> by mutableStateOf(emptyList())
    var driving: Boolean by mutableStateOf(false)
    /** Hobbies Test hook: frames painted with real companions, which ones stood in the last frame, the last action. */
    @Volatile var frames: Long = 0; private set
    @Volatile var lastDrawn: String = "none"; private set
    @Volatile var lastAction: String = "none"; private set
    @Volatile var lastPose: String = "none"; private set

    private val OFFSETS = floatArrayOf(0.45f, 0.95f, -0.6f)

    fun paint(c: Canvas, st: LivingScene.Stage, t: Float, still: Boolean) {
        val list = shown
        if (list.isEmpty()) return
        val night = com.hobbies.tracker.system.QuietHours.isQuiet()
        val frozen = still || driving
        val range = Companions.rotation(list.size, if (frozen) 0f else t)
        val unit = st.heroH * 0.34f
        val drawn = StringBuilder()
        for ((slot, k) in range.withIndex()) {
            val comp = list[k]
            val plan = com.hobbies.tracker.rpg.CompanionArt.drawPlan(comp)
            val u = if (plan == com.hobbies.tracker.rpg.BodyPlan.BIRD) unit * 0.85f else unit
            val x = CompanionRig.place(st.feetX, st.heroH, OFFSETS[slot % OFFSETS.size], st.w, u)
            val base = if (slot % 2 == 0) CompanionAction.IDLE else CompanionAction.WALK
            val action = Companions.action(night, base)
            val tt = if (frozen) 0f else t + slot * 1.3f
            val pose = CompanionRig.pose(plan, action, tt)
            // P5-08b (D386): the paid painted pieces of this title's form when they are imported and loaded, else the free creature.
            val paid = com.hobbies.tracker.rpg.CompanionArt.paidFor(comp.item, comp.form, comp.forms, plan)
            CompanionPainter.draw(c, CompanionRig.look(comp.seed), plan, CompanionRig.form(comp.form, comp.forms), pose, x, st.feetY, u, st.lightLeft, painted = paid)
            if (drawn.isNotEmpty()) drawn.append('|')
            drawn.append(comp.id).append(":f").append(comp.form)
            if (slot == 0) {
                lastAction = action.name
                lastPose = String.format(java.util.Locale.ROOT, "%.1f,%.3f,%.3f,%.4f", pose.turn[com.hobbies.tracker.rpg.Part.LEG_FRONT_NEAR] ?: pose.turn[com.hobbies.tracker.rpg.Part.WING_NEAR] ?: 0f, pose.dx, pose.dy, pose.sy)
            }
        }
        lastDrawn = drawn.toString()
        frames++
    }
}

/** P5-08a: the small line under the Hero card: who walks with the hero, "+N" more, and a waiting evolution. */
@Composable
internal fun CompanionLine(sr: com.hobbies.tracker.rpg.StableRewards, items: List<Item>, calm: Boolean, open: () -> Unit) {
    if (!Companions.active(sr)) return
    val with = remember(sr.companions, items) { Companions.withHero(sr, items) }
    if (with.isEmpty()) return
    val names = with.take(Companions.ON_SCREEN).joinToString(", ") { it.first.name }
    val more = with.size - Companions.ON_SCREEN
    val waiting = with.firstOrNull { Companions.pendingClips(it.first).isNotEmpty() }?.first
    val text = when {
        waiting != null && !calm -> "✨ ${waiting.name} reached a new form. Watch it in Companions."
        more > 0 -> "🐾 $names and +$more more walk with you."
        else -> "🐾 $names ${if (with.size == 1) "walks" else "walk"} with you."
    }
    Text(text, color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp).clickable(onClickLabel = "Open companions", onClick = open))
}

/** P5-08a: the rename dialog's companion and the save it was opened on (review r1 A-F10: bound to that save). */
internal object CompanionRename { var who: Pair<CompanionRec, com.hobbies.tracker.rpg.MarkGuard.Token?>? by mutableStateOf(null) }

/**
 * P5-08a: the Companions part of the Hero screen: every companion (the full list behind "+N"), its form, history, name and
 * signature move. One lazy row per companion (review r1 F4): only rows on screen are built, so a waiting evolution clip
 * plays only where it can be seen, and the sanctuary's companions stand still. Display only.
 */
internal fun LazyListScope.companionItems(sr: com.hobbies.tracker.rpg.StableRewards, items: List<Item>, state: AppState, prefs: Settings, readOnly: Boolean, hero: com.hobbies.tracker.rpg.RpgState? = null) {
    if (!Companions.active(sr)) {
        item(key = "companions") { Section("🐾 Companions") { Text("Your companions arrive after the next reward round.", color = C.Muted, fontSize = 13.sp) } }
        return
    }
    val with = Companions.withHero(sr, items)
    val sanctuary = Companions.sanctuary(sr, items)
    val waiting = Companions.waiting(sr, items)
    val memorial = Companions.memorial(sr, items)
    item(key = "companions") {
        Section("🐾 Companions") {
            Text("Every title you start brings its own companion. It grows as you go, and its last form comes only when you truly finish. While you really play, read or watch, companions sometimes go exploring and bring back a small gift (at most ${com.hobbies.tracker.rpg.Expeditions.DAILY_CAP} a day).", color = C.Muted, fontSize = 12.sp)
            // P5-10: what the expeditions brought back (derived from the paid gifts; keepsakes are cosmetic).
            if (hero != null && com.hobbies.tracker.rpg.Expeditions.on(sr, Long.MAX_VALUE)) {
                val trips = com.hobbies.tracker.rpg.Expeditions.trips(hero)
                val keeps = com.hobbies.tracker.rpg.Expeditions.keepsakes(hero)
                Text(if (trips == 0) "🧭 No expedition gifts yet." else "🧭 $trips expedition gift${if (trips == 1) "" else "s"} so far" + (if (keeps.isNotEmpty()) ". Keepsakes: " + keeps.takeLast(6).joinToString(", ") + (if (keeps.size > 6) " and ${keeps.size - 6} more" else "") else "."),
                    color = C.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
            if (with.isEmpty() && sanctuary.isEmpty() && memorial.isEmpty() && waiting.isEmpty()) Text("No companions yet. Start a title and one joins you.", color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            if (with.isNotEmpty()) Text("With you (${with.size})", color = C.Text, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        }
    }
    with.forEach { (c, i) -> item(key = "cmp-" + c.id) { CompanionRow(c, i, state, prefs, readOnly, lively = true, friends = com.hobbies.tracker.rpg.Expeditions.friends(c, with)) } }
    // P5-09 (D218): a title abandoned without a confirm on this phone (or by sync / web): its companion waits; only the owner
    // lets it fall here. Resuming the title brings it back to the hero.
    if (waiting.isNotEmpty()) item(key = "companions-waiting") {
        Column {
            Text("Waiting (${waiting.size})", color = C.Text, fontWeight = FontWeight.Bold)
            Text("Their titles were set aside. They wait for you: pick the title up again and they walk with you, or let them go to the memorial.", color = C.Muted, fontSize = 12.sp)
        }
    }
    waiting.forEach { (c, i) -> item(key = "cmp-" + c.id) { WaitingRow(c, i, state, readOnly) } }
    // P5-09 (VDES-07): the sanctuary in pages by media type (finished titles' companions, final form, standing still).
    if (sanctuary.isNotEmpty()) item(key = "companions-sanctuary") {
        Column {
            Text("Sanctuary (${sanctuary.size})", color = C.Text, fontWeight = FontWeight.Bold)
            Text("Companions of finished titles rest here in their final form. They are yours for good.", color = C.Muted, fontSize = 12.sp)
            val types = sanctuary.map { it.second.type }.distinct().sortedBy { it.ordinal }
            // Review r1 F2: a page whose type has left the sanctuary (or a single type left) shows all.
            val page = SanctuaryPage.type?.takeIf { p -> types.size > 1 && types.any { it.name == p } }
            if (types.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                (listOf(null) + types).forEach { t ->
                    val on = page == t?.name
                    Surface(shape = RoundedCornerShape(12.dp), color = if (on) C.Surface2 else C.Surface,
                        modifier = Modifier.clickable(onClickLabel = "Show ${t?.label ?: "all"}") { SanctuaryPage.type = t?.name }) {
                        Text(t?.label ?: "All", color = if (on) C.Text else C.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                    }
                }
            }
        }
    }
    val shown = SanctuaryPage.type?.takeIf { p -> sanctuary.map { it.second.type }.distinct().let { ts -> ts.size > 1 && ts.any { it.name == p } } }
    sanctuary.filter { shown == null || it.second.type.name == shown }
        .forEach { (c, i) -> item(key = "cmp-" + c.id) { CompanionRow(c, i, state, prefs, readOnly, lively = false) } }
    // P5-09 (D218): the memorial: every fall that stands, permanent (only restoring an older save shows that save).
    if (memorial.isNotEmpty()) item(key = "companions-memorial") {
        Column {
            Text("Memorial (${memorial.size})", color = C.Text, fontWeight = FontWeight.Bold)
            Text("Companions who fell when their titles were abandoned. Their story stays here, also after they come back.", color = C.Muted, fontSize = 12.sp)
        }
    }
    memorial.forEach { (c, i) -> item(key = "mem-" + c.id) { MemorialRow(c, i) } }
}

/** P5-09: the sanctuary page shown (a media type name, or null = all). Display state only. */
private object SanctuaryPage { var type: String? by mutableStateOf(null) }

/** P5-09: the waiting companion whose fall is being confirmed, with the save the dialog was opened on. */
private object LetFall { var who: Pair<CompanionRec, com.hobbies.tracker.rpg.MarkGuard.Token?>? by mutableStateOf(null) }

@Composable
private fun WaitingRow(c: CompanionRec, item: Item, state: AppState, readOnly: Boolean) {
    val ctx = LocalContext.current
    // Review r1 B-F3: a dialog left open when the row leaves the list (resumed elsewhere) never comes back by itself.
    androidx.compose.runtime.DisposableEffect(c.id) { onDispose { if (LetFall.who?.first?.id == c.id) LetFall.who = null } }
    Surface(shape = RoundedCornerShape(16.dp), color = C.Surface2, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(96.dp).height(76.dp)) { CompanionView(c, 0f, sleep = true, signature = 0, clipFrom = -1) {} }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, color = C.Text, fontWeight = FontWeight.Bold)
                    Text("Waiting · ${item.title}", color = C.Muted, fontSize = 12.sp)
                }
            }
            TextButton({ LetFall.who = c to ctx.rpgStore.identityToken() }, enabled = !readOnly) { Text("Let ${c.name} go…") }
        }
    }
    LetFall.who?.takeIf { it.first.id == c.id }?.let { (_, token) ->
        AlertDialog(
            onDismissRequest = { LetFall.who = null },
            title = { Text("Let ${c.name} fall?") },
            text = { Text("${item.title} is abandoned. ${c.name} will fall and rest in the memorial for good. If you pick ${item.title} up again, ${c.name} comes back.") },
            confirmButton = { TextButton({ LetFall.who = null; state.letFall(c.item, token) }) { Text("Let go") } },
            dismissButton = { TextButton({ LetFall.who = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MemorialRow(c: CompanionRec, item: Item?) {
    val df = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    val fallenNow = Companions.fallen(c)
    Surface(shape = RoundedCornerShape(16.dp), color = C.Surface, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            // A still, dimmed pose (the death scene itself comes later with its art).
            Box(Modifier.width(96.dp).height(76.dp).alpha(if (fallenNow) 0.4f else 0.85f)) { CompanionView(c, 0f, sleep = fallenNow, signature = 0, clipFrom = -1) {} }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("🕯 ${c.name}", color = C.Text, fontWeight = FontWeight.Bold)
                val title = item?.title ?: "a title"
                Companions.liveLife(c).forEach { e ->
                    Text(if (e.kind == Companions.FELL) "Fell on ${df.format(Date(e.at))} when $title was abandoned." else "Came back on ${df.format(Date(e.at))} when you picked $title up again.",
                        color = C.Muted, fontSize = 12.sp)
                }
                if (fallenNow) Text("Pick $title up again to bring ${c.name} back.", color = C.Faint, fontSize = 11.sp)
            }
        }
    }
}

@Composable
internal fun CompanionRenameDialog(state: AppState, readOnly: Boolean) {
    val ctx = LocalContext.current
    val (c, token) = CompanionRename.who ?: return
    var text by remember(c.id) { mutableStateOf(c.name) }
    var saving by remember(c.id) { mutableStateOf(false) }
    val clean = Companions.cleanName(text)
    AlertDialog(
        onDismissRequest = { if (!saving) CompanionRename.who = null },
        title = { Text("Rename ${c.name}") },
        text = {
            // The name field takes the focus (keyboard up), so typing goes straight in.
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            OutlinedTextField(text, { text = it.take(Companions.NAME_MAX) }, singleLine = true, label = { Text("Name") },
                modifier = Modifier.focusRequester(focus))
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        },
        confirmButton = {
            TextButton({
                // ChatGPT F07: the save runs in the app's scope (it outlives this dialog and the row) and the dialog closes
                // only once the save has finished.
                saving = true
                val name = text
                ctx.appScope.launch {
                    try { HeroCreator.words(ctx.rpgStore.changeCompanions(token) { Companions.rename(it, c.item, name) })?.let { state.toast(it) } }
                    finally { saving = false; if (CompanionRename.who?.first?.id == c.id) CompanionRename.who = null }
                }
            }, enabled = clean != null && !readOnly && !saving) { Text(if (saving) "Saving…" else "Save") }
        },
        dismissButton = { TextButton({ CompanionRename.who = null }, enabled = !saving) { Text("Cancel") } },
    )
}

@Composable
private fun CompanionRow(c: CompanionRec, item: Item?, state: AppState, prefs: Settings, readOnly: Boolean, lively: Boolean, friends: List<CompanionRec> = emptyList()) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val motion = com.hobbies.tracker.ui.fx.LocalMotion.current
    val pending = Companions.pendingClips(c)
    val still = motion == MotionLevel.OFF
    val driving = false // D884 (owner): companions move while driving too
    // Review r2: the rename dialog lives with the row that opened it, so it shows even when the header is scrolled away.
    if (CompanionRename.who?.first?.id == c.id) CompanionRenameDialog(state, readOnly)
    // P5-15 low: observe the Hobbies Test clock (the paint loop reads it every frame), so a test hook that moves it into or
    // out of quiet hours updates the sleeping pose at once. The real app never sets it (null = the real clock).
    val testClock by com.hobbies.tracker.system.QuietHours.clockForTestFlow.collectAsState()
    val night = com.hobbies.tracker.system.QuietHours.isQuiet(testClock ?: java.time.LocalTime.now())
    val canPlay = pending.isNotEmpty() && !readOnly && Companions.clipMayPlay(driving = driving, night = night, still = still)
    // Lively rows move; a sanctuary row stands still unless its evolution clip plays. Driving: still (D187).
    val speed = when {
        still || driving -> 0f
        !lively && !canPlay -> 0f
        motion == MotionLevel.CALM -> 0.5f
        else -> 1f
    }
    var signature by remember(c.id) { mutableStateOf(0) }
    // ChatGPT F04: the save token, the companion and the exact evolutions a clip shows are taken when it STARTS; the end
    // marks only those (a restore or replacement in between voids it; a form that arrived meanwhile keeps waiting).
    val started = remember(c.id) { arrayOfNulls<Pair<com.hobbies.tracker.rpg.MarkGuard.Token?, Set<String>>>(1) }
    fun markShown(start: Pair<com.hobbies.tracker.rpg.MarkGuard.Token?, Set<String>>?) {
        val (token, ids) = start ?: return
        val cid = c.id
        val seed = c.seed
        ctx.appScope.launch { HeroCreator.words(ctx.rpgStore.changeCompanions(token) { Companions.markShownFor(it, cid, seed, ids) })?.let { state.toast(it) } }
    }
    Surface(shape = RoundedCornerShape(16.dp), color = C.Surface2, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(120.dp).height(96.dp)) {
                    CompanionView(c, speed, sleep = night, signature = signature, clipFrom = if (canPlay) pending.first().form - 1 else -1,
                        onClipStart = { started[0] = ctx.rpgStore.identityToken() to pending.map { it.id }.toSet() },
                        mayFinish = { !com.hobbies.tracker.system.QuietHours.isQuiet() }) { markShown(started[0].also { started[0] = null }) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.name, color = C.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("Form ${c.form + 1} of ${c.forms}" + (item?.let { " · ${it.title}" } ?: ""), color = C.Muted, fontSize = 12.sp)
                    if (c.legacy) Text("Joined from a title you finished earlier.", color = C.Muted, fontSize = 12.sp)
                    // P5-10: specialty and friendships are flavour only (no number reads them).
                    val sp = com.hobbies.tracker.rpg.Expeditions.specialty(c)
                    Text(sp.label + (if (friends.isNotEmpty()) " · friends with " + friends.joinToString(", ") { it.name } else ""), color = C.Muted, fontSize = 12.sp)
                    if (Companions.falls(c).isNotEmpty()) Text("Came back from the memorial.", color = C.Muted, fontSize = 12.sp)
                    if (pending.isNotEmpty() && !canPlay) Text(
                        if (still) "✨ A new form. Animations are off, so it shows as it is now." else "✨ A new form is waiting. It shows at a calmer moment.",
                        color = C.Muted, fontSize = 12.sp)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                // Review r1 B-F4: with animations off the clip never plays, so the new form can simply be marked seen.
                if (pending.isNotEmpty() && still && !readOnly) TextButton({ markShown(ctx.rpgStore.identityToken() to pending.map { it.id }.toSet()) }) { Text("Seen") }
                TextButton({ signature++ }, enabled = speed > 0f || lively && !still && !driving) { Text("Signature move") }
                TextButton({ CompanionRename.who = c to ctx.rpgStore.identityToken() }, enabled = !readOnly) { Text("Rename") }
                TextButton({}, enabled = false) { Text("Talk (later)") }
            }
            val df = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
            c.evos.forEach { e ->
                Text("Form ${e.form + 1}: " + (if (e.base) "already reached when ${c.name} joined" else "reached ${df.format(Date(e.at))}"), color = C.Muted, fontSize = 11.sp)
            }
        }
    }
}

/**
 * One companion drawn on its own (the Companions list): idle (or asleep), a signature move after [signature] changes, and
 * the local evolution clip from form [clipFrom] when >= 0 (about 3 s at full speed; tapping the picture skips it).
 * [onClipDone] once it ends. The motion clock is read only while drawing (review r1 F4: no recomposition per frame);
 * [speed] 0 = one still pose and no frame loop.
 */
@Composable
internal fun CompanionView(c: CompanionRec, speed: Float, sleep: Boolean, signature: Int, clipFrom: Int,
                           onClipStart: () -> Unit = {}, mayFinish: () -> Boolean = { true }, onClipDone: () -> Unit) {
    var t by remember { mutableFloatStateOf(0f) }
    // ChatGPT F06: a clip counts as seen only while it really is on screen (most of the picture inside the window, not
    // scrolled away) and the app is in the foreground; losing either stops the clip, and it starts over next time.
    var onScreen by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, _ -> resumed = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }
        lifecycle.addObserver(obs)
        resumed = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        onDispose { lifecycle.removeObserver(obs); resumed = false }
    }
    var sigAt by remember(c.id) { mutableFloatStateOf(-99f) }
    var clipAt by remember(c.id, clipFrom) { mutableFloatStateOf(Float.NaN) }
    var clipDone by remember(c.id, clipFrom) { mutableStateOf(false) }
    val done = androidx.compose.runtime.rememberUpdatedState(onClipDone)
    LaunchedEffect(signature) { if (signature > 0) sigAt = t }
    val fps = com.hobbies.tracker.ui.fx.PowerSave.fps // P6-12 (D711): half the frames while battery saver is on
    LaunchedEffect(speed, fps) {
        if (speed == 0f) return@LaunchedEffect
        var last = 0L
        var clock = t
        while (true) {
            withFrameNanos { now ->
                if (SceneMotion.frameDue(now, last, fps)) {
                    if (last != 0L) clock += (now - last) / 1_000_000_000f * speed
                    last = now
                    t = clock
                }
            }
            kotlinx.coroutines.delay(SceneMotion.frameSleepMs(fps))
        }
    }
    val playing = clipFrom >= 0 && !clipDone && speed > 0f && onScreen && resumed
    val start = androidx.compose.runtime.rememberUpdatedState(onClipStart)
    val may = androidx.compose.runtime.rememberUpdatedState(mayFinish)
    LaunchedEffect(playing) {
        if (!playing) { clipAt = Float.NaN; return@LaunchedEffect }
        clipAt = t
        start.value()
        kotlinx.coroutines.delay((CompanionRig.CLIP_S / speed * 1000f).toLong() + 100L)
        // Quiet hours may have begun while it played (not a Compose state): then it is not counted and waits.
        if (!may.value()) { clipAt = Float.NaN; return@LaunchedEffect }
        clipDone = true
        done.value()
    }
    val plan = com.hobbies.tracker.rpg.CompanionArt.drawPlan(c)
    val look = remember(c.seed) { CompanionRig.look(c.seed) }
    val skip = Modifier.semantics { contentDescription = "${c.name}, form ${c.form + 1} of ${c.forms}" }
        .then(if (playing) Modifier.clickable(onClickLabel = "Skip") { clipDone = true; done.value() } else Modifier)
    val seen = Modifier.onGloballyPositioned { lc ->
        val b = lc.boundsInWindow()
        onScreen = lc.isAttached && lc.size.height > 0 && b.height >= lc.size.height * 0.6f && b.width >= lc.size.width * 0.6f
    }
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize().then(seen).then(skip)) {
        val time = t
        val action = when {
            sleep -> CompanionAction.SLEEP
            time - sigAt in 0f..2.4f -> CompanionAction.SIGNATURE
            else -> CompanionAction.IDLE
        }
        val pose = CompanionRig.pose(plan, action, if (speed == 0f) 0f else time)
        val clip = if (playing && !clipAt.isNaN()) CompanionRig.clip(time - clipAt).takeIf { !it.done } else null
        val unit = size.height * 0.62f
        drawIntoCanvas { cv ->
            val from = clipFrom.coerceIn(0, c.forms - 1)
            CompanionPainter.draw(cv.nativeCanvas, look, plan, CompanionRig.form(c.form, c.forms), pose, size.width / 2f, size.height * 0.92f, unit, true,
                clip, if (clip != null) CompanionRig.form(from, c.forms) else null,
                painted = com.hobbies.tracker.rpg.CompanionArt.paidFor(c.item, c.form, c.forms, plan),
                fromPainted = if (clip != null) com.hobbies.tracker.rpg.CompanionArt.paidFor(c.item, from, c.forms, plan) else null)
        }
    }
}
