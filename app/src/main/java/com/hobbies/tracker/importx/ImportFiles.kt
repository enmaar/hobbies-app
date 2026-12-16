package com.hobbies.tracker.importx

import java.io.InputStream
import java.io.PushbackInputStream
import java.time.LocalDate

/**
 * P7-08 (D486): which reader a chosen file goes to, from its first bytes (never from its name): a zip is the app's own
 * portable file, gzip or XML is a MyAnimeList export, `{` is a Steam answer (tests and the Hobbies Test hook only), and
 * anything else is read as a Goodreads CSV (whose header check refuses any other CSV). A file that fits none is refused
 * by that reader. Reading only: nothing is written.
 */
object ImportFiles {
    sealed interface Result
    data class Read(val parsed: Parsed) : Result
    data class Refused(val reason: String) : Result

    /** Opens and reads in one step, so a failure to open (gone, no permission) is a refusal too, never a crash. */
    fun readOpening(open: () -> InputStream, today: LocalDate, ensureActive: () -> Unit = {}): Result =
        try { open() } catch (e: java.io.IOException) { null } catch (e: SecurityException) { null }
            ?.use { read(it, today, ensureActive) } ?: Refused("The file couldn't be opened.")

    fun detect(head: ByteArray): ImportSource {
        var i = 0
        if (head.size >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()) i = 3
        if (head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2] == 3.toByte() && head[3] == 4.toByte()) return ImportSource.PORTABLE
        if (head.size >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()) return ImportSource.MAL
        while (i < head.size && (head[i] == ' '.code.toByte() || head[i] == '\n'.code.toByte() || head[i] == '\r'.code.toByte() || head[i] == '\t'.code.toByte())) i++
        if (i < head.size && head[i] == '<'.code.toByte()) return ImportSource.MAL
        if (i < head.size && head[i] == '{'.code.toByte()) return ImportSource.STEAM
        return ImportSource.GOODREADS
    }

    /** Reads [input] with the reader its first bytes call for. [ensureActive] lets the caller cancel at any row. */
    fun read(input: InputStream, today: LocalDate, ensureActive: () -> Unit = {}): Result = try {
        val p = PushbackInputStream(input, 64)
        val head = ByteArray(64)
        var n = 0
        while (n < head.size) { val k = p.read(head, n, head.size - n); if (k < 0) break; n += k }
        if (n > 0) p.unread(head, 0, n)
        if (n == 0) StrictRead.refuse("The file is empty.")
        Read(when (detect(head.copyOf(n))) {
            ImportSource.PORTABLE -> Portable.rows(Portable.read(p))
            ImportSource.MAL -> MalXml.read(p, today, ensureActive)
            ImportSource.STEAM -> {
                val (bytes, _) = StrictRead.open(p)
                SteamOwned.read(StrictRead.utf8(bytes).readText())
            }
            ImportSource.GOODREADS -> GoodreadsCsv.read(p, today, ensureActive)
        })
    } catch (e: StrictRead.Refused) {
        Refused(e.reason)
    } catch (e: java.io.IOException) {
        Refused("The file couldn't be read.")
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        // Review F1: a damaged file may make a platform reader throw something else (a zip entry name that is not
        // UTF-8 throws IllegalArgumentException): still a whole-file refusal, never a crash.
        Refused("The file is damaged or not in a format the app reads.")
    }
}
