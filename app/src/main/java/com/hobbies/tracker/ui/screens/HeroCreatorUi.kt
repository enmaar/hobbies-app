package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.rpg.HeroArt
import com.hobbies.tracker.rpg.HeroArtAssets
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityPicture
import com.hobbies.tracker.rpg.IdentitySpec
import com.hobbies.tracker.rpg.IdentityVersion
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.RpgStore.IdentityResult
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.components.fieldColors
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Dim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * P5-04a (D191–D195): Hero › Overview › "Your hero" and the creator. Hobbies Test only (C06: mock pictures; the real app
 * shows nothing until P5-04b). Hidden in the car, at bedtime and in quiet hours (design §3.1); never a notification.
 * Layout D195 (owner 2026-12-15): B, the scene first with the steps in a bottom sheet, plus C's "Earlier heroes" row on the
 * last step. Making, choosing or showing a hero pays nothing and changes no number, class or look.
 */
@Composable
internal fun YourHeroCard(st: RpgState, state: AppState, prefs: Settings, readOnly: Boolean) {
    if (!HeroCreator.enabled) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }
    val anchor by produceState<com.hobbies.tracker.rpg.IdentityAnchorFile?>(null, st.identity) {
        value = withContext(Dispatchers.IO) {
            // Adds pictures that became READY later to the anchor (best effort; every change already wrote it), then reads it.
            if (!st.identity.empty) HeroCreator.keepAnchor(ctx)
            HeroCreator.anchor(ctx)
        }
    }
    // Closeout F03: approved versions of this hero that an older restored save lacks.
    val newer = anchor?.let { Identity.recoverable(st, it.hero(st.identity.id)).size } ?: 0
    val calm = HeroCreator.calm(prefs)
    val importer = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val why = withContext(NonCancellable + Dispatchers.IO) {
                HeroCreator.importPack(ctx, ctx.rpgStore.identityToken()) { ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("The file couldn't be opened.") }
            }
            state.toast(why ?: "Hero pictures imported. Tap Continue to check them and use your hero.")
        }
    }
    val id = st.identity
    val shown = Identity.shown(id)
    val draft = Identity.open(id)
    Section("🧑‍🎨 Your hero") {
        Text(
            when {
                shown != null -> "Showing your own hero (version ${shown.v}). Your class, gear and numbers are unchanged."
                draft != null -> "Your new hero is in progress. Your class look stays until you approve one."
                Identity.active(id) != null -> "Showing your class look. Your own hero is kept under Earlier heroes."
                else -> "Make a hero of your own: describe them, pick a personality, then choose a picture. Your class look stays until you approve one."
            },
            color = C.Muted, fontSize = 13.sp,
        )
        id.otherOnline?.let { Text("Your online profile had a different hero. This phone's hero was kept.", color = C.Amber, fontSize = 12.sp) }
        if (calm) { Text("The hero creator opens outside quiet hours and the car.", color = C.Faint, fontSize = 12.sp); return@Section }
        if (readOnly) return@Section
        val a = anchor
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            if (id.empty && a?.lastApproved() != null) {
                // Design-check F2 (AC 2b): a save from before the hero was restored; the same hero comes back, nothing is made again.
                PrimaryButton("Bring back your hero", {
                    scope.launch {
                        val r = withContext(NonCancellable + Dispatchers.IO) { HeroCreator.bringBack(ctx, ctx.rpgStore.identityToken()) }
                        HeroCreator.words(r)?.let { state.toast(it) } ?: state.toast("Your hero is back.")
                    }
                })
                SecondaryButton("Make a new hero", { confirmNew = true })
            } else if (draft == null || !Identity.stale(st, draft.v, a?.hero(id.id)))
                PrimaryButton(if (draft != null) "Continue" else if (id.empty) "Create your hero" else "Change your hero", { open = true })
            // P5-04b: the pictures from the owner's lab run arrive as a hero pack file (nothing is downloaded or paid here).
            if (draft == null && !(id.empty && a?.lastApproved() != null)) SecondaryButton("Import hero pictures", { importer.launch(arrayOf("application/zip", "application/octet-stream")) })
            if (newer > 0) SecondaryButton("Bring back newer versions ($newer)", {
                scope.launch {
                    val r = withContext(NonCancellable + Dispatchers.IO) { HeroCreator.recover(ctx, ctx.rpgStore.identityToken()) }
                    HeroCreator.words(r)?.let { state.toast(it) } ?: state.toast("Your newer hero versions are back.")
                }
            })
        }
        // Review A-F3: a new hero id ends "Bring back" for the earlier one, so it is asked once more.
        if (confirmNew && id.empty && a?.lastApproved() != null) {
            Text("A new hero gets a new name tag. Your earlier hero stays kept on this phone, but this save will use the new one.", color = C.Amber, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextAction("Yes, make a new hero", { confirmNew = false; open = true }, danger = true)
                TextAction("Keep my earlier hero", { confirmNew = false })
            }
        }
    }
    if (open) HeroCreatorDialog(state, prefs) { open = false }
}

