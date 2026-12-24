package com.hobbies.tracker.widget

import com.hobbies.tracker.ui.screens.WidgetLabHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** D955: the five compact widgets (owner 2026-12-24) sit next to the old ones, each its own entry, same data and taps. */
class CompactWidgetsTest {
    private val root = listOf(File("src"), File("app/src")).first { it.isDirectory }
    private val names = listOf("NowStrip", "QuickPlus", "MomentsList", "StreakMini", "HeroMini")
    private val xml = mapOf("NowStrip" to "now_strip", "QuickPlus" to "quick_plus", "MomentsList" to "moments_list", "StreakMini" to "streak_mini", "HeroMini" to "hero_mini")

    @Test fun eachCompactWidgetIsItsOwnSmallEntry() {
        val manifest = File(root, "main/AndroidManifest.xml").readText()
        val strings = File(root, "main/res/values/strings.xml").readText()
        for (n in names) {
            assertTrue(n, manifest.contains(".widget.${n}WidgetReceiver") && manifest.contains("@xml/${xml[n]}_widget_info"))
            val x = File(root, "main/res/xml/${xml[n]}_widget_info.xml").readText()
            assertTrue("$n has a description", strings.contains("name=\"${xml[n]}_widget_description\""))
            // No look picker (they follow the skin), and small: at most 4 × 2 cells.
            assertFalse("$n opens no look picker", x.contains("configure"))
            val w = Regex("targetCellWidth=\"(\\d)\"").find(x)!!.groupValues[1].toInt()
            val h = Regex("targetCellHeight=\"(\\d)\"").find(x)!!.groupValues[1].toInt()
            assertTrue("$n is compact ($w×$h)", w * h <= 8 && h <= 2)
        }
    }

    @Test fun compactWidgetsRepaintWithTheOthersAndOnlyRead() {
        val dir = File(root, "main/java/com/hobbies/tracker/widget")
        val updater = dir.resolve("HobbyWidget.kt").readText()
        for (n in names) assertTrue("$n is repainted on every change", updater.contains("run(${n}Widget::class.java) { ${n}Widget() }"))
        val src = dir.resolve("CompactWidgets.kt").readText()
        // Same taps as the big widgets (+1, Undo, open); nothing saved by the widgets themselves.
        assertTrue(src.contains("PlusCircle(") && src.contains("UndoAction") && src.contains("undoVisibleFor("))
        listOf(".edit(", "putString", "Skins.set(", "repo.prefs.set", "rpgStore.update").forEach { assertFalse(it, src.contains(it)) }
        // The driving rule (D461) is the shared one: no car +1 while driving.
        assertTrue(src.contains("WidgetLooks.showPlus(item.moment, driving)"))
    }

    @Test fun theWidgetLabShowsEachCompactWidgetOnce() {
        val compact = WidgetLabHost.slots.filter { it.compact != null }
        assertEquals(22, WidgetLabHost.slots.size)
        assertEquals(names.size, compact.size)
        assertEquals(compact.size, compact.map { it.compact }.toSet().size)
        assertTrue(compact.all { it.group == WidgetLabHost.GROUPS.indexOf("Compact") && it.make != null && it.style == null })
        assertEquals(WidgetLabHost.slots.size, WidgetLabHost.slots.map { it.key }.toSet().size)
    }
}
