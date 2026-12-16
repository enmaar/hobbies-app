package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.museum.Collections
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.ui.theme.C

/**
 * P6-08 (D264 A): the walk-in museum room. The HD-2D hall of the P6-08p proof (best-rated finishes on plinths, light
 * rays, dust; still at night, in the car and with reduced motion) and the monument plaza of the collections. Display
 * only. D443 after P6-09: a monument stands for a set with a saved completion mark (`colDone`, never leaves again), and
 * for a set that is complete now but not marked yet (marks pause while collections are off or before the start stamp).
 */
@Composable
internal fun MuseumRoom(items: List<Item>, hero: RpgState?, sets: List<Collections.Progress>, onLeave: () -> Unit) {
    BackHandler(onBack = onLeave)
    val t = museumMotionTime()
    LaunchedEffect(sets, hero) { MuseumUi.roomShown = true; MuseumUi.monuments = sets.count { standing(it, hero) } }
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0810))) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Box {
                MuseumHall(items, t)
                Row(Modifier.statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onLeave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Leave the room", tint = Color(0xFFFFF3CC)) }
                }
            }
            Text("The monument plaza", color = Color(0xFFFFE8A8), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
            Text("A monument rises for every collection you complete.", color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
            Spacer(Modifier.height(8.dp))
            MonumentPlaza(sets, hero, t)
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The collections' monuments in the walk-in room (one plot per set; the shared scene of the P6-08p proof). */
@Composable
private fun MonumentPlaza(sets: List<Collections.Progress>, hero: RpgState?, t: () -> Float) =
    MonumentScene(sets.map { MonumentPlot(it.set.monument, it.tier, standing(it, hero)) }, t)

/**
 * D443: the saved mark keeps a monument standing (an Undo or a bigger set never takes it away); ChatGPT F04: so does a
 * surviving `done` claim after a recovery dropped the marks.
 */
internal fun standing(p: Collections.Progress, hero: RpgState?): Boolean =
    (hero != null && com.hobbies.tracker.rpg.CollectionBook.standing(hero, p.set.def.slug)) ||
        // D579 (review A-F4): while collections are off, only marked sets stand (progress is hidden).
        (p.complete && hero?.stable?.collectionsOff != true)
