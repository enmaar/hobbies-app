package com.hobbies.tracker.ui

import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.ScrollLearning
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.screens.LocalMythic
import com.hobbies.tracker.ui.screens.Mythic
import com.hobbies.tracker.ui.screens.MythicLibraryRules
import com.hobbies.tracker.ui.screens.MythicPrimary
import com.hobbies.tracker.ui.screens.MythicSecondary
import com.hobbies.tracker.ui.screens.SkinArt
import com.hobbies.tracker.ui.screens.SkinPlusRules

/** Screen fix 3 (D893): the words of the scroll pop-up and the Shorts blocker in a new skin (pure, unit-tested). */
object ScrollCardLook {
    /** The big button says the real next step: "Read chapter 732", "Watch S2 E4", "Grab your Steam Deck". */
    fun nextLabel(pick: Item, moment: Moment): String = when {
        moment == Moment.DECK -> "Grab your Steam Deck"
        moment == Moment.KOBO -> "Grab your Kobo"
        else -> when (pick.type) {
            MediaType.MANGA -> "Read chapter ${pick.chapter + 1}"
            MediaType.AUDIOBOOK -> "Listen to chapter ${pick.chapter + 1}"
            MediaType.ANIME, MediaType.SERIES -> "Watch " + com.hobbies.tracker.data.Suggest.nextStep(pick)
            MediaType.GAME -> "Play now"
            MediaType.EBOOK -> "Read now"
        }
    }

    /** The answers that mean you chose a hobby (or the calm night choice) over the feed. */
    private val CHOSE = setOf(ScrollLearning.Answer.HOBBY.name, ScrollLearning.Answer.OTHER.name, ScrollLearning.Answer.PHONE_DOWN.name, ScrollLearning.Answer.DEAL.name)

    /** Pop-up swipe (D1002): at most this many titles to swipe through. */
    const val MAX_SWIPE = 5

    /**
     * Pop-up swipe (D1002): [first] (the card's suggestion), then the other current picks you could start now, in moment
     * order: never the car, a switched-off or hidden moment, or a set-aside title. At most [MAX_SWIPE].
     */
    fun swipeTitles(first: Item, active: List<Item>, off: Set<Moment>, hidden: Set<Moment>): List<Item> {
        val rest = com.hobbies.tracker.data.MomentSwitch.eligibleActive(active, off)
            .filter { it.id != first.id && it.moment != Moment.CAR && it.moment !in hidden }
            .sortedWith(compareBy<Item>({ it.moment.ordinal }, { it.id }))
            .distinctBy { it.moment }
        return (listOf(first) + rest).take(MAX_SWIPE)
    }

    /**
     * "Done by 22:54" (D1003): the clock time the next step ends if you start now (its usual minutes, an episode's own
     * length). Null for a game (a session has no set length) or a step without minutes.
     */
    fun doneBy(pick: Item, now: Long, zone: java.time.ZoneId, is24: Boolean): String? {
        if (pick.type == MediaType.GAME) return null
        val mins = com.hobbies.tracker.data.Suggest.stepMinutes(pick)
        if (mins <= 0) return null
        val t = java.time.Instant.ofEpochMilli(now + mins * 60_000L).atZone(zone).toLocalTime()
        val f = java.time.format.DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", java.util.Locale.ENGLISH)
        return "Done by " + t.format(f)
    }

    /** The swipe hint under the picture: "Swipe for another · 2 of 4". */
    fun swipeHint(index: Int, size: Int): String? = if (size < 2) null else "Swipe for another · ${index + 1} of $size"

    /**
     * "This week you chose a hobby 4 of 6 times": the pop-ups of the last 7 days (the open one [except] not counted, night
     * ones included). Null when there were none (or "Learn from pop-ups" is off, which keeps no history).
     */
    fun weekLine(records: List<com.hobbies.tracker.data.Catch>, now: Long, except: String?): String? {
        val week = records.filter { it.id != except && it.at in (now - 7 * 86_400_000L)..now }
        if (week.isEmpty()) return null
        val chose = week.count { it.answer in CHOSE }
        return "This week you chose a hobby $chose of ${week.size} " + if (week.size == 1) "time" else "times"
    }
}

