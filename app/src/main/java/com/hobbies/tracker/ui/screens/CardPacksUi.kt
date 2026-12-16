package com.hobbies.tracker.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.hobbies.tracker.rpg.CardPackFiles
import com.hobbies.tracker.rpg.CardPackStore
import com.hobbies.tracker.rpg.CardPacks
import com.hobbies.tracker.rpg.PackCatalog
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.components.SwitchRow
import com.hobbies.tracker.ui.components.TextAction
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.launch

/** P5-14b: what the Card packs page shows (one import at a time). */
private object CardPackPage {
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var done by mutableStateOf<String?>(null)
    var staged by mutableStateOf<CardPackStore.Staged?>(null)
    var drops by mutableStateOf(false)
    /** Bumped after every change, so the list of packs is read again. */
    var tick by mutableIntStateOf(0)
    /** Review B-F4: a change outlives the page (leaving or rotating never cancels it half-way), and busy always clears. */
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    fun change(work: suspend () -> Unit) {
        scope.launch { busy = true; try { work() } finally { busy = false; tick++ } }
    }
}

private fun names(l: List<String>): String = if (l.size <= 8) l.joinToString(", ") else l.take(8).joinToString(", ") + " and ${l.size - 8} more"

/**
 * P5-14b (D236–D238): Settings › Card packs. Import a pack file (checked whole before anything is kept), see what it
 * would do, install it all or nothing; switch its cards in or out of earned drops (from that moment only); remove it
 * (cards you own stay). Nothing is downloaded or uploaded: packs stay on this phone and in your own backups.
 */
fun LazyListScope.cardPackItems() {
    item(key = "cardpacks-import") {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) scope.launch {
                CardPackPage.staged?.let { CardPackFiles.discard(ctx, it) }
                CardPackPage.staged = null; CardPackPage.error = null; CardPackPage.done = null; CardPackPage.busy = true
                try {
                    val s = CardPackFiles.stage(ctx) { ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("The file couldn't be opened.") }
                    CardPackPage.staged = s; CardPackPage.drops = s.plan.dropsDefault
                } catch (e: CardPacks.Refused) {
                    CardPackPage.error = e.message
                } finally { CardPackPage.busy = false }
            }
        }
        HCard {
            CardTitle("Card packs", "Add your own card sets from a pack file (.zip). A pack never gives you cards: its cards can drop from rewards only while \"Add to drops\" is on, from that moment, and you can craft them. Cards you own always stay, also after an update or a removal.")
            PrimaryButton("Import a card pack", { picker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }, Modifier.fillMaxWidth(), enabled = !CardPackPage.busy)
            PackCatalog.problem?.let { Note(it, color = C.Amber) }
            when {
                CardPackPage.busy -> Note("Checking the pack… nothing is kept until you confirm.")
                CardPackPage.error != null -> Note(CardPackPage.error!! + " Nothing was changed.", color = C.Amber)
                CardPackPage.done != null -> Note(CardPackPage.done!!)
            }
            Note("Packs stay on this phone and in your own backups: never online and never in the app's code. No picture is downloaded.")
        }
    }
    CardPackPage.staged?.let { s ->
        item(key = "cardpacks-preview") {
            val ctx = LocalContext.current
            val scope = rememberCoroutineScope()
            val p = s.plan
            HCard {
                CardTitle(p.title, when (p.how) {
                    CardPacks.How.NEW -> "New pack, version ${p.version}"
                    CardPacks.How.UPDATE -> "Update from version ${p.from} to ${p.version}"
                    CardPacks.How.REINSTALL -> "Comes back (version ${p.version}): cards you own reconnect, nothing is given"
                })
                Note(if (p.rights != null) "Rights: ${p.rights}" else "No rights line in this pack.")
                Note("Cards: " + p.perRarity.entries.joinToString(" · ") { (r, n) -> "$n ${r.label.lowercase()}" })
                Note("Sets: " + names(p.sets))
                if (p.spoilers > 0) Note("${p.spoilers} spoiler card${if (p.spoilers == 1) "" else "s"} (names hidden until you reveal them).")
                if (p.how != CardPacks.How.NEW) {
                    if (p.added.isNotEmpty()) Note("New: " + names(p.added))
                    if (p.renamed.isNotEmpty()) Note("Renamed (you keep them): " + names(p.renamed))
                    if (p.retired.isNotEmpty()) Note("Leaving the pack (owned copies stay, shown as retired): " + names(p.retired))
                    if (p.back.isNotEmpty()) Note("Back in the pack: " + names(p.back))
                }
                SwitchRow("Add to drops", "Its cards can drop from rewards from now on (the odds of each rarity don't change). Off: craft only.", CardPackPage.drops) { CardPackPage.drops = it }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    PrimaryButton(if (p.how == CardPacks.How.UPDATE) "Update" else "Install", {
                        val app = ctx.applicationContext
                        CardPackPage.change {
                            val why = CardPackFiles.install(app, s, CardPackPage.drops)
                            CardPackPage.staged = null
                            if (why == null) CardPackPage.done = "${p.title} is installed." else CardPackPage.error = why
                        }
                    }, Modifier.weight(1f), enabled = !CardPackPage.busy)
                    SecondaryButton("Cancel", { CardPackFiles.discard(ctx, s); CardPackPage.staged = null }, Modifier.weight(1f), enabled = !CardPackPage.busy)
                }
            }
        }
    }
    item(key = "cardpacks-list") {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        @Suppress("UNUSED_VARIABLE") val t = CardPackPage.tick
        var confirm by remember { mutableStateOf<CardPacks.Pack?>(null) }
        val packs = PackCatalog.registry.packs.sortedWith(compareBy({ !it.installed }, { it.title.lowercase() }))
        if (packs.isEmpty()) return@item
        packs.forEach { p ->
            HCard {
                val cur = p.cards.count { !it.retired }
                CardTitle(p.title, if (p.installed) "Version ${p.version} · $cur cards" else "Removed · cards you own stay in your card book")
                if (p.installed) {
                    SwitchRow("Add to drops", "From the moment you switch; earlier rewards never change.", p.drops, enabled = !CardPackPage.busy) { on ->
                        val app = ctx.applicationContext
                        CardPackPage.change {
                            val why = CardPackFiles.setDrops(app, p.ns, on)
                            if (why != null) CardPackPage.error = why
                        }
                    }
                    TextAction("Remove pack", { confirm = p }, enabled = !CardPackPage.busy, danger = true)
                }
            }
        }
        confirm?.let { p ->
            AlertDialog(
                onDismissRequest = { confirm = null },
                title = { Text("Remove ${p.title}?") },
                text = { Text("Its cards stop dropping and leave the card book, except the ones you own: those stay, with their history and pictures. You can import the pack again later.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirm = null
                        val app = ctx.applicationContext
                        CardPackPage.change {
                            val why = CardPackFiles.remove(app, p.ns)
                            if (why == null) CardPackPage.done = "${p.title} was removed. Your cards stay." else CardPackPage.error = why
                        }
                    }) { Text("Remove") }
                },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("Keep") } },
            )
        }
    }
}
