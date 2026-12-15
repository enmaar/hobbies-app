package com.hobbies.tracker.cloud

import java.net.URLDecoder

/**
 * Rules for the emailed sign-in link (pure, unit-tested in LoginLinkTest).
 *
 * A link is only taken when this phone asked for it a short while ago and is not signed in yet, and the account the
 * server confirms for the link has the email address that was asked for. Anything else is refused and changes nothing.
 */
object LoginLink {
    /** How long after "Send link" a link is still taken. Supabase email links last one hour. */
    const val PENDING_MAX_MS = 60 * 60 * 1000L
    /** A small allowance for the phone clock moving back after the request. */
    const val CLOCK_SLACK_MS = 5 * 60 * 1000L

    const val NOT_REQUESTED = "This sign-in link wasn't asked for on this phone. Start signing in from Settings."
    const val EXPIRED = "This sign-in link is too old. Send a new one from Settings."
    const val ALREADY_SIGNED_IN = "You're already signed in. Sign out in Settings first to use another account."
    const val OTHER_ACCOUNT = "This sign-in link is for another email address, so it was not used."
    const val INCOMPLETE = "The sign-in link was incomplete. Send a new one from Settings."
    /** A link that came back with an error: a fixed text, never the wording carried in the link. */
    const val LINK_FAILED = "That sign-in link didn't work (it may be old or already used). Send a new one from Settings."
    const val GENERIC = "Sign-in didn't work. Send a new link from Settings."

    /** What the cloud store says right now: the session and when this phone asked for a link. */
    data class State(val session: CloudSession, val pendingAt: Long)

    /**
     * The whole decision for one link, in order (unit-tested with fakes in LoginLinkTest):
     * 1. refuse unless this phone is signed out and asked for a link recently (before anything else, so an unrequested
     *    link can't even choose the text the app shows);
     * 2. refuse a link that carries an error or no refresh token;
     * 3. let the server exchange the refresh token ([exchange] returns its answer and the email it confirms);
     * 4. read the store again (the owner may have cancelled or changed the email meanwhile) and refuse unless the
     *    confirmed email is the one asked for;
     * 5. [save] the server's answer; it checks the same rule again inside the store write (the expected email is passed).
     * Every refusal throws CloudError before [save], so a refused link changes nothing.
     */
    suspend fun <A> take(
        params: Map<String, String>,
        now: () -> Long,
        read: suspend () -> State,
        exchange: suspend (refreshToken: String) -> Pair<A, String?>,
        save: suspend (answer: A, expectedEmail: String) -> Unit,
    ) {
        refuseUnlessRequested(read(), now())
        if (params.containsKey("error") || params.containsKey("error_description") || params.containsKey("error_code")) {
            throw CloudError(LINK_FAILED)
        }
        val refresh = params["refresh_token"]?.takeIf { it.isNotBlank() } ?: throw CloudError(INCOMPLETE)
        val (answer, confirmed) = exchange(refresh)
        val pendingEmail = refuseUnlessRequested(read(), now())
        if (!sameEmail(pendingEmail, confirmed)) throw CloudError(OTHER_ACCOUNT)
        save(answer, pendingEmail)
    }

    /**
     * The last check, inside the store write itself: the store must still wait for a link to exactly [expectedEmail],
     * recently, and be signed out. Throws the reason otherwise (a throw inside the write leaves the store unchanged).
     */
    fun mayStore(state: State, now: Long, expectedEmail: String) {
        if (refuseUnlessRequested(state, now) != expectedEmail) throw CloudError(OTHER_ACCOUNT)
    }

    /** Throws the reason a link may not be taken now; returns the email this phone asked a link for. */
    fun refuseUnlessRequested(state: State, now: Long): String {
        precheck(state.session, state.pendingAt, now)?.let { throw CloudError(it) }
        return state.session.pendingEmail
    }

    /** The key=value pairs of a link's fragment (or query). Bad escapes are skipped, never fatal. */
    fun params(fragmentOrQuery: String?): Map<String, String> =
        (fragmentOrQuery ?: "").split('&').mapNotNull {
            val p = it.split('=', limit = 2)
            if (p.size != 2 || p[0].isEmpty()) return@mapNotNull null
            val v = runCatching { URLDecoder.decode(p[1], "UTF-8") }.getOrNull() ?: return@mapNotNull null
            p[0] to v
        }.toMap()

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
