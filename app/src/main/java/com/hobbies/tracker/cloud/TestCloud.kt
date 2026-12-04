package com.hobbies.tracker.cloud

import android.content.Context
import com.hobbies.tracker.BuildConfig
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.URL

/**
 * B04b: Hobbies Test's ISOLATED test server for the emulator check (supabase/tests/test-server.mjs: a throwaway
 * database with made-up data on the test machine). Never the online profile:
 * - Only in Hobbies Test (BuildConfig.IS_TEST). The real app never reads this file.
 * - Read from files/test_cloud.json in Hobbies Test's private folder, which only adb (run-as) can write.
 * - Only plain http to the emulator's host (10.0.2.2) or this device itself; anything else is refused, so it can't
 *   point at the live project even by mistake.
 */
internal object TestCloud {
    data class Server(val url: String, val token: String, val userId: String)

    private val allowedHosts = setOf("10.0.2.2", "127.0.0.1", "localhost")

    fun read(c: Context): Server? {
        if (!BuildConfig.IS_TEST) return null
        val f = File(c.filesDir, "test_cloud.json")
        if (!f.isFile) return null
        return runCatching {
            val o = CloudRows.json.parseToJsonElement(f.readText()).jsonObject
            val url = o["url"]!!.jsonPrimitive.content.trimEnd('/')
            val token = o["token"]!!.jsonPrimitive.content
            accept(url, token)?.let { Server(it, token, o["user"]?.jsonPrimitive?.contentOrNull ?: "test-user-b04b") }
        }.getOrNull()
    }

    /** The url when it is an allowed test address, else null. */
    fun accept(url: String, token: String): String? {
        val u = runCatching { URL(url) }.getOrNull() ?: return null
        if (u.protocol != "http" || u.host !in allowedHosts || token.isBlank()) return null
        if (url.contains("supabase", ignoreCase = true)) return null
        return url
    }
}
