package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.net.Metadata
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Search online and add a title. With [attachTo] set, the picked result fills in
 * cover & info for an existing item instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddScreen(initialMoment: Moment, attachTo: Long?, state: AppState, onBack: () -> Unit, onBulk: (Moment) -> Unit) {
    // Restyle (D905): in a new skin you type first and every kind is searched at once ("Find cover & info" keeps this page).
    if (attachTo == null && Mythic.on) { MythicAddBody(initialMoment, state, onBack, onBulk); return }
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    var moment by remember { mutableStateOf(initialMoment) }
    var type by remember { mutableStateOf(initialMoment.defaultType) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<MetaResult>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    // B18: add to the actionable Up next queue (default) or to the Someday list.
    var someday by remember { mutableStateOf(false) }
    val accent = com.hobbies.tracker.ui.theme.skinTint(moment.accent) // small fix (D892): the skin's primary in a new skin, never pink

    LaunchedEffect(attachTo) {
        if (attachTo != null) repo.get(attachTo)?.let { moment = it.moment; type = it.type; query = it.title }
    }

    fun search(debounce: Boolean) {
        job?.cancel()
        if (query.isBlank()) { results = emptyList(); searched = false; return }
        job = scope.launch {
            if (debounce) delay(450)
            loading = true
            val key = repo.prefs.secrets.get().rawgKey
            results = Metadata.search(query, type, key)
            loading = false; searched = true
        }
    }
    LaunchedEffect(type, attachTo) { if (query.isNotBlank()) search(false) }

    fun pick(m: MetaResult?) = scope.launch {
        if (attachTo != null) {
            if (m != null) repo.attachMeta(attachTo, m)
            state.toast("Updated")
            onBack(); return@launch
        }
        val title = m?.title ?: query.trim()
        if (title.isBlank()) return@launch
        val full = m?.let { Metadata.details(it) }
        repo.add(title, type, moment, full, someday = someday)
        state.toast(if (someday) "${moment.emoji} $title saved for Someday" else "${moment.emoji} Added $title")
        query = ""; results = emptyList(); searched = false
    }

    Scaffold(
        containerColor = C.Bg,
        topBar = {
            TopAppBar(
                title = { Text(if (attachTo != null) "Find cover & info" else "Add a title", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = C.Bg),
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            if (attachTo == null) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Moment.entries.forEach { m ->
                        FilterChip(
                            selected = moment == m,
                            onClick = { moment = m; if (type !in m.types) type = m.defaultType },
                            label = { Text("${m.emoji} ${m.label}") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = m.accent.copy(alpha = 0.2f), selectedLabelColor = m.accent),
                        )
                    }
                }
                if (moment.types.size > 1) {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        moment.types.forEach { t ->
                            FilterChip(
                                selected = type == t, onClick = { type = t }, label = { Text(t.label) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent.copy(alpha = 0.2f), selectedLabelColor = accent),
                            )
                        }
                    }
                }
                AddTargetRow(someday, accent, Modifier.padding(horizontal = 16.dp)) { someday = it }
                MomentOffNote(moment, Modifier.padding(horizontal = 16.dp))
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it; search(true) },
                placeholder = { Text("Search ${type.label.lowercase()}s…") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = accent) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search(false) }),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                shape = RoundedCornerShape(18.dp),
            )
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (query.isBlank() && attachTo == null) item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(moment.emoji, fontSize = 44.sp)
                        Spacer(Modifier.height(8.dp))
                        Text("Type a title. Covers and info fill in automatically.", color = C.Muted)
                        Spacer(Modifier.height(16.dp))
                        OutlinedButton(onClick = { onBulk(moment) }) { Text("Got a whole list? Paste it all at once") }
                    }
                }
                items(results) { r ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Surface).clickable { pick(r) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(54.dp).height(78.dp).clip(RoundedCornerShape(10.dp)).background(C.Surface2), contentAlignment = Alignment.Center) {
                            Text(moment.emoji)
                            AsyncImage(model = r.coverUrl ?: r.bannerUrl, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.title, color = C.Text, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            r.subtitle?.takeIf { it.isNotBlank() }?.let { Text(it, color = C.Muted, fontSize = 12.sp, maxLines = 1) }
                            r.description?.let { Text(it, color = C.Faint, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                if (query.isNotBlank() && attachTo == null) item {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (searched && results.isEmpty() && !loading) Text("No matches found online.", color = C.Muted)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { pick(null) }, colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = if (com.hobbies.tracker.ui.theme.Skins.current == com.hobbies.tracker.ui.theme.Skin.CLASSIC) C.Bg else C.OnPrimary)) {
                            Text("Add \"${query.trim()}\" without info", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BulkScreen(initialMoment: Moment, initialText: String, state: AppState, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    var moment by remember { mutableStateOf(initialMoment) }
    var type by remember { mutableStateOf(initialMoment.defaultType) }
    var text by remember { mutableStateOf(initialText) }
    var someday by remember { mutableStateOf(false) }
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val accent = com.hobbies.tracker.ui.theme.skinTint(moment.accent) // small fix (D892): the skin's primary in a new skin, never pink

    Scaffold(
        containerColor = C.Bg,
        topBar = {
            TopAppBar(
                title = { Text("Paste a list", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = C.Bg),
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().padding(horizontal = 16.dp)) {
            Text("Which moment are these for?", color = C.Muted)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Moment.entries.forEach { m ->
                    FilterChip(
                        selected = moment == m,
                        onClick = { moment = m; if (type !in m.types) type = m.defaultType },
                        label = { Text("${m.emoji} ${m.label}") },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = m.accent.copy(alpha = 0.2f), selectedLabelColor = m.accent),
                    )
                }
            }
            if (moment.types.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                moment.types.forEach { t ->
                    FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent.copy(alpha = 0.2f), selectedLabelColor = accent))
                }
            }
            AddTargetRow(someday, accent) { someday = it }
            MomentOffNote(moment)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = text, onValueChange = { text = it },
                placeholder = { Text("One title per line, in the order you want them.\n\nBerserk\nVinland Saga\nOne Piece") },
                modifier = Modifier.fillMaxWidth().weight(1f).heightIn(min = 200.dp),
                shape = RoundedCornerShape(18.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                if (someday) "They go to your ${moment.label} Someday list, not to Up next. Covers fill in automatically in the background."
                else "They join the end of the ${moment.label} queue in this order. Covers fill in automatically in the background.",
                color = C.Faint, fontSize = 12.sp,
            )
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    scope.launch {
                        val n = repo.addMany(lines, type, moment, someday)
                        state.toast("${moment.emoji} Added $n titles. Fetching covers…")
                        onBack()
                    }
                },
                enabled = lines.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = if (com.hobbies.tracker.ui.theme.Skins.current == com.hobbies.tracker.ui.theme.Skin.CLASSIC) C.Bg else C.OnPrimary),
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(bottom = 4.dp),
                shape = RoundedCornerShape(16.dp),
            ) { Text(if (lines.isEmpty()) "Add titles" else "Add ${lines.size} title${if (lines.size == 1) "" else "s"}", fontWeight = FontWeight.Bold) }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** B18: where new titles go: the actionable Up next queue, or the Someday list (a wishlist apart from Up next). */
@Composable
private fun AddTargetRow(someday: Boolean, accent: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Add to", color = C.Muted, fontSize = 13.sp)
        listOf(false to "Up next", true to "✨ Someday").forEach { (v, label) ->
            FilterChip(
                selected = someday == v, onClick = { onChange(v) }, label = { Text(label) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent.copy(alpha = 0.2f), selectedLabelColor = accent),
            )
        }
    }
}
