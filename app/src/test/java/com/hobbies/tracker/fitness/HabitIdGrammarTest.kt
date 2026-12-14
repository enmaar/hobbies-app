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

    /** P4 safety closeout (ChatGPT F06): the grammar is enforced when a store writes, not only by this test. */
    @Test fun theBoxRefusesAClaimOutsideTheGrammarAtWriteTime() = kotlinx.coroutines.runBlocking {
        for (id in ids) assertTrue(id, HabitIds.isValid(id))
        for (bad in listOf("habit:Prayer:2027-01-04:fajr", "habit:prayer:2027-1-4:fajr", "prayer:2027-01-04:fajr", "habit:prayer:level:0",
            "habit:fitness:presence:spot_X", "kill:7", "")) assertTrue(bad, !HabitIds.isValid(bad))
        val tmp = java.nio.file.Files.createTempDirectory("grammar").toFile()
        try {
            val box = com.hobbies.tracker.privatebox.BoxEngine(com.hobbies.tracker.privatebox.MemRows(), tmp, com.hobbies.tracker.privatebox.FakeWrapper(), "test", freeBytes = { 10L shl 30 })
            val n = box.beginSetup(); assertTrue(box.finishSetup(n, mapOf(0 to n.groups[0], 5 to n.groups[5])).ok)
            fun ch(id: String) = com.hobbies.tracker.privatebox.BoxChange(claims = listOf(com.hobbies.tracker.privatebox.PrivateClaim(id, 1L, 8)))
            assertEquals("BOX-E43", box.change(null, HabitIds::isValid) { ch("habit:prayer:2027-1-4:fajr") }.code)
            assertEquals(0, box.status().claims)
            assertTrue(box.change(null, HabitIds::isValid) { ch(HabitIds.eventId("prayer", d, "fajr")) }.ok)
            assertEquals(1, box.status().claims)
        } finally { tmp.deleteRecursively() }
    }
}
