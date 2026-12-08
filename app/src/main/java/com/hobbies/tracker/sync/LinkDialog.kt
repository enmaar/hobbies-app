package com.hobbies.tracker.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch

/** Pick which Steam / PlayStation / AniList / Trakt title this item is, when the names don't match by themselves. */
@Composable
fun LinkDialog(item: Item, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources = SyncLinks.sourcesFor(item)
    val all = remember { SyncCache.read(ctx).filter { it.source in sources } }
    var q by remember { mutableStateOf(item.title) }
    val shown = remember(q, all) {
        if (q.isBlank()) all.take(60)
        else all.map { it to Match.score(q, it.title) + if (it.title.contains(q, true)) 0.5 else 0.0 }.sortedByDescending { it.second }.take(60).map { it.first }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Link ${item.title}") },
        text = {
            Column {
                if (all.isEmpty()) Text(
                    "Nothing to pick from yet. Set up ${sources.joinToString(" or ") { SyncLinks.label(it) }} in Settings › Connected apps and tap Sync now first.",
                    color = C.Muted,
                ) else {
                    OutlinedTextField(q, { q = it }, label = { Text("Search") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(shown) { r ->
                            Column(Modifier.fillMaxWidth().clickable {
                                scope.launch { ctx.repo.link(item.id, r.source, r.id); runCatching { Sync.syncAll(ctx) } }
                                onDismiss()
                            }.padding(vertical = 10.dp)) {
                                Text(r.title, color = C.Text)
                                Text("${SyncLinks.label(r.source)} · ${r.detail}", color = C.Faint, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = if (item.linkSource != null) ({
            TextButton(onClick = { scope.launch { ctx.repo.link(item.id, null, null) }; onDismiss() }) { Text("Unlink", color = C.Rose) }
        }) else null,
        containerColor = C.Surface2,
    )
}
