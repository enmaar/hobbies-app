package com.hobbies.tracker.rpg

/**
 * P6-11b (design `reports/P6-10-11_design.md` §4, D269 A, D685–D687; backup format 32): the opt-in ascension marks.
 *
 * A rank is REACHED by the saved hero's level ([AscensionRanks], save-free). Ascending is the owner's own choice, one tap
 * per rank, never forced and never a pop-up: it appends one [AscMark] to [StableRewards.ascend]. What it gives is looks
 * only (D269 A): the rank title `asc:<rank>`, the aura and badge, and the rank's monument. It pays, claims and changes
 * nothing else (no level, XP, gold, gear, cards, home, perks or claims), so nothing can be paid twice or taken back.
 *
 * - **Append-only, never trimmed.** A cancel is a new mark (`cancel = true`); nothing is ever removed.
 * - **In order.** Rank n can be taken only when ranks 1..n-1 are held and rank n is reached.
 * - **Undo.** Only the highest held rank, only within [Surprises.UNDO_WINDOW_MS] of its opt-in mark by the real clock
 *   (a clock earlier than the mark refuses, so moving the clock back never reopens it). After that the rank stays for good. Taking it again later is
 *   allowed (looks only, nothing re-pays).
 * - **Bounded.** At most [MAX_MARKS] marks; past that no new mark is written (the held ranks stay).
 * - Every restore and every online hero replacement checks the marks with [problem]; damaged online marks are left out
 *   ([forReplace]), a damaged backup file is refused.
 */
object Ascension {
    /** The rules version written into each mark (a later change of what a rank gives starts a new version). */
    const val DEF = 1
    /** The most marks a hero keeps (5 ranks with a few Undos each; far above any real use). */
    const val MAX_MARKS = 60
    /** The JSON field name in `stable` (only a format-32 or newer file may carry it). */
    const val FIELD = "ascend"

    /** The rank's derived id (D128 shape, kind `asc`): its title id. Never stored as a claim (nothing is paid). */
    fun id(rank: Int) = "asc:$rank"

    /** The rank's monument (a derived display id, D128 shape; drawn from the mark, never saved on its own). */
    fun monumentId(rank: Int) = "bld:mon-asc-$rank"

    /** The level the saved hero has reached for ranks: its highest level ever (never the private habit bar, D161). */
    fun savedLevel(st: RpgState): Int = maxOf(st.lastLevel, st.stable.peakLevel, 1)

    /** The ranks held now (1..n, in order), worked out from the marks. */
    fun held(sr: StableRewards): Int = replay(sr.ascend) ?: 0

    /** The marks played in order: the held rank count, or null when the list breaks a rule. */
    private fun replay(marks: List<AscMark>): Int? {
        var n = 0
        var last = 0L
        var prev: AscMark? = null
        for (m in marks) {
            // ChatGPT F01: only rules versions this app knows; a cancel directly after its own opt-in and inside the
            // window on the mark clock (the writer never stamps one later: [cancel]).
            if (m.at <= 0 || m.at < last || m.def !in 1..DEF) return null
            last = m.at
            if (m.cancel) {
                val opt = prev
                if (m.rank != n || n == 0 || opt == null || opt.cancel || opt.rank != m.rank || m.at - opt.at >= Surprises.UNDO_WINDOW_MS) return null
                n--
            } else { if (m.rank != n + 1) return null; n++ }
            prev = m
        }
        return n
    }

    /** The mark clock: never earlier than any mark the hero already has (ascension marks included). */
    fun markTime(st: RpgState, now: Long): Long = maxOf(Stable.markTime(st, now), st.stable.ascend.lastOrNull()?.at ?: 0L)

    /** The rank that can be taken now (the next one, when it is reached), or null. */
    fun available(st: RpgState): Int? {
        if (!Stable.canMark(st) || st.stable.ascend.size >= MAX_MARKS) return null
        val next = held(st.stable) + 1
        return if (next <= AscensionRanks.LEVELS.size && AscensionRanks.rankOf(savedLevel(st)) >= next) next else null
    }

