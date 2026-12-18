package com.hobbies.tracker.importx

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.CompletionRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A run of a title as the portable file keeps it: dates and rating only, never reward ids (D354). */
@Serializable
data class PortableRun(val run: Int, val startedAt: Long? = null, val finishedAt: Long, val progress: String = "", val rating: Int? = null)

/**
 * One title in `hobbies-portable` v1 (D354/D355). Holds what the owner sees and edits; never sync state ([Item.extra],
 * operation ids), linked-app ids, reward data or anything of the private box or the money journal.
 */
@Serializable
data class PortableTitle(
    val id: Long,
    val title: String,
    val type: MediaType,
    val moment: Moment,
    val status: Status,
    val shelf: String? = null,
    val creator: String? = null,
    val year: String? = null,
    val addedAt: Long,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val rating: Int? = null,
    val note: String? = null,
    val quote: String? = null,
    val tags: String? = null,
    val favorite: Boolean? = null,
    val chapter: Int = 0,
    val totalChapters: Int? = null,
    val minutesLeft: Int? = null,
    val totalMinutes: Int? = null,
    val hoursPlayed: Double = 0.0,
    val percent: Int = 0,
    val season: Int = 1,
    val episode: Int = 0,
    val seasonEpisodes: String? = null,
    val episodeMinutes: Int? = null,
    /** Information only: minutes logged in Hobbies (sessions are history and never imported back, D350). */
    val loggedMinutes: Int = 0,
    /** `source:externalId` when the title itself came from a history import (set by the later import build). */
    val importedFrom: String? = null,
    val runs: List<PortableRun> = emptyList(),
)

@Serializable
data class PortableFile(
    val format: String,
    val version: Int,
    val createdAt: Long,
    val appVersion: String,
    val environment: String,
    val titles: List<PortableTitle>,
    val checksum: String,
)

/**
 * P7-08 (D354): the portable history export `hobbies-portable` v1, a `.zip` with `portable.json` (the exact, re-importable
 * part), `titles.csv` and `sessions.csv` (readable in any spreadsheet) and `README.txt`. Reading it back is fully strict
 * ([StrictRead]): a wrong format, version, checksum, unknown field or value, an unknown or repeated zip entry or a size over
 * the limits refuses the whole file. Never in it (D355): credentials and the secrets store, sync state, the hero, the money
 * journal, the private box.
 */
object Portable {
    const val FORMAT = "hobbies-portable"
    const val VERSION = 1
    const val JSON_NAME = "portable.json"
    val ENTRIES = setOf(JSON_NAME, "titles.csv", "sessions.csv", "README.txt")
    private const val MAX_ENTRY = 20L * 1024 * 1024

    private val write = Json { encodeDefaults = false; explicitNulls = false; prettyPrint = true }
    private val canon = Json { encodeDefaults = true; explicitNulls = true }
    private val strict = Json { ignoreUnknownKeys = false; isLenient = false; coerceInputValues = false; allowSpecialFloatingPointValues = false }

    fun checksum(titles: List<PortableTitle>): String = sha256(canon.encodeToString(ListSerializer(PortableTitle.serializer()), titles).toByteArray())

    /** The titles of a save in portable form (sorted by id), with each title's latest runs (not withdrawn). */
    fun titlesOf(items: List<Item>, logs: List<LogEntry>, records: Map<Long, List<CompletionRecord>> = emptyMap()): List<PortableTitle> {
        val minutes = logs.groupBy { it.itemId }.mapValues { (_, l) -> l.sumOf { it.minutes.coerceAtLeast(0) } }
        return items.sortedBy { it.id }.map { i ->
            PortableTitle(
                id = i.id, title = i.title, type = i.type, moment = i.moment, status = i.status, shelf = i.shelf, creator = i.creator,
                year = i.year, addedAt = i.addedAt, startedAt = i.startedAt, finishedAt = i.finishedAt, rating = i.rating,
                note = i.note, quote = i.quote, tags = i.tags, favorite = i.favorite, chapter = i.chapter,
                totalChapters = i.totalChapters, minutesLeft = i.minutesLeft, totalMinutes = i.totalMinutes, hoursPlayed = i.hoursPlayed,
                percent = i.percent, season = i.season, episode = i.episode, seasonEpisodes = i.seasonEpisodes,
                episodeMinutes = i.episodeMinutes, loggedMinutes = minutes[i.id] ?: 0,
                importedFrom = Imports.baseOf(i)?.let { b -> b.src.name + ":" + b.ext },
                runs = records[i.id].orEmpty().filter { !it.withdrawn }.sortedBy { it.run }
                    .map { PortableRun(it.run, it.startedAt, it.finishedAt, it.progress, it.rating) },
            )
        }
    }

    fun file(titles: List<PortableTitle>, createdAt: Long, appVersion: String, environment: String) =
        PortableFile(FORMAT, VERSION, createdAt, appVersion, environment, titles, checksum(titles))

