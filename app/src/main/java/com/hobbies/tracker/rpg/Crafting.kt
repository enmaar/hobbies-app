package com.hobbies.tracker.rpg

/**
 * P5-14 (design `P5-11-14_design.md` §3.7, D229/D230; numbers = owner card "Mid + pity, Deity not craftable",
 * 2026-12-16 00:14 UTC, G05/G19, from the P5-14 simulation): crafting and fair completion. Pure (no Android), so the phone
 * and the unit tests run the same rules.
 *
 * - **Craft** ([quote], [craft]): pick a missing sticker card, see the exact cost (gold plus spare copies of the same
 *   rarity), confirm, get exactly that card. No dice. Spares are copies above one, the most-copied card first (then by id):
 *   the last copy of a card is never taken, and spending spares gives no gold back (each duplicate already paid its refund
 *   once, D10). One ledger entry `craft:<n>:<nonce>` (class [Ledger.CRAFT]) in one save; the card records (P5-11) book the crafted
 *   copy (`craft`) and the spares (`used`, why `craft`) in the same save. A stale quote (anything changed since it was
 *   shown: price, spares, gold, ownership) is refused with nothing written.
 * - **Undo** ([undo]) within [UNDO_MS]: the last craft goes back exactly (gold and spares back, the card out) as one linked
 *   correction `undo:craft:<n>:<nonce>`, only while no later entry touched those cards (so no duplicate refund can be kept).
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

    /**
     * ChatGPT F01: a craft's ledger ref is `craft:<n>:<nonce>` ([n] = the hero's craft count after it, [nonce] = 16 random
     * hex). A restore of an older backup rewinds the count, so the next craft gets an [n] used before; the nonce keeps the
     * ref (and its Undo `undo:craft:…`) unique for ever, also across restores and online recoveries.
     */
    fun ref(n: Int, nonce: String) = "craft:$n:$nonce"

    private val REF = Regex("^craft:([1-9][0-9]{0,6}):([0-9a-f]{16})$")

    /** The count part of a valid craft ref, else null. */
    fun countOf(ref: String): Int? = REF.matchEntire(ref)?.groupValues?.get(1)?.toIntOrNull()

    fun newNonce(): String {
        val b = ByteArray(8).also { java.security.SecureRandom().nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }
    }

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
        return st.stickers.filter { (id, _) -> Stickers.card(id)?.rarity == r }
            .map { (id, n) -> id to n - 1 - (revocable[id] ?: 0) }.filter { it.second > 0 }
            .sortedWith(compareBy({ -it.second }, { it.first }))
    }

    /** The cost of [id] now, or null when it isn't a craftable card at all (not a sticker card). */
    fun quote(st: RpgState, id: String, now: Long): Quote? {
        // P5-14b: card pack cards too (a current card of an installed pack; retired or removed ones can't be made).
        val s = Stickers.card(id) ?: return null
        val r = s.rarity
        val base = GOLD[r]
        val missing = Stickers.inCollection(s).count { (st.stickers[it.id] ?: 0) <= 0 }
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
            s.pack != null && !PackCatalog.craftable(s) -> "This card's pack was removed, or the card isn't in its newest version."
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
    fun craft(st: RpgState, shown: Quote, now: Long, nonce: String = newNonce()): Result {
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
        val r = ref(n, nonce)
        if (countOf(r) != n || st.ledger.entries.any { it.ref == r || it.link == r }) return Result.No("Something changed. Look at the price again.")
        val before = Ledger.ensure(st, now, "update")
        val after = before.copy(gold = before.gold - q.gold, stickers = stickers, cards = before.cards.copy(crafts = n))
        val booked = Ledger.record(before, after, r, Ledger.CRAFT, now)
        return Result.Ok(Cards.note(booked, now), "Crafted! You can undo it for 5 minutes.")
    }

    /** The last craft if it can still be undone at [now] (its ledger entry), else null. */
    fun undoable(st: RpgState, now: Long): LedgerEntry? {
        val n = st.cards.crafts
        if (n <= 0 || !Cards.active(st.cards)) return null
        val l = st.ledger.entries
        // The last craft booked, and only while it is the hero's latest craft (its count is the hero's).
        val e = l.lastOrNull { it.cls == Ledger.CRAFT }?.takeIf { countOf(it.ref) == n } ?: return null
        val r = e.ref
        if (now - e.at !in 0 until UNDO_MS) return null
        if (l.any { it.cls == Ledger.CORRECTION && it.link == r }) return null
        val keys = e.d.stickers.keys
        if (l.any { it.seq > e.seq && it.d.stickers.keys.any { k -> k in keys } }) return null
        for ((k, d) in e.d.stickers) if ((st.stickers[k] ?: 0) - d < 0) return null
        if (e.d.gold > 0 || e.d.earned != 0) return null
        return e
    }

    /**
     * Undo of the last craft within [UNDO_MS]: gold and spares back, the card out, one linked correction. ChatGPT F02:
     * [expected] = the craft the Undo button was shown for (its ref); any other craft (a later one, or another hero's) is
     * refused with nothing written.
     */
    fun undo(st: RpgState, now: Long, expected: String): Result {
        val e = undoable(st, now)?.takeIf { it.ref == expected } ?: return Result.No("This craft can't be undone any more.")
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
     * counters. Deterministic: the missing card is picked from the hero's seed and the event id. ChatGPT F03: a protected
     * surprise's mark keeps the card it gave (`x:<event>#<card>`), and its redo gives exactly that card again (a
     * duplicate by then pays its ordinary refund), whatever the collection looks like now.
     */
    fun protect(got: Sticker, eventId: String, have: Map<String, Int>, pity: Map<String, Int>, seed: Long, redo: Boolean = false): Pair<Sticker, Map<String, Int>> {
        if (Stickers.byId[got.id] == null) return got to pity
        val key = got.rarity.name
        val frozen = markOf(pity, eventId)
        // ChatGPT F03: the frozen outcome itself (counters untouched).
        if (frozen != null) return (Stickers.byId[frozen] ?: got) to pity
        // Review A-F1/B-F1: a redo (the same surprise paid again after its Undo) is the frozen outcome: it never moves the
        // counters, so Undo + add again can't farm them. Only a drop that was protected the first time is protected again.
        if (redo) return got to pity
        if ((have[got.id] ?: 0) <= 0) return got to (if (redo) pity else pity - key) // a new card of this rarity: the run starts over
        val n = pity[key] ?: 0
        if (n < PITY_AFTER) return got to (pity + (key to n + 1))
        val miss = Stickers.ofRarity(got.rarity).filter { (have[it.id] ?: 0) <= 0 }.sortedBy { it.id }
        if (miss.isEmpty()) return got to pity // that rarity is complete: an ordinary duplicate
        val x = miss[kotlin.random.Random((seed xor eventId.hashCode().toLong()) * 131 + 17).nextInt(miss.size)]
        var p = pity - key
        if (Surprises.isSurprise(eventId)) p = withMark(p, MARK + eventId + "#" + x.id)
        return x to p
    }

    /** The card a protected [eventId] gave (its mark), else null. */
    fun markOf(pity: Map<String, Int>, eventId: String): String? = pity.keys.firstNotNullOfOrNull { k ->
        val (ev, card) = splitMark(k) ?: return@firstNotNullOfOrNull null
        card.takeIf { ev == eventId }
    }

    /** `x:<event>#<card>` as event to card (the card id never holds `#`), else null. */
    private fun splitMark(k: String): Pair<String, String>? {
        if (!k.startsWith(MARK)) return null
        val i = k.lastIndexOf('#')
        if (i <= MARK.length || i == k.length - 1) return null
        return k.substring(MARK.length, i) to k.substring(i + 1)
    }

    /**
     * ChatGPT F05: the marks are ranked 1..[MARKS_MAX] (1 = oldest) and renumbered on every add, so their values never
     * grow (no overflow, whatever a saved book holds); the oldest beyond [MARKS_MAX] go.
     */
    private fun withMark(p: Map<String, Int>, mark: String): Map<String, Int> {
        val old = p.filterKeys { it.startsWith(MARK) && it != mark }.entries.sortedWith(compareBy({ it.value }, { it.key })).map { it.key }
        val order = (old + mark).takeLast(MARKS_MAX)
        return p.filterKeys { !it.startsWith(MARK) } + order.mapIndexed { i, k -> k to i + 1 }
    }

    /**
     * Review F4/F5, ChatGPT F05: the crafting entries of the ledger (checked on every backup, restore and load):
     * every craft has a valid ref (`craft:<n>:<nonce>`), a count not above the hero's, its own count and ref, spends gold
     * without earning any, and makes exactly one card; every craft Undo is `undo:<craft ref>`, at most one per craft, later
     * than it and its exact reverse (a craft folded away before it can't be compared: the Undo must then come after the
     * fold and have a craft's reverse shape).
     */
    fun problem(st: RpgState): String? {
        val bad = "invalid card crafting records"
        val l = st.ledger.entries
        val crafts = HashMap<String, LedgerEntry>()
        val counts = HashSet<Int>()
        for (e in l) {
            if (e.cls == Ledger.CRAFT) {
                val n = countOf(e.ref) ?: return bad
                if (n > st.cards.crafts || !counts.add(n) || crafts.put(e.ref, e) != null) return bad
                if (e.d.gold > 0 || e.d.earned != 0 || e.link != null) return bad
                if (e.d.stickers.values.count { it == 1 } != 1 || e.d.stickers.values.any { it == 0 || it > 1 }) return bad
            } else if (e.ref.startsWith("craft:")) return bad
        }
        val undone = HashSet<String>()
        for (e in l) {
            val link = e.link
            if (link == null || !link.startsWith("craft:")) { if (e.ref.startsWith("undo:craft:")) return bad; continue }
            val n = countOf(link) ?: return bad
            if (e.cls != Ledger.CORRECTION || e.ref != "undo:$link" || !undone.add(link)) return bad
            val c = crafts[link]
            if (e.d.gold < 0 || e.d.earned != 0) return bad
            // Its craft was folded into the checkpoint (the fold keeps seqs, not entries): this Undo comes after the fold
            // and has a craft's reverse shape (one card out, spares back). An Undo whose craft simply isn't there is refused.
            if (c == null) {
                val cp = st.ledger.cp
                if (cp == null || cp.folded <= 0 || e.seq <= cp.foldedLast || n > st.cards.crafts) return bad
                if (e.d.stickers.values.count { it == -1 } != 1 || e.d.stickers.values.any { it == 0 || it < -1 }) return bad
                continue
            }
            if (e.seq <= c.seq || e.d.gold != -c.d.gold || e.d.earned != 0) return bad
            if (e.d.stickers != c.d.stickers.mapValues { -it.value }) return bad
        }
        return null
    }

    /** A saved book's crafting fields: null = valid, else what is wrong (the backup is refused whole). */
    fun problem(c: CardBook): String? {
        if (c.crafts !in 0..MAX_CRAFTS) return "an invalid craft count"
        if ((c.crafts > 0 || c.pity.isNotEmpty()) && !Cards.active(c)) return "card crafting without a card book"
        val names = Rarity.entries.map { it.name }.toSet()
        val ranks = HashSet<Int>()
        val events = HashSet<String>()
        for ((k, v) in c.pity) when {
            k in names -> if (v !in 1..PITY_AFTER) return "an invalid pity counter"
            k.startsWith(MARK) -> {
                // ChatGPT F05: a mark is `x:<event>#<card>`, ranked 1..MARKS_MAX, each rank and event once. Verifier L2: the card
                // need not be in today's catalog (a later catalog change must never make every backup fail; [protect]
                // falls back to the drop itself for an unknown card).
                val (ev, card) = splitMark(k) ?: return "an invalid pity counter"
                if (k.length > 200 || ev.isBlank() || card.isBlank() || card.length > 100) return "an invalid pity counter"
                if (v !in 1..MARKS_MAX || !ranks.add(v) || !events.add(ev)) return "an invalid pity counter"
            }
            else -> return "an invalid pity counter"
        }
        return null
    }
}
