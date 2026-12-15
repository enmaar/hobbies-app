package com.hobbies.tracker.generation

import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityPicture
import com.hobbies.tracker.rpg.IdentityVersion

/**
 * P5-04a (design §3.4): the generation requests of the hero creator and how their pictures come back. Pure (unit-tested).
 *
 * Every picture is one request whose logical key holds the hero id, the identity version, the slot and the round
 * (`hero.<hid>.v<v>.<slot>.r<round>`, ordinal = round). The same key is the same job forever: a retry after a crash, a
 * restore or a reinstall finds the job that exists and never asks (or pays) twice; the owner's "Try again" is the next
 * round = a new request, bounded by [Identity.MAX_ROUNDS] / [Identity.MAX_SHEET_ROUNDS]. Personality and relationship are
 * never part of a request (design §3.5: only the description and spec go to a provider, in P5-04b).
 */
object IdentityJobs {
    const val CATEGORY = "hero"
    /** P5-04a: the free mock route (Hobbies Test). P5-04b brings the owner-approved paid route (G07 envelope D196). */
    const val MOCK_ROUTE = "mock-hero"

    fun target(hid: String, v: Int, slot: String, round: Int): String = "hero.$hid.v$v.$slot.r$round"
    fun entitlement(hid: String, v: Int, slot: String): String = "$hid:v$v:$slot"

    private fun request(hid: String, ver: IdentityVersion, slot: String, round: Int, route: String) =
        GenRequest(CATEGORY, target(hid, ver.v, slot, round), entitlement(hid, ver.v, slot), identityVersion = ver.v,
            canonVersion = ver.spec.canon, route = route, ordinal = round)

    /** The candidate requests of the version's current round (none before the first round). */
    fun candidates(hid: String, ver: IdentityVersion, route: String = ver.route ?: MOCK_ROUTE): List<GenRequest> =
        if (ver.round < 1 || route == Identity.PACK_ROUTE) emptyList() else (1..Identity.CANDIDATES).map { request(hid, ver, "c$it", ver.round, route) }

    /** The six sheet requests of the version's current sheet round (none before a candidate is chosen). */
    fun sheet(hid: String, ver: IdentityVersion, route: String = ver.route ?: MOCK_ROUTE): List<GenRequest> =
        if (ver.sheetRound < 1 || ver.state != Identity.CHOSEN || route == Identity.PACK_ROUTE) emptyList() else Identity.SHEET.map { request(hid, ver, it, ver.sheetRound, route) }

    private val TARGET = Regex("^hero\\.(hid_[0-9a-f]{32})\\.v([0-9]{1,6})\\.([a-z0-9]{1,16})\\.r([0-9]{1,3})$")

    /**
     * The READY pictures of version [v] of hero [hid] among [jobs] (current save history only): candidates and sheet
     * pictures, each with the version the library stored it as and its SHA-256.
     */
    fun collect(jobs: List<GenJob>, hid: String, v: Int, history: String?): Pair<List<IdentityPicture>, List<IdentityPicture>> {
        val mine = jobs.filter { it.state == GenState.READY && it.history == history && it.category == CATEGORY && it.identityVersion == v && it.asset != null }
            .mapNotNull { j ->
                val m = TARGET.matchEntire(j.targetAsset) ?: return@mapNotNull null
                if (m.groupValues[1] != hid || m.groupValues[2].toInt() != v) return@mapNotNull null
                IdentityPicture(m.groupValues[3], m.groupValues[4].toInt(), j.targetAsset, j.storedVersion ?: j.targetVersion, j.asset!!.sha256, j.jobId, j.intent)
            }
        return mine.filter { it.slot.matches(Regex("^c[0-9]+$")) } to mine.filter { it.slot in Identity.SHEET }
    }

    /** The jobs of version [v] that are still waiting (cancelled with the draft). */
    fun open(jobs: List<GenJob>, hid: String, v: Int): List<GenJob> =
        jobs.filter { it.category == CATEGORY && it.identityVersion == v && it.targetAsset.startsWith("hero.$hid.v$v.") && !it.state.final }
}
