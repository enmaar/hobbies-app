package com.hobbies.tracker.backup

import com.hobbies.tracker.pictures.AssetVersion
import com.hobbies.tracker.pictures.DownloadState

/**
 * P4-17a (D164, C06 / I01): the generic local reveal of the vertical slice, Hobbies Test only. Pure Kotlin, unit-tested.
 *
 * A generated picture waits to be revealed when it is a generated (`gen:`) picture, verified on this phone (READY), not
 * revealed yet, and owned by a reward this save has actually earned (one of its owner refs is a claimed reward id). The
 * marker is the picture library's existing `revealed` column (persisted, in every picture backup): no new field, no
 * format change. Revealing changes only that marker: it never claims, pays or books anything, so revealing twice, an
 * interrupted reveal or a restore can never pay a reward again. A picture whose reward a restore took away is not
 * revealed (its entitlement is not earned in that save), but it stays owned and paid for.
 */
object SliceReveal {
    fun waiting(v: AssetVersion, claimed: Set<String>): Boolean =
        v.source.startsWith("gen:") && v.state == DownloadState.READY && !v.revealed && v.refs.any { it in claimed }

    fun pending(rows: List<AssetVersion>, claimed: Set<String>): List<AssetVersion> =
        rows.filter { waiting(it, claimed) }.sortedWith(compareBy({ it.createdAt }, { it.assetId }, { it.version }))
}
