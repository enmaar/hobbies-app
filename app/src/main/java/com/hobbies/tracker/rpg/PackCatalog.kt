package com.hobbies.tracker.rpg

/**
 * P5-14b (D238, D478): the cards of the installed card packs as the rest of the app sees them, built from the
 * [CardPacks.Registry] whenever it changes (start-up, install, update, remove, drop switch, restore). Pure; the phone
 * fills it from `card-packs/registry.json` ([com.hobbies.tracker.rpg.CardPackStore]).
 *
 * - [byId]: every card any installed or removed pack ever had (so an owned retired card always shows; never deleted).
 * - [current]: the cards of installed packs' newest versions (the card book lists these, owned or not, and they can be
 *   crafted). Retired and removed cards show only while owned.
 * - [pool]: the earned drop pool of one rarity for an event decided at a moment (the registry's drop steps).
 */
object PackCatalog {
    /** The tag colour of pack collections (the app's warm gold accent). */
    const val FRAME = 0xFFE3C58BL

    /** Everything the catalog knows, replaced as one piece (a reader never sees half of a change). */
    private class Snap(
        val registry: CardPacks.Registry = CardPacks.Registry(),
        val byId: Map<String, Sticker> = emptyMap(),
        val current: List<Sticker> = emptyList(),
        val bySet: Map<String, List<Sticker>> = emptyMap(),
        val labels: Map<String, String> = emptyMap(),
    )
    @Volatile private var snap = Snap()
    val registry: CardPacks.Registry get() = snap.registry
    val byId: Map<String, Sticker> get() = snap.byId
    val current: List<Sticker> get() = snap.current
    /** Set when the phone's registry file can't be read: shown on the Card packs page; nothing is installed meanwhile. */
    @Volatile var problem: String? = null

    /** Fills the catalog from [r]; [fileOf] gives a picture's checked library file by its SHA-256 (null = missing). */
    @Synchronized
    fun load(r: CardPacks.Registry, fileOf: (String) -> String? = { null }) {
        val all = LinkedHashMap<String, Sticker>()
        val cur = ArrayList<Sticker>()
        val sets = HashMap<String, MutableList<Sticker>>()
        val lab = HashMap<String, String>()
        for (p in r.packs.sortedBy { it.ns }) {
            val titles = p.sets.associate { it.id to it.title }
            p.sets.forEach { lab["${p.ns}/${it.id}"] = it.title }
            for (c in p.cards) {
                val kind = Kind.entries.firstOrNull { it.name == c.kind } ?: Kind.CHARACTER
                val rarity = Rarity.entries.firstOrNull { it.name == c.rarity } ?: Rarity.COMMON
                val s = Sticker(
                    id = CardPacks.fullId(p.ns, c.id), set = null, name = c.name, kind = kind, rarity = rarity,
                    icon = kind.emoji, asset = null, pack = p.ns, packSet = c.set, packLabel = titles[c.set] ?: p.title,
                    file = fileOf(c.sha256), retired = c.retired || !p.installed, spoiler = c.spoiler, mythic = c.mythic,
                )
                all[s.id] = s
                if (!s.retired) { cur += s; sets.getOrPut(s.collection) { ArrayList() } += s }
            }
        }
        snap = Snap(r, all, cur, sets, lab)
    }

    fun clear() = load(CardPacks.Registry())

    /** The current cards of one pack set. */
    fun inSet(ns: String, set: String): List<Sticker> = snap.bySet["$ns/$set"].orEmpty()

    /** The label of a pack collection key (`<ns>/<set>`), or null. */
    fun label(collection: String): String? = snap.labels[collection]

    /** True for a card that can be crafted (P5-14): a current card of an installed pack (the craft rules decide the rest). */
    fun craftable(s: Sticker): Boolean = s.pack != null && !s.retired

    /** D238: the pack cards of rarity [r] in earned drop pools for an event decided at [t] (fixed order: namespace, id). */
    fun pool(r: Rarity, t: Long): List<Sticker> { val s = snap; return CardPacks.poolAt(s.registry, t).mapNotNull { s.byId[it] }.filter { it.rarity == r } }

    /** True for a cosmetic title that comes from a card pack set (`set:<ns>:<setId>`; built-in set titles have one colon). */
    fun isPackTitle(id: String?): Boolean = id != null && id.startsWith("set:") && id.count { it == ':' } == 2

    /**
     * Review B-F2 (design §3.4): the title text for the online copy. A pack set title is the owner's own pack text and
     * never leaves the phone; a neutral word stands in for it.
     */
    fun cloudTitle(id: String?, text: String?): String = if (isPackTitle(id)) "Collector" else text ?: ""

    /**
     * D478: the moment whose drop pool an event [id] uses: the time it was first paid (its first non-correction ledger
     * entry, so a redo after an Undo sees the same pool), else [now]. The first, set-up round ([firstTime]) pays history
     * from before the hero: 0 = built-in cards only. Known limit (DEFERRED): an entry folded out of the ledger counts as new.
     */
    fun eventTime(ledger: RewardLedger, id: String, now: Long, firstTime: Boolean): Long =
        if (firstTime) 0L else ledger.entries.firstOrNull { it.ref == id && it.cls != Ledger.CORRECTION }?.at ?: now

    /**
     * D238: a completed pack set gives at most its cosmetic title (`set:<ns>:<setId>`), only when the pack names one; no
     * gold, XP or odds. Complete = every current card of the set owned.
     */
    fun setTitles(owned: Set<String>): List<Triple<String, String, String>> {
        val out = ArrayList<Triple<String, String, String>>()
        for (p in registry.packs.sortedBy { it.ns }) {
            if (!p.installed) continue
            for (s in p.sets) {
                val t = s.completionTitle ?: continue
                val cards = inSet(p.ns, s.id)
                if (cards.isNotEmpty() && cards.all { it.id in owned }) out += Triple("set:${p.ns}:${s.id}", t, "Complete the ${s.title} card set")
            }
        }
        return out
    }
}
