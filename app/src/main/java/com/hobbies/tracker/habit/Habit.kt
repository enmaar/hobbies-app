package com.hobbies.tracker.habit

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * P4-15 (D161): the shared habit engine. Plain Kotlin with no Android and no storage, so every rule is unit-tested. A habit
 * is a set of SLOTS per date (P4-16 adds weekly ones); a slot can be marked once and unmarked; every mark is one stable
 * private event. Storage lives in [BoxHabitStore] (the P4-12b private box); nothing here is ever sent anywhere.
 *
 * Generic on purpose: which habits and slots a person tracks are their own settings, kept only in the private box.
 */
object HabitIds {
    const val KIND_MARK = "habit.mark"
    const val KIND_SETTINGS = "habit.settings"

    /** One slot on one date. Fixed by its three parts, so it can never pay twice (any device, restore or retry). */
    fun eventId(habit: String, date: LocalDate, slot: String) = "habit:$habit:$date:$slot"
    fun settingsKey(habit: String) = "habit:$habit:settings"
    fun milestoneId(habit: String, id: String) = "habit:$habit:milestone:$id"
    /** A private level card of the combined Hero-screen level, recorded under the habit that reached it (design §3.4). */
    fun levelId(habit: String, level: Int) = "habit:$habit:level:$level"

    /**
     * The box record id for [key] (an event id or a settings key): `prv_` + the first 32 hex of its SHA-256. Derived, so two
     * quick taps, a retry or a restore can never make a second record for the same event.
     */
    fun recordId(key: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return "prv_" + d.joinToString("") { "%02x".format(it) }.take(32)
    }

    private const val H = "[a-z][a-z0-9_-]{0,31}"
    private const val D = "\\d{4}-\\d{2}-\\d{2}"
    private val EVENT = Regex("^habit:([a-z][a-z0-9_-]{0,31}):(\\d{4}-\\d{2}-\\d{2}):([a-z][a-z0-9_-]{0,31})$")

    /**
     * ChatGPT F06 (P4-16): the WHOLE private id grammar as one checked contract. Every claim event id and record key the
     * habit features make matches exactly ONE of these shapes (`HabitIdGrammarTest`), so no id of one kind can ever be read
     * as another. `<h>` = habit id, `<d>` = ISO date (a game day or, for weeks, its Monday), `<s>` = slot key.
     */
    val GRAMMAR: List<Pair<String, Regex>> = listOf(
        "mark (prayer salat, gym visit): habit:<h>:<d>:<s>" to EVENT,
        "settings: habit:<h>:settings" to Regex("^habit:$H:settings$"),
        "milestone: habit:<h>:milestone:<id> (fitness: v1:<id>)" to Regex("^habit:$H:milestone:[a-z0-9:_-]{1,40}$"),
        "private level card: habit:<h>:level:<n>" to Regex("^habit:$H:level:[1-9][0-9]{0,4}$"),
        "gym training bonus: habit:fitness:<d>:visit:train" to Regex("^habit:fitness:$D:visit:train$"),
        "gym week claim: habit:fitness:week:<monday>:(bonus3|met)" to Regex("^habit:fitness:week:$D:(bonus3|met)$"),
        "strength stage: habit:fitness:muscle:v<k>:<n>" to Regex("^habit:fitness:muscle:v[0-9]+:[1-9]$"),
        "first switch-on: habit:fitness:firston" to Regex("^habit:fitness:firston$"),
        "gym rest week (record key): habit:fitness:rest:<monday>" to Regex("^habit:fitness:rest:$D$"),
        "gym stay (record key): habit:fitness:presence:<spot id>" to Regex("^habit:fitness:presence:spot_[0-9a-z]{1,32}$"),
    )

    /**
     * P4 safety closeout (ChatGPT F06): the grammar enforced at write time. A claim id the habit features write must match
     * exactly one shape of [GRAMMAR]; the habit and gym stores pass this to every box change, so a malformed or ambiguous id
     * is refused (BOX-E43) instead of being saved.
     */
    fun isValid(id: String): Boolean = id.length <= 200 && GRAMMAR.count { it.second.matches(id) } == 1

    /** The parts of an event id, or null when it isn't one. */
    fun parse(eventId: String): Triple<String, LocalDate, String>? = EVENT.matchEntire(eventId)?.let { m ->
        runCatching { Triple(m.groupValues[1], LocalDate.parse(m.groupValues[2]), m.groupValues[3]) }.getOrNull()
    }
}

/** What a mark record holds (its body in the box). */
@Serializable
data class MarkBody(
    val habit: String, val date: String, val slot: String, val at: Long, val zone: String,
    /** P4-16: how a gym visit was recorded (`auto`, `checked`, `tap`); absent (never written) for prayer marks. */
    val method: String? = null,
)

/** When a slot can be marked on its date (UTC ms). */
data class Window(val open: Long, val close: Long)

/** A habit's slots for one date: tracked slot key -> its window, in the order they come in the day. */
data class DayPlan(val date: LocalDate, val windows: Map<String, Window>) {
    val lastClose: Long? get() = windows.values.maxOfOrNull { it.close }
}

/** A mark as the screens see it. [live] = false: it was unmarked (the record stays as a tombstone, its claim stays). */
data class Mark(val eventId: String, val habit: String, val date: LocalDate, val slot: String, val at: Long, val live: Boolean)

