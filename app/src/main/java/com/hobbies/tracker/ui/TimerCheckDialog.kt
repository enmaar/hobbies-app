package com.hobbies.tracker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.TimerLength
import com.hobbies.tracker.ui.theme.C

/**
 * D966 (owner 2026-12-24): a timer that ran over 6 hours (D985: or over 4 hours since the last "Still playing") is checked before it is saved: save the measured time (only up
 * to 24 h), type the real time, or stop it without saving. Closing the question keeps the timer running.
 */
@Composable
fun TimerCheckDialog(state: AppState) {
    val check = state.timerCheck ?: return
    var hours by remember(check) { mutableStateOf("") }
    var mins by remember(check) { mutableStateOf("") }
    val typed = TimerLength.typedMinutes(hours, mins)
    val typing = hours.isNotEmpty() || mins.isNotEmpty() // once something is typed, only the typed time can be saved
    val canKeep = TimerLength.of(check.minutes) != TimerLength.Kind.TOO_LONG
    AlertDialog(
        onDismissRequest = { state.timerCheck = null },
        title = { Text("Did you forget the timer?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "The timer for ${check.title} ran ${Progress.duration(check.minutes)}." +
                        if (canKeep) " Save it all${if (check.about != null) ", about ${Progress.duration(check.about)}" else ""}, or type how long it really was."
                        else " That is more than one day, so ${if (check.about != null) "save about ${Progress.duration(check.about)} or " else ""}type how long it really was.",
                    color = C.Text,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(hours, { hours = it.filter(Char::isDigit).take(2) }, label = { Text("Hours") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(mins, { mins = it.filter(Char::isDigit).take(2) }, label = { Text("Minutes") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                if (typing && typed == null) Text("Type between 1 minute and 24 hours.", color = C.Muted)
                // D986: one tap for the likely real length (the last "Still playing" tap, or your usual session).
                if (!typing) check.about?.let { a -> TextButton(onClick = { state.answerTimerCheck(a) }) { Text("Save about ${Progress.duration(a)}") } }
                TextButton(onClick = { state.answerTimerCheck(null) }) { Text("Stop without saving", color = C.Muted) }
            }
        },
        confirmButton = {
            if (typing) TextButton(onClick = { typed?.let { state.answerTimerCheck(it) } }, enabled = typed != null) { Text(if (typed != null) "Save ${Progress.duration(typed)}" else "Save") }
            else if (canKeep) TextButton(onClick = { state.answerTimerCheck(check.minutes) }) { Text("Save ${Progress.duration(check.minutes)}") }
        },
        dismissButton = { TextButton(onClick = { state.keepTimerRunning() }) { Text("Keep running") } },
        containerColor = C.Surface2,
    )
}
