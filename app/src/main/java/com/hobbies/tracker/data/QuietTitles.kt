package com.hobbies.tracker.data

import android.content.Context
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId

/**
 * Fresh-eyes idea 8 (D980-D983): "Still into it?". A current pick with no progress for a long quiet stretch is asked about
 * once: Keep it, Swap it for the first Up next title, or Rest it in Someday. Progress and history never change by the
 * question itself; only the owner's own tap moves a title (through the normal locked moves).
 *
 * What it remembers is phone-only (SharedPreferences "quiet_titles"): when each current pick was first seen as the pick
 * and which quiet stretch was already asked about. Never in a backup, the save format, sync, the web or Claude.
 */
object QuietTitles {
    private const val DAY = 86_400_000L

    /** D981: days without progress before the question (moments that depend on driving or a free evening wait longer). */
    fun quietDays(m: Moment): Int = when (m) {
        Moment.CAR, Moment.DECK, Moment.BIG_SCREEN -> 21
        else -> 14
    }

    /**
     * [seen]: item id -> when this app first saw it as the current pick (the start of its quiet clock when it has no
     * newer progress). [asked]: item id -> the start of the quiet stretch that was asked about (asked once per stretch).
     * [day]: the local day of the last question (at most one question a day). [v] 0 = never run on this phone.
     */
    @Serializable
    data class Memory(val v: Int = 0, val seen: Map<Long, Long> = emptyMap(), val asked: Map<Long, Long> = emptyMap(), val day: Long = -1)

    data class Ask(val item: Item, val since: Long, val days: Int)

    /**
     * When the quiet stretch of [i] started: its newest progress, its newest logged session ([lastLog]: minutes only
     * count too, e.g. a long audiobook chapter listened to in the car), or when it became the pick here, whichever is latest.
     */
    fun since(i: Item, seenAt: Long, lastLog: Long? = null): Long = maxOf(i.lastActivityAt ?: 0L, lastLog ?: 0L, seenAt)

    /** Review B6: the calm-time rules of D983 (Home only, not at night, driving, over another question or recap). */
    fun canAsk(onHome: Boolean, quietHours: Boolean, driving: Boolean, otherPrompt: Boolean, recap: Boolean): Boolean =
        onHome && !quietHours && !driving && !otherPrompt && !recap

    /** [logs] -> item id -> its newest log with minutes or units (for [check]). */
    fun lastLogs(logs: List<LogEntry>): Map<Long, Long> =
        logs.filter { it.minutes > 0 || it.units > 0 }.groupBy { it.itemId }.mapValues { (_, l) -> l.maxOf { it.at } }

    /**
     * Brings [mem] up to date with the current picks (forgets titles that are no longer the pick, so a title that comes
     * back later starts a new clock) and returns the one title to ask about now, if any: the quietest eligible pick.
     * The first run on a phone starts each pick's clock at its own dates (newest progress or start), so a long-quiet pick
     * is noticed at once; later a new pick starts at the moment it is first seen.
     */
    fun check(mem: Memory, items: List<Item>, off: Set<Moment>, now: Long, zone: ZoneId = ZoneId.systemDefault(),
              lastLog: Map<Long, Long> = emptyMap(), timerItemId: Long = -1): Pair<Memory, Ask?> {
        val picks = items.filter { it.status == Status.ACTIVE && !it.setAside && it.moment !in off }
        val first = mem.v == 0
        val seen = picks.associate { i ->
            i.id to (mem.seen[i.id] ?: if (first) (listOfNotNull(i.lastActivityAt, i.startedAt).maxOrNull() ?: now).coerceAtMost(now) else now)
        }
        val asked = mem.asked.filterKeys { it in seen }
        val next = Memory(v = 1, seen = seen, asked = asked, day = mem.day)
        if (next.day == today(now, zone)) return next to null
        val ask = picks.mapNotNull { i ->
            if (i.id == timerItemId) return@mapNotNull null // review B2: never about a title whose timer runs
            val s = since(i, seen.getValue(i.id), lastLog[i.id])
            val days = ((now - s) / DAY).toInt()
            if (days < quietDays(i.moment)) return@mapNotNull null
            if ((asked[i.id] ?: Long.MIN_VALUE) >= s) return@mapNotNull null // this stretch was already asked about
            Ask(i, s, days)
        }.maxWithOrNull(compareBy<Ask> { it.days }.thenBy { -it.item.id })
        return next to ask
    }

