package com.hobbies.tracker.importx

import com.hobbies.tracker.data.MediaType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.InputStream
import java.time.LocalDate

/** P7-08 (D350): where a history import comes from. Letterboxd is not one of them: the app has no film type. */
enum class ImportSource(val label: String) {
    GOODREADS("Goodreads"), MAL("MyAnimeList"), STEAM("Steam"), PORTABLE("Hobbies portable");
    companion object {
        /** D350: shown on the import screen and in the report (B47-T03). */
        const val UNSUPPORTED = "Letterboxd: films are not tracked in Hobbies, so a Letterboxd export can't be imported."
    }
}

/** What a row says about the title, in the app's words (mapped later, D350: imports never become a current pick). */
enum class RowStatus { FINISHED, IN_PROGRESS, PAUSED, PLANNED, DROPPED }

/**
 * One readable row of an import file, cleaned and range-checked ([StrictRead]); never written by this build. [units] is
 * the progress in the title's own unit (chapters, episodes, hours, percent); [notes] are honest remarks shown in the
 * preview ("start date dropped: after the finish date").
 */
data class ImportRow(
    val row: Int,
    val source: ImportSource,
    val externalId: String,
    val title: String,
    val type: MediaType,
    val status: RowStatus,
    val creator: String? = null,
    val year: String? = null,
    val rating: Int? = null,
    val addedOn: LocalDate? = null,
    val startedOn: LocalDate? = null,
    val finishedOn: LocalDate? = null,
    val units: Int = 0,
    val totalUnits: Int? = null,
    val playMinutes: Int? = null,
    val timesDone: Int = 0,
    /** Kept for the later import build and the preview (review B-F4): Goodreads ISBN-13 and pages, MyAnimeList volumes. */
    val isbn13: String? = null,
    val pages: Int? = null,
    val volumes: Int? = null,
    val notes: List<String> = emptyList(),
    /** Only for the app's own portable file: the full title as exported (exact round trip). */
    val portable: PortableTitle? = null,
)

/** A read file: the usable rows and the skipped ones, with reasons. A [StrictRead.Refused] never gets this far. */
data class Parsed(val source: ImportSource, val rows: List<ImportRow>, val skipped: List<Skip>, val duplicates: Int = 0)

/** Rows with the same source id: an exact repeat is folded (counted), the same id with different data refuses the file. */
internal fun foldDuplicates(source: ImportSource, rows: List<ImportRow>): Pair<List<ImportRow>, Int> {
    val seen = HashMap<String, ImportRow>()
    val out = ArrayList<ImportRow>()
    var dup = 0
    for (r in rows) {
        val prev = seen[r.externalId]
        if (prev == null) { seen[r.externalId] = r; out.add(r); continue }
        if (prev.copy(row = 0) == r.copy(row = 0)) { dup++; continue }
        StrictRead.refuse("The file lists the same ${source.label} entry twice with different details.")
    }
    return out to dup
}

/**
 * Goodreads "Export library" CSV (D350). Reads only the columns below; the review text, Private Notes and spoiler flags
 * are never read (privacy). Required columns must each appear exactly once; extra columns are ignored.
 */
object GoodreadsCsv {
    val REQUIRED = listOf("Book Id", "Title", "Author", "My Rating", "Year Published", "Date Read", "Date Added", "Exclusive Shelf")

