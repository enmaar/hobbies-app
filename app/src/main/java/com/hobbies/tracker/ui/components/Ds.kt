package com.hobbies.tracker.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Dim
import com.hobbies.tracker.ui.theme.Radius
import com.hobbies.tracker.ui.theme.Space

/*
 * B11 design system: the shared building blocks. Screens use these instead of their own styling, so every card,
 * row, switch and button looks and behaves the same, is at least 48 dp to hit, and reads well with large text.
 * A live overview of all of them: Settings › About › Design system (Hobbies Test only), see DesignSystemPage.
 */

/** False on a Settings page whose top bar already says what the (only) card is about: the card then skips its title. */
val LocalCardTitles = compositionLocalOf { true }

/** A soft dark card: the one surface for grouped content. No glow, a hairline edge so it separates from the night sky. */
@Composable
fun HCard(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(Space.m), content: @Composable ColumnScope.() -> Unit) {
    if (LocalMythicFrame.current) {
        // D891: inside the shared frame in a new skin, a card is a Mythic panel (surface gradient, hairline rim, radius 15).
        val t = com.hobbies.tracker.ui.screens.LocalMythic.current
        val shape = RoundedCornerShape(com.hobbies.tracker.ui.screens.Mythic.RADIUS.dp)
        Column(
            modifier.fillMaxWidth().clip(shape)
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(t.surface.copy(alpha = 0.94f), t.surface.copy(alpha = 0.84f))))
                .border(1.dp, t.line.copy(alpha = 0.9f), shape).padding(padding),
            content = content,
        )
        return
    }
    Surface(
        shape = RoundedCornerShape(Radius.card),
        color = C.Surface,
        border = BorderStroke(1.dp, C.Line),
        modifier = modifier.fillMaxWidth(),
    ) { Column(Modifier.padding(padding), content = content) }
}

/** The title of a card (and an optional line under it). Marked as a heading for screen readers. */
@Composable
fun CardTitle(text: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.padding(bottom = Space.xs)) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = C.Text, modifier = Modifier.semantics { heading() })
        subtitle?.let { FoldText(it, MaterialTheme.typography.bodyMedium, C.Muted) }
    }
}

/** Small spaced capitals above a group of cards or rows ("MOMENTS", "DATA"). */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(), style = MaterialTheme.typography.labelSmall, color = C.Faint,
        modifier = modifier.padding(start = Space.xxs, top = Space.xs, bottom = Space.xxs).semantics { heading() },
    )
}

/** A plain paragraph of help text inside a card. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, color: Color = C.Muted) {
    FoldText(text, MaterialTheme.typography.bodyMedium, color, modifier.padding(vertical = Space.xxs))
}

/** Restyle (D907): when a help text counts as long (it folds to two lines in a new skin, with More / Less). */
object FoldRules {
    const val LINES = 2
    fun long(text: String): Boolean = text.length > 110 || text.count { it == '\n' } >= 2
}

/**
 * Restyle (D907): help text on the shared frame's pages. In a new skin a long text shows its first two lines and a
 * "More" link that opens it in place (nothing is removed; TalkBack always reads the whole text). [tappable] = false inside
 * a row that is itself one big button or switch: there the text stops at three lines with "…" instead. The current look
 * ([Skin.CLASSIC]) always shows the whole text, as before.
 */
@Composable
fun FoldText(text: String, style: androidx.compose.ui.text.TextStyle, color: Color, modifier: Modifier = Modifier, tappable: Boolean = true) {
    if (!LocalMythicFrame.current || !FoldRules.long(text)) { Text(text, style = style, color = color, modifier = modifier); return }
    if (!tappable) { Text(text, style = style, color = color, maxLines = FoldRules.LINES + 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = modifier); return }
    var open by androidx.compose.runtime.saveable.rememberSaveable(text) { androidx.compose.runtime.mutableStateOf(false) }
    var cut by androidx.compose.runtime.remember(text) { androidx.compose.runtime.mutableStateOf(false) }
    Column(modifier) {
        Text(text, style = style, color = color, maxLines = if (open) Int.MAX_VALUE else FoldRules.LINES,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, onTextLayout = { if (!open) cut = it.hasVisualOverflow })
        if (open || cut) Text(if (open) "Less" else "More", style = MaterialTheme.typography.labelLarge, color = com.hobbies.tracker.ui.screens.LocalMythic.current.accent,
            modifier = Modifier.clip(RoundedCornerShape(Radius.inner)).clickable(role = Role.Button, onClickLabel = if (open) "Show less" else "Show the whole text") { open = !open }
                .heightIn(min = Dim.touch).padding(end = Space.s, top = Space.xs, bottom = Space.xs).wrapContentHeight(Alignment.CenterVertically))
    }
}

