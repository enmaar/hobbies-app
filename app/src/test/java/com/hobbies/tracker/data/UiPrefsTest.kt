package com.hobbies.tracker.data

import com.hobbies.tracker.ui.fx.CelebrationStyle
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.fx.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import org.junit.Test

/** B12: the appearance preferences: defaults, tolerant reading, fixed spelling, reset and motion rules. */
class UiPrefsTest {
    @Test fun theDefaultLookIsTheB11LookAndIsWrittenAsAnEmptyObject() {
        val d = UiPrefs()
        assertEquals(CardDensity.NORMAL, d.cardDensity)
        assertEquals(TextSize.DEFAULT, d.text)
        assertTrue(d.covers)
        assertEquals(MotionPref.FULL, d.motionPref)
        assertEquals(HoloPref.FULL, d.holoPref)
        assertEquals(AccentChoice.VIOLET, d.accentChoice)
        assertEquals(StartTab.HOME, d.start)
        assertEquals(0xFFA78BFA, d.accentChoice.argb)
        assertTrue(d.isDefaultLook)
        assertEquals("{}", UiPrefs.encode(d))
        assertEquals(1f, d.text.scale)
    }

    @Test fun missingOrBrokenTextGivesTheDefaults() {
        assertEquals(UiPrefs(), UiPrefs.decode(null))
        assertEquals(UiPrefs(), UiPrefs.decode(""))
        assertEquals(UiPrefs(), UiPrefs.decode("not json"))
        assertEquals(UiPrefs(), UiPrefs.decode("[1,2]"))
    }

    @Test fun namesFromANewerAppFallBackWithoutLosingTheRest() {
        val p = UiPrefs.decode("""{"density":"HUGE","accent":"ROSE","covers":false,"futureField":7}""")
        assertEquals(CardDensity.NORMAL, p.cardDensity)
        assertEquals(AccentChoice.ROSE, p.accentChoice)
        assertFalse(p.covers)
        assertEquals("""{"covers":false,"accent":"ROSE"}""", UiPrefs.encode(p))
    }

    @Test fun everyChoiceSurvivesTheRoundTripInAFixedSpelling() {
        for (d in CardDensity.entries) for (t in TextSize.entries) for (m in MotionPref.entries) {
            val p = UiPrefs(density = d.name, textSize = t.name, motion = m.name, holo = HoloPref.SOFT.name, accent = AccentChoice.TEAL.name, startTab = StartTab.HERO.name, covers = false)
            val text = UiPrefs.encode(p)
            assertEquals(p, UiPrefs.decode(text))
            assertEquals(text, UiPrefs.encode(UiPrefs.decode(text)))
            assertEquals(p, UiPrefs.fromJson(UiPrefs.toJson(p)))
        }
    }

    @Test fun resetPutsBackTheDefaultLook() {
        val p = UiPrefs(density = "COMPACT", textSize = "LARGEST", covers = false, motion = "OFF", holo = "OFF", accent = "AMBER", startTab = "STATS")
        assertFalse(p.isDefaultLook)
        assertTrue(p.resetLook().isDefaultLook)
        assertEquals("{}", UiPrefs.encode(p.resetLook()))
    }

    @Test fun nonObjectsAreNotReadAsALook() {
        assertNull(UiPrefs.fromJson(null))
        assertNull(UiPrefs.fromJson(kotlinx.serialization.json.JsonPrimitive("x")))
    }

    @Test fun motionChoiceOnlyMakesTheAppCalmer() {
        // Full keeps the situation; Reduced turns Full into Calm; Off stops everything; never livelier than the situation.
        assertEquals(MotionLevel.FULL, Motion.withPref(MotionLevel.FULL, MotionPref.FULL))
        assertEquals(MotionLevel.CALM, Motion.withPref(MotionLevel.FULL, MotionPref.REDUCED))
        assertEquals(MotionLevel.OFF, Motion.withPref(MotionLevel.FULL, MotionPref.OFF))
        assertEquals(MotionLevel.CALM, Motion.withPref(MotionLevel.CALM, MotionPref.FULL))
        assertEquals(MotionLevel.CALM, Motion.withPref(MotionLevel.CALM, MotionPref.REDUCED))
        assertEquals(MotionLevel.OFF, Motion.withPref(MotionLevel.OFF, MotionPref.FULL))
        assertEquals(MotionLevel.OFF, Motion.withPref(MotionLevel.OFF, MotionPref.REDUCED))
    }

