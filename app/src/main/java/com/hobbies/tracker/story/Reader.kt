package com.hobbies.tracker.story

/**
 * P6-02b (design §3.2, D426): the readers' book, built only from [StoryView] (the spoiler wall), so nothing locked can
 * reach a list, a page, a panel, the cinematic player, the export or accessibility text. Pure, unit-tested.
 *
 * - Chapters are numbered 1, 2, 3… inside their story in canon order (never by their planned position: a gap would hint
 *   at a branch or a chapter that is not readable yet).
 * - Locked chapters are never listed or counted from the canon; the only number is [StoryView.owed] (chapters already
 *   earned that are still being written), which the wall shows on purpose.
 * - Manga panels are the node's pictures in order, with the text drawn by the app over them (D253): paragraph i goes
 *   with picture i, extra paragraphs join the last panel, a text with no pictures is one caption card per paragraph.
 * - P6-02a (same-scene reader, D516): a node with a D241 panel script reads as that script instead: one panel per
 *   script entry, its caption and spoken lines as the panel's words, a panel not drawn yet as "picture on its way".
 *   The novel stays the node's prose: the same scene twice, as text and as manga.
 */
object Reader {
    const val MAIN_TITLE = "The main story"
    const val SIDE_TITLE = "A side story"

    /** [waiting] = a panel-script picture not drawn yet (no asset id): shown as "picture on its way" (P6-02a). */
    /** [picture] = the script's validated alt text: read by TalkBack with the picture, never drawn (P6-02a review B-M1). */
    data class Panel(val asset: String?, val caption: String?, val number: Int, val of: Int, val waiting: Boolean = false, val picture: String? = null) {
        /** The fixed label TalkBack reads for the panel's picture (its words are read from the caption text itself). */
        val label: String get() = if (asset != null || waiting) "Story picture $number of $of" else "Story text $number of $of"
        /** The label and the panel's own unlocked words, never a name from outside it (test hook evidence). */
        val alt: String get() = listOfNotNull(label, caption).joinToString(". ")
        /** What TalkBack says for the picture itself: the fixed label, then the script's alt text when there is one. */
        val pictureLabel: String get() = listOfNotNull(label, picture).joinToString(". ")
    }

    data class Chapter(
        val id: String,
        val arc: String,
        val number: Int,
        val kind: String,
        val paragraphs: List<String>,
        val assets: List<String>,
        val revised: Boolean,
        val isNew: Boolean,
        /** D241 panel script (P6-02a); empty = pair [paragraphs] with [assets]. */
        val script: List<com.hobbies.tracker.story.Panel> = emptyList(),
        /** D1050: a page along the way of a title (numbered apart from the chapters: "Page 1", "Page 2"…). */
        val page: Boolean = false,
    ) {
        val label: String get() = if (page) "Page $number" else "Chapter $number"
        val panels: List<Panel> get() = if (script.isNotEmpty()) scripted(script) else panels(paragraphs, assets)
    }

    data class Shelf(val arc: String, val title: String, val chapters: List<Chapter>)

    data class Book(val active: Boolean, val shelves: List<Shelf>, val onTheWay: Int) {
        val chapters: List<Chapter> get() = shelves.flatMap { it.chapters }
        val newCount: Int get() = chapters.count { it.isNew }
        fun chapter(id: String): Chapter? = chapters.firstOrNull { it.id == id }
    }

    /**
     * The book. [arcTitle] names a title's story (the owner's own title, never story text); null = the title is gone,
     * shown as [SIDE_TITLE]. [seen] = node ids opened on this phone (D253, device-local).
     */
    fun book(v: StoryView, arcTitle: (String) -> String?, seen: Set<String>): Book {
        val shelves = v.nodes.groupBy { it.arc }.map { (arc, nodes) ->
            val title = if (arc == StoryRules.MAIN) MAIN_TITLE else arcTitle(arc)?.takeIf { it.isNotBlank() } ?: SIDE_TITLE
            // D1050: on a title's shelf its pages along the way come first (the owner's order: pages, then the finish chapter), and
            // pages and chapters are numbered apart. The main story keeps one numbering.
            fun isPage(n: VisibleNode) = arc != StoryRules.MAIN && n.kind == "PANELS"
            val ordered = nodes.sortedWith(compareBy({ !isPage(it) }, { it.position }, { it.id }))
            var pages = 0; var others = 0
            val chapters = ordered.map { n ->
                // P6-02a: with a panel script, the chapter's pictures are the script's, in panel order.
                val assets = if (n.panels.isNotEmpty()) n.panels.mapNotNull { it.asset } else n.assets
                val page = isPage(n)
                Chapter(n.id, arc, if (page) ++pages else ++others, n.kind, paragraphs(n.text), assets, n.revised, n.id !in seen, n.panels, page)
            }
            Shelf(arc, title, chapters)
        }.sortedWith(compareBy({ it.arc != StoryRules.MAIN }, { it.title.lowercase() }, { it.arc }))
        return Book(v.active, shelves, v.owed)
    }

