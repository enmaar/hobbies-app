package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.story.DraftCheck
import com.hobbies.tracker.story.Frontier
import com.hobbies.tracker.story.MockWriter
import com.hobbies.tracker.story.SceneTriggers
import com.hobbies.tracker.story.StoryDesk
import com.hobbies.tracker.story.StoryPlanner
import com.hobbies.tracker.story.StoryRules
import com.hobbies.tracker.story.StoryState
import com.hobbies.tracker.story.Trigger
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import java.time.LocalDate

/**
 * P6-01 proof (P6-01p, Hobbies Test only, design `master-kit/reports/P6-01_P6-04_design.md` §3.1): the story engine on a
 * made-up realm, in memory. Plan ahead (next beats per side adventure, main beats citing side facts), write with the
 * free mock writer through the desk (bad drafts refused), finish made-up titles and earn big-achievement scenes, then
 * read what unlocked through the spoiler wall. Nothing is saved, synced, paid or sent; the real app never shows it.
 */
object StoryEngineProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST

    /** Three made-up titles (ids only; the realm and its side tales are the synthetic sample's). */
    val TITLES = listOf(9001L, 9002L, 9003L)
    const val HERO = "Ilse"; const val COMPANION = "Cinder"
    /** The foreshadowed mystery's name: hidden until the third main beat is read. */
    const val SECRET = "The Sealed Gate"
    private const val DAY = 86_400_000L

    var state by mutableStateOf(StoryState()); private set
    var desk by mutableStateOf(StoryDesk.Desk()); private set
    var log by mutableStateOf(listOf<String>()); private set
    var open by mutableStateOf<String?>(null)
    @Volatile var stored = 0; @Volatile var refused = 0; @Volatile var unlocks = 0
    private var t = 0L
    private val finishes = mutableListOf<Trigger>(); private val stages = mutableListOf<Trigger>()
    private val events = mutableListOf<SceneTriggers.Event>(); private val streakDays = linkedMapOf<LocalDate, Long>()
    private var badTurn = 0

    private fun mint(kind: String) = Ids.minted(kind)
    private fun say(line: String) { log = (listOf(line) + log).take(12) }

    fun reset() {
        t = 1_800_000_000_000L
        state = StoryRules.activate(StoryState(), t); desk = StoryDesk.Desk(); log = emptyList(); open = null
        stored = 0; refused = 0; unlocks = 0; badTurn = 0
        finishes.clear(); stages.clear(); events.clear(); streakDays.clear()
        say("A new made-up story begins (in memory).")
    }

    private fun ensure() { if (!state.active) reset() }

    fun plan() {
        ensure()
        val p = StoryPlanner.plan(state, TITLES, ::mint)
        var s = p.state
        // Foreshadowing once: a hint by the first main beat, the truth by the third (never visible before it is read).
        val main = s.nodes.filter { it.arc == StoryRules.MAIN && it.cls == StoryRules.PANELS }.sortedBy { it.position }
        if (main.size >= 3 && s.facts.none { it.kind == "mystery" } && main[0].state == StoryRules.PLANNED && main[2].state == StoryRules.PLANNED)
            s = StoryPlanner.foreshadow(s, mint(StoryRules.FACT), "$SECRET: something waits at the road's end",
                "$SECRET: the road ends at a gate of black iron", main[0].id, main[2].id)
        state = s
        say(if (p.added.isEmpty()) "Plan: every arc already has its next beats." else "Plan: ${p.added.size} new beats, ${p.facts.size} side facts.")
    }

    /** Writes every planned node; each round's first answer is a bad draft the checker must refuse. */
    fun write() {
        ensure()
        var s = state; var d = desk
        for (node in s.nodes.filter { it.state == StoryRules.PLANNED }.map { it.id }) {
            // Bad drafts go to side-tale beats (a main beat may say what it reveals itself, so a "locked name" there is fine).
            val bad = if (badTurn < MockWriter.Bad.entries.size && s.node(node)?.arc != StoryRules.MAIN) MockWriter.Bad.entries[badTurn] else null
            if (bad != null) {
                val (d1, tk) = StoryDesk.request(s, d, node, ::mint) ?: continue
                val r = StoryDesk.receive(s, d1, tk.job, MockWriter.bad(s, node, bad, SECRET), emptyList(), ::mint)
                d = r.desk; s = r.state; badTurn++
                if (r.outcome == StoryDesk.Outcome.STORED) { stored++; say("A ${bad.name.lowercase().replace('_', ' ')} draft was accepted (should not happen).") }
                else { refused++; say("Refused a ${bad.name.lowercase().replace('_', ' ')} draft: ${r.codes.joinToString()}.") }
            }
            val (d2, tk) = StoryDesk.request(s, d, node, ::mint) ?: continue
            val r = StoryDesk.receive(s, d2, tk.job, MockWriter.write(s, node), emptyList(), ::mint)
            d = r.desk; s = r.state
            if (r.outcome == StoryDesk.Outcome.STORED) stored++ else { refused++; say("Refused: ${r.codes.joinToString()}.") }
        }
        state = s; desk = d
        say("Written: $stored stored so far, $refused refused (nothing refused was kept).")
    }

    private fun settle(what: String) {
        var s = state
        val scenes = SceneTriggers.triggers(events + SceneTriggers.streakEvents(streakDays), s.storyFrom)
        val all = finishes + stages + scenes
        val seen = TITLES.map { Frontier(it, 1, 1000.0) }
        s = StoryRules.reconcile(s, all, seen, t).first
        s = StoryDesk.writeScenes(s, HERO, COMPANION, ::mint)
        val (s2, ev) = StoryRules.reconcile(s, all, seen, t)
        state = s2; unlocks += ev.size
        say("$what: ${if (ev.isEmpty()) "nothing new to read yet" else "${ev.size} unlocked"}; ${StoryRules.view(s2).owed} on the way.")
    }

    fun finishNext() {
        ensure(); t += DAY
        val next = TITLES.firstOrNull { id -> finishes.none { it.arc == StoryRules.titleArc(id) } }
        if (next == null) { say("Every made-up title is finished."); return }
        finishes += Trigger("finish", listOf(next, 1), StoryRules.titleArc(next), StoryRules.CHAPTER, t, true)
        settle("Finished side tale ${TITLES.indexOf(next) + 1}")
    }

    fun bossStage() { ensure(); t += DAY; stages += Trigger("stage", listOf(stages.size + 1), StoryRules.MAIN, StoryRules.PANELS, t, true); settle("Boss stage cleared") }
    fun levelUp() { ensure(); t += DAY; events += SceneTriggers.Event(SceneTriggers.LEVEL, "level:${10 + events.count { it.kind == SceneTriggers.LEVEL }}", t); settle("Level up") }
    fun week() {
        ensure()
        repeat(7) { t += DAY; streakDays[LocalDate.of(2027, 1, 1).plusDays(streakDays.size.toLong())] = t }
        settle("Seven more days in a row")
    }

    /** Anything locked that reached the visible story (should always be false). */
    fun leak(): Boolean {
        val shown = StoryRules.view(state).let { v -> v.nodes.map { it.text } + v.facts.map { it.text } }
        val locked = DraftCheck.lockedPhrases(state)
        return locked.any { p -> shown.any { it.contains(p) } }
    }

    fun arcLabel(arc: String) = if (arc == StoryRules.MAIN) "Main story" else "Side tale ${TITLES.indexOf(arc.substringAfter(":t").toLong()) + 1}"
    fun count(st: String) = state.nodes.count { it.state == st }
}

