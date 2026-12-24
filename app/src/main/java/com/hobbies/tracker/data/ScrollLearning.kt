package com.hobbies.tracker.data

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

/**
 * B23 (D78): one pop-up the scroll catcher really showed. Phone-only (files/scroll_catches.json, see
 * [com.hobbies.tracker.system.ScrollCatches]): never in Hobbies backups or online sync, because it says which apps you
 * open and when.
 */
@Serializable
data class Catch(
    /** `c:<time>:<random>`, made by the catcher before the card opens, so a card that is re-created is still one catch. */
    val id: String,
    val at: Long,
    /** The phone's time zone at that moment (part of day is read in it). */
    val zone: String,
    /** The app you were about to open (package name). */
    val app: String,
    /** [ScrollLearning.CARD_OPEN] (opening a picked app) or [ScrollLearning.CARD_SHORTS] (YouTube Shorts / Reddit videos). */
    val card: String,
    /** What the card suggested: [ScrollLearning.Style] name. */
    val style: String,
    /** The suggested title, when there was one. */
    val itemId: Long? = null,
    /** The suggested moment (QUICK for the manga card; KOBO or BEDTIME at night). */
    val moment: String? = null,
    /** Bedtime to 04:00: counted apart, never in the success rate. */
    val night: Boolean = false,
    /** Your answer on the card ([ScrollLearning.Answer] name), or null: nothing tapped (Back, swiped away). */
    val answer: String? = null,
    val answerAt: Long? = null,
    /**
     * P4-04 closeout (D116): the "why" a best-fit card showed, so a card re-created without its saved state (the app
     * was restarted) shows the same words. Phone-only like the rest of this file (never in a backup or sync).
     */
    val reason: String? = null,
)

@Serializable
data class CatchFile(
    val v: Int = 1,
    /** "Learn from pop-ups" (D80). Off: nothing new is recorded and the card always shows the manga. */
    val learn: Boolean = true,
    val records: List<Catch> = emptyList(),
)

/**
 * B23 (D79, D80): what a pop-up led to, and what the card learns from it. Pure: no Android, no clock, no saving.
 *
 * "Followed by a hobby" is worked out from your logs every time, never stored: a +1, timer session, finish or linked-app
 * progress report (SYNC) whose own
 * time falls in the [WINDOW_MS] after the pop-up (a timer session counts when its minutes overlap that window). Logs that
 * arrive later through sync, the web or Claude still count. One log counts for one catch only: the latest catch whose
 * window it is in. Correlation, not proof: the wording says "followed by", never "because of".
 */
object ScrollLearning {
    const val WINDOW_MS = 15 * 60_000L
    const val KEEP_MS = 180L * 24 * 3600_000L
    const val MAX_RECORDS = 2_000
    /** Finished daytime catches needed before Stats shows a rate. */
    const val MIN_FOR_RATE = 10
    /** Finished catches per style in a part of day before the card prefers one. */
    const val MIN_PER_STYLE = 5
    /** "Clearly better": this many catches each and at least [CLEAR_GAP] higher. */
    const val MIN_CLEAR = 10
    const val CLEAR_GAP = 0.15

    const val CARD_OPEN = "OPEN"
    const val CARD_SHORTS = "SHORTS"

    enum class Style(val label: String) {
        /** Your current manga (or the top of the manga queue): the card's default since B07. */
        MANGA("Your manga"),
        /** Your best fit right now from the What now ranker (B22): never the car, hidden or set-aside titles. */
        BEST("Best fit right now"),
        /** Night: the Kobo book. */
        KOBO("Kobo at night"),
        /** Night without a Kobo book: phone down. */
        PHONE_DOWN("Phone down"),
        /** Nothing to suggest (no manga, no pick): "Find something better". */
        NONE("Find something"),
    }

    /** DEAL (D1000): "1 chapter first, then 5 min free" (the title opened, like HOBBY). Old apps read it as any other string. */
    enum class Answer { HOBBY, OTHER, SNOOZE, BACK, UNLOCK, PHONE_DOWN, DEAL }

