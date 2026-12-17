package com.hobbies.tracker.system

import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.discovery.Discover
import com.hobbies.tracker.rituals.RitualEngine
import com.hobbies.tracker.rituals.Rituals
import com.hobbies.tracker.story.ReaderMarks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * D580 (P5-15 DEFERRED, "MUST before release"): the start-up crash class fixed in [QuietHours] (D437).
 * A Compose snapshot state made inside a lazily created `object` that is first touched off the main thread (a worker,
 * a background coroutine at start-up, a test hook) and then read by a composition whose snapshot was taken earlier
 * crashes: "Reading a state that was created after the snapshot was taken". Code outside the `ui` package keeps its
 * shared state in a plain StateFlow; screens observe it with collectAsState.
 *
 * Cheap guard: a source scan. Any snapshot-state constructor outside `ui/` that is not inside a `remember` on the same
 * line fails, unless the file is on the short allow-list below with its reason.
 */
class NoSnapshotStateInObjectsTest {
    private val roots = listOf(File("src/main/java/com/hobbies/tracker"), File("src/debug/java/com/hobbies/tracker"))

    /**
     * Lines allowed to hold snapshot state outside `ui/`, with why they are safe. Keep this list short. Exact lines, not
     * whole files (review B2): an `object` added to an allowed file later is still caught.
     */
    private val allowed = mapOf(
        // Instance fields of the Activity: made on the main thread when Android creates the Activity, never in an object.
        "MainActivity.kt" to setOf(
            "private var pendingWhatNow by mutableStateOf(false)",
            "private var pendingItem by mutableStateOf<Long?>(null)",
            "private var pendingRoute by mutableStateOf<String?>(null)",
            "private var pendingShare by mutableStateOf<String?>(null)",
            "private var pendingQuick by mutableStateOf<Int?>(null)",
        ),
    )

    /** A real `remember { … }` / `rememberSaveable(…)` call on the line, never the bare word in a name or comment. */
    private val remembered = Regex("""\bremember(Saveable)?\s*[({<]""")

    /** The code part of a line: a trailing `//` comment never hides or adds a hit (review A2/B1). */
    private fun code(l: String) = l.substringBefore("//")

    /** True when [line] makes snapshot state outside a `remember`. */
    private fun flagged(line: String): Boolean {
        val c = code(line)
        val m = maker.find(c) ?: return false
        val r = remembered.find(c)
        return r == null || r.range.first > m.range.first
    }

    private val maker = Regex("""\b(mutableStateOf|mutableIntStateOf|mutableLongStateOf|mutableFloatStateOf|mutableDoubleStateOf|mutableStateListOf|mutableStateMapOf|derivedStateOf)\s*[(<{]""")

    @Test fun noSnapshotStateOutsideUiCode() {
        // Both roots must exist (review B3): a moved folder must fail, never silently stop being scanned.
        roots.forEach { assertTrue("source folder not found (run from the app module): $it", it.isDirectory) }
        val hits = roots.flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }
                .filterNot { it.relativeTo(root).invariantSeparatorsPath.startsWith("ui/") }
                .flatMap { f ->
                    val path = f.relativeTo(root).invariantSeparatorsPath
                    val ok = allowed[path].orEmpty()
                    f.readLines().withIndex()
                        .filter { (_, l) -> !l.trimStart().startsWith("import ") && !l.trimStart().startsWith("*") }
                        .filter { (_, l) -> flagged(l) && l.trim() !in ok }
                        .map { (i, l) -> "$path:${i + 1}: ${l.trim()}" }
                }
        }
        assertTrue("Compose snapshot state outside ui/ (use a StateFlow, D580/D437):\n" + hits.joinToString("\n"), hits.isEmpty())
    }

    /** The scan itself sees the shape it guards against (so a broken regex can't pass silently). */
    @Test fun scanCatchesTheCrashShape() {
        assertTrue(maker.containsMatchIn("    var state by mutableStateOf(Rituals.State())"))
        assertTrue(maker.containsMatchIn("    var changes by mutableIntStateOf(0)"))
        assertTrue(maker.containsMatchIn("    val m = mutableStateMapOf<String, Int>()"))
        assertFalse(maker.containsMatchIn("    private val flow = MutableStateFlow(Rituals.State())"))
        // Review A2/B1: the word "remember" in a comment or a name never excuses a line.
        assertTrue(flagged("    var x by mutableStateOf(0) // remember to reset"))
        assertTrue(flagged("    val rememberedX = mutableStateOf(1)"))
        assertFalse(flagged("    var q by remember { mutableStateOf(item.title) }"))
        assertFalse(flagged("    var n by rememberSaveable { mutableStateOf(0) }"))
        assertFalse(flagged("    // var old by mutableStateOf(0)"))
    }

    /** The three fixed objects keep no Compose state and still expose what the screens and hooks read and write. */
    @Test fun fixedObjectsUseStateFlows() {
        for (p in listOf("rituals/RitualEngine.kt", "discovery/Discover.kt", "story/ReaderMarks.kt", "system/QuietHours.kt")) {
            val src = File(roots[0], p).readText()
            assertFalse(p, "androidx.compose.runtime" in src)
            assertTrue(p, "MutableStateFlow" in src)
        }
    }

    @Test fun discoverPropertiesWriteTheFlow() {
        Discover.resetMemory()
        Discover.category = MediaType.MANGA
        Discover.askingFor = "k"
        assertEquals(MediaType.MANGA, Discover.ui.value.category)
        assertEquals("k", Discover.ui.value.askingFor)
        Discover.resetMemory()
        assertEquals(MediaType.ANIME, Discover.ui.value.category)
        assertEquals(null, Discover.ui.value.askingFor)
    }

    @Test fun ritualStateWritesTheFlow() {
        val s = Rituals.State(rituals = emptyList())
        RitualEngine.state = s
        assertEquals(s, RitualEngine.stateFlow.value)
        RitualEngine.resetMemory()
        assertEquals(Rituals.State(), RitualEngine.stateFlow.value)
    }

    @Test fun readerMarksCounterIsAFlow() {
        assertEquals(ReaderMarks.changes, ReaderMarks.changesFlow.value)
    }

    /** Touching the objects from a plain background thread is safe now (nothing Compose is created there). */
    @Test fun touchedOffMainThreadWithoutCompose() {
        var error: Throwable? = null
        val t = Thread { try { Discover.busy = true; Discover.busy = false; RitualEngine.posted; ReaderMarks.changes } catch (e: Throwable) { error = e } }
        t.start(); t.join()
        assertEquals(null, error)
    }
}
