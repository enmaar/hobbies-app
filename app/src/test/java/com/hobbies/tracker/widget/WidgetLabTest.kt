package com.hobbies.tracker.widget

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.rpg.DayWins
import com.hobbies.tracker.ui.screens.SettingsRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P7-07: the four looks, which widget offers which, the payload cap, the shared wording table and the Hobbies Test-only fences. */
class WidgetLabTest {
    private fun item(type: MediaType, moment: Moment, f: (Item) -> Item = { it }) = f(Item(title = "T", type = type, moment = moment))

    @Test fun looksFallBackAndCycle() {
        assertEquals(WidgetStyle.COZY, WidgetStyle.DEFAULT)
        assertEquals(WidgetStyle.COZY, WidgetStyle.of(null))
        assertEquals(WidgetStyle.COZY, WidgetStyle.of("a-newer-look"))
        WidgetStyle.entries.forEach { assertEquals(it, WidgetStyle.of(it.key)) }
        assertEquals(WidgetStyle.entries.size, WidgetStyle.entries.map { it.key }.toSet().size)
        // Four "next" steps go round once and come back.
        var s = WidgetStyle.COZY
        val seen = mutableListOf<WidgetStyle>()
        repeat(4) { s = WidgetStyle.next(s); seen += s }
        assertEquals(WidgetStyle.COZY, s)
        assertEquals(WidgetStyle.entries.toSet(), seen.toSet())
        assertTrue(WidgetStyle.MINIMAL.bitmaps.isEmpty())
    }

    @Test fun payloadCap() {
        assertTrue(WidgetPayload.fits(0))
        assertTrue(WidgetPayload.fits(WidgetPayload.CAP_BYTES.toLong()))
        assertFalse(WidgetPayload.fits(WidgetPayload.CAP_BYTES + 1L))
        assertFalse(WidgetPayload.fits(-1))
        // The pictures each look draws (Art.background 120×240, cover 150×225, blur 48×72, scrim 20×120) fit with room to spare,
        // and so does the hero scene (432×240): well under Android's ~1 MB update limit.
        val b = WidgetPayload::bytes
        assertTrue(WidgetPayload.fits((b(120, 240) + b(150, 225)).toLong()))
        assertTrue(WidgetPayload.fits((b(120, 240) + b(48, 72) + b(150, 225)).toLong()))
        assertTrue(WidgetPayload.fits((b(150, 225) + b(20, 120)).toLong()))
        assertTrue(WidgetPayload.fits(b(432, 240).toLong()))
        // A full-size cover per size would not: that is what the cap catches (flat fallback).
        assertFalse(WidgetPayload.fits(b(600, 900).toLong()))
    }

