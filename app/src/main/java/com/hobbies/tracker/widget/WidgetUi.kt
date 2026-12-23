package com.hobbies.tracker.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.padding
import androidx.glance.layout.height
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.hobbies.tracker.MainActivity
import com.hobbies.tracker.R
import com.hobbies.tracker.appScope
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.repo
import com.hobbies.tracker.system.AppLinks
import com.hobbies.tracker.system.Launcher
import com.hobbies.tracker.system.OpenAppActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val WBg = Color(0xFF130F1A)
internal val WCard = Color(0xFF1E1828)
internal val WText = Color(0xFFF3EEF8)
internal val WMuted = Color(0xFFA79DB5)
internal val WFaint = Color(0xFF8F86A3)
internal val WAmber = Color(0xFFFFB454)

internal fun cp(c: Color) = ColorProvider(c)

internal fun style(color: Color, size: Int, bold: Boolean = false) =
    TextStyle(color = cp(color), fontSize = size.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)

internal fun openItemIntent(c: Context, id: Long?): Intent =
    Intent(c, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        id?.let { putExtra(MainActivity.EXTRA_ITEM, it) }
        // A unique data URI keeps each row's tap separate.
        data = android.net.Uri.parse("hobbies://item/${id ?: 0}")
    }

internal fun whatNowIntent(c: Context): Intent =
    Intent(c, MainActivity::class.java).setAction(MainActivity.ACTION_WHAT_NOW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/** Tap on a cover: straight into Listen, Mihon (recently read) or Nuvio (the show's page) when that's where the hobby happens. */
internal fun externalIntent(c: Context, m: Moment, s: Settings, itemId: Long? = null): Intent? = when (m) {
    Moment.CAR -> Launcher.launchIntent(c, s.listenPackage)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    Moment.QUICK -> if (Launcher.isInstalled(c, s.mihonPackage)) OpenAppActivity.intent(c, m, itemId) else null
    Moment.BEDTIME -> if (AppLinks.nuvioPackage(c) != null) OpenAppActivity.intent(c, m, itemId) else null
    else -> null
}

internal fun coverAction(c: Context, item: Item, s: Settings): Action =
    actionStartActivity(externalIntent(c, item.moment, s, item.id) ?: openItemIntent(c, item.id))

internal fun plusAction(item: Item): Action = actionRunCallback<PlusOneAction>(actionParametersOf(PlusOneAction.KEY to item.id))

/** P7-09 A11Y-2: the smallest thing a finger has to hit (home-screen widgets get no touch expansion). */
internal val WidgetTouch = 48.dp

/**
 * The round +1. P7-09 A11Y-2: the circle keeps its size and look, but sits in a clickable box of at least 48 dp, and
 * TalkBack hears "Add 1 chapter to <title>".
 */
@Composable
internal fun PlusCircle(item: Item, accent: Color, size: Dp = 40.dp, clickable: Boolean = true, ink: Color = WBg) {
    // [clickable] false: only the look (the caller lays its own 48 dp touch box over it, MomentWidget).
    if (!clickable) {
        Box(modifier = GlanceModifier.size(size).cornerRadius(size / 2).background(accent), contentAlignment = Alignment.Center) {
            Image(ImageProvider(R.drawable.ic_plus), contentDescription = null, colorFilter = ColorFilter.tint(cp(ink)), modifier = GlanceModifier.size(size * 0.55f))
        }
        return
    }
    val hit = if (size < WidgetTouch) WidgetTouch else size
    Box(modifier = GlanceModifier.size(hit).clickable(plusAction(item)), contentAlignment = Alignment.Center) {
        Box(modifier = GlanceModifier.size(size).cornerRadius(size / 2).background(accent), contentAlignment = Alignment.Center) {
            Image(ImageProvider(R.drawable.ic_plus), contentDescription = com.hobbies.tracker.ui.screens.plusSpoken(item.type.plusLabel, item.title),
                colorFilter = ColorFilter.tint(cp(ink)), modifier = GlanceModifier.size(size * 0.55f))
        }
    }
}

/** Undo after a +1. P7-09 A11Y-2: the pill keeps its look inside a 48 dp tall clickable box. */
@Composable
internal fun UndoPill(label: String?, accent: Color) {
    Box(modifier = GlanceModifier.height(WidgetTouch).clickable(actionRunCallback<UndoAction>()), contentAlignment = Alignment.Center) {
        Box(
            modifier = GlanceModifier.cornerRadius(14.dp).background(accent.copy(alpha = 0.22f)).padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("✓ ${label ?: "Added"} · Undo", style = style(accent, 12, true), maxLines = 1)
        }
    }
}

class PlusOneAction : ActionCallback {
    companion object { val KEY = ActionParameters.Key<Long>("item") }

    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[KEY] ?: return
        context.repo.plusOne(id)
        // Hide the Undo button again after a little while.
        context.appScope.launch { delay(12_500); context.repo.prefs.touchWidget() }
    }
}

class UndoAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        context.repo.undoLast()
        context.repo.prefs.touchWidget()
    }
}
