package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.GoalBook
import com.hobbies.tracker.rpg.Hero
import com.hobbies.tracker.rpg.PersonalGoal
import com.hobbies.tracker.rpg.QuestBook
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.GlowBar
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch

/**
 * P5-02b (D180): personal goals on the Hero screen. Add, change, pause, skip, pin; custom goals are ticked by hand.
 * Goals pay nothing yet (the amounts come with the owner's numbers card); nothing here ever costs anything.
 */
@Composable
internal fun GoalsCard(h: Hero, state: AppState) = Column {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val readOnly by ctx.rpgStore.readOnly.collectAsState()
    val items by produceState(emptyList<Item>(), h.asOf) { value = runCatching { ctx.repo.snapshotNow().items }.getOrDefault(emptyList()) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<PersonalGoal?>(null) }
    val goals = h.state.stable.goals.filter { it.state != GoalBook.SKIPPED }.sortedWith(compareBy<PersonalGoal>({ !it.pinned }, { it.state == GoalBook.DONE }, { -it.created }))
    fun change(id: String, f: (PersonalGoal) -> PersonalGoal?) = scope.launch { if (!ctx.rpgStore.changeGoal(id, f)) state.toast("Couldn't save the goal.") }
    Spacer(Modifier.height(14.dp))
    Section("🎯 Personal goals") {
        Text("Your own goals for a title or a hobby. Only time and progress you log from now on count. Pause or skip any time: nothing is lost." +
            (if (GoalBook.PAYS) " A reached goal pays ${GoalBook.GOLD} gold + ${GoalBook.SHARDS} shard once (at least 1 hour logged for it, up to ${GoalBook.WEEK_CAP} a week; goals you tick yourself pay nothing). Weekly goals pay for the current week only; a paused goal earns nothing." else ""), color = C.Muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        if (goals.isEmpty()) Text("No goals yet.", color = C.Faint, fontSize = 13.sp)
        goals.forEach { g ->
            val (p, t) = h.goalProgress[g.id] ?: (0.0 to g.amount)
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text((if (g.pinned) "📌 " else "") + label(g, items), color = if (g.state == GoalBook.DONE) C.Faint else C.Text)
                if (g.kind != GoalBook.CUSTOM && g.kind != GoalBook.FINISH) GlowBar((p / t).toFloat().coerceIn(0f, 1f), C.Violet, height = 5.dp)
                Text(status(g, p, t, items), color = C.Muted, fontSize = 12.sp)
                if (!readOnly) Row {
                    when (g.state) {
                        GoalBook.ACTIVE -> {
                            if (g.kind == GoalBook.CUSTOM) TextAction("Done", { change(g.id) { GoalBook.tick(it, System.currentTimeMillis()) } })
                            if (g.kind == GoalBook.AMOUNT || g.kind == GoalBook.TIME) TextAction("Change", { editing = g })
                            TextAction("Pause", { change(g.id, GoalBook::pause) })
                        }
                        GoalBook.PAUSED -> TextAction("Resume", { change(g.id) { GoalBook.resume(it, System.currentTimeMillis()) } })
                    }
                    if (g.state != GoalBook.DONE) {
                        TextAction(if (g.pinned) "Unpin" else "Pin", { change(g.id) { GoalBook.pin(it, !g.pinned) } })
                        TextAction("Skip", { change(g.id, GoalBook::skip) }, description = "Skip this goal, no penalty")
                    }
                }
            }
        }
        if (!readOnly) TextAction("+ Add a goal", { adding = true })
    }
    if (adding) AddGoalDialog(items.filter { it.status == Status.ACTIVE && it.moment in QuestBook.KEYS }, onDismiss = { adding = false }) { kind, name, item, moment, amount, weekly ->
        val g = GoalBook.create(kind, name, item, moment, amount, if (weekly) GoalBook.WEEK else GoalBook.ONCE, null, System.currentTimeMillis(), h.state.stable.goals)
        if (g == null) state.toast("That goal isn't complete yet.")
        else { adding = false; scope.launch { if (!ctx.rpgStore.addGoal(g)) state.toast("Couldn't save the goal.") } }
    }
    editing?.let { g ->
        var text by remember(g.id) { mutableStateOf(shown(g, g.amount)) }
        AlertDialog(onDismissRequest = { editing = null }, containerColor = C.Surface,
            title = { Text("Change the target") },
            text = { Column {
                Field(text, { text = it.filter { c -> c.isDigit() }.take(if (g.kind == GoalBook.TIME) 3 else 5) }, unitWord(g, items))
                Text("Raising it keeps your progress. Lowering it starts the count again from now.", color = C.Muted, fontSize = 12.sp)
            } },
            confirmButton = { TextButton(onClick = {
                val v = text.toDoubleOrNull()?.let { if (g.kind == GoalBook.TIME) it * 60 else it }
                editing = null
                if (v != null) change(g.id) { GoalBook.edit(it, v, System.currentTimeMillis()) }
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}

private fun unitOf(t: MediaType?) = when (t) { MediaType.MANGA, MediaType.AUDIOBOOK -> "chapters"; MediaType.ANIME, MediaType.SERIES -> "episodes"; MediaType.EBOOK -> "%"; else -> "units" }

private fun unitWord(g: PersonalGoal, items: List<Item>) = if (g.kind == GoalBook.TIME) "Hours" else unitOf(items.firstOrNull { it.id == g.item }?.type).replaceFirstChar { it.uppercase() }

/** Time goals are kept in minutes and shown in hours. */
private fun shown(g: PersonalGoal, v: Double) = if (g.kind == GoalBook.TIME) fmt(v / 60) else fmt(v)

private fun fmt(v: Double) = if (v == Math.floor(v)) v.toLong().toString() else "%.1f".format(v)

private fun label(g: PersonalGoal, items: List<Item>): String {
    val item = items.firstOrNull { it.id == g.item }
    val what = item?.title ?: g.moment?.let { m -> Moment.entries.firstOrNull { it.name == m }?.label } ?: "a title"
    return when (g.kind) {
        GoalBook.FINISH -> "Finish $what"
        GoalBook.AMOUNT -> "Log ${fmt(g.amount)} ${unitOf(item?.type)} of $what"
        GoalBook.TIME -> "${shown(g, g.amount)} h on $what" + if (g.period == GoalBook.WEEK) " every week" else ""
        else -> g.name
    }
}

private fun status(g: PersonalGoal, p: Double, t: Double, items: List<Item>): String = when (g.state) {
    GoalBook.DONE -> "Done ✅"
    GoalBook.PAUSED -> "Paused"
    else -> when (g.kind) {
        GoalBook.CUSTOM, GoalBook.FINISH -> "Open"
        GoalBook.TIME -> "${shown(g, p.coerceAtMost(t))} of ${shown(g, t)} h" + if (g.period == GoalBook.WEEK) " this week" else ""
        else -> "${fmt(p.coerceAtMost(t))} of ${fmt(t)} ${unitOf(items.firstOrNull { it.id == g.item }?.type)}"
    }
}

@Composable
private fun AddGoalDialog(titles: List<Item>, onDismiss: () -> Unit, onAdd: (String, String, Item?, Moment?, Double, Boolean) -> Unit) {
    val kinds = listOf(GoalBook.FINISH, GoalBook.AMOUNT, GoalBook.TIME, GoalBook.CUSTOM)
    var kind by remember { mutableStateOf(0) }
    var pick by remember { mutableStateOf(0) }
    var amount by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var weekly by remember { mutableStateOf(0) }
    val k = kinds[kind]
    // Log-an-amount goals only for titles counted in chapters, episodes or percent.
    val list = if (k == GoalBook.AMOUNT) titles.filter { it.type != MediaType.GAME } else titles
    AlertDialog(onDismissRequest = onDismiss, containerColor = C.Surface,
        title = { Text("New goal") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            ChoiceRow("Kind", null, listOf("Finish a title", "Log an amount", "Time", "My own"), kind) { kind = it; pick = 0 }
            if (k != GoalBook.CUSTOM) {
                if (list.isEmpty()) Text("Start a title in one of your moments first.", color = C.Faint, fontSize = 13.sp)
                else ChoiceRow("Title", null, list.map { it.title.take(28) }, pick.coerceAtMost(list.size - 1)) { pick = it }
            }
            if (k == GoalBook.AMOUNT || k == GoalBook.TIME) {
                Field(amount, { amount = it.filter { c -> c.isDigit() }.take(if (k == GoalBook.TIME) 3 else 5) }, if (k == GoalBook.TIME) "Hours (up to 999)" else unitOf(list.getOrNull(pick)?.type).replaceFirstChar { it.uppercase() })
            }
            if (k == GoalBook.TIME) ChoiceRow("How often", null, listOf("Once", "Every week"), weekly) { weekly = it }
            if (k == GoalBook.CUSTOM) Field(name, { name = it.take(80) }, "Your goal")
            Text("Custom goals are just for you: they never give rewards.", color = C.Faint, fontSize = 12.sp)
        } },
        confirmButton = { TextButton(onClick = {
            val item = if (k == GoalBook.CUSTOM) null else list.getOrNull(pick.coerceAtMost(list.size - 1))
            val v = amount.toDoubleOrNull()?.let { if (k == GoalBook.TIME) it * 60 else it } ?: 0.0
            onAdd(k, name, item, null, v, weekly == 1)
        }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
