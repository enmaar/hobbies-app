package com.hobbies.tracker.rpg

import com.hobbies.tracker.backup.BackupCheck
import com.hobbies.tracker.backup.BackupFormat
import com.hobbies.tracker.backup.Inspection
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * P5-03b (D184, D187–D189; I08 producer): the reward vault. Runs the phone's own pure reward round plus the vault steps
 * the app's round runs in the same save ([Vault.prepare], [Vault.surprise], [Vault.big]) on synthetic data.
 */
class P503bTest {
    private var oldZone: TimeZone? = null
    @Before fun utc() { oldZone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")) }
    @After fun back() { oldZone?.let { TimeZone.setDefault(it) } }

    private val min = 60_000L
    private val day = 24 * 60 * min
    /** Monday 2026-11-30 12:00 UTC. */
    private val t0 = 1_796_040_000_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    inner class Sim(items: List<Item>, var st: RpgState, var now: Long = t0) {
        val items = items.toMutableList()
        val logs = mutableListOf<LogEntry>()
        var nextLog = 1L
        var calm = false
        var moveOk = true
        fun date(t: Long = now): LocalDate = java.time.Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
        fun snap() = Rpg.streakView(Snapshot(items.toList(), logs.toList(), true, 0, emptySet(), asOf = date(), offMoments = emptySet()), st, true, now)
        /** The app's round (RpgStore.process): prepare, the vault's prepare, pay, a vault line per paid surprise. */
        fun process(firstTime: Boolean = false) {
            val start = st
            val (h, ev) = RewardRound.prepare(st, snap(), emptySet(), true, now)
            var s = Vault.prepare(start, h.state, now, moveOk)
            if (ev.isNotEmpty() || h.level != s.lastLevel) {
                val p = RewardRound.pay(s, ev, now, firstTime) { _, _ -> null }
                var v = p.state.vault
                for ((e, _) in p.got) if (Surprises.isSurprise(e.id) && !firstTime) v = Vault.surprise(v, e.id, e.kind, e.label, "+${e.gold} gold", calm, now)
                s = p.state.copy(vault = v, lastLevel = h.level)
            }
            st = s
        }
        fun log(id: Long, at: Long = now): Long {
            val i = items.first { it.id == id }
            logs += LogEntry(nextLog, id, i.moment, i.type, at, 6, 1.0, "PLUS")
            return nextLog++
        }
        fun undo(logId: Long) { logs.removeAll { it.id == logId }; process() }
        fun later(ms: Long) { now += ms }
        fun on() { st = st.copy(stable = st.stable.copy(winsFrom = now)) }
        fun today() = Stable.dayKey(date())
    }

    private fun manga(id: Long = 1) = Item(id, "Test Manga $id", MediaType.MANGA, Moment.QUICK, Status.ACTIVE, chapter = 0, totalChapters = 5000, addedAt = t0 - 60 * day)
    private fun hero() = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 3 * day, seed = 4242L, gold = 0)
    private fun sim(vararg items: Item) = Sim(items.toList(), hero()).also { it.process(firstTime = true); it.process(); it.on(); it.later(min) }
    private fun line(id: String, state: String, at: Long = t0, big: Boolean = false, cls: String = "surprise", level: Int = Vault.PREVIEW) =
        VaultEntry(id, id.removePrefix("vault:"), cls, at, state, level, "T $id", "S $id", big = big)

    // ------------------------------------------------------------------ producing lines

