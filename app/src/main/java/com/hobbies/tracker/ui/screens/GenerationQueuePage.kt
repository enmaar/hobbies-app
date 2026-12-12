package com.hobbies.tracker.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.generation.GenJob
import com.hobbies.tracker.generation.GenQueue
import com.hobbies.tracker.generation.GenRequest
import com.hobbies.tracker.generation.GenState
import com.hobbies.tracker.generation.Generation
import com.hobbies.tracker.generation.MockGenGateway
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * P4-13a (D154) Generation queue, Hobbies Test only (Settings › About › Generation queue). Plans three sample picture
 * jobs (a hero portrait, a boss victory, a companion evolution), runs them through the queue against the FREE in-app
 * mock gateway and stores the pictures in the picture library. Nothing is paid or sent anywhere. The real app refuses the
 * route and has no queue.
 */
object GenQueueLab {
    /** The three sample requests: one of each priority class, asked for oldest-last so the order shows. */
    fun samples(round: Int = 1): List<GenRequest> = listOf(
        GenRequest("companion", "lab.p4-13.companion-ember", "ent_lab:p4-13:companion", route = "mock-companion", ordinal = round),
        GenRequest("boss", "lab.p4-13.boss-victory", "rwd_lab:p4-13:boss", route = "mock-boss", ordinal = round),
        GenRequest("hero", "lab.p4-13.hero-portrait", "ent_lab:p4-13:hero", route = "mock-hero", ordinal = round),
    )

    suspend fun planSamples(c: Context): String = withContext(Dispatchers.IO) {
        val q = Generation.get(c) ?: return@withContext "Only in Hobbies Test."
        val r = samples().map { q.plan(it) }
        val refused = r.filterIsInstance<GenQueue.Planned.Refused>()
        if (refused.isNotEmpty()) "Not planned: ${refused.first().reason}"
        else "Planned ${r.count { it is GenQueue.Planned.Added }} new, ${r.count { it is GenQueue.Planned.Existing }} already there."
    }

    suspend fun run(c: Context): String = withContext(Dispatchers.IO) {
        val q = Generation.get(c) ?: return@withContext "Only in Hobbies Test."
        val r = q.runOnce()
        when {
            r.unreachable -> "The gateway can't be reached: jobs wait and are asked again (never sent twice)."
            r.rejected != null -> "The gateway's answer was refused: ${r.rejected}"
            else -> "Asked ${r.asked}: ${r.ready} ready, ${r.deferred} waiting for budget, ${r.offline} offline, ${r.uncertain} held, ${r.retry} to try again, ${r.failed} failed."
        }
    }
}

object GenQueueLabState {
    val allowed: Boolean get() = BuildConfig.IS_TEST
    var jobs by mutableStateOf<List<GenJob>>(emptyList())
    var mock by mutableStateOf<MockGenGateway.State?>(null)
    var message by mutableStateOf<String?>(null)
    var refresh by mutableIntStateOf(0)
    @Volatile var shown = false
}

private fun stateText(s: GenState) = when (s) {
    GenState.PLANNED -> "Planned"
    GenState.RESERVED, GenState.DISPATCHED -> "Asked"
    GenState.RESULT_RECEIVED, GenState.VALIDATED -> "Checking the picture"
    GenState.STORED -> "In the library, downloading"
    GenState.READY -> "Ready"
    GenState.DEFERRED_BUDGET -> "Waiting for budget"
    GenState.OFFLINE_WAIT -> "Waiting: provider offline"
    GenState.NEEDS_REVIEW -> "Held (no answer yet)"
    GenState.RETRYABLE_FAILURE -> "Failed, will try once more"
    GenState.PERMANENT_FAILURE -> "Failed"
    GenState.CANCELLED_UNRELEASED -> "Cancelled"
    GenState.STALE_DEPENDENCY -> "From another save"
}

fun LazyListScope.generationQueueItems() {
    if (!GenQueueLabState.allowed) return
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        LaunchedEffect(GenQueueLabState.refresh) {
            withContext(Dispatchers.IO) {
                Generation.get(ctx)?.let { GenQueueLabState.jobs = it.jobs() }
                GenQueueLabState.mock = Generation.mock(ctx)?.state
            }
        }
        SideEffect { GenQueueLabState.shown = true }
        fun act(block: suspend () -> String) { scope.launch { GenQueueLabState.message = block(); GenQueueLabState.refresh++ } }
        HCard {
            CardTitle("Generation queue (P4-13)", "Hobbies Test only. Picture jobs run on a free mock: nothing is paid or sent anywhere.")
            val m = GenQueueLabState.mock
            if (m != null) Note("Mock month: %.2f of %.2f € used (%.2f € kept free) · %d sends".format(m.committed / 100.0, m.ceilingCents / 100.0, MockGenGateway.MARGIN / 100.0, m.sends), color = C.Text)
            if (Generation.history(ctx) == null) Note("Create your hero first: jobs belong to a save.", color = C.Amber)
            GenQueueLabState.message?.let { Note(it, color = C.Muted) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                PrimaryButton("Plan 3 pictures", { act { GenQueueLab.planSamples(ctx) } }, Modifier.weight(1f))
                SecondaryButton("Run queue", { act { GenQueueLab.run(ctx) } }, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                SecondaryButton("Next try fails", { act { Generation.mock(ctx)?.script("bad_output"); "The next picture will come back damaged (billed)." } }, Modifier.weight(1f))
                SecondaryButton(if (m?.unreachable == true) "Gateway back" else "Gateway off", {
                    act { val g = Generation.mock(ctx); val off = g?.state?.unreachable != true; g?.setUnreachable(off); if (off) "The gateway is now unreachable." else "The gateway is back." }
                }, Modifier.weight(1f))
            }
        }
    }
    GenQueueLabState.jobs.sortedWith(com.hobbies.tracker.generation.GenRules.ORDER).forEach { j ->
        item(key = j.jobId) {
            val ctx = LocalContext.current
            val scope = rememberCoroutineScope()
            HCard {
                CardTitle("${j.category.replaceFirstChar { it.uppercase() }} · try ${j.attempt} of 2 · #${j.ordinal}", stateText(j.state))
                j.reason?.let { Note(it) }
                j.receipt?.let { Note("Receipt: %.2f € (journal entry %d)".format(it.spentCents / 100.0, it.journalSeq)) }
                j.storedVersion?.let { Note("In the picture library as version $it") }
                if (!j.state.final && j.state !in GenQueue.DELIVERED_STEPS) SecondaryButton("Cancel", {
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Generation.get(ctx)?.cancel(j.jobId) }
                        GenQueueLabState.message = when (r) { is GenQueue.CancelResult.Done -> if (r.sent) "Cancelled. What was booked stays in the journal." else "Cancelled. Nothing was sent."; is GenQueue.CancelResult.Refused -> r.reason; null -> null }
                        GenQueueLabState.refresh++
                    }
                })
                if (j.state == GenState.PERMANENT_FAILURE || j.state == GenState.CANCELLED_UNRELEASED) SecondaryButton("Re-queue (owner)", {
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { Generation.get(ctx)?.requeue(j.jobId) }
                        GenQueueLabState.message = when (r) { is GenQueue.Planned.Added -> "Re-queued as #${r.job.ordinal}."; is GenQueue.Planned.Existing -> "Already re-queued."; is GenQueue.Planned.Refused -> r.reason; null -> null }
                        GenQueueLabState.refresh++
                    }
                })
            }
        }
    }
}
