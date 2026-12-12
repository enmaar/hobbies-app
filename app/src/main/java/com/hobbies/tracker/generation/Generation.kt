package com.hobbies.tracker.generation

import android.content.Context
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.pictures.AssetSource
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.rpgStore
import java.io.File

/**
 * P4-13a (D154): the app's one generation queue. Hobbies Test only in this batch: it runs against the free in-app
 * [MockGenGateway]; the real app has no queue yet (P4-13b adds the AI Workshop screen; the always-on gateway connection
 * is decided later with its own owner card). So the real app never plans, asks or pays for anything here.
 */
object Generation {
    @Volatile private var queue: GenQueue? = null
    @Volatile private var mockGateway: MockGenGateway? = null

    val enabled: Boolean get() = BuildConfig.IS_TEST

    /** The save history of the hero on this phone, or null before a hero exists. */
    fun history(c: Context): String? {
        val s = c.applicationContext.rpgStore.state.value
        return if (s.startedAt > 0) GenKeys.historyId(s.startedAt, s.seed) else null
    }

    fun mock(c: Context): MockGenGateway? { get(c); return mockGateway }

    fun get(c: Context): GenQueue? {
        if (!enabled) return null
        return queue ?: synchronized(this) {
            queue ?: run {
                val app = c.applicationContext
                val gw = MockGenGateway(FilePersist(File(app.filesDir, "gen-mock")), app.packageName).also { mockGateway = it }
                // The library downloads a delivered picture through its own checked path from this source.
                Libraries.sources["gen"] = { _, _ -> AssetSource { ref -> gw.open(ref.removePrefix("gen:")) } }
                val lib = Libraries.get(app)
                val db = Libraries.database(app)
                GenQueue(RoomJobStore(db), gw, lib, app.packageName, history = { history(app) }).also { queue = it }
            }
        }
    }

    /** The mock gateway's state and picture bytes on disk (Hobbies Test only; never in a backup). */
    private class FilePersist(private val dir: File) : MockGenGateway.Persist {
        private val state = File(dir, "state.json")
        override fun load(): String? = if (state.isFile) state.readText() else null
        override fun save(text: String) {
            dir.mkdirs()
            val tmp = File(dir, "state.json.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(state)) { state.delete(); tmp.renameTo(state) }
        }
        override fun putBytes(sha: String, b: ByteArray) { require(GenRules.SHA.matches(sha)); dir.mkdirs(); File(dir, "$sha.png").writeBytes(b) }
        override fun bytes(sha: String): ByteArray? = if (GenRules.SHA.matches(sha)) File(dir, "$sha.png").takeIf { it.isFile }?.readBytes() else null
    }
}
