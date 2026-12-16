package com.hobbies.tracker.system

import android.content.Context
import com.hobbies.tracker.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Remembers the last crash (and the last caught error) in a small file, so it can be shown in
 * Settings and sent with the phone status to the online profile, where Claude can read it.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"
    private const val ERR_FILE = "last_error.txt"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { write(app, FILE, "crash in thread ${thread.name}", e) }
            previous?.uncaughtException(thread, e)
        }
    }

    /** An error that was caught (the app kept running). */
    fun error(context: Context, where: String, e: Throwable) {
        runCatching { write(context.applicationContext, ERR_FILE, where, e) }
    }

    private fun write(c: Context, name: String, where: String, e: Throwable) {
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        // P4-12b (D159): nothing from inside the private box (its stack frames, values, SQL texts) ever reaches this file,
        // which goes online with the phone status. Only a fixed marker; the box keeps its own codes on the phone.
        // P7-09c F02: the frames come from the Throwable itself, not from flattened text a message could imitate; the full
        // printed trace is only used to decide the private marker.
        File(c.filesDir, name).writeText(entryText("$time · v${BuildConfig.VERSION_NAME}", where, traceOf(e), raw = sw.toString()))
    }

    /**
     * P4-12b + P4-15 (D161) + P4-16 (D162): the private box, private habits (prayer, gym) and their screens. A trace or
     * place naming any of them becomes the fixed marker: no frame, value, time, place or date from them reaches this file.
     */
    private val PRIVATE = Regex("privatebox|habit|prayer|fitness|RecoveryCodeHost|SecureCode", RegexOption.IGNORE_CASE)

    /**
     * The text written for one crash or error. P4-12b: a trace or place that mentions the private box (or a private habit,
     * [PRIVATE]) becomes a fixed marker. B05a: keys, tokens and e-mail addresses never reach the file (it is shown in
     * Settings and sent with the status).
     */
    internal fun entryText(head: String, where: String, trace: String, raw: String = trace): String {
        val text = if (PRIVATE.containsMatchIn(raw) || PRIVATE.containsMatchIn(trace) || PRIVATE.containsMatchIn(where))
            "$head · private box\nBOX-CRASH (details stay on the phone)"
        else "$head · $where\n$trace"
        return trim(Redact.text(text)).take(8000)
    }

    /**
     * P7-09 PRIV-6 + P7-09c F02: a parse error quotes the text it was reading ("JSON input: …", which can hold titles,
     * notes or a whole record), and other messages can carry long bodies. A quote can itself contain lines that look like
     * stack frames, so its end can't be found in flattened text: everything from "JSON input:" to the end of the text is
     * cut (fail closed). New entries are built by [traceOf], which cuts each message on its own and takes the frames from
     * the Throwable, so the real frames stay. Lines are kept to [LINE] characters, after [Redact] (a secret is never cut
     * short of its pattern).
     */
    private val JSON_INPUT = Regex("""JSON input:.*""", RegexOption.DOT_MATCHES_ALL)
    private const val CUT = "‹quoted input cut›"
    private const val LINE = 300
    internal fun trim(text: String): String =
        JSON_INPUT.replace(text, CUT).lines().joinToString("\n") { if (it.length > LINE) it.take(LINE - 1) + "…" else it }

    /** One message, cut like [trim] and on one line, so it can't pose as a frame or a "Caused by:" line. */
    internal fun message(m: String): String = JSON_INPUT.replace(m, CUT).replace(Regex("""\s*\R\s*"""), " ⏎ ")

    /** P7-09c F02: the trace from the Throwable: type and cut message per cause, then its genuine frames. */
    internal fun traceOf(e: Throwable): String = buildString {
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 8 && seen.add(t)) {
            if (depth > 0) append("Caused by: ")
            append(t.javaClass.name)
            t.message?.let { append(": ").append(message(it)) }
            append('\n')
            val keep = if (depth == 0) 40 else 15  // causes keep fewer frames, so the root cause fits in the file
            t.stackTrace.take(keep).forEach { append("\tat ").append(it).append('\n') }
            if (t.stackTrace.size > keep) append("\t... ").append(t.stackTrace.size - keep).append(" more\n")
            t = t.cause
            depth++
        }
    }.trimEnd()

    // Also hidden when read, for files written by a version before B05a.
    fun lastCrash(c: Context): String? = runCatching { File(c.filesDir, FILE).takeIf { it.exists() }?.readText()?.let { trim(Redact.text(it)) } }.getOrNull()
    fun lastError(c: Context): String? = runCatching { File(c.filesDir, ERR_FILE).takeIf { it.exists() }?.readText()?.let { trim(Redact.text(it)) } }.getOrNull()

    fun clear(c: Context) {
        File(c.filesDir, FILE).delete()
        File(c.filesDir, ERR_FILE).delete()
    }
}
