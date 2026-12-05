package com.hobbies.tracker.data

/**
 * B22 (D74): tags on a title ("cozy", "comfort rewatch", or your own words). Stored in [Item.tags] as one
 * comma-separated text: lowercase, trimmed, no duplicates, at most [MAX] tags of at most [MAX_LEN] letters.
 * null = never set (left out of backups and online rows); "" = cleared (so the removal also syncs).
 */
object Tags {
    const val MAX = 8
    const val MAX_LEN = 24

    /** The one-tap starter tags (O19: cozy, intense, short, comfort rewatch). */
    val STARTERS = listOf("cozy", "intense", "funny", "emotional", "comfort rewatch", "short")

    /** One tag in its stored spelling, or null when nothing is left (commas and extra spaces are removed). */
    fun normalize(raw: String): String = raw.replace(",", " ").trim().replace(Regex("\\s+"), " ").lowercase().take(MAX_LEN).trim()

    fun parse(stored: String?): List<String> =
        stored?.split(",")?.map { normalize(it) }?.filter { it.isNotEmpty() }?.distinct()?.take(MAX) ?: emptyList()

    /** The stored text for [tags]: "" for none (only use when tags were set before; see [withTags]). */
    fun encode(tags: List<String>): String = tags.map { normalize(it) }.filter { it.isNotEmpty() }.distinct().take(MAX).joinToString(",")

    /** [i] with these tags. A title that never had tags and gets none stays null (nothing written, older seals match). */
    fun withTags(i: Item, tags: List<String>): Item {
        val enc = encode(tags)
        return if (enc.isEmpty() && i.tags == null) i else i.copy(tags = enc)
    }

    fun toggle(i: Item, tag: String): Item {
        val t = normalize(tag)
        if (t.isEmpty()) return i
        val cur = parse(i.tags)
        return withTags(i, if (t in cur) cur - t else cur + t)
    }

    /** "Comfort rewatch" for display. */
    fun label(tag: String): String = tag.replaceFirstChar { it.uppercase() }

    /** Every tag in use, most used first (then alphabetical): the Library filter chips. */
    fun inUse(items: List<Item>): List<String> =
        items.flatMap { parse(it.tags) }.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }
}
