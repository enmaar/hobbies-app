package com.hobbies.tracker.habit

import com.hobbies.tracker.privatebox.BoxChange
import com.hobbies.tracker.privatebox.BoxContent
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.BoxResult
import com.hobbies.tracker.privatebox.PrivateClaim
import com.hobbies.tracker.privatebox.PrivateRecord
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * P4-15 (D161): what the habit screens see, read from the private box. Pure data, built by [HabitView.of].
 */
data class HabitView(
    /** Every mark record (live and unmarked), by event id. */
    val marks: Map<String, Mark>,
    /** Settings bodies by habit id (each habit decodes its own). */
    val settings: Map<String, String>,
    /** Every private claim by event id (marks, milestones, private levels). */
    val claims: Map<String, PrivateClaim>,
    /** The box generation this view was read at (passed back with a change, see [BoxEngine.change]). */
    val gen: Long,
    /** P4-16: live records of other habit kinds (rest weeks, stay records), read by the habit that owns the kind. */
    val extra: List<PrivateRecord> = emptyList(),
    /** P4-16: the method of each mark that has one (gym visits), by event id. */
    val methods: Map<String, String> = emptyMap(),
) {
    fun live(habit: String): List<Mark> = marks.values.filter { it.habit == habit && it.live }

    /**
     * Private XP = the sum of the claims whose mark is live (D161 §3.4); unmarked or deleted marks stop counting. Gym
     * visits (P4-16) follow their own rule: a visit, training-bonus or 3rd-visit claim counts while its condition holds
     * ([com.hobbies.tracker.fitness.FitnessView]).
     */
    val privateXp: Long get() = privateXp(com.hobbies.tracker.fitness.FitnessView.today())

    fun privateXp(today: LocalDate): Long =
        marks.values.filter { it.live && it.habit != com.hobbies.tracker.fitness.FitnessIds.HABIT }.sumOf { claims[it.eventId]?.amount ?: 0L } +
            com.hobbies.tracker.fitness.FitnessView.of(this, today).xp

    /** Prayer-only private XP (P4-16: which habit a private level card belongs to). */
    fun privateXpWithout(habit: String, today: LocalDate): Long =
        if (habit == com.hobbies.tracker.fitness.FitnessIds.HABIT)
            marks.values.filter { it.live && it.habit != habit }.sumOf { claims[it.eventId]?.amount ?: 0L }
        else privateXp(today)

    fun unlocked(habit: String): Set<String> {
        val prefix = HabitIds.milestoneId(habit, "")
        return claims.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()
    }

    fun levelCards(habit: String): List<Int> {
        val prefix = HabitIds.levelId(habit, 0).removeSuffix("0")
        return claims.keys.filter { it.startsWith(prefix) }.mapNotNull { it.removePrefix(prefix).toIntOrNull() }.sorted()
    }

    companion object {
        val EMPTY = HabitView(emptyMap(), emptyMap(), emptyMap(), -1)
        private val json = Json { ignoreUnknownKeys = true }

        fun of(c: BoxContent, gen: Long): HabitView {
            val marks = LinkedHashMap<String, Mark>()
            val settings = LinkedHashMap<String, String>()
            val extra = ArrayList<PrivateRecord>()
            val methods = HashMap<String, String>()
            for (r in c.records) when (r.kind) {
                HabitIds.KIND_MARK -> {
                    val b = runCatching { json.decodeFromString(MarkBody.serializer(), r.body) }.getOrNull() ?: continue
                    val date = runCatching { LocalDate.parse(b.date) }.getOrNull() ?: continue
                    val id = HabitIds.eventId(b.habit, date, b.slot)
                    // A record only counts when its id is the one derived from its own event (never a stray or edited record).
                    if (HabitIds.recordId(id) != r.id) continue
                    marks[id] = Mark(id, b.habit, date, b.slot, b.at, !r.deleted)
                    b.method?.let { methods[id] = it }
                }
                HabitIds.KIND_SETTINGS -> {
                    val habit = runCatching { json.decodeFromString(SettingsBody.serializer(), r.body) }.getOrNull()?.habit ?: continue
                    if (r.deleted || HabitIds.recordId(HabitIds.settingsKey(habit)) != r.id) continue
                    settings[habit] = r.body
                }
                else -> if (!r.deleted && r.kind.startsWith("habit.")) extra += r
            }
            return HabitView(marks, settings, c.claims.associateBy { it.eventId }, gen, extra, methods)
        }
    }
}

/** Only to find which habit a settings record belongs to; each habit keeps its own fields next to it. */
@kotlinx.serialization.Serializable
internal data class SettingsBody(val habit: String)

/**
 * P4-15 (D161): the habit engine's storage on the P4-12b private box. Every write is ONE [BoxEngine.change]: decided
 * under the box lock on the box as it is, checked, and written in one transaction. Nothing here logs, syncs or sends.
 */
class BoxHabitStore(private val box: BoxEngine, private val clock: () -> Long = { System.currentTimeMillis() }) {
    private val json = Json { encodeDefaults = true; explicitNulls = false }

    suspend fun view(): HabitView? = box.read()?.let { HabitView.of(it.content, it.gen) }

