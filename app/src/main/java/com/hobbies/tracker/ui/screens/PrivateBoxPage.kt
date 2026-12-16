package com.hobbies.tracker.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.backup.Backups
import com.hobbies.tracker.backup.BoxRestore
import com.hobbies.tracker.privatebox.BoxContents
import com.hobbies.tracker.privatebox.BoxEngine
import com.hobbies.tracker.privatebox.BoxResult
import com.hobbies.tracker.privatebox.PrivateBox
import com.hobbies.tracker.privatebox.PrivateRecord
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.Field
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * P4-12b (D159) Private box (test), Hobbies Test only (Settings › Backup & recovery › Private box). Switches the box on
 * with a recovery code, adds fake private records (synthetic marker text only), and walks the whole recovery chain:
 * back up, simulate a new phone, restore with the code, check the code, make a new code, empty the box. The screen is
 * FLAG_SECURE (no screenshots, no recents thumbnail) while open. The real app refuses the route.
 */
object PrivateBoxLabState {
    var status by mutableStateOf<BoxEngine.Status?>(null)
    var message by mutableStateOf<String?>(null)
    var refresh by mutableIntStateOf(0)
    /** A new key waiting for its code to be typed back (setup or rotation); only in memory. */
    var pending by mutableStateOf<BoxEngine.NewKey?>(null)
    var rotating by mutableStateOf(false)
    /** An earlier box exists (a local backup points to one, or the folder has a copy): restore it before a new box. */
    var earlier by mutableStateOf(false)
    /** The owner chose "Start a new box anyway" for the pending setup. */
    var startNew by mutableStateOf(false)
    /** The last restore said BOX-E44 or BOX-E47 (another box): offer "Restore the older copy" (the owner's explicit choice). */
    var olderOffer by mutableStateOf(false)
    /** The two group positions (0-based) the owner must type back. */
    var ask by mutableStateOf(listOf(1, 6))
}

private fun Context.activity(): Activity? = when (this) { is Activity -> this; is ContextWrapper -> baseContext.activity(); else -> null }

/** P4-12b: five synthetic records (marker text only; never real data). */
suspend fun addFakeRecords(c: Context, n: Int = 5): BoxResult {
    val e = PrivateBox.engine(c)
    var last = BoxResult.ok("")
    repeat(n) { i ->
        val now = System.currentTimeMillis()
        last = e.putRecord(PrivateRecord(BoxContents.newRecordId(), "test.marker", now, now, false, "{\"marker\":\"P412B-SYNTHETIC-${now}-$i\"}"))
    }
    return if (last.ok) BoxResult.ok("Added $n fake private records.") else last
}

