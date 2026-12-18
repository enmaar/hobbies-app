@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.hobbies.tracker.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import kotlinx.serialization.Serializable

enum class MediaType(val label: String, val unit: String, val plusLabel: String) {
    AUDIOBOOK("Audiobook", "chapter", "+1 chapter"),
    MANGA("Manga", "chapter", "+1 chapter"),
    EBOOK("E-book", "percent", "+5%"),
    GAME("Game", "hour", "+1 hour"),
    ANIME("Anime", "episode", "+1 episode"),
    SERIES("Series", "episode", "+1 episode");

    /** Rough minutes per +1, used for time stats when no timer was used. */
    val defaultMinutes: Int
        get() = when (this) {
            AUDIOBOOK -> 30
            MANGA -> 6
            EBOOK -> 20
            GAME -> 60
            ANIME -> 24
            SERIES -> 45
        }
}

enum class Moment(
    val label: String,
    val tagline: String,
    val emoji: String,
    val color: Long,
    val types: List<MediaType>,
) {
    CAR("In the car", "Audiobook on the road", "🚗", 0xFFFFB454, listOf(MediaType.AUDIOBOOK)),
    QUICK("Quick moments", "Manga in short bursts", "📖", 0xFFFF7AB6, listOf(MediaType.MANGA)),
    KOBO("Kobo reading", "A good book on your Kobo", "📚", 0xFF9BE38B, listOf(MediaType.EBOOK)),
    DECK("Steam Deck", "An RPG at home", "🎮", 0xFFA78BFA, listOf(MediaType.GAME)),
    BIG_SCREEN("Big screen", "From your shelf of unplayed games", "📺", 0xFF5EEAD4, listOf(MediaType.GAME)),
    BEDTIME("Bedtime", "1–2 episodes before sleep", "🌙", 0xFF8EA2FF, listOf(MediaType.ANIME, MediaType.SERIES));

    val defaultType: MediaType get() = types.first()
}

enum class Status { ACTIVE, UP_NEXT, ON_HOLD, FINISHED }

/**
 * B18: the values of [Item.shelf]. Kept as text (not new statuses) so the four statuses that the web, Claude and older
 * phones know stay exactly as they are: to them a Someday or abandoned title is simply "On hold" (never actionable,
 * never promoted to current pick).
 */
object Shelf {
    const val SOMEDAY = "SOMEDAY"
    const val ABANDONED = "ABANDONED"
    /**
     * B21 (D66): caught up with everything that is out of an ongoing manga or show; waiting for more. A shelf of ON_HOLD
     * like Someday/Abandoned, so the web, Claude and older phones simply see "On hold" (never actionable, never promoted).
     */
    const val CAUGHT_UP = "CAUGHT_UP"
    /**
     * P4-03 (D101): a book of a switched-off moment (Kobo) that was in Up next, kept with its queue order. Set and cleared
     * only by the moment switch ([MomentSwitch]); older web, Claude and phone versions read it as "On hold" (Paused).
     */
    const val ARCHIVED = "ARCHIVED"
    /** P4-03 (D101): the same, for the book that was the moment's current pick (it becomes the current pick again). */
    const val ARCHIVED_PICK = "ARCHIVED_PICK"

    fun isArchived(shelf: String?) = shelf == ARCHIVED || shelf == ARCHIVED_PICK
}

/** B18: the places a title can be in the library (P4-03 added Archived). Only NOW and UP_NEXT are actionable. */
enum class Place(val label: String, val tag: String) {
    NOW("Now", "NOW"),
    UP_NEXT("Up next", "UP NEXT"),
    SOMEDAY("Someday", "SOMEDAY"),
    PAUSED("Paused", "PAUSED"),
    CAUGHT_UP("Caught up", "CAUGHT UP"),
    ABANDONED("Abandoned", "ABANDONED"),
    FINISHED("Finished", "FINISHED"),
    /** P4-03 (D101): kept while its moment is switched off (Kobo); back exactly when the moment is switched on. */
    ARCHIVED("Archived", "ARCHIVED"),
}

