package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Durations
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Status
import kotlin.math.ceil
import kotlin.math.max

/**
 * P5-02a (D177, D178): the "next reward" bar. A read-only view of numbers the app already computes: it grants nothing,
 * claims nothing and writes nothing. Pure (no Android), so every rule is unit-tested.
 *
 * Each [Candidate] says what the reward is, how much is left, in which unit, and how sure that number is:
 * - [Confidence.EXACT]: the app's own reward rule reaches it after exactly this much more.
 * - [Confidence.ABOUT]: the rule depends on a looked-up length estimate; the number is shown as "about" with its source.
 * - [Confidence.UNKNOWN]: the length is not known: no number at all.
 * - [Confidence.REACHED]: the threshold is met, the reward is not paid yet: it is paid on the next reward round (that
 *   round runs at start-up, after a log and after a sync). Never a fake near miss.
 * - [Confidence.AFFORD]: a purchase (the next home) is affordable; it is bought in the Shop, never automatically.
 *
 * The default line is the exact candidate with the smallest share left; the owner's pin (a device display setting,
 * [com.hobbies.tracker.data.RewardBarPrefs]) wins while it exists. The wording never says "almost", "so close" or
 * "one more"; nothing is rounded to look closer (amounts left are rounded UP).
 * Not here yet: personal goals (P5-02b: they pay nothing until the owner's numbers card, so they are not rewards yet)
 * and owed story chapters (after P5-01).
 */
object NextReward {
    enum class Confidence { EXACT, ABOUT, UNKNOWN, REACHED, AFFORD }

    data class Candidate(
        /** Stable key for pinning: "level", "weapon", "home", "quest:<key>", "questall", "raid", "boss:<itemId>". */
        val key: String,
        val emoji: String,
        /** What the reward is ("Level 13 · new armor"). */
        val reward: String,
        /** Amount left in [unit] (0 when reached; null when unknown). */
        val left: Double?,
        val unit: String,
        val confidence: Confidence,
        /** Share of the step still to go (0..1), for the default choice; null when not exact. */
        val shareLeft: Double?,
        /** For ABOUT: where the estimate comes from. */
        val source: String? = null,
        /** Extra measure for the raid ("1 more hobby"). */
        val extra: String? = null,
        /** UNKNOWN only: true when the length is known but the number can't be trusted right now (a safety fallback). */
        val unsure: Boolean = false,
        /** B04b: another phone keeps the hero; this phone pays nothing and has no Shop. */
        val readOnly: Boolean = false,
    ) {
        /** The one line, e.g. "120 XP to Level 13 · new armor". Neutral words only (B28-T01/T03). */
        val line: String get() = when (confidence) {
            Confidence.REACHED -> if (readOnly) "$reward: reached, paid on the phone that keeps your hero" else "$reward: reached, paid on the next reward round"
            Confidence.AFFORD -> if (readOnly) "$reward: enough gold" else "$reward: enough gold, buy it in the Shop when you like"
            Confidence.UNKNOWN -> if (unsure) "$reward: no reliable number right now" else "$reward: length not known, so no number"
            Confidence.EXACT -> "${amount()} to $reward" + (extra?.let { " and $it" } ?: "")
            Confidence.ABOUT -> "About ${amount()} to $reward" + (source?.let { " ($it)" } ?: "")
        }

        private fun amount(): String = fmt(left ?: 0.0, unit)
    }

    const val UNIT_XP = "XP"
    const val UNIT_GEAR = "gear pieces"
    const val UNIT_GOLD = "gold"
    const val UNIT_MIN = "min"
    const val UNIT_CH = "chapters"
    const val UNIT_EP = "episodes"
    const val UNIT_PCT = "%"
    const val UNIT_QUESTS = "quests"
    const val UNIT_HOBBIES = "hobbies"

    /** "1 h 10 min", "3 chapters", "1 episode", "12 %", "40 XP". Whole numbers only, rounded up. */
    fun fmt(v: Double, unit: String): String {
        val n = ceilUp(v)
        return when (unit) {
            UNIT_MIN -> if (n >= 60) "${n / 60} h" + (if (n % 60 > 0) " ${n % 60} min" else "") else "$n min"
            UNIT_PCT -> "$n %"
            UNIT_CH -> if (n == 1L) "1 chapter" else "$n chapters"
            UNIT_EP -> if (n == 1L) "1 episode" else "$n episodes"
            UNIT_QUESTS -> if (n == 1L) "1 quest" else "$n quests"
            UNIT_HOBBIES -> if (n == 1L) "1 hobby" else "$n hobbies"
            UNIT_GEAR -> if (n == 1L) "1 gear piece" else "$n gear pieces"
            else -> "$n $unit"
        }
    }