    /** "2 more pages or chapters on their way" (earned, still being written; D1050 pages count too), or null. */
    fun onTheWayLine(n: Int): String? = when {
        n <= 0 -> null
        n == 1 -> "1 more page or chapter on its way"
        else -> "$n more pages or chapters on their way"
    }

    fun paragraphs(text: String): List<String> = text.split(Regex("\\n\\s*\\n")).map { it.trim().replace(Regex("\\s*\\n\\s*"), " ") }.filter { it.isNotEmpty() }

    fun panels(paragraphs: List<String>, assets: List<String>): List<Panel> {
        if (assets.isEmpty()) return paragraphs.mapIndexed { i, p -> Panel(null, p, i + 1, paragraphs.size) }
        val n = assets.size
        return assets.mapIndexed { i, a ->
            val cap = when {
                i < n - 1 -> paragraphs.getOrNull(i)
                else -> paragraphs.drop(i).takeIf { it.isNotEmpty() }?.joinToString("\n\n")
            }
            Panel(a, cap, i + 1, n)
        }
    }

    /**
     * P6-02a (D516): the panels of a D241 script, in order. Words = the caption, then each spoken line in quotes, no
     * speaker name (as in a printed manga the picture shows who speaks, and a character id never reaches the screen).
     * The script's alt text (checked by the validator like every shown text) is never drawn; TalkBack reads it with the
     * picture (design §3.2 / AC3).
     */
    fun scripted(script: List<com.hobbies.tracker.story.Panel>): List<Panel> = script.mapIndexed { i, p ->
        val words = listOf(p.caption.trim()).filter { it.isNotEmpty() } +
            p.lines.map { it.text.trim() }.filter { it.isNotEmpty() }.map { "\u201C$it\u201D" }
        Panel(p.asset, words.joinToString("\n").ifEmpty { null }, i + 1, script.size, waiting = p.asset == null, picture = p.alt.trim().ifEmpty { null })
    }

    /**
     * The manga layout: rows of panels, top to bottom. Vertical scroll (phone-first) = one panel per row. D251 (owner,
     * after the style samples) may pick pages instead; only this function then changes.
     */
    fun mangaRows(panels: List<Panel>): List<List<Panel>> = panels.map { listOf(it) }

    /**
     * The cinematic sequence of a chapter: one shot per panel whose picture is on this phone ([ready]); null when none
     * is (the reader then says the pictures are on their way). Local only: replaying sends nothing and costs nothing.
     */
    fun script(ch: Chapter, ready: Set<String>): Cinematic.Script? {
        val shown = ch.panels.filter { it.asset != null && it.asset in ready }
        if (shown.isEmpty()) return null
        val shots = shown.mapIndexed { i, p ->
            val cap = p.caption?.let { shortCaption(it) }
            val ms = (3_200 + (cap?.length ?: 0) * 1_000 / Cinematic.TYPE_CPS + 900).coerceAtMost(12_000)
            val (from, to) = if (i % 2 == 0) Cinematic.Cam(0.5f, 0.44f, 1.0f) to Cinematic.Cam(0.5f, 0.56f, 1.14f)
                else Cinematic.Cam(0.42f, 0.5f, 1.14f) to Cinematic.Cam(0.58f, 0.5f, 1.0f)
            Cinematic.Shot(
                picture = p.asset!!, ms = ms, from = from, to = to,
                enter = Cinematic.Enter.FADE,
                fx = if (i == shown.lastIndex) Cinematic.Fx.FIREFLIES else Cinematic.Fx.NONE,
                caption = cap, title = if (i == 0) ch.label else null,
                alt = "Story picture ${p.number} of ${p.of}",
            )
        }
        return Cinematic.Script(ch.id, shots)
    }

    /** A caption short enough to read in one shot: the first sentences up to [max] characters (the novel has it all). */
    fun shortCaption(text: String, max: Int = 180): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        if (flat.length <= max) return flat
        val sentences = Regex("[^.!?…]+[.!?…]+[\"')\\]]*\\s*").findAll(flat).map { it.value }.toList()
        val out = StringBuilder()
        for (s in sentences) { if (out.length + s.length > max) break; out.append(s) }
        return if (out.isNotEmpty()) out.toString().trim() + " …" else flat.take(max - 2).trimEnd() + " …"
    }

    /** Plain-text export of every readable chapter (ordinary export, design §3.2): unlocked text only, nothing else. */
    fun export(book: Book): String = buildString {
        append("Hobbies story\n")
        book.shelves.forEach { sh ->
            append("\n\n").append(sh.title).append('\n').append("=".repeat(sh.title.length)).append('\n')
            sh.chapters.forEach { ch ->
                append('\n').append(ch.label).append("\n\n")
                ch.paragraphs.forEach { append(it).append("\n\n") }
            }
        }
    }.trimEnd() + "\n"
}
