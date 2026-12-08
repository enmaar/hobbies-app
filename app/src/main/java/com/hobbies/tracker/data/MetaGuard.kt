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

    /**
     * P4-04 closeout (D112/D115): what a cover/info lookup may change on a saved title, applied to the title as it is
     * saved right now ([cur], read inside the write, so edits made while the lookup ran are kept). The title is never
     * renamed, and every value the person may have set (creator, year, chapter total, episodes per season, minutes per
     * episode) is only filled in when empty: a provider's number never replaces one already saved (the hero's boss
     * lengths read these). Cover, banner, description and the source link are updated.
     */
    fun merge(cur: Item, m: com.hobbies.tracker.net.MetaResult): Item = cur.copy(
        coverUrl = m.coverUrl ?: cur.coverUrl,
        bannerUrl = m.bannerUrl ?: cur.bannerUrl,
        description = m.description ?: cur.description,
        creator = cur.creator?.takeIf { it.isNotBlank() } ?: m.creator,
        year = cur.year?.takeIf { it.isNotBlank() } ?: m.year,
        source = m.source,
        externalId = m.externalId,
        totalChapters = cur.totalChapters ?: m.totalChapters,
        seasonEpisodes = cur.seasonEpisodes?.takeIf { it.isNotBlank() } ?: m.seasonEpisodes?.joinToString(","),
        episodeMinutes = cur.episodeMinutes ?: m.episodeMinutes,
    )
}
