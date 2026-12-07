@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.hobbies.tracker.data

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** B12: how much room each moment card takes on Home. Every density keeps the +1 button and the other actions. */
enum class CardDensity(val label: String, val hint: String) {
    COMPACT("Compact", "More moments on one screen: a small cover, the title, progress and +1."),
    NORMAL("Normal", "Cover art and every button: the classic Hobbies card."),
    LARGE("Large", "Big artwork first, with progress and buttons below it."),
}

/** B12: extra text size on top of Android's own font size (they multiply). */
enum class TextSize(val scale: Float, val label: String) {
    SMALLER(0.9f, "Smaller"),
    DEFAULT(1f, "Default"),
    LARGER(1.15f, "Larger"),
    LARGEST(1.3f, "Largest"),
}

/** B12: how much the app moves. Android's "Remove animations", night and driving can only make it calmer. */
enum class MotionPref(val label: String, val hint: String) {
    FULL("Full", "Celebrations, pop-ups and gentle movement."),
    REDUCED("Reduced", "Only small, calm changes. No bursts or pop-up celebrations."),
    OFF("Off", "Nothing moves. Rewards are still saved and shown."),
}

/** B12: the shine on stickers. */
enum class HoloPref(val label: String, val hint: String) {
    OFF("Off", "Plain sticker pictures, no shine."),
    SOFT("Soft", "A light, still shine. No sparkles or tilting."),
    FULL("Full", "The full holo: shine, sparkles and tilt."),
}

/** B12: the app's main accent (buttons, the selected tab, What now?). The six moment colors never change. */
enum class AccentChoice(val argb: Long, val label: String) {
    VIOLET(0xFFA78BFA, "Twilight violet"),
    ROSE(0xFFFF7AB6, "Rose"),
    AMBER(0xFFFFB454, "Ember"),
    TEAL(0xFF5EEAD4, "Sea glass"),
    MOON(0xFF8EA2FF, "Moonlight"),
}

/** B13: how Home orders the moments. */
enum class HomeOrderMode(val label: String, val hint: String) {
    SMART("Smart", "The moment that fits right now comes first; the others follow your order."),
    PINNED("Your order", "Always exactly your order, whatever the time of day."),
}

/** B12: the tab the app opens on. */
enum class StartTab(val route: String, val label: String) {
    HOME("home", "Home"),
    HERO("hero", "Hero"),
    LIBRARY("library", "Library"),
    STATS("stats", "Stats"),
}

/**
 * B12: appearance preferences. Part of "your save": kept through restarts, in backups (in `extras.ui`, so the backup
 * format and every older backup's seal stay the same) and synced with the online profile (prefs field `ui`).
 *
 * Values are stored as names, never as positions, and every field is left out of the JSON while it has its default
 * value. So: a default look is written as `{}`, fields added later never change the seal of an older backup, and a
 * name this version doesn't know (written by a newer app) simply falls back to the default.
 */
