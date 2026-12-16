package com.hobbies.tracker.story

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * P6-02b (D253): reading positions and "seen" marks are device display settings. They live in their own small
 * preferences file on this phone ([FILE]): opaque node ids and numbers only, never story text. Not in
 * `PortableSettings`, the Hobbies backup, the online row or Android's own backup (its rules include no shared
 * preferences; a unit test checks). A new phone starts with every chapter marked new; the chapters themselves are safe.
 */
object ReaderMarks {
    const val FILE = "story_reader"
    private const val SEEN = "seen"
    private const val MODE = "mode"

    /** Bumped on every change, so a screen reading the marks recomposes. */
    var changes by mutableIntStateOf(0)
        private set

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun ok(id: String) = StoryRules.isMinted(id, StoryRules.NODE)

    fun seen(c: Context): Set<String> = prefs(c).getStringSet(SEEN, emptySet())!!.filter { ok(it) }.toSet()

    fun markSeen(c: Context, id: String) {
        if (!ok(id)) return
        val now = seen(c)
        if (id in now) return
        prefs(c).edit().putStringSet(SEEN, now + id).apply(); changes++
    }

    /** The saved place in a chapter: [manga] = panel index, else paragraph index. 0 = the start. */
    fun position(c: Context, id: String, manga: Boolean): Int = if (!ok(id)) 0 else prefs(c).getInt(key(id, manga), 0).coerceAtLeast(0)

    fun setPosition(c: Context, id: String, manga: Boolean, index: Int) {
        if (!ok(id)) return
        val p = prefs(c)
        if (p.getInt(key(id, manga), -1) == index) return
        p.edit().putInt(key(id, manga), index.coerceAtLeast(0)).apply()
    }

    /** The reader the owner used last: "novel" or "manga". */
    fun mode(c: Context): String = prefs(c).getString(MODE, "novel").takeIf { it == "manga" } ?: "novel"
    fun setMode(c: Context, m: String) { prefs(c).edit().putString(MODE, if (m == "manga") "manga" else "novel").apply(); changes++ }

    /** Test hook only: forget every mark (a "new phone"). */
    fun clearForTest(c: Context) { prefs(c).edit().clear().commit(); changes++ }

    private fun key(id: String, manga: Boolean) = (if (manga) "m:" else "n:") + id
}
