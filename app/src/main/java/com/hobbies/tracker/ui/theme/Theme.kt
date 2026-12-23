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
 * B11 design system: the colors. Phase 8 Wave 1 (D786) made them Warm Midnight; B1b (owner card 2026-12-21 "Approve
 * B1b look") warms them to the Sanctuary target: canvas #100E19, surface #151120, raised #241C32, sheet #2D233D, divider
 * #41334F; ink #FFF6E9 / #D0C6DC / #B3A8C2; lavender accent #CE9AF5. The names stay, so every screen follows without
 * changes (one shared set, so tabs never flash between two palettes). Every text color passes WCAG AA on every plane
 * (worst text pair: Faint on Sheet 6.5:1; Outline 4.7:1 or more; see reports/P8-W1-B1a-Sanctuary.md, B1b). Your chosen
 * accent stays the main accent (primary buttons, Save); [Apricot] is only a small warm detail.
 * Moment accents live on [Moment.color] (car amber, quick rose, Kobo green, Deck violet, big screen teal, bedtime blue).
 *
 * Phase 8 F1 (D816): every color here is read from the current skin ([Skins.current], a snapshot state, so screens
 * redraw when it changes). [Skin.CLASSIC] holds exactly the values above (the real app's look until the owner switches
 * it); Arena, Archipelago and Orbit hold the S0-A sets. In a new skin the skin's own primary replaces the accent choice
 * (no mixing of skin identities); the accent choice still applies to the current look.
 */
object C {
    private val p: Palette get() = Skins.current.palette
    val Bg: Color get() = p.bg
    val Surface: Color get() = p.surface
    val Surface2: Color get() = p.surface2
    /** Wave 1: the solid sheet plane (bottom sheets, menus). */
    val Sheet: Color get() = p.sheet
    /** Decorative divider only (never the only edge of a control). */
    val Line: Color get() = p.line
    /** Wave 1: an outline that has to be seen (3:1 on every plane). */
    val Outline: Color get() = p.outline
    val Text: Color get() = p.text
    val Muted: Color get() = p.muted
    val Faint: Color get() = p.faint
    /** Wave 1: the small warm detail (the bookmark). Never the main button color. */
    val Apricot: Color get() = p.apricot
    val Amber: Color get() = p.amber
    val Rose: Color get() = p.rose
    /** The B11 accent, the default. */
    val DefaultAccent = Color(0xFFCE9AF5)
    private val accentState = androidx.compose.runtime.mutableStateOf(DefaultAccent)
    /**
     * B12: the app's main accent. Twilight violet unless another cozy accent was picked in Settings › Appearance
     * (every choice passes WCAG AA on every surface). A snapshot state, so screens redraw when it changes.
     * The name stays "Violet" so every existing screen follows the choice without changes.
     * F1: a new skin's own primary wins over the choice.
     */
    val Violet: Color get() = p.primary ?: accentState.value
    fun setAccent(c: Color) { if (accentState.value != c) accentState.value = c }

    // F1 (D816): the roles of the S0-A sets. In the current look they are the values the screens used before.
    /** Text and icons on a filled primary button. */
    val OnPrimary: Color get() = p.onPrimary
    /** The selected item's outline or marker (always with a visible label too). */
    val Selection: Color get() = p.selection ?: Violet
    /** A boss's or the hero's hit points. */
    val Hp: Color get() = p.hp
    /** The empty part of a bar. */
    val Track: Color get() = p.track
    val Success: Color get() = p.success
    val Warning: Color get() = p.warning
    /** Errors always come with a written explanation. */
    val Error: Color get() = p.error
    val Disabled: Color get() = p.disabled
    val Pressed: Color get() = p.pressed ?: Violet

    // F1: one-off shades that some screens used before F1. The current look keeps each exact shade; a new skin uses the role.
    /** "Finished" and "better than last week" (the current look's #7BE495). */
    val Done: Color get() = legacy(0xFF7BE495, p.success)
    /** Home's "goal reached" (#85DEB5). */
    val Reached: Color get() = legacy(0xFF85DEB5, p.success)
    /** Backup's "all good" (#7EE0A1). */
    val Saved: Color get() = legacy(0xFF7EE0A1, p.success)
    /** The Hero tab's "your home needs care" (#FF8A9A). */
    val Care: Color get() = legacy(0xFFFF8A9A, p.error)
    /** Boss HP on Home (B1a's muted coral #FF8589). */
    val HomeHp: Color get() = legacy(0xFFFF8589, p.hp)
    /** The plane behind the hero picture while it loads (#1B1430). */
    val ArtBack: Color get() = legacy(0xFF1B1430, p.surface2)
    /** The soft light behind a boss picture that is not a cut-out (#4A3F55). */
    val ArtGlow: Color get() = legacy(0xFF4A3F55, p.surface2)
    /** A thin bar's empty part on the Stats tab (white 8 %); a new skin uses its track. */
    val TrackSoft: Color get() = legacy(0x14FFFFFF, p.track)
    /** The empty part of the Home boss HP bar (white 20 %); a new skin uses its track. */
    val TrackStrong: Color get() = legacy(0x33FFFFFF, p.track)
    /** A completed weekly goal card (#2A2036). */
    val DoneCard: Color get() = legacy(0xFF2A2036, p.surface2)
    /** A wardrobe tile you don't own yet (#0F0B15). */
    val Locked: Color get() = legacy(0xFF0F0B15, p.bg)
    /** The base of the full-screen pop-ups (blocker, scroll catcher, reader bar; #10131C). */
    val Overlay: Color get() = legacy(0xFF10131C, p.bg)
    /** Home's deep window surround (#0D0A12). */
    val Deep: Color get() = legacy(0xFF0D0A12, p.bg)

    private fun legacy(classic: Long, role: Color): Color = if (Skins.current == Skin.CLASSIC) Color(classic) else role
}

/**
 * Phase 8 F1 (D816): one skin's colors. [primary] and [selection] and [pressed] null mean "the accent choice" (the
 * current look only).
 */
@androidx.compose.runtime.Immutable
data class Palette(
    val bg: Color, val surface: Color, val surface2: Color, val sheet: Color, val line: Color, val outline: Color,
    val text: Color, val muted: Color, val faint: Color,
    val apricot: Color, val amber: Color, val rose: Color,
    val primary: Color?, val onPrimary: Color, val selection: Color?, val pressed: Color?,
    val hp: Color, val track: Color, val success: Color, val warning: Color, val error: Color, val disabled: Color,
)

/** F1: one skin's corners (dp), from S0-A "Finish". */
@androidx.compose.runtime.Immutable
data class SkinShape(val panel: Int, val button: Int, val row: Int, val sheet: Int, val dialog: Int, val chip: Int)

/** F1: one skin's two type families: headings and body. Null = the system font (the current look's titles and body). */
class SkinFonts(val heading: FontFamily?, val body: FontFamily?)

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
 * F1 (D816): the families follow the skin (the current look: Lora headings, system sans; a new skin: its heading family
 * and Inter). Sizes are unchanged in F1; the skins' own S0-A ramp is [SkinType], for the skins' own screens (P1 on).
 */
object W1 {
    private val sets = java.util.concurrent.ConcurrentHashMap<Skin, W1Set>()
    private val now: W1Set get() = Skins.current.let { k -> sets.getOrPut(k) { W1Set(SkinFontFiles.of(k), k == Skin.CLASSIC) } }

    /**
     * B1b: the bundled Lora serif (SIL OFL 1.1, licence in assets/licenses/lora_ofl.txt; the variable font, unchanged,
     * so no runtime download). Headings only; titles and numbers stay in the system sans. F1: a new skin's heading family.
     */
    val serif: FontFamily get() = now.serif
    /** Page title ("Today"): Lora bold 31/37 (B1b). */
    val page: TextStyle get() = now.page
    /** B1b: a section heading on Home ("Other moments"): Lora semibold 21/27 (fits beside What now? at 320 dp). */
    val heading: TextStyle get() = now.heading
    val title: TextStyle get() = now.title
    /** B1b: the focus title, bold sans 22/27. */
    val focusTitle: TextStyle get() = now.focusTitle
    /** B1b: a secondary row title, semibold 17.5/22. */
    val rowTitle: TextStyle get() = now.rowTitle
    /** B1b: one progress line, 15.5/20. */
    val progress: TextStyle get() = now.progress
    /** B1b: the big dock button, bold 19/24. */
    val dock: TextStyle get() = now.dock
    val section: TextStyle get() = now.section
    val body: TextStyle get() = now.body
    val action: TextStyle get() = now.action
    val secondary: TextStyle get() = now.secondary
    val meta: TextStyle get() = now.meta
    /** The running timer: tabular digits so the width never jumps. */
    val timer: TextStyle get() = now.timer
    /** Side margin on Home (20 dp at 411 dp wide, 16 dp at 360 dp and below). */
    fun margin(widthDp: Int) = if (widthDp <= 360) 16.dp else 20.dp
}

/** F1: the W1 styles in one skin's families (built once per skin). The current look: exactly the B1b styles. */
private class W1Set(f: SkinFonts, classic: Boolean) {
    val serif: FontFamily = if (classic) SkinFontFiles.lora else f.heading ?: FontFamily.Default
    private val head: FontFamily? = f.heading
    private val text: FontFamily? = f.body
    val page = TextStyle(fontFamily = serif, fontWeight = FontWeight.Bold, fontSize = 31.sp, lineHeight = 37.sp)
    val heading = TextStyle(fontFamily = serif, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 27.sp)
    val title = TextStyle(fontFamily = head, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp)
    val focusTitle = TextStyle(fontFamily = head, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 27.sp)
    val rowTitle = TextStyle(fontFamily = head, fontWeight = FontWeight.SemiBold, fontSize = 17.5.sp, lineHeight = 22.sp)
    val progress = TextStyle(fontFamily = text, fontSize = 15.5.sp, lineHeight = 20.sp)
    val dock = TextStyle(fontFamily = head, fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 24.sp)
    val section = TextStyle(fontFamily = head, fontWeight = FontWeight.Normal, fontSize = 18.sp, lineHeight = 24.sp)
    val body = TextStyle(fontFamily = text, fontSize = 16.sp, lineHeight = 23.sp)
    val action = TextStyle(fontFamily = head, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
    val secondary = TextStyle(fontFamily = text, fontSize = 14.sp, lineHeight = 20.sp)
    val meta = TextStyle(fontFamily = text, fontSize = 13.sp, lineHeight = 17.sp)
    val timer = TextStyle(fontFamily = text, fontWeight = FontWeight.Medium, fontSize = 26.sp, lineHeight = 32.sp, fontFeatureSettings = "tnum")
}

/**
 * F1 (D816): a skin's own S0-A type ramp (size / leading in sp; headings in the skin's family at 700, body Inter 400).
 * For the skins' own compositions (P1 on); the current look has none (null).
 */
object SkinType {
    class Ramp(heading: FontFamily, text: FontFamily, focusSize: Int) {
        val screen = TextStyle(fontFamily = heading, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp)
        val focus = TextStyle(fontFamily = heading, fontWeight = FontWeight.Bold, fontSize = focusSize.sp, lineHeight = 36.sp)
        val section = TextStyle(fontFamily = heading, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp)
        val button = TextStyle(fontFamily = heading, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp)
        val hp = TextStyle(fontFamily = heading, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp)
        val label = TextStyle(fontFamily = heading, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 20.sp)
        val tab = TextStyle(fontFamily = heading, fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 18.sp)
        val body = TextStyle(fontFamily = text, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 24.sp)
    }
    private val ramps = java.util.concurrent.ConcurrentHashMap<Skin, Ramp>()
    /** Focus is 29 sp in Arena, 31 in Archipelago, 30 in Orbit (S0-A). */
    fun of(skin: Skin): Ramp? {
        val size = when (skin) { Skin.ARENA -> 29; Skin.ARCHIPELAGO -> 31; Skin.ORBIT -> 30; Skin.CLASSIC -> return null }
        return ramps.getOrPut(skin) { SkinFontFiles.of(skin).let { f -> Ramp(f.heading!!, f.body!!, size) } }
    }
    val current: Ramp? get() = of(Skins.current)
}

/** B11: corner radii. Cards and sheets are soft; small things are a bit tighter. F1: from the skin (S0-A "Finish"). */
object Radius {
    private val s: SkinShape get() = Skins.current.shape
    /** A card or panel. */
    val card get() = s.panel.dp
    /** A row or button inside a card. */
    val inner get() = s.row.dp
    val chip get() = s.chip.dp
    val pill = 50
    /** F1: a button, a bottom sheet, a dialog. */
    val button get() = s.button.dp
    val sheet get() = s.sheet.dp
    val dialog get() = s.dialog.dp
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

/**
 * P1 (D820): in a new skin, filled and selected controls take the skin's own primary instead of a moment's colour or the
 * accent choice (no mixing of skin identities, D810). The current look keeps [c] exactly. Read when drawn.
 */
fun skinTint(c: Color): Color = if (Skins.current == Skin.CLASSIC) c else C.Violet

/** F1: the Material colors of the skin on screen ([skin] is only the cache key; the values come from [C]). */
private fun scheme(accent: Color, @Suppress("UNUSED_PARAMETER") skin: Skin) = darkColorScheme(
    primary = accent,
    onPrimary = C.OnPrimary,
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
).let { if (skin == Skin.CLASSIC) it else it.copy(error = C.Error, onError = C.OnPrimary, surfaceContainerLowest = C.Bg) }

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

/** F1: the B11 ramp in a new skin's families (headings and titles in its heading family, the rest in Inter). */
private val skinTypes = java.util.concurrent.ConcurrentHashMap<Skin, Typography>()
private fun typeOf(skin: Skin): Typography = if (skin == Skin.CLASSIC) Type else skinTypes.getOrPut(skin) {
    val f = SkinFontFiles.of(skin)
    fun TextStyle.h() = copy(fontFamily = f.heading)
    fun TextStyle.b() = copy(fontFamily = f.body)
    Type.copy(
        displayLarge = Type.displayLarge.h(), displayMedium = Type.displayMedium.h(), displaySmall = Type.displaySmall.h(),
        headlineLarge = Type.headlineLarge.h(), headlineMedium = Type.headlineMedium.h(), headlineSmall = Type.headlineSmall.h(),
        titleLarge = Type.titleLarge.h(), titleMedium = Type.titleMedium.h(), titleSmall = Type.titleSmall.h(),
        bodyLarge = Type.bodyLarge.b(), bodyMedium = Type.bodyMedium.b(), bodySmall = Type.bodySmall.b(),
        labelLarge = Type.labelLarge.h(), labelMedium = Type.labelMedium.b(), labelSmall = Type.labelSmall.h(),
    )
}

/** F1: a new skin's Material corners (S0-A "Finish"); the current look keeps Material's own. */
private fun shapesOf(skin: Skin): androidx.compose.material3.Shapes = if (skin == Skin.CLASSIC) androidx.compose.material3.Shapes() else {
    val s = skin.shape
    androidx.compose.material3.Shapes(
        small = androidx.compose.foundation.shape.RoundedCornerShape(s.button.dp),
        medium = androidx.compose.foundation.shape.RoundedCornerShape(s.row.dp),
        large = androidx.compose.foundation.shape.RoundedCornerShape(s.panel.dp),
        extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(s.sheet.dp),
    )
}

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
    // F1 (D816): the skin on screen (a snapshot read, so a switch redraws everything in place: nothing is rebuilt).
    val skin = Skins.current
    val primary = C.Violet
    val scheme = androidx.compose.runtime.remember(primary, skin) { scheme(primary, skin) }
    val d = androidx.compose.ui.platform.LocalDensity.current
    val scale = if (ui != null) prefs.text.scale else 1f
    androidx.compose.runtime.CompositionLocalProvider(
        LocalUi provides prefs,
        androidx.compose.ui.platform.LocalDensity provides if (scale == 1f) d else androidx.compose.ui.unit.Density(d.density, d.fontScale * scale),
    ) {
        MaterialTheme(colorScheme = scheme, typography = typeOf(skin), shapes = shapesOf(skin), content = content)
    }
}

/** The name of the accent choice with this color (Twilight violet when none matches). */
private fun AccentOf(c: Color): String =
    com.hobbies.tracker.data.AccentChoice.entries.firstOrNull { Color(it.argb) == c }?.name ?: com.hobbies.tracker.data.AccentChoice.VIOLET.name
