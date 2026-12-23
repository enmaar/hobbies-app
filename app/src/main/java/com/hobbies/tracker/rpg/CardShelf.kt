package com.hobbies.tracker.rpg

/**
 * P5-12 + P5-13 (design `P5-11-14_design.md` §3.5/§3.6, D231–D234): what the card book shows, and the only display
 * changes it makes (favourites cabinet, revealed spoiler cards, spoiler mode per collection). Pure (no Android), so every
 * rule is unit-tested. It reads the P5-11 card book; it never changes a count, a claim, the ledger or a card record, and
 * writes only `fav`, `seen` and `spoil` (fields P5-11 defined, so no save-format change).
 */
object CardShelf {
    /** The collection key of `crd_` milestone cards (sticker cards use their set's name). */
    const val MS = "MS"
    const val HIDE = "hide"
    const val SHOW = "show"
    /** "Recent": gained in the last 7 days. */
    const val RECENT_MS = 7L * 24 * 3_600_000

    enum class Filter(val label: String) { ALL("All"), OWNED("Owned"), MISSING("Missing"), RECENT("Recent"), DUPLICATES("Duplicates") }

    /** One card as the book shows it. [locked]: a spoiler card hidden behind the generic cover (no name, picture or alt text). */
    data class Entry(
        val id: String,
        val name: String,
        val rarity: Rarity,
        val collection: String,
        val count: Int,
        val sticker: Sticker?,
        val cat: CardCat?,
        val locked: Boolean,
        val lastGain: Long?,
        val mythic: Boolean = false,
        /** Hobbies Test preview only (owner 2026-12-23): shown as owned in the book, never in the save or rewards. */
        val preview: Boolean = false,
    ) {
        val owned: Boolean get() = count > 0
    }

    /** One line of a card's history (P5-13 provenance). [at] null = date unknown (from before cards). */
    data class Line(val src: String, val at: Long?, val n: Int, val ref: String?, val pull: String?, val luck: Int, val dup: Boolean, val untilAt: Long? = null)

    fun collectionOf(id: String): String = if (id.startsWith(Cards.KIND + "_")) MS else Stickers.card(id)?.collection ?: id.substringBefore(':')

    /** P5-14b: a card pack collection key (`<namespace>/<set id>`). */
    fun isPack(collection: String): Boolean = '/' in collection

    /**
     * D234: story-linked collections (milestone cards may show story subjects) hide unrevealed spoilers; others show all.
     * P5-14b (D479): card pack collections follow the milestone switch (hidden by default) unless set on their own.
     */
    fun spoilMode(c: CardBook, collection: String): String = c.spoil[collection]
        ?: if (collection == MS) HIDE else if (isPack(collection)) c.spoil[MS] ?: HIDE else SHOW

    /** A spoiler card is locked while its collection hides spoilers and it hasn't been revealed. Built-in sticker cards have no spoilers. */
    fun locked(c: CardBook, id: String): Boolean {
        PackCatalog.byId[id]?.let { s -> return s.spoiler && spoilMode(c, s.collection) == HIDE && id !in c.seen }
        val cat = c.cat[id] ?: return false
        return cat.spoiler && spoilMode(c, MS) == HIDE && id !in c.seen
    }

    fun lastGain(c: CardBook, id: String): Long? = c.acq.asSequence().filter { it.card == id }.maxOfOrNull { it.at }