    @Test fun aPaidWinGetsOneLine_shownNow_isRevealed() {
        val s = sim(manga())
        s.log(1); s.process()
        val id = Vault.idOf(DayWins.firstId(s.today()))
        val e = s.st.vault.entries.single { it.id == id }
        assertEquals(Vault.REVEALED, e.state)
        assertEquals(Ledger.FIRST_WIN, e.cls)
        assertEquals(DayWins.firstId(s.today()), e.reward)
        // Another round (and a restart: decode/encode) makes no second line.
        s.process(); s.st = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), s.st)); s.process()
        assertEquals(1, s.st.vault.entries.count { it.id == id })
    }

    @Test fun atNightOrInTheCar_theLineWaits_andIsShownOnceLater() {
        val s = sim(manga()); s.calm = true
        s.log(1); s.process()
        val e = s.st.vault.entries.single { it.cls == Ledger.FIRST_WIN }
        assertEquals(Vault.WAITING, e.state)
        val gold = s.st.gold; val claimed = s.st.claimed; val ledger = s.st.ledger
        val woke = Vault.wake(s.st.vault)
        assertEquals(Vault.READY, woke.entries.single { it.id == e.id }.state)
        val (v, shown) = Vault.takeQuiet(woke)
        assertEquals(listOf(e.id), shown.map { it.id })
        assertEquals(Vault.REVEALED, v.entries.single { it.id == e.id }.state)
        assertTrue("shown once", Vault.takeQuiet(v).second.isEmpty())
        // Showing pays and changes nothing else (C05).
        val after = s.st.copy(vault = v)
        assertEquals(gold, after.gold); assertEquals(claimed, after.claimed); assertEquals(ledger, after.ledger)
    }

    @Test fun undoRevokesTheLine_andARedoBringsTheSameLineBack() {
        val s = sim(manga())
        val logId = s.log(1); s.process()
        val id = Vault.idOf(DayWins.firstId(s.today()))
        s.undo(logId)
        assertFalse(DayWins.firstId(s.today()) in s.st.claimed)
        assertEquals(Vault.REVOKED, s.st.vault.entries.single { it.id == id }.state)
        assertEquals("Taken back", Vault.shown(s.st.vault.entries.single { it.id == id }).first)
        s.log(1); s.process()
        assertEquals(1, s.st.vault.entries.count { it.id == id })
        assertEquals(Vault.REVEALED, s.st.vault.entries.single { it.id == id }.state)
        assertTrue(DayWins.firstId(s.today()) in s.st.claimed)
    }

    @Test fun undoAfterReveal_isRevoked_andRevealingARevokedLineChangesNothing() {
        val v0 = RewardVault(1, listOf(line("vault:chest:5", Vault.READY)))
        val v1 = Vault.revoke(Vault.reveal(v0), setOf("chest:5"))
        assertEquals(Vault.REVOKED, v1.entries.single().state)
        assertTrue(Vault.reveal(v1) === v1)
        assertTrue(Vault.takeQuiet(v1).second.isEmpty())
    }

    @Test fun putIsOncePerId_andKeepsTheStateOfAShownLine() {
        val v = Vault.put(RewardVault(), line("vault:a", Vault.REVEALED))
        assertTrue(Vault.put(v, line("vault:a", Vault.WAITING)) === v)
    }

    @Test fun bigMoments_waitWhenCalm_andArePlayedOnceOldestFirst() {
        var v = Vault.big(RewardVault(), "vault:level:5", null, BigMoment("level", "Level 5!", "x", at = 1), calm = true, now = t0 + 2)
        v = Vault.big(v, "vault:kill:9:1", "kill:9:1", BigMoment("kill", "Boss defeated!", "y"), calm = false, now = t0 + 1)
        assertEquals(listOf(Vault.WAITING, Vault.READY), v.entries.map { it.state })
        val (v2, play) = Vault.takeBig(Vault.wake(v))
        assertEquals(listOf("vault:kill:9:1", "vault:level:5"), play.map { it.id })
        assertEquals("Level 5!", Vault.toMoment(play[1]).title)
        assertTrue(Vault.takeBig(v2).second.isEmpty())
        // A level reached again (after an Undo) is not celebrated twice.
        assertTrue(Vault.big(v2, "vault:level:5", null, BigMoment("level", "Level 5!", "x"), false, t0 + 9) === v2)
    }

    private fun ev(id: String, kind: String, gold: Int = 0, tier: Int = 1, label: String = "x") = RpgEvent(id, kind, gold, 0, null, label, tier = tier)
    private fun epic() = Stickers.all.first { it.rarity == Rarity.EPIC }

    @Test fun roundMoments_aRareStickerFromAKillOrALuckyFindGetsItsOwnLine() {
        val kill = ev("kill:9:1", "kill", gold = 300, label = "Defeated Test")
        val lucky = ev("lucky:5", "lucky", gold = 0)
        val ms = Vault.roundMoments(false, 7, "Monk", levelUp = true, startText = "", kills = listOf(kill), comp = null, rare = listOf(kill to epic(), lucky to epic()))
        val ids = ms.map { it.first.first }
        assertEquals(listOf("vault:level:7", "vault:kill:9:1", "vault:sticker:kill:9:1", "vault:sticker:lucky:5"), ids)
        assertEquals(listOf(null, "kill:9:1", "kill:9:1", "lucky:5"), ms.map { it.first.second })
        // Through the round's steps: the lucky find's small line and its sticker's big line both exist and both play.
        var v = Vault.surprise(RewardVault(1), "lucky:5", "lucky", "Lucky find!", "Epic sticker", calm = false, now = t0)
        ms.forEach { (p, m) -> v = Vault.big(v, p.first, p.second, m, calm = false, now = t0) }
        assertEquals(5, v.entries.size)
        assertEquals(4, Vault.takeBig(v).second.size)
        // Undo of the lucky find takes back both of its lines.
        assertEquals(listOf("vault:lucky:5", "vault:sticker:lucky:5"), Vault.revoke(v, setOf("lucky:5")).entries.filter { it.state == Vault.REVOKED }.map { it.id })
    }

    @Test fun roundMoments_firstTimeManyKillsAndTheFreezeFix() {
        assertEquals(listOf("vault:start"), Vault.roundMoments(true, 3, "Monk", false, "start", emptyList(), null, emptyList()).map { it.first.first })
        val kills = (1..4).map { ev("kill:$it:1", "kill", gold = 10) }
        val ms = Vault.roundMoments(false, 3, "Monk", false, "", kills, ev("comp:1", "comp", label = "2 freezes back"), emptyList())
        assertEquals(listOf("vault:kills:kill:1:1", "vault:comp:1"), ms.map { it.first.first })
        assertEquals("4 bosses defeated!", ms[0].second.title)
        assertEquals(listOf("kill", "freeze"), ms.map { it.second.kind })
    }

    @Test fun unseenSmallLinesAreCapped_bigOnesNever() {
        val v = RewardVault(1, (1..Vault.MAX_UNSEEN_SMALL + 3).map { line("vault:s$it", Vault.READY, t0 + it) } + line("vault:b", Vault.READY, t0, big = true))
        val f = Vault.fold(v, t0 + 10_000)
        assertEquals(Vault.MAX_UNSEEN_SMALL, f.entries.count { !it.big })
        assertEquals(3, f.folded)
        assertTrue(f.entries.any { it.id == "vault:b" } && f.entries.none { it.id == "vault:s1" })
    }

    @Test fun unseenBigLinesAreCapped_newestKept() {
        val v = RewardVault(1, (1..Vault.MAX_UNSEEN_BIG + 2).map { line("vault:b$it", Vault.READY, t0 + it, big = true) })
        val f = Vault.fold(v, t0 + 10_000)
        assertEquals(Vault.MAX_UNSEEN_BIG, f.entries.size)
        assertTrue(f.entries.none { it.id == "vault:b1" || it.id == "vault:b2" })
    }

    @Test fun theQuietBannerNeverRevealsSecretOrHintLines() {
        val v = RewardVault(1, listOf(line("vault:s", Vault.READY, level = Vault.SECRET), line("vault:h", Vault.READY, level = Vault.HINT), line("vault:p", Vault.READY)))
        val (after, shown) = Vault.takeQuiet(v)
        assertEquals(listOf("vault:p"), shown.map { it.id })
        assertEquals(2, after.entries.count { Vault.unseen(it) })
    }

    @Test fun aProfileRecoveryKeepsThePhonesUnseenBigLines() {
        val v = RewardVault(1, listOf(line("vault:k", Vault.READY, t0 - 5, big = true)))
        assertEquals(Vault.READY, Ledger.afterRestore(hero().copy(vault = v), t0, "recovery").vault.entries.single().state)
    }

    // ------------------------------------------------------------------ four levels (FQ10 B, D184 defaults)

    @Test fun fourLevels_andStoryItemsDefaultToSecret() {
        assertEquals(Vault.PREVIEW, Vault.levelFor("surprise"))
        assertEquals(Vault.PREVIEW, Vault.levelFor("level"))
        assertEquals(Vault.SECRET, Vault.levelFor("story-chapter"))
        val e = VaultEntry("vault:x", "x", "sticker", t0, Vault.READY, Vault.SECRET, "Epic sticker!", "Name · Set", rarity = "EPIC")
        assertEquals("Something is waiting", Vault.shown(e).first)
        assertFalse(Vault.shown(e).toList().any { "Name" in it })
        assertEquals("Sticker" to "Epic", Vault.shown(e.copy(level = Vault.HINT)))
        assertFalse(Vault.shown(e.copy(level = Vault.HINT)).toList().any { "Name" in it })
        assertEquals("Epic sticker!" to "Name · Set", Vault.shown(e.copy(level = Vault.PREVIEW)))
        assertEquals("Epic sticker!" to "Name · Set", Vault.shown(e.copy(level = Vault.FULL)))
        assertEquals("Epic sticker!" to "Name · Set", Vault.shown(e.copy(state = Vault.REVEALED)))
    }

    // ------------------------------------------------------------------ one-time move of the old stash and queue

    private fun legacyHero() = hero().copy(
        stash = listOf("Mystery chest · +12 gold", "Critical hit · +5 gold"),
        pending = listOf(BigMoment("level", "Level 4!", "a", at = t0 - 5), BigMoment("kill", "Boss defeated!", "b", at = t0 - 4, item = 77L, lines = listOf("+30 gold"))),
    )

    @Test fun theMove_needsItsSafetyCopy_movesEverythingAsReady_once() {
        val h = legacyHero()
        assertTrue(Vault.needsMove(h))
        // Without the checked safety copy nothing moves (fail closed); the old lines stay as they were.
        val no = Vault.prepare(h, h, t0, moveOk = false)
        assertEquals(h, no)
        val m = Vault.prepare(h, h, t0, moveOk = true)
        assertEquals(Vault.VERSION, m.vault.version)
        assertTrue(m.stash.isEmpty())
        assertEquals(listOf(77L), m.pending.map { it.item }) // the tagged recap reward stays for its recap (B17)
        assertEquals(listOf("vault:legacy:1", "vault:legacy:2", "vault:legacy:3"), m.vault.entries.map { it.id })
        assertTrue(m.vault.entries.all { it.state == Vault.READY && it.reward == null })
        assertEquals("Mystery chest" to "+12 gold", m.vault.entries[0].title to m.vault.entries[0].text)
        assertTrue(m.vault.entries[2].big)
        assertEquals("Level 4!", m.vault.entries[2].title)
        // Nothing paid or taken.
        assertEquals(h.copy(stash = m.stash, pending = m.pending, vault = m.vault), m)
        // Once: a second round changes nothing.
        assertEquals(m, Vault.prepare(m, m, t0 + day, moveOk = true))
    }

    @Test fun nothingToMove_marksTheVaultMovedWithoutACopy() {
        val h = hero()
        assertFalse(Vault.needsMove(h))
        assertEquals(Vault.VERSION, Vault.prepare(h, h, t0, moveOk = false).vault.version)
        // No hero yet: nothing happens.
        assertEquals(RpgState(), Vault.prepare(RpgState(), RpgState(), t0, moveOk = true))
    }

    @Test fun theMoveRunsInTheRealRound_withNewLinesAlongside() {
        val s = Sim(listOf(manga()), legacyHero()); s.moveOk = false; s.process(firstTime = true); s.on(); s.later(min)
        s.log(1); s.process()
        assertEquals(0, s.st.vault.version)
        assertEquals(2, s.st.stash.size)
        assertEquals(1, s.st.vault.entries.count { it.cls == Ledger.FIRST_WIN })
        s.moveOk = true; s.process()
        assertEquals(Vault.VERSION, s.st.vault.version)
        assertTrue(s.st.stash.isEmpty())
        assertEquals(4, s.st.vault.entries.size)
    }

    // ------------------------------------------------------------------ bounded storage

    @Test fun oldShownLinesFold_unseenNeverDo() {
        val old = t0 - (Vault.KEEP_DAYS + 1) * day
        val v = RewardVault(1, listOf(line("vault:a", Vault.REVEALED, old), line("vault:b", Vault.REVOKED, old), line("vault:c", Vault.WAITING, old), line("vault:d", Vault.REVEALED, t0)))
        val f = Vault.fold(v, t0)
        assertEquals(listOf("vault:c", "vault:d"), f.entries.map { it.id })
        assertEquals(2, f.folded)
        assertTrue(Vault.fold(f, t0) === f)
        val many = RewardVault(1, (1..Vault.MAX_KEPT + 5).map { line("vault:n$it", Vault.REVEALED, t0 + it) })
        val g = Vault.fold(many, t0)
        assertEquals(Vault.MAX_KEPT, g.entries.size)
        assertEquals(5, g.folded)
        assertEquals("vault:n6", g.entries.minByOrNull { it.at }!!.id)
    }

    // ------------------------------------------------------------------ privacy, cloud and restore

    @Test fun theOnlineRowNeverCarriesTheVault_andAnUpdateFromItKeepsThePhonesVault() {
        val v = RewardVault(1, listOf(line("vault:chest:1", Vault.WAITING)))
        val h = hero().copy(vault = v)
        val cloud = Ledger.forCloud(h)
        assertEquals(RewardVault(), cloud.vault)
        val text = json.encodeToString(RpgState.serializer(), cloud)
        assertFalse("no vault key online", "\"vault\"" in text)
        // P7-04a (D532): the contract's replace (PHONE policy) keeps the vault.
        assertEquals(v, TestReplace.pure(h, cloud).vault)
        assertEquals(v, TestReplace.book(h, cloud).state.vault)
    }

    @Test fun anOlderHeroWithoutAVault_readsAsEmpty_andAnEmptyVaultIsNotWritten() {
        val text = json.encodeToString(RpgState.serializer(), hero())
        assertFalse("\"vault\"" in text)
        assertEquals(RewardVault(), json.decodeFromString(RpgState.serializer(), text).vault)
        // An unknown future field in a vault line is ignored by this app's reader (tolerant read).
        val withVault = json.encodeToString(RpgState.serializer(), hero().copy(vault = RewardVault(1, listOf(line("vault:a", Vault.READY)))))
        val future = withVault.replaceFirst("\"cls\"", "\"future\":1,\"cls\"")
        assertEquals("vault:a", json.decodeFromString(RpgState.serializer(), future).vault.entries.single().id)
    }

    @Test fun afterARestore_bigMomentsFromTheFileAreNotPlayedAgain_waitingSurprisesStay() {
        val v = RewardVault(1, listOf(line("vault:k", Vault.READY, t0 - 5, big = true), line("vault:s", Vault.WAITING, t0 - 5), line("vault:new", Vault.READY, t0 + 5, big = true)))
        val r = Ledger.afterRestore(hero().copy(vault = v), t0, "restore").vault
        assertEquals(listOf(Vault.REVEALED, Vault.WAITING, Vault.READY), r.entries.map { it.state })
    }

    @Test fun backupFormat19_holdsTheVaultExactly_andAFormat18AppRefusesIt() {
        val v = RewardVault(1, listOf(line("vault:chest:3", Vault.WAITING), line("vault:legacy:1", Vault.READY, big = true, cls = "level"),
            line("vault:first:2026-12-01", Vault.REVOKED, cls = "first-win", level = Vault.SECRET)), folded = 4)
        val h = hero().copy(vault = v)
        val text = BackupFormat.encode(BackupFormat.make(emptyList(), emptyList(), h, com.hobbies.tracker.backup.PortableSettings(), true, "test", t0))
        val ok = BackupCheck.inspect(text, true) as Inspection.Ok
        assertEquals(33, ok.data.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2)
        assertEquals(h, BackupFormat.decodeHero(ok.data.rpg!!))
        assertTrue((ok.data.rpg as JsonObject).containsKey("vault"))
        assertFalse(BackupCheck.inspect(text, true, current = 18) is Inspection.Ok)
    }

    // ------------------------------------------------------------------ ChatGPT closeout (F02-F05)

    @Test fun f02_readingWhatToShowUsesNothingUp_andOnlyTheShownLinesAreMarked() {
        val v = RewardVault(1, listOf(line("vault:a", Vault.WAITING), line("vault:secret", Vault.READY, cls = "story", level = Vault.SECRET),
            line("vault:k", Vault.READY, t0 - 5, big = true), line("vault:l", Vault.WAITING, t0 - 9, big = true)))
        assertEquals(listOf("vault:a"), Vault.peekQuiet(v).map { it.id })
        assertEquals("oldest first", listOf("vault:l", "vault:k"), Vault.peekBig(v).map { it.id })
        assertEquals("peeking twice still sees them (nothing used up)", Vault.peekBig(v), Vault.peekBig(v))
        // The screen played vault:l, then quiet hours began: only vault:l is marked; vault:k still waits for later.
        val after = Vault.reveal(v, setOf("vault:l"))
        assertEquals(listOf("vault:k"), Vault.peekBig(after).map { it.id })
        assertEquals(listOf("vault:a"), Vault.peekQuiet(after).map { it.id })
        assertEquals(Vault.REVEALED, after.entries.single { it.id == "vault:l" }.state)
    }

    @Test fun f03_everyAdditionKeepsTheCaps_roundsShopAndTheMove() {
        // Small (round surprises at night): the 101st keeps the newest 100 unseen; the oldest folds into the count.
        var v = RewardVault(1)
        for (i in 1..Vault.MAX_UNSEEN_SMALL + 1) v = Vault.surprise(v, "chest:$i", "chest", "Mystery chest!", "+$i gold", calm = true, now = t0 + i)
        assertEquals(Vault.MAX_UNSEEN_SMALL, v.entries.count { !it.big && Vault.unseen(it) })
        assertEquals(1, v.folded)
        assertFalse("the oldest folded", v.entries.any { it.reward == "chest:1" })
        assertTrue("the newest kept", v.entries.any { it.reward == "chest:${Vault.MAX_UNSEEN_SMALL + 1}" })
        // Big (round moments and shop packs): the 31st keeps the newest 30.
        var b = RewardVault(1)
        for (i in 1..Vault.MAX_UNSEEN_BIG) b = Vault.big(b, "vault:level:$i", "level:$i", BigMoment("level", "Level $i!", "x"), calm = false, now = t0 + i)
        assertEquals(Vault.MAX_UNSEEN_BIG, b.entries.size)
        b = Vault.put(b, VaultEntry("vault:shop:pack:1:9:0", null, "sticker", t0 + 99, Vault.READY, Vault.PREVIEW, "Epic sticker!", "x", "EPIC", "s1", big = true))
        assertEquals(Vault.MAX_UNSEEN_BIG, b.entries.count { it.big && Vault.unseen(it) })
        assertTrue(b.entries.any { it.id == "vault:shop:pack:1:9:0" } && b.entries.none { it.id == "vault:level:1" })
        // All lines: a 501st line folds the oldest shown one, never an unseen one.
        val full = RewardVault(1, (1..Vault.MAX_KEPT).map { line("vault:n$it", Vault.REVEALED, t0 + it) })
        val k = Vault.put(full, line("vault:new", Vault.READY, t0 + 9_999))
        assertEquals(Vault.MAX_KEPT, k.entries.size)
        assertTrue(k.entries.any { it.id == "vault:new" } && k.entries.none { it.id == "vault:n1" })
        assertEquals(1, k.folded)
        // The one-time move too: a huge old stash ends inside the cap.
        val moved = Vault.migrate(hero().copy(stash = (1..Vault.MAX_UNSEEN_SMALL + 4).map { "Mystery chest · +$it gold" }), t0).vault
        assertEquals(Vault.MAX_UNSEEN_SMALL, moved.entries.size)
        assertEquals(4, moved.folded)
    }

    @Test fun f04_movedLinesAreHistory_neverLinked_neverRevoked() {
        val m = Vault.migrate(hero().copy(stash = listOf("Mystery chest · +12 gold"), pending = listOf(BigMoment("level", "Level 2!", "x", at = t0))), t0)
        assertTrue(m.vault.entries.all { Vault.isLegacy(it) && it.reward == null })
        val r = Vault.revoke(m.vault, setOf("chest:1", "level:2", "vault:legacy:1", "legacy:1"))
        assertEquals("an undo never touches them (no id is guessed)", m.vault, r)
        assertFalse(Vault.isLegacy(line("vault:chest:1", Vault.READY)))
    }

    @Test fun f05_aRealFormat18BackupWithOldQueues_restoresExactly_thenMovesOnceAfterTheCopy() = kotlinx.coroutines.runBlocking {
        val f = listOf(java.io.File("../test-fixtures/p5-03b/v18-legacy-queues.json"), java.io.File("test-fixtures/p5-03b/v18-legacy-queues.json")).first { it.exists() }
        // Pinned: the committed file is never resealed or rewritten.
        assertEquals("966c51a39ecc10546fe5f95ea224d969b2d61941b33b19974795a698be619377",
            java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) })
        val ok = BackupCheck.inspect(f.readText(), true) as Inspection.Ok
        assertEquals("written by the format-18 code (integration before P5-03b)", 18, ok.data.version)
        assertTrue("a format-18 app reads it too", BackupCheck.inspect(f.readText(), true, current = 18) is Inspection.Ok)
        val fileHero = BackupFormat.decodeHero(ok.data.rpg!!)
        assertEquals(3, fileHero.stash.size)
        assertEquals(RewardVault(), fileHero.vault)
        // Restore through the real engine: the hero arrives exactly as in the file (structural equality, not a hash).
        val target = com.hobbies.tracker.backup.BackupRestoreTest.FakeStores(hero = hero())
        val dir = java.nio.file.Files.createTempDirectory("p503b").toFile()
        val r = com.hobbies.tracker.backup.RestoreEngine(target, dir, true, "test", clock = { t0 }).restore(ok.data)
        assertTrue("$r", r is com.hobbies.tracker.backup.RestoreResult.Restored)
        assertEquals(fileHero, target.hero)
        assertEquals(ok.data.items, target.items)
        // The next round without a checked safety copy moves nothing.
        val h = target.hero
        assertTrue(Vault.needsMove(h))
        assertEquals(h, Vault.prepare(h, h, t0 + day, moveOk = false))
        // With the copy: every old line moves once (3 stash + 2 untagged big), the tagged recap reward stays; nothing paid.
        val moved = Vault.prepare(h, h, t0 + day, moveOk = true)
        assertEquals(5, moved.vault.entries.size)
        assertEquals(listOf("vault:legacy:1", "vault:legacy:2", "vault:legacy:3", "vault:legacy:4", "vault:legacy:5"), moved.vault.entries.map { it.id })
        assertEquals(listOf("Mystery chest", "Critical hit", "First win", "Level 2!", "Epic sticker!"), moved.vault.entries.map { it.title })
        assertEquals(listOf(false, false, false, true, true), moved.vault.entries.map { it.big })
        assertTrue(moved.vault.entries.all { Vault.isLegacy(it) && it.state == Vault.READY })
        assertEquals(listOf(1L), moved.pending.map { it.item })
        assertTrue(moved.stash.isEmpty())
        assertEquals(h.gold to h.claimed, moved.gold to moved.claimed)
        assertEquals("once", moved, Vault.prepare(moved, moved, t0 + 2 * day, moveOk = true))
        // What the phone really does after this restore (review B-M1): the restore step (D142) first drops the file's old
        // untagged celebrations (earned before the restore; paid, never replayed), then the move takes the 3 stash lines.
        val device = Ledger.afterRestore(h, t0, "restore")
        val dm = Vault.prepare(device, device, t0 + day, moveOk = true)
        assertEquals(listOf("Mystery chest", "Critical hit", "First win"), dm.vault.entries.map { it.title })
        assertEquals(listOf(1L), dm.pending.map { it.item })
        assertEquals(h.gold to h.claimed, dm.gold to dm.claimed)
        // Format 19 keeps the moved vault exactly.
        val again = BackupCheck.inspect(BackupFormat.encode(BackupFormat.make(target.items, target.logs, moved, target.settings, true, "test", t0)), true) as Inspection.Ok
        assertEquals(33, again.data.version) // P7-08: 33 (import marks) // P6-11b: 32 (ascension marks); Media cards C2: 31 (card backs); Media cards A: 30 (cards.media); P6-09: 29 (collections); P6-04a: 28 (story version 3, memories); P6-01a turn 2: 27 (story version 2)
        assertEquals(moved.vault, BackupFormat.decodeHero(again.data.rpg!!).vault)
    }
}