fun LazyListScope.privateBoxItems() {
    if (!BuildConfig.IS_TEST) return
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        DisposableEffect(Unit) {
            val w = ctx.activity()?.window
            w?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
        }
        LaunchedEffect(PrivateBoxLabState.refresh) {
            PrivateBoxLabState.status = withContext(Dispatchers.IO) {
                if (PrivateBox.isOn(ctx)) PrivateBox.guarded(ctx, null) { PrivateBox.engine(ctx).status() } else null
            }
            PrivateBoxLabState.earlier = PrivateBoxLabState.status == null && runCatching { BoxRestore.hasEarlierCopy(ctx) }.getOrDefault(false)
        }
        fun act(block: suspend () -> BoxResult?) {
            scope.launch {
                val r = withContext(Dispatchers.IO) { PrivateBox.guarded(ctx, BoxResult.fail("BOX-E99")) { block() } }
                PrivateBoxLabState.message = r?.message
                PrivateBoxLabState.olderOffer = r?.code == "BOX-E44" || r?.code == "BOX-E47"
                PrivateBoxLabState.refresh++
            }
        }
        val st = PrivateBoxLabState.status
        HCard {
            CardTitle("Private box (P4-12b)", "Hobbies Test only. Fake records only. Encrypted copies go next to your test backups.")
            Note(
                if (st == null) "Off: no box, no key, no file on this phone."
                else "On · ${st.records} records · ${st.claims} claims · backup run ${st.run}" +
                    (if (st.oldKeys > 0) " · ${st.oldKeys} older key(s) kept for older copies" else "") +
                    (if (!st.keyReadable) " · this phone can't open its key: type your code in Check my code" else ""),
                color = C.Text,
            )
            st?.notice?.let { Note(it, color = C.Amber) }
            if (st?.blocked == true) Note(com.hobbies.tracker.privatebox.BoxMessages.text("BOX-E40"), color = C.Amber)
            st?.copyError?.let { Note("Last copy failed: " + com.hobbies.tracker.privatebox.BoxMessages.text(it), color = C.Amber) }
            PrivateBoxLabState.message?.let { Note(it, color = C.Muted) }
        }
    }
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val n = PrivateBoxLabState.pending
        if (n != null) {
            var typedA by androidx.compose.runtime.remember(n) { mutableStateOf("") }
            var typedB by androidx.compose.runtime.remember(n) { mutableStateOf("") }
            val (a, b) = PrivateBoxLabState.ask
            HCard {
                CardTitle(if (PrivateBoxLabState.rotating) "Your NEW recovery code" else "Your recovery code", "Write it down or save it in a password manager. It is shown only now.")
                Text(n.formatted, color = C.Text, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Note("If you lose this phone AND this code, nobody can open the private box. Your game save is not affected.", color = C.Amber)
                Field(typedA, { typedA = it }, "Type group ${a + 1}")
                Field(typedB, { typedB = it }, "Type group ${b + 1}")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    PrimaryButton("Confirm", {
                        scope.launch {
                            val typed = mapOf(a to typedA, b to typedB)
                            val r = withContext(Dispatchers.IO) {
                                PrivateBox.guarded(ctx, BoxResult.fail("BOX-E99")) {
                                    if (PrivateBoxLabState.rotating) PrivateBox.engine(ctx).finishRotation(n, typed, Backups.chosenFolder(ctx), true)
                                    else PrivateBox.engine(ctx).finishSetup(n, typed, BoxRestore.hasEarlierCopy(ctx), PrivateBoxLabState.startNew)
                                }
                            }
                            PrivateBoxLabState.message = r.message
                            if (r.ok) { PrivateBoxLabState.pending = null; PrivateBoxLabState.rotating = false }
                            PrivateBoxLabState.refresh++
                        }
                    }, Modifier.weight(1f))
                    SecondaryButton("Cancel", { PrivateBoxLabState.pending = null; PrivateBoxLabState.rotating = false }, Modifier.weight(1f))
                }
            }
        }
    }
    item {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        var code by androidx.compose.runtime.remember { mutableStateOf("") }
        fun act(block: suspend () -> BoxResult?) {
            scope.launch {
                val r = withContext(Dispatchers.IO) { PrivateBox.guarded(ctx, BoxResult.fail("BOX-E99")) { block() } }
                PrivateBoxLabState.message = r?.message
                PrivateBoxLabState.olderOffer = r?.code == "BOX-E44" || r?.code == "BOX-E47"
                PrivateBoxLabState.refresh++
            }
        }
        fun newAsk() { val g = (0 until 8).shuffled().take(2).sorted(); PrivateBoxLabState.ask = g }
        val on = PrivateBoxLabState.status != null
        HCard {
            if (!on) {
                if (PrivateBoxLabState.earlier) {
                    Note("A private box copy already exists (in a backup on this phone or in your backup folder). Restore it below with your recovery code.", color = C.Amber)
                    SecondaryButton("Start a new box anyway", { newAsk(); PrivateBoxLabState.rotating = false; PrivateBoxLabState.startNew = true; PrivateBoxLabState.pending = PrivateBox.engine(ctx).beginSetup() })
                } else PrimaryButton("Switch on the private box", { newAsk(); PrivateBoxLabState.rotating = false; PrivateBoxLabState.startNew = false; PrivateBoxLabState.pending = PrivateBox.engine(ctx).beginSetup() })
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    PrimaryButton("Add 5 fake records", { act { addFakeRecords(ctx) } }, Modifier.weight(1f))
                    SecondaryButton("Back up now", { act { Backups.backupNow(ctx).fold({ BoxResult.ok("Backup made.") }, { BoxResult(false, "BOX-E99", "The backup didn't work: ${Backups.friendly(it)}") }) } }, Modifier.weight(1f))
                }
                SecondaryButton("Make a new recovery code", {
                    scope.launch {
                        val id = withContext(Dispatchers.IO) { PrivateBox.engine(ctx).status().boxId }
                        if (id != null) { newAsk(); PrivateBoxLabState.rotating = true; PrivateBoxLabState.pending = PrivateBox.engine(ctx).beginRotation(id) }
                    }
                })
            }
            Field(code, { code = it }, "Recovery code", secret = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                if (on) SecondaryButton("Check my code", { act { PrivateBox.engine(ctx).checkCode(code) } }, Modifier.weight(1f))
                SecondaryButton("Restore private box", { act { BoxRestore.restoreLatest(ctx, code) } }, Modifier.weight(1f))
            }
            if (PrivateBoxLabState.olderOffer) SecondaryButton("Restore the older copy", { act { BoxRestore.restoreLatest(ctx, code, allowOlderKey = true) } })
            if (on) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                SecondaryButton("Empty the box", { act { PrivateBox.engine(ctx).empty() } }, Modifier.weight(1f))
                SecondaryButton("Simulate a new phone", { act { if (PrivateBox.simulateNewPhone(ctx)) BoxResult.ok("This phone now has no box and no key (the test backup folder stays).") else BoxResult.fail("BOX-E99") } }, Modifier.weight(1f))
            }
        }
    }
}
