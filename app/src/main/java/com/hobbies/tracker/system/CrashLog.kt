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
        val text = "$time · v${BuildConfig.VERSION_NAME} · $where\n$sw"
        // B05a: keys, tokens and e-mail addresses never reach the file (it is shown in Settings and sent with the status).
        File(c.filesDir, name).writeText(Redact.text(text).take(8000))
    }

    // Also hidden when read, for files written by a version before B05a.
    fun lastCrash(c: Context): String? = runCatching { File(c.filesDir, FILE).takeIf { it.exists() }?.readText()?.let(Redact::text) }.getOrNull()
    fun lastError(c: Context): String? = runCatching { File(c.filesDir, ERR_FILE).takeIf { it.exists() }?.readText()?.let(Redact::text) }.getOrNull()

    fun clear(c: Context) {
        File(c.filesDir, FILE).delete()
        File(c.filesDir, ERR_FILE).delete()
    }
}
