package com.hobbies.tracker.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.hobbies.tracker.rpg.Rpg
import java.time.LocalTime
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
    companion object { const val EXTRA_PKG = "pkg" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent.getStringExtra(EXTRA_PKG)
        val appName = ScrollApps.presets[pkg] ?: runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg!!, 0)).toString()
        }.getOrDefault("this app")
        setContent {
            HobbiesTheme {
                var manga by remember { mutableStateOf<Item?>(null) }
                var mihonPkg by remember { mutableStateOf("") }
                var night by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    manga = repo.activeNow().firstOrNull { it.moment == Moment.QUICK } ?: repo.queued(Moment.QUICK).firstOrNull()
                    val s = repo.prefs.get()
                    mihonPkg = s.mihonPackage
                    // After your bedtime the pop-up never offers more screen time.
                    night = Suggest.interceptMoment(LocalTime.now(), s.bedtimeHour, s.bedtimeMinute, hasKobo = false) != Moment.QUICK
                }
                val accent = Moment.QUICK.accent
                Box(
                    Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xEE0D0A12), Color(0xFA0D0A12)))).padding(28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Text(
                            when {
                                night -> "🌙 It's late"
                                manga != null -> "📖 ${Rpg.shortTitle(manga!!.title)} is waiting"
                                else -> "👋 Quick pause"
                            },
                            style = MaterialTheme.typography.headlineSmall, color = C.Text, textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            when {
                                night -> "You were about to open $appName. Phone down, lights off. Tomorrow's story will still be there."
                                manga != null -> "You were about to open $appName. ${Suggest.nextStep(manga!!)} takes about ${Suggest.stepMinutes(manga!!)} minutes."
                                else -> "You were about to open $appName."
                            },
                            color = C.Muted, textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(22.dp))
                        if (!night) manga?.let { m ->
                            Cover(m, Modifier.width(140.dp).height(200.dp).glow(accent, 24.dp, 0.55f).clip(RoundedCornerShape(20.dp)), emojiSize = 44)
                            Spacer(Modifier.height(14.dp))
                            Text(m.title, style = MaterialTheme.typography.titleLarge, color = C.Text, textAlign = TextAlign.Center)
                            Text(Progress.main(m), color = C.Muted)
                            Spacer(Modifier.height(20.dp))
                        }
                        Button(
                            onClick = {
                                applicationContext.appScope.launch { repo.prefs.addChoseHobby(); repo.checkAchievements() }
                                if (night) {
                                    startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish()
                                } else if (manga != null) lifecycleScope.launch { AppLinks.openMihon(this@InterceptActivity, mihonPkg, manga); finish() }
                                else { startActivity(Intent(this@InterceptActivity, MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW)); finish() }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = C.Bg),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (night) "🌙 Phone down" else if (manga != null) "📖 Read a chapter instead" else "✨ Find something better", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(vertical = 6.dp)) }
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = {
                            applicationContext.appScope.launch { repo.prefs.addChoseHobby(); repo.checkAchievements() }
                            startActivity(Intent(this@InterceptActivity, MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW))
                            finish()
                        }) { Text("Something else from my hobbies", color = C.Text) }
                        Spacer(Modifier.height(18.dp))
                        Text(
                            "Keep scrolling for 5 min",
                            color = C.Faint, fontSize = 13.sp,
                            modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                                applicationContext.appScope.launch { repo.prefs.setSnooze(System.currentTimeMillis() + 5 * 60_000L) }
                                finish()
                            }.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
