package com.hobbies.tracker.generation

import kotlinx.coroutines.flow.update
import com.hobbies.tracker.rpg.CompanionArt
import android.content.Context
import android.graphics.BitmapFactory
import com.hobbies.tracker.BuildConfig
import com.hobbies.tracker.pictures.AssetVersion
import com.hobbies.tracker.pictures.DownloadState
import com.hobbies.tracker.pictures.Fetched
import com.hobbies.tracker.pictures.Libraries
import com.hobbies.tracker.pictures.PictureLibrary
import com.hobbies.tracker.pictures.Registered
import com.hobbies.tracker.rpg.Identity
import com.hobbies.tracker.rpg.IdentityVersion
import com.hobbies.tracker.rpg.MarkGuard
import com.hobbies.tracker.rpg.RpgStore
import com.hobbies.tracker.rpg.Wardrobe
import com.hobbies.tracker.rpgStore
import com.hobbies.tracker.system.CrashLog
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * P5-05b / P5-07b / P5-08b (D385–D387): imports the owner's approved paid picture packs (built privately by
 * `scripts/paid-pack.py`, read and checked by [PaidPack]) into the app. Same route as the hero pack (D317): nothing is
 * downloaded or paid on the phone, the owner opens a pack file, every picture is checked before anything is kept.
 *
 * - **Kept outside the save first:** each picture's bytes go to the app-private `hero-packs/<sha256>` folder (the library's
 *   `pack:` source) and the list of kept pictures to `paid-pictures.json` ([Stash]). A restore never rewinds either, so a
 *   picture is never imported (or paid) twice; a new phone imports the pack again (free).
 * - **Bosses and companions (save-free, D386):** one library picture per creature kind and stage (`boss.paid.<kind>.s<n>`)
 *   and per title and painted form (`cmp.paid.<item>.f<n>`), owned by a stable ref; the screens look them up by those ids.
 *   Nothing is written in the hero file, so no backup format, sync or reward rule changes for them.
 * - **Wardrobe looks (D385):** only for the hero the looks were painted from (the shown version came from a hero pack with
 *   the same description hash), only for a trigger that is due (never ahead, never a second look, never over a READY look),
 *   with the hero's random look key (P5-05a F05) in the picture id; the look then enters the save through the P5-05a
 *   attach rules (append-only `wlk_` look, picture asset id + SHA-256). w4 and a2 wait in the stash until reached.
 */
object PaidImport {
    const val STASH_FORMAT = 1
    const val ROUTE = PaidPack.ROUTE
    const val MODEL = "gpt-image-2.5-flare"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val importing = AtomicBoolean(false)
    private val refreshing = kotlinx.coroutines.sync.Mutex()

    /** One kept picture (outside the save): its pack slot and the checked bytes' details. */
    @Serializable
    data class Kept(
        val slot: String, val sha256: String, val bytes: Long, val width: Int, val height: Int, val mime: String,
        val route: String, val variant: String, val pieces: List<List<Int>> = emptyList(),
    )

    /** `paid-pictures.json`: every picture imported on this phone, plus the binding facts of its pack. */
    @Serializable
    data class Stash(
        val format: Int = STASH_FORMAT,
        val pictures: List<Kept> = emptyList(),
        /** The wardrobe pack's hero (SHA-256 of the approved hero look picture), or empty. */
        val hero: String = "",
        val companions: Map<String, PaidPack.PackCompanion> = emptyMap(),
        /**
         * ChatGPT F02: every wardrobe look a pack picture was given to, `<hero id>:<version>:<trigger>` -> the job trigger
         * token used (an HMAC: names nothing without the key). Written before the library row and the look exist, never
         * rewound by a restore, so the look comes back under exactly the same name, or not at all (fail closed).
         */
        val looks: Map<String, String> = emptyMap(),
        /** D801: title boss slot (`t1`..) -> its title and name (from the private pack, kept outside the save like [companions]). */
        val titleBosses: Map<String, PaidPack.PackTitleBoss> = emptyMap(),
    ) {
        fun kept(slot: String) = pictures.firstOrNull { it.slot == slot }
    }

    fun lookRef(hid: String, v: Int, t: String) = "$hid:$v:$t"

    /** The wardrobe triggers of hero [hid]'s version [v] that a pack picture was given to (never planned as mock jobs). */
    fun importedTriggers(dir: File, hid: String, v: Int): Set<String> =
        readStash(dir).looks.keys.mapNotNull { k -> k.split(':').takeIf { it.size == 3 && it[0] == hid && it[1] == v.toString() }?.get(2) }.toSet()

