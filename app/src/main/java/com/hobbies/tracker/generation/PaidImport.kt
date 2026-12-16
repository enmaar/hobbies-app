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
 * P5-05b / P5-07b / P5-08b (D382–D384): imports the owner's approved paid picture packs (built privately by
 * `scripts/paid-pack.py`, read and checked by [PaidPack]) into the app. Same route as the hero pack (D317): nothing is
 * downloaded or paid on the phone, the owner opens a pack file, every picture is checked before anything is kept.
 *
 * - **Kept outside the save first:** each picture's bytes go to the app-private `hero-packs/<sha256>` folder (the library's
 *   `pack:` source) and the list of kept pictures to `paid-pictures.json` ([Stash]). A restore never rewinds either, so a
 *   picture is never imported (or paid) twice; a new phone imports the pack again (free).
 * - **Bosses and companions (save-free, D383):** one library picture per creature kind and stage (`boss.paid.<kind>.s<n>`)
 *   and per title and painted form (`cmp.paid.<item>.f<n>`), owned by a stable ref; the screens look them up by those ids.
 *   Nothing is written in the hero file, so no backup format, sync or reward rule changes for them.
 * - **Wardrobe looks (D382):** only for the hero the looks were painted from (the shown version came from a hero pack with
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
        /** The wardrobe pack's hero (SHA-256 of the hero description), or empty. */
        val hero: String = "",
        val companions: Map<String, PaidPack.PackCompanion> = emptyMap(),
    ) {
        fun kept(slot: String) = pictures.firstOrNull { it.slot == slot }
    }

    // ------------------------------------------------------------------ ids (pure)

    /** A boss kind's slug ("Save-Point Warden" -> "save-point-warden"), as the pack's slots name it. */
    fun slug(kind: String): String = kind.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    fun bossAsset(slug: String, stage: Int) = "boss.paid.$slug.s$stage"
    fun bossRef(slug: String, stage: Int) = "paid:boss:$slug:$stage"
    fun companionAsset(item: Long, form: Int) = "cmp.paid.$item.f$form"
    fun companionRef(item: Long, form: Int) = "paid:cmp:$item:$form"

    /** Which of the two boss pictures a stage shows: the first one up to half the stages, the battered one after (and dead). */
    fun bossStage(stage: Int, stages: Int, dead: Boolean): Int = if (dead || (stages > 0 && stage * 2 > stages)) 2 else 1

    /** The painted form (1..4) a companion's form index shows; 3 or 5 forms reuse the 4 paintings, spread evenly (as the proof). */
    fun paintedForm(form: Int, forms: Int): Int =
        if (forms <= 1) 1 else 1 + Math.round(form.coerceIn(0, forms - 1) * 3f / (forms - 1f))

    /** The wardrobe trigger of a wardrobe slot (`wardrobe-w4` -> `w4`), or null. */
    fun trigger(slot: String): String? = slot.removePrefix("wardrobe-").takeIf { slot.startsWith("wardrobe-") && PaidPack.setOf(slot) == "wardrobe" }

    /** Whether the wardrobe pictures in [stash] belong to hero version [ver] (D382): the same hero description, from a hero pack. */
    fun forHero(stash: Stash, ver: IdentityVersion, synthetic: Boolean): Boolean =
        synthetic || (Wardrobe.KEY.matches(stash.hero) && ver.route == Identity.PACK_ROUTE && HeroPack.sha256(ver.description.trim().toByteArray(Charsets.UTF_8)) == stash.hero)

    /** The stash after importing [m] (with its pictures kept): same slots replaced, others kept; binding facts merged. */
    fun merged(old: Stash, m: PaidPack.Manifest): Stash {
        val slots = m.pictures.map { it.slot }.toSet()
        val add = m.pictures.map { Kept(it.slot, it.sha256, it.bytes, it.width, it.height, it.mime, m.route, it.source.variant, it.pieces) }
        return old.copy(
            pictures = (old.pictures.filter { it.slot !in slots } + add).sortedBy { it.slot },
            hero = if (m.hero.isNotEmpty()) m.hero else old.hero,
            companions = old.companions + m.companions,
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

    // ------------------------------------------------------------------ import

    private val importCount = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** Counts imports this run: the screens' picture caches key on it, so a re-imported pack shows at once. */
    val imports: kotlinx.coroutines.flow.StateFlow<Int> = importCount

    /** Hobbies Test (smoke): which title (and rig) a synthetic pack's companion slot stands for (the made-up pack names item 1). */
    @Volatile var syntheticCompanionsForTest: Map<String, PaidPack.PackCompanion>? = null

    /**
     * Imports a pack file. Returns null on success (then [refresh] has run) or a plain reason (nothing changed). A synthetic
     * (made-up) pack is accepted only in Hobbies Test.
     */
    suspend fun import(c: Context, token: MarkGuard.Token?, open: () -> java.io.InputStream): String? {
        if (!importing.compareAndSet(false, true)) return "Pictures are already being imported."
        try { return importLocked(c, token, open) } finally { importing.set(false) }
    }

    private suspend fun importLocked(c: Context, token: MarkGuard.Token?, open: () -> java.io.InputStream): String? {
        val app = c.applicationContext
        val staged = try { File.createTempFile("paid-pack-", ".zip", app.cacheDir) } catch (e: Exception) { return "This picture pack couldn't be read." }
        try {
            val pack = try {
                open().use { i -> FileOutputStream(staged).use { o -> copyBounded(i, o) } }
                PaidPack.read(staged, allowSynthetic = BuildConfig.IS_TEST, decodes = ::decodes)
            } catch (e: IOException) {
                return e.message ?: "This picture pack couldn't be read."
            } catch (e: OutOfMemoryError) {
                return "This picture pack is too large for this phone."
            } catch (e: Exception) {
                CrashLog.error(c, "paid pack read", e); return "This picture pack couldn't be read."
            }
            var m = pack.manifest
            if (m.route == PaidPack.SYNTHETIC) syntheticCompanionsForTest?.let { map -> m = m.copy(companions = m.companions + map.filterKeys { it in m.companions }) }
            val dir = app.filesDir
            try {
                // Every picture's bytes are kept first (read again from the pack, checked again), then the list names them.
                for (p in m.pictures) HeroPack.keep(dir, pack.bytes(p.slot))
                writeStash(dir, merged(readStash(dir), m))
            } catch (e: Exception) {
                CrashLog.error(c, "paid pack keep", e); return "The pictures couldn't be kept. Nothing changed."
            }
            importCount.update { it + 1 }
            CompanionArt.clearPaid()
            refresh(c, token)
            return null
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

    /** What [refresh] did (Hobbies Test hook and the Hero page's line). */
    data class Done(val bosses: Int, val companions: Int, val looks: Int, val waiting: Int, val note: String? = null)

    /**
     * Brings the kept pictures into the picture library and attaches due wardrobe looks. Safe to repeat (same ids, same
     * bytes: nothing new); never in the car or at bedtime (the caller checks). A row whose id holds other bytes (a pack
     * built again) gets the next version; a READY look is never changed.
     */
    suspend fun refresh(c: Context, token: MarkGuard.Token?): Done = refreshing.withLock {
        val app = c.applicationContext
        val stash = readStash(app.filesDir)
        if (stash.pictures.isEmpty()) return@withLock Done(0, 0, 0, 0)
        val lib = Libraries.get(app)
        val now = System.currentTimeMillis()
        val all = runCatching { lib.rows() }.getOrDefault(emptyList()).groupBy { it.assetId }
        var bosses = 0; var comps = 0
        for (k in stash.pictures) {
            val slot = k.slot
            PaidPack.boss(slot)?.let { (s, n) -> if (ensure(c, lib, all, bossAsset(s, n), "boss", k, bossRef(s, n), now) != null) bosses++ }
            PaidPack.companion(slot)?.let { (cid, pic) ->
                val item = stash.companions[cid]?.item ?: return@let
                val f = pic.removePrefix("form").toIntOrNull() ?: return@let
                if (ensure(c, lib, all, companionAsset(item, f), "companion", k, companionRef(item, f), now) != null) comps++
            }
        }
        val (looks, waiting, note) = runCatching { attachLooks(c, token, stash, lib, all, now) }.onFailure { CrashLog.error(c, "paid looks", it) }.getOrDefault(Triple(0, 0, null))
        Done(bosses, comps, looks, waiting, note)
    }

    /** The library version of [assetId] holding exactly [k]'s bytes, registered and READY; null when it can't be. */
    private suspend fun ensure(c: Context, lib: PictureLibrary, all: Map<String, List<AssetVersion>>, assetId: String, kind: String, k: Kept, ref: String, now: Long,
                               g0: Long? = null, ours: (() -> Boolean)? = null): AssetVersion? {
        val rows = all[assetId].orEmpty()
        val same = rows.firstOrNull { it.sha256 == k.sha256 }
        if (same != null && same.state == DownloadState.READY && ref in same.refs) return same
        val v = same?.version ?: ((rows.maxOfOrNull { it.version } ?: 0) + 1)
        if (v > MAX_VERSIONS) return null // readers look at versions 1..MAX_VERSIONS only; more re-imports than that stay on the free art
        val row = AssetVersion(assetId, v, kind, k.sha256, k.bytes, k.mime, k.width, k.height, HeroPack.SOURCE + ":" + k.sha256,
            provider = "openai", model = MODEL, jobRef = ROUTE, createdAt = now, refs = setOf(ref))
        val reg = runCatching { if (g0 != null && ours != null) lib.registerIf(row, g0, ours) else lib.register(row) }.onFailure { CrashLog.error(c, "paid register", it) }.getOrNull()
        if (reg !is Registered.New && reg !is Registered.Same) return null
        val f = runCatching { if (g0 != null && ours != null) lib.fetchIf(assetId, v, g0, ours) else lib.fetch(assetId, v) }.onFailure { CrashLog.error(c, "paid fetch", it) }.getOrNull()
        return when (f) { is Fetched.Ready -> f.v; is Fetched.AlreadyReady -> f.v; else -> null }
    }

    /**
     * D382: the due wardrobe looks of the shown hero version get their paid picture. Returns (attached now, waiting in the
     * stash for a later trigger, a note when the pictures belong to another hero).
     */
    private suspend fun attachLooks(c: Context, token: MarkGuard.Token?, stash: Stash, lib: PictureLibrary, all: Map<String, List<AssetVersion>>, now: Long): Triple<Int, Int, String?> {
        val kept = stash.pictures.filter { trigger(it.slot) != null }
        if (kept.isEmpty()) return Triple(0, 0, null)
        val store = c.applicationContext.rpgStore
        val st0 = store.state.value
        if (!Wardrobe.active(st0)) return Triple(0, kept.size, null)
        val ver = Identity.shown(st0.identity) ?: return Triple(0, kept.size, null)
        if (!forHero(stash, ver, kept.all { it.route == PaidPack.SYNTHETIC })) return Triple(0, kept.size, "These hero looks were painted for another hero, so they aren't used.")
        val hid = st0.identity.id
        store.changeWardrobe(token) { Wardrobe.noteVersion(it, ver.v) }
        val key = WardrobeJobs.ensureKey(c, token) ?: return Triple(0, kept.size, null)
        val g0 = lib.generationNow() ?: return Triple(0, kept.size, null)
        val h0 = Generation.history(c)
        fun ours() = token != null && RpgStore.markGuard.still(token) && Generation.history(c) == h0 && store.state.value.identity.id == hid
        val sheetSha = Identity.picture(ver, "scene")?.sha256 ?: ""
        val hk = "wardrobe-k:$key"
        val keptKeys = com.hobbies.tracker.rpg.WardrobeKeys.keys(c.applicationContext.filesDir, hid)
        var attached = 0
        for ((i, k) in kept.withIndex()) {
            val t = trigger(k.slot)!!
            val st = store.state.value
            if (t !in Wardrobe.triggers(st.wardrobe, ver.v) || st.wardrobe.looks.any { it.identityV == ver.v && it.trigger == t && it.state == Wardrobe.READY }) continue
            // Review r1: a trigger with a pending look from before keeps that look's key (same names, nothing twice).
            val lk = Wardrobe.keyFor(st, ver.v, t, keptKeys)
            val tok = Wardrobe.jobTrigger(lk, hid, ver.v, t)
            val row = ensure(c, lib, all, Wardrobe.target(hid, ver.v, tok), "hero", k, Wardrobe.entitlement(hid, ver.v, tok), now, g0, ::ours) ?: continue
            val r = store.changeWardrobe(token) { s ->
                if (s.identity.id != hid || Wardrobe.heroKey(s) != hk || Wardrobe.keyFor(s, ver.v, t, keptKeys) != lk) null
                else Wardrobe.attach(s, ver.v, t, now + i, sheetSha, { Wardrobe.lookId(lk, hid, ver.v, t) }, row.assetId, row.version, row.sha256, job = null)
            }
            if (store.state.value.wardrobe.looks.any { it.identityV == ver.v && it.trigger == t && it.state == Wardrobe.READY && it.sha256 == row.sha256 } &&
                (r == RpgStore.IdentityResult.SAVED)) attached++
        }
        val st = store.state.value
        val waiting = kept.count { k -> st.wardrobe.looks.none { it.identityV == ver.v && it.trigger == trigger(k.slot) && it.state == Wardrobe.READY } }
        return Triple(attached, waiting, null)
    }

    // ------------------------------------------------------------------ for the screens

    /** The READY library file of the paid boss picture for [kind] at picture [n] (1 or 2), or null (free art). */
    suspend fun bossFile(c: Context, kind: String, n: Int): File? = readyFile(c, bossAsset(slug(kind), n))

    /** The READY painted piece sheet of [item]'s painted form [f] (1..4) with its piece boxes, or null (free creature). */
    suspend fun companionSheet(c: Context, item: Long, plan: String, f: Int): Pair<File, List<List<Int>>>? {
        val stash = readStash(c.applicationContext.filesDir)
        val cid = stash.companions.entries.firstOrNull { it.value.item == item }?.takeIf { it.value.plan == plan }?.key ?: return null
        val k = stash.kept("companion-$cid-form$f") ?: return null
        val file = readyFile(c, companionAsset(item, f), k.sha256) ?: return null
        return file to k.pieces
    }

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
