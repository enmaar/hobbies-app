package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.Wellbeing
import com.hobbies.tracker.cloud
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.Skins
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** Pure rules behind Stats C (unit-tested). */
object MythicStatsRules {
    /** The hobby kinds of Stats C (Reading, Audiobooks, Games, Series, Anime). */
    fun kind(t: com.hobbies.tracker.data.MediaType): String = when (t) {
        com.hobbies.tracker.data.MediaType.MANGA, com.hobbies.tracker.data.MediaType.EBOOK -> "Reading"
        com.hobbies.tracker.data.MediaType.AUDIOBOOK -> "Audiobooks"
        com.hobbies.tracker.data.MediaType.GAME -> "Games"
        com.hobbies.tracker.data.MediaType.SERIES -> "Series"
        com.hobbies.tracker.data.MediaType.ANIME -> "Anime"
    }

    /** Logged minutes per hobby kind in [range] (the same minutes the moment breakdown counts; deleted titles left out). */
    fun perKind(items: List<com.hobbies.tracker.data.Item>, logs: List<com.hobbies.tracker.data.LogEntry>, range: ClosedRange<LocalDate>, zone: ZoneId, now: Long): Map<String, Int> {
        val types = items.associate { it.id to it.type }
        return logs.filter { it.at <= now && Wellbeing.dayOf(it.at, zone) in range }
            .mapNotNull { l -> types[l.itemId]?.let { kind(it) to l.minutes } }
            .groupBy({ it.first }, { it.second }).mapValues { it.value.sum() }.filterValues { it > 0 }
    }

    /** The hobby bars: the four kinds with the most time, largest first; nothing for kinds without time. */
    fun bars(per: Map<String, Int>): List<Pair<String, Int>> =
        per.filterValues { it > 0 }.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(4).map { it.key to it.value }

    /** This week's seven days, Monday first (the columns of "This week"). */
    fun week(today: LocalDate): List<LocalDate> = today.with(DayOfWeek.MONDAY).let { m -> (0..6).map { m.plusDays(it.toLong()) } }

    /** The column label: "45m" below two hours, else "2 h 20"; empty for an empty day. */
    fun short(minutes: Int): String = when {
        minutes <= 0 -> ""
        minutes < 120 -> "${minutes}m"
        else -> "${minutes / 60} h" + if (minutes % 60 > 0) " ${minutes % 60}" else ""
    }
}

/**
 * Stats C · Hobby time (D850): This week / Overall, the hobby time in big type, a panel with the four moments' bars, seven
 * day columns, and the Reviews row (Recap, Week, Year). Museum sits in the header; "All stats" opens the full statistics
 * page (streaks, scroll catcher, heat map, milestones, finished, achievements), so nothing is lost.
 */
