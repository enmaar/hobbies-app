package com.hobbies.tracker.rpg

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * P4-07 (D139): the hero's balances, or a change of them. Maps hold only non-zero values, in key order, so two equal
 * balances are always equal objects (and encode the same way in a backup seal).
 */
@Serializable
data class Bal(
    val gold: Int = 0,
    val earned: Int = 0,
    val shards: Int = 0,
    val freezes: Int = 0,
    val packs: Int = 0,
    val home: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val perks: Map<String, Int> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val stickers: Map<String, Int> = emptyMap(),
) {
    operator fun plus(o: Bal) = Bal(gold + o.gold, earned + o.earned, shards + o.shards, freezes + o.freezes, packs + o.packs, home + o.home, add(perks, o.perks, 1), add(stickers, o.stickers, 1))
    operator fun minus(o: Bal) = Bal(gold - o.gold, earned - o.earned, shards - o.shards, freezes - o.freezes, packs - o.packs, home - o.home, add(perks, o.perks, -1), add(stickers, o.stickers, -1))
    val isZero: Boolean get() = this == Bal()

    companion object {
        fun clean(m: Map<String, Int>): Map<String, Int> = m.filterValues { it != 0 }.toSortedMap()
        private fun add(a: Map<String, Int>, b: Map<String, Int>, sign: Int): Map<String, Int> {
            if (b.isEmpty()) return clean(a)
            val out = a.toMutableMap()
            for ((k, v) in b) out[k] = (out[k] ?: 0) + sign * v
            return clean(out)
        }
    }
}

/**
 * P4-07 (D139): one change of the hero's balances, with where it came from. [ref] is the reward's existing stable id
 * (`drop:…`, `kill:…`, `chest:…`, `level:…` …) or a derived text id for other actions (`shop:home:3`, `perk:SCHOLAR:2`,
 * `undo:chest:<log>:1`, `fix:stickers:v1`, `drift:<seq>`) (D128). [cls] is the D140 class. [d] is the exact change.
 */
@Serializable
data class LedgerEntry(
    val seq: Long,
    val ref: String,
    val cls: String,
    val at: Long,
    val d: Bal = Bal(),
    /** Gold given back for a duplicate sticker (already inside [d]). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val refund: Int = 0,
    /** The game day a surprise counted for. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val day: String? = null,
    /** For a correction: the entry ref it takes back. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val link: String? = null,
    /** Short reason (drift, compensation). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val note: String? = null,
    /** The reward rules in force (1 = the rules as they were at P4-07; rates unchanged). */
    val rule: Int = Ledger.RULE,
)

/**
 * P4-07 (D141): the hero exactly as the ledger found it ([why]: `update`, `restore` or `recovery`), and later the
 * entries folded into it. Unknown history before it stays unknown (no invented dates or acquisitions).
 */
