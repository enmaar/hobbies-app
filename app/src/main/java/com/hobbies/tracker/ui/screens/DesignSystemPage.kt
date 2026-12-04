package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.ui.components.CardDivider
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.GroupLabel
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.NavRow
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.SettingRow
import com.hobbies.tracker.ui.components.Status
import com.hobbies.tracker.ui.components.StatusPill
import com.hobbies.tracker.ui.components.StepperRow
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Radius
import com.hobbies.tracker.ui.theme.Space
import com.hobbies.tracker.ui.theme.accent

/**
 * B11: a living overview of the design system, drawn with the real components (Settings › About › Design system,
 * Hobbies Test only). Later UI batches add their new shared pieces here, so the reviewer can see them in one place.
 */
fun LazyListScope.designSystemItems() {
    item { GroupLabel("Colors") }
    item { ColorsCard() }
    item { GroupLabel("Text") }
    item { TypeCard() }
    item { GroupLabel("Controls") }
    item { RowsCard() }
    item { ButtonsCard() }
    item { FieldsCard() }
    item { GroupLabel("Layout") }
    item { LayoutCard() }
    // B12: the choice chips and the three card densities.
    item { GroupLabel("B12 · Choices and moment cards") }
    item { ChoicesCard() }
    com.hobbies.tracker.data.CardDensity.entries.forEach { d ->
        item {
            HCard {
                CardTitle("${d.label} card", d.hint)
                Spacer(Modifier.height(Space.s))
                MomentCard(
                    moment = Moment.QUICK, item = previewItem(Moment.QUICK), info = CardInfo(), actions = CardActions(),
                    onOpen = {}, onAdd = {}, density = d, covers = true,
                )
                Spacer(Modifier.height(Space.s))
                MomentCard(moment = Moment.CAR, item = null, info = CardInfo(), actions = CardActions(), onOpen = {}, onAdd = {}, density = d, covers = true)
            }
        }
    }
}

@Composable
private fun ChoicesCard() {
    var pick by remember { mutableStateOf(1) }
    HCard {
        CardTitle("Choice chips", "One of a few options; TalkBack reads them as radio buttons. They wrap on narrow screens.")
        com.hobbies.tracker.ui.components.ChoiceRow("A choice", "The hint changes with the choice.", listOf("One", "Two", "Three"), pick) { pick = it }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorsCard() = HCard {
    CardTitle("Night palette", "Every text color passes WCAG AA on every surface.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        listOf("Background" to C.Bg, "Surface" to C.Surface, "Raised" to C.Surface2, "Text 16:1" to C.Text, "Muted 7:1" to C.Muted, "Faint 5:1" to C.Faint,
            "Violet" to C.Violet, "Amber" to C.Amber, "Rose" to C.Rose).forEach { (n, c) -> Swatch(n, c) }
    }
    CardDivider()
    CardTitle("Six moments", "Accents only mark their moment; they are never the only sign of a state.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Moment.entries.forEach { m -> Swatch("${m.emoji} ${m.label}", m.accent) }
    }
}

@Composable
private fun Swatch(name: String, color: Color) {
    Column(Modifier.width(96.dp)) {
        Box(Modifier.fillMaxWidth().height(40.dp).background(color, RoundedCornerShape(Radius.chip)).border(1.dp, C.Line, RoundedCornerShape(Radius.chip)))
        Text(name, style = MaterialTheme.typography.bodySmall, color = C.Muted, maxLines = 2)
    }
}

@Composable
private fun TypeCard() = HCard {
    val t = MaterialTheme.typography
    listOf<Pair<String, TextStyle>>(
        "Screen title" to t.headlineMedium, "Page title" to t.headlineSmall, "Card title" to t.titleMedium,
        "Row title, strong" to t.titleSmall, "Row title, main text" to t.bodyLarge, "Hints and paragraphs" to t.bodyMedium,
        "Small print and status" to t.bodySmall, "Button label" to t.labelLarge, "Group label" to t.labelSmall,
    ).forEach { (n, st) ->
        Text(if (st == t.labelSmall) n.uppercase() else n, style = st, color = if (st == t.bodyMedium || st == t.bodySmall) C.Muted else C.Text)
        Spacer(Modifier.height(Space.xxs))
    }
    Note("All sizes follow Android's font size setting.", color = C.Faint)
}

@Composable
private fun RowsCard() {
    var on by remember { mutableStateOf(true) }
    var off by remember { mutableStateOf(false) }
    var n by remember { mutableIntStateOf(2) }
    HCard {
        CardTitle("Rows and switches", "Every row is at least 56 dp tall; the whole row is the touch target.")
        SwitchRow("A switch that is on", "Tap anywhere on the row.", on) { on = it }
        SwitchRow("A switch that is off", null, off) { off = it }
        SwitchRow("Not available right now", "Greyed out, still readable.", checked = false, enabled = false) {}
        StepperRow("A number", "− and + are 48 dp buttons.", n, "of the number", onMinus = { n = (n - 1).coerceAtLeast(0) }, onPlus = { n++ })
        SettingRow("A row with an action", "Short hint under the title.") { TextAction("Change", {}) }
        CardDivider()
        NavRow(Icons.Outlined.DirectionsCar, Moment.CAR.accent, "A category", "Live summary of what is set") {}
        CardDivider()
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            StatusPill("On", Status.OK); StatusPill("Check", Status.WARN); StatusPill("Off", Status.OFF)
        }
    }
}

