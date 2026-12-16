package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.story.DraftCheck
import com.hobbies.tracker.story.Growth
import com.hobbies.tracker.story.MemoriesProof
import com.hobbies.tracker.story.StoryRules
import com.hobbies.tracker.story.Talk
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import java.time.LocalDate

/**
 * P6-04 proof (P6-04p, Hobbies Test only, design `master-kit/reports/P6-01_P6-04_design.md` §3.2): the hero, companion,
 * boss and story characters talking from the Story engine proof's made-up canon (in memory), with the local dialogue bank
 * (talk modes 1 and 2), the output check, memories (events, bookmarks, delete with tombstones, restore) and derived
 * growth. This is also the G21 sample dialogue on synthetic data. Nothing is saved, synced, paid or sent; no live call.
 */
object CharactersProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST

    var temperament by mutableIntStateOf(3)
    var role by mutableIntStateOf(1)
    var form by mutableIntStateOf(2)
    /** 0 = normal, 1 = the event happened in the car/at bedtime (shown now: quiet lines), 2 = driving/bedtime now (silent). */
    var moment by mutableIntStateOf(0)
    var lines by mutableStateOf(listOf<Talk.Said>())
    var book by mutableStateOf(MemoriesProof.Book())
    var backup by mutableStateOf<List<MemoriesProof.Memory>?>(null)
    var victories by mutableIntStateOf(0)
    private var seq = 0
    private var t = 1_800_000_000_000L
    val day: LocalDate = LocalDate.of(2026, 12, 16)

    fun ctx(): Talk.Context = Talk.Context(
        StoryRules.view(StoryEngineProof.state), StoryEngineProof.HERO, Identity.TEMPERAMENTS[temperament], Identity.ROLES[role],
        StoryEngineProof.COMPANION, form, boss = "the Lantern Warden", title = "Nine Bells",
        legends = listOf("It is told that ${StoryEngineProof.HERO} once walked through the tale of Nine Bells and came out the other side changed."),
        growth = Growth.traits(Identity.TEMPERAMENTS[temperament], victories, (form - 1).coerceAtLeast(0), 0))

    fun reset() { lines = emptyList(); book = MemoriesProof.Book(); backup = null; victories = 0; moment = 0 }

    fun locked() = DraftCheck.lockedPhrases(StoryEngineProof.state)
    private fun m() = Talk.Moment.entries[moment]
    private fun put(vararg s: Talk.Said?) { val c = ctx(); lines = s.mapNotNull { Talk.show(c, it, locked()) } }

    fun react(context: String) {
        val c = ctx(); t += 60_000
        when (context) {
            "boss" -> { victories++; book = MemoriesProof.remember(book, "mem-${++seq}", "hero", "boss", "kill:$victories", t, mapOf("boss" to "the Lantern Warden")) }
            "finish" -> book = MemoriesProof.remember(book, "mem-${++seq}", "hero", "finish", "finish:nine-bells", t, mapOf("title" to "Nine Bells"))
        }
        put(Talk.react(c, Talk.Speaker.HERO, context, m(), day), Talk.react(c, Talk.Speaker.COMPANION, context, m(), day),
            if (context == "boss") Talk.react(c, Talk.Speaker.BOSS, "boss", m(), day) else null)
    }

    fun ask(bubble: String) { val c = ctx(); put(Talk.answer(c, Talk.Speaker.HERO, bubble)) }
    fun typed(q: String) { val c = ctx(); put(Talk.ask(c, Talk.Speaker.HERO, q, locked())) }
    fun character() { val c = ctx(); val f = c.view.facts.firstOrNull { it.kind == "character" }; lines = listOfNotNull(f?.let { Talk.show(c, Talk.character(c, it.id), locked()) }) }

    fun bookmark() { val s = lines.firstOrNull() ?: return; t += 1000; book = MemoriesProof.bookmark(book, "mem-${++seq}", "hero", StoryEngineProof.HERO, s, t) }
    fun delete(id: String) { book = MemoriesProof.delete(book, id) }
    fun copy() { backup = book.list }
    fun restore(newPhone: Boolean) { backup?.let { book = MemoriesProof.restore(it, if (newPhone) emptySet() else book.tombstones) } }
    fun recall(): String? = MemoriesProof.recall(book, "hero", day.toString())

    /** Anything locked in what is on screen (should always be false). */
    fun leak(): Boolean { val l = locked(); return lines.any { s -> l.any { s.text.contains(it, ignoreCase = true) } } }
}

