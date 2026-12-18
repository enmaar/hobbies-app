package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.SanctuaryLayout.Family
import com.hobbies.tracker.rpg.SanctuaryLayout.State
import com.hobbies.tracker.rpg.SanctuaryLayout.Where
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P6-07 (D412): the sanctuary, memorial and expedition grounds read from a (made-up) save, read only. */
class SanctuaryFromSaveTest {
    private val day = 86_400_000L
    private val t0 = 1_796_040_000_000L

    private fun item(id: Long, status: Status, shelf: String? = null, type: MediaType = MediaType.MANGA) =
        Item(id, "Made-up Title $id", type, Moment.QUICK, status, shelf = shelf, addedAt = t0 - 60 * day)

    private fun rec(item: Long, form: Int = 1, life: List<CompanionLife> = emptyList(), type: String = "MANGA", born: Long = t0 + item) =
        CompanionRec(Companions.id(item), item, born, "BIRD", 1000L + item, "Pal $item", type, form = form, life = life)

    private fun fell(item: Long, at: Long) = CompanionLife(Companions.lifeId(item, 1), Companions.FELL, at)
    private fun back(item: Long, at: Long) = CompanionLife(Companions.lifeId(item, 2), Companions.REVIVED, at)

    private fun stable(vararg r: CompanionRec) = StableRewards(companionsFrom = t0 - 10 * day, companions = r.associateBy { it.item.toString() })

    @Test fun statesAndPlacesFollowTheLifecycle() {
        val items = listOf(
            item(1, Status.ACTIVE), item(2, Status.ON_HOLD), item(3, Status.ON_HOLD, Shelf.CAUGHT_UP),
            item(4, Status.FINISHED, type = MediaType.GAME), item(5, Status.ON_HOLD, Shelf.ABANDONED), item(6, Status.ACTIVE),
            item(8, Status.ON_HOLD, Shelf.SOMEDAY),
        )
        val sr = stable(rec(1), rec(2), rec(3, 2), rec(4, 3, type = "GAME"), rec(5, life = listOf(fell(5, t0))),
            rec(6, life = listOf(fell(6, t0), back(6, t0 + 3 * day))), rec(7), rec(8), rec(9).copy(forms = 7))
        val all = SanctuaryFromSave.companions(sr, items).associateBy { it.id }
        assertEquals(State.ACTIVE, all.getValue("cmp:1").state)
        assertEquals(State.PAUSED, all.getValue("cmp:2").state)
        assertEquals(State.CAUGHT_UP, all.getValue("cmp:3").state)
        assertEquals(State.FINISHED, all.getValue("cmp:4").state)
        assertEquals(Where.SANCTUARY, all.getValue("cmp:4").where)
        assertEquals(Family.GAMES, all.getValue("cmp:4").family)
        assertEquals(State.FALLEN, all.getValue("cmp:5").state)
        assertEquals(Where.MEMORIAL, all.getValue("cmp:5").where)
        val revived = all.getValue("cmp:6")
        assertEquals(State.REVIVED, revived.state)
        assertTrue(revived.cameBack)
        assertEquals((t0 + 3 * day) / day, revived.backAt)
        // a deleted title (7), a title on Someday (8) and an undrawable record (9) are shown nowhere
        assertFalse("cmp:7" in all); assertFalse("cmp:8" in all); assertFalse("cmp:9" in all)
        // the identity is the record's own (name, seed, form, plan)
        assertEquals("Pal 1", all.getValue("cmp:1").name); assertEquals(1001L, all.getValue("cmp:1").seed)
        assertEquals(BodyPlan.BIRD, all.getValue("cmp:1").plan)
        val snap = SanctuaryLayout.Snapshot(all.values.toList(), emptyList())
        assertEquals(listOf("cmp:4"), snap.residents.values.flatten().map { it.id })
        assertEquals(setOf("cmp:5", "cmp:6"), snap.memorial.map { it.id }.toSet())
    }

    @Test fun aRevivedCompanionWhoseTitleIsGoneKeepsItsStone() {
        val sr = stable(rec(5, life = listOf(fell(5, t0), back(5, t0 + day))))
        val all = SanctuaryFromSave.companions(sr, emptyList())
        assertEquals(listOf(State.REVIVED), all.map { it.state })
        assertEquals("A title you removed", all.single().title)
    }

