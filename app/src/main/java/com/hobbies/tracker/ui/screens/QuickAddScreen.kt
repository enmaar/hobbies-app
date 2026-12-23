package com.hobbies.tracker.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.hobbies.tracker.data.DupHit
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LookupState
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.QuickAddRules
import com.hobbies.tracker.data.QuickDest
import com.hobbies.tracker.data.QuickDraft
import com.hobbies.tracker.data.QuickSaveGate
import com.hobbies.tracker.data.SaveOutcome
import com.hobbies.tracker.data.SavePhase
import com.hobbies.tracker.appScope
import com.hobbies.tracker.net.HttpFetch
import com.hobbies.tracker.data.Repository
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.net.LinkInfo
import com.hobbies.tracker.net.LinkKind
import com.hobbies.tracker.net.LinkLookup
import com.hobbies.tracker.net.Metadata
import com.hobbies.tracker.net.MetaResult
import com.hobbies.tracker.net.ShareInput
import com.hobbies.tracker.net.ShareLinks
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * B19: the titles being prepared in Quick Add. Kept outside the screen so turning the phone or opening a title to
 * compare keeps them; dropped on Cancel and after Add. [token] tells one share from the next.
 */
object QuickAddSession {
    class Session(val token: Int, drafts: List<QuickDraft>, val dropped: Int) {
        var drafts by mutableStateOf(drafts)
        var open = true
        /** F04: one save at a time; no Cancel, back or edits while it runs. [phase] mirrors it for the screen. */
        val gate = QuickSaveGate()
        var phase by mutableStateOf(SavePhase.EDITING)
        /** F04: the result of a save that finished while the screen was away (turned phone): shown once when it is back. */
        var doneMessage: String? = null
        /** C02: a message for whichever screen shows this session now (also after the activity was recreated). */
        var notice by mutableStateOf<String?>(null)
        /** C02: raised when the library must be read again (duplicates changed); every screen of this session reloads. */
        var libraryRev by mutableStateOf(0)

        /** Changes one draft, only while it can be edited (not while saving, not after Cancel or Add). */
        fun edit(key: Int, f: (QuickDraft) -> QuickDraft): Boolean {
            if (!open || !gate.editable) return false
            drafts = drafts.map { if (it.key == key) f(it) else it }
            return true
        }

        /** Starts a look-up for one draft: the draft as sent and the id its answer must carry (null: can't now). */
        fun beginLookup(key: Int): Pair<QuickDraft, Int>? {
            val d0 = drafts.firstOrNull { it.key == key } ?: return null
            if (!open || !gate.editable) return null
            val (d, id) = QuickAddRules.startLookup(d0)
            edit(key) { d }
            return d to id
        }

        /** A look-up answer: used only on the same draft, for the running look-up, while it can be edited. */
        fun lookupDone(key: Int, id: Int, info: LinkInfo, byName: Boolean) {
            edit(key) { cur ->
                val next = QuickAddRules.applyLookup(cur, id, info)
                // A search by name with nothing found keeps the person's own title.
                if (byName && info.meta == null) next.copy(title = cur.title) else next
            }
        }

        /** C01: a different link pasted into a draft. True when the new link should be looked up. */
        fun replaceLink(key: Int, e: com.hobbies.tracker.net.ShareEntry): Boolean =
            edit(key) { cur -> QuickAddRules.replaceLink(cur, e) } && e.link != null && e.link.kind != LinkKind.UNSUPPORTED