/** A thin line between parts of a card. */
@Composable
fun CardDivider(modifier: Modifier = Modifier) = HorizontalDivider(modifier.padding(vertical = Space.xs), color = C.Line)

/** A round tinted badge with an icon, in front of a category or a row. */
@Composable
fun IconBadge(icon: ImageVector, tint: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.size(Dim.badge).clip(CircleShape).background(tint.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(Dim.icon)) }
}

/**
 * The standard row: title, optional hint under it, and something on the right (a button, a switch, a value).
 * With [onClick] the whole row is one big touch target. At least 56 dp tall; the title wraps instead of being cut.
 */
@Composable
fun SettingRow(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tint: Color = C.Violet,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = Dim.row).clip(RoundedCornerShape(Radius.inner))
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { IconBadge(it, tint); Spacer(Modifier.width(Space.s)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = C.Text)
            subtitle?.let { FoldText(it, MaterialTheme.typography.bodyMedium, C.Muted, tappable = onClick == null) }
        }
        if (trailing != null) {
            Spacer(Modifier.width(Space.xs))
            trailing()
        }
    }
}

/** A setting that is on or off. The whole row flips the switch (one big target), and TalkBack reads it as a switch. */
@Composable
fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Dim.row).clip(RoundedCornerShape(Radius.inner))
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) C.Text else C.Faint)
            subtitle?.let { FoldText(it, MaterialTheme.typography.bodyMedium, C.Muted, tappable = false) }
        }
        Spacer(Modifier.width(Space.s))
        Switch(
            checked = checked, onCheckedChange = null, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = C.Violet, checkedThumbColor = C.Bg, checkedBorderColor = C.Violet,
                uncheckedTrackColor = C.Surface2, uncheckedThumbColor = C.Muted, uncheckedBorderColor = C.Faint,
            ),
        )
    }
}

/** A number with − and + (each a 48 dp button). TalkBack hears "Fewer/More <what>" and the current value. */
@Composable
fun StepperRow(title: String, subtitle: String? = null, value: Int, what: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    val stepper: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { stateDescription = "$value" }) {
            IconButton(onClick = onMinus) { Icon(Icons.Filled.Remove, "Fewer $what", tint = C.Text) }
            Text("$value", style = MaterialTheme.typography.titleMedium, color = C.Text)
            IconButton(onClick = onPlus) { Icon(Icons.Filled.Add, "More $what", tint = C.Text) }
        }
    }
    // With very large text the hint gets the full width and the − / + buttons move under it.
    if (LocalDensity.current.fontScale >= 1.5f) Column(Modifier.fillMaxWidth().padding(vertical = Space.xs)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = C.Text)
        subtitle?.let { FoldText(it, MaterialTheme.typography.bodyMedium, C.Muted) }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) { stepper() }
    } else SettingRow(title, subtitle) { stepper() }
}

/** A category in a list: badge, name, a short live summary, and a chevron. The whole row opens it. */
@Composable
fun NavRow(icon: ImageVector, tint: Color, title: String, summary: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(Radius.inner))
            .clickable(role = Role.Button, onClickLabel = "Open", onClick = onClick)
            .padding(horizontal = Space.s, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, tint)
        Spacer(Modifier.width(Space.s))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = C.Text)
            summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = C.Muted) }  // wraps fully, also with very large text
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = C.Faint)
    }
}

/** The main action of a card. One per card at most. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = Dim.touch),
        shape = RoundedCornerShape(Radius.chip),
        colors = ButtonDefaults.buttonColors(containerColor = C.Violet, contentColor = C.Bg, disabledContainerColor = C.Surface2, disabledContentColor = C.Faint),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** A second, quieter action. */
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = Dim.touch),
        shape = RoundedCornerShape(Radius.chip),
        border = BorderStroke(1.dp, if (enabled) C.Violet.copy(alpha = 0.6f) else C.Line),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = C.Violet),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** A light text action inside a row ("Change", "Allow"). [danger] makes it rose for things that remove or stop. */
@Composable
fun TextAction(text: String, onClick: () -> Unit, enabled: Boolean = true, danger: Boolean = false, description: String? = null) {
    // P5-02a: [description] gives a screen reader the row's context ("Pin: 40 XP to Level 13") on the button itself.
    val m = Modifier.heightIn(min = Dim.touch).let { if (description != null) it.semantics { contentDescription = description } else it }
    TextButton(onClick = onClick, enabled = enabled, modifier = m) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (!enabled) C.Faint else if (danger) C.Rose else C.Violet)
    }
}

/** F1 (D816): the colors are read when drawn (they follow the skin and the accent), never frozen when the enum is made. */
enum class Status(val mark: String, private val pick: () -> Color) {
    OK("✓", { C.Success }), WARN("!", { C.Amber }), OFF("○", { C.Muted }), INFO("i", { C.Violet });
    val color: Color get() = pick()
}

