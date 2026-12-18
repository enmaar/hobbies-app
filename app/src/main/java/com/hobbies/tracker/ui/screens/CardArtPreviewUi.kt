package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hobbies.tracker.rpg.Stickers
import com.hobbies.tracker.ui.theme.C

/**
 * D569 (Hobbies Test only): look at every painted sticker card that was imported, owned or not. Look only: it reads the
 * kept pictures (CardArt.files) and changes no ownership, no save and nothing else. The real app never shows it.
 */
@Composable
internal fun CardArtPreview(files: Map<String, String>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    // Sticker order (set, then the book's order); anything unknown at the end.
    val order = remember(files) {
        val known = Stickers.all.filter { it.id in files }
        known.map { it.id to it.name } + files.keys.filter { id -> known.none { it.id == id } }.sorted().map { it to it }
    }
    var big by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(C.Bg).padding(12.dp)) {
            Text("Preview: ${files.size} painted cards (test build only, nothing is unlocked)", color = C.Text, fontSize = 14.sp)
            TextButton(onClick = onClose) { Text("Close") }
            LazyVerticalGrid(GridCells.Adaptive(104.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                items(order, key = { it.first }) { (id, name) ->
                    val path = files[id] ?: return@items
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClickLabel = "Show big", role = Role.Button) { big = id }) {
                        coil.compose.AsyncImage(
                            model = remember(path) { coil.request.ImageRequest.Builder(ctx).data(java.io.File(path)).size(312, 468).crossfade(false).build() },
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)),
                        )
                        Text(name, color = C.Muted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
    val bigPath = big?.let { files[it] }
    if (bigPath != null) {
        Dialog(onDismissRequest = { big = null }) {
            coil.compose.AsyncImage(
                model = remember(bigPath) { coil.request.ImageRequest.Builder(ctx).data(java.io.File(bigPath)).size(768, 1152).crossfade(false).build() },
                contentDescription = order.firstOrNull { it.first == big }?.second,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(16.dp)).background(Color.Black).clickable(onClickLabel = "Close", role = Role.Button) { big = null },
            )
        }
    }
}
