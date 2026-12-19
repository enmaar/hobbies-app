package com.hobbies.tracker.importx

import com.hobbies.tracker.data.Item
import com.hobbies.tracker.data.LogEntry
import com.hobbies.tracker.data.MediaType
import com.hobbies.tracker.data.Moment
import com.hobbies.tracker.data.Shelf
import com.hobbies.tracker.data.Status
import com.hobbies.tracker.rpg.CompletionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CancellationException
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * P7-08p (D485–D489; design reports/P7-08_design.md §3.1–§3.3, §3.6, §3.7; cases B47-T01, B47-T02, B47-T03). Every
 * fixture is synthetic (app/src/debug/assets/importx, invented titles and ids); the Hobbies Test hook reads the same files.
 */
class P708ImportTest {
    @get:Rule val tmp = TemporaryFolder()

    private val today = LocalDate.of(2026, 12, 16)
    private val dir = listOf(File("src/debug/assets/importx"), File("app/src/debug/assets/importx")).first { it.isDirectory }
    private fun fx(name: String) = File(dir, name).readBytes()

    private fun read(bytes: ByteArray): ImportFiles.Result = ImportFiles.read(ByteArrayInputStream(bytes), today)
    private fun die(m: String): Nothing = throw AssertionError(m)
    private fun ok(bytes: ByteArray): Parsed = when (val r = read(bytes)) { is ImportFiles.Read -> r.parsed; is ImportFiles.Refused -> die("refused: ${r.reason}") }
    private fun refused(bytes: ByteArray): String = when (val r = read(bytes)) { is ImportFiles.Refused -> r.reason; is ImportFiles.Read -> die("expected a refusal") }

    private fun item(id: Long, title: String, type: MediaType, creator: String? = null, status: Status = Status.FINISHED, link: String? = null) =
        Item(id = id, title = title, type = type, moment = ImportPlan.defaultMoment(type), status = status, creator = creator, addedAt = 1_700_000_000_000,
            linkSource = link?.let { "steam" }, linkId = link)

    // ---------------------------------------------------------------- B47-T01: reading, each source

    @Test fun goodreadsExactPlan() {
        val p = ok(fx("goodreads.csv"))
        assertEquals(ImportSource.GOODREADS, p.source)
        assertEquals(1, p.duplicates) // the exact repeat of 900001 is folded
        assertEquals(listOf("900001", "900002", "900003", "900007", "900010", "900011", "900012"), p.rows.map { it.externalId })
        assertEquals(
            mapOf(4 to "a shelf that is not a reading status", 5 to "a rating out of range", 6 to "Date Read: a date in the future",
                9 to "no title", 10 to "Date Read: a date that doesn't exist"),
            p.skipped.associate { it.row to it.reason })
        val lantern = p.rows.first { it.externalId == "900001" }
        assertEquals(RowStatus.FINISHED, lantern.status); assertEquals(4, lantern.rating); assertEquals("Mira Example", lantern.creator)
        assertEquals(LocalDate.of(2023, 4, 2), lantern.finishedOn); assertEquals(LocalDate.of(2023, 1, 10), lantern.addedOn)
        assertEquals(MediaType.EBOOK, lantern.type); assertEquals("2019", lantern.year)
        assertEquals("Ink, Ash \"and\" Ember", p.rows.first { it.externalId == "900010" }.title)
        assertEquals(RowStatus.IN_PROGRESS, p.rows.first { it.externalId == "900002" }.status)
        assertNull(p.rows.first { it.externalId == "900002" }.rating) // 0 = no rating
        // Review text and Private Notes are never read (privacy): no marker reaches any row.
        assertFalse(p.rows.toString().contains("MARKER"))
    }

    @Test fun goodreadsWholeFileRefusals() {
        assertTrue(refused(fx("goodreads-broken-quote.csv")).contains("quot"))
        assertTrue(refused(fx("goodreads-bad-header.csv")).contains("Exclusive Shelf"))
        assertTrue(refused(fx("goodreads-conflict.csv")).contains("twice with different details"))
        // A column twice, a row with the wrong number of fields, not UTF-8, binary.
        val h = String(fx("goodreads.csv")).lineSequence().first()
        assertTrue(refused(("$h,Title\n").toByteArray()).contains("appears twice"))
        assertTrue(refused(("$h\n1,2,3\n").toByteArray()).contains("fields"))
        assertTrue(refused(byteArrayOf(0x42, 0x6f, 0x6f, 0x6b, 0xE9.toByte(), 0x2c, 0x0a)).contains("UTF-8"))
        assertTrue(refused("Book Id\u0000,x\n".toByteArray()).contains("not text"))
        assertEquals("The file is empty.", refused(ByteArray(0)))
    }

