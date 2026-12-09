package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.CompletionRules
import com.hobbies.tracker.data.InboxState
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * P4-07 (D139–D143): the audit ledger on the derived reward engine. Runs the same pure code as the phone
 * ([RewardRound], [Ledger], [Shop], [Surprises], [RecapRewards], [Runs], [CompletionRules]).
 */
class LedgerTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val min = 60_000L
    private val hour = 60 * min
    private val day = 24 * hour
    /** Monday 2026-11-30 12:00 UTC. */
    private val t0 = 1_796_040_000_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** A sticker for rolls (the JVM has no sticker assets). */
    private fun stk(id: String, r: Rarity = Rarity.COMMON) = Sticker(id, StickerSet.FF9, "Test $id", Kind.CHARACTER, r)

    /** A phone in memory, like StableRewardsTest.Sim, but every change goes through [Ledger.guard] like RpgStore.update. */
    inner class Sim(items: List<Item>, logs: List<LogEntry> = emptyList(), var st: RpgState, var now: Long = t0, var freezeOn: Boolean = true, var pause: Set<LocalDate> = emptySet()) {
        val items = items.toMutableList()
        val logs = logs.toMutableList()
        var nextLog = (logs.maxOfOrNull { it.id } ?: 0) + 1
        var roll: (String, String) -> Sticker? = { _, _ -> null }
        var lastPayout: RewardRound.Payout? = null

        fun date(t: Long = now): LocalDate = java.time.Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
        fun base() = Snapshot(items.toList(), logs.toList(), freezeOn, 0, pause, asOf = date())
        fun snap() = base().let { it.copy(savedDays = Rpg.savedDays(it, st, freezeOn, now)) }
        fun hero() = Rpg.hero(snap(), st, emptySet(), freezeOn, now)

        /** RpgStore.update(process) without Android. */
        fun update(f: (RpgState) -> RpgState) { val b = st; st = Ledger.guard(b, f(b), now) }

        fun process(firstTime: Boolean = false): List<RpgEvent> {
            var paid = emptyList<RpgEvent>()
            update { start ->
                val (h, ev) = RewardRound.prepare(start, snap(), emptySet(), freezeOn, now)
                var s = h.state
                paid = ev
                if (ev.isNotEmpty() || h.level != s.lastLevel) {
                    val p = RewardRound.pay(s, ev, now, firstTime, roll)
                    lastPayout = p
                    s = p.state.copy(lastLevel = h.level)
                }
                s
            }
            return paid
        }

        fun item(id: Long) = items.first { it.id == id }
        fun set(i: Item) { items.replaceAll { if (it.id == i.id) i else it } }

        fun plus(id: Long, process: Boolean = true, at: Long = now): Long {
            val i = item(id)
            val (next, minutes, units) = when (i.type) {
                MediaType.MANGA -> Triple(i.copy(chapter = i.chapter + 1), 6, 1.0)
                MediaType.GAME -> Triple(i.copy(hoursPlayed = i.hoursPlayed + 1), 60, 1.0)
                MediaType.AUDIOBOOK -> Triple(i.copy(chapter = i.chapter + 1), 30, 1.0)
                MediaType.EBOOK -> Triple(i.copy(percent = (i.percent + 5).coerceAtMost(100)), 20, 5.0)
                else -> Triple(i.copy(episode = i.episode + 1), i.episodeMinutes ?: 24, 1.0)
            }
            set(next)
            val lid = nextLog++
            logs += LogEntry(lid, id, i.moment, i.type, at, minutes, units, "PLUS")
            if (process) process()
            return lid
        }

        fun undo(before: Item, logId: Long) { set(before); logs.removeAll { it.id == logId }; process() }
        fun finish(id: Long) { set(item(id).copy(status = Status.FINISHED, finishedAt = now)); process() }
        fun days(n: Long) { now += n * day }
        fun minutes(n: Long) { now += n * min }
        fun reload() { st = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), st)) }

        fun assertBooks(msg: String = "") {
            val a = Ledger.audit(st)
            assertTrue("$msg books balance: ${a.diff}", a.ok)
            assertTrue("$msg no reward paid twice: ${a.overPaid}", a.overPaid.isEmpty())
            assertTrue("$msg every paid reward is claimed: ${a.unclaimed}", a.unclaimed.isEmpty())
            assertEquals("$msg no drift", 0, st.ledger.entries.count { it.cls == Ledger.DRIFT })
        }
    }

    private fun manga(id: Long = 1, ch: Int = 0, total: Int? = 20) =
        Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = ch, totalChapters = total, addedAt = t0 - 30 * day)
    private fun hero(gold: Int = 2000) = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = gold)
    private fun fresh(items: List<Item>, gold: Int = 2000) = Sim(items, st = hero(gold)).also { it.process(firstTime = true) }

    private fun fixture(name: String) = listOf(java.io.File("../test-fixtures/$name"), java.io.File("test-fixtures/$name")).first { it.exists() }.readText()

    // ------------------------------------------------------------------ checkpoint / migration (D141)

    @Test fun l01_checkpointChangesNothingButTheLedgerAndIsIdempotent() {
        val file = Json { ignoreUnknownKeys = true }.decodeFromString(LegacyFile.serializer(), fixture("b03a/legacy-heroes.json"))
        TimeZone.setDefault(TimeZone.getTimeZone(file.zone))
        for (h in file.heroes) {
            val st = h.hero
            val c = Ledger.ensure(st, h.now, "update")
            assertEquals("${h.name}: only the ledger changes", st, c.copy(ledger = RewardLedger()))
            assertEquals(Ledger.VERSION, c.ledger.version)
            val cp = c.ledger.cp!!
            assertEquals("${h.name}: checkpoint = exact balances", Ledger.balances(st), cp.bal)
            assertEquals(st.claimed.size, cp.claimed)
            assertEquals("update", cp.why)
            assertTrue(c.ledger.entries.isEmpty())
            assertEquals("${h.name}: idempotent", c, Ledger.ensure(c, h.now + day, "restore"))
            assertTrue(Ledger.audit(c).ok)
        }
    }

    @Test fun l02_legacyHeroesFirstRoundAfterUpdateKeepsEverythingAndBalances() {
        val file = Json { ignoreUnknownKeys = true }.decodeFromString(LegacyFile.serializer(), fixture("b03a/legacy-heroes.json"))
        TimeZone.setDefault(TimeZone.getTimeZone(file.zone))
        for (h in file.heroes) {
            val pause = h.pauseDays.split(',').filter { it.isNotBlank() }.map { LocalDate.parse(it.trim()) }.toSet()
            // The same round without the ledger (the engine as before P4-07) and with it.
            val plain = Sim(h.items, h.logs, st = h.hero, now = h.now, freezeOn = h.freezeOn, pause = pause)
            val (ph, pev) = RewardRound.prepare(plain.st, plain.snap(), emptySet(), plain.freezeOn, plain.now)
            val before = RewardRound.pay(ph.state, pev, plain.now, false) { _, _ -> null }.state.copy(lastLevel = ph.level)
            val s = Sim(h.items, h.logs, st = h.hero, now = h.now, freezeOn = h.freezeOn, pause = pause)
            val ev = s.process()
            assertEquals("${h.name}: same rewards", pev.map { it.id }, ev.map { it.id })
            // Apart from the ledger and the D143 switch-over moment (a new field), the hero is exactly as before P4-07.
            val norm = { x: RpgState -> x.copy(ledger = RewardLedger(), stable = x.stable.copy(speedFrom = 0)) }
            assertEquals("${h.name}: same hero apart from the ledger", norm(before), norm(s.st))
            assertEquals(h.now, s.st.stable.speedFrom)
            val hp = Rpg.hero(plain.snap(), before, emptySet(), h.freezeOn, h.now)
            val hs = s.hero()
            assertEquals(hp.xp, hs.xp); assertEquals(hp.level, hs.level); assertEquals(hp.weaponTier, hs.weaponTier); assertEquals(hp.stats, hs.stats)
            // The checkpoint is the hero as the update found it (before this round's owed rewards).
            assertEquals(Ledger.balances(h.hero), s.st.ledger.cp!!.bal)
            assertEquals("${h.name}: one entry per paid reward", ev.map { it.id }, s.st.ledger.entries.map { it.ref })
            s.assertBooks(h.name)
            // No flood: again, after a reload, one hour later.
            val st = s.st
            s.process(); s.reload(); s.process()
            assertEquals(st, s.st)
        }
    }

    // ------------------------------------------------------------------ every reward, once (D139/D140)

    @Test fun l03_progressRoundsWriteOneEntryPerRewardWithItsClass() {
        val s = fresh(listOf(manga(total = 10)))
        val start = s.st.claimed
        repeat(10) { s.plus(1); s.minutes(30) }
        s.finish(1)
        val newClaims = s.st.claimed - start
        val refs = s.st.ledger.entries.filter { it.cls != Ledger.SPEND }.map { it.ref }
        assertTrue("every new claim has an entry", newClaims.all { it in refs })
        assertTrue(s.st.ledger.entries.any { it.ref == "kill:1" && it.cls == Ledger.VICTORY })
        assertTrue(s.st.ledger.entries.any { it.ref.startsWith("drop:1:") && it.cls == Ledger.LOOT })
        assertTrue(s.st.ledger.entries.filter { it.ref.startsWith("level:") }.all { it.cls == Ledger.LEVEL })
        assertTrue(s.st.ledger.entries.filter { it.ref.startsWith("quest") }.all { it.cls == Ledger.QUEST })
        val seqs = s.st.ledger.entries.map { it.seq }
        assertEquals("seq 1, 2, 3 … never reused", (1L..seqs.size).toList(), seqs)
        s.assertBooks()
    }

    @Test fun l04_duplicateRetryAndRestartPayNothingAgain() {
        val s = fresh(listOf(manga()))
        s.plus(1); s.plus(1)
        val st = s.st
        assertTrue(s.process().isEmpty())
        assertEquals(st, s.st)
        s.reload(); s.process()
        assertEquals(st, s.st)
        s.assertBooks()
    }

    @Test fun l05_overlappingEventsInOneRoundEachGetTheirOwnEntry() {
        val s = fresh(listOf(manga(total = 4)))
        // One round: drops (25 %, 50 %, …) + kill + level-up from a typed jump plus a finish.
        s.set(s.item(1).copy(chapter = 4, status = Status.FINISHED, finishedAt = s.now))
        s.logs += LogEntry(s.nextLog++, 1, Moment.QUICK, MediaType.MANGA, s.now, 600, 4.0, "PLUS")
        val ev = s.process()
        assertTrue(ev.size >= 3)
        assertEquals(ev.map { it.id }, s.st.ledger.entries.takeLast(ev.size).map { it.ref })
        assertEquals("gold of the round = gold of its entries", ev.sumOf { it.gold }, s.st.ledger.entries.takeLast(ev.size).sumOf { it.d.gold })
        s.assertBooks()
    }

    @Test fun l06_undoOfASurpriseIsALinkedCorrectionAndRedoNeverPaysTwice() {
        // Find a seed whose first +1 gives a surprise.
        for (seed in 1L..400L) {
            val s = Sim(listOf(manga(total = 200)), st = hero().copy(seed = seed)).also { it.process(firstTime = true) }
            s.minutes(5)
            val before = s.item(1)
            val lid = s.plus(1)
            val sid = s.st.claimed.firstOrNull { Surprises.isSurprise(it) && Surprises.logIdOf(it) == lid } ?: continue
            assertTrue(s.st.ledger.entries.any { it.ref == sid && it.cls == Ledger.SURPRISE })
            s.minutes(1)
            s.undo(before, lid)
            val corr = s.st.ledger.entries.last()
            assertEquals(Ledger.CORRECTION, corr.cls)
            assertEquals(sid, corr.link)
            assertEquals(0, Ledger.net(s.st)[sid] ?: 0)
            s.assertBooks("after undo")
            // Redo: the same +1 again reuses the frozen roll (B03a); net at most one.
            s.minutes(1)
            s.plus(1)
            assertTrue(Ledger.net(s.st).values.all { it in 0..1 })
            s.assertBooks("after redo")
            return
        }
        fail("no seed gave a surprise")
    }

    @Test fun l07_lateSyncPaysOnlyWhatIsNotClaimed() {
        val s = fresh(listOf(manga()))
        s.plus(1); s.days(3)
        val claimed = s.st.claimed
        // A log made three days ago arrives now.
        s.plus(1, process = true, at = s.now - 3 * day + hour)
        val new = s.st.claimed - claimed
        assertEquals(new.toSet(), s.st.ledger.entries.map { it.ref }.filter { it in new }.toSet())
        s.assertBooks()
    }

    @Test fun l08_wrongCompletionKeepsTheKillAndNeverPaysItTwice() {
        val s = fresh(listOf(manga(total = 3)))
        repeat(3) { s.plus(1) }
        s.finish(1)
        assertEquals(1, s.st.ledger.entries.count { it.ref == "kill:1" })
        // "Not finished yet": back to active, then finished again.
        s.set(s.item(1).copy(status = Status.ACTIVE, finishedAt = null)); s.process()
        s.minutes(10); s.finish(1)
        assertEquals(1, s.st.ledger.entries.count { it.ref == "kill:1" })
        assertTrue(s.st.ledger.entries.none { it.link == "kill:1" })
        s.assertBooks()
    }

    // ------------------------------------------------------------------ shop and skills (spend)

    @Test fun l09_shopAndSkillChangesAreSpendEntries() {
        val s = fresh(listOf(manga()), gold = 5000)
        s.update { RewardRound.buyFreeze(it, s.now)!! }
        s.update { Shop.home(it, s.now)!! }
        var got = emptyList<Sticker>()
        s.update { st -> Shop.pack(st, s.now) { n -> stk("p$n") }!!.also { got = it.second }.first }
        s.update { st -> Shop.pack(st, s.now) { n -> stk("p$n") }!!.first } // duplicates: refund
        s.update { Shop.perk(it, Perk.SCHOLAR, s.now) }
        val refs = s.st.ledger.entries.map { it.ref }
        assertTrue(refs.contains("shop:freeze:1")); assertTrue(refs.contains("shop:home:1")); assertTrue(refs.contains("shop:pack:1"))
        assertTrue(refs.contains("shop:pack:2")); assertTrue(refs.contains("perk:SCHOLAR:1"))
        assertTrue(s.st.ledger.entries.filter { it.ref.startsWith("shop:") || it.ref.startsWith("perk:") }.all { it.cls == Ledger.SPEND })
        assertEquals(3, got.size)
        assertTrue("the second pack refunds duplicates", s.st.ledger.entries.first { it.ref == "shop:pack:2" }.refund > 0)
        s.assertBooks()
    }

    // ------------------------------------------------------------------ guard, drift, fold

    @Test fun l10_aChangeThatBypassesTheLedgerIsBookedAsDrift() {
        val s = fresh(listOf(manga()))
        val gold = s.st.gold
        s.update { it.copy(gold = it.gold + 7) }
        val e = s.st.ledger.entries.last()
        assertEquals(Ledger.DRIFT, e.cls)
        assertEquals(7, e.d.gold)
        assertEquals(gold + 7, s.st.gold)
        assertTrue(Ledger.audit(s.st).ok)
        assertEquals(1, s.st.ledger.drift)
    }

    @Test fun l11_foldKeepsTheBooksAndAHash() {
        var st = Ledger.ensure(hero(), t0, "update")
        repeat(Ledger.FOLD_AT + 50) { n -> val b = st; st = Ledger.post(b.copy(gold = b.gold + 1, goldEarned = b.goldEarned + 1), "drop:9:$n", Ledger.LOOT, t0 + n, Bal(gold = 1, earned = 1)) }
        val folded = Ledger.fold(st)
        assertEquals(Ledger.FOLD_AT + 50 - Ledger.FOLD_N, folded.ledger.entries.size)
        assertEquals(Ledger.FOLD_N, folded.ledger.cp!!.folded)
        assertEquals(1L, folded.ledger.cp!!.foldedFirst); assertEquals(Ledger.FOLD_N.toLong(), folded.ledger.cp!!.foldedLast)
        assertEquals(64, folded.ledger.cp!!.foldedHash.length)
        assertTrue(Ledger.audit(folded).ok)
        assertEquals(folded, Ledger.fold(folded).let { if (it.ledger.entries.size > Ledger.FOLD_AT) Ledger.fold(it) else it })
        assertEquals("seq continues after a fold", Ledger.FOLD_AT + 50L, folded.ledger.seq)
    }

    @Test fun l12_propertyRandomActionsKeepTheBooks() {
        for (seed in 1L..12L) {
            val r = java.util.Random(seed)
            val s = Sim(listOf(manga(1, total = 40), Item(2, "Test Game 2", MediaType.GAME, Moment.DECK, Status.ACTIVE, addedAt = t0 - 30 * day)), st = hero(4000).copy(seed = seed)).also { it.process(firstTime = true) }
            var n = 0
            s.roll = { _, id -> if (id.hashCode() % 2 == 0) stk("r${(id.hashCode() and 7)}") else null }
            repeat(120) {
                when (r.nextInt(9)) {
                    0, 1, 2 -> s.plus(1 + r.nextInt(2).toLong())
                    3 -> { val id = 1 + r.nextInt(2).toLong(); val b = s.item(id); val l = s.plus(id); s.minutes(1); s.undo(b, l) }
                    4 -> s.minutes(r.nextInt(600).toLong())
                    5 -> s.days(1)
                    6 -> s.update { RewardRound.buyFreeze(it, s.now) ?: it }
                    7 -> s.update { Shop.pack(it, s.now) { k -> stk("q${(k + n++) % 5}") }?.first ?: it }
                    else -> s.reload()
                }
                s.assertBooks("seed $seed step $it")
            }
        }
    }

    // ------------------------------------------------------------------ storage and compatibility (D141)

    @Test fun l13_cloudCopyHasNoLedgerAndJsonRoundTripIsExact() {
        val s = fresh(listOf(manga()))
        s.plus(1)
        val cloud = Ledger.forCloud(s.st)
        assertEquals(RewardLedger(), cloud.ledger)
        val o = json.encodeToJsonElement(RpgState.serializer(), cloud).jsonObject
        assertFalse("no ledger key online", "ledger" in o)
        val back = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), s.st))
        assertEquals(s.st, back)
        // A hero without a ledger (any older file) still reads, with an empty one.
        assertEquals(RewardLedger(), json.decodeFromString(RpgState.serializer(), """{"name":"Old"}""").ledger)
    }

    @Test fun l14_failedSaveLeavesTheOldFileAndThrows() {
        val dir = kotlin.io.path.createTempDirectory("p407").toFile()
        val f = java.io.File(dir, "rpg_state.json")
        HeroFile.write(f, "old")
        assertEquals("old", f.readText())
        // The rename can't replace a directory: the save fails closed.
        val blocked = java.io.File(dir, "blocked.json").also { it.mkdirs(); java.io.File(it, "x").writeText("x") }
        try { HeroFile.write(blocked, "new"); fail("a failed save must throw") } catch (e: java.io.IOException) { }
        assertTrue(blocked.isDirectory)
        dir.deleteRecursively()
    }

    @Test fun l15_failedSaveThenRetryPaysTheSameRewards() {
        val s = fresh(listOf(manga()))
        val st0 = s.st
        s.plus(1)
        val ok = s.st
        // The save of that round failed: the hero on disk (and on screen) is still st0. The next round pays the same.
        s.st = st0
        s.process()
        assertEquals(ok, s.st)
    }

    @Test fun l16_restoreMarkClearsOldCelebrationsAndCheckpointsWithItsReason() {
        val st = hero().copy(pending = listOf(
            BigMoment("level", "Level 9!", "old", at = t0 - day),
            BigMoment("kill", "Boss defeated!", "tagged", at = t0 - day, item = 5),
        ))
        val r = Ledger.afterRestore(st, t0, "restore")
        assertEquals("untagged celebrations of the old file are dropped", listOf(5L), r.pending.map { it.item })
        assertEquals("restore", r.ledger.cp!!.why)
        // A restored file that already has a ledger keeps it exactly.
        val withLedger = Ledger.ensure(hero(), t0 - day, "update")
        assertEquals(withLedger.ledger, Ledger.afterRestore(withLedger, t0, "restore").ledger)
    }

    // ------------------------------------------------------------------ recap fixes (D142)

    @Test fun l17_def18RecapGoldIncludesTheDuplicateRefund() {
        val kill = RpgEvent("kill:5", "kill", 300, 3, "kill1", "Defeated X", 1)
        val drop = RpgEvent("drop:5:9", "drop", 50, 1, null, "90% loot from X", 1)
        val s = stk("dupe", Rarity.RARE)
        val split = RecapRewards.split(listOf(kill to s, drop to null), listOf(kill), setOf(5L), null, t0, refunds = mapOf("kill:5" to 15))
        assertEquals("+365 gold", split.tagged.single().lines.first())
    }

    @Test fun l18_def18PayReportsTheRefundPerEvent() {
        val s = fresh(listOf(manga()))
        s.roll = { _, _ -> stk("same") }
        s.update { it.copy(stickers = it.stickers + ("same" to 1)) } // already owned (booked as drift here on purpose)
        val e = RpgEvent("quest:test", "quest", 25, 0, "daily", "Quest done")
        val p = RewardRound.pay(s.st, listOf(e), s.now, false, s.roll)
        assertEquals(Rarity.COMMON.refund, p.refunds["quest:test"])
        assertEquals(Rarity.COMMON.refund, p.state.ledger.entries.last().refund)
        assertEquals(25 + Rarity.COMMON.refund, p.state.ledger.entries.last().d.gold)
    }

    @Test fun l19_def19TitleAddedAlreadyFinishedGetsNoRecap() {
        val st = InboxState(from = t0 - day)
        val back = Item(7, "Backfilled", MediaType.MANGA, Moment.QUICK, Status.FINISHED, addedAt = t0, finishedAt = t0 - 2 * day + hour)
        val same = Item(8, "Added finished now", MediaType.MANGA, Moment.QUICK, Status.FINISHED, addedAt = t0, finishedAt = t0 + 20_000)
        val real = Item(9, "Really finished", MediaType.MANGA, Moment.QUICK, Status.FINISHED, addedAt = t0 - 10 * day, finishedAt = t0)
        val out = CompletionRules.reconcile(st, listOf(back, same, real), t0 + min) { false }
        assertEquals(listOf(9L), out.recaps.map { it.itemId })
        assertTrue("recorded quietly", out.seen.size == 3)
    }

    // ------------------------------------------------------------------ audiobook replay at speed (D143, DEF-26)

    private fun book(left: Int, status: Status = Status.ACTIVE, fin: Long? = null) =
        Item(3, "Test Book", MediaType.AUDIOBOOK, Moment.CAR, status, totalMinutes = 600, minutesLeft = left, addedAt = t0 - 60 * day, finishedAt = fin)

    private fun replay(runStart: Long) = TitleRuns(run = 2, runStart = runStart, goal = 600.0, goalUnit = "min")

    @Test fun l20_def26ListeningFasterCountsTheBookPositionUpToTwiceTheTime() {
        val logs = listOf(LogEntry(1, 3, Moment.CAR, MediaType.AUDIOBOOK, t0 + hour, 400, 0.0, "TIMER"))
        val done = book(0, Status.FINISHED, t0 + 2 * hour)
        // 400 real minutes, 600 of the book: at 1.5× it reaches the 90 % kill.
        assertEquals(600.0, Runs.runProgress(logs, done, replay(t0), speedFrom = t0 - day), 0.001)
        // Typed "listened to the end" with only 100 minutes: at most 200 count, no kill.
        val few = listOf(LogEntry(1, 3, Moment.CAR, MediaType.AUDIOBOOK, t0 + hour, 100, 0.0, "TIMER"))
        assertEquals(200.0, Runs.runProgress(few, done, replay(t0), speedFrom = t0 - day), 0.001)
        // Never below the old rule (real minutes).
        assertEquals(400.0, Runs.runProgress(logs, book(500), replay(t0), speedFrom = t0 - day), 0.001)
        // A run that began before the switch-over keeps the old rule (rule 5: no change to history).
        assertEquals(400.0, Runs.runProgress(logs, done, replay(t0), speedFrom = t0 + day), 0.001)
        // Other units unchanged.
        val m = manga(total = 10).copy(chapter = 10)
        val ml = listOf(LogEntry(1, 1, Moment.QUICK, MediaType.MANGA, t0 + hour, 6, 3.0, "PLUS"))
        assertEquals(3.0, Runs.runProgress(ml, m, TitleRuns(run = 2, runStart = t0, goal = 10.0, goalUnit = "ch"), speedFrom = t0 - day), 0.001)
    }

    @Test fun l21_def26SpeedRuleStartsAtTheUpdate() {
        val s = fresh(listOf(manga()))
        assertTrue("the switch-over moment is set once", s.st.stable.speedFrom > 0)
        val at = s.st.stable.speedFrom
        s.days(1); s.process(); s.reload(); s.process()
        assertEquals(at, s.st.stable.speedFrom)
    }

    @Test fun l22_summaryLine() {
        val s = fresh(listOf(manga()))
        s.plus(1)
        val text = Ledger.summary(s.st)
        assertNotNull(text)
        assertTrue(text!!, text.contains("books balance"))
        assertNull(Ledger.summary(RpgState()))
    }

    // ------------------------------------------------------------------ round 1 corrections (internal reviews)

    @Test fun l23_undoOfAPaymentMadeBeforeTheCheckpointKeepsTheBooksBalanced() {
        // B-F4 / A-F3: build 272 paid a surprise, the update came inside the Undo window, then the +1 was undone.
        for (seed in 1L..400L) {
            val s = Sim(listOf(manga(total = 200)), st = hero().copy(seed = seed)).also { it.process(firstTime = true) }
            s.minutes(5)
            val before = s.item(1)
            val lid = s.plus(1)
            val sid = s.st.claimed.firstOrNull { Surprises.isSurprise(it) && Surprises.logIdOf(it) == lid } ?: continue
            // The update: the hero as build 272 left it (no ledger), then its checkpoint.
            s.st = s.st.copy(ledger = RewardLedger())
            s.minutes(1)
            s.undo(before, lid)
            val corr = s.st.ledger.entries.last()
            assertEquals(Ledger.CORRECTION, corr.cls)
            assertEquals(sid, corr.link)
            assertFalse(sid in s.st.claimed)
            s.assertBooks("undo of a pre-checkpoint surprise")
            assertTrue(Ledger.summary(s.st)!!.contains("books balance"))
            return
        }
        fail("no seed gave a surprise")
    }

    @Test fun l24_aSecondCorrectionOfTheSamePaymentIsStillCaught() {
        val st0 = Ledger.ensure(hero(), t0, "update")
        val paid = Ledger.post(st0.copy(gold = st0.gold + 10, goldEarned = st0.goldEarned + 10, claimed = st0.claimed + "crit:9"), "crit:9", Ledger.SURPRISE, t0, Bal(gold = 10, earned = 10))
        val once = Ledger.post(paid.copy(gold = paid.gold - 10, goldEarned = paid.goldEarned - 10, claimed = paid.claimed - "crit:9"), "undo:crit:9:1", Ledger.CORRECTION, t0, Bal(gold = -10, earned = -10), link = "crit:9")
        assertTrue(Ledger.audit(once).overPaid.isEmpty())
        val twice = Ledger.post(once, "undo:crit:9:2", Ledger.CORRECTION, t0, Bal(), link = "crit:9")
        assertEquals(listOf("crit:9"), Ledger.audit(twice).overPaid)
    }

    @Test fun l25_def26AKnownLengthWithoutAPositionCountsOnlyTheLoggedTime() {
        // B-F5: a length but no position says nothing about how far this run got.
        val logs = listOf(LogEntry(1, 3, Moment.CAR, MediaType.AUDIOBOOK, t0 + hour, 280, 0.0, "TIMER"))
        val noPosition = book(0, Status.FINISHED, t0 + 2 * hour).copy(minutesLeft = null)
        assertEquals(280.0, Runs.runProgress(logs, noPosition, replay(t0), speedFrom = t0 - day), 0.001)
        val noLength = book(0, Status.FINISHED, t0 + 2 * hour).copy(totalMinutes = null)
        assertEquals(280.0, Runs.runProgress(logs, noLength, replay(t0), speedFrom = t0 - day), 0.001)
    }

    @Test fun l26_aSaveThatFailsWhileWritingKeepsTheOldFileByteForByte() {
        // B-F2: the temp file is flushed to the disk and read back before the rename; a failed write throws and leaves
        // the old file exactly as it was (and no temp file behind).
        val dir = kotlin.io.path.createTempDirectory("p407w").toFile()
        val f = java.io.File(dir, "rpg_state.json")
        HeroFile.write(f, "old hero")
        val old = f.readBytes()
        val real = HeroFile.open
        try {
            HeroFile.open = { file -> object : java.io.FileOutputStream(file) { override fun write(b: ByteArray) { super.write(b, 0, b.size / 2); throw java.io.IOException("disk full") } } }
            try { HeroFile.write(f, "new hero that is longer"); fail("a failed write must throw") } catch (e: java.io.IOException) { }
            assertTrue(old.contentEquals(f.readBytes()))
            assertFalse(java.io.File(f.path + ".tmp").exists())
            // A write whose bytes come back different is refused too.
            HeroFile.open = { file -> java.io.FileOutputStream(file).also { it.write("x".toByteArray()) } }
            try { HeroFile.write(f, "y"); fail("a write that reads back different must throw") } catch (e: java.io.IOException) { }
            assertTrue(old.contentEquals(f.readBytes()))
        } finally { HeroFile.open = real }
        HeroFile.write(f, "new")
        assertEquals("new", f.readText())
        dir.deleteRecursively()
    }

    @Test fun l27_aChangeWithEqualContentStartsNoCheckpoint() {
        // The P4-02 settled rule relies on this: a clean-up that changes nothing books nothing.
        val st = hero()
        val same = st.copy(pending = st.pending.toList())
        assertTrue(Ledger.guard(st, same, t0).ledger.version == 0)
        assertEquals(Ledger.VERSION, Ledger.guard(st, st.copy(stash = listOf("x")), t0).ledger.version)
    }
}
