package com.hobbies.tracker.generation

import android.content.Context
import com.hobbies.tracker.rpg.MediaCard
import com.hobbies.tracker.rpg.MediaCards
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Media cards C1 (design `reports/MEDIA_CARDS_C_design.md` §4 rule 5, D655): the picture request of each unlocked media
 * card and what a refusal does. Pure (unit-tested).
 *
 * One picture per card: target `media-card.<item>.<ord>.r<round>`, entitlement = the card's earn
 * id, so a retry after a crash, restore or reinstall finds the job that exists and never pays twice. A card's picture is
 * display only: ownership, rarity and rewards come from the save, never from a job (D539 (5)).
 *
 * D655 (refusals, lesson of the D538 lab test): a documented free refusal is released at once and retried ONCE with a
 * gentler, name-light scene (round 2); after that the card keeps its free frame. A refused card never blocks another.
 */
object MediaJobs {
    const val CATEGORY = "card"
    /** C1: the free mock route (Hobbies Test, unit tests). The paid route comes with C2 after P5-PICb2 (wire v2). */
    const val MOCK_ROUTE = "mock-card"
    const val MAX_ROUNDS = 2

    fun target(item: Long, ord: Int, round: Int): String = "media-card.$item.$ord.r$round"

    fun request(item: Long, ord: Int, round: Int, route: String = MOCK_ROUTE): GenRequest? {
        if (item <= 0 || ord !in 1..MediaCards.MAX_CARDS || round !in 1..MAX_ROUNDS) return null
        return GenRequest(CATEGORY, target(item, ord, round), MediaCards.earnId(item, ord), route = route)
    }

    private val TARGET = Regex("^media-card\\.([1-9][0-9]{0,18})\\.([1-9][0-9]?)\\.r([12])$")

    /** (item, ord, round) of a media picture key; null for anything else. */
    fun parse(target: String): Triple<Long, Int, Int>? = TARGET.matchEntire(target)?.let { m ->
        val item = m.groupValues[1].toLongOrNull() ?: return null
        Triple(item, m.groupValues[2].toInt(), m.groupValues[3].toInt()).takeIf { it.second in 1..MediaCards.MAX_CARDS }
    }

    /**
     * The D511 card recipe (C2 sends it through wire v2): one full D232 card, gold frame and gems, the rarity plate on top,
     * the name below, the figure as a clean cut-out inside its own story scene. [gentle] = the D655 retry: no title or
     * character name, a calmer scene. Only the card's name, tier and the title's name and type go out (rule 16).
     */
    fun brief(title: String, typeLabel: String, c: MediaCard, gentle: Boolean): String {
        val tier = Rarity.valueOf(c.rarity).label
        val who = if (gentle) "a ${tier.lowercase()} figure in the style of a ${typeLabel.lowercase()} story" else "${c.name} from the ${typeLabel.lowercase()} \"$title\""
        val scene = if (gentle) "a calm, heroic scene that fits the figure" else "a scene from the figure's own story"
        return "A collectible fantasy card: gold frame with gems, a \"$tier\" plate on top, the name plate below" +
            (if (gentle) " left blank" else " reading \"${c.name}\"") + ". Inside: $who, a clean cut-out with soft edges, in $scene. No other text."
    }

    /** What to do with a card's picture after its job ended in [state] (D655). */
    enum class Next { DONE, RETRY_GENTLE, FRAME }

    fun next(state: GenState, round: Int): Next = when {
        state == GenState.READY -> Next.DONE
        // A refusal or two failed tries end PERMANENT_FAILURE: the gentler round once. A cancel (the owner's) is respected.
        state == GenState.PERMANENT_FAILURE && round < MAX_ROUNDS -> Next.RETRY_GENTLE
        state.final -> Next.FRAME
        else -> Next.DONE // still running: nothing to do yet
    }

    /** The READY picture job of a card among [jobs] (the newest round wins); null = show the frame. */
    fun picture(jobs: List<GenJob>, item: Long, ord: Int, history: String?): GenJob? =
        jobs.filter { it.category == CATEGORY && it.state == GenState.READY && it.history == history && it.asset != null }
            .mapNotNull { j -> parse(j.targetAsset)?.takeIf { it.first == item && it.second == ord }?.let { j to it.third } }
            .maxByOrNull { it.second }?.first

