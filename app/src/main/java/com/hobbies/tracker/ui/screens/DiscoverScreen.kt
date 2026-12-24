package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.hobbies.tracker.discovery.AiAnswer
import com.hobbies.tracker.discovery.Candidate
import com.hobbies.tracker.discovery.Discover
import com.hobbies.tracker.discovery.Discovery
import com.hobbies.tracker.discovery.DislikeReason
import com.hobbies.tracker.discovery.Ranked
import com.hobbies.tracker.discovery.Verdict
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PageScaffold
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.StatusPill
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll

/**
 * P7-01: Library › Discover. New titles from free sources, ranked on this phone from the owner's list (read only) and
 * their like / not-for-me feedback. "Add to Someday" (after a preview) is the only thing that adds a title; nothing
 * goes to Up next or becomes a current pick. "Ask AI why" is the owner's tap only (D272 B).
 */
@Composable
fun DiscoverScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // D580: the page observes Discover's StateFlow (never a Compose state inside the object).
    val ui by Discover.ui.collectAsState()
    LaunchedEffect(Unit) { Discover.load(ctx) }
    // Restyle (D909): in a new skin the titles come first: the categories as one row of chips and a one-line status with
    // Refresh above the list, and the page's settings and feedback folded into one row under it.
    val mythic = Mythic.on
    var settingsOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    PageScaffold("Discover", onBack) {
        if (mythic) item {
            val t = LocalMythic.current
            Column {
                val cats = Discovery.categories(ui.koboOn)
                Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    cats.forEach { c ->
                        val on = c == ui.category
                        Text(Discover.categoryLabel(c), color = if (on) t.onAccent else t.text, style = Mythic.label,
                            modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(if (on) t.accent else t.surface.copy(alpha = 0.85f))
                                .border(1.dp, if (on) t.accent else t.line, RoundedCornerShape(18.dp))
                                .selectable(selected = on, role = androidx.compose.ui.semantics.Role.RadioButton) { Discover.category = c; Discover.askingFor = null }
                                .heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 14.dp, vertical = 13.dp))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val (line, _) = Discover.statusLine(ui.category, ui.state)
                    Text(line, color = t.muted, style = Mythic.small, modifier = Modifier.weight(1f))
                    TextAction(if (ui.busy) "Refreshing…" else "Refresh", { scope.launch { Discover.refresh(ctx) } }, enabled = !ui.busy)
                }
            }
        } else item {
            HCard {
                CardTitle("New for you", "Fresh titles from free sources, ranked on this phone from your list and your feedback. Nothing joins your lists unless you add it.")
                val cats = Discovery.categories(ui.koboOn)
                ChoiceRow("Category", null, cats.map(Discover::categoryLabel), cats.indexOf(ui.category).coerceAtLeast(0)) {
                    Discover.category = cats[it]; Discover.askingFor = null
                }
                Spacer(Modifier.height(Space.xs))
                val (line, st) = Discover.statusLine(ui.category, ui.state)
                StatusPill(line, st)
                Spacer(Modifier.height(Space.xs))
                PrimaryButton(if (ui.busy) "Refreshing…" else "Refresh", { scope.launch { Discover.refresh(ctx) } }, enabled = !ui.busy)
            }
        }
        ui.message?.let { m -> item { HCard { Note(m); TextAction("OK", { Discover.message = null }) } } }
        val list = Discover.ranked(ui)[ui.category].orEmpty()
        if (list.isEmpty()) item {
            val never = ui.state.categories[ui.category] == null
            // Restyle polish: in a new skin the empty list is one calm panel with the Refresh button in it.
            if (mythic) MythicEmpty("🧭", if (never) "Nothing fetched yet" else "Nothing new here",
                if (never) "Refresh looks up new ${Discover.categoryLabel(ui.category).lowercase()} that fit what you finished and liked. Nothing joins your lists unless you add it."
                else "Everything it found is hidden, already in your lists, or the source gave nothing. Try another kind or refresh later.",
                action = if (ui.busy) null else "Refresh now", onAction = { scope.launch { Discover.refresh(ctx) } })
            else HCard { Note(if (never) "Tap Refresh to fetch new titles." else "Nothing new to show here (all hidden, already in your lists, or the source gave nothing).") }
        }
        list.forEachIndexed { i, r -> item(key = r.candidate.key) { DiscoverRow(i + 1, r) } }
        if (mythic && !settingsOpen) item { HCard {
            com.hobbies.tracker.ui.components.SettingRow("Settings and feedback", "List size, daily refresh, your likes and hidden titles", onClick = { settingsOpen = true })
        } } else item {
            val fb = ui.state.feedback
            HCard {
                val sizes = listOf(5, 10, 15, 20)
                ChoiceRow("List size", "How many titles each category shows.", sizes.map { "$it" }, sizes.indexOf(ui.state.top).coerceAtLeast(1)) {
                    scope.launch { Discover.setTop(ctx, sizes[it]) }
                }
                Note("Your feedback: ${fb.count { it.verdict == Verdict.LIKE }} liked, ${fb.count { it.verdict == Verdict.DISLIKE }} hidden. Kept only on this phone, not in backups.")
                if (fb.isNotEmpty()) TextAction("Clear feedback", { scope.launch { Discover.clearFeedback(ctx) } }, danger = true)
                com.hobbies.tracker.ui.components.SwitchRow("Refresh once a day", "Only after you've used Discover. Off: it refreshes only when you tap Refresh.", ui.state.daily) { on -> scope.launch { Discover.setDaily(ctx, on) } }
                if (!Discover.aiAvailable) Note("AI reasons aren't switched on yet: they need their own monthly AI budget first. Everything here is free and made on this phone.")
                Note("Refresh asks AniList, TVmaze, Open Library and Steam for new titles, and for the genres of the titles in your list that are linked to them (their public ids only).${if (ui.state.daily) " Once you've used Discover it also refreshes once a day." else ""}")
            }
        }
    }
    ui.adding?.let { c -> SomedayPreview(c) }
}

