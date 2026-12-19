package com.hobbies.tracker.generation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.hobbies.tracker.data.Ids
import com.hobbies.tracker.data.Settings
import com.hobbies.tracker.pictures.AssetVersion
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.pictures.Registered
import com.hobbies.tracker.rpg.AnchorHero
import com.hobbies.tracker.rpg.AnchorPicture
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityAnchor
import com.hobbies.tracker.rpg.IdentityAnchorFile
import com.hobbies.tracker.rpg.IdentityPicture
import com.hobbies.tracker.rpg.IdentitySpec
import com.hobbies.tracker.rpg.MarkGuard
import com.hobbies.tracker.rpg.RpgState
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.RpgStore.IdentityResult
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.CrashLog

/**
 * P5-04a (D191–D195): the hero creator's actions on the phone (the rules are [Identity] and [IdentityJobs]).
 *
 * C06: Hobbies Test only in this batch ([enabled]): the pictures come from the free mock gateway. The real app shows no
 * creator and asks nothing until P5-04b's approved route, envelope (G07) and the owner's taste approval (G06 VDES-03).
 * Every change goes through [com.hobbies.tracker.rpg.RpgStore.changeIdentity], bound to the save the creator was opened
 * on (a restore or an online replacement voids it), with the safety copy before the first identity.
 */
object HeroCreator {
    val enabled: Boolean get() = Generation.enabled
    /** Hobbies Test faults (closeout F02): the next pack import stops right after its reservation / its first picture. */
    @Volatile var failAfterReserveForTest = false
    @Volatile var failAfterRegisterForTest = false
    /** Hobbies Test (closeout review N3/N4): runs right after the import's reservation (e.g. a hero replacement). */
    @Volatile var afterReserveForTest: (suspend () -> Unit)? = null
    /**
     * Closeout review A-N1 / B-N8: one pack import at a time, and while it runs no other hero change starts (checked
     * inside the hero lock), so no other change can hand out the version the import reserved.
     */
    private val importing = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Design §3.1: never in the car, at bedtime or in quiet hours (night covers bedtime), and no notification ever. */
    fun calm(prefs: Settings): Boolean = com.hobbies.tracker.ui.fx.Motion.nightOrDriving(prefs)

    fun words(r: IdentityResult): String? = when (r) {
        IdentityResult.SAVED, IdentityResult.UNCHANGED -> null
        IdentityResult.REFUSED -> "That can't be done right now."
        IdentityResult.BLOCKED -> "Your hero can't change right now (a restore or another phone). Nothing is lost."
        IdentityResult.NO_BACKUP -> "The safety copy couldn't be made, so nothing was changed. Try again later."
        IdentityResult.FAILED -> "Couldn't save. Nothing is lost."
    }

    /**
     * Every identity change: the anchor outside the save is written AHEAD inside the hero's write lock (external review
     * F02); when it can't be, nothing is saved (FAILED). The library rows of the approved pictures are read first.
     */
    private suspend fun change(c: Context, t: MarkGuard.Token?, fromImport: Boolean = false, f0: (RpgState) -> RpgState?): IdentityResult {
        if (importing.get() && !fromImport) return IdentityResult.BLOCKED
        val f: (RpgState) -> RpgState? = { st -> if (importing.get() && !fromImport) null else f0(st) }
        val probe = f(c.rpgStore.state.value)
        val pics = probe?.let { pictures(c, it) }.orEmpty()
        val dir = c.applicationContext.filesDir
        return c.rpgStore.changeIdentity(t, keep = { n ->
            IdentityAnchor.entry(n.identity, pics, System.currentTimeMillis())?.let { IdentityAnchor.keep(dir, it, noted = noted(c)) }
        }, f = f)
    }

    /** DEFERRED "P5-04a" (d): a set-aside unreadable anchor is named in the owner's log (no personal data). */
    private fun noted(c: Context): (String) -> Unit = { m -> CrashLog.error(c, "hero anchor", java.io.IOException(m)) }

    /** The library rows of the approved versions' chosen candidate and sheet pictures (what "Bring back" registers again). */
    private suspend fun pictures(c: Context, st: RpgState): List<AnchorPicture> {
        val approved = st.identity.versions.filter { it.state == Identity.APPROVED }
        if (approved.isEmpty() || !Libraries.exists(c)) return emptyList()
        return runCatching {
            val lib = Libraries.get(c)
            approved.flatMap { v -> v.sheet + v.candidates.filter { it.assetId == v.chosen } }
                .mapNotNull { p -> lib.row(p.assetId, p.version) }.distinctBy { it.key }
                .map { AnchorPicture(it.assetId, it.version, it.kind, it.sha256, it.bytes, it.mime, it.width, it.height, it.source, it.refs.sorted()) }
        }.onFailure { CrashLog.error(c, "hero anchor pictures", it) }.getOrDefault(emptyList())
    }

    /**
     * This save's hero in the anchor (its reservations), or null. Closeout F01: read from [IdentityAnchor.current] (a
     * damaged anchor salvaged, set-aside copies united) and, for a change, inside the hero's write lock (the change's own
     * lambda), so the numbers handed out are checked against the reservations as they are at that moment.
     */
    private fun reserved(c: Context, st: RpgState = c.rpgStore.state.value): AnchorHero? =
        st.identity.id.takeIf { it.isNotEmpty() }?.let { anchor(c)?.hero(it) }

    suspend fun start(c: Context, t: MarkGuard.Token?): IdentityResult =
        change(c, t) { Identity.startDraft(it, System.currentTimeMillis(), { Ids.minted("hid") }, reserved(c, it)) }

    /** Review N1: a draft the anchor holds as approved since is refused (only "Bring back newer versions" moves it on). */
    private suspend fun onDraft(c: Context, t: MarkGuard.Token?, v: Int, f: (RpgState, AnchorHero?) -> RpgState?): IdentityResult =
        change(c, t) { val a = reserved(c, it); if (Identity.stale(it, v, a)) null else f(it, a) }

    suspend fun edit(c: Context, t: MarkGuard.Token?, v: Int, d: String, p: String, r: String, spec: IdentitySpec?): IdentityResult =
        onDraft(c, t, v) { st, _ -> Identity.edit(st, v, d, p, r, spec) }

    /** Plans [reqs] (an existing request is found again, never doubled) and runs the queue so mock pictures arrive. */
    private suspend fun plan(c: Context, reqs: List<GenRequest>) {
        val q = Generation.get(c) ?: return
        // Review A-F1: a failed write never crashes the screen; the next pump plans the same requests again.
        reqs.forEach { r -> runCatching { q.plan(r) }.onFailure { CrashLog.error(c, "hero creator plan", it) } }
    }

    /** "Make pictures" / "Try again": the next candidate round, then its four requests. */
    suspend fun makeCandidates(c: Context, t: MarkGuard.Token?, v: Int): IdentityResult {
        val r = onDraft(c, t, v) { st, a -> Identity.nextRound(st, v, IdentityJobs.MOCK_ROUTE, a) }
        if (r != IdentityResult.SAVED) return r
        val st = c.rpgStore.state.value
        Identity.version(st.identity, v)?.let { plan(c, IdentityJobs.candidates(st.identity.id, it)) }
        pump(c, t, v)
        return r
    }

    /** The owner picks a candidate: CHOSEN, then the six sheet requests of the sheet round. */
    suspend fun choose(c: Context, t: MarkGuard.Token?, v: Int, assetId: String): IdentityResult {
        val r = onDraft(c, t, v) { st, a -> Identity.choose(st, v, assetId, a) }
        if (r != IdentityResult.SAVED && r != IdentityResult.UNCHANGED) return r
        val st = c.rpgStore.state.value
        Identity.version(st.identity, v)?.let { plan(c, IdentityJobs.sheet(st.identity.id, it)) }
        pump(c, t, v)
        return r
    }

    suspend fun sheetAgain(c: Context, t: MarkGuard.Token?, v: Int): IdentityResult {
        val r = onDraft(c, t, v) { st, a -> Identity.nextSheetRound(st, v, a) }
        if (r != IdentityResult.SAVED) return r
        val st = c.rpgStore.state.value
        Identity.version(st.identity, v)?.let { plan(c, IdentityJobs.sheet(st.identity.id, it)) }
        pump(c, t, v)
        return r
    }

