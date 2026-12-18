package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
    // Media cards C3a (D659): titles whose card list ended without a usable answer wait for the owner's tap (D657).
    item(key = "mc-retry") { MediaRetry() }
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
    var open by androidx.compose.runtime.saveable.rememberSaveable(s.card.id) { androidx.compose.runtime.mutableStateOf(false) }
    // C2 (D656): a named card (owned, or unlocked and shown) opens its back; never a hidden or spoiler-back card.
    val canOpen = s.showName && !s.back && s.state != MediaShelf.State.LOCKED
    if (open && canOpen) MediaBack(s) { open = false }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (s.back) PlainBack(Modifier.fillMaxWidth(), MediaShelf.spoken(s))
        else CardFrame(
            CardShelf.Entry(s.card.id, s.card.name, s.card.rarity, "media/${t.key}", s.count, null, null, false, null),
            Modifier.fillMaxWidth(),
            nameShown = s.showName,
            centre = if (s.state == MediaShelf.State.LOCKED) "?" else "✦",
            spokenAs = MediaShelf.spoken(s),
            painted = if (s.state == MediaShelf.State.OWNED) pics[s.card.id] else null,
            onOpen = if (canOpen) ({ open = true }) else null,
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

/** C2 (D547 step 4, D656): the card's back: its tier, the settled reason and its sources. A spoiler card's reason only once owned. */
@Composable
private fun MediaBack(s: MediaShelf.Slot, onClose: () -> Unit) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val showWhy = s.card.why.isNotEmpty() && (!s.card.spoiler || s.state == MediaShelf.State.OWNED)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { androidx.compose.material3.TextButton(onClick = onClose) { Text("Close") } },
        title = { Text("${s.card.name} · ${s.card.rarity.label}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (showWhy) s.card.why else if (s.card.why.isEmpty()) "No reason was saved for this card." else "The reason may tell the story: it shows once you own this card.",
                    color = C.Muted, fontSize = 13.sp)
                // ChatGPT F03: only a valid saved link is shown and opened, by its parsed host name.
                if (showWhy) s.card.src.forEach { link -> val host = com.hobbies.tracker.rpg.MediaCards.sourceHost(link) ?: return@forEach
                    Text("Source: " + host.take(60), color = C.Text, fontSize = 12.sp, maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp).clickable { runCatching { uri.openUri(link) } })
                }
            }
        },
    )
}

/** C3a (D659): "N card lists couldn't be made · Try again" (shown only when there are some; the tap is the owner's ask). */
@Composable
private fun MediaRetry() {
    if (!com.hobbies.tracker.generation.Generation.enabled) return
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var n by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var busy by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (!busy) n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try { com.hobbies.tracker.generation.MediaListJobs.retryable(ctx).size } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { 0 }
        }
    }
    if (n == 0) return
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (n == 1) "1 card list couldn't be made." else "$n card lists couldn't be made.", color = C.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
        androidx.compose.material3.TextButton(enabled = !busy, onClick = {
            busy = true
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try { com.hobbies.tracker.generation.MediaListJobs.tryAgain(ctx) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    com.hobbies.tracker.system.CrashLog.error(ctx, "media lists retry", e)
                } finally { busy = false }
            }
        }) { Text("Try again") }
    }
}