fun LazyListScope.storyEngineProofItems() {
    if (!StoryEngineProof.allowed) return
    item {
        val p = StoryEngineProof
        HCard {
            CardTitle("Story engine proof (P6-01)", "Hobbies Test only. A made-up realm in memory: plan, write with the free mock, finish, read. Nothing is saved, paid or sent.")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                PrimaryButton("Plan ahead", { p.plan() }, Modifier.weight(1f))
                PrimaryButton("Write (mock)", { p.write() }, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                SecondaryButton("Finish a title", { p.finishNext() }, Modifier.weight(1f))
                SecondaryButton("Boss stage", { p.bossStage() }, Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                SecondaryButton("Level up", { p.levelUp() }, Modifier.weight(1f))
                SecondaryButton("7-day streak", { p.week() }, Modifier.weight(1f))
                SecondaryButton("Start over", { p.reset() }, Modifier.weight(1f))
            }
            val s = p.state
            Note("Behind the wall (test view, counts only): ${p.count(StoryRules.PLANNED)} planned, ${p.count(StoryRules.PREPARED)} written and waiting, " +
                "${s.nodes.count { StoryRules.unlocked(it) }} read, ${p.count(StoryRules.CANCELLED)} cancelled.")
            p.log.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = if (it.startsWith("Refused")) C.Amber else C.Muted) }
        }
    }
    item {
        val p = StoryEngineProof
        val v = StoryRules.view(p.state)
        HCard {
            CardTitle("What you can read", if (v.owed > 0) "${v.owed} new chapter${if (v.owed == 1) " is" else "s are"} being written." else "Only unlocked chapters show here; locked ones are never named.")
            if (v.nodes.isEmpty()) Note("Nothing unlocked yet. Plan, write, then finish a title.")
            v.nodes.groupBy { it.arc }.forEach { (arc, nodes) ->
                Text(p.arcLabel(arc), style = MaterialTheme.typography.titleSmall, color = C.Text, modifier = Modifier.padding(top = Space.xs))
                nodes.forEach { n ->
                    val isOpen = p.open == n.id
                    val head = when (n.kind) { "SCENE" -> "Scene"; "PANELS" -> "Panels"; else -> "Chapter" } + " ${n.position}"
                    Text("$head · ${n.text.take(if (isOpen) Int.MAX_VALUE else 90)}${if (!isOpen && n.text.length > 90) "…" else ""}",
                        style = MaterialTheme.typography.bodyMedium, color = C.Text,
                        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (isOpen) "Fold" else "Read all") { p.open = if (isOpen) null else n.id }.padding(vertical = Space.xxs))
                }
            }
            if (v.facts.isNotEmpty()) Note("Known: " + v.facts.joinToString(" · ") { it.text.substringBefore(": ") })
        }
    }
}
