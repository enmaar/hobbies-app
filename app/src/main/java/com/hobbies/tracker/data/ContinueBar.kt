@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.hobbies.tracker.data

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * B14: the Continue bar's own choices. Kept on this phone only (like the size of a window): they are not part of
 * "your save", so they are not in backups and not synced. Losing them only brings back the default bar.
 */
@Serializable
data class BarPrefs(
    /** Show the bar on Home. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val onHome: Boolean = true,
    /** Show the bar on Hero. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val onHero: Boolean = true,
    /** The one-line bar instead of the normal one. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val small: Boolean = false,
    /** The day (ISO date) "Hide for today" was tapped, or empty. A running timer still shows. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val hiddenOn: String = "",
) {
    fun hiddenToday(today: String): Boolean = hiddenOn.isNotEmpty() && hiddenOn == today

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
        fun decode(text: String?): BarPrefs =
            if (text.isNullOrBlank()) BarPrefs() else runCatching { json.decodeFromString(serializer(), text) }.getOrNull() ?: BarPrefs()
        fun encode(p: BarPrefs): String = json.encodeToString(serializer(), p)
    }
}

/** The screens that can show the Continue bar. */
enum class BarScreen { HOME, HERO }

/** How the Continue bar shows: not at all, one line, or the normal bar (cover, title, next step, +1). */
enum class BarMode { HIDDEN, SMALL, FULL }

/**
 * B14: when and how the Continue bar shows. Pure, so every rule is unit-tested.
 * The bar always has its own space above the tabs (it never covers a card, Hero stats or the tabs); these rules only
 * decide whether that space is used at all.
 */
object ContinueBar {
    /**
     * @param timerRunning a session timer runs: the bar always shows it (stop is one tap away), on Home and Hero, even
     *   when the bar is hidden for today or switched off for the screen.
     * @param hasPick the bar has something to suggest (a current title in a visible moment).
     * @param redundant Home only: the card at the top of Home already is this same moment, so the bar would repeat it.
     * @param keyboardOpen the keyboard is up: the bar gives its room to the keyboard.
     * @param cramped very large text or a landscape phone: the one-line bar, so content keeps its room.
     */
    fun mode(
        screen: BarScreen,
        prefs: BarPrefs,
        today: String,
        timerRunning: Boolean,
        hasPick: Boolean,
        redundant: Boolean,
        keyboardOpen: Boolean,
        cramped: Boolean,
    ): BarMode {
        if (keyboardOpen) return BarMode.HIDDEN
        val size = if (prefs.small || cramped) BarMode.SMALL else BarMode.FULL
        if (timerRunning) return size
        if (!hasPick) return BarMode.HIDDEN
        val shownHere = when (screen) { BarScreen.HOME -> prefs.onHome; BarScreen.HERO -> prefs.onHero }
        if (!shownHere || prefs.hiddenToday(today)) return BarMode.HIDDEN
        if (screen == BarScreen.HOME && redundant) return BarMode.HIDDEN
        return size
    }

    /**
     * B1b (Sanctuary Home): the resting action dock, [Timer] [+1 <unit>] [More], bound to Home's focus title. Only on
     * Home, with no session running (the running dock wins), a focus title present, and only where the normal bar would
     * show anyway: never when the bar is switched off for Home, hidden for today, one line, cramped (big text,
     * landscape) or under the keyboard. In every other case Home's focus panel keeps its own +1 and timer.
     * [bedtimeDone]: the focus title is Bedtime and tonight's episodes are done: the calm moon bar stays (no big +1).
     */
    fun restDock(screen: BarScreen, prefs: BarPrefs, today: String, timerRunning: Boolean, hasFocus: Boolean, keyboardOpen: Boolean, cramped: Boolean, bedtimeDone: Boolean = false): Boolean =
        screen == BarScreen.HOME && !timerRunning && hasFocus && !bedtimeDone &&
            mode(screen, prefs, today, timerRunning = false, hasPick = true, redundant = false, keyboardOpen = keyboardOpen, cramped = cramped) == BarMode.FULL

    /** Text size (Android's and the app's together) from which the bar is always one line. */
    const val CRAMPED_FONT_SCALE = 1.3f

    /** Very large text or a landscape phone. */
    fun cramped(fontScale: Float, landscape: Boolean): Boolean = landscape || fontScale >= CRAMPED_FONT_SCALE

    /**
     * Home: the moment card at the top of the list, if it is mostly on screen. [cards] are (moment, top offset, height)
     * of the visible moment cards, top first, in pixels relative to the top of the list's viewport.
     */
    fun topCard(cards: List<Triple<Moment, Int, Int>>, viewportTop: Int, viewportBottom: Int): Moment? {
        val c = cards.firstOrNull() ?: return null
        val (m, top, height) = c
        if (height <= 0) return null
        val visible = (minOf(top + height, viewportBottom) - maxOf(top, viewportTop)).coerceAtLeast(0)
        return if (visible * 2 >= height) m else null
    }

    /** The summary shown in Settings › Home & moments. */
    fun summary(p: BarPrefs, today: String): String {
        val where = when {
            p.onHome && p.onHero -> "Home and Hero"
            p.onHome -> "Home only"
            p.onHero -> "Hero only"
            else -> "Off (a running timer still shows)"
        }
        return where + (if (p.small) " · one line" else "") + (if (p.hiddenToday(today)) " · hidden for today" else "")
    }
}