    // ------------------------------------------------------------------ ids (pure)

    /** A boss kind's slug ("Save-Point Warden" -> "save-point-warden"), as the pack's slots name it. */
    fun slug(kind: String): String = kind.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    fun bossAsset(slug: String, stage: Int) = "boss.paid.$slug.s$stage"
    fun bossRef(slug: String, stage: Int) = "paid:boss:$slug:$stage"
    fun companionAsset(item: Long, form: Int) = "cmp.paid.$item.f$form"
    fun companionRef(item: Long, form: Int) = "paid:cmp:$item:$form"
    /** D801: a title's own boss picture (stage picture 1..4), by the title's id; a new id family, nothing existing is re-keyed. */
    fun titleBossAsset(item: Long, n: Int) = "boss.paid.item$item.s$n"
    fun titleBossRef(item: Long, n: Int) = "paid:tboss:$item:$n"

    /** Which of the two boss pictures a stage shows: the first one up to half the stages, the battered one after (and dead). */
    fun bossStage(stage: Int, stages: Int, dead: Boolean): Int = if (dead || (stages > 0 && stage * 2 > stages)) 2 else 1

    /** The painted form (1..4) a companion's form index shows; 3 or 5 forms reuse the 4 paintings, spread evenly (as the proof). */
    fun paintedForm(form: Int, forms: Int): Int =
        if (forms <= 1) 1 else 1 + Math.round(form.coerceIn(0, forms - 1) * 3f / (forms - 1f))

    /** The wardrobe trigger of a wardrobe slot (`wardrobe-w4` -> `w4`), or null. */
    fun trigger(slot: String): String? = slot.removePrefix("wardrobe-").takeIf { slot.startsWith("wardrobe-") && PaidPack.setOf(slot) == "wardrobe" }

    /**
     * Whether the wardrobe pictures in [stash] belong to hero version [ver] (D385, ChatGPT F01): the version came from a
     * hero pack and its chosen look is exactly the approved hero look ([PaidPack.APPROVED_HERO]) the pack was painted from.
     */
    fun forHero(stash: Stash, ver: IdentityVersion, synthetic: Boolean): Boolean {
        if (synthetic) return true
        val look = ver.candidates.firstOrNull { it.assetId == ver.chosen }?.sha256 ?: return false
        return ver.route == Identity.PACK_ROUTE && stash.hero == PaidPack.APPROVED_HERO && look == stash.hero
    }

    /** The stash after importing [m] (with its pictures kept): same slots replaced, others kept; binding facts merged. */
    fun merged(old: Stash, m: PaidPack.Manifest): Stash {
        val slots = m.pictures.map { it.slot }.toSet()
        val add = m.pictures.map { Kept(it.slot, it.sha256, it.bytes, it.width, it.height, it.mime, m.route, it.source.variant, it.pieces) }
        return old.copy(
            pictures = (old.pictures.filter { it.slot !in slots } + add).sortedBy { it.slot },
            hero = if (m.hero.isNotEmpty()) m.hero else old.hero,
            companions = old.companions + m.companions,
            titleBosses = old.titleBosses + m.titleBosses,
        )
    }

    // ------------------------------------------------------------------ the stash file

    fun stashFile(dir: File) = File(dir, "paid-pictures.json")

    fun readStash(dir: File): Stash = synchronized(this) {
        stashFile(dir).takeIf { it.isFile }?.let { f -> runCatching { json.decodeFromString(Stash.serializer(), f.readText()) }.getOrNull()?.takeIf { it.format == STASH_FORMAT } }
            ?: Stash()
    }

    private fun writeStash(dir: File, s: Stash) = synchronized(this) {
        // Review r1: an unreadable list is set aside, never overwritten blind (its pictures stay in hero-packs/).
        val f = stashFile(dir)
        if (f.isFile && runCatching { json.decodeFromString(Stash.serializer(), f.readText()) }.getOrNull()?.takeIf { it.format == STASH_FORMAT } == null &&
            !f.renameTo(File(dir, "paid-pictures.unreadable-${System.currentTimeMillis()}.json"))) throw IOException("The picture list couldn't be set aside.")
        val part = File(dir, "paid-pictures.json.part")
        FileOutputStream(part).use { it.write(json.encodeToString(Stash.serializer(), s).toByteArray(Charsets.UTF_8)); it.fd.sync() }
        if (!part.renameTo(stashFile(dir))) { part.delete(); throw IOException("The picture list couldn't be kept.") }
        if (readStash(dir) != s) throw IOException("The picture list didn't read back.")
    }

