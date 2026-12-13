package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import com.hobbies.tracker.generation.GenQueue
import com.hobbies.tracker.generation.Generation
import com.hobbies.tracker.generation.Workshop
import com.hobbies.tracker.ui.components.GroupLabel
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.IconBadge
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.Status
import com.hobbies.tracker.ui.components.StatusPill
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * P4-13b (D160): the AI Workshop (Settings › Data). The owner's view of the picture queue: what is ready, what is on its
 * way, what needs them; "Do this first", Check now, Cancel and Try again. Every text comes from [Workshop]'s fixed
 * tables (spoiler-safe: no title, name, ID or picture). Shown only where the queue exists ([Generation.enabled]: Hobbies
 * Test today, on the free mock); nothing here pays for anything on its own: Check now asks the queue, which asks the
 * gateway, which keeps the money rules.
 */
object WorkshopState {
    var view by mutableStateOf(Workshop.View(emptyList(), 0))
    var message by mutableStateOf<String?>(null)
    var refresh by mutableIntStateOf(0)
    /** The confirm sheet open now: (kind, job id). */
    var confirm by mutableStateOf<Pair<String, String>?>(null)
}

private fun icon(label: String) = when (label) {
    Workshop.label("hero") -> Icons.Outlined.Person
    Workshop.label("boss") -> Icons.Outlined.EmojiEvents
    Workshop.label("companion") -> Icons.Outlined.Pets
    else -> Icons.Outlined.Image
}

/** The generic local picture while personal art is on its way (kit §5 fallback): an icon per category, no network. */
@Composable
private fun PendingArt(line: Workshop.Line) {
    val tint = when (line.section) { Workshop.Section.READY -> Status.OK.color; Workshop.Section.NEEDS_YOU -> C.Amber; else -> C.Violet }
    IconBadge(icon(line.label), tint)
}

fun LazyListScope.aiWorkshopItems() {
    if (!Generation.enabled) return
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        LaunchedEffect(WorkshopState.refresh) {
            withContext(Dispatchers.IO) {
                val q = Generation.get(ctx)
                WorkshopState.view = Workshop.view(q?.jobs().orEmpty(), Generation.history(ctx))
            }
        }
        HCard {
            Note("Personal pictures for what you earned. They arrive by themselves; logging never waits for them.")
            Note(WorkshopState.view.summary, color = C.Text)
            if (WorkshopState.view.otherSave > 0) Note("${WorkshopState.view.otherSave} from another save (kept, not sent).")
            if (Generation.history(ctx) == null) Note("Create your hero first: pictures belong to a save.", color = C.Amber)
            WorkshopState.message?.let { Note(it) }
            PrimaryButton("Check now", {
                scope.launch {
                    WorkshopState.message = withContext(Dispatchers.IO) {
                        val q = Generation.get(ctx) ?: return@withContext "Not available here."
                        val r = q.runOnce()
                        when {
                            r.unreachable -> "The art service can't be reached. Nothing is lost; it asks again later."
                            r.rejected != null -> "The art service's answer wasn't accepted. Nothing is lost; it asks again later."
                            else -> "Checked."
                        }
                    }
                    WorkshopState.refresh++
                }
            }, Modifier.fillMaxWidth())
        }
    }
    val v = WorkshopState.view
    listOf(
        Workshop.Section.NEEDS_YOU to "Needs you", Workshop.Section.ON_ITS_WAY to "On its way", Workshop.Section.READY to "Ready",
    ).forEach { (sec, title) ->
        val lines = v.section(sec)
        if (lines.isEmpty()) return@forEach
        item(key = "ws-$sec") { GroupLabel(title) }
        lines.forEach { line -> item(key = "ws-${line.jobId}") { WorkshopLine(line) } }
    }
    item(key = "ws-confirm") { WorkshopConfirm() }
}

@Composable
private fun WorkshopLine(line: Workshop.Line) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    HCard(padding = androidx.compose.foundation.layout.PaddingValues(Space.s)) {
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = line.spoken }, verticalAlignment = Alignment.CenterVertically) {
            PendingArt(line)
            Spacer(Modifier.width(Space.s))
            Column(Modifier.weight(1f)) {
                Text(line.label, style = MaterialTheme.typography.titleSmall, color = C.Text)
                Text(line.status, style = MaterialTheme.typography.bodyMedium, color = C.Muted)
            }
            if (line.ownerFirst) StatusPill("First", Status.INFO)
        }
        if (line.canPrioritize || line.canCancel || line.canTryAgain) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (line.canPrioritize) TextAction(if (line.ownerFirst) "Back to normal order" else "Do this first", {
                scope.launch {
                    val r = withContext(Dispatchers.IO) { Generation.get(ctx)?.setOwnerFirst(line.jobId, !line.ownerFirst) }
                    WorkshopState.message = when (r) {
                        is GenQueue.PriorityResult.Done -> if (line.ownerFirst) "Back in the normal order." else "This one goes first."
                        is GenQueue.PriorityResult.Refused -> "This picture is no longer waiting."
                        null -> "Not available here."
                    }
                    WorkshopState.refresh++
                }
            })
            if (line.canCancel) TextAction("Cancel", { WorkshopState.confirm = "cancel" to line.jobId }, danger = true)
            if (line.canTryAgain) TextAction("Try again", { WorkshopState.confirm = "again" to line.jobId })
        }
    }
}

@Composable
private fun WorkshopConfirm() {
    val (kind, jobId) = WorkshopState.confirm ?: return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cancel = kind == "cancel"
    AlertDialog(
        onDismissRequest = { WorkshopState.confirm = null },
        title = { Text(if (cancel) "Cancel this picture?" else "Try this picture again?") },
        text = {
            Text(
                if (cancel) "It won't be made. Anything already paid for stays counted in this month's budget. You can try again later."
                else "This is a new request. Once AI pictures are live it counts against this month's picture budget, like any other.",
            )
        },
        confirmButton = {
            TextAction(if (cancel) "Cancel picture" else "Try again", {
                WorkshopState.confirm = null
                scope.launch {
                    WorkshopState.message = withContext(Dispatchers.IO) {
                        val q = Generation.get(ctx) ?: return@withContext "Not available here."
                        if (cancel) when (val r = q.cancel(jobId)) {
                            is GenQueue.CancelResult.Done -> "Cancelled."
                            is GenQueue.CancelResult.Refused -> if (r.reason.contains("unreachable")) "The art service can't be reached; try again later." else "This picture can't be cancelled any more."
                        } else when (q.requeue(jobId)) {
                            is GenQueue.Planned.Added -> "Asked again. It's on its way."
                            is GenQueue.Planned.Existing -> "Already asked again."
                            is GenQueue.Planned.Refused -> "This picture can't be asked again here."
                        }
                    }
                    WorkshopState.refresh++
                }
            }, danger = cancel)
        },
        dismissButton = { TextAction("Keep", { WorkshopState.confirm = null }) },
    )
}
