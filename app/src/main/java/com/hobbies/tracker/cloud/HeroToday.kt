package com.hobbies.tracker.cloud

import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.MomentSwitch
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.rpg.DayWins
import com.hobbies.tracker.rpg.GameMaster
import com.hobbies.tracker.rpg.GoalBook
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.NextReward
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.rpg.RpgState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.ZoneId

/**
 * P7-06 C1 (plan §3.3, D606): today's numbers, the display row `rpg/hero_today`.
 *
 * Values that need titles, sessions and today's game day as well as the hero (level and XP right now, hp, stats, missed
 * days, streak tier, first win and combo, quest / raid / goal progress, the next-reward bar and the game master line).
 * They can't be in `hero_view` (a pure function of the hero row), so the phone writes this second small row, display
 * only: `{ v, heroGen, epoch, heroRev, day, sec }`.
 *
 * - [content] is pure: ONE hero state, ONE history snapshot, ONE `now` and ONE zone (never a clock or zone default), the
 *   same functions the phone's screens use ([Rpg.hero], [NextReward], [GameMaster], [DayWins]). No value derived from
 *   `now` other than the game day is in the row, so the same inputs always give the same row (no write loop).
 * - Never ahead of the rewards: null when a dry run of the reward round on that same snapshot ([RewardRound.prepare],
 *   nothing saved or paid) still finds something to pay; the row then goes out with a later sync, after the round.
 * - The game master line is worked out with calm OFF and without story input: the row says nothing about quiet hours,
 *   bedtime or driving and carries no story id or text.
 * - Nothing private: the inputs are the hero (hobby side), titles and sessions; no private type is read (C04, I10).
 *
 * Readers ([read], [shown]) are strict like [HeroView]'s: the top level is refused whole; an unknown section is not shown;
 * a known one of another version or failing its shape is hidden.
 */
object HeroToday {
    const val V = 1
    const val ID = "hero_today"

    const val NUMBERS = "numbers"
    const val STREAK = "streak"
    const val PROGRESS = "progress"
    const val NEXT = "next"
    const val GM = "gm"

    val VERSIONS: Map<String, Int> = linkedMapOf(NUMBERS to 1, STREAK to 1, PROGRESS to 1, NEXT to 1, GM to 1)

    /** The keys a today row has, exactly. */
    val KEYS = setOf("v", "heroGen", "epoch", "heroRev", "day", "sec")

    /** The settings the snapshot is read with (everything [content] reads besides the hero and the history). */
    data class Inputs(val unlocked: Set<String>, val freezeOn: Boolean, val pinned: String?, val off: Set<Moment>, val now: Long, val zone: ZoneId)

    /**
     * Today's row content `{ day, sec }` for hero [st] and history [raw], or null: no class, or the reward round still
     * has something to pay on this snapshot. Pure. [raw] may already carry the hero's saved days (the phone passes
     * `Repository.snapshotNow`): [Rpg.streakView] is applied again here for [Inputs.now] and [Inputs.zone] and gives the
     * same result on a viewed snapshot (it replaces the day clock and saved days; break days are a union).
     */
    fun content(st: RpgState, raw: Snapshot, i: Inputs): JsonObject? {
        if (st.cls == null) return null
        // Never ahead of the rewards (plan §3.3, R7): the reward round's own derivation on the round's view of the history.
        val round = raw.copy(items = MomentSwitch.settledView(raw.items, i.off), offMoments = i.off)
        val (_, unpaid) = RewardRound.prepare(st, round, i.unlocked, i.freezeOn, i.now, i.zone)
        if (unpaid.isNotEmpty()) return null
        // What the screens see: the history with the hero's saved days (Repository.snapshotNow), for this `now` and zone.
        val view = Rpg.streakView(raw, st, i.freezeOn, i.now, i.zone)
        val h = Rpg.hero(view.copy(asOf = view.dayClock.gameDay(i.now)), st, i.unlocked, i.freezeOn, i.now, i.zone)
        val today = h.clock.gameDay(i.now)
        val day = today.toString()
        val sec = LinkedHashMap<String, JsonElement>()
        sec[NUMBERS] = numbers(h)
        sec[STREAK] = streak(h, day, i.now)
        sec[PROGRESS] = progress(h, st, day)
        next(h, i.pinned)?.let { sec[NEXT] = it }
        // Calm off and no story: the online line never mirrors quiet hours, bedtime or driving.
        GameMaster.shown(GameMaster.input(h, story = null, calm = false))?.let { g -> sec[GM] = buildJsonObject { put("v", ver(GM)); put("line", g.line) } }
        return buildJsonObject { put("day", day); put("sec", JsonObject(sec)) }
    }