    // ------------------------------------------------------------------ import: staging, commit, recovery (ChatGPT F03)

    private val rev = kotlinx.coroutines.flow.MutableStateFlow(0)
    /**
     * ChatGPT F05: goes up once pictures newly reached the library (or a look was attached, or a pack was committed); the
     * screens' picture caches key on it, so a picture registered late shows without reopening the screen.
     */
    val revision: kotlinx.coroutines.flow.StateFlow<Int> = rev
    private fun bump() = rev.update { it + 1 }

    private val pend = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** ChatGPT F03: kept pictures not in the library yet (or looks held back) after the last pass: the card says so. */
    val pending: kotlinx.coroutines.flow.StateFlow<Int> = pend

    /** Hobbies Test (smoke): which title (and rig) a synthetic pack's companion slot stands for (the made-up pack names item 1). */
    @Volatile var syntheticCompanionsForTest: Map<String, PaidPack.PackCompanion>? = null

    /**
     * Unit tests / Hobbies Test: the next pass through this point fails as a full disk or a killed app would.
     * Points: `keep:<n>` (before the n-th picture is kept, 0-based), `stash` (before the list is committed), `register`
     * (before a library registration), `attach` (before a look is attached).
     */
    @Volatile var failAtForTest: String? = null
    private fun fault(point: String) { if (failAtForTest == point) { failAtForTest = null; throw IOException("Hobbies Test fault at $point") } }

    /** The journal of an import in progress: the pictures it is adding that weren't on the phone before. */
    @Serializable
    data class Journal(val format: Int = 1, val added: List<String> = emptyList())

    fun journalFile(dir: File) = File(dir, "paid-import.pending.json")

    /**
     * ChatGPT F03: the import's persistent step, all or nothing. A journal names the pictures new to this phone first;
     * then every picture is kept; then the list (the commit point); then the journal goes. A failure before the commit
     * takes the new pictures away again ([rollback]), so a refused or interrupted import leaves the phone as it was; the
     * same happens at the next start for an import that was killed. Returns the committed list. Pure files (unit-tested).
     */
    internal fun commit(dir: File, m: PaidPack.Manifest, bytes: (String) -> ByteArray): Stash = synchronized(this) {
        rollback(dir)
        val added = m.pictures.map { it.sha256 }.distinct().filter { !HeroPack.file(dir, it).isFile }
        writeAtomic(dir, journalFile(dir), json.encodeToString(Journal.serializer(), Journal(added = added)))
        try {
            for ((n, p) in m.pictures.withIndex()) { fault("keep:$n"); HeroPack.keep(dir, bytes(p.slot)) }
            fault("stash")
            val next = merged(readStash(dir), m)
            writeStash(dir, next)
            if (!journalFile(dir).delete() && journalFile(dir).exists()) throw IOException("The import journal couldn't be closed.")
            next
        } catch (e: Exception) {
            rollback(dir)
            throw e
        }
    }

    /**
     * ChatGPT F03: undoes an import that didn't reach its commit: removes the pictures its journal added that the kept list
     * doesn't name, then the journal. Nothing else is touched (pictures that were there before stay). Safe to repeat.
     */
    fun rollback(dir: File) = synchronized(this) {
        val jf = journalFile(dir)
        if (!jf.exists()) return@synchronized
        val j = runCatching { json.decodeFromString(Journal.serializer(), jf.readText()) }.getOrNull()
        val named = readStash(dir).pictures.map { it.sha256 }.toSet()
        j?.added?.filter { Regex("^[0-9a-f]{64}$").matches(it) && it !in named }?.forEach { HeroPack.file(dir, it).delete(); File(HeroPack.dir(dir), "$it.part").delete() }
        jf.delete()
    }

    private fun writeAtomic(dir: File, f: File, text: String) {
        dir.mkdirs()
        val part = File(dir, f.name + ".part")
        FileOutputStream(part).use { it.write(text.toByteArray(Charsets.UTF_8)); it.fd.sync() }
        if (!part.renameTo(f)) { part.delete(); throw IOException("Couldn't write ${f.name}.") }
    }

