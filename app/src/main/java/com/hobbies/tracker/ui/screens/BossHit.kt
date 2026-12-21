package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.rpg.Boss
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C

/**
 * Phase 8 B2a (owner card 2026-12-21 "Approve B2a look", D792): the confirmed hit on the Home boss and the feedback lane
 * with Undo. Display only: every number comes from the saved history through the existing engine (the boss snapshot's
 * HP before and after the +1); nothing new is saved, paid or ruled.
 */
object BossHit {
    /** A fight on Home: the title, its run and segment (a replay or a new season is another fight). */
    fun key(b: Boss): String = "${b.item.id}:${b.run}:${b.seg}"

    /**
     * The HP the +1 took from this title's own fight, or null. Only the same fight (title, run, segment) before and after
     * counts, and only a real drop: a new segment, a replay, a finish that moved the boss, or no boss gives no number.
     */
    fun damage(before: Boss?, after: Boss?): Int? {
        if (before == null || after == null) return null
        if (key(before) != key(after)) return null
        return (before.hp - after.hp).takeIf { it > 0 }
    }

    /**
     * Whether the strip plays the hit: Full motion only, the very fight it showed a moment ago, and its HP went down.
     * The first look (nothing seen yet), another boss taking the strip, and Undo (HP back up) never play.
     */
    fun plays(prevKey: String?, prevHp: Int?, key: String, hp: Int, level: MotionLevel, savedJustNow: Boolean, bedtime: Boolean = false): Boolean =
        level == MotionLevel.FULL && !bedtime && savedJustNow && prevKey == key && prevHp != null && hp < prevHp

    /**
     * The title of the last progress saved on this phone in this run of the app, and when. The strip plays only for a
     * save made a moment ago (so coming back to Home after a +1 elsewhere, or a sync, shows the new HP without a hit).
     * Memory only.
     */
    @Volatile private var lastSave: Pair<Long, Long>? = null
    /** Review B F5: when Home last came on screen; a save made before that (on Hero, say) is never a hit on Home. */
    @Volatile var homeShownAt: Long = 0L
    fun saved(itemId: Long, at: Long = System.currentTimeMillis()) { lastSave = itemId to at }
    fun savedJustNow(itemId: Long, now: Long = System.currentTimeMillis(), windowMs: Long = 3_000, since: Long = homeShownAt): Boolean =
        lastSave?.let { (id, at) -> id == itemId && at >= since && now - at in 0..windowMs } ?: false
    /** Tests only: forget the remembered save. */
    internal fun reset() { lastSave = null; homeShownAt = 0L }

    /**
     * The lane's first line: what was saved and where it now stands ("+1 ch · Title → Ch 37/120"). At bedtime or night
     * it says "Saved. Goodnight." and while driving just "Saved."; never a reward or a number that isn't the app's own.
     */
    fun line1(item: Item, amount: Double?, quiet: Boolean, driving: Boolean): String {
        val where = Progress.short(item)
        return when {
            quiet -> "Saved. Goodnight. · $where"
            driving -> "Saved. · $where"
            else -> "${if (amount == null) dockPlus(item.type.plusLabel) else "Saved"} · ${com.hobbies.tracker.rpg.Rpg.shortTitle(item.title)} → $where"
        }
    }

    /** The second line: the boss and the HP it lost ("Ink Wyrm −60 HP"); none when the +1 hit no fight, at night or driving. */
    fun line2(name: String?, damage: Int?, quiet: Boolean, driving: Boolean): String? {
        if (quiet || driving || name.isNullOrBlank() || damage == null || damage <= 0) return null
        // Review B F2: the number first, so big text never cuts it ("−60 HP · Ink Wyrm").
        return "−${java.text.NumberFormat.getIntegerInstance().format(damage)} HP · $name"
    }

    // --- the hit's timeline (ms from the confirmed save; the card's timing strip) ---
    const val TOTAL_MS = 650

    /** The local light on the portrait: up in 120 ms, then gone by 420 ms. 0..1. */
    fun light(t: Float): Float = when {
        t <= 0f -> 0f
        t < 120f -> t / 120f
        else -> (1f - (t - 120f) / 300f).coerceIn(0f, 1f)
    }

    /** The recoil, 80-250 ms: one soft push back and return. 0..1 (0 = at rest). */
    fun recoil(t: Float): Float = if (t < 80f || t > 250f) 0f else kotlin.math.sin(Math.PI * (t - 80f) / 170f).toFloat()

    /** How far the ghost HP has drained, 100-380 ms. 0 = still at the old HP, 1 = at the new HP. */
    fun drain(t: Float): Float = ((t - 100f) / 280f).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }

    /** The "−60 HP" figure: in at 100 ms, gone at 650 ms. Its alpha 0..1. */
    fun delta(t: Float): Float = when {
        t < 100f -> 0f
        t < 180f -> (t - 100f) / 80f
        t < 480f -> 1f
        else -> (1f - (t - 480f) / 170f).coerceIn(0f, 1f)
    }
}

/**
 * B2a: what a +1 hands the lane: [message] = line 1, [hp] = the boss line (review F1/F9: a field of its own, never a
 * split of the text, so every other message keeps its own lines and colour).
 */
class LaneVisuals(override val message: String, val hp: String?) : androidx.compose.material3.SnackbarVisuals {
    override val actionLabel: String = "Undo"
    override val withDismissAction: Boolean = false
    override val duration: androidx.compose.material3.SnackbarDuration = androidx.compose.material3.SnackbarDuration.Long
}

/**
 * B2a: the feedback lane, drawn by the app's one snackbar host just above the dock (the screen's content never sits
 * under it). Two short lines (what was saved; the boss's HP change) and an Undo of at least 48 dp. Every other app
 * message uses the same lane, so a timer Save or a What now choice reads the same way.
 */
@Composable
fun FeedbackLane(data: SnackbarData) {
    val lane = data.visuals as? LaneVisuals
    val type = com.hobbies.tracker.ui.theme.W1
    val big = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    Row(
        Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(C.Sheet)
            .border(BorderStroke(1.dp, C.Line), RoundedCornerShape(16.dp))
            .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (lane == null) {
                // Every other message: its whole text, its own line breaks, the plain colour (as the old snackbar).
                Text(data.visuals.message, color = C.Text, style = type.secondary)
            } else {
                Text(lane.message, color = C.Text, style = type.secondary.copy(fontWeight = FontWeight.SemiBold), maxLines = if (big) 4 else 2, overflow = TextOverflow.Ellipsis)
                lane.hp?.let { Text(it, color = HOME_HP, style = type.meta.copy(fontWeight = FontWeight.Medium), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
        data.visuals.actionLabel?.let { label ->
            androidx.compose.foundation.layout.Box(
                Modifier.padding(start = 8.dp).heightIn(min = 48.dp).widthIn(min = 72.dp)
                    .clip(RoundedCornerShape(14.dp)).border(BorderStroke(1.5.dp, C.Violet), RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button, onClickLabel = label) { data.performAction() }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = C.Violet, style = type.secondary.copy(fontWeight = FontWeight.Bold), maxLines = 1) }
        }
    }
}
