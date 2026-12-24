package com.hobbies.tracker.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Progress
import com.hobbies.tracker.data.Snapshot
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import com.hobbies.tracker.ui.components.Cover
import com.hobbies.tracker.ui.components.glow
import com.hobbies.tracker.ui.theme.C
import com.hobbies.tracker.ui.theme.accent
import com.hobbies.tracker.widget.CoverCache
import java.io.File
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/**
 * The Hall of fame's titles: finished, of one moment (all when [filter] is null), newest finish first. P7-05d (D730): the
 * web shows the same list (web/fame.js `hallOfFame`, shared cases test-fixtures/p7-05d/web-cases-4.json).
 */
fun hallOfFame(all: List<Item>, filter: Moment?): List<Item> =
    all.filter { it.status == Status.FINISHED && (filter == null || it.moment == filter) }.sortedByDescending { it.finishedAt ?: 0L }

/** The Hall of fame's average stars, or null when no finished title is rated. */
fun hallOfFameAverage(done: List<Item>): Double? = done.mapNotNull { it.rating }.takeIf { it.isNotEmpty() }?.average()

/** Every finished title as a shelf of covers, with your stars. */
@Composable
fun HallOfFameScreen(onBack: () -> Unit, onOpenItem: (Long) -> Unit) {
    val ctx = LocalContext.current
    val all by ctx.repo.allItems.collectAsState(initial = emptyList())
    var filter by remember { mutableStateOf<Moment?>(null) }
    val done = hallOfFame(all, filter)
    Box(Modifier.fillMaxSize().background(C.Bg)) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.statusBarsPadding(),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.Text) }
                        Text("🏆 Hall of fame", style = MaterialTheme.typography.headlineMedium, color = C.Text)
                    }
                    Text("${done.size} finished" + (hallOfFameAverage(done)?.let { " · average ${"%.1f".format(it)}★" } ?: ""), color = C.Muted, modifier = Modifier.padding(start = 12.dp))
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("All") })
                        Moment.entries.forEach { m ->
                            FilterChip(
                                selected = filter == m, onClick = { filter = if (filter == m) null else m }, label = { Text(m.emoji) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = m.accent.copy(alpha = 0.25f)),
                            )
                        }
                    }
                }
            }
            if (done.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text("Nothing here yet. Your first finished title will shine here.", color = C.Muted, modifier = Modifier.padding(24.dp))
            }
            items(done, key = { it.id }) { i -> FameTile(i) { onOpenItem(i.id) } }
        }
    }
}

@Composable
private fun FameTile(i: Item, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick)) {
        Cover(i, Modifier.fillMaxWidth().aspectRatio(0.68f).glow(i.moment.accent, 8.dp, if ((i.rating ?: 0) >= 5) 0.5f else 0.2f).clip(RoundedCornerShape(14.dp)), emojiSize = 30)
        Spacer(Modifier.height(6.dp))
        Text(i.title, color = C.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        i.rating?.let { Text("★".repeat(it), color = C.Amber, fontSize = 12.sp) }
        i.note?.let { Text("“$it”", color = C.Faint, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}

/** A pretty card of your month, ready to save or share. */
@Composable
fun RecapScreen(onBack: () -> Unit, onSwitch: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val snap by ctx.repo.snapshot.collectAsState(initial = null)
    var monthsBack by remember { mutableIntStateOf(0) }
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    // P6-10: months by game day (00:00-04:00 on the 1st still belongs to the month before), like the recap's counts.
    val base = snap?.let { YearMonth.from(it.gameDayOf(System.currentTimeMillis())) } ?: YearMonth.now()
    val month = base.minusMonths(monthsBack.toLong())
    // P4-04 closeout (D117): redrawn when the save changes (not only its counts) and every minute, so a record dated
    // later counts once its time has come.
    val tick = minuteTicker()
    LaunchedEffect(snap, monthsBack, tick) {
        val s = snap ?: return@LaunchedEffect
        bmp = Recap.draw(ctx, s, month)
    }
    val body: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            (0..2).forEach { n ->
                val m = base.minusMonths(n.toLong())
                FilterChip(selected = monthsBack == n, onClick = { monthsBack = n }, label = { Text(m.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())) })
            }
        }
        bmp?.let { b ->
            Image(b.asImageBitmap(), contentDescription = "Recap for $month", modifier = Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height).clip(RoundedCornerShape(20.dp)))
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { Recap.share(ctx, b, month) },
                colors = ButtonDefaults.buttonColors(containerColor = C.Violet, contentColor = C.Bg),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save or share", fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(24.dp))
    }
    // Restyle (D908): in a new skin the month card is the Month part of the one Recap page.
    if (Mythic.on) {
        MythicPage("Recap", onBack) { top ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = top + 6.dp, bottom = 16.dp)) {
                RecapTabs(RecapTabs.MONTH, onSwitch)
                body()
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().background(C.Bg).statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.Text) }
            Text("📅 Monthly recap", style = MaterialTheme.typography.headlineMedium, color = C.Text)
        }
        body()
    }
}

