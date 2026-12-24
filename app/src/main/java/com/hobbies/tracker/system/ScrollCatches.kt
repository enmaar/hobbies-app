package com.hobbies.tracker.system

import android.content.Context
import com.hobbies.tracker.data.Catch
import com.hobbies.tracker.data.CatchFile
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.MomentSwitch
import com.hobbies.tracker.data.ScrollLearning
import com.hobbies.tracker.data.ScrollLearning.Style
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.data.WhatNow
import com.hobbies.tracker.repo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * B23 (D78): the scroll catcher's pop-up history, files/scroll_catches.json, written atomically. Phone-only: never in
 * Hobbies backups (the backup reads the database, prefs and the hero, not this file) and never synced.
 */
object ScrollCatches {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Mutex()
    private val _state = MutableStateFlow<CatchFile?>(null)
    const val FILE = "scroll_catches.json"

    private fun file(c: Context) = File(c.applicationContext.filesDir, FILE)

    private fun load(c: Context): CatchFile =
        runCatching { json.decodeFromString(CatchFile.serializer(), file(c).readText()) }.getOrDefault(CatchFile())

    /** B23-F02: what is shown (Stats, Settings) never includes records past 180 days, learning on or off. */
    fun state(c: Context): StateFlow<CatchFile?> {
        if (_state.value == null) _state.value = ScrollLearning.fresh(load(c), System.currentTimeMillis())
        return _state
    }

    suspend fun get(c: Context): CatchFile = lock.withLock { current(c) }

    /** Retention is applied on every access (B23-F02): expired records are never used, even with learning off. */
    private fun current(c: Context): CatchFile {
        val base = _state.value ?: load(c)
        val f = ScrollLearning.fresh(base, System.currentTimeMillis())
        if (f !== _state.value) _state.value = f
        return f
    }

    private suspend fun update(c: Context, f: (CatchFile) -> CatchFile): CatchFile = withContext(Dispatchers.IO) {
        lock.withLock {
            val cur = current(c)
            val n = f(cur)
            if (n != cur) {
                // B23-F04: the old file stays until the new one is fully written; the new state is shown only after that.
                if (persist(file(c), json.encodeToString(CatchFile.serializer(), n))) { _state.value = n; n } else cur
            } else n
        }
    }

    /**
     * Writes [text] to a temporary file and moves it over [target]. On any failure the previous [target] is left as it
     * was (never deleted first) and false is returned, so the caller keeps the old state.
     */
    internal fun persist(target: File, text: String): Boolean {
        val tmp = File(target.path + ".tmp")
        return try {
            tmp.writeText(text)
            // An atomic rename replaces the old file in one step; if it is refused, the old file stays and nothing changes.
            if (tmp.renameTo(target)) true else { tmp.delete(); false }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            false
        }
    }

    fun newId(now: Long = System.currentTimeMillis()): String = "c:$now:${(1000..9999).random()}"

    suspend fun record(c: Context, catch: Catch) { update(c) { ScrollLearning.record(it, catch, System.currentTimeMillis()) } }
    suspend fun answer(c: Context, id: String?, a: ScrollLearning.Answer) {
        id ?: return
        update(c) { ScrollLearning.answer(it, id, a, System.currentTimeMillis()) }
    }
    suspend fun setLearn(c: Context, on: Boolean) { update(c) { ScrollLearning.setLearn(it, on) } }
    suspend fun delete(c: Context) { update(c) { ScrollLearning.deleted(it) } }

    /** What a card should suggest right now, and the catch to save for it (null: not recorded, e.g. while driving). */
    data class Plan(val style: Style, val moment: Moment, val item: Item?, val reason: String?, val catch: Catch?, val replayed: Boolean = false, val driving: Boolean = false) {
        /** P4-04 (D116): what the card shows, kept in its saved state. */
        val shown: ScrollLearning.Shown get() = ScrollLearning.Shown(style, moment, item?.id, reason)
    }

    /**
     * P4-04 review round 1 (D116): how each card of a catch was built ("plan" or "replay", with style and title id), in
     * memory only (never saved, backed up or synced; gone when the app process ends). Lets Hobbies Test prove that a
     * re-created card replayed its first suggestion instead of planning anew.
     */
    private val creations = java.util.LinkedHashMap<String, MutableList<String>>()

    /** P4-04 closeout: what each recent card first showed (in memory), for a card re-created without saved state when its catch wasn't recorded (learning off, driving). */
    private val firstShown = java.util.LinkedHashMap<String, ScrollLearning.Shown>()

    fun noteCreation(catchId: String?, replayed: Boolean, s: ScrollLearning.Shown) {
        if (catchId == null) return
        synchronized(creations) {
            creations.getOrPut(catchId) { mutableListOf() }.add("${if (replayed) "replay" else "plan"}:${s.style}:${s.itemId ?: "-"}")
            while (creations.size > 20) creations.remove(creations.keys.first())
            if (catchId !in firstShown) firstShown[catchId] = s
            while (firstShown.size > 20) firstShown.remove(firstShown.keys.first())
        }
    }

    private fun firstShownOf(catchId: String): ScrollLearning.Shown? = synchronized(creations) { firstShown[catchId] }

