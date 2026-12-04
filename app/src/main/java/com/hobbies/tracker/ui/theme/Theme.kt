package com.hobbies.tracker.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Moment

/**
 * B11 design system: the colors. Kept exactly as before (the cozy dark palette); every text color passes WCAG AA on
 * every surface: Text 14.7–17.2:1, Muted 6.5–7.6:1, Faint 4.9–5.7:1, accents 6.2:1 or more (see reports/B11.md).
 * Moment accents live on [Moment.color] (car amber, quick rose, Kobo green, Deck violet, big screen teal, bedtime blue).
 */
object C {
    val Bg = Color(0xFF0D0A12)
    val Surface = Color(0xFF17121F)
    val Surface2 = Color(0xFF211A2C)
    val Line = Color(0x1FFFFFFF)
    val Text = Color(0xFFF3EEF8)
    val Muted = Color(0xFFA79DB5)
    val Faint = Color(0xFF8F86A3)
    val Amber = Color(0xFFFFB454)
    val Rose = Color(0xFFFF7AB6)
    /** The B11 accent, the default. */
    val DefaultAccent = Color(0xFFA78BFA)
    private val accentState = androidx.compose.runtime.mutableStateOf(DefaultAccent)
    /**
     * B12: the app's main accent. Twilight violet unless another cozy accent was picked in Settings › Appearance
     * (every choice passes WCAG AA on every surface). A snapshot state, so screens redraw when it changes.
     * The name stays "Violet" so every existing screen follows the choice without changes.
     */
    val Violet: Color get() = accentState.value
    fun setAccent(c: Color) { if (accentState.value != c) accentState.value = c }
}

/** B12: the appearance preferences, for every screen (density, covers, holo, …). */
val LocalUi = androidx.compose.runtime.staticCompositionLocalOf { com.hobbies.tracker.data.UiPrefs() }

/** B11: spacing steps (4 dp grid). Use these instead of loose numbers so screens line up. */
object Space {
    val xxs = 4.dp
    val xs = 8.dp
    val s = 12.dp
    val m = 16.dp
    val l = 24.dp
    val xl = 32.dp
    /** Side margin of every screen. */
    val screen = 16.dp
    /** Gap between cards on a page. */
    val cards = 12.dp
}

/** B11: corner radii. Cards and sheets are soft; small things are a bit tighter. */
object Radius {
    val card = 20.dp
    val inner = 14.dp
    val chip = 12.dp
    val pill = 50
}

/** B11: sizes that keep things easy to hit and to read. */
object Dim {
    /** The smallest thing a finger has to hit (Android accessibility guideline). */
    val touch = 48.dp
    /** A settings row with a title and a one-line hint. */
    val row = 56.dp
    /** The round icon badge in front of a row or a category. */
    val badge = 40.dp
    val icon = 22.dp
}

val Moment.accent: Color get() = Color(color)

private fun scheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = C.Bg,
    secondary = C.Amber,
    background = C.Bg,
    onBackground = C.Text,
    surface = C.Surface,
    onSurface = C.Text,
    surfaceVariant = C.Surface2,
    onSurfaceVariant = C.Muted,
    surfaceContainer = C.Surface,
    surfaceContainerHigh = C.Surface2,
    surfaceContainerHighest = C.Surface2,
    surfaceContainerLow = C.Surface,
    outline = C.Line,
    outlineVariant = C.Line,
)

/**
 * B11 type ramp. All sizes are in sp, so they grow with Android's font size setting.
 *  - headlineMedium: screen titles ("Settings", greetings)
 *  - titleLarge: big card titles (a title on Home)       - titleMedium: card / section titles
 *  - titleSmall: row titles that need weight              - bodyLarge: row titles, main text (16)
 *  - bodyMedium: hints under a row, paragraphs (14)       - bodySmall: small print, status lines (12)
 *  - labelLarge: buttons (14, semibold)                   - labelSmall: overlines, group headers (12, spaced caps)
 */
private val base = Typography()
private val Type = Typography(
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 23.sp),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 21.sp),
    bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.15.sp),
    bodyMedium = base.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp),
    bodySmall = base.bodySmall.copy(fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.2.sp),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 0.2.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.2.sp),
)

/**
 * [ui] (B12): the accent and the extra text size. The text size multiplies Android's own font size, so the system
 * setting is always respected. Screens without the preferences (pop-up activities) use the defaults.
 */
@Composable
fun HobbiesTheme(ui: com.hobbies.tracker.data.UiPrefs? = null, content: @Composable () -> Unit) {
    // Pop-up activities (no [ui]) keep whatever accent the app last used and never change it.
    val prefs = ui ?: com.hobbies.tracker.data.UiPrefs(accent = AccentOf(C.Violet))
    val accent = Color(prefs.accentChoice.argb)
    if (ui != null) C.setAccent(accent)
    val scheme = androidx.compose.runtime.remember(accent) { scheme(accent) }
    val d = androidx.compose.ui.platform.LocalDensity.current
    val scale = if (ui != null) prefs.text.scale else 1f
    androidx.compose.runtime.CompositionLocalProvider(
        LocalUi provides prefs,
        androidx.compose.ui.platform.LocalDensity provides if (scale == 1f) d else androidx.compose.ui.unit.Density(d.density, d.fontScale * scale),
    ) {
        MaterialTheme(colorScheme = scheme, typography = Type, content = content)
    }
}

/** The name of the accent choice with this color (Twilight violet when none matches). */
private fun AccentOf(c: Color): String =
    com.hobbies.tracker.data.AccentChoice.entries.firstOrNull { Color(it.argb) == c }?.name ?: com.hobbies.tracker.data.AccentChoice.VIOLET.name