    @Test fun noCompanionsBeforeTheRollout() {
        assertTrue(SanctuaryFromSave.companions(StableRewards(), listOf(item(1, Status.ACTIVE))).isEmpty())
    }

    private fun giftRoots(seed: Long, n: Int, kind: Expeditions.GiftKind? = null): List<Long> =
        (1L..5000L).filter { Expeditions.roll(seed, it)?.let { g -> kind == null || g.kind == kind } == true }.take(n)

    @Test fun tripsAreHistoryFromClaimsAndLedgerReadOnly() {
        val seed = 4242L
        val a = giftRoots(seed, 1, Expeditions.GiftKind.GOLD).single()
        val k = giftRoots(seed, 1, Expeditions.GiftKind.KEEPSAKE).single()
        val (b, c, d) = giftRoots(seed, 20).filter { it != a && it != k }.take(3)
        val items = listOf(item(1, Status.ACTIVE), item(2, Status.ACTIVE))
        val logs = listOf(LogEntry(a, 1, Moment.QUICK, MediaType.MANGA, t0, 6, 1.0, "PLUS"),
            LogEntry(b, 2, Moment.QUICK, MediaType.MANGA, t0 + 2 * day, 6, 1.0, "PLUS"),
            LogEntry(c, 1, Moment.QUICK, MediaType.MANGA, t0 + day, 6, 1.0, "PLUS"),
            LogEntry(k, 2, Moment.QUICK, MediaType.MANGA, t0 - day, 6, 1.0, "PLUS"))
        val ledger = RewardLedger(entries = listOf(
            LedgerEntry(1, Expeditions.id(a), "exp", t0, Bal(gold = 37)),
            LedgerEntry(2, Expeditions.id(c), "exp", t0 + day, Bal(gold = 5)),
            LedgerEntry(3, "corr:1", "exp", t0 + day, Bal(gold = -5), link = Expeditions.id(c)),
        ))
        // a, b claimed; c booked and taken back (Undo); d claimed but its log is gone (left out)
        val st = RpgState(heroClass = "MONK", name = "T", seed = seed, claimed = setOf(Expeditions.id(a), Expeditions.id(b), Expeditions.id(d), Expeditions.id(k)),
            stable = stable(rec(1), rec(2)), ledger = ledger)
        val snap = SanctuaryFromSave.snapshot(st, items, logs)
        assertEquals(listOf(Expeditions.id(b), Expeditions.id(c), Expeditions.id(a), Expeditions.id(k)), snap.trips.map { it.id })
        val byId = snap.trips.associateBy { it.id }
        assertTrue(byId.getValue(Expeditions.id(c)).undone)
        assertFalse(byId.getValue(Expeditions.id(a)).undone)
        assertEquals("cmp:1", byId.getValue(Expeditions.id(a)).companion.id)
        assertEquals("cmp:2", byId.getValue(Expeditions.id(b)).companion.id)
        // the frozen ledger gold, not a new roll; a keepsake by its rolled text
        assertEquals("37 gold", byId.getValue(Expeditions.id(a)).gift)
        assertEquals(Expeditions.roll(seed, k)!!.keepsake, byId.getValue(Expeditions.id(k)).gift)
        assertNull(byId[Expeditions.id(d)])
    }

    /** No reward, money or save code reads the sanctuary-from-save view (viewing can never regrant anything, I06). */
    @Test fun nothingButTheScreenAndItsHookReadsIt() {
        val root = listOf(File("src/main/java/com/hobbies/tracker"), File("app/src/main/java/com/hobbies/tracker")).first { it.isDirectory }
        val users = root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "SanctuaryFromSave.kt" }
            .filter { "SanctuaryFromSave" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("WorldScreen.kt", "SanctuaryProof.kt"), users)
        // and the file itself never writes: no store, repository, ledger post or claim change
        val text = File(root, "rpg/SanctuaryFromSave.kt").readText()
        listOf("rpgStore", "repo.", "Ledger.post", "Ledger.record", "claimed +", "claimed.plus", ".copy(claimed").forEach { assertFalse(it, it in text) }
    }
}
