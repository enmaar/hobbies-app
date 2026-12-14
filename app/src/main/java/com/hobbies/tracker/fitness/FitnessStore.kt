package com.hobbies.tracker.fitness

import com.hobbies.tracker.data.DayRules
import com.hobbies.tracker.habit.HabitIds
import com.hobbies.tracker.habit.HabitView
import com.hobbies.tracker.habit.MarkBody
import com.hobbies.tracker.privatebox.BoxChange
import com.hobbies.tracker.privatebox.BoxContent
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.BoxResult
import com.hobbies.tracker.privatebox.PrivateClaim
import com.hobbies.tracker.privatebox.PrivateRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId

/** A saved gym spot (P4-16, owner request: add, rename or remove any time). Stored only in the box, 4 decimals. */
@Serializable
data class Spot(val id: String, val name: String, val lat: Double, val lng: Double)

/** Everything about fitness kept in the box (one settings record). */
@Serializable
data class FitnessSettings(
    val habit: String = FitnessIds.HABIT,
    val on: Boolean = false,
    /** Every switch change, in order (week `off` = off for the WHOLE week). */
    val switches: List<SwitchAt> = emptyList(),
    val spots: List<Spot> = emptyList(),
    /** Automatic stay detection (the kill switch). */
    val auto: Boolean = false,
    /** Hobbies Test only (C09 under G09): automatic detection stops by itself at this moment (14 days after switch-on). */
    val testUntil: Long? = null,
    /** The optional neutral "Gym 1 of 2 this week" card on Home (off by default). */
    val showOnHome: Boolean = false,
) {
    companion object {
        const val MAX_SPOTS = 20
        /** Spots are kept at 4 decimals (about 11 m), which a 120 m circle needs. */
        fun round4(v: Double) = Math.round(v * 10_000.0) / 10_000.0
    }
}

/** An open stay at a gym spot (box only; never coordinates). Closed = tombstoned with an empty body. */
@Serializable
data class PresenceBody(val spot: String, val enteredAt: Long, val zone: String, val pendingExit: Long? = null)

@Serializable
private data class RestBody(val monday: String)

/** What the fitness screens see: the derived weeks, streak, XP and stage, from one [HabitView]. Pure. */
data class FitnessView(
    val settings: FitnessSettings,
    val firstOn: LocalDate?,
    val result: FitnessRules.Result,
    val xp: Long,
    val stage: Int,
    val visits: Map<LocalDate, String>,
    val rests: Set<LocalDate>,
    val presence: Map<String, PresenceBody>,
    /** The box generation this view was read at (closeout F01/F02: a decision made on it is written only if it still holds). */
    val gen: Long = 0,
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

        /** The game day now on this phone. */
        fun today(): LocalDate = DayRules.gameDay(System.currentTimeMillis(), ZoneId.systemDefault())

        fun settings(v: HabitView): FitnessSettings = v.settings[FitnessIds.HABIT]?.let {
            runCatching { json.decodeFromString(FitnessSettings.serializer(), it) }.getOrNull()
        } ?: FitnessSettings()

        fun firstOn(claims: Map<String, PrivateClaim>): LocalDate? =
            claims[FitnessIds.FIRST_ON]?.note?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

        fun of(v: HabitView, today: LocalDate, rates: FitnessRules.Rates = FitnessRules.Rates()): FitnessView {
            val s = settings(v)
            val visits = v.marks.values.filter { it.live && it.habit == FitnessIds.HABIT && it.slot == FitnessIds.SLOT }
                .associate { it.date to (v.methods[it.eventId] ?: "tap") }
            val rests = HashSet<LocalDate>()
            val presence = LinkedHashMap<String, PresenceBody>()
            for (r in v.extra) when (r.kind) {
                FitnessIds.KIND_REST -> runCatching { LocalDate.parse(json.decodeFromString(RestBody.serializer(), r.body).monday) }.getOrNull()
                    ?.takeIf { HabitIds.recordId(FitnessIds.restKey(it)) == r.id }?.let(rests::add)
                FitnessIds.KIND_PRESENCE -> runCatching { json.decodeFromString(PresenceBody.serializer(), r.body) }.getOrNull()
                    ?.takeIf { HabitIds.recordId(FitnessIds.presenceKey(it.spot)) == r.id }?.let { presence[it.spot] = it }
            }
            val first = firstOn(v.claims)
            val res = FitnessRules.evaluate(FitnessRules.Input(visits.keys, rests, s.switches, first, today), rates)
            val claimed = v.claims.mapValues { it.value.amount }
            return FitnessView(s, first, res, FitnessRules.countedXp(res, claimed), FitnessRules.stage(v.claims.keys, res), visits, rests, presence, v.gen)
        }
    }
}

