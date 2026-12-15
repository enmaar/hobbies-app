package com.hobbies.tracker.backup

import android.content.Context
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.discovery.Discovery
import com.hobbies.tracker.discovery.DiscoveryState
import com.hobbies.tracker.discovery.DiscoveryStore
import com.hobbies.tracker.discovery.DislikeReason
import com.hobbies.tracker.discovery.Verdict
import com.hobbies.tracker.net.Fetch
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.ui.screens.DiscoverProof
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * P7-01 proof (Hobbies Test only): the Discover page's controller through the real store and the real network.
 * Comma-separated steps, then KEY=value lines.
 *   reset            : delete the phone-only discovery file and the page's state
 *   load             : read the file, the owner's list (read only) and the Kobo switch, as the page does
 *   refresh          : the page's Refresh (live free sources, the app's normal https transport)
 *   offline          : Refresh with a transport that never connects (every category keeps its last list, AC3)
 *   cat:<TYPE>       : the category chip (GAME, MANGA, ANIME, SERIES, AUDIOBOOK, EBOOK)
 *   like[:n] / unlike[:n] : Like / undo on the current category's title at place n (0 = top, the default)
 *   dislike:<REASON> : Not for me on the top title (TOO_LONG, NOT_MY_GENRE, ALREADY_KNOW, JUST_HIDE)
 *   clear            : Clear feedback
 *   ask              : open the Not-for-me reasons of the top title (for the screenshot)
 * Every call prints: ALLOWED, CAT, CATS, per category N_<T> / STATUS_<T> / TOP_<T>, TRACE (every listed title traces
 * to a source answer), FEEDBACK, FILE (the file exists), LIB (hash of the owner's titles and logs) and HERO (hash of
 * the hero's save) so the device check can prove nothing else changed, and up to 5 SAMPLE_<T> lines.
 */
object P701Hooks {
    private object NoNet : Fetch {
        override fun get(url: String): String = throw java.io.IOException("offline (test)")
        override fun post(url: String, body: String): String = throw java.io.IOException("offline (test)")
    }

    suspend fun step(c: Context, arg: String, out: StringBuilder) {
        val app = c.applicationContext
        fun line(k: String, v: Any?) { out.append(k).append('=').append(v).append('\n') }
        var acted: String? = null
        arg.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { cmd ->
            when {
                cmd == "reset" -> {
                    withContext(Dispatchers.IO) { File(app.filesDir, DiscoveryStore.FILE).delete() }
                    withContext(Dispatchers.Main) { DiscoverProof.state = DiscoveryState(); DiscoverProof.askingFor = null; DiscoverProof.category = MediaType.ANIME }
                }
                cmd == "load" -> DiscoverProof.load(app)
                cmd == "refresh" -> DiscoverProof.refresh(app)
                cmd == "offline" -> DiscoverProof.refresh(app, NoNet)
                cmd.startsWith("cat:") -> withContext(Dispatchers.Main) { DiscoverProof.category = MediaType.valueOf(cmd.removePrefix("cat:")); DiscoverProof.askingFor = null }
                cmd.substringBefore(':') in setOf("like", "unlike") || cmd.startsWith("dislike:") || cmd == "ask" -> {
                    val at = if (cmd.startsWith("like:") || cmd.startsWith("unlike:")) cmd.substringAfter(':').toInt() else 0
                    val top = DiscoverProof.ranked()[DiscoverProof.category]?.getOrNull(at)?.candidate
                    line("ACTED_ON", top?.key ?: "none")
                    acted = top?.key
                    if (top != null) when {
                        cmd.startsWith("like") -> DiscoverProof.feedback(app, top, Verdict.LIKE)
                        cmd.startsWith("unlike") -> DiscoverProof.feedback(app, top, null)
                        cmd == "ask" -> withContext(Dispatchers.Main) { DiscoverProof.askingFor = top.key }
                        else -> DiscoverProof.feedback(app, top, Verdict.DISLIKE, DislikeReason.valueOf(cmd.removePrefix("dislike:")))
                    }
                }
                cmd == "clear" -> DiscoverProof.clearFeedback(app)
                cmd == "get" -> Unit
                else -> line("ERROR", "unknown step $cmd")
            }
        }
        val ranked = DiscoverProof.ranked()
        line("ALLOWED", DiscoverProof.allowed)
        line("CAT", DiscoverProof.category)
        line("CATS", Discovery.categories(DiscoverProof.koboOn).joinToString("|"))
        val all = DiscoverProof.state.allCandidates()
        ranked.forEach { (t, list) ->
            line("N_$t", list.size)
            line("STATUS_$t", DiscoverProof.statusLine(t).first)
            line("TOP_$t", list.firstOrNull()?.candidate?.key ?: "none")
            list.take(5).forEachIndexed { i, r ->
                val k = r.candidate
                line("SAMPLE_${t}_$i", "${k.key}|${k.source}|${k.sourceId}|${k.rating ?: "-"}|${k.ratingCount ?: "-"}|${"%.1f".format(java.util.Locale.ROOT, r.score)}|${k.title.take(40)}")
            }
        }
        // AC1: every listed title is a stored source answer; its key is the derived key of its source id; its rating
        // line names the source and says "No rating" exactly when the source gave none.
        val shown = ranked.values.flatten().map { it.candidate }
        val traced = shown.all { s ->
            s in all && s.key == Discovery.key(s.source, s.sourceId) && s.title.isNotBlank() &&
                Discovery.ratingLine(s).contains(Discovery.sourceName(s.source)) && (s.rating == null) == Discovery.ratingLine(s).startsWith("No rating")
        }
        line("TRACE", if (shown.isEmpty()) "empty" else traced)
        line("SHOWN", shown.size)
        // Where the title acted on now stands in its category (-1 = hidden / not listed).
        acted?.let { k -> line("RANK_OF_ACTED", ranked[DiscoverProof.category]?.indexOfFirst { it.candidate.key == k } ?: -1) }
        line("FEEDBACK", DiscoverProof.state.feedback.joinToString("|") { "${it.verdict}:${it.reason ?: "-"}:${it.key}" }.ifEmpty { "none" })
        line("FILE", File(app.filesDir, DiscoveryStore.FILE).exists())
        // A content digest (the saved JSON form), not hashCode(): a restart reloads the rows as new objects.
        val snap = app.repo.snapshotNow()
        val j = kotlinx.serialization.json.Json
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(
            (j.encodeToString(kotlinx.serialization.builtins.ListSerializer(com.hobbies.tracker.data.Item.serializer()), snap.items.sortedBy { it.id }) +
                j.encodeToString(kotlinx.serialization.builtins.ListSerializer(com.hobbies.tracker.data.LogEntry.serializer()), snap.logs.sortedBy { it.id })).toByteArray(),
        ).joinToString("") { "%02x".format(it) }.take(16)
        line("LIB", "${snap.items.size}:${snap.logs.size}:$digest")
        line("NOTES", com.hobbies.tracker.discovery.DiscoverySources.notes.take(6).joinToString(" | ").ifEmpty { "none" })
        line("HERO", app.rpgStore.state.value.hashCode())
    }
}