    enum class Outcome { WAITING, SUGGESTED, OTHER_HOBBY, NONE }

    enum class Part(val label: String) {
        MORNING("in the morning"), AFTERNOON("in the afternoon"), EVENING("in the evening");

        companion object {
            /** 04–12 morning, 12–17 afternoon, after 17 evening (night catches are counted apart). */
            fun of(hour: Int): Part = when (hour) {
                in 4 until 12 -> MORNING
                in 12 until 17 -> AFTERNOON
                else -> EVENING
            }
        }
    }

    fun partOf(c: Catch): Part {
        val zone = runCatching { ZoneId.of(c.zone) }.getOrDefault(ZoneId.systemDefault())
        return Part.of(Instant.ofEpochMilli(c.at).atZone(zone).hour)
    }

    // ---- the file ----------------------------------------------------------------------------------------------

    /** Adds a catch (same id twice = once) and drops records older than [KEEP_MS] or past [MAX_RECORDS]. */
    fun record(f: CatchFile, c: Catch, now: Long): CatchFile {
        if (!f.learn) return f
        if (f.records.any { it.id == c.id }) return f
        return f.copy(records = prune(f.records + c, now))
    }

    /** Your answer on the card. Only the first answer counts (a second tap while the card closes changes nothing). */
    fun answer(f: CatchFile, id: String, a: Answer, at: Long): CatchFile {
        val i = f.records.indexOfFirst { it.id == id }
        if (i < 0 || f.records[i].answer != null) return f
        return f.copy(records = f.records.toMutableList().also { it[i] = it[i].copy(answer = a.name, answerAt = at) })
    }

    fun prune(records: List<Catch>, now: Long): List<Catch> =
        records.filter { it.at >= now - KEEP_MS }.sortedBy { it.at }.takeLast(MAX_RECORDS)

    fun setLearn(f: CatchFile, on: Boolean) = f.copy(learn = on)

    /** B23-F02: the file as it may be used now: records past [KEEP_MS] (or over [MAX_RECORDS]) dropped, learning on or off. */
    fun fresh(f: CatchFile, now: Long): CatchFile {
        val kept = prune(f.records, now)
        return if (kept == f.records) f else f.copy(records = kept)
    }

    /** "Delete pop-up history": the records go; the switch stays as it is. */
    fun deleted(f: CatchFile) = f.copy(records = emptyList())

    // ---- outcomes ----------------------------------------------------------------------------------------------

    /** The time span of a log: a timer session covers its minutes before it was saved; everything else is one moment. */
    private fun span(l: LogEntry): LongRange =
        if (l.kind == "TIMER" && l.minutes > 0) (l.at - l.minutes * 60_000L)..l.at else l.at..l.at

    /**
     * Logs that are real hobby activity: +1, timer sessions, finishes, and linked-app reports (SYNC, B23-F01) that
     * moved progress forward (a SYNC log only exists with minutes or units above 0, checked again here).
     */
    fun counts(l: LogEntry): Boolean = when (l.kind) {
        ProgressRules.KIND_PLUS, ProgressRules.KIND_TIMER, ProgressRules.KIND_FINISH -> true
        ProgressRules.KIND_SYNC -> l.units > 0 || l.minutes > 0
        else -> false
    }