    /** The rank whose opt-in can still be undone at [now], or null. */
    fun undoable(st: RpgState, now: Long): Int? {
        val n = held(st.stable)
        if (n == 0 || !Stable.canMark(st) || st.stable.ascend.size >= MAX_MARKS) return null
        val opt = st.stable.ascend.lastOrNull { !it.cancel && it.rank == n } ?: return null
        // The opt-in must be the newest mark (a later cancel of the same rank would make it a re-take, also fine: then
        // this mark is newest again) and still inside the window by the real clock (below).
        if (st.stable.ascend.last() !== opt) return null
        // Review B-F2: the real clock (as MediaCards' undo): a clock before the mark refuses, so moving it back never reopens Undo.
        val age = now - opt.at
        return if (age >= 0 && age < Surprises.UNDO_WINDOW_MS) n else null
    }

    /** Takes [rank] (the shown one): null = refused (not the next rank, not reached, no set-up hero, list full). */
    fun ascend(st: RpgState, rank: Int, now: Long): RpgState? {
        if (available(st) != rank) return null
        val sr = st.stable
        return st.copy(stable = sr.copy(ascend = sr.ascend + AscMark(markTime(st, now), rank, DEF)))
    }

    /**
     * Undoes [rank] (append-only cancel mark): null = refused (not the highest held, window passed, or the mark clock is
     * already past the window, so a saved cancel is always inside it: ChatGPT F01).
     */
    fun cancel(st: RpgState, rank: Int, now: Long): RpgState? {
        if (undoable(st, now) != rank) return null
        val sr = st.stable
        val at = markTime(st, now)
        if (at - sr.ascend.last().at >= Surprises.UNDO_WINDOW_MS) return null
        return st.copy(stable = sr.copy(ascend = sr.ascend + AscMark(at, rank, DEF, cancel = true)))
    }

    /**
     * ChatGPT F03: what a screen saw when it offered a tap (the marks' count and newest mark). A tap is saved only while the
     * saved marks are still exactly that, so a delayed Undo can never cancel a rank taken again after it was drawn.
     */
    data class Seen(val size: Int, val last: AscMark?)

    fun seen(st: RpgState) = Seen(st.stable.ascend.size, st.stable.ascend.lastOrNull())

    fun stillSeen(st: RpgState, s: Seen?): Boolean = s == null || seen(st) == s

    /** One title per held rank (looks only, D269 A); ids `asc:<n>`. */
    fun titles(st: RpgState): List<Title> = AscensionRanks.ALL.take(held(st.stable)).map {
        Title(id(it.n), "${it.stars} ${it.name}", "Ascend to rank ${it.n} (hobby level ${it.level})")
    }

    /**
     * The first problem in the saved marks, or null: times present and never going back, ranks taken in order and
     * cancelled only from the top, no more than [MAX_MARKS], and no rank held above the saved hero's level.
     */
    fun problem(st: RpgState): String? {
        val marks = st.stable.ascend
        if (marks.isEmpty()) return null
        if (marks.size > MAX_MARKS) return "too many ascension marks"
        if (marks.any { it.rank !in 1..AscensionRanks.LEVELS.size }) return "an ascension rank that does not exist"
        replay(marks) ?: return "ascension marks out of order"
        // Every rank ever taken must be reached by the saved level (a hand-made mark above it is refused).
        val top = marks.filter { !it.cancel }.maxOf { it.rank }
        if (AscensionRanks.rankOf(savedLevel(st)) < top) return "an ascension above the hero's level"
        return null
    }

    /** True when the hero carries any ascension mark (only a format-32 or newer file may). */
    fun present(sr: StableRewards): Boolean = sr.ascend.isNotEmpty()

    /**
     * The online hero's marks as this phone takes them (P7-04a contract, rule R4): as they are when [problem] passes on the
     * online hero ([online] with its own level fields); otherwise none (the ranks stay reached, the owner can take them
     * again; nothing is paid, so nothing can pay twice).
     */
    fun forReplace(online: RpgState, stable: StableRewards): StableRewards =
        if (problem(online) == null) stable.copy(ascend = online.stable.ascend) else stable.copy(ascend = emptyList())
}

/** P6-11b: one ascension mark (append-only, never trimmed). [cancel] = an Undo of [rank] within the window. */
@kotlinx.serialization.Serializable
data class AscMark(val at: Long, val rank: Int, val def: Int = Ascension.DEF, val cancel: Boolean = false)
