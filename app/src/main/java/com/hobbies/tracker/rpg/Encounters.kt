package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.CaughtUp
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Status
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

/**
 * P5-06a (D205–D208, D321): one fight in a title's life, kept apart from the title's status (`stable.encounters`).
 *
 * [id] is derived (D128 kind `enc`): `enc:<item>[:r<k>]:s<ord>`, from stable sources only, so a restore, a second rollout
 * or a second phone always reach the same id. Segment 1 IS the title's existing boss run (same HP, same `drop:` ids);
 * segments 2+ (a new season, D208) have their own boss run under `<item>[:r<k>]:s<ord>` and their own drop ids
 * `drop:<item>[:r<k>]:s<ord>:<n>`. A WON encounter is never reopened, re-scored or removed (fix forward, D172/D207).
 */
@Serializable
data class Encounter(
    val id: String,
    val item: Long,
    val run: Int = 1,
    val ord: Int = 1,
    /** [Encounters.WHOLE] (finite works: its win is today's `kill:`) or [Encounters.SEGMENT] (a catch-up fight). */
    val scope: String = Encounters.WHOLE,
    /** Where the fight starts / ends, in the title's own units (chapters or episodes); [to] null while open-ended. */
    val from: Double = 0.0,
    val to: Double? = null,
    val state: String = Encounters.ACTIVE,
    val wonAt: Long = 0,
    /** FINISH (the true finish) or CATCH_UP; "" while active. */
    val cause: String = "",
    /** Media type × size, fixed when won ("MANGA:5"); [tier] 1–5. */
    val family: String = "",
    val tier: Int = 0,
    /** The moment it was fought in (for mastery: the hero stat of that moment). */
    val moment: String = "",
    /** The locked stage plan (G16): a stage every [stagePct] % (15 or 10); 0 = no plan yet (length unknown). */
    val stagePct: Int = 0,
    /** Seasons out when the fight was opened (raised at its win); a new segment needs more than this. */
    val seasons: Int = 0,
    /** The drops this fight had reached when the next segment opened (-1 = not frozen). Its later drops never pay. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val frozenDrops: Int = -1,
    /** Made by the rollout from history (a finish before activation, or a title already caught up): pays nothing. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val legacy: Boolean = false,
    /**
     * Segments 2+: the fight's size in episodes, fixed when it opens (review F2): the episodes announced for the rest of the
     * show, else the average earlier season, at least what had aired. Its run's denominator is never below this, so a new
     * season's first aired episode can't pay all ten drops at once.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val size: Double = 0.0,
    val boss: EncounterBoss = EncounterBoss(),
    val rule: Int = Encounters.RULE,
    val at: Long = 0,
)

/** Who the boss is (D206). P5-06a makes ORIGINAL creatures only, locally (no AI, no money); REAL bosses come with P5-07. */
@Serializable
data class EncounterBoss(
    val name: String = "",
    val kind: String = "",
    val lore: String = "",
    val source: String = Encounters.ORIGINAL,
    val spoilerSafe: Boolean = true,
)

/** One family's record (display only): victories, the earned family title and the mastery stat. */
data class FamilyRecord(val family: String, val label: String, val wins: Int, val earlier: Int, val title: String?, val next: Int?, val stat: Stat?)

/** Pure rules for encounters (unit-tested). Switched on only when `stable.encountersFrom` is stamped (P5-06b activation). */
object Encounters {
    const val RULE = 1
    const val WHOLE = "WHOLE"
    const val SEGMENT = "SEGMENT"
    const val ACTIVE = "ACTIVE"
    const val WON = "WON"
    const val ARCHIVED = "ARCHIVED"
    const val FINISH = "FINISH"
    const val CATCH_UP = "CATCH_UP"
    const val ORIGINAL = "ORIGINAL"
    const val REAL = "REAL"
    const val STAGE = "stage"
    /** P5-06b (D209): the reward event kind of a catch-up win (ledger class VICTORY). */
    const val WIN_KIND = "win"
    /** Family title steps (victories). */
    val TITLE_STEPS = listOf(1, 5, 10, 25, 50)
    private val TITLE_WORDS = listOf("Hunter", "Slayer", "Bane", "Scourge", "Legend")

    /**
     * Whether encounters are on. ChatGPT closeout F01: once the first fight exists they stay on whatever the clock says
     * (a clock set back before the activation never lifts a frozen cap or brings back a hidden fight's drops); only the very
     * first round waits for [StableRewards.encountersFrom].
     */
    fun on(sr: StableRewards, now: Long): Boolean = sr.encountersFrom > 0 && (sr.encountersFrom <= now || sr.encounters.isNotEmpty())

    /**
     * P5-06b ChatGPT closeout F03: the store's switch-on step. [copiedFor] = the save the checked safety copy was made of
     * (null = no copy); a restore or an online hero replacement since then ([MarkGuard.still] fails) switches nothing on.
     */
    fun switchOn(st: RpgState, now: Long, copiedFor: MarkGuard.Token?, guard: MarkGuard): RpgState =
        if (copiedFor != null && guard.still(copiedFor)) activate(st, now) else st

    /**
     * P5-06b (D209): switch boss fights on: stamp `encountersFrom` once, only on a hero already on the reward rules (a hero
     * still on stable version 0 is migrated by the round first). A stamp is never moved; the caller has made the checked
     * safety copy of this save.
     */
    fun activate(st: RpgState, now: Long): RpgState =
        if (st.stable.encountersFrom > 0 || st.stable.version < Stable.VERSION || st.heroClass == null) st
        else st.copy(stable = st.stable.copy(encountersFrom = now))

    // ------------------------------------------------------------------ checks (ChatGPT closeout F03) and merge (F02)

    private val STATES = setOf(ACTIVE, WON, ARCHIVED)
    private val CAUSES = setOf("", FINISH, CATCH_UP)

    /**
     * The first problem in the saved fights, or null. Every restore and every online copy is checked with it before anything
     * on the phone changes: a damaged or hand-made fight list refuses the whole file (F03).
     */
    fun problem(sr: StableRewards): String? {
        if (sr.encountersFrom < 0) return "an invalid start time"
        if (sr.encounters.isNotEmpty() && sr.encountersFrom <= 0) return "fights without a start time"
        val seen = HashSet<String>()
        for ((key, list) in sr.encounters) {
            val item = key.toLongOrNull()?.takeIf { it > 0 } ?: return "a fight list for an invalid title number"
            val pairs = HashSet<Pair<Int, Int>>()
            for (e in list) {
                if (!seen.add(e.id)) return "the same fight twice"
                if (e.item != item) return "a fight under the wrong title"
                if (e.run < 1 || e.ord < 1 || e.ord > 999 || e.run > 999) return "a fight with an invalid number"
                if (e.id != id(e.item, e.run, e.ord)) return "a fight whose id doesn't match it"
                if (!pairs.add(e.run to e.ord)) return "the same fight twice"
                if (e.state !in STATES || e.cause !in CAUSES || (e.scope != WHOLE && e.scope != SEGMENT)) return "a fight in an unknown state"
                if (e.state == ACTIVE && (e.cause.isNotEmpty() || e.frozenDrops >= 0)) return "an open fight marked as won or frozen"
                if (e.state != ACTIVE && e.cause.isEmpty()) return "a won fight without a cause"
                if (e.rule < 1 || e.rule > RULE) return "a fight from a newer version of Hobbies"
                if (e.frozenDrops < -1 || e.frozenDrops > 9) return "a fight with an invalid frozen cap"
                if (e.stagePct != 0 && e.stagePct != 10 && e.stagePct != 15) return "a fight with an invalid stage plan"
                if (e.tier < 0 || e.tier > 5 || e.seasons < 0) return "a fight with an invalid size"
                if (!e.from.isFinite() || e.from < 0 || !e.size.isFinite() || e.size < 0 || e.to?.let { !it.isFinite() || it < 0 } == true) return "a fight with an invalid range"
                if (e.ord >= 2 && (e.scope != SEGMENT || e.size < 1.0)) return "a new-season fight without a size"
                if (e.boss.source != ORIGINAL && e.boss.source != REAL) return "a fight with an unknown boss"
                // P5-06b ChatGPT closeout F04: a won fight carries the size it pays at, and a paid catch-up win its range.
                if (e.state != ACTIVE) {
                    if (e.tier !in 1..5 || e.family != (MediaType.entries.firstOrNull { it.name == e.family.substringBefore(':') }?.let { family(it, e.tier) } ?: "?"))
                        return "a won fight without a valid size"
                    if (e.cause == CATCH_UP && !e.legacy && (e.scope != SEGMENT || e.wonAt <= 0 || e.to == null || e.to < e.from))
                        return "a won fight with an invalid range"
                }
            }
            // Every fight but a run's latest is closed; a frozen cap only on a fight that has a next one.
            list.groupBy { it.run }.forEach { (_, l) ->
                val ords = l.map { it.ord }.sorted()
                if (ords != (1..ords.size).toList()) return "a fight missing in a title's list"
                val last = ords.last()
                if (l.any { it.ord < last && it.state == ACTIVE }) return "an earlier fight still open"
                if (l.any { it.ord == last && it.frozenDrops >= 0 }) return "a frozen cap on a title's latest fight"
            }
        }
        return null
    }

    private fun rank(e: Encounter): Int = (if (e.state == ACTIVE) 0 else 2) + (if (e.frozenDrops >= 0) 1 else 0)

    /**
     * ChatGPT closeout F02: the fights after an online merge. The phone's own stable record stays the base, but fights,
     * the activation time and new-season boss runs only the other copy has are kept (union by id); where both have a fight,
     * the further one wins (won over open, frozen over not, the higher frozen cap: drops reached are never taken back, and
     * claims are unioned, so nothing pays twice). A damaged other copy is ignored.
     */
    fun forMerge(local: StableRewards, remote: StableRewards): StableRewards {
        if (remote.encounters.isEmpty() && remote.encountersFrom <= 0) return local
        if (problem(remote) != null) return local
        val keys = local.encounters.keys + remote.encounters.keys
        val book = keys.associateWith { k ->
            val mine = local.encounters[k].orEmpty().associateBy { it.id }
            val theirs = remote.encounters[k].orEmpty().associateBy { it.id }
            (mine.keys + theirs.keys).map { id ->
                val a = mine[id]; val b = theirs[id]
                when {
                    a == null -> b!!
                    b == null -> a
                    rank(b) > rank(a) -> b
                    rank(b) == rank(a) && b.frozenDrops > a.frozenDrops -> b
                    else -> a
                }
            }.sortedWith(compareBy({ it.run }, { it.ord }))
        }.filterValues { it.isNotEmpty() }
        val bosses = local.bosses.toMutableMap()
        book.values.flatten().filter { it.ord >= 2 }.forEach { e ->
            val k = runKey(e.item, e.run, e.ord)
            if (bosses[k] == null) remote.bosses[k]?.let { bosses[k] = it }
        }
        // P5-06b ChatGPT closeout F01: the phone's own stamp is never moved by a merge (the stamp decides which wins pay);
        // the other copy's stamp is taken only when this phone has none yet.
        val from = if (local.encountersFrom > 0) local.encountersFrom else remote.encountersFrom.coerceAtLeast(0L)
        val merged = local.copy(encounters = book, encountersFrom = from, bosses = bosses)
        return if (problem(merged) == null) merged else local
    }

    // ------------------------------------------------------------------ ids

    private fun runPart(run: Int): Array<Any> = if (run <= 1) emptyArray() else arrayOf("r$run")
    fun id(item: Long, run: Int, ord: Int): String = Ids.derived("enc", item, *runPart(run), "s$ord")
    fun winId(e: Encounter): String = e.id + ":win"
    /** A stage id (I04 producer, entitlement only; pays nothing): `stage:<item>[:r<k>]:s<ord>:<n>`. */
    fun stageId(e: Encounter, n: Int): String = Ids.derived(STAGE, e.item, *runPart(e.run), "s${e.ord}", n)
    /** The boss-run key of segment [ord] (segment 1 = the title's own run key, unchanged). */
    fun runKey(item: Long, run: Int, ord: Int): String = if (ord <= 1) Runs.key(item, run) else Runs.key(item, run) + ":s$ord"

    // ------------------------------------------------------------------ title facts

    private fun lazyShelf(i: Item) = i.status == Status.ON_HOLD && (i.place == Place.SOMEDAY || i.place == Place.ABANDONED || i.place.name.startsWith("ARCHIVED"))

    /** A series or anime whose seasons are known (only these get new segments, D208 "Only new seasons"). */
    fun seasonal(i: Item): Boolean = (i.type == MediaType.SERIES || i.type == MediaType.ANIME) && seasonsOut(i) > 0

    fun seasonsOut(i: Item): Int {
        if (i.type != MediaType.SERIES && i.type != MediaType.ANIME) return 0
        i.length?.episodes?.takeIf { l -> l.isNotEmpty() && l.all { it > 0 } }?.let { return it.size }
        return i.seasonCounts.takeIf { c -> c.isNotEmpty() && c.all { it > 0 } }?.size ?: 0
    }

    /** Whether the title's length is known well enough for a % and a stage plan (G16: unknown = no % and no stages). */
    fun lengthKnown(i: Item): Boolean = when (i.type) {
        MediaType.EBOOK -> true
        MediaType.GAME -> i.percent > 0 || i.length?.isSet == true
        MediaType.MANGA -> (i.totalChapters ?: 0) > 0 || (i.length?.chapters ?: 0) > 0 || i.length?.isManual == true
        MediaType.AUDIOBOOK -> (i.totalMinutes ?: 0) > 0 || (i.totalChapters ?: 0) > 0 || i.length?.isManual == true
        MediaType.ANIME, MediaType.SERIES -> CaughtUp.outNow(i) != null || i.length?.isManual == true
    }

    /** Provisional stage step (the "long" threshold is part of the D209 numbers card): tier 4–5 = every 10 %, else 15 %. */
    fun stagePlan(i: Item, tier: Int): Int = if (!lengthKnown(i)) 0 else if (tier >= 4) 10 else 15

    fun family(type: MediaType, tier: Int) = "${type.name}:${tier.coerceIn(1, 5)}"

    fun familyLabel(f: String): String {
        val type = runCatching { MediaType.valueOf(f.substringBefore(':')) }.getOrNull()
        val tier = f.substringAfter(':').toIntOrNull()?.coerceIn(1, 5) ?: 1
        return "${type?.label ?: "Title"} · ${Rpg.tierNames[tier - 1]}"
    }

    /** The hero stat a family is mastered with (the stat of the moment it was fought in; display only, no new XP). */
    fun statOf(moment: String): Stat? = Moment.entries.firstOrNull { it.name == moment }?.let { Stat.of(it) }

    // ------------------------------------------------------------------ boss identity (ORIGINAL, local)

    private val CREATURES = mapOf(
        MediaType.MANGA to listOf("Ink Wyrm", "Paper Oni", "Brushstroke Kitsune", "Scroll Golem"),
        MediaType.ANIME to listOf("Neon Tengu", "Frame Phantom", "Cel Dragon", "Starlit Kappa"),
        MediaType.SERIES to listOf("Cliffhanger Hydra", "Reel Wraith", "Twilight Chimera", "Season Basilisk"),
        MediaType.AUDIOBOOK to listOf("Echo Sphinx", "Whispering Owlbear", "Murmur Leviathan", "Chorus Gryphon"),
        MediaType.EBOOK to listOf("Glyph Serpent", "Page Revenant", "Margin Imp", "Lantern Golem"),
        MediaType.GAME to listOf("Pixel Behemoth", "Save-Point Warden", "Respawn Wraith", "Boss-Rush Minotaur"),
    )

    /** An original creature inspired by the title's kind of story; never a character from the work (spoiler-safe). */
    fun originalBoss(i: Item, encId: String, tier: Int): EncounterBoss {
        val list = CREATURES[i.type] ?: CREATURES.getValue(MediaType.MANGA)
        val k = Math.floorMod(encId.hashCode(), list.size)
        val name = list[k]
        val size = Rpg.tierNames[(tier.coerceIn(1, 5)) - 1]
        return EncounterBoss(name = "$name of ${Rpg.shortTitle(i.title)}", kind = name, lore = "A $size-sized ${name.lowercase()} that feeds on unfinished stories.")
    }

    // ------------------------------------------------------------------ the round

    /**
     * Brings the encounters up to date (idempotent; same inputs, same result). [items] are the titles as their current run's
     * boss sees them ([Runs.view]). [reached] = the drops a fight's boss has reached now (to freeze it when the next segment
     * opens). [tierOf] = the title's boss tier now. Nothing here pays: the encounter bundle is the D209 numbers card.
     *
     * Rollout (FQ04): legacy encounters come only from saved records (`runs`, `bosses`, `tiers`), never from live counts:
     * every finished run before [StableRewards.encountersFrom] gets one ARCHIVED legacy WHOLE encounter; a title first seen
     * already caught up gets its segment 1 as a WON legacy fight (no win); Someday / abandoned / archived titles get theirs
     * lazily when they are resumed.
     */
    fun advance(sr: StableRewards, items: List<Item>, now: Long, reached: (Encounter) -> Int, tierOf: (Item) -> Int): StableRewards {
        if (!on(sr, now)) return sr
        val from = sr.encountersFrom
        val book = sr.encounters.toMutableMap()
        val bosses = sr.bosses.toMutableMap()
        // Legacy finished runs (records only; a title deleted since keeps its history, D69).
        for ((key, tr) in sr.runs) {
            val itemId = key.toLongOrNull()?.takeIf { it > 0 } ?: continue
            tr.records.filter { !it.withdrawn && it.run >= 1 }.groupBy { it.run }.toSortedMap().forEach { (run, recs) ->
                val first = recs.minByOrNull { it.finishedAt } ?: return@forEach
                if (first.finishedAt >= from) return@forEach
                val list = book[key].orEmpty()
                if (list.any { it.run == run }) return@forEach
                val tier = (sr.tiers[Runs.key(itemId, run)] ?: 1).coerceIn(1, 5)
                book[key] = (list + Encounter(
                    id = id(itemId, run, 1), item = itemId, run = run, ord = 1, state = ARCHIVED, wonAt = first.finishedAt, cause = FINISH,
                    family = family(first.type, tier), tier = tier, moment = first.moment.name, legacy = true, at = now,
                )).sortedWith(compareBy({ it.run }, { it.ord }))
            }
        }
        for (i in items) {
            val key = i.id.toString()
            val tr = sr.runs[key]
            val run = tr?.run ?: 1
            val list = book[key].orEmpty()
            val mine = list.filter { it.run == run }.sortedBy { it.ord }
            val tier = tierOf(i).coerceIn(1, 5)
            if (mine.isEmpty()) {
                if (lazyShelf(i)) continue
                val eid = id(i.id, run, 1)
                val base = Encounter(
                    id = eid, item = i.id, run = run, ord = 1, scope = if (CaughtUp.ongoing(i)) SEGMENT else WHOLE,
                    moment = i.moment.name, stagePct = stagePlan(i, tier), seasons = seasonsOut(i), boss = originalBoss(i, eid, tier), at = now,
                )
                val e = when {
                    // Already caught up the first time it is seen: a past fight, no win (nothing paid for the past).
                    i.place == Place.CAUGHT_UP -> base.copy(state = WON, cause = CATCH_UP, wonAt = now, legacy = true, scope = SEGMENT,
                        to = CaughtUp.done(i)?.toDouble(), family = family(i.type, tier), tier = tier)
                    // Finished without ever having an encounter (added and finished at once, or finished before a replay began).
                    // Review F4: without a live record the title's own finish date decides (unknown = before activation = legacy).
                    i.status == Status.FINISHED -> (tr?.latest?.takeIf { it.run == run }?.finishedAt ?: i.finishedAt ?: 0L).let { at ->
                        base.copy(state = WON, cause = FINISH, wonAt = at, family = family(i.type, tier), tier = tier, legacy = at < from) }
                    else -> base
                }
                book[key] = (list + e).sortedWith(compareBy({ it.run }, { it.ord }))
                continue
            }
            var cur = mine.last()
            val done = CaughtUp.done(i)?.toDouble()
            val out = CaughtUp.outNow(i)?.toDouble()
            when {
                cur.state == ACTIVE && i.status == Status.FINISHED -> {
                    // The true finish: the open fight is won (FINISH). Its pay is today's `kill:` (finite) / the D209 bundle later.
                    val at = tr?.latest?.takeIf { it.run == run }?.finishedAt ?: now
                    cur = cur.copy(state = WON, cause = FINISH, wonAt = at, to = cur.to ?: done, family = family(i.type, tier), tier = tier)
                }
                // A catch-up win (D207): on the Caught up shelf of a title still running, at (or past) everything that is out.
                // P5-06b (closeout low): never dated before the activation, so a clock set back never skips its pay or chapter.
                // ChatGPT closeout F02: only progress made after the switch-on wins (the title's own last activity), so a
                // titles-only restore of an older backup (the hero kept) or an older online copy never wins a fight with
                // caught-up progress from the past. Such a fight simply stays open until new progress catches it up.
                // Closeout verification A-1: measured from when THIS fight opened too, so a titles-only restore of a backup made
                // after the switch-on can't win a later fight with that earlier progress. A-2: never a win below the fight's
                // own start (a lowered count), so every win the app writes keeps a valid range (`problem`).
                cur.state == ACTIVE && i.place == Place.CAUGHT_UP && CaughtUp.ongoing(i) && done != null && out != null && done >= out &&
                    done >= cur.from && (i.lastActivityAt ?: 0L) >= maxOf(from, cur.at) ->
                    cur = cur.copy(state = WON, cause = CATCH_UP, wonAt = maxOf(now, from), scope = SEGMENT, to = done, seasons = maxOf(cur.seasons, seasonsOut(i)),
                        family = family(i.type, tier), tier = tier)
                // D208: a new season opens the next fight (seasonal titles only; never revives a won one).
                cur.state == WON && cur.scope == SEGMENT && i.status != Status.FINISHED && seasonal(i) && seasonsOut(i) > cur.seasons &&
                    done != null && out != null && out > done -> {
                    val frozen = cur.copy(frozenDrops = if (cur.frozenDrops >= 0) cur.frozenDrops else reached(cur).coerceIn(0, 9))
                    val ord = cur.ord + 1
                    val eid = id(i.id, run, ord)
                    val size = segSize(i, done, out)
                    bosses[runKey(i.id, run, ord)] = BossRun(Rpg.maxHpOfMinutes(size * Rpg.minutesPerUnit(i)), SEG, size, 0.0)
                    val next = Encounter(id = eid, item = i.id, run = run, ord = ord, scope = SEGMENT, from = done, size = size, moment = i.moment.name,
                        stagePct = stagePlan(i, tier), seasons = seasonsOut(i), boss = originalBoss(i, eid, tier), at = now)
                    book[key] = (list.filter { it.id != cur.id } + frozen + next).sortedWith(compareBy({ it.run }, { it.ord }))
                    continue
                }
            }
            if (cur.stagePct == 0 && cur.state == ACTIVE && lengthKnown(i)) cur = cur.copy(stagePct = stagePlan(i, tier))
            if (cur != mine.last()) book[key] = list.map { if (it.id == cur.id) cur else it }
        }
        return sr.copy(encounters = book, bosses = bosses)
    }

    /** Review F2: a new fight's size: announced episodes left, else the average earlier season; never below what aired. */
    fun segSize(i: Item, done: Double, out: Double): Double {
        val aired = i.length?.episodes?.takeIf { l -> l.isNotEmpty() && l.all { it > 0 } } ?: i.seasonCounts
        val earlier = aired.dropLast(1)
        val avg = if (earlier.isEmpty()) 0.0 else earlier.sum().toDouble() / earlier.size
        val planned = i.length?.planned?.takeIf { it > out }?.let { it - done } ?: 0.0
        return maxOf(out - done, if (planned > 0) planned else avg, 1.0)
    }

    /** The unit of segment runs (chapters or episodes from the segment's start). */
    const val SEG = "seg"

    /** Segment 2+ boss runs follow new releases with the same anchoring as every boss (D64): HP never comes back. */
    fun advanceSegRuns(sr: StableRewards, items: List<Item>, now: Long): StableRewards {
        if (!on(sr, now)) return sr
        val bosses = sr.bosses.toMutableMap()
        for (i in items) {
            if (i.status != Status.ACTIVE) continue
            val run = sr.runs[i.id.toString()]?.run ?: 1
            val e = latest(sr, i.id, run) ?: continue
            if (e.ord <= 1) continue
            val k = runKey(i.id, run, e.ord)
            val r = bosses[k] ?: continue
            val done = CaughtUp.done(i)?.toDouble() ?: continue
            val out = CaughtUp.outNow(i)?.toDouble() ?: continue
            val pt = Rpg.Parts(SEG, (done - e.from).coerceAtLeast(0.0), maxOf(out - e.from, e.size, 1.0))
            bosses[k] = if (kotlin.math.abs(r.den - pt.den) < 1e-6) (if (r.p != pt.p) r.copy(p = pt.p) else r) else Rpg.reanchor(r, pt, pt.p)
        }
        return sr.copy(bosses = bosses)
    }

    fun latest(sr: StableRewards, item: Long, run: Int): Encounter? =
        sr.encounters[item.toString()]?.filter { it.run == run }?.maxByOrNull { it.ord }

    /** The boss of a segment 2+ fight, or null when it has no run yet. */
    fun segmentBoss(i: Item, e: Encounter, run: BossRun?, tier: Int): Boss? {
        run ?: return null
        val finished = i.status == Status.FINISHED
        val p = ((CaughtUp.done(i)?.toDouble() ?: (e.from + run.p)) - e.from).coerceAtLeast(0.0)
        val d = if (finished) 1f else run.damage(p).toFloat()
        // ChatGPT closeout F05: a frozen fight owes exactly the drops it had reached (a later correction never takes them back).
        val drops = if (e.frozenDrops >= 0) e.frozenDrops else (d * 10).toInt().coerceAtMost(9)
        return Boss(i, run.maxHp, (run.maxHp * (1 - d)).toInt(), d, tier, drops, finished, e.run, e.ord,
            if (e.frozenDrops >= 0) e.frozenDrops else 9)
    }

    /** The stage a fight has reached (0 = none yet), and how many its plan has; (0, 0) without a plan. */
    fun stage(e: Encounter, fraction: Float): Pair<Int, Int> {
        if (e.stagePct <= 0) return 0 to 0
        val total = (100 + e.stagePct - 1) / e.stagePct
        val reached = if (e.state != ACTIVE) total else ((fraction * 100).toInt() / e.stagePct).coerceIn(0, total)
        return reached to total
    }

    // ------------------------------------------------------------------ families (display only, no number bonus)

    fun families(sr: StableRewards): List<FamilyRecord> {
        val won = sr.encounters.values.flatten().filter { (it.state == WON || it.state == ARCHIVED) && it.family.isNotEmpty() }
        return won.groupBy { it.family }.map { (f, l) ->
            val wins = l.size
            val step = TITLE_STEPS.indexOfLast { wins >= it }
            FamilyRecord(
                family = f, label = familyLabel(f), wins = wins, earlier = l.count { it.legacy },
                title = if (step >= 0) "${TITLE_WORDS[step]} of ${familyLabel(f)}" else null,
                next = TITLE_STEPS.firstOrNull { it > wins },
                stat = l.groupingBy { it.moment }.eachCount().maxByOrNull { it.value }?.key?.let(::statOf),
            )
        }.sortedWith(compareByDescending<FamilyRecord> { it.wins }.thenBy { it.family })
    }

    /** Family titles the hero has earned (ids `fam:<TYPE>-<tier>:<step>`), for the Hero's title list. */
    fun titles(sr: StableRewards): List<Title> = families(sr).flatMap { r ->
        TITLE_STEPS.withIndex().filter { r.wins >= it.value }.map { (k, n) ->
            Title("fam:${r.family.replace(':', '-')}:$n", "${TITLE_WORDS[k]} of ${r.label}", "Win $n ${r.label} fight${if (n == 1) "" else "s"}")
        }
    }

    /**
     * P5-06b (D209 "Same as a boss kill"): the catch-up wins that pay. A win pays like defeating a boss of its size
     * (gold 100 × tier, 3 shards + the LOOT perk, a kill chest), once per `enc:…:win` id, never reduced by a cap. Only
     * wins of this app's own fights after the activation pay ([StableRewards.encountersFrom] is the numbers' from-stamp,
     * rule 5): legacy fights, true finishes (they pay today's `kill:`) and anything before it pay nothing.
     */
    fun paidWins(sr: StableRewards): List<Encounter> =
        if (sr.encountersFrom <= 0) emptyList()
        else sr.encounters.values.flatten().filter {
            it.state == WON && it.cause == CATCH_UP && !it.legacy && it.wonAt >= sr.encountersFrom && it.tier in 1..5
        }.sortedBy { it.id }

    /** Catch-up wins after [from]: the story triggers they create (I04 producer; the chapter itself is P6-02). */
    fun storyWins(sr: StableRewards): List<Encounter> =
        if (sr.encountersFrom <= 0) emptyList()
        else sr.encounters.values.flatten().filter { it.state == WON && it.cause == CATCH_UP && !it.legacy && it.wonAt >= sr.encountersFrom }
}
