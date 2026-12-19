package com.hobbies.tracker.cloud

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.sync.Http
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.URLEncoder

object CloudConfig {
    val url: String get() = BuildConfig.SUPABASE_URL
    val key: String get() = BuildConfig.SUPABASE_KEY
    val isSetUp: Boolean get() = url.startsWith("https://") && key.isNotBlank()
    // "hobbies://login" in the real app, "hobbies-test://login" in Hobbies Test.
    val REDIRECT: String get() = BuildConfig.LOGIN_SCHEME + "://login"
}

data class CloudSession(
    val userId: String = "",
    val email: String = "",
    val access: String = "",
    val refresh: String = "",
    val expiresAt: Long = 0,
    val pendingEmail: String = "",
) {
    val signedIn: Boolean get() = userId.isNotBlank() && refresh.isNotBlank()
}

class CloudError(message: String) : Exception(message)

/** A token refresh answered [code]: true only when the session is really gone (4xx except 408 timeout and 429 rate limit). */
internal fun refreshGone(code: Int) = code in 400..499 && code != 408 && code != 429

// Kept apart from the settings and left out of backups (see res/xml/backup_rules.xml).
private val Context.cloudStore by preferencesDataStore("cloud")

/** Email sign-in for the online profile: a link (or a 6-digit code) from Supabase Auth. */
class CloudAuth(private val context: Context) {
    private object K {
        val user = stringPreferencesKey("user_id")
        val email = stringPreferencesKey("email")
        val access = stringPreferencesKey("access")
        val refresh = stringPreferencesKey("refresh")
        val exp = longPreferencesKey("expires_at")
        val pending = stringPreferencesKey("pending_email")
        // When "Send link" was pressed on this phone (LoginLink.precheck); kept and cleared with pending_email.
        val pendingAt = longPreferencesKey("pending_at")
        // A random id for that request (D340 closeout F01): a link is tied to the request, not only to its email.
        val pendingId = stringPreferencesKey("pending_id")
    }

    val flow: Flow<CloudSession> = context.cloudStore.data.map {
        CloudSession(it[K.user] ?: "", it[K.email] ?: "", it[K.access] ?: "", it[K.refresh] ?: "", it[K.exp] ?: 0, it[K.pending] ?: "")
    }

    suspend fun get(): CloudSession = flow.first()

    private val refreshLock = Mutex()
    private val linkLock = Mutex()

    private fun base() = CloudConfig.url
    private fun headers() = mapOf("apikey" to CloudConfig.key)

    /** Emails a sign-in link (and code). */
    suspend fun sendLink(email: String) {
        val e = email.trim()
        if (!e.contains('@')) throw CloudError("That doesn't look like an email address")
        val body = buildJsonObject {
            put("email", e)
            put("create_user", true)
        }.toString()
        val url = "${base()}/auth/v1/otp?redirect_to=" + URLEncoder.encode(CloudConfig.REDIRECT, "UTF-8")
        val r = io { Http.postJson(url, body, headers()) }
        if (r.code !in 200..299) throw CloudError(message(r.body, "Couldn't send the email"))
        context.cloudStore.edit {
            it[K.pending] = e; it[K.pendingAt] = System.currentTimeMillis(); it[K.pendingId] = java.util.UUID.randomUUID().toString()
        }
    }

    /** The 6-digit code from the email, for when the link was opened on another device. */
    suspend fun verifyCode(email: String, code: String) {
        val body = buildJsonObject {
            put("type", "email")
            put("email", email.trim())
            put("token", code.filter { it.isDigit() })
        }.toString()
        val r = io { Http.postJson("${base()}/auth/v1/verify", body, headers()) }
        if (r.code !in 200..299) throw CloudError(message(r.body, "That code didn't work"))
        saveSession(Http.json.parseToJsonElement(r.body).jsonObject)
    }

    /**
     * <scheme>://login#access_token=…&refresh_token=…&expires_in=… (or ?error=… / #error=…).
     *
     * Taken only when this phone asked for a link (LoginLink.precheck), and only after the server confirms that the
     * link's account has the email that was asked for. The link's own access token is never stored: its refresh token
     * is exchanged with the server once and the session the server returns is saved. A refused link changes nothing.
     */
    suspend fun handleRedirect(uri: Uri): Boolean {
        if (uri.scheme != BuildConfig.LOGIN_SCHEME || uri.host != "login") return false
        try {
            linkLock.withLock {
                LoginLink.take(
                    raw = uri.encodedFragment ?: uri.encodedQuery,
                    now = System::currentTimeMillis,
                    read = ::linkState,
                    exchange = { refresh ->
                        if (!CloudConfig.isSetUp) throw CloudError("This build has no online profile")
                        val body = buildJsonObject { put("refresh_token", refresh) }.toString()
                        val r = io { Http.postJson("${base()}/auth/v1/token?grant_type=refresh_token", body, headers()) }
                        if (r.code !in 200..299) throw CloudError(LoginLink.LINK_FAILED)
                        val o = runCatching { Http.json.parseToJsonElement(r.body).jsonObject }.getOrNull()
                        o?.let(LoginLink::session) ?: throw CloudError(LoginLink.GENERIC)
                    },
                    save = ::storeLink,
                )
            }
        } catch (e: CloudError) {
            // Hobbies Test only: a fixed code (never a value) so the emulator run can see the link was handled and why.
            if (BuildConfig.IS_TEST) android.util.Log.i("HobbiesLink", "refused " + LoginLink.code(e.message))
            throw e
        }
        if (BuildConfig.IS_TEST) android.util.Log.i("HobbiesLink", "taken")
        return true
    }

