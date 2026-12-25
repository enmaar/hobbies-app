package com.hobbies.tracker.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.repo
import com.hobbies.tracker.story.Cinematic
import com.hobbies.tracker.story.Reader
import com.hobbies.tracker.story.ReaderMarks
import com.hobbies.tracker.story.Story
import com.hobbies.tracker.story.StoryRules
import com.hobbies.tracker.story.StoryView
import com.hobbies.tracker.ui.components.HCard
import com.hobbies.tracker.ui.components.PrimaryButton
import com.hobbies.tracker.ui.components.SecondaryButton
import com.hobbies.tracker.ui.fx.LocalMotion
import com.hobbies.tracker.ui.fx.Motion
import com.hobbies.tracker.ui.fx.MotionLevel
import com.hobbies.tracker.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * P6-02b (design §3.2, D426-D429): the story readers. Everything comes from [Story.visibleStory] (the spoiler wall)
 * through [Reader.book]; reading positions and "new" marks are device-local ([ReaderMarks], D253). The list page lives
 * in Settings › About › Story (shown once the story is on); the full-screen reader is hosted by the activity
 * ([StoryReaderHost]), never inside a scrolling list. Readers never trigger picture generation or any paid call: a
 * picture that is not on this phone yet shows a calm "picture on its way" frame and appears in place when it lands.
 */
object StoryReader {
    enum class Mode { NOVEL, MANGA, WATCH }
    data class Open(val id: String, val mode: Mode, val back: Mode = Mode.NOVEL)

    var open by mutableStateOf<Open?>(null)
    var book by mutableStateOf<Reader.Book?>(null)
        private set
    /** Hobbies Test hook commands for the open reader (scroll:<i>, next, skip, again, done, close, manga, novel, watch). */
    var command by mutableStateOf<String?>(null)

    /** Hobbies Test only: a made-up story in memory instead of the phone's canon (the hook; never in the real app). */
    @Volatile var viewForTest: StoryView? = null

    // Evidence counters for the test hook (never story text).
    @Volatile var opens = 0
    @Volatile var novelShown = 0
    @Volatile var mangaShown = 0
    @Volatile var panelsShown = 0
    @Volatile var picturesShown = 0
    @Volatile var pendingShown = 0
    @Volatile var watchStarts = 0
    @Volatile var watchEnds = 0
    @Volatile var skips = 0
    @Volatile var refused = 0
    @Volatile var lastStill = false
    @Volatile var lastAlt = ""
    @Volatile var lastIndex = -1
    @Volatile var shots = 0
    /** The motion level the open reader got (FULL, CALM or OFF). */
    @Volatile var level = ""

    suspend fun load(c: Context): Reader.Book {
        val view = (if (BuildConfig.IS_TEST) viewForTest else null)
            ?: runCatching { Story.visibleStory(c) }.getOrElse { StoryView(false, emptyList(), emptyList(), emptyList(), 0) }
        val titles = c.repo.allItemsOnce().associate { StoryRules.titleArc(it.id) to it.title }
        return Reader.book(view, titles::get, ReaderMarks.seen(c)).also { withContext(Dispatchers.Main) { book = it } }
    }

    /** Opens a chapter; null when it opened, else why not (a calm toast text). */
    suspend fun openChapter(c: Context, id: String, mode: Mode, back: Mode = Mode.NOVEL): String? {
        val b = book ?: load(c)
        if (b.chapter(id) == null) return "That chapter isn't here any more."
        if (mode == Mode.WATCH && Motion.driving(c.repo.prefs.get())) { refused++; return "Not while driving: the scene waits for you." }
        ReaderMarks.markSeen(c, id)
        if (mode != Mode.WATCH) ReaderMarks.setMode(c, if (mode == Mode.MANGA) "manga" else "novel")
        withContext(Dispatchers.Main) { open = Open(id, mode, back); opens++ }
        load(c)
        return null
    }

    fun close() { open = null }

