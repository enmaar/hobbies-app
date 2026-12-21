package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.generation.CardArt
import com.hobbies.tracker.generation.HeroCreator
import com.hobbies.tracker.generation.PaidImport
import com.hobbies.tracker.rpg.CompanionArt
import com.hobbies.tracker.rpg.CompanionRec
import com.hobbies.tracker.rpg.Companions
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.CrashLog
import com.hobbies.tracker.ui.AppState
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * P5-05b / P5-07b / P5-08b (D385–D387): Hero › Overview › "Painted pictures". The owner opens a paid picture pack file
 * (wardrobe looks, boss stages, companion pieces); nothing is downloaded or paid on the phone. Same gate as the hero
 * creator (C06: Hobbies Test now, the real app at release); the picture pack import is hidden in the car, at bedtime and
 * in quiet hours, the card picture import (D565, D568) only while driving.
 */
@Composable
internal fun PaidPicturesCard(st: RpgState, state: AppState, prefs: Settings, readOnly: Boolean) {
    if (!HeroCreator.enabled) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    val revision by PaidImport.revision.collectAsState()
    val pending by PaidImport.pending.collectAsState()
    val counts by produceState(emptyMap<String, Int>(), revision) { value = withContext(Dispatchers.IO) { PaidImport.counts(ctx) } }
    val importer = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val result = withContext(NonCancellable + Dispatchers.IO) {
                PaidImport.import(ctx, ctx.rpgStore.identityToken()) { ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("The file couldn't be opened.") }
            }
            busy = false
            state.toast(result.message)
        }
    }
    // D565: the painted sticker cards come in as their own pack (kept outside the save, shown in the card book).
    val cardArts by CardArt.files.collectAsState()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { CardArt.load(ctx) } }
    val cardImporter = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            val result = withContext(NonCancellable + Dispatchers.IO) {
                CardArt.import(ctx) { ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("The file couldn't be opened.") }
            }
            busy = false
            state.toast(result.message)
        }
    }
    Section("🎨 Painted pictures") {
        val w = counts["wardrobe"] ?: 0
        // D801: a title's own boss and pet count with the bosses and companions.
        val b = (counts["boss"] ?: 0) + (counts["titleboss"] ?: 0); val c = (counts["companion"] ?: 0) + (counts["titlepet"] ?: 0)
        Text(
            if (w + b + c == 0) "Import the picture packs you approved: hero looks, boss stages and companions. Nothing is paid here."
            else "Kept on this phone: $w hero looks, $b boss pictures, $c companion pictures. Each shows once it's reached." +
                (if (pending > 0) " $pending still being set up; that finishes on a later visit." else ""),
            color = C.Muted, fontSize = 13.sp,
        )
        Text(if (cardArts.isEmpty()) "Painted sticker cards: none yet. Import the card pack to see your cards painted in the card book."
            else "Painted sticker cards kept on this phone: ${cardArts.size}. Your owned cards show them in the card book.",
            color = C.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        // D568: importing card pictures is a quiet, owner-started file pick that shows nothing big: it stays available in
        // quiet hours and at bedtime; only while driving (and on a read-only hero) it is hidden.
        if (!readOnly && !com.hobbies.tracker.ui.fx.Motion.driving(prefs)) Row(modifier = Modifier.padding(top = 8.dp)) {
            SecondaryButton(if (busy) "Importing…" else "Import card pictures", { if (!busy) cardImporter.launch(arrayOf("application/zip", "application/octet-stream")) })
        }
        // D569: Hobbies Test only, a look at every imported card picture (owned or not); changes nothing.
        if (com.hobbies.tracker.BuildConfig.IS_TEST && cardArts.isNotEmpty() && !com.hobbies.tracker.ui.fx.Motion.driving(prefs)) Row(modifier = Modifier.padding(top = 8.dp)) {
            SecondaryButton("Preview all painted cards", { preview = true })
        }
        if (preview && !com.hobbies.tracker.ui.fx.Motion.driving(prefs)) CardArtPreview(cardArts) { preview = false }
        if (HeroCreator.calm(prefs) || readOnly) return@Section
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            SecondaryButton(if (busy) "Importing…" else "Import a picture pack", { if (!busy) importer.launch(arrayOf("application/zip", "application/octet-stream")) })
        }
    }
}

/**
 * The Hero screen's quiet pass (P5-08b / P5-05b): brings imported pictures into the library, attaches due looks and loads
 * the painted pieces of the companions on screen (off the main thread). Never in the car or at bedtime.
 */
@Composable
internal fun PaidPicturesPass(st: RpgState, shown: List<CompanionRec>, calm: Boolean, readOnly: Boolean) {
    val ctx = LocalContext.current
    val imported by PaidImport.revision.collectAsState()
    val cleared by CompanionArt.cleared.collectAsState()
    LaunchedEffect(imported, cleared, st.wardrobe.peak, st.wardrobe.v, st.identity.shown, shown.map { it.id to it.form }, calm) {
        if (!HeroCreator.enabled || calm || readOnly) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching { PaidImport.refresh(ctx, ctx.rpgStore.identityToken()) }.onFailure { CrashLog.error(ctx, "paid refresh", it) }
            // D801: a title's own pet is drawn on the rig it was painted for.
            runCatching { CompanionArt.ownPlans = PaidImport.ownPetPlans(ctx) }.onFailure { CrashLog.error(ctx, "pet rigs", it) }
            for (comp in shown) {
                val plan = CompanionArt.drawPlan(comp)
                // The shown form and the one before it (the evolution clip cross-fades from it).
                for (form in listOf(comp.form, comp.form - 1).filter { it >= 0 }.distinct()) {
                    val f = CompanionArt.painted(form, comp.forms)
                    val key = CompanionArt.paidKey(comp.item, f)
                    runCatching {
                        // F04: loaded again whenever the picture, the rig or the cache generation differs.
                        PaidImport.companionSheet(ctx, comp.item, plan.name, f)?.let { sh -> CompanionArt.loadPaid(key, plan, sh.file, sh.boxes, sh.sha256) }
                    }.onFailure { CrashLog.error(ctx, "paid pieces", it) }
                }
            }
        }
    }
}