@Composable
private fun HeroCreatorDialog(state: AppState, prefs: Settings, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by ctx.rpgStore.state.collectAsState()
    // The save the creator was opened on: a restore or an online replacement in between voids every change.
    val token = remember { ctx.rpgStore.identityToken() }
    var busy by remember { mutableStateOf(false) }
    var step by remember { mutableIntStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    // Night or the car starting while it is open closes it (design §3.1).
    if (HeroCreator.calm(prefs)) { LaunchedEffect(Unit) { onClose() }; return }
    fun act(block: suspend () -> IdentityResult, done: String? = null, ok: () -> Unit = {}) {
        if (busy) return
        busy = true
        scope.launch {
            val r = withContext(NonCancellable + Dispatchers.IO) { block() }
            note = HeroCreator.words(r) ?: done
            busy = false
            // Review A-F4: the next step only after the words were really saved.
            if (r == IdentityResult.SAVED || r == IdentityResult.UNCHANGED) ok()
        }
    }
    val id = st.identity
    val ver: IdentityVersion? = Identity.open(id)
    LaunchedEffect(Unit) {
        // Opening the creator starts a draft only when none is open and no hero exists yet (a new version is the owner's tap).
        if (Identity.open(st.identity) == null && st.identity.empty) act({ HeroCreator.start(ctx, token) })
        else Identity.open(st.identity)?.let { v -> withContext(Dispatchers.IO) { HeroCreator.pump(ctx, token, v.v) } }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = C.Bg, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                CreatorScene(ver, id.let { Identity.shown(it) })
                Surface(color = C.Surface, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), modifier = Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            listOf("1 Describe", "2 Personality", "3 Preview").forEachIndexed { i, t -> StepChip(t, step == i) { step = i } }
                        }
                        note?.let { Text(it, color = C.Amber, fontSize = 13.sp) }
                        when {
                            ver == null && step < 2 -> Text("No hero draft is open. Use \"New\" under Earlier heroes on step 3 to start one.", color = C.Muted, fontSize = 13.sp)
                            step == 0 -> DescribeStep(ver!!, busy) { d, spec -> act({ HeroCreator.edit(ctx, token, ver.v, d, ver.personality, ver.relationship, spec) }, "Saved.") { step = 1 } }
                            step == 1 -> PersonalityStep(ver!!, busy) { p, r -> act({ HeroCreator.edit(ctx, token, ver.v, ver.description, p, r, null) }, "Saved.") { step = 2 } }
                            else -> PreviewStep(st, ver, busy,
                                make = { v -> act({ HeroCreator.makeCandidates(ctx, token, v) }) },
                                choose = { v, a -> act({ HeroCreator.choose(ctx, token, v, a) }) },
                                sheetAgain = { v -> act({ HeroCreator.sheetAgain(ctx, token, v) }) },
                                approve = { v -> act({ HeroCreator.approve(ctx, token, v) }, "Your hero is approved and shown.") },
                                show = { v -> act({ HeroCreator.show(ctx, token, v) }, if (v == null) "Showing your class look." else "Showing hero version $v.") },
                                new = { act({ HeroCreator.start(ctx, token) }) { step = 0 } },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (ver != null) TextAction("Cancel draft", { act({ HeroCreator.cancel(ctx, token, ver.v) }, "Draft cancelled. Nothing else changed.") }, enabled = !busy, danger = true)
                            TextAction("Close", onClose)
                        }
                    }
                }
            }
        }
    }
}

