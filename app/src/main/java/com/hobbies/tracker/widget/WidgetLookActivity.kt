package com.hobbies.tracker.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hobbies.tracker.appScope
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.components.ChoiceRow
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.Note
import com.hobbies.tracker.ui.components.SettingRow
import com.hobbies.tracker.ui.components.StatusPill
import com.hobbies.tracker.ui.components.Status
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.HobbiesTheme
import kotlinx.coroutines.launch

/**
 * P7-07 (D462): "How should this widget look?" Opens when a widget with looks is added (optional on Android 12+, where
 * Cozy dark is simply kept) and from the widget's own settings (long-press › the pencil, `reconfigurable`). Leaving
 * without a pick keeps the widget as it is: the result is OK from the start, so a back press never removes a new widget.
 */
class WidgetLookActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val kind = if (id == AppWidgetManager.INVALID_APPWIDGET_ID) null else WidgetLooks.kindOf(this, id)
        if (kind == null) { setResult(RESULT_CANCELED); finish(); return }
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        // Review F6: Android 8–11 wait for the configure screen to draw a new widget: draw it now, in its current look.
        applicationContext.appScope.launch { WidgetLooks.refresh(applicationContext, id) }
        setContent {
            HobbiesTheme {
                val scope = rememberCoroutineScope()
                var current by remember { mutableStateOf<WidgetStyle?>(null) }
                LaunchedEffect(id) { current = WidgetLooks.get(this@WidgetLookActivity, id) }
                LazyColumn(Modifier.fillMaxSize().background(C.Bg).padding(horizontal = 16.dp)) {
                    item {
                        androidx.compose.material3.Text("How should this ${kind.label} widget look?", color = C.Text, fontSize = 20.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp))
                    }
                    items(kind.looks) { look ->
                        SettingRow(look.label, look.blurb, onClick = {
                            scope.launch {
                                WidgetLooks.set(this@WidgetLookActivity, id, look)
                                finish()
                            }
                        }) { if (look == current) StatusPill("Now", Status.INFO) }
                    }
                    item { Note("Only this widget changes. You can change it again from Settings › Widgets & shortcuts.", Modifier.padding(vertical = 12.dp)) }
                }
            }
        }
    }
}

/** The look chips for one widget (the "One moment" set-up screen and Settings › Widgets). */
@Composable
fun LookChoices(title: String, kind: WidgetKind, current: WidgetStyle, onPick: (WidgetStyle) -> Unit) {
    val looks = kind.looks
    ChoiceRow(title, (if (current in looks) current else WidgetStyle.DEFAULT).blurb, looks.map { it.label }, looks.indexOf(current).coerceAtLeast(0)) { onPick(looks[it]) }
}

/**
 * Settings › Widgets & shortcuts: every widget on the home screen that has looks, each with its own look (D282: only
 * that widget changes). Works on every launcher, also where a widget can't be reconfigured from the home screen.
 */
@Composable
fun PlacedWidgetLooks() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var placed by remember { mutableStateOf<List<Triple<Int, WidgetKind, WidgetStyle>>?>(null) }
    var moments by remember { mutableStateOf<Map<Int, com.hobbies.tracker.data.Moment>>(emptyMap()) }
    LaunchedEffect(Unit) {
        val p = WidgetLooks.placed(ctx)
        // A tile is named by its moment ("One moment · Quick").
        moments = p.filter { it.second == WidgetKind.MOMENT }.mapNotNull { (id, _, _) -> ctx.repo.prefs.widgetMoment(id)?.let { id to it } }.toMap()
        placed = p
    }
    val list = placed ?: return
    HCard {
        com.hobbies.tracker.ui.components.CardTitle("Widget looks", "Cozy dark is the default. Each widget can have its own look.")
        if (list.isEmpty()) Note("No Hobbies widget with looks is on your home screen yet. Add \"Now\", \"One moment\", \"All moments\" or \"Streak\".")
        val counts = list.groupingBy { it.second }.eachCount()
        val seen = HashMap<WidgetKind, Int>()
        list.forEach { (id, kind, look) ->
            val n = seen.merge(kind, 1, Int::plus) ?: 1
            val name = kind.label + (moments[id]?.let { " · ${it.label}" } ?: if ((counts[kind] ?: 0) > 1) " ($n)" else "")
            Column {
                LookChoices(name, kind, look) { pick ->
                    scope.launch {
                        if (WidgetLooks.set(ctx, id, pick)) placed = list.map { if (it.first == id) Triple(id, kind, pick) else it }
                    }
                }
            }
        }
    }
}