@Composable
private fun ButtonsCard() {
    var dialog by remember { mutableStateOf(false) }
    HCard {
        CardTitle("Buttons", "One main action per card; the rest are quieter.")
        PrimaryButton("Main action", {}, Modifier.fillMaxWidth())
        Spacer(Modifier.height(Space.xs))
        SecondaryButton("Second action", { dialog = true }, Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextAction("Text action", {}); TextAction("Remove", {}, danger = true); TextAction("Disabled", {}, enabled = false)
        }
        PrimaryButton("Main action, disabled", {}, Modifier.fillMaxWidth(), enabled = false)
    }
    if (dialog) AlertDialog(
        onDismissRequest = { dialog = false },
        title = { Text("A dialog") },
        text = { Text("Dialogs use the raised surface, a clear title, and the safe choice on the left.", color = C.Muted) },
        confirmButton = { TextButton(onClick = { dialog = false }) { Text("OK") } },
        dismissButton = { TextButton(onClick = { dialog = false }) { Text("Cancel") } },
        containerColor = C.Surface2,
    )
}

@Composable
private fun FieldsCard() {
    var a by remember { mutableStateOf("Plain text") }
    var b by remember { mutableStateOf("made-up-demo-key") }
    HCard {
        CardTitle("Text fields", "Keys and tokens are dots, with an eye button to check them.")
        Field(a, { a = it }, "A field")
        Spacer(Modifier.height(Space.xs))
        Field(b, { b = it }, "A secret field", secret = true)
    }
}

@Composable
private fun LayoutCard() = HCard {
    CardTitle("Spacing and shapes", "4 dp grid: 4 · 8 · 12 · 16 · 24 · 32. Screen margin 16, gap between cards 12.")
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        listOf(4, 8, 12, 16, 24, 32).forEach { Box(Modifier.size(it.dp).background(C.Violet.copy(alpha = 0.7f), RoundedCornerShape(2.dp))) }
    }
    Spacer(Modifier.height(Space.s))
    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        listOf("Card 20" to Radius.card, "Inner 14" to Radius.inner, "Chip 12" to Radius.chip).forEach { (n, r) ->
            Box(Modifier.size(72.dp, 48.dp).background(C.Surface2, RoundedCornerShape(r)).border(1.dp, C.Line, RoundedCornerShape(r)), contentAlignment = Alignment.Center) {
                Text(n, style = MaterialTheme.typography.bodySmall, color = C.Muted)
            }
        }
    }
    Spacer(Modifier.height(Space.s))
    Note("Ornaments, glow and big animations are kept for the hero, rare rewards and bosses, never for ordinary controls.", color = C.Faint)
}