    /** The ordinary export (design §3.2): plain text of the unlocked chapters, through Android's share sheet. */
    suspend fun share(c: Context, b: Reader.Book) {
        // Review A4: a file, not EXTRA_TEXT (a long story would not fit through Android's binder). Cache only, shared
        // through the app's own FileProvider path; it is overwritten on the next export.
        val uri = withContext(Dispatchers.IO) {
            val dir = java.io.File(c.cacheDir, "shared").apply { mkdirs() }
            val f = java.io.File(dir, "hobbies-story.txt").apply { writeText(Reader.export(b)) }
            androidx.core.content.FileProvider.getUriForFile(c, "${c.packageName}.files", f)
        }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "Hobbies story").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        c.startActivity(Intent.createChooser(send, "Export the story").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * The chapter pictures on this phone, decoded once while a reader is open. Only READY, showable library versions
 * (a picture still marked as a spoiler stays a "picture on its way" frame). Never downloads or generates anything.
 */
internal object StoryArt {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()
    var version by mutableIntStateOf(0)
        private set
    /** Bumped by [clear]: a decode that finishes after the reader closed is dropped (review A6/B6). */
    @Volatile private var gen = 0

    fun get(id: String): ImageBitmap? = cache[id]
    val ready: Set<String> get() = cache.keys.toSet()

    /**
     * Keeps exactly the open chapter's pictures (review A3/B3: memory stays bounded by one chapter), decoded at most
     * 1600 px on the long side.
     */
    suspend fun refresh(c: Context, ids: Collection<String>) = withContext(Dispatchers.IO) {
        val g = gen
        val keep = ids.toSet()
        if (cache.keys.removeAll { it !in keep }) withContext(Dispatchers.Main) { version++ }
        val want = keep.filter { !cache.containsKey(it) }
        if (want.isEmpty() || !Libraries.exists(c)) return@withContext
        val lib = Libraries.get(c)
        val rows = lib.rows().filter { it.assetId in want && it.state == DownloadState.READY && it.showable }.groupBy { it.assetId }
        var added = 0
        for ((id, vs) in rows) {
            val v = vs.maxBy { it.version }
            val f = lib.openReady(id, v.version) ?: continue
            var sample = 1
            while (maxOf(v.width, v.height) / sample > 1600) sample *= 2
            val bmp = runCatching { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) }.getOrNull() ?: continue
            coroutineContext.ensureActive()
            if (g != gen) return@withContext
            cache[id] = bmp.asImageBitmap(); added++
        }
        if (added > 0) withContext(Dispatchers.Main) { version++ }
    }

    fun clear() { gen++; cache.clear() }
}

// ================================================================================================ the list page

/**
 * D1055 (Hobbies Test only, `Story.engineAllowed`): a way to see the story pages on the test phone. "Start the story from now"
 * switches the stored engine on (after its checked safety copy, as the device checks do); from then on every session earns
 * its pages, written by the free mock writer (no AI, no network, nothing paid, nothing leaves the phone). "Write now" runs
 * three more passes at once. The real app never shows this (the engine is test-only).
 */
@Composable
private fun StoryTestSwitch(onNote: (String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { on = runCatching { com.hobbies.tracker.story.Story.engineStarted(ctx) }.getOrDefault(false) }
    fun run(start: Boolean) {
        if (busy) return
        busy = true
        onNote(if (start) "Starting… (a safety copy of the story comes first)" else "Writing…")
        scope.launch {
            val before = StoryReader.book?.chapters?.size ?: 0
            val msg = try {
                // Off the main thread, like the app's own story pass (review A M1).
                withContext(Dispatchers.Default) {
                    if (start && !com.hobbies.tracker.story.Story.engineOn(ctx)) "Can't start the story right now (a restore may be running)."
                    else {
                        repeat(3) { com.hobbies.tracker.story.Story.reconcile(ctx) }
                        on = com.hobbies.tracker.story.Story.engineStarted(ctx)
                        null
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e  // leaving the page is not an error
            } catch (e: Exception) {
                if (e !is com.hobbies.tracker.story.StoryError) com.hobbies.tracker.system.CrashLog.error(ctx, "story", e)
                "The story couldn't run: ${(e as? com.hobbies.tracker.story.StoryError)?.code ?: "error"}."
            }
            runCatching { StoryReader.load(ctx) }
            val added = (StoryReader.book?.chapters?.size ?: 0) - before
            onNote(msg ?: when {
                start -> "Story started. Log a session on a title: its opening page appears here (if not yet, tap Write now)."
                added > 0 -> "$added new to read."
                else -> "Nothing new to write yet."
            })
            busy = false
        }
    }
    Text("Test app only. Pages are written on this phone for free; nothing is sent or paid.", color = C.Muted, fontSize = 12.sp)
    when (on) {
        false -> PrimaryButton("Start the story from now", onClick = { run(true) }, enabled = !busy)
        true -> SecondaryButton("Write now", onClick = { run(false) }, enabled = !busy)
        null -> {}
    }
}

fun LazyListScope.storyReaderItems() {
    storySampleItems()  // P6-02a: Hobbies Test only (the real app adds nothing)
    item { StoryShelf() }
}

@Composable
private fun StoryShelf() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val marks by ReaderMarks.changesFlow.collectAsState()  // D580: observe the StateFlow
    LaunchedEffect(marks) { StoryReader.load(ctx) }
    val b = StoryReader.book
    var note by remember { mutableStateOf<String?>(null) }
    HCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Your story", color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            when {
                b == null -> Text("Opening…", color = C.Muted)
                !b.active -> Text("The story hasn't started yet.", color = C.Muted)
                b.chapters.isEmpty() -> Text("Nothing to read yet. Start a title: its first page is earned by your first session.", color = C.Muted)
                else -> Text(
                    if (b.newCount > 0) "${b.chapters.size} to read · ${b.newCount} new" else "${b.chapters.size} to read",
                    color = C.Muted,
                )
            }
            Reader.onTheWayLine(b?.onTheWay ?: 0)?.let { Text(it, color = C.Muted, fontSize = 13.sp) }
            if (com.hobbies.tracker.story.Story.engineAllowed) StoryTestSwitch(onNote = { note = it })
            note?.let { Text(it, color = C.Amber, fontSize = 13.sp, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
    }
    b?.shelves?.forEach { sh ->
        Spacer(Modifier.height(10.dp))
        HCard {
            Column {
                Text(sh.title, color = Color(0xFFFFE2A8), fontSize = 17.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 6.dp).semantics { heading() })
                sh.chapters.forEach { ch ->
                    Row(
                        Modifier.fillMaxWidth().clickable(onClickLabel = "Read") {
                            scope.launch {
                                val mode = if (ReaderMarks.mode(ctx) == "manga") StoryReader.Mode.MANGA else StoryReader.Mode.NOVEL
                                note = StoryReader.openChapter(ctx, ch.id, mode)
                            }
                        }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(ch.label, color = C.Text, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        if (ch.revised) Text("revised  ", color = C.Muted, fontSize = 12.sp)
                        if (ch.isNew) Text("New", color = C.Violet, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        else Text("Read ›", color = C.Muted, fontSize = 13.sp)
                    }
                }
            }
        }
    }
    if (b != null && b.chapters.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        SecondaryButton("Export as text", {
            // Final review: a full disk or a missing share app is a calm note, never a crash.
            scope.launch { runCatching { StoryReader.share(ctx, b) }.onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; note = "The export didn't work this time. Try again later." } }
        }, Modifier.fillMaxWidth())
    }
}

// ================================================================================================ the reader

/** The full-screen reader, hosted by the activity next to the vault reveal. Draws nothing while no chapter is open. */
@Composable
fun StoryReaderHost() {
    val o = StoryReader.open ?: return
    val ctx = LocalContext.current
    val b = StoryReader.book
    val ch = b?.chapter(o.id)
    if (b == null || ch == null) { LaunchedEffect(o) { StoryReader.close() }; return }
    // Pictures: loaded while open, checked again every few seconds so a picture that lands appears in place.
    LaunchedEffect(o.id) { while (true) { StoryArt.refresh(ctx, ch.assets); delay(4_000) } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { StoryArt.clear() } }
    val density = LocalDensity.current
    Dialog(
        onDismissRequest = { StoryReader.close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        // Review A1/B1: the host sits outside the app's ProvideMotion, so it works out the level itself (Remove
        // animations, Motion choice, night and driving), and hands the app's text size on (a Dialog has its own density).
        CompositionLocalProvider(LocalDensity provides density) { com.hobbies.tracker.ui.fx.ProvideMotion {
            val lvl = LocalMotion.current
            SideEffect { StoryReader.level = lvl.name }
            key(o.id, o.mode) {
                when (o.mode) {
                    StoryReader.Mode.NOVEL -> NovelPage(b, ch)
                    StoryReader.Mode.MANGA -> MangaPage(b, ch)
                    StoryReader.Mode.WATCH -> WatchPage(ch, o.back)
                }
            }
        } }
    }
}

@Composable
private fun ReaderBar(b: Reader.Book, ch: Reader.Chapter, mode: StoryReader.Mode) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val v = StoryArt.version
    val canWatch = remember(ch.id, v) { Reader.script(ch, StoryArt.ready) != null }
    Row(
        Modifier.fillMaxWidth().background(C.Overlay.copy(alpha = 0xE6 / 255f)).statusBarsPadding().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = { StoryReader.close() }) { Text("Close", color = C.Violet) }
        Text("${b.shelves.first { it.arc == ch.arc }.title} · ${ch.label}", color = C.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp,
            maxLines = 1, modifier = Modifier.weight(1f))
        val other = if (mode == StoryReader.Mode.MANGA) StoryReader.Mode.NOVEL else StoryReader.Mode.MANGA
        TextButton(onClick = { scope.launch { StoryReader.openChapter(ctx, ch.id, other) } }) {
            Text(if (other == StoryReader.Mode.MANGA) "Panels" else "Text", color = C.Violet)
        }
        if (canWatch) TextButton(onClick = { scope.launch { StoryReader.openChapter(ctx, ch.id, StoryReader.Mode.WATCH, back = mode)?.let { msg -> android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show() } } }) {
            Text("Watch", color = C.Violet)
        }
    }
}

/** Remembers the scroll place of a chapter on this phone (D253) and follows the test hook's scroll command. */
@Composable
private fun rememberPlace(id: String, manga: Boolean): androidx.compose.foundation.lazy.LazyListState {
    val ctx = LocalContext.current
    val restored = remember(id, manga) { ReaderMarks.position(ctx, id, manga) }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = restored)
    // Review B5: nothing is saved until the list really stands at the restored place or the reader scrolled, so a
    // first layout with short "on its way" frames (which the list may clamp) never moves the saved place back.
    var settled by remember(id, manga) { mutableStateOf(restored == 0) }
    LaunchedEffect(state) {
        snapshotFlow { state.firstVisibleItemIndex to state.isScrollInProgress }.collect { (i, moving) ->
            StoryReader.lastIndex = i
            if (!settled && (i == restored || moving)) settled = true
            if (settled) ReaderMarks.setPosition(ctx, id, manga, i)
        }
    }
    LaunchedEffect(StoryReader.command) {
        val cmd = StoryReader.command ?: return@LaunchedEffect
        if (cmd.startsWith("scroll:")) cmd.removePrefix("scroll:").toIntOrNull()?.let { settled = true; state.scrollToItem(it) }
        // Review B7: a command meant for the player is never kept for later.
        StoryReader.command = null
    }
    return state
}

@Composable
private fun ChapterEnd(b: Reader.Book, ch: Reader.Chapter, mode: StoryReader.Mode) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val all = b.chapters
    val i = all.indexOfFirst { it.id == ch.id }
    val next = all.getOrNull(i + 1)
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("End of ${ch.label.lowercase()}", color = C.Muted, fontSize = 13.sp)
        if (next != null) PrimaryButton("Next: ${if (next.arc == ch.arc) next.label else b.shelves.first { it.arc == next.arc }.title}", {
            scope.launch { StoryReader.openChapter(ctx, next.id, mode) }
        }, Modifier.fillMaxWidth())
        else Reader.onTheWayLine(b.onTheWay)?.let { Text(it, color = C.Muted, fontSize = 13.sp, textAlign = TextAlign.Center) }
    }
}

