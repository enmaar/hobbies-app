package com.hobbies.tracker.data

import com.hobbies.tracker.rpg.CompletionRecord
import com.hobbies.tracker.rpg.GoalBook
import com.hobbies.tracker.rpg.PersonalGoal
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * P6-10 (design `reports/P6-10-11_design.md` §3, D266-D268): the year in review, DERIVED from history every time.
 * Pure: no Android, no clock, no saving. Nothing here writes the save, the hero, sync or a reward; nothing is paid or sent.
 * Month and day names are English, like every text of the app (one locale for the page, its tales and its share card).
 *
 * - Days: every log is placed on a day by the caller's [dayOf] (the phone passes the game day, `DayClock`), so a log at
 *   01:00 on 1 January counts for 31 December, exactly like the streak. Leap years come from `java.time`.
 * - Future logs (a wrong clock, another device) are left out until their time has come (D117).
 * - Measured minutes = timers and linked apps (TIMER, SYNC); estimated = minutes worked out from progress (+1). Shown
 *   apart, never added into a "time saved" claim (D81).
 * - Finishes: the first finish of a title is a first finish; a later finish of the same title is a replay; a title whose
 *   finish was typed in when it was added (backfilled) is marked imported. Each kind is shown apart.
 * - Totals always equal the underlying records (B42-T02): the yearly total is the sum of the months, and both are sums
 *   of the same logs.
 */
object YearReview {
    data class Month(
        val month: YearMonth,
        val measured: Int,
        val estimated: Int,
        val activeDays: Int,
        /** First finishes of the month (replays and typed-in titles apart). */
        val finished: Int,
        val perMoment: Map<Moment, Int>,
        val units: Map<MediaType, Double>,
        val replays: Int = 0,
    ) {
        val total: Int get() = measured + estimated
    }

    data class Finish(val itemId: Long, val title: String, val moment: Moment, val at: Long, val day: LocalDate, val replay: Boolean, val imported: Boolean, val rating: Int?, val favourite: Boolean)

    data class Review(
        val year: Int,
        val days: Int,
        /** Days of the year up to today (the whole year for a past year): the denominator of the active days. */
        val daysSoFar: Int,
        val measured: Int,
        val estimated: Int,
        val activeDays: Int,
        val months: List<Month>,
        val perMoment: Map<Moment, Int>,
        val topTitles: List<Wellbeing.TitleTime>,
        val finishes: List<Finish>,
        val bestMonth: YearMonth?,
        val bestDay: LocalDate?,
        val bestDayMinutes: Int,
        /** The longest run of active days inside this year (plain days, no freezes: an honest number). */
        val longestRun: Int,
        val units: Map<MediaType, Double>,
        /** How many logs of this year were counted, and how many dated later than now were left out for now. */
        val logs: Int,
        val future: Int,
    ) {
        val total: Int get() = measured + estimated
        val firsts: List<Finish> get() = finishes.filter { !it.replay && !it.imported }
        val replays: List<Finish> get() = finishes.filter { it.replay }
        val imported: List<Finish> get() = finishes.filter { it.imported && !it.replay }
        /** Rated 4 or 5 stars, or marked favourite, among this year's finishes (first finishes and replays). */
        val favourites: List<Finish> get() = finishes.filter { !it.imported && (it.favourite || (it.rating ?: 0) >= 4) }.distinctBy { it.itemId }
        val topMoment: Moment? get() = perMoment.entries.sortedWith(compareByDescending<Map.Entry<Moment, Int>> { it.value }.thenBy { it.key.ordinal }).firstOrNull()?.key
        val empty: Boolean get() = logs == 0 && finishes.isEmpty()
    }

    /** English month names everywhere on the page, the tales and the share card (P6-10p review: one locale). */
    fun monthName(m: YearMonth, style: TextStyle = TextStyle.FULL): String = m.month.getDisplayName(style, Locale.ENGLISH)

