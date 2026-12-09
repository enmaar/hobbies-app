package com.hobbies.tracker.ui

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ProgressRules
import com.hobbies.tracker.data.Recap
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.BigMoment
import com.hobbies.tracker.ui.fx.CelebrationStyle

/**
 * B17 closeout F02/F03: the life of one Boss defeated recap, without Android (unit-tested with fakes and a clock).
 *
 * 1. [prepare]: nothing at night or while driving; the title must still be finished at that time; the reward round is
 *    run to the end (no timeout: its boss rewards are then in the hero's pending list, or there are none); the night and
 *    driving rule is checked again right before it shows; the recap is marked opened (saved) before it is on screen.
 * 2. On screen. If the app stops now, the recap is still queued: it comes back once more as a quiet card (no second
 *    confetti or fanfare) with the same rewards.
 * 3. [close]: the rating/note/quote is saved, then the deferred Bedtime promotion, then the recap's rewards leave the
 *    hero's pending list (only on the hero it read: [Ports.takeReward] checks the restore generation and read-only),
 *    and only then is the recap acknowledged. A stop anywhere before that shows it again (quietly); the promotion is
 *    idempotent ([ProgressRules.promoteAfterRecap]), and nothing is ever paid twice (rewards are paid by claimed ids).
 */
class RecapFlow(private val ports: Ports) {
    interface Ports {
        /** Night or driving → WAIT; Motion Reduced/Off → QUIET; else FULL. Read at the moment it is called. */
        suspend fun style(): CelebrationStyle
        suspend fun item(id: Long): Item?
        /** Brings the recap queue up to date with the library (drops a recap whose title is no longer finished). */
        suspend fun reconcile()
        /** True when a reward round can pay on this phone now (a hero, its writer, no restore running). */
        fun canEarn(): Boolean
        /**
         * Runs the reward round to its end (idempotent: claimed ids are never paid twice). P4-07 closeout (finding 4): true
         * when its result is saved (or there was nothing to pay), false when it couldn't run or its save failed.
         */
        suspend fun rewardRound(): Boolean
        fun reward(itemId: Long): BigMoment?
        fun restoreGen(): Long
        suspend fun opened(r: Recap)
        /** Final closeout C02: does nothing unless the save is still [restoreGen] and the title is still finished at [finishedAt]. */
        suspend fun rate(id: Long, rating: Int?, note: String?, quote: String?, finishedAt: Long, restoreGen: Long)
        /** Final closeout C02: does nothing unless the save is still [restoreGen]. */
        suspend fun promoteNext(moment: Moment, restoreGen: Long): Item?
        /** P4-07 closeout (finding 4): true only when the reward is off the hero's list on disk (or wasn't there). */
        suspend fun takeReward(itemId: Long, restoreGen: Long): Boolean
        suspend fun acknowledge(r: Recap)
    }

    /** What the screen shows. [replay]: it was on screen before (the app stopped): shown quietly this time. */
    data class Prepared(val recap: Recap, val item: Item, val reward: BigMoment?, val style: CelebrationStyle, val replay: Boolean, val restoreGen: Long)

    data class Memories(val rating: Int?, val note: String?, val quote: String?) {
        val any get() = rating != null || !note.isNullOrBlank() || !quote.isNullOrBlank()
    }

    /** Null: not now (night, driving, the title isn't finished at that time any more, or a restore started meanwhile). */
    suspend fun prepare(r: Recap): Prepared? {
        if (ports.style() == CelebrationStyle.WAIT) return null
        val item = ports.item(r.itemId)
        if (item == null || item.status != Status.FINISHED || item.finishedAt != r.finishedAt) { ports.reconcile(); return null }
        val gen = ports.restoreGen()
        // P4-07 closeout (finding 4): a round whose payout couldn't be saved leaves the recap unopened (tried again later).
        if (!r.again && ports.canEarn() && !ports.rewardRound()) return null
        val reward = if (r.again) null else ports.reward(r.itemId)
        // Checked again right before it shows: the drive or the night may have started during the reward round.
        val style = ports.style()
        if (style == CelebrationStyle.WAIT || ports.restoreGen() != gen) return null
        val replay = r.opened != null
        ports.opened(r)
        return Prepared(r, item, reward, if (replay && style == CelebrationStyle.FULL) CelebrationStyle.QUIET else style, replay, gen)
    }

    /** Closes [p] (Skip or Save). Returns the Bedtime title that became the current pick now, if any. */
    suspend fun close(p: Prepared, memories: Memories?): Item? {
        // Final closeout C02: a recap shown before a restore, or whose completion is gone (Start again, deleted), changes
        // nothing when it is closed: not the rating, not the queue, not the hero, not the inbox (a restore drops it there).
        if (!current(p)) { ports.reconcile(); return null }
        // (Saving an unchanged rating changes nothing; Skip passes no memories.) Each step checks the save again itself,
        // so a restore that starts during the close stops the rest.
        if (memories != null) ports.rate(p.item.id, memories.rating, memories.note, memories.quote, p.recap.finishedAt, p.restoreGen)
        val promoted = if (p.recap.moment == Moment.BEDTIME && ProgressRules.PHONE_PROMOTES) ports.promoteNext(p.recap.moment, p.restoreGen) else null
        if (ports.restoreGen() != p.restoreGen) return null
        // P4-07 closeout (finding 4): a reward that couldn't leave the hero's list keeps the recap unacknowledged.
        if (!ports.takeReward(p.recap.itemId, p.restoreGen)) return null
        if (ports.restoreGen() != p.restoreGen) return null
        ports.acknowledge(p.recap)
        return promoted
    }

    private suspend fun current(p: Prepared): Boolean =
        ports.restoreGen() == p.restoreGen && ports.item(p.item.id)?.let { it.status == Status.FINISHED && it.finishedAt == p.recap.finishedAt } == true
}
