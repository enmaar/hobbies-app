package com.hobbies.tracker.ui.theme

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.hobbies.tracker.R

/**
 * Phase 8 F1 (D810-D812, D816): the app's skins. One behaviour engine, one set of screens; a skin only changes colors,
 * type families and corners (the skins' own Home, boss and Hero compositions come with P1 and later batches).
 *
 *  - [CLASSIC]: the look the app has today (B1b Sanctuary colors, Lora headings, system sans, B11 corners), exact.
 *  - [ARENA] (the default of the three new skins, D810), [ARCHIPELAGO], [ORBIT]: the S0-A colour, type and finish sets.
 *
 * Until the owner's P1 gate the real app stays on [CLASSIC] and cannot change; only Hobbies Test can switch (Settings ›
 * Appearance › Skin, and a test hook), see [Skins.canSwitch].
 */
enum class Skin(val label: String, val palette: Palette, val shape: SkinShape) {
    CLASSIC(
        "Current look",
        Palette(
            bg = Color(0xFF100E19), surface = Color(0xFF151120), surface2 = Color(0xFF241C32), sheet = Color(0xFF2D233D),
            line = Color(0xFF41334F), outline = Color(0xFF9A8CAD), text = Color(0xFFFFF6E9), muted = Color(0xFFD0C6DC), faint = Color(0xFFB3A8C2),
            apricot = Color(0xFFFFD39A), amber = Color(0xFFFFB454), rose = Color(0xFFFF7AB6),
            primary = null, onPrimary = Color(0xFF100E19), selection = null, pressed = null,
            // The values the screens drew before F1: boss HP #FF5A7A, the bar track (white 12 %), the "OK" green,
            // the amber warning, the delete red, the disabled button plane.
            hp = Color(0xFFFF5A7A), track = Color(0x1FFFFFFF), success = Color(0xFF9BE38B), warning = Color(0xFFFFB454),
            error = Color(0xFFFF6B6B), disabled = Color(0xFF241C32),
        ),
        SkinShape(panel = 20, button = 14, row = 14, sheet = 28, dialog = 28, chip = 12),
    ),
    ARENA(
        "Arena",
        Palette(
            bg = Color(0xFF071629), surface = Color(0xFF0D2036), surface2 = Color(0xFF182F49), sheet = Color(0xFF102640),
            line = Color(0xFF30455F), outline = Color(0xFF86A7C9), text = Color(0xFFF7FBFF), muted = Color(0xFFC4D7EA), faint = Color(0xFFACBFD5),
            apricot = Color(0xFFFFD280), amber = Color(0xFFFFD280), rose = Color(0xFFFF9A99),
            primary = Color(0xFFA3DBFF), onPrimary = Color(0xFF061323), selection = Color(0xFFFF777E), pressed = Color(0xFF79BDE9),
            hp = Color(0xFFFF4959), track = Color(0xFF101B2B), success = Color(0xFF79E5BC), warning = Color(0xFFFFD280),
            error = Color(0xFFFF9A99), disabled = Color(0xFF25394C),
        ),
        SkinShape(panel = 18, button = 9, row = 9, sheet = 22, dialog = 22, chip = 24),
    ),
    ARCHIPELAGO(
        "Archipelago",
        Palette(
            bg = Color(0xFF002228), surface = Color(0xFF043036), surface2 = Color(0xFF0B4143), sheet = Color(0xFF063235),
            line = Color(0xFF356061), outline = Color(0xFF91BEB2), text = Color(0xFFFFFFF2), muted = Color(0xFFCBE6DD), faint = Color(0xFFAED1C9),
            apricot = Color(0xFFFFDB8A), amber = Color(0xFFFFDB8A), rose = Color(0xFFFFA9A2),
            primary = Color(0xFFFFCA55), onPrimary = Color(0xFF221909), selection = Color(0xFFFFE18B), pressed = Color(0xFFE9AE42),
            hp = Color(0xFFFFAF32), track = Color(0xFF102B2D), success = Color(0xFF79F2CA), warning = Color(0xFFFFDB8A),
            error = Color(0xFFFFA9A2), disabled = Color(0xFF174345),
        ),
        SkinShape(panel = 28, button = 14, row = 14, sheet = 22, dialog = 22, chip = 24),
    ),
    ORBIT(
        "Orbit",
        Palette(
            bg = Color(0xFF090C10), surface = Color(0xFF11161C), surface2 = Color(0xFF222830), sheet = Color(0xFF171D25),
            line = Color(0xFF373E47), outline = Color(0xFF97A1AD), text = Color(0xFFF8F9FB), muted = Color(0xFFD3D8E0), faint = Color(0xFFB4BDCA),
            apricot = Color(0xFFFFD375), amber = Color(0xFFFFD375), rose = Color(0xFFFFA49B),
            primary = Color(0xFFFF902C), onPrimary = Color(0xFF170F06), selection = Color(0xFFFF993E), pressed = Color(0xFFED8224),
            hp = Color(0xFFFF7311), track = Color(0xFF212328), success = Color(0xFF71DFAC), warning = Color(0xFFFFD375),
            error = Color(0xFFFFA49B), disabled = Color(0xFF30363F),
        ),
        SkinShape(panel = 20, button = 10, row = 10, sheet = 22, dialog = 22, chip = 24),
    );