@Serializable
@Entity(tableName = "items", indices = [Index("moment"), Index("status")])
data class Item(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val type: MediaType,
    val moment: Moment,
    val status: Status = Status.UP_NEXT,
    val queueOrder: Int = 0,
    val coverUrl: String? = null,
    val bannerUrl: String? = null,
    val description: String? = null,
    val creator: String? = null,
    val year: String? = null,
    val source: String? = null,
    val externalId: String? = null,
    // Books & manga
    val chapter: Int = 0,
    val totalChapters: Int? = null,
    val minutesLeft: Int? = null,
    val totalMinutes: Int? = null,
    // Games
    val hoursPlayed: Double = 0.0,
    val percent: Int = 0,
    // Anime & series
    val season: Int = 1,
    val episode: Int = 0,
    val seasonEpisodes: String? = null, // comma separated episode count per season
    val episodeMinutes: Int? = null,
    // Dates
    val addedAt: Long = System.currentTimeMillis(),
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val lastActivityAt: Long? = null,
    // Added in database version 2
    val rating: Int? = null,          // 1..5 stars, given when finished
    val note: String? = null,         // one-line note, given when finished
    val linkSource: String? = null,   // "steam", "psn", "anilist", "trakt" or "listen"
    val linkId: String? = null,       // the id of this title in that service
    val achievementPct: Int? = null,  // trophies / achievements earned, in percent
    // Added in database version 3 (B04b)
    /** Fields of this title that came from the online profile but this app version doesn't know (a JSON object), kept and sent back unchanged. */
    // Left out of backups while empty, so the seal of every older backup (computed without this field) still matches.
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val extra: String? = null,
    // Added in database version 4 (B17)
    /**
     * A favourite quote, given when finished (optional, editable later). Left out of backups and online rows while
     * never set, so older backup seals and online rows stay exactly as they were. Clearing a quote that was set stores
     * "" (not null), so the removal also reaches the online profile; blank means "no quote" everywhere.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val quote: String? = null,
    // Added in database version 5 (B18)
    /**
     * Which list an ON_HOLD title is on: [Shelf.SOMEDAY] (the wishlist, apart from the actionable Up next queue) or
     * [Shelf.ABANDONED] (stopped on purpose). null or "" = paused (every ON_HOLD title from before B18 stays paused).
     * Only read while the status is ON_HOLD, so a web or Claude client that only knows the four statuses can never make a
     * title look like two things at once. Left out of backups and online rows while never set; once set, clearing stores
     * "" (like [quote]) so the change also reaches the online profile.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val shelf: String? = null,
    /** B18: a favourite. null = never set (left out of backups and rows); un-favouriting stores false so it syncs. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val favorite: Boolean? = null,
    // Added in database version 6 (B20)
    /**
     * B20 (D63): how long the whole title is, with its source, range and confidence ([LengthEstimate]). null = never set
     * (left out of backups and online rows, so older seals and rows stay exactly as they were); clearing a set value
     * stores [LengthEstimate.CLEARED] so the removal also reaches the online profile. Unknown is never 0.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val length: LengthEstimate? = null,
    // Added in database version 7 (B22)
    /**
     * B22 (D74): the title's tags, comma-separated in [Tags]' spelling ("cozy,comfort rewatch"). null = never set (left
     * out of backups and online rows, so older seals and rows stay exactly as they were); clearing every tag stores ""
     * so the removal also reaches the online profile.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val tags: String? = null,
    // Added in database version 8 (P7-08, D351/D720)
    /**
     * P7-08 (D351): the history import this title came from (`imp_<32 hex>`, one per import), or null for every title
     * made in Hobbies. Set once when the title is imported and never changed by this app; left out of backups and online
     * rows while null, so older seals and rows stay exactly as they were.
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val importId: String? = null,
    /**
     * P7-08 (D351/D720): what the title was like when it was imported ([com.hobbies.tracker.importx.Imports.Base]), a short
     * versioned text. While the title is dormant (no new progress since the import) it is left out of every reward and
     * count; after that only progress above this point pays. Null with [importId].
     */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val importBase: String? = null,
) {
    /** B18: where this title is in the library (derived from the status and, for ON_HOLD, the shelf). */
    val place: Place
        get() = when (status) {
            Status.ACTIVE -> Place.NOW
            Status.UP_NEXT -> Place.UP_NEXT
            Status.FINISHED -> Place.FINISHED
            Status.ON_HOLD -> when (shelf) {
                Shelf.SOMEDAY -> Place.SOMEDAY
                Shelf.ABANDONED -> Place.ABANDONED
                Shelf.CAUGHT_UP -> Place.CAUGHT_UP
                Shelf.ARCHIVED, Shelf.ARCHIVED_PICK -> Place.ARCHIVED
                else -> Place.PAUSED
            }
        }

    val isFavorite: Boolean get() = favorite == true

    /**
     * B18 closeout F04: Someday and Abandoned titles are set aside, not actionable. No +1, no new timer and no "Open in"
     * until they are deliberately moved back (Up next, current pick, Paused). Metadata, progress corrections and a
     * deliberate "Mark as finished" stay allowed, and a timer that is already running can always be stopped.
     * B21 closeout F04: a Caught up title (waiting for more to come out) is set aside too; Resume, Start now, Pause
     * instead and "It's really finished" bring it back on purpose.
     */
    val setAside: Boolean get() = place == Place.SOMEDAY || place == Place.ABANDONED || place == Place.CAUGHT_UP || place == Place.ARCHIVED

    /** B17: the favourite quote, or null when there is none (blank counts as none). */
    val quoteText: String? get() = quote?.takeIf { it.isNotBlank() }

    val seasonCounts: List<Int>
        get() = seasonEpisodes?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()

    /**
     * D520: how many seasons come before the current one. A season of 0 or less (the web or the Claude connector could
     * store one) counts as season 1, so progress, What now and the reward engine never crash on it.
     */
    val seasonsBefore: Int get() = if (season <= 1) 0 else season - 1

    val episodesThisSeason: Int?
        get() = seasonCounts.getOrNull(season - 1)?.takeIf { it > 0 }
}