/**
 * Screen fix 3 (D893): the scroll pop-up and the Shorts blocker in a new skin. The top half is the waiting title's own
 * picture (its skin panorama, banner or cover; at night the skin's quiet bedtime painting), then the title, its next step
 * and why, one big button with the real next step, the small choices and how often you chose a hobby this week. No motion
 * at all (calm in the car and at bedtime, fast to open); every button keeps the current card's action.
 */
@Composable
fun MythicCatchCard(
    pick: Item?, moment: Moment, night: Boolean, heading: String, story: String?, why: String,
    primary: String, onPrimary: () -> Unit, secondary: List<Pair<String, () -> Unit>>, weekLine: String?,
    extra: @Composable ColumnScope.() -> Unit = {},
    /** Pop-up deal (D1000): "1 chapter, then 5 min free", a full-width choice under the big button. */
    deal: Pair<String, () -> Unit>? = null,
    /** Pop-up swipe (D1002): called with +1 (next) or -1 (back) on a sideways swipe; null: no swipe. */
    onSwipe: ((Int) -> Unit)? = null,
    swipeHint: String? = null,
) {
    val t = Mythic.current
    CompositionLocalProvider(LocalMythic provides t) {
        Box(Modifier.fillMaxSize().background(t.canvas)) {
            // D1002: the picture slides with the swipe (a short move you made yourself; nothing moves on its own).
            androidx.compose.animation.AnimatedContent(
                targetState = pick,
                contentKey = { it?.id },
                transitionSpec = {
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) togetherWith
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)))
                },
                label = "catch-picture",
            ) { p -> CatchPicture(p, moment, night, t) }
            val swipeNow by androidx.compose.runtime.rememberUpdatedState(onSwipe)
            val swipeMod = if (onSwipe == null) Modifier else Modifier.pointerInput(Unit) {
                var total = 0f
                val need = 64.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = { if (kotlin.math.abs(total) > need) swipeNow?.invoke(if (total < 0) 1 else -1); total = 0f },
                    onDragCancel = { total = 0f },
                ) { change, dx -> total += dx; change.consume() }
            }
            Column(
                Modifier.fillMaxSize().then(swipeMod).verticalScroll(rememberScrollState()).navigationBarsPadding().imePadding().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(if (swipeHint != null) 306.dp else 330.dp))
                swipeHint?.let { Text(it, color = t.muted, style = Mythic.small, textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 6.dp)) }
                Text(heading, color = t.text, style = Mythic.h2, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                story?.let { Text(it, color = t.text.copy(alpha = 0.86f), style = Mythic.body, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp)) }
                Text(why, color = t.muted, style = Mythic.small, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
                Spacer(Modifier.height(40.dp))
                MythicPrimary(primary, onPrimary, Modifier.fillMaxWidth(), minHeight = 58.dp)
                deal?.let { (label, go) ->
                    Spacer(Modifier.height(10.dp))
                    MythicSecondary(label, go, Modifier.fillMaxWidth(), minHeight = 52.dp)
                }
                if (secondary.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        secondary.forEach { (label, go) -> MythicSecondary(label, go, Modifier.weight(1f), minHeight = 48.dp) }
                    }
                }
                weekLine?.let { Text(it, color = t.muted, style = Mythic.small, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 18.dp)) }
                extra()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun CatchPicture(pick: Item?, moment: Moment, night: Boolean, t: Mythic.Tokens) {
    val pano = if (pick != null && !night) SkinArt.remember("media_" + SkinPlusRules.key(pick.title) + "_" + SkinPlusRules.word(t.skin)) else null
    val momentArt = if (pano == null && (night || pick == null || (pick.bannerUrl.isNullOrEmpty() && pick.coverUrl.isNullOrEmpty())))
        SkinArt.remember(MythicLibraryRules.momentArt(if (night) Moment.BEDTIME else moment, t.index)) else null
    Box(Modifier.fillMaxWidth().fillMaxHeight(0.56f).clearAndSetSemantics { }) {
        when {
            pano != null -> Image(pano, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, -0.6f))
            momentArt != null -> Image(momentArt, null, Modifier.fillMaxSize().graphicsLayer { alpha = if (night) 0.55f else 0.9f }, contentScale = ContentScale.Crop)
            !pick?.bannerUrl.isNullOrEmpty() -> coil.compose.AsyncImage(pick!!.bannerUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            pick != null -> Cover(pick, Modifier.fillMaxSize(), emojiSize = 64, alignment = Alignment.TopCenter)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.6f to t.canvas.copy(alpha = 0.35f), 1f to t.canvas)))
    }
}
