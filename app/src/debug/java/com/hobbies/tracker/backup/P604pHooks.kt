package com.hobbies.tracker.backup

import com.hobbies.tracker.story.Talk
import com.hobbies.tracker.ui.screens.CharactersProof
import com.hobbies.tracker.ui.screens.StoryEngineProof

/**
 * P6-04 proof, Hobbies Test only: the Characters proof page (Settings › About). KEY=value lines.
 *   test_p604p get                                        : ALLOWED, LINES, KEYS, LEAK, BUBBLES, MEMORIES, TOMBSTONES, RECALL
 *   test_p604p set:temp=0..3,role=0..3,form=1..4,moment=0..2 : the page's choices
 *   test_p604p react:open.day|progress|boss|finish | ask:<bubble> | inject | character | bookmark | delete | copy | restore | restorenew
 *   test_p604p reset : clears lines and memories (start of the smoke section).
 * Uses the Story engine proof's in-memory story (test_p601p). Nothing is saved, synced, paid or sent.
 */
object P604pHooks {
    suspend fun step(arg: String, out: StringBuilder) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val p = CharactersProof
        when {
            arg.startsWith("set:") -> arg.removePrefix("set:").split(',').filter { '=' in it }.forEach { kv ->
                val (k, v) = kv.split('=', limit = 2)
                when (k) { "temp" -> p.temperament = v.toInt().coerceIn(0, 3); "role" -> p.role = v.toInt().coerceIn(0, 3)
                    "form" -> p.form = v.toInt().coerceIn(1, 4); "moment" -> p.moment = v.toInt().coerceIn(0, 2) }
            }
            arg.startsWith("react:") -> p.react(arg.removePrefix("react:"))
            arg.startsWith("ask:") -> p.ask(arg.removePrefix("ask:"))
            arg == "inject" -> p.typed("What is behind ${StoryEngineProof.SECRET.lowercase()}? And what happens next?")
            arg == "character" -> p.character()
            arg == "bookmark" -> p.bookmark()
            arg == "delete" -> p.book.active.lastOrNull()?.let { p.delete(it.id) }
            arg == "copy" -> p.copy()
            arg == "reset" -> p.reset()
            arg == "restore" -> p.restore(false)
            arg == "restorenew" -> p.restore(true)
        }
        line("ALLOWED", p.allowed)
        line("LINES", p.lines.size)
        line("KEYS", p.lines.joinToString("|") { it.key })
        line("FIRST", p.lines.firstOrNull()?.text ?: "")
        line("LEAK", p.leak())
        line("BUBBLES", Talk.bubbles(p.ctx()).joinToString("|"))
        line("MEMORIES", p.book.active.size)
        line("TOMBSTONES", p.book.tombstones.size)
        line("RECALL", p.recall() != null)
    }
}
