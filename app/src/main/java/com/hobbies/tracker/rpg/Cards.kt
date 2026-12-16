package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

/**
 * P5-11 (D228): one copy of a card gained, written in the same save as the change that gained it. [ref] = the ledger ref
 * that paid it (`#n` added for the n-th copy of one entry); [src] one of [Cards.SOURCES]; [pull] the odds table used
 * (`daily`, `raid`, `lucky`, `kill<tier>`, `pack`; null when unknown) and [luck] the Lucky Star rank then, so P5-13 can
 * show the normalised odds; [dup] = the card was already owned (a duplicate). [back] = back-filled at the rollout from an
 * unfolded ledger entry (its real ref and time; nothing invented).
 */
@Serializable
data class CardAcq(
    val ref: String,
    val card: String,
    val at: Long,
    val src: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val day: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val pull: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val luck: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val dup: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val back: Boolean = false,
)

/** P5-11 (D228): copies that left (a trade of the sticker album clean-up, an Undo, a later craft spend): [n] > 0. */
@Serializable
data class CardUse(val ref: String, val card: String, val at: Long, val n: Int, val why: String)

/** P5-11 (D228): the oldest records folded into counts per card and source (gains; a use folds as src `-<why>`). */
@Serializable
data class CardFold(val card: String, val src: String, val n: Int, val first: Long, val last: Long)

/**
 * P5-11 (D227): one milestone card entitlement, `ent:card:<kind>:<item>:r<run>:<ord>`. Kind and rarity are frozen at the
 * grant, so a redo (after an Undo inside its window) lands on the same card and rarity. Owned at once; art is fulfilment.
 */
@Serializable
data class CardEnt(
    val id: String,
    val kind: String,
    val item: Long,
    val run: Int,
    val ord: Int,
    val card: String,
    val rarity: String,
    val at: Long,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val day: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val revoked: Boolean = false,
)

/**
 * P5-11 (D225): a `crd_` card's catalog line (milestone cards, later boosters/crafts). The title name is already online;
 * no personal data. [spoiler] subjects show the generic cover until P5-13's spoiler mode. [mythic]: one-of-a-kind (max one
 * copy, never craftable), a flag, not a seventh tier. [art]: the picture library asset once fulfilled (null = template).
 */
@Serializable
data class CardCat(
    val kind: String,
    val rarity: String,
    val item: Long,
    val name: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val spoiler: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val mythic: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val art: String? = null,
)

/**
 * P5-11 (D226): the `cards` block of the hero file, introduced once so P5-12/13/14 change no save format. Counts stay in
 * [RpgState.stickers] (one ownership count for old and new cards). Invariant ([Cards.invariant]):
 * `legacy + acq (+ folded gains) - used (+ folded uses) = stickers`, per card, after every write.
 */