    private fun ver(name: String) = VERSIONS.getValue(name)

    private fun numbers(h: Hero) = buildJsonObject {
        put("v", ver(NUMBERS))
        put("level", h.level); put("xp", h.xp); put("xpToNextLevel", h.xpForNext - h.xpThisLevel)
        put("hp", h.hp); put("maxHp", h.maxHp); put("missedDays", h.missedDays.size)
        put("stats", buildJsonObject { com.hobbies.tracker.rpg.Stat.entries.forEach { put(it.label.lowercase(), h.stats[it] ?: 0) } })
    }

    private fun streak(h: Hero, day: String, now: Long) = buildJsonObject {
        put("v", ver(STREAK))
        val t = DayWins.tier(h.streak)
        put("days", t.days); put("tier", t.tier.name); put("freezesLeft", h.freezesLeft)
        // First win and combo of the day only while they are on (P5-03a); off = null.
        val on = DayWins.on(h.state.stable, now)
        put("firstWin", if (on) JsonPrimitive(DayWins.firstId(day) in h.state.claimed) else JsonNull)
        put("combo", if (on) JsonPrimitive(listOf(3, 2).firstOrNull { DayWins.comboId(it, day) in h.state.claimed } ?: 0) else JsonNull)
    }

    /** Quest, raid and goal progress; quests name their id (which carries the day) so a reader matches them to the view. */
    private fun progress(h: Hero, st: RpgState, day: String) = buildJsonObject {
        put("v", ver(PROGRESS))
        put("quests", buildJsonArray {
            h.quests.filter { !it.skipped }.forEach { q -> add(buildJsonObject { put("id", q.id); put("key", q.key); put("progress", q.progress); put("target", q.target); put("done", q.done) }) }
        })
        put("raid", buildJsonObject {
            put("id", h.raid.id); put("minutes", h.raid.minutes); put("targetMinutes", h.raid.targetMinutes)
            put("moments", h.raid.moments); put("targetMoments", h.raid.targetMoments); put("endsOn", h.raid.endsOn.toString())
            put("closed", h.raid.closed); put("done", h.raid.done)
        })
        val live = st.stable.goals.filter { it.state != GoalBook.SKIPPED }.map { it.id }.toSet()
        put("goals", buildJsonArray {
            h.goalProgress.filterKeys { it in live }.toSortedMap().forEach { (id, p) -> add(buildJsonObject { put("id", id); put("progress", p.first); put("target", p.second) }) }
        })
    }

    /** The bar the phone shows: its pinned pick if the owner pinned one, else the default. */
    private fun next(h: Hero, pinned: String?): JsonObject? {
        val c = NextReward.pick(NextReward.candidates(h), pinned) ?: return null
        return buildJsonObject { put("v", ver(NEXT)); put("key", c.key); put("emoji", c.emoji); put("line", c.line); put("confidence", c.confidence.name) }
    }

    /**
     * The local part of today's change key (plan §3.3 "Cheap when nothing changed"): every setting [content] reads
     * besides the hero and the title / session rows (which the sync engine hashes itself). Pure; tested input by input.
     */
    fun keyText(freeze: Boolean, pauseDays: String, dayRuleAt: Long, off: Set<Moment>, pinned: String?, unlocked: Set<String>,
                replays: List<String>, zone: ZoneId, day: String): String =
        listOf("freeze=$freeze", "pause=$pauseDays", "rule=$dayRuleAt", "off=${off.map { it.name }.sorted()}", "pin=${pinned.orEmpty()}",
            "unlocked=${unlocked.sorted()}", "replays=${replays.sorted()}", "zone=${zone.id}", "day=$day", "sections=$VERSIONS").joinToString("\n")

    /** The row as written: [content] with this phone's generation, save history and (sent alone) the hero row's rev. */
    fun wrap(content: JsonObject, heroGen: Int, epoch: String?, heroRev: Long?): JsonObject = buildJsonObject {
        put("v", V)
        put("heroGen", heroGen)
        put("epoch", epoch?.let { JsonPrimitive(it) } ?: JsonNull)
        put("heroRev", heroRev?.let { JsonPrimitive(it) } ?: JsonNull)
        put("day", content["day"] ?: JsonNull)
        put("sec", content["sec"] ?: JsonObject(emptyMap()))
    }

    // ------------------------------------------------------------------ readers (plan §3.3 "Reader freshness", R4)