    /** Every card: the sticker catalog plus catalogued `crd_` cards. Counts come from the one ownership map. */
    fun entries(st: RpgState): List<Entry> {
        val c = st.cards
        val last = HashMap<String, Long>()
        c.acq.forEach { a -> if ((last[a.card] ?: Long.MIN_VALUE) < a.at) last[a.card] = a.at }
        val out = ArrayList<Entry>(Stickers.all.size + c.cat.size)
        Stickers.all.forEach { s -> out += Entry(s.id, s.name, s.rarity, s.collection, st.stickers[s.id] ?: 0, s, null, false, last[s.id]) }
        // P5-14b: card pack cards: the current ones always, retired / removed ones only while owned (never taken away).
        PackCatalog.byId.values.forEach { s ->
            val n = st.stickers[s.id] ?: 0
            if (!s.retired || n > 0) out += Entry(s.id, s.name, s.rarity, s.collection, n, s, null, locked(c, s.id), last[s.id], s.mythic)
        }
        c.cat.forEach { (id, cat) ->
            val r = runCatching { Rarity.valueOf(cat.rarity) }.getOrDefault(Rarity.COMMON)
            val revoked = c.ents.values.any { it.card == id && it.revoked }
            if (revoked && (st.stickers[id] ?: 0) <= 0) return@forEach
            out += Entry(id, cat.name, r, MS, st.stickers[id] ?: 0, null, cat, locked(c, id), last[id], cat.mythic)
        }
        return out
    }

    /**
     * Hobbies Test only (owner 2026-12-23, "unlock about a third of the cards of various rarities" to see the card book
     * at once): a display-only copy where every third card not owned yet, per rarity and in a fixed order, shows as
     * owned once. Nothing is written: the save, rewards, favourites and the real app never see these. Pure.
     */
    fun preview(all: List<Entry>): List<Entry> {
        val pick = all.filter { !it.owned && !it.locked && it.sticker != null }.groupBy { it.rarity }
            .values.flatMap { g -> g.sortedBy { it.id }.filterIndexed { i, _ -> i % 3 == 0 } }.map { it.id }.toSet()
        return all.map { if (it.id in pick) it.copy(count = 1, preview = true) else it }
    }

    /** The book's view: one collection (null = all), filter, rarity and a name search (never matches a locked card). */
    fun view(all: List<Entry>, filter: Filter, collection: String? = null, rarity: Rarity? = null, query: String = "", now: Long): List<Entry> {
        val q = query.trim().lowercase()
        return all.asSequence()
            .filter { collection == null || it.collection == collection }
            .filter { rarity == null || it.rarity == rarity }
            .filter {
                when (filter) {
                    Filter.ALL -> true
                    Filter.OWNED -> it.owned
                    Filter.MISSING -> !it.owned
                    Filter.RECENT -> it.owned && it.lastGain != null && now - it.lastGain in 0..RECENT_MS
                    Filter.DUPLICATES -> it.count > 1
                }
            }
            .filter { q.isEmpty() || (!it.locked && it.owned && it.name.lowercase().contains(q)) }
            .sortedWith(compareByDescending<Entry> { it.rarity.ordinal }.thenBy { it.collection }.thenBy { it.name.lowercase() }.thenBy { it.id })
            .toList()
    }

    /** Owned / total per collection, in catalog order (sticker sets, then milestone cards when there are any). */
    fun progress(all: List<Entry>): List<Triple<String, Int, Int>> =
        all.groupBy { it.collection }.map { (k, v) -> Triple(k, v.count { it.owned }, v.size) }
            .sortedWith(compareBy<Triple<String, Int, Int>> { (k, _, _) -> if (k == MS) Int.MAX_VALUE else runCatching { StickerSet.valueOf(k).ordinal }.getOrDefault(Int.MAX_VALUE - 1) }.thenBy { it.first })

    fun label(collection: String): String = if (collection == MS) "Milestones"
        else runCatching { StickerSet.valueOf(collection).short }.getOrNull() ?: PackCatalog.label(collection) ?: collection

    /** P5-13: a card's history, newest first: records, folded counts (with their date range), then legacy copies. */
    fun history(c: CardBook, id: String): List<Line> {
        val out = ArrayList<Line>()
        c.acq.filter { it.card == id }.sortedByDescending { it.at }.forEach { a -> out += Line(a.src, a.at, 1, a.ref, a.pull, a.luck, a.dup) }
        c.folded.filter { it.card == id && !it.src.startsWith("-") }.forEach { f -> out += Line(f.src, f.first, f.n, null, null, 0, false, f.last) }
        c.legacy[id]?.takeIf { it > 0 }?.let { out += Line("legacy", null, it, null, null, 0, false) }
        return out
    }