    /** The outcome of an import: [ok] (committed) and what to tell the owner. */
    data class Result(val ok: Boolean, val message: String)

    /**
     * Imports a pack file: read and checked in the cache (nothing kept), committed ([commit]), then brought into the
     * library ([refresh]). A synthetic (made-up) pack is accepted only in Hobbies Test.
     */
    suspend fun import(c: Context, token: MarkGuard.Token?, open: () -> java.io.InputStream): Result {
        if (!importing.compareAndSet(false, true)) return Result(false, "Pictures are already being imported.")
        try { return importLocked(c, token, open) } finally { importing.set(false) }
    }

    private suspend fun importLocked(c: Context, token: MarkGuard.Token?, open: () -> java.io.InputStream): Result {
        val app = c.applicationContext
        val staged = try { File.createTempFile("paid-pack-", ".zip", app.cacheDir) } catch (e: Exception) { return Result(false, "This picture pack couldn't be read.") }
        try {
            val pack = try {
                open().use { i -> FileOutputStream(staged).use { o -> copyBounded(i, o) } }
                PaidPack.read(staged, allowSynthetic = BuildConfig.IS_TEST, decodes = ::decodes)
            } catch (e: IOException) {
                return Result(false, e.message ?: "This picture pack couldn't be read.")
            } catch (e: OutOfMemoryError) {
                return Result(false, "This picture pack is too large for this phone.")
            } catch (e: Exception) {
                CrashLog.error(c, "paid pack read", e); return Result(false, "This picture pack couldn't be read.")
            }
            var m = pack.manifest
            if (m.route == PaidPack.SYNTHETIC) syntheticCompanionsForTest?.let { map -> m = m.copy(companions = m.companions + map.filterKeys { it in m.companions }) }
            // The commit runs under the pass lock, so no pass writes the list at the same time.
            try {
                refreshing.withLock { commit(app.filesDir, m) { slot -> pack.bytes(slot) } }
            } catch (e: Exception) {
                CrashLog.error(c, "paid pack keep", e); return Result(false, "The pictures couldn't be kept. Nothing changed.")
            }
            CompanionArt.clearPaid()
            bump()
            val done = runCatching { refresh(c, token) }.onFailure { CrashLog.error(c, "paid refresh", it) }.getOrNull()
            val left = done?.pending ?: m.pictures.size
            return Result(true, if (left == 0) "Pictures imported. Your hero's looks, bosses and companions use them as they are reached."
                else "Pictures kept. $left of them are still being set up; that finishes the next time you open your hero.")
        } finally { staged.delete() }
    }