    fun read(input: InputStream, today: LocalDate, ensureActive: () -> Unit = {}): Parsed {
        val (bytes, _) = StrictRead.open(input)
        val csv = Csv(StrictRead.utf8(bytes), ensureActive)
        val header = csv.record() ?: StrictRead.refuse("The file is empty.")
        val names = header.map { it.trim() }
        for (req in REQUIRED) {
            val n = names.count { it == req }
            if (n == 0) StrictRead.refuse("This is not a Goodreads export: the column \"$req\" is missing.")
            if (n > 1) StrictRead.refuse("The column \"$req\" appears twice.")
        }
        val at = REQUIRED.associateWith { names.indexOf(it) }
        val rows = ArrayList<ImportRow>()
        val skipped = ArrayList<Skip>()
        var i = 0
        while (true) {
            val rec = csv.record() ?: break
            i++
            if (rec.size != names.size) StrictRead.refuse("Row $i has ${rec.size} fields, the header has ${names.size}.")
            fun f(k: String) = rec[at.getValue(k)]
            val id = StrictRead.digits(f("Book Id"), 1..Int.MAX_VALUE)
            val title = StrictRead.text(f("Title"), StrictRead.TITLE_CHARS)
            val shelf = f("Exclusive Shelf").trim()
            val status = when (shelf) {
                "read" -> RowStatus.FINISHED; "currently-reading" -> RowStatus.IN_PROGRESS; "to-read" -> RowStatus.PLANNED
                else -> null
            }
            val ratingRaw = f("My Rating").trim()
            val rating = if (ratingRaw.isEmpty() || ratingRaw == "0") null else StrictRead.digits(ratingRaw, 1..5)
            val yearRaw = f("Year Published").trim()
            val year = if (yearRaw.isEmpty()) null else StrictRead.digits(yearRaw, 1..9999)
            fun opt(k: String) = names.indexOf(k).takeIf { it >= 0 && names.count { n -> n == k } == 1 }?.let { rec[it] }
            val isbn = opt("ISBN13")?.filter { it.isDigit() }?.takeIf { it.length == 13 }
            val pages = opt("Number of Pages")?.trim()?.let { StrictRead.digits(it, 1..100_000) }
            val readCount = opt("Read Count")?.trim()?.let { StrictRead.digits(it, 0..1000) } ?: 0
            val read = StrictRead.date(f("Date Read"), today, '/', '-')
            val added = StrictRead.date(f("Date Added"), today, '/', '-')
            val why = when {
                id == null -> "no Goodreads book id"
                title == null -> "no title"
                status == null -> "a shelf that is not a reading status"
                ratingRaw.isNotEmpty() && ratingRaw != "0" && rating == null -> "a rating out of range"
                yearRaw.isNotEmpty() && year == null -> "a year that doesn't read"
                read is StrictRead.BadDate -> "Date Read: ${read.why}"
                added is StrictRead.BadDate -> "Date Added: ${added.why}"
                else -> null
            }
            if (why != null) { skipped.add(Skip(i, why)); continue }
            val finished = (read as? StrictRead.Day)?.date
            rows.add(ImportRow(
                row = i, source = ImportSource.GOODREADS, externalId = id.toString(), title = title!!, type = MediaType.EBOOK,
                status = status!!, creator = StrictRead.text(f("Author"), StrictRead.CREATOR_CHARS), year = year?.toString(),
                rating = rating, addedOn = (added as? StrictRead.Day)?.date,
                // Goodreads' "Date Read" is the finish date; it only means something on a finished book.
                finishedOn = finished?.takeIf { status == RowStatus.FINISHED },
                units = if (status == RowStatus.FINISHED) 100 else 0, totalUnits = 100, isbn13 = isbn, pages = pages, timesDone = readCount,
                notes = if (finished != null && status != RowStatus.FINISHED) listOf("read date dropped: the book is not on the read shelf") else emptyList(),
            ))
        }
        val (kept, dup) = foldDuplicates(ImportSource.GOODREADS, rows)
        return Parsed(ImportSource.GOODREADS, kept, skipped, dup)
    }
}

/**
 * MyAnimeList export XML (anime or manga list, `.xml` or `.xml.gz`; D350). The `myinfo` block (account name and id) is
 * read past without keeping anything. Scores 1–10 become 1–5 stars, rounded half up; 0 = no score.
 */
object MalXml {
    private val ANIME = listOf("series_animedb_id", "series_title", "series_type", "series_episodes", "my_watched_episodes", "my_start_date", "my_finish_date", "my_score", "my_status")
    private val MANGA = listOf("manga_mangadb_id", "manga_title", "manga_chapters", "my_read_chapters", "my_start_date", "my_finish_date", "my_score", "my_status")
    /** Review B-F2: any of year, month or day unknown ("00"), except the full "no date" 0000-00-00. */
    private val PARTIAL = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")
    private fun partial(t: String) = PARTIAL.matchEntire(t)?.groupValues?.let { g -> t != "0000-00-00" && (g[1] == "0000" || g[2] == "00" || g[3] == "00") } == true

