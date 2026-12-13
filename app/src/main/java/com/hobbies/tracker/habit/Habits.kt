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

    suspend fun savePrayer(c: Context, s: PrayerHabit.Settings): BoxResult =
        run(c) { it.saveSettings(PrayerHabit.ID, json.encodeToString(PrayerHabit.Settings.serializer(), s), view.value.gen.takeIf { g -> g >= 0 }) }

    /** Marks a prayer, then records any milestone it reaches (once, never taken back). */
    suspend fun markPrayer(c: Context, date: LocalDate, slot: String, zone: ZoneId, today: LocalDate): BoxResult {
        val r = run(c) { it.mark(PrayerHabit.ID, date, slot, zone.id, PrayerHabit.XP, view.value.gen.takeIf { g -> g >= 0 }) }
        if (r.ok) recordMilestones(c, today)
        return r
    }

    suspend fun unmarkPrayer(c: Context, date: LocalDate, slot: String): BoxResult =
        run(c) { it.unmark(PrayerHabit.ID, date, slot, view.value.gen.takeIf { g -> g >= 0 }) }

    private suspend fun recordMilestones(c: Context, today: LocalDate) {
        val v = view.value
        val s = prayer(v)
        val stats = HabitStats.of(v.live(PrayerHabit.ID), s::trackedOn, today)
        val new = HabitStats.reached(stats).map { it.id }.filter { it !in v.unlocked(PrayerHabit.ID) }
        if (new.isNotEmpty()) run(c) { it.record(PrayerHabit.ID, new, emptyList()) }
    }

    /** The Hero screen: levels the combined bar reached that have no private level card yet get one (shown once). */
    suspend fun recordLevels(c: Context, levels: IntRange) {
        val have = view.value.levelCards().toSet()
        val new = levels.filter { it !in have }
        if (new.isNotEmpty()) run(c) { it.record(PrayerHabit.ID, emptyList(), new) }
    }

    /** "Delete prayer data": a safety copy first, then every prayer record becomes an empty tombstone (claims stay). */
    suspend fun deletePrayer(c: Context): BoxResult = run(c) { it.deleteHabit(PrayerHabit.ID, view.value.gen.takeIf { g -> g >= 0 }) }

    suspend fun dismissNotice(c: Context) { PrivateBox.guarded(c, Unit) { PrivateBox.engine(c).setNotice(null) }; refresh(c) }
}
