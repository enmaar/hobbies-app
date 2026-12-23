package com.hobbies.tracker.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.data.UiPrefs
import com.hobbies.tracker.ui.components.Status
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Phase 8 F1 (D810-D812, D816): the skins.
 *  - The current look (the real app until the owner's P1 gate) is exactly the look before F1: every color, the Lora
 *    headings, the B11 corners.
 *  - The real app can never leave the current look; Hobbies Test can switch.
 *  - The three new skins carry the S0-A values and pass the contrast pairs S0-A promises.
 *  - The skin is remembered on this phone only: not in the appearance settings, sync, the Hobbies backup or a save
 *    format, and not in Android's own backup or device transfer.
 */
class SkinsTest {
    @After fun back() = Skins.show(Skin.CLASSIC)

    private fun hex(c: Color): String = "%08X".format(c.value.shr(32).toLong() and 0xFFFFFFFFL)

    @Test fun currentLookIsExactlyTheLookBeforeF1() {
        Skins.show(Skin.CLASSIC)
        val expect = mapOf(
            "Bg" to C.Bg, "Surface" to C.Surface, "Surface2" to C.Surface2, "Sheet" to C.Sheet, "Line" to C.Line,
            "Outline" to C.Outline, "Text" to C.Text, "Muted" to C.Muted, "Faint" to C.Faint, "Apricot" to C.Apricot,
            "Amber" to C.Amber, "Rose" to C.Rose,
        ).mapValues { hex(it.value) }
        assertEquals(
            mapOf(
                "Bg" to "FF100E19", "Surface" to "FF151120", "Surface2" to "FF241C32", "Sheet" to "FF2D233D", "Line" to "FF41334F",
                "Outline" to "FF9A8CAD", "Text" to "FFFFF6E9", "Muted" to "FFD0C6DC", "Faint" to "FFB3A8C2", "Apricot" to "FFFFD39A",
                "Amber" to "FFFFB454", "Rose" to "FFFF7AB6",
            ),
            expect,
        )
        // The values the screens drew as fixed colors before F1 (now roles), unchanged in the current look.
        val roles = mapOf(
            "OnPrimary" to C.OnPrimary, "Hp" to C.Hp, "Track" to C.Track, "Success" to C.Success, "Error" to C.Error,
            "Done" to C.Done, "Reached" to C.Reached, "Saved" to C.Saved, "Care" to C.Care, "HomeHp" to C.HomeHp,
            "ArtBack" to C.ArtBack, "ArtGlow" to C.ArtGlow, "DoneCard" to C.DoneCard, "Locked" to C.Locked,
            "Overlay" to C.Overlay, "Deep" to C.Deep, "TrackSoft" to C.TrackSoft, "TrackStrong" to C.TrackStrong,
        ).mapValues { hex(it.value) }
        assertEquals(
            mapOf(
                "OnPrimary" to "FF100E19", "Hp" to "FFFF5A7A", "Track" to "1FFFFFFF", "Success" to "FF9BE38B", "Error" to "FFFF6B6B",
                "Done" to "FF7BE495", "Reached" to "FF85DEB5", "Saved" to "FF7EE0A1", "Care" to "FFFF8A9A", "HomeHp" to "FFFF8589",
                "ArtBack" to "FF1B1430", "ArtGlow" to "FF4A3F55", "DoneCard" to "FF2A2036", "Locked" to "FF0F0B15",
                "Overlay" to "FF10131C", "Deep" to "FF0D0A12", "TrackSoft" to "14FFFFFF", "TrackStrong" to "33FFFFFF",
            ),
            roles,
        )
        // Pop-up scrims built from a role keep their exact old alpha.
        assertEquals("EE10131C", hex(C.Overlay.copy(alpha = 0xEE / 255f)))
        assertEquals("E610131C", hex(C.Overlay.copy(alpha = 0xE6 / 255f)))
        assertEquals("F210131C", hex(C.Overlay.copy(alpha = 0xF2 / 255f)))
        assertEquals("CC100E19", hex(C.Bg.copy(alpha = 0.8f)))
        // The accent choice still drives the main color.
        C.setAccent(Color(0xFF8EC9FF))
        assertEquals("FF8EC9FF", hex(C.Violet))
        assertEquals("FF8EC9FF", hex(C.Selection))
        C.setAccent(C.DefaultAccent)
        assertEquals("FFCE9AF5", hex(C.Violet))
        // Corners and type.
        assertEquals(listOf(20.dp, 14.dp, 12.dp), listOf(Radius.card, Radius.inner, Radius.chip))
        assertEquals(SkinFontFiles.lora, W1.serif)
        assertNull("system sans for titles", W1.focusTitle.fontFamily)
        assertNull("no S0-A ramp in the current look", SkinType.current)
        assertEquals("FF9BE38B", hex(Status.OK.color))
    }

    @Test fun theRealAppNeverLeavesTheCurrentLook() {
        for (stored in listOf("ARENA", "ORBIT", "ARCHIPELAGO", "CLASSIC", "junk", null)) {
            assertEquals(Skin.CLASSIC, Skins.resolve(stored, canSwitch = false))
        }
        assertEquals(Skin.ARENA, Skins.resolve("ARENA", canSwitch = true))
        assertEquals(Skin.ARCHIPELAGO, Skins.resolve("ARCHIPELAGO", canSwitch = true))
        assertEquals(Skin.ORBIT, Skins.resolve("ORBIT", canSwitch = true))
        assertEquals(Skin.CLASSIC, Skins.resolve("junk", canSwitch = true))
        assertEquals(Skin.CLASSIC, Skins.resolve(null, canSwitch = true))
        // The switch on the Look page and the hook exist only in Hobbies Test.
        val look = src("ui/screens/SettingsLook.kt")
        assertTrue(look.contains("if (com.hobbies.tracker.ui.theme.Skins.canSwitch) item { LookSkin() }"))
        assertTrue(src("ui/theme/Skins.kt").contains("val canSwitch: Boolean get() = com.hobbies.tracker.BuildConfig.IS_TEST"))
    }

    @Test fun newSkinsCarryTheS0aSets() {
        Skins.show(Skin.ARENA)
        assertEquals("FF071629", hex(C.Bg)); assertEquals("FFA3DBFF", hex(C.Violet)); assertEquals("FFFF777E", hex(C.Selection))
        assertEquals("FFFF4959", hex(C.Hp)); assertEquals("FF79E5BC", hex(C.Success)); assertEquals("FF79E5BC", hex(C.Done))
        assertEquals(listOf(18.dp, 9.dp, 24.dp), listOf(Radius.card, Radius.inner, Radius.chip))
        assertEquals(SkinFontFiles.montserrat, W1.serif)
        assertEquals(SkinFontFiles.inter, W1.body.fontFamily)
        assertEquals(29f, SkinType.current!!.focus.fontSize.value)
        assertEquals("FF79E5BC", hex(Status.OK.color))
        // The accent choice never mixes into a new skin.
        C.setAccent(Color(0xFF8EC9FF))
        assertEquals("FFA3DBFF", hex(C.Violet))
        C.setAccent(C.DefaultAccent)
        Skins.show(Skin.ARCHIPELAGO)
        assertEquals("FF002228", hex(C.Bg)); assertEquals("FFFFCA55", hex(C.Violet)); assertEquals(28.dp, Radius.card)
        assertEquals(SkinFontFiles.manrope, W1.serif)
        assertEquals(31f, SkinType.current!!.focus.fontSize.value)
        Skins.show(Skin.ORBIT)
        assertEquals("FF090C10", hex(C.Bg)); assertEquals("FFFF902C", hex(C.Violet)); assertEquals(20.dp, Radius.card)
        assertEquals(SkinFontFiles.inter, W1.serif)
        assertEquals(30f, SkinType.current!!.focus.fontSize.value)
        // Arena first: the default of the three (D810).
        assertEquals(Skin.ARENA, Skin.NEW.first())
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = a.compositeOver(b).luminance() + 0.05; val lb = b.luminance() + 0.05
        return if (la > lb) la / lb else lb / la
    }

    @Test fun everyNewSkinPassesItsContrastPairs() {
        for (skin in Skin.NEW) {
            val p = skin.palette
            val planes = listOf(p.bg, p.surface, p.surface2, p.sheet)
            for (plane in planes) {
                for ((name, ink) in listOf("text" to p.text, "muted" to p.muted, "faint" to p.faint, "primary" to p.primary!!,
                    "selection" to p.selection!!, "success" to p.success, "warning" to p.warning, "error" to p.error)) {
                    assertTrue("$skin $name on ${hex(plane)}: ${contrast(ink, plane)}", contrast(ink, plane) >= 4.5)
                }
                assertTrue("$skin outline on ${hex(plane)}", contrast(p.outline, plane) >= 3.0)
            }
            assertTrue("$skin on primary", contrast(p.onPrimary, p.primary!!) >= 4.5)
            assertTrue("$skin on pressed", contrast(p.onPrimary, p.pressed!!) >= 4.5)
            assertTrue("$skin faint on disabled", contrast(p.faint, p.disabled) >= 4.5)
            assertTrue("$skin HP on its track", contrast(p.hp, p.track) >= 3.0)
        }
    }

    @Test fun theSkinStaysOnThisPhoneOnly() {
        // Not a field of the synced and backed-up appearance settings, nor of the app settings.
        listOf(UiPrefs::class.java, Settings::class.java).forEach { k ->
            val fields = k.declaredFields.map { it.name.lowercase() }
            assertFalse("$k has no skin field: $fields", fields.any { "skin" in it })
        }
        // Its own file in shared_prefs, which Android's backup and device transfer never include.
        assertEquals("skin_local", Skins.FILE)
        val extraction = res("data_extraction_rules.xml")
        for (section in listOf("cloud-backup", "device-transfer")) {
            val body = extraction.substringAfter("<$section>").substringBefore("</$section>")
            assertFalse("$section never includes shared_prefs", "sharedpref" in body)
            assertFalse("$section never names the skin file", "skin_local" in body)
            assertFalse("$section includes no whole root", "domain=\"root\"" in body)
        }
        val legacy = res("backup_rules.xml")
        assertFalse("old-style rules never include shared_prefs", "sharedpref" in legacy)
        assertFalse("old-style rules include no whole root", "domain=\"root\"" in legacy)
        // The Hobbies backup, sync, the web look and the save formats never read or write the skin.
        val root = listOf(File("src/main/java/com/hobbies/tracker"), File("app/src/main/java/com/hobbies/tracker")).first { it.exists() }
        root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.parentFile?.name != "theme" && it.parentFile?.name != "screens" }.forEach { f ->
            val t = f.readText()
            assertFalse("${f.name} must not touch the skin store", "skin_local" in t || "Skins.set(" in t)
        }
        // Only the theme and the Hobbies Test switches change it: the Look page and Settings L's Appearance panel (D850),
        // each behind BuildConfig.IS_TEST.
        root.resolve("ui/screens").walkTopDown().filter { it.isFile && "Skins.set(" in it.readText() }.map { it.name }.sorted().toList()
            .let { assertEquals(listOf("MythicStatsSettings.kt", "SettingsLook.kt"), it) }
        root.resolve("ui/screens/MythicStatsSettings.kt").readText().lines().filter { "Skins.set(" in it }
            .forEach { assertTrue("every skin change in Settings L is Hobbies Test only: $it", "IS_TEST" in it) }
    }

    @Test fun noScreenFreezesASkinColor() {
        // Top-level and enum colors read when drawn: a value frozen at start-up would keep the old skin after a switch.
        val ui = listOf(File("src/main/java/com/hobbies/tracker/ui"), File("app/src/main/java/com/hobbies/tracker/ui")).first { it.exists() }
        val frozen = Regex("""^(private |internal )?val [A-Za-z_]+ *(: *Color)? *= *C\.[A-Z]""", RegexOption.MULTILINE)
        // An enum entry that passes a theme color straight to its constructor (not inside a { } that reads it later).
        val enumArg = Regex("""^\s+[A-Z][A-Z0-9_]+\((?:(?!\{).)*\bC\.[A-Z]""", RegexOption.MULTILINE)
        ui.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            assertNull("${f.name}: a skin color frozen at start-up", frozen.find(f.readText())?.value)
            assertNull("${f.name}: a skin color frozen in an enum entry", enumArg.find(f.readText())?.value)
        }
        Skins.show(Skin.ORBIT)
        assertNotEquals("FF9BE38B", hex(Status.OK.color))
        assertEquals(hex(C.Rose), hex(com.hobbies.tracker.ui.screens.SettingsPage.APPEARANCE.tint))
        Skins.show(Skin.CLASSIC)
        assertEquals("FFFF7AB6", hex(com.hobbies.tracker.ui.screens.SettingsPage.APPEARANCE.tint))
    }

    private fun res(name: String) = listOf(File("src/main/res/xml/$name"), File("app/src/main/res/xml/$name")).first { it.exists() }.readText()
    private fun src(rel: String) = listOf(File("src/main/java/com/hobbies/tracker/$rel"), File("app/src/main/java/com/hobbies/tracker/$rel")).first { it.exists() }.readText()
}
