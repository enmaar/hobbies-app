package com.hobbies.tracker.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Settings
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.dp
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.Rarity
import com.hobbies.tracker.rpg.RevealSteps
import com.hobbies.tracker.rpg.RewardVault
import com.hobbies.tracker.rpg.Vault
import com.hobbies.tracker.rpg.VaultEntry
import com.hobbies.tracker.story.Cinematic
import com.hobbies.tracker.story.Cinematic.Bubble
import com.hobbies.tracker.story.Cinematic.Cam
import com.hobbies.tracker.story.Cinematic.Enter
import com.hobbies.tracker.story.Cinematic.Fx
import com.hobbies.tracker.story.Cinematic.Shot
import com.hobbies.tracker.story.ReaderList
import com.hobbies.tracker.ui.components.CardTitle
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.fx.CelebrationStyle
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * P6-02 / P6-03 proof (Hobbies Test only, design `master-kit/reports/P6-02_P6-03_design.md`): a showcase page under
 * Settings › About › Cinematic proof with
 *  - the local cinematic scene player (pan/zoom, fades, flash and impact, particles, light rays, tilt-shift, letterbox,
 *    typed captions and speech bubbles drawn as app text, Skip always, still panels when motion is off),
 *  - the step-up vault reveal with an anticipation build-up (D252 option B look), using the real [Vault] rules on an
 *    in-memory vault (D254: revealed when Full first shows; leaving earlier keeps it ready),
 *  - the reader layouts (novel page and vertical manga with a "picture on its way" frame) behind the spoiler rails.
 * Everything uses pictures already in the Hobbies Test (the P4-10 lab set) and a made-up scene. Nothing is saved,
 * synced, paid or sent; no reward, ID or save format is touched. The real app never shows this page.
 */
object CinematicProof {
    val allowed: Boolean get() = BuildConfig.IS_TEST

    const val DIR = "lab/p4-10/"

    /** The situation the proof plays in. AUTO = the phone's real one (night, car, Remove animations, Motion setting). */
    enum class Situation(val label: String) { AUTO("Real situation"), DAY("Daytime"), CAR("In the car"), BEDTIME("Bedtime") }

    /** What a presentation does right now. */
    enum class Show { FULL, STILL, WAIT }

    /**
     * Pure: how a scene or a reveal shows. Car and bedtime always wait (D187/D188). AUTO follows the app's own
     * celebration rule ([real]); DAY ignores only the clock (for daytime-looking recordings): real driving still waits,
     * and Android's "Remove animations" ([systemOff]) or the app's Motion setting below Full ([motionFull] false) still
     * give still panels (review F2/F5). The proof's Still choice ([stillChosen]) can only make it calmer.
     */
    fun show(situation: Situation, real: CelebrationStyle, systemOff: Boolean, stillChosen: Boolean, driving: Boolean = false, motionFull: Boolean = true): Show = when (situation) {
        Situation.CAR, Situation.BEDTIME -> Show.WAIT
        Situation.AUTO -> when (real) {
            CelebrationStyle.WAIT -> Show.WAIT
            CelebrationStyle.QUIET -> Show.STILL
            CelebrationStyle.FULL -> if (stillChosen) Show.STILL else Show.FULL
        }
        Situation.DAY -> if (driving) Show.WAIT else if (systemOff || stillChosen || !motionFull) Show.STILL else Show.FULL
    }

    // ------------------------------------------------------------------ in-memory choices (the page's chips)
    var situation by mutableStateOf(Situation.AUTO)
    var stillChosen by mutableStateOf(false)
    /** Which full-screen view is open: "scene", "reveal", "novel", "manga" or null. */
    var open by mutableStateOf<String?>(null)
    /**
     * A button press sent to the open view by the Hobbies Test hooks (reliable instead of screen taps, D32):
     * "next" (next shot / next level), "skip", "all" (reveal all), "later". The view takes it and clears it.
     */
    var command by mutableStateOf<String?>(null)
    /** Set by the page each time it opens a view: what that view does (FULL or STILL). */
    var openShow by mutableStateOf(Show.FULL)
    /** The step a reveal starts at (Secret/Hint/Preview), as in [Vault]. */
    var startLevel by mutableIntStateOf(Vault.HINT)
    var vault by mutableStateOf(freshVault(Vault.HINT))

