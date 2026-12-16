package com.hobbies.tracker.story

/**
 * P6-02 proof (design §3.2, spoiler rails D170): the chapter list of a reader. Unlocked chapters show with their title,
 * in canon order; locked ones are only counted ("2 more chapters"), so no future title can leak into a list, a preview
 * or accessibility text. Pure.
 */
object ReaderList {
    data class Chapter(val id: String, val pos: Int, val title: String, val unlocked: Boolean)

    /** One row: [id] null is the count line for the locked chapters. */
    data class Row(val id: String?, val label: String)

    fun rows(chapters: List<Chapter>): List<Row> {
        val open = chapters.filter { it.unlocked }.sortedBy { it.pos }
        val locked = chapters.count { !it.unlocked }
        val out = open.map { Row(it.id, "Chapter ${it.pos} · ${it.title}") }.toMutableList()
        if (locked > 0) out += Row(null, if (locked == 1) "1 more chapter to unlock" else "$locked more chapters to unlock")
        return out
    }
}
