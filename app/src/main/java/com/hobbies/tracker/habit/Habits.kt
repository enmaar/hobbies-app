package com.hobbies.tracker.habit

import android.content.Context
import com.hobbies.tracker.prayer.PrayerHabit
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.BoxResult
import com.hobbies.tracker.privatebox.PrivateBox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId

/**
 * P4-15 (D161): the app's door to private habits. Screens read [view] (a StateFlow, so the Hero screen never waits on the
 * box lock); every change goes through [BoxHabitStore] in one box transaction and then refreshes [view]. Nothing here
 * logs, syncs, notifies or sends: errors become fixed codes in the box's own error file ([PrivateBox.guarded]).
 */
object Habits {
    private val _view = MutableStateFlow(HabitView.EMPTY)
    /** The box as the habit screens see it ([HabitView.EMPTY] while the box is off, locked or not read yet). */
    val view: StateFlow<HabitView> = _view.asStateFlow()

    private val _box = MutableStateFlow<BoxEngine.Status?>(null)
    /** The private box's status for the settings card (null = off). */
    val box: StateFlow<BoxEngine.Status?> = _box.asStateFlow()

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun store(c: Context) = BoxHabitStore(PrivateBox.engine(c))

    /** Reads the box again. Cheap "off" when there is no box (the real app before set-up creates nothing). */
    suspend fun refresh(c: Context) {
        if (!PrivateBox.isOn(c)) { _view.value = HabitView.EMPTY; _box.value = null; return }
        _box.value = PrivateBox.guarded(c, null) { PrivateBox.engine(c).status() }
        _view.value = PrivateBox.guarded(c, HabitView.EMPTY) { store(c).view() ?: HabitView.EMPTY }
    }

    /** On start (after the box's own recovery): pays a live mark that lost its claim, then reads the box. */
    suspend fun onStart(c: Context) {
        if (!PrivateBox.isOn(c)) return
        PrivateBox.guarded(c, null) { store(c).repair { if (it == PrayerHabit.ID) PrayerHabit.XP else null } }
        refresh(c)
    }

    fun prayer(v: HabitView = view.value): PrayerHabit.Settings =
        v.settings[PrayerHabit.ID]?.let { runCatching { json.decodeFromString(PrayerHabit.Settings.serializer(), it) }.getOrNull() }
            ?: PrayerHabit.Settings()

    /** True when a habit is switched on (the Hero tab shows its "Habits" tile). */
    fun anyOn(v: HabitView = view.value) = prayer(v).on

    private suspend fun run(c: Context, block: suspend (BoxHabitStore) -> BoxResult): BoxResult {
        // P4-12b dormancy: with no box nothing is opened or created here (switching on goes through the recovery code).
        if (!PrivateBox.isOn(c)) return BoxResult.fail("BOX-OFF")
        val r = PrivateBox.guarded(c, BoxResult.fail("BOX-E99")) { block(store(c)) }
        refresh(c)
        return r
    }

    /**
     * Closeout F01: every action takes the box generation the screen showed when the owner decided it ([gen], read before
     * any work is launched); a restore or delete since then refuses it (BOX-E46). A negative [gen] skips the check (only
     * right after the box was switched on by this same action, and in the Hobbies Test hooks).
     */
    suspend fun savePrayer(c: Context, s: PrayerHabit.Settings, gen: Long): BoxResult =
        run(c) { it.saveSettings(PrayerHabit.ID, json.encodeToString(PrayerHabit.Settings.serializer(), s), gen.takeIf { g -> g >= 0 }) }

    /**
     * Marks a prayer, then records any milestone it reaches (once, never taken back). The day rules (HabitRules: open window,
     * today and two dates before it, a tracked slot) are enforced here, not only by the screen; only the Hobbies Test hooks
     * pass [enforce] = false.
     */
    suspend fun markPrayer(c: Context, date: LocalDate, slot: String, zone: ZoneId, today: LocalDate, enforce: Boolean = true,
                           now: Long = System.currentTimeMillis(), gen: Long): BoxResult {
        if (enforce) refuse(date, slot, zone, now, marking = true)?.let { return it }
        // [gen]: the box generation the screen showed when the tap was decided (review A-F9): a restore since then drops it.
        val r = run(c) { it.mark(PrayerHabit.ID, date, slot, zone.id, PrayerHabit.XP, gen.takeIf { g -> g >= 0 }) }
        if (r.ok) recordMilestones(c, today)
        return r
    }

    suspend fun unmarkPrayer(c: Context, date: LocalDate, slot: String, enforce: Boolean = true, zone: ZoneId = ZoneId.systemDefault(),
                             now: Long = System.currentTimeMillis(), gen: Long): BoxResult {
        if (enforce) refuse(date, slot, zone, now, marking = false)?.let { return it }
        return run(c) { it.unmark(PrayerHabit.ID, date, slot, gen.takeIf { g -> g >= 0 }) }
    }

    /** Why a mark or unmark of [slot] on [date] is not allowed now, or null when it is. */
    internal fun refuse(date: LocalDate, slot: String, zone: ZoneId, now: Long, marking: Boolean, v: HabitView = view.value): BoxResult? {
        val s = prayer(v)
        if (!s.on) return BoxResult(false, "HABIT-OFF", "Prayer tracking is off.")
        val current = PrayerHabit.prayerDate(s.setup, now, zone)
        val ok = if (marking) HabitRules.check(current, PrayerHabit.plan(s.setup, date), slot, now) == HabitRules.Check.OK
                 else HabitRules.canUnmark(current, date)
        return if (ok) null else BoxResult(false, "HABIT-E01", "This salat can't be changed now (its time hasn't started, or the date is too old).")
    }

    private suspend fun recordMilestones(c: Context, today: LocalDate) {
        val v = view.value
        val s = prayer(v)
        val stats = HabitStats.of(v.live(PrayerHabit.ID), s::trackedOn, today)
        val new = HabitStats.reached(stats).map { it.id }.filter { it !in v.unlocked(PrayerHabit.ID) }
        if (new.isNotEmpty()) run(c) { it.record(PrayerHabit.ID, new, emptyList()) }
    }

    /** The Hero screen: levels the combined bar reached that have no private level card yet get one (shown once). */
    suspend fun recordLevels(c: Context, levels: IntRange) {
        val have = view.value.levelCards(PrayerHabit.ID).toSet()
        val new = levels.filter { it !in have }
        if (new.isNotEmpty()) run(c) { it.record(PrayerHabit.ID, emptyList(), new) }
    }

    /** "Delete prayer data": a safety copy first, then every prayer record becomes an empty tombstone (claims stay). */
    suspend fun deletePrayer(c: Context, gen: Long): BoxResult = run(c) { it.deleteHabit(PrayerHabit.ID, gen.takeIf { g -> g >= 0 }) }

    suspend fun dismissNotice(c: Context) { PrivateBox.guarded(c, Unit) { PrivateBox.engine(c).setNotice(null) }; refresh(c) }
}
