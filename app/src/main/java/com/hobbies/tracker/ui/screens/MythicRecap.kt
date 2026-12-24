package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Restyle (D908): in a new skin the weekly, monthly and yearly recaps are one Recap page with a Week | Month | Year
 * switch. Each part keeps its own route ("week", "recap", "year"), so links, shortcuts and test hooks stay the same; the
 * switch replaces the part on the screen (Back leaves the Recap page at once).
 */
object RecapTabs {
    const val WEEK = 0
    const val MONTH = 1
    const val YEAR = 2
    val LABELS = listOf("Week", "Month", "Year")
    val ROUTES = listOf("week", "recap", "year")

    /** The route of part [i] (unknown parts: the week). */
    fun route(i: Int): String = ROUTES.getOrElse(i) { ROUTES[WEEK] }
}

/** The Week | Month | Year switch at the top of the Recap page (inside a [MythicPage]). */
@Composable
fun RecapTabs(selected: Int, onSwitch: (String) -> Unit) =
    MythicTabs(RecapTabs.LABELS, selected, { if (it != selected) onSwitch(RecapTabs.route(it)) })

/**
 * Restyle polish (owner's 1430 screenshots): one skin chip for the restyled pages' small choices (Recap's This week /
 * Last week, the museum's tabs and filters): the skin's accent when chosen, its surface otherwise, 48 dp, read out as
 * a selectable choice. Put several inside a Row with `selectableGroup()`.
 */
@Composable
internal fun MythicChip(label: String, on: Boolean, onClick: () -> Unit) {
    val t = LocalMythic.current
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)
    androidx.compose.material3.Text(label, color = if (on) t.onAccent else t.text, style = Mythic.label, maxLines = 1,
        modifier = Modifier.clip(shape).background(if (on) t.accent else t.surface.copy(alpha = 0.85f)).border(1.dp, if (on) t.accent else t.line, shape)
            .selectable(selected = on, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 14.dp))
}

/**
 * Restyle polish (owner's 1430 screenshots): the calm empty state of a restyled page (Museum, Discover, Add a title): a
 * large symbol, one line and a short explanation in a skin panel, with an optional button, instead of a bare line above a
 * large empty space.
 */
@Composable
internal fun MythicEmpty(symbol: String, title: String, text: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    val t = LocalMythic.current
    MythicPanel(modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp, vertical = 26.dp)) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.material3.Text(symbol, fontSize = capSp(44.sp), modifier = Modifier.clearAndSetSemantics { })
            androidx.compose.foundation.layout.Spacer(Modifier.heightIn(min = 10.dp))
            androidx.compose.material3.Text(title, color = t.text, style = Mythic.h3, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            androidx.compose.foundation.layout.Spacer(Modifier.heightIn(min = 6.dp))
            androidx.compose.material3.Text(text, color = t.muted, style = Mythic.small, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            if (action != null) {
                androidx.compose.foundation.layout.Spacer(Modifier.heightIn(min = 16.dp))
                MythicPrimary(action, onAction, Modifier.fillMaxWidth())
            }
        }
    }
}
