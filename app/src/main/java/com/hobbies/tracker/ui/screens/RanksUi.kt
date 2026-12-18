package com.hobbies.tracker.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Ascension
import com.hobbies.tracker.rpg.AscensionRanks
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.HeroArt
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch

/**
 * P6-11 (D269 A, save-free part): the endgame ranks on the Hero screen, behind a Settings switch that is off by default.
 * Display only: worked out from the saved hero's level every time; nothing is paid, claimed, saved or synced, and no
 * rank changes level, XP, gold, gear, cards or home. The aura is code-drawn (no picture, no AI, no money).
 */
object RanksPreview {
    /** Hobbies Test only: show the ranks as if the hero were this level (memory only, never saved). Null = the real hero. */
    var level by mutableStateOf<Int?>(null)

    fun view(h: Hero): AscensionRanks.View =
        level?.takeIf { BuildConfig.IS_TEST }?.let { AscensionRanks.view(it, 0) } ?: AscensionRanks.view(h)

    /**
     * P6-11b: the rank the badge and aura show = the ranks the owner TOOK (the saved marks); a reached rank shows
     * nothing until it is taken. The test preview shows its reached rank as taken (memory only).
     */
    fun held(h: Hero): AscensionRanks.View {
        val v = view(h)
        val n = if (level != null && BuildConfig.IS_TEST) v.reached else Ascension.held(h.state.stable).coerceAtMost(AscensionRanks.ALL.size)
        return AscensionRanks.View(v.level, AscensionRanks.ALL.getOrNull(n - 1), AscensionRanks.ALL.getOrNull(n))
    }

    /** Hobbies Test only (P611Hooks): what the last tap on the Overview card answered. */
    @Volatile var lastResult: String? = null
}

/** The badge line under the hero's name (nothing below level 30). The Hero screen calls it only with the switch on. */
@Composable
fun RankBadge(h: Hero) {
    val v = RanksPreview.held(h)
    val readOnly by LocalContext.current.rpgStore.readOnly.collectAsState()
    val avail = if (RanksPreview.level == null && !readOnly) Ascension.available(h.state) else null
    AscensionRanks.badge(v)?.let { badge ->
        Text(badge, color = C.Amber, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
            modifier = Modifier.padding(top = 2.dp).semantics {
                contentDescription = AscensionRanks.spoken(v) + (avail?.let { ". Rank $it reached, you can take it on Overview" } ?: "")
            })
    }
    // P6-11b: a quiet fact, never a pop-up or a countdown (also not in the car or at bedtime: it is only a line).
    avail?.let { n ->
        Text("Ascension available: ${AscensionRanks.ALL[n - 1].name} (Overview)", color = C.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * The rank aura: a soft ring of light on the ground at the hero's feet, a faint glow and rising motes, more at higher
 * ranks. Drawn over the picture, so the glow stays faint (the figure stays clear). Decorative: no TalkBack stop (the
 * badge says the rank). It moves gently only with Motion Full, outside quiet hours and while not driving; otherwise it is
 * still. The Hero screen calls it only with the switch on ([prefs] = the settings it already read).
 */
@Composable
fun RankAura(h: Hero, dressed: Hero, sky: String, figure: Boolean, prefs: Settings, modifier: Modifier = Modifier) {
    val n = RanksPreview.held(h).reached
    if (n == 0) return
    val ctx = LocalContext.current
    // Where the hero stands in the 720 x 400 picture: worked out once per look and sky, not on every frame.
    val feet = remember(dressed.cls, sky, figure) { HeroArt.heroFeet(ctx, dressed, 720, 400, sky, figure) }
    val moving = LocalMotion.current == MotionLevel.FULL && !Motion.nightOrDriving(prefs)
    val t = if (moving) rememberInfiniteTransition(label = "rank aura").animateFloat(0f, 1f, infiniteRepeatable(tween(7_000, easing = LinearEasing), RepeatMode.Reverse), label = "t").value else 0.5f
    val gold = Color(0xFFFFD27A)
    Canvas(modifier) {
        val k = size.width / 720f
        val x = feet[0] * k; val ground = feet[1] * k; val tall = feet[2] * k
        // A faint glow around the lower body (kept low: it sits over the painted figure).
        val glowAt = Offset(x, ground - tall * 0.2f)
        val glowR = tall * (0.40f + 0.03f * n)
        drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = (0.08f + 0.025f * n) * (0.85f + 0.15f * t)), Color.Transparent), center = glowAt, radius = glowR), radius = glowR, center = glowAt)
        // The ground ring: one ring per rank up to three, flattened like a circle seen from the side.
        val rw = tall * (0.42f + 0.03f * n); val rh = rw * 0.22f
        repeat(minOf(n, 3)) { i ->
            val s = 1f + i * 0.18f
            drawOval(gold.copy(alpha = (0.55f - i * 0.15f) * (0.85f + 0.15f * t)), topLeft = Offset(x - rw * s, ground - rh * s), size = Size(2 * rw * s, 2 * rh * s), style = Stroke(width = 2.dp.toPx()))
        }
        // Motes rising around the hero: two per rank.
        repeat(2 * n) { i ->
            val a = (i * 0.618f) % 1f
            val rise = ((a + t * 0.25f) % 1f)
            val mx = x + (a - 0.5f) * rw * 1.8f
            val my = ground - rise * tall * 0.9f
            drawCircle(gold.copy(alpha = 0.6f * (1f - rise)), radius = 2.dp.toPx(), center = Offset(mx, my))
        }
    }
}

