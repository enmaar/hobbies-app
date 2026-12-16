package com.hobbies.tracker.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * P7-09d (A11Y-4): the calm month view of the habit and gym pages, one bubble per day. A marked day is not told by colour
 * alone: it gets a ring and a bright, bold number (the plain number stays faint). Bubbles grow with large text instead of
 * clipping, and TalkBack hears one short summary ([monthDotsSummary]) instead of the numbers 1 to 31 without state.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonthDots(today: LocalDate, marked: Set<LocalDate>, tint: Color, what: String, modifier: Modifier = Modifier) {
    val first = today.withDayOfMonth(1)
    val spoken = remember(today, marked, what) { monthDotsSummary(today, marked, what) }
    FlowRow(
        modifier.fillMaxWidth().padding(top = Space.xs).clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = 7,
    ) {
        (0 until today.lengthOfMonth()).forEach { i ->
            val d = first.plusDays(i.toLong())
            val on = d in marked
            var m = Modifier.sizeIn(minWidth = 22.dp, minHeight = 22.dp).clip(CircleShape)
                .background(if (on) tint.copy(alpha = 0.45f) else C.Surface2)
            if (on) m = m.border(1.5.dp, tint, CircleShape)
            Box(m.padding(horizontal = 2.dp), contentAlignment = Alignment.Center) {
                Text(
                    "${d.dayOfMonth}", color = if (on) C.Text else C.Faint, fontSize = 9.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, maxLines = 1, softWrap = false, lineHeight = 11.sp,
                )
            }
        }
    }
}

/**
 * What TalkBack says for a [MonthDots] grid: the month, how many days are marked, and which ones (only days of [today]'s
 * month count; the month is named in English like the rest of the sentence). For example "December: gym visits on 3 days: 2, 9 and 14." or "December: no prayer marks yet."
 */
fun monthDotsSummary(today: LocalDate, marked: Set<LocalDate>, what: String, locale: Locale = Locale.ENGLISH): String {
    val month = today.month.getDisplayName(TextStyle.FULL, locale)
    val days = marked.filter { it.year == today.year && it.month == today.month }.map { it.dayOfMonth }.distinct().sorted()
    if (days.isEmpty()) return "$month: no $what yet."
    val list = if (days.size == 1) "${days[0]}" else days.dropLast(1).joinToString(", ") + " and " + days.last()
    return "$month: $what on ${days.size} ${if (days.size == 1) "day" else "days"}: $list."
}
