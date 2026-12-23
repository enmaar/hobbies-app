package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.WhatNow
import com.hobbies.tracker.ui.components.Cover

/** Screen fix 4 (D894): What now's words in a new skin (pure, unit-tested). */
internal object MythicWhatNowRules {
    /** "Read Ippo", "Watch Frieren", "Play Elden Ring", "Listen to Dune": the suggestion as one short action. */
    fun headline(i: Item): String = when (i.type) {
        MediaType.MANGA, MediaType.EBOOK -> "Read"
        MediaType.AUDIOBOOK -> "Listen to"
        MediaType.ANIME, MediaType.SERIES -> "Watch"
        MediaType.GAME -> "Play"
    } + " " + com.hobbies.tracker.rpg.Rpg.shortTitle(i.title)

    fun timeLabel(t: WhatNow.Time?): String = t?.let { "⏱ ${it.label}" } ?: "⏱ Any time"
    fun moodLabel(m: WhatNow.Mood?): String = m?.let { "${it.emoji} ${it.label}" } ?: "Any mood"
    fun momentLabel(m: Moment?): String = m?.let { "${it.emoji} ${it.label}" } ?: "Any moment"
}

/**
 * Screen fix 4 (D894): What now in a new skin. It opens fully and leads with the answer: one suggestion with its picture,
 * the reason and the next step, one Start, one "Show me another". How much time, the mood and the moment are three small
 * optional buttons at the bottom (each a short menu; nothing is saved, as before). The surprise from the queue, Details
 * (tap the card) and every action are the current sheet's own.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun MythicWhatNowSheet(
    shown: Item?, surprised: Boolean, picked: Moment?, chosen: Moment, manual: Moment?, reason: String,
    ask: WhatNow.Ask, askable: Boolean, offMoments: Set<Moment>, appName: String?,
    onAsk: (WhatNow.Ask) -> Unit, onMoment: (Moment?) -> Unit,
    onStart: () -> Unit, onAnother: (() -> Unit)?, onSwap: () -> Unit, onKeep: () -> Unit,
    onDetails: () -> Unit, onDismiss: () -> Unit,
) {
    val t = Mythic.current
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = t.canvas, dragHandle = null) {
        CompositionLocalProvider(LocalMythic provides t) {
            Box(Modifier.fillMaxSize()) {
                MythicSky(t, height = 240.dp)
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = Mythic.SIDE.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
                        MythicIconButton(Icons.Outlined.Close, "Close", onDismiss)
                        Text("What now?", color = t.text, style = Mythic.h1, modifier = Modifier.semantics { heading() })
                    }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (shown != null) SuggestionCard(shown, surprised, chosen, reason, onDetails)
                        else MythicPanel(Modifier.fillMaxWidth()) {
                            Text(if (picked == null) "Pick something in Library, or choose a moment below." else "Nothing picked for ${chosen.label} yet.", color = t.muted, style = Mythic.body)
                        }
                        if (shown != null) {
                            if (surprised) {
                                MythicPrimary("Swap it in", onSwap, Modifier.fillMaxWidth(), minHeight = 56.dp)
                                MythicSecondary("Keep current", onKeep, Modifier.fillMaxWidth())
                            } else {
                                MythicPrimary(if (appName != null) "Start in $appName" else "Start", onStart, Modifier.fillMaxWidth(), minHeight = 56.dp)
                                onAnother?.let { MythicSecondary("↻ Show me another", it, Modifier.fillMaxWidth()) }
                            }
                        }
                    }
                    // The optional questions: small, at the bottom (not for the car: you only drive there).
                    FlowRow(
                        Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (askable) {
                            SmallMenu(MythicWhatNowRules.timeLabel(ask.time), ask.time != null,
                                listOf<Pair<String, WhatNow.Time?>>("Any time" to null) + WhatNow.Time.entries.map { "⏱ ${it.label}" to it }) { onAsk(ask.copy(time = it)) }
                            SmallMenu(MythicWhatNowRules.moodLabel(ask.mood), ask.mood != null,
                                listOf<Pair<String, WhatNow.Mood?>>("Any mood" to null) + WhatNow.Mood.entries.map { "${it.emoji} ${it.label}" to it }) { onAsk(ask.copy(mood = it)) }
                        }
                        SmallMenu(MythicWhatNowRules.momentLabel(manual), manual != null,
                            listOf<Pair<String, Moment?>>("Any moment" to null) + Moment.entries.filter { it !in offMoments }.map { "${it.emoji} ${it.label}" to it }) { onMoment(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestionCard(i: Item, surprised: Boolean, chosen: Moment, reason: String, onDetails: () -> Unit) {
    val t = LocalMythic.current
    val shape = RoundedCornerShape(Mythic.PIC_RADIUS.dp)
    val pano = SkinArt.remember("media_" + SkinPlusRules.key(i.title) + "_" + SkinPlusRules.word(t.skin))
    val momentArt = if (pano == null && i.bannerUrl.isNullOrEmpty() && i.coverUrl.isNullOrEmpty()) SkinArt.remember(MythicLibraryRules.momentArt(i.moment, t.index)) else null
    Column(
        Modifier.fillMaxWidth().clip(shape).background(t.surface).border(1.dp, t.line, shape)
            .clickable(role = Role.Button, onClickLabel = "Open ${i.title}", onClick = onDetails),
    ) {
        Box(Modifier.fillMaxWidth().height(280.dp).clearAndSetSemantics { }) {
            when {
                pano != null -> Image(pano, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, -0.6f))
                !i.bannerUrl.isNullOrEmpty() -> coil.compose.AsyncImage(i.bannerUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                momentArt != null -> Image(momentArt, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else -> Cover(i, Modifier.fillMaxSize(), emojiSize = 56, alignment = Alignment.TopCenter)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to t.surface)))
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            if (surprised) Text("From your queue", color = t.accent, style = Mythic.label)
            Text(MythicWhatNowRules.headline(i), color = t.text, style = Mythic.h2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            if (!surprised) Text(reason, color = t.text.copy(alpha = 0.86f), style = Mythic.body)
            Spacer(Modifier.height(6.dp))
            Text(if (surprised) "${chosen.emoji} ${chosen.label}" else "Next: " + com.hobbies.tracker.data.Suggest.story(i), color = t.muted, style = Mythic.small)
        }
    }
}

@Composable
private fun <T> SmallMenu(label: String, on: Boolean, options: List<Pair<String, T?>>, onPick: (T?) -> Unit) {
    val t = LocalMythic.current
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Box {
        Box(
            Modifier.heightIn(min = 48.dp).clip(shape).background(t.surface.copy(alpha = 0.9f)).border(1.dp, if (on) t.accent else t.line, shape)
                .clickable(role = Role.DropdownList, onClickLabel = "Choose") { open = true }
                .semantics { stateDescription = if (on) "Chosen" else "Not chosen" }.padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) { Text("$label ▾", color = if (on) t.accent else t.text, style = Mythic.body) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = t.surface) {
            options.forEach { (l, v) -> DropdownMenuItem(text = { Text(l, color = t.text, style = Mythic.body) }, onClick = { open = false; onPick(v) }) }
        }
    }
}