    val SPECS: Map<String, Pair<Int, RowSpec.Spec>> = run {
        val r = RowSpec
        val v = "v" to r.int(1)
        mapOf(
            NUMBERS to r.obj(v, "level" to r.int(0), "xp" to r.int(0), "xpToNextLevel" to r.int(0), "hp" to r.int(0), "maxHp" to r.int(0),
                "missedDays" to r.int(0), "stats" to r.map(r.int(0))),
            STREAK to r.obj(v, "days" to r.int(0), "tier" to r.oneOf(*DayWins.Tier.entries.map { it.name }.toTypedArray()), "freezesLeft" to r.int(0),
                "firstWin" to r.nullable(r.bool), "combo" to r.nullable(r.intOf(0, 2, 3))),
            PROGRESS to r.obj(v,
                "quests" to r.arr(r.obj("id" to r.text, "key" to r.text, "progress" to r.numMin(0.0), "target" to r.numMin(0.0), "done" to r.bool)),
                "raid" to r.obj("id" to r.text, "minutes" to r.int(0), "targetMinutes" to r.int(0), "moments" to r.int(0), "targetMoments" to r.int(0),
                    "endsOn" to r.day, "closed" to r.bool, "done" to r.bool),
                "goals" to r.arr(r.obj("id" to r.text, "progress" to r.numMin(0.0), "target" to r.numMin(0.0)))),
            NEXT to r.obj(v, "key" to r.text, "emoji" to r.text, "line" to r.text,
                "confidence" to r.oneOf(*NextReward.Confidence.entries.map { it.name }.toTypedArray())),
            GM to r.obj(v, "line" to r.text),
        ).mapValues { (k, spec) -> VERSIONS.getValue(k) to spec }
    }

    class Read(val heroGen: Long, val epoch: String?, val heroRev: Long?, val day: String, val sections: Map<String, JsonObject>, val hidden: Set<String>)

    /** Strict reader: null (refused whole) for another version, a missing or extra key, a wrong type, a big number as a number. */
    fun read(e: JsonElement?): Read? {
        val o = e as? JsonObject ?: return null
        if (o.keys != KEYS) return null
        if (!HeroView.numbersSafeFor(o)) return null
        fun whole(k: String) = (o[k] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        if (whole("v") != V.toLong()) return null
        val gen = whole("heroGen")?.takeIf { it >= 0 } ?: return null
        val epoch = when (val ep = o["epoch"]) { is JsonNull -> null; is JsonPrimitive -> if (ep.isString) ep.content else return null; else -> return null }
        val heroRev = when (o["heroRev"]) { is JsonNull -> null; else -> whole("heroRev")?.takeIf { it >= 0 } ?: return null }
        if (!RowSpec.day.ok(o["day"])) return null
        val sec = RowSpec.sections(o["sec"], SPECS) ?: return null
        return Read(gen, epoch, heroRev, (o["day"] as JsonPrimitive).content, sec.shown, sec.hidden)
    }

    /**
     * ChatGPT closeout F04 (P7-06 C1): today's row may leave the phone only when this app's own strict reader takes it whole
     * (every number finite and safe, every section shown, none hidden). Otherwise it is not sent; the hero still is.
     */
    fun sendable(row: JsonObject?): Boolean {
        val r = read(row) ?: return false
        return r.hidden.isEmpty() && r.sections.keys == (row?.get("sec") as? JsonObject)?.keys
    }

    sealed interface Shown {
        /** Fresh and of today's game day. */
        data class Fresh(val row: Read) : Shown
        /** Fresh for this hero, but of another game day: greyed, "from <day>; open Hobbies on your phone to refresh". */
        data class OtherDay(val row: Read) : Shown
        /** Not usable (refused, older than the hero, another generation or history, none): the view's summary is shown. */
        data object No : Shown
    }

    /**
     * The freshness rule: exactly the view's ([HeroView.shown]) plus the day. [heroRev] / [todayRev] are the rows' online
     * `rev`s, [headGen] / [headEpoch] the head's, [gameDay] today's game day as the reader works it out (web: day rules).
     */
    fun shown(heroRev: Long?, todayRev: Long?, today: JsonElement?, headGen: Long, headEpoch: String?, gameDay: String): Shown {
        if (heroRev == null || todayRev == null) return Shown.No
        val r = read(today) ?: return Shown.No
        val fresh = r.heroGen == headGen && r.epoch == headEpoch && (if (r.heroRev != null) r.heroRev == heroRev else todayRev > heroRev)
        return when {
            !fresh -> Shown.No
            r.day == gameDay -> Shown.Fresh(r)
            else -> Shown.OtherDay(r)
        }
    }

    /** The content's fingerprint (what was sent, without generation, history or rev), stable for the same content. */
    fun fingerprint(content: JsonObject): String = sha256(content.toString())

    internal fun sha256(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** The game day as text for a [Read] (for tests and the debug hook). */
    fun dayOf(e: JsonElement?): String? = ((e as? JsonObject)?.get("day") as? JsonPrimitive)?.contentOrNull
}
