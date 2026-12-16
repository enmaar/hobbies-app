package com.hobbies.tracker.rpg

/**
 * P5-14 (design `P5-11-14_design.md` §3.7, D229/D230; numbers = owner card "Mid + pity, Deity not craftable",
 * 2026-12-16 00:14 UTC, G05/G19, from the P5-14 simulation): crafting and fair completion. Pure (no Android), so the phone
 * and the unit tests run the same rules.
 *
 * - **Craft** ([quote], [craft]): pick a missing sticker card, see the exact cost (gold plus spare copies of the same
 *   rarity), confirm, get exactly that card. No dice. Spares are copies above one, the most-copied card first (then by id):
 *   the last copy of a card is never taken, and spending spares gives no gold back (each duplicate already paid its refund
 *   once, D10). One ledger entry `craft:<n>` (class [Ledger.CRAFT]) in one save; the card records (P5-11) book the crafted
 *   copy (`craft`) and the spares (`used`, why `craft`) in the same save. A stale quote (anything changed since it was
 *   shown: price, spares, gold, ownership) is refused with nothing written.
 * - **Undo** ([undo]) within [UNDO_MS]: the last craft goes back exactly (gold and spares back, the card out) as one linked
 *   correction `undo:craft:<n>`, only while no later entry touched those cards (so no duplicate refund can be kept).
 * - **Pity** ([protect], earned drops only): after [PITY_AFTER] duplicates of one rarity in a row, the next duplicate of
 *   that rarity becomes a missing card of the same rarity (rarity and odds unchanged; nothing when that rarity is complete).
 *   Counters start at zero with this version (rule 5: from now on; history never pays again). A protected surprise is
 *   marked, so its redo after an Undo is protected again (the frozen outcome).
 * - **Near-complete ½**: a set with at most [NEAR_MISSING] cards missing costs half the gold. Deity is not craftable.
 * - **Shop pack retired** (D230): no screen sells the gold-bought random pack any more; its history (`shop:pack:*`,
 *   `packsOpened`) stays.
 */
object Crafting {
    /** Owner numbers card "mid" (G05/G19): gold per rarity. Deity is not craftable (achievements only). */
    val GOLD: Map<Rarity, Int> = mapOf(Rarity.COMMON to 60, Rarity.RARE to 180, Rarity.VERY_RARE to 500, Rarity.EPIC to 1200, Rarity.LEGENDARY to 3000)
    /** Spare copies of the same rarity per craft. */
    val SPARES: Map<Rarity, Int> = mapOf(Rarity.COMMON to 2, Rarity.RARE to 2, Rarity.VERY_RARE to 2, Rarity.EPIC to 1, Rarity.LEGENDARY to 1)
    /** Near-complete fallback: a set with this many cards missing or fewer costs half the gold. */
    const val NEAR_MISSING = 3
    /** Duplicates of one rarity in a row before the next one is turned into a missing card. */
    const val PITY_AFTER = 5
    const val UNDO_MS = 5 * 60_000L
    /** The pity map's marker keys (a protected surprise, for its redo) and how many are kept (the newest). */
    const val MARK = "x:"
    const val MARKS_MAX = 20
    /** A sane bound for the craft counter in a saved book. */
    const val MAX_CRAFTS = 1_000_000

    fun craftable(r: Rarity): Boolean = r in GOLD

    fun ref(n: Int) = "craft:$n"

    /**
     * What a craft of [card] costs now. [why] null = it can be crafted; otherwise the plain reason (shown as is).
     * [spares] = the exact copies it takes (card id to copies), in the order taken.
     */
    data class Quote(
        val card: String,
        val rarity: Rarity,
        val gold: Int,
        val near: Boolean,
        val need: Int,
        val spares: List<Pair<String, Int>>,
        val have: Int,
        val why: String?,
    )

    sealed interface Result {
        data class Ok(val st: RpgState, val text: String) : Result
        data class No(val why: String) : Result
    }

