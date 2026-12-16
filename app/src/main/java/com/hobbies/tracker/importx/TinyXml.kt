package com.hobbies.tracker.importx

import java.io.Reader

/**
 * P7-08 (D352): a small strict XML reader for flat list exports (MyAnimeList): one root, list records directly under it,
 * each record a set of simple child elements holding text. It knows no DTDs and no entities beyond the five built-in ones
 * and character references, so a DOCTYPE, an ENTITY or any unknown entity refuses the whole file (no external entity can
 * ever be fetched or expanded). Broken nesting, text outside the root, a second root or a record nested deeper than one
 * level refuse it too. Streams the file; never builds one big string.
 *
 * [skip] names direct children of the root that are read past without keeping anything (MyAnimeList's `myinfo`: the
 * account name is never read). Other unknown direct children of the root are read past too (outside format: extra
 * elements are ignored, required ones are checked by the caller).
 */
class TinyXml(private val r: Reader, private val ensureActive: () -> Unit = {}) {
    private var peeked = -2
    private fun next(): Int = if (peeked != -2) peeked.also { peeked = -2 } else r.read()
    private fun peek(): Int { if (peeked == -2) peeked = r.read(); return peeked }
    private fun bad(why: String): Nothing = StrictRead.refuse("The XML file is broken ($why).")

    private sealed interface Tok
    private data class Open(val name: String, val empty: Boolean) : Tok
    private data class Close(val name: String) : Tok
    private data class Text(val text: String, val blank: Boolean) : Tok
    private data object End : Tok

    private var sawDecl = false
    private var first = true

