package com.hobbies.tracker.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B04b closeout §2 (root cause of the run-78 mismatch): a cover/info look-up that started before a restore must never
 * write onto the restored save, even when the restored title has the same number.
 */
class MetaGuardTest {
    private val a = Item(1, "Dungeon Crawler Carl", MediaType.AUDIOBOOK, Moment.CAR, Status.ACTIVE)

    @Test fun lookupAppliesWhenNothingChanged() = assertTrue(MetaGuard.stillFor(a, a.copy(chapter = 3), 7, 7))
    @Test fun lookupIsRefusedAfterARestore() = assertFalse(MetaGuard.stillFor(a, a, 7, 8))
    @Test fun lookupIsRefusedWhenTheSameNumberNowHoldsAnotherTitle() = assertFalse(MetaGuard.stillFor(a, a.copy(title = "Hajime no Ippo"), 7, 7))
    @Test fun lookupIsRefusedWhenTheTypeChanged() = assertFalse(MetaGuard.stillFor(a, a.copy(type = MediaType.MANGA), 7, 7))
}