/** D195 B: the scene first: the Hero world's sky with the hero being made (the chosen or shown figure, else the class look). */
@Composable
private fun CreatorScene(ver: IdentityVersion?, shown: IdentityVersion?) {
    val ctx = LocalContext.current
    val bg by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { HeroArtAssets.get(ctx).background(HeroArt.currentSky())?.asImageBitmap() }.getOrNull() }
    }
    val pic: IdentityPicture? = ver?.let { v -> v.candidates.lastOrNull { it.assetId == v.chosen } } ?: shown?.let { Identity.picture(it, "scene") }
    Box(Modifier.fillMaxWidth().aspectRatio(720f / 400f).background(Color(0xFF1B1430))) {
        bg?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.align(Alignment.BottomStart).padding(start = 40.dp, bottom = 12.dp)) {
            if (pic != null) IdentityImage(pic, "your hero", Modifier.size(140.dp))
            else Text("Your class look", color = C.Text, fontSize = 13.sp, modifier = Modifier.background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(8.dp))
        }
    }
}

@Composable
private fun StepChip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = Dim.touch).semantics { selected = on }
            .background(if (on) C.Violet else C.Surface2, RoundedCornerShape(16.dp))
            .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (on) C.Bg else C.Text, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun Choice(options: List<String>, value: String, onPick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> StepChip(o, value == o) { onPick(if (value == o) "" else o) } }
    }
}

@Composable
private fun DescribeStep(ver: IdentityVersion, busy: Boolean, onNext: (String, IdentitySpec) -> Unit) {
    val editable = ver.state == Identity.DRAFT
    var text by remember(ver.v) { mutableStateOf(ver.description) }
    var build by remember(ver.v) { mutableStateOf(ver.spec.build) }
    var colours by remember(ver.v) { mutableStateOf(ver.spec.colours) }
    Text("Describe your hero in your own words: build, face, hair, clothes and colours. An adult, original hero (no real people or known characters).", color = C.Muted, fontSize = 13.sp)
    OutlinedTextField(text, { if (editable) text = it.take(Identity.MAX_DESCRIPTION) }, label = { Text("Your hero") }, minLines = 3, enabled = editable,
        colors = fieldColors(), modifier = Modifier.fillMaxWidth())
    Text("${text.length} / ${Identity.MAX_DESCRIPTION}", color = C.Faint, fontSize = 11.sp)
    Text("Build (optional)", color = C.Text, fontSize = 13.sp); Choice(listOf("slim", "athletic", "sturdy"), build) { if (editable) build = it }
    Text("Colours (optional)", color = C.Text, fontSize = 13.sp); Choice(listOf("warm", "cool", "earthy"), colours) { if (editable) colours = it }
    val problem = Identity.problem(text, ver.personality, ver.relationship)
    if (problem != null && text.isNotEmpty()) Text(problem, color = C.Amber, fontSize = 12.sp)
    if (editable) PrimaryButton("Next", { onNext(text, ver.spec.copy(build = build, colours = colours)) }, enabled = !busy && problem == null)
    else Text("A picture was chosen, so these words are fixed for this version. Start a new version to change them.", color = C.Faint, fontSize = 12.sp)
}

@Composable
private fun PersonalityStep(ver: IdentityVersion, busy: Boolean, onNext: (String, String) -> Unit) {
    val editable = ver.state == Identity.DRAFT
    var temper by remember(ver.v) { mutableStateOf(ver.personality) }
    var role by remember(ver.v) { mutableStateOf(ver.relationship) }
    Text("How is your hero, and who are they to you? This only shapes words later; it changes no numbers and never leaves for picture making.", color = C.Muted, fontSize = 13.sp)
    Text("Temperament", color = C.Text, fontSize = 13.sp); Choice(Identity.TEMPERAMENTS, temper) { if (editable) temper = it }
    Text("Toward you", color = C.Text, fontSize = 13.sp); Choice(Identity.ROLES, role) { if (editable) role = it }
    OutlinedTextField(role, { if (editable) role = it.take(Identity.MAX_LINE) }, label = { Text("Or in your own words") }, singleLine = true, enabled = editable,
        colors = fieldColors(), modifier = Modifier.fillMaxWidth())
    val problem = Identity.problem(ver.description.ifEmpty { "x" }, temper, role)
    if (problem != null) Text(problem, color = C.Amber, fontSize = 12.sp)
    if (editable) PrimaryButton("Next", { onNext(temper, role) }, enabled = !busy && problem == null)
}