    /**
     * Runs the queue (a few passes: the mock answers at once) and attaches every READY picture of version [v]. Safe to
     * repeat: the same picture is never attached twice; nothing is asked again.
     */
    suspend fun pump(c: Context, t: MarkGuard.Token?, v: Int): Int {
        val q = Generation.get(c) ?: return 0
        if (Identity.stale(c.rpgStore.state.value, v, reserved(c))) return 0 // review N1: nothing is asked for it
        // Review A-F1: a round saved before its requests were planned (app killed in between) gets them now. Planning a
        // request that exists finds it again (same key = same job), so this never makes a second job.
        c.rpgStore.state.value.identity.let { id -> Identity.version(id, v)?.takeIf { it.state == Identity.DRAFT || it.state == Identity.CHOSEN }
            ?.let { ver -> plan(c, IdentityJobs.candidates(id.id, ver) + IdentityJobs.sheet(id.id, ver)) } }
        repeat(3) { runCatching { q.runOnce() }.onFailure { CrashLog.error(c, "hero creator queue", it) } }
        val st = c.rpgStore.state.value
        if (st.identity.id.isEmpty()) return 0
        val (cands, sheet) = IdentityJobs.collect(q.jobs(), st.identity.id, v, Generation.history(c))
        onDraft(c, t, v) { s, _ -> Identity.attach(Identity.attach(s, v, cands, sheet = false), v, sheet, sheet = true) }
        return cands.size + sheet.size
    }

    /** "Use this hero": APPROVED and shown; the anchor holds it before the save does (F02). */
    suspend fun approve(c: Context, t: MarkGuard.Token?, v: Int): IdentityResult {
        val now = System.currentTimeMillis()
        return onDraft(c, t, v) { st, _ -> Identity.approve(st, v, now) }
    }

    /** Cancel the draft: its waiting jobs are cancelled too (anything already sent stays in the journal, rule 14). */
    suspend fun cancel(c: Context, t: MarkGuard.Token?, v: Int): IdentityResult {
        val r = onDraft(c, t, v) { st, _ -> Identity.cancel(st, v) }
        if (r != IdentityResult.SAVED) return r
        val q = Generation.get(c) ?: return r
        IdentityJobs.open(q.jobs(), c.rpgStore.state.value.identity.id, v).forEach { runCatching { q.cancel(it.jobId) } }
        return r
    }

    suspend fun show(c: Context, t: MarkGuard.Token?, v: Int?): IdentityResult = change(c, t) { Identity.show(it, v) }

    // ------------------------------------------------------------------ the anchor (AC 2b)

    fun anchor(c: Context): IdentityAnchorFile? = IdentityAnchor.current(c.applicationContext.filesDir)

    /**
     * Brings the anchor up to date with the save's identity (opening the hero card; best effort, logged). Every change
     * already wrote it ahead (F02); this only adds pictures that became READY in the library later.
     */
    suspend fun keepAnchor(c: Context) {
        val st = c.rpgStore.state.value
        val e = IdentityAnchor.entry(st.identity, pictures(c, st), System.currentTimeMillis()) ?: return
        runCatching { IdentityAnchor.keep(c.applicationContext.filesDir, e, noted = noted(c)) }.onFailure { CrashLog.error(c, "hero anchor", it) }
    }

    /** Registers [h]'s pictures again (the library finds the bytes it still has, or fetches them from their source). */
    private suspend fun register(c: Context, h: AnchorHero) {
        if (enabled) Generation.get(c) // its picture source must be registered before the library fetches from it
        val lib = Libraries.get(c)
        val now = System.currentTimeMillis()
        for (p in h.pictures) runCatching {
            val reg = lib.register(AssetVersion(p.assetId, p.version, p.kind, p.sha256, p.bytes, p.mime, p.width, p.height, p.source,
                createdAt = now, refs = p.refs.toSet()))
            if (reg is Registered.New || reg is Registered.Same) lib.fetch(p.assetId, p.version)
        }.onFailure { CrashLog.error(c, "hero bring back", it) }
    }

    /**
     * "Bring back your hero" after a restore of a save from before the hero: the SAME id and approved versions of the last
     * hero this phone worked on come back (every other hero stays kept in the anchor, F03), and their pictures are
     * registered again. Nothing is planned or asked: no new job, no new journal intent.
     */
    suspend fun bringBack(c: Context, t: MarkGuard.Token?): IdentityResult {
        val h = anchor(c)?.lastApproved() ?: return IdentityResult.REFUSED
        if (!c.rpgStore.state.value.identity.empty) return IdentityResult.REFUSED
        register(c, h)
        return change(c, t) { Identity.bringBack(it, h.identity) }
    }