    /** What each catch led to, by catch id. */
    fun outcomes(records: List<Catch>, logs: List<LogEntry>, now: Long): Map<String, Outcome> {
        // P4-04 closeout (D117): everything is judged as it stood at [now]: a pop-up or a log dated later doesn't count yet.
        val sorted = records.filter { it.at <= now }.sortedBy { it.at }
        val hits = HashMap<String, MutableList<LogEntry>>()
        if (sorted.isNotEmpty()) {
            val first = sorted.first().at
            for (l in logs) {
                if (!counts(l) || l.at > now) continue
                val s = span(l)
                if (s.last < first) continue
                // The latest catch whose window overlaps this log.
                val owner = sorted.lastOrNull { c -> c.at <= s.last && s.first <= c.at + WINDOW_MS } ?: continue
                hits.getOrPut(owner.id) { ArrayList() }.add(l)
            }
        }
        return sorted.associate { c ->
            val got = hits[c.id].orEmpty()
            c.id to when {
                got.any { matches(c, it) } -> Outcome.SUGGESTED
                got.isNotEmpty() -> Outcome.OTHER_HOBBY
                now < c.at + WINDOW_MS -> Outcome.WAITING
                else -> Outcome.NONE
            }
        }
    }

    private fun matches(c: Catch, l: LogEntry): Boolean =
        (c.itemId != null && l.itemId == c.itemId) || (c.itemId == null && c.moment != null && l.moment.name == c.moment)

    // ---- stats -------------------------------------------------------------------------------------------------

    data class Rate(val worked: Int, val total: Int) {
        val percent: Int get() = if (total == 0) 0 else Math.round(worked * 100.0 / total).toInt()
        val share: Double get() = if (total == 0) 0.0 else worked.toDouble() / total
        operator fun plus(o: Rate) = Rate(worked + o.worked, total + o.total)
    }

    data class Summary(
        /** Finished daytime catches (the rate's denominator) and how many were followed by a hobby. */
        val all: Rate,
        val week: Rate,
        val byStyle: Map<Style, Rate>,
        val byPart: Map<Part, Rate>,
        /** Shown only with enough data. */
        val bestPart: Part?,
        val suggestionFollowed: Int,
        val waiting: Int,
        val nightCatches: Int,
        val nightPhoneDown: Int,
        val totalRecorded: Int,
    ) {
        val enough: Boolean get() = all.total >= MIN_FOR_RATE
    }

    private val worked = setOf(Outcome.SUGGESTED, Outcome.OTHER_HOBBY)

    fun summary(recordsIn: List<Catch>, logs: List<LogEntry>, now: Long, weekStart: Long): Summary {
        // P4-04 closeout (D117): a pop-up dated after [now] isn't part of the numbers yet.
        val records = recordsIn.filter { it.at <= now }
        val out = outcomes(records, logs, now)
        val day = records.filter { !it.night }
        val done = day.filter { out[it.id] != Outcome.WAITING }
        fun rate(l: List<Catch>) = Rate(l.count { out[it.id] in worked }, l.size)
        val byStyle = done.groupBy { styleOf(it) }.mapValues { rate(it.value) }
        val byPart = done.groupBy { partOf(it) }.mapValues { rate(it.value) }
        val all = rate(done)
        val best = if (all.total < MIN_FOR_RATE) null
        else byPart.filter { it.value.total >= MIN_PER_STYLE }.maxWithOrNull(compareBy<Map.Entry<Part, Rate>> { it.value.share }.thenBy { it.value.total })
            ?.takeIf { e -> byPart.count { it.value.total >= MIN_PER_STYLE } >= 2 && e.value.worked > 0 }?.key
        val night = records.filter { it.night }
        return Summary(
            all = all,
            week = rate(done.filter { it.at >= weekStart }),
            byStyle = byStyle,
            byPart = byPart,
            bestPart = best,
            suggestionFollowed = done.count { out[it.id] == Outcome.SUGGESTED },
            waiting = day.count { out[it.id] == Outcome.WAITING },
            nightCatches = night.size,
            nightPhoneDown = night.count { it.answer == Answer.PHONE_DOWN.name },
            totalRecorded = records.size,
        )
    }

    private fun styleOf(c: Catch) = runCatching { Style.valueOf(c.style) }.getOrDefault(Style.NONE)

