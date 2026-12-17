package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.generation.MediaJobs
import com.hobbies.tracker.rpg.CardShelf
import com.hobbies.tracker.rpg.MediaShelf
import com.hobbies.tracker.ui.theme.C

/**
 * Media cards B (D570–D574): one shelf per title you are enjoying, cards in story order. Owned cards light up, unlocked
 * ones show their name and where they wait, cards still ahead show what D570 allows. Display only; shown only while
 * [MediaShelf.on] (switched off in the app until media cards A, D571). Media cards C1 (D655): an owned card shows its
 * painted picture once the picture library has it ([MediaJobs.pump], Hobbies Test's free mock route for now), else the frame.
 */
fun LazyListScope.mediaCards(owned: Map<String, Int>, hidden: (MediaShelf.Title, MediaShelf.Card) -> Boolean = { _, c -> c.spoiler }) {
    val sets = MediaShelf.sets
    if (sets.isEmpty()) return
    item(key = "mc-head") {
        val ctx = LocalContext.current
        // Cheap when nothing waits: the pump runs the queue only while a card picture is waiting.
        LaunchedEffect(owned.size) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                try { MediaJobs.pump(ctx) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    com.hobbies.tracker.system.CrashLog.error(ctx, "media card pictures", e)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("From your media", color = C.Text, fontWeight = FontWeight.Bold)
            Text("Each title you start brings 5 cards, and 5 more at every 20 % of it, in story order.", color = C.Muted, fontSize = 12.sp)
        }
    }
    for (t in sets) {
        val sum = MediaShelf.summary(t, owned)
        item(key = "mc-h:${t.key}") {
            val next = sum.nextAt?.let { " · next ${sum.nextCount} at $it %" } ?: " · all unlocked"
            Text("${t.title} · ${sum.owned}/${sum.total}$next", color = C.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                modifier = Modifier.padding(top = 6.dp))
        }
        MediaShelf.slots(t, owned, hidden = { hidden(t, it) }).chunked(3).forEachIndexed { i, row ->
            item(key = "mc-r:${t.key}:$i") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { s -> Box(Modifier.weight(1f)) { MediaSlot(t, s) } }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun MediaSlot(t: MediaShelf.Title, s: MediaShelf.Slot) {
    val pics by MediaJobs.pictures.collectAsState()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (s.back) PlainBack(Modifier.fillMaxWidth(), MediaShelf.spoken(s))
        else CardFrame(
            CardShelf.Entry(s.card.id, s.card.name, s.card.rarity, "media/${t.key}", s.count, null, null, false, null),
            Modifier.fillMaxWidth(),
            nameShown = s.showName,
            centre = if (s.state == MediaShelf.State.LOCKED) "?" else "✦",
            spokenAs = MediaShelf.spoken(s),
            painted = if (s.state == MediaShelf.State.OWNED) pics[s.card.id] else null,
        )
        Text(s.caption, color = C.Faint, fontSize = 10.sp, textAlign = TextAlign.Center, maxLines = 2,
            // The card already says its caption (spokenAs); one stop, not two.
            modifier = Modifier.padding(top = 2.dp).clearAndSetSemantics { })
    }
}

/** D570 option B / every spoiler card still ahead: the plain back, no tier and no name. */
@Composable
private fun PlainBack(modifier: Modifier, spoken: String) {
    Box(modifier.aspectRatio(0.72f).clip(RoundedCornerShape(12.dp)).background(C.Surface)
        .border(2.dp, C.Line, RoundedCornerShape(12.dp)).semantics { contentDescription = spoken }, contentAlignment = Alignment.Center) {
        Text("?", color = C.Faint, fontSize = 28.sp, fontWeight = FontWeight.Bold)
    }
}