    /** Copies that left (craft spends, Undo, clean-up trades), for the honest count line. */
    fun usedCount(c: CardBook, id: String): Int = c.used.filter { it.card == id }.sumOf { it.n } + c.folded.filter { it.card == id && it.src.startsWith("-") }.sumOf { it.n }

    /**
     * P5-13: the normalised odds of the pull that gave the copy (its saved pull kind and Lucky Star rank; the pool size is today's catalog, which hasn't changed since P5-11): the chance of the
     * card's rarity, and of this exact card inside it. Null when the source has no odds table (legacy, milestone, import).
     */
    fun odds(pull: String?, luck: Int, rarity: Rarity, poolSize: Int? = null, at: Long? = null): Pair<Double, Double>? {
        // P5-14b: the pool of that moment: the built-in cards plus the pack cards in drops then ([at]; null = built-in only).
        val poolSize = poolSize ?: (Stickers.ofRarity(rarity).size + (at?.let { PackCatalog.pool(rarity, it).size } ?: 0))
        if (pull == null) return null
        val o = Rpg.odds(pull, luck.coerceIn(0, Perk.LUCKY.max))
        val sum = o.values.sum()
        val w = o[rarity] ?: return null
        if (sum <= 0.0 || poolSize <= 0) return null
        val r = w / sum
        return r to r / poolSize
    }

    fun srcLabel(src: String): String = when (src) {
        "legacy" -> "From before cards (date unknown)"
        "daily" -> "Daily quest"
        "chest" -> "Treasure chest"
        "quest" -> "Quest"
        "raid" -> "Raid"
        "lucky" -> "Lucky find"
        "kill" -> "Boss defeated"
        "pack" -> "Sticker pack"
        "booster" -> "Achievement booster"
        "milestone" -> "Milestone"
        "craft" -> "Crafted"
        "import" -> "Brought in with a backup or online copy"
        "undo" -> "Given back by an Undo"
        else -> src.replaceFirstChar { it.uppercase() }
    }

    // ------------------------------------------------------------------ the only writes (display fields)

    /** Adds an owned, unlocked card to the cabinet (at the end) or takes it out. Null = refused (full, not owned, locked). */
    fun toggleFav(st: RpgState, id: String): CardBook? {
        val c = st.cards
        if (id in c.fav) return c.copy(fav = c.fav - id)
        if ((st.stickers[id] ?: 0) <= 0 || locked(c, id) || c.fav.size >= Cards.FAV_MAX) return null
        return c.copy(fav = c.fav + id)
    }

    /** Moves a cabinet card [delta] places (clamped). Null = not in the cabinet. */
    fun moveFav(c: CardBook, id: String, delta: Int): CardBook? {
        val i = c.fav.indexOf(id).takeIf { it >= 0 } ?: return null
        val j = (i + delta).coerceIn(0, c.fav.size - 1)
        if (i == j) return c
        val l = c.fav.toMutableList(); l.removeAt(i); l.add(j, id)
        return c.copy(fav = l)
    }

    /** Reveals one spoiler card (after the user's confirm). Only sets `seen`; claims nothing. */
    fun reveal(c: CardBook, id: String): CardBook? =
        if (c.cat[id]?.spoiler != true && PackCatalog.byId[id]?.spoiler != true) null else if (id in c.seen) c else c.copy(seen = c.seen + id)

    /** Hides a revealed card again. */
    fun hide(c: CardBook, id: String): CardBook = c.copy(seen = c.seen - id)

    fun setMode(c: CardBook, collection: String, mode: String): CardBook? = if (mode !in setOf(HIDE, SHOW) || collection.isBlank()) null else c.copy(spoil = c.spoil + (collection to mode))

    /** The cabinet as shown: owned cards only, in the saved order (a card that left stays saved but isn't drawn). */
    fun cabinet(st: RpgState): List<String> = st.cards.fav.filter { (st.stickers[it] ?: 0) > 0 && !locked(st.cards, it) }

    /** Only the display fields may differ between [before] and [after] (the store refuses anything else). */
    fun onlyDisplay(before: CardBook, after: CardBook): Boolean = after.copy(fav = before.fav, seen = before.seen, spoil = before.spoil) == before
}