    // ------------------------------------------------------------------ what happened (Hobbies Test hooks)
    @Volatile var frames: Long = 0
    @Volatile var plays: Int = 0
    @Volatile var ends: Int = 0
    @Volatile var skips: Int = 0
    @Volatile var shot: Int = -1
    @Volatile var lastStill: Boolean = false
    @Volatile var waits: Int = 0
    @Volatile var revealOpens: Int = 0
    @Volatile var levelShown: Int = 0
    @Volatile var laters: Int = 0
    @Volatile var fullShown: Int = 0
    @Volatile var mangaPanels: Int = 0
    @Volatile var missingShown: Int = 0
    @Volatile var novelShown: Int = 0
    @Volatile var sounds: Int = 0
    @Volatile var lastAlt: String = ""
    /** Manga panels whose missing-art frame has been on screen (counted once per panel per opening, review F5). */
    val missingSeen: MutableSet<Int> = java.util.Collections.synchronizedSet(mutableSetOf())

    const val ENTRY_ID = "vault:proof:dawnlight"
    const val REWARD_ID = "proof:dawnlight"
    const val REWARD_PICTURE = "rich-equip-tier-max"

    fun freshVault(level: Int, state: String = Vault.READY) = Vault.put(RewardVault(Vault.VERSION), VaultEntry(
        ENTRY_ID, REWARD_ID, "kill", 0L, state, level, "Dawnlight Wraps", "Legendary hand wraps from the Lantern Warden.",
        Rarity.LEGENDARY.name, big = true,
    ))

    val entry: VaultEntry get() = vault.entries.first { it.id == ENTRY_ID }

    fun resetVault() { vault = freshVault(startLevel) }
    fun revoke() { vault = Vault.revoke(vault, setOf(REWARD_ID)) }

    /** The proof's own scene: a made-up realm (P5-01 synthetic world: the Lantern Road), pictures from the P4-10 lab. */
    val scene = Cinematic.Script("proof:lantern-road", listOf(
        Shot("rich-region-back", 5200, Cam(0.30f, 0.55f, 1.0f), Cam(0.64f, 0.50f, 1.12f), Enter.CUT, Fx.PETALS,
            caption = "Every morning the road climbed a little higher.", layer = "rich-region-mid", rays = true, tilt = true,
            title = "The Lantern Road", alt = "A valley at dawn, blossom trees and a temple on the hills."),
        Shot("rich-boss-1-pristine", 4600, Cam(0.50f, 0.88f, 1.35f), Cam(0.52f, 0.32f, 1.05f), Enter.FADE, Fx.EMBERS,
            caption = "At the top of the stairs, the Lantern Warden was waiting.", glow = 0.80f to 0.11f,
            alt = "A tall stone guardian holding a lantern staff."),
        Shot("rich-manga-panel", 4600, Cam(0.32f, 0.50f, 1.0f), Cam(0.38f, 0.45f, 1.22f), Enter.FADE, Fx.RAIN,
            bubble = Bubble("Hero", "You've guarded this road long enough.", 0.5f, 0.24f),
            alt = "The hero in the rain, fists raised."),
        Shot("rich-id-card", 3000, Cam(0.62f, 0.40f, 1.32f), Cam(0.56f, 0.42f, 1.04f), Enter.IMPACT, Fx.SPARKS,
            caption = "One strike. A thousand mornings of practice.", speedLines = true, alt = "The hero strikes."),
        Shot("rich-boss-2-damaged", 1800, Cam(0.50f, 0.40f, 1.20f), Cam(0.50f, 0.42f, 1.32f), Enter.FLASH, Fx.EMBERS,
            alt = "The guardian cracks."),
        Shot("rich-boss-3-critical", 1800, Cam(0.48f, 0.38f, 1.25f), Cam(0.50f, 0.40f, 1.40f), Enter.FLASH, Fx.SPARKS,
            speedLines = true, alt = "The guardian staggers."),
        Shot("rich-boss-4-defeated", 5000, Cam(0.50f, 0.48f, 1.30f), Cam(0.50f, 0.55f, 1.0f), Enter.FADE, Fx.PETALS,
            bubble = Bubble("Lantern Warden", "Then walk on, keeper of small hours.", 0.5f, 0.22f), rays = true,
            glow = 0.80f to 0.10f, alt = "The guardian kneels, its lantern dim."),
        Shot("rich-equip-tier-max", 4400, Cam(0.50f, 0.28f, 1.25f), Cam(0.50f, 0.45f, 1.0f), Enter.FLASH, Fx.FIREFLIES,
            caption = "New: Dawnlight Wraps.", rays = true, title = "The road is open", glow = 0.50f to 0.08f,
            alt = "The hero in shining robes."),
    ))