    /** Rounded up, with a tiny tolerance so 2.0000000001 stays 2 (never shown closer than it is). */
    internal fun ceilUp(v: Double): Long = ceil(max(0.0, v) - 1e-9).toLong()

    /** Every candidate for this hero, in a fixed order (level, gear, home, quests, raid, bosses). */
    fun candidates(h: Hero, readOnly: Boolean = false): List<Candidate> = buildList {
        val claimed = h.state.claimed
        // Level (and the armor step every 3 levels). D30: a correction gap is made up first, so it is part of "left".
        val next = h.level + 1
        val armor = if (h.level % 3 == 0 && h.armorTier < Gear.armor.lastIndex) " · new armor" else ""
        val xpLeft = (h.xpForNext - h.xpThisLevel + h.xpGap).coerceAtLeast(0)
        add(Candidate("level", "⭐", "Level $next$armor", xpLeft.toDouble(), UNIT_XP, Confidence.EXACT,
            share(xpLeft.toDouble(), (h.xpForNext + h.xpGap).toDouble())))
        // Next weapon: gear pieces (shards) to the next step.
        if (h.weaponTier < Gear.shardSteps.lastIndex) {
            val need = Gear.shardSteps[h.weaponTier + 1]
            val prev = Gear.shardSteps[h.weaponTier]
            val left = (need - h.state.shards).coerceAtLeast(0)
            val name = (h.cls ?: HeroClass.KNIGHT).weapons[h.weaponTier + 1]
            add(Candidate("weapon", "🗡️", name, left.toDouble(), UNIT_GEAR, Confidence.EXACT, share(left.toDouble(), (need - prev).toDouble())))
        }
        // Next home: a purchase in the Shop, never automatic. Enough gold = "reached", bought by you.
        if (h.state.home < Gear.homeCost.size) {
            val cost = Gear.homeCost[h.state.home]
            val left = (cost - h.state.gold).coerceAtLeast(0)
            val name = Gear.homes[h.state.home + 1]
            add(Candidate("home", "🏠", "the $name", left.toDouble(), UNIT_GOLD,
                if (left == 0) Confidence.AFFORD else Confidence.EXACT, share(left.toDouble(), cost.toDouble())))
        }
        // Today's quests: units left per open quest; done but not yet paid = reached.
        // P5-02b: skipped and closed quests can't pay, so they are not candidates.
        h.quests.filter { it.id !in claimed && !it.skipped && it.state != QuestBook.CLOSED }.forEach { q ->
            val key = q.id.substringAfterLast(':')
            val unit = questUnit(key)
            val left = (q.target - q.progress).coerceAtLeast(0.0)
            add(Candidate("quest:$key", q.emoji, "Quest: ${q.text}", left, unit,
                if (left <= 0.0) Confidence.REACHED else Confidence.EXACT, share(left, q.target)))
        }
        val questAllId = h.quests.firstOrNull()?.id?.split(':')?.getOrNull(1)?.let { "questall:$it" }
        if (h.quests.isNotEmpty() && h.questBonusOpen && questAllId != null && questAllId !in claimed) {
            val open = h.quests.count { !it.done }
            add(Candidate("questall", "🏅", "the all-quests bonus", open.toDouble(), UNIT_QUESTS,
                if (open == 0) Confidence.REACHED else Confidence.EXACT, share(open.toDouble(), h.quests.size.toDouble())))
        }
        // This week's raid: time and different hobbies; the larger share left decides.
        val r = h.raid
        if (r.id !in claimed && !r.closed) {
            val minLeft = (r.targetMinutes - r.minutes).coerceAtLeast(0)
            val hobLeft = (r.targetMoments - r.moments).coerceAtLeast(0)
            val s = max(share(minLeft.toDouble(), r.targetMinutes.toDouble()) ?: 0.0, share(hobLeft.toDouble(), r.targetMoments.toDouble()) ?: 0.0)
            val extra = if (hobLeft > 0) (if (hobLeft == 1) "1 more hobby" else "$hobLeft more hobbies") else null
            when {
                r.done -> add(Candidate("raid", "⚔️", "the weekly raid", 0.0, UNIT_MIN, Confidence.REACHED, 0.0))
                minLeft == 0 -> add(Candidate("raid", "⚔️", "the weekly raid", hobLeft.toDouble(), if (hobLeft == 1) "more hobby" else "more hobbies", Confidence.EXACT, s))
                else -> add(Candidate("raid", "⚔️", "the weekly raid", minLeft.toDouble(), UNIT_MIN, Confidence.EXACT, s, extra = extra))
            }
        }
        // Boss loot: units to the next 10 % on each current title (first runs only; see [bossLoot]).
        h.bosses.filter { it.fighting && it.item.status == Status.ACTIVE }.forEach { b ->
            if (b.seg > 1) segLoot(b, h.state.stable, claimed)?.let { add(it) }
            else bossLoot(b, h.state.stable.bosses[Runs.key(b.item.id, b.run)], claimed)?.let { add(it) }
        }
    }.map { if (readOnly) it.copy(readOnly = true) else it }

