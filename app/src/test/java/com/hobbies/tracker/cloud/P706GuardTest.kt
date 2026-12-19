package com.hobbies.tracker.cloud

import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.StableRewards
import kotlinx.serialization.descriptors.elementNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P7-06 C1 (D606, plan §3.2 rule 1): every hero field has an explicit display class in [HeroViewSections]. A new field of
 * [RpgState] or [StableRewards] fails this test until it is classified; the default for a new field is HIDDEN (it is
 * shown only once someone writes a section for it and its spec).
 */
class P706GuardTest {
    @Test fun ac6_everyHeroField_hasADisplayClass() {
        assertEquals(RpgState.serializer().descriptor.elementNames.toList(), HeroViewSections.hero.map { it.name })
        assertEquals(StableRewards.serializer().descriptor.elementNames.toList(), HeroViewSections.stable.map { it.name })
    }

    @Test fun ac6_everySectionField_namesAKnownSection_andEverySectionHasASpec() {
        val named = (HeroViewSections.hero + HeroViewSections.stable).filter { it.show == HeroViewSections.Show.SECTION && it.name != "stable" }
        named.forEach { assertTrue("${it.name} -> ${it.section}", it.section in HeroViewSections.VERSIONS) }
        assertEquals(HeroViewSections.VERSIONS.keys, HeroViewSections.SPECS.keys)
        HeroViewSections.VERSIONS.forEach { (k, v) -> assertEquals(k, v, HeroViewSections.SPECS.getValue(k).first) }
        assertEquals(HeroToday.SPECS.keys, setOf(HeroToday.NUMBERS, HeroToday.STREAK, HeroToday.PROGRESS, HeroToday.NEXT, HeroToday.GM))
    }

    @Test fun ac6_neverListedFields_areHidden() {
        val all = (HeroViewSections.hero + HeroViewSections.stable).associateBy { it.name }
        listOf("seed", "claimed", "ledger", "vault", "pending", "wardrobe", "recentSurprises", "stash", "looks").forEach {
            assertEquals(it, HeroViewSections.Show.HIDDEN, all.getValue(it).show)
        }
        // identity is shown only as the three summary words (WORDS), never as its own object.
        assertEquals(HeroViewSections.WORDS, all.getValue("identity").section)
    }
}
