package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Snapshot

/**
 * One reward round without Android (B03a): the part of [RpgStore.process] that decides what is paid, so the unit
 * tests run exactly the code the phone runs. The store adds the banners, sounds and notifications.
 */
object RewardRound {
    /** The hero for [now] (migrated once and with its stable inputs up to date) and the rewards not paid yet. */
    /**
     * [switchOk] (P5-02b, D182): this round may stamp the switch-over to saved quests and raids (the phone passes true
     * only after its safety copy for it succeeded; fail closed: no copy, the old rules simply go on).
     */
    fun prepare(start: RpgState, snap: Snapshot, unlocked: Set<String>, freezeOn: Boolean, now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), protect: Set<String> = emptySet(), switchOk: Boolean = false): Pair<Hero, List<RpgEvent>> {
        // P4-07 (D141): the ledger's checkpoint is the hero exactly as this round found it (once; nothing else changes).
        var st0 = Ledger.ensure(start, now, "update")
        // Final verification 3: a reward the ledger shows as paid but whose claim is missing is claimed again (and noted)
        // before anything is worked out, so this round never pays it a second time.
        st0 = Ledger.reconcileClaims(st0)
        // Surprises only count logs made from now on, so old history never pays out all at once.
        if (st0.surprisesFrom == 0L) st0 = st0.copy(surprisesFrom = now)
        // A surprise whose log was undone within a few minutes is taken back.
        // (A new log that stands in for an undone one keeps that roll alive: B03a corrections.)
        // P4-07 closeout (finding 1): [protect] = surprises paid by another round after [snap] started being read; they are
        // never taken back because of this (older) history.
        st0 = Surprises.revokeUndone(st0, Stable.liveRollIds(st0.stable, snap.logs.map { it.id }.toSet()), now, protect)
        val h = Rpg.hero(snap, st0, unlocked, freezeOn, now, zone)
        // B21 closeout F03: completion records list their run's boss rewards in EVERY round, also one that pays nothing
        // (the store keeps this state even then), so a record made by the migration lists loot earned long before.
        var stable = Runs.noteRewards(h.state.stable, h.state.claimed)
        // P4-07 (D143): replay runs of audiobooks that start from now on count the book position (rule 5: from a moment on;
        // set once, on the migrated stable data; this round's bosses still used the old rule).
        if (stable.speedFrom == 0L) stable = stable.copy(speedFrom = now)
        val hero0 = h.copy(state = h.state.copy(stable = stable))
        // P5-02b review F2: this round's rewards are worked out BEFORE the switch-over stamp (still the old rules), so the
        // switching round judges last week's raid as before; the stamp only changes the next game day and RPG week.
        val all = Rpg.events(hero0, snap).filter { it.id !in hero0.state.claimed }
        // Closeout F05: a payment folded into the ledger's checkpoint whose claim was lost is claimed again, not repaid.
        val reclaimed = Ledger.reclaimFolded(hero0.state, all.map { it.id })
        val hero = if (reclaimed === hero0.state) hero0 else hero0.copy(state = reclaimed)
        val events = all.filter { it.id !in reclaimed.claimed }
        // P5-02b (D182, D183): new quest rules from the next game day, new raid rules from the next RPG week (set once),
        // counted from the markTime floor (review F3), so a clock set back can't land the stamp on a day or week already
        // judged.
        if (!switchOk) return hero to events
        val markAt = Stable.markTime(hero.state, now, zone)
        val floor = h.clock.gameDay(markAt)
        // P5-03a activation (D184, D291 numbers): first wins and combos count from the start (04:00) of the NEXT game day,
        // stamped once after the same checked safety copy (rule 5: from a moment on, never at install; this round pays none).
        return hero.copy(state = hero.state.copy(stable = DayWins.activate(QuestBook.switchOver(stable, floor), floor, h.clock.zoneAt(markAt)))) to events
    }

    class Payout(val state: RpgState, val got: List<Pair<RpgEvent, Sticker?>>, val refunds: Map<String, Int> = emptyMap())

    /** Pays [events] once each onto [base]. [roll] draws the sticker of a pull (null in tests without stickers). */
    fun pay(start: RpgState, events: List<RpgEvent>, now: Long, firstTime: Boolean, roll: (pull: String, eventId: String) -> Sticker?): Payout {
        // P4-07 (D139): every paid event is one ledger entry with its exact change, in this same hero write.
        val base = Ledger.reclaimFolded(Ledger.reconcileClaims(Ledger.ensure(start, now, "update")), events.map { it.id })
        // P4-07 closeout (finding 5): a repeated event id (or one already claimed) is paid once at most.
        val once = events.distinctBy { it.id }.filter { it.id !in base.claimed }
        var book = base
        val refunds = mutableMapOf<String, Int>()
        val tokens = base.stable.tokens.toMutableList()
        val stickers = base.stickers.toMutableMap()
        var gold = base.gold; var earned = base.goldEarned; var shards = base.shards; var freezes = base.freezesBought
        val gifts = base.recentSurprises.toMutableMap()
        val got = mutableListOf<Pair<RpgEvent, Sticker?>>()
        // P4-07 closeout (finding 1): a redo of a surprise whose Undo fell short pays that much less (never below 0): the
        // short gold comes off everything the redo pays, its duplicate-sticker refund included (round-2 A-F1).
        val shortBack = base.stable.undoShort.toMutableMap()
        val events = mutableListOf<RpgEvent>()
        // P5-14 (D229, owner numbers card): duplicate protection for earned drops, counted from this version on.
        val pityOn = Crafting.pityOn(base, firstTime)
        var pity = base.cards.pity
        val protectedIds = HashSet<String>()
        for (e0 in once) {
            val sb = shortBack.remove(e0.id)
            val e1 = if (sb == null) e0 else e0.copy(shards = (e0.shards - sb.shards).coerceAtLeast(0))
            var s: Sticker? = null
            var rolledRefund = 0
            e1.pull?.let { pull ->
                val rolled = roll(pull, e1.id)
                // P5-14: pity; a surprise paid again after its Undo (a correction links it) is a redo: frozen outcome.
                val redo = Surprises.isSurprise(e1.id) && base.ledger.entries.any { it.cls == Ledger.CORRECTION && it.link == e1.id }
                s = rolled?.let { got -> if (!pityOn) got else Crafting.protect(got, e1.id, stickers, pity, base.seed, redo).also { pity = it.second }.first }
                // Review B-F3: a card turned by pity was not decided by the pull's odds: its record shows none.
                if (s != null && s != rolled) protectedIds += e1.id
                s?.let { st -> if ((stickers[st.id] ?: 0) > 0) rolledRefund = st.rarity.refund }
            }
            val cut = minOf(sb?.gold ?: 0, e1.gold + rolledRefund)
            val fromGold = minOf(cut, e1.gold)
            val e = e1.copy(gold = e1.gold - fromGold)
            val refund = rolledRefund - (cut - fromGold)
            events += e
            gold += e.gold + refund; earned += e.gold + refund; shards += e.shards; freezes += e.freezes
            // A freeze from a chest protects days from now on (B03a), like a bought one.
            if (e.freezes > 0 && base.stable.version >= Stable.VERSION) repeat(e.freezes) { n -> tokens += FreezeToken(if (n == 0) e.id else "${e.id}#$n", now) }
            s?.let { st -> stickers[st.id] = (stickers[st.id] ?: 0) + 1 }
            if (Surprises.isSurprise(e.id) && !firstTime) {
                gifts[e.id] = SurpriseGift(now, gold = e.gold + refund, shards = e.shards, freezes = e.freezes, sticker = s?.id, day = e.day, pity = e.pity,
                    held = cut, heldShards = e0.shards - e1.shards, log = e.log, need = DayWins.need(e.id))
            }
            if (refund > 0) refunds[e.id] = refund
            val d = Bal(gold = e.gold + refund, earned = e.gold + refund, shards = e.shards, freezes = e.freezes, stickers = s?.let { mapOf(it.id to 1) } ?: emptyMap())
            book = Ledger.post(book, e.id, Ledger.clsOf(e.kind), now, d, refund = refund, day = e.day)
            got += e to s
        }
        val log = (events.map { "${it.label} · +${it.gold} gold" } + base.log).take(60)
        val st = base.copy(
            gold = gold, goldEarned = earned, shards = shards, freezesBought = freezes, stickers = stickers,
            claimed = base.claimed + events.map { it.id }, log = log, recentSurprises = gifts,
            stable = base.stable.copy(tokens = tokens, undoShort = shortBack.filter { (id, sb) -> DayWins.keepShort(base.stable, id, sb, now) }), ledger = book.ledger,
            cards = if (pity == base.cards.pity) base.cards else base.cards.copy(pity = pity),
        )
        // B21 (D67): the rewards just paid are listed in their run's completion record.
        // P5-11 (D228): the cards just paid get their records with the odds table of their event, in this same write.
        val pulls = once.associate { it.id to if (it.id in protectedIds) null else it.pull }
        return Payout(Cards.note(st.copy(stable = Runs.noteRewards(st.stable, st.claimed)), now, pulls, base.perk(Perk.LUCKY)), got, refunds)
    }

    /**
     * A hero arriving from the online profile (the phone's own earlier upload, or another device) is applied over [local]
     * (B03a corrections): claims are united, and the phone's own bookkeeping (pending moments, surprise state, and the
     * stable reward data once migrated) is kept, so a remote hero can never replace or drop the stable records.
     */
    // ChatGPT D338 F01: in this ordinary merge the phone's milestone decisions win (Cards.keepPhoneMilestones).
    fun mergeRemote(local: RpgState, remote: RpgState): RpgState = Cards.keepPhoneMilestones(local, remote.copy(
        pending = local.pending, claimed = local.claimed + remote.claimed,
        surprisesFrom = if (local.surprisesFrom > 0) local.surprisesFrom else remote.surprisesFrom,
        recentSurprises = local.recentSurprises, stash = local.stash, vault = local.vault,
        // P5-04a: the phone is the identity's only writer; an online copy never replaces it (design-check F1).
        identity = Identity.forMerge(local.identity, remote.identity),
        // P5-05a: the wardrobe too (the phone is its only writer).
        wardrobe = Wardrobe.forMerge(local.wardrobe, remote.wardrobe),
        // P5-11 (D336): the card book too (provenance and entitlements never come from the online row); ChatGPT D338 F01:
        // and its milestone claims and counts follow the phone's decisions ([Cards.keepPhoneMilestones]).
        cards = Cards.forReplace(local.cards, remote.cards),
        // ChatGPT closeout F02: the phone's stable record stays, but fights (and their activation time and new-season boss
        // runs) only the online copy has are kept, never dropped while their claims come over.
        // P5-08a: companions only the online copy has are kept too (the phone's stay; it is their only writer).
        // ChatGPT F02: also when the phone's record isn't migrated yet, the online companions are checked before they are taken.
        stable = if (local.stable.version > 0) Companions.forMerge(Encounters.forMerge(local.stable, remote.stable), remote.stable) else Companions.forReplace(local.stable, remote.stable),
    ))

    /**
     * Buys a streak freeze, or null without enough gold. B03a: it is recorded with its purchase time and only protects
     * missed days from today on, so buying one never spends it on an old missed day.
     */
    fun buyFreeze(st: RpgState, now: Long): RpgState? {
        if (st.gold < Gear.FREEZE_COST) return null
        val s = st.stable
        val stable = if (s.version >= Stable.VERSION) s.copy(tokens = s.tokens + FreezeToken("buy:$now:${st.freezesBought + 1}", now)) else s
        // P4-07: one `spend` entry in the same write.
        return Ledger.record(st, st.copy(gold = st.gold - Gear.FREEZE_COST, freezesBought = st.freezesBought + 1, stable = stable), "shop:freeze:${st.freezesBought + 1}", Ledger.SPEND, now)
    }
}