@Composable
private fun PreviewStep(
    st: RpgState, ver: IdentityVersion?, busy: Boolean,
    make: (Int) -> Unit, choose: (Int, String) -> Unit, sheetAgain: (Int) -> Unit, approve: (Int) -> Unit, show: (Int?) -> Unit, new: () -> Unit,
) {
    if (ver != null) {
        val roundPics = ver.candidates.filter { it.round == ver.round }
        when {
            Identity.problem(ver.description, ver.personality, ver.relationship) != null -> Text("Describe your hero first (step 1).", color = C.Muted, fontSize = 13.sp)
            ver.round == 0 -> {
                Text("Make ${Identity.CANDIDATES} pictures to choose from. (Hobbies Test: practice pictures, nothing is paid.)", color = C.Muted, fontSize = 13.sp)
                PrimaryButton("Make pictures", { make(ver.v) }, enabled = !busy)
            }
            else -> {
                Text(if (ver.route == Identity.PACK_ROUTE) "The look you picked (from your imported hero pictures)." else if (roundPics.size < Identity.CANDIDATES) "Your pictures are on their way (${roundPics.size} of ${Identity.CANDIDATES})." else "Pick the one that looks most like your hero.", color = C.Muted, fontSize = 13.sp)
                var pick by remember(ver.v, ver.round) { mutableStateOf(ver.chosen) }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    roundPics.sortedBy { it.slot }.forEachIndexed { i, p ->
                        IdentityImage(p, "your hero, candidate ${i + 1}", Modifier.size(96.dp), selected = pick == p.assetId) { if (ver.state == Identity.DRAFT || ver.state == Identity.CHOSEN) pick = p.assetId }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val p = pick
                    if (p != null && p != ver.chosen) PrimaryButton("Choose this one", { choose(ver.v, p) }, enabled = !busy)
                    if (ver.state == Identity.DRAFT && ver.round < Identity.MAX_ROUNDS) SecondaryButton("Try again (${Identity.MAX_ROUNDS - ver.round} left)", { make(ver.v) }, enabled = !busy)
                }
            }
        }
        if (ver.state == Identity.CHOSEN) {
            val sheet = ver.sheet.filter { it.round == ver.sheetRound }
            Text("Reference sheet: ${sheet.size} of ${Identity.SHEET.size} pictures. Check that they all show the same person.", color = C.Text, fontSize = 13.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Identity.SHEET.forEach { s -> sheet.lastOrNull { it.slot == s }?.let { IdentityImage(it, "your hero, $s view", Modifier.size(72.dp)) } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Use this hero", { approve(ver.v) }, enabled = !busy && Identity.sheetComplete(ver))
                if (ver.sheetRound < Identity.MAX_SHEET_ROUNDS && ver.route != Identity.PACK_ROUTE) SecondaryButton("Make the sheet again", { sheetAgain(ver.v) }, enabled = !busy)
            }
        }
    }
    // D195 (C's row): earlier heroes: the class look, every approved version, and New.
    Text("Earlier heroes", color = C.Text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StepChip("${st.cls?.emoji ?: "🧍"} Class look", st.identity.shown == null) { if (!busy) show(null) }
        st.identity.versions.filter { it.state == Identity.APPROVED }.forEach { v -> StepChip("Hero v${v.v}", st.identity.shown == v.v) { if (!busy) show(v.v) } }
        if (Identity.open(st.identity) == null) StepChip("＋ New", false) { if (!busy) new() }
    }
}

@Composable
private fun IdentityImage(p: IdentityPicture, label: String, modifier: Modifier, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    // P7-09d (PERF-12): thumbnails (72-140 dp) are decoded small, never as the full painting.
    val maxPx = with(androidx.compose.ui.platform.LocalDensity.current) { 140.dp.roundToPx() }
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, p.sha256, p.assetId, maxPx) {
        value = withContext(Dispatchers.IO) { HeroCreator.bitmap(ctx, p, maxSide = maxPx)?.asImageBitmap() }
    }
    var m = modifier.widthIn(min = Dim.touch).heightIn(min = Dim.touch).background(C.Surface2, RoundedCornerShape(12.dp))
    if (selected) m = m.border(3.dp, C.Violet, RoundedCornerShape(12.dp))
    if (onClick != null) m = m.clickable(role = Role.RadioButton, onClick = onClick)
    Box(m.semantics { contentDescription = label; this.selected = selected }, contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(4.dp))
        else Text("…", color = C.Faint)
    }
}
