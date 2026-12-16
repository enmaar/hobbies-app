package com.hobbies.tracker.rpg

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.File

/**
 * P7-04a (D532): the one way an online hero reaches this phone is the section contract's replace
 * ([HeroBook.replaceFromCloud] → [HeroSections.compose]). The tests that used the retired merge path
 * (`RewardRound.mergeRemote` / `RpgStore.applyRemote` / `*.forMerge`) moved here, with assertions at least as strict.
 */
object TestReplace {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** [st] exactly as it arrives from the online hero row (what [RpgStore.cloudJson] sends, read back). */
    fun online(st: RpgState): RpgState = json.decodeFromString(RpgState.serializer(), json.encodeToString(RpgState.serializer(), HeroSections.forCloud(st)))

    /** The contract alone (no files): what [HeroBook.replaceFromCloud] composes before its card note. */
    fun pure(local: RpgState, remote: RpgState): RpgState {
        val o = online(remote)
        return HeroSections.compose(local, o, Identity.forReplace(local.identity, o.identity))
    }

    /** The result of the real replace and the checked kept copy of the phone's hero (null when none was needed). */
    class Done(val ok: Boolean, val state: RpgState, val kept: RpgState?)

    /** The real [HeroBook.replaceFromCloud] on a throwaway folder holding [local]. */
    fun book(local: RpgState, remote: RpgState, now: Long = 1_800_000_000_000L): Done = runBlocking {
        val dir = File(System.getProperty("java.io.tmpdir"), "p704a-replace-" + java.util.UUID.randomUUID()).apply { mkdirs() }
        try {
            val b = HeroBook(dir, clock = { now }, migrate = { st, _ -> StickerMigration.Result(st, 0, 0, 0) })
            b.replaceExact(local, "test", imported = false)
            val ok = b.replaceFromCloud(online(remote))
            Done(ok, b.state.value, b.keptLedgers().lastOrNull()?.let { b.decode(it.readText()) })
        } finally { dir.deleteRecursively() }
    }
}