@Composable
fun MythicStatsScreen(padding: PaddingValues, onHall: () -> Unit, onRecap: () -> Unit, onWeek: () -> Unit, onYear: () -> Unit, onAll: () -> Unit) {
    val ctx = LocalContext.current
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    var overall by rememberSaveable { mutableStateOf(false) }
    val tick = minuteTicker()
    val zone = ZoneId.systemDefault()
    val today = remember(tick) { LocalDate.now() }
    MythicPage("Stats", onBack = null, titleEnd = {
        Text(
            if (com.hobbies.tracker.museum.Museum.enabled) "Museum ›" else "Hall of fame ›", color = LocalMythic.current.accent, style = Mythic.bodyBold,
            modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onHall).padding(horizontal = 6.dp, vertical = 14.dp),
        )
    }) { top ->
        val t = LocalMythic.current
        val s = snap ?: return@MythicPage
        val period = if (overall) Wellbeing.Period.ALL else Wellbeing.Period.WEEK
        val sum = remember(s.items, s.logs, period, today, tick) { Wellbeing.summary(period, s.items, s.logs, today, zone) }
        val bars = remember(sum, s.items, s.logs) { MythicStatsRules.bars(MythicStatsRules.perKind(s.items, s.logs, sum.range, zone, System.currentTimeMillis())) }
        val days = remember(today) { MythicStatsRules.week(today) }
        val cols = remember(s.logs, today, overall, tick) {
            if (!overall) days.map { s.minutesOn(it) }
            else {
                val now = System.currentTimeMillis()
                val byDay = s.logs.filter { it.at <= now }.groupBy { java.time.Instant.ofEpochMilli(it.at).atZone(zone).dayOfWeek }
                DayOfWeek.entries.map { d -> byDay[d]?.sumOf { it.minutes } ?: 0 }
            }
        }
        val enter = MythicMotion.entry(1500)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = top + 6.dp, bottom = padding.calculateBottomPadding() + 16.dp).padding(horizontal = Mythic.SIDE.dp),
        ) {
            MythicTabs(listOf("This week", "Overall"), if (overall) 1 else 0, { overall = it == 1 })
            Spacer(Modifier.height(36.dp))
            Text("HOBBY TIME", color = t.accent, style = Mythic.eyebrow)
            Spacer(Modifier.height(4.dp))
            Text(Progress.duration(sum.time.total), color = t.text, style = Mythic.h2, modifier = Modifier.semantics { heading() })
            Text(
                if (sum.time.total == 0) "No hobby time logged yet" else "Hobbies on ${sum.activeDays} of ${sum.daysSoFar} days · ${sum.finished} finished",
                color = t.muted, style = Mythic.small,
            )
            Spacer(Modifier.height(22.dp))
            MythicPanel(Modifier.fillMaxWidth().mythicEnter(enter, 1)) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (bars.isEmpty()) Text("Log a moment and your time per moment shows here.", color = t.muted, style = Mythic.body)
                    // Each bar is that hobby's share of the time shown (the V layout: Reading 3 h 30 of 8 h 30 ≈ 41 %).
                    val shown = bars.sumOf { it.second }.coerceAtLeast(1)
                    val colors = listOf(t.accent, Color(0xFFA9D8F5), Color(0xFF7FE3C1), Color(0xFFE6B8F2))
                    bars.forEachIndexed { i, (m, v) ->
                        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = "$m, ${Progress.duration(v)}" }) {
                            Row { Text(m, color = t.text, style = Mythic.bodyBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(Progress.duration(v), color = t.text, style = Mythic.bodyBold) }
                            Spacer(Modifier.height(8.dp))
                            val grow = { MythicMotion.smooth(((enter.value - 0.12f * i) / 0.7f).coerceIn(0f, 1f)) }
                            MythicBar({ v.toFloat() / shown * grow() }, SolidColor(colors[i % colors.size]), Modifier.fillMaxWidth(), vi2Id = i)
                        }
                    }
                }
            }
            Spacer(Modifier.height(30.dp))
            DayColumns(days, cols, enter)
            Spacer(Modifier.height(30.dp))
            MythicSection("Reviews", link = "All stats", onLink = onAll)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MythicSecondary("Recap", onRecap, Modifier.weight(1f))
                MythicSecondary("Week", onWeek, Modifier.weight(1f))
                MythicSecondary("Year", onYear, Modifier.weight(1f))
            }
        }
    }
}

/** Seven day columns (minutes above, weekday below), growing from the floor on arrival; one TalkBack line for all. */
@Composable
private fun DayColumns(days: List<LocalDate>, minutes: List<Int>, enter: androidx.compose.runtime.State<Float>) {
    val t = LocalMythic.current
    val max = (minutes.maxOrNull() ?: 0).coerceAtLeast(30)
    val desc = remember(minutes) { days.zip(minutes).joinToString(", ") { (d, m) -> d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + if (m == 0) "nothing" else Progress.duration(m) } }
    Row(Modifier.fillMaxWidth().height(118.dp).clearAndSetSemantics { contentDescription = desc }, horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.Bottom) {
        days.forEachIndexed { i, d ->
            val m = minutes[i]
            val f = m.toFloat() / max
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                Text(MythicStatsRules.short(m), color = t.text.copy(alpha = 0.85f), style = Mythic.small.capScale(), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                // The column keeps its final height; the growth is drawn from the floor (big test part 1: no relayout of
                // the row on every entry frame). The value above it sits where it always ends.
                androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().weight(1f, fill = false).height((60f * f).coerceAtLeast(if (m > 0) 4f else 0f).dp).then(if (m > 0) Modifier.clip(RoundedCornerShape(4.dp)).vi2Panel(Vi2Fx.Panel.DAY, i) else Modifier)) {
                    val grow = MythicMotion.smooth(((enter.value - 0.3f - 0.05f * i) / 0.6f).coerceIn(0f, 1f))
                    val hgt = if (size.height <= 0f) 0f else (size.height * grow).coerceAtLeast(if (m > 0 && grow > 0f) minOf(4.dp.toPx(), size.height) else 0f)
                    if (hgt > 0f) drawRoundRect(lerpColor(t.surface, t.accent, 0.35f + 0.5f * f), Offset(0f, size.height - hgt), Size(size.width, hgt), CornerRadius(4.dp.toPx()))
                }
                Spacer(Modifier.height(6.dp))
                Text(d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), color = t.text, style = Mythic.label, textAlign = TextAlign.Center)
            }
        }
    }
}

