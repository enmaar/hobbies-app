package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import com.hobbies.tracker.world.Regions
import kotlinx.coroutines.delay

/**
 * The walking state of a regions map (hero position, walk goal, NPC card), shared by the P6-06p proof page and the
 * village's live Regions view (P6-06, D411). Pure UI state in memory: never saved, synced or rewarded.
 */
abstract class RegionsWalker(private val catalog: List<Regions.Place>) {
    var hero by mutableStateOf(Pair(0.5f, 0.5f))
    var goal by mutableStateOf<String?>(null)
    var card by mutableStateOf<String?>(null)

    abstract fun facts(): Regions.Facts
    fun views() = Regions.views(facts(), catalog)

    /** Tap a place: an open one becomes the walk goal; a locked one does nothing (no name, no card). */
    fun tap(id: String) {
        val v = Regions.target(views(), id) ?: return
        goal = v.id; card = null
    }

    /** One frame of walking (the page calls it; the hook calls [arrive] to finish at once). */
    fun stepWalk(): Boolean {
        val v = goal?.let { Regions.target(views(), it) } ?: run { goal = null; return false }
        hero = Regions.walk(hero, Pair(v.x, v.y), 0.02f)
        if (hero == Pair(v.x, v.y)) { card = v.npcs.firstOrNull()?.let { Regions.card(views(), v.id, it) }; goal = null }
        return goal != null
    }

    fun arrive() { var n = 0; while (stepWalk() && n++ < 500) Unit }

    /** Back to the village, no goal, no card. */
    fun home() { hero = Pair(0.5f, 0.5f); goal = null; card = null }
}

/**
 * P6-06 proof (P6-06p, Hobbies Test only, design `master-kit/reports/P6-05-07_design.md` §3.3-3.4): the world map with a
 * village in the middle and one region per switched-on moment family, opened only by real activity (a finished title in
 * that family) or a validated story unlock (D260 option A, shown for the owner's card). Locked places are silhouettes
 * without name. Tap an open place: the hero walks there and its NPC card shows. Every place and shortcut is also a row.
 * Made-up facts in memory: nothing is saved, synced, paid or rewarded.
 */
object RegionsProof : RegionsWalker(Regions.CATALOG) {
    val allowed: Boolean get() = BuildConfig.IS_TEST

    var on by mutableStateOf(Moment.entries.toSet() - Moment.KOBO)
    var finished by mutableStateOf(mapOf<Moment, Int>())
    var storyRead by mutableStateOf(false)

    override fun facts() = Regions.Facts(on, finished, if (storyRead) setOf("unlock:proof.ford") else emptySet())

    fun reset() { on = Moment.entries.toSet() - Moment.KOBO; finished = emptyMap(); storyRead = false; home() }
    fun finish(m: Moment) { finished = finished + (m to (finished[m] ?: 0) + 1) }
}

/**
 * P6-06 (D411): the village's Regions view on the real save. [save] is set from the save by the village screen (read
 * only: switched-on moments, finished titles per family, validated story chapters); [testFacts] is the Hobbies Test
 * hook's made-up facts (in memory only).
 */
object RegionsLive : RegionsWalker(Regions.LIVE) {
    /** null until the save, settings and story were read (never a first "everything locked" map). */
    var save by mutableStateOf<Regions.Facts?>(null)
    var testFacts by mutableStateOf<Regions.Facts?>(null)
    val ready: Boolean get() = testFacts != null || save != null
    override fun facts() = testFacts ?: save ?: Regions.Facts(emptySet())
}