    private fun copyBounded(i: java.io.InputStream, o: java.io.OutputStream) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = i.read(buf)
            if (n < 0) break
            total += n
            if (total > PaidPack.MAX_TOTAL) throw IOException("This picture pack is too large.")
            o.write(buf, 0, n)
        }
    }

    /** The phone's own check (D318): every picture decodes for real and its four corners are see-through. */
    private fun decodes(b: ByteArray, p: PaidPack.Picture): Boolean {
        val o = BitmapFactory.Options().apply { inSampleSize = 4 }
        val bmp = BitmapFactory.decodeByteArray(b, 0, b.size, o) ?: return false
        try {
            if (bmp.width <= 0 || bmp.height <= 0 || p.width <= 0) return false
            val xs = listOf(0, bmp.width - 1); val ys = listOf(0, bmp.height - 1)
            return xs.none { x -> ys.any { y -> android.graphics.Color.alpha(bmp.getPixel(x, y)) > 8 } }
        } finally { bmp.recycle() }
    }

    // ------------------------------------------------------------------ into the library and the save

    /** What [refresh] did (Hobbies Test hook and the Hero page's line); [pending] = kept but not set up yet (resumes next pass). */
    data class Done(val bosses: Int, val companions: Int, val looks: Int, val waiting: Int, val note: String? = null, val pending: Int = 0)

    @Volatile private var lastGeneration: Long? = null

    /**
     * Brings the kept pictures into the picture library and attaches due wardrobe looks. Safe to repeat and to stop at any
     * point (same ids, same bytes: nothing new; the next pass resumes); never in the car or at bedtime (the caller checks).
     * Every registration is tied to the library's restore generation (ChatGPT F03): a restore that starts meanwhile wins
     * and this pass's leftovers wait for the next one. A row whose id holds other bytes (a pack built again) gets the next
     * version; a READY look is never changed.
     */
    suspend fun refresh(c: Context, token: MarkGuard.Token?): Done = refreshing.withLock {
        val app = c.applicationContext
        rollback(app.filesDir)
        val stash = readStash(app.filesDir)
        if (stash.pictures.isEmpty()) { pend.value = 0; return@withLock Done(0, 0, 0, 0) }
        val lib = Libraries.get(app)
        val g0 = lib.generationNow() ?: run { pend.value = stash.pictures.size; return@withLock Done(0, 0, 0, 0, pending = stash.pictures.size) }
        // ChatGPT F04: a restore (new library generation) drops the loaded pieces; they load again from what is there now.
        if (lastGeneration != null && lastGeneration != g0) CompanionArt.clearPaid()
        lastGeneration = g0
        val now = System.currentTimeMillis()
        val all = runCatching { lib.rows() }.getOrDefault(emptyList()).groupBy { it.assetId }
        var bosses = 0; var comps = 0; var pending = 0; var changed = false
        for (k in stash.pictures) {
            val slot = k.slot
            PaidPack.boss(slot)?.let { (s, n) ->
                val r = ensure(c, lib, all, bossAsset(s, n), "boss", k, bossRef(s, n), now, g0) { true }
                if (r != null) { bosses++; changed = changed || r.second } else pending++
            }
            PaidPack.titleBoss(slot)?.let { (tid, n) ->
                val item = stash.titleBosses[tid]?.item ?: return@let
                val r = ensure(c, lib, all, titleBossAsset(item, n), "boss", k, titleBossRef(item, n), now, g0) { true }
                if (r != null) { bosses++; changed = changed || r.second } else pending++
            }
            PaidPack.companion(slot)?.let { (cid, pic) ->
                val item = stash.companions[cid]?.item ?: return@let
                val f = pic.removePrefix("form").toIntOrNull() ?: return@let
                val r = ensure(c, lib, all, companionAsset(item, f), "companion", k, companionRef(item, f), now, g0) { true }
                if (r != null) { comps++; changed = changed || r.second } else pending++
            }
        }
        val l = runCatching { attachLooks(c, token, lib, all, now) }.onFailure { CrashLog.error(c, "paid looks", it) }.getOrNull()
        val held = l?.held ?: 0
        if ((l?.attached ?: 0) > 0) changed = true
        pend.value = pending + held
        if (changed) bump()
        Done(bosses, comps, l?.attached ?: 0, l?.waiting ?: 0, l?.note, pending + held)
    }

    /**
     * The library version of [assetId] holding exactly [k]'s bytes, registered and READY, and whether this call made it
     * READY; null when it can't be now (registered and fetched only while the restore generation is still [g0] and [ours]).
     */
    private suspend fun ensure(c: Context, lib: PictureLibrary, all: Map<String, List<AssetVersion>>, assetId: String, kind: String, k: Kept, ref: String, now: Long,
                               g0: Long, ours: () -> Boolean): Pair<AssetVersion, Boolean>? {
        val rows = all[assetId].orEmpty()
        val same = rows.firstOrNull { it.sha256 == k.sha256 }
        if (same != null && same.state == DownloadState.READY && ref in same.refs) return same to false
        val v = same?.version ?: ((rows.maxOfOrNull { it.version } ?: 0) + 1)
        if (v > MAX_VERSIONS) return null // readers look at versions 1..MAX_VERSIONS only; more re-imports than that stay on the free art
        val row = AssetVersion(assetId, v, kind, k.sha256, k.bytes, k.mime, k.width, k.height, HeroPack.SOURCE + ":" + k.sha256,
            provider = "openai", model = MODEL, jobRef = ROUTE, createdAt = now, refs = setOf(ref))
        val reg = runCatching { fault("register"); if (same == null) fault("register:new"); lib.registerIf(row, g0, ours) }.onFailure { CrashLog.error(c, "paid register", it) }.getOrNull()
        if (reg !is Registered.New && reg !is Registered.Same) return null
        val f = runCatching { lib.fetchIf(assetId, v, g0, ours) }.onFailure { CrashLog.error(c, "paid fetch", it) }.getOrNull()
        return when (f) { is Fetched.Ready -> f.v to true; is Fetched.AlreadyReady -> f.v to (same?.state != DownloadState.READY); else -> null }
    }

    private data class Looks(val attached: Int, val waiting: Int, val held: Int, val note: String?)

    /**
     * D385: the due wardrobe looks of the shown hero version get their paid picture. ChatGPT F02: each look's name comes
     * from the key it was (or will be) made with: an existing look keeps its own key, a picture given before keeps the
     * job trigger recorded in the kept list ([Stash.looks], written before the row and the look); when that key isn't on
     * this phone any more the look is held back (fail closed), never renamed.
     */
    private suspend fun attachLooks(c: Context, token: MarkGuard.Token?, lib: PictureLibrary, all: Map<String, List<AssetVersion>>, now: Long): Looks {
        val dir = c.applicationContext.filesDir
        var stash = readStash(dir)
        val kept = stash.pictures.filter { trigger(it.slot) != null }
        if (kept.isEmpty()) return Looks(0, 0, 0, null)
        val store = c.applicationContext.rpgStore
        val st0 = store.state.value
        if (!Wardrobe.active(st0)) return Looks(0, kept.size, 0, null)
        val ver = Identity.shown(st0.identity) ?: return Looks(0, kept.size, 0, null)
        if (!forHero(stash, ver, kept.all { it.route == PaidPack.SYNTHETIC })) return Looks(0, kept.size, 0, "These hero looks were painted for another hero, so they aren't used.")
        val hid = st0.identity.id
        store.changeWardrobe(token) { Wardrobe.noteVersion(it, ver.v) }
        WardrobeJobs.ensureKey(c, token) ?: return Looks(0, kept.size, 0, null)
        val g0 = lib.generationNow() ?: return Looks(0, kept.size, 0, null)
        val h0 = Generation.history(c)
        fun ours() = token != null && RpgStore.markGuard.still(token) && Generation.history(c) == h0 && store.state.value.identity.id == hid
        val sheetSha = Identity.picture(ver, "scene")?.sha256 ?: ""
        val keptKeys = com.hobbies.tracker.rpg.WardrobeKeys.keys(dir, hid)
        var attached = 0; var held = 0
        for ((i, k) in kept.withIndex()) {
            val t = trigger(k.slot)!!
            val st = store.state.value
            if (t !in Wardrobe.triggers(st.wardrobe, ver.v) || st.wardrobe.looks.any { it.identityV == ver.v && it.trigger == t && it.state == Wardrobe.READY }) continue
            val ref = lookRef(hid, ver.v, t)
            val known = stash.looks[ref]
            val lk = Wardrobe.keyFor(st, ver.v, t, keptKeys, known)
            if (lk == null) { held++; continue }
            val tok = Wardrobe.jobTrigger(lk, hid, ver.v, t)
            if (known == null) {
                // Write-ahead: the name is kept before any row or look carries it.
                stash = stash.copy(looks = stash.looks + (ref to tok))
                if (runCatching { writeStash(dir, stash) }.onFailure { CrashLog.error(c, "paid look name", it) }.isFailure) { stash = readStash(dir); held++; continue }
            }
            val row = ensure(c, lib, all, Wardrobe.target(hid, ver.v, tok), "hero", k, Wardrobe.entitlement(hid, ver.v, tok), now, g0, ::ours)?.first
            if (row == null) { held++; continue }
            if (runCatching { fault("attach") }.isFailure) { held++; continue }
            val r = store.changeWardrobe(token) { s ->
                if (s.identity.id != hid || Wardrobe.keyFor(s, ver.v, t, keptKeys, tok) != lk) null
                else Wardrobe.attach(s, ver.v, t, now + i, sheetSha, { Wardrobe.lookId(lk, hid, ver.v, t) }, row.assetId, row.version, row.sha256, job = null)
            }
            if (store.state.value.wardrobe.looks.any { it.identityV == ver.v && it.trigger == t && it.state == Wardrobe.READY && it.sha256 == row.sha256 } &&
                (r == RpgStore.IdentityResult.SAVED)) attached++ else held++
        }
        val st = store.state.value
        val waiting = kept.count { k -> st.wardrobe.looks.none { it.identityV == ver.v && it.trigger == trigger(k.slot) && it.state == Wardrobe.READY } }
        return Looks(attached, waiting, held, if (held > 0) "Some hero looks are held back for now; they are set up on a later visit." else null)
    }

    // ------------------------------------------------------------------ for the screens

    /** The READY library file of the paid boss picture for [kind] at picture [n] (1 or 2), or null (free art). */
    suspend fun bossFile(c: Context, kind: String, n: Int): File? = readyFile(c, bossAsset(slug(kind), n))

    /** The READY painted piece sheet of [item]'s painted form [f] (1..4) with its piece boxes, or null (free creature). */
    suspend fun companionSheet(c: Context, item: Long, plan: String, f: Int): Sheet? {
        val stash = readStash(c.applicationContext.filesDir)
        // D801: a title's own pet (`p..`, newer) wins over the first painted companion (`c..`) of the same title.
        // Review: only pictures painted for this rig count, so a pet of another rig never hides a matching older companion.
        val cid = stash.companions.entries.sortedBy { if (it.key.startsWith("p")) 0 else 1 }.firstOrNull { it.value.item == item && it.value.plan == plan }?.key ?: return null
        val k = stash.kept(if (cid.startsWith("p")) "titlepet-$cid-form$f" else "companion-$cid-form$f") ?: return null
        val file = readyFile(c, companionAsset(item, f), k.sha256) ?: return null
        return Sheet(file, k.pieces, k.sha256)
    }

    /** D801: title id -> the rig its own imported pet (`p..`) was painted for. */
    fun ownPetPlans(c: Context): Map<Long, com.hobbies.tracker.rpg.BodyPlan> =
        readStash(c.applicationContext.filesDir).companions.filterKeys { it.startsWith("p") }.values
            .mapNotNull { v -> com.hobbies.tracker.rpg.BodyPlan.entries.firstOrNull { it.name == v.plan }?.let { v.item to it } }.toMap()

    /** D801: the READY library file of [item]'s own boss at stage picture [n] (1..4), exactly the kept picture, or null. */
    suspend fun titleBossFile(c: Context, item: Long, n: Int): File? {
        val stash = readStash(c.applicationContext.filesDir)
        val tid = stash.titleBosses.entries.firstOrNull { it.value.item == item }?.key ?: return null
        val k = stash.kept("titleboss-$tid-$n") ?: return null
        return readyFile(c, titleBossAsset(item, n), k.sha256)
    }

    @Volatile private var ownCache: Pair<Int, Map<Long, PaidPack.PackTitleBoss?>> = -1 to emptyMap()

    /** The last answer of [titleBossReady] for [item] in this import revision (no disk read: safe while drawing), or null. */
    fun titleBossCached(item: Long): PaidPack.PackTitleBoss? = ownCache.takeIf { it.first == rev.value }?.second?.get(item)

    /**
     * D801: the title's own boss (name) once all four of its stage pictures are READY in the picture library, else null (the
     * creature kind's art stays). Off the main thread (reads the kept list and the library); remembered per import [revision].
     */
    suspend fun titleBossReady(c: Context, item: Long): PaidPack.PackTitleBoss? {
        val r = rev.value
        ownCache.takeIf { it.first == r }?.second?.let { if (it.containsKey(item)) return it[item] }
        val t = readStash(c.applicationContext.filesDir).titleBosses.values.firstOrNull { it.item == item }
            ?.takeIf { (1..4).all { n -> titleBossFile(c, item, n) != null } }
        val cur = ownCache.takeIf { it.first == r }?.second ?: emptyMap()
        ownCache = r to (cur + (item to t))
        return t
    }

    /** A painted piece sheet ready to load: its file, piece boxes and the checked picture's SHA-256 (the cache's identity, F04). */
    data class Sheet(val file: File, val boxes: List<List<Int>>, val sha256: String)

    private suspend fun readyFile(c: Context, assetId: String, sha: String? = null): File? {
        if (!Libraries.exists(c)) return null
        val lib = Libraries.get(c)
        // Newest version first (a pack built again gets the next version); at most a few versions ever exist.
        for (v in MAX_VERSIONS downTo 1) {
            val row = runCatching { lib.row(assetId, v) }.getOrNull() ?: continue
            if (row.state != DownloadState.READY || (sha != null && row.sha256 != sha)) continue
            return runCatching { lib.openReady(row.assetId, row.version) }.getOrNull()
        }
        return null
    }

    /** What the Hero page shows: how many pictures are kept per set. */
    fun counts(c: Context): Map<String, Int> = readStash(c.applicationContext.filesDir).pictures.groupingBy { PaidPack.setOf(it.slot) ?: "?" }.eachCount()

    /** A pack is rebuilt rarely; ids with more versions than this are not looked through on screen. */
    const val MAX_VERSIONS = 8
}