/** A skin selector's picture (the skins' own art; the private study picture first where it exists). */
private fun skinArt(s: Skin): String = when (s) {
    Skin.ARCHIPELAGO -> "my_sky1|archipelago_sea|archipelago_hero"
    Skin.ORBIT -> "my_sky2|orbit_stars|orbit_hero"
    else -> "my_sky0|arena_colosseum|arena_hero"
}

/**
 * Settings L · Appearance first (D850): search, the Appearance panel with the three skins as landscape pictures, four
 * tiles (Home and moments, Goals and streaks, Widgets and shortcuts, Notifications), Backup and sync, and below it every
 * other category exactly as the current Settings lists them. Search finds any category by its name or summary.
 */
@Composable
fun MythicSettingsScreen(padding: PaddingValues, state: AppState, onOpen: (SettingsPage) -> Unit, onAll: () -> Unit) {
    val ctx = LocalContext.current
    val s by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    val session by ctx.cloud.auth.flow.collectAsState(initial = com.hobbies.tracker.cloud.CloudSession())
    val releases by com.hobbies.tracker.system.ReleaseStore.state(ctx).collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var open by rememberSaveable { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    val groups = settingsGroups(ctx, s, ctx.cloud.isTestServer, session.signedIn, releases)
    val go: (SettingsPage) -> Unit = { p -> if (p == SettingsPage.WORKSHOP) WorkshopState.message = null; onOpen(p) }
    MythicPage("Settings", onBack = null, actions = {
        Box {
            MythicIconButton(Icons.Outlined.MoreHoriz, "More settings options", { menu = true })
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("All settings (list)") }, onClick = { menu = false; onAll() })
                DropdownMenuItem({ Text("More appearance options") }, onClick = { menu = false; go(SettingsPage.APPEARANCE) })
                if (Skins.current != Skin.CLASSIC) DropdownMenuItem({ Text("Back to the current look") }, onClick = { menu = false; if (com.hobbies.tracker.BuildConfig.IS_TEST) Skins.set(ctx, Skin.CLASSIC) })
                DropdownMenuItem({ Text("About & diagnostics") }, onClick = { menu = false; go(SettingsPage.ABOUT) })
            }
        }
    }) { top ->
        val t = LocalMythic.current
        val enter = MythicMotion.entry()
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = top + 6.dp, bottom = padding.calculateBottomPadding() + 16.dp).padding(horizontal = Mythic.SIDE.dp)) {
            SearchField(query, { query = it }, "Find a setting", false, onFilters = null)
            Spacer(Modifier.height(21.dp))
            if (query.isNotBlank()) {
                val q = query.trim().lowercase()
                val hits = groups.flatMap { it.second }.filter { (p, sum) -> p.title.lowercase().contains(q) || sum.lowercase().contains(q) || (p == SettingsPage.APPEARANCE && "skin".contains(q)) }
                if (hits.isEmpty()) Text("No setting matches \"${query.trim()}\".", color = t.muted, style = Mythic.body)
                hits.forEach { (p, sum) -> SettingLine(p.icon, p.title, sum) { go(p) }; Spacer(Modifier.height(9.dp)) }
                return@Column
            }
            MythicPanel(Modifier.fillMaxWidth().mythicEnter(enter, 0), padding = PaddingValues(start = 15.dp, end = 15.dp, top = 6.dp, bottom = 15.dp)) {
                Column {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = if (open) "Fold" else "Unfold") { open = !open }.semantics { heading() },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Appearance", color = t.text, style = Mythic.h3, modifier = Modifier.weight(1f))
                        Icon(if (open) Icons.Outlined.KeyboardArrowDown else Icons.Outlined.KeyboardArrowUp, null, tint = t.text)
                    }
                    if (open) {
                        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Skin.NEW.forEach { sk -> SkinChoice(sk, Skins.current == sk) { if (com.hobbies.tracker.BuildConfig.IS_TEST) Skins.set(ctx, sk) } }
                        }
                    }
                }
            }
            Spacer(Modifier.height(30.dp))
            val tiles = listOf(
                Triple(SettingsPage.HOME, Icons.Outlined.Home, "Home and moments"),
                Triple(SettingsPage.GOALS, Icons.Outlined.TrackChanges, "Goals and streaks"),
                Triple(SettingsPage.WIDGETS, Icons.Outlined.GridView, "Widgets and shortcuts"),
                Triple(SettingsPage.NOTIFICATIONS, Icons.Outlined.NotificationsNone, "Notifications"),
            )
            tiles.chunked(2).forEachIndexed { r, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(Mythic.GAP.dp)) {
                    row.forEachIndexed { c, (p, icon, label) -> SettingTile(icon, label, Modifier.weight(1f).mythicEnter(enter, 1 + r * 2 + c)) { go(p) } }
                }
                Spacer(Modifier.height(Mythic.GAP.dp))
            }
            Spacer(Modifier.height(20.dp))
            val backup = groups.flatMap { it.second }.firstOrNull { it.first == SettingsPage.BACKUP }?.second ?: ""
            SettingLine(Icons.Outlined.CloudQueue, "Backup and sync", backup, Modifier.mythicEnter(enter, 5)) { go(SettingsPage.BACKUP) }
            // Every other category, as the current Settings lists them.
            val shown = setOf(SettingsPage.APPEARANCE, SettingsPage.HOME, SettingsPage.GOALS, SettingsPage.WIDGETS, SettingsPage.NOTIFICATIONS, SettingsPage.BACKUP)
            groups.forEach { (label, pages) ->
                val rest = pages.filter { it.first !in shown }
                if (rest.isEmpty()) return@forEach
                Spacer(Modifier.height(24.dp))
                Text(label, color = t.text, style = Mythic.h3, modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(9.dp))
                rest.forEach { (p, sum) -> SettingLine(p.icon, p.title, sum) { go(p) }; Spacer(Modifier.height(9.dp)) }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Version ${com.hobbies.tracker.BuildConfig.VERSION_NAME} · build ${com.hobbies.tracker.BuildConfig.VERSION_CODE}" + if (com.hobbies.tracker.BuildConfig.IS_TEST) " · Hobbies Test" else "",
                color = t.muted, style = Mythic.small,
            )
        }
    }
}

