package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LengthEstimate
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * P7-04a AC2 (R1/R3, D530): the section contract is byte-equal to the rules before it.
 *
 * [legacyCompose] and [legacyCloud] are FROZEN copies of `HeroBook.replaceFromCloud`'s hand-written chain and of
 * `RpgStore.cloudJson`'s field part as they were on `integration` fa4299e (before P7-04a). The new
 * [HeroSections.compose] / [HeroSections.forCloud] must give the same bytes on one generated hero per backup format
 * 14–26 (each adds the section its format brought, on a hero that really played rounds), the committed fixtures, and
 * every (phone, online) pair of them plus their typical online variants (older own upload, sections emptied, another
 * hero id, damaged companions, a writer handover).
 */
class P704aGoldenTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_796_040_000_000L
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private fun enc(st: RpgState) = json.encodeToString(RpgState.serializer(), st)
    private fun el(st: RpgState) = json.encodeToJsonElement(RpgState.serializer(), st)

    // ------------------------------------------------------------------ frozen copies of the old rules (do not edit)

    private fun legacyCompose(cur: RpgState, s: RpgState, kept: HeroIdentity): RpgState =
        Cards.alignEnts(s.copy(vault = cur.vault, identity = kept, cards = Cards.forReplace(cur.cards, s.cards), stable = Companions.forReplace(cur.stable, s.stable, sameHero = s.identity.empty || kept.id == s.identity.id), wardrobe = Wardrobe.forReplace(cur.wardrobe, s.wardrobe, sameHero = s.identity.empty || kept.id == s.identity.id)))

    private fun legacyCloud(st: RpgState): RpgState = Ledger.forCloud(st).copy(pending = emptyList())

    // ------------------------------------------------------------------ heroes, one per format

    private fun manga(id: Long, ch: Int, out: Int) = Item(id = id, title = "Made-up Manga $id", type = MediaType.MANGA, moment = Moment.QUICK,
        status = Status.ACTIVE, chapter = ch, length = LengthEstimate(minutes = out * 6, source = "anilist", confidence = "HIGH", at = t0, ongoing = true, chapters = out), addedAt = t0 - 30 * day)

    /** A hero that played: rounds over a few days (claims, gold, ledger, stable records, boss runs). */
    private fun played(switchOk: Boolean): Pair<RpgState, Long> = playedWith(switchOk).let { it.first to it.second }

    private fun snapOf(items: Collection<Item>, now: Long) = Snapshot(items.toList(), emptyList(), true, 0, emptySet(), asOf = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate())

    private fun playedWith(switchOk: Boolean, days: Int = 6): Triple<RpgState, Long, MutableMap<Long, Item>> {
        var now = t0
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 20 * day, seed = 4242L, gold = 500)
        val items = mutableMapOf(1L to manga(1, 10, 60), 2L to manga(2, 3, 40))
        fun round() {
            val (h, ev) = RewardRound.prepare(st, snapOf(items.values, now), emptySet(), true, now, switchOk = switchOk)
            st = RewardRound.pay(h.state, ev, now, false) { _, _ -> null }.state.copy(lastLevel = h.level)
        }
        for (k in 1..days) { items[1L] = items.getValue(1L).copy(chapter = 10 + 8 * k, lastActivityAt = now); items[2L] = items.getValue(2L).copy(chapter = 3 + 5 * k, lastActivityAt = now); round(); now += day }
        return Triple(st, now, items)
    }

    private val hid = "hid_" + "%032x".format(77)

    private fun withIdentity(st: RpgState): RpgState {
        val sheet = Identity.SHEET.mapIndexed { i, s -> IdentityPicture(s, 1, "hero.$hid.v1.$s.r1", 1, "%064x".format(i + 1)) }
        val v = IdentityVersion(1, t0 - 10_000, Identity.APPROVED, "A synthetic traveller.", round = 1, sheetRound = 1, sheet = sheet, approvedAt = t0 - 5_000)
        return st.copy(identity = HeroIdentity(hid, listOf(v), shown = 1, usedV = 1))
    }

    /** The hero as format [f] could hold it (each format adds its section on top of the one before). */
    private fun heroOf(f: Int): RpgState {
        var (st, now) = played(switchOk = f >= 17)
        if (f >= 15) st = Stable.withLook(st, HeroClass.MONK, now)
        if (f >= 19) st = st.copy(vault = RewardVault(1, listOf(VaultEntry("vault:chest:1", "chest:1", "surprise", now - day, Vault.READY, Vault.PREVIEW, "T", "S"))))
        if (f >= 20) st = withIdentity(st)
        if (f >= 21) st = Wardrobe.noteVersion(Wardrobe.activate(st, 7, now), 1)
        if (f >= 21) st = Wardrobe.attach(st, 1, Wardrobe.BASE, now, "x", { "wlk_" + "%032x".format(5) }, "evo.$hid.v1.base", 1, "%064x".format(3))
        if (f >= 22) st = Encounters.activate(st, now)
        if (f >= 23) st = st.copy(stable = st.stable.copy(companions = mapOf("1" to Companions.born(manga(1, 50, 60), st.seed, 0, now)), companionsFrom = now))
        if (f >= 24) st = Cards.activate(st, now).let { it.copy(cards = it.cards.copy(fav = listOf("FF9:alpha"))) }
        if (f >= 25) st = st.copy(wardrobe = st.wardrobe.copy(key = Wardrobe.newKey()))
        if (f >= 26) st = st.copy(cards = st.cards.copy(pity = mapOf("RARE" to 2)))
        return st
    }

    private fun fixtures(): List<RpgState> {
        val root = listOf(File("../test-fixtures"), File("test-fixtures")).first { it.isDirectory }
        val files = listOf("p5-03b/v18-legacy-queues.json", "p5-04a/v19-before-identity.json", "p5-05a/v20-before-wardrobe.json", "b20/build192-backup.json",
            "synthetic-save-v2.json", "synthetic-save-v3.json", "b03a/synthetic-save-b03a-legacy-hero.json")
        val out = mutableListOf<RpgState>()
        for (f in files) {
            val o = json.parseToJsonElement(File(root, f).readText()) as kotlinx.serialization.json.JsonObject
            val rpg = (o["rpg"] ?: o["hero"])?.takeIf { it is kotlinx.serialization.json.JsonObject } ?: continue
            out += json.decodeFromJsonElement(RpgState.serializer(), rpg)
        }
        // ChatGPT closeout F06: the design's b04b fixture (zone histories, D121 day rules) as heroes with those histories.
        // (p4-06/ids-golden.json holds id cases only, no hero; its ids are covered by scripts/ids-check.mjs.)
        val zones = json.parseToJsonElement(File(root, "b04b/zone-history.json").readText()).jsonObject["cases"]!!.jsonArray
        for (c in zones) {
            val marks = c.jsonObject["zones"]!!.jsonArray.map { z -> com.hobbies.tracker.data.ZoneMark(z.jsonObject["from"]!!.jsonPrimitive.long, z.jsonObject["zone"]!!.jsonPrimitive.content) }
            val h = heroOf(26)
            out += h.copy(stable = h.stable.copy(zones = marks))
        }
        return out
    }

    /** The online variants of [h] a phone meets: as uploaded, an older own upload, emptied sections, another hero, damage. */
    private fun variants(h: RpgState): List<RpgState> = listOf(
        h,
        h.copy(gold = h.gold + 1, claimed = h.claimed + "level:99"),
        h.copy(stable = StableRewards()),
        h.copy(identity = HeroIdentity(), wardrobe = WardrobeState()),
        h.copy(identity = h.identity.copy(id = "hid_" + "%032x".format(9))),
        h.copy(stable = h.stable.copy(companions = h.stable.companions.mapKeys { "0" + it.key })),
        h.copy(cards = CardBook(), stickers = h.stickers + ("FFX:beta" to 5)),
    )

    @Test fun ac2_composeAndCloudAreByteEqualToTheOldRules_onEveryFormatAndPair() {
        // One hero per save format up to the current one (27 = P6-01a story save, kept in story.db: no new hero field).
        val heroes = (14..com.hobbies.tracker.backup.BackupFormat.CURRENT).map { heroOf(it) } + fixtures() + RpgState()
        assertTrue("at least one hero per format 14-26 and the fixtures", heroes.size >= 13 + 5)
        var pairs = 0
        for (h in heroes) assertEquals("cloud", enc(legacyCloud(h)), enc(HeroSections.forCloud(h)))
        for (cur in heroes) for (base in heroes) for (online0 in variants(base)) {
            val online = TestReplace.online(online0)
            val kept = Identity.forReplace(cur.identity, online.identity)
            assertEquals("pair $pairs", enc(legacyCompose(cur, online, kept)), enc(HeroSections.compose(cur, online, kept)))
            pairs++
        }
        assertTrue("pairs: $pairs", pairs > 2000)
    }

    /**
     * ChatGPT closeout F05: every rule in the table is enforced on the real output, field by field (not only listed):
     * upload YES = as on the phone, NO = the empty value; replace ONLINE = the online value, PHONE = the phone's, RESET =
     * the empty value; every ONLINE field of StableRewards = the online value. CUSTOM fields have their own tests.
     */
    @Test fun f05_everyTableRuleIsWhatTheOutputDoes_fieldByField() {
        val heroes = (14..com.hobbies.tracker.backup.BackupFormat.CURRENT).map { heroOf(it) } + fixtures() + RpgState()
        val empty = el(RpgState()).jsonObject
        val emptyStable = empty["stable"]!!.jsonObject
        val differed = mutableSetOf<String>()
        for (h in heroes) {
            val st = el(h).jsonObject; val out = el(HeroSections.forCloud(h)).jsonObject
            for (f in HeroSections.hero) when (f.sent) {
                HeroSections.Sent.YES -> assertEquals("upload ${f.name}", st[f.name], out[f.name])
                HeroSections.Sent.NO -> assertEquals("never sent: ${f.name}", empty[f.name], out[f.name])
                HeroSections.Sent.PART -> {}
            }
        }
        for (cur in heroes) for (base in heroes) for (online0 in variants(base)) {
            val online = TestReplace.online(online0)
            val res = el(HeroSections.compose(cur, online, Identity.forReplace(cur.identity, online.identity))).jsonObject
            val c = el(cur).jsonObject; val o = el(online).jsonObject
            for (f in HeroSections.hero) {
                if (c[f.name] != o[f.name]) differed += f.name
                when (f.policy) {
                    HeroSections.Policy.ONLINE, HeroSections.Policy.ONLINE_NOT_SENT -> assertEquals("replace ${f.name}", o[f.name], res[f.name])
                    HeroSections.Policy.PHONE -> assertEquals("kept on the phone: ${f.name}", c[f.name], res[f.name])
                    HeroSections.Policy.RESET -> assertEquals("starts again: ${f.name}", empty[f.name], res[f.name])
                    HeroSections.Policy.CUSTOM -> {}
                }
            }
            val cs = c["stable"]!!.jsonObject; val os = o["stable"]!!.jsonObject; val rs = res["stable"]!!.jsonObject
            for (f in HeroSections.stable) {
                if (cs[f.name] != os[f.name]) differed += "stable.${f.name}"
                if (f.policy == HeroSections.Policy.ONLINE) assertEquals("replace stable.${f.name}", os[f.name] ?: emptyStable[f.name], rs[f.name] ?: emptyStable[f.name])
            }
        }
        // Not vacuous: the pairs really differ in the fields that decide payouts and the phone-only ones.
        for (k in listOf("claimed", "gold", "goldEarned", "stickers", "log", "vault", "ledger", "pending", "stable.zones", "stable.quests", "stable.tiers", "stable.xp", "stable.bosses"))
            assertTrue("some pair differs in $k", k in differed)
    }

    @Test fun ac2_theOneSourceListAndTheDeclaredExceptionsHoldExactly() {
        val phone = heroOf(26)
        val (other0, _) = played(switchOk = true)
        // The online writer's hero: a different history (more gold, other claims and stamps), the same hero id.
        val online = TestReplace.online(withIdentity(other0).copy(gold = 4242, goldEarned = 9999, shards = 3, perks = mapOf("LUCKY" to 1),
            claimed = other0.claimed + "level:77", surprisesFrom = 123L, stash = listOf("s1")))
        val r = HeroSections.compose(phone, online, Identity.forReplace(phone.identity, online.identity))
        // One source: every listed field (and every non-companion stable field) exactly as online.
        assertEquals(online.claimed, r.claimed); assertEquals(online.gold, r.gold); assertEquals(online.goldEarned, r.goldEarned)
        assertEquals(online.shards, r.shards); assertEquals(online.perks, r.perks); assertEquals(online.surprisesFrom, r.surprisesFrom)
        assertEquals(online.recentSurprises, r.recentSurprises); assertEquals(online.stash, r.stash)
        val sOnline = json.encodeToJsonElement(StableRewards.serializer(), online.stable) as kotlinx.serialization.json.JsonObject
        val sResult = json.encodeToJsonElement(StableRewards.serializer(), r.stable) as kotlinx.serialization.json.JsonObject
        for (k in HeroSections.oneSource.filter { it.startsWith("stable.") }.map { it.removePrefix("stable.") }) assertEquals(k, sOnline[k], sResult[k])
        // The table's one-source list is exactly the ONLINE fields that decide payouts (no more, no less).
        assertEquals(setOf("claimed", "gold", "goldEarned", "shards", "perks", "surprisesFrom", "recentSurprises", "stash"), HeroSections.oneSource.filterNot { it.startsWith("stable.") }.toSet())
        assertEquals(HeroSections.stable.map { it.name }.toSet() - HeroSections.companionFields, HeroSections.oneSource.filter { it.startsWith("stable.") }.map { it.removePrefix("stable.") }.toSet())
        // Declared exceptions: the phone's vault; the phone's companions kept while active; the wardrobe and identity rules;
        // the card book's provenance.
        assertEquals(phone.vault, r.vault)
        assertEquals(phone.stable.companions, r.stable.companions.filterKeys { it in phone.stable.companions.keys })
        assertEquals(phone.stable.companionsFrom, r.stable.companionsFrom)
        assertEquals(phone.wardrobe.looks, r.wardrobe.looks)
        assertEquals(phone.wardrobe.key, r.wardrobe.key)
        assertEquals(phone.identity.id, r.identity.id)
        assertEquals(phone.cards.acq, r.cards.acq)
        assertEquals(RewardLedger(), r.ledger)
        // Every field of the table is classified once, and only these are not ONLINE.
        assertEquals(mapOf("pending" to HeroSections.Policy.ONLINE_NOT_SENT, "stable" to HeroSections.Policy.CUSTOM, "ledger" to HeroSections.Policy.RESET,
            "vault" to HeroSections.Policy.PHONE, "identity" to HeroSections.Policy.CUSTOM, "wardrobe" to HeroSections.Policy.CUSTOM, "cards" to HeroSections.Policy.CUSTOM),
            HeroSections.hero.filter { it.policy != HeroSections.Policy.ONLINE }.associate { it.name to it.policy })
    }

    @Test fun ac2_theRealReplace_keepsThePhonesHeroInTheCheckedCopy_andTakesTheOnlineOne() {
        for (f in listOf(19, 22, 24, 26)) {
            val phone = heroOf(f)
            val online = heroOf(f).copy(gold = 31, claimed = setOf("level:2"))
            val d = TestReplace.book(phone, online)
            assertTrue(d.ok)
            assertEquals(phone, d.kept)
            assertEquals(setOf("level:2"), d.state.claimed); assertEquals(31, d.state.gold)
        }
    }

    @Test fun ac6_handoverRestoreRetry_zeroExtraPayouts_nothingMarkedPaidThatWasNeverReceived() {
        // Phone A played; its hero is online. Phone B (fresh) takes it over through the contract, as does a retry of the
        // same handover and a restore on the writer phone followed by the same replace.
        val (a, now, items) = playedWith(switchOk = true)
        val snap = snapOf(items.values, now)
        fun pending(st: RpgState) = RewardRound.prepare(st, snap, emptySet(), true, now).second.map { it.id }
        val owedOnA = pending(a).toSet()
        val b1 = TestReplace.book(RpgState(), a).state
        assertEquals("claims and gold as received, as one set", a.claimed, b1.claimed); assertEquals(a.gold, b1.gold)
        assertTrue("nothing already paid online is owed again", pending(b1).none { it in a.claimed })
        assertEquals("exactly what A still owed, nothing more", owedOnA, pending(b1).toSet())
        // A retry of the same handover onto the already replaced hero: the same claims and gold (idempotent).
        val b2 = TestReplace.book(b1, a).state
        assertEquals(a.claimed, b2.claimed); assertEquals(a.gold, b2.gold)
        // A restore on the writer phone (an older save of A), then the online hero again: the online claims win whole.
        val (older, _) = playedWith(switchOk = true, days = 3)
        val restoredThenReplaced = TestReplace.book(older, a)
        assertEquals(older, restoredThenReplaced.kept)
        assertEquals(a.claimed, restoredThenReplaced.state.claimed); assertEquals(a.gold, restoredThenReplaced.state.gold)
        assertTrue(pending(restoredThenReplaced.state).none { it in a.claimed })
        // Paying what is owed after the handover pays each event once, and the books balance.
        val ev = RewardRound.prepare(b1, snap, emptySet(), true, now).let { (h, e) -> h.state to e }
        val paid = RewardRound.pay(ev.first, ev.second, now, false) { _, _ -> null }.state
        assertTrue(RewardRound.prepare(paid, snap, emptySet(), true, now).second.isEmpty())
        assertTrue(Ledger.audit(paid).let { it.ok && it.overPaid.isEmpty() })
    }
}
