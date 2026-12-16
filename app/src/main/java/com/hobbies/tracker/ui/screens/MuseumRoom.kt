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
 * only. A monument stands here for a set that is complete NOW; the P6-09 save-chain build switches the source to the
 * saved completion marks (`colDone`), so a monument then never leaves again (design §3.3).
 */
@Composable
internal fun MuseumRoom(items: List<Item>, hero: RpgState?, sets: List<Collections.Progress>, onLeave: () -> Unit) {
    BackHandler(onBack = onLeave)
    val t = museumMotionTime()
    LaunchedEffect(sets) { MuseumUi.roomShown = true; MuseumUi.monuments = sets.count { it.complete } }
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
            MonumentPlaza(sets, t)
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The collections' monuments in the walk-in room (one plot per set; the shared scene of the P6-08p proof). */
@Composable
private fun MonumentPlaza(sets: List<Collections.Progress>, t: () -> Float) =
    MonumentScene(sets.map { MonumentPlot(it.set.monument, it.tier, it.complete) }, t)
