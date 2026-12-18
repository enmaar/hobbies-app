package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.backup.PortableSettings
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Media cards A (D630–D634): the phone-only media block on made-up titles ("Mcb Saga", "Mcb Tale"), through the real ledger,
 * card book records, vault, Undo, shop, online row and backup check. No real title or character is used.
 */
class MediaCardsTest {
    private val t0 = 1_797_480_000_000L
    private val min = 60_000L

    @Before fun on() { assertTrue("unit tests run the Hobbies Test build (switched on there)", MediaCards.approved) }

    private fun hero(gold: Int = 10_000): RpgState {
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000 * min, seed = 4242L, gold = gold)
        st = Ledger.ensure(st, t0 - 100 * min, "update")
        return Cards.activate(st, t0 - 50 * min)
    }

    private fun manga(id: Long, ch: Int, started: Boolean = ch > 0, title: String = "Mcb $id") =
        Item(id = id, title = title, type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ACTIVE, chapter = ch, totalChapters = 100,
            startedAt = if (started) t0 - 10 * min else null)

    private val tiers = listOf("COMMON", "RARE", "VERY_RARE", "EPIC", "LEGENDARY")

    /** A made-up 30-card list: per step 5 cards of rising tier (no Deity), one spoiler at 80 %. */
    private fun list(): List<MediaCard> = MediaCards.STEPS.flatMapIndexed { si, step ->
        (0 until 5).map { k ->
            val ord = si * 5 + k + 1
            val r = if (step == 100 && k == 4) "DEITY" else if (k == 4 && step < 60) "VERY_RARE" else if (k == 4) "EPIC" else tiers[k % 4]
            MediaCard(ord, "Mcb card $ord", r, step, "EARNED", spoiler = step == 80 && k == 0)
        }
    }

    private fun installed(st: RpgState = hero(), vararg ids: Long): RpgState =
        ids.fold(st) { s, id -> MediaCards.install(s, id, list(), t0)!! }

    private fun noted(st: RpgState, now: Long) = Cards.note(st, now)

    private fun ownedOf(st: RpgState, item: Long) = st.cards.media.sets[item]!!.cards.filter { (st.stickers[MediaCards.cardOf(item, it.ord)] ?: 0) > 0 }

    // ------------------------------------------------------------------ lists and routes (D633)

    @Test fun routes_twoHighestEarned_nextTwoShop_lastRandom_deityAlwaysEarned() {
        val r = MediaCards.routed(list())
        for (step in MediaCards.STEPS) {
            val g = r.filter { it.step == step }
            assertEquals("step $step", listOf(2, 2, 1), listOf(MediaCards.EARNED, MediaCards.SHOP, MediaCards.RANDOM).map { r -> g.count { it.route == r } })
            assertTrue(g.filter { it.rarity == "DEITY" }.all { it.route == MediaCards.EARNED })
            val earnedMin = g.filter { it.route == MediaCards.EARNED }.minOf { Rarity.valueOf(it.rarity).ordinal }
            val otherMax = g.filter { it.route != MediaCards.EARNED }.maxOf { Rarity.valueOf(it.rarity).ordinal }
            assertTrue("step $step: earned are the highest tiers", earnedMin >= otherMax)
        }
        assertEquals(r, MediaCards.routed(r)) // stable
    }

    @Test fun install_onceAndValid_offWhileSwitchedOff() {
        val st = hero()
        assertNull("switched off (D634)", MediaCards.install(st, 1, list(), t0, approved = false))
        assertNull("no card book yet", MediaCards.install(RpgState(heroClass = "MONK"), 1, list(), t0))
        assertNull("too many", MediaCards.install(st, 1, list() + MediaCard(31, "x", "COMMON", 0, "EARNED"), t0))
        assertNull("repeated ord", MediaCards.install(st, 1, list().map { if (it.ord == 2) it.copy(ord = 1) else it }, t0))
        assertNull("bad step", MediaCards.install(st, 1, list().map { if (it.ord == 2) it.copy(step = 10) else it }, t0))
        assertNull("bad name", MediaCards.install(st, 1, list().map { if (it.ord == 2) it.copy(name = "a\u0000b") else it }, t0))
        assertNull("too many deity", MediaCards.install(st, 1, list().map { if (it.ord <= 4) it.copy(rarity = "DEITY") else it }, t0))
        val a = MediaCards.install(st, 1, list(), t0)!!
        assertEquals(t0, a.cards.media.from)
        assertEquals(30, a.cards.media.sets[1]!!.cards.size)
        assertNull(MediaCards.problem(a))
    }

    // ------------------------------------------------------------------ steps (rules 1-4)

    @Test fun start_paysEarned_andOneRandomDropFromAnotherTitle_once() {
        var st = installed(hero(), 1, 2)
        // Title 2 reached 20 % first: its start and 20 % cards unlock (its random cards join the pool).
        st = MediaCards.round(st, listOf(manga(2, 25)), t0 + min, "d", calm = false)
        val first = st.cards.media.ents.values.filter { !it.revoked }
        assertEquals("title 2 seen first at 20 %: start only (2 earned), the 20 % step was reached before it was judged", 2, first.count { it.how == "earn" })
        assertEquals(20, st.cards.media.base[2])
        // Title 1 starts: 2 earned + 1 drop from title 2's unlocked random cards.
        st = MediaCards.round(st, listOf(manga(1, 1), manga(2, 25)), t0 + 2 * min, "d", calm = false)
        val e1 = st.cards.media.ents.values.filter { it.ev == 1L && !it.revoked }
        assertEquals(2, e1.count { it.how == "earn" })
        val drop = e1.single { it.how == "drop" }
        assertEquals(2L, drop.item)
        assertEquals(MediaCards.RANDOM, st.cards.media.sets[2]!!.cards.single { it.ord == drop.ord }.route)
        // Paid once: the same round again changes nothing.
        val again = MediaCards.round(st, listOf(manga(1, 1), manga(2, 25)), t0 + 3 * min, "d", calm = false)
        assertEquals(st, again)
        // Records and the invariant hold after the write's note.
        val n = noted(st, t0 + 3 * min)
        assertTrue(Cards.invariant(n))
        assertTrue(n.cards.acq.any { it.src == "media" })
        assertNull(Cards.problem(n))
        assertTrue(Ledger.audit(n).ok)
        // Each new card has its vault line.
        assertTrue(n.vault.entries.any { it.id == Vault.idOf(drop.id) })
    }

    @Test fun steps_payOncePerStep_andFinishPays100() {
        var st = installed(hero(), 1)
        st = MediaCards.round(st, listOf(manga(1, 1)), t0 + min, null, false)
        st = MediaCards.round(st, listOf(manga(1, 41)), t0 + 20 * min, null, false)
        assertEquals(6, st.cards.media.ents.values.count { it.how == "earn" && !it.revoked }) // 0, 20, 40
        st = MediaCards.round(st, listOf(manga(1, 41).copy(status = Status.FINISHED, finishedAt = t0)), t0 + 40 * min, null, false)
        assertEquals(12, st.cards.media.ents.values.count { it.how == "earn" && !it.revoked })
        assertTrue(ownedOf(st, 1).any { it.rarity == "DEITY" })
    }

    @Test fun undo_insideTheWindowTakesBack_redoGivesTheSame_afterTheWindowNothing() {
        var st = installed(hero(), 1, 2)
        st = MediaCards.round(st, listOf(manga(1, 1), manga(2, 1)), t0 + min, null, false)
        st = MediaCards.round(st, listOf(manga(1, 21), manga(2, 1)), t0 + 2 * min, null, false)
        val got = st.cards.media.ents.values.filter { it.ev == 1L && it.evStep == 20 && !it.revoked }
        assertTrue(got.isNotEmpty())
        // Undo back under 20 % inside the window: the 20 % cards go (count, claim), a correction is written.
        val back = MediaCards.round(st, listOf(manga(1, 15), manga(2, 1)), t0 + 4 * min, null, false)
        for (e in got) {
            assertTrue(back.cards.media.ents[e.id]!!.revoked)
            assertFalse(e.id in back.claimed)
            assertEquals(0, back.stickers[e.card] ?: 0)
        }
        assertTrue(back.ledger.entries.any { it.cls == Ledger.CORRECTION && it.link == got.first().id })
        assertNull(Cards.problem(noted(back, t0 + 4 * min)))
        // The redo lands on the same cards (also the same drop).
        val redo = MediaCards.round(back, listOf(manga(1, 22), manga(2, 1)), t0 + 5 * min, null, false)
        assertEquals(got.map { it.id to it.card }.toSet(), redo.cards.media.ents.values.filter { it.ev == 1L && it.evStep == 20 && !it.revoked }.map { it.id to it.card }.toSet())
        // After the window nothing is taken back.
        val late = MediaCards.round(redo, listOf(manga(1, 15), manga(2, 1)), t0 + 5 * min + Surprises.UNDO_WINDOW_MS, null, false)
        assertEquals(redo.cards.media.ents, late.cards.media.ents)
        assertEquals(redo.claimed, late.claimed)
        assertEquals(redo.stickers, late.stickers)
        assertEquals("the shop now sells from the lower step (ChatGPT F04)", 0, late.cards.media.reached[1])
    }

    @Test fun switchedOff_grantsNothing_andARestoredBlockIsRefused() {
        val st = installed(hero(), 1)
        assertEquals(st, MediaCards.round(st, listOf(manga(1, 50)), t0 + min, null, false, approved = false))
        assertNotNull(MediaCards.problem(st.cards, approved = false))
    }

    @Test fun titleNotStarted_orWithoutList_paysNothing() {
        val st = installed(hero(), 1)
        assertEquals(st, MediaCards.round(st, listOf(manga(1, 0)), t0 + min, null, false))
        assertEquals(st, MediaCards.round(st, listOf(manga(9, 50)), t0 + min, null, false))
    }

    // ------------------------------------------------------------------ shop (D632)

    @Test fun shop_sellsOneAtATimeAtCraftPrice_goldChecked_final() {
        var st = installed(hero(gold = 10_000), 1)
        st = MediaCards.round(st, listOf(manga(1, 1)), t0 + min, null, false)
        val o = MediaCards.offer(st, 1, 0)!!
        assertEquals(MediaCards.SHOP, st.cards.media.sets[1]!!.cards.single { it.ord == o.ord }.route)
        assertEquals(Crafting.GOLD[o.rarity], o.gold)
        val poor = MediaCards.buy(st.copy(gold = o.gold - 1), o, 0, t0 + 2 * min)
        assertTrue(poor is MediaCards.Result.No)
        val ok = MediaCards.buy(st, o, 0, t0 + 2 * min) as MediaCards.Result.Ok
        val b = ok.st
        assertEquals(10_000 - o.gold, b.gold)
        assertEquals(1, b.stickers[o.card])
        assertTrue(MediaCards.buyId(1, o.ord) in b.claimed)
        assertTrue(MediaCards.buy(b, o, 0, t0 + 3 * min) is MediaCards.Result.No) // never twice
        val n = noted(b, t0 + 3 * min)
        assertNull(Cards.problem(n))
        assertTrue(n.cards.acq.any { it.src == "buy" && it.card == o.card })
        Ledger.audit(n).let { assertTrue("${it.diff} ${it.overPaid} ${it.unclaimed}", it.ok) }
        // A buy is final: a later round never takes it back.
        assertEquals(1, MediaCards.round(n, listOf(manga(1, 0, started = false)), t0 + 4 * min, null, false).stickers[o.card])
        // A changed offer is refused.
        val next = MediaCards.offer(n, 1, 0)!!
        assertTrue(MediaCards.buy(n, next.copy(gold = 1), 0, t0 + 5 * min) is MediaCards.Result.No)
    }

    @Test fun shop_passedEarnedCards_areSoldWhenSeenLate_neverADeity() {
        var st = installed(hero(), 1)
        st = MediaCards.round(st, listOf(manga(1, 100).copy(status = Status.FINISHED)), t0 + min, null, false)
        val w = MediaCards.waiting(st, 1, 100)
        assertTrue(w.none { it.rarity == Rarity.DEITY })
        val routes = st.cards.media.sets[1]!!.cards.associateBy { it.ord }
        assertTrue("passed earned cards are on sale", w.any { routes[it.ord]!!.route == MediaCards.EARNED })
        assertTrue(w.none { routes[it.ord]!!.route == MediaCards.EARNED && routes[it.ord]!!.step == 0 })
        // The shelf shows them as shop cards.
        val t = MediaCards.titles(st, listOf(manga(1, 100).copy(status = Status.FINISHED))).single()
        assertTrue(t.cards.filter { c -> w.any { it.card == c.id } }.all { it.route == MediaShelf.Route.SHOP })
    }

    // ------------------------------------------------------------------ online row (design §3)

    @Test fun online_neverCarriesTheBlock_replaceKeepsThePhonesAndFollowsClaims() {
        var st = installed(hero(), 1, 2)
        st = noted(MediaCards.round(st, listOf(manga(1, 21), manga(2, 21)), t0 + min, null, false), t0 + min)
        val cloud = Cards.forCloud(st.cards)
        assertTrue(cloud.media.empty)
        val text = kotlinx.serialization.json.Json.encodeToString(CardBook.serializer(), cloud)
        assertFalse(text.contains("Mcb card"))
        // Replace with an online copy whose claims lack one earned card: it is revoked here (count from that copy).
        val lost = st.cards.media.ents.values.first { it.how == "earn" }
        val online = st.copy(claimed = st.claimed - lost.id, cards = cloud)
        val r = HeroSections.compose(st, online, st.identity)
        assertEquals(st.cards.media.sets, r.cards.media.sets)
        assertTrue(r.cards.media.ents[lost.id]!!.revoked)
        // A buy the online copy doesn't know goes with its claim (gold and copy come from that copy).
        val o = MediaCards.offer(st, 1, 20)!!
        val bought = (MediaCards.buy(st, o, 20, t0 + 2 * min) as MediaCards.Result.Ok).st
        val r2 = HeroSections.compose(bought, st.copy(cards = cloud), bought.identity)
        assertNull(r2.cards.media.ents[MediaCards.buyId(1, o.ord)])
        assertNull(MediaCards.problem(r2))
    }

    // ------------------------------------------------------------------ backup (format 31, media cards C2)

    @Test fun backup_format31_cardBacksRoundTrip_formats30AndOlderRefuseThem() {
        val backs = list().mapIndexed { i, c -> if (i < 2) c.copy(why = "A made-up reason ${i + 1}.", src = listOf("https://example.org/mcc/${i + 1}"), role = "an invented figure", scene = "a small made-up scene") else c }
        val st = MediaCards.install(hero(), 1, backs, t0)!!
        assertNull(MediaCards.problem(st))
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks) // P6-11b: 32
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse("a format-30 app refuses it", BackupCheck.inspect(text, true, current = 30) is Inspection.Ok)
        val d30 = BackupFormat.seal(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0).copy(version = 30, checksum = null))
        val p = BackupCheck.inspect(BackupFormat.encode(d30), true)
        assertTrue("card backs in a format-30 file: $p", p is Inspection.Problem && p.reason.contains("media card backs"))
        // Cards without backs write no back keys, so a format-30-shaped list stays readable as it was.
        val plain = MediaCards.install(hero(), 1, list(), t0)!!
        assertFalse(BackupFormat.backKeys(BackupFormat.make(emptyList(), emptyList(), plain, PortableSettings(), true, "test", t0).rpg))
        assertTrue(BackupFormat.backKeys(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0).rpg))
        // A damaged back is refused when the list is frozen (and never saved).
        assertNull(MediaCards.install(hero(), 1, list().mapIndexed { i, c -> if (i == 0) c.copy(src = listOf("http://example.org/plain")) else c }, t0))
        assertNull(MediaCards.install(hero(), 1, list().mapIndexed { i, c -> if (i == 0) c.copy(why = "x".repeat(201)) else c }, t0))
    }

    // ------------------------------------------------------------------ backup (format 30)

    @Test fun backup_format30RoundTrip_olderAppRefuses_oldFilesWithMediaRefused_damageRefused() {
        var st = installed(hero(), 1, 2)
        st = noted(MediaCards.round(st, listOf(manga(1, 21), manga(2, 41)), t0 + min, null, false), t0 + min)
        st = noted((MediaCards.buy(st, MediaCards.offer(st, 2, 40)!!, 40, t0 + 2 * min) as MediaCards.Result.Ok).st, t0 + 2 * min)
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), st, PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks) // P6-11b: 32
        assertEquals(st, BackupFormat.decodeHero(ok.data.rpg!!))
        assertFalse("a format-29 app refuses it", BackupCheck.inspect(text, true, current = 29) is Inspection.Ok)
        fun refused(s: RpgState, version: Int = 31): Boolean {
            val d = BackupFormat.make(emptyList(), emptyList(), s, PortableSettings(), true, "test", t0).let { if (version == 31) it else BackupFormat.seal(it.copy(version = version, checksum = null)) }
            return BackupCheck.inspect(BackupFormat.encode(d), true) is Inspection.Problem
        }
        assertFalse(refused(st))
        assertTrue("a media block in a format-29 file", refused(st, 29))
        // A format-29 file with an empty media key is refused too (by key).
        val d29 = BackupFormat.make(emptyList(), emptyList(), st.copy(cards = st.cards.copy(media = MediaBook())), PortableSettings(), true, "test", t0)
        val rpg = d29.rpg as JsonObject
        val cards = (rpg["cards"] as JsonObject).let { JsonObject(it + ("media" to buildJsonObject { put("from", JsonPrimitive(0)) })) }
        val hand = BackupFormat.seal(d29.copy(version = 29, rpg = JsonObject(rpg + ("cards" to cards)), checksum = null))
        assertTrue(BackupCheck.inspect(BackupFormat.encode(hand), true) is Inspection.Problem)
        // Damage is refused whole.
        val m = st.cards.media
        val e = m.ents.values.first { it.how == "earn" }
        val b = m.ents.values.first { it.how == "buy" }
        fun with(x: MediaBook) = st.copy(cards = st.cards.copy(media = x))
        assertTrue(refused(with(m.copy(from = 0))))
        assertTrue(refused(with(m.copy(base = m.base + (1L to 30)))))
        assertTrue(refused(with(m.copy(base = m.base + (77L to 20)))))
        assertTrue(refused(with(m.copy(sets = m.sets + (1L to m.sets[1]!!.copy(cards = m.sets[1]!!.cards.map { it.copy(route = "SHOP") }))))))
        assertTrue(refused(with(m.copy(ents = m.ents + (e.id to e.copy(card = MediaCards.cardOf(9, 9)))))))
        assertTrue(refused(with(m.copy(ents = m.ents + (e.id to e.copy(evStep = 40))))))
        assertTrue(refused(with(m.copy(ents = m.ents + (b.id to b.copy(gold = 1))))))
        assertTrue(refused(with(m.copy(ents = m.ents + (b.id to b.copy(revoked = true))))))
        assertTrue("claim doesn't match", refused(st.copy(claimed = st.claimed - e.id)))
        assertTrue("before the start", refused(with(m.copy(ents = m.ents + (e.id to e.copy(at = m.from - 1))))))
        // Switched off (production): any media block is refused as from a newer version; an empty one is fine.
        assertNotNull(MediaCards.problem(st.cards, approved = false))
        assertNull(MediaCards.problem(st.cards.copy(media = MediaBook()), approved = false))
    }

    // ------------------------------------------------------------------ review fixes (A-M2, A-M3, A-L3, A-L6, L8)

    @Test fun install_neverReplacesAListWithAGrant_alsoATakenBackOne() {
        var st = installed(hero(), 1, 2)
        assertNotNull("replace before any grant is allowed", MediaCards.install(st, 1, list().reversed(), t0))
        st = MediaCards.round(st, listOf(manga(1, 1), manga(2, 1)), t0 + min, null, false)
        st = MediaCards.round(st, listOf(manga(1, 0, started = false), manga(2, 1)), t0 + 2 * min, null, false) // Undo the start
        assertTrue(st.cards.media.ents.values.any { it.item == 1L && it.revoked })
        val other = list().map { if (it.ord == 3) it.copy(rarity = "LEGENDARY") else it }
        assertNull(MediaCards.install(st, 1, other, t0 + 3 * min))
        assertNull(Cards.problem(noted(st, t0 + 3 * min)))
        assertNull("an unknown tier refuses, never throws", MediaCards.install(hero(), 5, list().map { if (it.ord == 1) it.copy(rarity = "MYTHIC") else it }, t0))
        assertNull("name too long", MediaCards.install(hero(), 5, list().map { if (it.ord == 1) it.copy(name = "x".repeat(61)) else it }, t0))
        assertNull("a 5th Legendary", MediaCards.install(hero(), 5, list().map { if (it.ord in 1..5) it.copy(rarity = "LEGENDARY") else it }, t0))
    }

    @Test fun buy_withTheClockBeforeTheStart_isRefused() {
        var st = installed(hero(), 1)
        st = MediaCards.round(st, listOf(manga(1, 1)), t0 + min, null, false)
        val o = MediaCards.offer(st, 1, 0)!!
        assertTrue(MediaCards.buy(st, o, 0, t0 - 1) is MediaCards.Result.No)
    }

    @Test fun start_readyCards_twoShopOneRandomWaiting() {
        var st = installed(hero(), 1)
        st = MediaCards.round(st, listOf(manga(1, 1)), t0 + min, null, false)
        assertEquals(2, MediaCards.waiting(st, 1, 0).size)
        val t = MediaCards.titles(st, listOf(manga(1, 1))).single()
        val ready = MediaShelf.slots(t, st.stickers).filter { it.state == MediaShelf.State.READY }
        assertEquals(listOf(MediaShelf.Route.SHOP, MediaShelf.Route.SHOP, MediaShelf.Route.RANDOM), ready.map { it.card.route }.sorted())
    }

    @Test fun ids_stableAndDistinct() {
        assertEquals("ent:card:media:7:3", MediaCards.earnId(7, 3))
        assertEquals("ent:card:media-buy:7:3", MediaCards.buyId(7, 3))
        assertEquals("ent:card:media-drop:7:s20", MediaCards.dropId(7, 20))
        assertEquals(MediaCards.cardOf(7, 3), MediaCards.cardOf(7, 3))
        assertTrue(Cards.safeNewId(MediaCards.cardOf(7, 3)))
        assertFalse(MediaCards.cardOf(7, 3) == Cards.cardOf(Cards.entId("q25", 7, 1, 25)))
        assertTrue(MediaCards.isMediaRef(MediaCards.earnId(7, 3)) && MediaCards.isMediaRef(MediaCards.dropId(7, 0)))
        assertTrue(MediaCards.isBuyRef(MediaCards.buyId(7, 3)) && !MediaCards.isMediaRef(MediaCards.buyId(7, 3)))
    }
}
