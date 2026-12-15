package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.semantics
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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
    /** P5-PICa: the month's money read-out, and the month whose raise question the owner answered "Not now". */
    var budget by mutableStateOf<com.hobbies.tracker.generation.GenBudget?>(null)
    var raiseDismissed by mutableStateOf<String?>(null)
    /** Closeout F06: "Not now" holds for the rest of that month, also after the app restarts (a small local setting). */
    fun notNow(month: String) {
        raiseDismissed = month
        WorkshopApp.context?.getSharedPreferences("gen-workshop", android.content.Context.MODE_PRIVATE)?.edit()?.putString("raiseNotNow", month)?.apply()
    }
    fun notNowMonth(c: android.content.Context): String? = c.getSharedPreferences("gen-workshop", android.content.Context.MODE_PRIVATE).getString("raiseNotNow", null)
    /** For the smoke test (Hobbies Test hook): the page was composed, and how many job lines it listed (built, not all drawn). */
    @Volatile var shown = false
    @Volatile var linesDrawn = 0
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

/**
 * Runs an owner action on the queue to its end: NonCancellable, so leaving the page, scrolling the line away or closing
 * the sheet never drops a Cancel, a Try again or a pass half-way (review A-1). Only the message after it may be lost.
 */
private fun act(scope: CoroutineScope, block: suspend (GenQueue?) -> String) {
    // ATOMIC: once tapped, the action starts even if the page closes in the same frame (round 2 A-N2).
    scope.launch(start = CoroutineStart.ATOMIC) {
        val app = WorkshopApp.context ?: return@launch
        WorkshopState.message = withContext(NonCancellable + Dispatchers.IO) { block(Generation.get(app)) }
        WorkshopState.refresh++
    }
}

/** The application context for [act] (never an activity), set when the page is composed. */
private object WorkshopApp { @Volatile var context: android.content.Context? = null }

fun LazyListScope.aiWorkshopItems() {
    if (!Generation.enabled) return
    item(key = "ws-head") {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        WorkshopApp.context = ctx.applicationContext
        LaunchedEffect(WorkshopState.refresh) {
            withContext(Dispatchers.IO) {
                val q = Generation.get(ctx)
                WorkshopState.view = Workshop.view(q?.jobs().orEmpty(), Generation.history(ctx))
                if (WorkshopState.raiseDismissed == null) WorkshopState.raiseDismissed = WorkshopState.notNowMonth(ctx)
                WorkshopState.budget = q?.refreshBudget()
            }
        }
        SideEffect { WorkshopState.shown = true }
        // P5-PICa (D306): only on this page the owner opened (never a pop-up elsewhere, so never in the car or at bedtime).
        val b = WorkshopState.budget
        if (b != null && Workshop.askRaise(b, WorkshopState.view) && WorkshopState.raiseDismissed != b.month) RaiseDialog(b, scope)
        HCard {
            Note("Personal pictures for what you earned. They arrive by themselves; logging never waits for them.")
            Note(WorkshopState.view.summary, color = C.Text)
            if (WorkshopState.view.otherSave > 0) Note("${WorkshopState.view.otherSave} set aside for another save.")
            if (Generation.history(ctx) == null) Note("Create your hero first: pictures belong to a save.", color = C.Amber)
            Workshop.budgetNote(WorkshopState.budget)?.let { Note(it, color = C.Amber) }
            WorkshopState.message?.let { Note(it) }
            PrimaryButton("Check now", { act(scope) { q -> Workshop.checkMessage(q?.runOnce()) } }, Modifier.fillMaxWidth())
        }
    }
    val v = WorkshopState.view
    WorkshopState.linesDrawn = v.lines.size
    listOf(
        Workshop.Section.NEEDS_YOU to "Needs you", Workshop.Section.ON_ITS_WAY to "On its way", Workshop.Section.READY to "Ready",
        Workshop.Section.CANCELLED to "Cancelled",
    ).forEach { (sec, title) ->
        val lines = v.section(sec)
        if (lines.isEmpty()) return@forEach
        item(key = "ws-$sec") { GroupLabel(title) }
        lines.forEach { line -> item(key = "ws-${line.jobId}") { WorkshopLine(line) } }
    }
}