    fun read(input: InputStream, today: LocalDate, ensureActive: () -> Unit = {}): Parsed {
        val (bytes, _) = StrictRead.open(input)
        val rows = ArrayList<ImportRow>()
        val skipped = ArrayList<Skip>()
        var n = 0
        TinyXml(StrictRead.utf8(bytes), ensureActive).records("myanimelist", setOf("anime", "manga"), setOf("myinfo")) { tag, f ->
            n++
            val anime = tag == "anime"
            val req = if (anime) ANIME else MANGA
            req.firstOrNull { it !in f }?.let { StrictRead.refuse("This is not a MyAnimeList export: an entry has no \"$it\".") }
            row(n, anime, f, today, rows, skipped)
        }
        val (kept, dup) = foldDuplicates(ImportSource.MAL, rows)
        return Parsed(ImportSource.MAL, kept, skipped, dup)
    }

    private fun day(s: String?, today: LocalDate, notes: MutableList<String>, what: String): StrictRead.DateRead {
        val t = s?.trim().orEmpty()
        if (partial(t)) { notes.add("$what dropped: only part of the date is known"); return StrictRead.NoDate }
        return StrictRead.date(t, today, '-')
    }

    private fun row(n: Int, anime: Boolean, f: Map<String, String>, today: LocalDate, rows: MutableList<ImportRow>, skipped: MutableList<Skip>) {
        val notes = ArrayList<String>()
        val id = StrictRead.digits(f[if (anime) "series_animedb_id" else "manga_mangadb_id"], 1..Int.MAX_VALUE)
        val title = StrictRead.text(f[if (anime) "series_title" else "manga_title"], StrictRead.TITLE_CHARS)
        val statusRaw = f["my_status"]?.trim().orEmpty()
        val status = when (statusRaw) {
            "Completed" -> RowStatus.FINISHED
            "Watching", "Reading" -> RowStatus.IN_PROGRESS
            "On-Hold" -> RowStatus.PAUSED
            "Plan to Watch", "Plan to Read" -> RowStatus.PLANNED
            "Dropped" -> RowStatus.DROPPED
            else -> null
        }
        val typeRaw = f["series_type"]?.trim().orEmpty()
        val tracked = !anime || typeRaw in setOf("TV", "Movie", "OVA", "ONA", "Special", "TV Special", "Unknown", "")
        val score = StrictRead.digits(f["my_score"], 0..10)
        val total = StrictRead.digits(f[if (anime) "series_episodes" else "manga_chapters"], 0..100_000)
        val done = StrictRead.digits(f[if (anime) "my_watched_episodes" else "my_read_chapters"], 0..100_000)
        val start = day(f["my_start_date"], today, notes, "start date")
        val end = day(f["my_finish_date"], today, notes, "finish date")
        val times = f[if (anime) "my_times_watched" else "my_times_read"]?.trim()?.takeIf { it.isNotEmpty() }
        val volumes = if (anime) null else f["my_read_volumes"]?.trim()?.let { StrictRead.digits(it, 0..100_000) }
        val timesN = times?.let { StrictRead.digits(it, 0..1000) }
        val why = when {
            id == null -> "no MyAnimeList id"
            title == null -> "no title"
            status == null -> "a list status the app doesn't know"
            !tracked -> "a type the app doesn't track (${StrictRead.text(typeRaw, 20)})"
            score == null -> "a score out of range"
            total == null -> "a length out of range"
            done == null -> "progress out of range"
            times != null && timesN == null -> "a rewatch count out of range"
            start is StrictRead.BadDate -> "start date: ${start.why}"
            end is StrictRead.BadDate -> "finish date: ${end.why}"
            else -> null
        }
        if (why != null) { skipped.add(Skip(n, why)); return }
        var started = (start as? StrictRead.Day)?.date
        var finished = (end as? StrictRead.Day)?.date
        if (finished != null && status != RowStatus.FINISHED) { finished = null; notes.add("finish date dropped: not completed") }
        if (started != null && finished != null && finished.isBefore(started)) { started = null; notes.add("start date dropped: after the finish date") }
        val totalU = total!!.takeIf { it > 0 }
        var units = done!!
        if (totalU != null && units > totalU) { units = totalU; notes.add("progress capped at the length") }
        rows.add(ImportRow(
            row = n, source = ImportSource.MAL, externalId = (if (anime) "anime:" else "manga:") + id,
            title = title!!, type = if (anime) MediaType.ANIME else MediaType.MANGA, status = status!!,
            rating = score!!.takeIf { it > 0 }?.let { (it + 1) / 2 },
            startedOn = started, finishedOn = finished, units = units, totalUnits = totalU, timesDone = timesN ?: 0, volumes = volumes, notes = notes,
        ))
    }
}

