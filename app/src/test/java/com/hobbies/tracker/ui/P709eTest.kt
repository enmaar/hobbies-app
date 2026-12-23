package com.hobbies.tracker.ui

import com.hobbies.tracker.ui.screens.heatCell
import com.hobbies.tracker.ui.screens.heatScale
import com.hobbies.tracker.ui.screens.starState
import com.hobbies.tracker.ui.screens.titleMaxLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P7-09e: the rest of the P7-09 save-free accessibility and speed items (A11Y-5/6/11 outside Detail, PERF-7 widgets). */
class P709eTest {
    private fun src(path: String) = File("src/main/java/com/hobbies/tracker/$path").readText()

    // ---- A11Y-5: rating stars say the current rating and what a tap does
    @Test fun starStateNamesTheRating() {
        assertEquals("Not rated", starState(3, 0))
        assertEquals("Rated 3 of 5, tap again to clear", starState(3, 3))
        // Only the chosen star names the rating; the others keep the default "not selected".
        assertEquals(null, starState(5, 3))
        assertEquals(null, starState(1, 3))
    }

    @Test fun starsAreOneRadioGroup() {
        val s = src("ui/screens/BossDefeated.kt")
        assertTrue(s.contains("Row(Modifier.selectableGroup())"))
        assertTrue(s.contains(".selectable(selected = stars == n, role = Role.RadioButton)"))
        assertTrue(s.contains("starState(n, stars)?.let { stateDescription = it }"))
    }

    // ---- A11Y-5: no clickable without a role left in the screens this slice covers
    @Test fun everyClickableHasARole() {
        for (f in listOf("ui/screens/Library.kt", "ui/screens/Sheets.kt", "ui/InterceptActivity.kt", "ui/screens/BossDefeated.kt", "ui/screens/Stats.kt")) {
            val s = src(f)
            assertFalse(f, s.contains(".clickable {"))
            assertFalse(f, s.contains(".clickable(onClick = "))
            // Each clickable/selectable/toggleable call, up to its lambda or its own closing line, names a role.
            Regex("""\.(clickable|selectable|toggleable)\(([^{\n]*)""").findAll(s).forEach { m -> assertTrue("$f: ${m.value}", m.groupValues[2].contains("role = Role.")) }
            assertFalse(f, s.contains("combinedClickable"))
        }
    }

    @Test fun choiceChipsExposeTheirSelectedState() {
        val s = src("ui/screens/Sheets.kt")
        assertTrue(s.contains(".selectable(selected = m == picked, role = Role.RadioButton)"))
        assertTrue(s.contains(".semantics { this.selected = selected }"))
    }

    @Test fun smallTextButtonsGetA48dpTouchArea() {
        assertTrue(src("ui/InterceptActivity.kt").contains("Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(50)).clickable(role = Role.Button, onClick = onSnooze)"))
        assertTrue(src("ui/screens/Library.kt").contains("Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(8.dp))"))
        // What now? moment chips, question chips and the +1 amount chips.
        assertEquals(3, Regex("""Modifier\.minimumInteractiveComponentSize\(\)\.clip\(RoundedCornerShape\(50\)\)""").findAll(src("ui/screens/Sheets.kt")).count())
        assertEquals(3, Regex("""FlowRow\(Modifier\.selectableGroup\(\)""").findAll(src("ui/screens/Sheets.kt")).count())
    }

    // ---- A11Y-6: the favourites filter row is one switch, read once
    @Test fun favouritesFilterIsOneSwitch() {
        val s = src("ui/screens/Library.kt")
        assertTrue(s.contains("SwitchRow(\"★ Favourites only\", checked = favorites, onChange = onFavorites)"))
        assertFalse(s.contains("Switch(checked = favorites, onCheckedChange = onFavorites)"))
    }

    // ---- A11Y-11: Stats grows with large text
    @Test fun topTitlesGetASecondLineWithLargeText() {
        assertEquals(1, titleMaxLines(1f))
        assertEquals(1, titleMaxLines(1.15f))
        assertEquals(2, titleMaxLines(1.3f))
        assertEquals(2, titleMaxLines(2f))
    }

    @Test fun heatmapScaleIsBounded() {
        assertEquals(1f, heatScale(0.85f), 0f)
        assertEquals(1f, heatScale(1f), 0f)
        assertEquals(1.5f, heatScale(1.5f), 0f)
        assertEquals(2f, heatScale(3f), 0f)
        assertEquals(1f, heatScale(Float.NaN), 0f)
        val s = src("ui/screens/Stats.kt")
        assertFalse("weekday column is no longer a fixed 30 x 120 dp box", s.contains("width(labelW).height(120.dp)"))
        assertFalse("labels are placed on their rows, not spread over the box", s.contains("Arrangement.SpaceBetween) {\n                (0..6)"))
        assertTrue(s.contains("Canvas(Modifier.weight(1f).height(gridH))"))
        assertTrue(s.contains("Modifier.offset(y = (cell + gap) * r)"))
    }

    @Test fun heatmapGridHeightFollowsItsCells() {
        // 20 weeks on a 266 dp grid with 3 dp gaps: (266 - 57) / 20 = 10.45 dp squares; 7 rows = 7 * 10.45 + 18 dp.
        val cell = heatCell(androidx.compose.ui.unit.Dp(266f), 20, androidx.compose.ui.unit.Dp(3f))
        assertEquals(10.45f, cell.value, 0.001f)
        assertEquals(1f, heatCell(androidx.compose.ui.unit.Dp(10f), 20, androidx.compose.ui.unit.Dp(3f)).value, 0f) // never 0 or less
    }

    @Test fun statsCanBeOpenedForTheDeviceCheck() {
        assertTrue(com.hobbies.tracker.ui.screens.SettingsRoutes.topRouteAllowed("stats", isTest = true))
        assertTrue(File("../scripts/smoke-sections/0660-P7-09.sh").readText().contains("--es open_route stats"))
    }

    // ---- PERF-7: the moment widgets share one state flow
    @Test fun momentWidgetsShareOneStateFlow() {
        val s = src("widget/WidgetData.kt")
        assertTrue(s.contains(".shareIn(scope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), replay = 1)"))
        assertTrue("a failing build is retried, never ends the shared copy", s.contains(".retryWhen { e, n ->"))
        assertTrue(s.contains("shared ?: synchronized(this)"))
        // A widget never steps back from its fresh first state to an older replayed one.
        assertTrue(s.contains("flow(c).filter { newerOrSame(it, initial) }"))
        // Ordered by when the data was read (not when the build finished), so a newer shared state is never dropped.
        assertTrue(s.contains("Triple(s, p, System.nanoTime())"))
        assertTrue(s.contains("val readAt = System.nanoTime()"))
        for (f in listOf("widget/HobbyWidget.kt", "widget/MoreWidgets.kt")) {
            val w = src(f)
            assertFalse(f, w.contains("WidgetData.flow(context) }"))
            assertTrue(f, w.contains("WidgetData.flow(context, initial)"))
        }
    }
}
