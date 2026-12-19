package com.hobbies.tracker.sync

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import com.hobbies.tracker.appScope
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.repo
import kotlinx.coroutines.launch

/**
 * Listen has no online account, so Hobbies watches what Listen is playing (title, chapter, position)
 * through Android's media controls. Needs "notification access", which is how Android grants this.
 */
class ListenSyncService : NotificationListenerService() {
    private var msm: MediaSessionManager? = null
    private val watched = HashMap<MediaController, MediaController.Callback>()
    private val clock = ListenClock()
    private var lastMeta: MediaMetadata? = null
    private var lastPosition = 0L
    /**
     * ChatGPT closeout F02 (P7-09h): which connection the callbacks belong to; 0 while disconnected. An attach still on
     * its way when the listener disconnects (or reconnects) finds another number and registers nothing.
     */
    @Volatile private var connection = 0
    private var nextConnection = 0

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> attach(list ?: emptyList()) }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connection = ++nextConnection
        // P7-09 BAT-12: with Listen sync switched off, Hobbies asks Android to stop sending it anything (no binding, no
        // media-session callbacks). Switching it back on asks for the binding again ([rebindIfOn], from the app).
        applicationContext.appScope.launch {
            if (runCatching { !repo.prefs.get().listenSync }.getOrDefault(false)) {
                // Review A2/B2: read again just before, to narrow the window; a switch back on that still lands in it is
                // caught by [onListenerDisconnected] (review P7-09h A2/B L2).
                if (runCatching { !repo.prefs.get().listenSync }.getOrDefault(false)) runCatching { requestUnbind() }
            }
        }
        val m = getSystemService(MediaSessionManager::class.java) ?: return
        msm = m
        val me = ComponentName(this, ListenSyncService::class.java)
        runCatching {
            m.addOnActiveSessionsChangedListener(sessionsListener, me)
            attach(m.getActiveSessions(me))
        }
    }

    override fun onListenerDisconnected() {
        connection = 0
        runCatching { msm?.removeOnActiveSessionsChangedListener(sessionsListener) }
        // ChatGPT closeout F02: on the main thread, where attach registers its callbacks, so none is added after this.
        android.os.Handler(mainLooper).post {
            watched.forEach { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
            watched.clear()
            // Playback timing and what was playing start fresh at the next connect (no listening time across an unbind).
            clock.reset(); lastMeta = null; lastPosition = 0L
        }
        super.onListenerDisconnected()
        // P7-09h review A2/B L2: unbound while Listen sync is (now) on, e.g. switched on just as it unbound: bind again.
        val c = applicationContext
        c.appScope.launch { if (runCatching { c.repo.prefs.get().listenSync }.getOrDefault(false)) rebindIfOn(c, true) }
    }

    private fun attach(list: List<MediaController>) {
        val conn = connection
        if (conn == 0) return
        applicationContext.appScope.launch {
            val s = repo.prefs.get()
            if (!s.listenSync) return@launch
            val listen = list.filter { it.packageName == s.listenPackage }
            android.os.Handler(mainLooper).post {
                if (connection != conn) return@post // ChatGPT closeout F02: disconnected (or reconnected) meanwhile
                watched.keys.filter { it !in listen }.forEach { c -> runCatching { c.unregisterCallback(watched.remove(c)!!) } }
                listen.filter { it !in watched }.forEach { c ->
                    val cb = object : MediaController.Callback() {
                        override fun onPlaybackStateChanged(state: PlaybackState?) = onState(c, state)
                        override fun onMetadataChanged(metadata: MediaMetadata?) { if (metadata != null) lastMeta = metadata }
                    }
                    c.registerCallback(cb)
                    watched[c] = cb
                    c.metadata?.let { lastMeta = it }
                    onState(c, c.playbackState)
                }
            }
        }
    }

    private fun onState(c: MediaController, state: PlaybackState?) {
        c.metadata?.let { lastMeta = it }
        state?.position?.takeIf { it > 0 }?.let { lastPosition = it }
        val playing = state?.state == PlaybackState.STATE_PLAYING
        if (playing) clock.play(System.currentTimeMillis())
        else {
            val minutes = clock.stop(System.currentTimeMillis()) ?: return
            val meta = lastMeta ?: return
            val pos = lastPosition
            val conn = connection
            // ChatGPT closeout F02: disconnected, or Listen sync switched off meanwhile (before Android 13 the listener
            // stays bound until its next connect): nothing is recorded.
            applicationContext.appScope.launch {
                if (listenRecords(conn, connection, runCatching { repo.prefs.get().listenSync }.getOrDefault(false))) record(applicationContext, meta, pos, minutes)
            }
        }
    }

    companion object {
        fun isEnabled(c: Context): Boolean {
            val flat = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(c, ListenSyncService::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
        }

        /**
         * P7-09 BAT-12: Listen sync is (back) on: ask Android to bind the listener again after an unbind. Does nothing
         * without notification access or while it is already bound.
         */
        fun rebindIfOn(c: Context, on: Boolean) {
            val me = ComponentName(c, ListenSyncService::class.java)
            if (on && isEnabled(c)) runCatching { NotificationListenerService.requestRebind(me) }
            // Review A2/B2: switched off while bound: unbind now (Android 13+ can do it from outside the service; older
            // versions unbind at the listener's next connect).
            else if (!on && isEnabled(c) && android.os.Build.VERSION.SDK_INT >= 33) runCatching { NotificationListenerService.requestUnbind(me) }
        }

        fun settingsIntent() = android.content.Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

        /** Saves where Listen is: matches the book by title, then updates the chapter, time left and listening time. */
        suspend fun record(c: Context, meta: MediaMetadata, position: Long, minutes: Int) {
            val album = meta.getString(MediaMetadata.METADATA_KEY_ALBUM)
            val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            val track = meta.getLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER).toInt()
            val duration = meta.getLong(MediaMetadata.METADATA_KEY_DURATION)
            val books = c.repo.allNow().filter { it.type == MediaType.AUDIOBOOK && it.status != Status.FINISHED }
            val names = listOfNotNull(album, title).filter { it.isNotBlank() }
            if (names.isEmpty()) return
            val item = books.firstOrNull { it.linkSource == "listen" && it.linkId != null && names.any { n -> Match.score(n, it.linkId ?: "") > 0.9 } }
                ?: Match.best(names.first(), books, 0.6) { listOf(it.title) }
                ?: names.getOrNull(1)?.let { n -> Match.best(n, books, 0.6) { listOf(it.title) } }
                ?: books.firstOrNull { b -> names.any { n -> Match.compact(n).contains(Match.compact(b.title)) && Match.compact(b.title).length >= 5 } }
                ?: return
            var next = item
            if (track > 0 && track != item.chapter) next = next.copy(chapter = track)
            // One long file means the position is the whole book: we can tell how much is left.
            if (duration > 2 * 3600_000L && position in 1..duration) {
                next = next.copy(minutesLeft = ((duration - position) / 60_000L).toInt(), totalMinutes = (duration / 60_000L).toInt())
            }
            if (item.linkSource == null) next = next.copy(linkSource = "listen", linkId = names.first())
            val units = (next.chapter - item.chapter).coerceAtLeast(0).toDouble()
            if (next == item && minutes < 1) return
            c.repo.recordSync(item, next, minutes.coerceIn(0, 600), units)
        }
    }
}

/** ChatGPT closeout F02 (P7-09h, pure, unit tested): listening time from play to pause; [reset] forgets a running stretch. */
internal class ListenClock {
    private var since = 0L
    fun play(now: Long) { if (since == 0L) since = now }
    /** Paused or stopped: the whole minutes listened, or null when nothing was running. */
    fun stop(now: Long): Int? {
        if (since == 0L) return null
        val m = ((now - since) / 60_000L).toInt().coerceAtLeast(0)
        since = 0L
        return m
    }
    fun reset() { since = 0L }
}

/**
 * ChatGPT closeout F02: a stretch of listening is recorded only while the connection it was heard on ([heard]) is still
 * the current one ([now], 0 = disconnected) and Listen sync is on ([on], read just before).
 */
internal fun listenRecords(heard: Int, now: Int, on: Boolean) = heard != 0 && heard == now && on
