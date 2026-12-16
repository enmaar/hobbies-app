package com.hobbies.tracker.cloud

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URLDecoder

/**
 * Rules for the emailed sign-in link (pure, unit-tested in LoginLinkTest).
 *
 * A link is only taken when this phone asked for it a short while ago and is not signed in yet, the request it answers
 * is still the current one (same request id, not only the same email), and the account the server confirms has the
 * email address that was asked for. The server's answer must be a complete session. Anything else is refused and
 * changes nothing.
 */
object LoginLink {
    /** How long after "Send link" a link is still taken. Supabase email links last one hour. */
    const val PENDING_MAX_MS = 60 * 60 * 1000L
    /** A small allowance for the phone clock moving back after the request. */
    const val CLOCK_SLACK_MS = 5 * 60 * 1000L
    /** The longest session life accepted from the server (one week); keeps the expiry sum far from overflow. */
    const val MAX_EXPIRES_IN_S = 7 * 24 * 60 * 60L

    const val NOT_REQUESTED = "This sign-in link wasn't asked for on this phone. Start signing in from Settings."
    const val EXPIRED = "This sign-in link is too old. Send a new one from Settings."
    const val ALREADY_SIGNED_IN = "You're already signed in. Sign out in Settings first to use another account."
    const val OTHER_ACCOUNT = "This sign-in link is for another email address, so it was not used."
    const val REPLACED = "Signing in was restarted on this phone meanwhile. Use the link in the newest email."
    const val INCOMPLETE = "The sign-in link was incomplete. Send a new one from Settings."
    const val MALFORMED = "The sign-in link was damaged. Send a new one from Settings."
    /** A link that came back with an error: a fixed text, never the wording carried in the link. */
    const val LINK_FAILED = "That sign-in link didn't work (it may be old or already used). Send a new one from Settings."
    const val GENERIC = "Sign-in didn't work. Send a new link from Settings."

    /** The request this phone made: its email and the random id saved with it when "Send link" was pressed. */
    data class Request(val email: String, val id: String)

    /** What the cloud store says right now: the session, when this phone asked for a link, and that request's id. */
    data class State(val session: CloudSession, val pendingAt: Long, val requestId: String = "")

    /** A complete session from the server (see [session]). */
    data class Session(val access: String, val refresh: String, val userId: String, val email: String?, val expiresIn: Long)

    /**
     * The whole decision for one link, in order (unit-tested with fakes in LoginLinkTest):
     * 1. refuse unless this phone is signed out and has a current, recent request (before anything else, so an
     *    unrequested link can't even choose the text the app shows);
     * 2. refuse a damaged link (bad escape, part without a value, a name given twice), one that carries an error, or
     *    one without a refresh token;
     * 3. let the server exchange the refresh token; [exchange] returns the validated session or throws;
     * 4. read the store again and refuse unless it holds the very same request (same id, not only the same email:
     *    a cancel or a new request meanwhile wins), then unless the confirmed email is the one asked for;
     * 5. [save] the session; the store write checks the same request again inside itself ([mayStore]).
     * Every refusal throws CloudError before [save], so a refused link changes nothing.
     */
    suspend fun take(
        raw: String?,
        now: () -> Long,
        read: suspend () -> State,
        exchange: suspend (refreshToken: String) -> Session,
        save: suspend (session: Session, request: Request) -> Unit,
    ) {
        val request = refuseUnlessRequested(read(), now())
        val params = params(raw) ?: throw CloudError(MALFORMED)
        if (params.keys.any { it in ERROR_KEYS }) throw CloudError(LINK_FAILED)
        val refresh = params["refresh_token"]?.takeIf { it.isNotBlank() } ?: throw CloudError(INCOMPLETE)
        val session = exchange(refresh)
        if (refuseUnlessRequested(read(), now()) != request) throw CloudError(REPLACED)
        if (!sameEmail(request.email, session.email)) throw CloudError(OTHER_ACCOUNT)
        save(session, request)
    }

    private val ERROR_KEYS = setOf("error", "error_description", "error_code")

    /**
     * The last check, inside the store write itself: the store must still hold exactly [request], recently, and be
     * signed out. Throws the reason otherwise (a throw inside the write leaves the store unchanged).
     */
    fun mayStore(state: State, now: Long, request: Request) {
        if (refuseUnlessRequested(state, now) != request) throw CloudError(REPLACED)
    }

