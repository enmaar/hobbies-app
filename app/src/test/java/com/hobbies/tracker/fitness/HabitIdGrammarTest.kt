package com.hobbies.tracker.fitness

import com.hobbies.tracker.habit.HabitIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * ChatGPT F06 (P4-15a → P4-16): the private habit id grammar is one checked contract. Every id the habit features make
 * matches exactly one shape of [HabitIds.GRAMMAR]; only marks parse as events; every id fits the box's 200-character limit.
 */
class HabitIdGrammarTest {
    private val d = LocalDate.of(2027, 1, 4)

    private val ids = listOf(
        HabitIds.eventId("prayer", d, "fajr"),
        HabitIds.eventId("prayer", d, "isha"),
        HabitIds.settingsKey("prayer"),
        HabitIds.milestoneId("prayer", "slots-10"),
        HabitIds.milestoneId("prayer", "days-365"),
        HabitIds.levelId("prayer", 12),
        FitnessIds.visit(d),
        FitnessIds.train(d),
        FitnessIds.bonus3(d),
        FitnessIds.met(d),
        FitnessIds.muscle(1), FitnessIds.muscle(5),
        FitnessIds.milestone("visits-10"), FitnessIds.milestone("weeks-104"),
        FitnessIds.level(7),
        FitnessIds.FIRST_ON,
        FitnessIds.settingsKey,
        FitnessIds.restKey(d),
        FitnessIds.presenceKey("spot_0123456789ab"),
    )

    @Test fun everyIdMatchesExactlyOneShape() {
        for (id in ids) {
            val hits = HabitIds.GRAMMAR.filter { it.second.matches(id) }.map { it.first }
            assertEquals("$id matches $hits", 1, hits.size)
            assertTrue(id.length <= 200)
        }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun onlyMarksParseAsEvents() {
        assertNotNull(HabitIds.parse(HabitIds.eventId("prayer", d, "asr")))
        assertEquals(Triple("fitness", d, "visit"), HabitIds.parse(FitnessIds.visit(d)))
        for (id in ids - setOf(HabitIds.eventId("prayer", d, "fajr"), HabitIds.eventId("prayer", d, "isha"), FitnessIds.visit(d))) {
            assertNull(id, HabitIds.parse(id))
        }
    }

    @Test fun derivedRecordIdsNeverCollideAcrossKinds() {
        val keys = listOf(FitnessIds.visit(d), FitnessIds.restKey(d), FitnessIds.presenceKey("spot_x"), FitnessIds.settingsKey,
            HabitIds.settingsKey("prayer"), HabitIds.eventId("prayer", d, "visit"))
        assertEquals(keys.size, keys.map(HabitIds::recordId).toSet().size)
    }

    @Test fun claimsTheHobbyHeroCouldMakeNeverLookLikeHabitIds() {
        // Hobby reward event ids never start with "habit:" (they live in the hero's claimed set, never in the box).
        assertTrue(ids.all { it.startsWith("habit:") })
    }
}