        /** C02: how the save ended, for the screen showing this session now (the one from before a recreation may be gone). */
        fun finishSave(o: SaveOutcome) {
            when (o) {
                is SaveOutcome.Added -> { doneMessage = o.message; gate.saved(); phase = SavePhase.DONE }
                else -> {
                    gate.notSaved()
                    drafts = drafts.map { QuickAddRules.afterFailedSave(it) }
                    if (o is SaveOutcome.DuplicatesChanged) libraryRev++
                    notice = when (o) {
                        is SaveOutcome.DuplicatesChanged -> "Nothing was added: the titles like \"${o.title}\" in your library changed. Check them, then add again."
                        SaveOutcome.Busy -> "A backup is being restored. Nothing was added. Try again in a moment."
                        else -> "Couldn't save. Nothing was added. Your titles are still here: try Add again."
                    }
                    phase = SavePhase.EDITING
                }
            }
        }
    }
    private var counter = 0
    var current: Session? = null
        private set

    fun start(input: ShareInput, fallback: Moment): Int {
        current?.open = false
        val s = Session(++counter, QuickAddRules.drafts(input.entries, fallback), input.dropped)
        current = s
        return s.token
    }

    fun get(token: Int): Session? = current?.takeIf { it.token == token && it.open }

    fun close(token: Int) { current?.takeIf { it.token == token }?.let { it.open = false; current = null } }