    @Test fun malAnimeExactPlan() {
        val p = ok(fx("mal-anime.xml"))
        assertEquals(ImportSource.MAL, p.source)
        assertEquals(listOf("anime:800001", "anime:800002", "anime:800003", "anime:800004", "anime:800005", "anime:800007"), p.rows.map { it.externalId })
        assertEquals(mapOf(6 to "a type the app doesn't track (Music)", 8 to "a score out of range", 9 to "a list status the app doesn't know"),
            p.skipped.associate { it.row to it.reason })
        val r = p.rows.associateBy { it.externalId }
        assertEquals(5, r.getValue("anime:800001").rating) // 9 -> 5 (half up)
        assertEquals(LocalDate.of(2022, 2, 20), r.getValue("anime:800001").finishedOn)
        assertEquals(20, r.getValue("anime:800002").units); assertEquals(24, r.getValue("anime:800002").totalUnits)
        assertTrue(r.getValue("anime:800002").notes.single().contains("start date dropped"))
        assertEquals("Tea & Thunder", r.getValue("anime:800003").title)
        assertEquals(RowStatus.PAUSED, r.getValue("anime:800003").status); assertEquals(3, r.getValue("anime:800003").rating)
        assertEquals(RowStatus.PLANNED, r.getValue("anime:800004").status); assertNull(r.getValue("anime:800004").totalUnits)
        assertEquals(RowStatus.DROPPED, r.getValue("anime:800005").status); assertEquals(2, r.getValue("anime:800005").rating)
        assertNull(r.getValue("anime:800007").startedOn) // finish before start: start dropped, said
        assertTrue(r.getValue("anime:800007").notes.any { it.contains("after the finish date") })
        // The account block is read past, keeping nothing; comments are never read.
        assertFalse(p.toString().contains("MARKER"))
    }

    @Test fun malScoreRoundsHalfUp() {
        fun one(score: Int): Int? {
            val x = """<myanimelist><anime><series_animedb_id>1</series_animedb_id><series_title>X</series_title><series_type>TV</series_type>
                <series_episodes>1</series_episodes><my_watched_episodes>1</my_watched_episodes><my_start_date>0000-00-00</my_start_date>
                <my_finish_date>0000-00-00</my_finish_date><my_score>$score</my_score><my_status>Completed</my_status></anime></myanimelist>"""
            return ok(x.toByteArray()).rows.single().rating
        }
        assertEquals(listOf(null, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5), (0..10).map { one(it) })
    }

    @Test fun malMangaAndGzip() {
        val bos = ByteArrayOutputStream(); GZIPOutputStream(bos).use { it.write(fx("mal-manga.xml")) }
        val p = ok(bos.toByteArray())
        assertEquals(listOf("manga:700001", "manga:700002"), p.rows.map { it.externalId })
        assertEquals(MediaType.MANGA, p.rows[0].type); assertEquals(8, p.rows[0].units); assertEquals(30, p.rows[0].totalUnits)
        assertEquals(140, p.rows[1].units); assertNull(p.rows[1].totalUnits); assertEquals(2, p.rows[1].timesDone)
        // A broken gzip refuses whole.
        assertTrue(refused(bos.toByteArray().copyOf(bos.size() / 2)).contains("compressed"))
    }

    @Test fun malWholeFileRefusals() {
        assertTrue(refused(fx("mal-doctype.xml")).contains("DOCTYPE"))
        assertTrue(refused(fx("mal-broken.xml")).contains("mismatched"))
        assertTrue(refused("<myanimelist><anime><series_title>&ext;</series_title></anime></myanimelist>".toByteArray()).contains("unknown entity"))
        assertTrue(refused("<myanimelist></myanimelist><myanimelist/>".toByteArray()).contains("second list"))
        assertTrue(refused("<other/>".toByteArray()).contains("not where it should be"))
        assertTrue(refused("<myanimelist><anime><a>1</a><a>2</a></anime></myanimelist>".toByteArray()).contains("repeats a field"))
        assertTrue(refused("<myanimelist><anime><a><b>1</b></a></anime></myanimelist>".toByteArray()).contains("nested"))
        assertTrue(refused("<myanimelist><anime><series_animedb_id>1</series_animedb_id></anime></myanimelist>".toByteArray()).contains("not a MyAnimeList export"))
        assertTrue(refused("<myanimelist><anime>".toByteArray()).contains("ends early"))
        assertTrue(refused("<?xml version=\"1.0\"?><?php x?><myanimelist/>".toByteArray()).contains("processing instruction"))
    }

    @Test fun steamAnswer() {
        val p = ok(fx("steam-owned.json"))
        assertEquals(ImportSource.STEAM, p.source)
        assertEquals(listOf("600001", "600002", "600003", "600005"), p.rows.map { it.externalId })
        assertEquals(mapOf(4 to "no name"), p.skipped.associate { it.row to it.reason })
        val r = p.rows.associateBy { it.externalId }
        assertEquals(500, r.getValue("600001").units); assertEquals(30000, r.getValue("600001").playMinutes)
        assertEquals(RowStatus.PLANNED, r.getValue("600003").status)
        assertTrue(p.rows.all { it.startedOn == null && it.finishedOn == null && it.addedOn == null }) // Steam gives no dates: none invented
        assertTrue(refused("{\"response\":{}}".toByteArray()).contains("no games"))
    }

