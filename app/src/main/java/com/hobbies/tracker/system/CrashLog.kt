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
        File(c.filesDir, name).writeText(entryText("$time · v${BuildConfig.VERSION_NAME}", where, sw.toString()))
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
    internal fun entryText(head: String, where: String, trace: String): String {
        val text = if (PRIVATE.containsMatchIn(trace) || PRIVATE.containsMatchIn(where))
            "$head · private box\nBOX-CRASH (details stay on the phone)"
        else "$head · $where\n$trace"
        return Redact.text(text).take(8000)
    }

    // Also hidden when read, for files written by a version before B05a.
    fun lastCrash(c: Context): String? = runCatching { File(c.filesDir, FILE).takeIf { it.exists() }?.readText()?.let(Redact::text) }.getOrNull()
    fun lastError(c: Context): String? = runCatching { File(c.filesDir, ERR_FILE).takeIf { it.exists() }?.readText()?.let(Redact::text) }.getOrNull()

    fun clear(c: Context) {
        File(c.filesDir, FILE).delete()
        File(c.filesDir, ERR_FILE).delete()
    }
}
