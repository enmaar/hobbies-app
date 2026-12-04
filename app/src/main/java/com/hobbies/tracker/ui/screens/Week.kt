package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.WeekSummary
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.theme.C
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** The weekly recap: hobby time this week next to the scrolling the app caught. */
@Composable
fun WeekScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    var weeksBack by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().background(C.Bg).statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.Text) }
            Text("🗓️ Weekly recap", style = MaterialTheme.typography.headlineMedium, color = C.Text)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            FilterChip(selected = weeksBack == 0, onClick = { weeksBack = 0 }, label = { Text("This week") })
            FilterChip(selected = weeksBack == 1, onClick = { weeksBack = 1 }, label = { Text("Last week") })
        }
        val s = snap ?: return@Column
        val w = WeekSummary.of(s, settings, weeksBack)
        val fmt = DateTimeFormatter.ofPattern("d MMM")
        Text("${w.start.format(fmt)} to ${w.end.format(fmt)}", color = C.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))

        WCard {
            WLabel("HOBBIES INSTEAD OF SCROLLING")
            Text(Progress.duration(w.minutes), color = C.Amber, fontSize = 40.sp, fontWeight = FontWeight.Bold)
            val diff = w.minutes - w.minutesWeekBefore
            val vs = when {
                w.minutesWeekBefore == 0 && w.minutes == 0 -> "A quiet week. The next one is yours."
                w.minutesWeekBefore == 0 -> "Nothing logged the week before, so this is all progress."
                diff >= 0 -> "▲ ${Progress.duration(diff)} more than the week before"
                else -> "▼ ${Progress.duration(-diff)} less than the week before"
            }
            Text(vs, color = if (diff >= 0) Color(0xFF7BE495) else C.Muted, fontSize = 13.sp)
        }
        Spacer(Modifier.height(12.dp))

        WCard {
            WLabel("SCROLLING CAUGHT")
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${w.caught}×", color = C.Text, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(10.dp))
                Text(if (w.caught > 0) "about ${Progress.duration(w.scrollMinutesSaved)} of scrolling saved" else "no scroll attempts caught", color = C.Muted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp))
            }
            Text("Counted from the scroll catcher and the Shorts blocker. Each catch counts as about ${WeekSummary.MINUTES_PER_CATCH} minutes of scrolling.", color = C.Faint, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))

        WCard {
            WLabel("YOUR DAYS")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                (0..6).forEach { n ->
                    val d = w.start.plusDays(n.toLong())
                    val on = d in w.activeDays
                    val future = d.isAfter(LocalDate.now())
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.size(30.dp).clip(CircleShape).background(
                                when { on -> C.Violet; w.freezeUsed && d in s.frozenDays -> Color(0xFF8ECFFF); future -> Color(0x0FFFFFFF); else -> Color(0x22FFFFFF) }
                            ),
                            contentAlignment = Alignment.Center,
                        ) { if (on) Text("✓", color = C.Bg, fontWeight = FontWeight.Bold) else if (d in s.frozenDays) Text("❄️", fontSize = 12.sp) }
                        Text(d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()), color = C.Muted, fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "${w.activeDays.size} of 7 days" + (if (w.streak > 0) " · 🔥 ${w.streak} day streak" else "") + (if (w.freezeUsed) " · ❄️ a freeze saved your streak" else ""),
                color = C.Text, fontSize = 14.sp,
            )
        }
        Spacer(Modifier.height(12.dp))

        if (w.perMoment.isNotEmpty()) {
            WCard {
                WLabel("WHERE THE TIME WENT")
                Spacer(Modifier.height(8.dp))
                val top = (w.perMoment.values.maxOrNull() ?: 1).toFloat()
                w.perMoment.entries.sortedByDescending { it.value }.forEach { (m, min) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${m.emoji} ${m.label}", color = C.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text(Progress.duration(min), color = C.Muted, fontSize = 13.sp)
                    }
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0x1FFFFFFF))) {
                        Box(Modifier.fillMaxWidth(min / top).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(m.color)))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        val facts = listOfNotNull(
            w.audiobookChapters.takeIf { it > 0 }?.let { "🎧 $it audiobook chapters" },
            w.chapters.takeIf { it > 0 }?.let { "📖 $it manga chapters" },
            w.episodes.takeIf { it > 0 }?.let { "🌙 $it episodes" },
            w.gameHours.takeIf { it > 0.0 }?.let { "🎮 ${"%.1f".format(it)} hours of games" },
        ) + w.finished.map { "🏁 Finished ${it.title}" }
        if (facts.isNotEmpty()) {
            WCard {
                WLabel("HIGHLIGHTS")
                Spacer(Modifier.height(6.dp))
                facts.forEach { Text(it, color = C.Text, fontSize = 14.sp, modifier = Modifier.padding(vertical = 3.dp)) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun WCard(content: @Composable () -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun WLabel(t: String) = Text(t, style = MaterialTheme.typography.labelSmall, color = C.Faint)
