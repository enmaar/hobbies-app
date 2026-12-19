package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.cloud.HeroToday
import com.hobbies.tracker.cloud.HeroView
import com.hobbies.tracker.cloud.HeroViewSections
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * P7-06 C1 (D606), Hobbies Test only. KEY=value lines; never prints names, words or row JSON. Builds both display rows
 * from the real hero and history of this phone, in memory: nothing is sent (Hobbies Test has no online profile).
 *   rows  ROUND (the reward round run first), VIEW_V, VIEW_READ (strict reader: ok / refused), SEC_UNKNOWN (a section the reader doesn't know: none / name),
 *         SEC_HIDDEN (sections the reader hides: count), TODAY (built / none = rewards still to pay or no class),
 *         TODAY_READ, TODAY_SECS (shown section count), TODAY_SAME (a second build at the same clock is identical),
 *         LEAK (a never-listed or private key in the view's sections or the today row, or a core look other than "own look": none / the key), SIZE_OK (view under the cap)
 */
object P706Hooks {
    private val private = HeroViewSections.NEVER_KEYS + setOf("secrets", "prayer", "gym", "habit", "fitness", "story", "chapter")

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val store = c.applicationContext.rpgStore
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "rows" -> {
                // Review B-F4: earlier sections may leave a round to pay; run it first (as the app does before a sync).
                line("ROUND", store.process())
                val now = System.currentTimeMillis()
                val zone = java.time.ZoneId.systemDefault()
                val built = store.cloudToday(now, zone); val hero = built.hero; val content = built.content
                val view = HeroView.build(hero as JsonObject, 1, "smoke-epoch")
                val read = HeroView.read(view)
                line("VIEW_V", (view["v"] as? JsonPrimitive)?.content)
                line("VIEW_READ", if (read != null) "ok" else "refused")
                line("SEC_UNKNOWN", (view["sec"] as? JsonObject)?.keys?.firstOrNull { it !in HeroViewSections.VERSIONS } ?: "none")
                line("SEC_HIDDEN", read?.hidden?.size ?: -1)
                line("SIZE_OK", view.toString().toByteArray(Charsets.UTF_8).size <= HeroViewSections.MAX_BYTES)
                val today = content?.let { HeroToday.wrap(it, 1, "smoke-epoch", null) }
                line("TODAY", if (today != null) "built" else "none")
                val tr = today?.let { HeroToday.read(it) }
                line("TODAY_READ", if (tr != null) "ok" else "refused")
                line("TODAY_SECS", tr?.sections?.size ?: 0)
                line("TODAY_SAME", content != null && store.cloudToday(now, zone).content == content)
                // The never-list holds inside the sections and the today row; the view's v1 core key `look` is allowed but
                // only ever "own look" or null (never a look id).
                val coreLook = (view["look"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val leak = (keysOf(view["sec"] ?: JsonObject(emptyMap())) + (today?.let { keysOf(it) } ?: emptyList())).firstOrNull { k -> private.any { k.equals(it, ignoreCase = true) } }
                line("LEAK", leak ?: if (coreLook != null && coreLook != HeroView.OWN_LOOK) "look-value" else "none")
            }
            else -> line("UNKNOWN", cmd)
        }
    }

    private fun keysOf(e: JsonElement): List<String> = when (e) {
        is JsonObject -> e.keys.toList() + e.values.flatMap { keysOf(it) }
        is JsonArray -> e.flatMap { keysOf(it) }
        else -> emptyList()
    }
}