/** "Allow up to EUR 12 / 15 / 20 this month?" One tap raises THIS month only; the gateway refuses a stale or other-month tap. */
@Composable
private fun RaiseDialog(b: com.hobbies.tracker.generation.GenBudget, scope: CoroutineScope) {
    AlertDialog(
        onDismissRequest = { WorkshopState.notNow(b.month) },
        title = { Text("Allow more pictures this month?") },
        text = {
            Column {
                Text(Workshop.raiseText(b))
                b.offers.forEach { cents ->
                    TextAction(Workshop.offerLabel(cents), {
                        WorkshopState.raiseDismissed = b.month   // hidden while the answer comes
                        act(scope) { q ->
                            when (val r = q?.raise(cents, b.month)) {
                                is com.hobbies.tracker.generation.GenRaise.Raised -> { WorkshopState.budget = r.budget; "Allowed. Waiting pictures go on." }
                                // Closeout F06: a refused or failed tap changes nothing: the page shows the fresh read-out and
                                // may ask again (a stale tap or a new month asks with the right numbers), never "allowed".
                                is com.hobbies.tracker.generation.GenRaise.Refused -> {
                                    WorkshopState.budget = r.budget ?: q.refreshBudget(); WorkshopState.raiseDismissed = null
                                    "Not changed: ${r.why}."
                                }
                                null -> "Not available here."
                            }
                        }
                    })
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextAction("Not now", { WorkshopState.notNow(b.month) }) },
    )
}

/** A text action that a screen reader announces with its line's fixed label ("Cancel, Companion evolution"). */
@Composable
private fun LineAction(text: String, line: Workshop.Line, danger: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.semantics(mergeDescendants = true) { contentDescription = "$text, ${line.label}" }) { TextAction(text, onClick, danger = danger) }
}

@Composable
private fun WorkshopLine(line: Workshop.Line) {
    val scope = rememberCoroutineScope()
    // The confirm sheet belongs to its own line (review A-2): it opens where the owner tapped.
    var ask by remember { mutableStateOf<String?>(null) }
    HCard(padding = PaddingValues(Space.s)) {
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
            if (line.canPrioritize) LineAction(if (line.ownerFirst) "Back to normal order" else "Do this first", line) {
                val first = !line.ownerFirst
                act(scope) { q ->
                    when (q?.setOwnerFirst(line.jobId, first)) {
                        is GenQueue.PriorityResult.Done -> if (first) "This one goes first." else "Back in the normal order."
                        is GenQueue.PriorityResult.Refused -> "This picture is no longer waiting."
                        null -> "Not available here."
                    }
                }
            }
            if (line.canCancel) LineAction("Cancel", line, danger = true) { ask = "cancel" }
            if (line.canTryAgain) LineAction("Try again", line) { ask = "again" }
        }
    }
    val kind = ask ?: return
    val cancel = kind == "cancel"
    AlertDialog(
        onDismissRequest = { ask = null },
        title = { Text(if (cancel) "Cancel this picture?" else "Try this picture again?") },
        text = {
            Text(
                if (cancel) "You won't get this picture. Anything already paid for stays counted in this month's budget. You can try again later."
                else "This is a new request. Once AI pictures are live it counts against this month's picture budget, like any other.",
            )
        },
        confirmButton = {
            TextAction(if (cancel) "Cancel picture" else "Try again", {
                ask = null
                act(scope) { q ->
                    if (q == null) "Not available here."
                    else if (cancel) when (val r = q.cancel(line.jobId)) {
                        is GenQueue.CancelResult.Done -> "Cancelled."
                        is GenQueue.CancelResult.Refused -> if (r.reason.contains("unreachable")) "The art service can't be reached; try again later." else "This picture can't be cancelled any more."
                    } else when (q.requeue(line.jobId)) {
                        is GenQueue.Planned.Added -> "Asked again. It's on its way."
                        is GenQueue.Planned.Existing -> "Already asked again."
                        is GenQueue.Planned.Refused -> "This picture can't be asked again here."
                    }
                }
            }, danger = cancel)
        },
        dismissButton = { TextAction("Keep", { ask = null }) },
    )
}
