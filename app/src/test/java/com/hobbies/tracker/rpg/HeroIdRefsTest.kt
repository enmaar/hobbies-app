package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.story.Arc
import com.hobbies.tracker.story.StoryRules
import com.hobbies.tracker.story.StoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6 audit F02: after a fresh restore, the phone's number floors must clear every title/session number the restored
 * hero and story still name: media lists without a claim, media entitlements (also revoked), drops on another title's
 * step, stable per-title records, story arcs. Before the fix only a few claimed reward kinds counted ([Ids.claimedFloors]),
 * so a new title could get a deleted title's number and inherit its media cards. Made-up titles only.
 */
class HeroIdRefsTest {
    private val t0 = 1_797_480_000_000L
    private val min = 60_000L

    private fun hero(): RpgState {
        var st = RpgState(heroClass = "MONK", name = "Test", startedAt = t0 - 9_000 * min, seed = 4242L, gold = 10_000)
        st = Ledger.ensure(st, t0 - 100 * min, "update")
        return Cards.activate(st, t0 - 50 * min)
    }

    private fun manga(id: Long, ch: Int) = Item(id = id, title = "Mcb $id", type = MediaType.MANGA, moment = Moment.QUICK,
        status = Status.ACTIVE, chapter = ch, totalChapters = 100, startedAt = t0 - 10 * min)

    private val tiers = listOf("COMMON", "RARE", "VERY_RARE", "EPIC", "LEGENDARY")
    private fun list(): List<MediaCard> = MediaCards.STEPS.flatMapIndexed { si, step ->
        (0 until 5).map { k ->
            val ord = si * 5 + k + 1
            val r = if (step == 100 && k == 4) "DEITY" else if (k == 4 && step < 60) "VERY_RARE" else if (k == 4) "EPIC" else tiers[k % 4]
            MediaCard(ord, "Mcb card $ord", r, step, "EARNED")
        }
    }

    /** The audit's case: the highest title (900) earned media cards and was then deleted; its records stay in the hero. */
    @Test fun deletedTitlesMediaCards_raiseTheItemFloor_whichTheOldClaimRuleMissed() {
        var st = MediaCards.install(MediaCards.install(hero(), 7, list(), t0)!!, 900, list(), t0)!!
        st = MediaCards.round(st, listOf(manga(7, 1), manga(900, 30)), t0 + min, "d", calm = false)
        assertTrue("title 900 earned media cards", st.cards.media.ents.values.any { it.item == 900L || it.ev == 900L })
        // Failing-first evidence: the rule restore used before F02 (claimed ids of kill/drop/boss/enc only) gives 0 here.
        assertTrue("old rule misses the media records", Ids.claimedFloors(st.claimed).first < 900)
        assertEquals(900L, HeroIdRefs.floors(st).first)
    }

    @Test fun anUnclaimedList_andARevokedEntitlement_stillCount() {
        val listOnly = MediaCards.install(hero(), 950, list(), t0)!!
        assertTrue(listOnly.claimed.none { it.contains("950") })
        assertEquals("a frozen list with no claim", 950L, HeroIdRefs.floors(listOnly).first)
        var st = MediaCards.install(hero(), 960, list(), t0)!!
        st = MediaCards.round(st, listOf(manga(960, 30)), t0 + min, "d", calm = false)
        val revoked = st.cards.media.ents.mapValues { (_, e) -> e.copy(revoked = true) }
        // Isolated: no claim, no ledger or vault line, no list, baseline or step names 960; only the revoked records do.
        val gone = st.copy(claimed = st.claimed.filterNot { MediaCards.isAnyRef(it) }.toSet(), ledger = RewardLedger(), vault = RewardVault(),
            cards = st.cards.copy(media = st.cards.media.copy(sets = emptyMap(), base = emptyMap(), reached = emptyMap(), ents = revoked)))
        assertEquals("only revoked records left", 960L, HeroIdRefs.floors(gone).first)
    }

