package com.hobbies.tracker.rpg

import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Status
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

/**
 * Media cards A (design `reports/MEDIA_CARDS_A_design.md`, D630–D634): one card of a title's frozen list. [ord] 1..30 is
 * its stable place in the list (never re-used); [step] 0/20/…/100 is where it unlocks (story order, D537); [route] one of
 * [MediaCards.ROUTES] (D633: fixed when the list is frozen). The name stays on the phone (never in the online row).
 */
@Serializable
data class MediaCard(
    val ord: Int,
    val name: String,
    val rarity: String,
    val step: Int,
    val route: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val spoiler: Boolean = false,
    /** Media cards C2 (format 31, D547 step 4): the settled tier reason, shown on the card's back. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val why: String = "",
    /** C2: 0–2 https sources for the tier (shown on the back). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val src: List<String> = emptyList(),
    /** C2: who the figure is and the scene to paint (kept for the later picture recipe; never shown as a spoiler). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val role: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val scene: String = "",
)

/** A title's frozen list (written once, [MediaCards.install]); [item] = the title's id, [at] = when it was written. */
@Serializable
data class MediaSet(val item: Long, val at: Long, val cards: List<MediaCard>, @EncodeDefault(EncodeDefault.Mode.NEVER) val v: Int = 1)

/**
 * One media card the hero got. [how]: `earn` (a reached step), `drop` (a random card a step of another title drew) or `buy`
 * (the title's shop pack, gold). [item]/[ord] name the card's list entry; [ev]/[evStep] the step that paid an `earn` or a
 * `drop` (for `earn` the card's own title and step). [gold]: what a `buy` cost. Kind and card are frozen at the grant, so a
 * redo after an Undo lands on the same card (like milestone cards, D227).
 */
@Serializable
data class MediaEnt(
    val id: String,
    val how: String,
    val item: Long,
    val ord: Int,
    val card: String,
    val at: Long,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val ev: Long = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val evStep: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val gold: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val day: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val revoked: Boolean = false,
)

/**
 * Media cards A: the phone-only block of the card book (format 30). [from] = switch-on moment (0 = off); [sets] the frozen
 * lists per title id; [base] the step a title had reached when it was first judged (steps up to it never pay, rule 5,
 * except the start); [ents] every media card granted. [Cards.forCloud] never sends this block (design §3).
 */
@Serializable
data class MediaBook(
    @EncodeDefault(EncodeDefault.Mode.NEVER) val from: Long = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val sets: Map<Long, MediaSet> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val base: Map<Long, Int> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val ents: Map<String, MediaEnt> = emptyMap(),
    /** ChatGPT F04: the step each title had reached when the last round judged it (what the shop sells from, under the lock). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val reached: Map<Long, Int> = emptyMap(),
    /** ChatGPT F05: drop ids whose draw found nothing (judged once: an old step never draws from a later, bigger pool). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val dry: List<String> = emptyList(),
) {
    val empty: Boolean get() = this == MediaBook()
}

/**
 * Media cards A rules (D535–D539, D570–D574, D630–D634). Pure (no Android), every rule unit-tested.
 *
 * - Start (step 0) = the title's first progress; steps 20/40/60/80/100 % of [Progress.fraction] (finished = 100).
 * - A reached step grants its EARNED cards (one copy each, a vault celebration) and draws one RANDOM card of another title
 *   that is unlocked and not owned yet (D631, fixed by the step's id and the hero seed).
 * - SHOP cards of reached steps (and EARNED cards of steps passed before the title was first judged) sell one at a time
 *   for the craft gold of their tier (D632); a purchase is final.
 * - Undo inside [Surprises.UNDO_WINDOW_MS]: a step no longer reached takes back what it granted; a redo gives the same.
 * - Ships switched off (D634): [APPROVED] false = nothing granted and a book holding grants is refused. Hobbies Test (the
 *   debug build, its own app and data) always has it on (review A-M1: a switch kept only in memory would make a saved
 *   block invalid after a restart and block its backups); without a list (only its test hook installs made-up ones)
 *   nothing happens there either.
 */
object MediaCards {
    /** D634: media grants are off in the app until part C supplies real lists (owner card). */
    const val APPROVED = false
    val approved: Boolean get() = APPROVED || BuildConfig.IS_TEST

    const val EARNED = "EARNED"
    const val SHOP = "SHOP"
    const val RANDOM = "RANDOM"
    val ROUTES = setOf(EARNED, SHOP, RANDOM)
    val HOWS = setOf("earn", "drop", "buy")
    val STEPS = listOf(0, 20, 40, 60, 80, 100)
    const val MAX_CARDS = 30
    /**
     * ChatGPT F03 (+ fix check L1): at most 200 titles = 6 000 media cards. A media card folds into 1-2 lines in normal use
     * (`media` or `buy`, `-undo`): ~12 000, under the card book's [Cards.MAX_FOLDED] 20 000. Only repeated online
     * recoveries can add up to 3 more per card (theoretical worst 30 000); the hero check then refuses backups (fails
     * closed, DEFERRED A-12). Media cards never enter `seen`; a full book's backup is a few MB (bound 50 MB).
     */
    const val MAX_TITLES = 200
    /** ChatGPT F06: no media start (or grant) can be older than this build (2026-12-01 00:00 UTC). */
    const val EARLIEST = 1_796_083_200_000L
    private const val MAX_DAY = 16
    const val MAX_NAME = 60
    const val MAX_DEITY = 3
    const val MAX_LEGENDARY = 4
    /** D632: a Deity is never sold (always EARNED); the shop's price per tier is the craft price ([Crafting.GOLD]). */
    fun price(r: Rarity): Int? = Crafting.GOLD[r]

    // ------------------------------------------------------------------ ids

    /** The card of a list entry (the same for every route; a redo, a drop or a buy all land on it). */
    fun cardOf(item: Long, ord: Int): String = Cards.cardOf(earnId(item, ord))
    fun earnId(item: Long, ord: Int): String = Ids.derived("ent", "card", "media", item, ord)
    fun buyId(item: Long, ord: Int): String = Ids.derived("ent", "card", "media-buy", item, ord)
    fun dropId(ev: Long, step: Int): String = Ids.derived("ent", "card", "media-drop", ev, "s$step")

    fun isMediaRef(ref: String): Boolean = ref.startsWith("ent:card:media:") || ref.startsWith("ent:card:media-drop:")
    fun isBuyRef(ref: String): Boolean = ref.startsWith("ent:card:media-buy:")
    /** Any claimed id this block owns (earn, drop or buy). */
    fun isAnyRef(ref: String): Boolean = isMediaRef(ref) || isBuyRef(ref)

    // ------------------------------------------------------------------ lists

    /**
     * D633: routes when a list is frozen. In each step's group (story order), a Deity is always EARNED; then the two highest
     * tiers are EARNED, the next two SHOP and the last RANDOM (small groups fill EARNED first). Input routes are ignored.
     */
    fun routed(cards: List<MediaCard>): List<MediaCard> {
        val out = HashMap<Int, String>()
        cards.groupBy { it.step }.forEach { (_, g) ->
            val order = g.withIndex().sortedWith(compareBy({ -Rarity.valueOf(it.value.rarity).ordinal }, { it.index }))
            var earned = 0; var shop = 0
            for ((_, c) in order) {
                val r = when {
                    c.rarity == Rarity.DEITY.name -> EARNED
                    earned < 2 -> EARNED
                    shop < 2 -> SHOP
                    else -> RANDOM
                }
                if (r == EARNED) earned++ else if (r == SHOP) shop++
                out[c.ord] = r
            }
        }
        return cards.map { it.copy(route = out[it.ord] ?: EARNED) }
    }

    /**
     * Writes a title's list once (rule 9). Refused (null) while switched off, when the list is invalid, or when a card of the
     * title's current list is already owned (a list never changes after that). Routes are set here ([routed]).
     */
    fun install(st: RpgState, item: Long, cards: List<MediaCard>, now: Long, approved: Boolean = this.approved): RpgState? {
        if (!approved || !Cards.active(st.cards) || item <= 0 || now < EARLIEST) return null
        // Review A-L3: checked before routing (an unknown tier must refuse, never throw).
        if (cards.any { c -> Rarity.entries.none { it.name == c.rarity } }) return null
        val set = MediaSet(item, now, routed(cards.sortedWith(compareBy({ it.step }, { it.ord }))))
        if (setProblem(item, set) != null) return null
        val m = st.cards.media
        // Review A-M2/B-M2: a list is never replaced once any card of it was granted, also a taken-back one (its frozen
        // entitlement points at the old list) or a drop of it on another title's step.
        if (m.ents.values.any { it.item == item || it.ev == item }) return null
        if (m.sets.size >= MAX_TITLES && item !in m.sets) return null
        if (m.dry.any { dropOf(it)?.first == item }) return null
        val from = if (m.from > 0) m.from else now
        if (now < from) return null
        // Fix check M1: copies of this list's cards with no record (left by an online recovery onto a phone without the
        // list, [align]) are released here (the card records book it); the rounds then pay each card once, by its rules.
        val stickers = st.stickers - set.cards.map { cardOf(item, it.ord) }.toSet()
        val out = st.copy(stickers = stickers, cards = st.cards.copy(media = m.copy(from = from, sets = (m.sets + (item to set)).toSortedMap())))
        // ChatGPT F03: the result must still be a hero its own backup check accepts (else nothing is written).
        return out.takeIf { candidateOk(st, it, now) }
    }

    /**
     * ChatGPT F06 (media cards C2): the list pass's freeze. Never replaces a title's frozen list, earned or not (a second
     * answer for the same title is refused); otherwise exactly [install].
     */
    fun installNew(st: RpgState, item: Long, cards: List<MediaCard>, now: Long): RpgState? =
        if (item in st.cards.media.sets) null else install(st, item, cards, now)

    // ------------------------------------------------------------------ steps

    /** The step a title has reached now (null = not started): 100 when finished, else the highest 20 % mark of its progress. */
    fun stepOf(i: Item): Int? {
        if (i.status == Status.FINISHED || i.finishedAt != null) return 100
        val f = Progress.fraction(i)?.takeIf { !it.isNaN() }?.coerceIn(0f, 1f)
        val started = i.startedAt != null || (f ?: 0f) > 0f
        if (!started) return null
        val pct = ((f ?: 0f) * 100).toInt().coerceIn(0, 100)
        return (pct / 20) * 20
    }

    /** What the step events due now are: (title, step) for every reached step not before its baseline (the start always). */
    private fun due(m: MediaBook, steps: Map<Long, Int>): List<Pair<Long, Int>> {
        val out = ArrayList<Pair<Long, Int>>()
        for ((item, s) in steps) {
            val base = m.base[item] ?: continue
            for (step in STEPS) if (step <= s && (step == 0 || step > base)) out += item to step
        }
        return out.sortedWith(compareBy({ it.second }, { it.first }))
    }

    /** One title's live step (only titles with a list). */
    private fun liveSteps(m: MediaBook, items: List<Item>): Map<Long, Int> =
        items.filter { it.id in m.sets }.mapNotNull { i -> stepOf(i)?.let { i.id to it } }.toMap()

    /**
     * One round (every hero save, after milestone cards; pure, same save): baselines for titles first seen, the reached
     * step of every judged title (ChatGPT F04: what the shop sells from), take-backs inside the Undo window, then each due
     * step grants its EARNED cards and one RANDOM drop, each with its vault line. ChatGPT F03: the result must be a hero its
     * own backup check accepts, else nothing of this round is written (no partial reward).
     */
    fun round(st: RpgState, items: List<Item>, now: Long, day: String?, calm: Boolean, approved: Boolean = this.approved): RpgState {
        val m0 = st.cards.media
        if (!approved || !Cards.active(st.cards) || m0.from <= 0 || now < m0.from || m0.sets.isEmpty()) return st
        val steps = liveSteps(m0, items)
        val judged = items.filter { it.id in m0.sets }.map { it.id }.toSet()
        // Baselines: a title judged for the first time keeps what it already reached (nothing before pays, but its start).
        val add = steps.filterKeys { it !in m0.base }
        val reached = (m0.reached.filterKeys { it !in judged } + steps).toSortedMap()
        val m1 = m0.copy(base = if (add.isEmpty()) m0.base else (m0.base + add).toSortedMap(), reached = if (reached == m0.reached) m0.reached else reached)
        var s = if (m1 == m0) st else st.copy(cards = st.cards.copy(media = m1))
        val dueSteps = due(m1, steps).toSet()
        // Take-backs: a step granted inside the Undo window that is no longer reached (only titles still judged). ChatGPT
        // F06: a grant from the future (the clock was set back) is never taken back; the window ends exactly at its length.
        val gone = HashSet<String>()
        for (e in m1.ents.values.sortedBy { it.id }) {
            if (e.revoked || e.how == "buy") continue
            val age = now - e.at
            if (age < 0 || age >= Surprises.UNDO_WINDOW_MS) continue
            if (e.ev !in judged || (e.ev to e.evStep) in dueSteps) continue
            s = revoke(s, e, now)
            gone += e.id
        }
        val fresh = ArrayList<MediaEnt>()
        for ((item, step) in dueSteps.sortedWith(compareBy({ it.second }, { it.first }))) {
            val set = s.cards.media.sets[item] ?: continue
            for (c in set.cards.filter { it.step == step && it.route == EARNED }) {
                val id = earnId(item, c.ord)
                if (id in s.claimed) continue
                val old = s.cards.media.ents[id]
                val ent = old?.copy(revoked = false, at = now, day = day) ?: MediaEnt(id, "earn", item, c.ord, cardOf(item, c.ord), now, item, step, day = day)
                s = grant(s, ent, now, day)
                fresh += ent
            }
            val did = dropId(item, step)
            // ChatGPT F05: a step whose draw found nothing was judged once; it never draws later (from a bigger pool).
            if (did in s.claimed || did in s.cards.media.dry) continue
            val old = s.cards.media.ents[did]
            if (old != null) {
                // ChatGPT F01: a drop is bound to its first card for good. A redo gives that card back only while nothing
                // else holds it; otherwise the drop stays taken back (it never turns into another card, so an online copy
                // that still holds the first card always means the same thing).
                if (free(s, old.card)) {
                    val ent = old.copy(revoked = false, at = now, day = day)
                    s = grant(s, ent, now, day); fresh += ent
                }
                continue
            }
            val ent = draw(s, steps, item, step, now, day)
            if (ent != null) { s = grant(s, ent, now, day); fresh += ent }
            else s = s.copy(cards = s.cards.copy(media = s.cards.media.let { it.copy(dry = (it.dry + did).sorted()) }))
        }
        val out = if (fresh.isEmpty() && gone.isEmpty()) s else {
            var v = Vault.revoke(s.vault, gone)
            for (e in fresh) v = Vault.big(v, Vault.idOf(e.id), e.id, moment(e, s.cards.media), calm, now)
            s.copy(vault = v)
        }
        if (out == st) return st
        return if (candidateOk(st, out, now)) out else st
    }

    /**
     * ChatGPT F07: a round may judge media cards only on the save and online hero it read: [save] was taken before the
     * round read the history (every round, with or without a mark), on the restore generation [restoreGen], and still
     * holds under the lock (no restore and no online replacement since). Otherwise the round leaves them (the next judges).
     */
    fun mayJudge(save: MarkGuard.Token?, restoreGen: Long, guard: MarkGuard): Boolean =
        save != null && save.restore == restoreGen && guard.still(save)

    /** Nothing holds [card] now: no copy and no live media card on it. */
    private fun free(st: RpgState, card: String): Boolean =
        (st.stickers[card] ?: 0) <= 0 && st.cards.media.ents.values.none { !it.revoked && it.card == card }

    /** D631: one RANDOM card of another title that is unlocked and not owned or held yet; fixed by the step id and seed. */
    private fun draw(st: RpgState, steps: Map<Long, Int>, item: Long, step: Int, now: Long, day: String?): MediaEnt? {
        val m = st.cards.media
        // ChatGPT F01: a card a taken-back drop is bound to stays that drop's (its redo may still give it back).
        val held = m.ents.values.filter { !it.revoked || it.how == "drop" }.map { it.card }.toSet()
        val pool = m.sets.values.filter { it.item != item }.flatMap { set ->
            val at = steps[set.item] ?: return@flatMap emptyList()
            set.cards.filter { it.route == RANDOM && it.step <= at }.map { set.item to it }
        }.filter { (i, c) -> cardOf(i, c.ord).let { k -> k !in held && (st.stickers[k] ?: 0) <= 0 } }
            .sortedWith(compareBy({ it.first }, { it.second.ord }))
        if (pool.isEmpty()) return null
        val id = dropId(item, step)
        val pick = pool[java.util.Random(st.seed xor Ledger.sha256(id).take(15).toLong(16)).nextInt(pool.size)]
        return MediaEnt(id, "drop", pick.first, pick.second.ord, cardOf(pick.first, pick.second.ord), now, item, step, day = day)
    }

    /**
     * ChatGPT F03: [after] (a media write on [before]) as the store would save it (ledger guard, card records, folds) must
     * pass the hero's own backup check; else the write is refused whole. Tests can replace the check ([checkForTest]).
     */
    fun candidateOk(before: RpgState, after: RpgState, now: Long): Boolean {
        val n = runCatching { Cards.note(Ledger.guard(before, after, now), now) }.getOrNull() ?: return false
        val check = checkForTest ?: { x: RpgState -> Cards.problem(x) }
        return runCatching { check(n) }.getOrDefault("check failed") == null
    }

    @Volatile internal var checkForTest: ((RpgState) -> String?)? = null

    private fun grant(st: RpgState, ent: MediaEnt, now: Long, day: String?): RpgState {
        val before = Ledger.ensure(st, now, "update")
        val s = before.copy(
            stickers = before.stickers + (ent.card to (before.stickers[ent.card] ?: 0) + 1),
            claimed = before.claimed + ent.id,
            cards = before.cards.copy(media = before.cards.media.copy(ents = before.cards.media.ents + (ent.id to ent))),
        )
        return Ledger.post(s, ent.id, Ledger.MEDIA_CARD, now, Bal(stickers = mapOf(ent.card to 1)), day = day)
    }

    private fun revoke(st: RpgState, e: MediaEnt, now: Long): RpgState {
        val n = (st.stickers[e.card] ?: 0) - 1
        val stickers = if (n > 0) st.stickers + (e.card to n) else st.stickers - e.card
        val m = st.cards.media
        val s = st.copy(stickers = stickers, claimed = st.claimed - e.id, cards = st.cards.copy(media = m.copy(ents = m.ents + (e.id to e.copy(revoked = true)))))
        val nth = st.ledger.entries.count { it.cls == Ledger.CORRECTION && it.link == e.id } + 1
        return Ledger.record(st, s, "undo:${e.id}:$nth", Ledger.CORRECTION, now, link = e.id)
    }

    /** The celebration of a media card. A spoiler card never says its name (D234). */
    private fun moment(e: MediaEnt, m: MediaBook): BigMoment {
        val c = m.sets[e.item]?.cards?.firstOrNull { it.ord == e.ord }
        val r = runCatching { Rarity.valueOf(c?.rarity.orEmpty()) }.getOrDefault(Rarity.COMMON)
        val name = if (c == null || c.spoiler) "A spoiler card" else c.name
        val what = when (e.how) { "drop" -> "Random drop"; else -> if (e.evStep == 0) "Started" else "${e.evStep} % done" }
        return BigMoment(Cards.CARD_MOMENT, "${r.label} media card!", "$name · $what", r.name, e.at)
    }

    // ------------------------------------------------------------------ shop (D632)

    /** One card the title's shop pack sells now (the first in story order), with its price; null = nothing waiting. */
    data class Offer(val item: Long, val ord: Int, val card: String, val rarity: Rarity, val gold: Int, val name: String, val spoiler: Boolean)

    /**
     * What a title's pack sells (in story order): unowned SHOP cards of reached steps, and EARNED cards of steps the title
     * passed before it was first judged (they can't be earned any more, design §4 rule 2). Never a Deity. ChatGPT F04: the
     * step sold from is the lower of [live] (the title as the caller read it) and the step the last round saved
     * ([MediaBook.reached], read under the store lock by [buy]), so an Undo judged after the caller's read always counts.
     */
    fun waiting(st: RpgState, item: Long, live: Int?): List<Offer> {
        val m = st.cards.media
        val set = m.sets[item] ?: return emptyList()
        val at = minOf(live ?: return emptyList(), m.reached[item] ?: return emptyList())
        val base = m.base[item] ?: return emptyList()
        return set.cards.filter { c ->
            c.step <= at && (c.route == SHOP || (c.route == EARNED && c.step in 1..base)) &&
                free(st, cardOf(item, c.ord)) && buyId(item, c.ord) !in st.claimed && buyId(item, c.ord) !in m.ents
        }.mapNotNull { c ->
            val r = Rarity.valueOf(c.rarity)
            price(r)?.let { Offer(item, c.ord, cardOf(item, c.ord), r, it, c.name, c.spoiler) }
        }
    }

    fun offer(st: RpgState, item: Long, live: Int?): Offer? = waiting(st, item, live).firstOrNull()

    sealed interface Result {
        data class Ok(val st: RpgState, val text: String) : Result
        data class No(val why: String) : Result
    }

    /** The purchase, on the hero under the store lock. [shown] = the offer the user confirmed; anything different refuses. */
    fun buy(st: RpgState, shown: Offer, live: Int?, now: Long, approved: Boolean = this.approved): Result {
        if (!approved || st.cards.media.from <= 0 || !Cards.active(st.cards)) return Result.No("Media cards aren't switched on yet.")
        // Review A-M3/B-L1 + ChatGPT F06: a clock set back before the start can't write a purchase the backup check refuses.
        if (now < st.cards.media.from || now < EARLIEST) return Result.No("Your phone's clock looks wrong. Check the date and try again.")
        val q = offer(st, shown.item, live) ?: return Result.No("Nothing waits in this pack now.")
        if (q != shown) return Result.No("Something changed. Look at the price again.")
        if (st.gold < q.gold) return Result.No("You need ${q.gold} gold.")
        val id = buyId(q.item, q.ord)
        if (id in st.claimed || st.cards.media.ents[id] != null) return Result.No("You already bought this card.")
        val ent = MediaEnt(id, "buy", q.item, q.ord, q.card, now, gold = q.gold)
        val before = Ledger.ensure(st, now, "update")
        val after = before.copy(
            gold = before.gold - q.gold,
            stickers = before.stickers + (q.card to (before.stickers[q.card] ?: 0) + 1),
            claimed = before.claimed + id,
            cards = before.cards.copy(media = before.cards.media.copy(ents = before.cards.media.ents + (id to ent))),
        )
        val out = Ledger.record(before, after, id, Ledger.SPEND, now)
        // ChatGPT F03: never a purchase the hero's own backup check would refuse (nothing is spent then).
        if (!candidateOk(st, out, now)) return Result.No("Your card book is full. Nothing was spent.")
        return Result.Ok(out, if (q.spoiler) "You got a spoiler card." else "You got ${q.name}.")
    }

    // ------------------------------------------------------------------ online copy, display

    /**
     * After the online copy replaced the hero (its claims and counts; the phone keeps its own lists). ChatGPT F01/F02, the
     * cloud-recovery rule: the phone's media records decide, each matched to the copy's claims, so the result always
     * passes [problem]:
     * 1. an earn or drop follows the claims (held when claimed, taken back when not); a drop keeps its one card (F01);
     * 2. a buy the copy doesn't claim never happened there (its gold comes from that copy too): it goes;
     * 3. a claim the phone has no record of is rebuilt when the phone's list proves it (an earn of a step that can pay, a
     *    buy at its price; then held, without a celebration), else it is released (a drop can't be rebuilt: its card is
     *    unknown; a later round judges that step again, once);
     * 4. never two live records on one card (the oldest stays; the others are taken back with their claims);
     * 5. each media card's count is its live records (0 or 1); the store's card records explain any change.
     * Nothing is paid; vault lines follow (a re-held card's line comes back as seen).
     */
    fun align(st: RpgState): RpgState {
        val m = st.cards.media
        val refs = st.claimed.filter { isAnyRef(it) }
        if (m.ents.isEmpty() && refs.isEmpty()) return st
        var ents = m.ents.toMutableMap()
        var claimed = st.claimed
        // 1 + 2
        for (e in m.ents.values) when {
            e.how == "buy" && e.id !in claimed -> ents.remove(e.id)
            e.how != "buy" && e.revoked == (e.id in claimed) -> ents[e.id] = e.copy(revoked = !e.revoked)
        }
        // 3
        for (id in refs.sorted()) {
            val e = ents[id]
            if (e != null && !e.revoked) continue
            val rebuilt = if (e == null) rebuild(m, id) else null
            if (rebuilt != null) ents[id] = rebuilt else claimed = claimed - id
        }
        val orphan = (refs - ents.filterValues { !it.revoked }.keys).mapNotNull { (earnOf(it) ?: buyOf(it))?.let { (i, o) -> cardOf(i, o) } }.toSet()
        // 4
        ents.values.filter { !it.revoked }.groupBy { it.card }.values.filter { it.size > 1 }.forEach { g ->
            g.sortedWith(compareBy({ it.at }, { it.id })).drop(1).forEach { x ->
                claimed = claimed - x.id
                if (x.how == "buy") ents.remove(x.id) else ents[x.id] = x.copy(revoked = true)
            }
        }
        // 5
        val live = ents.values.filter { !it.revoked }.groupingBy { it.card }.eachCount()
        val stickers = st.stickers.toMutableMap()
        // Fix check M1: a released earn or buy (no list on this phone) takes its copy with it, so nothing unexplained stays.
        for (k in orphan) if ((live[k] ?: 0) == 0) stickers.remove(k)
        for (set in m.sets.values) for (c in set.cards) {
            val k = cardOf(set.item, c.ord)
            val n = live[k] ?: 0
            if (n > 0) stickers[k] = n else stickers.remove(k)
        }
        val newEnts = ents.toSortedMap()
        if (newEnts == m.ents && claimed == st.claimed && stickers == st.stickers) return st
        val was = m.ents.values.filter { !it.revoked }.map { it.id }.toSet()
        val now = newEnts.values.filter { !it.revoked }.map { it.id }.toSet()
        var v = Vault.revoke(st.vault, was - now)
        // Review A-L7: a card the online copy holds again gets its own line back, already seen (like Cards.alignEnts).
        for (id0 in (now - was).sorted()) {
            val e = newEnts.getValue(id0)
            val id = Vault.idOf(e.id)
            val line = v.entries.firstOrNull { it.id == id }
            if (line != null && line.state != Vault.REVOKED) continue
            val mo = moment(e, m)
            v = Vault.put(v, VaultEntry(id, e.id, mo.kind, e.at, Vault.REVEALED, Vault.levelFor(mo.kind), mo.title, mo.text, mo.rarity, mo.sticker, big = true))
        }
        return st.copy(stickers = stickers, claimed = claimed, cards = st.cards.copy(media = m.copy(ents = newEnts)), vault = v)
    }

    /** Rule 3 of [align]: the record a claimed earn or buy id stands for, when the phone's list proves it; else null. */
    private fun rebuild(m: MediaBook, id: String): MediaEnt? {
        earnOf(id)?.let { (item, ord) ->
            val set = m.sets[item] ?: return null
            val c = set.cards.firstOrNull { it.ord == ord && it.route == EARNED } ?: return null
            val base = m.base[item] ?: return null
            if (c.step != 0 && c.step <= base) return null
            return MediaEnt(id, "earn", item, ord, cardOf(item, ord), maxOf(set.at, m.from), item, c.step)
        }
        buyOf(id)?.let { (item, ord) ->
            val set = m.sets[item] ?: return null
            val c = set.cards.firstOrNull { it.ord == ord } ?: return null
            if (!buyable(m, item, c)) return null
            val gold = price(Rarity.valueOf(c.rarity)) ?: return null
            return MediaEnt(id, "buy", item, ord, cardOf(item, ord), maxOf(set.at, m.from), gold = gold)
        }
        return null
    }

    /** A card the title's pack can sell: SHOP, or EARNED of a step passed before the first judgement (never a Deity). */
    private fun buyable(m: MediaBook, item: Long, c: MediaCard): Boolean {
        val base = m.base[item] ?: return false
        return c.rarity != Rarity.DEITY.name && (c.route == SHOP || (c.route == EARNED && c.step in 1..base))
    }

    private fun pair(id: String, prefix: String): Pair<Long, String>? {
        if (!id.startsWith(prefix)) return null
        val p = id.removePrefix(prefix).split(':')
        if (p.size != 2) return null
        val a = p[0].toLongOrNull()?.takeIf { it > 0 && it.toString() == p[0] } ?: return null
        return a to p[1]
    }

    /** (title, ord) of an earn id; null for anything else. */
    fun earnOf(id: String): Pair<Long, Int>? = pair(id, "ent:card:media:")?.let { (i, o) -> o.toIntOrNull()?.takeIf { it in 1..MAX_CARDS && earnId(i, it) == id }?.let { i to it } }
    /** (title, ord) of a buy id; null for anything else. */
    fun buyOf(id: String): Pair<Long, Int>? = pair(id, "ent:card:media-buy:")?.let { (i, o) -> o.toIntOrNull()?.takeIf { it in 1..MAX_CARDS && buyId(i, it) == id }?.let { i to it } }
    /** (title, step) of a drop id; null for anything else. */
    fun dropOf(id: String): Pair<Long, Int>? = pair(id, "ent:card:media-drop:")?.let { (i, sx) -> sx.removePrefix("s").toIntOrNull()?.takeIf { it in STEPS && dropId(i, it) == id }?.let { i to it } }

    /** Part B's shelf, fed from the save: each title with a list, its reached step and routes (passed EARNED = shop). */
    fun titles(st: RpgState, items: List<Item>): List<MediaShelf.Title> {
        val m = st.cards.media
        if (m.sets.isEmpty()) return emptyList()
        val byId = items.associateBy { it.id }
        return m.sets.values.mapNotNull { set ->
            val i = byId[set.item] ?: return@mapNotNull null
            val step = stepOf(i)
            val base = m.base[set.item] ?: -1
            MediaShelf.Title("t${set.item}", i.title, step ?: -1, set.cards.map { c ->
                val route = when {
                    // Review A-L2: a Deity is never sold, so a passed one stays "earned" (out of reach, DEFERRED A-5).
                    c.route == EARNED && c.step in 1..base && c.rarity != Rarity.DEITY.name -> MediaShelf.Route.SHOP
                    else -> MediaShelf.Route.valueOf(c.route)
                }
                MediaShelf.Card(cardOf(set.item, c.ord), c.name, Rarity.valueOf(c.rarity), c.step, route, c.spoiler, c.why, c.src)
            })
        }.sortedBy { it.title.lowercase() }
    }

    /** Feeds part B's shelf from the saved lists (only while switched on and something is saved; display only). */
    fun publish(st: RpgState, items: List<Item>) {
        // ChatGPT F09: a save without lists (an empty restore, a replaced hero) clears the shelves an earlier save published;
        // only Hobbies Test's made-up part B shelves (not `t<id>`) stay.
        MediaShelf.sets = if (approved && st.cards.media.sets.isNotEmpty()) titles(st, items) else MediaShelf.sets.filter { itemOf(it.key) == null }
    }

    /** The item id of a shelf title key (`t<id>`, [titles]); null for anything else (Hobbies Test's made-up B shelves). */
    fun itemOf(key: String): Long? = key.removePrefix("t").takeIf { key.startsWith("t") }?.toLongOrNull()

    // ------------------------------------------------------------------ checks (backup, restore, load)

    private val CTRL = Regex("[\\p{Cntrl}]")

    fun setProblem(item: Long, s: MediaSet): String? {
        if (s.item != item || item <= 0 || s.v != 1 || s.at < 0) return "a media card list whose id doesn't match it"
        if (s.cards.isEmpty() || s.cards.size > MAX_CARDS) return "a media card list of the wrong size"
        if (s.cards.map { it.ord }.toSet().size != s.cards.size) return "a media card list with a repeated card"
        for (c in s.cards) {
            if (c.ord !in 1..MAX_CARDS || c.step !in STEPS || c.route !in ROUTES) return "an invalid media card"
            if (runCatching { Rarity.valueOf(c.rarity) }.isFailure) return "a media card of an unknown rarity"
            if (c.name.isBlank() || c.name.length > MAX_NAME || CTRL.containsMatchIn(c.name)) return "a media card with an invalid name"
            if (c.rarity == Rarity.DEITY.name && c.route != EARNED) return "a media card for sale that can't be sold"
            textProblem(c)?.let { return it }
        }
        if (s.cards.count { it.rarity == Rarity.DEITY.name } > MAX_DEITY) return "a media card list with too many Deity cards"
        if (s.cards.count { it.rarity == Rarity.LEGENDARY.name } > MAX_LEGENDARY) return "a media card list with too many Legendary cards"
        if (routed(s.cards) != s.cards) return "a media card list with changed routes"
        return null
    }

    /** C2 (format 31): the card's back texts. Empty = not given (a v30 list); given = clean and in range. */
    private val TEXT_BAD = Regex("[\\p{Cntrl}\\p{Cf}\\p{Zl}\\p{Zp}]")
    /** ChatGPT F03: the gateway's own link rule (finance/recipes.mjs `urlOk`) plus a valid host; shared by reading and saving. */
    private val SRC = Regex("^https://([A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*)(/[\\x21-\\x7e]*)?$")
    const val MAX_LINK = 200

    /** A source link the app keeps: https, a valid non-empty host (no user info, no port), printable ASCII, ≤ [MAX_LINK]. */
    fun sourceOk(s: String): Boolean = s.length <= MAX_LINK && SRC.matches(s)

    /** The link's host name, for display (null = not a valid source). */
    fun sourceHost(s: String): String? = if (sourceOk(s)) SRC.matchEntire(s)!!.groupValues[1] else null
    const val MAX_WHY = 200
    const val MAX_ROLE = 120
    const val MAX_SCENE = 200
    const val MAX_SRC = 2

    fun textProblem(c: MediaCard): String? {
        fun bad(t: String, max: Int) = t.length > max || TEXT_BAD.containsMatchIn(t) || (t.isNotEmpty() && t.isBlank()) || t != t.trim()
        if (bad(c.why, MAX_WHY) || bad(c.role, MAX_ROLE) || bad(c.scene, MAX_SCENE)) return "a media card with an invalid back text"
        if (c.src.size > MAX_SRC || c.src.toSet().size != c.src.size || c.src.any { !sourceOk(it) }) return "a media card with an invalid source"
        return null
    }

    /** C2: whether a card carries any format-31 field. */
    fun hasBack(c: MediaCard) = c.why.isNotEmpty() || c.src.isNotEmpty() || c.role.isNotEmpty() || c.scene.isNotEmpty()

    /** ChatGPT F02: the most records a valid block can hold (every card earned or bought once, one drop per step). */
    const val MAX_ENTS = MAX_TITLES * (2 * MAX_CARDS + 6)

    /**
     * Whether a saved media block is valid (null) or what is wrong with it; a damaged block refuses the whole backup.
     * ChatGPT F02: besides shape, every record must be one the rules can make: an earn of a step that can pay, a drop of a
     * judged step that can pay, a buy of a card the pack sells at its price, at most one live record per card, lists in
     * story order, baselines / reached steps / judged-empty steps only for titles with a list.
     */
    fun problem(c: CardBook, approved: Boolean = this.approved): String? {
        val m = c.media
        if (m.empty) return null
        if (!approved) return "media cards from a newer version of Hobbies"
        if (!Cards.active(c)) return "media cards without a card book"
        if (m.from <= 0) return "media cards without a start"
        if (m.from < EARLIEST) return "media cards from before they existed"
        if (m.sets.size > MAX_TITLES || m.base.size > MAX_TITLES || m.reached.size > MAX_TITLES || m.ents.size > MAX_ENTS ||
            m.dry.size > MAX_TITLES * STEPS.size) return "a media card book that is too large"
        for ((k, s) in m.sets) {
            setProblem(k, s)?.let { return it }
            if (s.at < m.from) return "a media card list from before media cards started"
            if (s.cards != s.cards.sortedWith(compareBy({ it.step }, { it.ord }))) return "a media card list out of story order"
        }
        if (m.base.any { (k, v) -> k <= 0 || v !in STEPS || k !in m.sets }) return "an invalid media card baseline"
        if (m.reached.any { (k, v) -> k <= 0 || v !in STEPS || k !in m.sets || k !in m.base }) return "an invalid media card step"
        if (m.dry != m.dry.distinct().sorted()) return "an invalid list of judged media steps"
        for (d in m.dry) {
            val (ev, step) = dropOf(d) ?: return "an invalid list of judged media steps"
            if (!paysAt(m, ev, step) || d in m.ents) return "an invalid list of judged media steps"
        }
        for ((id, e) in m.ents) {
            if (e.id != id || e.how !in HOWS || e.at < m.from || e.gold < 0 || (e.day?.length ?: 0) > MAX_DAY) return "a media card whose id doesn't match it"
            val set = m.sets[e.item] ?: return "a media card without its list"
            val cd = set.cards.firstOrNull { it.ord == e.ord } ?: return "a media card without its list"
            if (e.card != cardOf(e.item, e.ord)) return "a media card whose id doesn't match it"
            when (e.how) {
                "earn" -> if (id != earnId(e.item, e.ord) || cd.route != EARNED || e.ev != e.item || e.evStep != cd.step || e.gold != 0 ||
                    !paysAt(m, e.item, cd.step)) return "a media card that doesn't match its list"
                "drop" -> if (id != dropId(e.ev, e.evStep) || cd.route != RANDOM || e.ev == e.item || e.ev !in m.sets || e.evStep !in STEPS || e.gold != 0 ||
                    !paysAt(m, e.ev, e.evStep)) return "a media card that doesn't match its list"
                "buy" -> {
                    if (id != buyId(e.item, e.ord) || e.revoked || e.ev != 0L || e.evStep != 0) return "a media card that doesn't match its list"
                    if (!buyable(m, e.item, cd) || e.gold != price(Rarity.valueOf(cd.rarity))) return "a bought media card at the wrong price"
                }
            }
        }
        if (m.ents.values.filter { !it.revoked }.groupBy { it.card }.any { it.value.size > 1 }) return "a media card held twice"
        return null
    }

    /** A step of [item] that pays: judged ([MediaBook.base] known) and the start or past the baseline (rule 5). */
    private fun paysAt(m: MediaBook, item: Long, step: Int): Boolean {
        val base = m.base[item] ?: return false
        return step in STEPS && (step == 0 || step > base)
    }

    /**
     * Hero-level check (ChatGPT F02): every record's claim matches it, every media claim has its live record (both
     * directions; [align] is the recovery rule for an online copy), and every card of a list has exactly as many copies as
     * live records (nothing else gives or spends a media card: crafting only uses sticker cards).
     */
    fun problem(st: RpgState, approved: Boolean = this.approved): String? {
        problem(st.cards, approved)?.let { return it }
        val m = st.cards.media
        for (e in m.ents.values) if ((e.id in st.claimed) == e.revoked) return "a media card whose claim doesn't match it"
        for (id in st.claimed) if (isAnyRef(id) && m.ents[id]?.revoked != false) return "a media card claim without its card"
        val live = m.ents.values.filter { !it.revoked }.groupingBy { it.card }.eachCount()
        for (set in m.sets.values) for (c in set.cards) {
            val k = cardOf(set.item, c.ord)
            if ((st.stickers[k] ?: 0) != (live[k] ?: 0)) return "a media card count that doesn't match its records"
        }
        return null
    }

    /**
     * Hobbies Test only (ChatGPT F10): takes back every live media card of the titles [only] (all when null) with its claim,
     * copy and a ledger correction, then removes those titles' lists and records. Never used by the app.
     */
    internal fun wipe(st: RpgState, now: Long, only: Set<Long>? = null): RpgState {
        val m = st.cards.media
        if (m.empty && st.claimed.none { isAnyRef(it) }) return st
        fun hit(i: Long) = only == null || i in only
        var s = Ledger.ensure(st, now, "update")
        val gone = HashSet<String>()
        for (e in m.ents.values.sortedBy { it.id }) if (!e.revoked && (hit(e.item) || hit(e.ev))) { s = revoke(s, e, now); gone += e.id }
        val mm = s.cards.media
        val sets = mm.sets.filterKeys { !hit(it) }
        val left = if (sets.isEmpty()) MediaBook() else mm.copy(
            sets = sets.toSortedMap(), base = mm.base.filterKeys { !hit(it) }.toSortedMap(), reached = mm.reached.filterKeys { !hit(it) }.toSortedMap(),
            ents = mm.ents.filterValues { !hit(it.item) && !hit(it.ev) }.toSortedMap(), dry = mm.dry.filter { d -> dropOf(d)?.first?.let { !hit(it) } ?: false },
        )
        val claimed = if (left.empty) s.claimed.filterNot { isAnyRef(it) }.toSet() else s.claimed
        return s.copy(claimed = claimed, cards = s.cards.copy(media = left), vault = Vault.revoke(s.vault, gone))
    }
}