    /** The same scene's chapter list: three open chapters, two locked (counted only, never named). */
    const val LOCKED_MARK = "PROOF-LOCKED-TITLE"
    val chapters = listOf(
        ReaderList.Chapter("c1", 1, "The valley at dawn", true),
        ReaderList.Chapter("c2", 2, "Rain on the training yard", true),
        ReaderList.Chapter("c3", 3, "The Lantern Road", true),
        ReaderList.Chapter("c4", 4, "$LOCKED_MARK four", false),
        ReaderList.Chapter("c5", 5, "$LOCKED_MARK five", false),
    )

    /** Chapter 3 as a novel page (made-up text). */
    val novel = listOf(
        "Every morning the road climbed a little higher. The blossom had started to fall, and the valley below was still blue with mist when the hero reached the first lantern.",
        "At the top of the stairs, the Lantern Warden was waiting. Moss grew in the folds of its stone robe, and the lamp on its staff burned the colour of late afternoon.",
        "\"You've guarded this road long enough,\" the hero said. The rain came all at once, loud on the old stones, and neither of them moved.",
        "One strike. A thousand mornings of practice. The stone cracked like river ice, then cracked again, and the light in the lantern bowed low.",
        "\"Then walk on, keeper of small hours,\" the Warden said, kneeling. When the hero looked up, the road beyond the gate was open, and the wraps on the hero's hands had caught the dawn.",
    )

    /** The manga version: the scene's pictures in reading order, plus one picture that hasn't arrived yet. */
    val mangaOrder: List<String> = scene.shots.map { it.picture }.toMutableList().also { it.add(6, PENDING) }
    const val PENDING = "pending:night-camp"

    /** The page opens a view after checking the situation; a waiting one shows a note instead (nothing presents). */
    fun request(view: String, show: Show): Boolean {
        if (show == Show.WAIT && (view == "scene" || view == "reveal")) { waits++; return false }
        openShow = if (show == Show.WAIT) Show.STILL else show
        if (view == "reveal" && RevealSteps.start(entry) == null) { waits++; return false }
        drivingNow = drivingAtRequest
        if (view == "scene") plays++
        if (view == "manga") missingSeen.clear()
        if (view == "reveal") revealOpens++
        open = view
        return true
    }

    /** The real situation for settings [s], as the app's celebration rule sees it. */
    fun realStyle(ctx: Context, s: Settings): CelebrationStyle = Motion.celebration(Motion.level(ctx, s), s.ui.motionPref, Motion.nightOrDriving(s))

    /** Real driving as last read by [showNow] (the settings the page or hook just read), handed to the view on open. */
    @Volatile private var drivingAtRequest: Boolean = false