    /** How many approved versions of this save's hero the anchor holds that the save lacks (closeout F03). */
    fun recoverable(c: Context, st: RpgState): Int = Identity.recoverable(st, anchor(c)?.hero(st.identity.id)).size

    /** "Bring back newer versions" after a restore of an older save of the same hero (closeout F03). */
    suspend fun recover(c: Context, t: MarkGuard.Token?): IdentityResult {
        val h = reserved(c) ?: return IdentityResult.REFUSED
        if (Identity.recoverable(c.rpgStore.state.value, h).isEmpty()) return IdentityResult.REFUSED
        register(c, h)
        return change(c, t) { Identity.recover(it, h) }
    }

    // ------------------------------------------------------------------ P5-04b: hero pack import (route A)

    /** What an import said: null = done (a new version waits for "Use this hero"), else a plain reason. */
    suspend fun importPack(c: Context, t: MarkGuard.Token?, open: () -> java.io.InputStream): String? {
        if (!importing.compareAndSet(false, true)) return "Hero pictures are already being imported."
        try { return importLocked(c, t, open) } finally { importing.set(false) }
    }

    private suspend fun importLocked(c: Context, t: MarkGuard.Token?, open: () -> java.io.InputStream): String? {
        if (c.rpgStore.state.value.identity.let { Identity.open(it) } != null)
            return "Finish or cancel the hero you're making first (Continue, then Cancel draft)."
        // Review A-F2/B-M1: after a restore of a save from before the hero, a pack never silently starts a second hero id.
        if (c.rpgStore.state.value.identity.empty && anchor(c)?.lastApproved() != null)
            return "Bring back your hero first, then import the pictures."
        // The pack is copied into app-private storage first (a slow Drive file is never read under a lock), then checked.
        val staged = try { java.io.File.createTempFile("hero-pack-", ".zip", c.cacheDir) } catch (e: Exception) { return "This hero pack couldn't be read." }
        val pack = try {
            open().use { i -> java.io.FileOutputStream(staged).use { o -> copyBounded(i, o) } }
            staged.inputStream().use { HeroPack.read(it, ::decodes) }
        } catch (e: java.io.IOException) {
            return e.message ?: "This hero pack couldn't be read."
        } catch (e: Exception) {
            CrashLog.error(c, "hero pack read", e); return "This hero pack couldn't be read."
        } catch (e: OutOfMemoryError) {
            return "This hero pack is too large for this phone."
        } finally { staged.delete() }
        val dir = c.applicationContext.filesDir
        runCatching { pack.bytes.values.forEach { HeroPack.keep(dir, it) } }.onFailure { CrashLog.error(c, "hero pack keep", it); return "The pictures couldn't be kept. Nothing changed." }
        // Closeout F02: the whole import is bound to the save it started on: no restore (library generation, restore
        // epoch, save history) and no other hero change since. Checked again under the library lock for every picture.
        if (t == null || !RpgStore.markGuard.still(t)) return words(IdentityResult.BLOCKED)
        val lib = Libraries.get(c)
        val g0 = lib.generationNow() ?: return words(IdentityResult.BLOCKED)
        val h0 = Generation.history(c)
        val st0 = c.rpgStore.state.value
        fun ours() = RpgStore.markGuard.still(t) && Generation.history(c) == h0 && c.rpgStore.state.value.identity == st0.identity
        val now = System.currentTimeMillis()
        fun pic(hid: String, v: Int, slot: String, round: Int): IdentityPicture {
            val p = pack.picture(slot)
            return IdentityPicture(slot, round, IdentityJobs.target(hid, v, slot, round), 1, p.sha256)
        }
        fun row(assetId: String, p: HeroPack.Picture, ref: String) = AssetVersion(assetId, 1, "hero", p.sha256, p.bytes, p.mime, p.width, p.height,
            HeroPack.SOURCE + ":" + p.sha256, provider = "openai", model = "gpt-image-2.5-flare", jobRef = HeroPack.ROUTE, createdAt = now, refs = setOf(ref))
        // The ids the change will use (the anchor's reservations included, F01), so the library rows exist before the save names them.
        val a = reserved(c, st0)
        val probe = Identity.fromPack(st0, now, { Ids.minted("hid") }, a, pack.description, ::pic)
            ?: return "That can't be done right now."
        val ver = Identity.open(probe.identity) ?: return "That can't be done right now."
        val hid = probe.identity.id
        // Closeout F02: the hero id, version and rounds are reserved in the anchor BEFORE any picture is registered. An
        // import that stops after this (app killed, restore, full disk) leaves only that reservation: the next import
        // takes the next version and so fresh picture ids, never this one's rows (no conflict, nothing blocked).
        // Review B-N7: a reservation never moves the anchor's shown pointer (it follows the save only on a real change).
        val entry = IdentityAnchor.entry(probe.identity, emptyList(), now)
            ?.let { e -> anchor(c)?.hero(hid)?.let { h -> e.copy(identity = e.identity.copy(shown = h.identity.shown)) } ?: e } ?: return "That can't be done right now."
        runCatching { IdentityAnchor.keep(dir, entry, now, noted(c)) }.onFailure { CrashLog.error(c, "hero pack reserve", it); return "Couldn't save. Nothing changed." }
        if (failAfterReserveForTest) { failAfterReserveForTest = false; return "Stopped after the reservation (Hobbies Test fault)." }
        afterReserveForTest?.let { afterReserveForTest = null; it() }
        val rows = (ver.candidates + ver.sheet).map { row(it.assetId, pack.picture(it.slot), IdentityJobs.entitlement(hid, ver.v, it.slot)) } +
            (pack.manifest.pictures.firstOrNull { it.slot == HeroPack.PIECES }?.let {
                listOf(row(IdentityJobs.target(hid, ver.v, HeroPack.PIECES, ver.sheetRound), it, IdentityJobs.entitlement(hid, ver.v, HeroPack.PIECES)))
            } ?: emptyList())
        val meanwhile = "Your hero changed or a restore ran meanwhile. Nothing changed; import the pack again."
        for ((i, r) in rows.withIndex()) {
            // F02: registered and downloaded only for this save (registerIf/fetchIf: same library generation and still ours,
            // checked under the library lock in the same step), never into a save restored meanwhile.
            val reg = runCatching { lib.registerIf(r, g0, ::ours) }.onFailure { CrashLog.error(c, "hero pack register", it) }
            if (reg.isSuccess && reg.getOrNull() == null) return meanwhile
            if (reg.getOrNull() !is Registered.New && reg.getOrNull() !is Registered.Same) return "The pictures couldn't be added to your picture library. Nothing changed."
            if (i == 0 && failAfterRegisterForTest) { failAfterRegisterForTest = false; return "Stopped after one picture (Hobbies Test fault)." }
            // Review B-M2: the save names a picture only once its bytes are READY (never a hero whose pictures can't show).
            val fr = runCatching { lib.fetchIf(r.assetId, r.version, g0, ::ours) }.onFailure { CrashLog.error(c, "hero pack fetch", it) }
            if (fr.isSuccess && fr.getOrNull() == null) return meanwhile
            val f = fr.getOrNull()
            if (f !is com.hobbies.tracker.pictures.Fetched.Ready && f !is com.hobbies.tracker.pictures.Fetched.AlreadyReady)
                return if (f is com.hobbies.tracker.pictures.Fetched.WaitingSpace) "Not enough free space for the pictures. Nothing changed."
                else "The pictures couldn't be added to your picture library. Nothing changed."
        }
        // Exactly the probe: the same save identity it was made from and the same reservations (captured before this
        // import reserved its own numbers), so the save names exactly the rows registered above.
        val r = change(c, t, fromImport = true) { st -> if (st.identity != st0.identity) null
            else Identity.fromPack(st, now, { hid }, a, pack.description, ::pic)?.takeIf { n -> n.identity == probe.identity } }
        return if (r == IdentityResult.REFUSED) meanwhile else words(r)
    }