    /** Throws the reason a link may not be taken now; returns the request this phone made. */
    fun refuseUnlessRequested(state: State, now: Long): Request {
        precheck(state.session, state.pendingAt, now)?.let { throw CloudError(it) }
        // A request saved by a build before the request id existed counts as too old (send a new link or use the code).
        if (state.requestId.isBlank()) throw CloudError(EXPIRED)
        return Request(state.session.pendingEmail, state.requestId)
    }

    /**
     * The key=value pairs of a link's fragment (or query), or null when the link is damaged: an empty part or name, a
     * bad escape or a name given twice (two refresh tokens are never guessed between). A bare flag without '=' (the
     * server may add one, like `sb`) reads as an empty value. Empty = no pairs.
     */
    fun params(fragmentOrQuery: String?): Map<String, String>? {
        val raw = fragmentOrQuery ?: return emptyMap()
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (part in raw.split('&')) {
            val p = part.split('=', limit = 2)
            if (p[0].isEmpty()) return null
            val k = runCatching { URLDecoder.decode(p[0], "UTF-8") }.getOrNull() ?: return null
            val v = runCatching { URLDecoder.decode(p.getOrElse(1) { "" }, "UTF-8") }.getOrNull() ?: return null
            if (k.isEmpty() || out.put(k, v) != null) return null
        }
        return out
    }

    /**
     * The server's answer to the token exchange, checked whole: non-blank access and refresh tokens, a server user id,
     * and an expiry given as a whole number of seconds from 1 to [MAX_EXPIRES_IN_S]. Null when anything is missing or
     * odd (the link is then refused and nothing is saved). The email may be missing; the email check then refuses.
     */
    fun session(o: JsonObject): Session? {
        fun str(obj: JsonObject?, key: String): String? =
            (obj?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
        val access = str(o, "access_token") ?: return null
        val refresh = str(o, "refresh_token") ?: return null
        val user = o["user"] as? JsonObject ?: return null
        val userId = str(user, "id") ?: return null
        val exp = (o["expires_in"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return null
        if (exp < 1 || exp > MAX_EXPIRES_IN_S) return null
        return Session(access, refresh, userId, str(user, "email"), exp)
    }

    /**
     * What an unexpected sign-in-link error leaves in the error log: only its kind, never its message or cause (which
     * could carry part of a server answer). Tested: no text of the original error survives.
     */
    fun forLog(e: Throwable): Throwable = IllegalStateException("sign-in link failed: ${e.javaClass.simpleName}")

    /** A short fixed code for a refusal text (Hobbies Test logs it for the emulator check; no values). */
    fun code(message: String?): String = when (message) {
        NOT_REQUESTED -> "NOT_REQUESTED"; EXPIRED -> "EXPIRED"; ALREADY_SIGNED_IN -> "ALREADY_SIGNED_IN"
        OTHER_ACCOUNT -> "OTHER_ACCOUNT"; REPLACED -> "REPLACED"; INCOMPLETE -> "INCOMPLETE"; MALFORMED -> "MALFORMED"
        LINK_FAILED -> "LINK_FAILED"; GENERIC -> "GENERIC"; else -> "OTHER"
    }

    /** Null when a link may be checked with the server now; otherwise the reason it is refused. */
    fun precheck(session: CloudSession, pendingAt: Long, now: Long): String? = when {
        session.signedIn || session.userId.isNotBlank() -> ALREADY_SIGNED_IN
        session.pendingEmail.isBlank() -> NOT_REQUESTED
        // A request made before this check existed has no time: treated as too old (the 6-digit code still works).
        pendingAt <= 0L || now - pendingAt > PENDING_MAX_MS || pendingAt - now > CLOCK_SLACK_MS -> EXPIRED
        else -> null
    }

    /** The server-confirmed email of the link's account must be the one this phone asked a link for. */
    fun sameEmail(pendingEmail: String, confirmedEmail: String?): Boolean =
        !confirmedEmail.isNullOrBlank() && pendingEmail.isNotBlank() &&
            confirmedEmail.trim().equals(pendingEmail.trim(), ignoreCase = true)
}
