package com.hobbies.tracker.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.font.FontStyle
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
import com.hobbies.tracker.system.ShortsDetector
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.glow
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.HobbiesTheme
import com.hobbies.tracker.ui.theme.accent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** The sentence that buys a 2-minute pass for Shorts and Reddit videos. */
object UnlockPhrase {
    const val TEXT = "i should not waste my time scrolling, i am better than that. Just do something else"
    const val PASS_MS = 2 * 60_000L

    private fun norm(s: String) = s.lowercase()
        .replace('’', '\'')
        .replace(Regex("\\s+"), " ")
        .trim()
        .trimEnd('.', '!', '?', ',', ';', ':', ' ')

    fun matches(typed: String) = norm(typed) == norm(TEXT)
}

/**
 * Shown after the scroll catcher steps out of YouTube Shorts or Reddit's video feed.
 * Recommends manga, and every fourth time the Steam Deck game or the Kobo book instead.
 */
class BlockActivity : ComponentActivity() {
    companion object {
        const val EXTRA_PKG = "pkg"
        const val EXTRA_COUNT = "count"
        /** B23: the catch id the catcher made for this pop-up. */
        const val EXTRA_CATCH = "catch"
        /** P4-04 (D116): the saved-state key of what the card showed. */
        const val SHOWN_KEY = "p404_shown"

        /** When the pop-up was last closed, so the blocker can check again right away. */
        @Volatile var closedAt = 0L

        /** The pop-up always recommends manga. */
        @Suppress("UNUSED_PARAMETER")
        fun momentFor(n: Int): Moment = Moment.QUICK

        /** Your current manga, or the top of your manga queue when you are between manga. Never a random one. */
        suspend fun android.content.Context.mangaPick(): Item? =
            repo.activeNow().firstOrNull { it.moment == Moment.QUICK } ?: repo.queued(Moment.QUICK).firstOrNull()

        /** "Next: chapter 710", or "Start: chapter 1". */
        fun nextChapterLabel(m: Item): String {
            val next = m.chapter + 1
            val total = m.totalChapters?.let { " of $it" } ?: ""
            return if (m.chapter == 0) "Start with chapter 1$total" else "Next: chapter $next$total"
        }
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    override fun onDestroy() {
        closedAt = System.currentTimeMillis()
        super.onDestroy()
    }

    override fun onStop() {
        // Swiped away or Home pressed: also counts as closed.
        closedAt = System.currentTimeMillis()
        super.onStop()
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
        val pkg = intent.getStringExtra(EXTRA_PKG) ?: ""
        val n = intent.getIntExtra(EXTRA_COUNT, 1)
        val catchId = intent.getStringExtra(EXTRA_CATCH)
        fun answer(a: ScrollLearning.Answer) { applicationContext.appScope.launch { ScrollCatches.answer(applicationContext, catchId, a) } }
        val what = if (pkg == ShortsDetector.REDDIT) "Reddit videos" else "YouTube Shorts"
        // Back or Close returns to the app, which is already off Shorts (YouTube is on its Home tab), so long videos still work.
        // If YouTube goes back to a Short after that, the blocker catches it again within a second.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = finish()
        })
        setContent {
            HobbiesTheme {
                var moment by remember { mutableStateOf(momentFor(n)) }
                var pick by remember { mutableStateOf<Item?>(null) }
                var best by remember { mutableStateOf(false) }
                var planned by remember { mutableStateOf<ScrollLearning.Style?>(null) }
                var calmCard by remember { mutableStateOf(false) }
                var reason by remember { mutableStateOf<String?>(null) }
                var mihonPkg by remember { mutableStateOf("") }
                var unlocking by remember { mutableStateOf(false) }
                var typed by remember { mutableStateOf("") }
                var wrong by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    val s = repo.prefs.get()
                    mihonPkg = s.mihonPackage
                    // By day: your manga, or the best fit right now when that works better for you (B23).
                    // After your bedtime: your Kobo book, or just putting the phone down (as before).
                    // P4-04 (D116, DEF-30): a re-created card (rotation, app restarted) shows exactly what it showed first.
                    val p = restored?.let { ScrollCatches.replay(applicationContext, it) } ?: ScrollCatches.plan(applicationContext, catchId, pkg, ScrollLearning.CARD_SHORTS)
                    shown = p.shown
                    ScrollCatches.noteCreation(catchId, restored != null || p.replayed, p.shown)
                    p.catch?.let { ScrollCatches.record(applicationContext, it) }
                    best = p.style == ScrollLearning.Style.BEST
                    planned = p.style
                    calmCard = p.reason == ScrollLearning.CALM_REASON
                    reason = p.reason
                    moment = p.moment
                    pick = p.item
                }
                val accent = moment.accent
                // P4-04 closeout (D116): the main button's words and action follow what is shown (the calm card included).
                val button = planned?.let { ScrollLearning.shortsButton(it, moment, pick != null, calmCard) }
                    ?: if (moment == Moment.BEDTIME) ScrollLearning.ShortsButton.PHONE_DOWN else ScrollLearning.ShortsButton.READ_MANGA // still loading
                val calm = button == ScrollLearning.ShortsButton.FIND_BETTER
                // Screen fix 3 (D893): the same actions, shared by both looks.
                val onMain = {
                    answer(if (button == ScrollLearning.ShortsButton.PHONE_DOWN) ScrollLearning.Answer.PHONE_DOWN else ScrollLearning.Answer.HOBBY)
                    applicationContext.appScope.launch { repo.prefs.addChoseHobby(); repo.checkAchievements() }
                    val p = pick
                    when (button) {
                        ScrollLearning.ShortsButton.READ_MANGA -> { lifecycleScope.launch { AppLinks.openMihon(this@BlockActivity, mihonPkg, p); finish() }; Unit }
                        ScrollLearning.ShortsButton.GO_TO_PICK -> { ScrollCards.go(this@BlockActivity, p!!); finish() }
                        ScrollLearning.ShortsButton.FIND_BETTER -> { startActivity(Intent(this@BlockActivity, MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
                        else -> goHome()
                    }
                }
                val onBackTo = { answer(ScrollLearning.Answer.BACK); finish() }
                val backLabel = if (pkg == ShortsDetector.REDDIT) "Back to Reddit" else "Back to YouTube (long videos)"
                val unlock: @androidx.compose.runtime.Composable androidx.compose.foundation.layout.ColumnScope.(Color, Color, Color) -> Unit = { text, muted, faint ->
                    if (!unlocking) {
                        TextButton(onClick = { unlocking = true }) { Text("Unlock for 2 minutes…", color = faint, fontSize = 13.sp) }
                    } else {
                        Text("Type this sentence exactly to unlock $what for 2 minutes:", color = muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(6.dp))
                        Text("\"${UnlockPhrase.TEXT}\"", color = text, fontSize = 14.sp, fontStyle = FontStyle.Italic, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = typed,
                            onValueChange = { typed = it; wrong = false },
                            modifier = Modifier.fillMaxWidth(),
                            isError = wrong,
                            supportingText = if (wrong) ({ Text("Not quite. Every word has to match.") }) else null,
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = text, unfocusedTextColor = text),
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = {
                            if (UnlockPhrase.matches(typed)) {
                                answer(ScrollLearning.Answer.UNLOCK)
                                applicationContext.appScope.launch { repo.prefs.setShortsPass(System.currentTimeMillis() + UnlockPhrase.PASS_MS) }
                                finish()
                            } else wrong = true
                        }) { Text("Unlock 2 minutes", color = faint) }
                    }
                }
                if (com.hobbies.tracker.ui.screens.Mythic.on) {
                    var week by remember { mutableStateOf<String?>(null) }
                    LaunchedEffect(planned) { week = runCatching { ScrollCardLook.weekLine(ScrollCatches.get(applicationContext).records, System.currentTimeMillis(), catchId) }.getOrNull() }
                    val night = moment == Moment.BEDTIME && !best
                    val m = pick
                    MythicCatchCard(
                        m, moment, night,
                        heading = when {
                            night -> "Time to wind down"
                            m != null -> "${Rpg.shortTitle(m.title)} is waiting"
                            calm -> "Quick pause"
                            else -> "A chapter beats a feed"
                        },
                        story = m?.let { Suggest.story(it) },
                        why = if (calm) "$what are off. That feed never ends; something from your hobbies will feel better."
                            else if (best) "$what are off. ${reason?.trimEnd('.')?.plus(".") ?: Suggest.reason(moment)}" else when (moment) {
                                Moment.BEDTIME -> "$what keep your brain switched on. Phone down, lights off. Tomorrow's story will still be there."
                                Moment.KOBO -> "It's late. A few pages wind you down; $what keep you up."
                                Moment.DECK -> "Shorts can wait. Your RPG on the Steam Deck is a lot more fun."
                                else -> "$what are off. A chapter actually ends."
                            },
                        primary = when (button) {
                            ScrollLearning.ShortsButton.GO_TO_PICK -> m?.let { ScrollCardLook.nextLabel(it, moment) } ?: ScrollCards.mainLabel(moment)
                            ScrollLearning.ShortsButton.DECK -> "Grab your Steam Deck"
                            ScrollLearning.ShortsButton.KOBO -> "Grab your Kobo"
                            ScrollLearning.ShortsButton.PHONE_DOWN -> "Phone down"
                            ScrollLearning.ShortsButton.READ_MANGA -> m?.takeIf { moment == Moment.QUICK }?.let { ScrollCardLook.nextLabel(it, moment) } ?: "Read a chapter instead"
                            ScrollLearning.ShortsButton.FIND_BETTER -> "Find something better"
                        },
                        onPrimary = onMain,
                        secondary = listOf(backLabel to onBackTo),
                        weekLine = week,
                        extra = { Spacer(Modifier.height(14.dp)); val tk = com.hobbies.tracker.ui.screens.Mythic.current; unlock(tk.text, tk.muted, tk.muted) },
                    )
                    return@HobbiesTheme
                }
                Box(
                    Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(C.Overlay.copy(alpha = 0xF2 / 255f), C.Overlay))).padding(28.dp).imePadding(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        // Lead with the story you're on, not with what's blocked.
                        Text(
                            when {
                                moment == Moment.BEDTIME && !best -> "🌙 Time to wind down"
                                pick != null -> "${moment.emoji} ${Rpg.shortTitle(pick!!.title)} is waiting"
                                calm -> "👋 Quick pause"
                                else -> "📖 A chapter beats a feed"
                            },
                            style = MaterialTheme.typography.headlineSmall, color = C.Text, textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (calm) "$what are off. That feed never ends; something from your hobbies will feel better."
                            else if (best) "$what are off. ${reason?.trimEnd('.')?.plus(".") ?: Suggest.reason(moment)}" else when (moment) {
                                Moment.BEDTIME -> "$what keep your brain switched on. Phone down, lights off. Tomorrow's story will still be there."
                                Moment.KOBO -> "It's late. A few pages wind you down; $what keep you up."
                                Moment.DECK -> "Shorts can wait. Your RPG on the Steam Deck is a lot more fun."
                                else -> pick?.let { "$what are off. ${Suggest.nextStep(it)} takes about ${Suggest.stepMinutes(it)} minutes, and it actually ends." }
                                    ?: "That feed never ends. A chapter does, and it feels better."
                            },
                            color = C.Muted, textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(22.dp))
                        pick?.let { m ->
                            Cover(m, Modifier.width(140.dp).height(200.dp).glow(accent, 24.dp, 0.55f).clip(RoundedCornerShape(20.dp)), emojiSize = 44)
                            Spacer(Modifier.height(14.dp))
                            Text(m.title, style = MaterialTheme.typography.titleLarge, color = C.Text, textAlign = TextAlign.Center)
                            Text(if (moment == Moment.QUICK) "📖 ${nextChapterLabel(m)}" else "${moment.emoji} ${moment.label} · ${Progress.main(m)}", color = C.Muted, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(20.dp))
                        }
                        Button(
                            onClick = onMain,
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = C.Bg),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                when (button) {
                                    ScrollLearning.ShortsButton.GO_TO_PICK -> ScrollCards.mainLabel(moment)
                                    ScrollLearning.ShortsButton.DECK -> "🎮 I'm grabbing my Steam Deck"
                                    ScrollLearning.ShortsButton.KOBO -> "📚 I'm grabbing my Kobo"
                                    ScrollLearning.ShortsButton.PHONE_DOWN -> "🌙 Phone down"
                                    ScrollLearning.ShortsButton.READ_MANGA -> "📖 Read a chapter instead"
                                    ScrollLearning.ShortsButton.FIND_BETTER -> "✨ Find something better"
                                },
                                fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(vertical = 6.dp),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onBackTo) { Text(backLabel, color = C.Text) }
                        Spacer(Modifier.height(18.dp))
                        unlock(C.Text, C.Muted, C.Faint)
                    }
                }
            }
        }
    }
}