@Composable
private fun NovelPage(b: Reader.Book, ch: Reader.Chapter) {
    androidx.activity.compose.BackHandler { StoryReader.close() }
    SideEffect { StoryReader.novelShown++ }
    val state = rememberPlace(ch.id, manga = false)
    Column(Modifier.fillMaxSize().background(Color(0xFF14101B))) {
        ReaderBar(b, ch, StoryReader.Mode.NOVEL)
        LazyColumn(state = state, modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            item {
                Column(Modifier.padding(top = 16.dp, bottom = 18.dp)) {
                    Text(b.shelves.first { it.arc == ch.arc }.title, color = C.Muted, fontSize = 14.sp, letterSpacing = 2.sp)
                    Text(ch.label, color = Color(0xFFFFE2A8), fontSize = 28.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { heading() })
                    if (ch.revised) Text("This chapter was revised; the older text is kept.", color = C.Muted, fontSize = 12.sp)
                }
            }
            items(ch.paragraphs) { p ->
                Text(p, color = Color(0xFFEDE6F4), fontSize = 18.sp, lineHeight = 29.sp, fontFamily = FontFamily.Serif, modifier = Modifier.padding(bottom = 16.dp))
            }
            item { ChapterEnd(b, ch, StoryReader.Mode.NOVEL) }
            item { Spacer(Modifier.fillParentMaxHeight(0.6f)) }
        }
    }
}

