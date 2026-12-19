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

    @Test fun r3_noAppCodeReadsADisplayRowBack() {
        // R3/R7: the display rows are written only; no app code reads them into the hero, the ledger or a screen (the
        // readers are for tests, the debug hook and the web/Claude ports).
        val root = listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }
        val readers = Regex("""HeroView\.(read|shown)\b|HeroToday\.(read|shown)\b|"hero_today"|"hero_view"""")
        val own = setOf("HeroView.kt", "HeroToday.kt")
        val found = root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name !in own && readers.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(emptyList<String>(), found)
        // Review A-F9: the row ids through their constants: only the sync engine (which writes them) names them.
        val ids = Regex("""HeroView\.ID\b|HeroToday\.ID\b|VIEW_KEY\b|TODAY_KEY\b""")
        val named = root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name !in own + "SyncEngine.kt" && ids.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(emptyList<String>(), named)
    }
}
