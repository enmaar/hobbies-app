package com.hobbies.tracker.completion

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Recap
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.BigMoment
import com.hobbies.tracker.rpg.HeroBook
import com.hobbies.tracker.rpg.HeroFile
import com.hobbies.tracker.rpg.Ledger
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.RpgEvent
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.ui.RecapFlow
import com.hobbies.tracker.ui.fx.CelebrationStyle
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * P4-07 closeout (finding 4): a Boss defeated recap over the real hero file ([HeroBook], the code behind
 * RpgStore.process's save and RpgStore.takeRecapReward), with injected write failures. A payout that isn't saved leaves the
 * recap unopened; a reward that can't leave the list leaves it unacknowledged; both are retried and pay nothing twice.
 */
class RecapOutcomeTest {
    private lateinit var dir: File
    private val now = 1_796_040_000_000L
    private val oldOpen = HeroFile.open

    @Before fun setUp() { dir = kotlin.io.path.createTempDirectory("p407recap").toFile() }
    @After fun tearDown() { HeroFile.open = oldOpen; dir.deleteRecursively() }

    private fun failHeroWrites(on: Boolean) {
        HeroFile.open = if (!on) oldOpen else { f -> if ("rpg_state" in f.name) throw java.io.IOException("No space left on device") else oldOpen(f) }
    }

    inner class Ports(val book: HeroBook) : RecapFlow.Ports {
        val item = Item(7, "Test Game", MediaType.GAME, Moment.DECK, Status.FINISHED, addedAt = now - 10 * 86_400_000L, finishedAt = now)
        var opened = 0
        var acked = 0
        override suspend fun style() = CelebrationStyle.FULL
        override suspend fun item(id: Long) = item.takeIf { it.id == id }
        override suspend fun reconcile() {}
        override fun canEarn() = true
        /** The reward round's save (RpgStore.process): the boss paid once, its reward tagged for the recap. */
        override suspend fun rewardRound(): Boolean = book.update { st ->
            val kill = RpgEvent("kill:7", "kill", 100, 2, null, "Defeated Test Game", 2)
            val p = RewardRound.pay(st, listOf(kill), now, false) { _, _ -> null }
            if (p.got.isEmpty()) st else p.state.copy(pending = p.state.pending + BigMoment("kill", "Boss defeated!", "+100 gold", at = now, item = 7, lines = listOf("+100 gold")))
        }.ok
        override fun reward(itemId: Long) = book.state.value.pending.lastOrNull { it.item == itemId }
        override fun restoreGen() = 0L
        override suspend fun opened(r: Recap) { opened++ }
        override suspend fun rate(id: Long, rating: Int?, note: String?, quote: String?, finishedAt: Long, restoreGen: Long) {}
        override suspend fun promoteNext(moment: Moment, restoreGen: Long): Item? = null
        override suspend fun takeReward(itemId: Long, restoreGen: Long) = book.takeRecapReward(itemId) { restoreGen == 0L }
        override suspend fun acknowledge(r: Recap) { acked++ }
    }

    @Test fun r01_aPayoutThatIsNotSavedLeavesTheRecapUnopened_andTheRetryPaysOnce() = runBlocking {
        val book = HeroBook(dir, clock = { now })
        book.replaceExact(RpgState(heroClass = "MONK", name = "Test", seed = 1L), "restore", imported = false)
        val p = Ports(book)
        val recap = Recap(7, now, Moment.DECK, bedtime = false)
        failHeroWrites(true)
        assertNull("not opened while its payout isn't saved", RecapFlow(p).prepare(recap))
        assertEquals(0, p.opened)
        assertFalse("kill:7" in book.state.value.claimed)
        failHeroWrites(false)
        val prepared = RecapFlow(p).prepare(recap)
        assertNotNull(prepared)
        assertEquals(1, p.opened)
        assertEquals("+100 gold", prepared!!.reward!!.lines.single())
        assertEquals(1, book.state.value.ledger.entries.count { it.ref == "kill:7" })
    }

    @Test fun r02_aRewardThatCanNotLeaveTheListLeavesTheRecapUnacknowledged_andTheRetryWorks() = runBlocking {
        val book = HeroBook(dir, clock = { now })
        book.replaceExact(RpgState(heroClass = "MONK", name = "Test", seed = 1L), "restore", imported = false)
        val p = Ports(book)
        val prepared = RecapFlow(p).prepare(Recap(7, now, Moment.DECK, bedtime = false))!!
        val gold = book.state.value.gold
        failHeroWrites(true)
        RecapFlow(p).close(prepared, null)
        assertEquals("not acknowledged", 0, p.acked)
        assertEquals(7L, book.state.value.pending.single().item)
        // After a restart the reward is still there (it was never removed on disk).
        failHeroWrites(false)
        val restarted = HeroBook(dir, clock = { now })
        assertEquals(7L, restarted.state.value.pending.single().item)
        val p2 = Ports(restarted)
        val again = RecapFlow(p2).prepare(Recap(7, now, Moment.DECK, bedtime = false, opened = now))!!
        RecapFlow(p2).close(again, null)
        assertEquals(1, p2.acked)
        assertTrue(restarted.state.value.pending.isEmpty())
        assertEquals("paid once", gold, restarted.state.value.gold)
        assertTrue(Ledger.audit(restarted.state.value).ok)
    }
}