    private fun name(): String {
        val sb = StringBuilder()
        while (true) {
            val c = peek()
            if (c < 0) bad("unfinished tag")
            val ch = c.toChar()
            if (ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.' || ch == ':') { sb.append(ch); next(); if (sb.length > 100) bad("name too long") } else break
        }
        if (sb.isEmpty()) bad("a tag without a name")
        return sb.toString()
    }

    private fun skipSpace() { while (peek() >= 0 && peek().toChar().isWhitespace()) next() }

    private fun expect(s: String) { for (ch in s) if (next() != ch.code) bad("unexpected text") }

    /** The next token; comments and the declaration are read past in a loop (never recursion: a file of many comments can't overflow the stack). */
    private fun tok(): Tok {
        while (true) return tokOrNull() ?: continue
    }

    private fun tokOrNull(): Tok? {
        ensureActive()
        val c = peek()
        if (c < 0) return End
        if (c != '<'.code) return text()
        next()
        val atStart = first
        first = false
        when (peek()) {
            '?'.code -> {
                next()
                val n = name()
                if (n.lowercase() != "xml" || !atStart || sawDecl) bad("a processing instruction")
                sawDecl = true
                var prev = 0
                var len = 0
                while (true) { val x = next(); if (x < 0) bad("unfinished declaration"); if (prev == '?'.code && x == '>'.code) break; prev = x; if (++len > 200) bad("declaration too long") }
                return null
            }
            '!'.code -> {
                next()
                if (peek() == '-'.code) {
                    expect("--")
                    var a = 0; var b = 0; var len = 0
                    while (true) { val x = next(); if (x < 0) bad("unfinished comment"); if (a == '-'.code && b == '-'.code && x == '>'.code) break; a = b; b = x; if (++len > StrictRead.MAX_LINE_CHARS) bad("comment too long") }
                    return null
                }
                if (peek() == '['.code) return cdata()
                StrictRead.refuse("The XML file has a DOCTYPE or ENTITY declaration, which is not allowed.")
            }
            '/'.code -> { next(); val n = name(); skipSpace(); if (next() != '>'.code) bad("unfinished closing tag"); return Close(n) }
            else -> {
                val n = name()
                // Attributes are read past (the formats read here carry none that matter); values must be quoted.
                while (true) {
                    skipSpace()
                    when (peek()) {
                        '>'.code -> { next(); return Open(n, false) }
                        '/'.code -> { next(); if (next() != '>'.code) bad("unfinished tag"); return Open(n, true) }
                        else -> {
                            name(); skipSpace(); if (next() != '='.code) bad("an attribute without a value"); skipSpace()
                            val q = next(); if (q != '"'.code && q != '\''.code) bad("an unquoted attribute")
                            var len = 0
                            while (true) { val x = next(); if (x < 0) bad("unfinished attribute"); if (x == q) break; if (x == '<'.code) bad("'<' in an attribute"); if (++len > 1000) bad("attribute too long") }
                        }
                    }
                }
            }
        }
    }

    private fun cdata(): Text {
        expect("[CDATA[")
        val sb = StringBuilder()
        while (true) {
            val x = next(); if (x < 0) bad("unfinished CDATA")
            sb.append(x.toChar())
            if (sb.length >= 3 && sb.endsWith("]]>")) { sb.setLength(sb.length - 3); break }
            if (sb.length > StrictRead.MAX_LINE_CHARS) bad("text too long")
        }
        first = false
        return Text(sb.toString(), false)
    }

    private fun text(): Text {
        val sb = StringBuilder()
        var blank = true
        while (true) {
            val c = peek()
            if (c < 0 || c == '<'.code) break
            next()
            if (c == '&'.code) {
                val ent = StringBuilder()
                while (true) { val x = next(); if (x < 0) bad("unfinished entity"); if (x == ';'.code) break; ent.append(x.toChar()); if (ent.length > 10) bad("unknown entity") }
                val e = ent.toString()
                val ch: String = when {
                    e == "amp" -> "&"; e == "lt" -> "<"; e == "gt" -> ">"; e == "quot" -> "\""; e == "apos" -> "'"
                    e.startsWith("#x") -> e.drop(2).toIntOrNull(16)?.takeIf { Character.isValidCodePoint(it) && it != 0 }?.let { String(Character.toChars(it)) } ?: bad("bad character reference")
                    e.startsWith("#") -> e.drop(1).toIntOrNull()?.takeIf { Character.isValidCodePoint(it) && it != 0 }?.let { String(Character.toChars(it)) } ?: bad("bad character reference")
                    else -> StrictRead.refuse("The XML file uses an unknown entity, which is not allowed.")
                }
                sb.append(ch); blank = false
            } else {
                if (c == '>'.code) bad("a stray '>'")
                sb.append(c.toChar()); if (!c.toChar().isWhitespace()) blank = false
            }
            if (sb.length > StrictRead.MAX_LINE_CHARS) bad("text too long")
        }
        return Text(sb.toString(), blank)
    }

    /**
     * Reads the whole document. [root] must be the one root element; every direct child named in [records] is handed to
     * [onRecord] as (tag, fields) where fields maps each simple child element to its text (a repeated child refuses the
     * file). Returns the number of records.
     */
    fun records(root: String, records: Set<String>, skip: Set<String>, onRecord: (String, Map<String, String>) -> Unit): Int {
        var t = tok()
        while (t is Text && t.blank) t = tok()
        if (t !is Open || t.name != root) bad("the list is not where it should be")
        if (t.empty) { endOfDoc(); return 0 }
        var n = 0
        while (true) {
            val c = tok()
            when (c) {
                is Text -> if (!c.blank) bad("text directly in the list")
                is Close -> { if (c.name != root) bad("mismatched tags"); endOfDoc(); return n }
                is Open -> {
                    if (c.empty) continue
                    when (c.name) {
                        in records -> {
                            if (++n > StrictRead.MAX_ROWS) StrictRead.refuse("The file has more than 10 000 entries.")
                            onRecord(c.name, record(c.name))
                        }
                        // [skip] (and any other unknown block) is read past, keeping nothing.
                        else -> skipElement(c.name)
                    }
                }
                End -> bad("the file ends early")
            }
        }
    }

    private fun endOfDoc() {
        while (true) {
            when (val t = tok()) {
                End -> return
                is Text -> if (!t.blank) bad("text after the list")
                else -> bad("a second list")
            }
        }
    }

    private fun record(tag: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        while (true) {
            when (val c = tok()) {
                is Text -> if (!c.blank) bad("text directly in an entry")
                is Close -> { if (c.name != tag) bad("mismatched tags"); return out }
                is Open -> {
                    if (c.name in out) StrictRead.refuse("The XML file repeats a field inside one entry.")
                    if (c.empty) { out[c.name] = ""; continue }
                    val sb = StringBuilder()
                    while (true) {
                        when (val x = tok()) {
                            is Text -> { sb.append(x.text); if (sb.length > StrictRead.MAX_LINE_CHARS) bad("text too long") }
                            is Close -> { if (x.name != c.name) bad("mismatched tags"); break }
                            is Open -> bad("an entry nested too deep")
                            End -> bad("the file ends early")
                        }
                    }
                    out[c.name] = sb.toString()
                }
                End -> bad("the file ends early")
            }
        }
    }

    /** Reads past one element and everything inside it (depth capped), keeping nothing. */
    private fun skipElement(tag: String) {
        val stack = ArrayList<String>().apply { add(tag) }
        while (stack.isNotEmpty()) {
            when (val c = tok()) {
                is Text -> Unit
                is Open -> if (!c.empty) { stack.add(c.name); if (stack.size > 8) bad("nested too deep") }
                is Close -> { if (c.name != stack.last()) bad("mismatched tags"); stack.removeAt(stack.size - 1) }
                End -> bad("the file ends early")
            }
        }
    }
}
