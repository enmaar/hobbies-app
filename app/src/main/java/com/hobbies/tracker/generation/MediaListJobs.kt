package com.hobbies.tracker.generation

import android.content.Context
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.data.Item
import com.hobbies.tracker.repo
import com.hobbies.tracker.rpg.RpgStore.IdentityResult
import com.hobbies.tracker.rpg.MediaCards
import com.hobbies.tracker.rpg.MediaLists
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpgStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Media cards C2 (design `reports/MEDIA_CARDS_C_design.md` §8.5, D651/D656/D657): asks a started title's card list
 * (`cardlist`) and its second check (`cardcheck`) through the P5-PICb2 text queue, keeps each answer in a private file
 * until both are there, then settles and freezes the list ([com.hobbies.tracker.rpg.RpgStore.installMediaList]).
 *
 * Hobbies Test asks the free mock routes. The real app (C3b-5) asks the owner-approved app routes (D681) through its
 * gateway, which exists only from the release on ([Generation.textOn]); while media cards are switched off (D634, until
 * D654) it asks nothing. The money rules are the queue's and the journal's (one key per question, at most
 * two tries, never re-sent); this pass adds: no new paid ask without an owner tap (D657), one NEW list per pass, a
 * delivered answer always ends (kept, or a refusal marker), and a lost list is redelivered (free), never bought again (M4).
 */
object MediaListJobs {
    const val LIST = "cardlist"
    const val CHECK = "cardcheck"
    const val MOCK_LIST_ROUTE = "mock-cardlist"
    const val MOCK_CHECK_ROUTE = "mock-cardcheck"
    /** C3b-5 (D681): the real app's paid routes (finance/routes.json, prices approved by the owner 2026-12-19). */
    const val APP_LIST_ROUTE = "openai-app-text-cardlist"
    const val APP_CHECK_ROUTE = "openai-app-text-cardcheck"
    private val APP_ROUTES = setOf(APP_LIST_ROUTE, APP_CHECK_ROUTE)

    /** Hobbies Test asks the free in-app mock; the real app asks the approved paid routes (pure: unit-tested both ways). */
    fun listRoute(test: Boolean): String = if (test) MOCK_LIST_ROUTE else APP_LIST_ROUTE
    fun checkRoute(test: Boolean): String = if (test) MOCK_CHECK_ROUTE else APP_CHECK_ROUTE
    val LIST_ROUTE: String get() = listRoute(BuildConfig.IS_TEST)
    val CHECK_ROUTE: String get() = checkRoute(BuildConfig.IS_TEST)

    /**
     * Media cards C3a (D659): a paid (non-mock) text route may be asked only when this is true. C3b-5 (D681, owner card
     * 2026-12-19 11:20 UTC) raised it for the two approved app routes only, in code; it takes effect only with the switch-on
     * (D654): until then `MediaCards.APPROVED` is false (D634), so the real app never runs a pass, and its gateway address
     * (`Generation.REAL_GATEWAY_URL`) is empty, so it has no text queue either. Any other paid route still never asks.
     */
    const val PAID_APPROVED = true
    fun mayAsk(route: String) = route.startsWith("mock-") || (PAID_APPROVED && route in APP_ROUTES)

    // ------------------------------------------------------------------ pure parts (unit-tested)

    private fun hex(s: String) = GenKeys.sha256Hex(s).take(32)

    /** The list's opaque entitlement: stable for this hero and title across restore and reinstall, never a title. */
    fun listEnt(seed: Long, item: Long): String = "ml:" + hex("hobbies-media-list:v1:$seed:$item")

    /** The check's entitlement: bound to the exact draft (a new draft would be a new check). */
    fun checkEnt(listEnt: String, draftSha: String): String = "mc:" + hex("hobbies-media-check:v1:$listEnt:$draftSha")

    /** A file name for an entitlement (no colon, no title). */
    fun fileKey(ent: String): String = ent.replace(':', '-')