    fun showNow(ctx: Context, s: Settings): Show = also { drivingAtRequest = Motion.driving(s) }.show(situation, realStyle(ctx, s), Motion.systemOff(ctx), stillChosen,
        Motion.driving(s), s.ui.motionPref == com.hobbies.tracker.data.MotionPref.FULL)

    /** Real driving (car Bluetooth in the last 4 h) when the view opened: sound and buzz stay off (review F2). */
    @Volatile var drivingNow: Boolean = false
}

/** The decoded pictures (sharp, plus a soft blurred copy for tilt-shift and hidden reveals), kept while the page is open. */
internal object CinemaArt {
    private val sharp = ConcurrentHashMap<String, ImageBitmap>()
    private val soft = ConcurrentHashMap<String, ImageBitmap>()
    @Volatile var missing: Int = 0; private set
    /** Compose state: bumped (on the main thread) once pictures are loaded, so cards redraw with them (review F3). */
    var version by mutableIntStateOf(0)
    /** How many Cinematic proof pages are composed right now (main thread only). */
    var users: Int = 0

    fun get(key: String): ImageBitmap? = sharp[key]
    fun soft(key: String): ImageBitmap? = soft[key]
    val loaded: Int get() = sharp.size

    /** Decodes every picture the proof uses (IO thread). A missing one is counted, never fatal. */
    fun load(ctx: Context) {
        val keys = (CinematicProof.scene.shots.flatMap { listOfNotNull(it.picture, it.layer) } + CinematicProof.REWARD_PICTURE).distinct()
        var miss = 0
        for (k in keys) {
            if (sharp.containsKey(k)) continue
            val b: Bitmap? = runCatching { ctx.assets.open(CinematicProof.DIR + "$k.webp").use { BitmapFactory.decodeStream(it) } }.getOrNull()
            if (b == null) { miss++; continue }
            sharp[k] = b.asImageBitmap()
            // A cheap soft blur: down to 1/14, then back up with filtering.
            runCatching {
                val small = Bitmap.createScaledBitmap(b, (b.width / 14).coerceAtLeast(2), (b.height / 14).coerceAtLeast(2), true)
                soft[k] = Bitmap.createScaledBitmap(small, b.width / 3, b.height / 3, true).asImageBitmap()
            }
        }
        missing = miss
    }

    fun clear() { sharp.clear(); soft.clear() }
}

/**
 * Hobbies Test only: what the Cinematic proof page owns for as long as it is open (outside its scrolling list, review
 * F1): the pictures (loaded on open, freed on leave) and the full-screen view host.
 */
@Composable
internal fun CinematicProofPage() {
    if (!CinematicProof.allowed) return
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { CinemaArt.load(ctx.applicationContext) }; CinemaArt.version++ }
    // Emulator finding: on a screen-size change the old page is disposed AFTER the new one loaded, and wiped its pictures.
    // Count the open pages; only the last one to leave clears the cache.
    DisposableEffect(Unit) {
        CinemaArt.users++
        onDispose {
            CinemaArt.users--
            if (CinemaArt.users <= 0) { CinemaArt.users = 0; CinematicProof.open = null; CinematicProof.command = null; CinemaArt.clear(); CinemaArt.version = 0 }
        }
    }
    CinematicProofHost()
}