    @Test fun everyIdGrammarThatNamesATitleOrSession() {
        mapOf(
            MediaCards.earnId(901, 3) to (901L to 0L),
            MediaCards.buyId(902, 1) to (902L to 0L),
            MediaCards.dropId(903, 20) to (903L to 0L),
            Cards.entId("ms", 904, 1, 2) to (904L to 0L),
            Companions.id(905) to (905L to 0L),
            Companions.evoId(906, 2) to (906L to 0L),
            Companions.lifeId(907, 1) to (907L to 0L),
            Encounters.id(908, 1, 2) to (908L to 0L),
            "kill:909" to (909L to 0L),
            StoryRules.titleArc(910) to (910L to 0L),
            "sent:finish:911:1" to (911L to 0L),
            "sent:page:950:1:p20" to (950L to 0L),
            "unlock:crise:912" to (912L to 0L),
            "chest:55" to (0L to 55L),
            Expeditions.id(56) to (0L to 56L),
            "sent:evolve:914:2" to (914L to 0L),
            "evolve:915:1" to (915L to 0L),
            "finish:58" to (0L to 58L), // a story memory's ref names the finishing log
            "undo:chest:57:1" to (0L to 57L),
            "vault:kills:kill:913" to (913L to 0L),
            "vault:" + MediaCards.earnId(917, 2) to (917L to 0L),
            "twice:drop:916:1" to (916L to 0L),
            "unclaimed:chest:59" to (0L to 59L),
            "undo:undo:chest:60:1:2" to (0L to 60L),
            "boss:" + Encounters.id(918, 1, 1) to (918L to 0L),
            "kill:919#2" to (919L to 0L),
            "sent:samescene:1" to (0L to 0L),
            "kill:${Ids.PHONE_END}" to (0L to 0L), // web band: never a phone floor
            "12:30" to (0L to 0L),
        ).forEach { (id, want) -> assertEquals(id, want, HeroIdRefs.refFloors(id)) }
    }

    @Test fun storyArcsAndStableRecordsAndSurpriseDays() {
        val story = StoryState(arcs = listOf(Arc(StoryRules.titleArc(970), 970L)))
        assertEquals(970L, HeroIdRefs.floors(RpgState(), story).first)
        val stable = StableRewards(
            xp = mapOf("971" to ItemXp()),
            surpriseDays = mapOf("2026-12-18" to SurpriseDay(seen = listOf(80L), count = 1, items = mapOf(81L to 972L), replays = mapOf(82L to 83L))),
        )
        assertEquals(972L to 83L, HeroIdRefs.floors(RpgState(stable = stable)))
    }

    /** Fix-check finding: a title made of nested wrappers (any text is walked) must stay cheap, never hang a restore. */
    @Test(timeout = 5_000) fun nestedWrapperText_isLinear() {
        val title = "size:".repeat(38) + "kill:56789"
        assertEquals(200, title.length)
        assertEquals(56_789L to 0L, HeroIdRefs.refFloors(title))
        val st = RpgState(claimed = (1..2_000).map { "undo:".repeat(30) + "chest:$it" }.toSet())
        assertEquals(0L to 2_000L, HeroIdRefs.floors(st))
    }

    /** Review finding: most days give no surprise (count 0, which the walk's JSON leaves out); their sessions still count. */
    @Test fun aQuietSurpriseDay_stillCounts() {
        val stable = StableRewards(surpriseDays = mapOf("2026-12-18" to SurpriseDay(seen = listOf(90L), items = mapOf(91L to 975L), times = mapOf(92L to t0))))
        assertEquals(975L to 92L, HeroIdRefs.floors(RpgState(stable = stable)))
    }

    /** Review finding: card milestone baselines (`<title>`, `<title>:r<run>`, `s:<title>`) and replay keys of title maps. */
    @Test fun milestoneBaselinesAndReplayKeys_nameTitles() {
        val ms = RpgState(cards = CardBook(msBase = mapOf("976:r2" to 5, "s:978" to 10)))
        assertEquals("s:978 is a seasonal title, not a session", 978L to 0L, HeroIdRefs.floors(ms))
        assertEquals(979L to 0L, HeroIdRefs.floors(RpgState(cards = CardBook(msBase = mapOf("979" to 40)))))
        val replay = RpgState(stable = StableRewards(tiers = mapOf("980:r3" to 2)))
        assertEquals(980L, HeroIdRefs.floors(replay).first)
    }

    /** Review finding: a first win's or combo's paying log is kept on the gift as `log`. */
    @Test fun aSurpriseGiftsLog_isASession() {
        val st = RpgState(recentSurprises = mapOf("first:2026-12-18" to SurpriseGift(at = t0, log = 93L)))
        assertEquals(0L to 93L, HeroIdRefs.floors(st))
    }

    @Test fun nothingNamed_isZero_andClaimedKindsStillCount() {
        assertEquals(0L to 0L, HeroIdRefs.floors(RpgState()))
        val st = RpgState(claimed = setOf("kill:31", "chest:55", "enc:41:s2:win"))
        assertEquals(41L to 55L, HeroIdRefs.floors(st))
    }
}