@Serializable
data class CardBook(
    /** 0 = not rolled out yet (every older file); 1 = this version. */
    val version: Int = 0,
    /** The rollout moment (0 = not yet). */
    val from: Long = 0,
    /** The last ledger seq turned into records, and the checkpoint time of that ledger (a new ledger starts over). */
    val seq: Long = 0,
    val lcp: Long = 0,
    /** Copies owned at the rollout whose acquisition isn't in the ledger any more: "date unknown, from before cards". */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val legacy: Map<String, Int> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val acq: List<CardAcq> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val used: List<CardUse> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val folded: List<CardFold> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val ents: Map<String, CardEnt> = emptyMap(),
    /** P5-13: the favourites cabinet (ordered, at most 9), revealed spoiler cards, spoiler mode per collection. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val fav: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val seen: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val spoil: Map<String, String> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val cat: Map<String, CardCat> = emptyMap(),
    /** Milestone grants count from here (0 = off until the G05/G19 numbers card), with each run's progress then. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val msFrom: Long = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val msBase: Map<String, Int> = emptyMap(),
    /** P5-14 (D229): crafts made (the next craft is `craft:<crafts + 1>:<nonce>`) and pity counters ([Crafting.protect]). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val crafts: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val pity: Map<String, Int> = emptyMap(),
    /** ChatGPT F04: copies ever booked by reconciling (counted before folding, so a fold can't hide them). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val rec: Long = 0,
) {
    val empty: Boolean get() = this == CardBook()
}

/**
 * P5-11 (D225–D228, D335): the card rules. Pure (no Android), so every rule is unit-tested.
 *
 * - Legacy sticker ids are the card ids forever (rule 4); new cards are `crd_<32 hex>` derived from their entitlement.
 *   No new id may start with a sticker set prefix (an older app's [StickerMigration] would trade it for gold).
 * - Rollout ([activate], after the caller's checked safety copy): unfolded ledger entries become back-filled records;
 *   the rest of each count is `legacy`. Nothing is paid, taken or re-keyed; counts and the ledger stay as they were.
 * - Every later write ([note]): new ledger entries' sticker changes become records in the same save, and anything the
 *   ledger doesn't explain is booked as `import` / `reconcile`, so the invariant always holds.
 * - Milestone cards ([milestones]): nothing was granted before the numbers card (G05/G19); D338 starts them at the fixed
 *   [MS_FROM] (Rule A rarities), from each run's progress at the start, after this save's checked safety copy.
 */
object Cards {
    const val VERSION = 1
    /** Above this many records the oldest [FOLD_N] fold into per-card, per-source counts. */
    const val FOLD_AT = 2000
    const val FOLD_N = 500
    const val FAV_MAX = 9
    /** ChatGPT F01: bounds. No real count comes near these; anything above is refused (backup) or never allocated per copy. */
    const val MAX_COUNT = 1_000_000
    const val MAX_FOLDED = 20_000
    /** Above this many copies in one step, a gain is booked as one folded line instead of one record per copy. */
    const val PER_COPY_MAX = 100
    /**
     * ChatGPT F03: milestone grants have their own switch, independent of any saved `msFrom`. D338: switched on after the
     * owner's G05/G19 numbers card "Rule A: up to Epic" (2026-12-16 00:15:07 UTC): 25 % Common, 50 % Rare, 75 % Very
     * rare, season end Rare, finish Epic ([rarityOf]); Legendary and Deity only from real achievements. An app with it off
     * refuses a book carrying milestone state as "from a newer version".
     */
    const val MILESTONES_APPROVED = true
    /**
     * D338: the fixed activation time (the owner's card), stamped as `msFrom` whenever the book starts milestones, also
     * again after an exact restore of an older file: the same value every time, so a restore can't silently move or switch
     * it off. What already happened before the start is never paid: each run's progress then is its baseline (rule 5).
     */
    const val MS_FROM = 1_797_380_107_000L
    /** The card id prefix of new (non-sticker) cards. Registered D128 kind `crd` (Kotlin only). */
    const val KIND = "crd"

    val SOURCES = setOf("legacy", "daily", "chest", "quest", "raid", "lucky", "kill", "pack", "booster", "milestone", "craft", "import", "undo")
    /** D227: the seven milestone kinds. `vol` and `arc` have no producer yet (no verified volume / canon arc end): off. */
    val KINDS = listOf("q25", "q50", "q75", "vol", "season", "arc", "finish")
    val SPOIL_MODES = setOf("hide", "show")
    private val LEGACY_PREFIXES = StickerSet.entries.map { it.name + ":" }
    private val CARD = Regex("crd_[0-9a-f]{32}")

    fun active(c: CardBook): Boolean = c.version >= VERSION && c.from > 0

    /** D225: the card id of a milestone entitlement (the same every time; a redo lands on it). */
    fun cardOf(entId: String): String = KIND + "_" + Ledger.sha256(entId).take(32)

    fun entId(kind: String, item: Long, run: Int, ord: Int): String = Ids.derived("ent", "card", kind, item, "r$run", ord)

    /** D225 guard: a new card id never starts with a sticker set prefix. */
    fun safeNewId(id: String): Boolean = LEGACY_PREFIXES.none { id.startsWith(it) } && CARD.matches(id)

    // ------------------------------------------------------------------ provenance

    /** The source of a ledger entry's gains. */
    fun srcOf(e: LedgerEntry): String = when {
        e.cls == Ledger.MILESTONE_CARD -> "milestone"
        e.cls == Ledger.SURPRISE && e.ref.startsWith("chest:") -> "chest"
        e.cls == Ledger.SURPRISE && e.ref.startsWith("lucky:") -> "lucky"
        e.cls == Ledger.SURPRISE -> "daily"
        e.cls == Ledger.QUEST -> "quest"
        e.cls == Ledger.RAID -> "raid"
        e.cls == Ledger.VICTORY -> "kill"
        e.cls == Ledger.SPEND && e.ref.startsWith("shop:pack:") -> "pack"
        // P5-14: a craft's card, and spares an Undo of a craft gives back.
        e.cls == Ledger.CRAFT -> "craft"
        e.cls == Ledger.CORRECTION && e.link?.startsWith("craft:") == true -> "undo"
        else -> "import"
    }

    private fun pullOf(src: String): String? = when (src) {
        "chest", "quest", "daily" -> "daily"
        "lucky" -> "lucky"
        "raid" -> "raid"
        "pack" -> "pack"
        else -> null
    }

    /** Per card: what the records explain (legacy + gains - uses). */
    fun explained(c: CardBook): Map<String, Long> {
        val m = HashMap<String, Long>()
        fun add(k: String, n: Int) { m[k] = (m[k] ?: 0L) + n }
        c.legacy.forEach { (k, n) -> add(k, n) }
        c.acq.forEach { add(it.card, 1) }
        c.used.forEach { add(it.card, -it.n) }
        c.folded.forEach { add(it.card, if (it.src.startsWith("-")) -it.n else it.n) }
        return m.filterValues { it != 0L }
    }

    /** Review F4 / ChatGPT F04: how many copies [after] reconciled over [before] (counted before folding). */
    fun reconciled(before: CardBook, after: CardBook): Long = after.rec - before.rec

    /** D228 invariant: `legacy + acq - used = stickers` for every card (only checked once rolled out). */
    fun invariant(st: RpgState): Boolean = !active(st.cards) || explained(st.cards) == st.stickers.filterValues { it != 0 }.mapValues { it.value.toLong() }

    /**
     * The rollout (once, after the caller's checked safety copy): every unfolded ledger entry's sticker change becomes a
     * back-filled record (real ref, time, source), the rest of each count is `legacy` (date unknown). Same save; nothing
     * paid or taken. A hero without a ledger gets everything as legacy.
     */
    fun activate(st: RpgState, now: Long): RpgState {
        if (active(st.cards)) return st
        // Review A-F1: odd counts (blank id, below 0, above the cap) can't be explained exactly: stay off, change nothing.
        if (!countsOk(st)) return st
        val keep = st.cards.copy(version = VERSION, from = now, seq = 0, lcp = st.ledger.cp?.at ?: 0, legacy = emptyMap(),
            acq = emptyList(), used = emptyList(), folded = emptyList())
        val noted = records(st.copy(cards = keep), back = true)
        // Whatever the back-filled records don't explain was owned before them: legacy (date unknown).
        val have = explained(noted.cards)
        val legacy = HashMap<String, Int>()
        val used = noted.cards.used.toMutableList()
        for (k in (st.stickers.keys + have.keys)) {
            if (k.isBlank()) continue
            val diff = (st.stickers[k] ?: 0) - (have[k] ?: 0L)
            if (diff > 0) legacy[k] = diff.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            else if (diff < 0) used += CardUse("reconcile:rollout", k, now, (-diff).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), "reconcile")
        }
        return fold(noted.copy(cards = noted.cards.copy(legacy = legacy.toSortedMap(), used = used)))
    }

    /**
     * Every write (HeroBook, after the ledger guard): the ledger entries not turned into records yet become records, then
     * anything still unexplained is booked (`import` gains, `reconcile` uses), so the invariant always holds. [pulls]:
     * the odds table of each paid event id (the reward round knows it); [luck]: the Lucky Star rank of that round.
     */
    fun note(st: RpgState, now: Long, pulls: Map<String, String?> = emptyMap(), luck: Int = st.perk(Perk.LUCKY)): RpgState {
        if (!active(st.cards)) return st
        val n = records(st, pulls = pulls, luck = luck.coerceIn(0, Perk.LUCKY.max))
        val have = explained(n.cards)
        val acq = n.cards.acq.toMutableList()
        val used = n.cards.used.toMutableList()
        var folded = n.cards.folded
        var rec = 0L
        for (k in (n.stickers.keys + have.keys)) {
            if (k.isBlank()) continue
            // ChatGPT F01: arithmetic in Long, and a large difference is one folded line (never one record per copy).
            val diff = (n.stickers[k] ?: 0) - (have[k] ?: 0L)
            if (diff == 0L) continue
            val m = diff.let { if (it > 0) it else -it }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            rec += m
            when {
                diff > 0 && m <= PER_COPY_MAX -> repeat(m) { acq += CardAcq("reconcile:${n.ledger.seq}#${it + 1}", k, now, "import") }
                diff > 0 -> folded = mergeFold(folded, k, "import", m, now)
                else -> used += CardUse("reconcile:${n.ledger.seq}", k, now, m, "reconcile")
            }
        }
        val out = if (rec == 0L) n else n.copy(cards = n.cards.copy(acq = acq, used = used, folded = folded, rec = n.cards.rec + rec))
        return fold(out)
    }

    private fun records(st: RpgState, back: Boolean = false, pulls: Map<String, String?> = emptyMap(), luck: Int = 0): RpgState {
        val c = st.cards
        val cpAt = st.ledger.cp?.at ?: 0
        // A replaced ledger (a profile recovery brings none) starts its own seq: its entries are all new to the records.
        // (A ledger whose seq is below what was recorded is another ledger too, even with the same checkpoint time.)
        val after = if (c.lcp == cpAt && st.ledger.seq >= c.seq) c.seq else 0
        val fresh = st.ledger.entries.filter { it.seq > after && it.d.stickers.isNotEmpty() }
        val newSeq = maxOf(after, st.ledger.seq)
        if (fresh.isEmpty()) return if (c.seq == newSeq && c.lcp == cpAt) st else st.copy(cards = c.copy(seq = newSeq, lcp = cpAt))
        // Running counts before the fresh entries (to mark duplicates).
        val count = HashMap(st.stickers)
        fresh.forEach { e -> e.d.stickers.forEach { (k, n) -> count[k] = (count[k] ?: 0) - n } }
        val acq = c.acq.toMutableList()
        val used = c.used.toMutableList()
        var folded = c.folded
        for (e in fresh) {
            val src = srcOf(e)
            // P5-14 review B-F3: an explicit null (a drop turned by pity) means "no odds"; a missing ref uses its source's table.
            val pull = if (e.ref in pulls) pulls[e.ref] else pullOf(src)
            var copy = 0
            for ((k, n) in e.d.stickers) {
                if (k.isBlank()) continue
                if (n > PER_COPY_MAX) { folded = mergeFold(folded, k, src, n, e.at); count[k] = (count[k] ?: 0) + n }
                else if (n > 0) repeat(n) {
                    copy++
                    val ref = if (copy == 1) e.ref else "${e.ref}#$copy"
                    acq += CardAcq(ref, k, e.at, src, e.day, pull, if (back) 0 else luck, dup = (count[k] ?: 0) > 0, back = back)
                    count[k] = (count[k] ?: 0) + 1
                } else {
                    used += CardUse(e.ref, k, e.at, -n, if (e.cls == Ledger.CORRECTION) "undo" else if (e.cls == Ledger.CRAFT) "craft" else if (e.ref.startsWith("fix:stickers")) "album" else "other")
                    count[k] = (count[k] ?: 0) + n
                }
            }
        }
        return st.copy(cards = c.copy(seq = newSeq, lcp = cpAt, acq = acq, used = used, folded = folded))
    }

    /** D228: above [FOLD_AT] records the oldest [FOLD_N] fold into per-card, per-source counts (first/last date kept). */
    fun fold(st: RpgState): RpgState {
        var c = st.cards
        val merge = ::mergeFold
        while (c.acq.size > FOLD_AT) {
            var f = c.folded
            c.acq.take(FOLD_N).forEach { f = merge(f, it.card, it.src, 1, it.at) }
            c = c.copy(acq = c.acq.drop(FOLD_N), folded = f)
        }
        while (c.used.size > FOLD_AT) {
            var f = c.folded
            c.used.take(FOLD_N).forEach { f = merge(f, it.card, "-" + it.why, it.n, it.at) }
            c = c.copy(used = c.used.drop(FOLD_N), folded = f)
        }
        return if (c === st.cards) st else st.copy(cards = c)
    }

    private fun mergeFold(list: List<CardFold>, card: String, src: String, n: Int, at: Long): List<CardFold> {
        val i = list.indexOfFirst { it.card == card && it.src == src }
        return if (i < 0) list + CardFold(card, src, n, at, at)
        else list.toMutableList().also { l -> val f = l[i]; l[i] = f.copy(n = (f.n.toLong() + n).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), first = minOf(f.first, at), last = maxOf(f.last, at)) }
    }

    // ------------------------------------------------------------------ milestone cards (D227; off until msFrom)

    /**
     * D338 (owner card Rule A, G05/G19): 25 % Common, 50 % / volume / season end Rare, 75 % / arc Very rare, finish Epic.
     */
    fun rarityOf(kind: String): Rarity = when (kind) {
        "q25" -> Rarity.COMMON
        "q50", "season", "vol" -> Rarity.RARE
        "q75", "arc" -> Rarity.VERY_RARE
        else -> Rarity.EPIC
    }

    /** The progress key of a run: item (and run) as in [Runs.key]; a season baseline is `s:<item>`. */
    private fun runKey(item: Long, run: Int) = Runs.key(item, run)

    /**
     * The start of milestone cards (D338, through [round]): stamps `msFrom` ([MS_FROM]) and each run's progress then, so no
     * crossing before it ever pays (rule 5, no retroactive flood).
     */
    fun activateMilestones(st: RpgState, bosses: List<Boss>, items: List<Item>, now: Long, from: Long = MS_FROM): RpgState {
        if (!active(st.cards) || st.cards.msFrom > 0) return st
        val base = HashMap<String, Int>()
        bosses.filter { it.seg <= 1 }.forEach { b -> base[runKey(b.item.id, b.run)] = pctOf(b) }
        items.filter { Encounters.seasonal(it) }.forEach { base["s:${it.id}"] = seasonBase(it) }
        // Baselines of a book restored from before the start keep what it already judged (never a second grant).
        return st.copy(cards = st.cards.copy(msFrom = from, msBase = (base + st.cards.msBase).toSortedMap()))
    }

    /** D338: the book is rolled out and switched on, but milestones haven't started yet (needs this save's safety copy). */
    fun needsStart(st: RpgState, approved: Boolean = MILESTONES_APPROVED): Boolean = approved && active(st.cards) && st.cards.msFrom == 0L

    /**
     * D338: one round of milestone cards on the real hero: the start (only with [startOk], this save's checked safety
     * copy), then [milestones], then each new or redone card gets its vault line (a celebration: played now, or waiting in
     * the car / at night, D187/D188) and a taken-back one turns its line "revoked". Pure; all in the caller's save.
     */
    fun round(
        st: RpgState, bosses: List<Boss>, items: List<Item>, now: Long, day: String?, calm: Boolean, startOk: Boolean,
        approved: Boolean = MILESTONES_APPROVED, from: Long = MS_FROM, keep: Set<String> = emptySet(),
    ): RpgState {
        val started = if (startOk && needsStart(st, approved)) activateMilestones(st, bosses, items, now, from) else st
        val after = milestones(started, bosses, items, now, day, approved, keep)
        if (after === started) return started
        val was = started.cards.ents
        val fresh = after.cards.ents.values.filter { !it.revoked && was[it.id]?.revoked != false }
        val gone = after.cards.ents.values.filter { it.revoked && was[it.id]?.revoked == false }.map { it.id }.toSet()
        if (fresh.isEmpty() && gone.isEmpty()) return after
        var v = Vault.revoke(after.vault, gone)
        for (e in fresh.sortedBy { it.id }) v = Vault.big(v, Vault.idOf(e.id), e.id, moment(e, after.cards), calm, now)
        return after.copy(vault = v)
    }

    /**
     * P5-15 ChatGPT F01: the entitlements a [round] decided (granted, taken back or given back), for [HeroBook.noteCards].
     */
    fun decided(before: RpgState, after: RpgState): Set<String> {
        val a = before.cards.ents
        val b = after.cards.ents
        return b.values.filter { a[it.id]?.revoked != it.revoked }.map { it.id }.toSet()
    }

    /** The celebration of a milestone card (its vault line's text): rarity, card name and what it marks. */
    private fun moment(e: CardEnt, c: CardBook): BigMoment {
        val r = runCatching { Rarity.valueOf(e.rarity) }.getOrDefault(Rarity.COMMON)
        val name = c.cat[e.card]?.name.orEmpty()
        return BigMoment(CARD_MOMENT, "${r.label} milestone card!", listOf(name, momentText(e)).filter { it.isNotBlank() }.joinToString(" · "), r.name, e.at)
    }

    /** The vault / celebration kind of a milestone card. */
    const val CARD_MOMENT = "card"

    /** What a milestone card marks, in a few words (no spoilers: a percentage, a season number or "Finished"). */
    fun momentText(e: CardEnt): String = when (e.kind) {
        "q25" -> "25 % done"
        "q50" -> "Halfway"
        "q75" -> "75 % done"
        "season" -> "Season ${e.ord} done"
        "finish" -> "Finished"
        else -> "Milestone"
    }

    /**
     * The milestone entitlements due now. A run (or a seasonal title) without a baseline yet is not judged: [milestones]
     * first records its progress at first sight (so a title added half-way pays nothing for the part before).
     */
    fun due(c: CardBook, bosses: List<Boss>, items: List<Item>): List<Triple<String, Long, Pair<Int, Int>>> {
        val out = mutableListOf<Triple<String, Long, Pair<Int, Int>>>()
        for (b in bosses.filter { it.seg <= 1 }) {
            val base = c.msBase[runKey(b.item.id, b.run)] ?: continue
            val pct = pctOf(b)
            listOf(25 to "q25", 50 to "q50", 75 to "q75").forEach { (q, k) -> if (pct >= q && base < q) out += Triple(k, b.item.id, b.run to q) }
            // The true FINISH only (a dead boss of the title's own run; Caught up and a fight win are not a finish).
            if (b.dead && base < 100) out += Triple("finish", b.item.id, b.run to 1)
        }
        for (i in items.filter { Encounters.seasonal(it) }) {
            val base = c.msBase["s:${i.id}"] ?: continue
            // Season s ended when the title is in a later season (only seasons that are out count).
            // (Review L4: never above the season bound a backup accepts.)
            for (s in maxOf(base, 1) until minOf(i.season, Encounters.seasonsOut(i) + 1, MAX_SEASON + 1)) out += Triple("season", i.id, 1 to s)
        }
        return out
    }

    /**
     * D520 review F1: a season baseline is always one [problem] accepts (1..100 000). A season of 0 or less (web/Claude
     * rows) counts as season 1 ([due] starts at 1 anyway, so nothing pays differently); a huge one is capped.
     */
    internal fun seasonBase(i: Item): Int = i.season.coerceIn(1, 100_000)

    private fun pctOf(b: Boss) = if (b.dead) 100 else (b.fraction * 100).toInt().coerceIn(0, 100)

    /** Baselines for runs and seasonal titles seen for the first time since `msFrom` (nothing paid for them). */
    private fun baselines(c: CardBook, bosses: List<Boss>, items: List<Item>): CardBook {
        val add = HashMap<String, Int>()
        bosses.filter { it.seg <= 1 }.forEach { b -> runKey(b.item.id, b.run).let { k -> if (k !in c.msBase) add[k] = pctOf(b) } }
        items.filter { Encounters.seasonal(it) }.forEach { i -> "s:${i.id}".let { k -> if (k !in c.msBase) add[k] = seasonBase(i) } }
        return if (add.isEmpty()) c else c.copy(msBase = (c.msBase + add).toSortedMap())
    }

    /**
     * One round of milestone cards (D227): off while `msFrom = 0`. Each entitlement due is granted once (claimed id, one
     * copy of its `crd_` card, its own ledger class outside the surprise cap, catalog line); one granted inside the Undo
     * window whose progress went back is revoked (count back, claim released, correction entry), and a redo reuses its
     * frozen card and rarity. P5-15 ChatGPT F01 (D319 R7): an entitlement in [keep] (decided by a round that read the
     * history after this one) is neither granted nor taken back here.
     */
    fun milestones(st: RpgState, bosses: List<Boss>, items: List<Item>, now: Long, day: String? = null, approved: Boolean = MILESTONES_APPROVED, keep: Set<String> = emptySet()): RpgState {
        val c0 = st.cards
        // ChatGPT F03: off in production whatever the save says (a saved or imported msFrom never switches it on).
        if (!approved || !active(c0) || c0.msFrom <= 0 || now < c0.msFrom) return st
        val c1 = baselines(c0, bosses, items)
        val due = due(c1, bosses, items).map { (k, item, ro) -> entId(k, item, ro.first, ro.second) to Triple(k, item, ro) }.toMap()
        var s = if (c1 === c0) st else st.copy(cards = c1)
        // Revoke: inside the Undo window and no longer due.
        // Review F2/F5: only a title still judged this round can lose a grant (a title switched off, archived or deleted
        // inside the window keeps it; its progress didn't go back).
        val judged = bosses.filter { it.seg <= 1 }.map { it.item.id to it.run }.toSet()
        val seasonal = items.filter { Encounters.seasonal(it) }.map { it.id }.toSet()
        for (e in c1.ents.values) {
            // P5-15 ChatGPT F01: [keep] = decided by a round that read the history after this one; never taken back here.
            if (e.revoked || e.id in due || e.id in keep || now - e.at >= Surprises.UNDO_WINDOW_MS) continue
            if (if (e.kind == "season") e.item !in seasonal else (e.item to e.run) !in judged) continue
            val before = s
            val n = (s.stickers[e.card] ?: 0) - 1
            val stickers = if (n > 0) s.stickers + (e.card to n) else s.stickers - e.card
            s = s.copy(stickers = stickers, claimed = s.claimed - e.id, cards = s.cards.copy(ents = s.cards.ents + (e.id to e.copy(revoked = true))))
            val nth = before.ledger.entries.count { it.cls == Ledger.CORRECTION && it.link == e.id } + 1
            s = Ledger.record(before, s, "undo:${e.id}:$nth", Ledger.CORRECTION, now, link = e.id)
        }
        val names = items.associate { it.id to it.title }
        for ((id, t) in due) {
            // P5-15 ChatGPT F01: one a later read took back (or granted) is never given (again) by this older read.
            if (id in s.claimed || id in keep) continue
            val (kind, item, ro) = t
            val old = s.cards.ents[id]
            val ent = old?.copy(revoked = false, at = now, day = day) ?: CardEnt(id, kind, item, ro.first, ro.second, cardOf(id), rarityOf(kind).name, now, day)
            val before = Ledger.ensure(s, now, "update")
            // D338 fix check L2: an existing catalog line (e.g. from the online row) is reused only when it matches.
            val cat = s.cards.cat[ent.card]?.takeIf { it.kind == ent.kind && it.item == ent.item && it.rarity == ent.rarity }
                ?: CardCat(kind, ent.rarity, item, names[item].orEmpty().take(120))
            s = before.copy(
                stickers = before.stickers + (ent.card to (before.stickers[ent.card] ?: 0) + 1),
                claimed = before.claimed + id,
                cards = before.cards.copy(ents = before.cards.ents + (id to ent), cat = before.cards.cat + (ent.card to cat)),
            )
            s = Ledger.post(s, id, Ledger.MILESTONE_CARD, now, Bal(stickers = mapOf(ent.card to 1)), day = day)
        }
        return s
    }

    // ------------------------------------------------------------------ online row, merge, checks

    /** D226/D335: the online row carries the shown parts (fav, seen, spoil, cat); provenance and ents stay on the phone. */
    fun forCloud(c: CardBook): CardBook = if (c.empty) c else CardBook(fav = c.fav, seen = c.seen, spoil = c.spoil, cat = c.cat)

    /**
     * D336: a hero from the online profile over the phone's (merge or replace): a rolled-out phone keeps its whole book
     * (the online row has no provenance), takes catalog lines only online has, and [note] books any count difference on
     * the next write (`import` / `reconcile`, nothing paid). A phone not rolled out yet takes the online shown parts only
     * when they pass [problem]; it rolls out at its next round (after its own safety copy).
     */
    fun forReplace(local: CardBook, remote: CardBook): CardBook {
        val r = if (problem(remote) == null) forCloud(remote) else CardBook()
        if (!active(local)) return if (local.empty) r else local
        val cat = r.cat.filterKeys { it !in local.cat } + local.cat
        return if (cat == local.cat) local else local.copy(cat = cat)
    }

    /**
     * D338 review F1: after the online copy replaces or merges into the hero, the claims come from that copy while the
     * phone keeps its own entitlements; each entitlement follows the hero's claims (held when claimed, revoked when not),
     * and a revoked one's vault line turns revoked. Counts are reconciled by [note] in the same write. Nothing is paid.
     */
    fun alignEnts(st: RpgState): RpgState {
        val c = st.cards
        if (c.ents.isEmpty()) return st
        val flip = c.ents.values.filter { it.revoked == (it.id in st.claimed) }
        if (flip.isEmpty()) return st
        val gone = flip.filter { !it.revoked }.map { it.id }.toSet()
        val ents = c.ents + flip.associate { it.id to it.copy(revoked = !it.revoked) }
        var v = Vault.revoke(st.vault, gone)
        // ChatGPT D338 F02: a card the online copy holds again gets its own line back (same stable vault id), shown as
        // already seen: an explicit replacement is not a new grant, so nothing is celebrated or replayed.
        for (e in flip.filter { it.revoked }.sortedBy { it.id }) {
            val id = Vault.idOf(e.id)
            val line = v.entries.firstOrNull { it.id == id }
            if (line != null && line.state != Vault.REVOKED) continue
            // Review L3: written as seen straight away, so the cap on unseen celebrations never drops it (or another one).
            val m = moment(e, c)
            v = Vault.put(v, VaultEntry(id, e.id, m.kind, e.at, Vault.REVEALED, Vault.levelFor(m.kind), m.title, m.text, m.rarity, m.sticker, big = true))
        }
        return st.copy(cards = c.copy(ents = ents), vault = v)
    }

    /**
     * ChatGPT D338 F01: in an ordinary merge of an online copy of the same history, the phone's milestone decisions win
     * (the phone is their only writer and the online row never carries entitlements): a card the phone took back stays
     * taken back (claim released, no copy), a card it granted after the online copy was made stays held, whatever the
     * online claims and counts say, also after the Undo window and on repeated pulls. Claims, counts, provenance (the
     * phone's book) and the vault (the phone's) stay consistent in the same write. An explicit online replacement
     * (D45, after its checked safety copy) is separate: there the online copy wins ([alignEnts]).
     */
    fun keepPhoneMilestones(local: RpgState, merged: RpgState): RpgState {
        val ents = local.cards.ents.values
        if (ents.isEmpty()) return merged
        val held = ents.filter { !it.revoked }.map { it.id }.toSet()
        val gone = ents.filter { it.revoked }.map { it.id }.toSet()
        val stickers = merged.stickers.toMutableMap()
        for (e in ents) { val n = local.stickers[e.card]; if (n == null) stickers.remove(e.card) else stickers[e.card] = n }
        return merged.copy(claimed = merged.claimed - gone + held, stickers = stickers)
    }

    private val USE_WHY = setOf("undo", "album", "other", "reconcile", "craft")
    private val MS_KINDS = KINDS.toSet()
    /** ChatGPT D338 F03: the milestone kinds this version grants (Rule A); `vol` and `arc` are not granted yet. */
    private val GRANT_KINDS = setOf("q25", "q50", "q75", "season", "finish")
    /** The highest season number a seasonal title can have (a sane bound for a saved season ordinal). */
    private const val MAX_SEASON = 1000

    /** ChatGPT D338 F03: the only ordinal and run each granted kind can have (as [due] makes them). */
    private fun ordOk(e: CardEnt): Boolean = when (e.kind) {
        "q25" -> e.ord == 25
        "q50" -> e.ord == 50
        "q75" -> e.ord == 75
        "finish" -> e.ord == 1
        "season" -> e.run == 1 && e.ord in 1..MAX_SEASON
        else -> false
    }

    /**
     * Whether a saved card book is valid (null) or what is wrong with it; a backup with a damaged book is refused whole
     * and the save is not touched (ChatGPT F01: bounds first, so nothing large is ever allocated or summed in Int).
     * [approved]: milestone grants approved (G05/G19); while not, any milestone state is refused (ChatGPT F03).
     */
    fun problem(c: CardBook, approved: Boolean = MILESTONES_APPROVED): String? {
        if (c.version !in 0..VERSION) return "cards from a newer version of Hobbies"
        if (c.from < 0 || c.seq < 0 || c.msFrom < 0 || c.crafts < 0 || c.lcp < 0 || c.rec < 0) return "an invalid card time or count"
        if (c.version == 0 && (c.from != 0L || c.seq != 0L || c.lcp != 0L || c.rec != 0L || c.legacy.isNotEmpty() || c.acq.isNotEmpty() || c.used.isNotEmpty() || c.ents.isNotEmpty() || c.folded.isNotEmpty() || c.msFrom != 0L || c.msBase.isNotEmpty()))
            return "card records without a start"
        if (c.version >= VERSION && c.from <= 0) return "card records without a start"
        // Bounds (folding keeps real books far below these).
        if (c.acq.size > FOLD_AT || c.used.size > FOLD_AT || c.folded.size > MAX_FOLDED || c.legacy.size > MAX_FOLDED || c.cat.size > MAX_FOLDED ||
            c.ents.size > MAX_FOLDED || c.msBase.size > MAX_FOLDED || c.seen.size > MAX_FOLDED || c.spoil.size > 100) return "a card book that is too large"
        // P5-14 (D229): the craft counter and pity counters (an older app refuses them as "from a newer version").
        Crafting.problem(c)?.let { return it }
        if (c.legacy.any { (k, n) -> k.isBlank() || n <= 0 || n > MAX_COUNT }) return "an invalid legacy card count"
        if (c.acq.any { it.card.isBlank() || it.ref.isBlank() || it.src !in SOURCES || it.luck !in 0..Perk.LUCKY.max || it.at < 0 }) return "an invalid card record"
        if (c.used.any { it.card.isBlank() || it.ref.isBlank() || it.n <= 0 || it.n > MAX_COUNT || it.why !in USE_WHY || it.at < 0 }) return "an invalid card record"
        if (c.folded.any { f -> f.card.isBlank() || f.n <= 0 || f.n > MAX_COUNT || f.first > f.last ||
                (if (f.src.startsWith("-")) f.src.removePrefix("-") !in USE_WHY else f.src !in SOURCES) }) return "an invalid card record"
        if (c.folded.groupBy { it.card to it.src }.any { it.value.size > 1 }) return "an invalid card record"
        // ChatGPT F03: while milestone grants are not approved, no milestone state at all (an imported msFrom never
        // switches provisional rewards on).
        if (!approved && (c.msFrom != 0L || c.msBase.isNotEmpty() || c.ents.isNotEmpty() || c.cat.isNotEmpty()))
            return "milestone cards from a newer version of Hobbies"
        for ((id, e) in c.ents) {
            if (e.id != id || e.kind !in MS_KINDS || e.card != cardOf(id) || e.item <= 0 || e.run < 1 || e.ord < 0 || e.at < 0) return "a milestone card whose id doesn't match it"
            if (id != entId(e.kind, e.item, e.run, e.ord)) return "a milestone card whose id doesn't match it"
            // ChatGPT D338 F03: semantic checks (no other layer has them): a kind this version grants, the only ordinal
            // that kind can have, and a grant no older than the milestone start (a card earned before it can't exist).
            if (e.kind !in GRANT_KINDS) return "a milestone card of an unsupported kind"
            if (!ordOk(e)) return "a milestone card for a moment that can't exist"
            if (e.at < MS_FROM) return "a milestone card from before milestone cards started"
            if (runCatching { Rarity.valueOf(e.rarity) }.isFailure) return "a milestone card of an unknown rarity"
            // D338: the rarity is the numbers card's rule for its kind (never a hand-made upgrade).
            if (e.rarity != rarityOf(e.kind).name) return "a milestone card of the wrong rarity"
            val line = c.cat[e.card] ?: return "a milestone card without its catalog line"
            if (line.kind != e.kind || line.rarity != e.rarity || line.item != e.item) return "a milestone card that doesn't match its catalog line"
        }
        // D338: the only start this app knows is the owner's fixed one (an imported or hand-made start is unsupported).
        if (c.msFrom != 0L && c.msFrom != MS_FROM) return "an unsupported milestone start"
        if (c.ents.isNotEmpty() && c.msFrom <= 0) return "milestone cards while they are switched off"
        if (c.msBase.isNotEmpty() && c.msFrom <= 0) return "milestone cards while they are switched off"
        if (c.msBase.any { (k, v) -> k.isBlank() || v < 0 || v > 100_000 }) return "an invalid milestone baseline"
        for ((k, cat) in c.cat) {
            if (!safeNewId(k)) return "a card with an invalid id"
            if (cat.kind !in GRANT_KINDS && cat.kind !in setOf("booster", "mythic", "craft")) return "a card of an unknown kind"
            // D338 review F2: a milestone catalog line is display only (name, kind, rarity): the online row carries it
            // without the phone-only entitlement, so it may stand alone; its rarity is still Rule A's for its kind.
            if (cat.kind in MS_KINDS && cat.rarity != rarityOf(cat.kind).name) return "a card with an invalid catalog line"
            if (cat.kind !in MS_KINDS) return "a card from a newer version of Hobbies" // boosters / mythic / crafts come later
            if (runCatching { Rarity.valueOf(cat.rarity) }.isFailure || cat.item < 0 || cat.name.length > 120) return "a card with an invalid catalog line"
        }
        if (c.fav.size > FAV_MAX || c.fav.toSet().size != c.fav.size || c.fav.any { it.isBlank() }) return "an invalid favourites cabinet"
        if (c.seen.toSet().size != c.seen.size || c.seen.any { it.isBlank() }) return "an invalid list of revealed cards"
        if (c.spoil.any { (k, v) -> k.isBlank() || v !in SPOIL_MODES }) return "an invalid spoiler setting"
        return null
    }

    /**
     * The whole hero's cards (a backup check): the book is valid, counts are in range, the new-id guard holds for every
     * owned card, and (ChatGPT F01) a rolled-out book explains every count exactly (`legacy + acq - used = stickers`).
     * Every writer keeps it so in the same write (HeroBook update, load clean-up, online replace, restore clean-up).
     */
    /** Counts a card book can explain exactly: no blank id, nothing below 0 or above [MAX_COUNT]. */
    fun countsOk(st: RpgState): Boolean = st.stickers.none { (k, n) -> k.isBlank() || n < 0 || n > MAX_COUNT }

    fun problem(st: RpgState, approved: Boolean = MILESTONES_APPROVED): String? {
        problem(st.cards, approved)?.let { return it }
        // Review A-F1: a hero that hasn't rolled out yet (every older save) is never refused for an odd count it may
        // already carry; it just never rolls out (countsOk). Only a rolled-out book needs exact, valid counts.
        if (active(st.cards) && !countsOk(st)) return "an invalid card count"
        if (st.stickers.any { (_, n) -> n > MAX_COUNT }) return "an invalid card count"
        val bad = st.stickers.keys.firstOrNull { it.startsWith(KIND + "_") && !safeNewId(it) }
        if (bad != null) return "a card with an invalid id"
        if (!invariant(st)) return "card records that don't match the card counts"
        Crafting.problem(st)?.let { return it }
        for (e in st.cards.ents.values) if ((e.id in st.claimed) == e.revoked) return "a milestone card whose claim doesn't match it"
        return null
    }
}
