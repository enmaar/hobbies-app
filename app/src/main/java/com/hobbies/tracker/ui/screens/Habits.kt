package com.hobbies.tracker.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.habit.HabitRules
import com.hobbies.tracker.habit.HabitStats
import com.hobbies.tracker.habit.Habits
import com.hobbies.tracker.prayer.PrayerHabit
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PageScaffold
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * P4-15 (D161): the Habits hub (route "habits", from the Hero tab or the optional Home card). Prayer today, "Forgot to
 * tap?" for the 2 dates before, private stats (only what was marked: no "missed", no red, no streak), milestones, private
 * level cards and the hero scene effects. Everything here is read from the private box and stays on this phone.
 */
@Composable
fun HabitsScreen(onBack: () -> Unit, onSettings: () -> Unit) {
    val ctx = LocalContext.current
    com.hobbies.tracker.ui.components.SecureWindow()  // P7-09 PRIV-4: prayer and gym days stay out of screenshots and Recents
    val v by Habits.view.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { Habits.refresh(ctx) }
        while (true) { delay(30_000); now = System.currentTimeMillis() }
    }
    val s = Habits.prayer(v)
    val gymOn = com.hobbies.tracker.fitness.FitnessView.settings(v).on
    PageScaffold("Habits", onBack) {
        // P4-16: the gym cards, while fitness is on (own file, same private rules).
        if (gymOn) item(key = "gym") { FitnessHubCards() }
        if (!s.on || PrayerHabit.problem(s.setup) != null) {
            item {
                HCard {
                    CardTitle(if (gymOn) "More habits" else "Habits", "Switch prayer or gym visits on in Settings › Habits.")
                    PrimaryButton("Open Habits settings", onSettings)
                }
            }
            return@PageScaffold
        }
        val zone = ZoneId.systemDefault()
        val date = PrayerHabit.prayerDate(s.setup, now, zone)
        item { PrayerDayCard(date, date, now, zone, isToday = true) }
        if (PrayerHabit.zoneLooksFar(s.setup, now, zone)) item {
            Note("Times are for your saved place. Update the place in Settings › Habits if you travelled.", color = C.Amber)
        }
        item {
            var open by remember { mutableStateOf(false) }
            TextAction(if (open) "Hide earlier days" else "Forgot to tap?", { open = !open })
            if (open) (1..HabitRules.EDIT_DAYS.toInt()).forEach { PrayerDayCard(date.minusDays(it.toLong()), date, now, zone, isToday = false) }
        }
        item { StatsCard(date) }
        item { MilestonesCard() }
    }
}

private val HM = DateTimeFormatter.ofPattern("HH:mm")
private fun hm(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).format(HM)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PrayerDayCard(date: LocalDate, current: LocalDate, now: Long, zone: ZoneId, isToday: Boolean) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val v by Habits.view.collectAsState()
    val shownGen = v.gen // closeout F01 (verification N2): the generation of what this screen shows
    val s = Habits.prayer(v)
    val plan = remember(s.setup, date) { PrayerHabit.plan(s.setup, date) }
    var undo by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    HCard {
        CardTitle(if (isToday) "Today" else date.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), null)
        if (plan == null) { Note("No times for this date at your place."); return@HCard }
        if (isToday) {
            val next = plan.windows.entries.filter { it.value.open > now }.minByOrNull { it.value.open }
            next?.let { Note("Next: ${PrayerHabit.LABELS[it.key]} at ${hm(it.value.open, zone)}") }
        }
        s.setup.groups.forEach { g ->
            val slots = g.filter { it in plan.windows }
            if (slots.isEmpty()) return@forEach
            val w = plan.windows.getValue(slots.first())
            Text("${slots.joinToString(" + ") { PrayerHabit.LABELS.getValue(it) }} · ${hm(w.open, zone)}–${hm(slots.maxOf { plan.windows.getValue(it).close }, zone)}",
                color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = Space.xs))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                slots.forEach { slot ->
                    val id = com.hobbies.tracker.habit.HabitIds.eventId(PrayerHabit.ID, date, slot)
                    val marked = v.marks[id]?.live == true
                    val check = HabitRules.check(current, plan, slot, now)
                    val can = if (marked) HabitRules.canUnmark(current, date) else check == HabitRules.Check.OK
                    Chip(PrayerHabit.LABELS.getValue(slot), marked, can) {
                        val g = shownGen // closeout F01: captured with what was shown
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                if (marked) Habits.unmarkPrayer(ctx, date, slot, zone = zone, gen = g) else Habits.markPrayer(ctx, date, slot, zone, current, gen = g)
                            }
                            msg = if (r.ok) null else r.message
                            undo = if (r.ok && marked) slot else null
                        }
                    }
                }
            }
        }
        undo?.let { slot ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${PrayerHabit.LABELS[slot]} unmarked.", color = C.Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                TextAction("Undo", {
                    undo = null
                    val g = shownGen
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Habits.markPrayer(ctx, date, slot, zone, current, gen = g) }
                        msg = if (r.ok) null else r.message
                    }
                })
            }
        }
        msg?.let { Note(it, color = C.Amber) }
    }
}

