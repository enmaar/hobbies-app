package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.museum.Collections

/**
 * P6-09 save part (design `reports/P6-08-09_design.md` §3.3–3.4, D262, D263, D265, D430; backup format 29): the rewards
 * of the permanent collections. Progress stays derived ([Collections]); this adds only what must be remembered:
 * - [StableRewards.collectionsFrom], stamped once after a checked safety copy ([switchOn]). Rule 5: a milestone pays only
 *   when it was crossed at or after it (the member that crossed it is dated by [Collections.times]; unknown = before).
 * - Claims in [RpgState.claimed] through the normal reward round, so each pays once, also after a retry, an Undo and
 *   redo, a restore or a new catalog version: `col:<slug>:<n>` for a counted milestone on the way, `col:<slug>:done` for
 *   the set's completion (whatever its size: a set that grows in a later catalog never pays its completion twice).
 *   Milestones are celebrated and booked (ledger class [Ledger.COLLECTION]); only the completion pays gold:
 *   150 / 300 / 500 by the set's size (D430), through the normal gold rule (Treasure perk), no XP.
 * - [StableRewards.colDone]: the first time a set is seen complete, one mark (never trimmed, never moved), also for a
 *   set already complete before the activation (`paid = false`, "before records"). Its monument comes from the mark, so
 *   an Undo or a bigger card set later never takes it away.
 * - [StableRewards.collectionsOff] (D265): the owner's opt-out. Claims and marks pause; earned ones stay; switching back
 *   on pays the milestones crossed meanwhile once (same ids, still dated against `collectionsFrom`).
 */
object CollectionBook {
    const val KIND = "collection"
    /** The switch (owner GO for the P6-08+09 save part, 2026-12-16). */
    const val ON = true

    fun claimId(slug: String, key: String) = "col:$slug:$key"
    /** The completion's key (one per set, D430: its gold is paid once). */
    const val DONE = "done"

    /** D430: the one-time gold of a completed set, by its size (the number of members it needs). */
    fun gold(need: Int): Int = when { need <= 5 -> 150; need <= 10 -> 300; else -> 500 }

    fun active(sr: StableRewards): Boolean = ON && sr.collectionsFrom > 0 && !sr.collectionsOff

    /**
     * The store's switch-on step: [copiedFor] = the save the checked safety copy was made of (null = no copy); a restore or
     * an online hero replacement since then ([MarkGuard.still] fails) switches nothing on.
     */
    fun switchOn(st: RpgState, now: Long, copiedFor: MarkGuard.Token?, guard: MarkGuard): RpgState =
        if (copiedFor != null && guard.still(copiedFor)) activate(st, now) else st

    /** Stamps `collectionsFrom` once, only on a hero already on the reward rules with a class. A stamp never moves. */
    fun activate(st: RpgState, now: Long): RpgState =
        // Fix check A-F1r: never while collections are off, so the first stamped round always marks the sets already complete.
        if (!ON || now <= 0 || st.stable.collectionsFrom > 0 || st.stable.collectionsOff || st.stable.version < Stable.VERSION || st.heroClass == null) st
        else st.copy(stable = st.stable.copy(collectionsFrom = now))

    /** True when this hero still needs its activation stamp (the store makes the safety copy only then). */
    fun needsStart(st: RpgState): Boolean = ON && st.stable.collectionsFrom <= 0 && !st.stable.collectionsOff && st.stable.version >= Stable.VERSION && st.heroClass != null

    /** Every collection milestone this hero has earned (the round leaves out the ones already claimed). */
    fun events(st: RpgState, items: List<Item>, sets: List<Collections.Set>, g: (Int) -> Int): List<RpgEvent> {
        val sr = st.stable
        if (!active(sr) || sets.isEmpty()) return emptyList()
        val out = ArrayList<RpgEvent>()
        for ((s, t) in sets.zip(Collections.times(sets, items, st))) {
            val need = s.milestones.last()
            // A set already marked complete celebrates no milestones on the way any more (a later, bigger catalog), and a
            // set marked complete BEFORE the clock never pays its completion (D576; also after a reopen and re-finish of
            // an old member, or a deleted member replaced by a new one: reviews A-F1 / B-F1).
            val mark = sr.colDone.firstOrNull { it.slug == s.def.slug }
            val marked = mark != null
            for (m in s.milestones) {
                if (t.size < m) break
                if (t[m - 1] < sr.collectionsFrom) continue
                val last = m == need
                if (!last && marked) continue
                if (last && mark?.paid == false) continue
                val label = if (last) "Collection complete: ${s.def.name}" else "Collection milestone: ${s.def.name} · $m"
                out += RpgEvent(claimId(s.def.slug, if (last) DONE else m.toString()), KIND, if (last) g(gold(need)) else 0, 0, null, label)
            }
        }
        return out
    }

