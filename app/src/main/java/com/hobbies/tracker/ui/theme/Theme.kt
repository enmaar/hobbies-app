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
 * B11 design system: the colors. Phase 8 Wave 1 (D786, owner card 2026-12-20 "Approve, keep my accent"): the planes and
 * ink are now Warm Midnight (canvas #10131C, surface #181D29, raised #1D2330, sheet #252C3B; ink #FFF4E4 / #C1C9D9 /
 * #A9B4C8). The names stay, so every screen follows without changes. Every text color passes WCAG AA on every plane
 * (worst text pair: Faint on Sheet 6.7:1; see reports/P8-W1-B1.md). Your chosen accent stays the main accent (primary
 * buttons, Save); [Apricot] is only a small warm detail (the bookmark on a cover without art).
 * Moment accents live on [Moment.color] (car amber, quick rose, Kobo green, Deck violet, big screen teal, bedtime blue).
 */
object C {
    val Bg = Color(0xFF10131C)
    val Surface = Color(0xFF181D29)
    val Surface2 = Color(0xFF1D2330)
    /** Wave 1: the solid sheet plane (bottom sheets, menus). */
    val Sheet = Color(0xFF252C3B)
    /** Decorative divider only (never the only edge of a control). */
    val Line = Color(0xFF353E50)
    /** Wave 1: an outline that has to be seen (3:1 on every plane). */
    val Outline = Color(0xFF8591A6)
    val Text = Color(0xFFFFF4E4)
    val Muted = Color(0xFFC1C9D9)
    val Faint = Color(0xFFA9B4C8)
    /** Wave 1: the small warm detail (the bookmark). Never the main button color. */
    val Apricot = Color(0xFFFFD39A)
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

/**
 * Phase 8 Wave 1 type (D786), used on Home and the bottom dock for now (other screens follow in their own batch).
 * All in sp, so Android's font size and the app's text size still apply.
 */
object W1 {
    /** Page or reveal title only: system serif 30/36 medium. */
    val page = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium, fontSize = 30.sp, lineHeight = 36.sp)
    val title = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp)
    val section = TextStyle(fontWeight = FontWeight.Normal, fontSize = 18.sp, lineHeight = 24.sp)
    val body = TextStyle(fontSize = 16.sp, lineHeight = 23.sp)
    val action = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
    val secondary = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
    val meta = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    /** The running timer: tabular digits so the width never jumps. */
    val timer = TextStyle(fontWeight = FontWeight.Medium, fontSize = 26.sp, lineHeight = 32.sp, fontFeatureSettings = "tnum")
    /** Side margin on Home (20 dp at 411 dp wide, 16 dp at 360 dp and below). */
    fun margin(widthDp: Int) = if (widthDp <= 360) 16.dp else 20.dp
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
    outline = C.Outline,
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
