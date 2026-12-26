package com.hobbies.tracker.ui.blender

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The private Blender pack import (D938): all or nothing, in parts, crash-safe, nothing outside its own folder. */
class BlenderPackTest {
    private val dir: File = Files.createTempDirectory("blender-pack").toFile()
    private val root = File(dir, "pack")
    private val box = BlenderPackFiles(root)
    private val a = "aaaaaaaaaaaaaaaa"
    private val b = "bbbbbbbbbbbbbbbb"

    @After fun clean() { dir.deleteRecursively() }

    private fun part(
        set: String, n: Int, parts: Int, files: Map<String, String>, name: String = "R", kind: String = BlenderPackFiles.KIND, format: Int = 1,
        listed: Map<String, String> = files, sha: (String) -> String = { BlenderPackFiles.sha(it.toByteArray()) }, bytes: (String) -> Int = { it.length },
    ): File {
        val man = """{"kind":"$kind","format":$format,"set":"$set","name":"$name","part":$n,"parts":$parts,"files":[""" +
            listed.entries.joinToString(",") { (p, t) -> """{"p":"$p","b":${bytes(t)},"s":"${sha(t)}"}""" } + "]}"
        val f = File.createTempFile("part", ".zip", dir)
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("manifest.json")); z.write(man.toByteArray()); z.closeEntry()
            files.forEach { (p, t) -> z.putNextEntry(ZipEntry(p)); z.write(t.toByteArray()); z.closeEntry() }
        }
        return f
    }

    private val one = mapOf("app/homes.json" to "{}", "private/tracks/a.rig" to "rig")
    private val two = mapOf("app/world/arena-paint.webp" to "picture")
    private fun loadA() { box.install(part(a, 1, 2, one)); box.install(part(a, 2, 2, two)) }

    private fun refused(f: File, on: BlenderPackFiles = box): String {
        try { on.install(f) } catch (e: IOException) { return e.message!! }
        fail("accepted a bad part"); return ""
    }

    @Test fun usedOnlyWhenEveryPartIsIn() {
        val r = box.install(part(a, 2, 2, two))
        assertFalse(r.complete); assertEquals(listOf(1), r.missing)
        assertNull(box.index()); assertEquals(listOf(2) to 2, box.waiting())
        assertTrue(box.install(part(a, 1, 2, one)).complete)
        val i = box.index()!!
        assertEquals(one.keys + two.keys, i.files.keys)
        assertArrayEquals("picture".toByteArray(), i.files["app/world/arena-paint.webp"]!!.readBytes())
        assertNull(box.waiting())
        // A new start of the app reads the same pack; loading a part again changes nothing.
        assertEquals(a, BlenderPackFiles(root).index()!!.set)
        assertTrue(box.install(part(a, 1, 2, one)).complete)
    }

    @Test fun aNewerPackReplacesTheOldOneOnlyAtTheEnd() {
        loadA()
        box.install(part(b, 1, 2, one, name = "S"))
        assertEquals("the old pack works while the new one waits", a, box.index()!!.set)
        assertEquals(listOf(1) to 2, box.waiting())
        box.install(part(b, 2, 2, mapOf("app/world/orbit-paint.webp" to "new"), name = "S"))
        assertEquals(b, box.index()!!.set); assertEquals("S", box.index()!!.name)
        assertEquals("the old pack's files are gone", listOf("current", "set-$b"), root.list()!!.sorted())
    }

    @Test fun refusedPartsLeaveThePackInUse() {
        loadA()
        val bad = listOf(
            part(b, 1, 2, one, sha = { "0".repeat(64) }),
            part(b, 1, 2, one, bytes = { it.length + 1 }),
            part(b, 1, 2, one, bytes = { it.length - 1 }),
            part(b, 1, 2, one, kind = "other"),
            part(b, 1, 2, one, format = 2),
            part(b, 3, 2, one), part(b, 0, 2, one), part(b, 1, 9, one),
            part("../aaaaaaaaaaaaa", 1, 2, one),
            part(b, 1, 2, emptyMap()),
            part(b, 1, 2, one + ("app/extra.json" to "x"), listed = one),
            part(b, 1, 2, one, listed = one + ("app/extra.json" to "x")),
            part(b, 1, 2, mapOf("app/a.json" to "1", "app/A.json" to "2")),
            File(dir, "no.zip").apply { writeText("not a zip") },
        ) + listOf("../x.json", "/x.json", "app/../x.json", "app//x.json", "app/.x.json", "app/run.js", "app/x", "app\\\\x.json", "app/a.b.json", "current")
            .map { part(b, 1, 2, mapOf(it to "x")) }
        bad.forEach { refused(it) }
        assertEquals(a, box.index()!!.set)
        assertNull(box.waiting())
        assertEquals("nothing was written beside the pack", listOf("pack"), dir.list()!!.filter { !it.endsWith(".zip") })
    }

    @Test fun refusesAPictureThatCantBeShown() {
        val strict = BlenderPackFiles(root) { false }
        strict.install(part(a, 1, 2, one))
        assertTrue(refused(part(a, 2, 2, two), strict).contains("can't be shown"))
        assertNull(strict.index()); assertEquals(listOf(1) to 2, strict.waiting())
    }

    @Test fun partsThatDontBelongTogetherAreRefused() {
        box.install(part(a, 1, 2, one))
        assertTrue(refused(part(a, 2, 2, two, name = "Other")).contains("belong together"))
        assertNull(box.index()); assertNull(box.waiting())
        box.install(part(a, 1, 2, one))
        refused(part(a, 2, 2, one)) // the same files again under another part number
        assertNull(box.index())
    }

    @Test fun aCrashKeepsTheOldPackOrFinishesLater() {
        loadA()
        // Half-written part and half-written pointer, as after a crash.
        File(root, "set-$b/p1.tmp/app").mkdirs(); File(root, "set-$b/p1.tmp/app/homes.json").writeText("ha")
        File(root, "current.tmp").writeText("bbbb")
        val again = BlenderPackFiles(root)
        assertEquals(a, again.index()!!.set); assertNull(again.waiting())
        again.install(part(b, 1, 2, one)); assertTrue(again.install(part(b, 2, 2, two)).complete)
        assertEquals(b, again.index()!!.set)
    }

    @Test fun aShortFileMeansLoadThatPartAgain() {
        loadA()
        File(root, "set-$a/p1/app/homes.json").writeText("")
        assertNull(box.index()); assertEquals(listOf(2) to 2, box.waiting())
        assertTrue(box.install(part(a, 1, 2, one)).complete)
        assertNotNull(box.index())
    }

    @Test fun loadingAPartAgainRepairsWrongContentOfTheSameLength() {
        loadA()
        val f = File(root, "set-$a/p1/app/homes.json"); f.writeText("??")
        assertTrue(box.install(part(a, 1, 2, one)).complete)
        assertEquals("{}", f.readText())
    }

    @Test fun aPartThatClaimsToBelongToThePackInUseNeverTouchesIt() {
        loadA()
        refused(part(a, 1, 2, one, name = "Other")); refused(part(a, 1, 1, one)); refused(part(a, 1, 2, mapOf("app/x.json" to "x"))); refused(part(a, 3, 3, one))
        assertEquals(one.keys + two.keys, box.index()!!.files.keys); assertEquals("R", box.index()!!.name)
    }

    @Test fun halfDeletedLeftoversAreSweptAndNeverWait() {
        loadA()
        File(root, "gone-$b/p2").mkdirs(); File(root, "set-$b/p1.tmp/app").mkdirs()
        assertNull(box.waiting()); box.tidy()
        assertFalse(File(root, "set-$b").exists())
        assertFalse(File(root, "gone-$b").exists()); assertEquals(a, box.index()!!.set)
    }

    @Test fun aRefusedPartKeepsAnotherUnfinishedImport() {
        box.install(part(b, 1, 2, one))
        refused(part(a, 1, 2, one, sha = { "0".repeat(64) }))
        assertEquals(listOf(1) to 2, box.waiting())
    }

    @Test fun aKillAroundTheSwitchIsTidiedUp() {
        loadA()
        val old = File(dir, "old"); File(root, "set-$a").copyRecursively(old)
        box.install(part(b, 1, 2, one)); box.install(part(b, 2, 2, two))
        // Killed after the switch, before the old set was deleted.
        old.copyRecursively(File(root, "set-$a")); File(root, "set-$a/p1/manifest.json").let { assertTrue(it.exists()) }
        box.tidy()
        assertEquals(b, box.index()!!.set); assertNull(box.waiting()); assertFalse(File(root, "set-$a").exists())
        // Killed before the very first switch: the complete set is used.
        File(root, "current").delete(); box.tidy()
        assertEquals(b, box.index()!!.set)
    }

    @Test fun removeLeavesNothing() {
        loadA(); box.remove()
        assertNull(box.index()); assertNull(box.waiting()); assertFalse(root.exists())
    }

    /** Pictures only: never in the Hobbies backups, sync or Android's own backup. */
    @Test fun staysOutsideEveryBackup() {
        val app = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        for (n in listOf("backup_rules.xml", "data_extraction_rules.xml")) {
            val x = File(app, "res/xml/$n").readText()
            assertFalse(x.contains(BlenderPack.DIR))
            assertFalse("no rule takes the whole files folder", Regex("""<include\s+domain="file"\s+path="\.?/?"""").containsMatchIn(x))
        }
        val users = app.walk().filter { it.extension == "kt" && it.readText().let { t -> t.contains("BlenderPack") || t.contains(BlenderPack.DIR) } }.map { it.name }.toSet()
        assertEquals(setOf("BlenderPack.kt", "BlenderPackFiles.kt", "BlenderProbe.kt", "SettingsLook.kt"), users)
    }
}
