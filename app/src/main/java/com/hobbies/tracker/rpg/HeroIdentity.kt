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
    fun startDraft(st: RpgState, now: Long, newId: () -> String, anchor: HeroIdentity? = null): RpgState {
        val cur = st.identity
        if (open(cur) != null) return st
        val id = cur.id.ifEmpty { newId() }
        require(ID.matches(id)) { "bad hero id" }
        // Round-2 N1: a restored older save of the SAME hero may not know versions used since; the anchor does.
        val floor = anchor?.takeIf { it.id == id }?.usedV ?: 0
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

    /** The next candidate round (the owner's "Make pictures" / "Try again"), or null past [MAX_ROUNDS] or without words. */
    fun nextRound(st: RpgState, v: Int, route: String): RpgState? {
        val ver = version(st.identity, v)?.takeIf { it.state == DRAFT } ?: return null
        if (ver.round >= MAX_ROUNDS || problem(ver.description, ver.personality, ver.relationship) != null) return null
        return st.copy(identity = replace(st.identity, ver.copy(round = ver.round + 1, route = route)))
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
    fun choose(st: RpgState, v: Int, assetId: String): RpgState? {
        val ver = version(st.identity, v)?.takeIf { it.state == DRAFT || it.state == CHOSEN } ?: return null
        if (ver.candidates.none { it.assetId == assetId }) return null
        if (ver.state == CHOSEN && ver.chosen == assetId) return st
        // Choosing another candidate after a sheet was made starts a new sheet round (the old sheet stays, owned).
        val round = if (ver.state == CHOSEN && ver.chosen != assetId) ver.sheetRound + 1 else maxOf(ver.sheetRound, 1)
        if (round > MAX_SHEET_ROUNDS) return null
        return st.copy(identity = replace(st.identity, ver.copy(state = CHOSEN, chosen = assetId, sheetRound = round)))
    }

    /** The owner's "Make the sheet again" (one retry). */
    fun nextSheetRound(st: RpgState, v: Int): RpgState? {
        val ver = version(st.identity, v)?.takeIf { it.state == CHOSEN } ?: return null
        if (ver.sheetRound >= MAX_SHEET_ROUNDS) return null
        return st.copy(identity = replace(st.identity, ver.copy(sheetRound = ver.sheetRound + 1)))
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
     * [remote] continues [local] (round-2 N2): the same versions first (by number); each either identical, or moved from an
     * open state to a strictly later one; and more versions or at least one moved. An equal state with other content is a
     * lagging copy, not a newer one.
     */
    private fun newer(local: HeroIdentity, remote: HeroIdentity): Boolean {
        if (remote.versions.size < local.versions.size) return false
        val shared = remote.versions.take(local.versions.size)
        if (shared.map { it.v } != local.versions.map { it.v }) return false
        val pairs = shared.zip(local.versions)
        val ok = pairs.all { (r, l) -> r == l || (open(l.state) && rank(r.state) > rank(l.state)) }
        return ok && (remote.versions.size > local.versions.size || pairs.any { (r, l) -> r != l })
    }

    /** The online summary fields (D194) of the shown (else newest approved) version, or null: what web and Claude read. */
    fun summary(id: HeroIdentity): Map<String, String>? = (shown(id) ?: active(id))?.let { v ->
        mapOf("heroDescription" to v.description, "heroPersonality" to v.personality, "heroRelationship" to v.relationship)
    }

    // ------------------------------------------------------------------ the identity anchor (design-check F2, AC 2b)

    /** What the anchor keeps of [id]: the id, the approved versions and the shown pointer (drafts are not anchored). */
    fun anchored(id: HeroIdentity): HeroIdentity? {
        val approved = id.versions.filter { it.state == APPROVED }
        if (!ID.matches(id.id) || approved.isEmpty()) return null
        return HeroIdentity(id.id, approved, id.shown?.takeIf { s -> approved.any { it.v == s } }, usedV = maxOf(id.usedV, id.versions.maxOfOrNull { it.v } ?: 0))
    }

    /** "Bring back your hero": only on a save without an identity; the SAME id and approved versions come back. */
    fun bringBack(st: RpgState, anchor: HeroIdentity): RpgState? {
        if (!st.identity.empty || !ID.matches(anchor.id) || anchor.versions.none { it.state == APPROVED }) return null
        return st.copy(identity = anchor.copy(otherOnline = null))
    }
}