/**
 * The Overview card (shown only with the switch on): every rank and the level it starts at, which ones are reached and
 * taken, the opt-in tap for the next reached rank (P6-11b, never forced), its Undo inside the window, and the monuments
 * of the ranks taken. Looks only: nothing is paid, and no rank changes level, XP, gold, gear, cards or home.
 */
@Composable
fun RanksOverviewCard(h: Hero, readOnly: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val v = RanksPreview.view(h)
    val held = RanksPreview.held(h).reached
    val preview = RanksPreview.level != null
    val next = if (preview || readOnly) null else Ascension.available(h.state)
    val undo = if (preview || readOnly) null else Ascension.undoable(h.state, System.currentTimeMillis())
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // Review F2/F4: the tap is bound to the hero this card was drawn from (a restore or online copy since then voids it).
    val token = remember(h.state) { ctx.rpgStore.identityToken() }
    // ChatGPT F03: the marks this card showed; a tap is saved only while they are unchanged.
    val seen = remember(h.state) { Ascension.seen(h.state) }
    fun tap(rank: Int, cancel: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val store = ctx.rpgStore
            val r = if (cancel) store.cancelAscend(token, rank, seen) else store.ascend(token, rank, seen)
            RanksPreview.lastResult = r.name
            msg = when (r) {
                RpgStore.IdentityResult.SAVED -> if (cancel) "Ascension undone. You can take this rank again any time." else
                    "You ascended to ${AscensionRanks.ALL[rank - 1].name}. Undo is possible for 10 minutes."
                RpgStore.IdentityResult.NO_BACKUP -> "Nothing changed: the safety copy could not be made."
                RpgStore.IdentityResult.REFUSED -> if (cancel) "The Undo time has passed; the rank stays." else "Nothing changed: this rank can't be taken right now."
                RpgStore.IdentityResult.BLOCKED -> "Nothing changed: your hero was just restored or updated. Have a look again."
                else -> "Nothing changed. Try again in a moment."
            }
            busy = false
        }
    }
    HCard {
        CardTitle("Ascension ranks", "Looks only: a title, an aura and a monument at lifetime milestones. Taking a rank is your choice.")
        AscensionRanks.ALL.forEach { r ->
            val took = held >= r.n
            val got = v.reached >= r.n
            val state = when { took -> "taken"; got -> "reached"; else -> "not yet" }
            Row(Modifier.padding(vertical = 3.dp).semantics(mergeDescendants = true) {
                contentDescription = "Rank ${r.n}, ${r.name}, level ${r.level}, $state"
            }) {
                Text(if (took) "✓ " else if (got) "◇ " else "○ ", color = if (got) C.Amber else C.Faint, fontSize = 14.sp)
                Column {
                    Text("${r.stars} ${r.name}", color = if (got) C.Text else C.Muted, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("Hobby level ${r.level}" + if (got && !took) " · reached" else "", color = C.Faint, fontSize = 12.sp)
                }
            }
        }
        if (held > 0) AscensionMonuments(held)
        next?.let { n -> PrimaryButton("Ascend to ${AscensionRanks.ALL[n - 1].name}", { tap(n, cancel = false) }, enabled = !busy) }
        undo?.let { n -> SecondaryButton("Undo ascension", { tap(n, cancel = true) }, enabled = !busy) }
        msg?.let { Note(it, color = C.Amber) }
        AscensionRanks.nextLine(v)?.let { Note(it) }
        Note("Ranks follow your hobby level, the one your hero saves. Not ascending is just as fine: you miss nothing. Ranks never change your level, XP, gold, gear, cards or home.")
    }
}

/** P6-11b: the monuments of the ranks taken (code-drawn stone pillars with a star per rank; decorative, one text line). */
@Composable
private fun AscensionMonuments(n: Int) {
    Text("Monuments: " + (1..n).joinToString(" · ") { AscensionRanks.ALL[it - 1].name }, color = C.Muted, fontSize = 12.sp,
        modifier = Modifier.padding(top = 6.dp))
    Canvas(Modifier.fillMaxWidth().height(64.dp).padding(vertical = 4.dp)) {
        val gold = Color(0xFFFFD27A)
        val stone = Color(0xFF8C8478)
        val w = size.width / 6f
        for (i in 1..n) {
            val cx = w * i
            val tall = size.height * (0.55f + 0.08f * i)
            val base = size.height
            val bw = w * 0.32f
            drawRect(stone.copy(alpha = 0.7f), topLeft = Offset(cx - bw * 0.7f, base - 6.dp.toPx()), size = Size(bw * 1.4f, 6.dp.toPx()))
            drawRect(stone, topLeft = Offset(cx - bw / 2, base - tall), size = Size(bw, tall - 6.dp.toPx()))
            drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = 0.55f), Color.Transparent), center = Offset(cx, base - tall), radius = bw * 1.2f), radius = bw * 1.2f, center = Offset(cx, base - tall))
            drawCircle(gold, radius = 3.dp.toPx(), center = Offset(cx, base - tall))
        }
    }
}

/** The Settings switch (this phone only, off by default). */
@Composable
fun RanksSettingsCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    HCard {
        CardTitle("Ascension ranks", "A rank badge and a calm aura on Hero at levels ${AscensionRanks.LEVELS.joinToString(", ")}.")
        SwitchRow("Show ascension ranks", "Looks only: no bonus. Take a rank on Hero › Overview when you like.", settings.ranks) { on -> scope.launch { ctx.repo.prefs.setRanks(on) } }
        Note("Kept on this phone. It never changes your hero, your rewards or your save.")
    }
}
