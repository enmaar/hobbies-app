package com.hobbies.tracker.rpg

import com.hobbies.tracker.data.RestoreEpoch

/**
 * P4-14b: the save a favourite, look or Cozy mark belongs to ([MarkFlow]). A [Token] is taken when the mark starts; the
 * mark's reward round saves it only while [still] holds: no backup restore started since (the restore generation) and
 * the hero was not replaced by the online profile since ([heroReplaced]: recovery, another phone's hero).
 */
class MarkGuard(private val epoch: RestoreEpoch) {
    data class Token(val restore: Long, val hero: Long)

    @Volatile private var hero = 0L

    /** The token to tie a mark to, or null while a restore or its recovery holds the guard. */
    fun current(): Token? = epoch.current()?.let { Token(it, hero) }

    /** The hero is about to be replaced by one from the online profile: marks started before it must not land. */
    fun heroReplaced() { hero++ }

    /** Runs [replace] (the hero swapped for one from the online profile) with in-flight marks invalidated. */
    suspend fun <R> replacing(replace: suspend () -> R): R { heroReplaced(); return replace() }

    fun still(t: Token): Boolean = current() == t
}