    fun keptName(ent: String, target: String) = "${fileKey(ent)}.$target.json"
    fun markerName(listEnt: String) = "${fileKey(listEnt)}.refused"

    /** The `cardcheck` brief of a delivered list job: the same title and media, its canonical try-1 key and checksum. */
    fun checkFields(list: TextJob): Map<String, String>? {
        val sha = list.sha256 ?: return null
        val key = TextWire.draftRef(list.logicalKey) ?: return null
        return mapOf("title" to (list.fields["title"] ?: return null), "media" to (list.fields["media"] ?: return null), "draftKey" to key, "draftSha" to sha)
    }

    /** D657: a request that ended this way is never asked again by itself (only an owner tap makes a new ordinal). */
    fun dead(j: TextJob?): Boolean = j != null && (j.state == TextState.FAILED || j.state == TextState.CANCELLED)

    // ------------------------------------------------------------------ files (noBackupFilesDir/media-lists)

    class Files(val dir: File) {
        fun kept(ent: String, target: String) = File(dir, keptName(ent, target))
        fun marker(listEnt: String) = File(dir, markerName(listEnt))
        fun refused(listEnt: String) = marker(listEnt).isFile
        /** C3a (D659): the title's frozen brief, written before its first ask (the queue file is a cache; this survives its loss). */
        fun briefFile(listEnt: String) = File(dir, "${fileKey(listEnt)}.brief")
        /** C3a (D659): a durable "this request ended (failed or cancelled)": never asked again without the owner's tap. */
        fun endedFile(listEnt: String) = File(dir, "${fileKey(listEnt)}.ended")
        fun ended(listEnt: String) = endedFile(listEnt).isFile

        fun brief(listEnt: String): Map<String, String>? = runCatching {
            val o = kotlinx.serialization.json.Json.parseToJsonElement(briefFile(listEnt).readText()) as kotlinx.serialization.json.JsonObject
            o.mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content }.takeIf { it.keys == setOf("title", "media") }
        }.getOrNull()