@Composable
private fun SomedayPreview(c: Candidate) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui by Discover.ui.collectAsState()
    val dups = Discover.duplicates(c, ui.library)
    val moment = Discover.momentOf(c)
    AlertDialog(
        onDismissRequest = { Discover.adding = null },
        title = { Text("Add to Someday?") },
        text = {
            Column {
                Text(c.title + (c.year?.let { " ($it)" } ?: ""), style = MaterialTheme.typography.titleSmall, color = C.Text)
                c.creator?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Muted) }
                Text(Discovery.ratingLine(c), style = MaterialTheme.typography.bodySmall, color = C.Muted)
                Spacer(Modifier.height(Space.xs))
                Text("Goes to your ${moment.label} Someday list. It won't become a pick or join Up next by itself.", style = MaterialTheme.typography.bodySmall, color = C.Text)
                if (dups.isNotEmpty()) {
                    Spacer(Modifier.height(Space.xs))
                    Text("Already in your lists: " + dups.joinToString(", ") { "${it.title} (${it.moment.label})" }, style = MaterialTheme.typography.bodySmall, color = C.Amber)
                }
            }
        },
        confirmButton = { TextAction(if (ui.addBusy) "Adding…" else if (dups.isEmpty()) "Add to Someday" else "Add anyway", { scope.launch { Discover.addToSomeday(ctx, c, dups) } }, enabled = !ui.addBusy) },
        dismissButton = { TextAction("Cancel", { Discover.adding = null }) },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DiscoverRow(rank: Int, r: Ranked) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ui by Discover.ui.collectAsState()
    val c = r.candidate
    val liked = ui.state.feedback.any { it.key == c.key && it.verdict == Verdict.LIKE }
    HCard(Modifier.semantics { contentDescription = "Discover $rank ${c.title} · ${Discovery.ratingLine(c)}" }, padding = androidx.compose.foundation.layout.PaddingValues(Space.s)) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(56.dp, 80.dp).clip(RoundedCornerShape(8.dp)).background(C.Surface2)) {
                c.coverUrl?.let { AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(56.dp, 80.dp)) }
            }
            Spacer(Modifier.width(Space.s))
            Column(Modifier.weight(1f)) {
                Text("$rank. ${c.title}" + (c.year?.takeIf { "($it)" !in c.title }?.let { " ($it)" } ?: ""), style = MaterialTheme.typography.titleSmall, color = C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                c.creator?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                r.reasons.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = C.Muted) }
                if (c.tags.isNotEmpty()) Text(c.tags.take(4).joinToString(" · ") { Discovery.label(it) }, style = MaterialTheme.typography.bodySmall, color = C.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                when (val a = ui.aiAnswers[c.key]) {
                    is AiAnswer.Reason -> Text(a.text, style = MaterialTheme.typography.bodySmall, color = C.Text)
                    is AiAnswer.Unavailable -> Text(a.why, style = MaterialTheme.typography.bodySmall, color = C.Muted)
                    null -> Unit
                }
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextAction(if (liked) "Liked ✓" else "Like", { scope.launch { Discover.feedback(ctx, c, if (liked) null else Verdict.LIKE) } }, description = "Like ${c.title}")
            TextAction("Not for me", { Discover.askingFor = if (ui.askingFor == c.key) null else c.key }, description = "Not for me: ${c.title}")
            TextAction("Someday", { Discover.adding = c }, description = "Add ${c.title} to Someday")
            // D272 B: AI only on tap. Where no AI budget exists (the real app today) there is no dead button (review F7).
            if (Discover.aiAvailable && ui.aiAnswers[c.key] == null) TextAction(if (ui.aiBusy == c.key) "Asking…" else "Ask AI why", { scope.launch { Discover.askAi(c) } }, enabled = ui.aiBusy == null, description = "Ask AI why ${c.title} might suit you")
        }
        if (ui.askingFor == c.key) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xxs)) {
                DislikeReason.entries.forEach { why ->
                    TextAction(why.label, { scope.launch { Discover.feedback(ctx, c, Verdict.DISLIKE, why) } }, description = "${why.label}: ${c.title}")
                }
            }
        }
    }
}
