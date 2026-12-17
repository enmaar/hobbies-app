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

    /** Files allowed to hold snapshot state outside `ui/`, with why it is safe. Keep this list short. */
    private val allowed = mapOf(
        // Instance fields of the Activity: made on the main thread when Android creates the Activity, never in an object.
        "MainActivity.kt" to "Activity fields, main thread",
    )

    private val maker = Regex("""\b(mutableStateOf|mutableIntStateOf|mutableLongStateOf|mutableFloatStateOf|mutableDoubleStateOf|mutableStateListOf|mutableStateMapOf|derivedStateOf)\s*[(<{]""")

    @Test fun noSnapshotStateOutsideUiCode() {
        assertTrue("source folder not found (run from the app module)", roots[0].isDirectory)
        val hits = roots.filter { it.isDirectory }.flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }
                .filterNot { it.relativeTo(root).invariantSeparatorsPath.startsWith("ui/") }
                .filterNot { it.relativeTo(root).invariantSeparatorsPath in allowed }
                .flatMap { f ->
                    f.readLines().withIndex()
                        .filter { (_, l) -> !l.trimStart().startsWith("import ") && !l.trimStart().startsWith("//") && !l.trimStart().startsWith("*") }
                        .filter { (_, l) -> maker.containsMatchIn(l) && "remember" !in l }
                        .map { (i, l) -> "${f.relativeTo(root).invariantSeparatorsPath}:${i + 1}: ${l.trim()}" }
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