fun LazyListScope.regionsProofItems() {
    if (!RegionsProof.allowed) return
    regionsMapItems(RegionsProof, "Regions proof (P6-06)", "Hobbies Test only. Places open from real activity or a read story chapter, never from gold. Made-up facts, nothing saved.",
        Regions.SHORTCUTS.map { it to null }) {}
    item {
        val p = RegionsProof
        HCard {
            CardTitle("Made-up activity", "Finish a title in a moment to open its region. Switching a moment off hides its region; its unlock comes back with it.")
            Moment.entries.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    row.forEach { m -> SecondaryButton("${m.emoji} finish (${p.finished[m] ?: 0})", { p.finish(m) }, Modifier.weight(1f)) }
                }
            }
            SwitchRow("Kobo moment on", null, Moment.KOBO in p.on) { p.on = if (it) p.on + Moment.KOBO else p.on - Moment.KOBO }
            SwitchRow("Story: the ford chapter was read", "A validated story unlock opens the Wide Ford.", p.storyRead) { p.storyRead = it }
            SecondaryButton("Reset", { p.reset() }, Modifier.fillMaxWidth())
        }
    }
}

/**
 * The regions map card and its list card. [shortcuts] = label and route (null route = the proof's inert buttons);
 * [open] opens a route. Every place is also a row (B40-T03); the shortcuts stay on the map, so logging never needs a walk.
 */
fun LazyListScope.regionsMapItems(p: RegionsWalker, title: String, subtitle: String, shortcuts: List<Pair<String, String?>>, open: (String) -> Unit) {
    item(key = "regions-map") {
        val views = p.views()
        LaunchedEffect(p.goal) { while (p.goal != null) { delay(16); p.stepWalk() } }
        HCard {
            CardTitle(title, subtitle)
            Canvas(Modifier.fillMaxWidth().aspectRatio(1.2f)
                .semantics { contentDescription = "World map: " + views.joinToString(", ") { it.label } }
                .pointerInput(views) {
                    detectTapGestures { o ->
                        // Only a tap on (or near) a place counts (review: no walk from a tap on empty map).
                        val r = 0.1f * minOf(size.width, size.height)
                        val hit = views.minByOrNull { v -> val dx = v.x * size.width - o.x; val dy = v.y * size.height - o.y; dx * dx + dy * dy }
                        if (hit != null) { val dx = hit.x * size.width - o.x; val dy = hit.y * size.height - o.y; if (dx * dx + dy * dy <= r * r) p.tap(hit.id) }
                    }
                }) {
                val center = Offset(0.5f * size.width, 0.5f * size.height)
                views.filter { it.id != Regions.VILLAGE }.forEach { v ->
                    drawLine(if (v.open) C.Muted else C.Faint.copy(alpha = 0.4f), center, Offset(v.x * size.width, v.y * size.height), strokeWidth = 4f,
                        pathEffect = if (v.open) null else PathEffect.dashPathEffect(floatArrayOf(12f, 12f)))
                }
                views.forEach { v ->
                    val c = Offset(v.x * size.width, v.y * size.height)
                    val r = if (v.id == Regions.VILLAGE) size.minDimension * 0.09f else size.minDimension * 0.065f
                    drawCircle(if (v.open) Color(0xFFE7C27A) else Color(0xFF3A3F4A), r, c)
                    drawCircle(if (v.open) Color(0xFF9C6B2F) else Color(0xFF555B66), r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
                }
                drawCircle(Color(0xFFFFF1C9), size.minDimension * 0.025f, Offset(p.hero.first * size.width, p.hero.second * size.height))
            }
            p.card?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = C.Text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            // Small fix (D892): the shortcuts wrap onto a new row instead of breaking their words at normal text size.
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                shortcuts.forEach { (label, route) -> SecondaryButton(label, { route?.let(open) }) }
            }
            Note("Walking and visiting never change your progress. The shortcuts stay here, so you never have to walk anywhere to log.")
        }
    }
    item(key = "regions-list") {
        HCard {
            CardTitle("Places (list)", "The same map as rows, for TalkBack and quick taps.")
            p.views().forEach { v ->
                Text((if (v.open) "● " else "○ ") + v.label + (v.blurb?.let { ": $it" } ?: ""), color = if (v.open) C.Text else C.Faint,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = v.open) { p.tap(v.id) }
                        .semantics(mergeDescendants = true) { contentDescription = if (v.open) v.label + (v.blurb?.let { ", $it" } ?: "") else "${Regions.LOCKED_LABEL}, not open yet" }
                        .padding(vertical = Space.xs))
            }
        }
    }
}
