package com.hobbies.tracker.rpg

/**
 * P6-03 proof (design §3.3, D254): the step-up reveal of one vault line, pure. Opening a line starts at its own level
 * (Secret, Hint or Preview) and each tap shows one level more, up to Full. Only [Vault] rules change the line: it
 * becomes revealed when Full is first on screen (skip included, because skip goes straight to Full); leaving before Full
 * keeps it ready, so it shows again next time. A waiting line (car, bedtime) or a revoked one never opens. Nothing is
 * paid or taken here: the reward was paid when it was earned (C05), so viewing never changes it.
 */
object RevealSteps {
    /** The level to open [e] at, or null when it must not be shown now (waiting or revoked). */
    fun start(e: VaultEntry): Int? = when (e.state) {
        Vault.READY -> e.level.coerceIn(Vault.SECRET, Vault.FULL)
        Vault.REVEALED -> Vault.FULL
        else -> null
    }

    /** One level more (Full stays Full). */
    fun next(level: Int): Int = (level + 1).coerceIn(Vault.SECRET, Vault.FULL)

    /** The vault after [shown] was on screen for line [id]: Full reveals it; anything less changes nothing. */
    fun afterShown(v: RewardVault, id: String, shown: Int): RewardVault = if (shown >= Vault.FULL) Vault.reveal(v, setOf(id)) else v

    /** The vault after "Reveal all": every unseen line revealed (the same rule the vault card uses). */
    fun revealAll(v: RewardVault): RewardVault = Vault.reveal(v)
}