    @Test fun letterboxdIsDocumentedUnsupported() {
        assertTrue(ImportSource.UNSUPPORTED.startsWith("Letterboxd"))
        assertFalse(ImportSource.entries.any { it.label.contains("Letterboxd") })
        // A Letterboxd CSV (Date,Name,Year,Letterboxd URI) is refused by the Goodreads header check, never half read.
        assertTrue(refused("Date,Name,Year,Letterboxd URI\n2024-01-01,Film,2020,https://example.invalid/x\n".toByteArray()).contains("not a Goodreads export"))
    }

    @Test fun limits() {
        val h = String(fx("goodreads.csv")).lineSequence().first()
        val row = "1,T,A,,,,,0,0,P,B,1,2000,2000,,2020/01/01,,,to-read,,,,0,0\n"
        // Exactly 10 000 rows read (each its own id); 10 001 refuse.
        fun rows(n: Int) = buildString { append(h).append('\n'); for (i in 1..n) append(row.replaceFirst("1,T,", "$i,T$i,")) }.toByteArray()
        val start = System.nanoTime()
        val p = ok(rows(10_000))
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(10_000, p.rows.size)
        assertTrue("10 000 rows took $ms ms", ms < 20_000)
        assertTrue(refused(rows(10_001)).contains("10 000"))
        // An over-long row, an over-big file, an over-big unpacked gzip.
        assertTrue(refused(("$h\n\"" + "x".repeat(70_000) + "\"\n").toByteArray()).contains("64 000"))
        val big = (h + "\n").toByteArray().copyOf((StrictRead.MAX_FILE_BYTES + 1).toInt()).also { b -> for (i in h.length + 1 until b.size) b[i] = '\n'.code.toByte() }
        assertTrue(refused(big).contains("20 MB"))
        val bomb = ByteArrayOutputStream(); GZIPOutputStream(bomb).use { g -> g.write("<myanimelist>".toByteArray()); val z = "<!--x-->".repeat(1 shl 17).toByteArray(); repeat(61) { g.write(z) } }
        assertTrue(bomb.size() < StrictRead.MAX_FILE_BYTES)
        assertTrue(refused(bomb.toByteArray()).contains("60 MB"))
        // Long runs of blank text or comments are refused or read in a loop, never by recursion.
        assertTrue(refused(("<myanimelist>" + " ".repeat(70_000) + "</myanimelist>").toByteArray()).contains("too long"))
        assertEquals(0, ok(("<myanimelist>" + "<!--c-->".repeat(200_000) + "</myanimelist>").toByteArray()).rows.size)
    }

    @Test fun cancelStopsAtAnyRow() {
        var n = 0
        try {
            ImportFiles.read(ByteArrayInputStream(fx("goodreads.csv")), today) { if (++n > 3) throw CancellationException("cancel") }
            fail("not cancelled")
        } catch (e: CancellationException) { assertTrue(n > 3) }
        var m = 0
        try {
            ImportFiles.read(ByteArrayInputStream(fx("mal-anime.xml")), today) { if (++m > 10) throw CancellationException("cancel") }
            fail("not cancelled")
        } catch (e: CancellationException) { assertTrue(m > 10) }
    }

    @Test fun textAndNumberCleaning() {
        assertEquals("a b", StrictRead.text("  a\u0007\tb ‮ ", 300))
        assertNull(StrictRead.text("   ", 300))
        assertEquals(3, StrictRead.text("x".repeat(400), 3)!!.length)
        assertEquals("a", StrictRead.text("a😀", 2)) // never cuts a surrogate pair
        assertNull(StrictRead.digits("-1", 0..10)); assertNull(StrictRead.digits("1.5", 0..10)); assertNull(StrictRead.digits("11", 0..10))
        assertEquals(StrictRead.NoDate, StrictRead.date("0000-00-00", today))
        assertTrue(StrictRead.date("2024/02/30", today, '/') is StrictRead.BadDate)
        assertTrue(StrictRead.date("2024-02-29", today) is StrictRead.Day)
    }

    // ---------------------------------------------------------------- the preview (§3.3): writes nothing, exact plan

    private val library = listOf(
        item(1, "Hollow Bell", MediaType.AUDIOBOOK, "Ivo Invented"),          // same book as Goodreads 900007 (book family)
        item(2, "Moonlit Courier", MediaType.ANIME),
        item(3, "moonlit courier!", MediaType.MANGA),                          // other family: never a match for the anime
        item(4, "Lantern Ridge", MediaType.GAME, status = Status.ON_HOLD, link = "600001"),
        item(5, "Echo Harbor", MediaType.ANIME), item(6, "Echo  Harbor", MediaType.ANIME), // two titles: a choice
        item(7, "A Map of Quiet Rivers", MediaType.EBOOK, "Someone Else"),     // other creator: not the same book
    )