    fun isMeasured(l: LogEntry) = l.kind == ProgressRules.KIND_TIMER || l.kind == ProgressRules.KIND_SYNC

    /** The years that have history (not counting the future), newest first, always with [today]'s year. */
    fun years(items: List<Item>, logs: List<LogEntry>, now: Long, today: LocalDate, dayOf: (Long) -> LocalDate): List<Int> {
        val ys = sortedSetOf(today.year)
        logs.forEach { if (it.at <= now) ys += dayOf(it.at).year }
        items.forEach { i -> i.finishedAt?.let { if (it <= now) ys += dayOf(it).year } }
        return ys.toList().filter { it <= today.year }.sortedDescending()
    }

    fun of(year: Int, items: List<Item>, allLogs: List<LogEntry>, now: Long, today: LocalDate, dayOf: (Long) -> LocalDate, records: List<CompletionRecord> = emptyList()): Review {
        val y = Year.of(year)
        val inYear = allLogs.filter { dayOf(it.at).year == year }
        val logs = inYear.filter { it.at <= now }
        val steps = logs.filter { it.kind != ProgressRules.KIND_FINISH }
        val byMonth = logs.groupBy { YearMonth.from(dayOf(it.at)) }
        val finishes = finishes(year, items, allLogs, now, dayOf, records)
        val months = (1..12).map { m ->
            val ym = YearMonth.of(year, m)
            val l = byMonth[ym].orEmpty()
            Month(
                month = ym,
                measured = l.filter { isMeasured(it) }.sumOf { it.minutes },
                estimated = l.filterNot { isMeasured(it) }.sumOf { it.minutes },
                activeDays = l.map { dayOf(it.at) }.toSet().size,
                finished = finishes.count { YearMonth.from(it.day) == ym && !it.imported && !it.replay },
                replays = finishes.count { YearMonth.from(it.day) == ym && it.replay },
                perMoment = perMoment(l),
                units = units(l),
            )
        }
        val perDay = logs.groupBy { dayOf(it.at) }.mapValues { (_, l) -> l.sumOf { it.minutes } }
        val best = perDay.entries.sortedWith(compareByDescending<Map.Entry<LocalDate, Int>> { it.value }.thenBy { it.key }).firstOrNull()?.takeIf { it.value > 0 }
        val titles = items.associateBy { it.id }
        val top = steps.groupBy { it.itemId }.mapValues { (_, l) -> l.sumOf { it.minutes } }.filterValues { it > 0 }
            .entries.sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }.thenBy { it.key }).take(5)
            .map { (id, m) -> titles[id].let { i -> Wellbeing.TitleTime(id, i?.title ?: "Deleted title", i?.moment ?: steps.first { it.itemId == id }.moment, m) } }
        val end = when {
            year < today.year -> LocalDate.of(year, 12, 31)
            year == today.year -> today
            else -> LocalDate.of(year, 1, 1).minusDays(1)
        }
        val daysSoFar = if (year > today.year) 0 else end.dayOfYear
        return Review(
            year = year,
            days = y.length(),
            daysSoFar = daysSoFar,
            measured = months.sumOf { it.measured },
            estimated = months.sumOf { it.estimated },
            activeDays = logs.map { dayOf(it.at) }.toSet().size,
            months = months,
            perMoment = perMoment(logs),
            topTitles = top,
            finishes = finishes,
            bestMonth = months.filter { it.total > 0 }.sortedWith(compareByDescending<Month> { it.total }.thenBy { it.month }).firstOrNull()?.month,
            bestDay = best?.key,
            bestDayMinutes = best?.value ?: 0,
            longestRun = longestRun(logs.map { dayOf(it.at) }.toSet()),
            units = units(steps),
            logs = logs.size,
            future = inYear.size - logs.size,
        )
    }

    private fun perMoment(l: List<LogEntry>) = Moment.entries.associateWith { m -> l.filter { it.moment == m }.sumOf { it.minutes } }.filterValues { it > 0 }

    private fun units(l: List<LogEntry>) = l.filter { it.kind != ProgressRules.KIND_FINISH }.groupBy { it.type }.mapValues { (_, v) -> v.sumOf { it.units } }.filterValues { it > 0.0 }

    private fun longestRun(days: Set<LocalDate>): Int {
        var best = 0
        for (d in days) if (d.minusDays(1) !in days) {
            var n = 0; var x = d
            while (x in days) { n++; x = x.plusDays(1) }
            best = maxOf(best, n)
        }
        return best
    }

    /**
     * The finishes of [year]. Where the hero keeps completion records for a title (B21 runs, [records]), they decide:
     * a withdrawn finish ("Not finished yet", back to the queue, Undo) never counts, run 1 is the first finish and a
     * later run is a replay. A title without records falls back to its FINISH logs plus a finish recorded only on the
     * title (web, Claude, an older save), minus any log that matches a withdrawn record. A first finish not later than
     * the moment the title was added (typed in) is marked imported.
     */
    fun finishes(year: Int, items: List<Item>, logs: List<LogEntry>, now: Long, dayOf: (Long) -> LocalDate, records: List<CompletionRecord> = emptyList()): List<Finish> {
        val byId = items.associateBy { it.id }
        // Titles whose finishes the records decide (at least one finish that still stands).
        val recs = records.filter { !it.withdrawn }.groupBy { it.itemId }
        val withdrawn = records.filter { it.withdrawn }.groupBy { it.itemId }
        fun taken(id: Long, t: Long) = withdrawn[id].orEmpty().any { kotlin.math.abs(it.finishedAt - t) < 60_000 }
        val fin = logs.filter { it.kind == ProgressRules.KIND_FINISH && it.at <= now && !taken(it.itemId, it.at) }.groupBy { it.itemId }
        val out = ArrayList<Finish>()
        fun add(id: Long, i: Item?, t: Long, moment: Moment, replay: Boolean, rating: Int?) {
            val day = dayOf(t)
            if (day.year != year) return
            val imported = !replay && i != null && (t <= i.addedAt || com.hobbies.tracker.importx.Imports.importedFinish(i))
            out += Finish(id, i?.title ?: "Deleted title", i?.moment ?: moment, t, day, replay, imported, rating ?: i?.rating, i?.favorite == true)
        }
        // 1. Titles with completion records (also deleted titles: their records are kept, D69).
        recs.forEach { (id, l) ->
            l.filter { !it.withdrawn && it.finishedAt <= now }.distinctBy { it.id }.forEach { r ->
                val i = byId[id]
                val day = dayOf(r.finishedAt)
                if (day.year == year) out += Finish(id, i?.title ?: r.title, i?.moment ?: r.moment, r.finishedAt, day, replay = r.run > 1,
                    imported = r.run <= 1 && i != null && (r.finishedAt <= i.addedAt || com.hobbies.tracker.importx.Imports.importedFinish(i)), rating = r.rating ?: i?.rating, favourite = i?.favorite == true)
            }
        }
        // 2. Titles without records: FINISH logs, plus a finish recorded only on the title.
        for (i in items) {
            if (i.id in recs) continue
            val times = fin[i.id].orEmpty().map { it.at }.toMutableSet()
            val at = i.finishedAt
            if (at != null && at <= now && times.none { kotlin.math.abs(it - at) < 60_000 }) times += at
            times.sorted().forEachIndexed { n, t -> add(i.id, i, t, i.moment, replay = n > 0, rating = null) }
        }
        // Finish logs of a title that no longer exists and has no records: counted, with a neutral name.
        fin.filterKeys { it !in byId && it !in recs }.forEach { (id, l) ->
            l.sortedBy { it.at }.forEachIndexed { n, e -> add(id, null, e.at, e.moment, replay = n > 0, rating = null) }
        }
        return out.sortedWith(compareBy<Finish> { it.at }.thenBy { it.itemId })
    }

    // ---- Yearly goals (D267): ordinary P5-02 goals with a date in this year; read only, no new reward rule ----

    data class YearGoal(val id: String, val label: String, val progress: Double, val target: Double, val done: Boolean, val goal: PersonalGoal? = null) {
        val fraction: Float get() = if (target <= 0.0) 0f else (progress / target).toFloat().coerceIn(0f, 1f)
    }

    fun yearGoals(year: Int, goals: List<PersonalGoal>, items: List<Item>, allLogs: List<LogEntry>, today: LocalDate, dayOf: (Long) -> LocalDate, now: Long = Long.MAX_VALUE): List<YearGoal> {
        val titles = items.associateBy { it.id }
        // Only work done by the end of the selected year (and not dated later than now) counts for that year's ring.
        val logs = allLogs.filter { it.at <= now && dayOf(it.at).year <= year }
        return goals.filter { g -> g.state != GoalBook.SKIPPED && g.due?.let { runCatching { LocalDate.parse(it).year }.getOrNull() } == year }
            .sortedWith(compareBy<PersonalGoal> { it.state == GoalBook.DONE }.thenBy { it.due }.thenBy { it.id })
            .map { g ->
                val (p, t) = GoalBook.progress(g, logs, if (today.year > year) LocalDate.of(year, 12, 31) else today, dayOf)
                YearGoal(g.id, goalLabel(g, titles), p, t, (g.state == GoalBook.DONE && g.doneAt.let { it == 0L || dayOf(it).year <= year }) || (t > 0 && p >= t), g)
            }
    }

    /**
     * A yearly goal (D267): an ordinary P5-02 goal with the date 31 December of [year]. Time on a hobby, a time or amount
     * goal for a title, or finishing a title; pays exactly as D180 says (no new rule, no new field). Null when not valid.
     */
    fun newYearGoal(year: Int, kind: String, item: Item?, moment: Moment?, amount: Double, now: Long, existing: List<PersonalGoal>): PersonalGoal? =
        if (kind == GoalBook.CUSTOM) null else GoalBook.create(kind, "", item, moment, amount, GoalBook.ONCE, "$year-12-31", now, existing)

    private fun goalLabel(g: PersonalGoal, titles: Map<Long, Item>): String {
        val what = g.item?.let { titles[it]?.title ?: "a removed title" } ?: g.moment?.let { m -> Moment.entries.firstOrNull { it.name == m }?.label } ?: ""
        return when (g.kind) {
            GoalBook.FINISH -> "Finish $what"
            GoalBook.TIME -> "${Progress.duration(g.amount.toInt())} of $what"
            GoalBook.AMOUNT -> "${fmt(g.amount)} of $what"
            else -> g.name.ifBlank { "My goal" }
        }
    }

    // ---- The fictional monthly adventure (D266: local template text, no paid call; story events once P6-01 is live) ----

    data class Adventure(val title: String, val lines: List<String>)

    private val PLACES = mapOf(
        Moment.CAR to "the long road", Moment.QUICK to "the market alleys", Moment.KOBO to "the quiet library",
        Moment.DECK to "the deep halls", Moment.BIG_SCREEN to "the great arena", Moment.BEDTIME to "the moonlit camp",
    )
    private val DEEDS = mapOf(
        Moment.CAR to "walked {n} of {place}, listening to the wind's old stories",
        Moment.QUICK to "slipped through {place} in quick, bright skirmishes",
        Moment.KOBO to "turned pages by lamplight in {place}",
        Moment.DECK to "delved into {place}, sword arm steady",
        Moment.BIG_SCREEN to "stood in {place} while the crowd roared",
        Moment.BEDTIME to "watched the stars over {place} before sleep",
    )
    private val OPENERS = listOf("The {season} winds carried the hero onward.", "A {season} of small, steady steps.", "Lanterns were lit against the {season} dusk.", "The {season} roads were kind this time.")
    private val QUIET = listOf("The hero rested by the fire and sharpened old tools. Quiet months are part of every tale.", "Snow on the boots, a map by the fire: the hero gathered strength for the road ahead.")

    private fun season(m: Int) = when (m) { 12, 1, 2 -> "winter"; 3, 4, 5 -> "spring"; 6, 7, 8 -> "summer"; else -> "autumn" }

    /**
     * A short made-up tale of [m], built only from its counts (no titles, notes or ids): the same month always gives the
     * same text. Clearly a story, never a fact; the factual recap stays the numbers.
     */
    fun adventure(m: Month): Adventure {
        val name = monthName(m.month)
        val pick = Math.floorMod(m.month.year * 31 + m.month.monthValue * 7, 1000)
        val s = season(m.month.monthValue)
        if (m.total == 0 && m.finished + m.replays == 0) return Adventure("$name: by the fire", listOf(QUIET[pick % QUIET.size]))
        val lines = ArrayList<String>()
        lines += OPENERS[pick % OPENERS.size].replace("{season}", s)
        m.perMoment.entries.sortedWith(compareByDescending<Map.Entry<Moment, Int>> { it.value }.thenBy { it.key.ordinal }).take(2).forEach { (mo, min) ->
            val miles = maxOf(1, min / 15)
            lines += "The hero " + DEEDS.getValue(mo).replace("{place}", PLACES.getValue(mo)).replace("{n}", "$miles mile${if (miles == 1) "" else "s"}") + "."
        }
        if (m.finished + m.replays > 0) lines += if (m.finished + m.replays == 1) "One great foe fell, and its banner now hangs in the hall." else "${m.finished + m.replays} great foes fell; their banners hang in the hall."
        if (m.activeDays >= 20) lines += "Few days passed without a step forward."
        val title = when {
            m.finished + m.replays > 0 -> "$name: banners in the hall"
            m.activeDays >= 20 -> "$name: the steady road"
            else -> "$name: ${PLACES.getValue(m.perMoment.maxByOrNull { it.value }?.key ?: Moment.CAR)}"
        }
        return Adventure(title, lines)
    }

    // ---- Sharing (D268 = A, owner card 2026-12-16: a preview with switches; habits and notes off by default) ----

    enum class Part(val label: String, val default: Boolean) {
        TOTALS("Totals", true), MOMENTS("Moments", true), FINISHED("Finished titles", true), FAVOURITES("Favourites", true),
        HABITS("Habit days (a count only)", false), NOTES("My notes", false),
    }

    val DEFAULT_PARTS: Set<Part> get() = Part.entries.filter { it.default }.toSet()

    /**
     * The text a share carries, from [on] only; the share picture is drawn from these same lines. Never ids, account data,
     * notes unless switched on, or anything raw from the private box: prayer, fitness and places never appear, and the
     * habits part (off by default) is one number of days, with no habit names, times or slots ([habitDays]).
     */
    fun shareText(r: Review, on: Set<Part>, notes: Map<Long, String> = emptyMap(), habitDays: Int? = null): String = shareLines(r, on, notes, habitDays).joinToString("\n")

    fun shareLines(r: Review, on: Set<Part>, notes: Map<Long, String> = emptyMap(), habitDays: Int? = null): List<String> {
        val b = ArrayList<String>()
        b += "My hobby year ${r.year}"
        if (Part.TOTALS in on) {
            b += "${Progress.duration(r.total)} of hobbies on ${r.activeDays} days" +
                if (r.total > 0) " (${Progress.duration(r.measured)} measured, ${Progress.duration(r.estimated)} estimated)" else ""
            if (r.firsts.isNotEmpty() || r.replays.isNotEmpty()) b += "${r.firsts.size} finished, ${r.replays.size} replayed"
        }
        if (Part.MOMENTS in on && r.perMoment.isNotEmpty())
            r.perMoment.entries.sortedWith(compareByDescending<Map.Entry<Moment, Int>> { it.value }.thenBy { it.key.ordinal }).forEach { (m, min) -> b += "${m.emoji} ${m.label}: ${Progress.duration(min)}" }
        if (Part.FINISHED in on && r.firsts.isNotEmpty()) b += "Finished: " + r.firsts.joinToString(", ") { it.title }
        if (Part.FAVOURITES in on && r.favourites.isNotEmpty()) b += "Favourites: " + r.favourites.joinToString(", ") { it.title }
        if (Part.HABITS in on && habitDays != null && habitDays > 0) b += "Habits kept on $habitDays day${if (habitDays == 1) "" else "s"}"
        if (Part.NOTES in on) r.favourites.mapNotNull { f -> notes[f.itemId]?.takeIf { it.isNotBlank() }?.let { "${f.title}: “${it.trim()}”" } }.forEach { b += it }
        return b
    }

    // ---- Rewards of the year (kit: "summary includes … rewards"; page only, never in a share) ----

    /** Reward events booked in the year, the gold they earned and the stickers they gave; [partial] when some sit in the summary. */
    data class Rewards(val count: Int, val gold: Int, val stickers: Int, val partial: Boolean)

    /**
     * Read from the hero's reward ledger (P4-07), with the ledger's own rule for what a payment is ([isPayment], the same as
     * the private `Ledger.isPayment`: a reward class, no correction link, no `fix:` repair; `YearReviewTest` keeps them equal). A correction takes back one earlier payment of its id (the latest still standing), so a
     * reward earned again after an undo still counts once. Payments dated in [year] by [dayOf], not later than [now].
     * The checkpoint (made at the P4-07 start) and folds (over 4000 entries) keep older entries only as totals, so a year that
     * reaches back into them is marked [Rewards.partial] (an honest "at least").
     */
    /** Ledger classes whose entries are reward payments (the ledger's own private set, read only here; drift guarded by a test). */
    internal val REWARD_CLASSES = com.hobbies.tracker.rpg.Ledger.run {
        setOf(LOOT, VICTORY, QUEST, RAID, SURPRISE, LEVEL, COMP, GOAL, FIRST_WIN, COMBO, COMPANION, MILESTONE_CARD, COLLECTION, MEDIA_CARD)
    }
    internal fun isPayment(e: com.hobbies.tracker.rpg.LedgerEntry) = e.cls in REWARD_CLASSES && e.link == null && !e.ref.startsWith("fix:")

    fun rewards(year: Int, ledger: com.hobbies.tracker.rpg.RewardLedger, now: Long, dayOf: (Long) -> LocalDate): Rewards {
        val L = com.hobbies.tracker.rpg.Ledger
        val standing = LinkedHashMap<String, ArrayList<com.hobbies.tracker.rpg.LedgerEntry>>()
        for (e in ledger.entries) {
            if (isPayment(e)) standing.getOrPut(e.ref) { ArrayList() } += e
            else if (e.cls == L.CORRECTION && e.link != null) standing[e.link]?.let { if (it.isNotEmpty()) it.removeAt(it.size - 1) }
        }
        val paid = standing.values.flatten().filter { it.at <= now && dayOf(it.at).year == year }
        val cp = ledger.cp
        return Rewards(
            count = paid.size,
            gold = paid.sumOf { it.d.earned }.coerceAtLeast(0),
            stickers = paid.sumOf { e -> e.d.stickers.values.filter { it > 0 }.sum() },
            partial = cp != null && (dayOf(cp.at).year >= year || (cp.folded > 0 && (ledger.entries.firstOrNull()?.let { dayOf(it.at).year >= year } ?: true))),
        )
    }

    // ---- Welcome back (design §3: optional, off by default; never in the car or at bedtime) ----

    const val WELCOME_DAYS = 7

    data class Welcome(val days: Int, val lines: List<String>)

    /**
     * After a break of at least [WELCOME_DAYS] game days since the last log: what is waiting, never what was "lost" (no
     * streak, missed days or penalties). Null when there was no break, or there is no history yet.
     */
    fun welcome(lastLogAt: Long?, today: LocalDate, dayOf: (Long) -> LocalDate, vaultWaiting: Int, ready: List<Pair<Moment, String>>): Welcome? {
        if (lastLogAt == null) return null
        val days = java.time.temporal.ChronoUnit.DAYS.between(dayOf(lastLogAt), today).toInt()
        if (days < WELCOME_DAYS) return null
        val lines = ArrayList<String>()
        lines += "Good to see you again. Everything is right where you left it."
        if (vaultWaiting > 0) lines += if (vaultWaiting == 1) "1 surprise is waiting for you in the vault (Hero tab)." else "$vaultWaiting surprises are waiting for you in the vault (Hero tab)."
        ready.take(2).forEach { (m, t) -> lines += "Ready to continue: ${m.emoji} $t" }
        return Welcome(days, lines)
    }

    private fun fmt(n: Double) = if (n == Math.floor(n)) n.toLong().toString() else "%.1f".format(Locale.ROOT, n)

    // ---- A made-up demo year (no owner data), so Hobbies Test also looks right on an empty test phone ----

    object Demo {
        private const val BASE = 9_610_000L
        val items: List<Item> = listOf(
            Item(BASE + 1, "Lantern Road", MediaType.AUDIOBOOK, Moment.CAR, Status.FINISHED, rating = 5),
            Item(BASE + 2, "Ember Blade", MediaType.MANGA, Moment.QUICK, Status.ACTIVE),
            Item(BASE + 3, "Moonwell Chronicles", MediaType.ANIME, Moment.BEDTIME, Status.FINISHED, rating = 4),
            Item(BASE + 4, "Skyforge Saga", MediaType.GAME, Moment.DECK, Status.FINISHED, rating = 5, note = "Demo note: the sky-island finale", favorite = true),
            Item(BASE + 5, "Tidebound", MediaType.SERIES, Moment.BEDTIME, Status.FINISHED, rating = 3),
            Item(BASE + 6, "Starfall Arena", MediaType.GAME, Moment.BIG_SCREEN, Status.ACTIVE),
            Item(BASE + 7, "The Glass Archive", MediaType.EBOOK, Moment.KOBO, Status.FINISHED, rating = 4),
        )

        /** Three made-up goals dated 31 December of [year] (in memory only; never saved). */
        fun goals(year: Int): List<PersonalGoal> = listOf(
            PersonalGoal("goal_d0000000000000000000000000000001", GoalBook.TIME, moment = Moment.DECK.name, amount = 100.0 * 60, due = "$year-12-31"),
            PersonalGoal("goal_d0000000000000000000000000000002", GoalBook.AMOUNT, item = BASE + 2, amount = 300.0, due = "$year-12-31"),
            PersonalGoal("goal_d0000000000000000000000000000003", GoalBook.FINISH, item = BASE + 7, due = "$year-12-31"),
        )

        /** A deterministic year of logs for [year] (in [zone]), dated up to [now]; finishes, one replay, one imported. */
        fun build(year: Int, zone: ZoneId, now: Long): Pair<List<Item>, List<LogEntry>> {
            val rnd = java.util.Random(year * 7919L)
            val logs = ArrayList<LogEntry>()
            fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
            var d = LocalDate.of(year, 1, 1)
            var seq = 0L
            while (d.year == year) {
                val season = when (d.monthValue) { 12, 1, 2 -> 0.55; 6, 7, 8 -> 0.95; 3, 4, 5 -> 0.8; else -> 0.7 }
                if (rnd.nextDouble() < season) {
                    if (d.dayOfWeek.value <= 5 && rnd.nextDouble() < 0.7) logs += LogEntry(++seq, BASE + 1, Moment.CAR, MediaType.AUDIOBOOK, at(d, 8, 10), 25 + rnd.nextInt(20), 1.0, ProgressRules.KIND_PLUS)
                    if (rnd.nextDouble() < 0.5) logs += LogEntry(++seq, BASE + 2, Moment.QUICK, MediaType.MANGA, at(d, 13, 5), 6 + rnd.nextInt(10), 1.0 + rnd.nextInt(2), ProgressRules.KIND_PLUS)
                    if (rnd.nextDouble() < 0.55) logs += LogEntry(++seq, if (d.monthValue <= 6) BASE + 3 else BASE + 5, Moment.BEDTIME, if (d.monthValue <= 6) MediaType.ANIME else MediaType.SERIES, at(d, 22, 30), 24, 1.0, ProgressRules.KIND_PLUS)
                    if (d.dayOfWeek.value >= 5 && rnd.nextDouble() < 0.6) logs += LogEntry(++seq, BASE + 4, Moment.DECK, MediaType.GAME, at(d, 20), 45 + rnd.nextInt(90), 1.5, ProgressRules.KIND_TIMER)
                    if (d.dayOfWeek.value == 6 && rnd.nextDouble() < 0.4) logs += LogEntry(++seq, BASE + 6, Moment.BIG_SCREEN, MediaType.GAME, at(d, 15), 60 + rnd.nextInt(60), 1.0, ProgressRules.KIND_SYNC)
                    if (d.monthValue in 9..11 && rnd.nextDouble() < 0.3) logs += LogEntry(++seq, BASE + 7, Moment.KOBO, MediaType.EBOOK, at(d, 21), 30, 5.0, ProgressRules.KIND_PLUS)
                }
                d = d.plusDays(1)
            }
            fun fin(id: Long, moment: Moment, type: MediaType, day: LocalDate) = LogEntry(++seq, id, moment, type, at(day, 21, 45), 0, 0.0, ProgressRules.KIND_FINISH)
            logs += fin(BASE + 1, Moment.CAR, MediaType.AUDIOBOOK, LocalDate.of(year, 4, 18))
            logs += fin(BASE + 3, Moment.BEDTIME, MediaType.ANIME, LocalDate.of(year, 6, 27))
            logs += fin(BASE + 4, Moment.DECK, MediaType.GAME, LocalDate.of(year, 8, 30))
            logs += fin(BASE + 1, Moment.CAR, MediaType.AUDIOBOOK, LocalDate.of(year, 10, 3)) // a second listen: a replay
            logs += fin(BASE + 5, Moment.BEDTIME, MediaType.SERIES, LocalDate.of(year, 11, 22))
            logs += fin(BASE + 7, Moment.KOBO, MediaType.EBOOK, LocalDate.of(year, 11, 29))
            val kept = logs.filter { it.at <= now }
            val lastFinish = kept.filter { it.kind == ProgressRules.KIND_FINISH }.groupBy { it.itemId }.mapValues { (_, l) -> l.maxOf { it.at } }
            val its = items.map { i ->
                when {
                    i.id in lastFinish -> i.copy(addedAt = at(LocalDate.of(year, 1, 1), 9), finishedAt = lastFinish.getValue(i.id))
                    i.status == Status.FINISHED -> i.copy(status = Status.ACTIVE, addedAt = at(LocalDate.of(year, 1, 1), 9))
                    else -> i.copy(addedAt = at(LocalDate.of(year, 1, 1), 9))
                }
            } + Item(BASE + 8, "Old Kingdoms (typed in)", MediaType.GAME, Moment.DECK, Status.FINISHED,
                addedAt = at(LocalDate.of(year, 2, 2), 12), finishedAt = at(LocalDate.of(year, 2, 2), 12), rating = 4)
            return its to kept
        }
    }
}
