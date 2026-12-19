package com.hobbies.tracker.backup

import com.hobbies.tracker.backup.BackupRestoreTest.FakeStores
import com.hobbies.tracker.data.BackupData
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.Cards
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.Encounters
import com.hobbies.tracker.rpg.HeroClass
import com.hobbies.tracker.rpg.HeroIdentity
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityPicture
import com.hobbies.tracker.rpg.IdentityVersion
import com.hobbies.tracker.rpg.RewardRound
import com.hobbies.tracker.rpg.RewardVault
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.Stable
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.rpg.VaultEntry
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.story.StoryBackup
import com.hobbies.tracker.story.StoryState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId

/**
 * Phase 5 ChatGPT audit F03 (D587): ONE compatibility matrix per backup section for the formats since the story (16) up
 * to [BackupFormat.CURRENT], checked by this test instead of per-batch fixtures. Each [Row] says from which format a
 * section can be in a file and what an older file restores to; the test proves, for every format:
 * 1. which sections a file of that format carries (a hero that really played, with exactly the sections its format had);
 * 2. that it passes the check and restores EXACTLY (the real [RestoreEngine]), with every newer section empty / off;
 * 3. that a newer section in an older file is refused (strict rows) or, for the rows no check guards, what happens;
 * 4. that an app of the format before refuses it whole (it would otherwise drop the new section without a word);
 * 5. that every format up to [BackupFormat.CURRENT] has its row (a new format fails here until its row is added).
 * Synthetic data only. Story, picture and card pack section CONTENTS have their own tests (StorySaveV2Test,
 * StoryMemoryTest, PictureBackupTest, P514bTest); here only which format carries them and what is read when absent.
 */
class BackupSectionMatrixTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L
    private lateinit var dir: File
    private var tick = 0L

    @Before fun setUp() { dir = Files.createTempDirectory("f03matrix").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    // ------------------------------------------------------------------ the matrix

    /**
     * A section: [since] = the first format that may carry it; [strict] = an older file carrying it is refused by
     * [BackupCheck] (true), or not checked because no older app could write it (false); [present] = the section is not
     * empty / off in this hero; [older] = what a file before [since] restores to (documentation: this test checks only that
     * the section comes back empty / off; the follow-up behaviour named there is checked by that section's own tests).
     */
    class Row(val since: Int, val name: String, val strict: Boolean, val older: String, val present: ((RpgState) -> Boolean)? = null)

    private val rows = listOf(
        Row(17, "saved quests, raids, personal goals (stable.assign/raids/goals, questsFrom/raidsFrom)", false, "not switched yet: the next round switches from the next day") { h ->
            h.stable.assign.isNotEmpty() || h.stable.raids.isNotEmpty() || h.stable.goals.isNotEmpty() || h.stable.questsFrom.isNotEmpty() || h.stable.raidsFrom.isNotEmpty()
        },
        Row(18, "first wins and combos (stable.winsFrom)", false, "off") { it.stable.winsFrom > 0 },
        Row(19, "reward vault (vault)", false, "empty vault; the night stash moves in once after a safety copy") { it.vault != RewardVault() },
        Row(20, "hero identity (identity)", false, "no identity") { !it.identity.empty },
        Row(21, "wardrobe (wardrobe)", false, "wardrobe starts again at the next round") { Wardrobe.active(it) },
        Row(22, "encounters (stable.encountersFrom/encounters)", false, "encounters off") { it.stable.encountersFrom > 0 || it.stable.encounters.isNotEmpty() },
        Row(23, "companions (stable.companions/companionsFrom)", false, "no companions yet; the rollout runs again") { it.stable.companions.isNotEmpty() || it.stable.companionsFrom > 0 },
        Row(24, "card book (cards)", true, "cards not rolled out yet; rollout again after a safety copy") { !it.cards.empty },
        Row(25, "wardrobe look key (wardrobe.key)", true, "no key; the phone's kept key or a new one") { it.wardrobe.key.isNotEmpty() },
        Row(26, "card packs (extras.packs)", true, "says nothing about packs: the phone's packs stay"),
        Row(29, "collections (stable.collectionsFrom/colDone/collectionsOff)", true, "collection clock off until this phone stamps it again") { com.hobbies.tracker.rpg.CollectionBook.present(it.stable) },
        Row(30, "media cards (cards.media)", true, "no media block; lists come again from part C") { !it.cards.media.empty },
        Row(31, "media card backs (cards.media cards why/src/role/scene)", true, "cards without backs") { h -> h.cards.media.sets.values.any { s -> s.cards.any { com.hobbies.tracker.rpg.MediaCards.hasBack(it) } } },
        Row(32, "ascension marks (stable.ascend)", true, "no marks; the ranks stay reached and can be taken again") { com.hobbies.tracker.rpg.Ascension.present(it.stable) },
        Row(33, "title import marks (items importId/importBase)", true, "no imported titles"),
    )

    /** What each format brought (the matrix's index; a new format needs its line here and, if it adds a section, a [rows] row). */
    private val formats = mapOf(
        16 to "story section (extras.story, story version 1)",
        17 to "saved quests, raids, goals",
        18 to "first wins and combos",
        19 to "reward vault",
        20 to "hero identity",
        21 to "wardrobe",
        22 to "encounters",
        23 to "companions",
        24 to "card book",
        25 to "wardrobe look key (paid picture import)",
        26 to "card packs",
        27 to "story version 2 (same section)",
        28 to "story version 3, memories (same section)",
        29 to "collections",
        30 to "media cards",
        31 to "media card backs",
        32 to "ascension marks",
        33 to "title import marks (P7-08)",
    )

    private fun heroRows() = rows.filter { it.present != null }

    // ------------------------------------------------------------------ heroes, one per format (as P704aGoldenTest.heroOf)

    private fun manga(id: Long, ch: Int, out: Int) = Item(id = id, title = "Made-up Manga $id", type = MediaType.MANGA, moment = Moment.QUICK,
        status = Status.ACTIVE, chapter = ch, length = LengthEstimate(minutes = out * 6, source = "anilist", confidence = "HIGH", at = t0, ongoing = true, chapters = out), addedAt = t0 - 30 * day)

    private fun snapOf(items: Collection<Item>, now: Long) = Snapshot(items.toList(), emptyList(), true, 0, emptySet(), asOf = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate())

    private fun played(switchOk: Boolean): Pair<RpgState, Long> {
        var now = t0
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 500)
        val items = mutableMapOf(1L to manga(1, 10, 60), 2L to manga(2, 3, 40))
        for (k in 1..6) {
            items[1L] = items.getValue(1L).copy(chapter = 10 + 8 * k, lastActivityAt = now); items[2L] = items.getValue(2L).copy(chapter = 3 + 5 * k, lastActivityAt = now)
            val (h, ev) = RewardRound.prepare(st, snapOf(items.values, now), emptySet(), true, now, switchOk = switchOk)
            st = RewardRound.pay(h.state, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
            now += day
        }
        return st to now
    }

    private val hid = "hid_" + "%032x".format(77)

    /** The hero as format [f] could hold it: each format adds its section on top of the one before. */
    private fun heroOf(f: Int): RpgState {
        var (st, now) = played(switchOk = f >= 17)
        st = Stable.withLook(st, HeroClass.MONK, now)
        // Today's rounds stamp the first-win clock with the quest switch-over; a format-17 app never wrote it.
        st = st.copy(stable = st.stable.copy(winsFrom = if (f >= 18) maxOf(st.stable.winsFrom, now - day) else 0))
        if (f >= 19) st = st.copy(vault = RewardVault(1, listOf(VaultEntry("vault:chest:1", "chest:1", "surprise", now - day, Vault.READY, Vault.PREVIEW, "T", "S"))))
        if (f >= 20) {
            val sheet = Identity.SHEET.mapIndexed { i, s -> IdentityPicture(s, 1, "hero.$hid.v1.$s.r1", 1, "%064x".format(i + 1)) }
            val v = IdentityVersion(1, t0 - 10_000, Identity.APPROVED, "A synthetic traveller.", round = 1, sheetRound = 1, sheet = sheet, approvedAt = t0 - 5_000)
            st = st.copy(identity = HeroIdentity(hid, listOf(v), shown = 1, usedV = 1))
        }
        if (f >= 21) st = Wardrobe.noteVersion(Wardrobe.activate(st, 7, now), 1)
        if (f >= 22) st = Encounters.activate(st, now)
        if (f >= 23) st = st.copy(stable = st.stable.copy(companions = mapOf("1" to Companions.born(manga(1, 50, 60), st.seed, 0, now)), companionsFrom = now))
        if (f >= 24) st = Cards.activate(st, now)
        if (f >= 25) st = st.copy(wardrobe = st.wardrobe.copy(key = Wardrobe.newKey()))
        if (f >= 29) st = st.copy(stable = st.stable.copy(collectionsFrom = now))
        if (f >= 30) st = com.hobbies.tracker.rpg.MediaCards.install(st, 1, (1..5).map { com.hobbies.tracker.rpg.MediaCard(it, "Made-up card $it", "COMMON", 0, "EARNED", why = if (f >= 31) "A made-up reason $it." else "") }, now)!!
        if (f >= 32) st = st.copy(stable = st.stable.copy(peakLevel = maxOf(st.stable.peakLevel, 30), ascend = listOf(com.hobbies.tracker.rpg.AscMark(now, 1))))
        return st
    }

    private val heroes = HashMap<Int, RpgState>()
    private fun hero(f: Int) = heroes.getOrPut(f) { heroOf(f) }

    /** A sealed format-[v] file holding [h] (and [extras]), as a format-[v] app wrote it. */
    private fun fileOf(v: Int, h: RpgState, extras: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap()): BackupData {
        val d = BackupFormat.make(listOf(manga(1, 58, 60), manga(2, 33, 40)), emptyList(), h, PortableSettings(dailyGoal = 3), true, "matrix", t0, extras)
        return BackupFormat.seal(d.copy(version = v, checksum = null))
    }

    private fun inspect(d: BackupData, current: Int = BackupFormat.CURRENT) = BackupCheck.inspect(BackupFormat.encode(d), true, current)

    /** A phone with a different hero, so an exact restore is visible. */
    private fun phone() = FakeStores(listOf(manga(7, 1, 10)), emptyList(), PortableSettings(dailyGoal = 9), RpgState(heroClass = "MONK", name = "Phone", seed = 1L, gold = 1))

    // ------------------------------------------------------------------ 5. completeness

    @Test fun f03_everyFormatUpToCurrentHasItsMatrixLine() {
        for (v in 16..BackupFormat.CURRENT) assertTrue("format $v needs its line in the matrix (and a row if it adds a section)", v in formats)
        assertTrue("a newer format than the matrix knows: add its line and row (format ${BackupFormat.CURRENT})", BackupFormat.CURRENT <= formats.keys.max())
        // The constants the app itself uses agree with the matrix.
        assertEquals(16, BackupFormat.STORY_SINCE)
        assertEquals(26, BackupFormat.PACKS_SINCE)
        assertEquals(14, BackupFormat.LIBRARY_SINCE)
        assertEquals(27, StoryBackup.V2_SINCE)
        assertEquals(28, StoryBackup.V3_SINCE)
        for (r in rows) assertTrue("${r.name}: its format is in the matrix", r.since in formats)
    }

    // ------------------------------------------------------------------ 1 + 2. what each format carries, exact restore

    @Test fun f03_eachFormatCarriesExactlyItsSections_andRestoresExactly_withNewerSectionsEmpty() = runBlocking {
        val report = StringBuilder()
        for (v in 16..BackupFormat.CURRENT) {
            val h = hero(v)
            for (r in heroRows()) assertEquals("format $v carries '${r.name}' only from ${r.since}", r.since <= v, r.present!!(h))
            val d = fileOf(v, h)
            val i = inspect(d)
            assertTrue("format $v: $i", i is Inspection.Ok)
            val target = phone()
            val res = RestoreEngine(target, dir, true, "test", clock = { t0 + tick++ }).restore((i as Inspection.Ok).data)
            assertTrue("format $v: $res", res is RestoreResult.Restored)
            assertEquals("format $v restores the hero exactly", BackupFormat.decodeHero(d.rpg!!), target.hero)
            assertEquals("format $v restores exactly", BackupFormat.fingerprint(d.items, d.logs, BackupFormat.decodeHero(d.rpg!!), d.settings!!.over(phone().settings)), target.fp())
            for (r in heroRows()) assertEquals("format $v restores '${r.name}' ${if (r.since <= v) "as saved" else "as: ${r.older}"}", r.since <= v, r.present!!(target.hero))
            // The extras sections: pictures (14+) and story (16+) are read (empty when absent); packs only from 26.
            assertEquals("format $v pictures", emptyList<Any>(), BackupFormat.libraryOf(d))
            assertEquals("format $v story", StoryState(), BackupFormat.storyOf(d))
            if (v < BackupFormat.PACKS_SINCE) assertNull("format $v says nothing about packs (the phone's stay)", BackupFormat.packsOf(d))
            else assertTrue("format $v: no packs section = no packs", BackupFormat.packsOf(d)!!.empty)
            assertEquals("format $v story version", if (v >= 28) 3 else if (v >= 27) 2 else 1, StoryBackup.sectionVersion(v))
            report.append("v$v: ").append(heroRows().filter { it.since <= v }.joinToString { it.since.toString() }).append('\n')
        }
        println("F03 matrix (format: hero sections carried)\n$report")
    }

    // ------------------------------------------------------------------ 3. a newer section in an older file

    @Test fun f03_aNewerStrictSectionInAnOlderFileIsRefusedWhole() {
        for (v in 16..BackupFormat.CURRENT) {
            for (r in rows.filter { it.strict && it.since > v && it.since <= BackupFormat.CURRENT }) {
                val d = when (r.since) {
                    // Only the one newer section is planted on the format's own hero (so the refusal is for that section).
                    24 -> fileOf(v, Cards.activate(hero(v), t0))
                    25 -> fileOf(v, hero(v).let { it.copy(wardrobe = it.wardrobe.copy(key = Wardrobe.newKey())) })
                    26 -> fileOf(v, hero(v), mapOf(BackupFormat.EXTRA_PACKS to JsonObject(emptyMap())))
                    29 -> fileOf(v, hero(v)).let { f ->
                        // Planted by key (the collection fields are written only by format 29+ code).
                        val rpg = f.rpg!!.jsonObject
                        val stable = rpg.getValue("stable").jsonObject
                        BackupFormat.seal(f.copy(rpg = JsonObject(rpg + ("stable" to JsonObject(stable + ("collectionsFrom" to JsonPrimitive(t0))))), checksum = null))
                    }
                    30 -> fileOf(v, hero(v)).let { f ->
                        // Planted by key (an empty media block is never written; only format 30+ code writes one).
                        val rpg = f.rpg!!.jsonObject
                        val cards = rpg["cards"]?.jsonObject ?: JsonObject(emptyMap())
                        BackupFormat.seal(f.copy(rpg = JsonObject(rpg + ("cards" to JsonObject(cards + ("media" to JsonObject(emptyMap()))))), checksum = null))
                    }
                    31 -> fileOf(v, hero(v)).let { f ->
                        // Planted by key on a card of the media block (only format 31+ code writes a card back).
                        val rpg = f.rpg!!.jsonObject
                        val cards = rpg["cards"]?.jsonObject ?: JsonObject(emptyMap())
                        val media = cards["media"]?.jsonObject ?: JsonObject(emptyMap())
                        val sets = media["sets"]?.jsonObject ?: JsonObject(emptyMap())
                        val set = sets["1"]?.jsonObject ?: JsonObject(mapOf("item" to JsonPrimitive(1), "at" to JsonPrimitive(t0)))
                        val list = (set["cards"] as? kotlinx.serialization.json.JsonArray)?.toList()
                            ?: listOf(JsonObject(mapOf("ord" to JsonPrimitive(1), "name" to JsonPrimitive("Made-up card 1"), "rarity" to JsonPrimitive("COMMON"), "step" to JsonPrimitive(0), "route" to JsonPrimitive("EARNED"))))
                        // By key: an EMPTY back (decodes as no back) is refused too in a format-30 file.
                        val first = JsonObject(list.first().jsonObject + ("why" to JsonPrimitive(if (v == 30) "" else "A made-up reason.")))
                        val set2 = JsonObject(set + ("cards" to kotlinx.serialization.json.JsonArray(listOf(first) + list.drop(1))))
                        BackupFormat.seal(f.copy(rpg = JsonObject(rpg + ("cards" to JsonObject(cards + ("media" to JsonObject(media + ("sets" to JsonObject(sets + ("1" to set2)))))))), checksum = null))
                    }
                    32 -> fileOf(v, hero(v)).let { f ->
                        // Planted by key (an empty list is never written; only format 32+ code writes marks).
                        val rpg = f.rpg!!.jsonObject
                        val stable = rpg.getValue("stable").jsonObject
                        BackupFormat.seal(f.copy(rpg = JsonObject(rpg + ("stable" to JsonObject(stable + ("ascend" to kotlinx.serialization.json.JsonArray(emptyList()))))), checksum = null))
                    }
                    33 -> fileOf(v, hero(v)).let { f ->
                        // A title carrying a whole, valid import mark (only format 33+ code writes one).
                        val b = com.hobbies.tracker.importx.Imports.Base(t0, com.hobbies.tracker.importx.ImportSource.MAL, "1", ch = 5, fp = "0123456789abcdef")
                        val marked = f.items.mapIndexed { n, it -> if (n == 0) it.copy(importId = "imp_" + "%032x".format(9), importBase = com.hobbies.tracker.importx.Imports.encode(b)) else it }
                        BackupFormat.seal(f.copy(items = marked, checksum = null))
                    }
                    else -> error("no plant for row ${r.since}")
                }
                assertTrue("precondition: format $v without it is fine", inspect(fileOf(v, hero(v))) is Inspection.Ok)
                val i = inspect(d)
                assertTrue("format $v carrying '${r.name}' (from ${r.since}) is refused: $i", i is Inspection.Problem)
                // Refused for that section, not for something else (review: assert the reason).
                // Row 31 in a format-30 file is refused by its own rule; older files already by row 30's (they hold a media block).
                val why = if (r.since == 31 && v == 30) "media card backs" else
                    mapOf(24 to "The cards in this backup", 25 to "look key", 26 to "The card packs in this backup", 29 to "The collections in this backup", 30 to "The cards in this backup", 31 to "The cards in this backup", 32 to "The ascension ranks in this backup", 33 to "import marks").getValue(r.since)
                assertTrue("format $v, '${r.name}': ${(i as Inspection.Problem).reason}", i.reason.contains(why))
            }
        }
    }

    @Test fun f03_theUnguardedRowsAreDocumented_anOlderFileCarryingThemIsReadAsSaved() = runBlocking {
        // No Hobbies before [since] could write these (each format bump made older apps refuse newer files), so the check
        // does not look for them; such a hand-made file is read as it is. If a row becomes strict, move it (strict = true).
        for (r in heroRows().filter { !it.strict }) {
            val v = r.since - 1
            val d = fileOf(v, hero(r.since))
            val i = inspect(d)
            assertTrue("format $v with '${r.name}': $i", i is Inspection.Ok)
            val target = phone()
            RestoreEngine(target, dir, true, "test", clock = { t0 + tick++ }).restore((i as Inspection.Ok).data)
            assertTrue("format $v: '${r.name}' read as saved", r.present!!(target.hero))
        }
    }

    // ------------------------------------------------------------------ 4. an older app refuses a newer file

    @Test fun f03_theAppOfTheFormatBeforeRefusesEachFormatWhole() {
        for (v in 16..BackupFormat.CURRENT) {
            val d = fileOf(v, hero(v))
            val i = inspect(d, current = v - 1)
            assertTrue("an app reading up to ${v - 1} refuses format $v (it would drop: ${formats[v]})", i is Inspection.Problem && i.reason.contains("newer version"))
            assertTrue("the app of format $v itself reads it", inspect(d, current = v) is Inspection.Ok)
        }
    }
}
