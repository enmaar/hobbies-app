package com.hobbies.tracker.discovery

import com.hobbies.tracker.BuildConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * P7-01 (D272 option B, owner 2026-12-16): AI help in Discover only when the owner taps "Ask AI why", never on its own.
 *
 * What may leave the phone is fixed here ([payload]): the candidate's title, category, year, maker and source genres,
 * plus the owner's liked titles' genres and their "not for me" reasons. Never prayer, fitness, places, times, scroll
 * data, notes, item ids or the hero. AI text is paid work: it may only ever run through the one financial gateway and
 * journal inside an owner-approved G07 envelope (rule 14, AM-02/I14). No text route and no envelope exist yet, so the
 * real app's [Off] answers honestly and sends nothing; Hobbies Test uses the free [Mock] (no network at all).
 */
@Serializable
data class AiPayload(
    val title: String,
    val category: String,
    val year: Int? = null,
    val creator: String? = null,
    val tags: List<String> = emptyList(),
    /** Genres of titles the owner liked in Discover (no titles of their own list). */
    val likedTags: List<String> = emptyList(),
    /** The owner's "not for me" reasons, as counts per reason name. */
    val notForMe: Map<String, Int> = emptyMap(),
)

sealed interface AiAnswer {
    data class Reason(val text: String, val test: Boolean) : AiAnswer
    /** Nothing was sent and nothing was spent: the plain sentence says why. */
    data class Unavailable(val why: String) : AiAnswer
}

interface DiscoverAi {
    /** The owner's tap. Never called by a refresh, a worker or a widget. */
    suspend fun explain(p: AiPayload): AiAnswer

    /** Real app: no G07 envelope and no gateway text route yet. Sends nothing, spends nothing. */
    object Off : DiscoverAi {
        const val WHY = "AI reasons aren't switched on yet: they need their own monthly AI budget first. Nothing was sent or spent."
        override suspend fun explain(p: AiPayload): AiAnswer = AiAnswer.Unavailable(WHY)
    }

    /** Hobbies Test: a free, local stand-in built only from the payload (proves the payload and the tap path). */
    object Mock : DiscoverAi {
        override suspend fun explain(p: AiPayload): AiAnswer {
            val shared = p.tags.filter { it in p.likedTags }.take(2)
            val text = buildString {
                append("(Test reason, no AI) ")
                append(p.title)
                if (shared.isNotEmpty()) append(" shares ").append(shared.joinToString(" and ")).append(" with titles you liked")
                else if (p.tags.isNotEmpty()) append(" is ").append(p.tags.take(2).joinToString(" and "))
                append('.')
            }
            return AiAnswer.Reason(text, test = true)
        }
    }

    companion object {
        /** The AI helper this build uses. */
        val current: DiscoverAi get() = if (BuildConfig.IS_TEST) Mock else Off

        private val json = Json { encodeDefaults = false }

        /** The only payload builder (AC6): allowed fields only, everything else stays on the phone. */
        fun payload(c: Candidate, feedback: List<Feedback>): AiPayload = AiPayload(
            title = c.title.take(200),
            category = c.category.name,
            year = c.year,
            creator = c.creator?.take(100),
            tags = c.tags.take(8),
            likedTags = feedback.filter { it.verdict == Verdict.LIKE }.flatMap { it.tags }.distinct().take(12),
            notForMe = feedback.mapNotNull { it.reason?.name }.groupingBy { it }.eachCount(),
        )

        /** The exact text a gateway job would carry (for the unit test on the built payload). */
        fun wire(p: AiPayload): String = json.encodeToString(AiPayload.serializer(), p)
    }
}