/** One skin as a 66 dp landscape picture: name on the left, a check when chosen (accent rim), a ring otherwise. */
@Composable
private fun SkinChoice(skin: Skin, on: Boolean, onPick: () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(11.dp)
    val img = SkinArt.remember(skinArt(skin))
    Box(
        Modifier.fillMaxWidth().height(66.dp).clip(shape).background(Color(0xFF0B1424))
            .border(if (on) 2.dp else 1.dp, if (on) t.accent else Color.White.copy(alpha = 0.10f), shape)
            .selectable(selected = on, role = Role.RadioButton, onClick = onPick),
    ) {
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        // VI.2: each skin's thumbnail moves in its own light (its own skin's recipe, whichever skin is on).
        val own = when (skin) { Skin.ARENA -> 0; Skin.ARCHIPELAGO -> 1; Skin.ORBIT -> 2; else -> -1 }
        if (img != null && own >= 0) Box(Modifier.matchParentSize().vi2Panel(Vi2Fx.Panel.LANDSCAPE, own, skinIndex = own))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xCC050A12), Color(0x33050A12), Color(0x66050A12)))))
        Text(skin.label, color = if (on) t.accent else Color.White, style = Mythic.bodyBold, modifier = Modifier.align(Alignment.CenterStart).padding(start = 15.dp))
        Icon(if (on) Icons.Outlined.Check else Icons.Outlined.RadioButtonUnchecked, null, tint = if (on) t.accent else Color.White,
            modifier = Modifier.align(Alignment.CenterEnd).padding(end = 15.dp).size(22.dp))
    }
}

/** A 90 dp category tile: icon in the accent, a chevron, the name at the bottom. */
@Composable
private fun SettingTile(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
    Column(
        modifier.heightIn(min = 90.dp).clip(shape).background(t.surface.copy(alpha = 0.9f)).border(1.dp, t.line, shape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 11.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = t.accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = t.text.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(label, color = t.text, style = Mythic.bodyBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** A full-width category row (65 dp): icon, name (and its live summary), chevron. */
@Composable
private fun SettingLine(icon: ImageVector, title: String, summary: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.RADIUS.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 65.dp).clip(shape).background(t.surface.copy(alpha = 0.9f)).border(1.dp, t.line, shape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 15.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = t.accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = t.text, style = Mythic.bodyBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (summary.isNotBlank()) Text(summary, color = t.muted, style = Mythic.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = t.text.copy(alpha = 0.8f))
    }
}
