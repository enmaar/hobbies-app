package com.hobbies.tracker.rpg

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** DEFERRED P5-02b r2 B-N1: Swap/Skip only on an open quest that is neither done nor already paid. */
class QuestCanActTest {
    private val id = "quest:2026-12-16:manga"
    private fun q(progress: Double, state: String = QuestBook.OPEN) = Quest(id, "Read 3 chapters", "📖", progress, 3.0, state = state)

    @Test fun anOpenUnpaidQuestCanBeSkipped() = assertTrue(QuestBook.canAct(q(1.0), emptySet()))

    @Test fun aDoneQuestCannot() = assertFalse(QuestBook.canAct(q(3.0), emptySet()))

    @Test fun aQuestPaidAndThenUndoneCannot() = assertFalse(QuestBook.canAct(q(1.0), setOf(id)))

    @Test fun aSkippedQuestCannot() = assertFalse(QuestBook.canAct(q(0.0, QuestBook.SKIPPED), emptySet()))

    @Test fun anotherDaysClaimDoesNotLockIt() = assertTrue(QuestBook.canAct(q(1.0), setOf("quest:2026-12-15:manga")))
}