    /** Remembers that [ask] was shown (whatever the answer, or none): this stretch is never asked about again. */
    fun asked(mem: Memory, ask: Ask, now: Long, zone: ZoneId = ZoneId.systemDefault()): Memory =
        mem.copy(asked = mem.asked + (ask.item.id to ask.since), day = today(now, zone))

    fun today(now: Long, zone: ZoneId): Long = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()

    /**
     * Swap ([old] stays saved): [new], the first Up next title, becomes the pick and [old] goes to the END of Up next
     * (not the front, as a plain "make current" would put it), progress and history untouched. Empty when the two are no
     * longer the pick and an Up next title of the same moment (something else changed them meanwhile).
     */
    fun swap(all: List<Item>, oldId: Long, newId: Long, now: Long): List<Item> {
        val old = all.firstOrNull { it.id == oldId } ?: return emptyList()
        val new = all.firstOrNull { it.id == newId } ?: return emptyList()
        if (old.status != Status.ACTIVE || old.setAside || new.status != Status.UP_NEXT || new.moment != old.moment) return emptyList()
        val queue = all.filter { it.moment == old.moment && it.status == Status.UP_NEXT }
        // Review A6/B5: [new] must still be the front of Up next (the title the button named first).
        if (queue.minByOrNull { it.queueOrder }?.id != newId) return emptyList()
        val rest = queue.filter { it.id != newId }
        val end = (rest.maxOfOrNull { it.queueOrder } ?: 0) + 1
        val front = (rest.minOfOrNull { it.queueOrder } ?: end) - 1
        val cleared = if (new.shelf != null) "" else null
        // Review A1: any other pick an older client left in this moment steps to the front of Up next (one pick, as
        // PlaceRules.move(NOW) does).
        val others = all.filter { it.moment == old.moment && it.status == Status.ACTIVE && it.id != oldId && it.id != newId }
            .map { it.copy(status = Status.UP_NEXT, queueOrder = front) }
        return listOf(
            new.copy(status = Status.ACTIVE, shelf = cleared, startedAt = new.startedAt ?: now, finishedAt = null),
            old.copy(status = Status.UP_NEXT, queueOrder = end),
        ) + others
    }

    // ---- phone-only memory -------------------------------------------------------------------------------------------

    private const val FILE = "quiet_titles"
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = kotlinx.coroutines.sync.Mutex()

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun read(c: Context): Memory = prefs(c).getString("m", null)?.let { runCatching { json.decodeFromString(Memory.serializer(), it) }.getOrNull() } ?: Memory()

    private fun write(c: Context, m: Memory) { prefs(c).edit().putString("m", json.encodeToString(Memory.serializer(), m)).commit() }

    /** Hobbies Test hooks only: start from a made-up memory. */
    fun writeForTest(c: Context, m: Memory) = write(c, m)

    /** Hobbies Test hooks only: why the last Home check asked or didn't (memory only, never saved). */
    @Volatile var lastCheckForTest: String = "none"

    /** Hobbies Test only: the emulator run's sections keep the question off with this marker (QUIET lifts it). */
    fun mutedForTest(c: Context): Boolean = com.hobbies.tracker.BuildConfig.IS_TEST && java.io.File(c.noBackupFilesDir, "quiet-titles-off").exists()
    fun muteForTest(c: Context, on: Boolean) { java.io.File(c.noBackupFilesDir, "quiet-titles-off").let { if (on) it.writeText("1") else it.delete() } }

    /** Review A4/B8: nothing to do today (the day's question was already asked); a cheap read, no database. */
    fun askedToday(c: Context, now: Long = System.currentTimeMillis()): Boolean = read(c).day == today(now, ZoneId.systemDefault())

    /**
     * The phone side of [check], under one lock: reads and updates the memory (written only when it changed), offers the
     * question to [show] and marks it as asked only when [show] really showed it (returned true).
     */
    suspend fun next(c: Context, items: List<Item>, off: Set<Moment>, lastLog: Map<Long, Long>, timerItemId: Long,
                     now: Long = System.currentTimeMillis(), show: (Ask) -> Boolean): Ask? = lock.withLock {
        val old = read(c)
        val (m, ask) = check(old, items, off, now, lastLog = lastLog, timerItemId = timerItemId)
        val shown = ask != null && show(ask)
        val new = if (shown) asked(m, ask!!, now) else m
        if (new != old) write(c, new)
        ask.takeIf { shown }
    }
}