    /** Saves a validated link session in one store write, only while the store still holds exactly [request]. */
    private suspend fun storeLink(s: LoginLink.Session, request: LoginLink.Request) {
        context.cloudStore.edit {
            LoginLink.mayStore(state(it), System.currentTimeMillis(), request)
            it[K.user] = s.userId; it[K.email] = s.email ?: request.email; it[K.access] = s.access; it[K.refresh] = s.refresh
            it[K.exp] = System.currentTimeMillis() + s.expiresIn * 1000
            it.remove(K.pending); it.remove(K.pendingAt); it.remove(K.pendingId)
        }
    }

    private suspend fun linkState(): LoginLink.State = state(context.cloudStore.data.first())

    /** The session and the link request time from one snapshot of the cloud store. */
    private fun state(p: androidx.datastore.preferences.core.Preferences) = LoginLink.State(
        CloudSession(p[K.user] ?: "", p[K.email] ?: "", p[K.access] ?: "", p[K.refresh] ?: "", p[K.exp] ?: 0, p[K.pending] ?: ""),
        p[K.pendingAt] ?: 0L,
        p[K.pendingId] ?: "",
    )

    private suspend fun saveSession(o: JsonObject) {
        val access = o["access_token"]?.jsonPrimitive?.content ?: throw CloudError("No session came back")
        val refresh = o["refresh_token"]?.jsonPrimitive?.content ?: ""
        val expiresIn = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600
        val user = o["user"]?.jsonObject
        val claims = jwtClaims(access)
        store(
            user?.get("id")?.jsonPrimitive?.content ?: claims["sub"] ?: "",
            user?.get("email")?.jsonPrimitive?.content ?: claims["email"] ?: "",
            access, refresh, expiresIn,
        )
    }

    /** Saves a session from the 6-digit code or a token refresh in one store write (the link path uses [storeLink]). */
    private suspend fun store(user: String, email: String, access: String, refresh: String, expiresIn: Long) {
        if (user.isBlank()) throw CloudError("Sign-in didn't say who you are")
        context.cloudStore.edit {
            it[K.user] = user; it[K.email] = email; it[K.access] = access; it[K.refresh] = refresh
            it[K.exp] = System.currentTimeMillis() + expiresIn * 1000
            it.remove(K.pending); it.remove(K.pendingAt); it.remove(K.pendingId)
        }
    }

    suspend fun cancelPending() = context.cloudStore.edit { it.remove(K.pending); it.remove(K.pendingAt); it.remove(K.pendingId) }

    suspend fun signOut() = context.cloudStore.edit { it.clear() }

    /** A valid access token, refreshed when it is about to run out. Null when signed out. */
    // P7-09 part 2 (DEFERRED L643): only an answer that says the session is gone signs out; a timeout (408) or "too many
    // requests" (429) is "can't reach right now", so the next sync simply tries again.
    suspend fun token(): String? = refreshLock.withLock {
        val s = get()
        if (!s.signedIn) return null
        if (s.expiresAt - System.currentTimeMillis() > 120_000) return s.access
        val body = buildJsonObject { put("refresh_token", s.refresh) }.toString()
        val r = io { Http.postJson("${base()}/auth/v1/token?grant_type=refresh_token", body, headers()) }
        when {
            r.code in 200..299 -> { saveSession(Http.json.parseToJsonElement(r.body).jsonObject); get().access }
            refreshGone(r.code) -> { signOut(); throw CloudError("You were signed out of your online profile. Sign in again in Settings.") }
            else -> throw CloudError("The online profile can't be reached right now")
        }
    }

    /** A one-time code (valid 5 minutes) to sign in on a computer without email. */
    suspend fun computerCode(): String {
        val t = token() ?: throw CloudError("Not signed in")
        val r = io {
            Http.postJson(
                "${base()}/functions/v1/hobbies-pair",
                buildJsonObject { put("action", "create") }.toString(),
                mapOf("apikey" to CloudConfig.key, "Authorization" to "Bearer $t"),
            )
        }
        val o = runCatching { Http.json.parseToJsonElement(r.body).jsonObject }.getOrNull()
        if (r.code !in 200..299) throw CloudError(o?.get("error")?.jsonPrimitive?.content ?: "Couldn't make a code (${r.code})")
        return o?.get("code")?.jsonPrimitive?.content ?: throw CloudError("Couldn't make a code")
    }

    private fun jwtClaims(jwt: String): Map<String, String> = runCatching {
        val part = jwt.split('.')[1]
        val text = String(Base64.decode(part, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
        Http.json.parseToJsonElement(text).jsonObject.filterValues { it is JsonPrimitive }.mapValues { it.value.jsonPrimitive.content }
    }.getOrDefault(emptyMap())

    private fun message(body: String, fallback: String): String = runCatching {
        val o = Http.json.parseToJsonElement(body).jsonObject
        (o["msg"] ?: o["error_description"] ?: o["message"] ?: o["error"])?.jsonPrimitive?.content
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallback
}

internal suspend fun <T> io(block: () -> T): T = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }
