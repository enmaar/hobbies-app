package com.hobbies.tracker.widget

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.ui.theme.Skin
import com.hobbies.tracker.ui.theme.Skins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * D945-D947: the widgets in the phone's skin. The current look (the real app until D895) must draw exactly what the
 * widgets drew before; the three skins use their own palette; the widgets only read the skin (never store it), and the
 * backdrop pictures are the app's public skin art and never send more than the old gradient did.
 */
class WidgetSkinTest {
    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance() + 0.05, b.luminance() + 0.05).sortedDescending()
        return hi / lo
    }

    @Test fun theCurrentLookKeepsEveryOldWidgetValue() {
        val p = WidgetSkin.of(Skin.CLASSIC)
        assertTrue(p.isClassic)
        assertEquals(Color(0xFF130F1A), p.bg); assertEquals(Color(0xFF1E1828), p.card)
        assertEquals(Color(0xFFF3EEF8), p.text); assertEquals(Color(0xFFA79DB5), p.muted); assertEquals(Color(0xFF8F86A3), p.faint)
        assertEquals(Color(0xFFFFB454), p.gold)
        assertNull("no skin primary: each moment keeps its own colour", p.primary)
        assertNull("no frame", p.frame)
        assertEquals(Color(0x33FFFFFF), p.track); assertEquals(Color(0x99130F1A), p.chip); assertEquals(Color(0xC8140F1C), p.veil)
        assertEquals(26.dp, p.outer); assertEquals(18.dp, p.inner); assertEquals(10.dp, p.cover)
        assertEquals(Color(0xFFFF5A7A), p.hpLow); assertEquals(Color(0xFF9BE38B), p.good)
        assertEquals(WBg, p.onAccent)
        val moment = Color(0xFFFF7AB6)
        assertEquals(moment, p.accent(moment))
        // Every look keeps its own colours in the current look.
        for (s in WidgetStyle.entries) {
            assertEquals(Color(s.bg), s.bgOf(p)); assertEquals(Color(s.panel), s.panelOf(p))
            assertEquals(Color(s.text), s.textOf(p)); assertEquals(Color(s.muted), s.mutedOf(p))
        }
    }

    @Test fun eachSkinUsesItsOwnPaletteAndOneControlColour() {
        for (skin in Skin.NEW) {
            val p = WidgetSkin.of(skin); val pal = skin.palette
            assertFalse(p.isClassic)
            assertEquals(pal.bg, p.bg); assertEquals(pal.surface, p.card); assertEquals(pal.text, p.text); assertEquals(pal.muted, p.muted)
            assertEquals(pal.primary, p.primary); assertEquals(pal.onPrimary, p.onAccent)
            assertNotNull("$skin has the Mythic thin frame", p.frame)
            // No mixing of skin identities (D820): every moment's +1 and bar take the skin's primary.
            for (m in com.hobbies.tracker.data.Moment.entries) assertEquals(pal.primary, p.accent(Color(m.color)))
            for (s in WidgetStyle.entries) assertEquals("$skin $s text", pal.text, s.textOf(p))
        }
    }

    @Test fun skinWidgetTextStaysReadable() {
        for (skin in Skin.NEW) {
            val p = WidgetSkin.of(skin)
            assertTrue("$skin text on a row", contrast(p.text, p.card) >= 7.0)
            assertTrue("$skin muted on a row", contrast(p.muted, p.card) >= 4.5)
            assertTrue("$skin faint on a row", contrast(p.faint, p.card) >= 4.5)
            assertTrue("$skin label (primary) on a row", contrast(p.primary!!, p.card) >= 4.5)
            assertTrue("$skin gold on the widget", contrast(p.gold, p.bg) >= 4.5)
            assertTrue("$skin +1 icon on its circle", contrast(p.onPrimary, p.primary!!) >= 4.5)
            // The name tag lies on hero art: its veil over a mid-grey picture still keeps the text readable.
            val grey = Color(0xFF808080)
            val tag = Color(p.chip.red * p.chip.alpha + grey.red * (1 - p.chip.alpha), p.chip.green * p.chip.alpha + grey.green * (1 - p.chip.alpha),
                p.chip.blue * p.chip.alpha + grey.blue * (1 - p.chip.alpha))
            assertTrue("$skin text on the name tag over a mid-grey picture", contrast(p.text, tag) >= 4.5)
        }
    }

    @Test fun widgetsReadTheSkinWithTheSameKeyAsTheApp() {
        val f = Skins::class.java.getDeclaredField("KEY").apply { isAccessible = true }
        assertEquals(f.get(null), WidgetSkin.KEY)
    }

    @Test fun onlyWidgetSkinNamesTheSkinFileOutsideTheTheme() {
        val root = listOf(File("src/main/java/com/hobbies/tracker"), File("app/src/main/java/com/hobbies/tracker")).first { it.exists() }
        val users = root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.parentFile?.name != "theme" && "Skins.FILE" in it.readText() }
            .map { it.relativeTo(root).path }.toList()
        assertEquals(listOf("widget/WidgetSkin.kt"), users)
        val t = root.resolve("widget/WidgetSkin.kt").readText()
        for (w in listOf(".edit(", "putString", "Skins.set(", "skin_local")) assertFalse("WidgetSkin.kt only reads the skin: $w", w in t)
    }

    @Test fun widgetsOnlyReadTheSkin() {
        val dir = listOf(File("src/main/java/com/hobbies/tracker/widget"), File("app/src/main/java/com/hobbies/tracker/widget")).first { it.exists() }
        dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val t = f.readText()
            assertFalse("${f.name} never changes the skin", "Skins.set(" in t || ".edit()" in t && "Skins.FILE" in t)
        }
    }

    @Test fun backdropsArePublicSkinArtAndNoBiggerThanTheOldGradient() {
        val assets = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
        for (skin in Skin.NEW) {
            val a = WidgetSkin.sceneAsset(skin)
            assertNotNull(a)
            assertTrue("$a ships in the public app assets", assets.resolve(a!!).isFile)
            assertTrue("$a is skin art", a.startsWith("skins/") && !a.contains("my_") && !a.contains("media_"))
        }
        assertNull(WidgetSkin.sceneAsset(Skin.CLASSIC))
        // Each widget asks for the backdrop at the old gradient's sizes (120 × 240 by default, 240 × 60 for the streak bar),
        // so no update sends more picture bytes than before (WidgetPayload.CAP_BYTES).
        val dir = listOf(File("src/main/java/com/hobbies/tracker/widget"), File("app/src/main/java/com/hobbies/tracker/widget")).first { it.exists() }
        val calls = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f -> f.readLines().filter { "WidgetSkin.backdrop(" in it }.map { f.name to it.trim() } }.toList()
        // Exactly these calls: the default (120 x 240) in the big, Now and compact list widgets, and 240 x 60 for the streak
        // bar and the other compact widgets (D955, one shared call).
        assertEquals(listOf("CompactWidgets.kt", "CompactWidgets.kt", "HobbyWidget.kt", "MoreWidgets.kt", "MoreWidgets.kt"), calls.map { it.first }.sorted())
        assertEquals(3, calls.count { it.second.contains("WidgetSkin.backdrop(c, pal, part)") })
        assertEquals(2, calls.count { it.second.contains("WidgetSkin.backdrop(c, pal, part, 240, 60)") })
    }
}