@Composable
private fun Chip(label: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.heightIn(min = 48.dp).clip(shape)
            .background(if (on) Color(0xFF9BE38B).copy(alpha = 0.18f) else C.Surface2)
            .border(1.dp, if (on) Color(0xFF9BE38B) else C.Line, shape)
            .clickable(enabled = enabled, role = Role.Checkbox, onClick = onClick)
            .semantics { stateDescription = if (on) "marked" else "not marked" }
            .padding(horizontal = Space.m),
        contentAlignment = Alignment.Center,
    ) { Text((if (on) "✓ " else "") + label, color = if (on) C.Text else if (enabled) C.Muted else C.Faint, fontSize = 15.sp) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatsCard(today: LocalDate) {
    val v by Habits.view.collectAsState()
    val s = Habits.prayer(v)
    val st = remember(v, today) { HabitStats.of(v.live(PrayerHabit.ID), s::trackedOn, today) }
    HCard {
        CardTitle("Your prayers", null)
        Text("This week ${st.week} · this month ${st.month} · all time ${st.all}", color = C.Text, fontSize = 14.sp)
        if (st.completeDaysThisMonth > 0) Text("Full days this month: ${st.completeDaysThisMonth}", color = C.Muted, fontSize = 13.sp)
        // A calm month view: a soft dot on days with a mark, nothing on the others.
        val first = today.withDayOfMonth(1)
        FlowRow(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = 7) {
            (0 until today.lengthOfMonth()).forEach { i ->
                val d = first.plusDays(i.toLong())
                Box(Modifier.size(22.dp).clip(CircleShape).background(if (d in st.markedDates) Color(0xFF9BE38B).copy(alpha = 0.45f) else C.Surface2),
                    contentAlignment = Alignment.Center) { Text("${d.dayOfMonth}", color = C.Faint, fontSize = 9.sp) }
            }
        }
    }
}

@Composable
private fun MilestonesCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val v by Habits.view.collectAsState()
    val shownGen = v.gen // closeout F01 (verification N2): the generation of what this screen shows
    val s = Habits.prayer(v)
    val unlocked = v.unlocked(PrayerHabit.ID)
    HCard {
        CardTitle("Milestones", "Counted, never reset.")
        HabitStats.milestones.forEach { m ->
            val got = m.id in unlocked
            Text((if (got) "✓ " else "· ") + m.label + (m.cosmetic?.let { c -> " · unlocks " + HabitStats.cosmetics.first { it.first == c }.second.lowercase() } ?: ""),
                color = if (got) C.Text else C.Faint, fontSize = 13.sp)
        }
        val levels = v.levelCards(PrayerHabit.ID)
        if (levels.isNotEmpty()) Text("Private level-ups: " + levels.takeLast(5).joinToString(" · ") { "Level $it" }, color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = Space.xs))
        val owned = HabitStats.milestones.filter { it.id in unlocked }.mapNotNull { it.cosmetic }
        if (owned.isNotEmpty()) {
            val opts = listOf<String?>(null) + owned
            ChoiceRow("Hero scene effect", "Shown only on your Hero screen on this phone", opts.map { o -> o?.let { c -> HabitStats.cosmetics.first { it.first == c }.second } ?: "None" },
                opts.indexOf(s.cosmetic).coerceAtLeast(0)) { i ->
                val g = shownGen
                scope.launch { withContext(Dispatchers.IO) { Habits.savePrayer(ctx, s.copy(cosmetic = opts[i]), g) } }
            }
        }
    }
}

/** The Hero tab's entry to the hub: neutral wording, only while a habit is on. */
@Composable
fun HabitsHeroTile(onOpen: () -> Unit) {
    HCard(Modifier.clickable(role = Role.Button, onClick = onOpen)) {
        CardTitle("Habits", "Your private habits on this phone")
    }
}

