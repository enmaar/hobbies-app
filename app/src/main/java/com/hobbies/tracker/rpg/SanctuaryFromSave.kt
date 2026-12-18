package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.rpg.SanctuaryLayout.Demo
import com.hobbies.tracker.rpg.SanctuaryLayout.Family
import com.hobbies.tracker.rpg.SanctuaryLayout.State

/**
 * P6-07 (design `master-kit/reports/P6-05-07_design.md` §3.5, D412): the sanctuary, memorial and expedition grounds read
 * from the REAL save instead of the P6-07p demo companions. Pure and read only: it takes the hero file, the titles and
 * the logs and returns the same [SanctuaryLayout.Snapshot] shape the proof draws, so the renderer is unchanged.
 *
 * Nothing here writes, pays or rolls: the expedition history comes from the claimed `exp:` ids and their ledger entries
 * (I06), and an expedition's gift is the frozen ledger amount (or the deterministic roll's text for a keepsake). Viewing
 * can never regrant anything (no reward code reads this file; unit test).
 */
object SanctuaryFromSave {
    fun family(type: String): Family = when (type) {
        MediaType.GAME.name -> Family.GAMES
        MediaType.AUDIOBOOK.name -> Family.AUDIOBOOKS
        MediaType.MANGA.name -> Family.MANGA
        MediaType.ANIME.name -> Family.ANIME
        MediaType.SERIES.name -> Family.SERIES
        else -> Family.BOOKS
    }

    /** The local calendar day (epoch day) of [ms], like the rest of the app's game days. */
    private fun day(ms: Long): Long = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay()

    /**
     * The state the filters name (P5-09 lifecycle), or null when the companion is shown nowhere for now (its title was
     * deleted, or sits on Someday / archived). A companion waiting for the phone's abandon confirm shows as paused.
     */
    fun state(c: CompanionRec, item: Item?): State? = when (Companions.where(c, item)) {
        Companions.Where.MEMORIAL -> State.FALLEN
        Companions.Where.SANCTUARY -> State.FINISHED
        Companions.Where.WAITING -> State.PAUSED
        Companions.Where.AWAY -> if (Companions.falls(c).isNotEmpty()) State.REVIVED else null
        Companions.Where.HERO -> when {
            item?.place == Place.PAUSED -> State.PAUSED
            item?.place == Place.CAUGHT_UP -> State.CAUGHT_UP
            Companions.liveLife(c).lastOrNull()?.kind == Companions.REVIVED -> State.REVIVED
            else -> State.ACTIVE
        }
    }

    /** One real companion as the scene draws it (its record's identity: name, plan, seed, form). */
    fun demo(c: CompanionRec, item: Item?): Demo? {
        if (!Companions.drawable(c)) return null
        val s = state(c, item) ?: return null
        val live = Companions.liveLife(c)
        val fell = Companions.falls(c).lastOrNull()?.at
        val back = fell?.let { f -> live.lastOrNull { it.kind == Companions.REVIVED && it.at >= f }?.at }
        val plan = runCatching { BodyPlan.valueOf(c.plan) }.getOrDefault(BodyPlan.QUAD)
        return Demo(c.id, c.name, item?.title ?: "A title you removed", family(item?.type?.name ?: c.type), plan, c.seed,
            c.form.coerceIn(0, Companions.FORMS - 1), s, fell?.let(::day), back?.let(::day))
    }

    /** Every companion the save holds that is shown somewhere, in a stable order (newest companion first, then id). */
    fun companions(sr: StableRewards, items: List<Item>): List<Demo> {
        if (!Companions.active(sr) && sr.companions.isEmpty()) return emptyList()
        val byId = items.associateBy { it.id }
        return sr.companions.values.distinctBy { it.id }.sortedWith(compareByDescending<CompanionRec> { it.born }.thenBy { it.id })
            .mapNotNull { demo(it, byId[it.item]) }
    }

    /**
     * The expedition history, newest first (at most [max]): every `exp:<log id>` the hero has a record of (claimed now,
     * or booked in the ledger and later taken back). The walker is the logged title's companion; a trip whose log or
     * companion is gone is left out of the picture and the list (said in the report). Read only.
     */
    fun trips(st: RpgState, all: List<Demo>, logs: List<LogEntry>, max: Int = 200): List<SanctuaryLayout.Trip> {
        val booked = st.ledger.entries.filter { it.link == null && Expeditions.isExp(it.ref) }.associateBy { it.ref }
        val refs = (booked.keys + st.claimed.filter { Expeditions.isExp(it) }).distinct()
        if (refs.isEmpty()) return emptyList()
        val logById = logs.associateBy { it.id }
        val byId = all.associateBy { it.id }
        return refs.mapNotNull { ref ->
            val root = ref.substringAfter(':').toLongOrNull() ?: return@mapNotNull null
            val log = logById[root] ?: return@mapNotNull null
            val who = byId[Companions.id(log.itemId)] ?: return@mapNotNull null
            val g = Expeditions.roll(st.seed, root)
            val gold = booked[ref]?.d?.gold ?: g?.gold ?: 0
            val gift = when (g?.kind) {
                Expeditions.GiftKind.SHARDS -> "${g.shards} gear piece${if (g.shards == 1) "" else "s"}"
                Expeditions.GiftKind.KEEPSAKE -> g.keepsake ?: "a keepsake"
                else -> "$gold gold"
            }
            SanctuaryLayout.Trip(ref, who, who.family, gift, day(log.at), undone = ref !in st.claimed) to log.at
        }.sortedWith(compareByDescending<Pair<SanctuaryLayout.Trip, Long>> { it.second }.thenBy { it.first.id }).take(max).map { it.first }
    }

    fun snapshot(st: RpgState, items: List<Item>, logs: List<LogEntry>): SanctuaryLayout.Snapshot {
        val all = companions(st.stable, items)
        return SanctuaryLayout.Snapshot(all, trips(st, all, logs))
    }
}
