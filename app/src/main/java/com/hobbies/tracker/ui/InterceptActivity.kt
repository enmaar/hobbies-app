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
import androidx.compose.runtime.LaunchedEffect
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
                LaunchedEffect(Unit) {
                    mihonPkg = repo.prefs.get().mihonPackage
                    // B23: the manga or the best fit right now (learned by day); at night exactly as before (phone down).
                    // P4-04 (D116, DEF-30): a re-created card (rotation, app restarted) shows exactly what it showed first.
                    val p = restored?.let { ScrollCatches.replay(applicationContext, it) } ?: ScrollCatches.plan(applicationContext, catchId, pkg ?: "", ScrollLearning.CARD_OPEN)
                    shown = p.shown
                    ScrollCatches.noteCreation(catchId, restored != null || p.replayed, p.shown)
                    p.catch?.let { ScrollCatches.record(applicationContext, it) }
                    plan = p
                }
                val p = plan
                // After your bedtime the pop-up never offers more screen time.
                val night = p != null && p.moment != Moment.QUICK && p.style != ScrollLearning.Style.BEST
                val pick = if (night) null else p?.item
                val moment = p?.moment ?: Moment.QUICK
                val accent = if (night) Moment.QUICK.accent else moment.accent
                // Screen fix 3 (D893): the same three actions, shared by both looks.
                val onMain = {
                    answer(if (night) ScrollLearning.Answer.PHONE_DOWN else ScrollLearning.Answer.HOBBY)
                    applicationContext.appScope.launch { repo.prefs.addChoseHobby(); repo.checkAchievements() }
                    when {
                        night -> { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
                        pick != null && moment == Moment.QUICK -> { lifecycleScope.launch { AppLinks.openMihon(this@InterceptActivity, mihonPkg, pick); finish() }; Unit }
                        pick != null -> { ScrollCards.go(this@InterceptActivity, pick); finish() }
                        else -> { startActivity(Intent(this@InterceptActivity, MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
                    }
                }
                val onOther = {
                    answer(ScrollLearning.Answer.OTHER)
                    applicationContext.appScope.launch { repo.prefs.addChoseHobby(); repo.checkAchievements() }
                    startActivity(Intent(this@InterceptActivity, MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                }
                val onSnooze = {
                    answer(ScrollLearning.Answer.SNOOZE)
                    applicationContext.appScope.launch { repo.prefs.setSnooze(System.currentTimeMillis() + 5 * 60_000L) }
                    finish()
                }
                if (com.hobbies.tracker.ui.screens.Mythic.on) {
                    var week by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(p) { week = runCatching { ScrollCardLook.weekLine(ScrollCatches.get(applicationContext).records, System.currentTimeMillis(), p?.catch?.id ?: catchId) }.getOrNull() }
                    if (p == null) Box(Modifier.fillMaxSize().background(com.hobbies.tracker.ui.screens.Mythic.current.canvas)) // drawn at once while the plan loads
                    else MythicCatchCard(
                        pick, moment, night,
                        heading = when { night -> "It's late"; pick != null -> "${Rpg.shortTitle(pick.title)} is waiting"; else -> "Quick pause" },
                        story = pick?.let { Suggest.story(it) },
                        why = when {
                            night -> "You were about to open $appName. Phone down, lights off. Tomorrow's story will still be there."
                            pick != null && p.style == ScrollLearning.Style.BEST -> "You were about to open $appName. ${p.reason?.trimEnd('.')?.plus(".") ?: Suggest.reason(moment)}"
                            else -> "You were about to open $appName"
                        },
                        primary = when { night -> "Phone down"; pick != null -> ScrollCardLook.nextLabel(pick, moment); else -> "Find something better" },
                        onPrimary = onMain,
                        secondary = listOf("Something else" to onOther, "5 more minutes" to onSnooze),
                        weekLine = week,
                    )
                    return@HobbiesTheme
                }
                Box(
                    Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(C.Overlay.copy(alpha = 0xEE / 255f), C.Overlay.copy(alpha = 0xFA / 255f)))).padding(28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    // Bug hunt D928: scrolls like the Shorts card, so big text never pushes the buttons off screen.
                    if (p != null) Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(
                            when {
                                night -> "🌙 It's late"
                                pick != null -> "${if (moment == Moment.QUICK) "📖" else moment.emoji} ${Rpg.shortTitle(pick.title)} is waiting"
                                else -> "👋 Quick pause"
                            },
                            style = MaterialTheme.typography.headlineSmall, color = C.Text, textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            when {
                                night -> "You were about to open $appName. Phone down, lights off. Tomorrow's story will still be there."
                                pick != null && p.style == ScrollLearning.Style.BEST ->
                                    "You were about to open $appName. ${p.reason?.trimEnd('.')?.plus(".") ?: Suggest.reason(moment)}"
                                pick != null -> "You were about to open $appName. ${Suggest.nextStep(pick)} takes about ${Suggest.stepMinutes(pick)} minutes."
                                else -> "You were about to open $appName."
                            },
                            color = C.Muted, textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(22.dp))
                        pick?.let { m ->
                            Cover(m, Modifier.width(140.dp).height(200.dp).glow(accent, 24.dp, 0.55f).clip(RoundedCornerShape(20.dp)), emojiSize = 44)
                            Spacer(Modifier.height(14.dp))
                            Text(m.title, style = MaterialTheme.typography.titleLarge, color = C.Text, textAlign = TextAlign.Center)
                            Text(Progress.main(m), color = C.Muted)
                            Spacer(Modifier.height(20.dp))
                        }
                        Button(
                            onClick = onMain,
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = C.Bg),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                when {
                                    night -> "🌙 Phone down"
                                    pick != null -> ScrollCards.mainLabel(moment)
                                    else -> "✨ Find something better"
                                },
                                fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(vertical = 6.dp),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onOther) { Text("Something else from my hobbies", color = C.Text) }
                        Spacer(Modifier.height(18.dp))
                        Text(
                            "Keep scrolling for 5 min",
                            color = C.Faint, fontSize = 13.sp,
                            // P7-09e (A11Y-5): a button with a 48 dp touch area (the text keeps its look).
                            modifier = Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(50)).clickable(role = Role.Button, onClick = onSnooze).padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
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
