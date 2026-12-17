package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.cloud.HeroView
import com.hobbies.tracker.rpg.HeroSections
import com.hobbies.tracker.rpgStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * P7-04a (D530-D533), Hobbies Test only. KEY=value lines; never prints names, words or the hero JSON. Works on the
 * real hero of this phone, in memory: nothing is sent online and the save only changes through the real replacement.
 * Commands, comma-separated, in order:
 *   view    the online hero row (RpgStore.cloudJson) and the display row built from it: FORMAT (heroFormat of the row),
 *           PENDING (pending entries in the row, always 0), LEDGER (ledger entries online, always 0), VIEW_KEYS (only
 *           allow-listed keys: ok / the extra key), VIEW_READ (the strict reader takes it: ok / refused), VIEW_V,
 *           LEAK (a phone-only or private field name anywhere in the view: none / the name)
 *   newer   an online copy written by a newer app (heroFormat HERO_FORMAT + 1) is refused: NEWER_REFUSED, NEWER_SAME (hero unchanged)
 *   bad     an online copy with a malformed format ("x") is refused: BAD_REFUSED, BAD_SAME
 *   same    the phone's own online copy replaces the hero: SAME_OK, SAME_SAME (the online row is identical afterwards)
 */
object P704aHooks {
    private val private = listOf("identity", "ledger", "vault", "pending", "claimed", "seed", "wardrobe", "secrets", "prayer", "gym")

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        val store = c.applicationContext.rpgStore
        suspend fun row() = store.cloudJson() as JsonObject
        for (cmd in arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }) when (cmd) {
            "view" -> {
                val hero = row()
                line("FORMAT", (hero[HeroSections.FORMAT_KEY] as? JsonPrimitive)?.content)
                line("PENDING", (hero["pending"] as? JsonArray)?.size ?: 0)
                line("LEDGER", ((hero["ledger"] as? JsonObject)?.get("entries") as? JsonArray)?.size ?: 0)
                val view = HeroView.build(hero, 1, "smoke-epoch")
                line("VIEW_KEYS", view.keys.firstOrNull { it !in HeroView.KEYS } ?: "ok")
                line("VIEW_READ", if (HeroView.read(view) != null) "ok" else "refused")
                line("VIEW_V", (view["v"] as? JsonPrimitive)?.content)
                line("LEAK", keysOf(view).firstOrNull { k -> private.any { k.equals(it, ignoreCase = true) } } ?: "none")
            }
            "newer", "bad" -> {
                val before = row()
                val copy = JsonObject(before + (HeroSections.FORMAT_KEY to if (cmd == "newer") JsonPrimitive(HeroSections.HERO_FORMAT + 1) else JsonPrimitive("x")))
                val ok = store.replaceFromCloud(copy)
                val tag = cmd.uppercase()
                line("${tag}_REFUSED", !ok)
                line("${tag}_SAME", row() == before)
            }
            "same" -> {
                val before = row()
                line("SAME_OK", store.replaceFromCloud(before))
                line("SAME_SAME", row() == before)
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