    /** A session that is saving or has just saved is still found after the phone turns, so its result isn't lost. */
    fun find(token: Int): Session? = current?.takeIf { it.token == token && (it.open || it.phase == SavePhase.DONE) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddScreen(token: Int, state: AppState, onOpenItem: (Long) -> Unit, onDone: (added: String?) -> Unit) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    // A new empty draft when the session is gone (Android closed the app meanwhile, or the "+" shortcut).
    val session = remember(token) { QuickAddSession.find(token) ?: QuickAddSession.get(QuickAddSession.start(ShareInput(emptyList()), Moment.QUICK))!! }
    var library by remember { mutableStateOf<List<Item>>(emptyList()) }
    val saving = session.phase == SavePhase.SAVING
    var confirmMany by remember { mutableStateOf(false) }
    // F03: the search by name runs on the same safe transport as the link look-ups (HttpFetch).
    val lookup = remember { LinkLookup(search = { q, t -> Metadata.search(q, t, runCatching { repo.prefs.secrets.get().rawgKey }.getOrDefault(""), net = HttpFetch) }) }

    // C02: read again when a save found changed duplicates, also on a screen recreated meanwhile.
    LaunchedEffect(session.token, session.libraryRev) { library = repo.allNow() }
    // C02: a save outcome reaches the screen that shows the session now.
    LaunchedEffect(session.notice) { session.notice?.let { state.toast(it); session.notice = null } }

    fun update(key: Int, f: (QuickDraft) -> QuickDraft) { session.edit(key, f) } // F04: nothing changes while saving

    /** Runs a look-up for one draft. Its result only lands on the same draft at the same revision, while still open. */
    fun look(key: Int, byName: Boolean) {
        val (d, lookId) = session.beginLookup(key) ?: return
        scope.launch {
            val info = withTimeoutOrNull(15_000) {
                val link = d.link
                if (!byName && link != null && link.kind != LinkKind.UNSUPPORTED) {
                    lookup.lookup(link, d.hint, if (link.kind == LinkKind.YOUTUBE && d.rev == 0) null else d.type)
                } else runCatching { lookup.byName(d.title, d.type) }.getOrElse { LinkInfo(title = d.title, offline = true, note = "Couldn't search right now. You can still add it.") }
            } ?: LinkInfo(title = null, offline = true, note = "This took too long. You can still add it by hand.")
            if (!session.open) return@launch // cancelled or saved meanwhile: nothing changes
            session.lookupDone(key, lookId, info, byName)
        }
    }

    // First look-ups (and again after turning the phone, for the ones still waiting).
    LaunchedEffect(session.token) { session.drafts.filter { it.lookup == LookupState.LOADING }.forEach { look(it.key, byName = false) } }

    // Cancel: nothing was saved, so the library is exactly as before. Refused while a save runs (F04).
    fun cancel() { if (session.gate.cancel()) { session.phase = SavePhase.CANCELLED; QuickAddSession.close(session.token); onDone(null) } }
    BackHandler { cancel() } // while saving, back does nothing (the save finishes first)

    // F04: a save that finished (also while the phone was turning) ends the screen exactly once.
    LaunchedEffect(session.phase) {
        if (session.phase == SavePhase.DONE) {
            val msg = session.doneMessage
            session.doneMessage = null
            QuickAddSession.close(session.token)
            if (msg != null) onDone(msg)
        }
    }

    val drafts = session.drafts
    val multi = drafts.size > 1
    val partners = QuickAddRules.repeatPartners(drafts)
    val repeats = partners.keys
    val dups = drafts.associate { it.key to if (it.ready) QuickAddRules.duplicates(library, it.title, it.meta) else emptyList() }
    val chosen = drafts.filter { it.selected }
    fun blocked(d: QuickDraft) = QuickAddRules.blocked(d, dups[d.key].orEmpty(), partners[d.key].orEmpty())
    val canAdd = !saving && chosen.isNotEmpty() && chosen.none { blocked(it) }

    fun save() {
        // Read the live state, not the last drawn screen: a second tap in the same frame is refused by the gate (F04).
        if (!canAdd || !session.gate.begin()) return
        session.phase = SavePhase.SAVING
        val saves = chosen.map { QuickAddRules.saveOf(it, dups[it.key].orEmpty(), partners[it.key].orEmpty()) }
        // On the app's scope, so turning the phone can't cut a save in half; the outcome lands in the session.
        ctx.appScope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val r = try { repo.quickAdd(saves) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            // C02: the outcome goes to the session, not to this screen (it may have been recreated meanwhile).
            session.finishSave(when (r) {
                is Repository.QuickResult.Added -> {
                    val first = saves.first()
                    SaveOutcome.Added(if (saves.size == 1) "${first.moment.emoji} Added ${first.title}" + when (first.dest) { QuickDest.SOMEDAY -> " to Someday"; QuickDest.NOW -> " as the current pick"; else -> "" } else "Added ${saves.size} titles")
                }
                is Repository.QuickResult.NewDuplicate -> SaveOutcome.DuplicatesChanged(r.title)
                Repository.QuickResult.Busy -> SaveOutcome.Busy
                null -> SaveOutcome.Error
            })
        }
    }

    Scaffold(
        containerColor = C.Bg,
        topBar = {
            TopAppBar(
                title = { Text(if (multi) "Quick add · ${drafts.size} links" else "Quick add", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = ::cancel, enabled = !saving) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Cancel") } },
                actions = { TextButton(onClick = ::cancel, enabled = !saving) { Text("Cancel", color = if (saving) C.Faint else C.Muted) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = C.Bg),
            )
        },
        bottomBar = {
            Column(Modifier.background(C.Bg).navigationBarsPadding().imePadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Button(
                    onClick = { if (saving) Unit else if (chosen.size > 1) confirmMany = true else save() },
                    enabled = canAdd,
                    colors = ButtonDefaults.buttonColors(containerColor = com.hobbies.tracker.ui.theme.skinTint(chosen.firstOrNull()?.moment?.accent ?: C.Violet), contentColor = if (com.hobbies.tracker.ui.theme.Skins.current == com.hobbies.tracker.ui.theme.Skin.CLASSIC) C.Bg else C.OnPrimary, disabledContainerColor = C.Surface2, disabledContentColor = C.Faint),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = C.Faint)
                    else Text(if (chosen.size > 1) "Add ${chosen.size} titles" else "Add", fontWeight = FontWeight.Bold)
                }
                Text(
                    when {
                        saving -> "Saving…"
                        chosen.isEmpty() -> "Tick at least one title."
                        chosen.any { !it.ready } -> "Every ticked title needs a name."
                        chosen.any { it.needsChoice } -> "Pick which title you mean (or No info) first."
                        chosen.any { blocked(it) } -> "Check the titles that are already in your library."
                        else -> "Nothing is saved until you tap Add."
                    },
                    color = C.Faint, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp).fillMaxWidth(),
                )
            }
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (session.dropped > 0) item { Text("Only the first ${drafts.size} links are here (${session.dropped} more were left out).", color = C.Amber, fontSize = 13.sp) }
            items(drafts, key = { it.key }) { d ->
                DraftCard(
                    d, multi, dups[d.key].orEmpty(), partners[d.key].orEmpty(), enabled = !saving,
                    current = library.firstOrNull { it.moment == d.moment && it.status == Status.ACTIVE }?.title,
                    onChange = { f -> update(d.key, f) },
                    onFind = { look(d.key, byName = true) },
                    onPasteLink = { input ->
                        // A link pasted into the title field becomes this draft's link (and is looked up). C01: look-up ids
                        // keep counting up, so no answer for the old link (or an older one) can land.
                        if (session.replaceLink(d.key, input.entries.first())) look(d.key, byName = false)
                    },
                    onOpen = { id -> if (session.gate.editable) onOpenItem(id) },
                )
            }
        }
    }

    if (confirmMany) AlertDialog(
        onDismissRequest = { confirmMany = false },
        title = { Text("Add ${chosen.size} titles?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                chosen.forEach { Text("${it.moment.emoji} ${it.title} · ${it.dest.label.removePrefix("✨ ")}", color = C.Text, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        },
        confirmButton = { TextButton(onClick = { confirmMany = false; save() }, enabled = !saving) { Text("Add all") } },
        dismissButton = { TextButton(onClick = { confirmMany = false }) { Text("Back") } },
        containerColor = C.Surface2,
    )
}

@Composable
private fun DraftCard(
    d: QuickDraft, multi: Boolean, dups: List<DupHit>, repeatOf: Set<Int>, enabled: Boolean, current: String?,
    onChange: ((QuickDraft) -> QuickDraft) -> Unit, onFind: () -> Unit, onPasteLink: (ShareInput) -> Unit, onOpen: (Long) -> Unit,
) {
    val accent = com.hobbies.tracker.ui.theme.skinTint(d.moment.accent) // small fix (D892): the skin's primary in a new skin
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.Surface).padding(12.dp)
            .semantics { contentDescription = "Quick add draft" },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (multi) Checkbox(checked = d.selected, onCheckedChange = { v -> onChange { it.copy(selected = v) } }, enabled = enabled,
                colors = CheckboxDefaults.colors(checkedColor = accent))
            Box(Modifier.width(64.dp).height(92.dp).clip(RoundedCornerShape(12.dp)).background(C.Surface2), contentAlignment = Alignment.Center) {
                Text(d.moment.emoji, fontSize = 24.sp)
                val img = d.meta?.coverUrl ?: d.meta?.bannerUrl
                if (img != null) AsyncImage(model = img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val from = d.link?.takeIf { it.kind != LinkKind.UNSUPPORTED }?.let { "From ${it.sourceLabel}" } ?: if (d.link != null || d.malformed) "Link" else "Typed"
                    val status = when (d.lookup) {
                        LookupState.LOADING -> "looking up…"
                        LookupState.FOUND -> "info found"
                        LookupState.CHOOSE -> "tap a match"
                        LookupState.NOT_FOUND -> "no info found"
                        LookupState.OFFLINE -> "offline"
                        LookupState.NONE -> null
                    }
                    Text(listOfNotNull(from, status).joinToString(" · "), color = if (d.lookup == LookupState.FOUND) accent else C.Faint, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    if (d.lookup == LookupState.LOADING) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = accent)
                }
                OutlinedTextField(
                    value = d.title,
                    onValueChange = { t ->
                        val parsed = if (t.contains("://")) ShareLinks.parse(t) else null
                        val e = parsed?.entries?.singleOrNull()
                        if (parsed != null && e != null && (e.link != null || e.malformed)) onPasteLink(parsed) else onChange { QuickAddRules.editTitle(it, t) }
                    },
                    placeholder = { Text("Type a title or paste a link") },
                    enabled = enabled,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                d.meta?.subtitle?.takeIf { it.isNotBlank() }?.let { Text(it, color = C.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        d.note?.let { Text(it, color = C.Faint, fontSize = 12.sp) }
        // "Not this one?" and "Find info".
        if (d.choices.isNotEmpty() || d.meta != null) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Info from", color = C.Faint, fontSize = 12.sp)
                d.choices.take(6).forEach { m -> ChoiceChip(m, d.meta == m, accent) { onChange { QuickAddRules.pick(it, m) } } }
                FilterChip(selected = d.meta == null && !d.needsChoice, onClick = { onChange { QuickAddRules.pick(it, null) } }, label = { Text("No info") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent.copy(alpha = 0.2f), selectedLabelColor = accent))
            }
        }
        if (d.lookup != LookupState.LOADING && d.meta == null && d.title.isNotBlank()) {
            TextButton(onClick = onFind, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Find cover & info for \"${d.title.trim().take(40)}\"", color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Moment.entries.forEach { m ->
                FilterChip(selected = d.moment == m, onClick = { onChange { QuickAddRules.changeMoment(it, m) } }, label = { Text("${m.emoji} ${m.label}") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = m.accent.copy(alpha = 0.2f), selectedLabelColor = m.accent))
            }
        }
        if (d.moment.types.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            d.moment.types.forEach { t: MediaType ->
                FilterChip(selected = d.type == t, onClick = { onChange { QuickAddRules.changeType(it, t) } }, label = { Text(t.label) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent.copy(alpha = 0.2f), selectedLabelColor = accent))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            QuickDest.entries.forEach { p ->
                FilterChip(selected = d.dest == p, onClick = { onChange { it.copy(dest = p) } }, label = { Text(p.label) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent.copy(alpha = 0.2f), selectedLabelColor = accent))
            }
        }
        Text(QuickAddRules.placeNote(d.dest, current, d.moment), color = C.Faint, fontSize = 12.sp)
        MomentOffNote(d.moment)
        if (d.ready && (dups.isNotEmpty() || repeatOf.isNotEmpty())) DuplicateBox(d, dups, repeatOf, onChange, onOpen)
    }
}

@Composable
private fun ChoiceChip(m: MetaResult, selected: Boolean, accent: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick,
        label = { Text(QuickAddRules.choiceLabel(m), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = accent.copy(alpha = 0.2f), selectedLabelColor = accent),
    )
}

/** Possible duplicates: shown, never merged or skipped. Add stays off until the person chooses "Add anyway" or unticks it. */
@Composable
private fun DuplicateBox(d: QuickDraft, dups: List<DupHit>, repeatOf: Set<Int>, onChange: ((QuickDraft) -> QuickDraft) -> Unit, onOpen: (Long) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.Amber.copy(alpha = 0.12f)).padding(10.dp)
            .semantics { contentDescription = "Already in your library" },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(if (dups.isNotEmpty()) "Already in your library?" else "This title is in this list twice", color = C.Amber, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        dups.take(3).forEach { h ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${h.moment.emoji} ${h.title} · ${h.place.label}", color = C.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = { onOpen(h.id) }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("Open it", color = C.Amber) }
            }
        }
        if (dups.size > 3) Text("and ${dups.size - 3} more", color = C.Muted, fontSize = 12.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            // F02: the tick holds exactly these matches; when they change (late info, a sync), it clears by itself.
            Checkbox(checked = QuickAddRules.acked(d, dups, repeatOf), onCheckedChange = { v -> onChange { it.copy(dupAck = if (v) QuickAddRules.ackFor(it, dups, repeatOf) else null) } },
                colors = CheckboxDefaults.colors(checkedColor = C.Amber))
            Text("Add it anyway as a separate title", color = C.Text, fontSize = 13.sp)
        }
    }
}