/**
 * I02 producer (C06, F3): the ONLY fitness value readable outside the fitness screens: the strength stage 0-5. No dates,
 * counts or places. Sending it anywhere off the phone is a P5-04/05 FQ05/G09 decision, not made here.
 */
object FitnessStage {
    @Volatile private var stage = 0
    fun current(): Int = stage
    internal fun set(v: Int) { stage = v.coerceIn(0, FitnessRules.STAGES.size) }
}

/**
 * P4-16 (D162): fitness storage on the P4-12b private box. Every write is ONE [BoxEngine.change]: the record change AND the
 * reconcile of every fitness claim decided together under the box lock, on the box as it is, in one transaction. So the
 * same records always give the same claims (in any tap order), and two racing marks can't both miss the 3rd-visit bonus.
 */
class FitnessStore(private val box: BoxEngine, private val clock: () -> Long = { System.currentTimeMillis() },
                   private val rates: FitnessRules.Rates = FitnessRules.Rates()) {
    private val json = Json { encodeDefaults = true; explicitNulls = false }
    private val read = Json { ignoreUnknownKeys = true }

    /** The claims the records ask for that don't exist yet (amounts frozen now). */
    internal fun missing(c: BoxContent, today: LocalDate, now: Long): List<PrivateClaim> {
        val v = HabitView.of(c, 0)
        val have = v.claims.keys
        val fv = FitnessView.of(v, today, rates)
        return fv.result.holding.filterKeys { it !in have }.map { (id, amt) -> PrivateClaim(id, now, amt) }
    }

    private fun overlay(c: BoxContent, recs: List<PrivateRecord>): BoxContent {
        val ids = recs.map { it.id }.toSet()
        return BoxContent(c.records.filter { it.id !in ids } + recs, c.claims)
    }

    /** One change: [records] decides the record writes (null = none), then the reconcile adds the missing claims. */
    private suspend fun change(gen: Long?, today: LocalDate, extraClaims: (BoxContent) -> List<PrivateClaim> = { emptyList() },
                               records: (BoxContent) -> List<PrivateRecord>?): BoxResult {
        val now = clock()
        return box.change(gen, HabitIds::isValid) { c ->
            val recs = records(c) ?: emptyList()
            val withRecs = overlay(c, recs)
            val extra = extraClaims(withRecs).filter { e -> withRecs.claims.none { it.eventId == e.eventId } }
            val after = BoxContent(withRecs.records, withRecs.claims + extra)
            val claims = extra + missing(after, today, now)
            if (recs.isEmpty() && claims.isEmpty()) null else BoxChange(recs, claims.distinctBy { it.eventId })
        }
    }

    private fun settingsOf(c: BoxContent) = FitnessView.settings(HabitView.of(c, 0))
    private fun settingsRecord(c: BoxContent, s: FitnessSettings, now: Long): PrivateRecord {
        val rid = HabitIds.recordId(FitnessIds.settingsKey)
        val old = c.records.firstOrNull { it.id == rid }
        return PrivateRecord(rid, HabitIds.KIND_SETTINGS, old?.createdAt ?: now, now, false, json.encodeToString(FitnessSettings.serializer(), s))
    }

    /** Reconcile only (start-up, game-day change, after a restore): writes the claims the records ask for. */
    suspend fun reconcile(today: LocalDate): BoxResult = change(null, today) { null }

    /** Saves settings decided by [edit] on the box as it is (never a stale copy). */
    suspend fun editSettings(gen: Long?, today: LocalDate, edit: (FitnessSettings) -> FitnessSettings?): BoxResult {
        val now = clock()
        return change(gen, today) { c ->
            val old = settingsOf(c)
            val n = edit(old) ?: return@change null
            if (n == old && c.records.any { it.id == HabitIds.recordId(FitnessIds.settingsKey) && !it.deleted }) null
            else listOf(settingsRecord(c, n, now))
        }
    }

    /**
     * Switches fitness on or off on game day [today] (the switch history gets one entry). The first-ever switch-on is
     * stamped once as the 0-XP [FitnessIds.FIRST_ON] claim (it survives every restore), so the first week happens once.
     */
    suspend fun setOn(on: Boolean, today: LocalDate, gen: Long?): BoxResult {
        val now = clock()
        return change(gen, today, extraClaims = { c ->
            if (on && c.claims.none { it.eventId == FitnessIds.FIRST_ON }) listOf(PrivateClaim(FitnessIds.FIRST_ON, now, 0, today.toString())) else emptyList()
        }) { c ->
            val s = settingsOf(c)
            if (s.on == on && c.records.any { it.id == HabitIds.recordId(FitnessIds.settingsKey) && !it.deleted }) return@change null
            listOf(settingsRecord(c, s.copy(on = on, switches = s.switches + SwitchAt(today.toString(), on)), now))
        }
    }

    /**
     * Marks the visit of game day [day] ([method] auto | checked | tap). One per game day: a live visit is left alone
     * (automatic + manual, a double tap or a retry = one visit). Rules (fitness on, editable day) are checked by the caller
     * AND here on the box as it is.
     */
    suspend fun visit(day: LocalDate, method: String, zone: String, at: Long, today: LocalDate, gen: Long?,
                      reconcileToday: LocalDate = today): BoxResult {
        val now = clock()
        var refused: String? = null
        // Review A F6: the edit rule may use the stay's own day, but weeks are judged (finality) only on the real today.
        val r = change(gen, reconcileToday) { c ->
            val v = HabitView.of(c, 0)
            val s = FitnessView.settings(v)
            if (!s.on) { refused = "FIT-OFF"; return@change null }
            if (!FitnessRules.canEditVisit(day, today, FitnessView.firstOn(v.claims))) { refused = "FIT-E01"; return@change null }
            val rid = HabitIds.recordId(FitnessIds.visit(day))
            val old = c.records.firstOrNull { it.id == rid }
            if (old != null && !old.deleted) return@change null
            val body = json.encodeToString(MarkBody.serializer(), MarkBody(FitnessIds.HABIT, day.toString(), FitnessIds.SLOT, at, zone, method))
            listOf(PrivateRecord(rid, HabitIds.KIND_MARK, old?.createdAt ?: now, now, false, body))
        }
        return refused?.let { BoxResult(false, it, FitnessMessages.text(it)) } ?: r
    }

    /** Unmarks (Undo, a false detection): the record becomes a tombstone; its claims stay and stop counting. */
    suspend fun unvisit(day: LocalDate, today: LocalDate, gen: Long?): BoxResult {
        var refused: String? = null
        val r = change(gen, today) { c ->
            val v = HabitView.of(c, 0)
            if (!FitnessRules.canEditVisit(day, today, FitnessView.firstOn(v.claims))) { refused = "FIT-E01"; return@change null }
            val rid = HabitIds.recordId(FitnessIds.visit(day))
            val old = c.records.firstOrNull { it.id == rid }?.takeIf { !it.deleted } ?: return@change null
            listOf(old.copy(deleted = true, updatedAt = clock()))
        }
        return refused?.let { BoxResult(false, it, FitnessMessages.text(it)) } ?: r
    }

    /** Sets or clears the rest mark of the week starting [monday] (current or last ended week, inside the window; cap). */
    suspend fun rest(monday: LocalDate, on: Boolean, today: LocalDate, gen: Long?): BoxResult {
        val now = clock()
        var refused: String? = null
        val r = change(gen, today) { c ->
            val v = HabitView.of(c, 0)
            val fv = FitnessView.of(v, today, rates)
            if (!fv.settings.on) { refused = "FIT-OFF"; return@change null }
            if (!FitnessRules.canEditRest(monday, today, fv.firstOn)) { refused = "FIT-E02"; return@change null }
            val rid = HabitIds.recordId(FitnessIds.restKey(monday))
            val old = c.records.firstOrNull { it.id == rid }
            if (on) {
                if (old != null && !old.deleted) return@change null
                if (FitnessRules.restUsed(fv.result, monday.year) >= FitnessRules.REST_CAP) { refused = "FIT-E03"; return@change null }
                listOf(PrivateRecord(rid, FitnessIds.KIND_REST, old?.createdAt ?: now, now, false, json.encodeToString(RestBody.serializer(), RestBody(monday.toString()))))
            } else {
                if (old == null || old.deleted) return@change null
                listOf(old.copy(deleted = true, updatedAt = now))
            }
        }
        return refused?.let { BoxResult(false, it, FitnessMessages.text(it)) } ?: r
    }

    /** The fitness view read straight from the box (never a possibly older screen snapshot; review B F5). */
    suspend fun fresh(today: LocalDate): FitnessView? = box.read()?.let { FitnessView.of(HabitView.of(it.content, it.gen), today, rates) }

    /** Writes (or clears, with null) the stay record of [spot]. */
    suspend fun presence(spot: String, body: PresenceBody?, today: LocalDate): BoxResult {
        val now = clock()
        return change(null, today) { c ->
            val rid = HabitIds.recordId(FitnessIds.presenceKey(spot))
            val old = c.records.firstOrNull { it.id == rid }
            if (body == null) {
                if (old == null || (old.deleted && old.body == "{}")) null
                else listOf(old.copy(deleted = true, updatedAt = now, body = "{}"))
            } else listOf(PrivateRecord(rid, FitnessIds.KIND_PRESENCE, old?.createdAt ?: now, now, false, json.encodeToString(PresenceBody.serializer(), body)))
        }
    }

    /**
     * Closeout F01/F03: applies one detection decision [next] for [spot], decided on [seen] plus a location reading taken
     * WITHOUT the box lock, only if the box is still as it was seen: the same generation (no restore or delete), the same
     * detection session (switch and test window unchanged, [autoOk] still true), the spot still saved (unless
     * [requireSpot] is false: closing the stay of a removed spot) and the same stay record. A count writes the visit AND ends
     * its stay in this one transaction, so a failed write uses nothing up and an undone visit is never counted again.
     */
    suspend fun detect(spot: String, seen: FitnessView, next: Presence.Next, autoOk: (FitnessSettings) -> Boolean,
                       visitToday: LocalDate, today: LocalDate, requireSpot: Boolean = true): BoxResult {
        val now = clock()
        var refused: String? = null
        val r = change(seen.gen, today) { c ->
            val fv = FitnessView.of(HabitView.of(c, 0), today, rates)
            val s = fv.settings
            val sameSession = s.auto == seen.settings.auto && s.testUntil == seen.settings.testUntil
            if (requireSpot && (!sameSession || !autoOk(s) || s.spots.none { it.id == spot })) { refused = STALE; return@change null }
            if (fv.presence[spot] != seen.presence[spot]) { refused = STALE; return@change null }
            val rid = HabitIds.recordId(FitnessIds.presenceKey(spot))
            val old = c.records.firstOrNull { it.id == rid }
            val end = old?.takeIf { !(it.deleted && it.body == "{}") }?.copy(deleted = true, updatedAt = now, body = "{}")
            when (next) {
                is Presence.Next.Count -> {
                    val p = seen.presence[spot] ?: run { refused = STALE; return@change null }
                    val recs = ArrayList<PrivateRecord>()
                    val vid = HabitIds.recordId(FitnessIds.visit(next.day))
                    val oldVisit = c.records.firstOrNull { it.id == vid }
                    // The visit (unless one is live or the day can't be changed any more); the stay ends either way.
                    if (s.on && FitnessRules.canEditVisit(next.day, visitToday, fv.firstOn) && (oldVisit == null || oldVisit.deleted)) {
                        val body = json.encodeToString(MarkBody.serializer(),
                            MarkBody(FitnessIds.HABIT, next.day.toString(), FitnessIds.SLOT, p.enteredAt + Presence.STAY_MS, p.zone, "auto"))
                        recs += PrivateRecord(vid, HabitIds.KIND_MARK, oldVisit?.createdAt ?: now, now, false, body)
                    }
                    end?.let { recs += it }
                    recs.ifEmpty { null }
                }
                is Presence.Next.Wait -> listOf(PrivateRecord(rid, FitnessIds.KIND_PRESENCE, old?.createdAt ?: now, now, false,
                    json.encodeToString(PresenceBody.serializer(), next.body)))
                Presence.Next.Close -> end?.let { listOf(it) }
                Presence.Next.Ignore -> null
            }
        }
        return refused?.let { BoxResult(false, it, FitnessMessages.text(it)) } ?: r
    }

    /**
     * Closeout F02: the detection cleanup decided on [seen]: every open stay record ends and, with [wipe], automatic
     * detection is switched off and the gym spots are removed (Hobbies Test, C09). Written only if the box is still as seen:
     * the same generation (a restore wins) and the same session (a test window switched on meanwhile is never ended).
     */
    suspend fun endDetection(seen: FitnessView, wipe: Boolean, today: LocalDate): BoxResult {
        val now = clock()
        var refused: String? = null
        val r = change(seen.gen, today) { c ->
            val s = settingsOf(c)
            if (s.auto != seen.settings.auto || s.testUntil != seen.settings.testUntil) { refused = STALE; return@change null }
            val recs = c.records.filter { it.kind == FitnessIds.KIND_PRESENCE && !(it.deleted && it.body == "{}") }
                .map { it.copy(deleted = true, updatedAt = now, body = "{}") }.toMutableList()
            if (wipe && (s.auto || s.testUntil != null || s.spots.isNotEmpty())) recs += settingsRecord(c, s.copy(auto = false, testUntil = null, spots = emptyList()), now)
            recs.ifEmpty { null }
        }
        return refused?.let { BoxResult(false, it, FitnessMessages.text(it)) } ?: r
    }

    /** Records private level cards [levels] that aren't recorded yet (shown once). */
    suspend fun levels(levels: Collection<Int>, today: LocalDate): BoxResult =
        change(null, today, extraClaims = { c -> levels.map { PrivateClaim(FitnessIds.level(it), clock(), 0) }.filter { l -> c.claims.none { it.eventId == l.eventId } } }) { null }

    /**
     * "Delete fitness data": a safety copy first, then every fitness record (visits, rest weeks, stay records, settings with
     * its gym spots) becomes a tombstone with an empty body. Claims stay (rule 5): stages and milestones stay unlocked, and
     * fitness XP leaves the Hero bar because no visit is live any more.
     */
    companion object {
        /** The box changed between the decision and its write (restore, switch, spot, newer stay): nothing written. */
        const val STALE = "FIT-STALE"
    }

    suspend fun delete(gen: Long?): BoxResult {
        val now = clock()
        return box.changeWithSafetyCopy(gen, HabitIds::isValid) { c ->
            val v = HabitView.of(c, 0)
            val ids = v.marks.values.filter { it.habit == FitnessIds.HABIT }.map { HabitIds.recordId(it.eventId) }.toSet() +
                HabitIds.recordId(FitnessIds.settingsKey)
            val gone = c.records.filter { (it.id in ids || it.kind == FitnessIds.KIND_REST || it.kind == FitnessIds.KIND_PRESENCE) && !(it.deleted && it.body == "{}") }
                .map { it.copy(deleted = true, updatedAt = now, body = "{}") }
            if (gone.isEmpty()) null else BoxChange(gone)
        }
    }
}

object FitnessMessages {
    fun text(code: String) = when (code) {
        "FIT-OFF" -> "Fitness is off."
        "FIT-E01" -> "This day can't be changed now (only today and the 2 days before)."
        "FIT-E02" -> "A rest week can only be set for this week or last week (until Wednesday)."
        "FIT-E03" -> "You've used all ${FitnessRules.REST_CAP} rest weeks this year."
        "FIT-E04" -> "Couldn't confirm the place."
        FitnessStore.STALE -> "Something changed meanwhile; nothing was written."
        "FIT-E05" -> "You can save up to ${FitnessSettings.MAX_SPOTS} gym spots."
        "FIT-E06" -> "This reading isn't precise enough (needs 30 m or better). Try again near a window."
        else -> code
    }
}
