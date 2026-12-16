package com.hobbies.tracker.widget

/**
 * P7-07 (design `reports/P7-07-08_design.md`, D282/D283, D462): the four widget looks. Plain Kotlin, so unit tests can check it.
 * Colours reuse the app's cozy palette (`ui/theme/Theme.kt`, the widget colours in `WidgetUi.kt`). Cozy dark is every
 * widget's default and draws exactly what the widgets drew before P7-07; the others are opt-in per widget (D283 option A).
 *
 * [bitmaps]: which pictures a look draws (each one adds to the widget's update payload, which Android caps near 1 MB).
 */
enum class WidgetStyle(
    val key: String,
    val label: String,
    val bg: Long,
    /** Panel behind the text (ARGB; translucent for Glass, see-through dark for Cover). */
    val panel: Long,
    val text: Long,
    val muted: Long,
    val bitmaps: Set<Pic>,
) {
    /** Today's look: the time-of-day gradient, a dark veil, cover on the side. */
    COZY("cozy", "Cozy dark", 0xFF130F1A, 0xB0120E18, 0xFFF3EEF8, 0xFFA79DB5, setOf(Pic.GRADIENT, Pic.COVER)),
    /** Blurred cover behind a frosted light panel. */
    GLASS("glass", "Glass", 0xFF130F1A, 0x2EFFFFFF, 0xFFFFFFFF, 0xFFE4DCEE, setOf(Pic.BLUR, Pic.COVER)),
    /** Text and one thin bar on a flat dark card: no pictures at all. */
    MINIMAL("minimal", "Minimal", 0xFF0D0A12, 0x00000000, 0xFFF3EEF8, 0xFF8F86A3, emptySet()),
    /** The cover fills the widget, text on a dark fade at the bottom. */
    COVER("cover", "Cover", 0xFF130F1A, 0x00000000, 0xFFFFFFFF, 0xFFE4DCEE, setOf(Pic.COVER, Pic.SCRIM));

    enum class Pic { GRADIENT, BLUR, COVER, SCRIM }

    companion object {
        /** D283 option A (recommended): Cozy dark stays the default; the others are opt-in per widget. */
        val DEFAULT = COZY

        /** Unknown or missing keys (a newer app's look, an empty state) fall back to the default, never a crash. */
        fun of(key: String?): WidgetStyle = entries.firstOrNull { it.key == key } ?: DEFAULT

        /** The next look, round and round (Hobbies Test hook). */
        fun next(s: WidgetStyle): WidgetStyle = entries[(s.ordinal + 1) % entries.size]

        /**
         * The look a widget really draws (design §3 flat fallback): a look the widget doesn't offer (a newer app's look, a
         * restored state) draws the default, and an opt-in look whose pictures ([pictureBytes]) are over the payload cap
         * draws the flat Minimal card. Cozy dark is never changed: it draws exactly what the widgets drew before P7-07, so
         * an opt-in look that sends no more than Cozy would for the same widget ([cozyBytes]) never falls back either
         * (review F1/F2: Glass on "All moments" sends the same covers as Cozy).
         */
        fun effective(wanted: WidgetStyle, kind: WidgetKind, pictureBytes: Long, cap: Long = WidgetPayload.CAP_BYTES.toLong(), cozyBytes: Long = 0): WidgetStyle {
            val look = if (wanted in kind.looks) wanted else DEFAULT
            return if (look != DEFAULT && look != MINIMAL && pictureBytes !in 0..maxOf(cap, cozyBytes)) MINIMAL else look
        }
    }
}

/**
 * D462: the home-screen widgets that have looks, and which looks each one offers. "Now" is one big cover, so it has all
 * four; the small tile is already cover-filled (Cover would draw the same as Cozy), and the list and the streak bar have no
 * single cover to fill with. The hero, hero scene and blocker widgets have no looks (they are pictures or one switch).
 * [key] is stable: it names the widget in the hook output and the Settings list.
 */
enum class WidgetKind(val key: String, val label: String, val looks: List<WidgetStyle>) {
    NOW("now", "Now", WidgetStyle.entries.toList()),
    MOMENT("moment", "One moment", listOf(WidgetStyle.COZY, WidgetStyle.GLASS, WidgetStyle.MINIMAL)),
    ALL("all", "All moments", listOf(WidgetStyle.COZY, WidgetStyle.GLASS, WidgetStyle.MINIMAL)),
    STREAK("streak", "Streak", listOf(WidgetStyle.COZY, WidgetStyle.GLASS, WidgetStyle.MINIMAL));

    companion object {
        fun of(key: String?): WidgetKind? = entries.firstOrNull { it.key == key }
    }
}

/** A sentence per look for the pickers. */
val WidgetStyle.blurb: String get() = when (this) {
    WidgetStyle.COZY -> "The time-of-day glow with your cover (default)"
    WidgetStyle.GLASS -> "Your cover softly blurred behind a frosted panel"
    WidgetStyle.MINIMAL -> "Text and one thin bar on a plain dark card, no pictures"
    WidgetStyle.COVER -> "The cover fills the widget, text on a dark fade"
}

object WidgetPayload {
    /**
     * Pictures in one widget update stay under this many bytes (all responsive sizes together). Android refuses an update
     * over about 1 MB ("Can't show content", seen on the Hero widget in B03); this leaves room for the layout itself.
     */
    const val CAP_BYTES = 600_000

    /** Bytes of one ARGB_8888 picture. */
    fun bytes(w: Int, h: Int): Int = w * h * 4

    /**
     * True when the distinct pictures of one update ([totalBytes]; a picture used in several sizes is sent once) fit under
     * [CAP_BYTES]. When they don't, the widget falls back to the flat Minimal background (flat fallback, design §3).
     */
    fun fits(totalBytes: Long): Boolean = totalBytes in 0..CAP_BYTES.toLong()
}
