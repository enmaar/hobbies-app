package com.hobbies.tracker.habit

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P4-15 (D161): nothing from private habits or their screens reaches the crash file (it goes online with the status). */
class HabitCrashLogTest {
    @Test fun habitAndPrayerTracesLeaveOnlyAMarker() {
        listOf(
            "java.time.DateTimeException: P415-SECRET 2026-03-10\n\tat com.hobbies.tracker.prayer.PrayerHabit.plan(PrayerHabit.kt:1)",
            "java.lang.IllegalStateException: P415-SECRET\n\tat com.hobbies.tracker.habit.BoxHabitStore.mark(BoxHabitStore.kt:1)",
            "java.lang.IllegalStateException: P415-SECRET\n\tat com.hobbies.tracker.ui.screens.HabitsKt\$PrayerDayCard\$1.invoke(Habits.kt:1)",
            "java.lang.IllegalStateException: P415-SECRET\n\tat com.hobbies.tracker.ui.screens.PrayerSetupKt.PrayerCard(PrayerSetup.kt:1)",
        ).forEach { trace ->
            val t = com.hobbies.tracker.system.CrashLog.entryText("2026 · v1", "hero screen", trace)
            assertFalse(t, t.contains("P415-SECRET")); assertFalse(t.contains("2026-03-10"))
            assertTrue(t.contains("BOX-CRASH"))
        }
        assertFalse(com.hobbies.tracker.system.CrashLog.entryText("2026 · v1", "prayer", "P415-SECRET").contains("P415-SECRET"))
        assertTrue(com.hobbies.tracker.system.CrashLog.entryText("2026 · v1", "home", "at com.hobbies.tracker.ui.Home").contains("ui.Home"))
    }

    /** P4-16 review F2/F3: gym traces (a reading at 51.5033) and the gym screen leave only the marker too. */
    @Test fun gymTracesLeaveOnlyAMarker() {
        listOf(
            "java.lang.IllegalStateException: P416-SECRET 51.5033\n\tat com.hobbies.tracker.fitness.FitnessApp.readOnce(FitnessApp.kt:1)",
            "java.lang.IllegalStateException: P416-SECRET\n\tat com.hobbies.tracker.ui.screens.FitnessUiKt.FitnessHubCards(FitnessUi.kt:1)",
        ).forEach { trace ->
            val t = com.hobbies.tracker.system.CrashLog.entryText("2026 · v1", "hero screen", trace)
            assertFalse(t, t.contains("P416-SECRET")); assertFalse(t.contains("51.5033"))
            assertTrue(t.contains("BOX-CRASH"))
        }
        assertFalse(com.hobbies.tracker.system.CrashLog.entryText("2026 · v1", "fitness", "P416-SECRET").contains("P416-SECRET"))
    }
}