/**
 * Steam (D350): the owned-games answer of the Web API route the app already uses (owner's own key; online, reader only).
 * Steam gives no dates, so none are invented; titles with playtime are Paused, without playtime Someday.
 */
object SteamOwned {
    data class Game(val appId: String, val name: String, val minutes: Int)

    /** The raw `GetOwnedGames` answer (synthetic in tests). A missing games list refuses; a game without a name is skipped. */
    fun read(text: String): Parsed {
        if (text.length > StrictRead.MAX_FILE_BYTES) StrictRead.refuse("The Steam answer is too big.")
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: StrictRead.refuse("The Steam answer doesn't read.")
        val games = (root["response"] as? JsonObject)?.get("games") as? JsonArray ?: StrictRead.refuse("Steam sent no games (game details may be private).")
        if (games.size > StrictRead.MAX_ROWS) StrictRead.refuse("Steam sent more than 10 000 games.")
        val skipped = ArrayList<Skip>()
        val list = games.mapIndexedNotNull { i, g ->
            val o = g as? JsonObject
            val id = (o?.get("appid") as? JsonPrimitive)?.longOrNull?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
            val name = (o?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content
            val min = (o?.get("playtime_forever") as? JsonPrimitive)?.let { if (it.isString) null else it.intOrNull } ?: if (o?.containsKey("playtime_forever") == false) 0 else null
            when {
                o == null || id == null -> { skipped.add(Skip(i + 1, "no Steam app id")); null }
                name == null -> { skipped.add(Skip(i + 1, "no name")); null }
                min == null || min !in 0..10_000_000 -> { skipped.add(Skip(i + 1, "playtime out of range")); null }
                else -> (i + 1) to Game(id.toString(), name, min)
            }
        }
        return fromGames(list.map { it.second }, skipped, list.map { it.first })
    }

    /** Also the live route's list ([com.hobbies.tracker.sync.Steam.owned]): the same caps and range checks as [read]. */
    fun fromGames(games: List<Game>, skipped0: List<Skip> = emptyList(), rowNos: List<Int>? = null): Parsed {
        if (games.size > StrictRead.MAX_ROWS) StrictRead.refuse("Steam sent more than 10 000 games.")
        val skipped = skipped0.toMutableList()
        val rows = games.mapIndexedNotNull { i, g ->
            val title = StrictRead.text(g.name, StrictRead.TITLE_CHARS)
            if (title == null) { skipped.add(Skip(rowNos?.getOrNull(i) ?: (i + 1), "no name")); return@mapIndexedNotNull null }
            if (StrictRead.digits(g.appId, 1..Int.MAX_VALUE) == null) { skipped.add(Skip(rowNos?.getOrNull(i) ?: (i + 1), "no Steam app id")); return@mapIndexedNotNull null }
            if (g.minutes !in 0..10_000_000) { skipped.add(Skip(rowNos?.getOrNull(i) ?: (i + 1), "playtime out of range")); return@mapIndexedNotNull null }
            ImportRow(
                row = rowNos?.getOrNull(i) ?: (i + 1), source = ImportSource.STEAM, externalId = g.appId, title = title, type = MediaType.GAME,
                status = if (g.minutes > 0) RowStatus.PAUSED else RowStatus.PLANNED,
                units = g.minutes / 60, playMinutes = g.minutes,
            )
        }
        val (kept, dup) = foldDuplicates(ImportSource.STEAM, rows)
        return Parsed(ImportSource.STEAM, kept, skipped, dup)
    }
}