    /**
     * Marks [slot] of [habit] on [date]: the mark record (new, or its tombstone revived) and, the first time ever, its
     * claim of [xp] (frozen: a later rate change never touches it). A live mark is left alone (two quick taps = one mark).
     */
    suspend fun mark(habit: String, date: LocalDate, slot: String, zone: String, xp: Long, gen: Long?): BoxResult {
        val now = clock()
        val id = HabitIds.eventId(habit, date, slot)
        val rid = HabitIds.recordId(id)
        return box.change(gen, HabitIds::isValid) { c ->
            val old = c.records.firstOrNull { it.id == rid }
            if (old != null && !old.deleted) return@change null
            val body = json.encodeToString(MarkBody.serializer(), MarkBody(habit, date.toString(), slot, now, zone))
            val rec = PrivateRecord(rid, HabitIds.KIND_MARK, old?.createdAt ?: now, now, false, body)
            val claim = if (c.claims.any { it.eventId == id }) emptyList() else listOf(PrivateClaim(id, now, xp))
            BoxChange(listOf(rec), claim)
        }
    }

    /** Unmarks: the record becomes a tombstone (its body kept, so the date and slot stay known); the claim stays. */
    suspend fun unmark(habit: String, date: LocalDate, slot: String, gen: Long?): BoxResult {
        val rid = HabitIds.recordId(HabitIds.eventId(habit, date, slot))
        return box.change(gen, HabitIds::isValid) { c ->
            val old = c.records.firstOrNull { it.id == rid }?.takeIf { !it.deleted } ?: return@change null
            BoxChange(listOf(old.copy(deleted = true, updatedAt = clock())))
        }
    }

    /** Saves [habit]'s settings body (must contain `"habit": "<habit>"`). */
    suspend fun saveSettings(habit: String, body: String, gen: Long?): BoxResult {
        val rid = HabitIds.recordId(HabitIds.settingsKey(habit))
        val parsed = runCatching { Json { ignoreUnknownKeys = true }.decodeFromString(SettingsBody.serializer(), body) }.getOrNull()
        if (parsed?.habit != habit) return BoxResult.fail("BOX-E43")
        val now = clock()
        return box.change(gen, HabitIds::isValid) { c ->
            val old = c.records.firstOrNull { it.id == rid }
            if (old != null && !old.deleted && old.body == body) return@change null
            BoxChange(listOf(PrivateRecord(rid, HabitIds.KIND_SETTINGS, old?.createdAt ?: now, now, false, body)))
        }
    }

    /**
     * Records milestones [ids] of [habit] and private level cards [levels] that aren't recorded yet: one claim each (amount
     * 0), never removed, so an unlock is never lost and a level card is shown once.
     */
    suspend fun record(habit: String, ids: Collection<String>, levels: Collection<Int>): BoxResult {
        val now = clock()
        val keys = ids.map { HabitIds.milestoneId(habit, it) } + levels.map { HabitIds.levelId(habit, it) }
        if (keys.isEmpty()) return BoxResult.ok("nothing to change")
        return box.change(null, HabitIds::isValid) { c ->
            val have = c.claims.map { it.eventId }.toSet()
            BoxChange(claims = keys.filter { it !in have }.distinct().map { PrivateClaim(it, now, 0) })
        }
    }

    /**
     * Start-up repair (D161 §3.1): a live mark without a claim (it can't happen through [mark], but an outside restore of
     * an odd copy could) is paid once at [xpFor] its habit. Never touches a mark that already has a claim.
     */
    suspend fun repair(xpFor: (String) -> Long?): BoxResult {
        val now = clock()
        return box.change(null, HabitIds::isValid) { c ->
            val v = HabitView.of(c, 0)
            val have = v.claims.keys
            val add = v.marks.values.filter { it.live && it.eventId !in have }
                .mapNotNull { m -> xpFor(m.habit)?.let { PrivateClaim(m.eventId, now, it) } }
            if (add.isEmpty()) null else BoxChange(claims = add)
        }
    }

    /**
     * "Delete [habit] data": every mark and the settings record become tombstones with an empty body (so nothing about
     * dates, slots or settings is left); claims stay (rule 5: a later restore of an older copy can't pay them again).
     * An encrypted safety copy of the box is kept first; without it nothing is deleted.
     */
    suspend fun deleteHabit(habit: String, gen: Long?): BoxResult {
        val now = clock()
        val settingsId = HabitIds.recordId(HabitIds.settingsKey(habit))
        // Closeout F02: safety copy, generation check and the delete under one hold of the box lock; the generation moves on.
        return box.changeWithSafetyCopy(gen, HabitIds::isValid) { c ->
            val v = HabitView.of(c, 0)
            val ids = v.marks.values.filter { it.habit == habit }.map { HabitIds.recordId(it.eventId) }.toSet() + settingsId
            val gone = c.records.filter { it.id in ids && !(it.deleted && it.body == "{}") }
                .map { it.copy(deleted = true, updatedAt = now, body = "{}") }
            if (gone.isEmpty()) null else BoxChange(gone)
        }
    }
}