    /**
     * The Stats card's plain lines (D80). Every rate shows its denominator; with too few finished pop-ups it says so
     * instead of a percentage. Wording: "followed by", never "because of".
     */
    fun lines(sum: Summary): List<String> {
        if (sum.totalRecorded == 0) return listOf("No pop-ups remembered yet. When the scroll catcher shows one, it notes what you did in the next 15 minutes.")
        val out = ArrayList<String>()
        if (!sum.enough) {
            out += "Not enough pop-ups yet (${sum.all.total} of $MIN_FOR_RATE). The success rate shows after $MIN_FOR_RATE daytime pop-ups."
        } else {
            out += "${sum.all.worked} of ${sum.all.total} pop-ups were followed by a hobby within 15 minutes · ${sum.all.percent} %"
            if (sum.week.total > 0) out += "This week: ${sum.week.worked} of ${sum.week.total}"
            listOf(Style.MANGA, Style.BEST).forEach { st ->
                sum.byStyle[st]?.takeIf { it.total > 0 }?.let { out += "${st.label}: ${it.worked} of ${it.total} · ${it.percent} %" }
            }
            sum.bestPart?.let { out += "Pop-ups work best ${it.label}." }
        }
        if (sum.waiting > 0) out += "${sum.waiting} waiting (the 15 minutes aren't over yet)"
        if (sum.nightCatches > 0) out += "At night: ${sum.nightCatches} pop-up${if (sum.nightCatches == 1) "" else "s"}, ${sum.nightPhoneDown}× phone down (not in the rate)"
        return out
    }

    // ---- learning ----------------------------------------------------------------------------------------------

    /**
     * Which daytime suggestion the card shows: [Style.MANGA] or [Style.BEST]. [roll] is a random number in [0, 1).
     * - Learning off: the manga, or [Style.NONE] ("Find something better") without one, exactly as before B23.
     * - No manga at all: the best fit. The best fit is the manga itself (or there is none): the manga.
     * - Until both styles have [MIN_PER_STYLE] finished catches in this part of day: the manga, the best fit 1 time in 5.
     * - Then the better one 4 times in 5 (a tie keeps the manga); clearly better ([MIN_CLEAR] each, [CLEAR_GAP]
     *   higher) 9 times in 10. The other one keeps being tried now and then, so the card can change its mind.
     */
    fun chooseStyle(
        records: List<Catch>,
        logs: List<LogEntry>,
        part: Part,
        hasManga: Boolean,
        bestDiffers: Boolean,
        learn: Boolean,
        now: Long,
        roll: Double,
    ): Style {
        // B23-F03: learning off is always the pre-B23 card: the manga, or "Find something better" without one.
        if (!learn) return if (hasManga) Style.MANGA else Style.NONE
        if (!hasManga) return if (bestDiffers) Style.BEST else Style.NONE
        if (!bestDiffers) return Style.MANGA
        val out = outcomes(records, logs, now)
        fun rate(s: Style): Rate {
            val l = records.filter { !it.night && it.style == s.name && partOf(it) == part && out[it.id] != Outcome.WAITING }
            return Rate(l.count { out[it.id] in worked }, l.size)
        }
        val m = rate(Style.MANGA)
        val b = rate(Style.BEST)
        if (m.total < MIN_PER_STYLE || b.total < MIN_PER_STYLE) return if (roll < 0.2) Style.BEST else Style.MANGA
        val better = if (b.share > m.share) Style.BEST else Style.MANGA
        val other = if (better == Style.BEST) Style.MANGA else Style.BEST
        val clear = m.total >= MIN_CLEAR && b.total >= MIN_CLEAR && kotlin.math.abs(b.share - m.share) >= CLEAR_GAP
        val keep = if (clear) 0.9 else 0.8
        return if (roll < keep) better else other
    }

    // ---- P4-04 (D116, DEF-30): a re-created card keeps what it first showed ---------------------------------------

    /**
     * What a card showed: kept in the card's saved state (rotation, Android restarting the app) and readable from its
     * recorded [Catch], so a re-created card shows the same suggestion instead of planning (and rolling) again.
     * Phone-only: never in a backup or sync.
     */
    data class Shown(val style: Style, val moment: Moment, val itemId: Long?, val reason: String?) {
        fun toStrings(): Array<String> = arrayOf(style.name, moment.name, itemId?.toString() ?: "", reason ?: "")

