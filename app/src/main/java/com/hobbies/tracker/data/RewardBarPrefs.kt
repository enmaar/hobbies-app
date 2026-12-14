@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.hobbies.tracker.data

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * P5-02a (D178): the next reward bar's display choices. Kept on this phone only, like the Continue bar's
 * ([BarPrefs]): not part of "your save", not in backups, not synced, not in the hero file, and no reward meaning.
 * Losing them only brings back the defaults: the bar on Hero, not on Home, nothing pinned.
 */
@Serializable
data class RewardBarPrefs(
    /** Also show the bar on Home. Off by default (D178). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val onHome: Boolean = false,
    /** The pinned candidate's key ([com.hobbies.tracker.rpg.NextReward.Candidate.key]), or empty for the default pick. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val pin: String = "",
) {
    val pinned: String? get() = pin.ifBlank { null }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
        fun decode(text: String?): RewardBarPrefs =
            if (text.isNullOrBlank()) RewardBarPrefs() else runCatching { json.decodeFromString(serializer(), text) }.getOrNull() ?: RewardBarPrefs()
        fun encode(p: RewardBarPrefs): String = json.encodeToString(serializer(), p)
    }
}
