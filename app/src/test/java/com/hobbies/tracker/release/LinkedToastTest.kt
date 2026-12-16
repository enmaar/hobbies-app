package com.hobbies.tracker.release

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Releases
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.data.TitleWatch
import org.junit.Assert.assertEquals
import org.junit.Test

/** DEFERRED P4-05 closeout A-F4/L3: "Checking…" only when the pick will really be checked and stored. */
class LinkedToastTest {
    private val followed = Item(1, "Frieren", MediaType.ANIME, Moment.BEDTIME, Status.ON_HOLD, shelf = Shelf.CAUGHT_UP, addedAt = 1_000L)
    private val notOnAList = Item(2, "Done show", MediaType.ANIME, Moment.BEDTIME, Status.FINISHED, addedAt = 2_000L)

    @Test fun followedTitleSaysChecking() {
        assertEquals("Linked. Checking…", Releases.linkedToast(followed, TitleWatch()))
        assertEquals("Linked. Checking…", Releases.linkedToast(followed, TitleWatch(follow = true)))
    }

    @Test fun switchedOffTitleSaysOnlyLinked() {
        assertEquals("Linked", Releases.linkedToast(followed, TitleWatch(follow = false)))
    }

    @Test fun titleNotOnAFollowedListSaysOnlyLinked() {
        assertEquals("Linked", Releases.linkedToast(notOnAList, TitleWatch()))
    }
}
