package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.hobbies.tracker.appScope
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.MomentSwitch
import com.hobbies.tracker.data.Place
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.launch

/**
 * P4-03 (D100/D101): Settings › Home & moments › Kobo reading. Off: the current book and Up next move to the Archived
 * shelf (nothing deleted, history and rewards stay); on: they come back exactly. The work runs in the app scope, so
 * leaving the screen never stops it halfway (it is one transaction anyway).
 */
@Composable
fun KoboSwitchCard() {
    val ctx = LocalContext.current
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    val on = settings.ui.kobo
    val archived = snap?.items?.count { it.moment == Moment.KOBO && it.place == Place.ARCHIVED } ?: 0
    HCard {
        CardTitle("Kobo reading", "Five moments are on by default. Switch Kobo reading on if you read e-books on a Kobo again.")
        SwitchRow(
            "📚 Kobo reading",
            if (on) "On: a sixth moment on Home, What now and the widgets"
            else "Off" + if (archived > 0) " · $archived book${if (archived == 1) "" else "s"} archived" else "",
            checked = on,
        ) { v ->
            // Closeout F01: the ticket is taken now, so with quick ON/OFF/ON taps the last one wins.
            val t = ctx.repo.momentSwitchTicket()
            ctx.appScope.launch { ctx.repo.setMomentOn(Moment.KOBO, v, t) }
        }
        Spacer(Modifier.padding(top = Space.xs))
        Note(
            if (on) "Switching it off moves your current Kobo book and its Up next to the Archived shelf in Library. Nothing is deleted: progress, history, stats, XP and rewards stay."
            else "Your Kobo books, their progress and history stay in Library (Archived). Switching it on brings the current book and Up next back exactly, without paying any reward again.",
        )
    }
}

/** P4-03 (D102): under a moment choice in Add / Quick add: a title for a switched-off moment waits on Someday. */
@Composable
fun MomentOffNote(m: Moment, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
    if (MomentSwitch.isOn(m, settings.ui)) return
    Text(
        "${m.emoji} ${m.label} is switched off, so this goes to Someday. Turn it on in Settings › Home & moments.",
        color = C.Faint, style = MaterialTheme.typography.bodySmall, modifier = modifier,
    )
}