        companion object {
            fun fromStrings(a: Array<String>?): Shown? {
                if (a == null || a.size != 4) return null
                val st = Style.entries.firstOrNull { it.name == a[0] } ?: return null
                val m = Moment.entries.firstOrNull { it.name == a[1] } ?: return null
                return Shown(st, m, a[2].toLongOrNull(), a[3].ifEmpty { null })
            }
        }
    }

    /** What a recorded catch showed, its best-fit reason included (P4-04 closeout). */
    fun shownOf(c: Catch): Shown? {
        val st = Style.entries.firstOrNull { it.name == c.style } ?: return null
        val m = c.moment?.let { n -> Moment.entries.firstOrNull { it.name == n } } ?: Moment.QUICK
        return Shown(st, m, c.itemId, c.reason)
    }

    /** The calm card when the first suggestion can't be shown again ("Quick pause"). */
    /** Internal review round 2: marks the calm card shown INSTEAD of a title that can't be suggested any more. */
    const val CALM_REASON = "calm"
    val CALM = Shown(Style.NONE, Moment.QUICK, null, CALM_REASON)

    /**
     * The suggestion to show again. A title must still be a current pick or next up of its moment (not finished,
     * deleted, set aside or archived) and its moment not switched off ([off]); otherwise the calm card. Night "phone
     * down" has no title and always shows again. Never plans or rolls anew.
     */
    fun replay(s: Shown, items: List<Item>, off: Set<Moment>, hidden: Set<Moment> = emptySet()): Shown {
        // Review round 1: a night card (another moment than QUICK, not a daytime best fit) stays a night card: phone down.
        // Round 2: in its bedtime form (like plan() does without a Kobo book), so a switched-off Kobo never shows again.
        val calm = if (s.moment != Moment.QUICK && s.style != Style.BEST) Shown(Style.PHONE_DOWN, Moment.BEDTIME, null, null) else CALM
        // Internal review round 2: a card that had no title to begin with (night phone down, or nothing to suggest) shows
        // again exactly as it was.
        if (s.itemId == null) return if (s.style == Style.PHONE_DOWN || s.style == Style.NONE) s else calm
        val i = items.firstOrNull { it.id == s.itemId } ?: return calm
        // P4-04 closeout: a best fit is checked like the first time (What now never suggests a hidden moment).
        val ok = i.moment == s.moment && i.moment !in off && !i.setAside && i.moment != Moment.CAR &&
            (s.style != Style.BEST || i.moment !in hidden) &&
            (i.status == Status.ACTIVE || i.status == Status.UP_NEXT)
        return if (ok) s else calm
    }

    /** What the Shorts card's main button does (P4-04 closeout): its words and its action always match what is shown. */
    enum class ShortsButton { PHONE_DOWN, KOBO, DECK, READ_MANGA, GO_TO_PICK, FIND_BETTER }

    fun shortsButton(style: Style, moment: Moment, hasPick: Boolean, calm: Boolean = false): ShortsButton = when {
        moment == Moment.BEDTIME && style != Style.BEST -> ShortsButton.PHONE_DOWN
        style == Style.BEST -> if (hasPick) ShortsButton.GO_TO_PICK else ShortsButton.FIND_BETTER
        moment == Moment.KOBO -> ShortsButton.KOBO
        moment == Moment.DECK -> ShortsButton.DECK
        moment == Moment.QUICK && hasPick -> ShortsButton.READ_MANGA
        // A card with nothing to suggest (no manga at all) stays the card it has always been; only the calm card shown
        // instead of a title that became unavailable says "Find something better".
        style == Style.NONE && !calm -> ShortsButton.READ_MANGA
        // The calm card (nothing left to suggest, e.g. the first title became ineligible): open What now.
        else -> ShortsButton.FIND_BETTER
    }
}