/** True while the optional Home card is switched on (Home leaves the row out otherwise, so nothing moves). */
@Composable
fun habitsOnHome(): Boolean {
    val ctx = LocalContext.current
    val v by Habits.view.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Habits.refresh(ctx) } }
    val s = Habits.prayer(v)
    val f = com.hobbies.tracker.fitness.FitnessView.settings(v)
    return (s.on && s.showOnHome && PrayerHabit.problem(s.setup) == null) || (f.on && f.showOnHome)
}

/** The optional Home card ("Show on Home", stored in the box): the next open salat, nothing else. */
@Composable
fun HabitsHomeCard(onOpen: () -> Unit) {
    val v by Habits.view.collectAsState()
    val s = Habits.prayer(v)
    val gym = FitnessHomeLine()
    val prayerShown = s.on && s.showOnHome && PrayerHabit.problem(s.setup) == null
    if (!prayerShown && gym == null) return
    val now = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    val open = if (!prayerShown) null else {
        val date = PrayerHabit.prayerDate(s.setup, now, zone)
        PrayerHabit.plan(s.setup, date)?.windows?.entries?.firstOrNull { now >= it.value.open && now < it.value.close && v.marks[com.hobbies.tracker.habit.HabitIds.eventId(PrayerHabit.ID, date, it.key)]?.live != true }
    }
    HCard(Modifier.clickable(role = Role.Button, onClick = onOpen)) {
        CardTitle("Habits", listOfNotNull(open?.let { "${PrayerHabit.LABELS[it.key]} is open" }, gym).joinToString(" · ").ifBlank { "Open your habits" })
    }
}

/** The cosmetic the owner picked, when it is unlocked and prayer is on (else null). */
fun heroCosmetic(): String? {
    val v = Habits.view.value
    val s = Habits.prayer(v)
    val c = s.cosmetic ?: return null
    if (!s.on) return null
    return c.takeIf { HabitStats.milestones.any { m -> m.cosmetic == c && m.id in v.unlocked(PrayerHabit.ID) } }
}

/** P4-15: a code-drawn hero scene effect in the HD-2D style (no picture, no AI). Still when motion is off. */
@Composable
fun HabitCosmetic(id: String, moving: Boolean, modifier: Modifier = Modifier) {
    val t = if (moving) rememberInfiniteTransition(label = "habit fx").animateFloat(0f, 1f, infiniteRepeatable(tween(9_000, easing = LinearEasing), RepeatMode.Reverse), label = "t").value else 0.5f
    Canvas(modifier) {
        when (id) {
            "lantern" -> drawCircle(Brush.radialGradient(listOf(Color(0xFFFFC46B).copy(alpha = 0.35f + 0.1f * t), Color.Transparent), center = Offset(size.width * 0.18f, size.height * 0.78f), radius = size.minDimension * 0.55f))
            "fireflies" -> repeat(9) { i ->
                val x = ((i * 0.113f + t * 0.07f * (if (i % 2 == 0) 1 else -1)) % 1f + 1f) % 1f
                val y = 0.35f + 0.5f * (((i * 0.371f) + t * 0.05f) % 1f)
                drawCircle(Color(0xFFFFF1A8).copy(alpha = 0.35f + 0.4f * ((i + t * 3) % 1f)), radius = 2.5f.dp.toPx(), center = Offset(x * size.width, y * size.height))
            }
            "lightray" -> drawRect(Brush.linearGradient(listOf(Color(0xFFFFE6A8).copy(alpha = 0.22f + 0.06f * t), Color.Transparent), start = Offset(size.width * 0.75f, 0f), end = Offset(size.width * 0.35f, size.height)))
            "dawnlight" -> drawRect(Brush.verticalGradient(listOf(Color(0xFFFFB27A).copy(alpha = 0.28f), Color.Transparent), endY = size.height * 0.6f))
        }
    }
}

/**
 * P6-10 (D268): the year in review's habit days, a single number (see [com.hobbies.tracker.habit.HabitDays]). The year page
 * gets only this count; it never names the private habit packages.
 */
@Composable
fun habitDaysIn(year: Int): Int {
    val ctx = LocalContext.current
    val v by Habits.view.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Habits.refresh(ctx) } }
    return androidx.compose.runtime.remember(v, year) { com.hobbies.tracker.habit.HabitDays.kept(v.marks.values, year) }
}

/** The same count outside Compose (Hobbies Test hook): from the last box read. */
fun habitDaysNow(year: Int): Int = com.hobbies.tracker.habit.HabitDays.kept(Habits.view.value.marks.values, year)