    /** The (title, card) pairs the hero owns a copy of now (earned, bought or dropped; a taken-back card is not owned). */
    fun owned(st: RpgState): List<Pair<Long, Int>> =
        st.cards.media.ents.values.filter { !it.revoked && (st.stickers[it.card] ?: 0) > 0 }.map { it.item to it.ord }.distinct().sortedWith(compareBy({ it.first }, { it.second }))

    /**
     * D655: the round to plan for one owned card now, or null. Round 1 when this save history has no job of the card yet;
     * round 2 (gentle) once round 1 ended refused or failed and there is no round 2 yet; else nothing (running, done, or
     * both rounds used: the frame stays). Jobs of other save histories never count (a restore starts again).
     */
    fun due(jobs: List<GenJob>, item: Long, ord: Int, history: String?): Int? {
        if (history == null) return null
        val mine = jobs.filter { it.category == CATEGORY && it.history == history }
            .mapNotNull { j -> parse(j.targetAsset)?.takeIf { it.first == item && it.second == ord }?.let { j to it.third } }
        fun newest(r: Int) = mine.filter { it.second == r }.map { it.first }.maxByOrNull { it.ordinal * 10 + it.attempt }
        val r1 = newest(1) ?: return 1
        val r2 = newest(2)
        // Review C1: a round left stale by a restore round trip (A -> B -> A) is planned again: the queue revives that same
        // job in its own save history (never a new one, never paid again), so the card is not stuck on its frame.
        if (r2 != null) return if (r2.state == GenState.STALE_DEPENDENCY) 2 else null
        if (r1.state == GenState.STALE_DEPENDENCY) return 1
        return if (mine.none { it.second == 1 && it.first.state == GenState.READY } && next(r1.state, 1) == Next.RETRY_GENTLE) 2 else null
    }

    private val _pictures = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Card id ([MediaCards.cardOf]) to the painted picture's file, for the card book (display only, D539 (5)). */
    val pictures: StateFlow<Map<String, String>> = _pictures

    private val pumpLock = Mutex()

    /**
     * Hobbies Test only (C1: the free mock route; C2 brings the paid route after P5-PICb2): plans the due picture of every
     * owned media card, runs the queue, plans the gentle round of refused ones, and publishes the READY pictures. Safe to
     * repeat (one job per card and round; an existing job is found, never asked again). Returns the published count.
     * Errors and a cancel propagate (the caller logs real errors); the published pictures then stay as they were.
     */
    suspend fun pump(c: Context): Int = pumpLock.withLock {
        if (!Generation.enabled || !MediaCards.approved) return 0
        val app = c.applicationContext
        val q = Generation.get(app) ?: return 0
        for (pass in 1..MAX_ROUNDS) {
            // Review C1: ownership is read again each pass (a card taken back meanwhile gets no new job).
            val owned = owned(app.rpgStore.state.value)
            val h = Generation.history(app) ?: return 0
            val jobs = q.jobs()
            val plan = owned.mapNotNull { (i, o) -> due(jobs, i, o, h)?.let { r -> request(i, o, r) } }
            plan.forEach { r -> q.plan(r) }
            // Review C1: the queue runs only when a card picture is waiting (opening the card book never moves other work).
            val waiting = q.jobs().any { it.category == CATEGORY && it.history == h && it.state.askable }
            if (!waiting) break
            repeat(3) { q.runOnce() }
        }
        coroutineContext.ensureActive()
        // Review C1: published only from a successful read (a failure or a cancel keeps the pictures shown so far).
        val h = Generation.history(app)
        val jobs = q.jobs()
        val lib = com.hobbies.tracker.pictures.Libraries.get(app)
        val out = HashMap<String, String>()
        for ((i, o) in owned(app.rpgStore.state.value)) {
            val j = picture(jobs, i, o, h) ?: continue
            val f = lib.openReady(j.targetAsset, j.storedVersion ?: j.targetVersion) ?: continue
            out[MediaCards.cardOf(i, o)] = f.path
        }
        coroutineContext.ensureActive()
        _pictures.value = out
        out.size
    }
}