    /** The candidate the bar shows: the pinned one while it exists, else the exact one with the smallest share left. */
    fun pick(all: List<Candidate>, pinned: String?): Candidate? =
        all.firstOrNull { pinned != null && it.key == pinned }
            ?: all.filter { it.shareLeft != null && (it.confidence == Confidence.EXACT || it.confidence == Confidence.REACHED) }
                .minByOrNull { it.shareLeft!! }

    private fun share(left: Double, whole: Double): Double? = if (whole <= 0) null else (left / whole).coerceIn(0.0, 1.0)

    internal fun questUnit(key: String): String = when (key) {
        "manga", "manga5" -> UNIT_CH
        "episode" -> UNIT_EP
        "kobo" -> UNIT_PCT
        "two" -> UNIT_HOBBIES
        else -> UNIT_MIN // listen, deck, big, hour
    }

    // ------------------------------------------------------------------ boss loot

    /**
     * Units to the next 10 % loot drop of [b], found by asking the boss rule itself ([Rpg.boss] with the run's own
     * anchors) how far the title must move, so the answer is the inverse of the real damage rule, never the raw fraction.
     * Each drop id (`drop:<item>:<n>`) pays once: after an undo or a lowered correction the bar targets the next drop
     * that is NOT claimed yet, never one that was already paid (no fake near miss). Replays (run 2+) pay only for logged
     * progress (B21 caps): shown without a number for now (DEFERRED "P5-02a replay bosses"). Returns null when no 10 %
     * drop is left to pay (the 90 % drop is the last; the rest is the kill when finished).
     */
    internal fun bossLoot(b: Boss, run: BossRun?, claimed: Set<String> = emptySet()): Candidate? {
        val n = ((b.drops + 1)..minOf(9, b.dropCap)).firstOrNull { Runs.dropId(b.item.id, b.run, it) !in claimed } ?: return null
        val i = b.item
        val kind = Rpg.parts(i).kind
        val unit = unitOf(i, kind)
        val reward = "${n * 10} % loot from ${Rpg.shortTitle(i.title)}"
        val key = "boss:${i.id}"
        val (conf, source) = confidenceOf(i, kind)
        // An unknown length is said first (also on a replay), so the line names the real reason (DEFERRED P5-02a r2 A 1).
        if (conf == Confidence.UNKNOWN) return Candidate(key, "👹", reward, null, unit, Confidence.UNKNOWN, null)
        if (b.run > 1) return Candidate(key, "👹", reward, null, unit, Confidence.UNKNOWN, null, unsure = true)
        fun dropsAt(k: Int): Int = Rpg.boss(advance(i, kind, k), null, run).drops
        // Safety: the same rule must give today's drops at k = 0, or we don't trust the search (no number).
        if (dropsAt(0) != b.drops) return Candidate(key, "👹", reward, null, unit, Confidence.UNKNOWN, null, unsure = true)
        val limit = limitOf(i, kind)
        if (limit <= 0 || dropsAt(limit) < n) return Candidate(key, "👹", reward, null, unit, Confidence.UNKNOWN, null, unsure = true)
        var lo = 1; var hi = limit
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (dropsAt(mid) >= n) hi = mid else lo = mid + 1 }
        val stepShare = ((n / 10.0 - b.fraction) / (n / 10.0 - b.drops / 10.0)).coerceIn(0.0, 1.0)
        return Candidate(key, "👹", reward, lo.toDouble(), unit, conf, if (conf == Confidence.EXACT) stepShare else null, source)
    }

    /**
     * P5-06a: units (episodes or chapters out now) to the next 10 % drop of a new-season fight, by asking the segment run
     * itself (the same damage rule the loot uses). Null when no drop is left to pay or the run is missing.
     */
    internal fun segLoot(b: Boss, sr: StableRewards, claimed: Set<String> = emptySet()): Candidate? {
        val e = Encounters.latest(sr, b.item.id, b.run)?.takeIf { it.ord == b.seg } ?: return null
        val run = sr.bosses[Encounters.runKey(b.item.id, b.run, b.seg)] ?: return null
        val n = ((b.drops + 1)..minOf(9, b.dropCap)).firstOrNull { b.dropId(it) !in claimed } ?: return null
        val i = b.item
        val unit = if (i.type == MediaType.MANGA) UNIT_CH else UNIT_EP
        val reward = "${n * 10} % loot from ${Rpg.shortTitle(i.title)} (fight ${b.seg})"
        val key = "boss:${i.id}"
        val p = ((com.hobbies.tracker.data.CaughtUp.done(i)?.toDouble() ?: return null) - e.from).coerceAtLeast(0.0)
        fun dropsAt(k: Int) = (run.damage(p + k) * 10).toInt().coerceAtMost(9)
        if (dropsAt(0) != b.drops) return Candidate(key, "👹", reward, null, unit, Confidence.UNKNOWN, null, unsure = true)
        val limit = (run.den - p).toInt()
        if (limit <= 0 || dropsAt(limit) < n) return Candidate(key, "👹", reward, null, unit, Confidence.UNKNOWN, null, unsure = true)
        var lo = 1; var hi = limit
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (dropsAt(mid) >= n) hi = mid else lo = mid + 1 }
        val stepShare = ((n / 10.0 - b.fraction) / (n / 10.0 - b.drops / 10.0)).coerceIn(0.0, 1.0)
        return Candidate(key, "👹", reward, lo.toDouble(), unit, Confidence.EXACT, stepShare)
    }

    /** B28-T03: how the bar looks. Calm (night, quiet hours, driving) = muted and not bold. Never animated in any mode. */
    data class Look(val muted: Boolean, val bold: Boolean, val animated: Boolean = false)
    fun look(calm: Boolean): Look = Look(muted = calm, bold = !calm)

    /** Exact when the boss is sized by the title's own counts or your own length; "about" for a looked-up game length. */
    internal fun confidenceOf(i: Item, kind: String): Pair<Confidence, String?> = when {
        kind == "pct" || kind == "ch" || kind == "left" || kind.startsWith("ep:") -> Confidence.EXACT to null
        i.length?.isManual == true -> Confidence.EXACT to null
        i.type == MediaType.GAME && i.length?.isSet == true -> Confidence.ABOUT to Durations.sourceLabel(i.length!!)
        else -> Confidence.UNKNOWN to null
    }

    internal fun unitOf(i: Item, kind: String): String = when {
        kind == "pct" -> UNIT_PCT
        kind == "ch" -> UNIT_CH
        kind == "left" -> UNIT_MIN
        kind.startsWith("ep:") -> UNIT_EP
        i.type == MediaType.GAME -> UNIT_MIN
        i.type == MediaType.ANIME || i.type == MediaType.SERIES -> UNIT_EP
        else -> UNIT_CH
    }

    private fun limitOf(i: Item, kind: String): Int = when {
        kind == "pct" -> 100 - i.percent
        kind == "ch" -> (i.totalChapters ?: 0) - i.chapter
        kind == "left" -> i.minutesLeft ?: 0
        kind.startsWith("ep:") -> i.seasonCounts.sum() - (i.seasonCounts.take((i.season - 1).coerceAtLeast(0)).sum() + i.episode)
        i.type == MediaType.GAME -> 1_000_000
        else -> 100_000
    }

    /** The title [k] units further along, in the unit the boss measures now. Nothing is saved. */
    internal fun advance(i: Item, kind: String, k: Int): Item = when {
        k == 0 -> i
        kind == "pct" -> i.copy(percent = i.percent + k)
        kind == "ch" -> i.copy(chapter = i.chapter + k)
        kind == "left" -> i.copy(minutesLeft = ((i.minutesLeft ?: 0) - k).coerceAtLeast(0))
        kind.startsWith("ep:") -> {
            val c = i.seasonCounts
            var abs = c.take((i.season - 1).coerceAtLeast(0)).sum() + i.episode + k
            var s = 1
            while (s < c.size && abs > c[s - 1]) { abs -= c[s - 1]; s++ }
            i.copy(season = s, episode = abs)
        }
        i.type == MediaType.GAME -> i.copy(hoursPlayed = i.hoursPlayed + k / 60.0)
        i.type == MediaType.ANIME || i.type == MediaType.SERIES -> i.copy(episode = i.episode + k)
        else -> i.copy(chapter = i.chapter + k)
    }
}