    /** Writes the zip to [out]. [items] and [logs] give the readable sessions table. */
    fun writeZip(out: OutputStream, f: PortableFile, items: List<Item>, logs: List<LogEntry>) {
        val names = items.associate { it.id to it.title }
        ZipOutputStream(out).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name).apply { time = 0 }); z.write(bytes); z.closeEntry() }
            put("README.txt", readme(f).toByteArray())
            put(JSON_NAME, write.encodeToString(PortableFile.serializer(), f).toByteArray())
            put("titles.csv", titlesCsv(f.titles).toByteArray())
            put("sessions.csv", sessionsCsv(logs.filter { it.itemId in names }, names).toByteArray())
        }
    }

    /**
     * Writes the export to [temp] (a complete, verified zip: read back strictly), then hands it to [deliver]; a failure at
     * any step deletes the temp file, so no partial export is ever left behind (the screen deletes a half-written target).
     */
    fun writeVerified(temp: File, f: PortableFile, items: List<Item>, logs: List<LogEntry>, deliver: (File) -> Unit) {
        val part = File(temp.parentFile, temp.name + ".part")
        try {
            part.outputStream().use { writeZip(it, f, items, logs) }
            val back = part.inputStream().use { read(it) }
            check(back == f) { "The export didn't read back the same." }
            if (!part.renameTo(temp)) throw java.io.IOException("Couldn't finish the export file.")
            deliver(temp)
        } finally {
            part.delete(); temp.delete()
        }
    }

    private fun readme(f: PortableFile) = """
        Hobbies portable history ($FORMAT v$VERSION)
        Made ${Instant.ofEpochMilli(f.createdAt).atOffset(ZoneOffset.UTC).toLocalDate()} · ${f.titles.size} titles

        This file holds your library in plain text: titles, dates, progress, ratings, notes and quotes.
        portable.json  - every title, exactly (Hobbies can import it again)
        titles.csv     - one row per title, for any spreadsheet
        sessions.csv   - your logged sessions, for reading (never imported back)

        Not in this file: your hero, rewards, sign-ins and keys, the private box (prayer, fitness) and the money journal.
        For a full copy of everything, use Settings > Backup & recovery (the exact Hobbies backup).
    """.trimIndent() + "\n"

    /** A CSV cell: quoted when needed; a text starting with = + - @ tab or CR gets a leading apostrophe (never a spreadsheet formula). */
    private fun cell(s: String?): String {
        val t = s ?: ""
        val formula = t.firstOrNull() in FORMULA
        return if (formula || t.any { it == ',' || it == '"' || it == '\n' || it == '\r' || it == '\t' }) "\"" + (if (formula) "'" else "") + t.replace("\"", "\"\"") + "\"" else t
    }
    private val FORMULA = setOf('=', '+', '-', '@', '\t', '\r')
    private fun day(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString() } ?: ""

    fun titlesCsv(titles: List<PortableTitle>): String = buildString {
        append("id,title,type,moment,status,shelf,creator,year,added,started,finished,rating,progress,logged_minutes,tags,note,quote\n")
        for (t in titles) {
            val progress = when (t.type) {
                MediaType.MANGA, MediaType.AUDIOBOOK -> "chapter ${t.chapter}" + (t.totalChapters?.let { "/$it" } ?: "")
                MediaType.EBOOK -> "${t.percent}%"
                MediaType.GAME -> "${t.hoursPlayed} h"
                MediaType.ANIME, MediaType.SERIES -> "S${t.season} E${t.episode}"
            }
            append(listOf(t.id.toString(), cell(t.title), t.type.name, t.moment.name, t.status.name, cell(t.shelf), cell(t.creator), cell(t.year),
                day(t.addedAt), day(t.startedAt), day(t.finishedAt), t.rating?.toString() ?: "", cell(progress), t.loggedMinutes.toString(),
                cell(t.tags), cell(t.note), cell(t.quote)).joinToString(",")).append('\n')
        }
    }

    fun sessionsCsv(logs: List<LogEntry>, names: Map<Long, String>): String = buildString {
        append("date,title_id,title,minutes,units,kind\n")
        for (l in logs.sortedWith(compareBy({ it.at }, { it.id }))) {
            append(listOf(day(l.at), l.itemId.toString(), cell(names[l.itemId]), l.minutes.toString(), l.units.toString(), l.kind).joinToString(",")).append('\n')
        }
    }

    /** Reads a portable zip strictly (see the object's doc). */
    fun read(input: InputStream): PortableFile {
        val capped = StrictRead.Capped(input, StrictRead.MAX_FILE_BYTES, "The file is bigger than 20 MB.")
        val seen = HashSet<String>()
        var json: ByteArray? = null
        try {
            ZipInputStream(capped).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val name = e.name
                    if (e.isDirectory || name !in ENTRIES) StrictRead.refuse("This is not a Hobbies portable file (unknown part).")
                    if (!seen.add(name)) StrictRead.refuse("The file repeats a part.")
                    val buf = ByteArrayOutputStream()
                    val cap = StrictRead.Capped(z, MAX_ENTRY, "A part of the file is too big.")
                    val b = ByteArray(16 * 1024)
                    while (true) { val n = cap.read(b); if (n < 0) break; buf.write(b, 0, n) }
                    if (name == JSON_NAME) json = buf.toByteArray()
                }
            }
        } catch (e: StrictRead.Refused) { throw e } catch (e: java.io.IOException) { StrictRead.refuse("The file is not a readable zip.") }
        catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e }
        catch (e: RuntimeException) { StrictRead.refuse("The file is not a readable zip.") } // review F1: e.g. a non-UTF-8 entry name
        val bytes = json ?: StrictRead.refuse("This is not a Hobbies portable file (no portable.json).")
        val text = StrictRead.utf8(bytes.inputStream()).readText()
        return parse(text)
    }

    fun parse(text: String): PortableFile {
        val f = try { strict.decodeFromString(PortableFile.serializer(), text) } catch (e: Exception) {
            StrictRead.refuse("The portable file doesn't match its format (an unknown or missing field or value).")
        }
        if (f.format != FORMAT) StrictRead.refuse("This is not a Hobbies portable file.")
        if (f.version != VERSION) StrictRead.refuse("This portable file was made by a different app version (v${f.version}).")
        if (f.titles.size > StrictRead.MAX_ROWS) StrictRead.refuse("The file has more than 10 000 titles.")
        if (f.checksum != checksum(f.titles)) StrictRead.refuse("The portable file's checksum doesn't match (changed or damaged).")
        if (f.titles.map { it.id }.toSet().size != f.titles.size) StrictRead.refuse("The portable file lists a title number twice.")
        f.titles.forEach { t -> problem(t)?.let { StrictRead.refuse("The portable file has a title with $it.") } }
        return f
    }

    private val SHELVES = setOf(Shelf.SOMEDAY, Shelf.ABANDONED, Shelf.CAUGHT_UP, Shelf.ARCHIVED, Shelf.ARCHIVED_PICK, "")

    /**
     * Our own format: every value must be one this app can hold (no cleaning, no skipping: refuse instead). The limits are
     * wide on purpose, so a real library always exports and reads back (the export is verified by reading it back).
     */
    internal fun problem(t: PortableTitle): String? = when {
        t.id <= 0 -> "a bad number"
        t.title.isBlank() || t.title.length > 10_000 -> "a bad title"
        (t.creator?.length ?: 0) > 10_000 || (t.year?.length ?: 0) > 100 -> "a text that is too long"
        t.shelf != null && t.shelf !in SHELVES -> "an unknown shelf"
        t.rating != null && t.rating !in 1..5 -> "a rating out of range"
        listOfNotNull(t.note, t.quote).any { it.length > 100_000 } || (t.tags?.length ?: 0) > 10_000 -> "a text that is too long"
        listOfNotNull(t.chapter, t.totalChapters, t.episode, t.season, t.percent).any { it !in 0..10_000_000 } -> "progress out of range"
        t.hoursPlayed.isNaN() || t.hoursPlayed !in 0.0..10_000_000.0 || t.loggedMinutes < 0 -> "progress out of range"
        listOfNotNull(t.minutesLeft, t.totalMinutes, t.episodeMinutes).any { it !in 0..100_000_000 } -> "a length out of range"
        (t.seasonEpisodes?.length ?: 0) > 10_000 -> "a season list that is too long"
        t.addedAt < 0 || (t.startedAt ?: 0) < 0 || (t.finishedAt ?: 0) < 0 -> "a bad date"
        t.runs.any { it.run < 1 || it.finishedAt < 0 || (it.startedAt ?: 0) < 0 || (it.rating != null && it.rating !in 1..5) || it.progress.length > 1000 } -> "a bad run"
        t.importedFrom != null && !Regex("^(GOODREADS|MAL|STEAM|PORTABLE):[A-Za-z0-9:._-]{1,64}$").matches(t.importedFrom) -> "a bad import source"
        else -> null
    }

    /** The portable titles as import rows (exact copy kept in [ImportRow.portable]). */
    fun rows(f: PortableFile): Parsed = Parsed(ImportSource.PORTABLE, f.titles.mapIndexed { i, t ->
        ImportRow(
            row = i + 1, source = ImportSource.PORTABLE, externalId = t.id.toString(), title = t.title, type = t.type,
            status = when {
                t.status == Status.FINISHED -> RowStatus.FINISHED
                t.status == Status.ON_HOLD && t.shelf == Shelf.SOMEDAY -> RowStatus.PLANNED
                t.status == Status.ON_HOLD && t.shelf == Shelf.ABANDONED -> RowStatus.DROPPED
                t.status == Status.UP_NEXT -> RowStatus.PLANNED
                else -> RowStatus.PAUSED
            },
            creator = t.creator, year = t.year, rating = t.rating, portable = t,
        )
    }, emptyList())

    fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