@Serializable
data class UiPrefs(
    @EncodeDefault(EncodeDefault.Mode.NEVER) val density: String = "NORMAL",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val textSize: String = "DEFAULT",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val covers: Boolean = true,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val motion: String = "FULL",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val holo: String = "FULL",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val accent: String = "VIOLET",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val startTab: String = "HOME",
    // B13: Home order and visible moments.
    /** SMART: the moment that fits right now first, then your order. PINNED: exactly your order. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val homeOrder: String = "SMART",
    /** Your order of the six moments (names). Missing or unknown names are fixed by [normalized]. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val momentOrder: List<String> = DEFAULT_ORDER,
    /** Moments hidden from Home (names). Their titles stay in Library and search; at least one moment stays visible. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val hidden: List<String> = emptyList(),
    // B22 (D76): the adaptive What now? (mood/time chips, reasons). Off = the pre-B22 suggestion (moment habit + clock).
    @EncodeDefault(EncodeDefault.Mode.NEVER) val smartWhatNow: Boolean = true,
    // P4-03 (D100): Kobo reading switched on. Off by default (five moments on by default); its titles are then archived,
    // never deleted ([MomentSwitch]). Older versions don't know the field and keep it unchanged.
    @EncodeDefault(EncodeDefault.Mode.NEVER) val kobo: Boolean = false,
) {
    val cardDensity: CardDensity get() = enumOr(density, CardDensity.NORMAL)
    val text: TextSize get() = enumOr(textSize, TextSize.DEFAULT)
    val motionPref: MotionPref get() = enumOr(motion, MotionPref.FULL)
    val holoPref: HoloPref get() = enumOr(holo, HoloPref.FULL)
    val accentChoice: AccentChoice get() = enumOr(accent, AccentChoice.VIOLET)
    val start: StartTab get() = enumOr(startTab, StartTab.HOME)
    val order: HomeOrderMode get() = enumOr(homeOrder, HomeOrderMode.SMART)
    /** B13: all six moments in your order (every moment exactly once). */
    val moments: List<Moment> get() = (momentOrder.mapNotNull { n -> Moment.entries.firstOrNull { it.name == n } } + Moment.entries).distinct()
    /** P4-03 (D100): the moments switched off (only Kobo can be). Never picked, suggested or shown on Home. */
    val offMoments: Set<Moment> get() = if (kobo) emptySet() else setOf(Moment.KOBO)
    /** B13: the hidden moments (never every moment that is switched on). */
    val hiddenMoments: Set<Moment> get() = hidden.mapNotNull { n -> Moment.entries.firstOrNull { it.name == n } }.toSet().let { if ((it + offMoments).size >= Moment.entries.size) emptySet() else it }
    /** P4-03 (D102): left out of Home, the Continue bar and What now: hidden or switched off. */
    val outMoments: Set<Moment> get() = hiddenMoments + offMoments

    /** Unknown names become the defaults, so two phones that agree on the look also agree on the JSON. */
    fun normalized() = UiPrefs(
        density = cardDensity.name, textSize = text.name, covers = covers, motion = motionPref.name,
        holo = holoPref.name, accent = accentChoice.name, startTab = start.name,
        homeOrder = order.name, momentOrder = moments.map { it.name },
        hidden = moments.filter { it in hiddenMoments }.map { it.name },
        smartWhatNow = smartWhatNow, kobo = kobo,
    )

    /** True when the appearance is exactly the B11 look (the default). */
    val isDefaultLook: Boolean get() = normalized().let { it.density == "NORMAL" && it.textSize == "DEFAULT" && it.covers && it.motion == "FULL" && it.holo == "FULL" && it.accent == "VIOLET" && it.startTab == "HOME" }

    /** The same preferences with the appearance part back at its defaults. */
    fun resetLook() = copy(density = "NORMAL", textSize = "DEFAULT", covers = true, motion = "FULL", holo = "FULL", accent = "VIOLET", startTab = "HOME")

    companion object {
        /** The six moments in their classic order (the default Home order). */
        val DEFAULT_ORDER: List<String> = Moment.entries.map { it.name }

        private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; explicitNulls = false }

        private inline fun <reified E : Enum<E>> enumOr(name: String, fallback: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: fallback

        /** The stored text (DataStore, backup, sync); anything unreadable gives the defaults instead of an error. */
        fun decode(text: String?): UiPrefs =
            if (text.isNullOrBlank()) UiPrefs() else runCatching { json.decodeFromString(serializer(), text) }.getOrNull()?.normalized() ?: UiPrefs()

        fun fromJson(e: JsonElement?): UiPrefs? =
            (e as? JsonObject)?.let { runCatching { json.decodeFromJsonElement(serializer(), it) }.getOrNull()?.normalized() }

        /** One fixed spelling (defaults left out). Equal preferences always give equal text. */
        fun encode(p: UiPrefs): String = json.encodeToString(serializer(), p.normalized())

        fun toJson(p: UiPrefs): JsonElement = json.encodeToJsonElement(serializer(), p.normalized())

        /**
         * B12/B13 closeout: how the choices travel in the online profile's settings row. Every choice is its own
         * top-level field ("ui.density", …, "ui.momentOrder", "ui.hidden.DECK"), always with its value (also the
         * default), because sync merges settings field by field: two devices changing different choices (or one
         * putting a choice back to its default) never overwrite each other. A nested "ui" object would be one field.
         */
        fun toSyncFields(p: UiPrefs): Map<String, JsonElement> {
            val n = p.normalized()
            val out = LinkedHashMap<String, JsonElement>()
            out[SYNC_PREFIX + "density"] = JsonPrimitive(n.density)
            out[SYNC_PREFIX + "textSize"] = JsonPrimitive(n.textSize)
            out[SYNC_PREFIX + "covers"] = JsonPrimitive(n.covers)
            out[SYNC_PREFIX + "motion"] = JsonPrimitive(n.motion)
            out[SYNC_PREFIX + "holo"] = JsonPrimitive(n.holo)
            out[SYNC_PREFIX + "accent"] = JsonPrimitive(n.accent)
            out[SYNC_PREFIX + "startTab"] = JsonPrimitive(n.startTab)
            out[SYNC_PREFIX + "homeOrder"] = JsonPrimitive(n.homeOrder)
            out[SYNC_PREFIX + "momentOrder"] = JsonArray(n.momentOrder.map { JsonPrimitive(it) })
            Moment.entries.forEach { m -> out[HIDDEN_PREFIX + m.name] = JsonPrimitive(m.name in n.hidden) }
            out[SYNC_PREFIX + "smartWhatNow"] = JsonPrimitive(n.smartWhatNow)
            out[MOMENT_ON_PREFIX + Moment.KOBO.name] = JsonPrimitive(n.kobo)
            return out
        }

        /**
         * The choices in an incoming settings row, on top of [cur]: only the fields that are there change, so a
         * profile from before B12 (no "ui." fields) leaves the phone's look alone. The nested "ui" object written
         * by test builds 146–152 is read only when there are no "ui." fields at all.
         */
        fun fromSyncFields(o: JsonObject, cur: UiPrefs, complete: Boolean = false): UiPrefs {
            val u = mergeSyncFields(o, cur)
            // P4-03 closeout F03: a COMPLETE settings row (the whole online profile replacing this phone's save) without
            // the Kobo field is a profile from before P4-03: Kobo off, the approved default (D100), the same as the web
            // and Claude read it. A PARTIAL update (an older client changing other fields) leaves the phone's choice alone;
            // the phone then sends its choice back, so every client ends with the same established state.
            return if (complete && o[MOMENT_ON_PREFIX + Moment.KOBO.name] == null) u.copy(kobo = false).normalized() else u
        }

        private fun mergeSyncFields(o: JsonObject, cur: UiPrefs): UiPrefs {
            // P4-03 final F03-R: the legacy nested "ui" object (test builds 146-152) never carried the Kobo switch, so it
            // can't reset an established choice: the phone's own setting stays unless that object names it itself.
            if (o.keys.none { it.startsWith(SYNC_PREFIX) }) return o["ui"]?.let { e ->
                fromJson(e)?.let { n -> if ((e as? JsonObject)?.containsKey("kobo") == true) n else n.copy(kobo = cur.kobo).normalized() }
            } ?: cur.normalized()
            fun str(k: String) = (o[SYNC_PREFIX + k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            var u = cur
            str("density")?.let { u = u.copy(density = it) }
            str("textSize")?.let { u = u.copy(textSize = it) }
            (o[SYNC_PREFIX + "covers"] as? JsonPrimitive)?.booleanOrNull?.let { u = u.copy(covers = it) }
            str("motion")?.let { u = u.copy(motion = it) }
            str("holo")?.let { u = u.copy(holo = it) }
            str("accent")?.let { u = u.copy(accent = it) }
            str("startTab")?.let { u = u.copy(startTab = it) }
            str("homeOrder")?.let { u = u.copy(homeOrder = it) }
            (o[SYNC_PREFIX + "smartWhatNow"] as? JsonPrimitive)?.booleanOrNull?.let { u = u.copy(smartWhatNow = it) }
            (o[MOMENT_ON_PREFIX + Moment.KOBO.name] as? JsonPrimitive)?.booleanOrNull?.let { u = u.copy(kobo = it) }
            (o[SYNC_PREFIX + "momentOrder"] as? JsonArray)?.let { a -> u = u.copy(momentOrder = a.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }) }
            val hidden = u.hiddenMoments.map { it.name }.toMutableSet()
            Moment.entries.forEach { m ->
                (o[HIDDEN_PREFIX + m.name] as? JsonPrimitive)?.booleanOrNull?.let { h -> if (h) hidden += m.name else hidden -= m.name }
            }
            u = u.copy(hidden = hidden.toList())
            return u.normalized()
        }

        const val SYNC_PREFIX = "ui."
        const val HIDDEN_PREFIX = "ui.hidden."
        /** P4-03 (D100): "ui.momentOn.KOBO" = true when Kobo reading is switched on. */
        const val MOMENT_ON_PREFIX = "ui.momentOn."
    }
}
