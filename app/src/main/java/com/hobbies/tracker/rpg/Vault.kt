package com.hobbies.tracker.rpg

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

/**
 * P5-03b (D184, D187, D188, D189; I08 producer, G15): one line of the reward vault. The reward itself was paid when it was
 * earned (hero + ledger, as always); this line only says how and whether it has been shown. One line per paid reward id
 * ([id] = `vault:<rewardId>`), or per shown-only moment (`vault:level:<n>`, `vault:shop:…`, `vault:legacy:<n>`).
 */
@Serializable
data class VaultEntry(
    val id: String,
    /** The paid reward id (a key of `RpgState.claimed`), or null for a moment that pays nothing itself (level-up, legacy line). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val reward: String? = null,
    /** surprise | first-win | combo | level | kill | sticker | home | freeze | legacy | story… */
    val cls: String,
    /** When it was earned (or moved in, for a legacy line). */
    val at: Long,
    /** [Vault.WAITING] → [Vault.READY] → [Vault.REVEALED]; [Vault.REVOKED] when Undo took the reward back. */
    val state: String,
    /** How much shows before it is revealed: [Vault.SECRET] 1, [Vault.HINT] 2, [Vault.PREVIEW] 3, [Vault.FULL] 4. */
    val level: Int = Vault.PREVIEW,
    val title: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val text: String = "",
    @EncodeDefault(EncodeDefault.Mode.NEVER) val rarity: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val sticker: String? = null,
    /** True for a full-screen big moment (level-up, boss, rare sticker, new home); false for a small banner line. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val big: Boolean = false,
    val v: Int = Vault.ENTRY_VERSION,
)

/** P5-03b: the reward vault (phone only: never in the online hero row; in every Hobbies backup from format 19). */
@Serializable
data class RewardVault(
    /** 0 = the old night stash and big-moment queue have not been moved in yet; [Vault.VERSION] once they have. */
    val version: Int = 0,
    val entries: List<VaultEntry> = emptyList(),
    /** Lines folded into a count (bounded storage): shown ones older than [Vault.KEEP_DAYS] days, and any past the caps of [Vault.cap]. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val folded: Int = 0,
)

/**
 * P5-03b: the vault rules, pure (unit-tested). Nothing here pays, re-rolls or takes anything (C05): revealing only
 * changes [VaultEntry.state]. A line is never made twice (one per id), so a restore, a stale callback or a second round
 * can't make a second line, and a redo after Undo brings the same line back.
 */
object Vault {
    const val VERSION = 1
    const val ENTRY_VERSION = 1
    const val WAITING = "waiting"
    const val READY = "ready"
    const val REVEALED = "revealed"
    const val REVOKED = "revoked"
    const val SECRET = 1
    const val HINT = 2
    const val PREVIEW = 3
    const val FULL = 4
    const val KEEP_DAYS = 90
    /** Hard bound on kept lines (oldest revealed/revoked fold first; unseen ones only past their own caps, [Vault.cap]). */
    const val MAX_KEPT = 500
    const val LEGACY = "legacy"
    /** Review B-4: unseen small lines kept (the newest); older ones are revealed into the count. Showing only, never pay. */
    const val MAX_UNSEEN_SMALL = 100
    /** Review round 2 (A-1): the same for unseen big moments (the old queue kept 12); the newest are played. */
    const val MAX_UNSEEN_BIG = 30
    private const val DAY_MS = 86_400_000L

    fun idOf(rewardId: String) = "vault:$rewardId"

    /** D184 defaults: Preview for ordinary rewards, Secret for story-linked ones (never above P5-01's wall level). */
    fun levelFor(cls: String): Int = if (cls.startsWith("story")) SECRET else PREVIEW

    fun unseen(e: VaultEntry) = e.state == WAITING || e.state == READY

    /** Adds [e] once. An existing line keeps its state, except a revoked one, which a redo brings back as [e]'s state. */
    fun put(v: RewardVault, e: VaultEntry): RewardVault {
        val i = v.entries.indexOfFirst { it.id == e.id }
        // ChatGPT F03: every addition keeps the count caps on the state that is saved (rounds, shop, the move).
        if (i < 0) return cap(v.copy(entries = v.entries + e))
        val old = v.entries[i]
        if (old.state != REVOKED) return v
        return cap(v.copy(entries = v.entries.toMutableList().also { it[i] = old.copy(state = e.state) }))
    }

    /** Undo took these reward ids back: their lines become [REVOKED] (kept, so a redo reuses them). */
    fun revoke(v: RewardVault, rewardIds: Set<String>): RewardVault {
        if (rewardIds.isEmpty() || v.entries.none { it.reward in rewardIds && it.state != REVOKED }) return v
        return v.copy(entries = v.entries.map { if (it.reward in rewardIds && it.state != REVOKED) it.copy(state = REVOKED) else it })
    }

    /** [ids] (all unseen lines when null) are revealed. Revealing twice, or a revoked line, changes nothing. */
    fun reveal(v: RewardVault, ids: Set<String>? = null): RewardVault {
        if (v.entries.none { unseen(it) && (ids == null || it.id in ids) }) return v
        return v.copy(entries = v.entries.map { if (unseen(it) && (ids == null || it.id in ids)) it.copy(state = REVEALED) else it })
    }

    /**
     * The unseen small lines a banner can show (night/car surprises), read only. Review round 2 (B-4): Secret and Hint
     * lines are never in it; they wait for the card. ChatGPT F02: the screen reads these, shows the banner and only then
     * marks them revealed ([reveal] with their ids), so a line is never used up before it was on screen.
     */
    fun peekQuiet(v: RewardVault): List<VaultEntry> = v.entries.filter { !it.big && unseen(it) && it.level >= PREVIEW }

    /** The unseen big moments, oldest first, read only (ChatGPT F02: revealed one by one once each has played). */
    fun peekBig(v: RewardVault): List<VaultEntry> = v.entries.filter { it.big && unseen(it) }.sortedBy { it.at }

    /** [peekQuiet] and reveal them in one step (test hooks and the Hobbies Test checks); the vault and what to show. */
    fun takeQuiet(v: RewardVault): Pair<RewardVault, List<VaultEntry>> {
        val out = peekQuiet(v)
        return (if (out.isEmpty()) v else reveal(v, out.map { it.id }.toSet())) to out
    }

    /** [peekBig] and reveal them in one step (unit tests); the vault and the moments to play (oldest first). */
    fun takeBig(v: RewardVault): Pair<RewardVault, List<VaultEntry>> {
        val out = peekBig(v)
        return (if (out.isEmpty()) v else reveal(v, out.map { it.id }.toSet())) to out
    }

    /** Waiting lines become ready (called when the app is lively again: not at night, not driving). */
    fun wake(v: RewardVault): RewardVault =
        if (v.entries.none { it.state == WAITING }) v else v.copy(entries = v.entries.map { if (it.state == WAITING) it.copy(state = READY) else it })

    /** Revealed/revoked lines older than [KEEP_DAYS] (and the oldest past [MAX_KEPT]) fold into [RewardVault.folded]. */
    fun fold(v: RewardVault, now: Long): RewardVault {
        val cut = now - KEEP_DAYS * DAY_MS
        val drop = v.entries.filter { !unseen(it) && it.at < cut }.map { it.id }.toSet()
        return cap(if (drop.isEmpty()) v else v.copy(entries = v.entries.filter { it.id !in drop }, folded = v.folded + drop.size))
    }

    /**
     * The count caps (ChatGPT F03: applied by [put] and [fold], so no saved vault is ever past them): unseen small lines
     * keep the newest [MAX_UNSEEN_SMALL], unseen big ones the newest [MAX_UNSEEN_BIG], all lines at most [MAX_KEPT] (shown
     * ones fold first). Folding changes only what is listed, never what was paid.
     */
    fun cap(v: RewardVault): RewardVault {
        val small = v.entries.filter { !it.big && unseen(it) }
        val bigs = v.entries.filter { it.big && unseen(it) }
        if (small.size <= MAX_UNSEEN_SMALL && bigs.size <= MAX_UNSEEN_BIG && v.entries.size <= MAX_KEPT) return v
        var drop = emptySet<String>()
        if (small.size > MAX_UNSEEN_SMALL) drop = drop + small.sortedBy { it.at }.take(small.size - MAX_UNSEEN_SMALL).map { it.id }
        if (bigs.size > MAX_UNSEEN_BIG) drop = drop + bigs.sortedBy { it.at }.take(bigs.size - MAX_UNSEEN_BIG).map { it.id }
        val left = v.entries.size - drop.size
        if (left > MAX_KEPT) drop = drop + v.entries.filter { !unseen(it) && it.id !in drop }.sortedBy { it.at }.take(left - MAX_KEPT).map { it.id }
        return v.copy(entries = v.entries.filter { it.id !in drop }, folded = v.folded + drop.size)
    }

    /**
     * The vault part of a reward round, before paying ([start] = the hero as the round found it, [h] = after the round's
     * preparation): rewards Undo took back in this round ([start] claims that [h] no longer has) turn [REVOKED]; the
     * one-time move runs (when there is nothing to move it needs no copy; otherwise only with [moveOk], the checked safety
     * copy of this save); old shown lines fold.
     */
    fun prepare(start: RpgState, h: RpgState, now: Long, moveOk: Boolean): RpgState {
        var v = revoke(h.vault, start.claimed - h.claimed)
        var b = if (v === h.vault) h else h.copy(vault = v)
        if (b.vault.version < VERSION && b.cls != null && (!needsMove(b) || moveOk)) b = migrate(b, now)
        v = fold(b.vault, now)
        return if (v === b.vault) b else b.copy(vault = v)
    }

    /** A paid surprise / first win / combo: shown now ([calm] false: revealed with its banner) or waiting (night, car). */
    fun surprise(v: RewardVault, rewardId: String, kind: String, title: String, sub: String, calm: Boolean, now: Long): RewardVault {
        // Review A-2: the ledger's class names (first-win, combo), as the vault's documented classes.
        val cls = when (kind) { DayWins.FIRST -> Ledger.FIRST_WIN; DayWins.COMBO -> Ledger.COMBO; else -> "surprise" }
        return put(v, VaultEntry(idOf(rewardId), rewardId, cls, now, if (calm) WAITING else REVEALED, levelFor(cls), title, sub))
    }

    /**
     * The big moments of one reward round, each with its vault line id and the paid reward id it shows (review A-1/B-1:
     * a rare sticker drawn by a boss kill or a lucky find gets its own line `vault:sticker:<eventId>`, never the id of
     * that kill's or surprise's own line). Pure; the round adds them with [big].
     */
    fun roundMoments(
        firstTime: Boolean, level: Int, clsLabel: String, levelUp: Boolean, startText: String,
        kills: List<RpgEvent>, comp: RpgEvent?, rare: List<Pair<RpgEvent, Sticker>>,
    ): List<Pair<Pair<String, String?>, BigMoment>> {
        if (firstTime) return listOf(("vault:start" to null) to BigMoment("level", "Level $level $clsLabel", startText))
        val out = mutableListOf<Pair<Pair<String, String?>, BigMoment>>()
        if (levelUp) out += ("vault:level:$level" to null) to BigMoment("level", "Level $level!", "You reached level $level. +1 skill point.")
        if (kills.size > 3) out += ("vault:kills:${kills.first().id}" to null) to BigMoment("kill", "${kills.size} bosses defeated!", "Big loot drop: ${kills.sumOf { it.gold }} gold.")
        else kills.forEach { out += (idOf(it.id) to it.id) to BigMoment("kill", if (it.kind == Encounters.WIN_KIND) "Fight won!" else "Boss defeated!", "${it.label.removePrefix("Defeated ")} · ${Rpg.tierNames[it.tier - 1]} · +${it.gold} gold") }
        comp?.let { out += (idOf(it.id) to it.id) to BigMoment("freeze", "${it.label.replaceFirstChar { c -> c.uppercase() }} ❄️", "A fix in the app: freezes that an old bug spent on days before you bought them are yours again. They protect missed days from today on.") }
        rare.forEach { (e, stk) -> out += ("vault:sticker:${e.id}" to e.id) to BigMoment("sticker", "${stk.rarity.label} sticker!", "${stk.name} · ${stk.set.short}", stk.rarity.name, sticker = stk.id) }
        return out
    }

    /** A big moment to play ([calm]: waiting until the next lively moment; otherwise ready). */
    fun big(v: RewardVault, id: String, rewardId: String?, m: BigMoment, calm: Boolean, now: Long): RewardVault =
        put(v, VaultEntry(id, rewardId, m.kind, now, if (calm) WAITING else READY, levelFor(m.kind), m.title, m.text, m.rarity, m.sticker, big = true))

    /** After an exact restore or a recovery (D142): big moments that came with the file are not played again. */
    fun afterRestore(v: RewardVault, at: Long): RewardVault =
        if (v.entries.none { it.big && unseen(it) && it.at <= at }) v
        else v.copy(entries = v.entries.map { if (it.big && unseen(it) && it.at <= at) it.copy(state = REVEALED) else it })

    /**
     * ChatGPT F04: a line moved from the old stash or big-moment queue. The old queues kept only display text, never the
     * reward id, so such a line has no reward link ([VaultEntry.reward] null) and an undo can never take it back: it is a
     * historical record of something paid before the vault, shown as such ("from before the vault"), never ownership.
     * No id is ever guessed for it.
     */
    fun isLegacy(e: VaultEntry) = e.reward == null && e.id.startsWith("vault:legacy:")

    /** Whether the one-time move of the old night stash and untagged big moments still has something to move. */
    fun needsMove(st: RpgState) = st.vault.version < VERSION && (st.stash.isNotEmpty() || st.pending.any { it.item == null })

    /**
     * The one-time move (after a checked safety copy when [needsMove]): every old night-stash line and every untagged big
     * moment becomes a [READY] line `vault:legacy:<n>` (never seen, so not revealed). Tagged recap rewards (B17) stay in
     * `pending` for their recap. Nothing is paid or taken. Done once ([RewardVault.version]).
     */
    fun migrate(st: RpgState, now: Long): RpgState {
        if (st.vault.version >= VERSION) return st
        var v = st.vault
        var n = v.entries.mapNotNull { e -> e.id.removePrefix("vault:legacy:").takeIf { it != e.id }?.toIntOrNull() }.maxOrNull() ?: 0
        for (line in st.stash) {
            v = put(v, VaultEntry("vault:legacy:${++n}", null, LEGACY, now, READY, PREVIEW, line.substringBefore(" · "), line.substringAfter(" · ", "")))
        }
        for (m in st.pending.filter { it.item == null }) {
            v = put(v, VaultEntry("vault:legacy:${++n}", null, m.kind, m.at, READY, PREVIEW, m.title, m.text, m.rarity, m.sticker, big = true))
        }
        return st.copy(stash = emptyList(), pending = st.pending.filter { it.item != null }, vault = v.copy(version = VERSION))
    }

    /** The two lines to show for [e] before it is revealed, by its level (after reveal: everything). */
    fun shown(e: VaultEntry): Pair<String, String> {
        if (e.state == REVOKED) return "Taken back" to "Undo took this reward back."
        if (e.state == REVEALED) return e.title to e.text
        return when (e.level) {
            SECRET -> "Something is waiting" to "Reveal it when you like."
            HINT -> kindName(e.cls) to (e.rarity?.let { r -> Rarity.entries.firstOrNull { it.name == r }?.label } ?: "")
            else -> e.title to e.text
        }
    }

    fun kindName(cls: String): String = when (cls) {
        "first-win" -> "First win"
        "combo" -> "Combo"
        "level" -> "Level up"
        "kill" -> "Boss reward"
        "sticker" -> "Sticker"
        "home" -> "New home"
        "freeze" -> "Streak freeze"
        Cards.CARD_MOMENT -> "Milestone card"
        else -> if (cls.startsWith("story")) "Story" else "Surprise"
    }

    fun toMoment(e: VaultEntry) = BigMoment(e.cls, e.title, e.text, e.rarity, e.at, e.sticker)
}