    fun creationsOf(catchId: String): List<String> = synchronized(creations) { creations[catchId]?.toList() ?: emptyList() }

    /**
     * Pop-up swipe (D1002): the titles you can swipe through on a daytime card, the suggestion first. Read fresh from the
     * library; the rules are [com.hobbies.tracker.ui.ScrollCardLook.swipeTitles].
     */
    suspend fun swipeTitles(c: Context, first: Item): List<Item> {
        val repo = c.repo
        val s = repo.prefs.get()
        return com.hobbies.tracker.ui.ScrollCardLook.swipeTitles(first, repo.activeNow(), s.ui.offMoments, s.ui.hiddenMoments)
    }

    /**
     * P4-04 (D116, DEF-30): the plan of a re-created card: exactly what it showed first ([shown]), or the calm card when
     * that title can no longer be suggested. Never records again (the first showing was the catch) and never rolls.
     */
    suspend fun replay(c: Context, shown: ScrollLearning.Shown): Plan {
        val repo = c.repo
        val s = repo.prefs.get()
        val items = repo.allItemsOnce()
        val r = ScrollLearning.replay(shown, items, s.ui.offMoments, s.ui.hiddenMoments)
        val item = r.itemId?.let { id -> items.firstOrNull { it.id == id } }
        return Plan(r.style, r.moment, item, r.reason, null, replayed = true)
            .copy(driving = com.hobbies.tracker.ui.fx.Motion.driving(s, System.currentTimeMillis()))
    }

    /**
     * Picks the card's suggestion (D80) and prepares its catch. Night (bedtime to 04:00) is exactly as before: the Kobo
     * book, or phone down. By day: the manga or the best fit right now, as learned. While driving or with learning off
     * nothing is recorded; while driving the card also never changes its suggestion.
     */
    suspend fun plan(c: Context, catchId: String?, pkg: String, card: String, now: Long = System.currentTimeMillis()): Plan {
        // P4-04 (D116, DEF-30): this catch was already shown and recorded (the card is being re-created): show it again.
        // Closeout: also without the card's saved state (the app was restarted), from the record or, when nothing was
        // recorded, from memory.
        if (catchId != null) (get(c).records.firstOrNull { it.id == catchId }?.let(ScrollLearning::shownOf) ?: firstShownOf(catchId))
            ?.let { return replay(c, it) }
        // The open-app card has always said "phone down" at night; the Shorts card offers the Kobo book when there is one.
        val koboAtNight = card == ScrollLearning.CARD_SHORTS
        val repo = c.repo
        val s = repo.prefs.get()
        val f = get(c)
        // P4-03 closeout F04: never a current pick of a switched-off moment (Kobo off: no Kobo book at night, ever).
        val active = MomentSwitch.eligibleActive(repo.activeNow(), s.ui.offMoments)
        val kobo = active.firstOrNull { it.moment == Moment.KOBO }
        val lt = LocalTime.now()
        val nightMoment = Suggest.interceptMoment(lt, s.bedtimeHour, s.bedtimeMinute, koboAtNight && kobo != null)
        val driving = com.hobbies.tracker.ui.fx.Motion.driving(s, now)
        val zone = ZoneId.systemDefault()
        fun catchOf(style: Style, m: Moment?, item: Item?, night: Boolean, reason: String? = null): Catch? =
            if (catchId == null || driving || !f.learn) null
            else Catch(catchId, now, zone.id, pkg, card, style.name, item?.id, m?.name, night, reason = reason)
        if (nightMoment != Moment.QUICK) {
            val style = if (nightMoment == Moment.KOBO) Style.KOBO else Style.PHONE_DOWN
            val item = if (nightMoment == Moment.KOBO) kobo else null
            return Plan(style, nightMoment, item, null, catchOf(style, nightMoment, item, true))
        }
        val manga = active.firstOrNull { it.moment == Moment.QUICK } ?: repo.queued(Moment.QUICK).firstOrNull()
        val logs = repo.allLogsOnce()
        val items = repo.allItemsOnce()
        // The best fit right now (the What now ranker with no questions; car, hidden and set-aside titles never count).
        val pick = runCatching { WhatNow.quickPick(items, logs, s, LocalDateTime.now()) }.getOrNull()
        val best = pick?.takeIf { it.moment != Moment.CAR }?.let { p ->
            active.filter { it.moment == p.moment && it.status == Status.ACTIVE && !it.setAside }.minByOrNull { it.id }
        }
        val bestDiffers = best != null && best.id != manga?.id && best.moment != Moment.QUICK
        val style = if (driving) (if (manga != null) Style.MANGA else Style.NONE)
        else ScrollLearning.chooseStyle(
            f.records, logs, ScrollLearning.Part.of(lt.hour), manga != null, bestDiffers, f.learn, now, Math.random(),
        )
        return when (style) {
            Style.BEST -> Plan(style, best!!.moment, best, pick?.reason, catchOf(style, best.moment, best, false, pick?.reason), driving = driving)
            Style.MANGA -> Plan(style, Moment.QUICK, manga, null, catchOf(style, Moment.QUICK, manga, false), driving = driving)
            else -> Plan(Style.NONE, Moment.QUICK, null, null, catchOf(Style.NONE, null, null, false), driving = driving)
        }
    }
}
