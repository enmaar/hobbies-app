package com.hobbies.tracker.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * Test-gap pass (2026-12-16): the backup READ path before a restore ([Backups.readLimited]: the size cap and exact
 * UTF-8 text) and the plain words the restore screen shows ([Backups.describe], [Backups.friendly]). Tests only.
 */
class BackupReadPathGapTest {

    /** A stream of [size] bytes of one value that records whether it was closed (no 50 MB array needed). */
    private class Sized(private val size: Long, private val b: Byte = 'a'.code.toByte()) : InputStream() {
        var sent = 0L; var closed = false
        override fun read(): Int = if (sent >= size) -1 else { sent++; b.toInt() }
        override fun read(buf: ByteArray, off: Int, len: Int): Int {
            if (sent >= size) return -1
            val n = minOf(len.toLong(), size - sent).toInt()
            java.util.Arrays.fill(buf, off, off + n, b); sent += n; return n
        }
        override fun close() { closed = true }
    }

    @Test fun `a file of exactly the size cap is read whole and the stream is closed`() {
        val s = Sized(BackupFormat.MAX_BYTES)
        val text = Backups.readLimited(s)
        assertEquals(BackupFormat.MAX_BYTES, text.length.toLong())
        assertTrue(s.closed)
    }

    @Test fun `one byte over the cap is refused, reading stops early and the stream is still closed`() {
        val s = Sized(BackupFormat.MAX_BYTES + 1)
        try { Backups.readLimited(s); fail("an oversized file must be refused") }
        catch (e: IllegalStateException) { assertEquals("This file is too big to be a Hobbies backup", e.message) }
        assertTrue(s.closed)
        // It stops at the first buffer past the cap, never reads an endless stream to its end.
        assertTrue(s.sent <= BackupFormat.MAX_BYTES + 64 * 1024)
    }

    @Test fun `an endless stream is refused instead of filling memory`() {
        val s = Sized(Long.MAX_VALUE)
        try { Backups.readLimited(s); fail() } catch (e: IllegalStateException) { /* expected */ }
        assertTrue(s.closed)
    }

    @Test fun `multi-byte characters split across read buffers come back exactly`() {
        // 64 KiB buffers: place a 4-byte emoji and 2-byte letters right across the first boundary.
        val head = "x".repeat(64 * 1024 - 2)
        val text = head + "🦊ééü" + "{\"title\":\"Tōkyō ✓\"}"
        // A stream that hands out tiny, odd-sized pieces, like a slow content provider.
        val bytes = text.toByteArray(Charsets.UTF_8)
        val trickle = object : InputStream() {
            var i = 0
            override fun read(): Int = if (i >= bytes.size) -1 else bytes[i++].toInt() and 0xFF
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (i >= bytes.size) return -1
                val n = minOf(len, 3, bytes.size - i); System.arraycopy(bytes, i, b, off, n); i += n; return n
            }
        }
        assertEquals(text, Backups.readLimited(trickle))
        assertEquals(text, Backups.readLimited(ByteArrayInputStream(bytes)))
    }

    @Test fun `an empty file reads as empty text (the backup check then refuses it, not the reader)`() {
        assertEquals("", Backups.readLimited(ByteArrayInputStream(ByteArray(0))))
        assertTrue(BackupCheck.inspect("", true) is Inspection.Problem)
    }

    @Test fun `a read error is passed on, not turned into a partial backup`() {
        val broken = object : InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 10) 'a'.code else throw IOException("ENOSPC (No space left on device)")
        }
        try { Backups.readLimited(broken); fail() } catch (e: IOException) { assertEquals("There isn't enough free space.", Backups.friendly(e)) }
    }

    @Test fun `restore results get calm, distinct words that never claim success after a failure`() {
        val restored = Backups.describe(RestoreResult.Restored("before-restore-1.json"))
        val rolled = Backups.describe(RestoreResult.RolledBack("the check failed", "before-restore-1.json"))
        val notStarted = Backups.describe(RestoreResult.NotStarted("Hobbies was still saving a change."))
        val recovery = Backups.describe(RestoreResult.NeedsRecovery("disk full"))
        assertTrue(restored.startsWith("Restored ✓"))
        assertTrue(rolled.contains("(the check failed)") && rolled.contains("Nothing was lost"))
        assertEquals("Nothing was changed. Hobbies was still saving a change.", notStarted)
        assertTrue(recovery.contains("(disk full)") && recovery.contains("don't delete the app's data"))
        listOf(rolled, notStarted, recovery).forEach { assertFalse(it, it.contains("Restored ✓")) }
        assertEquals(4, setOf(restored, rolled, notStarted, recovery).size)
    }

    @Test fun `friendly error words`() {
        assertEquals("Hobbies no longer has permission to use that place. Choose it again.", Backups.friendly(SecurityException("x")))
        assertEquals("There isn't enough free space.", Backups.friendly(IOException("write failed: ENOSPC")))
        assertEquals("There isn't enough free space.", Backups.friendly(IOException("no SPACE left")))
        assertEquals("The file or folder can't be found any more.", Backups.friendly(FileNotFoundException()))
        // A missing file whose message mentions space still reads as "no space" (space wins: it is checked first).
        assertEquals("There isn't enough free space.", Backups.friendly(FileNotFoundException("No space")))
        assertEquals("Couldn't open the file", Backups.friendly(IllegalStateException("Couldn't open the file")))
        assertEquals("Something went wrong.", Backups.friendly(RuntimeException()))
        assertEquals("Something went wrong.", Backups.friendly(RuntimeException("   ")))
        assertEquals("Something went wrong.", Backups.friendly(null))
    }

    @Test fun `dated backup names sort in time order and carry the test prefix in Hobbies Test`() {
        val a = Backups.datedName(1_700_000_000_000L)
        val b = Backups.datedName(1_700_000_000_000L + 61_000L)
        assertTrue(a, a.matches(Regex("""hobbies-TEST-backup-\d{4}-\d{2}-\d{2}-\d{4}\.json""")))
        assertTrue(a < b)
        // The local listing only treats "hobbies-" files as daily backups: the dated name must qualify.
        assertTrue(a.startsWith("hobbies-") && a.endsWith(".json"))
    }
}
