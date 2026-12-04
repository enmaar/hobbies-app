package com.hobbies.tracker.data

/**
 * B04b closeout: when may the result of a cover/info lookup be written onto a title?
 *
 * A lookup runs for a while (network). It may only change the title it was started for: not when a backup was restored
 * in the meantime (the restore generation changed: the save is another one, even if a title with the same id exists),
 * and not when the title under that id is now a different one (another name or type). Pure, so it is unit-tested.
 */
object MetaGuard {
    fun stillFor(before: Item, now: Item, genBefore: Long, genNow: Long): Boolean =
        genBefore == genNow && before.id == now.id && before.title == now.title && before.type == now.type
}
