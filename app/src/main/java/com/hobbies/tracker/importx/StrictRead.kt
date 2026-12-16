package com.hobbies.tracker.importx

import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.PushbackInputStream
import java.io.Reader
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.util.zip.GZIPInputStream

/**
 * P7-08 (D352, R4): the one strict reader every history import and the app's own export files go through. Pure Kotlin
 * (no Android), so the unit tests read exactly what the phone reads.
 *
 * Two kinds of "no":
 *  - [Refused]: the WHOLE file is refused (limits, encoding, structure, a DOCTYPE, our own formats off by anything). Nothing
 *    of it is used; the reason is a plain sentence that never quotes the file's content.
 *  - a row-level skip (outside formats only, see [Skip]): a structurally valid file may carry rows the app can't use. They
 *    are listed in the preview with their reason and never written.
 *
 * Nothing here writes anything: reading and previewing only. (The confirmed import write is a later save-chain step, D485.)
 */
object StrictRead {
    const val MAX_FILE_BYTES = 20L * 1024 * 1024
    const val MAX_EXPANDED_BYTES = 60L * 1024 * 1024
    const val MAX_ROWS = 10_000
    const val MAX_LINE_CHARS = 64 * 1024
    const val TITLE_CHARS = 300
    const val CREATOR_CHARS = 200
    const val NOTE_CHARS = 500

    /** The whole file is refused; [reason] is shown as is (it never contains file content, a path or an account id). */
    class Refused(val reason: String) : Exception(reason)

    fun refuse(reason: String): Nothing = throw Refused(reason)

    /** An input stream that refuses the file once more than [max] bytes come through ([what] names the limit). */
    class Capped(inner: InputStream, private val max: Long, private val what: String) : FilterInputStream(inner) {
        var count = 0L; private set
        private fun add(n: Int) { if (n > 0) { count += n; if (count > max) refuse(what) } }
        override fun read(): Int = super.read().also { if (it >= 0) add(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { add(it) }
        override fun skip(n: Long): Long = super.skip(n).also { add(it.toInt()) }
        override fun markSupported() = false
    }

    /**
     * Opens [raw] for reading: at most [MAX_FILE_BYTES] from the file; a gzip file (magic 1f 8b) is expanded with at most
     * [MAX_EXPANDED_BYTES]. Returns the byte stream to decode and whether it was gzip.
     */
    fun open(raw: InputStream): Pair<InputStream, Boolean> {
        val capped = Capped(raw, MAX_FILE_BYTES, "The file is bigger than 20 MB.")
        val p = PushbackInputStream(capped, 2)
        val b0 = p.read(); val b1 = if (b0 >= 0) p.read() else -1
        if (b1 >= 0) p.unread(b1)
        if (b0 >= 0) p.unread(b0)
        val gz = b0 == 0x1f && b1 == 0x8b
        if (!gz) return p to false
        val inflated = try { GZIPInputStream(p) } catch (e: java.io.IOException) { refuse("The compressed file is broken.") }
        return GzGuard(Capped(inflated, MAX_EXPANDED_BYTES, "The file is bigger than 60 MB once unpacked.")) to true
    }

    /** Turns a broken gzip stream (an IOException mid-way) into a whole-file refusal. */
    private class GzGuard(inner: InputStream) : FilterInputStream(inner) {
        override fun read(): Int = try { super.read() } catch (e: Refused) { throw e } catch (e: java.io.IOException) { refuse("The compressed file is broken.") }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            try { super.read(b, off, len) } catch (e: Refused) { throw e } catch (e: java.io.IOException) { refuse("The compressed file is broken.") }
    }

    /**
     * A strict UTF-8 reader (a BOM is allowed and dropped): any byte sequence that is not UTF-8 refuses the whole file,
     * and so does a NUL character (a binary file).
     */
    fun utf8(bytes: InputStream): Reader {
        val dec = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val r = InputStreamReader(bytes, dec)
        return object : Reader() {
            private var first = true
            override fun read(cbuf: CharArray, off: Int, len: Int): Int {
                val n = try { r.read(cbuf, off, len) } catch (e: CharacterCodingException) { refuse("The file is not UTF-8 text.") }
                if (n <= 0) return n
                var start = off
                var got = n
                if (first) { first = false; if (cbuf[off] == '﻿') { System.arraycopy(cbuf, off + 1, cbuf, off, n - 1); got = n - 1; if (got == 0) return read(cbuf, off, len) } }
                for (i in start until start + got) if (cbuf[i] == '\u0000') refuse("The file is not text.")
                return got
            }
            override fun close() = r.close()
        }
    }

    /**
     * A text field: trimmed, control characters removed (tab and new lines become a space), at most [max] characters
     * (never cutting a surrogate pair). Blank = null.
     */
    fun text(s: String?, max: Int): String? {
        if (s == null) return null
        val sb = StringBuilder(minOf(s.length, max + 1))
        for (ch in s) {
            when {
                ch == '\t' || ch == '\n' || ch == '\r' -> sb.append(' ')
                Character.isISOControl(ch) -> Unit
                ch.code in 0x202A..0x202E || ch.code in 0x2066..0x2069 -> Unit // bidi overrides: never shown reversed text
                else -> sb.append(ch)
            }
        }
        var t = sb.toString().trim().replace(Regex(" {2,}"), " ")
        if (t.length > max) { t = t.substring(0, max); if (t.isNotEmpty() && Character.isHighSurrogate(t.last())) t = t.dropLast(1); t = t.trimEnd() }
        return t.ifEmpty { null }
    }

    /** Plain digits only (no sign, no spaces inside, no decimals), within [range]; anything else = null. */
    fun digits(s: String?, range: IntRange): Int? {
        val t = s?.trim() ?: return null
        if (t.isEmpty() || t.length > 10 || !t.all { it in '0'..'9' }) return null
        val v = t.toLongOrNull() ?: return null
        return if (v in range.first.toLong()..range.last.toLong()) v.toInt() else null
    }

    /**
     * A real calendar date in one of the forms `yyyy/MM/dd`, `yyyy-MM-dd` (one form per call: [sep]) not after [today].
     * `0000-00-00` and blank mean "no date" ([NoDate]); anything else that doesn't parse = [BadDate].
     */
    sealed interface DateRead
    data class Day(val date: LocalDate) : DateRead
    data object NoDate : DateRead
    data class BadDate(val why: String) : DateRead

    fun date(s: String?, today: LocalDate, vararg seps: Char = charArrayOf('-')): DateRead {
        val t = s?.trim().orEmpty()
        if (t.isEmpty() || t == "0000-00-00" || t == "0000/00/00") return NoDate
        val sep = seps.firstOrNull { t.length == 10 && t[4] == it && t[7] == it } ?: return BadDate("a date that doesn't read")
        val y = digits(t.substring(0, 4), 1000..9999); val m = digits(t.substring(5, 7), 1..12); val d = digits(t.substring(8, 10), 1..31)
        if (y == null || m == null || d == null || t[4] != sep || t[7] != sep) return BadDate("a date that doesn't read")
        val day = runCatching { LocalDate.of(y, m, d) }.getOrNull() ?: return BadDate("a date that doesn't exist")
        if (day.isAfter(today)) return BadDate("a date in the future")
        return Day(day)
    }
}

/** A row that can't be used, with its place in the file (1-based data row / record number) and why. */
data class Skip(val row: Int, val reason: String)
