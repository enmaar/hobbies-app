package com.hobbies.tracker.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.Text
import com.hobbies.tracker.appScope
import com.hobbies.tracker.system.BlockerSwitch
import com.hobbies.tracker.system.ScrollCatcherService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Is the Shorts blocker running? Set by the service itself when it starts and stops. */
object BlockerStatus {
    val on = MutableStateFlow<Boolean?>(null)

    fun set(c: Context, value: Boolean) {
        on.value = value
        val app = c.applicationContext
        app.appScope.launch { runCatching { if (GlanceAppWidgetManager(app).getGlanceIds(BlockerWidget::class.java).isNotEmpty()) BlockerWidget().updateAll(app) } }
    }
}

/**
 * One big button on the home screen: WORKING (green) or PAUSED (red).
 * Working: tap to pause before opening a bank app. Paused: tap to turn the blocker back on.
 */
class BlockerWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Single

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = ScrollCatcherService.isEnabled(context)
        provideContent {
            val live by BlockerStatus.on.collectAsState()
            GlanceTheme { Content(live ?: initial) }
        }
    }

    @Composable
    private fun Content(working: Boolean) {
        val c = LocalContext.current
        val bg = if (working) Color(0xFF1F8F4E) else Color(0xFFC62828)
        // Always a screen of ours, which pauses, or turns back on (one tap with the permission, else the Accessibility switch).
        val action = actionStartActivity(android.content.Intent(c, com.hobbies.tracker.system.BlockerToggleActivity::class.java))
        Column(
            modifier = GlanceModifier.fillMaxSize().cornerRadius(22.dp).background(bg).clickable(action).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(if (working) "🛡 WORKING" else "⏸ PAUSED", style = style(Color.White, 20, true), maxLines = 1)
            Text(if (working) "Tap to pause for banking" else "Tap to turn back on", style = style(Color(0xE6FFFFFF), 11), maxLines = 1)
        }
    }
}

class ToggleBlockerAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        if (ScrollCatcherService.isEnabled(context)) BlockerSwitch.pause(context) else BlockerSwitch.resume(context)
        // Android takes a moment to switch the service; then show the real state.
        delay(700)
        BlockerStatus.set(context, ScrollCatcherService.isEnabled(context))
    }
}

class BlockerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = BlockerWidget()
}