@Composable
private fun MangaPage(b: Reader.Book, ch: Reader.Chapter) {
    androidx.activity.compose.BackHandler { StoryReader.close() }
    var ui by remember { mutableStateOf(true) }
    val v = StoryArt.version
    val rows = remember(ch.id) { Reader.mangaRows(ch.panels) }
    val state = rememberPlace(ch.id, manga = true)
    SideEffect { StoryReader.mangaShown++ }
    Box(Modifier.fillMaxSize().background(Color(0xFF07050B))) {
        // Review A5: a plain tap gesture (no click semantics), so TalkBack still reads every panel on its own; with
        // TalkBack the bar can simply stay.
        LazyColumn(state = state, modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { ui = !ui } }) {
            item { Spacer(Modifier.statusBarsPadding().height(56.dp)) }
            itemsIndexed(rows) { _, row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { p -> MangaPanel(p, v, Modifier.weight(1f)) }
                }
            }
            item { ChapterEnd(b, ch, StoryReader.Mode.MANGA) }
            item { Spacer(Modifier.fillParentMaxHeight(0.6f)) }
        }
        if (ui) Box(Modifier.align(Alignment.TopCenter)) { ReaderBar(b, ch, StoryReader.Mode.MANGA) }
    }
}

@Composable
private fun MangaPanel(p: Reader.Panel, artVersion: Int, modifier: Modifier) {
    val img = remember(p.asset, artVersion) { p.asset?.let { StoryArt.get(it) } }
    SideEffect {
        StoryReader.panelsShown++; StoryReader.lastAlt = p.alt
        if (p.asset != null || p.waiting) { if (img != null) StoryReader.picturesShown++ else StoryReader.pendingShown++ }
    }
    Column(modifier.semantics(mergeDescendants = true) {}) {
        when {
            p.asset == null && !p.waiting -> Unit
            img != null -> Image(img, p.pictureLabel, Modifier.fillMaxWidth().aspectRatio(img.width / img.height.toFloat()).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
            else -> PictureOnItsWay(p.pictureLabel)
        }
        p.caption?.let { cap ->
            // D253: the words are the app's own text (scales with the app text size, read by TalkBack), never in the picture.
            Text(cap, color = Color(0xFF2A2233), fontSize = 16.sp, lineHeight = 23.sp, fontFamily = FontFamily.Serif, fontStyle = FontStyle.Italic,
                modifier = Modifier.fillMaxWidth().padding(top = if (p.asset == null && !p.waiting) 0.dp else 6.dp)
                    .background(Color(0xFFF5ECD7), RoundedCornerShape(4.dp)).border(1.5.dp, Color(0xFF2A2233), RoundedCornerShape(4.dp)).padding(10.dp))
        }
    }
}

/** A calm frame where a chapter picture has not arrived yet: the words are there, the picture appears in place later. */
@Composable
private fun PictureOnItsWay(label: String) {
    val t = remember { Animatable(0f) }
    val moving = LocalMotion.current == MotionLevel.FULL
    LaunchedEffect(moving) { if (moving) while (true) { t.snapTo(0f); t.animateTo(1f, tween(1800, easing = LinearEasing)) } }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(6.dp)).background(Color(0xFF1D2330)).border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val x = size.width * (t.value * 1.6f - 0.3f)
            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color(0x14FFFFFF), Color.Transparent), x - size.width * 0.2f, x + size.width * 0.2f))
        }
        Text("Picture on its way", color = C.Muted, fontSize = 13.sp, modifier = Modifier.semantics { contentDescription = "$label, on its way" })
    }
}