    @Test fun previewPlanIsExactAndWritesNothing() {
        val logs = listOf(LogEntry(id = 1, itemId = 2, moment = Moment.BEDTIME, type = MediaType.ANIME, at = 1, minutes = 24, units = 1.0, kind = "PLUS"))
        val before = library.toList() to logs.toList()
        val fp0 = ImportPlan.fingerprint(library, logs)
        val gr = ok(fx("goodreads.csv")); val mal = ok(fx("mal-anime.xml")); val manga = ok(fx("mal-manga.xml")); val steam = ok(fx("steam-owned.json"))
        val plan = ImportPlan.build(listOf(gr, mal, manga, steam), library, logs)
        val k = plan.rows.associate { "${it.row.source}:${it.row.externalId}" to it }
        assertEquals(RowKind.MATCH, k.getValue("GOODREADS:900007").kind); assertEquals(listOf(1L), k.getValue("GOODREADS:900007").matches)
        assertEquals(RowKind.NEW, k.getValue("GOODREADS:900003").kind)
        assertEquals(RowKind.MATCH, k.getValue("MAL:anime:800001").kind); assertEquals(listOf(2L), k.getValue("MAL:anime:800001").matches)
        assertEquals(RowKind.CONFLICT, k.getValue("MAL:anime:800007").kind); assertEquals(listOf(5L, 6L), k.getValue("MAL:anime:800007").matches)
        assertEquals(RowKind.MATCH, k.getValue("STEAM:600001").kind); assertEquals(listOf(4L), k.getValue("STEAM:600001").matches)
        // Same book in two services (Goodreads e-book + MyAnimeList manga): the owner chooses.
        assertEquals(RowKind.CONFLICT, k.getValue("GOODREADS:900002").kind); assertEquals(RowKind.CONFLICT, k.getValue("MAL:manga:700001").kind)
        assertTrue(k.getValue("GOODREADS:900002").why!!.contains("MyAnimeList"))
        // "The Glass Orchard" and "Glass Orchard" from one file: the owner chooses.
        assertEquals(RowKind.CONFLICT, k.getValue("GOODREADS:900011").kind); assertEquals(RowKind.CONFLICT, k.getValue("GOODREADS:900012").kind)
        // Steam under 60 minutes unticked; never a current pick or Up next; mapping per status.
        assertFalse(k.getValue("STEAM:600002").ticked); assertFalse(k.getValue("STEAM:600003").ticked); assertTrue(k.getValue("STEAM:600005").ticked)
        assertTrue(plan.rows.none { it.mapped.status == Status.ACTIVE || it.mapped.status == Status.UP_NEXT })
        assertEquals(Mapped(MediaType.EBOOK, Moment.KOBO, Status.FINISHED, null), k.getValue("GOODREADS:900001").mapped)
        assertEquals(Shelf.SOMEDAY, k.getValue("GOODREADS:900003").mapped.shelf)
        assertEquals(Shelf.ABANDONED, k.getValue("MAL:anime:800005").mapped.shelf)
        assertEquals(Mapped(MediaType.ANIME, Moment.BEDTIME, Status.ON_HOLD, null), k.getValue("MAL:anime:800003").mapped)
        assertEquals(gr.skipped.size + mal.skipped.size + steam.skipped.size, plan.skipped.size)
        // Nothing was changed: same lists, same fingerprint; the plan hash depends on the save.
        assertEquals(before, library to logs)
        assertEquals(fp0, plan.fingerprint)
        val other = ImportPlan.build(listOf(gr, mal, manga, steam), library + item(99, "Extra", MediaType.GAME), logs)
        assertNotEquals(plan.planHash, other.planHash)
        assertEquals(plan.planHash, ImportPlan.build(listOf(gr, mal, manga, steam), library, logs).planHash) // stable
        assertTrue(plan.totals.isNotEmpty())
    }

    @Test fun normalisation() {
        assertEquals("glass orchard", ImportPlan.norm("The  Glass Orchard!"))
        assertEquals("full", ImportPlan.norm("ＦＵＬＬ")) // NFKC
        // D560: emoji- or punctuation-only titles key on their own symbols, so two different ones never match.
        assertNotEquals(ImportPlan.norm("🌙"), ImportPlan.norm("⭐"))
        assertNotEquals(ImportPlan.norm("?!"), ImportPlan.norm("..."))
        assertEquals(ImportPlan.norm("🌙  ✨"), ImportPlan.norm(" 🌙 ✨ "))
        assertNotEquals(ImportPlan.norm("🌙"), ImportPlan.norm(""))
        assertEquals("", ImportPlan.norm("   "))
        assertEquals("", ImportPlan.norm(null))
        assertEquals(ImportPlan.norm("⭐"), ImportPlan.norm("⭐\uFE0F")) // invisible emoji marks don't split a title
        assertEquals(ImportPlan.norm("❤"), ImportPlan.norm("❤\uFE0F"))
    }