    /** The completion marks: one per set the first time it is seen complete (with the activation stamp in place). */
    fun round(st: RpgState, items: List<Item>, sets: List<Collections.Set>, now: Long): RpgState {
        val sr = st.stable
        if (!active(sr) || sets.isEmpty()) return st
        val have = sr.colDone.map { it.slug }.toHashSet()
        val add = ArrayList<CollDone>()
        for ((s, t) in sets.zip(Collections.times(sets, items, st))) {
            val need = s.milestones.last()
            if (s.def.slug in have || t.size < need) continue
            add += CollDone(s.def.slug, maxOf(now, 1L), paid = t[need - 1] >= sr.collectionsFrom)
        }
        return if (add.isEmpty()) st else st.copy(stable = sr.copy(colDone = sr.colDone + add))
    }

    /**
     * D263 looks: one title per completed set whose completion was earned (its mark says paid, or its `done` claim is
     * there); ids `col:<slug>`, the name from the catalog.
     */
    fun titles(st: RpgState, sets: List<Collections.Set>): List<Title> {
        if (!ON) return emptyList()
        val names = sets.associate { it.def.slug to it.def.name }
        return st.stable.colDone.filter { it.paid || claimId(it.slug, DONE) in st.claimed }.map { d ->
            val name = names[d.slug] ?: d.slug.replace('-', ' ').replaceFirstChar { it.uppercase() }
            Title("col:${d.slug}", "Curator of $name", "Complete the $name collection")
        }
    }

    /** True when the set has its completion mark (its monument stands for good, D443). */
    fun done(sr: StableRewards, slug: String): CollDone? = sr.colDone.firstOrNull { it.slug == slug }

    /** D265: the owner's opt-out switch (a phone write; earned claims and marks stay). */
    fun setOff(st: RpgState, off: Boolean): RpgState =
        if (st.stable.collectionsOff == off) st else st.copy(stable = st.stable.copy(collectionsOff = off))

    private val slugRx = Regex("[a-z0-9]+(-[a-z0-9]+)*")

    /**
     * The first problem in the saved collection fields, or null. Every restore checks it before anything on the phone
     * changes: a damaged or hand-made list refuses the whole file.
     */
    fun problem(sr: StableRewards): String? {
        if (sr.collectionsFrom < 0) return "an invalid start time"
        if (sr.colDone.isNotEmpty() && sr.collectionsFrom <= 0) return "completed sets without a start time"
        val seen = HashSet<String>()
        for (d in sr.colDone) {
            if (!slugRx.matches(d.slug) || d.slug.length > 40) return "a completed set with an invalid name"
            if (!seen.add(d.slug)) return "the same completed set twice"
            if (d.at <= 0) return "a completed set without a time"
        }
        return null
    }

    /**
     * The online hero's collection fields as this phone takes them (P7-04a contract, rule R4): one set when they pass
     * [problem]; otherwise none (clock off, no marks): claims stay with the hero, so nothing pays twice, and the phone
     * stamps a new clock after its own checked safety copy (only later completions pay; old ones get their marks back).
     */
    fun forReplace(online: StableRewards): StableRewards =
        if (problem(online) == null) online else online.copy(collectionsFrom = 0, colDone = emptyList(), collectionsOff = false)

    /** True when the hero carries any P6-09 field (only a format-29 or newer file may). */
    fun present(sr: StableRewards): Boolean = sr.collectionsFrom != 0L || sr.colDone.isNotEmpty() || sr.collectionsOff
}
