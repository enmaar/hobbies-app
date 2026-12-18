package com.hobbies.tracker.rpg

/**
 * Media cards B (design `reports/MEDIA_CARDS_design.md`, D535–D539, D547, build picks D570–D574): what the card book and
 * the shop show for the cards of the titles you are enjoying. Pure and display-only: it reads a [sets] source and the
 * ownership map; it never changes a count, a claim, the ledger, the save or a file.
 *
 * Ships switched off (D571): nothing fills [sets] in the app until media cards A (the frozen per-title list in the save)
 * arrives; Hobbies Test fills it with made-up titles only (test hook), so the screens can be checked. Title names, card
 * names and pictures of real media never enter this public repository (design §3).
 *
 * Story order (D537): cards unlock in batches of 5 at 0/20/40/60/80/100 % of the title. A card whose step is still ahead
 * is [State.LOCKED] and looks as D570 decides ([LOCKED_LOOK]); a spoiler card ahead always shows the plain back.
 * An unlocked card you don't own yet is [State.READY], with where it waits (D536: earned, the title's shop pack, or the
 * random pool that drops while you enjoy other media).
 */
object MediaShelf {
    /** Where an unlocked card goes (D536: per batch of 5, 2 earned, 2 in the title's shop pack, 1 in the random pool). */
    enum class Route(val where: String) { EARNED("Earned by progress"), SHOP("In this title's shop pack"), RANDOM("Can drop from any pack") }

    /** How a card that is still ahead looks (D570 owner card): A = its tier frame with the name hidden. */
    enum class Look { FRAME, BACK, NAME }

    /** D570 (owner card 2026-12-16 21:33 UTC, "A: tier frame, name hidden"). */
    val LOCKED_LOOK: Look = Look.FRAME

    enum class State { OWNED, READY, LOCKED }

    /** One card of a title's frozen list (media cards A will store these; here only shown). [step] is 0, 20, … 100. */
    data class Card(val id: String, val name: String, val rarity: Rarity, val step: Int, val route: Route, val spoiler: Boolean = false,
                    /** Media cards C2 (D547 step 4): the back's tier reason and sources (empty for a list without them). */
                    val why: String = "", val src: List<String> = emptyList())

    /** One title's set: its frozen list and how far you are (0–100 %, the app's own progress per media type). */
    data class Title(val key: String, val title: String, val progress: Int, val cards: List<Card>)

    /**
     * One card as shown. [showName]/[showTier]: what the card face may tell. [back]: the plain card back (no tier, no name).
     * [caption]: the line under the card ("Unlocks at 60 %", "In this title's shop pack", …). [count]: copies owned.
     */
    data class Slot(
        val card: Card,
        val state: State,
        val count: Int,
        val showName: Boolean,
        val showTier: Boolean,
        val back: Boolean,
        val caption: String,
    )

    /** A title's header line: owned / total and the next unlock (null when everything is unlocked). */
    data class Summary(val owned: Int, val total: Int, val nextAt: Int?, val nextCount: Int)

    /** A title's shop pack (D536): the unlocked cards that wait there and aren't owned yet. */
    data class ShopPack(val key: String, val title: String, val waiting: Int)

    /** The source; empty in the app until media cards A (D571). Replaced as one piece. */
    @Volatile var sets: List<Title> = emptyList()

    val on: Boolean get() = sets.isNotEmpty()

    const val STEP = 20

    /** The unlocked step for a progress: the highest multiple of 20 not above it (0 at the start). Out-of-range is clamped. */
    fun reached(progress: Int): Int = (progress.coerceIn(0, 100) / STEP) * STEP

    /** Media cards A: a negative progress = the title hasn't started yet (nothing unlocked, not even the start). */
    fun unlocked(c: Card, progress: Int): Boolean = progress >= 0 && c.step <= reached(progress)

    /**
     * A title's cards in story order (step, then list order), each with what it may show. [hidden]: a spoiler card the
     * spoiler switch still hides (D234/D479, design §2 rule 5); it shows the plain back whatever its state.
     */
    fun slots(set: Title, owned: Map<String, Int>, look: Look = LOCKED_LOOK, hidden: (Card) -> Boolean = { it.spoiler }): List<Slot> =
        set.cards.withIndex().sortedWith(compareBy({ it.value.step }, { it.index })).map { (_, c) ->
            val n = (owned[c.id] ?: 0).coerceAtLeast(0)
            val state = if (n > 0) State.OWNED else if (unlocked(c, set.progress)) State.READY else State.LOCKED
            when {
                c.spoiler && hidden(c) -> Slot(c, state, n, showName = false, showTier = false, back = true,
                    caption = if (state == State.LOCKED) "Unlocks at ${c.step} %" else "Spoiler card · open it to reveal")
                n > 0 -> Slot(c, State.OWNED, n, showName = true, showTier = true, back = false, caption = "Owned")
                unlocked(c, set.progress) -> Slot(c, State.READY, 0, showName = true, showTier = true, back = false, caption = c.route.where)
                else -> {
                    val l = if (c.spoiler) Look.BACK else look
                    Slot(c, State.LOCKED, 0, showName = l == Look.NAME, showTier = l != Look.BACK, back = l == Look.BACK, caption = "Unlocks at ${c.step} %")
                }
            }
        }

    fun summary(set: Title, owned: Map<String, Int>): Summary {
        val got = set.cards.count { (owned[it.id] ?: 0) > 0 }
        val ahead = set.cards.filter { !unlocked(it, set.progress) }
        val next = ahead.minOfOrNull { it.step }
        return Summary(got, set.cards.size, next, ahead.count { it.step == next })
    }

    /** The shop packs with something waiting, in title order (buying arrives with media cards A: it changes the save). */
    fun shopPacks(sets: List<Title> = this.sets, owned: Map<String, Int>): List<ShopPack> =
        sets.map { s -> ShopPack(s.key, s.title, s.cards.count { it.route == Route.SHOP && unlocked(it, s.progress) && (owned[it.id] ?: 0) <= 0 }) }
            .filter { it.waiting > 0 }.sortedBy { it.title.lowercase() }

    /** What a screen reader says for a slot; never a hidden name. */
    fun spoken(s: Slot): String = when {
        s.back -> "Hidden card. ${s.caption}"
        s.state == State.LOCKED && !s.showName -> "Hidden ${s.card.rarity.label} card. ${s.caption}"
        else -> "${s.card.name}, ${s.card.rarity.label}. ${s.caption}"
    }
}
