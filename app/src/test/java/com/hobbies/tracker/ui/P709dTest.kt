package com.hobbies.tracker.ui

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.rpg.HeroArtAssets
import com.hobbies.tracker.ui.components.glowBarRange
import com.hobbies.tracker.ui.components.monthDotsSummary
import com.hobbies.tracker.ui.screens.stepperLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** P7-09d: save-free accessibility and speed fixes (A11Y-4/5/6/7/10, PERF-7/9/10/12). */
class P709dTest {
    private val dec16 = LocalDate.of(2026, 12, 16)

    // ---- A11Y-4: one spoken month summary instead of 1..31 without state
    @Test fun monthSummaryListsOnlyThisMonthsMarkedDays() {
        val marked = setOf(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 9), LocalDate.of(2026, 11, 30), LocalDate.of(2025, 12, 5))
        assertEquals("December: gym visits on 3 days: 2, 9 and 14.", monthDotsSummary(dec16, marked, "gym visits", Locale.ENGLISH))
    }

    @Test fun monthSummaryOneAndNone() {
        assertEquals("December: prayer marks on 1 day: 16.", monthDotsSummary(dec16, setOf(dec16), "prayer marks", Locale.ENGLISH))
        assertEquals("December: no prayer marks yet.", monthDotsSummary(dec16, emptySet(), "prayer marks", Locale.ENGLISH))
        assertEquals("December: no gym visits yet.", monthDotsSummary(dec16, setOf(LocalDate.of(2026, 11, 16)), "gym visits", Locale.ENGLISH))
    }

    @Test fun monthSummaryIsEnglishWhateverThePhoneLocale() {
        val old = Locale.getDefault()
        try {
            Locale.setDefault(Locale("nl", "BE"))
            assertEquals("December: gym visits on 1 day: 2.", monthDotsSummary(dec16, setOf(LocalDate.of(2026, 12, 2)), "gym visits"))
        } finally { Locale.setDefault(old) }
    }

    @Test fun homeProgressLineDoesNotReadThePercentTwice() {
        val src = File("src/main/java/com/hobbies/tracker/ui/screens/HomeCards.kt").readText()
        assertTrue(src.contains("GlowBar(v.fraction, accent, height = height, announce = false)"))
    }

    @Test fun monthGridsUseTheSharedAccessibleGrid() {
        // Both month views go through MonthDots (ring + bright number + one summary); the old colour-only 22 dp boxes are gone.
        val root = File("src/main/java/com/hobbies/tracker/ui/screens")
        for (f in listOf("Habits.kt", "FitnessUi.kt")) {
            val src = File(root, f).readText()
            assertTrue(f, src.contains("MonthDots(today, "))
            assertTrue(f, !src.contains("Box(Modifier.size(22.dp).clip(CircleShape)"))
        }
    }

    // ---- A11Y-7: steppers name their field
    @Test fun stepperButtonsNameTheField() {
        assertEquals("More Chapter", stepperLabel("More", "Chapter"))
        assertEquals("Less % read", stepperLabel("Less", "% read"))
        val src = File("src/main/java/com/hobbies/tracker/ui/screens/Detail.kt").readText()
        assertTrue(!src.contains("Icons.Filled.Remove, \"Less\""))
        assertTrue(!src.contains("Icons.Filled.Add, \"More\""))
    }

    // ---- A11Y-5/6: Detail clickables carry a role; the erase-history row is one checkbox
    @Test fun detailClickablesHaveRoles() {
        val src = File("src/main/java/com/hobbies/tracker/ui/screens/Detail.kt").readText()
        assertTrue(!Regex("""\.clickable \{""").containsMatchIn(src))
        assertTrue(src.contains("toggleable(value = eraseHistory, role = Role.Checkbox)"))
        assertTrue(src.contains("Checkbox(checked = eraseHistory, onCheckedChange = null, modifier = Modifier.padding(12.dp))"))
        assertTrue(src.contains("toggleable(value = i.isFavorite, role = Role.Switch)"))
    }

    // ---- A11Y-10: GlowBar progress for TalkBack
    @Test fun glowBarTellsItsProgress() {
        assertEquals(ProgressBarRangeInfo.Indeterminate, glowBarRange(null))
        assertEquals(ProgressBarRangeInfo.Indeterminate, glowBarRange(Float.NaN))
        assertEquals(ProgressBarRangeInfo(0.4f, 0f..1f), glowBarRange(0.4f))
        assertEquals(ProgressBarRangeInfo(1f, 0f..1f), glowBarRange(1.7f))
        assertEquals(ProgressBarRangeInfo(0f, 0f..1f), glowBarRange(-0.2f))
    }

    // ---- PERF-10: shimmer and fill are read while drawing
    @Test fun glowBarReadsAnimationInDrawPhase() {
        val src = File("src/main/java/com/hobbies/tracker/ui/components/Components.kt").readText()
        val bar = src.substringAfter("fun GlowBar(").substringBefore("internal fun glowBarRange")
        assertTrue(!bar.contains("val x by"))
        assertTrue(!bar.contains("val anim by"))
        assertTrue(bar.contains("x.value") && bar.contains("anim.value"))
    }

    // ---- PERF-12: thumbnails decoded small; cache from memory class
    @Test fun sampleSizeKeepsTheLongerSideAtLeastMaxSide() {
        assertEquals(1, HeroCreator.sampleSize(300, 400, 420))
        assertEquals(4, HeroCreator.sampleSize(1024, 1536, 368))
        assertEquals(2, HeroCreator.sampleSize(1024, 1536, 500))
        assertEquals(1, HeroCreator.sampleSize(0, 1536, 368))
        assertEquals(1, HeroCreator.sampleSize(1024, 1536, 0))
        assertEquals(64, HeroCreator.sampleSize(Int.MAX_VALUE, 10, 1))
        val (w, h, m) = Triple(1024, 1536, 368)
        assertTrue(maxOf(w, h) / HeroCreator.sampleSize(w, h, m) >= m)
    }

    @Test fun heroArtCacheFollowsMemoryClass() {
        val mb = 1024 * 1024
        assertEquals(12 * mb, HeroArtAssets.cacheBytes(0))
        assertEquals(12 * mb, HeroArtAssets.cacheBytes(64))
        assertEquals(24 * mb, HeroArtAssets.cacheBytes(192))
        assertEquals(28 * mb, HeroArtAssets.cacheBytes(256))
        assertEquals(28 * mb, HeroArtAssets.cacheBytes(Int.MAX_VALUE))
    }

    // ---- PERF-7 / PERF-9: bounded cover cache, blur cached, title page reads one title's logs
    @Test fun coverCacheIsBoundedAndLengthCardReadsOneTitle() {
        val w = File("src/main/java/com/hobbies/tracker/widget/WidgetData.kt").readText()
        assertTrue(!w.contains("HashMap<String, Bitmap>()"))
        assertTrue(w.contains("CoverCache.blurFor(url, b)"))
        val l = File("src/main/java/com/hobbies/tracker/ui/screens/LengthCard.kt").readText()
        assertTrue(!l.contains("allLogs"))
        assertTrue(l.contains("repo.logsFor(i.id)"))
        val db = File("src/main/java/com/hobbies/tracker/data/Db.kt").readText()
        assertTrue(db.contains("SELECT * FROM logs WHERE itemId = :itemId ORDER BY at DESC"))
    }
}
