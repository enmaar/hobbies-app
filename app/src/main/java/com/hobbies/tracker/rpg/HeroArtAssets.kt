package com.hobbies.tracker.rpg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import org.json.JSONObject

/**
 * Loads the painted hero art from assets/hero:
 *  background/bg_{dawn,day,dusk,night}.webp, house/house_0..9.webp,
 *  <class>/body_{a,b,c,d}.webp + weapon_0..9.webp + anchors.json (fist/elbow per body, fist/cuff per weapon).
 * A class without a folder keeps the simple drawn hero. Decoded pictures are cached.
 */
class HeroArtAssets private constructor(private val ctx: Context) {
    // P7-09d (PERF-12): the cache size follows the phone's memory class (an eighth of it, 12-28 MB), not a fixed 28 MB.
    private val cache = object : LruCache<String, Bitmap>(cacheBytes(memoryClassMb(ctx))) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val missing = HashSet<String>()
    private val classes = HashMap<HeroClass, ClassArt?>()

    @Synchronized
    private fun load(path: String): Bitmap? {
        cache.get(path)?.let { return it }
        if (path in missing) return null
        val b = runCatching { ctx.assets.open(path).use { BitmapFactory.decodeStream(it) } }.getOrNull()
        if (b == null) missing += path else cache.put(path, b)
        return b
    }

    fun background(sky: String): Bitmap? = load("hero/background/bg_$sky.webp") ?: load("hero/background/bg_night.webp")
    fun house(level: Int): Bitmap? = load("hero/house/house_${level.coerceIn(0, 9)}.webp")

    @Synchronized
    fun hero(cls: HeroClass): ClassArt? = classes.getOrPut(cls) {
        val dir = "hero/${cls.name.lowercase()}"
        runCatching {
            val json = ctx.assets.open("$dir/anchors.json").bufferedReader().use { JSONObject(it.readText()) }
            ClassArt(dir, json)
        }.getOrNull()
    }

    inner class ClassArt(private val dir: String, private val json: JSONObject) {
        fun body(look: Char): Bitmap? = load("$dir/body_$look.webp") ?: load("$dir/body_b.webp")
        fun weapon(tier: Int): Bitmap? = load("$dir/weapon_${tier.coerceIn(0, 9)}.webp")

        /** fistX, fistY, elbowX, elbowY in the body picture's pixels. */
        fun bodyAnchors(look: Char): FloatArray? = runCatching {
            val b = json.getJSONObject("body").optJSONObject(look.toString()) ?: json.getJSONObject("body").getJSONObject("b")
            pair(b, "fist", "elbow")
        }.getOrNull()

        /** fistX, fistY, cuffX, cuffY in the weapon picture's pixels. */
        fun weaponAnchors(tier: Int): FloatArray? = runCatching {
            pair(json.getJSONObject("weapon").getJSONObject(tier.coerceIn(0, 9).toString()), "fist", "cuff")
        }.getOrNull()

        /** Where the head is, as a fraction of the body picture's width. */
        fun headX(look: Char): Float? = json.getJSONObject("body").optJSONObject(look.toString())?.optDouble("headX")?.takeIf { !it.isNaN() }?.toFloat()

        private fun pair(o: JSONObject, a: String, b: String): FloatArray {
            val x = o.getJSONArray(a); val y = o.getJSONArray(b)
            return floatArrayOf(x.getDouble(0).toFloat(), x.getDouble(1).toFloat(), y.getDouble(0).toFloat(), y.getDouble(1).toFloat())
        }
    }

    companion object {
        private const val MB = 1024 * 1024

        /** P7-09d (PERF-12): an eighth of the app's memory class, kept between 12 MB and the old 28 MB. */
        fun cacheBytes(memoryClassMb: Int): Int = (memoryClassMb.coerceAtLeast(0).toLong() * MB / 8).coerceIn(12L * MB, 28L * MB).toInt()

        private fun memoryClassMb(c: Context): Int =
            runCatching { (c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).memoryClass }.getOrDefault(0)

        @Volatile private var instance: HeroArtAssets? = null
        fun get(c: Context): HeroArtAssets = instance ?: synchronized(this) { instance ?: HeroArtAssets(c.applicationContext).also { instance = it } }
    }
}
