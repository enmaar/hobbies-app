package com.hobbies.tracker.pictures

import android.content.Context
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.backup.RestoreGuard
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * P4-11 (D152): the app's one picture library. Opened lazily: a phone that never got a picture (the real app today)
 * never creates `library.db` or the `library/` folder.
 */
object Libraries {
    @Volatile private var lib: PictureLibrary? = null
    @Volatile private var db: LibraryDatabase? = null

    /** Extra sources by ref prefix (Hobbies Test registers its local lab source here). */
    val sources = java.util.concurrent.ConcurrentHashMap<String, (Context, String) -> AssetSource?>()

    /** Hobbies Test only: pretend the disk has this many free bytes (the "full disk" check). Ignored in the real app. */
    @Volatile var testFreeBytes: Long? = null

    fun root(c: Context) = File(c.applicationContext.filesDir, "library")
    fun exists(c: Context) = c.applicationContext.getDatabasePath(LibraryDatabase.NAME).exists() || root(c).exists()

    fun get(c: Context): PictureLibrary = lib ?: synchronized(this) {
        lib ?: run {
            val app = c.applicationContext
            val d = LibraryDatabase.build(app).also { db = it }
            val root = root(app)
            PictureLibrary(
                root = root,
                store = RoomLibraryStore(d.dao()),
                source = { ref -> sourceFor(app, ref) },
                freeBytes = { (if (BuildConfig.IS_TEST) testFreeBytes else null) ?: LibraryRules.usableSpace(root) },
                generation = { RestoreGuard.epoch.current() },
            ).also { lib = it }
        }
    }

    suspend fun events(c: Context, n: Int = 50): List<LibraryEventRow> { get(c); return db!!.dao().events(n) }

    /** P4-13a: the database the library uses (opened by [get]); the generation queue keeps its table in it. */
    fun database(c: Context): LibraryDatabase { get(c); return db!! }

    private fun sourceFor(c: Context, ref: String): AssetSource? {
        if (ref.startsWith("https://")) return HttpsSource
        val prefix = ref.substringBefore(':', "")
        // P5-04b (review B-M3): imported hero-pack pictures are always readable (app start, retries), not only after an import.
        if (prefix == "pack") return AssetSource { r ->
            val f = runCatching { com.hobbies.tracker.generation.HeroPack.file(c.filesDir, r.removePrefix("pack:")) }.getOrNull() ?: throw IOException("bad picture id")
            f.inputStream()
        }
        return sources[prefix]?.invoke(c, ref)
    }

    /** On start: only if a library exists. Cleans staging, re-queues interrupted downloads, flags missing files. */
    suspend fun recoverOnStart(c: Context): PictureLibrary.Recovery? = if (exists(c)) get(c).recover() else null
}

/**
 * The provider-neutral HTTPS source (D152: the real storage provider is chosen later). HTTPS only, no redirects
 * (a redirect could leave HTTPS), bounded timeouts. Signed or secret URLs are never stored in the library: the
 * manifest's `source` is a stable reference.
 */
object HttpsSource : AssetSource {
    fun allowed(ref: String): Boolean = runCatching { URL(ref).protocol == "https" }.getOrDefault(false)

    override fun open(ref: String): InputStream {
        if (!allowed(ref)) throw IOException("only https sources are allowed")
        val con = URL(ref).openConnection() as HttpURLConnection
        con.instanceFollowRedirects = false
        con.connectTimeout = 15_000
        con.readTimeout = 30_000
        val code = con.responseCode
        if (code != 200) { con.disconnect(); throw IOException("HTTP $code") }
        return con.inputStream
    }
}