object HabitRules {
    /** "Forgot to tap?": today and this many dates before it stay editable. */
    const val EDIT_DAYS = 2L

    enum class Check { OK, NOT_OPEN, TOO_OLD, FUTURE_DATE, NOT_TRACKED }

    /** Can [slot] of [plan] be marked at [now] when the habit's current date is [today]? (Unmarking follows the same dates.) */
    fun check(today: LocalDate, plan: DayPlan?, slot: String, now: Long): Check {
        val date = plan?.date ?: return Check.NOT_TRACKED
        if (date.isAfter(today)) return Check.FUTURE_DATE
        if (ChronoUnit.DAYS.between(date, today) > EDIT_DAYS) return Check.TOO_OLD
        val w = plan.windows[slot] ?: return Check.NOT_TRACKED
        if (now < w.open) return Check.NOT_OPEN
        return Check.OK
    }

    fun canUnmark(today: LocalDate, date: LocalDate): Boolean = !date.isAfter(today) && ChronoUnit.DAYS.between(date, today) <= EDIT_DAYS
}

/** Private counts and milestones. Only positive counts: nothing about days or slots that were not marked. */
object HabitStats {
    data class Stats(
        val week: Int, val month: Int, val all: Int,
        /** Dates where every slot tracked ON THAT DATE was marked. */
        val completeDays: Int, val completeDaysThisMonth: Int,
        val markedDates: Set<LocalDate>,
    )

    /**
     * [live]: the habit's live marks. [trackedOn]: the slots tracked on a date (from the settings history, so a later
     * change never rewrites a past day). Week = the 7 dates ending [today]; month = [today]'s calendar month.
     */
    fun of(live: List<Mark>, trackedOn: (LocalDate) -> Set<String>, today: LocalDate): Stats {
        val byDate = live.groupBy { it.date }.mapValues { (_, l) -> l.map { it.slot }.toSet() }
        val complete = byDate.filter { (d, slots) -> trackedOn(d).let { t -> t.isNotEmpty() && slots.containsAll(t) } }.keys
        val weekStart = today.minusDays(6)
        return Stats(
            week = live.count { !it.date.isBefore(weekStart) && !it.date.isAfter(today) },
            month = live.count { it.date.year == today.year && it.date.month == today.month },
            all = live.size,
            completeDays = complete.size,
            completeDaysThisMonth = complete.count { it.year == today.year && it.month == today.month },
            markedDates = byDate.keys,
        )
    }

    enum class Kind { SLOTS, DAYS }
    data class Milestone(val id: String, val kind: Kind, val threshold: Int, val label: String, val cosmetic: String? = null)

    val milestones = listOf(
        Milestone("slots-10", Kind.SLOTS, 10, "10 marked"),
        Milestone("slots-50", Kind.SLOTS, 50, "50 marked", cosmetic = "lantern"),
        Milestone("slots-100", Kind.SLOTS, 100, "100 marked"),
        Milestone("slots-250", Kind.SLOTS, 250, "250 marked", cosmetic = "fireflies"),
        Milestone("slots-500", Kind.SLOTS, 500, "500 marked"),
        Milestone("slots-1000", Kind.SLOTS, 1000, "1,000 marked", cosmetic = "dawnlight"),
        Milestone("slots-2500", Kind.SLOTS, 2500, "2,500 marked"),
        Milestone("days-7", Kind.DAYS, 7, "7 full days"),
        Milestone("days-30", Kind.DAYS, 30, "30 full days", cosmetic = "lightray"),
        Milestone("days-100", Kind.DAYS, 100, "100 full days"),
        Milestone("days-365", Kind.DAYS, 365, "365 full days"),
    )

    /** Milestones the counts reach now (unlocking is recorded once and never taken back: see [BoxHabitStore]). */
    fun reached(s: Stats): List<Milestone> = milestones.filter { m -> (if (m.kind == Kind.SLOTS) s.all else s.completeDays) >= m.threshold }

    /** Phone-only hero scene effects and the milestone that unlocks each (looks approved at the owner phone test). */
    val cosmetics = listOf("lantern" to "Warm lantern glow", "fireflies" to "Slow fireflies", "lightray" to "Soft light ray", "dawnlight" to "Dawn light")
}

/**
 * P4-15 (D161, option R "shown together, saved apart"): what the Hero SCREEN shows. The saved and synced hero stays
 * hobby-only; only this display adds the private XP. Everything level-based that is saved or spent (gold, skill points,
 * armor, titles) keeps following the hero's own level.
 */
object HeroDisplay {
    data class Bar(val level: Int, val xp: Int, val thisLevel: Int, val forNext: Int, val privateXp: Int)

    /** [xpFor] = total XP needed for a level (the hero's own curve, `Rpg.xpFor`). */
    fun combined(heroXp: Int, privateXp: Int, xpFor: (Int) -> Int): Bar {
        val xp = heroXp + maxOf(0, privateXp)
        var l = 1
        while (xpFor(l + 1) <= xp) l++
        return Bar(l, xp, xp - xpFor(l), xpFor(l + 1) - xpFor(l), maxOf(0, privateXp))
    }

    /** Levels the combined bar reaches that the hero's own level hasn't (each becomes one private level card, once). */
    fun privateLevels(heroLevel: Int, combinedLevel: Int): IntRange = (heroLevel + 1)..combinedLevel
}