        fun keepBrief(listEnt: String, f: Map<String, String>) = write(briefFile(listEnt), kotlinx.serialization.json.JsonObject(f.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }).toString())

        /** Write-then-rename: a crash leaves the old file or none, never half of one. */
        fun write(f: File, text: String): Boolean = runCatching {
            dir.mkdirs()
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) error("rename failed") }
            true
        }.getOrDefault(false)

        /** The kept text when its bytes still match [sha]; a damaged file is deleted (null). */
        fun read(f: File, sha: String?): String? {
            if (!f.isFile || sha == null) return null
            val b = runCatching { f.readBytes() }.getOrNull() ?: return null
            if (HttpGenGateway.sha256Hex(b) != sha) { f.delete(); return null }
            return String(b, Charsets.UTF_8)
        }

        /**
         * The title's lasting refusal. ChatGPT F05: once the marker is written, the title's kept answers (its draft, and
         * [checkEnt]'s check) are deleted; if the marker can't be written they stay (the next pass can still use them).
         */
        fun refuse(listEnt: String, why: String, checkEnt: String? = null): Boolean {
            if (!write(marker(listEnt), why.take(80))) return false
            val names = listOfNotNull(listEnt, checkEnt).map { fileKey(it) }.toSet()
            // Only answers go; the marker, the frozen brief and an ended record stay (C3a: the owner's tap needs them).
            dir.listFiles()?.forEach { f -> if (f.name.substringBefore('.') in names && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) f.delete() }
            return true
        }

        /** Every kept file or marker whose entitlement is not in [keep] goes (m5: another hero's, a finished title's). */
        fun cleanUp(keep: Set<String>) {
            val names = keep.map { fileKey(it) }.toSet()
            dir.listFiles()?.forEach { f -> if (f.name.substringBefore('.') !in names) f.delete() }
        }

        fun forget(ents: Collection<String>) {
            val names = ents.map { fileKey(it) }.toSet()
            dir.listFiles()?.forEach { f -> if (f.name.substringBefore('.') in names) f.delete() }
        }
    }

    /**
     * The sink (M2): a delivered answer always ends. A list is read strictly at once: good = kept; bad = the title's
     * refusal marker (its job still ends READY, so it is never offered forever). A check is kept as it came (it is read
     * against its draft at install). Nothing is written once [stillOurs] says the save changed.
     */
    fun sink(files: Files): TextSink = TextSink { job, body, stillOurs ->
        if (!stillOurs()) return@TextSink false
        val target = TextWire.target(job.brief)
        when (job.kind) {
            LIST -> when (MediaLists.parseList(body)) {
                is MediaLists.Parsed.Ok -> files.write(files.kept(job.entitlementRef, target), body)
                is MediaLists.Parsed.Bad -> files.refuse(job.entitlementRef, "list refused")
            } && stillOurs()
            CHECK -> files.write(files.kept(job.entitlementRef, target), body) && stillOurs()
            else -> false
        }
    }

    // ------------------------------------------------------------------ the pass (Hobbies Test)

    private val lock = Mutex()

    /** What one pass did (for the test hook). */
    data class Pass(val asked: Int = 0, val checks: Int = 0, val installed: Int = 0, val refused: Int = 0, val redelivered: Int = 0, val waiting: Int = 0)

    /**
     * What the pass needs from the app (review C2: the pass is unit-tested against fakes). [still] is false once a restore,
     * another hero or another save history replaced what the pass started with: from then on nothing is planned, sent or
     * frozen. [install] freezes a list inside the store's guarded change; [ours] runs under the store's lock.
     */
    interface Ports {
        fun state(): RpgState
        suspend fun items(): List<Item>
        fun still(): Boolean
        /** The save history this pass works for (ChatGPT F01: only its own jobs count, revive and run). */
        fun history(): String?
        suspend fun install(item: Long, cards: List<com.hobbies.tracker.rpg.MediaCard>, ours: (RpgState) -> Boolean): IdentityResult
    }

    /** A plan refusal that will come again for the same request (its grammar or recipe), so the title is marked; others wait. */
    private fun lasting(r: TextRequest) = TextQueue.problem(r) != null

    /** The flag file (in noBackupFilesDir) the emulator run writes, see [autoOff]. */
    const val AUTO_OFF = "media-lists-auto-off"

    /**
     * Phase 6 end full run (2026-12-18): Hobbies Test only, the emulator run switches off the Hero screen's automatic pass
     * with a flag file, so the ordinary titles of other sections get no mock lists and pay no media cards (their checks are
     * exact); MEDIA-C runs its passes through its hook. Hobbies Test on a phone (no file) and the real app are unchanged.
     */
    fun autoOff(c: Context): Boolean = BuildConfig.IS_TEST && File(c.applicationContext.noBackupFilesDir, AUTO_OFF).exists()

    /**
     * One pass: clean up, carry every title already under way, start at most one new list, run the queue, then freeze every
     * title whose list and check are both kept. Safe to repeat and to interrupt anywhere. [only] limits it to these titles
     * (the test hook: other started titles on the test phone are left alone).
     */
    suspend fun pass(c: Context, runs: Int = 3, only: Set<Long>? = null): Pass = lock.withLock {
        if (!Generation.textOn || !MediaCards.approved) return Pass()
        val app = c.applicationContext
        val q = Generation.text(app) ?: return Pass()
        val store = app.rpgStore
        val token = store.identityToken() ?: return Pass()
        val history = Generation.history(app) ?: return Pass()
        val ports = object : Ports {
            override fun state() = store.state.value
            override suspend fun items() = app.repo.snapshotNow().let { s -> com.hobbies.tracker.importx.Imports.awake(s.items, s.logs) }.let { all -> // P7-08: dormant imported history never asks for a list
                if (only == null) all else all.filter { it.id in only } }
            override fun still() = store.identityToken() == token && Generation.history(app) == history
            override fun history() = history
            override suspend fun install(item: Long, cards: List<com.hobbies.tracker.rpg.MediaCard>, ours: (RpgState) -> Boolean) = store.installMediaList(token, item, cards, ours)
        }
        run(q, Files(File(app.noBackupFilesDir, "media-lists")), ports, runs, cleanAll = only == null)
    }

    /** The pass itself (unit-tested). [cleanAll] = files of no current title are deleted (off for a limited test pass). */
    internal suspend fun run(q: TextQueue, files: Files, ports: Ports, runs: Int = 3, cleanAll: Boolean = true): Pass {
        val st0 = ports.state()
        if (!com.hobbies.tracker.rpg.Cards.active(st0.cards) || !ports.still()) return Pass()   // review C2: never ask what can't be frozen
        var out = Pass()
        val items = ports.items()
        val ents = items.associate { it.id to listEnt(st0.seed, it.id) }
        val withList = st0.cards.media.sets.keys
        val h = ports.history() ?: return Pass()
        // ChatGPT F01: only this save history's jobs (another history's job for the same entitlement is not ours).
        suspend fun ownJobs() = q.jobs().filter { it.history == h }
        val jobs0 = ownJobs()
        fun latestIn(jobs: List<TextJob>, kind: String, ent: String) = jobs.filter { it.kind == kind && it.entitlementRef == ent }.maxByOrNull { it.ordinal * 10 + it.attempt }
        fun checkOf(jobs: List<TextJob>, ent: String) = latestIn(jobs, LIST, ent)?.sha256?.let { checkEnt(ent, it) }
        // m5 + M3: files of titles that have a list (a crash after install), their checks too; with [cleanAll] every file
        // of no title of this hero (review C2: a check file is kept only for a list still wanted).
        val done = ents.filterKeys { it in withList }.values
        files.forget(done + done.mapNotNull { checkOf(jobs0, it) })
        if (cleanAll) {
            val keep = ents.filterKeys { it !in withList }.values
            files.cleanUp(keep.toSet() + keep.mapNotNull { checkOf(jobs0, it) })
        }

        fun blocked(i: Item): Boolean {
            val ent = ents.getValue(i.id)
            val l = latestIn(jobs0, LIST, ent)
            val ch = checkOf(jobs0, ent)?.let { latestIn(jobs0, CHECK, it) }
            // C3a (D659): an ended request is written down once, so it stays ended even if the queue file is lost or trimmed.
            if ((dead(l) || dead(ch)) && !files.ended(ent)) files.write(files.endedFile(ent), "ended")
            return files.refused(ent) || files.ended(ent) || dead(l) || dead(ch)
        }
        val candidates = MediaLists.wanted(st0, items, items.filter { blocked(it) }.map { it.id }.toSet())
        // Carried every pass: titles already asked. At most one NEW list per pass (oldest first).
        val under = candidates.filter { latestIn(jobs0, LIST, ents.getValue(it.id)) != null }
        val fresh = candidates.firstOrNull { latestIn(jobs0, LIST, ents.getValue(it.id)) == null }
        if (fresh != null && ports.still()) {
            val ent = ents.getValue(fresh.id)
            // C3a (D659): the brief is frozen in its own file BEFORE the first ask, and reused from there (a lost queue file
            // never turns a renamed title into a second paid question).
            val kept = files.brief(ent)
            // Review C3a: written only once the route may be asked (a title renamed before switch-on is asked by its new name).
            val f = kept ?: MediaLists.briefFields(fresh.title, fresh.type)?.takeIf { !mayAsk(LIST_ROUTE) || files.keepBrief(ent, it) }
            val req = f?.let { TextRequest(LIST, ent, it, LIST_ROUTE) }
            val r = req?.takeIf { mayAsk(it.route) }?.let { q.plan(it, expectHistory = h) }
            when {
                req != null && r == null -> {}   // C3a: a paid route before the owner's envelope and switch-on: nothing is asked
                f == null && MediaLists.briefFields(fresh.title, fresh.type) != null -> {}   // the brief file could not be written: next pass
                req == null || (r is TextQueue.Planned.Refused && lasting(req)) -> { files.refuse(ent, "brief refused"); out = out.copy(refused = out.refused + 1) }
                r is TextQueue.Planned.Refused -> {}   // review C2: a passing refusal (a full queue, a write) waits for the next pass
                else -> out = out.copy(asked = out.asked + 1)
            }
        }
        val mine = under + listOfNotNull(fresh)
        for (step in 0 until runs) {
            if (!ports.still()) return out
            // Checks for drafts that are kept and read clean (M5); lost answers come back free (M4).
            for (i in mine) out = advance(q, files, ents.getValue(i.id), h, out)
            // ChatGPT F02: the queue offers and sends only this pass's own jobs (its titles' lists and their checks).
            val jobs = ownJobs()
            val listEnts = mine.map { ents.getValue(it.id) }.toSet()
            val eligible = listEnts + listEnts.mapNotNull { checkOf(jobs, it) }
            val own: (TextJob) -> Boolean = { j -> j.history == h && ((j.kind == LIST && j.entitlementRef in listEnts) || (j.kind == CHECK && j.entitlementRef in eligible)) }
            if (jobs.none { own(it) && (it.state.askable || it.state == TextState.RECEIVED) }) break
            if (!ports.still()) return out
            q.runOnce(sink(files), own)
            // Review C3a: an ended request is written down at once (before the queue file can be trimmed or lost).
            ownJobs().filter { own(it) && dead(it) }.forEach { j ->
                val e = if (j.kind == LIST) j.entitlementRef else listEnts.firstOrNull { checkOf(jobs, it) == j.entitlementRef }
                if (e != null && !files.ended(e)) files.write(files.endedFile(e), "ended")
            }
        }
        // Freeze every title whose list and check are both kept.
        val jobs = ownJobs()
        for (i in mine) {
            if (!ports.still()) return out
            val ent = ents.getValue(i.id)
            if (files.refused(ent)) continue
            val l = latestIn(jobs, LIST, ent) ?: continue
            val draftText = l.sha256?.let { files.read(files.kept(ent, TextWire.target(l.brief)), it) } ?: continue
            val draft = (MediaLists.parseList(draftText) as? MediaLists.Parsed.Ok)?.value ?: continue
            val cEnt = checkEnt(ent, l.sha256)
            val ch = latestIn(jobs, CHECK, cEnt) ?: continue
            val checkText = ch.sha256?.let { files.read(files.kept(cEnt, TextWire.target(ch.brief)), it) } ?: continue
            val verdicts = when (val p = MediaLists.parseCheck(checkText, draft)) {
                is MediaLists.Parsed.Ok -> p.value
                is MediaLists.Parsed.Bad -> { files.refuse(ent, "check refused", cEnt); out = out.copy(refused = out.refused + 1); continue }
            }
            val cards = MediaLists.cards(MediaLists.settle(draft, verdicts))
            val item = ports.items().firstOrNull { it.id == i.id }
            // M3: the title must still be there with the same media type as asked (else it ends: review C2), and the list
            // asked for THIS hero (checked under the store's lock).
            if (item == null || MediaLists.mediaOf(item.type) != l.fields["media"]) { files.refuse(ent, "title changed", cEnt); out = out.copy(refused = out.refused + 1); continue }
            when (ports.install(i.id, cards) { s: RpgState -> listEnt(s.seed, i.id) == ent }) {
                IdentityResult.SAVED -> { files.forget(listOf(ent, cEnt)); out = out.copy(installed = out.installed + 1) }
                IdentityResult.REFUSED -> { files.refuse(ent, "install refused", cEnt); out = out.copy(refused = out.refused + 1) }
                else -> {} // blocked (a restore) or failed: the next pass tries again with the kept files
            }
        }
        return out.copy(waiting = ownJobs().count { it.state.askable || it.state == TextState.RECEIVED })
    }

    // ------------------------------------------------------------------ C3a: the owner's "try again" tap (D659)

    /**
     * The titles (started, no list) whose list ended without a usable answer: failed, cancelled, expired, or refused by the
     * app (a bad list or check). These wait for the owner's tap; nothing asks for them by itself (D657).
     */
    internal suspend fun retryable(q: TextQueue, files: Files, st: RpgState, items: List<Item>, h: String): List<Item> {
        val jobs = q.jobs().filter { it.history == h }
        return MediaLists.wanted(st, items).filter { i ->
            val ent = listEnt(st.seed, i.id)
            val m = runCatching { files.marker(ent).readText() }.getOrNull()
            files.ended(ent) || m == "list refused" || m == "check refused" ||
                dead(jobs.filter { it.kind == LIST && it.entitlementRef == ent }.maxByOrNull { it.ordinal })
        }
    }

    /**
     * The owner's tap for [items]: each title's failed/cancelled request, or the one whose answer the app refused, is asked
     * again as the NEXT ordinal of the same frozen brief (a new paid try, D657: only here). The marker and the ended record
     * go only once that request is planned. Answers how many were asked again.
     */
    internal suspend fun retry(q: TextQueue, files: Files, st: RpgState, items: List<Item>, h: String): Int = retried(q, files, st, items, h).size

    /** [retry], answering the titles asked again. */
    internal suspend fun retried(q: TextQueue, files: Files, st: RpgState, items: List<Item>, h: String): Set<Long> {
        val n = mutableSetOf<Long>()
        for (i in retryable(q, files, st, items, h)) {
            val ent = listEnt(st.seed, i.id)
            val jobs = q.jobs().filter { it.history == h }
            val m = runCatching { files.marker(ent).readText() }.getOrNull()
            val l = jobs.filter { it.kind == LIST && it.entitlementRef == ent }.maxByOrNull { it.ordinal }
            if (l == null) {
                // DEFERRED C3a-1 (C3b-1): the queue file was lost or trimmed, so no job is left to ask again. The tap plans
                // the title's frozen brief (its own file) as ordinal 1 again: the same key, so the journal answers what it
                // already has for free (a delivered text, or an ended request that ends here again) and never sells it
                // twice; a try that never reached the journal is bought now, for the first time, on this tap. Each later
                // tap then moves one ordinal on through [TextQueue.requeue], below. No brief file (a title started before
                // C3a): nothing can be asked; known limit (DEFERRED C3a-1).
                val f = files.brief(ent) ?: continue
                if (!mayAsk(LIST_ROUTE)) continue
                if (q.plan(TextRequest(LIST, ent, f, LIST_ROUTE), expectHistory = h) is TextQueue.Planned.Added) {
                    files.marker(ent).delete(); files.endedFile(ent).delete(); n += i.id
                }
                continue
            }
            val c = l.sha256?.let { sha -> jobs.filter { it.kind == CHECK && it.entitlementRef == checkEnt(ent, sha) }.maxByOrNull { it.ordinal } }
            // Review C3a: a crash after an earlier tap's requeue but before its files went: the newer request is already
            // under way, so only the leftover marker / ended record go (nothing is asked again).
            val live = listOfNotNull(l, c).firstOrNull { !it.state.final && it.state != TextState.STALE }
            if (live != null) { files.marker(ent).delete(); files.endedFile(ent).delete(); n += i.id; continue }
            val job = when {
                c != null && (dead(c) || m == "check refused") -> c
                dead(l) || m == "list refused" -> l
                else -> null
            } ?: continue
            if (!mayAsk(job.route)) continue
            if (q.requeue(job.jobId, consumerRefused = job.state == TextState.READY) is TextQueue.Planned.Added) {
                files.marker(ent).delete(); files.endedFile(ent).delete(); n += i.id
            }
        }
        return n
    }

    /** The app's side of [retryable] (Hobbies Test while switched off): titles for the media shelf's "Try again". */
    suspend fun retryable(c: Context): List<Item> {
        if (!Generation.textOn || !MediaCards.approved) return emptyList()
        val app = c.applicationContext
        val q = Generation.text(app) ?: return emptyList()
        val h = Generation.history(app) ?: return emptyList()
        return lock.withLock { retryable(q, Files(File(app.noBackupFilesDir, "media-lists")), app.rpgStore.state.value, app.repo.allItemsOnce(), h) }
    }

    /** The owner's "Try again" tap: asks every waiting title again, then runs one pass. */
    suspend fun tryAgain(c: Context): Int {
        if (!Generation.textOn || !MediaCards.approved) return 0
        val app = c.applicationContext
        val q = Generation.text(app) ?: return 0
        val h = Generation.history(app) ?: return 0
        val ids = lock.withLock { retried(q, Files(File(app.noBackupFilesDir, "media-lists")), app.rpgStore.state.value, app.repo.allItemsOnce(), h) }
        // Review C3a: the tap runs only the titles it asked again (never a new list for another title).
        if (ids.isNotEmpty()) pass(app, only = ids)
        return ids.size
    }

    /**
     * ChatGPT F01: a job of this save history that went STALE while another history was loaded (A→B→A) comes back through
     * the queue's own recovery: the same request again (its frozen fields, route and ordinal), so the same job and key,
     * never a new purchase. A text it still holds is offered again.
     */
    private suspend fun revive(q: TextQueue, j: TextJob): Boolean =
        j.state == TextState.STALE && q.plan(TextRequest(j.kind, j.entitlementRef, j.fields, j.route, j.ordinal), expectHistory = j.history) is TextQueue.Planned.Existing

    /** Plans the check of a kept draft, or redelivers an answer whose file was lost (free, the same text). */
    private suspend fun advance(q: TextQueue, files: Files, ent: String, h: String, out0: Pass): Pass {
        var out = out0
        if (files.refused(ent)) return out
        val jobs = q.jobs().filter { it.history == h }
        val l = jobs.filter { it.kind == LIST && it.entitlementRef == ent }.maxByOrNull { it.ordinal * 10 + it.attempt } ?: return out
        if (revive(q, l)) return out
        if (l.state != TextState.READY) return out
        val draftText = files.read(files.kept(ent, TextWire.target(l.brief)), l.sha256)
        if (draftText == null) {
            // M4: READY but nothing kept (an older restore, a lost or damaged file): the same text again, free.
            if (q.redeliver(l.jobId) !is TextQueue.Planned.Refused) out = out.copy(redelivered = out.redelivered + 1)
            return out
        }
        if (MediaLists.parseList(draftText) !is MediaLists.Parsed.Ok) { files.refuse(ent, "list refused"); return out.copy(refused = out.refused + 1) }
        val cEnt = checkEnt(ent, l.sha256!!)
        val ch = jobs.filter { it.kind == CHECK && it.entitlementRef == cEnt }.maxByOrNull { it.ordinal * 10 + it.attempt }
        if (ch == null) {
            val f = checkFields(l) ?: return out
            val req = TextRequest(CHECK, cEnt, f, CHECK_ROUTE)
            if (!mayAsk(req.route)) return out   // C3a: a paid route waits for the owner's envelope and switch-on
            if (q.plan(req, expectHistory = h) !is TextQueue.Planned.Refused) out = out.copy(checks = out.checks + 1)
            else if (lasting(req)) { files.refuse(ent, "check brief refused", cEnt); out = out.copy(refused = out.refused + 1) }
            // else a passing refusal: the next pass plans it again (review C2: the paid draft is not thrown away)
        } else if (revive(q, ch)) {
            // ChatGPT F01: the check came back in its own history.
        } else if (ch.state == TextState.READY && files.read(files.kept(cEnt, TextWire.target(ch.brief)), ch.sha256) == null) {
            if (q.redeliver(ch.jobId) !is TextQueue.Planned.Refused) out = out.copy(redelivered = out.redelivered + 1)
        }
        return out
    }
}