    @Test fun emojiOnlyTitlesNoLongerMatchEachOther() {
        // D560 (P7-08p review B-F5): in the preview, a different emoji-only title is NEW, the same one is a MATCH.
        val lib = listOf(item(1, "🌙", MediaType.ANIME))
        fun row(n: Int, t: String) = ImportRow(n, ImportSource.MAL, "$n", t, MediaType.ANIME, RowStatus.FINISHED)
        val plan = ImportPlan.build(Parsed(ImportSource.MAL, listOf(row(1, "⭐"), row(2, "🌙"), row(3, "?!")), emptyList()), lib, emptyList())
        assertEquals(listOf(RowKind.NEW, RowKind.MATCH, RowKind.NEW), plan.rows.map { it.kind })
        assertEquals(listOf(1L), plan.rows[1].matches)
        assertEquals(ImportPlan.family(MediaType.EBOOK), ImportPlan.family(MediaType.AUDIOBOOK))
        assertNotEquals(ImportPlan.family(MediaType.ANIME), ImportPlan.family(MediaType.MANGA))
    }

    // ---------------------------------------------------------------- portable export (§3.6, D354/D355)

    private val save = listOf(
        Item(id = 11, title = "Moonlit Courier", type = MediaType.ANIME, moment = Moment.BEDTIME, status = Status.FINISHED, season = 2, episode = 12,
            seasonEpisodes = "12,12", addedAt = 1_600_000_000_000, startedAt = 1_600_000_100_000, finishedAt = 1_600_900_000_000, rating = 5,
            note = "a note, with \"quotes\"", quote = "=1+1", tags = "cozy", favorite = true, extra = "{\"secretish\":1}", linkSource = "anilist", linkId = "42", achievementPct = 50),
        Item(id = 12, title = "Lantern Ridge", type = MediaType.GAME, moment = Moment.DECK, status = Status.ACTIVE, hoursPlayed = 12.5, percent = 40, addedAt = 1_650_000_000_000),
        Item(id = 13, title = "Salt and Starlight", type = MediaType.MANGA, moment = Moment.QUICK, status = Status.ON_HOLD, shelf = Shelf.SOMEDAY, chapter = 3, totalChapters = 30, addedAt = 1_660_000_000_000),
    )
    private val saveLogs = listOf(
        LogEntry(id = 1, itemId = 11, moment = Moment.BEDTIME, type = MediaType.ANIME, at = 1_600_100_000_000, minutes = 24, units = 1.0, kind = "PLUS", opId = "op_secret"),
        LogEntry(id = 2, itemId = 12, moment = Moment.DECK, type = MediaType.GAME, at = 1_650_100_000_000, minutes = 90, units = 1.5, kind = "TIMER"),
    )
    private val records = mapOf(11L to listOf(
        CompletionRecord(id = "run_x", itemId = 11, run = 1, title = "Moonlit Courier", type = MediaType.ANIME, moment = Moment.BEDTIME, finishedAt = 1_600_900_000_000, rating = 5, rewards = listOf("kill_secret")),
    ))

    private fun export(): ByteArray {
        val f = Portable.file(Portable.titlesOf(save, saveLogs, records), 1_700_000_000_000, "1.0", "test")
        return ByteArrayOutputStream().also { Portable.writeZip(it, f, save, saveLogs) }.toByteArray()
    }

    @Test fun portableRoundTripSameSaveAllMatch() {
        val zip = export()
        val back = Portable.read(ByteArrayInputStream(zip))
        assertEquals(Portable.titlesOf(save, saveLogs, records), back.titles)
        assertEquals(listOf(24, 90, 0), back.titles.map { it.loggedMinutes })
        assertEquals(listOf(PortableRun(1, null, 1_600_900_000_000, "", 5)), back.titles[0].runs)
        // Same save: every title is a match (exact totals unchanged); new save: every title is new, exactly as exported.
        val same = ImportPlan.build(ok(zip), save, saveLogs)
        assertEquals(3, same.count(RowKind.MATCH)); assertEquals(0, same.count(RowKind.NEW))
        val fresh = ImportPlan.build(ok(zip), emptyList(), emptyList())
        assertEquals(3, fresh.count(RowKind.NEW))
        assertEquals(back.titles, fresh.rows.map { it.row.portable })
        // Never comes back as a current pick or Up next.
        assertEquals(Status.ON_HOLD, fresh.rows.first { it.row.externalId == "12" }.mapped.status)
    }

    @Test fun portableHoldsNoExcludedData() {
        val zip = export()
        val all = StringBuilder()
        ZipInputStream(ByteArrayInputStream(zip)).use { z -> while (true) { val e = z.nextEntry ?: break; all.append(e.name).append('\n').append(String(z.readBytes())) } }
        val text = all.toString()
        for (bad in listOf("secretish", "op_secret", "kill_secret", "run_x", "achievementPct", "linkSource", "anilist", "\"extra\"", "seed", "steamKey", "\"box\"", "privatebox", "journal\""))
            assertFalse("export holds $bad", text.contains(bad))
        assertTrue(text.contains("a note, with")) // notes and quotes are included (D355 A)
        assertTrue(text.contains("\"'=1+1\"")) // a cell starting with = can't run as a spreadsheet formula
        assertEquals(Portable.ENTRIES, zipNames(zip))
    }

    private fun zipNames(zip: ByteArray) = buildSet { ZipInputStream(ByteArrayInputStream(zip)).use { z -> while (true) add((z.nextEntry ?: break).name) } }

