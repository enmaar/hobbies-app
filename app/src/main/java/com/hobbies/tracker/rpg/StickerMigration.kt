package com.hobbies.tracker.rpg

/**
 * Brings saved stickers in line with the current sticker lists. Runs on every load (file, cloud, backup),
 * and does nothing once a save is clean, so an old backup can never bring removed stickers back.
 *
 * - A few stickers were renamed: they move to their new id.
 * - Stickers that no longer exist (the old monsters, summons and aeons) are turned into gold.
 * - A renamed sticker you already had under its new name counts as a duplicate and is turned into gold too.
 *
 * Only sets whose list came from a stickers.json are cleaned up. If a set fell back to the old built-in
 * list (missing file), nothing in that set is touched.
 */
object StickerMigration {
    val renames: Map<String, String> = mapOf(
        "SO3:peppita_rosetti" to "SO3:peppita_rossetti",
        "SO3:gabriel_celeste" to "SO3:gabriel_celesta",
        "SO3:luther_final_form_" to "SO3:luther_lansfeld",
        "SO3:iseria_queen" to "SO3:ethereal_queen",
        "FF9:marilith" to "FF9:maliris",
    )

    data class Result(val state: RpgState, val moved: Int, val removed: Int, val refund: Int) {
        val changed get() = moved > 0 || removed > 0 || refund > 0
    }

    fun migrate(st: RpgState, known: Map<String, Sticker> = Stickers.byId, cleanSets: Set<StickerSet> = Stickers.fromJson, now: Long = System.currentTimeMillis()): Result {
        if (st.stickers.isEmpty()) return Result(st, 0, 0, 0)
        val setOf = { id: String -> StickerSet.entries.firstOrNull { id.startsWith(it.name + ":") } }
        val out = LinkedHashMap<String, Int>()
        var moved = 0; var removed = 0; var refund = 0
        // Keep the stickers that still exist first, so a rename can see if the new one is already owned.
        for ((id, n) in st.stickers) if (id in known || setOf(id) !in cleanSets) out[id] = (out[id] ?: 0) + n
        for ((id, n0) in st.stickers) {
            if (id in known || setOf(id) !in cleanSets) continue
            val n = n0.coerceAtLeast(0)
            val to = renames[id]?.takeIf { it in known }
            if (to != null) {
                moved++
                if ((out[to] ?: 0) > 0) refund += n * known.getValue(to).rarity.refund
                else if (n > 0) out[to] = n
            } else {
                removed++
                val r = LegacyStickers.byId[id]?.rarity ?: Rarity.COMMON
                refund += n * r.refund
            }
        }
        if (moved == 0 && removed == 0) return Result(st, 0, 0, 0)
        val note = buildList {
            if (moved > 0) add("$moved renamed sticker${if (moved == 1) "" else "s"} kept")
            if (refund > 0) add("old stickers and doubles traded for $refund gold")
        }.joinToString(", ")
        val s2 = st.copy(
            stickers = out,
            gold = st.gold + refund,
            goldEarned = st.goldEarned + refund,
            log = (listOf("🎴 New sticker album: $note") + st.log).take(60),
        )
        // P4-07: on a hero that keeps a ledger, the trade is one compensation entry in the same write.
        // P4-07 closeout (finding 3): one entry `fix:stickers:v1` (a later trade on the same books, e.g. from an old backup's
        // stickers, gets `:2`, `:3` …).
        val n = st.ledger.entries.count { it.ref == "fix:stickers:v1" || it.ref.startsWith("fix:stickers:v1:") }
        val ref = if (n == 0) "fix:stickers:v1" else "fix:stickers:v1:${n + 1}"
        val s3 = if (st.ledger.version >= Ledger.VERSION) Ledger.record(st, s2, ref, Ledger.COMP, now, note = "sticker album") else s2
        return Result(s3, moved, removed, refund)
    }
}
