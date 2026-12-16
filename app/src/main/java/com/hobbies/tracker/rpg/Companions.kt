package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Status
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

/**
 * P5-08a (D216): one form a companion reached. [id] = `cfm:<item>:<form>` (D322; the design's `evo:` is already the wardrobe's entitlement prefix), keyed per title (never per run), so a replay,
 * restore or second round never reaches (or plays) the same form twice. An evolution pays no currency (C05): it is an art
 * entitlement (the job key for P5-08b's paid pieces) and a local clip.
 */
@Serializable
data class CompanionEvo(
    val id: String,
    val form: Int,
    val at: Long,
    /** Reached before (or at) the companion's birth or the rollout: no clip, no reward, no extra picture job beyond its form. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val base: Boolean = false,
    /** The local evolution clip was shown (or skipped). Only a non-base evolution ever waits for its clip. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val shown: Boolean = false,
    /** P5-08b: the picture library asset of this form's pieces; null = the free local creature (D221). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val asset: String? = null,
)

/**
 * P5-09 (D218): one lifecycle event, `cml:<item>:<n>` with n = 1, 2, 3… in order: [kind] "fell" (only after the owner
 * confirmed Abandon on the phone) or "revived" (the title was resumed). A fall resumed inside the Undo window is marked
 * [undone] instead (no memorial). Events are never removed; the field exists since P5-08a so P5-09 adds no save field.
 */
@Serializable
data class CompanionLife(
    val id: String,
    val kind: String,
    val at: Long,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val undone: Boolean = false,
)

/**
 * P5-08a (D215, D217, D222, D314): a title's one companion, for all its runs. Stored in the hero file (`stable.companions`,
 * key = the item id as text); the phone is its only writer (rule 6). Display only: a companion changes no number (C05).
 */
@Serializable
data class CompanionRec(
    /** `cmp:<item>` (derived D128 kind `cmp`): one per title, so restore, replay or a second device never make a second one. */
    val id: String,
    val item: Long,
    val born: Long,
    /** The rig template ([BodyPlan] name). An unknown name (a newer app's template) draws as four-legged. */
    val plan: String,
    /** The trait seed: markings and palette ([CompanionRig.look]); the same in every form (identity). */
    val seed: Long,
    val name: String,
    /** The media type the traits come from (spoiler-safe prompt input for P5-08b, D223: title name + genre only). */
    val type: String,
    /** Identity version: bumped only if a later batch must redraw the identity; every form shares it. */
    val idv: Int = 1,
    /** Highest form reached (0 = start). Never goes down. */
    val form: Int = 0,
    /** Forms in all (D222: 4: start, 33 %, 66 %, final only at a true finish). */
    val forms: Int = Companions.FORMS,
    /** Every form reached, oldest first (form 0..[form], one each). */
    val evos: List<CompanionEvo> = emptyList(),
    /** The title was finished before the rollout: a free local creature in the sanctuary (D221 A). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val legacy: Boolean = false,
    /** P5-09: lifecycle events. Empty in P5-08a. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val life: List<CompanionLife> = emptyList(),
)

/**
 * P5-08a: the companions' rules. Pure (no Android), so every rule is unit-tested.
 *
 * - Rollout ([activate], after the caller's checked safety copy): every started title gets its companion at the form its
 *   progress has reached, every form up to it marked baseline (no clip, no reward, no burst of jobs); titles finished
 *   before the rollout get theirs in the final form as a free local creature (D221 A).
 * - Each round ([advance]): a newly started title gets its companion (forms reached at birth are baseline too); a
 *   companion whose title progressed past a threshold reaches the next form (one `cfm:` per form, its clip waiting).
 * - A form once reached stays (an Undo, a replay or an undone finish never takes it back). The final form only at a true
 *   FINISH; Caught up is not a finish (G16), so it stops at the 66 % form.
 * - Nothing here pays, takes or changes any number; claims, gold and XP never read it.
 */
object Companions {
    const val FORMS = 4
    const val NAME_MAX = 24
    /** Hobbies Test hook + UI: how many companions stand around the hero at once; the rest rotate in (D217). */
    const val ON_SCREEN = 3
    /** How long each rotation group stays, in scene seconds. */
    const val ROTATE_S = 20f

    fun active(sr: StableRewards) = sr.companionsFrom > 0
    fun id(item: Long): String = Ids.derived("cmp", item)
    fun evoId(item: Long, form: Int): String = Ids.derived("cfm", item, form)

    /** Whether a title has been started (so it gets a companion). Someday, abandoned and archived titles get none (yet). */
    fun started(i: Item): Boolean = when (i.place) {
        Place.NOW, Place.PAUSED, Place.CAUGHT_UP, Place.FINISHED -> true
        Place.UP_NEXT -> i.startedAt != null
        else -> false
    }

    /** The form [i] has reached by progress now ([progress] = the current run's share, 0..1). Final only when finished. */
    fun formNow(i: Item, progress: Float): Int =
        CompanionRig.formAt(if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f, FORMS, i.status == Status.FINISHED)

    /** A stable creature for (hero seed, title): the same companion if it is ever made again (a restore of an older save). */
    fun seedOf(heroSeed: Long, item: Long): Long {
        var x = heroSeed xor (item * -0x61c8864680b583ebL)
        x = (x xor (x ushr 33)) * -0xae502812aa7333L
        return x xor (x ushr 33)
    }

    fun planOf(seed: Long): BodyPlan = BodyPlan.entries[Math.floorMod(seed ushr 7, BodyPlan.entries.size.toLong()).toInt()]
    fun plan(c: CompanionRec): BodyPlan = BodyPlan.entries.firstOrNull { it.name == c.plan } ?: BodyPlan.QUAD

    private val NAMES = mapOf(
        BodyPlan.QUAD to listOf("Ember", "Moss", "Pebble", "Cinder", "Thistle", "Bramble", "Soot", "Juniper", "Flint", "Clover", "Ash", "Rowan"),
        BodyPlan.BIRD to listOf("Wren", "Quill", "Lark", "Sable", "Piper", "Kestrel", "Ivy", "Skye", "Finch", "Plume", "Echo", "Nova"),
    )

    fun nameOf(plan: BodyPlan, seed: Long): String { val l = NAMES.getValue(plan); return l[Math.floorMod(seed ushr 13, l.size.toLong()).toInt()] }

    /** A new companion for [i], born [now] at form [form] (all forms up to it baseline). */
    fun born(i: Item, heroSeed: Long, form: Int, now: Long, legacy: Boolean = false): CompanionRec {
        val seed = seedOf(heroSeed, i.id)
        val plan = planOf(seed)
        val f = form.coerceIn(0, FORMS - 1)
        return CompanionRec(
            id = id(i.id), item = i.id, born = now, plan = plan.name, seed = seed, name = nameOf(plan, seed), type = i.type.name,
            form = f, evos = (0..f).map { CompanionEvo(evoId(i.id, it), it, now, base = true) }, legacy = legacy,
        )
    }

    /**
     * The rollout (once, after the caller's checked safety copy): stamps `companionsFrom` and gives every started title its
     * companion at its current form, everything baseline. Again: nothing. [progress] = the current run's share of a title.
     */
    fun activate(sr: StableRewards, items: List<Item>, heroSeed: Long, now: Long, progress: (Item) -> Float): StableRewards {
        if (active(sr)) return sr
        val book = sr.companions.toMutableMap()
        for (i in items) {
            if (i.id <= 0 || !started(i) || book.containsKey(i.id.toString())) continue
            book[i.id.toString()] = born(i, heroSeed, formNow(i, progress(i)), now, legacy = i.status == Status.FINISHED)
        }
        return sr.copy(companions = book, companionsFrom = now)
    }

    /**
     * Each reward round after the rollout (idempotent: the same inputs give the same result). New started titles get their
     * companion (baseline), and a companion whose title reached a further form gets it, one `cfm:` each, clip waiting.
     */
    fun advance(sr: StableRewards, items: List<Item>, heroSeed: Long, now: Long, progress: (Item) -> Float): StableRewards {
        if (!active(sr)) return sr
        var changed = false
        val book = sr.companions.toMutableMap()
        for (i in items) {
            if (i.id <= 0) continue
            val key = i.id.toString()
            val c = book[key]
            if (c == null) {
                if (!started(i)) continue
                book[key] = born(i, heroSeed, formNow(i, progress(i)), now); changed = true
                continue
            }
            val target = formNow(i, progress(i)).coerceAtMost(c.forms - 1)
            if (target <= c.form) continue
            // Verification r1 H1: a clock set back never stamps a form before the birth or an earlier form.
            val at = maxOf(now, c.born, c.evos.maxOfOrNull { it.at } ?: c.born)
            val added = (c.form + 1..target).map { CompanionEvo(evoId(i.id, it), it, at) }
            book[key] = c.copy(form = target, evos = c.evos + added); changed = true
        }
        return if (changed) sr.copy(companions = book) else sr
    }

    /**
     * The companions' part of a reward round: the rollout (only with [copyOk], once) and new companions / forms after it.
     * A stable record not migrated yet (version 0) waits (progress reads the stable runs).
     */
    fun round(x: RpgState, items: List<Item>, now: Long, copyOk: Boolean, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), settle: Boolean = true): RpgState {
        val sr = x.stable
        if (sr.version <= 0) return x
        val runs = sr.runs
        val progress = { i: Item -> Rpg.fraction(Runs.view(i, runs[i.id.toString()])) }
        var n = when {
            // ChatGPT F03: [settle] is false when a fall was written after this round read [items] (a later round judges it).
            active(sr) -> advance(sr, items, x.seed, now, progress).let { if (settle) settleLife(it, items, now) else it }
            copyOk -> activate(sr, items, x.seed, now, progress)
            else -> sr
        }
        // P5-10 (D219, rule 5): expedition gifts count from 04:00 of the NEXT game day, stamped once, only in a round with
        // a checked safety copy (fail closed), on companions already rolled out; never moved.
        if (copyOk && active(n) && n.giftsFrom == 0L && sr.companionsFrom > 0) {
            val clock = Stable.clockOf(x, zone)
            val markAt = Stable.markTime(x, now, zone)
            // Verification r1: never before the rollout (a clock set back between the two rounds).
            n = n.copy(giftsFrom = maxOf(sr.companionsFrom, com.hobbies.tracker.data.DayRules.gameDayStart(clock.gameDay(markAt).plusDays(1), clock.zoneAt(markAt))))
        }
        return if (n === sr) x else x.copy(stable = n)
    }

    /** Evolutions whose clip is still waiting (oldest first). */
    fun pendingClips(c: CompanionRec): List<CompanionEvo> = c.evos.filter { !it.base && !it.shown }

    /**
     * ChatGPT F04: marks the clips [ids] captured when the clip STARTED as shown, only for the companion [cid] with the same
     * [seed] (the identity the clip showed), and only ids that are still waiting. Null (refused) when that companion is gone or
     * is another one now (a restore or replacement in between); evolutions that arrived after the start stay waiting.
     */
    fun markShownFor(sr: StableRewards, cid: String, seed: Long, ids: Set<String>): StableRewards? {
        val (key, c) = sr.companions.entries.firstOrNull { it.value.id == cid }?.toPair() ?: return null
        if (c.seed != seed || ids.isEmpty()) return null
        val waiting = pendingClips(c).map { it.id }.toSet()
        val mark = ids intersect waiting
        if (mark.isEmpty()) return sr
        return sr.copy(companions = sr.companions + (key to c.copy(evos = c.evos.map { if (it.id in mark) it.copy(shown = true) else it })))
    }

    /** Marks the clips [ids] as shown. Unknown ids change nothing. */
    fun markShown(sr: StableRewards, ids: Set<String>): StableRewards {
        if (ids.isEmpty()) return sr
        var changed = false
        val book = sr.companions.mapValues { (_, c) ->
            if (c.evos.none { it.id in ids && !it.shown && !it.base }) c
            else { changed = true; c.copy(evos = c.evos.map { if (it.id in ids && !it.base) it.copy(shown = true) else it }) }
        }
        return if (changed) sr.copy(companions = book) else sr
    }

    /** A cleaned-up name, or null when it can't be used (blank, too long, control characters). */
    fun cleanName(raw: String): String? {
        val n = raw.trim().replace(Regex("\\s+"), " ")
        if (n.isEmpty() || n.length > NAME_MAX || n.any { it.isISOControl() }) return null
        // Review r1 A-F9: a split emoji (a lone surrogate) would fail the hero file's read-back; refuse it here.
        var i = 0
        while (i < n.length) {
            val ch = n[i]
            if (Character.isHighSurrogate(ch)) { if (i + 1 >= n.length || !Character.isLowSurrogate(n[i + 1])) return null; i += 2; continue }
            if (Character.isLowSurrogate(ch)) return null
            i++
        }
        return n
    }

    /** Renames [item]'s companion, or null (refused: no such companion, or a name that can't be used). */
    fun rename(sr: StableRewards, item: Long, raw: String): StableRewards? {
        val c = sr.companions[item.toString()] ?: return null
        val n = cleanName(raw) ?: return null
        return if (n == c.name) sr else sr.copy(companions = sr.companions + (item.toString() to c.copy(name = n)))
    }

    /**
     * Where a companion is shown: with the hero (its title in play), in the sanctuary (finished), in the memorial (fell),
     * waiting (its title was abandoned but nobody confirmed a fall on the phone yet: it waits, never dies by sync), or
     * nowhere for now.
     */
    enum class Where { HERO, SANCTUARY, MEMORIAL, WAITING, AWAY }

    fun where(c: CompanionRec, item: Item?): Where = when {
        item == null -> Where.AWAY
        fallen(c) -> Where.MEMORIAL
        item.status == Status.FINISHED -> Where.SANCTUARY
        item.place == Place.ABANDONED -> Where.WAITING
        item.place == Place.NOW || item.place == Place.PAUSED || item.place == Place.CAUGHT_UP || item.place == Place.UP_NEXT -> Where.HERO
        else -> Where.AWAY
    }

    /** The companions with the hero, newest activity first (all reachable in the list; [ON_SCREEN] stand in the scene). */
    fun withHero(sr: StableRewards, items: List<Item>): List<Pair<CompanionRec, Item>> {
        val byId = items.associateBy { it.id }
        return sr.companions.values.filter { drawable(it) }.distinctBy { it.id }.mapNotNull { c -> byId[c.item]?.let { c to it } }
            .filter { (c, i) -> where(c, i) == Where.HERO }
            .sortedWith(compareByDescending<Pair<CompanionRec, Item>> { it.second.place == Place.NOW }.thenByDescending { it.second.lastActivityAt ?: 0L }.thenBy { it.first.item })
    }

    /** Review r1 A-F8: a record the painter can draw (an online copy is not checked like a backup); others are left out. */
    fun drawable(c: CompanionRec): Boolean = c.forms == FORMS && c.form in 0 until FORMS && c.id == id(c.item)

    /** The finished titles' companions (the sanctuary), newest finish first. */
    fun sanctuary(sr: StableRewards, items: List<Item>): List<Pair<CompanionRec, Item>> {
        val byId = items.associateBy { it.id }
        return sr.companions.values.filter { drawable(it) }.distinctBy { it.id }.mapNotNull { c -> byId[c.item]?.let { c to it } }
            .filter { (c, i) -> where(c, i) == Where.SANCTUARY }.sortedByDescending { it.second.finishedAt ?: 0L }
    }

    // ------------------------------------------------------------------ P5-09: lifecycle (D218)

    const val FELL = "fell"
    const val REVIVED = "revived"
    /** A resume this soon after a fall is the Undo of that fall (no memorial), like the surprise Undo window. */
    const val UNDO_MS = Surprises.UNDO_WINDOW_MS

    /** ChatGPT F03: true when a write changed some companion's life story (the store then orders it against rounds). */
    fun lifeChanged(old: StableRewards, new: StableRewards): Boolean = new.companions.any { (k, v) -> v.life != old.companions[k]?.life }

    /** ChatGPT F04: alive -> fell -> fallen -> revived -> alive …; an undone fall happens while alive and leaves it alive. */
    fun lifeStoryOk(life: List<CompanionLife>): Boolean {
        var alive = true
        for (e in life) when (e.kind) {
            FELL -> { if (!alive) return false; if (!e.undone) alive = false }
            REVIVED -> { if (alive || e.undone) return false; alive = true }
            else -> return false
        }
        return true
    }

    fun lifeId(item: Long, n: Int): String = Ids.derived("cml", item, n)
    fun liveLife(c: CompanionRec): List<CompanionLife> = c.life.filter { !it.undone }
    /** True while the companion has fallen (its last live event is a fall). */
    fun fallen(c: CompanionRec): Boolean = liveLife(c).lastOrNull()?.kind == FELL
    /** The memorial entries: every fall that stands (permanent, also after a revival). */
    fun falls(c: CompanionRec): List<CompanionLife> = liveLife(c).filter { it.kind == FELL }

    /** Places that count as resuming the title (D218: back to Current / Up next / Paused; a finish too). */
    private fun resumed(i: Item) = i.status == Status.FINISHED || i.place == Place.NOW || i.place == Place.UP_NEXT || i.place == Place.PAUSED || i.place == Place.CAUGHT_UP

    /**
     * The owner confirmed Abandon on the phone (the dialog naming the companion): one fall, `cml:<item>:<n>`. Null = refused:
     * no such companion, not drawable, or already fallen (a second confirm never makes a second fall or memorial).
     */
    fun fall(sr: StableRewards, item: Long, now: Long): StableRewards? {
        val key = item.toString()
        val c = sr.companions[key] ?: return null
        if (!drawable(c) || fallen(c)) return null
        val e = CompanionLife(lifeId(item, c.life.size + 1), FELL, maxOf(0L, now))
        return sr.copy(companions = sr.companions + (key to c.copy(life = c.life + e)))
    }

    /**
     * Each round: a fallen companion whose title was resumed comes back (same `cmp` id, the next ordinal "revived"); a
     * resume inside [UNDO_MS] of the fall is its Undo (the fall is marked undone, no memorial). Nothing happens while the
     * title stays abandoned, on Someday or archived, or is missing. Idempotent.
     *
     * ChatGPT F03: only a round whose titles were read AFTER the last fall was written calls this (the hero book's tick
     * order, [com.hobbies.tracker.rpg.HeroBook.lifeTick], not the wall clock): a round that read the titles before the
     * owner's confirm never judges that fall; the next round does.
     */
    fun settleLife(sr: StableRewards, items: List<Item>, now: Long): StableRewards {
        if (sr.companions.values.none { fallen(it) }) return sr
        val byId = items.associateBy { it.id }
        var changed = false
        val book = sr.companions.toMutableMap()
        for ((key, c) in sr.companions) {
            if (!fallen(c)) continue
            val i = byId[c.item] ?: continue
            if (!resumed(i)) continue
            val last = c.life.last()
            // A clock set back after the fall: a revival (stamped no earlier than the fall), never a silent Undo.
            val n = if (now - last.at in 0 until UNDO_MS) c.copy(life = c.life.dropLast(1) + last.copy(undone = true))
                else c.copy(life = c.life + CompanionLife(lifeId(c.item, c.life.size + 1), REVIVED, maxOf(0L, now, last.at)))
            book[key] = n; changed = true
        }
        return if (changed) sr.copy(companions = book) else sr
    }

    /** The companions whose title was abandoned (on the phone without a confirm, or by sync / web): they wait for the phone. */
    fun waiting(sr: StableRewards, items: List<Item>): List<Pair<CompanionRec, Item>> {
        val byId = items.associateBy { it.id }
        return sr.companions.values.filter { drawable(it) }.mapNotNull { c -> byId[c.item]?.let { c to it } }
            .filter { (c, i) -> where(c, i) == Where.WAITING }.sortedBy { it.first.item }
    }

    /** The memorial: every companion with a fall that stands (fallen now, or came back later), newest fall first. */
    fun memorial(sr: StableRewards, items: List<Item>): List<Pair<CompanionRec, Item?>> {
        val byId = items.associateBy { it.id }
        return sr.companions.values.filter { drawable(it) && falls(it).isNotEmpty() }.map { it to byId[it.item] }
            .sortedByDescending { falls(it.first).last().at }
    }

    /** Which of [n] companions stand in the scene at scene time [t]: groups of [ON_SCREEN], rotating every [ROTATE_S] s. */
    fun rotation(n: Int, t: Float): IntRange {
        if (n <= ON_SCREEN) return 0 until n
        val groups = (n + ON_SCREEN - 1) / ON_SCREEN
        val g = Math.floorMod((if (t.isFinite()) t / ROTATE_S else 0f).toInt(), groups)
        val start = g * ON_SCREEN
        return start until minOf(n, start + ON_SCREEN)
    }

    /** What the companion does now: sleeps at night (D188), stands still while driving (D187) or with motion off. */
    fun action(night: Boolean, base: CompanionAction): CompanionAction = if (night) CompanionAction.SLEEP else base

    /** Whether a waiting clip may play now (never while driving, at night, or with motion off / remove animations). */
    fun clipMayPlay(driving: Boolean, night: Boolean, still: Boolean): Boolean = !driving && !night && !still

    // ------------------------------------------------------------------ checks and merge

    private val PLAN_NAME = Regex("^[A-Z][A-Z_]{0,23}$")
    private val TYPES = MediaType.entries.map { it.name }.toSet()

    /**
     * The first problem in the saved companions, or null. Every restore is checked with it before anything on the phone
     * changes: a damaged or hand-made companion list refuses the whole file.
     */
    fun problem(sr: StableRewards): String? {
        if (sr.companionsFrom < 0) return "an invalid start time"
        // P5-10: gifts only after the rollout (stamped after it, never before).
        if (sr.giftsFrom < 0) return "an invalid start time"
        // (No order check against companionsFrom: times are wall-clock data, and a clock set back must never make backups fail.)
        if (sr.giftsFrom > 0 && sr.companionsFrom <= 0) return "companion gifts without companions"
        if (sr.companions.isNotEmpty() && sr.companionsFrom <= 0) return "companions without a start time"
        val ids = HashSet<String>()
        for ((key, c) in sr.companions) {
            val item = key.toLongOrNull()?.takeIf { it > 0 } ?: return "a companion for an invalid title number"
            // ChatGPT F01: only the canonical decimal key ("1", never "01" or "+1"), so two keys can't name one title.
            if (key != item.toString()) return "a companion for an invalid title number"
            if (c.item != item || c.id != id(item)) return "a companion under the wrong title"
            if (!ids.add(c.id)) return "the same companion twice"
            if (c.forms != FORMS) return "a companion from a newer version of Hobbies"
            if (c.form < 0 || c.form >= c.forms) return "a companion in an invalid form"
            // ChatGPT F03: this version knows identity version 1 only.
            if (c.idv != 1) return if (c.idv > 1) "a companion from a newer version of Hobbies" else "a companion with an invalid identity"
            if (!PLAN_NAME.matches(c.plan) || c.type !in TYPES) return "a companion of an unknown kind"
            if (cleanName(c.name) != c.name) return "a companion with an invalid name"
            if (c.born < 0) return "a companion with an invalid birth time"
            if (c.evos.map { it.form } != (0..c.form).toList()) return "a companion missing a form"
            if (c.evos.any { it.id != evoId(item, it.form) || it.at < 0 || (it.base && it.shown) }) return "a companion form whose id doesn't match it"
            if (c.evos.first().base.not()) return "a companion without its start form"
            // ChatGPT F03: the evolution history: baseline forms first (all reached at birth, stamped with it); a title finished
            // before the rollout is born in its final form, all baseline.
            val baseN = c.evos.indexOfFirst { !it.base }.let { if (it < 0) c.evos.size else it }
            if (c.evos.drop(baseN).any { it.base }) return "a companion with a broken history"
            if (c.evos.take(baseN).any { it.at != c.born }) return "a companion with a broken history"
            // Times are wall-clock display data: no order check (a clock set back must never make backups fail).
            if (c.legacy && (c.form != c.forms - 1 || baseN != c.evos.size)) return "a companion with a broken history"
            // P5-09: life events numbered 1, 2, 3… in order; known kinds only; only a fall can be undone.
            if (c.life.withIndex().any { (n, e) -> e.id != lifeId(item, n + 1) || e.at < 0 }) return "a companion with an invalid life event"
            if (c.life.any { it.kind != FELL && it.kind != REVIVED }) return "a companion life event from a newer version of Hobbies"
            if (c.life.any { it.undone && it.kind != FELL }) return "a companion with an invalid life event"
            // ChatGPT F04: the whole story as a state machine (alive / fallen), undone falls included: a fall (undone or not)
            // only while alive, a standing fall makes it fallen, a revival only while fallen. Times are not ordered (a
            // clock set back stays valid).
            if (!lifeStoryOk(c.life)) return "a companion with a broken life story"
            // Review r1 B-F5: paid pieces come with P5-08b; until then no form may point at a picture.
            if (c.evos.any { it.asset != null }) return "a companion picture from a newer version of Hobbies"
        }
        return null
    }

    /**
     * An online copy merged over the phone's (sync): the phone's companions and its rollout time stay (only writer; ChatGPT
     * F05: the phone's `companionsFrom` is authoritative, never moved). Companions only the other copy has are kept, but only
     * on a phone that has rolled out itself (after its own checked copy); a phone not rolled out yet (also right after a
     * restore of an older save) takes none, and its own rollout gives every title its companion again. A damaged other copy
     * is ignored.
     */
    fun forMerge(local: StableRewards, remote: StableRewards): StableRewards {
        if (!active(local) || remote.companions.isEmpty() || problem(remote) != null) return local
        val book = remote.companions + local.companions
        if (book == local.companions) return local
        // ChatGPT F01: the merged list is checked as a whole too.
        return local.copy(companions = book).takeIf { problem(it) == null } ?: local
    }

    /**
     * ChatGPT F02: an online copy that REPLACES the phone's stable record (a phone whose record isn't migrated yet, or the
     * recovery replace): its companions only when they pass [problem] (else none: the next round rolls out again, baseline);
     * the phone's own companions (if any) are kept over it, with the phone's rollout time.
     */
    fun forReplace(local: StableRewards, remote: StableRewards, sameHero: Boolean = true): StableRewards {
        val ok = problem(remote) == null
        val theirs = if (ok) remote.companions else emptyMap()
        val book = theirs + local.companions
        val from = when {
            active(local) -> local.companionsFrom
            book.isEmpty() -> 0L
            ok -> remote.companionsFrom
            else -> 0L
        }
        // P5-09+10 ChatGPT F01: the expedition start (`giftsFrom`) belongs to the rollout it was stamped on. The phone's
        // own stamp stays whenever its rollout stays (an older, unstamped or damaged online copy never lowers or resets
        // it); the online stamp is taken only with the online rollout itself (fresh phone / recovery), or when it was
        // stamped on the very same rollout time and the phone has none yet. Anything else: none (a later round stamps).
        val gifts = when {
            from <= 0L -> 0L
            // Verification r1 (ChatGPT F01, different save): another hero brings its own claims, so never the phone's stamp
            // next to them; its own stamp when its record passes the check, else none (a later round stamps from then on).
            !sameHero -> if (ok && remote.companionsFrom > 0L) remote.giftsFrom else 0L
            active(local) && from == local.companionsFrom && local.giftsFrom > 0L -> local.giftsFrom
            ok && remote.giftsFrom > 0L && from == remote.companionsFrom -> remote.giftsFrom
            else -> 0L
        }
        val n = remote.copy(companions = book, companionsFrom = from, giftsFrom = gifts)
        if (problem(n) != null) {
            // The phone's own record as it was (its companions, rollout and stamp); never a mix with a damaged copy.
            val mine = remote.copy(companions = local.companions, companionsFrom = if (local.companions.isEmpty()) 0L else local.companionsFrom, giftsFrom = if (local.companions.isEmpty() || !sameHero) 0L else local.giftsFrom)
            return if (problem(mine) == null) mine else mine.copy(giftsFrom = 0L)
        }
        return if (n == remote) remote else n
    }
}