    private fun rezip(zip: ByteArray, edit: (String, ByteArray) -> ByteArray?, extra: Pair<String, ByteArray>? = null): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { o ->
            ZipInputStream(ByteArrayInputStream(zip)).use { z ->
                while (true) { val e = z.nextEntry ?: break; val b = edit(e.name, z.readBytes()) ?: continue; o.putNextEntry(ZipEntry(e.name)); o.write(b); o.closeEntry() }
            }
            extra?.let { (n, b) -> o.putNextEntry(ZipEntry(n)); o.write(b); o.closeEntry() }
        }
        return out.toByteArray()
    }

    @Test fun portableStrictRefusals() {
        val zip = export()
        fun json(f: (String) -> String) = rezip(zip, { n, b -> if (n == Portable.JSON_NAME) f(String(b)).toByteArray() else b })
        assertTrue(refused(json { it.replace("\"Lantern Ridge\"", "\"Lantern Ridge2\"") }).contains("checksum"))
        assertTrue(refused(json { it.replace("\"version\": 1", "\"version\": 2") }).contains("different app version"))
        assertTrue(refused(json { it.replace("\"format\": \"hobbies-portable\"", "\"format\": \"other\"") }).contains("not a Hobbies portable"))
        assertTrue(refused(json { it.replaceFirst("{", "{\"surprise\": 1,") }).contains("unknown or missing"))
        assertTrue(refused(json { it.replace("\"ANIME\"", "\"FILM\"") }).contains("unknown or missing"))
        assertTrue(refused(rezip(zip, { _, b -> b }, "evil/../x" to ByteArray(1))).contains("unknown part"))
        assertTrue(refused(rezip(zip, { n, b -> if (n == Portable.JSON_NAME) null else b })).contains("no portable.json"))
        assertTrue(refused(zip.copyOf(zip.size / 2)).isNotEmpty())
        // Our own format is checked value by value too (rebuilt with a valid checksum).
        val t = Portable.titlesOf(save, saveLogs, records).toMutableList().also { it[0] = it[0].copy(rating = 9) }
        val badZip = ByteArrayOutputStream().also { Portable.writeZip(it, Portable.file(t, 1, "1", "test"), save, saveLogs) }.toByteArray()
        assertTrue(refused(badZip).contains("rating out of range"))
    }

    @Test fun portableExportIsVerifiedAndLeavesNothingWhenItFails() {
        val f = Portable.file(Portable.titlesOf(save, saveLogs, records), 1, "1", "test")
        val target = File(tmp.root, "out.zip")
        var delivered = 0L
        Portable.writeVerified(File(tmp.root, "export.zip"), f, save, saveLogs) { delivered = it.length(); it.copyTo(target) }
        assertTrue(delivered > 0); assertEquals(Portable.read(target.inputStream()), f)
        assertTrue(tmp.root.listFiles()!!.map { it.name }.toSet() == setOf("out.zip")) // temp and part files gone
        // A failure while delivering leaves no temp or part file behind.
        try { Portable.writeVerified(File(tmp.root, "export.zip"), f, save, saveLogs) { error("disk full") }; fail() } catch (e: IllegalStateException) { }
        assertEquals(setOf("out.zip"), tmp.root.listFiles()!!.map { it.name }.toSet())
    }

    // ---------------------------------------------------------------- asset pack (§3.7, D354)

    private fun png(w: Int, h: Int, salt: Int): ByteArray {
        val b = ByteArrayOutputStream()
        b.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52))
        fun be(v: Int) = b.write(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
        be(w); be(h); b.write(byteArrayOf(8, 6, 0, 0, 0)); be(0); be(salt)
        return b.toByteArray()
    }

    private fun source(bytes: ByteArray, use: String = "hero", sensitive: Boolean = false): AssetPack.Source {
        val info = com.hobbies.tracker.pictures.ImageHeader.read(bytes)!!
        return AssetPack.Source(AssetEntry(Portable.sha256(bytes), "picture", use, bytes.size.toLong(), info.mime, info.width, info.height, null, sensitive)) { ByteArrayInputStream(bytes) }
    }

    @Test fun assetPackRoundTripIsByteExact() {
        val a = png(64, 32, 1); val b = png(16, 16, 2); val s = png(8, 8, 3)
        val out = ByteArrayOutputStream()
        val f = AssetPack.write(out, 1, listOf(source(a), source(b, "boss"), source(a, "card"), source(s, sensitive = true)))
        assertEquals(2, f.entries.size) // one per hash; the sensitive one is never packed
        assertFalse(f.entries.any { it.sha256 == Portable.sha256(s) })
        val c = AssetPack.readChecked(ByteArrayInputStream(out.toByteArray()), File(tmp.root, "stage"))
        assertTrue(c.fileOf(Portable.sha256(a)).readBytes().contentEquals(a))
        assertTrue(c.fileOf(Portable.sha256(b)).readBytes().contentEquals(b))
    }

    @Test fun assetPackRefusesWholeAndKeepsNothing() {
        val a = png(64, 32, 1); val b = png(16, 16, 2)
        val zip = ByteArrayOutputStream().also { AssetPack.write(it, 1, listOf(source(a), source(b))) }.toByteArray()
        val stage = File(tmp.root, "stage")
        fun no(bytes: ByteArray, why: String) {
            try { AssetPack.readChecked(ByteArrayInputStream(bytes), stage); fail("accepted: $why") } catch (e: StrictRead.Refused) {
                assertTrue("$why -> ${e.reason}", e.reason.isNotBlank())
            }
            assertFalse("staging kept files after refusing ($why)", stage.exists() && stage.list()!!.isNotEmpty())
        }
        val shaA = Portable.sha256(a)
        no(rezip(zip, { n, x -> if (n == "files/$shaA") x.copyOf(x.size).also { it[it.size - 1] = 9 } else x }), "tampered byte")
        no(rezip(zip, { n, x -> if (n == "files/$shaA") x + byteArrayOf(0) else x }), "wrong size")
        no(rezip(zip, { n, x -> if (n == "files/$shaA") null else x }), "missing file")
        no(rezip(zip, { _, x -> x }, "files/../evil" to ByteArray(1)), "path trick")
        no(rezip(zip, { _, x -> x }, "files/" + "0".repeat(64) to a), "unlisted file")
        no(rezip(zip, { n, x -> if (n == AssetPack.JSON_NAME) String(x).replace("\"picture\"", "\"manga\"").toByteArray() else x }), "unknown kind")
        no(rezip(zip, { n, x -> if (n == AssetPack.JSON_NAME) String(x).replaceFirst("\"use\"", "\"extra\": 1, \"use\"").toByteArray() else x }), "unknown field")
        no(rezip(zip, { n, x -> if (n == AssetPack.JSON_NAME) null else x }), "no list")
        // A sensitive entry is refused even with a valid checksum.
        val sens = AssetPackFile(AssetPack.FORMAT, 1, 1, listOf(source(a).entry.copy(sensitive = true)), "").let { it.copy(checksum = AssetPack.checksum(it.entries)) }
        try { AssetPack.parse(kotlinx.serialization.json.Json.encodeToString(AssetPackFile.serializer(), sens)); fail() } catch (e: StrictRead.Refused) { assertTrue(e.reason.contains("private")) }
        // The good pack still reads.
        assertEquals(2, AssetPack.readChecked(ByteArrayInputStream(zip), stage).file.entries.size)
    }

    @Test fun detection() {
        assertEquals(ImportSource.PORTABLE, ImportFiles.detect(byteArrayOf(0x50, 0x4B, 3, 4)))
        assertEquals(ImportSource.MAL, ImportFiles.detect(byteArrayOf(0x1f, 0x8b.toByte())))
        assertEquals(ImportSource.MAL, ImportFiles.detect("﻿  <?xml".toByteArray()))
        assertEquals(ImportSource.STEAM, ImportFiles.detect("{".toByteArray()))
        assertEquals(ImportSource.GOODREADS, ImportFiles.detect("Book Id".toByteArray()))
    }

    @Test fun theHistoryPageIsInBothApps_andTheOldProofRouteIsGone() { // P7-08: the Hobbies Test proof page became the real page
        val r = com.hobbies.tracker.ui.screens.SettingsRoutes
        for (test in listOf(true, false)) {
            assertEquals("history", r.pageKey("history", isTest = test, workshopOn = false))
            assertTrue(r.allowedRoute("settings/history", isTest = test, workshopOn = false))
            assertNull(r.pageKey("importproof", isTest = test, workshopOn = false))
            assertFalse(r.allowedRoute("settings/importproof", isTest = test, workshopOn = true))
        }
    }

    // ---------------------------------------------------------------- fix round (reviews A/B)

    /** A zip whose first entry name is not UTF-8 (local header name bytes replaced by C3 28). */
    private fun badNameZip(name: String, body: ByteArray): ByteArray {
        val z = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { it.putNextEntry(ZipEntry(name)); it.write(body); it.closeEntry() } }.toByteArray()
        z[30] = 0xC3.toByte(); z[31] = 0x28
        return z
    }

    @Test fun damagedZipNamesAreRefusedNeverThrown() {
        assertTrue(refused(badNameZip("portable.json", "{}".toByteArray())).isNotBlank())
        val stage = File(tmp.root, "stage")
        try { AssetPack.readChecked(ByteArrayInputStream(badNameZip("assets.json", "{}".toByteArray())), stage); fail() } catch (e: StrictRead.Refused) { }
        assertFalse(stage.exists())
        // Opening that fails is a refusal too.
        assertTrue(ImportFiles.readOpening({ throw java.io.FileNotFoundException("gone") }, today) is ImportFiles.Refused)
        assertTrue(ImportFiles.readOpening({ throw SecurityException("no") }, today) is ImportFiles.Refused)
    }

    @Test fun fuzzedFilesOnlyReadOrRefuse() {
        val rnd = java.util.Random(708)
        val seeds = listOf("goodreads.csv", "mal-anime.xml", "mal-manga.xml", "steam-owned.json").map { fx(it) } + listOf(export(), badNameZip("x", ByteArray(3)))
        repeat(1500) { i ->
            val base = seeds[i % seeds.size]
            val b = when (i % 3) {
                0 -> base.copyOf(rnd.nextInt(base.size + 1))
                1 -> base.copyOf().also { x -> repeat(1 + rnd.nextInt(8)) { x[rnd.nextInt(x.size)] = rnd.nextInt(256).toByte() } }
                else -> ByteArray(rnd.nextInt(300)).also { rnd.nextBytes(it) }
            }
            val r = read(b)
            assertTrue(r is ImportFiles.Read || r is ImportFiles.Refused)
        }
    }

    @Test fun partialMalDatesDropOnlyTheDate() {
        fun one(start: String): ImportRow? {
            val x = """<myanimelist><anime><series_animedb_id>1</series_animedb_id><series_title>X</series_title><series_type>TV</series_type>
                <series_episodes>1</series_episodes><my_watched_episodes>1</my_watched_episodes><my_start_date>$start</my_start_date>
                <my_finish_date>0000-00-00</my_finish_date><my_score>0</my_score><my_status>Completed</my_status></anime></myanimelist>"""
            return ok(x.toByteArray()).rows.singleOrNull()
        }
        for (d in listOf("2019-05-00", "2019-00-00", "2019-00-15", "0000-05-12", "0000-00-12")) {
            val r = one(d) ?: die("row lost for $d")
            assertNull(r.startedOn); assertTrue(r.notes.any { it.contains("start date dropped") })
        }
        assertNull(one("2019-13-01")) // not partial, just wrong: the row is skipped with its reason
    }

    @Test fun portableSameTitlePairComesBackAsTwoNewTitles() {
        val pair = listOf(
            Item(id = 21, title = "Hollow Bell", type = MediaType.EBOOK, moment = Moment.KOBO, status = Status.FINISHED, creator = "Ivo Invented", addedAt = 1),
            Item(id = 22, title = "Hollow Bell", type = MediaType.AUDIOBOOK, moment = Moment.CAR, status = Status.FINISHED, creator = "Ivo Invented", addedAt = 2),
        )
        val f = Portable.file(Portable.titlesOf(pair, emptyList()), 1, "1", "test")
        val zip = ByteArrayOutputStream().also { Portable.writeZip(it, f, pair, emptyList()) }.toByteArray()
        val fresh = ImportPlan.build(ok(zip), emptyList(), emptyList())
        assertEquals(2, fresh.count(RowKind.NEW)); assertEquals(0, fresh.count(RowKind.CONFLICT))
        // The same portable file loaded twice: every title is a choice, never imported twice.
        val twice = ImportPlan.build(listOf(ok(zip), ok(zip)), emptyList(), emptyList())
        assertEquals(0, twice.count(RowKind.NEW)); assertEquals(4, twice.count(RowKind.CONFLICT))
    }

    @Test fun privateLooksAreNeverPacked() {
        val pub = "a".repeat(64); val priv = "b".repeat(64)
        assertTrue(com.hobbies.tracker.ui.screens.HistoryImport.packable("lab.boss.1", "c".repeat(64), emptySet()))
        assertTrue(com.hobbies.tracker.ui.screens.HistoryImport.packable("evo.h1.v1.t0123456789abcdef", pub, setOf(pub)))
        assertFalse(com.hobbies.tracker.ui.screens.HistoryImport.packable("evo.h1.v1.tfedcba9876543210", priv, setOf(pub)))
        assertFalse(com.hobbies.tracker.ui.screens.HistoryImport.packable("evo.h1.v1.t0123456789abcdef", pub, emptySet())) // no hero: no look
    }

    @Test fun liveSteamListGetsTheSameChecks() {
        val p = SteamOwned.fromGames(listOf(SteamOwned.Game("1", "A", 10), SteamOwned.Game("x", "B", 10), SteamOwned.Game("3", "C", -5), SteamOwned.Game("4", " ", 1)))
        assertEquals(listOf("1"), p.rows.map { it.externalId })
        assertEquals(mapOf(2 to "no Steam app id", 3 to "playtime out of range", 4 to "no name"), p.skipped.associate { it.row to it.reason })
        // Row numbers in a file answer are the answer's own positions.
        assertEquals(listOf(1, 2, 3, 5), ok(fx("steam-owned.json")).rows.map { it.row })
    }

    @Test fun extraFieldsAreKept() {
        val gr = ok(fx("goodreads.csv")).rows.first { it.externalId == "900001" }
        assertEquals("9780000000011", gr.isbn13); assertEquals(320, gr.pages); assertEquals(1, gr.timesDone)
        assertEquals(1, ok(fx("mal-manga.xml")).rows.first().volumes)
    }

    @Test fun csvCellsNeverStartAFormula() {
        val t = Portable.titlesOf(listOf(Item(id = 1, title = "\t=cmd", type = MediaType.GAME, moment = Moment.DECK, note = "-2", addedAt = 1)), emptyList())
        val csv = Portable.titlesCsv(t)
        assertTrue(csv.contains("\"'\t=cmd\"")); assertTrue(csv.contains("\"'-2\""))
    }
}