object Recap {
    suspend fun draw(c: Context, s: Snapshot, month: YearMonth): Bitmap {
        // P6-10 (P6-10p review): months by game day, like the year in review, so 00:00-04:00 on the 1st counts for the
        // month before in both places.
        fun inMonth(t: Long) = YearMonth.from(s.gameDayOf(t)) == month
        // P4-04 review round 1 (D117): the monthly recap leaves out logs and finishes dated later than now, like Stats.
        val now = System.currentTimeMillis()
        val logs = com.hobbies.tracker.data.Wellbeing.notFuture(s.logs, now).filter { inMonth(it.at) }
        val finished = s.items.filter { com.hobbies.tracker.data.Wellbeing.finishedBy(it, now) && inMonth(it.finishedAt!!) }.sortedBy { it.finishedAt }
        val perMoment = Moment.entries.associateWith { m -> logs.filter { it.moment == m }.sumOf { it.minutes } }.filterValues { it > 0 }
        val total = logs.sumOf { it.minutes }
        val days = logs.map { s.gameDayOf(it.at) }.toSet().size
        val chapters = logs.filter { it.type == com.hobbies.tracker.data.MediaType.MANGA }.sumOf { it.units }.toInt()
        val episodes = logs.filter { it.type == com.hobbies.tracker.data.MediaType.ANIME || it.type == com.hobbies.tracker.data.MediaType.SERIES }.sumOf { it.units }.toInt()
        val gameH = logs.filter { it.type == com.hobbies.tracker.data.MediaType.GAME }.sumOf { it.units }

        val w = 1080; val h = 1350
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF1E1436.toInt(), 0xFF0D0A12.toInt(), Shader.TileMode.CLAMP) })
        cv.drawCircle(w * 0.9f, 80f, 520f, Paint().apply { shader = RadialGradient(w * 0.9f, 80f, 520f, 0x66FF7AB6, 0x00FF7AB6, Shader.TileMode.CLAMP) })
        cv.drawCircle(80f, h * 0.75f, 600f, Paint().apply { shader = RadialGradient(80f, h * 0.75f, 600f, 0x44A78BFA, 0x00A78BFA, Shader.TileMode.CLAMP) })
        fun p(size: Float, color: Int, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT }
        val pad = 80f
        cv.drawText("MY HOBBY MONTH", pad, 140f, p(34f, 0xFFA79DB5.toInt(), true).apply { letterSpacing = 0.15f })
        cv.drawText("${month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${month.year}", pad, 230f, p(84f, 0xFFF3EEF8.toInt(), true))
        cv.drawText(Progress.duration(total), pad, 380f, p(120f, 0xFFFFB454.toInt(), true))
        cv.drawText(com.hobbies.tracker.data.Wellbeing.monthSubtitle(days), pad, 440f, p(34f, 0xFFA79DB5.toInt()))

        // Bars per moment
        var y = 530f
        val top = (perMoment.values.maxOrNull() ?: 1).toFloat()
        perMoment.entries.sortedByDescending { it.value }.forEach { (m, min) ->
            cv.drawText("${m.emoji}  ${m.label}", pad, y, p(34f, 0xFFF3EEF8.toInt()))
            cv.drawText(Progress.duration(min), w - pad, y, p(34f, 0xFFA79DB5.toInt()).apply { textAlign = Paint.Align.RIGHT })
            val barW = (w - 2 * pad) * (min / top)
            cv.drawRoundRect(RectF(pad, y + 16f, w - pad, y + 34f), 9f, 9f, Paint().apply { color = 0x1FFFFFFF })
            cv.drawRoundRect(RectF(pad, y + 16f, pad + barW, y + 34f), 9f, 9f, Paint().apply { color = m.color.toInt() })
            y += 86f
        }
        if (perMoment.isEmpty()) { cv.drawText("A quiet month. The next one is yours.", pad, y, p(36f, 0xFFA79DB5.toInt())); y += 80f }

        // Little facts
        val facts = listOfNotNull(
            chapters.takeIf { it > 0 }?.let { "📖 $it manga chapters" },
            episodes.takeIf { it > 0 }?.let { "🌙 $it episodes" },
            gameH.takeIf { it > 0.0 }?.let { "🎮 ${"%.0f".format(it)} hours of games" },
            "🔥 best streak ${s.bestStreak} days",
        )
        y += 10f
        facts.chunked(2).forEach { row ->
            row.forEachIndexed { n, f -> cv.drawText(f, pad + n * (w - 2 * pad) / 2, y, p(32f, 0xFFF3EEF8.toInt())) }
            y += 56f
        }

        // Finished covers
        if (finished.isNotEmpty()) {
            y += 20f
            cv.drawText("FINISHED", pad, y, p(30f, 0xFFA79DB5.toInt(), true).apply { letterSpacing = 0.15f })
            y += 24f
            val cw = 200f; val ch = 300f
            finished.take(4).forEachIndexed { n, it ->
                val x = pad + n * (cw + 30f)
                val r = RectF(x, y, x + cw, y + ch)
                val url = it.coverUrl ?: it.bannerUrl
                val cover = url?.let { u -> CoverCache.get(c, u) }
                if (cover != null) {
                    val save = cv.save()
                    val path = android.graphics.Path().apply { addRoundRect(r, 24f, 24f, android.graphics.Path.Direction.CW) }
                    cv.clipPath(path)
                    cv.drawBitmap(cover, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
                    cv.restoreToCount(save)
                } else cv.drawRoundRect(r, 24f, 24f, Paint().apply { color = it.moment.color.toInt() and 0x66FFFFFF })
                it.rating?.let { st -> cv.drawText("★".repeat(st), x, y + ch + 44f, p(30f, 0xFFFFB454.toInt())) }
            }
        }
        cv.drawText("Hobbies · swap a scroll for a story", pad, h - 60f, p(28f, 0xFF8F86A3.toInt()))
        return b
    }

    fun share(c: Context, b: Bitmap, month: YearMonth) {
        runCatching {
            val dir = File(c.cacheDir, "shared").apply { mkdirs() }
            val f = File(dir, "hobbies-$month.png")
            f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
            val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            c.startActivity(Intent.createChooser(send, "Your hobby month").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

