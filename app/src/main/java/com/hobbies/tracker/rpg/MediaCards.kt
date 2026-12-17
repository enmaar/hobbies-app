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
    const val MAX_TITLES = 2000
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
        if (!approved || !Cards.active(st.cards) || item <= 0) return null
        // Review A-L3: checked before routing (an unknown tier must refuse, never throw).
        if (cards.any { c -> Rarity.entries.none { it.name == c.rarity } }) return null
        val set = MediaSet(item, now, routed(cards.sortedWith(compareBy({ it.step }, { it.ord }))))
        if (setProblem(item, set) != null) return null
        val m = st.cards.media
        // Review A-M2/B-M2: a list is never replaced once any card of it was granted, also a taken-back one (its frozen
        // entitlement points at the old list) or a drop of it on another title's step.
        if (m.ents.values.any { it.item == item || it.ev == item }) return null
        if (m.sets.size >= MAX_TITLES && item !in m.sets) return null
        val from = if (m.from > 0) m.from else now
        return st.copy(cards = st.cards.copy(media = m.copy(from = from, sets = (m.sets + (item to set)).toSortedMap())))
    }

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
     * One round (every hero save, after milestone cards; pure, same save): baselines for titles first seen, take-backs inside
     * the Undo window, then each due step grants its EARNED cards and one RANDOM drop, each with its vault line.
     */
    fun round(st: RpgState, items: List<Item>, now: Long, day: String?, calm: Boolean, approved: Boolean = this.approved): RpgState {
        val m0 = st.cards.media
        if (!approved || !Cards.active(st.cards) || m0.from <= 0 || now < m0.from || m0.sets.isEmpty()) return st
        val steps = liveSteps(m0, items)
        // Baselines: a title judged for the first time keeps what it already reached (nothing before pays, but its start).
        val add = steps.filterKeys { it !in m0.base }
        val m1 = if (add.isEmpty()) m0 else m0.copy(base = (m0.base + add).toSortedMap())
        var s = if (m1 === m0) st else st.copy(cards = st.cards.copy(media = m1))
        val dueSteps = due(m1, steps).toSet()
        val judged = items.filter { it.id in m1.sets }.map { it.id }.toSet()
        // Take-backs: a step granted inside the Undo window that is no longer reached (only titles still judged).
        val gone = HashSet<String>()
        for (e in m1.ents.values.sortedBy { it.id }) {
            if (e.revoked || e.how == "buy" || now - e.at >= Surprises.UNDO_WINDOW_MS) continue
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
            if (did !in s.claimed) {
                val old = s.cards.media.ents[did]
                // Review A-L6: a redo lands on the same card unless it is now owned or held another way (then a fresh draw).
                val keep = old?.takeIf { o -> (s.stickers[o.card] ?: 0) <= 0 && s.cards.media.ents.values.none { it.id != o.id && !it.revoked && it.card == o.card } }
                val ent = keep?.copy(revoked = false, at = now, day = day) ?: draw(s, steps, item, step, now, day)
                if (ent != null) { s = grant(s, ent, now, day); fresh += ent }
            }
        }
        if (fresh.isEmpty() && gone.isEmpty()) return s
        var v = Vault.revoke(s.vault, gone)
        for (e in fresh) v = Vault.big(v, Vault.idOf(e.id), e.id, moment(e, s.cards.media), calm, now)
        return s.copy(vault = v)
    }

    /** D631: one RANDOM card of another title that is unlocked and not owned or held yet; fixed by the step id and seed. */
    private fun draw(st: RpgState, steps: Map<Long, Int>, item: Long, step: Int, now: Long, day: String?): MediaEnt? {
        val m = st.cards.media
        val held = m.ents.values.filter { !it.revoked }.map { it.card }.toSet()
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
     * passed before it was first judged (they can't be earned any more, design §4 rule 2). Never a Deity.
     */
    fun waiting(st: RpgState, item: Long, step: Int?): List<Offer> {
        val m = st.cards.media
        val set = m.sets[item] ?: return emptyList()
        val at = step ?: return emptyList()
        val base = m.base[item] ?: return emptyList()
        return set.cards.filter { c ->
            c.step <= at && (c.route == SHOP || (c.route == EARNED && c.step in 1..base)) &&
                (st.stickers[cardOf(item, c.ord)] ?: 0) <= 0 && buyId(item, c.ord) !in st.claimed
        }.mapNotNull { c ->
            val r = Rarity.valueOf(c.rarity)
            price(r)?.let { Offer(item, c.ord, cardOf(item, c.ord), r, it, c.name, c.spoiler) }
        }
    }

    fun offer(st: RpgState, item: Long, step: Int?): Offer? = waiting(st, item, step).firstOrNull()

    sealed interface Result {
        data class Ok(val st: RpgState, val text: String) : Result
        data class No(val why: String) : Result
    }

    /** The purchase, on the hero under the store lock. [shown] = the offer the user confirmed; anything different refuses. */
    fun buy(st: RpgState, shown: Offer, step: Int?, now: Long, approved: Boolean = this.approved): Result {
        if (!approved || st.cards.media.from <= 0) return Result.No("Media cards aren't switched on yet.")
        // Review A-M3/B-L1: a clock set back before the start can't write a purchase the backup check would refuse.
        if (now < st.cards.media.from) return Result.No("Your phone's clock looks wrong. Check the date and try again.")
        val q = offer(st, shown.item, step) ?: return Result.No("Nothing waits in this pack now.")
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
        return Result.Ok(Ledger.record(before, after, id, Ledger.SPEND, now), if (q.spoiler) "You got a spoiler card." else "You got ${q.name}.")
    }

    // ------------------------------------------------------------------ online copy, display

    /** After the online copy replaced the hero: each earn/drop follows the claims (held when claimed, revoked when not). */
    fun align(st: RpgState): RpgState {
        val m = st.cards.media
        if (m.ents.isEmpty()) return st
        val flip = m.ents.values.filter { it.how != "buy" && it.revoked == (it.id in st.claimed) }
        // A buy the online copy doesn't know never happened there (its gold and card come from that copy too): it goes,
        // so the card can be bought again with that copy's gold. Never paid twice: the claim and the copy go together.
        val buys = m.ents.values.filter { it.how == "buy" && it.id !in st.claimed }.map { it.id }.toSet()
        if (flip.isEmpty() && buys.isEmpty()) return st
        val ents = (m.ents + flip.associate { it.id to it.copy(revoked = !it.revoked) }) - buys
        var v = Vault.revoke(st.vault, flip.filter { !it.revoked }.map { it.id }.toSet())
        // Review A-L7: a card the online copy holds again gets its own line back, already seen (like Cards.alignEnts).
        for (e in flip.filter { it.revoked }.sortedBy { it.id }) {
            val id = Vault.idOf(e.id)
            val line = v.entries.firstOrNull { it.id == id }
            if (line != null && line.state != Vault.REVOKED) continue
            val mo = moment(e, m)
            v = Vault.put(v, VaultEntry(id, e.id, mo.kind, e.at, Vault.REVEALED, Vault.levelFor(mo.kind), mo.title, mo.text, mo.rarity, mo.sticker, big = true))
        }
        return st.copy(cards = st.cards.copy(media = m.copy(ents = ents)), vault = v)
    }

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
                MediaShelf.Card(cardOf(set.item, c.ord), c.name, Rarity.valueOf(c.rarity), c.step, route, c.spoiler)
            })
        }.sortedBy { it.title.lowercase() }
    }

    /** Feeds part B's shelf from the saved lists (only while switched on and something is saved; display only). */
    fun publish(st: RpgState, items: List<Item>) {
        if (approved && st.cards.media.sets.isNotEmpty()) MediaShelf.sets = titles(st, items)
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
        }
        if (s.cards.count { it.rarity == Rarity.DEITY.name } > MAX_DEITY) return "a media card list with too many Deity cards"
        if (s.cards.count { it.rarity == Rarity.LEGENDARY.name } > MAX_LEGENDARY) return "a media card list with too many Legendary cards"
        if (routed(s.cards) != s.cards) return "a media card list with changed routes"
        return null
    }

    /** Whether a saved media block is valid (null) or what is wrong with it; a damaged block refuses the whole backup. */
    fun problem(c: CardBook, approved: Boolean = this.approved): String? {
        val m = c.media
        if (m.empty) return null
        if (!approved) return "media cards from a newer version of Hobbies"
        if (!Cards.active(c)) return "media cards without a card book"
        if (m.from <= 0) return "media cards without a start"
        if (m.sets.size > MAX_TITLES || m.base.size > MAX_TITLES || m.ents.size > MAX_TITLES * MAX_CARDS * 3) return "a media card book that is too large"
        for ((k, s) in m.sets) setProblem(k, s)?.let { return it }
        if (m.base.any { (k, v) -> k <= 0 || v !in STEPS || k !in m.sets }) return "an invalid media card baseline"
        for ((id, e) in m.ents) {
            if (e.id != id || e.how !in HOWS || e.at < m.from || e.gold < 0 || (e.day?.length ?: 0) > 16) return "a media card whose id doesn't match it"
            val set = m.sets[e.item] ?: return "a media card without its list"
            val c = set.cards.firstOrNull { it.ord == e.ord } ?: return "a media card without its list"
            if (e.card != cardOf(e.item, e.ord)) return "a media card whose id doesn't match it"
            when (e.how) {
                "earn" -> if (id != earnId(e.item, e.ord) || c.route != EARNED || e.ev != e.item || e.evStep != c.step || e.gold != 0) return "a media card that doesn't match its list"
                "drop" -> if (id != dropId(e.ev, e.evStep) || c.route != RANDOM || e.ev == e.item || e.ev !in m.sets || e.evStep !in STEPS || e.gold != 0) return "a media card that doesn't match its list"
                "buy" -> {
                    if (id != buyId(e.item, e.ord) || e.revoked || e.ev != 0L || e.evStep != 0) return "a media card that doesn't match its list"
                    val r = Rarity.valueOf(c.rarity)
                    if (!(c.route == SHOP || c.route == EARNED) || e.gold != price(r)) return "a bought media card at the wrong price"
                }
            }
        }
        return null
    }

    /** Hero-level check: every earn/drop/buy's claim matches it. */
    fun problem(st: RpgState, approved: Boolean = this.approved): String? {
        problem(st.cards, approved)?.let { return it }
        for (e in st.cards.media.ents.values) if ((e.id in st.claimed) == e.revoked) return "a media card whose claim doesn't match it"
        return null
    }
}
