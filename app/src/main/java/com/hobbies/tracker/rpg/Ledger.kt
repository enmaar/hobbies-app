package com.hobbies.tracker.rpg

import kotlinx.serialization.Serializable

/** P4-07 failing-first skeleton: the API only (replaced by the implementation in the next commit). */
@Serializable
data class Bal(
    val gold: Int = 0, val earned: Int = 0, val shards: Int = 0, val freezes: Int = 0, val packs: Int = 0, val home: Int = 0,
    val perks: Map<String, Int> = emptyMap(), val stickers: Map<String, Int> = emptyMap(),
)

@Serializable
data class LedgerEntry(val seq: Long, val ref: String, val cls: String, val at: Long, val d: Bal = Bal(), val refund: Int = 0, val link: String? = null)

@Serializable
data class LedgerCheckpoint(val at: Long = 0, val why: String = "", val bal: Bal = Bal(), val claimed: Int = 0, val folded: Int = 0, val foldedFirst: Long = 0, val foldedLast: Long = 0, val foldedHash: String = "")

@Serializable
data class RewardLedger(val version: Int = 0, val seq: Long = 0, val cp: LedgerCheckpoint? = null, val entries: List<LedgerEntry> = emptyList(), val drift: Int = 0)

object Ledger {
    const val VERSION = 1
    const val FOLD_AT = 4000
    const val FOLD_N = 1000
    const val LOOT = "encounter-loot"; const val VICTORY = "encounter-victory"; const val QUEST = "quest"; const val RAID = "raid"
    const val SURPRISE = "surprise"; const val LEVEL = "level"; const val COMP = "compensation"; const val SPEND = "spend"
    const val CORRECTION = "correction"; const val DRIFT = "drift"

    class Audit(val ok: Boolean, val diff: Bal, val overPaid: List<String>, val unclaimed: List<String>)

    fun balances(st: RpgState): Bal = Bal()
    fun ensure(st: RpgState, now: Long, why: String): RpgState = st
    fun post(st: RpgState, ref: String, cls: String, at: Long, d: Bal, refund: Int = 0, link: String? = null): RpgState = st
    fun guard(before: RpgState, after: RpgState, now: Long): RpgState = after
    fun audit(st: RpgState): Audit = Audit(false, Bal(), emptyList(), emptyList())
    fun net(st: RpgState): Map<String, Int> = emptyMap()
    fun fold(st: RpgState): RpgState = st
    fun forCloud(st: RpgState): RpgState = st
    fun afterRestore(st: RpgState, at: Long, why: String): RpgState = st
    fun summary(st: RpgState): String? = null
}

object Shop {
    fun home(st: RpgState, now: Long): RpgState? = null
    fun pack(st: RpgState, now: Long, roll: (Int) -> Sticker?): Pair<RpgState, List<Sticker>>? = null
    fun perk(st: RpgState, p: Perk, now: Long): RpgState = st
}

object HeroFile {
    fun write(f: java.io.File, text: String) { val tmp = java.io.File(f.path + ".tmp"); tmp.writeText(text); tmp.renameTo(f) }
}