fun LazyListScope.charactersProofItems() {
    if (!CharactersProof.allowed) return
    item {
        val p = CharactersProof
        HCard {
            CardTitle("Characters proof (P6-04)", "Hobbies Test only. They speak from the Story engine proof's made-up story (read some chapters there first). Local lines, nothing sent.")
            ChoiceRow("Temperament", null, Identity.TEMPERAMENTS.map { it.replaceFirstChar(Char::uppercase) }, p.temperament) { p.temperament = it }
            ChoiceRow("Role", null, Identity.ROLES.map { it.replaceFirstChar(Char::uppercase) }, p.role) { p.role = it }
            ChoiceRow("Companion form", null, listOf("1", "2", "3", "Final"), p.form - 1) { p.form = it + 1 }
            ChoiceRow("When", "Car or bedtime: the event waits and shows a quiet line later; driving now: silent.", listOf("Normal", "After car/bedtime", "Driving now"), p.moment) { p.moment = it }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                SecondaryButton("Open", { p.react("open.day") }, Modifier.weight(1f))
                SecondaryButton("+1", { p.react("progress") }, Modifier.weight(1f))
                SecondaryButton("Boss won", { p.react("boss") }, Modifier.weight(1f))
                SecondaryButton("Finish", { p.react("finish") }, Modifier.weight(1f))
            }
            if (p.lines.isEmpty()) Note(if (p.moment == 2) "Silent: nothing talks while driving, at bedtime or in quiet hours." else "Tap an event to hear them.")
            p.lines.forEach { s ->
                val who = when (s.speaker.kind) { "hero" -> StoryEngineProof.HERO; "companion" -> StoryEngineProof.COMPANION; "boss" -> "The Lantern Warden"; else -> "" }
                Text(if (who.isEmpty()) s.text else "$who: ${s.text}", style = MaterialTheme.typography.bodyLarge, color = C.Text)
            }
            p.recall()?.let { Note("Memory: $it") }
        }
    }
    item {
        val p = CharactersProof
        val c = p.ctx()
        HCard {
            CardTitle("Ask", "Question bubbles answered from what you have read. Questions about the future or locked things get a calm deflection.")
            Talk.bubbles(c).chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    row.forEach { b -> SecondaryButton(Talk.question(c, b), { p.ask(b) }, Modifier.weight(1f)) }
                    if (row.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                SecondaryButton("Try: \"what is behind ${StoryEngineProof.SECRET.lowercase()}?\"", { p.typed("What is behind ${StoryEngineProof.SECRET.lowercase()}?") }, Modifier.weight(1f))
                SecondaryButton("A story character", { p.character() }, Modifier.weight(1f))
            }
            PrimaryButton("Bookmark the first line", { p.bookmark() }, Modifier.fillMaxWidth(), enabled = p.lines.isNotEmpty())
        }
    }
    item {
        val p = CharactersProof
        HCard {
            CardTitle("Memories", "Big story events are remembered by themselves; a conversation only when you bookmark it. No transcripts.")
            if (p.book.active.isEmpty()) Note("Nothing remembered yet.")
            p.book.active.forEach { mem ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(mem.summary, style = MaterialTheme.typography.bodyMedium, color = C.Text, modifier = Modifier.weight(1f))
                    SecondaryButton("Delete", { p.delete(mem.id) })
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                SecondaryButton("Copy now", { p.copy() }, Modifier.weight(1f))
                SecondaryButton("Restore copy", { p.restore(false) }, Modifier.weight(1f), enabled = p.backup != null)
                SecondaryButton("…on a new phone", { p.restore(true) }, Modifier.weight(1f), enabled = p.backup != null)
            }
            Note("Restoring an older copy on this phone keeps deleted memories deleted; a new phone doesn't know what you deleted.")
        }
    }
}