@Serializable
@Entity(tableName = "logs", indices = [Index("itemId"), Index("at"), Index(value = ["opId"], unique = true)])
data class LogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val itemId: Long,
    val moment: Moment,
    val type: MediaType,
    val at: Long = System.currentTimeMillis(),
    val minutes: Int,
    val units: Double,
    val kind: String, // PLUS, TIMER, FINISH
    // Added in database version 3 (B04b)
    /** The operation that made this log (phone, web or Claude). Unique: the same operation never makes two logs. */
    // Both left out of backups while empty, so the seal of every older backup (computed without them) still matches.
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val opId: String? = null,
    /** Fields of this log from the online profile that this app version doesn't know (a JSON object), kept and sent back. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER) val extra: String? = null,
)

/**
 * B04b: an operation (a +1, a timer session, a notification button, a linked-app report, finish, undo, a correction)
 * that was applied on this phone. Kept for the life of the save, so the same operation id is never applied twice, even
 * after a restart, and the same id with a different request is refused instead of being taken as done.
 */
@Serializable
@Entity(tableName = "operations")
data class OpRecord(
    @PrimaryKey val opId: String,
    /** A fixed spelling of the request (kind, title, amount). */
    val hash: String,
    val itemId: Long,
    val logId: Long?,
    val at: Long,
)

/**
 * B04b: a progress operation made on this phone that the online profile hasn't confirmed yet (the outbox). Written in
 * the same transaction as the change itself, removed only after the server confirmed it (or refused it for good).
 * Device-specific: never in backups, cleared when a backup is restored (it belongs to the save history that was left).
 */
@Serializable
@Entity(tableName = "outbox")
data class OutboxEntry(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val opId: String,
    val hash: String,
    /** PLUS, TIMER, SYNC, FINISH, UNDO, SET */
    val kind: String,
    val itemId: Long,
    val logId: Long?,
    /** What is needed to apply it again on the online title (JSON, see cloud/OpReplay.kt). */
    val param: String,
    val at: Long,
)

class Converters {
    @TypeConverter fun fromType(v: MediaType): String = v.name
    @TypeConverter fun toType(v: String): MediaType = MediaType.valueOf(v)
    @TypeConverter fun fromMoment(v: Moment): String = v.name
    @TypeConverter fun toMoment(v: String): Moment = Moment.valueOf(v)
    @TypeConverter fun fromStatus(v: Status): String = v.name
    @TypeConverter fun toStatus(v: String): Status = Status.valueOf(v)
    @TypeConverter fun fromLength(v: LengthEstimate?): String? = LengthEstimate.encode(v)
    @TypeConverter fun toLength(v: String?): LengthEstimate? = LengthEstimate.decode(v)
}