    @Test fun progressWording() {
        assertEquals("12 of 40 chapters", WidgetWording.progress(item(MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 12, totalChapters = 40) }))
        assertEquals("1 of 1 chapter", WidgetWording.progress(item(MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 1, totalChapters = 1) }))
        assertEquals("Chapter 12", WidgetWording.progress(item(MediaType.AUDIOBOOK, Moment.CAR) { it.copy(chapter = 12) }))
        assertEquals("Not started", WidgetWording.progress(item(MediaType.EBOOK, Moment.KOBO)))
        assertEquals("34% read", WidgetWording.progress(item(MediaType.EBOOK, Moment.KOBO) { it.copy(percent = 34) }))
        assertEquals("12 h played", WidgetWording.progress(item(MediaType.GAME, Moment.DECK) { it.copy(hoursPlayed = 12.0) }))
        // D463: a game keeps its completion percent (as the old notification text did).
        assertEquals("12 h played · 40%", WidgetWording.progress(item(MediaType.GAME, Moment.DECK) { it.copy(hoursPlayed = 12.0, percent = 40) }))
        assertEquals("1.5 h played", WidgetWording.progress(item(MediaType.GAME, Moment.DECK) { it.copy(hoursPlayed = 1.5) }))
        assertEquals("40 min played", WidgetWording.progress(item(MediaType.GAME, Moment.DECK) { it.copy(hoursPlayed = 40 / 60.0) }))
        assertEquals("S2 · Episode 5 of 12", WidgetWording.progress(item(MediaType.ANIME, Moment.BEDTIME) { it.copy(season = 2, episode = 5, seasonEpisodes = "12,12") }))
        assertEquals("S1 · Episode 3", WidgetWording.progress(item(MediaType.SERIES, Moment.BEDTIME) { it.copy(episode = 3) }))
    }

    @Test fun measuredAndEstimatedAreLabelled() {
        // A stored figure is shown as it is; an estimate always says so, and is never more precise than it is.
        assertEquals("3 h 10 min left", WidgetWording.left(item(MediaType.AUDIOBOOK, Moment.CAR) { it.copy(minutesLeft = 190) }))
        assertEquals("about 3 h left (estimated)", WidgetWording.left(item(MediaType.AUDIOBOOK, Moment.CAR) { it.copy(chapter = 4, totalChapters = 10) }))
        assertEquals("about 20 min left (estimated)", WidgetWording.left(item(MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 37, totalChapters = 40) }))
        assertNull(WidgetWording.left(item(MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 40, totalChapters = 40) }))
        assertNull(WidgetWording.left(item(MediaType.GAME, Moment.DECK) { it.copy(hoursPlayed = 3.0) }))
        assertNull(WidgetWording.left(item(MediaType.MANGA, Moment.QUICK) { it.copy(chapter = 3) }))
        assertEquals("measured by Steam", WidgetWording.source(item(MediaType.GAME, Moment.DECK) { it.copy(linkSource = "steam") }))
        assertNull(WidgetWording.source(item(MediaType.GAME, Moment.DECK)))
        assertEquals("1.5 h", WidgetWording.rounded(75))
        assertEquals("2 h", WidgetWording.rounded(119))
        assertEquals("5 min", WidgetWording.rounded(1))
    }

    @Test fun streakTierAndUnknownVersion() {
        assertEquals("🔥 0 days", WidgetWording.streak(DayWins.tier(0)))
        assertEquals("🔥 1 day", WidgetWording.streak(DayWins.tier(1)))
        assertEquals("🔥 3 days · 🥉 Bronze", WidgetWording.streak(DayWins.tier(3)))
        assertEquals("🔥 9 days · 🥈 Silver", WidgetWording.streak(DayWins.tier(9)))
        assertEquals("🔥 30 days · 🥇 Gold", WidgetWording.streak(DayWins.tier(30)))
        // I12: a tier from newer rules is shown as the plain day count, never a wrong badge.
        assertEquals("🔥 40 days", WidgetWording.streak(DayWins.StreakTier(DayWins.Tier.GOLD, 40, DayWins.RULE_VERSION + 1)))
    }

    @Test fun noPlusOnTheCarPickWhileDriving() {
        // D461: hidden only for the car while driving; the car keeps its +1 when not driving.
        assertFalse(WidgetLooks.showPlus(Moment.CAR, driving = true))
        assertTrue(WidgetLooks.showPlus(Moment.CAR, driving = false))
        Moment.entries.filter { it != Moment.CAR }.forEach { assertTrue(WidgetLooks.showPlus(it, driving = true)) }
    }

    @Test fun looksPerWidgetAndEffectiveLook() {
        // D283: Cozy dark is the default of every widget and first in every picker; D462: Now has all four.
        WidgetKind.entries.forEach { assertEquals(WidgetStyle.COZY, it.looks.first()) }
        assertEquals(WidgetStyle.entries.toList(), WidgetKind.NOW.looks)
        listOf(WidgetKind.MOMENT, WidgetKind.ALL, WidgetKind.STREAK).forEach { assertFalse(WidgetStyle.COVER in it.looks) }
        assertEquals(WidgetKind.entries.size, WidgetKind.entries.map { it.key }.toSet().size)
        assertEquals(WidgetKind.NOW, WidgetKind.of("now")); assertNull(WidgetKind.of("nope"))
        // A look the widget doesn't offer draws the default (never stored by the pickers either).
        assertEquals(WidgetStyle.COZY, WidgetStyle.effective(WidgetStyle.COVER, WidgetKind.MOMENT, 0))
        // Over the cap an opt-in look draws the flat card; Cozy dark is never changed; Minimal stays Minimal.
        val cap = WidgetPayload.CAP_BYTES.toLong()
        assertEquals(WidgetStyle.GLASS, WidgetStyle.effective(WidgetStyle.GLASS, WidgetKind.NOW, cap))
        assertEquals(WidgetStyle.MINIMAL, WidgetStyle.effective(WidgetStyle.GLASS, WidgetKind.NOW, cap + 1))
        assertEquals(WidgetStyle.MINIMAL, WidgetStyle.effective(WidgetStyle.COVER, WidgetKind.NOW, cap + 1))
        assertEquals(WidgetStyle.COZY, WidgetStyle.effective(WidgetStyle.COZY, WidgetKind.NOW, cap * 3))
        assertEquals(WidgetStyle.MINIMAL, WidgetStyle.effective(WidgetStyle.MINIMAL, WidgetKind.ALL, 0))
        assertEquals(WidgetStyle.MINIMAL, WidgetStyle.effective(WidgetStyle.COVER, WidgetKind.NOW, 1000, cap = 999))
        WidgetStyle.entries.forEach { assertTrue(it.blurb.isNotBlank()) }
        // Review F1/F2: Glass on "All moments" sends the same pictures as Cozy (gradient + 5 rows of cover and blur, about
        // 860 KB): it must not fall back while Cozy draws them; something bigger than Cozy over the cap still does.
        val five = 115_200L + 5 * (135_000L + 13_824L)
        assertEquals(WidgetStyle.GLASS, WidgetStyle.effective(WidgetStyle.GLASS, WidgetKind.ALL, five, cozyBytes = five))
        assertEquals(WidgetStyle.MINIMAL, WidgetStyle.effective(WidgetStyle.GLASS, WidgetKind.ALL, five + 1, cozyBytes = five))
        assertEquals(WidgetStyle.MINIMAL, WidgetStyle.effective(WidgetStyle.GLASS, WidgetKind.ALL, five))
    }

    @Test fun progressLineKeepsTheTimeLeft() {
        // Review F1/F2: the rows, tiles and the car notification keep the time left the old short text showed.
        assertEquals("4 of 10 chapters · 2 h 5 min left", WidgetWording.line(item(MediaType.AUDIOBOOK, Moment.CAR) { it.copy(chapter = 4, totalChapters = 10, minutesLeft = 125) }))
        assertEquals("42% read · 1 h left", WidgetWording.line(item(MediaType.EBOOK, Moment.KOBO) { it.copy(percent = 42, minutesLeft = 60) }))
        assertEquals("4 of 10 chapters · about 3 h left (estimated)", WidgetWording.line(item(MediaType.AUDIOBOOK, Moment.CAR) { it.copy(chapter = 4, totalChapters = 10) }))
        assertEquals("12 h played · 40%", WidgetWording.line(item(MediaType.GAME, Moment.DECK) { it.copy(hoursPlayed = 12.0, percent = 40) }))
        // The widgets and the car / drive notifications use this one line (D463).
        val root = listOf(File("src"), File("app/src")).first { it.isDirectory }
        val notifier = File(root, "main/java/com/hobbies/tracker/system/Notifier.kt").readText()
        assertFalse(notifier.contains("Progress.main("))
        assertTrue(notifier.contains("WidgetWording.line(item)"))
    }

    @Test fun tierBadge() {
        assertNull(WidgetWording.tierBadge(DayWins.tier(2)))
        assertEquals("🥈 Silver", WidgetWording.tierBadge(DayWins.tier(9)))
        assertNull(WidgetWording.tierBadge(DayWins.StreakTier(DayWins.Tier.GOLD, 40, DayWins.RULE_VERSION + 1)))
    }

    @Test fun widgetsAreDeclaredAndLabIsHobbiesTestOnly() {
        assertEquals("widgetlab", SettingsRoutes.pageKey("widgetlab", isTest = true, workshopOn = true))
        assertNull(SettingsRoutes.pageKey("widgetlab", isTest = false, workshopOn = true))
        assertFalse(SettingsRoutes.allowedRoute("settings/widgetlab", isTest = false, workshopOn = true))
        val root = listOf(File("src"), File("app/src")).first { it.isDirectory }
        val main = File(root, "main/AndroidManifest.xml").readText()
        val debug = File(root, "debug/AndroidManifest.xml").readText()
        // The proof's lab widgets are gone: the lab now hosts the real widgets. Seven real widgets (the hero scene new), plus
        // the five compact ones (D955).
        assertFalse(main.contains("LabWidgetReceiver") || debug.contains("LabWidgetReceiver"))
        assertEquals(12, Regex("""widget\.[A-Za-z]+WidgetReceiver""").findAll(main).count())
        listOf("NowStrip", "QuickPlus", "MomentsList", "StreakMini", "HeroMini").forEach { assertTrue(it, main.contains(".widget.${it}WidgetReceiver")) }
        assertTrue(main.contains(".widget.HeroSceneWidgetReceiver") && main.contains(".widget.WidgetLookActivity"))
        // The widgets with looks open the look picker (optional when added on Android 12+, and again from their settings).
        listOf("now", "hobby", "streak").forEach { n ->
            val x = File(root, "main/res/xml/${n}_widget_info.xml").readText()
            assertTrue(n, x.contains("WidgetLookActivity") && x.contains("reconfigurable|configuration_optional"))
        }
        // The look key is per widget (Glance state), never a Settings or backup field (D282).
        val settings = File(root, "main/java/com/hobbies/tracker/data/Prefs.kt").readText()
        assertFalse(settings.contains("widgetLook"))
    }

    @Test fun wordingReadsNoPrivateData() {
        // Rule 16 / design §3: no story text, generation or network in the lab widgets. (Private habits and the private box
        // are kept out of all widget code by scripts/check-private-boundary.sh, which runs in CI.)
        val root = listOf(File("src"), File("app/src")).first { it.isDirectory }
        listOf("WidgetWording.kt", "WidgetLooks.kt", "WidgetStyles.kt", "HeroSceneWidget.kt", "WidgetLookActivity.kt", "MoreWidgets.kt", "HobbyWidget.kt").forEach { f ->
            val text = File(root, "main/java/com/hobbies/tracker/widget/$f").readText()
            listOf("tracker.story", "tracker.generation", "tracker.net", "tracker.cloud", "tracker.sync").forEach {
                assertFalse("$f must not use $it", text.contains(it))
            }
        }
    }
}
