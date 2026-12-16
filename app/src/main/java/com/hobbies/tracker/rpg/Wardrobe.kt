package com.hobbies.tracker.rpg

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** P5-05a: the highest tier ever reached per slot ("owned"). Never goes down (design §3.1). */
@Serializable
data class WardrobePeak(val weapon: Int = 0, val armor: Int = 0, val home: Int = 0)

/**
 * P5-05a (design §3.3): one evolution look: a whole new picture of the same hero at one stable trigger. Append-only, never
 * deleted. Fitness-triggered looks are never here (they live only in the private box, [FitnessLook]).
 */
@Serializable
data class WardrobeLook(
    /** `wlk_<32 hex>` (D200, a new minted kind), made once. */
    val id: String,
    /** `base` (the version's starting look), `w<tier>` (weapon tier), `a<band>` (armour band 1–3). */
    val trigger: String,
    val at: Long,
    /** The P5-04 identity version it shows, and that version's scene picture SHA-256 (identity across transformations). */
    val identityV: Int,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val sheetSha: String = "",
    /** The picture library asset (`evo.<hid>.v<v>.<trigger>`), its stored version and SHA-256; null while pending. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val asset: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val version: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val sha256: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val job: String? = null,
    val state: String = Wardrobe.PENDING,
)

/** P5-05a (design §3.4): the last home purchase, kept for its 2-minute Undo. */
@Serializable
data class HomeBuy(val n: Int, val ref: String, val at: Long, val cost: Int, val seq: Long)

/**
 * P5-05a (D200–D203, G06/G11): the wardrobe record in the hero file. Display only: wearing a look pays, takes and
 * changes no number (B27-T02); the effective stats never read it. Empty (not written) in every hero from before.
 */
@Serializable
data class WardrobeState(
    /** 0 = not started (every older hero); [Wardrobe.VERSION] once started (the I07 version). */
    val v: Int = 0,
    /** `wardrobeFrom`: when it started (activation). */
    val from: Long = 0,
    val peak: WardrobePeak = WardrobePeak(),
    /** The worn look per slot ([Wardrobe.SLOTS]); a missing slot = "follow my power". */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val shown: Map<String, String> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val looks: List<WardrobeLook> = emptyList(),
    /** Per identity version (as text): the peak when its looks started (its baseline; only later triggers get a look). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val bases: Map<String, WardrobePeak> = emptyMap(),
    @EncodeDefault(EncodeDefault.Mode.NEVER) val buy: HomeBuy? = null,
    /** Per home tier (as text): how many purchases of it were undone (the next one gets ledger ref `…:b<k+1>`). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val rebuys: Map<String, Int> = emptyMap(),
    /** Earned code-drawn extras (D203), never taken away. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val earned: List<String> = emptyList(),
    /**
     * D385 (P5-05a ChatGPT F05): this hero's random look key (64 hex), minted once, never changed. Every look and job
     * made after it is keyed by it, so no look id, job or picture name can be worked out from the hero id alone. Never
     * online ([Wardrobe.forCloud]); kept in backups and, outside the save, in [WardrobeKeys] (a restore of an older save
     * gets the same key back). Empty in every hero from before (format ≤ 24): their looks keep their ids (rule 4).
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val key: String = "",
) {
    val empty: Boolean get() = this == WardrobeState()
}

/** What the scene wears now (after checking every pointer). */
data class Worn(val weapon: Int, val armor: Int, val home: Int, val look: String?, val aura: String?)

/** The current power tiers (from today's numbers, what "follow my power" shows). */
data class Tiers(val weapon: Int, val armor: Int, val home: Int)

/**
 * P5-05a: the wardrobe's rules. Pure (no Android), so every rule is unit-tested.
 *
 * - Owned tiers come from [WardrobeState.peak], raised only once the source can't be undone any more (a surprise's gear
 *   pieces after its Undo window, a home after its 2-minute Undo), so a worn look never flickers away (§3.1).
 * - Wearing writes only [WardrobeState.shown]; a pointer to something not owned is refused on write and ignored on read.
 * - Evolution triggers are derived from the peak against each identity version's baseline; one look (one job, key
 *   `evo:<hid>:<v>:<trigger>`) per trigger forever (§3.3).
 * - Home Undo (§3.4): 2 minutes, a ledger CORRECTION linked to the purchase; refused once other gold was spent.
 */
object Wardrobe {
    const val VERSION = 1
    const val PENDING = "pending"
    const val READY = "ready"
    const val WEAPON = "weapon"
    const val ARMOR = "armor"
    const val HOME = "home"
    /** The whole-hero evolution picture (a `wlk_` id). */
    const val LOOK = "look"
    const val AURA = "aura"
    val SLOTS = listOf(WEAPON, ARMOR, HOME, LOOK, AURA)
    const val UNDO_MS = 2 * 60_000L
    const val BASE = "base"
    /** D203 (owner "Yes, a few, earned"): code-drawn auras, earned by real milestones only (never bought, never stats). */
    const val AURA_GLOW = "aura:glow"
    const val AURA_EMBER = "aura:ember"
    val AURAS = listOf(AURA_GLOW, AURA_EMBER)
    val ID = Regex("^wlk_[0-9a-f]{32}$")
    private val TRIGGER = Regex("^(base|w[1-9]|a[1-3])$")

    fun active(st: RpgState) = st.wardrobe.v > 0

    fun weaponTier(shards: Int): Int = Gear.shardSteps.indexOfLast { shards >= it }.coerceIn(0, 9)
    fun armorTier(level: Int): Int = ((level - 1) / 3).coerceIn(0, 9)
    /** The painted Monk's four armour bodies (HeroArt): 0–2 / 3–5 / 6–8 / 9. */
    fun band(armorTier: Int): Int = when { armorTier >= 9 -> 3; armorTier >= 6 -> 2; armorTier >= 3 -> 1; else -> 0 }

    fun tiers(st: RpgState, level: Int) = Tiers(weaponTier(st.shards), armorTier(level), st.home)

    /** Gear pieces that a surprise Undo can still take back (inside [Surprises.UNDO_WINDOW_MS]). */
    fun undoableShards(st: RpgState, now: Long): Int =
        st.recentSurprises.values.filter { now - it.at < Surprises.UNDO_WINDOW_MS }.sumOf { it.shards.coerceAtLeast(0) }

    /** Review r1: a purchase dated ahead of the clock (clock moved back) still counts as undoable (never owned too early). */
    fun canUndoHome(st: RpgState, now: Long): Boolean = st.wardrobe.buy?.let { now - it.at < UNDO_MS && st.home == it.n } ?: false

    /** The peak with today's numbers that can no longer be undone. Never below the stored peak. */
    fun peakNow(st: RpgState, level: Int, now: Long): WardrobePeak {
        val p = st.wardrobe.peak
        val home = st.home - if (canUndoHome(st, now)) 1 else 0
        return WardrobePeak(
            weapon = maxOf(p.weapon.coerceIn(0, 9), weaponTier((st.shards - undoableShards(st, now)).coerceAtLeast(0))),
            armor = maxOf(p.armor.coerceIn(0, 9), armorTier(level)),
            home = maxOf(p.home.coerceIn(0, Gear.homes.lastIndex), home.coerceIn(0, Gear.homes.lastIndex)),
        )
    }

    /** Starts the wardrobe once (after the caller's checked safety copy). Again: nothing. */
    fun activate(st: RpgState, level: Int, now: Long): RpgState =
        if (active(st)) st else st.copy(wardrobe = WardrobeState(v = VERSION, from = now, peak = peakNow(st.copy(wardrobe = WardrobeState()), level, now)))

    /**
     * Each reward round: the peak and the earned auras move up (never down). Nothing when unchanged or not started.
     * Review r1 (F5): the shown identity version [shownV] gets its baseline BEFORE the peak moves, so progress made after
     * its approval always becomes a trigger (also when the Hero page was not opened in between).
     */
    fun advance(st: RpgState, level: Int, streak: Int, now: Long, shownV: Int? = null): RpgState {
        if (!active(st)) return st
        val w = (if (shownV != null) noteVersion(st, shownV) else st).wardrobe
        val peak = peakNow(st, level, now)
        val earned = w.earned.toMutableList()
        if (peak.armor >= 9 && AURA_GLOW !in earned) earned += AURA_GLOW
        if (streak >= 30 && AURA_EMBER !in earned) earned += AURA_EMBER
        val n = w.copy(peak = peak, earned = earned)
        return if (n == st.wardrobe) st else st.copy(wardrobe = n)
    }

    // ------------------------------------------------------------------ owned and worn (B27-T02)

    /** Review r1: clamped to the real tiers (a damaged or hand-edited peak never offers a tier that doesn't exist). */
    fun ownedMax(w: WardrobeState, slot: String, cur: Tiers): Int = when (slot) {
        WEAPON -> maxOf(w.peak.weapon, cur.weapon).coerceIn(0, 9)
        ARMOR -> maxOf(w.peak.armor, cur.armor).coerceIn(0, 9)
        HOME -> maxOf(w.peak.home, cur.home).coerceIn(0, Gear.homes.lastIndex)
        else -> -1
    }

    /** Whether [value] may be worn in [slot]. [privateLooks] = the fitness looks' ids in the private box (READY ones). */
    fun allowed(st: RpgState, slot: String, value: String, cur: Tiers, privateLooks: Set<String> = emptySet()): Boolean = when (slot) {
        WEAPON, ARMOR, HOME -> value.toIntOrNull()?.let { it in 0..ownedMax(st.wardrobe, slot, cur) && value == it.toString() } ?: false
        LOOK -> ID.matches(value) && (value in privateLooks || st.wardrobe.looks.any { it.id == value && it.state == READY })
        AURA -> value in st.wardrobe.earned
        else -> false
    }

    /** Wear [value] in [slot] (null = "follow my power"). Null result = refused (not owned, not started, unknown slot). */
    fun wear(st: RpgState, slot: String, value: String?, cur: Tiers, privateLooks: Set<String> = emptySet()): RpgState? {
        if (!active(st) || slot !in SLOTS) return null
        val w = st.wardrobe
        if (value == null) return if (slot in w.shown) st.copy(wardrobe = w.copy(shown = w.shown - slot)) else st
        if (!allowed(st, slot, value, cur, privateLooks)) return null
        return if (w.shown[slot] == value) st else st.copy(wardrobe = w.copy(shown = w.shown + (slot to value)))
    }

    /** What is worn now; an invalid pointer (e.g. after a restore of an older save) falls back to the power tier. */
    fun worn(st: RpgState, cur: Tiers, privateLooks: Set<String> = emptySet()): Worn {
        fun pick(slot: String, power: Int): Int = st.wardrobe.shown[slot]?.takeIf { allowed(st, slot, it, cur, privateLooks) }?.toInt() ?: power
        return Worn(
            weapon = pick(WEAPON, cur.weapon), armor = pick(ARMOR, cur.armor), home = pick(HOME, cur.home),
            look = st.wardrobe.shown[LOOK]?.takeIf { allowed(st, LOOK, it, cur, privateLooks) },
            aura = st.wardrobe.shown[AURA]?.takeIf { allowed(st, AURA, it, cur, privateLooks) },
        )
    }

    /** The hero as the scene, the widget and the Hero card draw it: worn tiers only; numbers and stats unchanged. */
    fun dressed(h: Hero, privateLooks: Set<String> = emptySet()): Hero {
        if (!active(h.state)) return h
        val w = worn(h.state, Tiers(h.weaponTier, h.armorTier, h.state.home), privateLooks)
        if (w.weapon == h.weaponTier && w.armor == h.armorTier && w.home == h.state.home) return h
        return h.copy(weaponTier = w.weapon, armorTier = w.armor, state = h.state.copy(home = w.home))
    }

    // ------------------------------------------------------------------ evolution (design §3.3)

    /** The version's baseline is noted once, the first time the wardrobe sees it approved (FQ04: start at current progress). */
    fun noteVersion(st: RpgState, v: Int): RpgState {
        if (!active(st) || v < 1) return st
        val w = st.wardrobe
        if (w.bases.containsKey(v.toString())) return st
        return st.copy(wardrobe = w.copy(bases = w.bases + (v.toString() to w.peak)))
    }

    /** Every trigger version [v] has reached (baseline first), in order; empty before its baseline. */
    fun triggers(w: WardrobeState, v: Int): List<String> {
        val b = w.bases[v.toString()] ?: return emptyList()
        // Review r2: clamped (a damaged peak from a restore or the online copy never plans looks for tiers that don't exist).
        val pw = w.peak.weapon.coerceIn(0, 9)
        return listOf(BASE) + ((b.weapon.coerceIn(0, 9) + 1)..pw).map { "w$it" } + ((band(b.armor.coerceIn(0, 9)) + 1)..band(w.peak.armor.coerceIn(0, 9))).map { "a$it" }
    }

    /** Triggers of version [v] without a look in the save yet (a new one, or one a restore took away: re-attached). */
    fun due(w: WardrobeState, v: Int): List<String> = triggers(w, v).filter { t -> w.looks.none { it.identityV == v && it.trigger == t } }

    fun target(hid: String, v: Int, trigger: String) = "evo.$hid.v$v.$trigger"
    fun entitlement(hid: String, v: Int, trigger: String) = "evo:$hid:v$v:$trigger"

    /**
     * Adds (pending) or completes (ready) the look of ([v], [trigger]); never a second look for the same pair, never a
     * change to a READY look (no automatic overwrite), never a removal. [newId] is called only for a new look.
     */
    fun attach(st: RpgState, v: Int, trigger: String, at: Long, sheetSha: String, newId: () -> String,
               asset: String? = null, version: Int = 0, sha256: String? = null, job: String? = null, recovered: Boolean = false): RpgState {
        if (!active(st) || !TRIGGER.matches(trigger) || v < 1) return st
        val w = st.wardrobe
        // ChatGPT F02: a READY picture this hero earned before (found in its own save history's jobs) comes back also when
        // a restore of an older save set a later baseline; only READY ones, never a new request.
        if (trigger !in triggers(w, v) && !(recovered && asset != null && sha256 != null)) return st
        val old = w.looks.firstOrNull { it.identityV == v && it.trigger == trigger }
        val ready = asset != null && sha256 != null
        val looks = when {
            old == null -> w.looks + WardrobeLook(newId().also { require(ID.matches(it)) { "not a wlk id" } }, trigger, at, v, sheetSha, asset, if (ready) version else 0, sha256, job, if (ready) READY else PENDING)
            old.state == PENDING && ready -> w.looks.map { if (it === old) it.copy(asset = asset, version = version, sha256 = sha256, job = job, state = READY) else it }
            else -> return st
        }
        // ChatGPT F02: a recovered look also brings back what it proves was reached (owned never goes down).
        val peak = if (!recovered || old != null) w.peak else when {
            trigger.startsWith("w") -> w.peak.copy(weapon = maxOf(w.peak.weapon, trigger.drop(1).toInt()))
            trigger.startsWith("a") -> w.peak.copy(armor = maxOf(w.peak.armor, 3 * trigger.drop(1).toInt()))
            else -> w.peak
        }
        // A recovered look never makes the triggers below it new: the version's baseline rises with it (no new request),
        // ONLY in the recovered look's own slot (closeout review: an armour look due but not made yet is never dropped).
        val vb = w.bases[v.toString()]
        val bases = if (peak == w.peak || vb == null) w.bases else w.bases + (v.toString() to when {
            trigger.startsWith("w") -> vb.copy(weapon = maxOf(vb.weapon, peak.weapon))
            else -> vb.copy(armor = maxOf(vb.armor, peak.armor))
        })
        return st.copy(wardrobe = w.copy(looks = looks, peak = peak, bases = bases))
    }

    /** Every trigger a version can ever have (the recovery scan of ChatGPT F02). */
    val ALL_TRIGGERS: List<String> = listOf(BASE) + (1..9).map { "w$it" } + (1..3).map { "a$it" }

    /**
     * Review r1: stable, opaque ids. The same hero, version and trigger always get the same look id (a look re-attached
     * after a restore keeps its id, so a pinned look stays pinned) and the same job trigger `t<16 hex>`, so no job, picture
     * or backup manifest shows which kind of milestone it was. [key] = [heroKey] for gear looks (D385: the hero's random key; [legacyKey] only finds older ones); the private box's
     * own secret for fitness looks (WardrobeJobs), so a fitness job can't be matched from the hero file.
     */
    val KEY = Regex("^[0-9a-f]{64}$")

    /** A new random look key (64 hex). */
    fun newKey(): String = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** D385: sets the look key once (an existing key is never replaced). Only a started wardrobe gets one. */
    fun withKey(st: RpgState, key: String): RpgState =
        if (!active(st) || KEY.matches(st.wardrobe.key) || !KEY.matches(key)) st else st.copy(wardrobe = st.wardrobe.copy(key = key))

    /** P5-05a's readable key (the hero id): only to FIND looks and jobs made before D385, never for a new one. */
    fun legacyKey(st: RpgState) = "wardrobe:${st.identity.id}"

    /**
     * Every key this hero's looks and jobs may have been made with: the save's key, [kept] (keys this phone
     * kept outside the save for this hero, [WardrobeKeys]) and the legacy key. Lookups try them in order; new looks use [heroKey].
     */
    fun keys(st: RpgState, kept: List<String> = emptyList()): List<String> =
        (listOfNotNull(st.wardrobe.key.takeIf { KEY.matches(it) }) + kept.filter { KEY.matches(it) }).distinct().map { "wardrobe-k:$it" } + legacyKey(st)

    fun lookId(key: String, hid: String, v: Int, trigger: String) = "wlk_" + hmac(key, "look:$hid:v$v:$trigger").take(32)
    fun jobTrigger(key: String, hid: String, v: Int, trigger: String) = "t" + hmac(key, "job:$hid:v$v:$trigger").take(16)
    /**
     * D385 (ChatGPT F05): the key of NEW looks and jobs: the hero's random key once it has one, else (only before the key
     * is minted, e.g. an older save) the legacy key. Callers that make looks mint the key first ([withKey]).
     */
    fun heroKey(st: RpgState) = if (KEY.matches(st.wardrobe.key)) "wardrobe-k:${st.wardrobe.key}" else legacyKey(st)

    /**
     * ChatGPT F02 (fail closed): the key for trigger [t] of version [v].
     * - The trigger already has a look (pending or READY, any age): the key its id was made with (save key, a key kept
     *   outside the save, or the legacy key), or **null** when none of them made it: nothing new is ever planned or
     *   attached under another name for an existing look.
     * - No look, but a picture was imported for it before ([tok], the job trigger kept outside the save): the key that
     *   gives that same trigger, or null.
     * - Neither: [heroKey] (a new look).
     */
    fun keyFor(st: RpgState, v: Int, t: String, kept: List<String> = emptyList(), tok: String? = null): String? {
        val hid = st.identity.id
        val ks = keys(st, kept)
        val look = st.wardrobe.looks.firstOrNull { it.identityV == v && it.trigger == t }
        if (look != null) return ks.firstOrNull { lookId(it, hid, v, t) == look.id }
        if (tok != null) return ks.firstOrNull { jobTrigger(it, hid, v, t) == tok }
        return heroKey(st)
    }

    private fun hmac(key: String, msg: String): String =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256")) }
            .doFinal(msg.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    // ------------------------------------------------------------------ home purchase and Undo (design §3.4)

    /** The ledger ref of buying home [n]: `shop:home:<n>`, after an undone purchase `shop:home:<n>:b<k+1>`. */
    fun homeRef(w: WardrobeState, n: Int): String {
        val k = w.rebuys[n.toString()] ?: 0
        return if (k == 0) "shop:home:$n" else "shop:home:$n:b${k + 1}"
    }

    /** Notes the purchase just booked in [after] (for Undo). Only on a started wardrobe. */
    fun bought(after: RpgState, n: Int, ref: String, cost: Int, now: Long): RpgState =
        if (!active(after)) after else after.copy(wardrobe = after.wardrobe.copy(buy = HomeBuy(n, ref, now, cost, after.ledger.seq)))

    sealed interface Undo { data class Ok(val st: RpgState) : Undo; data class No(val why: String) : Undo }

    fun undoHome(st: RpgState, now: Long): Undo {
        val b = st.wardrobe.buy ?: return Undo.No("There is no home purchase to undo.")
        if (now - b.at !in 0 until UNDO_MS) return Undo.No("Undo is only possible for 2 minutes after buying.")
        if (st.home != b.n) return Undo.No("Your home changed since, so this can't be undone.")
        val entries = st.ledger.entries
        // ChatGPT F03: the whole purchase must match (number, ref, class, time and exact price), else no refund.
        if (b.cost <= 0 || entries.none { it.seq == b.seq && it.ref == b.ref && it.cls == Ledger.SPEND && it.at == b.at && it.d.gold == -b.cost }) return Undo.No("This purchase can't be found any more, so it can't be undone.")
        // Review r1: refused after ANY later gold-lowering line (a purchase, a surprise take-back, a correction) or any later
        // purchase, so an Undo can never give back gold that was already used or taken back (no farming).
        if (entries.any { it.seq > b.seq && (it.d.gold < 0 || it.cls == Ledger.SPEND) }) return Undo.No("Your gold changed since, so this can't be undone.")
        val w = st.wardrobe
        val key = b.n.toString()
        val shown = if (w.shown[HOME]?.toIntOrNull()?.let { it >= b.n && it > w.peak.home } == true) w.shown - HOME else w.shown
        val vault = st.vault.copy(entries = st.vault.entries.filterNot { it.id.startsWith("vault:shop:home:${b.n}:") && it.state != Vault.REVEALED })
        val after = st.copy(gold = st.gold + b.cost, home = st.home - 1, vault = vault,
            wardrobe = w.copy(buy = null, shown = shown, rebuys = w.rebuys + (key to ((w.rebuys[key] ?: 0) + 1))))
        return Undo.Ok(Ledger.record(st, after, "${b.ref}:undo", Ledger.CORRECTION, now, link = b.ref, note = "home undo"))
    }

    // ------------------------------------------------------------------ sync (design §3.8)

    /** D385: the online copy never carries the look key (so the gateway's and the web's job names can't be reproduced). */
    fun forCloud(w: WardrobeState): WardrobeState = if (w.key.isEmpty()) w else w.copy(key = "")

    /** The phone is the only writer: a merge keeps this phone's wardrobe (like the vault and the identity). */
    fun forMerge(local: WardrobeState, @Suppress("UNUSED_PARAMETER") remote: WardrobeState): WardrobeState = local

    /**
     * A hero replaced by the online profile (ChatGPT F01/F03). Nothing is rewound: this phone's pins win (the online copy
     * only fills a slot the phone has none for), its baselines stay (the online one only for a version the phone hasn't
     * noted), every look is kept and a READY look never goes back to PENDING (per version and trigger the READY one wins,
     * else this phone's), peaks are the higher, auras the union, re-buy counts the higher. The Undo record is dropped: the
     * ledger it points into is replaced, so no purchase can be refunded against another ledger. Another hero online
     * ([sameHero] false: the phone keeps its own identity, P5-04a) never brings its looks, pins or baselines here.
     */
    fun forReplace(local: WardrobeState, remote: WardrobeState, sameHero: Boolean = true): WardrobeState {
        if (!sameHero || remote.empty) return local.copy(buy = null)
        // D385: the online copy has no key (forCloud); this phone's key, if any, always stays.
        if (local.empty) return remote.copy(buy = null, key = local.key)
        val keys = (local.looks + remote.looks).map { it.identityV to it.trigger }.distinct()
        val looks = keys.map { k ->
            val l = local.looks.firstOrNull { (it.identityV to it.trigger) == k }
            val r = remote.looks.firstOrNull { (it.identityV to it.trigger) == k }
            when {
                l == null -> r!!
                r == null -> l
                l.state != READY && r.state == READY -> r
                else -> l
            }
        }
        return local.copy(
            v = maxOf(local.v, remote.v),
            from = listOf(local.from, remote.from).filter { it > 0 }.minOrNull() ?: 0,
            peak = WardrobePeak(maxOf(local.peak.weapon, remote.peak.weapon), maxOf(local.peak.armor, remote.peak.armor), maxOf(local.peak.home, remote.peak.home)),
            shown = remote.shown + local.shown,
            looks = looks,
            bases = remote.bases + local.bases,
            buy = null,
            earned = (local.earned + remote.earned).distinct(),
            rebuys = (local.rebuys.keys + remote.rebuys.keys).associateWith { maxOf(local.rebuys[it] ?: 0, remote.rebuys[it] ?: 0) },
        )
    }

    /** The online summary (read-only for web and Claude): worn tiers and the worn look's opaque id (D202). */
    fun summary(st: RpgState, cur: Tiers): Map<String, String>? {
        if (!active(st)) return null
        val w = worn(st, cur)
        return buildMap {
            put("wornWeapon", w.weapon.toString()); put("wornArmor", w.armor.toString()); put("wornHome", Gear.homes[w.home])
            put("houseTier", st.home.toString()); put("wardrobeV", st.wardrobe.v.toString())
            // D202 ("Also web and Claude"): the worn look's pointer may be a fitness look (opaque id only, never a stage or date).
            st.wardrobe.shown[LOOK]?.takeIf { ID.matches(it) }?.let { put("wornLook", it) }
        }
    }
}

/**
 * P5-05a (design §3.5, D202): a fitness-triggered look, kept ONLY in the private box (record kind [KIND], one record per
 * identity version and strength stage). The hero file only ever names its opaque [wlk] id in `wardrobe.shown`.
 */
@Serializable
data class FitnessLook(
    val wlk: String,
    /** ChatGPT F04: the hero it belongs to (another hero with the same version number never finds it). */
    val hid: String,
    val v: Int,
    val stage: Int,
    /** Opaque 16-hex token: the job key's trigger part (`t<token>`, like every look's job), so no stage is readable outside the box. */
    val token: String,
    val at: Long,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val asset: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val version: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val sha256: String? = null,
    val state: String = Wardrobe.PENDING,
) {
    companion object {
        const val KIND = "habit.fitlook"
        fun key(hid: String, v: Int, stage: Int) = "fitlook:$hid:v$v:s$stage"
        val TOKEN = Regex("^[0-9a-f]{16}$")
    }
}

/** P5-05a: a READY picture of a look (its library asset, stored version and SHA-256). */
data class LookPicture(val asset: String, val version: Int, val sha256: String)

/**
 * P5-05a (D202): the private side of the evolution looks, implemented in the fitness package (FitnessLooks.bridge). The
 * wardrobe pump (generation code) never reads the private box or the habits: it gets only opaque job triggers
 * (`t<16 hex>`) to plan and hands back the READY pictures by those triggers (D161 boundary).
 */
interface PrivateLooks {
    /** Writes the newly due private looks of [ver] (in the box) and returns every pending one's opaque job trigger. */
    suspend fun plan(st: RpgState, ver: IdentityVersion, hid: String): List<String>
    /** Marks READY the private looks of [ver] whose job trigger has a picture in [ready]. */
    suspend fun attach(ver: IdentityVersion, hid: String, ready: Map<String, LookPicture>)
    fun readyCount(hid: String, v: Int): Int
}