// ================================================================================================ the cinematic player

/**
 * The chapter as a short local cinematic (design §3.2): slow camera moves over its pictures, fades, a few fireflies,
 * the words typed in. Skip always; Remove animations or calm motion = still panels, tap for the next. No sound, no
 * narration, nothing generated: watching again sends nothing and costs nothing.
 */
@Composable
private fun WatchPage(ch: Reader.Chapter, back: StoryReader.Mode) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun leave() { scope.launch { StoryReader.openChapter(ctx, ch.id, back) } }
    // Review A2/B2: the chapter's pictures are loaded first (bounded wait), then the script is built from what is here.
    var loaded by remember(ch.id) { mutableStateOf<Cinematic.Script?>(null) }
    LaunchedEffect(ch.id) {
        kotlinx.coroutines.withTimeoutOrNull(5_000) { StoryArt.refresh(ctx, ch.assets) }
        loaded = Reader.script(ch, StoryArt.ready)
        if (loaded == null) leave()
    }
    val script = loaded
    if (script == null) { Box(Modifier.fillMaxSize().background(Color(0xFF0B0812))); return }
    val still = LocalMotion.current != MotionLevel.FULL
    val clock = remember { mutableLongStateOf(0L) }
    var shift by remember { mutableLongStateOf(0L) }
    var run by remember { mutableIntStateOf(0) }
    var ended by remember { mutableStateOf(false) }
    var stillIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(run, still) {
        StoryReader.watchStarts++; StoryReader.lastStill = still; StoryReader.shots = script.shots.size
        if (still) return@LaunchedEffect
        ended = false; shift = 0L; clock.longValue = 0L
        val t0 = withFrameMillis { it }
        while (true) {
            val now = withFrameMillis { it }
            clock.longValue = now - t0 + shift
            if (clock.longValue >= script.totalMs) { clock.longValue = script.totalMs; ended = true; StoryReader.watchEnds++; break }
        }
    }
    val frame: () -> Cinematic.Frame = { if (still) Cinematic.still(script, stillIndex) else Cinematic.frame(script, clock.longValue) }
    val index by remember(still) { derivedStateOf { if (still) stillIndex else Cinematic.shotAt(script, clock.longValue) } }
    val sh = script.shots[index]
    SideEffect { StoryReader.lastAlt = sh.alt }
    fun skip() { if (!ended) { StoryReader.skips++; if (still) { ended = true; StoryReader.watchEnds++ } else shift += script.totalMs - clock.longValue } }
    fun next() {
        if (ended) return
        if (still) { if (stillIndex < script.shots.lastIndex) stillIndex++ else { ended = true; StoryReader.watchEnds++ } }
        else shift += Cinematic.nextShotStart(script, clock.longValue) - clock.longValue
    }
    fun again() { stillIndex = 0; ended = false; run++ }
    LaunchedEffect(StoryReader.command) {
        when (StoryReader.command) { "next" -> next(); "skip" -> skip(); "again" -> if (ended) again(); "done" -> if (ended) leave(); else -> Unit }
        StoryReader.command = null
    }
    androidx.activity.compose.BackHandler { if (ended) leave() else skip() }
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0812)).clickable(remember { MutableInteractionSource() }, null, onClickLabel = if (still) "Next panel" else "Next shot") { next() }) {
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = sh.alt }) {
            val f = frame()
            drawShot(script, f, (if (still) 2000 else f.localMs) / 1000f, art = StoryArt::get, softArt = { null })
        }
        SceneTexts(sh, frame, still)
        Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)) {
            if (!ended) TextButton(onClick = { skip() }) { Text("Skip", color = Color.White.copy(alpha = 0.85f)) }
        }
        if (still && !ended) Text("Panel ${stillIndex + 1} of ${script.shots.size} · tap for the next one", color = Color.White.copy(alpha = 0.7f),
            fontSize = 12.sp, modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(16.dp))
        if (ended) EndCard(onAgain = { again() }, onDone = { leave() }, line = "It stays here to read. Watching again sends nothing and costs nothing.")
    }
}