@Serializable
data class LedgerCheckpoint(
    val at: Long = 0,
    val why: String = "",
    val bal: Bal = Bal(),
    /** How many reward ids were claimed then, and a SHA-256 of them (sorted, one per line). */
    val claimed: Int = 0,
    val claimedHash: String = "",
    val level: Int = 0,
    val peakLevel: Int = 0,
    /** The XP book's total then (D31): XP stays derived, this only records it. */
    val xpBook: Double = 0.0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val folded: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val foldedFirst: Long = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val foldedLast: Long = 0,
    /** SHA-256 chain over every folded batch: sha256(previous hash + the batch's entries as JSON). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val foldedHash: String = "",
    /**
     * P5-02b (Phase 4 audit item 7, P4-07 A-F3): the reward ids whose payment was folded into this checkpoint and still
     * stands (net once), each as [Ledger.idHash], sorted. A second payment of such an id after the fold is caught by
     * invariant 2 ("twice:"), and a later correction of it nets against it. Only folds from P5-02b on fill it.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val foldedIds: List<String> = emptyList(),
)

/** P4-07 (D139, D141): the audit ledger in the hero file. [version] 0 = not started yet (any older file). */
@Serializable
data class RewardLedger(
    val version: Int = 0,
    /** The last seq given out (never reused, also not after a fold). */
    val seq: Long = 0,
    val cp: LedgerCheckpoint? = null,
    val entries: List<LedgerEntry> = emptyList(),
    /** How many drift entries were ever booked (also folded ones). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val drift: Int = 0,
    /**
     * P4-07 closeout (finding 5): what the D139 checks found on a write (`twice:<ref>` paid more than once net,
     * `unclaimed:<ref>` paid but not claimed), kept visible. Nothing is paid or taken back to repair them; a missing claim
     * is only claimed again, so the reward can't be paid a second time.
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val issues: List<String> = emptyList(),
)

/**
 * P4-07: the audit ledger (D139–D141). Pure: the phone ([RpgStore]) and the unit tests run exactly this code.
 *
 * Rewards are still derived from history and paid once per stable id (`claimed`, D20/D31, rule 5). The ledger only
 * records each change of the balances in the same hero write, and checks that the books balance:
 * 1. checkpoint + every entry = the balances now; 2. a reward id is paid at most once net; 3. every paid id is claimed.
 */
object Ledger {
    const val VERSION = 1
    const val RULE = 1
    /** Above this many entries the oldest [FOLD_N] are folded into the checkpoint. */
    const val FOLD_AT = 4000
    const val FOLD_N = 1000

    // D140 classes.
    const val LOOT = "encounter-loot"
    const val VICTORY = "encounter-victory"
    const val QUEST = "quest"
    const val RAID = "raid"
    const val SURPRISE = "surprise"
    const val LEVEL = "level"
    const val COMP = "compensation"
    const val SPEND = "spend"
    const val CORRECTION = "correction"
    const val DRIFT = "drift"
    /** P5-02b (D180, C05): a personal goal's one-time reward (pays nothing until the owner's numbers card). */
    const val GOAL = "goal"
    /** P5-03a (D184, C05): the day's first win (inside the surprise cap) and the quiet combo (own class). */
    const val FIRST_WIN = "first-win"
    const val COMBO = "combo"
    /** P5-10 (D219, the D139 class reserved for companions): an expedition gift. */
    const val COMPANION = "companion"

    /** P5-11 (D227, C05): a milestone card entitlement (own class, outside the surprise cap; off until `msFrom`). */
    const val MILESTONE_CARD = "milestone-card"
    /** Media cards A (D630): an earned or dropped media card. */
    const val MEDIA_CARD = "media-card"
    /** P5-14 (D229, the D140 class reserved for crafting): a craft (gold + spare copies for one chosen card). A spend, not a reward. */
    const val CRAFT = "craft"
    /** P6-09 (D430): a collection milestone (gold only on a set's completion). */
    const val COLLECTION = "collection"

    /** Classes whose refs are reward ids paid through `claimed` (checked for "at most once" and "claimed"). */
    private val REWARD = setOf(LOOT, VICTORY, QUEST, RAID, SURPRISE, LEVEL, COMP, GOAL, FIRST_WIN, COMBO, COMPANION, MILESTONE_CARD, COLLECTION, MEDIA_CARD)

    /** The D140 class of a reward event kind. */
    fun clsOf(kind: String): String = when (kind) {
        "drop" -> LOOT
        "kill", Encounters.WIN_KIND -> VICTORY
        "quest", "questall" -> QUEST
        "raid" -> RAID
        "crit", "lucky", "chest" -> SURPRISE
        "level" -> LEVEL
        "comp" -> COMP
        "goal" -> GOAL
        DayWins.FIRST -> FIRST_WIN
        DayWins.COMBO -> COMBO
        Expeditions.KIND -> COMPANION
        CollectionBook.KIND -> COLLECTION
        else -> QUEST
    }

    private val canon = Json { encodeDefaults = true }

    fun balances(st: RpgState) = Bal(
        gold = st.gold, earned = st.goldEarned, shards = st.shards, freezes = st.freezesBought, packs = st.packsOpened,
        home = st.home, perks = Bal.clean(st.perks), stickers = Bal.clean(st.stickers),
    )

    /** P4-07 closeout: the most issues kept (the oldest go first). */
    const val ISSUES_KEEP = 50

    internal fun sha256(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** D141 migration: a checkpoint of [st] exactly as it is, once. Nothing else changes; again it does nothing. */
    fun ensure(st: RpgState, now: Long, why: String): RpgState {
        if (st.ledger.version >= VERSION) return st
        val cp = LedgerCheckpoint(
            at = now, why = why, bal = balances(st), claimed = st.claimed.size, claimedHash = sha256(st.claimed.sorted().joinToString("\n")),
            level = st.lastLevel, peakLevel = st.stable.peakLevel,
            xpBook = st.stable.xp.values.sumOf { it.xp } + st.stable.xpAdjust,
        )
        return st.copy(ledger = RewardLedger(version = VERSION, seq = 0, cp = cp))
    }

    /** Appends one entry for the change [d] that [st] already contains. [st] must have a checkpoint (see [ensure]). */
    fun post(st: RpgState, ref: String, cls: String, at: Long, d: Bal, refund: Int = 0, link: String? = null, day: String? = null, note: String? = null): RpgState {
        val l = st.ledger
        check(l.version >= VERSION) { "ledger not started" }
        val e = LedgerEntry(seq = l.seq + 1, ref = ref, cls = cls, at = at, d = d, refund = refund, day = day, link = link, note = note)
        return st.copy(ledger = l.copy(seq = e.seq, entries = l.entries + e, drift = l.drift + if (cls == DRIFT) 1 else 0))
    }

    /**
     * One action as a whole: [after] is [before] changed by the action. The difference of the balances becomes one
     * entry (none when nothing changed). [before] gets its checkpoint first if it has none.
     */
    fun record(before: RpgState, after: RpgState, ref: String, cls: String, at: Long, refund: Int = 0, link: String? = null, note: String? = null): RpgState {
        val b = ensure(before, at, "update")
        val withLedger = after.copy(ledger = b.ledger)
        val d = balances(after) - balances(before)
        // A correction is always written (also when it takes back a surprise that changed no balance), so the books show it.
        return if (d.isZero && link == null) withLedger else post(withLedger, ref, cls, at, d, refund = refund, link = link, note = note)
    }

    /** What the books say the balances are. */
    fun expected(l: RewardLedger): Bal = l.entries.fold(l.cp?.bal ?: Bal()) { acc, e -> acc + e.d }

    /** Net payments per reward id among the entries kept (payments minus corrections). */
    fun net(st: RpgState): Map<String, Int> {
        val out = mutableMapOf<String, Int>()
        // P5-02b (audit item 7): payments folded into the checkpoint that still stand, by hash, with their net count.
        val folded = foldedNet(st.ledger.cp?.foldedIds.orEmpty())
        val foldedFix = mutableMapOf<String, Int>()
        for (e in st.ledger.entries) {
            if (isPayment(e)) out[e.ref] = (out[e.ref] ?: 0) + 1
            // P4-07 closeout: a correction of a payment made before the checkpoint has no payment entry to net against; its
            // money is still in the balances check (invariant 1), not in this one. P5-02b: one of a folded payment nets
            // against that folded payment.
            if (e.cls == CORRECTION && e.link != null) {
                if (e.link in out) out[e.link] = (out[e.link] ?: 0) - 1
                else if (idHash(e.link) in folded) foldedFix[e.link] = (foldedFix[e.link] ?: 0) + 1
            }
        }
        if (folded.isNotEmpty()) for (ref in out.keys + foldedFix.keys) {
            val n = folded[idHash(ref)] ?: continue
            out[ref] = (out[ref] ?: 0) + n - (foldedFix[ref] ?: 0)
        }
        return out
    }

    /**
     * P5-02b closeout F05: the folded-id entries as hash -> net count. "h" = paid once net (every entry written before
     * the closeout), "h:n" = any other count (paid twice, or corrected below zero), so repeated folds keep the exact count.
     */
    internal fun foldedNet(ids: List<String>): Map<String, Int> = ids.associate { v ->
        val i = v.indexOf(':')
        if (i < 0) v to 1 else v.substring(0, i) to (v.substring(i + 1).toIntOrNull() ?: 1)
    }

    /**
     * P5-02b closeout F05: rewards whose payment was folded and still stands (net once or more) but whose claim is gone
     * are claimed again and noted, before anything is paid, so they are never paid a second time. A folded payment that
     * was corrected (net zero) is not touched: earning it again stays allowed.
     */
    fun reclaimFolded(st: RpgState, ids: Collection<String>): RpgState {
        val cp = st.ledger.cp ?: return st
        if (cp.foldedIds.isEmpty()) return st
        val todo = ids.filter { it !in st.claimed }.distinct()
        if (todo.isEmpty()) return st
        val n = net(st)
        val folded = foldedNet(cp.foldedIds)
        val found = todo.filter { id -> (n[id] ?: folded[idHash(id)] ?: 0) >= 1 }
        if (found.isEmpty()) return st
        val notes = found.map { "unclaimed:$it" }.filter { it !in st.ledger.issues }
        return st.copy(claimed = st.claimed + found, ledger = st.ledger.copy(issues = (st.ledger.issues + notes).takeLast(ISSUES_KEEP)))
    }

    private fun isPayment(e: LedgerEntry) = e.cls in REWARD && e.link == null && !e.ref.startsWith("fix:")

    /** P5-02b: a folded reward id as kept in the checkpoint (first 16 hex of its SHA-256; never the id itself). */
    fun idHash(ref: String): String = sha256(ref).take(16)

    class Audit(val ok: Boolean, val diff: Bal, val overPaid: List<String>, val unclaimed: List<String>)

    /** The three D139 checks. A hero without a ledger yet has nothing to check (ok). */
    fun audit(st: RpgState): Audit {
        if (st.ledger.version < VERSION) return Audit(true, Bal(), emptyList(), emptyList())
        val diff = balances(st) - expected(st.ledger)
        val n = net(st)
        val over = n.filterValues { it > 1 || it < 0 }.keys.sorted()
        val unclaimed = n.filterValues { it == 1 }.keys.filter { it !in st.claimed }.sorted()
        return Audit(diff.isZero, diff, over, unclaimed)
    }

    /**
     * P4-07 closeout (finding 5, final verification 3): a reward the ledger shows as paid (net once) but that isn't
     * claimed is claimed again, and one paid more than once net is noted; both stay visible as issues and no currency
     * moves. Run on every write ([guard]) and BEFORE a reward round works out what to pay ([RewardRound.prepare] and
     * [RewardRound.pay]), so a paid id with a lost claim is never paid a second time.
     */
    fun reconcileClaims(st: RpgState): RpgState {
        val a = audit(st)
        if (a.overPaid.isEmpty() && a.unclaimed.isEmpty()) return st
        val found = a.overPaid.map { "twice:$it" } + a.unclaimed.map { "unclaimed:$it" }
        val fresh = found.filter { it !in st.ledger.issues }
        if (fresh.isEmpty() && a.unclaimed.isEmpty()) return st
        return st.copy(claimed = st.claimed + a.unclaimed, ledger = st.ledger.copy(issues = (st.ledger.issues + fresh).takeLast(ISSUES_KEEP)))
    }

    /**
     * Every hero change on the phone passes here ([RpgStore] update): the checkpoint is made first if needed, a change
     * of the balances that no entry explains is booked as a visible `drift` entry (nothing is paid or taken back
     * because of it), and the oldest entries are folded when there are too many.
     */
    fun guard(before: RpgState, after: RpgState, now: Long): RpgState {
        // Nothing changed (same object or equal content): no checkpoint, no entry.
        if (after === before || after == before) return after
        var n = after
        if (n.ledger.version < VERSION) {
            val base = ensure(before, now, "update")
            n = n.copy(ledger = base.ledger)
        }
        val diff = balances(n) - expected(n.ledger)
        if (!diff.isZero) n = post(n, "drift:${n.ledger.seq + 1}", DRIFT, now, diff, note = "balances changed without an entry")
        // P4-07 closeout (finding 5): invariants 2 and 3 on every write too. A reward paid but not claimed is claimed again
        // (no currency: it only stops a second payment); one paid more than once net is noted. Both stay visible.
        n = reconcileClaims(n)
        // Folded until at most FOLD_AT entries are left, also after one write that added very many. A ledger without a
        // checkpoint (only a damaged file) can't be folded: noted as an issue, nothing paid or taken back (round 2 F1/F2).
        while (n.ledger.entries.size > FOLD_AT) {
            val f = fold(n)
            if (f === n || f.ledger.entries.size >= n.ledger.entries.size) {
                if ("nocheckpoint" !in n.ledger.issues) n = n.copy(ledger = n.ledger.copy(issues = (n.ledger.issues + "nocheckpoint").takeLast(ISSUES_KEEP)))
                break
            }
            n = f
        }
        return n
    }

    /** D141: the oldest [FOLD_N] entries go into the checkpoint (totals, count, seq range, SHA-256 chain). */
    fun fold(st: RpgState): RpgState {
        val l = st.ledger
        if (l.entries.size <= FOLD_AT || l.cp == null) return st
        val out = l.entries.take(FOLD_N)
        val keep = l.entries.drop(FOLD_N)
        val cp = l.cp
        val batch = canon.encodeToString(kotlinx.serialization.builtins.ListSerializer(LedgerEntry.serializer()), out)
        val folded = cp.copy(
            bal = out.fold(cp.bal) { acc, e -> acc + e.d },
            folded = cp.folded + out.size,
            foldedFirst = if (cp.folded == 0) out.first().seq else cp.foldedFirst,
            foldedLast = out.last().seq,
            foldedHash = sha256(cp.foldedHash + batch),
            foldedIds = foldIds(cp.foldedIds, out),
        )
        return st.copy(ledger = l.copy(cp = folded, entries = keep))
    }

    /**
     * P5-02b (audit item 7): the folded-id set after folding [out]: a reward id whose payments in the batch (plus an
     * earlier folded one) still stand net once or more is in it; one corrected back to zero leaves it.
     */
    internal fun foldIds(before: List<String>, out: List<LedgerEntry>): List<String> {
        // Closeout F05: exact net counts per id (the earlier folded count plus this batch); a correction counts only
        // against a payment known here (in the batch or folded before), as in [net].
        val m = foldedNet(before).toMutableMap()
        val seen = HashSet<String>()
        for (e in out) {
            if (isPayment(e)) { val h = idHash(e.ref); m[h] = (m[h] ?: 0) + 1; seen += h }
            if (e.cls == CORRECTION && e.link != null) {
                val h = idHash(e.link)
                if (h in m || h in seen) m[h] = (m[h] ?: 0) - 1
            }
        }
        return m.filterValues { it != 0 }.map { (h, n) -> if (n == 1) h else "$h:$n" }.sorted()
    }

    /**
     * D141: the hero as the online profile gets it (no ledger, no vault: phone only). P5-04a (D194): the identity text and
     * its pictures' asset ids + SHA-256 stay in (read-only for web and Claude); picture bytes are never in the hero file.
     */
    // P5-11 (D226, D335): the card book's provenance and entitlements stay on the phone too (Cards.forCloud).
    fun forCloud(st: RpgState): RpgState = st.copy(ledger = RewardLedger(), vault = RewardVault(), cards = Cards.forCloud(st.cards), wardrobe = Wardrobe.forCloud(st.wardrobe))

    /**
     * After an exact restore or a profile recovery ([why]): D142 (DEF-20) the untagged celebrations that came with the
     * file are not played again (tagged recap rewards keep their B17 rules), and a hero without a ledger gets its
     * checkpoint with that reason. A ledger in the file stays exactly as it is.
     */
    fun afterRestore(st: RpgState, at: Long, why: String): RpgState {
        // P4-07 closeout (finding 6): only celebrations from before the restore moment; one earned after it stays.
        val kept = st.pending.filter { it.item != null || it.at > at }
        // P5-03b: the same for the vault's big moments (kept as revealed lines; never played again).
        // Review B-6: on a profile recovery the vault is the phone's own (the online row has none): nothing to hide.
        val v = if (why == "recovery") st.vault else Vault.afterRestore(st.vault, at)
        return ensure(if (kept.size == st.pending.size && v === st.vault) st else st.copy(pending = kept, vault = v), at, why)
    }

    /** The read-only line for Settings › Backup & recovery, or null without a hero. */
    fun summary(st: RpgState): String? {
        if (st.cls == null) return null
        val l = st.ledger
        if (l.version < VERSION) return "Reward records start with your next reward"
        val n = (l.cp?.folded ?: 0) + l.entries.size
        val a = audit(st)
        val books = if (a.ok && a.overPaid.isEmpty() && a.unclaimed.isEmpty()) "books balance" else "books don't balance"
        val drift = if (l.drift > 0) " · ${l.drift} fixed" else ""
        val issues = if (l.issues.isNotEmpty()) " · ${l.issues.size} to check" else ""
        return "Reward records: $n · $books$drift$issues"
    }
}

/**
 * P4-07: the shop and skill actions as pure functions, so each spend is one ledger entry (class `spend`) in the same
 * write. Prices and odds are unchanged.
 */
object Shop {
    /** The next home, or null without enough gold / at the biggest. */
    fun home(st: RpgState, now: Long): RpgState? {
        val cost = Gear.homeCost.getOrNull(st.home) ?: return null
        if (st.gold < cost) return null
        val n = st.copy(gold = st.gold - cost, home = st.home + 1)
        // P5-05a (§3.4): a re-buy after an Undo gets the next ordinal ref (`shop:home:<n>:b2`); the purchase is noted for Undo.
        val ref = Wardrobe.homeRef(st.wardrobe, st.home + 1)
        return Wardrobe.bought(Ledger.record(st, n, ref, Ledger.SPEND, now), st.home + 1, ref, cost, now)
    }

    /** A sticker pack (three stickers from [roll], called with 0, 1, 2), or null without enough gold. */
    fun pack(st: RpgState, now: Long, roll: (Int) -> Sticker?): Pair<RpgState, List<Sticker>>? {
        if (st.gold < Gear.PACK_COST) return null
        val got = List(3) { roll(it) }.filterNotNull()
        val stickers = st.stickers.toMutableMap()
        var refund = 0
        got.forEach { s -> if ((stickers[s.id] ?: 0) > 0) refund += s.rarity.refund; stickers[s.id] = (stickers[s.id] ?: 0) + 1 }
        val n = st.copy(gold = st.gold - Gear.PACK_COST + refund, goldEarned = st.goldEarned + refund, packsOpened = st.packsOpened + 1, stickers = stickers)
        // P5-11 (D228): the pack's cards get their records (odds table `pack`, this Lucky Star rank) in the same write.
        return Cards.note(Ledger.record(st, n, "shop:pack:${st.packsOpened + 1}", Ledger.SPEND, now, refund = refund), now) to got
    }

    /**
     * P4-07 closeout (finding 4): one more rank of [p] only if [st] (the hero under the lock) still has a skill point for
     * it ([skillPoints] of that hero) and [p] isn't at its top rank; else null.
     */
    fun perkIfAllowed(st: RpgState, p: Perk, now: Long, skillPoints: (RpgState) -> Int): RpgState? =
        if (st.perk(p) >= p.max || skillPoints(st) <= 0) null else perk(st, p, now)

    /** One more rank of [p] (the caller checks the skill points). */
    fun perk(st: RpgState, p: Perk, now: Long): RpgState {
        val rank = st.perk(p) + 1
        return Ledger.record(st, st.copy(perks = st.perks + (p.name to rank)), "perk:${p.name}:$rank", Ledger.SPEND, now)
    }
}

/**
 * P4-07 (D141): the hero file write, failing closed: a temp file flushed to the disk and read back, then a rename that
 * must succeed. The old file is never deleted first: if anything fails, it stays as it was and the save throws.
 * [open] is only replaced in tests (to simulate a full disk).
 */
object HeroFile {
    @Volatile var open: (java.io.File) -> java.io.OutputStream = { java.io.FileOutputStream(it) }
    /** Removing a file ([open]'s twin for tests). */
    @Volatile var delete: (java.io.File) -> Boolean = { it.delete() }
    /**
     * P4-07 closeout (finding 3): after the rename the folder itself is flushed, so the new name survives a power cut too.
     * Where the system refuses that (it is best effort), the rename is still atomic: after a crash the file is either the
     * old hero or the new one, never a mix, and an old one only means the same rewards are paid again from the frozen rolls.
     */
    @Volatile var syncDir: (java.io.File) -> Unit = { d ->
        java.nio.channels.FileChannel.open(d.toPath(), java.nio.file.StandardOpenOption.READ).use { it.force(true) }
    }

    fun write(f: java.io.File, text: String) {
        val tmp = java.io.File(f.path + ".tmp")
        try {
            open(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                (out as? java.io.FileOutputStream)?.fd?.sync()
            }
            if (tmp.readText() != text) throw java.io.IOException("The hero file didn't save correctly.")
            if (!tmp.renameTo(f)) throw java.io.IOException("The hero could not be saved.")
        } catch (e: Exception) {
            tmp.delete()
            throw if (e is java.io.IOException) e else java.io.IOException("The hero could not be saved.", e)
        }
        runCatching { f.absoluteFile.parentFile?.let { syncDir(it) } }
    }
}