    /** The three new skins, Arena first (the default of the three, D810). */
    companion object { val NEW = listOf(ARENA, ARCHIPELAGO, ORBIT) }
}

/** F1: the bundled type families (SIL OFL 1.1, licences in assets/licenses/; variable fonts, unchanged, no runtime download). */
@OptIn(ExperimentalTextApi::class)
object SkinFontFiles {
    private fun family(res: Int) = FontFamily(
        listOf(400, 500, 600, 700, 800).map { w ->
            Font(res, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
        }
    )
    val lora by lazy {
        FontFamily(
            Font(R.font.lora, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
            Font(R.font.lora, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
        )
    }
    val montserrat by lazy { family(R.font.montserrat) }
    val manrope by lazy { family(R.font.manrope) }
    val inter by lazy { family(R.font.inter) }

    /** The skin's heading and body families (S0-A "Type"): Arena Montserrat, Archipelago Manrope, Orbit Inter; body Inter. */
    fun of(skin: Skin): SkinFonts = when (skin) {
        Skin.CLASSIC -> SkinFonts(heading = null, body = null)
        Skin.ARENA -> SkinFonts(montserrat, inter)
        Skin.ARCHIPELAGO -> SkinFonts(manrope, inter)
        Skin.ORBIT -> SkinFonts(inter, inter)
    }
}

/**
 * F1 (D812): which skin this phone shows. Kept on this phone only, in its own small file (shared_prefs/skin_local.xml):
 * not in the appearance settings ([com.hobbies.tracker.data.UiPrefs]), not synced, not in the Hobbies backup or any save
 * format, and not in Android's own backup or device transfer (the backup rules never include shared_prefs; a unit test
 * checks). Losing it only brings back the default. Switching skins changes only this file and the screen's look: no
 * screen is rebuilt from scratch, so timers, Undo, navigation and scroll positions stay, and nothing else is written.
 */
object Skins {
    const val FILE = "skin_local"
    private const val KEY = "skin"
    private val state = mutableStateOf(Skin.CLASSIC)

    /** The skin on screen now (a snapshot state: reading it in a composable redraws on a switch). */
    val current: Skin get() = state.value

    /** Only Hobbies Test may switch until the owner's P1 gate: the real app keeps the current look (F1 brief item 5). */
    val canSwitch: Boolean get() = com.hobbies.tracker.BuildConfig.IS_TEST

    /** The skin to show for a stored name: the current look in the real app, else the stored skin (unknown: current look). */
    fun resolve(stored: String?, canSwitch: Boolean): Skin =
        if (!canSwitch) Skin.CLASSIC else Skin.entries.firstOrNull { it.name == stored } ?: Skin.CLASSIC

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Reads this phone's skin once (app start). Never throws. */
    fun load(c: Context) {
        // Review A F7: the real app never reads the file (it can only show the current look).
        if (!canSwitch) { show(Skin.CLASSIC); return }
        show(resolve(runCatching { prefs(c).getString(KEY, null) }.getOrNull(), canSwitch))
    }

    /** Switches the skin (Hobbies Test only; refused, false, in the real app). Writes only [FILE]. */
    fun set(c: Context, skin: Skin): Boolean {
        if (!canSwitch) return false
        // Review B F1: commit, not apply: a one-key file, and the choice must survive the app being stopped right after.
        runCatching { prefs(c).edit().putString(KEY, skin.name).commit() }
        show(skin)
        return true
    }

    /** Puts [skin] on screen (memory only; unit tests use it directly). */
    internal fun show(skin: Skin) { if (state.value != skin) state.value = skin }
}
