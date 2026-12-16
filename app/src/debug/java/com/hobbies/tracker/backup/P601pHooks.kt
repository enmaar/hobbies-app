package com.hobbies.tracker.backup

import com.hobbies.tracker.story.StoryRules
import com.hobbies.tracker.ui.screens.StoryEngineProof

/**
 * P6-01 proof, Hobbies Test only: the Story engine proof page (Settings › About). KEY=value lines.
 *   test_p601p get                                       : ALLOWED, PLANNED, PREPARED, READ, CANCELLED, OWED, STORED, REFUSED, UNLOCKS,
 *                                                          SCENES, FACTS_SHOWN, VALID, LEAK, FIRST
 *   test_p601p reset|plan|write|finish|stage|level|week  : the page's buttons (in memory only; nothing is saved).
 */
object P601pHooks {
    suspend fun step(arg: String, out: StringBuilder) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val p = StoryEngineProof
        when (arg) {
            "reset" -> p.reset(); "plan" -> p.plan(); "write" -> p.write(); "finish" -> p.finishNext()
            "stage" -> p.bossStage(); "level" -> p.levelUp(); "week" -> p.week()
        }
        val v = StoryRules.view(p.state)
        line("ALLOWED", p.allowed)
        line("PLANNED", p.count(StoryRules.PLANNED))
        line("PREPARED", p.count(StoryRules.PREPARED))
        line("READ", p.state.nodes.count { StoryRules.unlocked(it) })
        line("CANCELLED", p.count(StoryRules.CANCELLED))
        line("OWED", v.owed)
        line("STORED", p.stored)
        line("REFUSED", p.refused)
        line("UNLOCKS", p.unlocks)
        line("SCENES", v.nodes.count { it.kind == "SCENE" })
        line("FACTS_SHOWN", v.facts.size)
        line("VALID", StoryRules.problem(p.state) ?: "ok")
        line("LEAK", p.leak())
        line("FIRST", v.nodes.firstOrNull()?.text?.take(40)?.replace('\n', ' ') ?: "")
    }
}