    @Test fun everyAccentPassesAaOnEverySurface() {
        fun lum(c: Long): Double {
            fun ch(v: Long): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
            return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
        }
        fun ratio(a: Long, b: Long): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }
        for (a in AccentChoice.entries) for (bg in listOf(0xFF0D0A12, 0xFF17121F, 0xFF211A2C)) {
            assertTrue("${a.name} on ${bg.toString(16)}", ratio(a.argb, bg) >= 4.5)
            // Dark text on an accent button.
            assertTrue("dark on ${a.name}", ratio(0xFF0D0A12, a.argb) >= 4.5)
        }
    }

    @Test fun theLookSyncsAsOneTopLevelFieldPerChoice() {
        val p = UiPrefs(density = "LARGE", accent = "MOON", startTab = "LIBRARY", homeOrder = "PINNED", hidden = listOf("DECK"))
        val row = com.hobbies.tracker.cloud.AndroidLocalSave.prefsJson(Settings(ui = p))
        assertEquals(null, row["ui"]) // no nested object: it would merge as one field
        assertEquals(p.normalized(), UiPrefs.fromSyncFields(row, UiPrefs()))
        assertEquals(JsonPrimitive("LARGE"), row["ui.density"])
        assertEquals(JsonPrimitive(true), row["ui.hidden.DECK"])
        assertEquals(JsonPrimitive(false), row["ui.hidden.CAR"])
        // Defaults are written as values too, so putting a choice back to its default is a change sync sends.
        val def = com.hobbies.tracker.cloud.AndroidLocalSave.prefsJson(Settings())
        assertEquals(JsonPrimitive("NORMAL"), def["ui.density"])
        assertEquals(11 + Moment.entries.size, def.keys.count { it.startsWith("ui.") }) // B22 added ui.smartWhatNow, P4-03 ui.momentOn.KOBO
        assertEquals(JsonPrimitive(false), def["ui.momentOn.KOBO"]) // P4-03 (D100): off by default, sent as a value
        // The other synced settings are still there, unchanged.
        assertEquals(2, (row["dailyGoal"] as JsonPrimitive).content.toInt())
    }

    @Test fun incomingFieldsChangeOnlyWhatTheyName() {
        val cur = UiPrefs(density = "COMPACT", accent = "ROSE", hidden = listOf("KOBO"))
        // Only the accent arrives: the density and the hidden Kobo stay.
        val a = UiPrefs.fromSyncFields(JsonObject(mapOf("ui.accent" to JsonPrimitive("TEAL"), "dailyGoal" to JsonPrimitive(3))), cur)
        assertEquals(listOf("COMPACT", "TEAL", "KOBO"), listOf(a.density, a.accent, a.hidden.single()))
        // One moment shown again, another hidden: per-moment fields.
        val b = UiPrefs.fromSyncFields(JsonObject(mapOf("ui.hidden.KOBO" to JsonPrimitive(false), "ui.hidden.DECK" to JsonPrimitive(true))), cur)
        assertEquals(listOf("DECK"), b.hidden)
        // A reset to the default value arrives as a value and is applied.
        assertEquals("NORMAL", UiPrefs.fromSyncFields(JsonObject(mapOf("ui.density" to JsonPrimitive("NORMAL"))), cur).density)
        // A profile from before B12 (no ui fields): the phone keeps its look.
        assertEquals(cur.normalized(), UiPrefs.fromSyncFields(JsonObject(mapOf("dailyGoal" to JsonPrimitive(2))), cur))
        // The nested object of test builds 146–152 is still understood when nothing newer is there.
        assertEquals("LARGE", UiPrefs.fromSyncFields(JsonObject(mapOf("ui" to UiPrefs.toJson(UiPrefs(density = "LARGE")))), cur).density)
        // Hiding all six never happens: Home keeps at least one moment.
        val all = JsonObject(Moment.entries.associate { "ui.hidden.${it.name}" to JsonPrimitive(true) })
        assertTrue(UiPrefs.fromSyncFields(all, UiPrefs()).hiddenMoments.isEmpty())
    }

    @Test fun bigMomentsAreCalmUnderEveryRestriction() {
        // Night or driving: nothing pops up whatever the choice (the reward is already saved; it shows later).
        for (p in MotionPref.entries) assertEquals(CelebrationStyle.WAIT, Motion.celebration(MotionLevel.CALM, p))
        // Android's "Remove animations": a still card, never the full-screen moment or its fanfare.
        for (p in MotionPref.entries) assertEquals(CelebrationStyle.QUIET, Motion.celebration(MotionLevel.OFF, p))
        // Motion Reduced or Off in Appearance: the still card too.
        assertEquals(CelebrationStyle.QUIET, Motion.celebration(MotionLevel.FULL, MotionPref.REDUCED))
        assertEquals(CelebrationStyle.QUIET, Motion.celebration(MotionLevel.FULL, MotionPref.OFF))
        // Only Full + a lively moment gets the full-screen celebration.
        assertEquals(CelebrationStyle.FULL, Motion.celebration(MotionLevel.FULL, MotionPref.FULL))
        // The level every screen gets (shine, confetti, pulses) is FULL only in that same case.
        for (sit in MotionLevel.entries) for (p in MotionPref.entries)
            assertEquals(Motion.celebration(sit, p) == CelebrationStyle.FULL, Motion.withPref(sit, p) == MotionLevel.FULL)
    }

    @Test fun nightAndDrivingWinOverRemoveAnimations() {
        // B12-C01: with Android's "Remove animations" on, the situation level is OFF even at night or while driving.
        // Night and driving must still mean "wait", for every Appearance choice and every situation level.
        for (sit in MotionLevel.entries) for (p in MotionPref.entries)
            assertEquals("$sit $p", CelebrationStyle.WAIT, Motion.celebration(sit, p, nightOrDriving = true))
        // In the daytime, not driving, "Remove animations" keeps the still card (unchanged quiet behaviour).
        for (p in MotionPref.entries) assertEquals(CelebrationStyle.QUIET, Motion.celebration(MotionLevel.OFF, p, nightOrDriving = false))
        assertEquals(CelebrationStyle.QUIET, Motion.celebration(MotionLevel.FULL, MotionPref.REDUCED, nightOrDriving = false))
        assertEquals(CelebrationStyle.FULL, Motion.celebration(MotionLevel.FULL, MotionPref.FULL, nightOrDriving = false))
    }
}