    /**
     * Closeout F04: the phone really decodes every pack picture (at a quarter of its size, so it stays small in memory);
     * a picture Android can't show is refused before anything is kept (its size was checked against the header already),
     * and so is a character picture whose corners aren't see-through (D318: never a box).
     */
    private fun decodes(b: ByteArray, p: HeroPack.Picture): Boolean {
        val o = BitmapFactory.Options().apply { inSampleSize = 4 }
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size, o) ?: return false
        try {
            if (bmp.width <= 0 || bmp.height <= 0 || p.width <= 0) return false
            // D318: a character picture really is cut out (its four corners are see-through), never a box.
            if (p.slot in HeroPack.CUTOUT) {
                val xs = listOf(0, bmp.width - 1); val ys = listOf(0, bmp.height - 1)
                if (xs.any { x -> ys.any { y -> android.graphics.Color.alpha(bmp.getPixel(x, y)) > 8 } }) return false
            }
            return true
        } finally { bmp.recycle() }
    }

    private fun copyBounded(i: java.io.InputStream, o: java.io.OutputStream) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            total += n
            if (total > HeroPack.MAX_TOTAL + 1024 * 1024) throw java.io.IOException("This hero pack is too large.")
            o.write(buf, 0, n)
        }
    }

    // ------------------------------------------------------------------ pictures on screen

    /**
     * The picture's bitmap when it is READY in the library, else null (the class look is shown instead). [maxSide] (P7-09d,
     * PERF-12): a thumbnail is decoded at a power-of-two smaller size so its longer side is still at least [maxSide] pixels,
     * never the full painting; null = full size (the Hero scene figure).
     */
    suspend fun bitmap(c: Context, p: IdentityPicture?, maxSide: Int? = null): Bitmap? {
        if (p == null || !Libraries.exists(c)) return null
        val f = runCatching { Libraries.get(c).openReady(p.assetId, p.version) }.getOrNull() ?: return null
        return runCatching { decode(f.path, maxSide) }.getOrNull()
    }

    private fun decode(path: String, maxSide: Int?): Bitmap? {
        if (maxSide == null) return BitmapFactory.decodeFile(path)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide) })
    }

    /** P7-09d (PERF-12): the largest power of two that keeps the longer side at least [maxSide] (1 when unknown or small). */
    fun sampleSize(w: Int, h: Int, maxSide: Int): Int {
        if (w <= 0 || h <= 0 || maxSide <= 0) return 1
        val longer = maxOf(w, h)
        var n = 1
        while (longer / (n * 2) >= maxSide && n < 64) n *= 2
        return n
    }

    /**
     * The shown hero's scene figure, or null (class look). P5-05a (design §3.3 fallback chain): the worn evolution look
     * (pinned), else the newest READY look of the shown version ("follow my power"), else the P5-04 scene figure; a look
     * whose picture is missing or broken is skipped, never an empty scene. [fitness] = the box's fitness looks.
     */
    suspend fun figure(c: Context, st: RpgState, fitness: List<com.hobbies.tracker.rpg.FitnessLook> = emptyList(), accept: (Bitmap) -> Boolean = { true }): Bitmap? {
        val ver = Identity.shown(st.identity) ?: return null
        for ((asset, version) in lookChain(st, ver.v, fitness)) raw(c, asset, version)?.takeIf(accept)?.let { return it }
        return bitmap(c, Identity.picture(ver, "scene"))?.takeIf(accept)
    }

    /** The evolution pictures to try, best first (pure order; see [figure]). */
    fun lookChain(st: RpgState, v: Int, fitness: List<com.hobbies.tracker.rpg.FitnessLook>): List<Pair<String, Int>> {
        val w = st.wardrobe
        if (w.v == 0) return emptyList()
        val mine = w.looks.filter { it.identityV == v && it.state == com.hobbies.tracker.rpg.Wardrobe.READY && it.asset != null }.map { Triple(it.id, it.at, it.asset!! to it.version) } +
            fitness.filter { it.hid == st.identity.id && it.v == v && it.state == com.hobbies.tracker.rpg.Wardrobe.READY && it.asset != null }.map { Triple(it.wlk, it.at, it.asset!! to it.version) }
        val pinned = w.shown[com.hobbies.tracker.rpg.Wardrobe.LOOK]?.let { id -> mine.firstOrNull { it.first == id } }
        return (listOfNotNull(pinned) + mine.sortedByDescending { it.second }).map { it.third }.distinct()
    }

    private suspend fun raw(c: Context, assetId: String, version: Int): Bitmap? {
        if (!Libraries.exists(c)) return null
        val f = runCatching { Libraries.get(c).openReady(assetId, version) }.getOrNull() ?: return null
        return runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()
    }
}