/** Hobbies Test only: the Cinematic proof page (Settings › About). */
fun LazyListScope.cinematicProofItems() {
    if (!CinematicProof.allowed) return
    item {
        val ctx = LocalContext.current
        val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
        val ready = CinemaArt.version > 0
        HCard {
            CardTitle("Cinematic proof (P6-02 / P6-03)", "Hobbies Test only. A made-up scene with pictures already in the test app. Nothing is saved, paid or sent.")
            ChoiceRow("Situation", "Car and bedtime always wait (D187/D188). Daytime ignores the clock for recordings.",
                CinematicProof.Situation.entries.map { it.label }, CinematicProof.situation.ordinal) { CinematicProof.situation = CinematicProof.Situation.entries[it] }
            ChoiceRow("Motion", "Still = how it looks with Android's Remove animations.", listOf("Moving", "Still"), if (CinematicProof.stillChosen) 1 else 0) { CinematicProof.stillChosen = it == 1 }
            val now = CinematicProof.showNow(ctx, settings)
            Note(when (now) {
                CinematicProof.Show.FULL -> "Right now a scene or reveal plays in full."
                CinematicProof.Show.STILL -> "Right now a scene shows as still panels and a reveal without movement."
                CinematicProof.Show.WAIT -> "Right now nothing would show: it waits in the vault until later."
            }, color = if (now == CinematicProof.Show.WAIT) C.Amber else C.Muted)
            if (!ready) Note("Loading pictures…")
        }
    }
    item {
        val ctx = LocalContext.current
        val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
        var note by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
        CinemaArt.version // read: redraw once the pictures are in (review F3)
        HCard {
            CardTitle("Encounter win", "After a boss win: watch its scene now, or later from the reader.")
            CinemaArt.get("rich-boss-4-defeated")?.let {
                Image(it, "The defeated guardian", Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop,
                    alignment = androidx.compose.ui.BiasAlignment(0f, -0.3f))
            }
            Text("The Lantern Warden is defeated", style = MaterialTheme.typography.titleMedium, color = C.Text)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                PrimaryButton("Watch the scene", {
                    note = if (CinematicProof.request("scene", CinematicProof.showNow(ctx, settings))) null else "Waiting: it plays when you're out of the car and it's not bedtime."
                }, Modifier.weight(1f))
                SecondaryButton("Later", { note = "Kept: the scene stays in the reader, ready to watch." }, Modifier.weight(1f))
            }
            note?.let { Note(it, color = C.Amber) }
        }
    }
    item {
        val ctx = LocalContext.current
        val settings by ctx.repo.prefs.flow.collectAsState(initial = Settings())
        var note by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
        val e = CinematicProof.entry
        HCard {
            CardTitle("Vault reveal", "One line of a made-up vault (in memory). It starts at its own level; each tap shows more.")
            ChoiceRow("Starts at", null, listOf("Secret", "Hint", "Preview"), CinematicProof.startLevel - Vault.SECRET) {
                CinematicProof.startLevel = Vault.SECRET + it; CinematicProof.resetVault()
            }
            Note("State: ${e.state}" + if (e.state == Vault.REVEALED) " (opening again shows it in full)" else "")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                PrimaryButton("Open", {
                    note = if (CinematicProof.request("reveal", CinematicProof.showNow(ctx, settings))) null
                    else if (e.state == Vault.REVOKED) "Taken back: a revoked line never shows." else "Waiting: it opens when you're out of the car and it's not bedtime."
                }, Modifier.weight(1f))
                SecondaryButton("Reset", { CinematicProof.resetVault(); note = null }, Modifier.weight(1f))
                SecondaryButton("Revoke", { CinematicProof.revoke() }, Modifier.weight(1f))
            }
            note?.let { Note(it, color = C.Amber) }
        }
    }
    item {
        HCard {
            CardTitle("Readers", "The same scene as a novel page and as a vertical manga. Locked chapters are only counted.")
            ReaderList.rows(CinematicProof.chapters).forEach { r ->
                Text(r.label, style = MaterialTheme.typography.bodyLarge, color = if (r.id == null) C.Muted else C.Text)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                PrimaryButton("Read as manga", { CinematicProof.request("manga", CinematicProof.Show.FULL) }, Modifier.weight(1f))
                SecondaryButton("Read as novel", { CinematicProof.request("novel", CinematicProof.Show.FULL) }, Modifier.weight(1f))
            }
        }
    }
}
