package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Tags
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.launch

/**
 * B22 (D74): the title's tags. The starter tags are one tap each; your own tags can be added. Selected tags glow in the
 * moment's color. Tags feed the Library filter and the "What's your mood?" chips of What now.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagsCard(i: Item, accent: Color) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    val mine = Tags.parse(i.tags)
    var adding by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    Surface(shape = RoundedCornerShape(22.dp), color = C.Surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("MOOD / TAGS", style = MaterialTheme.typography.labelSmall, color = C.Faint)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (Tags.STARTERS + mine.filter { it !in Tags.STARTERS }).forEach { t ->
                    val on = t in mine
                    FilterChip(
                        selected = on,
                        enabled = on || mine.size < Tags.MAX,
                        onClick = { scope.launch { repo.toggleTag(i.id, t) } },
                        label = { Text(Tags.label(t)) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent.copy(alpha = 0.2f), selectedLabelColor = accent),
                    )
                }
            }
            if (adding) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it.take(Tags.MAX_LEN) }, singleLine = true,
                        label = { Text("Your own tag") }, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        val t = Tags.normalize(text)
                        if (t.isNotEmpty() && t !in mine) scope.launch { repo.toggleTag(i.id, t) }
                        text = ""; adding = false
                    }) { Text("Add", color = accent) }
                }
            } else if (mine.size < Tags.MAX) {
                TextButton(onClick = { adding = true }) { Text("+ Your own tag", color = accent) }
            }
            Text("Tags help What now? match your mood, and you can filter the Library by them.", color = C.Faint, fontSize = 12.sp)
        }
    }
}
