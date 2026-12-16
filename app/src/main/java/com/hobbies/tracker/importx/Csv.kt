package com.hobbies.tracker.importx

import java.io.Reader

/**
 * P7-08 (D352): a strict, streaming CSV reader (RFC 4180: comma separated, fields in double quotes may hold commas, new
 * lines and doubled quotes). Broken quoting, an over-long record or too many rows refuse the WHOLE file. Reads one
 * record at a time, never the whole file into one string.
 */
class Csv(private val r: Reader, private val ensureActive: () -> Unit = {}) {
    private var peeked = -2
    private var rows = 0

    private fun next(): Int { val c = if (peeked != -2) peeked.also { peeked = -2 } else r.read(); return c }
    private fun peek(): Int { if (peeked == -2) peeked = r.read(); return peeked }

    /** The next record, or null at the end of the file. A blank line between records is skipped. */
    fun record(): List<String>? {
        while (true) {
            ensureActive()
            val c = peek()
            if (c < 0) return null
            if (c == '\r'.code || c == '\n'.code) { next(); continue }
            break
        }
        val out = ArrayList<String>()
        val field = StringBuilder()
        var chars = 0
        var quoted = false
        var afterQuote = false
        var fieldStart = true
        fun count() { if (++chars > StrictRead.MAX_LINE_CHARS) StrictRead.refuse("A row of the file is longer than 64 000 characters.") }
        while (true) {
            val c = next()
            if (quoted) {
                when {
                    c < 0 -> StrictRead.refuse("The file ends inside a quoted field (broken quoting).")
                    c == '"'.code -> if (peek() == '"'.code) { next(); field.append('"'); count() } else { quoted = false; afterQuote = true }
                    else -> { field.append(c.toChar()); count() }
                }
                continue
            }
            when {
                c < 0 || c == '\n'.code || c == '\r'.code -> {
                    if (c == '\r'.code && peek() == '\n'.code) next()
                    out.add(field.toString())
                    if (++rows > StrictRead.MAX_ROWS + 1) StrictRead.refuse("The file has more than 10 000 rows.")
                    return out
                }
                c == ','.code -> { out.add(field.toString()); field.setLength(0); afterQuote = false; fieldStart = true; count(); continue }
                afterQuote -> StrictRead.refuse("Broken quoting: text right after a closing quote.")
                c == '"'.code && fieldStart -> { quoted = true }
                c == '"'.code -> StrictRead.refuse("Broken quoting: a quote inside an unquoted field.")
                else -> { field.append(c.toChar()); count() }
            }
            fieldStart = false
        }
    }
}