    /**
     * Spare copies of [r]: sticker cards with more than one copy, the most-copied first, then by id. Review B-F2: a copy a
     * surprise gave less than [Surprises.UNDO_WINDOW_MS] ago can still be taken back by that log's Undo, so it is never
     * offered as a spare (a later take-back could otherwise remove a card's last copy).
     */
    fun sparesOf(st: RpgState, r: Rarity, now: Long): List<Pair<String, Int>> {
        val revocable = HashMap<String, Int>()
        st.recentSurprises.values.forEach { g -> val k = g.sticker; if (k != null && now - g.at < Surprises.UNDO_WINDOW_MS) revocable[k] = (revocable[k] ?: 0) + 1 }
        return st.stickers.filter { (id, _) -> Stickers.byId[id]?.rarity == r }
            .map { (id, n) -> id to n - 1 - (revocable[id] ?: 0) }.filter { it.second > 0 }
            .sortedWith(compareBy({ -it.second }, { it.first }))
    }

    /** The cost of [id] now, or null when it isn't a craftable card at all (not a sticker card). */
    fun quote(st: RpgState, id: String, now: Long): Quote? {
        val s = Stickers.byId[id] ?: return null
        val r = s.rarity
        val base = GOLD[r]
        val missing = Stickers.inSet(s.set).count { (st.stickers[it.id] ?: 0) <= 0 }
        val near = base != null && missing in 1..NEAR_MISSING
        val gold = if (base == null) 0 else if (near) base / 2 else base
        val need = SPARES[r] ?: 0
        val pool = sparesOf(st, r, now)
        val have = pool.sumOf { it.second }
        val take = ArrayList<Pair<String, Int>>()
        var todo = need
        for ((k, n) in pool) { if (todo == 0) break; val t = minOf(todo, n); take += k to t; todo -= t }
        val why = when {
            !Cards.active(st.cards) -> "Your card book isn't ready yet. Earn any reward first."
            (st.stickers[id] ?: 0) > 0 -> "You already own this card."
            base == null -> "${r.label} cards come only from real achievements."
            have < need -> "You need $need spare ${r.label.lowercase()} ${if (need == 1) "copy" else "copies"} (you have $have)."
            st.gold < gold -> "You need $gold gold."
            else -> null
        }
        return Quote(id, r, gold, near, need, if (why == null) take else emptyList(), have, why)
    }

    /**
     * The craft itself, on the hero under the store lock. [shown] = the quote the user confirmed: anything different now
     * (price, spares, gold, ownership) refuses it and nothing is written.
     */
    fun craft(st: RpgState, shown: Quote, now: Long): Result {
        val q = quote(st, shown.card, now) ?: return Result.No("This card can't be crafted.")
        q.why?.let { return Result.No(it) }
        if (q != shown) return Result.No("Something changed. Look at the price again.")
        val stickers = st.stickers.toMutableMap()
        for ((k, n) in q.spares) {
            val left = (stickers[k] ?: 0) - n
            // Never the last copy (sparesOf only offers copies above one; checked again here).
            if (left < 1) return Result.No("Something changed. Look at the price again.")
            stickers[k] = left
        }
        stickers[q.card] = 1
        val n = st.cards.crafts + 1
        if (n > MAX_CRAFTS) return Result.No("This card can't be crafted.")
        val before = Ledger.ensure(st, now, "update")
        val after = before.copy(gold = before.gold - q.gold, stickers = stickers, cards = before.cards.copy(crafts = n))
        val booked = Ledger.record(before, after, ref(n), Ledger.CRAFT, now)
        return Result.Ok(Cards.note(booked, now), "Crafted! You can undo it for 5 minutes.")
    }

    /** The last craft if it can still be undone at [now] (its ledger entry), else null. */
    fun undoable(st: RpgState, now: Long): LedgerEntry? {
        val n = st.cards.crafts
        if (n <= 0 || !Cards.active(st.cards)) return null
        val r = ref(n)
        val l = st.ledger.entries
        val e = l.lastOrNull { it.ref == r && it.cls == Ledger.CRAFT } ?: return null
        if (now - e.at !in 0 until UNDO_MS) return null
        if (l.any { it.cls == Ledger.CORRECTION && it.link == r }) return null
        val keys = e.d.stickers.keys
        if (l.any { it.seq > e.seq && it.d.stickers.keys.any { k -> k in keys } }) return null
        for ((k, d) in e.d.stickers) if ((st.stickers[k] ?: 0) - d < 0) return null
        if (e.d.gold > 0 || e.d.earned != 0) return null
        return e
    }

