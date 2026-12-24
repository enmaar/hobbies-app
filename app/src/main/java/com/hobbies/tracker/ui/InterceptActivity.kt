package com.hobbies.tracker.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.OutlinedButton
import com.hobbies.tracker.data.ScrollDeal
import com.hobbies.tracker.system.ScrollDeals
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.MainActivity
import com.hobbies.tracker.appScope
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Suggest
import com.hobbies.tracker.data.ScrollLearning
import com.hobbies.tracker.system.ScrollCatches
import com.hobbies.tracker.rpg.Rpg
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.AppLinks
import com.hobbies.tracker.system.ScrollApps
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.glow
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.HobbiesTheme
import com.hobbies.tracker.ui.theme.accent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** The calm card the scroll catcher shows when you open a time-sink app. */
class InterceptActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PKG = "pkg"
        /** B23: the catch id the catcher made for this pop-up (a re-created card is still the same catch). */
        const val EXTRA_CATCH = "catch"
        /** P4-04 (D116): the saved-state key of what the card showed. */
        const val SHOWN_KEY = "p404_shown"
    }

    /** P4-04 (D116): what this card shows, kept through re-creation (saved state only; never a backup or sync). */
    private var shown: ScrollLearning.Shown? = null

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        shown?.let { outState.putStringArray(SHOWN_KEY, it.toStrings()) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val restored = ScrollLearning.Shown.fromStrings(savedInstanceState?.getStringArray(SHOWN_KEY))
        val pkg = intent.getStringExtra(EXTRA_PKG)
        val catchId = intent.getStringExtra(EXTRA_CATCH)
        val appName = ScrollApps.presets[pkg] ?: runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg!!, 0)).toString()
        }.getOrDefault("this app")
        fun answer(a: ScrollLearning.Answer) { applicationContext.appScope.launch { ScrollCatches.answer(applicationContext, catchId, a) } }
        setContent {
            HobbiesTheme {
                var plan by remember { mutableStateOf<ScrollCatches.Plan?>(null) }
                var mihonPkg by remember { mutableStateOf("") }
                // Pop-up deal (D1000): the title of an open deal that isn't done yet (the card then asks "Done?").
                var dealItem by remember { mutableStateOf<Item?>(null) }
                var dealChecked by remember { mutableStateOf(false) }
                // Pop-up swipe (D1002): the titles to swipe through (the suggestion first) and which one is shown.
                var titles by remember { mutableStateOf<List<Item>>(emptyList()) }
                var index by rememberSaveable { mutableIntStateOf(0) }
                var replanKey by remember { mutableIntStateOf(0) }
                var tapped by remember { mutableStateOf(false) }
                LaunchedEffect(replanKey) {
                    mihonPkg = repo.prefs.get().mihonPackage
                    if (replanKey == 0 && restored == null) {
                        // An open deal that is still to do comes first; a kept one starts the free minutes and closes the card.
                        when (ScrollDeals.check(applicationContext)) {
                            ScrollDeal.Verdict.GRANT -> { finish(); return@LaunchedEffect }
                            ScrollDeal.Verdict.ASK -> {
                                val it = ScrollDeals.current(applicationContext)?.let { dd -> ScrollDeals.eligible(applicationContext, dd.itemId) }
                                if (it != null) { dealItem = it; dealChecked = true; return@LaunchedEffect }
                            }
                            else -> Unit
                        }
                    }
                    dealChecked = true
                    // B23: the manga or the best fit right now (learned by day); at night exactly as before (phone down).
                    // P4-04 (D116, DEF-30): a re-created card (rotation, app restarted) shows exactly what it showed first.
                    val p = restored?.let { ScrollCatches.replay(applicationContext, it) } ?: ScrollCatches.plan(applicationContext, catchId, pkg ?: "", ScrollLearning.CARD_OPEN)
                    shown = p.shown
                    ScrollCatches.noteCreation(catchId, restored != null || p.replayed, p.shown)
                    p.catch?.let { ScrollCatches.record(applicationContext, it) }
                    val isNight = p.moment != Moment.QUICK && p.style != ScrollLearning.Style.BEST
                    titles = if (!isNight && !p.driving && p.item != null) runCatching { ScrollCatches.swipeTitles(applicationContext, p.item) }.getOrDefault(listOf(p.item)) else emptyList()
                    if (index !in titles.indices) index = 0
                    plan = p
                }
                val now = System.currentTimeMillis()
                val is24 = android.text.format.DateFormat.is24HourFormat(this@InterceptActivity)
                val zone = java.time.ZoneId.systemDefault()
                fun open(it: Item) {
                    if (it.moment == Moment.QUICK) lifecycleScope.launch { AppLinks.openMihon(this@InterceptActivity, mihonPkg, it); finish() }
                    else { ScrollCards.go(this@InterceptActivity, it); finish() }
                }
                fun story(it: Item) = listOfNotNull(Suggest.story(it), ScrollCardLook.doneBy(it, now, zone, is24)).joinToString(" · ")
                val d = dealItem
                if (d != null) {
                    // D1000: the deal you made is still to do. "Done" logs the usual +1 and gives the free minutes.
                    val step = ScrollDeal.step(d.type)
                    val onDone: () -> Unit = {
                        // Review round 1: one tap only (the card is closing); keep() itself checks the deal again.
                        if (!tapped) {
                            tapped = true
                            applicationContext.appScope.launch { ScrollDeals.keep(applicationContext, d); repo.checkAchievements() }
                            finish()
                        }
                    }
                    val onDrop: () -> Unit = {
                        applicationContext.appScope.launch { ScrollDeals.drop(applicationContext) }
                        dealItem = null; replanKey++
                    }
                    if (com.hobbies.tracker.ui.screens.Mythic.on) {
                        MythicCatchCard(
                            d, d.moment, false,
                            heading = "Your deal: $step first",
                            story = story(d),
                            why = "You made a deal: $step of ${Rpg.shortTitle(d.title)}, then ${ScrollDeal.FREE_MS / 60_000} min of $appName. Done?",
                            primary = "Done: ${d.type.plusLabel}, then ${ScrollDeal.FREE_MS / 60_000} min free",
                            onPrimary = onDone,
                            secondary = listOf(ScrollCardLook.nextLabel(d, d.moment) to { open(d) }, "Drop the deal" to onDrop),
                            weekLine = null,
                        )
                    } else ClassicCard(
                        heading = "🤝 Your deal: $step first",
                        story = story(d),
                        why = "You made a deal: $step of ${Rpg.shortTitle(d.title)}, then ${ScrollDeal.FREE_MS / 60_000} min of $appName. Done?",
                        pick = d, accent = d.moment.accent,
                        primary = "✅ Done: ${d.type.plusLabel}, then ${ScrollDeal.FREE_MS / 60_000} min free", onPrimary = onDone,
                        deal = null, other = ScrollCards.mainLabel(d.moment) to { open(d) }, snooze = "Drop the deal" to onDrop,
                        onSwipe = null, swipeHint = null,
                    )
                    return@HobbiesTheme
                }
                val p = if (dealChecked) plan else null
                // After your bedtime the pop-up never offers more screen time.
                val night = p != null && p.moment != Moment.QUICK && p.style != ScrollLearning.Style.BEST
                val first = if (night) null else p?.item
                // D1002: the title on screen after a swipe (the first one is the card's own suggestion).
                val pick = if (first != null && titles.size > 1) titles[index.coerceIn(0, titles.size - 1)] else first
                val swiped = pick != null && first != null && pick.id != first.id
                val moment = if (swiped) pick!!.moment else p?.moment ?: Moment.QUICK
                val accent = if (night) Moment.QUICK.accent else moment.accent
                val swipe: ((Int) -> Unit)? = if (titles.size > 1) { dir -> index = Math.floorMod(index + dir, titles.size) } else null
                // Screen fix 3 (D893): the same three actions, shared by both looks.
                val onMain = {
                    // D1002: a title you swiped to counts as "something else" (the card's own suggestion wasn't taken).
                    answer(if (night) ScrollLearning.Answer.PHONE_DOWN else if (swiped) ScrollLearning.Answer.OTHER else ScrollLearning.Answer.HOBBY)
                    applicationContext.appScope.launch { repo.prefs.addChoseHobby(); repo.checkAchievements() }
                    when {
                        night -> { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
                        pick != null -> open(pick)
                        else -> { startActivity(Intent(this@InterceptActivity, MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
                    }
                }
                val onOther = {
                    if (swipe != null) swipe(1) // D1002: the next title, right here (no new screen)
                    else {
                        answer(ScrollLearning.Answer.OTHER)
                        applicationContext.appScope.launch { repo.prefs.addChoseHobby(); repo.checkAchievements() }
                        startActivity(Intent(this@InterceptActivity, MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        finish()
                    }
                }
                val onSnooze = {
                    answer(ScrollLearning.Answer.SNOOZE)
                    applicationContext.appScope.launch { repo.prefs.setSnooze(System.currentTimeMillis() + 5 * 60_000L) }
                    finish()
                }
                // D1000/D1001: the deal is offered by day only, never while driving, and only for a small step (not a game).
                val deal: Pair<String, () -> Unit>? = if (!night && p?.driving != true && ScrollDeal.offered(pick)) {
                    val it = pick!!
                    ScrollDeal.label(it) to {
                        answer(ScrollLearning.Answer.DEAL)
                        applicationContext.appScope.launch { ScrollDeals.start(applicationContext, it); repo.prefs.addChoseHobby(); repo.checkAchievements() }
                        open(it)
                    }
                } else null
                val hint = ScrollCardLook.swipeHint(index, if (swipe != null) titles.size else 0)
                if (com.hobbies.tracker.ui.screens.Mythic.on) {
                    var week by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(p) { week = runCatching { ScrollCardLook.weekLine(ScrollCatches.get(applicationContext).records, System.currentTimeMillis(), p?.catch?.id ?: catchId) }.getOrNull() }
                    if (p == null) Box(Modifier.fillMaxSize().background(com.hobbies.tracker.ui.screens.Mythic.current.canvas)) // drawn at once while the plan loads
                    else MythicCatchCard(
                        pick, moment, night,
                        heading = when { night -> "It's late"; pick != null -> "${Rpg.shortTitle(pick.title)} is waiting"; else -> "Quick pause" },
                        story = pick?.let { story(it) },
                        why = when {
                            night -> "You were about to open $appName. Phone down, lights off. Tomorrow's story will still be there."
                            pick != null && !swiped && p.style == ScrollLearning.Style.BEST -> "You were about to open $appName. ${p.reason?.trimEnd('.')?.plus(".") ?: Suggest.reason(moment)}"
                            else -> "You were about to open $appName"
                        },
                        primary = when { night -> "Phone down"; pick != null -> ScrollCardLook.nextLabel(pick, moment); else -> "Find something better" },
                        onPrimary = onMain,
                        secondary = listOf("Something else" to onOther, "5 more minutes" to onSnooze),
                        weekLine = week,
                        deal = deal,
                        onSwipe = swipe,
                        swipeHint = hint,
                    )
                    return@HobbiesTheme
                }
                if (p == null) { ClassicBackdrop(); return@HobbiesTheme } // drawn at once while the plan loads
                ClassicCard(
                    heading = when {
                        night -> "🌙 It's late"
                        pick != null -> "${if (moment == Moment.QUICK) "📖" else moment.emoji} ${Rpg.shortTitle(pick.title)} is waiting"
                        else -> "👋 Quick pause"
                    },
                    story = pick?.let { story(it) },
                    why = when {
                        night -> "You were about to open $appName. Phone down, lights off. Tomorrow's story will still be there."
                        pick != null && !swiped && p.style == ScrollLearning.Style.BEST ->
                            "You were about to open $appName. ${p.reason?.trimEnd('.')?.plus(".") ?: Suggest.reason(moment)}"
                        else -> "You were about to open $appName."
                    },
                    pick = pick, accent = accent,
                    primary = when { night -> "🌙 Phone down"; pick != null -> ScrollCards.mainLabel(moment); else -> "✨ Find something better" },
                    onPrimary = onMain,
                    deal = deal?.let { (l, go) -> "🤝 $l" to go },
                    other = (if (swipe != null) "Something else ›" else "Something else from my hobbies") to onOther,
                    snooze = "Keep scrolling for 5 min" to onSnooze,
                    onSwipe = swipe, swipeHint = hint,
                )
            }
        }
    }

    /** The classic card's backdrop (no skin), also drawn alone while the card loads. */
    @Composable
    private fun ClassicBackdrop() {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(C.Overlay.copy(alpha = 0xEE / 255f), C.Overlay.copy(alpha = 0xFA / 255f)))))
    }

    /** The card in the classic look; [story] is the next step, its minutes and "Done by 22:54" (D1003). */
    @Composable
    private fun ClassicCard(
        heading: String, story: String?, why: String, pick: Item?, accent: Color, primary: String, onPrimary: () -> Unit,
        deal: Pair<String, () -> Unit>?, other: Pair<String, () -> Unit>, snooze: Pair<String, () -> Unit>,
        onSwipe: ((Int) -> Unit)?, swipeHint: String?,
    ) {
        Box(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(C.Overlay.copy(alpha = 0xEE / 255f), C.Overlay.copy(alpha = 0xFA / 255f)))).padding(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            val swipeNow by androidx.compose.runtime.rememberUpdatedState(onSwipe)
            val swipeMod = if (onSwipe == null) Modifier else Modifier.pointerInput(Unit) {
                var total = 0f
                val need = 64.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = { if (kotlin.math.abs(total) > need) swipeNow?.invoke(if (total < 0) 1 else -1); total = 0f },
                    onDragCancel = { total = 0f },
                ) { change, dx -> total += dx; change.consume() }
            }
            // Bug hunt D928: scrolls like the Shorts card, so big text never pushes the buttons off screen.
            Column(swipeMod.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(heading, style = MaterialTheme.typography.headlineSmall, color = C.Text, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                story?.let { Text(it, color = C.Text.copy(alpha = 0.86f), textAlign = TextAlign.Center) }
                Text(why, color = C.Muted, textAlign = TextAlign.Center)
                Spacer(Modifier.height(22.dp))
                pick?.let { m ->
                    Cover(m, Modifier.width(140.dp).height(200.dp).glow(accent, 24.dp, 0.55f).clip(RoundedCornerShape(20.dp)), emojiSize = 44)
                    Spacer(Modifier.height(14.dp))
                    Text(m.title, style = MaterialTheme.typography.titleLarge, color = C.Text, textAlign = TextAlign.Center)
                    Text(Progress.main(m), color = C.Muted)
                    swipeHint?.let { Text(it, color = C.Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
                    Spacer(Modifier.height(20.dp))
                }
                Button(
                    onClick = onPrimary,
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = C.Bg),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(primary, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(vertical = 6.dp))
                }
                deal?.let { (label, go) ->
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = go, modifier = Modifier.fillMaxWidth()) { Text(label, color = C.Text) }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = other.second) { Text(other.first, color = C.Text) }
                Spacer(Modifier.height(18.dp))
                val onSnooze = snooze.second
                Text(
                    snooze.first,
                    color = C.Faint, fontSize = 13.sp,
                    // P7-09e (A11Y-5): a button with a 48 dp touch area (the text keeps its look).
                    modifier = Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(50)).clickable(role = Role.Button, onClick = onSnooze).padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** B23: the main button when a card suggests a title from another moment (the best fit right now). */
object ScrollCards {
    fun mainLabel(m: Moment): String = when (m) {
        Moment.DECK -> "🎮 I'm grabbing my Steam Deck"
        Moment.KOBO -> "📚 I'm grabbing my Kobo"
        Moment.BIG_SCREEN -> "🕹️ Big screen time"
        Moment.BEDTIME -> "📺 Watch an episode instead"
        else -> "📖 Read a chapter instead"
    }

    /** Steam Deck and Kobo are other devices: the phone goes to its home screen. Others open the title in Hobbies. */
    fun go(a: android.app.Activity, item: Item) {
        if (item.moment == Moment.DECK || item.moment == Moment.KOBO) {
            a.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            a.startActivity(Intent(a, MainActivity::class.java).putExtra(MainActivity.EXTRA_ITEM, item.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