/** A small status label. Shape and a mark (✓ ! ○) say the same as the color, so it also works without color. */
@Composable
fun StatusPill(text: String, status: Status, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(Radius.pill)).background(status.color.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(status.mark, style = MaterialTheme.typography.labelLarge, color = status.color)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = status.color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    // P7-09 A11Y-12: the resting border at full Faint (about 4.9:1 on the cards) instead of 60 % (about 2.7:1).
    focusedBorderColor = C.Violet, unfocusedBorderColor = C.Faint,
    focusedLabelColor = C.Violet, unfocusedLabelColor = C.Muted, cursorColor = C.Violet,
    focusedTextColor = C.Text, unfocusedTextColor = C.Text,
)

/** A one-line text field in the app's style. [secret] hides the text as dots, with an eye button to check what you typed. */
@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, secret: Boolean = false, suggestions: Boolean = !secret) {
    var shown by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value, onChange, label = { Text(label) }, singleLine = true,
        visualTransformation = if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (secret) ({
            IconButton(onClick = { shown = !shown }) {
                Icon(if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (shown) "Hide $label" else "Show $label", tint = C.Muted)
            }
        }) else null,
        // B11 review: a secret never goes to the keyboard's suggestions or learned words (password keyboard, no autocorrect).
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done)
            else KeyboardOptions(autoCorrectEnabled = suggestions, imeAction = ImeAction.Done),
        shape = RoundedCornerShape(Radius.chip),
        colors = fieldColors(),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * A Settings detail page: a back arrow, the page title and its cards in a scrolling list, with the system bars and
 * the keyboard kept clear. Back (arrow or the phone's back gesture) returns to the Settings overview.
 *
 * Screen fix 1 (D891): the one shared frame of every Settings page, Discover, Releases, Year in review, Habits and the
 * old Village. In a new skin it wears the Mythic page (the skin's sky band behind the header, the Mythic title and
 * back button) and its [HCard]s become Mythic panels; edge to edge as every Mythic page (D57). The current look
 * ([Skin.CLASSIC]) keeps exactly the frame it had.
 */
@Composable
fun PageScaffold(title: String, onBack: () -> Unit, state: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(), content: LazyListScope.() -> Unit) {
    if (com.hobbies.tracker.ui.screens.Mythic.on) {
        com.hobbies.tracker.ui.screens.MythicPage(title, onBack) { top ->
            androidx.compose.runtime.CompositionLocalProvider(LocalMythicFrame provides true) {
                LazyColumn(
                    Modifier.fillMaxSize().navigationBarsPadding().imePadding(),
                    state = state,
                    contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = top + Space.s, bottom = Space.xl),
                    verticalArrangement = Arrangement.spacedBy(Space.cards),
                    content = content,
                )
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().background(C.Bg).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = Space.xxs, end = Space.m, top = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.Text) }
            Spacer(Modifier.width(Space.xxs))
            Text(title, style = MaterialTheme.typography.headlineSmall, color = C.Text, modifier = Modifier.semantics { heading() })
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(start = Space.screen, end = Space.screen, top = Space.s, bottom = Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.cards),
            content = content,
        )
    }
}

/** True inside a [PageScaffold] drawn in a new skin: its [HCard]s draw as Mythic panels (D891). */
val LocalMythicFrame = compositionLocalOf { false }

/** Space that keeps a list's last card clear of something below it. */
@Composable
fun Gap(h: androidx.compose.ui.unit.Dp = Space.s) = Spacer(Modifier.height(h))

/**
 * B12: one choice out of a few (card density, text size, motion …). Each option is a 48 dp chip; TalkBack reads them as
 * radio buttons in one group. The chips wrap onto a second line on narrow screens or with large text.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChoiceRow(title: String, hint: String?, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = Space.xs)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = C.Text)
        hint?.let { FoldText(it, MaterialTheme.typography.bodyMedium, C.Muted) }
        Spacer(Modifier.height(Space.xs))
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            options.forEachIndexed { i, label ->
                val on = i == selected
                val shape = RoundedCornerShape(Radius.chip)
                Box(
                    Modifier.heightIn(min = Dim.touch).clip(shape)
                        .background(if (on) C.Violet.copy(alpha = 0.18f) else C.Surface2)
                        .border(1.dp, if (on) C.Violet else C.Line, shape)
                        .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(i) })
                        .padding(horizontal = Space.m),
                    contentAlignment = Alignment.Center,
                ) {
                    Text((if (on) "✓ " else "") + label, style = MaterialTheme.typography.labelLarge, color = if (on) C.Text else C.Muted)
                }
            }
        }
    }
}
