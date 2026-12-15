package com.hobbies.tracker.rpg

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

/**
 * P5-04a (D191–D195, G06/G11): the universal hero's identity, in the hero file. Pure data + rules (unit-tested).
 *
 * One identity per save ([HeroIdentity.id] = `hid_<32 hex>`, minted once at the first draft, never re-keyed or re-made).
 * Its versions are append-only: a changed description is a new version; old versions stay in the gallery. What the Hero
 * screen shows is the separate pointer [HeroIdentity.shown] (null = the class look, as before). Nothing here pays, takes
 * or changes a number: class, looks history, favourite, XP, gold, gear, perks, claims and ledger are never touched.
 *
 * D194 (owner, "Also web and Claude"): the identity TEXT is part of the online hero row (read-only for web and Claude);
 * picture bytes never go online (only asset ids and SHA-256). The phone is the only writer (rule 6).
 */
@Serializable
data class IdentityPicture(
    /** `c<n>` for a candidate (with its round in [round]), or a sheet slot ([Identity.SHEET]). */
    val slot: String,
    val round: Int,
    /** The picture library asset (`hero.<hid>.v<v>.<slot>.r<round>`) and the version it was stored as. */
    val assetId: String,
    val version: Int,
    val sha256: String,
    /** Provenance: the generation job and journal intent it came from (null for a picture brought back from the anchor). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val job: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val intent: String? = null,
)

/** The structured part of a version (ART bible "identity reference records"): pictures alone never define the hero. */
@Serializable
data class IdentitySpec(
    /** The versioned prompt template the pictures are asked with. */
    val template: Int = Identity.TEMPLATE,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val build: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val face: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val hair: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val skin: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val colours: String = "",
    /** Always an adult look (non-negotiable identity rule). */
    val age: String = "adult",
    /** Height relative to the Monk figure, in percent (integers only in the hero file). */
    val heightPct: Int = 100,
    /** Where the scene figure stands (its pivot) and how portraits and cards are cropped. */
    val pivot: String = "feet-centre",
    val crop: String = "head-and-shoulders",
    /** The story canon version the version was made under (P5-01). */
    val canon: Int = 0,
    val licence: String = "app-generated",
)

@Serializable
data class IdentityVersion(
    val v: Int,
    val createdAt: Long,
    /** [Identity.DRAFT] → [Identity.CHOSEN] → [Identity.APPROVED]; or [Identity.CANCELLED]. */
    val state: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val description: String = "",
    /** FQ08 H1: a temperament word and the hero's role toward the owner (stored now; used by later dialogue/story). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val personality: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val relationship: String = "",
    val spec: IdentitySpec = IdentitySpec(),
    /** Candidate rounds asked so far (the owner's "Try again" is the next round; at most [Identity.MAX_ROUNDS]). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val round: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val sheetRound: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val candidates: List<IdentityPicture> = emptyList(),
    /** The chosen candidate's asset id. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val chosen: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val sheet: List<IdentityPicture> = emptyList(),
    /** Provenance: the gateway route the pictures were asked on (never a key, price or provider secret). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val route: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val approvedAt: Long = 0,
)

/** P5-04a: empty ([id] "") in every hero from before this build. */
@Serializable
data class HeroIdentity(
    val id: String = "",
    val versions: List<IdentityVersion> = emptyList(),
    /** The version the Hero screen shows, or null for the class look. Display only. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val shown: Int? = null,
    /** An online profile carried a different hero id: kept here (never taken) so the owner is told. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val otherOnline: String? = null,
    /**
     * Review B-F2: the highest version number ever used for this hero (drafts and cancelled ones too), kept in the anchor,
     * so a version number (and with it a generation key) is never used twice, also after "Bring back your hero".
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val usedV: Int = 0,
) {
    val empty: Boolean get() = id.isEmpty() && versions.isEmpty()
}

object Identity {
    const val TEMPLATE = 1
    const val DRAFT = "draft"
    const val CHOSEN = "chosen"
    const val APPROVED = "approved"
    const val CANCELLED = "cancelled"
    /** D193/design §3.1: up to 600 characters of words; one line each for personality and relationship. */
    const val MAX_DESCRIPTION = 600
    const val MAX_LINE = 120
    /** Design §3.1: default 4 candidates; the first round plus at most 2 "Try again" rounds (envelope bound, §3.5). */
    const val CANDIDATES = 4
    const val MAX_ROUNDS = 3
    const val MAX_SHEET_ROUNDS = 2
    /** Design §3.3: the six sheet pictures. */
    val SHEET = listOf("portrait", "front", "side", "back", "scene", "card")
    val TEMPERAMENTS = listOf("calm", "cheerful", "stern", "curious")
    val ROLES = listOf("mentor", "companion", "friendly rival", "protector")
    val ID = Regex("^hid_[0-9a-f]{32}$")

    /**
     * The local check (no AI): empty or too long text, names of real people, brands or known characters, and sexual
     * wording are refused (mature, non-sexual, original; D193: words and app art only). Lower-case word match.
     */
    private val BLOCKED = listOf(
        "disney", "marvel", "pixar", "nintendo", "pokemon", "pokémon", "pikachu", "mario", "zelda", "sonic", "naruto", "goku",
        "luffy", "batman", "superman", "spider-man", "spiderman", "harry potter", "star wars", "darth vader", "mickey",
        "taylor swift", "elon musk", "trump", "obama", "messi", "ronaldo", "beyonce", "beyoncé",
        "nude", "naked", "nsfw", "sexy", "lingerie", "erotic", "topless",
    )

    fun problem(description: String, personality: String = "", relationship: String = ""): String? {
        val d = description.trim()
        return when {
            d.isEmpty() -> "Describe your hero first."
            d.length > MAX_DESCRIPTION -> "Please keep it under $MAX_DESCRIPTION characters."
            personality.length > MAX_LINE || relationship.length > MAX_LINE -> "Please keep each line under $MAX_LINE characters."
            blocked(d) || blocked(personality) || blocked(relationship) -> "Please describe an original hero (no real people, brands or known characters)."
            else -> null
        }
    }

    private fun blocked(s: String): Boolean {
        val t = " " + s.lowercase().replace(Regex("[^\\p{L}\\p{N}-]+"), " ") + " "
        return BLOCKED.any { t.contains(" $it ") }
    }

    fun version(id: HeroIdentity, v: Int): IdentityVersion? = id.versions.firstOrNull { it.v == v }

    /** The open draft (DRAFT or CHOSEN), if any: there is at most one. */
    fun open(id: HeroIdentity): IdentityVersion? = id.versions.lastOrNull { it.state == DRAFT || it.state == CHOSEN }

    /** The newest approved version. */
    fun active(id: HeroIdentity): IdentityVersion? = id.versions.lastOrNull { it.state == APPROVED }

    /** The version shown on the Hero screen (only an approved one), or null = the class look. */
    fun shown(id: HeroIdentity): IdentityVersion? = id.shown?.let { v -> version(id, v)?.takeIf { it.state == APPROVED } }

    fun picture(ver: IdentityVersion, slot: String): IdentityPicture? = ver.sheet.lastOrNull { it.slot == slot }

    fun sheetComplete(ver: IdentityVersion): Boolean = SHEET.all { s -> ver.sheet.any { it.slot == s && it.round == ver.sheetRound } }

    private fun replace(id: HeroIdentity, ver: IdentityVersion) = id.copy(versions = id.versions.map { if (it.v == ver.v) ver else it })

    /**
     * Starts (or returns) the open draft. A save without an identity gets its id now ([newId], minted once); an open draft
     * is reused, never a second one (double tap, restore mid-creation). Returns the hero unchanged when nothing is needed.
     */
    fun startDraft(st: RpgState, now: Long, newId: () -> String, anchor: AnchorHero? = null): RpgState {
        val cur = st.identity
        if (open(cur) != null) return st
        val id = cur.id.ifEmpty { newId() }
        require(ID.matches(id)) { "bad hero id" }
        // Round-2 N1: a restored older save of the SAME hero may not know versions used since; the anchor does.
        val floor = anchor?.identity?.takeIf { it.id == id }?.usedV ?: 0
        val v = maxOf(cur.versions.maxOfOrNull { it.v } ?: 0, cur.usedV, floor) + 1
        val base = active(cur)
        // A new version of an approved hero starts from its words (the owner changes what differs).
        val draft = IdentityVersion(v, now, DRAFT, base?.description.orEmpty(), base?.personality.orEmpty(), base?.relationship.orEmpty(),
            spec = base?.spec ?: IdentitySpec())
        return st.copy(identity = cur.copy(id = id, versions = cur.versions + draft, usedV = v))
    }

    /** Words of a DRAFT (before a candidate is chosen). Refused (null) when the text fails [problem] or the draft isn't open. */
    fun edit(st: RpgState, v: Int, description: String, personality: String, relationship: String, spec: IdentitySpec? = null): RpgState? {
        val ver = version(st.identity, v)?.takeIf { it.state == DRAFT } ?: return null
        if (problem(description, personality, relationship) != null) return null
        val n = ver.copy(description = description.trim(), personality = personality.trim(), relationship = relationship.trim(), spec = spec ?: ver.spec)
        return if (n == ver) st else st.copy(identity = replace(st.identity, n))
    }

    /**
     * Closeout F01: the rounds the anchor reserved for version [v] of this hero (asked before a restore rewound the save).
     * A round number, and with it a generation key, is never handed out twice.
     */
    private fun reservedRound(st: RpgState, v: Int, anchor: AnchorHero?) = anchor?.takeIf { it.identity.id == st.identity.id }?.rounds?.get(v) ?: 0
    private fun reservedSheet(st: RpgState, v: Int, anchor: AnchorHero?) = anchor?.takeIf { it.identity.id == st.identity.id }?.sheetRounds?.get(v) ?: 0

    /** The next candidate round (the owner's "Make pictures" / "Try again"), or null past [MAX_ROUNDS] or without words. */
    fun nextRound(st: RpgState, v: Int, route: String, anchor: AnchorHero? = null): RpgState? {
        val ver = version(st.identity, v)?.takeIf { it.state == DRAFT } ?: return null
        val round = maxOf(ver.round, reservedRound(st, v, anchor)) + 1
        if (round > MAX_ROUNDS || problem(ver.description, ver.personality, ver.relationship) != null) return null
        return st.copy(identity = replace(st.identity, ver.copy(round = round, route = route)))
    }

    /** Pictures that arrived (READY in the library). Idempotent: a slot+round already held is never added twice. */
    fun attach(st: RpgState, v: Int, pics: List<IdentityPicture>, sheet: Boolean): RpgState {
        val ver = version(st.identity, v) ?: return st
        val have = if (sheet) ver.sheet else ver.candidates
        val add = pics.filter { p -> have.none { it.slot == p.slot && it.round == p.round } }.distinctBy { it.slot to it.round }
        if (add.isEmpty()) return st
        val n = if (sheet) ver.copy(sheet = ver.sheet + add) else ver.copy(candidates = ver.candidates + add)
        return st.copy(identity = replace(st.identity, n))
    }

    /** The owner picks a candidate: the draft becomes CHOSEN and the sheet's first round can be asked. */
    fun choose(st: RpgState, v: Int, assetId: String, anchor: AnchorHero? = null): RpgState? {
        val ver = version(st.identity, v)?.takeIf { it.state == DRAFT || it.state == CHOSEN } ?: return null
        if (ver.candidates.none { it.assetId == assetId }) return null
        if (ver.state == CHOSEN && ver.chosen == assetId) return st
        // Choosing another candidate after a sheet was made starts a new sheet round (the old sheet stays, owned); so does
        // a choice after a restore when the anchor holds a sheet round asked since (closeout F01).
        val used = maxOf(ver.sheetRound, reservedSheet(st, v, anchor))
        val round = if (used == 0) 1 else used + 1
        if (round > MAX_SHEET_ROUNDS) return null
        return st.copy(identity = replace(st.identity, ver.copy(state = CHOSEN, chosen = assetId, sheetRound = round)))
    }

    /** P5-04b: the route of a version made from an imported hero pack (its pictures were made by the owner's lab run). */
    const val PACK_ROUTE = "lab-p5-04b"

    /**
     * P5-04b (D192 route A): a new version from an imported hero pack: words from the pack, the look as its one candidate
     * (chosen) and the six sheet pictures, CHOSEN, so the owner still confirms it with "Use this hero". Its round and sheet
     * round skip every number the anchor reserved (never a reused key). [picture] gives the library picture of a slot for
     * the hero id, version and round. Refused (null) while another draft is open, or when the words fail the local check.
     */
    fun fromPack(
        st: RpgState, now: Long, newId: () -> String, anchor: AnchorHero?, description: String,
        picture: (hid: String, v: Int, slot: String, round: Int) -> IdentityPicture,
    ): RpgState? {
        if (open(st.identity) != null || problem(description) != null) return null
        val s1 = startDraft(st, now, newId, anchor)
        val ver = open(s1.identity) ?: return null
        val round = maxOf(ver.round, reservedRound(s1, ver.v, anchor)) + 1
        val sheetRound = maxOf(ver.sheetRound, reservedSheet(s1, ver.v, anchor)) + 1
        if (round > MAX_ROUNDS || sheetRound > MAX_SHEET_ROUNDS) return null
        val hid = s1.identity.id
        val look = picture(hid, ver.v, "c1", round)
        val sheet = SHEET.map { picture(hid, ver.v, it, sheetRound) }
        if (look.slot != "c1" || look.round != round || sheet.map { it.slot } != SHEET || sheet.any { it.round != sheetRound }) return null
        val n = ver.copy(state = CHOSEN, description = description.trim(), round = round, sheetRound = sheetRound,
            candidates = listOf(look), chosen = look.assetId, sheet = sheet, route = PACK_ROUTE)
        return s1.copy(identity = replace(s1.identity, n))
    }

    /** The owner's "Make the sheet again" (one retry). Never for a pack version (its sheet came with the pack). */
    fun nextSheetRound(st: RpgState, v: Int, anchor: AnchorHero? = null): RpgState? {
        val ver = version(st.identity, v)?.takeIf { it.state == CHOSEN && it.route != PACK_ROUTE } ?: return null
        val round = maxOf(ver.sheetRound, reservedSheet(st, v, anchor)) + 1
        if (round > MAX_SHEET_ROUNDS) return null
        return st.copy(identity = replace(st.identity, ver.copy(sheetRound = round)))
    }

    /** The owner confirms the sheet: APPROVED and shown. Only with all six pictures of the current sheet round. */
    fun approve(st: RpgState, v: Int, now: Long): RpgState? {
        val ver = version(st.identity, v)?.takeIf { it.state == CHOSEN } ?: return null
        if (!sheetComplete(ver)) return null
        return st.copy(identity = replace(st.identity, ver.copy(state = APPROVED, approvedAt = now)).copy(shown = v))
    }

    /** Cancel an open draft: CANCELLED; its pictures stay owned (never deleted, never shown). */
    fun cancel(st: RpgState, v: Int): RpgState? {
        val ver = version(st.identity, v)?.takeIf { it.state == DRAFT || it.state == CHOSEN } ?: return null
        return st.copy(identity = replace(st.identity, ver.copy(state = CANCELLED)))
    }

    /**
     * What the Hero screen shows: an approved version, or null for the class look. Display only: never changes the class,
     * the looks history, the favourite or any number, and runs no mark or reward round (design §3.2, AC 2c).
     */
    fun show(st: RpgState, v: Int?): RpgState? {
        if (v != null && version(st.identity, v)?.state != APPROVED) return null
        return if (st.identity.shown == v) st else st.copy(identity = st.identity.copy(shown = v))
    }

    // ------------------------------------------------------------------ online profile (design-check F1, AC 5b)

    /** `RewardRound.mergeRemote`: the phone is the identity's only writer; the online copy never replaces it. */
    fun forMerge(local: HeroIdentity, @Suppress("UNUSED_PARAMETER") remote: HeroIdentity): HeroIdentity = local

    private fun open(state: String) = state == DRAFT || state == CHOSEN

    /**
     * A hero replaced by the online profile (profile recovery, "hero lives elsewhere"): an empty phone takes the online
     * identity; the same id keeps the local one unless the online one strictly continues it (more versions, or a version
     * moved on to a later state; never an equal state with other words, never backwards); `usedV` keeps the higher of both;
     * a different online id is never taken: the local one stays and the other id is kept for the owner to see.
     */
    fun forReplace(local: HeroIdentity, remote: HeroIdentity): HeroIdentity = when {
        local.empty -> remote
        remote.empty -> local
        // Review B-F4: also newer states of the same versions (a draft approved on the writer phone); B-F8: the same id again
        // clears an earlier "other hero online" note.
        remote.id == local.id -> (if (newer(local, remote)) remote else local).copy(otherOnline = null, usedV = maxOf(local.usedV, remote.usedV))
        else -> local.copy(otherOnline = remote.id)
    }

    private fun rank(state: String) = when (state) { DRAFT -> 0; CHOSEN -> 1; else -> 2 }

    /**
     * Closeout F04: [r] is [l] carried on, not a different version with the same number. Everything [l] already holds is
     * kept unchanged in [r]: the words, spec, route and creation time, every candidate and sheet picture, the rounds asked
     * (only more), and the chosen candidate once [l] has one (a new choice only with a later sheet round). Its state is
     * later (DRAFT < CHOSEN < APPROVED/CANCELLED); an approved or cancelled [l] never changes.
     */
    private fun continues(l: IdentityVersion, r: IdentityVersion): Boolean =
        r.v == l.v && open(l.state) && rank(r.state) > rank(l.state) &&
            r.createdAt == l.createdAt && r.description == l.description && r.personality == l.personality &&
            r.relationship == l.relationship && r.spec == l.spec && (l.route == null || r.route == l.route) &&
            r.round >= l.round && r.sheetRound >= l.sheetRound &&
            r.candidates.containsAll(l.candidates) && r.sheet.containsAll(l.sheet) &&
            (l.chosen == null || r.chosen == l.chosen || r.sheetRound > l.sheetRound)

    /**
     * [remote] continues [local] (round-2 N2, closeout F04): the same versions first (by number); each identical or
     * carried on ([continues]); and more versions or at least one carried on. An equal state with other content, a
     * higher state with other words or pictures, or anything backwards is a different or lagging copy: never taken.
     */
    private fun newer(local: HeroIdentity, remote: HeroIdentity): Boolean {
        if (remote.versions.size < local.versions.size) return false
        val shared = remote.versions.take(local.versions.size)
        if (shared.map { it.v } != local.versions.map { it.v }) return false
        val pairs = shared.zip(local.versions)
        val ok = pairs.all { (r, l) -> r == l || continues(l, r) }
        return ok && (remote.versions.size > local.versions.size || pairs.any { (r, l) -> r != l })
    }

    /** The online summary fields (D194) of the shown (else newest approved) version, or null: what web and Claude read. */
    fun summary(id: HeroIdentity): Map<String, String>? = (shown(id) ?: active(id))?.let { v ->
        mapOf("heroDescription" to v.description, "heroPersonality" to v.personality, "heroRelationship" to v.relationship)
    }

    // ------------------------------------------------------------------ the identity anchor (design-check F2, AC 2b)

    /** "Bring back your hero": only on a save without an identity; the SAME id and approved versions come back. */
    fun bringBack(st: RpgState, anchor: HeroIdentity): RpgState? {
        if (!st.identity.empty || !ID.matches(anchor.id) || anchor.versions.none { it.state == APPROVED }) return null
        return st.copy(identity = anchor.copy(otherOnline = null))
    }

    /**
     * Closeout F03: approved versions of THIS hero that the save lacks (a restore of an older save of the same hero). A
     * version the save doesn't have comes back; one the save still holds as an open draft was approved after that save
     * (version numbers are never reused, F01) and comes back approved. An approved or cancelled version in the save stays.
     */
    fun recoverable(st: RpgState, anchor: AnchorHero?): List<IdentityVersion> {
        val a = anchor?.identity?.takeIf { it.id == st.identity.id && ID.matches(it.id) } ?: return emptyList()
        return a.versions.filter { av -> av.state == APPROVED && version(st.identity, av.v).let { it == null || open(it.state) } }
    }

    /**
     * Closeout review N1: version [v] is an open draft in this (restored) save, but the anchor holds it as APPROVED: it was
     * finished after this save was made. It can't be edited, asked, chosen, approved or cancelled (that would give one
     * version number two meanings); only "Bring back newer versions" ([recover]) moves it on.
     */
    fun stale(st: RpgState, v: Int, anchor: AnchorHero?): Boolean =
        version(st.identity, v)?.let { open(it.state) } == true &&
            anchor?.identity?.takeIf { it.id == st.identity.id }?.versions?.any { it.v == v && it.state == APPROVED } == true

    /** "Bring back newer versions": [recoverable] versions return; the shown pointer and everything else stay. */
    fun recover(st: RpgState, anchor: AnchorHero?): RpgState? {
        val back = recoverable(st, anchor).takeIf { it.isNotEmpty() } ?: return null
        val versions = (st.identity.versions.filter { l -> back.none { it.v == l.v } } + back).sortedBy { it.v }
        return st.copy(identity = st.identity.copy(versions = versions, usedV = maxOf(st.identity.usedV, anchor!!.identity.usedV)))
    }
}