    /** Undo of the last craft within [UNDO_MS]: gold and spares back, the card out, one linked correction. */
    fun undo(st: RpgState, now: Long): Result {
        val e = undoable(st, now) ?: return Result.No("This craft can't be undone any more.")
        val stickers = st.stickers.toMutableMap()
        for ((k, d) in e.d.stickers) { val v = (stickers[k] ?: 0) - d; if (v > 0) stickers[k] = v else stickers.remove(k) }
        val after = st.copy(gold = st.gold - e.d.gold, stickers = stickers)
        val booked = Ledger.record(st, after, "undo:${e.ref}", Ledger.CORRECTION, now, link = e.ref)
        return Result.Ok(Cards.note(booked, now), "Undone. Your gold and spare copies are back.")
    }

    // ------------------------------------------------------------------ pity (earned drops only)

    /** Whether pity runs for a reward round on [st] (a rolled-out card book; never the hero's first, set-up round). */
    fun pityOn(st: RpgState, firstTime: Boolean): Boolean = !firstTime && Cards.active(st.cards)

    /**
     * Duplicate protection for one earned drop [got] of event [eventId], with [have] the counts so far in this round and
     * [pity] the counters (rarity name -> duplicates in a row; markers `x:<event>`). Returns the card to give and the new
     * counters. Deterministic: the missing card is picked from the hero's seed and the event id.
     */
    fun protect(got: Sticker, eventId: String, have: Map<String, Int>, pity: Map<String, Int>, seed: Long, redo: Boolean = false): Pair<Sticker, Map<String, Int>> {
        if (Stickers.byId[got.id] == null) return got to pity
        val key = got.rarity.name
        val mark = MARK + eventId
        val forced = mark in pity
        // Review A-F1/B-F1: a redo (the same surprise paid again after its Undo) is the frozen outcome: it never moves the
        // counters, so Undo + add again can't farm them. Only a drop that was protected the first time is protected again.
        if (redo && !forced) return got to pity
        if ((have[got.id] ?: 0) <= 0) return got to (if (redo) pity else pity - key) // a new card of this rarity: the run starts over
        val n = pity[key] ?: 0
        if (!forced && n < PITY_AFTER) return got to (pity + (key to n + 1))
        val miss = Stickers.ofRarity(got.rarity).filter { (have[it.id] ?: 0) <= 0 }.sortedBy { it.id }
        if (miss.isEmpty()) return got to pity // that rarity is complete: an ordinary duplicate
        val x = miss[kotlin.random.Random((seed xor eventId.hashCode().toLong()) * 131 + 17).nextInt(miss.size)]
        var p = if (forced) pity else pity - key
        if (!forced && Surprises.isSurprise(eventId)) p = withMark(p, mark)
        return x to p
    }

    private fun withMark(p: Map<String, Int>, mark: String): Map<String, Int> {
        val marks = p.filterKeys { it.startsWith(MARK) }
        val next = (marks.values.maxOrNull() ?: 0) + 1
        val keep = (marks + (mark to next)).entries.sortedByDescending { it.value }.take(MARKS_MAX).associate { it.key to it.value }
        return p.filterKeys { !it.startsWith(MARK) } + keep
    }

    /** Review F4/F5: the craft counter is never below the highest `craft:<n>` in the ledger (refs are never reused). */
    fun problem(st: RpgState): String? {
        val top = st.ledger.entries.asSequence().filter { it.cls == Ledger.CRAFT }.mapNotNull { it.ref.removePrefix("craft:").toIntOrNull() }.maxOrNull() ?: 0
        return if (st.cards.crafts < top) "an invalid craft count" else null
    }

    /** A saved book's crafting fields: null = valid, else what is wrong (the backup is refused whole). */
    fun problem(c: CardBook): String? {
        if (c.crafts !in 0..MAX_CRAFTS) return "an invalid craft count"
        if ((c.crafts > 0 || c.pity.isNotEmpty()) && !Cards.active(c)) return "card crafting without a card book"
        val names = Rarity.entries.map { it.name }.toSet()
        var marks = 0
        for ((k, v) in c.pity) when {
            k in names -> if (v !in 1..PITY_AFTER) return "an invalid pity counter"
            k.startsWith(MARK) && k.length > MARK.length && k.length <= 200 -> { marks++; if (v < 1) return "an invalid pity counter" }
            else -> return "an invalid pity counter"
        }
        if (marks > MARKS_MAX) return "an invalid pity counter"
        return null
    }
}
