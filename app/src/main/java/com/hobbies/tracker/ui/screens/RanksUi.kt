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
import com.hobbies.tracker.rpg.AscensionRanks
import com.hobbies.tracker.rpg.Hero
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
}

/** The ranks switch, or false until the real settings are read (no flash while switched off). */
@Composable
private fun ranksOn(): Boolean {
    val prefs by LocalContext.current.repo.prefs.flow.collectAsState(initial = null)
    return prefs?.ranks == true
}

/** The badge line under the hero's name (nothing below level 30 or with the switch off). */
@Composable
fun RankBadge(h: Hero) {
    if (!ranksOn()) return
    val v = RanksPreview.view(h)
    val badge = AscensionRanks.badge(v) ?: return
    Text(badge, color = C.Amber, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
        modifier = Modifier.padding(top = 2.dp).semantics { contentDescription = AscensionRanks.spoken(v) })
}

/**
 * The rank aura: a soft ring of light on the ground at the hero's feet, brighter and with more motes at higher ranks.
 * [feet] is x, ground and height in the 720 x 400 picture ([com.hobbies.tracker.rpg.HeroArt.heroFeet]). It moves gently
 * only with Motion Full, outside quiet hours and while not driving; otherwise it is still.
 */
@Composable
fun RankAura(h: Hero, feet: FloatArray, modifier: Modifier = Modifier) {
    if (!ranksOn()) return
    val n = RanksPreview.view(h).reached
    if (n == 0) return
    val prefs by LocalContext.current.repo.prefs.flow.collectAsState(initial = Settings())
    val moving = LocalMotion.current == MotionLevel.FULL && !Motion.nightOrDriving(prefs)
    val t = if (moving) rememberInfiniteTransition(label = "rank aura").animateFloat(0f, 1f, infiniteRepeatable(tween(7_000, easing = LinearEasing), RepeatMode.Reverse), label = "t").value else 0.5f
    val gold = Color(0xFFFFD27A)
    Canvas(modifier.semantics { contentDescription = "Ascension aura, rank $n" }) {
        val k = size.width / 720f
        val x = feet[0] * k; val ground = feet[1] * k; val tall = feet[2] * k
        val strength = 0.18f + 0.06f * n
        // A low glow rising behind the hero.
        drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = strength * (0.8f + 0.2f * t)), Color.Transparent),
            center = Offset(x, ground - tall * 0.35f), radius = tall * (0.45f + 0.04f * n)), radius = tall * (0.45f + 0.04f * n), center = Offset(x, ground - tall * 0.35f))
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

/** The Overview card: every rank and the level it starts at, which ones are reached, and what ranks never change. */
@Composable
fun RanksOverviewCard(h: Hero) {
    if (!ranksOn()) return
    val v = RanksPreview.view(h)
    HCard {
        CardTitle("Ascension ranks", "Looks only: a title and an aura at lifetime milestones.")
        AscensionRanks.ALL.forEach { r ->
            val got = v.reached >= r.n
            Row(Modifier.padding(vertical = 3.dp).semantics(mergeDescendants = true) {
                contentDescription = "Rank ${r.n}, ${r.name}, level ${r.level}, " + if (got) "reached" else "not yet"
            }) {
                Text(if (got) "✓ " else "○ ", color = if (got) C.Amber else C.Faint, fontSize = 14.sp)
                Column {
                    Text("${r.stars} ${r.name}", color = if (got) C.Text else C.Muted, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("Level ${r.level}", color = C.Faint, fontSize = 12.sp)
                }
            }
        }
        AscensionRanks.nextLine(v)?.let { Note(it) }
        Note("Ranks follow your hobby level, the one your hero saves. They never change your level, XP, gold, gear, cards or home.")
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
        SwitchRow("Show ascension ranks", "Looks only: no bonus, nothing to claim.", settings.ranks) { on -> scope.launch { ctx.repo.prefs.setRanks(on) } }
        Note("Kept on this phone. It never changes your hero, your rewards or your save.")
    }
}
